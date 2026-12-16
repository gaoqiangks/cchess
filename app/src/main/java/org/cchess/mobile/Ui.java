package org.cchess.mobile;

import android.app.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;

final class Ui {
  static int INK, MUTED, PAPER, ACCENT, LINE, GREEN, BUTTON, ACTIVE;

  static void theme(int style) {
    boolean dark = style == 3;
    INK = dark ? 0xffedf0ec : 0xff242b29;
    MUTED = dark ? 0xffbdc8c1 : 0xff626e68;
    ACCENT = dark ? 0xffedb6a5 : 0xff94503b;
    PAPER = dark ? 0xff19251f : style == 1 ? 0xfff1f6ef : style == 2 ? 0xffffffff : 0xfffcfbf8;
    LINE = dark ? 0xff3d4841 : 0xffe2e5df;
    GREEN = dark ? 0xff79b7a4 : 0xff286d60;
    BUTTON = dark ? 0xff303c34 : style == 1 ? 0xffe3ece0 : 0xffeff1ec;
    ACTIVE = dark ? 0xff354c42 : 0xffdcece5;
  }

  final Activity a;

  Ui(Activity a) {
    this.a = a;
  }

  int d(float n) {
    return Math.round(a.getResources().getDisplayMetrics().density * n);
  }

