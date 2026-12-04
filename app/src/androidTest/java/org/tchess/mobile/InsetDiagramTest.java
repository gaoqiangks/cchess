package org.tchess.mobile;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.test.InstrumentationTestCase;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.tchess.mobile.Detector.Box;

public class InsetDiagramTest extends InstrumentationTestCase {
  private static List<Box> outline(Box grid) {
    return Arrays.asList(grid, square(grid, 28, 'p'), square(grid, 57, 'P'));
  }

  private static Box square(Box grid, int cell, char piece) {
    float dx = grid.w / 8, dy = grid.h / 9;
    return new Box(
        piece,
        grid.cx + (cell % 9 - 4) * dx,
        grid.cy + (cell / 9 - 4.5f) * dy,
        dx * .82f,
        dy * .82f,
        .95f);
  }

  private static final class Fixture implements InsetDiagram.Reader {
    final Box diagram = new Box('0', 370, 896, 144, 162, .96f);
    final Bitmap image = Bitmap.createBitmap(512, 1024, Bitmap.Config.ARGB_8888);
    final List<Box> fine;
    final boolean second;
    int detailReads;

    Fixture(boolean generals, boolean second) {
      this.second = second;
      fine =
          Arrays.asList(
              diagram,
              square(diagram, 4, 'k'),
              square(diagram, 85, generals ? 'K' : 'N'),
              square(diagram, 28, 'p'),
              square(diagram, 57, 'P'));
    }

    public List<Box> detect(Rect source) {
      if (source.width() < image.getWidth()) {
        detailReads++;
        assertTrue(
            source.contains(
                (int) (diagram.cx - diagram.w / 2), (int) (diagram.cy - diagram.h / 2)));
        assertTrue(
            source.contains(
                (int) (diagram.cx + diagram.w / 2), (int) (diagram.cy + diagram.h / 2)));
        return fine;
      }
      if (source.bottom == image.getHeight()) return outline(diagram);
      if (second && source.top == 0) return outline(new Box('0', 125, 140, 144, 162, .97f));
      return Collections.emptyList();
    }
  }

  public void testReadsSmallDiagramAtSourceResolution() throws Exception {
    Fixture f = new Fixture(true, false);
    try {
      assertEquals(f.fine, InsetDiagram.find(f.image, f));
      assertEquals(1, f.detailReads);
    } finally {
      f.image.recycle();
    }
  }

  public void testWeakInsetRequiresOpposingGenerals() throws Exception {
    Fixture f = new Fixture(false, false);
    try {
      assertNull(InsetDiagram.find(f.image, f));
      assertEquals(1, f.detailReads);
    } finally {
      f.image.recycle();
    }
  }

  public void testSeparateInsetCandidatesRequireCrop() throws Exception {
    Fixture f = new Fixture(true, true);
    try {
      InsetDiagram.find(f.image, f);
      fail("Expected a crop request");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage().contains("多个棋盘"));
    } finally {
      f.image.recycle();
    }
  }
}
