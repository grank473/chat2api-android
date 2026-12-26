package net.mfvpn46.chat2api;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

/**
 * Provider web protocols ported from xiaoY233/Chat2API (GPL-3.0)
 * src/main/proxy/adapters/{deepseek,glm,kimi,qwen-ai}.ts.
 * Only official provider domains are contacted; tokens are never logged.
 */
final class Providers {
    interface Sink {
        void reasoning(String s);
        void content(String s);
    }

    static final String[][] MODELS = {
            {"deepseek-chat", "deepseek"},
            {"deepseek-reasoner", "deepseek"},
            {"deepseek-chat-search", "deepseek"},
            {"deepseek-v4-pro", "deepseek"},
            {"glm", "glm"},
            {"glm-think", "glm"},
            {"kimi-k2.5", "kimi"},
            {"kimi-k2.6", "kimi"},
            {"kimi-k2.5-think", "kimi"},
            {"kimi-k2.5-search", "kimi"},
            {"qwen3.7-max", "qwen-ai"},
            {"qwen3.7-max-thinking", "qwen-ai"},
            {"qwen3.6-plus", "qwen-ai"},
            {"qwen3-coder-plus", "qwen-ai"},
    };

    static String providerOf(String model) {
        String m = model.toLowerCase();
        if (m.startsWith("deepseek")) return "deepseek";
        if (m.startsWith("glm")) return "glm";
        if (m.startsWith("kimi")) return "kimi";
        if (m.startsWith("qwen")) return "qwen-ai";
        return null;
    }

    static void chat(Context ctx, String model, JSONArray messages, boolean webSearch,
                     boolean reasoning, Sink sink) throws Exception {
        String provider = providerOf(model);
        if (provider == null) throw new Exception("未知模型: " + model + "（用 GET /v1/models 看可用模型）");
        String token = Store.getSecret("token_" + provider);
        if (token == null || token.isEmpty()) {
            throw new Exception(provider + " 未登录，请先在 App 里登录该服务商");
        }
        switch (provider) {
            case "deepseek": deepseek(ctx, model, messages, webSearch, reasoning, token, sink); break;
            case "glm": glm(model, messages, webSearch, reasoning, token, sink); break;
            case "kimi": kimi(model, messages, webSearch, reasoning, token, sink); break;
            case "qwen-ai": qwenAiWeb(ctx, model, messages, reasoning, token, sink); break;
            default: throw new Exception("未移植的服务商: " + provider);
        }
    }

    // ---------- shared helpers ----------

