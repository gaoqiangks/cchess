package com.sojourners.chess.openbook;
import com.sojourners.chess.model.BookData;
import java.util.List;
public interface OpenBook extends AutoCloseable {
    List<BookData> get(char[][] board, boolean redGo);
    List<BookData> get(String fenCode, boolean onlyFinalPhase);
    void close();
}
