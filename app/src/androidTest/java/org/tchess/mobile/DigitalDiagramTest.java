package org.tchess.mobile;

import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class DigitalDiagramTest extends InstrumentationTestCase {
  private static final String POSITION =
      "3ckab2/4a4/1R6n/p4Rp1p/2b6/4P1P1P/P2n3r1/B3B4/4A4/3cK3N";

  private static Detector.Recognition legacy(char[][] board, BitSet review) {
    return new Detector.Recognition(board, review, false);
  }

  private static RakuXqPhotoReader.Result independent(char[][] board, BitSet review) {
    return new RakuXqPhotoReader.Result(board, review, false, true, false, .62f);
  }

  public void testAddsOneSupportedPieceAndHighlightsEdit() {
    char[][] correct = Position.parse(POSITION).cells;
    char[][] missed = Position.copy(correct);
    missed[2][8] = ' ';
    Detector.Recognition previous = legacy(missed, new BitSet());
    assertTrue(previous.playable());
    Detector.Recognition result =
        Detector.chooseDigitalDiagram(previous, independent(correct, new BitSet()));
    assertTrue(result.playable());
    assertEquals('n', result.board[2][8]);
    assertTrue(result.review.get(26));
    assertFalse(previous.review.get(26));
  }

  public void testKeepsVisiblePiecesWhenSecondReaderDisagrees() {
    char[][] correct = Position.parse(POSITION).cells;
    Detector.Recognition previous = legacy(correct, new BitSet());
    char[][] removed = Position.copy(correct);
    removed[2][8] = ' ';
    assertSame(previous, Detector.chooseDigitalDiagram(previous, independent(removed, new BitSet())));

    Detector.Recognition missed = legacy(removed, new BitSet());
    BitSet uncertain = new BitSet();
    uncertain.set(26);
    assertSame(missed, Detector.chooseDigitalDiagram(missed, independent(correct, uncertain)));
  }

  public void testRepairsFlaggedDraftWithoutMovingCounters() {
    char[][] correct = Position.parse("2bP1k2r/1nn1P4/3cbc3/9/2p3P1p/7RC/9/4p4/3p1R3/2pCK4").cells;
    char[][] draft = Position.copy(correct);
    draft[5][8] = 'B';
    draft[8][5] = 'A';
    draft[9][3] = 'K';
    BitSet review = new BitSet();
    review.set(84);
    Detector.Recognition previous = legacy(draft, review);
    assertFalse(previous.playable());
    Detector.Recognition repaired =
        Detector.chooseDigitalDiagram(previous, independent(correct, new BitSet()));
    assertTrue(repaired.playable());
    assertEquals('C', repaired.board[5][8]);
    assertEquals('R', repaired.board[8][5]);
    assertEquals('C', repaired.board[9][3]);
    assertEquals(3, repaired.review.cardinality());

    Detector.Recognition unmarked = legacy(draft, new BitSet());
    assertSame(unmarked, Detector.chooseDigitalDiagram(unmarked, independent(correct, new BitSet())));
  }
}
