#!/bin/sh
# Puts the small test model where Antar's debug build looks for Qwen, or back (first argument "back").
# It is moved, not copied: the emulator has no room for two. Android copies it all the same when it goes from one part of
# the storage to another, and fills the holes of the packed experts with zeros, 10 GB of them. So that file is left out;
# the engine makes it anew at the next load, which takes about a minute.
set -eu
export MSYS_NO_PATHCONV=1
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
HOME_DIR=/data/data/com.kaaldhwani.antar
MODEL=$HOME_DIR/files/models/qwen4-35b-a3b
TINY=/data/local/tmp/antar/tiny
sh_() { "$ADB" -s "${SERIAL:-emulator-5554}" shell "$1"; }
if [ "${1:-}" = back ]; then
  sh_ "[ -d $MODEL ] && rm -f $MODEL/.test-model $MODEL/experts_q2.bin $MODEL/experts_q3.bin && mv $MODEL $TINY && chown -R root:root $TINY && chcon -R u:object_r:shell_data_file:s0 $TINY; ls $TINY | head -3"
else
  sh_ "[ ! -e $MODEL ] || rmdir $MODEL" # something else is in it: look first
  sh_ "mkdir -p $HOME_DIR/files/models && rm -f $TINY/experts_q2.bin $TINY/experts_q3.bin && mv $TINY $MODEL && touch $MODEL/.test-model && chown -R \$(stat -c %u:%g $HOME_DIR/files) $HOME_DIR/files/models && restorecon -RF $HOME_DIR/files/models; ls -la $MODEL | head -12"
fi
