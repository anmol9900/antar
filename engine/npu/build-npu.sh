#!/bin/sh
# Builds libhmx_prefill_skel.so, the part of the engine that runs on the Hexagon v81 NPU, with the Zig that builds the
# rest of the engine: no Qualcomm SDK, Linux or Docker.
set -eu
cd "$(dirname "$0")"
ZIG="../../tools/zig-0.17.0/zig.exe"
SRC=../TensorFold/vulkan_m1/hmx
# Without hvx_ieee_fp: this chip has the vector unit's qf16 numbers, and the IEEE float set gives zeros.
CC="$ZIG cc -target hexagon-freestanding-none -mcpu=hexagonv81+hvx+hvxv81+hvx_length128b+hvx_qfloat"
FLAGS="-O3 -fPIC -fno-stack-protector -fno-sanitize=all -fshort-enums -fvisibility=hidden -Wall -Werror -Iinclude -I$SRC"
mkdir -p out
$CC $FLAGS -DTF_HMX_WORDS -c "$SRC/hmx_prefill_dsp.c" -o out/dsp.o
$CC $FLAGS -c skel.c -o out/skel.o
$ZIG ld.lld -m hexagonelf -shared --hash-style=sysv -Bsymbolic --gc-sections -z max-page-size=0x1000 \
    -z norelro -z separate-loadable-segments --no-rosegment -soname libhmx_prefill_skel.so \
    -T dynamic.ld -o out/libhmx_prefill_skel.so out/dsp.o out/skel.o
python -I finish_elf.py out/libhmx_prefill_skel.so
