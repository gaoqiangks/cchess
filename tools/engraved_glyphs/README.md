# Monochrome woodblock glyphs

The Android printed-board reader fits the grid, searches each intersection for a dark circular rim, and reads recovered faces at both orientations. A second classifier reads the fourteen Xiangqi piece symbols. Its output is combined with the existing printed-board reader when both palace locations and the ink style agree. A visible piece on an illegal square stays in an editor draft.

The training annotations cover 305 individually read discs from move-notation columns on 62 pages. The columns come from the two historical scans listed in `annotations.json`. Coordinates are expressed in pixels in the original embedded page raster. The ten report images used for development and the five additional evaluation pages were excluded from glyph collection. No board position or image identifier is embedded in the reader.

Use Python with PyMuPDF, NumPy, OpenCV, Pillow, PyTorch and ONNX. Download the two PDFs from their Commons file pages in manifest order and run

```sh
python tools/engraved_glyphs/train.py book1.pdf book2.pdf --output app/src/main/assets/model/engraved-glyphs-v1.onnx
```

The trainer verifies the original files by SHA-256. The input to the exported classifier is an NCHW batch of 36 × 36 normalized single-channel ink images. The score order is `kabrncpKABRNCP`. The model and training code are released under the project license.
