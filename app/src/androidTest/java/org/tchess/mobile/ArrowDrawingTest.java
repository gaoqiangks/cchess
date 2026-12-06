package org.tchess.mobile;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.test.InstrumentationTestCase;
import java.util.Collections;

public final class ArrowDrawingTest extends InstrumentationTestCase {
  public void testWidthChangesBothHeadAndShaftWithoutMovingPoint() {
    Bitmap image = Bitmap.createBitmap(320, 100, Bitmap.Config.ARGB_8888);
    try {
      Canvas c = new Canvas(image);
      Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      int priorShaft = 0, priorHead = 0;
      for (int percent : new int[] {50, 100, 200}) {
        image.eraseColor(0);
        BoardView.drawArrowShape(c, paint, 10, 50, 300, 50, 100, percent, "", Color.WHITE);
        int shaft = thickness(image, 100);
        int head = 0;
        for (int x = 100; x < 300; x++) head = Math.max(head, thickness(image, x));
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

  public void testLabelsFitInsideTriangularHeadsAndStayUpright() {
    float[][] directions = {{1, 0}, {0, 1}, {.6f, .8f}, {.8f, -.6f}};
    String[] labels = {"17", "20", "12·20", "2"};
    for (int width : new int[] {50, 100, 200}) {
      for (int i = 0; i < directions.length; i++) {
        float ux = directions[i][0], uy = directions[i][1];
        float length = i < 2 ? 68 : 230; // At a 100 px grid step, the shortest move is one square.
        int[] forward = checkHead(ux, uy, length, width, labels[i]);
        int[] reverse = checkHead(-ux, -uy, length, width, labels[i]);
        int normalDifference = 0, upsideDownDifference = 0;
        for (int j = 0; j < forward.length; j++) {
          normalDifference += Math.abs(forward[j] - reverse[j]);
          upsideDownDifference += Math.abs(forward[j] - reverse[reverse.length - 1 - j]);
        }
        assertTrue("digit orientation changed with the arrow: " + labels[i],
            normalDifference < upsideDownDifference);
      }
    }
  }

  private static int[] checkHead(float ux, float uy, float length, int width, String label) {
    final int side = 320;
    Bitmap image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
    try {
      float tipX = side / 2f + ux * length / 2, tipY = side / 2f + uy * length / 2;
      float startX = tipX - ux * length, startY = tipY - uy * length;
      Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      Canvas canvas = new Canvas(image);
      int[] mask = new int[side * side], labelled = new int[side * side];
      // The same label with matching ink preserves the measured head size without any letter cutouts.
      paint.setColor(Color.BLUE);
      BoardView.drawArrowShape(canvas, paint, startX, startY, tipX, tipY, 100, width, label, Color.BLUE);
      image.getPixels(mask, 0, side, 0, 0, side, side);
      image.eraseColor(0);
      paint.setColor(Color.BLUE);
      BoardView.drawArrowShape(canvas, paint, startX, startY, tipX, tipY, 100, width, label, Color.RED);
      image.getPixels(labelled, 0, side, 0, 0, side, side);

      // The widest cross-section of the painted arrow is the base of its triangular head.
      float halfWidth = 0, baseDepth = 0;
      Rect ink = new Rect();
      int strongPixels = 0;
      for (int i = 0; i < mask.length; i++) {
        int x = i % side, y = i / side;
        if (Color.alpha(mask[i]) >= 128) {
          float dx = tipX - (x + .5f), dy = tipY - (y + .5f);
          float cross = Math.abs(dx * uy - dy * ux);
          float back = dx * ux + dy * uy;
          if (cross > halfWidth + .01f || (Math.abs(cross - halfWidth) < .01f && back > baseDepth)) {
            halfWidth = cross;
            baseDepth = back;
          }
        }
        if (Color.red(labelled[i]) > 96) {
          ink.union(x, y, x + 1, y + 1);
          strongPixels++;
        }
      }

      String sample = label + " at " + width + "%, direction " + ux + "," + uy;
      assertTrue("number is legible: " + sample, strongPixels >= label.length() * 3);
      for (int i = 0; i < mask.length; i++) {
        if (Color.red(labelled[i]) < 16) continue;
        float dx = tipX - (i % side + .5f), dy = tipY - (i / side + .5f);
        float back = dx * ux + dy * uy;
        float cross = Math.abs(dx * uy - dy * ux);
        assertTrue("ink beyond the arrow head: " + sample,
            back >= 0 && back <= baseDepth + 2 &&
            cross <= (back + 1) * (halfWidth + 1) / Math.max(1, baseDepth - 1) + 1);
        assertTrue("ink touches the outside: " + sample,
            Color.alpha(mask[i]) > 192 && Color.alpha(mask[i - 1]) > 32 &&
            Color.alpha(mask[i + 1]) > 32 && Color.alpha(mask[i - side]) > 32 &&
            Color.alpha(mask[i + side]) > 32);
      }
      // Downsample the actual ink for comparison across opposite arrow directions and positions.
      int[] glyph = new int[12 * 12];
      int[] counts = new int[glyph.length];
      for (int y = ink.top; y < ink.bottom; y++) {
        for (int x = ink.left; x < ink.right; x++) {
          int cell = ((y - ink.top) * 12 / ink.height()) * 12 + (x - ink.left) * 12 / ink.width();
          glyph[cell] += Color.red(labelled[y * side + x]);
          counts[cell]++;
        }
      }
      for (int i = 0; i < glyph.length; i++) glyph[i] /= Math.max(1, counts[i]);
      return glyph;
    } finally {
      image.recycle();
    }
  }

  public void testOverlappingNumbersAtBoardEdgeInBothOrientations() {
    Context target = getInstrumentation().getTargetContext();
    Context isolated = new ContextWrapper(target) {
      @Override public Context getApplicationContext() { return this; }
      @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return target.getSharedPreferences("arrowDrawingTest", mode);
      }
    };
    Preferences prefs = new Preferences(isolated);
    BoardView board = new BoardView(target, prefs, null);
    // Red's cannon and Black's recapture share a destination. The branch repeats the cannon path.
    Engine.Info line = Engine.Info.parse("info pv b2b9 a9b9");
    board.hints = MoveArrow.recommendations(board.position, Collections.singleton(line), 2);
    assertEquals(2, board.hints.size());
    board.branches = Collections.singletonList(MoveArrow.branch("b2b9", 2));
    String[] kinds = {"First", "Reply", "Branch"};
    int[] inks = {0xfff101f2, 0xff05feee, 0xff91f609};
    for (int i = 0; i < kinds.length; i++) {
      prefs.set("ink" + kinds[i], String.format(java.util.Locale.ROOT, "#%06X", inks[i] & 0xffffff));
      prefs.set("opacity" + kinds[i], 100);
    }
    prefs.set("arrowNumbers", true);
    Bitmap rendered = Bitmap.createBitmap(910, 1026, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(rendered);
    int[] pixels = new int[rendered.getWidth() * rendered.getHeight()];
    try {
      for (int percent : new int[] {50, 200}) {
        prefs.set("arrowWidthPercent", percent);
        for (boolean flipped : new boolean[] {false, true}) {
          board.flipped = flipped;
          board.drawBoard(c, 910, 1026);
          rendered.getPixels(pixels, 0, 910, 0, 0, 910, 1026);
          Rect[] bounds = {new Rect(), new Rect(), new Rect()};
          for (int j = 0; j < pixels.length; j++) {
            for (int k = 0; k < inks.length; k++) {
              if (pixels[j] == inks[k]) {
                int x = j % 910, y = j / 910;
                bounds[k].union(x, y, x + 1, y + 1);
              }
            }
          }
          float tx = flipped ? 755 : 155, ty = flipped ? 963 : 63;
          for (int i = 0; i < bounds.length; i++) {
            Rect ink = bounds[i];
            assertTrue("each arrow has visible ink: " + kinds[i], ink.width() >= 2 && ink.height() >= 4);
            assertTrue("near the shared destination", Math.hypot(ink.centerX() - tx,
                ink.centerY() - ty) < 175);
            for (int j = 0; j < i; j++) assertFalse(Rect.intersects(ink, bounds[j]));
          }
        }
      }
    } finally {
      rendered.recycle();
    }
  }
}
