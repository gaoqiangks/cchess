package org.tchess.mobile;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.sojourners.chess.model.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
  Ui ui;
  Preferences prefs;
  Session session;
  Game game, parentGame;
  Books books;
  Engine engine;
  DocumentActions files;
  Menus menus;
  BoardView board;
  private LinearLayout root, body, boardArea, detail, header, editorArea;
  private FrameLayout panel;
  private TextView status, summary, modeButton, analyseButton;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor(),
      bookWorker = Executors.newSingleThreadExecutor();
  private final TreeMap<Integer, Engine.Info> lines = new TreeMap<>();
  private Books.Result candidates = new Books.Result();
  List<String> engineOptions = new ArrayList<>();
  private final Set<String> excluded = new LinkedHashSet<>();
  private final Runnable saveJob = this::persist;
  private final Runnable infoPaint = this::paintInfo;

  private void paintInfo() {
    if (!editing) {
      updateStatus();
      if (tab == 1) drawPanel();
    }
  }

  private SoundPool sound;
  private final Map<String, Integer> sounds = new HashMap<>();

  enum Mode {
    BOTH_HUMAN,
    HUMAN_RED,
    HUMAN_BLACK,
    BOTH_ENGINE
  }

  Mode mode = Mode.HUMAN_RED;
  boolean analysis, paused, foreground, closed, editing, playing, scoring;
  boolean scratchFlip;
  private boolean once, thinking;
  private int scoreOrigin, selected = -1, tab;
  private volatile int epoch;
  private long lastPaint;
  private char[][] draft;
  private boolean draftRed;
  private char brush = '~';
  private int editSelected = -1;
  String message = "";
  InstalledEngines.Entry pendingActivation;
  private boolean landscape;
  private String lastSuggestion = "";

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    ui = new Ui(this);
    prefs = new Preferences(this);
    books = new Books(this, prefs);
    if (!prefs.list("engineIds").isEmpty())
      try {
        EnginePacks.register(this, prefs, null);
      } catch (Exception ignored) {
      }
    engine = new Engine(this);
    session = new Session(this);
    game = session.restore();
    files = new DocumentActions(this);
    menus = new Menus(this);
    files.restore(state);
    mode = Mode.values()[Math.min(3, Math.max(0, prefs.number("modePlay", 1)))];
    if (state != null && state.containsKey("draft")) {
      Position p = Position.parse(state.getString("draft"));
      draft = p.cells;
      draftRed = p.red;
      editing = true;
    }
    if (state != null && state.containsKey("providerPath"))
      pendingActivation =
          new InstalledEngines.Entry(
              state.getString("providerName"),
              state.getString("providerPath"),
              state.getString("providerPackage"));
    paused = game.ply() > 0;
    sound =
        new SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
            .build();
    String[] names = {"move", "capture", "check", "win", "click"};
    int[] ids = {R.raw.move, R.raw.capture, R.raw.check, R.raw.win, R.raw.click};
    for (int i = 0; i < names.length; i++) sounds.put(names[i], sound.load(this, ids[i], 1));
    makeLayout();
    if (state == null) handleIntent(getIntent());
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    handleIntent(intent);
  }

  private void handleIntent(Intent intent) {
    if (Intent.ACTION_SEND.equals(intent.getAction())) {
      Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
      if (u != null && "content".equals(u.getScheme())) root.post(() -> files.image(u));
    }
  }

  private boolean landscape() {
    Configuration cfg = getResources().getConfiguration();
    return cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        || prefs.flag("tile", false) && cfg.screenWidthDp >= 580;
  }

  void makeLayout() {
    int theme = prefs.number("theme", 0);
    Ui.theme(theme);
    setTheme(
        theme == 3
            ? android.R.style.Theme_Material_NoActionBar
            : android.R.style.Theme_Material_Light_NoActionBar);
    landscape = landscape();
    root = ui.col();
    root.setBackgroundColor(Ui.PAPER);
    setContentView(root);
    getWindow().setStatusBarColor(Ui.PAPER);
    getWindow().setNavigationBarColor(Ui.PAPER);
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            theme == 3
                ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener(
          (v, in) -> {
            android.graphics.Insets s =
                in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return in;
          });
    }
    header = ui.bar(root, 49);
    renderHeader();
    ui.line(root);
    body = landscape ? ui.row() : ui.col();
    root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
    boardArea = ui.col();
    detail = ui.col();
    if (landscape) {
      body.addView(boardArea, new LinearLayout.LayoutParams(0, -1, 1.13f));
      body.addView(detail, new LinearLayout.LayoutParams(0, -1, 1));
    } else {
      body.addView(boardArea, new LinearLayout.LayoutParams(-1, ui.d(350)));
      body.addView(detail, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    board =
        new BoardView(
            this,
            prefs,
            new BoardView.Input() {
              public void tap(int i) {
                tapBoard(i);
              }

              public void drag(int from, int to) {
                if (editing) {
                  draft[to / 9][to % 9] = draft[from / 9][from % 9];
                  draft[from / 9][from % 9] = ' ';
                  editSelected = -1;
                  drawBoard();
                } else if (canTouch() && game.pos().at(from) != ' ' && game.pos().legal(from, to))
                  humanMove(Position.move(from, to));
              }

              public void menu() {
                if (editing) editorTools();
                else menus.position();
              }
            });
    board.flipped = prefs.flag("flip", false);
    board.setOnDragListener(
        (view, event) -> {
          switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
              return event.getClipDescription() != null
                  && event.getClipDescription().hasMimeType("image/*");
            case DragEvent.ACTION_DROP:
              ClipData data = event.getClipData();
              if (data == null || data.getItemCount() == 0) return false;
              Uri image = data.getItemAt(0).getUri();
              if (image == null || !"content".equals(image.getScheme())) return false;
              files.image(image, requestDragAndDropPermissions(event));
              return true;
            default:
              return true;
          }
        });
    boardArea.addView(board, new LinearLayout.LayoutParams(-1, 0, 1));
    if (!landscape)
      body.addOnLayoutChangeListener(
          (v, l, t, r, b, ol, ot, or, ob) -> {
            if (isInPictureInPictureMode()) return;
            int h = b - t, w = r - l;
            int reserve = ui.d(editing ? 205 : 224);
            int desired = Math.max(ui.d(125), Math.min(Math.round(w * 1.109f), h - reserve));
            if (boardArea.getLayoutParams().height != desired) {
              LinearLayout.LayoutParams lp =
                  (LinearLayout.LayoutParams) boardArea.getLayoutParams();
              lp.height = desired;
              boardArea.setLayoutParams(lp);
            }
          });
    if (editing) {
      renderEditor();
      drawBoard();
      return;
    }
    LinearLayout statusRow = ui.bar(landscape ? detail : boardArea, 27);
    if (!prefs.flag("status", true)) statusRow.setVisibility(View.GONE);
    status = ui.label("", 13, Ui.INK);
    status.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    statusRow.addView(status, new LinearLayout.LayoutParams(0, -1, 1));
    summary = ui.label("", 12, Ui.MUTED);
    statusRow.addView(summary);
    LinearLayout controls = ui.bar(detail, 43);
    modeButton = ui.button(modeText(), true, () -> menus.mode());
    ui.cell(controls, modeButton);
    analyseButton = ui.button("分析", false, this::toggleAnalysis);
    ui.cell(controls, analyseButton);
    ui.rowButton(
        controls,
        "摆子",
        false,
        () -> enterEditor(Position.copy(game.pos().cells), game.pos().red, false));
    ui.rowButton(controls, "识图", false, () -> files.pick(DocumentActions.IMAGE));
    LinearLayout nav = ui.bar(detail, 39);
    ui.rowButton(nav, "悔棋", false, () -> browse(Math.max(0, game.ply() - (engineSide() ? 1 : 2))));
    ui.rowButton(nav, "首局", false, () -> browse(0));
    ui.rowButton(nav, "上一着", false, () -> browse(Math.max(0, game.ply() - 1)));
    ui.rowButton(nav, "下一着", false, () -> browse(game.ply() + 1));
    ui.rowButton(nav, "末局", false, () -> browse(Integer.MAX_VALUE));
    LinearLayout tabs = ui.bar(detail, 39);
    String[] labels = {"棋谱", "引擎", "开局库", "局势图"};
    for (int i = 0; i < labels.length; i++) {
      final int j = i;
      TextView v = ui.label(labels[i], 14, i == tab ? Ui.GREEN : Ui.MUTED);
      v.setGravity(Gravity.CENTER);
      if (i == tab) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
      v.setOnClickListener(
          x -> {
            tab = j;
            makeLayout();
            if (j == 2) inspectBooks();
          });
      ui.cell(tabs, v);
    }
    ui.line(detail);
    panel = new FrameLayout(this);
    detail.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1));
    drawBoard();
    updateStatus();
    drawPanel();
  }

  private void renderHeader() {
    header.removeAllViews();
    TextView heading =
        ui.title(editing ? "编辑局面" : parentGame != null ? "推演棋盘" : "TCHESS", editing ? 21 : 25);
    heading.setLetterSpacing(editing ? 0 : .045f);
    heading.setPadding(ui.d(8), 0, 0, 0);
    header.addView(heading, new LinearLayout.LayoutParams(0, -1, 1));
    if (editing) {
      header.addView(ui.button("取消", false, this::cancelEditor), ui.d(62), -1);
      header.addView(ui.button("完成", true, this::finishEditor), ui.d(66), -1);
    } else {
      if (parentGame != null)
        header.addView(ui.button("返回主局", false, this::exitStudy), ui.d(81), -1);
      header.addView(ui.button("棋谱库", false, () -> files.library()), ui.d(69), -1);
      header.addView(ui.button("菜单", false, () -> menus.main()), ui.d(57), -1);
    }
  }

  @Override
  public void onConfigurationChanged(Configuration c) {
    super.onConfigurationChanged(c);
    makeLayout();
    if (isInPictureInPictureMode()) showPipBoard();
  }

  @Override
  public void onPictureInPictureModeChanged(boolean pip, Configuration c) {
    super.onPictureInPictureModeChanged(pip, c);
    if (pip) showPipBoard();
    else makeLayout();
  }

  private void showPipBoard() {
    header.setVisibility(View.GONE);
    detail.setVisibility(View.GONE);
    body.setOrientation(LinearLayout.VERTICAL);
    boardArea.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
    for (int i = 0; i < boardArea.getChildCount(); i++)
      if (boardArea.getChildAt(i) != board) boardArea.getChildAt(i).setVisibility(View.GONE);
  }

  String modeText() {
    switch (mode) {
      case HUMAN_RED:
        return "人执红";
      case HUMAN_BLACK:
        return "人执黑";
      case BOTH_ENGINE:
        return "机机对弈";
      default:
        return "双方手动";
    }
  }

  private void updateStatus() {
    if (editing || status == null) return;
    String turn = game.pos().red ? "红方" : "黑方";
    status.setText(
        (parentGame == null ? "" : "推演 · ")
            + turn
            + (game.pos().checked() ? "应将" : "行棋")
            + (thinking ? "  ·  计算中" : paused ? "  ·  已暂停" : ""));
    String s = message.isEmpty() ? "第 " + (game.ply() / 2 + 1) + " 回合" : message;
    Engine.Info info = lines.get(1);
    if (thinking && info != null && info.depth > 0)
      s = "深度 " + info.depth + "   " + score(info.redScore(game.pos().red));
    summary.setSingleLine(true);
    summary.setMaxWidth(ui.d(205));
    summary.setText(prefs.flag("status", true) ? s : "");
    modeButton.setText(modeText());
    analyseButton.setText(analysis ? "停止分析" : "分析");
  }

  void drawBoard() {
    board.position = editing ? new Position(draft, draftRed) : game.pos();
    board.selected = editing ? editSelected : selected;
    board.targets =
        (!editing && selected >= 0) ? game.pos().targets(selected) : Collections.emptyList();
    board.lastMove = editing || game.node().getMove() == null ? "" : game.node().getMove();
    List<String> branches = new ArrayList<>(),
        hints = new ArrayList<>(),
        replies = new ArrayList<>();
    if (!editing) {
      if (game.node().getList().size() > 1)
        for (ManualRecord m : game.node().getList()) branches.add(m.getMove());
      for (Engine.Info info : lines.values()) {
        String[] pv = info.pv.split(" ");
        if (validMove(pv[0])) {
          hints.add(pv[0]);
          replies.add(pv.length > 1 && validMove(pv[1]) ? pv[1] : "");
        }
      }
    }
    board.branches = branches;
    board.hints = hints;
    board.replies = replies;
    board.invalidate();
  }

  private static boolean validMove(String s) {
    return s != null && s.matches("[a-i][0-9][a-i][0-9]");
  }

  private void drawPanel() {
    if (editing || panel == null) return;
    panel.removeAllViews();
    if (tab == 3) {
      panel.addView(new ChartView(this, game.line(), game.ply(), this::browse));
      return;
    }
    if (tab == 0) {
      drawManual();
      return;
    }
    ScrollView scroll = new ScrollView(this);
    LinearLayout l = ui.col();
    l.setPadding(ui.d(10), ui.d(4), ui.d(10), ui.d(5));
    panel.addView(scroll);
    scroll.addView(l);
    if (tab == 1) {
      LinearLayout r = ui.bar(l, 39);
      ui.rowButton(r, "引擎设置", false, () -> menus.engine());
      ui.rowButton(r, "立即出招", false, this::immediate);
      ui.rowButton(r, "换一招", false, this::alternative);
      l.addView(ui.title(prefs.engine().name, 16));
      if (lines.isEmpty())
        l.addView(ui.label(message.isEmpty() ? "点击「分析」查看当前局面的评分和变化。" : message, 14, Ui.MUTED));
      for (Engine.Info v : lines.values()) {
        String meta =
            "线路 "
                + v.line
                + "    深度 "
                + v.depth
                + "    "
                + score(v.redScore(game.pos().red))
                + "    "
                + v.time
                + " ms";
        l.addView(ui.label(meta, 14, Ui.GREEN));
        TextView moves = ui.label(pvText(v.pv), 16, Ui.INK);
        moves.setPadding(0, ui.d(3), 0, ui.d(3));
        l.addView(moves);
        l.addView(ui.label(v.nodes + " 节点    " + v.nps + " 节点/秒", 12, Ui.MUTED));
        moves.setOnClickListener(
            x -> {
              String first = v.pv.split(" ")[0];
              if (game.pos().legal(first)) humanMove(first);
            });
        ui.line(l);
      }
    } else {
      LinearLayout r = ui.bar(l, 39);
      ui.rowButton(r, "库招设置", false, () -> menus.bookSettings());
      ui.rowButton(r, "本地库管理", false, () -> menus.bookList());
      if (candidates.rows.isEmpty()) l.addView(ui.label("当前局面暂无库招", 14, Ui.MUTED));
      for (String e : candidates.errors) l.addView(ui.label(e, 13, Ui.ACCENT));
      for (BookData b : candidates.rows) {
        TextView t =
            ui.label(
                game.pos().notation(b.getMove())
                    + "    "
                    + b.getScore()
                    + " 分    "
                    + b.getWinRate()
                    + "%    "
                    + b.getSource(),
                15,
                Ui.INK);
        t.setPadding(0, ui.d(5), 0, 0);
        t.setOnClickListener(x -> humanMove(b.getMove()));
        l.addView(t);
        l.addView(
            ui.label(
                "胜 "
                    + b.getWinNum()
                    + "   和 "
                    + b.getDrawNum()
                    + "   负 "
                    + b.getLoseNum()
                    + "   "
                    + (b.getNote() == null ? "" : b.getNote()),
                12,
                Ui.MUTED));
        ui.line(l);
      }
    }
  }

  private void drawManual() {
    LinearLayout container = ui.col();
    panel.addView(container);
    LinearLayout bar = ui.bar(container, 36);
    ui.rowButton(bar, "注解", false, () -> menus.note());
    ui.rowButton(bar, "变招 " + game.node().getList().size(), false, () -> menus.branches());
    ui.rowButton(bar, playing ? "停止播放" : "播放", false, this::playback);
    ui.rowButton(bar, scoring ? "停止打分" : "打分", false, this::scoreLine);
    String remark = game.node().getRemark();
    if (remark != null && !remark.isEmpty()) {
      TextView note = ui.label(remark, prefs.number("noteSize", 15), Ui.ACCENT);
      note.setPadding(ui.d(12), ui.d(3), ui.d(12), ui.d(3));
      note.setMaxLines(2);
      note.setOnClickListener(v -> menus.note());
      container.addView(note);
    }
    List<ManualRecord> line = game.line();
    ListView list = new ListView(this);
    list.setDividerHeight(1);
    ArrayAdapter<ManualRecord> adapter =
        new ArrayAdapter<ManualRecord>(this, android.R.layout.simple_list_item_1, line) {
          @Override
          public View getView(int i, View old, ViewGroup parent) {
            TextView t = old instanceof TextView ? (TextView) old : ui.label("", 15, Ui.INK);
            ManualRecord m = getItem(i);
            String label =
                i == 0
                    ? "开始局面"
                    : ((i + 1) / 2)
                        + (i % 2 == 1 ? "．" : "…  ")
                        + (m.getCnMove() == null ? m.getMove() : m.getCnMove());
            t.setText(
                label
                    + (m.getScore() == null ? "" : "     " + score(m.getScore()))
                    + (m.getRemark() == null || m.getRemark().isEmpty() ? "" : "    ✎"));
            t.setPadding(ui.d(16), ui.d(8), ui.d(12), ui.d(8));
            t.setBackgroundColor(i == game.ply() ? Ui.ACTIVE : Color.TRANSPARENT);
            t.setTextColor(Ui.INK);
            return t;
          }
        };
    list.setAdapter(adapter);
    list.setOnItemClickListener((p, v, i, id) -> browse(i));
    list.setOnItemLongClickListener(
        (p, v, i, id) -> {
          browse(i);
          menus.stepMenu();
          return true;
        });
    container.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    list.setSelection(Math.max(0, game.ply() - 1));
  }

  private String pvText(String raw) {
    Position p = Position.parse(game.pos().fen());
    ArrayList<String> names = new ArrayList<>();
    for (String move : raw.split(" ")) {
      if (names.size() >= 16 || !p.legal(move)) break;
      names.add(p.notation(move));
      p = p.after(move);
    }
    return String.join("  ", names);
  }

  static String score(Integer s) {
    if (s == null) return "—";
    if (Math.abs(s) > 29000)
      return (s >= 0 ? "红" : "黑") + "杀 " + (30000 - Math.min(30000, Math.abs(s)));
    return (s > 0 ? "+" : "") + s;
  }

  private boolean engineSide() {
    return mode == Mode.BOTH_ENGINE
        || mode == Mode.HUMAN_RED && !game.pos().red
        || mode == Mode.HUMAN_BLACK && game.pos().red;
  }

  private boolean canTouch() {
    return !scoring && !playing && (analysis || paused || !engineSide());
  }

  void tapBoard(int square) {
    if (editing) {
      editTap(square);
      return;
    }
    if (!canTouch()) {
      notice("正在由引擎行棋，可在对弈方式中暂停");
      return;
    }
    Position p = game.pos();
    if (selected >= 0 && p.legal(selected, square)) {
      humanMove(Position.move(selected, square));
      return;
    }
    if (p.at(square) != ' ' && Character.isUpperCase(p.at(square)) == p.red)
      selected = selected == square ? -1 : square;
    else selected = -1;
    drawBoard();
  }

  void humanMove(String m) {
    if (!game.pos().legal(m)) return;
    paused = false;
    playing = false;
    scoring = false;
    move(m);
  }

  private void move(String m) {
    boolean capture = game.pos().at(Position.square(m, 2)) != ' ';
    if (!game.play(m)) return;
    selected = -1;
    once = false;
    excluded.clear();
    lastSuggestion = "";
    sessionDirty();
    playSound(game.pos().checked() ? "check" : capture ? "capture" : "move");
    refreshSearch();
  }

  private void playSound(String name) {
    if (prefs.flag("sound", true) && sound != null)
      sound.play(sounds.get(name), .65f, .65f, 0, 0, 1);
  }

  private void sessionDirty() {
    if (parentGame == null) {
      session.dirty = true;
      session.revision++;
    }
    persistSoon();
  }

  void changed() {
    sessionDirty();
    refreshSearch();
  }

  void browse(int ply) {
    halt();
    game.seek(ply);
    selected = -1;
    excluded.clear();
    persistSoon();
    refreshSearch();
  }

  void pickMode(Mode m) {
    halt();
    mode = m;
    prefs.set("modePlay", m.ordinal());
    analysis = false;
    paused = false;
    refreshSearch();
  }

  void toggleAnalysis() {
    boolean enable = !analysis;
    halt();
    analysis = enable;
    paused = !analysis;
    tab = 1;
    makeLayout();
    refreshSearch();
  }

  void halt() {
    analysis = false;
    once = false;
    scoring = false;
    playing = false;
    paused = true;
    invalidateSearch();
  }

  private void invalidateSearch() {
    epoch++;
    engine.cancel();
    thinking = false;
  }

  void refreshSearch() {
    invalidateSearch();
    lines.clear();
    candidates = new Books.Result();
    message = "";
    if (editing || closed) return;
    drawBoard();
    updateStatus();
    drawPanel();
    if (!foreground) return;
    if (game.pos().engineProblem() == null && !game.pos().hasMove()) {
      terminal();
      return;
    }
    int token = epoch;
    boolean automated = (!paused && engineSide()) || once,
        search = automated || analysis || scoring;
    boolean bookPlay =
        automated && !scoring && !analysis && excluded.isEmpty() && prefs.flag("bookMoves", true);
    boolean hasBooks = (prefs.flag("cloud", false) || !prefs.list("books").isEmpty());
    if ((bookPlay || tab == 2) && hasBooks) {
      Position p = Position.parse(game.pos().fen());
      int ply = game.ply();
      bookWorker.execute(
          () -> {
            if (token != epoch || closed) return;
            Books.Result result = books.query(p, ply);
            main.post(
                () -> {
                  if (token != epoch || closed) return;
                  candidates = result;
                  if (tab == 2) drawPanel();
                  if (bookPlay && !result.rows.isEmpty() && game.pos().engineProblem() == null) {
                    thinking = true;
                    message = "开局库";
                    updateStatus();
                    delayedMove(token, result.rows.get(0).getMove(), true);
                  } else if (search) startSearch(token);
                });
          });
    } else if (search) startSearch(token);
  }

  private void inspectBooks() {
    if (tab == 2 && !thinking && !editing) refreshSearch();
  }

  private void startSearch(int token) {
    Position p = game.pos();
    String problem = p.engineProblem();
    if (problem != null) {
      halt();
      message = problem;
      updateStatus();
      return;
    }
    Engine.Config config = prefs.engine();
    String restriction = "";
    if (!excluded.isEmpty()) {
      List<String> rest = new ArrayList<>();
      for (int i = 0; i < 90; i++)
        if (p.at(i) != ' ' && Character.isUpperCase(p.at(i)) == p.red)
          for (int j : p.targets(i)) {
            String m = Position.move(i, j);
            if (!excluded.contains(m)) rest.add(m);
          }
      if (rest.isEmpty()) {
        halt();
        message = "没有其他合法着法";
        updateStatus();
        return;
      }
      restriction = String.join(" ", config.protocol.equals("ucci") ? excluded : rest);
    }
    thinking = true;
    updateStatus();
    String limit =
        scoring
            ? "movetime " + prefs.number("scoreMs", 500)
            : analysis && !once ? "infinite" : prefs.go();
    engine.submit(
        config,
        game.manual.getFenCode(),
        game.history(),
        limit,
        restriction,
        new Engine.Listener() {
          public void options(List<String> value) {
            engineOptions = value;
          }

          public void info(Engine.Info value) {
            if (token != epoch) return;
            lines.put(value.line, value);
            if (value.line == 1 && !value.pv.isEmpty()) lastSuggestion = value.pv.split(" ")[0];
            long now = SystemClock.elapsedRealtime();
            if (now - lastPaint > 140) {
              lastPaint = now;
              drawBoard();
              infoPaint.run();
            } else {
              main.removeCallbacks(infoPaint);
              main.postDelayed(infoPaint, 150);
            }
          }

          public void best(String m) {
            if (token != epoch) return;
            thinking = false;
            if (scoring) {
              Engine.Info info = lines.get(1);
              if (info != null) game.node().setScore(info.redScore(p.red));
              if (game.forward()) {
                sessionDirty();
                refreshSearch();
              } else finishScore();
            } else if (once || !analysis && engineSide() && !paused) {
              if (p.legal(m)) delayedMove(token, m, false);
              else if (!p.hasMove()) terminal();
              else {
                halt();
                message = "引擎结束搜索：" + m;
                updateStatus();
              }
            } else {
              drawBoard();
              updateStatus();
              drawPanel();
            }
          }

          public void error(String why) {
            if (token != epoch) return;
            halt();
            message = why;
            updateStatus();
            drawPanel();
            notice(why);
          }
        });
  }

  private void terminal() {
    if (scoring) {
      game.node().setScore(game.pos().red ? -30000 : 30000);
      finishScore();
      return;
    }
    halt();
    message = (game.pos().red ? "黑" : "红") + "胜 · " + (game.pos().checked() ? "将死" : "困毙");
    playSound("win");
    updateStatus();
    drawPanel();
  }

  private void delayedMove(int token, String move, boolean book) {
    String key = book ? "bookDelay" : "engineDelay";
    int lo = prefs.number(key + "Min", 0), hi = prefs.number(key + "Max", 0);
    long delay = lo + (hi > lo ? new Random().nextInt(hi - lo + 1) : 0);
    main.postDelayed(
        () -> {
          if (epoch == token && foreground && game.pos().legal(move)) move(move);
        },
        delay);
  }

  void immediate() {
    if (thinking && !analysis) {
      engine.moveNow();
      return;
    }
    halt();
    once = true;
    paused = false;
    refreshSearch();
    engine.moveNow();
  }

  void alternative() {
    String previous = lastSuggestion;
    if (!thinking && game.ply() > 0 && !engineSide() && mode != Mode.BOTH_HUMAN) {
      previous = game.node().getMove();
      game.back();
    }
    if (!game.pos().legal(previous)) {
      notice("先计算或走出一着，再选择换招");
      return;
    }
    excluded.add(previous);
    boolean analyse = analysis;
    halt();
    analysis = analyse;
    paused = false;
    once = !analyse;
    refreshSearch();
  }

  void probe(Runnable done) {
    halt();
    engine.submit(
        prefs.engine(),
        Position.START,
        "",
        null,
        "",
        new Engine.Listener() {
          public void options(List<String> opts) {
            engineOptions = opts;
            done.run();
          }

          public void error(String s) {
            notice(s);
          }
        });
    updateStatus();
  }

  void playback() {
    if (playing) {
      halt();
      refreshSearch();
      return;
    }
    halt();
    if (game.node().getList().isEmpty()) game.reset();
    if (game.node().getList().isEmpty()) {
      notice("棋谱中尚无着法");
      return;
    }
    playing = true;
    playNext();
  }

  private void playNext() {
    if (!playing) return;
    if (!game.forward()) {
      playing = false;
      refreshSearch();
      return;
    }
    refreshSearch();
    persistSoon();
    int ticket = epoch;
    main.postDelayed(
        () -> {
          if (ticket == epoch && foreground) playNext();
        },
        prefs.number("playMs", 850));
  }

  void scoreLine() {
    if (scoring) {
      finishScore();
      return;
    }
    halt();
    scoreOrigin = game.ply();
    game.reset();
    scoring = true;
    paused = false;
    refreshSearch();
  }

  private void finishScore() {
    int at = scoreOrigin;
    halt();
    game.seek(at);
    sessionDirty();
    refreshSearch();
    notice("棋谱评分已保存");
  }

  void persistSoon() {
    main.removeCallbacks(saveJob);
    main.postDelayed(saveJob, 220);
  }

  private void persist() {
    if (session != null && game != null)
      session.queue(
          parentGame == null ? game : parentGame,
          prefs.text("auto", ""),
          s -> main.post(() -> notice(s)));
  }

  void replace(Game next, String name, String uri) {
    Runnable go =
        () -> {
          halt();
          parentGame = null;
          game = next;
          session.reset(name, uri);
          selected = -1;
          excluded.clear();
          editing = false;
          paused = !next.manual.getHead().getList().isEmpty();
          makeLayout();
          persistSoon();
          refreshSearch();
        };
    if (session.dirty && parentGame == null) ui.confirm("替换当前棋谱", "当前棋谱有未手动保存的修改。确定打开新局面？", go);
    else go.run();
  }

  void study() {
    if (parentGame != null) {
      exitStudy();
      return;
    }
    halt();
    parentGame = game;
    game = new Game(game.pos().fen());
    scratchFlip = board.flipped;
    selected = -1;
    excluded.clear();
    makeLayout();
    refreshSearch();
  }

  void exitStudy() {
    if (parentGame == null) return;
    String history = game.history();
    Runnable back =
        () -> {
          halt();
          game = parentGame;
          parentGame = null;
          prefs.set("flip", scratchFlip);
          selected = -1;
          excluded.clear();
          makeLayout();
          refreshSearch();
        };
    if (history.isEmpty() || !game.manual.getFenCode().equals(parentGame.pos().fen())) {
      back.run();
      return;
    }
    ui.choose(
        "返回主局",
        new String[] {"返回并保留主棋谱", "将当前推演线路写入主棋谱"},
        i -> {
          back.run();
          if (i == 1) {
            for (String m : history.split(" ")) if (!game.play(m)) break;
            changed();
          }
        });
  }

  void enterEditor(char[][] b, boolean red, boolean fromImage) {
    halt();
    editing = true;
    draft = Position.copy(b);
    draftRed = red;
    brush = '~';
    editSelected = -1;
    makeLayout();
    if (fromImage) notice("请核对棋子和行棋方，确认后点「完成」");
  }

  void cancelEditor() {
    editing = false;
    editSelected = -1;
    makeLayout();
    refreshSearch();
  }

  void finishEditor() {
    Game next = new Game(new Position(Position.copy(draft), draftRed).fen());
    if (parentGame != null) {
      game = next;
      editing = false;
      makeLayout();
      refreshSearch();
      return;
    }
    replace(next, "", "");
  }

  private void renderEditor() {
    detail.removeAllViews();
    editorArea = ui.col();
    detail.addView(editorArea);
    for (String row : new String[] {"KABNRCP", "kabnrcp"}) {
      LinearLayout bar = ui.bar(editorArea, 41);
      for (char c : row.toCharArray())
        ui.rowButton(
            bar,
            board.name(c),
            brush == c,
            () -> {
              brush = c;
              editSelected = -1;
              renderEditor();
              drawBoard();
            });
    }
    LinearLayout tools = ui.bar(editorArea, 42);
    ui.rowButton(
        tools,
        "移动",
        brush == '~',
        () -> {
          brush = '~';
          editSelected = -1;
          renderEditor();
          drawBoard();
        });
    ui.rowButton(
        tools,
        "移除",
        brush == ' ',
        () -> {
          brush = ' ';
          editSelected = -1;
          renderEditor();
          drawBoard();
        });
    ui.rowButton(
        tools,
        draftRed ? "红先走" : "黑先走",
        true,
        () -> {
          draftRed = !draftRed;
          renderEditor();
          drawBoard();
        });
    ui.rowButton(tools, "摆局工具", false, this::editorTools);
    TextView tip =
        ui.label(
            brush == '~' ? "点棋子，再点目标位置；也可直接拖动。" : brush == ' ' ? "点棋子可将它移除。" : "点棋盘交叉点放置所选棋子。",
            14,
            Ui.MUTED);
    tip.setPadding(ui.d(12), ui.d(8), ui.d(10), ui.d(8));
    editorArea.addView(tip);
  }

  private void editTap(int at) {
    if (brush == '~') {
      if (editSelected < 0) {
        if (draft[at / 9][at % 9] != ' ') editSelected = at;
      } else {
        if (at != editSelected) {
          draft[at / 9][at % 9] = draft[editSelected / 9][editSelected % 9];
          draft[editSelected / 9][editSelected % 9] = ' ';
        }
        editSelected = -1;
      }
    } else draft[at / 9][at % 9] = brush;
    drawBoard();
  }

  private void editorTools() {
    ui.choose(
        "摆局工具",
        new String[] {"清空棋盘", "恢复初始局面", "左右镜像", "红黑互换", "翻转视角", "重新从图片识别"},
        i -> {
          if (i == 0) draft = Position.empty();
          if (i == 1) draft = Position.parse(Position.START).cells;
          if (i == 2)
            for (char[] row : draft)
              for (int x = 0; x < 4; x++) {
                char t = row[x];
                row[x] = row[8 - x];
                row[8 - x] = t;
              }
          if (i == 3) {
            draft = Position.rotate(draft);
            for (char[] row : draft)
              for (int x = 0; x < 9; x++)
                row[x] =
                    Character.isUpperCase(row[x])
                        ? Character.toLowerCase(row[x])
                        : Character.toUpperCase(row[x]);
            draftRed = !draftRed;
          }
          if (i == 4) flip();
          if (i == 5) files.pick(DocumentActions.IMAGE);
          editSelected = -1;
          drawBoard();
          renderEditor();
        });
  }

  void flip() {
    board.flipped = !board.flipped;
    prefs.set("flip", board.flipped);
    board.invalidate();
  }

  android.content.ClipboardManager clip() {
    return (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
  }

  String clipText() {
    ClipData c = clip().getPrimaryClip();
    if (c == null || c.getItemCount() == 0) return "";
    CharSequence t = c.getItemAt(0).coerceToText(this);
    return t == null ? "" : t.toString();
  }

  void copyText(String label, String text) {
    clip().setPrimaryClip(ClipData.newPlainText(label, text));
    notice("已复制" + label);
  }

  <T> void job(String title, Callable<T> task, Consumer<T> ok) {
    ProgressDialog dialog = ProgressDialog.show(this, null, title, true, false);
    io.execute(
        () -> {
          try {
            T value = task.call();
            main.post(
                () -> {
                  if (closed) return;
                  dialog.dismiss();
                  try {
                    ok.accept(value);
                  } catch (Exception e) {
                    error(e);
                  }
                });
          } catch (Exception | StackOverflowError e) {
            main.post(
                () -> {
                  if (!closed) {
                    dialog.dismiss();
                    error(e);
                  }
                });
          }
        });
  }

  void error(Throwable e) {
    ui.message("操作未完成", e.getMessage() == null ? e.toString() : e.getMessage());
  }

  void notice(String s) {
    if (!closed) Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
  }

  protected void onActivityResult(int code, int result, Intent intent) {
    super.onActivityResult(code, result, intent);
    if (code == DocumentActions.INSTALL_PERMISSION) {
      if (getPackageManager().canRequestPackageInstalls()) files.installPack();
      else files.installed(false);
      return;
    }
    if (code == DocumentActions.INSTALL_PACK) {
      files.installed(result == RESULT_OK);
      return;
    }
    if (code == DocumentActions.ACTIVATE) {
      if (result == RESULT_OK && pendingActivation != null) menus.addProvider(pendingActivation);
      else notice("引擎授权未完成");
      pendingActivation = null;
      return;
    }
    if (result == RESULT_OK) files.result(code, intent);
  }

  @Override
  protected void onStart() {
    super.onStart();
    foreground = true;
    refreshSearch();
  }

  @Override
  protected void onStop() {
    foreground = false;
    playing = false;
    if (scoring) {
      game.seek(scoreOrigin);
      scoring = false;
      paused = true;
    }
    invalidateSearch();
    main.removeCallbacks(saveJob);
    persist();
    super.onStop();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    files.state(b);
    if (editing) b.putString("draft", new Position(draft, draftRed).fen());
    if (pendingActivation != null) {
      b.putString("providerName", pendingActivation.name);
      b.putString("providerPath", pendingActivation.path);
      b.putString("providerPackage", pendingActivation.pkg);
    }
  }

  @Override
  public void onBackPressed() {
    if (editing) cancelEditor();
    else if (parentGame != null) exitStudy();
    else super.onBackPressed();
  }

  @Override
  protected void onDestroy() {
    closed = true;
    main.removeCallbacksAndMessages(null);
    engine.close();
    bookWorker.shutdownNow();
    io.execute(files::close);
    io.shutdown();
    sound.release();
    super.onDestroy();
  }
}
