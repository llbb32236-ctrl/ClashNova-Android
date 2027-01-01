package io.github.llbb32236ctrl.clashnova;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 订阅 YAML 解析与 mihomo 运行配置生成，对应桌版 app/lib/config.mjs + analyzeProfile。 */
public final class YamlConfig {
    public static final List<String> ROUTING_KEYS = Arrays.asList(
            "proxies", "proxy-groups", "proxy-providers", "rules", "rule-providers", "sub-rules",
            "dns", "hosts", "sniffer", "profile", "ipv6", "unified-delay", "tcp-concurrent",
            "find-process-mode", "global-client-fingerprint", "keep-alive-interval", "keep-alive-idle",
            "disable-keep-alive", "geodata-mode", "geodata-loader", "geosite-matcher", "global-ua");

    private static final String PROVIDER_PATH_FORBIDDEN = "(?i)^(?:core|runtime|profiles|state\\.json|core-info\\.json|core\\.pid|geosite\\.dat|geoip\\.(?:dat|metadb)|asn\\.mmdb)$";

    private YamlConfig() {}

    public static final class Analyzed {
        public final Map<String, Object> data;
        public final int proxyCount;
        public final int groupCount;
        public final int providerCount;

        Analyzed(Map<String, Object> data, int proxyCount, int groupCount, int providerCount) {
            this.data = data;
            this.proxyCount = proxyCount;
            this.groupCount = groupCount;
            this.providerCount = providerCount;
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object value) {
        return value instanceof List ? (List<Object>) value : null;
    }

    private static void checkStructure(Object root) {
        checkNode(root, new int[]{0}, new long[]{24L * 1024 * 1024});
    }

