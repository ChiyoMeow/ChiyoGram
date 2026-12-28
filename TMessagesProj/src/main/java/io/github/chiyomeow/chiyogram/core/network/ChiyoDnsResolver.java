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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Pure-Java DNS-over-HTTPS (RFC 8484) resolver with in-memory DNS caching, bounded concurrent
 * provider racing with immediate loser cancellation, winner-only cache commits, cycle-safe and
 * deadline-bounded CNAME resolution, and strict privacy log redaction (never logs queried
 * domains, resolved IPs, custom DoH URLs, CNAME targets, or TXT payloads).
 * Replaces legacy Kotlin coroutine {@code DnsFactory.kt}.
 */
public final class ChiyoDnsResolver {

    public static final int USE_IPV4_ONLY = 0;
    public static final int USE_IPV6_ONLY = 1;
    public static final int USE_IPV4_IPV6_RANDOM = 2;

    static final int MAX_CNAME_DEPTH = 8;
    static final int MAX_CONCURRENT_PROVIDERS_PER_QUERY = 6;
    private static final int DEFAULT_POOL_MAX_THREADS = 12;
    private static final int DEFAULT_POOL_QUEUE_CAPACITY = 64;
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

    private static final class ResolutionContext {
        final Set<String> visitedCnameDomains = new HashSet<>();
        final Set<String> visitedQueryKeys = new HashSet<>();
        final long deadlineNanos;

        ResolutionContext(long timeoutMs) {
            this.deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        }

