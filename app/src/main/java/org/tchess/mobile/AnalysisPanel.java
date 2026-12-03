package org.tchess.mobile;

import android.graphics.Typeface;
import android.widget.*;
import java.util.*;

/**
 * Keeps the analysis scroll position and active touch targets intact while engine output arrives.
 */
final class AnalysisPanel extends ScrollView {
  private final MainActivity a;
  private final Ui ui;
  private final TextView empty;
  private final LinearLayout rows;
  private final Map<Integer, Line> visible = new LinkedHashMap<>();

  AnalysisPanel(MainActivity a) {
    super(a);
    this.a = a;
    ui = a.ui;
    rows = ui.col();
    rows.setPadding(ui.d(12), 0, ui.d(12), ui.d(5));
    addView(rows);
    empty = ui.label("", 14, Ui.MUTED);
    empty.setPadding(0, ui.d(7), 0, 0);
    rows.addView(empty);
  }

  void display(Map<Integer, Engine.Info> infos, boolean compact, String message) {
    empty.setVisibility(infos.isEmpty() ? VISIBLE : GONE);
    String last = a.game.node().getCnMove();
    empty.setText(
        !message.isEmpty()
            ? message
            : a.analysis
                ? "正在计算推荐着法…"
                : a.game.ply() > 0 && last != null ? "上一着  " + last : "初始局面");
    HashSet<Integer> kept = new HashSet<>();
    for (Engine.Info info : infos.values()) {
      if (compact && !kept.isEmpty()) break;
      Line line = visible.get(info.line);
      if (line == null) {
        line = new Line();
        visible.put(info.line, line);
        rows.addView(line.view);
      }
      kept.add(info.line);
      line.bind(info, compact);
    }
    for (Integer i : new ArrayList<>(visible.keySet()))
      if (!kept.contains(i)) {
        rows.removeView(visible.remove(i).view);
      }
  }

  private final class Line {
    final LinearLayout view = ui.col();
    final TextView title, moves, detail;
    String previous = "", first = "", fen = "";

    Line() {
      title = ui.label("", 13, Ui.GREEN);
      title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
      title.setPadding(0, ui.d(5), 0, 0);
      view.addView(title);
      moves = ui.label("", 16, Ui.INK);
      moves.setPadding(0, ui.d(3), 0, ui.d(4));
      view.addView(moves);
      detail = ui.label("", 11, Ui.MUTED);
      detail.setPadding(0, 0, 0, ui.d(5));
      view.addView(detail);
      ui.line(view);
      moves.setOnClickListener(
          v -> {
            if (a.game.pos().legal(first)) a.humanMove(first);
          });
    }

    void bind(Engine.Info info, boolean compact) {
      title.setText(
          "线路 "
              + info.line
              + "     "
              + MainActivity.score(info.redScore(a.game.pos().red))
              + "     深度 "
              + info.depth);
      String position = a.game.pos().fen();
      if (!info.pv.equals(previous) || !position.equals(fen)) {
        previous = info.pv;
        fen = position;
        first = info.pv.isEmpty() ? "" : info.pv.split(" ")[0];
        moves.setText(a.pvText(info.pv));
      }
      moves.setMaxLines(compact ? 1 : Integer.MAX_VALUE);
      moves.setEllipsize(compact ? android.text.TextUtils.TruncateAt.END : null);
      detail.setVisibility(compact ? GONE : VISIBLE);
      if (!compact)
        detail.setText(info.time + " ms     " + info.nodes + " 节点     " + info.nps + " 节点/秒");
    }
  }
}
