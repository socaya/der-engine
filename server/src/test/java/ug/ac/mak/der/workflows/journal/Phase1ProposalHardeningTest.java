package ug.ac.mak.der.workflows.journal;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import ug.ac.mak.der.integration.dhis2.Dhis2Properties;
import ug.ac.mak.der.integration.dhis2.Dhis2ReferenceClient;
import ug.ac.mak.der.integration.dhis2.compatibility.CapabilityFlags;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.integration.dhis2.compatibility.EndpointId;
import ug.ac.mak.der.integration.dhis2.compatibility.EndpointPolicy;
import ug.ac.mak.der.metadata.MetadataDriftDetector;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.security.SecurityAuditRepository;
import ug.ac.mak.der.sync.policy.SyncBulkAtomicMode;
import ug.ac.mak.der.workflows.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;
import ug.ac.mak.der.workflows.events.Event;
import ug.ac.mak.der.workflows.events.EventRepository;
import ug.ac.mak.der.workflows.pull.AggregatePuller;
import ug.ac.mak.der.workflows.pull.EventPuller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 1 proposal-hardening verification:
 * - No silent cross-contributor LWW in BulkAggregatePublisher
 * - Uncertain network timeouts -> UNKNOWN_OUTCOME + identity-aware resolver
 * - AggregatePuller form-level cell lookup -> CONFLICT_REVIEW on central drift
 * - EventPuller accepts 11-char DHIS2 UIDs
 * - MetadataDriftDetector verifies PROGRAM_STAGE and CATEGORY_OPTION_COMBO
 */
class Phase1ProposalHardeningTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void bulkAggregateRoutesCompetingContributorsToConflictInsteadOfLww() throws Exception {
        final HttpClient http = mock(HttpClient.class);
        final Dhis2Properties props = mock(Dhis2Properties.class);
        final Dhis2Properties.Central central = mock(Dhis2Properties.Central.class);
        when(props.central()).thenReturn(central);
        when(central.baseUrl()).thenReturn("http://central.test");
        when(central.connectTimeoutMillis()).thenReturn(5000);

        final Dhis2CompatibilityEngine engine = mock(Dhis2CompatibilityEngine.class);
        final CapabilityFlags caps = mock(CapabilityFlags.class);
        when(engine.capabilities()).thenReturn(caps);
        final EndpointPolicy ep = mock(EndpointPolicy.class);
        when(ep.path()).thenReturn("/api/dataValueSets");
        when(caps.endpointPolicy(EndpointId.DATA_VALUE_SETS)).thenReturn(ep);

        final BulkAggregatePublisher pub = new BulkAggregatePublisher(
                http, props, engine, new ReferralPayloadEncoder(mapper), mapper);

        final UUID userA = UUID.randomUUID();
        final UUID userB = UUID.randomUUID();
        final OperationJournalEntry e1 = makeAggEntry(userA, "42");
        final OperationJournalEntry e2 = makeAggEntry(userB, "99");

        final Map<UUID, JournalPublisher.PublishResult> out = pub.publishAggregateValues(
                List.of(e1, e2), 50, SyncBulkAtomicMode.PARTIAL,
                e -> new JournalPublisher.PublishResult(200, "{}", JournalPublisher.TerminalState.ACCEPTED));

        assertEquals(JournalPublisher.TerminalState.CONFLICT, out.get(e1.operationId()).terminal());
        assertEquals(JournalPublisher.TerminalState.CONFLICT, out.get(e2.operationId()).terminal());
        verify(http, never()).send(any(), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void uncertainNetworkFailureClassifiesTimeoutAsUnknownOutcome() {
        assertTrue(JournalPublisher.isUncertainNetworkFailure(new SocketTimeoutException("Read timed out")));
        assertFalse(JournalPublisher.isUncertainNetworkFailure(new java.net.ConnectException("Connection refused")));
    }

    @Test
    void uncertainOutcomeResolverHandlesMatchedDivergedAndAbsent() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);

        final OperationJournalEntry eMatched = makeAggEntry(UUID.randomUUID(), "10");
        final OperationJournalEntry eDiverged = makeAggEntry(UUID.randomUUID(), "20");
        final OperationJournalEntry eAbsent = makeAggEntry(UUID.randomUUID(), "30");

        when(journal.findByState(eq(OperationJournalEntry.State.UNKNOWN_OUTCOME), anyInt()))
                .thenReturn(List.of(eMatched, eDiverged, eAbsent));

