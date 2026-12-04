package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** Recovers a photographed board from its printed lines and the raised rims of real discs. */
final class PhysicalDiagram {
  private static final int RAYS = 32;
  private static final double[] COS = new double[RAYS], SIN = new double[RAYS];

  static {
    for (int k = 0; k < RAYS; k++) {
      double angle = 2 * Math.PI * k / RAYS;
      COS[k] = Math.cos(angle);
      SIN[k] = Math.sin(angle);
    }
  }

  private final int width, height;
  private final int[] light, pixels;
  private final float cx, cy, bw, bh, sx, sy;
  private final int left, top;

  static Detector.Box[] locate(Bitmap image, Detector.Box board, List<Detector.Box> existing) {
    if (board == null || board.score < .88f || Math.min(board.w, board.h) < 95) return null;
    return new PhysicalDiagram(image, board).pieces(existing);
  }

  /** Flags intersections covered by large bands of white subtitles with a saturated red outline. */
  static BitSet covered(Bitmap image, Detector.Box board, Detector.Box[] discs) {
    PhysicalDiagram scan = new PhysicalDiagram(image, board);
    BitSet covered = scan.captionCells(scan.lines(true), scan.lines(false));
    for (int i = 0; i < 90; i++) if (discs[i] != null) covered.clear(i);
    return covered;
  }

  private PhysicalDiagram(Bitmap image, Detector.Box board) {
    float scale = Math.min(650f / board.w, 700f / board.h);
    left = Math.max(0, (int) Math.floor(board.cx - .65f * board.w));
    top = Math.max(0, (int) Math.floor(board.cy - .64f * board.h));
    int right = Math.min(image.getWidth(), (int) Math.ceil(board.cx + .65f * board.w));
    int bottom = Math.min(image.getHeight(), (int) Math.ceil(board.cy + .64f * board.h));
    width = Math.max(1, Math.round((right - left) * scale));
    height = Math.max(1, Math.round((bottom - top) * scale));
    sx = (float) width / (right - left);
    sy = (float) height / (bottom - top);
    cx = (board.cx - left) * sx;
    cy = (board.cy - top) * sy;
    bw = board.w * sx;
    bh = board.h * sy;
    light = new int[width * height];
    pixels = new int[light.length];
    Bitmap sample = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    try {
      new Canvas(sample)
          .drawBitmap(
              image,
              new Rect(left, top, right, bottom),
              new Rect(0, 0, width, height),
              new Paint(Paint.FILTER_BITMAP_FLAG));
      sample.getPixels(pixels, 0, width, 0, 0, width, height);
    } finally {
      sample.recycle();
    }
    for (int j = 0; j < light.length; j++) {
      int p = pixels[j];
      light[j] = (77 * (p >>> 16 & 255) + 150 * (p >>> 8 & 255) + 29 * (p & 255)) >> 8;
    }
  }

  private int value(double x, double y) {
    int a = Math.max(0, Math.min(width - 1, (int) (x + .5))),
        b = Math.max(0, Math.min(height - 1, (int) (y + .5)));
    return light[b * width + a];
  }

  /** A line is measured by its intercept at the middle of the board and its slope. */
  private double[][] lines(boolean vertical) {
    int n = vertical ? 9 : 10;
    double extent = vertical ? bw : bh, span = vertical ? bh : bw, step = extent / (n - 1);
    double start = (vertical ? cx : cy) - extent / 2, middle = vertical ? cy : cx;
    double[] intercept = new double[n], tilt = new double[n], quality = new double[n];
    int off = Math.max(2, (int) Math.round(step * .043));
    for (int j = 0; j < n; j++) {
      for (int a = -12; a <= 12; a++)
        for (int b = -20; b <= 20; b++) {
          double shift = a * .04, slope = b * .07, total = 0;
          int count = 0;
          for (int k = 0; k < 64; k++) {
            double t = (k + .5) / 64 - .5;
            if (vertical && Math.abs(t) < .075) continue;
            double p = start + (j + shift + t * slope) * step, q = middle + t * span;
            int x = (int) Math.round(vertical ? p : q), y = (int) Math.round(vertical ? q : p);
            int vx = vertical ? off : 0, vy = vertical ? 0 : off;
            if (x - vx < 0 || x + vx >= width || y - vy < 0 || y + vy >= height) continue;
            int loc = y * width + x, d = vy * width + vx;
            int edge = Math.min(light[loc - d], light[loc + d]) - light[loc];
            total += Math.max(0, Math.min(36, edge));
            count++;
          }
          double score = count < 40 ? 0 : total / count - .8 * Math.abs(shift);
          if (score > quality[j]) {
            quality[j] = score;
            intercept[j] = shift;
            tilt[j] = slope;
          }
        }
    }
    double[] correct = trend(intercept, quality), slopes = trend(tilt, quality);
    int confirmed = 0;
    double[][] result = new double[n][2];
    for (int j = 0; j < n; j++) {
      boolean good =
          quality[j] >= 7
              && Math.abs(correct[j] - intercept[j]) < .43
              && Math.abs(slopes[j] - tilt[j]) < .30;
      if (good) confirmed++;
      result[j][0] = start + (j + (good ? intercept[j] : correct[j])) * step;
      result[j][1] = (good ? tilt[j] : slopes[j]) * step / span;
    }
    return confirmed >= 5 ? result : null;
  }

