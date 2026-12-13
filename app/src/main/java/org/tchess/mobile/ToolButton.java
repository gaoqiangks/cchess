package org.tchess.mobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

/** Compact, labelled controls drawn at the screen density and exposed as native buttons. */
final class ToolButton extends TextView {
  enum Icon {
    MENU,
    NEW,
    RED,
    BLACK,
    ANALYSE,
    NOW,
    ALTERNATIVE,
    FLIP,
    MORE,
    PREV,
    NEXT,
    EDIT,
    SAVE,
    TURN,
    PHOTO,
    FIRST,
    LAST,
    PLAY,
    PAUSE,
    FEN,
    COPY,
    OPEN,
    UNDO,
    BARS,
    EYE,
    CHART,
    ENGINE,
    BOOK,
    SETTINGS,
    HELP,
    BRANCH,
    CLOSE,
    CLEAR,
    CHECK
  }

  final Icon icon;
  private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path = new Path();
  private final float density;
  private final String description;
  private boolean active, marked;
  private boolean headerStyle, tabStyle, moveStyle;
  private int selectedFill;

  ToolButton(Context context, Icon icon, String label, String description, Runnable action) {
    super(context);
    this.icon = icon;
    this.description = description;
    density = getResources().getDisplayMetrics().density;
    setText(label);
    setTextSize(10);
    setGravity(Gravity.CENTER);
    setSingleLine();
    setIncludeFontPadding(false);
    setPadding(0, Math.round(3 * density), 0, Math.round(1 * density));
    int sz = Math.round(24 * density);
    glyph.setBounds(0, 0, sz, sz);
    setCompoundDrawables(null, glyph, null, null);
    setContentDescription(description);
    setTooltipText(description);
    setFocusable(true);
    setOnClickListener(v -> action.run());
    setTextColor(
        new ColorStateList(
            new int[][] {SELECTED_STATE_SET, EMPTY_STATE_SET}, new int[] {Ui.GREEN, Ui.INK}));
    setBackground(new RippleDrawable(ColorStateList.valueOf(0x26628b82), null, null));
    mark(false);
  }

  void styleHeader(Ui ui) {
    headerStyle = true;
    selectedFill = icon == Icon.RED ? 0xff9b4034 : icon == Icon.BLACK ? 0xff34443f : 0xff24695d;
    int pressFill = 0xfff0d493, pressInk = 0xff422b12, edge = 0xff805b26;
    StateListDrawable states = new StateListDrawable();
    states.addState(PRESSED_STATE_SET, tile(ui, pressFill, edge));
    states.addState(
        new int[] {android.R.attr.state_selected, android.R.attr.state_focused},
        tile(ui, selectedFill, 0xffe8bb6a));
    states.addState(
        SELECTED_STATE_SET,
        tile(ui, selectedFill, Ui.PAPER == 0xff19251f ? 0xff9fb6a8 : selectedFill));
    states.addState(FOCUSED_STATE_SET, tile(ui, Ui.ACTIVE, Ui.GREEN));
    states.addState(EMPTY_STATE_SET, tile(ui, Color.TRANSPARENT, Color.TRANSPARENT));
    setBackground(new InsetDrawable(states, ui.d(2), ui.d(1), ui.d(2), ui.d(1)));
    setTextColor(
        new ColorStateList(
            new int[][] {PRESSED_STATE_SET, SELECTED_STATE_SET, EMPTY_STATE_SET},
            new int[] {pressInk, Color.WHITE, Ui.INK}));
    setTextSize(11);
    setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
  }

  void styleMove() {
    moveStyle = true;
    setTextSize(11);
    setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    setTextColor(new ColorStateList(
        new int[][] {SELECTED_STATE_SET, EMPTY_STATE_SET}, new int[] {Ui.GREEN, Ui.MUTED}));
  }

