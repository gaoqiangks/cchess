package org.tchess.mobile;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.function.BooleanSupplier;

/** Offline Mandarin prompts. Called only on the voice worker, never on the UI thread. */
final class MoveSpeaker {
  private static final int RATE = 16000;
  private static final String SYLLABLES = "居马炮象士帅将兵卒一二三四五六七八九前中后进退平胜";
  private static final String[] WORDS = {"红方", "黑方", "行棋", "将军", "没听清", "请重说", "走法无效"};

  private MoveSpeaker() {}

  private static String token(String text, int start) throws IOException {
    // Match the entire word first: 将军 starts with jiāng, but the black general is jiàng.
    for (String word : WORDS) if (text.startsWith(word, start)) return word;
    char c = text.charAt(start);
    if (SYLLABLES.indexOf(c) < 0) throw new IOException("无法播报的字符：" + c);
    return String.valueOf(c);
  }

  private static int pauseMs(String previous, String current) {
    if (previous.isEmpty()) return 0;
    if (previous.equals("红方") || previous.equals("黑方"))
      return current.equals("行棋") || current.equals("胜") ? 60 : 80;
    return current.length() > 1 ? 110 : 0;
  }

  static byte[] pcm(Context context, String phrase) throws IOException {
    String text = SpokenMove.say(phrase).replace('相', '象').replace('仕', '士').replace('紅', '红');
    if (text.isEmpty() || text.length() > 32) throw new IOException("无效的报招内容");
    ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
    byte[] buffer = new byte[8192];
    String previous = "";
    for (int i = 0; i < text.length(); ) {
      String word = token(text, i);
      int silence = pauseMs(previous, word) * (RATE / 1000) * 2;
      if (silence > 0) out.write(new byte[silence]);
      int start = out.size();
      try (InputStream clip = context.getAssets().open("voice/prompts/" + word + ".pcm")) {
        int n;
        while ((n = clip.read(buffer)) != -1) out.write(buffer, 0, n);
      }
      if (out.size() == start || (out.size() & 1) != 0) throw new IOException("报招音频损坏：" + word);
      previous = word;
      i += word.length();
    }
    return out.toByteArray();
  }

  static void play(Context context, String phrase, BooleanSupplier cancelled) throws IOException {
    if (cancelled.getAsBoolean()) return;
    playPcm(context, pcm(context, phrase), RATE, cancelled);
  }

  static void playPcm(Context context, byte[] data, int rate, BooleanSupplier cancelled) throws IOException {
    if (cancelled.getAsBoolean()) return;
    AudioManager manager = context.getSystemService(AudioManager.class);
    if (manager == null || manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).length == 0)
      throw new IOException("没有可用的音频输出设备");
    AudioTrack track = null;
    try {
      track =
          new AudioTrack.Builder()
              .setAudioAttributes(
                  new AudioAttributes.Builder()
                      .setUsage(AudioAttributes.USAGE_MEDIA)
                      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                      .build())
              .setAudioFormat(
                  new AudioFormat.Builder()
                      .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                      .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                      .setSampleRate(rate)
                      .build())
              .setTransferMode(AudioTrack.MODE_STATIC)
              .setBufferSizeInBytes(data.length)
              .build();
      if (track.write(ByteBuffer.wrap(data), data.length, AudioTrack.WRITE_BLOCKING) != data.length)
        throw new IOException("无法加载报招音频");
      if (cancelled.getAsBoolean()) return;
      track.play();
      int frames = data.length / 2;
      // A lost route can leave the playback head stationary. Bound the wait in that case.
      long deadline = SystemClock.elapsedRealtime() + frames * 1000L / rate + 1500;
      while (track.getPlaybackHeadPosition() < frames) {
        if (cancelled.getAsBoolean()) return;
        if (SystemClock.elapsedRealtime() >= deadline) throw new IOException("报招播放超时");
        Thread.sleep(20);
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException ex) {
      throw new IOException("无法播放报招音频", ex);
    } finally {
      if (track != null) track.release();
    }
  }
}
