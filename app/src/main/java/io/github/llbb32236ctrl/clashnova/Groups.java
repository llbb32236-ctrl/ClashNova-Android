package io.github.llbb32236ctrl.clashnova;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** 自建策略组：地区识别、自动测速组成员生成，对应桌版 app/lib/groups.mjs。 */
public final class Groups {
    public static final String WRAPPER_NAME = "星云出口";
    private static final String EXCLUDE_FILTER = "剩余流量|流量剩余|套餐到期|下次重置|流量重置|到期时间|过期时间|已用流量|总流量|(?i:traffic left|remaining traffic|expiry date)";
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL", "DNS", "PROXY-CENTER", "__PROTO__", "CONSTRUCTOR", "PROTOTYPE"));
    private static final Pattern NODE_TYPE_SKIP = Pattern.compile("^(?:direct|reject(?:-drop)?|pass|dns|compatible|selector|urltest|fallback|loadbalance|relay)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern INVALID_NAME_CHARS = Pattern.compile("[\\x00-\\x1f\\x7f,\\\\/?#\\u202a-\\u202e\\u2066-\\u2069]");
    private static final int FLAG_BASE = 0x1F1E6, FLAG_LAST = 0x1F1FF;
    private static final Map<String, String> ALIASES = new LinkedHashMap<>();
    private static final List<Map.Entry<String, Pattern>> PATTERNS = new ArrayList<>();

    static {
        ALIASES.put("HK", "香港|港岛|港島|港区|港區|Hong[ -]?Kong|HKG");
        ALIASES.put("US", "美国|美國|美西|美东|美東|美中|洛杉矶|洛杉磯|西雅图|西雅圖|纽约|紐約|硅谷|圣何塞|旧金山|达拉斯|芝加哥|USA|United States|Los Angeles|Seattle|New York|San Jose|San Francisco|Dallas|Chicago|LAX|SJC");
        ALIASES.put("JP", "日本|东京|東京|大阪|Japan|Tokyo|Osaka|JPN|NRT");
        ALIASES.put("SG", "新加坡|狮城|獅城|Singapore|SGP");
        ALIASES.put("TW", "台湾|臺灣|台灣|台北|臺北|Taiwan|Taipei|TWN");
        ALIASES.put("KR", "韩国|韓國|首尔|首爾|Korea|Seoul|KOR");
        ALIASES.put("GB", "英国|英國|伦敦|倫敦|UK|London|Britain|United Kingdom|GBR");
        ALIASES.put("DE", "德国|德國|法兰克福|法蘭克福|Germany|Frankfurt|DEU");
        ALIASES.put("FR", "法国|法國|巴黎|France|Paris|FRA");
        ALIASES.put("CA", "加拿大|多伦多|温哥华|Canada|Toronto|Vancouver|CAN");
        ALIASES.put("AU", "澳大利亚|澳洲|悉尼|雪梨|墨尔本|Australia|Sydney|Melbourne|AUS");
        ALIASES.put("NL", "荷兰|荷蘭|阿姆斯特丹|Netherlands|Amsterdam|NLD");
        ALIASES.put("IN", "印度|孟买|孟買|India|Mumbai|IND");
        ALIASES.put("BR", "巴西|圣保罗|Brazil|BRA");
        ALIASES.put("AE", "阿联酋|迪拜|杜拜|Dubai|UAE");
        ALIASES.put("SE", "瑞典|斯德哥尔摩|Sweden|Stockholm");
        ALIASES.put("MX", "墨西哥|Mexico");
        ALIASES.put("ZA", "南非|约翰内斯堡|South Africa");
        ALIASES.put("CN", "中国大陆|中国内地|中國大陸|北京|上海|广州|深圳|China|CHN");
        ALIASES.put("RU", "俄罗斯|俄羅斯|莫斯科|Russia|Moscow|RUS");
        ALIASES.put("ID", "印度尼西亚|印尼|雅加达|Indonesia|Jakarta|IDN");
        ALIASES.put("TH", "泰国|泰國|曼谷|Thailand|Bangkok");
        ALIASES.put("VN", "越南|胡志明|Vietnam|VNM");
        ALIASES.put("MY", "马来西亚|馬來西亞|吉隆坡|Malaysia|MYS");
        ALIASES.put("PH", "菲律宾|菲律賓|马尼拉|Philippines|Manila");
        ALIASES.put("MO", "澳门|澳門|Macao|Macau");
        ALIASES.put("TR", "土耳其|伊斯坦布尔|Turkey|Türkiye");
        ALIASES.put("FI", "芬兰|芬蘭|赫尔辛基|Finland|Helsinki");
        ALIASES.put("CH", "瑞士|苏黎世|Switzerland|Zurich");
        ALIASES.put("IT", "意大利|義大利|米兰|Italy|Milan");
        ALIASES.put("ES", "西班牙|马德里|Spain|Madrid");
        ALIASES.put("AR", "阿根廷|Argentina");
        ALIASES.put("PL", "波兰|波蘭|Poland");
        ALIASES.put("NZ", "新西兰|紐西蘭|New Zealand");
        ALIASES.put("IE", "爱尔兰|愛爾蘭|Ireland");
        ALIASES.put("NO", "挪威|Norway");
        ALIASES.put("DK", "丹麦|丹麥|Denmark");
        ALIASES.put("PT", "葡萄牙|Portugal");
        ALIASES.put("AT", "奥地利|奧地利|Austria");
        for (Map.Entry<String, String> entry : ALIASES.entrySet()) {
            PATTERNS.add(new java.util.AbstractMap.SimpleImmutableEntry<>(entry.getKey(),
                    Pattern.compile(regionPattern(entry.getKey()), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)));
        }
    }

    private Groups() {}

    public static String flagOf(String code) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < code.length(); i++) builder.appendCodePoint(FLAG_BASE + (code.charAt(i) - 'A'));
        return builder.toString();
    }

