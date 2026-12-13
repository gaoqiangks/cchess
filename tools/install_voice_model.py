"""Fetch or copy the pinned offline Mandarin recognition and synthesis models."""
from pathlib import Path
import argparse
import hashlib
import shutil
import tempfile
from urllib.request import urlopen

DEST = Path(__file__).resolve().parents[1] / "app/src/main/assets/voice"
VOSK = "https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip"
HUAYAN = (
    "https://huggingface.co/csukuangfj/vits-piper-zh_CN-huayan-medium/resolve/"
    "8baec97632a57257b09073b7986f4d319efdc29a/zh_CN-huayan-medium.onnx"
)


def install(url, sha256, local):
    name = url.rsplit("/", 1)[1]
    target = DEST / name
    if target.is_file() and hashlib.sha256(target.read_bytes()).hexdigest() == sha256:
        print(f"Verified {name}")
        return
    DEST.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=DEST) as work:
        model = Path(work) / name
        with (local.open("rb") if local else urlopen(url, timeout=120)) as source:
            with model.open("wb") as output:
                shutil.copyfileobj(source, output)
        if hashlib.sha256(model.read_bytes()).hexdigest() != sha256:
            raise ValueError(f"Invalid SHA-256 for {name}")
        model.replace(target)
    print(f"Installed {name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from-file", type=Path, help="local Vosk model zip")
    parser.add_argument("--huayan-file", type=Path, help="local Huayan Medium ONNX with Sherpa metadata")
    args = parser.parse_args()
    install(VOSK, "3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba", args.from_file)
    install(HUAYAN, "04234ec24907e9efa7e153669e07d4e0cf6d260adc005323aa929386dae53f86", args.huayan_file)


if __name__ == "__main__":
    main()
