package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.Arrays;
import java.util.BitSet;

/**
 * A second view of long, thin coloured strokes. The original pixels remain available to the
 * detector.
 */
final class OverlayFilter {
  private static final float[] BUTTON_COS = new float[16], BUTTON_SIN = new float[16];
  static {
    for (int k = 0; k < BUTTON_COS.length; k++) {
      double angle = k * Math.PI / 8;
      BUTTON_COS[k] = (float) Math.cos(angle);
      BUTTON_SIN[k] = (float) Math.sin(angle);
    }
  }
  private static final double[][] DIRECTIONS = {
    {1, 0},
    {0, 1},
    {.707, .707},
    {.707, -.707},
    {.894, .447},
    {.894, -.447},
    {.447, .894},
    {.447, -.894}
  };

  // Black/gray overlays attenuate all channels. Relative red chroma retains the
  // printed strokes even when the light and shaded halves of the face disagree.
  static Bitmap redInkFace(Bitmap source, Detector.Box face) {
    float rx = face.w * .41f, ry = face.h * .41f;
    int left = (int) Math.floor(face.cx - rx), top = (int) Math.floor(face.cy - ry);
    int w = (int) Math.ceil(face.cx + rx) - left, h = (int) Math.ceil(face.cy + ry) - top;
    if (w < 8 || h < 8 || left < 0 || top < 0
        || left + w > source.getWidth() || top + h > source.getHeight()) return null;
    int[] pixels = new int[w * h];
    source.getPixels(pixels, 0, w, left, top, w, h);
    int strokes = 0, light = 0, total = 0;
    for (int y = 0; y < h; y++) {
      float dy = (top + y - face.cy) / ry;
      for (int x = 0; x < w; x++) {
        float dx = (left + x - face.cx) / rx;
        if (dx * dx + dy * dy > 1f) continue;
        int i = y * w + x, rgb = pixels[i];
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        int excess = r - Math.max(g, b);
        if (excess >= 18 && excess > r * .30f) strokes++;
        if (Math.min(r, Math.min(g, b)) >= 145 && Math.max(r, Math.max(g, b))
            - Math.min(r, Math.min(g, b)) <= 42) light++;
        total++;
        float ink = Math.min(1f, Math.max(0f, (excess - 4) * 1.4f / (r + 2)));
        pixels[i] = android.graphics.Color.rgb(Math.round(242 - 126 * ink),
            Math.round(241 - 233 * ink), Math.round(239 - 239 * ink));
      }
    }
    if (strokes < total * .06f || strokes > total * .50f || light < total * .12f) return null;
    Bitmap ink = source.copy(Bitmap.Config.ARGB_8888, true);
    ink.setPixels(pixels, 0, w, left, top, w, h);
    return ink;
  }

  static Bitmap withoutArrows(Bitmap source, float cell) {
    int w = source.getWidth(), h = source.getHeight(), n = w * h;
    int[] rgb = new int[n];
    source.getPixels(rgb, 0, w, 0, 0, w, h);
    byte[] hue = new byte[n];
    for (int i = 0; i < n; i++) hue[i] = colour(rgb[i]);
    byte[] marked = new byte[n];
    int found = 0;
    for (double[] dir : DIRECTIONS) {
      int sx = (int) Math.round(.20 * cell * dir[0]), sy = (int) Math.round(.20 * cell * dir[1]);
      int nx = (int) Math.round(-.14 * cell * dir[1]), ny = (int) Math.round(.14 * cell * dir[0]);
      int edgeX = Math.max(Math.abs(3 * sx), Math.abs(nx)) + 1,
          edgeY = Math.max(Math.abs(3 * sy), Math.abs(ny)) + 1;
      int along = sx + sy * w, across = nx + ny * w;
      for (int y = edgeY; y < h - edgeY; y += 2)
        for (int x = edgeX; x < w - edgeX; x += 2) {
          int p = y * w + x;
          byte c = hue[p];
          if (c == 0
              || !same(c, hue[p - 3 * along])
              || !same(c, hue[p + 3 * along])
              || !same(c, hue[p - along])
              || !same(c, hue[p + along])
              || !same(c, hue[p - 2 * along])
              || !same(c, hue[p + 2 * along])) continue;
          if (same(c, hue[p - across]) || same(c, hue[p + across])) continue;
          // Include both ends of this confirmed stroke. Only pixels of its colour are replaced.
          for (int k = -3; k <= 3; k++) {
            int q = p + k * along;
            if (marked[q] == 0) {
              marked[q] = c;
              found++;
            }
          }
        }
    }
    if (found < Math.max(12, cell * cell * .012)) return null;
    int reach = Math.max(2, Math.round(.12f * cell));
    byte[] mask = Arrays.copyOf(marked, n);
    for (int p = 0; p < n; p++)
      if (marked[p] != 0) {
        int px = p % w, py = p / w;
        for (int y = Math.max(0, py - reach); y <= Math.min(h - 1, py + reach); y++)
          for (int x = Math.max(0, px - reach); x <= Math.min(w - 1, px + reach); x++) {
            int q = y * w + x;
            if (same(marked[p], hue[q])) mask[q] = marked[p];
          }
      }
    int[] clean = rgb.clone();
    int limit = Math.max(4, Math.round(cell * .32f));
    for (int p = 0; p < n; p++)
      if (mask[p] != 0) {
        int px = p % w, py = p / w, total = 0, r = 0, g = 0, b = 0;
        for (int distance = 2; distance <= limit && total < 2; distance += 2) {
          for (int j = 0; j < 8; j++) {
            int dx = NEIGHBOURS[j][0], dy = NEIGHBOURS[j][1];
            int x = px + distance * dx, y = py + distance * dy;
            if (x < 0 || y < 0 || x >= w || y >= h) continue;
            int q = y * w + x;
            if (mask[q] != 0 || same(mask[p], hue[q])) continue;
            int v = rgb[q];
            r += (v >> 16) & 255;
            g += (v >> 8) & 255;
            b += v & 255;
            total++;
          }
        }
        if (total != 0) clean[p] = 0xff000000 | (r / total) << 16 | (g / total) << 8 | b / total;
      }
    return Bitmap.createBitmap(clean, w, h, Bitmap.Config.ARGB_8888);
  }