  private static double[] trend(double[] values, double[] weights) {
    int n = values.length;
    double intercept = 0, slope = 0, best = -1;
    for (int i = 0; i < n; i++)
      for (int j = i + 1; j < n; j++) {
        double dv = (values[j] - values[i]) / (j - i), start = values[i] - dv * i;
        if (Math.abs(dv) * (n - 1) > 1.5) continue;
        double score = 0;
        for (int k = 0; k < n; k++)
          score +=
              Math.max(0, 1 - Math.abs(start + dv * k - values[k]) / .19)
                  * Math.min(weights[k], 25);
        if (score > best) {
          best = score;
          intercept = start;
          slope = dv;
        }
      }
    int count = 0;
    double sum = 0, xx = 0, y = 0, xy = 0;
    for (int k = 0; k < n; k++)
      if (Math.abs(intercept + slope * k - values[k]) < .15 && weights[k] > 0) {
        count++;
        sum += k;
        xx += k * k;
        y += values[k];
        xy += k * values[k];
      }
    double determinant = count * xx - sum * sum;
    if (determinant > 0) {
      slope = (count * xy - sum * y) / determinant;
      intercept = (y - sum * slope) / count;
    }
    double[] fit = new double[n];
    for (int k = 0; k < n; k++) fit[k] = intercept + slope * k;
    return fit;
  }

  private Detector.Box[] pieces(List<Detector.Box> hints) {
    double[][] vertical = lines(true), horizontal = lines(false);
    if (vertical == null || horizontal == null) return null;
    Detector.Box[] result = new Detector.Box[90];
    int count = 0, supported = 0;
    for (int i = 0; i < 90; i++) {
      double[] v = vertical[i % 9], h = horizontal[i / 9];
      double x = (v[0] + v[1] * (h[0] - cy - h[1] * cx)) / (1 - v[1] * h[1]),
          y = h[0] + h[1] * (x - cx);
      Detector.Box hint = null;
      for (Detector.Box q : hints) {
        if (q.piece == '0'
            || q.w * sx < bw / 8 * .48
            || q.w * sx > bw / 8 * 1.38
            || q.h * sy < bh / 9 * .48
            || q.h * sy > bh / 9 * 1.38) continue;
        if (Math.abs((q.cx - left) * sx - x) > bw / 8 * .46
            || Math.abs((q.cy - top) * sy - y) > bh / 9 * .48) continue;
        if (hint == null || q.score > hint.score) hint = q;
      }
      result[i] = disc(x, y, hint);
      if (result[i] != null) {
        Detector.Box candidate = result[i];
        // A single oversized detector box can overlap two intersections under an annotation.
        if (hint != null
            && (Math.abs(candidate.cx - hint.cx) > .30 * bw / (8 * sx)
                || Math.abs(candidate.cy - hint.cy) > .30 * bh / (9 * sy))) {
          result[i] =
              new Detector.Box(
                  '?', candidate.cx, candidate.cy, candidate.w, candidate.h, candidate.score);
          hint = null;
        }
        count++;
        if (hint != null) supported++;
      }
    }
    if (supported < 2) return null;
    BitSet caption = captionCells(vertical, horizontal);
    int[] tints = new int[90];
    for (int i = 0; i < 90; i++) if (result[i] != null) tints[i] = faceTint(result[i]);
    for (int i = 0; i < 90; i++)
      if (result[i] != null && result[i].piece == '?') {
        boolean sameSkin = false;
        for (int j = 0; j < 90; j++)
          if (result[j] != null && result[j].piece != '?' && Math.abs(tints[i] - tints[j]) <= 17) {
            sameSkin = true;
            break;
          }
        if (!sameSkin || caption.get(i) || !hasPrintedInk(result[i])) {
          result[i] = null;
          count--;
        }
      }
    return count <= 32 ? result : null;
  }

  // Tint of the face is much more stable across a photograph than its absolute brightness.
  private int faceTint(Detector.Box q) {
    int[] tints = new int[RAYS];
    for (int k = 0; k < RAYS; k++) {
      int x =
          Math.max(
              0, Math.min(width - 1, Math.round((float) (q.cx - left + COS[k] * q.w * .31) * sx)));
      int y =
          Math.max(
              0, Math.min(height - 1, Math.round((float) (q.cy - top + SIN[k] * q.h * .31) * sy)));
      int p = pixels[y * width + x];
      tints[k] = (p >>> 16 & 255) - (p & 255);
    }
    Arrays.sort(tints);
    return (tints[15] + tints[16]) / 2;
  }

