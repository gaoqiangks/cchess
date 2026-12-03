package org.tchess.mobile;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.io.*;
import java.util.*;

/** Touch and rendering share the same geometry, including on a flipped board. */
final class BoardView extends View {
  interface Input {
    void tap(int square);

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
  List<String> hints = Collections.emptyList(),
      replies = Collections.emptyList(),
      branches = Collections.emptyList();
  List<Integer> targets = Collections.emptyList();
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private static final Typeface PIECE_FONT = Typeface.create("serif", Typeface.BOLD);
  private float step, left, top;
  private int downSquare = -1;
  private boolean longPressed;
  private boolean dragging;
  private float downX, downY, fingerX, fingerY;
  private final int slop;
  private String loadedSkin = "";
  private final Typeface desktopFont;
  private final Typeface woodFont;
  boolean freePlacement;
  private List<Integer> dragTargets = Collections.emptyList();
  private final Map<String, Bitmap> skin = new HashMap<>();
  private final Runnable hold =
      () -> {
        longPressed = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        inputMenu();
      };

  BoardView(Context ctx, Preferences prefs, Input input) {
    super(ctx);
    this.prefs = prefs;
    slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
    this.input = input;
    desktopFont = Typeface.createFromAsset(ctx.getAssets(), "font/chessman.ttf");
    woodFont = Typeface.createFromAsset(ctx.getAssets(), "font/board-kai.ttf");
    setContentDescription("象棋棋盘");
    setClickable(true);
    setFocusable(true);
  }

  private void inputMenu() {
    input.menu();
  }

  Typeface face() {
    return woodFont;
  }

  private void geometry(float width, float height) {
    float marginFactor = 9.10f;
    float factor =
        new float[] {1f, .78f, .87f, .94f, 1f}
            [Math.max(0, Math.min(4, prefs.number("boardSize", 0)))];
    step = Math.min(width / marginFactor, height / 10.26f) * factor;
    left = (width - 8 * step) / 2;
    top = (height - 9 * step) / 2;
  }

  String name(char piece) {
    String symbols = "帥仕相傌俥炮兵將士象馬車砲卒";
    int i = Position.PIECES.indexOf(piece);
    return i < 0 ? "" : symbols.substring(i, i + 1);
  }

  private void loadSkin() {
    String chosen = prefs.text("skin", "榉木");
    if (chosen.equals(loadedSkin)) return;
    skin.clear();
    loadedSkin = chosen;
    if (chosen.equals("榉木") || chosen.equals("素木") || chosen.equals("原版默认")) return;
    ArrayList<String> files = new ArrayList<>(Arrays.asList("board", "mask", "mask2"));
    for (char c : Position.PIECES.toCharArray()) files.add(key(c));
    for (String f : files) {
      try (InputStream stream =
          chosen.equals("红黑")
              ? getContext().getAssets().open("skins/红黑/" + f + ".png")
              : new FileInputStream(
                  new File(new File(getContext().getFilesDir(), "skins/" + chosen), f + ".png"))) {
        Bitmap b = BitmapFactory.decodeStream(stream);
        if (b != null) skin.put(f, b);
      } catch (IOException ignored) {
      }
    }
  }

  private String key(char c) {
    return (Character.isUpperCase(c) ? "r" : "b") + Character.toLowerCase(c);
  }

  @Override
  protected void onDraw(Canvas c) {
    super.onDraw(c);
    drawBoard(c, getWidth(), getHeight());
  }

