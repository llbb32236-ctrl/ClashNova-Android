package io.github.llbb32236ctrl.clashnova;

import android.content.res.AssetManager;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** 仅监听 127.0.0.1 的页面与 RPC 服务，对应桌版 main.mjs 的 clashnova:// 协议处理。 */
public final class LocalServer {
    private static final String TAG = "NovaHttp";
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final int MAX_HEADER = 64 * 1024;
    private static final int MAX_CONNECTIONS = 32;
    private static final Map<String, String> FILES = new HashMap<>();
    private static final Map<String, String> MIME = new HashMap<>();

    static {
        FILES.put("/", "ui.html");
        FILES.put("/ui.html", "ui.html");
        FILES.put("/app.js", "app.js");
        FILES.put("/group-editor.js", "group-editor.js");
        FILES.put("/update.js", "update.js");
        FILES.put("/style.css", "style.css");
        FILES.put("/android.css", "android.css");
        FILES.put("/icon.svg", "icon.svg");
        FILES.put("/wave.svg", "wave.svg");
        FILES.put("/app-icon.png", "app-icon.png");
        FILES.put("/favicon.ico", "icon.svg");
        MIME.put("html", "text/html; charset=utf-8");
        MIME.put("css", "text/css; charset=utf-8");
        MIME.put("js", "text/javascript; charset=utf-8");
        MIME.put("svg", "image/svg+xml");
        MIME.put("png", "image/png");
    }

    private final NovaController controller;
    private final AssetManager assets;
    private final String token;
    private ServerSocket socket;
    private ExecutorService pool;
    private volatile boolean closed;
    private final AtomicInteger activeConnections = new AtomicInteger();

    public LocalServer(NovaController controller, AssetManager assets, String token) {
        this.controller = controller;
        this.assets = assets;
        this.token = token;
    }

    public synchronized void start() throws IOException {
        if (socket != null) return;
        socket = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
        pool = Executors.newFixedThreadPool(8, runnable -> {
            Thread thread = new Thread(runnable, "nova-http-worker");
            thread.setDaemon(true);
            return thread;
        });
        Thread acceptor = new Thread(this::acceptLoop, "nova-http");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return socket != null ? socket.getLocalPort() : -1;
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket client = socket.accept();
                int active = activeConnections.incrementAndGet();
                if (active > MAX_CONNECTIONS) {
                    activeConnections.decrementAndGet();
                    try {
                        client.close();
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                pool.execute(() -> {
                    try {
                        handle(client);
                    } finally {
                        activeConnections.decrementAndGet();
                    }
                });
            } catch (IOException error) {
                if (!closed) Log.w(TAG, "accept failed: " + error.getMessage());
            }
        }
    }

    private static final class Request {
        String method;
        String path;
        final Map<String, String> headers = new HashMap<>();
        byte[] body = new byte[0];
        int bodyLimitStatus = 0;
    }

