package org.tchess.mobile;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** Reads red ink still visible through a translucent video control using this board's own glyphs. */
final class OverlayGlyphs {
  private static final int SIDE = 21, TILE = 7, AREA = SIDE * SIDE;
  private static final String RED = "KABRNCP";

  private OverlayGlyphs() {}

  static int recover(OverlayFilter.Pixels image, Detector.Box grid, Detector.Box[] pieces, char[][] cells,
      BitSet controls, BitSet review) {
    if (controls.isEmpty()) return 0;
    float dx = grid.w / 8, dy = grid.h / 9;
    List<Glyph> references = new ArrayList<>();
    int[] counts = new int[RED.length()];
    for (int i = 0; i < pieces.length; i++) {
      Detector.Box box = pieces[i];
      char p = cells[i / 9][i % 9];
      if (box == null || p == ' ' || !Character.isUpperCase(p)) continue;
      int type = RED.indexOf(p);
      if (type < 0) continue;
      counts[type]++;
      if (box.score < .8f || controls.get(i)) continue;
      Glyph glyph = sample(image, box.cx, box.cy, dx, dy, type);
      if (glyph != null && glyph.blocks >= 6) references.add(glyph);
    }
    if (references.size() < 3) return 0;
    int recovered = 0;
    for (int i = controls.nextSetBit(0); i >= 0; i = controls.nextSetBit(i + 1)) {
      if (cells[i / 9][i % 9] != ' ') continue;
      float cx = grid.cx + (i % 9 - 4) * dx, cy = grid.cy + (i / 9 - 4.5f) * dy;
      float[] best = new float[RED.length()], confirmed = new float[RED.length()];
      for (int y = -3; y <= 3; y++)
        for (int x = -3; x <= 3; x++) {
          Glyph glyph = sample(image, cx + x * dx * .03f, cy + y * dy * .03f, dx, dy, -1);
          if (glyph == null || glyph.blocks < 6) continue;
          float[] first = new float[RED.length()], second = new float[RED.length()];
          for (Glyph reference : references) {
            int type = reference.type;
            float score = glyph.match(reference);
            if (score >= first[type]) {
              second[type] = first[type];
              first[type] = score;
            } else second[type] = Math.max(second[type], score);
          }
          for (int k = 0; k < best.length; k++) {
            best[k] = Math.max(best[k], first[k]);
            confirmed[k] = Math.max(confirmed[k], second[k]);
          }
        }
      int winner = 0;
      for (int k = 1; k < best.length; k++) if (best[k] > best[winner]) winner = k;
      float rival = 0;
      for (int k = 0; k < best.length; k++) if (k != winner) rival = Math.max(rival, best[k]);
      char p = RED.charAt(winner);
      if (best[winner] < .58f || confirmed[winner] < .52f || best[winner] - rival < .14f
          || counts[winner] >= Position.materialLimit(p)
          || !Position.canStand(p, i) && !Position.canStand(p, 89-i)) continue;
      cells[i / 9][i % 9] = p;
      counts[winner]++;
      review.set(i);
      recovered++;
    }
    return recovered;
  }

  private static final class Glyph {
    final float[] ink = new float[AREA];
    final int type;
    int blocks;

    Glyph(int type) { this.type = type; }

    float match(Glyph reference) {
      float dot = 0;
      for (int i = 0; i < AREA; i++) dot += ink[i] * reference.ink[i];
      return dot / 9;
    }
  }

  // Per-block normalization preserves weak strokes under a white overlay alongside exposed ink.
  // Ignore the counter's rim: all pieces in the same army share it.
  private static Glyph sample(OverlayFilter.Pixels image, float cx, float cy, float dx, float dy, int type) {
    if (cx - .32f * dx < 0 || cy - .32f * dy < 0
        || cx + .32f * dx >= image.width() || cy + .32f * dy >= image.height()) return null;
    Glyph g = new Glyph(type);
    for (int by = 0; by < SIDE; by += TILE)
      for (int bx = 0; bx < SIDE; bx += TILE) {
        int start = (by * SIDE + bx * TILE), count = 0;
        float sum = 0, squares = 0;
        for (int y = by; y < by + TILE; y++)
          for (int x = bx; x < bx + TILE; x++) {
            int ix = x - SIDE / 2, iy = y - SIDE / 2;
            if (ix * ix + iy * iy > 100) continue;
            int pixel = image.get(Math.round(cx + ix * .03f * dx), Math.round(cy + iy * .03f * dy));
            float red = Math.max(0, (pixel >> 16 & 255) - (pixel >> 8 & 255));
            sum += red;
            squares += red * red;
            count++;
            g.ink[start + (y-by) * TILE + x-bx] = red;
          }
        float variance = squares - sum * sum / count;
        if (variance < count * (type < 0 ? 16 : 81)) {
          java.util.Arrays.fill(g.ink, start, start + TILE*TILE, 0);
          continue;
        }
        float mean = sum / count, inv = (float) (1 / Math.sqrt(variance));
        for (int y = by; y < by + TILE; y++)
          for (int x = bx; x < bx + TILE; x++) {
            int ix = x - SIDE / 2, iy = y - SIDE / 2;
            if (ix * ix + iy * iy > 100) continue;
            int j = start + (y-by) * TILE + x-bx;
            g.ink[j] = (g.ink[j] - mean) * inv;
          }
        g.blocks++;
      }
    return g;
  }
}
