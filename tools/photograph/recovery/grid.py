"""Train a dense map of normalized file/rank coordinates on photographed boards."""

from concurrent.futures import ThreadPoolExecutor

import cv2
import numpy as np
import torch
import torch.nn.functional as F
from torch import nn

SIZE = 160


def block(a, b):
    return nn.Sequential(
        nn.Conv2d(a, b, 3, padding=1, bias=False),
        nn.BatchNorm2d(b),
        nn.ReLU(inplace=True),
    )


class Grid(nn.Module):
    def __init__(self):
        super().__init__()
        self.a = nn.Sequential(nn.AvgPool2d(2), block(3, 14), block(14, 14))
        self.b = nn.Sequential(nn.MaxPool2d(2), block(14, 20), block(20, 20))
        self.c = nn.Sequential(nn.MaxPool2d(2), block(20, 32), block(32, 32))
        self.d = nn.Sequential(nn.MaxPool2d(2), block(32, 48), block(48, 48))
        self.e = nn.Sequential(nn.MaxPool2d(2), block(48, 64), block(64, 64))
        self.f = nn.Sequential(block(64, 64), block(64, 64))
        self.up3 = block(112, 48)
        self.up2 = block(80, 32)
        self.up1 = block(52, 32)
        self.out = nn.Sequential(block(32, 24), nn.Conv2d(24, 3, 1))

    def forward(self, x):
        a = self.a(x - 0.5)
        b = self.b(a)
        c = self.c(b)
        d = self.d(c)
        e = self.e(d)
        v = self.f(e) + e
        for mod, skip in [(self.up3, d), (self.up2, c), (self.up1, b)]:
            v = mod(
                torch.cat([F.interpolate(v, scale_factor=2, mode="nearest"), skip], 1)
            )
        return self.out(v)


cv2.setNumThreads(1)
AA = np.mgrid[0:40, 0:40][::-1].transpose(1, 2, 0).astype("float32") * 4 + 1.5
GRID = np.float32([[0, 0], [8, 0], [8, 9], [0, 9]])


def sample(rng, sources, bg, preferred):
    U = rng.uniform
    if U() < 0.14:
        im = bg[rng.integers(len(bg))]
        return im, np.zeros((3, 40, 40), np.float32)
    keys = list(sources)
    k = rng.choice(preferred if U() < 0.64 else keys)
    im, q = sources[k]
    scale = U(0.79, 1.23) * 0.25
    m = cv2.getRotationMatrix2D((319.5, 319.5), U(-8, 8), scale)
    m[:, 2] += (np.array([79.5, 79.5]) + U(-13, 13, 2)) - 319.5
    mat = np.vstack([m, [U(-0.00013, 0.00013), U(-0.00013, 0.00013), 1]])
    img = cv2.warpPerspective(im, mat, (160, 160), borderMode=cv2.BORDER_REPLICATE)
    q = cv2.perspectiveTransform(q[None], mat)[0]
    img = np.uint8(
        np.clip(img * U(0.80, 1.20) * U(0.92, 1.08, (1, 1, 3)) + U(-13, 13), 0, 255)
    )
    target = cv2.perspectiveTransform(AA, cv2.getPerspectiveTransform(q, GRID))
    mask = np.all(
        (target >= np.array([-0.14, -0.14])) & (target <= np.array([8.14, 9.14])),
        axis=-1,
    )
    uv = np.clip((target / np.float32([8, 9]) - 0.5) * 2, -2, 2)
    tgt = np.concatenate([mask[:, :, None], uv], 2).transpose(2, 0, 1).astype("float32")
    return img, tgt


def train_grid(frames, backgrounds, preferred, steps, output):
    sources = {}
    for key, (image, corners) in frames.items():
        height, width = image.shape[:2]
        standardized = (corners + 0.5) * 640 / np.float32([width, height]) - 0.5
        sources[key] = (
            cv2.resize(image, (640, 640), interpolation=cv2.INTER_AREA),
            standardized,
        )
    bg = backgrounds
    torch.manual_seed(37)
    torch.set_num_threads(6)
    model = Grid().to(memory_format=torch.channels_last)
    opt = torch.optim.AdamW(model.parameters(), lr=0.002)

    def batch(seed):
        rng = np.random.default_rng(seed)
        pairs = [sample(rng, sources, bg, preferred) for _ in range(12)]
        return tuple(np.stack(p) for p in zip(*pairs))

    with ThreadPoolExecutor(4) as pool:
        jobs = [pool.submit(batch, x) for x in range(4)]
        for n in range(steps):
            im, tar = jobs[n % 4].result()
            jobs[n % 4] = pool.submit(batch, n + 4)
            x = torch.from_numpy(im).permute(0, 3, 1, 2).float() / 255
            t = torch.from_numpy(tar)
            model.train()
            z = model(x)
            m = t[:, 0]
            coords = (
                F.smooth_l1_loss(z[:, 1:], t[:, 1:], reduction="none", beta=0.05)
                * m[:, None]
            ).sum() / (m.sum() + 1)
            mask = F.binary_cross_entropy_with_logits(z[:, 0], m, weight=0.6 + m * 1.5)
            loss = coords + mask
            opt.zero_grad()
            loss.backward()
            opt.step()
            if n in [steps // 2, 3 * steps // 4, 9 * steps // 10]:
                for group in opt.param_groups:
                    group["lr"] *= 0.45
            if n % 100 == 0:
                print(n, float(coords.detach()), float(mask.detach()), flush=True)
    model.eval()
    torch.onnx.export(
        model,
        torch.zeros(1, 3, SIZE, SIZE),
        output,
        input_names=["image"],
        output_names=["grid"],
        opset_version=17,
        dynamo=False,
        external_data=False,
    )
