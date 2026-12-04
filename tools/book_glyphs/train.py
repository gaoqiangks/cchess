"""Rebuild the glyph reader and evaluate it on separately held-out source pages."""

import argparse
import gzip
import hashlib
import json
from pathlib import Path

import numpy as np
from PIL import Image
from scipy.ndimage import map_coordinates
import torch
from torch import nn
from torch.nn import functional as F

SYMBOLS = ".kabrncpKABRNCP"
SIDE = 32


def normalized_tiles(image, points, step):
    axis = np.linspace(-0.72, 0.72, SIDE, dtype=np.float32)
    xx, yy = np.meshgrid(axis, axis)
    x, y = points.T
    values = map_coordinates(
        image,
        (y[:, None, None] + step * yy, x[:, None, None] + step * xx),
        order=1,
        mode="nearest",
    ).astype(np.int32)
    ranked = np.sort(values.reshape(90, -1), axis=1)
    high = ranked[:, int(SIDE * SIDE * 0.89), None, None]
    low = ranked[:, int(SIDE * SIDE * 0.035), None, None]
    ink = np.rint(255 * (high - values) / np.maximum(58, high - low))
    return ink.clip(0, 255).astype(np.uint8)


def load_samples(directory):
    with gzip.open(Path(__file__).with_name("annotations.json.gz"), "rt", encoding="utf8") as f:
        manifest = json.load(f)
    by_digest = {}
    for path in sorted(directory.rglob("*")):
        if path.suffix.lower() in {".jpg", ".jpeg", ".png"}:
            with path.open("rb") as stream:
                by_digest[hashlib.file_digest(stream, "sha256").hexdigest()] = path
    held_pages = {b["page"] for b in manifest["boards"] if b["reread"]}
    patches, labels, held, reviewed = [], [], [], []
    for board in manifest["boards"]:
        path = by_digest.get(board["sha256"])
        if path is None:
            raise ValueError(f'Missing source image {board["image"]} ({board["sha256"]})')
        with Image.open(path) as src:
            pixels = np.array(src.convert("RGB"))[:, :, 1]
        f = board["layout"].replace("/", "")
        symbols = "".join("." * int(p) if p.isdigit() else p for p in f)
        if len(symbols) != 90:
            raise ValueError(f"Invalid board annotation for {path}")
        patches.extend(normalized_tiles(pixels, np.array(board["intersections"]), board["spacing"]))
        labels.extend(SYMBOLS.index(p) for p in symbols)
        held.extend([board["page"] in held_pages] * 90)
        reviewed.extend([board["reread"]] * 90)
    return torch.tensor(np.array(patches)[:, None]), torch.tensor(labels), np.array(held), np.array(reviewed)


class Reader(nn.Sequential):
    def __init__(self):
        layers = []
        channels = 1
        for width in (24, 36, 48):
            for _ in range(2):
                layers.extend([
                    nn.Conv2d(channels, width, 3, padding=1, bias=False),
                    nn.BatchNorm2d(width),
                    nn.SiLU(),
                ])
                channels = width
            layers.append(nn.MaxPool2d(2))
        layers.extend([nn.Flatten(), nn.Linear(48 * 4 * 4, 88), nn.SiLU(), nn.Linear(88, len(SYMBOLS))])
        super().__init__(*layers)


def train(patches, labels, allowed, rng):
    model = Reader()
    by_class = [allowed[labels[allowed] == k] for k in range(len(SYMBOLS))]
    steps, count = 825, 84
    optimizer = torch.optim.AdamW(model.parameters(), lr=0.0018)
    schedule = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, steps, eta_min=0.00010)
    for _ in range(steps):
        classes = rng.integers(1, len(SYMBOLS), count)
        classes[: count // 3] = 0
        ix = np.array([rng.choice(by_class[c]) for c in classes])
        images = patches[ix].float() / 255
        offset_x = (torch.rand(count) - 0.5) * 0.33
        offset_y = (torch.rand(count) - 0.5) * 0.33
        transform = torch.zeros(count, 2, 3)
        transform[:, 0, 0] = 0.88 + 0.27 * torch.rand(count)
        transform[:, 1, 1] = 0.88 + 0.27 * torch.rand(count)
        transform[:, 0, 1] = (torch.rand(count) - 0.5) * 0.12
        transform[:, 1, 0] = (torch.rand(count) - 0.5) * 0.12
        transform[:, 0, 2] = offset_x
        transform[:, 1, 2] = offset_y
        grid = F.affine_grid(transform, images.shape, align_corners=True)
        images = F.grid_sample(images, grid, align_corners=True, padding_mode="border")
        gain = 0.72 + 0.52 * torch.rand(count, 1, 1, 1)
        images = (images * gain + torch.randn_like(images) * 0.027).clamp(0, 1)
        loss = F.cross_entropy(model(images), labels[ix], label_smoothing=0.008)
        optimizer.zero_grad()
        loss.backward()
        optimizer.step()
        schedule.step()
    return model.eval()


def report(model, patches, labels, mask):
    with torch.no_grad():
        predictions = torch.cat([model(b.float() / 255).argmax(1) for b in patches[mask].split(256)])
    truth = labels[mask]
    print(f"Discs: {int(((predictions == truth) & (truth != 0)).sum())}/{int((truth != 0).sum())}")
    print(f"False occupied: {int(((predictions != 0) & (truth == 0)).sum())}/{int((truth == 0).sum())}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("image_directory", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    torch.set_num_threads(6)
    torch.manual_seed(325)
    rng = np.random.default_rng(1312)
    x, y, held_pages, reread = load_samples(args.image_directory)
    print("Glyph audit with entire reviewed pages held out", flush=True)
    report(train(x, y, np.flatnonzero(~held_pages), rng), x, y, reread)
    print("Training final model on all reviewed intersections", flush=True)
    final = train(x, y, np.arange(len(y)), rng)
    report(final, x, y, reread)
    torch.onnx.export(
        final, torch.rand(2, 1, SIDE, SIDE), str(args.output), opset_version=17, dynamo=False,
        input_names=["glyphs"], output_names=["scores"],
        dynamic_axes={"glyphs": {0: "batch"}, "scores": {0: "batch"}},
    )


if __name__ == "__main__":
    main()
