package org.tchess.mobile;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.*;

/** Touch and rendering share the same geometry, including on a flipped board. */
final class BoardView extends View {
  interface Input {
    void tap(int square, boolean doubleTap);

    void drag(int from, int to);

    void menu();

    boolean draggable(int square);
  }

  final Preferences prefs;
  private final Input input;
  Position position = Position.parse(Position.START);
  int selected = -1;
  BitSet reviewSquares;
  boolean flipped;
  String lastMove = "";
  List<MoveArrow> hints = Collections.emptyList(), branches = Collections.emptyList();
  List<Integer> targets = Collections.emptyList();
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private static final Typeface PIECE_FONT = Typeface.create("serif", Typeface.BOLD);
  private float step, left, top;
  private int downSquare = -1;
  private int lastTapSquare = -1;
  private long lastTapUp;
  private boolean longPressed;
  private boolean dragging;
  private float downX, downY, fingerX, fingerY;
  private final int slop;
  final ThemeArt art;
  boolean freePlacement;
  private List<Integer> dragTargets = Collections.emptyList();
  private final Runnable hold =
      () -> {
        lastTapSquare = -1;
        longPressed = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        inputMenu();
      };

  BoardView(Context ctx, Preferences prefs, Input input) {
    super(ctx);
    this.prefs = prefs;
    slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
    this.input = input;
    art = new ThemeArt(ctx);
    setContentDescription("象棋棋盘");
    setClickable(true);
    setFocusable(true);
  }

  private void inputMenu() {
    input.menu();
  }

  void resetTapGesture() {
    lastTapSquare = -1;
  }

  private void geometry(float width, float height) {
    float factor =
        new float[] {1f, .78f, .87f, .94f, 1f}
            [Math.max(0, Math.min(4, prefs.number("boardSize", 0)))];
    geometry(width, height, factor);
  }

  private void geometry(float width, float height, float factor) {
    step = Math.min(width / 9.10f, height / 10.26f) * factor;
    left = (width - 8 * step) / 2;
    top = (height - 9 * step) / 2;
  }

  @Override
  protected void onDraw(Canvas c) {
    super.onDraw(c);
    drawBoard(c, getWidth(), getHeight());
  }

  Bitmap preview(String style, boolean surface) {
    int w = 350, h = surface ? 350 : 180;
    Bitmap sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(sample);
    if (surface) {
      geometry(w, h, 1f);
      drawSurface(c, style);
    } else {
      c.drawColor(Ui.BUTTON);
      float r = h * .405f;
      drawPiece(c, 'K', w * .27f, h * .49f, r, style);
      drawPiece(c, 'k', w * .73f, h * .49f, r, style);
    }
    return sample;
  }

