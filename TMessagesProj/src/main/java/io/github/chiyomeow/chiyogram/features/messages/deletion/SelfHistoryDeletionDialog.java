package io.github.chiyomeow.chiyogram.features.messages.deletion;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.LayoutHelper;

import java.util.Calendar;

/**
 * Confirmation dialog, "before date" picker, and undoable bulletin for deleting all of the
 * current user's own messages in a chat or forum topic, delegating search and batch planning to
 * {@link SelfHistoryDeletionPlanner}.
 */
public final class SelfHistoryDeletionDialog {

    private SelfHistoryDeletionDialog() {
    }

    public static void showDeleteHistoryAlert(
            @Nullable BaseFragment fragment,
            int account,
            @Nullable TLGen_Chat chat,
            @Nullable TLRPC.TL_forumTopic forumTopic,
            long mergeDialogId,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        showDeleteHistoryAlert(fragment, account, chat, forumTopic, mergeDialogId, -1, resourcesProvider);
    }

    private static void showDeleteHistoryAlert(
            @Nullable BaseFragment fragment,
            int account,
            @Nullable TLGen_Chat chat,
            @Nullable TLRPC.TL_forumTopic forumTopic,
            long mergeDialogId,
            int before,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        if (fragment == null || fragment.getParentActivity() == null || chat == null) {
            return;
        }

        Context context = fragment.getParentActivity();
        MessagesController messagesController = MessagesController.getInstance(account);
        ConnectionsManager connectionsManager = ConnectionsManager.getInstance(account);
        UserConfig userConfig = UserConfig.getInstance(account);

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);

        CheckBoxCell cell = before == -1
                && forumTopic == null
                && ChatObject.isChannel(chat)
                && ChatObject.canUserDoAction(chat, ChatObject.ACTION_DELETE_MESSAGES)
                ? new CheckBoxCell(context, 1, resourcesProvider)
                : null;

