package io.github.chiyomeow.chiyogram.features.history;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseConstants;

/**
 * Constants for message history document types, menu action IDs, NotificationCenter IDs, and
 * physical database/export filenames.
 */
public final class HistoryConstants {

    public static final int DOCUMENT_TYPE_NONE = 0;
    public static final int DOCUMENT_TYPE_PHOTO = 1;
    public static final int DOCUMENT_TYPE_STICKER = 2;
    public static final int DOCUMENT_TYPE_FILE = 3;
    public static final int DOCUMENT_TYPE_WEBPAGE = 4;
    public static final int DOCUMENT_TYPE_STORY = 5;

    public static final int OPTION_HISTORY = 1338_01;
    public static final int OPTION_TTL = 1338_02;
    public static final int OPTION_READ_MESSAGE = 1338_03;
    public static final int OPTION_TTL_SAVE = 1338_04;

    public static final int MESSAGE_EDITED_NOTIFICATION = 6968;
    public static final int MESSAGES_DELETED_NOTIFICATION = 6969;
    public static final int DELETED_MEDIA_LOADED_NOTIFICATION = 6970;

    public static final String DATABASE_NAME = ChiyoDatabaseConstants.DATABASE_NAME;
    public static final String DATABASE_EXPORT_FILE_NAME = ChiyoDatabaseConstants.EXPORT_FILE_NAME;

    private static final String KEY_CUSTOM_SAVE_PATH = "customSavePath";
    private static final String DEFAULT_APP_FOLDER = "ChiyoGram";

    private HistoryConstants() {
    }

    public static String getAppSaveFolderName() {
        String custom = ConfigStores.get(ConfigStores.STORE_MAIN).getString(KEY_CUSTOM_SAVE_PATH, DEFAULT_APP_FOLDER);
        if (custom == null || custom.trim().isEmpty()) {
            return DEFAULT_APP_FOLDER;
        }
        return custom.trim();
    }
}
