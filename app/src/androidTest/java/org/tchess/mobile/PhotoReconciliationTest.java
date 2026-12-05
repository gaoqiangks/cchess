package org.tchess.mobile;

import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class PhotoReconciliationTest extends InstrumentationTestCase {
  private static final String FEN = "3ckab2/4a4/1R6n/p4Rp1p/2b6/4P1P1P/P2n3r1/B3B4/4A4/3cK3N";
  private static final int KNIGHT = 26;

  private static RakuXqPhotoReader.Result view(char[][] board, BitSet flags) {
    return new RakuXqPhotoReader.Result(board, flags, false, true, false, .90f);
  }

  public void testRecoversMissedKnightAndLeavesOriginalUntouched() {
    char[][] complete = Position.parse(FEN).cells;
    char[][] missed = Position.copy(complete);
    missed[2][8] = ' ';
    Detector.Recognition prior = new Detector.Recognition(missed, new BitSet(), false);
    Detector.Recognition fixed = Detector.mergePhotograph(prior, view(complete, new BitSet()), null, true);
    assertNotNull(fixed);
    assertTrue(fixed.playable());
    assertTrue(fixed.review.get(KNIGHT));
    assertEquals('n', fixed.board[2][8]);
    assertEquals(' ', prior.board[2][8]);
    assertFalse(prior.review.get(KNIGHT));
  }

  public void testWeakCellRequiresConfirmationAtTheSameIntersection() {
    char[][] complete = Position.parse(FEN).cells;
    char[][] missed = Position.copy(complete);
    missed[2][8] = ' ';
    BitSet uncertain = new BitSet();
    uncertain.set(KNIGHT);
    Detector.Recognition prior = new Detector.Recognition(missed, new BitSet(), false);
    RakuXqPhotoReader.Result first = view(complete, uncertain);
    assertNull(Detector.mergePhotograph(prior, first, null, true));
    assertNull(Detector.mergePhotograph(prior, first, view(missed, new BitSet()), true));
    assertNotNull(Detector.mergePhotograph(prior, first, view(complete, new BitSet()), true));
  }

  public void testChangingTheGridRequiresTwoConsistentViews() {
    char[][] complete = Position.parse(FEN).cells;
    char[][] other = Position.copy(complete);
    other[2][8] = ' ';
    Detector.Recognition prior = new Detector.Recognition(other, new BitSet(), false);
    RakuXqPhotoReader.Result first = view(complete, new BitSet());
    assertNull(Detector.mergePhotograph(prior, first, null, false));
    assertNull(Detector.mergePhotograph(prior, first, view(other, new BitSet()), false));
    assertTrue(Detector.mergePhotograph(prior, first, view(complete, new BitSet()), false).playable());
  }

  public void testUnobservedIntersectionsStayInADraft() {
    char[][] visible = Position.parse(FEN).cells;
    visible[2][8] = ' ';
    BitSet mask = new BitSet();
    mask.set(KNIGHT);
    RakuXqPhotoReader.Result first =
        new RakuXqPhotoReader.Result(visible, mask, false, false, true, .52f);
    RakuXqPhotoReader.Result second =
        new RakuXqPhotoReader.Result(visible, mask, false, false, true, .50f);
    first.unobserved.set(KNIGHT);
    second.unobserved.set(KNIGHT);
    Detector.Recognition result = Detector.confirmedPhotoDraft(null, first, second);
    assertNotNull(result);
    assertTrue(result.partial);
    assertFalse(result.playable());
    assertTrue(result.review.get(KNIGHT));
    assertEquals(' ', result.board[2][8]);
    assertNull(Detector.confirmedPhotoDraft(result, first, second));
  }
}
