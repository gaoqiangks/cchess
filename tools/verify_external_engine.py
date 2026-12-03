"""Exercise Android package installation and the UCCI handshake on a disposable emulator."""
import argparse
from pathlib import Path
import subprocess
import tempfile
import time

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("serial", help="a disposable x86_64 emulator with both debug APKs installed")
serial = parser.parse_args().serial
if not serial.startswith("emulator-"):
    parser.error("select a disposable Android emulator")
adb = ["adb", "-s", serial]
app = "org.tchess.mobile"
marker = "cache/test-install-engine"
ready = "cache/test-engine-install.apk"

def command(*args, **kw):
    return subprocess.run([*adb, *args], check=True, **kw)

if subprocess.run([*adb, "shell", "pm", "path", app + ".engines"], capture_output=True).stdout.strip():
    raise SystemExit("Use a fresh test emulator with no existing TCHESS local engine library.")
command("shell", "run-as", app, "touch", marker)
try:
    test = subprocess.Popen([*adb, "shell", "am", "instrument", "-w", "-e", "class",
                             app + ".PortTests#testImportExternalAndroidBinary",
                             app + ".test/android.test.InstrumentationTestRunner"],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    with tempfile.TemporaryDirectory() as tmp:
        apk = Path(tmp) / "test-engine.apk"
        for _ in range(100):
            if test.poll() is not None:
                raise RuntimeError(test.stdout.read().decode("utf-8", "replace"))
            probe = subprocess.run([*adb, "shell", "run-as", app, "test", "-s", ready])
            if probe.returncode == 0:
                break
            time.sleep(0.2)
        else:
            raise RuntimeError("The signed fixture package was not produced.")
        with apk.open("wb") as stream:
            command("exec-out", "run-as", app, "cat", ready, stdout=stream)
        command("install", "--no-incremental", str(apk))
        report = test.communicate(timeout=60)[0].decode("utf-8", "replace")
        print(report)
        if "OK (1 test)" not in report and "OK (1 tests)" not in report:
            raise RuntimeError("The imported engine failed to return the expected move.")
finally:
    command("shell", "run-as", app, "rm", "-f", marker, ready)
    if subprocess.run([*adb, "shell", "pm", "path", app + ".engines"], capture_output=True).stdout.strip():
        command("uninstall", app + ".engines")
