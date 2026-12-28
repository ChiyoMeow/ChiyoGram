package io.github.chiyomeow.chiyogram.core.network;

import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.xbill.DNS.AAAARecord;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.Cache;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.RRset;
import org.xbill.DNS.Rcode;
import org.xbill.DNS.Record;
import org.xbill.DNS.SetResponse;
import org.xbill.DNS.TXTRecord;
import org.xbill.DNS.Type;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Pure-Java DNS-over-HTTPS (RFC 8484) resolver with in-memory DNS caching, concurrent provider
 * racing with immediate loser cancellation, CNAME loop protection, and strict privacy log
 * redaction (never logs queried domains, resolved IPs, custom DoH URLs, CNAME targets, or TXT
 * payloads). Replaces legacy Kotlin coroutine {@code DnsFactory.kt}.
 */
public final class ChiyoDnsResolver {

    public static final int USE_IPV4_ONLY = 0;
    public static final int USE_IPV6_ONLY = 1;
    public static final int USE_IPV4_IPV6_RANDOM = 2;

    private static final int MAX_CNAME_DEPTH = 8;
    private static final long DEFAULT_QUERY_TIMEOUT_MS = 5_000L;
    private static final MediaType DNS_MESSAGE_MEDIA_TYPE = MediaType.get("application/dns-message");

    public static final List<String> DEFAULT_DOH_PROVIDERS = Collections.unmodifiableList(Arrays.asList(
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://8.8.8.8/dns-query",
            "https://8.8.4.4/dns-query",
            "https://[2606:4700:4700::1001]/dns-query",
            "https://[2001:4860:4860::8844]/dns-query"
    ));

    public interface LogSink {
        void d(String message);

        void w(String message);

        void e(String message);
    }

    private static final LogSink DEFAULT_LOG_SINK = new LogSink() {
        @Override
        public void d(String message) {
            FileLog.d(message);
        }

        @Override
        public void w(String message) {
            FileLog.w(message);
        }

        @Override
        public void e(String message) {
            FileLog.e(message);
        }
    };

    private static volatile ChiyoDnsResolver defaultInstance;

    private final OkHttpClient httpClient;
    private final ExecutorService executor;
    private final Cache cache;
    private final long queryTimeoutMs;
    private final BooleanSupplier forceIpv6Supplier;
    private final Function<String, List<InetAddress>> systemDnsFallback;
    private final LogSink logSink;

    private volatile int ipStrategy = -1;
    private volatile boolean hasIPv4 = false;
    private volatile boolean hasStrangeIPv4 = false;
    private volatile boolean hasIPv6 = false;

    public ChiyoDnsResolver(
            OkHttpClient httpClient,
            ExecutorService executor,
            long queryTimeoutMs,
            BooleanSupplier forceIpv6Supplier,
            Function<String, List<InetAddress>> systemDnsFallback,
            LogSink logSink
    ) {
        this.httpClient = httpClient;
        this.executor = executor;
        this.cache = new Cache();
        this.queryTimeoutMs = queryTimeoutMs > 0 ? queryTimeoutMs : DEFAULT_QUERY_TIMEOUT_MS;
        this.forceIpv6Supplier = forceIpv6Supplier;
        this.systemDnsFallback = systemDnsFallback;
        this.logSink = logSink != null ? logSink : DEFAULT_LOG_SINK;
    }

    public static ChiyoDnsResolver getDefault() {
        ChiyoDnsResolver local = defaultInstance;
        if (local == null) {
            synchronized (ChiyoDnsResolver.class) {
                local = defaultInstance;
                if (local == null) {
                    OkHttpClient client = new OkHttpClient.Builder()
                            .callTimeout(10, TimeUnit.SECONDS)
                            .build();
                    ExecutorService pool = Executors.newCachedThreadPool(r -> {
                        Thread t = new Thread(r, "ChiyoDnsResolver");
                        t.setDaemon(true);
                        return t;
                    });
                    local = new ChiyoDnsResolver(
                            client,
                            pool,
                            DEFAULT_QUERY_TIMEOUT_MS,
                            () -> {
                                try {
                                    return ConnectionsManager.getInstance(UserConfig.selectedAccount).getForceTryIPv6();
                                } catch (Throwable ignored) {
                                    return false;
                                }
                            },
                            ChiyoDnsResolver::defaultSystemLookup,
                            DEFAULT_LOG_SINK
                    );
                    defaultInstance = local;
                }
            }
        }
        return local;
    }

