package org.tchess.mobile;

import android.graphics.*;
import android.test.InstrumentationTestCase;
import java.util.Arrays;

public class PrintedDiagramsTest extends InstrumentationTestCase {
  private float[] logits(int style) {
    float[] values = new float[90 * 61];
    Arrays.fill(values, -8f);
    for (int square = 0; square < 90; square++) values[square * 61 + 1 + style * 15] = 5;
    return values;
  }

  private void piece(float[] values, int square, int style, char p, float logit) {
    int offset = square * 61 + 1 + style * 15;
    values[offset] = -3;
    values[offset + ".kabrncpKABRNCP".indexOf(p)] = logit;
  }

  public void testWarmPaperThresholdIncludesLastSample() {
    Bitmap page = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
    try {
      page.eraseColor(Color.rgb(204, 188, 170));
      // 507 of the 576 samples must be warm, including the last one here.
      for (int i = 0; i < 69; i++) page.setPixel(i % 24, i / 24, Color.WHITE);
      assertTrue(AncientBookBoards.warmPaper(page));
      page.setPixel(23, 23, Color.WHITE);
      assertFalse(AncientBookBoards.warmPaper(page));
    } finally {
      page.recycle();
    }
  }

  public void testPrintedGridFindsRanksWhenRiverIsWider() {
    Bitmap im = Bitmap.createBitmap(470, 535, Bitmap.Config.ARGB_8888);
    try {
      Canvas c = new Canvas(im);
      c.drawColor(Color.WHITE);
      Paint pen = new Paint();
      pen.setColor(Color.BLACK);
      pen.setStrokeWidth(3);
      int[] ys = {28, 77, 126, 175, 224, 307, 356, 405, 454, 503};
      for (int y : ys) c.drawLine(40, y, 432, y, pen);
      for (int x = 40; x <= 432; x += 49) {
        c.drawLine(x, ys[0], x, ys[4], pen);
        c.drawLine(x, ys[5], x, ys[9], pen);
      }
      for (int y : new int[] {0, 7}) {
        c.drawLine(187, ys[y], 285, ys[y + 2], pen);
        c.drawLine(285, ys[y], 187, ys[y + 2], pen);
      }
      pen.setStyle(Paint.Style.STROKE);
      c.drawRect(7, 9, 459, 527, pen);
      PrintedGrid grid = PrintedGrid.fit(im, new Rect(0, 0, 470, 535));
      assertNotNull(grid);
      for (int i = 0; i < 90; i++) {
        assertEquals(40f + 49 * (i % 9), grid.x[i], 4f);
        assertEquals((float) ys[i / 9], grid.y[i], 4f);
      }
      assertSame(grid, grid.alignBookRiver(im));
      // Simulate the fit starting at a horizontal page frame one rank before the board.
      for (int i = 0; i < 45; i++) grid.y[i] -= 49;
      PrintedGrid repaired = grid.alignBookRiver(im);
      assertNotSame(grid, repaired);
      for (int i = 0; i < 90; i++) assertEquals((float) ys[i / 9], repaired.y[i], 4f);
    } finally {
      im.recycle();
    }
  }

  public void testLessonCanShowPiecesWithoutKings() {
    float[] values = logits(2);
    piece(values, 12, 2, 'N', 9);
    piece(values, 72, 2, 'c', 9);
    Detector.Recognition result = PrintedDiagrams.decode(values);
    assertNotNull(result);
    assertFalse(result.imageFlipped);
    assertEquals('N', result.board[1][3]);
    assertEquals('c', result.board[8][0]);
  }

  public void testUnreadPrintedCounterRequiresConfidentOccupancy() {
    for (int style = 0; style < 4; style++) {
      float[] values = logits(style);
      piece(values, 3, style, 'k', 12);
      piece(values, 13, style, 'P', 12);
      piece(values, 88, style, 'R', 12);
      Detector.Recognition empty = PrintedDiagrams.decode(values.clone());
      assertEquals(' ', empty.board[8][4]);
      for (char piece : new char[]{'B', 'N', 'R', 'C'}) piece(values, 76, style, piece, 9);
      Detector.Recognition filled = PrintedDiagrams.decode(values.clone());
      assertEquals('K', filled.board[8][4]);
      assertTrue(filled.inferredGeneral);
      assertTrue(filled.review.get(76));
      for (char piece : new char[]{'B', 'N', 'R', 'C'}) piece(values, 66, style, piece, 9);
      Detector.Recognition ambiguous = PrintedDiagrams.decode(values);
      assertEquals(' ', ambiguous.board[8][4]);
    }
  }

  public void testGratingWithOnlyRepeatedKingGlyphsIsRejected() {
    float[] values = logits(0);
    piece(values, 84, 0, 'K', 8);
    piece(values, 85, 0, 'K', 9);
    assertNull(PrintedDiagrams.decode(values));
    assertNull(PrintedDiagrams.decode(logits(3)));
  }

  public void testWoodcutUsesPalacesToReviewAmbiguousPiece() {
    float[] values = logits(0);
    piece(values, 4, 0, 'k', 10);
    piece(values, 85, 0, 'K', 10);
    piece(values, 53, 0, 'k', 8);
    piece(values, 53, 0, 'n', 7);
    Detector.Recognition result = PrintedDiagrams.decode(values);
    assertNotNull(result);
    assertEquals('n', result.board[5][8]);
    assertTrue(result.review.get(53));
    assertFalse(result.imageFlipped);
  }

  public void testPerspectiveMapsAllFourCornersAndKeepsTheirOrder() {
    Bitmap im = Bitmap.createBitmap(410, 360, Bitmap.Config.ARGB_8888);
    try {
      Canvas c = new Canvas(im);
      c.drawColor(Color.GRAY);
      Paint p = new Paint();
      float[] xy = {70, 60, 330, 28, 382, 310, 20, 285};
      int[] colors = {Color.RED, Color.YELLOW, Color.BLUE, Color.GREEN};
      for (int k = 0; k < 4; k++) {
        p.setColor(colors[k]);
        c.drawCircle(xy[k * 2], xy[k * 2 + 1], 10, p);
      }
      Bitmap flat = PhotoPlanes.flatten(im, xy);
      assertNotNull(flat);
      try {
        int[] dest = {32, 32, 575, 32, 575, 642, 32, 642};
        for (int k = 0; k < 4; k++)
          assertEquals(colors[k], flat.getPixel(dest[2 * k], dest[2 * k + 1]));
        assertFalse(PhotoPlanes.textured(im));
      } finally {
        flat.recycle();
      }
    } finally {
      im.recycle();
    }
  }
}
