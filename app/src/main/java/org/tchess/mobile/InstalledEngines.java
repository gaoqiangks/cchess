package org.tchess.mobile;

import android.content.*;
import android.content.pm.*;
import android.content.res.XmlResourceParser;
import android.os.Build;
import java.io.*;
import java.util.*;
import org.xmlpull.v1.XmlPullParser;

final class InstalledEngines {
  static final String ACTION = "intent.chess.provider.ENGINE",
      LICENSE = "intent.chess.provider.ACTIVATION";

  static final class Entry {
    final String name, path, pkg;

    Entry(String name, String path, String pkg) {
      this.name = name;
      this.path = path;
      this.pkg = pkg;
    }
  }

  static List<Entry> list(Context ctx) {
    ArrayList<Entry> out = new ArrayList<>();
    PackageManager pm = ctx.getPackageManager();
    for (ResolveInfo info :
        pm.queryIntentActivities(new Intent(ACTION), PackageManager.GET_META_DATA)) {
      ActivityInfo act = info.activityInfo;
      try {
        android.content.res.Resources res = pm.getResourcesForApplication(act.applicationInfo);
        int id = res.getIdentifier("enginelist", "xml", act.packageName);
        if (id == 0) continue;
        try (XmlResourceParser xml = res.getXml(id)) {
          while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.getEventType() != XmlPullParser.START_TAG
                || !"engine".equalsIgnoreCase(xml.getName())) continue;
            String name = xml.getAttributeValue(null, "name"),
                file = xml.getAttributeValue(null, "filename");
            if (file == null || !new File(file).getName().equals(file)) continue;
            String target = xml.getAttributeValue(null, "target");
            if (target != null
                && Collections.disjoint(
                    Arrays.asList(target.split("\\|")), Arrays.asList(Build.SUPPORTED_ABIS)))
              continue;
            File bin = new File(act.applicationInfo.nativeLibraryDir, file);
            if (bin.isFile() && bin.canExecute())
              out.add(new Entry(name == null ? file : name, bin.getPath(), act.packageName));
          }
        }
      } catch (Exception ignored) {
      }
    }
    return out;
  }
}
