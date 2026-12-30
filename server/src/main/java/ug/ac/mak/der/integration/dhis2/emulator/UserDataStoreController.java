package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code /api/userDataStore/<namespace>/<key>} per-user JSON key-value store,
 * used by the Datastore App, Capture, Dashboard, Maps, and Data Visualizer for
 * per-user saved UI state. Backed by {@code der.user_setting} under {@code uds:<ns>:<key>}.
 */
@RestController
@RequestMapping(path = "/api/userDataStore", produces = MediaType.APPLICATION_JSON_VALUE)
public class UserDataStoreController {

    private static final String PREFIX = "uds:";

    private final UserSettingsRepository repo;

    public UserDataStoreController(final UserSettingsRepository repo) {
        this.repo = Objects.requireNonNull(repo, "repo");
    }

    @GetMapping
    public ResponseEntity<List<String>> listNamespaces(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, String> all = repo.readAll(principal.user().userId());
        final Set<String> namespaces = new LinkedHashSet<>();
        for (final String k : all.keySet()) {
            if (!k.startsWith(PREFIX)) {
                continue;
            }
            final String rest = k.substring(PREFIX.length());
            final int colon = rest.indexOf(':');
            if (colon > 0) {
                namespaces.add(rest.substring(0, colon));
            }
        }
        return ResponseEntity.ok(new ArrayList<>(namespaces));
    }

    @GetMapping("/{namespace}")
    public ResponseEntity<?> listKeys(final Authentication auth,
                                      @PathVariable final String namespace) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String nsPrefix = PREFIX + namespace + ":";
        final List<String> keys = new ArrayList<>();
        for (final String k : repo.readAll(principal.user().userId()).keySet()) {
            if (k.startsWith(nsPrefix)) {
                keys.add(k.substring(nsPrefix.length()));
            }
        }
        if (keys.isEmpty()) {
            return notFound("namespace " + namespace);
        }
        return ResponseEntity.ok(keys);
    }

    @GetMapping("/{namespace}/{key}")
    public ResponseEntity<?> read(final Authentication auth,
                                  @PathVariable final String namespace,
                                  @PathVariable final String key) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String val = repo.read(principal.user().userId(), storageKey(namespace, key));
        if (val == null) {
            return notFound(namespace + "/" + key);
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(val);
    }

    @GetMapping("/{namespace}/{key}/metaData")
    public ResponseEntity<?> readMetadata(final Authentication auth,
                                          @PathVariable final String namespace,
                                          @PathVariable final String key) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String val = repo.read(principal.user().userId(), storageKey(namespace, key));
        if (val == null) {
            return notFound(namespace + "/" + key);
        }
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", namespace + ":" + key);
        m.put("namespace", namespace);
        m.put("key", key);
        m.put("publicAccess", "--------");
        m.put("externalAccess", false);
        return ResponseEntity.ok(m);
    }

    @PostMapping(path = "/{namespace}/{key}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> create(final Authentication auth,
                                    @PathVariable final String namespace,
                                    @PathVariable final String key,
                                    @RequestBody final String value) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String sk = storageKey(namespace, key);
        if (repo.read(principal.user().userId(), sk) != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "httpStatus", "Conflict", "httpStatusCode", 409,
                    "status", "ERROR", "message", "Key already exists: " + namespace + "/" + key));
        }
        repo.upsert(principal.user().userId(), sk, value);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201,
                "status", "OK", "message", "Key '" + key + "' created."));
    }

    @PutMapping(path = "/{namespace}/{key}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> update(final Authentication auth,
                                    @PathVariable final String namespace,
                                    @PathVariable final String key,
                                    @RequestBody final String value) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String sk = storageKey(namespace, key);
        if (repo.read(principal.user().userId(), sk) == null) {
            return notFound(namespace + "/" + key);
        }
        repo.upsert(principal.user().userId(), sk, value);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200,
                "status", "OK", "message", "Key '" + key + "' updated."));
    }

    @DeleteMapping("/{namespace}/{key}")
    public ResponseEntity<?> delete(final Authentication auth,
                                    @PathVariable final String namespace,
                                    @PathVariable final String key) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (repo.delete(principal.user().userId(), storageKey(namespace, key)) == 0) {
            return notFound(namespace + "/" + key);
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200,
                "status", "OK", "message", "Key '" + key + "' deleted."));
    }

    @DeleteMapping("/{namespace}")
    public ResponseEntity<?> deleteNamespace(final Authentication auth,
                                             @PathVariable final String namespace) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String nsPrefix = PREFIX + namespace + ":";
        int deleted = 0;
        for (final String k : new ArrayList<>(repo.readAll(principal.user().userId()).keySet())) {
            if (k.startsWith(nsPrefix)) {
                deleted += repo.delete(principal.user().userId(), k);
            }
        }
        if (deleted == 0) {
            return notFound("namespace " + namespace);
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("httpStatus", "OK");
        body.put("httpStatusCode", 200);
        body.put("status", "OK");
        body.put("message", "Namespace '" + namespace + "' deleted.");
        return ResponseEntity.ok(body);
    }

    private static String storageKey(final String ns, final String key) {
        return PREFIX + ns + ":" + key;
    }

    private static ResponseEntity<Map<String, Object>> notFound(final String ref) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "httpStatus", "NotFound", "httpStatusCode", 404,
                "status", "ERROR", "message", "userDataStore " + ref + " does not exist."));
    }
}
