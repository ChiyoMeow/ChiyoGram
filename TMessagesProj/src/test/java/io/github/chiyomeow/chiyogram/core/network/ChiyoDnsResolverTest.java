package io.github.chiyomeow.chiyogram.core.network;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.CNAMERecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Flags;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.Rcode;
import org.xbill.DNS.Record;
import org.xbill.DNS.Section;
import org.xbill.DNS.TXTRecord;
import org.xbill.DNS.Type;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

/**
 * Pure-JVM tests for {@link NetworkConfig} and {@link ChiyoDnsResolver} covering provider racing,
 * loser cancellation, cache hit reuse, timeout fallback, CNAME loop termination, and strict
 * privacy log redaction.
 */
public class ChiyoDnsResolverTest {

    private static final MediaType DNS_TYPE = MediaType.get("application/dns-message");

    private ConfigStores.InMemoryConfigStore mainStore;
    private ExecutorService executor;
    private CopyOnWriteArrayList<String> capturedLogs;
    private ChiyoDnsResolver.LogSink capturingSink;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> mainStore);
        ConfigRegistry.clearForTesting();
        NetworkConfig.registerAll();

        executor = Executors.newCachedThreadPool();
        capturedLogs = new CopyOnWriteArrayList<>();
        capturingSink = new ChiyoDnsResolver.LogSink() {
            @Override
            public void d(String message) {
                capturedLogs.add(message);
            }

            @Override
            public void w(String message) {
                capturedLogs.add(message);
            }

            @Override
            public void e(String message) {
                capturedLogs.add(message);
            }
        };
    }

    @After
    public void tearDown() {
        executor.shutdownNow();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void customDohValidationAcceptsOnlyHttpsAndFallsBackToDefaults() {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        NetworkConfig.CUSTOM_DOH.set("http://insecure.example/dns, not-a-url, https://dns.secret.example/token-xyz/dns-query");

        List<String> valid = NetworkConfig.parseValidCustomDohUrls(NetworkConfig.CUSTOM_DOH.get());
        assertEquals(Collections.singletonList("https://dns.secret.example/token-xyz/dns-query"), valid);

        NetworkConfig.CUSTOM_DOH.set("http://plain.example/dns-query");
        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                new OkHttpClient(), executor, 1_000L, () -> false, d -> Collections.emptyList(), capturingSink);
        assertEquals(ChiyoDnsResolver.DEFAULT_DOH_PROVIDERS, resolver.resolveActiveProviders());
    }

    @Test
    public void raceCancelsSlowProviderCachesResultAndRedactsAllSensitiveLogs() throws Exception {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        String fastUrl = "https://fast.private-doh.test/secret-token-1/dns-query";
        String slowUrl = "https://slow.private-doh.test/secret-token-2/dns-query";
        NetworkConfig.CUSTOM_DOH.set(fastUrl + ", " + slowUrl);

        String targetDomain = "chat-secret.example.org";
        String resolvedIp = "203.0.113.42";
        AtomicInteger networkHits = new AtomicInteger(0);
        CountDownLatch slowStarted = new CountDownLatch(1);
        AtomicBoolean slowObservedCancel = new AtomicBoolean(false);
        CountDownLatch slowFinished = new CountDownLatch(1);

        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    String url = req.url().toString();
                    networkHits.incrementAndGet();
                    if (url.equals(slowUrl)) {
                        slowStarted.countDown();
                        try {
                            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                            while (System.nanoTime() < deadline) {
                                if (chain.call().isCanceled()) {
                                    slowObservedCancel.set(true);
                                    throw new IOException("Canceled");
                                }
                                Thread.sleep(15);
                            }
                        } catch (InterruptedException e) {
                            slowObservedCancel.set(true);
                            throw new IOException("Interrupted");
                        } finally {
                            slowFinished.countDown();
                        }
                    }
                    // Wait briefly so slow call is registered before winner cancels it.
                    try {
                        slowStarted.await(500, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    byte[] queryBytes = readRequestBytes(req);
                    byte[] answerBytes = buildAResponse(queryBytes, targetDomain, resolvedIp);
                    return buildOkResponse(req, answerBytes);
                })
                .build();

        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                mockClient, executor, 2_000L, () -> false, d -> Collections.emptyList(), capturingSink);
        resolver.setNetworkCapabilitiesForTesting(true, false, false, ChiyoDnsResolver.USE_IPV4_ONLY);

        List<InetAddress> first = resolver.resolve(targetDomain, false);
        assertEquals(1, first.size());
        assertEquals(resolvedIp, first.get(0).getHostAddress());

        assertTrue("Slow call should finish promptly after cancellation", slowFinished.await(2, TimeUnit.SECONDS));
        assertTrue("Slow loser call must be cancelled once winner resolves", slowObservedCancel.get());

        // Second lookup must hit in-memory DNS cache without issuing more HTTP calls.
        int hitsAfterFirst = networkHits.get();
        List<InetAddress> cached = resolver.resolve(targetDomain, false);
        assertEquals(1, cached.size());
        assertEquals(resolvedIp, cached.get(0).getHostAddress());
        assertEquals(hitsAfterFirst, networkHits.get());

        // Strict privacy assertion: zero domain, zero IP, zero custom DoH URL / token in logs!
        assertFalse(capturedLogs.isEmpty());
        for (String line : capturedLogs) {
            assertFalse("Domain leaked to log: " + line, line.contains(targetDomain));
            assertFalse("Resolved IP leaked to log: " + line, line.contains(resolvedIp));
            assertFalse("Custom DoH URL leaked to log: " + line, line.contains("private-doh.test"));
            assertFalse("Custom DoH token leaked to log: " + line, line.contains("secret-token"));
        }
    }

    @Test
    public void timeoutCancelsCallsAndFallsBackToSystemDns() throws Exception {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        NetworkConfig.CUSTOM_DOH.set("https://hang.doh.test/dns-query");

        // Pre-warm dnsjava Name/Message initialization so cold-JVM classloading does not consume
        // the resolver timeout budget before the OkHttp interceptor is entered.
        Message.newQuery(Record.newRecord(Name.fromString("warmup.example."), Type.A, DClass.IN)).toWire();

        AtomicBoolean callCancelled = new AtomicBoolean(false);
        CountDownLatch finished = new CountDownLatch(1);
        OkHttpClient hangingClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    try {
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                        while (System.nanoTime() < deadline) {
                            if (chain.call().isCanceled()) {
                                callCancelled.set(true);
                                throw new IOException("Timed out");
                            }
                            Thread.sleep(15);
                        }
                        throw new IOException("Never cancelled");
                    } catch (InterruptedException e) {
                        callCancelled.set(true);
                        throw new IOException("Interrupted");
                    } finally {
                        finished.countDown();
                    }
                })
                .build();

        InetAddress fallbackAddr = InetAddress.getByName("198.51.100.7");
        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                hangingClient, executor, 450L, () -> false,
                d -> Collections.singletonList(fallbackAddr), capturingSink);
        resolver.setNetworkCapabilitiesForTesting(true, false, false, ChiyoDnsResolver.USE_IPV4_ONLY);

        List<InetAddress> result = resolver.resolve("fallback.example.org", false);
        assertEquals(Collections.singletonList(fallbackAddr), result);
        assertTrue(finished.await(2, TimeUnit.SECONDS));
        assertTrue(callCancelled.get());
    }

    @Test
    public void txtRecordsResolveCacheAndNeverLeakPayloadOrDomainToLogs() throws Exception {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        NetworkConfig.CUSTOM_DOH.set("https://txt.doh.test/private-path/dns-query");

        String domain = "dc-config.example.net";
        String secretPayload = "PRIVATE_DC_CONFIG_PAYLOAD_98765";
        AtomicInteger hits = new AtomicInteger(0);

        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    hits.incrementAndGet();
                    Request req = chain.request();
                    byte[] queryBytes = readRequestBytes(req);
                    byte[] answerBytes = buildTxtResponse(queryBytes, domain, secretPayload);
                    return buildOkResponse(req, answerBytes);
                })
                .build();

        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                mockClient, executor, 1_000L, () -> false, d -> Collections.emptyList(), capturingSink);

        List<String> first = resolver.resolveTxtRecords(domain);
        assertEquals(Collections.singletonList(secretPayload), first);
        assertEquals(1, hits.get());

        // Cached second call.
        List<String> second = resolver.resolveTxtRecords(domain);
        assertEquals(Collections.singletonList(secretPayload), second);
        assertEquals(1, hits.get());

        for (String line : capturedLogs) {
            assertFalse("TXT domain leaked: " + line, line.contains(domain));
            assertFalse("TXT payload leaked: " + line, line.contains(secretPayload));
            assertFalse("Custom DoH path leaked: " + line, line.contains("private-path"));
        }
    }

    @Test
    public void cnameLoopTerminatesImmediatelyWithBoundedRequestsAndZeroRepeatQueriesOnCache() throws Exception {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        NetworkConfig.CUSTOM_DOH.set("https://cname.doh.test/dns-query");

        AtomicInteger dohRequests = new AtomicInteger(0);
        AtomicInteger systemFallbackCalls = new AtomicInteger(0);
        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    dohRequests.incrementAndGet();
                    Request req = chain.request();
                    Message query = new Message(readRequestBytes(req));
                    Name qname = query.getQuestion().getName();
                    Name target = qname.toString(true).equals("a.loop.test")
                            ? Name.fromString("b.loop.test.")
                            : Name.fromString("a.loop.test.");
                    Message resp = new Message(query.getHeader().getID());
                    resp.getHeader().setFlag(Flags.QR);
                    resp.getHeader().setRcode(Rcode.NOERROR);
                    resp.addRecord(query.getQuestion(), Section.QUESTION);
                    resp.addRecord(new CNAMERecord(qname, DClass.IN, 60, target), Section.ANSWER);
                    return buildOkResponse(req, resp.toWire());
                })
                .build();

        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                mockClient, executor, 1_000L, () -> false,
                d -> {
                    systemFallbackCalls.incrementAndGet();
                    return Collections.emptyList();
                },
                capturingSink);
        resolver.setNetworkCapabilitiesForTesting(true, false, false, ChiyoDnsResolver.USE_IPV4_ONLY);

        List<InetAddress> result = resolver.resolve("a.loop.test", false);
        assertTrue(result.isEmpty());
        assertEquals("2-node CNAME loop must make at most 2 DoH requests (a -> b -> loop detected)",
                2, dohRequests.get());
        assertEquals("System fallback should run once at top-level only", 1, systemFallbackCalls.get());

        // Second call hits cached CNAMEs and detects the loop with ZERO extra DoH requests.
        List<InetAddress> second = resolver.resolve("a.loop.test", false);
        assertTrue(second.isEmpty());
        assertEquals("Cached CNAME loop must trigger zero additional DoH requests", 2, dohRequests.get());

        for (String line : capturedLogs) {
            assertFalse("CNAME domain leaked: " + line, line.contains("loop.test"));
        }
    }

    @Test
    public void cnameChainResolvesAndSharesTotalTimeoutAndLosingProviderDoesNotPolluteCache() throws Exception {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        String fastUrl = "https://fast.chain.test/dns-query";
        String slowUrl = "https://slow.chain.test/dns-query";
        NetworkConfig.CUSTOM_DOH.set(fastUrl + ", " + slowUrl);

        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch slowCancelled = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger(0);

        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    requests.incrementAndGet();
                    Request req = chain.request();
                    Message query = new Message(readRequestBytes(req));
                    String qname = query.getQuestion().getName().toString(true);
                    if (req.url().toString().equals(slowUrl)) {
                        slowStarted.countDown();
                        try {
                            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                            while (System.nanoTime() < end) {
                                if (chain.call().isCanceled()) {
                                    slowCancelled.countDown();
                                    throw new IOException("Canceled");
                                }
                                Thread.sleep(10);
                            }
                        } catch (InterruptedException e) {
                            slowCancelled.countDown();
                            throw new IOException("Interrupted");
                        }
                        // Even if it somehow finished, it would return a wrong IP.
                        return buildOkResponse(req, buildAResponse(readRequestBytes(req), qname, "198.51.100.250"));
                    }
                    if (qname.equals("alias.chain.test")) {
                        try {
                            slowStarted.await(300, TimeUnit.MILLISECONDS);
                        } catch (InterruptedException ignored) {
                        }
                        Message resp = new Message(query.getHeader().getID());
                        resp.getHeader().setFlag(Flags.QR);
                        resp.getHeader().setRcode(Rcode.NOERROR);
                        resp.addRecord(query.getQuestion(), Section.QUESTION);
                        resp.addRecord(new CNAMERecord(query.getQuestion().getName(), DClass.IN, 60,
                                Name.fromString("target.chain.test.")), Section.ANSWER);
                        return buildOkResponse(req, resp.toWire());
                    }
                    return buildOkResponse(req, buildAResponse(readRequestBytes(req), qname, "203.0.113.99"));
                })
                .build();

        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                mockClient, executor, 1_500L, () -> false, d -> Collections.emptyList(), capturingSink);
        resolver.setNetworkCapabilitiesForTesting(true, false, false, ChiyoDnsResolver.USE_IPV4_ONLY);

        List<InetAddress> resolved = resolver.resolve("alias.chain.test", false);
        assertEquals(1, resolved.size());
        assertEquals("203.0.113.99", resolved.get(0).getHostAddress());
        assertTrue(slowCancelled.await(2, TimeUnit.SECONDS));

        // Subsequent query resolves directly from winner-committed cache with zero extra requests.
        int countAfterFirst = requests.get();
        List<InetAddress> cached = resolver.resolve("alias.chain.test", false);
        assertEquals(1, cached.size());
        assertEquals("203.0.113.99", cached.get(0).getHostAddress());
        assertEquals(countAfterFirst, requests.get());
    }

    @Test
    public void multiHopCnameRespectsSharedTotalTimeoutAndCapsConcurrentProviders() throws Exception {
        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        StringBuilder manyProviders = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) manyProviders.append(", ");
            manyProviders.append("https://p").append(i).append(".doh.test/dns-query");
        }
        NetworkConfig.CUSTOM_DOH.set(manyProviders.toString());

        AtomicInteger launched = new AtomicInteger(0);
        OkHttpClient slowChainClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    launched.incrementAndGet();
                    Request req = chain.request();
                    try {
                        Thread.sleep(120);
                    } catch (InterruptedException e) {
                        throw new IOException("Interrupted");
                    }
                    if (chain.call().isCanceled()) {
                        throw new IOException("Canceled");
                    }
                    Message query = new Message(readRequestBytes(req));
                    Name qname = query.getQuestion().getName();
                    int hop = Integer.parseInt(qname.toString(true).replace("hop", "").replace(".slow.test", ""));
                    Message resp = new Message(query.getHeader().getID());
                    resp.getHeader().setFlag(Flags.QR);
                    resp.getHeader().setRcode(Rcode.NOERROR);
                    resp.addRecord(query.getQuestion(), Section.QUESTION);
                    resp.addRecord(new CNAMERecord(qname, DClass.IN, 60,
                            Name.fromString("hop" + (hop + 1) + ".slow.test.")), Section.ANSWER);
                    return buildOkResponse(req, resp.toWire());
                })
                .build();

        // Single hop with 10 providers: must cap concurrent fan-out to MAX_CONCURRENT_PROVIDERS_PER_QUERY (6).
        ChiyoDnsResolver resolver = new ChiyoDnsResolver(
                slowChainClient, executor, 200L, () -> false, d -> Collections.emptyList(), capturingSink);
        resolver.setNetworkCapabilitiesForTesting(true, false, false, ChiyoDnsResolver.USE_IPV4_ONLY);

        long startMs = System.nanoTime();
        List<InetAddress> res = resolver.resolve("hop0.slow.test", false);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startMs);

        assertTrue(res.isEmpty());
        assertTrue("Total resolution must stay bounded by shared deadline (elapsed=" + elapsedMs + "ms)",
                elapsedMs < 800L);
        assertTrue("Provider fan-out must be bounded per hop (launched=" + launched.get() + ")",
                launched.get() <= ChiyoDnsResolver.MAX_CONCURRENT_PROVIDERS_PER_QUERY * 2);
    }

    private static byte[] readRequestBytes(Request request) throws IOException {
        Buffer buffer = new Buffer();
        if (request.body() != null) {
            request.body().writeTo(buffer);
        }
        return buffer.readByteArray();
    }

    private static byte[] buildAResponse(byte[] queryWire, String domain, String ip) throws IOException {
        Message query = new Message(queryWire);
        Message response = new Message(query.getHeader().getID());
        response.getHeader().setFlag(Flags.QR);
        response.getHeader().setRcode(Rcode.NOERROR);
        Record question = query.getQuestion();
        response.addRecord(question, Section.QUESTION);
        response.addRecord(
                new ARecord(Name.fromString(domain + "."), DClass.IN, 60, InetAddress.getByName(ip)),
                Section.ANSWER
        );
        return response.toWire();
    }

    private static byte[] buildTxtResponse(byte[] queryWire, String domain, String payload) throws IOException {
        Message query = new Message(queryWire);
        Message response = new Message(query.getHeader().getID());
        response.getHeader().setFlag(Flags.QR);
        response.getHeader().setRcode(Rcode.NOERROR);
        Record question = query.getQuestion();
        response.addRecord(question, Section.QUESTION);
        response.addRecord(
                new TXTRecord(Name.fromString(domain + "."), DClass.IN, 60, payload),
                Section.ANSWER
        );
        return response.toWire();
    }

    private static Response buildOkResponse(Request req, byte[] wireResponse) {
        return new Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(ResponseBody.create(wireResponse, DNS_TYPE))
                .build();
    }
}
