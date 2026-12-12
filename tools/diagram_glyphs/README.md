# Flat diagram lettering

The importer locates the rims of filled and outlined counters on a 9 × 10 grid. It estimates the common radius on the page, samples the face colour separately from the character and normalizes the interior ink to 16 × 16 values. The ONNX graph compares these values with Chinese lettering from Noto Sans SC and Noto Serif SC. Rooks, horses and cannons can also match a clearly legible glyph on the opposite side of the same board. The Android reader checks both lettering orientations, competing glyphs, and the legality of the resulting position before accepting it. Other images continue through the existing readers.

For faded monochrome prints, the reader estimates ink and paper levels from the board before testing the rims. It uses a smaller interior to keep blurred outlines out of the glyphs. A close match to a confident black rook or pawn on the same page can reinforce that class only when it was already the leading choice. The colour guard keeps red discs on the original path.

The template builder requires Python, NumPy, Pillow, OpenCV and ONNX. It uses the regular and bold weights of the two variable fonts, including simplified and traditional character forms. Templates contain synthetic lettering only. No game position or image from the evaluation set is an input to the build.

```sh
python tools/diagram_glyphs/build.py NotoSansSC-VF.ttf NotoSerifSC-VF.ttf --output app/src/main/assets/model/diagram-glyphs-v1.onnx
```

The released reference was generated from Noto Sans SC 2.04 (SHA-256 `763146584cf0710223441356b4395e279021b0806c196614377a7a0174ae074a`) and Noto Serif SC 2.02 (`a4aed9985a5916fbf6690456f8732a9fccd517938e353165d4142b4f11a39280`). Both font notices and the SIL Open Font License are included in [DiagramGlyphs-NOTICE.txt](../../app/src/main/assets/licenses/DiagramGlyphs-NOTICE.txt).
