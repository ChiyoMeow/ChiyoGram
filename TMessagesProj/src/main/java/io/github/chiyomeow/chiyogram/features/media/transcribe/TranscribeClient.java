package io.github.chiyomeow.chiyogram.features.media.transcribe;

import static org.telegram.messenger.LocaleController.getString;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;

import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Privacy-hardened, pure-Java third-party voice transcription client replacing legacy
 * {@code TranscribeHelper}'s networking pipeline.
 *
 * <p>Key guarantees:
 * <ul>
 *     <li>Atomically snapshots provider, endpoint, model, prompt, and key via
 *         {@link TranscribeConfig#captureRequestConfig(String, String)}.</li>
 *     <li>Transmits Gemini API keys exclusively in the {@code x-goog-api-key} header (never in
 *         URL query strings).</li>
 *     <li>Uses explicit Gson {@link JsonObject}/{@link JsonArray} mapping (zero reflection, zero
 *         extra ProGuard rules).</li>
 *     <li>Fails fast with 0 HTTP calls if video audio extraction fails or a custom base URL is
 *         invalid.</li>
 *     <li>Redacts all logs and exceptions: raw HTTP response bodies, API keys, custom URLs, and
 *         audio payloads are never logged or surfaced verbatim in error messages.</li>
 * </ul>
 */
public final class TranscribeClient {

    public static final String DEFAULT_PROMPT = (
            "Your task is to create a detailed, verbatim transcription of the provided audio, formatted like closed captions for the hard of hearing. Follow these instructions strictly:\n\n"
                    + "1.  **Transcribe Speech:** Transcribe all spoken dialogue verbatim. Do NOT include speaker names or labels (like \"Speaker 1:\", \"Person A:\", etc.).\n"
                    + "2.  **Include Sounds:** Include relevant non-speech sounds, actions, and descriptions in square brackets `[]`.\n"
                    + "3.  **Format Sounds:** Place bracketed sound descriptions on their own line when they occur between dialogue segments, or inline within the dialogue when appropriate.\n"
                    + "4.  **Output Only:** Output ONLY the formatted transcription. Do not include any introductory text, explanations, or anything other than the transcription.\n\n"
                    + "**Example Output Format:**\n"
                    + "[footsteps approaching]\n"
                    + "Did you hear that?\n"
                    + "[distant siren wailing]\n"
                    + "Hear what? I didn't hear anything except that siren.\n"
                    + "No, before that. A kind of scraping sound. [chair creaks]\n"
                    + "[sighs] You're probably just imagining things again.\n"
                    + "[knocking on door]\n"
                    + "See! I told you!"
    ).trim();

    public static final int MAX_QUEUED_REQUESTS = 16;

    private static final String DEFAULT_GEMINI_MODEL_FALLBACK = "gemini-2.5-flash";
    private static final String GEMINI_BASE_HOST = "generativelanguage.googleapis.com";
    private static final String CLOUDFLARE_HOST = "api.cloudflare.com";

    private static final ThreadPoolExecutor EXECUTOR = createExecutor();
    private static final Set<RequestHandle> ACTIVE_HANDLES =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    /**
     * Cancellable lifecycle handle for a single queued, in-flight, or pending-UI-delivery
     * transcription request.
     */
    public static final class RequestHandle {
        private final int accountId;
        private final long expectedUserId;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicBoolean finished = new AtomicBoolean(false);
        private final AtomicBoolean terminalDispatched = new AtomicBoolean(false);
        private final AtomicReference<Call> activeCall = new AtomicReference<>();
        private final Consumer<Runnable> resultDispatcher;
        private final Consumer<RequestHandle> onCancelled;
        private volatile BooleanSupplier deliveryValidityCheck;

        RequestHandle(int accountId, long expectedUserId) {
            this(accountId, expectedUserId, Runnable::run, null);
        }

        RequestHandle(
                int accountId,
                long expectedUserId,
                Consumer<Runnable> resultDispatcher,
                Consumer<RequestHandle> onCancelled
        ) {
            this.accountId = accountId;
            this.expectedUserId = expectedUserId;
            this.resultDispatcher = resultDispatcher != null ? resultDispatcher : Runnable::run;
            this.onCancelled = onCancelled;
        }

        public int getAccountId() {
            return accountId;
        }

        public long getExpectedUserId() {
            return expectedUserId;
        }

        /**
         * Returns {@code true} strictly when explicitly cancelled by the caller, account logout,
         * or provider switch — NEVER for synchronous validation or queue-overflow failures.
         */
        public boolean isCancelled() {
            return cancelled.get();
        }

        public boolean isFinished() {
            return finished.get() || cancelled.get();
        }

        /**
         * Re-verifies cancellation, account ownership, route eligibility, and config/epoch
         * validity right before delivering a completed transcription result on the UI thread.
         */
        public boolean isStillValidForDelivery() {
            if (cancelled.get()) {
                return false;
            }
            BooleanSupplier check = deliveryValidityCheck;
            return check == null || check.getAsBoolean();
        }

        void setDeliveryValidityCheck(BooleanSupplier check) {
            this.deliveryValidityCheck = check;
        }

        boolean tryClaimTerminalDispatch() {
            return terminalDispatched.compareAndSet(false, true);
        }

        void notifyCancelledOnce() {
            if (!tryClaimTerminalDispatch()) {
                return;
            }
            if (onCancelled == null) {
                return;
            }
            resultDispatcher.accept(this::invokeCancelledSafely);
        }

        void notifyCancelledInlineOnce() {
            if (!tryClaimTerminalDispatch()) {
                return;
            }
            invokeCancelledSafely();
        }

        private void invokeCancelledSafely() {
            if (onCancelled == null) {
                return;
            }
            try {
                onCancelled.accept(this);
            } catch (Throwable cancelCallbackError) {
                FileLog.e("TranscribeClient cancel callback error: "
                        + cancelCallbackError.getClass().getSimpleName());
            }
        }

        public void cancel() {
            if (cancelled.compareAndSet(false, true)) {
                finished.set(true);
                ACTIVE_HANDLES.remove(this);
                Call call = activeCall.getAndSet(null);
                if (call != null) {
                    call.cancel();
                }
                notifyCancelledOnce();
            }
        }

        void markFinished() {
            finished.set(true);
            ACTIVE_HANDLES.remove(this);
            activeCall.set(null);
        }

        void attachCall(Call call) {
            if (call == null) {
                return;
            }
            activeCall.set(call);
            if (cancelled.get()) {
                Call toCancel = activeCall.getAndSet(null);
                if (toCancel != null) {
                    toCancel.cancel();
                }
            }
        }

        void clearCall() {
            activeCall.set(null);
        }
    }

    private TranscribeClient() {
    }

    private static ThreadPoolExecutor createExecutor() {
        AtomicInteger counter = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "chiyogram-transcribe-" + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                2,
                4,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_QUEUED_REQUESTS),
                factory,
                new ThreadPoolExecutor.AbortPolicy()
        );
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public static int getQueueCapacity() {
        return MAX_QUEUED_REQUESTS;
    }

    /**
     * Cancels every queued and in-flight transcription request owned by {@code accountId}.
     * Called on account logout so logged-out or reassigned slots never receive stale results.
     */
    public static void onAccountLogout(int accountId) {
        for (RequestHandle handle : ACTIVE_HANDLES) {
            if (handle.accountId == accountId) {
                handle.cancel();
            }
        }
    }

    /**
     * Cancels all queued and in-flight third-party transcription requests across all accounts
     * (e.g., when switching provider to Telegram, toggling local transcription, or restoring settings).
     */
    public static void cancelAll() {
        for (RequestHandle handle : ACTIVE_HANDLES) {
            handle.cancel();
        }
    }

    public static RequestHandle sendRequest(
            int accountId,
            long expectedUserId,
            String path,
            boolean video,
            BiConsumer<String, Exception> callback
    ) {
        return sendRequest(accountId, expectedUserId, null, path, video, callback, null);
    }

    public static RequestHandle sendRequest(
            int accountId,
            long expectedUserId,
            BooleanSupplier routeStillAllowedCheck,
            String path,
            boolean video,
            BiConsumer<String, Exception> callback
    ) {
        return sendRequest(accountId, expectedUserId, routeStillAllowedCheck, path, video, callback, null);
    }

    public static RequestHandle sendRequest(
            int accountId,
            long expectedUserId,
            BooleanSupplier routeStillAllowedCheck,
            String path,
            boolean video,
            BiConsumer<String, Exception> callback,
            Consumer<RequestHandle> onCancelled
    ) {
        String defaultGeminiModel = resolveDefaultGeminiModel();
        TranscribeRequestConfig config = TranscribeConfig.captureRequestConfig(defaultGeminiModel, DEFAULT_PROMPT);
        BooleanSupplier accountCheck = () -> isAccountStillActiveOwner(accountId, expectedUserId);
        BooleanSupplier effectiveRouteCheck = routeStillAllowedCheck != null
                ? routeStillAllowedCheck
                : () -> TranscribeConfig.useTranscribeAi(accountId);
        return submitRequest(
                accountId,
                expectedUserId,
                accountCheck,
                effectiveRouteCheck,
                path == null || path.trim().isEmpty() ? null : new File(path),
                video,
                config,
                defaultGeminiModel,
                DEFAULT_PROMPT,
                ChiyoHttpClient.transcribeClient(),
                AudioTrackExtractor::extractWithAndroidMediaApis,
                AudioTrackExtractor::transcodeToWavWithAndroidMediaApis,
                null,
                EXECUTOR,
                AndroidUtilities::runOnUIThread,
                callback,
                onCancelled
        );
    }

    public static RequestHandle submitRequest(
            int accountId,
            long expectedUserId,
            BooleanSupplier accountOwnershipCheck,
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            String defaultGeminiModel,
            String defaultPrompt,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            AudioTrackExtractor.WavTranscoder wavTranscoder,
            File tempCacheDir,
            ExecutorService executor,
            Consumer<Runnable> resultDispatcher,
            BiConsumer<String, Exception> callback
    ) {
        return submitRequest(
                accountId,
                expectedUserId,
                accountOwnershipCheck,
                null,
                sourceFile,
                video,
                config,
                defaultGeminiModel,
                defaultPrompt,
                client,
                extractorEngine,
                wavTranscoder,
                tempCacheDir,
                executor,
                resultDispatcher,
                callback,
                null
        );
    }

    public static RequestHandle submitRequest(
            int accountId,
            long expectedUserId,
            BooleanSupplier accountOwnershipCheck,
            BooleanSupplier routeStillAllowedCheck,
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            String defaultGeminiModel,
            String defaultPrompt,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            AudioTrackExtractor.WavTranscoder wavTranscoder,
            File tempCacheDir,
            ExecutorService executor,
            Consumer<Runnable> resultDispatcher,
            BiConsumer<String, Exception> callback
    ) {
        return submitRequest(
                accountId,
                expectedUserId,
                accountOwnershipCheck,
                routeStillAllowedCheck,
                sourceFile,
                video,
                config,
                defaultGeminiModel,
                defaultPrompt,
                client,
                extractorEngine,
                wavTranscoder,
                tempCacheDir,
                executor,
                resultDispatcher,
                callback,
                null
        );
    }

    public static RequestHandle submitRequest(
            int accountId,
            long expectedUserId,
            BooleanSupplier accountOwnershipCheck,
            BooleanSupplier routeStillAllowedCheck,
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            String defaultGeminiModel,
            String defaultPrompt,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            AudioTrackExtractor.WavTranscoder wavTranscoder,
            File tempCacheDir,
            ExecutorService executor,
            Consumer<Runnable> resultDispatcher,
            BiConsumer<String, Exception> callback,
            Consumer<RequestHandle> onCancelled
    ) {
        Consumer<Runnable> dispatcher = resultDispatcher != null ? resultDispatcher : Runnable::run;
        RequestHandle handle = new RequestHandle(accountId, expectedUserId, dispatcher, onCancelled);
        if (callback == null) {
            handle.cancel();
            return handle;
        }
        BooleanSupplier ownerCheck = accountOwnershipCheck != null
                ? accountOwnershipCheck
                : () -> isAccountStillActiveOwner(accountId, expectedUserId);
        BooleanSupplier routeCheck = routeStillAllowedCheck != null ? routeStillAllowedCheck : () -> true;
        BooleanSupplier deliveryCheck = () -> !handle.isCancelled()
                && ownerCheck.getAsBoolean()
                && routeCheck.getAsBoolean()
                && TranscribeConfig.isRequestConfigStillValid(config, defaultGeminiModel, defaultPrompt);
        handle.setDeliveryValidityCheck(deliveryCheck);

        if (!ownerCheck.getAsBoolean()) {
            handle.markFinished();
            dispatchImmediateFailure(handle, dispatcher, callback,
                    new IOException("Account session is no longer active"));
            return handle;
        }
        if (!routeCheck.getAsBoolean()) {
            handle.markFinished();
            dispatchImmediateFailure(handle, dispatcher, callback,
                    new IOException("Third-party transcription is disabled"));
            return handle;
        }
        String validationError = validateConfigBeforeDispatch(config);
        if (validationError != null) {
            // Mark finished (NOT cancelled) so the UI callback runs and shows the error dialog + unlocks UI.
            handle.markFinished();
            dispatchImmediateFailure(handle, dispatcher, callback, new IOException(validationError));
            return handle;
        }
        if (sourceFile == null) {
            handle.markFinished();
            dispatchImmediateFailure(handle, dispatcher, callback, new IOException("Audio file not found"));
            return handle;
        }

        ACTIVE_HANDLES.add(handle);
        try {
            executor.execute(() -> {
                String transcript = null;
                Exception failure = null;
                try {
                    if (handle.isCancelled() || !ownerCheck.getAsBoolean()) {
                        handle.markFinished();
                        handle.notifyCancelledOnce();
                        return;
                    }
                    if (!routeCheck.getAsBoolean()
                            || !TranscribeConfig.isRequestConfigStillValid(config, defaultGeminiModel, defaultPrompt)) {
                        failure = new IOException("Transcription configuration changed");
                    } else {
                        transcript = executeRequest(
                                sourceFile,
                                video,
                                config,
                                client,
                                extractorEngine,
                                wavTranscoder,
                                tempCacheDir,
                                handle,
                                deliveryCheck
                        );
                    }
                } catch (Exception e) {
                    failure = e;
                } finally {
                    handle.clearCall();
                }

                if (handle.isCancelled() || !ownerCheck.getAsBoolean()) {
                    handle.markFinished();
                    handle.notifyCancelledOnce();
                    return;
                }
                final String finalTranscript = transcript;
                final Exception finalFailure = failure;
                if (finalFailure != null) {
                    logRedactedFailure(config.getEffectiveProvider(), finalFailure);
                }
                // Keep handle registered in ACTIVE_HANDLES until the UI-thread delivery runnable
                // executes so cancelAll()/onAccountLogout() also intercepts queued UI results.
                try {
                    dispatcher.accept(() -> {
                        handle.markFinished();
                        if (finalFailure != null) {
                            if (handle.isCancelled() || !ownerCheck.getAsBoolean()) {
                                handle.notifyCancelledInlineOnce();
                                return;
                            }
                            if (!handle.tryClaimTerminalDispatch()) {
                                return;
                            }
                            invokeCallbackSafely(callback, null, finalFailure);
                        } else {
                            // Re-verify config epoch, provider/route eligibility, account ownership,
                            // and cancellation right on the UI thread before delivering a transcript.
                            if (!handle.isStillValidForDelivery()) {
                                handle.notifyCancelledInlineOnce();
                                return;
                            }
                            if (!handle.tryClaimTerminalDispatch()) {
                                return;
                            }
                            invokeCallbackSafely(callback, finalTranscript, null);
                        }
                    });
                } catch (Throwable dispatchErr) {
                    handle.markFinished();
                    FileLog.e("TranscribeClient dispatch error: " + dispatchErr.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException rejected) {
            // Mark finished (NOT cancelled) so caller UI receives the queue-full failure and clears loading state.
            handle.markFinished();
            dispatchImmediateFailure(handle, dispatcher, callback,
                    new IOException("Too many transcription requests queued; please retry shortly"));
        }
        return handle;
    }

    public static boolean isAccountStillActiveOwner(int accountId, long expectedUserId) {
        if (accountId < 0 || expectedUserId <= 0L) {
            return false;
        }
        try {
            UserConfig userConfig = UserConfig.getInstance(accountId);
            return userConfig != null
                    && userConfig.isClientActivated()
                    && userConfig.getClientUserId() == expectedUserId;
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static void dispatchImmediateFailure(
            RequestHandle handle,
            Consumer<Runnable> dispatcher,
            BiConsumer<String, Exception> callback,
            Exception error
    ) {
        dispatcher.accept(() -> {
            if (handle.isCancelled()) {
                handle.notifyCancelledInlineOnce();
                return;
            }
            if (!handle.tryClaimTerminalDispatch()) {
                return;
            }
            invokeCallbackSafely(callback, null, error);
        });
    }

    private static void invokeCallbackSafely(
            BiConsumer<String, Exception> callback,
            String text,
            Exception error
    ) {
        try {
            callback.accept(text, error);
        } catch (Throwable callbackError) {
            // Isolate callback failures so a throwing success handler never triggers a second error callback.
            FileLog.e("TranscribeClient callback error: " + callbackError.getClass().getSimpleName());
        }
    }

    public static String executeRequest(
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            File tempCacheDir
    ) throws IOException {
        return executeRequest(
                sourceFile,
                video,
                config,
                client,
                extractorEngine,
                AudioTrackExtractor::transcodeToWavWithAndroidMediaApis,
                tempCacheDir,
                null,
                null
        );
    }

    public static String executeRequest(
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            AudioTrackExtractor.WavTranscoder wavTranscoder,
            File tempCacheDir
    ) throws IOException {
        return executeRequest(
                sourceFile,
                video,
                config,
                client,
                extractorEngine,
                wavTranscoder,
                tempCacheDir,
                null,
                null
        );
    }

    private static String executeRequest(
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            AudioTrackExtractor.WavTranscoder wavTranscoder,
            File tempCacheDir,
            RequestHandle handle,
            BooleanSupplier preSendValidityCheck
    ) throws IOException {
        if (config == null) {
            throw new IOException("Transcription configuration is unavailable");
        }
        String validationError = validateConfigBeforeDispatch(config);
        if (validationError != null) {
            throw new IOException(validationError);
        }
        if (config.getEffectiveProvider() == TranscribeConfig.TRANSCRIBE_OPENAI) {
            AudioTrackExtractor.PreparedAudio prepared = AudioTrackExtractor.prepareAudioForOpenAi(
                    sourceFile, video, tempCacheDir, extractorEngine, wavTranscoder);
            String base64Audio = Base64.getEncoder().encodeToString(prepared.bytes());
            return requestOpenAiCompatible(base64Audio, prepared.format(), config, client, handle, preSendValidityCheck);
        }

        byte[] audioBytes = AudioTrackExtractor.readAudioBytes(sourceFile, video, tempCacheDir, extractorEngine);
        String base64Audio = Base64.getEncoder().encodeToString(audioBytes);

        switch (config.getEffectiveProvider()) {
            case TranscribeConfig.TRANSCRIBE_GEMINI:
                return requestGemini(base64Audio, video, config, client, handle, preSendValidityCheck);
            case TranscribeConfig.TRANSCRIBE_WORKERSAI:
            default:
                return requestWorkersAi(base64Audio, config, client, handle, preSendValidityCheck);
        }
    }

    private static Response executeGuardedHttpCall(
            OkHttpClient client,
            Request request,
            RequestHandle handle,
            BooleanSupplier preSendValidityCheck
    ) throws IOException {
        if (handle != null && handle.isCancelled()) {
            throw new IOException("Transcription request cancelled");
        }
        if (preSendValidityCheck != null && !preSendValidityCheck.getAsBoolean()) {
            throw new IOException("Transcription configuration changed");
        }
        Call call = client.newCall(request);
        if (handle != null) {
            handle.attachCall(call);
            if (handle.isCancelled()) {
                call.cancel();
                throw new IOException("Transcription request cancelled");
            }
        }
        return call.execute();
    }

    private static String validateConfigBeforeDispatch(TranscribeRequestConfig config) {
        if (config == null || !config.isThirdPartyAllowed()) {
            return "Third-party transcription is disabled";
        }
        switch (config.getEffectiveProvider()) {
            case TranscribeConfig.TRANSCRIBE_PREMIUM:
                return "Third-party transcription is disabled";
            case TranscribeConfig.TRANSCRIBE_GEMINI:
                if (config.getGeminiApiKey().isEmpty()) {
                    return safeString(R.string.GeminiApiKeyNotSet, "Gemini API key is not configured");
                }
                return null;
            case TranscribeConfig.TRANSCRIBE_OPENAI:
                if (config.isInvalidCustomBaseUrl()) {
                    return "Invalid OpenAI transcription base URL";
                }
                if (config.getOpenAiApiBase().isEmpty()
                        || config.getOpenAiModel().isEmpty()
                        || config.getOpenAiApiKey().isEmpty()) {
                    return safeString(R.string.OpenAiCredentialsNotSet, "OpenAI transcription credentials are not configured");
                }
                return null;
            case TranscribeConfig.TRANSCRIBE_WORKERSAI:
            default:
                if (config.getCfAccountId().isEmpty() || config.getCfApiToken().isEmpty()) {
                    return safeString(R.string.CloudflareCredentialsNotSet, "Cloudflare credentials are not configured");
                }
                return null;
        }
    }

    private static String requestWorkersAi(
            String base64Audio,
            TranscribeRequestConfig config,
            OkHttpClient client,
            RequestHandle handle,
            BooleanSupplier preSendValidityCheck
    ) throws IOException {
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host(CLOUDFLARE_HOST)
                .addPathSegment("client")
                .addPathSegment("v4")
                .addPathSegment("accounts")
                .addPathSegment(config.getCfAccountId())
                .addPathSegment("ai")
                .addPathSegment("run")
                .addPathSegment("@cf")
                .addPathSegment("openai")
                .addPathSegment("whisper-large-v3-turbo")
                .build();

        JsonObject payload = new JsonObject();
        payload.addProperty("audio", base64Audio);

        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + config.getCfApiToken())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();

        try (Response response = executeGuardedHttpCall(client, request, handle, preSendValidityCheck)) {
            int code = response.code();
            String body = readBodyString(response);
            if (!response.isSuccessful()) {
                throw new IOException("Workers AI transcription failed (HTTP " + code + ")");
            }
            JsonObject root = parseJsonObject(body, "Workers AI");
            boolean success = root.has("success")
                    && root.get("success").isJsonPrimitive()
                    && root.get("success").getAsBoolean();
            if (success && root.has("result") && root.get("result").isJsonObject()) {
                JsonObject result = root.getAsJsonObject("result");
                String text = getOptionalString(result, "text");
                if (text != null) {
                    return text.trim();
                }
            }
            throw new IOException("Workers AI transcription failed (status=" + code + ")");
        }
    }

    private static String requestGemini(
            String base64Audio,
            boolean video,
            TranscribeRequestConfig config,
            OkHttpClient client,
            RequestHandle handle,
            BooleanSupplier preSendValidityCheck
    ) throws IOException {
        String model = config.getGeminiModel().isEmpty()
                ? DEFAULT_GEMINI_MODEL_FALLBACK
                : config.getGeminiModel();
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host(GEMINI_BASE_HOST)
                .addPathSegment("v1beta")
                .addPathSegment("models")
                .addPathSegment(model + ":generateContent")
                .build();

        JsonObject textPart = new JsonObject();
        textPart.addProperty("text", config.getGeminiPrompt());

        JsonObject inlineData = new JsonObject();
        inlineData.addProperty("mimeType", video ? "audio/m4a" : "audio/ogg");
        inlineData.addProperty("data", base64Audio);

        JsonObject audioPart = new JsonObject();
        audioPart.add("inlineData", inlineData);

        JsonArray parts = new JsonArray();
        parts.add(textPart);
        parts.add(audioPart);

        JsonObject content = new JsonObject();
        content.add("parts", parts);

        JsonArray contents = new JsonArray();
        contents.add(content);

        JsonObject payload = new JsonObject();
        payload.add("contents", contents);

        Request request = new Request.Builder()
                .url(url)
                .header("x-goog-api-key", config.getGeminiApiKey())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();

        try (Response response = executeGuardedHttpCall(client, request, handle, preSendValidityCheck)) {
            int code = response.code();
            String body = readBodyString(response);
            if (!response.isSuccessful()) {
                throw new IOException("Gemini transcription failed (HTTP " + code + ")");
            }
            JsonObject root = parseJsonObject(body, "Gemini");
            JsonArray candidates = getOptionalArray(root, "candidates");
            if (candidates != null && candidates.size() > 0 && candidates.get(0).isJsonObject()) {
                JsonObject first = candidates.get(0).getAsJsonObject();
                JsonObject candidateContent = getOptionalObject(first, "content");
                JsonArray candidateParts = candidateContent != null ? getOptionalArray(candidateContent, "parts") : null;
                if (candidateParts != null) {
                    for (JsonElement element : candidateParts) {
                        if (element != null && element.isJsonObject()) {
                            String text = getOptionalString(element.getAsJsonObject(), "text");
                            if (text != null && !text.trim().isEmpty()) {
                                return text.trim();
                            }
                        }
                    }
                }
                String finishReason = getOptionalString(first, "finishReason");
                if (finishReason != null && !finishReason.isEmpty()) {
                    throw new IOException("Gemini response contained no text (finishReason=" + sanitizeShortToken(finishReason) + ")");
                }
                throw new IOException("Gemini response contained no text");
            }
            JsonObject promptFeedback = getOptionalObject(root, "promptFeedback");
            if (promptFeedback != null) {
                String blockReason = getOptionalString(promptFeedback, "blockReason");
                throw new IOException("Gemini request blocked" + (blockReason != null ? " (" + sanitizeShortToken(blockReason) + ")" : ""));
            }
            throw new IOException("Invalid or empty response from Gemini API");
        }
    }

    private static String requestOpenAiCompatible(
            String base64Audio,
            String audioFormat,
            TranscribeRequestConfig config,
            OkHttpClient client,
            RequestHandle handle,
            BooleanSupplier preSendValidityCheck
    ) throws IOException {
        String endpointUrl = config.getOpenAiApiBase() + "/chat/completions";
        HttpUrl parsedUrl = HttpUrl.parse(endpointUrl);
        if (parsedUrl == null) {
            throw new IOException("Invalid OpenAI transcription base URL");
        }

        JsonObject textPart = new JsonObject();
        textPart.addProperty("type", "text");
        textPart.addProperty("text", config.getOpenAiPrompt());

        JsonObject inputAudio = new JsonObject();
        inputAudio.addProperty("data", base64Audio);
        inputAudio.addProperty("format", audioFormat);

        JsonObject audioPart = new JsonObject();
        audioPart.addProperty("type", "input_audio");
        audioPart.add("input_audio", inputAudio);

        JsonArray contentParts = new JsonArray();
        contentParts.add(textPart);
        contentParts.add(audioPart);

        JsonObject userMessage = new JsonObject();
        userMessage.addProperty("role", "user");
        userMessage.add("content", contentParts);

        JsonArray messages = new JsonArray();
        messages.add(userMessage);

        JsonObject payload = new JsonObject();
        payload.addProperty("model", config.getOpenAiModel());
        if (config.getOpenAiModel().toLowerCase(Locale.ROOT).startsWith("gpt")) {
            JsonArray modalities = new JsonArray();
            modalities.add("text");
            payload.add("modalities", modalities);
        }
        payload.add("messages", messages);

        Request request = new Request.Builder()
                .url(parsedUrl)
                .header("Authorization", "Bearer " + config.getOpenAiApiKey())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();

        try (Response response = executeGuardedHttpCall(client, request, handle, preSendValidityCheck)) {
            int code = response.code();
            String body = readBodyString(response);
            if (!response.isSuccessful()) {
                throw new IOException("OpenAI transcription failed (HTTP " + code + ")");
            }
            JsonObject root = parseJsonObject(body, "OpenAI");
            JsonArray choices = getOptionalArray(root, "choices");
            if (choices != null && choices.size() > 0 && choices.get(0).isJsonObject()) {
                JsonObject firstChoice = choices.get(0).getAsJsonObject();
                JsonObject message = getOptionalObject(firstChoice, "message");
                String content = message != null ? getOptionalString(message, "content") : null;
                if (content != null && !content.trim().isEmpty()) {
                    return content.trim();
                }
                String finishReason = getOptionalString(firstChoice, "finishReason");
                if (finishReason != null && !finishReason.isEmpty()) {
                    throw new IOException("OpenAI response contained no text (finishReason=" + sanitizeShortToken(finishReason) + ")");
                }
                throw new IOException("OpenAI response contained no text");
            }
            throw new IOException("Invalid or empty response from OpenAI API");
        }
    }

    private static String readBodyString(Response response) throws IOException {
        ResponseBody body = response.body();
        return body != null ? body.string() : "";
    }

    private static JsonObject parseJsonObject(String raw, String providerLabel) throws IOException {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IOException("Empty response from " + providerLabel + " API");
        }
        try {
            JsonElement element = JsonParser.parseString(raw);
            if (element != null && element.isJsonObject()) {
                return element.getAsJsonObject();
            }
        } catch (RuntimeException ignore) {
        }
        throw new IOException("Malformed JSON response from " + providerLabel + " API");
    }

    private static JsonObject getOptionalObject(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonObject()) {
            return null;
        }
        return obj.getAsJsonObject(key);
    }

    private static JsonArray getOptionalArray(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonArray()) {
            return null;
        }
        return obj.getAsJsonArray(key);
    }

    private static String getOptionalString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) {
            return null;
        }
        try {
            return obj.get(key).getAsString();
        } catch (RuntimeException ignore) {
            return null;
        }
    }

    private static String sanitizeShortToken(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() > 40) {
            trimmed = trimmed.substring(0, 40);
        }
        return trimmed.replaceAll("[^A-Za-z0-9_.-]", "");
    }

    private static void logRedactedFailure(int provider, Exception e) {
        try {
            FileLog.e("TranscribeClient failed (provider=" + provider + ", type="
                    + (e != null ? e.getClass().getSimpleName() : "unknown") + ")");
        } catch (Throwable ignore) {
        }
    }

    private static String resolveDefaultGeminiModel() {
        try {
            String value = getString(R.string.LlmModelNameDefault);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        } catch (Throwable ignore) {
        }
        return DEFAULT_GEMINI_MODEL_FALLBACK;
    }

    private static String safeString(int resId, String fallback) {
        try {
            String value = getString(resId);
            if (value != null && !value.trim().isEmpty()) {
                return value;
            }
        } catch (Throwable ignore) {
        }
        return fallback;
    }
}
