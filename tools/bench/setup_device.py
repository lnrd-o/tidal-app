"""
Prepares a phone for the study: installs the app and its test APK (keeping the TIDAL sign-in), and puts the same models on it, checking them.

    python tools/bench/setup_device.py --serial SERIAL

The models are read from tools/bench/models/ (not in git); their hashes are printed and recorded so that every phone can be seen to run the same files.
"""
import argparse
import hashlib
import os
import subprocess
import sys

PACKAGE = "io.github.lnrdo.mytidal"
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APKS = [os.path.join(ROOT, "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
        os.path.join(ROOT, "app", "build", "outputs", "apk", "androidTest", "debug", "app-debug-androidTest.apk")]
MODELS = ["spleeter_4stems.onnx", "umxhq_4stems.onnx", "scnet_4stems.onnx", "scnet_two/scnet_front.onnx", "scnet_two/scnet_decoder.onnx",
          "scnet_two/scnet_front_int8.onnx", "scnet_two/manifest.json"]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    adb = ["adb", "-s", args.serial]

    def run(*command, timeout=900):
        done = subprocess.run(adb + list(command), capture_output=True, timeout=timeout)
        text = (done.stdout + done.stderr).decode("utf-8", "replace")
        if done.returncode:
            sys.exit(f"adb {' '.join(command)} failed: {text.strip()}")
        return text

    for apk in APKS:
        if not os.path.exists(apk):
            sys.exit(f"{apk} is missing: ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest")
        print("installing", os.path.basename(apk))
        run("install", "-r", "-t", apk)
    run("shell", f"run-as {PACKAGE} mkdir -p files/stems/scnet_two")
    for model in MODELS:
        path = os.path.join(HERE, "models", model)
        if not os.path.exists(path):
            sys.exit(f"{path} is missing")
        digest = hashlib.sha256(open(path, "rb").read()).hexdigest()
        there = run("shell", f"run-as {PACKAGE} sha256sum files/stems/{model} 2>/dev/null || true").split(" ")[0]
        if there != digest:
            run("push", path, "/data/local/tmp/model.bin")
            run("shell", f"run-as {PACKAGE} cp /data/local/tmp/model.bin files/stems/{model}")
            run("shell", "rm -f /data/local/tmp/model.bin")
            there = run("shell", f"run-as {PACKAGE} sha256sum files/stems/{model}").split(" ")[0]
        print(f"  {digest[:16]}  {model}  {'ok' if there == digest else 'DIFFERENT'}")
        if there != digest:
            sys.exit("a model did not copy whole")
    info = run("shell", "getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.soc.model; getprop ro.board.platform; getprop ro.build.version.release; "
                        "grep MemTotal /proc/meminfo").split()
    print("ready:", " ".join(info))
    print("Sign in to TIDAL in the app (lossless quality) before the first run.")


if __name__ == "__main__":
    main()
