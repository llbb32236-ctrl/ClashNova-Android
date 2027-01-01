package io.github.llbb32236ctrl.clashnova;

import android.content.Context;
import android.content.Intent;
import android.content.res.AssetManager;
import android.net.VpnService;
import android.os.Build;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clash Nova Android 的本地控制核心：配置/订阅、mihomo 生命周期、策略组、测速与用量。
 * 行为对齐桌版 app/lib/app.mjs 与 app/desktop/host.mjs，Windows 专属能力由 Android VPN 替代。
 */
public class NovaController {
    private static final String TAG = "NovaController";
    public static final String VERSION = "1.0.14";
    private static final int DEFAULT_MIXED = 17890;
    private static final int DEFAULT_CONTROL = 17891;
    private static final int DEFAULT_LAN = 17892;
    private static final long MAX_CORE_LOG_BYTES = 5L * 1024 * 1024;
    private static final String DEFAULT_DELAY_URL = "https://www.gstatic.com/generate_204";
    private static final String[] GEO_FILES = {"GeoSite.dat", "geoip.metadb"};
    private static final String[] THEMES = {"system", "light", "dark"};
    private static final String[] ACCENTS = {"nova", "coral", "blue", "jade", "violet"};

    private final Context context;
    private final AssetManager assets;
    private File dataDir, runtimeDir, profilesDir, configFile, coreLog, stateFile;
    private JSONObject state;
    private final List<String> trustedOrigins = new ArrayList<>();
    private volatile String sessionToken;
    private LocalServer server;

    private final Object coreLock = new Object();
    private final Object notificationTrafficLock = new Object();
    private final Map<String, long[]> notificationConnectionCounters = new LinkedHashMap<>();
    private long notificationTrafficSampleAt = 0;
    private int notificationTrafficPort = -1;
    private volatile Process coreProcess;
    private volatile boolean running = false;
    private volatile boolean ready = false;
    private volatile boolean starting = false;
    private volatile String coreVersion = null;
    private volatile int mixedPort = -1;
    private volatile int controllerPort = -1;
    private volatile long startedAt = 0;
    private volatile long generation = 0;
    private volatile String lastError = null;
    private volatile String ruleTarget = null;
    private volatile Set<String> knownNames = null;
    private CompletableFuture<JSONObject> startFuture = null;
    private volatile boolean vpnActive = false;
    private volatile String lastCoreProblem = null;

    private final Deque<String> logLines = new ArrayDeque<>();
    private final Object coreLogLock = new Object();
    private WeakReference<MainActivity> activityRef;
    private volatile CompletableFuture<Boolean> consentFuture;
    private UpdateManager updateManager;
    private final Object testAllLock = new Object();
    private boolean testingAllNodes = false;
    private static final int MAX_BATCH_TEST_NODES = 100;

    public NovaController(Context context) {
        this.context = context.getApplicationContext();
        this.assets = context.getAssets();
    }

    public void init() {
        dataDir = new File(context.getFilesDir(), "data");
        runtimeDir = new File(dataDir, "runtime");
        profilesDir = new File(dataDir, "profiles");
        configFile = new File(runtimeDir, "config.json");
        coreLog = new File(runtimeDir, "core.log");
        stateFile = new File(dataDir, "state.json");
        dataDir.mkdirs();
        runtimeDir.mkdirs();
        profilesDir.mkdirs();
        state = loadState();
        byte[] token = new byte[24];
        new SecureRandom().nextBytes(token);
        sessionToken = hex(token);
        updateManager = new UpdateManager(context, this, VERSION);
    }

