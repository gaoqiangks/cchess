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
    File model = new File(ctx.getFilesDir(), "yolov11-v2.onnx");
    unpack(ctx, "model/yolov11.onnx", model);
    env = OrtEnvironment.getEnvironment();
    try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
      opts.setIntraOpNumThreads(Math.min(3, Runtime.getRuntime().availableProcessors()));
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

  char[][] recognize(Bitmap image) throws Exception {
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
        float score = 0.5f;
        for (int k = 0; k < LABELS.length(); k++) {
          float s = data.get((4 + k) * cols + i);
          if (s > score) {
            score = s;
            best = k;
          }
        }
        if (score > 0.5f)
          boxes.add(
              new Box(
                  LABELS.charAt(best),
                  data.get(i),
                  data.get(cols + i),
                  data.get(cols * 2 + i),
                  data.get(cols * 3 + i),
                  score));
      }
      return place(boxes);
    }
  }

  static char[][] place(List<Box> boxes) {
    boxes.sort((a, b) -> Float.compare(b.score, a.score));
    Box board = null;
    for (Box b : boxes) if (b.piece == '0' && (board == null || b.score > board.score)) board = b;
    if (board == null || board.w <= 0 || board.h <= 0)
      throw new IllegalArgumentException("未找到完整棋盘，请选择含完整棋盘的清晰图片");
    char[][] a = Position.empty();
    int count = 0;
    for (Box b : boxes) {
      if (b.piece == '0') continue;
      int x = Math.round((b.cx - board.cx) * 8 / board.w + 4),
          y = Math.round((b.cy - board.cy) * 9 / board.h + 4.5f);
      if (x >= 0 && x < 9 && y >= 0 && y < 10 && a[y][x] == ' ') {
        a[y][x] = b.piece;
        count++;
      }
    }
    if (count == 0) throw new IllegalArgumentException("找到了棋盘，但没有识别到棋子");
    String layout = com.sojourners.chess.board.ChessBoard.fenCode(a, null);
    return com.sojourners.chess.util.XiangqiUtils.isReverse(layout) ? Position.rotate(a) : a;
  }

  @Override
  public void close() throws OrtException {
    session.close();
  }
}
