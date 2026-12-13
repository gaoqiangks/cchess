package org.tchess.mobile;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;

/** Whole-move recordings. Decoding and playback run on the blindfold audio worker. */
final class RecordedMoves implements AutoCloseable {
  static final int RATE = 24000;
  private static final int BYTES_PER_MS = 2 * RATE / 1000;
  private final Context context;
  // Keep frequent prompts and recent moves, without loading the entire set into memory.
  private final LruCache<String, byte[]> cache = new LruCache<String, byte[]>(1024 * 1024) {
    @Override protected int sizeOf(String key, byte[] data) { return data.length; }
  };

  RecordedMoves(Context context) {
    this.context = context.getApplicationContext();
  }

  static String[] clips(String phrase) {
    String text = SpokenMove.say(phrase).replace('居', '车').replace('匠', '将')
        .replace('相', '象').replace('仕', '士').replace('紅', '红');
    // Split only a terminal announcement. 将 in 将五平六 belongs to the move.
    String tail = "";
    if (text.endsWith("将军")) tail = "将军";
    else if (text.endsWith("红方胜") || text.endsWith("黑方胜"))
      tail = text.substring(text.length() - 3);
    text = text.substring(0, text.length() - tail.length());
    ArrayList<String> parts = new ArrayList<>(3);
    if (text.length() == 6 && (text.startsWith("红方") || text.startsWith("黑方"))) {
      parts.add(text.substring(0, 2));
      text = text.substring(2);
    }
    if (!text.isEmpty()) parts.add(text);
    if (!tail.isEmpty()) parts.add(tail);
    return parts.toArray(new String[0]);
  }

  byte[] pcm(String phrase, BooleanSupplier cancelled) throws IOException {
    String[] parts = clips(phrase);
    if (parts.length == 0) throw new IOException("无效的报招内容");
    ByteArrayOutputStream output = new ByteArrayOutputStream(128 * 1024);
    for (int i = 0; i < parts.length; i++) {
      if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) return null;
      String part = parts[i];
      if (!part.matches("[一-龥]{2,7}")) throw new IOException("无效的报招内容");
      byte[] samples = cache.get(part);
      if (samples == null) {
        samples = decode(part, cancelled);
        if (samples == null) return null;
        cache.put(part, samples);
      }
      if (i > 0) {
        boolean afterSide = parts[i - 1].equals("红方") || parts[i - 1].equals("黑方");
        output.write(new byte[(afterSide ? 80 : 120) * BYTES_PER_MS]);
      }
      output.write(samples);
    }
    return output.toByteArray();
  }

  void play(String phrase, BooleanSupplier cancelled) throws IOException {
    byte[] samples = pcm(phrase, cancelled);
    if (samples != null) MoveSpeaker.playPcm(context, samples, RATE, cancelled);
  }

  private byte[] decode(String part, BooleanSupplier cancelled) throws IOException {
    MediaExtractor extractor = new MediaExtractor();
    try (AssetFileDescriptor file = context.getAssets().openFd("voice/moves/" + part + ".ogg")) {
      extractor.setDataSource(file.getFileDescriptor(), file.getStartOffset(), file.getLength());
      if (extractor.getTrackCount() != 1) throw new IOException("报招音轨异常：" + part);
      extractor.selectTrack(0);
      MediaFormat format = extractor.getTrackFormat(0);
      if (!MediaFormat.MIMETYPE_AUDIO_VORBIS.equals(format.getString(MediaFormat.KEY_MIME)))
        throw new IOException("报招编码异常：" + part);
      MediaCodec codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_VORBIS);
      try {
        codec.configure(format, null, null, 0);
        codec.start();
        return readPcm(extractor, codec, cancelled);
      } finally {
        codec.release();
      }
    } catch (IllegalArgumentException | IllegalStateException ex) {
      throw new IOException("无法解码报招音频：" + part, ex);
    } finally {
      extractor.release();
    }
  }

  private static byte[] readPcm(MediaExtractor extractor, MediaCodec codec,
      BooleanSupplier cancelled) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream(65536);
    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    boolean inputDone = false;
    long deadline = SystemClock.elapsedRealtime() + 5000;
    while (true) {
      if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) return null;
      if (SystemClock.elapsedRealtime() >= deadline) throw new IOException("报招解码超时");
      // Keep feeding the decoder while it buffers. Drain it even after the final input packet.
      int input = inputDone ? -1 : codec.dequeueInputBuffer(0);
      if (input >= 0) {
        ByteBuffer buffer = codec.getInputBuffer(input);
        if (buffer == null) throw new IOException("无法写入报招音频");
        buffer.clear();
        int size = extractor.readSampleData(buffer, 0);
        if (size < 0) {
          codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
          inputDone = true;
        } else {
          codec.queueInputBuffer(input, 0, size, extractor.getSampleTime(), 0);
          extractor.advance();
        }
      }
      int index = codec.dequeueOutputBuffer(info, input >= 0 ? 0 : 5000);
      if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        MediaFormat format = codec.getOutputFormat();
        if (format.getInteger(MediaFormat.KEY_SAMPLE_RATE) != RATE
            || format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != 1
            || (format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                && format.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT))
          throw new IOException("报招音频格式异常");
      } else if (index >= 0) {
        try {
          if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
            ByteBuffer buffer = codec.getOutputBuffer(index);
            if (buffer == null || info.size > 8000 * BYTES_PER_MS - output.size())
              throw new IOException("报招音频长度异常");
            byte[] block = new byte[info.size];
            buffer.position(info.offset);
            buffer.get(block);
            output.write(block);
          }
        } finally {
          codec.releaseOutputBuffer(index, false);
        }
        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
      }
    }
    if (output.size() == 0 || (output.size() & 1) != 0) throw new IOException("报招音频损坏");
    return output.toByteArray();
  }

  @Override public void close() {
    cache.evictAll();
  }
}
