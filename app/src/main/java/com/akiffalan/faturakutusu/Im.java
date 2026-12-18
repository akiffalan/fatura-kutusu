package com.akiffalan.faturakutusu;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;

import javax.mail.FetchProfile;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.Multipart;
import javax.mail.Part;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.UIDFolder;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeUtility;
import javax.mail.search.AndTerm;
import javax.mail.search.ComparisonTerm;
import javax.mail.search.FromStringTerm;
import javax.mail.search.OrTerm;
import javax.mail.search.ReceivedDateTerm;
import javax.mail.search.SearchTerm;

/** iCloud, Yahoo, Yandex ve diğer sağlayıcılar: IMAP ile okuma (uygulama şifresiyle). */
final class Im {
    private Im() { }

    static Store connect(JSONObject acc) throws Exception {
        Properties p = new Properties();
        p.put("mail.imaps.connectiontimeout", "20000");
        p.put("mail.imaps.timeout", "60000");
        Store st = Session.getInstance(p).getStore("imaps");
        st.connect(acc.optString("imapHost"), acc.optInt("imapPort", 993), acc.optString("email"), Ms.open(acc.optString("secret")));
        return st;
    }

    /** Hesap eklenirken sunucu ve şifreyi dener. */
    static void verify(JSONObject acc) throws Exception {
        connect(acc).close();
    }

    static List<JSONObject> search(Context c, JSONObject acc, JSONObject cfg, int y, int m) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        Store st = connect(acc);
        try {
            Folder f = st.getFolder("INBOX");
            f.open(Folder.READ_ONLY);
            Date from = Ms.after(y, m).getTime(), to = Ms.before(y, m).getTime();
            SearchTerm term = new AndTerm(new ReceivedDateTerm(ComparisonTerm.GE, from), new ReceivedDateTerm(ComparisonTerm.LE, to));
            List<String> only = Ms.only(cfg);
            if (!only.isEmpty()) {
                SearchTerm[] ors = new SearchTerm[only.size()];
                for (int i = 0; i < ors.length; i++) ors[i] = new FromStringTerm(only.get(i));
                term = new AndTerm(term, ors.length == 1 ? ors[0] : new OrTerm(ors));
            }
            Message[] found = f.search(term);
            int start = Math.max(0, found.length - 400);
            Message[] msgs = new Message[found.length - start];
            System.arraycopy(found, start, msgs, 0, msgs.length);
            FetchProfile fp = new FetchProfile();
            fp.add(FetchProfile.Item.ENVELOPE);
            fp.add(FetchProfile.Item.CONTENT_INFO);
            fp.add(UIDFolder.FetchProfileItem.UID);
            f.fetch(msgs, fp);
            List<String> words = Ms.words(cfg);
            for (Message msg : msgs) {
                String subject = msg.getSubject() == null ? "" : msg.getSubject();
                String addr = "", name = "";
                if (msg.getFrom() != null && msg.getFrom().length > 0 && msg.getFrom()[0] instanceof InternetAddress) {
                    InternetAddress ia = (InternetAddress) msg.getFrom()[0];
                    addr = ia.getAddress() == null ? "" : ia.getAddress();
                    name = ia.getPersonal() == null ? "" : ia.getPersonal();
                }
                Date d = msg.getReceivedDate() != null ? msg.getReceivedDate() : msg.getSentDate();
                JSONObject it = Ms.item("i:" + acc.optString("id") + ":" + ((UIDFolder) f).getUID(msg), acc.optString("id"),
                        subject, addr, name, d == null ? "" : d.toInstant().toString(), "", msg.isMimeType("multipart/mixed"), "");
                // Gövde okunmaz: yalnızca konu ve gönderen bilgisine bakılır.
                boolean keep = !only.isEmpty() || Ms.classify(cfg, it) != null;
                if (!keep) {
                    String text = Ms.norm(subject + " " + addr + " " + name);
                    for (String w : words) if (text.contains(Ms.norm(w))) { keep = true; break; }
                }
                if (keep) out.add(it);
            }
            f.close(false);
        } finally {
            st.close();
        }
        return out;
    }

    static byte[] read(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        in.close();
        return o.toByteArray();
    }

    static void walk(Part p, List<Ms.F> out, String[] body) throws Exception {
        if (p.isMimeType("multipart/*")) {
            Multipart mp = (Multipart) p.getContent();
            for (int i = 0; i < mp.getCount(); i++) walk(mp.getBodyPart(i), out, body);
            return;
        }
        String name = p.getFileName();
        boolean attachment = Part.ATTACHMENT.equalsIgnoreCase(p.getDisposition());
        if (name != null || attachment) {
            if (!attachment && p.isMimeType("image/*")) return;
            out.add(new Ms.F(name == null ? "ek" : MimeUtility.decodeText(name), read(p.getInputStream())));
        } else if (p.isMimeType("text/html") && body[0] == null) {
            body[0] = String.valueOf(p.getContent());
        } else if (p.isMimeType("text/plain") && body[1] == null) {
            body[1] = String.valueOf(p.getContent());
        }
    }

    static List<Ms.F> files(Context c, JSONObject acc, JSONObject it) throws Exception {
        String id = it.optString("id");
        long uid = Long.parseLong(id.substring(id.lastIndexOf(':') + 1));
        List<Ms.F> out = new ArrayList<>();
        Store st = connect(acc);
        try {
            Folder f = st.getFolder("INBOX");
            f.open(Folder.READ_ONLY);
            Message original = ((UIDFolder) f).getMessageByUID(uid);
            if (original == null) throw new Exception("Mail gelen kutusunda bulunamadı.");
            String[] body = new String[2];
            walk(original, out, body);
            if (out.isEmpty()) {
                if (body[0] != null) out.add(Ms.bodyFile(body[0], true));
                else if (body[1] != null) out.add(Ms.bodyFile(body[1], false));
            }
            f.close(false);
        } finally {
            st.close();
        }
        return out;
    }
}
