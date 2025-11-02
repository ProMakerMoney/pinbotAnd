package com.zmn.pinbot;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.MotionEvent;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.textfield.TextInputEditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

public class CalculatorActivity extends AppCompatActivity {

    /* ════════════════ Bybit auth ════════════════ */
    private static final String API_KEY    = "6WXFsmqNnGyA9BblCc";
    private static final String API_SECRET = "cMlibpZKX4YPCdsg8hrp9nxhf9Xor9O6UeHZ";
    private static final String BASE_URL   = "https://api.bybit.com";
    private static final String RECV_WIN   = "5000";
    private static final MediaType JSON    = MediaType.get("application/json; charset=utf-8");

    /* шаг количества и комиссия */
    private static final double MIN_QTY   = 0.001;
    private static final double FEE_RATE  = 0.0011;

    /* ════════════════ UI ════════════════ */
    private TextView textPrice, tvTimer;
    private MaterialButton btnLong, btnShort, btnPlace;
    private TextInputEditText etEntry, etStop, etRisk, etLeverage;
    private MaterialCheckBox cbLockPrice;
    private TextView tvVol, tvNom, tvMrgn, tvFee, tvTp1;
    private android.view.View progressFill;

    /* ════════════════ Форматеры ════════════════ */
    private final DecimalFormat df8 = new DecimalFormat("#,##0.########");
    private final DecimalFormat df2 = new DecimalFormat("#,##0.00");
    private static final DecimalFormat QTY_FMT =
            new DecimalFormat("#0.000", DecimalFormatSymbols.getInstance(Locale.US));

