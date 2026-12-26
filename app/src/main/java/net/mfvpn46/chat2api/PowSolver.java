package net.mfvpn46.chat2api;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * DeepSeek PoW (DeepSeekHashV1) is a custom hash that only ships as wasm in the
 * upstream project, so we run the original sha3 wasm inside a hidden WebView,
 * exactly like src/main/lib/challenge.ts does in Electron.
 */
final class PowSolver {
    private static WebView webView;
    private static boolean ready;
    private static final Object LOCK = new Object();
    private static AtomicReference<String> resultRef;
    private static AtomicReference<String> errorRef;
    private static CountDownLatch latch;
    private static CountDownLatch readyLatch;

    static class Bridge {
        @JavascriptInterface public void ready() {
            synchronized (LOCK) { ready = true; }
            CountDownLatch l = readyLatch; if (l != null) l.countDown();
        }
        @JavascriptInterface public void result(String v) {
            AtomicReference<String> r = resultRef; if (r != null) r.set(v);
            CountDownLatch l = latch; if (l != null) l.countDown();
        }
        @JavascriptInterface public void error(String v) {
            AtomicReference<String> r = errorRef; if (r != null) r.set(v);
            CountDownLatch l = latch; if (l != null) l.countDown();
            CountDownLatch rl = readyLatch; if (rl != null) rl.countDown();
        }
    }

    private static void ensureWebView(Context ctx) throws Exception {
        synchronized (LOCK) {
            if (webView != null && ready) return;
        }
        readyLatch = new CountDownLatch(1);
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            synchronized (LOCK) {
                if (webView == null) {
                    webView = new WebView(ctx.getApplicationContext());
                    webView.getSettings().setJavaScriptEnabled(true);
                    webView.addJavascriptInterface(new Bridge(), "AndroidPow");
                    webView.loadUrl("file:///android_asset/pow.html");
                }
            }
        });
        if (!readyLatch.await(20, TimeUnit.SECONDS)) {
            synchronized (LOCK) { if (!ready) throw new Exception("PoW wasm 加载超时"); }
        }
    }

    /** Returns the numeric answer as a long. Serialized: one solve at a time. */
    static synchronized long solve(Context ctx, String challenge, String salt,
                                   long expireAt, long difficulty) throws Exception {
        ensureWebView(ctx);
        resultRef = new AtomicReference<>();
        errorRef = new AtomicReference<>();
        latch = new CountDownLatch(1);
        String prefix = salt + "_" + expireAt + "_";
        String js = "solve(" + JSONObject.quote(challenge) + "," + JSONObject.quote(prefix)
                + "," + difficulty + ")";
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> { synchronized (LOCK) { if (webView != null) webView.evaluateJavascript(js, null); } });
        if (!latch.await(60, TimeUnit.SECONDS)) throw new Exception("PoW 计算超时");
        if (errorRef.get() != null) throw new Exception("PoW 计算失败: " + errorRef.get());
        String v = resultRef.get();
        if (v == null) throw new Exception("PoW 无结果");
        return Long.parseLong(v);
    }
}
