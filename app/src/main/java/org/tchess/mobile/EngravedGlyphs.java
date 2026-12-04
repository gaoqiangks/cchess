package org.tchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.Bitmap;
import java.io.File;
import java.nio.FloatBuffer;
import java.util.*;

/** Reads circular black-on-white and reversed-ink glyphs in monochrome woodblock editions. */
final class EngravedGlyphs implements AutoCloseable {
  private static final String MODEL = "engraved-glyphs-v1.onnx", SYMBOLS = "kabrncpKABRNCP";
  private static final int TILE = 41, PAD = 8, STRIDE = TILE + 2 * PAD, FACE = 36;
  private static final int RADII = 14, ANGLES = 28;
  private static final int[][] OFFSETS = new int[RADII][4 * ANGLES];

  static {
    double[] delta = {-.55, -1.35, 1.5, 2.4};
    for (int k = 0; k < RADII; k++)
      for (int a = 0; a < ANGLES; a++) {
        double angle = a * 2 * Math.PI / ANGLES + .032;
        for (int j = 0; j < 4; j++) {
          double radius = 6.5 + k * .7 + delta[j];
          OFFSETS[k][4 * a + j] =
              (int) Math.round(radius * Math.sin(angle)) * STRIDE
                  + (int) Math.round(radius * Math.cos(angle));
        }
      }
  }

  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private OrtSession session;

  EngravedGlyphs(Context context, OrtEnvironment env, int threads) {
    this.context = context;
    this.env = env;
    this.threads = threads;
  }

