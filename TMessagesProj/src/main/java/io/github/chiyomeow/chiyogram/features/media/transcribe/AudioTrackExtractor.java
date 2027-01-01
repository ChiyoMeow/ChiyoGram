package io.github.chiyomeow.chiyogram.features.media.transcribe;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import org.telegram.messenger.ApplicationLoader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

/**
 * Extracts and prepares audio tracks from voice/round-video files into isolated, unique temporary
 * files inside the app cache directory, guaranteeing cleanup of both native codecs and temp files.
 *
 * <p>Unlike legacy {@code TranscribeHelper}:
 * <ul>
 *     <li>Extraction or transcoding failures ALWAYS fail fast with an {@link IOException} rather
 *         than silently falling back to uploading raw video containers or mismatched audio formats.</li>
 *     <li>OpenAI-compatible {@code input_audio} payloads are verified/transcoded so the declared
 *         {@code format} ({@code "wav"} or {@code "mp3"}) strictly matches the actual payload bytes.</li>
 * </ul>
 */
public final class AudioTrackExtractor {

    public static final int MAX_WAV_BYTES = 24 * 1024 * 1024;
    private static final int WAV_HEADER_BYTES = 44;

    public record PreparedAudio(byte[] bytes, String format) {
    }

    @FunctionalInterface
    public interface ExtractorEngine {
        void extract(File inputFile, File outputFile) throws IOException;
    }

    @FunctionalInterface
    public interface WavTranscoder {
        byte[] transcodeToWav(File inputFile) throws IOException;
    }

    private static final String TEMP_DIR_NAME = "chiyogram_transcribe";
    private static final int SAMPLE_BUFFER_BYTES = 64 * 1024;
    private static final long CODEC_TIMEOUT_US = 10_000L;

    private AudioTrackExtractor() {
    }

    /**
     * Detects the container/codec signature from the leading bytes of an audio payload.
     */
    public static String detectAudioFormat(byte[] bytes) {
        if (bytes == null || bytes.length < 2) {
            return "unknown";
        }
        if (bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'A' && bytes[10] == 'V' && bytes[11] == 'E') {
            return "wav";
        }
        if (bytes.length >= 3
                && bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3') {
            return "mp3";
        }
        if ((bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xE0) == 0xE0
                && (bytes[1] & 0x06) != 0x00) {
            return "mp3";
        }
        if (bytes.length >= 4
                && bytes[0] == 'O' && bytes[1] == 'g' && bytes[2] == 'g' && bytes[3] == 'S') {
            return "ogg";
        }
        if (bytes.length >= 8
                && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') {
            return "m4a";
        }
        return "unknown";
    }

    public static boolean isValidWav(byte[] bytes) {
        return bytes != null && bytes.length >= WAV_HEADER_BYTES && "wav".equals(detectAudioFormat(bytes));
    }

