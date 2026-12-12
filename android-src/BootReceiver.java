package com.feenko.svitanok;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Після перезавантаження системи всі AlarmManager-записи стираються.
 * Відновлюємо їх зі списку, який плагін зберіг у SharedPreferences.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (a == null) return;
        if (!a.equals(Intent.ACTION_BOOT_COMPLETED)
                && !a.equals("android.intent.action.QUICKBOOT_POWERON")
                && !a.equals(Intent.ACTION_MY_PACKAGE_REPLACED)) return;

        try {
            JSONArray list = new JSONArray(
                    AlarmPlugin.prefs(ctx).getString(AlarmPlugin.K_LIST, "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                long at = o.getLong("at");
                if (at > now) {
                    AlarmPlugin.schedule(ctx, o.getString("id"), at,
                            o.optString("label", "Будильник"));
                }
            }
        } catch (Exception ignored) { }

        // дрібнички теж треба перевиставити
        try { Micro.reschedule(ctx); } catch (Exception ignored) { }
    }
}
