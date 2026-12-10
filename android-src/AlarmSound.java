package com.feenko.svitanok;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Відтворення сигналу через системний канал «Будильник» (STREAM_ALARM).
 *
 * Чому не веб-звук: WebView грає через гучність мультимедіа, тож прикручена
 * ввечері музика робила будильник тихим або німим. Канал будильника від
 * мультимедіа не залежить, грає в беззвучному режимі й з динаміка телефона.
 *
 * На час сигналу гучність каналу ставиться такою, як задано в самому
 * будильнику, а після сигналу повертається попередня.
 *
 * Усі дії з плеєром — на головному потоці, щоб не було гонок.
 */
public final class AlarmSound {

    private static final Handler H = new Handler(Looper.getMainLooper());

    private static MediaPlayer player;
    private static int savedVolume = -1;
    private static AudioFocusRequest focus;
    private static Runnable fadeStep;
    private static Runnable capStop;

    private AlarmSound() { }

    static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "sounds");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Ключ — лише безпечні символи, щоб не вийти за межі папки. */
    static File file(Context ctx, String key) {
        return new File(dir(ctx), key.replaceAll("[^A-Za-z0-9_\\-]", "_"));
    }

    static boolean has(Context ctx, String key) {
        File f = file(ctx, key);
        return f.exists() && f.length() > 0;
    }

    static void save(Context ctx, String key, String base64) throws Exception {
        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
        File tmp = new File(dir(ctx), "tmp_" + System.nanoTime());
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
        }
        File dst = file(ctx, key);
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) throw new Exception("rename failed");
    }

    /** Видаляє файли, яких немає в списку потрібних. */
    static void prune(Context ctx, java.util.Set<String> keep) {
        File[] all = dir(ctx).listFiles();
        if (all == null) return;
        for (File f : all) if (!keep.contains(f.getName())) f.delete();
    }

    public interface Done { void run(boolean ok); }

    /**
     * @param volume   0–100, гучність каналу будильника на час сигналу
     * @param fadeSecs якщо > 0 — плавне наростання за стільки секунд
     * @param capSecs  запобіжник: сигнал вимкнеться сам, навіть якщо веб-частина зависла
     */
    static void play(Context ctx, String key, int volume, double fadeSecs, int capSecs, Done done) {
        final Context app = ctx.getApplicationContext();
        H.post(() -> {
            stopNow(app);
            File f = file(app, key);
            if (!f.exists()) { done.run(false); return; }

            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();

            if (am != null) {
                try {
                    savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                    int target = Math.max(1, Math.round(Math.max(0, Math.min(100, volume)) / 100f * max));
                    am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0);
                } catch (Exception e) {
                    savedVolume = -1;
                }
                try {
                    // музика й відео стають на паузу, поки дзвонить
                    focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                            .setAudioAttributes(attrs)
                            .build();
                    am.requestAudioFocus(focus);
                } catch (Exception e) {
                    focus = null;
                }
            }

            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(attrs);
                mp.setDataSource(f.getAbsolutePath());
                mp.setLooping(true);
                mp.prepare();
                player = mp;

                if (fadeSecs > 0) {
                    final long start = System.currentTimeMillis();
                    final double total = fadeSecs * 1000.0;
                    mp.setVolume(0.05f, 0.05f);
                    fadeStep = new Runnable() {
                        @Override public void run() {
                            if (player == null) return;
                            float k = (float) Math.min(1.0, (System.currentTimeMillis() - start) / total);
                            float v = 0.05f + 0.95f * k * k;
                            try { player.setVolume(v, v); } catch (Exception ignored) { }
                            if (k < 1f) H.postDelayed(this, 200);
                        }
                    };
                    H.postDelayed(fadeStep, 200);
                }

                mp.start();

                if (capSecs > 0) {
                    capStop = () -> stopNow(app);
                    H.postDelayed(capStop, capSecs * 1000L);
                }
                done.run(true);
            } catch (Exception e) {
                stopNow(app);
                done.run(false);
            }
        });
    }

    static void stop(Context ctx) {
        final Context app = ctx.getApplicationContext();
        H.post(() -> stopNow(app));
    }

    private static void stopNow(Context app) {
        if (fadeStep != null) { H.removeCallbacks(fadeStep); fadeStep = null; }
        if (capStop != null)  { H.removeCallbacks(capStop);  capStop = null; }
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            if (savedVolume >= 0) {
                try { am.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0); }
                catch (Exception ignored) { }
            }
            if (focus != null) {
                try { am.abandonAudioFocusRequest(focus); } catch (Exception ignored) { }
            }
        }
        savedVolume = -1;
        focus = null;
    }
}
