from dataset import configure, labels, photos, warp, cv2, np
import torch
from torch import nn
import torch.nn.functional as F

torch.set_num_threads(10)
SYMBOLS = ".kabrncpKABRNCP"
HOLD = {281, 302, 309, 438, 445}


def tiles_flat(im):
    # The crop includes the raised rim and tolerates moderate displacement at the intersection.
    h, w = im.shape[:2]
    x = np.arange(48, dtype=np.float32) / 47 - 0.5
    localx, localy = np.meshgrid(x * (w / 9) * 1.30, x * (h / 10) * 1.30)
    px = (np.arange(90) % 9 + 0.5) * w / 9 - 0.5
    py = (np.arange(90) // 9 + 0.5) * h / 10 - 0.5
    return cv2.remap(
        im,
        np.float32(px[:, None, None] + localx).reshape(-1, 48),
        np.float32(py[:, None, None] + localy).reshape(-1, 48),
        cv2.INTER_LINEAR,
        borderMode=cv2.BORDER_REPLICATE,
    ).reshape(90, 48, 48, 3)


def block(a, b):
    return nn.Sequential(
        nn.Conv2d(a, b, 3, padding=1, bias=False),
        nn.BatchNorm2d(b),
        nn.ReLU(inplace=True),
    )


class FaceNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.layers = nn.Sequential(
            block(6, 24),
            block(24, 24),
            nn.MaxPool2d(2),
            block(24, 40),
            block(40, 40),
            nn.MaxPool2d(2),
            block(40, 56),
            block(56, 64),
            nn.MaxPool2d(2),
            block(64, 80),
            nn.Flatten(),
            nn.Linear(80 * 6 * 6, 164),
            nn.ReLU(),
            nn.Dropout(0.13),
            nn.Linear(164, 15),
        )

    def forward(self, v):
        g = v[:, 1:2]
        d = g - g.mean((2, 3), keepdim=True)
        local = g - F.avg_pool2d(F.pad(g, (3, 3, 3, 3), "replicate"), 7, stride=1)
        return self.layers(
            torch.cat(
                [
                    v - 0.5,
                    d / (d.square().mean((2, 3), keepdim=True) + 0.002).sqrt(),
                    (v[:, :1] - g) * 3,
                    local * 3,
                ],
                1,
            )
        )


def dataset():
    yy = labels()
    aa = []
    bb = []
    ii = []
    for i in photos:
        t = tiles_flat(warp(i, 60))
        for j, c in enumerate(yy[i]):
            if c == "?":
                continue
            aa.append(t[j])
            bb.append(SYMBOLS.index(c))
            ii.append(i)
    return np.stack(aa), np.asarray(bb), np.asarray(ii)


def train(args):
    torch.manual_seed(143)
    a, b, ii = dataset()
    train = np.flatnonzero(~np.isin(ii, list(HOLD)))
    x = torch.from_numpy(a).permute(0, 3, 1, 2)
    y = torch.from_numpy(b)
    ct = torch.bincount(y[train], minlength=15)
    weights = ct[y[train]].float().pow(-0.72)
    weights[y[train] == 0] *= 2.6
    print("training", len(train), "held out", HOLD, "counts", ct.tolist(), flush=True)
    model = FaceNet().to(memory_format=torch.channels_last)
    opt = torch.optim.AdamW(model.parameters(), lr=0.0016)
    steps = args.steps
    for step in range(steps):
        bs = 100
        idx = train[torch.multinomial(weights, bs, replacement=True).numpy()]
        t = x[idx].float() / 255
        angle = torch.rand(bs) * 2 * np.pi
        sc = 0.81 + 0.37 * torch.rand(bs)
        sy = sc * (0.83 + 0.34 * torch.rand(bs))
        m = torch.stack(
            [
                sc * angle.cos(),
                -sy * angle.sin(),
                (torch.rand(bs) - 0.5) * 0.31,
                sc * angle.sin(),
                sy * angle.cos(),
                (torch.rand(bs) - 0.5) * 0.31,
            ],
            1,
        ).reshape(-1, 2, 3)
        t = F.grid_sample(
            t,
            F.affine_grid(m, t.shape, align_corners=False),
            padding_mode="border",
            align_corners=False,
        )
        t = (
            (t - 0.5) * (1 + (torch.rand(bs, 1, 1, 1) - 0.5) * 0.48)
            + 0.5
            + (torch.rand(bs, 1, 1, 1) - 0.5) * 0.15
        )
        t = (
            t * (1 + (torch.rand(bs, 3, 1, 1) - 0.5) * 0.13)
            + torch.randn_like(t) * 0.012
        )
        if step % 4 == 0:
            t = (
                t + F.avg_pool2d(F.pad(t, (1, 1, 1, 1), "replicate"), 3, stride=1)
            ) * 0.5
        out = model(t.clamp(0, 1).contiguous(memory_format=torch.channels_last))
        loss = F.cross_entropy(out, y[idx], label_smoothing=0.007)
        opt.zero_grad()
        loss.backward()
        opt.step()
        if step in [int(steps * 0.65), int(steps * 0.85)]:
            for g in opt.param_groups:
                g["lr"] *= 0.46
        if step % 100 == 0:
            print(step, round(float(loss.detach()), 4), flush=True)
        if step in (349, 649, steps - 1):
            model.eval()
            torch.onnx.export(
                model,
                torch.zeros(4, 3, 48, 48),
                str(args.output),
                input_names=["faces"],
                output_names=["logits"],
                dynamic_axes={"faces": {0: "squares"}, "logits": {0: "squares"}},
                opset_version=17,
                dynamo=False,
                external_data=False,
            )
            model.train()


if __name__ == "__main__":
    train(configure("Recognize photographed disc faces", 1050, "photo-faces-v1.onnx"))
