package org.tchess.mobile;

import com.sojourners.chess.board.ChessBoard;
import com.sojourners.chess.util.XiangqiUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Ranks are stored from the black side. ICCS rank 0 is on the red side. */
public final class Position {
  public static final String START =
      "rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w - - 0 1";
  public static final String PIECES = "KABNRCPkabnrcp";
  public final char[][] cells;
  public final boolean red;
  private final int quiet;
  final int round;

  public Position(char[][] cells, boolean red) {
    this(cells, red, 0, 1);
  }

  private Position(char[][] cells, boolean red, int quiet, int round) {
    this.cells = cells;
    this.red = red;
    this.quiet = quiet;
    this.round = round;
  }

  public static Position parse(String fen) {
    if (fen == null || fen.trim().isEmpty()) throw new IllegalArgumentException("FEN 为空");
    String[] fields = fen.trim().split("\\s+");
    String[] ranks = fields[0].split("/", -1);
    if (ranks.length != 10) throw new IllegalArgumentException("FEN 应有十行");
    char[][] cells = empty();
    for (int y = 0; y < 10; y++) {
      int x = 0;
      for (char raw : ranks[y].toCharArray()) {
        if (raw >= '1' && raw <= '9') {
          x += raw - '0';
          continue;
        }
        char p = raw == 'h' ? 'n' : raw == 'H' ? 'N' : raw == 'e' ? 'b' : raw == 'E' ? 'B' : raw;
        if (x >= 9 || PIECES.indexOf(p) < 0) throw new IllegalArgumentException("FEN 含未知棋子或行宽错误");
        cells[y][x++] = p;
      }
      if (x != 9) throw new IllegalArgumentException("FEN 每行应有九路");
    }
    if (fields.length > 1 && !fields[1].matches("[wrb]"))
      throw new IllegalArgumentException("FEN 行棋方应为 w 或 b");
    if (XiangqiUtils.isReverse(fields[0])) cells = rotate(cells);
    int q = fields.length > 4 ? Integer.parseInt(fields[4]) : 0;
    int n = fields.length > 5 ? Integer.parseInt(fields[5]) : 1;
    return new Position(
        cells, fields.length < 2 || !fields[1].equals("b"), Math.max(0, q), Math.max(1, n));
  }

  static char[][] empty() {
    char[][] a = new char[10][9];
    for (char[] row : a) Arrays.fill(row, ' ');
    return a;
  }

  static char[][] copy(char[][] a) {
    char[][] b = new char[10][];
    for (int i = 0; i < 10; i++) b[i] = a[i].clone();
    return b;
  }

  static char[][] rotate(char[][] a) {
    char[][] b = empty();
    for (int i = 0; i < 90; i++) b[i / 9][i % 9] = a[9 - i / 9][8 - i % 9];
    return b;
  }

  public String fen() {
    return ChessBoard.fenCode(cells, null) + (red ? " w" : " b") + " - - " + quiet + " " + round;
  }

  public static String move(int from, int to) {
    return ChessBoard.stepForEngine(from % 9, from / 9, to % 9, to / 9);
  }

  static int square(String m, int offset) {
    return (9 - (m.charAt(offset + 1) - '0')) * 9 + m.charAt(offset) - 'a';
  }

  public char at(int s) {
    return cells[s / 9][s % 9];
  }

  public boolean checked() {
    return XiangqiUtils.isJiang(cells, red);
  }

  public boolean legal(String m) {
    return m != null && m.matches("[a-i][0-9][a-i][0-9]") && legal(square(m, 0), square(m, 2));
  }

  public boolean legal(int from, int to) {
    char p = at(from), capture = at(to);
    if (p == ' ' || Character.isUpperCase(p) != red || Character.toUpperCase(capture) == 'K')
      return false;
    if (!XiangqiUtils.canGo(cells, from / 9, from % 9, to / 9, to % 9)) return false;
    cells[from / 9][from % 9] = ' ';
    cells[to / 9][to % 9] = p;
    boolean ok = !XiangqiUtils.isJiang(cells, red);
    cells[from / 9][from % 9] = p;
    cells[to / 9][to % 9] = capture;
    return ok;
  }

  public Position after(String m) {
    return after(square(m, 0), square(m, 2));
  }

  Position after(int from, int to) {
    char[][] next = copy(cells);
    char p = at(from);
    next[to / 9][to % 9] = p;
    next[from / 9][from % 9] = ' ';
    return new Position(
        next,
        !red,
        at(to) == ' ' && Character.toUpperCase(p) != 'P' ? quiet + 1 : 0,
        red ? round : round + 1);
  }

  public String notation(String move) {
    StringBuilder out = new StringBuilder();
    XiangqiUtils.translate(cells, out, move, false);
    return out.toString();
  }

  public List<Integer> targets(int from) {
    ArrayList<Integer> list = new ArrayList<>();
    for (int to = 0; to < 90; to++) if (legal(from, to)) list.add(to);
    return list;
  }

  public boolean hasMove() {
    for (int from = 0; from < 90; from++) {
      if (at(from) == ' ' || Character.isUpperCase(at(from)) != red) continue;
      for (int to = 0; to < 90; to++) if (legal(from, to)) return true;
    }
    return false;
  }

  public String engineProblem() {
    if (!XiangqiUtils.validateChessBoard(cells)) return "请核对将帅、士象位置和棋子数量";
    for (int i = 0; i < 90; i++) {
      char p = at(i);
      int row = i / 9, col = i % 9;
      if (p == ' ') continue;
      int r = Character.isUpperCase(p) ? 9 - row : row;
      switch (Character.toLowerCase(p)) {
        case 'k':
        case 'a':
          if (r > 2) return "请将双方将帅、士放回各自九宫";
          break;
        case 'b':
          if (!(r == 2 && (col == 0 || col == 4 || col == 8)
              || (r == 0 || r == 4) && (col == 2 || col == 6))) return "请核对象相位置";
          break;
        case 'p':
          if (r < 3 || r < 5 && col % 2 != 0) return "请核对兵卒位置";
          break;
      }
    }
    if (XiangqiUtils.isJiang(cells, !red)) return "非行棋方已被将军，请核对先手和局面";
    return null;
  }
}
