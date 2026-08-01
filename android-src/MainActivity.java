package com.feenko.svitanok;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(AlarmPlugin.class);
        super.onCreate(savedInstanceState);

        // звук має стартувати без дотику — інакше будильник німий
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().getSettings()
                    .setMediaPlaybackRequiresUserGesture(false);
        }

        // без цього дозволу сповіщення не публікується,
        // а разом з ним не спрацьовує й повноекранний сигнал
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9001);
            }
        }

        applyAlarmWindowFlags(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyAlarmWindowFlags(intent);
    }

    /**
     * Показати вікно ПОВЕРХ екрана блокування — так само, як це роблять дзвінки.
     *
     * Свідомо НЕ викликаємо requestDismissKeyguard: він показав би запит
     * PIN-коду замість сигналу. Екран блокування лишається на місці,
     * а будильник малюється над ним.
     */
    private void applyAlarmWindowFlags(Intent intent) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        boolean isAlarm = (intent != null && intent.hasExtra("alarmId"))
                || AlarmPlugin.prefs(this).getString(AlarmPlugin.K_PEND, null) != null;
        if (!isAlarm) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }
}
