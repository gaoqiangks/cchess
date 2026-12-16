package org.cchess.mobile;

import android.content.*;
import android.content.pm.*;
import android.os.Build;
import android.security.keystore.*;
import com.android.apksig.ApkSigner;
import java.io.*;
import java.math.BigInteger;
import java.nio.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.zip.*;
import javax.security.auth.x500.X500Principal;
import org.json.*;

/**
 * Imports user-selected Android PIEs through the ordinary Android package installer. Only
 * installed, read-only native libraries are launched. No executable is run from app data.
 */
final class EnginePacks {
  static final String PACKAGE = BuildConfig.APPLICATION_ID + ".engines";
  private static final String KEY = "tchess_local_engine_pack_v1";

  private static ApplicationInfo installed(Context c) {
    try {
      return c.getPackageManager().getApplicationInfo(PACKAGE, 0);
    } catch (PackageManager.NameNotFoundException e) {
      return null;
    }
  }

  private static JSONArray index(ZipFile zip) throws Exception {
    ZipEntry e = zip.getEntry("assets/engines.json");
    if (e == null) throw new IOException("已安装的引擎库格式不兼容");
    try (InputStream in = zip.getInputStream(e);
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Records.copy(in, out, 1024 * 1024);
      return new JSONArray(out.toString("UTF-8"));
    }
  }

  static void register(Context c, Preferences prefs, String activate) throws Exception {
    ApplicationInfo app = installed(c);
    if (app == null) throw new IOException("未找到已安装的本地引擎库");
    try (ZipFile zip = new ZipFile(app.sourceDir)) {
      JSONArray entries = index(zip);
      List<String> ids = prefs.list("engineIds");
      boolean found = false;
      for (int i = 0; i < entries.length(); i++) {
        JSONObject row = entries.getJSONObject(i);
        String id = row.getString("id");
        if (!id.matches("local-[a-f0-9]{16}")) throw new IOException("引擎索引损坏");
        File path = new File(app.nativeLibraryDir, row.getString("file"));
        if (!path.isFile() || !path.canExecute()) continue;
        if (activate != null && activate.equals(id)) {
          if (!ids.contains(id)) ids.add(id);
          prefs.set("name:" + id, row.getString("name"));
          prefs.set("protocol:" + id, row.getString("protocol"));
          found = true;
        }
        if (ids.contains(id)) prefs.set("path:" + id, path.getPath());
      }
      prefs.saveList("engineIds", ids);
      if (activate != null) {
        if (!found) throw new IOException("系统未安装当前架构的引擎文件");
        prefs.set("engineId", activate);
      }
    }
  }

  static final class PackageFile {
    final File apk;
    final String id;

    PackageFile(File apk, String id) {
      this.apk = apk;
      this.id = id;
    }
  }

  static PackageFile build(Context ctx, InputStream data, String label, String protocol)
      throws Exception {
    File temp = File.createTempFile("candidate-", ".bin", ctx.getCacheDir()),
        unsigned = File.createTempFile("pack-", ".apk", ctx.getCacheDir());
    File share = new File(ctx.getCacheDir(), "enginepacks");
    share.mkdirs();
    File apk = new File(share, UUID.randomUUID() + ".apk");
    try {
      MessageDigest hash = MessageDigest.getInstance("SHA-256");
      try (InputStream in = new DigestInputStream(data, hash);
          OutputStream out = new BufferedOutputStream(new FileOutputStream(temp))) {
        Records.copy(in, out, 256L << 20);
      }
      ByteBuffer header = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
      try (DataInputStream in = new DataInputStream(new FileInputStream(temp))) {
        in.readFully(header.array());
      }
      if (header.getInt(0) != 0x464c457f
          || header.get(4) != 2
          || header.get(5) != 1
          || (header.getShort(16) != 3 && header.getShort(16) != 2)
          || header.getLong(24) == 0) throw new IOException("请选择具有程序入口的 64 位安卓 ELF 引擎");
      short machine = header.getShort(18);
      String abi = machine == 183 ? "arm64-v8a" : machine == 62 ? "x86_64" : "未知架构";
      if (!Arrays.asList(Build.SUPPORTED_64_BIT_ABIS).contains(abi))
        throw new IOException("设备不支持 " + abi + " 引擎");
      StringBuilder digest = new StringBuilder();
      for (byte b : hash.digest()) digest.append(String.format(Locale.ROOT, "%02x", b & 255));
      String id = "local-" + digest.substring(0, 16),
          file = "libengine_" + digest.substring(0, 16) + ".so";
      ApplicationInfo old = installed(ctx);
      JSONArray updated = new JSONArray();
      try (ZipOutputStream out =
          new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(unsigned)))) {
        try (InputStream in = ctx.getAssets().open("engine/pack-manifest.bin")) {
          entry(out, "AndroidManifest.xml", in);
        }
        if (old != null)
          try (ZipFile previous = new ZipFile(old.sourceDir)) {
            JSONArray before = index(previous);
            for (int i = 0; i < before.length(); i++) {
              JSONObject r = before.getJSONObject(i);
              if (r.getString("id").equals(id)) continue;
              String library = r.getString("file"), arch = r.getString("abi");
              if (!library.matches("libengine_[a-f0-9]{16}\\.so")
                  || !(arch.equals("arm64-v8a") || arch.equals("x86_64")))
                throw new IOException("引擎库索引异常");
              String path = "lib/" + arch + "/" + library;
              try (InputStream in = previous.getInputStream(previous.getEntry(path))) {
                entry(out, path, in);
              }
              updated.put(r);
            }
          }
        updated.put(
            new JSONObject()
                .put("id", id)
                .put("name", label)
                .put("protocol", protocol)
                .put("file", file)
                .put("abi", abi));
        try (InputStream in = new FileInputStream(temp)) {
          entry(out, "lib/" + abi + "/" + file, in);
        }
        entry(
            out,
            "assets/engines.json",
            new ByteArrayInputStream(updated.toString().getBytes("UTF-8")));
      }
      KeyStore store = KeyStore.getInstance("AndroidKeyStore");
      store.load(null);
      if (!store.containsAlias(KEY)) {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        gen.initialize(
            new KeyGenParameterSpec.Builder(
                    KEY, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(new X500Principal("CN=cchess Local Engine Library"))
                .setCertificateSerialNumber(BigInteger.ONE)
                .setCertificateNotAfter(new Date(4102444800000L))
                .build());
        gen.generateKeyPair();
      }
      PrivateKey key = (PrivateKey) store.getKey(KEY, null);
      X509Certificate cert = (X509Certificate) store.getCertificate(KEY);
      ApkSigner.SignerConfig signer =
          new ApkSigner.SignerConfig.Builder("device", key, Collections.singletonList(cert))
              .build();
      new ApkSigner.Builder(Collections.singletonList(signer))
          .setInputApk(unsigned)
          .setOutputApk(apk)
          .setMinSdkVersion(26)
          .setV1SigningEnabled(false)
          .setV2SigningEnabled(true)
          .setV3SigningEnabled(false)
          .setV4SigningEnabled(false)
          .build()
          .sign();
      return new PackageFile(apk, id);
    } catch (Exception e) {
      apk.delete();
      throw e;
    } finally {
      temp.delete();
      unsigned.delete();
    }
  }

  private static void entry(ZipOutputStream out, String name, InputStream input)
      throws IOException {
    out.putNextEntry(new ZipEntry(name));
    Records.copy(input, out, 256L << 20);
    out.closeEntry();
  }
}
