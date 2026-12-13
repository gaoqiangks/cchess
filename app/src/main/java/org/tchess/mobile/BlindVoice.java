package org.tchess.mobile;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** One foreground turn at a time. Playback and microphone capture never run concurrently. */
final class BlindVoice {
  enum Speaker { SYSTEM, WHOLE_MOVE, RECORDING }

  static final int REQUEST = 317;
  private static final int RATE = 16000;
  private final MainActivity a;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService audio = Executors.newSingleThreadExecutor();
  private final OfflineMoveRecognizer recognizer;
  private final SystemMoveSpeaker systemSpeaker;
  private final RecordedMoves recordedMoves;
  private Speaker actualSpeaker;
  private volatile int inputTicket, speechTicket;
  private int pending;
  private long quietUntil;
  private boolean requesting, requestedContinuous;
  boolean continuous, preparing, listening;
  String feedback = "";

  BlindVoice(MainActivity activity) {
    a = activity;
    recognizer = new OfflineMoveRecognizer(a.getApplicationContext());
    systemSpeaker = new SystemMoveSpeaker(a);
    recordedMoves = new RecordedMoves(a);
  }

  private boolean active() {
    return a.blind && a.foreground && !a.closed && !a.editing && !a.isFinishing();
  }

  private void update() {
    if (active() && a.blindScreen != null) a.blindScreen.refresh();
  }

  boolean speaking() {
    return pending > 0;
  }

  void microphone() {
    if (continuous) {
      toggleContinuous();
    } else if (listening || preparing) {
      pause();
    } else if (!a.voiceTurn()) {
      feedback = "请等到己方行棋";
      update();
    } else authorize(false);
  }

  void toggleContinuous() {
    if (continuous) {
      continuous = false;
      cancelInput();
      feedback = "";
      update();
    } else authorize(true);
  }

