"""Every setting of Antar's Controls page, in a chat: the reply must come, and be the same wherever only the way changes.

    python replies_check.py [--only WORD] [--part 1/3]

A reply is written with the likeliest words, once with each setting. Settings that change no numbers must give the reply
of the usual ones to the last letter. With finer weights the numbers differ, so there the reply with guesses is held
against the one without. Those two round differently in the last bit, which can tip two words that are nearly even, and
from there on a reply is another one. When replies part, both settings therefore score the same text: their scores must
then be as near to each other as rounding leaves them. Needs what check.py needs. --part runs a share of it, so that no
run takes long.
"""
import argparse, os, re, sys, time
import numpy as np
from check import LIB, W, adb, orders_for, push, run, scores_at

HERE = os.path.dirname(os.path.abspath(__file__))
USUAL = {
    "TF_VK_MAX_CTX": 4096, "TF_VK_CHAT_MAX_TOKENS": 60, "TF_VK_EXP_Q2": 1, "TF_VK_Q2_PACK": 1, "TF_VK_CACHE_MB": 400,
    "TF_VK_IO_THREADS": 8, "TF_VK_MTP_DEPTH": 1, "TF_VK_PREFILL_CHUNK": 512, "TF_VK_PF_MAX": 2, "TF_VK_DECODE_SUM": 1,
    "TF_VK_QUEUE_LOW": 1, "TF_VK_PREFILL_MOE_MB": 1, "TF_VK_PREFILL_MB": 1, "TF_VK_PREFILL_GPU_MB": 1,
}
GROUPED = ("TF_VK_PREFILL_MOE_MB", "TF_VK_PREFILL_MB", "TF_VK_PREFILL_GPU_MB")
PLAINLY = {k: None for k in GROUPED}
BODY8 = {"TF_VK_Q4": 0, "TF_VK_Q4_LM": 0, **PLAINLY}


def experts(bits):
    # The smallest cache Antar gives them: with less they can't be read in parts, and take minutes here.
    return {"TF_VK_EXP_BITS": bits, "TF_VK_EXP_Q2": None, "TF_VK_Q2_PACK": 0, "TF_VK_CACHE_MB": 640, **PLAINLY}


