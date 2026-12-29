package io.github.chiyomeow.chiyogram.settings.components.translator;

import static android.view.View.OVER_SCROLL_NEVER;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmModelUtil;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.llm.net.LlmResponse;
import io.github.chiyomeow.chiyogram.features.llm.net.OpenAICompatClient;
import io.github.chiyomeow.chiyogram.features.llm.net.VertexGeminiClient;
import io.github.chiyomeow.chiyogram.features.llm.ui.LlmEditTextFactory;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;

/**
 * Searchable LLM model picker & connection test dialog extracted from legacy
 * {@code NekoTranslatorSettingsActivity}.
 *
 * <p>Binds both model discovery and connection test HTTP requests to cooperative
 * {@link TranslationCancellationToken}s via {@link AsyncGuard} so dismissing the dialog or
 * destroying the parent fragment aborts in-flight HTTP calls immediately and guarantees zero
 * stale UI write-backs.
 */
public final class LlmModelPickerDialog {

    private static final int ITEM_TYPE_DEFAULT = 0;
    private static final int ITEM_TYPE_MODEL = 1;
    private static final int ITEM_TYPE_LOADING = 2;
    private static final int ITEM_TYPE_ERROR = 3;
    private static final int ITEM_TYPE_ERROR_DETAIL = 4;

    private record ModelDialogItem(int type, String text, String value) {
    }

    /**
     * Pure-JVM lifecycle guard tracking active fetch/test requests so closing the dialog or
     * starting a newer request cancels prior in-flight HTTP calls and suppresses stale callbacks.
     */
    public static final class AsyncGuard {
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicReference<TranslationCancellationToken> activeFetch = new AtomicReference<>();
        private final AtomicReference<TranslationCancellationToken> activeTest = new AtomicReference<>();

        public boolean isClosed() {
            return closed.get();
        }

        @Nullable
        public TranslationCancellationToken beginFetch() {
            if (closed.get()) {
                return null;
            }
            TranslationCancellationToken next = new TranslationCancellationToken();
            TranslationCancellationToken prev = activeFetch.getAndSet(next);
            if (prev != null) {
                prev.cancel();
            }
            if (closed.get()) {
                next.cancel();
                activeFetch.compareAndSet(next, null);
                return null;
            }
            return next;
        }

        @Nullable
        public TranslationCancellationToken beginTest() {
            if (closed.get()) {
                return null;
            }
            TranslationCancellationToken next = new TranslationCancellationToken();
            TranslationCancellationToken prev = activeTest.getAndSet(next);
            if (prev != null) {
                prev.cancel();
            }
            if (closed.get()) {
                next.cancel();
                activeTest.compareAndSet(next, null);
                return null;
            }
            return next;
        }

        public boolean isFetchResultDeliverable(@Nullable TranslationCancellationToken token) {
            return token != null && !closed.get() && !token.isCancelled() && activeFetch.get() == token;
        }

        public boolean isTestResultDeliverable(@Nullable TranslationCancellationToken token) {
            return token != null && !closed.get() && !token.isCancelled() && activeTest.get() == token;
        }

        public void closeAll() {
            closed.set(true);
            TranslationCancellationToken fetch = activeFetch.getAndSet(null);
            if (fetch != null) {
                fetch.cancel();
            }
            TranslationCancellationToken test = activeTest.getAndSet(null);
            if (test != null) {
                test.cancel();
            }
        }
    }

    /**
     * Handle returned to the hosting fragment so {@code onFragmentDestroy()} can cancel in-flight
     * requests and dismiss open dialogs deterministically.
     */
    public static final class Session {
        private final AsyncGuard guard;
        private final AlertDialog dialog;
        private final AtomicReference<AlertDialog> testResultDialog;

        Session(AsyncGuard guard, AlertDialog dialog, AtomicReference<AlertDialog> testResultDialog) {
            this.guard = guard;
            this.dialog = dialog;
            this.testResultDialog = testResultDialog;
        }

        public void dismissAndCancel() {
            guard.closeAll();
            AlertDialog res = testResultDialog.getAndSet(null);
            if (res != null) {
                try {
                    res.dismiss();
                } catch (Throwable ignore) {
                }
            }
            try {
                if (dialog != null && dialog.isShowing()) {
                    dialog.dismiss();
                }
            } catch (Throwable ignore) {
            }
        }
    }

    private LlmModelPickerDialog() {
    }