    private static void checkNode(Object value, int[] nodes, long[] budget) {
        if (++nodes[0] > 350000 || budget[0] < 0) throw new NovaError("配置结构过大或嵌套过深");
        if (value == null) return;
        if (value instanceof String) {
            budget[0] -= ((String) value).length() + 2;
            return;
        }
        budget[0] -= 8;
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                budget[0] -= String.valueOf(entry.getKey()).length() + 4;
                checkNode(entry.getValue(), nodes, budget);
            }
        } else if (value instanceof List) {
            for (Object item : (List<?>) value) checkNode(item, nodes, budget);
        }
    }

    public static Analyzed analyzeProfile(String text) {
        if (text == null || text.trim().isEmpty()) throw new NovaError("配置内容为空");
        if (text.getBytes(StandardCharsets.UTF_8).length > Subscription.MAX_BYTES) throw new NovaError("配置过大，最大 8 MiB");
        if (text.trim().startsWith("<")) throw new NovaError("返回的是 HTML 页面，订阅链接可能已失效或需要登录");
        Object loaded;
        try {
            LoaderOptions options = new LoaderOptions();
            options.setMaxAliasesForCollections(1000);
            options.setNestingDepthLimit(80);
            options.setCodePointLimit(16 * 1024 * 1024);
            options.setAllowRecursiveKeys(false);
            loaded = new Yaml(new SafeConstructor(options)).load(text);
        } catch (MarkedYAMLException error) {
            String line = error.getProblemMark() != null && error.getProblemMark().getLine() >= 0
                    ? "（第 " + (error.getProblemMark().getLine() + 1) + " 行）" : "";
            throw new NovaError("YAML 解析失败" + line + "，请检查配置格式");
        } catch (YAMLException error) {
            throw new NovaError("YAML 解析失败，请检查配置格式");
        } catch (RuntimeException error) {
            throw new NovaError("YAML 解析失败，请检查配置格式");
        }
        if (!(loaded instanceof Map)) throw new NovaError("配置必须是一个 YAML 对象");
        Map<String, Object> data = asMap(Json.plain(loaded));
        checkStructure(data);
        List<Object> proxies = asList(data.get("proxies"));
        if (proxies == null) proxies = new ArrayList<>();
        List<Object> groups = asList(data.get("proxy-groups"));
        if (groups == null) groups = new ArrayList<>();
        Map<String, Object> providers = asMap(data.get("proxy-providers"));
        int providerCount = providers == null ? 0 : providers.size();
        if (proxies.isEmpty() && groups.isEmpty() && providerCount == 0) {
            throw new NovaError("配置里没有 proxies / proxy-groups / proxy-providers");
        }
        for (Object proxy : proxies) {
            Map<String, Object> map = asMap(proxy);
            Object name = map == null ? null : map.get("name");
            if (!(name instanceof String) || ((String) name).trim().isEmpty()) {
                throw new NovaError("proxies 中存在缺少 name 的节点");
            }
        }
        return new Analyzed(data, proxies.size(), groups.size(), providerCount);
    }

    private static boolean providerPathAllowed(Object raw) {
        if (!(raw instanceof String)) return false;
        String value = (String) raw;
        if (value.isEmpty() || value.matches(".*[\\\\:\\x00-\\x1F].*")) return false;
        String stripped = value.startsWith("./") ? value.substring(2) : value;
        String[] parts = stripped.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || part.startsWith(".") || part.endsWith(".") || part.endsWith(" ")) return false;
        }
        if (parts[0].matches(PROVIDER_PATH_FORBIDDEN)) return false;
        return parts.length > 1 || parts[0].matches("(?i).*\\.(?:ya?ml|txt|list|mrs|rules)$");
    }

    private static String secureHealthUrl(Object raw) {
        if (!(raw instanceof String)) return null;
        String value = (String) raw;
        if (!value.regionMatches(true, 0, "http://www.gstatic.com/generate_204", 0,
                "http://www.gstatic.com/generate_204".length())) return null;
        return "https://" + value.substring("http://".length());
    }

    private static void normalizeHealthUrls(Map<String, Object> data) {
        for (String key : new String[]{"proxy-providers", "rule-providers"}) {
            Map<String, Object> providers = asMap(data.get(key));
            if (providers == null) continue;
            for (Object raw : providers.values()) {
                Map<String, Object> provider = asMap(raw);
                if (provider == null) continue;
                Map<String, Object> health = asMap(provider.get("health-check"));
                if (health == null) continue;
                String secure = secureHealthUrl(health.get("url"));
                if (secure != null) health.put("url", secure);
            }
        }
        List<Object> groups = asList(data.get("proxy-groups"));
        if (groups == null) return;
        for (Object raw : groups) {
            Map<String, Object> group = asMap(raw);
            if (group == null) continue;
            String secure = secureHealthUrl(group.get("url"));
            if (secure != null) group.put("url", secure);
        }
    }

    public static void validateResources(Map<String, Object> data, List<String> trustedOrigins) {
        for (String key : new String[]{"proxy-providers", "rule-providers"}) {
            Object collection = data.get(key);
            if (collection == null) continue;
            Map<String, Object> providers = asMap(collection);
            if (providers == null) throw new NovaError("订阅提供方格式不正确");
            for (Object raw : providers.values()) {
                Map<String, Object> provider = asMap(raw);
                if (provider == null) throw new NovaError("订阅提供方格式不正确");
                Object url = provider.get("url");
                if ("http".equals(provider.get("type")) || url != null) {
                    if (!(url instanceof String)) throw new NovaError("订阅链接格式不正确");
                    Targets.parseEndpoint((String) url, trustedOrigins, false);
                }
                if (provider.get("path") != null && !providerPathAllowed(provider.get("path"))) {
                    throw new NovaError("规则或节点提供方的文件路径不安全");
                }
                Map<String, Object> health = asMap(provider.get("health-check"));
                if (health != null && health.get("url") != null) {
                    if (!(health.get("url") instanceof String)) throw new NovaError("订阅链接格式不正确");
                    Targets.parseEndpoint((String) health.get("url"), trustedOrigins, true);
                }
            }
        }
        List<Object> groups = asList(data.get("proxy-groups"));
        if (groups != null) {
            for (Object raw : groups) {
                Map<String, Object> group = asMap(raw);
                if (group != null && group.get("url") instanceof String && !((String) group.get("url")).isEmpty()) {
                    Targets.parseEndpoint((String) group.get("url"), trustedOrigins, true);
                }
            }
        }
    }

    public static Map<String, Object> buildMihomoConfig(Map<String, Object> profileData, String mode, int mixedPort,
                                                        int controllerPort, String secret, List<String> trustedOrigins) {
        Map<String, Object> source = new LinkedHashMap<>();
        if (profileData != null) {
            for (String key : ROUTING_KEYS) {
                if (profileData.containsKey(key)) source.put(key, Json.plain(profileData.get(key)));
            }
        }
        normalizeHealthUrls(source);
        validateResources(source, trustedOrigins);
        Map<String, Object> dns = asMap(source.get("dns"));
        if (dns != null) {
            Map<String, Object> copy = new LinkedHashMap<>(dns);
            copy.remove("listen");
            source.put("dns", copy);
        }
        source.put("mixed-port", mixedPort);
        source.put("allow-lan", false);
        source.put("bind-address", "127.0.0.1");
        source.put("mode", Arrays.asList("rule", "global", "direct").contains(mode) ? mode : "rule");
        source.put("log-level", "info");
        source.put("external-controller", "127.0.0.1:" + controllerPort);
        source.put("secret", secret);
        source.put("geo-auto-update", false);

        List<Object> proxies = asList(source.get("proxies"));
        if (proxies == null) proxies = new ArrayList<>();
        Map<String, Object> providers = asMap(source.get("proxy-providers"));
        List<String> providerNames = providers == null ? new ArrayList<>() : new ArrayList<>(providers.keySet());
        List<Object> groups = asList(source.get("proxy-groups"));
        if (groups == null) groups = new ArrayList<>();
        List<Object> names = new ArrayList<>();
        for (Object raw : proxies) {
            Map<String, Object> proxy = asMap(raw);
            Object name = proxy == null ? null : proxy.get("name");
            if (name instanceof String && !((String) name).isEmpty()) names.add(name);
        }
        if (groups.isEmpty()) {
            if (!names.isEmpty()) {
                Map<String, Object> group = new LinkedHashMap<>();
                group.put("name", "PROXY");
                group.put("type", "select");
                List<Object> members = new ArrayList<>(names);
                members.add("DIRECT");
                group.put("proxies", members);
                List<Object> created = new ArrayList<>();
                created.add(group);
                source.put("proxy-groups", created);
            } else if (!providerNames.isEmpty()) {
                Map<String, Object> group = new LinkedHashMap<>();
                group.put("name", "PROXY");
                group.put("type", "select");
                group.put("use", new ArrayList<>(providerNames));
                List<Object> created = new ArrayList<>();
                created.add(group);
                source.put("proxy-groups", created);
            }
        }
        List<Object> finalGroups = asList(source.get("proxy-groups"));
        if (finalGroups == null) finalGroups = new ArrayList<>();
        List<String> groupNames = new ArrayList<>();
        for (Object raw : finalGroups) {
            Map<String, Object> group = asMap(raw);
            if (group != null && group.get("name") instanceof String) groupNames.add((String) group.get("name"));
        }
        String target = groupNames.contains("PROXY") ? "PROXY" : (!groupNames.isEmpty() ? groupNames.get(0) : "DIRECT");
        List<Object> rules = new ArrayList<>();
        List<Object> rawRules = asList(source.get("rules"));
        if (rawRules != null) {
            for (Object rule : rawRules) if (rule instanceof String && !((String) rule).trim().isEmpty()) rules.add(rule);
        }
        if (rules.isEmpty()) {
            List<Object> defaults = new ArrayList<>();
            if (!"DIRECT".equals(target)) {
                defaults.add("GEOSITE,private,DIRECT");
                defaults.add("GEOSITE,cn,DIRECT");
                defaults.add("MATCH," + target);
            } else {
                defaults.add("MATCH,DIRECT");
            }
            source.put("rules", defaults);
        } else {
            source.put("rules", rules);
        }
        return source;
    }

    public static List<String> providerNames(Map<String, Object> source) {
        Map<String, Object> providers = asMap(source.get("proxy-providers"));
        return providers == null ? new ArrayList<>() : new ArrayList<>(providers.keySet());
    }

    public static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
