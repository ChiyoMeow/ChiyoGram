package io.github.chiyomeow.chiyogram.settings.components.chat;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.BackgroundGradientDrawable;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.HintView2;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import io.github.chiyomeow.chiyogram.features.messages.MessageTimeHintFormatter;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;

/**
 * Live two-bubble sticker size and message display preview bound to the hosting fragment's
 * active account ({@link BaseFragment#getCurrentAccount()}), shared time-hint formatter
 * ({@link MessageTimeHintFormatter}), and {@link StickerDisplayConfig}.
 */
@SuppressLint("ViewConstructor")
public class StickerSizePreviewView extends LinearLayout {

    public static final float SMALL_PREVIEW_THRESHOLD = 9.0f;

    private final BaseFragment fragment;
    private final Theme.ResourcesProvider resourcesProvider;
    private final ChatMessageCell[] cells = new ChatMessageCell[2];
    private final MessageObject[] messageObjects = new MessageObject[2];

    private BackgroundGradientDrawable.Disposable backgroundGradientDisposable;
    private Drawable shadowDrawable;
    private HintView2 timeHint;

    public StickerSizePreviewView(Context context, BaseFragment fragment) {
        super(context);
        this.fragment = fragment;
        this.resourcesProvider = fragment.getResourceProvider();

        int currentAccount = fragment.getCurrentAccount();

        setWillNotDraw(false);
        setOrientation(LinearLayout.VERTICAL);
        setPadding(0, dp(11), 0, dp(11));

        updateShadowDrawable();

        int date = (int) (System.currentTimeMillis() / 1000) - 60 * 60;
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.date = date + 10;
        message.dialog_id = 1;
        message.flags = 257;
        message.from_id = new TLGen_Peer_peerUser();
        message.from_id.user_id = UserConfig.getInstance(currentAccount).getClientUserId();
        message.id = 1;
        message.media = new TLRPC.TL_messageMediaDocument();
        message.media.flags = 1;
        message.media.document = new TLRPC.TL_document();
        message.media.document.mime_type = "image/webp";
        message.media.document.file_reference = new byte[0];
        message.media.document.access_hash = 0;
        message.media.document.date = date;
        TLRPC.TL_documentAttributeSticker attributeSticker = new TLRPC.TL_documentAttributeSticker();
        attributeSticker.alt = "\uD83D\uDC31";
        message.media.document.attributes.add(attributeSticker);
        TLRPC.TL_documentAttributeImageSize attributeImageSize = new TLRPC.TL_documentAttributeImageSize();
        attributeImageSize.h = 512;
        attributeImageSize.w = 512;
        message.media.document.attributes.add(attributeImageSize);
        message.message = "";
        message.out = true;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = 0;
        messageObjects[0] = new MessageObject(currentAccount, message, true, false);
        messageObjects[0].useCustomPhoto = true;

        message = new TLRPC.TL_message();
        message.message = getString(R.string.StickerSizeDialogMessageReplyTo);
        message.date = date + 1270;
        message.dialog_id = -1;
        message.flags = 259;
        message.id = 2;
        message.media = new TLRPC.TL_messageMediaEmpty();
        message.out = false;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = 1;
        messageObjects[0].customReplyName = getString(R.string.StickerSizeDialogName);
        messageObjects[0].replyMessageObject = new MessageObject(currentAccount, message, true, false);

        message = new TLRPC.TL_message();
        message.message = resolvePreviewReplyText(StickerDisplayConfig.STICKER_SIZE.get());
        message.date = date + 1270;
        message.dialog_id = -1;
        message.flags = 259;
        message.id = 3;
        message.reply_to = new TLRPC.TL_messageReplyHeader();
        message.reply_to.flags |= 16;
        message.reply_to.reply_to_msg_id = 2;
        message.media = new TLRPC.TL_messageMediaEmpty();
        message.out = false;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = 1;
        messageObjects[1] = new MessageObject(currentAccount, message, true, false);
        messageObjects[1].replyMessageObject = messageObjects[0];

        for (int a = 0; a < cells.length; a++) {
            cells[a] = new ChatMessageCell(context, currentAccount, false, null, resourcesProvider);
            cells[a].setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
                @Override
                public boolean canPerformActions() {
                    return true;
                }

                @Override
                public void didPressImage(ChatMessageCell cell, float x, float y, boolean fullPreview) {
                    if (fragment.getParentActivity() != null && !fragment.isFinished) {
                        BulletinFactory.of(fragment)
                                .createErrorBulletin(getString(R.string.Nya), resourcesProvider)
                                .show();
                    }
                }

                @Override
                public void didPressTime(ChatMessageCell cell) {
                    showTimeHint(cell);
                }
            });
            cells[a].isChat = false;
            cells[a].setFullyDraw(true);
            cells[a].setMessageObject(messageObjects[a], null, false, false, false);
            addView(cells[a], LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
    }

    public static boolean isSmallStickerPreviewSize(float stickerSize) {
        return Float.isFinite(stickerSize) && stickerSize < SMALL_PREVIEW_THRESHOLD;
    }

    private static String resolvePreviewReplyText(float stickerSize) {
        return isSmallStickerPreviewSize(stickerSize)
                ? getString(R.string.StickerSizeDialogMessageSmallOne)
                : getString(R.string.StickerSizeDialogMessageBigOne);
    }

    private void updateShadowDrawable() {
        shadowDrawable = Theme.getThemedDrawable(
                getContext(),
                R.drawable.greydivider_bottom,
                Theme.getColor(Theme.key_windowBackgroundGrayShadow, resourcesProvider)
        );
    }

