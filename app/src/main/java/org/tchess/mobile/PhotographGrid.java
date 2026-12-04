package org.tchess.mobile;

import android.graphics.*;
import java.util.Arrays;

/** Refines four approximate corners against line segments visible between the discs. */
final class PhotographGrid {
  private static final int STEP = 40, W = 440, H = 480;
  private static final float[] TARGET = {40, 40, 360, 40, 360, 400, 40, 400};
  private static final int[] GROUPS = {15, 3, 12, 9, 6, 1, 2, 4, 8};
  private final float[][] ridge = new float[2][W * H];
  private final float[][] samples = new float[2][];
  private final float[] mapped = new float[800];
  private final Matrix map = new Matrix();
  final float[] corners;
  final float strength;

  PhotographGrid(Bitmap image, float[] quad) {
    Matrix flatten = new Matrix(), inverse = new Matrix();
    boolean valid = flatten.setPolyToPoly(quad, 0, TARGET, 0, 4) && flatten.invert(inverse);
    corners = quad.clone();
    if (!valid) {
      strength = 0;
      return;
    }
    Bitmap patch = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    int[] pixels = new int[W * H];
    try {
      new Canvas(patch).drawBitmap(image, flatten, new Paint(Paint.FILTER_BITMAP_FLAG));
      patch.getPixels(pixels, 0, W, 0, 0, W, H);
    } finally {
      patch.recycle();
    }
    int[] grey = new int[pixels.length];
    for (int i = 0; i < grey.length; i++) {
      int p = pixels[i];
      grey[i] = ((p >> 16 & 255) * 77 + (p >> 8 & 255) * 150 + (p & 255) * 29) >> 8;
    }
    for (int dir = 0; dir < 2; dir++) {
      int d = dir == 0 ? 1 : W;
      float[] raw = new float[pixels.length], tmp = new float[pixels.length];
      for (int y = 5; y < H - 5; y++)
        for (int x = 5; x < W - 5; x++) {
          int i = y * W + x;
          int near = Math.min(grey[i + 3 * d], grey[i - 3 * d]) - grey[i];
          int far = Math.min(grey[i + 5 * d], grey[i - 5 * d]) - grey[i];
          raw[i] = Math.max(0, Math.min(45, near)) + Math.max(0, Math.min(45, far));
        }
      for (int y = 3; y < H - 3; y++)
        for (int x = 3; x < W - 3; x++) {
          int i = y * W + x;
          tmp[i] = (raw[i - 2] + 4 * raw[i - 1] + 6 * raw[i] + 4 * raw[i + 1] + raw[i + 2]) / 16f;
        }
      for (int y = 3; y < H - 3; y++)
        for (int x = 3; x < W - 3; x++) {
          int i = y * W + x;
          ridge[dir][i] =
              Math.min(
                  30,
                  (tmp[i - 2 * W] + 4 * tmp[i - W] + 6 * tmp[i] + 4 * tmp[i + W] + tmp[i + 2 * W])
                      / 16f);
        }
      float[] buf = new float[800];
      int len = 0;
      for (int x = 0; x < (dir == 0 ? 9 : 8); x++)
        for (int y = 0; y < (dir == 0 ? 9 : 10); y++) {
          if (dir == 0 && y == 4 && x != 0 && x != 8) continue;
          for (float v : new float[] {.32f, .43f, .54f, .66f}) {
            buf[len++] = STEP * (1 + x + (dir == 0 ? 0 : v));
            buf[len++] = STEP * (1 + y + (dir == 0 ? v : 0));
          }
        }
      samples[dir] = Arrays.copyOf(buf, len);
    }
    float[] best = TARGET.clone();
    float score = score(best);
    for (int radius : new int[] {12, 7, 4, 2, 1})
      for (int pass = 0; pass < 2; pass++)
        for (int group : GROUPS) {
          float[] before = best;
          for (int dir = 0; dir < 4; dir++) {
            float[] candidate = before.clone();
            boolean inside = true;
            for (int i = 0; i < 4; i++)
              if ((group & (1 << i)) != 0) {
                int axis = 2 * i + dir / 2;
                candidate[axis] += dir % 2 == 0 ? radius : -radius;
                if (Math.abs(candidate[axis] - TARGET[axis]) > STEP * .98f) inside = false;
              }
            if (inside) {
              float s = score(candidate);
              if (s > score) {
                score = s;
                best = candidate;
              }
            }
          }
        }
    inverse.mapPoints(corners, best);
    strength = score;
    Arrays.fill(ridge, null);
  }

  private float score(float[] q) {
    if (!map.setPolyToPoly(TARGET, 0, q, 0, 4)) return -1000;
    float value = 0;
    for (int dir = 0; dir < 2; dir++) {
      float[] points = samples[dir];
      map.mapPoints(mapped, 0, points, 0, points.length / 2);
      float sum = 0;
      for (int i = 0; i < points.length; i += 2) {
        int x = Math.round(mapped[i]), y = Math.round(mapped[i + 1]);
        if (x >= 0 && x < W && y >= 0 && y < H) sum += ridge[dir][y * W + x];
      }
      value += 2 * sum / points.length;
    }
    for (int i = 0; i < 8; i += 2)
      value -= .003f * Math.hypot(q[i] - TARGET[i], q[i + 1] - TARGET[i + 1]);
    return value;
  }
}
