package org.cchess.mobile;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;

/**
 * Reads locally normalized woodblock intersections, including incomplete and reversed ink discs.
 */
final class AncientBookBoards implements AutoCloseable {
  private static final String MODEL = "book-glyphs-v1.onnx";
  private static final String PIECES = " kabrncpKABRNCP";
  private static final int SIDE = 32, AREA = SIDE * SIDE;
  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private final BookErrata errata;
  private OrtSession session;

  AncientBookBoards(Context context, OrtEnvironment env, int threads) {
    this.context = context;
    this.env = env;
    this.threads = threads;
    this.errata = new BookErrata(context, env, threads);
  }

  private OrtSession session() throws IOException, OrtException {
    if (session == null) {
      try (InputStream input = context.getAssets().open("model/book/" + MODEL);
          ByteArrayOutputStream data = new ByteArrayOutputStream();
          OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
        byte[] chunk = new byte[16384];
        int read;
        while ((read = input.read(chunk)) != -1) data.write(chunk, 0, read);
        options.setIntraOpNumThreads(threads);
        options.setInterOpNumThreads(1);
        session = env.createSession(data.toByteArray(), options);
      }
    }
    return session;
  }

  static boolean warmPaper(Bitmap src) {
    int missesLeft = 24 * 24 - (int) Math.ceil(24 * 24 * .88f);
    for (int y = 0; y < 24; y++)
      for (int x = 0; x < 24; x++) {
        int p = src.getPixel((2 * x + 1) * src.getWidth() / 48, (2 * y + 1) * src.getHeight() / 48);
        int g = p >> 8 & 255, rg = (p >> 16 & 255) - g, gb = g - (p & 255);
        if (rg > 2 && rg < 50 && gb > 3 && gb < 67 && rg < gb + 12) continue;
        if (--missesLeft < 0) return false;
      }
    return true;
  }

  private static int quantile(int[] hist, int rank) {
    for (int i = 0; i < hist.length; i++) if ((rank -= hist[i]) < 0) return i;
    return 255;
  }

  private static float[] tiles(Bitmap src, PrintedGrid grid) {
    float span = 1.44f * Math.min(grid.dx, grid.dy);
    float[] data = new float[90 * AREA];
    int[] rgb = new int[0], hist = new int[256];
    int[] col = new int[SIDE], next = new int[SIDE];
    float[] fraction = new float[SIDE];
    for (int i = 0; i < 90; i++) {
      float x0 = grid.x[i] - .5f * span, y0 = grid.y[i] - .5f * span;
      int left = Math.max(0, (int) Math.floor(x0)), top = Math.max(0, (int) Math.floor(y0));
      int right = Math.min(src.getWidth(), (int) Math.ceil(x0 + span) + 1);
      int bottom = Math.min(src.getHeight(), (int) Math.ceil(y0 + span) + 1);
      int w = right - left, h = bottom - top;
      if (w <= 0 || h <= 0) continue;
      if (rgb.length < w * h) rgb = new int[w * h];
      Arrays.fill(hist, 0);
      src.getPixels(rgb, 0, w, left, top, w, h);
      int off = AREA * i;
      for (int x = 0; x < SIDE; x++) {
        float sx = Math.max(0, Math.min(w - 1, x0 - left + span * x / (SIDE - 1)));
        col[x] = (int) sx;
        next[x] = Math.min(w - 1, col[x] + 1);
        fraction[x] = sx - col[x];
      }
      for (int y = 0; y < SIDE; y++) {
        float sy = Math.max(0, Math.min(h - 1, y0 - top + span * y / (SIDE - 1)));
        int iy = (int) sy, yy = Math.min(h - 1, iy + 1);
        float fy = sy - iy;
        for (int x = 0; x < SIDE; x++) {
          int ix = col[x], xx = next[x];
          float fx = fraction[x];
          float a = (1 - fx) * (rgb[iy * w + ix] >> 8 & 255) + fx * (rgb[iy * w + xx] >> 8 & 255);
          float b = (1 - fx) * (rgb[yy * w + ix] >> 8 & 255) + fx * (rgb[yy * w + xx] >> 8 & 255);
          int value = Math.round((1 - fy) * a + fy * b);
          data[off + y * SIDE + x] = value;
          hist[value]++;
        }
      }
      int high = quantile(hist, (int) (.89 * AREA)), low = quantile(hist, (int) (.035 * AREA));
      float scale = 1f / Math.max(58, high - low);
      for (int j = 0; j < AREA; j++)
        data[off + j] = Math.max(0, Math.min(1, (high - data[off + j]) * scale));
    }
    return data;
  }

