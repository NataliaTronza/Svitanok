package com.feenko.svitanok;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Дрібнички: маленькі справи до 5 хвилин, що випадково приходять протягом дня.
 *
 * Веб-частина передає налаштування й список завдань (config). Тут, на боці Android,
 * щодня складається план: N випадкових моментів у вікні «з — до», по одному в кожному
 * рівному відрізку дня (так вони не злипаються). На кожен момент ставиться будильник
 * AlarmManager — застосунок при цьому не працює і батарею не їсть.
 * Коли момент настає, MicroReceiver показує сповіщення з кнопками «Зроблено» і «Пропустити».
 * На кожну дрібничку є 15 хвилин: потім сповіщення зникає, а дрібничка вважається минулою
 * (стан "miss") — відкласти її на потім не вийде.
 * Минулі дні складаються в історію, яку веб-частина забирає при відкритті.
 */
public final class Micro {

    static final String K_CFG = "micro_cfg", K_PLAN = "micro_plan", K_HIST = "micro_hist",
            K_OPEN = "micro_open", K_RECENT = "micro_recent";
    static final String CHANNEL = "svitanok_micro2";   // v2: спливає зверху, щоб не проґавити за 15 хв
    static final String A_FIRE = "com.feenko.svitanok.MICRO_FIRE";
    static final String A_DONE = "com.feenko.svitanok.MICRO_DONE";
    static final String A_SKIP = "com.feenko.svitanok.MICRO_SKIP";
    static final String A_PLAN = "com.feenko.svitanok.MICRO_PLAN";
    /** Скільки живе дрібничка після сповіщення. */
    static final long WIN = 15 * 60_000L;
    static final int MAXN = 14, RC_FIRE = 7000, RC_DONE = 7100, RC_SKIP = 7200, RC_OPEN = 7300, RC_PLAN = 7999;

    private Micro() { }

    static SharedPreferences prefs(Context c) { return AlarmPlugin.prefs(c); }

