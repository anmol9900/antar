#!/bin/sh
# Builds the engine's library on Windows from an engine checkout, without changing its files.
# Zig compiles one object; the NDK's clang links it (Zig's own link step can't find NDK .so files by path on Windows).
#
#   ENGINE=TensorFold-0.8   which checkout beside this script (default: TensorFold)
#   ABI=x86_64              for the emulator, without the NPU part (default: arm64)
#   MODE=ReleaseSafe        with checks for numbers out of range (default: ReleaseFast)
#   SKIP_SHADERS=1          keep the graphics programs built last time
#   NAME=antar_engine       the library's own name, for an app that holds two engines (default: tensorfold_vulkan)
# The phone's build of the default checkout goes to out/, every other one to out/<checkout>-<abi>/.
set -eu
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname -- "$0")" && pwd -W)
APPS=$(cd "$HERE/.." && pwd -W)
ENGINE=${ENGINE:-TensorFold}; ABI=${ABI:-arm64}; MODE=${MODE:-ReleaseFast}
LIB=lib${NAME:-tensorfold_vulkan}.so
ROOT="$HERE/$ENGINE"
SDK=${ANDROID_HOME:-$(cygpath -m "$LOCALAPPDATA")/Android/Sdk}
NDK="$SDK/ndk/27.2.12479018"
ZIG="$APPS/tools/zig-0.17.0/zig.exe"
TOOL="$NDK/toolchains/llvm/prebuilt/windows-x86_64"
SYSROOT="$TOOL/sysroot"
GLSLC="$NDK/shader-tools/windows-x86_64/glslc.exe"
API=31
case "$ABI" in
  arm64) CPU=aarch64; MCPU=${TF_CPU:-baseline} ;;
  x86_64) CPU=x86_64; MCPU=${TF_CPU:-x86_64_v2} ;;
  *) echo "ABI is arm64 or x86_64" >&2; exit 2 ;;
esac
if [ "$ENGINE-$ABI-$MODE" = TensorFold-arm64-ReleaseFast ]; then OUT="$HERE/out"; else OUT="$HERE/out/$ENGINE-$ABI"; fi
CLANG="$TOOL/bin/clang.exe"; TARGET="$CPU-linux-android"
mkdir -p "$OUT" "$ROOT/vulkan_m1/shaders/spv"
if [ "${SKIP_SHADERS:-0}" != 1 ]; then
  rm -f "$OUT/shader-failed"; n=0
  for f in "$ROOT"/vulkan_m1/shaders/*.comp; do
    b=$(basename "$f" .comp)
    case "$b" in dn_*) opt= ;; *) opt=-O ;; esac
    { "$GLSLC" --target-env=vulkan1.2 $opt "$f" -o "$ROOT/vulkan_m1/shaders/spv/$b.spv" || echo "$b" >> "$OUT/shader-failed"; } &
    n=$((n + 1)); if [ $((n % 8)) = 0 ]; then wait; fi
  done
  wait
  if [ -e "$OUT/shader-failed" ]; then echo "graphics programs that did not build:" $(cat "$OUT/shader-failed") >&2; exit 1; fi
fi
cat > "$OUT/libc.txt" <<LIBC
include_dir=$SYSROOT/usr/include
sys_include_dir=$SYSROOT/usr/include/$TARGET
crt_dir=$SYSROOT/usr/lib/$TARGET/$API
msvc_lib_dir=
kernel32_lib_dir=
gcc_dir=
darwin_sdk_dir=
cc_dir=$SYSROOT/usr/lib/$TARGET/$API
LIBC
"$CLANG" --target=$TARGET$API -O3 -fPIC -c "$ROOT/vulkan_m1/vk_layer0.c" -o "$OUT/vk_layer0.o"
if [ "$ABI" = arm64 ]; then
  "$CLANG" --target=$TARGET$API -O3 -fPIC -march=armv8.2-a+fp16 -c "$ROOT/vulkan_m1/vk_hmx_bridge.c" -o "$OUT/vk_hmx_bridge.o"
else
  "$CLANG" --target=$TARGET$API -O3 -fPIC -I "$ROOT/vulkan_m1" -c "$HERE/tests/laptop/no_npu.c" -o "$OUT/vk_hmx_bridge.o"
fi
"$ZIG" build-obj -fPIC -fcompiler-rt -O "$MODE" --name tensorfold \
  -target "$TARGET" -mcpu "$MCPU" --libc "$OUT/libc.txt" \
  -I "$ROOT/vulkan_m1" -I "$SYSROOT/usr/include" -lc \
  --dep qwen4 --dep hybrid_ngram --dep tokenizer --dep template --dep core \
  "-Mroot=$ROOT/vulkan_m1/vk_android_chat.zig" \
  --dep core --dep hybrid_ngram --dep sys "-Mqwen4=$ROOT/zig/qwen4_family.zig" \
  "-Mhybrid_ngram=$ROOT/zig/src/families/flashnext/ngram_geometry.zig" \
  --dep checkpoint_eos "-Mtokenizer=$ROOT/zig/src/core/tokenizer/tokenizer.zig" \
  "-Mcheckpoint_eos=$ROOT/zig/src/core/tokenizer/eos.zig" \
  --dep sys "-Mtemplate=$ROOT/zig/src/core/template/template.zig" \
  --dep bf16_round --dep sys --dep profile --dep save_guard --dep checkpoint_config "-Mcore=$ROOT/zig/src/core/root.zig" \
  "-Mbf16_round=$ROOT/zig/src/core/bf16_round.zig" "-Msys=$ROOT/zig/src/platform/sys.zig" \
  "-Mprofile=$ROOT/zig/src/core/profile.zig" "-Msave_guard=$ROOT/zig/src/core/save_guard.zig" \
  "-Mcheckpoint_config=$ROOT/zig/src/core/checkpoint_config.zig" \
  "-femit-bin=$OUT/tensorfold.o"
"$CLANG" --target=$TARGET$API -shared -o "$OUT/$LIB" \
  "$OUT/tensorfold.o" "$OUT/vk_layer0.o" "$OUT/vk_hmx_bridge.o" -lvulkan -lm -ldl -llog \
  -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-soname,"$LIB" -Wl,--no-undefined
"$TOOL/bin/llvm-strip.exe" --strip-unneeded "$OUT/$LIB"
ls -l "$OUT/$LIB"
"$TOOL/bin/llvm-nm.exe" -D --defined-only "$OUT/$LIB" | grep tf_
"$TOOL/bin/llvm-readelf.exe" -lW "$OUT/$LIB" | grep LOAD
