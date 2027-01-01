package io.github.chiyomeow.chiyogram.core.process;

import static android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK;
import static android.content.Intent.FLAG_ACTIVITY_NEW_TASK;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.IntentCompat;

import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * Isolated {@code :chiyogram_restart} helper activity that performs a clean cold process restart
 * of the main ChiyoGram process and relaunches the requested activity stack.
 *
 * <p>Replaces legacy {@code tw.nekomimi.nekogram.helpers.AppRestartHelper} while validating
 * restart intents and target PID before terminating the main process.
 */
public final class AppRestartActivity extends Activity {

    public static final String KEY_RESTART_INTENTS = "chiyogram_restart_intents";
    public static final String KEY_MAIN_PROCESS_PID = "chiyogram_main_process_pid";

    /**
     * Convenience helper that restarts the application into {@link LaunchActivity}.
     */
    public static void triggerRebirth(@Nullable Context context) {
        if (context == null) {
            return;
        }
        triggerRebirth(context, new Intent(context, LaunchActivity.class));
    }

    /**
     * Triggers a cold restart in the dedicated {@code :chiyogram_restart} process.
     * Safely no-ops if {@code context} is null or no non-null {@code nextIntents} are supplied.
     */
    public static void triggerRebirth(@Nullable Context context, @Nullable Intent... nextIntents) {
        if (context == null) {
            return;
        }
        ArrayList<Intent> sanitized = sanitizeIntents(nextIntents);
        if (sanitized.isEmpty()) {
            return;
        }
        sanitized.get(0).addFlags(FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK);
        Intent restartIntent = new Intent(context, AppRestartActivity.class);
        restartIntent.addFlags(FLAG_ACTIVITY_NEW_TASK);
        restartIntent.putParcelableArrayListExtra(KEY_RESTART_INTENTS, sanitized);
        restartIntent.putExtra(KEY_MAIN_PROCESS_PID, Process.myPid());
        context.startActivity(restartIntent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent incoming = getIntent();
        ArrayList<Intent> rawIntents = incoming != null
                ? IntentCompat.getParcelableArrayListExtra(incoming, KEY_RESTART_INTENTS, Intent.class)
                : null;
        ArrayList<Intent> intents = sanitizeIntentList(rawIntents);
        if (intents.isEmpty()) {
            // Never kill the main process if launch parameters are missing or invalid!
            finish();
            return;
        }
        int mainPid = incoming.getIntExtra(KEY_MAIN_PROCESS_PID, -1);
        if (isValidPidToKill(mainPid, Process.myPid())) {
            Process.killProcess(mainPid);
        }
        startActivities(intents.toArray(new Intent[0]));
        finish();
        Runtime.getRuntime().exit(0);
    }

    /**
     * Validates that a target PID is strictly positive and distinct from the current restart
     * process PID (preventing {@code killProcess(-1)} or self-termination before relaunch).
     */
    public static boolean isValidPidToKill(int mainPid, int currentPid) {
        return mainPid > 0 && mainPid != currentPid;
    }

    @NonNull
    public static ArrayList<Intent> sanitizeIntents(@Nullable Intent... rawIntents) {
        ArrayList<Intent> out = new ArrayList<>();
        if (rawIntents == null) {
            return out;
        }
        for (Intent intent : rawIntents) {
            if (intent != null) {
                out.add(intent);
            }
        }
        return out;
    }

    @NonNull
    public static ArrayList<Intent> sanitizeIntentList(@Nullable List<Intent> rawIntents) {
        ArrayList<Intent> out = new ArrayList<>();
        if (rawIntents == null) {
            return out;
        }
        for (Intent intent : rawIntents) {
            if (intent != null) {
                out.add(intent);
            }
        }
        return out;
    }
}
