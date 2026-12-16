package org.cchess.mobile;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.test.InstrumentationTestCase;
import java.util.Collections;
import java.util.Locale;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.List;

/** Exercise the packaged prompts and native model without a microphone or speaker. */
public class VoiceAudioTests extends InstrumentationTestCase {
  private static List<String> decode(OfflineMoveRecognizer recognizer, byte[] pcm, boolean handsFree)
      throws IOException {
    // In hands-free mode the player must be able to think longer than a single tap's timeout.
    int silence = handsFree ? 16000 * 10 : 3200;
    ShortBuffer audio = ShortBuffer.allocate(silence + pcm.length / 2 + 24000);
    audio.position(silence);
    audio.put(ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer());
    audio.rewind();

    recognizer.prepare(handsFree);
    short[] block = new short[800];
    while (audio.hasRemaining()) {
      int n = Math.min(block.length, audio.remaining());
      audio.get(block, 0, n);
      if (recognizer.accept(block, n)) break;
    }
    return recognizer.finish();
  }

  public void testSpeakersUseWholeMandarinPhrases() {
    assertEquals("红方，炮二平五。", SpokenMove.sentence("红方炮二平五"));
    assertEquals("黑方，马八进七。", SpokenMove.sentence("黑方马８进７"));
    assertEquals("红方，居九平八，将军。", SpokenMove.sentence("红方车九平八将军"));
    assertEquals("黑方，匠五进一。", SpokenMove.sentence("黑方将５进１"));
    assertEquals("红方，象三进五。", SpokenMove.sentence("红方相三进五"));
    assertEquals("红方，士六进五。", SpokenMove.sentence("红方仕六进五"));
    assertEquals("黑方，炮八平五，黑方胜。", SpokenMove.sentence("黑方炮８平５黑方胜"));
    assertEquals("红方行棋。", SpokenMove.sentence("红方行棋"));
    assertEquals("黑方行棋，将军。", SpokenMove.sentence("黑方行棋将军"));
    assertEquals("没听清，请重说。", SpokenMove.sentence("没听清请重说"));
  }

  public void testSystemSpeakerUsesInstalledChineseVoices() {
    assertFalse(SystemMoveSpeaker.localChinese(null));
    assertTrue(SystemMoveSpeaker.localChinese(new Voice("zh", Locale.CHINA, 300, 200, false,
        Collections.emptySet())));
    assertFalse(SystemMoveSpeaker.localChinese(new Voice("en", Locale.US, 300, 200, false,
        Collections.emptySet())));
    assertFalse(SystemMoveSpeaker.localChinese(new Voice("web", Locale.CHINA, 300, 200, true,
        Collections.emptySet())));
    assertFalse(SystemMoveSpeaker.localChinese(new Voice("missing", Locale.CHINA, 300, 200, false,
        Collections.singleton(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))));
  }

  public void testRecordedMoveKeysAndAssets() throws Exception {
    assertEquals("红方/车九平八/将军", String.join("/", RecordedMoves.clips("红方居九平八将军")));
    assertEquals("黑方/将五平四/黑方胜", String.join("/", RecordedMoves.clips("黑方將５平４黑方胜")));
    assertEquals("黑方/前车退八", String.join("/", RecordedMoves.clips("黑方前車退8")));
    assertEquals("红方/士六进五", String.join("/", RecordedMoves.clips("红方仕六进五")));
    assertEquals("红方/象三进五", String.join("/", RecordedMoves.clips("红方相三进五")));
    assertEquals("黑方行棋/将军", String.join("/", RecordedMoves.clips("黑方行棋将军")));
    assertEquals("没听清请重说", String.join("/", RecordedMoves.clips("没听清请重说")));
    android.content.res.AssetManager assets = getInstrumentation().getTargetContext().getAssets();
    String[] files = assets.list("voice/moves");
    assertEquals(929, files.length);
    for (String file : files) {
      assertTrue(file, file.endsWith(".ogg"));
      String key = file.substring(0, file.length() - 4);
      assertEquals(key, String.join("/", RecordedMoves.clips(key)));
      try (android.content.res.AssetFileDescriptor fd = assets.openFd("voice/moves/" + file)) {
        assertTrue(file, fd.getLength() > 0);
      }
    }
  }