    public static List<InetAddress> lookup(String domain) {
        return getDefault().resolve(domain, false);
    }

    public static List<InetAddress> lookup(String domain, boolean fallback) {
        return getDefault().resolve(domain, fallback);
    }

    public static List<String> getTxtRecords(String domain) {
        return getDefault().resolveTxtRecords(domain);
    }

    public List<String> resolveActiveProviders() {
        if (NetworkConfig.DNS_TYPE.get() != NetworkConfig.DNS_TYPE_CUSTOM_DOH) {
            return DEFAULT_DOH_PROVIDERS;
        }
        List<String> custom = NetworkConfig.parseValidCustomDohUrls(NetworkConfig.CUSTOM_DOH.get());
        return custom.isEmpty() ? DEFAULT_DOH_PROVIDERS : custom;
    }

    public void setNetworkCapabilitiesForTesting(boolean ipv4, boolean ipv6, boolean strangeIpv4, int strategy) {
        this.hasIPv4 = ipv4;
        this.hasIPv6 = ipv6;
        this.hasStrangeIPv4 = strangeIpv4;
        this.ipStrategy = strategy;
    }

    public void clearCache() {
        cache.clearCache();
    }

    public List<InetAddress> resolve(String domain, boolean fallback) {
        return resolveInternal(domain, fallback, 0);
    }

    private List<InetAddress> resolveInternal(String domain, boolean fallback, int cnameDepth) {
        if (domain == null || domain.trim().isEmpty()) {
            return Collections.emptyList();
        }
        if (cnameDepth > MAX_CNAME_DEPTH) {
            logSink.w("DoH CNAME recursion depth limit reached");
            return Collections.emptyList();
        }

        if (NetworkConfig.DNS_TYPE.get() != NetworkConfig.DNS_TYPE_SYSTEM) {
            try {
                int type = getDnsQueryType(fallback);
                int dc = DClass.IN;
                Name name = new Name(domain, Name.root);

                SetResponse cachedSr = cache.lookupRecords(name, type, dc);
                List<InetAddress> cachedResult = setResponseToAddresses(cachedSr, domain, fallback, cnameDepth);
                if (cachedResult != null) {
                    logSink.d("DoH cache hit (type=" + Type.string(type) + ", count=" + cachedResult.size() + ")");
                    return cachedResult;
                }

                byte[] wireQuery = Message.newQuery(Record.newRecord(name, type, dc)).toWire();
                List<String> providers = resolveActiveProviders();
                logSink.d("DoH query started (type=" + Type.string(type)
                        + ", providers=" + providers.size() + ", fallback=" + fallback + ")");

                List<InetAddress> dohResult = raceProviders(
                        providers,
                        wireQuery,
                        resultMessage -> setResponseToAddresses(
                                cache.addMessage(resultMessage), domain, fallback, cnameDepth)
                );
                if (dohResult != null) {
                    return dohResult;
                }
                logSink.w("All DoH providers failed or timed out; falling back to system DNS");
            } catch (Exception e) {
                logSink.e("DoH lookup setup failed: " + e.getClass().getSimpleName());
            }
        }

        try {
            List<InetAddress> addresses = systemDnsFallback.apply(domain);
            if (addresses != null && !addresses.isEmpty()) {
                logSink.d("System DNS lookup succeeded (count=" + addresses.size() + ")");
                return addresses;
            }
        } catch (Exception e) {
            logSink.e("System DNS lookup failed: " + e.getClass().getSimpleName());
        }

        logSink.e("All DNS resolution methods failed");
        return Collections.emptyList();
    }

    public List<String> resolveTxtRecords(String domain) {
        if (domain == null || domain.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            int type = Type.TXT;
            int dc = DClass.IN;
            Name name = new Name(domain, Name.root);

            List<String> cachedResult = setResponseToTxtRecords(cache.lookupRecords(name, type, dc));
            if (cachedResult != null) {
                logSink.d("DoH TXT cache hit (count=" + cachedResult.size() + ")");
                return cachedResult;
            }

            byte[] wireQuery = Message.newQuery(Record.newRecord(name, type, dc)).toWire();
            List<String> providers = resolveActiveProviders();
            logSink.d("DoH TXT query started (providers=" + providers.size() + ")");

            List<String> result = raceProviders(
                    providers,
                    wireQuery,
                    resultMessage -> setResponseToTxtRecords(cache.addMessage(resultMessage))
            );
            if (result != null) {
                return result;
            }
            logSink.w("All DoH TXT providers failed or timed out");
        } catch (Exception e) {
            logSink.e("DoH TXT lookup setup failed: " + e.getClass().getSimpleName());
        }
        return Collections.emptyList();
    }

