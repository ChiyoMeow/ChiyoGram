package io.github.chiyomeow.chiyogram.features.bot;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.Vector;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.Collections;

/**
 * Dialog and peer-resolution flow for opening chats by numeric ID, username, or t.me link in bot accounts.
 */
public final class BotDialogHelper {

    private BotDialogHelper() {
    }

    public static void showOpenChatByIdDialog(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.BotOpenChatById));

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        final EditTextBoldCursor editText = new EditTextBoldCursor(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(52), MeasureSpec.EXACTLY));
            }
        };
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        editText.setHintText(getString(R.string.BotOpenChatByIdHint));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setTransformHintToHeader(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setImeOptions(EditorInfo.IME_ACTION_GO);
        editText.setBackground(null);
        editText.setPadding(0, 0, 0, 0);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 24, 4, 24, 0));

        TextView noticeView = new TextView(context);
        noticeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        noticeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        noticeView.setText(getString(R.string.BotOpenChatByIdNotice));
        noticeView.setLineSpacing(dp(2), 1.0f);
        layout.addView(noticeView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 10, 24, 4));

        builder.setView(layout);

        Runnable submit = () -> {
            String input = editText.getText() != null ? editText.getText().toString().trim() : "";
            if (input.isEmpty()) {
                return;
            }
            openChatByInput(fragment, input);
        };

        builder.setPositiveButton(getString(R.string.OK), (dialogInterface, i) -> submit.run());
        builder.setNegativeButton(getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                dialog.dismiss();
                submit.run();
                return true;
            }
            return false;
        });
        dialog.setOnShowListener(d -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        });
        fragment.showDialog(dialog);
    }

    public static String normalizeChatInput(String rawInput) {
        if (rawInput == null || rawInput.isEmpty()) {
            return "";
        }
        String input = rawInput.trim();
        if (input.startsWith("https://t.me/")) {
            input = input.substring("https://t.me/".length());
        } else if (input.startsWith("http://t.me/")) {
            input = input.substring("http://t.me/".length());
        } else if (input.startsWith("t.me/")) {
            input = input.substring("t.me/".length());
        }
        int slash = input.indexOf('/');
        if (slash > 0) {
            input = input.substring(0, slash);
        }
        if (input.startsWith("@")) {
            input = input.substring(1);
        }
        return input.trim();
    }

    public static boolean isSignedInteger(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        int start = (s.charAt(0) == '-') ? 1 : 0;
        if (start == s.length()) {
            return false;
        }
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    public static void openChatByInput(BaseFragment fragment, String rawInput) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        String input = normalizeChatInput(rawInput);
        if (input.isEmpty()) {
            return;
        }

        int currentAccount = fragment.getCurrentAccount();
        MessagesController mc = MessagesController.getInstance(currentAccount);

        if (isSignedInteger(input)) {
            openByNumericId(fragment, currentAccount, input);
        } else {
            mc.openByUserName(input, fragment, 0);
        }
    }

    private static void openByNumericId(BaseFragment fragment, int currentAccount, String numericStr) {
        MessagesController mc = MessagesController.getInstance(currentAccount);
        MessagesStorage ms = MessagesStorage.getInstance(currentAccount);

        final boolean isChannelPrefixed = numericStr.startsWith("-100") && numericStr.length() > 4;
        final boolean isNegative = numericStr.startsWith("-");
        final long parsedId;
        try {
            if (isChannelPrefixed) {
                parsedId = Long.parseLong(numericStr.substring(4));
            } else if (isNegative) {
                parsedId = Long.parseLong(numericStr.substring(1));
            } else {
                parsedId = Long.parseLong(numericStr);
            }
        } catch (NumberFormatException e) {
            showNotFound(fragment);
            return;
        }
        if (parsedId <= 0) {
            showNotFound(fragment);
            return;
        }

        // 1. Check in-memory cache first
        if (isChannelPrefixed || isNegative) {
            if (mc.getChat(parsedId) != null) {
                openChatFragment(fragment, false, parsedId);
                return;
            }
        } else {
            if (mc.getUser(parsedId) != null) {
                openChatFragment(fragment, true, parsedId);
                return;
            }
            if (mc.getChat(parsedId) != null) {
                openChatFragment(fragment, false, parsedId);
                return;
            }
        }

        final AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);
        final int[] activeReqId = new int[]{0};
        final boolean[] cancelled = new boolean[]{false};
        progressDialog.setOnCancelListener(d -> {
            cancelled[0] = true;
            if (activeReqId[0] != 0) {
                ConnectionsManager.getInstance(currentAccount).cancelRequest(activeReqId[0], true);
            }
        });
        progressDialog.showDelayed(300);

        // 2. Check local SQLite storage before hitting network
        ms.getStorageQueue().postRunnable(() -> {
            if (cancelled[0]) {
                return;
            }
            TLGen_User localUser = (!isChannelPrefixed && !isNegative) ? ms.getUser(parsedId) : null;
            TLGen_Chat localChat = (localUser == null) ? ms.getChat(parsedId) : null;
            AndroidUtilities.runOnUIThread(() -> {
                if (cancelled[0] || fragment.getParentActivity() == null) {
                    return;
                }
                if (localUser != null) {
                    dismissProgress(progressDialog);
                    mc.putUser(localUser, true);
                    openChatFragment(fragment, true, localUser.id);
                    return;
                }
                if (localChat != null) {
                    dismissProgress(progressDialog);
                    mc.putChat(localChat, true);
                    openChatFragment(fragment, false, localChat.id);
                    return;
                }

                // 3. Resolve from network
                if (isChannelPrefixed) {
                    resolveChannel(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () -> showNotFound(fragment));
                } else if (isNegative) {
                    resolveBasicChat(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () ->
                            resolveChannel(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () -> showNotFound(fragment)));
                } else {
                    resolveUser(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () ->
                            resolveBasicChat(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () ->
                                    resolveChannel(fragment, currentAccount, parsedId, progressDialog, activeReqId, cancelled, () -> showNotFound(fragment))));
                }
            });
        });
    }

    private static void resolveUser(BaseFragment fragment, int currentAccount, long userId,
                                    AlertDialog progressDialog, int[] activeReqId, boolean[] cancelled, Runnable onFailed) {
        TLMethod_users_getUsers req = new TLMethod_users_getUsers();
        TLGen_InputUser_inputUser inputUser = new TLGen_InputUser_inputUser();
        inputUser.user_id = userId;
        inputUser.access_hash = 0;
        req.id.add(inputUser);
        activeReqId[0] = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (cancelled[0] || fragment.getParentActivity() == null) {
                return;
            }
            if (response instanceof Vector) {
                Vector<?> vector = (Vector<?>) response;
                for (Object obj : vector.objects) {
                    if (obj instanceof TLGen_User && !(obj instanceof TLGen_User_userEmpty)) {
                        TLGen_User user = (TLGen_User) obj;
                        MessagesController.getInstance(currentAccount).putUser(user, false);
                        MessagesStorage.getInstance(currentAccount).putUsersAndChats(new ArrayList<>(Collections.singletonList(user)), null, true, true);
                        dismissProgress(progressDialog);
                        openChatFragment(fragment, true, user.id);
                        return;
                    }
                }
            }
            onFailed.run();
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void resolveBasicChat(BaseFragment fragment, int currentAccount, long chatId,
                                         AlertDialog progressDialog, int[] activeReqId, boolean[] cancelled, Runnable onFailed) {
        TLMethod_messages_getChats req = new TLMethod_messages_getChats();
        req.id.add(chatId);
        activeReqId[0] = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (cancelled[0] || fragment.getParentActivity() == null) {
                return;
            }
            if (response instanceof TLGen_messages_Chats) {
                TLGen_messages_Chats chats = (TLGen_messages_Chats) response;
                for (TLGen_Chat chat : chats.chats) {
                    if (chat != null && !(chat instanceof TLGen_Chat_chatEmpty)) {
                        MessagesController.getInstance(currentAccount).putChat(chat, false);
                        MessagesStorage.getInstance(currentAccount).putUsersAndChats(null, new ArrayList<>(Collections.singletonList(chat)), true, true);
                        dismissProgress(progressDialog);
                        openChatFragment(fragment, false, chat.id);
                        return;
                    }
                }
            }
            onFailed.run();
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void resolveChannel(BaseFragment fragment, int currentAccount, long channelId,
                                       AlertDialog progressDialog, int[] activeReqId, boolean[] cancelled, Runnable onFailed) {
        TLMethod_channels_getChannels req = new TLMethod_channels_getChannels();
        TLGen_InputChannel_inputChannel inputChannel = new TLGen_InputChannel_inputChannel();
        inputChannel.channel_id = channelId;
        inputChannel.access_hash = 0;
        req.id.add(inputChannel);
        activeReqId[0] = ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (cancelled[0] || fragment.getParentActivity() == null) {
                return;
            }
            if (response instanceof TLGen_messages_Chats) {
                TLGen_messages_Chats chats = (TLGen_messages_Chats) response;
                for (TLGen_Chat chat : chats.chats) {
                    if (chat != null && !(chat instanceof TLGen_Chat_chatEmpty)) {
                        MessagesController.getInstance(currentAccount).putChat(chat, false);
                        MessagesStorage.getInstance(currentAccount).putUsersAndChats(null, new ArrayList<>(Collections.singletonList(chat)), true, true);
                        dismissProgress(progressDialog);
                        openChatFragment(fragment, false, chat.id);
                        return;
                    }
                }
            }
            dismissProgress(progressDialog);
            onFailed.run();
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void dismissProgress(AlertDialog dialog) {
        try {
            dialog.dismiss();
        } catch (Exception ignore) {
        }
    }

    private static void openChatFragment(BaseFragment fragment, boolean isUser, long id) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        Bundle args = new Bundle();
        if (isUser) {
            args.putLong("user_id", id);
        } else {
            args.putLong("chat_id", id);
        }
        fragment.presentFragment(new ChatActivity(args));
    }

    private static void showNotFound(BaseFragment fragment) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.BotChatNotFound)).show();
    }
}
