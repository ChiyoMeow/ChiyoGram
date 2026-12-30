package io.github.chiyomeow.chiyogram.core.database;

/**
 * Thrown when a database operation is attempted while {@link ChiyoDatabaseManager} has no open
 * active database instance.
 */
public class DatabaseUnavailableException extends IllegalStateException {
    public DatabaseUnavailableException(String message) {
        super(message);
    }

    public DatabaseUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
