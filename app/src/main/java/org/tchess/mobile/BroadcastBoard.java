package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Rect;
import org.tchess.mobile.RakuXqPhotoReader.Result;

/** Looks for a single landscape video between dark bars in a portrait screenshot. */
final class BroadcastBoard {
  private BroadcastBoard() {}

  interface Reader {
    Result read(Bitmap panel, int quarterTurns) throws Exception;
  }

  static Detector.Recognition read(Bitmap image, Reader reader) throws Exception {
    Rect frame = findFrame(image);
    if (frame == null) return null;
    int side = frame.height();
    Detector.Recognition verified = null;
    for (int x : new int[] {0, frame.width() - side}) {
      Bitmap panel = Bitmap.createBitmap(image, x, frame.top, side, side);
      try {
        Result first = reader.read(panel, 0);
        if (first == null || first.boardConfidence < .35f) continue;
        // Leave two-board diagrams, incomplete views and uncertain results to the full reader.
        if (verified != null || !reliable(first) || !PhotoPlanes.textured(panel)) return null;
        Result reverse = reader.read(panel, 2);
        if (!reliable(reverse)) return null;
        verified = Detector.mergePhotograph(null, first, reverse, false);
        if (verified == null) return null;
      } finally {
        panel.recycle();
      }
    }
    return verified;
  }

  private static boolean reliable(Result r) {
    return r != null && r.accepted && !r.partial && r.boardConfidence >= .45f;
  }

  static Rect findFrame(Bitmap image) {
    int w = image.getWidth(), h = image.getHeight();
    if (w < 320 || h < 1.4f * w || h > 4 * w) return null;
    // Scan a small preview. Ignore player controls along the edges and stray light
    // pixels in the bars. Only the crop used by the model needs the original detail.
    int width = 128, height = Math.round((float) width * h / w);
    Bitmap sample = Bitmap.createScaledBitmap(image, width, height, true);
    int[] pixels = new int[width * height];
    try {
      sample.getPixels(pixels, 0, width, 0, 0, width, height);
    } finally {
      sample.recycle();
    }
    Rect frame = null;
    int start = -1, last = -1, gap = 0;
    for (int y = 0; y < height; y++) {
      int bright = 0;
      for (int x = width / 8; x < width * 7 / 8; x++) {
        int p = pixels[y * width + x];
        if ((p >> 16 & 255) + (p >> 8 & 255) + (p & 255) > 96) bright++;
      }
      if (bright >= width / 4) {
        if (gap >= 4) start = y;
        gap = 0;
        last = y;
      } else if (++gap == 4 && start >= 0) {
        int span = last + 1 - start;
        if (span >= .42f * width && span <= .70f * width) {
          if (frame != null) return null;
          frame = new Rect(0, Math.round((float) start * h / height), w,
              Math.round((float) (last + 1) * h / height));
        }
        start = -1;
      }
    }
    return frame;
  }
}
