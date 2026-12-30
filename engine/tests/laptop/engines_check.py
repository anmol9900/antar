"""Both engines of the app in one process, in turn, with junk left in memory: each must answer as it does alone.

    python engines_check.py [--one FILE] [--two FILE]

The full test opens one engine after the other, and the second finds in memory what the first left there. A value that was
never set is zero in a fresh process, so only this shows it. The engines are the debug build's, the ones that the app
runs in the emulator. Needs what check.py needs.
"""
import argparse, os, re, sys
from check import HERE, orders_for, push, run
from replies_check import QUESTION, USUAL

APP = os.path.normpath(os.path.join(HERE, "../../../Antar/app/src/debug/jniLibs/x86_64"))
ASK = ["new", QUESTION]


def replies(text):
    return re.findall(r"reply ([0-9a-f]+) letters=(\d+) pieces=(\d+) rc=(\d+)", text)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--one", default=os.path.join(APP, "libantar_engine.so"))
    p.add_argument("--two", default=os.path.join(APP, "libantar_engine_3.so"))
    a = p.parse_args()
    push(a.one, "e1.so")
    push(a.two, "e2.so")
    once = orders_for(USUAL, ASK)
    # Engine 2.0 first: only it can pack the small model's experts, and the other then reads its file.
    alone = {e: replies(run(e, once, "engines")) for e in ("e2.so", "e1.so")}
    turns = ["e1.so", "e2.so", "e1.so", "e2.so", "e2.so", "e1.so"]
    orders = [o for e in turns for o in [f"use ./{e}", "dirty", *once]]
    text = run(turns[0], orders, "engines")
    got = replies(text)
    bad = 0
    for e, r in alone.items():
        ok = len(r) == 1 and r[0][3] == "0" and int(r[0][2]) > 20
        bad += not ok
        print(f"{'ok     ' if ok else 'WRONG  '} {e} alone: {r}")
    for i, e in enumerate(turns):
        ok = i < len(got) and [got[i]] == alone[e]
        bad += not ok
        print(f"{'ok     ' if ok else 'WRONG  '} turn {i + 1}, {e}: {'as alone' if ok else got[i] if i < len(got) else 'no reply'}")
    if bad:
        print(text[-1500:])
    print(f"{len(turns)} turns, {bad} wrong")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
