package net.mfvpn46.chat2api;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground service hosting the local OpenAI-compatible HTTP API. */
public class ApiService extends Service {
    static volatile boolean running;
    static volatile String bindInfo = "";
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private Thread acceptThread;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Store.init(this);
        try {
            // Android 14+: manifest declares specialUse type, must pass it explicitly
            // and hold FOREGROUND_SERVICE_SPECIAL_USE, else startForeground throws.
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, buildNotification(),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(1, buildNotification());
            }
        } catch (Exception e) {
            Store.log("前台服务启动失败: " + e);
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) startServer();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        stopServer();
        super.onDestroy();
    }

    private Notification buildNotification() {
        String channelId = "chat2api";
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "Chat2API 服务", NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        return builder.setContentTitle("Chat2API 本地 API 运行中")
                .setContentText(bindInfo.isEmpty() ? "http://127.0.0.1:8080/v1" : bindInfo)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setOngoing(true)
                .build();
    }

    private void startServer() {
        final int port = Store.getInt("port", 8080);
        final boolean lan = Store.getBool("lan", false);
        pool = Executors.newCachedThreadPool();
        acceptThread = new Thread(() -> {
            try {
                InetAddress addr = InetAddress.getByName(lan ? "0.0.0.0" : "127.0.0.1");
                serverSocket = new ServerSocket(port, 50, addr);
                running = true;
                bindInfo = "http://" + (lan ? "0.0.0.0" : "127.0.0.1") + ":" + port + "/v1";
                Store.log(time() + " 服务启动 " + bindInfo);
                while (running) {
                    Socket socket = serverSocket.accept();
                    pool.execute(() -> handle(socket));
                }
            } catch (Exception e) {
                if (running) Store.log(time() + " 服务异常: " + e.getMessage());
                running = false;
            }
        }, "chat2api-server");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void stopServer() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        if (pool != null) pool.shutdownNow();
        Store.log(time() + " 服务停止");
    }

    private static String time() {
        return new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
    }

    private void handle(Socket socket) {
        long started = System.currentTimeMillis();
        String model = "-";
        int status = 200;
        try {
            socket.setSoTimeout(300000);
            InputStream in = socket.getInputStream();
            // Read headers as raw bytes (Content-Length counts bytes, not chars).
            ByteArrayOutputStream headBuf = new ByteArrayOutputStream();
            int matched = 0;
            int b;
            while ((b = in.read()) >= 0) {
                headBuf.write(b);
                if ((matched == 0 && b == '\r') || (matched == 1 && b == '\n')
                        || (matched == 2 && b == '\r')) matched++;
                else if (matched == 3 && b == '\n') { matched = 4; break; }
                else matched = (b == '\r') ? 1 : 0;
                if (headBuf.size() > 65536) break;
            }
            String head = headBuf.toString("UTF-8");
            String[] headLines = head.split("\r\n");
            if (headLines.length == 0 || headLines[0].isEmpty()) { socket.close(); return; }
            String[] parts = headLines[0].split(" ");
            String method = parts.length > 0 ? parts[0] : "";
            String path = parts.length > 1 ? parts[1] : "/";
            int contentLength = 0;
            String auth = null;
            for (int i = 1; i < headLines.length; i++) {
                String line = headLines[i];
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if (name.equals("content-length")) {
                    try { contentLength = Integer.parseInt(value); } catch (Exception ignored) {}
                } else if (name.equals("authorization")) {
                    auth = value;
                }
            }
            String body = "";
            if (contentLength > 0) {
                byte[] buf = new byte[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(buf, read, contentLength - read);
                    if (n < 0) break;
                    read += n;
                }
                body = new String(buf, 0, read, StandardCharsets.UTF_8);
            }
            OutputStream out = socket.getOutputStream();

            if (method.equals("OPTIONS")) {
                writeResponse(out, 204, "text/plain", "", true);
                return;
            }

            String apiKey = Store.getSecret("local_api_key");
            boolean needAuth = apiKey != null && !apiKey.isEmpty()
                    && !path.equals("/") && !path.equals("/health");
            if (needAuth && !("Bearer " + apiKey).equals(auth)) {
                status = 401;
                writeJson(out, 401, errorJson("API Key 不正确（需要 Authorization: Bearer <key>）"));
                return;
            }

            String cleanPath = path.split("\\?")[0];
            if (method.equals("GET") && (cleanPath.equals("/") || cleanPath.equals("/health"))) {
                writeJson(out, 200, new JSONObject()
                        .put("status", "ok").put("service", "Chat2API Android")
                        .put("base_url", bindInfo).toString());
            } else if (method.equals("GET") && cleanPath.equals("/v1/models")) {
                JSONArray data = new JSONArray();
                for (String[] m : Providers.MODELS) {
                    if (!Store.hasToken(m[1])) continue;
                    data.put(new JSONObject().put("id", m[0]).put("object", "model")
                            .put("owned_by", m[1]));
                }
                writeJson(out, 200, new JSONObject().put("object", "list")
                        .put("data", data).toString());
            } else if (method.equals("POST") && cleanPath.equals("/v1/chat/completions")) {
                JSONObject req = new JSONObject(body.isEmpty() ? "{}" : body);
                model = req.optString("model", "deepseek-chat");
                boolean stream = req.optBoolean("stream", false);
                JSONArray messages = req.optJSONArray("messages");
                if (messages == null) messages = new JSONArray();
                boolean webSearch = req.optBoolean("web_search", false);
                boolean reasoning = req.has("reasoning_effort")
                        || req.optBoolean("enable_thinking", false);
                String id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "");
                long created = System.currentTimeMillis() / 1000;
                String reqModel = model;
                if (stream) {
                    writeHead(out, 200, "text/event-stream; charset=utf-8");
                    StringBuilder contentAll = new StringBuilder();
                    Providers.Sink sink = new Providers.Sink() {
                        boolean roleSent = false;
                        @Override public synchronized void reasoning(String s) {
                            if (s.isEmpty()) return;
                            writeSse(out, chunkJson(id, reqModel, created, null, s, null));
                        }
                        @Override public synchronized void content(String s) {
                            if (s.isEmpty()) return;
                            contentAll.append(s);
                            writeSse(out, chunkJson(id, reqModel, created,
                                    roleSent ? null : "assistant", null, s));
                            roleSent = true;
                        }
                    };
                    try {
                        Providers.chat(this, reqModel, messages, webSearch, reasoning, sink);
                        writeSse(out, chunkJson(id, reqModel, created, null, null, null, "stop"));
                    } catch (Exception e) {
                        status = 502;
                        writeSse(out, chunkJson(id, reqModel, created, null, null,
                                "\n[错误] " + e.getMessage()));
                        writeSse(out, chunkJson(id, reqModel, created, null, null, null, "stop"));
                    }
                    out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } else {
                    StringBuilder contentAll = new StringBuilder();
                    StringBuilder reasoningAll = new StringBuilder();
                    Providers.Sink sink = new Providers.Sink() {
                        @Override public void reasoning(String s) { reasoningAll.append(s); }
                        @Override public void content(String s) { contentAll.append(s); }
                    };
                    try {
                        Providers.chat(this, reqModel, messages, webSearch, reasoning, sink);
                    } catch (Exception e) {
                        status = 502;
                        writeJson(out, 502, errorJson(e.getMessage()));
                        return;
                    }
                    JSONObject message = new JSONObject().put("role", "assistant")
                            .put("content", contentAll.toString());
                    if (reasoningAll.length() > 0) {
                        message.put("reasoning_content", reasoningAll.toString());
                    }
                    JSONObject resp = new JSONObject()
                            .put("id", id).put("object", "chat.completion")
                            .put("created", created).put("model", reqModel)
                            .put("choices", new JSONArray().put(new JSONObject()
                                    .put("index", 0).put("message", message)
                                    .put("finish_reason", "stop")))
                            .put("usage", new JSONObject().put("prompt_tokens", 0)
                                    .put("completion_tokens", 0).put("total_tokens", 0));
                    writeJson(out, 200, resp.toString());
                }
            } else {
                status = 404;
                writeJson(out, 404, errorJson("Not found: " + method + " " + cleanPath
                        + "（支持 GET /v1/models、POST /v1/chat/completions；tool calling 不支持）"));
            }
        } catch (Exception e) {
            status = 500;
        } finally {
            long ms = System.currentTimeMillis() - started;
            Store.log(time() + " " + model + " → " + status + " · " + ms + "ms");
            if (!model.equals("-")) Store.countRequest(status < 400);
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private static String chunkJson(String id, String model, long created, String role,
                                    String reasoning, String content) {
        return chunkJson(id, model, created, role, reasoning, content, null);
    }

    private static String chunkJson(String id, String model, long created, String role,
                                    String reasoning, String content, String finish) {
        try {
            JSONObject delta = new JSONObject();
            if (role != null) delta.put("role", role);
            if (reasoning != null) delta.put("reasoning_content", reasoning);
            if (content != null) delta.put("content", content);
            JSONObject choice = new JSONObject().put("index", 0).put("delta", delta);
            choice.put("finish_reason", finish == null ? JSONObject.NULL : finish);
            return new JSONObject().put("id", id).put("object", "chat.completion.chunk")
                    .put("created", created).put("model", model)
                    .put("choices", new JSONArray().put(choice)).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String errorJson(String message) {
        try {
            return new JSONObject().put("error", new JSONObject()
                    .put("message", message == null ? "unknown error" : message)
                    .put("type", "chat2api_error")).toString();
        } catch (Exception e) { return "{\"error\":{\"message\":\"unknown\"}}"; }
    }

    private static void writeSse(OutputStream out, String json) {
        try {
            out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception ignored) {}
    }

    private static void writeHead(OutputStream out, int code, String contentType) throws Exception {
        String head = "HTTP/1.1 " + code + " OK\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Headers: *\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void writeJson(OutputStream out, int code, String json) throws Exception {
        writeResponse(out, code, "application/json; charset=utf-8", json, false);
    }

    private static void writeResponse(OutputStream out, int code, String contentType,
                                      String body, boolean corsOnly) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String reason = code == 200 ? "OK" : code == 204 ? "No Content"
                : code == 401 ? "Unauthorized" : code == 404 ? "Not Found" : "Error";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Headers: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
