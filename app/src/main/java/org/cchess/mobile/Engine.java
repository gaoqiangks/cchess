package org.cchess.mobile;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** One serial protocol owner. A new board invalidates all callbacks for the old board. */
final class Engine implements AutoCloseable {
  static final String WEIGHTS_NEEDED =
      BuildConfig.BUNDLED_PIKAFISH ? "请选择有效权重或恢复内置权重" : "请在引擎管理中导入皮卡鱼权重";
  private static final String WEIGHTS_FILE = "pikafish-20260906.nnue";

  static final class Config {
    final String name, path, protocol, options;
    private final String evalFile;
    final int threads, hash, multi;

    Config(
        String name,
        String path,
        String protocol,
        String options,
        int threads,
        int hash,
        int multi) {
      this.name = name;
      this.path = path;
      this.protocol = protocol;
      this.options = options;
      this.threads = threads;
      this.hash = hash;
      this.multi = multi;
      String selected = null;
      for (String line : options.split("\n")) {
        int sep = line.indexOf('=');
        if (sep > 0 && line.substring(0, sep).trim().equalsIgnoreCase("EvalFile")) {
          String value = line.substring(sep + 1).trim();
          selected = value.isEmpty() ? null : value;
        }
      }
      evalFile = selected;
    }

    String key() {
      return path + "\n" + protocol + "\n" + options + "\n" + threads + " " + hash + " " + multi;
    }

    File builtinWeights(Context ctx) {
      String name = evalFile == null ? WEIGHTS_FILE : evalFile;
      File selected = new File(name);
      return selected.isAbsolute() ? selected : new File(ctx.getFilesDir(), name);
    }

    boolean usesBundledWeights() {
      return BuildConfig.BUNDLED_PIKAFISH && path.isEmpty() && evalFile == null;
    }

    boolean needsWeights(Context ctx) {
      if (!path.isEmpty() || usesBundledWeights()) return false;
      File weights = builtinWeights(ctx);
      return !weights.isFile() || weights.length() == 0;
    }
  }

  // The native engine needs a filesystem path. Extract on its worker, never on the UI thread.
  private static File verifiedFile;
  private static long verifiedLength, verifiedTime;

