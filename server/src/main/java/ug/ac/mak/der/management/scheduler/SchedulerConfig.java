package ug.ac.mak.der.management.scheduler;

import org.quartz.CronScheduleBuilder;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring config that wires three durable Quartz jobs. Quartz's Postgres JobStore
 * stores them persistently so the schedule survives restarts. ADR-0008.
 *
 * <p>Disabled when {@code der.sync.enabled=false} (useful for @WebMvcTest).</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "der.sync", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulerConfig {

    @Bean
    public JobDetail metadataSyncJobDetail() {
        return JobBuilder.newJob(MetadataSyncJob.class)
                .withIdentity(MetadataSyncJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger metadataSyncTrigger(final JobDetail metadataSyncJobDetail,
                                        @Value("${der.sync.metadata.cron:0 0 2 * * ?}")
                                        final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(metadataSyncJobDetail)
                .withIdentity(MetadataSyncJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail compatRefreshJobDetail() {
        return JobBuilder.newJob(CompatRefreshJob.class)
                .withIdentity(CompatRefreshJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger compatRefreshTrigger(final JobDetail compatRefreshJobDetail,
                                         @Value("${der.sync.compat.cron:0 0 3 * * ?}")
                                         final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(compatRefreshJobDetail)
                .withIdentity(CompatRefreshJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    /* Gap-#4 — background worker that drains the QUEUED tracker-
     * import jobs. Short cron (default every 5s) because the typical
     * site queues at most a handful of imports per minute; bursts
     * drain at roughly queueSize × cadence. */
    @Bean
    public JobDetail trackerImportWorkerJobDetail() {
        return JobBuilder.newJob(TrackerImportWorker.class)
                .withIdentity(TrackerImportWorker.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger trackerImportWorkerTrigger(
            final JobDetail trackerImportWorkerJobDetail,
            @Value("${der.sync.tracker-import.cron:0/5 * * * * ?}")
            final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(trackerImportWorkerJobDetail)
                .withIdentity(TrackerImportWorker.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    /* Post-Phase-6 P2P hardening -- stale-drain for the workflow-import
     * inbox. Low cadence (hourly by default) because entries only age
     * out if an originator device never comes back; checking more
     * often wouldn't catch anything new. */
    @Bean
    public JobDetail workflowImportInboxReaperJobDetail() {
        return JobBuilder.newJob(WorkflowImportInboxReaperJob.class)
                .withIdentity(WorkflowImportInboxReaperJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger workflowImportInboxReaperTrigger(
            final JobDetail workflowImportInboxReaperJobDetail,
            @Value("${der.sync.inbox-reaper.cron:0 15 * * * ?}")
            final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(workflowImportInboxReaperJobDetail)
                .withIdentity(WorkflowImportInboxReaperJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail driftSnapshotJobDetail() {
        return JobBuilder.newJob(DriftSnapshotJob.class)
                .withIdentity(DriftSnapshotJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger driftSnapshotTrigger(final JobDetail driftSnapshotJobDetail,
                                         @Value("${der.sync.drift.cron:0 15 2 * * ?}")
                                         final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(driftSnapshotJobDetail)
                .withIdentity(DriftSnapshotJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail stuckInFlightReaperJobDetail() {
        return JobBuilder.newJob(StuckInFlightReaperJob.class)
                .withIdentity(StuckInFlightReaperJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    // SM-4d — auto-retry for CENTRAL_REJECTED after cool-down.
    @Bean
    public JobDetail centralRejectedReaperJobDetail() {
        return JobBuilder.newJob(CentralRejectedReaperJob.class)
                .withIdentity(CentralRejectedReaperJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger centralRejectedReaperTrigger(
            final JobDetail centralRejectedReaperJobDetail,
            @Value("${der.journal.auto-retry-rejected.cron:0 */30 * * * ?}")
            final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(centralRejectedReaperJobDetail)
                .withIdentity(CentralRejectedReaperJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public Trigger stuckInFlightReaperTrigger(final JobDetail stuckInFlightReaperJobDetail,
                                                 @Value("${der.journal.inflight-reaper.cron:0 */15 * * * ?}")
                                                 final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(stuckInFlightReaperJobDetail)
                .withIdentity(StuckInFlightReaperJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail referralEscalationJobDetail() {
        return JobBuilder.newJob(ReferralEscalationJob.class)
                .withIdentity(ReferralEscalationJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger referralEscalationTrigger(final JobDetail referralEscalationJobDetail,
                                                @Value("${der.referral.escalation.cron:0 */15 * * * ?}")
                                                final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(referralEscalationJobDetail)
                .withIdentity(ReferralEscalationJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail dataPullJobDetail() {
        return JobBuilder.newJob(DataPullJob.class)
                .withIdentity(DataPullJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger dataPullTrigger(final JobDetail dataPullJobDetail,
                                      @Value("${der.data.pull.cron:0 */30 * * * ?}")
                                      final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(dataPullJobDetail)
                .withIdentity(DataPullJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail journalDrainJobDetail() {
        return JobBuilder.newJob(JournalDrainJob.class)
                .withIdentity(JournalDrainJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger journalDrainTrigger(final JobDetail journalDrainJobDetail,
                                         @Value("${der.journal.drain.cron:0 */5 * * * ?}")
                                         final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(journalDrainJobDetail)
                .withIdentity(JournalDrainJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail backupDrainJobDetail() {
        return JobBuilder.newJob(BackupDrainJob.class)
                .withIdentity(BackupDrainJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger backupDrainTrigger(final JobDetail backupDrainJobDetail,
                                       @Value("${der.backup.drain.cron:0 0 * * * ?}")
                                       final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(backupDrainJobDetail)
                .withIdentity(BackupDrainJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail analyticsRefreshJobDetail() {
        return JobBuilder.newJob(AnalyticsRefreshJob.class)
                .withIdentity(AnalyticsRefreshJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger analyticsRefreshTrigger(final JobDetail analyticsRefreshJobDetail,
                                            @Value("${der.analytics.refresh.cron:0 0 * * * ?}")
                                            final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(analyticsRefreshJobDetail)
                .withIdentity(AnalyticsRefreshJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    @Bean
    public JobDetail referralInboxPollJobDetail() {
        return JobBuilder.newJob(ReferralInboxPollJob.class)
                .withIdentity(ReferralInboxPollJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger referralInboxPollTrigger(final JobDetail referralInboxPollJobDetail,
                                              @Value("${der.referral.inbox.cron:0 */30 * * * ?}")
                                              final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(referralInboxPollJobDetail)
                .withIdentity(ReferralInboxPollJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    /** §2.3.116 R-AM — scope-drift audit. Default every 15 minutes;
     *  override via {@code der.scope.drift.cron}. */
    @Bean
    public JobDetail scopeDriftJobDetail() {
        return JobBuilder.newJob(ScopeDriftJob.class)
                .withIdentity(ScopeDriftJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger scopeDriftTrigger(final JobDetail scopeDriftJobDetail,
                                      @Value("${der.scope.drift.cron:0 0 */6 * * ?}")
                                      final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(scopeDriftJobDetail)
                .withIdentity(ScopeDriftJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }

    /** E6 — matured scheduled-draft tick. Every minute by default;
     *  override via {@code der.drafts.scheduled.cron}. */
    @Bean
    public JobDetail scheduledDraftPublishJobDetail() {
        return JobBuilder.newJob(ScheduledDraftPublishJob.class)
                .withIdentity(ScheduledDraftPublishJob.JOB_NAME)
                .storeDurably()
                .requestRecovery()
                .build();
    }

    @Bean
    public Trigger scheduledDraftPublishTrigger(final JobDetail scheduledDraftPublishJobDetail,
                                                   @Value("${der.drafts.scheduled.cron:0 */5 * * * ?}")
                                                   final String cron) {
        return TriggerBuilder.newTrigger()
                .forJob(scheduledDraftPublishJobDetail)
                .withIdentity(ScheduledDraftPublishJob.JOB_NAME + "_TRIGGER")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
    }
}
