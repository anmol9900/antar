"""Checks the release file and puts it into dist/. Stops at the first thing that is wrong, and then copies nothing.

    gradlew spotlessCheck testDebugUnitTest verifyRoborazziDebug lintDebug assembleRelease -PphoneOnly
    python tools/release.py

It measures the new file against the last one that was sent: the same signer (or it won't install over it), the same
name, a higher number, no permission that is new without being named with --allow. And against the engines that were
built: Gradle has changed a library on its way into the file before.
"""
import argparse
import datetime
import hashlib
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ANTAR = Path(__file__).resolve().parent.parent
BUILT = ANTAR / "app/build/outputs/apk/release/app-release.apk"
LIBS = ANTAR / "app/src/main/jniLibs/arm64-v8a"
DIST = ANTAR / "dist"
TOOLS = Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk/build-tools/37.0.0"
JAVA = Path("C:/Program Files/Android/Android Studio/jbr/bin/java.exe")


def stop(why):
    sys.exit(f"STOPPED: {why}. Nothing was copied.")


def out(*command):
    r = subprocess.run([str(c) for c in command], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode:
        stop(f"{Path(command[0]).name} says: {(r.stdout + r.stderr)[-600:]}")
    return r.stdout


class Apk:
    def __init__(self, path):
        self.path = path
        about = out(TOOLS / "aapt2.exe", "dump", "badging", path)
        first = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", about)
        self.name, self.number, self.version = first[1], int(first[2]), first[3]
        self.permissions = set(re.findall(r"uses-permission: name='([^']+)'", about))
        self.debuggable = "application-debuggable" in about
        self.chips = re.findall(r"native-code: (.+)", about)
        signed = out(JAVA, "-jar", TOOLS / "lib/apksigner.jar", "verify", "--print-certs", path)
        self.signers = re.findall(r"certificate SHA-256 digest: (\w+)", signed)

    def libraries(self):
        with zipfile.ZipFile(self.path) as z:
            return {n.split("/")[-1]: z.read(n) for n in z.namelist() if n.startswith("lib/")}


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--allow", action="append", default=[], help="a new permission that is meant to be there")
    allowed = set(p.parse_args().allow)
    script = (ANTAR / "app/build.gradle.kts").read_text(encoding="utf-8")
    version = re.search(r'versionName = "([^"]+)"', script)[1]
    number = int(re.search(r"versionCode = (\d+)", script)[1])
    made = re.search(r'"MADE", "\\"([^\\]+)\\""', script)[1]
    today = datetime.date.today()
    if made != f"{today.day} {today:%b %Y}":
        stop(f"the About page would say it was made on {made}")
    goal = DIST / f"Antar-{version}.apk"
    if goal.exists():
        stop(f"{goal.name} is in dist already")
    source = max(f.stat().st_mtime for f in (ANTAR / "app/src/main").rglob("*") if f.is_file())
    if not BUILT.exists() or BUILT.stat().st_mtime < source:
        stop("the release file is older than the source")

    new = Apk(BUILT)
    last = max((Apk(f) for f in DIST.glob("Antar-*.apk")), key=lambda a: a.number)
    if (new.version, new.number) != (version, number):
        stop(f"it says version {new.version}, number {new.number}")
    if new.name != last.name or new.signers != last.signers or len(new.signers) != 1:
        stop(f"it can't be installed over {last.version}: name {new.name}, signer {new.signers}")
    if new.number <= last.number:
        stop(f"its number {new.number} isn't above {last.number} of {last.version}")
    if new.debuggable:
        stop("it is a debug build")
    if new.chips != ["'arm64-v8a'"]:
        stop(f"it is for {new.chips}")
    more = new.permissions - last.permissions
    if more - allowed:
        stop(f"new permissions: {', '.join(sorted(more - allowed))}")
    out(TOOLS / "zipalign.exe", "-c", "-P", "16", "4", BUILT)

    libraries, before = new.libraries(), last.libraries()
    for f in sorted(LIBS.glob("*.so")):
        if libraries.get(f.name) != f.read_bytes():
            stop(f"{f.name} in it isn't the one that was built")
    if b"stand-in" in libraries["libantar.so"]:
        stop("it holds the stand-in engine")
    strange = set(libraries) - set(before) - {f.name for f in LIBS.glob("*.so")}
    # An engine that the app no longer has must not come along from an older build.
    strange |= {n for n in libraries if n.startswith(("libtensorfold", "libantar_engine"))} - {f.name for f in LIBS.glob("*.so")}
    if strange:
        stop(f"unknown libraries: {', '.join(sorted(strange))}")

    shutil.copy2(BUILT, goal)
    data = goal.read_bytes()
    print(f"{goal}\nversion {new.version}, number {new.number}, after {last.version} ({last.number})")
    print(f"{len(data):,} bytes, sha256 {hashlib.sha256(data).hexdigest()}")
    print(f"signer {new.signers[0][:8]}, the same as before; permissions: {len(new.permissions)}, new: {sorted(more)}")
    for n, d in sorted(libraries.items()):
        print(f"  {n}: {len(d):,} bytes, {hashlib.sha256(d).hexdigest()[:8]}{'' if n in before else ', new'}")


if __name__ == "__main__":
    main()
