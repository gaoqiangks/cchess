"""Build the flat diagram glyph matcher from SIL Open Font License Noto variable fonts."""

import argparse
from pathlib import Path

import cv2
import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper
from PIL import Image, ImageDraw, ImageFont

LETTERS = (
    "将將",
    "士",
    "象",
    "车車",
    "马馬",
    "炮砲",
    "卒",
    "帅帥",
    "仕",
    "相",
    "车車俥",
    "马馬傌",
    "炮砲",
    "兵",
)
SIZE = 16


def descriptor(font, letter):
    canvas = Image.new("L", (84, 84))
    ImageDraw.Draw(canvas).text((9, 0), letter, font=font, fill=255)
    ink = np.asarray(canvas, dtype=np.float32) / 255
    y, x = np.where(ink > 0.24)
    if len(x) == 0:
        raise ValueError(f"Empty glyph for {letter}")
    crop = ink[y.min() : y.max() + 1, x.min() : x.max() + 1]
    features = cv2.resize(crop, (SIZE, SIZE), interpolation=cv2.INTER_AREA).ravel()
    features -= features.mean()
    return features / np.linalg.norm(features)


def build(font_files, output):
    variants = [[] for _ in LETTERS]
    for font_file in font_files:
        font = ImageFont.truetype(str(font_file), size=56)
        for weight in (300, 450, 650, 850):
            font.set_variation_by_axes([weight])
            for i, letters in enumerate(LETTERS):
                variants[i].extend(descriptor(font, letter) for letter in letters)
    matrix = np.ascontiguousarray(np.vstack([v for group in variants for v in group]).T)
    lengths = np.array([len(group) for group in variants], dtype=np.int64)
    names = [f"style{i}" for i in range(len(variants))]
    scores = [f"score{i}" for i in range(len(variants))]
    nodes = [
        helper.make_node("MatMul", ["faces", "references"], ["similarity"]),
        helper.make_node("Split", ["similarity", "lengths"], names, axis=1),
        *[
            helper.make_node("ReduceMax", [name], [score], axes=[1], keepdims=1)
            for name, score in zip(names, scores)
        ],
        helper.make_node("Concat", scores, ["scores"], axis=1),
    ]
    graph = helper.make_graph(
        nodes,
        "Printed Chinese chess lettering",
        [
            helper.make_tensor_value_info(
                "faces", TensorProto.FLOAT, ["faces_count", SIZE * SIZE]
            )
        ],
        [
            helper.make_tensor_value_info(
                "scores", TensorProto.FLOAT, ["faces_count", len(variants)]
            )
        ],
        [
            numpy_helper.from_array(matrix, "references"),
            numpy_helper.from_array(lengths, "lengths"),
        ],
    )
    model = helper.make_model(
        graph, producer_name="TCHESS", opset_imports=[helper.make_opsetid("", 13)]
    )
    model.ir_version = 8
    onnx.checker.check_model(model)
    onnx.save(model, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sans", type=Path)
    parser.add_argument("serif", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    build([args.sans, args.serif], args.output)
