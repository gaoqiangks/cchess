package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class TianTianMoveMarkerTest extends InstrumentationTestCase {
  private static final int STEP = 64;
  private static final int BOARD_COLOR = Color.rgb(226, 192, 145);

  private static final class Diagram {
    final Bitmap image = Bitmap.createBitmap(STEP * 9, STEP * 10, Bitmap.Config.ARGB_8888);
    final Canvas canvas = new Canvas(image);
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final float[] xs = new float[90], ys = new float[90];
    final Detector.Recognition result;

    Diagram(String fen, boolean flipped) {
      result = new Detector.Recognition(Position.parse(fen).cells, new BitSet(), flipped);
      canvas.drawColor(BOARD_COLOR);
      for (int i = 0; i < 90; i++) {
        xs[i] = STEP * (.5f + i % 9);
        ys[i] = STEP * (.5f + i / 9);
        int cell = flipped ? 89 - i : i;
        char piece = result.board[cell / 9][cell % 9];
        if (piece != ' ') disc(i, .45f, Character.isUpperCase(piece) ? Color.LTGRAY : Color.DKGRAY);
      }
    }

    void disc(int i, float radius, int color) {
      paint.setColor(color);
      canvas.drawCircle(xs[i], ys[i], radius * STEP, paint);
    }

    void ring(int i, float radius) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(.023f * STEP);
      disc(i, radius, Color.WHITE);
      paint.setStyle(Paint.Style.FILL);
    }

    void mark(int i) {
      disc(i, .078f, Color.WHITE);
      ring(i, .205f);
    }

    Boolean turn() {
      return TianTianMoveMarker.infer(image, result, xs, ys, STEP, STEP);
    }
  }

  public void testDotNeedsOuterRingAndUniqueEmptyIntersection() {
    Diagram d = new Diagram("4k4/3Pa4/3a4N/9/9/9/5p3/B8/4AK3/3A2B2", false);
    try {
      assertNull(d.turn());
      d.disc(60, .078f, Color.WHITE);
      assertNull(d.turn());
      d.ring(60, .205f);
      assertEquals(Boolean.TRUE, d.turn());
      d.mark(46);
      assertNull(d.turn());
    } finally {
      d.image.recycle();
    }
  }

  public void testBlackAtBottomAndEmptyRing() {
    Diagram d = new Diagram("3AK4/4A4/9/1p6P/4n4/8N/4p4/3aba3/9/4k4", true);
    try {
      d.ring(42, .205f);
      assertNull(d.turn());
      d.mark(42);
      assertEquals(Boolean.FALSE, d.turn());
    } finally {
      d.image.recycle();
    }
  }

  public void testOutsideHaloResolvesTwoPossibleMovers() {
    Diagram d = new Diagram("3k5/9/9/9/R8/9/2r6/9/9/5K3", false);
    try {
      d.mark(Position.square("c5", 0));
      assertNull(d.turn());
      d.ring(Position.square("a5", 0), .50f);
      assertEquals(Boolean.FALSE, d.turn());
      d.ring(Position.square("c3", 0), .50f);
      assertNull(d.turn());
    } finally {
      d.image.recycle();
    }
  }
}
