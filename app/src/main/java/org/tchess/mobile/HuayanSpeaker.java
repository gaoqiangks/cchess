package org.tchess.mobile;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Piper Huayan Medium, confined to the blindfold audio worker. No Android TTS service needed. */
final class HuayanSpeaker implements AutoCloseable {
  static final int RATE = 22050;
  private static final String MODEL = "voice/zh_CN-huayan-medium.onnx";
  private static final int BOS = 1, EOS = 2, SPACE = 3, COMMA = 8, PERIOD = 10;
  private final Context context;
  private final Map<Character, int[]> phones = new HashMap<>();
  private OrtSession session;

  HuayanSpeaker(Context context) {
    this.context = context.getApplicationContext();
  }

  private void loadPhones() throws IOException {
    // Each row contains the character, its Mandarin transcription and Huayan token IDs.
    // Use the game's fixed vocabulary to handle 卒, 将 / 将军 and 重说 without a general dictionary.
    try (BufferedReader in = new BufferedReader(new InputStreamReader(
        context.getAssets().open("voice/huayan-phones.txt"), StandardCharsets.UTF_8))) {
      String line;
      while ((line = in.readLine()) != null) {
        String[] row = line.split(" ");
        int[] ids = new int[row.length - 2];
        for (int j = 0; j < ids.length; j++) ids[j] = Integer.parseInt(row[j + 2]);
        phones.put(row[0].charAt(0), ids);
      }
    }
  }

  long[] encode(String phrase) throws IOException {
    if (phones.isEmpty()) loadPhones();
    String sentence = SpokenMove.sentence(phrase);
    if (sentence.length() < 2 || sentence.length() > 32) throw new IOException("无效的报招内容");
    // Piper inserts a zero pad after the start symbol and after each phone.
    int count = 3;
    for (int i = 0; i < sentence.length(); i++) {
      char c = sentence.charAt(i);
      if (c == '。' || c == '，') count += 2;
      else {
        int[] syllable = phones.get(c);
        if (syllable == null) throw new IOException("未收录的报招字符：" + c);
        count += syllable.length * 2 + (i > 0 ? 2 : 0);
      }
    }
    LongBuffer ids = LongBuffer.allocate(count);
    ids.put(BOS).put(0);
    for (int i = 0; i < sentence.length(); i++) {
      char c = sentence.charAt(i);
      if (c == '。') ids.put(PERIOD).put(0);
      else if (c == '，') ids.put(COMMA).put(0);
      else {
        if (i > 0) ids.put(SPACE).put(0);
        for (int id : phones.get(c)) ids.put(id).put(0);
      }
    }
    ids.put(EOS);
    return ids.array();
  }

  private OrtSession load(OrtEnvironment env) throws IOException, OrtException {
    // The uncompressed APK asset can be mapped without a second copy in storage or the Java heap.
    try (AssetFileDescriptor fd = context.getAssets().openFd(MODEL);
        FileInputStream file = new FileInputStream(fd.getFileDescriptor());
        OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
      ByteBuffer model = file.getChannel().map(
          FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getLength());
      options.setIntraOpNumThreads(3);
      options.setInterOpNumThreads(1);
      options.setCPUArenaAllocator(false);
      options.setMemoryPatternOptimization(false);
      options.addConfigEntry("session.intra_op.allow_spinning", "0");
      return env.createSession(model, options);
    }
  }

  byte[] synthesize(String phrase, BooleanSupplier cancelled) throws IOException, OrtException {
    if (cancelled.getAsBoolean()) return null;
    long[] tokens = encode(phrase);
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    if (session == null) session = load(env);
    if (cancelled.getAsBoolean()) return null;
    try (OnnxTensor text = OnnxTensor.createTensor(env, LongBuffer.wrap(tokens), new long[] {1, tokens.length});
        OnnxTensor length = OnnxTensor.createTensor(env, new long[] {tokens.length});
        OnnxTensor scales = OnnxTensor.createTensor(env, new float[] {.55f, 1.15f, .36f})) {
      Map<String, OnnxTensor> inputs = new HashMap<>();
      inputs.put("input", text);
      inputs.put("input_lengths", length);
      inputs.put("scales", scales);
      try (OrtSession.Result result = session.run(inputs)) {
        if (cancelled.getAsBoolean()) return null;
        FloatBuffer samples = ((OnnxTensor) result.get(0)).getFloatBuffer();
        int n = samples.remaining();
        if (n < RATE / 10 || n > RATE * 12) throw new IOException("语音长度异常");
        float peak = 0;
        for (int i = 0; i < n; i++) peak = Math.max(peak, Math.abs(samples.get(i)));
        if (!Float.isFinite(peak) || peak < .0001f) throw new IOException("没有可用的播报声音");
        ByteBuffer pcm = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN);
        float gain = 28000f / peak;
        while (samples.hasRemaining()) pcm.putShort((short) (samples.get() * gain));
        return pcm.array();
      }
    }
  }

  void play(String phrase, BooleanSupplier cancelled) throws IOException, OrtException {
    byte[] data = synthesize(phrase, cancelled);
    if (data != null) MoveSpeaker.playPcm(context, data, RATE, cancelled);
  }

  @Override public void close() {
    if (session == null) return;
    try {
      session.close();
    } catch (OrtException ignored) {
    } finally {
      session = null;
    }
  }
}
