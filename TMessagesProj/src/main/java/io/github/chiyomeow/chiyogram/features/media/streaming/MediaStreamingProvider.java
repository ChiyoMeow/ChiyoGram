package io.github.chiyomeow.chiyogram.features.media.streaming;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.OsConstants;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.FileStreamLoadOperation;
import org.telegram.tgnet.TLRPC;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Read-only {@link ContentProvider} exposing Telegram media streams to external video players
 * under {@code ${applicationId}.streaming} via {@link StorageManager#openProxyFileDescriptor}.
 *
 * <p>Replaces legacy {@code tw.nekomimi.nekogram.streaming.MediaStreamingProvider} with safe
 * query-parameter parsing, guaranteed data-source cleanup on failure/EOF/release, and
 * null-safe lifecycle handling.
 */
public class MediaStreamingProvider extends ContentProvider {

    public static final String DEFAULT_VIDEO_MIME = "video/mp4";

    private HandlerThread callbackThread;
    private Handler callbackHandler;
    private StorageManager storageManager;

    /**
     * Pure-Java abstraction over Media3 {@link DataSource} enabling deterministic JVM testing of
     * read, EOF, I/O error cleanup, and early player release behavior.
     */
    public interface StreamSource {
        long open(long offset, long length) throws IOException;

        int read(@NonNull byte[] buffer, int offset, int length) throws IOException;

        void close() throws IOException;
    }

    /**
     * Stateful read session managing {@link StreamSource} lifecycle with guaranteed {@code close()}
     * cleanup on probe failure, read failure, EOF, and player release.
     */
    public static final class StreamingReadSession {
        private final StreamSource source;
        private final long size;
        private final AtomicBoolean released = new AtomicBoolean(false);

        public StreamingReadSession(@NonNull StreamSource source, @Nullable Long fallbackSize) {
            this.source = Objects.requireNonNull(source, "source");
            long probed = probeSize(source);
            if (probed > 0L) {
                this.size = probed;
            } else if (fallbackSize != null && fallbackSize > 0L) {
                this.size = fallbackSize;
            } else {
                this.size = 0L;
            }
        }

        private static long probeSize(@NonNull StreamSource source) {
            try {
                return source.open(0L, C.LENGTH_UNSET);
            } catch (IOException e) {
                FileLog.e(e);
                return 0L;
            } finally {
                closeQuietly(source);
            }
        }

        public long getSize() {
            return size;
        }

        public boolean isReleased() {
            return released.get();
        }

        public int read(long offset, int length, @Nullable byte[] data) throws IOException {
            if (released.get()) {
                throw new IOException("Stream session already released");
            }
            if (data == null || offset < 0L || length < 0 || length > data.length) {
                throw new IllegalArgumentException("Invalid read arguments");
            }
            if (length == 0) {
                return 0;
            }
            if (size > 0L && offset >= size) {
                return 0;
            }
            int effectiveLength = length;
            if (size > 0L) {
                long remaining = size - offset;
                if (remaining < effectiveLength) {
                    effectiveLength = (int) remaining;
                }
            }
            IOException primary = null;
            try {
                source.open(offset, effectiveLength);
                if (released.get()) {
                    throw new IOException("Stream session released during read");
                }
                int bytesRead = source.read(data, 0, effectiveLength);
                return bytesRead <= 0 ? 0 : bytesRead;
            } catch (IOException e) {
                primary = e;
                throw e;
            } finally {
                try {
                    source.close();
                } catch (IOException closeError) {
                    if (primary != null) {
                        primary.addSuppressed(closeError);
                    } else {
                        FileLog.e(closeError);
                    }
                }
            }
        }

        public void release() {
            if (released.compareAndSet(false, true)) {
                closeQuietly(source);
            }
        }

        private static void closeQuietly(@NonNull StreamSource source) {
            try {
                source.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Nullable
    public static Long parseSizeParam(@Nullable String rawSize) {
        if (rawSize == null) {
            return null;
        }
        String trimmed = rawSize.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(trimmed);
            return parsed >= 0L ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @NonNull
    public static String resolveMimeType(@Nullable String rawMime) {
        if (rawMime == null) {
            return DEFAULT_VIDEO_MIME;
        }
        String trimmed = rawMime.trim();
        return trimmed.isEmpty() ? DEFAULT_VIDEO_MIME : trimmed;
    }

    /**
     * Ensures an encoded query string (without leading {@code '?'}) contains a valid non-empty
     * {@code mime=} parameter, substituting {@link #DEFAULT_VIDEO_MIME} when missing or blank
     * while preserving all other query parameters untouched.
     */
    @NonNull
    public static String normalizeQueryMime(@Nullable String encodedQuery) {
        String encodedDefault = encodeQueryValue(DEFAULT_VIDEO_MIME);
        if (encodedQuery == null || encodedQuery.isEmpty()) {
            return "mime=" + encodedDefault;
        }
        String[] parts = encodedQuery.split("&", -1);
        StringBuilder out = new StringBuilder(encodedQuery.length() + 24);
        boolean foundMime = false;
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            String key = eq >= 0 ? part.substring(0, eq) : part;
            if ("mime".equals(key)) {
                if (foundMime) {
                    continue;
                }
                foundMime = true;
                String rawVal = eq >= 0 ? decodeQueryValue(part.substring(eq + 1)) : "";
                String normalized = resolveMimeType(rawVal);
                if (out.length() > 0) {
                    out.append('&');
                }
                out.append("mime=").append(encodeQueryValue(normalized));
            } else {
                if (out.length() > 0) {
                    out.append('&');
                }
                out.append(part);
            }
        }
        if (!foundMime) {
            if (out.length() > 0) {
                out.append('&');
            }
            out.append("mime=").append(encodedDefault);
        }
        return out.toString();
    }

    /**
     * Builds the URL-encoded streaming query parameters for an uncached document after normalizing
     * missing/blank MIME types and null file names before URL encoding.
     */
    @NonNull
    public static String buildEncodedStreamQuery(
            int currentAccount,
            @NonNull TLRPC.Document document,
            int fileReferenceId,
            @Nullable String documentFileName
    ) {
        String safeMime = resolveMimeType(document.mime_type);
        String safeName = documentFileName != null ? documentFileName : "";
        byte[] ref = document.file_reference != null ? document.file_reference : new byte[0];
        StringBuilder hexRef = new StringBuilder(ref.length * 2);
        for (byte b : ref) {
            hexRef.append(Character.forDigit((b >>> 4) & 0xF, 16));
            hexRef.append(Character.forDigit(b & 0xF, 16));
        }
        return "account=" + currentAccount
                + "&id=" + document.id
                + "&hash=" + document.access_hash
                + "&dc=" + document.dc_id
                + "&size=" + document.size
                + "&mime=" + encodeQueryValue(safeMime)
                + "&rid=" + fileReferenceId
                + "&name=" + encodeQueryValue(safeName)
                + "&reference=" + hexRef.toString().toUpperCase(java.util.Locale.US);
    }

    @NonNull
    private static String encodeQueryValue(@NonNull String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    @NonNull
    private static String decodeQueryValue(@NonNull String encoded) {
        try {
            return URLDecoder.decode(encoded, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return encoded;
        }
    }

    @NonNull
    private static Uri ensureUriHasNormalizedMime(@NonNull Uri uri, @Nullable String preferredMime) {
        String current = uri.getQueryParameter("mime");
        if (current != null && !current.trim().isEmpty()) {
            return uri;
        }
        String fallback = resolveMimeType(preferredMime);
        String normalizedQuery = normalizeQueryMime(uri.getEncodedQuery());
        if (!DEFAULT_VIDEO_MIME.equals(fallback)) {
            normalizedQuery = normalizedQuery.replace(
                    "mime=" + encodeQueryValue(DEFAULT_VIDEO_MIME),
                    "mime=" + encodeQueryValue(fallback));
        }
        return uri.buildUpon().encodedQuery(normalizedQuery).build();
    }

    @Nullable
    public static String[] resolveStreamTypes(@Nullable String rawMime, @Nullable String mimeTypeFilter) {
        if (mimeTypeFilter != null
                && (mimeTypeFilter.startsWith("*/") || mimeTypeFilter.startsWith("video/"))) {
            return new String[]{resolveMimeType(rawMime)};
        }
        return null;
    }

    @Override
    public boolean onCreate() {
        Context context = getContext();
        if (context == null) {
            return false;
        }
        storageManager = context.getSystemService(StorageManager.class);
        if (storageManager == null) {
            return false;
        }
        callbackThread = new HandlerThread("ChiyoMediaStreamingProvider");
        callbackThread.start();
        callbackHandler = new Handler(callbackThread.getLooper());
        return true;
    }

    @Override
    public void shutdown() {
        HandlerThread thread = callbackThread;
        callbackThread = null;
        callbackHandler = null;
        if (thread != null) {
            thread.quitSafely();
        }
    }

    @Nullable
    @Override
    public Cursor query(
            @NonNull Uri uri,
            @Nullable String[] projection,
            @Nullable String selection,
            @Nullable String[] selectionArgs,
            @Nullable String sortOrder
    ) {
        String[] columns;
        if (projection == null || projection.length == 0) {
            columns = new String[]{
                    OpenableColumns.DISPLAY_NAME,
                    OpenableColumns.SIZE,
            };
        } else {
            columns = projection;
        }

        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            String column = columns[i];
            if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                row[i] = uri.getQueryParameter("name");
            } else if (OpenableColumns.SIZE.equals(column)) {
                row[i] = parseSizeParam(uri.getQueryParameter("size"));
            } else {
                row[i] = null;
            }
        }

        MatrixCursor cursor = new MatrixCursor(columns, 1);
        cursor.addRow(row);
        return cursor;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return resolveMimeType(uri.getQueryParameter("mime"));
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(
            @NonNull Uri uri,
            @Nullable ContentValues values,
            @Nullable String selection,
            @Nullable String[] selectionArgs
    ) {
        return 0;
    }

    @Nullable
    @Override
    public String[] getStreamTypes(@NonNull Uri uri, @NonNull String mimeTypeFilter) {
        return resolveStreamTypes(uri.getQueryParameter("mime"), mimeTypeFilter);
    }

    @Nullable
    @Override
    public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new SecurityException("Can only open files for read");
        }
        StorageManager sm = storageManager;
        Handler handler = callbackHandler;
        if (sm == null || handler == null) {
            throw new FileNotFoundException("Streaming provider is not initialized");
        }
        StreamingProxyFileDescriptorCallback callback = new StreamingProxyFileDescriptorCallback(uri);
        try {
            return sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, handler);
        } catch (IOException e) {
            callback.onRelease();
            throw new FileNotFoundException("Failed to open file");
        }
    }

    @Nullable
    private static Uri getStreamingUri(int currentAccount, @Nullable TLRPC.Document document, @Nullable Object parent) {
        if (document == null) {
            return null;
        }
        String safeMime = resolveMimeType(document.mime_type);
        Uri uri = FileStreamLoadOperation.prepareUri(currentAccount, document, parent);
        if (uri == null || !"tg".equals(uri.getScheme())) {
            return null;
        }

        Uri.Builder builder = ensureUriHasNormalizedMime(uri, safeMime).buildUpon();
        builder.scheme("content");
        builder.authority(ApplicationLoader.getApplicationId() + ".streaming");
        builder.path(FileLoader.getDocumentFileName(document));
        return builder.build();
    }

    public static boolean openForStreaming(
            @Nullable Activity activity,
            int currentAccount,
            @Nullable TLRPC.Document document,
            @Nullable Object parent
    ) {
        if (activity == null || document == null) {
            return false;
        }
        Uri uri = getStreamingUri(currentAccount, document, parent);
        if (uri == null) {
            return false;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, resolveMimeType(document.mime_type));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivityForResult(intent, 500);
            return true;
        } catch (ActivityNotFoundException e) {
            FileLog.e(e);
            return false;
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private static final class Media3StreamSource implements StreamSource {
        private final DataSource dataSource;
        private final Uri tgUri;

        Media3StreamSource(@NonNull Uri contentUri) {
            Uri normalized = ensureUriHasNormalizedMime(contentUri, null);
            this.tgUri = normalized.buildUpon().scheme("tg").build();
            this.dataSource = new FileStreamLoadOperation();
        }

        @Override
        public long open(long offset, long length) throws IOException {
            DataSpec.Builder spec = new DataSpec.Builder().setUri(tgUri).setPosition(offset);
            if (length != C.LENGTH_UNSET) {
                spec.setLength(length);
            }
            return dataSource.open(spec.build());
        }

        @Override
        public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
            return dataSource.read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            dataSource.close();
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private static final class StreamingProxyFileDescriptorCallback extends ProxyFileDescriptorCallback {
        private final StreamingReadSession session;

        StreamingProxyFileDescriptorCallback(@NonNull Uri uri) {
            this.session = new StreamingReadSession(
                    new Media3StreamSource(uri),
                    parseSizeParam(uri.getQueryParameter("size"))
            );
        }

        @Override
        public int onRead(long offset, int size, byte[] data) throws ErrnoException {
            try {
                return session.read(offset, size, data);
            } catch (IllegalArgumentException e) {
                throw new ErrnoException("onRead", OsConstants.EINVAL);
            } catch (IOException e) {
                FileLog.e(e);
                throw new ErrnoException("onRead", OsConstants.EBADF);
            }
        }

        @Override
        public int onWrite(long offset, int size, byte[] data) throws ErrnoException {
            throw new ErrnoException("onWrite", OsConstants.EOPNOTSUPP);
        }

        @Override
        public void onFsync() {
        }

        @Override
        public long onGetSize() {
            return session.getSize();
        }

        @Override
        public void onRelease() {
            session.release();
        }
    }
}
