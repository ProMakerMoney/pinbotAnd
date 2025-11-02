package com.zmn.pinbot.ws;

import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class BybitWsClient extends WebSocketListener {

    public interface OnPriceUpdate {
        void onPrice(String price);
        void onError(String msg);
    }

    private static final String WS_URL =
            "wss://stream.bybit.com/v5/public/linear";   // mainnet; testnet → stream-testnet

    private final OkHttpClient client = new OkHttpClient();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final OnPriceUpdate callback;
    private WebSocket ws;

    public BybitWsClient(OnPriceUpdate cb) { this.callback = cb; }

    public void connect() {
        Request request = new Request.Builder().url(WS_URL).build();
        ws = client.newWebSocket(request, this);
    }

    public void close() {
        if (ws != null) ws.close(1000, "bye");
    }

    // ───── WebSocketListener ──────────────────────────────────────────────
    @Override public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
        String sub = "{\"op\":\"subscribe\",\"args\":[\"tickers.BTCUSDT\"]}";
        webSocket.send(sub);                               // подписка на тикер :contentReference[oaicite:0]{index=0}
    }

    @Override public void onMessage(@NonNull WebSocket webSocket, @NonNull String text) {
        try {
            JSONObject root = new JSONObject(text);
            if (!root.optString("topic").startsWith("tickers.")) return;

            JSONArray dataArr = root.getJSONArray("data");
            String lastPrice = dataArr.getJSONObject(0).getString("lastPrice");

            ui.post(() -> callback.onPrice(lastPrice));    // в UI-поток
        } catch (Exception e) {
            ui.post(() -> callback.onError(e.getMessage()));
        }
    }

    @Override public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t,
                                    Response response) {
        ui.post(() -> callback.onError(t.getMessage()));
    }
}
