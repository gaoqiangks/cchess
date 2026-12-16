package org.tchess.mobile;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.test.InstrumentationTestCase;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public class DocumentPickerTest extends InstrumentationTestCase {
  private Intent launched;

  public void testDocumentAndAlbumRequestsUseSeparatePickers() throws Exception {
    Instrumentation instrumentation = getInstrumentation();
    CountDownLatch album = new CountDownLatch(1);
    Intent launch = new Intent(instrumentation.getTargetContext(), MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    MainActivity activity = (MainActivity) instrumentation.startActivitySync(launch);
    Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
      @Override
      public Instrumentation.ActivityResult onStartActivity(Intent intent) {
        launched = new Intent(intent);
        if ("image/*".equals(intent.getType()) && !Intent.ACTION_OPEN_DOCUMENT.equals(intent.getAction()))
          album.countDown();
        return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
      }
    };
    String previousTree = activity.prefs.text("saveTree", "");
    instrumentation.addMonitor(monitor);
    try {
      activity.prefs.set("saveTree", "");
      for (int kind : new int[] {DocumentActions.OPEN, DocumentActions.BOOK, DocumentActions.WEIGHT,
          DocumentActions.BINARY}) {
        captureFilePicker(() -> activity.files.pick(kind));
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, launched.getAction());
        assertTrue(launched.hasCategory(Intent.CATEGORY_OPENABLE));
        assertEquals("*/*", launched.getType());
      }
      for (int kind : new int[] {DocumentActions.SKIN, DocumentActions.TREE,
          DocumentActions.SAVE_DIRECTORY, DocumentActions.CHANGE_DIRECTORY,
          DocumentActions.BROWSE_SAVE_DIRECTORY}) {
        captureFilePicker(() -> activity.files.pick(kind));
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, launched.getAction());
      }
      captureFilePicker(activity.files::saveImage);
      assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.getAction());
      assertTrue(launched.hasCategory(Intent.CATEGORY_OPENABLE));
      assertEquals("image/png", launched.getType());
      assertTrue(launched.getStringExtra(Intent.EXTRA_TITLE).endsWith(".png"));
      launched = null;
      instrumentation.runOnMainSync(activity.files::pickScreenshotFile);
      assertNotNull(launched);
      assertEquals(Intent.ACTION_OPEN_DOCUMENT, launched.getAction());
      assertTrue(launched.hasCategory(Intent.CATEGORY_OPENABLE));
      assertEquals("image/*", launched.getType());
      assertTrue(launched.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false));
      assertTrue((launched.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
      assertFalse(launched.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
      assertEquals(DocumentsContract.buildDocumentUri(
              "com.android.externalstorage.documents", "primary:Pictures/Screenshots"),
          launched.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI));
      launched = null;
      instrumentation.runOnMainSync(() -> activity.files.pick(DocumentActions.IMAGE));
      if (album.await(3, TimeUnit.SECONDS)) assertAlbumIntent(launched);
      else assertNull("Available system photo picker should have been used",
          new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").resolveActivity(activity.getPackageManager()));
    } finally {
      instrumentation.removeMonitor(monitor);
      activity.prefs.set("saveTree", previousTree);
      instrumentation.runOnMainSync(activity::finish);
    }
  }

  public void testGalleryWaitsForScreenshotPublicationAndCoalescesTaps() throws Exception {
    LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
    DocumentActions.AlbumLaunch album = new DocumentActions.AlbumLaunch(
        new Handler(Looper.getMainLooper()), () -> events.add("opened"));
    getInstrumentation().runOnMainSync(() -> {
      album.request();
      events.add("idle");
      album.onChange(false, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentResolver.NOTIFY_INSERT);
      album.request();
      album.request();
      events.add("publishing");
      album.onChange(false, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentResolver.NOTIFY_UPDATE);
      events.add("published");
    });
    assertEquals("opened", events.poll());
    assertEquals("idle", events.poll());
    assertEquals("publishing", events.poll());
    assertEquals("published", events.poll());
    assertEquals("opened", events.poll(2, TimeUnit.SECONDS));
    assertNull(events.poll(800, TimeUnit.MILLISECONDS));
  }

  public void testPausedGalleryRequestDoesNotOpenLater() throws Exception {
    CountDownLatch opened = new CountDownLatch(1);
    DocumentActions.AlbumLaunch album = new DocumentActions.AlbumLaunch(
        new Handler(Looper.getMainLooper()), opened::countDown);
    getInstrumentation().runOnMainSync(() -> {
      album.resume(getInstrumentation().getTargetContext().getContentResolver());
      album.request();
      album.onChange(false);
      album.pause();
    });
    assertFalse(opened.await(1200, TimeUnit.MILLISECONDS));
  }

  public void testScreenshotWaitStartsAtTapAfterWindowRestore() throws Exception {
    CountDownLatch opened = new CountDownLatch(1);
    DocumentActions.AlbumLaunch album = new DocumentActions.AlbumLaunch(
        new Handler(Looper.getMainLooper()), opened::countDown);
    getInstrumentation().runOnMainSync(() ->
        album.resume(getInstrumentation().getTargetContext().getContentResolver()));
    try {
      Thread.sleep(550);
      getInstrumentation().runOnMainSync(album::request);
      assertFalse(opened.await(150, TimeUnit.MILLISECONDS));
      assertTrue(opened.await(1500, TimeUnit.MILLISECONDS));
    } finally {
      getInstrumentation().runOnMainSync(album::pause);
    }
  }

  static void assertAlbumIntent(Intent intent) {
    String action = intent.getAction();
    assertTrue("Expected a photo picker or gallery: " + action,
        MediaStore.ACTION_PICK_IMAGES.equals(action)
            || "androidx.activity.result.contract.action.PICK_IMAGES".equals(action)
            || Intent.ACTION_PICK.equals(action));
    assertEquals("image/*", intent.getType());
    assertFalse(intent.hasExtra(DocumentsContract.EXTRA_INITIAL_URI));
    if (MediaStore.ACTION_PICK_IMAGES.equals(action)) {
      assertEquals(MediaStore.PICK_IMAGES_TAB_IMAGES,
          intent.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_LAUNCH_TAB, -1));
    } else if ("androidx.activity.result.contract.action.PICK_IMAGES".equals(action)) {
      assertEquals(MediaStore.PICK_IMAGES_TAB_IMAGES,
          intent.getIntExtra("androidx.activity.result.contract.extra.PICK_IMAGES_LAUNCH_TAB", -1));
    }
  }

  private void captureFilePicker(Runnable request) {
    launched = null;
    getInstrumentation().runOnMainSync(request);
    assertNotNull("Expected a system file picker", launched);
    Uri root = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:");
    assertEquals(root, launched.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI));
    assertFalse(launched.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false));
  }
}
