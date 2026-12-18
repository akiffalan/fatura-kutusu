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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;

/** Ay başında, geçen ayın faturaları henüz PDF yapılmadıysa bir kez hatırlatır. */
public class Remind extends JobService {
    static final int JOB_ID = 2;
    static final String CHANNEL = "hatirlatma";
    static final String[] MONTHS = {"Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran",
            "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"};

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null || js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, Remind.class))
                .setPeriodic(12L * 60 * 60 * 1000)
                .setPersisted(true)
                .build());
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
        return false;
    }

    void check() throws Exception {
        JSONObject db = Store.load(this);
        JSONObject s = db.getJSONObject("settings");
        if (!s.optBoolean("remind", true)) return;
        Calendar prev = Calendar.getInstance();
        prev.add(Calendar.MONTH, -1);
        String key = String.format(Locale.ROOT, "%04d-%02d", prev.get(Calendar.YEAR), prev.get(Calendar.MONTH) + 1);
        if (key.equals(s.optString("reminded"))) return;
        JSONObject exported = s.optJSONObject("exported");
        if (exported != null && exported.has(key)) return;
        JSONArray recs = db.getJSONArray("records");
        int count = 0;
        for (int i = 0; i < recs.length(); i++) if (key.equals(recs.getJSONObject(i).optString("month"))) count++;
        if (count == 0) return;
        s.put("reminded", key);
        Store.save(this, db);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Aylık hatırlatma", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(MONTHS[prev.get(Calendar.MONTH)] + " faturaları hazır")
                .setContentText(count + " faturayı PDF yapıp muhasebecine gönderebilirsin.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try { nm.notify(2, n); } catch (Exception ignored) { }
    }
}
