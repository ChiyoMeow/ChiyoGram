package io.github.chiyomeow.chiyogram.settings.screens.privacy;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.URLSpanNoUnderline;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.PasscodeActivity;
import org.telegram.ui.PrivacySettingsActivity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.ui.cells.AccountCell;

/**
 * Modern Telegram-Core-native Passcode settings screen built on {@link BaseChiyoSettingsActivity},
 * replacing legacy {@code tw.nekomimi.nekogram.settings.NekoPasscodeSettingsActivity}.
 *
 * <p>Privacy invariants:
 * <ul>
 *   <li>Never exposed through lowercase public deep-link aliases; reachable by deep link ONLY via
 *       exact case-sensitive {@code https://t.me/nasettings/<settingsKey>}.</li>
 *   <li>Excluded from settings search whenever {@link PasscodeManager#isSettingsHidden()} is true,
 *       with stale search-result click re-validation.</li>
 *   <li>No deep-link value imports are accepted on this screen.</li>
 * </ul>
 */
public class PasscodeSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "passcode";
    public static final int BASE_GUID = 15000;

    public static final String ROW_SHOW_IN_SETTINGS = "PasscodeShowInSettings";
    public static final String ROW_PANIC_CODE = "PasscodePanicCode";
    public static final String ROW_REMOVE_PANIC_CODE = "PasscodePanicCodeRemove";
    public static final String ROW_CLEAR_PASSCODES = "PasscodeClearAll";

    private static final int ID_SHOW_IN_SETTINGS = 1;
    private static final int ID_SET_PANIC_CODE = 2;
    private static final int ID_REMOVE_PANIC_CODE = 3;
    private static final int ID_CLEAR_PASSCODES = 4;
    private static final int ID_SHOW_PREVIEW_WHEN_LOCKED = 5;
    private static final int ID_ACCOUNT_BASE = 100;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    null,
                    BASE_GUID,
                    R.drawable.msg_permissions,
                    R.string.PasscodeNeko,
                    null,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_SHOW_IN_SETTINGS,
                                    R.string.PasscodeShowInSettings,
                                    1
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_PANIC_CODE,
                                    R.string.PasscodePanicCodeSet,
                                    2
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    PasscodeConfig.KEY_SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED,
                                    R.string.PasscodeShowMessagePreviewWhenLocked,
                                    3
                            )
                    ),
                    PasscodeSettingsActivity::new,
                    () -> !PasscodeManager.isSettingsHidden(),
                    false
            );

    private final ArrayList<Integer> accounts = new ArrayList<>();
    private boolean passcodeSet;

    @Override
    public boolean onFragmentCreate() {
        reloadAccounts();
        return super.onFragmentCreate();
    }

    private void reloadAccounts() {
        accounts.clear();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (AccountInstance.getInstance(a).getUserConfig().getCurrentUser() != null) {
                accounts.add(a);
            }
        }
    }

    @Override
    protected String getSettingsPrefix() {
        return PasscodeManager.getOrCreateSettingsKey();
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.PasscodeNeko);
    }

    @Override
    public void onResume() {
        passcodeSet = PasscodeManager.isMainPasscodeSet();
        reloadAccounts();
        super.onResume();
        if (!passcodeSet) {
            showPasscodeNeededBulletin();
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        UItem showInSettings = SettingsItems.toggle(
                ID_SHOW_IN_SETTINGS,
                getString(R.string.PasscodeShowInSettings),
                !PasscodeManager.isSettingsHidden()
        );
        showInSettings.enabled = passcodeSet;
        addRow(items, showInSettings, ROW_SHOW_IN_SETTINGS, null);
        items.add(SettingsItems.shadow(buildHiddenLinkFooter()));

        items.add(SettingsItems.header(getString(R.string.Account)));
        for (int i = 0; i < accounts.size(); i++) {
            int account = accounts.get(i);
            items.add(AccountCell.Factory.of(
                    ID_ACCOUNT_BASE + account,
                    account,
                    PasscodeManager.hasPasscodeForAccount(account),
                    passcodeSet
            ));
        }
        items.add(SettingsItems.shadow(getString(R.string.PasscodeAbout)));

        UItem setPanic = SettingsItems.textValue(
                ID_SET_PANIC_CODE,
                PasscodeManager.hasPanicCode()
                        ? getString(R.string.PasscodePanicCodeEdit)
                        : getString(R.string.PasscodePanicCodeSet),
                null
        );
        setPanic.enabled = passcodeSet;
        addRow(items, setPanic, ROW_PANIC_CODE, null);

        if (PasscodeManager.hasPanicCode()) {
            UItem removePanic = SettingsItems.textValue(
                    ID_REMOVE_PANIC_CODE, getString(R.string.PasscodePanicCodeRemove), null);
            removePanic.red = true;
            removePanic.enabled = passcodeSet;
            addRow(items, removePanic, ROW_REMOVE_PANIC_CODE, null);
        }
        items.add(SettingsItems.shadow(getString(R.string.PasscodePanicCodeAbout)));

        if (BuildConfig.DEBUG) {
            UItem clearAll = SettingsItems.textValue(ID_CLEAR_PASSCODES, "Clear passcodes", null);
            clearAll.red = true;
            clearAll.enabled = passcodeSet;
            addRow(items, clearAll, ROW_CLEAR_PASSCODES, null);
            items.add(SettingsItems.shadow(null));
        }

        UItem showPreview = SettingsItems.toggle(
                ID_SHOW_PREVIEW_WHEN_LOCKED,
                getString(R.string.PasscodeShowMessagePreviewWhenLocked),
                PasscodeConfig.isShowNotificationPreviewWhenLocked()
        );
        showPreview.enabled = passcodeSet;
        addRow(items, showPreview, PasscodeConfig.KEY_SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED, null);
        items.add(SettingsItems.shadow(getString(R.string.PasscodeShowMessagePreviewWhenLockedAbout)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (!passcodeSet) {
            showPasscodeNeededBulletin();
            return;
        }
        if (item.id >= ID_ACCOUNT_BASE && item.id < ID_ACCOUNT_BASE + UserConfig.MAX_ACCOUNT_COUNT) {
            showAccountPasscodeDialog(item.intValue);
            return;
        }
        if (item.id == ID_SHOW_IN_SETTINGS) {
            PasscodeManager.setHideSettings(!PasscodeManager.isSettingsHidden());
            notifySearchSettingsChanged();
            updateItems(true);
            return;
        }
        if (item.id == ID_SET_PANIC_CODE) {
            presentFragment(new PasscodeActivity(PasscodeActivity.TYPE_SETUP_CODE, PasscodeManager.PANIC_ACCOUNT_ID));
            return;
        }
        if (item.id == ID_REMOVE_PANIC_CODE) {
            confirmRemovePanicCode();
            return;
        }
        if (item.id == ID_CLEAR_PASSCODES) {
            PasscodeManager.clearAll();
            notifyAccountsChanged();
            notifySearchSettingsChanged();
            finishFragment();
            return;
        }
        if (item.id == ID_SHOW_PREVIEW_WHEN_LOCKED) {
            PasscodeConfig.toggleShowNotificationPreviewWhenLocked();
            updateItems(true);
        }
    }

    private CharSequence buildHiddenLinkFooter() {
        String link = String.format(Locale.ENGLISH, "https://t.me/nasettings/%s", PasscodeManager.getOrCreateSettingsKey());
        SpannableStringBuilder sb = new SpannableStringBuilder(
                AndroidUtilities.replaceTags(getString(R.string.PasscodeShowInSettingsAbout)));
        sb.append("\n").append(link);
        sb.setSpan(new URLSpanNoUnderline(null) {
            @Override
            public void onClick(@NonNull View view) {
                ClipboardManager clipboard = (ClipboardManager) ApplicationLoader.applicationContext
                        .getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("label", link));
                    BulletinFactory.of(PasscodeSettingsActivity.this).createCopyLinkBulletin().show();
                }
            }
        }, sb.length() - link.length(), sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    private void showAccountPasscodeDialog(int account) {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        LinearLayout linearLayout = new LinearLayout(getParentActivity());
        linearLayout.setOrientation(LinearLayout.VERTICAL);

        if (PasscodeManager.hasPasscodeForAccount(account)) {
            TextCheckCell hideAccount = new TextCheckCell(getParentActivity(), 23, true);
            hideAccount.setTextAndCheck(
                    getString(R.string.PasscodeHideAccount),
                    PasscodeManager.isAccountHidden(account),
                    false
            );
            hideAccount.setOnClickListener(v -> {
                boolean hide = !hideAccount.isChecked();
                PasscodeManager.setHideAccount(account, hide);
                hideAccount.setChecked(hide);
                notifyAccountsChanged();
            });
            hideAccount.setBackground(Theme.getSelectorDrawable(false));
            linearLayout.addView(hideAccount, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        TextCheckCell allowPanic = new TextCheckCell(getParentActivity(), 23, true);
        allowPanic.setTextAndCheck(
                getString(R.string.PasscodeAllowPanic),
                PasscodeManager.isAccountAllowPanic(account),
                false
        );
        allowPanic.setOnClickListener(v -> {
            boolean allow = !allowPanic.isChecked();
            PasscodeManager.setAccountAllowPanic(account, allow);
            allowPanic.setChecked(allow);
        });
        allowPanic.setBackground(Theme.getSelectorDrawable(false));
        linearLayout.addView(allowPanic, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.AlertDialogCell editPasscode = new AlertDialog.AlertDialogCell(getParentActivity(), getResourceProvider());
        editPasscode.setTextAndIcon(
                PasscodeManager.hasPasscodeForAccount(account)
                        ? getString(R.string.PasscodeEdit)
                        : getString(R.string.PasscodeSet),
                0
        );
        editPasscode.setOnClickListener(v -> {
            builder.getDismissRunnable().run();
            presentFragment(new PasscodeActivity(PasscodeActivity.TYPE_SETUP_CODE, account));
        });
        editPasscode.setBackground(Theme.getSelectorDrawable(false));
        linearLayout.addView(editPasscode, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (PasscodeManager.hasPasscodeForAccount(account)) {
            AlertDialog.AlertDialogCell removePasscode = new AlertDialog.AlertDialogCell(getParentActivity(), getResourceProvider());
            removePasscode.setTextAndIcon(getString(R.string.PasscodeRemove), 0);
            removePasscode.setOnClickListener(v -> {
                AlertDialog alertDialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                        .setTitle(getString(R.string.PasscodeRemove))
                        .setMessage(getString(R.string.PasscodeRemoveConfirmMessage))
                        .setNegativeButton(getString(R.string.Cancel), null)
                        .setPositiveButton(getString(R.string.DisablePasscodeTurnOff), (dialog, which) -> {
                            boolean wasHidden = PasscodeManager.isAccountHidden(account);
                            PasscodeManager.removePasscodeForAccount(account);
                            builder.getDismissRunnable().run();
                            updateItems(true);
                            if (wasHidden) {
                                notifyAccountsChanged();
                            }
                        })
                        .create();
                showDialog(alertDialog);
                TextView pos = (TextView) alertDialog.getButton(Dialog.BUTTON_POSITIVE);
                if (pos != null) {
                    pos.setTextColor(Theme.getColor(Theme.key_text_RedBold, getResourceProvider()));
                }
            });
            removePasscode.setBackground(Theme.getSelectorDrawable(false));
            linearLayout.addView(removePasscode, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        builder.setView(linearLayout);
        showDialog(builder.create());
    }

    private void confirmRemovePanicCode() {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog alertDialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.PasscodePanicCodeRemove))
                .setMessage(getString(R.string.PasscodePanicCodeRemoveConfirmMessage))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.DisablePasscodeTurnOff), (dialog, which) -> {
                    PasscodeManager.removePasscodeForAccount(PasscodeManager.PANIC_ACCOUNT_ID);
                    updateItems(true);
                })
                .create();
        showDialog(alertDialog);
        TextView pos = (TextView) alertDialog.getButton(Dialog.BUTTON_POSITIVE);
        if (pos != null) {
            pos.setTextColor(Theme.getColor(Theme.key_text_RedBold, getResourceProvider()));
        }
    }

    private void notifyAccountsChanged() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.mainUserInfoChanged);
        }
    }

    private void notifySearchSettingsChanged() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.updateSearchSettings);
        }
    }

    private void showPasscodeNeededBulletin() {
        BulletinFactory.of(this).createSimpleBulletin(
                R.raw.chats_infotip,
                getString(R.string.PasscodeNeeded),
                getString(R.string.Settings),
                () -> {
                    presentFragment(new PrivacySettingsActivity());
                    AndroidUtilities.scrollToFragmentRow(parentLayout, "passcodeRow");
                }
        ).show();
    }
}
