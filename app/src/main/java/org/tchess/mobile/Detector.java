package org.tchess.mobile;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import java.io.*;
import java.nio.*;
import java.util.*;

/** The V2.0 detector class order and RGB letterbox match the desktop model. */
final class Detector implements AutoCloseable {
  static final int SIZE = 640;
  static final String LABELS = "nbakrcpRNAKBCP0";
  private static final float KNIGHT_EVIDENCE = .24f;
  private final OrtEnvironment env;
  private OrtSession session;
  private FloatBuffer detectorInput;
  private int[] detectorPixels;
  private float[] channelValues;
  private static final float[] RGB_UNIT = new float[256];

  static {
    for (int i = 0; i < RGB_UNIT.length; i++) RGB_UNIT[i] = i / 255f;
  }
  private final Context context;
  private final int threads;
  private RotatedPieces rotatedPieces;
  private final PrintedDiagrams printedDiagrams;
  private final PhotographReader photographed;
  private final PhotoBoardRecovery photoRecovery;
  private final RakuXqPhotoReader rakuPhotograph;
  // Elapsed time includes decoding. Leave room for an in-flight native inference,
  // bitmap cleanup and delivering the result to the editor.
  private static final long QUICK_MS = 1630;
  private long deadlineMs = Long.MAX_VALUE;
  private Recognition pendingDraft;

  private static final class SearchExpired extends RuntimeException {}

  private void checkpoint() {
    if (deadlineMs != Long.MAX_VALUE && SystemClock.elapsedRealtime() >= deadlineMs)
      throw new SearchExpired();
  }

  Detector(Context ctx) throws Exception {
    this(ctx, inferenceThreads(Runtime.getRuntime().availableProcessors()));
  }

  static int inferenceThreads(int cores) {
    return Math.max(1, Math.min(cores >= 6 ? 4 : 3, cores));
  }

  Detector(Context ctx, int intraOpThreads) throws Exception {
    context = ctx.getApplicationContext();
    threads = intraOpThreads;
    env = OrtEnvironment.getEnvironment();
    printedDiagrams = new PrintedDiagrams(context, env, threads);
    photographed = new PhotographReader(context, env, threads, this::checkpoint);
    photoRecovery = new PhotoBoardRecovery(context, env, threads);
    rakuPhotograph = hasRakuPhotoWeights() ? new RakuXqPhotoReader(context, env, threads) : null;
  }

  private boolean hasRakuPhotoWeights() {
    try (android.content.res.AssetFileDescriptor pose =
            context.getAssets().openFd("model/rakuxq-pose.onnx");
        android.content.res.AssetFileDescriptor layout =
            context.getAssets().openFd("model/rakuxq-layout.onnx")) {
      return pose.getLength() > 0 && layout.getLength() > 0;
    } catch (IOException e) {
      return false;
    }
  }

  static synchronized void unpack(Context ctx, String asset, File target) throws IOException {
    long size;
    try (android.content.res.AssetFileDescriptor fd = ctx.getAssets().openFd(asset)) {
      size = fd.getLength();
    }
    if (target.length() == size) return;
    File tmp = File.createTempFile("model-", ".part", target.getParentFile());
    try {
      try (InputStream in = ctx.getAssets().open(asset);
          OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
        Records.copy(in, out, size);
      }
      if (tmp.length() != size) throw new IOException("内置模型不完整");
      Records.replace(tmp, target);
    } finally {
      tmp.delete();
    }
  }

  static class Box {
    final char piece;
    final float cx, cy, w, h, score, knightScore;
    float[] candidates;

    Box(char p, float x, float y, float w, float h, float score) {
      this(p, x, y, w, h, score, Character.toLowerCase(p) == 'n' ? score : 0);
    }

    Box(char p, float x, float y, float w, float h, float score, float knightScore) {
      this.piece = p;
      this.cx = x;
      this.cy = y;
      this.w = w;
      this.h = h;
      this.score = score;
      this.knightScore = knightScore;
    }
  }

  private List<Box> detect(Bitmap image) throws Exception {
    return detect(image, new Rect(0, 0, image.getWidth(), image.getHeight()));
  }

