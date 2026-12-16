package org.cchess.mobile;

import android.content.*;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.net.Uri;
import android.os.*;
import android.test.InstrumentationTestCase;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import java.io.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Predicate;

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

  private void recreateActivity() throws Exception {
    android.app.Instrumentation.ActivityMonitor monitor =
        getInstrumentation().addMonitor(MainActivity.class.getName(), null, false);
    try {
      ui(
          () -> {
            a.recreate();
            return null;
          });
      MainActivity restored =
          (MainActivity) getInstrumentation().waitForMonitorWithTimeout(monitor, 6000);
      assertNotNull(restored);
      a = restored;
    } finally {
      getInstrumentation().removeMonitor(monitor);
    }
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
    return find(
        v,
        item ->
            s.contentEquals(
                    item.getContentDescription() == null ? "" : item.getContentDescription())
                || item instanceof TextView && s.contentEquals(((TextView) item).getText()));
  }

  private View find(View v, Predicate<View> matches) {
    if (!v.isShown()) return null;
    if (matches.test(v)) return v;
    if (v instanceof ViewGroup) {
      ViewGroup vs = (ViewGroup) v;
      for (int i = 0; i < vs.getChildCount(); i++) {
        View found = find(vs.getChildAt(i), matches);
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

  private void moreTool(String name) throws Exception {
    if (ui(() -> text(a.getWindow().getDecorView(), "更多") != null)) click("更多");
    click(name);
  }

  private void standardPanel() throws Exception {
    moreTool("标准");
    click("收起");
    getInstrumentation().waitForIdleSync();
  }

  private void tapSquare(int x, int y) throws Exception {
    tapSquare(x, y, 1);
  }

  private void tapSquare(int x, int y, int taps) throws Exception {
    float[] xy = screenPoint(x, y);
    for (int i = 0; i < taps; i++) {
      if (i > 0) SystemClock.sleep(45);
      long t = SystemClock.uptimeMillis();
      touch(t, MotionEvent.ACTION_DOWN, xy);
      touch(t, MotionEvent.ACTION_UP, xy);
    }
    getInstrumentation().waitForIdleSync();
  }

  private float[] screenPoint(int x, int y) throws Exception {
    return ui(
        () -> {
          int[] origin = new int[2];
          a.board.getLocationOnScreen(origin);
          int w = a.board.getWidth(), h = a.board.getHeight();
          float step = Math.min(w / 9.10f, h / 10.26f);
          return new float[] {
            origin[0] + w / 2f + (x - 4) * step, origin[1] + h / 2f + (y - 4.5f) * step
          };
        });
  }

  private void touch(long downTime, int action, float[] xy) {
    MotionEvent e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, xy[0], xy[1], 0);
    e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    getInstrumentation().sendPointerSync(e);
    e.recycle();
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
          a.stopEngineAndPlayback();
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

  private void assertScoreText(String label, int color) {
    View root = a.getWindow().getDecorView();
    TextView t = (TextView) text(root, label);
    assertNotNull(label, t);
    CharSequence text = t.getText();
    int start = text.toString().indexOf(label);
    assertTrue(text.toString(), start >= 0 && text instanceof Spanned);
    Spanned styled = (Spanned) text;
    ForegroundColorSpan[] spans = styled.getSpans(start, start + label.length(), ForegroundColorSpan.class);
    assertEquals(1, spans.length);
    assertEquals(color, spans[0].getForegroundColor());
    assertTrue(styled.getSpanStart(spans[0]) <= start);
    assertTrue(styled.getSpanEnd(spans[0]) >= start + label.length());
  }

  @SuppressWarnings("unchecked")
  public void testScoresFollowBoardBottomForEitherTurn() throws Exception {
    initial();
    ui(() -> {
      a.stopEngineAndPlayback();
      a.prefs.set("status", true);
      // Supply a deterministic UCI line while exercising the real status and analysis views.
      java.lang.reflect.Field field = MainActivity.class.getDeclaredField("lines");
      field.setAccessible(true);
      java.util.Map<Integer, Engine.Info> lines = (java.util.Map<Integer, Engine.Info>) field.get(a);
      java.lang.reflect.Field thinking = MainActivity.class.getDeclaredField("thinking");
      thinking.setAccessible(true);
      thinking.setBoolean(a, true);
      try {
        for (int turn = 0; turn < 2; turn++) {
          if (turn == 1) assertTrue(a.game.play("h2e2"));
          for (int cp : new int[] {100, -100, 0}) {
            lines.put(1, Engine.Info.parse("info depth 7 score cp " + cp));
            assertTrue(text(a.getWindow().getDecorView(), "分析面板").performClick());
            for (int side = 0; side < 2; side++) {
              boolean red = side == 0;
              int relative = (turn == 0) == red ? cp : -cp;
              String label = (red ? "红优" : "黑优") + relative;
              assertScoreText(label, Ui.scoreColor(red));
              assertTrue(text(a.getWindow().getDecorView(), "导航面板").performClick());
              assertScoreText(label, Ui.scoreColor(red));
              assertTrue(text(a.getWindow().getDecorView(), "分析面板").performClick());
              a.flip();
            }
          }
        }
      } finally {
        thinking.setBoolean(a, false);
        lines.clear();
      }
      return null;
    });
  }

  public void testAnalysisMetricsUseFixedColumns() throws Exception {
    initial();
    click("分析面板");
    View root = ui(() -> a.getWindow().getDecorView());
    AnalysisPanel panel = ui(() -> (AnalysisPanel) find(root, v -> v instanceof AnalysisPanel));
    assertNotNull(panel);
    String[][] cases = {
        {"depth 20 score cp 20 time 20000", "深度20", "时间20.00秒", "红优20"},
        {"depth 7 score cp 20 time 50100", "深度7", "时间50.10秒", "红优20"},
        {"depth 34 score cp 20000 time 50200", "深度34", "时间50.20秒", "红优20000"},
        {"depth 128 score cp -20000 time 5000", "深度128", "时间05.00秒", "红优-20000"},
        {"depth 999 score mate -12 time 1234560", "深度999", "时间1234.56秒", "红方被杀12步"}
    };
    for (boolean multi : new boolean[] {false, true}) {
      Rect[] first = null;
      for (String[] sample : cases) {
        ui(() -> {
          java.util.Map<Integer, Engine.Info> lines = new java.util.TreeMap<>();
          lines.put(1, Engine.Info.parse("info " + sample[0] + " nps 869860 pv b2e2"));
          if (multi) lines.put(2, Engine.Info.parse("info multipv 2 depth 12 score cp 10 pv h2e2"));
          panel.display(lines, !multi, "");
          return null;
        });
        getInstrumentation().waitForIdleSync();
        Rect[] columns = ui(() -> {
          String description = "分析线路 1，" + sample[1] + "，" + sample[2] + "，" + sample[3];
          View row = text(panel, description);
          assertNotNull(description, row);
          assertNull(find(row, v -> v instanceof TextView
              && ((TextView) v).getText().toString().matches(".*(NPS|分数).*")));
          Rect[] bounds = new Rect[3];
          for (int i = 0; i < 3; i++) {
            TextView cell = (TextView) text(row, sample[i + 1]);
            assertNotNull(sample[i + 1], cell);
            bounds[i] = screenBounds(cell);
            assertTrue(sample[i + 1], cell.getPaint().measureText(sample[i + 1]) <= cell.getWidth() + 1);
            if (i > 0) assertTrue(bounds[i - 1].right <= bounds[i].left);
          }
          return bounds;
        });
        if (first == null) first = columns;
        else for (int i = 0; i < 3; i++) {
          assertEquals(first[i].left, columns[i].left);
          assertEquals(first[i].width(), columns[i].width());
        }
      }
    }
  }

  public void testChartShowsSavedScoreFromBoardBottom() throws Exception {
    initial();
    ui(() -> {
      a.stopEngineAndPlayback();
      a.game.node().setScore(500);
      assertTrue(text(a.getWindow().getDecorView(), "优势图面板").performClick());
      for (boolean red : new boolean[] {true, false}) {
        ChartView chart = (ChartView) find(a.getWindow().getDecorView(), v -> v instanceof ChartView);
        assertNotNull(chart);
        assertTrue(chart.getContentDescription().toString().startsWith(red ? "红方" : "黑方"));
        chart.layout(0, 0, 320, 200);
        Bitmap image = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888);
        try {
          chart.draw(new Canvas(image));
          // The single saved point sits about 66 pixels above or below the zero axis.
          assertEquals(Ui.scoreColor(red), image.getPixel(32, red ? 34 : 166));
        } finally {
          image.recycle();
        }
        a.flip();
      }
      assertEquals(Integer.valueOf(500), a.game.node().getScore());
      return null;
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
    moreTool("悔棋");
    assertEquals(0, (int) ui(() -> a.game.ply()));
    moreTool("播放");
    waitFor(() -> a.game.ply() == 2 && !a.playing);
    click("收起");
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

  public void testSelfCheckFeedbackByTapAndDrag() throws Exception {
    initial();
    String fen = "3k5/9/9/9/4r4/9/4R4/9/9/4K4 w - - 0 1";
    ui(() -> {
      a.pickMode(MainActivity.Mode.BOTH_HUMAN);
      a.replace(new Game(fen), "", "");
      return null;
    });
    float[] rook = screenPoint(4, 6), destination = screenPoint(2, 6);
    for (boolean drag : new boolean[] {false, true}) {
      if (!drag) tapSquare(4, 6);
      getInstrumentation().getUiAutomation().executeAndWaitForEvent(
          () -> {
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN, drag ? rook : destination);
            if (drag) touch(down, MotionEvent.ACTION_MOVE, destination);
            touch(down, MotionEvent.ACTION_UP, destination);
          },
          event -> event.getText().stream().anyMatch("不能送将"::contentEquals),
          5000).recycle();
      assertEquals(fen, ui(() -> a.game.pos().fen()));
      assertEquals(0, (int) ui(() -> a.game.ply()));
      assertTrue(ui(() -> a.game.node().getList().isEmpty()));
      assertEquals(Position.square("e3", 0), (int) ui(() -> a.board.selected));
    }
    tapSquare(4, 4);
    assertEquals(1, (int) ui(() -> a.game.ply()));
    assertEquals("e3e5", ui(() -> a.game.history()));
    assertFalse(ui(() -> a.game.pos().red));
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
    moreTool("精简");
    assertTrue(ui(() -> a.prefs.flag("compactPanel", false)));
    standardPanel();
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

  private void dragSquare(int x, int y, int destX, int destY) throws Exception {
    float[] from = screenPoint(x, y), to = screenPoint(destX, destY);
    long down = SystemClock.uptimeMillis();
    touch(down, MotionEvent.ACTION_DOWN, from);
    touch(down, MotionEvent.ACTION_MOVE, to);
    touch(down, MotionEvent.ACTION_UP, to);
    getInstrumentation().waitForIdleSync();
  }

  private void assertBoardImage(boolean blind) throws Exception {
    ui(() -> {
      assertEquals(blind, a.board.blind);
      BoardView reference = new BoardView(a, a.prefs, null);
      reference.flipped = a.board.flipped;
      reference.position = blind ? new Position(Position.empty(), true) : a.game.pos();
      if (!blind) reference.lastMove = a.board.lastMove;
      Bitmap actual = a.board.image(), expected = reference.image();
      try {
        assertTrue(blind ? "盲棋应只显示空棋盘" : "明棋应恢复当前局面", expected.sameAs(actual));
      } finally {
        actual.recycle();
        expected.recycle();
      }
      return null;
    });
  }

  private void openBlindGame() throws Exception {
    initial();
    click("黑方");
    click("菜单");
    assertTrue(dialogText("盲棋").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> a.hasWindowFocus() && a.blind);
    ui(() -> {
      View root = a.getWindow().getDecorView();
      assertNull(find(root, v -> v instanceof BoardView));
      for (String label : new String[] {"退出盲棋", "手动走棋", "语音走棋", "连续对话", "重播", "上一步", "下一步"})
        assertNotNull(label, text(root, label));
      for (String label : new String[] {"摆子", "存谱", "换先", "识图", "分析面板"})
        assertNull(label, text(root, label));
      return null;
    });
  }

  private void assertBlindHistory(String history) throws Exception {
    ui(() -> {
      assertEquals(history, a.game.history());
      String last = a.game.node().getCnMove();
      assertNotNull(find(a.getWindow().getDecorView(), v -> v instanceof TextView
          && last.contentEquals(((TextView) v).getText())));
      return null;
    });
  }

  public void testBlindPlayHidesBoardAndPreservesMoves() throws Exception {
    openBlindGame();
    click("手动走棋");
    waitFor(() -> a.board.isShown() && a.board.blind && a.board.getWidth() > 0);
    getInstrumentation().waitForIdleSync();
    assertBoardImage(true);
    tapSquare(7, 7);
    tapSquare(4, 7);
    assertBlindHistory("h2e2");
    assertBoardImage(true);

    click("翻转");
    assertTrue(ui(() -> a.board.flipped));
    // With black at the bottom, h7 is on the second file from the left.
    dragSquare(1, 7, 2, 6);
    assertEquals("斜走炮不得生效", "h2e2", ui(() -> a.game.history()));
    dragSquare(1, 7, 4, 7);
    assertBlindHistory("h2e2 h7e7");
    assertBoardImage(true);
    click("翻转");
    click("语音模式");
    assertNull(ui(() -> find(a.getWindow().getDecorView(), v -> v instanceof BoardView)));
    assertBlindHistory("h2e2 h7e7");
    click("退出盲棋");
    waitFor(() -> !a.blind && a.board.isShown());
    assertEquals("h2e2 h7e7", ui(() -> a.game.history()));
    assertBoardImage(false);
  }

  private void submitSpeech(String... words) throws Exception {
    // Deliver final hypotheses at the recognizer boundary without acquiring the microphone.
    ui(() -> {
      a.voice.submit(java.util.Arrays.asList(words));
      return null;
    });
    getInstrumentation().waitForIdleSync();
  }

  public void testBlindBoardRevealAndHide() throws Exception {
    openBlindGame();
    ui(() -> {
      View root = a.getWindow().getDecorView();
      View reveal = text(root, "显示棋盘");
      assertNotNull(reveal);
      assertTrue(reveal.getHeight() >= a.ui.d(48));
      if (root.getHeight() > root.getWidth()) {
        int[] at = new int[2];
        reveal.getLocationOnScreen(at);
        assertTrue(at[1] > root.getHeight() * .75);
        assertTrue(reveal.getWidth() > root.getWidth() * .8);
      }
      assertNotNull(text(root, "播报声音"));
      return null;
    });
    click("显示棋盘");
    waitFor(() -> a.board.isShown() && !a.board.blind && a.board.getWidth() > 0);
    getInstrumentation().waitForIdleSync();
    assertBoardImage(false);
    tapSquare(7, 7);
    tapSquare(4, 7);
    dragSquare(3, 9, 4, 8);
    assertEquals("语音页棋盘只供查看", 0, (int) ui(() -> a.game.ply()));
    submitSpeech("仕六进五");
    assertBlindHistory("d0e1");
    assertEquals("d0e1", ui(() -> a.board.lastMove));
    assertTrue(ui(() -> a.board.hints.isEmpty() && a.board.branches.isEmpty()));
    assertBoardImage(false);
    click("隐藏棋盘");
    assertNull(ui(() -> find(a.getWindow().getDecorView(), v -> v instanceof BoardView)));
    assertBlindHistory("d0e1");

    click("手动走棋");
    waitFor(() -> a.board.isShown() && a.board.blind);
    assertBoardImage(true);
    click("显示棋盘");
    waitFor(() -> a.board.isShown() && !a.board.blind && a.board.getWidth() > 0);
    getInstrumentation().waitForIdleSync();
    assertBoardImage(false);
    tapSquare(7, 2);
    tapSquare(4, 2);
    assertBlindHistory("d0e1 h7e7");
    assertEquals("h7e7", ui(() -> a.board.lastMove));
    assertBoardImage(false);
    click("隐藏棋盘");
    assertTrue(ui(() -> a.board.isShown()));
    assertBoardImage(true);
    click("显示棋盘");
    assertBoardImage(false);
    click("语音模式");
    assertNull(ui(() -> find(a.getWindow().getDecorView(), v -> v instanceof BoardView)));
    assertBlindHistory("d0e1 h7e7");
    click("退出盲棋");
    waitFor(() -> !a.blind && a.board.isShown());
    assertBoardImage(false);
  }

  public void testBlindSpeakerChoicesAndLegacyPreference() throws Exception {
    openBlindGame();
    SharedPreferences prefs = a.prefs.data;
    String choice = prefs.getString("blindSpeaker", null);
    boolean hadFlag = prefs.contains("blindSystemSpeech"), flag = prefs.getBoolean("blindSystemSpeech", true);
    try {
      ui(() -> {
        prefs.edit().remove("blindSpeaker").putBoolean("blindSystemSpeech", false).apply();
        assertEquals(BlindVoice.Speaker.RECORDING, a.voice.preferredSpeaker());
        prefs.edit().putBoolean("blindSystemSpeech", true).apply();
        assertEquals(BlindVoice.Speaker.SYSTEM, a.voice.preferredSpeaker());
        prefs.edit().putString("blindSpeaker", "HUAYAN").apply();
        assertEquals(BlindVoice.Speaker.WHOLE_MOVE, a.voice.preferredSpeaker());
        prefs.edit().remove("blindSpeaker").remove("blindSystemSpeech").apply();
        assertEquals(BlindVoice.Speaker.WHOLE_MOVE, a.voice.preferredSpeaker());
        return null;
      });
      click("播报声音");
      AccessibilityNodeInfo system = dialogText("系统中文语音");
      AccessibilityNodeInfo settings = dialogText("打开系统语音设置");
      assertTrue(system.isCheckable() && !system.isChecked());
      assertTrue(settings.isClickable() && !settings.isCheckable());
      Rect left = new Rect(), right = new Rect();
      system.getBoundsInScreen(left);
      settings.getBoundsInScreen(right);
      assertTrue("设置应位于系统声音的右侧", left.right <= right.left
          && left.top < right.bottom && left.bottom > right.top);
      assertTrue(dialogText("app内置语音").isChecked());
      assertTrue(dialogText("简单合成语音").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(() -> a.hasWindowFocus() && a.voice.preferredSpeaker() == BlindVoice.Speaker.RECORDING);
      click("播报声音");
      assertTrue(dialogText("简单合成语音").isChecked());
      assertTrue(dialogText("app内置语音").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(() -> a.hasWindowFocus() && a.voice.preferredSpeaker() == BlindVoice.Speaker.WHOLE_MOVE
          && !a.voice.speaking());
      assertEquals(BlindVoice.Speaker.WHOLE_MOVE, ui(() -> a.voice.activeSpeaker()));
      assertEquals("", ui(() -> a.voice.feedback));
      recreateActivity();
      waitFor(() -> a.hasWindowFocus() && a.blind);
      assertEquals(BlindVoice.Speaker.WHOLE_MOVE, ui(() -> a.voice.preferredSpeaker()));
    } finally {
      SharedPreferences.Editor restore = prefs.edit().putString("blindSpeaker", choice);
      if (hadFlag) restore.putBoolean("blindSystemSpeech", flag);
      else restore.remove("blindSystemSpeech");
      restore.commit();
    }
  }

  public void testBlindBlackAtBottomOnRevealAndManualInput() throws Exception {
    openBlindGame();
    submitSpeech("炮二平五");
    click("显示棋盘");
    waitFor(() -> a.board.isShown() && !a.board.blind);
    assertFalse(ui(() -> a.board.flipped));
    click("双方手动 ﹀");
    assertTrue(dialogText("我执黑，电脑执红").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> a.hasWindowFocus() && a.mode == MainActivity.Mode.HUMAN_BLACK);
    assertTrue("已展开的语音棋盘应立即转为黑方在下", ui(() -> a.board.flipped));
    assertBoardImage(false);
    click("隐藏棋盘");
    click("显示棋盘");
    assertTrue(ui(() -> a.board.flipped));
    click("手动走棋");
    waitFor(() -> a.board.isShown() && a.board.blind && a.board.getWidth() > 0);
    assertTrue(ui(() -> a.board.flipped));
    assertBoardImage(true);
    tapSquare(1, 7);
    assertEquals(Position.square("h7e7", 0), (int) ui(() -> a.board.selected));
    click("显示棋盘");
    waitFor(() -> a.board.isShown() && !a.board.blind && a.board.getWidth() > 0);
    assertTrue(ui(() -> a.board.flipped && a.board.selected < 0));
    assertBoardImage(false);
    tapSquare(1, 7);
    tapSquare(4, 7);
    assertTrue(ui(() -> a.game.history().startsWith("h2e2 h7e7")));
    click("人执黑 ﹀");
    assertTrue(dialogText("我执红，电脑执黑").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> a.hasWindowFocus() && a.mode == MainActivity.Mode.HUMAN_RED);
    assertFalse("切换为执红应立即恢复红方在下", ui(() -> a.board.flipped));
  }

  public void testBlindPerspectiveIsIndependentOfRegularBoard() throws Exception {
    initial();
    ui(() -> {
      a.game.play("h2e2");
      a.pickMode(MainActivity.Mode.HUMAN_BLACK);
      assertFalse(a.board.flipped);
      a.toggleBlind();
      return null;
    });
    click("手动走棋");
    assertTrue(ui(() -> a.board.flipped));
    click("翻转");
    assertFalse(ui(() -> a.board.flipped));
    recreateActivity();
    waitFor(() -> a.hasWindowFocus() && a.blindManual && a.board.isShown());
    assertFalse("重建界面后应保留手动翻转", ui(() -> a.board.flipped));
    click("语音模式");
    click("显示棋盘");
    assertFalse(ui(() -> a.board.flipped));
    ui(() -> {
      a.newGame();
      assertEquals(MainActivity.Mode.BOTH_HUMAN, a.mode);
      a.pickMode(MainActivity.Mode.HUMAN_BLACK);
      assertTrue(a.board.flipped);
      a.stopEngineAndPlayback();
      return null;
    });
    click("退出盲棋");
    assertFalse(ui(() -> a.board.flipped));
    click("翻转");
    ui(() -> {
      a.pickMode(MainActivity.Mode.HUMAN_RED);
      a.toggleBlind();
      return null;
    });
    click("手动走棋");
    assertFalse(ui(() -> a.board.flipped));
    click("翻转");
    assertTrue(ui(() -> a.board.flipped));
    click("翻转");
    assertFalse(ui(() -> a.board.flipped));
    click("退出盲棋");
    assertTrue(ui(() -> a.board.flipped && a.prefs.flag("flip", false)));
  }

  public void testContinuousDialogueNeverMovesForTheComputer() throws Exception {
    openBlindGame();
    ui(() -> {
      a.voice.pause();
      // Even a paused computer can accept a manual board tap. Never accept audio on its behalf.
      a.mode = MainActivity.Mode.HUMAN_BLACK;
      a.paused = true;
      a.voice.continuous = true;
      assertFalse(a.voiceTurn());
      a.voice.submit(Collections.singletonList("炮二平五"));
      assertEquals(0, a.game.ply());
      a.game.play("h2e2");
      assertTrue(a.voiceTurn());
      a.voice.announce(true);
      a.voice.submit(Collections.singletonList("黑棋马二进三"));
      assertEquals(1, a.game.ply());
      a.voice.pause();
      a.voice.continuous = true;
      for (String s : new String[] {"", "等一下", "黑马二进二", "红马二进三", "现在几点"}) {
        a.voice.submit(Collections.singletonList(s));
        assertTrue(a.voice.continuous);
        assertFalse(a.voice.speaking());
        assertTrue(a.voice.feedback.isEmpty());
        assertEquals(1, a.game.ply());
      }
      a.voice.submit(Collections.singletonList("黑棋马二进三"));
      assertEquals("h2e2 b9c7", a.game.history());
      assertFalse(a.voiceTurn());
      a.voice.submit(Collections.singletonList("马二进三"));
      assertEquals(2, a.game.ply());
      a.voice.focusLost();
      assertFalse(a.voice.continuous);
      a.stopEngineAndPlayback();
      return null;
    });
  }

  public void testBlindSpeechAcceptsOnlyUniqueLegalMovesAndNavigatesHistory() throws Exception {
    openBlindGame();
    submitSpeech("黑方马二进三");
    submitSpeech("炮二平八");
    submitSpeech("炮二平五", "炮八平五");
    assertEquals(Position.START, ui(() -> a.game.pos().fen()));
    submitSpeech("炮二平五", "砲２平5");
    assertBlindHistory("h2e2");
    submitSpeech("红方兵三进一");
    assertBlindHistory("h2e2");
    submitSpeech("黑方马８进７");
    assertBlindHistory("h2e2 h9g7");
    click("上一步");
    assertBlindHistory("h2e2");
    click("下一步");
    assertBlindHistory("h2e2 h9g7");
    assertNull(ui(() -> find(a.getWindow().getDecorView(), v -> v instanceof BoardView)));
    click("退出盲棋");
    waitFor(() -> !a.blind && a.board.isShown());
    assertEquals("h2e2 h9g7", ui(() -> a.game.history()));
    assertNotNull(ui(() -> text(a.getWindow().getDecorView(), "摆子")));
    assertBoardImage(false);
  }

  public void testBoardHoldIsQuietAndCanBecomeADrag() throws Exception {
    initial();
    click("黑方");
    waitFor(a::hasWindowFocus);
    tapSquare(0, 6);
    float[] from = screenPoint(0, 6), to = screenPoint(0, 5);
    int holdTime = ViewConfiguration.getLongPressTimeout() + 150;
    long down = SystemClock.uptimeMillis();
    touch(down, MotionEvent.ACTION_DOWN, to);
    SystemClock.sleep(holdTime);
    touch(down, MotionEvent.ACTION_UP, to);
    getInstrumentation().waitForIdleSync();
    assertTrue(ui(a::hasWindowFocus));
    assertEquals(0, (int) ui(() -> a.game.ply()));
    assertEquals(54, (int) ui(() -> a.board.selected));

    down = SystemClock.uptimeMillis();
    touch(down, MotionEvent.ACTION_DOWN, from);
    SystemClock.sleep(holdTime);
    touch(down, MotionEvent.ACTION_MOVE, to);
    touch(down, MotionEvent.ACTION_UP, to);
    waitFor(() -> a.game.ply() == 1);
    assertEquals('P', (char) ui(() -> a.game.pos().at(45)));

    float[] photo = ui(() -> {
      View button = text(a.getWindow().getDecorView(), "识图");
      int[] corner = new int[2];
      button.getLocationOnScreen(corner);
      return new float[] {corner[0] + button.getWidth() / 2f, corner[1] + button.getHeight() / 2f};
    });
    down = SystemClock.uptimeMillis();
    touch(down, MotionEvent.ACTION_DOWN, photo);
    SystemClock.sleep(holdTime);
    touch(down, MotionEvent.ACTION_UP, photo);
    getInstrumentation().waitForIdleSync();
    assertTrue(ui(a::hasWindowFocus));
    click("菜单");
    assertTrue(dialogText("图片工具").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    assertNotNull(dialogText("从本机文件识图"));
    assertNotNull(dialogText("导出棋盘 PNG"));
  }

  public void testGalleryEntryAndCancel() throws Exception {
    initial();
    String original = ui(() -> a.game.pos().fen());
    android.app.UiAutomation automation = getInstrumentation().getUiAutomation();
    List<Intent> attempts = new java.util.ArrayList<>();
    android.app.Instrumentation.ActivityMonitor monitor = new android.app.Instrumentation.ActivityMonitor() {
      @Override public android.app.Instrumentation.ActivityResult onStartActivity(Intent intent) {
        attempts.add(new Intent(intent));
        return null; // Let the system handle the intent so we can cancel its actual UI.
      }
    };
    getInstrumentation().addMonitor(monitor);
    try {
      click("识图");
      waitFor(() -> !attempts.isEmpty());
    } finally {
      getInstrumentation().removeMonitor(monitor);
    }
    for (Intent request : attempts) DocumentPickerTest.assertAlbumIntent(request);
    Intent last = attempts.isEmpty() ? null : attempts.get(attempts.size() - 1);
    ComponentName picker = last == null ? null : last.resolveActivity(a.getPackageManager());
    String foreground = "";
    for (int i = 0; i < 80; i++) {
      android.view.accessibility.AccessibilityNodeInfo root = automation.getRootInActiveWindow();
      if (root != null && root.getPackageName() != null) {
        foreground = root.getPackageName().toString();
        if (picker != null ? foreground.equals(picker.getPackageName())
            : !foreground.equals(a.getPackageName())) break;
      }
      Thread.sleep(100);
    }
    if (picker != null) {
      assertEquals("相册未打开", picker.getPackageName(), foreground);
    } else if (foreground.equals(a.getPackageName())) {
      // A device without an image picker stays in the app and offers the gallery share workflow.
      assertTrue(dialogText("无法打开系统相册").isVisibleToUser());
    } else {
      assertNotNull("No gallery request issued", last);
      assertFalse("无法获取相册窗口", foreground.isEmpty());
    }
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
            .authority(BoardImageProvider.authority(ctx))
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
          a.session.dirty = true;
          a.prefs.set("flip", false);
          a.board.flipped = false;
          return true;
        });
    tapSquare(0, 6);
    tapSquare(0, 5);
    click("红先走");
    click("完成");
    waitFor(() -> !a.editing);
    assertManualPosition();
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

  public void testIllegalRecognitionRequiresExplicitManualEditing() throws Exception {
    initial();
    Game original = ui(() -> {
      a.pickMode(MainActivity.Mode.BOTH_HUMAN);
      a.game = new Game(Position.START.replace(" w ", " b "));
      a.makeLayout();
      return a.game;
    });
    char[][] board = Position.empty();
    board[0][4] = 'k';
    Detector.Recognition incomplete = Detector.oriented(board, new java.util.BitSet());
    ui(
        () -> {
          a.files.editDiagram(incomplete);
          return null;
        });
    assertFalse(ui(() -> a.editing));
    assertSame(original, ui(() -> a.game));
    click("手动补子");
    assertTrue(ui(() -> a.editing));
    assertTrue(ui(() -> a.board.position.red));
    click("完成");
    assertTrue(ui(() -> a.editing));
    assertSame(original, ui(() -> a.game));
  }

  public void testImportedImagesKeepTheirViewingSide() throws Exception {
    initial();
    boolean originalFlip = a.prefs.flag("flip", false);
    File sample = File.createTempFile("board-orientation-", ".png", a.getCacheDir());
    try {
      for (boolean blackAtBottom : new boolean[] {false, true}) {
        ui(
            () -> {
              a.pickMode(MainActivity.Mode.BOTH_HUMAN);
              a.game = new Game(Position.START.replace(" w ", " b "));
              a.prefs.set("flip", !blackAtBottom);
              a.makeLayout();
              BoardView source = new BoardView(a, a.prefs, null);
              source.flipped = blackAtBottom;
              Bitmap image = source.image();
              try (OutputStream out = new FileOutputStream(sample)) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
              } finally {
                image.recycle();
              }
              return true;
            });
        for (boolean accept : new boolean[] {false, true}) {
          ui(
              () -> {
                a.files.image(Uri.fromFile(sample));
                return true;
              });
          waitFor(() -> a.editing);
          assertEquals(blackAtBottom, (boolean) ui(() -> a.board.flipped));
          assertEquals(Position.START, ui(() -> a.board.position.fen()));
          if (blackAtBottom && accept) {
            recreateActivity();
            waitFor(() -> a.editing && a.board.flipped);
          }
          click(accept ? "完成" : "取消");
          waitFor(() -> !a.editing);
          assertEquals(accept, (boolean) ui(() -> a.game.pos().red));
          assertEquals(
              accept ? blackAtBottom : !blackAtBottom, (boolean) ui(() -> a.board.flipped));
          assertEquals(accept ? blackAtBottom : !blackAtBottom, a.prefs.flag("flip", false));
        }
      }
    } finally {
      a.prefs.data.edit().putBoolean("flip", originalFlip).commit();
      sample.delete();
    }
  }

  private int backgroundAtCentre(View button) {
    Bitmap bitmap =
        Bitmap.createBitmap(button.getWidth(), button.getHeight(), Bitmap.Config.ARGB_8888);
    try {
      button.getBackground().draw(new Canvas(bitmap));
      return bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
    } finally {
      bitmap.recycle();
    }
  }

  public void testTopButtonFeedbackAndLiveAnalysisSpace() throws Exception {
    initial();
    standardPanel();
    ui(
        () -> {
          View root = a.getWindow().getDecorView();
          ToolButton button = (ToolButton) text(root, "开始或停止持续分析");
          int idle = backgroundAtCentre(button);
          long t = SystemClock.uptimeMillis();
          MotionEvent down =
              MotionEvent.obtain(
                  t,
                  t,
                  MotionEvent.ACTION_DOWN,
                  button.getWidth() / 2f,
                  button.getHeight() / 2f,
                  0);
          MotionEvent cancel =
              MotionEvent.obtain(t, t + 1, MotionEvent.ACTION_CANCEL, down.getX(), down.getY(), 0);
          try {
            button.dispatchTouchEvent(down);
            assertTrue(button.isPressed());
            assertTrue("touch down changes the whole button", idle != backgroundAtCentre(button));
            button.dispatchTouchEvent(cancel);
            assertFalse(button.isPressed());
            assertEquals(idle, backgroundAtCentre(button));
          } finally {
            down.recycle();
            cancel.recycle();
          }
          return true;
        });
    click("开始或停止持续分析");
    Predicate<View> firstLine =
        v ->
            v instanceof AnalysisMetrics
                && v.getContentDescription() != null
                && v.getContentDescription().toString().startsWith("分析线路 1，");
    waitFor(() -> {
      View line = find(a.getWindow().getDecorView(), firstLine);
      return line != null && line.isLaidOut();
    });
    ui(
        () -> {
          View root = a.getWindow().getDecorView(),
              tab = text(root, "分析面板"),
              line = find(root, firstLine);
          ToolButton button = (ToolButton) text(root, "开始或停止持续分析");
          assertTrue(button.isSelected());
          assertEquals(255, Color.alpha(backgroundAtCentre(button)));
          assertEquals(Color.WHITE, button.getCurrentTextColor());
          assertNull(text(root, "参数"));
          assertNull(text(root, "停止分析"));
          int[] t = new int[2], p = new int[2];
          tab.getLocationOnScreen(t);
          line.getLocationOnScreen(p);
          assertTrue("线路应显示在固定栏右侧", p[0] >= t[0] + tab.getWidth());
          assertTrue("实时分析顶部不应预留工具行", Math.abs(p[1] - t[1]) <= a.ui.d(16));
          return true;
        });
    click("开始或停止持续分析");
    assertFalse(ui(() -> a.analysis));
  }

  private Rect screenBounds(View v) {
    int[] xy = new int[2];
    v.getLocationOnScreen(xy);
    return new Rect(xy[0], xy[1], xy[0] + v.getWidth(), xy[1] + v.getHeight());
  }

  private List<Rect> bottomButtons(View root) {
    String[] labels = {"更多", "上一步", "下一步", "摆子", "存谱", "换先", "识图"};
    ViewGroup bar = (ViewGroup) text(root, "更多").getParent();
    assertEquals(labels.length, bar.getChildCount());
    assertTrue(screenBounds(bar).top >= screenBounds(text(root, "优势图面板")).bottom);
    assertEquals(screenBounds(text(root, "菜单")).centerY(), screenBounds(text(root, "翻转")).centerY());
    List<Rect> bounds = new ArrayList<>();
    for (int i = 0; i < labels.length; i++) {
      TextView button = (TextView) bar.getChildAt(i);
      assertEquals(labels[i], button.getText().toString());
      Rect visible = new Rect();
      // A centered single-line TextView can scroll its text internally.
      assertTrue(labels[i], button.isShown() && button.getGlobalVisibleRect(visible));
      assertEquals(labels[i], button.getWidth(), visible.width());
      assertEquals(labels[i], button.getHeight(), visible.height());
      Rect position = screenBounds(button);
      if (i > 0) {
        assertEquals(bounds.get(0).centerY(), position.centerY());
        assertTrue(labels[i], position.left >= bounds.get(i - 1).right);
      }
      bounds.add(position);
    }
    return bounds;
  }

  public void testAnalysisScrollKeepsPanelTabsFixed() throws Exception {
    initial();
    standardPanel();
    View root = ui(() -> a.getWindow().getDecorView());
    List<Rect> fixed = ui(() -> bottomButtons(root));
    String[] tabs = {"分析面板", "开局库面板", "导航面板", "优势图面板"};
    for (int i = tabs.length - 1; i >= 0; i--) {
      String target = tabs[i];
      click(target);
      getInstrumentation().waitForIdleSync();
      assertEquals(target, fixed, ui(() -> bottomButtons(root)));
      for (String tab : tabs)
        assertEquals(tab, tab.equals(target), (boolean) ui(() -> text(root, tab).isSelected()));
    }

    // Reversible knight moves keep the test independent of live search depth and refresh timing.
    String pv = String.join(" ", Collections.nCopies(32, "b0c2 b9c7 c2b0 c7b9"));
    Engine.Info info = Engine.Info.parse("info depth 30 score cp 12 pv " + pv);
    AnalysisPanel panel = ui(() -> {
      AnalysisPanel view = (AnalysisPanel) find(root, v -> v instanceof AnalysisPanel);
      assertNotNull(view);
      view.display(Collections.singletonMap(1, info), false, "");
      return view;
    });
    waitFor(() -> a.hasWindowFocus() && panel.canScrollVertically(1));
    Rect content = ui(() -> screenBounds(panel));
    assertTrue(content.bottom <= fixed.get(0).top);
    Rect[] before = new Rect[tabs.length];
    for (int i = 0; i < tabs.length; i++) {
      String tab = tabs[i];
      before[i] = ui(() -> screenBounds(text(root, tab)));
      assertFalse(tab, before[i].isEmpty());
      assertTrue(tab, before[i].right <= content.left);
      if (i > 0) {
        assertEquals(before[0].centerX(), before[i].centerX());
        assertTrue(tab, before[i].top >= before[i - 1].bottom);
      }
    }

    float[] point = {content.centerX(), content.top + .8f * content.height()};
    long down = SystemClock.uptimeMillis();
    touch(down, MotionEvent.ACTION_DOWN, point);
    for (int i = 0; i < 6; i++) {
      SystemClock.sleep(20);
      point[1] -= .1f * content.height();
      touch(down, MotionEvent.ACTION_MOVE, point);
    }
    touch(down, MotionEvent.ACTION_UP, point);
    waitFor(() -> panel.getScrollY() > a.ui.d(8));
    assertEquals(fixed, ui(() -> bottomButtons(root)));
    for (int i = 0; i < tabs.length; i++) {
      String tab = tabs[i];
      assertEquals(tab, before[i], ui(() -> screenBounds(text(root, tab))));
    }
    assertEquals(0, (int) ui(() -> a.game.ply()));
  }

  public void testAdaptiveLauncherArtwork() throws Exception {
    Context ctx = getInstrumentation().getTargetContext();
    android.graphics.drawable.Drawable icon =
        ctx.getPackageManager().getApplicationIcon(ctx.getPackageName());
    assertTrue(icon instanceof AdaptiveIconDrawable);
    AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
    assertNotNull(adaptive.getBackground());
    assertNotNull(adaptive.getForeground());
    if (Build.VERSION.SDK_INT >= 33) assertNotNull(adaptive.getMonochrome());
  }

  private TextView variationMove(boolean red, int ply) {
    String prefix = (red ? "红方第" : "黑方第") + ((ply + 1) / 2) + "着 ";
    return (TextView)
        find(
            a.getWindow().getDecorView(),
            v ->
                v instanceof TextView
                    && v.getContentDescription() != null
                    && v.getContentDescription().toString().startsWith(prefix));
  }

  private void waitForAnalysis(boolean red) throws Exception {
    waitFor(
        () ->
            a.analysis
                && a.game.pos().red == red
                && !a.board.hints.isEmpty()
                && a.game.pos().legal(a.board.hints.get(0).move)
                && variationMove(red, 1) != null
                && a.game
                    .pos()
                    .notation(a.board.hints.get(0).move)
                    .contentEquals(variationMove(red, 1).getText()));
  }

  public void testArrowDepthSettingDuringAnalysis() throws Exception {
    initial();
    SharedPreferences.Editor restore = a.prefs.data.edit();
    for (String key : new String[] {"hintPlies", "engine:builtin:multi"}) {
      if (a.prefs.data.contains(key)) restore.putInt(key, a.prefs.number(key, 1));
      else restore.remove(key);
    }
    if (a.prefs.data.contains("hints")) restore.putBoolean("hints", a.prefs.flag("hints", true));
    else restore.remove("hints");
    try {
      a.prefs
          .data
          .edit()
          .remove("hintPlies")
          .putInt("engine:builtin:multi", 1)
          .putBoolean("hints", true)
          .apply();
      assertEquals(3, a.prefs.hintMovesPerSide());
      standardPanel();
      click("开始或停止持续分析");
      waitFor(() -> a.board.hints.size() == 6 && variationMove(false, 6) != null);
      moreTool("指示线");
      assertFalse(a.prefs.flag("hints", true));
      assertTrue(ui(() -> a.analysis && a.board.hints.isEmpty()));
      click("指示线");
      assertTrue(a.prefs.flag("hints", false));
      waitFor(() -> a.analysis && a.board.hints.size() == 6);
      click("收起");
      openArrowAppearance();
      AccessibilityNodeInfo field = dialogText("每方提示几招");
      Bundle input = new Bundle();
      input.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "0");
      assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, input));
      assertTrue(dialogText("保存").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      field = dialogText("每方提示几招");
      assertEquals(3, a.prefs.hintMovesPerSide());
      input.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "5");
      assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, input));
      assertTrue(dialogText("保存").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(
          () -> {
            if (!a.analysis || a.board.hints.size() != 10) return false;
            Position pos = a.game.pos();
            for (int i = 0; i < 10; i++) {
              MoveArrow hint = a.board.hints.get(i);
              TextView cell = variationMove(pos.red, i + 1);
              if (cell == null
                  || !pos.legal(hint.move)
                  || !pos.notation(hint.move).contentEquals(cell.getText())) return false;
              assertEquals(String.valueOf(i / 2 + 1), hint.label);
              pos = pos.after(hint.move);
            }
            return true;
          });
      click("开始或停止持续分析");
      ui(
          () -> {
            a.finish();
            return true;
          });
      a = launch(new Intent(Intent.ACTION_MAIN));
      assertEquals(5, a.prefs.hintMovesPerSide());
    } finally {
      assertTrue(restore.commit());
    }
  }

  public void testArrowWidthPreviewCancelAndSave() throws Exception {
    initial();
    String key = "arrowWidthPercent";
    SharedPreferences.Editor restore = a.prefs.data.edit();
    if (a.prefs.data.contains(key)) restore.putInt(key, a.prefs.number(key, 100));
    else restore.remove(key);
    try {
      a.prefs.data.edit().remove(key).apply();
      openArrowAppearance();
      AccessibilityNodeInfo width = dialogText("箭头粗细");
      assertEquals(100f, width.getRangeInfo().getCurrent(), 0f);
      Bundle change = new Bundle();
      change.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 50);
      int setProgress = AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId();
      assertTrue(width.performAction(setProgress, change));
      assertNotNull(dialogText("箭头粗细  50%"));
      assertEquals(100, a.prefs.arrowWidthPercent());
      assertTrue(dialogText("取消").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(a::hasWindowFocus);
      openArrowAppearance();
      width = dialogText("箭头粗细");
      assertEquals(100f, width.getRangeInfo().getCurrent(), 0f);
      change.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 200);
      assertTrue(width.performAction(setProgress, change));
      assertNotNull(dialogText("箭头粗细  200%"));
      assertTrue(dialogText("保存").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(() -> a.prefs.arrowWidthPercent() == 200 && a.hasWindowFocus());
      openArrowAppearance();
      assertEquals(200f, dialogText("箭头粗细").getRangeInfo().getCurrent(), 0f);
      assertTrue(dialogText("取消").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    } finally {
      assertTrue(restore.commit());
    }
  }

  private void openArrowAppearance() throws Exception {
    click("菜单");
    assertTrue(dialogText("外观与布局").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    assertTrue(dialogText("箭头配色与棋子阴影").performAction(AccessibilityNodeInfo.ACTION_CLICK));
  }

  private Rect numberInk(Bitmap board) {
    int width = board.getWidth(), height = board.getHeight();
    int[] pixels = new int[width * height];
    board.getPixels(pixels, 0, width, 0, 0, width, height);
    board.recycle();
    Rect bounds = new Rect();
    for (int i = 0; i < pixels.length; i++)
      if (pixels[i] == Color.MAGENTA) {
        int x = i % width, y = i / width;
        bounds.union(x, y, x + 1, y + 1);
      }
    return bounds;
  }

  public void testArrowNumbersVisibleOnReversedPathAndFlippedBoard() throws Exception {
    initial();
    ui(
        () -> {
          String ink = a.prefs.data.getString("inkFirst", null);
          boolean numbers = a.prefs.flag("arrowNumbers", true);
          try {
            a.prefs.set("inkFirst", "#FF00FF");
            a.prefs.set("arrowNumbers", true);
            Engine.Info line = Engine.Info.parse("info pv b0c2 b9c7 c2b0");
            BoardView board = new BoardView(a, a.prefs, null);
            for (boolean flipped : new boolean[] {false, true}) {
              board.flipped = flipped;
              board.hints =
                  MoveArrow.recommendations(
                      board.position, java.util.Collections.singleton(line), 1);
              Rect first = numberInk(board.image());
              assertFalse("第 1 招应有可见数字", first.isEmpty());
              first.inset(-12, -12);
              board.hints =
                  MoveArrow.recommendations(
                      board.position, java.util.Collections.singleton(line), 3);
              Rect both = numberInk(board.image());
              assertFalse("同一方沿原路返回的第 2 招应另有可见数字", first.contains(both));
            }
            a.prefs.set("arrowNumbers", false);
            assertTrue(numberInk(board.image()).isEmpty());
          } finally {
            assertTrue(
                a.prefs
                    .data
                    .edit()
                    .putString("inkFirst", ink)
                    .putBoolean("arrowNumbers", numbers)
                    .commit());
          }
          return true;
        });
  }

  public void testContinuousAnalysisAcrossHistoryAndBranches() throws Exception {
    initial();
    click("黑方");
    standardPanel();
    tapSquare(7, 7);
    tapSquare(4, 7);
    tapSquare(7, 2);
    tapSquare(4, 2);
    assertEquals("h2e2 h7e7", ui(() -> a.game.history()));
    click("开始或停止持续分析");
    waitForAnalysis(true);
    waitFor(() -> variationMove(true, 5) != null);
    ui(
        () -> {
          int[][] pos = new int[5][2];
          for (int i = 0; i < 5; i++) variationMove(i % 2 == 0, i + 1).getLocationOnScreen(pos[i]);
          for (int i = 1; i < 4; i++) {
            assertEquals(pos[0][1], pos[i][1]);
            assertTrue(pos[i][0] > pos[i - 1][0]);
          }
          assertEquals(pos[0][0], pos[4][0]);
          assertTrue(pos[4][1] > pos[0][1]);
          assertTrue(
              variationMove(true, 1).getCurrentTextColor()
                  != variationMove(false, 2).getCurrentTextColor());
          return true;
        });
    moreTool("首局");
    assertEquals(0, (int) ui(() -> a.game.ply()));
    waitForAnalysis(true);
    click("末局");
    assertEquals("h2e2 h7e7", ui(() -> a.game.history()));
    waitForAnalysis(true);
    click("收起");
    getInstrumentation().waitForIdleSync();
    click("上一步");
    waitForAnalysis(false);
    click("下一步");
    waitForAnalysis(true);
    click("上一步");
    tapSquare(1, 2);
    tapSquare(4, 2);
    assertEquals("h2e2 b7e7", ui(() -> a.game.history()));
    waitForAnalysis(true);
    click("上一步");
    click("下一步");
    click("上一步");
    waitForAnalysis(false);
    assertEquals("h2e2", ui(() -> a.game.history()));
    click("摆子");
    assertFalse(ui(() -> a.analysis));
    click("取消");
    assertFalse(ui(() -> a.analysis));
    assertTrue(ui(() -> a.board.hints.isEmpty()));
    click("开始或停止持续分析");
    waitForAnalysis(false);
    recreateActivity();
    waitForAnalysis(false);
    assertEquals("h2e2", ui(() -> a.game.history()));
    SharedPreferences preferences = a.prefs.data;
    ui(
        () -> {
          a.finish();
          return true;
        });
    getInstrumentation().waitForIdleSync();
    // An earlier release stored this switch in the user's persistent preferences.
    assertTrue(preferences.edit().putBoolean("continuousAnalysis", true).commit());
    try {
      a = launch(new Intent(Intent.ACTION_MAIN));
      assertFalse("重新打开后应关闭持续分析", ui(() -> a.analysis));
      assertTrue(ui(() -> a.board.hints.isEmpty()));
    } finally {
      preferences.edit().remove("continuousAnalysis").commit();
    }
    assertEquals("重新打开后应恢复当前棋步", "h2e2", ui(() -> a.game.history()));
    assertEquals("重新打开后应显示分析面板", 1, (int) ui(() -> a.prefs.number("panelTab", 1)));
    click("开始或停止持续分析");
    waitForAnalysis(false);
    click("开始或停止持续分析");
    click("上一步");
    assertFalse(ui(() -> a.analysis));
    assertTrue(ui(() -> a.board.hints.isEmpty()));
  }

  public void testEditorGesturesResetAndValidation() throws Exception {
    initial();
    click("黑方");
    click("开始或停止持续分析");
    waitForAnalysis(true);
    click("摆子");
    String start = ui(() -> a.board.position.fen());
    ui(
        () -> {
          View root = a.getWindow().getDecorView();
          assertNull(text(root, "移动"));
          assertNull(text(root, "移除"));
          ViewGroup bar = (ViewGroup) text(root, "初始").getParent();
          String[] labels = {"初始", "清空", "撤销", "反转", "工具"};
          assertEquals(labels.length, bar.getChildCount());
          for (int j = 0; j < labels.length; j++)
            assertEquals(labels[j], ((TextView) bar.getChildAt(j)).getText().toString());
          return true;
        });
    tapSquare(0, 9);
    assertEquals(81, (int) ui(() -> a.board.selected));
    tapSquare(1, 9);
    assertEquals(' ', (char) ui(() -> a.board.position.at(81)));
    assertEquals('R', (char) ui(() -> a.board.position.at(82)));
    click("撤销");
    assertEquals(start, ui(() -> a.board.position.fen()));
    tapSquare(0, 9);
    tapSquare(1, 9, 2);
    assertEquals('R', (char) ui(() -> a.board.position.at(81)));
    assertEquals(' ', (char) ui(() -> a.board.position.at(82)));
    click("撤销");
    assertEquals(start, ui(() -> a.board.position.fen()));
    click("摆放黑马");
    tapSquare(0, 9);
    assertEquals('n', (char) ui(() -> a.board.position.at(81)));
    click("撤销");
    click("反转");
    tapSquare(8, 0, 2);
    assertEquals(' ', (char) ui(() -> a.board.position.at(81)));
    click("反转");
    click("撤销");
    click("清空");
    click("黑先走");
    String empty = ui(() -> a.board.position.fen());
    click("完成");
    assertTrue(ui(() -> a.editing && a.hasWindowFocus()));
    assertEquals(empty, ui(() -> a.board.position.fen()));
    assertEquals(start, ui(() -> a.game.pos().fen()));
    click("初始");
    assertEquals(Position.START, ui(() -> a.board.position.fen()));
    click("撤销");
    assertEquals(empty, ui(() -> a.board.position.fen()));
    click("初始");
    click("完成");
    assertFalse(ui(() -> a.editing || a.analysis));
    assertEquals(Position.START, ui(() -> a.game.pos().fen()));
  }

  public void testRecordNamesUseLocalTimeAndRoundTrip() throws Exception {
    Game g = new Game(Position.START);
    String time = Records.recordTitle(g, "");
    assertTrue(time, time.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
    g.play("h2e2");
    assertEquals(time, Records.recordTitle(g, ""));
    String filename = Records.fileBase(time) + ".txq";
    assertFalse(filename.contains(":"));
    assertEquals(time + ".txq", Records.displayName(filename));
    assertEquals(time + " (2).txq", Records.displayName(Records.fileBase(time) + " (2).txq"));
    assertEquals(time, Records.recordTitle(new Game(Position.START), filename));
    File f =
        File.createTempFile(
            "time-name-", ".txq", getInstrumentation().getTargetContext().getCacheDir());
    try {
      Records.saveNamed(g, time, "txq", f);
      assertEquals(time, Records.read(f, "txq").manual.getName());
      g.manual.setName("春季比赛");
      assertEquals("春季比赛", Records.recordTitle(g, filename));
    } finally {
      f.delete();
    }
  }

  public void testIndependentThemeArtAndLegacySelection() throws Exception {
    initial();
    ui(
        () -> {
          String old = a.prefs.text("skin", "榉木");
          String board = a.prefs.data.getString("boardStyle", null),
              men = a.prefs.data.getString("pieceStyle", null);
          try {
            a.prefs.data.edit().remove("boardStyle").remove("pieceStyle").apply();
            a.prefs.set("skin", "原版默认");
            assertEquals("素木", ThemeArt.selected(a.prefs, true));
            assertEquals("原版默认", ThemeArt.selected(a.prefs, false));
            a.prefs.set("pieceStyle", "白瓷");
            assertEquals("素木", ThemeArt.selected(a.prefs, true));
            a.prefs.set("boardStyle", "青玉");
            assertEquals("白瓷", ThemeArt.selected(a.prefs, false));
            for (boolean surfaces : new boolean[] {true, false}) {
              List<String> styles = ThemeArt.choices(a, surfaces);
              assertTrue(styles.size() >= 7);
              Set<Integer> distinct = new java.util.HashSet<>();
              for (String style : styles) {
                Bitmap bmp = a.board.preview(style, surfaces);
                int[] data = new int[bmp.getWidth() * bmp.getHeight()];
                bmp.getPixels(data, 0, bmp.getWidth(), 0, 0, bmp.getWidth(), bmp.getHeight());
                distinct.add(java.util.Arrays.hashCode(data));
                bmp.recycle();
              }
              assertTrue(distinct.size() >= 7);
            }
          } finally {
            a.prefs.set("skin", old);
            a.prefs.data.edit().putString("boardStyle", board).putString("pieceStyle", men).apply();
          }
          return true;
        });
  }

  private void assertManualPosition() throws Exception {
    ui(() -> {
      assertEquals(MainActivity.Mode.BOTH_HUMAN, a.mode);
      assertEquals(a.mode.ordinal(), a.prefs.number("modePlay", -1));
      assertFalse(a.analysis || a.scoring || a.playing || a.editing);
      assertTrue(a.board.hints.isEmpty());
      if (!a.blind) {
        View root = a.getWindow().getDecorView();
        for (String label : new String[] {"红方", "黑方", "开始或停止持续分析"})
          assertFalse(label, text(root, label).isSelected());
      }
      return null;
    });
  }

  public void testNewGameClearsEngineSidesAndAnalysis() throws Exception {
    initial();
    ui(() -> {
      assertTrue(a.game.play("h2e2"));
      a.pickMode(MainActivity.Mode.HUMAN_BLACK);
      a.toggleAnalysis();
      return null;
    });
    waitForAnalysis(false);
    click("新建棋局");
    assertManualPosition();
    assertEquals(Position.START, ui(() -> a.game.pos().fen()));
    assertEquals(0, (int) ui(() -> a.game.ply()));
    recreateActivity();
    waitFor(() -> a.hasWindowFocus() && a.board.isShown());
    assertManualPosition();
    ui(() -> {
      // Start a reply and replace the game before the worker can return its move.
      a.pickMode(MainActivity.Mode.BOTH_ENGINE);
      a.newGame();
      return null;
    });
    getInstrumentation().waitForIdleSync();
    assertManualPosition();
    tapSquare(7, 7);
    tapSquare(4, 7);
    tapSquare(7, 2);
    tapSquare(4, 2);
    assertEquals("h2e2 h7e7", ui(() -> a.game.history()));
    assertManualPosition();
  }

  public void testBlindNewGameReleasesComputerRed() throws Exception {
    openBlindGame();
    submitSpeech("炮二平五");
    ui(() -> {
      a.pickMode(MainActivity.Mode.HUMAN_BLACK);
      return null;
    });
    String old = ui(() -> a.session.id);
    click("新局");
    assertTrue(dialogText("确定").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> !a.session.id.equals(old) && a.hasWindowFocus());
    assertManualPosition();
    assertTrue(ui(() -> a.blind && a.voiceTurn() && !a.voice.continuous));
    assertEquals(Position.START, ui(() -> a.game.pos().fen()));
    assertNotNull(ui(() -> text(a.getWindow().getDecorView(), "双方手动 ﹀")));
  }

  public void testImportedAndStudyPositionsStartManual() throws Exception {
    initial();
    ui(() -> {
      a.toggleAnalysis();
      a.enterEditor(a.game.pos().cells, false);
      a.finishEditor();
      return null;
    });
    assertManualPosition();
    assertFalse("应保留所选的黑先走", ui(() -> a.game.pos().red));
    ui(() -> {
      a.pickMode(MainActivity.Mode.HUMAN_BLACK);
      a.toggleAnalysis();
      a.changeTurn();
      return null;
    });
    assertManualPosition();
    assertTrue(ui(() -> a.game.pos().red));
    ui(() -> {
      a.pickMode(MainActivity.Mode.HUMAN_RED);
      a.toggleAnalysis();
      a.study();
      return null;
    });
    assertManualPosition();
    ui(() -> {
      a.pickMode(MainActivity.Mode.HUMAN_RED);
      a.toggleAnalysis();
      a.enterEditor(a.game.pos().cells, false);
      a.finishEditor();
      return null;
    });
    assertManualPosition();
    assertNotNull(ui(() -> a.parentGame));
    ui(() -> {
      a.pickMode(MainActivity.Mode.HUMAN_BLACK);
      a.toggleAnalysis();
      a.exitStudy();
      return null;
    });
    assertManualPosition();
    assertNull(ui(() -> a.parentGame));
  }

  public void testNewGameAndIndependentAutosave() throws Exception {
    initial();
    String priorFolder = a.prefs.text("saveTree", "");
    String[] id = new String[1];
    File saved = null;
    try {
      ui(
          () -> {
            a.prefs.set("saveTree", "");
            a.pickMode(MainActivity.Mode.BOTH_HUMAN);
            id[0] = a.session.id;
            a.records.setAuto(id[0], true);
            return true;
          });
      tapSquare(7, 7);
      tapSquare(4, 7);
      File local = new File(a.session.library, "自动保存-" + id[0] + ".txq");
      saved = local;
      waitFor(local::isFile);
      assertEquals("h2e2", Records.read(local, "txq").manual.getHead().getList().get(0).getMove());
      assertNull(ui(() -> text(a.getWindow().getDecorView(), "立即出招")));
      click("新建棋局");
      waitFor(() -> !id[0].equals(a.session.id));
      assertEquals(0, (int) ui(() -> a.game.ply()));
      assertEquals(MainActivity.Mode.BOTH_HUMAN, ui(() -> a.mode));
      ui(
          () -> {
            a.records.setAuto(a.session.id, false);
            assertTrue(a.records.auto(id[0]));
            a.pickMode(MainActivity.Mode.HUMAN_RED);
            a.toggleAnalysis();
            a.files.open(Uri.fromFile(local));
            return true;
          });
      waitFor(() -> id[0].equals(a.session.id));
      assertManualPosition();
      assertTrue(ui(() -> a.records.auto(a.session.id)));
      assertEquals("h2e2", ui(() -> a.game.manual.getHead().getList().get(0).getMove()));
    } finally {
      a.prefs.set("saveTree", priorFolder);
      if (id[0] != null) a.records.setAuto(id[0], false);
      RecordCatalog.writer.submit(() -> {}).get();
      if (saved != null) saved.delete();
    }
  }

  private AccessibilityNodeInfo dialogText(String label) throws InterruptedException {
    long end = SystemClock.elapsedRealtime() + 5000;
    do {
      AccessibilityNodeInfo root = getInstrumentation().getUiAutomation().getRootInActiveWindow();
      if (root != null)
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label))
          if (label.contentEquals(node.getText() == null ? "" : node.getText())
              || label.contentEquals(
                  node.getContentDescription() == null ? "" : node.getContentDescription()))
            return node;
      Thread.sleep(40);
    } while (SystemClock.elapsedRealtime() < end);
    throw new AssertionError("未在当前窗口找到：" + label);
  }

  private String importSampleBook(File source, int move) throws Exception {
    try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(source, null)) {
      db.execSQL("CREATE TABLE book (id INTEGER PRIMARY KEY, key BLOB, move INTEGER,"
          + " score INTEGER, win INTEGER, draw INTEGER, lost INTEGER, valid INTEGER, memo TEXT)");
      db.execSQL("INSERT INTO book VALUES"
          + " (1,X'ceb7cef37ac801e079f7df7df00002ebaebaeb02c004653a56939440',?,5,0,0,0,1,NULL)",
          new Object[] {move});
    }
    int index = a.prefs.list("books").size();
    ui(() -> {
      a.files.result(DocumentActions.BOOK, new Intent().setData(Uri.fromFile(source)));
      return null;
    });
    waitFor(() -> a.hasWindowFocus() && a.prefs.list("books").size() == index + 1
        && text(a.getWindow().getDecorView(), source.getName()) != null);
    return a.prefs.list("books").get(index);
  }

  public void testDeleteLocalBookOnlyRemovesConfirmedCopy() throws Exception {
    initial();
    standardPanel();
    SharedPreferences.Editor restore = a.prefs.data.edit()
        .putString("books", a.prefs.data.getString("books", null))
        .putInt("panelTab", a.prefs.number("panelTab", 1));
    if (a.prefs.data.contains("bookCutoff")) restore.putInt("bookCutoff", a.prefs.number("bookCutoff", 30));
    else restore.remove("bookCutoff");
    File dir = new File(a.getCacheDir(), UUID.randomUUID().toString());
    assertTrue(dir.mkdir());
    File first = new File(dir, "甲库.xqb"), second = new File(dir, "乙库.xqb");
    List<File> copies = new ArrayList<>();
    try {
      a.prefs.saveList("books", Collections.emptyList());
      a.prefs.set("bookCutoff", 30);
      click("开局库面板");
      String remove = importSampleBook(first, 0x7774);
      copies.add(new File(a.books.folder, remove));
      String keep = importSampleBook(second, 0x7174);
      copies.add(new File(a.books.folder, keep));
      click("本地库管理");
      String title = "本地库 · 按优先级排列";
      assertNotNull(dialogText(title));
      for (File source : new File[] {first, second}) {
        AccessibilityNodeInfo button = dialogText("删除 " + source.getName());
        assertTrue(button.isVisibleToUser() && button.isClickable());
        assertEquals("删除", button.getText().toString());
      }
      assertTrue(dialogText(first.getName()).performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertNotNull(dialogText("上移"));
      assertTrue(dialogText("下移").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertNotNull(dialogText(title));
      List<String> reordered = java.util.Arrays.asList(keep, remove);
      assertEquals(reordered, a.prefs.list("books"));

      String deleteFirst = "删除 " + first.getName();
      assertTrue(dialogText(deleteFirst).performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertNotNull(dialogText("删除开局库"));
      assertTrue(dialogText("取消").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertNotNull(dialogText(title));
      assertEquals(reordered, a.prefs.list("books"));
      assertTrue(copies.get(0).isFile() && copies.get(1).isFile());

      assertTrue(dialogText(deleteFirst).performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertNotNull(dialogText("删除开局库"));
      assertTrue(dialogText("删除").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertNotNull(dialogText(title));
      assertNotNull(dialogText("删除 " + second.getName()));
      assertTrue(getInstrumentation().getUiAutomation().getRootInActiveWindow()
          .findAccessibilityNodeInfosByText(first.getName()).isEmpty());
      assertTrue(dialogText("返回").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(() -> a.hasWindowFocus() && text(a.getWindow().getDecorView(), second.getName()) != null);
      assertNull(ui(() -> text(a.getWindow().getDecorView(), first.getName())));
      assertFalse(copies.get(0).exists());
      assertTrue(copies.get(1).isFile());
      assertTrue(first.isFile() && second.isFile());
      assertEquals(Collections.singletonList(keep), a.prefs.list("books"));
      recreateActivity();
      waitFor(() -> text(a.getWindow().getDecorView(), second.getName()) != null);
      assertNull(ui(() -> text(a.getWindow().getDecorView(), first.getName())));
      assertEquals(Collections.singletonList(keep), a.prefs.list("books"));
    } finally {
      restore.commit();
      for (File copy : copies) {
        SQLiteDatabase.deleteDatabase(copy);
        copy.getParentFile().delete();
      }
      SQLiteDatabase.deleteDatabase(first);
      SQLiteDatabase.deleteDatabase(second);
      dir.delete();
    }
  }

  public void testBookCorrectionCanBeSelectedWithoutReplacingEitherPrintedBoard() throws Exception {
    initial();
    String print = "3baka2/5P3/b8/9/9/9/9/9/3K5/7C1";
    String correction = "3akab2/5P3/b8/9/9/9/9/9/3K5/7C1";
    String right = "4kab2/4a4/4b4/4P4/9/9/9/9/3K5/7C1";
    Detector.Recognition spread = new Detector.Recognition(
        Position.parse(print).cells, new java.util.BitSet(), false);
    spread.bookCorrection = new Detector.Recognition(
        Position.parse(correction).cells, new java.util.BitSet(), false);
    spread.alternative = new Detector.Recognition(
        Position.parse(right).cells, new java.util.BitSet(), false);
    spread.sideBySide = true;

    ui(() -> { a.files.chooseDiagram(spread); return true; });
    assertTrue(dialogText("左侧棋盘").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    assertTrue(dialogText("查看原印棋盘").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> a.findViewById(android.R.id.content).findViewWithTag("recognition-draft") != null);
    click("手动补子");
    waitFor(() -> a.editing && a.board.position.fen().startsWith(print + " "));

    ui(() -> { a.files.chooseDiagram(spread); return true; });
    assertTrue(dialogText("左侧棋盘").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    assertTrue(dialogText("采用书中勘误").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> a.board.position.fen().startsWith(correction + " "));

    ui(() -> { a.files.chooseDiagram(spread); return true; });
    assertTrue(dialogText("右侧棋盘").performAction(AccessibilityNodeInfo.ACTION_CLICK));
    waitFor(() -> a.board.position.fen().startsWith(right + " "));
  }

  public void testMyRecordsCanCloseWhileStorageIsBusy() throws Exception {
    initial();
    File sample = File.createTempFile("棋谱列表验证-", ".txq", a.session.library);
    CountDownLatch resume = new CountDownLatch(1);
    try {
      Records.saveNamed(new Game(Position.START), "棋谱列表验证", "txq", sample);
      a.records.setAuto(a.session.id, false);
      RecordCatalog.writer.submit(() -> resume.await(20, TimeUnit.SECONDS));
      ui(
          () -> {
            a.files.myRecords();
            return true;
          });
      dialogText("我的棋谱");
      assertTrue(dialogText("关闭").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(a::hasWindowFocus);
      resume.countDown();
      RecordCatalog.writer.submit(() -> {}).get(10, TimeUnit.SECONDS);
      getInstrumentation().waitForIdleSync();
      assertTrue("读取结束后不应重新弹出列表", ui(a::hasWindowFocus));

      click("菜单");
      assertTrue(dialogText("我的棋谱").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      assertTrue(dialogText(sample.getName()).performAction(AccessibilityNodeInfo.ACTION_CLICK));
      waitFor(() -> Uri.fromFile(sample).toString().equals(a.session.uri));
    } finally {
      resume.countDown();
      a.records.moved(Uri.fromFile(sample), null);
      sample.delete();
    }
  }

  public void testSaveAsksForFolderAndHonoursCancel() throws Exception {
    initial();
    String priorFolder = a.prefs.text("saveTree", "");
    String id = a.session.id;
    a.prefs.set("saveTree", "");
    android.app.Instrumentation.ActivityMonitor monitor =
        getInstrumentation()
            .addMonitor(
                new IntentFilter(Intent.ACTION_OPEN_DOCUMENT_TREE),
                new android.app.Instrumentation.ActivityResult(
                    android.app.Activity.RESULT_CANCELED, null),
                true);
    try {
      click("存谱");
      waitFor(() -> monitor.getHits() == 1);
      assertEquals(id, a.session.id);
      assertTrue(a.session.uri.isEmpty());
    } finally {
      getInstrumentation().removeMonitor(monitor);
      a.prefs.set("saveTree", priorFolder);
    }
  }
}
