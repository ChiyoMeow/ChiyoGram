package io.github.chiyomeow.chiyogram.utils.text;

import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

/**
 * Pure message entity deep-copy utility backed by Telegram's TL stream serialization on Android,
 * plus a pure-Java fallback copier for common entity subclasses in JVM tests where JNI
 * {@link NativeByteBuffer} is unavailable.
 */
public final class MessageEntityUtils {

    private MessageEntityUtils() {
    }

    /**
     * Deep-copies a {@link TLRPC.MessageEntity}, preserving custom-emoji {@code document}
     * references that TL serialization omits.
     */
    @Nullable
    public static TLRPC.MessageEntity copyMessageEntity(@Nullable TLRPC.MessageEntity entity) {
        if (entity == null) {
            return null;
        }
        NativeByteBuffer data = null;
        try {
            data = new NativeByteBuffer(entity.getObjectSize());
            entity.serializeToStream(data);
            data.rewind();
            final int constructor = data.readInt32(true);
            final TLRPC.MessageEntity result = TLRPC.MessageEntity.TLdeserialize(data, constructor, true);
            if (result instanceof TLRPC.TL_messageEntityCustomEmoji customResult
                    && entity instanceof TLRPC.TL_messageEntityCustomEmoji customSrc) {
                customResult.document = customSrc.document;
            }
            return result;
        } catch (UnsatisfiedLinkError | ExceptionInInitializerError jniUnavailable) {
            return copyEntityPureJava(entity);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        } finally {
            if (data != null) {
                try {
                    data.reuse();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    /**
     * Pure-Java deep-copy fallback for common {@link TLRPC.MessageEntity} types (used in offline
     * JVM tests where native {@code NativeByteBuffer} JNI is absent).
     */
    @Nullable
    public static TLRPC.MessageEntity copyEntityPureJava(@Nullable TLRPC.MessageEntity entity) {
        if (entity == null) {
            return null;
        }
        TLRPC.MessageEntity copy;
        if (entity instanceof TLRPC.TL_messageEntityBold) {
            copy = new TLRPC.TL_messageEntityBold();
        } else if (entity instanceof TLRPC.TL_messageEntityItalic) {
            copy = new TLRPC.TL_messageEntityItalic();
        } else if (entity instanceof TLRPC.TL_messageEntityCode) {
            copy = new TLRPC.TL_messageEntityCode();
        } else if (entity instanceof TLRPC.TL_messageEntityStrike) {
            copy = new TLRPC.TL_messageEntityStrike();
        } else if (entity instanceof TLRPC.TL_messageEntityUnderline) {
            copy = new TLRPC.TL_messageEntityUnderline();
        } else if (entity instanceof TLRPC.TL_messageEntitySpoiler) {
            copy = new TLRPC.TL_messageEntitySpoiler();
        } else if (entity instanceof TLRPC.TL_messageEntityPre src) {
            TLRPC.TL_messageEntityPre pre = new TLRPC.TL_messageEntityPre();
            pre.language = src.language;
            copy = pre;
        } else if (entity instanceof TLRPC.TL_messageEntityTextUrl src) {
            TLRPC.TL_messageEntityTextUrl url = new TLRPC.TL_messageEntityTextUrl();
            url.url = src.url;
            copy = url;
        } else if (entity instanceof TLRPC.TL_messageEntityCustomEmoji src) {
            TLRPC.TL_messageEntityCustomEmoji ce = new TLRPC.TL_messageEntityCustomEmoji();
            ce.document_id = src.document_id;
            ce.document = src.document;
            copy = ce;
        } else if (entity instanceof TLRPC.TL_messageEntityBlockquote src) {
            TLRPC.TL_messageEntityBlockquote bq = new TLRPC.TL_messageEntityBlockquote();
            bq.collapsed = src.collapsed;
            copy = bq;
        } else if (entity instanceof TLRPC.TL_messageEntityUrl) {
            copy = new TLRPC.TL_messageEntityUrl();
        } else if (entity instanceof TLRPC.TL_messageEntityMention) {
            copy = new TLRPC.TL_messageEntityMention();
        } else if (entity instanceof TLRPC.TL_messageEntityHashtag) {
            copy = new TLRPC.TL_messageEntityHashtag();
        } else if (entity instanceof TLRPC.TL_messageEntityBotCommand) {
            copy = new TLRPC.TL_messageEntityBotCommand();
        } else if (entity instanceof TLRPC.TL_messageEntityMentionName src) {
            TLRPC.TL_messageEntityMentionName mn = new TLRPC.TL_messageEntityMentionName();
            mn.user_id = src.user_id;
            copy = mn;
        } else {
            return null;
        }
        copy.offset = entity.offset;
        copy.length = entity.length;
        copy.flags = entity.flags;
        return copy;
    }
}
