package org.tchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.nio.*;
import java.util.*;

/** The V2.0 detector class order and RGB letterbox match the desktop model. */
final class Detector implements AutoCloseable {
  static final int SIZE = 640;
  static final String LABELS = "nbakrcpRNAKBCP0";
  private final OrtEnvironment env;
  private final OrtSession session;

  Detector(Context ctx) throws Exception {
    this(ctx, Math.min(3, Runtime.getRuntime().availableProcessors()));
  }

  Detector(Context ctx, int intraOpThreads) throws Exception {
    File model = new File(ctx.getFilesDir(), "yolov11-v2.onnx");
    unpack(ctx, "model/yolov11.onnx", model);
    env = OrtEnvironment.getEnvironment();
    try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
      opts.setIntraOpNumThreads(intraOpThreads);
      session = env.createSession(model.getPath(), opts);
    }
  }

  static synchronized void unpack(Context ctx, String asset, File target) throws IOException {
    long size;
    try (android.content.res.AssetFileDescriptor fd = ctx.getAssets().openFd(asset)) {
      size = fd.getLength();
    }
    if (target.length() == size) return;
    File tmp = File.createTempFile("model-", ".part", target.getParentFile());
    try {
      try (InputStream in = ctx.getAssets().open(asset);
          OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
        Records.copy(in, out, size);
      }
      if (tmp.length() != size) throw new IOException("内置模型不完整");
      Records.replace(tmp, target);
    } finally {
      tmp.delete();
    }
  }

  static class Box {
    final char piece;
    final float cx, cy, w, h, score;

    Box(char p, float x, float y, float w, float h, float score) {
      this.piece = p;
      this.cx = x;
      this.cy = y;
      this.w = w;
      this.h = h;
      this.score = score;
    }
  }

  private List<Box> detect(Bitmap image) throws Exception {
    Bitmap square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(square);
    float scale = Math.min((float) SIZE / image.getWidth(), (float) SIZE / image.getHeight());
    int w = Math.max(1, Math.round(scale * image.getWidth())),
        h = Math.max(1, Math.round(scale * image.getHeight()));
    int dx = (SIZE - w) / 2, dy = (SIZE - h) / 2;
    c.drawColor(0xff727272);
    c.drawBitmap(
        image, null, new Rect(dx, dy, dx + w, dy + h), new Paint(Paint.FILTER_BITMAP_FLAG));
    int n = SIZE * SIZE;
    int[] pixels = new int[n];
    square.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
    square.recycle();
    FloatBuffer f =
        ByteBuffer.allocateDirect(3 * n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    for (int channel = 0; channel < 3; channel++) {
      int shift = (2 - channel) * 8;
      for (int pixel : pixels) f.put(((pixel >> shift) & 255) / 255f);
    }
    f.rewind();
    try (OnnxTensor input = OnnxTensor.createTensor(env, f, new long[] {1, 3, SIZE, SIZE});
        OrtSession.Result result =
            session.run(
                Collections.singletonMap(session.getInputNames().iterator().next(), input))) {
      OnnxTensor output = (OnnxTensor) result.get(0);
      long[] dims = output.getInfo().getShape();
      if (dims.length != 3 || dims[1] != 4 + LABELS.length()) throw new IOException("识别模型输出格式异常");
      int cols = (int) dims[2];
      FloatBuffer data = output.getFloatBuffer();
      List<Box> boxes = new ArrayList<>();
      for (int i = 0; i < cols; i++) {
        int best = 0;
        float score = 0.32f;
        for (int k = 0; k < LABELS.length(); k++) {
          float s = data.get((4 + k) * cols + i);
          if (s > score) {
            score = s;
            best = k;
          }
        }
        if (score > 0.32f)
          boxes.add(
              new Box(
                  LABELS.charAt(best),
                  (data.get(i) - dx) * image.getWidth() / w,
                  (data.get(cols + i) - dy) * image.getHeight() / h,
                  data.get(cols * 2 + i) * image.getWidth() / w,
                  data.get(cols * 3 + i) * image.getHeight() / h,
                  score));
      }
      return boxes;
    }
  }

  static final class Recognition {
    final char[][] board;
    final BitSet review;
    final boolean imageFlipped;

    Recognition(char[][] board, BitSet review, boolean imageFlipped) {
      this.board = board;
      this.review = review;
      this.imageFlipped = imageFlipped;
    }
  }

  char[][] recognize(Bitmap image) throws Exception {
    return read(image).board;
  }

  Recognition read(Bitmap image) throws Exception {
    List<Box> full = detect(image);
    Box first = findBoard(full, null);
    if (first == null) throw new IllegalArgumentException("未找到完整棋盘，请选择含完整棋盘的清晰图片");
    int l = Math.max(0, (int) Math.floor(first.cx - first.w * .595)),
        t = Math.max(0, (int) Math.floor(first.cy - first.h * .585));
    int r = Math.min(image.getWidth(), (int) Math.ceil(first.cx + first.w * .595)),
        b = Math.min(image.getHeight(), (int) Math.ceil(first.cy + first.h * .585));
    if (r - l < 10 || b - t < 10) throw new IllegalArgumentException("棋盘区域太小");
    float scale = 640f / Math.max(r - l, b - t);
    int w = Math.max(1, Math.round((r - l) * scale)), h = Math.max(1, Math.round((b - t) * scale));
    Bitmap crop = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    Bitmap clean = null;
    try {
      new Canvas(crop)
          .drawBitmap(
              image,
              new Rect(l, t, r, b),
              new Rect(0, 0, w, h),
              new Paint(Paint.FILTER_BITMAP_FLAG));
      float sx = (float) w / (r - l), sy = (float) h / (b - t);
      List<Box> broad = new ArrayList<>(full.size());
      for (Box q : full) broad.add(transform(q, l, t, sx, sy));
      Box estimated = transform(first, l, t, sx, sy);
      List<Box> fine = detect(crop);
      Box refined = findBoard(fine, estimated);
      Box board = refined == null ? estimated : refined;
      Box[] a = squares(broad, board), z = squares(fine, board);
      clean = OverlayFilter.withoutArrows(crop, Math.min(board.w / 8, board.h / 9));
      Box[] cleaned = clean == null ? null : squares(detect(clean), board);
      char[][] position = Position.empty();
      BitSet review = new BitSet(90);
      Box[] recognised = new Box[90];
      int pieces = 0, generals = 0;
      boolean palace = false;
      for (int i = 0; i < 90; i++) {
        Box third = cleaned == null ? null : cleaned[i];
        Box chosen = choose(a[i], z[i], third);
        if (chosen == null) {
          if (z[i] != null && z[i].score > .48f || third != null && third.score > .48f)
            review.set(i);
          continue;
        }
        int x = i % 9, y = i / 9;
        recognised[i] = chosen;
        position[y][x] = chosen.piece;
        pieces++;
        if (Character.toLowerCase(chosen.piece) == 'k') {
          generals++;
          if (x >= 3 && x <= 5 && (y <= 2 || y >= 7)) palace = true;
        }
        if (chosen.score < .73f || differs(z[i], chosen) || differs(third, chosen)) review.set(i);
      }
      int rejected = discardBadges(crop, board, recognised, position, review);
      if (pieces == rejected
          || ((pieces - rejected < 4 || !palace || generals > 2) && !visibleGrid(crop, board)))
        throw new IllegalArgumentException("没有找到可辨认的象棋局面，请选择含完整棋盘的图片");
      String layout = com.sojourners.chess.board.ChessBoard.fenCode(position, null);
      if (com.sojourners.chess.util.XiangqiUtils.isReverse(layout)) {
        BitSet rotated = new BitSet(90);
        for (int i = review.nextSetBit(0); i >= 0; i = review.nextSetBit(i + 1))
          rotated.set(89 - i);
        return new Recognition(Position.rotate(position), rotated, true);
      }
      return new Recognition(position, review, false);
    } finally {
      if (clean != null) clean.recycle();
      crop.recycle();
    }
  }

  private static Box transform(Box q, int l, int t, float sx, float sy) {
    return new Box(q.piece, (q.cx - l) * sx, (q.cy - t) * sy, q.w * sx, q.h * sy, q.score);
  }

  private static Box findBoard(List<Box> boxes, Box expected) {
    Box best = null;
    for (Box q : boxes) {
      if (q.piece != '0'
          || q.score < .5f
          || q.h < 4
          || q.w < 4
          || q.w / q.h < .47f
          || q.w / q.h > 1.55f) continue;
      if (expected != null
          && (Math.abs(expected.cx - q.cx) > .14f * expected.w
              || Math.abs(expected.cy - q.cy) > .14f * expected.h
              || q.w < .78f * expected.w
              || q.w > 1.25f * expected.w
              || q.h < .78f * expected.h
              || q.h > 1.25f * expected.h)) continue;
      if (best == null || q.score > best.score) best = q;
    }
    return best;
  }

  private static Box[] squares(List<Box> boxes, Box board) {
    Box[] at = new Box[90];
    float sx = board.w / 8, sy = board.h / 9;
    for (Box q : boxes) {
      if (q.piece == '0') continue;
      float width = q.w / sx, height = q.h / sy;
      if (width < .44f
          || height < .44f
          || width > 1.43f
          || height > 1.43f
          || width / height < .58f
          || width / height > 1.68f) continue;
      float fx = (q.cx - board.cx) / sx + 4, fy = (q.cy - board.cy) / sy + 4.5f;
      int x = Math.round(fx), y = Math.round(fy);
      if (x < 0 || x > 8 || y < 0 || y > 9 || Math.abs(fx - x) > .37f || Math.abs(fy - y) > .37f)
        continue;
      int i = y * 9 + x;
      if (at[i] == null || q.score > at[i].score) at[i] = q;
    }
    return at;
  }

  private static boolean agrees(Box a, Box b) {
    return a != null && b != null && a.piece == b.piece;
  }

  private static boolean differs(Box a, Box b) {
    return a != null && a.score > .5f && !agrees(a, b);
  }

  private static Box stronger(Box a, Box b) {
    return a == null || b != null && b.score > a.score ? b : a;
  }

  private static Box choose(Box full, Box fine, Box clean) {
    if (agrees(fine, clean))
      return Math.max(fine.score, clean.score) > .49f ? stronger(fine, clean) : null;
    if (agrees(full, fine) && Math.max(full.score, fine.score) > .51f) return stronger(full, fine);
    if (agrees(full, clean) && Math.max(full.score, clean.score) > .51f)
      return stronger(full, clean);
    Box best = stronger(fine, clean);
    if (best != null && best.score >= .72f) return best;
    if (full != null && full.score >= .83f && !differs(best, full)) return full;
    return null;
  }

  // A social badge can sit exactly on a grid point. Compare its face to both sets of real pieces.
  static int discardBadges(Bitmap board, Box grid, Box[] at, char[][] cells, BitSet review) {
    int[] colours = new int[90];
    int[] r = new int[32], g = new int[32], b = new int[32];
    for (int i = 0; i < 90; i++)
      if (at[i] != null) {
        Box q = at[i];
        for (int k = 0; k < 32; k++) {
          double t = 2 * Math.PI * (k % 16) / 16, radius = k < 16 ? .26 : .36;
          int x =
              Math.max(
                  0,
                  Math.min(
                      board.getWidth() - 1, (int) Math.round(q.cx + radius * q.w * Math.cos(t))));
          int y =
              Math.max(
                  0,
                  Math.min(
                      board.getHeight() - 1, (int) Math.round(q.cy + radius * q.h * Math.sin(t))));
          int p = board.getPixel(x, y);
          r[k] = p >> 16 & 255;
          g[k] = p >> 8 & 255;
          b[k] = p & 255;
        }
        Arrays.sort(r);
        Arrays.sort(g);
        Arrays.sort(b);
        colours[i] = (r[16] << 16) | (g[16] << 8) | b[16];
      }
    int black = faceColour(at, colours, false), red = faceColour(at, colours, true), removed = 0;
    if (black < 0 && red < 0) return 0;
    boolean darkFaces = red >= 0 && black >= 0 && lum(red) < 170 && lum(black) < 170;
    BitSet controls = OverlayFilter.socialButtons(board, grid);
    if (darkFaces) review.or(controls);
    for (int i = 0; i < 90; i++)
      if (at[i] != null) {
        boolean isRed = Character.isUpperCase(at[i].piece);
        int own = isRed ? red : black, other = isRed ? black : red;
        boolean captioned =
            !darkFaces && controls.get(i) && OverlayFilter.hasCountBelow(board, at[i], grid);
        if (captioned) review.set(i);
        boolean wrongFace = own >= 0 && colourDistance(colours[i], own) > 134;
        if (controls.get(i) && darkFaces
            || wrongFace && (captioned || other >= 0 && colourDistance(colours[i], other) > 107)) {
          review.set(i);
          cells[i / 9][i % 9] = ' ';
          removed++;
        }
      }
    return removed;
  }

  private static int faceColour(Box[] at, int[] colours, boolean red) {
    int count = 0, max = 0, centre = -1;
    for (int i = 0; i < 90; i++)
      if (at[i] != null && Character.isUpperCase(at[i].piece) == red) {
        count++;
        int neighbours = 0;
        for (int j = 0; j < 90; j++)
          if (at[j] != null
              && Character.isUpperCase(at[j].piece) == red
              && colourDistance(colours[i], colours[j]) < 50) neighbours++;
        if (neighbours > max) {
          max = neighbours;
          centre = colours[i];
        }
      }
    return max >= 3 && max * 3 >= count * 2 ? centre : -1;
  }

  private static int colourDistance(int a, int b) {
    int r = Math.abs((a >> 16 & 255) - (b >> 16 & 255)),
        g = Math.abs((a >> 8 & 255) - (b >> 8 & 255)),
        bl = Math.abs((a & 255) - (b & 255));
    return (Math.max(r, Math.max(g, bl)) * 2 + r + g + bl) / 4;
  }

  // Check repeated grid lines independently of a lone piece-like object or app badge.
  private static boolean visibleGrid(Bitmap image, Box b) {
    int w = image.getWidth(), h = image.getHeight();
    int[] pixels = new int[w * h];
    image.getPixels(pixels, 0, w, 0, 0, w, h);
    float sx = b.w / 8, sy = b.h / 9, left = b.cx - b.w / 2, top = b.cy - b.h / 2;
    int vertical = 0, horizontal = 0;
    for (int axis = 0; axis < 2; axis++) {
      boolean v = axis == 0;
      int lines = v ? 9 : 10, gaps = v ? 9 : 8;
      for (int n = 1; n < lines - 1; n++) {
        int best = 0;
        for (int offset = -2; offset <= 2; offset++) {
          int hits = 0;
          for (int g = 0; g < gaps; g++) {
            if (v && g == 4) continue;
            float x = left + (v ? n + offset * .038f : g + .5f) * sx,
                y = top + (v ? g + .5f : n + offset * .038f) * sy;
            int dx = v ? Math.max(2, Math.round(sx * .075f)) : 0,
                dy = v ? 0 : Math.max(2, Math.round(sy * .075f));
            int ix = Math.round(x), iy = Math.round(y);
            if (ix - dx < 0 || iy - dy < 0 || ix + dx >= w || iy + dy >= h) continue;
            int p = iy * w + ix, d = dy * w + dx;
            int m = lum(pixels[p]), a = lum(pixels[p - d]) - m, c = lum(pixels[p + d]) - m;
            if ((a > 9 && c > 9) || (a < -9 && c < -9)) hits++;
          }
          best = Math.max(best, hits);
        }
        if (best >= 5) {
          if (v) vertical++;
          else horizontal++;
        }
      }
    }
    return vertical >= 4 && horizontal >= 5;
  }

  private static int lum(int p) {
    return (77 * (p >> 16 & 255) + 150 * (p >> 8 & 255) + 29 * (p & 255)) >> 8;
  }

  @Override
  public void close() throws OrtException {
    session.close();
  }
}
