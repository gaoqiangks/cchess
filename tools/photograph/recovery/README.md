# Photographic grid and disc recovery

The first network predicts whether a pixel belongs to the board and its continuous file and rank coordinates. The reader fits a homography to those coordinates. It refines the lattice using local appearance matches. Each match compares an 11 × 11 RGB patch with labelled examples of an intersection, including empty and obscured intersections. The ONNX gallery stores quantized local texture, mean colour and a piece/empty/unknown label. Its exemplars have shuffled order and carry no file identifiers or square coordinates.

The camera reader requires at least 55 strong local matches and eight strongly supported pieces before it adopts a reading. It marks unsupported/obscured intersections for review and returns the remaining visible pieces in a draft. Photos with inadequate support continue through the other cchess readers.

Use Python 3.13, PyTorch, NumPy, OpenCV, Pillow and ONNX. From the repository root, rebuild the local gallery with these commands. Replace the input and output directories with your own paths.

```shell
python tools/photograph/recovery/train.py path/to/originals --part glyphs --output path/to/output
python tools/photograph/recovery/train.py path/to/originals --part grid --negatives path/to/book-scans path/to/diagram-images --output path/to/output
```

The grid trainer uses 2,300 AdamW steps with geometric and colour augmentation. The release training used the 33 project photographs and six groups of negative examples (old book scans, electronic diagrams and instructional screenshots from the two source collections). The local gallery uses the twelve rechecked photographs in `cell-labels.json`. Results on those twelve images measure calibration coverage. Evaluate unseen camera sources separately when adding or reviewing training data.

For additional photographs, append their source information, SHA-256 and four clockwise normalized outer intersections to a copy of `../annotations.json`. Add each reviewed 90-character physical row-major label string to a copy of `cell-labels.json`, keyed by the same checksum. A period is a visible empty intersection and a question mark is an unresolved intersection. Supply the copies through `--annotations` and `--cells`. Only the two generated ONNX files are packaged in the application.
