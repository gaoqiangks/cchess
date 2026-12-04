"""Train the offline printed-piece classifier from the annotated source images."""

import argparse
import collections
import gzip
import hashlib
import json
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps
import torch
from torch import nn
import torch.nn.functional as F


def dataset(directory, annotations):
    with gzip.open(annotations, "rt", encoding="utf8") as stream:
        manifest = json.load(stream)
    needed = {row["sha256"] for row in manifest["images"]}
    found = {}
    for path in directory.rglob("*"):
        if path.is_file() and path.suffix.lower() in {".png", ".jpg", ".jpeg", ".webp"}:
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
            if digest in needed:
                found[digest] = path
    if missing := needed.difference(found):
        raise SystemExit(
            f"Missing {len(missing)} source images. First SHA-256: {sorted(missing)[0]}"
        )
    boards = []
    scale = np.arange(40, dtype=np.float32) / 39 - 0.5
    for row in manifest["images"]:
        with Image.open(found[row["sha256"]]) as image:
            rgb = np.array(ImageOps.exif_transpose(image).convert("RGB"))
        pts = np.asarray(row["intersections"])
        dx, dy = np.asarray(row["spacing"], dtype=np.float64)
        xx, yy = np.meshgrid(scale * dx * 1.04, scale * dy * 1.04)
        xs = np.float32(pts[:, 0, None, None] + xx)
        ys = np.float32(pts[:, 1, None, None] + yy)
        tiles = cv2.remap(
            rgb,
            xs.reshape(-1, 40),
            ys.reshape(-1, 40),
            cv2.INTER_LINEAR,
            borderMode=cv2.BORDER_REPLICATE,
        )
        boards.append(tiles.reshape(90, 40, 40, 3))
    labels = manifest["samples"]
    return np.asarray([boards[i][j] for i, j, _ in labels]), np.asarray(
        [c for _, _, c in labels]
    )


class Net(nn.Module):
    def __init__(self):
        super().__init__()

        def conv(a, b):
            return nn.Sequential(
                nn.Conv2d(a, b, 3, padding=1, bias=False),
                nn.BatchNorm2d(b),
                nn.ReLU(inplace=True),
            )

        self.layers = nn.Sequential(
            conv(5, 16),
            nn.MaxPool2d(2),
            conv(16, 28),
            conv(28, 28),
            nn.MaxPool2d(2),
            conv(28, 48),
            conv(48, 48),
            nn.MaxPool2d(2),
            conv(48, 64),
            nn.Flatten(),
            nn.Linear(64 * 5 * 5, 160),
            nn.ReLU(inplace=True),
            nn.Dropout(0.13),
            nn.Linear(160, 61),
        )

    def forward(self, data):
        g = data[:, 1:2]
        d = g - g.mean((2, 3), keepdim=True)
        inp = torch.cat(
            [
                data - 0.5,
                d / torch.sqrt(d.square().mean((2, 3), keepdim=True) + 0.0005),
                (data[:, 0:1] - g) * 2,
            ],
            1,
        )
        return self.layers(inp)


def train(args):
    torch.manual_seed(317)
    torch.set_num_threads(args.threads)
    data, y = dataset(args.images, args.annotations)
    print("examples", len(y), collections.Counter(y.tolist()), flush=True)
    x = torch.from_numpy(data).permute(0, 3, 1, 2)
    y = torch.from_numpy(y)
    counts = torch.bincount(y)
    weights = counts[y].float().pow(-0.76)
    weights[y == 0] *= 4
    net = Net().to(memory_format=torch.channels_last)
    optim = torch.optim.AdamW(net.parameters(), lr=0.0016)
    rng = np.random.default_rng(23)
    epochs = args.epochs
    for epoch in range(epochs):
        net.train()
        acc = 0
        loss = 0
        batch = 144
        steps = 42
        if epoch in [int(0.64 * epochs), int(0.84 * epochs)]:
            for g in optim.param_groups:
                g["lr"] *= 0.39
        for ids in torch.multinomial(weights, batch * steps, replacement=True).reshape(
            steps, batch
        ):
            a = x[ids].float() / 255
            truth = y[ids]
            wood = (truth >= 1) & (truth <= 15)
            angle = (torch.rand(batch) - 0.5) * 0.13 + (
                wood & (torch.rand(batch) < 0.47)
            ) * np.pi
            sx = torch.rand(batch) * 0.22 + 0.89
            sy = torch.rand(batch) * 0.22 + 0.89
            M = torch.stack(
                [
                    sx * angle.cos(),
                    -sy * angle.sin(),
                    (torch.rand(batch) - 0.5) * 0.16,
                    sx * angle.sin(),
                    sy * angle.cos(),
                    (torch.rand(batch) - 0.5) * 0.16,
                ],
                1,
            ).reshape(-1, 2, 3)
            a = F.grid_sample(
                a,
                F.affine_grid(M, a.shape, align_corners=False),
                padding_mode="border",
                align_corners=False,
            )
            # Alter overall scan exposure and paper density while keeping the two sepia inks distinct.
            span = torch.where(wood, torch.tensor(0.68), torch.tensor(0.18)).reshape(
                -1, 1, 1, 1
            )
            a = (
                (a - 0.5) * (1 + (torch.rand(batch, 1, 1, 1) - 0.5) * span)
                + 0.5
                + (torch.rand(batch, 1, 1, 1) - 0.5) * span * 0.32
            )
            mono = (wood & (torch.rand(batch) < 0.20)).reshape(-1, 1, 1, 1)
            a = torch.where(mono, a[:, 1:2].expand_as(a), a)
            if rng.random() < 0.2:
                a = (
                    F.avg_pool2d(F.pad(a, (1, 1, 1, 1), "replicate"), 3, stride=1) * 0.5
                    + 0.5 * a
                )
            a = (
                (a + torch.randn_like(a) * 0.008)
                .clamp(0, 1)
                .contiguous(memory_format=torch.channels_last)
            )
            v = net(a)
            l = F.cross_entropy(v, truth, label_smoothing=0.008)
            optim.zero_grad()
            l.backward()
            optim.step()
            loss += l.item()
            acc += (v.argmax(1) == truth).float().mean().item()
        print(epoch, round(loss / steps, 3), round(acc / steps, 4), flush=True)
        if epoch in (9, 19, epochs - 1):
            export(net, args.output)


def export(net, output):
    # Static spatial size and a dynamic number of board intersections.
    net.eval()
    torch.onnx.export(
        net,
        torch.ones(4, 3, 40, 40),
        output,
        opset_version=17,
        dynamo=False,
        input_names=["tiles"],
        output_names=["classification"],
        dynamic_axes={"tiles": {0: "cells"}, "classification": {0: "cells"}},
        external_data=False,
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("images", type=Path)
    parser.add_argument(
        "--annotations",
        type=Path,
        default=Path(__file__).with_name("annotations.json.gz"),
    )
    parser.add_argument("--output", type=Path, default=Path("printed-pieces-v1.onnx"))
    parser.add_argument("--threads", type=int, default=9)
    parser.add_argument("--epochs", type=int, default=35)
    train(parser.parse_args())