    static String textOf(Object content) {
        if (content == null) return "";
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray arr = (JSONArray) content;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject part = arr.optJSONObject(i);
                if (part != null && "text".equals(part.optString("type"))) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(part.optString("text"));
                }
            }
            return sb.toString();
        }
        return String.valueOf(content);
    }

    private static HttpURLConnection open(String url, String method, Map<String, String> headers,
                                          byte[] body, int readTimeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(readTimeoutMs);
        conn.setInstanceFollowRedirects(false);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            conn.setRequestProperty(e.getKey(), e.getValue());
        }
        if (body != null) {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = conn.getOutputStream()) { os.write(body); }
        }
        return conn;
    }

    private static InputStream streamOf(HttpURLConnection conn) throws Exception {
        InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) return new java.io.ByteArrayInputStream(new byte[0]);
        String enc = conn.getContentEncoding();
        if (enc != null && enc.toLowerCase().contains("gzip")) return new GZIPInputStream(in);
        return in;
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        try (InputStream in = streamOf(conn)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }

    private static JSONObject postJson(String url, Map<String, String> headers, JSONObject body)
            throws Exception {
        Map<String, String> h = new LinkedHashMap<>(headers);
        h.putIfAbsent("Content-Type", "application/json");
        HttpURLConnection conn = open(url, "POST", h,
                body.toString().getBytes(StandardCharsets.UTF_8), 30000);
        String text = readAll(conn);
        if (conn.getResponseCode() != 200) {
            throw new Exception("HTTP " + conn.getResponseCode() + ": " + abbrev(text));
        }
        return new JSONObject(text);
    }

    private static String abbrev(String s) {
        if (s == null) return "";
        s = s.replaceAll("\\s+", " ");
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    // ---------- DeepSeek ----------

    private static Map<String, String> dsHeaders(String token) {
        return headers(
                "Accept", "*/*",
                "Accept-Encoding", "gzip",
                "Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8",
                "Authorization", "Bearer " + token,
                "Origin", "https://chat.deepseek.com",
                "Referer", "https://chat.deepseek.com/",
                "User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/148.0.0.0 Safari/537.36",
                "X-App-Version", "2.0.0",
                "X-Client-Locale", "zh_CN",
                "X-Client-Platform", "web",
                "x-Client-Timezone-Offset", "28800",
                "X-Client-Version", "2.0.0");
    }

    private static String dsAccessToken(String userToken) throws Exception {
        HttpURLConnection conn = open("https://chat.deepseek.com/api/v0/users/current",
                "GET", dsHeaders(userToken), null, 30000);
        String text = readAll(conn);
        if (conn.getResponseCode() == 401 || conn.getResponseCode() == 403) {
            throw new Exception("DeepSeek token 无效或已过期，请重新登录");
        }
        if (conn.getResponseCode() != 200) {
            throw new Exception("DeepSeek 获取 token 失败 HTTP " + conn.getResponseCode());
        }
        JSONObject data = new JSONObject(text);
        JSONObject biz = data.optJSONObject("data") != null
                ? data.optJSONObject("data").optJSONObject("biz_data") : data.optJSONObject("biz_data");
        if (biz == null || biz.optString("token").isEmpty()) {
            throw new Exception("DeepSeek 获取 token 失败: " + abbrev(text));
        }
        return biz.optString("token");
    }

    private static JSONObject dsBiz(JSONObject data) {
        JSONObject d = data.optJSONObject("data");
        if (d != null && d.optJSONObject("biz_data") != null) return d.optJSONObject("biz_data");
        return data.optJSONObject("biz_data");
    }

    private static String dsPrompt(JSONArray messages) {
        // Same merge as deepseek.ts messagesToPrompt (non-multi-turn).
        StringBuilder out = new StringBuilder();
        String curRole = null; StringBuilder curText = new StringBuilder();
        java.util.List<String[]> blocks = new java.util.ArrayList<>();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role", "user");
            String text = textOf(m.opt("content"));
            if (role.equals(curRole)) {
                curText.append("\n\n").append(text);
            } else {
                if (curRole != null) blocks.add(new String[]{curRole, curText.toString()});
                curRole = role; curText = new StringBuilder(text);
            }
        }
        if (curRole != null) blocks.add(new String[]{curRole, curText.toString()});
        for (int i = 0; i < blocks.size(); i++) {
            String role = blocks.get(i)[0], text = blocks.get(i)[1];
            if (role.equals("assistant")) out.append("<｜Assistant｜>").append(text).append("<｜end of sentence｜>");
            else if (i > 0) out.append("<｜User｜>").append(text);
            else out.append(text);
        }
        return out.toString();
    }

    private static void deepseek(Context ctx, String model, JSONArray messages, boolean webSearch,
                                 boolean reasoning, String userToken, Sink sink) throws Exception {
        String token = dsAccessToken(userToken);
        JSONObject sessionResp = postJson("https://chat.deepseek.com/api/v0/chat_session/create",
                dsHeaders(token), new JSONObject());
        JSONObject biz = dsBiz(sessionResp);
        String sessionId = biz != null && biz.optJSONObject("chat_session") != null
                ? biz.optJSONObject("chat_session").optString("id") : "";
        if (sessionId.isEmpty()) throw new Exception("DeepSeek 创建会话失败: " + abbrev(sessionResp.toString()));

        JSONObject chalResp = postJson("https://chat.deepseek.com/api/v0/chat/create_pow_challenge",
                dsHeaders(token), new JSONObject().put("target_path", "/api/v0/chat/completion"));
        JSONObject chalBiz = dsBiz(chalResp);
        JSONObject challenge = chalBiz != null ? chalBiz.optJSONObject("challenge") : null;
        if (challenge == null) throw new Exception("DeepSeek 获取 PoW challenge 失败");
        String algorithm = challenge.optString("algorithm");
        if (!"DeepSeekHashV1".equals(algorithm)) throw new Exception("不支持的 PoW 算法: " + algorithm);
        long answer = PowSolver.solve(ctx, challenge.optString("challenge"),
                challenge.optString("salt"), challenge.optLong("expire_at"),
                challenge.optLong("difficulty"));
        JSONObject pow = new JSONObject()
                .put("algorithm", algorithm)
                .put("challenge", challenge.optString("challenge"))
                .put("salt", challenge.optString("salt"))
                .put("answer", answer)
                .put("signature", challenge.optString("signature"))
                .put("target_path", "/api/v0/chat/completion");
        String powHeader = Base64.encodeToString(
                pow.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);

        String lower = model.toLowerCase();
        boolean expert = lower.contains("deepseek-v4-pro") || lower.contains("expert");
        boolean search = webSearch || lower.contains("search");
        boolean thinking = reasoning || lower.contains("think") || lower.contains("r1")
                || lower.contains("reasoner");
        JSONObject body = new JSONObject()
                .put("chat_session_id", sessionId)
                .put("parent_message_id", JSONObject.NULL)
                .put("prompt", dsPrompt(messages))
                .put("model_type", expert ? "expert" : "default")
                .put("ref_file_ids", new JSONArray())
                .put("search_enabled", search)
                .put("thinking_enabled", thinking)
                .put("preempt", false);
        Map<String, String> h = dsHeaders(token);
        h.put("Referer", "https://chat.deepseek.com/a/chat/s/" + sessionId);
        h.put("X-Ds-Pow-Response", powHeader);
        h.put("Content-Type", "application/json");
        HttpURLConnection conn = open("https://chat.deepseek.com/api/v0/chat/completion",
                "POST", h, body.toString().getBytes(StandardCharsets.UTF_8), 180000);
        if (conn.getResponseCode() != 200) {
            throw new Exception("DeepSeek 对话失败 HTTP " + conn.getResponseCode()
                    + ": " + abbrev(readAll(conn)));
        }
        // SSE parse, ported from deepseek-stream.ts processChunk (content/thinking paths).
        String currentPath = "";
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(streamOf(conn), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.equals("[DONE]") || data.isEmpty()) continue;
                JSONObject chunk;
                try { chunk = new JSONObject(data); } catch (Exception e) { continue; }
                Object v = chunk.opt("v");
                if (v instanceof JSONObject && ((JSONObject) v).optJSONObject("response") != null) {
                    JSONObject resp = ((JSONObject) v).optJSONObject("response");
                    currentPath = resp.optBoolean("thinking_enabled") ? "thinking" : "content";
                    JSONArray fragments = resp.optJSONArray("fragments");
                    if (fragments != null) {
                        for (int i = 0; i < fragments.length(); i++) {
                            JSONObject f = fragments.optJSONObject(i);
                            if (f == null) continue;
                            String content = f.optString("content");
                            if (content.isEmpty()) continue;
                            if ("THINK".equals(f.optString("type"))) sink.reasoning(content);
                            else if ("ANSWER".equals(f.optString("type"))
                                    || "RESPONSE".equals(f.optString("type"))) sink.content(content);
                        }
                    }
                    continue;
                }
                if ("response/fragments".equals(chunk.optString("p")) && v instanceof JSONArray) {
                    JSONArray fragments = (JSONArray) v;
                    for (int i = 0; i < fragments.length(); i++) {
                        JSONObject f = fragments.optJSONObject(i);
                        if (f == null) continue;
                        String content = f.optString("content");
                        if (content.isEmpty()) continue;
                        if ("THINK".equals(f.optString("type"))) {
                            currentPath = "thinking"; sink.reasoning(content);
                        } else if ("ANSWER".equals(f.optString("type"))
                                || "RESPONSE".equals(f.optString("type"))) {
                            currentPath = "content"; sink.content(content);
                        }
                    }
                    continue;
                }
                String p = chunk.optString("p");
                if (p.equals("response/search_status") || p.equals("response/search_results")
                        || p.matches("response/fragments/-?\\d+/results")) continue;
                String content = "";
                if (v instanceof String) content = (String) v;
                else if (v instanceof JSONArray) {
                    StringBuilder sb = new StringBuilder();
                    JSONArray arr = (JSONArray) v;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject e = arr.optJSONObject(i);
                        if (e != null && e.opt("v") instanceof JSONArray) {
                            JSONArray inner = e.optJSONArray("v");
                            for (int j = 0; j < inner.length(); j++) {
                                JSONObject iv = inner.optJSONObject(j);
                                if (iv != null) sb.append(iv.optString("content"));
                            }
                        }
                    }
                    content = sb.toString();
                }
                if (content.isEmpty()) continue;
                content = content.replace("FINISHED", "");
                if (content.isEmpty()) continue;
                if ("thinking".equals(currentPath)) sink.reasoning(content);
                else sink.content(content);
            }
        } finally {
            conn.disconnect();
        }
    }

    // ---------- GLM ----------

    private static String md5(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String[] glmSign() throws Exception {
        String a = String.valueOf(System.currentTimeMillis());
        int t = a.length();
        int sum = 0;
        for (int i = 0; i < t; i++) sum += a.charAt(i) - '0';
        int i2 = sum - (a.charAt(t - 2) - '0');
        String timestamp = a.substring(0, t - 2) + (i2 % 10) + a.substring(t - 1);
        String nonce = UUID.randomUUID().toString();
        String sign = md5(timestamp + "-" + nonce + "-" + ProtoConsts.GLM_SIGN_SECRET);
        return new String[]{timestamp, nonce, sign};
    }

    private static Map<String, String> glmHeaders(String token) throws Exception {
        String[] sign = glmSign();
        return headers(
                "Accept", "text/event-stream",
                "Accept-Encoding", "gzip",
                "Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8",
                "App-Name", "chatglm",
                "Authorization", "Bearer " + token,
                "Content-Type", "application/json",
                "Origin", "https://chatglm.cn",
                "Referer", "https://chatglm.cn/",
                "User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0",
                "X-App-Fr", "browser_extension",
                "X-App-Platform", "pc",
                "X-App-Version", "0.0.1",
                "X-Device-Id", UUID.randomUUID().toString(),
                "X-Lang", "zh",
                "X-Nonce", sign[1],
                "X-Request-Id", UUID.randomUUID().toString(),
                "X-Sign", sign[2],
                "X-Timestamp", sign[0]);
    }

    private static String glmAccessToken(String refreshToken) throws Exception {
        JSONObject resp = postJson("https://chatglm.cn/chatglm/user-api/user/refresh",
                glmHeaders(refreshToken), new JSONObject());
        int code = resp.has("code") ? resp.optInt("code", -1) : resp.optInt("status", -1);
        if (code != 0) {
            throw new Exception("GLM token 刷新失败: " + resp.optString("message", "请重新登录"));
        }
        JSONObject result = resp.optJSONObject("result");
        if (result == null) throw new Exception("GLM token 刷新无结果");
        String newRefresh = result.optString("refresh_token");
        if (!newRefresh.isEmpty() && !newRefresh.equals(refreshToken)) {
            Store.putSecret("token_glm", newRefresh);
        }
        return result.optString("access_token");
    }

    private static void glm(String model, JSONArray messages, boolean webSearch,
                            boolean reasoning, String refreshToken, Sink sink) throws Exception {
        String token = glmAccessToken(refreshToken);
        StringBuilder text = new StringBuilder();
        if (messages.length() == 1) {
            text.append(textOf(messages.optJSONObject(0).opt("content")));
        } else {
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m == null) continue;
                String role = m.optString("role", "user");
                String label = role.equals("system") ? "System"
                        : role.equals("assistant") ? "Assistant" : "User";
                text.append(label).append(": ").append(textOf(m.opt("content"))).append("\n\n");
            }
            text.append("Assistant: ");
        }
        String lower = model.toLowerCase();
        String chatMode = "";
        if (reasoning || lower.contains("think") || lower.contains("zero")) chatMode = "zero";
        JSONObject meta = new JSONObject()
                .put("channel", "")
                .put("draft_id", "")
                .put("if_plus_model", true)
                .put("input_question_type", "xxxx")
                .put("is_networking", webSearch)
                .put("is_test", false)
                .put("platform", "pc")
                .put("quote_log_id", "")
                .put("cogview", new JSONObject().put("rm_label_watermark", false));
        if (!chatMode.isEmpty()) meta.put("chat_mode", chatMode);
        JSONObject body = new JSONObject()
                .put("assistant_id", "65940acff94777010aa6b796")
                .put("conversation_id", "")
                .put("project_id", "")
                .put("chat_type", "user_chat")
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user")
                        .put("content", new JSONArray().put(new JSONObject()
                                .put("type", "text").put("text", text.toString())))))
                .put("meta_data", meta);
        HttpURLConnection conn = open("https://chatglm.cn/chatglm/backend-api/assistant/stream",
                "POST", glmHeaders(token),
                body.toString().getBytes(StandardCharsets.UTF_8), 180000);
        if (conn.getResponseCode() != 200) {
            throw new Exception("GLM 对话失败 HTTP " + conn.getResponseCode()
                    + ": " + abbrev(readAll(conn)));
        }
        // SSE: parts are cumulative per logic_id; emit diffs (glm.ts handleStream).
        Map<String, JSONObject> cachedParts = new LinkedHashMap<>();
        String sentContent = "", sentReasoning = "";
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(streamOf(conn), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.isEmpty() || data.equals("[DONE]")) continue;
                JSONObject result;
                try { result = new JSONObject(data); } catch (Exception e) { continue; }
                String status = result.optString("status");
                if (status.equals("finish") || status.equals("intervene")) {
                    if (status.equals("intervene")) {
                        JSONObject err = result.optJSONObject("last_error");
                        if (err != null && !err.optString("intervene_text").isEmpty()) {
                            sink.content("\n\n" + err.optString("intervene_text"));
                        }
                    }
                    break;
                }
                JSONArray parts = result.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part != null) cachedParts.put(part.optString("logic_id", "p" + i), part);
                    }
                }
                StringBuilder fullText = new StringBuilder();
                StringBuilder fullReasoning = new StringBuilder();
                for (JSONObject part : cachedParts.values()) {
                    JSONArray content = part.optJSONArray("content");
                    if (content == null) continue;
                    StringBuilder partText = new StringBuilder();
                    StringBuilder partReasoning = new StringBuilder();
                    for (int i = 0; i < content.length(); i++) {
                        JSONObject value = content.optJSONObject(i);
                        if (value == null) continue;
                        String type = value.optString("type");
                        if (type.equals("text")) partText.append(value.optString("text"));
                        else if (type.equals("think")) partReasoning.append(value.optString("think"));
                        else if (type.equals("code")) {
                            partText.append("```python\n").append(value.optString("code"));
                            if ("finish".equals(part.optString("status"))) partText.append("\n```\n");
                        } else if (type.equals("execution_output")
                                && "finish".equals(part.optString("status"))) {
                            partText.append(value.optString("content")).append('\n');
                        } else if (type.equals("image") && "finish".equals(part.optString("status"))) {
                            JSONArray imgs = value.optJSONArray("image");
                            if (imgs != null) {
                                for (int j = 0; j < imgs.length(); j++) {
                                    JSONObject img = imgs.optJSONObject(j);
                                    if (img != null && img.optString("image_url").startsWith("http")) {
                                        partText.append("![image](")
                                                .append(img.optString("image_url")).append(")");
                                    }
                                }
                                partText.append('\n');
                            }
                        }
                    }
                    if (partText.length() > 0) {
                        if (fullText.length() > 0) fullText.append('\n');
                        fullText.append(partText);
                    }
                    if (partReasoning.length() > 0) {
                        if (fullReasoning.length() > 0) fullReasoning.append('\n');
                        fullReasoning.append(partReasoning);
                    }
                }
                String fr = fullReasoning.toString(), ft = fullText.toString();
                if (fr.length() > sentReasoning.length() && fr.startsWith(sentReasoning)) {
                    sink.reasoning(fr.substring(sentReasoning.length()));
                    sentReasoning = fr;
                }
                if (ft.length() > sentContent.length() && ft.startsWith(sentContent)) {
                    sink.content(ft.substring(sentContent.length()));
                    sentContent = ft;
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    // ---------- Kimi ----------

    private static String kimiPrompt(JSONArray messages) {
        String system = "";
        java.util.List<JSONObject> others = new java.util.ArrayList<>();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            if ("system".equals(m.optString("role"))) system = textOf(m.opt("content"));
            else others.add(m);
        }
        StringBuilder content = new StringBuilder();
        if (!system.isEmpty()) content.append("system:").append(system).append('\n');
        if (others.size() < 2) {
            for (JSONObject m : others) content.append(textOf(m.opt("content"))).append('\n');
        } else {
            for (int i = 0; i < others.size(); i++) {
                if (i == others.size() - 1) {
                    content.append("system:Focus on the latest message from user\n");
                }
                JSONObject m = others.get(i);
                content.append(m.optString("role", "user")).append(':')
                        .append(textOf(m.opt("content"))).append('\n');
            }
        }
        return content.toString();
    }

    private static void kimi(String model, JSONArray messages, boolean webSearch,
                             boolean reasoning, String token, Sink sink) throws Exception {
        String lower = model.toLowerCase();
        boolean thinking = reasoning || lower.contains("think") || lower.contains("r1");
        boolean search = webSearch || lower.contains("search");
        String scenario = lower.contains("k2.6") ? "SCENARIO_K2D6" : "SCENARIO_K2D5";
        JSONObject payload = new JSONObject()
                .put("scenario", scenario)
                .put("chat_id", "")
                .put("tools", search
                        ? new JSONArray().put(new JSONObject()
                                .put("type", "TOOL_TYPE_SEARCH").put("search", new JSONObject()))
                        : new JSONArray())
                .put("message", new JSONObject()
                        .put("parent_id", "")
                        .put("role", "user")
                        .put("blocks", new JSONArray().put(new JSONObject()
                                .put("message_id", "")
                                .put("text", new JSONObject()
                                        .put("content", kimiPrompt(messages)))))
                        .put("scenario", scenario))
                .put("options", new JSONObject().put("thinking", thinking));
        byte[] json = payload.toString().getBytes(StandardCharsets.UTF_8);
        byte[] frame = new byte[5 + json.length];
        frame[0] = 0;
        frame[1] = (byte) (json.length >>> 24);
        frame[2] = (byte) (json.length >>> 16);
        frame[3] = (byte) (json.length >>> 8);
        frame[4] = (byte) json.length;
        System.arraycopy(json, 0, frame, 5, json.length);
        Map<String, String> h = headers(
                "Accept", "*/*",
                "Accept-Encoding", "gzip",
                "Accept-Language", "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7",
                "Authorization", "Bearer " + token,
                "Cache-Control", "no-cache",
                "Content-Type", "application/connect+json",
                "Origin", "https://www.kimi.com",
                "Referer", "https://www.kimi.com/",
                "User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        HttpURLConnection conn = open(
                "https://www.kimi.com/apiv2/kimi.gateway.chat.v1.ChatService/Chat",
                "POST", h, frame, 180000);
        if (conn.getResponseCode() == 401) throw new Exception("Kimi token 无效或已过期，请重新登录");
        if (conn.getResponseCode() != 200) {
            throw new Exception("Kimi 对话失败 HTTP " + conn.getResponseCode()
                    + ": " + abbrev(readAll(conn)));
        }
        // Connect/gRPC-web frames: 1 byte flag + 4 byte BE length + JSON (kimi.ts).
        String phase = "";
        try (InputStream in = streamOf(conn)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            boolean done = false;
            while (!done && (n = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, n);
                byte[] data = buffer.toByteArray();
                int offset = 0;
                while (offset + 5 <= data.length) {
                    int length = ((data[offset + 1] & 0xff) << 24)
                            | ((data[offset + 2] & 0xff) << 16)
                            | ((data[offset + 3] & 0xff) << 8)
                            | (data[offset + 4] & 0xff);
                    if (offset + 5 + length > data.length) break;
                    String text = new String(data, offset + 5, length, StandardCharsets.UTF_8);
                    offset += 5 + length;
                    if (text.trim().isEmpty()) continue;
                    JSONObject msg;
                    try { msg = new JSONObject(text); } catch (Exception e) { continue; }
                    if (msg.optJSONObject("error") != null) {
                        throw new Exception("Kimi API 错误: "
                                + msg.optJSONObject("error").optString("message", abbrev(text)));
                    }
                    if (msg.has("heartbeat")) continue;
                    JSONObject block = msg.optJSONObject("block");
                    if (block != null) {
                        JSONObject multi = block.optJSONObject("multiStage");
                        if (multi != null) {
                            JSONArray stages = multi.optJSONArray("stages");
                            if (stages != null && stages.length() > 0) {
                                JSONObject first = stages.optJSONObject(0);
                                if (first != null && "STAGE_NAME_THINKING".equals(first.optString("name"))) {
                                    phase = "completed".equals(first.optString("status"))
                                            ? "answer" : "thinking";
                                }
                            }
                        }
                        JSONObject textObj = block.optJSONObject("text");
                        if (textObj != null) {
                            if ("thinking".equals(textObj.optString("flags"))) phase = "thinking";
                            else if ("answer".equals(textObj.optString("flags"))) phase = "answer";
                        }
                    }
                    String op = msg.optString("op");
                    if ((op.equals("set") || op.equals("append")) && block != null) {
                        String mask = msg.optString("mask");
                        if (mask.contains("block.think")) {
                            JSONObject think = block.optJSONObject("think");
                            if (think != null && !think.optString("content").isEmpty()) {
                                sink.reasoning(think.optString("content"));
                            }
                        } else if (mask.contains("block.text")) {
                            JSONObject textObj = block.optJSONObject("text");
                            if (textObj != null && !textObj.optString("content").isEmpty()) {
                                sink.content(textObj.optString("content"));
                            }
                        } else {
                            JSONObject textObj = block.optJSONObject("text");
                            if (textObj != null && !textObj.optString("content").isEmpty()) {
                                if ("thinking".equals(phase)) sink.reasoning(textObj.optString("content"));
                                else sink.content(textObj.optString("content"));
                            }
                        }
                    }
                    if (msg.has("done")) done = true;
                }
                buffer.reset();
                if (offset < data.length) buffer.write(data, offset, data.length - offset);
            }
        } finally {
            conn.disconnect();
        }
    }

    // ---------- Qwen AI (International) ----------

    private static Map<String, String> qwenHeaders(String token, String chatId) {
        Map<String, String> h = headers(
                "Accept", "application/json",
                "Accept-Encoding", "gzip",
                "Accept-Language", "zh-CN,zh;q=0.9",
                "Authorization", "Bearer " + token,
                "Content-Type", "application/json",
                "Origin", "https://chat.qwen.ai",
                "User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36",
                "Version", "0.2.7",
                "X-Request-Id", UUID.randomUUID().toString(),
                "bx-v", "2.5.36",
                "bx-umidtoken", ProtoConsts.QWEN_BX_UMID,
                "bx-ua", ProtoConsts.QWEN_BX_UA,
                "source", "web");
        if (chatId != null) h.put("Referer", "https://chat.qwen.ai/c/" + chatId);
        String cookies = Store.getSecret("cookies_qwen-ai");
        if (cookies != null && !cookies.isEmpty()) h.put("Cookie", cookies);
        return h;
    }

    private static String qwenModelId(String model) {
        String m = model;
        if (m.endsWith("-thinking")) m = m.substring(0, m.length() - 9);
        else if (m.endsWith("-fast")) m = m.substring(0, m.length() - 5);
        switch (m.toLowerCase()) {
            case "qwen": case "qwen3": case "qwen3.7": return "qwen3.7-max";
            case "qwen3.6": return "qwen3.6-plus";
            case "qwen3.6-35b": return "qwen3.6-35b-a3b";
            case "qwen3-coder": return "qwen3-coder-plus";
            default: return m;
        }
    }

    private static void qwenAi(String model, JSONArray messages, boolean reasoning,
                               String token, Sink sink) throws Exception {
        String modelId = qwenModelId(model);
        boolean thinking = reasoning || model.endsWith("-thinking")
                || model.toLowerCase().contains("think");
        if (model.endsWith("-fast")) thinking = false;

        JSONObject createResp = postJson("https://chat.qwen.ai/api/v2/chats/new",
                qwenHeaders(token, null),
                new JSONObject()
                        .put("title", "OpenAI_API_Chat")
                        .put("models", new JSONArray().put(modelId))
                        .put("chat_mode", "normal")
                        .put("chat_type", "t2t")
                        .put("timestamp", System.currentTimeMillis())
                        .put("project_id", ""));
        JSONObject data = createResp.optJSONObject("data");
        String chatId = data != null ? data.optString("id") : "";
        if (chatId.isEmpty()) {
            throw new Exception("Qwen AI 创建会话失败（token/cookie 可能已过期）: "
                    + abbrev(createResp.toString()));
        }

        String system = "";
        StringBuilder transcript = new StringBuilder();
        int nonSystem = 0;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            if ("system".equals(m.optString("role"))) {
                if (!system.isEmpty()) system += "\n\n";
                system += textOf(m.opt("content"));
            } else nonSystem++;
        }
        String userContent;
        if (nonSystem <= 1) {
            userContent = "";
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m != null && "user".equals(m.optString("role"))) {
                    userContent = textOf(m.opt("content"));
                }
            }
        } else {
            // Upstream only sends the last user message; keep history as transcript instead.
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m == null || "system".equals(m.optString("role"))) continue;
                String label = "assistant".equals(m.optString("role")) ? "Assistant" : "User";
                transcript.append(label).append(": ").append(textOf(m.opt("content"))).append("\n\n");
            }
            transcript.append("Assistant: ");
            userContent = transcript.toString();
        }
        if (!system.isEmpty()) userContent = system + "\n\nUser: " + userContent;

        long ts = System.currentTimeMillis() / 1000;
        JSONObject feature = new JSONObject()
                .put("thinking_enabled", thinking)
                .put("output_schema", "phase")
                .put("research_mode", "normal")
                .put("auto_thinking", thinking)
                .put("thinking_format", "summary")
                .put("auto_search", false);
        JSONObject body = new JSONObject()
                .put("stream", true)
                .put("version", "2.1")
                .put("incremental_output", true)
                .put("chat_id", chatId)
                .put("chat_mode", "normal")
                .put("model", modelId)
                .put("parent_id", JSONObject.NULL)
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("fid", UUID.randomUUID().toString())
                        .put("parentId", JSONObject.NULL)
                        .put("childrenIds", new JSONArray().put(UUID.randomUUID().toString()))
                        .put("role", "user")
                        .put("content", userContent)
                        .put("user_action", "chat")
                        .put("files", new JSONArray())
                        .put("timestamp", ts)
                        .put("models", new JSONArray().put(modelId))
                        .put("chat_type", "t2t")
                        .put("feature_config", feature)
                        .put("extra", new JSONObject().put("meta",
                                new JSONObject().put("subChatType", "t2t")))
                        .put("sub_chat_type", "t2t")
                        .put("parent_id", JSONObject.NULL)))
                .put("timestamp", ts + 1);
        Map<String, String> h = qwenHeaders(token, chatId);
        h.put("x-accel-buffering", "no");
        HttpURLConnection conn = open(
                "https://chat.qwen.ai/api/v2/chat/completions?chat_id=" + chatId,
                "POST", h, body.toString().getBytes(StandardCharsets.UTF_8), 180000);
        if (conn.getResponseCode() != 200) {
            throw new Exception("Qwen AI 对话失败 HTTP " + conn.getResponseCode()
                    + ": " + abbrev(readAll(conn)));
        }
        String sentSummary = "";
        boolean gotContent = false;
        String firstRaw = "";
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(streamOf(conn), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    if (firstRaw.isEmpty() && !line.trim().isEmpty()) firstRaw = line.trim();
                    continue;
                }
                String d = line.substring(5).trim();
                if (d.isEmpty() || d.equals("[DONE]")) continue;
                if (firstRaw.isEmpty()) firstRaw = d;
                JSONObject event;
                try { event = new JSONObject(d); } catch (Exception e) { continue; }
                JSONArray choices = event.optJSONArray("choices");
                if (choices == null || choices.length() == 0) continue;
                JSONObject delta = choices.optJSONObject(0) != null
                        ? choices.optJSONObject(0).optJSONObject("delta") : null;
                if (delta == null) continue;
                String phase = delta.isNull("phase") ? "" : delta.optString("phase");
                String status = delta.optString("status");
                String content = delta.optString("content");
                if (phase.equals("think")) {
                    if (!status.equals("finished") && !content.isEmpty()) sink.reasoning(content);
                } else if (phase.equals("thinking_summary")) {
                    JSONObject extra = delta.optJSONObject("extra");
                    JSONObject summary = extra != null ? extra.optJSONObject("summary_thought") : null;
                    JSONArray sc = summary != null ? summary.optJSONArray("content") : null;
                    if (sc != null) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < sc.length(); i++) {
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(sc.optString(i));
                        }
                        String full = sb.toString();
                        if (full.length() > sentSummary.length() && full.startsWith(sentSummary)) {
                            sink.reasoning(full.substring(sentSummary.length()));
                            sentSummary = full;
                        }
                    }
                } else if (phase.equals("answer") || phase.isEmpty()) {
                    if (!content.isEmpty()) { gotContent = true; sink.content(content); }
                }
            }
        } finally {
            conn.disconnect();
        }
        if (!gotContent) {
            throw new Exception("Qwen AI 无内容返回，上游响应: " + abbrev(firstRaw)
                    + "（若提示游客/未登录/风控，请到供应商页重新登录真实账号）");
        }
    }

