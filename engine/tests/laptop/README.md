# Engine checks on the laptop

The whole engine runs here in an Android emulator on the laptop's AMD chip, with a small made-up model that has the real
one's shapes and number formats (3 layers, 8,192 words). That shows whether two builds, or two settings, give the same
numbers. It says nothing about speed, heat or the phone's own graphics driver, and its answers mean nothing.

1. Build the engine for the emulator, in `engine/`: `ENGINE=TensorFold-0.8 ABI=x86_64 SKIP_SHADERS=1 NAME=antar_engine_3 sh build-engine.sh`
   (without `SKIP_SHADERS` after a change to a graphics program).
2. `start-emulator.ps1`. Stop it before any Gradle build: the laptop hasn't the memory for both.
3. Once, make the model there. Both small programs are built with the NDK's clang
   (`--target=x86_64-linux-android33 -O2 -Wall`, `-ldl` for `engine_run`, `-lm` for `tiny_model`):
   `tiny_model /data/local/tmp/antar/tiny`, about 2.3 GB, the same bytes every time.
4. `python check.py`: 17 settings against the plain way of reading the same text, about 20 minutes.
   `python pause_check.py`: every way to pause a reply or a scored text and go on, about 10 minutes.
   `python replies_check.py`: a reply with every engine setting of the Controls page, about 8 minutes.
   `python overlay_check.py`: an add-on against the same weights written into the model, about 2 minutes.
   `python rounds_check.py`: an answer in parts with more thinking in between, and reading ahead, about 4 minutes.
   `python engines_check.py`: the app's two engines in turn in one process, as in the full test, about 2 minutes.

`check.py --between "" "TF_VK_BODY=plain"` compares any settings with each other; `--only WORD` picks cases.

**With range checks:** build with `MODE=ReleaseSafe NAME=safe2` as well, and give the checks that file in `ENGINE_LIB`. The
engine then stops at the first number out of range or missing value, and names the place. The usual build has no such
checks and would go on with whatever lies there. `replies_check.py` reaches the most code in the least time.

**The phone's own file:** `start-emulator.ps1 -Phone` starts another emulator, with Android 17, that translates programs made
for the phone's processor. There the very file that goes into the app can be checked, not only its twin for the laptop:
make the small model and `engine_run` there first (this `engine_run` with `--target=aarch64-linux-android33`, both with
`-Wl,-z,max-page-size=16384`), then give the checks `Antar/app/src/main/jniLibs/arm64-v8a/libantar_engine_3.so` in
`ENGINE_LIB` and `SLOWER=5`. The graphics chip is still the laptop's, so this says nothing about the phone's. The app
itself opens there without a model, which is enough to try an update over the last version.

The engine's own small tests (`zig test`): `vk_pick` and `vk_squeeze` run on Windows. `vk_held`, `vk_state` and `vk_overlay`
are built with `-target x86_64-linux-musl -lc --test-no-exec` and run in the emulator. `chat_prompt_test` runs on Windows with
the model's own template (`QWEN_DIR`): the test model's simpler one accepts more, so only this shows whether Qwen takes a
chat of a new shape.

`engine_run` alone answers a file of orders (listed at the top of `engine_run.c`), also with two engines in turn (`use`), and
with junk where the engine keeps its variables (`dirty`), as in an app that has been running for a while. That found the
crash of 29 Dec: three loops went over 40 layers whatever the model has, and this one has 3. Qwen has 40, so the phone
was never at risk. Engine 2.0 and later are corrected. The range checks also found a time that dipped below zero for a moment
while a text is scored; the sum came out right all the same.
`../qsa-check.sh` and `../lookback-check.sh` check the programs that look back at the chat, one at a time.

To try Antar itself with the real engine: `start-emulator.ps1 -App`, the engines for x86_64 in
`Antar/app/src/debug/jniLibs/x86_64/`, and the small model in the app's model folder with an empty file `.test-model`
beside it, which only debug builds take. See `app-with-tiny-model.sh`. First give the model the words of Antar's own texts
(`words.py`), or every text is five times as long as in Qwen.
