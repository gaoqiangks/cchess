package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.test.InstrumentationTestCase;
import java.util.BitSet;
import org.tchess.mobile.RakuXqPhotoReader.Result;

public class BroadcastBoardTest extends InstrumentationTestCase {
  private Bitmap screenshot;

  @Override protected void setUp() throws Exception {
    super.setUp();
    screenshot = Bitmap.createBitmap(640, 1280, Bitmap.Config.ARGB_8888);
    screenshot.eraseColor(Color.BLACK);
    // Vary the colours across both panels to stand in for a textured camera feed.
    int[] pixels = new int[640 * 360];
    for (int y = 0; y < 360; y++) {
      for (int x = 0; x < 640; x++) {
        pixels[y * 640 + x] = Color.rgb(x < 320 ? 220 : 80, 96 + y % 150, 96 + x % 150);
        if ((x + y) % 2 == 0) pixels[y * 640 + x] -= 0x101010;
      }
    }
    screenshot.setPixels(pixels, 0, 640, 0, 260, 640, 360);
    Paint control = new Paint();
    control.setColor(Color.WHITE);
    new Canvas(screenshot).drawCircle(590, 650, 30, control);
  }

  @Override protected void tearDown() throws Exception {
    screenshot.recycle();
    super.tearDown();
  }

  private static Result view(int turns) {
    return new Result(Position.parse(Position.START).cells, new BitSet(), turns == 2, true, false, .6f);
  }

  public void testChecksBothSidesAtOriginalResolution() throws Exception {
    assertEquals(new Rect(0, 260, 640, 620), BroadcastBoard.findFrame(screenshot));
    for (boolean left : new boolean[] {true, false}) {
      StringBuilder calls = new StringBuilder();
      Detector.Recognition result = BroadcastBoard.read(screenshot, (panel, turns) -> {
        assertEquals(360, panel.getWidth());
        assertEquals(360, panel.getHeight());
        boolean onLeft = Color.red(panel.getPixel(180, 180)) > 120;
        calls.append(onLeft ? 'L' : 'R').append(turns);
        return onLeft == left ? view(turns) : null;
      });
      assertNotNull(result);
      assertEquals(Position.START, new Position(result.board, true).fen());
      assertFalse(result.imageFlipped);
      assertEquals(left ? "L0L2R0" : "L0R0R2", calls.toString());
      assertFalse(screenshot.isRecycled());
    }
  }

  public void testUncertainOrConflictingPanelsFallBack() throws Exception {
    assertNull(BroadcastBoard.read(screenshot, (panel, turns) -> view(turns)));
    assertNull(BroadcastBoard.read(screenshot, (panel, turns) -> {
      Result read = view(turns);
      if (turns == 2) read.board[0][1] = ' ';
      return read;
    }));
    assertNull(BroadcastBoard.read(screenshot, (panel, turns) ->
        turns == 0 ? view(turns) : null));
    assertNull(BroadcastBoard.read(screenshot, (panel, turns) ->
        new Result(view(turns).board, new BitSet(), false, false, true, .65f)));
  }

  public void testNoShortcutForMultipleFramesOrFullScreen() throws Exception {
    Paint white = new Paint();
    white.setColor(Color.WHITE);
    new Canvas(screenshot).drawRect(0, 700, 640, 1060, white);
    assertNull(BroadcastBoard.findFrame(screenshot));
    screenshot.eraseColor(Color.WHITE);
    assertNull(BroadcastBoard.findFrame(screenshot));
    screenshot.eraseColor(Color.BLACK);
    assertNull(BroadcastBoard.findFrame(screenshot));
  }
}
