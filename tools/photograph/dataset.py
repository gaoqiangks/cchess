"""Image-based training data; filenames and directory structure may vary."""

import argparse
import hashlib
import json
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
from PIL import Image, ImageOps
import cv2
import numpy as np

cv2.setNumThreads(1)
entries = {
    r["id"]: r
    for r in json.loads(Path(__file__).with_name("annotations.json").read_text("utf8"))
}
photos = list(entries)
paths = {}


def configure(description, steps, default_name):
    parser = argparse.ArgumentParser(description=description)
    parser.add_argument("images", type=Path)
    parser.add_argument("--output", type=Path, default=Path(default_name))
    parser.add_argument("--steps", type=int, default=steps)
    args = parser.parse_args()
    hashes = {v["sha256"]: i for i, v in entries.items()}
    for p in args.images.rglob("*"):
        if p.is_file() and p.suffix.lower() in {".png", ".jpg", ".jpeg", ".webp"}:
            with p.open("rb") as f:
                key = hashlib.file_digest(f, "sha256").hexdigest()
            if key in hashes:
                paths[hashes[key]] = p
    if set(photos) != set(paths):
        parser.error(
            "Missing annotated images: " + str(sorted(set(photos) - set(paths)))
        )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    return args


def raw(i):
    with Image.open(paths[i]) as image:
        return np.asarray(ImageOps.exif_transpose(image).convert("RGB"))


def coords(i):
    with Image.open(paths[i]) as image:
        size = ImageOps.exif_transpose(image).size
    return np.float32(entries[i]["corners"]) * np.float32(size)


def labels():
    return {i: r["faces"] for i, r in entries.items()}


def warp(i, side=56):
    im = raw(i)
    q = coords(i)
    d = side / 2
    tar = np.float32(
        [[d, d], [d + 8 * side, d], [d + 8 * side, d + 9 * side], [d, d + 9 * side]]
    )
    return cv2.warpPerspective(
        im,
        cv2.getPerspectiveTransform(q, tar),
        (side * 9, side * 10),
        borderMode=cv2.BORDER_REPLICATE,
    )
