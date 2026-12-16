package com.feenko.svitanok;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

/**
 * Спрацьовує в момент будильника — навіть коли застосунок закритий,
 * а телефон спить.
 *
 * Далі два шляхи одночасно:
 *  1) сповіщення з setFullScreenIntent — єдиний легальний спосіб підняти
 *     екран поверх блокування на Android 10+;
 *  2) прямий startActivity — спрацьовує, коли екран уже увімкнений.
 */
public class AlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String id    = intent.getStringExtra("id");
        String label = intent.getStringExtra("label");
        if (id == null) return;

        // будимо процесор на час запуску екрана
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = null;
        if (pm != null) {
            wl = pm.newWakeLock(
                    PowerManager.FULL_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
                    "svitanok:ring");
            wl.acquire(60_000L);
        }

        AlarmPlugin.prefs(ctx).edit().putString(AlarmPlugin.K_PEND, id)
                .putLong(AlarmPlugin.K_PEND_AT, System.currentTimeMillis()).apply();

        Intent open = new Intent(ctx, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("alarmId", id);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent full = PendingIntent.getActivity(ctx, 4242, open, flags);

        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    AlarmPlugin.CHANNEL, "Будильник", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Сигнал будильника й таймера");
            ch.setSound(null, null);              // звук програє сам застосунок
            ch.enableVibration(false);
            ch.setBypassDnd(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }

        Notification n = new NotificationCompat.Builder(ctx, AlarmPlugin.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(label == null || label.isEmpty() ? "Будильник" : label)
                .setContentText("Торкніться, щоб відкрити")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setFullScreenIntent(full, true)
                .setContentIntent(full)
                .setOngoing(true)
                .setAutoCancel(false)
                .build();

        if (nm != null) nm.notify(id.hashCode(), n);

        try { ctx.startActivity(open); } catch (Exception ignored) { }

        // наступний раз ставимо одразу тут — ланцюжок не залежить від того, чи відкрився екран
        try { AlarmPlugin.rollNext(ctx, id); } catch (Exception ignored) { }

        AlarmPlugin.emitFired(id);

        if (wl != null && wl.isHeld()) wl.release();
    }
}
