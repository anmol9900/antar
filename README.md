# Antar

**A 35-billion-parameter AI model that runs fully on an Android phone.** No server, no account. Made by
**Anmol Sharma ([@anmol9900](https://github.com/anmol9900))**, and free for everyone to use, change and build on.

> **Tuned for one pair so far: the Samsung Galaxy S26 Ultra (12 GB) with Qwen 4 35B.** Every number below is from that
> pair. Another phone or another model needs a profile of its own to run well: see [Profiles](#profiles).

<p>
  <img src="app/src/test/screenshots/chat.png" width="24%" alt="A chat">
  <img src="app/src/test/screenshots/thinking-on.png" width="24%" alt="The model thinks on while the answer is there to read">
  <img src="app/src/test/screenshots/engine.png" width="24%" alt="The engine page">
  <img src="app/src/test/screenshots/controls.png" width="24%" alt="Every setting, and who set it">
</p>

*Pictures from the automatic tests, with made-up numbers and chats.*

## What I want to achieve

A phone should be able to run a large, capable AI model by itself: private, without internet, at a speed you can read
along with. The first goal was 5 to 10 tokens a second from a 35B model on a phone with 12 GB of memory. Real chats now
write 8 to 9.

The way there is to get the most out of the hardware that is already in your pocket, to be very careful with memory and
heat, and to keep the quality of the answers. Each model and each phone gets a profile, so more of them can follow. I
share it so that we can grow it together.

## What it does

- **Runs Qwen 4 35B on the phone.** The model is far bigger than the memory: its experts stay in storage and come in as they
  are needed, with a cache in between. Four smaller open models are listed too, and you can add your own, but only
  Qwen 4 35B is tuned.
- **Thinks on while you read.** When the time to think is up, it writes what it is sure of, and goes on thinking while that
  text types.
- **Goes on until the answer is done.** When a chat is full in the middle of an answer, the model notes how far it is, makes
  room and continues.
- **Says what it is doing:** reading, thinking or typing, in one line under the chat.
- **Shows every setting** and who set it: the model's profile, the phone's profile, or you.
- **Stays offline unless you allow it.** Internet is off at first, and the app asks before each search or page.
- **Tests itself:** speed, answers and heat in about 47 minutes, with a pause button.

## What it has reached

Measured on one Galaxy S26 Ultra (12 GB, Android 17) with Qwen 4 35B, from 28 to 30 December 2026:

| | Before | Now |
|---|---|---|
| Writing, in the full test | 10.9 tokens a second | **14.6 tokens a second** (+34%) |
| Copying text, in the full test | 12.4 tokens a second | **17.9 tokens a second** (+44%) |
| Writing in a long chat | 5.3 tokens a second at 2,200 tokens | **12.4 tokens a second** at 3,000 tokens, in the full test |
| Reading a long prompt | 18 tokens a second | **45 tokens a second** |
| Going on with a saved chat | 66 to 80 seconds until it starts | **about 2 seconds** |

- **Real chats write 8 to 9 tokens a second.** The full test runs with the best settings. Real chats get the same ones since
  version 1.0, but what that brings has not been measured yet.
- **47 GB of model, 12 GB of memory.** The engine keeps up to 2 GB of experts in a cache, and at least 1 GB of the phone's memory
  stayed free through the test.
- **Steady:** 41 tests in 16 minutes, interrupted five times and continued. No crash, and the battery stayed at 37 °C or below.

"Before" is the engine or version that the phone ran until then. The two copying figures and the two long chat figures were
taken with different settings, each the best of its time.

## What you should know first

- **It is young.** Version 1.1 passes 275 automatic tests, but two things have not been seen working on a phone yet:
  thinking on while you read, and going on until the answer is done.
- **It is tuned for one phone and one model.** It installs on 64-bit ARM phones with Android 12 or later, but nobody has
  tried another phone. If you do, please tell us how it went.
- **Qwen needs room:** about 47 GB to download and about 60 GB free while it is set up. **Uninstalling the app deletes the
  model.**
- The model runs at low precision to fit: 2-bit experts and a 4-bit body. It can be wrong, so check what matters.

## Profiles

A profile is a small file with the settings that were measured to work best. There are two kinds, and the app takes both
with its upload buttons:

- **For a model:** how many words to guess ahead, how much to read at once, the size of the cache, the length of a chat.
- **For a phone:** how much memory to keep free, and when to slow down for heat.

| | Status |
|---|---|
| Galaxy S26 Ultra with Qwen 4 35B | Tuned and measured, built into the app |
| Qwen 4 35B on other phones | Needs a phone profile, and its own measured model settings |
| Other models | Start with basic settings, and need a model profile |

The app's own tests help you find the right values. The form is in `profiles/`; a profile that you have measured is very
welcome here.

## Build it

You need Android Studio's JDK 21, the Android SDK with platform 37, and the NDK. The engine files for the phone are in the
repository, so you don't have to build them.

```
./gradlew assembleRelease -PphoneOnly
```

The file is signed with your own debug key. It can't be installed over a copy that somebody else has signed.

To change the engine too: get [TensorFold](https://github.com/ashhart/TensorFold) at commit
`8f0698427eac546e8460970a489c0391b0a94628` into `engine/TensorFold-0.8`, apply `engine/antar-engine-1.0.patch`, put Zig
0.17.0 into `tools/zig-0.17.0`, and see `engine/build-engine.sh`. Those scripts were written for Windows with Git Bash.

| Folder | What is in it |
|---|---|
| `app/` | The app, in Kotlin, with some C |
| `engine/` | The changes to the engine, the part for the phone's NPU, and their checks |
| `profiles/` | Settings for a phone and for a model, as the app takes them |
| `licenses/` | The licences of the work Antar is built on |

## What inspired it

- **[TensorFold](https://github.com/ashhart/TensorFold)**: the engine that Antar's own is built on.
- **[LocalMaxxer](https://github.com/LocalMaxxer/LocalMaxxer)**: the spark. It shows what a home computer can do with a large
  model, and I wanted that on a phone.
- **[colibrì](https://github.com/JustVugg/colibri)**: keeping the memory of a chat, and streaming a model from storage.
- **[BigMoeOnEdge](https://github.com/Helldez/BigMoeOnEdge)**: a setting stays only if it wins a real comparison.
- **[hexqwen](https://github.com/MrOplus/hexqwen)**: what is worth measuring on this chip.
- **[llama.cpp](https://github.com/ggml-org/llama.cpp)**: how to look for better ways of rounding.
- **The paper on asynchronous reasoning** ([arXiv 2512.10931](https://arxiv.org/abs/2512.10931)): thinking on while the
  answer is being written.
- **Apple's memory management** on the Mac and the iPhone: the bar for being careful with memory.

Only TensorFold's code is in Antar. The others gave ideas, and Antar's code for them is its own.

## Use it, share it, credit it

Antar is under the [Apache License 2.0](LICENSE). Use it as you please, in your own products too. When you pass it on, or
something made from it, keep the [NOTICE](NOTICE) file and say what you changed. A line like this is welcome:

> Built on [Antar](https://github.com/anmol9900/antar) by Anmol Sharma (@anmol9900).

Antar itself stands on the work of others, above all **TensorFold**: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

If it is useful to you, a star helps others find it. To grow it together, see [CONTRIBUTING.md](CONTRIBUTING.md).