    @Nullable
    private <T> List<T> raceProviders(
            List<String> providers,
            byte[] wireQuery,
            Function<Message, List<T>> responseExtractor
    ) {
        if (providers == null || providers.isEmpty()) {
            return null;
        }
        CompletableFuture<List<T>> future = new CompletableFuture<>();
        AtomicInteger completedCount = new AtomicInteger(0);
        AtomicReference<List<T>> winner = new AtomicReference<>(null);
        CopyOnWriteArrayList<Call> calls = new CopyOnWriteArrayList<>();
        int totalProviders = providers.size();

        for (int i = 0; i < totalProviders; i++) {
            final int providerIdx = i;
            final String providerUrl = providers.get(i);
            executor.execute(() -> {
                if (future.isDone()) {
                    return;
                }
                Request request = new Request.Builder()
                        .url(providerUrl)
                        .header("accept", "application/dns-message")
                        .post(RequestBody.create(wireQuery, DNS_MESSAGE_MEDIA_TYPE))
                        .build();
                Call call = httpClient.newCall(request);
                calls.add(call);
                if (future.isDone()) {
                    call.cancel();
                    return;
                }
                try (Response response = call.execute()) {
                    if (!response.isSuccessful()) {
                        logSink.d("DoH provider #" + providerIdx + " failed: HTTP " + response.code());
                        return;
                    }
                    ResponseBody body = response.body();
                    if (body == null) {
                        logSink.d("DoH provider #" + providerIdx + " returned empty body");
                        return;
                    }
                    byte[] responseBytes = body.bytes();
                    Message resultMessage = new Message(responseBytes);
                    int rcode = resultMessage.getHeader().getRcode();
                    if (rcode != Rcode.NOERROR && rcode != Rcode.NXDOMAIN && rcode != Rcode.NXRRSET) {
                        logSink.d("DoH provider #" + providerIdx + " failed: DNS " + Rcode.string(rcode));
                        return;
                    }
                    List<T> extracted = responseExtractor.apply(resultMessage);
                    if (extracted != null && winner.compareAndSet(null, extracted)) {
                        logSink.d("DoH query succeeded (providerIdx=" + providerIdx
                                + ", count=" + extracted.size() + ")");
                        future.complete(extracted);
                        cancelOtherCalls(calls, call);
                    }
                } catch (Exception e) {
                    if (!future.isDone() && !call.isCanceled()) {
                        logSink.d("DoH provider #" + providerIdx + " failed: " + e.getClass().getSimpleName());
                    }
                } finally {
                    if (completedCount.incrementAndGet() == totalProviders && winner.get() == null) {
                        future.complete(null);
                    }
                }
            });
        }

        try {
            List<T> result = future.get(queryTimeoutMs, TimeUnit.MILLISECONDS);
            if (result == null) {
                logSink.d("DoH query completed without a conclusive answer");
            }
            return result;
        } catch (Exception e) {
            logSink.d("DoH query timed out or interrupted: " + e.getClass().getSimpleName());
            future.cancel(true);
            cancelOtherCalls(calls, null);
            return null;
        }
    }

    private static void cancelOtherCalls(CopyOnWriteArrayList<Call> calls, @Nullable Call winnerCall) {
        for (Call c : calls) {
            if (c != null && c != winnerCall) {
                c.cancel();
            }
        }
    }

