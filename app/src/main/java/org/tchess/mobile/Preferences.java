package org.tchess.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

final class Preferences {
  static final int MAX_HINT_MOVES_PER_SIDE = 20;
  static final int MIN_ARROW_WIDTH_PERCENT = 50, MAX_ARROW_WIDTH_PERCENT = 200;
  final SharedPreferences data;
  private final Context context;

  Preferences(Context context) {
    this.context = context.getApplicationContext();
    data = context.getSharedPreferences("tchess", Context.MODE_PRIVATE);
  }

  boolean flag(String k, boolean d) {
    return data.getBoolean(k, d);
  }

  void set(String k, boolean v) {
    data.edit().putBoolean(k, v).apply();
  }

  int number(String k, int d) {
    return data.getInt(k, d);
  }

  int hintMovesPerSide() {
    // Preserve the numeric preference stored by 0.2.6.
    return Math.max(1, Math.min(MAX_HINT_MOVES_PER_SIDE, number("hintPlies", 3)));
  }

  int arrowWidthPercent() {
    return Math.max(MIN_ARROW_WIDTH_PERCENT,
        Math.min(MAX_ARROW_WIDTH_PERCENT, number("arrowWidthPercent", 100)));
  }

  void set(String k, int v) {
    data.edit().putInt(k, v).apply();
  }

  String text(String k, String d) {
    return data.getString(k, d);
  }

  void set(String k, String v) {
    data.edit().putString(k, v).apply();
  }

  List<String> list(String key) {
    ArrayList<String> out = new ArrayList<>();
    try {
      JSONArray arr = new JSONArray(text(key, "[]"));
      for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
    } catch (JSONException ignored) {
    }
    return out;
  }

  void saveList(String key, List<String> list) {
    set(key, new JSONArray(list).toString());
  }

  Engine.Config engine() {
    return engine(text("engineId", "builtin"));
  }

  List<String> engines() {
    List<String> ids = list("engineIds");
    if (!flag("builtinRemoved", false)) ids.add(0, "builtin");
    return ids;
  }

  int engineNumber(String id, String key, int fallback) {
    return number("engine:" + id + ":" + key, number(key, fallback));
  }

  Engine.Config engine(String id) {
    String path = text("path:" + id, "");
    int slash = id.indexOf('/');
    if (slash > 0) {
      try {
        String directory =
            context
                .getPackageManager()
                .getApplicationInfo(id.substring(0, slash), 0)
                .nativeLibraryDir;
        path = new java.io.File(directory, id.substring(slash + 1)).getPath();
      } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
      }
    }
    return new Engine.Config(
        text("name:" + id, id.equals("builtin") ? "皮卡鱼" : "引擎"),
        path,
        text("protocol:" + id, "uci"),
        text("options:" + id, ""),
        engineNumber(id, "threads", 2),
        engineNumber(id, "hash", 32),
        engineNumber(id, "multi", 1));
  }

  String go() {
    String id = text("engineId", "builtin");
    String mode = text("engine:" + id + ":mode", text("mode", "movetime"));
    return mode
        + " "
        + engineNumber(
            id,
            "value:" + mode,
            mode.equals("movetime") ? 1000 : mode.equals("depth") ? 12 : 50000);
  }
}
