package net.mfvpn46.chat2api;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * UI follows the desktop Chat2API renderer (src/renderer/src/index.css):
 * dark theme bg #0A0A0F / card #12121A / accent #3B82F6→#8B5CF6,
 * light theme bg #F7F5F0 / accent sage #7A9E7E, radius 8dp, same nav names
 * （仪表盘/供应商/代理设置/模型管理/日志/设置/关于）.
 * Mobile adaptation: sidebar -> bottom nav, single-column cards, >=48dp targets.
 */
public class MainActivity extends Activity {
    // theme colors
    private int bg, card, cardBorder, text, muted, accent, accent2, success, error, warning;
    private boolean dark;
    private int currentTab = 0;
    private FrameLayout contentFrame;
    private LinearLayout bottomNav;
    private String testModel = "deepseek-chat";

    private static final String[] TABS = {"仪表盘", "供应商", "模型", "代理", "日志", "设置"};
    private static final String[] TAB_ICONS = {"▦", "⬢", "◆", "⚙", "≡", "☰"};
    private static final String[][] PROVIDERS = {
            {"deepseek", "DeepSeek", "chat.deepseek.com"},
            {"glm", "GLM（智谱清言）", "chatglm.cn"},
            {"kimi", "Kimi", "www.kimi.com"},
            {"qwen-ai", "Qwen AI（国际版）", "chat.qwen.ai"},
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        buildUi();
        if (!Store.getBool("risk_ack", false)) showRiskDialog();
    }

    @Override protected void onResume() {
        super.onResume();
        buildUi();
    }

    private void resolveTheme() {
        String pref = Store.getStr("theme", "system");
        if ("dark".equals(pref)) dark = true;
        else if ("light".equals(pref)) dark = false;
        else dark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            bg = Color.parseColor("#0A0A0F");
            card = Color.parseColor("#12121A");
            cardBorder = Color.parseColor("#262633");
            text = Color.parseColor("#E8E8ED");
            muted = Color.parseColor("#9A9AA8");
            accent = Color.parseColor("#3B82F6");
            accent2 = Color.parseColor("#8B5CF6");
            success = Color.parseColor("#10B981");
            error = Color.parseColor("#EF4444");
            warning = Color.parseColor("#F59E0B");
        } else {
            bg = Color.parseColor("#F7F5F0");
            card = Color.parseColor("#FFFDF8");
            cardBorder = Color.parseColor("#E3DED2");
            text = Color.parseColor("#3D4043");
            muted = Color.parseColor("#7A7D80");
            accent = Color.parseColor("#7A9E7E");
            accent2 = Color.parseColor("#A8B4C4");
            success = Color.parseColor("#4E8A57");
            error = Color.parseColor("#C25E57");
            warning = Color.parseColor("#B98A2F");
        }
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView tv(String s, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button btn(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setMinHeight(dp(48));
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        if (primary) {
            GradientDrawable d = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, new int[]{accent, accent2});
            d.setCornerRadius(dp(8));
            b.setBackground(d);
            b.setTextColor(Color.WHITE);
        } else {
            b.setBackground(rounded(card, cardBorder, 8));
            b.setTextColor(text);
        }
        return b;
    }

