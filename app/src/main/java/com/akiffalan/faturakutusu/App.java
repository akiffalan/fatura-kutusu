package com.akiffalan.faturakutusu;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import java.io.PrintWriter;
import java.io.StringWriter;

/** Uygulama beklenmedik biçimde kapanırsa hatayı kaydeder; bir sonraki açılışta ekranda gösterilir. */
public class App extends Application {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        final SharedPreferences prefs = base.getSharedPreferences("fk", Context.MODE_PRIVATE);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            try {
                StringWriter w = new StringWriter();
                ex.printStackTrace(new PrintWriter(w));
                String trace = w.toString();
                prefs.edit().putString("crash", trace.length() > 4000 ? trace.substring(0, 4000) : trace).commit();
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(th, ex);
        });
    }
}
