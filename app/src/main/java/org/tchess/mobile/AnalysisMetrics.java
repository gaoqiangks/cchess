package org.tchess.mobile;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/** Fixed columns keep the depth and clock still as the engine updates its score. */
final class AnalysisMetrics extends LinearLayout {
  private final MainActivity a;
  private final boolean status;
  private final TextView number, score, depth, time;

  AnalysisMetrics(MainActivity activity, boolean status) {
    super(activity);
    a = activity;
    this.status = status;
    setOrientation(HORIZONTAL);
    setGravity(Gravity.CENTER_VERTICAL);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    if (!status) setPadding(a.ui.d(3), a.ui.d(5), 0, a.ui.d(4));
    number = field(0);
    number.setVisibility(GONE);
    // Budget for 红优-20000, 深度128 and 时间1000.00秒. Never measure a column by its current text.
    score = field(36);
    depth = field(24);
    time = field(40);
  }

  private TextView field(int weight) {
    int size = status ? 12 : 13;
    TextView label = a.ui.label("", size, status ? Ui.MUTED : Ui.panelAccent());
    label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    label.setMaxLines(1);
    label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    label.setFontFeatureSettings("'tnum'");
    label.setAutoSizeTextTypeUniformWithConfiguration(
        9, size, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    addView(label, new LayoutParams(weight == 0 ? a.ui.d(40) : 0, LayoutParams.WRAP_CONTENT, weight));
    return label;
  }

  void bind(Engine.Info info, boolean multiple) {
    number.setVisibility(multiple ? VISIBLE : GONE);
    if (multiple) number.setText("线路" + info.line);
    score.setText(a.liveScore(info));
    depth.setText("深度" + info.depth);
    time.setText(String.format(Locale.ROOT, "时间%05.2f秒", info.time / 1000d));
    String prefix = status ? "" : "分析线路 " + info.line + "，";
    setContentDescription(prefix + score.getText() + "，" + depth.getText() + "，" + time.getText());
  }
}
