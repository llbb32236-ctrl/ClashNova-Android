package io.github.llbb32236ctrl.clashnova;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android 端应用内更新：读取 GitHub Releases、比较版本、下载 APK、校验 SHA-256 与包信息，
 * 并通过系统安装器安装更新。与桌版不同，Android 直接安装 APK，不依赖发布者签名清单。
 */
public final class UpdateManager {
    private static final String TAG = "NovaUpdate";
    public static final String REPOSITORY = "llbb32236-ctrl/ClashNova-Android";
    private static final String RELEASES_API = "https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=30";
    private static final int MAX_API_BYTES = 4 * 1024 * 1024;
    private static final long MAX_APK_BYTES = 200L * 1024 * 1024;
    private static final int API_CONNECT_TIMEOUT = 15_000;
    private static final int API_READ_TIMEOUT = 20_000;
    private static final int FILE_CONNECT_TIMEOUT = 20_000;
    private static final int FILE_READ_TIMEOUT = 30_000;
    private static final Pattern SAFE_APK_NAME = Pattern.compile("^[A-Za-z0-9._-]+\\.apk$");
    private static final Pattern BODY_SHA256 = Pattern.compile("(?i)sha-?256[^0-9a-f]{0,16}([0-9a-f]{64})");

    private static final class CancelledException extends IOException {}

    private static final class Candidate {
        String version;
        String tag;
        String assetName;
        String assetUrl;
        String sha256;
        String body;
        long size;
    }

    private static final class StreamResult {
        final long length;
        final String sha256;

        StreamResult(long length, String sha256) {
            this.length = length;
            this.sha256 = sha256;
        }
    }

    private final Context context;
    private final NovaController controller;
    private final String currentVersion;
    private final long currentVersionCode;
    private final File updatesDir;

    private String phase = "idle";
    private String latestVersion = null;
    private JSONArray notes = new JSONArray();
    private long total = 0;
    private long received = 0;
    private String error = "";
    private Candidate pending = null;
    private File apkFile = null;
    private Thread worker = null;
    private HttpURLConnection activeConnection = null;
    private volatile boolean cancelled = false;
    private boolean pendingPermissionInstall = false;
    private boolean installRunning = false;

