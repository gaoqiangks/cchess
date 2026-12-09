package org.tchess.mobile;

/** Infers the next side from a vacated square on a completed, red-at-bottom board. */
final class LastMoveTurn {
  private LastMoveTurn() {}

  // The screenshot no longer shows what, if anything, was captured on the destination.
  private static final char[] PREVIOUS_OCCUPANTS = " rncbap".toCharArray();

  static Boolean infer(char[][] board, int origin, int highlightedDestination) {
    if (origin < 0 || origin >= 90 || board[origin / 9][origin % 9] != ' '
        || highlightedDestination < -1 || highlightedDestination >= 90) return null;
    Boolean nextRed = null;
    int first = highlightedDestination < 0 ? 0 : highlightedDestination;
    int last = highlightedDestination < 0 ? 89 : highlightedDestination;
    for (int to = first; to <= last; to++) {
      char piece = board[to / 9][to % 9];
      if (piece == ' ' || !Position.canStand(piece, origin) || !Position.canStand(piece, to))
        continue;
      if (!couldHaveMoved(board, origin, to, piece)) continue;
      boolean red = !Character.isUpperCase(piece);
      if (nextRed != null && nextRed != red) return null;
      nextRed = red;
    }
    return nextRed;
  }

  private static boolean couldHaveMoved(char[][] board, int from, int to, char piece) {
    boolean moverRed = Character.isUpperCase(piece);
    Position previous = new Position(Position.copy(board), moverRed);
    previous.cells[from / 9][from % 9] = piece;
    for (char type : PREVIOUS_OCCUPANTS) {
      char captured = moverRed ? type : Character.toUpperCase(type);
      if (captured != ' ' && !Position.canStand(captured, to)) continue;
      previous.cells[to / 9][to % 9] = captured;
      // legal() checks the mover's general after the move. engineProblem() checks the
      // restored material, placement and whether the opponent was already in check.
      if (previous.legal(from, to) && previous.engineProblem() == null) return true;
    }
    return false;
  }
}