  private void drawSurface(Canvas c, String style) {
    boolean green = prefs.number("theme", 0) == 1;
    boolean wood = style.equals("榉木");
    ThemeArt.Surface material = ThemeArt.Surface.find(style);
    int line =
        material != null ? material.grid : wood ? 0xff815e3b : green ? 0xff657961 : 0xff795336;
    int river = material != null ? material.ink : 0xff85633e;
    c.drawColor(wood || material != null ? Ui.PAPER : green ? 0xffe7ecdb : 0xfff2ddba);
    RectF area =
        new RectF(
            left - .545f * step, top - .615f * step, left + 8.545f * step, top + 9.615f * step);
    if (wood) WoodBoard.drawSurface(c, area, step, p);
    else if (material != null) ThemeArt.surface(c, area, step, p, material);
    Bitmap bg = art.boardImage(style);
    if (bg != null) {
      float padding = step * 2 / 3;
      p.setColor(0xffffffff);
      c.drawBitmap(
          bg,
          null,
          new RectF(
              left - padding, top - padding, left + step * 8 + padding, top + step * 9 + padding),
          p);
    } else {
      for (int y = 0; y < 10; y++) line(c, 0, y, 8, y, line, 0.027f);
      for (int x = 0; x < 9; x++) {
        if (x == 0 || x == 8) line(c, x, 0, x, 9, line, .027f);
        else {
          line(c, x, 0, x, 4, line, .027f);
          line(c, x, 5, x, 9, line, .027f);
        }
      }
      for (int y : new int[] {0, 7}) {
        line(c, 3, y, 5, y + 2, line, .027f);
        line(c, 5, y, 3, y + 2, line, .027f);
      }
      p.setColor(line);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(step * .035f);
      c.drawRect(
          left - step * .085f, top - step * .085f, left + 8.085f * step, top + 9.085f * step, p);
      p.setStyle(Paint.Style.FILL);
      for (int y : new int[] {2, 3, 6, 7}) {
        int[] xs = y == 2 || y == 7 ? new int[] {1, 7} : new int[] {0, 2, 4, 6, 8};
        for (int x : xs)
          for (int sx : new int[] {-1, 1})
            for (int sy : new int[] {-1, 1}) {
              if (x == 0 && sx < 0 || x == 8 && sx > 0) continue;
              line(c, x + sx * .10f, y + sy * .10f, x + sx * .21f, y + sy * .10f, line, .023f);
              line(c, x + sx * .10f, y + sy * .10f, x + sx * .10f, y + sy * .21f, line, .023f);
            }
      }
      text(
          c,
          "楚 河",
          left + 1.9f * step,
          top + 4.50f * step,
          .58f,
          river,
          wood || material != null ? art.kai : PIECE_FONT);
      text(
          c,
          "漢 界",
          left + 6.1f * step,
          top + 4.50f * step,
          .58f,
          river,
          wood || material != null ? art.kai : PIECE_FONT);
    }
    if (prefs.flag("numbers", true)) {
      String red = "九八七六五四三二一", black = "１２３４５６７８９";
      for (int x = 0; x < 9; x++) {
        text(
            c,
            (flipped ? new StringBuilder(red).reverse().toString() : black).substring(x, x + 1),
            left + x * step,
            top - .545f * step,
            .16f,
            line,
            Typeface.DEFAULT);
        text(
            c,
            (flipped ? new StringBuilder(black).reverse().toString() : red).substring(x, x + 1),
            left + x * step,
            top + 9.545f * step,
            .16f,
            line,
            Typeface.DEFAULT);
      }
    }
  }

  void drawBoard(Canvas c, float width, float height) {
    geometry(width, height);
    drawSurface(c, ThemeArt.selected(prefs, true));
    String style = ThemeArt.selected(prefs, false);
    for (int i = 0; i < 90; i++) {
      char piece = position.at(i);
      if (piece == ' ') continue;
      if (dragging && i == downSquare) continue;
      drawPiece(c, piece, x(i), y(i), step * (style.equals("榉木") ? .453f : .428f), style);
    }
    if (reviewSquares != null)
      for (int i = reviewSquares.nextSetBit(0); i >= 0; i = reviewSquares.nextSetBit(i + 1))
        corners(c, i, 0xffca661b, .46f);
    if (lastMove.length() == 4) {
      corners(c, Position.square(lastMove, 0), 0xbb50746a, .36f);
      corners(c, Position.square(lastMove, 2), 0xff467465, .455f);
    }
    if (selected >= 0) corners(c, selected, 0xffa92e22, .48f);
    for (int i : dragging ? dragTargets : targets) {
      p.setColor(0xaf38776a);
      if (position.at(i) == ' ') c.drawCircle(x(i), y(i), step * .095f, p);
      else corners(c, i, 0xff458573, .46f);
    }
    drawArrows(c);
    if (dragging && downSquare >= 0 && position.at(downSquare) != ' ') {
      int to = hit(fingerX, fingerY);
      if (to >= 0 && to != downSquare) corners(c, to, Ui.GREEN, .44f);
      drawPiece(c, position.at(downSquare), fingerX, fingerY - step * .16f, step * .49f, style);
    }
  }

