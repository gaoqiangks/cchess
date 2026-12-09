package org.tchess.mobile;

import java.util.BitSet;

/** Resolves unlabelled counters when there is only one possible assignment to missing generals. */
final class PalaceGenerals {
  private PalaceGenerals() {}

  // All evidence uses the same coordinates as draft.board. An empty glyph, a low
  // confidence square or a review mark alone does not establish that a counter exists.
  static Detector.Recognition complete(
      Detector.Recognition draft, BitSet unknown, BitSet red, BitSet black) {
    if (unknown.cardinality() != 1) return draft;
    int cell = unknown.nextSetBit(0);
    if (cell >= 90) return draft;
    boolean haveRed = false, haveBlack = false, directionalPiece = false;
    for (int i = 0; i < 90; i++) {
      char piece = draft.board[i / 9][i % 9];
      if (piece == 'K') haveRed = true;
      if (piece == 'k') haveBlack = true;
      if (piece != ' ' && Position.canStand(piece, i) != Position.canStand(piece, 89 - i))
        directionalPiece = true;
    }
    if (haveRed && haveBlack || !haveRed && !haveBlack
        && (!directionalPiece || red.get(cell) == black.get(cell))) return draft;
    Detector.Recognition upright = assign(draft, unknown, red, black, false);
    Detector.Recognition flipped = assign(draft, unknown, red, black, true);
    if ((upright == null) == (flipped == null)) return draft;
    return upright != null ? upright : flipped;
  }

  private static Detector.Recognition assign(
      Detector.Recognition draft, BitSet unknown, BitSet red, BitSet black, boolean flip) {
    char[][] cells = flip ? Position.rotate(draft.board) : Position.copy(draft.board);
    boolean haveRed = false, haveBlack = false;
    BitSet review = new BitSet(90);
    for (int from = 0; from < 90; from++) {
      int to = flip ? 89 - from : from;
      char piece = cells[to / 9][to % 9];
      if (draft.review.get(from)) review.set(to);
      if (unknown.get(from)) {
        if (piece != ' ') return null;
        if (Position.canStand('K', to) && !black.get(from)) piece = 'K';
        else if (Position.canStand('k', to) && !red.get(from)) piece = 'k';
        else return null;
        cells[to / 9][to % 9] = piece;
        review.set(to);
      }
      if (piece == ' ') continue;
      if (!Position.canStand(piece, to)) return null;
      if (piece == 'K') {
        if (haveRed) return null;
        haveRed = true;
      } else if (piece == 'k') {
        if (haveBlack) return null;
        haveBlack = true;
      }
    }
    Detector.Recognition result = new Detector.Recognition(cells, review, draft.imageFlipped != flip);
    result.inferredGeneral = true;
    return result;
  }
}
