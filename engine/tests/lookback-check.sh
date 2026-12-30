#!/usr/bin/env bash
# Builds and runs lookback_check.c on this computer's graphics card (Windows, any Vulkan 1.2 card).
# Nothing here goes into the app. Work files go to $1 (default: a folder under %TEMP%).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
APPS="$(cd "$HERE/../.." && pwd)"
ROOT="$HERE/../${ENGINE:-TensorFold-0.8}/vulkan_m1"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
NDK="$SDK/ndk/27.2.12479018"
ZIG="$APPS/tools/zig-0.17.0/zig.exe"
GLSLC="$NDK/shader-tools/windows-x86_64/glslc.exe"
OUT="${1:-$TEMP/antar-lookback-check}"
mkdir -p "$OUT/inc" "$OUT/spv"

# Vulkan's headers come with the NDK; only those, or the NDK's C headers would shadow the Windows ones.
cp -r "$NDK/toolchains/llvm/prebuilt/windows-x86_64/sysroot/usr/include/vulkan" "$OUT/inc/"
cp -r "$NDK/toolchains/llvm/prebuilt/windows-x86_64/sysroot/usr/include/vk_video" "$OUT/inc/" 2>/dev/null || true
# vk_layer0.c asks Android for the phone's heat and uses a POSIX signal. Neither exists here; both are left out.
cat > "$OUT/inc/dlfcn.h" <<'H'
#pragma once
#include <signal.h>
#include <stddef.h>
#define RTLD_LAZY 1
static inline void *dlopen(const char *n, int f) { (void)n; (void)f; return NULL; }
static inline void *dlsym(void *l, const char *n) { (void)l; (void)n; return NULL; }
#ifndef SIGUSR1
#define SIGUSR1 10
#endif
struct sigaction { void (*sa_handler)(int); int sa_flags; };
static inline int sigaction(int s, const struct sigaction *a, void *o) { (void)s; (void)a; (void)o; return 0; }
H
{
  echo "LIBRARY vulkan-1.dll"; echo "EXPORTS"
  grep -oh "vk[A-Z][A-Za-z0-9]*(" "$ROOT/vk_layer0.c" | tr -d '(' | sort -u
} > "$OUT/vulkan-1.def"
"$ZIG" dlltool -d "$OUT/vulkan-1.def" -l "$OUT/libvulkan-1.a" -m i386:x86-64

for s in qsa_attn qsa_index qsa_pick qsa_attn_ix; do
  "$GLSLC" --target-env=vulkan1.2 -O -I "$ROOT/shaders" "$ROOT/shaders/$s.comp" -o "$OUT/spv/$s.spv"
done
"$ZIG" cc -target x86_64-windows-gnu -O2 -I "$OUT/inc" -I "$ROOT" \
  "$HERE/lookback_check.c" "$ROOT/vk_layer0.c" "$OUT/libvulkan-1.a" -o "$OUT/lookback_check.exe"
"$OUT/lookback_check.exe" "$OUT/spv"
