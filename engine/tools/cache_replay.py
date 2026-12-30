"""Replays an Antar expert recording against caches of other sizes and rules, on the laptop.

Input: a report file from Antar (its last section, "Expert recording") or a raw expert-trace.bin.
Each record is layer * 256 + expert in two bytes, low byte first, in the order the engine asked for them.

    python -I cache_replay.py <report.txt | trace.bin> [--slots 1000,2000,3000] [--slot-mb 0.7]

Rules tried: "lru" drops the expert unused longest. "lfu" drops the least used one, with counts halved every
`--age` uses, which is close to what the engine does (TF_VK_EVICT, lfu by default).
"""
import argparse
import base64
import collections
import re
import struct
import sys
import zlib


def read(path):
    data = open(path, "rb").read()
    mark = b"== Expert recording =="
    at = data.find(mark)
    if at < 0:
        return data
    body = data[at + len(mark):].split(b"\n", 2)[2]
    packed = re.sub(rb"[^A-Za-z0-9+/=]", b"", body.split(b"\n==")[0])
    return zlib.decompress(base64.b64decode(packed))


def lru(keys, slots):
    held, hits = collections.OrderedDict(), 0
    for k in keys:
        if k in held:
            hits += 1
            held.move_to_end(k)
        else:
            held[k] = True
            if len(held) > slots:
                held.popitem(last=False)
    return hits / len(keys)


def lfu(keys, slots, age):
    held, hits, n = {}, 0, 0
    for k in keys:
        n += 1
        if n % age == 0:
            for h in held:
                held[h] >>= 1
        if k in held:
            hits += 1
            held[k] += 16
        else:
            if len(held) >= slots:
                del held[min(held, key=held.get)]
            held[k] = 16
    return hits / len(keys)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("file")
    p.add_argument("--slots", default="1000,1500,2000,2500,3000,4000")
    p.add_argument("--slot-mb", type=float, default=0.0, help="MB one expert takes, to show sizes in MB too")
    p.add_argument("--age", type=int, default=4000)
    a = p.parse_args()
    raw = read(a.file)
    keys = struct.unpack("<%dH" % (len(raw) // 2), raw[: len(raw) // 2 * 2])
    if not keys:
        sys.exit("The recording is empty.")
    layers = collections.Counter(k >> 8 for k in keys)
    print("uses %d, different experts %d, layers %d" % (len(keys), len(set(keys)), len(layers)))
    top = collections.Counter(keys).most_common()
    for share in (0.5, 0.8, 0.95):
        need, got = 0, 0
        for _, c in top:
            need += 1
            got += c
            if got >= share * len(keys):
                break
        print("%d%% of all uses come from %d experts" % (share * 100, need))
    print("slots     MB    lru    lfu")
    for s in (int(x) for x in a.slots.split(",")):
        mb = "%6.0f" % (s * a.slot_mb) if a.slot_mb else "     -"
        print("%5d %s  %4.1f%%  %4.1f%%" % (s, mb, lru(keys, s) * 100, lfu(keys, s, a.age) * 100))


if __name__ == "__main__":
    main()
