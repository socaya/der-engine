package ug.ac.mak.der.workflows.journal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import ug.ac.mak.der.integration.dhis2.Dhis2Properties;
import ug.ac.mak.der.integration.dhis2.compatibility.CapabilityFlags;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.integration.dhis2.compatibility.EndpointId;
import ug.ac.mak.der.integration.dhis2.compatibility.EndpointPolicy;
import ug.ac.mak.der.sync.policy.SyncBulkAtomicMode;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry.EntityType;
import ug.ac.mak.der.workflows.journal.JournalPublisher.PublishResult;
import ug.ac.mak.der.workflows.journal.JournalPublisher.TerminalState;

class BulkTrackerPublisherTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private HttpClient http;
    private BulkTrackerPublisher publisher;

    @BeforeEach
    void setUp() {
        http = mock(HttpClient.class);
        final Dhis2Properties props = mock(Dhis2Properties.class);
        final Dhis2Properties.Central central = mock(Dhis2Properties.Central.class);
        when(props.central()).thenReturn(central);
        when(central.baseUrl()).thenReturn("http://central.test");
        when(central.connectTimeoutMillis()).thenReturn(5000);
        when(central.username()).thenReturn("admin");
        when(central.password()).thenReturn("district");

        final Dhis2CompatibilityEngine engine = mock(Dhis2CompatibilityEngine.class);
        final CapabilityFlags caps = mock(CapabilityFlags.class);
        final EndpointPolicy ep = mock(EndpointPolicy.class);
        when(ep.path()).thenReturn("/api/tracker");
        when(engine.capabilities()).thenReturn(caps);
        when(caps.trackerApi()).thenReturn(null);
        when(caps.endpointPolicy(EndpointId.TRACKER_IMPORT)).thenReturn(ep);

        publisher = new BulkTrackerPublisher(
                http, props, engine, new ReferralPayloadEncoder(MAPPER), MAPPER, null, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchesSingleEventsIntoOneTrackerPost() throws Exception {
        final HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("{\"status\":\"OK\"}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        final OperationJournalEntry e1 = entry(EntityType.EVENT, "evt1",
                "{\"events\":[{\"event\":\"evt1\",\"program\":\"p1\",\"orgUnit\":\"ou1\"}]}");
        final OperationJournalEntry e2 = entry(EntityType.EVENT, "evt2",
                "{\"events\":[{\"event\":\"evt2\",\"program\":\"p1\",\"orgUnit\":\"ou1\"}]}");

        final Map<UUID, PublishResult> out = publisher.publishBulk(
                List.of(e1, e2), 100, SyncBulkAtomicMode.PARTIAL,
                e -> new PublishResult(500, "unexpected", TerminalState.REJECTED));

        final ArgumentCaptor<HttpRequest> cap = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(1)).send(cap.capture(), any(HttpResponse.BodyHandler.class));
        assertTrue(cap.getValue().uri().toString().contains("async=false&importStrategy=CREATE_AND_UPDATE&atomicMode=OBJECT"));
        assertEquals(TerminalState.ACCEPTED, out.get(e1.operationId()).terminal());
        assertEquals(TerminalState.ACCEPTED, out.get(e2.operationId()).terminal());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsUnifiedTrackerGraphAndIsolatesPerUidConflict() throws Exception {
        final HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn(
                "{\"status\":\"WARNING\",\"validationReport\":{\"errorReports\":["
                + "{\"uid\":\"evtBad\",\"trackerType\":\"EVENT\",\"message\":\"Missing compulsory DE\"}"
                + "]}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        final OperationJournalEntry tei = entry(EntityType.TRACKED_ENTITY, "tei1",
                "{\"trackedEntities\":[{\"trackedEntity\":\"tei1\",\"trackedEntityType\":\"t1\",\"orgUnit\":\"ou1\"}]}");
        final OperationJournalEntry enr = entry(EntityType.ENROLLMENT, "enr1",
                "{\"enrollments\":[{\"enrollment\":\"enr1\",\"trackedEntity\":\"tei1\",\"program\":\"p1\",\"orgUnit\":\"ou1\"}]}");
        final OperationJournalEntry badEvt = entry(EntityType.PROGRAM_STAGE_EVENT, "evtBad",
                "{\"events\":[{\"event\":\"evtBad\",\"enrollment\":\"enr1\",\"program\":\"p1\",\"orgUnit\":\"ou1\"}]}");

        final Map<UUID, PublishResult> out = publisher.publishBulk(
                List.of(tei, enr, badEvt), 100, SyncBulkAtomicMode.PARTIAL,
                e -> new PublishResult(500, "unexpected", TerminalState.REJECTED));

        verify(http, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertEquals(TerminalState.ACCEPTED, out.get(tei.operationId()).terminal());
        assertEquals(TerminalState.ACCEPTED, out.get(enr.operationId()).terminal());
        assertEquals(TerminalState.CONFLICT, out.get(badEvt.operationId()).terminal());
        assertTrue(out.get(badEvt.operationId()).body().contains("evtBad"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void routesDeletesIntoSeparateDeleteStrategyBatch() throws Exception {
        final HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("{\"status\":\"OK\"}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        final OperationJournalEntry delEvt = entry(EntityType.PROGRAM_STAGE_EVENT, "evtDel",
                "{\"operation\":\"DELETE\",\"events\":[{\"event\":\"evtDel\"}]}");
        final OperationJournalEntry delEnr = entry(EntityType.ENROLLMENT, "enrDel",
                "{\"operation\":\"DELETE\",\"enrollments\":[{\"enrollment\":\"enrDel\"}]}");

        final Map<UUID, PublishResult> out = publisher.publishBulk(
                List.of(delEnr, delEvt), 100, SyncBulkAtomicMode.PARTIAL,
                e -> new PublishResult(500, "unexpected", TerminalState.REJECTED));

        final ArgumentCaptor<HttpRequest> cap = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(1)).send(cap.capture(), any(HttpResponse.BodyHandler.class));
        assertTrue(cap.getValue().uri().toString().contains("importStrategy=DELETE"));
        assertEquals(TerminalState.ACCEPTED, out.get(delEvt.operationId()).terminal());
        assertEquals(TerminalState.ACCEPTED, out.get(delEnr.operationId()).terminal());
    }

    private static OperationJournalEntry entry(
            final EntityType type, final String ref, final String json) throws Exception {
        final JsonNode payload = MAPPER.readTree(json);
        final Instant now = Instant.now();
        return new OperationJournalEntry(
                UUID.randomUUID(), type, ref, payload, OperationJournalEntry.State.PENDING,
                0, null, null, now, now);
    }
}
