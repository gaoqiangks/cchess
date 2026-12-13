"""Write the 920 distinct move readings followed by the nine blindfold prompts.

Run with Python 3 from the repository root:
    python tools/voice/generate_calls.py path/to/calls.txt

Use the same written key for both players' digits, 仕/士 and 相/象. The keys
keep 车 and 将 as written. Pronunciation hints belong in the synthesizer.
"""

import argparse
from pathlib import Path


DIGITS = "一二三四五六七八九"
PROMPTS = (
    "红方", "黑方", "红方行棋", "黑方行棋", "将军",
    "红方胜", "黑方胜", "没听清请重说", "走法无效请重说",
)


def moves(piece):
    restricted = {"士": "四五六", "象": "一三五七九", "帅": "四五六", "将": "四五六"}
    diagonal = {"马": (1, 2), "象": (2,), "士": (1,)}
    files = restricted.get(piece, DIGITS)
    for origin in files:
        head = piece + origin
        for target in files:
            distance = abs(DIGITS.index(origin) - DIGITS.index(target))
            if piece in "车炮":
                if distance:
                    yield head + "平" + target
                for direction in "进退":
                    yield head + direction + target
            elif piece in diagonal:
                if distance in diagonal[piece]:
                    for direction in "进退":
                        yield head + direction + target
            elif distance == 1:
                yield head + "平" + target
        if piece in "帅将兵卒":
            yield head + "进一"
        if piece in "帅将":
            yield head + "退一"

    if piece in "车炮马":
        for prefix in "前后":
            head = prefix + piece
            if piece in "车炮":
                for target in DIGITS:
                    yield head + "平" + target
            for direction in "进退":
                # A second rook on the same file limits either rook to eight
                # ranks. A cannon can jump its twin to capture nine ranks away.
                full = piece == "马" or (piece == "炮" and prefix + direction in ("前退", "后进"))
                for target in (DIGITS if full else DIGITS[:8]):
                    yield head + direction + target

    if piece in "兵卒":
        # Four or five pawns on a file, or two files with stacked pawns,
        # use numbered prefixes in XiangqiUtils.getSameFilePrefix.
        for prefix in "前中后一二三四五":
            yield prefix + piece + "进一"
            for target in DIGITS:
                yield prefix + piece + "平" + target


def calls():
    expected = {"车": 284, "炮": 286, "马": 96, "象": 16, "士": 8,
                "帅": 10, "将": 10, "兵": 105, "卒": 105}
    result = []
    for piece, count in expected.items():
        group = list(moves(piece))
        if len(group) != count or len(set(group)) != count:
            raise ValueError(f"Unexpected number of {piece} moves")
        result.extend(group)
    result.extend(PROMPTS)
    if len(result) != 929 or len(set(result)) != 929:
        raise ValueError("Expected 929 distinct voice keys")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    output = parser.parse_args().output
    data = calls()
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(("\n".join(data) + "\n").encode("utf-8"))
    print(f"Wrote {len(data)} voice keys to {output}")
