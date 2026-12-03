package org.tchess.mobile;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import com.sojourners.chess.model.ManualRecord;
import java.util.*;

final class ChartView extends View {
  private final List<ManualRecord> line;
  private final int ply;
  private final java.util.function.IntConsumer jump;
  private final Paint p = new Paint(1);

  ChartView(Context c, List<ManualRecord> line, int ply, java.util.function.IntConsumer jump) {
    super(c);
    this.line = line;
    this.ply = ply;
    this.jump = jump;
    setContentDescription("局势图，点按可跳转到棋步");
    setClickable(true);
  }

  private float px(int i) {
    return 32 + (getWidth() - 64) * i / (float) Math.max(1, line.size() - 1);
  }

  protected void onDraw(Canvas c) {
    float h = getHeight(), mid = h / 2;
    p.setColor(Ui.LINE);
    p.setStrokeWidth(2);
    c.drawLine(32, mid, getWidth() - 32, mid, p);
    p.setTextSize(Math.max(17, h / 12));
    p.setColor(Ui.MUTED);
    c.drawText("红优", 8, p.getTextSize() + 2, p);
    c.drawText("黑优", 8, h - 4, p);
    p.setColor(0x60677d70);
    c.drawLine(px(ply), 0, px(ply), h, p);
    boolean prev = false;
    float lx = 0, ly = 0;
    for (int i = 0; i < line.size(); i++) {
      Integer s = line.get(i).getScore();
      if (s == null) {
        prev = false;
        continue;
      }
      float x = px(i), y = mid - (float) Math.tanh(s / 500.0) * h * .43f;
      p.setColor(Ui.GREEN);
      p.setStrokeWidth(3);
      if (prev) c.drawLine(lx, ly, x, y, p);
      p.setColor(i == ply ? Ui.ACCENT : Ui.GREEN);
      c.drawCircle(x, y, i == ply ? 6 : 3, p);
      lx = x;
      ly = y;
      prev = true;
    }
  }

  public boolean onTouchEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_UP) {
      performClick();
      jump.accept(
          Math.max(
              0,
              Math.min(
                  line.size() - 1,
                  Math.round(
                      (e.getX() - 32) * (line.size() - 1) / Math.max(1f, getWidth() - 64)))));
    }
    return true;
  }

  public boolean performClick() {
    super.performClick();
    return true;
  }
}
