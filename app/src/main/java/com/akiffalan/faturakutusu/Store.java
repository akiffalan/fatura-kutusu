package com.akiffalan.faturakutusu;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Faturalar ve ayarlar. Her şey telefonda, uygulamanın kendi klasöründe durur. */
final class Store {
    static final int MAX_SIDE = 2000;
    static final int THUMB_SIDE = 480;
    static final int MAX_PDF_PAGES = 10;

    private Store() { }

    static File dir(Context c, String name) {
        File d = new File(c.getFilesDir(), name);
        d.mkdirs();
        return d;
    }

    static File cache(Context c, String name) {
        File d = new File(c.getCacheDir(), name);
        d.mkdirs();
        return d;
    }

    /** Dosya adında yalnızca güvenli karakterlere izin verir. */
    static String clean(String name) {
        return name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "");
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        in.close();
        return o.toByteArray();
    }

    /* ---------- veri ---------- */

    static JSONObject defaults() throws Exception {
        JSONArray cats = new JSONArray();
        for (String s : new String[]{"Doğalgaz", "Elektrik", "Su", "Telefon", "İnternet", "Diğer"}) cats.put(s);
        JSONObject settings = new JSONObject().put("cats", cats).put("exported", new JSONObject())
                .put("remind", true).put("reminded", "");
        return new JSONObject().put("records", new JSONArray()).put("settings", settings);
    }

    static synchronized JSONObject load(Context c) {
        try {
            File f = new File(c.getFilesDir(), "db.json");
            if (!f.exists()) return defaults();
            JSONObject db = new JSONObject(new String(readAll(new FileInputStream(f)), StandardCharsets.UTF_8));
            if (!db.has("records")) db.put("records", new JSONArray());
            if (!db.has("settings")) db.put("settings", defaults().getJSONObject("settings"));
            return db;
        } catch (Exception e) {
            try { return defaults(); } catch (Exception x) { return new JSONObject(); }
        }
    }

    static synchronized void save(Context c, JSONObject db) throws Exception {
        File tmp = new File(c.getFilesDir(), "db.json.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(db.toString().getBytes(StandardCharsets.UTF_8)); }
        if (!tmp.renameTo(new File(c.getFilesDir(), "db.json"))) throw new Exception("Kayıt yazılamadı.");
    }

    /* ---------- görseller ---------- */

    static void writeJpeg(Bitmap b, File f, int quality) throws Exception {
        try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.JPEG, quality, o); }
    }

    static Bitmap scale(Bitmap b, int maxSide) {
        int w = b.getWidth(), h = b.getHeight(), m = Math.max(w, h);
        if (m <= maxSide) return b;
        float k = maxSide / (float) m;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
    }

    /** Baytlardan görseli çözer, çok büyükse küçültür ve fotoğrafın yönünü düzeltir. */
    static Bitmap decode(byte[] data, int maxSide) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (b == null) throw new Exception("Bu dosya görsel olarak açılamadı.");
        b = scale(b, maxSide);
        int deg = 0;
        try {
            int ori = new ExifInterface(new java.io.ByteArrayInputStream(data))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
        } catch (Exception ignored) { }
        if (deg != 0) {
            Matrix m = new Matrix();
            m.postRotate(deg);
            b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        }
        return b;
    }

    static String keep(Context c, Bitmap b) throws Exception {
        String name = UUID.randomUUID().toString().replace("-", "") + ".jpg";
        writeJpeg(b, new File(cache(c, "tmp"), name), 86);
        return name;
    }

    /**
     * Paylaşılan ya da seçilen bir dosyayı (görsel ya da PDF) geçici klasöre JPEG olarak alır.
     * PDF'in her sayfası ayrı bir görsel olur.
     */
    static List<String> importUri(Context c, Uri uri) throws Exception {
        List<String> out = new ArrayList<>();
        String type = c.getContentResolver().getType(uri);
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("Dosya okunamadı.");
        byte[] data = readAll(in);
        boolean pdf = "application/pdf".equals(type)
                || (data.length > 4 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F');
        if (!pdf) {
            out.add(keep(c, decode(data, MAX_SIDE)));
            return out;
        }
        File f = new File(cache(c, "tmp"), "in.pdf");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            for (int i = 0; i < Math.min(r.getPageCount(), MAX_PDF_PAGES); i++) {
                try (PdfRenderer.Page p = r.openPage(i)) {
                    int w = 1500, h = Math.max(1, Math.round(1500f * p.getHeight() / p.getWidth()));
                    Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    new Canvas(b).drawColor(Color.WHITE);
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    out.add(keep(c, b));
                    b.recycle();
                }
            }
        } finally {
            f.delete();
        }
        return out;
    }

    /** Geçici görseli kalıcı klasöre taşır ve küçük önizlemesini üretir. */
    static void promote(Context c, String name) throws Exception {
        File src = new File(cache(c, "tmp"), clean(name));
        if (!src.exists()) throw new Exception("Görsel bulunamadı.");
        File dst = new File(dir(c, "inv"), clean(name));
        byte[] data = readAll(new FileInputStream(src));
        try (FileOutputStream o = new FileOutputStream(dst)) { o.write(data); }
        src.delete();
        Bitmap t = decode(data, THUMB_SIDE);
        writeJpeg(t, new File(dir(c, "thumb"), clean(name)), 80);
        t.recycle();
    }

    static void deleteImages(Context c, String name) {
        new File(dir(c, "inv"), clean(name)).delete();
        new File(dir(c, "thumb"), clean(name)).delete();
    }
}