    private static boolean isHan(String label) {
        for (int i = 0; i < label.length(); ) {
            int cp = label.codePointAt(i);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    private static String regionPattern(String code) {
        String[] labels = ALIASES.get(code).split("\\|", -1);
        List<String> han = new ArrayList<>(), latin = new ArrayList<>();
        for (String label : labels) {
            if (label.isEmpty()) continue;
            if (isHan(label)) han.add(label);
            else latin.add(label);
        }
        List<String> parts = new ArrayList<>();
        parts.add(flagOf(code));
        parts.addAll(han);
        List<String> codes = new ArrayList<>();
        codes.add(code);
        codes.addAll(latin);
        parts.add("(^|[^a-zA-Z])(" + String.join("|", codes) + ")([^a-zA-Z]|$)");
        return String.join("|", parts);
    }

    private static String flagIn(String name) {
        int[] cps = name.codePoints().toArray();
        for (int i = 0; i + 1 < cps.length; i++) {
            if (cps[i] >= FLAG_BASE && cps[i] <= FLAG_LAST && cps[i + 1] >= FLAG_BASE && cps[i + 1] <= FLAG_LAST) {
                return new String(new char[]{(char) ('A' + cps[i] - FLAG_BASE), (char) ('A' + cps[i + 1] - FLAG_BASE)});
            }
        }
        return null;
    }

    public static String regionOf(String name) {
        if (name == null) return "";
        String flag = flagIn(name);
        if (flag != null) return flag;
        if (name.contains("印度尼西亚") || name.contains("印度尼西亞")) return "ID";
        for (Map.Entry<String, Pattern> entry : PATTERNS) {
            if (entry.getValue().matcher(name).find()) return entry.getKey();
        }
        return "";
    }

    private static List<Object> list(Object value) {
        return value instanceof List ? YamlConfig.asList(value) : new ArrayList<>();
    }

    private static List<String> groupNames(Map<String, Object> source) {
        List<String> names = new ArrayList<>();
        for (Object raw : list(source.get("proxy-groups"))) {
            Map<String, Object> group = YamlConfig.asMap(raw);
            if (group != null && group.get("name") instanceof String) names.add((String) group.get("name"));
        }
        return names;
    }

    public static boolean forbidden(String name) {
        return name != null && (RESERVED.contains(name.toUpperCase(Locale.ROOT)) || MihomoApi.isNotice(name));
    }

    public static JSONArray groupCatalog(Map<String, Object> source, JSONObject liveProviders) {
        Map<String, JSONObject> nodes = new LinkedHashMap<>();
        Set<String> policies = new LinkedHashSet<>(groupNames(source));
        for (Object raw : list(source.get("proxies"))) include(nodes, policies, raw);
        Map<String, Object> providers = YamlConfig.asMap(source.get("proxy-providers"));
        if (providers != null) {
            JSONObject liveRoot = liveProviders == null ? null : liveProviders.optJSONObject("providers");
            for (String key : providers.keySet()) {
                JSONObject liveProvider = liveRoot == null ? null : liveRoot.optJSONObject(key);
                JSONArray live = liveProvider == null ? null : liveProvider.optJSONArray("proxies");
                if (live != null) {
                    for (int i = 0; i < live.length(); i++) includeJson(nodes, policies, live.optJSONObject(i));
                } else {
                    Map<String, Object> provider = YamlConfig.asMap(providers.get(key));
                    if (provider == null || Boolean.TRUE.equals(provider.get("override"))) continue;
                    for (Object item : list(provider.get("payload"))) include(nodes, policies, item);
                }
            }
        }
        JSONArray result = new JSONArray();
        for (JSONObject node : nodes.values()) result.put(node);
        return result;
    }

    private static void include(Map<String, JSONObject> nodes, Set<String> policies, Object raw) {
        Map<String, Object> node = YamlConfig.asMap(raw);
        if (node == null) return;
        Object nameValue = node.get("name");
        String name = nameValue instanceof String ? (String) nameValue : null;
        String type = node.get("type") == null ? "" : String.valueOf(node.get("type"));
        addNode(nodes, policies, name, type);
    }

    private static void includeJson(Map<String, JSONObject> nodes, Set<String> policies, JSONObject node) {
        if (node == null) return;
        Object nameValue = node.opt("name");
        String name = nameValue instanceof String ? (String) nameValue : null;
        addNode(nodes, policies, name, node.optString("type", ""));
    }

    private static void addNode(Map<String, JSONObject> nodes, Set<String> policies, String name, String type) {
        if (name == null || name.trim().isEmpty() || name.length() > 1024) return;
        if (name.matches(".*[\\x00-\\x1f\\x7f].*")) return;
        if (policies.contains(name) || forbidden(name) || nodes.containsKey(name)) return;
        if (NODE_TYPE_SKIP.matcher(type).matches()) return;
        JSONObject entry = new JSONObject();
        try {
            entry.put("name", name);
            entry.put("type", type);
            entry.put("region", regionOf(name));
        } catch (JSONException error) {
            return;
        }
        nodes.put(name, entry);
    }

    private static void validateName(String name, Map<String, Object> source, JSONArray saved, String id) {
        boolean invalid = name == null || name.isEmpty() || name.length() > 48 || forbidden(name)
                || INVALID_NAME_CHARS.matcher(name).find() || name.equals(".") || name.equals("..");
        if (invalid) throw new NovaError("请输入有效的策略组名称，最多 48 个字符，请避开保留名称和特殊符号");
        String key = name.toLowerCase(Locale.ROOT);
        List<String> taken = new ArrayList<>();
        taken.add(WRAPPER_NAME);
        taken.addAll(groupNames(source));
        taken.addAll(YamlConfig.providerNames(source));
        for (Object raw : list(source.get("proxies"))) {
            Map<String, Object> proxy = YamlConfig.asMap(raw);
            if (proxy != null && proxy.get("name") instanceof String) taken.add((String) proxy.get("name"));
        }
        for (int i = 0; i < saved.length(); i++) {
            JSONObject group = saved.optJSONObject(i);
            if (group == null) continue;
            if (id != null && id.equals(group.optString("id"))) continue;
            taken.add(group.optString("name"));
        }
        for (String item : taken) {
            if (item != null && item.toLowerCase(Locale.ROOT).equals(key)) throw new NovaError("名称与已有节点或策略组重名，请换一个名称");
        }
    }

    private static List<String> uniqueStrings(JSONArray array) {
        List<String> values = new ArrayList<>();
        if (array == null) return values;
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (item instanceof String && !values.contains(item)) values.add((String) item);
        }
        return values;
    }

    public static JSONObject makeGroup(JSONObject input, JSONArray saved, JSONArray catalog, Map<String, Object> source) {
        try {
            String name = input.opt("name") instanceof String ? input.optString("name").trim() : "";
            String id = input.opt("id") instanceof String && !input.optString("id").isEmpty() ? input.optString("id") : null;
            JSONObject original = null;
            if (id != null) {
                for (int i = 0; i < saved.length(); i++) {
                    JSONObject item = saved.optJSONObject(i);
                    if (item != null && id.equals(item.optString("id"))) original = item;
                }
                if (original == null) throw new NovaError("要编辑的策略组不存在");
            }
            if (original == null && saved.length() >= 64) throw new NovaError("每份订阅最多可创建 64 个策略组");
            validateName(name, source, saved, id);
            for (int i = 0; i < catalog.length(); i++) {
                JSONObject node = catalog.optJSONObject(i);
                if (node != null && node.optString("name").toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) {
                    throw new NovaError("名称与订阅节点重名");
                }
            }
            Object retest;
            if (input.has("retest") && !input.isNull("retest")) retest = input.opt("retest");
            else if (original != null && original.has("retest")) retest = original.opt("retest");
            else retest = Boolean.TRUE;
            if (!(retest instanceof Boolean)) throw new NovaError("失败复测选项无效");

            JSONObject group = new JSONObject();
            group.put("id", original != null ? original.optString("id") : UUID.randomUUID().toString());
            group.put("name", name);
            Object kindValue = input.opt("kind");
            String kind = kindValue instanceof String ? (String) kindValue : "";
            group.put("kind", kind);
            group.put("retest", retest);
            if ("region".equals(kind)) {
                List<String> regions = uniqueStrings(input.optJSONArray("regions"));
                Set<String> known = new HashSet<>();
                Set<String> catalogRegions = new HashSet<>();
                for (int i = 0; i < catalog.length(); i++) {
                    JSONObject node = catalog.optJSONObject(i);
                    if (node == null) continue;
                    String region = node.optString("region", "");
                    catalogRegions.add(region);
                    known.add(region);
                }
                if (original != null) for (String region : uniqueStrings(original.optJSONArray("regions"))) known.add(region);
                if (regions.isEmpty()) throw new NovaError("请选择有效的国家或地区");
                boolean any = false, allKnown = true;
                for (String code : regions) {
                    if (!code.matches("^[A-Z]{2}$")) throw new NovaError("请选择有效的国家或地区");
                    if (catalogRegions.contains(code)) any = true;
                    if (!known.contains(code)) allKnown = false;
                }
                if (!any || !allKnown) throw new NovaError("所选地区没有可用节点");
                JSONArray array = new JSONArray();
                for (String code : regions) array.put(code);
                group.put("regions", array);
            } else if ("manual".equals(kind)) {
                List<String> members = uniqueStrings(input.optJSONArray("members"));
                Set<String> known = new HashSet<>();
                for (int i = 0; i < catalog.length(); i++) {
                    JSONObject node = catalog.optJSONObject(i);
                    if (node != null) known.add(node.optString("name"));
                }
                Set<String> previous = new HashSet<>(original != null ? uniqueStrings(original.optJSONArray("members")) : new ArrayList<>());
                boolean anyKnown = false, bad = false;
                for (String member : members) {
                    if (known.contains(member)) anyKnown = true;
                    else if (!previous.contains(member)) bad = true;
                }
                if (members.isEmpty() || !anyKnown) throw new NovaError("请至少选择一个可用节点");
                if (bad) throw new NovaError("部分节点已失效，请重新选择");
                JSONArray array = new JSONArray();
                for (String member : members) array.put(member);
                group.put("members", array);
            } else {
                throw new NovaError("请选择有效的分组方式");
            }
            return group;
        } catch (org.json.JSONException error) {
            throw new NovaError("策略组数据无效");
        }
    }

    private static String escapeRegex(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ("\\^$.|?*+()[]{}".indexOf(c) >= 0) out.append('\\');
            out.append(c);
        }
        return out.toString().replace("`", "\\x60");
    }

