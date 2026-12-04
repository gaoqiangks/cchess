package org.tchess.mobile;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Image-local evidence adapted from the MIT-licensed RakuXQ ONNX provider. */
final class RakuXqPhotoEvidence {
  private static final int GRID_SIZE = 90, WIDTH = 450, HEIGHT = 500;
  private static final int PATCH = 37, RADIUS = 18, GLYPH = 32, BINS = 192;
  private static final float RELIABLE = .85f, TARGET = .75f;
  private static final int[] SATURATION = hsvDivisionTable(255);
  private static final int[] HUE = hsvDivisionTable(30);

  private final int[] pixels;
  private final float[][] glyphs = new float[GRID_SIZE][];
  private final int[][] camp = new int[GRID_SIZE][], occupancy = new int[GRID_SIZE][];
  private int[] gray, hsv;

  private RakuXqPhotoEvidence(int[] pixels) {
    this.pixels = pixels;
  }

  static void refine(int[] warped, char[] raw, float[] confidence, float[] margins,
                     boolean[] visible, char[] symbols, float[] effective) {
    RakuXqPhotoEvidence evidence = new RakuXqPhotoEvidence(warped);
    evidence.correctKnownPieces(raw, confidence, visible, symbols, effective);
    evidence.confirmWeakPieces(confidence, margins, visible, symbols, effective);
    evidence.confirmWeakEmpty(raw, confidence, margins, visible, symbols, effective);
  }

  private static boolean piece(char symbol) {
    return symbol != '.' && symbol != 'x';
  }

  private static boolean king(char symbol) {
    return symbol == 'K' || symbol == 'k';
  }

  private void correctKnownPieces(char[] raw, float[] confidence, boolean[] visible,
                                  char[] symbols, float[] effective) {
    for (int index = 0; index < GRID_SIZE; index++) {
      if (!visible[index] || !piece(raw[index]) || confidence[index] >= TARGET) continue;
      Match match = compareGlyph(index, raw, confidence, visible, true);
      if (match.symbol != raw[index] && match.similarity >= .72f && match.margin() >= .04f) {
        symbols[index] = match.symbol;
        effective[index] = match.similarity;
      }
    }
  }

  private void confirmWeakPieces(float[] confidence, float[] margins, boolean[] visible,
                                 char[] symbols, float[] effective) {
    int weak = 0, redKing = -1, blackKing = -1;
    for (int index = 0; index < GRID_SIZE; index++) {
      char symbol = symbols[index];
      if (symbol == 'K') {
        if (redKing != -1) return;
        redKing = index;
      } else if (symbol == 'k') {
        if (blackKing != -1) return;
        blackKing = index;
      } else if (visible[index] && piece(symbol)
          && confidence[index] >= .45f && confidence[index] < TARGET) {
        weak++;
      }
    }
    if (weak == 0 || redKing < 0 || blackKing < 0 || !visible[redKing] || !visible[blackKing]
        || confidence[redKing] < RELIABLE || confidence[blackKing] < RELIABLE) return;
    int[] red = histogram(redKing, false), black = histogram(blackKing, false);
    if (distance(red, black) < .20) return;

    char[] candidates = symbols.clone();
    float[] strengths = effective.clone();
    for (int index = 0; index < GRID_SIZE; index++) {
      char symbol = symbols[index];
      if (!visible[index] || !piece(symbol) || king(symbol)
          || confidence[index] < .45f || effective[index] >= TARGET) continue;
      int[] patch = histogram(index, false);
      double redDistance = distance(patch, red), blackDistance = distance(patch, black);
      if (Math.min(redDistance, blackDistance) > .40
          || Math.abs(redDistance - blackDistance) < .15) continue;

      Match match = compareGlyph(index, candidates, strengths, visible, false);
      char type = Character.toLowerCase(symbol);
      boolean typeConfirmed = match.symbol == type && match.similarity >= .68f && match.margin() >= .12f;
      char suggested = redDistance < blackDistance ? Character.toUpperCase(type) : type;
      int[] before = RakuXqPhotoReader.validation(symbols);
      boolean decisive = suggested == symbol && weak == 1 && confidence[index] >= .50f
          && margins[index] >= .15f && before[1] == 0;
      if (!typeConfirmed && !decisive) continue;

      if (suggested != symbol) {
        if (!typeConfirmed) continue;
        symbols[index] = suggested;
        if (RakuXqPhotoReader.validation(symbols)[0] >= before[0]) {
          symbols[index] = symbol;
          continue;
        }
      }
      float evidence = typeConfirmed ? match.similarity : confidence[index] + margins[index];
      effective[index] = Math.max(TARGET, Math.min(evidence, 1f));
    }
  }