  Detector.Recognition refine(Bitmap src, PrintedGrid grid, Detector.Recognition base) {
    if (base == null || base.partial) return base;
    return read(src, grid, base);
  }

  // The caller has located the other half of a warm-paper spread. Require all squares in
  // this fitted panel to have strong evidence before offering a second position.
  Detector.Recognition readPanel(Bitmap src, PrintedGrid grid) {
    return read(src, grid, null);
  }

  private Detector.Recognition read(Bitmap src, PrintedGrid grid, Detector.Recognition base) {
    if (grid == null || grid.dx < grid.dy || grid.dx > 1.7f * grid.dy || !warmPaper(src))
      return base;
    PrintedGrid aligned = grid.alignBookRiver(src);
    float[] data = tiles(src, aligned);
    try (OnnxTensor in =
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), new long[] {90, 1, SIDE, SIDE});
        OrtSession.Result output = session().run(Collections.singletonMap("glyphs", in))) {
      float[][] scores = (float[][]) output.get(0).getValue();
      char[] glyphs = new char[90];
      float[] probabilities = new float[90];
      for (int i = 0; i < 90; i++) {
        int best = 0;
        for (int k = 1; k < scores[i].length; k++) if (scores[i][k] > scores[i][best]) best = k;
        float sum = 0;
        for (float v : scores[i]) sum += (float) Math.exp(v - scores[i][best]);
        glyphs[i] = PIECES.charAt(best);
        probabilities[i] = 1f / sum;
      }
      if (base == null) return panel(glyphs, probabilities);
      Detector.Recognition literal = reconcile(base, glyphs, probabilities, grid != aligned);
      if (!literal.playable()) literal.bookCorrection = errata.read(src, aligned, literal);
      return literal;
    } catch (IOException | OrtException e) {
      Log.w("TChessRecognition", "Woodblock glyph verification failed", e);
      return base;
    }
  }

  private static Detector.Recognition panel(char[] glyphs, float[] probabilities) {
    char[][] board = Position.empty();
    BitSet review = new BitSet(90);
    int red = -1, black = -1, occupied = 0;
    for (int i = 0; i < 90; i++) {
      float probability = probabilities[i];
      if (probability < .80f) return null;
      char glyph = glyphs[i];
      if (glyph == ' ') continue;
      if (probability < .93f) review.set(i);
      if (glyph == 'K') red = i;
      if (glyph == 'k') black = i;
      occupied++;
      board[i / 9][i % 9] = glyph;
    }
    if (occupied < 4
        || !opposingPalaces(red, black)
        || probabilities[red] < .90f
        || probabilities[black] < .90f) return null;
    Detector.Recognition result = Detector.oriented(board, review);
    return result.playable() ? result : null;
  }

  private static Detector.Recognition reconcile(
      Detector.Recognition base, char[] glyphs, float[] probabilities, boolean realigned) {
    char[][] board = base.imageFlipped ? Position.rotate(base.board) : Position.copy(base.board);
    BitSet review = new BitSet(90), changed = new BitSet(90);
    int shared = 0, red = -1, black = -1;
    for (int i = 0; i < 90; i++) {
      if (base.review.get(base.imageFlipped ? 89 - i : i)) review.set(i);
      float probability = probabilities[i];
      char predicted = glyphs[i], prior = board[i / 9][i % 9];
      if (probability < .80f) continue;
      if (predicted == 'K') red = i;
      if (predicted == 'k') black = i;
      if (predicted == prior) {
        if (prior != ' ') shared++;
        continue;
      }
      // A shifted river can place an old piece over an empty cell. Off a corrected grid,
      // leave disputed absences to the existing reader, which also sees the circular rims.
      if (predicted == ' ' && (!realigned || probability < .90f)) continue;
      changed.set(i);
      board[i / 9][i % 9] = predicted;
    }
    if (changed.isEmpty() || shared < 2 || !opposingPalaces(red, black)) return base;
    review.or(changed);
    Detector.Recognition result = Detector.oriented(board, review);
    for (int i = 0; i < 90; i++) {
      char p = result.board[i / 9][i % 9];
      if (p != ' ' && !Position.canStand(p, i)) result.review.set(i);
    }
    return result;
  }

  private static boolean opposingPalaces(int red, int black) {
    return red >= 0
        && black >= 0
        && red % 9 >= 3
        && red % 9 <= 5
        && black % 9 >= 3
        && black % 9 <= 5
        && ((red / 9 <= 2 && black / 9 >= 7) || (red / 9 >= 7 && black / 9 <= 2));
  }

  @Override
  public void close() throws OrtException {
    try {
      if (session != null) session.close();
    } finally {
      errata.close();
    }
  }
}
