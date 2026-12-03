package org.tchess.mobile;

import android.graphics.*;
import java.util.HashMap;

/** Original board material and turned wooden pieces, shared by the board and its palette. */
final class WoodBoard {
  private static Bitmap grain;
  private static final HashMap<Character, Bitmap> pieces = new HashMap<>();

  private static int hash(int x, int y) {
    int n = x * 0x1f123bb5 + y * 0x35a1c9cb + 81763;
    n = (n ^ (n >>> 16)) * 0x45d9f3b;
    return (n ^ (n >>> 16)) & 255;
  }

  private static double noise(double x, double y) {
    int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
    double a = x - ix, b = y - iy;
    a = a * a * (3 - 2 * a);
    b = b * b * (3 - 2 * b);
    return ((1 - b) * ((1 - a) * hash(ix, iy) + a * hash(ix + 1, iy))
            + b * ((1 - a) * hash(ix, iy + 1) + a * hash(ix + 1, iy + 1)))
        / 255.0;
  }

  private static Bitmap wood() {
    if (grain != null) return grain;
    int w = 384, h = 448;
    int[] px = new int[w * h];
    for (int y = 0; y < h; y++)
      for (int x = 0; x < w; x++) {
        double warp = 7 * noise(x * .014, y * .006) + 3.8 * Math.sin(y * .013 + x * .022);
        double u = x + warp, broad = noise(u * .029, y * .003), fine = noise(u * .42, y * .024);
        double pore =
            Math.pow(.5 + .5 * Math.sin(u * .52 + 5.8 * broad + noise(u * .075, y * .009) * 4), 7);
        double shade =
            (broad - .5) * 15 + (fine - .5) * 8 - 4 * pore + (hash(x, y) / 255.0 - .5) * 2.5;
        px[y * w + x] = Color.rgb((int) (230 + shade), (int) (198 + shade), (int) (153 + shade));
      }
    grain = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    return grain;
  }

  static void drawSurface(Canvas c, RectF area, float step, Paint p) {
    float edge = step * .15f, corner = step * .20f;
    p.setStyle(Paint.Style.FILL);
    p.setColor(Color.WHITE);
    p.setShader(
        new LinearGradient(
            area.left,
            area.top,
            area.right,
            area.bottom,
            new int[] {0xffeed2a6, 0xffba8e62, 0xff805637},
            null,
            Shader.TileMode.CLAMP));
    c.drawRoundRect(area, corner, corner, p);
    p.setShader(null);
    RectF inner = new RectF(area);
    inner.inset(edge * .64f, edge * .64f);
    Path clip = new Path();
    clip.addRoundRect(inner, corner * .7f, corner * .7f, Path.Direction.CW);
    c.save();
    c.clipPath(clip);
    c.drawBitmap(wood(), null, inner, p);
    c.restore();
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(Math.max(1, step * .012f));
    p.setColor(0x77734e31);
    c.drawRoundRect(inner, corner * .7f, corner * .7f, p);
    p.setStyle(Paint.Style.FILL);
  }

  static Bitmap piece(char man, Typeface font) {
    Bitmap old = pieces.get(man);
    if (old != null) return old;
    Bitmap bmp = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(bmp);
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    p.setShader(
        new LinearGradient(
            42,
            8,
            96,
            142,
            new int[] {0xfffce5b8, 0xffd2a572, 0xff996d42, 0xff785137},
            new float[] {0, .57f, .85f, 1},
            Shader.TileMode.CLAMP));
    c.drawOval(3, 7, 141, 142, p);
    p.setShader(null);
    p.setShader(
        new RadialGradient(
            53,
            44,
            98,
            new int[] {0xffffebc6, 0xfff0d4a6, 0xffdcba89},
            new float[] {0, .65f, 1},
            Shader.TileMode.CLAMP));
    c.drawOval(4, 2, 140, 133, p);
    p.setShader(null);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(1.8f);
    p.setColor(0xfffbe4bc);
    c.drawOval(5, 3, 139, 132, p);
    p.setStrokeWidth(2.6f);
    p.setColor(0xffac8254);
    c.drawOval(13, 11, 131, 125, p);
    p.setStrokeWidth(1.4f);
    p.setColor(0xffffebc6);
    c.drawOval(15, 13, 129, 124, p);
    p.setStyle(Paint.Style.FILL);
    p.setTextAlign(Paint.Align.CENTER);
    p.setTypeface(font);
    p.setTextSize(103);
    p.setFakeBoldText(true);
    char mark = "帥仕相馬車炮兵將士象馬車砲卒".charAt(Position.PIECES.indexOf(man));
    String glyph = String.valueOf(mark);
    Rect ink = new Rect();
    p.getTextBounds(glyph, 0, 1, ink);
    float baseline = 66 - (ink.top + ink.bottom) / 2f;
    p.setColor(0xfffce7c0);
    c.drawText(glyph, 72, baseline + 1.8f, p);
    p.setColor(Character.isUpperCase(man) ? 0xffa42b20 : 0xff2c2922);
    c.drawText(glyph, 72, baseline, p);
    pieces.put(man, bmp);
    return bmp;
  }
}
