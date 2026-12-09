package org.tchess.mobile;

import java.util.*;

/** Retains visually supported alternatives until both armies and the turn can be checked. */
final class LayoutCandidates {
  static final String LABELS = ".kabrncpKABRNCP";
  private static final int WIDTH = 36;

  // Input rows and optional physical rim detections are in image coordinates.
  static Detector.Recognition completeUnreadDisc(
      float[][] scores, BitSet rims, Detector.Recognition reading) {
    if (reading.playable() || reading.partial) return reading;
    BitSet occupied = new BitSet(90), red = new BitSet(90), black = new BitSet(90);
    for (int i = 0; i < 90; i++) {
      int cell = reading.imageFlipped ? 89 - i : i;
      if (reading.board[cell / 9][cell % 9] != ' ' || !reading.review.get(cell)) continue;
      float blackMass = 0, redMass = 0, best = 0;
      for (int k = 1; k < 15; k++) {
        float value = scores[i][k];
        if (k < 8) blackMass += value;
        else redMass += value;
        best = Math.max(best, value);
      }
      // Require strong support for a disc with no individual label over the
      // acceptance threshold used by the print and photograph readers.
      if (best > .35f || redMass + blackMass < .90f) continue;
      if (rims != null && !rims.get(i)) return reading;
      occupied.set(cell);
      if (redMass >= .90f) red.set(cell);
      if (blackMass >= .90f) black.set(cell);
    }
    return PalaceGenerals.complete(reading, occupied, red, black);
  }

  static Detector.Recognition resolve(float[][] scores, Detector.Recognition original) {
    if (original.legalTurns != 0) return original;
    State best = null;
    boolean bestFlip = false;
    for (boolean flip : new boolean[] {original.imageFlipped, !original.imageFlipped}) {
      List<Integer> active = new ArrayList<>();
      for (int i = 0; i < 90; i++) {
        float[] p = scores[i];
        float peak = 0;
        for (int k = 1; k < p.length; k++) peak = Math.max(peak, p[k]);
        if (peak > .055f && peak >= p[0] * .65f) active.add(i);
      }
      if (active.size() < 2 || active.size() > 40) continue;
      List<Integer> black = kings(scores, active, flip, 'k'),
          red = kings(scores, active, flip, 'K');
      for (int b : black)
        for (int r : red) {
          State seed = new State();
          seed.put(flip ? 89 - b : b, 1, scores[b][1]);
          seed.put(flip ? 89 - r : r, 8, scores[r][8]);
          List<State> beam = Collections.singletonList(seed);
          for (int i : active) {
            if (i == b || i == r) continue;
            int sq = flip ? 89 - i : i;
            float[] p = scores[i];
            float peak = 0;
            for (float v : p) peak = Math.max(peak, v);
            List<State> next = new ArrayList<>();
            for (int k = 0; k < LABELS.length(); k++) {
              if (k == 1 || k == 8 || p[k] < Math.max(.045f, peak * .095f)) continue;
              // A clearly visible occupied square cannot be removed to meet a material limit.
              if (k == 0 && p[0] < .66f * peak) continue;
              char piece = LABELS.charAt(k);
              if (k != 0 && !Position.canStand(piece, sq)) continue;
              for (State prev : beam) {
                if (!prev.fits(sq, k)) continue;
                State s = new State(prev);
                s.put(sq, k, p[k]);
                next.add(s);
              }
            }
            next.sort((x, y) -> Double.compare(y.score, x.score));
            beam = next.subList(0, Math.min(WIDTH, next.size()));
            if (beam.isEmpty()) break;
          }
          for (State candidate : beam) {
            if (best != null && candidate.score <= best.score) break;
            char[][] board = candidate.board();
            if (new Position(board, true).engineProblem() == null
                || new Position(board, false).engineProblem() == null) {
              best = candidate;
              bestFlip = flip;
              break;
            }
          }
        }
    }
    if (best == null) return original;
    char[][] board = best.board();
    BitSet review = new BitSet(90);
    for (int i = 0; i < 90; i++) {
      int previous = original.imageFlipped == bestFlip ? i : 89 - i;
      if (original.review.get(previous)
          || board[i / 9][i % 9] != original.board[previous / 9][previous % 9]) review.set(i);
    }
    return new Detector.Recognition(board, review, bestFlip);
  }

  private static List<Integer> kings(
      float[][] scores, List<Integer> active, boolean flip, char piece) {
    int k = LABELS.indexOf(piece);
    List<Integer> list = new ArrayList<>();
    for (int i : active) {
      float[] p = scores[i];
      if (!Position.canStand(piece, flip ? 89 - i : i) || p[k] < .15f || p[k] < p[0]) continue;
      float rival = 0;
      for (float v : p) rival = Math.max(rival, v);
      if (p[k] >= .26f * rival) list.add(i);
    }
    list.sort((a, b) -> Float.compare(scores[b][k], scores[a][k]));
    return list.subList(0, Math.min(3, list.size()));
  }

  private static final class State {
    final byte[] cells, counts;
    int files;
    double score;

    State() {
      cells = new byte[90];
      counts = new byte[15];
    }

    State(State s) {
      cells = s.cells.clone();
      counts = s.counts.clone();
      files = s.files;
      score = s.score;
    }

    private int file(int sq, int k) {
      if (k == 7 && sq / 9 < 5) return 1 << sq % 9;
      if (k == 14 && sq / 9 >= 5) return 1 << (9 + sq % 9);
      return 0;
    }

    boolean fits(int sq, int k) {
      return k == 0
          || counts[k] < Position.materialLimit(LABELS.charAt(k)) && (files & file(sq, k)) == 0;
    }

    void put(int sq, int k, float p) {
      cells[sq] = (byte) k;
      counts[k]++;
      files |= file(sq, k);
      score += Math.log(Math.max(.0001f, p));
    }

    char[][] board() {
      char[][] b = Position.empty();
      for (int i = 0; i < 90; i++) if (cells[i] != 0) b[i / 9][i % 9] = LABELS.charAt(cells[i]);
      return b;
    }
  }
}
