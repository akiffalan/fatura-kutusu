package com.akiffalan.faturakutusu;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Ayın faturalarını tek bir PDF yapar: önce özet sayfası, sonra her fatura bir sayfa.
 * Sayfalar JPEG olarak gömülür; böylece dosya küçük kalır ve Türkçe harfler sorunsuz çıkar.
 */
final class Pdf {
    static final int W = 1240, H = 1754, M = 70;   // A4, 150 dpi
    static final int ROWS_PER_PAGE = 26;

    private Pdf() { }

    static TextPaint paint(float size, int color, boolean bold) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, bold ? Typeface.BOLD : Typeface.NORMAL));
        return p;
    }

    static String fit(String s, TextPaint p, float width) {
        return TextUtils.ellipsize(s == null ? "" : s, p, width, TextUtils.TruncateAt.END).toString();
    }

    static byte[] jpeg(Bitmap b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 84, o);
        b.recycle();
        return o.toByteArray();
    }

    static Bitmap blank() {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        return b;
    }

    /** Özet sayfaları: başlık, fatura listesi ve toplam. */
    static List<byte[]> summary(JSONObject spec) throws Exception {
        List<byte[]> out = new ArrayList<>();
        JSONArray rows = spec.getJSONArray("rows");
        TextPaint title = paint(58, 0xFF14161F, true), sub = paint(28, 0xFF6B7080, false);
        TextPaint left = paint(30, 0xFF14161F, false), small = paint(24, 0xFF6B7080, false);
        TextPaint right = paint(30, 0xFF14161F, true);
        right.setTextAlign(Paint.Align.RIGHT);
        Paint line = new Paint();
        line.setColor(0xFFE3E5EC);
        line.setStrokeWidth(2);
        int pages = Math.max(1, (rows.length() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
        for (int pg = 0; pg < pages; pg++) {
            Bitmap b = blank();
            Canvas c = new Canvas(b);
            float y = M + 60;
            c.drawText(fit(spec.optString("title"), title, W - 2 * M), M, y, title);
            y += 48;
            c.drawText(fit(spec.optString("subtitle"), sub, W - 2 * M), M, y, sub);
            y += 50;
            c.drawLine(M, y, W - M, y, line);
            for (int i = pg * ROWS_PER_PAGE; i < Math.min(rows.length(), (pg + 1) * ROWS_PER_PAGE); i++) {
                JSONObject r = rows.getJSONObject(i);
                y += 52;
                c.drawText(fit(r.optString("l"), left, W - 2 * M - 320), M, y, left);
                c.drawText(r.optString("r"), W - M, y, right);
                String note = r.optString("s");
                if (!note.isEmpty()) c.drawText(fit(note, small, W - 2 * M - 660), M + 620, y, small);
            }
            if (pg == pages - 1) {
                y += 40;
                c.drawLine(M, y, W - M, y, line);
                y += 58;
                c.drawText("Toplam", M, y, paint(34, 0xFF14161F, true));
                TextPaint tot = paint(38, 0xFF14161F, true);
                tot.setTextAlign(Paint.Align.RIGHT);
                c.drawText(spec.optString("total"), W - M, y, tot);
            }
            out.add(jpeg(b));
        }
        return out;
    }

    /** Bir fatura görselini üstünde kısa açıklamayla A4 sayfaya yerleştirir. */
    static byte[] invoice(File image, String caption) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(image.getPath(), o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 1700) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap src = BitmapFactory.decodeFile(image.getPath(), o);
        if (src == null) throw new Exception("Görsel açılamadı.");
        Bitmap b = blank();
        Canvas c = new Canvas(b);
        TextPaint cap = paint(26, 0xFF6B7080, false);
        c.drawText(fit(caption, cap, W - 2 * M), M, M + 6, cap);
        float top = M + 40, aw = W - 2 * M, ah = H - top - M;
        float k = Math.min(aw / src.getWidth(), ah / src.getHeight());
        float dw = src.getWidth() * k, dh = src.getHeight() * k, x = M + (aw - dw) / 2;
        Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        c.drawBitmap(src, null, new RectF(x, top, x + dw, top + dh), bp);
        src.recycle();
        return jpeg(b);
    }

    /* ---------- PDF dosyası ---------- */

    static final class Out {
        final OutputStream o;
        long pos = 0;

        Out(OutputStream o) { this.o = o; }

        void text(String s) throws Exception { bytes(s.getBytes(StandardCharsets.ISO_8859_1)); }

        void bytes(byte[] b) throws Exception { o.write(b); pos += b.length; }
    }

    /** spec: {title, subtitle, total, rows:[{l, r, s}], pages:[{file, caption}]} */
    static int build(Context ctx, File target, JSONObject spec) throws Exception {
        JSONArray pages = spec.getJSONArray("pages");
        List<byte[]> first = summary(spec);
        int n = first.size() + pages.length();
        long[] off = new long[3 + 3 * n];
        try (FileOutputStream fo = new FileOutputStream(target)) {
            Out w = new Out(fo);
            w.text("%PDF-1.4\n");
            off[1] = w.pos;
            w.text("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
            StringBuilder kids = new StringBuilder();
            for (int i = 0; i < n; i++) kids.append(3 + 3 * i).append(" 0 R ");
            off[2] = w.pos;
            w.text("2 0 obj\n<< /Type /Pages /Kids [ " + kids + "] /Count " + n + " >>\nendobj\n");
            for (int i = 0; i < n; i++) {
                byte[] img = i < first.size() ? first.get(i)
                        : invoice(new File(Store.dir(ctx, "inv"), Store.clean(pages.getJSONObject(i - first.size()).optString("file"))),
                                  pages.getJSONObject(i - first.size()).optString("caption"));
                int p = 3 + 3 * i;
                off[p] = w.pos;
                w.text(p + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /XObject << /Im0 "
                        + (p + 2) + " 0 R >> >> /Contents " + (p + 1) + " 0 R >>\nendobj\n");
                String content = "q 595 0 0 842 0 0 cm /Im0 Do Q";
                off[p + 1] = w.pos;
                w.text((p + 1) + " 0 obj\n<< /Length " + content.length() + " >>\nstream\n" + content + "\nendstream\nendobj\n");
                off[p + 2] = w.pos;
                w.text((p + 2) + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + W + " /Height " + H
                        + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + img.length + " >>\nstream\n");
                w.bytes(img);
                w.text("\nendstream\nendobj\n");
                if (i < first.size()) first.set(i, null);
            }
            long xref = w.pos;
            StringBuilder x = new StringBuilder("xref\n0 " + off.length + "\n0000000000 65535 f \n");
            for (int i = 1; i < off.length; i++) x.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", off[i]));
            w.text(x.toString());
            w.text("trailer\n<< /Size " + off.length + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        }
        return n;
    }
}
