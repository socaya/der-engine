package ug.ac.mak.der.integration.dhis2.emulator;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.integration.dhis2.Dhis2ReferenceClient;

/**
 * Mirrors Central DHIS2's {@code /api/dataStore} namespaces and keys into
 * DER's local {@code der.app_data_store} table so custom DHIS2 apps
 * (e.g. {@code mu-hiv-tracker}, {@code eregisters}, {@code nas-data-entry})
 * operate identically on DER both online and offline.
 *
 * <p>Two complementary mechanisms keep the local mirror fresh without
 * overwhelming either DER or Central DHIS2:
 * <ol>
 *   <li><b>Full sync</b> ({@link #syncAll()}): invoked automatically at the end
 *       of {@code MetadataSyncService.syncAll} (and on demand via admin API).</li>
 *   <li><b>Read-through pull-on-miss</b> ({@link #pullKeyOnMiss} /
 *       {@link #pullNamespaceOnMiss}): when an app requests a key or namespace
 *       not yet in {@code der.app_data_store}, DER fetches it once from Central
 *       DHIS2, persists it durably in PostgreSQL for future offline use, and
 *       serves it immediately. Genuine Central 404s or offline periods are
 *       negative-cached for 60 s so repeated app mounts do not stall.</li>
 * </ol></p>
 */
@Service
public class CentralDataStoreSyncService {

    private static final Logger LOG = LoggerFactory.getLogger(CentralDataStoreSyncService.class);
    private static final long NEGATIVE_CACHE_TTL_MS = 60_000L;
    private static final int MAX_NEGATIVE_ENTRIES = 1000;

    public record SyncSummary(int namespacesScanned, int keysSynced, int failedKeys) { }

    private final AppDataStoreRepository repo;
    private final ObjectProvider<Dhis2ReferenceClient> centralProvider;
    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String, Long> negativeCache = new ConcurrentHashMap<>();
    private boolean syncOnStartup = true;

    @Autowired
    public CentralDataStoreSyncService(
            final AppDataStoreRepository repo,
            final ObjectProvider<Dhis2ReferenceClient> centralProvider,
            final ObjectMapper mapper) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.centralProvider = centralProvider;
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Autowired(required = false)
    public void configureStartupSync(
            @Value("${der.dhis2.datastore.sync-on-startup:true}") final boolean enabled) {
        this.syncOnStartup = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (syncOnStartup && centralClient() != null) {
            syncAllAsync();
        }
    }

    public void clearNegative(final String namespace, final String key) {
        if (namespace != null) {
            negativeCache.remove("N:" + namespace);
            if (key != null) {
                negativeCache.remove("K:" + namespace + "/" + key);
            }
        }
    }

    /** Mirror every Central DHIS2 dataStore namespace and key into {@code der.app_data_store}. */
    public SyncSummary syncAll() {
        final Dhis2ReferenceClient central = centralClient();
        if (central == null) {
            return new SyncSummary(0, 0, 0);
        }
        final JsonNode nsNode;
        try {
            nsNode = central.fetchJson("/api/dataStore");
        } catch (Exception ex) {
            LOG.warn("Central dataStore namespace listing skipped: {}", ex.getMessage());
            return new SyncSummary(0, 0, 0);
        }
        if (nsNode == null || !nsNode.isArray()) {
            return new SyncSummary(0, 0, 0);
        }
        int namespaces = 0;
        int keysSynced = 0;
        int failed = 0;
        for (final JsonNode nsItem : nsNode) {
            if (!nsItem.isTextual()) {
                continue;
            }
            final String ns = nsItem.asText().trim();
            if (ns.isEmpty()) {
                continue;
            }
            namespaces++;
            final List<String> pulled = syncNamespaceInternal(central, ns);
            if (pulled == null) {
                failed++;
            } else {
                keysSynced += pulled.size();
            }
        }
        negativeCache.clear();
        LOG.info("Central dataStore sync complete: namespaces={} keysSynced={} failed={}",
                namespaces, keysSynced, failed);
        return new SyncSummary(namespaces, keysSynced, failed);
    }

    /** Non-blocking background sync trigger (used on startup or admin refresh). */
    @Async
    public void syncAllAsync() {
        try {
            syncAll();
        } catch (RuntimeException ex) {
            LOG.warn("Async Central dataStore sync failed: {}", ex.getMessage());
        }
    }

