package com.sojourners.chess.openbook;

import com.sojourners.chess.model.BookData;
import com.sojourners.chess.util.ZobristUtils;

import java.io.File;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.List;

public class PfOpenBook implements OpenBook {

    private final SQLiteDatabase connection;

    private String name;

    public PfOpenBook(String bookPath) {
        this.connection = SQLiteDatabase.openDatabase(bookPath, null, SQLiteDatabase.OPEN_READONLY);
        this.name = new File(bookPath).getName();
    }

    @Override
    public List<BookData> get(char[][] board, boolean redGo) {
        long zobrist = ZobristUtils.getZobristFromBoard(board, redGo, false);
        List<BookData> results = get(zobrist, false);

        zobrist = ZobristUtils.getZobristFromBoard(board, redGo, true);
        results.addAll(get(zobrist, true));

        return results;
    }

    private List<BookData> get(long zobrist, boolean leftRightSwap) {
        List<BookData> results = new ArrayList<>();

        String sql = "SELECT * FROM pfBook WHERE vkey = " + zobrist + " and vvalid = 1;";

        try (Cursor rs = connection.rawQuery(sql, null)) {

            while (rs.moveToNext()) {
                BookData bd = new BookData();
                bd.setScore(rs.getInt(rs.getColumnIndexOrThrow("vscore")));
                bd.setWinNum(rs.getInt(rs.getColumnIndexOrThrow("vwin")));
                bd.setDrawNum(rs.getInt(rs.getColumnIndexOrThrow("vdraw")));
                bd.setLoseNum(rs.getInt(rs.getColumnIndexOrThrow("vlost")));
                int winRate = (int) (10000 * (bd.getWinNum() + bd.getDrawNum() / 2.0d) / (bd.getWinNum() + bd.getDrawNum() + bd.getLoseNum()));
                bd.setWinRate(winRate / 100d);
                bd.setNote(rs.getString(rs.getColumnIndexOrThrow("vmemo")));
                int vmove = rs.getInt(rs.getColumnIndexOrThrow("vmove"));
                bd.setMove(ZobristUtils.getMoveFromVmove(vmove, leftRightSwap));

                bd.setSource(this.name);
                results.add(bd);
            }

        }

        return results;
    }

    @Override
    public List<BookData> get(String fenCode, boolean onlyFinalPhase) {
        return null;
    }

    @Override
    public void close() {
        try {
            this.connection.close();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
