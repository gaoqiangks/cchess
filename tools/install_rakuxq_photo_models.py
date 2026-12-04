"""Install the RakuXQ photo models from the pinned public upstream revision."""

import argparse
import hashlib
import json
from contextlib import closing
from pathlib import Path
import shutil
import tempfile
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets" / "model"
MANIFEST = Path(__file__).with_name("rakuxq_photo_models.json")


def matches(path, size, expected_hash):
    if not path.is_file() or path.stat().st_size != size:
        return False
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest() == expected_hash


def install(local_folder, upstream, model):
    asset = ASSETS / model["asset"]
    size, expected_hash = model["size"], model["sha256"]
    if matches(asset, size, expected_hash):
        print(f"Verified {asset.name}")
        return
    source = ((local_folder / model["source"]).open("rb") if local_folder else
              urlopen(upstream + model["path"] + "?download=true", timeout=60))
    with closing(source), tempfile.NamedTemporaryFile(dir=ASSETS, delete=False) as staging:
        staged = Path(staging.name)
        try:
            shutil.copyfileobj(source, staging, length=1024 * 1024)
            staging.close()
            if not matches(staged, size, expected_hash):
                raise ValueError(f"Size or SHA-256 does not match for {asset.name}")
            staged.replace(asset)
        finally:
            staging.close()
            staged.unlink(missing_ok=True)
    print(f"Installed and verified {asset.name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from-dir", type=Path, help="use existing pose.onnx and layout.onnx files")
    args = parser.parse_args()
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    upstream = f'{manifest["repository"]}/resolve/{manifest["revision"]}/'
    for model in manifest["models"]:
        install(args.from_dir, upstream, model)


if __name__ == "__main__":
    main()