    /* ════════════════ WS ════════════════ */
    private static final String WS_URL = "wss://stream.bybit.com/v5/public/linear";
    private final OkHttpClient okHttp = new OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS).build();
    private WebSocket ws;
    private volatile String latestPrice = "-";
    private boolean screenActive;
    private int wsRetry = 1000;

    /* ════════════════ UI-таймер цены ════════════════ */
    private static final int REFRESH_MS = 300;
    private final Handler uiPrice = new Handler(Looper.getMainLooper());
    private final Runnable refreshPriceTask = new Runnable() {
        @Override public void run() {
            textPrice.setText(latestPrice + " USDT");
            if (!cbLockPrice.isChecked() && !etEntry.hasFocus()) {
                etEntry.setText(latestPrice);
            }
            uiPrice.postDelayed(this, REFRESH_MS);
        }
    };

    /* ════════════════ Таймер обратного отсчёта 30 мин ════════════════ */
    private static final long PERIOD_MS = 30 * 60 * 1000L;
    private final Handler uiTimer = new Handler(Looper.getMainLooper());
    private final Runnable refreshTimerTask = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            long rem = PERIOD_MS - (now % PERIOD_MS);
            // формат времени
            long min = rem / 60_000;
            long sec = (rem % 60_000) / 1_000;
            long ms  = rem % 1_000;
            tvTimer.setText(String.format(Locale.US, "%02d:%02d.%01d",
                    min, sec, ms / 100));

            // вычисляем долю времени от 0 (начало) до 1 (конец)
            float frac = (float)(PERIOD_MS - rem) / PERIOD_MS;

            // двойная фаза: зелёный → жёлтый → красный
            int r, g;
            if (frac <= 0.5f) {
                // фаза 1: 0.0–0.5  зелёный → жёлтый
                r = (int)(frac * 2 * 255);
                g = 255;
            } else {
                // фаза 2: 0.5–1.0  жёлтый → красный
                r = 255;
                g = (int)((1 - (frac - 0.5f) * 2) * 255);
            }
            // задаём новый цвет (без синий)
            tvTimer.setTextColor(Color.rgb(r, g, 0));

            // следующая итерация через 50 мс
            uiTimer.postDelayed(this, 50);
        }
    };

    /* ════════════════ Вибро ════════════════ */
    private Vibrator vibrator;
    private static final long[] HOLD_PATTERN = {0, 30, 170};

    /* ════════════════ Пул для REST ════════════════ */
    private final ExecutorService ioPool = Executors.newSingleThreadExecutor();
    private double lastQty = 0;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        setContentView(R.layout.calculator_activity);
        initVibrator();
        bindViews();
        addListeners();
        applyTimerFont();
    }

    @Override protected void onResume() {
        super.onResume();
        screenActive = true;
        wsRetry = 1000;
        connectWs();
        uiPrice.post(refreshPriceTask);
        uiTimer.post(refreshTimerTask);
    }

    @Override protected void onPause() {
        super.onPause();
        screenActive = false;
        uiPrice.removeCallbacks(refreshPriceTask);
        uiTimer.removeCallbacks(refreshTimerTask);
        closeWs();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        closeWs();
        ioPool.shutdown();
        okHttp.dispatcher().executorService().shutdown();
    }

    private void initVibrator() {
        vibrator = android.os.Build.VERSION.SDK_INT >= 31
                ? getSystemService(VibratorManager.class).getDefaultVibrator()
                : (Vibrator) getSystemService(VIBRATOR_SERVICE);
    }

    private void bindViews() {
        textPrice    = findViewById(R.id.textPrice);
        tvTimer      = findViewById(R.id.textCountdown);
        btnLong      = findViewById(R.id.btnLong);
        btnShort     = findViewById(R.id.btnShort);
        btnPlace     = findViewById(R.id.btnPlace);
        progressFill = findViewById(R.id.progressFill);

        etEntry      = findViewById(R.id.etEntry);
        etStop       = findViewById(R.id.etStop);
        etRisk       = findViewById(R.id.etRisk);
        etLeverage   = findViewById(R.id.etLeverage);
        cbLockPrice  = findViewById(R.id.cbLockPrice);

        tvVol  = findViewById(R.id.tvVolume);
        tvNom  = findViewById(R.id.tvNominal);
        tvMrgn = findViewById(R.id.tvMargin);
        tvFee  = findViewById(R.id.tvFee);
        tvTp1  = findViewById(R.id.tvTp1);
    }

    private void applyTimerFont() {
        Typeface nixie = ResourcesCompat.getFont(this, R.font.orbitron_extrabold);
        if (nixie != null) tvTimer.setTypeface(nixie);
    }

    private void addListeners() {
        MaterialButtonToggleGroup tg = findViewById(R.id.groupDirection);
        tg.addOnButtonCheckedListener((g, id, ch) -> {
            if (ch) setLong(id == R.id.btnLong);
            recalc();
        });

        cbLockPrice.setOnCheckedChangeListener((v,c)-> etEntry.setEnabled(c));

        TextWatcher w = new SimpleWatcher(this::recalc);
        etEntry.addTextChangedListener(w);
        etStop.addTextChangedListener(w);
        etRisk.addTextChangedListener(w);
        etLeverage.addTextChangedListener(w);

        btnPlace.setOnTouchListener((v,e)->{
            if (e.getAction()==MotionEvent.ACTION_DOWN){ startHold(); return true; }
            if (e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL){
                cancelHold(); return true;
            }
            return false;
        });
    }

    private static class SimpleWatcher implements TextWatcher {
        private final Runnable cb;
        SimpleWatcher(Runnable cb){ this.cb = cb; }
        public void afterTextChanged(Editable e){ cb.run(); }
        public void beforeTextChanged(CharSequence s,int a,int b,int c){}
        public void onTextChanged(CharSequence s,int a,int b,int c){}
    }

    private void setLong(boolean isLong){
        if(isLong){
            btnLong .setBackgroundColor(Color.parseColor("#2ecc71"));
            btnLong .setTextColor(Color.WHITE);
            btnShort.setBackgroundColor(Color.parseColor("#e0e0e0"));
            btnShort.setTextColor(Color.DKGRAY);
        } else {
            btnShort.setBackgroundColor(Color.parseColor("#e74c3c"));
            btnShort.setTextColor(Color.WHITE);
            btnLong .setBackgroundColor(Color.parseColor("#e0e0e0"));
            btnLong .setTextColor(Color.DKGRAY);
        }
    }

    private static double parse(String s){
        return Double.parseDouble(s.replace(',','.'));
    }

    private void recalc(){
        try {
            double entry = parse(etEntry.getText().toString());
            double stop  = parse(etStop.getText().toString());
            double risk  = parse(etRisk.getText().toString());
            int    lev   = (int) parse(etLeverage.getText().toString());
            double delta = Math.abs(entry - stop);
            if (delta == 0) return;

            double qty = risk / (delta + entry * FEE_RATE);
            qty = Math.max(MIN_QTY, Math.floor(qty / MIN_QTY) * MIN_QTY);
            lastQty = qty;

            double nominal = qty * entry;
            double margin  = nominal / lev;
            double fee     = nominal * FEE_RATE;
            boolean isLong = btnLong.isChecked();
            double tp1     = isLong ? entry + 2*delta : entry - 2*delta;

            tvVol .setText("Размер позиции (BTC): " + df8.format(qty));
            tvNom .setText("Номинал позиции (S): " + df2.format(nominal));
            tvMrgn.setText("Требуемая маржа (S): " + df2.format(margin));
            tvFee .setText("Комиссия: " + df2.format(fee));
            tvTp1 .setText("TP-1 (цена): " + df2.format(tp1));
        } catch(Exception ignored) {}
    }

    /* Hold + вибро */
    private CountDownTimer hold;
    private void startHold(){
        if(vibrator!=null && vibrator.hasVibrator())
            vibrator.vibrate(VibrationEffect.createWaveform(HOLD_PATTERN,1));
        progressFill.getLayoutParams().width = 0;
        progressFill.requestLayout();
        hold = new CountDownTimer(2000,16){
            public void onTick(long l){
                float p = 1f - l/2000f;
                progressFill.getLayoutParams().width =
                        (int)(btnPlace.getWidth()*p);
                progressFill.requestLayout();
            }
            public void onFinish(){
                progressFill.getLayoutParams().width = btnPlace.getWidth();
                progressFill.requestLayout();
                stopHaptic(); confirmPulse(); placeOrder();
            }
        }.start();
    }
    private void cancelHold(){
        if(hold!=null) hold.cancel();
        progressFill.getLayoutParams().width = 0;
        progressFill.requestLayout();
        stopHaptic();
    }
    private void stopHaptic(){ if(vibrator!=null) vibrator.cancel(); }
    private void confirmPulse(){
        if(vibrator!=null && vibrator.hasVibrator())
            vibrator.vibrate(VibrationEffect.createOneShot(
                    80, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    /* REST order */
    /* REST order (hedged) */
    private void placeOrder(){
        if (lastQty < MIN_QTY) {
            Toast.makeText(this, "Недостаточный объём", Toast.LENGTH_SHORT).show();
            return;
        }
        final String side = btnLong.isChecked() ? "Buy" : "Sell";
        final String hedgeSide = "Buy".equalsIgnoreCase(side) ? "Sell" : "Buy";
        final int posMain  = "Buy".equalsIgnoreCase(side) ? 1 : 2; // 1=long side, 2=short side
        final int posHedge = "Buy".equalsIgnoreCase(side) ? 2 : 1;
        final double qty = lastQty;

        ioPool.execute(() -> {
            try {
                // Основной ордер
                String jsonMain = sendOrder("BTCUSDT", side, qty, posMain, "and-main-" + System.currentTimeMillis());

                // Небольшая пауза
                try { Thread.sleep(120); } catch (InterruptedException ignored) {}

                // Зеркальный хедж
                String jsonHedge = sendOrder("BTCUSDT", hedgeSide, qty, posHedge, "and-hedge-" + System.currentTimeMillis());

                runOnUiThread(() ->
                        Toast.makeText(this, "OK: " + side + " & " + hedgeSide, Toast.LENGTH_SHORT).show()
                );
            } catch (Exception e) {
                runOnUiThread(() ->
                        Toast.makeText(this, "ERR: " + e.getMessage(), Toast.LENGTH_LONG).show()
                );
            }
        });
    }


    @WorkerThread
        // Новый метод: с positionIdx, optional orderLinkId, проверкой retCode.
    String sendOrder(String symbol, String side, double qty,
                     Integer positionIdx, @Nullable String orderLinkId) throws Exception {
        long ts = System.currentTimeMillis();
        String qtyStr = QTY_FMT.format(qty);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"category\":\"linear\",\"symbol\":\"").append(symbol)
                .append("\",\"side\":\"").append(side)
                .append("\",\"orderType\":\"Market\",\"qty\":\"").append(qtyStr).append("\"");

        if (positionIdx != null) sb.append(",\"positionIdx\":").append(positionIdx); // 1=long, 2=short (hedge)
        if (orderLinkId != null) sb.append(",\"orderLinkId\":\"").append(orderLinkId).append("\"");
        // timeInForce для Market = IOC по умолчанию; можно явно: sb.append(",\"timeInForce\":\"IOC\"");

        sb.append("}");
        String body = sb.toString();

        final String recvWin = "20000";  // ↑ окно приёма — лояльнее к дрейфу времени
        String preSign = ts + API_KEY + recvWin + body;
        String sign = hmac(preSign, API_SECRET);

        Request req = new Request.Builder()
                .url(BASE_URL + "/v5/order/create")
                .addHeader("X-BAPI-API-KEY", API_KEY)
                .addHeader("X-BAPI-TIMESTAMP", String.valueOf(ts))
                .addHeader("X-BAPI-RECV-WINDOW", recvWin)
                .addHeader("X-BAPI-SIGN", sign)
                .post(RequestBody.create(body, JSON))
                .build();

        try (Response r = okHttp.newCall(req).execute()) {
            String resp = r.body() != null ? r.body().string() : "";
            if (!r.isSuccessful()) {
                throw new RuntimeException("HTTP " + r.code() + ": " + resp);
            }
            // ВАЖНО: Bybit может вернуть HTTP 200, но retCode != 0
            try {
                JSONObject j = new JSONObject(resp);
                int retCode = j.optInt("retCode", -99999);
                String retMsg = j.optString("retMsg", "");
                if (retCode != 0) {
                    throw new RuntimeException("Bybit retCode=" + retCode + " retMsg=" + retMsg + " resp=" + resp);
                }
            } catch (Exception ignore) { /* оставим resp как есть */ }
            return resp;
        }
    }

    private static String hmac(String data, String secret) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] h = m.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(h.length*2);
        for(byte b : h) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /* WebSocket */
    private void closeWs() {
        if(ws!=null){ ws.cancel(); ws=null; }
    }
    private void connectWs(){
        closeWs();
        ws = okHttp.newWebSocket(
                new Request.Builder().url(WS_URL).build(),
                new WebSocketListener(){
                    @Override public void onOpen(@NonNull WebSocket s,@NonNull Response r){
                        wsRetry = 1000;
                        s.send("{\"op\":\"subscribe\",\"args\":[\"tickers.BTCUSDT\"]}");
                    }
                    @Override public void onMessage(@NonNull WebSocket s,@NonNull String txt){
                        try{
                            JSONObject root = new JSONObject(txt);
                            if (!root.optString("topic").startsWith("tickers.")) return;
                            Object d = root.get("data");
                            JSONObject j = d instanceof JSONArray
                                    ? ((JSONArray)d).getJSONObject(0)
                                    : (JSONObject)d;
                            latestPrice = j.optString("lastPrice",
                                    j.optString("indexPrice",
                                            j.optString("bid1Price", latestPrice)));
                        } catch(Exception e){ Log.e("WS","parse", e); }
                    }
                    @Override public void onClosed(@NonNull WebSocket s,int c,@NonNull String r){
                        retry();
                    }
                    @Override public void onFailure(@NonNull WebSocket s,@NonNull Throwable t,Response r){
                        retry();
                    }
                    private void retry(){
                        if (!screenActive) return;
                        uiPrice.postDelayed(CalculatorActivity.this::connectWs, wsRetry);
                        wsRetry = Math.min(wsRetry*2, 8000);
                    }
                }
        );
    }
}