  private static final int[][] NEIGHBOURS = {
    {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}
  };

  // Twelve hue bins; muted wood, black grid lines and neutral piece faces are not stroke colours.
  private static byte colour(int rgb) {
    int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
    int hi = Math.max(r, Math.max(g, b)), lo = Math.min(r, Math.min(g, b)), delta = hi - lo;
    if (hi < 78 || delta < 58 || delta * 100 < hi * 44) return 0;
    float v =
        hi == r
            ? (g - b) / (float) delta
            : hi == g ? 2 + (b - r) / (float) delta : 4 + (r - g) / (float) delta;
    if (v < 0) v += 6;
    // A broad range of brown-to-gold is shared by many board surfaces.
    if (v > .30f && v < .86f && b < g && r > g) return 0;
    return (byte) (1 + Math.round(v * 2) % 12);
  }

  private static boolean same(byte a, byte b) {
    if (a == 0 || b == 0) return false;
    int d = Math.abs(a - b);
    return d <= 1 || d == 11;
  }

  record Pixels(int width, int height, int[] rgb) {
    Pixels(Bitmap bitmap) {
      this(bitmap.getWidth(), bitmap.getHeight(), new int[bitmap.getWidth() * bitmap.getHeight()]);
      bitmap.getPixels(rgb, 0, width, 0, 0, width, height);
    }

    int get(int x, int y) { return rgb[y * width + x]; }
  }

  // Stacked light buttons on a dark board can cover real men as well as empty intersections.
  static BitSet socialButtons(Pixels board, Detector.Box grid) {
    int w = board.width, h = board.height;
    int[] rgb = board.rgb;
    float sx = grid.w / 8, sy = grid.h / 9, left = grid.cx - grid.w / 2, top = grid.cy - grid.h / 2;
    BitSet all = new BitSet(90);
    int light = 0;
    for (int y = 0; y < 9; y++)
      for (int x = 0; x < 8; x++)
        if (white(rgb, w, h, left + (x + .5f) * sx, top + (y + .5f) * sy)) light++;
    if (light > 20) return all;
    for (int file : new int[] {0, 8}) {
      BitSet column = new BitSet(90);
      for (int rank = 0; rank < 10; rank++) {
        boolean found = false;
        for (int dx = -1; dx <= 1 && !found; dx++)
          for (int dy = -1; dy <= 1 && !found; dy++) {
            float cx = left + (file + .25f * dx) * sx, cy = top + (rank + .32f * dy) * sy;
            int inner = 0, ring = 0;
            for (int k = 0; k < BUTTON_COS.length; k++) {
              float x = sx * BUTTON_COS[k], y = sy * BUTTON_SIN[k];
              if (white(rgb, w, h, cx + .08f * x, cy + .08f * y)) inner++;
              if (white(rgb, w, h, cx + .17f * x, cy + .17f * y)) inner++;
              if (white(rgb, w, h, cx + .24f * x, cy + .24f * y)) inner++;
              if (white(rgb, w, h, cx + .45f * x, cy + .45f * y)) ring++;
            }
            found = inner >= 33 && ring <= 7 && inner - 3 * ring >= 13;
          }
        if (found) column.set(rank * 9 + file);
      }
      if (column.cardinality() >= 2 && column.length() - 1 - column.nextSetBit(0) >= 18)
        all.or(column);
    }
    return all;
  }

