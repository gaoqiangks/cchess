package org.tchess.mobile;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Matrix;
import android.os.Build;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

/** Four-corner and intersection inference from RakuXQ's cchess-baseline-2025-03-19 model pair. */
final class RakuXqPhotoReader implements AutoCloseable {
  private static final int POSE_SIZE = 256;
  private static final int SIMCC_SIZE = 512;
  private static final int WARP_WIDTH = 450, WARP_HEIGHT = 500;
  private static final int LAYOUT_WIDTH = 280, LAYOUT_HEIGHT = 315;
  private static final int ROWS = 10, FILES = 9, CELLS = ROWS * FILES;
  private static final String LABELS = ".xKABNRCPkabnrcp";
  private static final int[] MAX_COUNTS = {0, 0, 1, 2, 2, 2, 2, 2, 5, 1, 2, 2, 2, 2, 2, 5};
  private static final double[] MEAN = {123.675, 116.28, 103.53};
  private static final double[] STD = {58.395, 57.12, 57.375};
  private static final float[][] POSE_RGB = normalization(true), LAYOUT_RGB = normalization(false);
  private static final float[] DESTINATION = {50, 50, 400, 50, 50, 450, 400, 450};
  private static final int[] PERIMETER = {0, 1, 3, 2};
  private static final int[] RED_ELEPHANTS = {47, 51, 63, 67, 71, 83, 87};
  private static final int[] BLACK_ELEPHANTS = {2, 6, 18, 22, 26, 38, 42};

  private final Context context;
  private final OrtEnvironment environment;
  private final int threads;
  private final ExecutorService pixels;
  private OrtSession pose;
  private OrtSession layout;

  RakuXqPhotoReader(Context context, OrtEnvironment environment, int threads) {
    this.context = context.getApplicationContext();
    this.environment = environment;
    this.threads = Math.max(1, threads);
    pixels = this.threads > 1 ? Executors.newFixedThreadPool(this.threads - 1) : null;
  }

  // Partition only the pure pixel passes. The calling thread takes a stripe
  // and waits for the others before starting the multithreaded ONNX session.
  private void rows(int height, IntConsumer render) {
    if (pixels == null) {
      for (int y = 0; y < height; y++) render.accept(y);
      return;
    }
    CompletableFuture<?>[] tasks = new CompletableFuture<?>[threads - 1];
    for (int i = 0; i < tasks.length; i++) {
      int start = height * i / threads, end = height * (i + 1) / threads;
      tasks[i] = CompletableFuture.runAsync(() -> {
        for (int y = start; y < end; y++) render.accept(y);
      }, pixels);
    }
    for (int y = height * tasks.length / threads; y < height; y++) render.accept(y);
    CompletableFuture.allOf(tasks).join();
  }

  static final class Result {
    final char[][] board;
    final BitSet review;
    final boolean imageFlipped;
    // The pose model can rotate the crop before classifying its pieces.
    Boolean sourceFlipped;
    final boolean accepted;
    final boolean partial;
    final float boardConfidence;
    final BitSet unobserved = new BitSet(CELLS);
    final BitSet matchingGlyphs = new BitSet(CELLS);

    Result(char[][] board, BitSet review, boolean imageFlipped, boolean accepted,
        boolean partial, float boardConfidence) {
      this.board = board;
      this.review = review;
      this.imageFlipped = imageFlipped;
      this.accepted = accepted;
      this.partial = partial;
      this.boardConfidence = boardConfidence;
    }
  }

  private record Photo(int width, int height, int[] pixels, int start, int xStep, int yStep) {
    Photo(int width, int height, int[] pixels) {
      this(width, height, pixels, 0, 1, width);
    }

    Photo rotate(int quarterTurns) {
      return switch (quarterTurns) {
        case 0 -> this;
        case 1 -> new Photo(height, width, pixels, (height - 1) * width, -width, 1);
        case 2 -> new Photo(width, height, pixels, pixels.length - 1, -1, -width);
        default -> throw new IllegalArgumentException("Unsupported photograph rotation");
      };
    }

    int pixel(int x, int y) {
      return x >= 0 && x < width && y >= 0 && y < height ? pixels[start + x * xStep + y * yStep] : 0;
    }
  }

  private record Pose(float[] corners, float confidence) {}