    private static Request readRequest(InputStream raw) throws IOException {
        BufferedInputStream input = new BufferedInputStream(raw);
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int value = input.read();
            if (value == -1) throw new IOException("连接提前关闭");
            header.write(value);
            if (header.size() > MAX_HEADER) throw new IOException("请求头过大");
            if ((matched == 0 || matched == 2) && value == '\r') matched++;
            else if ((matched == 1 || matched == 3) && value == '\n') matched++;
            else matched = value == '\r' ? 1 : 0;
        }
        String[] lines = header.toString(StandardCharsets.UTF_8.name()).split("\r\n");
        String[] first = lines[0].split(" ");
        if (first.length < 2) throw new IOException("无效请求");
        Request request = new Request();
        request.method = first[0].toUpperCase(Locale.ROOT);
        String target = first[1];
        int query = target.indexOf('?');
        request.path = query >= 0 ? target.substring(0, query) : target;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            request.headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
        }
        if (request.method.equals("POST")) {
            long length;
            try {
                length = Long.parseLong(request.headers.getOrDefault("content-length", "0"));
            } catch (NumberFormatException error) {
                throw new IOException("无效长度");
            }
            if (length > MAX_BODY) {
                request.bodyLimitStatus = 413;
                return request;
            }
            byte[] body = new byte[(int) Math.max(0, length)];
            int offset = 0;
            while (offset < body.length) {
                int read = input.read(body, offset, body.length - offset);
                if (read == -1) throw new IOException("请求不完整");
                offset += read;
            }
            request.body = body;
        }
        return request;
    }

    private static void writeResponse(OutputStream output, int status, String contentType, byte[] body, String extraHeaders) throws IOException {
        String reason = status == 200 ? "OK" : status == 400 ? "Bad Request" : status == 403 ? "Forbidden" : status == 404 ? "Not Found" : status == 413 ? "Payload Too Large" : "Internal Server Error";
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        head.append("Content-Type: ").append(contentType).append("\r\n");
        head.append("Content-Length: ").append(body.length).append("\r\n");
        head.append("Cache-Control: no-store\r\n");
        head.append("X-Content-Type-Options: nosniff\r\n");
        if (extraHeaders != null) head.append(extraHeaders);
        head.append("Connection: close\r\n\r\n");
        output.write(head.toString().getBytes(StandardCharsets.UTF_8));
        output.write(body);
        output.flush();
    }

    private static void writeJson(OutputStream output, int status, JSONObject value) throws IOException {
        writeResponse(output, status, "application/json; charset=utf-8", value.toString().getBytes(StandardCharsets.UTF_8), null);
    }

    private static JSONObject error(String message) {
        JSONObject root = new JSONObject();
        try {
            root.put("ok", false);
            if (message != null) root.put("error", new JSONObject().put("message", message));
        } catch (Exception ignored) {
        }
        return root;
    }

    private byte[] readAsset(String name) throws IOException {
        try (InputStream input = assets.open("page/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private void handle(Socket client) {
        try (Socket connection = client) {
            connection.setSoTimeout(15000);
            OutputStream output = connection.getOutputStream();
            Request request;
            try {
                request = readRequest(connection.getInputStream());
            } catch (Throwable error) {
                writeJson(output, 400, error("无效请求"));
                return;
            }
            if (request.bodyLimitStatus == 413) {
                writeJson(output, 413, error("配置超过 2 MiB，请使用订阅链接"));
                return;
            }
            if (request.method.equals("GET")) {
                String name = FILES.get(request.path);
                if (name == null) {
                    writeResponse(output, 404, "text/plain; charset=utf-8", "Not Found".getBytes(StandardCharsets.UTF_8), null);
                    return;
                }
                byte[] content = readAsset(name);
                if (name.equals("ui.html")) {
                    String html = new String(content, StandardCharsets.UTF_8).replace("%%PC_SESSION%%", "");
                    content = html.getBytes(StandardCharsets.UTF_8);
                    String csp = "Content-Security-Policy: default-src 'none'; base-uri 'none'; form-action 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'\r\nReferrer-Policy: no-referrer\r\n";
                    writeResponse(output, 200, "text/html; charset=utf-8", content, csp);
                } else {
                    String extension = name.substring(name.lastIndexOf('.') + 1);
                    writeResponse(output, 200, MIME.getOrDefault(extension, "application/octet-stream"), content, "Referrer-Policy: no-referrer\r\n");
                }
                return;
            }
            if (!request.method.equals("POST") || !token.equals(request.headers.get("x-pc-token"))) {
                writeJson(output, 403, error(null));
                return;
            }
            if (request.path.equals("/api/state")) {
                JSONObject result = new JSONObject();
                result.put("ok", true);
                result.put("value", controller.snapshot());
                writeJson(output, 200, result);
                return;
            }
            if (!request.path.equals("/api/cmd")) {
                writeJson(output, 404, error(null));
                return;
            }
            Object parsed = Json.parse(new String(request.body, StandardCharsets.UTF_8));
            if (!(parsed instanceof JSONObject)) {
                writeJson(output, 400, error(null));
                return;
            }
            writeJson(output, 200, controller.handleRpc((JSONObject) parsed));
        } catch (Throwable error) {
            Log.w(TAG, "request failed", error);
            try {
                writeJson(client.getOutputStream(), 500, error("客户端无法处理此请求"));
            } catch (Throwable ignored) {
            }
        }
    }
}
