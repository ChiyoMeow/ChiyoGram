package io.github.chiyomeow.chiyogram.features.llm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class LlmApiKeyRotationTest {

    @Test
    public void parseKeysTrimsDeduplicatesAndSkipsEmptyEntries() {
        assertEquals(Collections.emptyList(), LlmApiKeyRotator.parseKeys(null));
        assertEquals(Collections.emptyList(), LlmApiKeyRotator.parseKeys("  , , "));
        assertEquals(
                Arrays.asList("k1", "k2", "k3"),
                LlmApiKeyRotator.parseKeys(" k1 , k2, k1 , , k3 , k2 ")
        );
    }

    @Test
    public void roundRobinRotatesAndResetsOnPresetOrKeyListChange() {
        LlmApiKeyRotator rotator = new LlmApiKeyRotator();

        assertEquals("a", rotator.nextKey(LlmPresetRegistry.OPENAI, "a, b, c"));
        assertEquals("b", rotator.nextKey(LlmPresetRegistry.OPENAI, "a, b, c"));
        assertEquals("c", rotator.nextKey(LlmPresetRegistry.OPENAI, "a, b, c"));
        assertEquals("a", rotator.nextKey(LlmPresetRegistry.OPENAI, "a, b, c"));

        // Switching preset resets index and never returns keys from the previous preset.
        assertEquals("d1", rotator.nextKey(LlmPresetRegistry.DEEPSEEK, "d1, d2"));
        assertEquals("d2", rotator.nextKey(LlmPresetRegistry.DEEPSEEK, "d1, d2"));

        // Modifying key list for same preset resets index cleanly (even when list shrinks).
        assertEquals("only", rotator.nextKey(LlmPresetRegistry.DEEPSEEK, "only"));
        assertEquals("only", rotator.nextKey(LlmPresetRegistry.DEEPSEEK, "only"));

        // Clearing keys returns null cleanly.
        assertNull(rotator.nextKey(LlmPresetRegistry.DEEPSEEK, "   "));
    }

    @Test
    public void concurrentRotationDistributesEvenlyWithoutErrors() throws Exception {
        LlmApiKeyRotator rotator = new LlmApiKeyRotator();
        int threads = 8;
        int callsPerThread = 75;
        int totalCalls = threads * callsPerThread; // 600 calls across 3 keys => 200 each

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> futures = new ArrayList<>();

        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    List<String> local = new ArrayList<>(callsPerThread);
                    for (int i = 0; i < callsPerThread; i++) {
                        String key = rotator.nextKey(LlmPresetRegistry.OPENAI, "key-1, key-2, key-3");
                        assertNotNull(key);
                        local.add(key);
                    }
                    return local;
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Map<String, Integer> counts = new HashMap<>();
            for (Future<List<String>> future : futures) {
                for (String key : future.get(10, TimeUnit.SECONDS)) {
                    counts.put(key, counts.getOrDefault(key, 0) + 1);
                }
            }
            assertEquals(3, counts.size());
            assertEquals(Integer.valueOf(totalCalls / 3), counts.get("key-1"));
            assertEquals(Integer.valueOf(totalCalls / 3), counts.get("key-2"));
            assertEquals(Integer.valueOf(totalCalls / 3), counts.get("key-3"));
        } finally {
            pool.shutdownNow();
        }
    }
}
