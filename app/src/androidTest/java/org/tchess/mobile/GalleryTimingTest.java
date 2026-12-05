package org.tchess.mobile;

import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

/** Times sequential gallery imports; numbered fixtures are supplied over adb by the benchmark. */
public class GalleryTimingTest extends InstrumentationTestCase {
  private static final String FOLDER = "/data/local/tmp/tchess-timing/";

  private InputStream shell(UiAutomation automation, String command) {
    return new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command));
  }

  public void testSequentialImports() throws Exception {
    UiAutomation automation = getInstrumentation().getUiAutomation();
    List<String> images = new ArrayList<>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(shell(automation, "ls -1 " + FOLDER)))) {
      String name;
      while ((name = reader.readLine()) != null) {
        if (name.matches("[0-9]+\\.(?i:jpg|jpeg|png|webp)")) images.add(name);
      }
    }
    if (images.isEmpty()) return;
    Collections.sort(images);
    Context context = getInstrumentation().getTargetContext();
    MainActivity activity = (MainActivity) getInstrumentation().startActivitySync(
        new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    File copy = File.createTempFile("gallery-timing-", ".image", context.getCacheDir());
    Detector detector = null;
    try {
      // Measure the first fixture once with a fresh recognizer, then every fixture with it warm.
      for (int index = -1; index < images.size(); index++) {
        String image = images.get(Math.max(index, 0));
        try (InputStream in = shell(automation, "cat " + FOLDER + image);
            OutputStream out = new BufferedOutputStream(new FileOutputStream(copy))) {
          byte[] buffer = new byte[65536];
          int length;
          while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
        }
        long start = SystemClock.elapsedRealtimeNanos();
        if (detector == null) detector = new Detector(activity);
        long ready = SystemClock.elapsedRealtimeNanos();
        Bitmap bitmap = activity.files.bitmap(Uri.fromFile(copy));
        long decoded = SystemClock.elapsedRealtimeNanos();
        String outcome;
        try {
          Detector.Recognition read = detector.readForEditor(bitmap);
          outcome = read.playable() ? "playable" : "draft";
        } catch (IllegalArgumentException missing) {
          outcome = "missing: " + missing.getMessage();
        } finally {
          bitmap.recycle();
        }
        long finish = SystemClock.elapsedRealtimeNanos();
        JSONObject row = new JSONObject().put("image", image).put("cold", index < 0)
            .put("initNs", ready - start).put("decodeNs", decoded - ready)
            .put("readNs", finish - decoded).put("totalNs", finish - start).put("status", outcome);
        Bundle event = new Bundle();
        event.putString("timingRow", row.toString());
        getInstrumentation().sendStatus(2, event);
      }
    } finally {
      if (detector != null) detector.close();
      copy.delete();
      getInstrumentation().runOnMainSync(activity::finish);
    }
  }
}
