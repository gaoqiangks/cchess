package org.tchess.mobile;

import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class LayoutCandidatesTest extends InstrumentationTestCase {
  private static final String EXAMPLE = "2bak4/4a4/1R2b4/p3C4/3r5/2P3R2/5n3/3nB4/r2C5/3AKAB2";

  private static float[][] votes(char[][] board) {
    float[][] votes = new float[90][15];
    for (int i = 0; i < 90; i++) {
      char p = board[i / 9][i % 9];
      votes[i][p == ' ' ? 0 : LayoutCandidates.LABELS.indexOf(p)] = .98f;
    }
    return votes;
  }

  public void testImpossibleElephantsUseVisualRunnersUpInEitherOrientation() {
    for (boolean reverse : new boolean[] {false, true}) {
      char[][] good = Position.parse(EXAMPLE).cells;
      char[][] bad = Position.copy(good);
      for (int i : new int[] {27, 39, 72}) bad[i / 9][i % 9] = 'b';
      char[][] image = reverse ? Position.rotate(bad) : bad;
      float[][] evidence = votes(image);
      for (int i : new int[] {27, 39, 72})
        evidence[reverse ? 89 - i : i][LayoutCandidates.LABELS.indexOf(good[i / 9][i % 9])] = .44f;
      Detector.Recognition wrong = Detector.oriented(image, new BitSet());
      assertFalse(wrong.playable());
      Detector.Recognition result = LayoutCandidates.resolve(evidence, wrong);
      assertTrue(result.playable());
      assertEquals(reverse, result.imageFlipped);
      assertEquals(EXAMPLE, new Position(result.board, result.redToMove()).fen().split(" ")[0]);
      assertEquals(3, result.review.cardinality());
      // Without any visual alternative we must not delete three visible pieces to fit the cap.
      assertFalse(LayoutCandidates.resolve(votes(image), wrong).playable());
    }
  }

  public void testEmptyPalacesAndFacingKingsStayUnresolved() {
    char[][] cells = Position.empty();
    cells[3][0] = 'p';
    cells[7][8] = 'C';
    assertFalse(
        LayoutCandidates.resolve(votes(cells), Detector.oriented(cells, new BitSet())).playable());
    cells[0][4] = 'k';
    cells[9][4] = 'K';
    assertFalse(
        LayoutCandidates.resolve(votes(cells), Detector.oriented(cells, new BitSet())).playable());
  }

  public void testPhotographRequiresARimAtTheUnreadPieceInEitherOrientation() {
    for (boolean flipped : new boolean[]{false, true}) {
      char[][] board = Position.parse("3k5/4P4/9/9/9/9/9/7cr/9/7R1").cells;
      char[][] image = flipped ? Position.rotate(board) : board;
      int cell = flipped ? 89 - 76 : 76;
      float[][] evidence = votes(image);
      evidence[cell][0] = .04f;
      for (char p : new char[]{'B', 'N', 'R', 'C'})
        evidence[cell][LayoutCandidates.LABELS.indexOf(p)] = .24f;
      BitSet review = new BitSet(90), rims = new BitSet(90);
      review.set(cell);
      Detector.Recognition draft = Detector.oriented(image, review);
      assertSame(draft, LayoutCandidates.completeUnreadDisc(evidence, rims, draft));
      rims.set(cell);
      Detector.Recognition result = LayoutCandidates.completeUnreadDisc(evidence, rims, draft);
      assertEquals('K', result.board[8][4]);
      assertTrue(result.review.get(76));
      assertTrue(result.inferredGeneral);
      assertEquals(flipped, result.imageFlipped);
    }
  }

  public void testCheckForcesTheMovingSide() {
    char[][] cells = Position.empty();
    cells[0][4] = 'k';
    cells[9][3] = 'K';
    cells[4][4] = 'R';
    Detector.Recognition b = Detector.oriented(cells, new BitSet());
    assertTrue(b.playable());
    assertFalse(b.redToMove());
    b.lastMoveRedToMove = true;
    assertFalse(b.redToMove());
    b.partial = true;
    assertFalse(b.playable());
  }

  public void testMoveMarkerOverridesRedDefault() {
    Detector.Recognition result = Detector.oriented(Position.parse(Position.START).cells, new BitSet());
    assertEquals(3, result.legalTurns);
    assertTrue(result.redToMove());
    result.lastMoveRedToMove = false;
    assertFalse(result.redToMove());
    result.lastMoveRedToMove = true;
    assertTrue(result.redToMove());
  }
}