  private record Candidate(
      float[] corners, char[] symbols, float[] confidence, boolean[] visible, BitSet refined,
      int penalty, int warningCount, float minimumOccupied, double meanOccupied, int unknown,
      boolean lightCounters) {
    boolean betterThan(Candidate other) {
      if (penalty != other.penalty) return penalty < other.penalty;
      if (warningCount != other.warningCount) return warningCount < other.warningCount;
      if (minimumOccupied != other.minimumOccupied) return minimumOccupied > other.minimumOccupied;
      if (meanOccupied != other.meanOccupied) return meanOccupied > other.meanOccupied;
      return unknown < other.unknown;
    }
  }

  private OrtSession open(String name) throws IOException, OrtException {
    File model = new File(context.getFilesDir(), name);
    Detector.unpack(context, "model/" + name, model);
    try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
      options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
      options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL);
      options.setInterOpNumThreads(1);
      options.setIntraOpNumThreads(threads);
      return environment.createSession(model.getPath(), options);
    }
  }

  synchronized Result read(Bitmap bitmap) throws IOException, OrtException {
    return read(bitmap, 0, false, .10, 0, null, Long.MAX_VALUE);
  }

  // A check against a playable layout cannot use a weak pose. Avoid running
  // the full layout model (and its rotations) when that threshold is missed.
  synchronized Result crossCheck(Bitmap bitmap, boolean photograph) throws IOException, OrtException {
    return crossCheck(bitmap, photograph, Long.MAX_VALUE);
  }

  synchronized Result crossCheck(Bitmap bitmap, boolean photograph, long deadlineMs)
      throws IOException, OrtException {
    return read(bitmap, 0, photograph, .10, .45f, null, deadlineMs);
  }

  synchronized Result readPhotograph(Bitmap bitmap, int quarterTurns) throws IOException, OrtException {
    return readPhotograph(bitmap, quarterTurns, null, Long.MAX_VALUE);
  }

  synchronized Result readPhotograph(Bitmap bitmap, int quarterTurns, char[][] expectedDraft)
      throws IOException, OrtException {
    return readPhotograph(bitmap, quarterTurns, expectedDraft, Long.MAX_VALUE);
  }

  synchronized Result readPhotograph(Bitmap bitmap, int quarterTurns, char[][] expectedDraft,
      long deadlineMs) throws IOException, OrtException {
    return read(bitmap, quarterTurns, true, .10, 0, expectedDraft, deadlineMs);
  }

  // A broadcast may also show a small board on the table between the players.
  // Only the large display board fills most of a side panel.
  synchronized Result readPanel(Bitmap bitmap, int quarterTurns) throws IOException, OrtException {
    return read(bitmap, quarterTurns, true, .45, 0, null, Long.MAX_VALUE);
  }

  // Absolute elapsed-realtime deadline. An in-flight ONNX call is allowed to finish.
  private static boolean expired(long deadlineMs) {
    return deadlineMs != Long.MAX_VALUE && SystemClock.elapsedRealtime() >= deadlineMs;
  }

  private Result read(Bitmap bitmap, int quarterTurns, boolean photograph, double minArea,
      float minConfidence, char[][] expectedDraft, long deadlineMs)
      throws IOException, OrtException {
    if (expired(deadlineMs)) return null;
    if (pose == null) pose = open("rakuxq-pose.onnx");
    if (layout == null) layout = open("rakuxq-layout.onnx");
    if (expired(deadlineMs)) return null;
    Photo image = modelPixels(bitmap).rotate(quarterTurns);
    int width = image.width, height = image.height;

    ModelInput input = new ModelInput();
    Pose bestPose = locate(image, 1.25, minArea, input);
    if (height < width * 1.5 || bestPose == null || extendsOutside(image, bestPose.corners)) {
      if (expired(deadlineMs)) return null;
      Pose wider = locate(image, 1.5, minArea, input);
      if (wider != null && (bestPose == null || wider.confidence > bestPose.confidence)) {
        bestPose = wider;
      }
    }
    if (bestPose == null || bestPose.confidence < minConfidence || expired(deadlineMs)) return null;

    float confidence = Math.max(0, Math.min(1, bestPose.confidence));
    Candidate initial = classify(image, bestPose.corners, input);
    if (initial == null || expired(deadlineMs)) return null;
    Candidate selected = initial;
    boolean recovery = initial.penalty > 0 || confidence < .40f && initial.minimumOccupied < .75f;
    // Independent readers may agree on a genuinely illegal layout. Keep the original
    // validation failure instead of trying other axes merely to make the pieces legal.
    if (recovery && matchesDraft(initial, confidence, expectedDraft)) recovery = false;
    int zeroWarnings = initial.penalty == 0 ? 1 : 0;
    if (recovery) {
      List<Candidate> tested = new ArrayList<>();
      tested.add(initial);
      List<float[]> rotations = geometricRotations(bestPose.corners);
      for (int i = 0; i < rotations.size(); i++) {
        float[] corners = rotations.get(i);
        if (tested.stream().noneMatch(candidate -> sameCorners(candidate.corners, corners))) {
          if (expired(deadlineMs)) return null;
          Candidate candidate = classify(image, corners, input);
          if (candidate != null) {
            tested.add(candidate);
            if (candidate.penalty == 0) zeroWarnings++;
            if (candidate.betterThan(selected)) selected = candidate;
            if (matchesDraft(selected, confidence, expectedDraft)) break;
          }
        }
        if (i == 1 && zeroWarnings > 0) break;
      }
    }
    if (expired(deadlineMs)) return null;
    boolean trustedRecovery = recovery && zeroWarnings == 1 && selected.penalty == 0
        && confidence >= .30f && selected.minimumOccupied >= .45f && selected.meanOccupied >= .85;
    Result result = resolve(selected, confidence, trustedRecovery);
    if (quarterTurns != 1) {
      float[] c = selected.corners;
      float dx = c[4] + c[6] - c[0] - c[2], dy = c[5] + c[7] - c[1] - c[3];
      // Normalize sideways boards by a counterclockwise quarter turn.
      boolean reversed = Math.abs(dy) > Math.abs(dx) ? dy < 0 : dx > 0;
      result.sourceFlipped = result.imageFlipped ^ reversed ^ (quarterTurns == 2);
    }
    if (photograph && selected.lightCounters && !result.partial && confidence >= .45f
        && selected.penalty == 0) compareCounterFaces(image, selected, result);
    return expired(deadlineMs) ? null : result;
  }

  private static boolean matchesDraft(Candidate candidate, float confidence, char[][] expected) {
    if (expected == null || confidence < .45f || candidate.penalty == 0) return false;
    Result observed = resolve(candidate, confidence, false);
    return !observed.partial && observed.unobserved.isEmpty() && observed.review.isEmpty()
        && Detector.sameMaterialGrid(expected, observed.board);
  }

  private void compareCounterFaces(Photo photo, Candidate candidate, Result result) {
    Matrix back = new Matrix();
    float[] target = {80, 80, 720, 80, 80, 800, 720, 800};
    if (!back.setPolyToPoly(target, 0, candidate.corners, 0, 4)) return;
    char[] proposal = candidate.symbols.clone();
    BitSet changed = PhotoGlyphConsensus.correct(warp(photo, back, 800, 880), 800, 880, proposal);
    if (changed.isEmpty() || validation(proposal)[0] > candidate.penalty) return;
    for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
      int dest = result.imageFlipped ? CELLS - 1 - i : i;
      result.board[dest / FILES][dest % FILES] = proposal[i];
      result.review.set(dest);
      result.matchingGlyphs.set(dest);
    }
  }

  private static boolean lightCounters(int[] warped, char[] symbols) {
    // Avoid a second 800 x 880 warp when glyph consensus cannot add a pawn.
    if (PhotoGlyphConsensus.referencePawns(symbols) == 0) return false;
    int palePawns = 0, paleOthers = 0;
    for (int i = 0; i < CELLS; i++) {
      if (!Character.isUpperCase(symbols[i])) continue;
      int cx = Math.round(50 + i % FILES * 43.75f), cy = Math.round(50 + i / FILES * (400f / 9));
      int pale = 0, ink = 0;
      for (int dy = -12; dy <= 12; dy += 3) for (int dx = -12; dx <= 12; dx += 3) {
        int pixel = warped[(cy + dy) * WARP_WIDTH + cx + dx];
        int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
        int low = Math.min(r, Math.min(g, b)), high = Math.max(r, Math.max(g, b));
        if (low >= 96 && high - low <= 55) pale++;
        if (r - g > 11 && (r - g) - .75f * (g - b) > 14) ink++;
      }
      if (pale >= 10 && ink >= 3) {
        if (symbols[i] == 'P') palePawns++;
        else paleOthers++;
        if (palePawns >= 2 && paleOthers != 0) return true;
      }
    }
    return false;
  }

  private static Photo modelPixels(Bitmap bitmap) {
    int width = bitmap.getWidth(), height = bitmap.getHeight();
    int[] pixels = new int[width * height];
    // OpenCV feeds encoded RGB values to the upstream models. Android's getPixels converts to
    // sRGB, so reinterpret a copy of color-profiled input without altering the displayed image.
    ColorSpace profile = bitmap.getColorSpace();
    Bitmap.Config format = bitmap.getConfig();
    if (Build.VERSION.SDK_INT >= 29 && profile != null && !profile.isSrgb()
        && format != null && format != Bitmap.Config.HARDWARE) {
      Bitmap samples = bitmap.copy(format, false);
      if (samples != null) {
        try {
          samples.setColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
          samples.getPixels(pixels, 0, width, 0, 0, width, height);
          return new Photo(width, height, pixels);
        } catch (IllegalArgumentException ignored) {
          // Some extended-range storage formats cannot be reinterpreted as sRGB.
        } finally {
          samples.recycle();
        }
      }
    }
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
    return new Photo(width, height, pixels);
  }

  private Pose locate(Photo image, double padding, double minArea, ModelInput buffer)
      throws IOException, OrtException {
    double scale = Math.max(image.width, image.height) * padding / POSE_SIZE;
    double originX = image.width / 2.0 - 128 * scale;
    double originY = image.height / 2.0 - 128 * scale;
    int[] scaled = new int[POSE_SIZE * POSE_SIZE];
    rows(POSE_SIZE, row -> {
      double y = originY + row * scale;
      for (int col = 0; col < POSE_SIZE; col++) {
        scaled[row * POSE_SIZE + col] = sample(image, originX + col * scale, y, 5);
      }
    });
    try (OnnxTensor input = buffer.tensor(scaled, POSE_SIZE, POSE_SIZE, POSE_RGB);
        OrtSession.Result output = pose.run(Collections.singletonMap("input", input))) {
      FloatBuffer xs = tensor(output, 0, 4, SIMCC_SIZE);
      FloatBuffer ys = tensor(output, 1, 4, SIMCC_SIZE);
      float[] corners = new float[8];
      float minimum = Float.POSITIVE_INFINITY;
      for (int corner = 0; corner < 4; corner++) {
        int offset = corner * SIMCC_SIZE;
        int sx = peak(xs, offset, SIMCC_SIZE), sy = peak(ys, offset, SIMCC_SIZE);
        corners[corner * 2] = (float) (originX + sx * .5 * scale);
        corners[corner * 2 + 1] = (float) (originY + sy * .5 * scale);
        float xScore = Math.max(0, xs.get(offset + sx));
        float yScore = Math.max(0, ys.get(offset + sy));
        minimum = Math.min(minimum, (float) Math.sqrt(xScore * yScore));
      }
      return Float.isFinite(minimum) && plausible(corners, image, minArea)
          ? new Pose(corners, minimum) : null;
    }
  }

  private static int peak(FloatBuffer values, int offset, int size) {
    int best = 0;
    for (int index = 1; index < size; index++) {
      if (values.get(offset + index) > values.get(offset + best)) best = index;
    }
    return best;
  }

  private static boolean plausible(float[] corners, Photo image, double minArea) {
    double crossSign = 0;
    double twiceArea = 0;
    for (int i = 0; i < 4; i++) {
      int a = 2 * PERIMETER[i];
      int b = 2 * PERIMETER[(i + 1) % 4];
      int c = 2 * PERIMETER[(i + 2) % 4];
      double cross = (corners[b] - corners[a]) * (corners[c + 1] - corners[b + 1])
          - (corners[b + 1] - corners[a + 1]) * (corners[c] - corners[b]);
      if (cross == 0 || crossSign * cross < 0) return false;
      crossSign = cross;
      twiceArea += (double) corners[a] * corners[b + 1] - (double) corners[a + 1] * corners[b];
    }
    return Math.abs(twiceArea) >= 2 * minArea * image.width * image.height;
  }

  private static boolean extendsOutside(Photo image, float[] corners) {
    for (int i = 0; i < 8; i += 2) {
      if (corners[i] < 0 || corners[i] > image.width - 1
          || corners[i + 1] < 0 || corners[i + 1] > image.height - 1) return true;
    }
    return false;
  }

  private Candidate classify(Photo photo, float[] corners, ModelInput buffer)
      throws IOException, OrtException {
    Matrix back = new Matrix();
    if (!back.setPolyToPoly(DESTINATION, 0, corners, 0, 4)) return null;
    int[] warped = warp(photo, back, WARP_WIDTH, WARP_HEIGHT);

    Photo rectified = new Photo(WARP_WIDTH, WARP_HEIGHT, warped);
    int[] resized = new int[LAYOUT_WIDTH * LAYOUT_HEIGHT];
    rows(LAYOUT_HEIGHT, y -> {
      double sourceY = 25 + (y + .5) * 450 / LAYOUT_HEIGHT - .5;
      for (int x = 0; x < LAYOUT_WIDTH; x++) {
        double sourceX = 25 + (x + .5) * 400 / LAYOUT_WIDTH - .5;
        resized[y * LAYOUT_WIDTH + x] = sample(rectified, sourceX, sourceY, 11);
      }
    });
    float[] confidence = new float[CELLS];
    float[] margins = new float[CELLS];
    char[] raw = new char[CELLS];
    try (OnnxTensor input = buffer.tensor(resized, LAYOUT_WIDTH, LAYOUT_HEIGHT, LAYOUT_RGB);
        OrtSession.Result output = layout.run(Collections.singletonMap("input", input))) {
      decode(tensor(output, 0, CELLS, LABELS.length()), raw, confidence, margins);
    }

    boolean[] visible = new boolean[CELLS];
    float[] intersections = new float[2 * CELLS];
    for (int i = 0; i < CELLS; i++) {
      intersections[2 * i] = 50 + i % FILES * 43.75f;
      intersections[2 * i + 1] = (float) (50 + i / FILES * (400.0 / 9.0));
    }
    back.mapPoints(intersections);
    for (int i = 0; i < CELLS; i++) {
      float x = intersections[2 * i], y = intersections[2 * i + 1];
      visible[i] = x >= 0 && x <= photo.width - 1 && y >= 0 && y <= photo.height - 1;
    }

    char[] symbols = raw.clone();
    float[] effective = confidence.clone();
    RakuXqPhotoEvidence.refine(warped, raw, confidence, margins, visible, symbols, effective);
    BitSet refined = new BitSet(CELLS);
    float minimum = 1;
    double sum = 0;
    int occupied = 0, unknown = 0;
    for (int i = 0; i < CELLS; i++) {
      if (symbols[i] != raw[i]) refined.set(i);
      if (!visible[i]) symbols[i] = '.';
      if (symbols[i] == 'x') unknown++;
      if (occupied(symbols[i])) {
        occupied++;
        minimum = Math.min(minimum, effective[i]);
        sum += effective[i];
      }
    }
    int[] warnings = validation(symbols);
    return new Candidate(corners, symbols, effective, visible, refined, warnings[0], warnings[1],
        minimum, occupied == 0 ? 1 : sum / occupied, unknown, lightCounters(warped, symbols));
  }

  private int[] warp(Photo photo, Matrix back, int width, int height) {
    float[] inverse = new float[9];
    back.getValues(inverse);
    int[] warped = new int[width * height];
    rows(height, y -> {
      double xBase = (double) inverse[1] * y + inverse[2];
      double yBase = (double) inverse[4] * y + inverse[5];
      double zBase = (double) inverse[7] * y + inverse[8];
      for (int x = 0; x < width; x++) {
        double z = inverse[6] * (double) x + zBase;
        if (z == 0) continue;
        double sourceX = (inverse[0] * (double) x + xBase) / z;
        double sourceY = (inverse[3] * (double) x + yBase) / z;
        warped[y * width + x] = sample(photo, sourceX, sourceY, 5);
      }
    });
    return warped;
  }

  private static int sample(Photo photo, double x, double y, int bits) {
    if (!(x > -1 && x < photo.width && y > -1 && y < photo.height)) return 0;
    int unit = 1 << bits;
    int ux = (int) Math.rint(x * unit), uy = (int) Math.rint(y * unit);
    int left = ux >> bits, top = uy >> bits;
    int fx = ux & (unit - 1), fy = uy & (unit - 1);
    int a, b, c, d;
    if (left >= 0 && left < photo.width - 1 && top >= 0 && top < photo.height - 1) {
      int offset = photo.start + left * photo.xStep + top * photo.yStep;
      a = photo.pixels[offset];
      b = photo.pixels[offset + photo.xStep];
      c = photo.pixels[offset + photo.yStep];
      d = photo.pixels[offset + photo.xStep + photo.yStep];
    } else {
      a = photo.pixel(left, top);
      b = photo.pixel(left + 1, top);
      c = photo.pixel(left, top + 1);
      d = photo.pixel(left + 1, top + 1);
    }
    int wa = (unit - fx) * (unit - fy), wb = fx * (unit - fy);
    int wc = (unit - fx) * fy, wd = fx * fy;
    int rounding = 1 << (2 * bits - 1);
    int packed = 0;
    for (int shift = 0; shift <= 16; shift += 8) {
      int sum = ((a >> shift) & 255) * wa + ((b >> shift) & 255) * wb
          + ((c >> shift) & 255) * wc + ((d >> shift) & 255) * wd;
      packed |= ((sum + rounding) >> (2 * bits)) << shift;
    }
    return packed;
  }

  private static float[][] normalization(boolean isPose) {
    // The pose model normalizes in double precision, the layout model in float.
    float[][] table = new float[3][256];
    for (int channel = 0; channel < 3; channel++) {
      for (int value = 0; value < 256; value++) {
        table[channel][value] = isPose ? (float) ((value - MEAN[channel]) / STD[channel])
            : (value - (float) MEAN[channel]) / (float) STD[channel];
      }
    }
    return table;
  }

  // Each read closes its current tensor before reusing the same storage for another view.
  private final class ModelInput {
    private final float[] plane = new float[Math.max(POSE_SIZE * POSE_SIZE, LAYOUT_WIDTH * LAYOUT_HEIGHT)];
    private final FloatBuffer planes = ByteBuffer.allocateDirect(3 * plane.length * Float.BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer();

    OnnxTensor tensor(int[] pixels, int width, int height, float[][] table) throws OrtException {
      planes.clear();
      for (int channel = 0; channel < 3; channel++) {
        int shift = (2 - channel) * 8;
        float[] values = table[channel];
        for (int i = 0; i < pixels.length; i++) plane[i] = values[pixels[i] >> shift & 255];
        planes.put(plane, 0, pixels.length);
      }
      planes.flip();
      return OnnxTensor.createTensor(environment, planes, new long[] {1, 3, height, width});
    }
  }

  private static FloatBuffer tensor(OrtSession.Result values, int index, int rows, int columns)
      throws IOException {
    OnnxTensor tensor = (OnnxTensor) values.get(index);
    if (!Arrays.equals(tensor.getInfo().getShape(), new long[] {1, rows, columns})) {
      throw new IOException("RakuXQ 识别模型输出格式异常");
    }
    return tensor.getFloatBuffer();
  }

  private static void decode(FloatBuffer layout, char[] symbols, float[] confidence, float[] margins)
      throws IOException {
    int classes = LABELS.length();
    boolean probabilities = true;
    for (int cell = 0; cell < CELLS; cell++) {
      double sum = 0;
      for (int label = 0; label < classes; label++) {
        float value = layout.get(cell * classes + label);
        if (!Float.isFinite(value)) throw new IOException("RakuXQ 识别模型返回无效数值");
        if (value < 0 || value > 1) probabilities = false;
        sum += value;
      }
      if (Math.abs(sum - 1) > .00101) probabilities = false;
    }
    for (int cell = 0; cell < CELLS; cell++) {
      int base = cell * classes;
      int best = peak(layout, base, classes);
      float high = layout.get(base + best), second = Float.NEGATIVE_INFINITY;
      double denominator = 0;
      for (int label = 0; label < classes; label++) {
        float score = layout.get(base + label);
        if (label != best) second = Math.max(second, score);
        if (!probabilities) denominator += Math.exp(score - high);
      }
      symbols[cell] = LABELS.charAt(best);
      confidence[cell] = probabilities ? high : (float) (1 / denominator);
      margins[cell] = probabilities ? high - second
          : (float) ((1 - Math.exp(second - high)) / denominator);
    }
  }

  private static List<float[]> geometricRotations(float[] corners) {
    double cx = 0, cy = 0;
    for (int i = 0; i < 8; i += 2) {
      cx += corners[i] / 4.0;
      cy += corners[i + 1] / 4.0;
    }
    final double x = cx, y = cy;
    Integer[] cyclic = {0, 2, 4, 6};
    Arrays.sort(cyclic, Comparator.comparingDouble(i -> Math.atan2(corners[i + 1] - y, corners[i] - x)));
    int start = 0;
    for (int i = 1; i < 4; i++) {
      if (corners[cyclic[i]] + corners[cyclic[i] + 1]
          < corners[cyclic[start]] + corners[cyclic[start] + 1]) start = i;
    }
    int tl = cyclic[start], tr = cyclic[(start + 1) % 4];
    int br = cyclic[(start + 2) % 4], bl = cyclic[(start + 3) % 4];
    float[] portrait = reordered(corners, tl, tr, bl, br);
    float[] portraitReverse = reordered(corners, br, bl, tr, tl);
    float[] landscape = reordered(corners, tr, br, tl, bl);
    float[] landscapeReverse = reordered(corners, bl, tl, br, tr);
    double horizontal = distance(corners, tl, tr) + distance(corners, bl, br);
    double vertical = distance(corners, tl, bl) + distance(corners, tr, br);
    double ratio = horizontal / Math.max(vertical, 2e-6);
    if (Math.abs(Math.log(ratio / (8.0 / 9.0))) <= Math.abs(Math.log(ratio / (9.0 / 8.0)))) {
      return Arrays.asList(portrait, portraitReverse, landscape, landscapeReverse);
    }
    return Arrays.asList(landscape, landscapeReverse, portrait, portraitReverse);
  }

  private static float[] reordered(float[] corners, int a, int b, int c, int d) {
    return new float[] {corners[a], corners[a + 1], corners[b], corners[b + 1],
        corners[c], corners[c + 1], corners[d], corners[d + 1]};
  }

  private static double distance(float[] corners, int a, int b) {
    return Math.hypot(corners[a] - corners[b], corners[a + 1] - corners[b + 1]);
  }

  private static boolean sameCorners(float[] a, float[] b) {
    for (int i = 0; i < a.length; i++) {
      if (Math.abs(a[i] - b[i]) > 1.0 + 1e-5 * Math.abs(b[i])) return false;
    }
    return true;
  }

  private static boolean occupied(char symbol) {
    return symbol != '.' && symbol != 'x';
  }

  private static int unique(char[] symbols, char token) {
    int result = -1;
    for (int i = 0; i < CELLS; i++) {
      if (symbols[i] == token) {
        if (result >= 0) return -1;
        result = i;
      }
    }
    return result;
  }

  private static boolean inPalace(int cell, boolean red) {
    return cell >= 0 && cell % FILES >= 3 && cell % FILES <= 5
        && (red ? cell / FILES >= 7 : cell / FILES <= 2);
  }

  private static boolean advisorCell(int cell, boolean red) {
    int row = red ? 9 - cell / FILES : cell / FILES;
    int file = cell % FILES;
    return row == 1 && file == 4 || (row == 0 || row == 2) && (file == 3 || file == 5);
  }

  static int[] warnings(char[] symbols) {
    int[] counts = new int[LABELS.length()];
    int penalty = 0, warningCount = 0;
    boolean redElephant = false, blackElephant = false;
    for (int i = 0; i < CELLS; i++) {
      char symbol = symbols[i];
      counts[LABELS.indexOf(symbol)]++;
      if ((symbol == 'K' || symbol == 'k') && !inPalace(i, symbol == 'K')) {
        penalty += 40;
        warningCount++;
      }
      if ((symbol == 'A' || symbol == 'a') && !advisorCell(i, symbol == 'A')) {
        penalty += 10;
        warningCount++;
      }
      if (symbol == 'B' && Arrays.binarySearch(RED_ELEPHANTS, i) < 0) redElephant = true;
      if (symbol == 'b' && Arrays.binarySearch(BLACK_ELEPHANTS, i) < 0) blackElephant = true;
    }
    if (counts[1] > 0) {
      penalty++;
      warningCount++;
    }
    for (int label = 2; label < counts.length; label++) {
      boolean king = LABELS.charAt(label) == 'K' || LABELS.charAt(label) == 'k';
      if (counts[label] > MAX_COUNTS[label]) {
        penalty += king ? 100 : 20;
        warningCount++;
      }
      if (king && counts[label] != 1) {
        penalty += 100;
        warningCount++;
      }
    }
    for (boolean illegal : new boolean[] {redElephant, blackElephant}) {
      if (illegal) {
        penalty += 10;
        warningCount++;
      }
    }
    int redKing = unique(symbols, 'K'), blackKing = unique(symbols, 'k');
    if (redKing >= 0 && blackKing >= 0 && redKing % FILES == blackKing % FILES) {
      boolean face = true;
      for (int i = blackKing + FILES; i < redKing; i += FILES) {
        if (symbols[i] != '.') face = false;
      }
      if (face) {
        penalty += 5;
        warningCount++;
      }
    }
    return new int[] {penalty, warningCount};
  }

  private static char[] resolved(char[] symbols) {
    char[] output = symbols.clone();
    for (int i = 0; i < CELLS; i++) {
      if (output[i] == 'x') output[i] = '.';
    }
    return output;
  }

  private static char[] rotated(char[] symbols) {
    char[] output = new char[CELLS];
    for (int i = 0; i < CELLS; i++) output[i] = symbols[CELLS - 1 - i];
    return output;
  }

  static boolean flipped(char[] symbols) {
    int redKing = unique(symbols, 'K'), blackKing = unique(symbols, 'k');
    return inPalace(redKing, false) && inPalace(blackKing, true)
        && warnings(rotated(symbols))[1] < warnings(symbols)[1];
  }

  static int[] validation(char[] symbols) {
    char[] clean = resolved(symbols);
    return warnings(flipped(clean) ? rotated(clean) : clean);
  }

  private static Result resolve(Candidate candidate, float boardConfidence, boolean recovered) {
    boolean partial = false;
    boolean hasOccupied = false, hasEmpty = false;
    float minimumEmpty = 1, minimumOccupied = 1;
    for (int i = 0; i < CELLS; i++) {
      if (!candidate.visible[i] || candidate.symbols[i] == 'x') {
        partial = true;
      } else if (candidate.symbols[i] == '.') {
        hasEmpty = true;
        minimumEmpty = Math.min(minimumEmpty, candidate.confidence[i]);
      } else {
        hasOccupied = true;
        minimumOccupied = Math.min(minimumOccupied, candidate.confidence[i]);
      }
    }
    boolean strong = !partial && !recovered && hasOccupied && hasEmpty
        && boardConfidence >= .30f && boardConfidence < .45f
        && minimumOccupied >= .90f && minimumEmpty >= .80f;
    float boardThreshold = partial || recovered || strong ? .30f : .45f;
    float occupiedThreshold = recovered ? .45f : strong ? .90f : .75f;
    float emptyThreshold = partial ? .30f : strong ? .80f : .75f;
    boolean accepted = candidate.penalty == 0 && boardConfidence >= boardThreshold
        && minimumOccupied >= occupiedThreshold && minimumEmpty >= emptyThreshold
        && Math.min(boardConfidence, Math.min(minimumOccupied, minimumEmpty)) >= boardThreshold;

    char[] clean = resolved(candidate.symbols);
    boolean flipped = flipped(clean);
    char[][] board = new char[ROWS][FILES];
    BitSet review = new BitSet(CELLS);
    for (int i = 0; i < CELLS; i++) {
      int output = flipped ? CELLS - 1 - i : i;
      board[output / FILES][output % FILES] = clean[i] == '.' ? ' ' : clean[i];
      float threshold = clean[i] == '.' ? emptyThreshold : occupiedThreshold;
      if (!candidate.visible[i] || candidate.symbols[i] == 'x' || candidate.refined.get(i)
          || candidate.confidence[i] < threshold) review.set(output);
    }
    Result result = new Result(board, review, flipped, accepted, partial, boardConfidence);
    for (int i = 0; i < CELLS; i++) {
      if (!candidate.visible[i] || candidate.symbols[i] == 'x')
        result.unobserved.set(flipped ? CELLS - 1 - i : i);
    }
    return result;
  }

  @Override
  public synchronized void close() throws OrtException {
    if (pixels != null) pixels.shutdown();
    try {
      if (pose != null) pose.close();
    } finally {
      if (layout != null) layout.close();
    }
  }
}
