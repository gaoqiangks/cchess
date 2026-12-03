package com.sojourners.chess.manual;

import com.sojourners.chess.board.ChessBoard;
import com.sojourners.chess.model.ManualRecord;
import com.sojourners.chess.util.StringUtils;
import com.sojourners.chess.util.XiangqiUtils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class PgnChessManualImpl implements ChessManualService {

    @Override
    public ChessManual openChessManual(File file) {
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            Charset charset = StandardCharsets.UTF_8;
            if (bytes.length >= 2 && bytes[0] == (byte)0xff && bytes[1] == (byte)0xfe) charset = StandardCharsets.UTF_16LE;
            else if (bytes.length >= 2 && bytes[0] == (byte)0xfe && bytes[1] == (byte)0xff) charset = StandardCharsets.UTF_16BE;
            try {
                String text = charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
                return getChessManualFromText(text);
            } catch (java.nio.charset.CharacterCodingException badEncoding) {
                return getChessManualFromText(new String(bytes, Charset.forName("GB18030")));
            }
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    public ChessManual getChessManualFromText(String content) { return PgnBody.parse(content); }

    @Override
    public void saveChessManual(ChessManual cm, File file) {
        StringBuilder sb = new StringBuilder();
        sb.append("[Game \"Chinese Chess\"]").append(System.lineSeparator());
        sb.append("[Event \"" + cm.getName() + "\"]").append(System.lineSeparator());
        sb.append("[Site \"" + cm.getCity() + "\"]").append(System.lineSeparator());
        sb.append("[Date \"" + cm.getDate() + "\"]").append(System.lineSeparator());
        sb.append("[Red \"" + cm.getRed() + "\"]").append(System.lineSeparator());
        sb.append("[Black \"" + cm.getBlack() + "\"]").append(System.lineSeparator());
        sb.append("[Result \"*\"]").append(System.lineSeparator());
        sb.append("[FEN \"" + cm.getFenCode() + "\"]").append(System.lineSeparator());
        sb.append("[Format \"Chinese\"]").append(System.lineSeparator());
        sb.append(getTextFromChessManual(cm.getHead(), true));
        try {
            Files.write(file.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public String getTextFromChessManual(ManualRecord h, boolean remark) {
        StringBuilder sb = new StringBuilder();
        if (remark && StringUtils.isNotEmpty(h.getRemark())) {
            sb.append("{" + h.getRemark() + "}").append(System.lineSeparator());
        }
        sb.append(System.lineSeparator());
        while (!h.getList().isEmpty()) {
            h = h.getList().get(h.getNext());
            sb.append(generate(h, remark));
        }
        sb.append("*");
        return sb.toString();
    }

    private String generate(ManualRecord record, boolean remark) {
        StringBuilder sb = new StringBuilder();
        int p = record.getId();
        if (p % 2 == 1) {
            sb.append((p + 1) / 2).append(". ");
        } else {
            sb.append("    ");
        }
        String move = record.getCnMove();
        sb.append(move + " ");
        if (remark && StringUtils.isNotEmpty(record.getRemark())) {
            sb.append("{" + record.getRemark() + "}");
        }
        sb.append(System.lineSeparator());
        return sb.toString();
    }
}