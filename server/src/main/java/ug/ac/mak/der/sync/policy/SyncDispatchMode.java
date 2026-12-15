package ug.ac.mak.der.sync.policy;

/**
 * Outbound journal dispatch mode to Central DHIS2.
 *
 * <ul>
 *   <li>{@link #BULK} — coalesce pending operations into batched DHIS2
 *       endpoints ({@code /api/dataValueSets},
 *       {@code /api/completeDataSetRegistrations}, {@code /api/tracker}).</li>
 *   <li>{@link #SINGLE} — legacy one-HTTP-POST-per-journal-row dispatch.</li>
 * </ul>
 */
public enum SyncDispatchMode {
    BULK,
    SINGLE
}
