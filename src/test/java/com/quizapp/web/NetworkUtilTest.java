package com.quizapp.web;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.*;

class NetworkUtilTest {
    @Test
    void loopbackIsTeacher() throws Exception {
        assertTrue(NetworkUtil.isTeacher(InetAddress.getByName("127.0.0.1")));
        assertTrue(NetworkUtil.isTeacher(InetAddress.getByName("::1")));
        assertTrue(NetworkUtil.isTeacher("127.0.0.1"));
        assertTrue(NetworkUtil.isTeacher("0:0:0:0:0:0:0:1"));
    }

    @Test
    void lanAddressesAreNotTeacher() throws Exception {
        assertFalse(NetworkUtil.isTeacher(InetAddress.getByName("192.168.1.20")));
        assertFalse(NetworkUtil.isTeacher(InetAddress.getByName("10.0.0.5")));
        assertFalse(NetworkUtil.isTeacher("192.168.1.20"));
        assertFalse(NetworkUtil.isTeacher("8.8.8.8"));
        assertFalse(NetworkUtil.isTeacher("localhost.evil.com"));
        assertFalse(NetworkUtil.isTeacher(""));
        assertFalse(NetworkUtil.isTeacher((String) null));
        assertFalse(NetworkUtil.isTeacher((InetAddress) null));
    }

    @Test
    void portResolution() {
        assertEquals(7070, App.resolvePort(new String[0], null));
        assertEquals(8080, App.resolvePort(new String[0], "8080"));
        assertEquals(9000, App.resolvePort(new String[]{"--port", "9000"}, "8080"));
    }

    @Test
    void lanIpOrdering() throws Exception {
        java.util.function.Function<String[], String> pick = ips -> {
            try {
                var l = new java.util.ArrayList<InetAddress>();
                for (String ip : ips) l.add(InetAddress.getByName(ip));
                return NetworkUtil.pickLanIp(l);
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        assertEquals("192.168.1.5", pick.apply(new String[]{"172.20.0.2", "10.1.1.1", "192.168.1.5", "192.0.2.2"}));
        assertEquals("10.1.1.1", pick.apply(new String[]{"172.20.0.2", "192.0.2.2", "10.1.1.1"}));
        assertEquals("172.20.0.2", pick.apply(new String[]{"192.0.2.2", "172.20.0.2"}));
        assertEquals("192.0.2.2", pick.apply(new String[]{"127.0.0.1", "169.254.1.1", "::1", "192.0.2.2"}));
        assertEquals("localhost", pick.apply(new String[]{"127.0.0.1", "169.254.1.1", "fe80::1"}));
        assertEquals("localhost", pick.apply(new String[]{}));
    }
}
