package io.github.llbb32236ctrl.clashnova;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;

import java.net.Inet6Address;
import java.net.InetAddress;

/**
 * 探测当前底层网络是否具备可用的 IPv6 出口。
 *
 * VPN 接管后，mihomo 命中 DIRECT 的 IPv6 连接会直接在底层网络上拨号；
 * 若手机当前网络只有 IPv4（或 IPv6 未配置默认路由），把 IPv6 接进 tun
 * 只会得到 “connect: network is unreachable”。因此与 ClashMetaForAndroid
 * 默认关闭 IPv6 VPN 的做法一致：没有可用 IPv6 时只建立 IPv4 tun。
 */
public final class VpnIpv6 {
    private VpnIpv6() {}

    public static boolean available(Context context) {
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            if (manager == null) return false;
            Network active = manager.getActiveNetwork();
            NetworkCapabilities activeCaps = active != null ? manager.getNetworkCapabilities(active) : null;
            if (active != null && activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return usable(manager.getLinkProperties(active));
            }
            // 默认网络已经是 VPN（例如重连场景）时，从其余可上网网络中挑选一条可用的 IPv6 链路。
            for (Network network : manager.getAllNetworks()) {
                NetworkCapabilities caps = manager.getNetworkCapabilities(network);
                if (caps == null
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)) {
                    continue;
                }
                if (usable(manager.getLinkProperties(network))) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean usable(LinkProperties link) {
        if (link == null) return false;
        boolean hasAddress = false;
        for (LinkAddress address : link.getLinkAddresses()) {
            InetAddress ip = address.getAddress();
            if (ip instanceof Inet6Address
                    && !ip.isLoopbackAddress()
                    && !ip.isLinkLocalAddress()
                    && !ip.isAnyLocalAddress()
                    && !ip.isMulticastAddress()) {
                hasAddress = true;
                break;
            }
        }
        if (!hasAddress) return false;
        for (RouteInfo route : link.getRoutes()) {
            if (!route.isDefaultRoute() || route.getDestination() == null) continue;
            InetAddress destination = route.getDestination().getAddress();
            if (destination instanceof Inet6Address) return true;
        }
        return false;
    }
}
