"""Build an offline, editable comparison report from GalleryCorpusTest results.

Save adb's instrumentation output, or a JSON array of its corpusRow objects.
Use the same numbered fixture images as the test. For example:

    python render.py run.log --images fixtures --version 0.2.12 --output review.html
"""

import argparse
import json
import os
from html import escape
from pathlib import Path
from urllib.parse import quote


def write_report(records, output, *, version, previous_version="", apk_href="", csv_href="",
                 template=Path(__file__).with_name("template.html")):
    """Write a local report. Image URLs in records are relative to the output HTML."""
    page = template.read_text(encoding="utf-8")
    for token, value in (("@@VERSION@@", version), ("@@PREVIOUS_VERSION@@", previous_version),
                         ("@@APK@@", apk_href), ("@@CSV@@", csv_href)):
        page = page.replace(token, escape(value, quote=True))
    if page.count("@@DATA@@") != 1:
        raise ValueError("Missing or duplicate records placeholder")
    data = json.dumps(records, ensure_ascii=False, separators=(",", ":"))
    output.write_text(page.replace("@@DATA@@", data.replace("<", "\\u003c")), encoding="utf-8")


def corpus_rows(path):
    raw = path.read_bytes()
    encoding = "utf-16" if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8-sig"
    content = raw.decode(encoding)
    if content.lstrip().startswith("["):
        return json.loads(content)
    marker = "INSTRUMENTATION_STATUS: corpusRow="
    return [json.loads(line[len(marker):]) for line in content.splitlines() if line.startswith(marker)]


def local_url(image, report):
    try:
        relative = os.path.relpath(image, report.parent)
    except ValueError:  # A file on another Windows drive has no relative path.
        return image.resolve().as_uri()
    return quote(Path(relative).as_posix(), safe="/")


def review_record(row, image, output):
    fen, draft = row.get("fen", ""), row.get("draft", "")
    return {
        "i": row["id"], "file": image.name, "image": local_url(image, output), "cat": "本地图片",
        "state": "read" if fen else "partial" if draft else "miss",
        "fen": fen, "draft": draft, "turn": row.get("turn", ""), "flip": row.get("flipped", False),
        "alt": row.get("alternative", ""), "altDraft": row.get("alternativeDraft", ""),
        "altFlip": row.get("alternativeFlipped", False), "altTurn": row.get("alternativeTurn", ""),
        "altProblem": row.get("alternativeProblem", ""),
        "direction": "左 / 右" if row.get("sideBySide") else "上 / 下",
        "message": row.get("problem") or row.get("error", ""), "check": "sample", "previous": "",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("results", type=Path, nargs="+", help="Instrumentation logs or JSON batches")
    parser.add_argument("--images", required=True, type=Path, help="Numbered image fixtures")
    parser.add_argument("--version", required=True, help="Recognition version being reviewed")
    parser.add_argument("--output", required=True, type=Path, help="Destination HTML file")
    args = parser.parse_args()

    extensions = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".heic"}
    images = {}
    for image in args.images.iterdir():
        if image.is_file() and image.stem.isascii() and image.stem.isdigit() and image.suffix.lower() in extensions:
            key = int(image.stem)
            if key in images:
                parser.error(f"Multiple images with ID {key}: {images[key]} and {image}")
            images[key] = image

    records = {}
    for batch in args.results:
        for row in corpus_rows(batch):
            key = row["id"]
            if key in records or key not in images:
                parser.error(f"Duplicate result or missing original image for ID {key} in {batch}")
            records[key] = review_record(row, images[key], args.output)
    if not records:
        parser.error("No corpusRow results found")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    write_report([records[key] for key in sorted(records)], args.output, version=args.version)


if __name__ == "__main__":
    main()
