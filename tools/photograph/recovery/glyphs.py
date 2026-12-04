"""Export an ONNX local-appearance gallery without image or position metadata."""

import cv2
import numpy as np
import onnx
from grid import GRID
from onnx import TensorProto as T
from onnx import helper as oh
from onnx import numpy_helper as nh

allxy = np.float32([(c, r) for r in range(10) for c in range(9)])
D = 11
offsets = np.linspace(-0.50, 0.50, D, dtype=np.float32)
points = np.stack(np.meshgrid(offsets, offsets), -1)


def samples(im, h, locations):
    xy = (locations[:, None, None, :] + points[None]).astype("float32")
    p = cv2.perspectiveTransform(xy.reshape(-1, D, 2), h)
    # Average four small samples to make the descriptors stable under image downsampling.
    arrays = []
    size = (len(locations), D, D, 3)
    for du, dv in [(-0.021, -0.021), (-0.021, 0.021), (0.021, -0.021), (0.021, 0.021)]:
        p = cv2.perspectiveTransform((xy + np.float32([du, dv])).reshape(-1, D, 2), h)
        batches = [
            cv2.remap(
                im,
                v,
                None,
                cv2.INTER_LINEAR,
                borderMode=cv2.BORDER_CONSTANT,
                borderValue=(127, 127, 127),
            )
            for v in np.array_split(p, 1 + len(p) // 26000)
        ]
        arrays.append(np.concatenate(batches).reshape(size).astype("float32"))
    rgb = sum(arrays) * 0.25
    gray = rgb[:, :, :, 0] * 0.30 + rgb[:, :, :, 1] * 0.59 + rgb[:, :, :, 2] * 0.11
    rg = rgb[:, :, :, 0] - rgb[:, :, :, 1]
    gb = rgb[:, :, :, 1] - rgb[:, :, :, 2]
    stats = rgb.mean((1, 2))
    chans = np.stack([gray, rg * 0.55, gb * 0.40], -1)
    patches = (chans - chans.mean((1, 2))[:, None, None, :]).reshape(len(locations), -1)
    patches = patches / np.maximum(48, np.linalg.norm(patches, axis=1, keepdims=True))
    return patches, stats


def make_gallery(frames, labels):
    patches = []
    colors = []
    symbols = []
    for key, symbols_on_board in labels.items():
        image, corners = frames[key]
        h = cv2.getPerspectiveTransform(GRID, corners)
        a, s = samples(image, h, allxy)
        patches.extend(a)
        colors.extend(s)
        symbols.extend(symbols_on_board)
    return np.stack(patches), np.stack(colors), np.array(symbols)


def export_gallery(frames, labels, path):
    a, col, sym = make_gallery(frames, labels)
    order = np.random.default_rng(781).permutation(len(a))
    a, col, sym = a[order], col[order], sym[order]
    nodes = []
    init = []

    def const(n, data):
        init.append(nh.from_array(np.asarray(data), n))
        return n

    def op(f, args, out, **kw):
        nodes.append(oh.make_node(f, args, [out], **kw))
        return out

    def sl(x, l, h, name):
        return op(
            "Slice",
            [x, const(name + "l", [l]), const(name + "h", [h]), const(name + "a", [1])],
            name,
        )

    v = sl("patches", 0, a.shape[1], "texture")
    w = const("texture_i8", np.int8(np.clip(np.round(a.T * 360), -127, 127)))
    w = op(
        "DequantizeLinear",
        [w, const("scale", np.float32(1 / 360)), const("zero", np.int8(0))],
        "texture_fp",
    )
    score = op("MatMul", [v, w], "similar")
    for channel in range(3):
        ch = sl(
            "patches",
            a.shape[1] + channel,
            a.shape[1] + channel + 1,
            "channel" + str(channel),
        )
        d = op(
            "Sub",
            [ch, const("colour" + str(channel), col[:, channel].reshape(1, -1))],
            "d" + str(channel),
        )
        d = op("Abs", [d], "abs" + str(channel))
        d = op(
            "Min",
            [d, const("cap" + str(channel), np.float32(120))],
            "clip" + str(channel),
        )
        d = op(
            "Mul",
            [d, const("wt" + str(channel), np.float32(0.105 / 120))],
            "cost" + str(channel),
        )
        score = op("Sub", [score, d], "corrected" + str(channel))
    ix = op("ArgMax", [score], "index", axis=1, keepdims=1)
    val = op("ReduceMax", [score], "confidence", axes=[1], keepdims=1)
    sy = op("Gather", [const("labels", np.int64([ord(s) for s in sym])), ix], "s")
    sy = op("Cast", [sy], "symbol", to=T.FLOAT)
    op("Concat", [val, sy], "matches", axis=1)
    inp = oh.make_tensor_value_info("patches", T.FLOAT, ["batch", a.shape[1] + 3])
    out = oh.make_tensor_value_info("matches", T.FLOAT, ["batch", 2])
    graph = oh.make_graph(nodes, "Photographic disc glyphs", [inp], [out], init)
    m = oh.make_model(graph, opset_imports=[oh.make_opsetid("", 13)], ir_version=8)
    onnx.checker.check_model(m)
    onnx.save(m, path)
