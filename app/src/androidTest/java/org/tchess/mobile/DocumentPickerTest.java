package org.tchess.mobile;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.test.InstrumentationTestCase;

public class DocumentPickerTest extends InstrumentationTestCase {
  private Intent launched;

  public void testFileRequestsStartInBrowsableStorage() {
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
          DocumentActions.BINARY, DocumentActions.IMAGE}) {
        capture(() -> activity.files.pick(kind));
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, launched.getAction());
        assertTrue(launched.hasCategory(Intent.CATEGORY_OPENABLE));
        assertEquals(kind == DocumentActions.IMAGE ? "image/*" : "*/*", launched.getType());
      }
      for (int kind : new int[] {DocumentActions.SKIN, DocumentActions.TREE,
          DocumentActions.SAVE_DIRECTORY, DocumentActions.CHANGE_DIRECTORY,
          DocumentActions.BROWSE_SAVE_DIRECTORY}) {
        capture(() -> activity.files.pick(kind));
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, launched.getAction());
      }
      capture(activity.files::saveImage);
      assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.getAction());
      assertTrue(launched.hasCategory(Intent.CATEGORY_OPENABLE));
      assertEquals("image/png", launched.getType());
      assertTrue(launched.getStringExtra(Intent.EXTRA_TITLE).endsWith(".png"));
    } finally {
      instrumentation.removeMonitor(monitor);
      activity.prefs.set("saveTree", previousTree);
      instrumentation.runOnMainSync(activity::finish);
    }
  }

  private void capture(Runnable request) {
    launched = null;
    getInstrumentation().runOnMainSync(request);
    assertNotNull("Expected a system file picker", launched);
    Uri root = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:");
    assertEquals(root, launched.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI));
    assertFalse(launched.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false));
  }
}
