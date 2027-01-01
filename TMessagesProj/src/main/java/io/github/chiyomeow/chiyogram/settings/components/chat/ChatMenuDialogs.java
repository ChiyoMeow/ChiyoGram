package io.github.chiyomeow.chiyogram.settings.components.chat;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.Nullable;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.LayoutHelper;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuDefinitions;
import io.github.chiyomeow.chiyogram.features.messages.menus.DeleteMenuDefaults;

/**
 * Telegram-Core-native alert dialogs for configuring chat/message/media-viewer/action-bar menu
 * visibility and {@link DeleteMenuDefaults} bitmask defaults without any legacy {@code ConfigCell}
 * dependency.
 */
public final class ChatMenuDialogs {

    public record DeleteFlagSpec(int mask, int titleResId) {
    }

    public static final List<DeleteFlagSpec> DELETE_MENU_FLAG_SPECS = Collections.unmodifiableList(Arrays.asList(
            new DeleteFlagSpec(DeleteMenuDefaults.MASK_BAN_USERS, R.string.DeleteBanUsers),
            new DeleteFlagSpec(DeleteMenuDefaults.MASK_REPORT_SPAM, R.string.DeleteReportSpam),
            new DeleteFlagSpec(DeleteMenuDefaults.MASK_DELETE_ALL, R.string.DeleteAll),
            new DeleteFlagSpec(DeleteMenuDefaults.MASK_DO_ACTIONS_IN_COMMON_GROUPS, R.string.DoActionsInCommonGroups)
    ));

    private ChatMenuDialogs() {
    }

    public static void showMenuToggleDialog(
            BaseFragment fragment,
            int titleResId,
            List<ChatMenuDefinitions.MenuToggleSpec> specs,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null || specs == null || specs.isEmpty()) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(titleResId));

        ScrollView scrollView = new ScrollView(context);
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(container, LayoutHelper.createScroll(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0));

        for (ChatMenuDefinitions.MenuToggleSpec spec : specs) {
            TextCell cell = new TextCell(context, 23, false, true, resourcesProvider);
            cell.setTextAndCheckAndIcon(
                    getString(spec.titleResId()),
                    Boolean.TRUE.equals(spec.key().get()),
                    spec.iconResId(),
                    spec.dividerAfter()
            );
            cell.setBackground(Theme.getSelectorDrawable(false));
            cell.setOnClickListener(v -> {
                boolean next = spec.key().toggle();
                cell.setChecked(next);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                if (onChanged != null) {
                    onChanged.run();
                }
            });
            container.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        builder.setView(scrollView);
        builder.setPositiveButton(getString(R.string.OK), null);
        fragment.showDialog(builder.create());
    }

    public static void showDeleteMenuDefaultsDialog(
            BaseFragment fragment,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.DefaultDeleteMenu));

        ScrollView scrollView = new ScrollView(context);
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(container, LayoutHelper.createScroll(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0));

        for (DeleteFlagSpec spec : DELETE_MENU_FLAG_SPECS) {
            TextCheckCell cell = new TextCheckCell(context, resourcesProvider);
            cell.setTextAndCheck(
                    getString(spec.titleResId()),
                    DeleteMenuDefaults.isFlagEnabled(spec.mask()),
                    false
            );
            cell.setBackground(Theme.getSelectorDrawable(false));
            cell.setOnClickListener(v -> {
                boolean next = DeleteMenuDefaults.toggleFlag(spec.mask());
                cell.setChecked(next);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                if (onChanged != null) {
                    onChanged.run();
                }
            });
            container.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        builder.setView(scrollView);
        builder.setPositiveButton(getString(R.string.OK), null);
        fragment.showDialog(builder.create());
    }
}
