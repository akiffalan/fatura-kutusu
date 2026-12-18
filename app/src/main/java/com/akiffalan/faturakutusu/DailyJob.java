package com.akiffalan.faturakutusu;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** Günde bir kez mailleri kontrol eder ve yeni fatura bulursa bildirim gösterir. */
public class DailyJob extends JobService {
    static final int JOB_ID = 1;
    static final String CHANNEL = "fatura";

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null || js.getPendingJob(JOB_ID) != null) return;
        JobInfo info = new JobInfo.Builder(JOB_ID, new ComponentName(c, DailyJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(24L * 60 * 60 * 1000)
                .setPersisted(true)
                .build();
        js.schedule(info);
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(() -> {
            try { check(); } catch (Exception ignored) { }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    void check() throws Exception {
        SharedPreferences p = Ms.p(this);
        JSONObject cfg = new JSONObject(p.getString("cfg", "{}"));
        if (!cfg.optBoolean("onboarded") || Ms.loadAccounts(this).length() == 0) return;
        Calendar now = Calendar.getInstance();
        int y = now.get(Calendar.YEAR), m = now.get(Calendar.MONTH);
        JSONObject res = Ms.scan(this, cfg, y, m);
        if (!res.optBoolean("any")) return;
        JSONArray items = res.getJSONArray("items");
        String key = String.format(java.util.Locale.ROOT, "%04d-%02d", y, m + 1);
        JSONObject cache = new JSONObject();
        cache.put("at", System.currentTimeMillis());
        cache.put("items", items);
        Set<String> seen = new HashSet<>(p.getStringSet("seen", new HashSet<String>()));
        Set<String> hidden = new HashSet<>();
        JSONArray h = cfg.optJSONArray("hidden");
        for (int i = 0; h != null && i < h.length(); i++) hidden.add(h.optString(i));
        Set<String> fresh = new LinkedHashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.getJSONObject(i);
            String id = it.optString("id");
            if (seen.contains(id)) continue;
            seen.add(id);
            if (hidden.contains(id)) continue;
            String type = Ms.classify(cfg, it);
            if (type != null && !type.isEmpty()) fresh.add(type);
        }
        p.edit().putString("bg_" + key, cache.toString()).putStringSet("seen", seen).apply();
        if (!fresh.isEmpty()) notifyNew(fresh);
    }

    void notifyNew(Set<String> types) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Yeni faturalar", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        StringBuilder sb = new StringBuilder();
        for (String t : types) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(t);
        }
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Yeni fatura geldi")
                .setContentText(sb.toString())
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try { nm.notify(1, n); } catch (Exception ignored) { }
    }
}
