# Photographed boards and disc faces

The Android reader uses two locally trained models. One predicts a board mask and corner likelihoods from a 160 × 160 RGB image. The second scores the empty square and the fourteen coloured piece types on a 48 × 48 RGB crop. The Java reader fits the grid to visible rulings, checks both possible board axes, measures disc rims, and combines rotated readings before evaluating the position under Xiangqi rules.

The project distributes the ONNX weights and training source under GPLv3. The annotation manifest records the source of each photograph, the SHA-256 of the training file, its four ordered outer intersections in normalized coordinates, and the 90 row-major labels. A period denotes a visibly empty square. A question mark marks a square excluded from piece training. Image rights remain with the original creators.

Use Python 3.13 with PyTorch, ONNX, NumPy, Pillow and OpenCV. Place the source photographs identified in the manifest in a directory. The loader matches by hash, irrespective of filenames. Run the following commands from the project root.

```sh
python tools/photograph/train_planes.py path/to/images --output app/src/main/assets/model/photo-plane-v1.onnx
python tools/photograph/train_faces.py path/to/images --output app/src/main/assets/model/photo-faces-v1.onnx
```

The plane and piece models train for 700 and 1,050 steps respectively. The piece trainer excludes images 281, 302, 309, 438 and 445 from its training batches. Image 302 was used to validate the Android reader and its rule-based candidate selection. Its corners were available to the plane trainer. Evaluation on this small collection measures performance on these images.
