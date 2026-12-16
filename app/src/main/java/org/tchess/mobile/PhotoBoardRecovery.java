package org.tchess.mobile;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.Context;
import android.graphics.Bitmap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.BitSet;
import java.util.Collections;
import java.util.Random;

/** Fits a projective lattice to visible surface coordinates, then reads each local disc face. */
final class PhotoBoardRecovery implements AutoCloseable {
  private static final int SIZE = 160, MAP = 40, DIM = 11, AREA = DIM * DIM, FEATURES = 3 * AREA + 3;
  private final Context context;
  private final OrtEnvironment env;
  private final int threads;
  private OrtSession grid, glyphs;

  PhotoBoardRecovery(Context context, OrtEnvironment env, int threads) {
    this.context = context.getApplicationContext();
    this.env = env;
    this.threads = threads;
  }

  private OrtSession open(String name) throws IOException, OrtException {
    try (InputStream stream = context.getAssets().open("model/photo-recovery/" + name);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
      byte[] chunk = new byte[16384];
      int count;
      while ((count = stream.read(chunk)) != -1) bytes.write(chunk, 0, count);
      opts.setIntraOpNumThreads(threads);
      opts.setInterOpNumThreads(1);
      return env.createSession(bytes.toByteArray(), opts);
    }
  }

