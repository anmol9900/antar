"""Pausing a reply anywhere and going on must give the reply that comes without a pause, to the last word.

One exception: when the words are drawn and the engine has to read them again, in one go this time, the scores differ in
their last bits, and in a long reply that tips a draw sooner or later. Wrong bookkeeping (the dice, or which words came
already) would show at the first word after the pause, so there the reply has to stay the same for a good while. For
the same reason a scored text that is stopped in its middle may differ from there on, but only in the last digits.

    python pause_check.py [--only WORD]

For each way of writing (guesses one or three words ahead, drawn words, thinking): once without a pause; standing still;
stopped and gone on from memory; stopped, saved, engine let go, gone on from the file; the same without the file, so that
the words are read again; and all of it twice in one reply. Then the same for scoring a text. Needs what check.py needs.
"""
import argparse, re, sys, time
from check import BASE, GROUPED, LIB, W, adb, orders_for, push, run
import os

HERE = os.path.dirname(os.path.abspath(__file__))
MEM, REPLY = f"{W}/all/mem.bin", f"{W}/all/reply.bin"
ASK = "ask the river ran down to the old stone well and nobody"
DRAWN = {"TF_VK_TEMPERATURE": 1, "TF_VK_TOP_P": 0.95, "TF_VK_TOP_K": 20, "TF_VK_SEED": 7, "TF_VK_PRESENCE": 1.5}
CHATS = {"TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1, "TF_VK_HEAD1B": 2, "TF_VK_SWITCHES": 23}
WAYS = {
    "one guess": {},
    "three guesses": {"TF_VK_MTP_DEPTH": 3},
    "drawn words": DRAWN,
    "as in chats": {**DRAWN, **CHATS},
    "as in chats, thinking": {**DRAWN, **CHATS, "TF_VK_THINK": "high", "TF_VK_THINK_BUDGET": 20},
    "thinking, three guesses": {**DRAWN, "TF_VK_THINK": "high", "TF_VK_THINK_BUDGET": 20, "TF_VK_MTP_DEPTH": 3},
}
WHOLE = ["new", ASK]
STOPS = [
    ("standing still", ["new", "pause 9 1500", ASK]),
    ("from memory", ["new", "stop 11", ASK, "again"]),
    ("from the file", ["new", "stop 14", ASK, f"save {MEM} 0", "unload", "again"]),
    ("read again", ["new", "stop 17", ASK, "unload", f"set TF_VK_STATE_FILES {W}/all/none", "again", f"set TF_VK_STATE_FILES {MEM}"]),
    ("three times", ["new", "stop 1", ASK, "stop 6", "again", f"save {MEM} 0", "unload", "stop 2", "again", f"save {MEM} 0", "unload", "again"]),
]


GOOD_WHILE = 120  # letters, some twenty words


def replies(text):
    return re.findall(r"reply ([0-9a-f]+) letters=(\d+) pieces=(\d+) rc=(\d+)([^\n]*)\n\[\[(.*?)\]\]\n", text, re.S)


def same_for(a, b):
    return next((i for i, (x, y) in enumerate(zip(a, b)) if x != y), min(len(a), len(b)))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--only", default="")
    only = p.parse_args().only
    push(LIB, "check.so")
    bad = n = 0
    t0 = time.time()
    for name, env in WAYS.items():
        if only not in name:
            continue
        adb("shell", f"rm -rf {W}/all; mkdir -p {W}/all")
        full = {**BASE, **GROUPED, **env, "TF_VK_CACHE_MB": 1000, "TF_VK_CHAT_MAX_TOKENS": 30 if "TF_VK_THINK" not in env else 300, "TF_VK_STATE_FILES": MEM, "TF_VK_REPLY": REPLY, "TF_VK_STEPS_OUT": f"{W}/all/steps.bin"}
        orders = ["say whole"] + WHOLE
        for what, how in STOPS:
            orders += [f"say {what}"] + how
        text = run("check.so", orders_for(full, orders), "pause", 170, show=1 << 20)
        parts = re.split(r"^(whole|" + "|".join(s[0] for s in STOPS) + r")$", re.split(r"^end \d+$", text, flags=re.M)[0], flags=re.M)
        got = dict(zip(parts[1::2], parts[2::2]))
        want = replies(got.get("whole", ""))
        if not want or want[-1][3] != "0":
            print(f"FAILED {name}: no reply\n{text[-700:]}")
            bad += 1
            continue
        print(f"       {name}: {want[-1][2]} words, {want[-1][1]} letters")
        for what, _ in STOPS:
            r = replies(got.get(what, ""))
            n += 1
            ok = bool(r) and r[-1][:2] == want[-1][:2] and r[-1][3] == "0" and (what != "standing still" or "stood still" in r[-1][4])
            note = ""
            if not ok and what == "read again" and "TF_VK_TEMPERATURE" in env and len(r) == 2 and r[-1][3] == "0":
                on = same_for(want[-1][5], r[-1][5]) - len(r[0][5])
                ok, note = on >= GOOD_WHILE, f", the same for {on} letters after the pause, then a draw tips"
            bad += not ok
            print(f"{'ok    ' if ok else 'WRONG '} {name}, {what}: " + (" + ".join(x[2] for x in r) or "nothing") + note)
        for line in re.findall(r"VK_CHAT_ERROR.*|VK_STATE_LOADED error.*|VK_STATE_SAVED error.*", text):
            print("      ", line)
        if "TF_VK_THINK" not in env:
            from_ = re.findall(r"VK_CHAT_GOES_ON .*from=(\w+)", text)
            ok = from_ == ["memory", "file", "nothing", "memory", "file", "file"]
            bad += not ok
            print(f"{'ok    ' if ok else 'WRONG '} went on from: {', '.join(from_)}")
    if only in "scoring":
        adb("shell", f"rm -rf {W}/all; mkdir -p {W}/all")
        full = {**BASE, **GROUPED, "TF_VK_CACHE_MB": 1000, "TF_VK_SCORE": 100, "TF_VK_SCORE_DRAFT": 1}
        def files(i, **more): return {**full, "TF_VK_SCORE_OUT": f"{W}/all/{i}.bin", "TF_VK_SCORE_TOPS": f"{W}/all/tops{i}.bin", **more}
        whole = orders_for(files(0), ["long 200 "])
        # The first stop comes while it reads, the second one while it scores: when that is depends on the computer.
        text = run("check.so", whole, "pause", 170)
        took = {k: int(v) for k, v in re.findall(r"\b(total_ms|read_ms|steps|step_us)=(\d+)", text)}
        loads, reads, scores = took["total_ms"], took["read_ms"], took["steps"] * took["step_us"] / 1000
        def stopped(i, ms): return orders_for(files(i, TF_VK_SCORE_REF=f"{W}/all/tops0.bin"), ["new", f"stopms {ms:.0f}", "long 200 ", "set TF_VK_SCORE_MORE 1", "unload", "again", "unset TF_VK_SCORE_MORE"])
        text += run("check.so", stopped(1, loads + reads / 2), "pause", 170)
        # A busy computer reads slower than it did just now, and the stop misses the scoring: then once more, by the time it took.
        for _ in range(4):
            more = run("check.so", stopped(2, loads + reads + scores / 2), "pause", 170)
            if "whole=0" in more:
                break
            reads = int(re.findall(r"\bread_ms=(\d+)", more)[-1])
        text += more
        lines = re.findall(r"VK_CHAT_SCORE (.*)", text)
        def of(line): return re.sub(r" (whole|before|share|step_us|steps|missing_us|wait_us|read|read_ms|read_loads|hits|misses|far|draft_us|guesses)=\S+", "", line)
        same = adb("shell", f"cd {W}/all; cmp tops0.bin tops1.bin && echo same").stdout.split()
        def number(name, line): return float(re.search(rf" {name}=(-?[\d.]+)", " " + line)[1])
        done = [x for x in lines if "whole=1" in x]
        cut = [x for x in lines if "whole=0" in x]
        near = all(number("far", x) < 0.001 and abs(number("share", x) - number("share", done[0])) < 0.001 for x in done[1:])
        ok = len(done) == 3 and len(cut) == 1 and len({of(x) for x in done}) == 1 and near and same == ["same"]
        n += 2
        bad += not ok
        print(f"{'ok    ' if ok else 'WRONG '} scoring, stopped while reading and while scoring, and gone on")
        for x in lines:
            print("      ", x)
        if not ok:
            print(same, text[-500:])
    print(f"{n} ways, {bad} wrong, {time.time() - t0:.0f} s")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
