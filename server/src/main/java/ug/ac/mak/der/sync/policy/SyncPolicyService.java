package ug.ac.mak.der.sync.policy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Service;

import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;

/**
 * Hot path for sync-policy lookups. Read-through cache with a 30-second
 * TTL so the per-row drain cost is still a HashMap probe even though
 * policy is now DB-backed.
 *
 * <p>Effective mode resolution for any entity type:</p>
 * <ol>
 *   <li>Explicit row for that entity type → use it.</li>
 *   <li>Explicit GLOBAL row → use it.</li>
 *   <li>Neither row (fresh install, before any UI edit) →
 *       {@code SCHEDULED} fallback matching the historical
 *       cron-only behaviour.</li>
 * </ol>
 */
@Service
public class SyncPolicyService {

    public static final String GLOBAL_SCOPE = "GLOBAL";
    /** Controlled Synchronisation default: calm 5-minute batched drain. */
    public static final String FALLBACK_CRON = "0 */5 * * * ?";
    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private final SyncPolicyRepository repo;
    private final Clock clock;
    private final AtomicReference<Snapshot> cache =
            new AtomicReference<>(null);

    public SyncPolicyService(final SyncPolicyRepository repo,
                               final Clock clock) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** All policies keyed by scope. Hits the DB at most once per TTL. */
    public Map<String, SyncPolicy> all() {
        return snapshot().byScope;
    }

    /** Effective (post-inheritance) mode for a given entity type.
     *  Never returns {@code null} — falls back to {@code SCHEDULED}
     *  with the default cron so a fresh install behaves identically
     *  to the pre-SM-2 engine. */
    public ResolvedPolicy effectiveFor(
            final OperationJournalEntry.EntityType type) {
        Objects.requireNonNull(type, "type");
        return effectiveForScope(type.name());
    }

    /** UI-10 — resolve the effective policy for an arbitrary scope
     *  string. Accepts both entity-type scopes (write-side; backed
     *  by OperationJournalEntry.EntityType enum values) and the
     *  scheduled-job scopes added in V109 (metadata sync, data pull,
     *  compat refresh, drift snapshot, referrals, backup drain,
     *  analytics refresh). Falls through to GLOBAL and then to the
     *  SCHEDULED default. */
    public ResolvedPolicy effectiveForScope(final String scope) {
        Objects.requireNonNull(scope, "scope");
        final Map<String, SyncPolicy> byScope = snapshot().byScope;
        final SyncPolicy perScope = byScope.get(scope);
        if (perScope != null) {
            return new ResolvedPolicy(perScope.mode(),
                    perScope.scheduleCron(), perScope.pausedReason(),
                    scope, perScope,
                    perScope.dispatchMode(), perScope.bulkMaxItems(),
                    perScope.bulkAtomicMode());
        }
        final SyncPolicy global = byScope.get(GLOBAL_SCOPE);
        if (global != null) {
            return new ResolvedPolicy(global.mode(), global.scheduleCron(),
                    global.pausedReason(), GLOBAL_SCOPE, global,
                    global.dispatchMode(), global.bulkMaxItems(),
                    global.bulkAtomicMode());
        }
        return new ResolvedPolicy(SyncPolicyMode.SCHEDULED,
                FALLBACK_CRON, null, GLOBAL_SCOPE, null,
                SyncPolicy.DEFAULT_DISPATCH_MODE,
                SyncPolicy.DEFAULT_BULK_MAX_ITEMS,
                SyncPolicy.DEFAULT_BULK_ATOMIC_MODE);
    }

    public Optional<SyncPolicy> get(final String scope) {
        Objects.requireNonNull(scope, "scope");
        return Optional.ofNullable(snapshot().byScope.get(scope));
    }

