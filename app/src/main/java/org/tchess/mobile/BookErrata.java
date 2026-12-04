package org.tchess.mobile;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;

/** Reads handwritten corrections immediately above first-rank discs in an old printed diagram. */
final class BookErrata implements AutoCloseable {
  private static final int SIDE = 48, AREA = SIDE * SIDE;
  private static final String MODEL = "ch_PP-OCRv3_rec_infer.onnx", PIECES = "kabnrcp";
  private static final String[] CHARACTERS = {"將将帥帅", "士仕", "象相", "马馬傌", "车車俥", "炮砲包", "卒兵"};
  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private String input;
  private int[] glyphClass;
  private OrtSession session;

  BookErrata(Context context, OrtEnvironment env, int threads) {
    this.context = context;
    this.env = env;
    this.threads = threads;
  }

  private void load() throws IOException, OrtException {
    if (session != null) return;
    File model = new File(context.getFilesDir(), MODEL);
    Detector.unpack(context, "model/" + MODEL, model);
    try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
      options.setIntraOpNumThreads(threads);
      options.setInterOpNumThreads(1);
      session = env.createSession(model.getPath(), options);
    }
    String alphabetText = session.getMetadata().getCustomMetadata().get("character");
    if (alphabetText == null || alphabetText.isEmpty()) {
      session.close();
      session = null;
      throw new IOException("Character alphabet missing from the recognition model");
    }
    String[] alphabet = alphabetText.split("\n");
    glyphClass = new int[alphabet.length + 2];
    Arrays.fill(glyphClass, -1);
    for (int k = 0; k < alphabet.length; k++)
      for (int j = 0; j < CHARACTERS.length; j++)
        if (alphabet[k].length() == 1 && CHARACTERS[j].contains(alphabet[k])) glyphClass[k + 1] = j;
    input = session.getInputNames().iterator().next();
  }

  Detector.Recognition read(Bitmap src, PrintedGrid grid, Detector.Recognition literal) {
    if (literal.playable() || literal.partial) return null;
    char[][] physical =
        literal.imageFlipped ? Position.rotate(literal.board) : Position.copy(literal.board);
    int misplaced = 0;
    for (int c = 0; c < 9; c++)
      if (physical[0][c] != ' '
          && !Position.canStand(physical[0][c], literal.imageFlipped ? 89 - c : c)) misplaced++;
    if (misplaced < 2) return null;
    int[] material = new int[128];
    BitSet changed = new BitSet(90);
    Boolean side = null;
    for (int c = 0; c < 9; c++) {
      char old = physical[0][c];
      if (old == ' ') continue;
      char type;
      try {
        type = annotation(src, grid, c);
      } catch (IOException | OrtException e) {
        Log.w("TChessRecognition", "Reading woodblock marginal corrections failed", e);
        return null;
      }
      if (type == ' ') continue;
      boolean red = Character.isUpperCase(old);
      char fresh = red ? Character.toUpperCase(type) : type;
      if (fresh == old) continue;
      if (side != null && side != red) return null;
      side = red;
      material[old]--;
      material[fresh]++;
      physical[0][c] = fresh;
      changed.set(c);
    }
    if (changed.cardinality() < 3) return null;
    for (int delta : material) if (delta != 0) return null;
    Detector.Recognition corrected = Detector.oriented(physical, changed);
    return corrected.playable() ? corrected : null;
  }

  private char annotation(Bitmap src, PrintedGrid grid, int col) throws IOException, OrtException {
    char center = annotationAt(src, grid, col, 0);
    if (center != ' ') return center;
    // On the outer rank the line fitter can follow either edge of a thick printed ruling.
    char upper = annotationAt(src, grid, col, .055f);
    char lower = annotationAt(src, grid, col, -.055f);
    return upper == ' ' ? lower : lower == ' ' || lower == upper ? upper : ' ';
  }

  private char annotationAt(Bitmap src, PrintedGrid grid, int col, float shift)
      throws IOException, OrtException {
    List<float[]> views = new ArrayList<>();
    for (float lower : new float[] {.43f, .40f, .36f, .31f}) {
      int left = Math.round(grid.x[col] - .30f * grid.dx),
          top = Math.round(grid.y[col] - (.74f + shift) * grid.dy);
      int width = Math.round(grid.x[col] + .30f * grid.dx) - left + 1;
      int height = Math.round(grid.y[col] - (lower + shift) * grid.dy) - top + 1;
      if (width < 7
          || height < 6
          || left < 0
          || top < 0
          || left + width > src.getWidth()
          || top + height > src.getHeight()) continue;
      int[] pixels = new int[width * height], levels = new int[width * height];
      src.getPixels(pixels, 0, width, left, top, width, height);
      for (int j = 0; j < pixels.length; j++) levels[j] = pixels[j] = pixels[j] >> 8 & 255;
      Arrays.sort(levels);
      int high = levels[(int) (.88f * levels.length)], low = levels[(int) (.06f * levels.length)];
      if (high - low < 36) continue;
      float[] ink = new float[pixels.length];
      int x1 = width, x2 = -1, y1 = height, y2 = -1, strokes = 0;
      for (int j = 0; j < ink.length; j++) {
        ink[j] = Math.max(0, Math.min(1, (high - pixels[j]) / (float) Math.max(45, high - low)));
        if (ink[j] > .46f) {
          int x = j % width, y = j / width;
          x1 = Math.min(x1, x);
          x2 = Math.max(x2, x);
          y1 = Math.min(y1, y);
          y2 = Math.max(y2, y);
          strokes++;
        }
      }
      if (x2 - x1 < .20f * grid.dy || y2 - y1 < .16f * grid.dy || strokes < .045f * pixels.length)
        continue;
      for (int pad : new int[] {2, 5}) {
        views.add(view(ink, width, height, x1, y1, x2, y2, pad));
        views.add(view(ink, width, height, 0, 0, width - 1, height - 1, pad));
      }
    }
    if (views.size() < 4) return ' ';
    load();
    float[] batch = new float[views.size() * 3 * AREA];
    for (int j = 0; j < views.size(); j++)
      for (int c = 0; c < 3; c++)
        System.arraycopy(views.get(j), 0, batch, (3 * j + c) * AREA, AREA);
    int[] votes = new int[PIECES.length()];
    float[] peaks = new float[PIECES.length()];
    try (OnnxTensor in =
            OnnxTensor.createTensor(
                env, FloatBuffer.wrap(batch), new long[] {views.size(), 3, SIDE, SIDE});
        OrtSession.Result out = session.run(Collections.singletonMap(input, in))) {
      float[][][] probs = (float[][][]) out.get(0).getValue();
      for (float[][] lines : probs) {
        float top = 0, rival = 0;
        int winner = -1;
        // CTC class zero is a blank. Compare every actual character, including non-chess words.
        float[] highest = new float[lines[0].length];
        for (float[] row : lines)
          for (int k = 1; k < row.length; k++) highest[k] = Math.max(highest[k], row[k]);
        for (int k = 1; k < highest.length; k++) {
          if (highest[k] > top) {
            rival = top;
            top = highest[k];
            winner = k;
          } else rival = Math.max(rival, highest[k]);
        }
        if (winner < 0
            || winner >= glyphClass.length
            || glyphClass[winner] < 0
            || top < .20f
            || top - rival < .035f) continue;
        int cls = glyphClass[winner];
        votes[cls]++;
        peaks[cls] = Math.max(peaks[cls], top);
      }
    }
    int best = 0;
    for (int i = 1; i < votes.length; i++) if (votes[i] > votes[best]) best = i;
    if (votes[best] < 2 || peaks[best] < .32f) return ' ';
    for (int i = 0; i < votes.length; i++) if (i != best && votes[i] != 0) return ' ';
    return PIECES.charAt(best);
  }

  private static float[] view(float[] ink, int w, int h, int x1, int y1, int x2, int y2, int pad) {
    float[] image = new float[AREA];
    Arrays.fill(image, 1f);
    int side = SIDE - 2 * pad;
    for (int y = 0; y < side; y++)
      for (int x = 0; x < side; x++) {
        float sx = Math.max(x1, Math.min(x2, x1 + (x + .5f) * (x2 - x1 + 1) / side - .5f));
        float sy = Math.max(y1, Math.min(y2, y1 + (y + .5f) * (y2 - y1 + 1) / side - .5f));
        int ix = (int) sx,
            iy = (int) sy,
            nx = Math.min(w - 1, ix + 1),
            ny = Math.min(h - 1, iy + 1);
        float fx = sx - ix, fy = sy - iy;
        float a = (1 - fx) * ink[iy * w + ix] + fx * ink[iy * w + nx],
            b = (1 - fx) * ink[ny * w + ix] + fx * ink[ny * w + nx];
        image[(y + pad) * SIDE + x + pad] = 1 - 2 * ((1 - fy) * a + fy * b);
      }
    return image;
  }

  @Override
  public void close() throws OrtException {
    if (session != null) session.close();
  }
}
