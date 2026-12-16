package org.cchess.mobile;

import static org.cchess.mobile.ToolButton.Icon.*;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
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
  RecordCatalog records;
  Game game, parentGame;
  Books books;
  Engine engine;
  DocumentActions files;
  Menus menus;
  BoardView board;
  BlindVoice voice;
  BlindScreen blindScreen;
  boolean blindManual, blindReveal;
  private boolean blindFlipped;
  private LinearLayout root, body, boardArea, detail, header, editorArea;
  private FrameLayout panel;
  private TextView status, summary;
  private AnalysisMetrics statusMetrics;
  private LinearLayout panelTabs, statusRow, extraTools;
  private View redBalance;
  private ToolButton redControl,
      blackControl,
      analysisControl,
      previousControl,
      nextControl,
      hintControl,
      expandControl,
      playControl;
  private boolean compact, expanded;

  private static final class DraftSnapshot {
    final Position position;
    final BitSet review;

    DraftSnapshot(char[][] cells, boolean red, BitSet review) {
      position = new Position(Position.copy(cells), red);
      this.review = (BitSet) review.clone();
    }
  }

  private final ArrayDeque<DraftSnapshot> editHistory = new ArrayDeque<>();
  private DraftSnapshot beforePieceTap;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor(),
      bookWorker = Executors.newSingleThreadExecutor();
  private final TreeMap<Integer, Engine.Info> lines = new TreeMap<>();
  private Books.Result candidates = new Books.Result();
  private int bookEpoch = -1;
  List<String> engineOptions = new ArrayList<>();
  private final Set<String> excluded = new LinkedHashSet<>();
  private final Runnable saveJob = this::persist;
  private final Runnable infoPaint = this::paintInfo;
  private static final long ANALYSIS_REFRESH_MS = 140;

  private void paintInfo() {
    if (foreground && !editing) {
      lastPaint = SystemClock.elapsedRealtime();
      drawBoard();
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

  Mode mode = Mode.BOTH_HUMAN;
  boolean analysis, paused, foreground, closed, editing, playing, scoring, blind;
  boolean scratchFlip;
  private boolean once, thinking;
  private int analysisRetryMs = 1000;
  private int scoreOrigin, selected = -1, tab;
  private volatile int epoch;
  private long lastPaint;
  private char[][] draft;
  private boolean draftRed;
  private Boolean imageViewFlipped;
  private BitSet reviewSquares = new BitSet(90);
  private char palettePiece;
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
    voice = new BlindVoice(this);
    blind = state != null && state.getBoolean("blind");
    blindManual = blind && state.getBoolean("blindManual");
    analysis = Boolean.TRUE.equals(getLastNonConfigurationInstance());
    tab = Math.max(0, Math.min(3, prefs.number("panelTab", 1)));
    compact = prefs.flag("compactPanel", false);
    books = new Books(this, prefs);
    if (!prefs.list("engineIds").isEmpty())
      try {
        EnginePacks.register(this, prefs, null);
      } catch (Exception ignored) {
      }
    engine = new Engine(this);
    session = new Session(this);
    game = session.restoreOrNull();
    if (game == null) {
      game = new Game(Position.START);
      analysis = false;
      setMode(Mode.BOTH_HUMAN);
    } else {
      mode = Mode.values()[Math.min(3, Math.max(0, prefs.number("modePlay", 0)))];
    }
    records = new RecordCatalog(this, prefs);
    session.id = records.bind(session.uri.isEmpty() ? null : Uri.parse(session.uri), session.id);
    files = new DocumentActions(this, main);
    menus = new Menus(this);
    files.restore(state);
    if (blind) blindFlipped = state.getBoolean("blindFlipped", playerPerspective(prefs.flag("flip", false)));
    if (state != null && state.containsKey("draft")) {
      Position p = Position.parse(state.getString("draft"));
      draft = p.cells;
      draftRed = p.red;
      if (state.containsKey("imageViewFlipped"))
        imageViewFlipped = state.getBoolean("imageViewFlipped");
      long[] review = state.getLongArray("reviewSquares");
      if (review != null) reviewSquares = BitSet.valueOf(review);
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

  private void createBoard() {
    board =
        new BoardView(
            this,
            prefs,
            new BoardView.Input() {
              public void tap(int i, boolean doubleTap) {
                if (editing) editTap(i, doubleTap);
                else tapBoard(i);
              }

              public void drag(int from, int to) {
                if (editing) {
                  if (draft[from / 9][from % 9] == ' ' || from == to) return;
                  rememberDraft();
                  moveDraftPiece(from, to);
                  clearDraftSelection();
                  redrawDraft();
                } else if (canTouch()) {
                  if (blind) blindMove(from, to);
                  else humanMove(Position.move(from, to));
                }
              }

              public boolean draggable(int at) {
                if (editing) return draft[at / 9][at % 9] != ' ';
                if (!canTouch()) return false;
                if (blind) return true;
                char piece = game.pos().at(at);
                return piece != ' ' && Character.isUpperCase(piece) == game.pos().red;
              }

              public void editorTools() {
                MainActivity.this.editorTools();
              }
            });
    board.flipped =
        editing && imageViewFlipped != null ? imageViewFlipped : prefs.flag("flip", false);
    board.freePlacement = editing;
    if (blind && !editing && !blindManual) {
      // Voice mode can show a live board for reference, but never accept a stray tap or drag.
      board.setEnabled(false);
      board.setClickable(false);
      return;
    }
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
    status = null;
    statusRow = null;
    summary = null;
    statusMetrics = null;
    panel = null;
    panelTabs = null;
    extraTools = null;
    redBalance = null;
    hintControl = null;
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
            int top = s.top;
            // On Android 11 the visible status bar can extend below the reported top inset.
            if (Build.VERSION.SDK_INT == 30 && in.isVisible(WindowInsets.Type.statusBars())
                && !isInMultiWindowMode() && !isInPictureInPictureMode()
                && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) {
              int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
              if (id != 0) top = Math.max(top, getResources().getDimensionPixelSize(id));
            }
            v.setPadding(s.left, top, s.right, s.bottom);
            return in;
          });
    }
    setContentView(root);
    root.post(root::requestApplyInsets);
    createBoard();
    blindScreen = null;
    if (blind && !editing) {
      header = body = detail = boardArea = editorArea = null;
      previousControl = nextControl = playControl = expandControl = null;
      redControl = blackControl = analysisControl = null;
      drawBoard();
      blindScreen = new BlindScreen(this, root, landscape);
      blindScreen.refresh();
      return;
    }
    header = ui.bar(root, editing ? 48 : 52);
    renderHeader();
    ui.line(root);
    body = landscape ? ui.row() : ui.col();
    root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
    boardArea = ui.col();
    detail = ui.col();
    if (landscape) {
      body.addView(boardArea, new LinearLayout.LayoutParams(0, -1, 1.08f));
      body.addView(detail, new LinearLayout.LayoutParams(0, -1, 1));
    } else {
      body.addView(boardArea, new LinearLayout.LayoutParams(-1, ui.d(350)));
      body.addView(detail, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    boardArea.addView(board, new LinearLayout.LayoutParams(-1, 0, 1));
    if (!landscape) {
      final LinearLayout area = boardArea;
      body.addOnLayoutChangeListener(
          (v, l, t, r, b, ol, ot, or, ob) -> {
            if (isInPictureInPictureMode()) return;
            int reserve = ui.d(editing ? 193 : 175);
            int height =
                Math.max(
                    ui.d(105), Math.min(Math.round((r - l) * 10.26f / 9.10f), b - t - reserve));
            if (area.getLayoutParams().height != height) {
              ViewGroup.LayoutParams lp = area.getLayoutParams();
              lp.height = height;
              area.setLayoutParams(lp);
            }
          });
    }
    if (editing) {
      renderEditor();
      drawBoard();
      return;
    }
    buildBalance();
    LinearLayout split = ui.row();
    detail.addView(split, new LinearLayout.LayoutParams(-1, 0, 1));
    panelTabs = ui.col();
    final LinearLayout tabs = panelTabs;
    panelTabs.setPadding(ui.d(6), ui.d(4), ui.d(5), ui.d(4));
    LinearLayout.LayoutParams rail = new LinearLayout.LayoutParams(ui.d(70), -1);
    rail.gravity = Gravity.TOP;
    split.addView(panelTabs, rail);
    // Keep the four controls together on tall screens and let them shrink on short ones.
    split.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          int height = Math.min(b - t, ui.d(272));
          if (rail.height != height) {
            rail.height = height;
            tabs.setLayoutParams(rail);
          }
        });
    renderTabs();
    LinearLayout right = ui.col();
    split.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
    statusRow = ui.bar(right, 27);
    statusRow.setPadding(ui.d(7), 0, ui.d(9), 0);
    status = ui.label("", 12, Ui.GREEN);
    status.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    status.setSingleLine();
    statusRow.addView(status, new LinearLayout.LayoutParams(-2, -1));
    summary = ui.label("", 12, Ui.MUTED);
    summary.setSingleLine();
    summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
    statusRow.addView(summary, new LinearLayout.LayoutParams(0, -1, 1));
    summary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
    statusMetrics = new AnalysisMetrics(this, true);
    statusMetrics.setVisibility(View.GONE);
    statusRow.addView(statusMetrics, new LinearLayout.LayoutParams(0, -1, 1));
    panel = new FrameLayout(this);
    right.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1));
    buildBottomTools();
    drawBoard();
    updateStatus();
    drawPanel();
  }

  private void buildBottomTools() {
    ui.line(root);
    extraTools = landscape ? ui.row() : ui.col();
    root.addView(extraTools, -1, -2);
    LinearLayout settings = ui.bar(extraTools, 46);
    LinearLayout actions = ui.bar(extraTools, 48);
    if (landscape) {
      settings.setLayoutParams(new LinearLayout.LayoutParams(0, ui.d(46), 3));
      actions.setLayoutParams(new LinearLayout.LayoutParams(0, ui.d(48), 7));
    }
    hintControl =
        ui.tool(
            settings, EYE, "指示线", "显示或隐藏棋步提示箭头",
            () -> {
              prefs.set("hints", !prefs.flag("hints", true));
              drawBoard();
            });
    LinearLayout modes = ui.row();
    modes.setPadding(ui.d(2), ui.d(2), ui.d(2), ui.d(2));
    modes.setBackground(ui.shape(Ui.BUTTON, 16));
    ui.cell(settings, modes);
    for (boolean simple : new boolean[] {false, true}) {
      TextView choice =
          ui.choice(
              simple ? "精简" : "标准",
              compact == simple,
              () -> {
                if (compact != simple) {
                  compact = simple;
                  prefs.set("compactPanel", compact);
                  makeLayout();
                }
              });
      modes.addView(choice, new LinearLayout.LayoutParams(0, -1, 1));
    }
    ui.tool(actions, FIRST, "首局", "跳到开始局面", () -> browse(0));
    playControl = ui.tool(actions, PLAY, "播放", "播放或暂停当前线路", this::playback);
    ui.tool(actions, LAST, "末局", "跳到线路末着", () -> browse(Integer.MAX_VALUE));
    ui.tool(actions, FEN, "导入FEN", "输入或粘贴局面 FEN", menus::inputFen);
    ui.tool(actions, COPY, "复制FEN", "复制当前局面 FEN", () -> copyText("FEN", game.pos().fen()));
    ui.tool(actions, OPEN, "打开", "打开棋谱文件", () -> files.pick(DocumentActions.OPEN));
    ui.tool(actions, UNDO, "悔棋", "悔回自己的上一手", this::undoMove);

    LinearLayout bottomTools = ui.bar(root, 53);
    expandControl =
        ui.tool(bottomTools, MORE, "更多", "展开或收起棋谱工具", () -> showExtraTools(!expanded));
    showExtraTools(expanded);
    previousControl =
        ui.tool(bottomTools, PREV, "上一步", "上一着，长按悔棋", () -> browse(Math.max(0, game.ply() - 1)));
    previousControl.setOnLongClickListener(
        v -> {
          undoMove();
          return true;
        });
    nextControl = ui.tool(bottomTools, NEXT, "下一步", "下一着，长按选择变招", () -> browse(game.ply() + 1));
    nextControl.setOnLongClickListener(
        v -> {
          menus.branches();
          return true;
        });
    ui.tool(bottomTools, EDIT, "摆子", "编辑棋盘局面", this::editCurrentPosition);
    ui.tool(bottomTools, SAVE, "存谱", "保存当前棋谱", () -> files.save(false));
    ui.tool(bottomTools, TURN, "换先", "交换当前局面行棋方", this::changeTurn);
    // Consume a hold so lifting the finger does not open the photo picker.
    ui.tool(bottomTools, PHOTO, "识图", "从系统相册选择棋盘图片", () -> files.pick(DocumentActions.IMAGE))
        .setOnLongClickListener(v -> true);
  }

  private void buildBalance() {
    FrameLayout balance = new FrameLayout(this);
    balance.setBackgroundColor(0xff36393c);
    redBalance = new View(this);
    redBalance.setBackgroundColor(0xffdc5470);
    redBalance.setPivotX(0);
    balance.addView(redBalance, -1, -1);
    detail.addView(balance, -1, ui.d(2));
  }

  private void showExtraTools(boolean show) {
    expanded = show;
    extraTools.setVisibility(show ? View.VISIBLE : View.GONE);
    expandControl.setText(show ? "收起" : "更多");
    expandControl.mark(show);
  }

  private void undoMove() {
    browse(Math.max(0, game.ply() - (engineSide() ? 1 : 2)));
  }

  void changeTurn() {
    replace(new Game(new Position(Position.copy(game.pos().cells), !game.pos().red).fen()), "", "");
  }

  private void renderHeader() {
    if (editing) {
      header.addView(ui.button("取消", false, this::cancelEditor), ui.d(61), ui.d(36));
      TextView name = ui.title(partialPhoto ? "识图草稿 · 请核对" : "编辑局面", 18);
      name.setGravity(Gravity.CENTER);
      header.addView(name, new LinearLayout.LayoutParams(0, -1, 1));
      header.addView(ui.button("完成", true, this::finishEditor), ui.d(63), ui.d(36));
      return;
    }
    if (parentGame != null) addHeaderButton(UNDO, "主局", "返回主局", this::exitStudy);
    else addHeaderButton(MENU, "菜单", "打开功能菜单", menus::main);
    addHeaderButton(NEW, "新局", "新建棋局", this::newGame);
    redControl = addHeaderButton(RED, "红方", "引擎执红，点按切换", () -> toggleEngineSide(true));
    blackControl = addHeaderButton(BLACK, "黑方", "引擎执黑，点按切换", () -> toggleEngineSide(false));
    redControl.setOnLongClickListener(
        v -> {
          menus.mode();
          return true;
        });
    blackControl.setOnLongClickListener(
        v -> {
          menus.mode();
          return true;
        });
    analysisControl = addHeaderButton(ANALYSE, "分析", "开始或停止持续分析", this::toggleAnalysis);
    addHeaderButton(ALTERNATIVE, "换招", "换一招", this::alternative);
    addHeaderButton(FLIP, "翻转", "翻转棋盘视角", this::flip);
  }

  private ToolButton addHeaderButton(
      ToolButton.Icon icon, String name, String description, Runnable action) {
    ToolButton button = ui.tool(header, icon, name, description, action);
    button.styleHeader(ui);
    return button;
  }

  private void toggleEngineSide(boolean red) {
    boolean r = mode == Mode.HUMAN_BLACK || mode == Mode.BOTH_ENGINE,
        b = mode == Mode.HUMAN_RED || mode == Mode.BOTH_ENGINE;
    if (red) r = !r;
    else b = !b;
    pickMode(
        r ? (b ? Mode.BOTH_ENGINE : Mode.HUMAN_BLACK) : (b ? Mode.HUMAN_RED : Mode.BOTH_HUMAN));
  }

  private void renderTabs() {
    if (panelTabs.getChildCount() == 0) {
      addTab(BARS, "分析", 1);
      addTab(BOOK, "开局库", 2);
      addTab(MENU, "导航", 0);
      addTab(CHART, "优势图", 3);
    }
    for (int i = 0; i < panelTabs.getChildCount(); i++) {
      ToolButton item = (ToolButton) panelTabs.getChildAt(i);
      item.mark((int) item.getTag() == tab);
    }
  }

  private void addTab(ToolButton.Icon icon, String title, int value) {
    ToolButton item = new ToolButton(this, icon, title, title + "面板", () -> switchTab(value));
    item.setTag(value);
    item.styleTab(ui);
    panelTabs.addView(item, new LinearLayout.LayoutParams(-1, 0, 1));
  }

  private void switchTab(int value) {
    tab = value;
    prefs.set("panelTab", value);
    renderTabs();
    updateStatus();
    drawPanel();
    if (tab == 2) inspectBooks();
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
    if (blindScreen != null) {
      voice.pause();
      return;
    }
    for (int i = 0; i < root.getChildCount(); i++)
      if (root.getChildAt(i) != body) root.getChildAt(i).setVisibility(View.GONE);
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

  // Both blindfold views share one perspective. With no assigned side, keep the current view.
  private boolean playerPerspective(boolean current) {
    if (mode == Mode.HUMAN_BLACK) return true;
    if (mode == Mode.HUMAN_RED) return false;
    return current;
  }

  void toggleBlind() {
    if (blind) voice.leave();
    else if (analysis || playing || scoring || once || mode == Mode.BOTH_ENGINE) {
      if (scoring) game.seek(scoreOrigin);
      analysis = false;
      pausePlay();
    }
    blind = !blind;
    blindManual = blindReveal = false;
    if (blind) blindFlipped = playerPerspective(board.flipped);
    selected = -1;
    makeLayout();
    refreshSearch();
    if (blind) voice.announce(true);
  }

  void toggleBlindManual() {
    voice.pause();
    blindManual = !blindManual;
    blindReveal = false;
    selected = -1;
    makeLayout();
  }

  void toggleBlindBoard() {
    blindReveal = !blindReveal;
    selected = -1;
    makeLayout();
  }

  boolean voiceTurn() {
    // A paused engine, missing weights or a delayed book reply never grant its side to the mic.
    return blind && !blindManual && foreground && !editing && !closed
        && !engineSide() && !once && canTouch() && game.pos().hasMove();
  }

  private void updateStatus() {
    if (blindScreen != null) {
      blindScreen.refresh();
      return;
    }
    if (editing || status == null) return;
    statusRow.setVisibility(
        prefs.flag("status", true) && !(analysis && tab == 1) ? View.VISIBLE : View.GONE);
    String turn = game.pos().red ? "红方" : "黑方";
    status.setText(
        (parentGame == null ? "" : "推演 · ")
            + turn
            + (game.pos().checked() ? "应将" : "行棋")
            + (thinking ? "  ·  计算中" : paused && !analysis ? "  ·  已暂停" : ""));
    CharSequence s = message.isEmpty() ? modeText() + "  ·  第 " + game.pos().round + " 回合" : message;
    Engine.Info info = lines.get(1);
    Integer score = info == null ? game.node().getScore() : info.redScore(game.pos().red);
    redBalance.setScaleX(score == null ? .5f : .5f + .49f * (float) Math.tanh(score / 500d));
    // The analysis tab already has a full metrics row for each line.
    boolean showMetrics = tab != 1 && thinking && info != null && info.depth > 0;
    summary.setVisibility(showMetrics ? View.GONE : View.VISIBLE);
    statusMetrics.setVisibility(showMetrics ? View.VISIBLE : View.GONE);
    if (showMetrics) statusMetrics.bind(info, false);
    summary.setSingleLine(true);
    summary.setMaxWidth(ui.d(205));
    summary.setText(prefs.flag("status", true) ? s : "");
    redControl.mark(mode == Mode.HUMAN_BLACK || mode == Mode.BOTH_ENGINE);
    blackControl.mark(mode == Mode.HUMAN_RED || mode == Mode.BOTH_ENGINE);
    analysisControl.mark(analysis);
    previousControl.available(game.ply() > 0);
    nextControl.available(!game.node().getList().isEmpty());
    playControl.setText(playing ? "暂停" : "播放");
    playControl.mark(playing);
  }

  void drawBoard() {
    if (blind && !editing) board.flipped = blindFlipped;
    board.blind = blind && !editing && !blindReveal;
    if (hintControl != null) {
      hintControl.available(!board.blind);
      hintControl.mark(!board.blind && prefs.flag("hints", true));
    }
    board.position = editing ? new Position(draft, draftRed) : game.pos();
    board.selected = editing ? editSelected : selected;
    board.reviewSquares = editing ? reviewSquares : null;
    boolean showMoves = !editing && !blind;
    board.targets =
        showMoves && selected >= 0 ? game.pos().targets(selected) : Collections.emptyList();
    board.lastMove = !editing && !board.blind && game.node().getMove() != null
        ? game.node().getMove() : "";
    List<MoveArrow> branches = new ArrayList<>();
    if (showMoves && prefs.flag("showBranches", true) && game.node().getList().size() > 1) {
      int index = 1;
      for (ManualRecord m : game.node().getList()) {
        if (board.position.legal(m.getMove())) branches.add(MoveArrow.branch(m.getMove(), index));
        index++;
      }
    }
    board.branches = branches;
    board.hints =
        !showMoves || !prefs.flag("hints", true)
            ? Collections.emptyList()
            : MoveArrow.recommendations(board.position, lines.values(), prefs.hintMovesPerSide());
    board.invalidate();
  }

  private void drawPanel() {
    if (editing || panel == null) return;
    if (tab == 1) {
      AnalysisPanel analysisView;
      if (panel.getChildCount() == 1 && panel.getChildAt(0) instanceof AnalysisPanel)
        analysisView = (AnalysisPanel) panel.getChildAt(0);
      else {
        panel.removeAllViews();
        analysisView = new AnalysisPanel(this);
        panel.addView(analysisView);
      }
      analysisView.display(lines, compact, message);
      return;
    }
    panel.removeAllViews();
    if (tab == 0) {
      drawManual();
      return;
    }
    if (tab == 3) {
      LinearLayout content = ui.col();
      panel.addView(content);
      LinearLayout row = ui.bar(content, 37);
      ui.rowButton(row, "返回棋步", false, () -> switchTab(0));
      ui.rowButton(row, scoring ? "停止打分" : "逐着打分", false, this::scoreLine);
      content.addView(
          new ChartView(this, game.line(), game.ply(), redPerspective(), this::browse),
          new LinearLayout.LayoutParams(-1, 0, 1));
      return;
    }
    drawBooks();
  }

  private void drawBooks() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout rows = ui.col();
    scroll.addView(rows);
    panel.addView(scroll);
    if (!compact || !hasBooks()) {
      LinearLayout actions = ui.bar(rows, 40);
      ui.rowButton(actions, "导入本地库", false, () -> files.pick(DocumentActions.BOOK));
      ui.rowButton(actions, "库招设置", false, menus::bookSettings);
      ui.rowButton(actions, "本地库管理", false, menus::bookList);
      for (int i = 0; i < actions.getChildCount(); i++) {
        TextView button = (TextView) actions.getChildAt(i);
        button.setMaxLines(1);
        button.setPadding(ui.d(2), 0, ui.d(2), 0);
        button.setAutoSizeTextTypeUniformWithConfiguration(
            9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      }
    }
    if (candidates.rows.isEmpty() && candidates.errors.isEmpty()) {
      TextView empty =
          ui.label(
              hasBooks() ? "当前局面暂无库招" : "尚未添加本地开局库",
              14,
              Ui.MUTED);
      empty.setPadding(ui.d(13), ui.d(10), ui.d(8), ui.d(6));
      empty.setOnClickListener(v -> menus.books());
      rows.addView(empty);
    }
    for (String e : candidates.errors) rows.addView(ui.label(e, 13, Ui.ACCENT));
    String source = null;
    for (BookData b : candidates.rows) {
      if (source == null || (!compact && !source.equals(b.getSource()))) {
        source = b.getSource();
        if (!compact) {
          TextView name = ui.label(source, 12, Ui.panelAccent());
          name.setPadding(ui.d(10), ui.d(5), ui.d(8), ui.d(1));
          rows.addView(name);
        }
        bookColumns(ui.bar(rows, 25), "招法", "胜率", "胜 / 和 / 负", "分数", true);
        ui.line(rows);
      }
      boolean stats = b.getWinNum() > 0 || b.getDrawNum() > 0 || b.getLoseNum() > 0;
      LinearLayout row = ui.bar(rows, 39);
      String counts = stats ? b.getWinNum() + " / " + b.getDrawNum() + " / " + b.getLoseNum() : "—";
      bookColumns(
          row,
          game.pos().notation(b.getMove()),
          stats || "云库".equals(b.getSource()) || b.getWinRate() != 0
              ? String.format(Locale.ROOT, "%.1f%%", b.getWinRate()) : "—",
          counts, String.valueOf(b.getScore()), false);
      row.setOnClickListener(v -> humanMove(b.getMove()));
      if (!compact && !TextUtils.isEmpty(b.getNote())) {
        TextView meta = ui.label(b.getNote(), 12, Ui.MUTED);
        meta.setPadding(ui.d(14), 0, ui.d(8), ui.d(4));
        rows.addView(meta);
      }
      ui.line(rows);
    }
  }

  private void bookColumns(
      LinearLayout row, String move, String percent, String counts, String score, boolean head) {
    String[] labels = compact
        ? new String[] {move, percent, score} : new String[] {move, percent, counts, score};
    for (int i = 0; i < labels.length; i++) {
      boolean totals = !compact && i == 2;
      int size = head ? 12 : totals ? 13 : 15;
      TextView v = ui.label(labels[i], size, head || totals ? Ui.MUTED : Ui.INK);
      if (!head && i == 0 && game.pos().red) v.setTextColor(Ui.scoreColor(true));
      v.setGravity(Gravity.CENTER);
      v.setMaxLines(totals ? 2 : 1);
      v.setAutoSizeTextTypeUniformWithConfiguration(
          9, size, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      float weight = compact ? 1 : totals ? 1.6f : i == 0 ? 1.2f : i == 1 ? 1 : .75f;
      row.addView(v, new LinearLayout.LayoutParams(0, -1, weight));
    }
  }

  private void drawManual() {
    LinearLayout content = ui.col();
    panel.addView(content);
    LinearLayout actions = ui.bar(content, 36);
    ui.rowButton(actions, "注解", false, menus::note);
    ui.rowButton(actions, "变招 " + game.node().getList().size(), false, menus::branches);
    ui.rowButton(actions, scoring ? "停止打分" : "打分", false, this::scoreLine);
    String note = game.node().getRemark();
    if (!compact && note != null && !note.isEmpty()) {
      TextView t = ui.label(note, prefs.number("noteSize", 15), Ui.ACCENT);
      t.setPadding(ui.d(12), ui.d(3), ui.d(8), ui.d(2));
      t.setMaxLines(2);
      t.setOnClickListener(v -> menus.note());
      content.addView(t);
    }
    List<ManualRecord> line = game.line();
    Position initial = Position.parse(game.manual.getFenCode());
    boolean blackFirst = !initial.red;
    int count = (line.size() - 1 + (blackFirst ? 1 : 0) + 1) / 2;
    ListView list = new ListView(this);
    list.setDividerHeight(0);
    list.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return count + 1;
          }

          public Object getItem(int index) {
            return index;
          }

          public long getItemId(int index) {
            return index;
          }

          public View getView(int index, View recycled, ViewGroup parent) {
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.d(compact ? 35 : 40));
            row.setPadding(ui.d(9), 0, ui.d(8), 0);
            if (index == 0) {
              TextView start = ui.label("开始局面", 14, game.ply() == 0 ? Ui.GREEN : Ui.MUTED);
              start.setPadding(ui.d(4), 0, 0, 0);
              row.addView(start, new LinearLayout.LayoutParams(-1, ui.d(35)));
              row.setOnClickListener(v -> browse(0));
            } else {
              TextView number = ui.label(String.valueOf(initial.round + index - 1), 12, Ui.MUTED);
              number.setGravity(Gravity.CENTER);
              row.addView(number, ui.d(29), -1);
              int redPly = 2 * index - 1 - (blackFirst ? 1 : 0);
              for (int ply : new int[] {redPly, redPly + 1}) {
                if (ply <= 0 || ply >= line.size()) {
                  row.addView(new View(MainActivity.this), new LinearLayout.LayoutParams(0, 1, 1));
                  continue;
                }
                ManualRecord m = line.get(ply);
                CharSequence label = m.getCnMove() == null ? m.getMove() : m.getCnMove();
                if (!compact && m.getScore() != null) {
                  String separator = parent.getWidth() < ui.d(330) ? "\n" : "  ";
                  label = TextUtils.concat(label, separator, scoreLabel(m.getScore()));
                }
                if (m.getRemark() != null && !m.getRemark().isEmpty()) label = TextUtils.concat(label, "  ✎");
                TextView t = ui.label(label, 15, ply == game.ply() ? Ui.GREEN : Ui.INK);
                t.setGravity(Gravity.CENTER);
                t.setMaxLines(2);
                t.setAutoSizeTextTypeUniformWithConfiguration(
                    10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                t.setBackground(ui.shape(ply == game.ply() ? Ui.ACTIVE : Color.TRANSPARENT, 6));
                t.setOnClickListener(v -> browse(ply));
                t.setOnLongClickListener(
                    v -> {
                      browse(ply);
                      menus.stepMenu();
                      return true;
                    });
                row.addView(t, new LinearLayout.LayoutParams(0, ui.d(compact ? 33 : 38), 1));
              }
            }
            return row;
          }
        });
    content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    if (game.ply() > 1)
      list.setSelection(Math.max(0, (game.ply() + (blackFirst ? 1 : 0) + 1) / 2 - 1));
  }

  boolean redPerspective() {
    return !board.flipped;
  }

  CharSequence liveScore(Engine.Info info) {
    return scoreLabel(info.redScore(game.pos().red), info.mate);
  }

  CharSequence scoreLabel(Integer redScore) {
    // ManualRecord stores red-relative scores, including an encoded mate distance.
    return scoreLabel(redScore, redScore != null && Math.abs((long) redScore) >= 29000);
  }

  private CharSequence scoreLabel(Integer redScore, boolean mate) {
    if (redScore == null) return "—";
    boolean red = redPerspective();
    long relative = red ? redScore.longValue() : -redScore.longValue();
    String side = red ? "红" : "黑";
    String text = mate
        ? side + (relative >= 0 ? "方杀" : "方被杀") + (30000 - Math.min(30000, Math.abs(relative))) + "步"
        : side + "优" + relative;
    SpannableString label = new SpannableString(text);
    label.setSpan(new ForegroundColorSpan(Ui.scoreColor(red)), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    int backdrop = Ui.scoreBackdrop(red);
    if (backdrop != Color.TRANSPARENT)
      label.setSpan(new BackgroundColorSpan(backdrop), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return label;
  }

  private boolean engineSide() {
    return mode == Mode.BOTH_ENGINE
        || mode == Mode.HUMAN_RED && !game.pos().red
        || mode == Mode.HUMAN_BLACK && game.pos().red;
  }

  private boolean canTouch() {
    return !scoring
        && !playing
        && (analysis || paused || !engineSide() || prefs.engine().needsWeights(this));
  }

  void tapBoard(int square) {
    if (!canTouch()) {
      notice("正在由引擎行棋，可在对弈方式中暂停");
      return;
    }
    if (blind) {
      if (selected < 0) {
        selected = square;
        drawBoard();
        updateStatus();
      } else blindMove(selected, square);
      return;
    }
    Position p = game.pos();
    if (selected >= 0 && humanMove(Position.move(selected, square)) != Position.MoveStatus.ILLEGAL)
      return;
    if (p.at(square) != ' ' && Character.isUpperCase(p.at(square)) == p.red)
      selected = selected == square ? -1 : square;
    else selected = -1;
    drawBoard();
  }

  private void blindMove(int from, int to) {
    selected = -1;
    if (from != to) {
      Position.MoveStatus result = humanMove(Position.move(from, to));
      if (result == Position.MoveStatus.LEGAL) return;
      if (result == Position.MoveStatus.ILLEGAL) notice("走法无效，请重新选点");
    }
    drawBoard();
    updateStatus();
  }

  Position.MoveStatus humanMove(String m) {
    Position.MoveStatus status = game.pos().moveStatus(m);
    if (status != Position.MoveStatus.LEGAL) {
      if (status == Position.MoveStatus.SELF_CHECK) notice("不能送将");
      return status;
    }
    paused = false;
    playing = false;
    scoring = false;
    move(m);
    return status;
  }

  private void move(String m) {
    boolean capture = game.pos().at(Position.square(m, 2)) != ' ';
    if (!game.play(m)) return;
    selected = -1;
    once = false;
    excluded.clear();
    lastSuggestion = "";
    sessionDirty();
    if (!blind) playSound(game.pos().checked() ? "check" : capture ? "capture" : "move");
    refreshSearch();
    if (blind) voice.announce(false);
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
    if (blind) voice.pause();
    pausePlay();
    game.seek(ply);
    selected = -1;
    excluded.clear();
    lastSuggestion = "";
    persistSoon();
    refreshSearch();
    if (blind) voice.announce(true);
  }

  private void setMode(Mode m) {
    mode = m;
    prefs.set("modePlay", m.ordinal());
    if (blind) {
      blindFlipped = playerPerspective(blindFlipped);
      selected = -1;
    }
  }

  void pickMode(Mode m) {
    if (blind) voice.pause();
    if (m != Mode.BOTH_HUMAN && !requireEngine()) return;
    pausePlay();
    setMode(m);
    paused = false;
    refreshSearch();
  }

  void toggleAnalysis() {
    if (!analysis && !requireEngine()) return;
    pausePlay();
    analysis = !analysis;
    paused = !analysis;
    switchTab(1);
    refreshSearch();
    if (analysis && prefs.engine().needsWeights(this)) menus.weightsHelp();
  }

  void stopEngineAndPlayback() {
    analysis = false;
    pausePlay();
    refreshSearch();
  }

  void pauseForMenu() {
    if (analysis && !once && !scoring) {
      playing = false;
      paused = true;
      updateStatus();
    } else {
      pausePlay();
      refreshSearch();
    }
  }

  private void pausePlay() {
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
    // Without a human turn, two fast engines could outrun the spoken move queue.
    if (blind && mode == Mode.BOTH_ENGINE) paused = true;
    analysisRetryMs = 1000;
    lines.clear();
    candidates = new Books.Result();
    message = "";
    if (editing || closed) return;
    drawBoard();
    updateStatus();
    drawPanel();
    if (!foreground && !analysis) return;
    if (game.pos().engineProblem() == null && !game.pos().hasMove()) {
      terminal();
      return;
    }
    int token = epoch;
    boolean automated = (!paused && engineSide()) || once,
        search = automated || analysis || scoring;
    if (search && prefs.text("engineId", "builtin").isEmpty()) {
      message = "等待添加引擎";
      updateStatus();
      drawPanel();
      return;
    }
    boolean bookPlay =
        automated && !scoring && !analysis && excluded.isEmpty() && prefs.flag("bookMoves", true);
    if (foreground && (bookPlay || !blind && tab == 2) && hasBooks()) {
      queryBooks(token, bookPlay, search);
    } else if (search) startSearch(token);
  }

  private boolean hasBooks() {
    return prefs.flag("cloud", false) || !prefs.list("books").isEmpty();
  }

  private void inspectBooks() {
    // Opening the tab during a live search must neither cancel nor restart that search.
    if (foreground && !editing && !closed && bookEpoch != epoch && hasBooks())
      queryBooks(epoch, false, false);
  }

  private void queryBooks(int token, boolean bookPlay, boolean search) {
    bookEpoch = token;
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
  }

  private boolean requireEngine() {
    if (!prefs.text("engineId", "builtin").isEmpty()) return true;
    notice("请先在「引擎管理」中添加引擎");
    return false;
  }

  private void startSearch(int token) {
    Position p = game.pos();
    String problem = p.engineProblem();
    if (problem != null) {
      pausePlay();
      message = problem;
      updateStatus();
      drawPanel();
      return;
    }
    Engine.Config config = prefs.engine();
    if (config.needsWeights(this)) {
      once = false;
      scoring = false;
      message = Engine.WEIGHTS_NEEDED;
      updateStatus();
      drawPanel();
      return;
    }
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
        if (!analysis) {
          pausePlay();
          message = "没有其他合法着法";
          updateStatus();
          drawPanel();
          return;
        }
        excluded.clear();
      } else restriction = String.join(" ", config.protocol.equals("ucci") ? excluded : rest);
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
            if (value.pv.isEmpty()) {
              if (value.score == null) return;
              Engine.Info last = lines.get(value.line);
              if (last != null) value.pv = last.pv;
            }
            analysisRetryMs = 1000;
            message = "";
            lines.put(value.line, value);
            if (value.line == 1 && !value.pv.isEmpty()) lastSuggestion = value.pv.split(" ")[0];
            if (!foreground) return;
            long elapsed = SystemClock.elapsedRealtime() - lastPaint;
            main.removeCallbacks(infoPaint);
            if (elapsed >= ANALYSIS_REFRESH_MS) {
              paintInfo();
            } else {
              main.postDelayed(infoPaint, ANALYSIS_REFRESH_MS - elapsed);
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
                pausePlay();
                message = "引擎结束搜索：" + m;
                updateStatus();
                if (analysis) retryAnalysis(epoch, 1000);
              }
            } else {
              drawBoard();
              updateStatus();
              drawPanel();
              if (analysis) retryAnalysis(token, 1000);
            }
          }

          public void error(String why) {
            if (token != epoch) return;
            thinking = false;
            if (analysis && !once && !scoring) {
              message = why;
              updateStatus();
              drawPanel();
              retryAnalysis(token, analysisRetryMs);
              analysisRetryMs = Math.min(30000, analysisRetryMs * 2);
              return;
            }
            pausePlay();
            message = why;
            updateStatus();
            drawPanel();
            notice(why);
            if (analysis) retryAnalysis(epoch, 1000);
          }
        });
  }

  private void retryAnalysis(int token, int delayMs) {
    main.postDelayed(
        () -> {
          if (token == epoch && analysis && !editing && !closed) startSearch(token);
        },
        delayMs);
  }

  private void terminal() {
    if (scoring) {
      game.node().setScore(game.pos().red ? -30000 : 30000);
      finishScore();
      return;
    }
    pausePlay();
    message = (game.pos().red ? "黑" : "红") + "胜 · " + (game.pos().checked() ? "将死" : "困毙");
    if (!blind) playSound("win");
    updateStatus();
    drawPanel();
  }

  private void delayedMove(int token, String move, boolean book) {
    String id = prefs.text("engineId", "builtin");
    int lo = book ? prefs.number("bookDelayMin", 0) : prefs.engineNumber(id, "engineDelayMin", 0);
    int hi = book ? prefs.number("bookDelayMax", 0) : prefs.engineNumber(id, "engineDelayMax", 0);
    long delay = lo + (hi > lo ? new Random().nextInt(hi - lo + 1) : 0);
    main.postDelayed(
        () -> {
          if (epoch == token && foreground && game.pos().legal(move)) move(move);
        },
        delay);
  }

  void immediate() {
    if (!requireEngine()) return;
    if (thinking && !analysis) {
      engine.moveNow();
      return;
    }
    pausePlay();
    once = true;
    paused = false;
    refreshSearch();
    engine.moveNow();
  }

  void alternative() {
    if (!requireEngine()) return;
    String previous = lastSuggestion;
    if (!analysis && !thinking && game.ply() > 0 && !engineSide() && mode != Mode.BOTH_HUMAN) {
      previous = game.node().getMove();
      game.back();
    }
    if (!game.pos().legal(previous)) {
      notice("先计算或走出一着，再选择换招");
      return;
    }
    excluded.add(previous);
    pausePlay();
    paused = false;
    once = !analysis;
    refreshSearch();
  }

  void probe(Runnable done) {
    if (!requireEngine()) return;
    pausePlay();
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
            if (analysis) refreshSearch();
          }

          public void error(String s) {
            notice(s);
            if (analysis) refreshSearch();
          }
        });
    updateStatus();
  }

  void playback() {
    if (playing) {
      pausePlay();
      refreshSearch();
      return;
    }
    pausePlay();
    if (game.node().getList().isEmpty()) game.reset();
    if (game.node().getList().isEmpty()) {
      notice("棋谱中尚无着法");
      refreshSearch();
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
    if (!requireEngine()) return;
    if (scoring) {
      finishScore();
      return;
    }
    pausePlay();
    scoreOrigin = game.ply();
    game.reset();
    scoring = true;
    paused = false;
    refreshSearch();
  }

  private void finishScore() {
    int at = scoreOrigin;
    pausePlay();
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
    if (session == null || game == null) return;
    Game current = parentGame == null ? game : parentGame;
    boolean auto = records.auto(session.id);
    String extra = auto ? prefs.text("auto", "") : "";
    session.queue(current, "txq".equals(extra) ? "" : extra, s -> main.post(() -> notice(s)));
    if (auto) files.autosave(current);
  }

  void newGame() {
    replace(new Game(Position.START), "", "");
  }

  // Changing the game cancels pending replies. Browsing moves in the same game keeps analysis.
  private void startPosition(Game next) {
    if (blind) voice.pause();
    blindReveal = false;
    analysis = false;
    pausePlay();
    game = next;
    setMode(Mode.BOTH_HUMAN);
    if (blind) blindFlipped = prefs.flag("flip", false);
    selected = -1;
    excluded.clear();
    lastSuggestion = "";
    editing = false;
    paused = false;
  }

  void replace(Game next, String name, String uri) {
    if (records.auto(session.id)) persist();
    parentGame = null;
    startPosition(next);
    session.reset(name, uri);
    session.id = records.bind(uri.isEmpty() ? null : Uri.parse(uri), session.id);
    makeLayout();
    persistSoon();
    refreshSearch();
    if (blind) voice.announce(true);
  }

  void study() {
    if (parentGame != null) {
      exitStudy();
      return;
    }
    parentGame = game;
    scratchFlip = board.flipped;
    startPosition(new Game(game.pos().fen()));
    makeLayout();
    refreshSearch();
  }

  void exitStudy() {
    if (parentGame == null) return;
    String history = game.history();
    Runnable back =
        () -> {
          prefs.set("flip", scratchFlip);
          startPosition(parentGame);
          parentGame = null;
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

  void editCurrentPosition() {
    analysis = false;
    enterEditor(game.pos().cells, game.pos().red);
  }

  void enterEditor(char[][] b, boolean red) {
    enterEditor(b, red, new BitSet(90), null);
  }

  private boolean partialPhoto;

  void enterEditor(char[][] b, boolean red, BitSet review, Boolean imageFlipped) {
    enterEditor(b, red, review, imageFlipped, false);
  }

  void enterEditor(char[][] b, boolean red, BitSet review, Boolean imageFlipped, boolean partial) {
    if (blind) voice.pause();
    partialPhoto = partial;
    pausePlay();
    reviewSquares = review;
    imageViewFlipped = imageFlipped;
    editHistory.clear();
    editing = true;
    draft = Position.copy(b);
    draftRed = red;
    clearDraftSelection();
    makeLayout();
  }

  void cancelEditor() {
    editing = false;
    editSelected = -1;
    makeLayout();
    refreshSearch();
  }

  void finishEditor() {
    Position position = new Position(draft, draftRed);
    String issue = position.engineProblem();
    if (issue != null) {
      resetEditGesture();
      notice(issue);
      return;
    }
    Game next = new Game(position.fen());
    if (imageViewFlipped != null) prefs.set("flip", imageViewFlipped.booleanValue());
    if (parentGame != null) {
      startPosition(next);
      makeLayout();
      refreshSearch();
      return;
    }
    replace(next, "", "");
  }

  private void renderEditor() {
    resetEditGesture();
    detail.removeAllViews();
    ScrollView scroll = new ScrollView(this);
    detail.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    editorArea = ui.col();
    editorArea.setPadding(ui.d(7), ui.d(2), ui.d(7), ui.d(6));
    scroll.addView(editorArea);
    LinearLayout side = ui.bar(editorArea, 35);
    TextView title =
        ui.label(
            reviewSquares.isEmpty() ? "行棋方" : "橙框待核对 · " + reviewSquares.cardinality() + " 格",
            13,
            Ui.MUTED);
    side.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
    for (boolean red : new boolean[] {true, false}) {
      TextView sideButton =
          ui.choice(
              red ? "红先走" : "黑先走",
              red == draftRed,
              () -> {
                if (red != draftRed) {
                  rememberDraft();
                  draftRed = red;
                  drawBoard();
                  renderEditor();
                }
              });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.d(66), ui.d(29));
      lp.leftMargin = ui.d(5);
      side.addView(sideButton, lp);
    }
    for (String sidePieces : new String[] {"RNBCAPK", "rnbcapk"}) {
      boolean red = Character.isUpperCase(sidePieces.charAt(0));
      LinearLayout row = ui.bar(editorArea, 40);
      TextView who = ui.label(red ? "红" : "黑", 13, red ? 0xffa74331 : Ui.INK);
      who.setGravity(Gravity.CENTER);
      row.addView(who, ui.d(22), -1);
      for (char man : sidePieces.toCharArray()) {
        ImageButton piece = new ImageButton(this);
        piece.setImageBitmap(board.art.piece(ThemeArt.selected(prefs, false), man));
        piece.setScaleType(ImageView.ScaleType.FIT_CENTER);
        piece.setPadding(ui.d(2), ui.d(1), ui.d(2), ui.d(1));
        piece.setBackground(ui.shape(palettePiece == man ? Ui.ACTIVE : Color.TRANSPARENT, 7));
        piece.setSelected(palettePiece == man);
        String label = (red ? "红" : "黑") + com.sojourners.chess.util.XiangqiUtils.map.get(man);
        piece.setContentDescription("摆放" + label);
        piece.setTooltipText(label);
        piece.setOnClickListener(
            v -> {
              palettePiece = palettePiece == man ? 0 : man;
              editSelected = -1;
              renderEditor();
              drawBoard();
            });
        row.addView(piece, new LinearLayout.LayoutParams(0, -1, 1));
      }
    }
    ui.line(detail);
    LinearLayout tools = ui.bar(detail, 49);
    tools.setPadding(ui.d(7), 0, ui.d(7), 0);
    ui.tool(tools, FIRST, "初始", "恢复初始局面", () -> resetDraft(true));
    ui.tool(tools, CLEAR, "清空", "清空所有棋子", () -> resetDraft(false));
    ui.tool(tools, UNDO, "撤销", "撤销上一次摆局修改", this::undoDraft).available(!editHistory.isEmpty());
    ui.tool(tools, FLIP, "反转", "反转棋盘视角", this::flip);
    ui.tool(tools, MORE, "工具", "更多摆局工具", this::editorTools);
  }

  private void rememberDraft() {
    rememberDraft(new DraftSnapshot(draft, draftRed, reviewSquares));
  }

  private void rememberDraft(DraftSnapshot before) {
    if (editHistory.size() == 40) editHistory.removeLast();
    editHistory.push(before);
  }

  private void undoDraft() {
    if (editHistory.isEmpty()) return;
    DraftSnapshot last = editHistory.pop();
    draft = last.position.cells;
    draftRed = last.position.red;
    reviewSquares = last.review;
    clearDraftSelection();
    redrawDraft();
  }

  private void clearDraftSelection() {
    palettePiece = 0;
    editSelected = -1;
    beforePieceTap = null;
  }

  private void resetEditGesture() {
    beforePieceTap = null;
    board.resetTapGesture();
  }

  private void redrawDraft() {
    drawBoard();
    renderEditor();
  }

  private void resetDraft(boolean initial) {
    rememberDraft();
    draft = initial ? Position.parse(Position.START).cells : Position.empty();
    if (initial) draftRed = true;
    reviewSquares.clear();
    clearDraftSelection();
    redrawDraft();
  }

  private void moveDraftPiece(int from, int to) {
    draft[to / 9][to % 9] = draft[from / 9][from % 9];
    draft[from / 9][from % 9] = ' ';
    reviewSquares.clear(from);
    reviewSquares.clear(to);
  }

  private void editTap(int at, boolean doubleTap) {
    if (doubleTap && beforePieceTap != null) {
      // Both taps act on the original occupant, even if the first tap placed another piece there.
      DraftSnapshot before = beforePieceTap;
      if (editHistory.peek() != before) rememberDraft(before);
      draft = Position.copy(before.position.cells);
      reviewSquares = (BitSet) before.review.clone();
      draft[at / 9][at % 9] = ' ';
      reviewSquares.clear(at);
      clearDraftSelection();
      redrawDraft();
      return;
    }
    char occupant = draft[at / 9][at % 9];
    DraftSnapshot before = new DraftSnapshot(draft, draftRed, reviewSquares);
    if (palettePiece != 0) {
      if (occupant != palettePiece) {
        rememberDraft(before);
        draft[at / 9][at % 9] = palettePiece;
      }
      clearDraftSelection();
    } else if (editSelected >= 0) {
      if (editSelected != at) {
        rememberDraft(before);
        moveDraftPiece(editSelected, at);
      }
      clearDraftSelection();
    } else if (occupant != ' ') editSelected = at;
    reviewSquares.clear(at);
    redrawDraft();
    if (occupant != ' ') beforePieceTap = before;
  }

  private void editorTools() {
    resetEditGesture();
    ui.choose(
        "摆局工具",
        new String[] {"清空棋盘", "恢复初始局面", "左右镜像", "红黑互换", "翻转视角", "重新从图片识别"},
        i -> {
          if (i < 2) {
            resetDraft(i == 1);
            return;
          }
          if (i == 2 || i == 3) {
            rememberDraft();
            BitSet mapped = new BitSet(90);
            for (int q = reviewSquares.nextSetBit(0); q >= 0; q = reviewSquares.nextSetBit(q + 1))
              mapped.set(i == 2 ? q / 9 * 9 + 8 - q % 9 : 89 - q);
            reviewSquares = mapped;
          }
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
    if (blind && !editing) {
      blindFlipped = !blindFlipped;
      selected = -1;
      drawBoard();
      updateStatus();
      return;
    }
    if (editing) resetEditGesture();
    board.flipped = !board.flipped;
    if (editing && imageViewFlipped != null) imageViewFlipped = board.flipped;
    else prefs.set("flip", board.flipped);
    board.invalidate();
    if (!editing) {
      updateStatus();
      if (tab != 2) drawPanel();
    }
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
    job(io, title, task, ok);
  }

  <T> void job(Executor executor, String progressMessage, Callable<T> task, Consumer<T> ok) {
    ProgressDialog dialog =
        progressMessage == null
            ? null
            : ProgressDialog.show(this, null, progressMessage, true, false);
    executor.execute(
        () -> {
          try {
            T value = task.call();
            main.post(
                () -> {
                  if (closed) return;
                  if (dialog != null) dialog.dismiss();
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
                    if (dialog != null) dialog.dismiss();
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
    else files.cancelled(code);
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == BlindVoice.REQUEST)
      voice.permission(results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
  }

  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (blind && !focus) voice.focusLost();
  }

  @Override
  protected void onResume() {
    super.onResume();
    files.album.resume(getContentResolver());
  }

  @Override
  protected void onPause() {
    files.album.pause();
    if (blind) voice.focusLost();
    super.onPause();
  }

  @Override
  protected void onStart() {
    super.onStart();
    foreground = true;
    if (analysis && thinking && !editing && !scoring && !once) {
      drawBoard();
      updateStatus();
      drawPanel();
    } else refreshSearch();
    if (blind) voice.announce(true);
  }

  @Override
  protected void onStop() {
    foreground = false;
    if (blind) voice.leave();
    playing = false;
    boolean transientSearch = once || scoring;
    if (scoring) {
      game.seek(scoreOrigin);
      scoring = false;
      paused = true;
    }
    if (analysis && transientSearch && !isFinishing()) {
      once = false;
      refreshSearch();
    } else if (!analysis || isFinishing()) invalidateSearch();
    main.removeCallbacks(saveJob);
    persist();
    super.onStop();
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    // Keep analysis during a configuration change within the current app session.
    return analysis;
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    files.state(b);
    b.putBoolean("blind", blind);
    b.putBoolean("blindManual", blindManual);
    b.putBoolean("blindFlipped", blindFlipped);
    if (editing) {
      b.putString("draft", new Position(draft, draftRed).fen());
      if (imageViewFlipped != null) b.putBoolean("imageViewFlipped", imageViewFlipped);
      b.putLongArray("reviewSquares", reviewSquares.toLongArray());
    }
    if (pendingActivation != null) {
      b.putString("providerName", pendingActivation.name);
      b.putString("providerPath", pendingActivation.path);
      b.putString("providerPackage", pendingActivation.pkg);
    }
  }

  @Override
  public void onBackPressed() {
    if (editing) cancelEditor();
    else if (blind && blindReveal) toggleBlindBoard();
    else if (blind && blindManual) toggleBlindManual();
    else if (blind) toggleBlind();
    else if (expanded) showExtraTools(false);
    else if (parentGame != null) exitStudy();
    else {
      if (analysis) stopEngineAndPlayback();
      super.onBackPressed();
    }
  }

  @Override
  protected void onDestroy() {
    closed = true;
    voice.close();
    main.removeCallbacksAndMessages(null);
    engine.close();
    bookWorker.shutdownNow();
    io.execute(files::close);
    io.shutdown();
    sound.release();
    super.onDestroy();
  }
}
