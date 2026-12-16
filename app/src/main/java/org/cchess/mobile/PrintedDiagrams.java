package org.cchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.io.File;
import java.nio.FloatBuffer;
import java.util.*;

/** Reads historical prints, monochrome diagrams, pictograms and sepia game sprites offline. */
final class PrintedDiagrams implements AutoCloseable {
  private static final String MODEL = "printed-pieces-v1.onnx";
  private static final String SYMBOLS = ".kabrncpKABRNCP";
  private static final int SIDE = 40, AREA = SIDE * SIDE, CLASSES = 61;
  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private final EngravedGlyphs engraved;
  private final DiagramGlyphs diagramGlyphs;
  private final AncientBookBoards book;
  private OrtSession session;

  PrintedDiagrams(Context context, OrtEnvironment env, int threads) {
    this.context = context;
    this.env = env;
    this.threads = threads;
    this.engraved = new EngravedGlyphs(context, env, threads);
    this.diagramGlyphs = new DiagramGlyphs(context, env, threads);
    this.book = new AncientBookBoards(context, env, threads);
  }

  private OrtSession session() throws Exception {
    if (session == null) {
      File model = new File(context.getFilesDir(), MODEL);
      Detector.unpack(context, "model/" + MODEL, model);
      try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
        options.setIntraOpNumThreads(threads);
        session = env.createSession(model.getPath(), options);
      }
    }
    return session;
  }

  /** Returns a coarse paper/diagram coverage fraction using the entire image, including margins. */
  static float paper(Bitmap src) {
    int paper = 0, w = src.getWidth();
    int[] row = new int[w];
    for (int y = 0; y < 32; y++) {
      src.getPixels(row, 0, w, 0, (2 * y + 1) * src.getHeight() / 64, w, 1);
      for (int x = 0; x < 32; x++) {
        int p = row[(2 * x + 1) * w / 64];
        int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
        if (g > 125 && r >= g - 12 && r - g < 85 && g >= b - 15 && g - b < 85) paper++;
      }
    }
    return paper / 1024f;
  }

  Detector.Recognition read(Bitmap src) throws Exception {
    float paper = paper(src);
    if (paper < .44f) return null;
    int w = src.getWidth(), h = src.getHeight();
    Detector.Recognition whole = region(src, new Rect(0, 0, w, h));
    if (whole != null) return whole;
    if (paper < .73f || Math.min(w, h) < 200) return null;
    boolean horizontal = w >= 1.05f * h, vertical = h >= w * 1.32f;
    if (!horizontal && !vertical) return null;
    Rect a = horizontal ? new Rect(0, 0, w / 2, h) : new Rect(0, 0, w, h / 2);
    Rect b = horizontal ? new Rect(w / 2, 0, w, h) : new Rect(0, h / 2, w, h);
    Detector.Recognition first = region(src, a), second = region(src, b);
    if (horizontal && a.height() > 1.4f * a.width()
        && (first == null || second == null) && AncientBookBoards.warmPaper(src)) {
      // Commentary and page frames above a woodblock can dominate the full-page projections.
      // Search the illustration area in each missing leaf before returning a one-board result.
      if (first == null) first = illustratedLeaf(src, a, second != null);
      if (second == null) second = illustratedLeaf(src, b, first != null);
    }
    if (first == null) return second;
    if (second != null) {
      first.alternative = second;
      first.sideBySide = horizontal;
    }
    return first;
  }

  private Detector.Recognition illustratedLeaf(Bitmap src, Rect leaf, boolean paired)
      throws Exception {
    if (paired) {
      Rect illustration = new Rect(leaf.left, leaf.top + Math.round(.45f * leaf.height()),
          leaf.right, leaf.bottom);
      PrintedGrid grid = PrintedGrid.fit(src, illustration);
      if (grid != null) {
        Detector.Recognition read = book.readPanel(src, grid);
        if (read != null) return read;
      }
    }
    return region(src, new Rect(leaf.left, leaf.top + Math.round(.4f * leaf.height()),
        leaf.right, leaf.bottom));
  }

  /** Robust black and white points for grey ink on pale paper, measured inside the board. */
  static final class ScanLevels {
    private final int ink, paper;

    private ScanLevels(int ink, int paper) {
      this.ink = ink;
      this.paper = paper;
    }

    static ScanLevels estimate(float[] tiles) {
      int[] histogram = new int[256];
      int samples = 0, coloured = 0;
      // Sample across the 40x40 tiles. A single red disc is enough to keep the colour path.
      int stride = 13, colourLimit = 90 * AREA / stride / 500;
      for (int i = 0; i < 90; i++) {
        int start = 3 * i * AREA;
        for (int p = start; p < start + AREA; p += stride) {
          int g = Math.round(255 * tiles[p + AREA]);
          if (Math.abs(255 * tiles[p] - g) > 12 || Math.abs(255 * tiles[p + 2 * AREA] - g) > 12) {
            if (++coloured > colourLimit) return null;
          }
          histogram[g]++;
          samples++;
        }
      }
      // The 1st and 90th percentiles ignore isolated shadows and paper highlights.
      int ink = 0, paper = 255;
      for (int count = 0; count + histogram[ink] < samples / 100; ink++) count += histogram[ink];
      for (int count = 0; count + histogram[paper] < samples / 10; paper--) count += histogram[paper];
      if (ink <= 85 || paper < 180 || paper - ink < 90) return null;
      return new ScanLevels(ink, paper);
    }

    void stretch(float[] tiles, int black, int white) {
      float gain = (white - black) / (float) (paper - ink);
      for (int i = 0; i < tiles.length; i++) {
        float value = (black + (255 * tiles[i] - ink) * gain) / 255;
        tiles[i] = Math.min(1, Math.max(0, value));
      }
    }
  }

  private Detector.Recognition region(Bitmap src, Rect bounds) throws Exception {
    PrintedGrid grid = PrintedGrid.fit(src, bounds);
    if (grid == null || grid.dx / grid.dy < .55f || grid.dx / grid.dy > 2.15f) return null;
    float[] input = tiles(src, grid);
    ScanLevels levels = ScanLevels.estimate(input);
    // The printed-piece network expects the full contrast of a black and white diagram.
    float[] modelInput = input;
    if (levels != null) {
      modelInput = input.clone();
      levels.stretch(modelInput, 0, 255);
    }
    float[] raw = forward(modelInput);
    // The two armies on woodcuts can have opposite letter orientations. Read in both directions
    // and balance the pale ink against the local page colour before combining their evidence.
    boolean woodcut = woodcutEvidence(raw);
    if (woodcut) {
      float[] flipped = new float[modelInput.length];
      reverse(modelInput, flipped);
      float[] reversed = forward(flipped), normalized = ink(modelInput);
      float[] enhanced = forward(normalized);
      reverse(normalized, flipped);
      float[] back = forward(flipped);
      for (int j = 0; j < raw.length; j++)
        raw[j] = .32f * (raw[j] + reversed[j]) + .18f * (enhanced[j] + back[j]);
    }
    Detector.Recognition base = decode(raw);
    float[] regular = tiles(src, grid.regularDiagram());
    if (levels != null) {
      // Preserve antialiasing at the rims. Clipped grid markings can resemble circles.
      levels.stretch(regular, 40, 235);
      levels.stretch(input, 40, 235);
    }
    Detector.Recognition diagram = diagramGlyphs.read(regular, base);
    if (diagram == null) diagram = diagramGlyphs.read(input, base);
    if (diagram != null) base = diagram;
    else if (base != null && woodcut) base = engraved.refine(src, grid, base, modelInput);
    Detector.Recognition reading = book.refine(src, grid, base);
    if (reading != null) reading.sourceGrid = grid;
    return reading;
  }

  private float[] forward(float[] input) throws Exception {
    OrtSession ort = session();
    try (OnnxTensor tensor =
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[] {90, 3, SIDE, SIDE});
        OrtSession.Result result = ort.run(Collections.singletonMap("tiles", tensor))) {
      FloatBuffer output = ((OnnxTensor) result.get(0)).getFloatBuffer();
      float[] probabilities = new float[90 * CLASSES];
      output.get(probabilities);
      return probabilities;
    }
  }

  private static boolean woodcutEvidence(float[] raw) {
    int pieces = 0, paper = 0;
    for (int j = 0; j < 90; j++) {
      int off = j * CLASSES, best = 0;
      for (int k = 1; k < CLASSES; k++) if (raw[off + k] > raw[off + best]) best = k;
      if (best > 0 && best <= 15) {
        paper++;
        if (best > 1) pieces++;
      }
    }
    return paper >= 25 && pieces >= 2;
  }

  private static void reverse(float[] data, float[] out) {
    for (int i = 0; i < data.length; i += AREA)
      for (int j = 0; j < AREA; j++) out[i + j] = data[i + AREA - 1 - j];
  }

  private static float[] ink(float[] input) {
    float[] out = new float[input.length], lum = new float[AREA];
    for (int i = 0; i < 90; i++) {
      int off = i * 3 * AREA;
      System.arraycopy(input, off + AREA, lum, 0, AREA);
      Arrays.sort(lum);
      float paper = lum[(int) (.87f * AREA)], dark = lum[(int) (.04f * AREA)];
      float gain = Math.min(4.2f, Math.max(.6f, (111 / 255f) / Math.max(18 / 255f, paper - dark)));
      for (int j = 0; j < AREA; j++)
        out[off + j] =
            Math.max(0, Math.min(1, (input[off + AREA + j] - paper) * gain + 188 / 255f));
      System.arraycopy(out, off, out, off + AREA, AREA);
      System.arraycopy(out, off, out, off + 2 * AREA, AREA);
    }
    return out;
  }

  static Detector.Recognition decode(float[] data) {
    float[] support = new float[4], mass = new float[4];
    for (int j = 0; j < 90; j++) {
      int off = j * CLASSES;
      float largest = data[off], sum = 0;
      for (int k = 1; k < CLASSES; k++) largest = Math.max(largest, data[off + k]);
      for (int k = 0; k < CLASSES; k++) {
        data[off + k] = (float) Math.exp(data[off + k] - largest);
        sum += data[off + k];
      }
      for (int k = 0; k < CLASSES; k++) data[off + k] /= sum;
      for (int s = 0; s < 4; s++) {
        int p = off + 1 + s * 15;
        float best = 0;
        mass[s] += data[p];
        for (int k = 1; k < 15; k++) {
          best = Math.max(best, data[p + k]);
          mass[s] += data[p + k];
        }
        support[s] += best;
      }
    }
    int style = 0;
    for (int s = 1; s < 4; s++) if (support[s] > support[style]) style = s;
    if (mass[style] < 90 * (style == 0 ? .43f : .73f)
        || support[style] < (style == 0 ? 2.6f : 1.7f)) return null;
    char[][] board = Position.empty();
    BitSet review = new BitSet(90);
    int strong = 0, kings = 0, strongKinds = 0;
    int[] generals = {-1, -1};
    boolean gamePrint = style == 0 || style == 3;
    if (gamePrint) {
      // A trusted king in one palace identifies the home ranks of both armies.
      for (int j = 0; j < 90; j++) {
        if (j % 9 < 3 || j % 9 > 5 || j / 9 > 2 && j / 9 < 7) continue;
        for (int side = 0; side < 2; side++) {
          int k = 1 + side * 7, off = 1 + 15 * style + k, prev = generals[side];
          if (data[j * CLASSES + off] > .60f
              && (prev < 0 || data[j * CLASSES + off] > data[prev * CLASSES + off]))
            generals[side] = j;
        }
      }
    }
    int top = -1;
    for (int side = 0; side < 2; side++)
      if (generals[side] >= 0) {
        int guess = generals[side] / 9 < 3 ? side : 1 - side;
        if (top >= 0 && top != guess) {
          top = -1;
          break;
        }
        top = guess;
      }
    for (int j = 0; j < 90; j++) {
      int off = j * CLASSES + 1 + 15 * style, k = 0;
      for (int t = 1; t < 15; t++) if (data[off + t] > data[off + k]) k = t;
      float prob = data[off + k];
      float threshold = .35f;
      if (gamePrint && k != 0 && prob > threshold && !fits(SYMBOLS.charAt(k), j, top, generals)) {
        review.set(j);
        int choice = 0;
        for (int t = 1; t < 15; t++)
          if (data[off + t] > data[off + choice] && fits(SYMBOLS.charAt(t), j, top, generals))
            choice = t;
        // Use the runner-up only when the image itself also supports that reading.
        k = choice;
        prob = data[off + k];
        threshold = .065f;
      }
      if (k != 0 && prob > threshold) {
        char piece = SYMBOLS.charAt(k);
        board[j / 9][j % 9] = piece;
        if (prob >= .78f) {
          strong++;
          strongKinds |= 1 << k;
        }
        if (Character.toLowerCase(piece) == 'k'
            && j % 9 >= 3
            && j % 9 <= 5
            && (j / 9 < 3 || j / 9 > 6)) kings++;
      }
      if (prob < .78f) review.set(j);
    }
    // Western lessons can illustrate a tactic without either king. For woodblock prints a
    // recognisable palace piece is useful evidence against paper texture or a decorative grid.
    if (strong < 2
        || style == 0 && kings == 0
        || strongKinds == (1 << 1)
        || strongKinds == (1 << 8)) return null;
    Detector.markDuplicateGenerals(board, review);
    Detector.Recognition raw = Detector.oriented(board, review);
    if (raw.legalTurns != 0) return raw;
    float[][] candidates = new float[90][15];
    for (int i = 0; i < 90; i++) {
      System.arraycopy(data, i * CLASSES + 1 + style * 15, candidates[i], 0, 15);
      candidates[i][0] += data[i * CLASSES];
    }
    Detector.Recognition reading = LayoutCandidates.resolve(candidates, raw);
    return LayoutCandidates.completeUnreadDisc(candidates, null, reading);
  }

  private static boolean fits(char piece, int square, int top, int[] generals) {
    int side = Character.isUpperCase(piece) ? 1 : 0, col = square % 9, row = square / 9;
    char type = Character.toLowerCase(piece);
    if (type == 'k'
        && (col < 3
            || col > 5
            || row > 2 && row < 7
            || generals[side] >= 0 && square != generals[side])) return false;
    if (top < 0) return true;
    int home = side == top ? row : 9 - row;
    switch (type) {
      case 'k':
        return home <= 2;
      case 'a':
        return home <= 2 && col >= 3 && col <= 5 && (col + home) % 2 == 1;
      case 'b':
        return Position.elephantPoint(col, home);
      case 'p':
        return home >= 5 || home >= 3 && col % 2 == 0;
      default:
        return true;
    }
  }

  static float[] tiles(Bitmap src, PrintedGrid g) {
    float xmin = Float.MAX_VALUE, xmax = -1, ymin = Float.MAX_VALUE, ymax = -1;
    for (int i = 0; i < 90; i++) {
      xmin = Math.min(xmin, g.x[i]);
      xmax = Math.max(xmax, g.x[i]);
      ymin = Math.min(ymin, g.y[i]);
      ymax = Math.max(ymax, g.y[i]);
    }
    int left = Math.max(0, (int) Math.floor(xmin - g.dx * .53f) - 1),
        top = Math.max(0, (int) Math.floor(ymin - g.dy * .53f) - 1);
    int right = Math.min(src.getWidth(), (int) Math.ceil(xmax + g.dx * .53f) + 2),
        bottom = Math.min(src.getHeight(), (int) Math.ceil(ymax + g.dy * .53f) + 2);
    int w = right - left, h = bottom - top;
    int[] pixels = new int[w * h];
    src.getPixels(pixels, 0, w, left, top, w, h);
    float[] result = new float[90 * AREA * 3];
    int[] col = new int[SIDE], next = new int[SIDE];
    float[] fraction = new float[SIDE];
    for (int j = 0; j < 90; j++) {
      // Every row of this tile uses exactly the same horizontal interpolation.
      for (int u = 0; u < SIDE; u++) {
        float x = Math.max(0,
            Math.min(w - 1, g.x[j] - left + (u / (float) (SIDE - 1) - .5f) * 1.04f * g.dx));
        col[u] = (int) x;
        next[u] = Math.min(w - 1, col[u] + 1);
        fraction[u] = x - col[u];
      }
      for (int v = 0; v < SIDE; v++) {
        float y =
            Math.max(
                0, Math.min(h - 1, g.y[j] - top + (v / (float) (SIDE - 1) - .5f) * 1.04f * g.dy));
        int iy = (int) y, y1 = Math.min(h - 1, iy + 1);
        float fy = y - iy;
        for (int u = 0; u < SIDE; u++) {
          int ix = col[u], x1 = next[u];
          float fx = fraction[u];
          int ul = pixels[iy * w + ix],
              ur = pixels[iy * w + x1],
              ll = pixels[y1 * w + ix],
              lr = pixels[y1 * w + x1];
          for (int c = 0; c < 3; c++) {
            int shift = 16 - c * 8;
            float a = (ul >> shift & 255) * (1 - fx) + (ur >> shift & 255) * fx,
                b = (ll >> shift & 255) * (1 - fx) + (lr >> shift & 255) * fx;
            result[(j * 3 + c) * AREA + v * SIDE + u] = (a * (1 - fy) + b * fy) / 255f;
          }
        }
      }
    }
    return result;
  }

  @Override
  public void close() throws OrtException {
    try {
      if (session != null) session.close();
    } finally {
      try {
        engraved.close();
      } finally {
        try {
          diagramGlyphs.close();
        } finally {
          book.close();
        }
      }
    }
  }
}
