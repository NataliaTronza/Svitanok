package com.feenko.svitanok;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Міст між веб-частиною і системним будильником Android.
 *
 * Веб надсилає повний список активних будильників (scheduleAll) щоразу,
 * коли щось змінюється. Плагін скасовує старі й реєструє нові через
 * AlarmManager.setAlarmClock — це єдиний режим, який гарантовано
 * пробиває Doze і показує іконку будильника в статусбарі.
 */
@CapacitorPlugin(name = "SvitanokAlarm")
public class AlarmPlugin extends Plugin {

    public static final String PREFS   = "svitanok";
    public static final String K_LIST  = "scheduled";
    public static final String K_PEND  = "pending";
    public static final String K_PEND_AT = "pending_at";
    public static final String CHANNEL = "svitanok_alarm_v2";

    private static AlarmPlugin instance;

    @Override
    public void load() {
        instance = this;
    }

    /** Дрібнички змінились (прийшла нова, відмітили в сповіщенні) — сказати веб-частині. */
    public static void emitMicro() {
        if (instance == null) return;
        instance.notifyListeners("microChanged", new JSObject(), true);
    }

    /** Викликається з AlarmReceiver, коли застосунок уже живий. */
    public static void emitFired(String id) {
        if (instance == null) return;
        JSObject o = new JSObject();
        o.put("id", id);
        instance.notifyListeners("alarmFired", o, true);
    }

    // ---------------------------------------------------------------- дрібнички

    /** Налаштування й список завдань від веб-частини. */
    @PluginMethod
    public void microConfig(PluginCall call) {
        JSObject cfg = call.getObject("cfg");
        if (cfg != null) Micro.config(getContext(), cfg);
        call.resolve(microStateObj(false));
    }

    /** План на сьогодні + історія минулих днів (забирається один раз) + чи відкрили зі сповіщення. */
    @PluginMethod
    public void microState(PluginCall call) {
        call.resolve(microStateObj(true));
    }

    private JSObject microStateObj(boolean take) {
        Context ctx = getContext();
        JSObject ret = new JSObject();
        try {
            ret.put("today", new JSObject(Micro.plan(ctx).toString()));
            if (take) {
                ret.put("hist", new JSArray(prefs(ctx).getString(Micro.K_HIST, "[]")));
                ret.put("open", prefs(ctx).getBoolean(Micro.K_OPEN, false));
                prefs(ctx).edit().putString(Micro.K_HIST, "[]").putBoolean(Micro.K_OPEN, false).apply();
            }
        } catch (Exception ignored) { }
        return ret;
    }

    @PluginMethod
    public void microMark(PluginCall call) {
        String id = call.getString("id"), st = call.getString("st", "done");
        boolean ok = id != null && Micro.mark(getContext(), id, st);
        JSObject ret = microStateObj(false); ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void microExtra(PluginCall call) {
        Micro.extra(getContext());
        call.resolve(microStateObj(false));
    }

    // ---------------------------------------------------------------- методи

    @PluginMethod
    public void scheduleAll(PluginCall call) {
        Context ctx = getContext();
        JSArray arr = call.getArray("alarms");
        cancelStored(ctx);

        JSONArray keep = new JSONArray();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                try {
                    JSONObject a = arr.getJSONObject(i);
                    String id   = a.getString("id");
                    long   at   = a.getLong("at");
                    String lbl  = a.optString("label", "Будильник");
                    if (at <= System.currentTimeMillis()) continue;
                    schedule(ctx, id, at, lbl);
                    JSONObject k = new JSONObject();
                    k.put("id", id); k.put("at", at); k.put("label", lbl);
                    JSONObject rep = a.optJSONObject("rep");
                    if (rep != null) k.put("rep", rep);       // щоб Android сам знав наступний раз
                    keep.put(k);
                } catch (Exception ignored) { }
            }
        }
        prefs(ctx).edit().putString(K_LIST, keep.toString()).apply();