  LinearLayout col() {
    LinearLayout l = new LinearLayout(a);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  LinearLayout row() {
    LinearLayout l = new LinearLayout(a);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  static int panelAccent() {
    return PAPER == 0xff19251f ? GREEN : 0xff096f70;
  }

  static int scoreColor(boolean red) {
    return red ? (PAPER == 0xff19251f ? 0xffffa79a : 0xffbd3029) : 0xff202020;
  }

  static int scoreBackdrop(boolean red) {
    return !red && PAPER == 0xff19251f ? 0xffe6eae7 : android.graphics.Color.TRANSPARENT;
  }

  TextView label(CharSequence s, int size, int color) {
    TextView t = new TextView(a);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setIncludeFontPadding(false);
    t.setGravity(Gravity.CENTER_VERTICAL);
    return t;
  }

  TextView title(String s, int size) {
    TextView t = label(s, size, INK);
    t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    return t;
  }

  GradientDrawable shape(int fill, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fill);
    d.setCornerRadius(d(radius));
    return d;
  }

  TextView button(String name, boolean primary, Runnable action) {
    TextView t = label(name, 14, primary ? (PAPER == 0xff19251f ? 0xff142b22 : 0xffffffff) : INK);
    t.setGravity(Gravity.CENTER);
    t.setMaxLines(2);
    t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    t.setPadding(d(5), d(3), d(5), d(3));
    t.setMinHeight(d(39));
    t.setBackground(
        new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x22878770),
            shape(primary ? GREEN : BUTTON, 8),
            null));
    t.setOnClickListener(v -> action.run());
    t.setFocusable(true);
    return t;
  }

  void cell(LinearLayout row, View view) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
    p.setMargins(d(2), 0, d(2), 0);
    row.addView(view, p);
  }

  void rowButton(LinearLayout row, String name, boolean primary, Runnable fn) {
    cell(row, button(name, primary, fn));
  }

  LinearLayout bar(LinearLayout parent, int height) {
    LinearLayout row = row();
    row.setPadding(d(5), d(2), d(5), d(2));
    parent.addView(row, -1, d(height));
    return row;
  }

  void line(LinearLayout l) {
    View v = new View(a);
    v.setBackgroundColor(LINE);
    l.addView(v, -1, d(1));
  }

  ToolButton tool(
      LinearLayout row, ToolButton.Icon icon, String label, String description, Runnable action) {
    ToolButton view = new ToolButton(a, icon, label, description, action);
    row.addView(view, new LinearLayout.LayoutParams(0, -1, 1));
    return view;
  }

  TextView choice(String text, boolean selected, Runnable action) {
    TextView v = label(text, 12, selected ? GREEN : MUTED);
    v.setGravity(Gravity.CENTER);
    v.setSelected(selected);
    v.setSingleLine();
    v.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    v.setBackground(shape(selected ? ACTIVE : BUTTON, 12));
    v.setOnClickListener(x -> action.run());
    v.setFocusable(true);
    return v;
  }

  void drawer(String[] items, ToolButton.Icon[] icons, java.util.function.IntConsumer select) {
    Dialog dialog = new Dialog(a);
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout content = col();
    content.setBackgroundColor(PAPER);
    LinearLayout heading = bar(content, 69);
    TextView title = title(a.getString(R.string.app_name), 24);
    title.setLetterSpacing(.045f);
    title.setPadding(d(12), 0, 0, 0);
    heading.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
    TextView close = button("关闭", false, dialog::dismiss);
    heading.addView(close, d(52), d(36));
    line(content);
    ScrollView scroll = new ScrollView(a);
    LinearLayout rows = col();
    rows.setPadding(d(9), d(7), d(9), d(12));
    scroll.addView(rows);
    content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    for (int i = 0; i < items.length; i++) {
      int index = i;
      if (i == 4) line(rows);
      LinearLayout row = row();
      row.setPadding(d(3), 0, d(6), 0);
      row.setBackground(shape(PAPER, 6));
      ToolButton icon = new ToolButton(a, icons[i], "", items[i], () -> {});
      icon.setClickable(false);
      icon.setFocusable(false);
      icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      row.addView(icon, d(42), d(36));
      TextView name = label(items[i], 16, INK);
      row.addView(name, new LinearLayout.LayoutParams(0, -1, 1));
      row.addView(label("›", 20, MUTED));
      row.setContentDescription(items[i]);
      row.setFocusable(true);
      row.setOnClickListener(
          v -> {
            dialog.dismiss();
            select.accept(index);
          });
      rows.addView(row, -1, d(51));
    }
    dialog.setContentView(content);
    Window win = dialog.getWindow();
    win.setBackgroundDrawableResource(android.R.color.transparent);
    win.setGravity(Gravity.START | Gravity.TOP);
    win.setLayout(
        Math.min(d(320), Math.round(a.getResources().getDisplayMetrics().widthPixels * .84f)), -1);
    dialog.setCanceledOnTouchOutside(true);
    dialog.show();
  }

  void choose(String title, String[] options, java.util.function.IntConsumer click) {
    new AlertDialog.Builder(a)
        .setTitle(title)
        .setItems(options, (d, i) -> click.accept(i))
        .setNegativeButton("返回", null)
        .show();
  }

  void confirm(String title, String text, Runnable yes) {
    new AlertDialog.Builder(a)
        .setTitle(title)
        .setMessage(text)
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> yes.run())
        .show();
  }

  void message(String title, String body) {
    new AlertDialog.Builder(a).setTitle(title).setMessage(body).setPositiveButton("好", null).show();
  }

  interface Save {
    void run() throws Exception;
  }

  final class Form {
    final LinearLayout content = col();
    final ScrollView scroll = new ScrollView(a);
    final String title;

    Form(String title) {
      this.title = title;
      content.setPadding(d(22), d(7), d(22), d(12));
      scroll.addView(content);
    }

    void caption(String s) {
      TextView t = label(s, 13, MUTED);
      t.setPadding(0, d(10), 0, d(3));
      content.addView(t);
    }

    EditText field(String name, String value, boolean multiline) {
      caption(name);
      EditText e = new EditText(a);
      e.setTextSize(16);
      e.setText(value);
      e.setSingleLine(!multiline);
      if (multiline) {
        e.setMinLines(2);
        e.setMaxLines(6);
        e.setGravity(Gravity.TOP);
      }
      content.addView(e);
      return e;
    }

    EditText number(String name, int value) {
      EditText t = field(name, String.valueOf(value), false);
      t.setInputType(InputType.TYPE_CLASS_NUMBER);
      return t;
    }

    int value(EditText input, int low, int high) {
      int n;
      try {
        n = Integer.parseInt(input.getText().toString().trim());
      } catch (NumberFormatException e) {
        n = -1;
      }
      if (n < low || n > high) {
        input.requestFocus();
        input.setError("请输入 " + low + " 至 " + high);
        throw new IllegalArgumentException("请检查数值范围");
      }
      return n;
    }

    Spinner select(String label, String[] names, int selected) {
      caption(label);
      Spinner s = new Spinner(a);
      ArrayAdapter<String> ad =
          new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, names);
      s.setAdapter(ad);
      s.setSelection(Math.max(0, Math.min(selected, names.length - 1)));
      content.addView(s);
      return s;
    }

    CheckBox check(String label, boolean on) {
      CheckBox c = new CheckBox(a);
      c.setText(label);
      c.setChecked(on);
      content.addView(c);
      return c;
    }

    void show(Save fn) {
      AlertDialog dialog =
          new AlertDialog.Builder(a)
              .setTitle(title)
              .setView(scroll)
              .setNegativeButton("取消", null)
              .setPositiveButton("保存", null)
              .create();
      dialog.setOnShowListener(
          d ->
              dialog
                  .getButton(-1)
                  .setOnClickListener(
                      v -> {
                        try {
                          fn.run();
                          dialog.dismiss();
                        } catch (Exception e) {
                          Toast.makeText(a, e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                      }));
      dialog.show();
    }
  }
}
