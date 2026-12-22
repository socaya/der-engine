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
import ug.ac.mak.der.workflows.journal.JournalPublisher.PublishResult;
import ug.ac.mak.der.workflows.journal.JournalPublisher.TerminalState;

class BulkAggregatePublisherTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private HttpClient http;
    private BulkAggregatePublisher publisher;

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
        when(ep.path()).thenReturn("/api/dataValueSets");
        when(engine.capabilities()).thenReturn(caps);
        when(caps.endpointPolicy(EndpointId.DATA_VALUE_SETS)).thenReturn(ep);

        publisher = new BulkAggregatePublisher(
                http, props, engine, new ReferralPayloadEncoder(MAPPER), MAPPER);
    }

    @Test
    @SuppressWarnings("unchecked")
    void coalescesMultipleAggregateValuesAndDeduplicatesSameCellIntoSinglePost() throws Exception {
        final HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn(
                "{\"response\":{\"status\":\"SUCCESS\",\"importCount\":{\"imported\":2,\"updated\":0,\"ignored\":0}}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        final OperationJournalEntry e1 = aggEntry("de1", "202611", "ou1", "coc1", "10");
        final OperationJournalEntry e2 = aggEntry("de1", "202611", "ou1", "coc1", "15"); // LWW supersedes e1
        final OperationJournalEntry e3 = aggEntry("de2", "202611", "ou1", "coc1", "20");

        final Map<UUID, PublishResult> out = publisher.publishAggregateValues(
                List.of(e1, e2, e3), 200, SyncBulkAtomicMode.PARTIAL,
                e -> new PublishResult(500, "unexpected fallback", TerminalState.REJECTED));

        verify(http, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertEquals(TerminalState.ACCEPTED, out.get(e1.operationId()).terminal());
        assertEquals(TerminalState.ACCEPTED, out.get(e2.operationId()).terminal());
        assertEquals(TerminalState.ACCEPTED, out.get(e3.operationId()).terminal());
    }

    @Test
    @SuppressWarnings("unchecked")
    void isolatesSingleConflictingValueWhileAcceptingValidValuesInSameBatch() throws Exception {
        final HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn(
                "{\"response\":{\"status\":\"WARNING\","
                + "\"importCount\":{\"imported\":1,\"updated\":0,\"ignored\":1},"
                + "\"conflicts\":[{\"object\":\"deBad\",\"value\":\"Not accessible\",\"indexes\":[1]}]}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        final OperationJournalEntry good = aggEntry("deGood", "202611", "ou1", "coc1", "42");
        final OperationJournalEntry bad = aggEntry("deBad", "202611", "ou1", "coc1", "99");

        final Map<UUID, PublishResult> out = publisher.publishAggregateValues(
                List.of(good, bad), 200, SyncBulkAtomicMode.PARTIAL,
                e -> new PublishResult(500, "unexpected fallback", TerminalState.REJECTED));

        assertEquals(TerminalState.ACCEPTED, out.get(good.operationId()).terminal());
        assertEquals(TerminalState.CONFLICT, out.get(bad.operationId()).terminal());
        assertTrue(out.get(bad.operationId()).body().contains("deBad"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchesDatasetCompletionsIntoSinglePost() throws Exception {
        final HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("{\"status\":\"SUCCESS\"}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        final OperationJournalEntry c1 = completionEntry("ds1", "202611", "ou1");
        final OperationJournalEntry c2 = completionEntry("ds2", "202611", "ou1");

        final Map<UUID, PublishResult> out = publisher.publishCompletions(
                List.of(c1, c2), 200,
                e -> new PublishResult(500, "unexpected fallback", TerminalState.REJECTED));

        final ArgumentCaptor<HttpRequest> cap = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(1)).send(cap.capture(), any(HttpResponse.BodyHandler.class));
        assertTrue(cap.getValue().uri().toString().endsWith("/api/completeDataSetRegistrations"));
        assertEquals(TerminalState.ACCEPTED, out.get(c1.operationId()).terminal());
        assertEquals(TerminalState.ACCEPTED, out.get(c2.operationId()).terminal());
    }

    private static OperationJournalEntry aggEntry(
            final String de, final String period, final String ou,
            final String coc, final String val) throws Exception {
        final JsonNode payload = MAPPER.readTree(
                "{\"dataValues\":[{\"dataElement\":\"" + de + "\",\"period\":\"" + period
                + "\",\"orgUnit\":\"" + ou + "\",\"categoryOptionCombo\":\"" + coc
                + "\",\"value\":\"" + val + "\"}]}");
        final Instant now = Instant.now();
        return new OperationJournalEntry(
                UUID.randomUUID(), OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE,
                de + ":" + period, payload, OperationJournalEntry.State.PENDING,
                0, null, null, now, now);
    }

    private static OperationJournalEntry completionEntry(
            final String ds, final String period, final String ou) throws Exception {
        final JsonNode payload = MAPPER.readTree(
                "{\"completeDataSetRegistrations\":[{\"dataSet\":\"" + ds
                + "\",\"period\":\"" + period + "\",\"organisationUnit\":\"" + ou
                + "\",\"completed\":true}]}");
        final Instant now = Instant.now();
        return new OperationJournalEntry(
                UUID.randomUUID(), OperationJournalEntry.EntityType.AGGREGATE_DATASET_COMPLETION,
                ds + ":" + period, payload, OperationJournalEntry.State.PENDING,
                0, null, null, now, now);
    }
}
