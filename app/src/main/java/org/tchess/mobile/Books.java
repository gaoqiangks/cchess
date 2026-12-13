package org.tchess.mobile;

import android.content.Context;
import com.sojourners.chess.model.BookData;
import com.sojourners.chess.openbook.*;
import java.io.*;
import java.net.*;
import java.util.*;

final class Books {
  final File folder;
  final Preferences prefs;
  static final String DEFAULT_CLOUD = "http://www.chessdb.cn/chessdb.php";

  Books(Context c, Preferences prefs) {
    this.prefs = prefs;
    folder = new File(c.getFilesDir(), "books");
    folder.mkdirs();
  }

  void deleteCopy(String id) throws IOException {
    // Imports live in separate subdirectories even when their file names match.
    File root = folder.getCanonicalFile();
    File copy = new File(root, id);
    File dir = copy.getParentFile();
    if (dir == null || !root.equals(dir.getParentFile()) || !copy.equals(copy.getCanonicalFile()))
      throw new IOException("开局库副本路径无效");
    if (copy.exists() && (!copy.isFile() || !copy.delete()))
      throw new IOException("无法删除「" + copy.getName() + "」的副本，请重试。");
    dir.delete(); // Only remove the import directory if it is empty.
  }

  static final class Result {
    final List<BookData> rows = new ArrayList<>();
    final List<String> errors = new ArrayList<>();
  }

  Result query(Position position, int ply) {
    Result result = new Result();
    boolean off = ply / 2 >= prefs.number("bookCutoff", 30);
    int strategy = prefs.number("bookRule", 0);
    for (String filename : prefs.list("books")) {
      if (off) break;
      try (OpenBook book = open(new File(folder, filename))) {
        result.rows.addAll(order(book.get(position.cells, position.red), strategy));
      } catch (Exception e) {
        result.errors.add(new File(filename).getName() + "：" + e.getMessage());
      }
    }
    if (prefs.flag("cloud", false)) {
      try {
        List<BookData> cloud =
            order(cloud(position.fen(), off || prefs.flag("cloudFinal", false)), strategy);
        result.rows.addAll(prefs.flag("localFirst", true) ? result.rows.size() : 0, cloud);
      } catch (Exception e) {
        result.errors.add("云库：" + e.getMessage());
      }
    }
    result.rows.removeIf(item -> !position.legal(item.getMove()));
    return result;
  }

  static OpenBook open(File f) throws Exception {
    switch (Records.extension(f.getName())) {
      case "xqb":
        return new XqbOpenBook(f.getPath());
      case "pfbook":
        return new PfOpenBook(f.getPath());
      case "obk":
        return new BhOpenBook(f.getPath());
      default:
        throw new IOException("支持 XQB、OBK、pfBook");
    }
  }

  private static List<BookData> order(List<BookData> rows, int rule) {
    if (rule == 3) Collections.shuffle(rows);
    else if (rule == 1) rows.sort((a, b) -> Double.compare(b.getWinRate(), a.getWinRate()));
    else {
      rows.sort((a, b) -> Integer.compare(b.getScore(), a.getScore()));
      if (rule == 2) {
        int end = 0;
        while (end < rows.size() && rows.get(end).getScore() > 0) end++;
        Collections.shuffle(rows.subList(0, end));
      }
    }
    return rows;
  }

  private List<BookData> cloud(String fen, boolean finalOnly) throws IOException {
    String base = prefs.text("cloudUrl", DEFAULT_CLOUD);
    URL url =
        new URL(
            base
                + (base.contains("?") ? "&" : "?")
                + "action=queryall&board="
                + URLEncoder.encode(fen, "UTF-8"));
    if (!url.getProtocol().equals("https") && !url.getProtocol().equals("http"))
      throw new IOException("云库地址需使用 HTTP 或 HTTPS");
    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
    int ms = prefs.number("cloudTimeout", 2500);
    conn.setConnectTimeout(ms);
    conn.setReadTimeout(ms);
    conn.setRequestProperty("User-Agent", "cchess-Android/" + BuildConfig.VERSION_NAME);
    try (InputStream in = conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Records.copy(in, out, 1024 * 1024);
      return parseCloud(out.toString("UTF-8"), finalOnly);
    } finally {
      conn.disconnect();
    }
  }

  static List<BookData> parseCloud(String text, boolean finalOnly) {
    ArrayList<BookData> result = new ArrayList<>();
    for (String row : text.replace("\u0000", "").split("\\|")) {
      BookData item = new BookData();
      item.setSource("云库");
      for (String field : row.trim().split(",")) {
        String[] kv = field.split(":", 2);
        if (kv.length != 2) continue;
        try {
          switch (kv[0].trim()) {
            case "move":
              item.setMove(kv[1].trim());
              break;
            case "score":
              item.setScore(Integer.parseInt(kv[1].trim()));
              break;
            case "winrate":
              item.setWinRate(Double.parseDouble(kv[1].trim()));
              break;
            case "note":
              item.setNote(kv[1]);
              break;
          }
        } catch (NumberFormatException ignored) {
        }
      }
      if (item.getMove() != null
          && (!finalOnly || item.getNote() != null && item.getNote().matches(".*[WDL].*")))
        result.add(item);
    }
    return result;
  }
}
