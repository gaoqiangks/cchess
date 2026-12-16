package org.tchess.mobile;

import android.test.InstrumentationTestCase;
import java.util.BitSet;

public class PhotoReconciliationTest extends InstrumentationTestCase {
  private static final String FEN = "3ckab2/4a4/1R6n/p4Rp1p/2b6/4P1P1P/P2n3r1/B3B4/4A4/3cK3N";
  private static final int KNIGHT = 26;

  private static RakuXqPhotoReader.Result view(char[][] board, BitSet flags) {
    return new RakuXqPhotoReader.Result(board, flags, false, true, false, .90f);
  }

  public void testThreadBudgetAndCloseUpRegions() {
    assertEquals(1, Detector.inferenceThreads(1));
    assertEquals(3, Detector.inferenceThreads(4));
    assertEquals(4, Detector.inferenceThreads(6));
    assertEquals(4, Detector.inferenceThreads(16));
    Detector.Box[] a = new Detector.Box[90];
    for (int i : new int[] {4, 12, 71, 85}) {
      char piece = i == 4 ? 'k' : i == 85 ? 'K' : 'P';
      a[i] = new Detector.Box(piece, 0, 0, 20, 20, .96f);
    }
    Detector.Box[] b = a.clone();
    assertEquals(0, Detector.detailQuadrants(a, b, a));
    b[71] = null;
    assertEquals(8, Detector.detailQuadrants(a, b, a));
    b[12] = new Detector.Box('P', 0, 0, 20, 20, .5f);
    assertEquals(9, Detector.detailQuadrants(a, b, a));
    b[40] = a[71];
    assertEquals(15, Detector.detailQuadrants(a, b, a));
    a[4] = null;
    assertEquals(15, Detector.detailQuadrants(a, a, a));
  }

  public void testPhotoAgreementRequiresCompleteMatchingBoardsAndOrientation() {
    char[][] board = Position.parse(FEN).cells;
    RakuXqPhotoReader.Result first = view(board, new BitSet());
    RakuXqPhotoReader.Result second = view(Position.copy(board), new BitSet());
    first.sourceFlipped = true;
    assertNull(Detector.agreedPhoto(null, first, second));
    second.sourceFlipped = false;
    assertNull(Detector.agreedPhoto(null, first, second));
    second.sourceFlipped = true;
    first.review.set(KNIGHT);
    Detector.Recognition result = Detector.agreedPhoto(null, first, second);
    assertTrue(result.imageFlipped);
    assertTrue(result.playable());
    assertTrue(result.review.get(KNIGHT));
    second.unobserved.set(KNIGHT);
    assertNull(Detector.agreedPhoto(null, first, second));
    second.unobserved.clear();
    second.board[2][8] = ' ';
    assertNull(Detector.agreedPhoto(null, first, second));
  }

  public void testAgreementCanRetainButNeverAutoPlayExtraMaterial() {
    char[][] board = Position.parse(FEN).cells;
    board[5][1] = 'R';
    board[5][2] = 'R';
    Detector.Recognition draft = new Detector.Recognition(board, new BitSet(), false);
    assertFalse(draft.playable());
    RakuXqPhotoReader.Result first = view(board, new BitSet());
    RakuXqPhotoReader.Result second = view(Position.copy(board), new BitSet());
    first.sourceFlipped = second.sourceFlipped = false;
    assertNull(Detector.agreedPhoto(null, first, second));
    assertSame(draft, Detector.agreedPhoto(draft, first, second));
  }

  public void testSameCoveredCornerMustRemainAnEditableDraft() {
    char[][] board = Position.parse(FEN).cells;
    BitSet unknown = new BitSet();
    unknown.set(89);
    RakuXqPhotoReader.Result first =
        new RakuXqPhotoReader.Result(board, unknown, false, true, true, .51f);
    RakuXqPhotoReader.Result second =
        new RakuXqPhotoReader.Result(Position.copy(board), unknown, false, true, true, .53f);
    first.sourceFlipped = second.sourceFlipped = true;
    first.unobserved.set(89);
    second.unobserved.set(89);
    Detector.Recognition draft = Detector.agreedOcclusion(null, first, second);
    assertTrue(draft.imageFlipped);
    assertTrue(draft.partial);
    assertTrue(draft.review.get(89));
    assertFalse(draft.playable());
    assertNull(Detector.agreedOcclusion(new Detector.Recognition(board, new BitSet(), true),
        first, second));
    second.unobserved.flip(89);
    second.unobserved.set(81);
    assertNull(Detector.agreedOcclusion(null, first, second));
  }

