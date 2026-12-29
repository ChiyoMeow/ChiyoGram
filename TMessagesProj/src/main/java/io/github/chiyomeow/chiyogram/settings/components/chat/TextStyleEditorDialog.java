package io.github.chiyomeow.chiyogram.settings.components.chat;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.TextStyleSpan;
import org.telegram.ui.Components.TypefaceSpan;

import java.util.ArrayList;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.features.messages.menus.TextStyleConfig;

/**
 * Drag-to-reorder and toggle dialog for the 13 text formatting menu items backed directly by
 * {@link TextStyleConfig}.
 */
public final class TextStyleEditorDialog {

    private TextStyleEditorDialog() {
    }

    /**
     * Pure list-reordering helper used by {@link ItemTouchHelper} and JVM tests.
     */
    public static boolean moveItem(List<String> list, int fromPosition, int toPosition) {
        if (list == null || fromPosition < 0 || toPosition < 0
                || fromPosition >= list.size() || toPosition >= list.size()
                || fromPosition == toPosition) {
            return false;
        }
        String moved = list.remove(fromPosition);
        list.add(toPosition, moved);
        return true;
    }

    @SuppressLint("NotifyDataSetChanged")
    public static void show(BaseFragment fragment, @Nullable Runnable onChanged) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        ArrayList<String> workingOrder = new ArrayList<>(TextStyleConfig.getOrderedStyleIds());

        RecyclerView rv = new RecyclerView(context);
        rv.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));

        class StyleViewHolder extends RecyclerView.ViewHolder {
            final TextCheckCell cell;

            StyleViewHolder(TextCheckCell cell) {
                super(cell);
                this.cell = cell;
            }
        }

        class StyleAdapter extends RecyclerView.Adapter<StyleViewHolder> {
            @NonNull
            @Override
            public StyleViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                TextCheckCell cell = new TextCheckCell(context, resourcesProvider);
                cell.setBackground(Theme.getSelectorDrawable(false));
                return new StyleViewHolder(cell);
            }

            @Override
            public void onBindViewHolder(@NonNull StyleViewHolder holder, int position) {
                String styleId = workingOrder.get(position);
                holder.cell.setTextAndCheck(buildStyledLabel(styleId), TextStyleConfig.isStyleEnabled(styleId), false);
                holder.cell.setOnClickListener(v -> {
                    int pos = holder.getAdapterPosition();
                    if (pos < 0 || pos >= workingOrder.size()) {
                        return;
                    }
                    String clickedId = workingOrder.get(pos);
                    ConfigKey.BooleanKey toggleKey = TextStyleConfig.getToggleKeyForId(clickedId);
                    if (toggleKey != null) {
                        boolean next = toggleKey.toggle();
                        holder.cell.setChecked(next);
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                        if (onChanged != null) {
                            onChanged.run();
                        }
                    }
                });
            }

            @Override
            public int getItemCount() {
                return workingOrder.size();
            }
        }

        StyleAdapter adapter = new StyleAdapter();
        rv.setAdapter(adapter);

        ItemTouchHelper touchHelper = new ItemTouchHelper(new ItemTouchHelper.Callback() {
            @Override
            public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                return makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0);
            }

            @Override
            public boolean onMove(
                    @NonNull RecyclerView recyclerView,
                    @NonNull RecyclerView.ViewHolder viewHolder,
                    @NonNull RecyclerView.ViewHolder target
            ) {
                int from = viewHolder.getAdapterPosition();
                int to = target.getAdapterPosition();
                if (moveItem(workingOrder, from, to)) {
                    adapter.notifyItemMoved(from, to);
                    return true;
                }
                return false;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }
        });
        touchHelper.attachToRecyclerView(rv);

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.TextStyle));
        builder.setView(rv);
        builder.setPositiveButton(getString(R.string.OK), (d, which) -> {
            TextStyleConfig.saveOrder(workingOrder);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            if (onChanged != null) {
                onChanged.run();
            }
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setNeutralButton(getString(R.string.Reset), (d, which) -> {
            TextStyleConfig.resetOrder();
            workingOrder.clear();
            workingOrder.addAll(TextStyleConfig.getOrderedStyleIds());
            adapter.notifyDataSetChanged();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            if (onChanged != null) {
                onChanged.run();
            }
        });
        fragment.showDialog(builder.create());
    }

    private static CharSequence buildStyledLabel(String styleId) {
        switch (styleId) {
            case TextStyleConfig.STYLE_TRANSLATE:
                return getString(R.string.TranslateMessage);
            case TextStyleConfig.STYLE_BOLD: {
                SpannableStringBuilder sb = new SpannableStringBuilder(getString(R.string.Bold));
                sb.setSpan(new TypefaceSpan(AndroidUtilities.bold()), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return sb;
            }
            case TextStyleConfig.STYLE_ITALIC: {
                SpannableStringBuilder sb = new SpannableStringBuilder(getString(R.string.Italic));
                sb.setSpan(new TypefaceSpan(AndroidUtilities.getTypeface("fonts/ritalic.ttf")),
                        0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return sb;
            }
            case TextStyleConfig.STYLE_MONO: {
                SpannableStringBuilder sb = new SpannableStringBuilder(getString(R.string.Mono));
                sb.setSpan(new TypefaceSpan(Typeface.MONOSPACE), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return sb;
            }
            case TextStyleConfig.STYLE_CODE: {
                SpannableStringBuilder sb = new SpannableStringBuilder(getString(R.string.MonoCode));
                sb.setSpan(new TypefaceSpan(Typeface.MONOSPACE), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return sb;
            }
            case TextStyleConfig.STYLE_STRIKE: {
                SpannableStringBuilder sb = new SpannableStringBuilder(getString(R.string.Strike));
                TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                run.flags |= TextStyleSpan.FLAG_STYLE_STRIKE;
                sb.setSpan(new TextStyleSpan(run), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return sb;
            }
            case TextStyleConfig.STYLE_UNDERLINE: {
                SpannableStringBuilder sb = new SpannableStringBuilder(getString(R.string.Underline));
                TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                run.flags |= TextStyleSpan.FLAG_STYLE_UNDERLINE;
                sb.setSpan(new TextStyleSpan(run), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return sb;
            }
            case TextStyleConfig.STYLE_QUOTE:
                return getString(R.string.Quote);
            case TextStyleConfig.STYLE_SPOILER:
                return getString(R.string.Spoiler);
            case TextStyleConfig.STYLE_LINK:
                return getString(R.string.CreateLink);
            case TextStyleConfig.STYLE_MENTION:
                return getString(R.string.CreateMention);
            case TextStyleConfig.STYLE_DATE:
                return getString(R.string.FormattedDate);
            case TextStyleConfig.STYLE_REGULAR:
            default:
                return getString(R.string.Regular);
        }
    }
}
