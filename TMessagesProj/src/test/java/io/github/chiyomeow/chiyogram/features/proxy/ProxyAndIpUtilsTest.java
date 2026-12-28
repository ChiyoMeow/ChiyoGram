package io.github.chiyomeow.chiyogram.features.proxy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.network.IpAddressUtils;

/**
 * Pure-JVM tests for {@link IpAddressUtils}, {@link ProxyImporter} strict URI/address/port/secret
 * validation, and {@link ProxyNetworkMonitor.PolicyController} VPN lifecycle & manual-intent preservation.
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
    public void proxyImporterExtractsValidPlaintextAndBase64ProxyLinks() {
        String plain = "note tg://proxy?server=1.2.3.4&port=443&secret=aa\n"
                + "https://t.me/socks?server=5.6.7.8&port=1080&user=u1&pass=p1 ignore-me";
        List<String> direct = ProxyImporter.extractProxyLinks(plain);
        assertEquals(Arrays.asList(
                "tg://proxy?server=1.2.3.4&port=443&secret=aa",
                "https://t.me/socks?server=5.6.7.8&port=1080&user=u1&pass=p1"
        ), direct);

        ProxyImporter.ParsedProxyLink mtproto = ProxyImporter.parseAndValidateProxyLink(direct.get(0));
        assertTrue(mtproto.mtproto());
        assertEquals("1.2.3.4", mtproto.server());
        assertEquals(443, mtproto.port());
        assertEquals("aa", mtproto.secret());

        ProxyImporter.ParsedProxyLink socks = ProxyImporter.parseAndValidateProxyLink(direct.get(1));
        assertFalse(socks.mtproto());
        assertEquals("5.6.7.8", socks.server());
        assertEquals(1080, socks.port());
        assertEquals("u1", socks.user());
        assertEquals("p1", socks.password());

        String unpaddedBase64 = Base64.getEncoder().withoutPadding().encodeToString(
                "tg://socks?server=[2001:db8::1]&port=1080\nhttps://t.me/proxy?server=proxy.example.com&port=443&secret=bb"
                        .getBytes(StandardCharsets.UTF_8)
        );
        List<String> decoded = ProxyImporter.extractProxyLinks(unpaddedBase64);
        assertEquals(Arrays.asList(
                "tg://socks?server=[2001:db8::1]&port=1080",
                "https://t.me/proxy?server=proxy.example.com&port=443&secret=bb"
        ), decoded);
    }

    @Test
    public void proxyImporterRejectsMalformedHostsPortsMissingSecretsAndPrefixSpoofs() {
        assertTrue(ProxyImporter.extractProxyLinks(null).isEmpty());
        assertTrue(ProxyImporter.extractProxyLinks("   ").isEmpty());
        assertTrue(ProxyImporter.extractProxyLinks("https://example.com/not-a-proxy").isEmpty());
        assertTrue(ProxyImporter.extractProxyLinks("!!!not-base64!!!").isEmpty());

        String[] invalidLinks = {
                "tg://proxy",
                "tg://proxyevil.com?server=1.2.3.4&port=443&secret=aa",
                "https://t.me/proxyevil?server=1.2.3.4&port=443&secret=aa",
                "tg://proxy?server=&port=443&secret=aa",
                "tg://proxy?server=1.2.3.4&port=0&secret=aa",
                "tg://proxy?server=1.2.3.4&port=65536&secret=aa",
                "tg://proxy?server=1.2.3.4&port=-1&secret=aa",
                "tg://proxy?server=1.2.3.4&port=abc&secret=aa",
                "tg://proxy?server=1.2.3.4&port=443", // MTProto missing secret
                "tg://socks?server=bad/host&port=1080",
                "tg://socks?server=..bad&port=1080",
                "tg://socks?server=[unclosed&port=1080"
        };
        for (String bad : invalidLinks) {
            assertFalse("Invalid link must be rejected: " + bad, ProxyImporter.isSupportedProxyLink(bad));
            assertNull("tryParse must return null for: " + bad, ProxyImporter.tryParseProxyLink(bad));
        }

        assertNotNull(ProxyImporter.tryParseProxyLink("tg://socks?server=127.0.0.1&port=1"));
        assertNotNull(ProxyImporter.tryParseProxyLink("tg://socks?server=127.0.0.1&port=65535"));
    }

    @Test
    public void vpnPolicyControllerRespectsManualProxyOffAndUnregistersWhenDisabled() {
        FakeProxyHost host = new FakeProxyHost(false, true);
        ProxyNetworkMonitor.PolicyController controller = new ProxyNetworkMonitor.PolicyController();

        // User manually turned proxy OFF: VPN connects and disconnects -> proxy MUST stay OFF.
        assertTrue(controller.onVpnStateChanged(true, true, host));
        assertFalse(host.proxyEnabled);
        assertFalse(controller.isPausedByMonitor());
        assertTrue(controller.onVpnStateChanged(false, true, host));
        assertFalse("Manually disabled proxy must never be auto-enabled when VPN disconnects", host.proxyEnabled);
        assertEquals(0, host.notifyCount);

        // User enables proxy: VPN connects -> pauses proxy; VPN disconnects -> restores proxy.
        host.proxyEnabled = true;
        assertTrue(controller.onVpnStateChanged(true, true, host));
        assertFalse(host.proxyEnabled);
        assertTrue(controller.isPausedByMonitor());
        assertEquals(1, host.notifyCount);

        assertTrue(controller.onVpnStateChanged(false, true, host));
        assertTrue(host.proxyEnabled);
        assertFalse(controller.isPausedByMonitor());
        assertEquals(2, host.notifyCount);

        // Feature setting disabled while VPN is active -> requests unregister and never mutates proxy later.
        assertTrue(controller.onVpnStateChanged(true, true, host));
        assertFalse(host.proxyEnabled);
        assertTrue(controller.isPausedByMonitor());

        assertFalse("Disabling feature must signal callback unregistration",
                controller.onVpnStateChanged(false, false, host));
        assertFalse("Proxy must not be toggled after feature is disabled", host.proxyEnabled);
        assertFalse(controller.isPausedByMonitor());
    }

    private static final class FakeProxyHost implements ProxyNetworkMonitor.ProxyHost {
        boolean proxyEnabled;
        boolean hasProxy;
        int notifyCount = 0;

        FakeProxyHost(boolean proxyEnabled, boolean hasProxy) {
            this.proxyEnabled = proxyEnabled;
            this.hasProxy = hasProxy;
        }

        @Override
        public boolean isProxyEnabled() {
            return proxyEnabled;
        }

        @Override
        public boolean hasCurrentProxy() {
            return hasProxy;
        }

        @Override
        public void setProxyEnabled(boolean enabled) {
            this.proxyEnabled = enabled;
        }

        @Override
        public void notifyProxySettingsChanged() {
            notifyCount++;
        }
    }
}
