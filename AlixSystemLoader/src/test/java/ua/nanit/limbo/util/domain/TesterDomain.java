package ua.nanit.limbo.util.domain;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Map;

public class TesterDomain {

    @Test
    public void localhost() {
        var h = DomainUtils.extractHost("0");
        Assertions.assertNotEquals(DomainUtils.INVALID_HOST, h);
    }

    @Test
    public void testDomain() {
        var h = DomainUtils.extractHost("_dc-srv.357cbb5e83a._minecraft._tcp.pixelfox.pl.");
        Assertions.assertEquals("_dc-srv.357cbb5e83a._minecraft._tcp.pixelfox.pl", h);
    }

    @Test
    public void test26_4OriginalAddressAndQueryParsing() {
        var parsed = DomainUtils.parseHost("node1.backend.net?_id=steve&dup=1&flag&dup=2&_o=play.example.com%3A25565");
        Assertions.assertTrue(parsed.isValid());
        Assertions.assertEquals("node1.backend.net", parsed.actualHost());
        Assertions.assertTrue(parsed.hasOriginal());
        Assertions.assertEquals("play.example.com", parsed.originalHost());
        Assertions.assertEquals(25565, parsed.originalPort());
        Assertions.assertEquals("play.example.com", parsed.transferHost());
        Assertions.assertEquals(Map.of("_id", "steve", "dup", "2", "flag", ""), parsed.properties());
    }

    @Test
    public void testFirstQuestionMarkAndNullByteOrder() {
        // Forge/Bungee null-byte payload after query
        var withNullAfterQuery = DomainUtils.parseHost("node1.example.com?_o=play.example.com%3A25577\u0000FML3\u0000");
        Assertions.assertEquals("node1.example.com", withNullAfterQuery.actualHost());
        Assertions.assertEquals("play.example.com", withNullAfterQuery.originalHost());
        Assertions.assertEquals(25577, withNullAfterQuery.originalPort());

        // Null-byte payload before '?' must not throw StringIndexOutOfBoundsException
        var withNullBeforeQuery = DomainUtils.parseHost("play.example.com\u00001.2.3.4\u0000uuid?foo=bar");
        Assertions.assertEquals("play.example.com", withNullBeforeQuery.actualHost());
        Assertions.assertFalse(withNullBeforeQuery.hasOriginal());

        // Split on FIRST '?'
        var multiQm = DomainUtils.parseHost("play.example.com?k=a?b&_o=orig.example.com%3A25566");
        Assertions.assertEquals("play.example.com", multiQm.actualHost());
        Assertions.assertEquals("a?b", multiQm.properties().get("k"));
        Assertions.assertEquals("orig.example.com", multiQm.originalHost());
        Assertions.assertEquals(25566, multiQm.originalPort());
    }

    @Test
    public void testIpv6AndMalformedInputs() {
        var ipv6WithOrig = DomainUtils.parseHost("[2001:db8::2].?_o=%5B2001%3Adb8%3A%3A1%5D%3A25565");
        Assertions.assertTrue(ipv6WithOrig.isValid());
        Assertions.assertEquals("[2001:db8::2]", ipv6WithOrig.actualHost());
        Assertions.assertEquals("[2001:db8::1]", ipv6WithOrig.originalHost());
        Assertions.assertEquals(25565, ipv6WithOrig.originalPort());

        var bareIpv6 = DomainUtils.parseHost("2001:db8::1");
        Assertions.assertTrue(bareIpv6.isValid());
        Assertions.assertEquals("2001:db8::1", bareIpv6.actualHost());

        // Invalid _o falls back to actualHost without crashing
        var badOrig = DomainUtils.parseHost("play.example.com?_o=bad!!host:99999&token=abc");
        Assertions.assertEquals("play.example.com", badOrig.actualHost());
        Assertions.assertFalse(badOrig.hasOriginal());
        Assertions.assertEquals("play.example.com", badOrig.transferHost());
        Assertions.assertEquals(Map.of("token", "abc"), badOrig.properties());

        // Empty/dot/leading-query edge cases must not throw
        Assertions.assertEquals(DomainUtils.INVALID_HOST, DomainUtils.extractHost("?_o=a:25565"));
        Assertions.assertEquals(DomainUtils.INVALID_HOST, DomainUtils.extractHost("."));
        Assertions.assertEquals(DomainUtils.INVALID_HOST, DomainUtils.extractHost("\0abc"));
    }
}
