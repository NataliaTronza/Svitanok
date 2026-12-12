package com.feenko.svitanok;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.Context;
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
        markMicroOpen(getIntent());
    }

    /** Відкрили натиском на дрібничку — веб-частина покаже екран дрібничок. */
    private void markMicroOpen(Intent intent) {
        if (intent != null && intent.getBooleanExtra("micro", false)) {
            AlarmPlugin.prefs(this).edit().putBoolean(Micro.K_OPEN, true).apply();
            intent.removeExtra("micro");
            AlarmPlugin.emitMicro();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyAlarmWindowFlags(intent);
        markMicroOpen(intent);
    }

    /**
     * Показати вікно ПОВЕРХ екрана блокування — так само, як це роблять дзвінки.
     *
     * Свідомо НЕ викликаємо requestDismissKeyguard: він показав би запит
     * PIN-коду замість сигналу. Екран блокування лишається на місці,
     * а будильник малюється над ним.
     */
    private void applyAlarmWindowFlags(Intent intent) {
        // Старий intent зі списку недавніх НЕ рахується: Android віддає його повторно,
        // і без цієї перевірки екран знову тримався б увімкненим без жодного будильника.
        boolean fromHistory = intent != null
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        boolean isAlarm = !fromHistory
                && ((intent != null && intent.hasExtra("alarmId"))
                    || AlarmPlugin.prefs(this).getString(AlarmPlugin.K_PEND, null) != null);
        if (!isAlarm) {
            clearAlarmFlags();
            return;
        }

        // не гасити екран — ЛИШЕ поки дзвонить; знімається в releaseAlarmWindow()
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    /** Знімає всі «будильникові» прапорці вікна — телефон знову може спати. */
    private void clearAlarmFlags() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(false);
            setTurnScreenOn(false);
        } else {
            getWindow().clearFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    /**
     * Сигнал вимкнено або відкладено: віддаємо екран системі.
     * Якщо телефон заблокований — ховаємо застосунок, і лишається звичайний
     * екран блокування, який сам згасне за своїм таймаутом.
     */
    public void releaseAlarmWindow() {
        clearAlarmFlags();
        if (getIntent() != null) getIntent().removeExtra("alarmId");
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) moveTaskToBack(true);
    }
}
