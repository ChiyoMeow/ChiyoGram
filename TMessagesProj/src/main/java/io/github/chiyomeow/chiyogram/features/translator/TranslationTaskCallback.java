package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Lifecycle-aware delivery callback for tasks executed by {@link TranslationDispatcher}.
 *
 * <p>Guarantees delivered on the dispatcher's result executor (UI thread in production):
 * <ul>
 *     <li>Exactly one of {@link #onSuccess(Object)}, {@link #onError(TranslationException)}, or
 *     {@link #onCancelled()} is invoked per task.</li>
 *     <li>{@link #onFinished()} is invoked exactly once immediately afterward for deterministic UI
 *     cleanup (for example clearing loading indicators).</li>
 *     <li>If the task is cancelled, its scope is destroyed, or its pinned account logs out / is
 *     reused before delivery runs, {@link #onSuccess(Object)} and {@link #onError(TranslationException)}
 *     are suppressed and {@link #onCancelled()} + {@link #onFinished()} run instead.</li>
 * </ul>
 */
public interface TranslationTaskCallback<T> {

    void onSuccess(T result);

    void onError(TranslationException error);

    default void onCancelled() {
    }

    default void onFinished() {
    }
}