  void styleTab(Ui ui) {
    tabStyle = true;
    setPadding(0, 0, 0, 0);
    setTextSize(12);
    setTextColor(new ColorStateList(
        new int[][] {SELECTED_STATE_SET, EMPTY_STATE_SET}, new int[] {Ui.panelAccent(), Ui.MUTED}));
    StateListDrawable states = new StateListDrawable();
    states.addState(SELECTED_STATE_SET,
        ui.shape(Ui.PAPER == 0xff19251f ? Ui.ACTIVE : 0xffd8efed, 11));
    states.addState(FOCUSED_STATE_SET, tile(ui, Ui.BUTTON, Ui.GREEN));
    states.addState(EMPTY_STATE_SET, ui.shape(Color.TRANSPARENT, 11));
    setBackground(new InsetDrawable(new RippleDrawable(
        ColorStateList.valueOf(0x22628b82), states, null), 0, ui.d(2), 0, ui.d(2)));
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
    super.onSizeChanged(w, h, oldWidth, oldHeight);
    if (!tabStyle) return;
    int size = Math.min(Math.round(21 * density), h - getLineHeight() - Math.round(10 * density));
    if (size < 14 * density) size = 0;
    glyph.setBounds(0, 0, size, size);
    int gap = size == 0 ? 0 : Math.round(2 * density);
    int inset = Math.max(0, (h - size - gap - getLineHeight()) / 2);
    setPadding(0, inset, 0, inset);
    setCompoundDrawablePadding(gap);
    setCompoundDrawables(null, size == 0 ? null : glyph, null, null);
  }

  @Override
  protected void onDraw(Canvas c) {
    super.onDraw(c);
    if (tabStyle && active) {
      pen.setColor(Ui.panelAccent());
      pen.setStyle(Paint.Style.FILL);
      c.save();
      c.translate(getScrollX(), getScrollY());
      c.drawRoundRect(0, getHeight() * .34f, 3 * density, getHeight() * .66f,
          1.5f * density, 1.5f * density, pen);
      c.restore();
    }
  }

  private GradientDrawable tile(Ui ui, int fill, int stroke) {
    GradientDrawable shape = ui.shape(fill, 8);
    if (stroke != Color.TRANSPARENT) shape.setStroke(ui.d(1), stroke);
    return shape;
  }

  void mark(boolean value) {
    if (marked && value == active) return;
    marked = true;
    active = value;
    if (tabStyle) setTypeface(Typeface.DEFAULT, value ? Typeface.BOLD : Typeface.NORMAL);
    setSelected(value);
    glyph.invalidateSelf();
    invalidate();
  }

  void available(boolean enabled) {
    setEnabled(enabled);
    setAlpha(enabled ? 1f : .38f);
  }

