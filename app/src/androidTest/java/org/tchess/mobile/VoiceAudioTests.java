package org.tchess.mobile;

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

  public void testSystemSpeakerUsesWholeMandarinPhrases() {
    assertEquals("红方，炮二平五。", SystemMoveSpeaker.sentence("红方炮二平五"));
    assertEquals("黑方，马八进七。", SystemMoveSpeaker.sentence("黑方马８进７"));
    assertEquals("红方，居九平八，将军。", SystemMoveSpeaker.sentence("红方车九平八将军"));
    assertEquals("黑方，匠五进一。", SystemMoveSpeaker.sentence("黑方将５进１"));
    assertEquals("红方，象三进五。", SystemMoveSpeaker.sentence("红方相三进五"));
    assertEquals("红方，士六进五。", SystemMoveSpeaker.sentence("红方仕六进五"));
    assertEquals("黑方，炮八平五，黑方胜。", SystemMoveSpeaker.sentence("黑方炮８平５黑方胜"));
    assertEquals("红方行棋。", SystemMoveSpeaker.sentence("红方行棋"));
    assertEquals("黑方行棋，将军。", SystemMoveSpeaker.sentence("黑方行棋将军"));
    assertEquals("没听清，请重说。", SystemMoveSpeaker.sentence("没听清请重说"));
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
}
