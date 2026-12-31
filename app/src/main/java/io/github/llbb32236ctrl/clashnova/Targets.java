package io.github.llbb32236ctrl.clashnova;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 订阅地址校验，对应桌版 app/lib/targets.mjs。 */
public final class Targets {
    private Targets() {}

    public static String origin(URL url) {
        String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort();
        boolean defaultPort = port == -1 || (protocol.equals("https") && port == 443) || (protocol.equals("http") && port == 80);
        return protocol + "://" + host + (defaultPort ? "" : ":" + port);
    }

    public static List<String> approvedOrigins(List<String> values) {
        List<String> origins = new ArrayList<>();
        if (values == null) return origins;
        for (String value : values) {
            try {
                URL url = new URL(value);
                String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
                if (!protocol.equals("http") && !protocol.equals("https")) continue;
                if (url.getUserInfo() != null || url.getQuery() != null || url.getRef() != null) continue;
                if (url.getPath() != null && !url.getPath().isEmpty() && !url.getPath().equals("/")) continue;
                origins.add(origin(url));
            } catch (Exception ignored) {
            }
        }
        return origins;
    }

    public static URL parseEndpoint(String value, List<String> trustedOrigins, boolean probe) {
        URL url;
        try {
            url = new URL(value);
        } catch (MalformedURLException | NullPointerException error) {
            throw new NovaError("订阅链接格式不正确");
        }
        String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
        if (!protocol.equals("http") && !protocol.equals("https")) throw new NovaError("订阅链接必须是 http(s)");
        if (url.getUserInfo() != null) throw new NovaError("请勿在订阅地址中嵌入用户名和密码凭据");
        boolean trusted = trustedOrigins != null && trustedOrigins.contains(origin(url));
        if (!trusted) {
            if (!probe && !protocol.equals("https")) {
                throw new NovaError("默认仅允许 HTTPS，请将可信的 HTTP 来源加入 trustedSubscriptionOrigins");
            }
            String name = url.getHost().replaceAll("^\\[|\\]$", "").replaceAll("\\.$", "");
            boolean ok = isIpLiteral(name) ? publicAddress(name)
                    : name.contains(".") && !name.matches("(?i).*(?:^|\\.)(localhost|local|internal|home\\.arpa)$");
            if (!ok) throw new NovaError("内网订阅需在插件选项 trustedSubscriptionOrigins 中授权");
        }
        return url;
    }

    public static boolean isIpLiteral(String value) {
        if (value == null) return false;
        if (value.contains(":")) return true;
        return value.matches("^\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$");
    }

    public static boolean publicAddress(String address) {
        if (address == null) return false;
        if (address.contains(":")) {
            String canonical = address.toLowerCase(Locale.ROOT);
            if (!(canonical.startsWith("2") || canonical.startsWith("3"))) return false;
            if (canonical.equals("::") || canonical.startsWith("::ffff:")) return false;
            return !(canonical.startsWith("2001:db8:") || canonical.startsWith("2001:0:") || canonical.startsWith("2002:") || canonical.startsWith("3fff:"));
        }
        String[] parts = address.split("\\.");
        if (parts.length != 4) return false;
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            try {
                octets[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException error) {
                return false;
            }
            if (octets[i] < 0 || octets[i] > 255) return false;
        }
        int first = octets[0], second = octets[1], third = octets[2];
        if (first == 0 || first == 10 || first == 127 || first >= 224) return false;
        if (first == 100 && second >= 64 && second < 128) return false;
        if (first == 169 && second == 254) return false;
        if (first == 172 && second >= 16 && second < 32) return false;
        if (first == 192 && (second == 168 || (second == 0 && (third == 0 || third == 2)) || (second == 88 && third == 99))) return false;
        if (first == 198 && (second == 18 || second == 19 || (second == 51 && third == 100))) return false;
        return !(first == 203 && second == 0 && third == 113);
    }
}