SWITCHES = {"TF_VK_SPIN": 1, "TF_VK_PIN": "auto", "TF_VK_PACK_PARTS": 4, "TF_VK_HEAD1B": 2, "TF_VK_SPLIT_MOE": 0, "TF_VK_PF_HIST": 1}
NONE = {"TF_VK_MTP": 0}
CHATS = {"TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1, "TF_VK_HEAD1B": 2, "TF_VK_SWITCHES": 23, "TF_VK_MAX_CTX": 8192, "TF_VK_BODY": "plain"}
CAREFUL = {"TF_VK_EXP_BITS": 3, "TF_VK_EXP_Q2": None, "TF_VK_CACHE_MB": 640, "TF_VK_BODY": "plain", **PLAINLY}
# name, settings on top of the usual ones, and whose reply it must be (None: only that one comes)
CASES = [
    ("usual", {}, None),
    ("no guesses", NONE, "usual"),
    ("two guesses", {"TF_VK_MTP_DEPTH": 2}, "usual"),
    ("three guesses", {"TF_VK_MTP_DEPTH": 3}, "usual"),
    ("up to three guesses", {"TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1}, "usual"),
    ("none ahead", {"TF_VK_PF_MAX": 0}, "usual"),
    ("four ahead", {"TF_VK_PF_MAX": 4, "TF_VK_PF_PAIR": 4}, "usual"),
    ("eight ahead", {"TF_VK_PF_MAX": 8, "TF_VK_PF_PAIR": 8}, "usual"),
    ("learns", {"TF_VK_PF_HIST": 1}, "usual"),
    ("two readers", {"TF_VK_IO_THREADS": 2}, "usual"),
    ("twelve readers", {"TF_VK_IO_THREADS": 12}, "usual"),
    ("four parts", {"TF_VK_PACK_PARTS": 4}, "usual"),
    ("watches the chip", {"TF_VK_SPIN": 1}, "usual"),
    ("fastest cores", {"TF_VK_PIN": "auto"}, "usual"),
    ("light guess", {"TF_VK_HEAD1B": 2}, "usual"),
    ("one go", {"TF_VK_SPLIT_MOE": 0}, "usual"),
    ("screen not first", {"TF_VK_QUEUE_LOW": 0}, "usual"),
    ("all switches", {**SWITCHES, "TF_VK_PF_MAX": 4, "TF_VK_PF_PAIR": 4}, "usual"),
    ("small cache", {"TF_VK_CACHE_MB": 330}, "usual"),
    ("looks at everything", {"TF_VK_LOOKBACK": 0}, "usual"),
    ("parts of 256", {"TF_VK_PREFILL_CHUNK": 256}, None),
    ("parts of 128", {"TF_VK_PREFILL_CHUNK": 128}, None),
    ("two words at a time", {"TF_VK_PREFILL_CHUNK": 0, **PLAINLY}, None),
    ("body as before", {"TF_VK_BODY": "plain"}, None),
    ("body as before, no guesses", {"TF_VK_BODY": "plain", **NONE}, "body as before"),
    ("as in chats on the S26 Ultra", CHATS, "body as before"),
    ("careful, no guesses", {**CAREFUL, **NONE}, None),
    ("careful", {**CAREFUL, **CHATS}, "careful, no guesses"),
    ("body 8", BODY8, None),
    ("body 8, no guesses", {**BODY8, **NONE}, "body 8"),
    ("body 8, three guesses, all switches", {**BODY8, **SWITCHES, "TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1}, "body 8"),
    ("experts 3", experts(3), None),
    ("experts 3, no guesses", {**experts(3), **NONE}, "experts 3"),
    ("experts 4", experts(4), None),
    ("experts 4, no guesses", {**experts(4), **NONE}, "experts 4"),
    ("experts 4, three guesses, all switches", {**experts(4), **SWITCHES, "TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1}, "experts 4"),
    ("body 8, experts 4", {**BODY8, **experts(4)}, None),
    ("body 8, experts 4, no guesses", {**BODY8, **experts(4), **NONE}, "body 8, experts 4"),
]


QUESTION = "long 700 the river ran down to the old stone well"


def settings(more):
    return {k: v for k, v in {**USUAL, **more}.items() if v is not None}


def only_rounding(like, more):
    """Whether two settings score a text alike, but for the last bits. And what was seen."""
    orders = [f"set {k} {v}" for k, v in settings(like).items()] + ["new", QUESTION, "set TF_VK_SCORE 400"]
    for i, env in enumerate((settings(like), settings(more))):
        orders += ["unload"] + [f"unset {k}" for k in {**settings(like), **settings(more)}]
        orders += [f"set {k} {v}" for k, v in env.items()] + [f"set TF_VK_SCORE_ALL {W}/all/t{i}.bin", "again" if i else "ask x"]
    text = run("check.so", orders, "case", 170)
    a, b = (scores_at(f"{W}/all/t{i}.bin") for i in (0, 1))
    if a is None or b is None:
        return False, "no scores"
    n = min(len(a), len(b))
    a, b = a[-n:], b[-n:]
    far = np.abs(a - b) / a.std()
    same = (a.argmax(1) == b.argmax(1)).mean()
    steps = "/".join(re.findall(r"VK_CHAT_SCORE.* steps=(\d+)", text))
    seen = f"over {n} words the scores differ by at most {far.max():.3f} of their spread, same first word {same:.1%}, steps {steps}"
    # Few words prove nothing: then the text got shorter than the part that is only read.
    return n >= 100 and far.max() < 0.05 and same > 0.98, seen


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--only", default="")
    p.add_argument("--part", default="1/1")
    a = p.parse_args()
    push(LIB, "check.so")
    at, of = map(int, a.part.split("/"))
    want = [c for c in CASES if a.only in c[0]]
    want = want[len(want) * (at - 1) // of:len(want) * at // of]
    need = {c[2] for c in want if c[2]}
    want = [c for c in CASES if c in want or c[0] in need]
    got, bad, t0 = {}, 0, time.time()
    for name, more, like in want:
        text = run("check.so", orders_for(settings(more), ["new", QUESTION]), "case", 170)
        r = re.search(r"reply ([0-9a-f]+) letters=(\d+) pieces=(\d+) rc=(\d+)", text)
        if not r or r[4] != "0" or int(r[2]) == 0:
            print(f"FAILED  {name}: {(r[0] if r else '')} {text[-500:]}")
            bad += 1
            continue
        got[name] = r[1]
        ok, said = like is None or got.get(like) == r[1], "" if like is None else f", as {like}"
        if not ok:
            ok, seen = only_rounding(next(c[1] for c in CASES if c[0] == like), more)
            said = f", parts from {like} by rounding: {seen}" if ok else f", not as {like}: {seen}"
        bad += not ok
        print(f"{'ok     ' if ok else 'WRONG  '} {name}: {r[2]} letters{said}", flush=True)
    print(f"{len(want)} settings, {bad} wrong, {time.time() - t0:.0f} s")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
