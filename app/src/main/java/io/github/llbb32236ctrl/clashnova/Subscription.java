package io.github.llbb32236ctrl.clashnova;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 订阅下载、Base64 解码、用量响应头解析。对应桌版 app/lib/subscription.mjs。 */
public final class Subscription {
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int TIMEOUT_MS = 30000;
    private static final Pattern B64 = Pattern.compile("^[A-Za-z0-9+/=_\\-\\s]+$");
    private static final Pattern YAML_KEYS = Pattern.compile("(proxies|proxy-groups|proxy-providers)\\s*:");

    public interface InfoSink {
        void accept(JSONObject info);
    }

    private Subscription() {}

    public static String decodeMaybeBase64(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.length() < 40 || !B64.matcher(trimmed).matches()) return null;
        try {
            String normalized = trimmed.replace('-', '+').replace('_', '/').replaceAll("\\s+", "");
            byte[] decoded = android.util.Base64.decode(normalized, android.util.Base64.DEFAULT);
            String result = new String(decoded, java.nio.charset.StandardCharsets.UTF_8);
            if (result.contains(":") && YAML_KEYS.matcher(result).find()) return result;
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String readBounded(InputStream stream, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int total = 0, read;
        while ((read = stream.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) throw new IOException("too-large");
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    public static String fetchSubscription(String url, List<String> trustedOrigins, InfoSink onInfo) {
        URL parsed = Targets.parseEndpoint(url, trustedOrigins, false);
        for (int hop = 0; hop <= 5; hop++) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) parsed.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setRequestMethod("GET");
                connection.setRequestProperty("User-Agent", "clash-verge/v1.7.7");
                connection.setRequestProperty("Accept", "text/yaml, application/yaml, text/plain, */*");
                connection.setRequestProperty("Accept-Encoding", "identity");
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isEmpty() || hop == 5) throw new NovaError("订阅重定向无效或次数过多");
                    URL next;
                    try {
                        next = new URL(parsed, location);
                    } catch (Exception error) {
                        throw new NovaError("订阅重定向地址无效");
                    }
                    if ("https".equalsIgnoreCase(parsed.getProtocol()) && !"https".equalsIgnoreCase(next.getProtocol())) {
                        throw new NovaError("订阅重定向不允许降低 HTTPS 保护");
                    }
                    parsed = Targets.parseEndpoint(next.toString(), trustedOrigins, false);
                    continue;
                }
                if (status < 200 || status >= 300) throw new NovaError("订阅下载失败：HTTP " + status);
                String text;
                try {
                    text = readBounded(connection.getInputStream(), MAX_BYTES);
                } catch (SocketTimeoutException timeout) {
                    throw new NovaError("订阅下载失败：读取超时");
                } catch (IOException error) {
                    if ("too-large".equals(error.getMessage())) throw new NovaError("订阅返回内容过大");
                    throw new NovaError("订阅下载失败：响应不完整或压缩内容无效");
                }
                if (text.trim().isEmpty()) throw new NovaError("订阅返回了空内容");
                if (onInfo != null) {
                    JSONObject info = Quota.readUserInfo(connection.getHeaderField("Subscription-Userinfo"));
                    if (info != null) onInfo.accept(info);
                }
                String decoded = decodeMaybeBase64(text);
                return decoded != null ? decoded : text;
            } catch (NovaError error) {
                throw error;
            } catch (SocketTimeoutException timeout) {
                throw new NovaError("订阅下载失败：连接超时");
            } catch (IOException error) {
                String message = error.getMessage();
                if (message != null && message.matches("^[A-Z0-9_]{2,40}$")) throw new NovaError("订阅下载失败：" + message);
                throw new NovaError("订阅下载失败：请检查网络及证书");
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        throw new NovaError("订阅重定向无效或次数过多");
    }

    public static String hostOf(String url) {
        try {
            return new URL(url).getHost().toLowerCase(Locale.ROOT);
        } catch (Exception error) {
            return "";
        }
    }

    public static String originOf(String url) {
        try {
            return Targets.origin(new URL(url));
        } catch (Exception error) {
            return null;
        }
    }
}
