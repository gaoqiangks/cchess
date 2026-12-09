package org.tchess.mobile;

import android.graphics.Bitmap;

/** The last-move overlay has a white dot inside a thin ring on the vacated intersection.
 * Some Tiantian skins also draw a narrow halo outside the moved piece. */
final class TianTianMoveMarker {
  private static final int RAYS = 24;
  private static final float[] COS = new float[RAYS], SIN = new float[RAYS];

  static {
    for (int i = 0; i < RAYS; i++) {
      // Avoid sampling directly along board rulings and palace diagonals.
      double angle = 2 * Math.PI * (i + .5) / RAYS;
      COS[i] = (float) Math.cos(angle);
      SIN[i] = (float) Math.sin(angle);
    }
  }

  static Boolean infer(Bitmap image, Detector.Recognition result,
      float[] xs, float[] ys, float dx, float dy) {
    if (Math.min(dx, dy) < 22 || dx > 1.35f * dy || dy > 1.35f * dx) return null;
    Patch patch = new Patch(image, dx, dy);
    int origin = -1;
    float offsetX = 0, offsetY = 0;
    for (int i = 0; i < 90; i++) {
      int cell = result.imageFlipped ? 89 - i : i;
      if (result.board[cell / 9][cell % 9] != ' ') continue;
      patch.read(xs[i], ys[i], .23f);
      if (!patch.origin()) continue;
      if (origin >= 0) return null;
      origin = cell;
      offsetX = patch.dotX - xs[i];
      offsetY = patch.dotY - ys[i];
    }
    if (origin < 0) return null;

    int destination = -1;
    for (int i = 0; i < 90; i++) {
      int cell = result.imageFlipped ? 89 - i : i;
      if (result.board[cell / 9][cell % 9] == ' ') continue;
      patch.read(xs[i] + offsetX, ys[i] + offsetY, .70f);
      if (!patch.halo()) continue;
      if (destination >= 0) return null;
      destination = cell;
    }
    return LastMoveTurn.infer(result.board, origin, destination);
  }

  /** Read one small window at a time. Coordinates for radial samples are in cell spacings. */
  private static final class Patch {
    final Bitmap image;
    final float dx, dy;
    final int[] pixels;
    int left, top, width, height;
    float cx, cy, dotX, dotY;

    Patch(Bitmap image, float dx, float dy) {
      this.image = image;
      this.dx = dx;
      this.dy = dy;
      pixels = new int[((int) Math.ceil(1.4 * dx) + 3) * ((int) Math.ceil(1.4 * dy) + 3)];
    }

    void read(float x, float y, float radius) {
      cx = x;
      cy = y;
      left = Math.max(0, (int) Math.floor(x - radius * dx));
      top = Math.max(0, (int) Math.floor(y - radius * dy));
      width = Math.min(image.getWidth(), (int) Math.ceil(x + radius * dx) + 1) - left;
      height = Math.min(image.getHeight(), (int) Math.ceil(y + radius * dy) + 1) - top;
      if (width > 0 && height > 0) image.getPixels(pixels, 0, width, left, top, width, height);
    }

    int pixel(float x, float y) {
      int i = Math.round(x) - left, j = Math.round(y) - top;
      return i < 0 || j < 0 || i >= width || j >= height ? 0 : pixels[j * width + i];
    }

    // Use the weakest channel so that bright yellow wood is distinct from a white overlay.
    int white(float x, float y, float radius, int ray) {
      int p = pixel(x + radius * dx * COS[ray], y + radius * dy * SIN[ray]);
      return Math.min(p >> 16 & 255, Math.min(p >> 8 & 255, p & 255));
    }

    boolean origin() {
      // The center of the marker can be a few pixels away from the fitted intersection.
      int stride = Math.max(1, Math.round(Math.min(dx, dy) * .018f));
      int count = 0;
      long sumX = 0, sumY = 0;
      for (int y = Math.round(cy - .22f * dy); y <= cy + .22f * dy; y += stride)
        for (int x = Math.round(cx - .22f * dx); x <= cx + .22f * dx; x += stride) {
          int p = pixel(x, y);
          int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
          int low = Math.min(r, Math.min(g, b)), high = Math.max(r, Math.max(g, b));
          if (low < 226 || high - low > 24) continue;
          count++;
          sumX += x;
          sumY += y;
        }
      float area = count * stride * stride / (dx * dy);
      if (area < .008f || area > .057f) return false;
      dotX = sumX / (float) count;
      dotY = sumY / (float) count;
      read(dotX, dotY, .29f);
      int ring = 0;
      for (int i = 0; i < RAYS; i++) {
        int core = white(dotX, dotY, .044f, i);
        int gap = white(dotX, dotY, .143f, i);
        int outside = white(dotX, dotY, .278f, i);
        int rim = 0;
        for (float r = .182f; r <= .227f; r += .009f)
          rim = Math.max(rim, white(dotX, dotY, r, i));
        if (core >= 220 && core - gap >= 24 && rim - Math.max(gap, outside) >= 17) ring++;
      }
      return ring >= 18;
    }

    boolean halo() {
      // The ordinary white/red counter face can be bright all the way to its edge.
      // A move halo has a separate peak outside the rim, with a trough on its inner side.
      for (int sy = -3; sy <= 3; sy++)
        for (int sx = -3; sx <= 3; sx++) {
          float x = cx + sx * .015f * dx, y = cy + sy * .015f * dy;
          for (float r = .48f; r <= .53f; r += .006f) {
            int lit = 0;
            for (int ray = 0; ray < RAYS; ray++) {
              int rim = white(x, y, r, ray);
              int trough = Math.min(white(x, y, r - .022f, ray), white(x, y, r - .040f, ray));
              int outside = white(x, y, r + .073f, ray);
              if (outside != 0 && rim - trough >= 10 && rim - outside >= 18) lit++;
              if (lit + RAYS - 1 - ray < 15) break;
            }
            if (lit >= 15) return true;
          }
        }
      return false;
    }
  }
}
