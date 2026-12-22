package ug.ac.mak.der.sync;

import java.util.List;
import java.util.Objects;

import org.quartz.JobDataMap;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.management.scheduler.ScheduledJobRepository;
import ug.ac.mak.der.management.scheduler.ScheduledJobRun;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/** ADR-0008 admin surface for the scheduler. */
@RestController
@RequestMapping(path = "/edge-api/v1/sync/jobs", produces = MediaType.APPLICATION_JSON_VALUE)
public class SyncJobsController {

    private final ScheduledJobRepository runs;
    private final Scheduler scheduler;

    public SyncJobsController(final ScheduledJobRepository runs, final Scheduler scheduler) {
        this.runs = Objects.requireNonNull(runs, "runs");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @GetMapping
    public ResponseEntity<List<ScheduledJobRun>> list(final Authentication authentication,
                                                       @RequestParam(name = "limit", defaultValue = "50")
                                                       final int limit,
                                                       @RequestParam(name = "jobName", required = false)
                                                       final String jobName) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (jobName != null && !jobName.isBlank()) {
            return ResponseEntity.ok(runs.findRecentForJob(jobName, limit));
        }
        return ResponseEntity.ok(runs.findRecent(limit));
    }

    @GetMapping("/{runId:\\d+}")
    public ResponseEntity<ScheduledJobRun> get(final Authentication authentication,
                                                @PathVariable("runId") final long runId) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final ScheduledJobRun row = runs.findById(runId);
        if (row == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(row);
    }

    @PostMapping("/{name}/trigger")
    public ResponseEntity<Object> trigger(final Authentication authentication,
                                           @PathVariable("name") final String name)
            throws SchedulerException {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)) {
            return ResponseEntity.status(403).build();
        }
        final JobKey key = JobKey.jobKey(name);
        if (!scheduler.checkExists(key)) {
            return ResponseEntity.status(404).body(java.util.Map.of("error", "unknown job: " + name));
        }
        // Carry the acting operator's username so the job can record it on
        // scheduled_job_run.triggered_by. Without this the row would land
        // as "SCHEDULED" even though a human kicked it off.
        final JobDataMap data = new JobDataMap();
        data.put("triggeredBy", principal.user().username());
        scheduler.triggerJob(key, data);
        return ResponseEntity.accepted().body(java.util.Map.of("triggered", name));
    }
}
