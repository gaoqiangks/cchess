"""Rebuild the Mandarin blindfold clips on a desktop CPU, never on Android.

From https://huggingface.co/onnx-community/Kokoro-82M-v1.1-zh-ONNX/tree/6cc0f0d2ebe369a68b0df87c2b65c1af8c0ac3e3
save onnx/model.onnx, voices/zm_009.bin and tokenizer.json in one directory.
Use Python 3.10+, NumPy, onnxruntime and soundfile >= 0.13 with libvorbis.
Run: python tools/voice/render_calls.py MODEL_DIRECTORY OUTPUT_DIRECTORY
The network adds noise during synthesis. Small timing and waveform differences
are expected between runs. Keep the reviewed clips for regular app builds.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
import soundfile as sf

from generate_calls import calls


SHA256 = {
    "model.onnx": "94b973941b1852754f979be5d5e20be666d5c81d9bb886b88ae1dc85c9b895ca",
    "zm_009.bin": "7b74d6ed22f201e2fa28758e78ce6197082779f2b80e69ea1bf877908609514a",
    "tokenizer.json": "5715a60b09d5e4b9074435d68c6ccd5675b9d48b220e109fdea3cda681e23d15",
}
RATE = 24000

# Kokoro Chinese phones. Read 车 as jū, 将 as jiàng except for 将军, 重 as chóng.
PHONES = dict(zip(
    "一二三四五六七八九前中后车马炮象士帅将兵卒进退平红黑方行棋军胜没听清请重说走法无效",
    ("ㄧ1 ㄦ4 ㄙㄢ1 ㄙㄭ4 ㄨ3 ㄌ又4 ㄑㄧ1 ㄅㄚ1 ㄐ又3 "
     "ㄑ言2 ㄓ中1 ㄏㄡ4 ㄐㄩ1 ㄇㄚ3 ㄆㄠ4 ㄒ阳4 ㄕ十4 ㄕ外4 ㄐ阳4 ㄅ应1 ㄗㄨ2 "
     "ㄐ阴4 ㄊ为4 ㄆ应2 ㄏ中2 ㄏㄟ1 ㄈㄤ1 ㄒ应2 ㄑㄧ2 ㄐ云1 ㄕㄥ4 "
     "ㄇㄟ2 ㄊ应1 ㄑ应1 ㄑ应3 ㄔ中2 ㄕ我1 ㄗㄡ3 ㄈㄚ3 ㄨ2 ㄒ要4").split(), strict=True))


def phones(text):
    if text == "将军":
        return "ㄐ阳1ㄐ云1"
    parts = [PHONES[c] for c in text]
    for i in range(len(parts) - 1):
        if parts[i].endswith("3") and parts[i + 1].endswith("3"):
            parts[i] = parts[i][:-1] + "2"
    if "请" in text:
        parts.insert(text.index("请"), ", ")
    elif len(text) == 4:
        parts.insert(2, " ")
    return "".join(parts)


def generate(text, session, vocab, styles):
    # Render in context so the two side announcements do not sound sentence-final.
    # The four syllables of a move always come from one uninterrupted utterance.
    side = text in ("红方", "黑方")
    suffix = text == "将军" or text.endswith("胜")
    solo = text.endswith("行棋") or text.endswith("重说")
    before = "" if side or solo else (phones("炮二平五") if suffix else phones("红方")) + ", "
    after = ", " + phones("炮二平五") + "." if side else "."
    seq = before + phones(text) + after
    ids = [vocab[c] for c in seq]
    pcm, durations = session.run(["waveform", "duration"], {
        "input_ids": np.array([[0, *ids, 0]], np.int64),
        "style": styles[[len(ids) - 1]],
        "speed": np.array([0.95], np.float32),
    })
    pcm = pcm.ravel()
    if side or before:
        # Each duration unit is 25 ms, or 600 samples. Skip the leading BOS token.
        index = 1 + seq.index(",")
        start = 600 * int(durations[:index].sum())
        end = 600 * int(durations[:index + 2].sum())
        # Find the quietest 10 ms in the model's comma pause.
        margin = 120
        energy = np.convolve(pcm[start - margin:end + margin] ** 2, np.ones(2 * margin), mode="valid")
        cut = start + np.argmin(energy)
        pcm = pcm[:cut] if side else pcm[cut:]
    start, end = np.flatnonzero(np.abs(pcm) > 0.004)[[0, -1]]
    pcm = pcm[max(0, start - 840):end + 1200]
    ramp = np.linspace(0., 1., 144)
    pcm[:144] *= ramp
    pcm[-144:] *= ramp[::-1]
    return pcm * min(0.085 / np.sqrt(np.mean(pcm ** 2)), 0.83 / np.max(np.abs(pcm)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("models", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    for name, expected in SHA256.items():
        if hashlib.sha256((args.models / name).read_bytes()).hexdigest() != expected:
            raise ValueError(f"Unexpected SHA-256 of {name}")
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = 1
    opt.inter_op_num_threads = 1
    opt.add_session_config_entry("session.intra_op.allow_spinning", "0")
    session = ort.InferenceSession(str(args.models / "model.onnx"), sess_options=opt,
                                   providers=["CPUExecutionProvider"])
    vocab = json.loads((args.models / "tokenizer.json").read_bytes())["model"]["vocab"]
    styles = np.fromfile(args.models / "zm_009.bin", "<f4").reshape(-1, 256)
    args.output.mkdir(parents=True, exist_ok=True)

    def render(text):
        pcm = generate(text, session, vocab, styles)
        if not np.isfinite(pcm).all() or not RATE // 4 < len(pcm) < RATE * 4:
            raise ValueError(f"Invalid waveform for {text}")
        sf.write(args.output / (text + ".ogg"), pcm, RATE, subtype="VORBIS", compression_level=0.65)

    with ThreadPoolExecutor(args.workers) as pool:
        list(pool.map(render, calls()))


if __name__ == "__main__":
    main()