    // ── 基础设施 ────────────────────────────────────────────────────────────
    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return out.toString();
    }

    private static String nowIso() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }

    private static String message(Throwable error) {
        if (error == null) return "未知错误";
        String text = error.getMessage();
        return text != null && !text.isEmpty() ? text : error.getClass().getSimpleName();
    }

    private static String scrub(String value) {
        if (value == null) return null;
        String cleaned = value.replaceAll("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f]", " ").trim();
        return cleaned.length() > 600 ? cleaned.substring(0, 600) + "…" : cleaned;
    }

    private String publicEndpoint(String value) {
        if (value == null) return null;
        try {
            URL url = new URL(value);
            int port = url.getPort();
            return url.getProtocol() + "://" + url.getHost() + (port != -1 ? ":" + port : "") + (url.getPath() == null ? "" : url.getPath());
        } catch (Exception error) {
            return value;
        }
    }

    public synchronized int ensureServer() throws Exception {
        if (server == null) {
            server = new LocalServer(this, assets, sessionToken);
            server.start();
        }
        return server.port();
    }

    public void attachActivity(MainActivity activity) {
        activityRef = new WeakReference<>(activity);
    }

    public String uiSessionToken() {
        return sessionToken;
    }

    public void detachActivity(MainActivity activity) {
        if (activityRef != null && activityRef.get() == activity) activityRef = null;
    }

    public void onUiReady() {
        try {
            if (settings().optBoolean("autoStart", true) && activeProfile() != null && !running && !starting) autoStartQuietly();
        } catch (Throwable error) {
            Log.w(TAG, "auto start failed", error);
        }
    }

    public void onUiResumed() {
        UpdateManager manager = updateManager;
        if (manager != null) manager.onActivityResumed();
    }

    public MainActivity currentActivity() {
        return activityRef != null ? activityRef.get() : null;
    }

    /** 核心正在运行且已就绪时返回本机 mihomo 混合端口，供应用内更新经由代理访问 GitHub。 */
    public int activeMixedPort() {
        return running && ready && mixedPort > 0 ? mixedPort : -1;
    }

    /** 调起系统安装器前先断开 VPN 并停止核心，避免安装替换应用时仍有代理在运行。 */
    public void stopCoreForUpdate() {
        stopCoreInternal(false);
    }

    // ── 状态文件 ────────────────────────────────────────────────────────────
    private static String readFile(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void writePrivate(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        File temporary = new File(parent, file.getName() + "." + UUID.randomUUID() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
        if (!temporary.renameTo(file)) {
            // 某些文件系统不支持覆盖式 rename，先删旧文件再重试。
            if (file.exists() && !file.delete()) {
                temporary.delete();
                throw new IOException("无法写入 " + file.getName());
            }
            if (!temporary.renameTo(file)) {
                temporary.delete();
                throw new IOException("无法写入 " + file.getName());
            }
        }
    }

    private JSONObject appearance(String theme, String accent) {
        JSONObject value = new JSONObject();
        try {
            value.put("theme", Arrays.asList(THEMES).contains(theme) ? theme : "system");
            value.put("accent", Arrays.asList(ACCENTS).contains(accent) ? accent : "nova");
        } catch (Exception ignored) {
        }
        return value;
    }

    private JSONObject settings() {
        JSONObject value = state.optJSONObject("settings");
        return value != null ? value : new JSONObject();
    }

    private String mode() {
        String value = settings().optString("mode", "rule");
        return Arrays.asList("rule", "global", "direct").contains(value) ? value : "rule";
    }

    private String secret() {
        return state.optString("secret", "");
    }

    private String delayTestUrl() {
        String value = settings().optString("delayTestUrl", DEFAULT_DELAY_URL);
        return value.matches("^https?://.*") ? value : DEFAULT_DELAY_URL;
    }

    private JSONObject defaultState() {
        JSONObject root = new JSONObject();
        try {
            byte[] secretBytes = new byte[18];
            new SecureRandom().nextBytes(secretBytes);
            JSONObject defaults = new JSONObject();
            defaults.put("autoStart", true);
            defaults.put("mode", "rule");
            defaults.put("delayTestUrl", DEFAULT_DELAY_URL);
            defaults.put("mixedPort", DEFAULT_MIXED);
            defaults.put("controllerPort", DEFAULT_CONTROL);
            root.put("version", 1);
            root.put("secret", hex(secretBytes));
            root.put("settings", defaults);
            root.put("appearance", appearance("system", "nova"));
            root.put("activeProfileId", JSONObject.NULL);
            root.put("profiles", new JSONArray());
            root.put("selection", new JSONObject());
        } catch (Exception ignored) {
        }
        return root;
    }

    private JSONObject loadState() {
        JSONObject fallback = defaultState();
        try {
            if (!stateFile.exists()) return fallback;
            String rawText = readFile(stateFile).replace("\uFEFF", "");
            Object parsed = Json.parse(rawText);
            if (!(parsed instanceof JSONObject)) return fallback;
            JSONObject raw = (JSONObject) parsed;
            JSONObject result = fallback;
            String secret = raw.optString("secret", "");
            if (!secret.isEmpty()) result.put("secret", secret);
            JSONObject rawSettings = raw.optJSONObject("settings");
            JSONObject nextSettings = new JSONObject();
            nextSettings.put("autoStart", rawSettings == null || rawSettings.opt("autoStart") instanceof Boolean ? (rawSettings == null || rawSettings.optBoolean("autoStart", true)) : true);
            String mode = rawSettings == null ? "rule" : rawSettings.optString("mode", "rule");
            nextSettings.put("mode", Arrays.asList("rule", "global", "direct").contains(mode) ? mode : "rule");
            String delay = rawSettings == null ? DEFAULT_DELAY_URL : rawSettings.optString("delayTestUrl", DEFAULT_DELAY_URL);
            nextSettings.put("delayTestUrl", delay.matches("^https?://.*") ? delay : DEFAULT_DELAY_URL);
            for (String key : new String[]{"mixedPort", "controllerPort"}) {
                int port = rawSettings == null ? (key.equals("mixedPort") ? DEFAULT_MIXED : DEFAULT_CONTROL) : rawSettings.optInt(key, key.equals("mixedPort") ? DEFAULT_MIXED : DEFAULT_CONTROL);
                if (port < 1024 || port > 65535) port = key.equals("mixedPort") ? DEFAULT_MIXED : DEFAULT_CONTROL;
                nextSettings.put(key, port);
            }
            result.put("settings", nextSettings);
            JSONObject rawAppearance = raw.optJSONObject("appearance");
            result.put("appearance", appearance(rawAppearance == null ? null : rawAppearance.optString("theme"), rawAppearance == null ? null : rawAppearance.optString("accent")));
            JSONArray profiles = new JSONArray();
            JSONArray rawProfiles = raw.optJSONArray("profiles");
            if (rawProfiles != null) {
                for (int i = 0; i < rawProfiles.length(); i++) {
                    JSONObject profile = rawProfiles.optJSONObject(i);
                    if (profile == null) continue;
                    String id = profile.optString("id", "");
                    if (!id.matches("^[\\w-]{1,128}$") || !(profile.opt("name") instanceof String)) continue;
                    profiles.put(profile);
                }
            }
            result.put("profiles", profiles);
            String activeId = raw.opt("activeProfileId") instanceof String ? raw.optString("activeProfileId") : null;
            boolean exists = false;
            for (int i = 0; i < profiles.length(); i++) if (activeId != null && activeId.equals(profiles.optJSONObject(i).optString("id"))) exists = true;
            result.put("activeProfileId", exists ? activeId : JSONObject.NULL);
            JSONObject selection = raw.optJSONObject("selection");
            if (selection != null) result.put("selection", selection);
            return result;
        } catch (Exception error) {
            Log.w(TAG, "state load failed, using defaults", error);
            return fallback;
        }
    }

    private void save() {
        try {
            writePrivate(stateFile, state.toString(2));
        } catch (Exception error) {
            throw new NovaError("保存状态失败：" + message(error));
        }
    }

    private JSONArray profiles() {
        JSONArray value = state.optJSONArray("profiles");
        if (value == null) {
            value = new JSONArray();
            try {
                state.put("profiles", value);
            } catch (Exception ignored) {
            }
        }
        return value;
    }

    private JSONObject activeProfile() {
        Object active = state.opt("activeProfileId");
        if (!(active instanceof String)) return null;
        JSONArray list = profiles();
        for (int i = 0; i < list.length(); i++) {
            JSONObject profile = list.optJSONObject(i);
            if (profile != null && active.equals(profile.optString("id"))) return profile;
        }
        return null;
    }

    private JSONObject findProfile(String id) {
        JSONArray list = profiles();
        for (int i = 0; i < list.length(); i++) {
            JSONObject profile = list.optJSONObject(i);
            if (profile != null && id != null && id.equals(profile.optString("id"))) return profile;
        }
        return null;
    }

    private void log(String value) {
        String line = "[proxy-center] " + scrub(value);
        addLogLine(nowIso() + " " + line);
        Log.i(TAG, line);
    }

    private void addLogLine(String line) {
        synchronized (logLines) {
            logLines.addLast(line);
            while (logLines.size() > 500) logLines.removeFirst();
        }
        synchronized (coreLogLock) {
            try {
                if (coreLog.exists() && coreLog.length() >= MAX_CORE_LOG_BYTES) coreLog.delete();
                try (FileOutputStream output = new FileOutputStream(coreLog, true)) {
                    output.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private JSONArray tailLogs(int count) {
        int limit = Math.max(1, Math.min(500, count));
        List<String> snapshotLines;
        synchronized (logLines) {
            snapshotLines = new ArrayList<>(logLines);
        }
        int from = Math.max(0, snapshotLines.size() - limit);
        JSONArray result = new JSONArray();
        for (int i = from; i < snapshotLines.size(); i++) result.put(snapshotLines.get(i));
        return result;
    }

    // ── VPN 权限与生命周期回调 ──────────────────────────────────────────────
    public void onVpnConsentResult(boolean granted) {
        CompletableFuture<Boolean> future = consentFuture;
        consentFuture = null;
        if (future != null) future.complete(granted);
    }

    private boolean requestVpnPermissionBlocking() throws Exception {
        if (VpnService.prepare(context) == null) return true;
        MainActivity activity = activityRef != null ? activityRef.get() : null;
        if (activity == null) throw new NovaError("请先打开 Clash Nova 主界面再启动 VPN");
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        consentFuture = future;
        activity.runOnUiThread(() -> {
            try {
                Intent intent = VpnService.prepare(context);
                if (intent == null) {
                    onVpnConsentResult(true);
                    return;
                }
                activity.startActivityForResult(intent, MainActivity.REQUEST_VPN);
            } catch (Throwable error) {
                onVpnConsentResult(false);
            }
        });
        try {
            Boolean granted = future.get(120, TimeUnit.SECONDS);
            return Boolean.TRUE.equals(granted);
        } catch (TimeoutException timeout) {
            consentFuture = null;
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void onVpnEstablishFailed(String reason) {
        synchronized (coreLock) {
            CompletableFuture<JSONObject> future = startFuture;
            startFuture = null;
            starting = false;
            vpnActive = false;
            lastError = reason;
            if (future != null) future.completeExceptionally(new NovaError(reason));
        }
    }

    public void onVpnEstablished(final android.os.ParcelFileDescriptor pfd) {
        final long attempt;
        synchronized (coreLock) {
            attempt = generation;
            if (!starting || startFuture == null) {
                // 启动已被取消：把 fd 关掉，避免留下空跑的 VPN。
                NovaService svc = NovaService.instance;
                if (svc != null) svc.shutdownVpn();
                return;
            }
        }
        Thread thread = new Thread(() -> {
            try {
                JSONObject profile = activeProfile();
                if (profile == null) throw new NovaError("还没有配置：请先在“配置”里添加订阅或粘贴 YAML");
                YamlConfig.Analyzed parsed = YamlConfig.analyzeProfile(readProfileText(profile));
                startCoreProcess(attempt, parsed, pfd);
            } catch (Throwable error) {
                failAttempt(attempt, message(error));
                NovaService svc = NovaService.instance;
                if (svc != null) svc.shutdownVpn();
            }
        }, "nova-core-up");
        thread.setDaemon(true);
        thread.start();
    }

    public void onVpnClosed(NovaService service) {
        vpnActive = false;
        boolean active;
        synchronized (coreLock) {
            active = starting || running || ready || coreProcess != null || startFuture != null;
        }
        if (active) {
            lastError = "VPN 连接已断开，代理已停止";
            stopCoreInternal(true);
        }
    }

    public void onVpnRevoked() {
        vpnActive = false;
        boolean wasActive = running || ready || starting;
        stopCoreInternal(true);
        if (wasActive) lastError = "VPN 已被系统或其他 VPN 应用断开";
    }

    // ── mihomo 核心生命周期 ─────────────────────────────────────────────────
    private File coreBinary() {
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libmihomo.so");
        if (!binary.exists()) throw new NovaError("未找到 mihomo 核心（当前设备架构不受支持）");
        return binary;
    }

    private void ensureGeoData() {
        for (String name : GEO_FILES) {
            File destination = new File(dataDir, name);
            if (destination.exists() && destination.length() > 0) continue;
            try (InputStream input = assets.open("data/" + name)) {
                File temporary = new File(dataDir, name + ".tmp");
                try (FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[65536];
                    int read;
                    while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                }
                if (!temporary.renameTo(destination)) {
                    destination.delete();
                    temporary.renameTo(destination);
                }
                log("geo data ready: " + name);
            } catch (Throwable error) {
                Log.w(TAG, "geo data " + name + " copy failed: " + message(error));
            }
        }
    }

    private static boolean portAvailable(int port) {
        try (ServerSocket test = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private int chooseFreePort(int preferred, Set<Integer> avoid) {
        for (int offset = 0; offset < 80 && preferred + offset <= 65535; offset++) {
            int port = preferred + offset;
            if (avoid.contains(port)) continue;
            if (portAvailable(port)) return port;
        }
        throw new NovaError("找不到空闲端口（从 " + preferred + " 开始）");
    }

    private Set<String> profileNameSet(Map<String, Object> data) {
        Set<String> names = new LinkedHashSet<>();
        List<Object> proxies = YamlConfig.asList(data.get("proxies"));
        if (proxies != null) for (Object raw : proxies) {
            Map<String, Object> proxy = YamlConfig.asMap(raw);
            if (proxy != null && proxy.get("name") instanceof String) names.add((String) proxy.get("name"));
        }
        List<Object> groups = YamlConfig.asList(data.get("proxy-groups"));
        if (groups != null) for (Object raw : groups) {
            Map<String, Object> group = YamlConfig.asMap(raw);
            if (group != null && group.get("name") instanceof String) names.add((String) group.get("name"));
        }
        return names;
    }

    /**
     * 子进程里承载 tun 的文件描述符编号。
     * Android 的 ProcessBuilder 只允许继承 0/1/2，因此启动核心前会把 VPN 的 tun fd
     * 临时 dup2 到 2 号描述符让子进程继承；配置里必须写 2，而不是父进程里的原始 fd 值。
     */
    private static final int CHILD_TUN_FD = 2;

    private boolean tunIpv6Enabled() {
        NovaService svc = NovaService.instance;
        return svc != null && svc.isIpv6Enabled();
    }

    private JSONObject tunConfig(int parentTunFd, boolean ipv6) {
        JSONObject tun = new JSONObject();
        try {
            tun.put("enable", true);
            tun.put("stack", "gvisor");
            tun.put("file-descriptor", parentTunFd > 0 ? CHILD_TUN_FD : 0);
            tun.put("auto-route", false);
            tun.put("auto-detect-interface", false);
            tun.put("mtu", 9000);
            JSONArray hijack = new JSONArray();
            hijack.put("any:53");
            hijack.put("tcp://any:53");
            tun.put("dns-hijack", hijack);
            if (ipv6) {
                JSONArray inet6 = new JSONArray();
                inet6.put("fdfe:dcba:9876::1/126");
                tun.put("inet6-address", inet6);
            }
        } catch (Exception ignored) {
        }
        return tun;
    }

    private JSONObject prepareRuntime(Map<String, Object> config, JSONObject profile, JSONArray customGroups, int fd) {
        JSONArray groups = customGroups != null ? customGroups : new JSONArray();
        Map<String, Object> grouped = Groups.withGroups(config, groups, delayTestUrl());
        Map<String, Object> profileCfg = new LinkedHashMap<>();
        Map<String, Object> existing = YamlConfig.asMap(grouped.get("profile"));
        if (existing != null) profileCfg.putAll(existing);
        profileCfg.put("store-selected", false);
        grouped.put("profile", profileCfg);
        Object org = Json.toOrg(grouped);
        JSONObject runtime = org instanceof JSONObject ? (JSONObject) org : new JSONObject();
        try {
            if (fd > 0) {
                boolean ipv6 = tunIpv6Enabled();
                runtime.put("tun", tunConfig(fd, ipv6));
                applyTunDns(runtime, ipv6);
                if (!ipv6) runtime.put("ipv6", false);
            }
        } catch (Exception ignored) {
        }
        return runtime;
    }

    private static final String[] DNS_SERVER_KEYS = {
            "nameserver", "default-nameserver", "fallback", "proxy-server-nameserver", "direct-nameserver"
    };

    private static final String[] DNS_POLICY_KEYS = {
            "nameserver-policy", "proxy-server-nameserver-policy"
    };

    /**
     * 自编译核心未启用 CMFA 的 UpdateSystemDNS 补丁：Android 上 "system" 解析器会读取
     * 不存在的 /etc/resolv.conf，随后退回 114.114.114.114 + 8.8.8.8。8.8.8.8 在国内网络
     * 常被劫持或返回空结果，与 114 抢答时会让 DIRECT 域名解析随机报 couldn't find ip。
     * 另外普通 UDP 53 也可能被网络劫持，而部分公共 DNS（如 doh.pub）对个别域名会返回
     * 空答案；批量解析时只要有一个空答案先返回，mihomo 就会把它当作最终结果。
     * 因此改用 IP 直连的阿里 DNS DoH（走 443/TLS，无需 bootstrap，两个地址同源一致）。
     */
    private static final String[] ANDROID_DEFAULT_DNS = {
            "https://223.5.5.5/dns-query", "https://223.6.6.6/dns-query"
    };

    /** default-nameserver 只用于解析 DoH/DoT 主机名，mihomo 要求纯 IP。 */
    private static final String[] ANDROID_BOOTSTRAP_DNS = {"223.5.5.5", "223.6.6.6"};

    private static JSONArray dnsArray(String[] servers) {
        JSONArray array = new JSONArray();
        for (String server : servers) array.put(server);
        return array;
    }

    private static JSONArray defaultDnsServers() {
        return dnsArray(ANDROID_DEFAULT_DNS);
    }

    private static JSONArray bootstrapDnsServers() {
        return dnsArray(ANDROID_BOOTSTRAP_DNS);
    }

    private static void addUniqueDns(JSONArray array, Object value) {
        for (int i = 0; i < array.length(); i++) {
            Object existing = array.opt(i);
            if (existing == null ? value == null : existing.equals(value)) return;
        }
        array.put(value);
    }

    private static void addSanitizedDnsServer(JSONArray result, String raw, boolean ipv6, String[] systemReplacement) {
        if (raw == null) return;
        String value = raw.trim();
        if (value.isEmpty()) return;
        if ("system".equalsIgnoreCase(value)) {
            for (String server : systemReplacement) addUniqueDns(result, server);
            return;
        }
        if (!ipv6 && isIpv6Server(value)) return;
        addUniqueDns(result, value);
    }

    /**
     * 规范化 DNS 服务器列表：IPv6 不可用时移除 IPv6 字面地址（含 [IPv6] 的 DoH/DoT），
     * 把在 Android 核心上不可用的 system 替换为显式 IPv4 DNS，并兼容 YAML 标量写法。
     * 返回 null 表示原值不是字符串/数组，保持原样。
     */
    private static JSONArray sanitizeDnsServers(Object raw, boolean ipv6, String[] systemReplacement) {
        JSONArray result = new JSONArray();
        if (raw instanceof JSONArray) {
            JSONArray list = (JSONArray) raw;
            for (int i = 0; i < list.length(); i++) {
                Object item = list.opt(i);
                if (item instanceof String) {
                    addSanitizedDnsServer(result, (String) item, ipv6, systemReplacement);
                } else {
                    addUniqueDns(result, item);
                }
            }
            return result;
        }
        if (raw instanceof String) {
            addSanitizedDnsServer(result, (String) raw, ipv6, systemReplacement);
            return result;
        }
        return null;
    }

    private static void sanitizeDnsPolicy(JSONObject dns, String key, boolean ipv6) throws Exception {
        JSONObject policy = dns.optJSONObject(key);
        if (policy == null) return;
        List<String> remove = new ArrayList<>();
        for (Iterator<String> it = policy.keys(); it.hasNext(); ) {
            String domain = it.next();
            JSONArray cleaned = sanitizeDnsServers(policy.opt(domain), ipv6, ANDROID_DEFAULT_DNS);
            if (cleaned == null) continue;
            if (cleaned.length() == 0) {
                remove.add(domain);
            } else {
                policy.put(domain, cleaned);
            }
        }
        for (String domain : remove) policy.remove(domain);
    }

    /**
     * VPN 模式下对齐桌版 app/desktop/network.mjs 的 createNetworkConfig：
     * 强制开启 mihomo DNS 并默认使用 fake-ip，避免订阅未配置 dns 时 TUN 接管后无法解析域名。
     * 底层网络没有可用 IPv6 时关闭 mihomo 的 IPv6 解析并剔除 IPv6 DNS 服务器；
     * 所有 system 解析器都替换为阿里 DNS DoH，并给 DIRECT 出站单独配置 direct-nameserver，
     * 避免订阅 DNS 返回空答案、UDP 53 被劫持或 Android 上退回不可靠的 8.8.8.8。
     */
    private void applyTunDns(JSONObject runtime, boolean ipv6) {
        try {
            JSONObject existing = runtime.optJSONObject("dns");
            JSONObject dns = new JSONObject();
            dns.put("enhanced-mode", "fake-ip");
            dns.put("fake-ip-range", "198.18.0.1/16");
            if (existing != null) {
                for (Iterator<String> it = existing.keys(); it.hasNext(); ) {
                    String key = it.next();
                    dns.put(key, existing.opt(key));
                }
            }
            dns.put("enable", true);
            if (!ipv6) {
                dns.put("ipv6", false);
                dns.remove("fake-ip-range6");
            }
            for (String key : DNS_SERVER_KEYS) {
                if (!dns.has(key)) continue;
                boolean bootstrap = "default-nameserver".equals(key);
                String[] replacement = bootstrap ? ANDROID_BOOTSTRAP_DNS : ANDROID_DEFAULT_DNS;
                JSONArray cleaned = sanitizeDnsServers(dns.opt(key), ipv6, replacement);
                if (cleaned == null) continue;
                if (cleaned.length() > 0) {
                    dns.put(key, cleaned);
                } else if (bootstrap) {
                    dns.put(key, bootstrapDnsServers());
                } else if ("nameserver".equals(key)) {
                    dns.put(key, defaultDnsServers());
                } else {
                    dns.remove(key);
                }
            }
            for (String key : DNS_POLICY_KEYS) {
                sanitizeDnsPolicy(dns, key, ipv6);
            }
            if (!dns.has("nameserver") || dns.isNull("nameserver")) dns.put("nameserver", defaultDnsServers());
            // default-nameserver 只负责解析 DoH/DoT 服务器名称。固定为 IP 引导 DNS，
            // 避免旧订阅留下 114/119 等明文 DNS 后继续产生超时或被网络劫持。
            dns.put("default-nameserver", bootstrapDnsServers());
            if (!dns.has("direct-nameserver") || dns.isNull("direct-nameserver")) dns.put("direct-nameserver", defaultDnsServers());
            dns.remove("listen");
            runtime.put("dns", dns);
        } catch (Exception ignored) {
        }
    }

    /** 判断 mihomo DNS 服务器条目是否指向 IPv6 字面地址（含 DoH/DoT 的 [IPv6] 主机）。 */
    private static boolean isIpv6Server(String server) {
        if (server == null) return false;
        String value = server.trim();
        if (value.isEmpty()) return false;
        int fragment = value.indexOf('#');
        if (fragment >= 0) value = value.substring(0, fragment);
        int scheme = value.indexOf("://");
        if (scheme >= 0) {
            String rest = value.substring(scheme + 3);
            int slash = rest.indexOf('/');
            String authority = slash >= 0 ? rest.substring(0, slash) : rest;
            int at = authority.lastIndexOf('@');
            if (at >= 0) authority = authority.substring(at + 1);
            if (authority.startsWith("[")) return true;
            int first = authority.indexOf(':');
            return first >= 0 && first != authority.lastIndexOf(':');
        }
        if (value.startsWith("[")) return true;
        int colon = value.lastIndexOf(':');
        if (colon >= 0 && value.substring(colon + 1).matches("\\d{1,5}")) value = value.substring(0, colon);
        return value.indexOf(':') >= 0;
    }

    private Map<String, Object> baseConfig(Map<String, Object> data) {
        int mixed = mixedPort > 0 ? mixedPort : settings().optInt("mixedPort", DEFAULT_MIXED);
        int control = controllerPort > 0 ? controllerPort : DEFAULT_CONTROL;
        return YamlConfig.buildMihomoConfig(data, mode(), mixed, control, secret(), trustedOrigins);
    }

    private JSONObject autoStartQuietly() {
        if (!settings().optBoolean("autoStart", true) || state.opt("activeProfileId") == null || state.isNull("activeProfileId")) return null;
        Thread thread = new Thread(() -> {
            try {
                ensureRunning();
            } catch (Throwable error) {
                if (starting) lastError = message(error);
                Log.w(TAG, "auto start failed: " + message(error));
            }
        }, "nova-autostart");
        thread.setDaemon(true);
        thread.start();
        return null;
    }

    private void reloadQuietly() {
        Thread thread = new Thread(() -> {
            try {
                stopCoreInternal(true);
                ensureRunning();
            } catch (Throwable error) {
                lastError = message(error);
                Log.w(TAG, "reload failed: " + message(error));
            }
        }, "nova-reload");
        thread.setDaemon(true);
        thread.start();
    }

    public JSONObject ensureRunning() {
        CompletableFuture<JSONObject> future;
        boolean launch = false;
        long attempt = 0;
        synchronized (coreLock) {
            if (running && ready && coreProcess != null && coreProcess.isAlive()) {
                try {
                    return status();
                } catch (Exception error) {
                    throw new NovaError(message(error));
                }
            }
            if (starting && startFuture != null) {
                future = startFuture;
            } else {
                if (activeProfile() == null) throw new NovaError("还没有配置：请先在“配置”里添加订阅或粘贴 YAML");
                starting = true;
                lastError = null;
                attempt = ++generation;
                startFuture = new CompletableFuture<>();
                future = startFuture;
                launch = true;
            }
        }
        if (launch) {
            final long captured = attempt;
            Thread thread = new Thread(() -> {
                try {
                    orchestrateStart(captured);
                } catch (Throwable error) {
                    failAttempt(captured, message(error));
                }
            }, "nova-start");
            thread.setDaemon(true);
            thread.start();
        }
        try {
            return future.get(150, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            synchronized (coreLock) {
                if (startFuture == future) {
                    startFuture = null;
                    starting = false;
                    lastError = "启动超时";
                }
            }
            throw new NovaError("启动超时");
        } catch (ExecutionException error) {
            throw new NovaError(message(error.getCause()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new NovaError("启动已取消");
        }
    }

    private void orchestrateStart(long attempt) {
        try {
            checkAttempt(attempt);
            JSONObject profile = activeProfile();
            if (profile == null) throw new NovaError("还没有配置：请先在“配置”里添加订阅或粘贴 YAML");
            // 先校验订阅文件仍可解析，避免授权后才发现配置损坏。
            YamlConfig.analyzeProfile(readProfileText(profile));
            checkAttempt(attempt);
            if (!requestVpnPermissionBlocking()) throw new NovaError("操作已取消：未授予 VPN 权限");
            checkAttempt(attempt);
            NovaService service = NovaService.instance;
            if (service != null && service.isShuttingDown()) {
                // 旧服务已请求关闭但 onDestroy 还没执行：等它彻底销毁，避免新启动被投递到正在退出的实例上。
                for (int i = 0; i < 100 && NovaService.instance != null; i++) {
                    Thread.sleep(50);
                }
                checkAttempt(attempt);
                service = NovaService.instance;
                if (service != null) throw new NovaError("正在断开上一个 VPN 连接，请稍后重试");
            }
            if (service == null) {
                vpnActive = true;
                context.startForegroundService(new Intent(context, NovaService.class));
                // 由 onVpnEstablished 继续后续流程。
                return;
            }
            if (!service.isEstablished()) {
                // 服务正在建立 VPN，等待它回调 onVpnEstablished。
                service.updateNotification("正在连接 VPN…");
                return;
            }
            startCoreProcess(attempt, YamlConfig.analyzeProfile(readProfileText(profile)), service.getTunInterface());
        } catch (Throwable error) {
            failAttempt(attempt, message(error));
        }
    }

    private void checkAttempt(long attempt) {
        synchronized (coreLock) {
            if (attempt != generation || !starting) throw new NovaError("启动已取消");
        }
    }

    private void failAttempt(long attempt, String reason) {
        CompletableFuture<JSONObject> future = null;
        synchronized (coreLock) {
            if (attempt == generation && startFuture != null) {
                future = startFuture;
                startFuture = null;
                starting = false;
            }
            if (reason != null && !reason.equals("启动已取消")) lastError = reason;
        }
        if (future != null) future.completeExceptionally(new NovaError(reason));
    }

    private void startCoreProcess(final long attempt, YamlConfig.Analyzed parsed, final android.os.ParcelFileDescriptor tunPfd) throws Exception {
        final int tunFd = tunPfd != null ? tunPfd.getFd() : -1;
        checkAttempt(attempt);
        ensureGeoData();
        JSONObject profile = activeProfile();
        if (profile == null) throw new NovaError("还没有配置：请先在“配置”里添加订阅或粘贴 YAML");
        String nextMode = mode();
        int mixed = chooseFreePort(settings().optInt("mixedPort", DEFAULT_MIXED), new HashSet<>());
        Set<Integer> avoid = new HashSet<>();
        avoid.add(mixed);
        int control = chooseFreePort(settings().optInt("controllerPort", DEFAULT_CONTROL), avoid);
        checkAttempt(attempt);
        knownNames = profileNameSet(parsed.data);
        Map<String, Object> base = YamlConfig.buildMihomoConfig(parsed.data, nextMode, mixed, control, secret(), trustedOrigins);
        JSONObject runtime = prepareRuntime(base, profile, profile.optJSONArray("customGroups"), tunFd);
        if (tunFd > 0) log("vpn tun ipv6=" + (tunIpv6Enabled() ? "enabled" : "disabled (no underlying IPv6)"));
        ruleTarget = ruleTargetOf(runtime);
        // 注意：不能用 org.json 的 toString()。Android 的 JSONStringer 会把 "/" 写成 "\/",
        // 而 mihomo 使用的 go-yaml v3 不接受 "/" 转义，会报 yaml: found unknown escape character。
        // Json.stringify 只转义 JSON/YAML 都支持的字符，且保持 "/" 原样。
        final String payload = Json.stringify(runtime);
        writePrivate(configFile, payload);
        lastCoreProblem = null;
        log("starting core mixed=" + mixed + " controller=" + control);
        final Process process;
        java.io.FileDescriptor savedErr = null;
        try {
            File binary = coreBinary();
            ProcessBuilder builder = new ProcessBuilder(binary.getAbsolutePath(), "-d", dataDir.getAbsolutePath(), "-f", configFile.getAbsolutePath());
            builder.directory(dataDir);
            builder.redirectErrorStream(false);
            builder.redirectOutput(ProcessBuilder.Redirect.PIPE);
            if (tunFd > 0) {
                // 把 tun fd 复制到 stderr(2)，子进程以 INHERIT 方式继承。
                // mihomo 日志走 stdout，stderr 仅用于把网卡交给核心；随后立刻恢复本进程的 stderr。
                savedErr = Os.dup(java.io.FileDescriptor.err);
                Os.dup2(tunPfd.getFileDescriptor(), CHILD_TUN_FD);
                builder.redirectError(ProcessBuilder.Redirect.INHERIT);
            } else {
                builder.redirectErrorStream(true);
            }
            try {
                process = builder.start();
            } finally {
                if (savedErr != null) {
                    try {
                        Os.dup2(savedErr, CHILD_TUN_FD);
                    } catch (Throwable ignored) {
                    }
                    try {
                        Os.close(savedErr);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (NovaError error) {
            throw error;
        } catch (Throwable error) {
            throw new NovaError("无法启动 mihomo 核心：" + message(error));
        }
        synchronized (coreLock) {
            if (attempt != generation || !starting) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
                throw new NovaError("启动已取消");
            }
            coreProcess = process;
            mixedPort = mixed;
            controllerPort = control;
        }
        Thread reader = new Thread(() -> pumpCoreOutput(process), "nova-core-log");
        reader.setDaemon(true);
        reader.start();
        try {
            long deadline = System.currentTimeMillis() + (tunFd > 0 ? 75000 : 30000);
            String version = null;
            while (System.currentTimeMillis() < deadline) {
                checkAttempt(attempt);
                if (!process.isAlive()) {
                    throw new NovaError("mihomo 已退出（code=" + safeExit(process) + "）");
                }
                version = MihomoApi.mihomoVersion(control, secret(), 1500);
                if (version != null) break;
                Thread.sleep(250);
            }
            if (version == null) throw new NovaError("等待 mihomo 核心就绪超时");
            if (tunFd > 0) {
                // 外部控制 API 在 applyRoute 阶段先于 updateTun 启动，GET /configs 可能短暂
                // 返回 tun.enable=false；轮询等待 TUN 就绪，超时后带上核心给出的错误原因。
                boolean tunEnabled = false;
                long tunDeadline = System.currentTimeMillis() + 15000;
                while (System.currentTimeMillis() < tunDeadline) {
                    checkAttempt(attempt);
                    if (!process.isAlive()) {
                        throw new NovaError("mihomo 已退出（code=" + safeExit(process) + "）");
                    }
                    Object configs = null;
                    try {
                        configs = MihomoApi.request(control, secret(), "GET", "/configs", null, 2500);
                    } catch (Throwable ignored) {
                    }
                    JSONObject tun = configs instanceof JSONObject ? ((JSONObject) configs).optJSONObject("tun") : null;
                    if (tun != null && tun.optBoolean("enable")) {
                        tunEnabled = true;
                        break;
                    }
                    Thread.sleep(200);
                }
                if (!tunEnabled) {
                    String detail = lastCoreProblem;
                    throw new NovaError("核心未启用 VPN 接管" + (detail != null && !detail.isEmpty() ? "：" + detail : "，请查看运行日志"));
                }
            }
            checkAttempt(attempt);
            reapplySelection(profile);
            CompletableFuture<JSONObject> future = null;
            synchronized (coreLock) {
                if (attempt != generation) throw new NovaError("启动已取消");
                coreVersion = version;
                running = true;
                ready = true;
                starting = false;
                startedAt = System.currentTimeMillis();
                vpnActive = true;
                future = startFuture;
                startFuture = null;
            }
            log("core running version=" + version + " mixed=" + mixed + " controller=" + control);
            NovaService svc = NovaService.instance;
            if (svc != null) svc.updateNotification("已连接 · 127.0.0.1:" + mixed);
            if (future != null) {
                try {
                    future.complete(status());
                } catch (Throwable ignored) {
                    future.complete(new JSONObject());
                }
            }
        } catch (Throwable error) {
            synchronized (coreLock) {
                if (coreProcess == process) coreProcess = null;
                if (attempt == generation) {
                    running = false;
                    ready = false;
                }
            }
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
            if (error instanceof NovaError) throw (NovaError) error;
            throw new NovaError(message(error));
        }
    }

    private static int safeExit(Process process) {
        try {
            return process.exitValue();
        } catch (Throwable error) {
            return -1;
        }
    }

    private void pumpCoreOutput(Process process) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String cleaned = scrub(line);
                if (cleaned != null && !cleaned.isEmpty()) {
                    addLogLine(cleaned);
                    String problem = coreProblem(cleaned);
                    if (problem != null) lastCoreProblem = problem;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String coreProblem(String line) {
        if (line == null) return null;
        String lower = line.toLowerCase(Locale.ROOT);
        if (!lower.contains("level=error") && !lower.contains("level=fatal")) return null;
        Matcher matcher = Pattern.compile("msg=\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(line);
        String text = matcher.find() ? matcher.group(1) : line;
        text = scrub(text);
        return text != null && text.length() > 240 ? text.substring(0, 240) + "…" : text;
    }

    private void reapplySelection(JSONObject profile) {
        if (profile == null) return;
        JSONObject selection = profile.optJSONObject("selection");
        if (selection == null) return;
        for (Iterator<String> it = selection.keys(); it.hasNext(); ) {
            String group = it.next();
            Object value = selection.opt(group);
            if (!(value instanceof String) || ((String) value).isEmpty()) continue;
            try {
                JSONObject body = new JSONObject();
                body.put("name", value);
                MihomoApi.request(controllerPort, secret(), "PUT", "/proxies/" + MihomoApi.segment(group), body, 5000);
            } catch (Throwable error) {
                Log.d(TAG, "reapply selection failed for " + group + ": " + message(error));
            }
        }
    }

    private static void destroyProcess(Process process) {
        if (process == null) return;
        try {
            process.destroy();
        } catch (Throwable ignored) {
        }
        try {
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                process.waitFor(1000, TimeUnit.MILLISECONDS);
            }
        } catch (Throwable error) {
            try {
                process.destroyForcibly();
            } catch (Throwable ignored) {
            }
        }
    }

    private void stopCoreInternal(boolean keepError) {
        Process process;
        CompletableFuture<JSONObject> pending;
        synchronized (coreLock) {
            generation++;
            pending = startFuture;
            startFuture = null;
            process = coreProcess;
            coreProcess = null;
            starting = false;
            running = false;
            ready = false;
            coreVersion = null;
            startedAt = 0;
            knownNames = null;
            ruleTarget = null;
            mixedPort = -1;
            controllerPort = -1;
            vpnActive = false;
        }
        if (pending != null) pending.completeExceptionally(new NovaError("启动已取消"));
        destroyProcess(process);
        if (!keepError) lastError = null;
        NovaService svc = NovaService.instance;
        if (svc != null) svc.shutdownVpn();
        if (!keepError) log("core stopped");
    }

    public JSONObject stopCore() {
        stopCoreInternal(false);
        try {
            return status();
        } catch (Exception error) {
            return new JSONObject();
        }
    }

    private void onCoreExit(Process process, int code) {
        CompletableFuture<JSONObject> future = null;
        synchronized (coreLock) {
            if (coreProcess != process) return;
            coreProcess = null;
            running = false;
            ready = false;
            coreVersion = null;
            startedAt = 0;
            starting = false;
            mixedPort = -1;
            controllerPort = -1;
            if (startFuture != null) {
                future = startFuture;
                startFuture = null;
            }
            lastError = "mihomo 核心已退出（code=" + code + "）";
        }
        log("core exited unexpectedly code=" + code);
        if (future != null) future.completeExceptionally(new NovaError(lastError));
        NovaService svc = NovaService.instance;
        if (svc != null) svc.shutdownVpn();
    }

    // ── 状态与快照 ──────────────────────────────────────────────────────────
    private JSONObject networkSnapshot() {
        JSONObject network = new JSONObject();
        try {
            network.put("proxy", false);
            network.put("tun", vpnActive && (running || starting || NovaService.instance != null));
            network.put("lan", JSONObject.NULL);
            network.put("addresses", new JSONArray());
        } catch (Exception ignored) {
        }
        return network;
    }

    private List<String> stringList(JSONArray array) {
        List<String> values = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (item instanceof String) values.add((String) item);
        }
        return values;
    }

    private JSONObject publicProfile(JSONObject profile, List<String> liveNotices) {
        JSONObject value = new JSONObject();
        try {
            value.put("id", profile.optString("id"));
            value.put("name", profile.optString("name"));
            value.put("type", profile.optString("type", "file"));
            value.put("url", profile.optString("url", "").isEmpty() ? JSONObject.NULL : Subscription.originOf(profile.optString("url")));
            value.put("quota", Quota.quotaSummary(profile, liveNotices));
            JSONArray storedNotices = profile.optJSONArray("notices");
            value.put("notices", storedNotices != null ? storedNotices : new JSONArray());
            value.put("createdAt", profile.has("createdAt") ? profile.opt("createdAt") : JSONObject.NULL);
            value.put("updatedAt", profile.has("updatedAt") ? profile.opt("updatedAt") : JSONObject.NULL);
            value.put("proxyCount", profile.optInt("proxyCount", 0));
            value.put("groupCount", profile.optInt("groupCount", 0));
            Object active = state.opt("activeProfileId");
            value.put("active", active instanceof String && active.equals(profile.optString("id")));
        } catch (Exception ignored) {
        }
        return value;
    }

    private JSONObject status() throws Exception {
        JSONObject result = new JSONObject();
        JSONObject settings = settings();
        JSONObject profile = activeProfile();
        JSONObject appearance = state.optJSONObject("appearance");
        result.put("running", running && ready);
        result.put("starting", starting);
        result.put("pluginVersion", VERSION);
        result.put("coreVersion", coreVersion != null ? coreVersion : JSONObject.NULL);
        result.put("mixedPort", running ? mixedPort : JSONObject.NULL);
        result.put("controllerPort", running ? controllerPort : JSONObject.NULL);
        result.put("mode", mode());
        result.put("appearance", appearance != null ? appearance : appearance("system", "nova"));
        result.put("autoStart", settings.optBoolean("autoStart", true));
        result.put("takeOverMagpie", false);
        result.put("magpieProxy", JSONObject.NULL);
        result.put("delayTestUrl", publicEndpoint(delayTestUrl()));
        result.put("activeProfileId", state.opt("activeProfileId"));
        result.put("activeProfileName", profile != null ? profile.optString("name") : JSONObject.NULL);
        result.put("profilesCount", profiles().length());
        result.put("uptimeMs", running && startedAt > 0 ? System.currentTimeMillis() - startedAt : 0);
        result.put("lastError", lastError != null ? scrub(lastError) : JSONObject.NULL);
        result.put("platform", "android");
        String arch = "unknown";
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) arch = Build.SUPPORTED_ABIS[0];
        result.put("arch", arch);
        result.put("dataDir", dataDir.getAbsolutePath());
        result.put("network", networkSnapshot());
        result.put("requestedPort", settings.optInt("mixedPort", DEFAULT_MIXED));
        JSONArray custom = new JSONArray();
        JSONArray saved = profile == null ? null : profile.optJSONArray("customGroups");
        if (saved != null) for (int i = 0; i < saved.length(); i++) {
            JSONObject group = saved.optJSONObject(i);
            if (group == null) continue;
            JSONObject item = new JSONObject();
            item.put("id", group.optString("id"));
            item.put("name", group.optString("name"));
            item.put("kind", group.optString("kind"));
            item.put("retest", !(group.has("retest") && Boolean.FALSE.equals(group.opt("retest"))));
            custom.put(item);
        }
        result.put("customGroups", custom);
        result.put("failover", JSONObject.NULL);
        return result;
    }

    private JSONObject proxies() {
        JSONObject result = new JSONObject();
        try {
            if (!(running && ready)) {
                result.put("running", running);
                result.put("starting", starting);
                result.put("groups", new JSONArray());
                result.put("mode", mode());
                result.put("delayTestUrl", publicEndpoint(delayTestUrl()));
                return result;
            }
            try {
                Object payload = MihomoApi.request(controllerPort, secret(), "GET", "/proxies", null, 6000);
                JSONObject summary = MihomoApi.summarizeProxies(payload instanceof JSONObject ? (JSONObject) payload : new JSONObject(), mode(), ruleTarget);
                result.put("running", true);
                for (Iterator<String> it = summary.keys(); it.hasNext(); ) {
                    String key = it.next();
                    result.put(key, summary.opt(key));
                }
                result.put("mode", mode());
                result.put("delayTestUrl", publicEndpoint(delayTestUrl()));
                return result;
            } catch (Throwable error) {
                result.put("running", true);
                result.put("groups", new JSONArray());
                result.put("mode", mode());
                result.put("delayTestUrl", publicEndpoint(delayTestUrl()));
                result.put("error", scrub(message(error)));
                return result;
            }
        } catch (Exception error) {
            return result;
        }
    }

    private JSONObject traffic() {
        if (!(running && ready)) return null;
        try {
            Object payload = MihomoApi.request(controllerPort, secret(), "GET", "/connections", null, 1600);
            return MihomoApi.summarizeConnections(payload instanceof JSONObject ? (JSONObject) payload : null);
        } catch (Throwable error) {
            return null;
        }
    }

    public static final class NotificationTraffic {
        public final long uploadRate;
        public final long downloadRate;
        public final long directUploadRate;
        public final long directDownloadRate;
        public final long proxyUploadRate;
        public final long proxyDownloadRate;

        NotificationTraffic(long uploadRate, long downloadRate, long directUploadRate, long directDownloadRate,
                            long proxyUploadRate, long proxyDownloadRate) {
            this.uploadRate = uploadRate;
            this.downloadRate = downloadRate;
            this.directUploadRate = directUploadRate;
            this.directDownloadRate = directDownloadRate;
            this.proxyUploadRate = proxyUploadRate;
            this.proxyDownloadRate = proxyDownloadRate;
        }
    }

    private static long nonNegativeLong(JSONObject object, String key) {
        double value = object.optDouble(key, 0);
        if (Double.isNaN(value) || Double.isInfinite(value) || value <= 0) return 0;
        return Math.min((long) value, Long.MAX_VALUE);
    }

    private static boolean isDirectConnection(JSONArray chains) {
        if (chains == null) return false;
        for (int i = 0; i < chains.length(); i++) {
            String chain = chains.optString(i, "");
            if ("DIRECT".equalsIgnoreCase(chain)
                    || "PASS".equalsIgnoreCase(chain)
                    || "COMPATIBLE".equalsIgnoreCase(chain)) return true;
        }
        return false;
    }

    private static String notificationConnectionKey(JSONObject connection, JSONObject metadata, JSONArray chains) {
        String id = connection.optString("id", "");
        if (!id.isEmpty()) return id;
        return (metadata == null ? "" : metadata.optString("source", "")) + "|"
                + (metadata == null ? "" : metadata.optString("destination", "")) + "|"
                + (chains == null ? "" : chains.toString());
    }

    public NotificationTraffic notificationTraffic() {
        synchronized (notificationTrafficLock) {
            if (!(running && ready) || controllerPort <= 0) {
                notificationConnectionCounters.clear();
                notificationTrafficSampleAt = 0;
                notificationTrafficPort = -1;
                return null;
            }
            try {
                if (notificationTrafficPort != controllerPort) {
                    notificationConnectionCounters.clear();
                    notificationTrafficSampleAt = 0;
                    notificationTrafficPort = controllerPort;
                }
                Object payload = MihomoApi.request(controllerPort, secret(), "GET", "/connections", null, 1200);
                if (!(payload instanceof JSONObject)) return null;
                JSONObject object = (JSONObject) payload;
                JSONArray connections = object.optJSONArray("connections");
                if (connections == null) connections = new JSONArray();
                long now = System.currentTimeMillis();
                long elapsed = notificationTrafficSampleAt > 0 ? now - notificationTrafficSampleAt : 0;
                Map<String, long[]> current = new LinkedHashMap<>();
                long uploadDelta = 0;
                long downloadDelta = 0;
                long directUploadDelta = 0;
                long directDownloadDelta = 0;
                long proxyUploadDelta = 0;
                long proxyDownloadDelta = 0;
                for (int i = 0; i < connections.length(); i++) {
                    JSONObject connection = connections.optJSONObject(i);
                    if (connection == null) continue;
                    JSONObject metadata = connection.optJSONObject("metadata");
                    JSONArray chains = connection.optJSONArray("chains");
                    String key = notificationConnectionKey(connection, metadata, chains);
                    long upload = nonNegativeLong(connection, "upload");
                    long download = nonNegativeLong(connection, "download");
                    long[] previous = notificationConnectionCounters.get(key);
                    long uploadStep = previous == null || upload < previous[0] ? upload : upload - previous[0];
                    long downloadStep = previous == null || download < previous[1] ? download : download - previous[1];
                    current.put(key, new long[]{upload, download});
                    boolean direct = isDirectConnection(chains);
                    uploadDelta += uploadStep;
                    downloadDelta += downloadStep;
                    if (direct) {
                        directUploadDelta += uploadStep;
                        directDownloadDelta += downloadStep;
                    } else {
                        proxyUploadDelta += uploadStep;
                        proxyDownloadDelta += downloadStep;
                    }
                }
                notificationConnectionCounters.clear();
                notificationConnectionCounters.putAll(current);
                notificationTrafficSampleAt = now;
                if (elapsed <= 0) return new NotificationTraffic(0, 0, 0, 0, 0, 0);
                long scale = Math.max(1, elapsed);
                return new NotificationTraffic(
                        uploadDelta * 1000 / scale,
                        downloadDelta * 1000 / scale,
                        directUploadDelta * 1000 / scale,
                        directDownloadDelta * 1000 / scale,
                        proxyUploadDelta * 1000 / scale,
                        proxyDownloadDelta * 1000 / scale);
            } catch (Throwable error) {
                return null;
            }
        }
    }

    public JSONObject snapshot() throws Exception {
        JSONObject proxies = proxies();
        JSONObject traffic = traffic();
        JSONObject result = new JSONObject();
        result.put("generatedAt", nowIso());
        result.put("status", status());
        JSONObject profilesView = new JSONObject();
        Object activeId = state.opt("activeProfileId");
        profilesView.put("activeId", activeId != null ? activeId : JSONObject.NULL);
        JSONArray list = new JSONArray();
        List<String> notices = stringList(proxies.optJSONArray("notices"));
        for (int i = 0; i < profiles().length(); i++) {
            JSONObject profile = profiles().optJSONObject(i);
            if (profile == null) continue;
            list.put(publicProfile(profile, activeId instanceof String && activeId.equals(profile.optString("id")) ? notices : null));
        }
        profilesView.put("profiles", list);
        result.put("profiles", profilesView);
        result.put("proxies", proxies);
        result.put("traffic", traffic != null ? traffic : JSONObject.NULL);
        JSONObject routes = new JSONObject();
        routes.put("providers", new JSONArray());
        routes.put("routes", new JSONObject());
        result.put("providerRoutes", routes);
        return result;
    }

    // ── 配置档案 ────────────────────────────────────────────────────────────
    private static String cleanName(String value) {
        if (value == null) return "";
        String cleaned = value.replaceAll("[\\u0000-\\u001f]", "").trim();
        return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
    }

    private JSONObject profileDetails(YamlConfig.Analyzed parsed) throws Exception {
        Set<String> names = new LinkedHashSet<>();
        List<Object> proxies = YamlConfig.asList(parsed.data.get("proxies"));
        if (proxies != null) for (Object raw : proxies) {
            Map<String, Object> proxy = YamlConfig.asMap(raw);
            if (proxy != null && proxy.get("name") instanceof String) names.add((String) proxy.get("name"));
        }
        JSONArray notices = new JSONArray();
        int noticeCount = 0;
        for (String name : names) if (MihomoApi.isNotice(name)) {
            notices.put(name);
            noticeCount++;
        }
        JSONObject details = new JSONObject();
        details.put("notices", notices);
        details.put("proxyCount", Math.max(0, names.size() - noticeCount));
        details.put("groupCount", parsed.groupCount);
        return details;
    }

    private void applyDetails(JSONObject profile, JSONObject details) throws Exception {
        for (Iterator<String> it = details.keys(); it.hasNext(); ) {
            String key = it.next();
            profile.put(key, details.opt(key));
        }
    }

    private File profileFile(String id) {
        if (id == null || !id.matches("^[\\w-]{1,128}$")) throw new NovaError("配置编号无效");
        return new File(profilesDir, id + ".yaml");
    }

    private String readProfileText(JSONObject profile) {
        try {
            return readFile(profileFile(profile.optString("id")));
        } catch (NovaError error) {
            throw error;
        } catch (Exception error) {
            throw new NovaError("读取订阅文件失败");
        }
    }

    private JSONObject addProfile(JSONObject input) throws Exception {
        String url = input.opt("url") instanceof String ? input.optString("url").trim() : "";
        String content = input.opt("content") instanceof String ? input.optString("content").trim() : "";
        if (url.isEmpty() && content.isEmpty()) throw new NovaError("请填写订阅链接或粘贴 YAML 配置");
        String text = content, type = "file", sourceUrl = null;
        JSONObject userInfo = null;
        if (!url.isEmpty()) {
            final JSONObject[] info = {null};
            text = Subscription.fetchSubscription(url, trustedOrigins, value -> info[0] = value);
            type = "url";
            sourceUrl = url;
            userInfo = info[0];
        }
        YamlConfig.Analyzed parsed = YamlConfig.analyzeProfile(text);
        YamlConfig.validateResources(parsed.data, trustedOrigins);
        String name = cleanName(input.optString("name", ""));
        if (name.isEmpty()) name = sourceUrl != null ? Subscription.hostOf(sourceUrl) : "配置 " + (profiles().length() + 1);
        long now = System.currentTimeMillis();
        JSONObject profile = new JSONObject();
        String id = UUID.randomUUID().toString();
        profile.put("id", id);
        profile.put("name", name);
        profile.put("type", type);
        profile.put("url", sourceUrl != null ? sourceUrl : JSONObject.NULL);
        profile.put("userInfo", userInfo != null ? userInfo : JSONObject.NULL);
        profile.put("createdAt", now);
        profile.put("updatedAt", now);
        applyDetails(profile, profileDetails(parsed));
        writePrivate(profileFile(id), text);
        profiles().put(profile);
        state.put("activeProfileId", id);
        save();
        log("添加配置：" + name);
        if (running || starting) reloadQuietly();
        else autoStartQuietly();
        JSONObject result = new JSONObject();
        result.put("profile", publicProfile(profile, null));
        result.put("activeId", id);
        return result;
    }

    private JSONObject profileUpdateDetails(JSONObject profile, Map<String, Object> data) {
        JSONArray custom = profile.optJSONArray("customGroups");
        if (custom == null || custom.length() == 0) return null;
        Map<String, Object> base = baseConfig(data);
        String target;
        try {
            target = MihomoApi.defaultPolicy(Groups.withGroups(base, custom, delayTestUrl()));
        } catch (NovaError error) {
            throw new NovaError("更新前请先修改冲突的自建策略组。" + error.getMessage());
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < custom.length(); i++) names.add(custom.optJSONObject(i).optString("name"));
        JSONObject selection = profile.optJSONObject("selection");
        if (selection == null) return null;
        String chosenKey = null, chosenValue = null;
        for (Iterator<String> it = selection.keys(); it.hasNext(); ) {
            String key = it.next();
            Object value = selection.opt(key);
            if (!"GLOBAL".equals(key) && value instanceof String && names.contains(value)) {
                chosenKey = key;
                chosenValue = (String) value;
                break;
            }
        }
        if (chosenKey == null || target == null || target.equals(chosenKey)) return null;
        try {
            JSONObject next = new JSONObject();
            for (Iterator<String> it = selection.keys(); it.hasNext(); ) {
                String key = it.next();
                next.put(key, selection.opt(key));
            }
            next.put(target, chosenValue);
            next.remove(chosenKey);
            JSONObject extra = new JSONObject();
            extra.put("selection", next);
            return extra;
        } catch (Exception error) {
            return null;
        }
    }

    private JSONObject updateProfile(JSONObject input) throws Exception {
        JSONObject profile = findProfile(input.optString("id", ""));
        if (profile == null) throw new NovaError("配置不存在");
        String text;
        JSONObject userInfo = null;
        String content = input.opt("content") instanceof String ? input.optString("content").trim() : "";
        if (!content.isEmpty()) {
            text = content;
        } else if ("url".equals(profile.optString("type")) && profile.opt("url") instanceof String) {
            final JSONObject[] info = {null};
            text = Subscription.fetchSubscription(profile.optString("url"), trustedOrigins, value -> info[0] = value);
            userInfo = info[0];
        } else {
            throw new NovaError("没有可更新的内容");
        }
        YamlConfig.Analyzed parsed = YamlConfig.analyzeProfile(text);
        YamlConfig.validateResources(parsed.data, trustedOrigins);
        JSONObject extra = profileUpdateDetails(profile, parsed.data);
        String previous = null;
        try {
            previous = readProfileText(profile);
        } catch (Throwable ignored) {
        }
        boolean changed = !text.equals(previous);
        if (changed) writePrivate(profileFile(profile.optString("id")), text);
        profile.put("userInfo", userInfo != null ? userInfo : JSONObject.NULL);
        profile.put("updatedAt", System.currentTimeMillis());
        applyDetails(profile, profileDetails(parsed));
        if (extra != null) applyDetails(profile, extra);
        String newName = cleanName(input.optString("name", ""));
        if (!newName.isEmpty()) profile.put("name", newName);
        save();
        Object active = state.opt("activeProfileId");
        if (changed && active instanceof String && active.equals(profile.optString("id")) && (running || starting)) reloadQuietly();
        JSONObject result = new JSONObject();
        result.put("profile", publicProfile(profile, null));
        return result;
    }

    private JSONObject updateQuota(JSONObject input) throws Exception {
        JSONObject profile = findProfile(input.optString("id", ""));
        if (profile == null) throw new NovaError("配置不存在");
        Double totalGB = null;
        if (input.opt("totalGB") instanceof Number) totalGB = ((Number) input.opt("totalGB")).doubleValue();
        Quota.setTotal(profile, totalGB);
        save();
        return Quota.quotaSummary(profile, null);
    }

    private JSONObject deleteProfile(JSONObject input) throws Exception {
        String id = input.optString("id", "");
        int index = -1;
        for (int i = 0; i < profiles().length(); i++) if (id.equals(profiles().optJSONObject(i).optString("id"))) index = i;
        if (index < 0) throw new NovaError("配置不存在");
        JSONObject profile = profiles().getJSONObject(index);
        Object active = state.opt("activeProfileId");
        if (active instanceof String && active.equals(id)) {
            stopCoreInternal(false);
            state.put("activeProfileId", JSONObject.NULL);
        }
        File file = profileFile(id);
        if (file.exists()) file.delete();
        JSONArray next = new JSONArray();
        for (int i = 0; i < profiles().length(); i++) if (i != index) next.put(profiles().get(i));
        state.put("profiles", next);
        save();
        JSONObject result = new JSONObject();
        result.put("activeId", state.opt("activeProfileId"));
        return result;
    }

    private JSONObject activateProfile(JSONObject input) throws Exception {
        JSONObject profile = findProfile(input.optString("id", ""));
        if (profile == null) throw new NovaError("配置不存在");
        state.put("activeProfileId", profile.optString("id"));
        save();
        if (running || starting) reloadQuietly();
        else autoStartQuietly();
        JSONObject result = new JSONObject();
        result.put("activeId", state.opt("activeProfileId"));
        return result;
    }

    private JSONObject readProfile(JSONObject input) throws Exception {
        JSONObject profile = findProfile(input.optString("id", ""));
        if (profile == null) throw new NovaError("配置不存在");
        JSONObject result = new JSONObject();
        result.put("profile", publicProfile(profile, null));
        result.put("content", readProfileText(profile));
        return result;
    }

    // ── 代理选择与测速 ──────────────────────────────────────────────────────
    private JSONObject selectNode(JSONObject input) throws Exception {
        if (!(running && ready)) throw new NovaError("核心正在启动，请稍候");
        String group = input.optString("group", ""), name = input.optString("name", "");
        if (group.isEmpty() || name.isEmpty()) throw new NovaError("缺少分组或节点");
        JSONObject body = new JSONObject();
        body.put("name", name);
        MihomoApi.request(controllerPort, secret(), "PUT", "/proxies/" + MihomoApi.segment(group), body, 5000);
        JSONObject profile = activeProfile();
        if (profile != null) {
            JSONObject previous = profile.optJSONObject("selection");
            JSONObject selection = new JSONObject();
            if (previous != null) for (Iterator<String> it = previous.keys(); it.hasNext(); ) {
                String key = it.next();
                selection.put(key, previous.opt(key));
            }
            selection.put(group, name);
            profile.put("selection", selection);
            save();
        }
        JSONObject result = proxies();
        JSONObject selected = new JSONObject();
        selected.put("group", group);
        selected.put("name", name);
        result.put("selected", selected);
        return result;
    }

    private JSONObject testNode(String name, int timeout) throws Exception {
        if (!(running && ready)) throw new NovaError("核心正在启动，请稍候");
        if (name == null || name.isEmpty() || name.length() > 1024) throw new NovaError("无效节点名");
        int duration = Math.max(500, Math.min(15000, timeout > 0 ? timeout : 5000));
        String path = "/proxies/" + MihomoApi.segment(name) + "/delay?timeout=" + duration + "&url=" + MihomoApi.segment(delayTestUrl());
        Object response = MihomoApi.request(controllerPort, secret(), "GET", path, null, duration + 2500);
        Long delay = null;
        if (response instanceof JSONObject) {
            Object value = ((JSONObject) response).opt("delay");
            if (value instanceof Number) {
                double d = ((Number) value).doubleValue();
                if (!Double.isNaN(d) && !Double.isInfinite(d)) delay = Math.round(d);
            }
        }
        JSONObject result = new JSONObject();
        result.put("name", name);
        result.put("delay", delay == null ? JSONObject.NULL : delay);
        return result;
    }

    private JSONObject testAllNodes() throws Exception {
        if (!(running && ready)) throw new NovaError("核心正在启动，请稍候");
        synchronized (testAllLock) {
            if (testingAllNodes) throw new NovaError("全部测速正在进行，请稍候");
            testingAllNodes = true;
        }
        try {
            JSONObject snapshotProxies = proxies();
            List<String> allNames = new ArrayList<>(MihomoApi.testableNodes(snapshotProxies.optJSONArray("groups")));
            boolean truncated = allNames.size() > MAX_BATCH_TEST_NODES;
            final List<String> names = truncated
                    ? new ArrayList<>(allNames.subList(0, MAX_BATCH_TEST_NODES)) : allNames;
            final JSONObject results = new JSONObject();
            if (!names.isEmpty()) {
                int workers = Math.min(4, names.size());
                ExecutorService pool = Executors.newFixedThreadPool(workers);
                List<Future<?>> futures = new ArrayList<>();
                try {
                    for (final String name : names) {
                        futures.add(pool.submit(() -> {
                            Long delay = null;
                            try {
                                JSONObject result = testNode(name, 4000);
                                delay = result.isNull("delay") ? null : result.optLong("delay");
                            } catch (Throwable ignored) {
                            }
                            synchronized (results) {
                                try {
                                    results.put(name, delay == null ? JSONObject.NULL : delay);
                                } catch (Exception ignored) {
                                }
                            }
                        }));
                    }
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                    for (Future<?> future : futures) {
                        long remaining = deadline - System.nanoTime();
                        if (remaining <= 0) break;
                        try {
                            future.get(remaining, TimeUnit.NANOSECONDS);
                        } catch (Throwable ignored) {
                        }
                    }
                } finally {
                    pool.shutdownNow();
                }
            }
            JSONObject result = proxies();
            result.put("results", results);
            result.put("truncated", truncated);
            return result;
        } finally {
            synchronized (testAllLock) {
                testingAllNodes = false;
            }
        }
    }

    // ── 设置 / 外观 ─────────────────────────────────────────────────────────
    private JSONObject updateSettings(JSONObject input) throws Exception {
        for (Iterator<String> it = input.keys(); it.hasNext(); ) {
            String key = it.next();
            Object value = input.opt(key);
            boolean valid = key.equals("mode") ? (value instanceof String && Arrays.asList("rule", "global", "direct").contains(value))
                    : key.equals("autoStart") && value instanceof Boolean;
            if (!valid) throw new NovaError("不允许从页面修改此设置");
        }
        JSONObject previous = settings();
        String previousMode = previous.optString("mode", "rule");
        boolean previousAuto = previous.optBoolean("autoStart", true);
        JSONObject next = new JSONObject();
        for (Iterator<String> it = previous.keys(); it.hasNext(); ) {
            String key = it.next();
            next.put(key, previous.opt(key));
        }
        for (Iterator<String> it = input.keys(); it.hasNext(); ) {
            String key = it.next();
            next.put(key, input.opt(key));
        }
        state.put("settings", next);
        save();
        if (running && ready) {
            if (!mode().equals(previousMode)) {
                try {
                    JSONObject body = new JSONObject();
                    body.put("mode", mode());
                    MihomoApi.request(controllerPort, secret(), "PATCH", "/configs", body, 5000);
                } catch (Throwable error) {
                    lastError = message(error);
                }
            }
        } else if (next.optBoolean("autoStart", true) && !previousAuto && activeProfile() != null && !starting) {
            autoStartQuietly();
        }
        return status();
    }

    private JSONObject updateAppearance(JSONObject input) throws Exception {
        JSONObject appearance = appearance(input.optString("theme"), input.optString("accent"));
        if (!appearance.optString("theme").equals(input.optString("theme")) || !appearance.optString("accent").equals(input.optString("accent"))) {
            throw new NovaError("无效的外观设置");
        }
        state.put("appearance", appearance);
        save();
        return appearance;
    }

    // ── 自建策略组 ──────────────────────────────────────────────────────────
    private JSONObject manageGroups(String action, JSONObject args) throws Exception {
        JSONObject profile = activeProfile();
        if (profile == null || !args.optString("profileId").equals(profile.optString("id"))) throw new NovaError("当前配置已变化，请重新打开策略组");
        if (starting) throw new NovaError("核心正在切换，请稍后再试");
        YamlConfig.Analyzed analyzed = YamlConfig.analyzeProfile(readProfileText(profile));
        Map<String, Object> config = baseConfig(analyzed.data);
        JSONArray saved = profile.optJSONArray("customGroups");
        if (saved == null) saved = new JSONArray();
        JSONObject previous = null;
        String id = args.optString("id", "");
        for (int i = 0; i < saved.length(); i++) {
            JSONObject item = saved.optJSONObject(i);
            if (item != null && !id.isEmpty() && id.equals(item.optString("id"))) previous = item;
        }
        JSONObject group = null;
        if (!action.equals("groups.delete")) {
            JSONObject providers = new JSONObject();
            if (running && ready) {
                try {
                    Object live = MihomoApi.request(controllerPort, secret(), "GET", "/providers/proxies", null, 5000);
                    if (live instanceof JSONObject) providers = (JSONObject) live;
                } catch (Throwable ignored) {
                }
            }
            JSONArray nodes = Groups.groupCatalog(config, providers);
            if (action.equals("groups.catalog")) {
                JSONObject result = new JSONObject();
                result.put("nodes", nodes);
                result.put("groups", saved);
                return result;
            }
            group = Groups.makeGroup(args, saved, nodes, config);
        } else if (previous == null) {
            throw new NovaError("要删除的策略组不存在");
        }
        JSONArray customGroups = new JSONArray();
        boolean replaced = false;
        for (int i = 0; i < saved.length(); i++) {
            JSONObject item = saved.optJSONObject(i);
            if (item == null) continue;
            if (previous != null && previous.optString("id").equals(item.optString("id"))) {
                replaced = true;
                if (group != null) customGroups.put(group);
            } else customGroups.put(item);
        }
        if (group != null && !replaced) customGroups.put(group);

        JSONObject previousSelection = profile.optJSONObject("selection");
        JSONObject selection = Groups.updateSelection(previousSelection, previous, group);
        int fd = NovaService.instance != null ? NovaService.instance.getTunFd() : -1;
        JSONObject runtime = prepareRuntime(config, profile, customGroups, fd);
        String required = null;
        if (args.optBoolean("use", false) && group != null) {
            if (!ready || mode().equals("direct")) throw new NovaError("请先启动核心，并切换至规则或全局模式");
            required = mode().equals("global") ? "GLOBAL" : ruleTargetOf(runtime);
            if (required == null) required = "GLOBAL";
            selection.put(required, group.optString("name"));
        }
        JSONArray oldGroups = profile.optJSONArray("customGroups");
        JSONObject oldSelection = profile.optJSONObject("selection");
        boolean runningHere = ready;
        try {
            if (runningHere) installGroups(runtime, selection, required);
            profile.put("customGroups", customGroups);
            profile.put("selection", selection);
            save();
        } catch (Throwable error) {
            if (oldGroups != null) profile.put("customGroups", oldGroups);
            else profile.remove("customGroups");
            if (oldSelection != null) profile.put("selection", oldSelection);
            else profile.remove("selection");
            if (runningHere && ready) {
                try {
                    Map<String, Object> restoreBase = baseConfig(YamlConfig.analyzeProfile(readProfileText(profile)).data);
                    JSONObject restoreRuntime = prepareRuntime(restoreBase, profile, oldGroups, fd);
                    installGroups(restoreRuntime, oldSelection != null ? oldSelection : new JSONObject(), null);
                } catch (Throwable restoreError) {
                    stopCoreInternal(false);
                    throw new NovaError("策略组未能生效，已还原原配置并停止核心，请重新启动");
                }
            }
            throw new NovaError("策略组未保存。" + message(error));
        }
        JSONObject result = new JSONObject();
        result.put("group", group != null ? group : JSONObject.NULL);
        result.put("using", required != null ? required : JSONObject.NULL);
        return result;
    }

    private String ruleTargetOf(JSONObject runtime) {
        JSONArray rules = runtime.optJSONArray("rules");
        if (rules == null) return null;
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("^\\s*(?:MATCH|FINAL)\\s*,\\s*([^,]+)", java.util.regex.Pattern.CASE_INSENSITIVE);
        for (int i = 0; i < rules.length(); i++) {
            java.util.regex.Matcher matcher = pattern.matcher(rules.optString(i, ""));
            if (matcher.find()) return matcher.group(1).trim();
        }
        return null;
    }

    private void installGroups(JSONObject runtime, JSONObject selection, String required) throws Exception {
        JSONObject body = new JSONObject();
        body.put("payload", Json.stringify(runtime));
        MihomoApi.request(controllerPort, secret(), "PUT", "/configs", body, 20000);
        if (!ready) throw new NovaError("核心已停止");
        String target = ruleTargetOf(runtime);
        ruleTarget = target;
        for (Iterator<String> it = selection.keys(); it.hasNext(); ) {
            String group = it.next();
            Object value = selection.opt(group);
            if (!(value instanceof String) || ((String) value).isEmpty()) continue;
            try {
                JSONObject selectionBody = new JSONObject();
                selectionBody.put("name", value);
                MihomoApi.request(controllerPort, secret(), "PUT", "/proxies/" + MihomoApi.segment(group), selectionBody, 5000);
            } catch (MihomoApi.ApiError error) {
                if (group.equals(required) || (error.status != 400 && error.status != 404)) throw error;
            }
        }
        writePrivate(configFile, Json.stringify(runtime));
    }

    // ── 网络开关（Android 版只有 VPN） ──────────────────────────────────────
    private JSONObject changeNetwork(String kind, JSONObject args) throws Exception {
        if (kind.equals("proxy")) throw new NovaError("Android 版通过 VPN 接管网络，无需开启系统代理");
        if (kind.equals("share")) throw new NovaError("Android 版暂不支持局域网共享");
        if (!kind.equals("tun")) throw new NovaError("不支持此操作");
        Object enabledValue = args.opt("enabled");
        if (!(enabledValue instanceof Boolean)) throw new NovaError("开关状态无效");
        boolean enabled = (Boolean) enabledValue;
        if (enabled) {
            if (!(running && ready)) ensureRunning();
        } else {
            stopCoreInternal(false);
        }
        return networkSnapshot();
    }

    private JSONObject changePort(JSONObject args) throws Exception {
        if (running || starting) throw new NovaError("请先停止核心再修改端口");
        int port = args.optInt("port", -1);
        if (port < 1024 || port > 65535 || port == DEFAULT_LAN || port == DEFAULT_CONTROL) throw new NovaError("端口无效或已保留");
        if (!portAvailable(port)) throw new NovaError("端口 " + port + " 当前不可用，请更换端口或关闭占用程序");
        settings().put("mixedPort", port);
        save();
        JSONObject result = new JSONObject();
        result.put("port", port);
        return result;
    }

    // ── RPC 分发 ────────────────────────────────────────────────────────────
    private Object dispatch(String action, JSONObject args) throws Exception {
        switch (action) {
            case "state": return snapshot();
            case "status": return status();
            case "profiles.list": {
                JSONObject result = new JSONObject();
                result.put("activeId", state.opt("activeProfileId"));
                JSONArray list = new JSONArray();
                for (int i = 0; i < profiles().length(); i++) list.put(publicProfile(profiles().optJSONObject(i), null));
                result.put("profiles", list);
                return result;
            }
            case "profiles.read": return readProfile(args);
            case "profiles.add": return addProfile(args);
            case "profiles.update": return updateProfile(args);
            case "profiles.quota": return updateQuota(args);
            case "profiles.delete": return deleteProfile(args);
            case "profiles.activate": return activateProfile(args);
            case "core.start": return ensureRunning();
            case "core.stop": stopCoreInternal(false); return status();
            case "core.restart": stopCoreInternal(true); return ensureRunning();
            case "settings.update": return updateSettings(args);
            case "appearance.update": return updateAppearance(args);
            case "proxies.list": return proxies();
            case "proxies.select": return selectNode(args);
            case "proxies.test": {
                String profileId = args.optString("profileId", "");
                Object active = state.opt("activeProfileId");
                if (!profileId.isEmpty() && !profileId.equals(active)) throw new NovaError("当前配置已更换");
                return testNode(args.optString("name", ""), args.optInt("timeout", 5000));
            }
            case "proxies.testAll": return testAllNodes();
            case "logs": {
                JSONObject result = new JSONObject();
                result.put("logs", tailLogs(args.optInt("count", 120)));
                return result;
            }
            case "desktop.proxy": return changeNetwork("proxy", args);
            case "desktop.tun": return changeNetwork("tun", args);
            case "desktop.share": return changeNetwork("share", args);
            case "desktop.port": return changePort(args);
            case "desktop.copy": throw new NovaError("Android 版暂不支持局域网共享");
            case "groups.catalog":
            case "groups.save":
            case "groups.delete": return manageGroups(action, args);
            case "providerRoutes.list": {
                JSONObject result = new JSONObject();
                result.put("providers", new JSONArray());
                result.put("routes", new JSONObject());
                return result;
            }
            case "updates.status":
            case "updates.reveal": return updateManager.status();
            case "updates.check": return updateManager.check();
            case "updates.download": return updateManager.download();
            case "updates.cancel": return updateManager.cancel();
            case "updates.install": return updateManager.install();
            default:
                throw new NovaError("未知操作：" + action);
        }
    }

    public JSONObject handleRpc(JSONObject payload) {
        JSONObject response = new JSONObject();
        try {
            if (payload == null || !(payload.opt("action") instanceof String)) throw new NovaError("缺少 action");
            JSONObject args = payload.optJSONObject("args");
            Object value = dispatch(payload.optString("action"), args != null ? args : new JSONObject());
            response.put("ok", true);
            response.put("value", value != null ? value : JSONObject.NULL);
        } catch (Throwable error) {
            try {
                response.put("ok", false);
                JSONObject detail = new JSONObject();
                detail.put("code", "magpie-proxy-center/error");
                detail.put("message", scrub(message(error)));
                response.put("error", detail);
            } catch (Exception ignored) {
            }
        }
        return response;
    }
}
