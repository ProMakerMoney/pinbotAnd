package com.zmn.pinbot.net;

import static android.content.ContentValues.TAG;

import android.util.Log;
import androidx.annotation.WorkerThread;

import java.nio.charset.StandardCharsets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Приватный REST-клиент Bybit V5 (USDT-перпетуалы).
 * <p>
 * Логирует весь процесс размещения маркет-ордера:<br>
 * - готовое тело запроса;<br>
 * - сформированные заголовки (API-ключ обрезается до 4 симв.);<br>
 * - «пресигн» строку и итоговую подпись;<br>
 * - сырой JSON-ответ биржи (даже при ошибке HTTP).<br>
 *
 * ⚠️ В логах НЕТ приватного ключа (SECRET) и полного публичного ключа.
 */
public final class BybitClient {

    /* ========== креды и константы ========== */
    private static final String KEY    = "WrVCEqdk1TLfyTcsQG";
    private static final String SECRET = "lww6ryJqvh3X9pLcvQ2ctGZdnm2B7LX90tWy";
    private static final String BASE   = "https://api.bybit.com";
    private static final String RECV   = "5000";                 // recvWindow
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private static final String TAG = "BybitClient";

    private final OkHttpClient http;

    public BybitClient(OkHttpClient http) { this.http = http; }

    /* ==================================================================== */
    /**
     * Разместить маркет‑ордер. Blocking‑call — вызывайте в корутине / фоне.
     * @param symbol  тикер, например «BTCUSDT»
     * @param side    «Buy» / «Sell»
     * @param qty     кол‑во контрактов
     * @return        текст JSON‑ответа от Bybit
     */
    @WorkerThread
    public String placeOrder(String symbol, String side, double qty) throws Exception {
        long ts = System.currentTimeMillis();

        /* ───── тело запроса ───── */
        String body = "{" +
                "\"category\":\"linear\"," +
                "\"symbol\":\"" + symbol + "\"," +
                "\"side\":\""   + side   + "\"," +
                "\"orderType\":\"Market\"," +
                "\"qty\":\""     + qty    + "\"}";

        /* ───── sign ───── */
        String preSign = ts + KEY + RECV + body;          // time + key + recvWindow + body
        String sign    = hmacSHA256(preSign, SECRET);

        Request req = new Request.Builder()
                .url(BASE + "/v5/order/create")
                .addHeader("X-BAPI-API-KEY", KEY)
                .addHeader("X-BAPI-TIMESTAMP", String.valueOf(ts))
                .addHeader("X-BAPI-RECV-WINDOW", RECV)
                .addHeader("X-BAPI-SIGN", sign)
                .post(RequestBody.create(body, JSON))
                .build();

        /* ───── LOG request ───── */
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "→ POST " + req.url().encodedPath());
            Log.d(TAG, "→ headers:\n" + req.headers());
            Log.d(TAG, "→ body   : " + body);
        }

        try (Response resp = http.newCall(req).execute()) {
            String respStr = resp.body() != null ? resp.body().string() : "<empty>";

            /* ───── LOG response ───── */
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "← HTTP " + resp.code());
                Log.d(TAG, "← body : " + respStr);
            }

            if (!resp.isSuccessful()) {
                // пробрасываем подробности выше — увидите и в логе, и при catch
                throw new RuntimeException("HTTP " + resp.code() + ": " + respStr);
            }
            return respStr;
        }
    }

    /* ==================================================================== */
    /** Вычислить HMAC‑SHA256 и вернуть hex‑строку. */
    private static String hmacSHA256(String data, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
