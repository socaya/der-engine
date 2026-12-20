package ug.ac.mak.der.dhis2emulator;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ug.ac.mak.der.security.EdgeUserRepository;

/** Execute one durable request per tick. Import writes and the report
 * share a transaction; a process crash releases the claim and rolls back
 * both, allowing the next worker to retry the same request. */
@Component
public class TrackerImportWorker {
    private final TrackerJobRepository jobs;
    private final EdgeUserRepository users;
    private final EventsController events;
    private final TransactionTemplate transaction;

    public TrackerImportWorker(final TrackerJobRepository jobs, final EdgeUserRepository users,
            final EventsController events, final PlatformTransactionManager manager) {
        this.jobs = jobs;
        this.users = users;
        this.events = events;
        this.transaction = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelayString = "${der.tracker.import-delay-ms:500}")
    public void processNext() {
        final AtomicReference<UUID> claimed = new AtomicReference<>();
        try {
            transaction.executeWithoutResult(status -> jobs.lockNext().ifPresent(job -> {
                claimed.set(job.jobId());
                if (job.userId() == null || users.findById(job.userId()).filter(u -> !u.disabled()).isEmpty()) {
                    jobs.markFailed(job.jobId(), "Submitting user unavailable");
                    return;
                }
                final EventsController.PendingImport request = jobs.decode(job);
                final var result = events.executeImport(request.events(), job.userId(),
                        request.ip(), request.userAgent(), request.nextHop(), request.shape());
                if (result.getStatusCode().isError()) {
                    jobs.markFailed(job.jobId(), "Invalid Tracker import");
                } else {
                    jobs.markCompleted(job.jobId(), result.getBody());
                }
            }));
        } catch (RuntimeException ex) {
            // The import transaction has rolled back. Do not leak clinical data
            // from exception messages into the report. Lock before marking failed
            // so a concurrent successful retry cannot be overwritten.
            if (claimed.get() != null) {
                jobs.failPending(claimed.get(), "Tracker import failed");
            } else {
                throw ex;
            }
        }
    }
}