    private LinearLayout cardLayout() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(card, cardBorder, 12));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 0, 0, dp(12));
        c.setLayoutParams(lp);
        return c;
    }

    private ScrollView page(LinearLayout inner) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        inner.setPadding(dp(16), dp(12), dp(16), dp(24));
        sv.addView(inner);
        return sv;
    }

    private void buildUi() {
        resolveTheme();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);

        // Header (desktop Header.tsx: logo + proxy toggle)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(12), dp(16), dp(8));
        TextView logo = tv("Chat2API", 20, text, true);
        logo.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(logo);
        TextView pill = tv(ApiService.running ? "● 运行中" : "● 已停止", 13,
                ApiService.running ? success : muted, true);
        pill.setBackground(rounded(card, cardBorder, 999));
        pill.setPadding(dp(12), dp(6), dp(12), dp(6));
        header.addView(pill);
        root.addView(header);

        contentFrame = new FrameLayout(this);
        contentFrame.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(contentFrame);

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(card);
        bottomNav.setPadding(0, dp(4), 0, dp(6));
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(52));
            item.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            TextView icon = tv(TAB_ICONS[i], 18, i == currentTab ? accent : muted, false);
            icon.setGravity(Gravity.CENTER);
            TextView label = tv(TABS[i], 12, i == currentTab ? accent : muted, i == currentTab);
            label.setGravity(Gravity.CENTER);
            item.addView(icon);
            item.addView(label);
            item.setOnClickListener(v -> { currentTab = idx; buildUi(); });
            bottomNav.addView(item);
        }
        root.addView(bottomNav);
        setContentView(root);
        showTab();
    }

    private void showTab() {
        contentFrame.removeAllViews();
        View v;
        switch (currentTab) {
            case 1: v = providersPage(); break;
            case 2: v = modelsPage(); break;
            case 3: v = proxyPage(); break;
            case 4: v = logsPage(); break;
            case 5: v = settingsPage(); break;
            default: v = dashboardPage(); break;
        }
        contentFrame.addView(v);
    }

    private String baseUrl() {
        int port = Store.getInt("port", 8080);
        return "http://127.0.0.1:" + port + "/v1";
    }

    private void copy(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, value));
        toast("已复制 " + label);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------- 仪表盘 ----------
    private View dashboardPage() {
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);

        LinearLayout status = cardLayout();
        status.addView(tv("代理状态", 15, muted, false));
        TextView big = tv(ApiService.running ? "代理服务运行中" : "代理服务已停止",
                22, ApiService.running ? success : text, true);
        big.setPadding(0, dp(4), 0, dp(4));
        status.addView(big);
        status.addView(tv("Base URL: " + baseUrl()
                + (Store.getBool("lan", false) ? "（局域网监听已开）" : "（仅本机）"), 14, muted, false));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        Button toggle = btn(ApiService.running ? "停止服务" : "启动服务", true);
        toggle.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        toggle.setOnClickListener(v -> toggleService());
        row.addView(toggle);
        Button copyBtn = btn("复制 Base URL", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
        clp.setMargins(dp(10), 0, 0, 0);
        copyBtn.setLayoutParams(clp);
        copyBtn.setOnClickListener(v -> copy("Base URL", baseUrl()));
        row.addView(copyBtn);
        status.addView(row);
        inner.addView(status);

        // stats row
        int total = Store.getInt("req_total", 0);
        int ok = Store.getInt("req_ok", 0);
        int loggedIn = 0;
        for (String[] p : PROVIDERS) if (Store.hasToken(p[0])) loggedIn++;
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.addView(statCard("总请求", String.valueOf(total)));
        stats.addView(statCard("成功率", total == 0 ? "—" : Math.round(ok * 100f / total) + "%"));
        stats.addView(statCard("已登录供应商", loggedIn + " / " + PROVIDERS.length));
        inner.addView(stats);

        // test chat
        LinearLayout test = cardLayout();
        test.addView(tv("测试聊天", 16, text, true));
        test.addView(tv("选模型发一句，验证登录态与流式回复。", 13, muted, false));
        Button modelBtn = btn("模型: " + testModel + "  ▾", false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.setMargins(0, dp(10), 0, dp(10));
        modelBtn.setLayoutParams(mlp);
        modelBtn.setOnClickListener(v -> pickModel());
        test.addView(modelBtn);
        EditText input = new EditText(this);
        input.setHint("输入测试消息，如：你好，介绍一下你自己");
        input.setTextColor(text);
        input.setHintTextColor(muted);
        input.setBackground(rounded(bg, cardBorder, 8));
        input.setPadding(dp(12), dp(12), dp(12), dp(12));
        input.setMinHeight(dp(52));
        test.addView(input);
        TextView output = tv("", 15, text, false);
        output.setPadding(0, dp(10), 0, 0);
        output.setTextIsSelectable(true);
        Button send = btn("发送", true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(0, dp(10), 0, 0);
        send.setLayoutParams(slp);
        send.setOnClickListener(v -> {
            String msg = input.getText().toString().trim();
            if (msg.isEmpty()) { toast("先输入一句话"); return; }
            send.setEnabled(false);
            output.setText("思考中…");
            StringBuilder sb = new StringBuilder();
            new Thread(() -> {
                try {
                    JSONArray messages = new JSONArray().put(new JSONObject()
                            .put("role", "user").put("content", msg));
                    Providers.chat(this, testModel, messages, false, false,
                            new Providers.Sink() {
                                @Override public void reasoning(String s) {}
                                @Override public void content(String s) {
                                    sb.append(s);
                                    runOnUiThread(() -> output.setText(sb.toString()));
                                }
                            });
                    if (sb.length() == 0) {
                        runOnUiThread(() -> output.setText("（无内容返回，检查登录态是否过期）"));
                    }
                } catch (Exception e) {
                    runOnUiThread(() -> output.setText("错误: " + e.getMessage()));
                } finally {
                    runOnUiThread(() -> send.setEnabled(true));
                }
            }).start();
        });
        test.addView(send);
        test.addView(output);
        inner.addView(test);

        LinearLayout warn = cardLayout();
        warn.addView(tv("风险提示", 15, warning, true));
        warn.addView(tv("用自己账号的网页登录态转 API，可能违反各平台条款，有封号/限流风险，重要账号慎用。Token 只存本机（Keystore 加密），只连官方域名。",
                14, muted, false));
        inner.addView(warn);
        return page(inner);
    }

    private LinearLayout statCard(String label, String value) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(card, cardBorder, 12));
        c.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMargins(0, 0, dp(8), dp(12));
        c.setLayoutParams(lp);
        c.addView(tv(value, 20, text, true));
        c.addView(tv(label, 12, muted, false));
        return c;
    }

    private void pickModel() {
        String[] names = new String[Providers.MODELS.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = Providers.MODELS[i][0]
                    + (Store.hasToken(Providers.MODELS[i][1]) ? "" : "（未登录）");
        }
        new AlertDialog.Builder(this)
                .setTitle("选择模型")
                .setItems(names, (d, which) -> {
                    testModel = Providers.MODELS[which][0];
                    buildUi();
                }).show();
    }

    private void toggleService() {
        Intent intent = new Intent(this, ApiService.class);
        if (ApiService.running) {
            stopService(intent);
            ApiService.running = false;
            toast("服务已停止");
        } else {
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
                else startService(intent);
                toast("服务启动中: " + baseUrl());
            } catch (Exception e) {
                toast("启动失败: " + e.getMessage());
                Store.log("启动服务失败: " + e);
            }
        }
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(this::buildUi, 600);
    }

    // ---------- 供应商 ----------
    private View providersPage() {
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.addView(tv("供应商", 20, text, true));
        TextView sub = tv("登录各平台官方站，登录态保存在本机。", 13, muted, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        inner.addView(sub);
        for (String[] p : PROVIDERS) {
            LinearLayout c = cardLayout();
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = tv(p[1], 17, text, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            head.addView(name);
            boolean logged = Store.hasToken(p[0]);
            head.addView(tv(logged ? "● 已登录" : "○ 未登录", 13,
                    logged ? success : muted, true));
            c.addView(head);
            c.addView(tv(p[2] + " · " + Store.mask(p[0]), 13, muted, false));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(10), 0, 0);
            Button login = btn(logged ? "重新登录" : "登录", true);
            login.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            login.setOnClickListener(v -> {
                Intent i = new Intent(this, LoginActivity.class);
                i.putExtra("provider", p[0]);
                startActivity(i);
            });
            row.addView(login);
            Button paste = btn("粘贴 Token", false);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1);
            plp.setMargins(dp(8), 0, 0, 0);
            paste.setLayoutParams(plp);
            paste.setOnClickListener(v -> pasteToken(p[0], p[1]));
            row.addView(paste);
            if (logged) {
                Button logout = btn("退出", false);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, -2, 1);
                llp.setMargins(dp(8), 0, 0, 0);
                logout.setLayoutParams(llp);
                logout.setOnClickListener(v -> {
                    Store.removeSecret("token_" + p[0]);
                    if (p[0].equals("qwen-ai")) Store.removeSecret("cookies_qwen-ai");
                    toast("已退出 " + p[1]);
                    buildUi();
                });
                row.addView(logout);
            }
            c.addView(row);
            inner.addView(c);
        }
        LinearLayout pending = cardLayout();
        pending.addView(tv("暂未移植", 16, text, true));
        pending.addView(tv("MiniMax、千问国内版、Z.ai、Perplexity、MiMo：桌面版有，安卓 v1 未移植，不放假按钮。",
                14, muted, false));
        inner.addView(pending);
        return page(inner);
    }

    private void pasteToken(String provider, String name) {
        EditText input = new EditText(this);
        input.setHint("粘贴 " + name + " 的 token（只存本机加密存储）");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setMinLines(3);
        input.setPadding(dp(16), dp(16), dp(16), dp(16));
        new AlertDialog.Builder(this)
                .setTitle(name + " · 粘贴 Token")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String v = input.getText().toString().trim();
                    if (v.length() < 20) { toast("token 太短，未保存"); return; }
                    try {
                        Store.putSecret("token_" + provider, v);
                        toast("已保存");
                        buildUi();
                    } catch (Exception e) {
                        toast("保存失败: " + e.getMessage());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 模型管理 ----------
    private View modelsPage() {
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.addView(tv("模型管理", 20, text, true));
        TextView sub = tv("GET /v1/models 只返回已登录供应商的模型。点模型名复制。", 13, muted, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        inner.addView(sub);
        String lastProvider = "";
        for (String[] m : Providers.MODELS) {
            if (!m[1].equals(lastProvider)) {
                lastProvider = m[1];
                TextView h = tv(LoginActivity.displayName(m[1])
                        + (Store.hasToken(m[1]) ? "" : "（未登录）"), 15, accent, true);
                h.setPadding(0, dp(10), 0, dp(6));
                inner.addView(h);
            }
            LinearLayout c = cardLayout();
            c.setPadding(dp(16), dp(10), dp(16), dp(10));
            TextView name = tv(m[0], 15, text, false);
            name.setMinHeight(dp(32));
            name.setGravity(Gravity.CENTER_VERTICAL);
            c.addView(name);
            final String modelId = m[0];
            c.setOnClickListener(v -> copy("模型名", modelId));
            inner.addView(c);
        }
        LinearLayout note = cardLayout();
        note.addView(tv("不支持 tool calling（工具调用）与图片/文件上传；-think/-reasoner 为思考模式，-search 为联网搜索（DeepSeek/Kimi）。",
                13, muted, false));
        inner.addView(note);
        return page(inner);
    }

    // ---------- 代理设置 ----------
    private View proxyPage() {
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.addView(tv("代理设置", 20, text, true));
        TextView sub = tv("本地 OpenAI 兼容 API 服务。改完需重启服务生效。", 13, muted, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        inner.addView(sub);

        LinearLayout c = cardLayout();
        c.addView(tv("端口", 15, text, true));
        EditText port = new EditText(this);
        port.setText(String.valueOf(Store.getInt("port", 8080)));
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        port.setTextColor(text);
        port.setBackground(rounded(bg, cardBorder, 8));
        port.setPadding(dp(12), dp(12), dp(12), dp(12));
        port.setMinHeight(dp(52));
        c.addView(port);
        Button savePort = btn("保存端口", false);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(-1, -2);
        splp.setMargins(0, dp(10), 0, 0);
        savePort.setLayoutParams(splp);
        savePort.setOnClickListener(v -> {
            try {
                int p = Integer.parseInt(port.getText().toString().trim());
                if (p < 1024 || p > 65535) { toast("端口需在 1024–65535"); return; }
                Store.putInt("port", p);
                toast("已保存，重启服务生效");
            } catch (Exception e) { toast("端口格式不对"); }
        });
        c.addView(savePort);
        inner.addView(c);

        LinearLayout lan = cardLayout();
        LinearLayout lanRow = new LinearLayout(this);
        lanRow.setOrientation(LinearLayout.HORIZONTAL);
        lanRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lanLabel = tv("局域网监听（0.0.0.0）", 15, text, true);
        lanLabel.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        lanRow.addView(lanLabel);
        Switch sw = new Switch(this);
        sw.setChecked(Store.getBool("lan", false));
        sw.setOnCheckedChangeListener((button, checked) -> {
            Store.putBool("lan", checked);
            toast(checked ? "已开启：同网设备可访问，请务必设置 API Key，重启服务生效"
                    : "已关闭：仅本机访问，重启服务生效");
        });
        lanRow.addView(sw);
        lan.addView(lanRow);
        lan.addView(tv("默认只监听 127.0.0.1。开启后同一 Wi-Fi 下的设备都能调用你的账号额度，务必设置下方 API Key。",
                13, warning, false));
        inner.addView(lan);

        LinearLayout key = cardLayout();
        String existing = Store.getSecret("local_api_key");
        key.addView(tv("本地 API Key", 15, text, true));
        key.addView(tv(existing == null || existing.isEmpty()
                ? "未设置：本地请求不校验（仅本机监听时可接受）"
                : "已设置：请求需带 Authorization: Bearer <key>", 13, muted, false));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);
        Button setKey = btn(existing == null || existing.isEmpty() ? "设置 API Key" : "更换 API Key", false);
        setKey.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        setKey.setOnClickListener(v -> setApiKey());
        row.addView(setKey);
        if (existing != null && !existing.isEmpty()) {
            Button clear = btn("清除", false);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
            clp.setMargins(dp(8), 0, 0, 0);
            clear.setLayoutParams(clp);
            clear.setOnClickListener(v -> {
                Store.removeSecret("local_api_key");
                toast("API Key 已清除");
                buildUi();
            });
            row.addView(clear);
        }
        key.addView(row);
        inner.addView(key);

        LinearLayout usage = cardLayout();
        usage.addView(tv("客户端填法", 15, text, true));
        usage.addView(tv("Base URL: " + baseUrl() + "\nAPI Key: 上面设置的（没设就随便填）\n模型: 见「模型」页，如 deepseek-chat",
                14, muted, false));
        inner.addView(usage);
        return page(inner);
    }

    private void setApiKey() {
        EditText input = new EditText(this);
        input.setHint("输入你自己定的 API Key（至少 8 位）");
        input.setPadding(dp(16), dp(16), dp(16), dp(16));
        new AlertDialog.Builder(this)
                .setTitle("设置本地 API Key")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String v = input.getText().toString().trim();
                    if (v.length() < 8) { toast("至少 8 位"); return; }
                    Store.putSecret("local_api_key", v);
                    toast("已设置");
                    buildUi();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 日志 ----------
    private View logsPage() {
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("日志", 20, text, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(title);
        Button refresh = btn("刷新", false);
        refresh.setOnClickListener(v -> buildUi());
        head.addView(refresh);
        inner.addView(head);
        TextView sub = tv("只记时间/模型/状态/耗时，不记 token 与对话内容。", 13, muted, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        inner.addView(sub);
        LinearLayout c = cardLayout();
        List<String> logs = Store.logSnapshot();
        if (logs.isEmpty()) {
            c.addView(tv("暂无请求。启动服务后用测试聊天或外部客户端发一条。", 14, muted, false));
        } else {
            for (String line : logs) {
                TextView t = tv(line, 13, text, false);
                t.setPadding(0, dp(4), 0, dp(4));
                c.addView(t);
            }
        }
        inner.addView(c);
        return page(inner);
    }

    // ---------- 设置 / 关于 ----------
    private View settingsPage() {
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.addView(tv("设置", 20, text, true));
        TextView sub = tv("主题与桌面版一致：深色蓝紫 / 浅色米白鼠尾草绿。", 13, muted, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        inner.addView(sub);

        LinearLayout theme = cardLayout();
        theme.addView(tv("外观主题", 15, text, true));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);
        String[][] options = {{"system", "跟随系统"}, {"light", "浅色"}, {"dark", "深色"}};
        String current = Store.getStr("theme", "system");
        for (String[] opt : options) {
            Button b = btn(opt[1], opt[0].equals(current));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.setMargins(0, 0, dp(8), 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> {
                Store.putStr("theme", opt[0]);
                buildUi();
            });
            row.addView(b);
        }
        theme.addView(row);
        inner.addView(theme);

        LinearLayout about = cardLayout();
        about.addView(tv("关于", 16, text, true));
        about.addView(tv("Chat2API Android v1.0\n"
                + "移植自开源项目 xiaoY233/Chat2API（GPL-3.0），界面沿用桌面版主题与命名，"
                + "针对手机做了底部导航与单列卡片适配。安卓源码见 GitHub: grank473/chat2api-android。\n\n"
                + "已移植：DeepSeek、GLM、Kimi、Qwen AI（国际），流式 + 非流式。\n"
                + "暂未移植：MiniMax、千问国内版、Z.ai、Perplexity、MiMo。\n"
                + "不支持：tool calling、图片/文件上传、多账号轮换。\n\n"
                + "风险：用自己账号网页登录态转 API 可能违反各平台条款，有封号/限流风险，重要账号慎用。"
                + "Token 只存本机 Keystore 加密存储，只发送到各平台官方域名。",
                14, muted, false));
        inner.addView(about);
        return page(inner);
    }

    private void showRiskDialog() {
        new AlertDialog.Builder(this)
                .setTitle("使用前须知")
                .setMessage("Chat2API 把你自己在 DeepSeek / GLM / Kimi / Qwen AI 官方网页端的登录态，"
                        + "转换成本地 OpenAI 兼容 API。\n\n"
                        + "这可能违反各平台服务条款，有封号、限流、登录态失效的风险，重要账号慎用，小号优先。\n\n"
                        + "Token 只保存在本机（Android Keystore 加密），只发送到各平台官方域名。")
                .setPositiveButton("知道了", (d, w) -> Store.putBool("risk_ack", true))
                .setCancelable(false)
                .show();
    }
}
