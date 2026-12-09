package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.test.InstrumentationTestCase;
import java.util.Arrays;
import java.util.BitSet;

public class OverlayGlyphsTest extends InstrumentationTestCase {
  private static final int STEP = 80, EDGE = 50, TARGET = 6 * 9 + 8;
  private Bitmap image;
  private Canvas canvas;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Detector.Box[] boxes = new Detector.Box[90];
  private final char[][] cells = new char[10][9];
  private final BitSet controls = new BitSet(), review = new BitSet();
  private final Detector.Box grid =
      new Detector.Box('0', EDGE + 4 * STEP, EDGE + 4.5f * STEP, 8 * STEP, 9 * STEP, 1f);

  @Override protected void setUp() throws Exception {
    super.setUp();
    image = Bitmap.createBitmap(2 * EDGE + 8 * STEP, 2 * EDGE + 9 * STEP, Bitmap.Config.ARGB_8888);
    canvas = new Canvas(image);
    canvas.drawColor(Color.rgb(17, 94, 138));
    for (char[] row : cells) Arrays.fill(row, ' ');
    controls.set(TARGET);
    paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
    paint.setTextAlign(Paint.Align.CENTER);
    paint.setTextSize(51);
    recorded(54, 'P', "兵");
    recorded(56, 'P', "兵");
    recorded(58, 'P', "兵");
    recorded(81, 'R', "車");
  }

  @Override protected void tearDown() throws Exception {
    image.recycle();
    super.tearDown();
  }

  private void drawCounter(int index, String glyph) {
    int x = EDGE + (index % 9) * STEP, y = EDGE + (index / 9) * STEP;
    paint.setColor(Color.rgb(247, 240, 227));
    canvas.drawCircle(x, y, .45f * STEP, paint);
    paint.setColor(Color.rgb(192, 29, 22));
    canvas.drawText(glyph, x, y - (paint.ascent() + paint.descent()) / 2f, paint);
  }

  private void recorded(int index, char piece, String glyph) {
    drawCounter(index, glyph);
    cells[index / 9][index % 9] = piece;
    boxes[index] = new Detector.Box(piece, EDGE + index % 9 * STEP, EDGE + index / 9 * STEP,
        .9f * STEP, .9f * STEP, .98f);
  }

  private void badge(int opacity) {
    int x = EDGE + (TARGET % 9) * STEP, y = EDGE + (TARGET / 9) * STEP;
    paint.setColor(Color.argb(opacity, 255, 255, 255));
    canvas.drawCircle(x, y, .43f * STEP, paint);
    paint.setColor(Color.GRAY);
    for (int offset = -10; offset <= 10; offset += 10) canvas.drawCircle(x + offset, y - 10, 2, paint);
  }

  public void testReadsVisibleInkAndKeepsCellMarkedForReview() {
    drawCounter(TARGET, "兵");
    badge(195);
    assertEquals(1, recover());
    assertEquals('P', cells[6][8]);
    assertTrue(review.get(TARGET));
  }

  public void testOpaqueControlProvidesNoEvidence() {
    drawCounter(TARGET, "兵");
    badge(255);
    assertEquals(0, recover());
    assertEquals(' ', cells[6][8]);
  }

  public void testPreservesOccupiedCell() {
    recorded(TARGET, 'N', "馬");
    badge(180);
    assertEquals(0, recover());
    assertEquals('N', cells[6][8]);
  }

  public void testDarkCaptionPreservesRedStrokesOnBothSides() {
    Detector.Box face = new Detector.Box('k', 130, 130, 72, 72, .96f);
    paint.setColor(Color.WHITE);
    canvas.drawCircle(130, 130, 35, paint);
    paint.setColor(Color.rgb(150, 15, 15));
    canvas.drawRect(114, 121, 145, 126, paint);
    canvas.drawRect(125, 114, 130, 144, paint);
    paint.setColor(Color.argb(160, 0, 0, 0));
    canvas.drawRect(130, 90, 230, 175, paint);
    Bitmap ink = OverlayFilter.redInkFace(image, face);
    assertNotNull(ink);
    try {
      assertTrue(Color.green(ink.getPixel(118, 123)) < 40);
      assertTrue(Color.green(ink.getPixel(140, 123)) < 40);
      assertTrue(Color.green(ink.getPixel(140, 137)) > 200);
      assertEquals(image.getPixel(162, 130), ink.getPixel(162, 130));
    } finally {
      ink.recycle();
    }
  }

  public void testBlackCounterAndSolidRedButtonDoNotSupplyRedInk() {
    Detector.Box face = new Detector.Box('k', 130, 130, 72, 72, .96f);
    paint.setColor(Color.BLACK);
    canvas.drawCircle(130, 130, 35, paint);
    paint.setColor(Color.WHITE);
    canvas.drawText("將", 130, 147, paint);
    assertNull(OverlayFilter.redInkFace(image, face));
    paint.setColor(Color.RED);
    canvas.drawCircle(130, 130, 35, paint);
    paint.setColor(Color.WHITE);
    canvas.drawRect(123, 128, 137, 132, paint);
    assertNull(OverlayFilter.redInkFace(image, face));
  }

  private int recover() {
    return OverlayGlyphs.recover(new OverlayFilter.Pixels(image), grid, boxes, cells, controls, review);
  }
}
