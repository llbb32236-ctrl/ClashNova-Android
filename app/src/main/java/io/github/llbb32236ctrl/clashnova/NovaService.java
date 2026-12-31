package io.github.llbb32236ctrl.clashnova;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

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
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean foregroundStarted = false;
    private volatile boolean shuttingDown = false;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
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
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, NovaService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Clash Nova · 星云")
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(R.drawable.ic_notify, "断开 VPN", stopIntent).build())
                .build();
    }

    public void updateNotification(String text) {
        if (!foregroundStarted || shuttingDown) return;
        main.post(() -> {
            if (shuttingDown) return;
            try {
                getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification(text));
            } catch (Throwable ignored) {
            }
        });
    }

    private void establish() {
        try {
            Builder builder = new Builder();
            builder.setSession("Clash Nova");
            builder.setMtu(9000);
            builder.addAddress("172.19.0.1", 30);
            builder.addRoute("0.0.0.0", 0);
            builder.addAddress("fdfe:dcba:9876::1", 126);
            builder.addRoute("::", 0);
            // 网关地址会被内核的本地路由消化，DNS 必须指向同网段内的独立地址
            // （与 ClashMetaForAndroid 一致：网关 .1 / 门户与 DNS .2），否则查询不会进入 tun。
            builder.addDnsServer("172.19.0.2");
            builder.addDnsServer("fdfe:dcba:9876::2");
            builder.addRoute("172.19.0.2", 32);
            builder.addRoute("fdfe:dcba:9876::2", 128);
            builder.setBlocking(false);
            try {
                // 本应用（以及同 uid 的 mihomo 子进程）的流量不进入 tun，避免回环。
                builder.addDisallowedApplication(getPackageName());
            } catch (Throwable error) {
                Log.w(TAG, "addDisallowedApplication failed", error);
            }
            ParcelFileDescriptor pfd = builder.establish();
            if (pfd == null) {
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
            vpnInterface = pfd;
            updateNotification("正在启动 mihomo 核心…");
            NovaApp.controller.onVpnEstablished(pfd);
        } catch (Throwable error) {
            Log.e(TAG, "establish failed", error);
            String message = error.getMessage();
            NovaApp.controller.onVpnEstablishFailed("建立 VPN 失败：" + (message != null && !message.isEmpty() ? message : error.getClass().getSimpleName()));
            shutdownVpn();
        }
    }

    /** 主动关闭 VPN 并退出前台服务。 */
    public void shutdownVpn() {
        if (shuttingDown) return;
        shuttingDown = true;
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
    }

    @Override
    public void onRevoke() {
        // 系统或其他 VPN 应用收回权限。
        ParcelFileDescriptor pfd = vpnInterface;
        vpnInterface = null;
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
        shuttingDown = true;
        try {
            NovaApp.controller.onVpnRevoked();
        } catch (Throwable error) {
            Log.w(TAG, "onVpnRevoked failed", error);
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        ParcelFileDescriptor pfd = vpnInterface;
        vpnInterface = null;
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
        if (instance == this) instance = null;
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
