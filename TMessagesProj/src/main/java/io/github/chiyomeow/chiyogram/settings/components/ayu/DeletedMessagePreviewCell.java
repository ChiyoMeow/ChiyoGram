package io.github.chiyomeow.chiyogram.settings.components.ayu;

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
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.BackgroundGradientDrawable;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarRadiusHelper;
import io.github.chiyomeow.chiyogram.features.messages.TimeStringHelper;

@SuppressLint("ViewConstructor")
public class DeletedMessagePreviewCell extends LinearLayout {

    private BackgroundGradientDrawable.Disposable backgroundGradientDisposable;
    private final ChatMessageCell messageCell;
    private final MessageObject messageObject;

    public DeletedMessagePreviewCell(Context context, BaseFragment fragment) {
        super(context);

        int currentAccount = UserConfig.selectedAccount;
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        setWillNotDraw(false);
        setOrientation(LinearLayout.VERTICAL);
        setPadding(0, dp(10), 0, dp(10));

        int date = (int) (System.currentTimeMillis() / 1000);
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.date = date;
        message.dialog_id = -1;
        message.flags = TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
        message.id = 1;
        message.message = getString(R.string.DeletedMarkPreviewMessage);
        message.media = new TLRPC.TL_messageMediaEmpty();
        message.out = false;
        message.ayuDeleted = true;
        message.peer_id = new TLGen_Peer_peerChat();
        message.peer_id.chat_id = 1;
        message.from_id = new TLGen_Peer_peerUser();
        long selfId = UserConfig.getInstance(currentAccount).getClientUserId();
        message.from_id.user_id = selfId != 0 ? selfId : 1;

        messageObject = new MessageObject(currentAccount, message, true, false);
        messageObject.forceAvatar = true;

        messageCell = new ChatMessageCell(context, currentAccount, false, null, resourcesProvider);
        messageCell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
            @Override
            public boolean canPerformActions() {
                return false;
            }
        });
        messageCell.isChat = true;
        messageCell.setFullyDraw(true);
        messageCell.setMessageObject(messageObject, null, false, false, false);
        addView(messageCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    public void updatePreview() {
        TimeStringHelper.resetDeletedSpan();
        messageObject.resetLayout();
        messageCell.setMessageObject(messageObject, null, false, false, false);
        messageCell.invalidate();
        invalidate();
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        super.dispatchDraw(canvas);
        ImageReceiver avatarImage = messageCell.getAvatarImage();
        if (avatarImage != null) {
            int size = avatarImage.getImageWidth() > 0 ? (int) avatarImage.getImageWidth() : dp(42);
            int y = messageCell.getTop() + messageCell.getPaddingTop() + messageCell.getLayoutHeight() - dp(44);
            int minY = messageCell.getTop() + dp(4);
            if (y < minY) {
                y = minY;
            }
            if (avatarImage.getImageWidth() <= 0) {
                avatarImage.setImageCoords(dp(6), y, size, size);
            } else {
                avatarImage.setImageY(y);
            }
            avatarImage.setRoundRadius(AvatarRadiusHelper.getRadiusPx(size, false, 16));
            avatarImage.setVisible(true, false);
            avatarImage.setAlpha(1f);
            avatarImage.draw(canvas);
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        Drawable drawable = Theme.getCachedWallpaperNonBlocking();
        if (drawable == null) {
            return;
        }
        drawable.setAlpha(255);
        if (drawable instanceof ColorDrawable || drawable instanceof GradientDrawable || drawable instanceof MotionBackgroundDrawable) {
            drawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
            if (drawable instanceof BackgroundGradientDrawable backgroundGradientDrawable) {
                backgroundGradientDisposable = backgroundGradientDrawable.drawExactBoundsSize(canvas, this);
            } else {
                drawable.draw(canvas);
            }
        } else if (drawable instanceof BitmapDrawable bitmapDrawable) {
            if (bitmapDrawable.getTileModeX() == Shader.TileMode.REPEAT) {
                canvas.save();
                float scale = 2.0f / AndroidUtilities.density;
                canvas.scale(scale, scale);
                drawable.setBounds(0, 0, (int) Math.ceil(getMeasuredWidth() / scale), (int) Math.ceil(getMeasuredHeight() / scale));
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
                canvas.clipRect(0, 0, getMeasuredWidth(), getMeasuredHeight());
                drawable.setBounds(x, y, x + width, y + height);
            }
            drawable.draw(canvas);
            canvas.restore();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (backgroundGradientDisposable != null) {
            backgroundGradientDisposable.dispose();
            backgroundGradientDisposable = null;
        }
    }

    @Override
    protected void dispatchSetPressed(boolean pressed) {
    }
}
