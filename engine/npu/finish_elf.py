"""Marks the library with the Hexagon version tag that Qualcomm's own linker writes, and checks what it needs."""

import struct
import sys

DT_HEXAGON_VER = 0x70000001
# What the DSP's system software provides (public names). Anything else would stop the library from loading.
PROVIDED = {
    "HAP_power_set", "memset", "memcpy", "crm_query_capability", "compute_resource_attr_init_v2",
    "compute_resource_attr_init", "compute_resource_attr_set_vtcm_param", "compute_resource_attr_set_hmx_param",
    "compute_resource_acquire", "compute_resource_attr_get_vtcm_ptr", "compute_resource_release", "crm_hmx_lock4",
    "crm_hmx_unlock4", "crm_hmx_lock3", "crm_hmx_unlock3", "compute_resource_hmx_lock", "compute_resource_hmx_unlock",
}

path = sys.argv[1]
data = bytearray(open(path, "rb").read())
assert data[:6] == b"\x7fELF\x01\x01", "not a 32-bit little-endian library"
machine, = struct.unpack_from("<H", data, 18)
flags, = struct.unpack_from("<I", data, 36)
assert machine == 164 and flags & 0xFFF == 0x81, f"not for Hexagon v81: {machine} {flags:#x}"

phoff, = struct.unpack_from("<I", data, 28)
phnum, = struct.unpack_from("<H", data, 44)
segments = [struct.unpack_from("<8I", data, phoff + 32 * i) for i in range(phnum)]


def offset(address):
    for kind, off, vaddr, _, size, *_ in segments:
        if kind == 1 and vaddr <= address < vaddr + size:
            return off + address - vaddr
    raise ValueError(hex(address))


_, dyn, _, _, dyn_size, *_ = next(s for s in segments if s[0] == 2)
entries = [struct.unpack_from("<2I", data, dyn + i) for i in range(0, dyn_size, 8)]
end = next(i for i, e in enumerate(entries) if e[0] == 0)
if all(tag != DT_HEXAGON_VER for tag, _ in entries):
    assert len(entries) >= end + 2, "no room for the version tag"
    struct.pack_into("<2I", data, dyn + 8 * end, DT_HEXAGON_VER, 3)
    open(path, "wb").write(data)

table = dict(entries[:end])
assert 1 not in table, "needs another library"
symbols, names = offset(table[6]), offset(table[5])
_, count = struct.unpack_from("<2I", data, offset(table[4]))
needs, gives = set(), set()
for i in range(1, count):
    name, value, _, info, _, section = struct.unpack_from("<3I2BH", data, symbols + 16 * i)
    text = bytes(data[names + name:data.index(0, names + name)]).decode()
    (needs if section == 0 else gives).add(text)
assert needs <= PROVIDED, f"unknown to the DSP: {sorted(needs - PROVIDED)}"
assert gives == {"hmx_prefill_skel_invoke"}, f"offers {sorted(gives)}"
print(f"{len(data)} bytes, needs {len(needs)} system functions, offers {', '.join(gives)}")

# The matrix unit's words must each start a packet of their own: a word ends its packet when bits 14-15 are 11 (or 00,
# two short instructions in one).
code_at, code_size = next((s[1], s[4]) for s in segments if s[0] == 1 and s[6] & 1)
sh_off, = struct.unpack_from("<I", data, 32)
sh_num, = struct.unpack_from("<H", data, 48)
sections = [struct.unpack_from("<10I", data, sh_off + 40 * i) for i in range(sh_num)]
found = {"scale": 0, "clear": 0, "multiply": 0, "store": 0}
packets = longest = 0
for _, kind, attributes, _, start, size, *_ in sections:
    if kind != 1 or not attributes & 4:
        continue
    words = struct.unpack_from(f"<{size // 4}I", data, start)
    packet = []
    for w in words:
        packet.append(w)
        assert len(packet) <= 4 or not any(packet), "a packet of more than four instructions"
        if w >> 14 & 3 not in (0, 3):
            continue
        packets += 1
        longest = max(longest, len(packet))
        names = {0x9200C3FE: "scale", 0xA6E0C013: "clear", 0x920140E4: "multiply", 0xA6E0E104: "store"}
        for i, x in enumerate(packet):
            if x in names:
                want = [0x920140E4, 0x9202E0EF] if names[x] == "multiply" else [x]
                assert i == 0 and packet == want, "a matrix instruction shares its packet"
                found[names[x]] += 1
        packet = []
assert all(found.values()), found
assert found["clear"] == found["store"], "every sum must start from nothing"
print(f"{packets} packets, matrix instructions: {found}")
