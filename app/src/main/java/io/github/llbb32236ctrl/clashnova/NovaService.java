package io.github.llbb32236ctrl.clashnova;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkRequest;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.util.Locale;

/**
 * Android 的 VPN 接管层：VpnService 建立 tun 网卡，把文件描述符交给 mihomo 核心。
 * 对应桌版 native/Network.cs 的 TUN 能力，但这里是 Android 自己的 VpnService。
 */
public class NovaService extends VpnService {
    private static final String TAG = "NovaService";
    public static final String ACTION_STOP = "io.github.llbb32236ctrl.clashnova.action.STOP";
    private static final String CHANNEL_ID = "nova_vpn";
    private static final int NOTIFICATION_ID = 0x4E4F5641;

    public static volatile NovaService instance;
    private volatile ParcelFileDescriptor vpnInterface;
    private volatile boolean ipv6Enabled = false;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean foregroundStarted = false;
    private volatile boolean shuttingDown = false;
    private volatile boolean trafficMonitoring = false;
    private volatile Thread trafficThread;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        registerNetworkCallback();
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, getString(R.string.vpn_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("显示 Clash Nova 的 VPN 连接状态");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            new Thread(() -> {
                try {
                    NovaApp.controller.stopCore();
                } catch (Throwable error) {
                    Log.w(TAG, "stop from notification failed", error);
                }
            }, "nova-stop").start();
            return START_NOT_STICKY;
        }
        ensureForeground("正在连接 VPN…");
        new Thread(() -> {
            if (vpnInterface != null) {
                // 已经建立：把现有 fd 交还给控制器继续启动核心。
                NovaApp.controller.onVpnEstablished(vpnInterface);
                startTrafficMonitor();
                return;
            }
            establish();
        }, "nova-vpn-establish").start();
        return START_NOT_STICKY;
    }

    public int getTunFd() {
        ParcelFileDescriptor pfd = vpnInterface;
        return pfd != null ? pfd.getFd() : -1;
    }

    /** 返回当前 VPN 网卡的 ParcelFileDescriptor，供核心启动时继承；未建立时返回 null。 */
    public ParcelFileDescriptor getTunInterface() {
        return vpnInterface;
    }

    public boolean isEstablished() {
        return vpnInterface != null;
    }

    /** 当前 tun 是否接入了 IPv6（仅在底层网络具备可用 IPv6 时为 true）。 */
    public boolean isIpv6Enabled() {
        return ipv6Enabled;
    }

    /** 服务是否正在关闭（已请求断开 VPN，但系统尚未回调 onDestroy）。 */
    public boolean isShuttingDown() {
        return shuttingDown;
    }

    private void ensureForeground(String text) {
        Notification notification = buildNotification(text);
        if (!foregroundStarted) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } else {
                    startForeground(NOTIFICATION_ID, notification);
                }
                foregroundStarted = true;
            } catch (Throwable error) {
                Log.e(TAG, "startForeground failed", error);
            }
        } else {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(String text) {
        return buildNotification(text, null, null);
    }

    private Notification buildNotification(String text, String detail) {
        return buildNotification(text, detail, null);
    }

    private Notification buildNotification(String text, String detail, String info) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, NovaService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Clash Nova · 星云")
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(R.drawable.ic_notify, "断开 VPN", stopIntent).build());
        if ((detail != null && !detail.isEmpty()) || (info != null && !info.isEmpty())) {
            Notification.InboxStyle style = new Notification.InboxStyle();
            if (detail != null && !detail.isEmpty()) style.addLine(detail);
            if (info != null && !info.isEmpty()) style.addLine(info);
            style.setSummaryText("下拉查看直连和代理网速");
            builder.setStyle(style);
        }
        return builder.build();
    }

    public void updateNotification(String text) {
        updateNotification(text, null);
    }

    private void updateNotification(String text, String detail) {
        if (!foregroundStarted || shuttingDown) return;
        main.post(() -> {
            if (shuttingDown) return;
            try {
                getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification(text, detail));
            } catch (Throwable ignored) {
            }
        });
    }

    private void establish() {
        try {
            boolean ipv6 = VpnIpv6.available(this);
            ParcelFileDescriptor pfd;
            try {
                pfd = buildTunnel(ipv6);
            } catch (Throwable error) {
                if (!ipv6) throw error;
                Log.w(TAG, "IPv6 tunnel setup failed, falling back to IPv4-only", error);
                ipv6 = false;
                pfd = buildTunnel(false);
            }
            if (pfd == null) {
                ipv6Enabled = false;
                NovaApp.controller.onVpnEstablishFailed("未能建立 VPN 连接（可能未授权或被其他 VPN 占用）");
                shutdownVpn();
                return;
            }
            if (shuttingDown) {
                try {
                    pfd.close();
                } catch (Throwable ignored) {
                }
                return;
            }
            ipv6Enabled = ipv6;
            vpnInterface = pfd;
            updateUnderlyingNetworks("established");
            Log.i(TAG, "tun established ipv6=" + ipv6);
            updateNotification("正在启动 mihomo 核心…");
            NovaApp.controller.onVpnEstablished(pfd);
            startTrafficMonitor();
        } catch (Throwable error) {
            Log.e(TAG, "establish failed", error);
            String message = error.getMessage();
            NovaApp.controller.onVpnEstablishFailed("建立 VPN 失败：" + (message != null && !message.isEmpty() ? message : error.getClass().getSimpleName()));
            shutdownVpn();
        }
    }

    private ParcelFileDescriptor buildTunnel(boolean ipv6) throws Exception {
        Builder builder = new Builder();
        builder.setSession("Clash Nova");
        builder.setMtu(9000);
        Network[] underlying = VpnIpv6.underlyingNetworks(this);
        if (underlying.length > 0) builder.setUnderlyingNetworks(underlying);
        builder.addAddress("172.19.0.1", 30);
        builder.addRoute("0.0.0.0", 0);
        // 网关地址会被内核的本地路由消化，DNS 必须指向同网段内的独立地址
        // （与 ClashMetaForAndroid 一致：网关 .1 / 门户与 DNS .2），否则查询不会进入 tun。
        builder.addDnsServer("172.19.0.2");
        builder.addRoute("172.19.0.2", 32);
        if (ipv6) {
            // 只有底层网络存在可用的全局 IPv6 地址与默认路由时才把 IPv6 接入 tun；
            // 否则 mihomo 命中 DIRECT 的 IPv6 拨号会报 connect: network is unreachable。
            builder.addAddress("fdfe:dcba:9876::1", 126);
            builder.addRoute("::", 0);
            builder.addDnsServer("fdfe:dcba:9876::2");
            builder.addRoute("fdfe:dcba:9876::2", 128);
        }
        builder.setBlocking(false);
        try {
            // 本应用（以及同 uid 的 mihomo 子进程）的流量不进入 tun，避免回环。
            builder.addDisallowedApplication(getPackageName());
        } catch (Throwable error) {
            Log.w(TAG, "addDisallowedApplication failed", error);
        }
        return builder.establish();
    }

    private void registerNetworkCallback() {
        try {
            connectivityManager = getSystemService(ConnectivityManager.class);
            if (connectivityManager == null) return;
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    updateUnderlyingNetworks("available");
                }

                @Override
                public void onLost(Network network) {
                    updateUnderlyingNetworks("lost");
                }

                @Override
                public void onCapabilitiesChanged(Network network, android.net.NetworkCapabilities capabilities) {
                    updateUnderlyingNetworks("capabilities");
                }

                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties linkProperties) {
                    updateUnderlyingNetworks("link-properties");
                }
            };
            connectivityManager.registerNetworkCallback(request, networkCallback);
        } catch (Throwable error) {
            Log.w(TAG, "register network callback failed", error);
            networkCallback = null;
        }
    }

    private void updateUnderlyingNetworks(String reason) {
        if (shuttingDown || vpnInterface == null) return;
        try {
            Network[] networks = VpnIpv6.underlyingNetworks(this);
            boolean applied = setUnderlyingNetworks(networks.length == 0 ? null : networks);
            Log.i(TAG, "underlying networks reason=" + reason + " networks="
                    + VpnIpv6.describe(networks) + " applied=" + applied);
        } catch (Throwable error) {
            Log.w(TAG, "update underlying networks failed", error);
        }
    }

    private void unregisterNetworkCallback() {
        if (connectivityManager == null || networkCallback == null) return;
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback);
        } catch (Throwable ignored) {
        }
        networkCallback = null;
    }

    private void startTrafficMonitor() {
        if (trafficMonitoring || shuttingDown) return;
        trafficMonitoring = true;
        Thread thread = new Thread(() -> {
            while (trafficMonitoring && !shuttingDown && !Thread.currentThread().isInterrupted()) {
                try {
                    NovaController.NotificationTraffic traffic = NovaApp.controller.notificationTraffic();
                    if (traffic != null) updateSpeedNotification(traffic);
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable error) {
                    Log.d(TAG, "traffic notification update skipped", error);
                }
            }
        }, "nova-traffic-notification");
        thread.setDaemon(true);
        trafficThread = thread;
        thread.start();
    }

    private void stopTrafficMonitor() {
        trafficMonitoring = false;
        Thread thread = trafficThread;
        trafficThread = null;
        if (thread != null) thread.interrupt();
    }

    private static String formatRate(long bytesPerSecond) {
        double value = Math.max(0, bytesPerSecond);
        if (value >= 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB/s", value / (1024 * 1024));
        if (value >= 1024) return String.format(Locale.ROOT, "%.1f KB/s", value / 1024);
        return String.format(Locale.ROOT, "%.0f B/s", value);
    }

    private void updateSpeedNotification(NovaController.NotificationTraffic traffic) {
        String total = "↑ " + formatRate(traffic.uploadRate) + "  ↓ " + formatRate(traffic.downloadRate);
        String direct = "直连 ↑ " + formatRate(traffic.directUploadRate) + " ↓ " + formatRate(traffic.directDownloadRate);
        String proxy = "代理 ↑ " + formatRate(traffic.proxyUploadRate) + " ↓ " + formatRate(traffic.proxyDownloadRate);
        if (!foregroundStarted || shuttingDown) return;
        main.post(() -> {
            if (shuttingDown) return;
            try {
                getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification(total, direct, proxy));
            } catch (Throwable ignored) {
            }
        });
    }

    /** 主动关闭 VPN 并退出前台服务。 */
    public void shutdownVpn() {
        if (shuttingDown) return;
        shuttingDown = true;
        stopTrafficMonitor();
        ipv6Enabled = false;
        ParcelFileDescriptor pfd = vpnInterface;
        vpnInterface = null;
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        try {
            stopSelf();
        } catch (Throwable ignored) {
        }
        unregisterNetworkCallback();
    }

    @Override
    public void onRevoke() {
        // 系统或其他 VPN 应用收回权限。
        ipv6Enabled = false;
        ParcelFileDescriptor pfd = vpnInterface;
        vpnInterface = null;
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
        shuttingDown = true;
        stopTrafficMonitor();
        try {
            NovaApp.controller.onVpnRevoked();
        } catch (Throwable error) {
            Log.w(TAG, "onVpnRevoked failed", error);
        }
        unregisterNetworkCallback();
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopTrafficMonitor();
        ipv6Enabled = false;
        ParcelFileDescriptor pfd = vpnInterface;
        vpnInterface = null;
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
        if (instance == this) instance = null;
        unregisterNetworkCallback();
        try {
            NovaApp.controller.onVpnClosed(this);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        // VpnService 要求返回其内部 binder，用于系统授权与设置界面。
        return super.onBind(intent);
    }
}