  public void testRecordedMovesDecodeOfflineAndReopen() throws Exception {
    try (RecordedMoves speaker = new RecordedMoves(getInstrumentation().getTargetContext())) {
      for (String move : new String[] {"红方炮二平五", "黑方马８进７", "黑方卒７进１将军",
          "黑方将５平４黑方胜", "红方行棋", "黑方行棋将军", "没听清请重说", "走法无效请重说",
          "红方前车退八", "黑方前炮退９", "红方五兵平一", "黑方中卒进１", "红方帅五进一红方胜"}) {
        byte[] data = speaker.pcm(move, () -> false);
        assertTrue(move, data.length > RecordedMoves.RATE && data.length < RecordedMoves.RATE * 12);
        ShortBuffer pcm = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int voiced = 0;
        while (pcm.hasRemaining()) if (Math.abs(pcm.get()) > 500) voiced++;
        assertTrue(move, voiced > 1000);
        if (move.startsWith("红方")) speaker.close();
      }
      assertNull(speaker.pcm("黑方行棋", () -> true));
      try {
        speaker.pcm("未知", () -> false);
        fail("未收录的走法应交给备用声音");
      } catch (IOException expected) { }
    }
  }

  public void testBothSidesRoundTripThroughOfflineModel() throws IOException {
    Context context = getInstrumentation().getTargetContext();
    try (OfflineMoveRecognizer recognizer = new OfflineMoveRecognizer(context)) {
      Position red = Position.parse(Position.START);
      byte[] first = MoveSpeaker.pcm(context, "红方" + red.notation("h2e2"));
      List<String> heard = decode(recognizer, first, false);
      assertEquals(heard.toString(), "h2e2", SpokenMove.match(red, heard));

      Position black = red.after("h2e2");
      byte[] reply = MoveSpeaker.pcm(context, "黑方" + black.notation("h9g7"));
      heard = decode(recognizer, reply, true);
      assertEquals(heard.toString(), "h9g7", SpokenMove.match(black, heard));
      assertNull(SpokenMove.match(red, heard));
    }
  }

  public void testSilenceAndTwoMovesAreRejected() throws IOException {
    Context context = getInstrumentation().getTargetContext();
    try (OfflineMoveRecognizer recognizer = new OfflineMoveRecognizer(context)) {
      byte[] twoMoves = MoveSpeaker.pcm(context, "炮二平五马八进七");
      assertTrue(decode(recognizer, twoMoves, false).isEmpty());
      assertTrue(decode(recognizer, new byte[0], false).isEmpty());
    }
  }

  public void testDialogueKeepsDecodingAfterLongSilenceAndRejectedUtterances() throws IOException {
    Context context = getInstrumentation().getTargetContext();
    Position black = Position.parse(Position.START).after("h2e2");
    try (OfflineMoveRecognizer recognizer = new OfflineMoveRecognizer(context)) {
      recognizer.prepare(true);
      short[] block = new short[1280];
      int endpoints = 0;
      for (int i = 0; i < 875; i++) { // 70 seconds at 16 kHz, without a wall-clock wait.
        if (!recognizer.accept(block, block.length)) continue;
        assertTrue(recognizer.utterance().isEmpty());
        endpoints++;
      }
      assertTrue(endpoints > 0);
      for (String phrase : new String[] {"红方炮二平五", "马二进二", "黑方马二进三"}) {
        byte[] pcm = MoveSpeaker.pcm(context, phrase);
        ShortBuffer buffer = ShortBuffer.allocate(pcm.length / 2 + 32000);
        buffer.put(ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()).rewind();
        String accepted = null;
        while (buffer.hasRemaining()) {
          int n = Math.min(buffer.remaining(), block.length);
          buffer.get(block, 0, n);
          if (recognizer.accept(block, n)) {
            String m = SpokenMove.matchContinuous(black, recognizer.utterance());
            if (m != null) {
              assertNull(accepted);
              accepted = m;
            }
          }
        }
        if (phrase.startsWith("黑方")) assertEquals(phrase, "b9c7", accepted);
        else assertNull(phrase, accepted);
      }
    }
  }
}
