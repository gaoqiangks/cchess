package org.cchess.mobile;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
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
  private int columns = 4;
  private final Map<Integer, Line> visible = new LinkedHashMap<>();

  AnalysisPanel(MainActivity a) {
    super(a);
    this.a = a;
    ui = a.ui;
    rows = ui.col();
    rows.setPadding(ui.d(4), ui.d(3), ui.d(7), ui.d(5));
    addView(rows);
    empty = ui.label("", 14, Ui.MUTED);
    empty.setPadding(0, ui.d(7), 0, 0);
    rows.addView(empty);
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
    super.onSizeChanged(w, h, oldWidth, oldHeight);
    // In narrow split-screen layouts keep a complete pair of moves on each row.
    int count = w < ui.d(236) ? 2 : 4;
    if (columns == count) return;
    columns = count;
    for (Line line : visible.values()) {
      line.grid.removeAllViews();
      line.layoutMoves();
    }
  }

  void display(Map<Integer, Engine.Info> infos, boolean compact, String message) {
    empty.setVisibility(infos.isEmpty() ? VISIBLE : GONE);
    boolean setup = Engine.WEIGHTS_NEEDED.equals(message);
    empty.setOnClickListener(setup ? view -> a.menus.weightsHelp() : null);
    empty.setClickable(setup);
    empty.setTextColor(setup ? Ui.GREEN : Ui.MUTED);
    String last = a.game.node().getCnMove();
    if (setup)
      empty.setText(BuildConfig.BUNDLED_PIKAFISH ? "点此恢复内置权重或重新导入" : "点此导入皮卡鱼棋力权重");
    else if (!message.isEmpty()) empty.setText(message);
    else if (a.analysis) empty.setText("正在计算推荐着法…");
    else if (a.blind) empty.setText("依次点起点和落点，或直接拖动走棋。再点起点可取消。");
    else empty.setText(a.game.ply() > 0 && last != null ? "上一着  " + last : "初始局面");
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
      line.bind(info, compact, !compact && infos.size() > 1);
    }
    for (Integer i : new ArrayList<>(visible.keySet()))
      if (!kept.contains(i)) {
        rows.removeView(visible.remove(i).view);
      }
  }

  private final class Line {
    final LinearLayout view = ui.col();
    final AnalysisMetrics title = new AnalysisMetrics(a, false);
    final LinearLayout grid = ui.col();
    String previous = "", first = "", fen = "";
    boolean wasCompact;

    Line() {
      view.addView(title, -1, -2);
      view.addView(grid);
    }

    void bind(Engine.Info info, boolean compact, boolean multiple) {
      title.bind(info, multiple);
      String position = a.game.pos().fen();
      if (info.pv.equals(previous) && position.equals(fen) && wasCompact == compact) return;
      previous = info.pv;
      fen = position;
      wasCompact = compact;
      int space = info.pv.indexOf(' ');
      first = space < 0 ? info.pv : info.pv.substring(0, space);
      layoutMoves();
    }

    void layoutMoves() {
      List<String> moves =
          a.game.pos().variationMoves(previous, wasCompact ? 4 : Integer.MAX_VALUE, true);
      int count = (moves.size() + columns - 1) / columns;
      while (grid.getChildCount() < count) {
        LinearLayout row = ui.row();
        for (int i = 0; i < columns; i++) {
          TextView cell = ui.label("", 15, Ui.INK);
          cell.setMaxLines(1);
          cell.setPadding(ui.d(3), 0, ui.d(3), 0);
          cell.setGravity(Gravity.CENTER);
          cell.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
          cell.setAutoSizeTextTypeUniformWithConfiguration(
              10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
          if (grid.getChildCount() == 0 && i == 0) {
            cell.setOnClickListener(
                v -> {
                  if (a.game.pos().legal(first)) a.humanMove(first);
                });
          }
          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.d(36), 1);
          lp.setMargins(ui.d(1.5f), ui.d(1.5f), ui.d(1.5f), ui.d(1.5f));
          row.addView(cell, lp);
        }
        grid.addView(row);
      }
      while (grid.getChildCount() > count) grid.removeViewAt(grid.getChildCount() - 1);
      for (int i = 0; i < count * columns; i++) {
        TextView cell = (TextView) ((LinearLayout) grid.getChildAt(i / columns)).getChildAt(i % columns);
        if (i >= moves.size()) {
          cell.setVisibility(View.INVISIBLE);
          continue;
        }
        cell.setVisibility(View.VISIBLE);
        boolean red = a.game.pos().red == (i % 2 == 0);
        if (!Boolean.valueOf(red).equals(cell.getTag())) {
          boolean dark = Ui.PAPER == 0xff19251f;
          int fill = dark ? (red ? 0xff35322f : 0xff293631) : (red ? 0xffffffff : 0xfff6f9f9);
          GradientDrawable shape = ui.shape(fill, 10);
          shape.setStroke(ui.d(1), dark ? 0xff576660 : 0xffdce6e6);
          cell.setBackground(shape);
          cell.setTextColor(red ? (dark ? 0xffffa79a : 0xffbd3029) : Ui.INK);
          cell.setTag(red);
        }
        String move = moves.get(i);
        cell.setText(move);
        cell.setContentDescription((red ? "红方" : "黑方") + "第" + (i / 2 + 1) + "着 " + move);
      }
    }
  }
}
