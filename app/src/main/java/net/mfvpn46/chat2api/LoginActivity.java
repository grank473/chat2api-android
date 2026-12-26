package net.mfvpn46.chat2api;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * In-app login on the provider's official site, then token extraction at the
 * same locations as upstream tokenExtractionConfig.ts:
 * deepseek localStorage.userToken / glm cookie chatglm_refresh_token /
 * kimi Authorization Bearer header / qwen-ai localStorage.token + cookies.
 */
public class LoginActivity extends Activity {
    private String provider;
    private WebView webView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean done;
    private long startedAt;

    private static String loginUrl(String provider) {
        switch (provider) {
            case "deepseek": return "https://chat.deepseek.com";
            case "glm": return "https://chatglm.cn";
            case "kimi": return "https://www.kimi.com";
            case "qwen-ai": return "https://chat.qwen.ai";
            default: return "about:blank";
        }
    }

    static String displayName(String provider) {
        switch (provider) {
            case "deepseek": return "DeepSeek";
            case "glm": return "GLM（智谱清言）";
            case "kimi": return "Kimi";
            case "qwen-ai": return "Qwen AI（国际版）";
            default: return provider;
        }
    }

    class Bridge {
        @JavascriptInterface public void token(String value) {
            runOnUiThread(() -> accept(value, null));
        }
        @JavascriptInterface public void tokenWithCookies(String value, String cookies) {
            runOnUiThread(() -> accept(value, cookies));
        }
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        provider = getIntent().getStringExtra("provider");
        if (provider == null) provider = "deepseek";
        startedAt = System.currentTimeMillis();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#12121A"));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(8), dp(12), dp(8));
        TextView title = new TextView(this);
        title.setText("登录 " + displayName(provider) + "（官方站）");
        title.setTextColor(Color.parseColor("#E8E8ED"));
        title.setTextSize(16);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(title);
        Button extract = new Button(this);
        extract.setText("已登录，提取");
        extract.setOnClickListener(v -> checkToken(true));
        bar.addView(extract);
        Button cancel = new Button(this);
        cancel.setText("取消");
        cancel.setOnClickListener(v -> finish());
        bar.addView(cancel);
        root.addView(bar);

        TextView hint = new TextView(this);
        hint.setText("在下方官方页面登录你的账号，登录成功后会自动提取登录态并返回。密码只输入给官方站，本 App 不保存密码。");
        hint.setTextColor(Color.parseColor("#9A9AA5"));
        hint.setTextSize(13);
        hint.setPadding(dp(12), 0, dp(12), dp(8));
        root.addView(hint);

        webView = new WebView(this);
        webView.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.addJavascriptInterface(new Bridge(), "AndroidLogin");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                injectHooks();
            }
        });
        root.addView(webView);
        setContentView(root);
        webView.loadUrl(loginUrl(provider));
        handler.postDelayed(this::poll, 4000);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void poll() {
        if (done || isFinishing()) return;
        checkToken(false);
        handler.postDelayed(this::poll, 2500);
    }

    private void injectHooks() {
        if ("kimi".equals(provider)) {
            // Capture Authorization: Bearer from the page's own API calls,
            // same source as upstream networkHeader extraction.
            String js = "(function(){if(window.__c2aHook)return;window.__c2aHook=1;"
                    + "var of=window.fetch;window.fetch=function(u,o){try{"
                    + "var h=o&&o.headers;var a=null;"
                    + "if(h){if(h.get)a=h.get('Authorization')||h.get('authorization');"
                    + "else a=h.Authorization||h.authorization;}"
                    + "if(a&&a.indexOf('Bearer ')===0)AndroidLogin.token(a.substring(7));"
                    + "}catch(e){}return of.apply(this,arguments);};"
                    + "var os=XMLHttpRequest.prototype.setRequestHeader;"
                    + "XMLHttpRequest.prototype.setRequestHeader=function(k,v){"
                    + "try{if(k.toLowerCase()==='authorization'&&v.indexOf('Bearer ')===0)"
                    + "AndroidLogin.token(v.substring(7));}catch(e){}"
                    + "return os.apply(this,arguments);};})()";
            webView.evaluateJavascript(js, null);
        }
    }

    private void checkToken(boolean manual) {
        if (done) return;
        // Avoid grabbing a guest/pre-login token in the first seconds.
        if (!manual && System.currentTimeMillis() - startedAt < 5000) return;
        switch (provider) {
            case "deepseek":
                webView.evaluateJavascript(
                        "(function(){try{return localStorage.getItem('userToken')}catch(e){return null}})()",
                        value -> accept(unwrapJsString(value), null));
                break;
            case "qwen-ai":
                webView.evaluateJavascript(
                        "(function(){try{return localStorage.getItem('token')}catch(e){return null}})()",
                        value -> {
                            String cookies = CookieManager.getInstance()
                                    .getCookie("https://chat.qwen.ai");
                            accept(unwrapJsString(value), cookies);
                        });
                break;
            case "glm": {
                String cookies = CookieManager.getInstance().getCookie("https://chatglm.cn");
                accept(cookieValue(cookies, "chatglm_refresh_token"), null);
                if (!done && manual) toast("还没提取到，请确认已在官方站登录成功");
                break;
            }
            case "kimi":
                injectHooks();
                if (manual) toast("已注入检测，请在页面里发一句话或刷新，检测到登录态会自动返回");
                break;
            default:
                break;
        }
        if (manual && ("deepseek".equals(provider) || "qwen-ai".equals(provider))) {
            handler.postDelayed(() -> {
                if (!done) toast("还没提取到，请确认已登录成功后再点提取，或回上一页手动粘贴 token");
            }, 1200);
        }
    }

    private static String unwrapJsString(String value) {
        if (value == null || value.equals("null")) return null;
        try {
            // evaluateJavascript returns a JSON-encoded string.
            String s = new JSONObject("{\"v\":" + value + "}").optString("v");
            if (s.startsWith("{") && s.endsWith("}")) {
                JSONObject parsed = new JSONObject(s);
                if (parsed.has("value")) return parsed.optString("value");
            }
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private static String cookieValue(String cookies, String name) {
        if (cookies == null) return null;
        for (String part : cookies.split(";")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2 && kv[0].equals(name)) return kv[1];
        }
        return null;
    }

    private boolean guestWarned;

    /** Qwen AI issues a guest JWT before login; upstream rejects it. Keep polling. */
    private boolean isGuestToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return false;
            byte[] payload = android.util.Base64.decode(parts[1],
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP
                            | android.util.Base64.NO_PADDING);
            JSONObject j = new JSONObject(new String(payload, "UTF-8"));
            String email = j.optString("email");
            return email.contains("@guest.com") || j.optBoolean("is_guest", false)
                    || "guest".equals(j.optString("role"));
        } catch (Exception e) {
            return false;
        }
    }

    private void accept(String token, String cookies) {
        if (done || token == null) return;
        if ("qwen-ai".equals(provider) && isGuestToken(token)) {
            if (!guestWarned) {
                guestWarned = true;
                toast("检测到游客登录态，请在页面里登录真实账号，登录后会自动提取");
            }
            return;
        }
        token = token.trim();
        if (token.length() < 20 || token.contains(" ")) return;
        done = true;
        try {
            Store.putSecret("token_" + provider, token);
            if ("qwen-ai".equals(provider) && cookies != null && !cookies.isEmpty()) {
                Store.putSecret("cookies_qwen-ai", cookies);
            }
            toast(displayName(provider) + " 登录成功");
        } catch (Exception e) {
            toast("保存失败: " + e.getMessage());
        }
        finish();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
