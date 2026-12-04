"""Train the monochrome woodblock glyph reader from move-notation samples."""

import argparse
import hashlib
import io
import json
from pathlib import Path

import cv2
import numpy as np
import pymupdf
import torch
import torch.nn.functional as F
from PIL import Image
from torch import nn

SYMBOLS = "kabrncpKABRNCP"
SIZE = 36


def glyph_samples(paths, manifest):
    for path, source in zip(paths, manifest["sources"], strict=True):
        with path.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != source["sha256"]:
                raise ValueError(f"Unexpected scan version: {path}")

    images, labels = [], []
    axis = np.linspace(-0.5, 0.5, SIZE, dtype=np.float32)
    last_page = None
    for book, page, x, y, width, height, symbol in sorted(manifest["examples"]):
        if (book, page) != last_page:
            with pymupdf.open(paths[book]) as document:
                xref = document[page - 1].get_images()[0][0]
                data = document.extract_image(xref)["image"]
                with Image.open(io.BytesIO(data)) as raster:
                    gray = np.array(raster.convert("L"))
            last_page = book, page
        span = 1.36 * (width + height) / 2
        dx, dy = np.meshgrid(axis * span, axis * span)
        face = cv2.remap(
            gray,
            np.float32(x + dx),
            np.float32(y + dy),
            cv2.INTER_LINEAR,
            borderMode=cv2.BORDER_REPLICATE,
        )
        ink, paper = np.percentile(face, [4, 89])
        images.append(
            np.float32(
                np.clip((paper - face.astype("float32")) / max(10, paper - ink), 0, 1)
            )
        )
        labels.append(SYMBOLS.index(symbol))
    return torch.from_numpy(np.stack(images)[:, None]), torch.tensor(labels)


def layer(inputs, outputs):
    return nn.Sequential(
        nn.Conv2d(inputs, outputs, 3, padding=1, bias=False),
        nn.BatchNorm2d(outputs),
        nn.ReLU(),
    )


def classifier():
    return nn.Sequential(
        layer(1, 20),
        nn.MaxPool2d(2),
        layer(20, 32),
        layer(32, 32),
        nn.MaxPool2d(2),
        layer(32, 48),
        layer(48, 48),
        nn.MaxPool2d(2),
        nn.Flatten(),
        nn.Linear(48 * 4 * 4, 84),
        nn.ReLU(),
        nn.Dropout(0.10),
        nn.Linear(84, len(SYMBOLS)),
    )


def augment(images, u, v):
    batch = len(images)
    angle = (torch.rand(batch) < 0.5) * np.pi + torch.randn(batch) * 0.06
    sx = torch.rand(batch) * 0.32 + 0.86
    sy = torch.rand(batch) * 0.32 + 0.86
    skew = torch.randn(batch) * 0.032
    affine = torch.stack(
        [
            sx * angle.cos(),
            -sy * angle.sin() + skew,
            (torch.rand(batch) - 0.5) * 0.21,
            sx * angle.sin() + skew,
            sy * angle.cos(),
            (torch.rand(batch) - 0.5) * 0.21,
        ],
        1,
    ).reshape(-1, 2, 3)
    images = F.grid_sample(
        images,
        F.affine_grid(affine, images.size(), align_corners=False),
        align_corners=False,
        padding_mode="border",
    )
    # Notation discs do not have crossing board lines. Add lines around the rim.
    if torch.rand(()) < 0.86:
        outside = (images < 0.08) & ((u * u + v * v)[None, None] > 0.54)
        dx = (torch.rand(batch, 1, 1, 1) - 0.5) * 0.20
        dy = (torch.rand(batch, 1, 1, 1) - 0.5) * 0.20
        lines = (
            torch.minimum(abs(u - dx), abs(v - dy))
            < torch.rand(batch, 1, 1, 1) * 0.045 + 0.015
        )
        images = torch.where(
            outside & lines, torch.rand(batch, 1, 1, 1) * 0.8 + 0.14, images
        )
    pixels = int(torch.randint(16, 34, ()))
    images = F.interpolate(
        images, (pixels, pixels), mode="bilinear", align_corners=False
    )
    images = F.interpolate(images, (SIZE, SIZE), mode="bilinear", align_corners=False)
    images = (
        images * (torch.rand(batch, 1, 1, 1) * 0.48 + 0.68)
        + torch.rand(batch, 1, 1, 1) * 0.07
    )
    return (
        (images + 0.018 * torch.randn_like(images))
        .clamp(0, 1)
        .contiguous(memory_format=torch.channels_last)
    )


def train(args):
    torch.manual_seed(741)
    torch.set_num_threads(args.threads)
    manifest = json.loads(
        Path(__file__).with_name("annotations.json").read_text("utf-8")
    )
    images, labels = glyph_samples(args.scans, manifest)
    weights = (1 / torch.bincount(labels))[labels]
    model = classifier().to(memory_format=torch.channels_last)
    optimizer = torch.optim.AdamW(model.parameters(), lr=0.0015)
    axis = torch.linspace(-1, 1, SIZE)
    u, v = torch.meshgrid(axis, axis, indexing="xy")
    batch = 96
    for epoch in range(24):
        if epoch in (14, 20):
            for group in optimizer.param_groups:
                group["lr"] *= 0.4
        correct = 0
        for ids in torch.multinomial(weights, batch * 24, replacement=True).reshape(
            -1, batch
        ):
            logits = model(augment(images[ids], u, v))
            loss = F.cross_entropy(logits, labels[ids], label_smoothing=0.012)
            optimizer.zero_grad()
            loss.backward()
            optimizer.step()
            correct += (logits.argmax(1) == labels[ids]).sum().item()
        print(
            f"Epoch {epoch + 1}/24, sampled glyph accuracy {correct / (batch * 24):.3f}",
            flush=True,
        )
        # Export timing is kept consistent with the packaged training run.
        if epoch in (8, 15, 23):
            model.eval()
            torch.onnx.export(
                model,
                torch.zeros(2, 1, SIZE, SIZE),
                args.output,
                dynamo=False,
                opset_version=17,
                input_names=["glyphs"],
                output_names=["scores"],
                dynamic_axes={"glyphs": {0: "n"}, "scores": {0: "n"}},
                external_data=False,
            )
            model.train()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("scans", nargs=2, type=Path, help="PDF scans in manifest order")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--threads", default=8, type=int)
    train(parser.parse_args())
