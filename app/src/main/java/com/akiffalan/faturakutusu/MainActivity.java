package com.akiffalan.faturakutusu;

import android.app.Activity;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Arayüz assets/index.html içinde. Bu sınıf Microsoft girişini (OAuth 2.0 + PKCE) yapar,
 * belirteçleri saklar ve sayfanın Microsoft Graph çağrılarını yerine getirir.
 * Belirteçler JavaScript tarafına hiç verilmez.
 */
public class MainActivity extends Activity {
    static final String REDIRECT = "faturakutusu://auth";
    static final String AUTH = "https://login.microsoftonline.com/common/oauth2/v2.0/";
    static final String SCOPE = "offline_access User.Read Mail.Read Mail.Send";
    static final String GRAPH = "https://graph.microsoft.com/";

    WebView web;
    SharedPreferences prefs;
    final ExecutorService pool = Executors.newFixedThreadPool(3);
    final Object lock = new Object();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("fk", MODE_PRIVATE);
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

    void handleIntent(Intent intent) {
        final Uri d = intent == null ? null : intent.getData();
        if (d == null || !"faturakutusu".equals(d.getScheme())) return;
        intent.setData(null);
        final String code = d.getQueryParameter("code");
        final String state = d.getQueryParameter("state");
        final String err = d.getQueryParameter("error_description");
        final String expected = prefs.getString("pk_state", "");
        final String verifier = prefs.getString("pk_verifier", "");
        prefs.edit().remove("pk_state").remove("pk_verifier").apply();
        if (code == null) { accountsChanged(err != null ? err : "Giriş tamamlanmadı."); return; }
        if (expected.isEmpty() || !expected.equals(state)) { accountsChanged("Giriş doğrulanamadı, tekrar dene."); return; }
        pool.execute(() -> {
            try {
                String form = "client_id=" + enc(prefs.getString("client_id", ""))
                        + "&grant_type=authorization_code&code=" + enc(code)
                        + "&redirect_uri=" + enc(REDIRECT)
                        + "&code_verifier=" + enc(verifier)
                        + "&scope=" + enc(SCOPE);
                String[] r = http("POST", AUTH + "token", null, "application/x-www-form-urlencoded", form);
                JSONObject t = new JSONObject(r[1]);
                if (!t.has("access_token")) throw new Exception(t.optString("error_description", "Belirteç alınamadı."));
                String[] me = http("GET", GRAPH + "v1.0/me", t.getString("access_token"), null, null);
                JSONObject m = new JSONObject(me[1]);
                String email = m.optString("mail", "");
                if (email.isEmpty() || "null".equals(email)) email = m.optString("userPrincipalName", "hesap");
                synchronized (lock) {
                    JSONArray old = loadAccounts(), now = new JSONArray();
                    for (int i = 0; i < old.length(); i++) {
                        if (!email.equalsIgnoreCase(old.getJSONObject(i).optString("email"))) now.put(old.getJSONObject(i));
                    }
                    JSONObject a = new JSONObject();
                    a.put("id", UUID.randomUUID().toString());
                    a.put("email", email);
                    a.put("access", t.getString("access_token"));
                    a.put("refresh", t.optString("refresh_token", ""));
                    a.put("exp", System.currentTimeMillis() + t.optLong("expires_in", 3000) * 1000);
                    now.put(a);
                    saveAccounts(now);
                }
                accountsChanged("");
            } catch (Exception e) {
                accountsChanged("Hesap eklenemedi: " + e.getMessage());
            }
        });
    }

    void accountsChanged(final String msg) {
        runOnUiThread(() -> web.evaluateJavascript(
                "window.onAccountsChanged&&window.onAccountsChanged(" + JSONObject.quote(msg == null ? "" : msg) + ")", null));
    }

