package org.cchess.mobile;

import android.graphics.*;
import java.util.Arrays;

/** Fits the printed rulings themselves. Each half has five ranks; antique river widths vary. */
final class PrintedGrid {
  private static final int LONG_SIDE = 570;
  final float[] x = new float[90], y = new float[90];
  final float dx, dy;
  final float lineContrast;

  static PrintedGrid fit(Bitmap image, Rect source) {
    if (source.width() < 70 || source.height() < 70) return null;
    float scale = (float) LONG_SIDE / Math.max(source.width(), source.height());
    int w = Math.round(source.width() * scale), h = Math.round(source.height() * scale);
    if (Math.min(w, h) < 140) return null;
    Bitmap sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    int[] g = new int[w * h];
    try {
      new Canvas(sample)
          .drawBitmap(image, source, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
      sample.getPixels(g, 0, w, 0, 0, w, h);
    } finally {
      sample.recycle();
    }
    for (int i = 0; i < g.length; i++) {
      int p = g[i];
      g[i] = (77 * (p >> 16 & 255) + 150 * (p >> 8 & 255) + 29 * (p & 255) + 128) >> 8;
    }
    int d = Math.max(2, Math.round(Math.min(w, h) * .008f));
    // Contrast is a half-integer in [0, 255]. Store twice its value exactly,
    // with the second axis transposed for contiguous projections.
    short[][] vx = new short[h][w], hy = new short[w][h];
    for (int j = 0; j < h; j++)
      for (int i = 0; i < w; i++) {
        int k = j * w + i;
        if (i >= d && i + d < w) vx[j][i] = (short) Math.max(0, g[k - d] + g[k + d] - 2 * g[k]);
        if (j >= d && j + d < h)
          hy[i][j] = (short) Math.max(0, g[k - w * d] + g[k + w * d] - 2 * g[k]);
      }
    float[] xs = fitAxis(project(vx, 0, h - 1), false);
    float[] ys = fitAxis(project(hy, (int) xs[0], (int) xs[8]), true);
    xs = fitAxis(project(vx, (int) ys[0], (int) ys[9]), false);
    ys = fitAxis(project(hy, (int) xs[0], (int) xs[8]), true);
    float[][] aligned = alignPalaces(g, w, h, xs, ys);
    xs = aligned[0];
    ys = aligned[1];
    PrintedGrid grid = new PrintedGrid(source, w, h, vx, hy, xs, ys);
    return grid.lineContrast >= 14 && grid.dx >= 6 && grid.dy >= 6 ? grid : null;
  }

  private PrintedGrid(Rect src, int w, int h, short[][] vx, short[][] hy, float[] xs, float[] ys) {
    float[][] vert = refine(vx, xs, ys), horiz = refine(hy, ys, xs);
    float xm = (xs[0] + xs[8]) * .5f, ym = (ys[0] + ys[9]) * .5f;
    dx = step(xs) * src.width() / w;
    dy = step(ys) * src.height() / h;
    float[] v = new float[9], u = new float[10];
    for (int i = 0; i < 90; i++) {
      float[] a = vert[i % 9], b = horiz[i / 9];
      float px = (a[1] + a[2] * (b[1] - ym - b[2] * xm)) / (1 - a[2] * b[2]);
      float py = b[1] + b[2] * (px - xm);
      x[i] = src.left + px * src.width() / w;
      y[i] = src.top + py * src.height() / h;
      v[i % 9] = a[0];
      u[i / 9] = b[0];
    }
    lineContrast = Math.min(median(v), median(u));
  }

  // On flat electronic boards a heavy outer frame can pull an edge file or rank
  // away from its intersections. Estimate regular lines from the interior of each half.
  PrintedGrid regularDiagram() {
    PrintedGrid result = new PrintedGrid(dx, dy, lineContrast);
    float[] samples = new float[7];
    for (int row = 0; row < 10; row++) {
      for (int col = 1; col <= 7; col++) samples[col - 1] = x[row * 9 + col] - dx * col;
      float start = median(samples);
      for (int col = 0; col < 9; col++) result.x[row * 9 + col] = start + col * dx;
    }
    samples = new float[4];
    for (int col = 0; col < 9; col++)
      for (int half = 0; half < 2; half++) {
        int first = half == 0 ? 1 : 5;
        for (int j = 0; j < 4; j++) samples[j] = y[(first + j) * 9 + col] - (first + j) * dy;
        float start = median(samples);
        for (int row = half * 5; row < half * 5 + 5; row++)
          result.y[row * 9 + col] = start + row * dy;
      }
    return result;
  }

  private PrintedGrid(float dx, float dy, float contrast) {
    this.dx = dx;
    this.dy = dy;
    this.lineContrast = contrast;
  }

  /** Maps a detector crop's fitted intersections back to the source bitmap. */
  static PrintedGrid fromBox(Detector.Box box, int left, int top, float sx, float sy) {
    PrintedGrid grid = new PrintedGrid(box.w / (8 * sx), box.h / (9 * sy), 0);
    float x0 = left + (box.cx - box.w / 2) / sx;
    float y0 = top + (box.cy - box.h / 2) / sy;
    for (int cell = 0; cell < 90; cell++) {
      grid.x[cell] = x0 + cell % 9 * grid.dx;
      grid.y[cell] = y0 + cell / 9 * grid.dy;
    }
    return grid;
  }

  /** A page frame above or below a woodcut can be mistaken for its outermost rank. */
  PrintedGrid alignBookRiver(Bitmap src) {
    if (y[49] - y[40] < 1.82f * dy) return this;
    float top = bookPalace(src, 0), bottom = bookPalace(src, 7);
    // Shift only the unsupported half. The other half must already contain an inked palace.
    boolean upper = top < bottom;
    if (Math.max(top, bottom) < 14) return this;
    // At the full page's sampling resolution thin diagonals may be only one pixel wide.
    // Repeat the ruling fit at board scale, then verify the two palace crosses independently.
    int left = src.getWidth(), right = 0, firstRank = src.getHeight(), lastRank = 0;
    for (int i = 0; i < 90; i++) {
      left = Math.min(left, Math.round(x[i] - .7f * dx));
      right = Math.max(right, Math.round(x[i] + .7f * dx));
      firstRank = Math.min(firstRank, Math.round(y[i] - .7f * dy));
      lastRank = Math.max(lastRank, Math.round(y[i] + .7f * dy));
    }
    Rect board = new Rect(Math.max(0, left), Math.max(0, firstRank),
        Math.min(src.getWidth(), right), Math.min(src.getHeight(), lastRank));
    PrintedGrid refit = fit(src, board);
    if (refit != null && refit.y[49] - refit.y[40] < 1.75f * refit.dy
        && refit.bookPalace(src, upper ? 7 : 0) >= 12
        && refit.bookPalace(src, upper ? 0 : 7) >= Math.max(10, 1.7f * Math.min(top, bottom)))
      return refit;
    PrintedGrid shifted = new PrintedGrid(dx, dy, lineContrast);
    int first = upper ? 0 : 5, delta = upper ? 1 : -1;
    for (int sq = 0; sq < 90; sq++) {
      int row = sq / 9, file = sq % 9;
      int source = row < first || row > first + 4 ? row : row + delta;
      if (row == (upper ? 4 : 5)) {
        int far = (upper ? 0 : 9) * 9 + file;
        shifted.x[sq] = x[sq] + (x[sq] - x[far]) / 4;
        shifted.y[sq] = y[sq] + (y[sq] - y[far]) / 4;
      } else {
        shifted.x[sq] = x[source * 9 + file];
        shifted.y[sq] = y[source * 9 + file];
      }
    }
    float improved = shifted.bookPalace(src, upper ? 0 : 7);
    if (improved < Math.max(13, 2 * Math.min(top, bottom) + 4)) return this;
    return shifted;
  }

  private float bookPalace(Bitmap src, int rank) {
    float weakest = Float.MAX_VALUE;
    for (int file : new int[] {3, 5}) {
      int a = rank * 9 + file, b = (rank + 2) * 9 + 8 - file;
      float strongest = 0;
      for (int offset = -3; offset <= 3; offset++) {
        float contrast = 0;
        for (int j = 0; j < 20; j++) {
          float t = (j < 10 ? .14f : .61f) + (j % 10) * .25f / 9;
          float cx = x[a] + (x[b] - x[a]) * t + offset * .045f * dx;
          int cy = Math.round(y[a] + (y[b] - y[a]) * t);
          int left = Math.round(cx - .105f * dx), right = Math.round(cx + .105f * dx);
          if (cy < 0 || cy >= src.getHeight() || left < 0 || right >= src.getWidth()) continue;
          int sides = (src.getPixel(left, cy) >> 8 & 255) + (src.getPixel(right, cy) >> 8 & 255);
          contrast += Math.max(0, sides * .5f - (src.getPixel(Math.round(cx), cy) >> 8 & 255));
        }
        strongest = Math.max(strongest, contrast / 20);
      }
      weakest = Math.min(weakest, strongest);
    }
    return weakest;
  }

  private static float median(float[] a) {
    Arrays.sort(a);
    return (a[(a.length - 1) / 2] + a[a.length / 2]) * .5f;
  }

  // An outer book frame can be one file away from the grid. Both palace crosses identify the
  // board's central file even when the outside ruling is faded or missing.
  private static float[][] alignPalaces(int[] gray, int w, int h, float[] x, float[] y) {
    float dx = step(x), initial = palaceScore(gray, w, h, x, y, dx);
    float best = initial + Math.max(3.5f, .23f * initial);
    float[][] selected = {x, y};
    for (int k = -1; k <= 1; k++)
      for (int l = -1; l <= 1; l++) {
        if (k == 0 && l == 0) continue;
        float[] a = shiftAxis(x, k), b = shiftAxis(y, l);
        if (a[0] < 0 || a[8] > w - 1 || b[0] < 0 || b[9] > h - 1) continue;
        float val = palaceScore(gray, w, h, a, b, dx);
        if (val > best) {
          best = val;
          selected = new float[][] {a, b};
        }
      }
    return selected;
  }

  private static float[] shiftAxis(float[] axis, int shift) {
    if (shift == 0) return axis;
    float[] out = new float[axis.length];
    float step = step(axis);
    for (int j = 0; j < out.length; j++) {
      int m = Math.max(0, Math.min(j + shift, out.length - 1));
      out[j] = axis[m] + (j + shift - m) * step;
    }
    return out;
  }

  private static float palaceScore(int[] img, int w, int h, float[] x, float[] y, float dx) {
    float total = 0, least = Float.MAX_VALUE;
    for (int top : new int[] {0, 7})
      for (int l : new int[] {3, 5}) {
        float strongest = 0;
        for (float offset : new float[] {-.05f, 0, .05f}) {
          float v = 0;
          for (int j = 0; j < 16; j++) {
            float t = (j < 8 ? .17f : .64f) + (j % 8) * .2f / 7;
            int row =
                Math.max(0, Math.min(h - 1, Math.round(y[top] + (y[top + 2] - y[top]) * t))) * w;
            float col = x[l] + (x[8 - l] - x[l]) * t + offset * dx;
            int a = Math.max(0, Math.min(w - 1, Math.round(col - .1f * dx))),
                b = Math.max(0, Math.min(w - 1, Math.round(col + .1f * dx)));
            int m = Math.max(0, Math.min(w - 1, Math.round(col)));
            v += Math.max(0, (img[row + a] + img[row + b]) * .5f - img[row + m]);
          }
          strongest = Math.max(strongest, v / 16);
        }
        total += strongest;
        least = Math.min(least, strongest);
      }
    return (total - least) / 3;
  }

  private static float step(float[] a) {
    float[] gaps = new float[a.length - 1];
    for (int j = 0; j < gaps.length; j++) gaps[j] = a[j + 1] - a[j];
    return median(gaps);
  }

  private static float[] project(short[][] rows, int first, int last) {
    float[] values = new float[rows[0].length];
    for (int r = first; r <= last; r++)
      for (int k = 0; k < values.length; k++) values[k] += rows[r][k];
    for (int k = 0; k < values.length; k++) values[k] /= 2 * (last - first + 1);
    return values;
  }

  private static float[] smooth(float[] a, int tol, float weight) {
    float[] result = new float[a.length];
    for (int i = 0; i < a.length; i++) {
      float peak = 0;
      for (int j = Math.max(0, i - tol); j <= Math.min(a.length - 1, i + tol); j++)
        peak = Math.max(peak, a[j]);
      result[i] = (float) Math.sqrt(weight * peak + (1 - weight) * a[i]);
    }
    return result;
  }

  private static final float[] RIVERS = {.82f, 1, 1.2f, 1.4f, 1.65f, 1.9f};

  private static float[] fitAxis(float[] a, boolean ranks) {
    int n = a.length, count = ranks ? 10 : 9, segments = ranks ? 5 : 9;
    float best = -1, bestStep = 0;
    int start = 0, delta = 0, lastTol = -1;
    float[] sm = null, half = new float[n];
    float min = ranks ? Math.max(6, (int) (n * .34 / 9)) : Math.max(7, (int) ((n - 1) * .36 / 8));
    double max = ranks ? n / 8.4 : (n - 1) / 8.0;
    for (float step = min; step <= max; step += .5f) {
      int tol = Math.max(1, Math.round(step * (ranks ? .10f : .09f)));
      if (lastTol != tol) {
        sm = smooth(a, tol, ranks ? .72f : .7f);
        lastTol = tol;
      }
      int length = n - (int) Math.rint((segments - 1) * step);
      Arrays.fill(half, 0, length, 0);
      for (int j = 0; j < segments; j++) {
        int offset = (int) Math.rint(j * step);
        for (int t = 0; t < length; t++) half[t] += sm[t + offset];
      }
      if (!ranks) {
        for (int t = 0; t < length; t++)
          if (half[t] > best) {
            best = half[t];
            start = t;
            bestStep = step;
          }
      } else
        for (float river : RIVERS) {
          int gap = (int) Math.rint((4 + river) * step);
          float penalty = 1 - .008f * Math.abs(river - 1);
          for (int t = 0; t < length - gap; t++) {
            float s = (half[t] + half[t + gap]) * penalty;
            if (s > best) {
              best = s;
              start = t;
              delta = gap;
              bestStep = step;
            }
          }
        }
    }
    float[] lines = new float[count];
    int tol = Math.max(2, Math.round(bestStep * (ranks ? .18f : .2f)));
    for (int j = 0; j < count; j++) {
      float pos = start + (ranks && j >= 5 ? delta + (j - 5) * bestStep : j * bestStep), peak = -1;
      for (int k = Math.max(0, Math.round(pos) - tol);
          k <= Math.min(n - 1, Math.round(pos) + tol);
          k++) {
        float dist = (k - pos) / tol, score = a[k] * (1 - .2f * dist * dist);
        if (score > peak) {
          peak = score;
          lines[j] = k;
        }
      }
    }
    return lines;
  }

  private static float[][] refine(short[][] map, float[] axis, float[] cross) {
    float step = step(axis), extent = cross[cross.length - 1] - cross[0];
    short[][] rows = new short[128][];
    float[] rel = new float[128];
    for (int t = 0; t < 128; t++) {
      float q = .025f + .95f * t / 127;
      rows[t] = map[Math.round(cross[0] + extent * q)];
      rel[t] = q - .5f;
    }
    float[][] result = new float[axis.length][3];
    for (int k = 0; k < axis.length; k++) {
      float[] out = result[k];
      out[0] = -1;
      for (int a = -3; a <= 3; a++)
        for (int b = -7; b <= 7; b++) {
          float delta = .03f * step * a,
              slope = .34f * step * b / 7,
              centre = axis[k] + delta,
              score = 0;
          for (int t = 0; t < 128; t++) {
            int column =
                Math.min(map[0].length - 1, Math.max(0, Math.round(centre + slope * rel[t])));
            score += rows[t][column];
          }
          score = score / (2 * rows.length) * (1 - .13f * (Math.abs(delta) + Math.abs(slope)) / step);
          if (score > out[0]) {
            out[0] = score;
            out[1] = centre;
            out[2] = slope / Math.max(1, extent);
          }
        }
    }
    return result;
  }
}
