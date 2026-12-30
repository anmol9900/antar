#!/bin/sh
# Runs the NPU part on this computer with the chip imitated in C: packing, tiles, sums and opening. It can't show that the
# real chip understands our instructions; Antar checks that itself on the phone (tf_hmx_check in vk_hmx_bridge.c).
set -eu
cd "$(dirname "$0")"
OUT=../out
for clear in "" -DWITHOUT_CLEAR; do
    # Without the clearing the engine must notice it and refuse the NPU (-6).
    want=0; [ -z "$clear" ] || want=-6
    ../../../tools/zig-0.17.0/zig.exe cc -target x86-windows-gnu -mcpu=x86_64_v3 -O2 -w -fshort-enums -DTF_HMX_WORDS $clear \
        -Iinclude -idirafter ../include -I../../TensorFold/vulkan_m1/hmx npu_test.c -o "$OUT/npu_test$clear.exe"
    for store in "" clears; do
        echo "== ${clear:-with the clear}, a store ${store:-keeps} the sum"
        "$OUT/npu_test$clear.exe" $want $store
    done
done
echo "all four right"