  public void testConfirmedExtraRookOverridesOneWrongGlyphButRemainsIllegal() {
    char[][] original = Position.parse(
        "4kaR2/4aRR2/2P1b4/p3p3p/6p2/1r7/P3P1C2/1C2B1C2/4A1r2/2BAK3c").cells;
    char[][] mistaken = Position.copy(original);
    mistaken[0][6] = 'P';
    Detector.Recognition prior = new Detector.Recognition(mistaken, new BitSet(), false);
    RakuXqPhotoReader.Result first =
        new RakuXqPhotoReader.Result(original, new BitSet(), false, false, false, .6f);
    RakuXqPhotoReader.Result second =
        new RakuXqPhotoReader.Result(Position.copy(original), new BitSet(), false, false, false, .6f);
    first.sourceFlipped = second.sourceFlipped = false;
    Detector.Recognition result = Detector.agreedPhoto(prior, first, second);
    assertNotNull(result);
    assertFalse(result.playable());
    assertEquals('R', result.board[0][6]);
    assertTrue(result.review.get(6));
    assertEquals('P', mistaken[0][6]);
    mistaken[0][6] = 'p';
    assertNull(Detector.agreedPhoto(prior, first, second));
    mistaken[0][6] = ' ';
    assertNull(Detector.agreedPhoto(prior, first, second));
  }

  public void testExpiredImportDoesNotAffectRetryOrNextImage() throws Exception {
    try (Detector detector = new Detector(getInstrumentation().getTargetContext());
        java.io.InputStream stream = getInstrumentation().getContext().getAssets()
            .open("tchess-v2-start.png")) {
      android.graphics.Bitmap image = android.graphics.BitmapFactory.decodeStream(stream);
      try {
        try {
          detector.readForEditor(image, android.os.SystemClock.elapsedRealtime() - 2000);
          fail("An expired import should not start another model");
        } catch (Detector.NoQuickResult expected) {
          assertFalse(image.isRecycled());
        }
        assertTrue(detector.readInDepth(image).playable());
        assertTrue(detector.readForEditor(image).playable());
      } finally {
        image.recycle();
      }
    }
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

  public void testToolbarAdditionCanBeConfirmedByAnotherViewOrVisibleGlyph() {
    char[][] complete = Position.parse(FEN).cells;
    char[][] missed = Position.copy(complete);
    missed[2][8] = ' ';
    for (boolean flipped : new boolean[] {false, true}) {
      Detector.Recognition prior = new Detector.Recognition(missed, new BitSet(), flipped);
      prior.overlayConflicts = new BitSet(180);
      prior.overlayConflicts.set(flipped ? 89 - KNIGHT : KNIGHT);
      RakuXqPhotoReader.Result first = view(complete, new BitSet());
      assertNull(Detector.mergePhotograph(prior, first, null, true));
      assertNull(Detector.mergePhotograph(prior, first, view(missed, new BitSet()), true));
      BitSet uncertain = new BitSet();
      uncertain.set(KNIGHT);
      assertNull(Detector.mergePhotograph(prior, first, view(complete, uncertain), true));
      assertEquals('n', Detector.mergePhotograph(prior, first, view(complete, new BitSet()), true)
          .board[2][8]);
      first.matchingGlyphs.set(KNIGHT);
      assertEquals('n', Detector.mergePhotograph(prior, first, null, true).board[2][8]);
    }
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

  public void testMatchingFacesProtectRookOnlyWithIndependentReference() {
    char[][] original = Position.parse("r3k3r/9/9/9/4p4/9/9/9/9/4K4 w - - 0 1").cells;
    char[][] disputed = Position.copy(original);
    disputed[0][0] = 'n';
    for (boolean reversed : new boolean[] {false, true}) {
      Detector.Recognition prior = new Detector.Recognition(original, new BitSet(), reversed);
      prior.glyphPeers = new BitSet[90];
      BitSet matches = new BitSet(90);
      prior.glyphPeers[reversed ? 89 : 0] = matches;
      matches.set(reversed ? 81 : 8);
      assertNull(Detector.mergePhotograph(prior, view(disputed, new BitSet()), null, true));
      BitSet uncertainReference = new BitSet();
      uncertainReference.set(8);
      Detector.Recognition revised =
          Detector.mergePhotograph(prior, view(disputed, uncertainReference), null, true);
      assertNotNull(revised);
      assertEquals('n', revised.board[0][0]);
    }
  }

  public void testConflictingPeerLabelsRequireTwoMatchingFaces() {
    char[][] board = Position.parse("4k4/9/9/2p1r1r2/9/4p4/9/9/9/4K4 w - - 0 1").cells;
    char[][] other = Position.copy(board);
    other[3][2] = 'r';
    other[3][4] = other[3][6] = 'p';
    Detector.Recognition prior = new Detector.Recognition(board, new BitSet(), false);
    prior.glyphPeers = new BitSet[90];
    BitSet peers = new BitSet(90);
    prior.glyphPeers[29] = peers;
    peers.set(31);
    RakuXqPhotoReader.Result candidate = view(other, new BitSet());
    assertFalse(prior.confirmedByPeer(29, candidate));
    peers.set(33);
    assertTrue(prior.confirmedByPeer(29, candidate));
    candidate.review.set(33);
    assertFalse(prior.confirmedByPeer(29, candidate));
    candidate.review.clear(33);
    board[3][6] = ' ';
    assertFalse(prior.confirmedByPeer(29, candidate));
    board[3][6] = 'R';
    assertFalse(prior.confirmedByPeer(29, candidate));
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