    public void updateColors() {
        updateShadowDrawable();
        invalidate();
    }

    private FrameLayout resolveHostContainer() {
        View view = fragment != null ? fragment.getFragmentView() : null;
        return view instanceof FrameLayout ? (FrameLayout) view : null;
    }

    private void showTimeHint(ChatMessageCell cell) {
        if (cell == null || cell.timeLayout == null || cell.getMessageObject() == null
                || cell.getMessageObject().messageOwner == null
                || (StickerDisplayConfig.HIDE_TIME_FOR_STICKER.get()
                && cell.getMessageObject().isAnyKindOfSticker())) {
            return;
        }
        FrameLayout host = resolveHostContainer();
        if (host == null || !isAttachedToWindow()) {
            return;
        }
        dismissTimeHint(host);

        HintView2 hint = new HintView2(getContext(), HintView2.DIRECTION_BOTTOM)
                .setMultilineText(true)
                .setDuration(2000);
        hint.setText(MessageTimeHintFormatter.getTimeHintText(cell.getMessageObject()));
        hint.setMaxWidthPx(host.getMeasuredWidth());
        hint.bringToFront();
        hint.setOnHiddenListener(() -> {
            if (hint.getParent() == host) {
                host.removeView(hint);
            }
            if (timeHint == hint) {
                timeHint = null;
            }
        });
        timeHint = hint;
        host.addView(hint, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, 120, Gravity.TOP | Gravity.FILL_HORIZONTAL, 16, 0, 16, 0));
        host.post(() -> {
            if (timeHint != hint || !isAttachedToWindow() || !cell.isAttachedToWindow()) {
                if (hint.getParent() == host) {
                    host.removeView(hint);
                }
                return;
            }
            int[] loc = new int[2];
            cell.getLocationInWindow(loc);
            hint.setTranslationY(loc[1] - hint.getTop()
                    - ActionBar.getCurrentActionBarHeight()
                    - AndroidUtilities.statusBarHeight
                    - dp(120)
                    + cell.getTimeY());
            hint.setJointPx(0, -dp(16) + loc[0] + cell.timeX + cell.timeWidth
                    - cell.timeTextWidth / 2f + cell.signWidth / 2f);
            hint.show();
        });
    }

    private void dismissTimeHint(FrameLayout host) {
        if (timeHint == null) {
            return;
        }
        HintView2 hint = timeHint;
        timeHint = null;
        if (host != null && hint.getParent() == host) {
            hint.setOnHiddenListener(() -> host.removeView(hint));
        }
        hint.hide();
    }

    public void cleanup() {
        FrameLayout host = resolveHostContainer();
        if (timeHint != null) {
            HintView2 hint = timeHint;
            timeHint = null;
            hint.hide();
            if (host != null && hint.getParent() == host) {
                host.removeView(hint);
            }
        }
        if (backgroundGradientDisposable != null) {
            backgroundGradientDisposable.dispose();
            backgroundGradientDisposable = null;
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        for (int a = 0; a < cells.length; a++) {
            if (cells[a] == null || messageObjects[a] == null) {
                continue;
            }
            if (a == 1) {
                messageObjects[a].messageOwner.message =
                        resolvePreviewReplyText(StickerDisplayConfig.STICKER_SIZE.get());
                messageObjects[a].applyNewText();
                messageObjects[a].resetLayout();
            }
            cells[a].setMessageObject(messageObjects[a], null, false, false, false);
            cells[a].invalidate();
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        Drawable drawable = Theme.getCachedWallpaperNonBlocking();
        if (drawable == null) {
            return;
        }
        drawable.setAlpha(255);
        if (drawable instanceof ColorDrawable
                || drawable instanceof GradientDrawable
                || drawable instanceof MotionBackgroundDrawable) {
            drawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
            if (drawable instanceof BackgroundGradientDrawable backgroundGradientDrawable) {
                if (backgroundGradientDisposable != null) {
                    backgroundGradientDisposable.dispose();
                }
                backgroundGradientDisposable = backgroundGradientDrawable.drawExactBoundsSize(canvas, this);
            } else {
                drawable.draw(canvas);
            }
        } else if (drawable instanceof BitmapDrawable bitmapDrawable) {
            if (bitmapDrawable.getTileModeX() == Shader.TileMode.REPEAT) {
                canvas.save();
                float scale = 2.0f / AndroidUtilities.density;
                canvas.scale(scale, scale);
                drawable.setBounds(0, 0,
                        (int) Math.ceil(getMeasuredWidth() / scale),
                        (int) Math.ceil(getMeasuredHeight() / scale));
            } else {
                int viewHeight = getMeasuredHeight();
                float scaleX = (float) getMeasuredWidth() / (float) drawable.getIntrinsicWidth();
                float scaleY = (float) viewHeight / (float) drawable.getIntrinsicHeight();
                float scale = Math.max(scaleX, scaleY);
                int width = (int) Math.ceil(drawable.getIntrinsicWidth() * scale);
                int height = (int) Math.ceil(drawable.getIntrinsicHeight() * scale);
                int x = (getMeasuredWidth() - width) / 2;
                int y = (viewHeight - height) / 2;
                canvas.save();
                canvas.clipRect(0, 0, width, getMeasuredHeight());
                drawable.setBounds(x, y, x + width, y + height);
            }
            drawable.draw(canvas);
            canvas.restore();
        }
        if (shadowDrawable != null) {
            shadowDrawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
            shadowDrawable.draw(canvas);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cleanup();
    }

    @Override
    protected void dispatchSetPressed(boolean pressed) {
    }
}
