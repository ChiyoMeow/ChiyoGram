package io.github.chiyomeow.chiyogram.features.media.audio;

import android.media.AudioRecord;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

import androidx.annotation.Nullable;

import io.github.chiyomeow.chiyogram.features.media.MediaConfig;

/**
 * Pure-Java voice recording enhancement helper managing Android audio effects
 * (AGC, AEC, NoiseSuppressor), replacing legacy {@code AudioEnhance.kt}.
 */
public final class AudioEnhanceHelper {

    private static final Object LOCK = new Object();

    @Nullable
    private static AutomaticGainControl automaticGainControl;
    @Nullable
    private static AcousticEchoCanceler acousticEchoCanceler;
    @Nullable
    private static NoiseSuppressor noiseSuppressor;

    private AudioEnhanceHelper() {
    }

    public static void initVoiceEnhance(@Nullable AudioRecord audioRecord) {
        if (audioRecord == null || !MediaConfig.NOISE_SUPPRESS_AND_VOICE_ENHANCE.get()) {
            return;
        }
        int sessionId = audioRecord.getAudioSessionId();
        synchronized (LOCK) {
            releaseVoiceEnhanceLocked();
            if (AutomaticGainControl.isAvailable()) {
                automaticGainControl = AutomaticGainControl.create(sessionId);
                if (automaticGainControl != null) {
                    automaticGainControl.setEnabled(true);
                }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                acousticEchoCanceler = AcousticEchoCanceler.create(sessionId);
                if (acousticEchoCanceler != null) {
                    acousticEchoCanceler.setEnabled(true);
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId);
                if (noiseSuppressor != null) {
                    noiseSuppressor.setEnabled(true);
                }
            }
        }
    }

    public static void releaseVoiceEnhance() {
        synchronized (LOCK) {
            releaseVoiceEnhanceLocked();
        }
    }

    private static void releaseVoiceEnhanceLocked() {
        if (automaticGainControl != null) {
            automaticGainControl.release();
            automaticGainControl = null;
        }
        if (acousticEchoCanceler != null) {
            acousticEchoCanceler.release();
            acousticEchoCanceler = null;
        }
        if (noiseSuppressor != null) {
            noiseSuppressor.release();
            noiseSuppressor = null;
        }
    }

    public static boolean isAvailable() {
        return AutomaticGainControl.isAvailable()
                || NoiseSuppressor.isAvailable()
                || AcousticEchoCanceler.isAvailable();
    }
}