    public UpdateManager(Context context, NovaController controller, String currentVersion) {
        this.context = context.getApplicationContext();
        this.controller = controller;
        this.currentVersion = currentVersion;
        long versionCode = 0;
        try {
            PackageInfo info = this.context.getPackageManager().getPackageInfo(this.context.getPackageName(), 0);
            versionCode = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (Throwable ignored) {
        }
        this.currentVersionCode = versionCode;
        this.updatesDir = new File(this.context.getFilesDir(), "updates");
    }

    // ── 状态 ─────────────────────────────────────────────────────────────────
    public synchronized JSONObject status() {
        return statusLocked();
    }

    private JSONObject statusLocked() {
        JSONObject out = new JSONObject();
        try {
            out.put("phase", phase);
            out.put("current", currentVersion);
            out.put("latest", latestVersion != null ? latestVersion : JSONObject.NULL);
            out.put("portable", false);
            out.put("android", true);
            out.put("notes", notes != null ? notes : new JSONArray());
            out.put("received", received);
            out.put("total", total);
            out.put("error", error != null ? error : "");
        } catch (Exception ignored) {
        }
        return out;
    }

    private void finishWorker(String ignored) {
        synchronized (this) {
            if (worker == Thread.currentThread()) worker = null;
            activeConnection = null;
            cancelled = false;
        }
    }

    private void finishCancelledLocked(String from) {
        if ("checking".equals(from)) {
            phase = "idle";
            latestVersion = null;
            notes = new JSONArray();
            pending = null;
            total = 0;
            received = 0;
            error = "";
        } else if ("downloading".equals(from)) {
            phase = "available";
            received = 0;
            error = "";
        }
    }

    // ── 检查更新 ─────────────────────────────────────────────────────────────
    public JSONObject check() {
        synchronized (this) {
            if (worker != null && worker.isAlive()) return statusLocked();
            cancelled = false;
            phase = "checking";
            error = "";
            received = 0;
            total = 0;
            latestVersion = null;
            notes = new JSONArray();
            pending = null;
            apkFile = null;
            Thread thread = new Thread(this::runCheck, "nova-update-check");
            worker = thread;
            thread.setDaemon(true);
            thread.start();
            return statusLocked();
        }
    }

    private void runCheck() {
        try {
            String json = fetchText(RELEASES_API, MAX_API_BYTES);
            Candidate candidate = selectRelease(json);
            if (candidate == null) throw new NovaError("GitHub 发布页暂未找到可用的 APK 版本");
            boolean newer = compareVersions(candidate.version, currentVersion) > 0;
            synchronized (this) {
                if (cancelled) {
                    finishCancelledLocked("checking");
                    return;
                }
                latestVersion = candidate.version;
                notes = newer ? parseNotes(candidate.body) : new JSONArray();
                if (newer) {
                    pending = candidate;
                    total = candidate.size;
                    received = 0;
                    phase = "available";
                } else {
                    pending = null;
                    total = 0;
                    received = 0;
                    phase = "current";
                }
                error = "";
            }
        } catch (Throwable failure) {
            synchronized (this) {
                if (cancelled) {
                    finishCancelledLocked("checking");
                    return;
                }
                phase = "error";
                error = friendlyError(failure);
                latestVersion = null;
                notes = new JSONArray();
                pending = null;
                total = 0;
                received = 0;
            }
        } finally {
            finishWorker("check");
        }
    }

    static Candidate selectRelease(String json) {
        Object parsed = Json.parse(json);
        if (!(parsed instanceof JSONArray)) throw new NovaError("GitHub 发布信息格式异常，请稍后重试");
        JSONArray releases = (JSONArray) parsed;
        Candidate best = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.optJSONObject(i);
            if (release == null || release.optBoolean("draft", false)) continue;
            String tag = release.optString("tag_name", "");
            String version = parseVersion(tag);
            if (version == null) continue;
            JSONObject asset = pickApkAsset(release.optJSONArray("assets"));
            if (asset == null) continue;
            Candidate candidate = new Candidate();
            candidate.version = version;
            candidate.tag = tag;
            candidate.assetName = asset.optString("name", "");
            candidate.assetUrl = asset.optString("browser_download_url", "");
            candidate.size = asset.optLong("size", -1);
            candidate.sha256 = normalizeDigest(asset.optString("digest", ""));
            candidate.body = release.optString("body", "");
            if (best == null || compareVersions(candidate.version, best.version) > 0) best = candidate;
        }
        if (best == null) return null;
        if (!SAFE_APK_NAME.matcher(best.assetName).matches()) throw new NovaError("发布页的 APK 文件名异常，已停止更新");
        if (best.size <= 0 || best.size > MAX_APK_BYTES) throw new NovaError("发布页的 APK 大小异常，已停止更新");
        if (!validDownloadUrl(best.assetUrl)) throw new NovaError("更新下载地址不在官方仓库内，已停止更新");
        if (best.sha256 == null) best.sha256 = digestFromBody(best.body);
        if (best.sha256 == null) throw new NovaError("发布页缺少 SHA-256 校验信息，已停止更新");
        return best;
    }

