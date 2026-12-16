package org.cchess.mobile;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.test.InstrumentationTestCase;
import com.sojourners.chess.model.BookData;
import com.sojourners.chess.openbook.OpenBook;
import com.sojourners.chess.util.ZobristUtils;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public class PortTests extends InstrumentationTestCase {
  public void testGridAlignmentUsesDistinctIntersections() {
    Detector.Box border = new Detector.Box('0', 240, 260, 365, 405, .98f);
    List<Detector.Box> pieces = new ArrayList<>();
    for (int y : new int[] {0, 2, 6, 9})
      for (int x : new int[] {0, 3, 5, 8}) {
        Detector.Box p = new Detector.Box('P', 40 + 50 * x, 35 + 50 * y, 42, 43, .9f);
        pieces.add(p);
        pieces.add(p);
      }
    Detector.Box grid = Detector.alignGrid(border, pieces);
    assertEquals(40f, grid.cx - grid.w / 2, 3f);
    assertEquals(440f, grid.cx + grid.w / 2, 3f);
    assertEquals(35f, grid.cy - grid.h / 2, 3f);
    assertEquals(485f, grid.cy + grid.h / 2, 3f);
    assertSame(border, Detector.alignGrid(border, Collections.nCopies(20, pieces.get(0))));
  }

  public void testGlyphMatchPreservesSideAndRequiresDistinctShape() {
    Bitmap image = Bitmap.createBitmap(450, 500, Bitmap.Config.ARGB_8888);
    try {
      Canvas canvas = new Canvas(image);
      canvas.drawColor(0xfff0cc90);
      Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      Detector.Box grid = new Detector.Box('0', 225, 250, 400, 450, 1);
      Detector.Box[] boxes = new Detector.Box[90];
      int[] squares = {7, 57, 60};
      for (int i = 0; i < squares.length; i++) {
        int square = squares[i], x = 25 + 50 * (square % 9), y = 25 + 50 * (square / 9);
        boxes[square] = new Detector.Box(i == 0 ? 'n' : 'P', x, y, 42, 42, .95f);
        pen.setColor(i == 0 ? 0xff171717 : 0xffb32920);
        canvas.drawCircle(x, y, 21, pen);
        pen.setColor(0xffffffff);
        pen.setStrokeWidth(3);
        canvas.drawLine(x - 9, y - 8, x + 8, y - 8, pen);
        canvas.drawLine(x - 6, y - 9, x - 6, y + 8, pen);
        if (i != 2) canvas.drawLine(x - 7, y + 9, x + 9, y - 2, pen);
        else canvas.drawLine(x + 7, y - 9, x + 7, y + 9, pen);
      }
      boolean[] trusted = new boolean[90];
      trusted[7] = true;
      trusted[60] = true;
      Detector.Box[] found = boxes.clone();
      BoardGlyphs.refine(image, grid, 0, 0, 1, 1, boxes, found, trusted, new BitSet());
      assertEquals('N', found[57].piece);
      assertEquals('P', found[60].piece);
      assertNull(found[59]);
      // A horse can support the opposite army's label, a pawn cannot. A skipped
      // comparison against the pawn must not cache a zero for the other direction.
      boolean[] reliable = trusted.clone();
      reliable[57] = true;
      found = boxes.clone();
      BitSet[] mixed = BoardGlyphs.refine(image, grid, 0, 0, 1, 1, boxes, found, reliable, new BitSet());
      assertEquals('n', found[7].piece);
      assertEquals('N', found[57].piece);
      assertNull(mixed[7]);
      // The two repeated shapes can corroborate a later read. The distinct third face cannot.
      Detector.Box[] rooks = boxes.clone();
      for (int i : new int[] {7, 57})
        rooks[i] = new Detector.Box('R', boxes[i].cx, boxes[i].cy, 42, 42, .95f);
      BitSet[] peers = BoardGlyphs.refine(image, grid, 0, 0, 1, 1, boxes, rooks, reliable, new BitSet());
      assertTrue(peers[57].get(7));
      assertTrue(peers[7].get(57));
      assertNull(peers[60]);
      boxes[60] = new Detector.Box('C', boxes[7].cx, boxes[7].cy, 42, 42, .95f);
      found = boxes.clone();
      BoardGlyphs.refine(image, grid, 0, 0, 1, 1, boxes, found, trusted, new BitSet());
      assertEquals('P', found[57].piece);
    } finally {
      image.recycle();
    }
  }

  Context target() {
    return getInstrumentation().getTargetContext();
  }

  static int perft(Position p, int depth) {
    int total = 0;
    for (int i = 0; i < 90; i++)
      if (p.at(i) != ' ' && Character.isUpperCase(p.at(i)) == p.red)
        for (int j : p.targets(i)) total += depth == 1 ? 1 : perft(p.after(i, j), depth - 1);
    return total;
  }

  public void testRulesAndFen() {
    Position p = Position.parse(Position.START);
    assertNull(p.engineProblem());
    assertEquals(44, perft(p, 1));
    assertEquals(1920, perft(p, 2));
    assertEquals(79666, perft(p, 3));
    assertFalse(p.legal("a0b0"));
    assertFalse(p.legal("b0d1"));
    assertTrue(p.legal("b0c2"));
    Position pin = Position.parse("4k4/9/9/9/4R4/9/9/9/9/4K4 w");
    assertFalse(pin.legal("e5d5"));
    try {
      Position.parse("9/9/9/9/9/9/9/9/9/8Q w");
      fail("bad piece");
    } catch (IllegalArgumentException expected) {
    }
    assertFalse(Position.parse(p.after("b0c2").fen()).red);
  }

  public void testSpokenMoveMatchesRedAndBlackNotation() {
    Position red = Position.parse(Position.START);
    assertEquals("h2e2", SpokenMove.match(red, Arrays.asList("紅方，走砲２平5。", "泡二瓶五", "炮二平五")));
    assertEquals("h0g2", SpokenMove.match(red, Collections.singletonList("馬二進三")));
    assertEquals("f0e1", SpokenMove.match(red, Collections.singletonList("士四进五")));
    assertEquals("c0e2", SpokenMove.match(red, Collections.singletonList("象七进五")));
    assertEquals("i0i1", SpokenMove.match(red, Collections.singletonList("居一进一")));
    assertEquals("g3g4", SpokenMove.match(red, Collections.singletonList("兵三近一")));
    assertEquals(Position.START, red.fen());

    Position black = red.after("h2e2");
    assertEquals("h9g7", SpokenMove.match(black, Arrays.asList("黑方 马8进7", "码八近七")));
    assertEquals("g6g5", SpokenMove.match(black, Collections.singletonList("卒７进１")));
    assertEquals("e9e8", SpokenMove.match(black, Collections.singletonList("黑將五進一")));
    assertEquals("h7e7", SpokenMove.match(black, Collections.singletonList("炮八平五")));
  }

  public void testSpokenMoveRequiresOneLegalMove() {
    Position red = Position.parse(Position.START);
    assertNull(SpokenMove.match(red, Collections.emptyList()));
    assertNull(SpokenMove.match(red, Arrays.asList("炮二平五", "炮八平五")));
    assertNull(SpokenMove.match(red, Arrays.asList("黑方炮二平五", "炮二平五")));
    for (String raw : new String[] {
      "不要炮二平五", "炮二平五？", "炮二平五，马八进七", "马进三", "二平五", "２５２５",
      "黑方马二进三", "卒三进一", "将五进一", "炮二平八", "兵三退一", "上一手"
    }) assertNull(raw, SpokenMove.match(red, Collections.singletonList(raw)));
    Position pinned = Position.parse("4k4/9/9/9/4R4/9/9/9/9/4K4 w");
    assertNull(SpokenMove.match(pinned, Collections.singletonList("车五平六")));
    Position horses = Position.parse("3k5/9/9/9/9/1N7/9/9/9/1N2K4 w");
    assertEquals("b4c6", SpokenMove.match(horses, Collections.singletonList("前马进七")));
    assertEquals("b0c2", SpokenMove.match(horses, Collections.singletonList("後馬進7")));
    assertNull(SpokenMove.match(horses, Collections.singletonList("马八进七")));
  }

  public void testSpokenMoveReadbackRoundTrip() {
    assertEquals("居九进一", SpokenMove.say("車９進1"));
    assertEquals("后居平六", SpokenMove.say("後车平６"));
    assertEquals("将五进一", SpokenMove.say("將５进１"));
    assertEquals("卒三进一", SpokenMove.say("卒3进1"));
    Position start = Position.parse(Position.START);
    for (Position p : new Position[] {start, start.after("h2e2")}) {
      for (int from = 0; from < 90; from++) {
        for (int to : p.targets(from)) {
          String move = Position.move(from, to);
          String words = SpokenMove.say(p.notation(move));
          assertEquals(words, move, SpokenMove.match(p, Collections.singletonList(words)));
        }
      }
    }
  }

  public void testSelfCheckLegality() {
    Position checked = Position.parse("3k5/9/9/9/4r4/9/9/9/9/R3K4 w");
    String original = checked.fen();
    assertEquals(Position.MoveStatus.SELF_CHECK, checked.moveStatus("a0a1"));
    assertEquals(Position.MoveStatus.SELF_CHECK, checked.moveStatus("e0e1"));
    assertEquals(Position.MoveStatus.ILLEGAL, checked.moveStatus("a0b2"));
    assertEquals(Position.MoveStatus.LEGAL, checked.moveStatus("e0f0"));
    assertEquals(original, checked.fen());
    Position black = Position.parse("4k4/9/9/9/4n4/9/9/9/9/4K4 b");
    assertEquals(Position.MoveStatus.SELF_CHECK, black.moveStatus("e5c6"));
    assertEquals(Position.MoveStatus.LEGAL, black.moveStatus("e9d9"));
  }

  public void testHintPliesFollowEachLegalVariation() {
    Position start = Position.parse(Position.START);
    String cycle = "b0c2 b9c7 c2b0 c7b9";
    Engine.Info main =
        Engine.Info.parse("info multipv 1 pv " + String.join(" ", Collections.nCopies(11, cycle)));
    List<MoveArrow> arrows = MoveArrow.recommendations(start, Collections.singleton(main), 20);
    assertEquals(40, arrows.size());
    String[] moves = cycle.split(" ");
    for (int i = 0; i < arrows.size(); i++) {
      assertEquals(moves[i % 4], arrows.get(i).move);
      assertEquals(String.valueOf(i / 2 + 1), arrows.get(i).label);
      assertEquals(i % 2 == 0 ? "First" : "Reply", arrows.get(i).kind);
    }
    Engine.Info other = Engine.Info.parse("info multipv 3 pv h2e2 h7e7 b0c2 a6a5");
    arrows = MoveArrow.recommendations(start, Arrays.asList(main, other), 3);
    assertEquals(10, arrows.size());
    assertEquals("1·3", arrows.get(4).label);
    assertEquals("1·3", arrows.get(5).label);
    assertEquals("3·1", arrows.get(6).label);
    assertEquals("3·1", arrows.get(7).label);
    assertEquals("3·2", arrows.get(9).label);
    // Red cannot play a second time after the first move. Discard the rest of this line.
    other.pv = "b0c2 h0g2 c2b0";
    assertEquals(1, MoveArrow.recommendations(start, Collections.singleton(other), 3).size());
    other.pv = "b9c7 broken c7b9";
    arrows = MoveArrow.recommendations(start.after("b0c2"), Collections.singleton(other), 3);
    assertEquals(1, arrows.size());
    assertEquals("First", arrows.get(0).kind);
    assertEquals("3·1", arrows.get(0).label);
    assertTrue(MoveArrow.recommendations(start, Collections.singleton(other), 3).isEmpty());
    assertEquals(start.fen(), Position.parse(Position.START).fen());
    assertEquals("2", MoveArrow.branch("h2e2", 2).label);
  }

  public void testHintNumbersStartAtOneForEitherSide() {
    for (boolean redFirst : new boolean[] {true, false}) {
      Position start = Position.parse(Position.START);
      if (!redFirst) start = start.after("b0c2");
      String pv = redFirst ? "b0c2 b9c7 c2b0 c7b9 b0c2 b9c7" : "b9c7 c2b0 c7b9 b0c2 b9c7 c2b0";
      Engine.Info line = Engine.Info.parse("info pv " + pv);
      for (int limit : new int[] {1, 2, 3}) {
        Position pos = start;
        int red = 0, black = 0;
        for (MoveArrow arrow : MoveArrow.recommendations(start, Collections.singleton(line), limit)) {
          assertTrue(pos.legal(arrow.move));
          boolean redMove = Character.isUpperCase(pos.at(arrow.from));
          assertEquals(redMove ? ++red : ++black, Integer.parseInt(arrow.label));
          assertEquals(redMove == redFirst ? "First" : "Reply", arrow.kind);
          pos = pos.after(arrow.move);
        }
        assertEquals(limit, red);
        assertEquals(limit, black);
      }
      line.pv = pv.substring(0, pv.lastIndexOf(' '));
      List<MoveArrow> shortLine = MoveArrow.recommendations(start, Collections.singleton(line), 3);
      assertEquals(5, shortLine.size());
      assertEquals("3", shortLine.get(4).label);
    }
  }

  public void testLegalEditorPositionsAndTerminalGames() {
    String[] invalid = {
      "9/9/9/9/9/9/9/9/9/9 w",
      "3k5/9/9/9/9/9/9/9/9/4KK3 w",
      "4k4/9/9/9/9/9/9/9/9/4K4 w",
      "3k5/9/9/9/4K4/9/9/9/9/9 w",
      "3k5/9/9/9/9/9/9/9/3A5/4K4 w",
      "3k5/9/9/9/9/4B4/9/9/9/4K4 w",
      "3k5/9/9/9/9/P8/P8/9/9/4K4 w",
      "3k5/9/9/9/9/1P7/9/9/9/4K4 w",
      "3k5/9/9/9/9/9/9/P8/9/4K4 w",
      "3k5/9/9/9/9/9/9/9/9/RRR1K4 w",
      "3k5/9/9/9/9/9/4r4/9/9/4K4 b"
    };
    for (String fen : invalid) assertNotNull(fen, Position.parse(fen).engineProblem());
    Position checked = Position.parse("3k5/9/9/9/9/9/4r4/9/9/4K4 w");
    assertTrue(checked.checked());
    assertNull(checked.engineProblem());
    for (String fen :
        new String[] {"3k5/4R4/3R5/9/9/9/9/9/9/4K4 b", "3k5/4R4/9/9/9/9/9/9/9/4K4 b"}) {
      Position terminal = Position.parse(fen);
      assertFalse(fen, terminal.hasMove());
      assertNull(fen, terminal.engineProblem());
    }
  }

  Game branched() {
    Game g = new Game(Position.START);
    g.manual.setName("秋日弈局");
    assertTrue(g.play("h2e2"));
    g.node().setRemark("中炮");
    g.node().setScore(37);
    assertTrue(g.play("h9g7"));
    g.back();
    assertTrue(g.play("b9c7"));
    return g;
  }

  public void testNativeFormatsAndBranches() throws Exception {
    File desktop = File.createTempFile("desktop-", ".txq", target().getCacheDir());
    try (InputStream in = getInstrumentation().getContext().getAssets().open("desktop-v2.txq")) {
      Files.copy(in, desktop.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      Game imported = Records.read(desktop, "txq");
      assertEquals("桌面互通测试", imported.manual.getName());
      assertTrue(imported.forward());
      assertEquals("来自原版 TCHESS 的注解", imported.node().getRemark());
      assertTrue(imported.forward());
      assertEquals("h9g7", imported.node().getMove());
    } finally {
      desktop.delete();
    }
    for (String ext : Records.FORMATS) {
      Game g = branched();
      File f = File.createTempFile("roundtrip-", "." + ext, target().getCacheDir());
      try {
        Records.save(g.manual, ext, f);
        Game read = Records.read(f, ext);
        assertEquals(ext, "秋日弈局", read.manual.getName());
        assertTrue(ext, read.forward());
        assertEquals(ext, "h2e2", read.node().getMove());
        assertEquals(ext, "中炮", read.node().getRemark());
        if (ext.equals("txq")) assertEquals(Integer.valueOf(37), read.node().getScore());
        assertEquals(ext, ext.equals("pgn") ? 1 : 2, read.node().getList().size());
        assertTrue(ext, read.forward());
        if (ext.equals("txq") || ext.equals("pgn"))
          assertEquals(ext, "b9c7", read.node().getMove());
      } finally {
        f.delete();
      }
    }
    File bad = File.createTempFile("invalid-", ".txq", target().getCacheDir());
    try (ObjectOutputStream o = new ObjectOutputStream(new FileOutputStream(bad))) {
      o.writeObject(new Date());
    }
    try {
      Records.read(bad, "txq");
      fail("unexpected TXQ class");
    } catch (IllegalArgumentException ok) {
    } finally {
      bad.delete();
    }
  }

  public void testPgnTextGBKAndBlackStart() throws Exception {
    String text = "[Event \"棋谱\"]\n1. 炮二平五 马８进７ (马２进３) 2. 馬二進三 *";
    File f = File.createTempFile("gbk-", ".pgn", target().getCacheDir());
    Files.write(f.toPath(), text.getBytes("GBK"));
    Game g = Records.read(f, "pgn");
    f.delete();
    assertTrue(g.forward());
    assertEquals("h2e2", g.node().getMove());
    assertEquals(2, g.node().getList().size());
    assertTrue(g.forward(1));
    assertEquals("b9c7", g.node().getMove());
    Position pos = Position.parse(Position.START).after("h2e2");
    for (String ext : Records.FORMATS) {
      Game b = new Game(pos.fen());
      assertTrue(b.play("h9g7"));
      File file = File.createTempFile("black-", "." + ext, target().getCacheDir());
      try {
        Records.save(b.manual, ext, file);
        Game restored = Records.read(file, ext);
        assertFalse(ext, restored.pos().red);
        assertTrue(ext, restored.forward());
      } finally {
        file.delete();
      }
    }
  }

  public void testDesktopScreenshotRecognition() throws Exception {
    try (InputStream s = getInstrumentation().getContext().getAssets().open("tchess-v2-start.png");
        Detector detector = new Detector(target())) {
      Bitmap bmp = BitmapFactory.decodeStream(s);
      char[][] board = detector.recognize(bmp);
      bmp.recycle();
      assertEquals("desktop screenshot", Position.START, new Position(board, true).fen());
      try (InputStream mid =
          getInstrumentation().getContext().getAssets().open("tchess-v2-midgame.png")) {
        Bitmap both = BitmapFactory.decodeStream(mid);
        Bitmap wooden = Bitmap.createBitmap(both, 0, 75, 924, 696);
        Bitmap desktop = Bitmap.createBitmap(both, 930, 84, 596, 661);
        String expected = "r2akabnr/9/1c2bn1c1/p1p1p3p/6p2/5NP2/P1P1P3P/1CN4C1/9/R1BAKAB1R";
        try {
          assertEquals(
              "木质棋盘", expected, new Position(detector.recognize(wooden), true).fen().split(" ")[0]);
          assertEquals(
              "桌面分析棋盘",
              expected,
              new Position(detector.recognize(desktop), true).fen().split(" ")[0]);
        } finally {
          wooden.recycle();
          desktop.recycle();
          both.recycle();
        }
      }
      Bitmap blank = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888);
      blank.eraseColor(0xffffffff);
      try {
        detector.recognize(blank);
        fail("blank image");
      } catch (IllegalArgumentException expected) {
      } finally {
        blank.recycle();
      }
    }
  }

  public void testScreenshotWithArrowsAndSocialButtons() throws Exception {
    try (InputStream s = getInstrumentation().getContext().getAssets().open("tchess-v2-start.png");
        Detector detector = new Detector(target())) {
      Bitmap original = BitmapFactory.decodeStream(s);
      Bitmap screen = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888);
      try {
        android.graphics.Canvas c = new android.graphics.Canvas(screen);
        android.graphics.Paint p =
            new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        c.drawColor(0xff242327);
        c.drawBitmap(
            original,
            new android.graphics.Rect(0, 90, 597, 745),
            new android.graphics.Rect(90, 400, 985, 1390),
            p);
        p.setColor(0xff25b65f);
        p.setStrokeWidth(8);
        c.drawLine(250, 655, 250, 922, p);
        android.graphics.Path tip = new android.graphics.Path();
        tip.moveTo(250, 936);
        tip.lineTo(236, 907);
        tip.lineTo(264, 907);
        tip.close();
        c.drawPath(tip, p);
        p.setColor(0xff3d70e8);
        p.setStrokeWidth(7);
        c.drawLine(348, 746, 534, 938, p);
        p.setColor(0xffe73653);
        p.setTextSize(54);
        c.drawText("♥", 990, 845, p);
        c.drawText("♥", 410, 955, p);
        p.setColor(0xfff4f4f4);
        c.drawRoundRect(978, 1020, 1059, 1070, 14, 14, p);
        p.setColor(0xff353239);
        p.setTextSize(29);
        c.drawText("•••", 991, 1051, p);
        p.setColor(0xfff4f4f4);
        p.setTextSize(32);
        c.drawText("128", 985, 1111, p);
        assertEquals(Position.START, new Position(detector.recognize(screen), true).fen());
        Bitmap cleaned = OverlayFilter.withoutArrows(screen, 96);
        assertNotNull("long green arrow was detected", cleaned);
        try {
          assertTrue("stroke suppressed", cleaned.getPixel(250, 850) != screen.getPixel(250, 850));
          assertEquals("original screenshot kept", 0xff25b65f, screen.getPixel(250, 850));
        } finally {
          cleaned.recycle();
        }
      } finally {
        screen.recycle();
        original.recycle();
      }
    }
  }

  public void testCaptionedCoinOnMixedColourBoard() {
    Bitmap bitmap = Bitmap.createBitmap(560, 640, Bitmap.Config.ARGB_8888);
    try {
      Canvas canvas = new Canvas(bitmap);
      canvas.drawColor(0xff185e98);
      Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      int step = 56, left = 55, top = 50;
      Detector.Box grid =
          new Detector.Box('0', left + 4 * step, top + 4.5f * step, 8 * step, 9 * step, 1);
      Detector.Box[] candidates = new Detector.Box[90];
      char[][] cells = Position.empty();
      int[] squares = {3, 4, 20, 22, 35, 0, 54, 60, 62, 80};
      char[] pieces = {'k', 'a', 'r', 'c', 'p', 'R', 'P', 'P', 'P', 'c'};
      for (int j = 0; j < squares.length; j++) {
        int i = squares[j], x = left + i % 9 * step, y = top + i / 9 * step;
        cells[i / 9][i % 9] = pieces[j];
        candidates[i] = new Detector.Box(pieces[j], x, y, 46, 46, .94f);
        pen.setColor(Character.isUpperCase(pieces[j]) || i == 80 ? 0xfff5f3f1 : 0xff242033);
        canvas.drawCircle(x, y, 22, pen);
      }
      // A light toolbar on the right. The comment icon overlaps a real, light-faced red pawn.
      int x = left + 8 * step;
      pen.setColor(0xfffafafa);
      pen.setTextSize(17);
      for (int rank : new int[] {4, 6, 8}) {
        int y = top + rank * step;
        canvas.drawCircle(x, y, 22, pen);
        canvas.drawText("1", x - 4, y + 50, pen);
      }
      pen.setColor(0xff17354e);
      pen.setTextSize(19);
      canvas.drawText("币", x - 9, top + 8 * step + 6, pen);
      BitSet review = new BitSet(90);
      assertEquals(1, Detector.discardBadges(bitmap, grid, candidates, cells, review, new BitSet()));
      assertEquals(' ', cells[8][8]);
      assertTrue(review.get(80));
      for (int j = 0; j < squares.length - 1; j++)
        assertEquals(pieces[j], cells[squares[j] / 9][squares[j] % 9]);
    } finally {
      bitmap.recycle();
    }
  }

  public void testCaptionedBubbleOnGoldBoardKeepsCannonWithVisibleInk() {
    Bitmap bitmap = Bitmap.createBitmap(560, 640, Bitmap.Config.ARGB_8888);
    try {
      Canvas canvas = new Canvas(bitmap);
      canvas.drawColor(0xffddc897);
      Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      int step = 56, left = 55, top = 50;
      Detector.Box grid = new Detector.Box('0', left + 4 * step, top + 4.5f * step,
          8 * step, 9 * step, 1);
      Detector.Box[] boxes = new Detector.Box[90];
      char[][] cells = Position.empty();
      int cannon = 44, bubble = 80;
      // Three gold counters have no two-thirds majority among the five black detections.
      int[] squares = {4, 20, 22, 54, 60, 85, cannon, bubble};
      char[] labels = {'k', 'b', 'b', 'P', 'P', 'K', 'c', 'c'};
      for (int j = 0; j < squares.length; j++) {
        int i = squares[j], x = left + i % 9 * step, y = top + i / 9 * step;
        if (i == bubble) {
          x -= 10;
          y -= 12;
        }
        cells[i / 9][i % 9] = labels[j];
        boxes[i] = new Detector.Box(labels[j], x, y, 46, 46, .91f);
        pen.setColor(Character.isUpperCase(labels[j]) ? 0xffc38a64 : 0xffd8a965);
        if (i == cannon || i == bubble) pen.setColor(0xfff8f6f0);
        canvas.drawCircle(x, y, 22, pen);
        if (i == cannon || i == bubble) {
          pen.setColor(0xff242322);
          if (i == cannon) {
            pen.setTextSize(30);
            pen.setFakeBoldText(true);
            canvas.drawText("砲", x - 15, y + 10, pen);
            pen.setFakeBoldText(false);
          } else {
            for (int k = -1; k <= 1; k++) canvas.drawCircle(x + 9 * k, y, 2.5f, pen);
          }
          pen.setColor(0xfffafafa);
          pen.setTextSize(15);
          canvas.drawText("6", x - 4, y + 48, pen);
        }
      }
      OverlayFilter.Pixels pixels = new OverlayFilter.Pixels(bitmap);
      assertTrue("count below real cannon", OverlayFilter.hasCountBelow(pixels, boxes[cannon], grid));
      assertFalse("cannon ink remains visible", OverlayFilter.solidWhiteFace(pixels, boxes[cannon]));
      assertFalse("isolated bubble", OverlayFilter.socialButtons(pixels, grid).get(bubble));
      assertTrue("three dots in bubble", OverlayFilter.hasEllipsis(pixels, boxes[bubble]));
      assertFalse("cannon lettering", OverlayFilter.hasEllipsis(pixels, boxes[cannon]));
      assertTrue("count below bubble", OverlayFilter.hasCountBelow(pixels, boxes[bubble], grid));
      assertTrue("bubble has solid white fill", OverlayFilter.solidWhiteFace(pixels, boxes[bubble]));
      BitSet review = new BitSet(90);
      assertEquals(1, Detector.discardBadges(bitmap, grid, boxes, cells, review, new BitSet()));
      assertEquals(' ', cells[8][8]);
      assertTrue(review.get(bubble));
      assertEquals('c', cells[4][8]);
    } finally {
      bitmap.recycle();
    }
  }

  public void testBundledWeightsRespectExplicitEvalFile() throws Exception {
    Context ctx = target();
    Engine.Config defaults = new Engine.Config("皮卡鱼", "", "uci", "", 1, 16, 1);
    assertEquals(BuildConfig.BUNDLED_PIKAFISH, defaults.usesBundledWeights());
    if (BuildConfig.BUNDLED_PIKAFISH) assertFalse(defaults.needsWeights(ctx));
    File custom = File.createTempFile("custom-", ".nnue", ctx.getCacheDir());
    try {
      String options = "EvalFile=unused.nnue\n eVaLfIlE = " + custom.getAbsolutePath();
      Engine.Config selected = new Engine.Config("皮卡鱼", "", "uci", options, 1, 16, 1);
      assertFalse(selected.usesBundledWeights());
      assertEquals(custom, selected.builtinWeights(ctx));
      assertTrue(selected.needsWeights(ctx));
      Files.write(custom.toPath(), new byte[] {1});
      assertFalse(selected.needsWeights(ctx));
      Engine.Config external = new Engine.Config("外部", "/other", "uci", "", 1, 16, 1);
      assertFalse(external.usesBundledWeights());
      assertFalse(external.needsWeights(ctx));
    } finally {
      custom.delete();
    }
  }

  public void testBundledWeightsRepairAndReuse() throws Exception {
    if (!BuildConfig.BUNDLED_PIKAFISH) return;
    Context ctx = target();
    File file = File.createTempFile("bundled-", ".nnue", ctx.getCacheDir());
    try {
      Files.write(file.toPath(), new byte[] {1, 2, 3});
      Engine.prepareBundledWeights(ctx, file);
      assertEquals(50706378L, file.length());
      Engine.verifyBuiltinWeights(ctx, file);
      long modified = file.lastModified();
      Engine.prepareBundledWeights(ctx, file);
      assertEquals(modified, file.lastModified());
      Files.write(file.toPath(), new byte[] {0});
      Engine.prepareBundledWeights(ctx, file);
      assertEquals(50706378L, file.length());
    } finally {
      file.delete();
    }
  }

  public void testEngineAndStaleSearch() throws Exception {
    Engine engine = new Engine(target());
    String options = new Preferences(target()).engine("builtin").options;
    Engine.Config cfg = new Engine.Config("皮卡鱼", "", "uci", options, 1, 16, 2);
    CountDownLatch first = new CountDownLatch(1), best = new CountDownLatch(1);
    AtomicReference<String> failure = new AtomicReference<>(), move = new AtomicReference<>();
    try {
      engine.submit(
          cfg,
          Position.START,
          "",
          "infinite",
          "",
          new Engine.Listener() {
            public void info(Engine.Info i) {
              if (!i.pv.isEmpty()) first.countDown();
            }

            public void best(String m) {
              failure.set("过期局面的 bestmove");
            }

            public void error(String s) {
              failure.set(s);
              first.countDown();
            }
          });
      assertTrue(first.await(25, TimeUnit.SECONDS));
      engine.submit(
          cfg,
          Position.START,
          "h2e2",
          "depth 6",
          "",
          new Engine.Listener() {
            public void best(String m) {
              move.set(m);
              best.countDown();
            }

            public void error(String s) {
              failure.set(s);
              best.countDown();
            }
          });
      assertTrue(best.await(25, TimeUnit.SECONDS));
      assertNull(failure.get());
      assertTrue(
          "合法黑方应着：" + move.get(), Position.parse(Position.START).after("h2e2").legal(move.get()));
    } finally {
      engine.close();
    }
  }

  public void testImportExternalAndroidBinary() throws Exception {
    if (!android.os.Build.SUPPORTED_ABIS[0].equals("x86_64")) return;
    EnginePacks.PackageFile pack;
    try (InputStream in =
        getInstrumentation().getContext().getAssets().open("ucci-fixture-x86_64")) {
      pack = EnginePacks.build(target(), in, "UCCI 兼容测试", "ucci");
    }
    assertTrue(pack.apk.length() > 1000);
    android.content.pm.PackageInfo meta =
        target().getPackageManager().getPackageArchiveInfo(pack.apk.getPath(), 0);
    assertNotNull(meta);
    assertEquals(target().getPackageName() + ".engines", meta.packageName);
    assertEquals(EnginePacks.PACKAGE, meta.packageName);
    try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(pack.apk)) {
      assertNotNull(zip.getEntry("assets/engines.json"));
      File flag = new File(target().getCacheDir(), "test-install-engine");
      if (flag.exists()) verifyInstalledEngine(pack);
    } finally {
      pack.apk.delete();
    }
  }

  private void verifyInstalledEngine(EnginePacks.PackageFile pack) throws Exception {
    File ready = new File(target().getCacheDir(), "test-engine-install.apk");
    File pending = File.createTempFile("package-test-", ".tmp", target().getCacheDir());
    Files.copy(
        pack.apk.toPath(), pending.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    Records.replace(pending, ready);
    Preferences prefs = new Preferences(target());
    String previous = prefs.text("engineId", "builtin");
    List<String> ids = prefs.list("engineIds");
    Engine engine = new Engine(target());
    try {
      long until = android.os.SystemClock.elapsedRealtime() + 70000;
      while (true) {
        try {
          EnginePacks.register(target(), prefs, pack.id);
          break;
        } catch (IOException missing) {
          if (android.os.SystemClock.elapsedRealtime() > until) throw missing;
          Thread.sleep(200);
        }
      }
      assertEquals("ucci", prefs.engine().protocol);
      assertTrue(new File(prefs.engine().path).canExecute());
      CountDownLatch done = new CountDownLatch(1);
      AtomicReference<String> result = new AtomicReference<>();
      engine.submit(
          prefs.engine(),
          Position.START,
          "",
          "depth 1",
          "",
          new Engine.Listener() {
            public void best(String move) {
              result.set(move);
              done.countDown();
            }

            public void error(String error) {
              result.set(error);
              done.countDown();
            }
          });
      assertTrue(done.await(15, TimeUnit.SECONDS));
      assertEquals("h2e2", result.get());
    } finally {
      engine.close();
      prefs.set("engineId", previous);
      prefs.saveList("engineIds", ids);
      ready.delete();
    }
  }

  public void testLocalBookAdapters() throws Exception {
    Position p = Position.parse(Position.START);
    for (String type : new String[] {"pfBook", "obk", "xqb"}) {
      File file = File.createTempFile("book-", "." + type, target().getCacheDir());
      long key = ZobristUtils.getZobristFromBoard(p.cells, p.red, false);
      try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
        if (type.equals("xqb")) {
          db.execSQL(
              "CREATE TABLE book (Id INTEGER,Key BLOB,Move INTEGER,Score INTEGER,Win INTEGER,Draw"
                  + " INTEGER,Lost INTEGER,Valid INTEGER,Memo TEXT)");
          // Precomputed TCHESS XQB key for the initial position, filled by fixture generator.
          db.execSQL("INSERT INTO book VALUES (1,X'" + BOOK_KEY + "',0x7774,47,8,2,0,1,'炮二平五')");
        } else {
          String table = type.equals("obk") ? "bhobk" : "pfBook";
          db.execSQL(
              "CREATE TABLE "
                  + table
                  + " (id INTEGER PRIMARY KEY,vkey,vmove INTEGER,vscore INTEGER,vwin INTEGER,vdraw"
                  + " INTEGER,vlost INTEGER,vvalid INTEGER,vmemo TEXT,vindex INTEGER)");
          db.execSQL("CREATE INDEX moves_by_key ON " + table + "(vkey)");
          Object storage = key;
          if (type.equals("obk") && key < 0) storage = Double.longBitsToDouble(key);
          db.execSQL(
              "INSERT INTO " + table + " VALUES (1,?,0xaaA7,47,8,2,0,1,'走中炮',0)",
              new Object[] {storage});
        }
      }
      try (OpenBook b = Books.open(file)) {
        List<BookData> rows = b.get(p.cells, p.red);
        assertFalse(type + " empty", rows.isEmpty());
        assertTrue(
            type + " cannon",
            rows.stream().anyMatch(x -> x.getMove().equals("h2e2") && x.getScore() == 47));
      } finally {
        file.delete();
      }
    }
  }

  private static final String BOOK_KEY = "ceb7cef37ac801e079f7df7df00002ebaebaeb02c004653a56939440";

  public void testXqbColumnCaseAndEnabledMoves() throws Exception {
    Position start = Position.parse(Position.START);
    // XQB normalizes either central cannon opening to the same black-to-move key.
    String replyKey = "ceb7cef37ac801e3c1f7df7df00002ebaebaeb02c004653a56939440";
    for (String schema :
        new String[] {
          "book (id INTEGER PRIMARY KEY, key BLOB, move INTEGER, score INTEGER, win INTEGER,"
              + " draw INTEGER, lost INTEGER, valid INTEGER, memo TEXT)",
          "Book (ID INTEGER PRIMARY KEY, Key BLOB, MOVE INTEGER, ScOrE INTEGER, Win INTEGER,"
              + " DRAW INTEGER, Lost INTEGER, VALID INTEGER, Memo TEXT)"
        }) {
      File file = File.createTempFile("book-case-", ".xqb", target().getCacheDir());
      try {
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
          db.execSQL("CREATE TABLE " + schema);
          db.execSQL("CREATE INDEX idxkey ON book(key)");
          db.execSQL("INSERT INTO book VALUES (1,X'" + BOOK_KEY + "',0x7774,5,0,0,0,1,NULL)");
          db.execSQL("INSERT INTO book VALUES (2,X'" + BOOK_KEY + "',0x7174,99,8,3,1,0,'禁用')");
          db.execSQL("INSERT INTO book VALUES (3,X'" + replyKey + "',0x9776,7,8,3,1,1,'跳马')");
        }
        try (OpenBook book = Books.open(file)) {
          List<BookData> rows = book.get(start.cells, start.red);
          assertEquals(1, rows.size());
          BookData first = rows.get(0);
          assertEquals("h2e2", first.getMove());
          assertTrue(start.legal(first.getMove()));
          assertEquals(Integer.valueOf(5), first.getScore());
          assertEquals(0d, first.getWinRate(), 0d);
          assertNull(first.getNote());
          assertEquals(file.getName(), first.getSource());
          for (String move : new String[] {"h2e2", "b2e2"}) {
            Position black = start.after(move);
            rows = book.get(black.cells, black.red);
            assertEquals(1, rows.size());
            BookData reply = rows.get(0);
            assertEquals(move.equals("h2e2") ? "h9g7" : "b9c7", reply.getMove());
            assertTrue(black.legal(reply.getMove()));
            assertEquals(79.16, reply.getWinRate(), .0001);
            assertEquals("跳马", reply.getNote());
          }
        }
      } finally {
        SQLiteDatabase.deleteDatabase(file);
      }
    }
  }

  public void testDeleteOnlyOneOfTwoSameNamedBookCopies() throws Exception {
    Books books = new Books(target(), new Preferences(target()));
    String first = UUID.randomUUID() + "/same.xqb", second = UUID.randomUUID() + "/same.xqb";
    File a = new File(books.folder, first), b = new File(books.folder, second);
    try {
      for (File copy : new File[] {a, b}) {
        assertTrue(copy.getParentFile().mkdir());
        assertTrue(copy.createNewFile());
      }
      books.deleteCopy(second);
      assertFalse(b.exists());
      assertFalse(b.getParentFile().exists());
      books.deleteCopy(second); // A missing copy should still be removable from the list.
      assertTrue(a.isFile());
    } finally {
      for (File copy : new File[] {a, b}) {
        copy.delete();
        copy.getParentFile().delete();
      }
    }
  }

  public void testCloudProtocolAndNoNetworkDefault() throws Exception {
    Context ctx = target();
    Preferences prefs = new Preferences(ctx);
    boolean old = prefs.flag("cloud", false);
    String addr = prefs.text("cloudUrl", Books.DEFAULT_CLOUD);
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      Thread reply =
          new Thread(
              () -> {
                try (Socket s = server.accept()) {
                  BufferedReader r =
                      new BufferedReader(
                          new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                  String path = r.readLine();
                  if (!path.contains("action=queryall&board=")) return;
                  String row = "move:h2e2,score:42,winrate:57.5,note:W";
                  s.getOutputStream()
                      .write(
                          ("HTTP/1.1 200 OK\r\nContent-Length: "
                                  + row.length()
                                  + "\r\nConnection: close\r\n\r\n"
                                  + row)
                              .getBytes(StandardCharsets.US_ASCII));
                } catch (Exception ignored) {
                }
              });
      reply.start();
      prefs.set("cloud", true);
      prefs.set("cloudUrl", "http://127.0.0.1:" + server.getLocalPort() + "/book");
      Books.Result result = new Books(ctx, prefs).query(Position.parse(Position.START), 0);
      assertTrue(result.errors.toString(), result.errors.isEmpty());
      assertEquals("h2e2", result.rows.get(0).getMove());
    } finally {
      prefs.set("cloud", old);
      prefs.set("cloudUrl", addr);
    }
  }
}
