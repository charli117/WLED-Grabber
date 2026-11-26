package com.abrenoch.wledgrabber.common.network;

import java.net.InetAddress;

/**
 * Shared LAN endpoint validation rules used by both WLED HTTP/UDP clients and PS5
 * Remote Play discovery/session clients so host validation is never duplicated.
 */
public final class LanEndpointValidator {
    private LanEndpointValidator() {
    }

    /**
     * Accepts explicit IPv4/IPv6 literals or hostnames without schemes, paths,
     * userinfo, query fragments, whitespace, or embedded {@code host:port} suffixes.
     */
    public static boolean isValidHostInput(String host) {
        if (host == null || host.isEmpty() || !host.equals(host.trim())) {
            return false;
        }
        int colonCount = 0;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c == '/' || c == '\\' || c == '@' || c == '?' || c == '#'
                    || Character.isWhitespace(c)) {
                return false;
            }
            if (c == ':') {
                colonCount++;
            }
        }
        // A single colon indicates host:port (valid IPv6 literals always contain >= 2 colons).
        if (colonCount == 1) {
            return false;
        }
        if (host.indexOf('[') >= 0 || host.indexOf(']') >= 0) {
            return host.startsWith("[") && host.endsWith("]") && host.length() > 2;
        }
        return true;
    }

    /**
     * Verifies that a resolved address stays on private/link-local LAN space (or
     * loopback when explicitly permitted for unit tests).
     */
    public static boolean isLanAddress(InetAddress address, boolean allowLoopback) {
        if (address == null) {
            return false;
        }
        if (address.isLoopbackAddress()) {
            return allowLoopback;
        }
        if (address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return address.isSiteLocalAddress() || address.isLinkLocalAddress();
        }
        if (bytes.length == 16) {
            if (address.isLinkLocalAddress() || address.isSiteLocalAddress()) {
                return true;
            }
            return (bytes[0] & 0xfe) == 0xfc;
        }
        return false;
    }
}
