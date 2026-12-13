package org.tchess.mobile;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Match whole Mandarin utterances against the notation of legal moves on this board. */
final class SpokenMove {
  private SpokenMove() {}

  // Only merge common speech-recognition substitutions. Keep 将/帅 and 卒/兵 distinct.
  private static final String[] SOUNDS = {
    "居车車俥驹駒局菊", "马馬傌码碼玛瑪嘛", "炮砲泡跑", "相象像向项項", "仕士事是市式",
    "帅帥率", "将將姜江降", "兵冰", "卒足族", "前钱錢", "后後候", "中钟鐘",
    "进進近尽盡晋晉劲勁金今", "退褪腿", "平评評屏瓶凭憑萍坪",
    "一1１壹幺衣", "二2２贰貳两兩儿兒", "三3３叁參", "四4４肆", "五5５伍武午舞",
    "六6６陆陸", "七7７柒期齐齊", "八8８捌吧巴", "九9９玖久酒"
  };

  // Only interpret a qí sound as 棋 immediately after an explicit side. 七 in 马七进六 is a file.
  private static final String QI = "[棋碁旗其奇齐齊七]";
  private static final Pattern SIDE_SUFFIX = Pattern.compile("^(?:方" + QI + "?|" + QI + "方?)");

  private static String key(String text) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      for (String group : SOUNDS) {
        if (group.indexOf(c) >= 0) {
          c = group.charAt(0);
          break;
        }
      }
      out.append(c);
    }
    return out.toString();
  }

  static String match(Position position, List<String> alternatives) {
    return match(position, alternatives, false);
  }

  static String matchContinuous(Position position, List<String> alternatives) {
    return match(position, alternatives, true);
  }

  private static String match(Position position, List<String> alternatives, boolean continuous) {
    if (position == null || alternatives == null) return null;
    Set<String> commands = new HashSet<>();
    for (String raw : alternatives) {
      if (raw == null) continue;
      String text = raw.replaceAll("[\\s\\p{Z}，,、：:]", "").replaceFirst("[。.!！]+$", "");
      if (text.isEmpty()) continue;
      if ("红紅黑".indexOf(text.charAt(0)) >= 0) {
        if ((text.charAt(0) != '黑') != position.red) return null;
        if (continuous) text = SIDE_SUFFIX.matcher(text.substring(1)).replaceFirst("");
        else text = text.substring(text.startsWith("方", 1) ? 2 : 1);
      }
      if (text.startsWith("走")) text = text.substring(1);
      // Never extract a move from a sentence, negation, question or sequence of moves.
      if (text.length() > 4 || (continuous && text.length() != 4)) return null;
      if (text.length() == 4) commands.add(key(text));
    }
    // Do not let legality turn conflicting hands-free transcripts into a guessed move.
    if (commands.isEmpty() || (continuous && commands.size() != 1)) return null;

    String found = null;
    for (int from = 0; from < 90; from++) {
      char piece = position.at(from);
      if (piece == ' ' || Character.isUpperCase(piece) != position.red) continue;
      for (int to : position.targets(from)) {
        String move = Position.move(from, to);
        if (!commands.contains(key(position.notation(move)))) continue;
        if (found != null) return null;
        found = move;
      }
    }
    return found;
  }

  static String sentence(String phrase) {
    // Keep the original notation on the board, and disambiguate polyphones only in the spoken text.
    String text = SpokenMove.say(phrase).replace('相', '象').replace('仕', '士');
    if (text.endsWith("请重说")) return text.replace("请重说", "，请重说。");
    if (text.startsWith("行棋", 2)) {
      return text.substring(0, 4) + (text.length() == 4 ? "" : "，" + text.substring(4)) + "。";
    }
    if (text.length() >= 6 && (text.startsWith("红方") || text.startsWith("黑方"))) {
      String move = text.substring(2, 6).replace('将', '匠');
      String tail = text.substring(6);
      return text.substring(0, 2) + "，" + move + (tail.isEmpty() ? "" : "，" + tail) + "。";
    }
    return text + "。";
  }

  static String say(String notation) {
    if (notation == null) return "";
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < notation.length(); i++) {
      char c = notation.charAt(i);
      int number = Character.digit(c, 10);
      if (number >= 0) out.append("零一二三四五六七八九".charAt(number));
      else if ("车車俥".indexOf(c) >= 0) out.append('居');
      else {
        int variant = "馬傌帥將砲進後".indexOf(c);
        out.append(variant < 0 ? c : "马马帅将炮进后".charAt(variant));
      }
    }
    return out.toString();
  }
}