  private boolean hasPrintedInk(Detector.Box q) {
    double x = (q.cx - left) * sx, y = (q.cy - top) * sy, w = q.w * sx, h = q.h * sy;
    int[] ring = new int[RAYS];
    for (int k = 0; k < RAYS; k++) ring[k] = value(x + w * .32 * COS[k], y + h * .32 * SIN[k]);
    Arrays.sort(ring);
    int face = ring[RAYS / 2], ink = 0;
    for (int j = -12; j <= 12; j++)
      for (int k = -12; k <= 12; k++) {
        if (j * j + k * k <= 12 * 12 && value(x + w * j * .027, y + h * k * .027) < face - 34)
          ink++;
      }
    return ink >= 77;
  }

  private BitSet captionCells(double[][] vertical, double[][] horizontal) {
    BitSet result = new BitSet(90);
    if (vertical == null || horizontal == null) return result;
    for (int row = 0; row < 10; row++) {
      BitSet band = new BitSet(9);
      double[] h = horizontal[row];
      for (int col = 0; col < 9; col++) {
        double[] v = vertical[col];
        double x = (v[0] + v[1] * (h[0] - cy - h[1] * cx)) / (1 - v[1] * h[1]),
            y = h[0] + h[1] * (x - cx);
        int red = 0, white = 0;
        for (int k = -6; k <= 6; k++)
          for (int j = -6; j <= 6; j++) {
            int ix = (int) Math.round(x + j * bw / 8 * .065),
                iy = (int) Math.round(y + k * bh / 9 * .065);
            if (ix < 0 || ix >= width || iy < 0 || iy >= height) continue;
            int p = pixels[iy * width + ix], r = p >>> 16 & 255, g = p >>> 8 & 255, b = p & 255;
            if (r > 125 && r - g > 50 && r - b > 45) red++;
            if (Math.min(r, Math.min(g, b)) > 221
                && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 22) white++;
          }
        if (red >= 10 && white >= 20) band.set(col);
      }
      if (band.cardinality() >= 3)
        for (int col = band.nextSetBit(0); col >= 0; col = band.nextSetBit(col + 1))
          result.set(row * 9 + col);
    }
    return result;
  }

  private Detector.Box disc(double atX, double atY, Detector.Box hint) {
    double dx = bw / 8, dy = bh / 9;
    int[] dif = new int[RAYS], face = new int[RAYS];
    double best = 0, bx = 0, by = 0, rx = 0, ry = 0;
    double[] gu = new double[RAYS], gv = new double[RAYS];
    for (int k = 0; k < RAYS; k++) {
      gu[k] = dx * COS[k];
      gv[k] = dy * SIN[k];
    }
    for (int a = 0; a < 10; a++)
      for (int b = 0; b < 10; b++) {
        double xc = atX + dx * (-.27 + a * .06), yc = atY + dy * (-.29 + b * .06);
        for (int r = 0; r <= 7; r++)
          for (int t = 0; t < 2; t++) {
            double radius = .34 + r * .025, aspect = t == 0 ? .96 : 1.07;
            double total = 0, min = 8;
            for (int group = 0; group < 4; group++) {
              double q = 0;
              for (int k = group * 8; k < group * 8 + 8; k++) {
                double x = xc + gu[k] * radius, y = yc + gv[k] * radius * aspect;
                double ux = .044 * gu[k], uy = .044 * gv[k] * aspect;
                q += Math.min(24, Math.abs(value(x - ux, y - uy) - value(x + ux, y + uy))) / 24.;
              }
              total += q;
              min = Math.min(q, min);
            }
            double score = total / RAYS * .55 + min / 8 * .45;
            if (score + .07 < Math.max(best, hint == null ? .84 : .70)) continue;
            for (int k = 0; k < RAYS; k++) {
              int inner =
                  value(xc + gu[k] * (radius - .105), yc + gv[k] * aspect * (radius - .105));
              face[k] = inner;
              dif[k] =
                  inner
                      - value(xc + gu[k] * (radius + .085), yc + gv[k] * aspect * (radius + .085));
            }
            Arrays.sort(dif);
            Arrays.sort(face);
            double contrast = (dif[15] + dif[16]) * .5, texture = face[23] - face[8];
            score += .002 * Math.max(-30, Math.min(35, contrast)) - .001 * Math.min(50, texture);
            if (hint == null && (contrast < 14 || texture > 25 || score < .85)) continue;
            if (score > best) {
              best = score;
              bx = xc;
              by = yc;
              rx = dx * radius;
              ry = dy * radius * aspect;
            }
          }
      }
    if (best < (hint == null ? .85 : .72)) return null;
    return new Detector.Box(
        hint == null ? '?' : hint.piece,
        (float) (bx / sx + left),
        (float) (by / sy + top),
        (float) (2 * rx / sx),
        (float) (2 * ry / sy),
        (float) best);
  }
}
