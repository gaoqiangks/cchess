package org.cchess.mobile;

import android.app.*;
import android.content.*;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.*;
import com.sojourners.chess.model.ManualRecord;
import java.io.*;
import java.util.*;

final class Menus {
  private static final String PIKAFISH_RELEASE =
      "https://github.com/official-pikafish/Pikafish/releases/tag/Pikafish-2026-09-06";
  private static final String BUNDLED_WEIGHT_INFO =
      "已内置皮卡鱼 2026-09-06 官方棋力权重，默认无需导入。该权重仅供个人非商业使用，商用须另获授权。";

  private final MainActivity a;
  private final Ui ui;
  private final Preferences p;
  private AlertDialog engineDialog;
  private LinearLayout engineRows;

  Menus(MainActivity a) {
    this.a = a;
    ui = a.ui;
    p = a.prefs;
  }

  private void list(String title, String[] labels, Runnable... actions) {
    ui.choose(
        title,
        labels,
        i -> {
          try {
            actions[i].run();
          } catch (Exception e) {
            a.error(e);
          }
        });
  }

  void main() {
    Runnable[] actions = {
      a.files::myRecords, this::records, this::engine, this::books, a::toggleBlind,
      this::imageTools,
      this::appearance, this::help
    };
    ToolButton.Icon[] icons = {
      ToolButton.Icon.SAVE,
      ToolButton.Icon.BOOK,
      ToolButton.Icon.ENGINE,
      ToolButton.Icon.OPEN,
      ToolButton.Icon.EYE,
      ToolButton.Icon.PHOTO,
      ToolButton.Icon.SETTINGS,
      ToolButton.Icon.HELP
    };
    ui.drawer(
        new String[] {
          "我的棋谱", "棋谱管理", "引擎管理", "开局库", a.blind ? "退出盲棋" : "盲棋", "图片工具", "外观与布局", "使用说明与版本"
        },
        icons,
        i -> actions[i].run());
  }

  void mode() {
    list(
        "对弈方式",
        new String[] {
          "我执红 · 引擎执黑",
          "我执黑 · 引擎执红",
          "双方手动 · 同机双人",
          "双方均由引擎走棋",
          "持续分析当前局面",
          "暂停引擎与播放",
          "立即出招",
          "换一招"
        },
        () -> a.pickMode(MainActivity.Mode.HUMAN_RED),
        () -> a.pickMode(MainActivity.Mode.HUMAN_BLACK),
        () -> a.pickMode(MainActivity.Mode.BOTH_HUMAN),
        () -> a.pickMode(MainActivity.Mode.BOTH_ENGINE),
        () -> {
          if (!a.analysis) a.toggleAnalysis();
        },
        a::stopEngineAndPlayback,
        a::immediate,
        a::alternative);
  }

  private void imageTools() {
    list(
        "图片工具",
        new String[] {"从本机文件识图", "从剪贴板识别棋盘图片", "复制局面图片", "导出棋盘 PNG"},
        a.files::pickScreenshotFile,
        a.files::pasteImage,
        a.files::copyImage,
        a.files::saveImage);
  }

  void inputFen() {
    String fromClip = a.clipText().trim();
    if (!fromClip.contains("/") || fromClip.length() > 400) fromClip = a.game.pos().fen();
    Ui.Form f = ui.new Form("导入 FEN");
    EditText fen = f.field("局面与行棋方", fromClip, true);
    f.show(
        () -> {
          Position pos = Position.parse(fen.getText().toString());
          a.enterEditor(pos.cells, pos.red);
        });
  }

  void records() {
    list(
        "棋谱",
        new String[] {
          "新建棋谱",
          "打开棋谱文件",
          "保存",
          "另存为",
          "棋谱目录",
          "更改默认存谱目录",
          "复制当前线路文本",
          "粘贴文本棋谱",
          "比赛信息",
          "当前着注解",
          "变招与顺序",
          "删除当前着及后续",
          "播放当前线路",
          "给当前线路打分",
          "棋谱设置"
        },
        a::newGame,
        () -> a.files.pick(DocumentActions.OPEN),
        () -> a.files.save(false),
        () -> a.files.save(true),
        a.files::library,
        () -> a.files.pick(DocumentActions.CHANGE_DIRECTORY),
        () -> {
          try {
            a.copyText("棋谱", a.files.text());
          } catch (Exception e) {
            a.error(e);
          }
        },
        () -> {
          Ui.Form f = ui.new Form("粘贴棋谱");
          EditText t = f.field("PGN 或中文着法", a.clipText(), true);
          f.show(() -> a.files.pasteRecord(t.getText().toString()));
        },
        this::metadata,
        this::note,
        this::branches,
        this::deleteCurrent,
        a::playback,
        a::scoreLine,
        this::recordSettings);
  }

  void stepMenu() {
    list(
        "棋步",
        new String[] {"添加或修改注解", "选择或整理后续变招", "删除当前着及后续", "从这里推演"},
        this::note,
        this::branches,
        this::deleteCurrent,
        a::study);
  }

