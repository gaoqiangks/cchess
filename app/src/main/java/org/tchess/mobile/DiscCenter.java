package org.tchess.mobile;

/** Fits a dark circular rim with brighter pixels on both sides, independently of the lettering. */
final class DiscCenter {
  private static final int N = 48, AREA = N * N, ANGLES = 36;
  // Integer offsets for the inner, centre and outer samples of each candidate ellipse.
  private static final int[][] RINGS = new int[30][ANGLES * 6];

  static {
    for (int i = 0; i < RINGS.length; i++) {
      double rx = 9.5 + .75 * (i / 3), ry = rx * (.88 + .12 * (i % 3));
      for (int a = 0; a < ANGLES; a++) {
        double phi = 2 * Math.PI * a / ANGLES;
        for (int j = 0; j < 3; j++) {
          int p = 6 * a + 2 * j;
          RINGS[i][p] = (int) Math.round((rx + 2 * (j - 1)) * Math.cos(phi));
          RINGS[i][p + 1] = (int) Math.round((ry + 2 * (j - 1)) * Math.sin(phi));
        }
      }
    }
  }

  private static int bound(int x) {
    return Math.max(0, Math.min(N - 1, x));
  }

  static boolean recenter(float[] tiles, int off, float[] target) {
    float[] green = new float[AREA];
    for (int y = 0; y < N; y++)
      for (int x = 0; x < N; x++) {
        int i = off + AREA + y * N + x;
        green[y * N + x] =
            (tiles[i] * 6
                    + tiles[off + AREA + bound(y - 1) * N + x]
                    + tiles[off + AREA + bound(y + 1) * N + x]
                    + tiles[off + AREA + y * N + bound(x - 1)]
                    + tiles[off + AREA + y * N + bound(x + 1)])
                * 25.5f;
      }
    float best = -1;
    int cx = 24, cy = 24, ring = 0;
    for (int pass = 0; pass < 2; pass++) {
      int mx = cx, my = cy, step = pass == 0 ? 2 : 1;
      int x0 = pass == 0 ? 16 : mx - 1,
          x1 = pass == 0 ? 31 : mx + 1,
          y0 = pass == 0 ? 16 : my - 1,
          y1 = pass == 0 ? 31 : my + 1;
      for (int y = y0; y <= y1; y += step)
        for (int x = x0; x <= x1; x += step)
          for (int r = 0; r < RINGS.length; r++) {
            int[] offsets = RINGS[r];
            float score = 0;
            for (int a = 0; a < offsets.length; a += 6) {
              float in = green[bound(y + offsets[a + 1]) * N + bound(x + offsets[a])];
              float mid = green[bound(y + offsets[a + 3]) * N + bound(x + offsets[a + 2])];
              float out = green[bound(y + offsets[a + 5]) * N + bound(x + offsets[a + 4])];
              score += Math.max(-10, Math.min(90, Math.min(in, out) - mid));
            }
            score = score / ANGLES - .16f * (float) Math.hypot(x - 23.5, y - 23.5);
            if (score > best) {
              best = score;
              cx = x;
              cy = y;
              ring = r;
            }
          }
    }
    if (best < 12) return false;
    float sx = (9.5f + .75f * (ring / 3)) / 12.2f, sy = sx * (.88f + .12f * (ring % 3));
    for (int y = 0; y < N; y++)
      for (int x = 0; x < N; x++) {
        float fx = Math.max(0, Math.min(N - 1, cx + (x - 23.5f) * sx)),
            fy = Math.max(0, Math.min(N - 1, cy + (y - 23.5f) * sy));
        int ix = (int) fx, iy = (int) fy, ix1 = bound(ix + 1), iy1 = bound(iy + 1);
        fx -= ix;
        fy -= iy;
        for (int c = 0; c < 3; c++) {
          int base = off + c * AREA;
          float top = tiles[base + iy * N + ix] * (1 - fx) + tiles[base + iy * N + ix1] * fx;
          float bottom = tiles[base + iy1 * N + ix] * (1 - fx) + tiles[base + iy1 * N + ix1] * fx;
          target[base + y * N + x] = top * (1 - fy) + bottom * fy;
        }
      }
    return true;
  }
}
