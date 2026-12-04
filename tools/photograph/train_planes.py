from dataset import configure, photos, raw, coords, warp, cv2, np, ThreadPoolExecutor
import torch
from torch import nn
import torch.nn.functional as F

torch.set_num_threads(10)
SZ = 160


def block(a, b):
    return nn.Sequential(
        nn.Conv2d(a, b, 3, padding=1, bias=False),
        nn.BatchNorm2d(b),
        nn.ReLU(inplace=True),
    )


class PlaneNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.a = nn.Sequential(nn.AvgPool2d(2), block(3, 12), block(12, 12))
        self.b = nn.Sequential(nn.MaxPool2d(2), block(12, 20), block(20, 20))
        self.c = nn.Sequential(nn.MaxPool2d(2), block(20, 32), block(32, 32))
        self.d = nn.Sequential(nn.MaxPool2d(2), block(32, 48), block(48, 48))
        self.e = nn.Sequential(nn.MaxPool2d(2), block(48, 64), block(64, 64))
        self.up3 = block(112, 48)
        self.up2 = block(80, 28)
        self.up1 = block(48, 24)
        self.out = nn.Sequential(block(24, 20), nn.Conv2d(20, 2, 1))

    def forward(self, v):
        a = self.a(v - 0.5)
        b = self.b(a)
        c = self.c(b)
        d = self.d(c)
        e = self.e(d)
        v = self.up3(
            torch.cat((F.interpolate(e, scale_factor=2, mode="nearest"), d), 1)
        )
        v = self.up2(
            torch.cat((F.interpolate(v, scale_factor=2, mode="nearest"), c), 1)
        )
        v = self.up1(
            torch.cat((F.interpolate(v, scale_factor=2, mode="nearest"), b), 1)
        )
        return self.out(v)


def prepare():
    ims = {}
    qs = {}
    fcs = {}
    bgs = []
    for i in photos:
        im = raw(i)
        q = coords(i) / np.float32([im.shape[1], im.shape[0]])
        fcs[i] = cv2.resize(warp(i, 35), (280, 310), interpolation=cv2.INTER_AREA)
        ims[i] = cv2.resize(im, (320, 320), interpolation=cv2.INTER_AREA)
        qs[i] = q
        for x, y, w, h in [
            (0, 0, 1, q[:, 1].min() - 0.03),
            (0, q[:, 1].max() + 0.03, 1, 1 - q[:, 1].max() - 0.03),
            (0, 0, q[:, 0].min() - 0.02, 1),
            (q[:, 0].max() + 0.02, 0, 1 - q[:, 0].max() - 0.02, 1),
        ]:
            if w > 0.10 and h > 0.10:
                crop = im[
                    int(y * im.shape[0]) : int((y + h) * im.shape[0]),
                    int(x * im.shape[1]) : int((x + w) * im.shape[1]),
                ]
                if min(crop.shape[:2]) >= 12:
                    bgs.append(cv2.resize(crop, (192, 192)))
    return ims, qs, fcs, bgs


def homography(a, b):
    return cv2.getPerspectiveTransform(
        np.asarray(a, np.float32), np.asarray(b, np.float32)
    )


