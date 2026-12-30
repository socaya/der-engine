package ug.ac.mak.der.analytics.engine;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

/**
 * Lightweight, lock-free monotonic write-epoch tracker shared between DER's
 * capture repositories and the DHIS2 analytics query controllers.
 *
 * <p>Every committed write (aggregate value, single event, tracker event,
 * enrollment, TEI attribute, or metadata sync) increments {@link #current()}.
 * Analytics query caches include this epoch in their cache key so repeated
 * dashboard renders are served in &lt;2 ms without hitting PostgreSQL while any
 * newly captured record is reflected immediately on the very next request.</p>
 */
@Component
public class AnalyticsWriteEpoch {

    private final AtomicLong globalEpoch = new AtomicLong(1L);
    private final AtomicLong aggregateEpoch = new AtomicLong(1L);
    private final AtomicLong eventEpoch = new AtomicLong(1L);
    private final AtomicLong metadataEpoch = new AtomicLong(1L);

    public long bumpAggregate() {
        aggregateEpoch.incrementAndGet();
        return globalEpoch.incrementAndGet();
    }

    public long bumpEvent() {
        eventEpoch.incrementAndGet();
        return globalEpoch.incrementAndGet();
    }

    public long bumpMetadata() {
        metadataEpoch.incrementAndGet();
        return globalEpoch.incrementAndGet();
    }

    public long current() {
        return globalEpoch.get();
    }

    public long aggregate() {
        return aggregateEpoch.get();
    }

    public long event() {
        return eventEpoch.get();
    }

    public long metadata() {
        return metadataEpoch.get();
    }
}
