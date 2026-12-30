"""An add-on must do exactly what writing its weights into the model would do.

    python overlay_check.py

Makes an add-on for the small model, of the same parts as the one on the phone (attention, and the experts that every
word uses), and scores a text with it. Then the same weights are written into the model file itself, the text is scored
without the add-on, and the model gets its own bytes back. Both must give the same numbers, bit for bit, at every
precision that Antar offers. Needs what check.py needs.
"""
import json, os, re, struct, subprocess, sys, time
import numpy as np
from check import ADB, BASE, GROUPED, LIB, OUT, W, adb, compare, orders_for, push, run, scores_at

MODEL = f"{W}/tiny/model-00001-of-00002.safetensors"
PART = re.compile(r"model\.language_model\.layers\.\d+\.(self_attn\.[qkvo]_proj|linear_attn\.(in_proj_\w+|out_proj)|mlp\.shared_expert\.\w+_proj)\.weight")
# Experts as downloaded, but for one case: making them smaller takes long here, and the file that keeps the small ones is
# made anew whenever the model file changes.
AS_THEY_ARE = {"TF_VK_EXP_BITS": 4, "TF_VK_EXP_Q2": None, "TF_VK_CACHE_MB": 640}
CASES = {
    "experts 2": {"TF_VK_EXP_BITS": None, "TF_VK_EXP_Q2": 1, "TF_VK_CACHE_MB": 400},
    "read in parts": GROUPED,
    "body as before": {"TF_VK_BODY": "plain"},
    "one thread": {"TF_VK_LOAD_THREADS": 0, "TF_VK_BUILD_THREADS": 0},
    "body 8": {"TF_VK_Q4": 0, "TF_VK_Q4_LM": 0},
}


def raw(command, **kw):
    r = subprocess.run([ADB, "-s", os.environ.get("SERIAL", "emulator-5554"), "exec-out", command], capture_output=True, env=dict(os.environ, MSYS_NO_PATHCONV="1"), **kw)
    return r.stdout


def score(name, env, i):
    full = {**BASE, **AS_THEY_ARE, "TF_VK_SCORE": 32, **env, "TF_VK_SCORE_ALL": f"{W}/all/o{i}.bin"}
    text = run("check.so", orders_for({k: v for k, v in full.items() if v is not None}, ["long 60 "]), "case", 100)
    got = scores_at(f"{W}/all/o{i}.bin")
    if got is None:
        print(f"FAILED  {name}: {text[-600:]}")
    return got, text


def write_into_model(path, at):
    adb("shell", f"dd if={path} of={MODEL} bs=1048576 seek={at} oflag=seek_bytes conv=notrunc 2>/dev/null")


def main():
    t0 = time.time()
    push(LIB, "check.so")
    adb("shell", f"mkdir -p {W}/all")
    size = struct.unpack("<Q", raw(f"head -c 8 {MODEL}"))[0]
    head = json.loads(raw(f"head -c {8 + size} {MODEL}")[8:])
    parts = sorted((v["data_offsets"][0], k, v) for k, v in head.items() if PART.fullmatch(k))
    if not parts:
        sys.exit("The small model has no such parts.")
    before = adb("shell", f"sha256sum {MODEL}").stdout.split()[0]
    rng = np.random.default_rng(7)
    out, header, own, new = 0, {}, [], []
    for start, name, v in parts:
        n = v["data_offsets"][1] - start
        b = raw(f"tail -c +{8 + size + start + 1} {MODEL} | head -c {n}")
        assert len(b) == n and v["dtype"] == "BF16", (name, len(b), n, v["dtype"])
        x = (np.frombuffer(b, "<u2").astype("<u4") << 16).view("<f4")
        y = (x * (1 + 0.3 * rng.standard_normal(x.size, dtype="f4"))).view("<u4")
        c = ((y + 0x8000) >> 16).astype("<u2").tobytes()
        header[name] = {"dtype": "BF16", "shape": v["shape"], "data_offsets": [out, out + n]}
        out += n
        own.append(b)
        new.append(c)
    text = json.dumps(header, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 8)
    local = os.path.join(OUT, "laptop", "over.bin")
    with open(local, "wb") as f:
        f.write(struct.pack("<Q", len(text)) + text)
        f.writelines(new)
    push(local, "over.safetensors")
    os.remove(local)
    print(f"{len(parts)} parts, {out / 1e6:.0f} MB, ready after {time.time() - t0:.0f} s", flush=True)

    first = next(iter(CASES))
    plain, _ = score("without", CASES[first], 0)
    with_it, bad = {}, plain is None
    for i, (name, env) in enumerate(CASES.items()):
        with_it[name], said = score(name, {**env, "TF_VK_OVERLAY": f"{W}/over.safetensors"}, i)
        used = re.search(r"\[vk_overlay\].*", said)
        if not used or f"used {len(parts)} of {len(parts)}" not in used[0]:
            print(f"WRONG   {name}: {used[0] if used else 'no add-on was used'}")
            bad += 1
    changed = os.path.join(OUT, "laptop", "part.bin")
    try:
        for (start, _, _), c in zip(parts, new):
            with open(changed, "wb") as f:
                f.write(c)
            push(changed, "part.bin")
            write_into_model(f"{W}/part.bin", 8 + size + start)
        for i, (name, env) in enumerate(CASES.items()):
            inside, _ = score(name, env, i)
            r = compare(with_it[name], inside)
            ok = r is not None and r["same"]
            bad += not ok
            print(f"{'ok     ' if ok else 'WRONG  '} {name}: " + ("nothing to compare" if r is None else "bit for bit" if r["same"] else f"rms {r['rms']:.5f} of the spread, same first word {r['top']:.1%}"), flush=True)
        r = compare(plain, with_it[first])
        if r is None or r["same"]:
            print("WRONG   the add-on changes nothing")
            bad += 1
        else:
            print(f"        the add-on changes the numbers by {r['rms']:.3f} of their spread")
    finally:
        for (start, _, _), b in zip(parts, own):
            with open(changed, "wb") as f:
                f.write(b)
            push(changed, "part.bin")
            write_into_model(f"{W}/part.bin", 8 + size + start)
        os.remove(changed)
        adb("shell", f"rm -f {W}/part.bin")
        after = adb("shell", f"sha256sum {MODEL}").stdout.split()[0]
        print("the model has its own bytes back" if after == before else "THE MODEL IS CHANGED: make it anew with tiny_model")
    print(f"{len(CASES)} cases, {bad} wrong, {time.time() - t0:.0f} s")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