    private static String providerFilter(JSONObject group) {
        if ("region".equals(group.optString("kind"))) {
            JSONArray regions = group.optJSONArray("regions");
            List<String> flags = new ArrayList<>(), patterns = new ArrayList<>();
            if (regions != null) {
                for (int i = 0; i < regions.length(); i++) {
                    String code = regions.optString(i);
                    flags.add(flagOf(code));
                    patterns.add(regionPattern(code).replace("[^a-zA-Z]", "[^a-zA-Z\uD83C\uDDE6-\uD83C\uDDFF]"));
                }
            }
            return "(?i)^[^\uD83C\uDDE6-\uD83C\uDDFF]*(" + String.join("|", flags) + "|(" + String.join("|", patterns) + ")[^\uD83C\uDDE6-\uD83C\uDDFF]*$)";
        }
        List<String> escaped = new ArrayList<>();
        JSONArray members = group.optJSONArray("members");
        if (members != null) for (int i = 0; i < members.length(); i++) escaped.add(escapeRegex(members.optString(i)));
        return "^(" + String.join("|", escaped) + ")$";
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> withGroups(Map<String, Object> source, JSONArray saved, String url) {
        if (saved == null || saved.length() == 0) return source;
        List<Object> policies = new ArrayList<>();
        List<Object> existingGroups = list(source.get("proxy-groups"));
        for (Object raw : existingGroups) {
            Map<String, Object> group = YamlConfig.asMap(raw);
            if (group == null) continue;
            policies.add(new LinkedHashMap<>(group));
        }
        String original = MihomoApi.defaultPolicy(source);
        int targetIndex = -1;
        for (int i = 0; i < policies.size(); i++) {
            Map<String, Object> group = (Map<String, Object>) policies.get(i);
            List<Object> proxies = list(group.get("proxies"));
            if (original != null && original.equals(group.get("name")) && "select".equals(group.get("type")) && !proxies.isEmpty()) {
                targetIndex = i;
                break;
            }
        }
        Map<String, Object> config = source;
        List<String> customNames = new ArrayList<>();
        for (int i = 0; i < saved.length(); i++) customNames.add(saved.optJSONObject(i).optString("name"));
        Map<String, Object> inlineSource = new LinkedHashMap<>();
        inlineSource.put("proxies", source.get("proxies"));
        JSONArray inline = groupCatalog(inlineSource, null);
        List<String> providers = YamlConfig.providerNames(source);
        for (int g = 0; g < saved.length(); g++) {
            JSONObject group = saved.optJSONObject(g);
            validateName(group.optString("name"), source, saved, group.optString("id"));
            boolean regional = "region".equals(group.optString("kind"));
            Set<String> selected = new HashSet<>(regional ? uniqueStrings(group.optJSONArray("regions")) : uniqueStrings(group.optJSONArray("members")));
            List<String> proxies = new ArrayList<>();
            for (int i = 0; i < inline.length(); i++) {
                JSONObject node = inline.optJSONObject(i);
                if (node == null) continue;
                if (selected.contains(regional ? node.optString("region") : node.optString("name"))) proxies.add(node.optString("name"));
            }
            Map<String, Object> nativeGroup = new LinkedHashMap<>();
            nativeGroup.put("name", group.optString("name"));
            nativeGroup.put("type", "url-test");
            nativeGroup.put("url", url);
            nativeGroup.put("interval", 300);
            nativeGroup.put("tolerance", 30);
            nativeGroup.put("lazy", true);
            nativeGroup.put("timeout", 5000);
            nativeGroup.put("empty-fallback", "REJECT");
            if (!providers.isEmpty()) {
                nativeGroup.put("use", new ArrayList<>(providers));
                nativeGroup.put("filter", providerFilter(group));
                nativeGroup.put("exclude-filter", EXCLUDE_FILTER);
                nativeGroup.put("exclude-type", "Direct|Reject|Dns|Pass");
            }
            if (!proxies.isEmpty()) nativeGroup.put("proxies", proxies);
            else if (providers.isEmpty()) nativeGroup.put("proxies", new ArrayList<>(Arrays.asList("REJECT")));
            policies.add(nativeGroup);
        }
        if (targetIndex != -1) appendCustom(policies, targetIndex, customNames);
        else {
            Set<String> occupied = new HashSet<>();
            occupied.addAll(groupNames(source));
            for (Object raw : list(source.get("proxies"))) {
                Map<String, Object> proxy = YamlConfig.asMap(raw);
                if (proxy != null && proxy.get("name") instanceof String) occupied.add((String) proxy.get("name"));
            }
            occupied.addAll(customNames);
            String wrapper = WRAPPER_NAME;
            while (occupied.contains(wrapper)) wrapper += " ·";
            Map<String, Object> wrapperGroup = new LinkedHashMap<>();
            wrapperGroup.put("name", wrapper);
            wrapperGroup.put("type", "select");
            List<Object> members = new ArrayList<>();
            members.add(original != null ? original : "DIRECT");
            members.addAll(customNames);
            wrapperGroup.put("proxies", members);
            policies.add(0, wrapperGroup);
            config = new LinkedHashMap<>(source);
            List<Object> rules = new ArrayList<>(list(source.get("rules")));
            int index = -1;
            for (int i = 0; i < rules.size(); i++) {
                Object rule = rules.get(i);
                if (rule instanceof String && ((String) rule).matches("^\\s*(?i:MATCH|FINAL)\\s*,.*")) {
                    index = i;
                    break;
                }
            }
            if (index < 0) rules.add("MATCH," + wrapper);
            else {
                String rule = (String) rules.get(index);
                rules.set(index, rule.replaceFirst("(?i)^(\\s*(?:MATCH|FINAL)\\s*,)[^,]+", "$1" + java.util.regex.Matcher.quoteReplacement(wrapper)));
            }
            config.put("rules", rules);
        }
        int globalIndex = -1;
        for (int i = 0; i < policies.size(); i++) {
            Map<String, Object> group = (Map<String, Object>) policies.get(i);
            if ("GLOBAL".equals(group.get("name")) && "select".equals(group.get("type")) && !list(group.get("proxies")).isEmpty()) {
                globalIndex = i;
                break;
            }
        }
        if (globalIndex != -1 && !"GLOBAL".equals(original)) appendCustom(policies, globalIndex, customNames);
        config.put("proxy-groups", policies);
        return config;
    }

    @SuppressWarnings("unchecked")
    private static void appendCustom(List<Object> policies, int index, List<String> customNames) {
        Map<String, Object> policy = (Map<String, Object>) policies.get(index);
        Map<String, Object> copy = new LinkedHashMap<>(policy);
        List<Object> proxies = new ArrayList<>(list(policy.get("proxies")));
        proxies.addAll(customNames);
        copy.put("proxies", proxies);
        policies.set(index, copy);
    }

    public static JSONObject updateSelection(JSONObject before, JSONObject previous, JSONObject next) {
        JSONObject selection = new JSONObject();
        try {
            if (before != null) for (Iterator<String> it = before.keys(); it.hasNext(); ) {
                String key = it.next();
                selection.put(key, before.opt(key));
            }
            if (previous == null) return selection;
            String previousName = previous.optString("name");
            String nextName = next != null ? next.optString("name") : null;
            if (previousName.equals(nextName)) return selection;
            List<String> remove = new ArrayList<>();
            for (Iterator<String> it = selection.keys(); it.hasNext(); ) {
                String key = it.next();
                Object value = selection.opt(key);
                if (!(value instanceof String) || !value.equals(previousName)) continue;
                if (next != null) selection.put(key, nextName);
                else remove.add(key);
            }
            for (String key : remove) selection.remove(key);
            return selection;
        } catch (Exception error) {
            throw new NovaError("数据序列化失败");
        }
    }
}
