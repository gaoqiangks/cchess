package org.tchess.mobile;

import android.graphics.*;
import java.util.*;

/** Finds large planar quadrilaterals in a photograph. Recognition verifies each proposed plane. */
final class PhotoPlanes {
  private PhotoPlanes() {}

  static boolean textured(Bitmap image) {
    // Flat game graphics often contain missing kings on purpose (tactics and movement lessons).
    // A photograph has many distinct colours even in apparently uniform areas.
    BitSet colours = new BitSet(32768);
    int w = image.getWidth(), h = image.getHeight(), flat = 0;
    if (w < 120 || h < 120) return false;
    int[] rows = new int[w * 2];
    for (int y = 0; y < 48; y++) {
      image.getPixels(rows, 0, w, 0, y * (h - 3) / 47, w, 2);
      for (int x = 0; x < 48; x++) {
        int ix = x * (w - 3) / 47, p = rows[ix];
        int q = rows[ix + 1], r = rows[w + ix];
        colours.set(((p >> 19 & 31) << 10) | ((p >> 11 & 31) << 5) | (p >> 3 & 31));
        int delta = 0;
        for (int shift = 0; shift <= 16; shift += 8)
          delta =
              Math.max(
                  delta,
                  Math.max(
                      Math.abs((p >> shift & 255) - (q >> shift & 255)),
                      Math.abs((p >> shift & 255) - (r >> shift & 255))));
        if (delta <= 2) flat++;
      }
    }
    return colours.cardinality() >= 180 && flat < 48 * 48 * .91;
  }

  static List<float[]> find(Bitmap image) {
    int W = image.getWidth(), H = image.getHeight();
    float scale = 520f / Math.max(W, H);
    int w = Math.max(1, Math.round(W * scale)), h = Math.max(1, Math.round(H * scale));
    if (Math.min(w, h) < 145) return Collections.emptyList();
    Bitmap small = Bitmap.createScaledBitmap(image, w, h, true);
    int[] pixels = new int[w * h];
    try {
      small.getPixels(pixels, 0, w, 0, 0, w, h);
    } finally {
      if (small != image) small.recycle();
    }
    int[] g = new int[pixels.length];
    for (int i = 0; i < g.length; i++) {
      int p = pixels[i];
      g[i] = (77 * (p >> 16 & 255) + 150 * (p >> 8 & 255) + 29 * (p & 255)) >> 8;
    }
    int[] grad = new int[g.length], dir = new int[g.length];
    for (int y = 2; y < h - 2; y++)
      for (int x = 2; x < w - 2; x++) {
        int i = y * w + x;
        int vx =
            g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1];
        int vy =
            g[i + w - 1] + 2 * g[i + w] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - w] - g[i - w + 1];
        grad[i] = Math.abs(vx) + Math.abs(vy);
        dir[i] =
            Math.abs(vx) > 2 * Math.abs(vy)
                ? 1
                : Math.abs(vy) > 2 * Math.abs(vx) ? w : vx * vy > 0 ? w + 1 : w - 1;
      }
    List<float[]> result = new ArrayList<>();
    for (int threshold : new int[] {90, 160}) {
      boolean[] edges = new boolean[g.length];
      for (int i = w + 1; i < g.length - w - 1; i++) {
        int d = dir[i];
        if (grad[i] >= threshold && grad[i] >= grad[i - d] && grad[i] > grad[i + d]) {
          for (int row = -1; row <= 1; row++)
            for (int col = -1; col <= 1; col++) edges[i + row * w + col] = true;
        }
      }
      int[] queue = new int[g.length];
      List<float[]> found = new ArrayList<>();
      for (int i = 0; i < edges.length; i++) {
        if (!edges[i]) continue;
        int n = 1;
        queue[0] = i;
        edges[i] = false;
        for (int b = 0; b < n; b++) {
          int p = queue[b], x = p % w, y = p / w;
          for (int row = Math.max(0, y - 1); row <= Math.min(h - 1, y + 1); row++)
            for (int col = Math.max(0, x - 1); col <= Math.min(w - 1, x + 1); col++) {
              int j = row * w + col;
              if (edges[j]) {
                edges[j] = false;
                queue[n++] = j;
              }
            }
        }
        if (n < Math.min(w, h) * 2) continue;
        // Extremal points approximate the convex hull without sorting every edge pixel.
        int[] extremes = new int[40];
        int count = 0;
        for (int j = 0; j < 40; j++) {
          double angle = j * Math.PI / 20, cs = Math.cos(angle), sn = Math.sin(angle), best = -1e10;
          int hit = 0;
          for (int p = 0; p < n; p += Math.max(1, n / 4600)) {
            int v = queue[p];
            double d = (v % w) * cs + (v / w) * sn;
            if (d > best) {
              best = d;
              hit = v;
            }
          }
          if (count == 0 || extremes[count - 1] != hit) extremes[count++] = hit;
        }
        if (count > 1 && extremes[count - 1] == extremes[0]) count--;
        if (count < 4) continue;
        double hull = area(extremes, count, w);
        if (hull < w * h * .055) continue;
        while (count > 4) {
          double loss = Double.MAX_VALUE;
          int cut = 0;
          for (int k = 0; k < count; k++) {
            int a = extremes[(k + count - 1) % count],
                b = extremes[k],
                c = extremes[(k + 1) % count];
            double v =
                Math.abs((b % w - a % w) * (c / w - a / w) - (b / w - a / w) * (c % w - a % w));
            if (v < loss) {
              loss = v;
              cut = k;
            }
          }
          System.arraycopy(extremes, cut + 1, extremes, cut, count - cut - 1);
          count--;
        }
        double area = area(extremes, 4, w);
        if (area < hull * .86 || area > w * h * .98) continue;
        int first = 0;
        for (int k = 1; k < 4; k++)
          if (extremes[k] % w + extremes[k] / w < extremes[first] % w + extremes[first] / w)
            first = k;
        float[] q = new float[9];
        q[8] = (float) area;
        for (int k = 0; k < 4; k++) {
          int p = extremes[(first + k) % 4];
          q[2 * k] = (p % w) * (float) W / w;
          q[2 * k + 1] = (p / w) * (float) H / h;
        }
        found.add(q);
      }
      found.sort((a, b) -> Float.compare(b[8], a[8]));
      for (float[] q : found) {
        boolean same = false;
        for (float[] v : result) {
          float d = 0;
          for (int j = 0; j < 8; j++) d += Math.abs(v[j] - q[j]);
          if (d < Math.min(W, H) * .38f) same = true;
        }
        if (!same) result.add(q);
        if (result.size() == 4) return result;
      }
    }
    return result;
  }

  private static double area(int[] p, int n, int w) {
    double a = 0;
    for (int i = 0; i < n; i++) {
      int v = p[i], u = p[(i + 1) % n];
      a += (v % w) * (u / w) - (v / w) * (u % w);
    }
    return Math.abs(a) * .5;
  }

  static Bitmap flatten(Bitmap image, float[] quad) {
    float[] dest = {32, 32, 575, 32, 575, 642, 32, 642};
    Matrix m = new Matrix();
    if (!m.setPolyToPoly(quad, 0, dest, 0, 4)) return null;
    Bitmap out = Bitmap.createBitmap(608, 674, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(out);
    canvas.drawColor(0xff888888);
    canvas.drawBitmap(image, m, new Paint(Paint.FILTER_BITMAP_FLAG));
    return out;
  }
}