    JSONArray loadAccounts() {
        try { return new JSONArray(prefs.getString("accounts", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    void saveAccounts(JSONArray a) {
        prefs.edit().putString("accounts", a.toString()).apply();
    }

    /** Geçerli erişim belirtecini verir; süresi dolmuşsa yeniler. */
    String token(String accId) throws Exception {
        synchronized (lock) {
            JSONArray all = loadAccounts();
            for (int i = 0; i < all.length(); i++) {
                JSONObject a = all.getJSONObject(i);
                if (!accId.equals(a.optString("id"))) continue;
                if (a.optLong("exp") > System.currentTimeMillis() + 60000) return a.getString("access");
                String form = "client_id=" + enc(prefs.getString("client_id", ""))
                        + "&grant_type=refresh_token&refresh_token=" + enc(a.optString("refresh"))
                        + "&scope=" + enc(SCOPE);
                String[] r = http("POST", AUTH + "token", null, "application/x-www-form-urlencoded", form);
                JSONObject t = new JSONObject(r[1]);
                if (!t.has("access_token")) throw new Exception("REAUTH");
                a.put("access", t.getString("access_token"));
                if (t.has("refresh_token")) a.put("refresh", t.getString("refresh_token"));
                a.put("exp", System.currentTimeMillis() + t.optLong("expires_in", 3000) * 1000);
                saveAccounts(all);
                return a.getString("access");
            }
        }
        throw new Exception("REAUTH");
    }

    static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    static String[] http(String method, String url, String bearer, String contentType, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("Accept", "application/json");
        if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
        if (body != null && !body.isEmpty()) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", contentType);
            try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
        } else if ("POST".equals(method)) {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(0);
            c.getOutputStream().close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
        }
        c.disconnect();
        return new String[]{String.valueOf(code), new String(out.toByteArray(), StandardCharsets.UTF_8)};
    }

    void reply(final String reqId, final int status, final String text) {
        runOnUiThread(() -> web.evaluateJavascript(
                "window.onNative(" + JSONObject.quote(reqId) + "," + status + "," + JSONObject.quote(text == null ? "" : text) + ")", null));
    }

    class Bridge {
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
                JSONArray all = loadAccounts(), out = new JSONArray();
                for (int i = 0; i < all.length(); i++) {
                    JSONObject a = all.getJSONObject(i), o = new JSONObject();
                    o.put("id", a.optString("id"));
                    o.put("email", a.optString("email"));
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
                synchronized (lock) {
                    JSONArray all = loadAccounts(), now = new JSONArray();
                    for (int i = 0; i < all.length(); i++) {
                        if (!id.equals(all.getJSONObject(i).optString("id"))) now.put(all.getJSONObject(i));
                    }
                    saveAccounts(now);
                }
            } catch (Exception ignored) { }
            accountsChanged("");
        }

        /** Tarayıcıda Microsoft giriş sayfasını açar. Dönüş: "ok" ya da "noclient". */
        @JavascriptInterface
        public String addAccount() {
            String cid = prefs.getString("client_id", "");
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
                String url = AUTH + "authorize?client_id=" + enc(cid)
                        + "&response_type=code&redirect_uri=" + enc(REDIRECT)
                        + "&response_mode=query&scope=" + enc(SCOPE)
                        + "&state=" + enc(state)
                        + "&code_challenge=" + enc(challenge)
                        + "&code_challenge_method=S256&prompt=select_account";
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                return "ok";
            } catch (Exception e) {
                return "error";
            }
        }

        /** Microsoft Graph çağrısı. Yanıt window.onNative(reqId, durum, metin) ile döner. */
        @JavascriptInterface
        public void graph(final String reqId, final String accId, final String method, final String url, final String body) {
            pool.execute(() -> {
                try {
                    String full = url.startsWith("/") ? GRAPH + "v1.0" + url : url;
                    if (!full.startsWith(GRAPH)) { reply(reqId, 400, "{\"error\":{\"message\":\"Geçersiz adres\"}}"); return; }
                    String[] r = http(method, full, token(accId), "application/json", body);
                    reply(reqId, Integer.parseInt(r[0]), r[1]);
                } catch (Exception e) {
                    if ("REAUTH".equals(e.getMessage())) reply(reqId, 401, "");
                    else reply(reqId, -1, "{\"error\":{\"message\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}}");
                }
            });
        }
    }
}
