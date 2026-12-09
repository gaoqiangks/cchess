package org.tchess.mobile;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.test.InstrumentationTestCase;

public class DocumentPickerTest extends InstrumentationTestCase {
  private Intent launched;

  public void testDocumentAndAlbumRequestsUseSeparatePickers() {
    Instrumentation instrumentation = getInstrumentation();
    Intent launch = new Intent(instrumentation.getTargetContext(), MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    MainActivity activity = (MainActivity) instrumentation.startActivitySync(launch);
    Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
      @Override
      public Instrumentation.ActivityResult onStartActivity(Intent intent) {
        launched = new Intent(intent);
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
      instrumentation.runOnMainSync(() -> activity.files.pick(DocumentActions.IMAGE));
      if (launched != null) assertAlbumIntent(launched);
      else assertNull("Available system photo picker should have been used",
          new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").resolveActivity(activity.getPackageManager()));
    } finally {
      instrumentation.removeMonitor(monitor);
      activity.prefs.set("saveTree", previousTree);
      instrumentation.runOnMainSync(activity::finish);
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