  // Video controls often have a small, isolated white count immediately under the icon.
  static boolean hasCountBelow(Pixels board, Detector.Box icon, Detector.Box grid) {
    float sx = grid.w / 8, sy = grid.h / 9;
    int left = Math.round(icon.cx - .34f * sx), right = Math.round(icon.cx + .34f * sx);
    int top = Math.round(icon.cy + .53f * sy), bottom = Math.round(icon.cy + 1.08f * sy);
    if (left < 0 || right >= board.width || top < 0 || bottom >= board.height)
      return false;
    int minX = right, maxX = left, minY = bottom, maxY = top, count = 0;
    for (int y = top; y <= bottom; y++)
      for (int x = left; x <= right; x++)
        if (white(board.get(x, y))) {
          minX = Math.min(minX, x);
          maxX = Math.max(maxX, x);
          minY = Math.min(minY, y);
          maxY = Math.max(maxY, y);
          count++;
        }
    return count >= Math.max(4, .003f * sx * sy)
        && minX > left
        && maxX < right
        && minY > top
        && maxY < bottom
        && maxX - minX + 1 >= .035f * sx
        && maxY - minY + 1 >= .10f * sy
        && maxY - minY + 1 <= .36f * sy;
  }

  // A comment bubble has three small, evenly spaced holes in an otherwise white centre.
  static boolean hasEllipsis(Pixels board, Detector.Box icon) {
    int left = Math.round(icon.cx - .40f * icon.w), right = Math.round(icon.cx + .40f * icon.w);
    int top = Math.round(icon.cy - .18f * icon.h), bottom = Math.round(icon.cy + .18f * icon.h);
    if (left < 0 || right >= board.width || top < 0 || bottom >= board.height) return false;
    Rect[] dots = new Rect[3];
    int count = 0;
    Rect current = null;
    for (int x = left; x <= right; x++) {
      int first = bottom + 1, last = top - 1;
      for (int y = top; y <= bottom; y++) {
        if (white(board.get(x, y))) continue;
        first = Math.min(first, y);
        last = y;
      }
      if (first > last) {
        current = null;
        continue;
      }
      if (x == left || x == right || first == top || last == bottom) return false;
      if (current == null) {
        if (count == dots.length) return false;
        current = dots[count++] = new Rect(x, first, x + 1, last + 1);
      } else {
        current.union(x, first, x + 1, last + 1);
      }
    }
    if (count != dots.length) return false;
    for (Rect dot : dots) {
      if (dot.width() < .04f * icon.w || dot.width() > .19f * icon.w
          || dot.height() < .65f * dot.width() || dot.height() > 1.5f * dot.width()
          || Math.abs(dot.width() - dots[1].width()) > .06f * icon.w
          || Math.abs(dot.exactCenterY() - dots[1].exactCenterY()) > .05f * icon.h) return false;
    }
    float firstGap = dots[1].exactCenterX() - dots[0].exactCenterX();
    float lastGap = dots[2].exactCenterX() - dots[1].exactCenterX();
    return Math.abs(firstGap - lastGap) <= .05f * icon.w
        && firstGap + lastGap >= .33f * icon.w && firstGap + lastGap <= .65f * icon.w;
  }

  // A white toolbar icon has a nearly solid centre, even when the board shows through
  // a few holes (for example the three dots in a speech bubble).
  static boolean solidWhiteFace(Pixels board, Detector.Box icon) {
    int light = 0, samples = 0;
    for (int y = -4; y <= 4; y++)
      for (int x = -4; x <= 4; x++) {
        if (x * x + y * y > 16) continue;
        samples++;
        if (white(board.rgb, board.width, board.height,
            icon.cx + x * .075f * icon.w, icon.cy + y * .075f * icon.h)) light++;
      }
    return light * 5 >= samples * 4;
  }

  private static boolean white(int[] rgb, int w, int h, float x, float y) {
    int px = Math.round(x), py = Math.round(y);
    if (px < 0 || px >= w || py < 0 || py >= h) return false;
    return white(rgb[py * w + px]);
  }

  static boolean white(int colour) {
    int r = colour >> 16 & 255,
        g = colour >> 8 & 255,
        b = colour & 255,
        lo = Math.min(r, Math.min(g, b));
    return lo > 190 && Math.max(r, Math.max(g, b)) - lo < 52;
  }

  private OverlayFilter() {}
}
