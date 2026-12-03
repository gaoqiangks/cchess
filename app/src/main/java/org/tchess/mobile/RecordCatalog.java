package org.tchess.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Stable record identities survive reopening a document through a different picker URI. */
final class RecordCatalog {
  static final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final Context context;
  private final Preferences prefs;
  private static final String URI_PREFIX = "savedRecord:";

  RecordCatalog(Context context, Preferences prefs) {
    this.context = context.getApplicationContext();
    this.prefs = prefs;
  }

  String key(Uri uri) {
    return DocumentsContract.isDocumentUri(context, uri)
        ? uri.getAuthority() + "/" + DocumentsContract.getDocumentId(uri)
        : uri.toString();
  }

  boolean defaultAuto() {
    return prefs.flag("autoNew", !prefs.text("auto", "").isEmpty());
  }

  boolean auto(String id) {
    return prefs.flag("autoRecord:" + id, defaultAuto());
  }

  void setAuto(String id, boolean value) {
    prefs.set("autoRecord:" + id, value);
  }

  String bind(Uri uri, String fallback) {
    String id = fallback;
    if (uri != null) {
      String key = key(uri);
      String known = prefs.text("recordId:" + key, "");
      if (!known.isEmpty()) id = known;
      else {
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
          String name = new File(uri.getPath()).getName();
          if (name.startsWith("自动保存-") && name.lastIndexOf('.') > 5) {
            try {
              id = UUID.fromString(name.substring(5, name.lastIndexOf('.'))).toString();
            } catch (IllegalArgumentException ignored) {
            }
          }
        }
        prefs.set("recordId:" + key, id);
      }
    }
    if (!prefs.data.contains("autoRecord:" + id)) setAuto(id, defaultAuto());
    return id;
  }

  void remember(Uri uri, String id, boolean primary) {
    String key = key(uri);
    SharedPreferences.Editor edit =
        prefs
            .data
            .edit()
            .putString(URI_PREFIX + key, uri.toString())
            .putString("recordId:" + key, id);
    if (primary) edit.putString("primaryRecord:" + id, uri.toString());
    edit.apply();
  }

  Uri primary(String id, Uri fallback) {
    String value = prefs.text("primaryRecord:" + id, "");
    return value.isEmpty() ? fallback : Uri.parse(value);
  }

  List<Uri> saved() {
    List<Uri> out = new ArrayList<>();
    for (Map.Entry<String, ?> e : prefs.data.getAll().entrySet())
      if (e.getKey().startsWith(URI_PREFIX)) out.add(Uri.parse((String) e.getValue()));
    return out;
  }

  void moved(Uri old, Uri updated) {
    String oldKey = key(old), id = prefs.text("recordId:" + oldKey, "");
    if (id.isEmpty()) return;
    Uri primary = primary(id, null);
    boolean wasPrimary = primary != null && key(primary).equals(oldKey);
    SharedPreferences.Editor edit =
        prefs.data.edit().remove(URI_PREFIX + oldKey).remove("recordId:" + oldKey);
    if (wasPrimary) edit.remove("primaryRecord:" + id);
    edit.apply();
    if (updated != null) remember(updated, id, wasPrimary);
  }
}
