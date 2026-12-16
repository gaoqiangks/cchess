package org.cchess.mobile;

import ai.onnxruntime.OrtEnvironment;
import android.graphics.*;
import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class RotatedPiecesTest extends InstrumentationTestCase {
  public void testPalaceOrderPreservesBothOrientationsAndRejectsExtraGenerals() throws Exception {
    // A uniform face has no character contrast, so the detector labels are used as-is.
    Bitmap image = Bitmap.createBitmap(720, 800, Bitmap.Config.ARGB_8888);
    image.eraseColor(0xffddbb77);
    try (RotatedPieces reader =
        new RotatedPieces(
            getInstrumentation().getTargetContext(), OrtEnvironment.getEnvironment(), 2)) {
      Detector.Box[] discs = new Detector.Box[90];
      discs[3] = new Detector.Box('K', 280, 40, 48, 48, .99f);
      discs[33] = new Detector.Box('P', 520, 280, 48, 48, .99f);
      assertNull(reader.read(image, discs, new BitSet()));
      discs[86] = new Detector.Box('k', 440, 760, 48, 48, .99f);
      BitSet review = new BitSet();
      review.set(10);
      char[][] board = reader.read(image, discs, review);
      assertNotNull(board);
      assertEquals('K', board[0][3]);
      assertEquals('k', board[9][5]);
      assertEquals('P', board[3][6]);
      assertTrue(review.get(10));
      assertTrue(review.get(33));
      discs[33] = new Detector.Box('k', 520, 280, 48, 48, .99f);
      assertNull(reader.read(image, discs, new BitSet()));
      discs[33] = null;
      discs[86] = new Detector.Box('a', 440, 760, 48, 48, .99f);
      assertNull(reader.read(image, discs, new BitSet()));
    } finally {
      image.recycle();
    }
  }

  public void testBothDuplicateGeneralsAreMarkedForReview() {
    char[][] cells = Position.empty();
    cells[0][3] = 'k';
    cells[0][4] = 'k';
    cells[9][5] = 'K';
    BitSet review = new BitSet();
    review.set(17);
    Detector.markDuplicateGenerals(cells, review);
    assertTrue(review.get(3));
    assertTrue(review.get(4));
    assertTrue(review.get(17));
    assertFalse(review.get(86));
    assertEquals(3, review.cardinality());
  }

  public void testReadsRotatedPrintedPiecesOfBothSides() throws Exception {
    Bitmap image = Bitmap.createBitmap(720, 800, Bitmap.Config.ARGB_8888);
    try (RotatedPieces reader =
        new RotatedPieces(
            getInstrumentation().getTargetContext(), OrtEnvironment.getEnvironment(), 2)) {
      Canvas c = new Canvas(image);
      c.drawColor(0xffd8b67e);
      Detector.Box[] discs = new Detector.Box[90];
      int[] squares = {4, 24, 68, 85};
      String letters = "将马車帅";
      int[] angles = {35, 150, 230, 90};
      for (int j = 0; j < squares.length; j++) {
        int i = squares[j], x = 40 + i % 9 * 80, y = 40 + i / 9 * 80;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xfff2dfb0);
        c.drawCircle(x, y, 32, p);
        p.setColor(j >= 2 ? 0xffab2424 : 0xff242424);
        p.setTextSize(39);
        p.setTextAlign(Paint.Align.CENTER);
        c.save();
        c.rotate(angles[j], x, y);
        c.drawText(letters.substring(j, j + 1), x, y - (p.ascent() + p.descent()) / 2, p);
        c.restore();
        discs[i] = new Detector.Box('?', x, y, 64, 64, .99f);
      }
      char[][] board = reader.read(image, discs, new BitSet());
      assertNotNull(board);
      assertEquals('k', board[0][4]);
      assertEquals('n', board[2][6]);
      assertEquals('R', board[7][5]);
      assertEquals('K', board[9][4]);
    } finally {
      image.recycle();
    }
  }
}