    private static JSONObject pickApkAsset(JSONArray assets) {
        if (assets == null) return null;
        JSONObject fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
            if (name.startsWith("ClashNova-Android-")) return asset;
            if (fallback == null) fallback = asset;
        }
        return fallback;
    }

    private static String validDigest(String value) {
        if (value == null) return null;
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("sha256:")) text = text.substring(7).trim();
        return text.matches("^[0-9a-f]{64}$") ? text : null;
    }

    private static String normalizeDigest(String value) {
        return validDigest(value);
    }

    private static String digestFromBody(String body) {
        if (body == null) return null;
        Matcher matcher = BODY_SHA256.matcher(body);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
    }

    private static boolean validDownloadUrl(String value) {
        try {
            URL url = new URL(value);
            return "https".equalsIgnoreCase(url.getProtocol())
                    && "github.com".equalsIgnoreCase(url.getHost())
                    && url.getPort() == -1
                    && url.getUserInfo() == null
                    && url.getPath().startsWith("/" + REPOSITORY + "/releases/download/");
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String parseVersion(String tag) {
        if (tag == null) return null;
        String text = tag.trim();
        if (text.startsWith("v") || text.startsWith("V")) text = text.substring(1);
        int end = 0;
        while (end < text.length()) {
            char c = text.charAt(end);
            if ((c >= '0' && c <= '9') || c == '.') end++;
            else break;
        }
        String numeric = text.substring(0, end);
        if (numeric.isEmpty()) return null;
        String[] parts = numeric.split("\\.", -1);
        if (parts.length < 2 || parts.length > 4) return null;
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 5) return null;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') return null;
            }
            if (out.length() > 0) out.append('.');
            out.append(part);
        }
        return out.toString();
    }

    static int compareVersions(String left, String right) {
        String[] a = String.valueOf(left).split("\\.");
        String[] b = String.valueOf(right).split("\\.");
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            long x = i < a.length ? number(a[i]) : 0;
            long y = i < b.length ? number(b[i]) : 0;
            if (x != y) return Long.compare(x, y);
        }
        return 0;
    }

    private static long number(String value) {
        try {
            return Long.parseLong(value);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static JSONArray parseNotes(String body) {
        JSONArray out = new JSONArray();
        if (body == null) return out;
        for (String raw : body.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(">") || line.startsWith("```") || line.startsWith("|")) continue;
            if (line.matches("^[-=*]{3,}$")) continue;
            line = line.replaceFirst("^[-*+]\\s+", "").replaceFirst("^\\d+[.)]\\s+", "");
            line = line.replace("**", "").replace("`", "").trim();
            if (line.isEmpty()) continue;
            if (line.length() > 180) line = line.substring(0, 179) + "…";
            out.put(line);
            if (out.length() >= 8) break;
        }
        return out;
    }

    // ── 下载与校验 ───────────────────────────────────────────────────────────
    public JSONObject download() {
        synchronized (this) {
            if (worker != null && worker.isAlive()) return statusLocked();
            if (pending == null || !"available".equals(phase)) {
                if ("ready".equals(phase)) return statusLocked();
                throw new NovaError("请先检查更新");
            }
            cancelled = false;
            phase = "downloading";
            error = "";
            received = 0;
            total = pending.size;
            final Candidate candidate = pending;
            Thread thread = new Thread(() -> runDownload(candidate), "nova-update-download");
            worker = thread;
            thread.setDaemon(true);
            thread.start();
            return statusLocked();
        }
    }

    private File ensureUpdatesDir() throws IOException {
        if (!updatesDir.exists() && !updatesDir.mkdirs() && !updatesDir.isDirectory()) {
            throw new IOException("无法创建更新目录");
        }
        return updatesDir;
    }

    private void runDownload(Candidate candidate) {
        File part = null;
        try {
            File dir = ensureUpdatesDir();
            File target = new File(dir, candidate.assetName);
            part = new File(dir, candidate.assetName + ".part");
            File[] existing = dir.listFiles();
            if (existing != null) {
                for (File item : existing) {
                    if (!item.equals(target) && !item.equals(part) && item.isFile()) item.delete();
                }
            }
            if (target.isFile() && target.length() == candidate.size) {
                String existingProblem = verifyApk(target, candidate, true);
                if (existingProblem == null) {
                    synchronized (this) {
                        apkFile = target;
                        received = candidate.size;
                        total = candidate.size;
                        phase = "ready";
                        error = "";
                    }
                    return;
                }
                target.delete();
            }
            if (part.exists()) part.delete();

            int mixed = controller.activeMixedPort();
            StreamResult result = null;
            IOException proxyFailure = null;
            if (mixed > 0) {
                try {
                    result = downloadTo(candidate, part, mixed);
                } catch (NovaError failure) {
                    if (!isRetryableGitHubLimit(failure)) throw failure;
                    proxyFailure = new IOException(failure.getMessage());
                    part.delete();
                } catch (IOException failure) {
                    if (cancelled) throw new CancelledException();
                    proxyFailure = failure;
                    part.delete();
                }
            }
            if (result == null) {
                try {
                    result = downloadTo(candidate, part, 0);
                } catch (IOException failure) {
                    if (proxyFailure != null) failure.addSuppressed(proxyFailure);
                    throw failure;
                }
            }
            if (cancelled) throw new CancelledException();
            if (result.length != candidate.size) throw new NovaError("下载文件大小与发布信息不一致，已取消更新");
            if (!MessageDigest.isEqual(result.sha256.getBytes(StandardCharsets.US_ASCII), candidate.sha256.getBytes(StandardCharsets.US_ASCII))) {
                throw new NovaError("更新包校验失败（SHA-256 不匹配），已阻止安装");
            }
            String archiveProblem = inspectArchive(part, candidate);
            if (archiveProblem != null) throw new NovaError(archiveProblem);
            if (target.exists() && !target.delete()) throw new NovaError("无法替换旧的更新包，请检查存储空间");
            if (!part.renameTo(target)) throw new NovaError("无法保存更新包，请检查存储空间");
            synchronized (this) {
                if (cancelled) {
                    target.delete();
                    finishCancelledLocked("downloading");
                    return;
                }
                apkFile = target;
                received = candidate.size;
                total = candidate.size;
                phase = "ready";
                error = "";
            }
        } catch (Throwable failure) {
            if (part != null) part.delete();
            synchronized (this) {
                if (cancelled || failure instanceof CancelledException) {
                    finishCancelledLocked("downloading");
                    return;
                }
                phase = "error";
                error = friendlyError(failure);
                received = 0;
                total = candidate.size;
            }
        } finally {
            finishWorker("download");
        }
    }

    private StreamResult downloadTo(Candidate candidate, File part, int mixed) throws Exception {
        URL url = new URL(candidate.assetUrl);
        HttpURLConnection connection = openFollowing(url, mixed, "application/octet-stream", FILE_CONNECT_TIMEOUT, FILE_READ_TIMEOUT);
        synchronized (this) {
            received = 0;
            total = candidate.size;
        }
        long declared = connection.getContentLengthLong();
        if (declared > 0 && declared != candidate.size) {
            connection.disconnect();
            throw new NovaError("更新包大小与发布信息不一致，已停止下载");
        }
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (Exception failure) {
            connection.disconnect();
            throw new NovaError("设备不支持 SHA-256 校验，已停止更新");
        }
        long count = 0;
        byte[] buffer = new byte[65536];
        try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(part)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (cancelled) throw new CancelledException();
                if (count == 0 && (read < 2 || buffer[0] != 'P' || buffer[1] != 'K')) {
                    throw new NovaError("下载的文件不是有效 APK，已停止更新");
                }
                count += read;
                if (count > candidate.size) throw new NovaError("更新包大小超出预期，已停止下载");
                output.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                synchronized (this) {
                    received = count;
                    total = candidate.size;
                }
            }
            output.getFD().sync();
        } catch (IOException failure) {
            if (cancelled) throw new CancelledException();
            if (failure instanceof CancelledException) throw failure;
            throw failure;
        } finally {
            connection.disconnect();
            synchronized (this) {
                if (activeConnection == connection) activeConnection = null;
            }
        }
        if (cancelled) throw new CancelledException();
        return new StreamResult(count, hex(digest.digest()));
    }

    /** 修改时间无关的完整校验：文件大小、ZIP/APK 头、SHA-256，以及可解析时的包名与版本。 */
    private String verifyApk(File file, Candidate candidate, boolean fullHash) {
        if (file == null || !file.isFile()) return "更新包不存在，请重新下载";
        if (file.length() != candidate.size) return "更新包大小不一致，请重新下载";
        try (InputStream input = new FileInputStream(file)) {
            byte[] header = new byte[2];
            if (input.read(header) != 2 || header[0] != 'P' || header[1] != 'K') return "更新包不是有效 APK，已阻止安装";
        } catch (IOException failure) {
            return "无法读取更新包，请重新下载";
        }
        if (fullHash) {
            String hash = hashFile(file);
            if (hash == null) return "无法校验更新包，请重新下载";
            if (!MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII), candidate.sha256.getBytes(StandardCharsets.US_ASCII))) {
                return "更新包校验失败（SHA-256 不匹配），已阻止安装";
            }
        }
        return inspectArchive(file, candidate);
    }

    private String inspectArchive(File file, Candidate candidate) {
        try {
            PackageManager manager = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo archive = manager.getPackageArchiveInfo(file.getAbsolutePath(), flags);
            if (archive == null) return "无法解析更新包，已阻止安装";
            if (!context.getPackageName().equals(archive.packageName)) return "更新包的包名与当前应用不一致，已阻止安装";
            String version = parseVersion(archive.versionName);
            if (version == null || compareVersions(version, candidate.version) != 0) {
                return "更新包版本与发布信息不一致，已阻止安装";
            }
            long archiveVersionCode = Build.VERSION.SDK_INT >= 28 ? archive.getLongVersionCode() : archive.versionCode;
            if (archiveVersionCode <= currentVersionCode) return "更新包版本号没有高于当前版本，已阻止安装";
            if (!sameSigningCertificate(manager, archive, flags)) return "更新包签名与当前应用不一致，已阻止安装";
            return null;
        } catch (Throwable failure) {
            Log.w(TAG, "archive inspection failed", failure);
            return "无法验证更新包签名或版本，已阻止安装";
        }
    }

    private boolean sameSigningCertificate(PackageManager manager, PackageInfo archive, int flags) throws Exception {
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        Signature[] expected;
        Signature[] actual;
        if (Build.VERSION.SDK_INT >= 28) {
            if (installed.signingInfo == null || archive.signingInfo == null) return false;
            expected = installed.signingInfo.hasMultipleSigners()
                    ? installed.signingInfo.getApkContentsSigners() : installed.signingInfo.getSigningCertificateHistory();
            actual = archive.signingInfo.hasMultipleSigners()
                    ? archive.signingInfo.getApkContentsSigners() : archive.signingInfo.getSigningCertificateHistory();
        } else {
            expected = installed.signatures;
            actual = archive.signatures;
        }
        if (expected == null || actual == null || expected.length != actual.length) return false;
        for (Signature signature : expected) {
            boolean found = false;
            for (Signature candidate : actual) {
                if (Arrays.equals(signature.toByteArray(), candidate.toByteArray())) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    private static String hashFile(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            try (InputStream input = new FileInputStream(file)) {
                int read;
                while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            return hex(digest.digest());
        } catch (Throwable failure) {
            return null;
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return out.toString();
    }

    // ── 取消 ─────────────────────────────────────────────────────────────────
    public JSONObject cancel() {
        Thread running;
        HttpURLConnection connection;
        synchronized (this) {
            if (worker == null || !worker.isAlive()) return statusLocked();
            cancelled = true;
            running = worker;
            connection = activeConnection;
        }
        if (connection != null) {
            try {
                connection.disconnect();
            } catch (Throwable ignored) {
            }
        }
        if (running != Thread.currentThread()) {
            try {
                running.join(2500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return status();
    }

    // ── 安装 APK ─────────────────────────────────────────────────────────────
    public JSONObject install() {
        final Candidate candidate;
        final File file;
        synchronized (this) {
            if (installRunning) throw new NovaError("正在准备安装，请稍候");
            if (worker != null && worker.isAlive()) throw new NovaError("更新任务正在执行，请稍候");
            if (!("ready".equals(phase) || "installer".equals(phase) || "permission".equals(phase))
                    || pending == null || apkFile == null) {
                throw new NovaError("更新包尚未准备就绪，请重新检查更新");
            }
            installRunning = true;
            candidate = pending;
            file = apkFile;
        }
        try {
            if (!file.isFile() || file.length() != candidate.size) {
                synchronized (this) {
                    phase = "available";
                    received = 0;
                    error = "";
                    apkFile = null;
                }
                throw new NovaError("更新包不存在或不完整，请重新下载");
            }
            String problem = verifyApk(file, candidate, true);
            if (problem != null) {
                if (file.exists()) file.delete();
                synchronized (this) {
                    phase = "available";
                    received = 0;
                    error = "";
                    apkFile = null;
                }
                throw new NovaError(problem);
            }
            MainActivity activity = controller.currentActivity();
            if (activity == null) throw new NovaError("请先打开 Clash Nova 主界面后再安装更新");
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                synchronized (this) {
                    pendingPermissionInstall = true;
                    phase = "permission";
                    error = "";
                }
                openPermissionSettings(activity);
                return status();
            }
            controller.stopCoreForUpdate();
            launchInstaller(activity, file);
            synchronized (this) {
                pendingPermissionInstall = false;
                phase = "installer";
                error = "";
            }
            return status();
        } catch (NovaError failure) {
            synchronized (this) {
                if ("ready".equals(phase) || "installer".equals(phase) || "permission".equals(phase)) {
                    phase = "error";
                    error = failure.getMessage();
                }
            }
            throw failure;
        } catch (Throwable failure) {
            String message = "无法打开系统安装器：" + (failure.getMessage() != null && !failure.getMessage().isEmpty()
                    ? failure.getMessage() : failure.getClass().getSimpleName());
            synchronized (this) {
                phase = "error";
                error = message;
            }
            throw new NovaError(message);
        } finally {
            synchronized (this) {
                installRunning = false;
            }
        }
    }

    /** 从系统「安装未知应用」授权页返回后，若已授权则自动继续调起安装器。 */
    public void onActivityResumed() {
        boolean retry;
        synchronized (this) {
            retry = pendingPermissionInstall && ("permission".equals(phase) || "ready".equals(phase));
            if (retry && context.getPackageManager().canRequestPackageInstalls()) pendingPermissionInstall = false;
        }
        if (!retry) return;
        if (!context.getPackageManager().canRequestPackageInstalls()) return;
        Thread thread = new Thread(() -> {
            try {
                install();
            } catch (Throwable failure) {
                Log.w(TAG, "install after permission failed: " + failure.getMessage());
            }
        }, "nova-update-install");
        thread.setDaemon(true);
        thread.start();
    }

    private void openPermissionSettings(MainActivity activity) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName()));
                try {
                    activity.startActivity(intent);
                } catch (Throwable first) {
                    Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.getPackageName()));
                    activity.startActivity(fallback);
                }
            } catch (Throwable error) {
                failure.set(error);
            } finally {
                latch.countDown();
            }
        });
        awaitUi(latch, failure, "无法打开安装权限设置");
    }

    private void launchInstaller(MainActivity activity, File file) {
        Uri uri = UpdateProvider.uriFor(file);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(uri, "application/vnd.android.package-archive");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                intent.setClipData(ClipData.newRawUri("apk", uri));
                activity.startActivity(intent);
            } catch (Throwable error) {
                failure.set(error);
            } finally {
                latch.countDown();
            }
        });
        awaitUi(latch, failure, "无法打开系统安装器");
    }

    private static void awaitUi(CountDownLatch latch, AtomicReference<Throwable> failure, String prefix) {
        try {
            if (!latch.await(8, TimeUnit.SECONDS)) throw new NovaError(prefix + "：系统界面响应超时");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new NovaError(prefix + "：操作已中断");
        }
        Throwable error = failure.get();
        if (error != null) {
            String detail = error.getMessage();
            throw new NovaError(prefix + (detail != null && !detail.isEmpty() ? "：" + detail : ""));
        }
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────
    private static final class HttpFailure extends IOException {
        HttpFailure(String message) {
            super(message);
        }
    }

    private static boolean allowedHost(String host) {
        if (host == null) return false;
        String value = host.toLowerCase(Locale.ROOT);
        return value.equals("github.com")
                || value.equals("api.github.com")
                || value.equals("objects.githubusercontent.com")
                || value.equals("release-assets.githubusercontent.com")
                || value.equals("github-releases.githubusercontent.com");
    }

    private HttpURLConnection openFollowing(URL start, int mixedPort, String accept, int connectTimeout, int readTimeout) throws Exception {
        URL current = start;
        for (int hop = 0; hop <= 6; hop++) {
            if (cancelled) throw new CancelledException();
            HttpURLConnection connection;
            if (mixedPort > 0) {
                Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", mixedPort));
                connection = (HttpURLConnection) current.openConnection(proxy);
            } else {
                connection = (HttpURLConnection) current.openConnection();
            }
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "ClashNova-Android/" + currentVersion);
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("Accept", accept);
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Cache-Control", "no-cache");
            synchronized (this) {
                activeConnection = connection;
            }
            int status;
            try {
                status = connection.getResponseCode();
            } catch (IOException failure) {
                connection.disconnect();
                synchronized (this) {
                    if (activeConnection == connection) activeConnection = null;
                }
                if (cancelled) throw new CancelledException();
                throw failure;
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                synchronized (this) {
                    if (activeConnection == connection) activeConnection = null;
                }
                if (location == null || location.isEmpty() || hop == 6) throw new HttpFailure("重定向无效或次数过多");
                URL next = new URL(current, location);
                if (!"https".equalsIgnoreCase(next.getProtocol()) || !allowedHost(next.getHost())) {
                    throw new HttpFailure("更新来源不在允许列表内，已停止下载");
                }
                current = next;
                continue;
            }
            if (status != 200) {
                connection.disconnect();
                synchronized (this) {
                    if (activeConnection == connection) activeConnection = null;
                }
                if (status == 403 || status == 429) {
                    throw new NovaError("GitHub 请求受限（HTTP " + status + "），请稍后重试");
                }
                if (status == 404) throw new NovaError("GitHub 暂未提供该更新文件（HTTP 404）");
                throw new HttpFailure("HTTP " + status);
            }
            return connection;
        }
        throw new HttpFailure("重定向次数过多");
    }

    private String fetchText(String url, int maxBytes) throws Exception {
        IOException proxyFailure = null;
        int mixed = controller.activeMixedPort();
        if (mixed > 0) {
            try {
                return fetchTextOnce(new URL(url), maxBytes, mixed);
            } catch (NovaError failure) {
                if (!isRetryableGitHubLimit(failure)) throw failure;
                proxyFailure = new IOException(failure.getMessage());
                Log.w(TAG, "GitHub request via mixed proxy was rate-limited, retrying direct");
            } catch (IOException failure) {
                if (cancelled) throw new CancelledException();
                proxyFailure = failure;
                Log.w(TAG, "update check via mixed proxy failed, retrying direct: " + failure.getMessage());
            }
        }
        try {
            return fetchTextOnce(new URL(url), maxBytes, 0);
        } catch (IOException failure) {
            if (proxyFailure != null) failure.addSuppressed(proxyFailure);
            throw failure;
        }
    }

    private static boolean isRetryableGitHubLimit(NovaError failure) {
        if (failure == null || failure.getMessage() == null) return false;
        String message = failure.getMessage();
        return message.contains("GitHub 请求受限（HTTP 403") || message.contains("GitHub 请求受限（HTTP 429");
    }

    private String fetchTextOnce(URL url, int maxBytes, int mixedPort) throws Exception {
        HttpURLConnection connection = openFollowing(url, mixedPort, "application/vnd.github+json", API_CONNECT_TIMEOUT, API_READ_TIMEOUT);
        try {
            long declared = connection.getContentLengthLong();
            if (declared > maxBytes) throw new NovaError("更新信息响应过大");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (cancelled) throw new CancelledException();
                    out.write(buffer, 0, read);
                    if (out.size() > maxBytes) throw new NovaError("更新信息响应过大");
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } catch (IOException failure) {
            if (cancelled) throw new CancelledException();
            throw failure;
        } finally {
            connection.disconnect();
            synchronized (this) {
                if (activeConnection == connection) activeConnection = null;
            }
        }
    }

    private String friendlyError(Throwable failure) {
        if (failure instanceof NovaError) return failure.getMessage();
        if (failure instanceof CancelledException) return "";
        if (failure instanceof UnknownHostException) return "无法解析 GitHub 域名，请检查网络或在连接 VPN 后重试。";
        if (failure instanceof SocketTimeoutException) return "连接 GitHub 超时，请检查网络或在连接 VPN 后重试。";
        if (failure instanceof HttpFailure) {
            String text = failure.getMessage();
            return "更新请求失败：" + (text != null ? text : "网络异常");
        }
        if (failure instanceof IOException) {
            return "无法连接 GitHub，请检查网络或在连接 VPN 后重试。";
        }
        String detail = failure.getMessage();
        return "更新失败：" + (detail != null && !detail.isEmpty() ? detail : failure.getClass().getSimpleName());
    }
}