  static synchronized void prepareBundledWeights(Context ctx, File target) throws Exception {
    if (target.equals(verifiedFile)
        && target.length() == verifiedLength
        && target.lastModified() == verifiedTime) return;
    if (!target.isFile() || !validWeights(target)) {
      File temp = new File(target.getParentFile(), WEIGHTS_FILE + ".tmp");
      try {
        try (InputStream in = ctx.getAssets().open("engine/" + WEIGHTS_FILE)) {
          Files.copy(in, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        if (!validWeights(temp)) throw new IOException("内置皮卡鱼权重校验失败，请重新安装应用");
        Files.move(
            temp.toPath(), target.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
        temp.delete();
      }
    }
    verifiedFile = target;
    verifiedLength = target.length();
    verifiedTime = target.lastModified();
  }

  private static boolean validWeights(File file) throws Exception {
    MessageDigest sha = MessageDigest.getInstance("SHA-256");
    try (DigestInputStream in = new DigestInputStream(new FileInputStream(file), sha)) {
      byte[] buffer = new byte[65536];
      while (in.read(buffer) != -1) {}
    }
    String hex = String.format(Locale.ROOT, "%064x", new java.math.BigInteger(1, sha.digest()));
    return hex.equals(BuildConfig.PIKAFISH_SHA256);
  }

  static final class Info {
    int depth, line = 1;
    long time, nps, nodes;
    Integer score;
    boolean mate;
    String pv = "";

    static Info parse(String text) {
      String[] a = text.trim().split("\\s+");
      Info v = new Info();
      try {
        for (int i = 1; i < a.length - 1; i++) {
          switch (a[i]) {
            case "string":
              return null;
            case "depth":
              v.depth = Integer.parseInt(a[++i]);
              break;
            case "multipv":
              v.line = Integer.parseInt(a[++i]);
              break;
            case "time":
              v.time = Long.parseLong(a[++i]);
              break;
            case "nodes":
              v.nodes = Long.parseLong(a[++i]);
              break;
            case "nps":
              v.nps = Long.parseLong(a[++i]);
              break;
            case "score":
              if (i + 2 < a.length && (a[i + 1].equals("mate") || a[i + 1].equals("cp"))) {
                v.mate = a[++i].equals("mate");
                v.score = Integer.valueOf(a[++i]);
              } else if (a[i + 1].matches("-?\\d+")) v.score = Integer.valueOf(a[++i]);
              break;
            case "pv":
              v.pv = String.join(" ", Arrays.copyOfRange(a, i + 1, a.length));
              return v;
            default:
              break;
          }
        }
      } catch (NumberFormatException ignored) {
        return null;
      }
      return v.depth == 0 ? null : v;
    }

    Integer redScore(boolean red) {
      if (score == null) return null;
      int v = mate ? (score < 0 ? -1 : 1) * (30000 - Math.min(1000, Math.abs(score))) : score;
      return red ? v : -v;
    }
  }

  interface Listener {
    default void options(List<String> options) {}

    default void info(Info value) {}

    default void best(String move) {}

    void error(String message);
  }

  private static final String EOF = "\0EOF";
  private final Context ctx;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final AtomicInteger generation = new AtomicInteger();
  private volatile Process process;
  private BufferedWriter input;
  private BlockingQueue<String> output;
  private String profileKey;
  private List<String> options = Collections.emptyList();
  private volatile int moveNow = -1;
  private volatile boolean closed;

  Engine(Context c) {
    ctx = c.getApplicationContext();
  }

  // Run on an I/O worker so that a failed import leaves the previous configuration usable.
  static void verifyBuiltinWeights(Context ctx, File file) throws Exception {
    Config cfg = new Config("皮卡鱼", "", "uci", "EvalFile=" + file.getAbsolutePath(), 1, 16, 1);
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<String> move = new AtomicReference<>("");
    try (Engine probe = new Engine(ctx)) {
      probe.submit(
          cfg,
          Position.START,
          "",
          "depth 1",
          "",
          new Listener() {
            public void best(String value) {
              move.set(value);
              done.countDown();
            }

            public void error(String error) {
              done.countDown();
            }
          });
      if (!done.await(45, TimeUnit.SECONDS)) throw new IOException("验证权重超时，请重试");
      if (!Position.parse(Position.START).legal(move.get()))
        throw new IOException("皮卡鱼无法使用这个文件。请解压官方 2026-09-06 发布包，选择其中的 pikafish.nnue。");
    }
  }

  void cancel() {
    generation.incrementAndGet();
  }

  void moveNow() {
    moveNow = generation.get();
  }

  private void post(int ticket, Runnable action) {
    main.post(
        () -> {
          if (ticket == generation.get() && !closed) action.run();
        });
  }

  void submit(
      Config cfg, String fen, String moves, String go, String restrictedMoves, Listener listener) {
    int ticket = generation.incrementAndGet();
    if (closed) return;
    worker.execute(
        () -> {
          if (ticket != generation.get()) return;
          try {
            if (go != null && cfg.needsWeights(ctx)) throw new IOException(WEIGHTS_NEEDED);
            connect(cfg);
            List<String> copy = new ArrayList<>(options);
            post(ticket, () -> listener.options(copy));
            if (ticket != generation.get() || go == null) return;
            send("position fen " + fen + (moves.isEmpty() ? "" : " moves " + moves));
            boolean ucci = cfg.protocol.equals("ucci");
            if (ucci && !restrictedMoves.isEmpty()) send("banmoves " + restrictedMoves);
            boolean timedUcci = ucci && go.startsWith("movetime ");
            String command = timedUcci ? "infinite" : go;
            send(
                "go "
                    + command
                    + (ucci || restrictedMoves.isEmpty() ? "" : " searchmoves " + restrictedMoves));
            long start = SystemClock.elapsedRealtime();
            long timeLimit = go.startsWith("movetime ") ? Long.parseLong(go.substring(9)) : 0;
            long stopped = 0;
            while (!closed) {
              long elapsed = SystemClock.elapsedRealtime() - start;
              if (stopped == 0
                  && (ticket != generation.get()
                      || moveNow == ticket
                      || timeLimit > 0 && elapsed > timeLimit + (timedUcci ? 0 : 1800))) {
                send("stop");
                stopped = SystemClock.elapsedRealtime();
              }
              if (stopped != 0 && SystemClock.elapsedRealtime() - stopped > 3000)
                throw new IOException("引擎未响应停止指令");
              String line = output.poll(50, TimeUnit.MILLISECONDS);
              if (line == null) continue;
              if (EOF.equals(line)) throw new IOException("引擎进程已退出");
              if (line.startsWith("info ") && ticket == generation.get()) {
                Info info = Info.parse(line);
                if (info != null) post(ticket, () -> listener.info(info));
              } else if (line.startsWith("bestmove") || line.equals("nobestmove")) {
                String[] tokens = line.split("\\s+");
                String m = tokens.length > 1 ? tokens[1] : "";
                post(ticket, () -> listener.best(m));
                return;
              }
            }
          } catch (Exception e) {
            disconnect();
            post(
                ticket,
                () -> listener.error(e.getMessage() == null ? e.toString() : e.getMessage()));
          }
        });
  }

  private void connect(Config cfg) throws Exception {
    if (cfg.key().equals(profileKey) && process != null && process.isAlive()) return;
    disconnect();
    File dir = ctx.getFilesDir();
    boolean built = cfg.path.isEmpty();
    if (cfg.usesBundledWeights()) prepareBundledWeights(ctx, cfg.builtinWeights(ctx));
    File exe =
        built
            ? new File(ctx.getApplicationInfo().nativeLibraryDir, "libpikafish.so")
            : new File(cfg.path);
    if (!exe.isFile() || !exe.canExecute()) throw new IOException("此引擎未安装，或不兼容设备架构");
    if (closed) throw new IOException("引擎已关闭");
    Process p =
        new ProcessBuilder(exe.getAbsolutePath()).directory(dir).redirectErrorStream(true).start();
    process = p;
    BlockingQueue<String> lines = new LinkedBlockingQueue<>(4096);
    output = lines;
    input = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8));
    Thread reader =
        new Thread(
            () -> {
              try (BufferedReader r =
                  new BufferedReader(
                      new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String s;
                while ((s = r.readLine()) != null) lines.put(s.trim());
              } catch (Exception ignored) {
              } finally {
                lines.offer(EOF);
              }
            },
            "engine-output");
    reader.setDaemon(true);
    reader.start();
    send(cfg.protocol);
    ArrayList<String> opts = new ArrayList<>();
    await(cfg.protocol + "ok", opts);
    option(cfg, "Threads", String.valueOf(cfg.threads));
    option(cfg, "Hash", String.valueOf(cfg.hash));
    if (cfg.multi > 1 || opts.stream().anyMatch(x -> x.contains("MultiPV")))
      option(cfg, "MultiPV", String.valueOf(cfg.multi));
    for (String line : cfg.options.split("\n")) {
      int sep = line.indexOf('=');
      if (sep <= 0) continue;
      String name = line.substring(0, sep).trim();
      if (!built || !name.equalsIgnoreCase("EvalFile"))
        option(cfg, name, line.substring(sep + 1).trim());
    }
    if (built && !cfg.needsWeights(ctx)) option(cfg, "EvalFile", cfg.builtinWeights(ctx).getPath());
    send("isready");
    await("readyok", null);
    profileKey = cfg.key();
    options = opts;
  }

  private void option(Config cfg, String name, String value) throws IOException {
    if (name.contains("\r") || value.contains("\r")) return;
    send(
        cfg.protocol.equals("uci")
            ? "setoption name " + name + " value " + value
            : "setoption " + name + " " + value);
  }

  private void await(String expected, List<String> opts) throws Exception {
    long end = SystemClock.elapsedRealtime() + 15000;
    while (!closed && SystemClock.elapsedRealtime() < end) {
      String s = output.poll(100, TimeUnit.MILLISECONDS);
      if (s == null) continue;
      if (s.equals(expected)) return;
      if (s.equals(EOF)) throw new IOException("引擎启动失败，请检查协议和架构");
      if (opts != null && s.startsWith("option ")) opts.add(s);
    }
    throw new IOException("等待 " + expected + " 超时，请检查引擎协议");
  }

  private void send(String s) throws IOException {
    input.write(s);
    input.newLine();
    input.flush();
  }

  private void disconnect() {
    Process p = process;
    process = null;
    profileKey = null;
    if (p != null) {
      p.destroyForcibly();
      try {
        p.getInputStream().close();
      } catch (IOException ignored) {
      }
    }
  }

  public void close() {
    closed = true;
    cancel();
    Process p = process;
    if (p != null) p.destroyForcibly();
    worker.shutdownNow();
  }
}
