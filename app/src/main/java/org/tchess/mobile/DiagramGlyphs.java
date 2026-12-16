package org.tchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import java.io.File;
import java.nio.FloatBuffer;
import java.util.*;

/** Reads flat filled or outlined counters using their rim, face colour and printed lettering. */
final class DiagramGlyphs implements AutoCloseable {
  private static final String MODEL = "diagram-glyphs-v1.onnx", SYMBOLS = "kabrncpKABRNCP";
  private static final int TILE = 40, AREA = TILE * TILE, SIZE = 16, FEATURES = SIZE * SIZE;
  private static final int ANGLES = 32,
      RADII = 16,
      CENTERS = 7,
      CENTER = (CENTERS * CENTERS / 2) * RADII,
      CIRCLES = CENTERS * CENTERS * RADII;
  private static final short[] INNER = new short[CIRCLES * ANGLES],
      RIM = new short[INNER.length],
      OUTER = new short[INNER.length];
  private static final float[] PENALTY = new float[CIRCLES];
  private static final int[] PROBES;

  static {
    BitSet probes = new BitSet(AREA);
    for (int c = 0; c < CIRCLES; c++) {
      float x = centerX(c), y = centerY(c), r = radius(c);
      PENALTY[c] = 1f - .014f * (float) Math.hypot(x - 19.5f, y - 19.5f);
      for (int a = 0; a < ANGLES; a++) {
        double angle = (a + .38) * 2 * Math.PI / ANGLES, dx = Math.cos(angle), dy = Math.sin(angle);
        int i = c * ANGLES + a;
        INNER[i] = point(x, y, r - 2, dx, dy);
        RIM[i] = point(x, y, r, dx, dy);
        OUTER[i] = point(x, y, r + 2.1, dx, dy);
      }
    }
    for (int k = 3; k < RADII; k += 3) {
      int start = (CENTER + k) * ANGLES;
      for (int i = start; i < start + ANGLES; i++) {
        probes.set(INNER[i]);
        probes.set(RIM[i]);
        probes.set(OUTER[i]);
      }
    }
    PROBES = new int[probes.cardinality()];
    int count = 0;
    for (int i = probes.nextSetBit(0); i >= 0; i = probes.nextSetBit(i + 1))
      PROBES[count++] = i;
  }

  private static float centerX(int c) {
    return 16.5f + c / (CENTERS * RADII);
  }

  private static float centerY(int c) {
    return 16.5f + (c / RADII) % CENTERS;
  }

  private static float radius(int c) {
    return 12f + (c % RADII) * .5f;
  }

  private static short point(float x, float y, double r, double dx, double dy) {
    int col = Math.max(0, Math.min(39, (int) Math.rint(x + r * dx)));
    int row = Math.max(0, Math.min(39, (int) Math.rint(y + r * dy)));
    return (short) (row * TILE + col);
  }

  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private OrtSession session;

  DiagramGlyphs(Context context, OrtEnvironment env, int threads) {
    this.context = context;
    this.env = env;
    this.threads = threads;
  }

