package com.feenko.svitanok;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

/** Будильники дрібничок і кнопки в їхніх сповіщеннях. */
public class MicroReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        if (a == null) return;
        int idx = intent.getIntExtra("i", -1);
        switch (a) {
            case Micro.A_FIRE:
                if (idx >= 0) Micro.fire(c, idx);
                break;
            case Micro.A_DONE:
            case Micro.A_SKIP:
                try {
                    JSONObject it = Micro.plan(c).getJSONArray("items").getJSONObject(idx);
                    Micro.mark(c, it.optString("id"), Micro.A_DONE.equals(a) ? "done" : "skip");
                } catch (Exception ignored) { }
                AlarmPlugin.emitMicro();
                break;
            case Micro.A_PLAN:
                Micro.plan(c);          // новий день → новий план
                Micro.reschedule(c);
                AlarmPlugin.emitMicro();
                break;
        }
    }
}