  private void drawPiece(Canvas c, char piece, float x, float y, float r, String style) {
    if (prefs.flag("shadow", true)) {
      double angle = Math.toRadians(prefs.number("shadowAngle", 45));
      float length = 2 * r * prefs.number("shadowLength", 10) / 100f;
      p.setColor(0x48502f19);
      c.drawCircle(
          x + (float) Math.cos(angle) * length,
          y + (float) Math.sin(angle) * length,
          r * prefs.number("shadowSize", 95) / 100f,
          p);
    }
    p.setColor(Color.WHITE);
    c.drawBitmap(art.piece(style, piece), null, new RectF(x - r, y - r, x + r, y + r), p);
  }

  private float x(int i) {
    return left + (flipped ? 8 - i % 9 : i % 9) * step;
  }

  private float y(int i) {
    return top + (flipped ? 9 - i / 9 : i / 9) * step;
  }

  private void line(Canvas c, float x, float y, float x2, float y2, int color, float weight) {
    p.setColor(color);
    p.setStrokeWidth(Math.max(1, step * weight));
    c.drawLine(left + x * step, top + y * step, left + x2 * step, top + y2 * step, p);
  }

  private void text(Canvas c, String s, float x, float y, float size, int color, Typeface face) {
    p.setColor(color);
    p.setTypeface(face);
    p.setTextSize(step * size);
    p.setTextAlign(Paint.Align.CENTER);
    c.drawText(s, x, y - (p.ascent() + p.descent()) / 2, p);
  }

  private void corners(Canvas c, int square, int color, float size) {
    p.setColor(color);
    p.setStrokeWidth(step * .052f);
    float r = step * size, arm = step * .158f;
    for (int dx : new int[] {-1, 1})
      for (int dy : new int[] {-1, 1}) {
        float xx = x(square) + dx * r, yy = y(square) + dy * r;
        c.drawLine(xx - dx * arm, yy, xx, yy, p);
        c.drawLine(xx, yy, xx, yy - dy * arm, p);
      }
  }

  private void drawArrows(Canvas c) {
    if (step <= 0 || hints.isEmpty() && branches.isEmpty()) return;
    List<MoveArrow> arrows = new ArrayList<>(hints.size() + branches.size());
    arrows.addAll(hints);
    arrows.addAll(branches);
    int widthPercent = prefs.arrowWidthPercent();
    for (int i = arrows.size() - 1; i >= 0; i--) arrow(c, arrows.get(i), widthPercent);
    if (!prefs.flag("arrowNumbers", true)) return;

    // Reserve space for the main variation first. Paint its numbers above any crowded paths.
    List<RectF> badges = new ArrayList<>(arrows.size());
    Region occupied = new Region(), intersection = new Region();
    Rect pixels = new Rect();
    // A crowded label must still leave each arrow's point visible.
    for (MoveArrow move : arrows) {
      float dx = x(move.to) - x(move.from), dy = y(move.to) - y(move.from);
      float length = (float) Math.hypot(dx, dy);
      float tx = x(move.to) - dx / length * step * TIP_GAP;
      float ty = y(move.to) - dy / length * step * TIP_GAP;
      new RectF(tx - .09f * step, ty - .09f * step, tx + .09f * step, ty + .09f * step)
          .roundOut(pixels);
      occupied.op(pixels, Region.Op.UNION);
    }
    for (MoveArrow move : arrows) {
      RectF badge = badgeBounds(move, widthPercent, occupied, intersection, pixels);
      badge.roundOut(pixels);
      occupied.op(pixels, Region.Op.UNION);
      badges.add(badge);
    }
    for (int i = arrows.size() - 1; i >= 0; i--) {
      MoveArrow move = arrows.get(i);
      RectF badge = badges.get(i);
      float dx = x(move.to) - x(move.from), dy = y(move.to) - y(move.from);
      float distance = (float) Math.hypot(dx, dy);
      float back = step * (TIP_GAP + .10f) / distance;
      p.setColor(arrowColor(move.kind));
      p.setStrokeWidth(step * .032f);
      c.drawLine(x(move.to) - dx * back, y(move.to) - dy * back, badge.centerX(), badge.centerY(), p);
    }
    for (int i = arrows.size() - 1; i >= 0; i--) {
      MoveArrow move = arrows.get(i);
      RectF badge = badges.get(i);
      float bx = badge.centerX(), by = badge.centerY(), radius = badge.height() / 2;
      p.setColor(arrowColor(move.kind));
      c.drawRoundRect(badge, radius, radius, p);
      text(
          c,
          move.label,
          bx,
          by,
          .235f,
          Color.parseColor(prefs.text("ink" + move.kind, "#FFFFFF")),
          Typeface.DEFAULT_BOLD);
    }
  }