  @Override
  public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo node) {
    super.onInitializeAccessibilityNodeInfo(node);
    node.setClassName("android.widget.Button");
    if (icon == Icon.RED || icon == Icon.BLACK || icon == Icon.ANALYSE || icon == Icon.MORE
        || icon == Icon.EYE || tabStyle) {
      node.setCheckable(true);
      node.setChecked(active);
    }
  }

  private final android.graphics.drawable.Drawable glyph =
      new android.graphics.drawable.Drawable() {
        @Override
        public void draw(Canvas c) {
          Rect b = getBounds();
          if (b.isEmpty()) return;
          c.save();
          c.translate(b.left, b.top);
          c.scale(b.width() / 24f, b.height() / 24f);
          pen.setColor(moveStyle && icon != Icon.EYE ? Ui.panelAccent() : getCurrentTextColor());
          pen.setStrokeWidth(1.85f);
          pen.setStrokeCap(Paint.Cap.ROUND);
          pen.setStrokeJoin(Paint.Join.ROUND);
          pen.setStyle(Paint.Style.STROKE);
          drawIcon(c);
          c.restore();
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(ColorFilter filter) {}

        @Override
        public int getOpacity() {
          return PixelFormat.TRANSLUCENT;
        }
      };

  private void line(Canvas c, float... xy) {
    path.reset();
    path.moveTo(xy[0], xy[1]);
    for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
    c.drawPath(path, pen);
  }

  private void round(Canvas c, float x, float y, float r, float b, float radius) {
    c.drawRoundRect(x, y, r, b, radius, radius, pen);
  }

  private void dot(Canvas c, float x, float y, float r) {
    pen.setStyle(Paint.Style.FILL);
    c.drawCircle(x, y, r, pen);
    pen.setStyle(Paint.Style.STROKE);
  }

  private void drawIcon(Canvas c) {
    switch (icon) {
      case MENU:
        for (int y = 6; y <= 18; y += 6) {
          dot(c, 4, y, 1.6f);
          line(c, 9, y, 21, y);
        }
        break;
      case NEW:
        line(c, 14, 3, 6, 3, 6, 21, 14, 21);
        line(c, 14, 3, 19, 8, 14, 8, 14, 3);
        line(c, 19, 12, 19, 21);
        line(c, 15, 16.5f, 23, 16.5f);
        break;
      case RED:
      case BLACK:
        round(c, 2.5f, 4, 21.5f, 17, 1.5f);
        line(c, 12, 17, 12, 20, 7, 20, 17, 20);
        boolean highlighted = headerStyle && (active || isPressed());
        pen.setColor(highlighted ? getCurrentTextColor() : icon == Icon.RED ? 0xffad3b30 : Ui.INK);
        if (active) {
          pen.setStyle(Paint.Style.FILL);
          round(c, 5, 6.4f, 19, 14.5f, 1);
          pen.setStyle(Paint.Style.STROKE);
          pen.setColor(highlighted ? (isPressed() ? 0xfff0d493 : selectedFill) : 0xfff6faf8);
          line(c, 8, 10.5f, 10.7f, 13, 16, 8);
        } else line(c, 6, 13.5f, 18, 13.5f);
        break;
      case ANALYSE:
        c.drawCircle(10.2f, 10, 6.8f, pen);
        line(c, 15.4f, 15.4f, 21, 21);
        break;
      case NOW:
        pen.setStyle(Paint.Style.FILL);
        line(c, 12, 2, 6, 13, 11, 13, 9, 22, 20, 9, 14, 9, 17, 2, 12, 2);
        break;
      case ALTERNATIVE:
      case BRANCH:
        line(c, 12, 21, 12, 13, 5, 6);
        line(c, 5, 11, 5, 6, 10, 6);
        line(c, 12, 14, 19, 7);
        line(c, 14, 7, 19, 7, 19, 12);
        break;
      case FLIP:
        if (moveStyle) {
          line(c, 5, 8, 8, 4, 11, 8);
          line(c, 8, 5, 8, 17);
          line(c, 13, 16, 16, 20, 19, 16);
          line(c, 16, 19, 16, 7);
          break;
        }
        c.drawArc(3, 4, 21, 20, 202, 122, false, pen);
        c.drawArc(3, 4, 21, 20, 22, 122, false, pen);
        line(c, 20, 3, 20, 8, 15, 8);
        line(c, 4, 21, 4, 16, 9, 16);
        break;
      case MORE:
        line(c, 6, 10, 12, 4, 18, 10);
        line(c, 6, 14, 12, 20, 18, 14);
        break;
      case FIRST:
        line(c, 5, 4, 5, 20);
        line(c, 17, 5, 10, 12, 17, 19);
        break;
      case PREV:
        line(c, 15, 4, 7, 12, 15, 20);
        break;
      case NEXT:
        line(c, 9, 4, 17, 12, 9, 20);
        break;
      case LAST:
        line(c, 19, 4, 19, 20);
        line(c, 7, 5, 14, 12, 7, 19);
        break;
      case EDIT:
        line(c, 5, 21, 5, 4, 17, 3, 19, 10, 7, 12);
        c.drawOval(2, 18, 16, 22, pen);
        break;
      case SAVE:
        line(c, 3, 4, 17, 4, 21, 8, 21, 21, 3, 21, 3, 4);
        line(c, 7, 4, 7, 10, 16, 10, 16, 4);
        round(c, 7, 14, 17, 21, 1);
        break;
      case TURN:
        line(c, 3, 8, 19, 8, 15, 4);
        line(c, 21, 16, 5, 16, 9, 20);
        break;
      case PHOTO:
        line(c, 3, 9, 3, 4, 9, 4);
        line(c, 15, 4, 21, 4, 21, 9);
        line(c, 3, 15, 3, 20, 9, 20);
        line(c, 15, 20, 21, 20, 21, 15);
        line(c, 5, 12, 19, 12);
        break;
      case PLAY:
        line(c, 7, 4, 20, 12, 7, 20, 7, 4);
        break;
      case PAUSE:
        line(c, 8, 5, 8, 19);
        line(c, 16, 5, 16, 19);
        break;
      case FEN:
        round(c, 2, 5, 22, 19, 2);
        line(c, 6, 15, 6, 9, 10, 9);
        line(c, 6, 12, 9, 12);
        line(c, 14, 15, 14, 9, 18, 15, 18, 9);
        break;
      case COPY:
        round(c, 8, 8, 20, 21, 2);
        line(c, 5, 16, 3, 16, 3, 3, 15, 3, 15, 5);
        break;
      case OPEN:
        line(c, 3, 19, 3, 6, 9, 6, 11, 8, 20, 8, 20, 10);
        line(c, 3, 19, 7, 11, 22, 11, 18, 19, 3, 19);
        break;
      case UNDO:
        line(c, 9, 4, 3, 10, 9, 15);
        path.reset();
        path.moveTo(4, 10);
        path.cubicTo(14, 7, 21, 10, 20, 19);
        c.drawPath(path, pen);
        break;
      case BARS:
        round(c, 3, 3, 21, 21, 1.5f);
        line(c, 8, 16, 8, 14);
        line(c, 12, 16, 12, 11);
        line(c, 16, 16, 16, 8);
        break;
      case EYE:
        path.reset();
        path.moveTo(2, 12);
        path.cubicTo(7, 3, 17, 3, 22, 12);
        path.cubicTo(17, 21, 7, 21, 2, 12);
        c.drawPath(path, pen);
        dot(c, 12, 12, 3);
        if (!active) line(c, 4, 4, 20, 20);
        break;
      case CHART:
        line(c, 3, 3, 3, 20, 21, 20);
        line(c, 6, 15, 10, 11, 14, 13, 20, 6);
        break;
      case ENGINE:
        round(c, 6, 6, 18, 18, 2);
        round(c, 9, 9, 15, 15, 1);
        for (int j : new int[] {8, 12, 16}) {
          line(c, j, 3, j, 6);
          line(c, j, 18, j, 21);
          line(c, 3, j, 6, j);
          line(c, 18, j, 21, j);
        }
        break;
      case BOOK:
        line(c, 3, 5, 8, 5, 12, 7, 16, 5, 21, 5, 21, 18, 16, 18, 12, 20, 8, 18, 3, 18, 3, 5);
        line(c, 12, 7, 12, 20);
        break;
      case SETTINGS:
        line(c, 3, 7, 21, 7);
        line(c, 3, 17, 21, 17);
        dot(c, 9, 7, 3);
        dot(c, 16, 17, 3);
        break;
      case HELP:
        c.drawCircle(12, 12, 9, pen);
        line(c, 12, 11, 12, 17);
        dot(c, 12, 7, 1);
        break;
      case CLOSE:
        line(c, 5, 5, 19, 19);
        line(c, 19, 5, 5, 19);
        break;
      case CLEAR:
        line(c, 4, 6, 20, 6);
        line(c, 9, 3, 15, 3);
        line(c, 6, 8, 7, 21, 17, 21, 18, 8);
        break;
      case CHECK:
        line(c, 3, 12, 9, 18, 21, 5);
        break;
    }
  }
}