    /**
     * Read-through pull-on-miss for a single {@code (namespace, key)}.
     * Persists the fetched JSON into {@code der.app_data_store} so all future
     * reads succeed offline.
     */
    public Optional<String> pullKeyOnMiss(final String namespace, final String key) {
        if (namespace == null || namespace.isBlank() || key == null || key.isBlank()) {
            return Optional.empty();
        }
        final String negKey = "K:" + namespace + "/" + key;
        if (isNegativeCached(negKey)) {
            return Optional.empty();
        }
        final Dhis2ReferenceClient central = centralClient();
        if (central == null) {
            return Optional.empty();
        }
        try {
            final String path = "/api/dataStore/" + encodeSegment(namespace) + "/" + encodeSegment(key);
            final JsonNode node = central.fetchJson(path);
            if (node == null) {
                recordNegative(negKey);
                return Optional.empty();
            }
            final String json = mapper.writeValueAsString(node);
            repo.upsert(namespace, key, json, null);
            negativeCache.remove(negKey);
            negativeCache.remove("N:" + namespace);
            LOG.info("Mirrored Central dataStore key {}/{} on demand", namespace, key);
            return Optional.of(json);
        } catch (Exception ex) {
            recordNegative(negKey);
            LOG.debug("Central dataStore miss for {}/{}: {}", namespace, key, ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Read-through pull-on-miss for an entire namespace. Fetches its key list
     * and values from Central DHIS2 and persists them locally.
     */
    public List<String> pullNamespaceOnMiss(final String namespace) {
        if (namespace == null || namespace.isBlank()) {
            return List.of();
        }
        final String negKey = "N:" + namespace;
        if (isNegativeCached(negKey)) {
            return List.of();
        }
        final Dhis2ReferenceClient central = centralClient();
        if (central == null) {
            return List.of();
        }
        final List<String> pulled = syncNamespaceInternal(central, namespace);
        if (pulled == null || pulled.isEmpty()) {
            recordNegative(negKey);
            return List.of();
        }
        negativeCache.remove(negKey);
        return pulled;
    }

    private List<String> syncNamespaceInternal(final Dhis2ReferenceClient central,
                                               final String namespace) {
        final JsonNode keysNode;
        try {
            keysNode = central.fetchJson("/api/dataStore/" + encodeSegment(namespace));
        } catch (Exception ex) {
            LOG.debug("Central dataStore namespace {} unavailable: {}", namespace, ex.getMessage());
            return null;
        }
        if (keysNode == null || !keysNode.isArray()) {
            return List.of();
        }
        final List<String> syncedKeys = new ArrayList<>();
        for (final JsonNode kNode : keysNode) {
            if (!kNode.isTextual()) {
                continue;
            }
            final String key = kNode.asText().trim();
            if (key.isEmpty()) {
                continue;
            }
            try {
                final JsonNode val = central.fetchJson(
                        "/api/dataStore/" + encodeSegment(namespace) + "/" + encodeSegment(key));
                if (val != null) {
                    repo.upsert(namespace, key, mapper.writeValueAsString(val), null);
                    syncedKeys.add(key);
                }
            } catch (Exception ex) {
                LOG.debug("Failed to mirror Central dataStore key {}/{}: {}",
                        namespace, key, ex.getMessage());
            }
        }
        return syncedKeys;
    }

    private Dhis2ReferenceClient centralClient() {
        return centralProvider == null ? null : centralProvider.getIfAvailable();
    }

    private boolean isNegativeCached(final String key) {
        final Long exp = negativeCache.get(key);
        if (exp == null) {
            return false;
        }
        if (System.currentTimeMillis() > exp) {
            negativeCache.remove(key);
            return false;
        }
        return true;
    }

    private void recordNegative(final String key) {
        if (negativeCache.size() >= MAX_NEGATIVE_ENTRIES) {
            negativeCache.clear();
        }
        negativeCache.put(key, System.currentTimeMillis() + NEGATIVE_CACHE_TTL_MS);
    }

    private static String encodeSegment(final String seg) {
        return URLEncoder.encode(seg, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
