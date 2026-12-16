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
  private static final String SELECTED = "/data/local/tmp/tchess-selected/";

  private InputStream shell(UiAutomation automation, String command) {
    return new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command));
  }

  public void testSequentialImports() throws Exception {
    timeImports(FOLDER, 0);
  }

  public void testSelectedImports() throws Exception {
    timeImports(SELECTED, 0);
  }

  public void testOneThreadImports() throws Exception { timeImports(SELECTED, 1); }
  public void testTwoThreadImports() throws Exception { timeImports(SELECTED, 2); }
  public void testThreeThreadImports() throws Exception { timeImports(SELECTED, 3); }
  public void testFourThreadImports() throws Exception { timeImports(SELECTED, 4); }
  public void testDetailedImports() throws Exception { timeImports(SELECTED, 0, true); }

  private void timeImports(String folder, int threads) throws Exception {
    timeImports(folder, threads, false);
  }

  private void timeImports(String folder, int threads, boolean detailed) throws Exception {
    UiAutomation automation = getInstrumentation().getUiAutomation();
    List<String> images = new ArrayList<>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(shell(automation, "ls -1 " + folder)))) {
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
        try (InputStream in = shell(automation, "cat " + folder + image);
            OutputStream out = new BufferedOutputStream(new FileOutputStream(copy))) {
          byte[] buffer = new byte[65536];
          int length;
          while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
        }
        Detector.Recognition read = null;
        long start = SystemClock.elapsedRealtimeNanos();
        if (detector == null)
          detector = threads == 0 ? new Detector(activity) : new Detector(activity, threads);
        long ready = SystemClock.elapsedRealtimeNanos();
        Bitmap bitmap = activity.files.bitmap(Uri.fromFile(copy));
        long decoded = SystemClock.elapsedRealtimeNanos();
        String outcome;
        boolean limited = false;
        try {
          read = detailed ? detector.readInDepth(bitmap) : detector.readForEditor(bitmap, start / 1_000_000);
          outcome = read.playable() ? "playable" : "draft";
        } catch (Detector.NoQuickResult expired) {
          outcome = "missing: " + expired.getMessage();
          limited = true;
        } catch (IllegalArgumentException missing) {
          outcome = "missing: " + missing.getMessage();
        } finally {
          bitmap.recycle();
        }
        long finish = SystemClock.elapsedRealtimeNanos();
        JSONObject row = new JSONObject().put("image", image).put("cold", index < 0)
            .put("threads", threads == 0
                ? Detector.inferenceThreads(Runtime.getRuntime().availableProcessors()) : threads)
            .put("initNs", ready - start).put("decodeNs", decoded - ready)
            .put("readNs", finish - decoded).put("totalNs", finish - start).put("status", outcome);
        // Keep accuracy checks and report serialization outside the measured interval.
        if (limited) row.put("limited", true);
        if (read != null) {
          GalleryCorpusTest.record(row, read, false);
          row.put("review", read.review.toString()).put("flipped", read.imageFlipped)
              .put("partial", read.partial);
          if (read.limited) row.put("limited", true);
          if (read.alternative != null) {
            GalleryCorpusTest.record(row, read.alternative, true);
            row.put("alternativeFlipped", read.alternative.imageFlipped)
                .put("alternativeReview", read.alternative.review.toString())
                .put("sideBySide", read.sideBySide);
          }
        }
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
