# Warm-paper woodblock glyphs

The offline reader recognizes the 14 Xiangqi pieces and empty intersections in digitized woodblock diagrams. Each input covers 1.44 times the smaller grid spacing around a single intersection. The reader samples the green channel at 32 × 32 pixels and normalizes ink relative to the local paper and its dark strokes. The output order is `.kabrncpKABRNCP`, with a dot for empty. Both the input `glyphs` (N × 1 × 32 × 32) and the output `scores` (N × 15 raw logits) accept a variable batch size.

## Annotations and evaluation

The source is the Xinjiang Library scan of the 1632 edition of 《橘中秘》. The annotation manifest records the PDF source, PDF page number, board crop description and SHA-256 digest of the exact input image, the ninety physical intersections, grid spacing, and the reviewed layouts. The images are single-board gallery crops or two-page spreads from that scan. The model uses individual image crops during inference.

The corpus has 102 boards from 96 gallery images covering 62 source pages. Of these boards, 23 in 18 images were re-read square by square to resolve reported errors. The other 79 use board readings previously marked correct during review. The `reread` field identifies the 23 cases. One page has an old printing error with separately handwritten corrections on top of four discs. Its annotations record the ink inside the printed discs.

The training script first excludes every source page containing a re-read example. Training on the remaining 70 boards and evaluating on the 23 re-read boards gives 151 correct disc classifications out of 174 and one falsely occupied intersection out of 1,896 empty intersections. The final model trains on all 102 boards. With the annotated grid coordinates, it recovers all 2,070 intersections on the included 23 boards. These are glyph-level measurements on this edition. The Android importer applies additional page, geometry and confidence checks.

On a warm-paper draft with several misplaced first-rank pieces, the importer can also examine handwritten notes above the discs using the packaged Chinese character recognizer. It compares each reading against the entire OCR alphabet at multiple crop sizes. Three or more evidence-backed changes must preserve both the army and material and produce a playable position to be offered as an optional correction. The literal board and the other half of a spread remain available.

## Handwritten corrections

When a home rank in a woodblock has several pieces outside their legal
squares, the reader can check for handwritten corrections above the printed
pieces with the existing PaddleOCR model. It requires repeated character
readings, the same pieces and colours, and a legal result. The gallery lets
the reader choose the manuscript correction or the literal print. Both
boards of a spread remain individually selectable.

## Rebuild

Use the original gallery images referenced by the manifest as input. The trainer finds them by SHA-256 inside the specified directory. The model was built with Python 3.13.5, NumPy 2.5.5, SciPy 1.18.1, Pillow 13.0.0, PyTorch 2.15.0+cpu and ONNX 1.23.2.

```sh
python tools/book_glyphs/train.py /path/to/gallery/images --output app/src/main/assets/model/book/book-glyphs-v1.onnx
```

The SHA-256 digest of the model rebuilt in this environment is `f62d412901aad9bfe2f11287815ad5105a84788dd42603c1c2fd665c6c77fd71`.