        long remainingMillis() {
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0L) {
                return 0L;
            }
            return Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
        }
    }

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
                    ThreadPoolExecutor pool = new ThreadPoolExecutor(
                            DEFAULT_POOL_MAX_THREADS,
                            DEFAULT_POOL_MAX_THREADS,
                            30L,
                            TimeUnit.SECONDS,
                            new LinkedBlockingQueue<>(DEFAULT_POOL_QUEUE_CAPACITY),
                            r -> {
                                Thread t = new Thread(r, "ChiyoDnsResolver");
                                t.setDaemon(true);
                                return t;
                            },
                            new ThreadPoolExecutor.AbortPolicy()
                    );
                    pool.allowCoreThreadTimeOut(true);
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
        if (domain == null || domain.trim().isEmpty()) {
            return Collections.emptyList();
        }

        if (NetworkConfig.DNS_TYPE.get() != NetworkConfig.DNS_TYPE_SYSTEM) {
            ResolutionContext ctx = new ResolutionContext(queryTimeoutMs);
            List<InetAddress> dohResult = resolveViaDoh(domain, fallback, ctx);
            if (dohResult != null && !dohResult.isEmpty()) {
                return dohResult;
            }
            logSink.w("All DoH providers failed or timed out; falling back to system DNS");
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

    @Nullable
    private List<InetAddress> resolveViaDoh(String initialDomain, boolean initialFallback, ResolutionContext ctx) {
        String currentDomain = initialDomain;
        boolean currentFallback = initialFallback;
        int cnameDepth = 0;

        while (true) {
            if (currentDomain == null || currentDomain.trim().isEmpty()) {
                return null;
            }
            if (cnameDepth > MAX_CNAME_DEPTH) {
                logSink.w("DoH CNAME recursion depth limit reached");
                return null;
            }
            if (ctx.remainingMillis() <= 0L) {
                logSink.d("DoH resolution deadline exhausted");
                return null;
            }

            String normalizedDomain = normalizeDomain(currentDomain);
            int type = getDnsQueryType(currentFallback);
            String queryKey = normalizedDomain + ":" + type;
            if (!ctx.visitedQueryKeys.add(queryKey)) {
                logSink.w("DoH repeated query or CNAME loop detected");
                return null;
            }
            ctx.visitedCnameDomains.add(normalizedDomain);

            try {
                int dc = DClass.IN;
                Name name = new Name(currentDomain, Name.root);

                SetResponse sr = cache.lookupRecords(name, type, dc);
                boolean fromCache = sr != null && (sr.isSuccessful() || sr.isCNAME() || sr.isNXRRSET());
                if (!fromCache) {
                    byte[] wireQuery = Message.newQuery(Record.newRecord(name, type, dc)).toWire();
                    List<String> providers = resolveActiveProviders();
                    boolean canFallback = hasIPv4 && hasIPv6 && !currentFallback;
                    logSink.d("DoH query started (type=" + Type.string(type)
                            + ", providers=" + Math.min(providers.size(), MAX_CONCURRENT_PROVIDERS_PER_QUERY)
                            + ", fallback=" + currentFallback + ")");

                    Message winningMessage = raceProviders(
                            providers,
                            wireQuery,
                            ctx.remainingMillis(),
                            candidate -> isUsefulAddressResponse(candidate, canFallback)
                    );
                    if (winningMessage == null) {
                        return null;
                    }
                    // Commit to shared DNS cache strictly ONCE after winning the provider race.
                    sr = cache.addMessage(winningMessage);
                }

                if (sr == null) {
                    return null;
                }

                if (sr.isSuccessful()) {
                    List<InetAddress> addresses = extractAddresses(sr);
                    if (!addresses.isEmpty()) {
                        if (fromCache) {
                            logSink.d("DoH cache hit (type=" + Type.string(type)
                                    + ", count=" + addresses.size() + ")");
                        }
                        return addresses;
                    }
                    return null;
                }

                if (sr.isCNAME()) {
                    String cnameTarget = sr.getCNAME().getTarget().toString(true);
                    String normalizedTarget = normalizeDomain(cnameTarget);
                    if (ctx.visitedCnameDomains.contains(normalizedTarget)) {
                        logSink.w("DoH CNAME loop detected");
                        return null;
                    }
                    currentDomain = cnameTarget;
                    currentFallback = false;
                    cnameDepth++;
                    continue;
                }

                boolean noFallbackAvailable = !hasIPv4 || !hasIPv6;
                if (sr.isNXRRSET() && !noFallbackAvailable && !currentFallback) {
                    currentFallback = true;
                    continue;
                }

                return null;
            } catch (Exception e) {
                logSink.e("DoH lookup setup failed: " + e.getClass().getSimpleName());
                return null;
            }
        }
    }

    public List<String> resolveTxtRecords(String domain) {
        if (domain == null || domain.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            int type = Type.TXT;
            int dc = DClass.IN;
            Name name = new Name(domain, Name.root);

            List<String> cachedResult = extractTxtRecords(cache.lookupRecords(name, type, dc));
            if (cachedResult != null) {
                logSink.d("DoH TXT cache hit (count=" + cachedResult.size() + ")");
                return cachedResult;
            }

            byte[] wireQuery = Message.newQuery(Record.newRecord(name, type, dc)).toWire();
            List<String> providers = resolveActiveProviders();
            logSink.d("DoH TXT query started (providers="
                    + Math.min(providers.size(), MAX_CONCURRENT_PROVIDERS_PER_QUERY) + ")");

            Message winningMessage = raceProviders(
                    providers,
                    wireQuery,
                    queryTimeoutMs,
                    ChiyoDnsResolver::isUsefulTxtResponse
            );
            if (winningMessage != null) {
                List<String> result = extractTxtRecords(cache.addMessage(winningMessage));
                if (result != null) {
                    return result;
                }
            }
            logSink.w("All DoH TXT providers failed or timed out");
        } catch (Exception e) {
            logSink.e("DoH TXT lookup setup failed: " + e.getClass().getSimpleName());
        }
        return Collections.emptyList();
    }

    @Nullable
    private Message raceProviders(
            List<String> providers,
            byte[] wireQuery,
            long timeoutMs,
            Predicate<Message> responseAcceptor
    ) {
        if (providers == null || providers.isEmpty() || timeoutMs <= 0L) {
            return null;
        }
        int totalProviders = Math.min(providers.size(), MAX_CONCURRENT_PROVIDERS_PER_QUERY);
        CompletableFuture<Message> future = new CompletableFuture<>();
        AtomicInteger completedCount = new AtomicInteger(0);
        AtomicReference<Message> winner = new AtomicReference<>(null);
        CopyOnWriteArrayList<Call> calls = new CopyOnWriteArrayList<>();

        for (int i = 0; i < totalProviders; i++) {
            final int providerIdx = i;
            final String providerUrl = providers.get(i);
            try {
                executor.execute(() -> {
                    if (future.isDone()) {
                        finishProviderTask(completedCount, totalProviders, winner, future);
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
                        finishProviderTask(completedCount, totalProviders, winner, future);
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
                        if (!future.isDone() && responseAcceptor.test(resultMessage)
                                && winner.compareAndSet(null, resultMessage)) {
                            logSink.d("DoH query succeeded (providerIdx=" + providerIdx + ")");
                            future.complete(resultMessage);
                            cancelOtherCalls(calls, call);
                        }
                    } catch (Exception e) {
                        if (!future.isDone() && !call.isCanceled()) {
                            logSink.d("DoH provider #" + providerIdx + " failed: " + e.getClass().getSimpleName());
                        }
                    } finally {
                        finishProviderTask(completedCount, totalProviders, winner, future);
                    }
                });
            } catch (RuntimeException rejected) {
                logSink.d("DoH provider #" + providerIdx + " rejected: " + rejected.getClass().getSimpleName());
                finishProviderTask(completedCount, totalProviders, winner, future);
            }
        }

        try {
            Message result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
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

    private static void finishProviderTask(
            AtomicInteger completedCount,
            int totalProviders,
            AtomicReference<Message> winner,
            CompletableFuture<Message> future
    ) {
        if (completedCount.incrementAndGet() == totalProviders && winner.get() == null) {
            future.complete(null);
        }
    }

    private static void cancelOtherCalls(CopyOnWriteArrayList<Call> calls, @Nullable Call winnerCall) {
        for (Call c : calls) {
            if (c != null && c != winnerCall) {
                c.cancel();
            }
        }
    }

    private static boolean isUsefulAddressResponse(Message candidate, boolean canFallback) {
        Cache probeCache = new Cache();
        SetResponse sr = probeCache.addMessage(candidate);
        if (sr == null) {
            return false;
        }
        if (sr.isSuccessful()) {
            return !extractAddresses(sr).isEmpty();
        }
        if (sr.isCNAME()) {
            return sr.getCNAME() != null && sr.getCNAME().getTarget() != null;
        }
        return sr.isNXRRSET() && canFallback;
    }

    private static boolean isUsefulTxtResponse(Message candidate) {
        Cache probeCache = new Cache();
        SetResponse sr = probeCache.addMessage(candidate);
        return extractTxtRecords(sr) != null;
    }

    private static List<InetAddress> extractAddresses(SetResponse sr) {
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
        return addresses;
    }

    @Nullable
    private static List<String> extractTxtRecords(@Nullable SetResponse sr) {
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

    private static String normalizeDomain(String domain) {
        String normalized = domain.trim().toLowerCase(Locale.ROOT);
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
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
