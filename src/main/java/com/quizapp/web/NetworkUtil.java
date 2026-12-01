package com.quizapp.web;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Locale;

/** Network helpers: LAN address discovery and the "is this the teacher's laptop" check. */
public final class NetworkUtil {
    private NetworkUtil() {}

    /** First site-local IPv4 of an up, non-loopback, non-virtual interface; "localhost" if none. */
    public static String findLanIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String name = ni.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("docker") || name.startsWith("veth") || name.startsWith("br-")
                        || name.startsWith("virbr") || name.startsWith("vmnet") || name.startsWith("vboxnet")) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
            // fall through to localhost
        }
        return "localhost";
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