    // ---- Pure-JVM helpers ----

    public static String formatModelNameForList(@Nullable String modelName) {
        if (modelName == null || modelName.isEmpty()) {
            return "";
        }
        String s = modelName.trim();
        final int max = 28;
        return s.length() <= max ? s : s.substring(0, max) + "\u2026";
    }

    public static void sortModelsForProvider(int preset, List<String> models) {
        if (models == null || preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM) {
            return;
        }
        if (preset == LlmPresetRegistry.OPENROUTER) {
            models.sort((a, b) -> {
                boolean aFree = LlmModelUtil.isOpenRouterFreeModel(a);
                boolean bFree = LlmModelUtil.isOpenRouterFreeModel(b);
                if (aFree != bFree) {
                    return aFree ? -1 : 1;
                }
                return a.compareToIgnoreCase(b);
            });
        } else {
            models.sort(String::compareToIgnoreCase);
        }
    }

    public static List<String> filterModels(
            List<String> allModels,
            @Nullable String query,
            @Nullable String pinnedDefaultModel
    ) {
        List<String> result = new ArrayList<>();
        if (allModels == null) {
            return result;
        }
        String normalized = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String[] parts = normalized.isEmpty() ? new String[0] : normalized.split("\\s+");
        for (String model : allModels) {
            if (model == null || model.isEmpty()) {
                continue;
            }
            if (pinnedDefaultModel != null && !pinnedDefaultModel.isEmpty() && model.equals(pinnedDefaultModel)) {
                continue;
            }
            String lower = model.toLowerCase(Locale.ROOT);
            boolean match = true;
            for (String p : parts) {
                if (!p.isEmpty() && !lower.contains(p)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                result.add(model);
            }
        }
        return result;
    }

    public static boolean isSelectableModel(@Nullable String modelName, @Nullable Set<String> forceEnabledModels) {
        String normalized = modelName != null ? modelName.trim().toLowerCase(Locale.ROOT) : "";
        if (forceEnabledModels != null && forceEnabledModels.contains(normalized)) {
            return true;
        }
        return LlmModelUtil.isTextGenerationModel(modelName);
    }

    // ---- Android UI dialog ----

    @Nullable
    @SuppressLint("NotifyDataSetChanged")
    public static Session show(
            BaseFragment fragment,
            @Nullable Runnable onModelSaved
    ) {
        if (fragment == null) {
            return null;
        }
        Context context = fragment.getParentActivity();
        if (context == null) {
            return null;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        int preset = LlmConfig.getActivePreset();
        LlmConfig.BaseUrlResolution baseUrlResolution = LlmConfig.resolveBaseUrl(preset);
        String baseUrl = baseUrlResolution.effectiveUrl();
        String apiKey = LlmConfig.getFirstApiKey(preset);
        String defaultModel = LlmConfig.getDefaultModelName(preset);
        String initialText = LlmConfig.getEffectiveModelName(preset);
        final boolean pinDefaultModel = preset == LlmPresetRegistry.CUSTOM
                ? (baseUrlResolution.state() == LlmConfig.BaseUrlState.USE_DEFAULT && !TextUtils.isEmpty(defaultModel))
                : !TextUtils.isEmpty(defaultModel);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        final int dialogSideInsetDp = 24;
        final int listCellSideInsetDp = 20;
        final int listSidePaddingPx = dp(Math.max(0, dialogSideInsetDp - listCellSideInsetDp));

        EditTextBoldCursor editText = LlmEditTextFactory.createAndSetupEditText(
                context,
                resourcesProvider,
                initialText,
                getString(R.string.LlmModelName),
                EditorInfo.IME_ACTION_DONE,
                false
        );
        container.addView(editText, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, dialogSideInsetDp, 0, dialogSideInsetDp, 0));

        RecyclerListView listView = new RecyclerListView(context);
        listView.setOverScrollMode(OVER_SCROLL_NEVER);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setPadding(listSidePaddingPx, 0, listSidePaddingPx, dp(8));
        container.addView(listView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f, 0, -12, 0, 0));

        AsyncGuard guard = new AsyncGuard();
        ArrayList<String> allModels = new ArrayList<>();
        ArrayList<ModelDialogItem> items = new ArrayList<>();
        String[] rawError = new String[]{null};
        boolean[] isLoading = new boolean[]{false};
        boolean[] userEdited = new boolean[]{false};
        boolean[] suppressWatcher = new boolean[]{false};
        String[] currentQuery = new String[]{""};
        HashSet<String> forceEnabledModels = new HashSet<>();
        AtomicReference<AlertDialog> testResultDialog = new AtomicReference<>();

        Runnable rebuildItems = () -> {
            if (guard.isClosed()) {
                return;
            }
            String q = editText.getText() != null ? editText.getText().toString().trim() : "";
            if (!userEdited[0]) {
                q = "";
            }
            q = q.toLowerCase(Locale.ROOT);
            currentQuery[0] = q;
            items.clear();
            if (pinDefaultModel) {
                items.add(new ModelDialogItem(ITEM_TYPE_DEFAULT, defaultModel, getString(R.string.Default)));
            }

            if (isLoading[0]) {
                items.add(new ModelDialogItem(ITEM_TYPE_LOADING, getString(R.string.Loading), null));
                if (listView.getAdapter() != null) {
                    listView.getAdapter().notifyDataSetChanged();
                }
                return;
            }

            if (rawError[0] != null) {
                if (!TextUtils.isEmpty(apiKey)) {
                    items.add(new ModelDialogItem(ITEM_TYPE_ERROR, getString(R.string.LlmModelsLoadFailed), null));
                }
                items.add(new ModelDialogItem(ITEM_TYPE_ERROR_DETAIL, rawError[0], null));
                if (listView.getAdapter() != null) {
                    listView.getAdapter().notifyDataSetChanged();
                }
                return;
            }

            for (String model : filterModels(allModels, q, pinDefaultModel ? defaultModel : null)) {
                items.add(new ModelDialogItem(ITEM_TYPE_MODEL, model, null));
            }
            if (listView.getAdapter() != null) {
                listView.getAdapter().notifyDataSetChanged();
            }
        };

        RecyclerListView.SelectionAdapter adapter = new RecyclerListView.SelectionAdapter() {
            @Override
            public boolean isEnabled(RecyclerView.ViewHolder holder) {
                int position = holder.getAdapterPosition();
                if (position < 0 || position >= items.size()) {
                    return false;
                }
                return isSelectableItem(items.get(position), forceEnabledModels);
            }

            @Override
            public int getItemCount() {
                return items.size();
            }

            @Override
            public int getItemViewType(int position) {
                if (position < 0 || position >= items.size()) {
                    return 0;
                }
                return items.get(position).type == ITEM_TYPE_ERROR_DETAIL ? 2 : 0;
            }

            @NonNull
            @Override
            public RecyclerListView.Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View view;
                if (viewType == 0) {
                    TextSettingsCell cell = new TextSettingsCell(context, listCellSideInsetDp, resourcesProvider);
                    cell.setBackgroundColor(Theme.getColor(Theme.key_dialogBackground, resourcesProvider));
                    view = cell;
                } else {
                    TextInfoPrivacyCell cell = new TextInfoPrivacyCell(context, listCellSideInsetDp, resourcesProvider);
                    cell.setBackgroundColor(Theme.getColor(Theme.key_dialogBackground, resourcesProvider));
                    cell.setTextColorByKey(Theme.key_dialogTextGray3);
                    view = cell;
                }
                view.setLayoutParams(new RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
                return new RecyclerListView.Holder(view);
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                ModelDialogItem item = items.get(position);
                boolean divider = position < items.size() - 1;
                String query = currentQuery[0];
                int highlightColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
                if (holder.itemView instanceof TextSettingsCell cell) {
                    boolean enabled = isSelectableItem(item, forceEnabledModels);
                    cell.setTextColor(Theme.getColor(
                            enabled ? Theme.key_windowBackgroundWhiteBlackText : Theme.key_windowBackgroundWhiteGrayText,
                            resourcesProvider));
                    cell.setTextValueColor(Theme.getColor(
                            enabled ? Theme.key_windowBackgroundWhiteValueText : Theme.key_windowBackgroundWhiteGrayText,
                            resourcesProvider));
                    cell.setEnabled(enabled);
                    if (item.type == ITEM_TYPE_DEFAULT) {
                        CharSequence text = formatModelNameForList(item.text);
                        if (enabled) {
                            text = highlightQueryInText(text, query, highlightColor);
                        }
                        cell.setTextAndValue(text, item.value, divider);
                        cell.setIcon(0);
                    } else if (item.type == ITEM_TYPE_LOADING) {
                        cell.setText(item.text, divider);
                        cell.setIcon(0);
                    } else if (item.type == ITEM_TYPE_MODEL) {
                        CharSequence text = enabled ? highlightQueryInText(item.text, query, highlightColor) : item.text;
                        cell.setText(text, divider);
                        cell.setIcon(0);
                    } else {
                        cell.setText(item.text, divider);
                        cell.setIcon(item.type == ITEM_TYPE_ERROR ? R.drawable.msg_retry : 0);
                    }
                } else if (holder.itemView instanceof TextInfoPrivacyCell cell) {
                    cell.setText(item.text);
                }
            }
        };

        listView.setAdapter(adapter);

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.LlmModelName));
        final int screenHeightDp = (int) (AndroidUtilities.displaySize.y / AndroidUtilities.density);
        final int viewHeightDp = Math.max(320, Math.min(600, (int) (screenHeightDp * 0.6f)));
        builder.setView(container, viewHeightDp);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), null);
        builder.setNeutralButton(getString(R.string.LlmTest), null);
        AlertDialog dialog = builder.create();

        Runnable loadModels = () -> {
            if (isLoading[0] || guard.isClosed()) {
                return;
            }
            if (baseUrlResolution.isInvalidPersisted()) {
                allModels.clear();
                rawError[0] = baseUrlResolution.errorMessage();
                rebuildItems.run();
                return;
            }
            if (preset != LlmPresetRegistry.GOOGLE_AGENT_PLATFORM && TextUtils.isEmpty(apiKey)) {
                allModels.clear();
                rawError[0] = getString(R.string.ApiKeyNotSet);
                rebuildItems.run();
                return;
            }
            TranslationCancellationToken fetchToken = guard.beginFetch();
            if (fetchToken == null) {
                return;
            }
            isLoading[0] = true;
            rawError[0] = null;
            allModels.clear();
            rebuildItems.run();

            Utilities.globalQueue.postRunnable(() -> {
                if (fetchToken.isCancelled()) {
                    return;
                }
                LlmResponse<List<String>> res = preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM
                        ? VertexGeminiClient.getModels()
                        : OpenAICompatClient.fetchModels(baseUrl, apiKey, fetchToken::registerOnCancel);
                AndroidUtilities.runOnUIThread(() -> {
                    if (!guard.isFetchResultDeliverable(fetchToken) || !dialog.isShowing()) {
                        return;
                    }
                    isLoading[0] = false;
                    if (res.isSuccess() && res.data() != null) {
                        allModels.addAll(res.data());
                        sortModelsForProvider(preset, allModels);
                    } else {
                        rawError[0] = res.error() != null ? res.error() : getString(R.string.UnknownError);
                    }
                    rebuildItems.run();
                });
            });
        };

        listView.setOnItemClickListener((view, position, x, y) -> {
            if (position < 0 || position >= items.size()) {
                return;
            }
            ModelDialogItem item = items.get(position);
            if (item.type == ITEM_TYPE_MODEL || item.type == ITEM_TYPE_DEFAULT) {
                if (!isSelectableItem(item, forceEnabledModels)) {
                    return;
                }
                suppressWatcher[0] = true;
                editText.setText(item.text);
                editText.setSelection(editText.length());
                suppressWatcher[0] = false;
                userEdited[0] = false;
                rebuildItems.run();
            } else if (item.type == ITEM_TYPE_ERROR) {
                loadModels.run();
            }
        });

        listView.setOnItemLongClickListener((view, position) -> {
            if (position < 0 || position >= items.size()) {
                return false;
            }
            ModelDialogItem item = items.get(position);
            if ((item.type != ITEM_TYPE_MODEL && item.type != ITEM_TYPE_DEFAULT)
                    || LlmModelUtil.isTextGenerationModel(item.text)) {
                return false;
            }
            String model = item.text != null ? item.text.trim().toLowerCase(Locale.ROOT) : "";
            if (!forceEnabledModels.add(model)) {
                return false;
            }
            adapter.notifyItemChanged(position);
            return true;
        });

        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (suppressWatcher[0]) {
                    return;
                }
                userEdited[0] = true;
                rebuildItems.run();
            }
        });

        final ScrollView[] contentScrollView = new ScrollView[]{null};
        final ViewTreeObserver.OnGlobalLayoutListener[] globalLayoutListener = new ViewTreeObserver.OnGlobalLayoutListener[]{null};

        dialog.setOnShowListener(d -> {
            AndroidUtilities.runOnUIThread(() -> {
                if (!guard.isClosed() && dialog.isShowing()) {
                    editText.requestFocus();
                    editText.setSelection(editText.length());
                }
            }, 250);

            container.post(() -> {
                ViewParent parent = container.getParent();
                if (!(parent instanceof ViewGroup scrollContainer)) {
                    return;
                }
                ViewParent scrollParent = scrollContainer.getParent();
                if (!(scrollParent instanceof ScrollView scrollView)) {
                    return;
                }
                contentScrollView[0] = scrollView;
                globalLayoutListener[0] = () -> {
                    if (scrollView.getHeight() <= 0) {
                        return;
                    }
                    int editHeight = editText.getMeasuredHeight();
                    if (editHeight <= 0) {
                        return;
                    }
                    int maxListHeight = scrollView.getHeight() - editHeight;
                    if (maxListHeight <= 0) {
                        return;
                    }
                    int listPaddingTop = listView.getPaddingTop();
                    int listPaddingBottom = listView.getPaddingBottom();
                    int maxCellsArea = maxListHeight - listPaddingTop - listPaddingBottom;
                    if (maxCellsArea <= 0) {
                        return;
                    }
                    int cellHeight = 0;
                    View sampleChild = listView.getChildAt(0);
                    if (sampleChild != null) {
                        cellHeight = sampleChild.getMeasuredHeight();
                    }
                    if (cellHeight <= 0) {
                        cellHeight = dp(50) + (items.size() > 1 ? 1 : 0);
                    }
                    int rows = Math.max(1, maxCellsArea / cellHeight);
                    int desiredListHeight = rows * cellHeight + listPaddingTop + listPaddingBottom;

                    ViewGroup.LayoutParams rawListLp = listView.getLayoutParams();
                    if (rawListLp instanceof LinearLayout.LayoutParams listLp) {
                        if (listLp.height != desiredListHeight || listLp.weight != 0f) {
                            listLp.height = desiredListHeight;
                            listLp.weight = 0f;
                            listView.setLayoutParams(listLp);
                        }
                    } else if (rawListLp != null && rawListLp.height != desiredListHeight) {
                        rawListLp.height = desiredListHeight;
                        listView.setLayoutParams(rawListLp);
                    }

                    int desiredContainerHeight = Math.min(scrollView.getHeight(), editHeight + desiredListHeight);
                    ViewGroup.LayoutParams rawContainerLp = container.getLayoutParams();
                    if (rawContainerLp != null && rawContainerLp.height != desiredContainerHeight) {
                        rawContainerLp.height = desiredContainerHeight;
                        container.setLayoutParams(rawContainerLp);
                    }
                    if (scrollView.getScrollY() != 0) {
                        scrollView.scrollTo(0, 0);
                    }
                };
                scrollView.getViewTreeObserver().addOnGlobalLayoutListener(globalLayoutListener[0]);
                globalLayoutListener[0].onGlobalLayout();
            });
            loadModels.run();
        });

        fragment.showDialog(dialog, d -> {
            guard.closeAll();
            AlertDialog rDialog = testResultDialog.getAndSet(null);
            if (rDialog != null) {
                try {
                    rDialog.dismiss();
                } catch (Throwable ignore) {
                }
            }
            ScrollView scrollView = contentScrollView[0];
            ViewTreeObserver.OnGlobalLayoutListener listener = globalLayoutListener[0];
            if (scrollView != null && listener != null) {
                try {
                    ViewTreeObserver observer = scrollView.getViewTreeObserver();
                    if (observer.isAlive()) {
                        observer.removeOnGlobalLayoutListener(listener);
                    }
                } catch (Exception ignore) {
                }
            }
        });

        View okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (okButton != null) {
            okButton.setOnClickListener(v -> {
                String value = editText.getText() != null ? editText.getText().toString().trim() : "";
                if (value.isEmpty() || value.equals(defaultModel)) {
                    value = "";
                }
                LlmConfig.setSavedModelName(preset, value);
                if (onModelSaved != null) {
                    onModelSaved.run();
                }
                dialog.dismiss();
            });
        }

        View testButtonView = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (testButtonView instanceof TextView testButton) {
            testButton.setOnClickListener(v -> {
                TranslationCancellationToken testToken = guard.beginTest();
                if (testToken == null) {
                    return;
                }
                String value = editText.getText() != null ? editText.getText().toString().trim() : "";
                String modelToTest = value.isEmpty() ? defaultModel : value;
                testButton.setEnabled(false);
                String originalText = testButton.getText() != null ? testButton.getText().toString() : "";
                testButton.setText(getString(R.string.Loading));

                Utilities.globalQueue.postRunnable(() -> {
                    if (testToken.isCancelled()) {
                        return;
                    }
                    LlmResponse<String> res = baseUrlResolution.isInvalidPersisted()
                            ? new LlmResponse<>(null, baseUrlResolution.errorMessage(), 0, 0)
                            : (preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM
                                    ? VertexGeminiClient.testGenerateContent(baseUrl, apiKey, modelToTest, testToken::registerOnCancel)
                                    : OpenAICompatClient.testChatCompletions(baseUrl, apiKey, modelToTest, testToken::registerOnCancel));
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!guard.isTestResultDeliverable(testToken) || !dialog.isShowing()) {
                            return;
                        }
                        testButton.setEnabled(true);
                        testButton.setText(originalText);

                        AlertDialog.Builder rBuilder = new AlertDialog.Builder(context, resourcesProvider);
                        rBuilder.setTitle(getString(R.string.LlmTest));
                        SpannableStringBuilder message = new SpannableStringBuilder();
                        message.append(getString(R.string.LlmModelName)).append(": ").append(modelToTest).append('\n');
                        int httpCode = res.httpCode();
                        message.append(getString(R.string.LlmTestResultHttpStatusCode)).append(": ")
                                .append(httpCode > 0 ? String.valueOf(httpCode) : "N/A").append('\n');
                        message.append(getString(R.string.LlmTestResultDuration)).append(": ")
                                .append(String.valueOf(res.durationMs())).append(" ms").append("\n\n");
                        if (res.isSuccess()) {
                            message.append(getString(R.string.LlmTestResultResponse)).append(":\n")
                                    .append(res.data() != null ? res.data() : getString(R.string.OK));
                        } else {
                            message.append(getString(R.string.ErrorOccurred)).append('\n')
                                    .append(res.error() != null ? res.error() : getString(R.string.UnknownError));
                        }
                        rBuilder.setMessage(message);
                        rBuilder.setPositiveButton(getString(R.string.OK), null);

                        AlertDialog previousDialog = testResultDialog.getAndSet(null);
                        if (previousDialog != null) {
                            try {
                                previousDialog.dismiss();
                            } catch (Throwable ignore) {
                            }
                        }
                        AlertDialog resultDialog = rBuilder.create();
                        testResultDialog.set(resultDialog);
                        resultDialog.setCanceledOnTouchOutside(true);
                        resultDialog.setOnDismissListener(d2 -> testResultDialog.compareAndSet(resultDialog, null));
                        resultDialog.show();
                    });
                });
            });
        }

        return new Session(guard, dialog, testResultDialog);
    }

    private static boolean isSelectableItem(ModelDialogItem item, Set<String> forceEnabledModels) {
        if (item.type == ITEM_TYPE_ERROR) {
            return true;
        }
        if (item.type != ITEM_TYPE_MODEL && item.type != ITEM_TYPE_DEFAULT) {
            return false;
        }
        return isSelectableModel(item.text, forceEnabledModels);
    }

    private static CharSequence highlightQueryInText(CharSequence text, String query, int highlightColor) {
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(query)) {
            return text;
        }
        String normalizedQuery = query.toLowerCase(Locale.ROOT).trim();
        if (normalizedQuery.isEmpty()) {
            return text;
        }
        String lowerText = text.toString().toLowerCase(Locale.ROOT);
        String[] parts = normalizedQuery.split("\\s+");
        SpannableStringBuilder highlighted = null;
        for (String p : parts) {
            if (p.isEmpty()) {
                continue;
            }
            int idx = 0;
            while (true) {
                int found = lowerText.indexOf(p, idx);
                if (found == -1) {
                    break;
                }
                if (highlighted == null) {
                    highlighted = new SpannableStringBuilder(text);
                }
                try {
                    highlighted.setSpan(
                            new ForegroundColorSpan(highlightColor),
                            found,
                            found + p.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    );
                } catch (Exception ignore) {
                }
                idx = found + p.length();
            }
        }
        return highlighted != null ? highlighted : text;
    }
}
