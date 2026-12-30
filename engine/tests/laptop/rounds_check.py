"""An answer in parts, with more thinking in between, and reading a chat before the next question comes.

    python rounds_check.py [--only WORD]

For each way of writing: a thought that reaches its limit gives a first part of the answer that ends soon after TF_VK_PART
tokens. Told to think on, the engine goes on from what it knows, without reading the chat again, and says the same whether
it kept it in memory or in a file. A chat read ahead gives the same next reply as one that was not. Needs what check.py needs.
"""
import argparse, re, sys, time
from check import BASE, LIB, W, adb, orders_for, push, run
from pause_check import DRAWN, replies

FAST = {"TF_VK_MTP_DEPTH": 3, "TF_VK_MTP_ADAPT": 1, "TF_VK_HEAD1B": 2, "TF_VK_SWITCHES": 23}
WAYS = {"one guess": {}, "three guesses, light": FAST, "three guesses, light, drawn": {**FAST, **DRAWN}}
MEM = f"{W}/all/mem.bin"
BUDGET, PART = 24, 12
THINK = {"TF_VK_THINK": "high", "TF_VK_THINK_BUDGET": BUDGET, "TF_VK_CHAT_MAX_TOKENS": 300, "TF_VK_PART": PART, "TF_VK_PART_WORDS": " so far so good "}
ASK = "ask the river ran down to the old stone well and nobody"
TELL = ["tell think on from there and write only what comes next", "unset TF_VK_PART"]
FIRST = ["new", "set TF_VK_PART %d" % PART, ASK]
RUNS = {
    "memory": FIRST + TELL + ["more"],
    "file": FIRST + [f"save {MEM} 0", "unload"] + TELL + ["more"],
    "plain chat": ["unset TF_VK_THINK", "new", "set TF_VK_CHAT_MAX_TOKENS 9", "long 900 so", "ask and then"],
    "read ahead": ["new", "long 900 so", "ahead", "ask and then"],
    # A made-up word may be other tokens when it is read than when it was written, so this has its own reply to match.
    "read again": ["new", "long 900 so", "unload", "ask and then"],
    "read ahead, all of it": ["new", "long 900 so", "unload", "set TF_VK_STATE_FILES ", "ahead", "ask and then"],
}


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--only", default="", metavar="WORD", help="only the ways with this in their name")
    only = p.parse_args().only
    push(LIB, "check.so")
    bad = n = 0
    t0 = time.time()

    def say(ok, what):
        nonlocal bad, n
        n, bad = n + 1, bad + (not ok)
        print(("ok     " if ok else "WRONG  ") + what)

    for name, env in WAYS.items():
        if only not in name:
            continue
        adb("shell", f"rm -rf {W}/all; mkdir -p {W}/all")
        full = {**BASE, "TF_VK_PREFILL_CHUNK": 128, "TF_VK_CACHE_MB": 1000, **env, **THINK, "TF_VK_STATE_FILES": MEM}
        orders = [x for what, how in RUNS.items() for x in [f"say == {what}"] + how]
        text = run("check.so", orders_for(full, orders), "rounds", 170, show=1 << 20)
        out, _, err = text.partition("end ")
        said = dict(zip(*[iter(re.split(r"^== (.*)$", out + "\n", flags=re.M)[1:])] * 2))
        logs = dict(zip(*[iter(re.split(r"^== == (.*)$", err, flags=re.M)[1:])] * 2))
        got = {k: replies(v) for k, v in said.items()}
        if any(len(got.get(k, [])) != 2 or any(r[3] != "0" for r in got[k]) for k in RUNS):
            say(False, f"{name}: a reply is missing: { {k: [r[1:5] for r in got.get(k, [])] for k in RUNS} }")
            for k, v in logs.items():
                print(f"== {k}\n" + "\n".join(re.findall(r"VK_CHAT_(?!READING).*|.*(?:rror|ERR|panic).*", v)))
            continue
        first, more = got["memory"]
        thought = re.search(r"VK_CHAT_THOUGHT.*", logs["memory"])
        part = first[5].partition("</think>")[2]
        extra = int(first[2]) - BUDGET
        say("so far so good" in first[5] and extra <= 12 + PART * 3 // 2, f"{name}: the first part ends after {first[2]} words: {part.strip()[:50]!r}")
        reads = re.findall(r"VK_CHAT_READING done=(\d+) total=(\d+) from=(\w+)", logs["memory"])
        known, total, where = [r for r in reads if r[1] == reads[-1][1]][0]
        say(where == "memory" and 0 < int(total) - int(known) < 60, f"{name}: thinking on it read {int(total) - int(known)} of {total}, from {where}. {thought[0] if thought else ''}")
        say(got["file"][1][:2] == more[:2] and got["file"][0][:2] == first[:2], f"{name}: the same from a file, {more[2]} words")
        plain = got["plain chat"]
        for k, like in (("read ahead", plain), ("read ahead, all of it", got["read again"])):
            line = re.search(r"VK_CHAT_READ_AHEAD.*", logs[k])
            say(bool(line) and got[k][1][:2] == like[1][:2], f"{name}: {k}: {line[0] if line else 'nothing'}")
        for line in re.findall(r"VK_CHAT_ERROR.*|VK_STATE_LOADED error.*|VK_STATE_SAVED error.*", text):
            print("      ", line)
    print(f"{n} checks, {bad} wrong, {time.time() - t0:.0f} s")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
