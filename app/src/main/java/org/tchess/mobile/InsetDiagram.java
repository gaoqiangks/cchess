package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.ArrayList;
import java.util.List;
import org.tchess.mobile.Detector.Box;

/** Finds a single diagram printed inside a longer image. Coordinates remain in the source image. */
final class InsetDiagram {
  private InsetDiagram() {}

  interface Reader {
    List<Box> detect(Rect region) throws Exception;
  }

  static List<Box> find(Bitmap image, Reader reader) throws Exception {
    int w = image.getWidth(), h = image.getHeight();
    int shortSide = Math.min(w, h), longSide = Math.max(w, h);
    if (shortSide < 240 || longSide < shortSide * 1.45f) return null;
    int span = Math.round(shortSide * 1.18f), end = longSide - span;
    List<Box> best = null;
    List<Box> candidates = new ArrayList<>(3);
    Box previous = null;
    int bestSupport = 0;
    for (int offset : new int[] {0, end / 2, end}) {
      Rect region =
          w < h ? new Rect(0, offset, w, offset + span) : new Rect(offset, 0, offset + span, h);
      List<Box> boxes = reader.detect(region);
      Box board = Detector.findBoard(boxes, null);
      if (board == null
          || board.score < .88f
          || board.cx - board.w / 2 < region.left
          || board.cy - board.h / 2 < region.top
          || board.cx + board.w / 2 > region.right
          || board.cy + board.h / 2 > region.bottom) continue;
      int count = 0, hints = 0;
      boolean red = false, black = false, general = false;
      for (Box p : Detector.squares(boxes, board)) {
        if (p == null) continue;
        hints++;
        if (p.score < .55f) continue;
        count++;
        if (Character.isUpperCase(p.piece)) red = true;
        else black = true;
        general |= Character.toLowerCase(p.piece) == 'k';
      }
      if (hints >= 2) candidates.add(board);
      if (count < 6 || !red || !black || !general) continue;
      if (previous != null && separate(previous, board)) throw multipleBoards();
      if (count > bestSupport) {
        bestSupport = count;
        previous = board;
        best = boxes;
      }
    }
    if (best != null) return best;
    // Artwork often makes the first pass confident about the outline but uncertain about pieces.
    // Only revisit a small, coherent candidate; a separate thumbnail makes the choice ambiguous.
    Box seed = null;
    for (Box b : candidates) {
      if (seed != null && separate(seed, b)) throw multipleBoards();
      if (seed == null || b.score > seed.score) seed = b;
    }
    if (seed == null
        || seed.w < 8 * 7
        || seed.h < 9 * 7
        || Math.max(seed.w, seed.h) > .66f * shortSide) return null;
    Rect detail =
        new Rect(
            Math.max(0, (int) Math.floor(seed.cx - .625f * seed.w)),
            Math.max(0, (int) Math.floor(seed.cy - .625f * seed.h)),
            Math.min(w, (int) Math.ceil(seed.cx + .625f * seed.w)),
            Math.min(h, (int) Math.ceil(seed.cy + .625f * seed.h)));
    List<Box> zoom = reader.detect(detail);
    Box refined = Detector.findBoard(zoom, seed);
    if (refined == null || refined.score < .90f) return null;
    Box[] squares = Detector.squares(zoom, refined);
    int redRank = -1, blackRank = -1, count = 0;
    for (int i = 0; i < squares.length; i++) {
      Box p = squares[i];
      if (p == null || p.score < .70f) continue;
      count++;
      int x = i % 9, y = i / 9;
      if (x < 3 || x > 5 || (y > 2 && y < 7)) continue;
      if (p.piece == 'K') redRank = y;
      if (p.piece == 'k') blackRank = y;
    }
    if (count < 4 || redRank < 0 || blackRank < 0 || Math.abs(redRank - blackRank) < 5) return null;
    // The subsequent full-board pass must use this verified box, even if the crop also contains a
    // border.
    List<Box> result = new ArrayList<>();
    result.add(refined);
    for (Box p : zoom) if (p.piece != '0') result.add(p);
    return result;
  }

  private static boolean separate(Box a, Box b) {
    return Math.abs(a.cx - b.cx) > (a.w + b.w) / 2 || Math.abs(a.cy - b.cy) > (a.h + b.h) / 2;
  }

  private static IllegalArgumentException multipleBoards() {
    return new IllegalArgumentException("图片中有多个棋盘，请裁剪想识别的棋盘后再试");
  }
}