  private float[] scores(float[] features, int rows) throws OrtException, java.io.IOException {
    if (session == null) {
      File model = new File(context.getFilesDir(), MODEL);
      Detector.unpack(context, "model/" + MODEL, model);
      try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
        options.setIntraOpNumThreads(threads);
        session = env.createSession(model.getPath(), options);
      }
    }
    try (OnnxTensor tensor =
            OnnxTensor.createTensor(env, FloatBuffer.wrap(features), new long[] {rows, FEATURES});
        OrtSession.Result result = session.run(Collections.singletonMap("faces", tensor))) {
      float[] out = new float[rows * SYMBOLS.length()];
      ((OnnxTensor) result.get(0)).getFloatBuffer().get(out);
      return out;
    }
  }

  // Sampling on three concentric rings covers both a filled disc and a thin outline.
  private static float ring(int[] green, int square, int circle) {
    int sum = 0, base = square * AREA, end = (circle + 1) * ANGLES;
    for (int j = circle * ANGLES; j < end; j++) {
      int inner = green[base + INNER[j]],
          edge = green[base + RIM[j]],
          outer = green[base + OUTER[j]];
      sum +=
          Math.min(
              175,
              Math.max(0, outer - Math.min(inner, edge))
                  + Math.max(0, Math.min(inner, outer) - edge));
    }
    return sum * PENALTY[circle] / ANGLES;
  }

  private static final class Face {
    final int square, side;
    final float[] features;

    Face(int square, int side, float[] features) {
      this.square = square;
      this.side = side;
      this.features = features;
    }
  }

  private static float median(int[] values, int n) {
    Arrays.sort(values, 0, n);
    return (values[n / 2] + values[(n - 1) / 2]) * .5f;
  }

  private static Face extract(float[] tiles, int[] green, int square, int circle) {
    float x = centerX(circle), y = centerY(circle), r = radius(circle), r2 = r * r;
    int[] faceInk = new int[AREA], redInk = new int[AREA];
    int n = 0, base = square * AREA;
    boolean[] interior = new boolean[AREA];
    for (int j = 0; j < AREA; j++) {
      float dx = j % TILE - x, dy = j / TILE - y, dist = dx * dx + dy * dy;
      interior[j] = dist < .88f * .88f * r2;
      if (dist > .77f * .77f * r2 && dist < .91f * .91f * r2) {
        faceInk[n] = green[base + j];
        redInk[n++] = Math.round(255 * tiles[3 * base + j]);
      }
    }
    float fill = median(faceInk, n), red = median(redInk, n) - fill;
    if (fill > 85 && fill < 175) return null;
    int side = fill >= 175 || red > 65 ? 1 : 0;
    float[] mask = new float[AREA];
    n = 0;
    for (int j = 0; j < AREA; j++)
      if (interior[j]) {
        mask[j] = (green[base + j] - fill) * (fill < 128 ? 1 : -1);
        faceInk[n++] = Math.round(mask[j]);
      }
    Arrays.sort(faceInk, 0, n);
    float high = Math.max(40, faceInk[Math.round((n - 1) * .965f)]);
    int left = TILE, top = TILE, right = -1, bottom = -1;
    for (int j = 0; j < AREA; j++)
      if (interior[j]) {
        mask[j] = Math.max(0, Math.min(1, (mask[j] / high - .22f) / .63f));
        if (mask[j] > .24f) {
          left = Math.min(left, j % TILE);
          right = Math.max(right, j % TILE);
          top = Math.min(top, j / TILE);
          bottom = Math.max(bottom, j / TILE);
        }
      }
    if (right - left < 3 || bottom - top < 3) return new Face(square, side, null);
    float[] features = new float[FEATURES];
    float width = (right - left + 1) / (float) SIZE, height = (bottom - top + 1) / (float) SIZE;
    float total = 0;
    for (int v = 0; v < SIZE; v++)
      for (int u = 0; u < SIZE; u++) {
        float x0 = left + u * width,
            y0 = top + v * height,
            x1 = x0 + width,
            y1 = y0 + height,
            ink = 0;
        for (int iy = (int) y0; iy < Math.min(TILE, (int) Math.ceil(y1)); iy++) {
          float wy = Math.min(y1, iy + 1) - Math.max(y0, iy);
          for (int ix = (int) x0; ix < Math.min(TILE, (int) Math.ceil(x1)); ix++) {
            float wx = Math.min(x1, ix + 1) - Math.max(x0, ix);
            ink += wx * wy * mask[iy * TILE + ix];
          }
        }
        features[v * SIZE + u] = ink / (width * height);
        total += features[v * SIZE + u];
      }
    float norm = 0, mean = total / FEATURES;
    for (int j = 0; j < FEATURES; j++) {
      features[j] -= mean;
      norm += features[j] * features[j];
    }
    if (norm < 1) return new Face(square, side, null);
    norm = (float) Math.sqrt(norm);
    for (int j = 0; j < FEATURES; j++) features[j] /= norm;
    return new Face(square, side, features);
  }

  // Most pages fail the centered-ring check. Convert only the pixels it can touch.
  private static boolean hasDiscs(float[] tiles) {
    int[] sample = new int[AREA];
    int centered = 0;
    for (int i = 0; i < 90; i++) {
      int base = (i * 3 + 1) * AREA;
      for (int j : PROBES) sample[j] = Math.round(tiles[base + j] * 255);
      for (int k = 3; k < RADII; k += 3)
        if (ring(sample, 0, CENTER + k) > 105) {
          if (++centered == 3) return true;
          break;
        }
    }
    return false;
  }

  Detector.Recognition read(float[] tiles, Detector.Recognition previous) throws Exception {
    if (!hasDiscs(tiles)) return null;
    int[] green = new int[90 * AREA];
    float[][] strength = new float[90][CIRCLES];
    int[] radii = new int[90];
    int n = 0;
    for (int i = 0; i < 90; i++) {
      for (int j = 0; j < AREA; j++)
        green[i * AREA + j] = Math.round(tiles[(i * 3 + 1) * AREA + j] * 255);
      int best = 0;
      for (int c = 0; c < CIRCLES; c++) {
        strength[i][c] = ring(green, i, c);
        if (strength[i][c] > strength[i][best]) best = c;
      }
      if (strength[i][best] > 90) radii[n++] = best % RADII;
    }
    if (n < 3) return null;
    float typical = 12 + .5f * median(radii, n);
    ArrayList<Face> faces = new ArrayList<>();
    for (int i = 0; i < 90; i++) {
      int circle = 0;
      float best = -Float.MAX_VALUE;
      for (int c = 0; c < CIRCLES; c++) {
        float fit = strength[i][c] - 14 * Math.abs(radius(c) - typical);
        if (fit > best) {
          best = fit;
          circle = c;
        }
      }
      if (strength[i][circle] < 87) {
        // Even a clipped disc leaves a broad patch of ink. Let the other readers handle it.
        int dark = 0;
        for (int y = 9; y < 31; y++)
          for (int x = 9; x < 31; x++) if (green[i * AREA + y * TILE + x] < 95) dark++;
        if (dark > 22 * 22 * .48f) return null;
        if (previous != null) {
          int j = previous.imageFlipped ? 89 - i : i;
          if (previous.board[j / 9][j % 9] != ' ') return null;
        }
        continue;
      }
      Face face = extract(tiles, green, i, circle);
      if (face == null) return null;
      faces.add(face);
    }
    n = faces.size();
    if (n < 3 || n > 32) return null;
    float[] input = new float[2 * n * FEATURES];
    for (int i = 0; i < n; i++) {
      float[] f = faces.get(i).features;
      if (f == null) continue;
      System.arraycopy(f, 0, input, i * FEATURES, FEATURES);
      for (int j = 0; j < FEATURES; j++) input[(i + n) * FEATURES + j] = f[FEATURES - j - 1];
    }
    float[] raw = scores(input, 2 * n);
    Detector.Recognition up = decode(faces, raw, 0, previous);
    if (up != null && !up.inferredGeneral) return up;
    Detector.Recognition down = decode(faces, raw, n * SYMBOLS.length(), previous);
    if (down == null) return up;
    if (up != null && down.inferredGeneral && !Arrays.deepEquals(up.board, down.board))
      return null;
    return down;
  }

  private static int best(float[] scores, int skip) {
    int best = -1;
    for (int i = 0; i < scores.length; i++)
      if (i != skip && (best < 0 || scores[i] > scores[best])) best = i;
    return best;
  }

  private static Detector.Recognition decode(List<Face> faces, float[] raw, int offset,
      Detector.Recognition previous) {
    int n = faces.size();
    float[][] options = new float[n][7];
    int[] anchor = new int[n];
    Arrays.fill(anchor, -1);
    for (int i = 0; i < n; i++) {
      Face f = faces.get(i);
      if (f.features == null) continue;
      System.arraycopy(raw, offset + i * 14 + f.side * 7, options[i], 0, 7);
      int first = best(options[i], -1), next = best(options[i], first);
      if (first >= 3
          && first <= 5
          && (options[i][first] > .64f && options[i][first] - options[i][next] > .13f
              || options[i][first] > .57f && options[i][first] - options[i][next] > .2f))
        anchor[i] = first;
    }
    char[][] board = Position.empty();
    BitSet review = new BitSet(90);
    Face unread = null;
    float quality = 0;
    for (int i = 0; i < n; i++) {
      Face f = faces.get(i);
      // Rooks, horses and cannons often share the same glyph in both armies.
      for (int j = 0; j < n; j++)
        if (f.features != null && anchor[j] >= 0 && f.side != faces.get(j).side) {
          float correlation = 0;
          float[] other = faces.get(j).features;
          for (int k = 0; k < FEATURES; k++) correlation += f.features[k] * other[k];
          int type = anchor[j];
          options[i][type] = Math.max(options[i][type], correlation - .025f);
        }
      int first = best(options[i], -1), next = best(options[i], first);
      float evidence = options[i][first], margin = evidence - options[i][next];
      // In compressed bold lettering the crossbars of 車/车 and 卒 can coincide.
      boolean rookOrPawn = f.side == 0 && (first == 3 && next == 6 || first == 6 && next == 3);
      if (evidence < .44f || margin < (rookOrPawn ? .09f : .022f)) {
        if (unread != null || previous != null && previous.playable()) return null;
        if (previous != null) {
          int cell = previous.imageFlipped ? 89 - f.square : f.square;
          if (previous.board[cell / 9][cell % 9] != ' ') return null;
        }
        unread = f;
        continue;
      }
      if (evidence < .65f || margin < .10f) review.set(f.square);
      quality += evidence;
      board[f.square / 9][f.square % 9] = SYMBOLS.charAt(f.side * 7 + first);
    }
    if (quality / (unread == null ? n : n - 1) < .715f) return null;
    Detector.Recognition result = Detector.oriented(board, review);
    if (unread == null) return result.playable() ? result : null;
    int cell = result.imageFlipped ? 89 - unread.square : unread.square;
    BitSet occupied = new BitSet(90), other = new BitSet(90);
    occupied.set(cell);
    Detector.Recognition filled = PalaceGenerals.complete(result, occupied,
        unread.side == 1 ? occupied : other, unread.side == 0 ? occupied : other);
    return filled != result && filled.playable() ? filled : null;
  }

  @Override
  public void close() throws OrtException {
    if (session != null) session.close();
  }
}
