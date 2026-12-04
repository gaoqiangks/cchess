package org.tchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.*;
import java.io.File;
import java.nio.FloatBuffer;
import java.util.*;

/**
 * Offline character recognition on the faces of photographed discs, whose rotations are
 * independent.
 */
final class RotatedPieces implements AutoCloseable {
  private static final int FACE = 112, SIDE = 48, BATCH = 12;
  private static final String MODEL = "ch_PP-OCRv3_rec_infer.onnx";
  private static final String TYPES = "nrcpkab";
  private static final String[] GLYPHS = {"馬马傌", "車车俥", "炮砲包", "卒兵", "將将帥帅", "士仕", "象相"};
  private final OrtEnvironment env;
  private final OrtSession session;
  private final String input;
  private final int[][] indices = new int[GLYPHS.length][];

  RotatedPieces(Context ctx, OrtEnvironment env, int threads) throws Exception {
    this.env = env;
    File model = new File(ctx.getFilesDir(), MODEL);
    Detector.unpack(ctx, "model/" + MODEL, model);
    try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
      opts.setIntraOpNumThreads(threads);
      session = env.createSession(model.getPath(), opts);
    }
    try {
      input = session.getInputNames().iterator().next();
      List<String> alphabet =
          Arrays.asList(session.getMetadata().getCustomMetadata().get("character").split("\n"));
      for (int k = 0; k < GLYPHS.length; k++) {
        ArrayList<Integer> group = new ArrayList<>();
        for (char c : GLYPHS[k].toCharArray()) {
          int index = alphabet.indexOf(String.valueOf(c));
          if (index >= 0) group.add(index + 1); // CTC index zero is blank.
        }
        if (group.isEmpty()) throw new IllegalStateException("识字模型缺少棋子字形");
        indices[k] = new int[group.size()];
        for (int j = 0; j < group.size(); j++) indices[k][j] = group.get(j);
      }
    } catch (Exception ex) {
      session.close();
      throw ex;
    }
  }

  char[][] read(Bitmap image, Detector.Box[] disks, BitSet review) throws OrtException {
    char[][] board = Position.empty();
    int redKing = -1, blackKing = -1;
    for (int i = 0; i < 90; i++) {
      Detector.Box disk = disks[i];
      if (disk == null) continue;
      Face face = new Face(image, disk, 1);
      float[] scores = face.ink == null ? new float[TYPES.length()] : classify(face.ink);
      int best = 0;
      float second = 0;
      for (int j = 1; j < scores.length; j++) {
        if (scores[j] > scores[best]) {
          second = scores[best];
          best = j;
        } else second = Math.max(second, scores[j]);
      }
      char piece = TYPES.charAt(best);
      char prior = Character.toLowerCase(disk.piece);
      boolean weak = scores[best] < .12f || scores[best] < second * 1.5f;
      if (weak && face.ink != null && scores[best] >= .055f && scores[best] > second * 1.8f) {
        // Faint ink can blend into a textured face. Require the same winner after removing the
        // lighter fringes before using a weak reading without a detector hint.
        float[] core = face.ink.clone();
        for (int j = 0; j < core.length; j++)
          core[j] = Math.max(0, Math.min(1, (core[j] - .35f) / .5f));
        float[] extra = classify(core);
        float rival = 0;
        for (int j = 0; j < extra.length; j++) if (j != best) rival = Math.max(rival, extra[j]);
        if (extra[best] >= .055f && extra[best] > rival * 1.8f) weak = false;
      }
      if (weak && prior == '?' && face.ink != null) {
        // The estimated rim can include a shadow. Verify the glyph at two neighbouring crop sizes.
        int[] votes = new int[scores.length];
        votes[best]++;
        float[] sum = scores.clone();
        for (float scale : new float[] {.90f, 1.10f}) {
          Face alternate = new Face(image, disk, scale);
          if (alternate.ink == null) continue;
          float[] extra = classify(alternate.ink);
          int top = 0;
          for (int j = 0; j < extra.length; j++) {
            sum[j] += extra[j];
            if (extra[j] > extra[top]) top = j;
          }
          if (extra[top] > .05f) votes[top]++;
        }
        int top = 0;
        for (int j = 1; j < sum.length; j++) if (sum[j] > sum[top]) top = j;
        float next = 0;
        for (int j = 0; j < sum.length; j++) if (j != top) next = Math.max(next, sum[j]);
        if (votes[top] >= 2 && sum[top] > .20f && sum[top] > 1.65f * next) {
          best = top;
          piece = TYPES.charAt(best);
          weak = false;
        }
      }
      if (weak && prior != '?') piece = prior;
      else if (weak) {
        review.set(i);
        continue;
      }
      if (scores[best] < .55f || prior != '?' && prior != piece) review.set(i);
      boolean red = face.redBias > 16;
      if (disk.piece != '?' && (weak || Math.abs(face.redBias - 16) < 4))
        red = Character.isUpperCase(disk.piece);
      piece = red ? Character.toUpperCase(piece) : piece;
      board[i / 9][i % 9] = piece;
      if (Character.toLowerCase(piece) == 'k') {
        if (i % 9 < 3 || i % 9 > 5 || i / 9 > 2 && i / 9 < 7) return null;
        if (red) {
          if (redKing >= 0) return null;
          redKing = i;
        } else {
          if (blackKing >= 0) return null;
          blackKing = i;
        }
      }
    }
    return redKing >= 0 && blackKing >= 0 && Math.abs(redKing / 9 - blackKing / 9) >= 5
        ? board
        : null;
  }

  void alternatives(Bitmap image, Detector.Box disk, char color, float[] evidence)
      throws OrtException {
    float[] accumulated = new float[TYPES.length()];
    int samples = 0;
    for (float scale : new float[] {1f, .88f, 1.12f}) {
      Face face = new Face(image, disk, scale);
      if (face.ink == null) continue;
      float[] scores = classify(face.ink);
      for (int k = 0; k < scores.length; k++) accumulated[k] += scores[k];
      samples++;
    }
    if (samples == 0) return;
    float peak = 0;
    for (float v : accumulated) peak = Math.max(peak, v / samples);
    if (peak < .065f) return;
    for (int k = 0; k < TYPES.length(); k++) {
      char p = TYPES.charAt(k);
      if (Character.isUpperCase(color)) p = Character.toUpperCase(p);
      int idx = LayoutCandidates.LABELS.indexOf(p);
      evidence[idx] = Math.max(evidence[idx], accumulated[k] / samples);
    }
  }

  private float[] classify(float[] ink) throws OrtException {
    float[] scores = new float[TYPES.length()];
    float[] tensor = new float[BATCH * 3 * SIDE * SIDE], turn = new float[FACE * FACE];
    for (int row = 0; row < 72; row += BATCH) {
      for (int j = 0; j < BATCH; j += 2) {
        double angle = Math.toRadians((row + j) * 5), cs = Math.cos(angle), sn = Math.sin(angle);
        float middle = (FACE - 1) * .5f;
        int left = FACE, top = FACE, right = -1, bottom = -1;
        for (int y = 0; y < FACE; y++)
          for (int x = 0; x < FACE; x++) {
            float v =
                sample(
                    ink,
                    (float) (middle + (x - middle) * cs - (y - middle) * sn),
                    (float) (middle + (x - middle) * sn + (y - middle) * cs));
            turn[y * FACE + x] = v;
            if (v >= .39f) {
              left = Math.min(left, x);
              right = Math.max(right, x);
              top = Math.min(top, y);
              bottom = Math.max(bottom, y);
            }
          }
        for (int pad = 0; pad < 2; pad++) {
          int span = pad == 0 ? 34 : 42,
              start = (SIDE - span) / 2,
              offset = (j + pad) * 3 * SIDE * SIDE;
          Arrays.fill(tensor, offset, offset + SIDE * SIDE, 1);
          if (right >= left && bottom >= top)
            for (int y = 0; y < span; y++)
              for (int x = 0; x < span; x++) {
                float px = left + (x + .5f) * (right - left + 1) / span - .5f,
                    py = top + (y + .5f) * (bottom - top + 1) / span - .5f;
                tensor[offset + (y + start) * SIDE + x + start] = 1 - 2 * sample(turn, px, py);
              }
          for (int c = 1; c < 3; c++)
            System.arraycopy(tensor, offset, tensor, offset + c * SIDE * SIDE, SIDE * SIDE);
        }
      }
      try (OnnxTensor t =
              OnnxTensor.createTensor(
                  env, FloatBuffer.wrap(tensor), new long[] {BATCH, 3, SIDE, SIDE});
          OrtSession.Result result = session.run(Collections.singletonMap(input, t))) {
        OnnxTensor out = (OnnxTensor) result.get(0);
        long[] shape = out.getInfo().getShape();
        FloatBuffer data = out.getFloatBuffer();
        for (int base = 0; base < data.limit(); base += (int) shape[2])
          for (int k = 0; k < indices.length; k++)
            for (int idx : indices[k]) scores[k] = Math.max(scores[k], data.get(base + idx));
      }
    }
    return scores;
  }

  private static float sample(float[] values, float x, float y) {
    if (x < 0 || y < 0 || x >= FACE - 1 || y >= FACE - 1) return 0;
    int ix = (int) x, iy = (int) y, i = iy * FACE + ix;
    float fx = x - ix, fy = y - iy;
    return (1 - fy) * (values[i] * (1 - fx) + values[i + 1] * fx)
        + fy * (values[i + FACE] * (1 - fx) + values[i + FACE + 1] * fx);
  }

  private static final class Face {
    final float[] ink;
    final float redBias;

    Face(Bitmap original, Detector.Box disk, float scale) {
      Bitmap square = Bitmap.createBitmap(FACE, FACE, Bitmap.Config.ARGB_8888);
      int n = FACE * FACE;
      int[] pixels = new int[n];
      try {
        Matrix matrix = new Matrix();
        float sx = FACE / (1.22f * disk.w * scale), sy = FACE / (1.22f * disk.h * scale);
        matrix.setScale(sx, sy);
        matrix.postTranslate(FACE * .5f - disk.cx * sx, FACE * .5f - disk.cy * sy);
        new Canvas(square).drawBitmap(original, matrix, new Paint(Paint.FILTER_BITMAP_FLAG));
        square.getPixels(pixels, 0, FACE, 0, 0, FACE, FACE);
      } finally {
        square.recycle();
      }
      int[] g = new int[n], diff = new int[n], hist = new int[256];
      for (int i = 0; i < n; i++) g[i] = Color.green(pixels[i]);
      int[] bg = g;
      // Close the dark strokes to estimate the local colour of the bare piece face.
      for (int pass = 0; pass < 4; pass++) bg = extrema(bg, pass % 2 == 0, pass < 2);
      int count = 0;
      for (int i = 0; i < n; i++) {
        float x = i % FACE - (FACE - 1) * .5f, y = i / FACE - (FACE - 1) * .5f;
        if (x * x + y * y > FACE * FACE * .31f * .31f) {
          diff[i] = -1;
          continue;
        }
        diff[i] = Math.max(0, bg[i] - g[i]);
        hist[diff[i]]++;
        count++;
      }
      int contrast = percentile(hist, count, .96);
      if (contrast < 8) {
        ink = null;
        redBias = 0;
        return;
      }
      ink = new float[n];
      int[][] rgb = new int[4][256];
      int fore = 0, back = 0;
      for (int i = 0; i < n; i++)
        if (diff[i] >= 0) {
          float v = Math.max(0, Math.min(1, (diff[i] / (float) contrast - .14f) / .76f));
          ink[i] = v;
          if (v > .67f) {
            rgb[0][Color.red(pixels[i])]++;
            rgb[1][g[i]]++;
            fore++;
          }
          if (v < .13f) {
            rgb[2][Color.red(pixels[i])]++;
            rgb[3][g[i]]++;
            back++;
          }
        }
      redBias =
          percentile(rgb[0], fore, .5)
                  * percentile(rgb[3], back, .5)
                  / (float) Math.max(1, percentile(rgb[2], back, .5))
              - percentile(rgb[1], fore, .5);
    }
  }

  private static int percentile(int[] histogram, int n, double fraction) {
    int target = (int) Math.ceil(n * fraction), sum = 0;
    for (int i = 0; i < histogram.length; i++) {
      sum += histogram[i];
      if (sum >= target) return i;
    }
    return 255;
  }

  private static int[] extrema(int[] a, boolean horizontal, boolean max) {
    int[] out = new int[a.length];
    int stride = horizontal ? 1 : FACE;
    for (int i = 0; i < a.length; i++) {
      int p = horizontal ? i % FACE : i / FACE, v = a[i];
      for (int k = Math.max(-11, -p); k <= Math.min(11, FACE - 1 - p); k++)
        v = max ? Math.max(v, a[i + k * stride]) : Math.min(v, a[i + k * stride]);
      out[i] = v;
    }
    return out;
  }

  @Override
  public void close() throws OrtException {
    session.close();
  }
}
