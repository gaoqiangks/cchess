package org.tchess.mobile;

import android.graphics.Bitmap;
import java.util.Arrays;
import java.util.BitSet;

/** Locate an unreadable disc by comparing its rim with known discs on this board. */
final class CounterRims {
  private static final int RAYS = 16;
  private static final float[] RADII =
      {.29f, .335f, .37f, .40f, .425f, .45f, .475f, .505f, .54f, .575f};
  private static final float[] COS = new float[RAYS], SIN = new float[RAYS];
  static {
    for (int k = 0; k < RAYS; k++) {
      double angle = (k + .3) * 2 * Math.PI / RAYS;
      COS[k] = (float) Math.cos(angle);
      SIN[k] = (float) Math.sin(angle);
    }
  }
  private final int width, height;
  private final int[] pixels;
  private final int[][] channels = new int[3][RAYS];
  private final float dx, dy;

  private CounterRims(Bitmap crop, Detector.Box grid) {
    dx = grid.w / 8;
    dy = grid.h / 9;
    width = crop.getWidth();
    height = crop.getHeight();
    pixels = new int[width * height];
    crop.getPixels(pixels, 0, width, 0, 0, width, height);
  }

  static void find(Bitmap crop, Detector.Box grid, Detector.Box[] boxes, char[][] cells,
      BitSet unknown, BitSet red, BitSet black) {
    CounterRims scan = new CounterRims(crop, grid);
    float[][] examples = new float[90][];
    float[] offsetsX = new float[90], offsetsY = new float[90];
    int count = 0;
    for (int i = 0; i < 90; i++) {
      Detector.Box box = boxes[i];
      if (box == null || box.score < .78f || cells[i / 9][i % 9] == ' ') continue;
      float[] rim = new float[RADII.length * 3];
      if (!scan.profile(box.cx, box.cy, 1, rim)) continue;
      examples[i] = rim;
      offsetsX[count] = box.cx - (grid.cx + (i % 9 - 4) * scan.dx);
      offsetsY[count] = box.cy - (grid.cy + (i / 9 - 4.5f) * scan.dy);
      count++;
    }
    if (count < 2) return;
    Arrays.sort(offsetsX, 0, count);
    Arrays.sort(offsetsY, 0, count);
    float[] sample = new float[RADII.length * 3];
    for (int i = 0; i < 90; i++) {
      if (cells[i / 9][i % 9] != ' ') continue;
      float cx = grid.cx + (i % 9 - 4) * scan.dx + offsetsX[count / 2];
      float cy = grid.cy + (i / 9 - 4.5f) * scan.dy + offsetsY[count / 2];
      float[] matches = {Float.MAX_VALUE, Float.MAX_VALUE};
      for (int y = -1; y <= 1; y++)
        for (int x = -1; x <= 1; x++)
          for (int scale = -1; scale <= 1; scale++) {
            if (scan.profile(cx + .035f * x * scan.dx, cy + .035f * y * scan.dy,
                1 + .045f * scale, sample)) match(sample, examples, cells, matches);
          }
      if (Math.min(matches[0], matches[1]) > 17) continue;
      unknown.set(i);
      // An identical skin for both camps establishes occupancy only.
      if (matches[0] + 16 < matches[1] && matches[1] != Float.MAX_VALUE) black.set(i);
      if (matches[1] + 16 < matches[0] && matches[0] != Float.MAX_VALUE) red.set(i);
    }
  }

  // Compare the trimmed RGB means at all ten radii. Require agreement with two different
  // counters of one camp at the same center and scale, allowing small grid alignment errors.
  private static void match(float[] sample, float[][] examples, char[][] cells, float[] matches) {
    float[] first = {Float.MAX_VALUE, Float.MAX_VALUE};
    float[] second = {Float.MAX_VALUE, Float.MAX_VALUE};
    for (int i = 0; i < examples.length; i++) {
      if (examples[i] == null) continue;
      int side = Character.isUpperCase(cells[i / 9][i % 9]) ? 1 : 0;
      float error = 0;
      for (int k = 0; k < sample.length; k++) error += Math.abs(sample[k] - examples[i][k]);
      error /= sample.length;
      if (error < first[side]) {
        second[side] = first[side];
        first[side] = error;
      } else if (error < second[side]) second[side] = error;
    }
    for (int side = 0; side < 2; side++) matches[side] = Math.min(matches[side], second[side]);
  }

  private int at(float cx, float cy, int k, float radius) {
    int x = Math.round(cx + radius * dx * COS[k]), y = Math.round(cy + radius * dy * SIN[k]);
    return x < 0 || y < 0 || x >= width || y >= height ? 0 : pixels[y * width + x];
  }

  private boolean profile(float x, float y, float scale, float[] output) {
    // A line, corner or piece on an adjacent intersection only breaks the background over
    // a few angles. An actual counter has a boundary around most of its circumference.
    int edges = 0;
    for (int k = 0; k < RAYS; k++) {
      int inside = at(x, y, k, .32f * scale), outside = at(x, y, k, .55f * scale);
      if (inside == 0 || outside == 0) continue;
      int delta = Math.abs((inside >> 16 & 255) - (outside >> 16 & 255))
          + Math.abs((inside >> 8 & 255) - (outside >> 8 & 255))
          + Math.abs((inside & 255) - (outside & 255));
      if (delta >= 78) edges++;
    }
    if (edges < 10) return false;
    for (int r = 0; r < RADII.length; r++) {
      int n = 0;
      for (int k = 0; k < RAYS; k++) {
        int pixel = at(x, y, k, RADII[r] * scale);
        if (pixel == 0) continue;
        channels[0][n] = pixel >> 16 & 255;
        channels[1][n] = pixel >> 8 & 255;
        channels[2][n++] = pixel & 255;
      }
      if (n < 12) return false;
      for (int c = 0; c < 3; c++) {
        Arrays.sort(channels[c], 0, n);
        int sum = 0, trim = n / 5;
        for (int k = trim; k < n - trim; k++) sum += channels[c][k];
        output[3 * r + c] = sum / (float)(n - 2 * trim);
      }
    }
    return true;
  }
}
