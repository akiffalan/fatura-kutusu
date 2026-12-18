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
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.Transport;
import javax.mail.UIDFolder;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import javax.mail.search.AndTerm;
import javax.mail.search.ComparisonTerm;
import javax.mail.search.FromStringTerm;
import javax.mail.search.OrTerm;
import javax.mail.search.ReceivedDateTerm;
import javax.mail.search.SearchTerm;

/** iCloud, Yahoo, Yandex ve diğer sağlayıcılar: IMAP ile okuma, SMTP ile gönderme (uygulama şifresiyle). */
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

    static Session smtp(JSONObject acc) {
        Properties p = new Properties();
        p.put("mail.smtp.host", acc.optString("smtpHost"));
        p.put("mail.smtp.port", String.valueOf(acc.optInt("smtpPort", 587)));
        p.put("mail.smtp.auth", "true");
        if (acc.optBoolean("smtpSsl")) p.put("mail.smtp.ssl.enable", "true");
        else { p.put("mail.smtp.starttls.enable", "true"); p.put("mail.smtp.starttls.required", "true"); }
        p.put("mail.smtp.connectiontimeout", "20000");
        p.put("mail.smtp.timeout", "60000");
        return Session.getInstance(p);
    }

    static void deliver(JSONObject acc, MimeMessage msg, String to, String subject) throws Exception {
        msg.setFrom(new InternetAddress(acc.optString("email")));
        msg.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        msg.setSubject(subject, "UTF-8");
        msg.setSentDate(new Date());
        msg.saveChanges();
        Transport.send(msg, acc.optString("email"), Ms.open(acc.optString("secret")));
    }

    /** Özgün maili ekleriyle birlikte iletir. */
    static void forward(Context c, JSONObject acc, JSONObject it, String to, String comment) throws Exception {
        String id = it.optString("id");
        long uid = Long.parseLong(id.substring(id.lastIndexOf(':') + 1));
        Store st = connect(acc);
        try {
            Folder f = st.getFolder("INBOX");
            f.open(Folder.READ_ONLY);
            Message original = ((UIDFolder) f).getMessageByUID(uid);
            if (original == null) throw new Exception("Mail gelen kutusunda bulunamadı.");
            MimeMessage msg = new MimeMessage(smtp(acc));
            MimeBodyPart text = new MimeBodyPart();
            text.setText(comment, "UTF-8");
            MimeBodyPart att = new MimeBodyPart();
            att.setContent(new MimeMessage((MimeMessage) original), "message/rfc822");
            att.setFileName("fatura.eml");
            Multipart mp = new MimeMultipart();
            mp.addBodyPart(text);
            mp.addBodyPart(att);
            msg.setContent(mp);
            deliver(acc, msg, to, "İlt: " + it.optString("subject"));
            f.close(false);
        } finally {
            st.close();
        }
    }

    static void sendHtml(Context c, JSONObject acc, String to, String subject, String html) throws Exception {
        MimeMessage msg = new MimeMessage(smtp(acc));
        msg.setContent(html, "text/html; charset=UTF-8");
        deliver(acc, msg, to, subject);
    }
}
