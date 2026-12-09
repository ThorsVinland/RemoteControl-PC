package com.remotepc.network;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

public final class NetworkUtils {

    public record InterfaceInfo(String name, String displayName, String ip, boolean wifi) {}

    private static final String[] IGNORED_TOKENS = {
        "vbox", "virtualbox", "vmware", "wsl", "docker", "hyper",
        "vethernet", "virtual", "tap-", "tun", "wireguard", "zerotier",
        "hamachi", "bluetooth", "npcap", "loopback", "teredo", "isatap"
    };

    private static final String CACHED_HOST_NAME = resolveHostName();

    private NetworkUtils() {}

    private static String resolveHostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "Unknown-PC";
        }
    }

    public static boolean isVirtualOrIgnoredInterface(NetworkInterface iface) {
        try {
            if (iface.isLoopback() || !iface.isUp() || iface.isVirtual()) {
                return true;
            }
            String combined = (iface.getName() + " " + iface.getDisplayName()).toLowerCase();
            for (String token : IGNORED_TOKENS) {
                if (combined.contains(token)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            return true;
        }
        return false;
    }

    public static List<InterfaceInfo> getActiveInterfaces() {
        List<InterfaceInfo> list = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (isVirtualOrIgnoredInterface(iface)) {
                    continue;
                }
                String combined = (iface.getName() + " " + iface.getDisplayName()).toLowerCase();
                boolean isWifi = combined.contains("wi-fi")
                        || combined.contains("wifi")
                        || combined.contains("wlan")
                        || combined.contains("wireless");

                Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (!addr.isLoopbackAddress() && !addr.isLinkLocalAddress() && addr instanceof Inet4Address) {
                        list.add(new InterfaceInfo(
                                iface.getName(),
                                iface.getDisplayName(),
                                addr.getHostAddress(),
                                isWifi
                        ));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static List<String> getAllLocalIpAddresses() {
        return getActiveInterfaces().stream().map(InterfaceInfo::ip).toList();
    }

    public static String getLocalIpAddress() {
        String bestIp = null;
        int bestScore = -1;
        for (InterfaceInfo info : getActiveInterfaces()) {
            int score = 1;
            if (info.ip().startsWith("192.168.") || info.ip().startsWith("10.") || info.ip().startsWith("172.")) {
                score += 2;
            }
            if (info.ip().startsWith("192.168.")) {
                score += 2;
            }
            if (info.wifi()) {
                score += 3;
            }
            if (score > bestScore) {
                bestScore = score;
                bestIp = info.ip();
            }
        }
        if (bestIp != null) {
            return bestIp;
        }
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    public static String getHostName() {
        return CACHED_HOST_NAME;
    }
}
