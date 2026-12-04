package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import java.util.BitSet;

/** Compares glyphs printed in the same diagram. No photograph or template is retained. */
final class BoardGlyphs {
  private static final int SIDE = 21, CORE = 17, OFFSETS = SIDE - CORE + 1;

  private BoardGlyphs() {}

  static void refine(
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
    Bitmap sample = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888);
    Glyph[] glyphs = new Glyph[90];
    try {
      Canvas canvas = new Canvas(sample);
      Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
      Matrix matrix = new Matrix();
      float scaleX = (SIDE - 1) / (.64f * board.w / 8);
      float scaleY = (SIDE - 1) / (.64f * board.h / 9);
      int[] pixels = new int[SIDE * SIDE];
      for (int i = 0; i < 90; i++) {
        if (centres[i] == null) continue;
        float x = left + centres[i].cx / sx, y = top + centres[i].cy / sy;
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
    Detector.Box[] before = chosen.clone();
    for (int i = 0; i < 90; i++) {
      if (needsGlyph.get(i)) chosen[i] = null;
      if (glyphs[i] == null) continue;
      char current = before[i].piece;
      if (!needsGlyph.get(i)
          && ("pbnrc".indexOf(Character.toLowerCase(current)) < 0
              || Character.toLowerCase(current) == 'b'
                  && (Position.elephantPoint(i % 9, i / 9)
                      || Position.elephantPoint(i % 9, 9 - i / 9)))) continue;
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
        float score = Math.max(glyphs[i].match(glyphs[j]), glyphs[j].match(glyphs[i]));
        byType[k] = Math.max(byType[k], score);
        if (sameSide && score > .93f) sameSideMatches[k]++;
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
      if (needsGlyph.get(i)) {
        if (piece == current && sameSideMatches[best] > 0) chosen[i] = before[i];
      } else if (piece != current
          && ("rnc".indexOf(Character.toLowerCase(piece)) >= 0
              || Character.toLowerCase(piece) == 'p' && sameSideMatches[best] >= 2)) {
        Detector.Box box = before[i];
        chosen[i] = new Detector.Box(piece, box.cx, box.cy, box.w, box.h, box.score);
      }
    }
  }

  private static final class Glyph {
    final float[] luma = new float[SIDE * SIDE], centred = new float[CORE * CORE];
    final float[] inverseNorm = new float[OFFSETS * OFFSETS];

    Glyph(int[] pixels) {
      for (int i = 0; i < pixels.length; i++) {
        int c = pixels[i];
        luma[i] = (77 * Color.red(c) + 150 * Color.green(c) + 29 * Color.blue(c)) / 256f;
      }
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