  private OrtSession session() throws Exception {
    if (session == null) {
      File file = new File(context.getFilesDir(), MODEL);
      Detector.unpack(context, "model/" + MODEL, file);
      try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
        options.setIntraOpNumThreads(threads);
        session = env.createSession(file.getPath(), options);
      }
    }
    return session;
  }

  private enum PaperTone {
    GRAYSCALE,
    SEPIA,
    COLOR
  }

  private static PaperTone paperTone(float[] tiles) {
    int area = 40 * 40, colored = 0, inspected = 0, warmFamily = 0, tinted = 0;
    for (int i = 0; i < 90; i++)
      for (int j = 0; j < area; j += 97) {
        int pos = i * 3 * area + j;
        float redGreen = tiles[pos] - tiles[pos + area];
        float greenBlue = tiles[pos + area] - tiles[pos + 2 * area];
        if (Math.max(Math.abs(redGreen), Math.abs(greenBlue)) > 7 / 255f) colored++;
        // Warm paper and its ink share a narrow yellow-brown palette. Saturated red ink does
        // not follow this channel balance, even when the rest of the page is yellow.
        if (redGreen >= -3 / 255f
            && greenBlue >= -3 / 255f
            && redGreen <= greenBlue + 12 / 255f
            && redGreen + greenBlue <= 75 / 255f) {
          warmFamily++;
          if (greenBlue > 8 / 255f) tinted++;
        }
        inspected++;
      }
    if (colored * 20 < inspected) return PaperTone.GRAYSCALE;
    return warmFamily * 20 >= inspected * 19 && tinted * 3 >= inspected
        ? PaperTone.SEPIA
        : PaperTone.COLOR;
  }

  private static final class Page {
    final int left, top, width, height;
    final int[] pixels;

    Page(Bitmap src, PrintedGrid grid, float span) {
      float minX = grid.x[0], maxX = minX, minY = grid.y[0], maxY = minY;
      for (int i = 1; i < 90; i++) {
        minX = Math.min(minX, grid.x[i]);
        maxX = Math.max(maxX, grid.x[i]);
        minY = Math.min(minY, grid.y[i]);
        maxY = Math.max(maxY, grid.y[i]);
      }
      left = Math.max(0, (int) Math.floor(minX - span / 2) - 1);
      top = Math.max(0, (int) Math.floor(minY - span / 2) - 1);
      width = Math.min(src.getWidth(), (int) Math.ceil(maxX + span / 2) + 2) - left;
      height = Math.min(src.getHeight(), (int) Math.ceil(maxY + span / 2) + 2) - top;
      pixels = new int[width * height];
      src.getPixels(pixels, 0, width, left, top, width, height);
    }

    int gray(float x, float y) {
      x = Math.max(0, Math.min(width - 1, x - left));
      y = Math.max(0, Math.min(height - 1, y - top));
      int ix = (int) x,
          iy = (int) y,
          xx = Math.min(width - 1, ix + 1),
          yy = Math.min(height - 1, iy + 1);
      float fx = x - ix, fy = y - iy;
      float a =
          (pixels[iy * width + ix] >> 8 & 255) * (1 - fx)
              + (pixels[iy * width + xx] >> 8 & 255) * fx;
      float b =
          (pixels[yy * width + ix] >> 8 & 255) * (1 - fx)
              + (pixels[yy * width + xx] >> 8 & 255) * fx;
      return Math.round(a * (1 - fy) + b * fy);
    }
  }

  private static final class Face {
    final int square;
    final float strength;
    final float[] inks;

    Face(int square, float strength, float[] inks) {
      this.square = square;
      this.strength = strength;
      this.inks = inks;
    }
  }

  private static int quantile(int[] hist, float fraction) {
    int target = Math.round((TILE * TILE - 1) * fraction), n = 0;
    for (int i = 0; i < hist.length; i++) if ((n += hist[i]) > target) return i;
    return 255;
  }

  private static Face face(Page page, int square, float cx, float cy, float span) {
    int[] levels = new int[TILE * TILE], hist = new int[256];
    for (int y = 0; y < TILE; y++)
      for (int x = 0; x < TILE; x++) {
        int v = page.gray(cx + span * (x / (TILE - 1f) - .5f), cy + span * (y / (TILE - 1f) - .5f));
        hist[v]++;
        levels[y * TILE + x] = v;
      }
    int low = quantile(hist, .03f), high = quantile(hist, .91f);
    if (high - low < 11) return null;
    float[] ink = new float[STRIDE * STRIDE];
    for (int y = 0; y < STRIDE; y++)
      for (int x = 0; x < STRIDE; x++) {
        int ix = Math.max(0, Math.min(TILE - 1, x - PAD)),
            iy = Math.max(0, Math.min(TILE - 1, y - PAD));
        ink[y * STRIDE + x] =
            Math.max(0, Math.min(1, (high - levels[iy * TILE + ix]) / (float) (high - low)));
      }
    // A disk has a dark outer stroke around its whole circumference. A grid crossing does not.
    float best = 0, radius = 0;
    int bx = 0, by = 0;
    for (int k = 0; k < RADII; k++) {
      int[] offsets = OFFSETS[k];
      for (int y = 12; y <= 28; y++)
        for (int x = 12; x <= 28; x++) {
          int center = (y + PAD) * STRIDE + x + PAD;
          float support = 0;
          for (int a = 0; a < offsets.length; a += 4) {
            float inner = Math.max(ink[center + offsets[a]], ink[center + offsets[a + 1]]);
            float outer = .5f * (ink[center + offsets[a + 2]] + ink[center + offsets[a + 3]]);
            support += Math.max(0, inner - outer);
          }
          if (support > best) {
            best = support;
            bx = x;
            by = y;
            radius = 6.5f + k * .7f;
          }
        }
    }
    best /= ANGLES;
    if (best < .42f) return null;
    float[] sample = new float[FACE * FACE];
    for (int y = 0; y < FACE; y++)
      for (int x = 0; x < FACE; x++) {
        float rx = Math.max(0, Math.min(TILE - 1, bx + 2.72f * radius * (x / (FACE - 1f) - .5f)));
        float ry = Math.max(0, Math.min(TILE - 1, by + 2.72f * radius * (y / (FACE - 1f) - .5f)));
        int ix = (int) rx, iy = (int) ry, off = (iy + PAD) * STRIDE + ix + PAD;
        float fx = rx - ix, fy = ry - iy;
        sample[y * FACE + x] =
            (1 - fy) * ((1 - fx) * ink[off] + fx * ink[off + 1])
                + fy * ((1 - fx) * ink[off + STRIDE] + fx * ink[off + STRIDE + 1]);
      }
    return new Face(square, best, sample);
  }

  Detector.Recognition refine(
      Bitmap src, PrintedGrid grid, Detector.Recognition base, float[] tiles) throws Exception {
    PaperTone tone = paperTone(tiles);
    boolean sepia = tone == PaperTone.SEPIA;
    if (tone == PaperTone.COLOR) return base;
    // A very wide river can mean one half latched onto an adjacent page frame. In that
    // case the disc may be real but the estimated rank is not reliable enough to add it.
    if (sepia && (!base.playable() || grid.y[49] - grid.y[40] > 1.9f * grid.dy))
      return base;
    float span = 1.47f * Math.min(grid.dx, grid.dy);
    Page page = new Page(src, grid, span);
    List<Face> faces = new ArrayList<>();
    for (int i = 0; i < 90; i++) {
      Face f = face(page, i, grid.x[i], grid.y[i], span);
      if (f != null) faces.add(f);
    }
    if (faces.size() < 3) return base;
    int area = FACE * FACE;
    float[] input = new float[2 * faces.size() * area];
    for (int k = 0; k < faces.size(); k++) {
      float[] tile = faces.get(k).inks;
      int off = 2 * k * area;
      System.arraycopy(tile, 0, input, off, area);
      for (int i = 0; i < area; i++) input[off + area + i] = tile[area - 1 - i];
    }
    try (OnnxTensor tensor =
            OnnxTensor.createTensor(
                env, FloatBuffer.wrap(input), new long[] {faces.size() * 2, 1, FACE, FACE});
        OrtSession.Result result = session().run(Collections.singletonMap("glyphs", tensor))) {
      float[][] scores = (float[][]) result.get(0).getValue();
      char[][] board = base.imageFlipped ? Position.rotate(base.board) : Position.copy(base.board);
      BitSet review = new BitSet(90);
      for (int i = 0; i < 90; i++)
        if (base.review.get(base.imageFlipped ? 89 - i : i)) review.set(i);
      int redPalace = 0, blackPalace = 0, strong = 0;
      boolean added = false;
      float insertionThreshold = sepia ? .77f : .34f;
      for (int k = 0; k < faces.size(); k++) {
        Face f = faces.get(k);
        int sq = f.square, y = sq / 9, x = sq % 9, best = 0;
        float[] log = scores[2 * k];
        for (int j = 0; j < log.length; j++) {
          log[j] = (log[j] + scores[2 * k + 1][j]) * .5f;
          if (log[j] > log[best]) best = j;
        }
        float sum = 0;
        for (float z : log) sum += Math.exp(z - log[best]);
        float prob = 1 / sum;
        char symbol = SYMBOLS.charAt(best);
        char prior = board[y][x];
        int canonical = base.imageFlipped ? 89 - sq : sq;
        if (prob < .80f && !Position.canStand(symbol, canonical)) {
          int possible = -1;
          for (int j = 0; j < log.length; j++) {
            if (Position.canStand(SYMBOLS.charAt(j), canonical)
                && (possible < 0 || log[j] > log[possible])) possible = j;
          }
          sum = 0;
          for (int j = 0; j < log.length; j++)
            if (Position.canStand(SYMBOLS.charAt(j), canonical))
              sum += Math.exp(log[j] - log[possible]);
          prob = 1 / sum;
          symbol = SYMBOLS.charAt(possible);
        }
        // An uncertain rival reading should not dislodge a general already detected in its palace.
        if (Character.toLowerCase(prior) == 'k' && symbol != prior && prob < .82f) symbol = prior;
        boolean occupied = prior != ' ';
        if (!occupied && !(f.strength >= .56f && prob >= insertionThreshold)) continue;
        if (occupied && prob < .58f) continue;
        if (f.strength > .52f && prob > .77f) strong++;
        if (f.strength > .45f && (symbol == prior || prob > .77f)) {
          if (x >= 3 && x <= 5 && (y <= 2 || y >= 7)) {
            int palace = y <= 2 ? 1 : 2;
            if (symbol == 'k') blackPalace |= palace;
            if (symbol == 'K') redPalace |= palace;
          }
        }
        // On tinted scans, use engraving evidence only to recover a missed disc.
        if (sepia && occupied) continue;
        if (board[y][x] != symbol || prob < .80f) review.set(sq);
        board[y][x] = symbol;
        if (!occupied) added = true;
      }
      if ((sepia && !added)
          || strong < 3
          || !((redPalace == 1 && blackPalace == 2) || (redPalace == 2 && blackPalace == 1)))
        return base;
      Detector.Recognition read = Detector.oriented(board, review);
      if (sepia && !read.playable()) return base;
      // Preserve a visible, misplaced man as an editor draft, including published problem diagrams.
      for (int y = 0; y < 10; y++)
        for (int x = 0; x < 9; x++) {
          char p = read.board[y][x];
          if (p != ' ' && !Position.canStand(p, y * 9 + x)) read.review.set(y * 9 + x);
        }
      return read;
    }
  }

  @Override
  public void close() throws OrtException {
    if (session != null) session.close();
  }
}
