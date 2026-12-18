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
            new Scope("https://www.googleapis.com/auth/gmail.readonly"));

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

    /** Eki olmayan mailde gövde: [html, düz metin]. */
    static void walk(String token, String id, JSONObject part, List<Ms.F> out, String[] body) throws Exception {
        if (part == null) return;
        JSONArray parts = part.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) walk(token, id, parts.getJSONObject(i), out, body);
        String mime = part.optString("mimeType", ""), name = part.optString("filename", "");
        JSONObject b = part.optJSONObject("body");
        if (b == null) return;
        if (!name.isEmpty()) {
            boolean inline = false;
            JSONArray hs = part.optJSONArray("headers");
            for (int h = 0; hs != null && h < hs.length(); h++) {
                JSONObject hd = hs.getJSONObject(h);
                if ("Content-Disposition".equalsIgnoreCase(hd.optString("name")) && hd.optString("value").toLowerCase().startsWith("inline")) inline = true;
            }
            if (inline && mime.startsWith("image/")) return;
            String data = b.optString("data", "");
            if (data.isEmpty() && b.has("attachmentId")) {
                data = get(token, "messages/" + id + "/attachments/" + b.getString("attachmentId")).optString("data", "");
            }
            if (!data.isEmpty()) out.add(new Ms.F(name, Base64.decode(data, Base64.URL_SAFE)));
        } else if (b.has("data") && mime.equals("text/html") && body[0] == null) {
            body[0] = new String(Base64.decode(b.getString("data"), Base64.URL_SAFE), StandardCharsets.UTF_8);
        } else if (b.has("data") && mime.equals("text/plain") && body[1] == null) {
            body[1] = new String(Base64.decode(b.getString("data"), Base64.URL_SAFE), StandardCharsets.UTF_8);
        }
    }

    static List<Ms.F> files(Context c, JSONObject acc, JSONObject it) throws Exception {
        String token = token(c, acc);
        String id = it.optString("id");
        id = id.substring(id.lastIndexOf(':') + 1);
        List<Ms.F> out = new ArrayList<>();
        String[] body = new String[2];
        walk(token, id, get(token, "messages/" + id + "?format=full").optJSONObject("payload"), out, body);
        if (out.isEmpty()) {
            if (body[0] != null) out.add(Ms.bodyFile(body[0], true));
            else if (body[1] != null) out.add(Ms.bodyFile(body[1], false));
        }
        return out;
    }
}