    /**
     * Wraps raw little-endian 16-bit PCM samples in a standard 44-byte RIFF/WAVE header.
     */
    public static byte[] wrapPcm16AsWav(byte[] pcmData, int sampleRate, int channels) throws IOException {
        if (pcmData == null || pcmData.length == 0) {
            throw new IOException("Decoded PCM audio is empty");
        }
        if (sampleRate <= 0 || channels <= 0 || channels > 8) {
            throw new IOException("Unsupported audio stream parameters");
        }
        if (pcmData.length > MAX_WAV_BYTES - WAV_HEADER_BYTES) {
            throw new IOException("Decoded WAV audio exceeds maximum allowed size");
        }
        int dataSize = pcmData.length;
        int riffChunkSize = 36 + dataSize;
        int byteRate = sampleRate * channels * 2;
        short blockAlign = (short) (channels * 2);

        ByteBuffer out = ByteBuffer.allocate(WAV_HEADER_BYTES + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        out.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        out.putInt(riffChunkSize);
        out.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        out.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        out.putInt(16); // PCM subchunk size
        out.putShort((short) 1); // AudioFormat = 1 (PCM)
        out.putShort((short) channels);
        out.putInt(sampleRate);
        out.putInt(byteRate);
        out.putShort(blockAlign);
        out.putShort((short) 16); // BitsPerSample
        out.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        out.putInt(dataSize);
        out.put(pcmData);
        return out.array();
    }

    /**
     * Prepares audio strictly compatible with OpenAI {@code input_audio} ({@code "wav"} or
     * {@code "mp3"}). Existing WAV/MP3 non-video files are passed through directly with their
     * true format; OGG voice messages and video audio tracks are transcoded to real PCM WAV.
     */
    public static PreparedAudio prepareAudioForOpenAi(
            File inputFile,
            boolean extractAudioFromVideo,
            File tempCacheDir,
            ExtractorEngine extractorEngine,
            WavTranscoder wavTranscoder
    ) throws IOException {
        if (inputFile == null || !inputFile.isFile()) {
            throw new IOException("Audio source file not found");
        }
        if (!extractAudioFromVideo) {
            byte[] rawBytes = Files.readAllBytes(inputFile.toPath());
            String detected = detectAudioFormat(rawBytes);
            if ("wav".equals(detected) || "mp3".equals(detected)) {
                return new PreparedAudio(rawBytes, detected);
            }
            if (wavTranscoder == null) {
                throw new IOException("Audio WAV transcoder is unavailable");
            }
            byte[] wavBytes = wavTranscoder.transcodeToWav(inputFile);
            if (!isValidWav(wavBytes)) {
                throw new IOException("Transcoded audio is not valid WAV");
            }
            return new PreparedAudio(wavBytes, "wav");
        }

        if (extractorEngine == null) {
            throw new IllegalArgumentException("ExtractorEngine must not be null");
        }
        if (wavTranscoder == null) {
            throw new IOException("Audio WAV transcoder is unavailable");
        }
        File workDir = resolveTempDir(tempCacheDir);
        File tempFile = File.createTempFile("transcribe_", ".m4a", workDir);
        try {
            extractorEngine.extract(inputFile, tempFile);
            if (Thread.currentThread().isInterrupted()) {
                throw new IOException("Audio extraction cancelled");
            }
            if (!tempFile.isFile() || tempFile.length() <= 0L) {
                throw new IOException("Extracted audio track is empty");
            }
            byte[] wavBytes = wavTranscoder.transcodeToWav(tempFile);
            if (!isValidWav(wavBytes)) {
                throw new IOException("Transcoded video audio is not valid WAV");
            }
            return new PreparedAudio(wavBytes, "wav");
        } finally {
            deleteQuietly(tempFile);
        }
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

    static byte[] transcodeToWavWithAndroidMediaApis(File inputFile) throws IOException {
        MediaExtractor extractor = null;
        MediaCodec codec = null;
        boolean codecStarted = false;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(inputFile.getAbsolutePath());

            MediaFormat audioFormat = null;
            int audioTrackIndex = -1;
            String mime = null;
            int trackCount = extractor.getTrackCount();
            for (int i = 0; i < trackCount; i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String candidateMime = format.getString(MediaFormat.KEY_MIME);
                if (candidateMime != null && candidateMime.startsWith("audio/")) {
                    audioFormat = format;
                    audioTrackIndex = i;
                    mime = candidateMime;
                    break;
                }
            }
            if (audioFormat == null || audioTrackIndex < 0 || mime == null) {
                throw new IOException("No audio track found for WAV transcoding");
            }

            int sampleRate = audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    : 48000;
            int channels = audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    : 1;

            extractor.selectTrack(audioTrackIndex);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(audioFormat, null, null, 0);
            codec.start();
            codecStarted = true;

            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(64 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean sawInputEos = false;
            boolean sawOutputEos = false;

            while (!sawOutputEos) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Audio transcoding cancelled");
                }
                if (!sawInputEos) {
                    int inputIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US);
                    if (inputIndex >= 0) {
                        ByteBuffer inputBuffer = codec.getInputBuffer(inputIndex);
                        if (inputBuffer != null) {
                            int sampleSize = extractor.readSampleData(inputBuffer, 0);
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                sawInputEos = true;
                            } else {
                                long pts = extractor.getSampleTime();
                                codec.queueInputBuffer(inputIndex, 0, sampleSize, Math.max(0L, pts), 0);
                                extractor.advance();
                            }
                        }
                    }
                }

                int outputIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US);
                if (outputIndex >= 0) {
                    try {
                        if (info.size > 0) {
                            if (pcmOut.size() + info.size > MAX_WAV_BYTES - WAV_HEADER_BYTES) {
                                throw new IOException("Decoded WAV audio exceeds maximum allowed size");
                            }
                            ByteBuffer outputBuffer = codec.getOutputBuffer(outputIndex);
                            if (outputBuffer != null) {
                                outputBuffer.position(info.offset);
                                outputBuffer.limit(info.offset + info.size);
                                byte[] chunk = new byte[info.size];
                                outputBuffer.get(chunk);
                                pcmOut.write(chunk);
                            }
                        }
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true;
                        }
                    } finally {
                        codec.releaseOutputBuffer(outputIndex, false);
                    }
                } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFormat = codec.getOutputFormat();
                    if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }

            return wrapPcm16AsWav(pcmOut.toByteArray(), sampleRate, channels);
        } finally {
            if (codec != null) {
                if (codecStarted) {
                    try {
                        codec.stop();
                    } catch (Throwable ignore) {
                    }
                }
                try {
                    codec.release();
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
