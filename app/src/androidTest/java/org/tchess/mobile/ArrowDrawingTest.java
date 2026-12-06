package org.tchess.mobile;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.test.InstrumentationTestCase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ArrowDrawingTest extends InstrumentationTestCase {
  public void testWidthChangesBothHeadAndShaftWithoutMovingPoint() {
    Bitmap image = Bitmap.createBitmap(320, 100, Bitmap.Config.ARGB_8888);
    try {
      Canvas c = new Canvas(image);
      Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      int priorShaft = 0, priorHead = 0;
      for (int percent : new int[] {50, 100, 200}) {
        image.eraseColor(0);
        BoardView.drawArrowShape(c, paint, 10, 50, 300, 50, 100, percent);
        int shaft = thickness(image, 100), head = thickness(image, 285);
        assertTrue("shaft widens at " + percent, shaft > priorShaft);
        assertTrue("head widens at " + percent, head > priorHead && head > shaft);
        assertTrue(image.getPixel(298, 50) != 0);
        assertEquals(0, image.getPixel(301, 50));
        priorShaft = shaft;
        priorHead = head;
      }
    } finally {
      image.recycle();
    }
  }

  private static int thickness(Bitmap bitmap, int x) {
    int count = 0;
    for (int y = 0; y < bitmap.getHeight(); y++)
      if ((bitmap.getPixel(x, y) >>> 24) > 127) count++;
    return count;
  }

  public void testOverlappingNumbersAtCornerInBothOrientations() {
    Context target = getInstrumentation().getTargetContext();
    Context isolated = new ContextWrapper(target) {
      @Override public Context getApplicationContext() { return this; }
      @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return target.getSharedPreferences("arrowDrawingTest", mode);
      }
    };
    Preferences prefs = new Preferences(isolated);
    BoardView board = new BoardView(target, prefs, null);
    board.branches = Arrays.asList(
        MoveArrow.branch("a0i0", 1), MoveArrow.branch("a0i0", 2), MoveArrow.branch("i9i0", 3));
    Bitmap rendered = Bitmap.createBitmap(910, 1026, Bitmap.Config.ARGB_8888);
    final List<RectF> badges = new ArrayList<>();
    Canvas c = new Canvas(rendered) {
      @Override public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        badges.add(new RectF(rect));
        super.drawRoundRect(rect, rx, ry, paint);
      }
    };
    try {
      for (int percent : new int[] {50, 200}) {
        prefs.set("arrowWidthPercent", percent);
        for (boolean flipped : new boolean[] {false, true}) {
          board.flipped = flipped;
          badges.clear();
          board.drawBoard(c, 910, 1026);
          int size = badges.size();
          assertTrue(size >= 3);
          float tx = flipped ? 55 : 855, ty = flipped ? 63 : 963;
          for (int i = size - 3; i < size; i++) {
            RectF badge = badges.get(i);
            assertTrue(new RectF(0, 0, 910, 1026).contains(badge));
            assertTrue("near the shared destination", Math.hypot(badge.centerX() - tx,
                badge.centerY() - ty) < 125);
            for (int j = size - 3; j < i; j++) assertFalse(RectF.intersects(badge, badges.get(j)));
          }
        }
      }
    } finally {
      rendered.recycle();
    }
  }
}