  private void confirmWeakEmpty(char[] raw, float[] confidence, float[] margins,
                                boolean[] visible, char[] symbols, float[] effective) {
    int weak = -1;
    boolean full = true;
    float minRawPiece = 1f, minEffectivePiece = 1f;
    int pieces = 0;
    for (int index = 0; index < GRID_SIZE; index++) {
      char symbol = symbols[index];
      if (symbol == 'x') return;
      full &= visible[index];
      if (piece(symbol)) {
        pieces++;
        minRawPiece = Math.min(minRawPiece, confidence[index]);
        minEffectivePiece = Math.min(minEffectivePiece, effective[index]);
      }
      if (visible[index] && !king(symbol) && effective[index] < TARGET) {
        if (weak >= 0) return;
        weak = index;
      }
    }
    if (weak < 0 || symbols[weak] != '.' || minEffectivePiece < TARGET
        || RakuXqPhotoReader.validation(symbols)[1] != 0) return;

    float score = confidence[weak], margin = margins[weak];
    if (score >= .65f && margin >= .50f) {
      effective[weak] = Math.max(TARGET, Math.min(score + margin, 1f));
      return;
    }
    float runnerUp = Math.max(0f, score - margin);
    if (full && score >= .50f && margin >= .35f && runnerUp <= .15f && score >= 3f * runnerUp
        && pieces > 0 && minRawPiece >= .90f && minEffectivePiece >= .90f
        && supportsEmpty(weak, raw, confidence)) {
      effective[weak] = TARGET;
    }
  }

  private boolean supportsEmpty(int target, char[] raw, float[] confidence) {
    int[] vacant = new int[GRID_SIZE], pieces = new int[GRID_SIZE];
    int emptyCount = 0, pieceCount = 0;
    for (int index = 0; index < GRID_SIZE; index++) {
      if (raw[index] == '.' && index != target && confidence[index] >= .80f)
        vacant[emptyCount++] = index;
      else if (piece(raw[index]) && confidence[index] >= .90f)
        pieces[pieceCount++] = index;
    }
    if (emptyCount < 3 || pieceCount < 2) return false;
    for (int offset = 0; offset < pieceCount; offset++) {
      int index = pieces[offset];
      if (nearest(index, vacant, emptyCount) <= nearest(index, pieces, pieceCount)) return false;
    }
    double emptyDistance = nearest(target, vacant, emptyCount);
    return emptyDistance <= .45 && nearest(target, pieces, pieceCount) - emptyDistance >= .15;
  }

  private double nearest(int index, int[] references, int count) {
    double a = Double.POSITIVE_INFINITY, b = a, c = a;
    int[] source = histogram(index, true);
    int candidates = 0;
    for (int offset = 0; offset < count; offset++) {
      int other = references[offset];
      if (index == other) continue;
      candidates++;
      double score = distance(source, histogram(other, true));
      if (score < a) {
        c = b;
        b = a;
        a = score;
      } else if (score < b) {
        c = b;
        b = score;
      } else if (score < c) c = score;
    }
    if (candidates == 1) return a;
    if (candidates == 2) return (a + b) / 2;
    return (a + b + c) / 3;
  }

  private static final class Match {
    char symbol;
    float similarity = -1f, next = -1f;

    float margin() {
      return similarity - next;
    }
  }

  private Match compareGlyph(int index, char[] symbols, float[] confidence, boolean[] visible,
                             boolean sameCamp) {
    Map<Character, Float> classes = new LinkedHashMap<>();
    boolean red = Character.isUpperCase(symbols[index]);
    for (int other = 0; other < GRID_SIZE; other++) {
      char label = symbols[other];
      if (!visible[other] || !piece(label) || confidence[other] < RELIABLE
          || sameCamp && Character.isUpperCase(label) != red) continue;
      char key = sameCamp ? label : Character.toLowerCase(label);
      float[] left = glyph(index), right = glyph(other);
      float similarity = 0f;
      for (int pixel = 0; pixel < left.length; pixel++) similarity += left[pixel] * right[pixel];
      classes.merge(key, similarity / left.length, Math::max);
    }
    Match match = new Match();
    for (Map.Entry<Character, Float> candidate : classes.entrySet()) {
      float similarity = candidate.getValue();
      if (similarity > match.similarity) {
        match.next = match.similarity;
        match.similarity = similarity;
        match.symbol = candidate.getKey();
      } else if (similarity > match.next) match.next = similarity;
    }
    return match;
  }