    public SyncPolicy upsert(final String scope, final SyncPolicyMode mode,
                               final String cron, final String reason,
                               final UUID actor) {
        final SyncPolicy existing = get(scope).orElse(null);
        return upsert(scope, mode, cron, reason, actor,
                existing == null ? SyncPolicy.DEFAULT_DISPATCH_MODE : existing.dispatchMode(),
                existing == null ? SyncPolicy.DEFAULT_BULK_MAX_ITEMS : existing.bulkMaxItems(),
                existing == null ? SyncPolicy.DEFAULT_BULK_ATOMIC_MODE : existing.bulkAtomicMode());
    }

    public SyncPolicy upsert(final String scope, final SyncPolicyMode mode,
                               final String cron, final String reason,
                               final UUID actor,
                               final SyncDispatchMode dispatchMode,
                               final Integer bulkMaxItems,
                               final SyncBulkAtomicMode bulkAtomicMode) {
        final SyncDispatchMode effDispatch = dispatchMode == null
                ? SyncPolicy.DEFAULT_DISPATCH_MODE : dispatchMode;
        final int effMax = bulkMaxItems == null
                ? SyncPolicy.DEFAULT_BULK_MAX_ITEMS : bulkMaxItems;
        final SyncBulkAtomicMode effAtomic = bulkAtomicMode == null
                ? SyncPolicy.DEFAULT_BULK_ATOMIC_MODE : bulkAtomicMode;
        final SyncPolicy row = new SyncPolicy(scope, mode,
                normalise(cron), normalise(reason), actor,
                Instant.now(clock), effDispatch, effMax, effAtomic);
        final SyncPolicy stored = repo.upsert(row);
        invalidate();
        return stored;
    }

    public int reset(final String scope) {
        if (GLOBAL_SCOPE.equals(scope)) {
            throw new IllegalArgumentException(
                    "GLOBAL policy cannot be deleted");
        }
        final int n = repo.deleteByScope(scope);
        if (n > 0) {
            invalidate();
        }
        return n;
    }

    public void invalidate() {
        cache.set(null);
    }

    /** Immutable resolution result — includes which scope decided
     *  and the backing row (nullable only for the ultimate fallback
     *  where no rows exist at all). */
    public record ResolvedPolicy(
            SyncPolicyMode mode,
            String scheduleCron,
            String pausedReason,
            String decidedBy,
            SyncPolicy backing,
            SyncDispatchMode dispatchMode,
            int bulkMaxItems,
            SyncBulkAtomicMode bulkAtomicMode) {

        /** Backward-compatible 5-arg constructor defaulting to BULK. */
        public ResolvedPolicy(
                final SyncPolicyMode mode,
                final String scheduleCron,
                final String pausedReason,
                final String decidedBy,
                final SyncPolicy backing) {
            this(mode, scheduleCron, pausedReason, decidedBy, backing,
                    SyncPolicy.DEFAULT_DISPATCH_MODE,
                    SyncPolicy.DEFAULT_BULK_MAX_ITEMS,
                    SyncPolicy.DEFAULT_BULK_ATOMIC_MODE);
        }

        public boolean isPaused() {
            return mode == SyncPolicyMode.PAUSED;
        }

        public boolean isManual() {
            return mode == SyncPolicyMode.MANUAL;
        }

        public boolean isInstant() {
            return mode == SyncPolicyMode.INSTANT;
        }

        public boolean isBulk() {
            return dispatchMode == SyncDispatchMode.BULK;
        }
    }

    private Snapshot snapshot() {
        final Snapshot cur = cache.get();
        final Instant now = Instant.now(clock);
        if (cur != null && !cur.expiresAt.isBefore(now)) {
            return cur;
        }
        final List<SyncPolicy> rows = repo.findAll();
        final Map<String, SyncPolicy> byScope = new HashMap<>();
        for (SyncPolicy p : rows) {
            byScope.put(p.scope(), p);
        }
        final Snapshot fresh = new Snapshot(
                Collections.unmodifiableMap(byScope),
                now.plus(CACHE_TTL));
        cache.set(fresh);
        return fresh;
    }

    private static String normalise(final String s) {
        if (s == null) {
            return null;
        }
        final String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private record Snapshot(Map<String, SyncPolicy> byScope,
                              Instant expiresAt) { }
}
