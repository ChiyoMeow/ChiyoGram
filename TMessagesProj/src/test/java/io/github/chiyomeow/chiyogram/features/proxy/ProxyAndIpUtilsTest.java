package io.github.chiyomeow.chiyogram.features.proxy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.network.IpAddressUtils;

/**
 * Pure-JVM tests for {@link IpAddressUtils} and {@link ProxyImporter}.
 */
public class ProxyAndIpUtilsTest {

    @Test
    public void ipv6DetectionHandlesBracketedCompressedFullAndRejectsIpv4() {
        assertTrue(IpAddressUtils.isIpv6Address("::1"));
        assertTrue(IpAddressUtils.isIpv6Address("[::1]"));
        assertTrue(IpAddressUtils.isIpv6Address("2606:4700:4700::1111"));
        assertTrue(IpAddressUtils.isIpv6Address("[2001:4860:4860::8888]"));
        assertTrue(IpAddressUtils.isIpv6Address("2001:0db8:85a3:0000:0000:8a2e:0370:7334"));

        assertFalse(IpAddressUtils.isIpv6Address(null));
        assertFalse(IpAddressUtils.isIpv6Address(""));
        assertFalse(IpAddressUtils.isIpv6Address("127.0.0.1"));
        assertFalse(IpAddressUtils.isIpv6Address("example.com"));
        assertFalse(IpAddressUtils.isIpv6Address("[unclosed"));
    }

    @Test
    public void proxyImporterExtractsPlaintextAndBase64ProxyLinks() {
        String plain = "note tg://proxy?server=1.2.3.4&port=443&secret=aa\n"
                + "https://t.me/socks?server=5.6.7.8&port=1080 ignore-me";
        List<String> direct = ProxyImporter.extractProxyLinks(plain);
        assertEquals(Arrays.asList(
                "tg://proxy?server=1.2.3.4&port=443&secret=aa",
                "https://t.me/socks?server=5.6.7.8&port=1080"
        ), direct);

        String unpaddedBase64 = Base64.getEncoder().withoutPadding().encodeToString(
                "tg://socks?server=9.9.9.9&port=1080\nhttps://t.me/proxy?server=8.8.8.8&port=443&secret=bb"
                        .getBytes(StandardCharsets.UTF_8)
        );
        List<String> decoded = ProxyImporter.extractProxyLinks(unpaddedBase64);
        assertEquals(Arrays.asList(
                "tg://socks?server=9.9.9.9&port=1080",
                "https://t.me/proxy?server=8.8.8.8&port=443&secret=bb"
        ), decoded);
    }

    @Test
    public void proxyImporterReturnsEmptyForInvalidOrNonProxyClipboardText() {
        assertTrue(ProxyImporter.extractProxyLinks(null).isEmpty());
        assertTrue(ProxyImporter.extractProxyLinks("   ").isEmpty());
        assertTrue(ProxyImporter.extractProxyLinks("https://example.com/not-a-proxy").isEmpty());
        assertTrue(ProxyImporter.extractProxyLinks("!!!not-base64!!!").isEmpty());
    }
}
