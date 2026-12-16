package org.cchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import java.util.Arrays;
import java.util.BitSet;

/** Compares glyphs printed in the same diagram. No photograph or template is retained. */
final class BoardGlyphs {
  private static final int SIDE = 21, CORE = 17, OFFSETS = SIDE - CORE + 1;

  private BoardGlyphs() {}

  private static Glyph[] sample(Bitmap source, float width, float height, float[] xs, float[] ys,
      BitSet selected) {
    Bitmap sample = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888);
    Glyph[] glyphs = new Glyph[90];
    try {
      Canvas canvas = new Canvas(sample);
      Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
      Matrix matrix = new Matrix();
      float scaleX = (SIDE - 1) / (.64f * width / 8);
      float scaleY = (SIDE - 1) / (.64f * height / 9);
      int[] pixels = new int[SIDE * SIDE];
      for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) {
        float x = xs[i], y = ys[i];
        if (x < SIDE / (2 * scaleX)
            || y < SIDE / (2 * scaleY)
            || x + SIDE / (2 * scaleX) >= source.getWidth()
            || y + SIDE / (2 * scaleY) >= source.getHeight()) continue;
        matrix.setScale(scaleX, scaleY);
        matrix.postTranslate(SIDE * .5f - x * scaleX, SIDE * .5f - y * scaleY);
        canvas.drawColor(Color.GRAY);
        canvas.drawBitmap(source, matrix, paint);
        sample.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE);
        glyphs[i] = new Glyph(pixels);
      }
    } finally {
      sample.recycle();
    }
    return glyphs;
  }

  // Count violations alone are weak evidence: an obscured horse can look like a
  // third rook. Compare the ink at the fitted intersections, independently of
  // which classifier supplied the label or where it placed the detection box.
  static boolean confirmExcess(Bitmap source, Detector.Recognition draft) {
    PrintedGrid grid = draft.sourceGrid;
    if (grid == null || grid.dx < SIDE || grid.dy < SIDE) return false;
    BitSet cells = new BitSet(90);
    for (char p : "ABRNCPabrncp".toCharArray()) {
      cells.clear();
      for (int i = 0; i < 90; i++)
        if (draft.board[i / 9][i % 9] == p) cells.set(draft.imageFlipped ? 89 - i : i);
      if (cells.cardinality() <= Position.materialLimit(p)) continue;
      Glyph[] faces = sample(source, grid.dx * 8, grid.dy * 9, grid.x, grid.y, cells);
      if (!allMatch(faces, cells)) continue;
      for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1))
        draft.review.set(draft.imageFlipped ? 89 - i : i);
      return true;
    }
    return false;
  }

  private static boolean allMatch(Glyph[] faces, BitSet cells) {
    for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) {
      Glyph a = faces[i];
      if (a == null) return false;
      for (int j = cells.nextSetBit(0); j < i; j = cells.nextSetBit(j + 1)) {
        Glyph b = faces[j];
        if (!a.sameFace(b, Math.max(a.match(b), b.match(a)))) return false;
      }
    }
    return true;
  }

  static BitSet[] refine(
      Bitmap source,
      Detector.Box board,
      int left,
      int top,
      float sx,
      float sy,
      Detector.Box[] centres,
      Detector.Box[] chosen,
      boolean[] trusted,
      BitSet needsGlyph) {
    float[] xs = new float[90], ys = new float[90];
    BitSet selected = new BitSet(90);
    for (int i = 0; i < 90; i++) {
      if (centres[i] == null) continue;
      xs[i] = left + centres[i].cx / sx;
      ys[i] = top + centres[i].cy / sy;
      selected.set(i);
    }
    Glyph[] glyphs = sample(source, board.w, board.h, xs, ys, selected);
    Detector.Box[] before = chosen.clone();
    BitSet[] peers = new BitSet[90];
    float[][] matches = new float[90][];
    for (int i = 0; i < 90; i++) {
      if (needsGlyph.get(i)) chosen[i] = null;
      if (glyphs[i] == null) continue;
      if (trusted[i]) {
        matches[i] = new float[90];
        Arrays.fill(matches[i], -1);
      }
      char current = before[i].piece;
      float[] byType = new float[Detector.LABELS.length()];
      int[] sameSideMatches = new int[byType.length];
      for (int j = 0; j < 90; j++) {
        if (i == j || !trusted[j] || glyphs[j] == null) continue;
        char candidate = before[j].piece;
        boolean sameSide = Character.isUpperCase(candidate) == Character.isUpperCase(current);
        if (!sameSide) {
          if ("rnc".indexOf(Character.toLowerCase(candidate)) < 0) continue;
          candidate =
              Character.isUpperCase(current)
                  ? Character.toUpperCase(candidate)
                  : Character.toLowerCase(candidate);
        }
        int k = Detector.LABELS.indexOf(candidate);
        // A candidate can be eligible in just one direction. Only the bidirectional
        // shape score is symmetric, so keep the side and label checks above.
        float score = matches[j] == null ? -1 : matches[j][i];
        if (score < 0) {
          score = Math.max(glyphs[i].match(glyphs[j]), glyphs[j].match(glyphs[i]));
          if (trusted[i]) matches[i][j] = score;
        }
        byType[k] = Math.max(byType[k], score);
        if (sameSide && score > .93f) sameSideMatches[k]++;
        // Capture the shape relationship before either reader changes a label.
        if (i < j && sameSide && trusted[i] && glyphs[i].sameFace(glyphs[j], score)) {
          if (peers[i] == null) peers[i] = new BitSet(90);
          if (peers[j] == null) peers[j] = new BitSet(90);
          peers[i].set(j);
          peers[j].set(i);
        }
      }
      int best = 0;
      float second = 0;
      for (int k = 1; k < byType.length; k++) {
        if (byType[k] > byType[best]) {
          second = byType[best];
          best = k;
        } else second = Math.max(second, byType[k]);
      }
      char piece = Detector.LABELS.charAt(best);
      if (byType[best] <= .935f || byType[best] - second <= .085f) continue;
      if (!needsGlyph.get(i)
          && ("pbnrc".indexOf(Character.toLowerCase(current)) < 0
              || Character.toLowerCase(current) == 'b'
                  && (Position.elephantPoint(i % 9, i / 9)
                      || Position.elephantPoint(i % 9, 9 - i / 9)))) continue;
      if (needsGlyph.get(i)) {
        if (piece == current && sameSideMatches[best] > 0) chosen[i] = before[i];
      } else if (piece != current
          && ("rnc".indexOf(Character.toLowerCase(piece)) >= 0
              || Character.toLowerCase(piece) == 'p' && sameSideMatches[best] >= 2)) {
        Detector.Box box = before[i];
        chosen[i] = new Detector.Box(piece, box.cx, box.cy, box.w, box.h, box.score);
      }
    }
    return peers;
  }

  private static final class Glyph {
    final float[] luma, centred = new float[CORE * CORE];
    final float[] inverseNorm = new float[OFFSETS * OFFSETS];
    Glyph smoothed;

    Glyph(int[] pixels) {
      this(luminance(pixels));
    }

    private static float[] luminance(int[] pixels) {
      float[] values = new float[pixels.length];
      for (int i = 0; i < pixels.length; i++) {
        int c = pixels[i];
        values[i] = (77 * Color.red(c) + 150 * Color.green(c) + 29 * Color.blue(c)) / 256f;
      }
      return values;
    }

    private Glyph(float[] luma) {
      this.luma = luma;
      for (int y = 0; y < OFFSETS; y++)
        for (int x = 0; x < OFFSETS; x++) {
          float sum = 0, sumSquares = 0;
          for (int v = 0; v < CORE; v++)
            for (int u = 0; u < CORE; u++) {
              float g = luma[(y + v) * SIDE + x + u];
              sum += g;
              sumSquares += g * g;
            }
          float variance = sumSquares - sum * sum / (CORE * CORE);
          if (variance < CORE * CORE * 100) continue;
          float inverse = (float) (1 / Math.sqrt(variance));
          inverseNorm[y * OFFSETS + x] = inverse;
          if (x == OFFSETS / 2 && y == OFFSETS / 2) {
            float mean = sum / (CORE * CORE);
            for (int v = 0; v < CORE; v++)
              for (int u = 0; u < CORE; u++)
                centred[v * CORE + u] = (luma[(y + v) * SIDE + x + u] - mean) * inverse;
          }
        }
    }

    // Sampling a sharp stroke at slightly different centres can shift its weight into an
    // adjacent pixel. Compare both faces at a second scale before discarding a close match.
    private Glyph smooth() {
      if (smoothed != null) return smoothed;
      float[] values = luma.clone();
      for (int y = 1; y < SIDE - 1; y++)
        for (int x = 1; x < SIDE - 1; x++) {
          int i = y * SIDE + x;
          values[i] = (4 * luma[i] + 2 * (luma[i-1] + luma[i+1] + luma[i-SIDE] + luma[i+SIDE])
              + luma[i-SIDE-1] + luma[i-SIDE+1] + luma[i+SIDE-1] + luma[i+SIDE+1]) / 16;
        }
      return smoothed = new Glyph(values);
    }

    private boolean sameFace(Glyph other, float score) {
      if (score >= .94f) return true;
      if (score <= .82f) return false;
      Glyph a = smooth(), b = other.smooth();
      return Math.max(a.match(b), b.match(a)) >= .955f;
    }

    float match(Glyph other) {
      if (inverseNorm[inverseNorm.length / 2] == 0) return 0;
      float best = 0;
      for (int y = 0; y < OFFSETS; y++)
        for (int x = 0; x < OFFSETS; x++) {
          float inverse = other.inverseNorm[y * OFFSETS + x];
          if (inverse == 0) continue;
          float dot = 0;
          for (int v = 0; v < CORE; v++) {
            int a = v * CORE, b = (y + v) * SIDE + x;
            for (int u = 0; u < CORE; u++) dot += centred[a + u] * other.luma[b + u];
          }
          best = Math.max(best, dot * inverse);
        }
      return best;
    }
  }
}
