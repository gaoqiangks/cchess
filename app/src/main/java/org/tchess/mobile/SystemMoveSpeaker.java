package org.tchess.mobile;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Called serially on BlindVoice's audio worker. Never wait for a TTS callback on the UI thread. */
final class SystemMoveSpeaker implements AutoCloseable {
  private final Context context;
  private TextToSpeech engine;
  private boolean unavailable;
  private long serial;

  SystemMoveSpeaker(Context context) {
    this.context = context.getApplicationContext();
  }

  static String sentence(String phrase) {
    // Keep the original notation on the board, and disambiguate polyphones only in the spoken text.
    String text = SpokenMove.say(phrase).replace('相', '象').replace('仕', '士');
    if (text.endsWith("请重说")) return text.replace("请重说", "，请重说。");
    if (text.startsWith("行棋", 2)) {
      return text.substring(0, 4) + (text.length() == 4 ? "" : "，" + text.substring(4)) + "。";
    }
    if (text.length() >= 6 && (text.startsWith("红方") || text.startsWith("黑方"))) {
      String move = text.substring(2, 6).replace('将', '匠');
      String tail = text.substring(6);
      return text.substring(0, 2) + "，" + move + (tail.isEmpty() ? "" : "，" + tail) + "。";
    }
    return text + "。";
  }

  static boolean localChinese(Voice voice) {
    if (voice == null || voice.getLocale() == null || voice.isNetworkConnectionRequired()) return false;
    String language = voice.getLocale().getLanguage();
    Set<String> flags = voice.getFeatures();
    return ("zh".equals(language) || "cmn".equals(language) || "zho".equals(language))
        && (flags == null || !flags.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
  }

  private boolean selectChinese() {
    // Respect an installed Chinese voice and the system's speech rate and pitch.
    if (localChinese(engine.getVoice())) return true;
    if (engine.setLanguage(Locale.SIMPLIFIED_CHINESE) >= TextToSpeech.LANG_AVAILABLE
        && localChinese(engine.getVoice())) return true;
    Set<Voice> choices = engine.getVoices();
    Voice best = null;
    if (choices != null) {
      for (Voice v : choices) {
        if (!localChinese(v)) continue;
        if (best == null || rank(v) > rank(best)) best = v;
      }
    }
    return best != null && engine.setVoice(best) == TextToSpeech.SUCCESS;
  }

  private static int rank(Voice voice) {
    return ("CN".equals(voice.getLocale().getCountry()) ? 1000 : 0) + voice.getQuality();
  }

  private static final class Signal {
    final CountDownLatch done = new CountDownLatch(1);
    boolean success;

    void finish(boolean ok) {
      success = ok;
      done.countDown();
    }

    boolean await(BooleanSupplier cancelled, long timeout) throws InterruptedException {
      long deadline = SystemClock.elapsedRealtime() + timeout;
      while (!cancelled.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) {
        if (done.await(25, TimeUnit.MILLISECONDS)) return success;
      }
      return false;
    }
  }

  private boolean connect(BooleanSupplier cancelled) throws InterruptedException {
    if (engine != null) return true;
    Signal ready = new Signal();
    engine = new TextToSpeech(context, status -> ready.finish(status == TextToSpeech.SUCCESS));
    if (!ready.await(cancelled, 8000) || !selectChinese()) return false;
    engine.setAudioAttributes(new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
    return true;
  }

  /** Returns false only when the caller should play the bundled recording. */
  boolean play(String phrase, BooleanSupplier cancelled) {
    if (cancelled.getAsBoolean()) return true;
    if (unavailable) return false;
    boolean played = false;
    try {
      if (connect(cancelled) && !cancelled.getAsBoolean()) {
        String id = "move-" + ++serial;
        Signal completion = new Signal();
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
          @Override public void onStart(String utterance) {}
          @Override public void onDone(String utterance) {
            if (id.equals(utterance)) completion.finish(true);
          }
          @Override public void onError(String utterance) {
            if (id.equals(utterance)) completion.finish(false);
          }
          @Override public void onStop(String utterance, boolean interrupted) {
            if (id.equals(utterance)) completion.finish(false);
          }
        });
        // speak() just queues synthesis. Only onDone allows the next move or microphone.
        played = engine.speak(sentence(phrase), TextToSpeech.QUEUE_FLUSH, new Bundle(), id)
            == TextToSpeech.SUCCESS && completion.await(cancelled, 12000);
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    } catch (RuntimeException ignored) {
      // A missing voice pack or a disconnected third-party service must not silence the game.
    }
    if (!played) {
      close();
      unavailable = !cancelled.getAsBoolean();
    }
    return played || cancelled.getAsBoolean();
  }

  @Override public void close() {
    unavailable = false;
    if (engine == null) return;
    try {
      engine.stop();
    } catch (RuntimeException ignored) {
    }
    try {
      engine.shutdown();
    } catch (RuntimeException ignored) {
    }
    engine = null;
  }
}
