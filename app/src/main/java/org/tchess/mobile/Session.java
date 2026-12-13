package org.tchess.mobile;

import android.content.Context;
import android.util.AtomicFile;
import com.sojourners.chess.manual.ChessManual;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One atomic recovery file carries the tree, cursor, and its document association together. */
final class Session {
  private final AtomicFile file;
  final File library;
  private static final ExecutorService writer = Executors.newSingleThreadExecutor();
  String id = UUID.randomUUID().toString(), uri = "", name = "";
  boolean dirty = false;
  long revision;

  Session(Context c) {
    file = new AtomicFile(new File(c.getFilesDir(), "last-game"));
    library = new File(c.getFilesDir(), "manuals");
    library.mkdirs();
  }

  void reset(String name, String uri) {
    id = UUID.randomUUID().toString();
    this.uri = uri;
    this.name = name;
    dirty = false;
    revision = 0;
  }

  // A missing or unreadable snapshot must not revive the previous game's engine settings.
  Game restoreOrNull() {
    try {
      return writer.submit(this::readSnapshot).get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (java.util.concurrent.ExecutionException e) {
      return null;
    }
  }

  private Game readSnapshot() {
    try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(file.openRead()))) {
      int version = in.readInt();
      if (version != 1 && version != 2) return null;
      String savedId = in.readUTF(), savedUri = in.readUTF(), savedName = in.readUTF();
      boolean savedDirty = in.readBoolean();
      int ply = in.readInt();
      Game g = new Game((ChessManual) in.readObject());
      revision = version == 2 ? in.readLong() : 0;
      g.seek(Math.max(0, ply));
      id = savedId;
      uri = savedUri;
      name = savedName;
      dirty = savedDirty;
      return g;
    } catch (Exception | StackOverflowError e) {
      return null;
    }
  }

  void queue(Game g, String auto, java.util.function.Consumer<String> error) {
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ObjectOutputStream o = new ObjectOutputStream(bytes)) {
        o.writeInt(2);
        o.writeUTF(id);
        o.writeUTF(uri);
        o.writeUTF(name);
        o.writeBoolean(dirty);
        o.writeInt(g.ply());
        o.writeObject(g.manual);
        o.writeLong(revision);
      }
      byte[] snapshot = bytes.toByteArray();
      String autoName = "自动保存-" + id + "." + auto;
      boolean doExport =
          !auto.isEmpty()
              && (g.manual.getHead().getList().size() > 0
                  || !Position.START.equals(g.manual.getFenCode()));
      writer.execute(
          () -> {
            FileOutputStream stream = null;
            try {
              stream = file.startWrite();
              stream.write(snapshot);
              file.finishWrite(stream);
              stream = null;
              if (doExport) {
                try (ObjectInputStream in =
                    new ObjectInputStream(new ByteArrayInputStream(snapshot))) {
                  in.readInt();
                  in.readUTF();
                  in.readUTF();
                  in.readUTF();
                  in.readBoolean();
                  in.readInt();
                  Records.save((ChessManual) in.readObject(), auto, new File(library, autoName));
                }
              }
            } catch (Exception e) {
              if (stream != null) file.failWrite(stream);
              error.accept(e.toString());
            }
          });
    } catch (Exception | StackOverflowError e) {
      error.accept("保存棋谱失败：" + e.getMessage());
    }
  }
}
