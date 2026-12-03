package org.tchess.mobile;

import android.content.Context;
import android.graphics.*;
import android.util.LruCache;
import java.io.*;
import java.util.*;

/** Materials shared by the live board, editor palette, and appearance thumbnails. */
final class ThemeArt {
  private static final String[] BOARDS = {"榉木", "胡桃木", "青玉", "宣纸", "黛蓝描金", "素木", "红黑"};
  private static final String[] MEN = {"榉木", "白瓷", "乌木朱漆", "玛瑙翡翠", "古铜", "素木", "原版默认", "红黑"};
  private static final LruCache<String, Bitmap> cache =
      new LruCache<String, Bitmap>(24 << 20) {
        protected int sizeOf(String key, Bitmap bmp) {
          return bmp.getAllocationByteCount();
        }
      };
  final Typeface kai, desktop;
  final Context context;

  ThemeArt(Context ctx) {
    context = ctx.getApplicationContext();
    kai = Typeface.createFromAsset(context.getAssets(), "font/board-kai.ttf");
    desktop = Typeface.createFromAsset(context.getAssets(), "font/chessman.ttf");
  }

  static String selected(Preferences prefs, boolean board) {
    String style = prefs.text(board ? "boardStyle" : "pieceStyle", prefs.text("skin", "榉木"));
    return board && style.equals("原版默认") ? "素木" : style;
  }

  static List<String> choices(Context ctx, boolean board) {
    List<String> names = new ArrayList<>(Arrays.asList(board ? BOARDS : MEN));
    File[] custom = new File(ctx.getFilesDir(), "skins").listFiles(File::isDirectory);
    if (custom != null) {
      Arrays.sort(custom);
      for (File dir : custom) {
        if (new File(dir, board ? "board.png" : "rk.png").isFile()) names.add(dir.getName());
      }
    }
    return names;
  }

  enum Surface {
    WALNUT("胡桃木", 0xff774729, 0xff492b21, 0xffe7c79a, 0xffd8ae7d),
    JADE("青玉", 0xffc0ddc9, 0xff82b6a3, 0xff426f61, 0xff426e61),
    PAPER("宣纸", 0xfff5edda, 0xffe5d7ba, 0xff605448, 0xff746653),
    INDIGO("黛蓝描金", 0xff344c61, 0xff1d2d40, 0xffe9c88d, 0xffddc9a9);
    final String label;
    final int light, dark, grid, ink;

    Surface(String label, int light, int dark, int grid, int ink) {
      this.label = label;
      this.light = light;
      this.dark = dark;
      this.grid = grid;
      this.ink = ink;
    }

    static Surface find(String label) {
      for (Surface m : values()) if (m.label.equals(label)) return m;
      return null;
    }
  }

