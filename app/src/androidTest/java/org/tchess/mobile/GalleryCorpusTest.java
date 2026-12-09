package org.tchess.mobile;

import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.test.InstrumentationTestCase;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/**
 * Runs numbered, local image fixtures through the same decoder and detector used by the gallery.
 */
public class GalleryCorpusTest extends InstrumentationTestCase {
  private static final String FIXTURES = "/data/local/tmp/tchess-corpus-2026";
  private final Object reportLock = new Object();

  private InputStream readShell(UiAutomation automation, String command) {
    return new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command));
  }

  public void testCorpus() throws Exception {
    runCorpus(FIXTURES);
  }

  public void testValidationCorpus() throws Exception {
    runCorpus("/data/local/tmp/tchess-validation");
  }

  public void testSelectedCorpus() throws Exception {
    runCorpus("/data/local/tmp/tchess-selected");
  }

  public void testPhotoRegressionCorpus() throws Exception {
    runCorpus("/data/local/tmp/tchess-photo-regression");
  }

  private void runCorpus(String folder) throws Exception {
    UiAutomation automation = getInstrumentation().getUiAutomation();
    List<String> images = new ArrayList<>();
    try (BufferedReader in =
        new BufferedReader(
            new InputStreamReader(readShell(automation, "ls -1 " + folder), "UTF-8"))) {
      String name;
      while ((name = in.readLine()) != null) {
        if (name.matches("[0-9]+\\.(?i:jpg|jpeg|png|webp|heic|bmp)")) images.add(name);
      }
    }
    if (images.isEmpty()) return;
    Collections.sort(images);
    Context ctx = getInstrumentation().getTargetContext();
    MainActivity a =
        (MainActivity)
            getInstrumentation()
                .startActivitySync(
                    new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    int workers = Math.min(4, Runtime.getRuntime().availableProcessors());
    Bundle config = new Bundle();
    config.putString("pool", workers + " workers x 2 inference threads");
    getInstrumentation().sendStatus(3, config);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    AtomicInteger next = new AtomicInteger();
    try {
      List<Future<?>> jobs = new ArrayList<>();
      for (int w = 0; w < workers; w++)
        jobs.add(
            pool.submit(
                () -> {
                  File copy = File.createTempFile("corpus-", ".image", ctx.getCacheDir());
                  try (Detector detector = new Detector(ctx, 2)) {
                    int i;
                    while ((i = next.getAndIncrement()) < images.size()) {
                      String name = images.get(i);
                      JSONObject r =
                          new JSONObject()
                              .put("id", Integer.parseInt(name.substring(0, name.indexOf('.'))));
                      Bitmap bitmap = null;
                      try {
                        try (InputStream in = readShell(automation, "cat " + folder + "/" + name);
                            OutputStream out =
                                new BufferedOutputStream(new FileOutputStream(copy))) {
                          byte[] buf = new byte[65536];
                          int n;
                          while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                        }
                        bitmap = a.files.bitmap(Uri.fromFile(copy));
                        Detector.Recognition read = detector.readForEditor(bitmap);
                        record(r, read, false);
                        r.put("review", read.review.toString());
                        r.put("flipped", read.imageFlipped);
                        r.put("partial", read.partial);
                        if (read.alternative != null) {
                          record(r, read.alternative, true);
                          r.put("alternativeFlipped", read.alternative.imageFlipped);
                          r.put("alternativeReview", read.alternative.review.toString());
                          r.put("sideBySide", read.sideBySide);
                        }
                      } catch (Exception e) {
                        r.put("error", e.getMessage() == null ? e.toString() : e.getMessage());
                      } finally {
                        if (bitmap != null) bitmap.recycle();
                      }
                      Bundle event = new Bundle();
                      event.putString("corpusRow", r.toString());
                      synchronized (reportLock) {
                        getInstrumentation().sendStatus(2, event);
                      }
                    }
                  } finally {
                    copy.delete();
                  }
                  return null;
                }));
      for (Future<?> job : jobs) job.get();
    } finally {
      pool.shutdownNow();
      getInstrumentation().runOnMainSync(a::finish);
    }
  }

  private static void record(JSONObject row, Detector.Recognition board, boolean second)
      throws Exception {
    if (board.bookCorrection != null) {
      Detector.Recognition correction = board.bookCorrection;
      if (!correction.playable()) throw new AssertionError("勘误棋局须通过棋规检查");
      Position amended = new Position(correction.board, correction.redToMove(true));
      row.put(second ? "alternativeBookCorrection" : "bookCorrection", amended.fen().split(" ")[0]);
    }
    Position pos = new Position(board.board, board.redToMove(true));
    if (board.lastMoveRedToMove != null)
      row.put(second ? "alternativeLastMoveTurn" : "lastMoveTurn", board.lastMoveRedToMove ? "w" : "b");
    String reason = board.problem();
    if (board.playable() && pos.engineProblem() != null) throw new AssertionError("非法识图结果");
    row.put(
        reason == null ? (second ? "alternative" : "fen") : (second ? "alternativeDraft" : "draft"),
        pos.fen().split(" ")[0]);
    if (reason != null) row.put(second ? "alternativeProblem" : "problem", reason);
    else row.put(second ? "alternativeTurn" : "turn", pos.red ? "w" : "b");
  }
}
