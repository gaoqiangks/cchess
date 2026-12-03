package com.sojourners.chess.manual;

import java.io.*;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Keep the desktop serialization names while allowing only the record data model. */
public class TxqChessManualImpl implements ChessManualService {
    private static final Set<String> TYPES=new HashSet<>(Arrays.asList(
        ChessManual.class.getName(),"com.sojourners.chess.model.ManualRecord",
        "java.lang.Integer","java.lang.Number","java.util.ArrayList","java.lang.String"));
    public ChessManual openChessManual(File file) {
        try(ObjectInputStream s=new ObjectInputStream(new BufferedInputStream(new FileInputStream(file))) {
            @Override protected Class<?> resolveClass(ObjectStreamClass d) throws IOException,ClassNotFoundException {
                if(!TYPES.contains(d.getName())) throw new InvalidClassException("未知棋谱数据类型",d.getName());
                return super.resolveClass(d);
            }
            @Override protected Class<?> resolveProxyClass(String[] names) throws InvalidClassException {
                throw new InvalidClassException("不支持代理类型");
            }
        }) {
            return (ChessManual)s.readObject();
        } catch(IOException | ClassNotFoundException e) { throw new IllegalArgumentException("无法读取 TXQ", e); }
    }
    public void saveChessManual(ChessManual m, File file) {
        try(ObjectOutputStream s=new ObjectOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            s.writeObject(m);
        } catch(IOException e) { throw new UncheckedIOException(e); }
    }
}
