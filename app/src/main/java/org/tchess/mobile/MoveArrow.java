package org.tchess.mobile;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

final class MoveArrow {
  final String move, kind, label;
  final int from, to;

  private MoveArrow(String move, String kind, String label) {
    this.move = move;
    this.kind = kind;
    this.label = label;
    from = Position.square(move, 0);
    to = Position.square(move, 2);
  }

  static MoveArrow branch(String move, int index) {
    return new MoveArrow(move, "Branch", String.valueOf(index));
  }

  static List<MoveArrow> recommendations(Position start, Collection<Engine.Info> lines, int limit) {
    List<MoveArrow> arrows = new ArrayList<>();
    for (Engine.Info line : lines) {
      String prefix = lines.size() > 1 || line.line > 1 ? line.line + "·" : "";
      int ply = 1;
      for (String move : start.variationMoves(line.pv, limit, false)) {
        arrows.add(new MoveArrow(move, ply % 2 == 1 ? "First" : "Reply", prefix + ply));
        ply++;
      }
    }
    return arrows;
  }
}
