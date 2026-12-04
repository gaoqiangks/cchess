"""Install the RakuXQ photo models from the pinned public upstream revision."""

import argparse
import hashlib
from contextlib import closing
from pathlib import Path
import shutil
import tempfile
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets" / "model"
UPSTREAM = (
    "https://huggingface.co/spaces/yolo12138/Chinese_Chess_Recognition/resolve/"
    "4bcaf91777effa645040ee76d008d45c2ffc03f3/onnx/"
)
MODELS = (
    (
        "pose.onnx", "pose/4_v6-0301.onnx", "rakuxq-pose.onnx", 10704184,
        "fbd895d40ab81b41b8188f881866485678b7871775821aa50cfe74004a1dc796",
    ),
    (
        "layout.onnx", "layout_recognition/nano_v3-0319.onnx", "rakuxq-layout.onnx", 31101356,
        "da66ba9809f15127f8ae729b1755e42ee61c100c4f9979ce0ef13602ac471298",
    ),
)


def matches(path, size, expected_hash):
    if not path.is_file() or path.stat().st_size != size:
        return False
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest() == expected_hash


def install(local_folder, source_name, upstream_path, asset_name, size, expected_hash):
    asset = ASSETS / asset_name
    if matches(asset, size, expected_hash):
        print(f"Verified {asset.name}")
        return
    source = ((local_folder / source_name).open("rb") if local_folder else
              urlopen(UPSTREAM + upstream_path + "?download=true", timeout=60))
    with closing(source), tempfile.NamedTemporaryFile(dir=ASSETS, delete=False) as staging:
        staged = Path(staging.name)
        try:
            shutil.copyfileobj(source, staging, length=1024 * 1024)
            staging.close()
            if not matches(staged, size, expected_hash):
                raise ValueError(f"Size or SHA-256 does not match for {asset_name}")
            staged.replace(asset)
        finally:
            staging.close()
            staged.unlink(missing_ok=True)
    print(f"Installed and verified {asset.name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from-dir", type=Path, help="use existing pose.onnx and layout.onnx files")
    args = parser.parse_args()
    for model in MODELS:
        install(args.from_dir, *model)


if __name__ == "__main__":
    main()
