package org.cchess.mobile;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.sojourners.chess.manual.PgnChessManualImpl;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

final class DocumentActions {
  static final int OPEN = 101,
      IMAGE = 102,
      WRITE = 103,
      BOARD_PNG = 104,
      BOOK = 105,
      SKIN = 106,
      TREE = 107,
      ACTIVATE = 108,
      WEIGHT = 109;
  private final MainActivity a;
  final AlbumLaunch album;
  private Detector detector;
  static final int BINARY = 110,
      INSTALL_PERMISSION = 111,
      INSTALL_PACK = 112,
      SAVE_DIRECTORY = 113,
      CHANGE_DIRECTORY = 114,
      BROWSE_SAVE_DIRECTORY = 115;
  private static final String SAVE_FOLDER = "cchess棋谱";
  private static final String LEGACY_SAVE_FOLDER = "TCHESS棋谱";
  private static final int READ_WRITE =
      Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private String packId = "", packFile = "";
  private String weightEngine = "";
  private EditText weightOptions;
  private File staged;
  private String stagedSession = "", stagedTitle = "";
  private long stagedRevision;
  // Read and updated together on the record writer, including consecutive taps on Save.
  private Game savedStudy;
  private Uri savedStudyFile;
  private String lastAutoId = "";
  private long lastAutoRevision = -1;
  private Game lastAutoGame;

  DocumentActions(MainActivity a, Handler main) {
    this.a = a;
    album = new AlbumLaunch(main, this::openAlbum);
  }

  void restore(Bundle state) {
    if (state == null) return;
    stagedTitle = state.getString("stagedTitle", "");
    stagedSession = state.getString("stagedSession", "");
    stagedRevision = state.getLong("stagedRevision", -1);
    packId = state.getString("packId", "");
    packFile = state.getString("packFile", "");
    weightEngine = state.getString("weightEngine", "");
    String stage = state.getString("stage", "");
    if (!stage.isEmpty()) staged = new File(a.getCacheDir(), new File(stage).getName());
  }

  void state(Bundle b) {
    b.putString("stagedTitle", stagedTitle);
    b.putString("stagedSession", stagedSession);
    b.putLong("stagedRevision", stagedRevision);
    b.putString("packId", packId);
    b.putString("packFile", packFile);
    b.putString("weightEngine", weightEngine);
    if (staged != null) b.putString("stage", staged.getName());
  }

  void close() {
    if (detector != null)
      try {
        detector.close();
      } catch (Exception ignored) {
      }
  }

  void pick(int kind) {
    if (kind == IMAGE) {
      album.request();
      return;
    }
    boolean saveDirectory =
        kind == SAVE_DIRECTORY || kind == CHANGE_DIRECTORY || kind == BROWSE_SAVE_DIRECTORY;
    boolean tree = kind == SKIN || kind == TREE || saveDirectory;
    Intent i = new Intent(tree ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
    if (!tree) {
      i.addCategory(Intent.CATEGORY_OPENABLE);
      i.setType("*/*");
    }
    i.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    if (kind == OPEN || kind == TREE || saveDirectory)
      i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    launchFilePicker(i, kind, saveDirectory ? authorizedSaveTree() : null);
  }

  // A screenshot can be inserted as pending and then published in a second media update.
  // Some pickers snapshot the timeline on launch. Observe changes only, never query photos.
  static final class AlbumLaunch extends ContentObserver implements Runnable {
    private static final int RESUME_WINDOW_MS = 1200, PUBLISH_MS = 700, SETTLE_MS = 300;
    private static final int MAX_WAIT_MS = 1000;
    private final Handler main;
    private final Runnable open;
    private ContentResolver resolver;
    private long justResumedUntil, readyAt, deadline;

    AlbumLaunch(Handler main, Runnable open) {
      super(main);
      this.main = main;
      this.open = open;
    }

    void resume(ContentResolver content) {
      // The initial insertion may have happened while cchess was in the background.
      justResumedUntil = SystemClock.uptimeMillis() + RESUME_WINDOW_MS;
      try {
        content.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, this);
        resolver = content;
      } catch (SecurityException | IllegalArgumentException ignored) {
        // Some devices restrict notifications. The system picker still works without access.
      }
    }

    void pause() {
      main.removeCallbacks(this);
      deadline = 0;
      if (resolver != null) {
        resolver.unregisterContentObserver(this);
        resolver = null;
      }
    }

    @Override public void onChange(boolean selfChange) {
      onChange(selfChange, (Uri) null, 0);
    }

    @Override public void onChange(boolean selfChange, Uri uri, int flags) {
      int delay = (flags & ContentResolver.NOTIFY_INSERT) != 0 ? PUBLISH_MS : SETTLE_MS;
      readyAt = Math.max(readyAt, SystemClock.uptimeMillis() + delay);
      if (deadline != 0) {
        main.removeCallbacks(this);
        run();
      }
    }

    void request() {
      if (deadline != 0) return;
      long now = SystemClock.uptimeMillis();
      // Restoring the window can consume most of the publication window before a tap is
      // even possible. Give a quick tap its own bounded wait for the missing update.
      if (now < justResumedUntil) readyAt = Math.max(readyAt, now + PUBLISH_MS);
      deadline = now + MAX_WAIT_MS;
      run();
    }

    @Override public void run() {
      if (deadline == 0) return;
      long when = Math.min(readyAt, deadline);
      if (when > SystemClock.uptimeMillis()) {
        main.postAtTime(this, when);
      } else {
        deadline = 0;
        open.run();
      }
    }
  }

