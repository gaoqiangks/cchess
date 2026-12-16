package org.cchess.mobile;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.*;

/** Touch and rendering share the same geometry, including on a flipped board. */
final class BoardView extends View {
  interface Input {
    void tap(int square, boolean doubleTap);

    void drag(int from, int to);

    void editorTools();

    boolean draggable(int square);
  }

  final Preferences prefs;
  private final Input input;
  Position position = Position.parse(Position.START);
  int selected = -1;
  BitSet reviewSquares;
  boolean flipped, blind;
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
  private final Runnable hold = this::showEditorTools;

  private void showEditorTools() {
    lastTapSquare = -1;
    longPressed = true;
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    input.editorTools();
  }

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
    if (blind) {
      // The same gesture must look identical on an occupied or an empty square.
      int from = dragging ? downSquare : selected;
      if (from >= 0) corners(c, from, 0xffa92e22, .42f);
      if (dragging) {
        int to = hit(fingerX, fingerY);
        if (to >= 0 && to != from) corners(c, to, Ui.GREEN, .4f);
      }
      return;
    }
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
    boolean numbered = prefs.flag("arrowNumbers", true);
    List<ArrowShape> shapes = new ArrayList<>(arrows.size());
    Region occupied = new Region(), overlap = new Region();
    Rect pixels = new Rect();
    RectF edges = new RectF(left - .54f * step, top - .60f * step,
        left + 8.54f * step, top + 9.60f * step);
    for (MoveArrow move : arrows) {
      float dx = x(move.to) - x(move.from), dy = y(move.to) - y(move.from);
      float length = (float) Math.hypot(dx, dy);
      if (length < 1) continue;
      float u = dx / length, v = dy / length;
      String label = numbered ? move.label : "";
      ArrowShape chosen = null;
      // Parallel moves aimed at the same square can share the square, but need distinct heads.
      for (float[] offset : HEAD_POSITIONS) {
        float side = step * offset[0], endGap = step * (.13f + offset[1]);
        ArrowShape shape = new ArrowShape(p,
            x(move.from) + u * step * .17f - v * side, y(move.from) + v * step * .17f + u * side,
            x(move.to) - u * endGap - v * side, y(move.to) - v * endGap + u * side,
            step, widthPercent, label);
        if (chosen == null) chosen = shape;
        if (!numbered) break;
        shape.inkBounds.roundOut(pixels);
        pixels.inset(-1, -1);
        if (edges.contains(shape.headBounds) && (occupied.quickReject(pixels)
            || !overlap.op(pixels, occupied, Region.Op.INTERSECT))) {
          chosen = shape;
          break;
        }
      }
      if (numbered) {
        chosen.inkBounds.roundOut(pixels);
        pixels.inset(-1, -1);
        occupied.op(pixels, Region.Op.UNION);
        chosen.ink = Color.parseColor(prefs.text("ink" + move.kind, "#FFFFFF"));
      }
      chosen.fill = arrowColor(move.kind);
      shapes.add(chosen);
    }
    for (int i = shapes.size() - 1; i >= 0; i--) shapes.get(i).drawFill(c, p);
    if (numbered)
      for (int i = shapes.size() - 1; i >= 0; i--) shapes.get(i).drawNumber(c, p);
  }

  private static final float[][] HEAD_POSITIONS = {
    {0, 0}, {.28f, 0}, {-.28f, 0}, {0, .26f},
    {.36f, .20f}, {-.36f, .20f}, {.18f, .32f}, {-.18f, .32f}
  };

  private int arrowColor(String kind) {
    int color =
        Color.parseColor(
            prefs.text(
                "color" + kind,
                kind.equals("First") ? "#367869" : kind.equals("Reply") ? "#78577e" : "#a14d32"));
    int alpha = prefs.number("opacity" + kind, 72) * 255 / 100;
    return (color & 0xffffff) | (alpha << 24);
  }

  static void drawArrowShape(Canvas c, Paint paint, float fromX, float fromY, float tipX,
      float tipY, float step, int widthPercent, String label, int inkColor) {
    if (Math.hypot(tipX - fromX, tipY - fromY) < 1) return;
    int fill = paint.getColor();
    ArrowShape shape = new ArrowShape(paint, fromX, fromY, tipX, tipY, step, widthPercent, label);
    shape.fill = fill;
    shape.ink = inkColor;
    shape.drawFill(c, paint);
    if (!label.isEmpty()) shape.drawNumber(c, paint);
  }

  private static final class ArrowShape {
    final Path outline = new Path();
    final RectF inkBounds = new RectF(), headBounds = new RectF();
    final String label;
    int fill, ink;
    float glyphScale, textX, baseline;

    ArrowShape(Paint paint, float fromX, float fromY, float tipX, float tipY,
        float step, int widthPercent, String label) {
      this.label = label;
      float dx = tipX - fromX, dy = tipY - fromY;
      float length = (float) Math.hypot(dx, dy), u = dx / length, v = dy / length;
      float scale = widthPercent / 100f;
      float extra = .06f * Math.min(4, Math.max(0, label.length() - 1));
      float shaft = step * .092f * scale;
      float halfHead = step * (.31f + .12f * (scale - 1) + .6f * extra);
      float headLength = Math.min(length * .84f, step * (.55f + .10f * (scale - 1) + extra));
      float bx = tipX - u * headLength, by = tipY - v * headLength;
      float hx = -v * halfHead, hy = u * halfHead;
      float sx = -v * shaft, sy = u * shaft;
      outline.moveTo(fromX + sx, fromY + sy);
      outline.lineTo(bx + sx, by + sy);
      outline.lineTo(bx + hx, by + hy);
      outline.lineTo(tipX, tipY);
      outline.lineTo(bx - hx, by - hy);
      outline.lineTo(bx - sx, by - sy);
      outline.lineTo(fromX - sx, fromY - sy);
      outline.close();
      headBounds.set(Math.min(tipX, bx - Math.abs(hx)), Math.min(tipY, by - Math.abs(hy)),
          Math.max(tipX, bx + Math.abs(hx)), Math.max(tipY, by + Math.abs(hy)));
      if (label.isEmpty()) return;

      // Fit upright text between the base and both sloping edges, also for diagonal moves.
      paint.setTypeface(Typeface.DEFAULT_BOLD);
      paint.setTextSize(100);
      paint.setTextAlign(Paint.Align.LEFT);
      Rect glyph = new Rect();
      paint.getTextBounds(label, 0, label.length(), glyph);
      float w = glyph.width() * .5f, h = glyph.height() * .5f;
      float ratio = headLength / halfHead;
      float rear = Math.abs(u) * w + Math.abs(v) * h;
      float front = Math.max(
          Math.abs(u - ratio * v) * w + Math.abs(v + ratio * u) * h,
          Math.abs(u + ratio * v) * w + Math.abs(v - ratio * u) * h);
      float pad = Math.min(.027f * step, .08f * headLength);
      float sidePad = pad * (float) Math.hypot(1, ratio);
      glyphScale = Math.min(step * .0030f, (headLength - pad - sidePad) / (rear + front));
      float back = Math.max(front * glyphScale + sidePad,
          Math.min(.70f * headLength, headLength - rear * glyphScale - pad));
      float cx = tipX - u * back, cy = tipY - v * back;
      textX = cx - glyph.exactCenterX() * glyphScale;
      baseline = cy - glyph.exactCenterY() * glyphScale;
      inkBounds.set(cx - w * glyphScale, cy - h * glyphScale,
          cx + w * glyphScale, cy + h * glyphScale);
    }

    void drawFill(Canvas canvas, Paint paint) {
      paint.setColor(fill);
      canvas.drawPath(outline, paint);
    }

    void drawNumber(Canvas canvas, Paint paint) {
      paint.setColor(ink);
      paint.setTypeface(Typeface.DEFAULT_BOLD);
      paint.setTextAlign(Paint.Align.LEFT);
      paint.setTextSize(100);
      canvas.save();
      canvas.translate(textX, baseline);
      canvas.scale(glyphScale, glyphScale);
      canvas.drawText(label, 0, 0, paint);
      canvas.restore();
    }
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
    if (!isEnabled()) return false;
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
        if (freePlacement) postDelayed(hold, ViewConfiguration.getLongPressTimeout());
        return true;
      case MotionEvent.ACTION_MOVE:
        if (Math.hypot(fingerX - downX, fingerY - downY) > slop) {
          lastTapSquare = -1;
          removeCallbacks(hold);
          if (!dragging && !longPressed && downSquare >= 0 && input.draggable(downSquare)) {
            dragging = true;
            dragTargets = freePlacement || blind ? Collections.emptyList() : position.targets(downSquare);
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
          } else if (!wasDragging
              && e.getEventTime() - e.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
            performClick();
            boolean pieceTap = freePlacement && from == square && position.at(square) != ' ';
            boolean doubleTap =
                pieceTap
                    && square == lastTapSquare
                    && e.getDownTime() - lastTapUp <= ViewConfiguration.getDoubleTapTimeout();
            input.tap(square, doubleTap);
            lastTapSquare = pieceTap && !doubleTap ? square : -1;
            lastTapUp = e.getEventTime();
          } else lastTapSquare = -1;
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