    @Nullable
    private List<InetAddress> setResponseToAddresses(
            @Nullable SetResponse sr,
            String domain,
            boolean fallback,
            int cnameDepth
    ) {
        if (sr == null) {
            return null;
        }
        if (sr.isSuccessful()) {
            List<InetAddress> addresses = new ArrayList<>();
            for (RRset rrset : sr.answers()) {
                for (Record record : rrset.rrs(true)) {
                    if (record instanceof ARecord aRecord) {
                        addresses.add(aRecord.getAddress());
                    } else if (record instanceof AAAARecord aaaaRecord) {
                        addresses.add(aaaaRecord.getAddress());
                    }
                }
            }
            if (!addresses.isEmpty()) {
                return addresses;
            }
        }

        if (sr.isCNAME()) {
            String cname = sr.getCNAME().getTarget().toString(true);
            List<InetAddress> resolved = resolveInternal(cname, false, cnameDepth + 1);
            return resolved.isEmpty() ? null : resolved;
        }

        boolean noFallbackAvailable = !hasIPv4 || !hasIPv6;
        if (sr.isNXRRSET() && !noFallbackAvailable && !fallback) {
            List<InetAddress> resolved = resolveInternal(domain, true, cnameDepth);
            return resolved.isEmpty() ? null : resolved;
        }

        return null;
    }

    @Nullable
    private static List<String> setResponseToTxtRecords(@Nullable SetResponse sr) {
        if (sr == null || !sr.isSuccessful()) {
            return null;
        }
        List<String> strings = new ArrayList<>();
        for (RRset rrset : sr.answers()) {
            for (Record record : rrset.rrs(true)) {
                if (record instanceof TXTRecord txtRecord) {
                    strings.addAll(txtRecord.getStrings());
                }
            }
        }
        return strings;
    }

    private int getIpStrategy() {
        if (ipStrategy != -1) {
            return ipStrategy;
        }

        boolean foundIPv4 = false;
        boolean foundStrangeIPv4 = false;
        boolean foundIPv6 = false;
        boolean forceIPv6 = forceIpv6Supplier != null && forceIpv6Supplier.getAsBoolean();

        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }
                for (java.net.InterfaceAddress interfaceAddress : networkInterface.getInterfaceAddresses()) {
                    InetAddress inetAddress = interfaceAddress.getAddress();
                    if (inetAddress == null
                            || inetAddress.isLinkLocalAddress()
                            || inetAddress.isLoopbackAddress()
                            || inetAddress.isMulticastAddress()) {
                        continue;
                    }
                    if (inetAddress instanceof Inet6Address) {
                        foundIPv6 = true;
                    } else if (inetAddress instanceof Inet4Address) {
                        String hostAddr = inetAddress.getHostAddress();
                        if (hostAddr != null && !hostAddr.startsWith("192.0.0.")) {
                            foundIPv4 = true;
                        } else {
                            foundStrangeIPv4 = true;
                        }
                    }
                }
            }

            hasIPv4 = foundIPv4;
            hasStrangeIPv4 = foundStrangeIPv4;
            hasIPv6 = foundIPv6;

            int determinedStrategy;
            if (foundIPv6) {
                if (!foundIPv4 || forceIPv6 || NetworkConfig.USE_IPV6.get()) {
                    determinedStrategy = USE_IPV6_ONLY;
                } else if (foundStrangeIPv4) {
                    determinedStrategy = USE_IPV4_IPV6_RANDOM;
                } else {
                    determinedStrategy = USE_IPV4_ONLY;
                }
            } else {
                determinedStrategy = USE_IPV4_ONLY;
            }
            ipStrategy = determinedStrategy;
            logSink.d("IP strategy initialized (strategy=" + determinedStrategy
                    + ", ipv4=" + foundIPv4 + ", ipv6=" + foundIPv6 + ")");
        } catch (Throwable e) {
            logSink.e("Failed to determine IP strategy: " + e.getClass().getSimpleName());
            ipStrategy = USE_IPV4_ONLY;
        }
        return ipStrategy;
    }

    private int getDnsQueryType(boolean fallback) {
        int strategy = getIpStrategy();
        boolean noFallback = !hasIPv4 || !hasIPv6;
        if (noFallback) {
            return hasIPv4 ? Type.A : Type.AAAA;
        }
        return switch (strategy) {
            case USE_IPV6_ONLY -> Type.AAAA;
            case USE_IPV4_ONLY -> Type.A;
            case USE_IPV4_IPV6_RANDOM -> (NetworkConfig.USE_IPV6.get() ^ !fallback) ? Type.A : Type.AAAA;
            default -> Type.A;
        };
    }

    private static List<InetAddress> defaultSystemLookup(String domain) {
        try {
            return Arrays.asList(InetAddress.getAllByName(domain));
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
