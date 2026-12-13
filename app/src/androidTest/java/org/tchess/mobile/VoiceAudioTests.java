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

  public void testHuayanVocabularyAndTones() throws Exception {
    try (HuayanSpeaker speaker = new HuayanSpeaker(getInstrumentation().getTargetContext())) {
      for (String text : new String[] {"红方行棋", "黑方行棋将军", "没听清请重说", "走法无效请重说",
          "红方车一平二将军", "黑方卒７进１", "黑方将５平４", "红方帅五进一红方胜",
          "黑方前炮退８黑方胜", "红方后马进三", "黑方中卒进１", "红方兵七进一", "黑方象３进５",
          "红方仕六进五", "黑方士４进５", "红方相九进七"}) {
        long[] encoded = speaker.encode(text);
        assertEquals(1L, encoded[0]);
        assertEquals(2L, encoded[encoded.length - 1]);
        for (int i = 1; i < encoded.length; i += 2) assertEquals(0L, encoded[i]);
      }
      assertTrue(java.util.Arrays.equals(speaker.encode("黑方車８平９"), speaker.encode("黑方居八平九")));
      assertFalse(java.util.Arrays.equals(speaker.encode("匠"), speaker.encode("将")));
      try {
        speaker.encode("未知");
        fail("拒绝不在象棋词表中的文字");
      } catch (IOException expected) {
        assertTrue(expected.getMessage().contains("未收录"));
      }
    }
  }

  public void testHuayanSynthesizesOfflineAndReopens() throws Exception {
    try (HuayanSpeaker speaker = new HuayanSpeaker(getInstrumentation().getTargetContext())) {
      for (String move : new String[] {"红方炮二平五", "黑方马８进７", "黑方卒７进１将军"}) {
        byte[] data = speaker.synthesize(move, () -> false);
        assertTrue(data.length > HuayanSpeaker.RATE && data.length < HuayanSpeaker.RATE * 12);
        ShortBuffer pcm = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int voiced = 0;
        while (pcm.hasRemaining()) if (Math.abs(pcm.get()) > 500) voiced++;
        assertTrue("合成音频不应静音", voiced > 1000);
        if (move.startsWith("红方")) speaker.close();
      }
      assertNull(speaker.synthesize("黑方行棋", () -> true));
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
}