  private float[] infer(OrtSession model, String key, float[] values, long... shape)
      throws OrtException {
    try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape);
        OrtSession.Result result = model.run(Collections.singletonMap(key, t))) {
      FloatBuffer buffer = ((OnnxTensor) result.get(0)).getFloatBuffer();
      float[] output = new float[buffer.remaining()];
      buffer.get(output);
      return output;
    }
  }

  private record Frame(int w, int h, int[] rgb) {
    int pixel(int x, int y) {
      return x >= 0 && y >= 0 && x < w && y < h ? rgb[y * w + x] : 0x7f7f7f;
    }
  }

  /** Exact area reduction keeps thin grid lines visible in large source photographs. */
  private static float[] thumbnail(Frame frame) {
    float[] output = new float[3 * SIZE * SIZE];
    double sx = frame.w / (double) SIZE, sy = frame.h / (double) SIZE;
    double inv = 1 / (sx * sy * 255);
    // Horizontal coverage is identical on every scanline, even for fractional edge pixels.
    double[][] widths = new double[SIZE][];
    for (int x = 0; x < SIZE; x++) {
      double l = x * sx, r = (x + 1) * sx;
      int first = (int) l, end = Math.min(frame.w, (int) Math.ceil(r));
      widths[x] = new double[end - first];
      for (int px = first; px < end; px++)
        widths[x][px - first] = Math.min(r, px + 1) - Math.max(l, px);
    }
    for (int y = 0; y < SIZE; y++) {
      double t = y * sy, b = (y + 1) * sy;
      int end = Math.min(frame.h, (int) Math.ceil(b));
      for (int x = 0; x < SIZE; x++) {
        double[] weights = widths[x];
        int first = (int) (x * sx);
        double red = 0, green = 0, blue = 0;
        for (int py = (int) t; py < end; py++) {
          double dy = Math.min(b, py + 1) - Math.max(t, py);
          int offset = py * frame.w + first;
          for (int dx = 0; dx < weights.length; dx++) {
            double area = dy * weights[dx];
            int p = frame.rgb[offset + dx];
            red += area * ((p >> 16) & 255);
            green += area * ((p >> 8) & 255);
            blue += area * (p & 255);
          }
        }
        int i = y * SIZE + x;
        output[i] = (float) (red * inv);
        output[i + SIZE * SIZE] = (float) (green * inv);
        output[i + 2 * SIZE * SIZE] = (float) (blue * inv);
      }
    }
    return output;
  }

  private static double[] solve(double[][] pairs, int[] used, int count) {
    double[][] normal = new double[8][9];
    for (int n = 0; n < count; n++) {
      double[] p = pairs[used[n]];
      double x = p[0], y = p[1], u = p[2], v = p[3];
      double[][] equations = {
        {x, y, 1, 0, 0, 0, -x * u, -y * u, u},
        {0, 0, 0, x, y, 1, -x * v, -y * v, v}
      };
      for (double[] row : equations)
        for (int a = 0; a < 8; a++)
          for (int b = 0; b < 9; b++) normal[a][b] += row[a] * row[b];
    }
    for (int a = 0; a < 8; a++) {
      int pivot = a;
      for (int b = a + 1; b < 8; b++)
        if (Math.abs(normal[b][a]) > Math.abs(normal[pivot][a])) pivot = b;
      if (Math.abs(normal[pivot][a]) < 1e-9) return null;
      double[] row = normal[pivot];
      normal[pivot] = normal[a];
      normal[a] = row;
      double divisor = row[a];
      for (int k = a; k < 9; k++) row[k] /= divisor;
      for (int b = 0; b < 8; b++) {
        if (b == a) continue;
        double factor = normal[b][a];
        for (int k = a; k < 9; k++) normal[b][k] -= factor * row[k];
      }
    }
    double[] answer = new double[9];
    for (int a = 0; a < 8; a++) answer[a] = normal[a][8];
    answer[8] = 1;
    return answer;
  }

  private static double u(double[] h, double x, double y) {
    return (h[0] * x + h[1] * y + h[2]) / (h[6] * x + h[7] * y + h[8]);
  }

  private static double v(double[] h, double x, double y) {
    return (h[3] * x + h[4] * y + h[5]) / (h[6] * x + h[7] * y + h[8]);
  }

  private static double[] product(double[] a, double[] b) {
    double[] out = new double[9];
    for (int y = 0; y < 3; y++)
      for (int x = 0; x < 3; x++)
        for (int k = 0; k < 3; k++) out[y * 3 + x] += a[y * 3 + k] * b[k * 3 + x];
    return out;
  }

  private static double[] fit(double[][] pairs, int n, double error, int minimum) {
    if (n < minimum) return null;
    int[] selected = new int[4], best = new int[n], inliers = new int[n];
    int highest = 0;
    double bestError = Double.MAX_VALUE, threshold = error * error;
    Random random = new Random(782);
    for (int trial = 0; trial < 160; trial++) {
      for (int j = 0; j < 4; j++) {
        int index = random.nextInt(n);
        for (int k = 0; k < j; k++)
          if (index == selected[k]) { index = random.nextInt(n); k = -1; }
        selected[j] = index;
      }
      double[] h = solve(pairs, selected, 4);
      if (h == null) continue;
      int hits = 0;
      double loss = 0;
      for (int j = 0; j < n; j++) {
        double[] p = pairs[j];
        double dx = u(h, p[0], p[1]) - p[2], dy = v(h, p[0], p[1]) - p[3];
        double distance = dx * dx + dy * dy;
        if (distance < threshold) { inliers[hits++] = j; loss += distance; }
      }
      if (hits > highest || hits == highest && loss < bestError) {
        System.arraycopy(inliers, 0, best, 0, hits);
        highest = hits;
        bestError = loss;
        if (hits == n && loss < n * threshold / 50) break;
      }
    }
    return highest < minimum ? null : solve(pairs, best, highest);
  }

  private double[] locate(Frame frame) throws OrtException {
    float[] values = infer(grid, "image", thumbnail(frame), 1, 3, SIZE, SIZE);
    double[][] points = new double[MAP * MAP][];
    int n = 0;
    for (int i = 0; i < MAP * MAP; i++) {
      if (values[i] <= 1) continue;
      double gx = (values[i + MAP * MAP] + 1) * 4;
      double gy = (values[i + 2 * MAP * MAP] + 1) * 4.5;
      points[n++] = new double[] {gx, gy, (i % MAP) * 4 + 1.5, (i / MAP) * 4 + 1.5};
    }
    double[] h = fit(points, n, 3, Math.max(15, n / 3));
    if (h == null) return null;
    double x = frame.w / (double) SIZE, y = frame.h / (double) SIZE;
    return product(new double[] {x, 0, x * .5 - .5, 0, y, y * .5 - .5, 0, 0, 1}, h);
  }

  private static void patch(Frame frame, double[] h, double cx, double cy, float[] values, int off) {
    float rsum = 0, gsum = 0, bsum = 0;
    float[] total = new float[3];
    for (int row = 0; row < DIM; row++)
      for (int col = 0; col < DIM; col++) {
        double gx = cx + col / (double) (DIM - 1) - .5, gy = cy + row / (double) (DIM - 1) - .5;
        float red = 0, green = 0, blue = 0;
        for (int j = 0; j < 4; j++) {
          double sx = gx + ((j & 1) == 0 ? -.021 : .021);
          double sy = gy + ((j & 2) == 0 ? -.021 : .021);
          double z = h[6] * sx + h[7] * sy + h[8];
          double x = (h[0] * sx + h[1] * sy + h[2]) / z;
          double y = (h[3] * sx + h[4] * sy + h[5]) / z;
          int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
          double fx = x - ix, fy = y - iy;
          int a, b, c, d;
          if (ix >= 0 && ix < frame.w - 1 && iy >= 0 && iy < frame.h - 1) {
            int at = iy * frame.w + ix;
            a = frame.rgb[at];
            b = frame.rgb[at + 1];
            c = frame.rgb[at + frame.w];
            d = frame.rgb[at + frame.w + 1];
          } else {
            a = frame.pixel(ix, iy);
            b = frame.pixel(ix + 1, iy);
            c = frame.pixel(ix, iy + 1);
            d = frame.pixel(ix + 1, iy + 1);
          }
          // Round to float after each pixel, in the original top-left to bottom-right order.
          double wa = (1 - fx) * (1 - fy) * .25, wb = fx * (1 - fy) * .25;
          double wc = (1 - fx) * fy * .25, wd = fx * fy * .25;
          red += (a >> 16 & 255) * wa;
          green += (a >> 8 & 255) * wa;
          blue += (a & 255) * wa;
          red += (b >> 16 & 255) * wb;
          green += (b >> 8 & 255) * wb;
          blue += (b & 255) * wb;
          red += (c >> 16 & 255) * wc;
          green += (c >> 8 & 255) * wc;
          blue += (c & 255) * wc;
          red += (d >> 16 & 255) * wd;
          green += (d >> 8 & 255) * wd;
          blue += (d & 255) * wd;
        }
        rsum += red; gsum += green; bsum += blue;
        int i = off + (row * DIM + col) * 3;
        values[i] = .30f * red + .59f * green + .11f * blue;
        values[i + 1] = .55f * (red - green);
        values[i + 2] = .40f * (green - blue);
        for (int k = 0; k < 3; k++) total[k] += values[i + k];
      }
    float norm = 0;
    for (int k = 0; k < 3; k++) total[k] /= AREA;
    for (int i = 0; i < 3 * AREA; i++) {
      values[off + i] -= total[i % 3];
      norm += values[off + i] * values[off + i];
    }
    norm = Math.max(48f, (float) Math.sqrt(norm));
    for (int i = 0; i < 3 * AREA; i++) values[off + i] /= norm;
    values[off + 3 * AREA] = rsum / AREA;
    values[off + 3 * AREA + 1] = gsum / AREA;
    values[off + 3 * AREA + 2] = bsum / AREA;
  }

  private float[] matches(Frame image, double[] h, int start, int cells, double radius)
      throws OrtException {
    int samples = radius == 0 ? 1 : 25;
    float[] rows = new float[cells * samples * FEATURES];
    for (int j = 0; j < cells; j++)
      for (int k = 0; k < samples; k++) {
        double dx = (k / 5 - 2) * radius / 2, dy = (k % 5 - 2) * radius / 2;
        int i = start + j;
        patch(image, h, i % 9 + dx, i / 9 + dy, rows, (j * samples + k) * FEATURES);
      }
    return infer(glyphs, "patches", rows, cells * samples, FEATURES);
  }

  private double[] refine(Frame image, double[] h, double radius) throws OrtException {
    double[][] pairs = new double[90][];
    int count = 0;
    for (int start = 0; start < 90; start += 15) {
      float[] all = matches(image, h, start, 15, radius);
      for (int j = 0; j < 15; j++) {
        int index = start + j, best = -1;
        double bestScore = -1;
        for (int k = 0; k < 25; k++) {
          int dx = k / 5 - 2, dy = k % 5 - 2;
          double score = all[2 * (j * 25 + k)] - .003 * (dx * dx + dy * dy);
          if (score > bestScore) { bestScore = score; best = k; }
        }
        if (all[2 * (j * 25 + best)] < .76f) continue;
        double x = index % 9, y = index / 9;
        pairs[count++] = new double[] {x, y, x + (best / 5 - 2) * radius / 2,
            y + (best % 5 - 2) * radius / 2};
      }
    }
    double[] adjustment = fit(pairs, count, Math.max(.085, radius * .47), 8);
    return adjustment == null ? null : product(h, adjustment);
  }

  synchronized Detector.Recognition read(Bitmap bitmap) {
    float aspect = bitmap.getWidth() / (float) bitmap.getHeight();
    if (aspect < .4f || aspect > 3.2f || !PhotoPlanes.textured(bitmap)) return null;
    try {
      if (grid == null) grid = open("photo-dense-grid-v1.onnx");
      int width = bitmap.getWidth(), height = bitmap.getHeight();
      Frame image = new Frame(width, height, new int[Math.multiplyExact(width, height)]);
      bitmap.getPixels(image.rgb, 0, width, 0, 0, width, height);
      double[] h = locate(image);
      if (h == null) return null;
      if (glyphs == null) glyphs = open("photo-local-glyphs-v1.onnx");
      float[] coarse = matches(image, h, 0, 90, 0);
      int supported = 0;
      for (int i = 0; i < 90; i++) if (coarse[2 * i] >= .78f) supported++;
      if (supported < 4) return null;
      for (double radius : new double[] {.30, .14, .06}) {
        h = refine(image, h, radius);
        if (h == null) return null;
      }
      float[] local = matches(image, h, 0, 90, 0);
      char[][] board = Position.empty();
      BitSet review = new BitSet(90);
      int strong = 0, pieces = 0;
      for (int i = 0; i < 90; i++) {
        char symbol = (char) local[2 * i + 1];
        float confidence = local[2 * i];
        if (confidence >= .88f) strong++;
        if (symbol == '?' || confidence < (symbol == '.' ? .55f : .80f)) review.set(i);
        else if (symbol != '.') {
          board[i / 9][i % 9] = symbol;
          if (confidence >= .86f) pieces++;
        }
      }
      if (strong < 55 || pieces < 8) return null;
      Detector.Recognition result = Detector.oriented(board, review);
      result.partial = !review.isEmpty();
      return result;
    } catch (IOException | OrtException | RuntimeException e) {
      return null;
    }
  }

  public void close() throws OrtException {
    try {
      if (grid != null) grid.close();
    } finally {
      if (glyphs != null) glyphs.close();
    }
  }
}