  private static final float TIP_GAP = .22f;
  // In along-arrow / cross-arrow coordinates. Try either side of the point before retreating.
  private static final float[][] BADGE_DIRECTIONS = {
    {0, 1}, {0, -1}, {-.707f, .707f}, {-.707f, -.707f}, {-1, 0},
    {.707f, .707f}, {.707f, -.707f}, {1, 0}
  };

  private RectF badgeBounds(
      MoveArrow move, int widthPercent, Region occupied, Region intersection, Rect pixels) {
    p.setTypeface(Typeface.DEFAULT_BOLD);
    p.setTextSize(.235f * step);
    float h = .166f * step, w = Math.max(h, p.measureText(move.label) / 2 + .065f * step);
    float dx = x(move.to) - x(move.from), dy = y(move.to) - y(move.from);
    float length = (float) Math.hypot(dx, dy);
    float u = dx / length, v = dy / length;
    float anchorX = x(move.to) - u * (TIP_GAP + .10f) * step;
    float anchorY = y(move.to) - v * (TIP_GAP + .10f) * step;
    float clearance = step * (.045f + .13f * widthPercent / 100f);
    RectF candidate = new RectF(), preferred = new RectF();
    for (int ring = 0; ring < 6; ring++) {
      for (float[] direction : BADGE_DIRECTIONS) {
        float nx = direction[0] * u - direction[1] * v;
        float ny = direction[0] * v + direction[1] * u;
        float distance = Math.abs(nx) * w + Math.abs(ny) * h + clearance + ring * .40f * step;
        float bx = Math.max(left - .50f * step + w,
            Math.min(left + 8.50f * step - w, anchorX + nx * distance));
        float by = Math.max(top - .50f * step + h,
            Math.min(top + 9.50f * step - h, anchorY + ny * distance));
        candidate.set(bx - w, by - h, bx + w, by + h);
        if (preferred.isEmpty()) preferred.set(candidate);
        candidate.roundOut(pixels);
        if (occupied.quickReject(pixels) || !intersection.op(pixels, occupied, Region.Op.INTERSECT))
          return candidate;
      }
    }
    return preferred;
  }

  private int arrowColor(String kind) {
    int color =
        Color.parseColor(
            prefs.text(
                "color" + kind,
                kind.equals("First") ? "#367869" : kind.equals("Reply") ? "#78577e" : "#a14d32"));
    int alpha = prefs.number("opacity" + kind, 72) * 255 / 100;
    return (color & 0xffffff) | (alpha << 24);
  }

  private void arrow(Canvas c, MoveArrow move, int widthPercent) {
    float dx = x(move.to) - x(move.from), dy = y(move.to) - y(move.from);
    float length = (float) Math.hypot(dx, dy);
    if (length < 1) return;
    float u = dx / length, v = dy / length;
    p.setColor(arrowColor(move.kind));
    drawArrowShape(c, p, x(move.from) + u * step * .28f, y(move.from) + v * step * .28f,
        x(move.to) - u * step * TIP_GAP, y(move.to) - v * step * TIP_GAP, step, widthPercent);
  }

