package org.tchess.mobile;

import android.content.*;
import android.net.Uri;
import android.os.*;
import android.test.InstrumentationTestCase;
import android.view.*;
import android.widget.TextView;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;

/** The activity is started through its launch / share entry points on a disposable emulator. */
public class MobileWorkflowTests extends InstrumentationTestCase {
  private MainActivity a;

  private <T> T ui(Callable<T> fn) throws Exception {
    FutureTask<T> t = new FutureTask<>(fn);
    getInstrumentation().runOnMainSync(t);
    return t.get();
  }

  private MainActivity launch(Intent intent) {
    intent.setClass(getInstrumentation().getTargetContext(), MainActivity.class);
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    MainActivity activity = (MainActivity) getInstrumentation().startActivitySync(intent);
    getInstrumentation().waitForIdleSync();
    return activity;
  }

  private void waitFor(Callable<Boolean> c) throws Exception {
    long end = SystemClock.elapsedRealtime() + 15000;
    while (SystemClock.elapsedRealtime() < end) {
      if (ui(c)) return;
      Thread.sleep(60);
    }
    fail("等待界面状态超时");
  }

  private View text(View v, String s) {
    if (!v.isShown()) return null;
    if (s.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription()))
      return v;
    if (v instanceof TextView && s.contentEquals(((TextView) v).getText())) return v;
    if (v instanceof ViewGroup) {
      ViewGroup vs = (ViewGroup) v;
      for (int i = 0; i < vs.getChildCount(); i++) {
        View found = text(vs.getChildAt(i), s);
        if (found != null) return found;
      }
    }
    return null;
  }

  private void click(String s) throws Exception {
    assertTrue(
        s,
        ui(
            () -> {
              View v = text(a.getWindow().getDecorView(), s);
              return v != null && v.performClick();
            }));
  }

  private void tapSquare(int x, int y) throws Exception {
    float[] xy =
        ui(
            () -> {
              int[] origin = new int[2];
              a.board.getLocationOnScreen(origin);
              int w = a.board.getWidth(), h = a.board.getHeight();
              float step = Math.min(w / 9.10f, h / 10.26f);
              return new float[] {
                origin[0] + w / 2f + (x - 4) * step, origin[1] + h / 2f + (y - 4.5f) * step
              };
            });
    long t = SystemClock.uptimeMillis();
    for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
      MotionEvent e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, xy[0], xy[1], 0);
      e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      getInstrumentation().sendPointerSync(e);
      e.recycle();
    }
    getInstrumentation().waitForIdleSync();
  }

  protected void tearDown() throws Exception {
    if (a != null && !a.isFinishing())
      ui(
          () -> {
            a.finish();
            return true;
          });
    super.tearDown();
  }

  private void initial() throws Exception {
    a = launch(new Intent(Intent.ACTION_MAIN));
    ui(
        () -> {
          a.halt();
          a.parentGame = null;
          a.game = new Game(Position.START);
          a.session.reset("", "");
          a.editing = false;
          a.prefs.set("engineId", "builtin");
          a.prefs.set("cloud", false);
          a.prefs.set("flip", false);
          a.makeLayout();
          a.pickMode(MainActivity.Mode.HUMAN_RED);
          return true;
        });
  }

  public void testTouchPlayStudyPlaybackAndRecovery() throws Exception {
    initial();
    tapSquare(7, 7);
    tapSquare(4, 7);
    waitFor(() -> a.game.ply() == 2);
    assertTrue(ui(() -> a.game.history().startsWith("h2e2 ")));
    String original = ui(() -> a.game.pos().fen());
    ui(
        () -> {
          a.study();
          return true;
        });
    assertNotNull(ui(() -> a.parentGame));
    assertEquals(original, ui(() -> a.game.pos().fen()));
    ui(
        () -> {
          a.exitStudy();
          return true;
        });
    click("更多");
    click("悔棋");
    assertEquals(0, (int) ui(() -> a.game.ply()));
    click("播放");
    waitFor(() -> a.game.ply() == 2 && !a.playing);
    click("导航面板");
    click("打分");
    waitFor(() -> !a.scoring && a.game.manual.getHead().getScore() != null);
    assertEquals(original, ui(() -> a.game.pos().fen()));
    MainActivity old = a;
    ui(
        () -> {
          old.finish();
          return true;
        });
    getInstrumentation().waitForIdleSync();
    a = launch(new Intent(Intent.ACTION_MAIN));
    assertEquals(original, ui(() -> a.game.pos().fen()));
    assertEquals(2, (int) ui(() -> a.game.ply()));
  }

  public void testToolbarSidesAndEditorUndo() throws Exception {
    initial();
    click("黑方");
    assertEquals(MainActivity.Mode.BOTH_HUMAN, ui(() -> a.mode));
    click("红方");
    assertEquals(MainActivity.Mode.HUMAN_BLACK, ui(() -> a.mode));
    click("黑方");
    assertEquals(MainActivity.Mode.BOTH_ENGINE, ui(() -> a.mode));
    click("红方");
    assertEquals(MainActivity.Mode.HUMAN_RED, ui(() -> a.mode));
    click("精简");
    assertTrue(ui(() -> a.prefs.flag("compactPanel", false)));
    click("标准");
    assertFalse(ui(() -> a.prefs.flag("compactPanel", true)));
    click("摆子");
    String before = ui(() -> a.board.position.fen());
    click("清空");
    click("摆放红帅");
    tapSquare(4, 9);
    assertEquals(Character.valueOf('K'), ui(() -> a.board.position.cells[9][4]));
    click("撤销");
    assertEquals(Character.valueOf(' '), ui(() -> a.board.position.cells[9][4]));
    click("撤销");
    assertEquals(before, ui(() -> a.board.position.fen()));
    click("黑先走");
    assertFalse(ui(() -> a.board.position.red));
    click("取消");
    assertFalse(ui(() -> a.editing));
  }

  public void testGalleryEntryAndCancel() throws Exception {
    initial();
    String original = ui(() -> a.game.pos().fen());
    android.app.UiAutomation automation = getInstrumentation().getUiAutomation();
    click("识图");
    String foreground = "";
    for (int i = 0; i < 80; i++) {
      android.view.accessibility.AccessibilityNodeInfo root = automation.getRootInActiveWindow();
      if (root != null && root.getPackageName() != null) {
        foreground = root.getPackageName().toString();
        if (!foreground.equals(a.getPackageName())) break;
      }
      Thread.sleep(100);
    }
    assertFalse("照片选择器未打开", foreground.isEmpty() || foreground.equals(a.getPackageName()));
    assertFalse(foreground, foreground.endsWith(".documentsui"));
    assertTrue(
        automation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK));
    waitFor(() -> a.hasWindowFocus());
    assertEquals(original, ui(() -> a.game.pos().fen()));
  }

  public void testSharedScreenshotBecomesEditableGame() throws Exception {
    Context ctx = getInstrumentation().getTargetContext();
    File folder = new File(ctx.getCacheDir(), "shared");
    folder.mkdirs();
    File png = new File(folder, UUID.randomUUID() + ".png");
    try (InputStream in =
            getInstrumentation().getContext().getAssets().open("tchess-v2-start.png");
        OutputStream out = new FileOutputStream(png)) {
      Records.copy(in, out, 4000000);
    }
    Uri uri =
        new Uri.Builder()
            .scheme("content")
            .authority("org.tchess.mobile.images")
            .appendPath(png.getName())
            .build();
    a =
        launch(
            new Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    waitFor(() -> a.editing);
    assertEquals(Position.START.split(" ")[0], ui(() -> a.board.position.fen().split(" ")[0]));
    ui(
        () -> {
          a.session.dirty = false;
          a.prefs.set("flip", false);
          a.board.flipped = false;
          return true;
        });
    click("移动");
    tapSquare(0, 6);
    tapSquare(0, 5);
    click("红先走");
    click("完成");
    waitFor(() -> !a.editing);
    assertEquals(Character.valueOf('P'), ui(() -> a.game.pos().cells[5][0]));
    assertEquals(Character.valueOf(' '), ui(() -> a.game.pos().cells[6][0]));
    ui(
        () -> {
          a.pickMode(MainActivity.Mode.HUMAN_RED);
          return true;
        });
    tapSquare(7, 7);
    tapSquare(4, 7);
    waitFor(() -> a.game.ply() == 2);
    String exported = ui(() -> a.game.pos().fen().split(" ")[0]);
    ui(
        () -> {
          a.flip();
          a.files.copyImage();
          a.files.pasteImage();
          return true;
        });
    waitFor(() -> a.editing);
    assertEquals(exported, ui(() -> a.board.position.fen().split(" ")[0]));
    png.delete();
  }
}
