package io.github.llbb32236ctrl.clashnova;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** mihomo 外部控制器 REST 客户端与数据摘要，对应桌版 app/lib/api.mjs。 */
public final class MihomoApi {
    public static final Set<String> GROUP_TYPES = new HashSet<>(Arrays.asList("Selector", "URLTest", "Fallback", "LoadBalance", "Relay"));
    public static final Set<String> BUILT_INS = new HashSet<>(Arrays.asList("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL"));
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final Pattern NOTICE = Pattern.compile(
            "^[^\\p{L}\\p{N}]*(?:剩余流量|流量剩余|已使用流量|已用流量|总流量|流量总计|套餐总量|套餐到期(?:时间)?|到期时间|过期时间|(?:距离)?下次(?:流量)?重置(?:剩余|时间)?|流量重置(?:时间)?|traffic left|remaining traffic|traffic used|used traffic|total traffic|expir(?:e[sd]?|y)(?: date)?)(?:\\s*[：:|｜]|\\s+\\d)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FINAL_RULE = Pattern.compile("^\\s*(?:MATCH|FINAL)\\s*,\\s*([^,]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIMARY_NAME = Pattern.compile("^(?:proxy|代理|节点选择|代理选择)$", Pattern.CASE_INSENSITIVE);

    private MihomoApi() {}

    public static class ApiError extends NovaError {
        public final int status;

        public ApiError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public static String segment(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception error) {
            return value;
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read, total = 0;
        while ((read = stream.read(buffer)) != -1) {
            total += read;
            if (total > MAX_RESPONSE_BYTES) throw new IOException("mihomo API 响应过大");
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public static Object request(int port, String secret, String method, String path, Object body, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(Math.min(timeoutMs, 5000));
            connection.setReadTimeout(timeoutMs);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            if (secret != null && !secret.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + secret);
            if (body != null) {
                byte[] payload = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(payload);
                }
            }
            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String text = input == null ? "" : readAll(input);
            Object json = Json.parse(text);
            if (status >= 200 && status < 300) return json != null ? json : new JSONObject();
            String message = null;
            if (json instanceof JSONObject) {
                String raw = ((JSONObject) json).optString("message", "");
                if (!raw.isEmpty()) message = raw;
            }
            throw new ApiError(status, message != null ? message : "mihomo API " + status);
        } catch (ApiError error) {
            throw error;
        } catch (Exception error) {
            String message = error.getMessage();
            throw new NovaError("mihomo API 请求失败：" + (message != null && !message.isEmpty() ? message : error.getClass().getSimpleName()));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static String mihomoVersion(int port, String secret, int timeoutMs) {
        try {
            Object result = request(port, secret, "GET", "/version", null, timeoutMs);
            if (result instanceof JSONObject) {
                Object version = ((JSONObject) result).opt("version");
                if (version instanceof String) return (String) version;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static Long lastDelay(JSONObject node) {
        if (node == null) return null;
        JSONArray history = node.optJSONArray("history");
        if (history == null || history.length() == 0) return null;
        Object last = history.opt(history.length() - 1);
        if (!(last instanceof JSONObject)) return null;
        Object delay = ((JSONObject) last).opt("delay");
        if (!(delay instanceof Number)) return null;
        double value = ((Number) delay).doubleValue();
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return Math.round(value);
    }

    public static boolean isNotice(String name) {
        return name != null && NOTICE.matcher(name).find();
    }

    public static String defaultPolicy(Map<String, Object> config) {
        if (config == null) return null;
        List<Object> rules = YamlConfig.asList(config.get("rules"));
        if (rules == null) return null;
        for (Object rule : rules) {
            if (!(rule instanceof String)) continue;
            Matcher matcher = FINAL_RULE.matcher((String) rule);
            if (matcher.find()) return matcher.group(1).trim();
        }
        return null;
    }

    public static Set<String> testableNodes(JSONArray groups) {
        Set<String> names = new LinkedHashSet<>();
        if (groups == null) return names;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            JSONArray nodes = group == null ? null : group.optJSONArray("nodes");
            if (nodes == null) continue;
            for (int j = 0; j < nodes.length(); j++) {
                JSONObject node = nodes.optJSONObject(j);
                if (node == null) continue;
                String name = node.optString("name", "");
                String type = node.optString("type", "");
                if (BUILT_INS.contains(name) || GROUP_TYPES.contains(type) || isNotice(name)) continue;
                names.add(name);
            }
        }
        return names;
    }

    private static boolean arrayContains(JSONArray array, String value) {
        for (int i = 0; i < array.length(); i++) if (value.equals(array.optString(i, null))) return true;
        return false;
    }

    private static JSONObject policy(String name, String type, Long delay, List<String> path) {
        JSONObject result = new JSONObject();
        try {
            result.put("name", name == null ? JSONObject.NULL : name);
            result.put("type", type == null ? "" : type);
            result.put("delay", delay == null ? JSONObject.NULL : delay);
            JSONArray array = new JSONArray();
            for (String item : path) array.put(item);
            result.put("path", array);
        } catch (Exception error) {
            throw new NovaError("数据序列化失败");
        }
        return result;
    }

    private static JSONObject resolvePolicy(JSONObject map, String start) {
        List<String> path = new ArrayList<>();
        String name = start;
        while (name != null && !name.isEmpty() && !path.contains(name)) {
            JSONObject entry = map.has(name) ? map.optJSONObject(name) : null;
            if (BUILT_INS.contains(name) && !name.equals("GLOBAL")) {
                return policy(name, entry != null && !entry.optString("type", "").isEmpty() ? entry.optString("type") : name, null, path);
            }
            if (isNotice(name)) break;
            if (entry == null) {
                String last = path.isEmpty() ? null : path.get(path.size() - 1);
                JSONObject lastEntry = last != null ? map.optJSONObject(last) : null;
                JSONArray members = lastEntry != null ? lastEntry.optJSONArray("all") : null;
                if (members != null && arrayContains(members, name)) return policy(name, "", null, path);
                break;
            }
            String type = entry.optString("type", "");
            if (!GROUP_TYPES.contains(type)) return policy(name, type, lastDelay(entry), path);
            path.add(name);
            if (type.equals("LoadBalance") || type.equals("Relay")) return policy(null, type, null, path);
            String now = entry.opt("now") instanceof String ? entry.optString("now") : null;
            name = now != null && !now.isEmpty() ? now : null;
        }
        return policy(null, "", null, path);
    }

    public static JSONObject summarizeProxies(JSONObject payload, String mode, String ruleTarget) {
        JSONObject result = new JSONObject();
        JSONArray groups = new JSONArray();
        JSONObject map = payload == null ? null : payload.optJSONObject("proxies");
        try {
            if (map == null || map.length() == 0) {
                result.put("groups", groups);
                return result;
            }
            Set<String> notices = new LinkedHashSet<>();
            for (Iterator<String> it = map.keys(); it.hasNext(); ) {
                String name = it.next();
                JSONObject proxy = map.optJSONObject(name);
                if (proxy == null) continue;
                JSONArray all = proxy.optJSONArray("all");
                String type = proxy.optString("type", "");
                if (all == null || all.length() == 0 || !GROUP_TYPES.contains(type)) continue;
                if (name.equals("GLOBAL") && !"global".equals(mode)) continue;
                JSONArray nodes = new JSONArray();
                Set<String> seen = new LinkedHashSet<>();
                for (int i = 0; i < all.length(); i++) {
                    Object raw = all.opt(i);
                    if (!(raw instanceof String)) continue;
                    String member = (String) raw;
                    if (member.isEmpty() || !seen.add(member)) continue;
                    if (isNotice(member)) {
                        notices.add(member);
                        continue;
                    }
                    JSONObject target = map.optJSONObject(member);
                    JSONObject node = new JSONObject();
                    node.put("name", member);
                    node.put("type", target != null ? target.optString("type", "") : "");
                    Object delay = target != null ? lastDelay(target) : null;
                    node.put("delay", delay == null ? JSONObject.NULL : delay);
                    nodes.put(node);
                }
                String now = proxy.opt("now") instanceof String ? proxy.optString("now") : null;
                JSONObject group = new JSONObject();
                group.put("name", name);
                group.put("type", type);
                group.put("now", now != null && !now.isEmpty() && !isNotice(now) ? now : JSONObject.NULL);
                group.put("nodes", nodes);
                if (name.equals("GLOBAL")) {
                    JSONArray reordered = new JSONArray();
                    reordered.put(group);
                    for (int i = 0; i < groups.length(); i++) reordered.put(groups.get(i));
                    groups = reordered;
                } else {
                    groups.put(group);
                }
            }
            JSONObject primary = null;
            if ("global".equals(mode)) primary = findGroup(groups, "GLOBAL");
            if (primary == null && ruleTarget != null) primary = findGroup(groups, ruleTarget);
            if (primary == null) {
                for (int i = 0; i < groups.length(); i++) {
                    JSONObject group = groups.getJSONObject(i);
                    if ("Selector".equals(group.optString("type")) && PRIMARY_NAME.matcher(group.optString("name")).matches()) {
                        primary = group;
                        break;
                    }
                }
            }
            if (primary == null) {
                for (int i = 0; i < groups.length(); i++) {
                    JSONObject group = groups.getJSONObject(i);
                    if ("Selector".equals(group.optString("type"))) {
                        primary = group;
                        break;
                    }
                }
            }
            if (primary == null && groups.length() > 0) primary = groups.optJSONObject(0);
            String target;
            if ("direct".equals(mode)) target = "DIRECT";
            else if ("global".equals(mode)) target = "GLOBAL";
            else target = ruleTarget != null && !ruleTarget.isEmpty() ? ruleTarget : (primary != null ? primary.optString("name") : null);

            result.put("groups", groups);
            result.put("primaryGroup", primary == null ? JSONObject.NULL : primary.optString("name"));
            result.put("current", resolvePolicy(map, target));
            JSONArray noticeArray = new JSONArray();
            for (String notice : notices) noticeArray.put(notice);
            result.put("notices", noticeArray);
            result.put("nodeCount", testableNodes(groups).size());
            return result;
        } catch (org.json.JSONException error) {
            throw new NovaError("数据序列化失败");
        }
    }

    private static JSONObject findGroup(JSONArray groups, String name) {
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group != null && name.equals(group.optString("name"))) return group;
        }
        return null;
    }

    public static JSONObject summarizeConnections(JSONObject payload) {
        if (payload == null || !(payload.opt("uploadTotal") instanceof Number) || !(payload.opt("downloadTotal") instanceof Number)) return null;
        try {
            JSONArray connections = payload.optJSONArray("connections");
            if (connections == null) connections = new JSONArray();
            Map<String, JSONObject> grouped = new LinkedHashMap<>();
            int tcp = 0, udp = 0;
            for (int i = 0; i < connections.length(); i++) {
                JSONObject connection = connections.optJSONObject(i);
                if (connection == null) continue;
                JSONObject metadata = connection.optJSONObject("metadata");
                String network = metadata == null ? "" : metadata.optString("network", "").toLowerCase(Locale.ROOT);
                if (network.equals("tcp")) tcp++;
                if (network.equals("udp")) udp++;
                JSONArray chains = connection.optJSONArray("chains");
                String node = chains != null && chains.length() > 0 ? chains.optString(0, "") : "";
                String group = chains != null && chains.length() > 1 ? chains.optString(chains.length() - 1, "") : "—";
                if (node.isEmpty()) node = "—";
                if (isNotice(node)) node = "订阅信息项";
                if (group.isEmpty()) group = "—";
                String key = node + "\u0000" + group;
                JSONObject row = grouped.get(key);
                if (row == null) {
                    row = new JSONObject();
                    row.put("node", node);
                    row.put("group", group);
                    row.put("count", 0);
                    row.put("upload", 0.0);
                    row.put("download", 0.0);
                    grouped.put(key, row);
                }
                row.put("count", row.optInt("count") + 1);
                double upload = connection.optDouble("upload", 0), download = connection.optDouble("download", 0);
                if (!Double.isNaN(upload) && !Double.isInfinite(upload)) row.put("upload", row.optDouble("upload") + upload);
                if (!Double.isNaN(download) && !Double.isInfinite(download)) row.put("download", row.optDouble("download") + download);
            }
            List<JSONObject> rows = new ArrayList<>(grouped.values());
            rows.sort(new Comparator<JSONObject>() {
                @Override
                public int compare(JSONObject first, JSONObject second) {
                    return Integer.compare(second.optInt("count"), first.optInt("count"));
                }
            });
            JSONArray array = new JSONArray();
            for (JSONObject row : rows) {
                // 整数流量保持整数观感
                normalizeNumber(row, "upload");
                normalizeNumber(row, "download");
                array.put(row);
            }
            JSONObject result = new JSONObject();
            result.put("sampledAt", System.currentTimeMillis());
            result.put("uploadTotal", payload.opt("uploadTotal"));
            result.put("downloadTotal", payload.opt("downloadTotal"));
            result.put("total", connections.length());
            result.put("tcp", tcp);
            result.put("udp", udp);
            result.put("rows", array);
            return result;
        } catch (Exception error) {
            throw new NovaError("数据序列化失败");
        }
    }

    private static void normalizeNumber(JSONObject row, String key) throws Exception {
        double value = row.optDouble(key, 0);
        if (value == Math.rint(value) && Math.abs(value) < 9e15) row.put(key, (long) value);
    }
}
