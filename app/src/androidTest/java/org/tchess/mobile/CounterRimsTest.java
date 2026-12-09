package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class CounterRimsTest extends InstrumentationTestCase {
  public void testBlankCounterAndEmptyIntersectionAmongKnownCounters() {
    Bitmap image = Bitmap.createBitmap(500, 550, Bitmap.Config.ARGB_8888);
    try {
      Canvas canvas = new Canvas(image);
      Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      canvas.drawColor(Color.rgb(208, 173, 121));
      paint.setColor(Color.DKGRAY);
      for (int x = 50; x <= 450; x += 50) canvas.drawLine(x, 50, x, 500, paint);
      for (int y = 50; y <= 500; y += 50) canvas.drawLine(50, y, 450, y, paint);
      char[][] board = Position.empty();
      Detector.Box[] boxes = new Detector.Box[90];
      for (int i : new int[]{3, 19, 63, 67, 76, 85}) {
        int x = 50 + 50*(i % 9), y = 50 + 50*(i / 9);
        boolean light = i >= 63;
        paint.setColor(light ? Color.LTGRAY : Color.DKGRAY);
        canvas.drawCircle(x, y, 24, paint);
        paint.setColor(light ? Color.WHITE : Color.BLACK);
        canvas.drawCircle(x, y, 21, paint);
        if (i == 76 || i == 85) continue;
        paint.setColor(light ? Color.RED : Color.WHITE);
        canvas.drawLine(x - 6, y, x + 6, y, paint);
        char label = light ? 'R' : 'n';
        board[i / 9][i % 9] = label;
        boxes[i] = new Detector.Box(label, x, y, 48, 48, .95f);
      }
      BitSet unknown = new BitSet(), red = new BitSet(), black = new BitSet();
      CounterRims.find(image, new Detector.Box('0',250,275,400,450,1),
          boxes, board, unknown, red, black);
      assertEquals(2, unknown.cardinality());
      assertTrue(unknown.get(76));
      assertTrue(unknown.get(85));
      assertFalse(unknown.get(77));
      assertTrue(red.get(76));
      assertFalse(black.get(85));
    } finally {
      image.recycle();
    }
  }
}