        JSObject ret = new JSObject();
        ret.put("count", keep.length());
        ret.put("exact", canScheduleExact(ctx));
        putSysNext(ctx, ret);
        call.resolve(ret);
    }

    /** Що система вважає наступним будильником (і чи він наш) — для перевірки в налаштуваннях. */
    static void putSysNext(Context ctx, JSObject ret) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            AlarmManager.AlarmClockInfo n = am == null ? null : am.getNextAlarmClock();
            if (n == null) return;
            ret.put("sysNext", n.getTriggerTime());
            PendingIntent sh = n.getShowIntent();
            ret.put("sysOurs", sh != null && ctx.getPackageName().equals(sh.getCreatorPackage()));
        } catch (Exception ignored) { }
    }

    /**
     * Наступний раз для повторюваного будильника — рахує сам Android, без веб-частини.
     * Дні як у JS: 0 — неділя … 6 — субота. Порожній список — щодня.
     */
    static long nextOccur(JSONObject a, long from) {
        JSONObject r = a.optJSONObject("rep");
        if (r == null) return 0;
        int h = r.optInt("h", -1), m = r.optInt("m", 0);
        if (h < 0) return 0;
        boolean[] ok = new boolean[7];
        boolean any = false;
        JSONArray d = r.optJSONArray("days");
        if (d != null) for (int i = 0; i < d.length(); i++) {
            int x = d.optInt(i, -1);
            if (x >= 0 && x < 7) { ok[x] = true; any = true; }
        }
        if (!any) java.util.Arrays.fill(ok, true);
        for (int i = 0; i < 8; i++) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(from);
            c.add(java.util.Calendar.DAY_OF_MONTH, i);
            c.set(java.util.Calendar.HOUR_OF_DAY, h);
            c.set(java.util.Calendar.MINUTE, m);
            c.set(java.util.Calendar.SECOND, 0);
            c.set(java.util.Calendar.MILLISECOND, 0);
            int dow = c.get(java.util.Calendar.DAY_OF_WEEK) - 1;
            if (c.getTimeInMillis() > from && ok[dow]) return c.getTimeInMillis();
        }
        return 0;
    }

    /**
     * Будильник щойно спрацював: одразу ставимо наступний раз, не чекаючи веб-частини.
     * Так ланцюжок не обривається, навіть якщо екран дзвінка не відкрився.
     */
    static synchronized void rollNext(Context ctx, String id) {
        if (id == null || id.startsWith("__")) return;
        try {
            JSONArray list = new JSONArray(prefs(ctx).getString(K_LIST, "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                if (!id.equals(o.optString("id"))) continue;
                long nx = nextOccur(o, Math.max(now, o.optLong("at")));
                if (nx > 0) { schedule(ctx, id, nx, o.optString("label", "Будильник")); o.put("at", nx); }
            }
            prefs(ctx).edit().putString(K_LIST, list.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Після перезавантаження: майбутні — як були, минулі повторювані — на наступний раз. */
    static synchronized void restoreAll(Context ctx) {
        try {
            JSONArray list = new JSONArray(prefs(ctx).getString(K_LIST, "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                long at = o.getLong("at");
                if (at <= now) { at = nextOccur(o, now); if (at <= 0) continue; o.put("at", at); }
                schedule(ctx, o.getString("id"), at, o.optString("label", "Будильник"));
            }
            prefs(ctx).edit().putString(K_LIST, list.toString()).apply();
        } catch (Exception ignored) { }
    }

    @PluginMethod
    public void cancelAll(PluginCall call) {
        Context ctx = getContext();
        cancelStored(ctx);
        prefs(ctx).edit().putString(K_LIST, "[]").apply();
        call.resolve();
    }

    /** Який будильник щойно спрацював, поки застосунок був закритий. */
    @PluginMethod
    public void getPending(PluginCall call) {
        SharedPreferences p = prefs(getContext());
        String id = p.getString(K_PEND, null);
        JSObject ret = new JSObject();
        if (id != null) { ret.put("id", id); ret.put("at", p.getLong(K_PEND_AT, 0)); }
        call.resolve(ret);
    }

    /** Веб викликає після того, як показав екран дзвінка. */
    @PluginMethod
    public void clearPending(PluginCall call) {
        Context ctx = getContext();
        prefs(ctx).edit().remove(K_PEND).remove(K_PEND_AT).apply();
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        // прибираємо лише сповіщення будильника — дрібнички лишаються
        if (nm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    for (android.service.notification.StatusBarNotification s : nm.getActiveNotifications())
                        if (CHANNEL.equals(s.getNotification().getChannelId())) nm.cancel(s.getTag(), s.getId());
                } catch (Exception e) { nm.cancelAll(); }
            } else nm.cancelAll();
        }
        call.resolve();
    }

    // ------------------------------------------------ звук через канал «Будильник»

    /** Чи вже лежить підготовлений файл звуку. */
    @PluginMethod
    public void hasSound(PluginCall call) {
        String key = call.getString("key");
        JSObject ret = new JSObject();
        ret.put("ok", key != null && AlarmSound.has(getContext(), key));
        call.resolve(ret);
    }

    /** Зберігає звук (base64) у файл застосунку. */
    @PluginMethod
    public void saveSound(PluginCall call) {
        String key = call.getString("key");
        String data = call.getString("data");
        if (key == null || data == null) { call.reject("key/data"); return; }
        try {
            AlarmSound.save(getContext(), key, data);
            call.resolve();
        } catch (Exception e) {
            call.reject("save: " + e.getMessage());
        }
    }

    /** Прибирає файли звуків, які вже ніде не використовуються. */
    @PluginMethod
    public void pruneSounds(PluginCall call) {
        java.util.Set<String> keep = new java.util.HashSet<>();
        JSArray arr = call.getArray("keep");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                try { keep.add(AlarmSound.file(getContext(), arr.getString(i)).getName()); }
                catch (Exception ignored) { }
            }
        }
        AlarmSound.prune(getContext(), keep);
        call.resolve();
    }

    @PluginMethod
    public void playAlarm(PluginCall call) {
        String key = call.getString("key");
        if (key == null) { call.reject("key"); return; }
        int volume = call.getInt("volume", 80);
        double fade = call.getDouble("fade", 0.0);
        int cap = call.getInt("cap", 0);
        AlarmSound.play(getContext(), key, volume, fade, cap, ok -> {
            JSObject ret = new JSObject();
            ret.put("ok", ok);
            call.resolve(ret);
        });
    }

    @PluginMethod
    public void stopAlarm(PluginCall call) {
        AlarmSound.stop(getContext());
        call.resolve();
    }

    /** Веб викликає, коли сигнал вимкнули або відклали. */
    @PluginMethod
    public void releaseWindow(PluginCall call) {
        final android.app.Activity act = getActivity();
        if (act instanceof MainActivity) {
            act.runOnUiThread(() -> ((MainActivity) act).releaseAlarmWindow());
        }
        call.resolve();
    }

    /** Повний стан усіх дозволів, від яких залежить повноекранний сигнал. */
    @PluginMethod
    public void ensurePermissions(PluginCall call) {
        Context ctx = getContext();
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);

        boolean notif = nm == null || nm.areNotificationsEnabled();
        boolean fsi   = true;
        if (Build.VERSION.SDK_INT >= 34 && nm != null) fsi = nm.canUseFullScreenIntent();

        boolean overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(ctx);

        JSObject ret = new JSObject();
        ret.put("exact", canScheduleExact(ctx));
        ret.put("notifications", notif);
        ret.put("fullScreen", fsi);
        ret.put("overlay", overlay);
        putSysNext(ctx, ret);
        call.resolve(ret);
    }

    /** Android 14+: окремий дозвіл «Сповіщення на весь екран». */
    @PluginMethod
    public void openFullScreenSettings(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 34) {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } else {
            openNotificationSettings(call);
            return;
        }
        call.resolve();
    }

    /** «Показ поверх інших застосунків» — резервний шлях запуску екрана. */
    @PluginMethod
    public void openOverlaySettings(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        }
        call.resolve();
    }

    /** Тестовий сигнал через N секунд — щоб перевірити з вимкненим екраном. */
    @PluginMethod
    public void scheduleTest(PluginCall call) {
        int secs = call.getInt("seconds", 15);
        long at = System.currentTimeMillis() + secs * 1000L;
        schedule(getContext(), "__test", at, "Перевірка сигналу");
        call.resolve();
    }

    @PluginMethod
    public void openNotificationSettings(PluginCall call) {
        Context ctx = getContext();
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
        call.resolve();
    }

    /** Відкриває системний екран «Будильники та нагадування». */
    @PluginMethod
    public void openExactAlarmSettings(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        }
        call.resolve();
    }

    /** Відкриває налаштування батареї — щоб зняти обмеження на фон. */
    @PluginMethod
    public void openBatterySettings(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getContext().getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        call.resolve();
    }

    // ---------------------------------------------------------------- службове

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean canScheduleExact(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return am.canScheduleExactAlarms();
        return true;
    }

    static PendingIntent firePI(Context ctx, String id, String label) {
        Intent i = new Intent(ctx, AlarmReceiver.class)
                .setAction("com.feenko.svitanok.FIRE")
                .putExtra("id", id)
                .putExtra("label", label);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, id.hashCode(), i, flags);
    }

    /** Реєструє один будильник. Публічний — ним же користується BootReceiver. */
    public static void schedule(Context ctx, String id, long at, String label) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent open = new Intent(ctx, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent show = PendingIntent.getActivity(ctx, id.hashCode() + 7, open, flags);

        PendingIntent fire = firePI(ctx, id, label);
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), fire);
        } catch (SecurityException e) {
            // немає дозволу на точні будильники — ставимо приблизний, краще ніж нічого
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, fire);
            }
        }
    }

    private static void cancelStored(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            JSONArray old = new JSONArray(prefs(ctx).getString(K_LIST, "[]"));
            for (int i = 0; i < old.length(); i++) {
                JSONObject a = old.getJSONObject(i);
                am.cancel(firePI(ctx, a.getString("id"), a.optString("label", "")));
            }
        } catch (Exception ignored) { }
    }
}