  // The returned coordinates always refer to the original bitmap, including for detail crops.
  private synchronized List<Box> detect(Bitmap image, Rect source) throws Exception {
    checkpoint();
    int n = SIZE * SIZE;
    if (session == null) {
      File model = new File(context.getFilesDir(), "yolov11-v2.onnx");
      unpack(context, "model/yolov11.onnx", model);
      try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
        opts.setIntraOpNumThreads(threads);
        session = env.createSession(model.getPath(), opts);
      }
    }
    if (detectorInput == null) {
      detectorPixels = new int[n];
      channelValues = new float[n];
      detectorInput = ByteBuffer.allocateDirect(3 * n * Float.BYTES)
          .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }
    Bitmap square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(square);
    float scale = Math.min((float) SIZE / source.width(), (float) SIZE / source.height());
    int w = Math.max(1, Math.round(scale * source.width())),
        h = Math.max(1, Math.round(scale * source.height()));
    int dx = (SIZE - w) / 2, dy = (SIZE - h) / 2;
    c.drawColor(0xff727272);
    c.drawBitmap(
        image, source, new Rect(dx, dy, dx + w, dy + h), new Paint(Paint.FILTER_BITMAP_FLAG));
    square.getPixels(detectorPixels, 0, SIZE, 0, 0, SIZE, SIZE);
    square.recycle();
    detectorInput.clear();
    for (int channel = 0; channel < 3; channel++) {
      int shift = (2 - channel) * 8;
      for (int i = 0; i < n; i++) channelValues[i] = RGB_UNIT[(detectorPixels[i] >> shift) & 255];
      detectorInput.put(channelValues);
    }
    detectorInput.rewind();
    try (OnnxTensor input = OnnxTensor.createTensor(env, detectorInput, new long[] {1, 3, SIZE, SIZE});
        OrtSession.Result result =
            session.run(
                Collections.singletonMap(session.getInputNames().iterator().next(), input))) {
      OnnxTensor output = (OnnxTensor) result.get(0);
      long[] dims = output.getInfo().getShape();
      if (dims.length != 3 || dims[1] != 4 + LABELS.length()) throw new IOException("识别模型输出格式异常");
      int cols = (int) dims[2];
      FloatBuffer data = output.getFloatBuffer();
      List<Box> boxes = new ArrayList<>();
      for (int i = 0; i < cols; i++) {
        int best = 0;
        float score = 0.32f;
        for (int k = 0; k < LABELS.length(); k++) {
          float s = data.get((4 + k) * cols + i);
          if (s > score) {
            score = s;
            best = k;
          }
        }
        if (score > 0.32f) {
          char label = LABELS.charAt(best);
          float knightScore = 0;
          if (label == 'b' || label == 'B') {
            int knight = LABELS.indexOf(label == 'b' ? 'n' : 'N');
            knightScore = data.get((4 + knight) * cols + i);
          } else if (label == 'n' || label == 'N') knightScore = score;
          Box region =
              new Box(
                  label,
                  source.left + (data.get(i) - dx) * source.width() / w,
                  source.top + (data.get(cols + i) - dy) * source.height() / h,
                  data.get(cols * 2 + i) * source.width() / w,
                  data.get(cols * 3 + i) * source.height() / h,
                  score,
                  knightScore);
          if (label != '0') {
            region.candidates = new float[LayoutCandidates.LABELS.length()];
            for (int k = 0; k < LABELS.length() - 1; k++)
              region.candidates[LayoutCandidates.LABELS.indexOf(LABELS.charAt(k))] =
                  data.get((4 + k) * cols + i);
          }
          boxes.add(region);
        }
      }
      return boxes;
    }
  }

  static final class Recognition {
    final char[][] board;
    final BitSet review;
    final boolean imageFlipped;
    final int legalTurns;
    Recognition alternative;
    Recognition bookCorrection;
    boolean sideBySide;
    boolean partial;
    boolean inferredGeneral;
    boolean limited;
    PrintedGrid sourceGrid;
    Boolean lastMoveRedToMove;
    BitSet[] glyphPeers;
    BitSet overlayConflicts;  // Image coordinates, black cells 0..89 and red cells 90..179.

    boolean needsOverlayConfirmation(int cell, RakuXqPhotoReader.Result candidate) {
      if (overlayConflicts == null || board[cell / 9][cell % 9] != ' ') return false;
      char piece = candidate.board[cell / 9][cell % 9];
      int original = imageFlipped ? 89 - cell : cell;
      return piece != ' ' && !candidate.matchingGlyphs.get(cell)
          && overlayConflicts.get(original + (Character.isUpperCase(piece) ? 90 : 0));
    }

    Recognition(char[][] board, BitSet review, boolean imageFlipped) {
      this.board = board;
      this.review = review;
      this.imageFlipped = imageFlipped;
      legalTurns =
          (new Position(board, true).engineProblem() == null ? 1 : 0)
              | (new Position(board, false).engineProblem() == null ? 2 : 0);
    }

    boolean redToMove() {
      if (legalTurns == 1) return true;
      if (legalTurns == 2) return false;
      // The imported position is independent of the game open before recognition.
      return lastMoveRedToMove == null || lastMoveRedToMove;
    }

    String problem() {
      boolean red = false, black = false;
      for (char[] row : board)
        for (char p : row) {
          if (p == 'K') red = true;
          else if (p == 'k') black = true;
        }
      if (!red || !black) return !red && !black ? "缺少红帅和黑将" : !red ? "缺少红帅" : "缺少黑将";
      String reason = new Position(board, redToMove()).engineProblem();
      return reason == null && partial ? "有些交点未能确认" : reason;
    }

    boolean playable() {
      return legalTurns != 0 && !partial;
    }

    boolean confirmedByPeer(int cell, RakuXqPhotoReader.Result candidate) {
      if (glyphPeers == null) return false;
      BitSet matches = glyphPeers[imageFlipped ? 89 - cell : cell];
      if (matches == null) return false;
      char piece = board[cell / 9][cell % 9];
      if (piece == ' ') return false;
      int corroborating = 0;
      boolean agreedReference = false;
      for (int j = matches.nextSetBit(0); j >= 0; j = matches.nextSetBit(j + 1)) {
        int peer = imageFlipped ? 89 - j : j;
        char prior = board[peer / 9][peer % 9], other = candidate.board[peer / 9][peer % 9];
        if (prior == ' ' || Character.isUpperCase(prior) != Character.isUpperCase(piece)
            || candidate.review.get(peer)) continue;
        if (prior == other && other != piece) return false;
        if (other == piece) {
          corroborating++;
          agreedReference |= prior == piece;
        }
      }
      // One peer labelled alike by both readers suffices. Conflicting peer labels
      // require the other reader to confirm at least two distinct matching faces.
      return agreedReference || corroborating >= 2;
    }
  }

  char[][] recognize(Bitmap image) throws Exception {
    return read(image).board;
  }

  Recognition read(Bitmap image) throws Exception {
    Recognition result = readForEditor(image);
    if (!result.playable()) {
      if (result.alternative != null && result.alternative.playable()) return result.alternative;
      throw new IllegalArgumentException(result.problem());
    }
    if (result.alternative != null && !result.alternative.playable()) result.alternative = null;
    return result;
  }

  Recognition readForEditor(Bitmap image) throws Exception {
    return readForEditor(image, SystemClock.elapsedRealtime());
  }

  Recognition readForEditor(Bitmap image, long startMs) throws Exception {
    return search(image, startMs + QUICK_MS);
  }

  Recognition readInDepth(Bitmap image) throws Exception {
    return search(image, Long.MAX_VALUE);
  }

  private synchronized Recognition search(Bitmap image, long deadline) throws Exception {
    deadlineMs = deadline;
    Recognition result;
    try {
      checkpoint();
      result = readPiecesForEditor(image);
    } catch (SearchExpired expired) {
      if (pendingDraft == null) throw new NoQuickResult();
      result = pendingDraft;
      result.limited = true;
    } finally {
      pendingDraft = null;
      deadlineMs = Long.MAX_VALUE;
    }
    PrintedGrid grid = result.sourceGrid;
    if (grid != null && result.legalTurns == 3 && !result.partial
        && result.alternative == null && result.bookCorrection == null) {
      result.lastMoveRedToMove =
          TianTianMoveMarker.infer(image, result, grid.x, grid.y, grid.dx, grid.dy);
    }
    return result;
  }

  static final class NoQuickResult extends IllegalArgumentException {
    NoQuickResult() { super("暂时无法确认棋盘，请裁剪图片或尝试深入识别"); }
  }

  private Recognition readPiecesForEditor(Bitmap image) throws Exception {
    if (rakuPhotograph != null) {
      try {
        Recognition broadcast = BroadcastBoard.read(image, rakuPhotograph::readPanel);
        if (broadcast != null) return broadcast;
      } catch (Exception e) {
        android.util.Log.w("TChessRecognition", "Broadcast board check failed", e);
      }
    }
    PhotoViews views = new PhotoViews(image);
    Recognition recovered = photoRecovery.read(image);
    if (recovered != null)
      return recovered.partial ? completePhotograph(views, recovered) : recovered;
    Recognition printed = printedDiagrams.read(image);
    if (printed != null) {
      if (printed.inferredGeneral) return printed;
      if (!printed.playable() && !views.digital() && PhotoPlanes.textured(image))
        return completePhotograph(views, printed);
      return crossCheckDigitalDiagram(views, printed);
    }
    List<Box> full = detect(image);
    boolean textured = PhotoPlanes.textured(image);
    boolean photoInput = textured && !views.digital();
    IllegalArgumentException missing = null;
    Recognition initial = null;
    try {
      initial = standard(image, full, photoInput || views.digital() ? views : null);
    } catch (IllegalArgumentException e) {
      missing = e;
    }
    if (initial != null) {
      if (initial.inferredGeneral || views.verifiedCrop) return initial;
      if (!initial.playable()) pendingDraft = initial;
      initial = crossCheckDigitalDiagram(views, initial);
      if (initial.legalTurns != 0) {
        if (initial.alternative == null && photoInput)
          return completePhotograph(views, initial);
        return initial;
      }
    }
    if (missing != null && missing.getMessage() != null && missing.getMessage().contains("多个棋盘"))
      throw missing;
    float aspect = (float) image.getWidth() / image.getHeight();
    if (aspect > .4f && aspect < 3.2f && textured) {
      if (photoInput) {
        Recognition agreed = views.agreement(initial);
        if (agreed != null) return agreed;
        if (deadlineMs != Long.MAX_VALUE) {
          Recognition covered = views.coveredCorner(initial);
          if (covered != null) return covered;
        }
        if (deadlineMs != Long.MAX_VALUE && views.results[0] != null
            && views.results[0].boardConfidence >= .40f && views.results[0].partial) {
          Recognition partial = completePhotograph(views, initial);
          if (partial != null && (partial.partial || partial.playable())) return partial;
        }
      }
      checkpoint();
      // When the pose model found a whole board but cannot read several
      // faces, spend the remaining time on the independent grid reader first.
      RakuXqPhotoReader.Result pose = views.results[0];
      boolean gridFirst = deadlineMs != Long.MAX_VALUE && pose != null
          && pose.accepted && !pose.partial && pose.review.cardinality() > 2;
      if (gridFirst) {
        Recognition plane = photographed.read(image, initial);
        if (plane != null && plane.playable()) return completePhotograph(views, plane);
        if (plane != null && (initial == null || !oppositePalaces(initial.board))) {
          initial = plane;
          pendingDraft = initial;
        }
      }
      Recognition photo = full.isEmpty() ? null : photograph(image, full, initial);
      if (photo != null && (photo.inferredGeneral || photo.legalTurns != 0))
        return completePhotograph(views, photo);
      if (initial == null || photo != null && oppositePalaces(photo.board)) initial = photo;
      if (initial != null) pendingDraft = initial;
      checkpoint();
      Recognition plane = gridFirst ? null : photographed.read(image, initial);
      if (plane != null
          && (plane.legalTurns != 0 || initial == null || !oppositePalaces(initial.board)))
        initial = plane;
      initial = completePhotograph(views, initial);
    }
    if (initial != null) return initial;
    throw missing;
  }

  private Recognition crossCheckDigitalDiagram(PhotoViews views, Recognition previous) {
    if (rakuPhotograph == null || previous.alternative != null || previous.partial
        || !views.digital()) return previous;
    try {
      if (!views.checkedDiagram) {
        views.checkedDiagram = true;
        views.diagram = rakuPhotograph.crossCheck(views.image, false, deadlineMs);
      }
      return chooseDigitalDiagram(previous, views.diagram);
    } catch (Exception e) {
      android.util.Log.w("TChessRecognition", "Digital diagram cross-check failed", e);
      return previous;
    }
  }

  // Flat diagrams usually reuse a handful of colours for the board and the counters.
  // Colour photographs and warm paper scans need their own recognizers.
  private static boolean digitalPalette(Bitmap image) {
    final int side = 48, samples = side * side;
    int w = image.getWidth(), h = image.getHeight();
    if (w < 120 || h < 120) return false;
    int[] bins = new int[32768];
    int distinct = 0, redInk = 0;
    int[] row = new int[w];
    for (int y = 0; y < side; y++) {
      image.getPixels(row, 0, w, 0, y * (h - 3) / (side - 1), w, 1);
      for (int x = 0; x < side; x++) {
        int pixel = row[x * (w - 3) / (side - 1)];
        int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
        int bin = ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
        if (++bins[bin] == 1) distinct++;
        if (r >= 135 && g <= 130 && r - g >= 60 && r - b >= 50) redInk++;
      }
    }
    if (distinct > 8 && redInk < .008f * samples) return false;
    int[] largest = new int[5];
    for (int count : bins) {
      for (int i = 0; i < largest.length; i++) {
        if (count <= largest[i]) continue;
        int displaced = largest[i];
        largest[i] = count;
        count = displaced;
      }
    }
    int dominant = 0;
    for (int count : largest) dominant += count;
    return dominant >= .60f * samples;
  }

  static Recognition chooseDigitalDiagram(Recognition previous, RakuXqPhotoReader.Result candidate) {
    if (previous.partial || previous.alternative != null
        || candidate == null || !candidate.accepted || candidate.partial
        || candidate.boardConfidence < .45f) return previous;
    boolean playable = previous.playable();
    BitSet changed = new BitSet(90);
    int sharedPieces = 0;
    for (int i = 0; i < 90; i++) {
      int row = i / 9, col = i % 9;
      char before = previous.board[row][col], after = candidate.board[row][col];
      if (before == after) {
        if (before != ' ') sharedPieces++;
        continue;
      }
      if (after == ' ' || candidate.review.get(i) || previous.confirmedByPeer(i, candidate))
        return previous;
      boolean edge = col == 0 || col == 8 || row == 0 || row == 9;
      if (before == ' ') {
        if (!playable || previous.needsOverlayConfirmation(i, candidate)) return previous;
      } else if (Character.isUpperCase(before) != Character.isUpperCase(after)
          || playable && !edge && !previous.review.get(i)) return previous;
      changed.set(i);
    }
    // Allow one local correction on a playable board. For a draft, keep the occupied
    // intersections and armies and require a changed cell to have been flagged already.
    int edits = changed.cardinality();
    if (sharedPieces < 6 || edits == 0 || edits > (playable ? 1 : 3)
        || !playable && !changed.intersects(previous.review)) return previous;
    BitSet review = (BitSet) previous.review.clone();
    review.or(changed);
    Recognition verified = new Recognition(candidate.board, review, previous.imageFlipped);
    verified.sourceGrid = previous.sourceGrid;
    return verified.playable() ? verified : previous;
  }

  // A failed early check must not run the same pose and layout models again
  // during fallback. Keep both hits and misses local to just this import.
  private final class PhotoViews {
    final Bitmap image;
    private Boolean digital;
    private boolean checkedDiagram;
    private boolean verifiedCrop;
    private RakuXqPhotoReader.Result diagram;
    private final RakuXqPhotoReader.Result[] results = new RakuXqPhotoReader.Result[3];
    private final boolean[] tried = new boolean[3];

    PhotoViews(Bitmap image) { this.image = image; }

    boolean digital() {
      if (digital == null) digital = digitalPalette(image);
      return digital;
    }

    RakuXqPhotoReader.Result read(int rotation) throws Exception {
      if (!tried[rotation]) {
        tried[rotation] = true;
        // A flag on the first view calls for an independent second reading.
        // Do not let a provisional material count end that search early.
        boolean independent = rotation != 0 && results[0] != null && !results[0].review.isEmpty();
        results[rotation] = rakuPhotograph.readPhotograph(image, rotation,
            independent || pendingDraft == null ? null : pendingDraft.board, deadlineMs);
      }
      return results[rotation];
    }

    Recognition agreement(Recognition draft) {
      if (rakuPhotograph == null || draft != null && (draft.partial || draft.inferredGeneral
          || draft.alternative != null)) return null;
      try {
        RakuXqPhotoReader.Result first = checkedDiagram ? diagram : read(0);
        if (!clearPhoto(first)) return null;
        return agreedPhoto(draft, first, read(2));
      } catch (Exception error) {
        android.util.Log.w("TChessRecognition", "Two-view check failed", error);
        return null;
      }
    }

    Recognition coveredCorner(Recognition draft) {
      try {
        if (rakuPhotograph == null || !singleOcclusion(read(0))) return null;
        return agreedOcclusion(draft, read(0), read(2));
      } catch (Exception error) {
        android.util.Log.w("TChessRecognition", "Occlusion check failed", error);
        return null;
      }
    }

    // A presenter or caption can overlap a couple of empty intersections.
    // Retain a complete, playable close-up only if both photo readings agree
    // with all of its labels and neither full-image box saw a hidden counter.
    Recognition verifyInset(Box[] fine, Box[] broad) {
      try {
        RakuXqPhotoReader.Result first = read(0);
        if (!minorOcclusion(first)) return null;
        char[][] cells = Position.empty();
        for (int i = 0; i < 90; i++) if (fine[i] != null) cells[i / 9][i % 9] = fine[i].piece;
        Recognition local = oriented(cells, new BitSet());
        if (!local.playable() || !Arrays.deepEquals(first.board, local.board)
            || first.sourceFlipped != local.imageFlipped) return null;
        RakuXqPhotoReader.Result second = read(2);
        if (!minorOcclusion(second) || !first.unobserved.equals(second.unobserved)
            || second.sourceFlipped != local.imageFlipped
            || !Arrays.deepEquals(second.board, local.board)) return null;
        for (int i = 0; i < 90; i++) {
          if (!first.unobserved.get(i)) continue;
          int source = local.imageFlipped ? 89 - i : i;
          if (fine[source] != null || broad[source] != null) return null;
        }
        local.review.or(first.unobserved);
        return local;
      } catch (Exception error) {
        android.util.Log.w("TChessRecognition", "Inset confirmation failed", error);
        return null;
      }
    }
  }

  private static boolean minorOcclusion(RakuXqPhotoReader.Result view) {
    return view != null && view.accepted && view.partial && view.sourceFlipped != null
        && view.boardConfidence >= .4f && !view.unobserved.isEmpty()
        && view.unobserved.cardinality() <= 2
        && view.review.equals(view.unobserved);
  }

  private static boolean singleOcclusion(RakuXqPhotoReader.Result view) {
    return view != null && view.accepted && view.partial && view.boardConfidence >= .40f
        && view.sourceFlipped != null && view.unobserved.cardinality() == 1
        && view.review.equals(view.unobserved);
  }

  // A hand can cover a corner completely. Keep the agreed visible pieces in
  // the editor and explicitly flag that square instead of assuming it is empty.
  static Recognition agreedOcclusion(Recognition draft, RakuXqPhotoReader.Result first,
      RakuXqPhotoReader.Result second) {
    if (!singleOcclusion(first) || !singleOcclusion(second)
        || !first.unobserved.equals(second.unobserved)
        || !first.sourceFlipped.equals(second.sourceFlipped)
        || !Arrays.deepEquals(first.board, second.board)) return null;
    int cell = first.unobserved.nextSetBit(0);
    if (cell != 0 && cell != 8 && cell != 81 && cell != 89) return null;
    if (draft != null && (draft.playable() || draft.partial || draft.alternative != null
        || sharedPhotographGrid(draft.board, first.board)
            && draft.board[cell / 9][cell % 9] != ' ')) return null;
    Recognition agreed = confirmedPhotoDraft(draft, first, second);
    if (agreed == null || agreed.legalTurns == 0) return null;
    Recognition result = new Recognition(agreed.board, agreed.review, first.sourceFlipped);
    result.partial = true;
    return result;
  }

  private static boolean clearPhoto(RakuXqPhotoReader.Result view) {
    return view != null && !view.partial && view.sourceFlipped != null && view.unobserved.isEmpty()
        && view.review.cardinality() <= 2
        && (view.boardConfidence >= .45f || view.accepted && view.boardConfidence >= .40f);
  }

  static Recognition agreedPhoto(Recognition draft, RakuXqPhotoReader.Result first,
      RakuXqPhotoReader.Result second) {
    if (!clearPhoto(first) || !clearPhoto(second) || !first.sourceFlipped.equals(second.sourceFlipped)
        || !Arrays.deepEquals(first.board, second.board) || !oppositePalaces(first.board)) return null;
    // A composed diagram can intentionally contain extra material. If the original
    // reader also saw that exact layout, retain the draft and its validation error.
    if (draft != null && first.review.isEmpty() && second.review.isEmpty()
        && Arrays.deepEquals(first.board, draft.board)) return draft;
    if (!first.accepted && !second.accepted) {
      if (draft == null || !first.review.isEmpty() || !second.review.isEmpty()
          || !sameMaterialGrid(draft.board, first.board)) return null;
      Recognition composed = new Recognition(first.board, new BitSet(), draft.imageFlipped);
      if (composed.playable()) return null;
      for (int i = 0; i < 90; i++)
        if (draft.board[i / 9][i % 9] != first.board[i / 9][i % 9]) composed.review.set(i);
      return composed;
    }
    if ((!first.accepted || !second.accepted) && first.review.intersects(second.review)) return null;
    BitSet review = (BitSet) first.review.clone();
    review.or(second.review);
    Recognition result = new Recognition(first.board, review, first.sourceFlipped);
    if (draft != null && sharedPhotographGrid(draft.board, result.board)
        && draft.imageFlipped == result.imageFlipped) {
      result.sourceGrid = draft.sourceGrid;
      for (int i = 0; i < 90; i++) {
        if (draft.board[i / 9][i % 9] != result.board[i / 9][i % 9]) {
          if (draft.confirmedByPeer(i, first) || draft.needsOverlayConfirmation(i, first)
              || draft.needsOverlayConfirmation(i, second)) return null;
          result.review.set(i);
        }
      }
    }
    return result.playable() ? result : null;
  }

  // Only compare readings of the same occupied intersections and armies.
  // This does not authorize playing an illegal layout, even on full agreement.
  static boolean sameMaterialGrid(char[][] prior, char[][] view) {
    int differences = 0;
    for (int i = 0; i < 90; i++) {
      char a = prior[i / 9][i % 9], b = view[i / 9][i % 9];
      if (a == b) continue;
      if (a == ' ' || b == ' ' || Character.isUpperCase(a) != Character.isUpperCase(b)
          || Character.toLowerCase(a) == 'k' || Character.toLowerCase(b) == 'k'
          || ++differences > 2) return false;
    }
    return true;
  }

  private Recognition completePhotograph(PhotoViews views, Recognition previous) {
    if (rakuPhotograph == null || previous != null
        && (previous.alternative != null || previous.inferredGeneral)) return previous;
    try {
      RakuXqPhotoReader.Result detected = previous != null && previous.playable() && !views.tried[0]
          ? rakuPhotograph.crossCheck(views.image, true, deadlineMs) : views.read(0);
      if (detected == null) return previous;
      RakuXqPhotoReader.Result second = null;
      if (previous != null && !previous.partial && detected.boardConfidence >= .45f) {
        boolean aligned = sharedPhotographGrid(previous.board, detected.board);
        boolean needsSecondView = !aligned && !detected.partial;
        for (int i = 0; i < 90; i++) {
          if (!detected.partial && previous.board[i / 9][i % 9] != detected.board[i / 9][i % 9]
              && (detected.review.get(i) && !detected.matchingGlyphs.get(i)
                  || previous.needsOverlayConfirmation(i, detected))) needsSecondView = true;
        }
        if (needsSecondView) second = views.read(2);
        Recognition merged = mergePhotograph(previous, detected, second, aligned);
        if (merged != null) return merged;
      }
      if (previous != null && previous.playable()) return previous;
      if (detected.accepted && !detected.partial && (previous == null || !previous.partial)) {
        Recognition result = new Recognition(detected.board, detected.review, detected.imageFlipped);
        if (result.playable()) return result;
      }
      if (detected.boardConfidence >= .40f) {
        if (second == null) second = views.read(2);
        Recognition verified = confirmedPhotoDraft(previous, detected, second);
        if (verified != null) return verified;
        // A quarter-turn changes the inferred corners and the orientation of each
        // character. Try it only to resolve a local disagreement on a failed import.
        if (!detected.partial && second != null && !second.partial && second.boardConfidence >= .45f) {
          int differences = 0;
          for (int i = 0; i < 90; i++) {
            if (detected.board[i / 9][i % 9] != second.board[i / 9][i % 9]) differences++;
          }
          if (differences > 0 && differences <= 2) {
            RakuXqPhotoReader.Result sideways = views.read(1);
            verified = confirmedPhotoDraft(previous, detected, sideways);
            if (verified != null) return verified;
          }
        }
      }
    } catch (Exception e) {
      android.util.Log.w("TChessRecognition", "RakuXQ photo fallback failed", e);
    }
    return previous;
  }

  static Recognition confirmedPhotoDraft(Recognition previous, RakuXqPhotoReader.Result first,
      RakuXqPhotoReader.Result second) {
    if (second == null || second.boardConfidence < .40f
        || !oppositePalaces(first.board) || !oppositePalaces(second.board)) return null;
    if (!first.partial && !second.partial) return mergePhotograph(previous, first, second, false);
    // A previously incomplete photo recovery may contain hand-verified visible
    // intersections. Only replace it with a completely observed, verified layout.
    if (previous != null && previous.partial) return null;
    char[][] cells = Position.empty();
    BitSet uncertain = new BitSet(90);
    int matchedPieces = 0;
    for (int i = 0; i < 90; i++) {
      int row = i / 9, file = i % 9;
      char a = first.board[row][file], b = second.board[row][file];
      if (first.unobserved.get(i) || second.unobserved.get(i)) {
        uncertain.set(i);
        continue;
      }
      if (a != b) return null;
      cells[row][file] = a;
      if (a != ' ') matchedPieces++;
      if (first.review.get(i) && second.review.get(i)) uncertain.set(i);
    }
    if (matchedPieces < 6 || uncertain.cardinality() > 18 || !oppositePalaces(cells)) return null;
    Recognition partial = new Recognition(cells, uncertain, first.imageFlipped);
    partial.partial = true;
    return partial;
  }

  // A missed rank of pieces can still make a legal board. Compare occupied
  // intersections to verify that the box detector and the pose model used the same grid.
  private static boolean sharedPhotographGrid(char[][] first, char[][] second) {
    int shared = 0, firstCount = 0, secondCount = 0;
    for (int i = 0; i < 90; i++) {
      char a = first[i / 9][i % 9], b = second[i / 9][i % 9];
      if (a != ' ') firstCount++;
      if (b != ' ') secondCount++;
      if (a != ' ' && a == b) shared++;
    }
    return shared >= 5 && 2 * shared >= Math.min(firstCount, secondCount);
  }

  static Recognition mergePhotograph(Recognition previous, RakuXqPhotoReader.Result first,
      RakuXqPhotoReader.Result second, boolean aligned) {
    boolean twoViews = second != null && !first.partial && !second.partial
        && second.boardConfidence >= .45f;
    if (!aligned) {
      // The older detector may have locked on to people or writing beside the board.
      // Require the two independent poses to yield the same complete physical position.
      if (!twoViews || !Arrays.deepEquals(first.board, second.board)) return null;
      BitSet uncertain = (BitSet) first.review.clone();
      uncertain.and(second.review);
      if (uncertain.cardinality() > 2 || !oppositePalaces(first.board)) return null;
      Recognition independent = new Recognition(first.board, uncertain, first.imageFlipped);
      return independent.playable() ? independent : null;
    }
    char[][] cells = Position.copy(previous.board);
    BitSet review = (BitSet) previous.review.clone();
    boolean changed = false;
    for (int i = 0; i < 90; i++) {
      int row = i / 9, file = i % 9;
      char value = first.board[row][file];
      if (cells[row][file] == value) continue;
      if (value != ' ' && previous.confirmedByPeer(i, first)) continue;
      if ((first.review.get(i) && !first.matchingGlyphs.get(i)
          || previous.needsOverlayConfirmation(i, first)) && !(twoViews && !second.review.get(i) && second.board[row][file] == value))
        continue;
      cells[row][file] = value;
      review.set(i);
      changed = true;
    }
    if (!changed) return null;
    Recognition corrected = new Recognition(cells, review, previous.imageFlipped);
    corrected.sourceGrid = previous.sourceGrid;
    return corrected.playable() ? corrected : null;
  }

  private static boolean oppositePalaces(char[][] p) {
    int red = -1, black = -1;
    for (int i = 0; i < 90; i++) {
      char c = p[i / 9][i % 9];
      if (c != 'k' && c != 'K') continue;
      if (i % 9 < 3 || i % 9 > 5 || i / 9 > 2 && i / 9 < 7) return false;
      if (c == 'K') {
        if (red >= 0) return false;
        red = i;
      } else {
        if (black >= 0) return false;
        black = i;
      }
    }
    return red >= 0 && black >= 0 && Math.abs(red / 9 - black / 9) >= 5;
  }

  private Recognition photograph(Bitmap image, List<Box> full, Recognition previous)
      throws Exception {
    int previousCount = 0;
    if (previous != null)
      for (char[] row : previous.board) for (char p : row) if (p != ' ') previousCount++;
    int viable = 0;
    for (Box b : full) if (b.score > .50f && b.piece != '0') viable++;
    if (viable < 2 && findBoard(full, null) == null) return null;
    if (previousCount >= 17) {
      Recognition paired = readBothEnds(image, full, previous);
      if (paired != null && paired.legalTurns != 0) return paired;
    }
    List<float[]> planes = new ArrayList<>();
    planes.add(null);
    planes.addAll(PhotoPlanes.find(image));
    Bitmap bestBitmap = null, discsBitmap = null;
    List<Box> bestBoxes = null, discHints = null;
    float best = 0, discScore = 0;
    int bestAngle = 0, discAngle = 0;
    try {
      for (float[] plane : planes) {
        checkpoint();
        Bitmap flat = plane == null ? image : PhotoPlanes.flatten(image, plane);
        if (flat == null) continue;
        try {
          for (int angle : new int[] {0, 90, -90, 180}) {
            Matrix m = new Matrix();
            m.postRotate(angle);
            Bitmap rotated =
                angle == 0
                    ? flat
                    : Bitmap.createBitmap(flat, 0, 0, flat.getWidth(), flat.getHeight(), m, true);
            try {
              List<Box> boxes = plane == null && angle == 0 ? full : detect(rotated);
              Box b = findBoard(boxes, null);
              if (b == null || b.score < .91f) continue;
              Box[] squares = squares(boxes, b);
              int count = 0;
              float sum = 0;
              char[][] cells = Position.empty();
              for (int i = 0; i < 90; i++)
                if (squares[i] != null && squares[i].score > .54f) {
                  count++;
                  cells[i / 9][i % 9] = squares[i].piece;
                  sum += squares[i].score;
                }
              float realScore = sum * Math.min(1, Math.min(b.w / 8, b.h / 9) / 20);
              if (count >= 5 && realScore > discScore) {
                if (discsBitmap != null) discsBitmap.recycle();
                discsBitmap = rotated.copy(Bitmap.Config.ARGB_8888, false);
                discHints = boxes;
                discScore = realScore;
                discAngle = angle;
              }
              if (count < Math.max(6, previousCount - 1) || !oppositePalaces(cells) || sum <= best)
                continue;
              if (bestBitmap != null) bestBitmap.recycle();
              bestBitmap = rotated.copy(Bitmap.Config.ARGB_8888, false);
              bestBoxes = boxes;
              best = sum;
              bestAngle = angle;
            } finally {
              if (rotated != flat) rotated.recycle();
            }
          }
        } finally {
          if (flat != image) flat.recycle();
        }
      }
      if (discsBitmap != null) {
        Box b = findBoard(discHints, null);
        if (discScore >= 15 && (discAngle != 0 || previous == null)) {
          Recognition paired = readBothEnds(discsBitmap, discHints, null);
          if (paired != null && paired.legalTurns != 0) return originalView(paired, discAngle);
        }
        Box[] disks = PhysicalDiagram.locate(discsBitmap, b, discHints);
        int count = 0;
        if (disks != null) for (Box disk : disks) if (disk != null) count++;
        if (count >= Math.max(5, previousCount - 1)) {
          if (rotatedPieces == null) rotatedPieces = new RotatedPieces(context, env, threads, this::checkpoint);
          BitSet review = PhysicalDiagram.covered(discsBitmap, b, disks);
          char[][] pieces = rotatedPieces.read(discsBitmap, disks, review);
          if (pieces != null) {
            Recognition corrected = refineDiscs(discsBitmap, disks, oriented(pieces, review));
            if (corrected.legalTurns != 0 || previous == null)
              return originalView(corrected, discAngle);
          }
        }
      }
      if (bestBitmap != null) {
        try {
          Recognition r = standard(bestBitmap, bestBoxes);
          if (oppositePalaces(r.board)) return originalView(r, bestAngle);
        } catch (IllegalArgumentException ignored) {
          /* No sufficiently supported rectified position. */
        }
      }
      if (discsBitmap != null) {
        Recognition partial = partialPhoto(discsBitmap, discHints);
        if (partial != null) {
          Recognition view = originalView(partial, discAngle);
          view.partial = true;
          return view;
        }
      }
      return null;
    } finally {
      if (bestBitmap != null) bestBitmap.recycle();
      if (discsBitmap != null) discsBitmap.recycle();
    }
  }

  private static Recognition originalView(Recognition r, int angle) {
    // Coordinates from a rectified or rotated photograph belong to that temporary bitmap.
    r.sourceGrid = null;
    if (angle != 180) return r;
    Recognition result = new Recognition(r.board, r.review, !r.imageFlipped);
    result.partial = r.partial;
    result.inferredGeneral = r.inferredGeneral;
    return result;
  }

  // On physical sets the opposing player may face their own characters towards them. Recognise
  // the board from each end and compare actual pieces on the same photographed intersections.
  private Recognition readBothEnds(Bitmap image, List<Box> full, Recognition initial)
      throws Exception {
    Box first = findBoard(full, null);
    if (first == null || first.score < .94f) return null;
    Matrix m = new Matrix();
    m.setRotate(180);
    Bitmap back = Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), m, true);
    try {
      List<Box> backward = detect(back);
      Box other = findBoard(backward, null);
      if (other == null
          || other.score < .94f
          || Math.abs(first.cx + other.cx - image.getWidth()) > first.w * .045f
          || Math.abs(first.cy + other.cy - image.getHeight()) > first.h * .042f
          || Math.abs(first.w - other.w) > first.w * .083f
          || Math.abs(first.h - other.h) > first.h * .078f) return null;
      Recognition front = initial == null ? standard(image, full) : initial,
          reverse = standard(back, backward);
      char[][] joined = Position.empty();
      BitSet review = new BitSet(90);
      int shared = 0, occupied = 0;
      for (int i = 0; i < 90; i++) {
        int a = front.imageFlipped ? 89 - i : i, b = reverse.imageFlipped ? i : 89 - i;
        char u = front.board[a / 9][a % 9], v = reverse.board[b / 9][b % 9];
        if (u != ' ' && v != ' ') shared++;
        if (u != ' ' || v != ' ') occupied++;
        joined[i / 9][i % 9] = i >= 45 ? u : v;
        if (u != v || (i >= 45 ? front.review.get(a) : reverse.review.get(b))) review.set(i);
      }
      if (occupied < 17 || shared < occupied * .70f || !oppositePalaces(joined)) return null;
      Recognition result = oriented(joined, review);
      int score = homeEvidence(result.board);
      return score >= 14
              && score >= 2 + Math.max(homeEvidence(front.board), homeEvidence(reverse.board))
          ? result
          : null;
    } catch (IllegalArgumentException e) {
      return null;
    } finally {
      back.recycle();
    }
  }

  private static int homeEvidence(char[][] position) {
    int[] counts = new int[14];
    int score = 0, red = 0, black = 0;
    for (int i = 0; i < 90; i++) {
      char p = position[i / 9][i % 9];
      if (p == ' ') continue;
      boolean own = Character.isUpperCase(p);
      int rank = own ? 9 - i / 9 : i / 9, x = i % 9;
      if (rank < 5) {
        if (own) red++;
        else black++;
      }
      char k = Character.toLowerCase(p);
      int count = ++counts[LABELS.indexOf(p)];
      if (count > (k == 'p' ? 5 : k == 'k' ? 1 : 2)
          || k == 'k' && (x < 3 || x > 5 || rank > 2)
          || k == 'a' && (rank > 2 || x < 3 || x > 5 || (rank + x) % 2 != 1)
          || k == 'b' && !Position.elephantPoint(x, rank)
          || k == 'p' && (rank < 3 || rank < 5 && x % 2 != 0)) score -= 2;
      else score += rank < 5 ? 1 : 0;
    }
    return Math.min(red, black) < 6 ? 0 : score;
  }

  private Recognition partialPhoto(Bitmap image, List<Box> coarse) throws Exception {
    Box board = findBoard(coarse, null);
    if (board == null || board.score < .95f) return null;
    Rect region =
        new Rect(
            Math.max(0, (int) (board.cx - .58f * board.w)),
            Math.max(0, (int) (board.cy - .58f * board.h)),
            Math.min(image.getWidth(), (int) Math.ceil(board.cx + .58f * board.w)),
            Math.min(image.getHeight(), (int) Math.ceil(board.cy + .58f * board.h)));
    if (region.width() < 90 || region.height() < 90) return null;
    List<Box> fine = detect(image, region);
    Box refined = findBoard(fine, board);
    if (refined == null || refined.score < .93f) return null;
    refined = alignGrid(refined, fine);
    Box[] a = squares(coarse, refined), b = squares(fine, refined);
    char[][] position = Position.empty();
    BitSet review = new BitSet(90), files = new BitSet(9), ranks = new BitSet(10);
    int reds = 0, blacks = 0, generals = 0, types = 0;
    for (int i = 0; i < 90; i++) {
      if (a[i] == null && b[i] == null) continue;
      if (a[i] == null
          || b[i] == null
          || a[i].piece != b[i].piece
          || Math.min(a[i].score, b[i].score) < .63f) {
        review.set(i);
        continue;
      }
      char p = a[i].piece;
      if (Character.toLowerCase(p) == 'k') {
        if (i % 9 < 3 || i % 9 > 5 || i / 9 > 2 && i / 9 < 7) {
          review.set(i);
          continue;
        }
        generals++;
      }
      if (Character.isUpperCase(p)) reds++;
      else blacks++;
      position[i / 9][i % 9] = p;
      types |= 1 << "rnbakcp".indexOf(Character.toLowerCase(p));
      files.set(i % 9);
      ranks.set(i / 9);
      if (Math.min(a[i].score, b[i].score) < .84f) review.set(i);
    }
    if (reds < 2
        || blacks < 2
        || reds + blacks < (generals == 0 ? 11 : 7)
        || generals > 2
        || Integer.bitCount(types) < 4
        || files.cardinality() < 4
        || ranks.cardinality() < 4) return null;
    markDuplicateGenerals(position, review);
    return oriented(position, review);
  }

  private Recognition standard(Bitmap image, List<Box> full) throws Exception {
    return standard(image, full, null);
  }

  private Recognition standard(Bitmap image, List<Box> full, PhotoViews views) throws Exception {
    Box first = findBoard(full, null);
    if (first == null) {
      List<Box> inset = findInset(image);
      if (inset != null) {
        first = findBoard(inset, null);
        full.addAll(inset);
      }
    }
    if (first == null) throw new IllegalArgumentException("未找到完整棋盘，请选择含完整棋盘的清晰图片");
    // On small video insets the coarse box often clips the outer ranks.
    boolean small = first.score >= .85f
        && first.w * first.h < .25 * image.getWidth() * image.getHeight();
    double padX = small ? .70 : .595, padY = small ? .70 : .585;
    int l = Math.max(0, (int) Math.floor(first.cx - first.w * padX)),
        t = Math.max(0, (int) Math.floor(first.cy - first.h * padY));
    int r = Math.min(image.getWidth(), (int) Math.ceil(first.cx + first.w * padX)),
        b = Math.min(image.getHeight(), (int) Math.ceil(first.cy + first.h * padY));
    if (r - l < 10 || b - t < 10) throw new IllegalArgumentException("棋盘区域太小");
    float scale = 640f / Math.max(r - l, b - t);
    int w = Math.max(1, Math.round((r - l) * scale)), h = Math.max(1, Math.round((b - t) * scale));
    Bitmap crop = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    Bitmap clean = null;
    try {
      new Canvas(crop)
          .drawBitmap(
              image,
              new Rect(l, t, r, b),
              new Rect(0, 0, w, h),
              new Paint(Paint.FILTER_BITMAP_FLAG));
      float sx = (float) w / (r - l), sy = (float) h / (b - t);
      List<Box> broad = new ArrayList<>(full.size());
      for (Box q : full) broad.add(transform(q, l, t, sx, sy));
      Box estimated = transform(first, l, t, sx, sy);
      List<Box> fine = detect(crop);
      Box refined = findBoard(fine, estimated);
      Box board = refined == null ? estimated : refined;
      board = alignGrid(board, fine);
      PrintedGrid sourceGrid = PrintedGrid.fromBox(board, l, t, sx, sy);
      Box[] a = squares(broad, board), z = squares(fine, board);
      clean = OverlayFilter.withoutArrows(crop, Math.min(board.w / 8, board.h / 9));
      if (small && views != null && rakuPhotograph != null && clean == null) {
        PhotoViews inset = new PhotoViews(crop);
        Recognition local = inset.agreement(null);
        if (local == null) local = inset.verifyInset(z, a);
        if (local != null) {
          views.verifiedCrop = true;
          local.sourceGrid = sourceGrid;
          return local;
        }
      }
      Box[] cleaned = clean == null ? null : squares(detect(clean), board);
      char[][] position = Position.empty();
      BitSet review = new BitSet(90);
      Box[] recognised = new Box[90];
      BitSet unknown = new BitSet(), redUnknown = new BitSet(), blackUnknown = new BitSet();
      BitSet[] glyphPeers = null;
      int pieces = 0, generals = 0, blackGenerals = 0;
      boolean palace = false;
      for (int i = 0; i < 90; i++) {
        Box third = cleaned == null ? null : cleaned[i];
        recognised[i] = choose(a[i], z[i], third);
      }
      if (views != null && !views.digital() && clean == null) {
        char[][] rough = Position.empty();
        for (int i = 0; i < 90; i++)
          if (recognised[i] != null) rough[i / 9][i % 9] = recognised[i].piece;
        Recognition prior = oriented(rough, new BitSet());
        if (!prior.playable()) {
          if (oppositePalaces(prior.board)) pendingDraft = prior;
          prior.sourceGrid = sourceGrid;
          // On long screenshots the controls and spare pieces below the board
          // can confuse the pose model. Check the isolated board first.
          boolean isolated = !small && pendingDraft != null
              && image.getHeight() > image.getWidth() * 1.6f && first.score >= .85f;
          Recognition agreed = (isolated ? new PhotoViews(crop) : views).agreement(prior);
          if (agreed != null) {
            views.verifiedCrop = isolated;
            return agreed;
          }
        }
      }
      if (refined != null || visibleGrid(crop, board)) {
        glyphPeers = readDetails(image, board, l, t, sx, sy, a, z, cleaned, recognised,
            unknown, redUnknown, blackUnknown);
      }
      for (int i = 0; i < 90; i++) {
        Box third = cleaned == null ? null : cleaned[i];
        Box chosen = recognised[i];
        if (chosen == null) {
          if (z[i] != null && z[i].score > .48f || third != null && third.score > .48f)
            review.set(i);
          continue;
        }
        int x = i % 9, y = i / 9;
        position[y][x] = chosen.piece;
        pieces++;
        if (Character.toLowerCase(chosen.piece) == 'k') {
          generals++;
          if (chosen.piece == 'k') blackGenerals++;
          if (x >= 3 && x <= 5 && (y <= 2 || y >= 7)) palace = true;
        }
        if (chosen.score < .73f
            || differs(z[i], chosen)
            || differs(third, chosen)
            || impossibleElephant(chosen, i)) review.set(i);
      }
      BitSet overlayConflicts = new BitSet(180);
      int rejected = discardBadges(crop, board, recognised, position, review, overlayConflicts);
      if (generals == blackGenerals && (generals == 1 || generals == 2)) {
        Box[] candidates = recognised;
        if (generals == 1) {
          candidates = recognised.clone();
          for (int i = 0; i < candidates.length; i++) {
            if (candidates[i] == null && z[i] != null && z[i].piece == 'k' && agrees(a[i], z[i]))
              candidates[i] = stronger(a[i], z[i]);
          }
        }
        int red = verifyGeneralInk(crop, board, candidates, position);
        if (red >= 0) {
          if (recognised[red] == null) {
            pieces++;
            generals++;
          } else if (position[red / 9][red % 9] == ' ') rejected--;
          position[red / 9][red % 9] = 'K';
          review.set(red);
        }
      }
      boolean unreadable =
          pieces == rejected
              || ((pieces - rejected < 4 || !palace || generals > 2)
                  && !visibleGrid(crop, board)
                  && !confirmedDiagram(first, refined, a, z, position));
      boolean incomplete = generals == 1 && pieces - rejected <= 8 && first.score >= .95f;
      Box[] discs = unreadable || incomplete ? PhysicalDiagram.locate(image, first, full) : null;
      if (missingGeneral(position)) {
        // Circle centres on a photographed board are independent of the classifier's
        // glyph score. Use them only when both grids agree on the visible pieces.
        boolean aligned = discs != null;
        for (int i = 0; aligned && i < 90; i++)
          if (position[i / 9][i % 9] != ' ' && discs[i] == null) aligned = false;
        if (aligned) {
          for (int i = 0; i < 90; i++) {
            if (discs[i] != null && position[i / 9][i % 9] == ' ') unknown.set(i);
          }
        }
        char[][] labels = Position.copy(position);
        for (int i = 0; i < recognised.length; i++) {
          char label = labels[i / 9][i % 9];
          if (recognised[i] != null && label != ' ' && Character.toLowerCase(label) != 'k'
              && blankCounterFace(crop, recognised[i])) labels[i / 9][i % 9] = ' ';
        }
        CounterRims.find(crop, board, recognised, labels, unknown, redUnknown, blackUnknown);
        for (int i = unknown.nextSetBit(0); i >= 0; i = unknown.nextSetBit(i + 1)) {
          if (labels[i / 9][i % 9] != ' '
              || overlayConflicts.get(i) && overlayConflicts.get(i + 90)) unknown.clear(i);
        }
        if (unknown.cardinality() == 1) {
          // Only the independently verified unknown may be changed. Restore every
          // other label even if the face looked blank in this crop.
          int cell = unknown.nextSetBit(0);
          labels = Position.copy(position);
          labels[cell / 9][cell % 9] = ' ';
          Recognition draft = new Recognition(labels, review, false);
          Recognition completed = PalaceGenerals.complete(draft, unknown, redUnknown, blackUnknown);
          if (completed != draft) {
            completed.sourceGrid = sourceGrid;
            return completed;
          }
        }
      }
      if (unreadable || incomplete) {
        if (views != null && rejected == 0) {
          Recognition agreed = views.agreement(null);
          if (agreed != null) return agreed;
        }
        int occupied = 0;
        if (discs != null) for (Box disc : discs) if (disc != null) occupied++;
        char[][] physical = null;
        if (discs != null && (unreadable || occupied >= pieces - rejected + 2)) {
          if (rotatedPieces == null) rotatedPieces = new RotatedPieces(context, env, threads, this::checkpoint);
          BitSet uncertain = PhysicalDiagram.covered(image, first, discs);
          physical = rotatedPieces.read(image, discs, uncertain);
          if (physical != null) {
            return refineDiscs(image, discs, oriented(physical, uncertain));
          }
        }
        if (unreadable && physical == null)
          throw new IllegalArgumentException("没有找到可辨认的象棋局面，请选择含完整棋盘的清晰图片");
      }
      markDuplicateGenerals(position, review);
      Recognition base = oriented(position, review);
      base.sourceGrid = sourceGrid;
      base.glyphPeers = glyphPeers;
      base.overlayConflicts = overlayConflicts;
      if (base.legalTurns != 0) return base;
      // Preserve visibly duplicated counters in both automatic and in-depth
      // imports before a legality-constrained search can substitute pieces.
      if (oppositePalaces(base.board) && BoardGlyphs.confirmExcess(image, base)) {
        if (views != null) views.verifiedCrop = true;
        return base;
      }
      if (views != null) {
        pendingDraft = base;
        // A verified digital correction can make the position legal without
        // running multi-angle OCR on every copy of an over-represented piece.
        if (views.digital()) {
          Recognition corrected = crossCheckDigitalDiagram(views, base);
          if (corrected.playable()) return corrected;
        }
        Recognition agreed = views.agreement(base);
        if (agreed != null) return agreed;
      }
      Box[] original = new Box[90];
      for (int i = 0; i < 90; i++) {
        Box v = recognised[i];
        if (v == null || position[i / 9][i % 9] == ' ') continue;
        Box mapped = new Box(v.piece, l + v.cx / sx, t + v.cy / sy, v.w / sx, v.h / sy, v.score);
        original[i] = mapped;
        mapped.candidates = new float[LayoutCandidates.LABELS.length()];
        for (Box s : new Box[] {v, a[i], z[i], cleaned == null ? null : cleaned[i]}) {
          if (s != null && s.candidates != null)
            for (int k = 1; k < mapped.candidates.length; k++)
              mapped.candidates[k] = Math.max(mapped.candidates[k], s.candidates[k]);
        }
      }
      Recognition refinedLayout = refineDiscs(image, original, base);
      refinedLayout.sourceGrid = sourceGrid;
      return refinedLayout;
    } finally {
      if (clean != null) clean.recycle();
      crop.recycle();
    }
  }

  private static Box transform(Box q, int l, int t, float sx, float sy) {
    Box b =
        new Box(
            q.piece, (q.cx - l) * sx, (q.cy - t) * sy, q.w * sx, q.h * sy, q.score, q.knightScore);
    b.candidates = q.candidates;
    return b;
  }

  private static boolean missingGeneral(char[][] cells) {
    boolean red = false, black = false;
    for (char[] row : cells)
      for (char p : row) {
        if (p == 'K') red = true;
        else if (p == 'k') black = true;
        if (red && black) return false;
      }
    return true;
  }

  // Box detectors can label a blank disc from its surroundings. Check each
  // channel across the glyph area before treating such a label as unreadable.
  private static boolean blankCounterFace(Bitmap image, Box q) {
    int[][] channels = new int[3][17 * 17];
    int count = 0;
    for (int y = -8; y <= 8; y++)
      for (int x = -8; x <= 8; x++) {
        if (x*x + y*y > 64) continue;
        int px = Math.round(q.cx + x * .039f * q.w), py = Math.round(q.cy + y * .039f * q.h);
        if (px < 0 || px >= image.getWidth() || py < 0 || py >= image.getHeight()) return false;
        int rgb = image.getPixel(px, py);
        for (int channel = 0; channel < 3; channel++)
          channels[channel][count] = rgb >> (channel * 8) & 255;
        count++;
      }
    for (int[] values : channels) {
      Arrays.sort(values, 0, count);
      if (values[count - 1 - count / 40] - values[count / 40] > 18) return false;
    }
    return true;
  }

  // A dark translucent control can make a white counter look like a black general.
  // Re-read its visible red strokes only when both palaces were assigned black generals.
  private int verifyGeneralInk(Bitmap crop, Box grid, Box[] boxes, char[][] position)
      throws Exception {
    int upper = -1, lower = -1;
    for (int i = 0; i < boxes.length; i++) {
      Box q = boxes[i];
      if (q == null) continue;
      if (q.piece != 'k') continue;
      if (Position.canStand('k', i) && upper < 0) upper = i;
      else if (Position.canStand('K', i) && lower < 0) lower = i;
      else return -1;
    }
    if (upper < 0 || lower < 0) return -1;
    int confirmed = -1;
    for (int cell : new int[] {upper, lower}) {
      int other = cell == upper ? lower : upper;
      if (position[other / 9][other % 9] != 'k') continue;
      char current = position[cell / 9][cell % 9];
      if (current != 'k' && current != ' ') continue;
      Bitmap ink = OverlayFilter.redInkFace(crop, boxes[cell]);
      if (ink == null) continue;
      try {
        Box read = squares(detect(ink), grid)[cell];
        if (read != null && read.piece == 'K' && read.score >= .85f) {
          if (confirmed >= 0) return -1;
          confirmed = cell;
        }
      } finally {
        ink.recycle();
      }
    }
    return confirmed;
  }

  private Recognition refineDiscs(Bitmap image, Box[] disks, Recognition initial) throws Exception {
    if (initial.legalTurns != 0) return initial;
    checkpoint();
    float[][] scores = new float[90][LayoutCandidates.LABELS.length()];
    int[] validCounts = new int[15];
    for (int sq = 0; sq < 90; sq++) {
      char p = initial.board[sq / 9][sq % 9];
      if (p != ' ' && Position.canStand(p, sq)) validCounts[LayoutCandidates.LABELS.indexOf(p)]++;
    }
    boolean havePalaces = oppositePalaces(initial.board);
    for (int i = 0; i < 90; i++) {
      int sq = initial.imageFlipped ? 89 - i : i;
      char p = initial.board[sq / 9][sq % 9];
      if (p == ' ') {
        scores[i][0] = 1;
        continue;
      }
      int k = LayoutCandidates.LABELS.indexOf(p);
      Box disk = disks[i];
      if (disk != null && disk.candidates != null) scores[i] = disk.candidates.clone();
      scores[i][k] = Math.max(scores[i][k], .85f);
      if (disk == null
          || !havePalaces
          || Position.canStand(p, sq) && validCounts[k] <= Position.materialLimit(p)) continue;
      if (rotatedPieces == null) rotatedPieces = new RotatedPieces(context, env, threads, this::checkpoint);
      rotatedPieces.alternatives(image, disk, p, scores[i]);
    }
    return LayoutCandidates.resolve(scores, initial);
  }

  static Recognition oriented(char[][] position, BitSet review) {
    String layout = com.sojourners.chess.board.ChessBoard.fenCode(position, null);
    if (com.sojourners.chess.util.XiangqiUtils.isReverse(layout)) {
      BitSet rotated = new BitSet(90);
      for (int i = review.nextSetBit(0); i >= 0; i = review.nextSetBit(i + 1)) rotated.set(89 - i);
      return new Recognition(Position.rotate(position), rotated, true);
    }
    return new Recognition(position, review, false);
  }

  static void markDuplicateGenerals(char[][] board, BitSet review) {
    int red = -1, black = -1;
    for (int i = 0; i < 90; i++) {
      char p = board[i / 9][i % 9];
      if (p != 'k' && p != 'K') continue;
      int first = p == 'K' ? red : black;
      if (first >= 0) {
        review.set(first);
        review.set(i);
      } else if (p == 'K') red = i;
      else black = i;
    }
  }

  // On long gallery or video screenshots a small diagram may disappear in the initial letterbox.
  private List<Box> findInset(Bitmap image) throws Exception {
    return InsetDiagram.find(image, bounds -> detect(image, bounds));
  }

  private static boolean impossibleElephant(Box piece, int i) {
    return piece != null
        && Character.toLowerCase(piece.piece) == 'b'
        && !Position.elephantPoint(i % 9, i / 9)
        && !Position.elephantPoint(i % 9, 9 - i / 9);
  }

  private static boolean confirmedDiagram(Box full, Box fine, Box[] a, Box[] z, char[][] cells) {
    if (fine == null || Math.min(full.score, fine.score) < .90f) return false;
    int count = 0, minX = 9, minY = 10, maxX = -1, maxY = -1;
    boolean red = false, black = false;
    for (int i = 0; i < 90; i++) {
      if (!agrees(a[i], z[i])
          || Math.min(a[i].score, z[i].score) < .63f
          || cells[i / 9][i % 9] != a[i].piece) continue;
      count++;
      if (Character.isUpperCase(a[i].piece)) red = true;
      else black = true;
      minX = Math.min(minX, i % 9);
      maxX = Math.max(maxX, i % 9);
      minY = Math.min(minY, i / 9);
      maxY = Math.max(maxY, i / 9);
    }
    return count >= 4 && red && black && maxX - minX >= 2 && maxY - minY >= 3;
  }

  private static boolean hasBothGenerals(Box[] chosen) {
    int red = 0, black = 0;
    for (Box box : chosen) {
      if (box == null) continue;
      if (box.piece == 'K') red++;
      if (box.piece == 'k') black++;
    }
    return red == 1 && black == 1;
  }

  // Require agreement on empty intersections too. Retain both overlapping crops
  // at the centre file and all four for sparse or obscured positions.
  static int detailQuadrants(Box[] broad, Box[] fine, Box[] chosen) {
    if (!hasBothGenerals(chosen)) return 15;
    int count = 0, mask = 0;
    for (int i = 0; i < 90; i++) {
      if (broad[i] == null && fine[i] == null && chosen[i] == null) continue;
      if (chosen[i] != null) count++;
      if (!agrees(broad[i], fine[i]) || !agrees(broad[i], chosen[i])
          || Math.min(broad[i].score, fine[i].score) < .72f
          || impossibleElephant(chosen[i], i)) {
        int x = i % 9, y = i / 9;
        int columns = x < 4 ? 1 : x > 4 ? 2 : 3;
        if (y <= 5) mask |= columns;
        if (y >= 4) mask |= columns << 2;
      }
    }
    return count < 4 ? 15 : mask;
  }

  private BitSet[] readDetails(
      Bitmap image,
      Box grid,
      int left,
      int top,
      float sx,
      float sy,
      Box[] broad,
      Box[] fine,
      Box[] clean,
      Box[] chosen, BitSet unknown, BitSet redUnknown, BitSet blackUnknown)
      throws Exception {
    Box original =
        new Box('0', left + grid.cx / sx, top + grid.cy / sy, grid.w / sx, grid.h / sy, grid.score);
    Box[] detail = new Box[90];
    Box[][] closeKnights = new Box[4][90], widerKnights = new Box[4][90];
    int[] tile = new int[90];
    int mask = clean == null ? detailQuadrants(broad, fine, chosen) : 15;
    for (int quadrant = 0; quadrant < 4; quadrant++) {
      if ((mask & (1 << quadrant)) == 0) continue;
      checkpoint();
      Box[] close = detailSquares(image, original, quadrant, .72f, closeKnights[quadrant]);
      for (int i = 0; i < 90; i++) {
        if (close[i] != null && (detail[i] == null || close[i].score > detail[i].score)) {
          detail[i] = close[i];
          tile[i] = quadrant;
        }
      }
    }
    Box[][] wider = new Box[4][];
    BitSet needsGlyph = new BitSet(90);
    for (int i = 0; i < 90; i++) {
      boolean isolated = broad[i] == null && fine[i] == null && (clean == null || clean[i] == null);
      Box close = detail[i];
      float threshold = isolated ? .94f : chosen[i] == null ? .90f : .78f;
      int quadrant = tile[i];
      Box knight = closeKnights[quadrant][i];
      boolean checkKnight =
          impossibleElephant(chosen[i], i)
              && knight != null
              && knight.score >= KNIGHT_EVIDENCE
              && Character.isUpperCase(chosen[i].piece) == Character.isUpperCase(knight.piece);
      if (!checkKnight && (close == null || close.score < threshold || agrees(close, chosen[i])))
        continue;
      if (chosen[i] != null
          && Character.toLowerCase(chosen[i].piece) == 'b'
          && !impossibleElephant(chosen[i], i)
          && agrees(chosen[i], fine[i])
          && agrees(chosen[i], broad[i])) continue;
      if (wider[quadrant] == null)
        wider[quadrant] = detailSquares(image, original, quadrant, .92f, widerKnights[quadrant]);
      Box alternative = wider[quadrant][i];
      Box otherKnight = widerKnights[quadrant][i];
      if (checkKnight && agrees(knight, otherKnight) && otherKnight.score >= KNIGHT_EVIDENCE) {
        chosen[i] = transform(stronger(knight, otherKnight), left, top, sx, sy);
      } else if (agrees(close, alternative)
          && Math.min(close.score, alternative.score) >= threshold) {
        chosen[i] = transform(stronger(close, alternative), left, top, sx, sy);
        if (isolated) needsGlyph.set(i);
      }
    }
    boolean[] trusted = new boolean[90];
    Box[] centres = new Box[90];
    for (int i = 0; i < 90; i++) {
      if (chosen[i] == null) continue;
      Box context = stronger(broad[i], fine[i]), d = detail[i];
      trusted[i] =
          !needsGlyph.get(i)
              && (agrees(chosen[i], broad[i])
                      && agrees(chosen[i], fine[i])
                      && Math.min(broad[i].score, fine[i].score) >= .72f
                  || agrees(chosen[i], d)
                      && d.score >= .78f
                      && (agrees(chosen[i], context)
                          || agrees(chosen[i], fine[i])
                          || chosen[i].score >= .85f));
      centres[i] = broad[i] == null ? chosen[i] : broad[i];
    }
    BitSet[] peers =
        BoardGlyphs.refine(image, original, left, top, sx, sy, centres, chosen, trusted, needsGlyph);
    boolean haveRed = false, haveBlack = false;
    for (Box box : chosen) {
      if (box == null) continue;
      if (box.piece == 'K') haveRed = true;
      if (box.piece == 'k') haveBlack = true;
    }
    if (haveRed && haveBlack) return peers;
    for (int i = 0; i < chosen.length; i++) {
      if (chosen[i] != null) continue;
      Box first = broad[i], second = fine[i];
      if (!sameCounter(first, second)) {
        first = detail[i];
        if (first == null || first.score < .65f) continue;
        int q = tile[i];
        if (wider[q] == null)
          wider[q] = detailSquares(image, original, q, .92f, widerKnights[q]);
        second = wider[q][i];
        if (!sameCounter(first, second)) continue;
      }
      unknown.set(i);
      if (Math.min(first.score, second.score) >= .78f
          && Character.isUpperCase(first.piece) == Character.isUpperCase(second.piece)) {
        (Character.isUpperCase(first.piece) ? redUnknown : blackUnknown).set(i);
      }
    }
    return peers;
  }

  // The detector draws a piece-sized box on the same intersection at two scales,
  // even when the two crops do not support the same character.
  private static boolean sameCounter(Box a, Box b) {
    return a != null && b != null && Math.min(a.score, b.score) >= .60f
        && Math.abs(a.cx - b.cx) < .22f * Math.min(a.w, b.w)
        && Math.abs(a.cy - b.cy) < .22f * Math.min(a.h, b.h);
  }

  private Box[] detailSquares(Bitmap image, Box board, int quadrant, float span, Box[] knights)
      throws Exception {
    float x = board.cx + ((quadrant & 1) == 0 ? -.24f : .24f) * board.w;
    float y = board.cy + (quadrant < 2 ? -.245f : .245f) * board.h;
    Rect rect =
        new Rect(
            Math.max(0, (int) Math.floor(x - span * board.w / 2)),
            Math.max(0, (int) Math.floor(y - span * board.h / 2)),
            Math.min(image.getWidth(), (int) Math.ceil(x + span * board.w / 2)),
            Math.min(image.getHeight(), (int) Math.ceil(y + span * board.h / 2)));
    if (rect.isEmpty()) return new Box[90];
    float mx = board.w / 8 * .42f, my = board.h / 9 * .42f;
    List<Box> boxes = detect(image, rect);
    boxes.removeIf(
        b ->
            b.cx - rect.left < mx
                || rect.right - b.cx < mx
                || b.cy - rect.top < my
                || rect.bottom - b.cy < my);
    return squares(boxes, board, knights);
  }

  static Box findBoard(List<Box> boxes, Box expected) {
    Box best = null;
    for (Box q : boxes) {
      if (q.piece != '0'
          || q.score < .5f
          || q.h < 4
          || q.w < 4
          || q.w / q.h < .47f
          || q.w / q.h > 1.55f) continue;
      if (expected != null
          && (Math.abs(expected.cx - q.cx) > .14f * expected.w
              || Math.abs(expected.cy - q.cy) > .14f * expected.h
              || q.w < .78f * expected.w
              || q.w > 1.25f * expected.w
              || q.h < .78f * expected.h
              || q.h > 1.25f * expected.h)) continue;
      if (best == null || q.score > best.score) best = q;
    }
    return best;
  }

  // Printed borders and shadows sometimes sit inside or outside the outer intersections.
  // Refit each axis only when distinct, widely spaced pieces support a better set of grid lines.
  static Box alignGrid(Box board, List<Box> boxes) {
    List<Box> pieces = new ArrayList<>();
    float dx = board.w / 8, dy = board.h / 9;
    List<Box> candidates = new ArrayList<>();
    for (Box b : boxes) {
      if (b.piece != '0'
          && b.score >= .6f
          && b.w >= .46f * dx
          && b.w <= 1.4f * dx
          && b.h >= .46f * dy
          && b.h <= 1.4f * dy
          && Math.abs(b.cx - board.cx) < board.w / 2 + .8f * dx
          && Math.abs(b.cy - board.cy) < board.h / 2 + .8f * dy) candidates.add(b);
    }
    candidates.sort((a, b) -> Float.compare(b.score, a.score));
    for (Box b : candidates) {
      boolean seen = false;
      for (Box p : pieces)
        if (Math.abs(b.cx - p.cx) < dx * .45f && Math.abs(b.cy - p.cy) < dy * .45f) {
          seen = true;
          break;
        }
      if (!seen) pieces.add(b);
    }
    if (pieces.size() < 6) return board;
    float[] xs = fitAxis(pieces, board.cx - board.w / 2, dx, 8, true);
    float[] ys = fitAxis(pieces, board.cy - board.h / 2, dy, 9, false);
    return new Box(
        '0', (xs[0] + xs[1]) / 2, (ys[0] + ys[1]) / 2, xs[1] - xs[0], ys[1] - ys[0], board.score);
  }

  private static float[] fitAxis(
      List<Box> points, float start, float step, int last, boolean horizontal) {
    float[] values = new float[points.size()];
    for (int i = 0; i < values.length; i++)
      values[i] = ((horizontal ? points.get(i).cx : points.get(i).cy) - start) / step;
    float initial = axisFit(values, 0, last, last), best = initial, left = 0, right = 0;
    for (int a = -7; a <= 7; a++)
      for (int b = -7; b <= 7; b++) {
        float lo = a * .1f, hi = b * .1f;
        // A whole-line translation is indistinguishable from shifting each piece by one square.
        if (Math.abs(lo + hi) > .86f) continue;
        float score = axisFit(values, lo, last + hi, last) - .14f * (Math.abs(lo) + Math.abs(hi));
        if (score > best) {
          best = score;
          left = lo;
          right = hi;
        }
      }
    if (best < initial + Math.max(.65f, values.length * .075f) || best < values.length * .68f) {
      left = 0;
      right = 0;
    }
    return new float[] {start + left * step, start + (last + right) * step};
  }

  private static float axisFit(float[] values, float low, float high, int last) {
    float score = 0, scale = last / (high - low);
    int seen = 0, min = last, max = 0;
    for (float v : values) {
      float pos = (v - low) * scale;
      int n = Math.round(pos);
      if (n < 0 || n > last) continue;
      float error = Math.abs(pos - n);
      if (error >= .36f) continue;
      score += 1 - (error / .36f) * (error / .36f);
      seen |= 1 << n;
      min = Math.min(min, n);
      max = Math.max(max, n);
    }
    return max - min >= last / 2 && Integer.bitCount(seen) >= 3 ? score : 0;
  }

  static Box[] squares(List<Box> boxes, Box board) {
    return squares(boxes, board, null);
  }

  private static Box[] squares(List<Box> boxes, Box board, Box[] knights) {
    Box[] at = new Box[90];
    float sx = board.w / 8, sy = board.h / 9;
    for (Box q : boxes) {
      if (q.piece == '0') continue;
      float width = q.w / sx, height = q.h / sy;
      if (width < .44f
          || height < .44f
          || width > 1.43f
          || height > 1.43f
          || width / height < .58f
          || width / height > 1.68f) continue;
      float fx = (q.cx - board.cx) / sx + 4, fy = (q.cy - board.cy) / sy + 4.5f;
      int x = Math.round(fx), y = Math.round(fy);
      if (x < 0 || x > 8 || y < 0 || y > 9 || Math.abs(fx - x) > .37f || Math.abs(fy - y) > .37f)
        continue;
      int i = y * 9 + x;
      if (knights != null
          && q.knightScore >= KNIGHT_EVIDENCE
          && (knights[i] == null || q.knightScore > knights[i].score)) {
        char piece = Character.isUpperCase(q.piece) ? 'N' : 'n';
        knights[i] = new Box(piece, q.cx, q.cy, q.w, q.h, q.knightScore);
      }
      if (at[i] == null || q.score > at[i].score) at[i] = q;
    }
    return at;
  }

  private static boolean agrees(Box a, Box b) {
    return a != null && b != null && a.piece == b.piece;
  }

  private static boolean differs(Box a, Box b) {
    return a != null && a.score > .5f && !agrees(a, b);
  }

  private static Box stronger(Box a, Box b) {
    return a == null || b != null && b.score > a.score ? b : a;
  }

  private static Box choose(Box full, Box fine, Box clean) {
    if (agrees(fine, clean))
      return Math.max(fine.score, clean.score) > .49f ? stronger(fine, clean) : null;
    if (agrees(full, fine) && Math.max(full.score, fine.score) > .51f) return stronger(full, fine);
    if (agrees(full, clean) && Math.max(full.score, clean.score) > .51f)
      return stronger(full, clean);
    Box best = stronger(fine, clean);
    if (best != null && best.score >= .72f) return best;
    if (full != null && full.score >= .83f && !differs(best, full)) return full;
    return null;
  }

  // A social badge can sit exactly on a grid point. Compare its face to both sets of real pieces.
  static int discardBadges(Bitmap board, Box grid, Box[] at, char[][] cells, BitSet review,
      BitSet overlayConflicts) {
    int[] colours = new int[90];
    int[] r = new int[32], g = new int[32], b = new int[32];
    for (int i = 0; i < 90; i++)
      if (at[i] != null) {
        Box q = at[i];
        for (int k = 0; k < 32; k++) {
          double t = 2 * Math.PI * (k % 16) / 16, radius = k < 16 ? .26 : .36;
          int x =
              Math.max(
                  0,
                  Math.min(
                      board.getWidth() - 1, (int) Math.round(q.cx + radius * q.w * Math.cos(t))));
          int y =
              Math.max(
                  0,
                  Math.min(
                      board.getHeight() - 1, (int) Math.round(q.cy + radius * q.h * Math.sin(t))));
          int p = board.getPixel(x, y);
          r[k] = p >> 16 & 255;
          g[k] = p >> 8 & 255;
          b[k] = p & 255;
        }
        Arrays.sort(r);
        Arrays.sort(g);
        Arrays.sort(b);
        colours[i] = (r[16] << 16) | (g[16] << 8) | b[16];
      }
    int black = faceColour(at, colours, false), red = faceColour(at, colours, true), removed = 0;
    OverlayFilter.Pixels pixels = new OverlayFilter.Pixels(board);
    BitSet controls = OverlayFilter.socialButtons(pixels, grid);
    for (int i = 0; i < at.length; i++) {
      if (at[i] == null || controls.get(i) || (i % 9 != 0 && i % 9 != 8)) continue;
      if (OverlayFilter.white(colours[i]) && OverlayFilter.hasCountBelow(pixels, at[i], grid)
          && OverlayFilter.hasEllipsis(pixels, at[i])) controls.set(i);
    }
    if ((black < 0 || red < 0) && !controls.isEmpty()) {
      // A captioned toolbar button is a poor colour reference. In a sparse endgame
      // even one such detection can prevent the real counters from forming a majority.
      Box[] references = null;
      for (int i = controls.nextSetBit(0); i >= 0; i = controls.nextSetBit(i + 1)) {
        Box candidate = at[i];
        if (candidate == null || !OverlayFilter.white(colours[i])
            || !OverlayFilter.hasCountBelow(pixels, candidate, grid)) continue;
        if (references == null) references = at.clone();
        references[i] = null;
      }
      if (references != null) {
        if (black < 0) black = faceColour(references, colours, false);
        if (red < 0) red = faceColour(references, colours, true);
      }
    }
    if (black < 0 && red < 0) return 0;
    boolean darkFaces = red >= 0 && black >= 0 && lum(red) < 170 && lum(black) < 170;
    boolean colouredFaces =
        red >= 0 && black >= 0 && !OverlayFilter.white(red) && !OverlayFilter.white(black);
    if (darkFaces) review.or(controls);
    for (int i = 0; i < 90; i++)
      if (at[i] != null) {
        boolean isRed = Character.isUpperCase(at[i].piece);
        int own = isRed ? red : black, other = isRed ? black : red;
        boolean captioned =
            !darkFaces && controls.get(i) && OverlayFilter.hasCountBelow(pixels, at[i], grid);
        if (captioned) review.set(i);
        boolean wrongFace = own >= 0 && colourDistance(colours[i], own) > 134;
        boolean whiteButton = captioned && colouredFaces
            && colourDistance(colours[i], own) > 50 && colourDistance(colours[i], other) > 50
            && OverlayFilter.solidWhiteFace(pixels, at[i]);
        if (controls.get(i) && darkFaces
            || whiteButton
            || wrongFace && (captioned || other >= 0 && colourDistance(colours[i], other) > 107)) {
          review.set(i);
          cells[i / 9][i % 9] = ' ';
          removed++;
        }
      }
    // A photograph reader may try to add back a toolbar icon under a different label.
    // For missing edge pieces, preserve the visual evidence for the second pass.
    if (!controls.isEmpty() && black >= 0 && red >= 0) {
      for (int i = 0; i < 90; i++) {
        int file = i % 9;
        if (file != 0 && file != 8 || cells[i / 9][file] != ' ') continue;
        if (controls.get(i)) {
          overlayConflicts.set(i);
          overlayConflicts.set(i + 90);
        } else {
          float dx = grid.w / 8, dy = grid.h / 9;
          float cx = grid.cx + (file-4)*dx, cy = grid.cy + (i / 9-4.5f)*dy;
          int blackPixels = 0, redPixels = 0, samples = 0;
          for (int y = -4; y <= 4; y++)
            for (int x = -4; x <= 4; x++) {
              if (x*x + y*y > 16) continue;
              int px = Math.round(cx + .09f*x*dx), py = Math.round(cy + .09f*y*dy);
              if (px < 0 || px >= pixels.width() || py < 0 || py >= pixels.height()) continue;
              int colour = pixels.get(px, py);
              if (colourDistance(colour, black) < 50) blackPixels++;
              if (colourDistance(colour, red) < 50) redPixels++;
              samples++;
            }
          if (samples >= 36 && blackPixels * 8 < samples) overlayConflicts.set(i);
          if (samples >= 36 && redPixels * 8 < samples) overlayConflicts.set(i + 90);
        }
      }
    }
    return removed - OverlayGlyphs.recover(pixels, grid, at, cells, controls, review);
  }

  private static int faceColour(Box[] at, int[] colours, boolean red) {
    int count = 0, max = 0, centre = -1;
    for (int i = 0; i < 90; i++)
      if (at[i] != null && Character.isUpperCase(at[i].piece) == red) {
        count++;
        int neighbours = 0;
        for (int j = 0; j < 90; j++)
          if (at[j] != null
              && Character.isUpperCase(at[j].piece) == red
              && colourDistance(colours[i], colours[j]) < 50) neighbours++;
        if (neighbours > max) {
          max = neighbours;
          centre = colours[i];
        }
      }
    return max >= 3 && max * 3 >= count * 2 ? centre : -1;
  }

  private static int colourDistance(int a, int b) {
    int r = Math.abs((a >> 16 & 255) - (b >> 16 & 255)),
        g = Math.abs((a >> 8 & 255) - (b >> 8 & 255)),
        bl = Math.abs((a & 255) - (b & 255));
    return (Math.max(r, Math.max(g, bl)) * 2 + r + g + bl) / 4;
  }

  // Check repeated grid lines independently of a lone piece-like object or app badge.
  private static boolean visibleGrid(Bitmap image, Box b) {
    int w = image.getWidth(), h = image.getHeight();
    int[] pixels = new int[w * h];
    image.getPixels(pixels, 0, w, 0, 0, w, h);
    float sx = b.w / 8, sy = b.h / 9, left = b.cx - b.w / 2, top = b.cy - b.h / 2;
    int vertical = 0, horizontal = 0;
    for (int axis = 0; axis < 2; axis++) {
      boolean v = axis == 0;
      int lines = v ? 9 : 10, gaps = v ? 9 : 8;
      for (int n = 1; n < lines - 1; n++) {
        int best = 0;
        for (int offset = -2; offset <= 2; offset++) {
          int hits = 0;
          for (int g = 0; g < gaps; g++) {
            if (v && g == 4) continue;
            float x = left + (v ? n + offset * .038f : g + .5f) * sx,
                y = top + (v ? g + .5f : n + offset * .038f) * sy;
            int dx = v ? Math.max(2, Math.round(sx * .075f)) : 0,
                dy = v ? 0 : Math.max(2, Math.round(sy * .075f));
            int ix = Math.round(x), iy = Math.round(y);
            if (ix - dx < 0 || iy - dy < 0 || ix + dx >= w || iy + dy >= h) continue;
            int p = iy * w + ix, d = dy * w + dx;
            int m = lum(pixels[p]), a = lum(pixels[p - d]) - m, c = lum(pixels[p + d]) - m;
            if ((a > 9 && c > 9) || (a < -9 && c < -9)) hits++;
          }
          best = Math.max(best, hits);
        }
        if (best >= 5) {
          if (v) vertical++;
          else horizontal++;
        }
      }
    }
    return vertical >= 4 && horizontal >= 5;
  }

  private static int lum(int p) {
    return (77 * (p >> 16 & 255) + 150 * (p >> 8 & 255) + 29 * (p & 255)) >> 8;
  }

  @Override
  public void close() throws OrtException {
    try {
      try {
        try {
          printedDiagrams.close();
        } finally {
          try {
            photographed.close();
          } finally {
            try {
              if (rakuPhotograph != null) rakuPhotograph.close();
            } finally {
              photoRecovery.close();
            }
          }
        }
      } finally {
        if (rotatedPieces != null) rotatedPieces.close();
      }
    } finally {
      if (session != null) session.close();
    }
  }
}
