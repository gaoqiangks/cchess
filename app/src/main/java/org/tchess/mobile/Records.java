package org.tchess.mobile;

import com.sojourners.chess.manual.*;
import com.sojourners.chess.model.ManualRecord;
import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

final class Records {
  static final String[] FORMATS = {"txq", "pgn", "xqf", "cbr"};
  static final int MAX_BYTES = 32 * 1024 * 1024;
  private static final DateTimeFormatter CLOCK_NAME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
  private static final Pattern TIMESTAMP_NAME =
      Pattern.compile(
          "\\d{4}-\\d{2}-\\d{2} \\d{2}[:：]\\d{2}[:：]\\d{2}(?: \\(\\d+\\))?(?:\\.[^.]+)?");

  static String displayName(String filename) {
    return TIMESTAMP_NAME.matcher(filename).matches() ? filename.replace('：', ':') : filename;
  }

  static String fileBase(String title) {
    if (TIMESTAMP_NAME.matcher(title).matches()) title = title.replace(':', '：');
    String safe = title.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
    return safe.substring(
        0, safe.offsetByCodePoints(0, Math.min(56, safe.codePointCount(0, safe.length()))));
  }

  static String recordTitle(Game game, String source) {
    String title = game.manual.getName();
    if (title != null && !title.trim().isEmpty()) return title.trim();
    int dot = source.lastIndexOf('.');
    if (dot > 0) return displayName(source.substring(0, dot));
    if (game.suggestedSaveTime == null)
      game.suggestedSaveTime = CLOCK_NAME.format(LocalDateTime.now());
    return game.suggestedSaveTime;
  }

  /** Serializes on the caller's UI thread without changing the editable match metadata. */
  static void saveNamed(Game game, String title, String ext, File dest) throws IOException {
    String original = game.manual.getName();
    try {
      if (original == null || original.trim().isEmpty()) game.manual.setName(title);
      save(game.manual, ext, dest);
    } finally {
      game.manual.setName(original);
    }
  }

  static String extension(String name) {
    int dot = name.lastIndexOf('.');
    return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  static ChessManualService codec(String ext) {
    switch (ext) {
      case "txq":
        return new TxqChessManualImpl();
      case "pgn":
        return new PgnChessManualImpl();
      case "xqf":
        return new XqfChessManualImpl();
      case "cbr":
        return new CbrChessManualImpl();
      default:
        throw new IllegalArgumentException("请选择 TXQ、PGN、XQF 或 CBR 棋谱");
    }
  }

  static Game read(File file, String ext) {
    if (file.length() > MAX_BYTES) throw new IllegalArgumentException("棋谱文件过大");
    ChessManual m = codec(ext).openChessManual(file);
    if (m == null || m.getHead() == null) throw new IllegalArgumentException("棋谱格式错误");
    Set<ManualRecord> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    ArrayDeque<ManualRecord> todo = new ArrayDeque<>();
    todo.add(m.getHead());
    while (!todo.isEmpty()) {
      ManualRecord n = todo.remove();
      if (!seen.add(n) || seen.size() > 200000 || n.getList() == null)
        throw new IllegalArgumentException("棋谱树损坏");
      if (n != m.getHead() && (n.getMove() == null || !n.getMove().matches("[a-i][0-9][a-i][0-9]")))
        throw new IllegalArgumentException("棋谱含无法解析的着法");
      if (n.getNext() < 0 || n.getNext() >= n.getList().size()) n.setNext(0);
      todo.addAll(n.getList());
    }
    return new Game(m);
  }

  static void save(ChessManual m, String ext, File dest) throws IOException {
    File tmp = File.createTempFile("manual-", ".tmp", dest.getParentFile());
    try {
      codec(ext).saveChessManual(m, tmp);
      if (tmp.length() == 0) throw new IOException("棋谱写入失败");
      replace(tmp, dest);
    } finally {
      tmp.delete();
    }
  }

  static void replace(File src, File dest) throws IOException {
    try {
      Files.move(
          src.toPath(),
          dest.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
  }

  static void copy(InputStream input, OutputStream output, long limit) throws IOException {
    byte[] buf = new byte[65536];
    long count = 0;
    int n;
    while ((n = input.read(buf)) != -1) {
      count += n;
      if (count > limit) throw new IOException("文件超过支持的大小");
      output.write(buf, 0, n);
    }
  }
}
