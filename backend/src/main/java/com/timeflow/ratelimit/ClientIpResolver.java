package com.timeflow.ratelimit;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * TIMEFLOW-FIX-30 Stage 4: decides which address a request is rate-limited under.
 *
 * <p><b>Why this is not just "read X-Forwarded-For".</b> Any client can send its own
 * {@code X-Forwarded-For}; a proxy in front of the app <em>appends</em> the address of its own
 * peer to whatever the client sent. Trusting the left-most entry (or the whole header) would let
 * an attacker choose their own rate-limit key with one header. Instead:
 * <ul>
 *   <li>{@code trustedProxyHops = 0} (default): every forwarding header is ignored and the TCP
 *       peer address is used. Correct for a server exposed directly to clients.</li>
 *   <li>{@code trustedProxyHops = N > 0}: the deployment has exactly N reverse proxies in front
 *       of the app that each append the address they received the request from. The client
 *       address is then the entry N places from the <em>right</em> of the header - the right-most
 *       N entries were written by infrastructure we trust, and anything a client forged sits to
 *       the left of it and is never read. If the header has fewer than N entries (the request
 *       did not come through the expected proxies, e.g. it hit the app directly) the TCP peer
 *       address is used instead of trusting a forged header.</li>
 * </ul>
 *
 * <p>IPv6 clients are keyed by their /64 prefix (one subscriber normally owns a whole /64, so
 * keying by the full address would let one client rotate through 2^64 "different" IPs).
 */
public class ClientIpResolver {

    /** Key used if not even the TCP peer address is a valid IP literal (should never happen). */
    static final String UNKNOWN = "unknown";

    private final int trustedProxyHops;

    public ClientIpResolver(int trustedProxyHops) {
        if (trustedProxyHops < 0 || trustedProxyHops > 10) {
            throw new IllegalArgumentException("TIMEFLOW_TRUSTED_PROXY_HOPS must be between 0 and 10");
        }
        this.trustedProxyHops = trustedProxyHops;
    }

    public int trustedProxyHops() {
        return trustedProxyHops;
    }

    /**
     * @param remoteAddr            the TCP peer address ({@code request.getRemoteAddr()})
     * @param forwardedForValues    every {@code X-Forwarded-For} header value on the request, in order
     */
    public String resolve(String remoteAddr, List<String> forwardedForValues) {
        String peer = normalize(remoteAddr);
        String fallback = peer == null ? UNKNOWN : peer;
        if (trustedProxyHops == 0) {
            return fallback;
        }
        List<String> chain = forwardedChain(forwardedForValues);
        if (chain.size() < trustedProxyHops) {
            return fallback;
        }
        String candidate = normalize(chain.get(chain.size() - trustedProxyHops));
        return candidate == null ? fallback : candidate;
    }

    /** Number of comma-separated entries across all header values (for diagnostics only). */
    public static int forwardedEntryCount(List<String> forwardedForValues) {
        return forwardedChain(forwardedForValues).size();
    }

    private static List<String> forwardedChain(List<String> values) {
        List<String> chain = new ArrayList<>();
        if (values == null) {
            return chain;
        }
        for (String value : values) {
            if (value == null) {
                continue;
            }
            for (String part : value.split(",")) {
                String t = part.trim();
                if (!t.isEmpty()) {
                    chain.add(t);
                }
            }
        }
        return chain;
    }

    /**
     * Canonical rate-limit key for an IP literal, or null if {@code raw} is not one. IPv4 becomes
     * dotted decimal (so "1.2.3.04" and "1.2.3.4" share a key); IPv6 (and IPv4-mapped IPv6)
     * follow the rules in the class comment. Never performs a DNS lookup: only strings that are
     * syntactically IPv4 literals or contain ':' are ever handed to the JDK parser.
     */
    static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 64) {
            return null;
        }
        if (s.startsWith("[")) {
            int close = s.indexOf(']');
            if (close < 0) {
                return null;
            }
            String rest = s.substring(close + 1);
            if (!(rest.isEmpty() || rest.matches(":\\d{1,5}"))) {
                return null;
            }
            s = s.substring(1, close);
        } else if (s.indexOf(':') >= 0 && s.indexOf('.') >= 0 && s.indexOf(':') == s.lastIndexOf(':')) {
            // "1.2.3.4:5678" (IPv4 with a port)
            s = s.substring(0, s.indexOf(':'));
        }
        int zone = s.indexOf('%');
        if (zone >= 0) {
            s = s.substring(0, zone);
        }
        if (s.indexOf(':') < 0) {
            return ipv4(s);
        }
        return ipv6(s);
    }

    private static String ipv4(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            if (p.isEmpty() || p.length() > 3 || !p.chars().allMatch(c -> c >= '0' && c <= '9')) {
                return null;
            }
            o[i] = Integer.parseInt(p);
            if (o[i] > 255) {
                return null;
            }
        }
        return o[0] + "." + o[1] + "." + o[2] + "." + o[3];
    }

    private static String ipv6(String s) {
        if (!s.chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                || (c >= 'A' && c <= 'F') || c == ':' || c == '.')) {
            return null;
        }
        try {
            // Contains ':' so the JDK treats it strictly as a literal: no DNS lookup happens.
            InetAddress addr = InetAddress.getByName(s);
            byte[] b = addr.getAddress();
            if (b.length == 4) {
                return (b[0] & 0xff) + "." + (b[1] & 0xff) + "." + (b[2] & 0xff) + "." + (b[3] & 0xff);
            }
            return String.format("%x:%x:%x:%x::/64",
                    ((b[0] & 0xff) << 8) | (b[1] & 0xff),
                    ((b[2] & 0xff) << 8) | (b[3] & 0xff),
                    ((b[4] & 0xff) << 8) | (b[5] & 0xff),
                    ((b[6] & 0xff) << 8) | (b[7] & 0xff));
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
