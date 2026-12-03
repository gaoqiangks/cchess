package com.sojourners.chess.manual;

import com.sojourners.chess.model.ManualRecord;
import org.tchess.mobile.Position;
import java.util.*;
import java.util.regex.*;

/** Reads both ICCS and Chinese tokens, including variations from external PGNs. */
final class PgnBody {
    private static final Pattern TAG=Pattern.compile("^\\s*\\[([^ ]+)\\s+\"(.*)\"\\]\\s*$");
    private static final Pattern MOVE_TEXT=Pattern.compile("\\d+\\.{1,3}|\\.{2,}|\\(|\\)|\\{[^}]*\\}|;[^\\n\\r]*|[^\\s(){};]+");
    private static final class Cursor {
        final Cursor previous;
        final Position position;
        final ManualRecord node;
        Cursor(Cursor previous,Position position,ManualRecord node){this.previous=previous;this.position=position;this.node=node;}
    }
    static ChessManual parse(String text) {
        ChessManual m=new ChessManual();m.setName("");m.setDate("");m.setCity("");m.setRed("");m.setBlack("");
        m.setFenCode(Position.START);
        StringBuilder body=new StringBuilder();boolean pastTags=false;
        for(String line:text.replace("\ufeff","").split("\\r\\n|\\n|\\r")) {
            Matcher tag=TAG.matcher(line);
            if(!pastTags && tag.matches()){
                String value=tag.group(2);
                switch(tag.group(1).toLowerCase(Locale.ROOT)){
                    case "event":m.setName(value);break;case "date":m.setDate(value);break;case "site":m.setCity(value);break;
                    case "red":m.setRed(value);break;case "black":m.setBlack(value);break;
                    case "fen":m.setFenCode(Position.parse(value).fen());break;
                }
            }else if(!line.trim().isEmpty()){pastTags=true;body.append(line).append('\n');}
        }
        ManualRecord head=new ManualRecord(0,"开始局面",(Integer)null);m.setHead(head);
        Cursor cur=new Cursor(null,Position.parse(m.getFenCode()),head);
        ArrayDeque<Cursor> vars=new ArrayDeque<>();Matcher tokens=MOVE_TEXT.matcher(body);int count=0;
        while(tokens.find()){
            String t=tokens.group();char ch=t.charAt(0);
            if(ch==';'||t.startsWith("$")||t.matches("\\d+\\.+|\\.+"))continue;
            if(ch=='{'){cur.node.setRemark(t.substring(1,t.length()-1).trim());continue;}
            if(ch=='('){if(cur.previous==null)throw new IllegalArgumentException("变招缺少分岔点");vars.push(cur);cur=cur.previous;continue;}
            if(ch==')'){if(vars.isEmpty())throw new IllegalArgumentException("变招括号不匹配");cur=vars.pop();continue;}
            if(t.matches("1-0|0-1|1/2-1/2|\\*|红胜|黑胜|和棋"))continue;
            String move=resolve(cur.position,t);
            if(move==null)throw new IllegalArgumentException("无法解析第 "+(cur.node.getId()+1)+" 着："+t);
            ManualRecord child=new ManualRecord(cur.node.getId()+1,move,cur.position.notation(move));
            cur.node.getList().add(child);cur=new Cursor(cur,cur.position.after(move),child);
            if(++count>200000)throw new IllegalArgumentException("棋谱过大");
        }
        if(!vars.isEmpty())throw new IllegalArgumentException("变招括号不匹配");
        return m;
    }
    private static String resolve(Position p,String raw) {
        String t=raw.replaceAll("[!?+#]+$","").toLowerCase(Locale.ROOT).replace("-","");
        if(t.matches("[a-i][0-9][a-i][0-9]"))return p.legal(t)?t:null;
        String target=normalize(t);
        for(int i=0;i<90;i++){
            char piece=p.at(i);if(piece==' '||Character.isUpperCase(piece)!=p.red)continue;
            for(int j:p.targets(i)){
                String move=Position.move(i,j);
                if(normalize(p.notation(move)).equals(target))return move;
            }
        }
        return null;
    }
    private static String normalize(String text) {
        String a="車俥馬傌帥將砲進後壹貳參肆伍陸柒捌玖１２３４５６７８９123456789";
        String b="车车马马帅将炮进后一二三四五六七八九一二三四五六七八九一二三四五六七八九";
        StringBuilder out=new StringBuilder();for(char c:text.toCharArray()){int n=a.indexOf(c);out.append(n<0?c:b.charAt(n));}
        return out.toString();
    }
}