  private void authorize(boolean repeat) {
    if (requesting || !active()) return;
    if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      requesting = true;
      requestedContinuous = repeat;
      a.requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQUEST);
    } else begin(repeat);
  }

  void permission(boolean granted) {
    if (!requesting) return;
    requesting = false;
    if (!active()) return;
    if (granted) begin(requestedContinuous);
    else {
      feedback = "请在应用权限中允许使用麦克风";
      update();
    }
  }

  private void begin(boolean repeat) {
    if (!active() || a.blindManual) return;
    feedback = "";
    continuous = repeat;
    if (repeat && (preparing || listening)) cancelInput();
    if (!repeat) interruptSpeech();
    if (pending == 0 && a.voiceTurn() && !preparing && !listening) listen();
    update();
  }

  private void cancelInput() {
    inputTicket++;
    preparing = listening = false;
    if (a.blindScreen != null) a.blindScreen.level(0);
  }

  private void interruptSpeech() {
    speechTicket++;
    pending = 0;
  }

  void pause() {
    continuous = false;
    feedback = "";
    requesting = false;
    cancelInput();
    interruptSpeech();
    update();
  }

  void focusLost() {
    if (!requesting && (preparing || listening || continuous)) pause();
  }

  void leave() {
    pause();
    actualSpeaker = null;
    audio.execute(() -> {
      systemSpeaker.close();
      recordedMoves.close();
      recognizer.close();
    });
  }

  Speaker preferredSpeaker() {
    String choice = a.prefs.text("blindSpeaker", "");
    if ("HUAYAN".equals(choice)) return Speaker.WHOLE_MOVE;
    for (Speaker speaker : Speaker.values()) if (speaker.name().equals(choice)) return speaker;
    // The old flag was only stored when the user explicitly picked a voice.
    if (a.prefs.data.contains("blindSystemSpeech"))
      return a.prefs.flag("blindSystemSpeech", true) ? Speaker.SYSTEM : Speaker.RECORDING;
    return Speaker.WHOLE_MOVE;
  }

  Speaker activeSpeaker() {
    return actualSpeaker == null ? preferredSpeaker() : actualSpeaker;
  }

  void selectSpeaker(Speaker speaker) {
    pause();
    a.prefs.set("blindSpeaker", speaker.name());
    actualSpeaker = null;
    audio.execute(() -> {
      systemSpeaker.close();
      if (speaker != Speaker.WHOLE_MOVE) recordedMoves.close();
    });
    announce(true);
  }

  void close() {
    leave();
    audio.shutdown();
  }

  void announce(boolean replace) {
    if (!active()) return;
    feedback = "";
    Position p = a.game.pos();
    boolean ended = !p.hasMove();
    String text = a.game.ply() == 0
        ? (p.red ? "红方行棋" : "黑方行棋")
        : (p.red ? "黑方" : "红方") + SpokenMove.say(a.game.node().getCnMove());
    if (ended) {
      continuous = false;
      text += p.red ? "黑方胜" : "红方胜";
    } else if (p.checked()) text += "将军";
    speak(text, replace);
  }

  private Speaker play(Speaker choice, String phrase, BooleanSupplier cancelled) {
    if (choice == Speaker.SYSTEM && systemSpeaker.play(phrase, cancelled)) return Speaker.SYSTEM;
    if (cancelled.getAsBoolean()) return null;
    if (choice != Speaker.RECORDING) {
      try {
        recordedMoves.play(phrase, cancelled);
        return Speaker.WHOLE_MOVE;
      } catch (IOException | RuntimeException | LinkageError ex) {
        recordedMoves.close();
      }
    }
    if (cancelled.getAsBoolean()) return null;
    try {
      MoveSpeaker.play(a.getApplicationContext(), phrase, cancelled);
      return Speaker.RECORDING;
    } catch (IOException | RuntimeException ex) {
      return null;
    }
  }

  private void speak(String phrase, boolean replace) {
    cancelInput();
    if (replace) interruptSpeech();
    final int session = speechTicket;
    final Speaker choice = preferredSpeaker();
    pending++;
    update();
    audio.execute(() -> {
      if (session != speechTicket) return;
      // Separate back-to-back moves, including an immediate engine or book reply.
      long gap = quietUntil - SystemClock.elapsedRealtime();
      if (gap > 0) SystemClock.sleep(gap);
      if (session != speechTicket) return;
      Speaker played = play(choice, phrase, () -> session != speechTicket);
      quietUntil = SystemClock.elapsedRealtime() + 280;
      main.post(() -> {
        if (session != speechTicket || !active()) return;
        pending--;
        actualSpeaker = played;
        if (played == null) feedback = "播报失败，请检查音频输出";
        if (pending == 0 && continuous && a.voiceTurn()) listen();
        update();
      });
    });
  }

  private void listen() {
    final int ticket = ++inputTicket;
    final Game game = a.game;
    final Position position = game.pos();
    // Legal move generation temporarily mutates the board. Only touch a private copy on audio.
    final Position dialogue = continuous ? Position.parse(position.fen()) : null;
    preparing = true;
    update();
    audio.execute(() -> {
      try {
        if (ticket != inputTicket) return;
        recognizer.prepare(dialogue != null);
        long rest = quietUntil - SystemClock.elapsedRealtime();
        if (rest > 0) SystemClock.sleep(rest);
        if (ticket != inputTicket) return;
        List<String> words = record(ticket, dialogue);
        if (ticket != inputTicket) return;
        main.post(() -> {
          if (ticket != inputTicket || !active()) return;
          cancelInput();
          if (game != a.game || position != a.game.pos() || speaking()
              || !a.voiceTurn() || !a.hasWindowFocus()) {
            pause();
            return;
          }
          submit(words);
        });
      } catch (IOException | RuntimeException | LinkageError ex) {
        main.post(() -> {
          if (ticket != inputTicket || !active()) return;
          boolean wasListening = listening;
          pause();
          feedback = ex instanceof SecurityException ? "请允许使用麦克风"
              : wasListening ? "麦克风不可用，请重试" : "语音启动失败，请检查麦克风和存储空间";
          update();
        });
      } finally {
        recognizer.endTurn();
      }
    });
  }

  @SuppressLint("MissingPermission") // Only entered from a granted foreground microphone request.
  private List<String> record(int ticket, Position dialogue) throws IOException {
    int channel = AudioFormat.CHANNEL_IN_MONO, encoding = AudioFormat.ENCODING_PCM_16BIT;
    int min = AudioRecord.getMinBufferSize(RATE, channel, encoding);
    if (min <= 0) throw new IOException("不支持录音");
    AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
        RATE, channel, encoding, Math.max(min, RATE * 2));
    try {
      if (ticket != inputTicket) return Collections.emptyList();
      mic.startRecording();
      if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
        throw new IOException("麦克风不可用");
      main.post(() -> {
        if (ticket != inputTicket) return;
        preparing = false;
        listening = true;
        if (a.blindScreen != null) a.blindScreen.ready();
        feedback = "";
        update();
      });
      short[] samples = new short[1280];
      long tapDeadline = SystemClock.elapsedRealtime() + 8000;
      int tapRemaining = RATE * 8;
      while (ticket == inputTicket) {
        if (dialogue == null && (tapRemaining <= 0 || SystemClock.elapsedRealtime() >= tapDeadline))
          break;
        int count = mic.read(samples, 0, samples.length);
        if (count <= 0) throw new IOException("录音中断");
        if (ticket != inputTicket) break;
        if (dialogue == null) tapRemaining -= count;
        int peak = 0;
        for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) samples[i]));
        float level = Math.min(1f, peak / 7200f);
        main.post(() -> {
          if (ticket == inputTicket && a.blindScreen != null) a.blindScreen.level(level);
        });
        if (!recognizer.accept(samples, count)) continue;
        if (dialogue == null) break;
        // A speech endpoint ends a single utterance, not the player's turn. Keep the same
        // microphone open and silently discard silence, chatter, wrong-side and illegal moves.
        List<String> words = recognizer.utterance();
        if (SpokenMove.matchContinuous(dialogue, words) != null) return words;
      }
    } finally {
      mic.release();
    }
    return ticket == inputTicket && dialogue == null ? recognizer.finish() : Collections.emptyList();
  }

  void submit(List<String> words) {
    if (!active() || !a.voiceTurn() || a.blindManual) return;
    if (continuous) {
      if (speaking() || !a.hasWindowFocus()) return;
      String move = SpokenMove.matchContinuous(a.game.pos(), words);
      if (move != null) a.humanMove(move);
      return;
    }
    String move = SpokenMove.match(a.game.pos(), words);
    if (move != null) {
      a.humanMove(move);
      return;
    }
    boolean empty = words == null || words.isEmpty() || words.get(0) == null || words.get(0).trim().isEmpty();
    feedback = empty ? "没听清，请再试一次" : "未匹配到唯一的合法走法，请重说";
    speak(empty ? "没听清请重说" : "走法无效请重说", true);
  }
}