  void note() {
    a.pauseForMenu();
    Ui.Form f = ui.new Form("棋步注解");
    ManualRecord node = a.game.node();
    EditText t =
        f.field(
            node.getCnMove() == null ? "当前局面" : node.getCnMove(),
            node.getRemark() == null ? "" : node.getRemark(),
            true);
    f.show(
        () -> {
          node.setRemark(t.getText().toString());
          a.changed();
        });
  }

  private void metadata() {
    a.pauseForMenu();
    Ui.Form f = ui.new Form("比赛信息");
    com.sojourners.chess.manual.ChessManual m = a.game.manual;
    EditText n = f.field("比赛名", m.getName(), false),
        city = f.field("地点", m.getCity(), false),
        date = f.field("日期", m.getDate(), false);
    EditText red = f.field("红方棋手", m.getRed(), false), black = f.field("黑方棋手", m.getBlack(), false);
    f.show(
        () -> {
          m.setName(n.getText().toString());
          m.setCity(city.getText().toString());
          m.setDate(date.getText().toString());
          m.setRed(red.getText().toString());
          m.setBlack(black.getText().toString());
          a.changed();
        });
  }

  void branches() {
    a.pauseForMenu();
    ManualRecord parent = a.game.node();
    List<ManualRecord> children = parent.getList();
    if (children.isEmpty()) {
      a.notice("这里尚无后续着法；回到分岔处走另一着即可添加变招");
      return;
    }
    String[] names = new String[children.size()];
    for (int i = 0; i < names.length; i++)
      names[i] =
          (i == parent.getNext() ? "●  " : "     ")
              + a.game.pos().notation(children.get(i).getMove());
    ui.choose(
        "后续变招",
        names,
        i ->
            list(
                names[i],
                new String[] {"进入此变化", "上移", "下移", "删除此变化及后续"},
                () -> {
                  a.game.forward(i);
                  a.changed();
                },
                () -> reorder(parent, i, i - 1),
                () -> reorder(parent, i, i + 1),
                () ->
                    ui.confirm(
                        "删除变化",
                        "删除这条变化及其所有后续着法？",
                        () -> {
                          a.game.deleteChild(i);
                          a.changed();
                        })));
  }

  private void reorder(ManualRecord node, int index, int to) {
    if (to < 0 || to >= node.getList().size()) {
      a.notice("已到边界");
      return;
    }
    ManualRecord active = node.getList().get(node.getNext());
    Collections.swap(node.getList(), index, to);
    node.setNext(node.getList().indexOf(active));
    a.changed();
    branches();
  }

  private void deleteCurrent() {
    if (a.game.ply() == 0) {
      a.notice("当前位于开始局面");
      return;
    }
    a.pauseForMenu();
    ui.confirm(
        "删除棋步",
        "删除当前着及其全部后续变化？",
        () -> {
          ManualRecord current = a.game.node();
          a.game.back();
          a.game.deleteChild(a.game.node().getList().indexOf(current));
          a.changed();
        });
  }

  private void recordSettings() {
    Ui.Form f = ui.new Form("棋谱设置");
    CheckBox currentAuto = f.check("自动保存当前棋谱", a.records.auto(a.session.id));
    CheckBox newAuto = f.check("新棋谱默认自动保存", a.records.defaultAuto());
    String[] formats = {"关闭", "pgn", "xqf", "cbr"};
    Spinner extra =
        f.select(
            "额外自动备份格式", formats, Math.max(0, Arrays.asList(formats).indexOf(p.text("auto", ""))));
    EditText play = f.number("播放步时（毫秒）", p.number("playMs", 850)),
        score = f.number("打分步时（毫秒）", p.number("scoreMs", 500));
    EditText size = f.number("注解字号", p.number("noteSize", 15));
    CheckBox branches = f.check("在棋盘上显示分支棋步", p.flag("showBranches", true));
    f.show(
        () -> {
          int speed = f.value(play, 80, 120000),
              time = f.value(score, 50, 120000),
              font = f.value(size, 10, 36);
          p.set("playMs", speed);
          p.set("scoreMs", time);
          p.set("noteSize", font);
          p.set("showBranches", branches.isChecked());
          p.set("autoNew", newAuto.isChecked());
          p.set(
              "auto",
              extra.getSelectedItemPosition() == 0 ? "" : formats[extra.getSelectedItemPosition()]);
          a.files.setAuto(a.session.id, currentAuto.isChecked());
          a.persistSoon();
          a.makeLayout();
        });
  }

