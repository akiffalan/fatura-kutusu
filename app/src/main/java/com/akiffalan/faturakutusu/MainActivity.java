package com.akiffalan.faturakutusu;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;

import org.json.JSONArray;
import org.json.JSONObject;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Arayüz assets/index.html içinde. Bu sınıf hesap girişlerini yapar ve sayfanın
 * tarama ve gönderme isteklerini yerine getirir. Belirteçler ve şifreler
 * JavaScript tarafına hiç verilmez.
 */
public class MainActivity extends Activity {
    static final int RC_GOOGLE = 9;
    static final int RC_SAVE = 10;

    WebView web;
    SharedPreferences prefs;
    final ExecutorService pool = Executors.newFixedThreadPool(3);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = Ms.p(this);
        String crash = prefs.getString("crash", "");
        if (!crash.isEmpty()) {
            // Önceki açılış hatayla kapandı: hatayı göster, normal açılışı bir sonraki sefere bırak.
            prefs.edit().remove("crash").apply();
            android.widget.TextView tv = new android.widget.TextView(this);
            tv.setText("Uygulama son açılışta hata verdi. Bu ekranın görüntüsünü gönderin, sonra uygulamayı kapatıp yeniden açın.\n\n" + crash);
            tv.setTextSize(11);
            tv.setTextIsSelectable(true);
            tv.setPadding(32, 96, 32, 32);
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            sv.addView(tv);
            setContentView(sv);
            return;
        }
        try { DailyJob.schedule(this); } catch (Exception e) { prefs.edit().putString("crash", "Günlük kontrol kurulamadı: " + e).apply(); }
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("file:///android_asset/")) return false;
                if (u.startsWith("https://")) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) { }
                }
                return true;
            }
        });
        web.loadUrl("file:///android_asset/index.html");
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
    }

    /* ---------- Microsoft girişi (OAuth 2.0 + PKCE, tarayıcıda) ---------- */

    void handleIntent(Intent intent) {
        if (web == null) return;
        final Uri d = intent == null ? null : intent.getData();
        if (d == null || !"faturakutusu".equals(d.getScheme())) return;
        intent.setData(null);
        final String code = d.getQueryParameter("code");
        final String state = d.getQueryParameter("state");
        final String err = d.getQueryParameter("error_description");
        final String expected = prefs.getString("pk_state", "");
        final String verifier = prefs.getString("pk_verifier", "");
        prefs.edit().remove("pk_state").remove("pk_verifier").apply();
        if (code == null) { accountsChanged(err != null ? err : "Microsoft girişi tamamlanmadı."); return; }
        if (expected.isEmpty() || !expected.equals(state)) { accountsChanged("Giriş doğrulanamadı, tekrar dene."); return; }
        pool.execute(() -> {
            try {
                String form = "client_id=" + Ms.enc(Ms.clientId(this))
                        + "&grant_type=authorization_code&code=" + Ms.enc(code)
                        + "&redirect_uri=" + Ms.enc(Ms.REDIRECT)
                        + "&code_verifier=" + Ms.enc(verifier)
                        + "&scope=" + Ms.enc(Ms.SCOPE);
                String[] r = Ms.http("POST", Ms.AUTH + "token", null, "application/x-www-form-urlencoded", form);
                JSONObject t = new JSONObject(r[1]);
                if (!t.has("access_token")) throw new Exception(t.optString("error_description", "Belirteç alınamadı."));
                String[] me = Ms.http("GET", Ms.GRAPH + "v1.0/me", t.getString("access_token"), null, null);
                JSONObject m = new JSONObject(me[1]);
                String email = m.optString("mail", "");
                if (email.isEmpty() || "null".equals(email)) email = m.optString("userPrincipalName", "hesap");
                JSONObject a = new JSONObject();
                a.put("id", UUID.randomUUID().toString());
                a.put("provider", "ms");
                a.put("email", email);
                a.put("access", t.getString("access_token"));
                a.put("refresh", t.optString("refresh_token", ""));
                a.put("exp", System.currentTimeMillis() + t.optLong("expires_in", 3000) * 1000);
                Ms.putAccount(this, a);
                accountsChanged("");
            } catch (Exception e) {
                accountsChanged("Hesap eklenemedi: " + Ms.friendly(e));
            }
        });
    }

    /* ---------- Google girişi (Google Play hizmetleri) ---------- */

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (web == null) return;
        if (requestCode == RC_SAVE) {
            final Uri target = data == null ? null : data.getData();
            if (resultCode != RESULT_OK || target == null) return;
            pool.execute(() -> {
                try {
                    File zip;
                    synchronized (Ms.lock) { zip = lastZip; }
                    try (OutputStream o = getContentResolver().openOutputStream(target)) { o.write(readAll(zip)); }
                    saved("ZIP dosyası kaydedildi.");
                } catch (Exception e) {
                    saved("Dosya kaydedilemedi.");
                }
            });
            return;
        }
        if (requestCode != RC_GOOGLE) return;
        try {
            AuthorizationResult r = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
            finishGoogle(r.getAccessToken());
        } catch (Exception e) {
            accountsChanged("Google girişi tamamlanmadı.");
        }
    }

    void finishGoogle(final String token) {
        if (token == null) { accountsChanged("Google izin vermedi."); return; }
        pool.execute(() -> {
            try {
                JSONObject a = new JSONObject();
                a.put("id", UUID.randomUUID().toString());
                a.put("provider", "google");
                a.put("email", Gm.emailOf(token));
                Ms.putAccount(this, a);
                accountsChanged("");
            } catch (Exception e) {
                accountsChanged("Gmail hesabı eklenemedi: " + Ms.friendly(e));
            }
        });
    }

    void accountsChanged(final String msg) {
        runOnUiThread(() -> web.evaluateJavascript(
                "window.onAccountsChanged&&window.onAccountsChanged(" + JSONObject.quote(msg == null ? "" : msg) + ")", null));
    }

    void reply(final String reqId, final int status, final String text) {
        runOnUiThread(() -> web.evaluateJavascript(
                "window.onNative(" + JSONObject.quote(reqId) + "," + status + "," + JSONObject.quote(text == null ? "" : text) + ")", null));
    }

    void fail(String reqId, Exception e) {
        try { reply(reqId, 500, new JSONObject().put("message", Ms.friendly(e)).toString()); }
        catch (Exception ignored) { reply(reqId, 500, ""); }
    }

    class Bridge {
        /** Önceki çalışmada uygulama kapandıysa hata kaydını verir ve siler. */
        @JavascriptInterface
        public String lastCrash() {
            String c = prefs.getString("crash", "");
            if (!c.isEmpty()) prefs.edit().remove("crash").apply();
            return c;
        }

        @JavascriptInterface
        public boolean hasMsClient() {
            return !Ms.clientId(MainActivity.this).isEmpty();
        }

        @JavascriptInterface
        public boolean msClientBuiltIn() {
            return !Ms.DEFAULT_CLIENT_ID.isEmpty();
        }

        @JavascriptInterface
        public String getClientId() {
            return prefs.getString("client_id", "");
        }

        @JavascriptInterface
        public void setClientId(String id) {
            prefs.edit().putString("client_id", id == null ? "" : id.trim()).apply();
        }

        @JavascriptInterface
        public String accounts() {
            try {
                JSONArray all = Ms.loadAccounts(MainActivity.this), out = new JSONArray();
                for (int i = 0; i < all.length(); i++) {
                    JSONObject a = all.getJSONObject(i), o = new JSONObject();
                    o.put("id", a.optString("id"));
                    o.put("email", a.optString("email"));
                    o.put("provider", a.optString("provider", "ms"));
                    out.put(o);
                }
                return out.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public void removeAccount(String id) {
            try {
                synchronized (Ms.lock) {
                    JSONArray all = Ms.loadAccounts(MainActivity.this), now = new JSONArray();
                    for (int i = 0; i < all.length(); i++) {
                        if (!id.equals(all.getJSONObject(i).optString("id"))) now.put(all.getJSONObject(i));
                    }
                    Ms.saveAccounts(MainActivity.this, now);
                }
            } catch (Exception ignored) { }
            accountsChanged("");
        }

        /** Tarayıcıda Microsoft giriş sayfasını açar. Dönüş: "ok", "noclient" ya da "error". */
        @JavascriptInterface
        public String addMs(String hint) {
            String cid = Ms.clientId(MainActivity.this);
            if (cid.isEmpty()) return "noclient";
            try {
                byte[] rnd = new byte[32];
                new SecureRandom().nextBytes(rnd);
                int flags = Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP;
                String verifier = Base64.encodeToString(rnd, flags);
                String challenge = Base64.encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)), flags);
                String state = UUID.randomUUID().toString();
                prefs.edit().putString("pk_verifier", verifier).putString("pk_state", state).apply();
                String url = Ms.AUTH + "authorize?client_id=" + Ms.enc(cid)
                        + "&response_type=code&redirect_uri=" + Ms.enc(Ms.REDIRECT)
                        + "&response_mode=query&scope=" + Ms.enc(Ms.SCOPE)
                        + "&state=" + Ms.enc(state)
                        + "&code_challenge=" + Ms.enc(challenge)
                        + "&code_challenge_method=S256"
                        + (hint == null || hint.trim().isEmpty() ? "&prompt=select_account" : "&login_hint=" + Ms.enc(hint.trim()));
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                return "ok";
            } catch (Exception e) {
                return "error";
            }
        }

        /** Google'ın izin ekranını açar. Sonuç onAccountsChanged ile bildirilir. */
        @JavascriptInterface
        public void addGoogle(final String hint) {
            runOnUiThread(() -> Identity.getAuthorizationClient(MainActivity.this)
                    .authorize(Gm.request(hint))
                    .addOnSuccessListener(r -> {
                        try {
                            if (r.hasResolution() && r.getPendingIntent() != null) {
                                startIntentSenderForResult(r.getPendingIntent().getIntentSender(), RC_GOOGLE, null, 0, 0, 0);
                            } else {
                                finishGoogle(r.getAccessToken());
                            }
                        } catch (Exception e) {
                            accountsChanged("Google giriş ekranı açılamadı.");
                        }
                    })
                    .addOnFailureListener(e -> accountsChanged("Google girişi başlatılamadı: " + e.getMessage())));
        }

        /** Uygulama şifresiyle hesap ekler; önce sunucuya bağlanmayı dener. */
        @JavascriptInterface
        public void addImap(final String json) {
            pool.execute(() -> {
                try {
                    JSONObject in = new JSONObject(json);
                    JSONObject a = new JSONObject();
                    a.put("id", UUID.randomUUID().toString());
                    a.put("provider", "imap");
                    a.put("email", in.getString("email").trim());
                    a.put("imapHost", in.getString("imapHost").trim());
                    a.put("imapPort", in.optInt("imapPort", 993));
                    a.put("secret", Ms.seal(in.getString("password").replace(" ", "")));
                    Im.verify(a);
                    Ms.putAccount(MainActivity.this, a);
                    accountsChanged("");
                } catch (javax.mail.AuthenticationFailedException e) {
                    accountsChanged("Giriş reddedildi. Normal şifre yerine uygulama şifresi girdiğinden emin ol.");
                } catch (Exception e) {
                    accountsChanged("Hesaba bağlanılamadı: " + Ms.friendly(e));
                }
            });
        }

        /** Arka plandaki günlük kontrolün kullanacağı ayarlar (türler, kurallar, gönderen kısıtı). */
        @JavascriptInterface
        public void setConfig(String json) {
            prefs.edit().putString("cfg", json == null ? "{}" : json).apply();
        }

        /** Günlük kontrolün bulduğu mailler: {at, items}. Yoksa boş metin. */
        @JavascriptInterface
        public String bgCache(String key) {
            return prefs.getString("bg_" + key, "");
        }

        @JavascriptInterface
        public void askNotify() {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7));
            }
        }

        /** Bütün hesapları tarar. Yanıt: {items, errors, any}. */
        @JavascriptInterface
        public void scan(final String reqId, final int y, final int m) {
            pool.execute(() -> {
                try {
                    JSONObject cfg = new JSONObject(prefs.getString("cfg", "{}"));
                    JSONObject res = Ms.scan(MainActivity.this, cfg, y, m);
                    JSONArray items = res.getJSONArray("items");
                    Set<String> seen = new HashSet<>(prefs.getStringSet("seen", new HashSet<String>()));
                    for (int i = 0; i < items.length(); i++) seen.add(items.getJSONObject(i).optString("id"));
                    prefs.edit().putStringSet("seen", seen).apply();
                    reply(reqId, 200, res.toString());
                } catch (Exception e) {
                    fail(reqId, e);
                }
            });
        }

        /**
         * Ayın faturalarını telefona indirir ve bir ZIP hazırlar.
         * Girdi: {zipName, summaryCsv, items:[{id, acc, prefix}]}.
         * Yanıt: {files:[ad], zip, failed:[{id, message}]}.
         */
        @JavascriptInterface
        public void bundle(final String reqId, final String json) {
            pool.execute(() -> {
                try {
                    JSONObject in = new JSONObject(json);
                    File dir = new File(getCacheDir(), "bundle");
                    if (dir.isDirectory()) for (File old : dir.listFiles()) old.delete();
                    dir.mkdirs();
                    JSONArray items = in.getJSONArray("items"), names = new JSONArray(), failed = new JSONArray();
                    List<File> files = new ArrayList<>();
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.getJSONObject(i);
                        try {
                            JSONObject acc = Ms.account(MainActivity.this, it.optString("acc"));
                            if (acc == null) throw new Exception("Bu mailin hesabı artık ekli değil.");
                            for (Ms.F f : Ms.files(MainActivity.this, acc, it)) {
                                files.add(write(dir, Ms.safe(it.optString("prefix")) + " - " + Ms.safe(f.name), f.data));
                            }
                        } catch (Exception e) {
                            failed.put(new JSONObject().put("id", it.optString("id")).put("message", Ms.friendly(e)));
                        }
                    }
                    if (!files.isEmpty() && in.has("summaryCsv")) {
                        files.add(write(dir, "Ozet.csv", ("\uFEFF" + in.getString("summaryCsv")).getBytes(StandardCharsets.UTF_8)));
                    }
                    File zip = new File(dir, Ms.safe(in.optString("zipName", "Faturalar")) + ".zip");
                    try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip))) {
                        for (File f : files) {
                            z.putNextEntry(new ZipEntry(f.getName()));
                            z.write(readAll(f));
                            z.closeEntry();
                        }
                    }
                    for (File f : files) names.put(f.getName());
                    synchronized (Ms.lock) { lastFiles = files; lastZip = files.isEmpty() ? null : zip; }
                    reply(reqId, 200, new JSONObject().put("files", names).put("zip", zip.getName()).put("failed", failed).toString());
                } catch (Exception e) {
                    fail(reqId, e);
                }
            });
        }

        /** Derlenen dosyaları Android'in paylaş menüsüyle paylaşır. */
        @JavascriptInterface
        public void share(final boolean asZip) {
            runOnUiThread(() -> {
                try {
                    ArrayList<Uri> uris = new ArrayList<>();
                    synchronized (Ms.lock) {
                        if (asZip && lastZip != null) uris.add(uri(lastZip));
                        else for (File f : lastFiles) uris.add(uri(f));
                    }
                    if (uris.isEmpty()) return;
                    Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
                    i.setType(asZip ? "application/zip" : "*/*");
                    if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                    else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                    ClipData clip = ClipData.newRawUri("Faturalar", uris.get(0));
                    for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
                    i.setClipData(clip);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Faturaları paylaş"));
                } catch (Exception e) {
                    saved("Paylaşım açılamadı.");
                }
            });
        }

        /** ZIP dosyasını kullanıcının seçtiği yere kaydeder. */
        @JavascriptInterface
        public void saveZip() {
            runOnUiThread(() -> {
                try {
                    File zip;
                    synchronized (Ms.lock) { zip = lastZip; }
                    if (zip == null) return;
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/zip");
                    i.putExtra(Intent.EXTRA_TITLE, zip.getName());
                    startActivityForResult(i, RC_SAVE);
                } catch (Exception e) {
                    saved("Kaydetme ekranı açılamadı.");
                }
            });
        }
    }

    List<File> lastFiles = new ArrayList<>();
    File lastZip;

    Uri uri(File f) {
        return FileProvider.getUriForFile(this, "com.akiffalan.faturakutusu.files", f);
    }

    static byte[] readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            return b;
        }
    }

    /** Aynı adda dosya varsa sonuna sayı ekler. */
    static File write(File dir, String name, byte[] data) throws Exception {
        File f = new File(dir, name);
        int dot = name.lastIndexOf('.');
        for (int n = 2; f.exists(); n++) {
            f = new File(dir, dot > 0 ? name.substring(0, dot) + " (" + n + ")" + name.substring(dot) : name + " (" + n + ")");
        }
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
        return f;
    }

    void saved(final String msg) {
        runOnUiThread(() -> web.evaluateJavascript("window.onSaved&&window.onSaved(" + JSONObject.quote(msg) + ")", null));
    }
}
