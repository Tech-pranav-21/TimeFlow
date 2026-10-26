package com.timeflow.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/** TIMEFLOW-FIX-30 Stage 4: which address a request is rate-limited under, and how it can (not) be spoofed. */
class ClientIpResolverTest {

    @Test
    void withNoTrustedProxiesForwardingHeadersAreIgnoredCompletely() {
        ClientIpResolver r = new ClientIpResolver(0);
        assertEquals("203.0.113.9", r.resolve("203.0.113.9", List.of("1.2.3.4")));
        assertEquals("203.0.113.9", r.resolve("203.0.113.9", List.of("1.2.3.4, 5.6.7.8")));
        assertEquals("203.0.113.9", r.resolve("203.0.113.9", List.of()));
    }

    @Test
    void oneTrustedProxyUsesTheLastEntryNotAnythingTheClientPutBeforeIt() {
        ClientIpResolver r = new ClientIpResolver(1);
        // The proxy appended the real peer (198.51.100.7); "9.9.9.9" was forged by the client.
        assertEquals("198.51.100.7", r.resolve("10.0.0.1", List.of("9.9.9.9, 198.51.100.7")));
        assertEquals("198.51.100.7", r.resolve("10.0.0.1", List.of("198.51.100.7")));
    }

    @Test
    void twoTrustedProxiesUseTheSecondEntryFromTheRight() {
        ClientIpResolver r = new ClientIpResolver(2);
        // client, proxy1 (appended by proxy2)
        assertEquals("198.51.100.7", r.resolve("10.0.0.2", List.of("198.51.100.7, 172.16.0.5")));
        // a forged leading entry changes nothing
        assertEquals("198.51.100.7", r.resolve("10.0.0.2", List.of("6.6.6.6, 198.51.100.7, 172.16.0.5")));
    }

    @Test
    void threeTrustedProxiesMatchTheObservedRenderChain() {
        // client, Cloudflare edge, Render internal hop
        ClientIpResolver r = new ClientIpResolver(3);
        assertEquals("81.97.145.24", r.resolve("10.226.90.66", List.of("81.97.145.24, 172.71.195.123, 10.226.90.65")));
        assertEquals("81.97.145.24", r.resolve("10.226.90.66", List.of("1.1.1.1, 81.97.145.24, 172.71.195.123, 10.226.90.65")));
    }

    @Test
    void multipleHeaderLinesAreTreatedAsOneChainInOrder() {
        ClientIpResolver r = new ClientIpResolver(1);
        assertEquals("198.51.100.7", r.resolve("10.0.0.1", List.of("9.9.9.9", "198.51.100.7")));
    }

    @Test
    void shorterChainThanTrustedProxiesFallsBackToThePeerAddress() {
        ClientIpResolver r = new ClientIpResolver(2);
        // Request did not come through the expected proxies (e.g. hit the app directly with a forged header).
        assertEquals("203.0.113.9", r.resolve("203.0.113.9", List.of("1.2.3.4")));
        assertEquals("203.0.113.9", r.resolve("203.0.113.9", List.of()));
    }

    @Test
    void garbageInTheTrustedPositionFallsBackToThePeerAddress() {
        ClientIpResolver r = new ClientIpResolver(1);
        assertEquals("10.0.0.1", r.resolve("10.0.0.1", List.of("not-an-ip")));
        assertEquals("10.0.0.1", r.resolve("10.0.0.1", List.of("evil.example.com")));
    }

    @Test
    void ipv4IsCanonicalisedSoLeadingZerosCannotCreateNewKeys() {
        assertEquals("1.2.3.4", ClientIpResolver.normalize("1.2.3.04"));
        assertEquals("1.2.3.4", ClientIpResolver.normalize(" 001.002.003.004 "));
        assertEquals("1.2.3.4", ClientIpResolver.normalize("1.2.3.4:5678"));
    }

    @Test
    void invalidAddressesAreRejectedWithoutAnyLookup() {
        assertNull(ClientIpResolver.normalize(null));
        assertNull(ClientIpResolver.normalize(""));
        assertNull(ClientIpResolver.normalize("256.1.1.1"));
        assertNull(ClientIpResolver.normalize("1.2.3"));
        assertNull(ClientIpResolver.normalize("1.2.3.4.5"));
        assertNull(ClientIpResolver.normalize("localhost"));
        assertNull(ClientIpResolver.normalize("deadbeef"));
        assertNull(ClientIpResolver.normalize("example.com:443"));
        assertNull(ClientIpResolver.normalize("::zz"));
        assertNull(ClientIpResolver.normalize("1".repeat(100)));
    }

    @Test
    void ipv6IsKeyedByItsSlash64SoOneSubscriberCannotRotateAddresses() {
        String a = ClientIpResolver.normalize("2001:db8:1:2:aaaa:bbbb:cccc:dddd");
        String b = ClientIpResolver.normalize("2001:0db8:0001:0002:1111:2222:3333:4444");
        assertEquals("2001:db8:1:2::/64", a);
        assertEquals(a, b);
        assertEquals("2001:db8:1:3::/64", ClientIpResolver.normalize("[2001:db8:1:3::1]:443"));
        assertEquals("fe80:0:0:0::/64", ClientIpResolver.normalize("fe80::1%eth0"));
    }

    @Test
    void ipv4MappedIpv6IsTreatedAsTheIpv4Address() {
        assertEquals("203.0.113.9", ClientIpResolver.normalize("::ffff:203.0.113.9"));
    }

    @Test
    void peerThatIsNotAnIpLiteralMapsToTheSharedUnknownKeyRatherThanFailing() {
        assertEquals(ClientIpResolver.UNKNOWN, new ClientIpResolver(0).resolve("garbage", List.of()));
    }

    @Test
    void hopCountIsValidated() {
        assertThrows(IllegalArgumentException.class, () -> new ClientIpResolver(-1));
        assertThrows(IllegalArgumentException.class, () -> new ClientIpResolver(11));
    }
}
