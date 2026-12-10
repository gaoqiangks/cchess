package org.tchess.mobile;

import com.sojourners.chess.board.ChessBoard;
import com.sojourners.chess.util.XiangqiUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.StringTokenizer;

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
    return moveStatus(m) == MoveStatus.LEGAL;
  }

  public boolean legal(int from, int to) {
    return moveStatus(from, to) == MoveStatus.LEGAL;
  }

  enum MoveStatus { LEGAL, ILLEGAL, SELF_CHECK }

  MoveStatus moveStatus(String m) {
    if (m == null || !m.matches("[a-i][0-9][a-i][0-9]")) return MoveStatus.ILLEGAL;
    return moveStatus(square(m, 0), square(m, 2));
  }

  private MoveStatus moveStatus(int from, int to) {
    char p = at(from), capture = at(to);
    if (p == ' ' || Character.isUpperCase(p) != red || Character.toUpperCase(capture) == 'K')
      return MoveStatus.ILLEGAL;
    if (!XiangqiUtils.canGo(cells, from / 9, from % 9, to / 9, to % 9)) return MoveStatus.ILLEGAL;
    cells[from / 9][from % 9] = ' ';
    cells[to / 9][to % 9] = p;
    boolean selfCheck = XiangqiUtils.isJiang(cells, red);
    cells[from / 9][from % 9] = p;
    cells[to / 9][to % 9] = capture;
    return selfCheck ? MoveStatus.SELF_CHECK : MoveStatus.LEGAL;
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

  List<String> variationMoves(String raw, int limit, boolean chineseNotation) {
    List<String> moves = new ArrayList<>();
    Position position = this;
    StringTokenizer tokens = new StringTokenizer(raw);
    while (moves.size() < limit && tokens.hasMoreTokens()) {
      String move = tokens.nextToken();
      if (!position.legal(move)) break;
      moves.add(chineseNotation ? position.notation(move) : move);
      position = position.after(move);
    }
    return moves;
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

  static boolean elephantPoint(int col, int rowFromHome) {
    return rowFromHome == 2 && (col == 0 || col == 4 || col == 8)
        || (rowFromHome == 0 || rowFromHome == 4) && (col == 2 || col == 6);
  }

  static int materialLimit(char p) {
    char t = Character.toLowerCase(p);
    return t == 'k' ? 1 : t == 'p' ? 5 : 2;
  }

  static boolean canStand(char piece, int square) {
    int x = square % 9, r = Character.isUpperCase(piece) ? 9 - square / 9 : square / 9;
    switch (Character.toLowerCase(piece)) {
      case 'k':
        return x >= 3 && x <= 5 && r <= 2;
      case 'a':
        return x >= 3 && x <= 5 && r <= 2 && (r + x) % 2 == 1;
      case 'b':
        return elephantPoint(x, r);
      case 'p':
        return r >= 5 || r >= 3 && x % 2 == 0;
      default:
        return true;
    }
  }

  public String engineProblem() {
    int[] count = new int[PIECES.length()];
    int[] homePawns = new int[2];
    int redGeneral = -1, blackGeneral = -1;
    for (int i = 0; i < 90; i++) {
      char p = at(i);
      if (p == ' ') continue;
      int index = PIECES.indexOf(p);
      if (index < 0) return "棋盘上有无法识别的棋子";
      boolean redPiece = Character.isUpperCase(p);
      int r = redPiece ? 9 - i / 9 : i / 9, col = i % 9;
      char type = Character.toLowerCase(p);
      int limit = materialLimit(p);
      String name = (redPiece ? "红" : "黑") + XiangqiUtils.map.get(p);
      if (++count[index] > limit) return name + "最多只能有" + limit + "枚";
      switch (type) {
        case 'k':
          if (!canStand(p, i)) return name + "必须在己方九宫内";
          if (redPiece) redGeneral = i;
          else blackGeneral = i;
          break;
        case 'a':
          if (!canStand(p, i)) return name + "只能放在己方九宫斜线的五个交点上";
          break;
        case 'b':
          if (!canStand(p, i)) return name + "不在己方的合法象位上";
          break;
        case 'p':
          if (r < 3) return name + "不能退到初始兵卒线后方";
          if (r < 5) {
            if (col % 2 != 0) return "未过河的" + name + "只能在一、三、五、七、九路";
            int side = redPiece ? 0 : 1;
            if ((homePawns[side] & (1 << col)) != 0) return "同一路不能有两枚未过河的" + name;
            homePawns[side] |= 1 << col;
          }
          break;
      }
    }
    if (redGeneral < 0 && blackGeneral < 0) return "请摆上红帅和黑将";
    if (redGeneral < 0) return "缺少红帅，请摆上红帅";
    if (blackGeneral < 0) return "缺少黑将，请摆上黑将";
    if (redGeneral % 9 == blackGeneral % 9) {
      int between = blackGeneral + 9;
      while (between < redGeneral && at(between) == ' ') between += 9;
      if (between == redGeneral) return "将帅不能在同一路上直接照面";
    }
    if (XiangqiUtils.isJiang(cells, !red)) return (red ? "黑将" : "红帅") + "正被将军，请核对行棋方或调整棋子";
    return null;
  }
}
