package org.tchess.mobile;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.util.Rational;
import android.widget.*;
import com.sojourners.chess.model.ManualRecord;
import java.io.*;
import java.util.*;

final class Menus {
  private final MainActivity a;
  private final Ui ui;
  private final Preferences p;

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
      this::mode,
      this::position,
      this::records,
      a::study,
      this::engine,
      this::books,
      this::appearance,
      this::help
    };
    ToolButton.Icon[] icons = {
      ToolButton.Icon.RED,
      ToolButton.Icon.EDIT,
      ToolButton.Icon.BOOK,
      ToolButton.Icon.BRANCH,
      ToolButton.Icon.ENGINE,
      ToolButton.Icon.OPEN,
      ToolButton.Icon.SETTINGS,
      ToolButton.Icon.HELP
    };
    ui.drawer(
        new String[] {"对弈方式", "局面与图片", "棋谱管理", "推演棋盘", "引擎管理", "开局库", "外观与布局", "使用说明与版本"},
        icons,
        i -> actions[i].run());
  }

  void newGame() {
    ui.choose(
        "新建棋局",
        new String[] {"我执红，电脑执黑", "我执黑，电脑执红", "同机双人", "机机对弈"},
        i -> {
          MainActivity.Mode[] modes = {
            MainActivity.Mode.HUMAN_RED,
            MainActivity.Mode.HUMAN_BLACK,
            MainActivity.Mode.BOTH_HUMAN,
            MainActivity.Mode.BOTH_ENGINE
          };
          a.newGame(modes[i]);
        });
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
        () -> {
          a.halt();
          a.refreshSearch();
        },
        a::immediate,
        a::alternative);
  }

  void position() {
    list(
        "局面与图片",
        new String[] {
          "新开一局",
          "手动摆子",
          "从相册识别棋盘",
          "从剪贴板识别棋盘图片",
          "复制局面图片",
          "导出棋盘 PNG",
          "输入或粘贴 FEN",
          "复制 FEN",
          "翻转棋盘",
          "交换行棋方",
          "从此局面推演"
        },
        () -> a.replace(new Game(Position.START), "", ""),
        () -> a.enterEditor(Position.copy(a.game.pos().cells), a.game.pos().red, false),
        () -> a.files.pick(DocumentActions.IMAGE),
        a.files::pasteImage,
        a.files::copyImage,
        a.files::saveImage,
        this::inputFen,
        () -> a.copyText("FEN", a.game.pos().fen()),
        a::flip,
        () ->
            a.replace(
                new Game(new Position(Position.copy(a.game.pos().cells), !a.game.pos().red).fen()),
                "",
                ""),
        a::study);
  }

  void inputFen() {
    String fromClip = a.clipText().trim();
    if (!fromClip.contains("/") || fromClip.length() > 400) fromClip = a.game.pos().fen();
    Ui.Form f = ui.new Form("导入 FEN");
    EditText fen = f.field("局面与行棋方", fromClip, true);
    f.show(
        () -> {
          Position pos = Position.parse(fen.getText().toString());
          a.enterEditor(pos.cells, pos.red, false);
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
        () -> a.replace(new Game(Position.START), "", ""),
        () -> a.files.pick(DocumentActions.OPEN),
        () -> a.files.save(false),
        () -> a.files.save(true),
        a.files::library,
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
    a.halt();
    a.refreshSearch();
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
    a.halt();
    a.refreshSearch();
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
    a.halt();
    a.refreshSearch();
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
    a.halt();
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
    String[] formats = {"关闭", "txq", "pgn", "xqf", "cbr"};
    Spinner auto =
        f.select("自动保存格式（棋谱库中可打开）", formats, Arrays.asList(formats).indexOf(p.text("auto", "")));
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
          p.set(
              "auto",
              auto.getSelectedItemPosition() == 0 ? "" : formats[auto.getSelectedItemPosition()]);
          a.persistSoon();
          a.makeLayout();
        });
  }

  void engine() {
    list(
        "引擎管理 · " + p.engine().name,
        new String[] {
          "切换引擎",
          "从文件添加安卓引擎",
          "添加已安装的象棋引擎",
          "搜索与时间设置",
          "协议和自定义选项",
          "查看引擎报告的选项",
          "导入引擎权重文件",
          "移除当前引擎配置"
        },
        this::selectEngine,
        () -> a.files.pick(DocumentActions.BINARY),
        this::addEngine,
        this::engineSettings,
        this::customOptions,
        () -> a.probe(() -> ui.message("引擎选项", String.join("\n\n", a.engineOptions))),
        () -> a.files.pick(DocumentActions.WEIGHT),
        this::removeEngine);
  }

  private void selectEngine() {
    List<String> ids = new ArrayList<>();
    ids.add("builtin");
    ids.addAll(p.list("engineIds"));
    String[] names =
        ids.stream()
            .map(id -> p.text("name:" + id, id.equals("builtin") ? "皮卡鱼" : "引擎"))
            .toArray(String[]::new);
    ui.choose(
        "切换引擎",
        names,
        i -> {
          p.set("engineId", ids.get(i));
          a.engineOptions.clear();
          a.refreshSearch();
        });
  }

  private void addEngine() {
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
          a.probe(() -> a.notice("已连接 " + label));
        });
  }

  private void removeEngine() {
    String id = p.text("engineId", "builtin");
    if (id.equals("builtin")) {
      a.notice("当前为内置皮卡鱼");
      return;
    }
    ui.confirm(
        "移除引擎配置",
        "从引擎列表移除 " + p.engine().name + "？",
        () -> {
          List<String> ids = p.list("engineIds");
          ids.remove(id);
          p.saveList("engineIds", ids);
          p.set("engineId", "builtin");
          a.refreshSearch();
        });
  }

  private void customOptions() {
    {
      String id = p.text("engineId", "builtin");
      Ui.Form f = ui.new Form("引擎配置");
      EditText name = f.field("显示名称", p.engine().name, false);
      Spinner protocol =
          f.select("协议", new String[] {"UCI", "UCCI"}, p.engine().protocol.equals("uci") ? 0 : 1);
      protocol.setEnabled(!id.equals("builtin"));
      EditText values = f.field("每行一项，格式为名称=值", p.text("options:" + id, ""), true);
      f.caption(String.join("\n", a.engineOptions));
      f.show(
          () -> {
            String opts = values.getText().toString();
            for (String line : opts.split("\n"))
              if (!line.trim().isEmpty() && line.indexOf('=') <= 0)
                throw new IllegalArgumentException("选项应为 名称=值");
            p.set("name:" + id, name.getText().toString().trim());
            p.set("protocol:" + id, protocol.getSelectedItemPosition() == 0 ? "uci" : "ucci");
            p.set("options:" + id, opts);
            a.refreshSearch();
          });
    }
  }

  void engineSettings() {
    Ui.Form f = ui.new Form("搜索与时间");
    String[] commands = {"movetime", "depth", "nodes"};
    Spinner mode =
        f.select(
            "搜索限制",
            new String[] {"固定时间", "固定深度", "固定节点数"},
            Arrays.asList(commands).indexOf(p.text("mode", "movetime")));
    EditText ms = f.number("每着计算时间（毫秒）", p.number("value:movetime", 1000)),
        depth = f.number("深度", p.number("value:depth", 12));
    EditText nodes = f.number("节点数", p.number("value:nodes", 50000)),
        threads = f.number("CPU 线程", p.number("threads", 2));
    EditText hash = f.number("哈希表（MB）", p.number("hash", 32)),
        pv = f.number("同时显示的变化线路", p.number("multi", 1));
    EditText min = f.number("引擎出招延迟下限（毫秒）", p.number("engineDelayMin", 0)),
        max = f.number("延迟上限（毫秒）", p.number("engineDelayMax", 0));
    f.show(
        () -> {
          int msValue = f.value(ms, 10, 3600000),
              depthValue = f.value(depth, 1, 128),
              nodeValue = f.value(nodes, 1, Integer.MAX_VALUE);
          int t = f.value(threads, 1, Math.max(2, Runtime.getRuntime().availableProcessors())),
              h = f.value(hash, 1, 1024),
              v = f.value(pv, 1, 30);
          int low = f.value(min, 0, 120000), high = f.value(max, low, 120000);
          p.set("mode", commands[mode.getSelectedItemPosition()]);
          p.set("value:movetime", msValue);
          p.set("value:depth", depthValue);
          p.set("value:nodes", nodeValue);
          p.set("threads", t);
          p.set("hash", h);
          p.set("multi", v);
          p.set("engineDelayMin", low);
          p.set("engineDelayMax", high);
          a.refreshSearch();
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
    List<String> items = p.list("books");
    List<String> names = new ArrayList<>();
    names.add("添加 XQB、OBK 或 pfBook");
    for (String i : items) names.add(new File(i).getName());
    ui.choose(
        "本地库 · 按优先级排列",
        names.toArray(new String[0]),
        i -> {
          if (i == 0) {
            a.files.pick(DocumentActions.BOOK);
            return;
          }
          int at = i - 1;
          list(
              names.get(i),
              new String[] {"上移", "下移", "从列表移除"},
              () -> bookOrder(items, at, at - 1),
              () -> bookOrder(items, at, at + 1),
              () ->
                  ui.confirm(
                      "移除本地库",
                      "移除应用内的开局库副本？",
                      () -> {
                        String file = items.remove(at);
                        p.saveList("books", items);
                        File copy = new File(a.books.folder, file);
                        copy.delete();
                        copy.getParentFile().delete();
                        a.refreshSearch();
                      }));
        });
  }

  private void bookOrder(List<String> ids, int from, int to) {
    if (to < 0 || to >= ids.size()) return;
    Collections.swap(ids, from, to);
    p.saveList("books", ids);
    a.refreshSearch();
    bookList();
  }

  private void appearance() {
    list(
        "外观与布局",
        new String[] {"棋盘与主题", "箭头配色与棋子阴影", "导入桌面棋盘皮肤目录", "小窗查看棋盘", "翻转棋盘"},
        this::display,
        this::colors,
        () -> a.files.pick(DocumentActions.SKIN),
        () -> {
          if (!a.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            a.notice("此设备未提供画中画");
            return;
          }
          if (!a.enterPictureInPictureMode(
              new PictureInPictureParams.Builder().setAspectRatio(new Rational(9, 10)).build()))
            a.notice("系统未允许画中画");
        },
        a::flip);
  }

  private void display() {
    ArrayList<String> skins = new ArrayList<>(Arrays.asList("榉木", "素木", "原版默认", "红黑"));
    File dir = new File(a.getFilesDir(), "skins");
    String[] custom = dir.list();
    if (custom != null) skins.addAll(Arrays.asList(custom));
    Ui.Form f = ui.new Form("棋盘与主题");
    Spinner skin =
        f.select("棋盘皮肤", skins.toArray(new String[0]), skins.indexOf(p.text("skin", "榉木")));
    Spinner theme = f.select("主题", new String[] {"暖黄", "淡绿", "浅色", "深色"}, p.number("theme", 0));
    f.content.addView(ui.button("恢复默认主题", false, () -> theme.setSelection(0)));
    Spinner size =
        f.select(
            "棋盘大小", new String[] {"自适应", "小棋盘", "中棋盘", "大棋盘", "超大棋盘"}, p.number("boardSize", 0));
    CheckBox hint = f.check("棋步提示箭头", p.flag("hints", true)),
        sound = f.check("走棋音效", p.flag("sound", true));
    CheckBox num = f.check("显示线路编号", p.flag("numbers", true)),
        shadow = f.check("棋子阴影", p.flag("shadow", true));
    CheckBox status = f.check("显示详细状态栏", p.flag("status", true)),
        tile = f.check("宽屏平铺棋盘与分析面板", p.flag("tile", false));
    f.show(
        () -> {
          p.set("skin", skins.get(skin.getSelectedItemPosition()));
          p.set("theme", theme.getSelectedItemPosition());
          p.set("boardSize", size.getSelectedItemPosition());
          p.set("hints", hint.isChecked());
          p.set("sound", sound.isChecked());
          p.set("numbers", num.isChecked());
          p.set("shadow", shadow.isChecked());
          p.set("status", status.isChecked());
          p.set("tile", tile.isChecked());
          a.makeLayout();
        });
  }

  private void colors() {
    Ui.Form f = ui.new Form("提示箭头与棋子阴影");
    String[] keys = {"First", "Reply", "Branch"},
        labels = {"推荐第一着", "推荐应着", "棋谱分支"},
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
    CheckBox nums = f.check("显示箭头序号", p.flag("arrowNumbers", true));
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
          p.set("shadowAngle", direction);
          p.set("shadowLength", len);
          p.set("shadowSize", rad);
          a.drawBoard();
        });
  }

  private void help() {
    list(
        "TCHESS 安卓移植版 0.2.0",
        new String[] {"手机操作说明", "桌面版使用手册", "原项目及版本更新", "开源许可与权重说明"},
        () ->
            ui.message(
                "手机操作",
                "点选棋子和落点即可走棋，也可拖动。顶部「红方」「黑方」独立切换引擎执子，亮起表示该方由电脑走。长按其中一个可选择对弈方式。底部「更多」可悔棋、播放或打开棋谱。\n\n"
                    + "「识图」可从相册选图；核对棋子、设置先手后点「完成」。回到旧棋步再走另一着会保存为变招。推演棋盘可单独使用，返回时可选择将推演线路写入主谱。\n\n"
                    + "本地对弈与图片识别可在飞行模式使用。云库在启用后向所选服务发送局面。"),
        () -> link("https://github.com/sojourners/public-Xiangqi/blob/V2.0/MANUAL.md"),
        () -> link("https://github.com/sojourners/public-Xiangqi/releases"),
        () ->
            ui.message(
                "开源许可",
                "基于 sojourners/TCHESS V2.0，GPL-3.0。皮卡鱼引擎 2026-09-06，GPL-3.0；NNUE"
                    + " 权重遵循随附许可，商业用途须获授权。ONNX Runtime 采用 MIT 许可。源码包内附原始许可、来源和构建方法。"));
  }

  private void link(String url) {
    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
  }
}
