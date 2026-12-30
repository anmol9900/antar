"""Runs the whole engine on the small made-up model in the emulator and compares its raw scores between settings.

    python check.py [--lib FILE] [--only WORD]
    python check.py --between "LIB=old.so" "TF_VK_BODY=plain" "TF_VK_Q4=0,TF_VK_Q4_LM=0" [--letters 400] [--read 256]

Every case goes through the same text and must give the same scores as the plain way of reading it (two tokens at a time,
no grouping, plenty of memory). "same" is bit for bit; "close" allows what different rounding does, and says how much.
--between runs the settings it is given, one after another, and says how far each is from every other one, on the last
words that both scored. LIB is an engine that is already in the emulator's folder, GROUPED=1 the settings for reading in
groups, READ how many tokens are read before scoring.
Needs: the emulator with the AMD chip (start-emulator.ps1), the test model and engine_run on it (see README.md).
"""
import argparse, os, re, subprocess, sys, time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.normpath(os.path.join(HERE, "..", "..", "out"))
# ENGINE_LIB: another build, such as one with checks for numbers out of range (MODE=ReleaseSafe), or the phone's own file.
# SLOWER: how many times as long a run may take, such as 5 for the phone's file, which is translated here.
LIB = os.environ.get("ENGINE_LIB") or os.path.join(OUT, "TensorFold-0.8-x86_64", "libantar_engine_3.so")
ADB = os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe")
W = "/data/local/tmp/antar"
VOCAB = 8192
BASE = {"TF_VK_EXP_Q2": 1, "TF_VK_Q2_PACK": 0, "TF_VK_CACHE_MB": 400, "TF_VK_MAX_CTX": 2048, "TF_VK_PREFILL_CHUNK": 0, "TF_VK_CHAT_MAX_TOKENS": 8}
PACKED = {"TF_VK_Q2_PACK": 1, "TF_VK_CACHE_MB": 120}  # the first run builds the file, about 1 GB
SWITCHES = {"TF_VK_HEAD1B": 2, "TF_VK_SCORE_DRAFT": 1, "TF_VK_SCORE_BLOCK": 3}
GROUPED = {"TF_VK_PREFILL_CHUNK": 512, "TF_VK_PREFILL_MB": 1, "TF_VK_PREFILL_GPU_MB": 1, "TF_VK_PREFILL_MOE_MB": 1}


def adb(*args, **kw):
    env = dict(os.environ, MSYS_NO_PATHCONV="1")
    return subprocess.run([ADB, "-s", os.environ.get("SERIAL", "emulator-5554"), *args], capture_output=True, text=True, encoding="utf-8", errors="replace", env=env, **kw)


def push(path, name):
    r = adb("push", path, f"{W}/{name}")
    if r.returncode:
        sys.exit(r.stderr or r.stdout)


def run(lib, orders, tag, limit=170, show=0):
    """[show]: how many letters of each reply are wanted too, in [[ ]]."""
    path = os.path.join(OUT, "laptop", tag + ".txt")
    with open(path, "w", newline="\n") as f:
        f.write("\n".join(orders) + "\n")
    push(path, tag + ".txt")
    limit *= int(os.environ.get("SLOWER", 1))
    r = adb("shell", f"cd {W}; {f'SHOW={show} ' if show else ''}timeout {limit} ./engine_run ./{lib} {W}/tiny < {tag}.txt 2>{tag}.err; echo end $?; cat {tag}.err")
    return r.stdout


def orders_for(env, ask):
    """Settings first, one question, and everything unset again, so that cases can follow each other in one run."""
    return [f"set {k} {v}" for k, v in env.items()] + ask + ["unload"] + [f"unset {k}" for k in env]


def compare(a, b):
    if a is None or b is None or a.shape[1] != b.shape[1]:
        return None
    n = min(a.shape[0], b.shape[0])  # one that read more before scoring has fewer: the last words are the same ones
    a, b = a[-n:], b[-n:]
    d = np.abs(a - b)
    spread = float(a.std())
    return {"same": bool((d == 0).all()), "max": float(d.max()), "rms": float(np.sqrt((d ** 2).mean())) / spread, "top": float((a.argmax(1) == b.argmax(1)).mean()), "n": a.shape[0]}