  private float[] glyph(int index) {
    if (glyphs[index] != null) return glyphs[index];
    if (gray == null) {
      gray = new int[WIDTH * HEIGHT];
      for (int pixel = 0; pixel < gray.length; pixel++) {
        int rgb = pixels[pixel];
        gray[pixel] = (4899 * (rgb >> 16 & 255) + 9617 * (rgb >> 8 & 255)
            + 1868 * (rgb & 255) + 8192) >> 14;
      }
    }
    double x0 = centerX(index) - RADIUS, y0 = centerY(index) - RADIUS;
    int[] patch = new int[PATCH * PATCH];
    for (int y = 0; y < PATCH; y++)
      for (int x = 0; x < PATCH; x++) patch[y * PATCH + x] = sample(gray, x0 + x, y0 + y, 0);

    float[] values = new float[GLYPH * GLYPH];
    double scale = (double) PATCH / GLYPH, sum = 0, square = 0;
    for (int dy = 0; dy < GLYPH; dy++) {
      double top = dy * scale, bottom = (dy + 1) * scale;
      for (int dx = 0; dx < GLYPH; dx++) {
        double left = dx * scale, right = (dx + 1) * scale, intensity = 0;
        for (int y = (int) top; y < bottom; y++) {
          double height = Math.min(bottom, y + 1) - Math.max(top, y);
          for (int x = (int) left; x < right; x++) {
            double width = Math.min(right, x + 1) - Math.max(left, x);
            intensity += height * width * patch[y * PATCH + x];
          }
        }
        float value = (float) Math.rint(intensity / (scale * scale));
        values[dy * GLYPH + dx] = value;
        sum += value;
        square += value * value;
      }
    }
    double mean = sum / values.length;
    double variance = Math.max(0, square / values.length - mean * mean);
    double spread = Math.sqrt(variance) + 1e-6;
    for (int i = 0; i < values.length; i++) values[i] = (float) ((values[i] - mean) / spread);
    return glyphs[index] = values;
  }

  private int[] histogram(int index, boolean annulus) {
    int[][] cache = annulus ? occupancy : camp;
    if (cache[index] != null) return cache[index];
    if (annulus && hsv == null) {
      hsv = new int[WIDTH * HEIGHT];
      for (int pixel = 0; pixel < hsv.length; pixel++) hsv[pixel] = toHsv(pixels[pixel]);
    }
    double cx = centerX(index), cy = centerY(index);
    int[] counts = new int[BINS];
    for (int y = -RADIUS; y <= RADIUS; y++) {
      for (int x = -RADIUS; x <= RADIUS; x++) {
        int radius = x * x + y * y;
        if (annulus ? radius < 81 || radius > 256 : radius > 289) continue;
        int packed = annulus ? sampleColor(hsv, cx + x, cy + y)
            : toHsv(sampleColor(pixels, cx + x, cy + y));
        int hue = (packed >> 16 & 255) / 15, saturation = (packed >> 8 & 255) / 64;
        int value = (packed & 255) / 64;
        counts[(hue * 4 + saturation) * 4 + value]++;
      }
    }
    return cache[index] = counts;
  }

  private static double distance(int[] a, int[] b) {
    double overlap = 0;
    int sizeA = 0, sizeB = 0;
    for (int i = 0; i < BINS; i++) {
      overlap += Math.sqrt((double) a[i] * b[i]);
      sizeA += a[i];
      sizeB += b[i];
    }
    return Math.sqrt(Math.max(0, 1 - overlap / Math.sqrt((double) sizeA * sizeB)));
  }

  private static double centerX(int index) {
    return 50 + (index % 9) * 43.75;
  }

  private static double centerY(int index) {
    return 50 + (index / 9) * (400.0 / 9);
  }

  private static int sampleColor(int[] image, double x, double y) {
    return sample(image, x, y, 16) << 16 | sample(image, x, y, 8) << 8 | sample(image, x, y, 0);
  }

  private static int sample(int[] image, double x, double y, int shift) {
    int cx = (int) x, cy = (int) y, at = cy * WIDTH + cx;
    double dx = x - cx, dy = y - cy;
    double top = (image[at] >> shift & 255) * (1 - dx) + (image[at + 1] >> shift & 255) * dx;
    double bottom = (image[at + WIDTH] >> shift & 255) * (1 - dx)
        + (image[at + WIDTH + 1] >> shift & 255) * dx;
    return (int) Math.rint(top * (1 - dy) + bottom * dy);
  }

  private static int[] hsvDivisionTable(int numerator) {
    int[] values = new int[256];
    for (int i = 1; i < values.length; i++) values[i] = (int) Math.rint((numerator << 12) / (double) i);
    return values;
  }

  private static int toHsv(int rgb) {
    int red = rgb >> 16 & 255, green = rgb >> 8 & 255, blue = rgb & 255;
    int max = Math.max(red, Math.max(green, blue)), min = Math.min(red, Math.min(green, blue));
    int delta = max - min;
    int saturation = (delta * SATURATION[max] + 2048) >> 12;
    int hue = max == red ? green - blue : max == green ? blue - red + 2 * delta : red - green + 4 * delta;
    hue = (hue * HUE[delta] + 2048) >> 12;
    if (hue < 0) hue += 180;
    return hue << 16 | saturation << 8 | max;
  }
}
