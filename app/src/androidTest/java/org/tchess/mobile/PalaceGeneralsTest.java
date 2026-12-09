package org.tchess.mobile;

import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class PalaceGeneralsTest extends InstrumentationTestCase {
  private static final int TOP = 3, BOTTOM = 76;

  private static BitSet cells(int... indices) {
    BitSet bits = new BitSet();
    for (int i : indices) bits.set(i);
    return bits;
  }

  private static Detector.Recognition draft(int index, char piece) {
    char[][] board = Position.empty();
    board[index / 9][index % 9] = piece;
    return new Detector.Recognition(board, cells(), false);
  }

  public void testMissingRedAndBlackAndRotation() {
    Detector.Recognition partial = draft(TOP, 'k');
    partial.review.set(1);
    Detector.Recognition result = PalaceGenerals.complete(partial, cells(BOTTOM), cells(), cells());
    assertEquals('K', result.board[8][4]);
    assertEquals(' ', partial.board[8][4]);
    assertEquals(cells(1, BOTTOM), result.review);
    assertTrue(result.inferredGeneral);
    result = PalaceGenerals.complete(draft(BOTTOM, 'K'), cells(TOP), cells(), cells());
    assertEquals('k', result.board[0][3]);
    result = PalaceGenerals.complete(draft(89-TOP, 'k'), cells(89-BOTTOM), cells(), cells());
    assertTrue(result.imageFlipped);
    assertEquals('K', result.board[8][4]);
    assertEquals(cells(BOTTOM), result.review);
  }

  public void testReviewIsDistinctFromOccupancyAndKnownPiecesSurvive() {
    Detector.Recognition partial = draft(TOP, 'k');
    partial.review.set(BOTTOM);
    assertSame(partial, PalaceGenerals.complete(partial, cells(), cells(), cells()));
    assertSame(partial, PalaceGenerals.complete(partial, cells(BOTTOM, 50), cells(), cells()));
    assertSame(partial, PalaceGenerals.complete(partial, cells(TOP, BOTTOM), cells(), cells()));
    assertSame(partial, PalaceGenerals.complete(partial, cells(30), cells(), cells()));
    assertSame(partial, PalaceGenerals.complete(partial, cells(BOTTOM), cells(), cells(BOTTOM)));
    assertSame(partial, PalaceGenerals.complete(partial, cells(4), cells(), cells()));
    partial.board[8][4] = 'A';
    assertSame(partial, PalaceGenerals.complete(partial, cells(BOTTOM), cells(), cells()));
    partial.board[8][4] = 'K';
    assertSame(partial, PalaceGenerals.complete(partial, cells(77), cells(), cells()));
  }

  public void testBothMissingRequiresIndependentColourAndOrientation() {
    Detector.Recognition partial = draft(72, 'R');
    assertSame(partial, PalaceGenerals.complete(partial, cells(BOTTOM), cells(BOTTOM), cells()));
    partial = draft(13, 'a');
    // A black advisor establishes which palace is black. The counter's colour must
    // still be known independently when both generals are absent.
    assertSame(partial, PalaceGenerals.complete(partial, cells(BOTTOM), cells(), cells()));
    assertSame(partial, PalaceGenerals.complete(partial, cells(BOTTOM, TOP), cells(BOTTOM), cells(TOP)));
    Detector.Recognition result = PalaceGenerals.complete(partial, cells(BOTTOM), cells(BOTTOM), cells());
    assertEquals('K', result.board[8][4]);
    assertEquals(' ', result.board[0][3]);
    assertEquals("缺少黑将", result.problem());
  }
}
