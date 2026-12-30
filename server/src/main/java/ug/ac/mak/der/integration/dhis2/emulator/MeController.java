package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataSet;
import ug.ac.mak.der.metadata.MirroredProgram;
import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DER's emulation of {@code GET /api/me} and its DHIS2 sub-endpoints:
 * {@code /api/me/authorization}, {@code /api/me/authorization/{auth}},
 * {@code /api/me/dashboard}, {@code /api/me/organisationUnits},
 * {@code /api/me/programs}, {@code /api/me/dataSets}, and {@code PUT /api/me}.
 *
 * <p>Projects the resolved {@link EdgeUserPrincipal} into DHIS2's Me shape,
 * including standard DHIS2 authorities ({@code ALL} for ADMIN, core
 * {@code F_*} and {@code M_dhis-web-*} authorities for OPERATOR/REVIEWER)
 * alongside {@code DER_*} role tags so official DHIS2 core apps enable
 * their features properly.</p>
 */
@RestController
@RequestMapping(path = "/api/me", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeController {

    private static final String PROFILE_NS = "profile:";

    private static final List<String> PROFILE_FIELDS = List.of(
            "firstName", "surname", "email", "phoneNumber", "introduction",
            "jobTitle", "employer", "education", "interests", "languages",
            "birthday", "nationality", "gender", "whatsApp", "facebookMessenger",
            "skype", "telegram", "twitter", "avatar");

    private static final List<String> OPERATOR_AUTHORITIES = List.of(
            "F_DATAVALUE_ADD", "F_DATAVALUE_DELETE",
            "F_TRACKED_ENTITY_ADD", "F_TRACKED_ENTITY_UPDATE", "F_TRACKED_ENTITY_DELETE",
            "F_TRACKED_ENTITY_INSTANCE_SEARCH", "F_TRACKED_ENTITY_INSTANCE_SEARCH_IN_ALL_ORGUNITS",
            "F_TRACKED_ENTITY_DATAVALUE_ADD", "F_TRACKED_ENTITY_DATAVALUE_DELETE",
            "F_ENROLLMENT_CASCADE_DELETE", "F_PROGRAM_ENROLLMENT", "F_PROGRAM_UNENROLLMENT",
            "F_VIEW_EVENT_ANALYTICS", "F_VIEW_UNAPPROVED_DATA",
            "F_VISUALIZATION_PUBLIC_ADD", "F_DASHBOARD_PUBLIC_ADD",
            "F_MAP_PUBLIC_ADD", "F_EVENT_VISUALIZATION_PUBLIC_ADD",
            "F_REPORT_PUBLIC_ADD", "F_INTERPRETATION_ADD",
            "F_USER_VIEW", "F_DATASTORE_ADD",
            "M_dhis-web-capture", "M_dhis-web-aggregate-data-entry", "M_dhis-web-dataentry",
            "M_dhis-web-dashboard", "M_dhis-web-data-visualizer", "M_dhis-web-maps",
            "M_dhis-web-line-listing", "M_dhis-web-reports", "M_dhis-web-data-quality",
            "M_dhis-web-messaging", "M_dhis-web-interpretation", "M_dhis-web-user-profile",
            "M_dhis-web-cache-cleaner", "M_dhis-web-usage-analytics");

    private static final List<String> REVIEWER_AUTHORITIES = List.of(
            "F_APPROVE_DATA", "F_APPROVE_DATA_LOWER_LEVELS",
            "F_ACCEPT_DATA_LOWER_LEVELS", "F_DATA_APPROVAL_LEVEL_VIEW",
            "F_VIEW_UNAPPROVED_DATA", "F_VALIDATION_RULE_VIEW",
            "M_dhis-web-approval", "M_dhis-web-data-quality");

    private static final List<String> ADMIN_MODULE_AUTHORITIES = List.of(
            "ALL",
            "M_dhis-web-maintenance", "M_dhis-web-settings", "M_dhis-web-user",
            "M_dhis-web-data-administration", "M_dhis-web-import-export",
            "M_dhis-web-datastore", "M_dhis-web-scheduler", "M_dhis-web-app-management",
            "M_dhis-web-sms-configuration", "M_dhis-web-translations",
            "M_dhis-web-menu-management");

    private final ObjectProvider<OrgUnitBindingService> bindingProvider;
    private final MetadataMirrorRepository mirror;
    private final ObjectProvider<UserSettingsRepository> userSettingsProvider;
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    public MeController(final ObjectProvider<OrgUnitBindingService> bindingProvider,
                            final MetadataMirrorRepository mirror,
                            final ObjectProvider<UserSettingsRepository> userSettingsProvider) {
        this.bindingProvider = bindingProvider;
        this.mirror = mirror;
        this.userSettingsProvider = userSettingsProvider;
    }

    public MeController(final ObjectProvider<OrgUnitBindingService> bindingProvider,
                            final MetadataMirrorRepository mirror) {
        this(bindingProvider, mirror, null);
    }

    @Autowired(required = false)
    public void setJdbc(final org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private List<Map<String, String>> programRefs() {
        final List<Map<String, String>> refs = new ArrayList<>();
        for (final MirroredProgram p : mirror.findAllPrograms()) {
            if (isStubProgram(p)) {
                continue;
            }
            refs.add(Map.of("id", p.dhis2Uid()));
        }
        return refs;
    }

    private List<String> programIds() {
        final List<String> ids = new ArrayList<>();
        for (final MirroredProgram p : mirror.findAllPrograms()) {
            if (isStubProgram(p)) {
                continue;
            }
            ids.add(p.dhis2Uid());
        }
        return ids;
    }

    private static boolean isStubProgram(final MirroredProgram p) {
        if (p == null || p.payload() == null || !p.payload().isObject()) {
            return true;
        }
        final String pt = p.payload().path("programType").asText("");
        final String name = p.payload().path("displayName")
                .asText(p.payload().path("name").asText(""));
        return pt.isBlank() && name.isBlank();
    }

    private List<String> dataSetIds() {
        final List<String> ids = new ArrayList<>();
        for (final MirroredDataSet ds : mirror.findAllDataSets()) {
            ids.add(ds.dhis2Uid());
        }
        return ids;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> me(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final EdgeUser user = principal.user();
        final Map<String, String> storedSettings = loadUserSettings(user);
        final String canonicalId = user.externalUid() != null && !user.externalUid().isBlank()
                ? user.externalUid() : user.userId().toString();
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", canonicalId);
        body.put("username", user.username());
        body.put("displayName", user.displayName());
        body.put("name", user.displayName());
        body.put("twoFactorEnabled", false);

        final String defaultFirst = user.displayName() == null ? "" : user.displayName();
        body.put("firstName", storedSettings.getOrDefault(PROFILE_NS + "firstName", defaultFirst));
        body.put("surname", storedSettings.getOrDefault(PROFILE_NS + "surname", ""));
        body.put("email", storedSettings.getOrDefault(PROFILE_NS + "email", ""));
        for (final String f : PROFILE_FIELDS) {
            if (!body.containsKey(f)) {
                final String val = storedSettings.get(PROFILE_NS + f);
                if (val != null) {
                    body.put(f, val);
                }
            }
        }

        final List<String> authorities = toAuthorities(user);
        final List<Map<String, Object>> userRoles = toUserRoles(user);
        body.put("authorities", authorities);

        final OrgUnitBindingService svc = bindingProvider.getIfAvailable();
        final OrgUnitBindingService.EffectiveScope scope = svc == null
                ? null : svc.effectiveScopeFor(user.userId());
        final List<Map<String, Object>> ous = ouList(scope);
        final List<Map<String, String>> programRefs = programRefs();
        for (final Map<String, Object> ou : ous) {
            ou.put("programs", programRefs);
        }
        body.put("organisationUnits", ous);
        body.put("dataViewOrganisationUnits", ous);
        body.put("teiSearchOrganisationUnits", ous);
        body.put("programs", programIds());
        body.put("dataSets", dataSetIds());
        body.put("userGroups", loadUserGroups(storedSettings));
        body.put("userRoles", userRoles);
        body.put("userCredentials", Map.of(
                "id", canonicalId,
                "username", user.username(),
                "disabled", false,
                "userRoles", userRoles));
        body.put("access", Map.of(
                "read", true, "update", true, "write", true,
                "delete", user.roles().contains(EdgeRole.ADMIN),
                "manage", user.roles().contains(EdgeRole.ADMIN)));
        body.put("settings", buildPublicSettings(storedSettings));
        body.put("derOrigin", user.origin().name());
        collectWarnings(svc, scope, body);
        return ResponseEntity.ok(body);
    }

    /** User Profile App saves editable profile fields via {@code PUT /api/me}. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateMe(
            final Authentication authentication,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final UserSettingsRepository settingsRepo = userSettingsProvider == null
                ? null : userSettingsProvider.getIfAvailable();
        if (settingsRepo != null && body != null) {
            for (final String field : PROFILE_FIELDS) {
                if (body.containsKey(field)) {
                    final Object v = body.get(field);
                    settingsRepo.upsert(principal.user().userId(),
                            PROFILE_NS + field, v == null ? "" : v.toString());
                }
            }
        }
        return me(authentication);
    }

    @GetMapping("/authorization")
    public ResponseEntity<List<String>> authorization(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(toAuthorities(principal.user()));
    }

    @GetMapping("/authorization/{authority}")
    public ResponseEntity<Boolean> hasAuthority(
            final Authentication authentication,
            @PathVariable("authority") final String authority) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final List<String> auths = toAuthorities(principal.user());
        final boolean granted = auths.contains("ALL") || auths.contains(authority);
        return ResponseEntity.ok(granted);
    }

    @GetMapping("/dashboard")
    public ResponseEntity<Map<String, Object>> dashboardSummary(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        int unreadMessages = 0;
        int unreadInterpretations = 0;
        if (jdbc != null) {
            try {
                final Integer m = jdbc.queryForObject(
                        "SELECT count(*) FROM der.metadata_artifact "
                                + "WHERE resource = 'messageConversations' "
                                + "AND COALESCE((payload->>'read')::boolean, false) = false",
                        Integer.class);
                unreadMessages = m == null ? 0 : m;
            } catch (final Exception ignored) {
                // table absent in unit tests
            }
            try {
                final Integer i = jdbc.queryForObject(
                        "SELECT count(*) FROM der.metadata_artifact "
                                + "WHERE resource = 'interpretations'",
                        Integer.class);
                unreadInterpretations = i == null ? 0 : i;
            } catch (final Exception ignored) {
                // table absent in unit tests
            }
        }
        return ResponseEntity.ok(Map.of(
                "unreadMessageConversations", unreadMessages,
                "unreadInterpretations", unreadInterpretations));
    }

    @GetMapping("/organisationUnits")
    public ResponseEntity<List<Map<String, Object>>> myOrgUnits(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final OrgUnitBindingService svc = bindingProvider.getIfAvailable();
        final OrgUnitBindingService.EffectiveScope scope = svc == null
                ? null : svc.effectiveScopeFor(principal.user().userId());
        return ResponseEntity.ok(ouList(scope));
    }

    @GetMapping("/programs")
    public ResponseEntity<Map<String, Object>> myPrograms(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(Map.of("programs", mirror.findAllPrograms().stream()
                .filter(p -> !isStubProgram(p))
                .map(MirroredProgram::payload).toList()));
    }

    @GetMapping("/dataSets")
    public ResponseEntity<Map<String, Object>> myDataSets(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(Map.of("dataSets", mirror.findAllDataSets().stream()
                .map(MirroredDataSet::payload).toList()));
    }

    private Map<String, String> loadUserSettings(final EdgeUser user) {
        final UserSettingsRepository repo = userSettingsProvider == null
                ? null : userSettingsProvider.getIfAvailable();
        if (repo == null) {
            return Map.of();
        }
        try {
            final Map<String, String> all = repo.readAll(user.userId());
            return all == null ? Map.of() : all;
        } catch (final RuntimeException ex) {
            return Map.of();
        }
    }

    private static Map<String, Object> buildPublicSettings(final Map<String, String> stored) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyUiLocale", "en");
        out.put("keyDbLocale", "en");
        out.put("keyAnalysisDisplayProperty", "name");
        out.put("keyMessageEmailNotification", false);
        out.put("keyMessageSmsNotification", false);
        out.put("keyStyle", "light_blue/light_blue.css");
        for (final Map.Entry<String, String> e : stored.entrySet()) {
            final String k = e.getKey();
            if (!k.startsWith(PROFILE_NS) && !k.startsWith("uds:") && !k.startsWith("pat:")) {
                if ("keyMessageEmailNotification".equals(k)
                        || "keyMessageSmsNotification".equals(k)) {
                    out.put(k, Boolean.parseBoolean(e.getValue()));
                } else {
                    out.put(k, e.getValue());
                }
            }
        }
        return out;
    }

    private List<Map<String, Object>> loadUserGroups(final Map<String, String> stored) {
        final String raw = stored.get(PROFILE_NS + "userGroups");
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        final List<Map<String, Object>> groups = new ArrayList<>();
        for (final String id : raw.split(",")) {
            final String t = id.trim();
            if (!t.isEmpty()) {
                groups.add(Map.of("id", t));
            }
        }
        return groups;
    }

    private static List<Map<String, Object>> ouList(
            final OrgUnitBindingService.EffectiveScope scope) {
        if (scope == null || scope.state()
                == OrgUnitBindingService.EffectiveScope.State.UNBOUND) {
            return List.of();
        }
        final Map<String, Object> ou = new LinkedHashMap<>();
        if (scope.state() == OrgUnitBindingService.EffectiveScope.State.SCOPE_ASSIGNED
                && scope.narrowedOu() != null) {
            ou.put("id", scope.narrowedOu().orgUnitId());
            ou.put("displayName", scope.narrowedOu().displayName());
            ou.put("name", scope.narrowedOu().displayName());
            ou.put("path", scope.narrowedOu().path());
        } else {
            final EdgeOrgUnitBinding b = scope.binding();
            ou.put("id", b.orgUnitId());
            ou.put("displayName", b.orgUnitDisplayName());
            ou.put("name", b.orgUnitDisplayName());
            ou.put("path", b.orgUnitPath());
        }
        final String path = String.valueOf(ou.getOrDefault("path", ""));
        if (!path.isBlank()) {
            final int level = (int) path.chars().filter(ch -> ch == '/').count();
            if (level > 0) {
                ou.put("level", level);
            }
        }
        ou.put("children", List.of());
        return List.of(ou);
    }

    private static void collectWarnings(final OrgUnitBindingService svc,
                                          final OrgUnitBindingService.EffectiveScope scope,
                                          final Map<String, Object> body) {
        if (svc == null) {
            return;
        }
        if (scope == null
                || scope.state() == OrgUnitBindingService.EffectiveScope.State.UNBOUND) {
            body.put("warnings", List.of("NO_OU_BOUND"));
            return;
        }
        if (scope.state()
                == OrgUnitBindingService.EffectiveScope.State.SCOPE_FALLS_OUTSIDE) {
            body.put("warnings", List.of("SCOPE_ASSIGNMENT_OUT_OF_BOUND"));
        }
    }

    private static List<String> toAuthorities(final EdgeUser user) {
        final Set<String> auths = new LinkedHashSet<>();
        for (final EdgeRole r : user.roles()) {
            auths.add("DER_" + r.name());
            switch (r) {
                case ADMIN -> {
                    auths.addAll(ADMIN_MODULE_AUTHORITIES);
                    auths.addAll(OPERATOR_AUTHORITIES);
                    auths.addAll(REVIEWER_AUTHORITIES);
                }
                case OPERATOR -> auths.addAll(OPERATOR_AUTHORITIES);
                case REVIEWER -> {
                    auths.addAll(OPERATOR_AUTHORITIES);
                    auths.addAll(REVIEWER_AUTHORITIES);
                }
                case SYNC_WORKER -> { /* internal worker */ }
            }
        }
        return new ArrayList<>(auths);
    }

    private static List<Map<String, Object>> toUserRoles(final EdgeUser user) {
        final List<Map<String, Object>> roles = new ArrayList<>();
        for (final var r : user.roles()) {
            final Map<String, Object> role = new LinkedHashMap<>();
            role.put("id", "DER-ROLE-" + r.name());
            role.put("name", r.name());
            role.put("displayName", r.name());
            roles.add(role);
        }
        return roles;
    }
}
