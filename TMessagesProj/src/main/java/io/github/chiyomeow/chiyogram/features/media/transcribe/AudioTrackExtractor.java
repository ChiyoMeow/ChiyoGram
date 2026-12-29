package io.github.chiyomeow.chiyogram.features.media.transcribe;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import org.telegram.messenger.ApplicationLoader;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;

/**
 * Extracts the audio track from round-video/video files into an isolated, unique temporary file
 * inside the app cache directory, guaranteeing cleanup of both native codecs and temp files.
 *
 * <p>Unlike legacy {@code TranscribeHelper}, extraction failures ALWAYS fail fast with an
 * {@link IOException} rather than silently falling back to uploading the raw video container.
 */
public final class AudioTrackExtractor {

    @FunctionalInterface
    public interface ExtractorEngine {
        void extract(File inputFile, File outputFile) throws IOException;
    }

    private static final String TEMP_DIR_NAME = "chiyogram_transcribe";
    private static final int SAMPLE_BUFFER_BYTES = 64 * 1024;

    private AudioTrackExtractor() {
    }

    public static byte[] readAudioBytes(File inputFile, boolean extractAudioFromVideo) throws IOException {
        return readAudioBytes(inputFile, extractAudioFromVideo, null, AudioTrackExtractor::extractWithAndroidMediaApis);
    }

    public static byte[] readAudioBytes(
            File inputFile,
            boolean extractAudioFromVideo,
            File tempCacheDir,
            ExtractorEngine engine
    ) throws IOException {
        if (inputFile == null || !inputFile.isFile()) {
            throw new IOException("Audio source file not found");
        }
        if (!extractAudioFromVideo) {
            return Files.readAllBytes(inputFile.toPath());
        }
        if (engine == null) {
            throw new IllegalArgumentException("ExtractorEngine must not be null");
        }
        File workDir = resolveTempDir(tempCacheDir);
        File tempFile = File.createTempFile("transcribe_", ".m4a", workDir);
        try {
            engine.extract(inputFile, tempFile);
            if (Thread.currentThread().isInterrupted()) {
                throw new IOException("Audio extraction cancelled");
            }
            if (!tempFile.isFile() || tempFile.length() <= 0L) {
                throw new IOException("Extracted audio track is empty");
            }
            return Files.readAllBytes(tempFile.toPath());
        } finally {
            deleteQuietly(tempFile);
        }
    }

    static void extractWithAndroidMediaApis(File inputFile, File outputFile) throws IOException {
        MediaExtractor extractor = null;
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(inputFile.getAbsolutePath());

            MediaFormat audioFormat = null;
            int audioTrackIndex = -1;
            int trackCount = extractor.getTrackCount();
            for (int i = 0; i < trackCount; i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioFormat = format;
                    audioTrackIndex = i;
                    break;
                }
            }
            if (audioFormat == null || audioTrackIndex < 0) {
                throw new IOException("No audio track found in video");
            }

            muxer = new MediaMuxer(outputFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxerTrackIndex = muxer.addTrack(audioFormat);
            muxer.start();
            muxerStarted = true;

            extractor.selectTrack(audioTrackIndex);
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            ByteBuffer buffer = ByteBuffer.allocate(SAMPLE_BUFFER_BYTES);

            while (true) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Audio extraction cancelled");
                }
                int sampleSize = extractor.readSampleData(buffer, 0);
                if (sampleSize < 0) {
                    break;
                }
                bufferInfo.offset = 0;
                bufferInfo.size = sampleSize;
                bufferInfo.presentationTimeUs = extractor.getSampleTime();
                bufferInfo.flags = 0;
                muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo);
                extractor.advance();
            }
        } finally {
            if (muxer != null) {
                if (muxerStarted) {
                    try {
                        muxer.stop();
                    } catch (Throwable ignore) {
                    }
                }
                try {
                    muxer.release();
                } catch (Throwable ignore) {
                }
            }
            if (extractor != null) {
                try {
                    extractor.release();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static File resolveTempDir(File overrideCacheDir) throws IOException {
        File base = overrideCacheDir;
        if (base == null) {
            try {
                if (ApplicationLoader.applicationContext != null) {
                    base = ApplicationLoader.applicationContext.getCacheDir();
                }
            } catch (Throwable ignore) {
            }
        }
        if (base == null) {
            String tmp = System.getProperty("java.io.tmpdir");
            if (tmp != null && !tmp.trim().isEmpty()) {
                base = new File(tmp);
            }
        }
        if (base == null) {
            throw new IOException("Unable to resolve cache directory for audio extraction");
        }
        File dir = new File(base, TEMP_DIR_NAME);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Unable to create audio extraction cache directory");
        }
        return dir;
    }

    private static void deleteQuietly(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        try {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        } catch (Throwable ignore) {
        }
    }
}
