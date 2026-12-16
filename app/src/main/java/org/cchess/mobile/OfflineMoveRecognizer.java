package org.cchess.mobile;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** One decoder per player turn. A continuous turn can contain many separate utterances. */
final class OfflineMoveRecognizer implements AutoCloseable {
  private static final String MODEL = "vosk-model-small-cn-0.22";
  private static final String PIECES = "炮马兵卒车相士帅将";
  private static final String NUMBERS = "一二三四五六七八九";
  private static final String ACTIONS = "进退平";
  private static final Pattern COMMAND = Pattern.compile("(?:[红黑][方棋]?)?走?(?:[" + PIECES
      + "][" + NUMBERS + "]|[前中后" + NUMBERS + "][" + PIECES + "])[" + ACTIONS
      + "][" + NUMBERS + "]");

  private final Context context;
  private Model model;
  private Recognizer recognizer;

  OfflineMoveRecognizer(Context context) {
    this.context = context.getApplicationContext();
  }

  void prepare(boolean continuous) throws IOException {
    endTurn();
    if (model == null) {
      LibVosk.setLogLevel(LogLevel.WARNINGS);
      model = new Model(install(context).toString());
    }
    recognizer = new Recognizer(model, 16000f, grammar());
    recognizer.setWords(true);
    // Bound each decoding segment. Silent endpoints do not time out the conversation.
    if (continuous) recognizer.setEndpointerDelays(15f, .7f, 30f);
  }

  boolean accept(short[] pcm, int n) {
    if (recognizer == null) throw new IllegalStateException("请先初始化语音识别");
    if (n < 0 || n > pcm.length) throw new IllegalArgumentException("无效的录音长度");
    return n > 0 && recognizer.acceptWaveForm(pcm, n);
  }

  // getResult completes the current segment and allows the next acceptWaveForm on this decoder.
  List<String> utterance() throws IOException {
    return decode(recognizer.getResult());
  }

  List<String> finish() throws IOException {
    if (recognizer == null) return Collections.emptyList();
    try {
      return decode(recognizer.getFinalResult());
    } finally {
      endTurn();
    }
  }

  private static List<String> decode(String json) throws IOException {
    try {
      JSONObject result = new JSONObject(json);
      String text = result.optString("text").replace(" ", "");
      if (!COMMAND.matcher(text).matches()) return Collections.emptyList();
      // A single best transcript retains per-word confidence. Never salvage a move
      // from a longer sentence or use the current board to guess an uncertain word.
      JSONArray words = result.optJSONArray("result");
      if (words == null || words.length() != text.length()) return Collections.emptyList();
      double sum = 0;
      for (int i = 0; i < words.length(); i++) {
        double confidence = words.getJSONObject(i).optDouble("conf", 0);
        if (confidence < 0.5) return Collections.emptyList();
        sum += confidence;
      }
      return sum >= 0.8 * words.length() ? Collections.singletonList(text) : Collections.emptyList();
    } catch (JSONException e) {
      throw new IOException("无法解析语音识别结果", e);
    }
  }

  void endTurn() {
    if (recognizer != null) {
      recognizer.close();
      recognizer = null;
    }
  }

  @Override public void close() {
    endTurn();
    if (model != null) {
      model.close();
      model = null;
    }
  }

  // This model recognizes both chē and jū as 车. Homophones such as 相/象 and
  // 仕/士 share one token to avoid splitting confidence across equivalent readings.
  private static String grammar() {
    JSONArray phrases = new JSONArray().put("红 方").put("黑 方")
        .put("红 棋").put("黑 棋").put("[unk]").put("走");
    pairs(phrases, PIECES, NUMBERS);
    pairs(phrases, "前中后", PIECES);
    pairs(phrases, NUMBERS, ACTIONS);
    pairs(phrases, ACTIONS, NUMBERS);
    pairs(phrases, PIECES, ACTIONS);
    return phrases.toString();
  }

  private static void pairs(JSONArray phrases, String left, String right) {
    for (int i = 0; i < left.length(); i++) {
      for (int j = 0; j < right.length(); j++) {
        phrases.put(left.charAt(i) + " " + right.charAt(j));
      }
    }
  }

  private static synchronized Path install(Context context) throws IOException {
    Path root = context.getNoBackupFilesDir().toPath().normalize();
    Path target = root.resolve(MODEL);
    if (Files.isDirectory(target)) return target;

    // Only publish a complete model. Reclaim a partial copy after process death.
    Path stage = root.resolve(MODEL + ".part");
    removeStage(stage.toFile());
    Files.createDirectory(stage);
    try {
      String prefix = MODEL + "/";
      long size = 0;
      try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(
          context.getAssets().open("voice/" + MODEL + ".zip")))) {
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
          if (entry.isDirectory()) continue;
          String name = entry.getName();
          if (!name.startsWith(prefix)) throw new IOException("语音模型目录不正确");
          Path file = stage.resolve(name.substring(prefix.length())).normalize();
          if (!file.startsWith(stage)) throw new IOException("语音模型路径不正确");
          Files.createDirectories(file.getParent());
          size += Files.copy(zip, file);
        }
      }
      // Total uncompressed size of the bundled small-cn-0.22 archive.
      if (size != 68_292_271L) throw new IOException("离线语音模型不完整");
      return Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      removeStage(stage.toFile());
    }
  }

  private static void removeStage(File file) throws IOException {
    File[] children = file.listFiles();
    if (children != null) {
      for (File child : children) removeStage(child);
    }
    Files.deleteIfExists(file.toPath());
  }
}