# name, settings on top of BASE, letters in the text, how much is read before scoring, what must hold, and against what
CASES = [
    ("plain", {}, 400, 256, None, None),
    ("chunks of 128", {"TF_VK_PREFILL_CHUNK": 128}, 400, 256, "same", "plain"),
    ("grouped 512", GROUPED, 400, 256, "close", "plain"),
    ("grouped 512, low memory", {**GROUPED, "TF_VK_CACHE_MB": 320}, 400, 256, "same", "grouped 512"),
    ("low memory", {"TF_VK_CACHE_MB": 120}, 400, 256, "same", "plain"),
    ("looking back: 2p", {"TF_VK_QSA_WRITE": "2p"}, 400, 256, "same", "plain"),
    ("looking back: mb", {"TF_VK_QSA_WRITE": "mb"}, 400, 256, "same", "plain"),
    ("guesses drawn ahead 3", {"TF_VK_MTP_DEPTH": 3}, 400, 256, "close", "plain"),
    ("reading ahead", {"TF_VK_PF_MAX": 6, "TF_VK_PF_HIST": 1}, 400, 256, "same", "plain"),
    ("reading ahead, on its own", {"TF_VK_ASYNC_PF": 1, "TF_VK_PF_MAX": 6}, 400, 256, "same", "plain"),
    ("1-bit head for guesses", {"TF_VK_HEAD1B": 2}, 400, 256, "same", "plain"),
    ("low priority", {"TF_VK_QUEUE_LOW": 1, "TF_VK_DECODE_SUM": 1}, 400, 256, "same", "plain"),
    ("short", {}, 200, 100, None, None),
    ("packed", PACKED, 200, 100, "same", "short"),
    ("packed, in four parts", {**PACKED, "TF_VK_PACK_PARTS": 4}, 200, 100, "same", "short"),
    ("packed, four ahead", {**PACKED, "TF_VK_PF_MAX": 4, "TF_VK_PF_PAIR": 4, "TF_VK_PACK_PARTS": 4}, 200, 100, "same", "short"),
    ("3 bits", {"TF_VK_EXP_BITS": 3, "TF_VK_EXP_Q2": 0, "TF_VK_CACHE_MB": 200}, 200, 100, None, None),
    # the first run builds experts_q3.bin, about 1.4 GB
    ("3 bits, packed", {"TF_VK_EXP_BITS": 3, "TF_VK_EXP_Q2": 0, "TF_VK_Q2_PACK": 1, "TF_VK_CACHE_MB": 200}, 200, 100, "same", "3 bits"),
    ("3 bits, packed, as in chats", {"TF_VK_EXP_BITS": 3, "TF_VK_EXP_Q2": 0, "TF_VK_Q2_PACK": 1, "TF_VK_CACHE_MB": 200, "TF_VK_HEAD1B": 2, "TF_VK_SWITCHES": 23, "TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1}, 200, 100, "same", "3 bits"),
    # spin 1, big cores 2, four ahead 4, learns 8, parts 10, light guess 20, one go 40
    ("packed, all switches in turn", {**PACKED, **SWITCHES, "TF_VK_SCORE_PLAN": "0,1,2,4,8,10,20,40,7f,55,2a"}, 200, 100, "same", "short"),
]


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--lib", default=LIB)
    p.add_argument("--only")
    p.add_argument("--between", nargs="+")
    p.add_argument("--letters", type=int, default=400)
    p.add_argument("--read", type=int, default=256)
    a = p.parse_args()
    push(a.lib, "check.so")
    adb("shell", f"rm -rf {W}/all; mkdir -p {W}/all")
    if a.between:
        return between(a)
    want = [c for c in CASES if not a.only or a.only in c[0]]
    for _ in CASES:  # what they are held against, and what that is held against
        need = {c[5] for c in want if c[5]}
        want = [c for c in CASES if c in want or c[0] in need]
    got, bad, t0 = {}, 0, time.time()
    for i, (name, env, letters, read, must, ref) in enumerate(want):
        full = {**BASE, **env, "TF_VK_SCORE": read, "TF_VK_SCORE_ALL": f"{W}/all/{i}.bin"}
        text = run("check.so", orders_for(full, [f"long {letters} "]), "case")
        got[name] = scores_at(f"{W}/all/{i}.bin")
        line = re.search(r"VK_CHAT_SCORE (.*)", text)
        err = re.search(r"(VK_CHAT_ERROR.*|SIG.*|end (?!0)\d+)", text)
        if got[name] is None:
            print(f"FAILED  {name}: {err.group(1) if err else text[-300:]}")
            bad += 1
            continue
        if ref is None:
            print(f"        {name}: {line.group(1) if line else ''}")
            continue
        if name.startswith("packed") and "[vk_q2_pack] active" not in text:
            print(f"WRONG   {name}: the packed file was not in use\n{text[:400]}")
            bad += 1
            continue
        r = compare(got[ref], got[name])
        ok = r is not None and (r["same"] if must == "same" else r["rms"] < 0.02 and r["top"] > 0.97)
        bad += not ok
        print(f"{'ok     ' if ok else 'WRONG  '} {name} = {ref}? " + ("different length" if r is None else "bit for bit" if r["same"] else f"rms {r['rms']:.5f} of the spread, largest {r['max']:.4f}, same first word {r['top']:.1%} of {r['n']}"))
    print(f"{len(want)} cases, {bad} wrong, {time.time() - t0:.0f} s")
    return 1 if bad else 0


def between(a):
    got = []
    for i, what in enumerate(a.between):
        env = dict(x.split("=", 1) for x in what.split(",") if x)
        lib = env.pop("LIB", "check.so")
        if env.pop("GROUPED", None):
            env = {**{k: str(v) for k, v in GROUPED.items()}, **env}
        full = {**BASE, "TF_VK_SCORE": env.pop("READ", a.read), **env, "TF_VK_SCORE_ALL": f"{W}/all/{i}.bin"}
        text = run(lib, orders_for(full, [f"long {a.letters} "]), "case", 600)
        got.append(scores_at(f"{W}/all/{i}.bin"))
        print(f"[{i}] {what}")
        for line in re.findall(r"VK_LOAD .*|VK_CHAT_SCORE .*|VK_CHAT_ERROR.*|VK_LOOKBACK .*", text):
            print("     ", line)
        if got[-1] is None:
            print(text[-600:])
    for i in range(len(got)):
        for j in range(i + 1, len(got)):
            r = compare(got[i], got[j])
            print(f"[{i}] and [{j}]: " + ("nothing to compare" if r is None else "bit for bit the same" if r["same"] else f"rms {r['rms']:.5f} of the spread, largest {r['max']:.4f}, same first word {r['top']:.1%} of {r['n']}"))
    return 0


def scores_at(path):
    local = os.path.join(OUT, "laptop", "scores.bin")
    if os.path.exists(local):
        os.remove(local)
    if adb("pull", path, local).returncode or not os.path.exists(local) or not os.path.getsize(local):
        return None
    h = np.fromfile(local, dtype="<u2").astype("<u4") << 16
    os.remove(local)
    adb("shell", f"rm -f {path}")
    return h.view("<f4").reshape(-1, VOCAB)


if __name__ == "__main__":
    sys.exit(main())