  void pickScreenshotFile() {
    // Bypass cached OEM galleries using the system file browser and its single-file grant.
    Intent file = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType("image/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:Pictures/Screenshots"))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    if (!startAlbum(file))
      a.ui.message("无法浏览文件", "请启用系统文件选择器，或从截图预览中把图片分享给 cchess。");
  }

  private void openAlbum() {
    if (a.isFinishing() || a.isDestroyed()) return;
    Intent photos = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
    photos.putExtra(MediaStore.EXTRA_PICK_IMAGES_LAUNCH_TAB, MediaStore.PICK_IMAGES_TAB_IMAGES);
    if (startAlbum(photos)) return;

    PackageManager pm = a.getPackageManager();
    Intent backport = new Intent("androidx.activity.result.contract.action.PICK_IMAGES");
    backport.putExtra("androidx.activity.result.contract.extra.PICK_IMAGES_LAUNCH_TAB",
        MediaStore.PICK_IMAGES_TAB_IMAGES);
    ResolveInfo picker = pm.resolveActivity(
        backport, PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
    if (picker != null && startAlbum(backport.setClassName(picker.activityInfo.packageName,
        picker.activityInfo.name).setType("image/*"))) return;

    Intent gallery = new Intent(Intent.ACTION_PICK)
        .setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
    if (openLegacyAlbum(gallery) || openLegacyAlbum(new Intent(Intent.ACTION_PICK).setType("image/*")))
      return;
    a.ui.message("无法打开系统相册", "请启用系统相册，或在相册中选中棋局图片，点「分享」并选择 cchess。");
  }

  private boolean openLegacyAlbum(Intent request) {
    PackageManager pm = a.getPackageManager();
    int flags = PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY;
    ResolveInfo preferred = pm.resolveActivity(request, flags);
    List<ResolveInfo> galleries = pm.queryIntentActivities(request, flags);
    // Some older devices also advertise their document browser for image pick requests.
    ResolveInfo first = null;
    for (ResolveInfo gallery : galleries) {
      String pkg = gallery.activityInfo.packageName;
      if (pkg.endsWith(".documentsui")) continue;
      if (first == null) first = gallery;
      if (preferred != null && pkg.equals(preferred.activityInfo.packageName)
          && gallery.activityInfo.name.equals(preferred.activityInfo.name)) {
        first = gallery;
        break;
      }
    }
    return first != null &&
        startAlbum(request.setClassName(first.activityInfo.packageName, first.activityInfo.name));
  }

  private boolean startAlbum(Intent intent) {
    try {
      a.startActivityForResult(intent, IMAGE);
      return true;
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      return false;
    }
  }

  private void launchFilePicker(Intent intent, int kind, Uri tree) {
    Uri folder =
        tree == null
            ? DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:")
            : DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder);
    try {
      a.startActivityForResult(intent, kind);
    } catch (ActivityNotFoundException | SecurityException e) {
      cancelled(kind);
      a.ui.message("无法浏览文件", "请检查系统文件选择器是否已启用。");
    }
  }

  private void create(int kind, String name, String mime) {
    Intent i =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .setType(mime)
            .addCategory(Intent.CATEGORY_OPENABLE);
    i.putExtra(Intent.EXTRA_TITLE, name);
    launchFilePicker(i, kind, null);
  }

  void result(int kind, Intent intent) {
    Uri uri = intent == null ? null : intent.getData();
    if (kind == IMAGE) {
      Uri photo = uri;
      if (photo == null && intent != null && intent.getClipData() != null
          && intent.getClipData().getItemCount() > 0) {
        photo = intent.getClipData().getItemAt(0).getUri();
      }
      if (photo != null) image(photo);
      return;
    }
    if (uri == null) {
      cancelled(kind);
      return;
    }
    if (kind == SAVE_DIRECTORY || kind == CHANGE_DIRECTORY || kind == BROWSE_SAVE_DIRECTORY) {
      try {
        a.getContentResolver().takePersistableUriPermission(uri, READ_WRITE);
      } catch (SecurityException e) {
        cancelled(kind);
        a.error(new IOException("未取得文件夹的读写权限，请选择可写入的文件夹。", e));
        return;
      }
      if (kind == SAVE_DIRECTORY) write(uri, true);
      else
        a.job(
            "正在打开棋谱目录",
            () -> recordFolder(uri),
            folder -> {
              a.prefs.set("saveTree", uri.toString());
              if (kind == BROWSE_SAVE_DIRECTORY)
                directory(uri, DocumentsContract.getDocumentId(folder));
              else a.notice("已设置默认存谱目录");
            });
      return;
    }
    int flags =
        intent.getFlags()
            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    try {
      if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
        if ((flags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0)
          a.getContentResolver()
              .takePersistableUriPermission(
                  uri,
                  Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        else
          a.getContentResolver()
              .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      }
    } catch (SecurityException ignored) {
    }
    switch (kind) {
      case OPEN:
        open(uri);
        break;
      case WRITE:
        write(uri, false);
        break;
      case BOARD_PNG:
        exportBoard(uri);
        break;
      case BOOK:
        importBook(uri);
        break;
      case TREE:
        a.prefs.set("directory", uri.toString());
        directory(uri, null);
        break;
      case SKIN:
        importSkin(uri);
        break;
      case WEIGHT:
        importWeight(uri);
        break;
      case BINARY:
        configureBinary(uri);
        break;
    }
  }

  private void configureBinary(Uri uri) {
    Ui.Form f = a.ui.new Form("添加安卓象棋引擎");
    EditText label = f.field("引擎名称", name(uri), false);
    Spinner protocol = f.select("通信协议", new String[] {"UCI", "UCCI"}, 0);
    f.caption("系统安装器会请你确认安装或更新「cchess 本地引擎库」。只选择你信任的安卓引擎文件。");
    f.show(
        () -> {
          String n = label.getText().toString().trim();
          if (n.isEmpty()) throw new IOException("请输入名称");
          String prot = protocol.getSelectedItemPosition() == 0 ? "uci" : "ucci";
          a.job(
              "正在准备本地引擎包",
              () -> EnginePacks.build(a, input(uri), n, prot),
              pack -> {
                packId = pack.id;
                packFile = pack.apk.getName();
                installPack();
              });
        });
  }

  void installPack() {
    if (packId.isEmpty() || packFile.isEmpty()) return;
    if (!a.getPackageManager().canRequestPackageInstalls()) {
      a.startActivityForResult(
          new Intent(
              android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
              Uri.parse("package:" + a.getPackageName())),
          INSTALL_PERMISSION);
      return;
    }
    Uri uri =
        new Uri.Builder()
            .scheme("content")
            .authority(BoardImageProvider.authority(a))
            .appendPath("enginepacks")
            .appendPath(packFile)
            .build();
    Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE, uri);
    intent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    intent.setClipData(ClipData.newRawUri("本地引擎库", uri));
    a.startActivityForResult(intent, INSTALL_PACK);
  }

  void installed(boolean ok) {
    try {
      if (ok) {
        EnginePacks.register(a, a.prefs, packId);
        a.menus.refreshEngineList();
        a.probe(() -> a.notice("已连接 " + a.prefs.engine().name));
      } else a.notice("安装未完成，原引擎配置仍可使用");
    } catch (Exception e) {
      a.error(e);
    } finally {
      if (!packFile.isEmpty())
        new File(new File(a.getCacheDir(), "enginepacks"), packFile).delete();
      packId = "";
      packFile = "";
    }
  }

  void pickWeight(String id, EditText options) {
    weightEngine = id;
    weightOptions = options;
    pick(WEIGHT);
  }

  private String withWeight(String options, File file) {
    List<String> all = new ArrayList<>();
    for (String line : options.split("\n")) {
      int sep = line.indexOf('=');
      if (!line.trim().isEmpty()
          && (sep < 0 || !line.substring(0, sep).trim().equalsIgnoreCase("EvalFile")))
        all.add(line);
    }
    all.add("EvalFile=" + file.getAbsolutePath());
    return String.join("\n", all);
  }

  private void importWeight(Uri uri) {
    String id = weightEngine.isEmpty() ? a.prefs.text("engineId", "builtin") : weightEngine;
    EditText field = weightOptions;
    weightOptions = null;
    weightEngine = "";
    a.job(
        "正在导入引擎权重",
        () -> {
          File dir = new File(a.getFilesDir(), "weights");
          dir.mkdirs();
          File file = File.createTempFile("eval-", ".nnue", dir);
          try {
            toFile(uri, file, 512L << 20);
            if (file.length() == 0) throw new IOException("权重文件为空");
            if (id.equals("builtin")) Engine.verifyBuiltinWeights(a, file);
            return file;
          } catch (Exception e) {
            file.delete();
            throw e;
          }
        },
        file -> {
          a.prefs.set("options:" + id, withWeight(a.prefs.text("options:" + id, ""), file));
          if (field != null) field.setText(withWeight(field.getText().toString(), file));
          if (id.equals(a.prefs.text("engineId", "builtin"))) a.refreshSearch();
          a.notice("已更新「" + a.prefs.engine(id).name + "」的权重文件");
        });
  }

  private InputStream input(Uri u) throws IOException {
    InputStream s = a.getContentResolver().openInputStream(u);
    if (s == null) throw new IOException("无法读取所选文件");
    return s;
  }

  private String name(Uri uri) {
    if ("file".equals(uri.getScheme())) return new File(uri.getPath()).getName();
    try (Cursor q =
        a.getContentResolver()
            .query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (q != null && q.moveToFirst()) return q.getString(0);
    } catch (Exception ignored) {
    }
    return uri.getLastPathSegment() == null ? "" : uri.getLastPathSegment();
  }

  private void toFile(Uri u, File dest, long max) throws IOException {
    try (InputStream s = input(u);
        OutputStream o = new BufferedOutputStream(new FileOutputStream(dest))) {
      Records.copy(s, o, max);
    }
  }

  void open(Uri uri) {
    String n = name(uri), ext = Records.extension(n);
    a.job(
        "正在读取棋谱",
        () -> {
          File tmp = File.createTempFile("open-", ".manual", a.getCacheDir());
          try {
            toFile(uri, tmp, Records.MAX_BYTES);
            return Records.read(tmp, ext);
          } finally {
            tmp.delete();
          }
        },
        g -> a.replace(g, n, uri.toString()));
  }

  void save(boolean as) {
    if (!as) {
      if (!stage("txq")) return;
      Uri tree = authorizedSaveTree();
      if (tree == null) pick(SAVE_DIRECTORY);
      else write(tree, true);
      return;
    }
    a.ui.choose(
        "另存为棋谱",
        new String[] {"TXQ · 完整棋谱树和评分", "PGN · 当前线路文本", "XQF · 象棋演播室", "CBR · 象棋桥"},
        i -> {
          String ext = Records.FORMATS[i];
          if (stage(ext))
            create(WRITE, Records.fileBase(stagedTitle) + "." + ext, "application/octet-stream");
        });
  }

  private Uri authorizedSaveTree() {
    String saved = a.prefs.text("saveTree", "");
    if (!saved.isEmpty())
      for (UriPermission grant : a.getContentResolver().getPersistedUriPermissions())
        if (grant.isReadPermission()
            && grant.isWritePermission()
            && saved.equals(grant.getUri().toString())) return grant.getUri();
    return null;
  }

  private Uri recordFolder(Uri tree) throws IOException {
    String id = DocumentsContract.getTreeDocumentId(tree);
    Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, id);
    ContentResolver resolver = a.getContentResolver();
    try (Cursor row =
        resolver.query(parent, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (row == null || !row.moveToFirst()) throw new FileNotFoundException();
      String name = row.getString(0);
      if (SAVE_FOLDER.equals(name) || LEGACY_SAVE_FOLDER.equals(name)) return parent;
    } catch (FileNotFoundException | SecurityException e) {
      if (tree.toString().equals(a.prefs.text("saveTree", ""))) a.prefs.set("saveTree", "");
      throw new IOException("保存位置已不可用。请再次选择默认存谱文件夹。", e);
    }
    Entry current = null;
    for (Entry e : children(tree, id)) {
      // Older versions stored the grant for the parent. Keep using its existing record folder.
      if (e.dir && LEGACY_SAVE_FOLDER.equals(e.name)) return e.uri;
      if (SAVE_FOLDER.equals(e.name)) current = e;
    }
    if (current != null) {
      if (current.dir) return current.uri;
      throw new IOException("所选位置已有同名文件，请选择其他文件夹。");
    }
    Uri folder =
        DocumentsContract.createDocument(
            resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, SAVE_FOLDER);
    if (folder == null) throw new IOException("无法新建「" + SAVE_FOLDER + "」文件夹");
    return folder;
  }

  private String recordTitle(Game game) {
    String source = "";
    if (game == a.parentGame || a.parentGame == null) {
      source = a.session.name;
      if (source.isEmpty() || source.startsWith("自动保存-"))
        source = a.prefs.text("localRecordName:" + a.session.id, source);
    }
    return Records.recordTitle(game, source);
  }

  private boolean stage(String ext) {
    try {
      discardStage();
      stagedTitle = recordTitle(a.game);
      staged = File.createTempFile("export-", "." + ext, a.getCacheDir());
      Records.saveNamed(a.game, stagedTitle, ext, staged);
      stagedSession = a.parentGame == null ? a.session.id : "";
      stagedRevision = a.session.revision;
      return true;
    } catch (Exception e) {
      discardStage();
      a.error(e);
      return false;
    }
  }

  private void discardStage() {
    if (staged != null) staged.delete();
    staged = null;
  }

  void cancelled(int kind) {
    if (kind == SAVE_DIRECTORY || kind == WRITE) discardStage();
    if (kind == WEIGHT) {
      weightOptions = null;
      weightEngine = "";
    }
  }

  private void copyRecord(File source, Uri dest) throws IOException {
    try (InputStream input = new FileInputStream(source);
        OutputStream output = a.getContentResolver().openOutputStream(dest, "wt")) {
      if (output == null) throw new IOException("不能写入所选文件");
      Records.copy(input, output, Records.MAX_BYTES);
    }
  }

  private Entry saveInFolder(Uri tree, Uri associated, String base, File source)
      throws IOException {
    Uri folder = recordFolder(tree);
    String previousId =
        associated != null
                && tree.getAuthority().equals(associated.getAuthority())
                && DocumentsContract.isDocumentUri(a, associated)
            ? DocumentsContract.getDocumentId(associated)
            : "";
    Set<String> used = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    for (Entry e : children(tree, DocumentsContract.getDocumentId(folder))) {
      if (!e.dir
          && Records.extension(e.name).equals("txq")
          && DocumentsContract.getDocumentId(e.uri).equals(previousId)) {
        File backup = File.createTempFile("previous-", ".txq", a.getCacheDir());
        try {
          toFile(e.uri, backup, Records.MAX_BYTES);
          try {
            copyRecord(source, e.uri);
          } catch (IOException | RuntimeException failure) {
            try {
              copyRecord(backup, e.uri);
            } catch (Exception restore) {
              failure.addSuppressed(restore);
            }
            throw failure;
          }
        } finally {
          backup.delete();
        }
        return e;
      }
      used.add(e.name);
    }
    base = Records.fileBase(base);
    String filename = base + ".txq";
    for (int n = 2; used.contains(filename); n++) filename = base + " (" + n + ").txq";
    ContentResolver resolver = a.getContentResolver();
    Uri file =
        DocumentsContract.createDocument(resolver, folder, "application/octet-stream", filename);
    if (file == null) throw new IOException("不能在默认目录中新建棋谱");
    try {
      copyRecord(source, file);
    } catch (IOException | RuntimeException e) {
      try {
        DocumentsContract.deleteDocument(resolver, file);
      } catch (Exception cleanup) {
        e.addSuppressed(cleanup);
      }
      throw e;
    }
    return new Entry(name(file), file, false);
  }

  private void write(Uri target, boolean inFolder) {
    if (staged == null || !staged.exists()) {
      a.notice("待保存的棋谱已失效，请再保存一次");
      return;
    }
    File f = staged;
    String documentId = stagedSession;
    String base = stagedTitle.isEmpty() ? recordTitle(a.game) : stagedTitle;
    long revision = stagedRevision;
    Game study = a.parentGame == null ? null : a.game;
    Uri previous =
        study == null && a.session.id.equals(documentId) && !a.session.uri.isEmpty()
            ? Uri.parse(a.session.uri)
            : null;
    staged = null;
    a.job(
        RecordCatalog.writer,
        null,
        () -> {
          try {
            if (inFolder) {
              Uri associated =
                  study != null && savedStudy == study
                      ? savedStudyFile
                      : a.records.primary(documentId, previous);
              Entry entry = saveInFolder(target, associated, base, f);
              a.prefs.set("saveTree", target.toString());
              if (!documentId.isEmpty()) a.records.remember(entry.uri, documentId, true);
              else {
                a.records.remember(
                    entry.uri, a.records.bind(entry.uri, UUID.randomUUID().toString()), false);
                savedStudy = study;
                savedStudyFile = entry.uri;
              }
              return entry;
            }
            copyRecord(f, target);
            a.records.remember(target, a.records.bind(target, UUID.randomUUID().toString()), false);
            return new Entry(name(target), target, false);
          } finally {
            f.delete();
          }
        },
        saved -> {
          if (a.parentGame == null && a.session.id.equals(documentId) && inFolder) {
            a.session.uri = saved.uri.toString();
            a.session.name = saved.name;
            a.session.dirty = a.session.revision != revision;
            a.persistSoon();
          }
          a.notice((inFolder ? "已存入默认目录：" : "已导出 ") + saved.name);
        });
  }

  void setAuto(String id, boolean enabled) {
    boolean changed = a.records.auto(id) != enabled;
    a.records.setAuto(id, enabled);
    if (!changed || !id.equals(a.session.id)) return;
    lastAutoGame = null;
    if (enabled) {
      if (authorizedSaveTree() == null && a.parentGame == null) save(false);
      else autosave(a.parentGame == null ? a.game : a.parentGame, true);
    }
  }

  void autosave(Game game) {
    autosave(game, false);
  }

  private void autosave(Game game, boolean force) {
    String id = a.session.id;
    long revision = a.session.revision;
    if (!force
        && !a.session.dirty
        && (!a.session.uri.isEmpty()
            || game.manual.getHead().getList().isEmpty()
                && Position.START.equals(game.manual.getFenCode()))) return;
    if (game == lastAutoGame && id.equals(lastAutoId) && lastAutoRevision == revision) return;
    String base = recordTitle(game);
    Uri source = a.session.uri.isEmpty() ? null : Uri.parse(a.session.uri);
    File tmp = null;
    try {
      tmp = File.createTempFile("autosave-", ".txq", a.getCacheDir());
      Records.saveNamed(game, base, "txq", tmp);
    } catch (Exception e) {
      if (tmp != null) tmp.delete();
      a.notice("自动保存失败：" + e.getMessage());
      return;
    }
    File snapshot = tmp;
    lastAutoId = id;
    lastAutoRevision = revision;
    lastAutoGame = game;
    RecordCatalog.writer.execute(
        () -> {
          try {
            if (!a.records.auto(id)) return;
            Uri tree = authorizedSaveTree();
            if (tree != null) {
              try {
                Entry saved = saveInFolder(tree, a.records.primary(id, source), base, snapshot);
                a.records.remember(saved.uri, id, true);
                a.runOnUiThread(
                    () -> {
                      if (!a.closed
                          && (game == a.game || game == a.parentGame)
                          && id.equals(a.session.id)
                          && a.session.revision == revision) {
                        a.session.uri = saved.uri.toString();
                        a.session.name = saved.name;
                        a.session.dirty = false;
                        a.persistSoon();
                      }
                    });
                return;
              } catch (Exception unavailable) {
                /* Keep a local copy if the provider is unavailable. */
              }
            }
            File local = new File(a.session.library, "自动保存-" + id + ".txq");
            Records.replace(snapshot, local);
            a.prefs.set("localRecordName:" + id, base + ".txq");
            a.records.remember(Uri.fromFile(local), id, false);
            if (tree != null) a.runOnUiThread(() -> a.notice("默认目录暂时无法写入，已存到应用内的「我的棋谱」"));
          } catch (Exception e) {
            a.runOnUiThread(
                () -> {
                  if (game == lastAutoGame && lastAutoRevision == revision) lastAutoGame = null;
                  a.notice("自动保存失败：" + e.getMessage());
                });
          } finally {
            snapshot.delete();
          }
        });
  }

  String text() throws IOException {
    File f = File.createTempFile("text-", ".pgn", a.getCacheDir());
    try {
      Records.save(a.game.manual, "pgn", f);
      return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    } finally {
      f.delete();
    }
  }

  void pasteRecord(String s) {
    Game g = new Game(new PgnChessManualImpl().getChessManualFromText(s));
    if (g.manual.getHead().getList().isEmpty() && !s.contains("[FEN "))
      throw new IllegalArgumentException("未识别到棋谱着法");
    a.replace(g, "", "");
  }

  void image(Uri uri) {
    image(uri, null);
  }

  private record ImageRead(Detector.Recognition result, Bitmap retry) {}

  void image(Uri uri, android.view.DragAndDropPermissions grant) {
    a.job(
        "正在本机识别棋盘",
        () -> {
          try {
            long start = SystemClock.elapsedRealtime();
            if (detector == null) detector = new Detector(a);
            Bitmap bitmap = bitmap(uri);
            boolean keep = false;
            try {
              Detector.Recognition result = detector.readForEditor(bitmap, start);
              keep = result.limited || result.partial && result.alternative == null
                  && result.bookCorrection == null;
              return new ImageRead(result, keep ? bitmap : null);
            } catch (Detector.NoQuickResult expired) {
              keep = true;
              return new ImageRead(null, bitmap);
            } finally {
              if (!keep) bitmap.recycle();
            }
          } finally {
            if (grant != null) grant.release();
          }
        },
        this::showImageRead);
  }

  // Retain the decoded pixels only for the lifetime of this prompt. A drag
  // permission may already have expired by the time the user requests a retry.
  private void showImageRead(ImageRead read) {
    if (read.retry == null) {
      chooseDiagram(read.result);
      return;
    }
    AlertDialog.Builder dialog = new AlertDialog.Builder(a)
        .setTitle("暂时无法确认棋局")
        .setMessage("深入识别会尝试更多角度，可能需要几秒钟。")
        .setNegativeButton("取消", (d, which) -> read.retry.recycle())
        .setOnCancelListener(d -> read.retry.recycle())
        .setPositiveButton("深入识别", (d, which) ->
            a.job("正在深入识别棋盘", () -> {
              try {
                return detector.readInDepth(read.retry);
              } finally {
                read.retry.recycle();
              }
            }, this::chooseDiagram));
    if (read.result != null)
      dialog.setNeutralButton("手动补子", (d, which) -> {
          read.retry.recycle();
          a.enterEditor(read.result.board, read.result.redToMove(), read.result.review,
              read.result.imageFlipped, true);
        });
    dialog.show();
  }

  void chooseDiagram(Detector.Recognition result) {
    if (result.alternative == null) {
      chooseReading(result);
      return;
    }
    String[] labels =
        result.sideBySide ? new String[] {"左侧棋盘", "右侧棋盘"} : new String[] {"上方棋盘", "下方棋盘"};
    new android.app.AlertDialog.Builder(a)
        .setTitle("选择要打开的棋盘")
        .setItems(labels, (dialog, which) -> chooseReading(which == 0 ? result : result.alternative))
        .setNegativeButton("取消", null)
        .show();
  }

  private void chooseReading(Detector.Recognition result) {
    if (result.bookCorrection == null) {
      editDiagram(result);
      return;
    }
    new AlertDialog.Builder(a)
        .setTitle("棋盘旁有勘误")
        .setItems(new String[] {"采用书中勘误", "查看原印棋盘"},
            (dialog, which) -> editDiagram(which == 0 ? result.bookCorrection : result))
        .setNegativeButton("取消", null)
        .show();
  }

  void editDiagram(Detector.Recognition result) {
    if (result.playable()) {
      a.enterEditor(
          result.board,
          result.redToMove(),
          result.review,
          result.imageFlipped,
          false);
      return;
    }
    // A partially visible board is offered explicitly as an editing aid, never as a new game.
    FrameLayout content = a.findViewById(android.R.id.content);
    View old = content.findViewWithTag("recognition-draft");
    if (old != null) content.removeView(old);
    LinearLayout bar = new LinearLayout(a);
    bar.setTag("recognition-draft");
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setPadding(a.ui.d(12), a.ui.d(5), a.ui.d(6), a.ui.d(5));
    bar.setBackgroundColor(Ui.PAPER);
    bar.setElevation(a.ui.d(8));
    bar.addView(
        a.ui.label("未识别出合法局面。" + result.problem(), 14, Ui.INK),
        new LinearLayout.LayoutParams(0, -2, 1));
    bar.addView(
        a.ui.button(
            "手动补子",
            true,
            () -> {
              content.removeView(bar);
              a.enterEditor(
                  result.board,
                  result.redToMove(),
                  result.review,
                  result.imageFlipped,
                  true);
            }));
    content.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    bar.postDelayed(() -> content.removeView(bar), 10000);
  }

  Bitmap bitmap(Uri uri) throws IOException {
    if (Build.VERSION.SDK_INT >= 28)
      return ImageDecoder.decodeBitmap(
          ImageDecoder.createSource(a.getContentResolver(), uri),
          (decoder, info, source) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            double scale = Math.min(1, 2400.0 / Math.max(w, h));
            decoder.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
          });
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    try (InputStream in = input(uri)) {
      BitmapFactory.decodeStream(in, null, opts);
    }
    opts.inJustDecodeBounds = false;
    opts.inSampleSize = 1;
    while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2400)
      opts.inSampleSize *= 2;
    Bitmap b;
    try (InputStream in = input(uri)) {
      b = BitmapFactory.decodeStream(in, null, opts);
    }
    if (b == null) throw new IOException("不支持的图片");
    try (InputStream in = input(uri)) {
      android.media.ExifInterface exif = new android.media.ExifInterface(in);
      int orientation = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
      int degrees = orientation == 3 ? 180 : orientation == 6 ? 90 : orientation == 8 ? 270 : 0;
      if (degrees != 0) {
        Matrix m = new Matrix();
        m.postRotate(degrees);
        Bitmap rotated = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        b.recycle();
        b = rotated;
      }
    } catch (IOException ignored) {
    }
    return b;
  }

  void saveImage() {
    String title = a.game.manual.getName();
    if ((title == null || title.trim().isEmpty())
        && a.parentGame == null
        && a.session.name.lastIndexOf('.') > 0)
      title = a.session.name.substring(0, a.session.name.lastIndexOf('.'));
    create(
        BOARD_PNG,
        (title == null || title.trim().isEmpty() ? "我的棋谱" : Records.fileBase(title)) + ".png",
        "image/png");
  }

  private void exportBoard(Uri dest) {
    try (OutputStream out = a.getContentResolver().openOutputStream(dest, "wt")) {
      if (out == null) throw new IOException("不能写入图片");
      Bitmap b = a.board.image();
      try {
        if (!b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("无法编码图片");
      } finally {
        b.recycle();
      }
      a.notice("局面图片已保存");
    } catch (Exception e) {
      a.error(e);
    }
  }

  void copyImage() {
    try {
      File folder = new File(a.getCacheDir(), "shared");
      folder.mkdirs();
      File f = new File(folder, UUID.randomUUID() + ".png");
      Bitmap b = a.board.image();
      try (OutputStream o = new FileOutputStream(f)) {
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
      } finally {
        b.recycle();
      }
      Uri u =
          new Uri.Builder()
              .scheme("content")
              .authority(BoardImageProvider.authority(a))
              .appendPath(f.getName())
              .build();
      a.clip().setPrimaryClip(ClipData.newUri(a.getContentResolver(), "象棋局面", u));
      a.notice("局面图片已复制");
    } catch (Exception e) {
      a.error(e);
    }
  }

  void pasteImage() {
    ClipData c = a.clip().getPrimaryClip();
    Uri u = c == null || c.getItemCount() == 0 ? null : c.getItemAt(0).getUri();
    if (u == null) {
      a.notice("剪贴板中没有图片");
      return;
    }
    image(u);
  }

  private void importBook(Uri u) {
    String n = new File(name(u)).getName();
    a.job(
        "正在导入本地开局库",
        () -> {
          String id = UUID.randomUUID() + "/" + n;
          File f = new File(a.books.folder, id);
          f.getParentFile().mkdirs();
          try {
            toFile(u, f, Long.MAX_VALUE);
            try (com.sojourners.chess.openbook.OpenBook b = Books.open(f.getAbsoluteFile())) {
              b.get(Position.parse(Position.START).cells, true);
            }
            return id;
          } catch (Exception e) {
            f.delete();
            f.getParentFile().delete();
            throw e;
          }
        },
        id -> {
          List<String> all = a.prefs.list("books");
          all.add(id);
          a.prefs.saveList("books", all);
          a.refreshSearch();
          a.notice("已添加 " + n);
        });
  }

  private static class Entry {
    String name;
    Uri uri;
    boolean dir;
    long modified;

    Entry(String name, Uri uri, boolean dir) {
      this.name = name;
      this.uri = uri;
      this.dir = dir;
    }
  }

  private List<Entry> children(Uri tree, String id) throws IOException {
    String parent = id == null ? DocumentsContract.getTreeDocumentId(tree) : id;
    Uri child = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
    List<Entry> out = new ArrayList<>();
    String[] cols = {
      DocumentsContract.Document.COLUMN_DOCUMENT_ID,
      DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      DocumentsContract.Document.COLUMN_MIME_TYPE,
      DocumentsContract.Document.COLUMN_LAST_MODIFIED
    };
    try (Cursor c = a.getContentResolver().query(child, cols, null, null, null)) {
      if (c == null) throw new IOException("无法读取所选文件夹");
      while (c.moveToNext()) {
        Entry entry =
            new Entry(
                c.getString(1),
                DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2)));
        entry.modified = c.getLong(3);
        out.add(entry);
      }
    }
    out.sort((x, y) -> x.dir == y.dir ? x.name.compareToIgnoreCase(y.name) : x.dir ? -1 : 1);
    return out;
  }

  private Entry savedEntry(Uri uri) {
    if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
      File file = new File(uri.getPath());
      if (!file.isFile()) return null;
      Entry e = new Entry(file.getName(), uri, false);
      e.modified = file.lastModified();
      return e;
    }
    String[] fields = {
      OpenableColumns.DISPLAY_NAME, DocumentsContract.Document.COLUMN_LAST_MODIFIED
    };
    try (Cursor q = a.getContentResolver().query(uri, fields, null, null, null)) {
      if (q == null || !q.moveToFirst()) return null;
      Entry e = new Entry(q.getString(0), uri, false);
      e.modified = q.getLong(1);
      return e;
    } catch (RuntimeException unavailable) {
      return null;
    }
  }

  private List<Entry> allRecords() {
    Map<String, Entry> rows = new LinkedHashMap<>();
    List<String> formats = Arrays.asList(Records.FORMATS);
    Uri tree = authorizedSaveTree();
    if (tree != null) {
      try {
        Uri folder = recordFolder(tree);
        for (Entry e : children(tree, DocumentsContract.getDocumentId(folder)))
          if (!e.dir && formats.contains(Records.extension(e.name)))
            rows.put(a.records.key(e.uri), e);
      } catch (IOException | RuntimeException ignored) {
        // Other locations and the local library are still available.
      }
    }
    List<Uri> sources = a.records.saved();
    File[] local = a.session.library.listFiles(File::isFile);
    if (local != null) for (File f : local) sources.add(Uri.fromFile(f));
    for (UriPermission grant : a.getContentResolver().getPersistedUriPermissions())
      if (grant.isReadPermission() && !DocumentsContract.isTreeUri(grant.getUri()))
        sources.add(grant.getUri());
    for (Uri u : sources) {
      String key = a.records.key(u);
      if (rows.containsKey(key)) continue;
      Entry e = savedEntry(u);
      if (e != null && e.name != null && formats.contains(Records.extension(e.name)))
        rows.put(key, e);
    }
    List<Entry> visible = new ArrayList<>();
    for (Entry e : rows.values()) {
      if ("file".equals(e.uri.getScheme())
          && e.name.startsWith("自动保存-")
          && e.name.endsWith(".txq")) {
        String id = a.records.bind(e.uri, UUID.randomUUID().toString());
        Uri primary = a.records.primary(id, null);
        Entry saved = primary == null ? null : rows.get(a.records.key(primary));
        if (saved != null && saved.modified >= e.modified) continue;
        e.name = a.prefs.text("localRecordName:" + id, e.name);
      }
      e.name = Records.displayName(e.name);
      visible.add(e);
    }
    visible.sort(
        Comparator.comparingLong((Entry e) -> e.modified).reversed().thenComparing(e -> e.name));
    return visible;
  }

  void myRecords() {
    LinearLayout content = a.ui.col();
    ListView list = new ListView(a);
    content.addView(list, -1, -2);
    AlertDialog dialog =
        new AlertDialog.Builder(a)
            .setTitle("我的棋谱")
            .setNeutralButton("浏览文件", (d, which) -> pick(OPEN))
            .setView(content)
            .setNegativeButton("关闭", null)
            .show();
    if (a.records.auto(a.session.id)) autosave(a.parentGame == null ? a.game : a.parentGame);
    a.job(
        RecordCatalog.writer,
        null,
        this::allRecords,
        rows -> {
          if (!dialog.isShowing()) return;
          if (rows.isEmpty()) {
            TextView hint = a.ui.label("还没有保存的棋谱。点棋盘下方的「存谱」即可加入。", 16, Ui.INK);
            int inset = a.ui.d(24);
            hint.setPadding(inset, a.ui.d(12), inset, a.ui.d(12));
            content.removeView(list);
            content.addView(hint, -1, -2);
            return;
          }
          String[] names = rows.stream().map(e -> e.name).toArray(String[]::new);
          list.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_list_item_1, names));
          list.setOnItemClickListener(
              (parent, view, position, itemId) -> {
                dialog.dismiss();
                open(rows.get(position).uri);
              });
          list.setOnItemLongClickListener(
              (parent, view, position, itemId) -> {
                Entry entry = rows.get(position);
                String id = a.records.bind(entry.uri, UUID.randomUUID().toString());
                boolean enabled = a.records.auto(id);
                dialog.dismiss();
                a.ui.choose(
                    entry.name,
                    new String[] {enabled ? "关闭此棋谱自动保存" : "开启此棋谱自动保存"},
                    i -> setAuto(id, !enabled));
                return true;
              });
        });
  }

  void library() {
    a.ui.choose(
        "棋谱目录",
        new String[] {"默认存谱目录", "自动保存的棋谱", "浏览已选目录", "选择手机上的棋谱目录"},
        i -> {
          if (i == 0) {
            Uri tree = authorizedSaveTree();
            if (tree == null) pick(BROWSE_SAVE_DIRECTORY);
            else
              a.job(
                  "正在打开棋谱目录",
                  () -> recordFolder(tree),
                  folder -> directory(tree, DocumentsContract.getDocumentId(folder)));
          } else if (i == 1) {
            File[] list = a.session.library.listFiles(File::isFile);
            List<Entry> rows = new ArrayList<>();
            if (list != null) {
              Arrays.sort(list, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
              for (File f : list) rows.add(new Entry(f.getName(), Uri.fromFile(f), false));
            }
            showEntries("自动保存", rows, null, null);
          } else if (i == 3 || a.prefs.text("directory", "").isEmpty()) pick(TREE);
          else directory(Uri.parse(a.prefs.text("directory", "")), null);
        });
  }

  private void directory(Uri tree, String docId) {
    a.job(
        "正在读取目录",
        () -> {
          List<Entry> rows = children(tree, docId);
          rows.removeIf(
              e -> !e.dir && !Arrays.asList(Records.FORMATS).contains(Records.extension(e.name)));
          return rows;
        },
        rows -> showEntries("棋谱目录", rows, tree, docId));
  }

  private void showEntries(String label, List<Entry> entries, Uri tree, String id) {
    AlertDialog.Builder dialog =
        new AlertDialog.Builder(a)
            .setTitle(label)
            .setNeutralButton("浏览文件", (d, which) -> pick(OPEN))
            .setNegativeButton("返回", null);
    if (entries.isEmpty()) {
      dialog.setMessage("这个目录没有棋谱").show();
      return;
    }
    String[] labels =
        entries.stream().map(e -> e.dir ? "▸  " + e.name : e.name).toArray(String[]::new);
    AlertDialog d =
        dialog.setItems(
                labels,
                (x, i) -> {
                  Entry e = entries.get(i);
                  if (e.dir) directory(tree, DocumentsContract.getDocumentId(e.uri));
                  else open(e.uri);
                })
            .show();
    d.getListView()
        .setOnItemLongClickListener(
            (parent, v, i, itemId) -> {
              Entry e = entries.get(i);
              if (e.dir) return true;
              d.dismiss();
              a.ui.choose(
                  e.name,
                  new String[] {"重命名", "删除棋谱"},
                  which -> {
                    Consumer<String> change =
                        next -> {
                          try {
                            Uri updated = null;
                            if (tree == null) {
                              File f = new File(e.uri.getPath());
                              if (next == null) {
                                if (!f.delete()) throw new IOException("删除失败");
                              } else {
                                File to = new File(f.getParentFile(), next);
                                if (to.exists() || !f.renameTo(to)) throw new IOException("重命名失败");
                                updated = Uri.fromFile(to);
                              }
                            } else if (next == null)
                              DocumentsContract.deleteDocument(a.getContentResolver(), e.uri);
                            else
                              updated =
                                  DocumentsContract.renameDocument(
                                      a.getContentResolver(), e.uri, next);
                            a.records.moved(e.uri, updated);
                            if (e.uri.toString().equals(a.session.uri)) {
                              a.session.uri = updated == null ? "" : updated.toString();
                              a.session.name = next == null ? "" : next;
                              a.persistSoon();
                            }
                            if (tree != null) directory(tree, id);
                            else library();
                          } catch (Exception ex) {
                            a.error(ex);
                          }
                        };
                    if (which == 1)
                      a.ui.confirm("删除棋谱", "确定删除 " + e.name + "？", () -> change.accept(null));
                    else {
                      Ui.Form f = a.ui.new Form("重命名");
                      EditText field = f.field("文件名", e.name, false);
                      f.show(
                          () -> {
                            String n = field.getText().toString().trim();
                            if (n.isEmpty()
                                || !new File(n).getName().equals(n)
                                || !Records.extension(n).equals(Records.extension(e.name)))
                              throw new IOException("请保留原扩展名");
                            change.accept(n);
                          });
                    }
                  });
              return true;
            });
  }

  private void importSkin(Uri tree) {
    a.job(
        "正在导入棋盘皮肤",
        () -> {
          String id = "自定义-" + UUID.randomUUID().toString().substring(0, 8);
          File dir = new File(a.getFilesDir(), "skins/" + id);
          dir.mkdirs();
          Set<String> wanted = new HashSet<>(Arrays.asList("board.png", "mask.png", "mask2.png"));
          for (char c : Position.PIECES.toCharArray())
            wanted.add((Character.isUpperCase(c) ? "r" : "b") + Character.toLowerCase(c) + ".png");
          try {
            for (Entry e : children(tree, null))
              if (!e.dir && wanted.contains(e.name.toLowerCase(Locale.ROOT))) {
                File f = new File(dir, e.name.toLowerCase(Locale.ROOT));
                toFile(e.uri, f, 16L << 20);
                BitmapFactory.Options opt = new BitmapFactory.Options();
                opt.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), opt);
                if (opt.outWidth < 1
                    || opt.outHeight < 1
                    || (long) opt.outWidth * opt.outHeight > 16000000L)
                  throw new IOException("皮肤图片尺寸异常");
              }
            if (!new File(dir, "board.png").isFile()) throw new IOException("所选目录缺少 board.png");
            return id;
          } catch (Exception e) {
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) f.delete();
            dir.delete();
            throw e;
          }
        },
        s -> {
          a.prefs.set("skin", s);
          a.board.invalidate();
          a.notice("皮肤已启用");
        });
  }
}
