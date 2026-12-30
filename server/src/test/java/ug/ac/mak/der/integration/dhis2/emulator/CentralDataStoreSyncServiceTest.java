package ug.ac.mak.der.integration.dhis2.emulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;

import ug.ac.mak.der.integration.dhis2.Dhis2ReferenceClient;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/** Verifies Central DHIS2 dataStore full mirror and read-through pull-on-miss caching. */
class CentralDataStoreSyncServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private static ObjectProvider<Dhis2ReferenceClient> providerOf(final Dhis2ReferenceClient client) {
        final ObjectProvider<Dhis2ReferenceClient> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(client);
        return p;
    }

    @Test
    void syncAllMirrorsAllCentralNamespacesAndKeys() throws Exception {
        final AppDataStoreRepository repo = mock(AppDataStoreRepository.class);
        final Dhis2ReferenceClient central = mock(Dhis2ReferenceClient.class);

        when(central.fetchJson("/api/dataStore"))
                .thenReturn(MAPPER.readTree("[\"nas-data-entry\",\"eregisters\"]"));
        when(central.fetchJson("/api/dataStore/nas-data-entry"))
                .thenReturn(MAPPER.readTree("[\"config\",\"definitions\"]"));
        when(central.fetchJson("/api/dataStore/nas-data-entry/config"))
                .thenReturn(MAPPER.readTree("{\"program\":\"P1\"}"));
        when(central.fetchJson("/api/dataStore/nas-data-entry/definitions"))
                .thenReturn(MAPPER.readTree("{\"stages\":[\"S1\"]}"));
        when(central.fetchJson("/api/dataStore/eregisters"))
                .thenReturn(MAPPER.readTree("[\"stage-hierarchy\"]"));
        when(central.fetchJson("/api/dataStore/eregisters/stage-hierarchy"))
                .thenReturn(MAPPER.readTree("{\"root\":\"S1\"}"));

        final CentralDataStoreSyncService svc = new CentralDataStoreSyncService(
                repo, providerOf(central), MAPPER);
        final CentralDataStoreSyncService.SyncSummary summary = svc.syncAll();

        assertThat(summary.namespacesScanned()).isEqualTo(2);
        assertThat(summary.keysSynced()).isEqualTo(3);
        assertThat(summary.failedKeys()).isEqualTo(0);
        verify(repo).upsert("nas-data-entry", "config", "{\"program\":\"P1\"}", null);
        verify(repo).upsert("nas-data-entry", "definitions", "{\"stages\":[\"S1\"]}", null);
        verify(repo).upsert("eregisters", "stage-hierarchy", "{\"root\":\"S1\"}", null);
    }

    @Test
    void readThroughPullsMissingKeyFromCentralPersistsAndNegativeCachesGenuineMisses() throws Exception {
        final AppDataStoreRepository repo = mock(AppDataStoreRepository.class);
        final Dhis2ReferenceClient central = mock(Dhis2ReferenceClient.class);

        when(repo.findValue("nas-data-entry", "config")).thenReturn(Optional.empty());
        when(central.fetchJson("/api/dataStore/nas-data-entry/config"))
                .thenReturn(MAPPER.readTree("{\"enabled\":true}"));

        when(repo.findValue("nas-data-entry", "missing")).thenReturn(Optional.empty());
        when(central.fetchJson("/api/dataStore/nas-data-entry/missing"))
                .thenThrow(new Dhis2ReferenceClient.Dhis2UnreachableException("404", null));

        final CentralDataStoreSyncService svc = new CentralDataStoreSyncService(
                repo, providerOf(central), MAPPER);
        final AppDataStoreController ctrl = new AppDataStoreController(repo);
        ctrl.setCentralSync(svc);
        final EdgeUserPrincipal user = mock(EdgeUserPrincipal.class);

        final ResponseEntity<?> hit = ctrl.read(user, "nas-data-entry", "config");
        assertThat(hit.getStatusCode().value()).isEqualTo(200);
        assertThat(hit.getBody()).isEqualTo("{\"enabled\":true}");
        verify(repo).upsert("nas-data-entry", "config", "{\"enabled\":true}", null);

        // Two requests for a genuinely missing key only hit Central once (negative-cached)
        final ResponseEntity<?> miss1 = ctrl.read(user, "nas-data-entry", "missing");
        final ResponseEntity<?> miss2 = ctrl.read(user, "nas-data-entry", "missing");
        assertThat(miss1.getStatusCode().value()).isEqualTo(404);
        assertThat(miss2.getStatusCode().value()).isEqualTo(404);
        verify(central, times(1)).fetchJson("/api/dataStore/nas-data-entry/missing");
    }

    @Test
    void listKeysPullsNamespaceFromCentralWhenAbsentLocally() throws Exception {
        final AppDataStoreRepository repo = mock(AppDataStoreRepository.class);
        final Dhis2ReferenceClient central = mock(Dhis2ReferenceClient.class);

        when(repo.listKeys("nas-data-entry")).thenReturn(List.of());
        when(central.fetchJson("/api/dataStore/nas-data-entry"))
                .thenReturn(MAPPER.readTree("[\"config\"]"));
        when(central.fetchJson("/api/dataStore/nas-data-entry/config"))
                .thenReturn(MAPPER.readTree("{\"v\":1}"));

        final CentralDataStoreSyncService svc = new CentralDataStoreSyncService(
                repo, providerOf(central), MAPPER);
        final AppDataStoreController ctrl = new AppDataStoreController(repo);
        ctrl.setCentralSync(svc);
        final EdgeUserPrincipal user = mock(EdgeUserPrincipal.class);

        final ResponseEntity<?> res = ctrl.listKeys(user, "nas-data-entry");
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody()).isEqualTo(List.of("config"));
    }
}