  void drawBoard(Canvas c, float width, float height) {
    geometry(width, height);
    loadSkin();
    boolean green = prefs.number("theme", 0) == 1;
    boolean wood = loadedSkin.equals("榉木");
    int line = wood ? 0xff815e3b : green ? 0xff657961 : 0xff795336;
    c.drawColor(wood ? Ui.PAPER : green ? 0xffe7ecdb : 0xfff2ddba);
    if (wood)
      WoodBoard.drawSurface(
          c,
          new RectF(
              left - .545f * step, top - .615f * step, left + 8.545f * step, top + 9.615f * step),
          step,
          p);
    Bitmap bg = skin.get("board");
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
          0xff85633e,
          wood ? woodFont : PIECE_FONT);
      text(
          c,
          "漢 界",
          left + 6.1f * step,
          top + 4.50f * step,
          .58f,
          0xff85633e,
          wood ? woodFont : PIECE_FONT);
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
    for (int i = 0; i < 90; i++) {
      char piece = position.at(i);
      if (piece == ' ') continue;
      if (dragging && i == downSquare) continue;
      drawPiece(c, piece, x(i), y(i), step * (wood ? .453f : .428f), wood);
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
    if (prefs.flag("showBranches", true))
      for (int i = branches.size() - 1; i >= 0; i--) arrow(c, branches.get(i), "Branch", i + 1);
    if (prefs.flag("hints", true))
      for (int i = hints.size() - 1; i >= 0; i--) {
        if (i < replies.size()) arrow(c, replies.get(i), "Reply", i + 1);
        arrow(c, hints.get(i), "First", i + 1);
      }
    if (dragging && downSquare >= 0 && position.at(downSquare) != ' ') {
      int to = hit(fingerX, fingerY);
      if (to >= 0 && to != downSquare) corners(c, to, Ui.GREEN, .44f);
      drawPiece(c, position.at(downSquare), fingerX, fingerY - step * .16f, step * .49f, wood);
    }
  }

  private void drawPiece(Canvas c, char piece, float x, float y, float r, boolean wood) {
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
    Bitmap custom = wood ? WoodBoard.piece(piece, woodFont) : skin.get(key(piece));
    if (custom != null) {
      p.setColor(-1);
      c.drawBitmap(custom, null, new RectF(x - r, y - r, x + r, y + r), p);
    } else {
      boolean desktop = loadedSkin.equals("原版默认");
      int ink = Character.isUpperCase(piece) ? 0xffae382e : desktop ? 0xff167b7f : 0xff27382f;
      p.setColor(desktop ? ink : 0xff865d39);
      c.drawCircle(x, y, r, p);
      p.setColor(desktop ? 0xfffafaf7 : 0xffffedcb);
      c.drawCircle(x, y, r - step * .029f, p);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(step * .019f);
      p.setColor(ink);
      c.drawCircle(x, y, r - step * .066f, p);
      p.setStyle(Paint.Style.FILL);
      String mark = desktop ? com.sojourners.chess.util.XiangqiUtils.map.get(piece) : name(piece);
      text(c, mark, x, y - step * .003f, .55f, ink, desktop ? desktopFont : PIECE_FONT);
    }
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

  private void arrow(Canvas c, String m, String kind, int number) {
    if (m.length() != 4) return;
    int from = Position.square(m, 0), to = Position.square(m, 2);
    float x = x(from), y = y(from), dx = x(to) - x, dy = y(to) - y;
    float len = (float) Math.hypot(dx, dy);
    if (len < 1) return;
    float u = dx / len,
        v = dy / len,
        tipX = x(to) - u * step * .22f,
        tipY = y(to) - v * step * .22f;
    int color =
        Color.parseColor(
            prefs.text(
                "color" + kind,
                kind.equals("First") ? "#367869" : kind.equals("Reply") ? "#78577e" : "#a14d32"));
    int alpha = prefs.number("opacity" + kind, 72) * 255 / 100;
    p.setColor((color & 0xffffff) | (alpha << 24));
    p.setStrokeWidth(step * .075f);
    c.drawLine(
        x + u * step * .28f,
        y + v * step * .28f,
        tipX - u * step * .13f,
        tipY - v * step * .13f,
        p);
    Path path = new Path();
    path.moveTo(tipX, tipY);
    path.lineTo(tipX - (u * .28f + v * .13f) * step, tipY - (v * .28f - u * .13f) * step);
    path.lineTo(tipX - (u * .28f - v * .13f) * step, tipY - (v * .28f + u * .13f) * step);
    path.close();
    c.drawPath(path, p);
    if (prefs.flag("arrowNumbers", true)) {
      float bx = x + dx * .52f, by = y + dy * .52f;
      c.drawCircle(bx, by, step * .145f, p);
      text(
          c,
          "" + number,
          bx,
          by,
          .20f,
          Color.parseColor(prefs.text("ink" + kind, "#FFFFFF")),
          Typeface.DEFAULT_BOLD);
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
          if (from >= 0 && square != from && input.draggable(from)) input.drag(from, square);
          else if (!wasDragging) {
            performClick();
            input.tap(square);
          }
        }
        invalidate();
        return true;
      case MotionEvent.ACTION_CANCEL:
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
