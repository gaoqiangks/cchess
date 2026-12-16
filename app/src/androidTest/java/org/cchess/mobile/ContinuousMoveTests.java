package org.cchess.mobile;

import java.util.Arrays;
import java.util.Collections;
import junit.framework.TestCase;

/** Complete utterances for hands-free play, independent of audio capture and the model. */
public final class ContinuousMoveTests extends TestCase {
  private static String heard(Position position, String... alternatives) {
    return SpokenMove.matchContinuous(position, Arrays.asList(alternatives));
  }

  public void testBlackAfterComputerOpening() {
    Position black = Position.parse(Position.START).after("h2e2");
    for (String raw : new String[] {
      "黑马2进3", "黑棋马2进3", "马2进3", "黑 棋 马 二 进 三", "黑方，走馬２進３。",
      "黑棋走马二进三", "黑旗码二近三", "黑七马二进三", "黑方棋马两进三"
    }) assertEquals(raw, "b9c7", heard(black, raw));
    assertEquals("b9c7", heard(black, "黑马二进三", "黑棋马2进3", "马２进３"));
    assertNull(heard(black.after("b9c7"), "黑棋马二进三"));
    assertEquals("g6g5", heard(black, "黑棋卒七进一"));
    assertEquals("h2e2", heard(Position.parse(Position.START), "紅棋：砲二平五"));
  }

  public void testUnrelatedSpeechAndConflictingAlternativesAreIgnored() {
    Position black = Position.parse(Position.START).after("h2e2");
    String fen = black.fen();
    for (String text : new String[] {
      null, "", " ", "[unk]", "外面在下雨", "黑方行棋", "暂停", "不要走马二进三",
      "黑棋别走马二进三", "再想想马二进三", "黑棋马二进三吗", "马二进三？", "马二进三不行",
      "黑棋马二进三，炮八平五", "马二进三马二进三", "红棋马二进三", "红方黑棋马二进三",
      "马二进", "黑棋马二进二", "黑棋兵七进一", "马二进三将军"
    }) assertNull(text, heard(black, text));
    assertNull(heard(black, "马二进三", "马八进七"));
    assertNull(heard(black, "马二进三", "红棋马二进三"));
    assertNull(heard(black, "马二进三", "马二进二"));
    assertNull(heard(black, "马二进三", "不要马二进三"));
    assertEquals(fen, black.fen());
  }

  public void testLegalNotationIncludesDisambiguationAndSelfCheck() {
    Position horses = Position.parse("3k5/9/9/9/9/1N7/9/9/9/1N2K4 w");
    assertEquals("b4c6", heard(horses, "红棋前马进七"));
    assertEquals("b0c2", heard(horses, "红后马进7"));
    assertNull(heard(horses, "红棋马八进七"));
    Position pin = Position.parse("4k4/9/9/9/4R4/9/9/9/9/4K4 w");
    assertNull(heard(pin, "红棋车五平六"));
  }

  public void testSingleTapStillUsesItsOriginalGrammar() {
    Position red = Position.parse(Position.START);
    assertEquals("h2e2", SpokenMove.match(red, Collections.singletonList("红方炮二平五")));
    assertNull(SpokenMove.match(red, Collections.singletonList("红棋炮二平五")));
  }
}
