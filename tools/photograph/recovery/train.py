"""Train photographic lattice recovery and construct the separate local glyph recognizer."""

import argparse
import hashlib
import json
from pathlib import Path

import cv2
import numpy as np
from glyphs import export_gallery
from grid import train_grid
from PIL import Image, ImageOps

HERE = Path(__file__).resolve().parent
EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}


def load_frames(root, metadata, required):
    paths = {}
    for path in sorted(root.rglob("*")):
        if path.is_file() and path.suffix.lower() in EXTENSIONS:
            with path.open("rb") as image:
                key = hashlib.file_digest(image, "sha256").hexdigest()
            if key in required:
                paths[key] = path
    if missing := required - paths.keys():
        raise ValueError(
            f"Missing {len(missing)} source photographs: {sorted(missing)}"
        )
    frames = {}
    for row in metadata:
        key = row["sha256"]
        if key not in required:
            continue
        with Image.open(paths[key]) as image:
            rgb = np.asarray(ImageOps.exif_transpose(image).convert("RGB"))
        height, width = rgb.shape[:2]
        # Keep the subpixel precision of the annotated corner export.
        corners = np.round(np.asarray(row["corners"]) * [width, height], 3)
        frames[key] = (rgb, np.float32(corners))
    return frames


def backgrounds(roots):
    frames = []
    for directory in roots:
        images = sorted(
            p
            for p in directory.iterdir()
            if p.is_file() and p.suffix.lower() in EXTENSIONS
        )
        for path in images[:: max(1, len(images) // 12)]:
            with Image.open(path) as image:
                rgb = np.asarray(ImageOps.exif_transpose(image).convert("RGB"))
                frames.append(cv2.resize(rgb, (160, 160), interpolation=cv2.INTER_AREA))
    if not frames:
        raise ValueError(
            "Supply a directory of negative examples for dense grid training."
        )
    return frames


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument(
        "images", type=Path, help="Directory containing original annotated photographs"
    )
    cli.add_argument(
        "--annotations", type=Path, default=HERE.parent / "annotations.json"
    )
    cli.add_argument("--cells", type=Path, default=HERE / "cell-labels.json")
    cli.add_argument(
        "--negatives",
        nargs="*",
        default=[],
        type=Path,
        help="Diagram, book or background image directories for training the grid detector",
    )
    cli.add_argument("--output", required=True, type=Path)
    cli.add_argument("--part", choices=["all", "glyphs", "grid"], default="all")
    cli.add_argument("--steps", type=int, default=2300)
    args = cli.parse_args()
    metadata = json.loads(args.annotations.read_text(encoding="utf-8"))
    cells = json.loads(args.cells.read_text(encoding="utf-8"))
    all_keys = {row["sha256"] for row in metadata}
    if not cells or not set(cells).issubset(all_keys):
        cli.error(
            "Cell labels must refer to photographs with annotated corner geometry."
        )
    for key, value in cells.items():
        if len(value) != 90 or set(value) - set(".?rnbakcpRNBAKCP"):
            cli.error(f"Invalid 90-square label string for {key}.")
    if args.part != "glyphs" and (not args.negatives or args.steps < 1):
        cli.error("Grid training requires --negatives and a positive --steps value.")
    frames = load_frames(
        args.images, metadata, set(cells) if args.part == "glyphs" else all_keys
    )
    args.output.mkdir(parents=True, exist_ok=True)
    if args.part != "grid":
        export_gallery(frames, cells, args.output / "photo-local-glyphs-v1.onnx")
    if args.part != "glyphs":
        train_grid(
            frames,
            backgrounds(args.negatives),
            list(cells),
            args.steps,
            args.output / "photo-dense-grid-v1.onnx",
        )


if __name__ == "__main__":
    main()
