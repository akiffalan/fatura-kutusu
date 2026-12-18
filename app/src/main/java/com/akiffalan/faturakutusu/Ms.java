package com.akiffalan.faturakutusu;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Microsoft hesabı, belirteçler ve mail taraması. Her şey telefonda çalışır:
 * uygulama yalnızca Microsoft'un sunucularına bağlanır, başka hiçbir yere veri göndermez.
 */
final class Ms {
    /** Buraya bir kimlik yazılırsa uygulama kullanıcıdan Client ID istemez. */
    static final String DEFAULT_CLIENT_ID = "";
    static final String REDIRECT = "faturakutusu://auth";
    static final String AUTH = "https://login.microsoftonline.com/common/oauth2/v2.0/";
    static final String SCOPE = "offline_access User.Read Mail.Read";
    static final String GRAPH = "https://graph.microsoft.com/";
    static final String SELECT = "id,subject,from,receivedDateTime,bodyPreview,hasAttachments,webLink";
    static final String[] BASE_QUERIES = {"fatura", "arşiv", "invoice"};
    static final Object lock = new Object();

    private Ms() { }

    static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences("fk", Context.MODE_PRIVATE);
    }

    static String clientId(Context c) {
        String s = p(c).getString("client_id", "");
        return s.isEmpty() ? DEFAULT_CLIENT_ID : s;
    }

    static JSONArray loadAccounts(Context c) {
        try { return new JSONArray(p(c).getString("accounts", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void saveAccounts(Context c, JSONArray a) {
        p(c).edit().putString("accounts", a.toString()).apply();
    }

    /** Geçerli erişim belirtecini verir; süresi dolmuşsa yeniler. */
    static String token(Context c, String accId) throws Exception {
        synchronized (lock) {
            JSONArray all = loadAccounts(c);
            for (int i = 0; i < all.length(); i++) {
                JSONObject a = all.getJSONObject(i);
                if (!accId.equals(a.optString("id"))) continue;
                if (a.optLong("exp") > System.currentTimeMillis() + 60000) return a.getString("access");
                String form = "client_id=" + enc(clientId(c))
                        + "&grant_type=refresh_token&refresh_token=" + enc(a.optString("refresh"))
                        + "&scope=" + enc(SCOPE);
                String[] r = http("POST", AUTH + "token", null, "application/x-www-form-urlencoded", form);
                JSONObject t = new JSONObject(r[1]);
                if (!t.has("access_token")) throw new Exception("REAUTH");
                a.put("access", t.getString("access_token"));
                if (t.has("refresh_token")) a.put("refresh", t.getString("refresh_token"));
                a.put("exp", System.currentTimeMillis() + t.optLong("expires_in", 3000) * 1000);
                saveAccounts(c, all);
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

    /* ---------- sınıflandırma (assets/app.js ile aynı kurallar) ---------- */

    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(new Locale("tr")).replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i')
                .replace('ö', 'o').replace('ş', 's').replace('ü', 'u').replace('â', 'a').replace('î', 'i');
    }

    static boolean alnum(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
    }

    static boolean hasWord(String text, String kw) {
        kw = norm(kw).trim();
        if (kw.isEmpty()) return false;
        int i = -1;
        while ((i = text.indexOf(kw, i + 1)) != -1) {
            boolean a = i == 0 || !alnum(text.charAt(i - 1));
            int e = i + kw.length();
            boolean b = e >= text.length() || !alnum(text.charAt(e));
            if (a && b) return true;
        }
        return false;
    }

    static boolean looksInvoice(String subject) {
        String s = norm(subject);
        return s.contains("fatura") || s.contains("e-arsiv") || s.contains("earsiv") || s.contains("invoice") || s.contains("borc bildirim");
    }

    /** Tür adını verir; tanınmayan fatura için "", fatura değilse null. */
    static String classify(JSONObject cfg, JSONObject it) {
        String sender = it.optString("sender", "").toLowerCase(Locale.ROOT);
        JSONArray types = cfg.optJSONArray("types");
        if (types == null) types = new JSONArray();
        JSONObject rules = cfg.optJSONObject("rules");
        if (rules != null && rules.has(sender)) {
            String id = rules.optString(sender);
            for (int i = 0; i < types.length(); i++) {
                JSONObject t = types.optJSONObject(i);
                if (t != null && id.equals(t.optString("id"))) return t.optString("name");
            }
            return null;
        }
        String subject = it.optString("subject", "");
        String text = norm(sender + " " + it.optString("senderName", "") + " " + subject);
        String body = norm(it.optString("summary", ""));
        boolean inv = looksInvoice(subject);
        for (int i = 0; i < types.length(); i++) {
            JSONObject t = types.optJSONObject(i);
            JSONArray kw = t == null ? null : t.optJSONArray("kw");
            if (kw == null) continue;
            for (int j = 0; j < kw.length(); j++) {
                String k = kw.optString(j);
                if (hasWord(text, k) || (inv && hasWord(body, k))) return t.optString("name");
            }
        }
        return inv ? "" : null;
    }

    static boolean senderAllowed(JSONObject cfg, JSONObject it) {
        JSONArray only = cfg.optJSONArray("onlySenders");
        if (only == null || only.length() == 0) return true;
        String s = norm(it.optString("sender", "") + " " + it.optString("senderName", ""));
        for (int i = 0; i < only.length(); i++) {
            String o = norm(only.optString(i)).trim();
            if (!o.isEmpty() && s.contains(o)) return true;
        }
        return false;
    }

    static String day(Calendar c, String sep) {
        return String.format(Locale.ROOT, "%04d" + sep + "%02d" + sep + "%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** Ayın başından bir gün önce. */
    static Calendar after(int y, int m) {
        Calendar a = Calendar.getInstance();
        a.clear();
        a.set(y, m, 1);
        a.add(Calendar.DAY_OF_MONTH, -1);
        return a;
    }

    /** Sonraki ayın ikinci günü. */
    static Calendar before(int y, int m) {
        Calendar b = Calendar.getInstance();
        b.clear();
        b.set(y, m, 1);
        b.add(Calendar.MONTH, 1);
        b.add(Calendar.DAY_OF_MONTH, 1);
        return b;
    }

    /** Aranacak kelimeler: temel kelimeler ve kullanıcının eklediği türlerin anahtar kelimeleri. */
    static List<String> words(JSONObject cfg) {
        List<String> words = new ArrayList<>();
        for (String q : BASE_QUERIES) words.add(q);
        JSONArray types = cfg.optJSONArray("types");
        for (int i = 0; types != null && i < types.length(); i++) {
            JSONObject t = types.optJSONObject(i);
            if (t == null || !t.optBoolean("custom")) continue;
            JSONArray kw = t.optJSONArray("kw");
            for (int j = 0; kw != null && j < kw.length(); j++) {
                String k = kw.optString(j).replaceAll("[\"()]", " ").trim();
                if (!k.isEmpty() && !words.contains(k)) words.add(k);
            }
        }
        return words;
    }

    /** Kullanıcı yalnızca belirli gönderenleri seçtiyse o liste; yoksa boş. */
    static List<String> only(JSONObject cfg) {
        List<String> out = new ArrayList<>();
        JSONArray only = cfg.optJSONArray("onlySenders");
        for (int i = 0; only != null && i < only.length(); i++) {
            String s = only.optString(i).replaceAll("[\"()]", " ").trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    static JSONObject item(String id, String acc, String subject, String sender, String senderName,
                           String received, String summary, boolean att, String link) throws Exception {
        JSONObject it = new JSONObject();
        it.put("id", id);
        it.put("acc", acc);
        it.put("subject", subject == null ? "" : subject);
        it.put("sender", sender == null ? "" : sender);
        it.put("senderName", senderName == null || senderName.equals(sender) ? "" : senderName);
        it.put("receivedDateTime", received == null ? "" : received);
        it.put("summary", summary == null ? "" : summary);
        it.put("hasAttachments", att);
        it.put("webLink", link == null ? "" : link);
        return it;
    }

    static JSONObject account(Context c, String id) {
        JSONArray all = loadAccounts(c);
        for (int i = 0; i < all.length(); i++) {
            JSONObject a = all.optJSONObject(i);
            if (a != null && id.equals(a.optString("id"))) return a;
        }
        return null;
    }

    /** Aynı adres ve sağlayıcı varsa yerine yazar. */
    static void putAccount(Context c, JSONObject acc) throws Exception {
        synchronized (lock) {
            JSONArray old = loadAccounts(c), now = new JSONArray();
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                boolean same = acc.optString("email").equalsIgnoreCase(o.optString("email"))
                        && acc.optString("provider").equals(o.optString("provider", "ms"));
                if (!same) now.put(o);
            }
            now.put(acc);
            saveAccounts(c, now);
        }
    }

    static String friendly(Exception e) {
        String m = String.valueOf(e.getMessage());
        if ("REAUTH".equals(m)) return "Oturum süresi dolmuş. Hesabı kaldırıp yeniden ekle.";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException) return "İnternet bağlantısı kurulamadı.";
        return m;
    }

    /* ---------- Microsoft (Outlook, Hotmail) ---------- */

    static List<JSONObject> searchMs(Context c, JSONObject acc, JSONObject cfg, int y, int m) throws Exception {
        String id = acc.optString("id");
        String range = " AND received>=" + day(after(y, m), "-") + " AND received<=" + day(before(y, m), "-");
        List<String> kql = new ArrayList<>();
        List<String> only = only(cfg);
        if (!only.isEmpty()) for (String s : only) kql.add("\"from:" + s + range + "\"");
        else for (String w : words(cfg)) kql.add("\"(" + w + ")" + range + "\"");
        List<JSONObject> out = new ArrayList<>();
        Exception last = null;
        boolean any = false;
        for (String q : kql) {
            try {
                String url = GRAPH + "v1.0/me/messages?$search=" + enc(q) + "&$top=25&$select=" + SELECT;
                for (int page = 0; url != null && page < 4; page++) {
                    String[] r = http("GET", url, token(c, id), null, null);
                    if ("401".equals(r[0])) throw new Exception("REAUTH");
                    if (!"200".equals(r[0])) throw new Exception("Outlook yanıtı: " + r[0]);
                    any = true;
                    JSONObject j = new JSONObject(r[1]);
                    JSONArray v = j.optJSONArray("value");
                    for (int i = 0; v != null && i < v.length(); i++) {
                        JSONObject o = v.getJSONObject(i);
                        JSONObject f = o.optJSONObject("from");
                        JSONObject e = f == null ? null : f.optJSONObject("emailAddress");
                        out.add(item(o.optString("id"), id, o.optString("subject", ""),
                                e == null ? "" : e.optString("address", ""), e == null ? "" : e.optString("name", ""),
                                o.optString("receivedDateTime", ""), o.optString("bodyPreview", ""),
                                o.optBoolean("hasAttachments"), o.optString("webLink", "")));
                    }
                    url = j.has("@odata.nextLink") ? j.optString("@odata.nextLink") : null;
                }
            } catch (Exception e) {
                last = e;
                if ("REAUTH".equals(e.getMessage())) break;
            }
        }
        if (!any && last != null) throw last;
        return out;
    }

    static JSONObject graphGet(Context c, JSONObject acc, String path) throws Exception {
        String[] r = http("GET", GRAPH + "v1.0" + path, token(c, acc.optString("id")), null, null);
        if ("401".equals(r[0])) throw new Exception("REAUTH");
        if (!"200".equals(r[0])) throw new Exception("Outlook yanıtı: " + r[0]);
        return new JSONObject(r[1]);
    }

    static List<F> filesMs(Context c, JSONObject acc, JSONObject it) throws Exception {
        String id = enc(it.optString("id")).replace("+", "%20");
        List<F> out = new ArrayList<>();
        JSONArray v = graphGet(c, acc, "/me/messages/" + id + "/attachments").optJSONArray("value");
        for (int i = 0; v != null && i < v.length(); i++) {
            JSONObject a = v.getJSONObject(i);
            if (a.optBoolean("isInline") || !a.has("contentBytes")) continue;
            out.add(new F(a.optString("name", "ek"), android.util.Base64.decode(a.getString("contentBytes"), android.util.Base64.DEFAULT)));
        }
        if (out.isEmpty()) {
            JSONObject body = graphGet(c, acc, "/me/messages/" + id + "?$select=body").optJSONObject("body");
            if (body != null) out.add(bodyFile(body.optString("content"), "html".equalsIgnoreCase(body.optString("contentType"))));
        }
        return out;
    }

    /* ---------- bütün sağlayıcılar ---------- */

    static List<JSONObject> search(Context c, JSONObject acc, JSONObject cfg, int y, int m) throws Exception {
        String p = acc.optString("provider", "ms");
        if ("google".equals(p)) return Gm.search(c, acc, cfg, y, m);
        if ("imap".equals(p)) return Im.search(c, acc, cfg, y, m);
        return searchMs(c, acc, cfg, y, m);
    }

    /** Bir dosya: ad ve içerik. */
    static final class F {
        final String name;
        final byte[] data;

        F(String name, byte[] data) {
            this.name = name == null || name.trim().isEmpty() ? "ek" : name.trim();
            this.data = data;
        }
    }

    /** Eki olmayan faturalarda mailin kendisi dosya olarak kaydedilir. */
    static F bodyFile(String content, boolean html) {
        String text = html ? "<meta charset=\"utf-8\">" + content : content;
        return new F(html ? "fatura.html" : "fatura.txt", text.getBytes(StandardCharsets.UTF_8));
    }

    /** Bir fatura mailinin eklerini (yoksa gövdesini) indirir. */
    static List<F> files(Context c, JSONObject acc, JSONObject it) throws Exception {
        String p = acc.optString("provider", "ms");
        if ("google".equals(p)) return Gm.files(c, acc, it);
        if ("imap".equals(p)) return Im.files(c, acc, it);
        return filesMs(c, acc, it);
    }

    /** Dosya adında sorun çıkaran karakterleri temizler. */
    static String safe(String s) {
        String t = (s == null ? "" : s).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        return t.length() > 80 ? t.substring(0, 80).trim() : t;
    }

    /** Verilen ay için bütün hesapları tarar: {items, errors, any}. */
    static JSONObject scan(Context c, JSONObject cfg, int y, int m) throws Exception {
        JSONArray accounts = loadAccounts(c), errors = new JSONArray();
        JSONObject byId = new JSONObject();
        boolean any = false;
        for (int a = 0; a < accounts.length(); a++) {
            JSONObject acc = accounts.getJSONObject(a);
            try {
                for (JSONObject it : search(c, acc, cfg, y, m)) {
                    if (senderAllowed(cfg, it)) byId.put(it.getString("id"), it);
                }
                any = true;
            } catch (Exception e) {
                errors.put(new JSONObject().put("email", acc.optString("email")).put("message", friendly(e)));
            }
        }
        JSONArray items = new JSONArray();
        JSONArray names = byId.names();
        for (int i = 0; names != null && i < names.length(); i++) items.put(byId.optJSONObject(names.optString(i)));
        return new JSONObject().put("items", items).put("errors", errors).put("any", any);
    }

    /* ---------- uygulama şifrelerini telefonda şifreli saklama ---------- */

    static javax.crypto.SecretKey key() throws Exception {
        java.security.KeyStore ks = java.security.KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias("fk")) {
            javax.crypto.KeyGenerator g = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore");
            g.init(new android.security.keystore.KeyGenParameterSpec.Builder("fk",
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).build());
            g.generateKey();
        }
        return (javax.crypto.SecretKey) ks.getKey("fk", null);
    }

    static String seal(String plain) throws Exception {
        javax.crypto.Cipher ci = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(javax.crypto.Cipher.ENCRYPT_MODE, key());
        String iv = android.util.Base64.encodeToString(ci.getIV(), android.util.Base64.NO_WRAP);
        String ct = android.util.Base64.encodeToString(ci.doFinal(plain.getBytes(StandardCharsets.UTF_8)), android.util.Base64.NO_WRAP);
        return iv + ":" + ct;
    }

    static String open(String sealed) throws Exception {
        String[] p = sealed.split(":");
        javax.crypto.Cipher ci = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(javax.crypto.Cipher.DECRYPT_MODE, key(),
                new javax.crypto.spec.GCMParameterSpec(128, android.util.Base64.decode(p[0], android.util.Base64.NO_WRAP)));
        return new String(ci.doFinal(android.util.Base64.decode(p[1], android.util.Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
}
