package org.tchess.mobile;

import android.graphics.Typeface;
import android.widget.*;
import java.util.*;

/**
 * Keeps the analysis scroll position and active touch targets intact while engine output arrives.
 */
final class AnalysisPanel extends LinearLayout {
  private final MainActivity a;
  private final Ui ui;
  private final TextView engine, toggle, parameters, empty;
  private final LinearLayout rows;
  private final Map<Integer, Line> visible = new LinkedHashMap<>();

  AnalysisPanel(MainActivity a) {
    super(a);
    this.a = a;
    ui = a.ui;
    setOrientation(VERTICAL);
    LinearLayout tools = ui.bar(this, 40);
    tools.setPadding(ui.d(12), ui.d(3), ui.d(8), ui.d(3));
    engine = ui.title("", 15);
    engine.setSingleLine();
    engine.setEllipsize(android.text.TextUtils.TruncateAt.END);
    tools.addView(engine, new LayoutParams(0, -1, 1));
    TextView options = ui.choice("参数", false, a.menus::engineSettings);
    tools.addView(options, ui.d(48), ui.d(27));
    toggle = ui.choice("开始分析", true, a::toggleAnalysis);
    LayoutParams b = new LayoutParams(ui.d(73), ui.d(27));
    b.leftMargin = ui.d(5);
    tools.addView(toggle, b);
    ScrollView scroll = new ScrollView(a);
    rows = ui.col();
    rows.setPadding(ui.d(12), 0, ui.d(12), ui.d(5));
    scroll.addView(rows);
    addView(scroll, new LayoutParams(-1, 0, 1));
    parameters = ui.label("", 12, Ui.MUTED);
    parameters.setPadding(0, ui.d(2), 0, ui.d(6));
    rows.addView(parameters);
    empty = ui.label("", 14, Ui.MUTED);
    empty.setPadding(0, ui.d(7), 0, 0);
    rows.addView(empty);
  }

  void display(Map<Integer, Engine.Info> infos, boolean compact, String message) {
    Engine.Config config = a.prefs.engine();
    engine.setText(config.name);
    toggle.setText(a.analysis ? "停止分析" : "开始分析");
    String go = a.prefs.go();
    String[] parts = go.split(" ");
    String limit =
        parts[0].equals("movetime")
            ? parts[1] + " 毫秒/着"
            : parts[0].equals("depth") ? parts[1] + " 层" : parts[1] + " 节点";
    parameters.setText(limit + "    " + config.threads + " 线程    " + config.hash + " MB");
    parameters.setVisibility(compact ? GONE : VISIBLE);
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
      ui.line(view);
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
      moves.setMaxLines(compact ? 1 : 4);
      moves.setEllipsize(android.text.TextUtils.TruncateAt.END);
      detail.setVisibility(compact ? GONE : VISIBLE);
      if (!compact)
        detail.setText(info.time + " ms     " + info.nodes + " 节点     " + info.nps + " 节点/秒");
    }
  }
}
