package org.tchess.mobile;

import android.test.InstrumentationTestCase;
import java.util.Arrays;

public class LastMoveTurnTest extends InstrumentationTestCase {
  private static int sq(String square) {
    return Position.square(square, 0);
  }

  private static char[][] kings() {
    return Position.parse("3k5/9/9/9/9/9/9/9/9/5K3").cells;
  }

  private static void put(char[][] board, String square, char piece) {
    int cell = sq(square);
    board[cell / 9][cell % 9] = piece;
  }

  public void testBothScreenshotPositionsIncludingBlackAtBottom() {
    char[][] blackPawn = Position.parse("4k4/3Pa4/3a4N/9/9/9/5p3/B8/4AK3/3A2B2").cells;
    assertEquals(Boolean.TRUE, LastMoveTurn.infer(blackPawn, sq("g3"), -1));
    // The second screenshot has black at the bottom. Parsing its screen-order ranks
    // rotates the board. Its dot on screen column 7, row 5 becomes c4.
    char[][] redHorse = Position.parse("3AK4/4A4/9/1p6P/4n4/8N/4p4/3aba3/9/4k4").cells;
    assertEquals(Boolean.FALSE, LastMoveTurn.infer(redHorse, 89 - (4 * 9 + 6), -1));
    assertEquals(Boolean.FALSE, LastMoveTurn.infer(redHorse, sq("c4"), sq("a5")));
  }

  public void testAmbiguityRequiresAgreementOnTheSideOrAKnownDestination() {
    char[][] board = kings();
    put(board, "a5", 'R');
    put(board, "c3", 'r');
    assertNull(LastMoveTurn.infer(board, sq("c5"), -1));
    assertEquals(Boolean.FALSE, LastMoveTurn.infer(board, sq("c5"), sq("a5")));
    assertEquals(Boolean.TRUE, LastMoveTurn.infer(board, sq("c5"), sq("c3")));
    put(board, "c3", 'R');
    assertEquals(Boolean.FALSE, LastMoveTurn.infer(board, sq("c5"), -1));
    assertNull(LastMoveTurn.infer(board, sq("c5"), sq("b5")));
    assertNull(LastMoveTurn.infer(board, sq("a5"), -1));
  }

  public void testCannonCaptureAndBlockedHorse() {
    char[][] board = kings();
    put(board, "a5", 'C');
    put(board, "c5", 'n');
    char[][] original = Position.copy(board);
    assertEquals(Boolean.FALSE, LastMoveTurn.infer(board, sq("e5"), sq("a5")));
    assertTrue(Arrays.deepEquals(original, board));
    put(board, "b5", 'n');
    assertNull(LastMoveTurn.infer(board, sq("e5"), sq("a5")));
    put(board, "a5", 'N');
    put(board, "b4", 'p');
    assertNull(LastMoveTurn.infer(board, sq("c4"), sq("a5")));
  }

  public void testPawnOriginAndBothGeneralsSafety() {
    char[][] board = kings();
    put(board, "a6", 'p');
    assertNull(LastMoveTurn.infer(board, sq("b6"), sq("a6")));
    put(board, "h4", 'N');
    put(board, "f8", 'r');
    assertNull(LastMoveTurn.infer(board, sq("f3"), sq("h4")));
    board = kings();
    put(board, "a5", 'N');
    put(board, "d5", 'R');
    assertNull(LastMoveTurn.infer(board, sq("c4"), sq("a5")));
  }
}
