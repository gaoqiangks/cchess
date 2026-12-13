"""Fetch or copy the pinned offline Mandarin model for the Android APK."""
from pathlib import Path
import argparse
import hashlib
import shutil
import tempfile
from urllib.request import urlopen

NAME = "vosk-model-small-cn-0.22.zip"
SHA256 = "3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba"
DEST = Path(__file__).resolve().parents[1] / "app/src/main/assets/voice" / NAME


def matches(file):
    return file.is_file() and hashlib.sha256(file.read_bytes()).hexdigest() == SHA256


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from-file", type=Path, help="use a previously downloaded model zip")
    args = parser.parse_args()
    if matches(DEST):
        print(f"Verified {NAME}")
        return
    DEST.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=DEST.parent) as work:
        archive = Path(work) / NAME
        with (args.from_file.open("rb") if args.from_file else
              urlopen("https://alphacephei.com/vosk/models/" + NAME, timeout=120)) as source:
            with archive.open("wb") as output:
                shutil.copyfileobj(source, output)
        if not matches(archive):
            raise ValueError(f"Invalid SHA-256 for {NAME}")
        archive.replace(DEST)
    print(f"Installed {NAME}")


if __name__ == "__main__":
    main()
