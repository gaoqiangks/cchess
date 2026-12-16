package org.tchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.*;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.*;

/** Locates the board plane, tests its two possible axes, then rereads all 90 intersections. */
final class PhotographReader implements AutoCloseable {
  private static final int MAP = 40, TILE = 48, AREA = TILE * TILE, STEP = 60;
  private static final int[][] ROTATIONS = rotations();
  private static final float[] DEST = {30, 30, 510, 30, 510, 570, 30, 570};
  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private OrtSession plane, faces;
  private final Runnable checkpoint;

  PhotographReader(Context c, OrtEnvironment env, int threads) {
    this(c, env, threads, () -> {});
  }

  PhotographReader(Context c, OrtEnvironment env, int threads, Runnable checkpoint) {
    this.checkpoint = checkpoint;
    context = c;
    this.env = env;
    this.threads = threads;
  }

  private OrtSession open(String name) throws Exception {
    File target = new File(context.getFilesDir(), name);
    Detector.unpack(context, "model/" + name, target);
    try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
      opts.setIntraOpNumThreads(threads);
      return env.createSession(target.getPath(), opts);
    }
  }

  private float[] forward(OrtSession model, String name, FloatBuffer rgb, int count, int size)
      throws Exception {
    checkpoint.run();
    try (OnnxTensor tensor =
            OnnxTensor.createTensor(env, rgb, new long[] {count, 3, size, size});
        OrtSession.Result result = model.run(Collections.singletonMap(name, tensor))) {
      FloatBuffer values = ((OnnxTensor) result.get(0)).getFloatBuffer();
      float[] data = new float[values.remaining()];
      values.get(data);
      return data;
    }
  }

  private static int cross(int a, int b, int c) {
    return (b / MAP - a / MAP) * (c % MAP - a % MAP) - (b % MAP - a % MAP) * (c / MAP - a / MAP);
  }

  private static float prob(float logit) {
    return (float) (1 / (1 + Math.exp(-logit)));
  }

  private static class Plane {
    float[] q;
    float area, confidence;

    Plane(float[] q, float area, float confidence) {
      this.q = q;
      this.area = area;
      this.confidence = confidence;
    }
  }

  private Plane locate(Bitmap image, Rect rect) throws Exception {
    int size = 160;
    Bitmap sm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    int[] pixels = new int[size * size];
    try {
      new Canvas(sm)
          .drawBitmap(image, rect, new Rect(0, 0, size, size), new Paint(Paint.FILTER_BITMAP_FLAG));
      sm.getPixels(pixels, 0, size, 0, 0, size, size);
    } finally {
      sm.recycle();
    }
    float[] rgb = new float[3 * pixels.length];
    for (int c = 0; c < 3; c++)
      for (int i = 0; i < pixels.length; i++)
        rgb[c * pixels.length + i] = (pixels[i] >> (16 - 8 * c) & 255) / 255f;
    float[] hm = forward(plane, "image", FloatBuffer.wrap(rgb), 1, size);
    int n = MAP * MAP;
    boolean[] used = new boolean[n];
    int[] best = new int[0], queue = new int[n];
    int[] directions = {-1, 1, -MAP, MAP, -MAP - 1, -MAP + 1, MAP - 1, MAP + 1};
    for (int i = 0; i < n; i++)
      if (!used[i] && hm[i] > 0) {
        int tail = 1;
        queue[0] = i;
        used[i] = true;
        for (int head = 0; head < tail; head++)
          for (int d : directions) {
            int p = queue[head], v = p + d;
            if (v < 0 || v >= n || Math.abs(p % MAP - v % MAP) > 1 || used[v] || hm[v] <= 0)
              continue;
            used[v] = true;
            queue[tail++] = v;
          }
        if (tail > best.length) best = Arrays.copyOf(queue, tail);
      }
    if (best.length < 34) return null;
    // Sort encoded points by x then y and build their convex hull.
    for (int i = 0; i < best.length; i++) best[i] = best[i] % MAP * MAP + best[i] / MAP;
    Arrays.sort(best);
    int[] hull = new int[2 * best.length];
    int h = 0;
    for (int v : best) {
      while (h >= 2 && cross(hull[h - 2], hull[h - 1], v) <= 0) h--;
      hull[h++] = v;
    }
    int lower = h;
    for (int i = best.length - 2; i >= 0; i--) {
      int v = best[i];
      while (h > lower && cross(hull[h - 2], hull[h - 1], v) <= 0) h--;
      hull[h++] = v;
    }
    h--;
    if (h < 4) return null;
    while (h > 4) {
      int min = Integer.MAX_VALUE, idx = 0;
      for (int i = 0; i < h; i++) {
        int area = Math.abs(cross(hull[(i + h - 1) % h], hull[i], hull[(i + 1) % h]));
        if (area < min) {
          min = area;
          idx = i;
        }
      }
      System.arraycopy(hull, idx + 1, hull, idx, h - idx - 1);
      h--;
    }
    int start = 0;
    for (int i = 1; i < 4; i++)
      if (hull[i] / MAP + hull[i] % MAP < hull[start] / MAP + hull[start] % MAP) start = i;
    float radius = Math.max(2.7f, Math.min(5f, (float) Math.sqrt(best.length) * .2f));
    float[] q = new float[8];
    float confidence = 0;
    for (int i = 0; i < 4; i++) {
      int p = hull[(i + start) % 4], cx = p / MAP, cy = p % MAP, px = cx, py = cy;
      float peak = -1;
      for (int y = Math.max(0, cy - 5); y < Math.min(MAP, cy + 6); y++)
        for (int x = Math.max(0, cx - 5); x < Math.min(MAP, cx + 6); x++) {
          int ds = (x - cx) * (x - cx) + (y - cy) * (y - cy);
          float v = prob(hm[n + y * MAP + x]) * (float) Math.exp(-ds / 24f);
          if (ds < radius * radius && v > peak) {
            peak = v;
            px = x;
            py = y;
          }
        }
      confidence += prob(hm[n + py * MAP + px]) * .25f;
      q[2 * i] = rect.left + px * rect.width() / (float) MAP;
      q[2 * i + 1] = rect.top + py * rect.height() / (float) MAP;
    }
    return new Plane(q, (float) best.length / n, confidence);
  }

  private static float[] shift(float[] q, int k) {
    float[] out = new float[8];
    for (int i = 0; i < 8; i++) out[i] = q[(i + 2 * k) % 8];
    return out;
  }

  private Plane plane(Bitmap image) throws Exception {
    Plane first = locate(image, new Rect(0, 0, image.getWidth(), image.getHeight()));
    if (first == null || first.confidence < .23f) return null;
    float[] q = first.q;
    float l = q[0], r = l, t = q[1], b = t;
    for (int i = 2; i < 8; i += 2) {
      l = Math.min(l, q[i]);
      r = Math.max(r, q[i]);
      t = Math.min(t, q[i + 1]);
      b = Math.max(b, q[i + 1]);
    }
    float padX = (r - l) * .23f, padY = (b - t) * .23f;
    Rect crop =
        new Rect(
            Math.max(0, (int) (l - padX)),
            Math.max(0, (int) (t - padY)),
            Math.min(image.getWidth(), (int) Math.ceil(r + padX)),
            Math.min(image.getHeight(), (int) Math.ceil(b + padY)));
    if (crop.width() < 65 || crop.height() < 65) return first;
    if (crop.width() == image.getWidth() && crop.height() == image.getHeight()) return first;
    Plane second = locate(image, crop);
    if (second != null && second.area > .18f && second.confidence > .26f) {
      double min = Math.hypot(r - l, b - t) * .19 * 4;
      float[] refined = null;
      for (int k = 0; k < 4; k++) {
        float[] other = shift(second.q, k);
        double d = 0;
        for (int i = 0; i < 8; i += 2) d += Math.hypot(q[i] - other[i], q[i + 1] - other[i + 1]);
        if (d < min) {
          min = d;
          refined = other;
        }
      }
      if (refined != null) first.q = refined;
    }
    return first;
  }

  private float[][] scores(Bitmap src, float[] q, BitSet rims) throws Exception {
    int w = 9 * STEP, h = 10 * STEP;
    Matrix m = new Matrix();
    if (!m.setPolyToPoly(q, 0, DEST, 0, 4)) return null;
    Bitmap flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    int[] pixels = new int[w * h];
    try {
      new Canvas(flat).drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG));
      flat.getPixels(pixels, 0, w, 0, 0, w, h);
    } finally {
      flat.recycle();
    }
    float[] tiles = new float[90 * 3 * AREA];
    for (int i = 0; i < 90; i++)
      for (int y = 0; y < TILE; y++)
        for (int x = 0; x < TILE; x++) {
          float fx =
              Math.max(
                  0,
                  Math.min(
                      w - 1,
                      (i % 9 + .5f) * STEP - .5f + ((float) x / (TILE - 1) - .5f) * 1.3f * STEP));
          float fy =
              Math.max(
                  0,
                  Math.min(
                      h - 1,
                      (i / 9 + .5f) * STEP - .5f + ((float) y / (TILE - 1) - .5f) * 1.3f * STEP));
          int ix = (int) fx,
              iy = (int) fy,
              j = iy * w + ix,
              dx = ix + 1 < w ? 1 : 0,
              dy = iy + 1 < h ? w : 0;
          fx -= ix;
          fy -= iy;
          for (int c = 0; c < 3; c++) {
            int s = 16 - 8 * c;
            float top = (pixels[j] >> s & 255) * (1 - fx) + (pixels[j + dx] >> s & 255) * fx;
            float bot =
                (pixels[j + dy] >> s & 255) * (1 - fx) + (pixels[j + dy + dx] >> s & 255) * fx;
            tiles[(i * 3 + c) * AREA + y * TILE + x] = (top * (1 - fy) + bot * fy) / 255f;
          }
        }
    float[] centered = new float[tiles.length];
    float[][] p = classify(tiles, centered, 90);
    // Real discs often sit several pixels off the printed intersection. Reread only visible
    // discs with a measured rim, rather than assuming their centres coincide with the grid.
    int[] indices = new int[90];
    int count = 0;
    for (int i = 0; i < 90; i++) {
      if (best(p[i]) == 0 || !DiscCenter.recenter(tiles, i * 3 * AREA, centered)) continue;
      rims.set(i);
      System.arraycopy(centered, i * 3 * AREA, centered, count * 3 * AREA, 3 * AREA);
      indices[count++] = i;
    }
    if (count > 0) {
      float[][] extra = classify(centered, tiles, count);
      for (int s = 0; s < count; s++)
        for (int k = 0; k < 15; k++)
          p[indices[s]][k] = .18f * p[indices[s]][k] + .82f * extra[s][k];
    }
    return p;
  }

  private static int[][] rotations() {
    // For each output position, find its source in the original, unrotated tile.
    int[][] indices = new int[3][AREA];
    for (int i = 0; i < AREA; i++) {
      int dest = i;
      for (int[] rotation : indices) {
        dest = (TILE - 1 - dest % TILE) * TILE + dest / TILE;
        rotation[dest] = i;
      }
    }
    return indices;
  }

  private float[][] classify(float[] tiles, float[] scratch, int count) throws Exception {
    float[][] p = new float[count][15];
    int length = count * 3 * AREA;
    FloatBuffer input = ByteBuffer.allocateDirect(length * Float.BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer();
    for (int k = 0; k < 4; k++) {
      // Preserve the unrotated tiles until the rim fit is complete.
      if (k > 0) {
        int[] rotation = ROTATIONS[k - 1];
        for (int base = 0; base < length; base += AREA)
          for (int i = 0; i < AREA; i++) scratch[base + i] = tiles[base + rotation[i]];
      }
      input.clear();
      input.put(k == 0 ? tiles : scratch, 0, length);
      input.flip();
      float[] out = forward(faces, "faces", input, count, TILE);
      for (int i = 0; i < count; i++)
        for (int c = 0; c < 15; c++) p[i][c] += .25f * out[15 * i + c];
    }
    for (float[] row : p) {
      float max = row[0], sum = 0;
      for (float v : row) max = Math.max(v, max);
      for (int c = 0; c < 15; c++) {
        row[c] = (float) Math.exp(row[c] - max);
        sum += row[c];
      }
      for (int c = 0; c < 15; c++) row[c] /= sum;
    }
    return p;
  }

  private static class Reading {
    Detector.Recognition result;
    float merit;
  }

  private static float[] turnBack(float[] q, int quarter, int w, int h) {
    float[] out = q.clone();
    for (int i = 0; i < 8; i += 2) {
      float x = q[i], y = q[i + 1];
      if (quarter == 1) {
        out[i] = y;
        out[i + 1] = h - x;
      } else if (quarter == 2) {
        out[i] = w - x;
        out[i + 1] = h - y;
      } else {
        out[i] = w - y;
        out[i + 1] = x;
      }
    }
    // Start at the uppermost-left corner of the actual screenshot for consistent viewing side.
    int start = 0;
    for (int i = 1; i < 4; i++)
      if (out[2 * i] + out[2 * i + 1] < out[2 * start] + out[2 * start + 1]) start = i;
    return shift(out, start);
  }

  private static boolean nearby(float[] a, float[] b, float fraction) {
    float scale =
        (float) (Math.hypot(a[0] - a[4], a[1] - a[5]) + Math.hypot(a[2] - a[6], a[3] - a[7])) * .5f;
    for (int k = 0; k < 4; k++) {
      double d = 0;
      for (int j = 0; j < 8; j += 2)
        d += Math.hypot(a[j] - b[(j + 2 * k) % 8], a[j + 1] - b[(j + 2 * k + 1) % 8]);
      if (d < 4 * fraction * scale) return true;
    }
    return false;
  }

  private static int best(float[] p) {
    int k = 0;
    for (int j = 1; j < p.length; j++) if (p[j] > p[k]) k = j;
    return k;
  }

  private static Reading interpret(float[][] p, float grid, Detector.Recognition prior, BitSet rims) {
    BitSet uncertain = new BitSet(90);
    float confidence = 0;
    int visible = 0, red = 0, black = 0, similar = 0;
    int[] classes = new int[90];
    for (int i = 0; i < 90; i++) {
      classes[i] = best(p[i]);
      int k = classes[i];
      if (k != 0 && p[i][k] > .35f) {
        visible++;
        confidence += p[i][k];
        if (k < 8) black++;
        else red++;
      }
    }
    if (visible < 3 || visible > 39 || red == 0 || black == 0 || confidence / visible < .46f)
      return null;
    if (prior != null) {
      int dir = 0;
      float agreement = 0;
      for (int flip = 0; flip <= 1; flip++) {
        int matches = 0, occupied = 0;
        for (int i = 0; i < 90; i++) {
          int j = flip == 0 ? i : 89 - i;
          char prev = prior.board[j / 9][j % 9];
          int k = classes[i];
          if (prev == ' ' && k == 0) continue;
          occupied++;
          if (prev != ' ' && k != 0 && (k >= 8) == Character.isUpperCase(prev)) matches++;
        }
        float overlap = matches / (float) Math.max(1, occupied);
        if (overlap > agreement) {
          dir = flip;
          agreement = overlap;
          similar = matches;
        }
      }
      if (agreement >= .64f && similar >= 5) {
        for (int i = 0; i < 90; i++) {
          int j = dir == 0 ? i : 89 - i;
          char prev = prior.board[j / 9][j % 9];
          if (prev == ' ' || !Position.canStand(prev, j)) continue;
          rims.clear(i); // A prior on the same grid already named this counter.
          int k = LayoutCandidates.LABELS.indexOf(prev);
          // Preserve independent confirming evidence; a strong contradictory glyph wins.
          float top = p[i][classes[i]];
          if (p[i][k] >= .045f && p[i][0] < .55f)
            p[i][k] +=
                top > .60f && p[i][k] < .54f * top ? .14f : prior.review.get(j) ? .52f : .74f;
        }
      } else similar = 0;
    }
    char[][] cells = Position.empty();
    for (int i = 0; i < 90; i++) {
      int k = best(p[i]);
      if (k != 0 && p[i][k] > .35f) cells[i / 9][i % 9] = LayoutCandidates.LABELS.charAt(k);
      if (p[i][k] < .73f || k != classes[i]) uncertain.set(i);
    }
    Detector.Recognition initial = Detector.oriented(cells, uncertain);
    Detector.Recognition result = LayoutCandidates.resolve(p, initial);
    if (!rims.isEmpty() && (prior == null || !prior.playable() && similar >= 5))
      result = LayoutCandidates.completeUnreadDisc(p, rims, result);
    Reading reading = new Reading();
    reading.result = result;
    reading.merit =
        grid + .35f * similar + 6 * confidence / visible + (result.legalTurns == 0 ? 0 : 6);
    if (grid < 12 && similar < 5 && result.legalTurns != 0) return null;
    if (grid < 8 && similar < 5) return null;
    return reading;
  }

  Detector.Recognition read(Bitmap image, Detector.Recognition prior) throws Exception {
    if (plane == null) plane = open("photo-plane-v1.onnx");
    List<float[]> proposals = new ArrayList<>();
    Plane located = plane(image);
    if (located != null) proposals.add(located.q);
    // Corners may be lost against a player's hand or the table. The same detector can recover
    // another contour with the image turned; restore each proposal to the source coordinates.
    for (int turn : new int[] {2, 1, 3}) {
      checkpoint.run();
      Matrix m = new Matrix();
      m.setRotate(90 * turn);
      Bitmap rotated =
          Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), m, true);
      try {
        Plane p = plane(rotated);
        if (p != null) {
          float[] q = turnBack(p.q, turn, image.getWidth(), image.getHeight());
          boolean seen = false;
          for (float[] other : proposals) if (nearby(q, other, .017f)) seen = true;
          if (!seen) proposals.add(q);
        }
      } finally {
        if (rotated != image) rotated.recycle();
      }
    }
    if (faces == null) faces = open("photo-faces-v1.onnx");
    List<PhotographGrid> grids = new ArrayList<>();
    for (float[] q : proposals)
      for (int k = 0; k < 2; k++) grids.add(new PhotographGrid(image, shift(q, k)));
    Reading best = readGrids(image, grids, prior, 4);
    if (best != null && best.result.playable()) return best.result;
    // Strong connected grid outlines are useful on small boards amid people or table clutter.
    List<PhotographGrid> outlines = new ArrayList<>();
    for (float[] q : PhotoPlanes.find(image))
      for (int k = 0; k < 2; k++) outlines.add(new PhotographGrid(image, shift(q, k)));
    Reading contours = readGrids(image, outlines, prior, 4);
    if (contours != null
        && (best == null || contours.result.playable() || contours.merit > best.merit))
      best = contours;
    return best == null ? null : best.result;
  }

  private Reading readGrids(
      Bitmap image, List<PhotographGrid> grids, Detector.Recognition prior, int limit)
      throws Exception {
    grids.sort((a, b) -> Float.compare(b.strength, a.strength));
    Reading best = null, legal = null;
    int tested = 0;
    for (PhotographGrid grid : grids) {
      checkpoint.run();
      if (tested++ >= limit || grid.strength < grids.get(0).strength * .60f) break;
      BitSet rims = new BitSet(90);
      float[][] p = scores(image, grid.corners, rims);
      for (int i = 0; i < grid.corners.length; i += 2)
        if (grid.corners[i] < 0 || grid.corners[i] >= image.getWidth()
            || grid.corners[i + 1] < 0 || grid.corners[i + 1] >= image.getHeight()) rims.clear();
      Reading r = p == null ? null : interpret(p, grid.strength, prior, rims);
      if (r != null && (best == null || r.merit > best.merit)) best = r;
      if (r != null && r.result.playable() && (legal == null || r.merit > legal.merit)) legal = r;
    }
    return legal != null && legal.merit >= best.merit * .86f ? legal : best;
  }

  public void close() throws OrtException {
    try {
      if (plane != null) plane.close();
    } finally {
      if (faces != null) faces.close();
    }
  }
}
