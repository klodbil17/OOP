package com.quizapp.web;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Network helpers: LAN address discovery and the "is this the teacher's laptop" check. */
public final class NetworkUtil {
    private NetworkUtil() {}

    /** LAN IP to show students: best candidate from the up, non-loopback, non-virtual interfaces; "localhost" if none. */
    public static String findLanIp() {
        List<InetAddress> candidates = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String name = ni.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("docker") || name.startsWith("veth") || name.startsWith("br-")
                        || name.startsWith("virbr") || name.startsWith("vmnet") || name.startsWith("vboxnet")) continue;
                candidates.addAll(Collections.list(ni.getInetAddresses()));
            }
        } catch (Exception ignored) {
            // fall through to localhost
        }
        return pickLanIp(candidates);
    }

    /**
     * Pure ordering rule: site-local IPv4 first (192.168.* then 10.* then 172.16-31.*), then any other
     * non-loopback, non-link-local IPv4, otherwise "localhost".
     */
    static String pickLanIp(List<InetAddress> candidates) {
        String best = null;
        int bestRank = Integer.MAX_VALUE;
        for (InetAddress a : candidates) {
            if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()
                    || a.isAnyLocalAddress() || a.isMulticastAddress()) continue;
            byte[] b = a.getAddress();
            int rank;
            if (!a.isSiteLocalAddress()) rank = 3;
            else if ((b[0] & 0xff) == 192) rank = 0;
            else if ((b[0] & 0xff) == 10) rank = 1;
            else rank = 2;
            if (rank < bestRank) { bestRank = rank; best = a.getHostAddress(); }
        }
        return best == null ? "localhost" : best;
    }

    /** True when the address is 127.0.0.0/8 or ::1. */
    static boolean isTeacher(InetAddress address) {
        return address != null && address.isLoopbackAddress();
    }

    /** Parses an IP literal (never does a DNS lookup) and applies {@link #isTeacher(InetAddress)}. */
    static boolean isTeacher(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) return false;
        String s = remoteAddr.trim();
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        int pct = s.indexOf('%');
        if (pct > 0) s = s.substring(0, pct);
        // only literals: IPv4 dotted or something containing ':'
        if (!s.matches("[0-9.]+") && !s.contains(":")) return false;
        try {
            return isTeacher(InetAddress.getByName(s));
        } catch (Exception e) {
            return false;
        }
    }
}
