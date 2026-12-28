package io.github.chiyomeow.chiyogram.features.llm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.net.LlmResponse;
import io.github.chiyomeow.chiyogram.features.llm.net.LlmTransport;
import io.github.chiyomeow.chiyogram.features.llm.net.OpenAICompatClient;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import tw.nekomimi.nekogram.config.LegacyConfigItemAdapter;

public class LlmConcurrencyTest {

    private Map<String, ConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        LlmConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void concurrentBackupUrlSwapAndKeyRemovalNeverProducesMixedNewUrlWithOldKey() throws Exception {
        ConfigStores.InMemoryConfigStore backing = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        backing.putInt("LlmProviderPreset", LlmPresetRegistry.CUSTOM);
        backing.putString("LlmApiUrl", "https://old-private-host.example/v1");
        backing.putString("LlmApiKey", "sk-old-local-secret");

        CountDownLatch readerEnteredGetAll = new CountDownLatch(1);
        CountDownLatch writerFinished = new CountDownLatch(1);
        AtomicBoolean pauseNextGetAll = new AtomicBoolean(true);

        // Store wrapper that deterministically pauses after taking its atomic snapshot while a
        // concurrent backup restore updates LlmApiUrl and removes LlmApiKey.
        ConfigStore hookableStore = new DelegatingStore(backing) {
            @Override
            public Map<String, ?> getAll() {
                Map<String, ?> snap = super.getAll();
                if (pauseNextGetAll.compareAndSet(true, false)) {
                    readerEnteredGetAll.countDown();
                    try {
                        assertTrue(writerFinished.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return snap;
            }
        };
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? hookableStore
                : stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            LlmApiKeyRotator rotator = new LlmApiKeyRotator();
            Future<LlmProviderConfig> readerFuture = pool.submit(() ->
                    LlmConfig.captureRequestConfig(
                            null, rotator, "https://default.example/v1", "default-model"));

            assertTrue(readerEnteredGetAll.await(5, TimeUnit.SECONDS));

            // Writer simulates backup restore changing URL and clearing local key atomically.
            Future<?> writerFuture = pool.submit(() -> {
                backing.edit(editor -> {
                    editor.putString("LlmApiUrl", "https://new-backup-host.example/v1");
                    editor.remove("LlmApiKey");
                });
                LlmConfig.bumpConfigEpoch();
                writerFinished.countDown();
            });

            writerFuture.get(5, TimeUnit.SECONDS);
            LlmProviderConfig captured = readerFuture.get(5, TimeUnit.SECONDS);

            // Reader took a consistent pre-restore snapshot (old URL + old key), NEVER (new URL + old key).
            assertFalse("Snapshot must NEVER combine new URL with old key",
                    "https://new-backup-host.example/v1".equals(captured.getBaseUrl())
                            && "sk-old-local-secret".equals(captured.getApiKey()));
            assertEquals("https://old-private-host.example/v1", captured.getBaseUrl());
            assertEquals("sk-old-local-secret", captured.getApiKey());

            // And because restore completed, retrying this stale snapshot is immediately blocked!
            assertFalse(LlmConfig.isSnapshotStillValid(captured, "https://default.example/v1"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void stressInterleavingNeverCombinesNewUrlWithOldKey() throws Exception {
        int iterations = 100;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < iterations; i++) {
                String oldUrl = "https://old-" + i + ".example/v1";
                String newUrl = "https://new-" + i + ".example/v1";
                String oldKey = "sk-old-" + i;

                ConfigStores.main().edit(editor -> {
                    editor.putInt("LlmProviderPreset", LlmPresetRegistry.CUSTOM);
                    editor.putString("LlmApiUrl", oldUrl);
                    editor.putString("LlmApiKey", oldKey);
                });
                LlmConfig.bumpConfigEpoch();

                CountDownLatch start = new CountDownLatch(1);
                LlmApiKeyRotator rotator = new LlmApiKeyRotator();
                List<Future<LlmProviderConfig>> readers = new ArrayList<>();
                for (int r = 0; r < 3; r++) {
                    readers.add(pool.submit(() -> {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        return LlmConfig.captureRequestConfig(
                                null, rotator, "https://default.example/v1", "default-model");
                    }));
                }
                Future<?> writer = pool.submit(() -> {
                    try {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    LlmConfig.updateCustomBaseUrl(newUrl, true);
                });
                start.countDown();
                writer.get(5, TimeUnit.SECONDS);

                for (Future<LlmProviderConfig> rf : readers) {
                    LlmProviderConfig snap = rf.get(5, TimeUnit.SECONDS);
                    if (newUrl.equals(snap.getBaseUrl())) {
                        assertEquals("New URL must never pair with old key", "", snap.getApiKey());
                    } else {
                        assertEquals(oldUrl, snap.getBaseUrl());
                        assertEquals(oldKey, snap.getApiKey());
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void retrySessionPinsProviderAndRotatesWithinOwnPoolOnly() {
        LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
        LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("sk-oa-1, sk-oa-2");
        LlmConfig.LLM_PROVIDER_DEEPSEEK_KEY.set("sk-ds-1");

        LlmProviderConfig session = LlmConfig.captureRequestConfig(
                null, new LlmApiKeyRotator(), "https://default.example/v1", "gpt-5-mini");

        assertTrue(LlmConfig.isSnapshotStillValid(session, "https://default.example/v1"));
        assertEquals(LlmPresetRegistry.OPENAI, session.getPresetId());
        assertEquals("https://api.openai.com/v1", session.getBaseUrl());
        assertEquals("sk-oa-1", session.getApiKeyForAttempt(0));
        assertEquals("sk-oa-2", session.getApiKeyForAttempt(1));
        assertEquals("sk-oa-1", session.getApiKeyForAttempt(2));

        // Switching preset during retry backoff immediately invalidates the pinned session.
        LlmConfig.setActivePreset(LlmPresetRegistry.DEEPSEEK);
        assertFalse(LlmConfig.isSnapshotStillValid(session, "https://default.example/v1"));
        // Even before abort, the immutable session itself never leaks DeepSeek's key or URL.
        assertEquals("https://api.openai.com/v1", session.getBaseUrl());
        assertEquals("sk-oa-2", session.getApiKeyForAttempt(1));
    }

    @Test
    public void directStoreKeyRevocationInvalidatesPinnedSessionEvenWithoutEpochBump() {
        LlmConfig.setActivePreset(LlmPresetRegistry.CUSTOM);
        LlmConfig.updateCustomBaseUrl("https://custom.example/v1", false);
        LlmConfig.LLM_API_KEY.set("sk-active-key");

        LlmProviderConfig session = LlmConfig.captureRequestConfig(
                null, new LlmApiKeyRotator(), "https://default.example/v1", "default-model");
        assertTrue(LlmConfig.isSnapshotStillValid(session, "https://default.example/v1"));

        // Direct legacy store mutation removing key (without bumping epoch) still invalidates session.
        ConfigStores.main().remove("LlmApiKey");
        assertFalse(LlmConfig.isSnapshotStillValid(session, "https://default.example/v1"));
    }

    @Test
    public void revokingSecondaryKeyInMultiKeyPoolInvalidatesRetryAttemptAndLegacyAdapterBumpsEpoch() {
        LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
        LegacyConfigItemAdapter<String> legacyKeyAdapter =
                LegacyConfigItemAdapter.forString(LlmConfig.LLM_PROVIDER_OPENAI_KEY);
        legacyKeyAdapter.setConfigString("sk-key-A, sk-key-B");

        LlmProviderConfig session = LlmConfig.captureRequestConfig(
                null, new LlmApiKeyRotator(), "https://default.example/v1", "gpt-5-mini");
        assertEquals("sk-key-A", session.getApiKeyForAttempt(0));
        assertEquals("sk-key-B", session.getApiKeyForAttempt(1));
        assertTrue(LlmConfig.isSnapshotStillValid(session, 0, "https://default.example/v1"));
        assertTrue(LlmConfig.isSnapshotStillValid(session, 1, "https://default.example/v1"));

        // 1. Direct raw store mutation removing B while keeping A (without bumping epoch) MUST invalidate retry.
        ConfigStores.main().putString("LlmProviderOpenAIKey", "sk-key-A");
        assertFalse("Key pool mutation removing B must invalidate attempt 1",
                LlmConfig.isSnapshotStillValid(session, 1, "https://default.example/v1"));
        assertFalse("Key pool mutation removing B must invalidate entire session",
                LlmConfig.isSnapshotStillValid(session, 0, "https://default.example/v1"));

        // 2. Re-capture with [A, B], then revoke B via LegacyConfigItemAdapter -> MUST bump CONFIG_EPOCH too.
        legacyKeyAdapter.setConfigString("sk-key-A, sk-key-B");
        LlmProviderConfig session2 = LlmConfig.captureRequestConfig(
                null, new LlmApiKeyRotator(), "https://default.example/v1", "gpt-5-mini");
        long epochBefore = LlmConfig.getConfigEpoch();
        assertTrue(LlmConfig.isSnapshotStillValid(session2, 1, "https://default.example/v1"));

        legacyKeyAdapter.setConfigString("sk-key-A");
        assertTrue("LegacyConfigItemAdapter credential edit must bump CONFIG_EPOCH",
                LlmConfig.getConfigEpoch() > epochBefore);
        assertFalse(LlmConfig.isSnapshotStillValid(session2, 1, "https://default.example/v1"));
    }

    @Test
    public void http400OptionalParameterFallbackRevalidatesCredentialsAndAbortsWhenStale() {
        LlmConfig.setActivePreset(LlmPresetRegistry.CUSTOM);
        LlmConfig.updateCustomBaseUrl("https://old-400-host.example/v1", false);
        LlmConfig.LLM_API_KEY.set("sk-old-400-secret");

        LlmProviderConfig session = LlmConfig.captureRequestConfig(
                null, new LlmApiKeyRotator(), "https://default.example/v1", "custom-stale-400-model");
        assertTrue(LlmConfig.isSnapshotStillValid(session, 0, "https://default.example/v1"));

        AtomicInteger httpAttempts = new AtomicInteger(0);
        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    int attempt = httpAttempts.incrementAndGet();
                    if (attempt == 1) {
                        // During the first HTTP call, user changes URL and revokes the old key.
                        LlmConfig.updateCustomBaseUrl("https://new-400-host.example/v1", true);
                        return new Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(400)
                                .message("Bad Request")
                                .body(ResponseBody.create("{\"error\":\"unsupported reasoning_effort\"}",
                                        MediaType.get("application/json; charset=utf-8")))
                                .build();
                    }
                    throw new AssertionError("Stale credential must never be resent on HTTP 400 retry");
                })
                .build();

        LlmResponse<String> response = OpenAICompatClient.chatCompletions(
                session.getBaseUrl(),
                session.getApiKeyForAttempt(0),
                "custom-stale-400-model",
                Collections.singletonList(new LlmMessage("user", "Hello")),
                0.7f,
                mockClient,
                () -> LlmConfig.isSnapshotStillValid(session, 0, "https://default.example/v1")
        );

        assertFalse(response.isSuccess());
        assertEquals(1, httpAttempts.get());
        assertEquals(LlmTransport.STALE_CREDENTIALS_ERROR, response.error());
    }

    @Test
    public void http400OptionalParameterFallbackProceedsWhenCredentialsRemainValid() {
        LlmConfig.setActivePreset(LlmPresetRegistry.CUSTOM);
        LlmConfig.updateCustomBaseUrl("https://valid-400-host.example/v1", false);
        LlmConfig.LLM_API_KEY.set("sk-valid-400-secret");

        LlmProviderConfig session = LlmConfig.captureRequestConfig(
                null, new LlmApiKeyRotator(), "https://default.example/v1", "custom-valid-400-model");

        AtomicInteger httpAttempts = new AtomicInteger(0);
        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    int attempt = httpAttempts.incrementAndGet();
                    if (attempt == 1) {
                        return new Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(400)
                                .message("Bad Request")
                                .body(ResponseBody.create("{\"error\":\"unsupported reasoning_effort\"}",
                                        MediaType.get("application/json; charset=utf-8")))
                                .build();
                    }
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"choices\":[{\"message\":{\"content\":\"Salut\"}}]}",
                                    MediaType.get("application/json; charset=utf-8")))
                            .build();
                })
                .build();

        LlmResponse<String> response = OpenAICompatClient.chatCompletions(
                session.getBaseUrl(),
                session.getApiKeyForAttempt(0),
                "custom-valid-400-model",
                Collections.singletonList(new LlmMessage("user", "Hello")),
                0.7f,
                mockClient,
                () -> LlmConfig.isSnapshotStillValid(session, 0, "https://default.example/v1")
        );

        assertTrue(response.isSuccess());
        assertEquals("Salut", response.data());
        assertEquals(2, httpAttempts.get());
    }

    private static class DelegatingStore implements ConfigStore {
        private final ConfigStore delegate;

        DelegatingStore(ConfigStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public String getName() {
            return delegate.getName();
        }

        @Override
        public boolean contains(String key) {
            return delegate.contains(key);
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            return delegate.getBoolean(key, defaultValue);
        }

        @Override
        public void putBoolean(String key, boolean value) {
            delegate.putBoolean(key, value);
        }

        @Override
        public int getInt(String key, int defaultValue) {
            return delegate.getInt(key, defaultValue);
        }

        @Override
        public void putInt(String key, int value) {
            delegate.putInt(key, value);
        }

        @Override
        public long getLong(String key, long defaultValue) {
            return delegate.getLong(key, defaultValue);
        }

        @Override
        public void putLong(String key, long value) {
            delegate.putLong(key, value);
        }

        @Override
        public float getFloat(String key, float defaultValue) {
            return delegate.getFloat(key, defaultValue);
        }

        @Override
        public void putFloat(String key, float value) {
            delegate.putFloat(key, value);
        }

        @Override
        public String getString(String key, String defaultValue) {
            return delegate.getString(key, defaultValue);
        }

        @Override
        public void putString(String key, String value) {
            delegate.putString(key, value);
        }

        @Override
        public void remove(String key) {
            delegate.remove(key);
        }

        @Override
        public void removeAll(Collection<String> keys) {
            delegate.removeAll(keys);
        }

        @Override
        public Map<String, ?> getAll() {
            return delegate.getAll();
        }

        @Override
        public void edit(Consumer<BatchEditor> mutations) {
            delegate.edit(mutations);
        }
    }
}