        final UncertainOutcomeResolver resolver = new UncertainOutcomeResolver(
                journal, jdbc, mock(Dhis2ReferenceClient.class), audit);
        resolver.setProbe(entry -> {
            if (entry.operationId().equals(eMatched.operationId())) {
                return new UncertainOutcomeResolver.ProbeResult(
                        UncertainOutcomeResolver.ProbeStatus.MATCHED, "verified");
            }
            if (entry.operationId().equals(eDiverged.operationId())) {
                return new UncertainOutcomeResolver.ProbeResult(
                        UncertainOutcomeResolver.ProbeStatus.DIVERGED, "central=99");
            }
            return new UncertainOutcomeResolver.ProbeResult(
                    UncertainOutcomeResolver.ProbeStatus.ABSENT, "404");
        });

        final UncertainOutcomeResolver.ResolutionSummary sum = resolver.resolveAll(10);
        assertEquals(1, sum.accepted());
        assertEquals(1, sum.conflicted());
        assertEquals(1, sum.requeued());
        verify(journal).requeuePending(eAbsent.operationId());
    }

    @Test
    void aggregatePullerDetectsPendingFormLevelJournalEntryAndRaisesConflict() throws Exception {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final Clock clock = Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC);

        final OperationJournalEntry pending = makeAggEntry(UUID.randomUUID(), "55");
        when(journal.findLatestByEntityRef(any(), anyString())).thenReturn(Optional.empty());
        when(journal.findLatestAggregateJournalForCell("de1", "ou1", "202611", "coc1", "aoc1"))
                .thenReturn(Optional.of(pending));

        final AggregatePuller puller = new AggregatePuller(
                values, journal, audit, mock(Dhis2ReferenceClient.class), mapper, clock);
        final JsonNode central = mapper.readTree(
                "{\"dataValues\":[{\"dataElement\":\"de1\",\"orgUnit\":\"ou1\",\"period\":\"202611\","
              + "\"categoryOptionCombo\":\"coc1\",\"attributeOptionCombo\":\"aoc1\",\"value\":\"77\"}]}");
        puller.setFetcher((ou, since) -> central);

        puller.pull("ou1", null);
        verify(journal).insert(any(OperationJournalEntry.class));
        verify(values, never()).upsert(any());
    }

    @Test
    void eventPullerAcceptsElevenCharDhis2EventUids() throws Exception {
        final EventRepository events = mock(EventRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final Clock clock = Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC);

        when(journal.findLatestByEntityRef(any(), anyString())).thenReturn(Optional.empty());
        when(events.findById(any())).thenReturn(Optional.empty());

        final EventPuller puller = new EventPuller(
                events, journal, audit, mock(Dhis2ReferenceClient.class), mapper, clock);
        final JsonNode central = mapper.readTree(
                "{\"events\":[{\"event\":\"aB3cD4eF5gH\",\"program\":\"prog1\","
              + "\"programStage\":\"stg1\",\"orgUnit\":\"ou1\",\"status\":\"ACTIVE\","
              + "\"occurredAt\":\"2026-11-25T09:00:00Z\"}]}");
        puller.setFetcher((ou, since) -> central);

        puller.pull("ou1", null);
        verify(events).upsert(any(Event.class));
    }

    @Test
    void metadataDriftDetectorChecksProgramStageAndCategoryOptionCombo() throws Exception {
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        when(mirror.findProgram("prog1")).thenReturn(Optional.of(mock()));
        when(mirror.findOrganisationUnit("ou1")).thenReturn(Optional.of(mock()));
        when(mirror.existsProgramStage("deletedStage")).thenReturn(false);

        final MetadataDriftDetector detector = new MetadataDriftDetector(mirror);
        final ObjectNode payload = mapper.createObjectNode();
        payload.put("program", "prog1");
        payload.put("programStage", "deletedStage");
        payload.put("orgUnit", "ou1");

        final OperationJournalEntry entry = new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.EVENT,
                "evt1",
                payload,
                OperationJournalEntry.State.PENDING,
                0, null, UUID.randomUUID(), Instant.now(), Instant.now());

        final MetadataDriftDetector.DriftReport report = detector.evaluate(entry);
        assertTrue(report.hasDrift());
        assertEquals("PROGRAM_STAGE", report.missing().get(0).kind());
    }

    private OperationJournalEntry makeAggEntry(final UUID userId, final String val) {
        final ObjectNode env = mapper.createObjectNode();
        env.put("dataSet", "ds1");
        env.put("orgUnit", "ou1");
        env.put("period", "202611");
        env.put("attributeOptionCombo", "aoc1");
        final ArrayNode dvs = env.putArray("dataValues");
        final ObjectNode dv = dvs.addObject();
        dv.put("dataElement", "de1");
        dv.put("categoryOptionCombo", "coc1");
        dv.put("value", val);
        return new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE,
                "ds1:ou1:202611:aoc1",
                env,
                OperationJournalEntry.State.PENDING,
                0, null, userId, Instant.now(), Instant.now());
    }
}
