package io.github.chiyomeow.chiyogram.core.config;

/**
 * Six-tier data ownership scope distinguishing global, device, ephemeral slot, and durable user data.
 */
public enum ConfigScope {
    /** App-wide preference shared across all accounts (e.g. appearance, update channel). */
    GLOBAL,
    /** Tied to the physical device / installation (e.g. push endpoint, update ETag cache). */
    DEVICE,
    /** Ephemeral runtime state tied to a Telegram account slot index (reused across logout/login). */
    ACCOUNT_SLOT,
    /** Durable per-account data keyed by permanent Telegram userId. */
    USER_ID,
    /** Durable per-account, per-dialog data (keyed by userId + dialogId). */
    USER_DIALOG,
    /** Durable per-account, per-dialog, per-message data (keyed by userId + dialogId + messageId). */
    USER_DIALOG_MESSAGE
}
