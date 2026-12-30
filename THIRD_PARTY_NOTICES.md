# The work of others in Antar

## Code

- **[TensorFold](https://github.com/ashhart/TensorFold)**, Apache License 2.0 (MIT before 0.6.0). The engine files in
  `app/src/main/jniLibs/arm64-v8a/` are built from its commit `8f0698427eac546e8460970a489c0391b0a94628` with the changes
  in `engine/antar-engine-1.0.patch` (Antar Engine 3.0) and `engine/antar-engine-0.10.patch` (Antar Engine 2.0).
  `libhmx_prefill_skel.so` is built from its `vulkan_m1/hmx` and from `engine/npu/`. `app/src/main/cpp/draft_head.c` is a
  port of its `requant_mtp_nvfp4.py`. Its notices and licences: `licenses/TensorFold/`.
- **[LLVM](https://llvm.org)**, Apache License 2.0 with LLVM exceptions. The instruction words in
  `engine/npu/include/hmx_words.h` come from its Hexagon tables; the file names the commit.
- **npu-cleanroom-kit**, MIT, (c) 2026 npu-cleanroom-kit contributors. The layouts in `engine/npu/include/tf_dsp.h` were
  checked against its headers.
- The Android libraries are named with their versions in `gradle/libs.versions.toml` and are fetched when you build.

## Ideas

Antar learned from these and wrote its own code: [LocalMaxxer](https://github.com/LocalMaxxer/LocalMaxxer),
[colibrì](https://github.com/JustVugg/colibri), [BigMoeOnEdge](https://github.com/Helldez/BigMoeOnEdge),
[hexqwen](https://github.com/MrOplus/hexqwen), [llama.cpp](https://github.com/ggml-org/llama.cpp) and the paper on
asynchronous reasoning, [arXiv 2512.10931](https://arxiv.org/abs/2512.10931). The README says what each one gave.

## Not in this repository

No model is included. The app downloads models from Hugging Face when you ask it to, and each has its own licence, which
the app shows. Nothing of Qualcomm's SDKs is included. Qualcomm, Hexagon, Adreno, Samsung and Galaxy are trademarks of
their owners, who have nothing to do with this project.
