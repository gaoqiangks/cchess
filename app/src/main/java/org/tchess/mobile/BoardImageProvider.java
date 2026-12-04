package org.tchess.mobile;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public final class BoardImageProvider extends ContentProvider {
  static String authority(Context context) {
    return context.getPackageName() + ".images";
  }

  public boolean onCreate() {
    return true;
  }

  private File file(Uri uri) {
    String name = uri.getLastPathSegment();
    if (uri.getPathSegments().size() == 2
        && "enginepacks".equals(uri.getPathSegments().get(0))
        && name != null
        && name.matches("[a-f0-9-]{36}\\.apk"))
      return new File(new File(getContext().getCacheDir(), "enginepacks"), name);
    if (name == null || !name.matches("[a-f0-9-]{36}\\.png"))
      throw new IllegalArgumentException("未知图片");
    return new File(new File(getContext().getCacheDir(), "shared"), name);
  }

  public String getType(Uri uri) {
    return file(uri).getName().endsWith(".apk")
        ? "application/vnd.android.package-archive"
        : "image/png";
  }

  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    if (!"r".equals(mode)) throw new FileNotFoundException("只读图片");
    return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
  }

  public Cursor query(Uri u, String[] projection, String s, String[] args, String order) {
    File f = file(u);
    String[] cols =
        projection == null
            ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
            : projection;
    MatrixCursor c = new MatrixCursor(cols);
    MatrixCursor.RowBuilder r = c.newRow();
    for (String col : cols)
      r.add(
          col.equals(OpenableColumns.DISPLAY_NAME)
              ? (f.getName().endsWith(".apk") ? "TCHESS本地引擎库.apk" : "棋局.png")
              : col.equals(OpenableColumns.SIZE) ? f.length() : null);
    return c;
  }

  public Uri insert(Uri u, ContentValues v) {
    throw new UnsupportedOperationException();
  }

  public int delete(Uri u, String s, String[] a) {
    throw new UnsupportedOperationException();
  }

  public int update(Uri u, ContentValues v, String s, String[] a) {
    throw new UnsupportedOperationException();
  }
}
