# Printed Pieces v1

The Android importer uses this offline classifier for woodblock scans, monochrome printed diagrams, pictogram lessons and sepia game pieces. The model takes a batch of RGB tiles of size 40 × 40, scaled to 0–1 in NCHW order. Each tile covers one intersection. Class 0 means an unsupported design. The other 60 logits cover four styles, each with an empty-square class and 14 piece classes. The symbol and style orders are recorded in the manifest.

`annotations.json.gz` contains 17,775 sampled tiles from 417 public-source images. Each image entry records the source page, original image or PDF page, the SHA-256 of the exact input file, 90 intersections in image coordinates, and grid spacing. The sample list stores the image index, intersection index and class. Repeated annotations are intentional training weights. Photos and other designs supply negative examples. Rights to the original images belong to their respective rights holders.

Use Python 3.13 with NumPy, Pillow, OpenCV, PyTorch and ONNX installed. Place the source images in one directory or its subdirectories. For PDF entries, the hash identifies the rasterized or cropped board used for annotation. A hash mismatch reports a missing input. The training command accepts any filenames.

```sh
python tools/printed_pieces/train.py path/to/images --output app/src/main/assets/model/printed-pieces-v1.onnx
```

Training uses 35 epochs and nine CPU threads by default. Android loads the packaged ONNX file directly. Board detection, perspective correction and the confidence checks are implemented in the Android source.