        TextView messageTextView = new TextView(context);
        messageTextView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        messageTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        messageTextView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP);

        FrameLayout frameLayout = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                if (cell != null) {
                    setMeasuredDimension(getMeasuredWidth(), getMeasuredHeight() + cell.getMeasuredHeight() + AndroidUtilities.dp(7));
                }
            }
        };
        builder.setView(frameLayout);

        AvatarDrawable avatarDrawable = new AvatarDrawable();
        avatarDrawable.setTextSize(AndroidUtilities.dp(12));
        avatarDrawable.setInfo(chat);

        BackupImageView imageView = new BackupImageView(context);
        imageView.setRoundRadius(AndroidUtilities.dp(20));
        if (forumTopic != null) {
            if (forumTopic.id == 1) {
                imageView.setImageDrawable(ForumUtilities.createGeneralTopicDrawable(
                        context, 0.75f, Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider), false));
            } else {
                ForumUtilities.setTopicIcon(imageView, forumTopic, false, true, resourcesProvider);
            }
        } else {
            imageView.setForUserOrChat(chat, avatarDrawable);
        }
        frameLayout.addView(imageView, LayoutHelper.createFrame(
                40, 40, (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP, 22, 5, 22, 0));

        TextView textView = new TextView(context);
        textView.setTextColor(Theme.getColor(Theme.key_actionBarDefaultSubmenuItem, resourcesProvider));
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        textView.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        textView.setLines(1);
        textView.setMaxLines(1);
        textView.setSingleLine(true);
        textView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        textView.setText(getString(R.string.DeleteAllFromSelf));

        frameLayout.addView(textView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP,
                (LocaleController.isRTL ? 21 : 76), 11, (LocaleController.isRTL ? 76 : 21), 0));
        frameLayout.addView(messageTextView, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP,
                24, 57, 24, 9));

        if (cell != null) {
            boolean sendAs = ChatObject.getSendAsPeerId(chat, messagesController.getChatFull(chat.id), true)
                    != userConfig.getClientUserId();
            cell.setBackground(Theme.getSelectorDrawable(false));
            cell.setText(getString(R.string.DeleteAllFromSelfAdmin), "", !ChatObject.shouldSendAnonymously(chat) && !sendAs, false);
            cell.setPadding(LocaleController.isRTL ? AndroidUtilities.dp(16) : AndroidUtilities.dp(8), 0,
                    LocaleController.isRTL ? AndroidUtilities.dp(8) : AndroidUtilities.dp(16), 0);
            frameLayout.addView(cell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, Gravity.BOTTOM | Gravity.LEFT, 0, 0, 0, 0));
            cell.setOnClickListener(v -> {
                CheckBoxCell cell1 = (CheckBoxCell) v;
                cell1.setChecked(!cell1.isChecked(), true);
            });
        }

        if (before > 0) {
            messageTextView.setText(AndroidUtilities.replaceTags(
                    LocaleController.formatString(R.string.DeleteAllFromSelfAlertBefore, LocaleController.formatDateForBan(before))));
        } else {
            messageTextView.setText(AndroidUtilities.replaceTags(getString(R.string.DeleteAllFromSelfAlert)));
        }

        builder.setNeutralButton(getString(R.string.DeleteAllFromSelfBefore), (dialog, which) ->
                showBeforeDatePickerAlert(fragment, account, before1 ->
                        showDeleteHistoryAlert(fragment, account, chat, forumTopic, mergeDialogId, before1, resourcesProvider)));
        builder.setPositiveButton(getString(R.string.DeleteAll), (dialogInterface, i) -> {
            if (cell != null && cell.isChecked()) {
                showDeleteHistoryBulletin(fragment, 0, false,
                        () -> messagesController.deleteUserChannelHistory(chat, userConfig.getCurrentUser(), null, 0),
                        resourcesProvider);
            } else {
                int effectiveBefore = before == -1 ? connectionsManager.getCurrentTime() : before;
                SelfHistoryDeletionPlanner.searchAndPlanDeletion(
                        account,
                        -chat.id,
                        forumTopic != null ? forumTopic.id : 0,
                        mergeDialogId,
                        effectiveBefore,
                        () -> isFragmentActive(fragment),
                        errorText -> {
                            if (isFragmentActive(fragment)) {
                                AlertsCreator.showSimpleAlert(fragment, getString(R.string.ErrorOccurred) + "\n" + errorText);
                            }
                        },
                        (count, deleteAction) -> showDeleteHistoryBulletin(fragment, count, true, deleteAction, resourcesProvider)
                );
            }
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        AlertDialog alertDialog = builder.create();
        fragment.showDialog(alertDialog);
        TextView button = (TextView) alertDialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (button != null) {
            button.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
        }
    }

    private static void showBeforeDatePickerAlert(
            @NonNull BaseFragment fragment,
            int account,
            @NonNull Utilities.Callback<Integer> callback
    ) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        ConnectionsManager connectionsManager = ConnectionsManager.getInstance(account);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(R.string.DeleteAllFromSelfBefore));
        builder.setItems(new CharSequence[]{
                LocaleController.formatPluralString("Days", 1),
                LocaleController.formatPluralString("Weeks", 1),
                LocaleController.formatPluralString("Months", 1),
                getString(R.string.UserRestrictionsCustom)
        }, (dialog1, which) -> {
            switch (which) {
                case 0:
                    callback.run(connectionsManager.getCurrentTime() - 60 * 60 * 24);
                    break;
                case 1:
                    callback.run(connectionsManager.getCurrentTime() - 60 * 60 * 24 * 7);
                    break;
                case 2:
                    callback.run(connectionsManager.getCurrentTime() - 60 * 60 * 24 * 30);
                    break;
                case 3: {
                    DatePickerDialog dateDialog = createDatePickerDialog(fragment, callback, context);
                    final DatePicker datePicker = dateDialog.getDatePicker();
                    datePicker.setMinDate(1375315200000L);
                    datePicker.setMaxDate(System.currentTimeMillis());
                    dateDialog.setButton(DialogInterface.BUTTON_POSITIVE, getString(R.string.Set), dateDialog);
                    dateDialog.setButton(DialogInterface.BUTTON_NEGATIVE, getString(R.string.Cancel), (dialog2, which2) -> {
                    });
                    dateDialog.setOnShowListener(dialog12 -> {
                        int count = datePicker.getChildCount();
                        for (int b = 0; b < count; b++) {
                            View child = datePicker.getChildAt(b);
                            ViewGroup.LayoutParams layoutParams = child.getLayoutParams();
                            layoutParams.width = LayoutHelper.MATCH_PARENT;
                            child.setLayoutParams(layoutParams);
                        }
                    });
                    fragment.showDialog(dateDialog);
                    break;
                }
            }
            builder.getDismissRunnable().run();
        });
        fragment.showDialog(builder.create());
    }

    @NonNull
    private static DatePickerDialog createDatePickerDialog(
            @NonNull BaseFragment fragment,
            @NonNull Utilities.Callback<Integer> callback,
            @NonNull Context context
    ) {
        Calendar calendar = Calendar.getInstance();
        return new DatePickerDialog(context, (view1, year1, month, dayOfMonth1) -> {
            TimePickerDialog timeDialog = new TimePickerDialog(context, (view11, hourOfDay, minute) -> {
                calendar.set(year1, month, dayOfMonth1, hourOfDay, minute);
                callback.run((int) (calendar.getTimeInMillis() / 1000));
            }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), true);
            timeDialog.setButton(DialogInterface.BUTTON_POSITIVE, getString(R.string.Set), timeDialog);
            timeDialog.setButton(DialogInterface.BUTTON_NEGATIVE, getString(R.string.Cancel), (dialog3, which3) -> {
            });
            fragment.showDialog(timeDialog);
        }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH));
    }

    public static boolean shouldDeliverDeletionBulletin(boolean hasParentActivity, boolean fragmentFinishing) {
        return hasParentActivity && !fragmentFinishing;
    }

    private static boolean isFragmentActive(@Nullable BaseFragment fragment) {
        if (fragment == null) {
            return false;
        }
        Activity parentActivity = fragment.getParentActivity();
        boolean activityFinishing = parentActivity == null
                || parentActivity.isFinishing()
                || parentActivity.isDestroyed();
        return shouldDeliverDeletionBulletin(
                parentActivity != null && fragment.getFragmentView() != null,
                fragment.isFinished || activityFinishing
        );
    }

    public static void showDeleteHistoryBulletin(
            @NonNull BaseFragment fragment,
            int count,
            boolean search,
            @Nullable Runnable delayedAction,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        if (!isFragmentActive(fragment)) {
            // Abandon un-presented deletion action rather than silently deleting without an Undo window.
            return;
        }
        Bulletin.ButtonLayout buttonLayout;
        if (search) {
            final Bulletin.TwoLineLottieLayout layout =
                    new Bulletin.TwoLineLottieLayout(fragment.getParentActivity(), resourcesProvider);
            layout.titleTextView.setText(getString(R.string.DeleteAllFromSelfDone));
            layout.subtitleTextView.setText(LocaleController.formatPluralString("MessagesDeletedHint", count));
            layout.setTimer();
            buttonLayout = layout;
        } else {
            final Bulletin.LottieLayout layout =
                    new Bulletin.LottieLayout(fragment.getParentActivity(), resourcesProvider);
            layout.textView.setText(getString(R.string.DeleteAllFromSelfDone));
            layout.setTimer();
            buttonLayout = layout;
        }
        buttonLayout.setButton(
                new Bulletin.UndoButton(fragment.getParentActivity(), true, resourcesProvider)
                        .setDelayedAction(delayedAction));
        Bulletin.make(fragment, buttonLayout, Bulletin.DURATION_PROLONG).show();
    }
}
