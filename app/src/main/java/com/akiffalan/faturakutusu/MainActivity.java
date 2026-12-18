package com.akiffalan.faturakutusu;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Arayüz assets/ klasöründeki sayfadır. Bu sınıf paylaşılan görselleri alır, kamerayı ve
 * dosya seçiciyi açar, kayıtları saklar ve PDF çıktısını üretir. Uygulama internete bağlanmaz.
 */
public class MainActivity extends Activity {
    static final String HOST = "app.fatura";
    static final String AUTHORITY = "com.akiffalan.faturakutusu.files";
    static final int RC_CAMERA = 11, RC_PICK = 12, RC_SAVE = 13;

    WebView web;
    final ExecutorService pool = Executors.newSingleThreadExecutor();
    final List<String> pending = new ArrayList<>();
    File cameraFile, lastPdf;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String crash = getSharedPreferences("fk", MODE_PRIVATE).getString("crash", "");
        if (!crash.isEmpty()) {
            // Önceki açılış hatayla kapandı: hatayı göster, normal açılışı bir sonraki sefere bırak.
            getSharedPreferences("fk", MODE_PRIVATE).edit().remove("crash").apply();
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
        try { Remind.schedule(this); } catch (Exception ignored) { }
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return serve(u.getPath() == null ? "/" : u.getPath());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost());
            }
        });
        web.loadUrl("https://" + HOST + "/index.html");
        handleIntent(getIntent());
    }

    /** Sayfanın dosyalarını ve fatura görsellerini uygulamanın içinden verir; ağa çıkılmaz. */
    WebResourceResponse serve(String path) {
        try {
            InputStream in;
            String mime;
            if (path.startsWith("/inv/") || path.startsWith("/thumb/") || path.startsWith("/tmp/")) {
                String[] p = path.split("/");
                File dir = "tmp".equals(p[1]) ? Store.cache(this, "tmp") : Store.dir(this, p[1]);
                in = new FileInputStream(new File(dir, Store.clean(p[2])));
                mime = "image/jpeg";
            } else {
                String name = path.substring(1);
                in = getAssets().open(name);
                mime = name.endsWith(".js") ? "text/javascript" : name.endsWith(".css") ? "text/css"
                        : name.endsWith(".svg") ? "image/svg+xml" : "text/html";
            }
            return new WebResourceResponse(mime, mime.startsWith("image/jp") ? null : "utf-8", in);
        } catch (Exception e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    public void onBackPressed() {
        if (web == null) { super.onBackPressed(); return; }
        web.evaluateJavascript("window.onBack?window.onBack():false", v -> {
            if (!"true".equals(v)) moveTaskToBack(true);
        });
    }

    /* ---------- dosya alma: paylaşım, kamera, galeri ---------- */

    void handleIntent(Intent intent) {
        if (web == null || intent == null || intent.getAction() == null) return;
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> l = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        intent.setAction(Intent.ACTION_MAIN);
        if (!uris.isEmpty()) take(uris);
    }

    /** Dosyaları arka planda içeri alır, sonra sayfaya haber verir. */
    void take(final List<Uri> uris) {
        js("window.onBusy&&window.onBusy(true)");
        pool.execute(() -> {
            String error = "";
            for (Uri u : uris) {
                try {
                    List<String> names = Store.importUri(this, u);
                    synchronized (pending) { pending.addAll(names); }
                } catch (Throwable e) {
                    error = e.getMessage() == null ? "Dosya alınamadı." : e.getMessage();
                }
            }
            js("window.onIncoming&&window.onIncoming(" + JSONObject.quote(error) + ")");
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (web == null || resultCode != RESULT_OK) return;
        if (requestCode == RC_CAMERA && cameraFile != null && cameraFile.length() > 0) {
            List<Uri> one = new ArrayList<>();
            one.add(FileProvider.getUriForFile(this, AUTHORITY, cameraFile));
            take(one);
        } else if (requestCode == RC_PICK && data != null) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            for (int i = 0; clip != null && i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            if (uris.isEmpty() && data.getData() != null) uris.add(data.getData());
            if (!uris.isEmpty()) take(uris);
        } else if (requestCode == RC_SAVE && data != null && data.getData() != null && lastPdf != null) {
            final Uri target = data.getData();
            pool.execute(() -> {
                try (OutputStream o = getContentResolver().openOutputStream(target)) {
                    o.write(Store.readAll(new FileInputStream(lastPdf)));
                    js("window.onSaved&&window.onSaved(true)");
                } catch (Exception e) {
                    js("window.onSaved&&window.onSaved(false)");
                }
            });
        }
    }

    void js(final String code) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    String data() {
        return Store.load(this).toString();
    }

    class Bridge {
        /** Bütün kayıtlar ve ayarlar. */
        @JavascriptInterface
        public String data() {
            return MainActivity.this.data();
        }

        /** İçeri alınmış ama henüz kaydedilmemiş görsellerin adları. */
        @JavascriptInterface
        public String pending() {
            synchronized (pending) { return new JSONArray(pending).toString(); }
        }

        @JavascriptInterface
        public void discard() {
            synchronized (pending) {
                for (String n : pending) new File(Store.cache(MainActivity.this, "tmp"), Store.clean(n)).delete();
                pending.clear();
            }
        }

        /**
         * Bekleyen görselleri fatura olarak kaydeder.
         * Girdi: {files:[ad], month:"2026-12", cat, amount, note}. Dönüş: güncel veri.
         */
        @JavascriptInterface
        public String commit(String json) {
            try {
                JSONObject in = new JSONObject(json);
                JSONArray files = in.getJSONArray("files");
                JSONObject db = Store.load(MainActivity.this);
                JSONArray recs = db.getJSONArray("records");
                for (int i = 0; i < files.length(); i++) {
                    String name = Store.clean(files.getString(i));
                    Store.promote(MainActivity.this, name);
                    JSONObject r = new JSONObject();
                    r.put("id", UUID.randomUUID().toString());
                    r.put("file", name);
                    r.put("month", in.getString("month"));
                    r.put("cat", in.optString("cat", "Diğer"));
                    if (in.has("amount") && !in.isNull("amount") && files.length() == 1) r.put("amount", in.getDouble("amount"));
                    r.put("note", in.optString("note", ""));
                    r.put("addedAt", System.currentTimeMillis());
                    recs.put(r);
                    synchronized (pending) { pending.remove(name); }
                }
                Store.save(MainActivity.this, db);
                return db.toString();
            } catch (Throwable e) {
                return MainActivity.this.data();
            }
        }

        /** Bir kaydın ayını, türünü, tutarını ya da notunu değiştirir. */
        @JavascriptInterface
        public String update(String json) {
            try {
                JSONObject in = new JSONObject(json);
                JSONObject db = Store.load(MainActivity.this);
                JSONArray recs = db.getJSONArray("records");
                for (int i = 0; i < recs.length(); i++) {
                    JSONObject r = recs.getJSONObject(i);
                    if (!in.getString("id").equals(r.optString("id"))) continue;
                    r.put("month", in.optString("month", r.optString("month")));
                    r.put("cat", in.optString("cat", r.optString("cat")));
                    r.put("note", in.optString("note", ""));
                    if (in.has("amount") && !in.isNull("amount")) r.put("amount", in.getDouble("amount"));
                    else r.remove("amount");
                }
                Store.save(MainActivity.this, db);
                return db.toString();
            } catch (Exception e) {
                return MainActivity.this.data();
            }
        }

        @JavascriptInterface
        public String remove(String id) {
            try {
                JSONObject db = Store.load(MainActivity.this);
                JSONArray recs = db.getJSONArray("records"), keep = new JSONArray();
                for (int i = 0; i < recs.length(); i++) {
                    JSONObject r = recs.getJSONObject(i);
                    if (id.equals(r.optString("id"))) Store.deleteImages(MainActivity.this, r.optString("file"));
                    else keep.put(r);
                }
                db.put("records", keep);
                Store.save(MainActivity.this, db);
                return db.toString();
            } catch (Exception e) {
                return MainActivity.this.data();
            }
        }

        @JavascriptInterface
        public String setSettings(String json) {
            try {
                JSONObject db = Store.load(MainActivity.this);
                db.put("settings", new JSONObject(json));
                Store.save(MainActivity.this, db);
                return db.toString();
            } catch (Exception e) {
                return MainActivity.this.data();
            }
        }

        @JavascriptInterface
        public void camera() {
            runOnUiThread(() -> {
                try {
                    cameraFile = new File(Store.cache(MainActivity.this, "cam"), "foto.jpg");
                    cameraFile.delete();
                    Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                    Uri out = FileProvider.getUriForFile(MainActivity.this, AUTHORITY, cameraFile);
                    i.putExtra(MediaStore.EXTRA_OUTPUT, out);
                    i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    i.setClipData(ClipData.newRawUri("foto", out));
                    startActivityForResult(i, RC_CAMERA);
                } catch (Exception e) {
                    js("window.onIncoming&&window.onIncoming('Kamera açılamadı.')");
                }
            });
        }

        @JavascriptInterface
        public void pick() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startActivityForResult(i, RC_PICK);
                } catch (Exception e) {
                    js("window.onIncoming&&window.onIncoming('Dosya seçici açılamadı.')");
                }
            });
        }

        /**
         * PDF üretir. Girdi: {fileName, title, subtitle, total, rows:[{l, r, s}], pages:[{file, caption}]}.
         * Sonuç window.onExported(başarılı, sayfaSayısı ya da hata) ile bildirilir.
         */
        @JavascriptInterface
        public void exportPdf(final String json) {
            pool.execute(() -> {
                try {
                    JSONObject spec = new JSONObject(json);
                    File dir = Store.cache(MainActivity.this, "out");
                    File[] old = dir.listFiles();
                    for (int i = 0; old != null && i < old.length; i++) old[i].delete();
                    String name = spec.optString("fileName", "Faturalar").replaceAll("[\\\\/:*?\"<>|]", " ").trim();
                    File f = new File(dir, (name.isEmpty() ? "Faturalar" : name) + ".pdf");
                    int pages = Pdf.build(MainActivity.this, f, spec);
                    lastPdf = f;
                    js("window.onExported&&window.onExported(true," + pages + ")");
                } catch (Throwable e) {
                    js("window.onExported&&window.onExported(false," + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        }

        /** Son üretilen PDF'i Android'in paylaş menüsüyle paylaşır. */
        @JavascriptInterface
        public void sharePdf() {
            runOnUiThread(() -> {
                try {
                    if (lastPdf == null) return;
                    Uri u = FileProvider.getUriForFile(MainActivity.this, AUTHORITY, lastPdf);
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("application/pdf");
                    i.putExtra(Intent.EXTRA_STREAM, u);
                    i.putExtra(Intent.EXTRA_SUBJECT, lastPdf.getName().replace(".pdf", ""));
                    i.setClipData(ClipData.newRawUri("pdf", u));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Faturaları paylaş"));
                } catch (Exception ignored) { }
            });
        }

        /** Son üretilen PDF'i kullanıcının seçtiği klasöre kaydeder. */
        @JavascriptInterface
        public void savePdf() {
            runOnUiThread(() -> {
                try {
                    if (lastPdf == null) return;
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/pdf");
                    i.putExtra(Intent.EXTRA_TITLE, lastPdf.getName());
                    startActivityForResult(i, RC_SAVE);
                } catch (Exception ignored) { }
            });
        }

        /** Kaydetme gibi tamamlanan işlemlerde hafif bir titreşim. */
        @JavascriptInterface
        public void haptic() {
            runOnUiThread(() -> {
                if (web != null) web.performHapticFeedback(android.os.Build.VERSION.SDK_INT >= 30
                        ? android.view.HapticFeedbackConstants.CONFIRM : android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            });
        }

        @JavascriptInterface
        public void askNotify() {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7));
            }
        }
    }
}
