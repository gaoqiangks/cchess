package org.tchess.mobile;

import com.sojourners.chess.manual.ChessManual;
import com.sojourners.chess.model.ManualRecord;
import java.util.ArrayList;
import java.util.List;

final class Game {
  final ChessManual manual;
  String suggestedSaveTime;
  private final ArrayList<ManualRecord> path = new ArrayList<>();
  private final ArrayList<Position> positions = new ArrayList<>();

  Game(String fen) {
    manual = new ChessManual();
    manual.setName("");
    manual.setRed("");
    manual.setBlack("");
    manual.setDate("");
    manual.setCity("");
    manual.setFenCode(fen);
    manual.setHead(new ManualRecord(0, "开始局面", (Integer) null));
    reset();
  }

  Game(ChessManual manual) {
    this.manual = manual;
    if (manual == null || manual.getHead() == null) throw new IllegalArgumentException("无有效棋谱");
    if (manual.getFenCode() == null || manual.getFenCode().trim().isEmpty())
      manual.setFenCode(Position.START);
    reset();
  }

  void reset() {
    path.clear();
    positions.clear();
    positions.add(Position.parse(manual.getFenCode()));
    path.add(manual.getHead());
  }

  int ply() {
    return path.size() - 1;
  }

  Position pos() {
    return positions.get(ply());
  }

  ManualRecord node() {
    return path.get(ply());
  }

  boolean play(String m) {
    if (!pos().legal(m)) return false;
    ManualRecord parent = node();
    for (int i = 0; i < parent.getList().size(); i++) {
      if (m.equals(parent.getList().get(i).getMove())) {
        return forward(i);
      }
    }
    ManualRecord child = new ManualRecord(ply() + 1, m, pos().notation(m));
    parent.getList().add(child);
    return forward(parent.getList().size() - 1);
  }

  boolean forward(int index) {
    ManualRecord parent = node();
    if (index < 0 || index >= parent.getList().size()) return false;
    ManualRecord child = parent.getList().get(index);
    String move = child.getMove();
    if (!pos().legal(move)) return false;
    Position next = pos().after(move);
    child.setCnMove(pos().notation(move));
    parent.setNext(index);
    path.add(child);
    positions.add(next);
    return true;
  }

  boolean forward() {
    return forward(node().getNext());
  }

  boolean back() {
    if (ply() == 0) return false;
    positions.remove(ply());
    path.remove(ply());
    return true;
  }

  void seek(int target) {
    while (ply() > target && back()) {}
    while (ply() < target && forward()) {}
  }

  List<ManualRecord> line() {
    ArrayList<ManualRecord> result = new ArrayList<>(path);
    ManualRecord n = node();
    while (n.getList() != null && !n.getList().isEmpty()) {
      int index = n.getNext();
      if (index < 0 || index >= n.getList().size()) break;
      n = n.getList().get(index);
      result.add(n);
    }
    return result;
  }

  String history() {
    StringBuilder b = new StringBuilder();
    for (int i = 1; i < path.size(); i++) b.append(i == 1 ? "" : " ").append(path.get(i).getMove());
    return b.toString();
  }

  void deleteChild(int index) {
    ManualRecord p = node();
    int selected = p.getNext();
    p.getList().remove(index);
    p.setNext(
        Math.max(0, Math.min(p.getList().size() - 1, selected > index ? selected - 1 : selected)));
  }
}
