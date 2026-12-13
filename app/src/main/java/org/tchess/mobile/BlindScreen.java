package org.tchess.mobile;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import org.tchess.mobile.BlindVoice.Speaker;

/** A voice-first surface sharing only the current game with the regular board layout. */
final class BlindScreen {
  private static final int IVORY = 0xfffff8e9, FAINT = 0xffc2ded7;
  private final MainActivity a;
  private final Ui ui;
  private final BlindVoice voice;
  private final boolean manual, small, withBoard;
  private TextView turn, round, caption, notation, previous, next, mode, action, hint, speaker;
  private View stone;
  private Microphone mic;
  private Switch handsFree;

  BlindScreen(MainActivity activity, LinearLayout root, boolean wide) {
    a = activity;
    ui = a.ui;
    voice = a.voice;
    manual = a.blindManual;
    withBoard = manual || a.blindReveal;
    small = a.getResources().getConfiguration().screenHeightDp < 675;
    int pad = ui.d(small ? 12 : 18);
    LinearLayout header = ui.row();
    header.setPadding(pad, 0, pad, 0);
    root.addView(header, -1, ui.d(small ? 48 : 62));
    TextView exit = button("‹  退出", Ui.panelAccent(), a::toggleBlind);
    exit.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    exit.setContentDescription("退出盲棋");
    header.addView(exit, ui.d(84), -1);
    TextView title = label("盲棋", 20, Ui.INK, true);
    title.setLetterSpacing(.12f);
    header.addView(title, new LayoutParams(0, -1, 1));
    TextView other = button(manual ? "语音模式" : "手动走棋", Ui.panelAccent(), a::toggleBlindManual);
    other.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
    header.addView(other, ui.d(84), -1);

    LinearLayout body = wide ? ui.row() : ui.col();
    body.setPadding(pad, 0, pad, pad);
    root.addView(body, new LayoutParams(-1, 0, 1));
    LinearLayout left = wide ? ui.col() : body;
    LinearLayout right = wide ? ui.col() : body;
    if (wide) {
      body.addView(left, new LayoutParams(0, -1, 1));
      body.addView(new View(a), pad, -1);
      body.addView(right, new LayoutParams(0, -1, 1));
    }
    // Keep the board as tall as possible in landscape. Controls sit beside it.
    float cardShare = withBoard ? (small ? .30f : .25f) : .37f;
    left.addView(card(), new LayoutParams(-1, 0, wide ? 1 : cardShare));
    LinearLayout controls = wide ? (withBoard ? left : right) : ui.col();
    if (!wide) body.addView(controls, new LayoutParams(-1, 0, 1 - cardShare));
    if (withBoard) {
      LayoutParams board = new LayoutParams(-1, 0, 1);
      board.setMargins(0, wide ? 0 : ui.d(8), 0, wide ? 0 : ui.d(4));
      (wide ? right : controls).addView(a.board, board);
    }
    if (manual) {
      hint = label("", 13, Ui.MUTED, false);
      controls.addView(hint, -1, ui.d(24));
    } else {
      mic = new Microphone();
      mic.setOnClickListener(v -> voice.microphone());
      mic.setFocusable(true);
      action = label("", withBoard ? 16 : small ? 18 : 21, Ui.INK, true);
      action.setOnClickListener(v -> voice.microphone());
      action.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      hint = label("", withBoard ? 12 : small ? 13 : 14, Ui.MUTED, false);
      hint.setMaxLines(2);
      hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      if (withBoard) {
        LinearLayout bar = ui.row();
        bar.addView(mic, ui.d(56), -1);
        LinearLayout labels = ui.col();
        labels.setGravity(Gravity.CENTER_VERTICAL);
        labels.addView(action, -1, -2);
        labels.addView(hint, -1, -2);
        bar.addView(labels, new LayoutParams(0, -1, 1));
        LinearLayout toggle = ui.col();
        toggle.setGravity(Gravity.CENTER);
        toggle.addView(label("连续对话", 12, Ui.MUTED, false));
        addSwitch(toggle);
        bar.addView(toggle, ui.d(74), -1);
        controls.addView(bar, -1, ui.d(54));
      } else {
        controls.addView(mic, new LayoutParams(-1, 0, 1));
        controls.addView(action, -1, ui.d(small ? 28 : 36));
        LayoutParams info = new LayoutParams(-1, ui.d(small ? 34 : 44));
        info.bottomMargin = ui.d(small ? 4 : 20);
        controls.addView(hint, info);
      }
    }
    options(wide ? left : controls);
    TextView reveal = ui.button(a.blindReveal ? "隐藏棋盘" : "显示棋盘", true, a::toggleBlindBoard);
    reveal.setTextSize(19);
    reveal.setLetterSpacing(.08f);
    reveal.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),
        ui.shape(Ui.panelAccent(), 16), null));
    LayoutParams toggle = new LayoutParams(-1, ui.d(small ? 50 : 56));
    toggle.topMargin = ui.d(small ? 8 : 12);
    right.addView(reveal, toggle);
  }

  private TextView label(String text, int size, int color, boolean bold) {
    TextView v = ui.label(text, size, color);
    if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    v.setGravity(Gravity.CENTER);
    return v;
  }

  private TextView button(String name, int color, Runnable click) {
    TextView v = label(name, 15, color, true);
    v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3390b9ac), null, ui.shape(-1, 12)));
    v.setFocusable(true);
    v.setOnClickListener(x -> click.run());
    return v;
  }

  private LinearLayout card() {
    LinearLayout card = ui.col();
    GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
        new int[] {0xff155d57, 0xff103f3f});
    surface.setCornerRadius(ui.d(24));
    card.setBackground(surface);
    card.setClipToOutline(true);
    card.setPadding(ui.d(8), 0, ui.d(8), 0);
    LinearLayout top = ui.row();
    top.setPadding(ui.d(12), 0, ui.d(12), 0);
    stone = new View(a);
    top.addView(stone, ui.d(12), ui.d(12));
    turn = label("", 15, IVORY, true);
    turn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    turn.setPadding(ui.d(8), 0, 0, 0);
    top.addView(turn, new LayoutParams(0, -1, 1));
    round = label("", 14, FAINT, false);
    round.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
    top.addView(round);
    card.addView(top, -1, ui.d(small || withBoard ? 38 : 52));

    LinearLayout center = new LinearLayout(a) {
      private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      @Override protected void dispatchDraw(Canvas c) {
        // Two faint palace grids frame the last move without exposing a position.
        paint.setColor(0x1cdef0da);
        paint.setStrokeWidth(ui.d(1));
        float r = Math.min(getWidth() * .13f, getHeight() * .34f);
        c.save();
        c.translate(0, getHeight() * .5f);
        for (int k = 0; k < 2; k++) {
          for (int i = -1; i <= 1; i++) {
            c.drawLine(-r, r*i, r, r*i, paint);
            c.drawLine(r*i, -r, r*i, r, paint);
          }
          c.drawLine(-r, -r, r, r, paint);
          c.drawLine(-r, r, r, -r, paint);
          c.translate(getWidth(), 0);
        }
        c.restore();
        super.dispatchDraw(c);
      }
    };
    center.setOrientation(LinearLayout.VERTICAL);
    center.setGravity(Gravity.CENTER);
    caption = label("", 14, FAINT, false);
    caption.setLetterSpacing(.08f);
    center.addView(caption, -1, -2);
    notation = label("", 40, IVORY, true);
    notation.setLetterSpacing(.1f);
    notation.setMaxLines(1);
    notation.setAutoSizeTextTypeUniformWithConfiguration(16, withBoard ? 32 : 44, 1,
        android.util.TypedValue.COMPLEX_UNIT_SP);
    center.addView(notation, -1, ui.d(withBoard || small ? 46 : 72));
    center.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
      int height = b - t;
      boolean show = height >= ui.d(72);
      caption.setVisibility(show ? View.VISIBLE : View.GONE);
      int size = Math.min(ui.d(withBoard || small ? 46 : 72), height - (show ? caption.getHeight() : 0));
      if (size > 0 && notation.getLayoutParams().height != size) {
        LayoutParams p = (LayoutParams) notation.getLayoutParams();
        p.height = size;
        notation.setLayoutParams(p);
      }
    });
    card.addView(center, new LayoutParams(-1, 0, 1));
    View divider = new View(a);
    divider.setBackgroundColor(0x35d9eee6);
    LayoutParams line = new LayoutParams(-1, ui.d(1));
    line.setMargins(ui.d(10), 0, ui.d(10), 0);
    card.addView(divider, line);
    LinearLayout nav = ui.row();
    previous = button("上一步", IVORY, () -> a.browse(Math.max(0, a.game.ply() - 1)));
    next = button("下一步", IVORY, () -> a.browse(a.game.ply() + 1));
    ui.cell(nav, previous);
    TextView replay = button("重播", 0xffffe0ab, () -> voice.announce(true));
    replay.setTextSize(17);
    ui.cell(nav, replay);
    ui.cell(nav, next);
    card.addView(nav, -1, ui.d(small || withBoard ? 44 : 56));
    return card;
  }

  private void addSwitch(LinearLayout parent) {
    parent.setContentDescription("连续对话");
    parent.setOnClickListener(v -> voice.toggleContinuous());
    parent.setFocusable(true);
    handsFree = new Switch(a);
    handsFree.setFocusable(false);
    handsFree.setClickable(false);
    handsFree.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    parent.addView(handsFree);
  }

  private void options(LinearLayout parent) {
    LinearLayout box = ui.col();
    GradientDrawable bg = ui.shape(Ui.PAPER == 0xff19251f ? Ui.BUTTON : Color.WHITE, 18);
    bg.setStroke(ui.d(1), Ui.LINE);
    box.setBackground(bg);
    box.setPadding(ui.d(12), 0, ui.d(12), 0);
    parent.addView(box, -1, -2);
    if (!withBoard) {
      LinearLayout row = ui.row();
      row.setPadding(ui.d(6), 0, ui.d(4), 0);
      LinearLayout description = ui.col();
      description.addView(ui.title("连续对话", 16));
      if (!small) description.addView(ui.label("轮到你时持续听招，电脑回合暂停", 13, Ui.MUTED));
      row.addView(description, new LayoutParams(0, -2, 1));
      addSwitch(row);
      box.addView(row, -1, ui.d(small ? 46 : 72));
      ui.line(box);
    }
    LinearLayout row = ui.row();
    mode = button("", Ui.panelAccent(), this::chooseMode);
    mode.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    mode.setMaxLines(1);
    mode.setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    mode.setPadding(ui.d(6), 0, 0, 0);
    row.addView(mode, new LayoutParams(0, -1, 1));
    if (manual) row.addView(button("翻转", Ui.panelAccent(), a::flip), ui.d(70), -1);
    else {
      speaker = button("", Ui.panelAccent(), this::chooseSpeaker);
      speaker.setContentDescription("播报声音");
      speaker.setMaxLines(1);
      speaker.setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      row.addView(speaker, ui.d(96), -1);
    }
    row.addView(button("新局", Ui.panelAccent(), () ->
        ui.confirm("开始新局", "结束当前对局，按原对弈方式重新开始？", () -> a.newGame(a.mode))),
        ui.d(60), -1);
    box.addView(row, -1, ui.d(small || withBoard ? 44 : 56));
  }

  private static String speakerName(Speaker sound) {
    switch (sound) {
      case SYSTEM: return "系统语音";
      case WHOLE_MOVE: return "app内置语音";
      default: return "简单合成语音";
    }
  }

  private RadioButton speakerChoice(AlertDialog dialog, Speaker sound, String label) {
    RadioButton option = new RadioButton(dialog.getContext());
    option.setText(label);
    option.setTextSize(16);
    option.setMinHeight(ui.d(56));
    option.setPadding(ui.d(6), ui.d(6), ui.d(6), ui.d(6));
    boolean selected = sound == voice.preferredSpeaker();
    option.setChecked(selected);
    option.setButtonTintList(ColorStateList.valueOf(selected ? Ui.panelAccent() : Ui.MUTED));
    option.setTextColor(selected ? Ui.panelAccent() : Ui.INK);
    option.setOnClickListener(v -> {
      dialog.dismiss();
      voice.selectSpeaker(sound);
    });
    return option;
  }

  private void chooseSpeaker() {
    voice.pause();
    ScrollView scroll = new ScrollView(a);
    LinearLayout rows = ui.col();
    rows.setPadding(ui.d(16), ui.d(8), ui.d(20), 0);
    scroll.addView(rows);
    AlertDialog dialog = new AlertDialog.Builder(a)
        .setTitle("播报声音").setView(scroll).setNegativeButton("返回", null).create();
    Speaker preferred = voice.preferredSpeaker(), active = voice.activeSpeaker();
    if (preferred != active) {
      String status = speakerName(preferred) + " 暂不可用，当前使用 " + speakerName(active);
      TextView note = ui.label(status, 14, Ui.MUTED);
      note.setPadding(ui.d(8), 0, 0, ui.d(6));
      rows.addView(note);
    }
    LinearLayout system = ui.row();
    system.addView(speakerChoice(dialog, Speaker.SYSTEM, "系统中文语音"), new LayoutParams(0, -2, 1));
    Button settings = new Button(dialog.getContext(), null, android.R.attr.borderlessButtonStyle);
    settings.setText("设置");
    settings.setContentDescription("打开系统语音设置");
    settings.setTextColor(Ui.panelAccent());
    settings.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3390b9ac),
        ui.shape(Ui.ACTIVE, 12), null));
    settings.setMinWidth(ui.d(64));
    settings.setMinHeight(ui.d(48));
    settings.setPadding(ui.d(12), ui.d(4), ui.d(12), ui.d(4));
    settings.setOnClickListener(v -> {
      dialog.dismiss();
      try {
        a.startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
      } catch (ActivityNotFoundException | SecurityException e) {
        a.notice("请在手机设置中搜索“文字转语音”，选择中文语音包");
      }
    });
    system.addView(settings);
    rows.addView(system, -1, -2);
    rows.addView(speakerChoice(dialog, Speaker.WHOLE_MOVE, speakerName(Speaker.WHOLE_MOVE)), -1, -2);
    rows.addView(speakerChoice(dialog, Speaker.RECORDING, speakerName(Speaker.RECORDING)), -1, -2);
    dialog.show();
  }

  private void chooseMode() {
    ui.choose("对弈方式", new String[] {"我执红，电脑执黑", "我执黑，电脑执红", "双方手动"},
        i -> a.pickMode(new MainActivity.Mode[] {
            MainActivity.Mode.HUMAN_RED, MainActivity.Mode.HUMAN_BLACK, MainActivity.Mode.BOTH_HUMAN
        }[i]));
  }

  private void available(View v, boolean enabled) {
    v.setEnabled(enabled);
    v.setAlpha(enabled ? 1 : .48f);
  }

  void refresh() {
    Position p = a.game.pos();
    boolean start = a.game.ply() == 0, ended = !p.hasMove();
    String side = p.red ? "红方" : "黑方";
    stone.setBackground(ui.shape(p.red ? 0xffff826c : 0xff112124, 9));
    ((GradientDrawable) stone.getBackground()).setStroke(ui.d(1), IVORY);
    turn.setText(ended ? "对局结束" : side + (p.checked() ? "应将" : "行棋"));
    round.setText("第 " + p.round + " 回合");
    caption.setText(start ? "当前局面" : (p.red ? "黑方" : "红方") + "上一着");
    notation.setText(start ? (Position.START.equals(p.fen()) ? "红方先行" : "开始局面")
        : a.game.node().getCnMove());
    available(previous, !start);
    available(next, !a.game.node().getList().isEmpty());
    boolean paused = a.paused && a.mode != MainActivity.Mode.BOTH_HUMAN;
    String pauseLabel = small ? "·暂停" : " · 已暂停";
    mode.setText(a.modeText() + (paused ? pauseLabel : "") + " ﹀");
    String result = ended ? (p.red ? "黑方胜" : "红方胜") : "";
    if (manual) {
      hint.setText(ended ? result : a.board.selected < 0 ? "点起点和落点，或直接拖动走棋" : "请选择落点");
      return;
    }
    speaker.setText(speakerName(voice.activeSpeaker()));
    mic.setKeepScreenOn(voice.continuous || voice.listening || voice.preparing);
    mic.setContentDescription(voice.continuous ? "停止连续对话"
        : voice.listening || voice.preparing ? "取消听招" : "语音走棋");
    handsFree.setChecked(voice.continuous);
    handsFree.setEnabled(!ended);
    ((View) handsFree.getParent()).setEnabled(!ended);
    ((View) handsFree.getParent()).setSelected(voice.continuous);
    boolean mine = a.voiceTurn();
    boolean canTap = mine && !(voice.continuous && voice.speaking());
    available(mic, canTap);
    action.setEnabled(canTap);
    String state = ended ? result : voice.listening ? "正在听招" : voice.preparing ? "正在准备"
        : voice.speaking() ? "正在播报" : !mine ? "等待对方走棋" : "语音走棋";
    action.setText(state);
    action.setTextColor(voice.listening ? Ui.scoreColor(true) : Ui.INK);
    String help = ended ? "可重播最后一着，或开始新局"
        : voice.listening && voice.continuous
            ? (withBoard ? "只听走法，点麦克风停止"
                : "可说“" + (p.red ? "红棋炮二平五”或“炮二平五”" : "黑棋马二进三”或“马二进三”"))
        : voice.listening ? (withBoard ? "点麦克风取消" : "请说一招，点按麦克风可取消")
        : voice.preparing ? "正在加载离线语音，请稍候"
        : !a.message.isEmpty() && !"开局库".equals(a.message) ? a.message
        : !mine && paused ? "请在下方选择对弈方式继续"
        : !mine && voice.continuous ? "电脑走棋和播报时暂停听招"
        : !mine ? "对方走棋后将自动播报"
        : voice.continuous ? "播报结束后自动听招"
        : withBoard ? "棋盘仅供查看"
        : start && Position.START.equals(p.fen()) ? "点按麦克风，说出“炮二平五”等招法"
        : "点按麦克风，用普通话说一招";
    hint.setText(voice.feedback.isEmpty() ? help : voice.feedback);
    mic.invalidate();
  }

  void ready() {
    if (mic != null) mic.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
  }

  void level(float level) {
    if (mic != null) {
      mic.level = level;
      mic.invalidate();
    }
  }

  private final class Microphone extends View {
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    float level;

    Microphone() { super(a); }

    @Override protected void onDraw(Canvas c) {
      float radius = Math.min(ui.d(66), Math.min(getWidth(), getHeight()) * .34f);
      if (radius == 0) return;
      c.translate(getWidth() * .5f, getHeight() * .5f);
      c.scale(radius / 60, radius / 60);
      int color = voice.listening ? 0xffb63d30 : 0xff12685f;
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(color);
      paint.setAlpha(20);
      c.drawCircle(0, 0, 80 + level*8, paint);
      paint.setAlpha(33);
      c.drawCircle(0, 0, 70 + level*5, paint);
      paint.setColor(color);
      c.drawCircle(0, 0, isPressed() ? 56 : 60, paint);
      paint.setColor(IVORY);
      paint.setStrokeWidth(4);
      paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setStyle(Paint.Style.STROKE);
      c.drawRoundRect(-11, -28, 11, 8, 11, 11, paint);
      c.drawArc(-21, -22, 21, 19, 0, 180, false, paint);
      c.drawLine(0, 19, 0, 29, paint);
      c.drawLine(-11, 29, 11, 29, paint);
    }
  }
}
