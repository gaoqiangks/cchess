package org.tchess.mobile;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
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
  private Detector detector;
  static final int BINARY = 110, INSTALL_PERMISSION = 111, INSTALL_PACK = 112;
  private String packId = "", packFile = "";
  private String pendingExt = "txq";
  private File staged;
  private String stagedSession = "";
  private long stagedRevision;

  DocumentActions(MainActivity a) {
    this.a = a;
  }

  void restore(Bundle state) {
    if (state == null) return;
    pendingExt = state.getString("pendingExt", "txq");
    stagedSession = state.getString("stagedSession", "");
    stagedRevision = state.getLong("stagedRevision", -1);
    packId = state.getString("packId", "");
    packFile = state.getString("packFile", "");
    String stage = state.getString("stage", "");
    if (!stage.isEmpty()) staged = new File(a.getCacheDir(), new File(stage).getName());
  }

  void state(Bundle b) {
    b.putString("pendingExt", pendingExt);
    b.putString("stagedSession", stagedSession);
    b.putLong("stagedRevision", stagedRevision);
    b.putString("packId", packId);
    b.putString("packFile", packFile);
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
      openAlbum();
      return;
    }
    boolean tree = kind == SKIN || kind == TREE;
    Intent i = new Intent(tree ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
    if (!tree) {
      i.addCategory(Intent.CATEGORY_OPENABLE);
      i.setType("*/*");
    }
    i.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    if (kind == OPEN || kind == TREE) i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    a.startActivityForResult(i, kind);
  }

  private void openAlbum() {
    if (launchAlbum(new Intent("android.provider.action.PICK_IMAGES").setType("image/*"))) return;
    Intent gallery =
        new Intent(Intent.ACTION_PICK)
            .setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
    if (launchAlbum(gallery) || launchAlbum(new Intent(Intent.ACTION_PICK).setType("image/*")))
      return;
    a.ui.message("选择棋盘照片", "这台设备没有可用的照片选择器。请在手机相册中选中棋盘照片，点分享并选择「TCHESS 象棋」。");
  }

  private boolean launchAlbum(Intent request) {
    android.content.pm.PackageManager managers = a.getPackageManager();
    List<Intent> matches = new ArrayList<>();
    android.content.pm.ResolveInfo preferred =
        managers.resolveActivity(request, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
    for (android.content.pm.ResolveInfo info :
        managers.queryIntentActivities(
            request, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)) {
      String pkg = info.activityInfo.packageName;
      if (pkg.endsWith(".documentsui")) continue;
      Intent candidate = new Intent(request).setClassName(pkg, info.activityInfo.name);
      if (preferred != null
          && preferred.activityInfo != null
          && pkg.equals(preferred.activityInfo.packageName)
          && info.activityInfo.name.equals(preferred.activityInfo.name)) {
        matches.clear();
        matches.add(candidate);
        break;
      }
      matches.add(candidate);
    }
    if (matches.isEmpty()) return false;
    Intent selected = matches.remove(0);
    if (!matches.isEmpty())
      selected =
          Intent.createChooser(selected, "选择相册")
              .putExtra(Intent.EXTRA_INITIAL_INTENTS, matches.toArray(new Intent[0]));
    try {
      a.startActivityForResult(selected, IMAGE);
      return true;
    } catch (ActivityNotFoundException | SecurityException e) {
      return false;
    }
  }

  private void create(int kind, String name, String mime) {
    Intent i =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .setType(mime)
            .addCategory(Intent.CATEGORY_OPENABLE);
    i.putExtra(Intent.EXTRA_TITLE, name);
    a.startActivityForResult(i, kind);
  }

  void result(int kind, Intent intent) {
    Uri uri = intent == null ? null : intent.getData();
    if (uri == null) return;
    if (kind == IMAGE) {
      image(uri);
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
        write(uri);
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
    f.caption("系统安装器会请你确认安装或更新「TCHESS 本地引擎库」。只选择你信任的安卓引擎文件。");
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
            .authority("org.tchess.mobile.images")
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

  private void importWeight(Uri uri) {
    String id = a.prefs.text("engineId", "builtin");
    a.job(
        "正在复制引擎权重",
        () -> {
          File dir = new File(a.getFilesDir(), "weights");
          dir.mkdirs();
          File file = File.createTempFile("eval-", ".nnue", dir);
          try {
            toFile(uri, file, 512L << 20);
            if (file.length() == 0) throw new IOException("权重文件为空");
            return file;
          } catch (Exception e) {
            file.delete();
            throw e;
          }
        },
        file -> {
          List<String> options = new ArrayList<>();
          for (String line : a.prefs.text("options:" + id, "").split("\n"))
            if (!line.trim().isEmpty() && !line.toLowerCase(Locale.ROOT).startsWith("evalfile="))
              options.add(line);
          options.add("EvalFile=" + file.getAbsolutePath());
          a.prefs.set("options:" + id, String.join("\n", options));
          a.refreshSearch();
          a.notice("权重文件已设为当前引擎的 EvalFile");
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
    if (!as && !a.session.uri.isEmpty() && a.parentGame == null) {
      pendingExt = Records.extension(a.session.name);
      if (stage(pendingExt)) write(Uri.parse(a.session.uri));
      return;
    }
    a.ui.choose(
        "另存为棋谱",
        new String[] {"TXQ · 完整棋谱树和评分", "PGN · 当前线路文本", "XQF · 象棋演播室", "CBR · 象棋桥"},
        i -> {
          pendingExt = Records.FORMATS[i];
          if (stage(pendingExt))
            create(WRITE, title() + "." + pendingExt, "application/octet-stream");
        });
  }

  private String title() {
    String s = a.game.manual.getName();
    return s == null || s.trim().isEmpty() ? "我的棋谱" : s.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
  }

  private boolean stage(String ext) {
    try {
      if (staged != null) staged.delete();
      staged = File.createTempFile("export-", "." + ext, a.getCacheDir());
      Records.save(a.game.manual, ext, staged);
      stagedSession = a.parentGame == null ? a.session.id : "";
      stagedRevision = a.session.revision;
      return true;
    } catch (Exception e) {
      a.error(e);
      return false;
    }
  }

  private void write(Uri uri) {
    if (staged == null || !staged.exists()) {
      a.notice("待保存的棋谱已失效，请再保存一次");
      return;
    }
    File f = staged;
    String documentId = stagedSession;
    long revision = stagedRevision;
    staged = null;
    a.job(
        "正在保存棋谱",
        () -> {
          try (InputStream s = new FileInputStream(f);
              OutputStream o = a.getContentResolver().openOutputStream(uri, "wt")) {
            if (o == null) throw new IOException("不能写入所选文件");
            Records.copy(s, o, Records.MAX_BYTES);
          } finally {
            f.delete();
          }
          return name(uri);
        },
        n -> {
          if (a.parentGame == null && a.session.id.equals(documentId)) {
            a.session.uri = uri.toString();
            a.session.name = n;
            a.session.dirty = a.session.revision != revision;
            a.persistSoon();
          }
          a.notice("棋谱已保存");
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

  void image(Uri uri, android.view.DragAndDropPermissions grant) {
    a.job(
        "正在本机识别棋盘",
        () -> {
          try {
            if (detector == null) detector = new Detector(a);
            Bitmap bitmap = bitmap(uri);
            try {
              return detector.read(bitmap);
            } finally {
              bitmap.recycle();
            }
          } finally {
            if (grant != null) grant.release();
          }
        },
        result -> a.enterEditor(result.board, a.game.pos().red, true, result.review));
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
    create(BOARD_PNG, title() + ".png", "image/png");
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
              .authority("org.tchess.mobile.images")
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

    Entry(String name, Uri uri, boolean dir) {
      this.name = name;
      this.uri = uri;
      this.dir = dir;
    }
  }

  private List<Entry> children(Uri tree, String id) {
    String parent = id == null ? DocumentsContract.getTreeDocumentId(tree) : id;
    Uri child = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
    List<Entry> out = new ArrayList<>();
    String[] cols = {
      DocumentsContract.Document.COLUMN_DOCUMENT_ID,
      DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      DocumentsContract.Document.COLUMN_MIME_TYPE
    };
    try (Cursor c = a.getContentResolver().query(child, cols, null, null, null)) {
      if (c != null)
        while (c.moveToNext())
          out.add(
              new Entry(
                  c.getString(1),
                  DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                  DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))));
    }
    out.sort((x, y) -> x.dir == y.dir ? x.name.compareToIgnoreCase(y.name) : x.dir ? -1 : 1);
    return out;
  }

  void library() {
    a.ui.choose(
        "棋谱目录",
        new String[] {"自动保存的棋谱", "浏览已选目录", "选择手机上的棋谱目录"},
        i -> {
          if (i == 0) {
            File[] list = a.session.library.listFiles(File::isFile);
            if (list == null || list.length == 0) {
              a.notice("尚无自动保存的棋谱，可在棋谱设置里启用");
              return;
            }
            Arrays.sort(list, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
            List<Entry> rows = new ArrayList<>();
            for (File f : list) rows.add(new Entry(f.getName(), Uri.fromFile(f), false));
            showEntries("自动保存", rows, null, null);
          } else if (i == 2 || a.prefs.text("directory", "").isEmpty()) pick(TREE);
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
    if (entries.isEmpty()) {
      a.notice("这个目录没有棋谱");
      return;
    }
    String[] labels =
        entries.stream().map(e -> e.dir ? "▸  " + e.name : e.name).toArray(String[]::new);
    AlertDialog d =
        new AlertDialog.Builder(a)
            .setTitle(label)
            .setItems(
                labels,
                (x, i) -> {
                  Entry e = entries.get(i);
                  if (e.dir) directory(tree, DocumentsContract.getDocumentId(e.uri));
                  else open(e.uri);
                })
            .setNegativeButton("返回", null)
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