  private static int mix(int a, int b, double t) {
    t = Math.max(0, Math.min(1, t));
    return Color.rgb(
        (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
        (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
        (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
  }

  private static Bitmap material(Surface s) {
    String key = "texture:" + s.name();
    Bitmap bmp = cache.get(key);
    if (bmp != null) return bmp;
    int w = 320, h = 360;
    int[] px = new int[w * h];
    Random random = new Random(56431);
    for (int y = 0; y < h; y++)
      for (int x = 0; x < w; x++) {
        double t = .16 + .33 * (x / (double) w) + .22 * (y / (double) h),
            grain = random.nextDouble() - .5;
        switch (s) {
          case WALNUT:
            double stripe =
                x + .09 * y + 4 * Math.sin(.021 * y + .017 * x) + 2 * Math.sin(.047 * y);
            t += .12 * Math.sin(.13 * stripe) + .065 * Math.sin(stripe * 1.28) + .08 * grain;
            break;
          case JADE:
            double vein = Math.sin(x * .024 + y * .052 + 1.7 * Math.sin(x * .026 - y * .015));
            t += .085 * vein - .085 * Math.pow(Math.abs(vein), 18) + .045 * grain;
            break;
          case PAPER:
            t += .19 * grain + .034 * Math.sin(.22 * x + .1 * y);
            break;
          case INDIGO:
            t += .055 * (x % 3 == 0 ? 1 : 0) + .045 * (y % 3 == 0 ? 1 : 0) + .03 * grain;
            break;
        }
        px[y * w + x] = mix(s.light, s.dark, t);
      }
    bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    cache.put(key, bmp);
    return bmp;
  }

  static void surface(Canvas canvas, RectF area, float step, Paint p, Surface s) {
    p.setStyle(Paint.Style.FILL);
    p.setColor(s.dark);
    float corner = step * .15f;
    canvas.drawRoundRect(area, corner, corner, p);
    RectF inner = new RectF(area);
    inner.inset(step * .08f, step * .08f);
    Path clip = new Path();
    clip.addRoundRect(inner, corner, corner, Path.Direction.CW);
    canvas.save();
    canvas.clipPath(clip);
    p.setColor(Color.WHITE);
    canvas.drawBitmap(material(s), null, inner, p);
    canvas.restore();
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(Math.max(1, step * .017f));
    p.setColor(mix(s.grid, s.light, .25));
    canvas.drawRoundRect(inner, corner, corner, p);
    p.setStyle(Paint.Style.FILL);
  }

  private boolean isRaster(String style) {
    return "红黑".equals(style) || style.startsWith("自定义-");
  }

  private InputStream open(String style, String file) throws IOException {
    return style.equals("红黑")
        ? context.getAssets().open("skins/红黑/" + file + ".png")
        : new FileInputStream(
            new File(new File(context.getFilesDir(), "skins/" + style), file + ".png"));
  }

  private Bitmap raster(String style, String file, int limit) {
    String key = style + "/" + file;
    Bitmap old = cache.get(key);
    if (old != null) return old;
    if (!isRaster(style)) return null;
    BitmapFactory.Options opt = new BitmapFactory.Options();
    opt.inJustDecodeBounds = true;
    try (InputStream info = open(style, file)) {
      BitmapFactory.decodeStream(info, null, opt);
    } catch (IOException missing) {
      return null;
    }
    opt.inSampleSize = 1;
    while (Math.max(opt.outWidth, opt.outHeight) / opt.inSampleSize > limit * 2)
      opt.inSampleSize *= 2;
    opt.inJustDecodeBounds = false;
    try (InputStream pixels = open(style, file)) {
      Bitmap bmp = BitmapFactory.decodeStream(pixels, null, opt);
      if (bmp != null) cache.put(key, bmp);
      return bmp;
    } catch (IOException missing) {
      return null;
    }
  }

  Bitmap boardImage(String style) {
    return isRaster(style) ? raster(style, "board", 1536) : null;
  }

  enum Disc {
    PORCELAIN(
        "白瓷",
        new int[] {0xfffffff8, 0xffd9ddcf, 0xff788988, 0xff9e322f, 0xff875454},
        new int[] {0xfff5fcfb, 0xffd5e1e1, 0xff718a8e, 0xff243e4a, 0xff466c79}),
    LACQUER(
        "乌木朱漆",
        new int[] {0xffb95644, 0xff943429, 0xff50221f, 0xffffe4b1, 0xffdfb478},
        new int[] {0xff464a46, 0xff262c2b, 0xff131719, 0xfff6e7bf, 0xffb2a17c}),
    STONE(
        "玛瑙翡翠",
        new int[] {0xffffd4b8, 0xffd8806e, 0xff95594c, 0xff742a26, 0xffae6653},
        new int[] {0xffc7e8cd, 0xff83b8a3, 0xff467362, 0xff204c40, 0xff527c68}),
    BRONZE(
        "古铜",
        new int[] {0xfff0d99a, 0xffbf995b, 0xff78603d, 0xff832922, 0xff926d42},
        new int[] {0xffe0c18d, 0xffb18b57, 0xff766244, 0xff352e28, 0xff836940});
    final String name;
    final int[] red, black;

    Disc(String name, int[] red, int[] black) {
      this.name = name;
      this.red = red;
      this.black = black;
    }

    static Disc find(String label) {
      for (Disc d : values()) if (d.name.equals(label)) return d;
      return null;
    }
  }

  Bitmap piece(String style, char man) {
    if (style.equals("榉木")) return WoodBoard.piece(man, kai);
    String key = "piece:" + style + ":" + man;
    Bitmap result = cache.get(key);
    if (result != null) return result;
    boolean red = Character.isUpperCase(man);
    if (isRaster(style))
      result = raster(style, (red ? "r" : "b") + Character.toLowerCase(man), 192);
    if (result == null) {
      result = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888);
      Canvas c = new Canvas(result);
      Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
      Disc disc = Disc.find(style);
      String glyph;
      if (disc != null) {
        int[] colors = red ? disc.red : disc.black;
        p.setColor(colors[2]);
        c.drawOval(3, 8, 141, 142, p);
        p.setColor(Color.WHITE);
        p.setShader(
            new RadialGradient(
                47,
                33,
                117,
                new int[] {colors[0], colors[1], colors[2]},
                new float[] {0, .78f, 1},
                Shader.TileMode.CLAMP));
        c.drawOval(3, 2, 141, 136, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(colors[4]);
        p.setStrokeWidth(disc == Disc.BRONZE ? 4 : 2);
        c.drawOval(11, 10, 133, 128, p);
        if (disc != Disc.STONE) {
          p.setStrokeWidth(1);
          c.drawOval(15, 14, 129, 124, p);
        }
        if (disc == Disc.BRONZE) {
          p.setStrokeWidth(1.2f);
          for (int i = 0; i < 40; i++) {
            c.save();
            c.rotate(i * 9, 72, 69);
            c.drawLine(72, 6, 72, 9, p);
            c.restore();
          }
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(colors[3]);
        p.setTypeface(kai);
        p.setFakeBoldText(true);
        p.setTextSize(97);
        glyph = String.valueOf("帥仕相馬車炮兵將士象馬車砲卒".charAt(Position.PIECES.indexOf(man)));
      } else {
        boolean classic = style.equals("原版默认");
        int ink = red ? 0xffae382e : classic ? 0xff167b7f : 0xff27382f;
        p.setColor(classic ? ink : 0xff865d39);
        c.drawCircle(72, 72, 71, p);
        p.setColor(classic ? 0xfffafaf7 : 0xffffedcb);
        c.drawCircle(72, 72, 66, p);
        p.setColor(ink);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        c.drawCircle(72, 72, 60, p);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(classic ? desktop : Typeface.create("serif", Typeface.BOLD));
        p.setTextSize(91);
        glyph =
            classic
                ? com.sojourners.chess.util.XiangqiUtils.map.get(man)
                : String.valueOf("帥仕相傌俥炮兵將士象馬車砲卒".charAt(Position.PIECES.indexOf(man)));
      }
      p.setTextAlign(Paint.Align.CENTER);
      Rect bounds = new Rect();
      p.getTextBounds(glyph, 0, glyph.length(), bounds);
      c.drawText(glyph, 72, (disc == null ? 72 : 68) - (bounds.top + bounds.bottom) / 2f, p);
    }
    cache.put(key, result);
    return result;
  }
}