  static void drawArrowShape(Canvas c, Paint paint, float fromX, float fromY, float tipX,
      float tipY, float step, int widthPercent) {
    float dx = tipX - fromX, dy = tipY - fromY;
    float length = (float) Math.hypot(dx, dy);
    if (length < 1) return;
    float scale = widthPercent / 100f;
    float shaft = step * .0375f * scale, head = step * .13f * scale;
    float base = length - Math.min(length * .75f, step * .28f * (.7f + .3f * scale));
    Path outline = new Path();
    outline.moveTo(0, -shaft);
    outline.lineTo(base, -shaft);
    outline.lineTo(base, -head);
    outline.lineTo(length, 0);
    outline.lineTo(base, head);
    outline.lineTo(base, shaft);
    outline.lineTo(0, shaft);
    outline.close();
    c.save();
    c.translate(fromX, fromY);
    c.rotate((float) Math.toDegrees(Math.atan2(dy, dx)));
    c.drawPath(outline, paint);
    c.restore();
  }

  @Override
  public boolean performClick() {
    super.performClick();
    return true;
  }

  private int hit(float px, float py) {
    int x = Math.round((px - left) / step), y = Math.round((py - top) / step);
    if (x < 0 || x > 8 || y < 0 || y > 9) return -1;
    int i = y * 9 + x;
    return flipped ? 89 - i : i;
  }

  @Override
  public boolean onTouchEvent(MotionEvent e) {
    geometry(getWidth(), getHeight());
    fingerX = e.getX();
    fingerY = e.getY();
    int square = hit(fingerX, fingerY);
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = fingerX;
        downY = fingerY;
        downSquare = square;
        dragging = false;
        longPressed = false;
        postDelayed(hold, ViewConfiguration.getLongPressTimeout());
        return true;
      case MotionEvent.ACTION_MOVE:
        if (Math.hypot(fingerX - downX, fingerY - downY) > slop) {
          lastTapSquare = -1;
          removeCallbacks(hold);
          if (!dragging && !longPressed && downSquare >= 0 && input.draggable(downSquare)) {
            dragging = true;
            dragTargets = freePlacement ? Collections.emptyList() : position.targets(downSquare);
          }
        }
        if (dragging) invalidate();
        return true;
      case MotionEvent.ACTION_UP:
        removeCallbacks(hold);
        int from = downSquare;
        boolean wasDragging = dragging;
        dragging = false;
        downSquare = -1;
        if (!longPressed && square >= 0) {
          if (from >= 0 && square != from && input.draggable(from)) {
            lastTapSquare = -1;
            input.drag(from, square);
          } else if (!wasDragging) {
            performClick();
            boolean pieceTap = freePlacement && from == square && position.at(square) != ' ';
            boolean doubleTap =
                pieceTap
                    && square == lastTapSquare
                    && e.getDownTime() - lastTapUp <= ViewConfiguration.getDoubleTapTimeout();
            input.tap(square, doubleTap);
            lastTapSquare = pieceTap && !doubleTap ? square : -1;
            lastTapUp = e.getEventTime();
          }
        }
        invalidate();
        return true;
      case MotionEvent.ACTION_CANCEL:
        lastTapSquare = -1;
        removeCallbacks(hold);
        dragging = false;
        downSquare = -1;
        invalidate();
        return true;
      default:
        return true;
    }
  }

  @Override
  protected void onDetachedFromWindow() {
    removeCallbacks(hold);
    dragging = false;
    super.onDetachedFromWindow();
  }

  Bitmap image() {
    Bitmap b = Bitmap.createBitmap(1008, 1120, Bitmap.Config.ARGB_8888);
    drawBoard(new Canvas(b), 1008, 1120);
    geometry(getWidth(), getHeight());
    return b;
  }
}
