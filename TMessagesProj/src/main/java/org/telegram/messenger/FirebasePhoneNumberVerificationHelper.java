package org.telegram.messenger;

import android.content.Context;

import androidx.annotation.Nullable;

import com.google.android.gms.tasks.CancellationToken;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;

import org.telegram.tgnet.TLRPC;

import java.util.Collections;
import java.util.List;

/**
 * Privacy-preserving no-op stub for Firebase Phone Number Verification (FPNV).
 * FPNV is bound to Telegram's official app package/signature origin and is stripped in ChiyoGram.
 * Login automatically falls back to Passkeys and standard verification codes.
 */
public class FirebasePhoneNumberVerificationHelper {

    public static class VerificationSupportResult {
        public boolean isSupported() {
            return false;
        }

        public int getSimSlot() {
            return -1;
        }

        @Nullable
        public String getCarrierId() {
            return null;
        }
    }

    public static class SimInfo {
        public int slot = -1;
        public String carrierName;
        public String phoneNumber;
    }

    private FirebasePhoneNumberVerificationHelper() {
    }

    public static SimInfo getSimInfo(Context context, VerificationSupportResult result) {
        return new SimInfo();
    }

    public static void getVerificationSupportInfo(Utilities.Callback<List<VerificationSupportResult>> callback) {
        if (callback != null) {
            callback.run(Collections.emptyList());
        }
    }

    public static Task<TLRPC.auth_Authorization> loginViaFirebasePhoneNumberVerification(
            Context context,
            int currentAccount,
            CancellationToken cancellationToken,
            @Nullable Runnable onVerifying
    ) {
        TaskCompletionSource<TLRPC.auth_Authorization> source = new TaskCompletionSource<>(cancellationToken);
        source.trySetException(new UnsupportedOperationException("Firebase PNV is disabled in ChiyoGram"));
        return source.getTask();
    }
}
