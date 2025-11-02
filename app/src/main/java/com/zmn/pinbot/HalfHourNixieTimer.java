package com.zmn.pinbot;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;

import java.util.Locale;

/**
 * LAMP-style countdown that ticks to the next :00 or :30 mark.
 * Формат вывода — MM:SS.m  (миллисекунда всегда 1 цифра).
 *
 * ░ Особенности ░
 * • шаг обновления 30 мс — плавно, но не расходует батарею;
 * • после нуля сразу пересчитывает новый интервал (работает без перезапуска);
 * • встроенная подгрузка кастом-шрифта (Orbitron ExtraBold). Положите файл
 *   assets/fonts/orbitron_extrabold.ttf или замените на любимый.
 */
public class HalfHourNixieTimer extends AppCompatTextView {

    /** частота обновления текста, мс */
    private static final long FRAME = 30L;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateDisplay();
            ui.postDelayed(this, FRAME);
        }
    };

    public HalfHourNixieTimer(Context c) {
        super(c);
        init();
    }
    public HalfHourNixieTimer(Context c, @Nullable AttributeSet a) {
        super(c, a);
        init();
    }
    public HalfHourNixieTimer(Context c, @Nullable AttributeSet a, int s) {
        super(c, a, s);
        init();
    }

    private void init() {
        // применяем «ламповый» шрифт из assets/fonts
        try {
            Typeface nixie = Typeface.createFromAsset(getContext().getAssets(),
                    "fonts/orbitron_extrabold.ttf");
            setTypeface(nixie);
        } catch (Exception ignore) { /* fallback to system font */ }

        setTextSize(32);           // можно подогнать под дизайн
        setIncludeFontPadding(false);
        setText("00:30.0");        // стартовый формат с одной миллисекундой
    }

    /** запустить таймер (вызывайте в onStart / onResume) */
    public void start() {
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    /** остановить таймер (вызывайте в onStop / onPause) */
    public void stop() {
        ui.removeCallbacks(tick);
    }

    /** Сколько миллисекунд осталось до ближайших :00 или :30 минут. */
    private static long millisUntilNextHalfHour() {
        final long now = System.currentTimeMillis();
        final long step = 30L * 60 * 1_000;
        long next = ((now / step) + 1) * step;
        return next - now;
    }

    /**
     * Формируем строку вида MM:SS.m
     * где m — сотые доли секунды (0–9).
     */
    private static String format(long ms) {
        if (ms < 0) ms = 0;
        int minutes      = (int) (ms / 60_000);
        int seconds      = (int) ((ms % 60_000) / 1_000);
        int milliseconds = (int) (ms % 1_000);
        int  msDigit     = milliseconds / 100;  // самая старшая цифра миллисекунд
        return String.format(Locale.US,
                "%02d:%02d.%01d", minutes, seconds, msDigit);
    }

    private void updateDisplay() {
        long left = millisUntilNextHalfHour();
        setText(format(left));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // автозапуск при добавлении в иерархию
        start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stop();
    }
}


