package com.akiffalan.faturakutusu;

import android.accounts.Account;
import android.content.Context;
import android.util.Base64;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Gmail: Google ile giriş ve Gmail API. Belirteç telefonda Google Play hizmetlerinden alınır. */
final class Gm {
    static final String API = "https://gmail.googleapis.com/gmail/v1/users/me/";
    static final List<Scope> SCOPES = Arrays.asList(
            new Scope("https://www.googleapis.com/auth/gmail.readonly"),
            new Scope("https://www.googleapis.com/auth/gmail.send"));

    private Gm() { }

    static AuthorizationRequest request(String email) {
        AuthorizationRequest.Builder b = AuthorizationRequest.builder().setRequestedScopes(SCOPES);
        if (email != null && !email.isEmpty()) b.setAccount(new Account(email, "com.google"));
        return b.build();
    }

    /** Arka planda da çalışır; kullanıcı onayı gerekiyorsa REAUTH hatası verir. */
    static String token(Context c, JSONObject acc) throws Exception {
        AuthorizationResult r = Tasks.await(
                Identity.getAuthorizationClient(c.getApplicationContext()).authorize(request(acc.optString("email"))),
                30, TimeUnit.SECONDS);
        if (r.hasResolution() || r.getAccessToken() == null) throw new Exception("REAUTH");
        return r.getAccessToken();
    }

    static JSONObject get(String token, String path) throws Exception {
        String[] r = Ms.http("GET", API + path, token, null, null);
        if ("401".equals(r[0])) throw new Exception("REAUTH");
        if (!"200".equals(r[0])) throw new Exception(error(r));
        return new JSONObject(r[1]);
    }

    static String error(String[] r) {
        try { return new JSONObject(r[1]).getJSONObject("error").optString("message", "Gmail yanıtı: " + r[0]); }
        catch (Exception e) { return "Gmail yanıtı: " + r[0]; }
    }

    static String emailOf(String token) throws Exception {
        return get(token, "profile").optString("emailAddress", "");
    }

    static List<JSONObject> search(Context c, JSONObject acc, JSONObject cfg, int y, int m) throws Exception {
        String token = token(c, acc);
        List<String> only = Ms.only(cfg);
        StringBuilder q = new StringBuilder();
        if (!only.isEmpty()) {
            q.append("from:(");
            for (int i = 0; i < only.size(); i++) q.append(i > 0 ? " OR " : "").append(only.get(i));
            q.append(")");
        } else {
            List<String> w = Ms.words(cfg);
            q.append("(");
            for (int i = 0; i < w.size(); i++) q.append(i > 0 ? " OR " : "").append(w.get(i));
            q.append(")");
        }
        q.append(" after:").append(Ms.day(Ms.after(y, m), "/")).append(" before:").append(Ms.day(Ms.before(y, m), "/"));
        JSONObject list = get(token, "messages?maxResults=60&q=" + Ms.enc(q.toString()));
        JSONArray ids = list.optJSONArray("messages");
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; ids != null && i < ids.length(); i++) {
            String id = ids.getJSONObject(i).optString("id");
            JSONObject msg = get(token, "messages/" + id + "?format=metadata&metadataHeaders=From&metadataHeaders=Subject");
            String from = "", subject = "";
            JSONObject payload = msg.optJSONObject("payload");
            JSONArray hs = payload == null ? null : payload.optJSONArray("headers");
            for (int h = 0; hs != null && h < hs.length(); h++) {
                JSONObject hd = hs.getJSONObject(h);
                if ("From".equalsIgnoreCase(hd.optString("name"))) from = hd.optString("value");
                if ("Subject".equalsIgnoreCase(hd.optString("name"))) subject = hd.optString("value");
            }
            String addr = from, name = "";
            int lt = from.lastIndexOf('<'), gt = from.lastIndexOf('>');
            if (lt >= 0 && gt > lt) {
                addr = from.substring(lt + 1, gt).trim();
                name = from.substring(0, lt).replace("\"", "").trim();
            }
            String when = Instant.ofEpochMilli(msg.optLong("internalDate")).toString();
            String link = "https://mail.google.com/mail/?authuser=" + Ms.enc(acc.optString("email")) + "#all/" + id;
            out.add(Ms.item("g:" + acc.optString("id") + ":" + id, acc.optString("id"), subject, addr, name, when,
                    msg.optString("snippet", ""), false, link));
        }
        return out;
    }

    static String word(String s) {
        return "=?UTF-8?B?" + Base64.encodeToString(s.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP) + "?=";
    }

    static void send(String token, byte[] mime) throws Exception {
        String raw = Base64.encodeToString(mime, Base64.URL_SAFE | Base64.NO_WRAP);
        String[] r = Ms.http("POST", API + "messages/send", token, "application/json", new JSONObject().put("raw", raw).toString());
        if ("401".equals(r[0])) throw new Exception("REAUTH");
        if (!"200".equals(r[0])) throw new Exception(error(r));
    }

    /** Özgün maili ekleriyle birlikte .eml eki olarak iletir. */
    static void forward(Context c, JSONObject acc, JSONObject it, String to, String comment) throws Exception {
        String token = token(c, acc);
        String id = it.optString("id");
        id = id.substring(id.lastIndexOf(':') + 1);
        byte[] original = Base64.decode(get(token, "messages/" + id + "?format=raw").getString("raw"), Base64.URL_SAFE);
        String b = "fk_" + System.currentTimeMillis();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        String head = "To: " + to + "\r\nSubject: " + word("İlt: " + it.optString("subject")) + "\r\nMIME-Version: 1.0\r\n"
                + "Content-Type: multipart/mixed; boundary=\"" + b + "\"\r\n\r\n"
                + "--" + b + "\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + Base64.encodeToString(comment.getBytes(StandardCharsets.UTF_8), Base64.CRLF) + "\r\n"
                + "--" + b + "\r\nContent-Type: message/rfc822\r\nContent-Disposition: attachment; filename=\"fatura.eml\"\r\n\r\n";
        o.write(head.getBytes(StandardCharsets.UTF_8));
        o.write(original);
        o.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
        send(token, o.toByteArray());
    }

    static void sendHtml(Context c, JSONObject acc, String to, String subject, String html) throws Exception {
        String mime = "To: " + to + "\r\nSubject: " + word(subject) + "\r\nMIME-Version: 1.0\r\n"
                + "Content-Type: text/html; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + Base64.encodeToString(html.getBytes(StandardCharsets.UTF_8), Base64.CRLF);
        send(token(c, acc), mime.getBytes(StandardCharsets.UTF_8));
    }
}