  void engine() {
    if (engineDialog != null && engineDialog.isShowing()) {
      refreshEngineList();
      return;
    }
    LinearLayout contents = ui.col();
    contents.setPadding(ui.d(14), ui.d(8), ui.d(14), ui.d(4));
    ScrollView scroll = new ScrollView(a);
    engineRows = ui.col();
    scroll.addView(engineRows);
    contents.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
    TextView add = ui.button("添加引擎", true, this::addEngine);
    LinearLayout.LayoutParams footer = new LinearLayout.LayoutParams(-1, ui.d(48));
    footer.topMargin = ui.d(12);
    contents.addView(add, footer);
    engineDialog =
        new AlertDialog.Builder(a)
            .setTitle("引擎管理")
            .setView(contents)
            .setNegativeButton("关闭", null)
            .create();
    engineDialog.setOnDismissListener(
        d -> {
          engineRows = null;
          engineDialog = null;
        });
    refreshEngineList();
    engineDialog.show();
  }

  void refreshEngineList() {
    if (engineRows == null) return;
    engineRows.removeAllViews();
    List<String> ids = p.engines();
    if (ids.isEmpty()) engineRows.addView(ui.label("当前还没有引擎", 15, Ui.MUTED), -1, ui.d(52));
    for (String id : ids) {
      String name = p.engine(id).name;
      boolean active = id.equals(p.text("engineId", "builtin"));
      LinearLayout row = ui.row();
      engineRows.addView(row, -1, ui.d(58));
      TextView select =
          ui.button(
              active ? name + "  ✓" : name,
              active,
              () -> {
                if (id.equals(p.text("engineId", "builtin"))) return;
                p.set("engineId", id);
                a.engineOptions.clear();
                a.refreshSearch();
                refreshEngineList();
              });
      select.setSelected(active);
      select.setContentDescription(name + (active ? "，当前引擎" : "，点按启用"));
      row.addView(select, new LinearLayout.LayoutParams(0, ui.d(48), 1));
      TextView config = ui.button("配置", false, () -> configureEngine(id));
      TextView remove = ui.button("删除", false, () -> removeEngine(id));
      config.setContentDescription("配置" + name);
      remove.setContentDescription("删除" + name);
      remove.setTextColor(Ui.ACCENT);
      for (TextView control : new TextView[] {config, remove}) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.d(52), ui.d(48));
        lp.leftMargin = ui.d(5);
        row.addView(control, lp);
      }
    }
  }

  private void addEngine() {
    List<String> choices = new ArrayList<>(Arrays.asList("从文件添加安卓引擎", "添加已安装的象棋引擎"));
    if (p.flag("builtinRemoved", false)) choices.add("恢复内置皮卡鱼");
    ui.choose(
        "添加引擎",
        choices.toArray(new String[0]),
        i -> {
          if (i == 0) a.files.pick(DocumentActions.BINARY);
          else if (i == 1) addInstalledEngine();
          else {
            p.set("builtinRemoved", false);
            if (p.text("engineId", "").isEmpty()) p.set("engineId", "builtin");
            refreshEngineList();
            a.refreshSearch();
          }
        });
  }

  private void addInstalledEngine() {
    List<InstalledEngines.Entry> engines = InstalledEngines.list(a);
    if (engines.isEmpty()) {
      ui.message("添加安卓象棋引擎", "尚未找到已安装的 Open Exchange 象棋引擎。如果下载了独立的安卓引擎文件，可以返回选择「从文件添加安卓引擎」。");
      return;
    }
    String[] names = engines.stream().map(e -> e.name + " · " + e.pkg).toArray(String[]::new);
    ui.choose(
        "已安装的引擎",
        names,
        i -> {
          InstalledEngines.Entry e = engines.get(i);
          Intent license = new Intent(InstalledEngines.LICENSE).setPackage(e.pkg);
          if (license.resolveActivity(a.getPackageManager()) != null) {
            a.pendingActivation = e;
            a.startActivityForResult(license, DocumentActions.ACTIVATE);
          } else addProvider(e);
        });
  }

  void addProvider(InstalledEngines.Entry e) {
    Ui.Form f = ui.new Form("添加引擎");
    EditText name = f.field("显示名称", e.name, false);
    Spinner protocol = f.select("通信协议", new String[] {"UCI", "UCCI"}, 0);
    f.show(
        () -> {
          String label = name.getText().toString().trim();
          if (label.isEmpty()) throw new IllegalArgumentException("请输入引擎名称");
          String id = e.pkg + "/" + new File(e.path).getName();
          List<String> ids = p.list("engineIds");
          if (!ids.contains(id)) ids.add(id);
          p.saveList("engineIds", ids);
          p.set("name:" + id, label);
          p.set("path:" + id, e.path);
          p.set("protocol:" + id, protocol.getSelectedItemPosition() == 0 ? "uci" : "ucci");
          p.set("engineId", id);
          refreshEngineList();
          a.probe(() -> a.notice("已连接 " + label));
        });
  }

  private void removeEngine(String id) {
    ui.confirm(
        "删除引擎",
        "确定从列表中删除「" + p.engine(id).name + "」及其配置？",
        () -> {
          if (id.equals("builtin")) p.set("builtinRemoved", true);
          else {
            List<String> ids = p.list("engineIds");
            ids.remove(id);
            p.saveList("engineIds", ids);
          }
          SharedPreferences.Editor edit = p.data.edit();
          for (String key : p.data.getAll().keySet())
            if (key.startsWith("engine:" + id + ":")
                || Arrays.asList("name:" + id, "path:" + id, "protocol:" + id, "options:" + id)
                    .contains(key)) edit.remove(key);
          edit.apply();
          if (id.equals(p.text("engineId", "builtin"))) {
            List<String> left = p.engines();
            p.set("engineId", left.isEmpty() ? "" : left.get(0));
            a.engineOptions.clear();
            if (left.isEmpty()) a.pickMode(MainActivity.Mode.BOTH_HUMAN);
            else a.refreshSearch();
          }
          refreshEngineList();
        });
  }

  private void configureEngine(String id) {
    Engine.Config config = p.engine(id);
    String prefix = "engine:" + id + ":";
    Ui.Form f = ui.new Form("配置 · " + config.name);
    if (id.equals("builtin")) {
      f.content.addView(
          ui.label(
              BuildConfig.BUNDLED_PIKAFISH
                  ? BUNDLED_WEIGHT_INFO
                  : "从皮卡鱼官方 2026-09-06 发布包解压 pikafish.nnue，再选择该文件。个人非商业使用适用官方权重许可。",
              14, Ui.MUTED));
      f.content.addView(ui.button("前往皮卡鱼官方下载页", false, () -> link(PIKAFISH_RELEASE)));
    }
    int weightRow = f.content.getChildCount();
    EditText name = f.field("显示名称", config.name, false);
    Spinner protocol =
        f.select("通信协议", new String[] {"UCI", "UCCI"}, config.protocol.equals("uci") ? 0 : 1);
    protocol.setEnabled(!id.equals("builtin"));
    String[] commands = {"movetime", "depth", "nodes"};
    Spinner mode =
        f.select(
            "搜索限制",
            new String[] {"固定时间", "固定深度", "固定节点数"},
            Arrays.asList(commands).indexOf(p.text(prefix + "mode", p.text("mode", "movetime"))));
    EditText ms = f.number("每着计算时间（毫秒）", p.engineNumber(id, "value:movetime", 1000)),
        depth = f.number("深度", p.engineNumber(id, "value:depth", 12));
    EditText nodes = f.number("节点数", p.engineNumber(id, "value:nodes", 50000)),
        threads = f.number("CPU 线程", config.threads);
    EditText hash = f.number("哈希表（MB）", config.hash), pv = f.number("同时显示的变化线路", config.multi);
    EditText min = f.number("引擎出招延迟下限（毫秒）", p.engineNumber(id, "engineDelayMin", 0)),
        max = f.number("延迟上限（毫秒）", p.engineNumber(id, "engineDelayMax", 0));
    EditText values = f.field("自定义选项（每行 名称=值）", config.options, true);
    f.content.addView(ui.button("查看引擎报告的选项", false, () -> reportOptions(id)));
    f.content.addView(
        ui.button("导入引擎权重文件", false, () -> a.files.pickWeight(id, values)),
        id.equals("builtin") ? weightRow : f.content.getChildCount());
    if (id.equals("builtin") && BuildConfig.BUNDLED_PIKAFISH)
      f.content.addView(restoreWeightsButton(values), weightRow + 1);
    f.show(
        () -> {
          int msValue = f.value(ms, 10, 3600000),
              depthValue = f.value(depth, 1, 128),
              nodeValue = f.value(nodes, 1, Integer.MAX_VALUE);
          int t = f.value(threads, 1, Math.max(2, Runtime.getRuntime().availableProcessors())),
              h = f.value(hash, 1, 1024),
              v = f.value(pv, 1, 30);
          int low = f.value(min, 0, 120000), high = f.value(max, low, 120000);
          String label = name.getText().toString().trim(), options = values.getText().toString();
          if (label.isEmpty()) throw new IllegalArgumentException("请输入引擎名称");
          for (String line : options.split("\n"))
            if (!line.trim().isEmpty() && line.indexOf('=') <= 0)
              throw new IllegalArgumentException("选项应为 名称=值");
          p.set("name:" + id, label);
          p.set("protocol:" + id, protocol.getSelectedItemPosition() == 0 ? "uci" : "ucci");
          p.set("options:" + id, options);
          p.set(prefix + "mode", commands[mode.getSelectedItemPosition()]);
          p.set(prefix + "value:movetime", msValue);
          p.set(prefix + "value:depth", depthValue);
          p.set(prefix + "value:nodes", nodeValue);
          p.set(prefix + "threads", t);
          p.set(prefix + "hash", h);
          p.set(prefix + "multi", v);
          p.set(prefix + "engineDelayMin", low);
          p.set(prefix + "engineDelayMax", high);
          if (id.equals(p.text("engineId", "builtin"))) a.refreshSearch();
          refreshEngineList();
        });
  }

  private TextView restoreWeightsButton(EditText values) {
    TextView restore =
        ui.button(
            "恢复内置权重",
            false,
            () -> {
              values.setText(withoutEvalFile(values.getText().toString()));
              a.notice("点「保存」后恢复内置权重");
            });
    TextWatcher watcher =
        new TextWatcher() {
          @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
          @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable text) {
            String options = text.toString();
            restore.setVisibility(options.equals(withoutEvalFile(options)) ? View.GONE : View.VISIBLE);
          }
        };
    values.addTextChangedListener(watcher);
    watcher.afterTextChanged(values.getText());
    return restore;
  }

  private static String withoutEvalFile(String options) {
    List<String> keep = new ArrayList<>();
    for (String line : options.split("\n", -1)) {
      int sep = line.indexOf('=');
      if (sep < 0 || !line.substring(0, sep).trim().equalsIgnoreCase("EvalFile")) keep.add(line);
    }
    return String.join("\n", keep);
  }

  private void reportOptions(String id) {
    Engine probe = new Engine(a);
    probe.submit(
        p.engine(id),
        Position.START,
        "",
        null,
        "",
        new Engine.Listener() {
          public void options(List<String> options) {
            probe.close();
            if (!a.closed)
              ui.message("引擎选项", options.isEmpty() ? "此引擎未报告额外选项" : String.join("\n\n", options));
          }

          public void error(String error) {
            probe.close();
            if (!a.closed) a.notice(error);
          }
        });
  }

  void books() {
    list("开局库", new String[] {"库招与云库设置", "本地库管理"}, this::bookSettings, this::bookList);
  }

  void bookSettings() {
    Ui.Form f = ui.new Form("库招设置");
    CheckBox enable = f.check("对弈时优先走库招", p.flag("bookMoves", true));
    CheckBox cloud = f.check("启用云库查询", p.flag("cloud", false)),
        end = f.check("云库仅用残局库招", p.flag("cloudFinal", false));
    CheckBox local = f.check("优先使用本地库", p.flag("localFirst", true));
    EditText url = f.field("云库地址", p.text("cloudUrl", Books.DEFAULT_CLOUD), false);
    EditText timeout = f.number("云库超时（毫秒）", p.number("cloudTimeout", 2500)),
        cut = f.number("脱谱回合数", p.number("bookCutoff", 30));
    Spinner rule =
        f.select("库招策略", new String[] {"最高分", "最高胜率", "正分随机", "完全随机"}, p.number("bookRule", 0));
    EditText min = f.number("库招延迟下限（毫秒）", p.number("bookDelayMin", 0)),
        max = f.number("延迟上限（毫秒）", p.number("bookDelayMax", 0));
    f.show(
        () -> {
          String addr = url.getText().toString().trim();
          Uri u = Uri.parse(addr);
          if (!("http".equals(u.getScheme()) || "https".equals(u.getScheme()))
              || u.getHost() == null) throw new IOException("请输入完整的云库地址");
          int t = f.value(timeout, 100, 30000),
              steps = f.value(cut, 0, 500),
              low = f.value(min, 0, 120000),
              high = f.value(max, low, 120000);
          p.set("bookMoves", enable.isChecked());
          p.set("cloud", cloud.isChecked());
          p.set("cloudFinal", end.isChecked());
          p.set("localFirst", local.isChecked());
          p.set("cloudUrl", addr);
          p.set("cloudTimeout", t);
          p.set("bookCutoff", steps);
          p.set("bookRule", rule.getSelectedItemPosition());
          p.set("bookDelayMin", low);
          p.set("bookDelayMax", high);
          a.refreshSearch();
        });
  }

  void bookList() {
    ScrollView scroll = new ScrollView(a);
    LinearLayout content = ui.col();
    content.setPadding(ui.d(20), ui.d(10), ui.d(20), ui.d(4));
    scroll.addView(content);
    AlertDialog dialog =
        new AlertDialog.Builder(a)
            .setTitle("本地库 · 按优先级排列")
            .setView(scroll)
            .setNegativeButton("返回", null)
            .create();
    TextView add =
        ui.button(
            "添加 XQB、OBK 或 pfBook",
            false,
            () -> {
              dialog.dismiss();
              a.files.pick(DocumentActions.BOOK);
            });
    add.setMinHeight(ui.d(48));
    add.setTextColor(Ui.GREEN);
    content.addView(add, -1, -2);
    LinearLayout rows = ui.col();
    rows.setPadding(0, ui.d(6), 0, 0);
    content.addView(rows, -1, -2);
    showBookRows(rows);
    dialog.show();
  }

  private void showBookRows(LinearLayout rows) {
    rows.removeAllViews();
    List<String> ids = p.list("books");
    if (ids.isEmpty()) rows.addView(ui.label("尚未添加本地开局库", 14, Ui.MUTED), -1, ui.d(48));
    for (String id : ids) {
      if (rows.getChildCount() > 0) ui.line(rows);
      String name = new File(id).getName();
      LinearLayout row = ui.row();
      row.setPadding(0, ui.d(6), 0, ui.d(6));
      TextView label = ui.label(name, 16, Ui.INK);
      label.setMinHeight(ui.d(48));
      label.setPadding(ui.d(4), ui.d(6), ui.d(10), ui.d(6));
      label.setFocusable(true);
      Runnable remove = () -> confirmBookDeletion(rows, id, name);
      label.setOnClickListener(
          v -> list(
              name,
              new String[] {"上移", "下移", "从列表移除"},
              () -> moveBook(rows, id, -1),
              () -> moveBook(rows, id, 1),
              remove));
      row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
      TextView delete = ui.button("删除", false, remove);
      delete.setTextColor(Ui.ACCENT);
      delete.setContentDescription("删除 " + name);
      delete.setMinHeight(ui.d(48));
      row.addView(delete, ui.d(56), -2);
      rows.addView(row, -1, -2);
    }
  }

  private void confirmBookDeletion(LinearLayout rows, String id, String name) {
    new AlertDialog.Builder(a)
        .setTitle("删除开局库")
        .setMessage("确定删除「" + name + "」？\n\n只删除应用内的副本，保留原文件。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "删除",
            (dialog, which) ->
                a.job(
                    "正在删除开局库",
                    () -> {
                      a.books.deleteCopy(id);
                      return id;
                    },
                    deleted -> {
                      List<String> ids = p.list("books");
                      ids.remove(deleted);
                      updateBooks(rows, ids);
                    }))
        .show();
  }

  private void moveBook(LinearLayout rows, String id, int delta) {
    List<String> ids = p.list("books");
    int from = ids.indexOf(id), to = from + delta;
    if (from < 0 || to < 0 || to >= ids.size()) return;
    Collections.swap(ids, from, to);
    updateBooks(rows, ids);
  }

  private void updateBooks(LinearLayout rows, List<String> ids) {
    p.saveList("books", ids);
    showBookRows(rows);
    a.refreshSearch();
  }

  private void appearance() {
    list(
        "外观与布局",
        new String[] {"棋盘", "棋子", "箭头配色与棋子阴影"},
        () -> themeGallery(true),
        () -> themeGallery(false),
        this::colors);
  }

  private void themeGallery(boolean boards) {
    String category = boards ? "棋盘" : "棋子";
    String current = ThemeArt.selected(p, boards);
    List<String> names = ThemeArt.choices(a, boards);
    GridView grid = new GridView(a);
    int columns = a.getResources().getConfiguration().screenWidthDp >= 600 ? 3 : 2;
    int height = boards ? 134 : 94;
    grid.setNumColumns(columns);
    grid.setHorizontalSpacing(ui.d(8));
    grid.setVerticalSpacing(ui.d(8));
    grid.setPadding(ui.d(13), ui.d(8), ui.d(13), ui.d(8));
    grid.setClipToPadding(false);
    BoardView samples = new BoardView(a, p, null);
    android.util.LruCache<String, android.graphics.Bitmap> previews =
        new android.util.LruCache<>(12);
    grid.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return names.size();
          }

          public String getItem(int i) {
            return names.get(i);
          }

          public long getItemId(int i) {
            return i;
          }

          public android.view.View getView(
              int i, android.view.View recycled, android.view.ViewGroup parent) {
            LinearLayout card;
            if (recycled == null) {
              card = ui.col();
              card.setLayoutParams(new AbsListView.LayoutParams(-1, ui.d(height)));
              card.setPadding(ui.d(3), ui.d(3), ui.d(3), 0);
              ImageView image = new ImageView(a);
              image.setScaleType(ImageView.ScaleType.FIT_CENTER);
              card.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
              TextView name = ui.label("", 14, Ui.INK);
              name.setGravity(android.view.Gravity.CENTER);
              card.addView(name, -1, ui.d(27));
            } else card = (LinearLayout) recycled;
            String name = getItem(i);
            boolean selected = current.equals(name);
            android.graphics.Bitmap preview = previews.get(name);
            if (preview == null) {
              preview = samples.preview(name, boards);
              previews.put(name, preview);
            }
            ((ImageView) card.getChildAt(0)).setImageBitmap(preview);
            TextView label = (TextView) card.getChildAt(1);
            label.setText(selected ? "✓  " + name : name);
            label.setTextColor(selected ? Ui.GREEN : Ui.INK);
            android.graphics.drawable.GradientDrawable bg =
                ui.shape(selected ? Ui.ACTIVE : Ui.PAPER, 9);
            bg.setStroke(ui.d(selected ? 2 : 1), selected ? Ui.GREEN : Ui.LINE);
            card.setBackground(bg);
            card.setContentDescription(category + " · " + name + (selected ? "，已选" : ""));
            return card;
          }
        });
    LinearLayout body = ui.col();
    int rows = (names.size() + columns - 1) / columns;
    body.addView(
        grid,
        -1,
        ui.d(
            Math.min(
                16 + rows * (height + 8),
                Math.max(100, (int) (a.getResources().getConfiguration().screenHeightDp * .67)))));
    AlertDialog dialog =
        new AlertDialog.Builder(a)
            .setTitle(category)
            .setView(body)
            .setNegativeButton("返回", null)
            .create();
    grid.setOnItemClickListener(
        (parent, view, i, id) -> {
          p.set(boards ? "boardStyle" : "pieceStyle", names.get(i));
          dialog.dismiss();
          a.makeLayout();
        });
    dialog.show();
  }

  private void colors() {
    Ui.Form f = ui.new Form("箭头配色与棋子阴影");
    CheckBox hints = f.check("显示棋步提示箭头", p.flag("hints", true));
    LinearLayout widthControls = ui.col();
    f.content.addView(widthControls);
    EditText depth = f.number("每方提示几招（1–" + Preferences.MAX_HINT_MOVES_PER_SIDE + "）", p.hintMovesPerSide());
    depth.setContentDescription("每方提示几招");
    f.caption("红黑各自从 1 编号。设为 3 时，每条线路红方最多显示 3 招，黑方也最多显示 3 招。");
    CheckBox nums = f.check("显示箭头序号", p.flag("arrowNumbers", true));
    CheckBox shadow = f.check("显示棋子阴影", p.flag("shadow", true));
    String[] keys = {"First", "Reply", "Branch"},
        labels = {"当前行棋方", "对方应招", "棋谱分支"},
        defaults = {"#367869", "#78577e", "#a14d32"};
    EditText[] colors = new EditText[3], inks = new EditText[3], opacity = new EditText[3];
    for (int i = 0; i < 3; i++) {
      colors[i] =
          f.field(labels[i] + " · 颜色 #RRGGBB", p.text("color" + keys[i], defaults[i]), false);
      inks[i] = f.field(labels[i] + " · 序号颜色", p.text("ink" + keys[i], "#FFFFFF"), false);
      opacity[i] = f.number(labels[i] + " · 不透明度 %", p.number("opacity" + keys[i], 72));
      int row = i;
      f.content.addView(
          ui.button(
              "恢复默认" + labels[row],
              false,
              () -> {
                colors[row].setText(defaults[row]);
                inks[row].setText("#FFFFFF");
                opacity[row].setText("72");
              }));
    }
    SeekBar width = arrowWidthControl(widthControls, nums, colors[0], inks[0], opacity[0]);
    EditText angle = f.number("阴影角度（度）", p.number("shadowAngle", 45)),
        length = f.number("阴影长度 %", p.number("shadowLength", 10)),
        size = f.number("阴影大小 %", p.number("shadowSize", 95));
    f.content.addView(
        ui.button(
            "恢复默认阴影",
            false,
            () -> {
              angle.setText("45");
              length.setText("10");
              size.setText("95");
            }));
    f.show(
        () -> {
          int movesPerSide = f.value(depth, 1, Preferences.MAX_HINT_MOVES_PER_SIDE);
          int[] alphas = new int[3];
          for (int i = 0; i < 3; i++) {
            for (EditText field : new EditText[] {colors[i], inks[i]})
              if (!field.getText().toString().trim().matches("#[0-9a-fA-F]{6}"))
                throw new IOException("请输入六位十六进制颜色，以 # 开头");
            alphas[i] = f.value(opacity[i], 0, 100);
          }
          int direction = f.value(angle, 0, 360),
              len = f.value(length, 0, 50),
              rad = f.value(size, 0, 100);
          for (int i = 0; i < 3; i++) {
            p.set("color" + keys[i], colors[i].getText().toString().trim());
            p.set("ink" + keys[i], inks[i].getText().toString().trim());
            p.set("opacity" + keys[i], alphas[i]);
          }
          p.set("arrowNumbers", nums.isChecked());
          p.set("arrowWidthPercent", width.getProgress());
          p.set("hintPlies", movesPerSide);
          p.set("hints", hints.isChecked());
          p.set("shadow", shadow.isChecked());
          p.set("shadowAngle", direction);
          p.set("shadowLength", len);
          p.set("shadowSize", rad);
          a.drawBoard();
        });
  }

  private SeekBar arrowWidthControl(LinearLayout controls, CheckBox numbers,
      EditText arrowColor, EditText numberColor, EditText opacity) {
    SeekBar width = new SeekBar(a);
    width.setMin(Preferences.MIN_ARROW_WIDTH_PERCENT);
    width.setMax(Preferences.MAX_ARROW_WIDTH_PERCENT);
    width.setProgress(p.arrowWidthPercent());
    width.setContentDescription("箭头粗细");
    TextView label = ui.label("箭头粗细  " + width.getProgress() + "%", 16, Ui.INK);
    class Sample extends View implements TextWatcher {
      private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      private int fill = 0xff367869, ink = Color.WHITE, alpha = 72;

      Sample() {
        super(a);
        setContentDescription("当前行棋方箭头预览");
      }

      private int editedColor(EditText field, int previous) {
        String value = field.getText().toString().trim();
        return value.matches("#[0-9a-fA-F]{6}") ? Color.parseColor(value) : previous;
      }

      void refresh() {
        fill = editedColor(arrowColor, fill);
        ink = editedColor(numberColor, ink);
        String value = opacity.getText().toString().trim();
        if (value.matches("[0-9]{1,3}")) {
          int percent = Integer.parseInt(value);
          if (percent <= 100) alpha = percent;
        }
        invalidate();
      }

      @Override public void afterTextChanged(Editable unused) { refresh(); }
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

      @Override
      protected void onDraw(Canvas canvas) {
        paint.setColor(fill);
        paint.setAlpha(alpha * 255 / 100);
        float y = getHeight() / 2f;
        BoardView.drawArrowShape(canvas, paint, ui.d(8), y, getWidth() - ui.d(8), y,
            getHeight() * 1.1f, width.getProgress(), numbers.isChecked() ? "3" : "", ink);
      }
    }
    Sample sample = new Sample();
    sample.refresh();
    arrowColor.addTextChangedListener(sample);
    numberColor.addTextChangedListener(sample);
    opacity.addTextChangedListener(sample);
    numbers.setOnCheckedChangeListener((button, checked) -> sample.invalidate());
    LinearLayout row = ui.row();
    row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
    row.addView(sample, ui.d(104), ui.d(44));
    controls.addView(row);
    controls.addView(width);
    width.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
        label.setText("箭头粗细  " + progress + "%");
        sample.invalidate();
      }

      public void onStartTrackingTouch(SeekBar bar) {}
      public void onStopTrackingTouch(SeekBar bar) {}
    });
    return width;
  }

  void weightsHelp() {
    if (BuildConfig.BUNDLED_PIKAFISH) {
      configureEngine("builtin");
      return;
    }
    new AlertDialog.Builder(a)
        .setTitle("导入皮卡鱼棋力权重")
        .setMessage("引擎已安装。从皮卡鱼官方 2026-09-06 发布包中解压 pikafish.nnue，然后选择该文件。导入一次后，即可离线对弈和分析。")
        .setPositiveButton("选择权重文件", (dialog, which) -> a.files.pickWeight("builtin", null))
        .setNeutralButton("官方下载", (dialog, which) -> link(PIKAFISH_RELEASE))
        .setNegativeButton("稍后", null)
        .show();
  }

  private void help() {
    list(
        a.getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME,
        new String[] {"手机操作说明", "桌面版使用手册", "原项目及版本更新", "开源许可与权重说明"},
        () ->
            ui.message(
                "手机操作",
                "新局、打开棋谱或导入局面后，双方均为手动，持续分析关闭。点选棋子和落点即可走棋，也可拖动。顶部「红方」「黑方」独立切换引擎执子，亮起表示该方由电脑走。长按其中一个可选择对弈方式。底栏可直接摆子、存谱、换先或识图。点「更多」可播放、悔棋、打开棋谱、开关指示线或切换标准与精简模式。\n\n"
                    + "点「菜单 → 盲棋」进入独立报招页。点麦克风，允许录音后说一招，如「炮二平五」。语音离线识别，不保存录音。打开「连续对话」，电脑走棋和播报期间暂停听招，轮到你就自动开始。可以说「黑棋马二进三」「黑马二进三」或「马二进三」。无关话语和无效招法会被忽略。退出盲棋或切到后台会停止听招。点「重播」再听上一着。点下方的声音名称可选择系统中文语音、app内置语音或简单合成语音。系统中文语音右侧的「设置」可以打开手机的语音设置。点「显示棋盘」查看棋子，再点「隐藏棋盘」收起。「手动走棋」可点选或拖动。点「退出」回到原局面。\n\n"
                    + "点底部「识图」可从系统相册选择棋局图片；核对棋子、设置先手后点「完成」。回到旧棋步再走另一着会保存为变招。推演棋盘可单独使用，返回时可选择将推演线路写入主谱。\n\n"
                    + "本地对弈与图片识别可在飞行模式使用。云库在启用后向所选服务发送局面。"),
        () -> link("https://github.com/sojourners/public-Xiangqi/blob/V2.0/MANUAL.md"),
        () -> link("https://github.com/sojourners/public-Xiangqi/releases"),
        () ->
            ui.message(
                "开源许可",
                "本项目移植自 sojourners 的 TCHESS V2.0。移植代码和皮卡鱼引擎采用 GPLv3。"
                    + (BuildConfig.BUNDLED_PIKAFISH
                        ? BUNDLED_WEIGHT_INFO
                        : "引擎对应版本为 2026-09-06。棋力权重由用户从皮卡鱼官方获取，商业使用须另获授权。")
                    + "象棋识图模型标注 AGPLv3，ONNX Runtime 采用 MIT 许可。源码与第三方声明见"
                    + " github.com/gaoqiangks/cchess。"));
  }

  private void link(String url) {
    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
  }
}