// ---------- Qwen AI via in-page WebView ----------
    // Direct HTTP gets Alibaba anti-bot punish (FAIL_SYS_USER_VALIDATE) because
    // bx-ua is a per-session fingerprint generated by the page's baxia JS.
    // Running the request inside a WebView on chat.qwen.ai lets that JS sign it.

    private static final Object QWEN_LOCK = new Object();
    private static android.webkit.WebView qwenWebView;

    private static final class QwenBridge {
        final Sink sink;
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        volatile String error;
        volatile boolean gotContent;
        QwenBridge(Sink sink) { this.sink = sink; }
        @android.webkit.JavascriptInterface public void chunk(String phase, String content) {
            if (content == null || content.isEmpty()) return;
            if ("think".equals(phase)) sink.reasoning(content);
            else { gotContent = true; sink.content(content); }
        }
        @android.webkit.JavascriptInterface public void fail(String e) { error = e; done.countDown(); }
        @android.webkit.JavascriptInterface public void finish() { done.countDown(); }
    }

    private static void qwenAiWeb(Context ctx, String model, JSONArray messages,
                                  boolean reasoning, String token, Sink sink) throws Exception {
        String modelId = qwenModelId(model);
        boolean thinking = reasoning || model.endsWith("-thinking")
                || model.toLowerCase().contains("think");
        if (model.endsWith("-fast")) thinking = false;

        // Build user content same as direct path.
        String system = "";
        StringBuilder transcript = new StringBuilder();
        int nonSystem = 0;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            if ("system".equals(m.optString("role"))) {
                if (!system.isEmpty()) system += "\n\n";
                system += textOf(m.opt("content"));
            } else nonSystem++;
        }
        String userContent;
        if (nonSystem <= 1) {
            userContent = "";
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m != null && "user".equals(m.optString("role"))) {
                    userContent = textOf(m.opt("content"));
                }
            }
        } else {
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m == null || "system".equals(m.optString("role"))) continue;
                String label = "assistant".equals(m.optString("role")) ? "Assistant" : "User";
                transcript.append(label).append(": ").append(textOf(m.opt("content"))).append("\n\n");
            }
            transcript.append("Assistant: ");
            userContent = transcript.toString();
        }
        if (!system.isEmpty()) userContent = system + "\n\nUser: " + userContent;

        long ts = System.currentTimeMillis() / 1000;
        JSONObject feature = new JSONObject()
                .put("thinking_enabled", thinking)
                .put("output_schema", "phase")
                .put("research_mode", "normal")
                .put("auto_thinking", thinking)
                .put("thinking_format", "summary")
                .put("auto_search", false);
        JSONObject body = new JSONObject()
                .put("stream", true)
                .put("version", "2.1")
                .put("incremental_output", true)
                .put("chat_mode", "normal")
                .put("model", modelId)
                .put("parent_id", JSONObject.NULL)
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("fid", UUID.randomUUID().toString())
                        .put("parentId", JSONObject.NULL)
                        .put("childrenIds", new JSONArray().put(UUID.randomUUID().toString()))
                        .put("role", "user")
                        .put("content", userContent)
                        .put("user_action", "chat")
                        .put("files", new JSONArray())
                        .put("timestamp", ts)
                        .put("models", new JSONArray().put(modelId))
                        .put("chat_type", "t2t")
                        .put("feature_config", feature)
                        .put("extra", new JSONObject().put("meta",
                                new JSONObject().put("subChatType", "t2t")))
                        .put("sub_chat_type", "t2t")
                        .put("parent_id", JSONObject.NULL)))
                .put("timestamp", ts + 1);
        JSONObject createBody = new JSONObject()
                .put("title", "OpenAI_API_Chat")
                .put("models", new JSONArray().put(modelId))
                .put("chat_mode", "normal")
                .put("chat_type", "t2t")
                .put("timestamp", System.currentTimeMillis())
                .put("project_id", "");

        String js = "(function(){"
            + "var token=" + JSONObject.quote(token) + ";"
            + "var createBody=" + JSONObject.quote(createBody.toString()) + ";"
            + "var body=JSON.parse(" + JSONObject.quote(body.toString()) + ");"
            + "try{localStorage.setItem('token',token);}catch(e){}"
            + "function hdr(x){x.setRequestHeader('Content-Type','application/json');"
            + "x.setRequestHeader('Authorization','Bearer '+token);"
            + "x.setRequestHeader('Version','0.2.7');x.setRequestHeader('source','web');"
            + "x.setRequestHeader('X-Request-Id',Math.random().toString(36).slice(2)+Date.now());}"
            + "var c=new XMLHttpRequest();c.open('POST','/api/v2/chats/new',true);hdr(c);"
            + "c.onload=function(){try{"
            + "var r=JSON.parse(c.responseText);"
            + "var id=r&&r.data&&r.data.id;"
            + "if(!id){AndroidQwen.fail('创建会话失败: '+c.responseText.slice(0,300));return;}"
            + "body.chat_id=id;"
            + "var x=new XMLHttpRequest();"
            + "x.open('POST','/api/v2/chat/completions?chat_id='+id,true);hdr(x);"
            + "x.setRequestHeader('x-accel-buffering','no');"
            + "var off=0,buf='',summary='';"
            + "function pump(){var t=x.responseText;buf+=t.slice(off);off=t.length;"
            + "var lines=buf.split('\\n');buf=lines.pop();"
            + "for(var i=0;i<lines.length;i++){var line=lines[i].trim();"
            + "if(line.indexOf('data:')!==0)continue;"
            + "var d=line.slice(5).trim();if(!d||d==='[DONE]')continue;"
            + "try{var ev=JSON.parse(d);var ch=ev.choices&&ev.choices[0];"
            + "if(!ch||!ch.delta)continue;var dl=ch.delta;"
            + "var phase=dl.phase||'';var content=dl.content||'';"
            + "if(phase==='think'){if(dl.status!=='finished'&&content)AndroidQwen.chunk('think',content);}"
            + "else if(phase==='thinking_summary'){var sc=dl.extra&&dl.extra.summary_thought&&dl.extra.summary_thought.content;"
            + "if(sc){var full=sc.join('\\n');if(full.length>summary.length&&full.indexOf(summary)===0){AndroidQwen.chunk('think',full.slice(summary.length));summary=full;}}}"
            + "else if(content){AndroidQwen.chunk('answer',content);}"
            + "}catch(e){}}}"
            + "x.onprogress=pump;"
            + "x.onload=function(){pump();"
            + "if(x.status!==200){AndroidQwen.fail('HTTP '+x.status+': '+x.responseText.slice(0,300));return;}"
            + "AndroidQwen.finish();};"
            + "x.onerror=function(){AndroidQwen.fail('网络错误');};"
            + "x.send(JSON.stringify(body));"
            + "}catch(e){AndroidQwen.fail(''+e);}};"
            + "c.onerror=function(){AndroidQwen.fail('创建会话网络错误');};"
            + "c.send(createBody);"
            + "})()";

        synchronized (QWEN_LOCK) {
            QwenBridge bridge = new QwenBridge(sink);
            java.util.concurrent.CountDownLatch pageReady = new java.util.concurrent.CountDownLatch(1);
            android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
            main.post(() -> {
                try {
                    if (qwenWebView == null) {
                        Context themed = new android.view.ContextThemeWrapper(
                                ctx.getApplicationContext(),
                                android.R.style.Theme_Material_Light_NoActionBar);
                        qwenWebView = new android.webkit.WebView(themed);
                        android.webkit.WebSettings ws = qwenWebView.getSettings();
                        ws.setJavaScriptEnabled(true);
                        ws.setDomStorageEnabled(true);
                        ws.setUserAgentString("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
                                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36");
                        android.webkit.CookieManager.getInstance().setAcceptCookie(true);
                        android.webkit.CookieManager.getInstance()
                                .setAcceptThirdPartyCookies(qwenWebView, true);
                    }
                    qwenWebView.removeJavascriptInterface("AndroidQwen");
                    qwenWebView.addJavascriptInterface(bridge, "AndroidQwen");
                    qwenWebView.setWebViewClient(new android.webkit.WebViewClient() {
                        @Override public void onPageFinished(android.webkit.WebView v, String url) {
                            // Give baxia anti-bot JS a moment to initialise.
                            main.postDelayed(() -> {
                                v.evaluateJavascript(js, null);
                                pageReady.countDown();
                            }, 1800);
                        }
                    });
                    qwenWebView.loadUrl("https://chat.qwen.ai/");
                } catch (Exception e) {
                    bridge.fail("WebView 初始化失败: " + e.getMessage());
                    pageReady.countDown();
                }
            });
            if (!bridge.done.await(240, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new Exception("Qwen AI 请求超时（240秒）");
            }
            if (bridge.error != null) throw new Exception("Qwen AI: " + bridge.error);
            if (!bridge.gotContent) {
                throw new Exception("Qwen AI 无内容返回（可能仍被风控，请在供应商页打开 Qwen "
                        + "登录页发一句话过验证后再试）");
            }
        }
    }

    private Providers() {}

}
