package com.termux.app;
import android.content.Context;
import android.content.pm.*;
import android.os.Build;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
public final class FluxUpdater {
    private static final String MANIFEST = "https://fluxshell.github.io/fluxshell-repository/app-update.json";
    private static final String CERT = "ac3a688b867bce138ab9c43140e28a850919b8d44eca7bf1106920581e8b555f";
    private static final long MAX_APK = 128L * 1024 * 1024;
    private static void require(boolean ok, String message) throws IOException { if (!ok) throw new IOException(message); }
    public static final class Update {
        public final long code, size;
        public final String version, sha256, notes, url;
        Update(JSONObject j) throws Exception {
            require(j.getInt("schema") == 1, "Unsupported schema");
            require("com.fluxshell".equals(j.getString("packageName")), "Wrong package");
            require("alpha".equals(j.getString("channel")), "Wrong channel");
            code = j.getLong("versionCode"); size = j.getLong("size"); version = j.getString("versionName"); sha256 = j.getString("sha256"); notes = j.getString("notes");
            require(code > 0 && code <= Integer.MAX_VALUE && size > 0 && size <= MAX_APK, "Invalid update size or version");
            require(version.matches("[0-9]+\\.[0-9]+\\.[0-9]+-alpha\\.[0-9]+(\\.[0-9]+)*") && version.length() <= 64, "Invalid version name");
            require(sha256.matches("[a-f0-9]{64}") && notes.length() <= 8192, "Invalid metadata");
            url = "https://github.com/FluxShell/fluxshell-releases/releases/download/v" + version + "/FluxShell-" + version + "-arm64.apk";
        }
    }
    public static Update check(Context ctx) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection) new URL(MANIFEST).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(10000); c.setInstanceFollowRedirects(false); c.setUseCaches(false);
        try {
            require(c.getResponseCode() == 200, "Update server unavailable");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) != -1) { require(out.size() + n <= 32768, "Manifest too large"); out.write(buf, 0, n); }
            }
            return parseManifest(new JSONObject(out.toString("UTF-8")), versionCode(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0)));
        } finally { c.disconnect(); }
    }
    static Update parseManifest(JSONObject j,long installedCode)throws Exception {
        if(!j.has("schema")&&!j.has("packageName")){
            require(j.getLong("versionCode")<=installedCode,"Legacy manifest cannot authorize an update");
            j=new JSONObject(j.toString());
            j.put("schema",1);
            j.put("packageName","com.fluxshell");
        }
        Update u=new Update(j);
        return u.code>installedCode?u:null;
    }
    private static long versionCode(PackageInfo p) { return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode; }
    private static String hex(byte[] data) { StringBuilder b = new StringBuilder(); for (byte v : data) b.append(String.format(Locale.ROOT, "%02x", v & 255)); return b.toString(); }
    private static String signer(PackageInfo p) throws Exception {
        require(p != null, "Package inspection failed");
        Signature[] sig = Build.VERSION.SDK_INT >= 28 ? (p.signingInfo == null ? null : p.signingInfo.getApkContentsSigners()) : p.signatures;
        require(sig != null && sig.length == 1, "Invalid APK signers");
        return hex(MessageDigest.getInstance("SHA-256").digest(sig[0].toByteArray()));
    }
    public static void verifyApk(Context ctx, File apk, Update u) throws Exception {
        require(apk.isFile() && apk.length() == u.size, "APK size mismatch");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(apk)) { byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) != -1) md.update(buf, 0, n); }
        require(u.sha256.equals(hex(md.digest())), "APK checksum mismatch");
        PackageManager pm = ctx.getPackageManager(); int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = pm.getPackageInfo(ctx.getPackageName(), flags), candidate = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        require(candidate != null && "com.fluxshell".equals(candidate.packageName) && candidate.packageName.equals(installed.packageName), "Wrong APK package");
        require(versionCode(candidate) == u.code && u.code > versionCode(installed) && u.version.equals(candidate.versionName), "APK version mismatch");
        require(CERT.equals(signer(installed)) && CERT.equals(signer(candidate)), "APK signing certificate mismatch");
    }
}
