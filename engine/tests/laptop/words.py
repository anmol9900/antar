"""Gives the small model a vocabulary in which Antar's own texts are about as long as in Qwen's.

    python words.py <tokenizer.json of the small model> <new tokenizer.json>

tiny_model.c only knows single letters, which makes every text five times as long. For runs of the whole app that is too
long: this learns the common words of the texts that Antar gives to the model. The model itself stays as it is.
"""
import collections, glob, json, os, re, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
APP = os.path.join(HERE, "..", "..", "..", "Antar", "app", "src", "main")
SOURCES = ["assets/long-text.txt", "java/com/kaaldhwani/antar/bench/*.kt", "java/com/kaaldhwani/antar/agent/*.kt", "java/com/kaaldhwani/antar/models/Qwen4.kt"]
PIECE = re.compile(r"'(?:[sdmt]|ll|ve|re)| ?[^\W\d_]+| ?\d+| ?(?:[^\s\w]|_)+|\s+(?!\S)|\s+")


def letters():
    """How byte-level vocabularies write the 256 bytes."""
    own = list(range(33, 127)) + list(range(161, 173)) + list(range(174, 256))
    spare = iter(range(256, 512))
    return [chr(b) if b in own else chr(next(spare)) for b in range(256)]


def learn(texts, most):
    byte = letters()
    count = collections.Counter(p for t in texts for p in PIECE.findall(t))
    words = [([byte[b] for b in w.encode()], n) for w, n in count.items()]
    pairs, where = collections.Counter(), collections.defaultdict(set)
    for i, (w, n) in enumerate(words):
        for p in zip(w, w[1:]):
            pairs[p] += n
            where[p].add(i)
    merges = []
    while pairs and len(merges) < most:
        best = max(pairs, key=lambda p: (pairs[p], p))
        if pairs[best] < 1:
            break
        merges.append(best)
        for i in where.pop(best):
            w, n = words[i]
            for p in zip(w, w[1:]):
                pairs[p] -= n
            j, new = 0, []
            while j < len(w):
                if j + 1 < len(w) and (w[j], w[j + 1]) == best:
                    new.append(w[j] + w[j + 1])
                    j += 2
                else:
                    new.append(w[j])
                    j += 1
            words[i] = (new, n)
            for p in zip(new, new[1:]):
                pairs[p] += n
                where[p].add(i)
        pairs = collections.Counter({p: n for p, n in pairs.items() if n > 0}) if len(merges) % 200 == 0 else pairs
        pairs.pop(best, None)
    return merges, sum(len(w) * n for w, n in words)


def main():
    t0 = time.time()
    with open(sys.argv[1], encoding="utf-8") as f:
        t = json.load(f)
    texts = []
    for s in SOURCES:
        for path in sorted(glob.glob(os.path.join(APP, s))):
            with open(path, encoding="utf-8") as f:
                texts.append(f.read())
    old = t["model"]["vocab"]
    merges, length = learn(texts, len(old) - 256)
    names = [None] * len(old)
    for name, i in old.items():
        names[i] = name
    new = names[:256]
    for a, b in merges:
        if a + b not in new:
            new.append(a + b)
    known = set(new)
    new += [n for n in names[256:] if n not in known][: len(old) - len(new)]
    assert len(new) == len(old) == len(set(new))
    t["model"]["vocab"] = {n: i for i, n in enumerate(new)}
    t["model"]["merges"] = [f"{a} {b}" for a, b in merges]
    with open(sys.argv[2], "w", encoding="utf-8", newline="\n") as f:
        json.dump(t, f, ensure_ascii=False)
    size = sum(len(x.encode()) for x in texts)
    print(f"{len(merges)} words learned from {size} letters, which are {length} tokens now, {time.time() - t0:.0f} s")


if __name__ == "__main__":
    main()
