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
import java.util.ArrayList;
import java.util.List;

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
            for (Network network : underlyingNetworks(manager)) {
                if (usable(manager.getLinkProperties(network))) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 返回 VPN 之外可用于承载核心出站连接的真实网络，优先当前默认网络。 */
    public static Network[] underlyingNetworks(Context context) {
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            return manager == null ? new Network[0] : underlyingNetworks(manager);
        } catch (Throwable ignored) {
            return new Network[0];
        }
    }

    private static Network[] underlyingNetworks(ConnectivityManager manager) {
        List<Network> candidates = new ArrayList<>();
        Network active = manager.getActiveNetwork();
        addIfUsable(manager, active, candidates);
        for (Network network : manager.getAllNetworks()) addIfUsable(manager, network, candidates);
        for (Network network : candidates) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return new Network[]{network};
            }
        }
        return candidates.isEmpty() ? new Network[0] : new Network[]{candidates.get(0)};
    }

    private static void addIfUsable(ConnectivityManager manager, Network network, List<Network> result) {
        if (network == null || result.contains(network)) return;
        NetworkCapabilities caps = manager.getNetworkCapabilities(network);
        if (caps == null
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)) return;
        result.add(network);
    }

    public static String describe(Network[] networks) {
        if (networks == null || networks.length == 0) return "none";
        StringBuilder result = new StringBuilder();
        for (Network network : networks) {
            if (result.length() > 0) result.append(',');
            result.append(network);
        }
        return result.toString();
    }

    public static boolean usable(LinkProperties link) {
        if (link == null) return false;
        boolean hasAddress = false;
        for (LinkAddress address : link.getLinkAddresses()) {
            InetAddress ip = address.getAddress();
            if (ip instanceof Inet6Address
                    && !ip.isLoopbackAddress()
                    && !ip.isLinkLocalAddress()
                    && !isUniqueLocal((Inet6Address) ip)
                    && !isDocumentation((Inet6Address) ip)
                    && !ip.isSiteLocalAddress()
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

    private static boolean isUniqueLocal(Inet6Address address) {
        return (address.getAddress()[0] & 0xfe) == 0xfc;
    }

    private static boolean isDocumentation(Inet6Address address) {
        byte[] value = address.getAddress();
        return (value[0] & 0xff) == 0x20
                && (value[1] & 0xff) == 0x01
                && (value[2] & 0xff) == 0x0d
                && (value[3] & 0xff) == 0xb8;
    }
}
