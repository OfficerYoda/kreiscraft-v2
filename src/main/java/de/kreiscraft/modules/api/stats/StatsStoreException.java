package de.kreiscraft.modules.api.stats;

/** The stats database cannot be opened, migrated or used; the stats feature goes unavailable. */
public final class StatsStoreException extends Exception {

    private static final long serialVersionUID = 1L;

    public StatsStoreException(String message) {
        super(message);
    }

    public StatsStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}
