package io.github.chiyomeow.chiyogram.features.media.background;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Immutable ownership identity for a single screen-off background video takeover attempt.
 *
 * <p>Binds a monotonic {@code sessionId} to the exact account slot, real Telegram {@code userId}
 * (detecting logout and slot reuse), opaque {@code mediaIdentity}, and reference-equal
 * {@code playerToken}.
 */
public final class BackgroundVideoSession {

    public final long sessionId;
    public final int account;
    public final long accountUserId;
    @NonNull
    public final String mediaIdentity;
    @NonNull
    public final Object playerToken;
    public final long createdAtElapsedMs;

    public BackgroundVideoSession(
            long sessionId,
            int account,
            long accountUserId,
            @NonNull String mediaIdentity,
            @NonNull Object playerToken,
            long createdAtElapsedMs
    ) {
        if (sessionId <= 0L) {
            throw new IllegalArgumentException("sessionId must be positive");
        }
        if (account < 0) {
            throw new IllegalArgumentException("account must be non-negative");
        }
        if (accountUserId <= 0L) {
            throw new IllegalArgumentException("accountUserId must be positive");
        }
        Objects.requireNonNull(mediaIdentity, "mediaIdentity");
        if (mediaIdentity.trim().isEmpty()) {
            throw new IllegalArgumentException("mediaIdentity must not be blank");
        }
        this.sessionId = sessionId;
        this.account = account;
        this.accountUserId = accountUserId;
        this.mediaIdentity = mediaIdentity;
        this.playerToken = Objects.requireNonNull(playerToken, "playerToken");
        this.createdAtElapsedMs = createdAtElapsedMs;
    }

    /**
     * Checks whether a foreground viewer return or playback control refers to the exact same
     * account slot, owning user ID, media item, and player instance.
     */
    public boolean matchesOwner(
            int candidateAccount,
            long candidateAccountUserId,
            @Nullable String candidateMediaIdentity,
            @Nullable Object candidatePlayerToken
    ) {
        return this.account == candidateAccount
                && this.accountUserId == candidateAccountUserId
                && this.mediaIdentity.equals(candidateMediaIdentity)
                && this.playerToken == candidatePlayerToken;
    }

    public boolean matchesAccountOwner(int candidateAccount, long candidateAccountUserId) {
        return this.account == candidateAccount && this.accountUserId == candidateAccountUserId;
    }
}