def sample(rng, pack, ids):
    imgs, quads, faces, bgs = pack
    i = rng.choice(ids)
    U = rng.uniform
    choice = U()
    if choice < 0.105:
        im = cv2.resize(bgs[rng.integers(len(bgs))], (SZ, SZ))
        q = None
    elif choice < 0.62:
        base = imgs[i]
        q = quads[i] * SZ
        if U() < 0.37:
            lo = q.min(0)
            hi = q.max(0)
            k = U(1.1, 1.7)
            size = max(max(hi - lo) * k, 40)
            scale = SZ / size
            center = (hi + lo) / 2 + np.array([U(-0.10, 0.10), U(-0.10, 0.10)]) * size
        else:
            scale = U(0.72, 1.28)
            center = np.array([SZ / 2, SZ / 2]) + U(-0.12, 0.12, 2) * SZ
        angle = rng.integers(4) * 90 + U(-15, 15)
        m = cv2.getRotationMatrix2D(tuple(center), angle, scale)
        m[:, 2] += SZ / 2 - center
        mm = np.vstack([m, [0, 0, 1]])
        mm[2, :2] = U(-0.00052, 0.00052, 2)
        im = cv2.warpPerspective(
            base,
            mm @ np.diag([SZ / 320, SZ / 320, 1]),
            (SZ, SZ),
            borderMode=cv2.BORDER_REFLECT_101,
        )
        q = cv2.perspectiveTransform(q.reshape(-1, 1, 2), mm).reshape(4, 2)
    else:
        im = cv2.resize(bgs[rng.integers(len(bgs))], (SZ, SZ))
        a = U(0.18, 0.91) * SZ
        b = a * U(0.55, 1.33)
        ang = U(-np.pi, np.pi)
        rot = np.float32([[np.cos(ang), -np.sin(ang)], [np.sin(ang), np.cos(ang)]])
        dest = np.float32(
            [[-0.5, -0.5], [0.5, -0.5], [0.5, 0.5], [-0.5, 0.5]]
        ) * np.float32([a, b])
        dest += U(-0.13, 0.13, (4, 2)) * min(a, b)
        dest = dest @ rot.T + U(0.33, 0.67, (1, 2)) * SZ
        face = faces[i]
        fh, fw = face.shape[:2]
        inpoints = np.float32(
            [
                [fw / 18, fh / 20],
                [fw - fw / 18, fh / 20],
                [fw - fw / 18, fh - fh / 20],
                [fw / 18, fh - fh / 20],
            ]
        )
        hom = homography(inpoints, dest)
        img = cv2.warpPerspective(face, hom, (SZ, SZ))
        mask = cv2.warpPerspective(np.full((fh, fw), 255, np.uint8), hom, (SZ, SZ))
        im = im.copy()
        im[mask > 128] = img[mask > 128]
        q = dest
    im = (
        np.clip(im * U(0.73, 1.25) * U(0.90, 1.10, (1, 1, 3)) + U(-20, 20), 0, 255)
    ).astype(np.uint8)
    if U() < 0.12:
        im = cv2.GaussianBlur(im, (3, 3), 0.75)
    target = np.zeros((2, SZ // 4, SZ // 4), np.float32)
    if q is not None:
        q = q / 4
        cv2.fillConvexPoly(target[0], np.int32(np.rint(q)), 1)
        yy, xx = np.mgrid[0 : SZ // 4, 0 : SZ // 4]
        for x, y in q:
            target[1] = np.maximum(
                target[1], np.exp(-((xx - x) ** 2 + (yy - y) ** 2) / 2.5)
            )
    return im, target


def train(args):
    torch.manual_seed(653)
    rng = np.random.default_rng(43)
    pack = prepare()
    hold = [281, 292, 300, 309, 438, 445]
    ids = [i for i in photos if i not in hold]
    model = PlaneNet().to(memory_format=torch.channels_last)
    opt = torch.optim.AdamW(model.parameters(), lr=0.002)
    steps = args.steps

    def batch(seed):
        local = np.random.default_rng(seed)
        ex = [sample(local, pack, ids) for _ in range(24)]
        return np.stack([p[0] for p in ex]), np.stack([p[1] for p in ex])

    with ThreadPoolExecutor(4) as pool:
        futures = [pool.submit(batch, 912 + i) for i in range(4)]
        for step in range(steps):
            images, targets = futures[step % 4].result()
            futures[step % 4] = pool.submit(batch, 916 + step)
            x = torch.from_numpy(images).permute(0, 3, 1, 2).float() / 255
            t = torch.from_numpy(targets)
            model.train()
            p = model(x)
            mask = p[:, 0].sigmoid()
            loss = (
                F.binary_cross_entropy_with_logits(p[:, 0], t[:, 0])
                + (
                    1
                    - (2 * (mask * t[:, 0]).sum((1, 2)) + 1)
                    / (mask.sum((1, 2)) + t[:, 0].sum((1, 2)) + 1)
                ).mean()
            )
            corner = F.binary_cross_entropy_with_logits(
                p[:, 1], t[:, 1], reduction="none"
            )
            loss = loss + (corner * (1 + 15 * t[:, 1])).mean()
            opt.zero_grad()
            loss.backward()
            opt.step()
            if step in [int(steps * 0.67), int(steps * 0.85)]:
                for g in opt.param_groups:
                    g["lr"] *= 0.46
            if step % 50 == 0:
                print("step", step, float(loss.detach()), flush=True)
            if step in [149, 349, steps - 1]:
                model.eval()
                torch.onnx.export(
                    model,
                    torch.zeros(1, 3, SZ, SZ),
                    str(args.output),
                    input_names=["image"],
                    output_names=["surface"],
                    opset_version=17,
                    dynamo=False,
                    external_data=False,
                )


if __name__ == "__main__":
    train(
        configure(
            "Locate the plane of a photographed chessboard", 700, "photo-plane-v1.onnx"
        )
    )