    static String day(long ms) { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms)); }

    static JSONObject cfg(Context c) {
        try { return new JSONObject(prefs(c).getString(K_CFG, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    /** Початок дня + хвилини. */
    static long at(long dayMs, int minutes) {
        Calendar k = Calendar.getInstance(); k.setTimeInMillis(dayMs);
        k.set(Calendar.HOUR_OF_DAY, 0); k.set(Calendar.MINUTE, 0); k.set(Calendar.SECOND, 0); k.set(Calendar.MILLISECOND, 0);
        return k.getTimeInMillis() + minutes * 60_000L;
    }

    /** Ключ налаштувань, від яких залежить план (вкл., кількість, вікно, набір завдань). */
    static String sig(JSONObject cfg) {
        StringBuilder s = new StringBuilder();
        s.append(cfg.optBoolean("on", true)).append('|').append(cfg.optInt("per", 4)).append('|')
                .append(cfg.optInt("from", 540)).append('|').append(cfg.optInt("to", 1260)).append('|');
        JSONArray t = cfg.optJSONArray("tasks");
        if (t != null) for (int i = 0; i < t.length(); i++) s.append(t.optJSONObject(i).optString("id")).append(',');
        return s.toString();
    }

    // ------------------------------------------------------------------ план

    /** Сьогоднішній план; якщо настав новий день — старий іде в історію, складається новий. */
    static synchronized JSONObject plan(Context c) {
        long now = System.currentTimeMillis();
        String today = day(now);
        JSONObject p;
        try { p = new JSONObject(prefs(c).getString(K_PLAN, "{}")); } catch (Exception e) { p = new JSONObject(); }
        if (!today.equals(p.optString("date"))) {
            if (p.has("date")) { sweep(c, p); pushHist(c, p); }
            p = new JSONObject();
            try {
                p.put("date", today); p.put("items", new JSONArray());
                JSONObject cfg = cfg(c);
                p.put("sig", sig(cfg));
                if (cfg.optBoolean("on", true)) fill(c, p, cfg, Math.max(now + 60_000L, at(now, cfg.optInt("from", 540))), cfg.optInt("per", 4));
            } catch (Exception ignored) { }
            save(c, p);
        }
        if (sweep(c, p)) save(c, p);
        return p;
    }

    static boolean live(JSONObject it, long now) {
        return "sent".equals(it.optString("st")) && now - it.optLong("sentAt", it.optLong("at")) < WIN;
    }

    /** Дрібнички, чиї 15 хвилин минули, стають «минулими», а їхні сповіщення зникають. */
    static boolean sweep(Context c, JSONObject p) {
        JSONArray items = p.optJSONArray("items");
        if (items == null) return false;
        long now = System.currentTimeMillis();
        boolean ch = false;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null || !"sent".equals(it.optString("st")) || live(it, now)) continue;
            try { it.put("st", "miss"); } catch (Exception ignored) { }
            if (nm != null) nm.cancel(RC_FIRE + i);
            ch = true;
        }
        return ch;
    }

    static void save(Context c, JSONObject p) { prefs(c).edit().putString(K_PLAN, p.toString()).apply(); }

    static void pushHist(Context c, JSONObject p) {
        try {
            JSONArray h = new JSONArray(prefs(c).getString(K_HIST, "[]"));
            h.put(p);
            while (h.length() > 60) h.remove(0);
            prefs(c).edit().putString(K_HIST, h.toString()).apply();
        } catch (Exception ignored) { }
    }

    /**
     * Додає count моментів від start до кінця вікна: вікно ділиться на рівні відрізки,
     * у кожному — випадкова хвилина (з невеликими полями, щоб сусідні не злипались).
     */
    static void fill(Context c, JSONObject p, JSONObject cfg, long start, int count) throws Exception {
        JSONArray items = p.getJSONArray("items");
        long dayMs = at(System.currentTimeMillis(), 0);
        long from = Math.max(start, at(dayMs, cfg.optInt("from", 540)));
        long to = at(dayMs, cfg.optInt("to", 1260));
        if (count <= 0 || to - from < 60_000L) return;
        Random r = new Random();
        List<JSONObject> picks = pick(c, cfg, p, count);
        long slot = (to - from) / count;
        for (int i = 0; i < picks.size(); i++) {
            long a = from + i * slot + (long) (slot * (0.1 + 0.8 * r.nextDouble()));
            JSONObject t = picks.get(i), it = new JSONObject();
            it.put("id", t.optString("id")); it.put("t", t.optString("t")); it.put("e", t.optString("e"));
            it.put("at", a); it.put("st", "plan");
            items.put(it);
        }
    }

    /** Випадкові завдання без повторів у межах дня; недавні (останні два дні) — в останню чергу. */
    static List<JSONObject> pick(Context c, JSONObject cfg, JSONObject p, int count) {
        JSONArray tasks = cfg.optJSONArray("tasks");
        List<JSONObject> fresh = new ArrayList<>(), stale = new ArrayList<>();
        Set<String> used = new HashSet<>(), recent = new HashSet<>();
        JSONArray items = p.optJSONArray("items");
        if (items != null) for (int i = 0; i < items.length(); i++) used.add(items.optJSONObject(i).optString("id"));
        try {
            JSONArray rc = new JSONArray(prefs(c).getString(K_RECENT, "[]"));
            for (int i = 0; i < rc.length(); i++) recent.add(rc.optString(i));
        } catch (Exception ignored) { }
        if (tasks != null) for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t == null || used.contains(t.optString("id"))) continue;
            (recent.contains(t.optString("id")) ? stale : fresh).add(t);
        }
        Collections.shuffle(fresh); Collections.shuffle(stale);
        List<JSONObject> out = new ArrayList<>(fresh); out.addAll(stale);
        while (out.size() > count) out.remove(out.size() - 1);
        try {   // запам'ятати, що вже було
            JSONArray rc = new JSONArray(prefs(c).getString(K_RECENT, "[]"));
            for (JSONObject t : out) rc.put(t.optString("id"));
            int keep = Math.max(4, cfg.optInt("per", 4) * 2);
            while (rc.length() > keep) rc.remove(0);
            prefs(c).edit().putString(K_RECENT, rc.toString()).apply();
        } catch (Exception ignored) { }
        return out;
    }

    /** Нові налаштування: якщо змінилось щось важливе — майбутні моменти складаються заново. */
    static synchronized void config(Context c, JSONObject cfg) {
        prefs(c).edit().putString(K_CFG, cfg.toString()).apply();
        JSONObject p = plan(c);
        try {
            String s = sig(cfg);
            if (!s.equals(p.optString("sig"))) {
                JSONArray items = p.getJSONArray("items"), keep = new JSONArray();
                long now = System.currentTimeMillis();
                int arrived = 0;
                for (int i = 0; i < items.length(); i++) {
                    JSONObject it = items.getJSONObject(i);
                    if (!"plan".equals(it.optString("st")) || it.optLong("at") <= now) { keep.put(it); if (!it.optBoolean("x")) arrived++; }
                }
                p.put("items", keep); p.put("sig", s);
                if (cfg.optBoolean("on", true)) fill(c, p, cfg, now + 60_000L, cfg.optInt("per", 4) - arrived);
                save(c, p);
            }
        } catch (Exception ignored) { }
        reschedule(c);
    }

    /** Перевиставити будильники на сьогоднішні моменти й на складання плану завтра. */
    static synchronized void reschedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int i = 0; i < MAXN; i++) { PendingIntent old = pi(c, A_FIRE, RC_FIRE + i, i, PendingIntent.FLAG_NO_CREATE); if (old != null) am.cancel(old); }
        JSONObject p = plan(c), cfg = cfg(c);
        long now = System.currentTimeMillis();
        JSONArray items = p.optJSONArray("items");
        if (items != null && cfg.optBoolean("on", true)) for (int i = 0; i < items.length() && i < MAXN; i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null || !"plan".equals(it.optString("st"))) continue;
            long a = it.optLong("at");
            if (a <= now) {                                         // пропущені, поки телефон був вимкнений
                if (now - a < WIN) fire(c, i);                       // свіжі — сповіщенням, з повними 15 хв
                else silentMiss(c, i);                               // давні — вже минули
                continue;
            }
            setAlarm(am, a, pi(c, A_FIRE, RC_FIRE + i, i, 0));
        }
        // завтра: скласти план за хвилину до початку вікна (або одразу після півночі)
        long tomorrow = at(now, 0) + 24 * 3600_000L;
        setAlarm(am, tomorrow + Math.max(1, cfg.optInt("from", 540) - 1) * 60_000L, pi(c, A_PLAN, RC_PLAN, -1, 0));
    }

    static void setAlarm(AlarmManager am, long at, PendingIntent pi) {
        if (pi == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {     // без дозволу на точні — нехай трохи неточно, зате прийде
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.set(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static PendingIntent pi(Context c, String action, int rc, int idx, int extra) {
        Intent i = new Intent(c, MicroReceiver.class).setAction(action).putExtra("i", idx);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | extra;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) f |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, rc, i, f);
    }

    // ------------------------------------------------------------------ події

    /** Настав момент: показати сповіщення. */
    static synchronized void fire(Context c, int idx) {
        JSONObject p = plan(c);
        try {
            JSONObject it = p.getJSONArray("items").getJSONObject(idx);
            if (!"plan".equals(it.optString("st"))) return;
            it.put("st", "sent"); it.put("sentAt", System.currentTimeMillis());
            save(c, p);
            post(c, it, idx);
            AlarmPlugin.emitMicro();
        } catch (Exception ignored) { }
    }

    static synchronized void silentMiss(Context c, int idx) {
        JSONObject p = plan(c);
        try {
            JSONObject it = p.getJSONArray("items").getJSONObject(idx);
            if (!"plan".equals(it.optString("st"))) return;
            it.put("st", "miss"); it.put("sentAt", it.optLong("at")); save(c, p);
        } catch (Exception ignored) { }
    }

    /** «Зроблено» / «Пропустити» — зі сповіщення або із застосунку. */
    static synchronized boolean mark(Context c, String id, String st) {
        JSONObject p = plan(c);
        try {
            JSONArray items = p.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                if (!id.equals(it.optString("id"))) continue;
                long now = System.currentTimeMillis();
                String cur = it.optString("st");
                boolean inTime = now - it.optLong("sentAt", it.optLong("at")) < WIN;
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                boolean ok;
                if ("done".equals(st) || "skip".equals(st)) ok = "sent".equals(cur) && inTime;   // лише поки жива
                else if ("sent".equals(st)) ok = "done".equals(cur) && inTime;                  // скасувати — теж у межах 15 хв
                else ok = false;
                if (ok) {
                    it.put("st", st);
                    if ("done".equals(st)) it.put("doneAt", now); else it.remove("doneAt");
                    if (nm != null && !"sent".equals(st)) nm.cancel(RC_FIRE + i);
                } else if ("sent".equals(cur) && !inTime) {
                    it.put("st", "miss");
                    if (nm != null) nm.cancel(RC_FIRE + i);
                }
                save(c, p);
                return ok;
            }
        } catch (Exception ignored) { }
        return false;
    }

    /** «Хочу ще одну» — випадкова справа просто зараз, без сповіщення. */
    static synchronized JSONObject extra(Context c) {
        JSONObject p = plan(c), cfg = cfg(c);
        try {
            List<JSONObject> l = pick(c, cfg, p, 1);
            if (l.isEmpty()) return null;
            JSONObject t = l.get(0), it = new JSONObject();
            it.put("id", t.optString("id")); it.put("t", t.optString("t")); it.put("e", t.optString("e"));
            it.put("at", System.currentTimeMillis()); it.put("sentAt", System.currentTimeMillis());
            it.put("st", "sent"); it.put("x", true);
            p.getJSONArray("items").put(it); save(c, p);
            return it;
        } catch (Exception e) { return null; }
    }

    static void channel(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        try { nm.deleteNotificationChannel("svitanok_micro"); } catch (Exception ignored) { }
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Дрібнички", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Маленькі справи від грибочка протягом дня");
        nm.createNotificationChannel(ch);
    }

    static void post(Context c, JSONObject it, int idx) {
        channel(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("micro", true);
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) f |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent tap = PendingIntent.getActivity(c, RC_OPEN + idx, open, f);
        String e = it.optString("e"), t = it.optString("t");
        long end = it.optLong("sentAt", System.currentTimeMillis()) + WIN;
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle((e.isEmpty() ? "" : e + " ") + "Дрібничка від грибочка")
                .setContentText(t)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(t))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setTimeoutAfter(Math.max(1000L, end - System.currentTimeMillis()))   // через 15 хв зникне само
                .setWhen(end).setShowWhen(true).setUsesChronometer(true)                // відлік до кінця
                .addAction(0, "Зроблено ✓", pi(c, A_DONE, RC_DONE + idx, idx, 0))
                .addAction(0, "Пропустити", pi(c, A_SKIP, RC_SKIP + idx, idx, 0));
        b.getExtras().putBoolean("android.chronometerCountDown", true);
        nm.notify(RC_FIRE + idx, b.build());
    }
}
