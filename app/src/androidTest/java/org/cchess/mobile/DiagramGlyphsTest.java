package org.cchess.mobile;

import android.graphics.*;
import android.test.InstrumentationTestCase;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Render an unfamiliar position and both counter conventions without bundling source photographs.
 */
public class DiagramGlyphsTest extends InstrumentationTestCase {
  private static final String SYMBOLS = "rnbakcpRNBAKCP";
  private static final String LETTERS = "车马象士将炮卒车马相仕帅炮兵";

  private Bitmap draw(char[][] board, boolean redDiscs) {
    Bitmap image = Bitmap.createBitmap(510, 590, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(image);
    canvas.drawColor(Color.WHITE);
    Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    ink.setStrokeWidth(2);
    for (int y = 0; y < 10; y++) canvas.drawLine(43, 55 + y * 52, 459, 55 + y * 52, ink);
    for (int x = 0; x < 9; x++) {
      int file = 43 + x * 52;
      canvas.drawLine(file, 55, file, 263, ink);
      canvas.drawLine(file, 315, file, 523, ink);
      if (x == 0 || x == 8) canvas.drawLine(file, 263, file, 315, ink);
    }
    for (int first : new int[] {0, 7}) {
      canvas.drawLine(199, 55 + first * 52, 303, 55 + (first + 2) * 52, ink);
      canvas.drawLine(303, 55 + first * 52, 199, 55 + (first + 2) * 52, ink);
    }
    ink.setTextSize(33);
    ink.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    Rect bounds = new Rect();
    for (int j = 0; j < 90; j++) {
      char piece = board[j / 9][j % 9];
      if (piece == ' ') continue;
      boolean red = Character.isUpperCase(piece);
      int x = 43 + (j % 9) * 52, y = 55 + (j / 9) * 52;
      boolean light = red && !redDiscs;
      ink.setColor(Color.BLACK);
      canvas.drawCircle(x, y, 23, ink);
      ink.setColor(light ? Color.WHITE : red ? Color.rgb(212, 15, 20) : Color.BLACK);
      canvas.drawCircle(x, y, 22, ink);
      String glyph = String.valueOf(LETTERS.charAt(SYMBOLS.indexOf(piece)));
      ink.getTextBounds(glyph, 0, 1, bounds);
      ink.setColor(light ? Color.BLACK : Color.WHITE);
      canvas.drawText(glyph, x - bounds.exactCenterX(), y - bounds.exactCenterY(), ink);
    }
    return image;
  }

  private Detector.Recognition draft(char[][] cells, boolean flipped) {
    Detector.Recognition result = new Detector.Recognition(cells, new BitSet(), flipped);
    result.sourceGrid = PrintedGrid.fromBox(new Detector.Box('0', 251, 289, 416, 468, 1),
        0, 0, 1, 1);
    return result;
  }

  public void testMatchingExtraElephantStaysInDraftInBothOrientations() {
    char[][] cells = Position.parse("3k5/9/9/9/5N3/9/9/4B4/9/2B1K3B").cells;
    for (boolean flipped : new boolean[] {false, true}) {
      Bitmap image = draw(flipped ? Position.rotate(cells) : cells, !flipped);
      try {
        Detector.Recognition result = draft(cells, flipped);
        assertTrue(BoardGlyphs.confirmExcess(image, result));
        assertFalse(result.playable());
        assertTrue(result.problem().contains("红相"));
        assertEquals(3, result.review.cardinality());
        for (int i : new int[] {67, 83, 89}) assertTrue(result.review.get(i));
        assertEquals('N', result.board[4][5]);
      } finally {
        image.recycle();
      }
    }
  }

  public void testDifferentOrBlankFacesDoNotConfirmAThirdRook() {
    char[][] board = Position.parse(Position.START).cells;
    Bitmap image = draw(board, true);
    try {
      board[9][7] = 'R';  // The real counter next to the corner rook is a horse.
      Detector.Recognition result = draft(board, false);
      assertFalse(BoardGlyphs.confirmExcess(image, result));
      image.eraseColor(Color.WHITE);
      assertFalse(BoardGlyphs.confirmExcess(image, result));
      assertTrue(result.review.isEmpty());
    } finally {
      image.recycle();
    }
  }

  private void check(String fen, boolean flipped, boolean redDiscs) throws Exception {
    Position goal = Position.parse(fen);
    assertNull(goal.engineProblem());
    Bitmap image = draw(flipped ? Position.rotate(goal.cells) : goal.cells, redDiscs);
    try (Detector detector = new Detector(getInstrumentation().getTargetContext(), 2)) {
      Detector.Recognition result = detector.read(image);
      assertTrue(result.playable());
      assertEquals(flipped, result.imageFlipped);
      for (int row = 0; row < 10; row++)
        assertTrue("rank " + row, Arrays.equals(goal.cells[row], result.board[row]));
    } finally {
      image.recycle();
    }
  }

  public void testOutlinedArmyAtInitialPosition() throws Exception {
    check(Position.START, false, false);
  }

  public void testRedDiscsAtTopRetainPawnAndHorse() throws Exception {
    check("4k4/9/9/2p6/9/3N5/6P2/2R6/4p4/5K3 w - - 0 1", true, true);
  }

  private void checkScan(boolean flipped, int ink, int paper) throws Exception {
    Position goal = Position.parse("3ak4/4a4/4b1c2/2p3p2/9/4N4/8P/2C1B4/4A1n2/3AK4 w - - 0 1");
    assertNull(goal.engineProblem());
    Bitmap image = draw(flipped ? Position.rotate(goal.cells) : goal.cells, false);
    try (Detector detector = new Detector(getInstrumentation().getTargetContext(), 2)) {
      int[] row = new int[image.getWidth()];
      for (int y = 0; y < image.getHeight(); y++) {
        image.getPixels(row, 0, row.length, 0, y, row.length, 1);
        for (int x = 0; x < row.length; x++) {
          int grey = ink + (paper - ink) * Color.green(row[x]) / 255;
          row[x] = Color.rgb(grey, grey, grey);
        }
        image.setPixels(row, 0, row.length, 0, y, row.length, 1);
      }
      Detector.Recognition result = detector.read(image);
      assertEquals(flipped, result.imageFlipped);
      assertTrue(Arrays.deepEquals(goal.cells, result.board));
    } finally {
      image.recycle();
    }
  }

  public void testFadedDiscsAndOutlines() throws Exception {
    checkScan(false, 104, 236);
  }

  public void testFadedDiscsFlipped() throws Exception {
    checkScan(true, 116, 224);
  }

  public void testColouredDiscPreventsGreyReinterpretation() {
    Bitmap image = draw(Position.parse(Position.START).cells, false);
    try {
      PrintedGrid grid = PrintedGrid.fit(image, new Rect(0, 0, image.getWidth(), image.getHeight()));
      assertNotNull(grid);
      float[] tiles = PrintedDiagrams.tiles(image, grid.regularDiagram());
      assertNull(PrintedDiagrams.ScanLevels.estimate(tiles));
      for (int i = 0; i < tiles.length; i++) tiles[i] = .40f + .54f * tiles[i];
      assertNotNull(PrintedDiagrams.ScanLevels.estimate(tiles));
      // Keep the green channel unchanged, but tint the first counter red.
      Arrays.fill(tiles, 0, 40 * 40, .95f);
      assertNull(PrintedDiagrams.ScanLevels.estimate(tiles));
      Arrays.fill(tiles, .85f);
      assertNull(PrintedDiagrams.ScanLevels.estimate(tiles));
    } finally {
      image.recycle();
    }
  }

  public void testBlankOutlinedCounterInPalace() throws Exception {
    Position goal = Position.parse("3k5/4P4/9/9/9/9/9/7cr/4K4/7R1 w - - 0 1");
    Bitmap image = draw(goal.cells, false);
    Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    fill.setColor(Color.WHITE);
    new Canvas(image).drawCircle(43 + 4 * 52, 55 + 8 * 52, 20, fill);
    try (DiagramGlyphs glyphs = new DiagramGlyphs(getInstrumentation().getTargetContext(),
        ai.onnxruntime.OrtEnvironment.getEnvironment(), 2)) {
      PrintedGrid grid = PrintedGrid.fit(image, new Rect(0, 0, image.getWidth(), image.getHeight()));
      assertNotNull(grid);
      float[] tiles = PrintedDiagrams.tiles(image, grid.regularDiagram());
      Detector.Recognition result = glyphs.read(tiles, null);
      assertNotNull(result);
      assertTrue(result.inferredGeneral);
      assertTrue(Arrays.deepEquals(goal.cells, result.board));
      assertTrue(result.review.get(76));
      char[][] prior = Position.copy(goal.cells);
      prior[8][4] = 'A';
      assertNull(glyphs.read(tiles, Detector.oriented(prior, new java.util.BitSet())));
    } finally {
      image.recycle();
    }
  }
}
