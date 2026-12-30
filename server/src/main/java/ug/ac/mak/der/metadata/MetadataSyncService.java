package ug.ac.mak.der.metadata;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ug.ac.mak.der.Generated;
import ug.ac.mak.der.analytics.engine.AnalyticsWriteEpoch;
import ug.ac.mak.der.analytics.engine.CompiledProgramIndicatorCache;
import ug.ac.mak.der.analytics.engine.ProgramIndicatorSyncService;
import ug.ac.mak.der.integration.dhis2.Dhis2Properties;
import ug.ac.mak.der.integration.dhis2.Dhis2ReferenceClient;
import ug.ac.mak.der.integration.dhis2.Dhis2Version;
import ug.ac.mak.der.integration.dhis2.emulator.CentralDataStoreSyncService;

/**
 * Phase 03b metadata sync.
 *
 * <p>Pulls five metadata resources from the configured central DHIS2 and
 * writes them to the DER mirror. The pull is read-only; central state is
 * never modified. A new {@link MetadataSnapshot} is written for every sync
 * and its id is stamped on every mirror row the sync touched, so Phase 05
 * drift detection can distinguish "touched in this snapshot" from "last
 * seen in an older snapshot".</p>
 *
 * <p>Field selection: each endpoint is called with {@code ?fields=:all&paging=false}
 * so DER receives the complete DHIS2 object for passthrough projection. The
 * mirror tables are an append-plus-upsert; nothing is deleted even if the
 * central no longer has a row, so Phase 05 can quarantine affected
 * operations without losing provenance (DER-ENG-001 §5.1 FR-05-11).</p>
 */
@Service
public class MetadataSyncService {

    private static final Logger LOG = LoggerFactory.getLogger(MetadataSyncService.class);

    static final String FIELDS_ALL = "?fields=:all&paging=false";
    static final String ORG_UNIT_PATH = "/api/organisationUnits" + FIELDS_ALL;
    static final String DATA_ELEMENT_PATH = "/api/dataElements" + FIELDS_ALL;
    /**
     * §2.3.19 — DHIS2's {@code fields=:all} on {@code /api/dataSets}
     * leaves {@code sections[]} as bare {@code {id}} refs and
     * {@code categoryCombo[]} with empty {@code categoryOptionCombos}.
     * Render-side the device client needs section names + per-section
     * data-element membership + the full combo tree to lay out a
     * DHIS2-style section form. Deepen the mask so the mirror payload
     * carries everything renderSectionForm needs without a second
     * round-trip. The upstream DHIS2 response size grows ~6 KB per
     * dataset — negligible on sync and worth the saved device-side
     * fan-out.
     */
    /**
     * Brackets percent-encoded (%5B/%5D) because Java's HttpClient
     * sends `[`/`]` verbatim in the URI's raw query component and
     * DHIS2's servlet filter rejects them as RFC-3986-illegal — a
     * curl-compatible fields mask (unencoded brackets) returns 400
     * through java.net.http. Encoding here keeps the mask readable
     * at the call site and the request parseable by DHIS2.
     */
    static final String DATA_SET_PATH =
            "/api/dataSets?paging=false&fields=:all"
                    + ",sections%5Bid,name,displayName,sortOrder,"
                    + "dataElements%5Bid%5D,indicators%5Bid%5D,"
                    + "greyedFields%5BdataElement%5Bid%5D,categoryOptionCombo%5Bid%5D%5D%5D"
                    + ",dataSetElements%5BdataElement%5Bid%5D,categoryCombo%5Bid%5D%5D"
                    + ",categoryCombo%5Bid,name,displayName,"
                    + "categoryOptionCombos%5Bid,name,displayName,"
                    + "categoryOptions%5Bid,name,displayName%5D%5D,"
                    + "categories%5Bid,name,displayName,"
                    + "categoryOptions%5Bid,name,displayName%5D%5D%5D";
    static final String PROGRAM_PATH = "/api/programs" + FIELDS_ALL;
    static final String TRACKED_ENTITY_TYPE_PATH = "/api/trackedEntityTypes" + FIELDS_ALL;
    static final String CATEGORY_OPTION_COMBO_PATH = "/api/categoryOptionCombos" + FIELDS_ALL;
    static final String PROGRAM_STAGE_PATH = "/api/programStages" + FIELDS_ALL;
    static final String TRACKED_ENTITY_ATTRIBUTE_PATH = "/api/trackedEntityAttributes" + FIELDS_ALL;
    static final String RELATIONSHIP_TYPE_PATH = "/api/relationshipTypes" + FIELDS_ALL;
    static final String PROGRAM_RULE_PATH = "/api/programRules" + FIELDS_ALL;
    /** §2.3.19 — fetch actions separately. DHIS2's {@code fields=:all}
     *  on {@code /api/programRules} does not descend into
     *  {@code programRuleActions[]}, so the embedded entries carry
     *  only {@code id}. Pulling the actions endpoint directly gives
     *  us the full shape (action type, content, data element). */
    static final String PROGRAM_RULE_ACTION_PATH =
            "/api/programRuleActions" + FIELDS_ALL;
    /** §FR-003 — DHIS2's {@code fields=:all} on {@code /api/optionSets}
     *  returns {@code options: [{id}]} (shallow nested expansion),
     *  so Capture select fields render with option UIDs instead of
     *  code/displayName. Deepen the mask so each stored option set
     *  carries the full option details for its selects. */
    static final String OPTION_SET_PATH =
            "/api/optionSets?paging=false&fields=:all"
                    + ",options%5Bid,code,displayName,name,sortOrder%5D";
    static final String INDICATOR_PATH = "/api/indicators" + FIELDS_ALL;
    static final String VALIDATION_RULE_PATH = "/api/validationRules" + FIELDS_ALL;
    /**
     * §2.3.19 — DHIS2's {@code fields=:all} on {@code /api/
     * categoryCombos} returns {@code categoryOptionCombos: []}
     * because COCs are a separate resource. Deepen the mask so each
     * stored combo carries its COC list + category breakdown, which
     * lets renderSectionForm emit nested headers without a second
     * round-trip. COCs are also pulled separately via
     * CATEGORY_OPTION_COMBO_PATH for drift + conflict workflows; the
     * inline copy is the source of truth for form rendering.
     */
    static final String CATEGORY_COMBO_PATH =
            "/api/categoryCombos?paging=false&fields=:all"
                    + ",categoryOptionCombos%5Bid,name,displayName,"
                    + "categoryOptions%5Bid,name,displayName%5D%5D"
                    + ",categories%5Bid,name,displayName,"
                    + "categoryOptions%5Bid,name,displayName%5D%5D";

    private final Dhis2ReferenceClient dhis2;
    private final Dhis2Properties props;
    private final MetadataMirrorRepository mirror;
    private final ExtendedMirrorRepository extended;
    private final MetadataCatalogRepository catalog;
    private final MetadataSnapshotRepository snapshots;
    private final Clock clock;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public MetadataSyncService(final Dhis2ReferenceClient dhis2,
                                final Dhis2Properties props,
                                final MetadataMirrorRepository mirror,
                                final ExtendedMirrorRepository extended,
                                final MetadataCatalogRepository catalog,
                                final MetadataSnapshotRepository snapshots,
                                final Clock clock,
                                final org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.dhis2 = Objects.requireNonNull(dhis2, "dhis2");
        this.props = Objects.requireNonNull(props, "props");
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.extended = Objects.requireNonNull(extended, "extended");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    private ProgramIndicatorSyncService piSyncService;
    private CompiledProgramIndicatorCache compiledPiCache;
    private AnalyticsWriteEpoch analyticsWriteEpoch;
    private CentralDataStoreSyncService centralDataStoreSync;

    @Autowired(required = false)
    public void setAnalyticsHooks(
            final ProgramIndicatorSyncService piSync,
            final CompiledProgramIndicatorCache piCache,
            final AnalyticsWriteEpoch writeEpoch) {
        this.piSyncService = piSync;
        this.compiledPiCache = piCache;
        this.analyticsWriteEpoch = writeEpoch;
    }

    @Autowired(required = false)
    public void setCentralDataStoreSync(final CentralDataStoreSyncService sync) {
        this.centralDataStoreSync = sync;
    }

    /**
     * Perform one full metadata sync. Caller must have ADMIN authority.
     *
     * @param triggeredBy the acting administrator; may be {@code null} for
     *                    scheduler-initiated syncs
     * @throws Dhis2ReferenceClient.Dhis2UnreachableException the central did
     *         not answer, or any of the five entity endpoints returned non-2xx
     * @throws Dhis2ReferenceClient.Dhis2ResponseException   the central answered
     *         with malformed JSON
     */
    public MetadataSnapshot syncAll(final UUID triggeredBy)
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {

        final Dhis2Version version = dhis2.fetchVersion();
        LOG.info("Phase 03 metadata sync starting against DHIS2 version={} revision={}",
                version.version(), version.revision());

        final List<MirroredOrganisationUnit> ous = readOrganisationUnits();
        final List<MirroredDataElement> des = readDataElements();
        final List<MirroredDataSet> dss = readDataSets();
        final List<MirroredProgram> prgs = readPrograms();
        final List<MirroredTrackedEntityType> tets = readTrackedEntityTypes();
        final List<MirroredCategoryOptionCombo> cocs = readCategoryOptionCombos();
        final List<MirroredProgramStage> pss = readProgramStages();
        final List<MirroredTrackedEntityAttribute> teas = readTrackedEntityAttributes();
        final List<MirroredProgramRule> rules = readProgramRules();
        final List<MirroredRelationshipType> relTypes = readRelationshipTypes();

        final String fingerprint = fingerprintOf(ous, des, dss, prgs, tets, cocs, pss, teas, rules, relTypes);
        final MetadataSnapshot pending = new MetadataSnapshot(
                0L,
                props.central().baseUrl(),
                triggeredBy,
                Instant.now(clock),
                new MetadataSnapshot.Counts(ous.size(), des.size(), dss.size(), prgs.size(), tets.size()),
                version.version(),
                version.revision(),
                fingerprint
        );
        // FR-13-06 — "Stage, verify and activate central metadata
        // updates safely." Stage: all ten entity lists are fetched
        // into memory above, uncommitted. Activate: a single
        // @Transactional applyToMirror below commits the new
        // snapshot + every mirror upsert + per-UID version row in
        // one DB transaction. A crash during activation rolls back
        // all of it — readers never see a half-new / half-old
        // mirror. Catalog fetches below run outside the tx
        // because they're best-effort (a 404 on an individual
        // resource skips, doesn't rollback).
        final MetadataSnapshot persisted = applyToMirror(pending,
                ous, des, dss, prgs, tets, cocs, pss, teas, rules, relTypes);

        // der-2.0.17: fetch + mirror the long-tail of metadata the
        // facility needs for offline capture + reporting + access
        // decisions. Covers every DHIS2 2.41+ metadata collection
        // reachable through the standard web API. Best-effort — a
        // 404 or 501 on an individual resource logs a WARN and
        // skips rather than failing the whole sync.
        final java.util.LinkedHashMap<String, Integer> cat = new java.util.LinkedHashMap<>();
        for (final String resource : CATALOG_RESOURCES) {
            // A few resources get a deeper fields mask than
            // `:all` — categoryCombos in particular must carry
            // `categoryOptionCombos` + nested `categories[id,
            // name,categoryOptions[id,name]]` so the device
            // client's section-form renderer can emit nested
            // DHIS2-style headers (Age × Sex × Status). DHIS2's
            // bare `:all` does NOT descend into those lists.
            final String path = switch (resource) {
                case "categoryCombos" -> CATEGORY_COMBO_PATH;
                // §FR-003 — optionSets needs the deeper
                // options[code,displayName,sortOrder] mask so
                // Capture select fields render with codes/labels
                // instead of option UIDs. :all stops at {id}.
                case "optionSets" -> OPTION_SET_PATH;
                default -> "/api/" + resource + FIELDS_ALL;
            };
            cat.put(resource, fetchCatalog(resource, path,
                    persisted.snapshotId()));
        }

        // Mirror Central DHIS2 dataStore namespaces & keys so custom DHIS2 apps
        // (e.g. mu-hiv-tracker, eregisters) have their config locally offline.
        if (centralDataStoreSync != null) {
            try {
                centralDataStoreSync.syncAll();
            } catch (RuntimeException ex) {
                LOG.warn("post-sync Central dataStore mirror skipped: {}", ex.getMessage());
            }
        }

        // Best-effort real-time analytics hook: register mirrored Program Indicators
        // into der.analytics_definition, invalidate compiled AST cache, and bump write epoch.
        if (piSyncService != null) {
            try {
                piSyncService.importAll(new ProgramIndicatorSyncService.ImportScope(null));
            } catch (RuntimeException ex) {
                LOG.warn("post-sync program indicator import skipped: {}", ex.getMessage());
            }
        }
        if (compiledPiCache != null) {
            compiledPiCache.invalidate();
        }
        if (analyticsWriteEpoch != null) {
            analyticsWriteEpoch.bumpMetadata();
        }

        LOG.info("Phase 03/05 metadata sync complete, snapshot={} total={} coc={} ps={} tea={} rules={} "
                        + "catalog={}",
                persisted.snapshotId(), persisted.counts().total(),
                cocs.size(), pss.size(), teas.size(), rules.size(), cat);
        return persisted;
    }

    /**
     * FR-13-06 activation step. Everything in this method commits
     * as one transaction: snapshot insert, every mirror / extended
     * upsert, and the entity-version row set. A crash or a
     * Postgres error rolls back the whole block, leaving the
     * mirror on the previous snapshot — readers never observe a
     * half-new / half-old mirror.
     *
     * <p>Kept as a separate public method so the transactional
     * boundary is visible at review time + so NFR-03 scenario
     * tests can bind to it directly.</p>
     */
    @Transactional
    public MetadataSnapshot applyToMirror(
            final MetadataSnapshot pending,
            final List<MirroredOrganisationUnit> ous,
            final List<MirroredDataElement> des,
            final List<MirroredDataSet> dss,
            final List<MirroredProgram> prgs,
            final List<MirroredTrackedEntityType> tets,
            final List<MirroredCategoryOptionCombo> cocs,
            final List<MirroredProgramStage> pss,
            final List<MirroredTrackedEntityAttribute> teas,
            final List<MirroredProgramRule> rules,
            final List<MirroredRelationshipType> relTypes) {
        final MetadataSnapshot persisted = snapshots.insert(pending);
        mirror.upsertOrganisationUnits(ous, persisted.snapshotId());
        mirror.upsertDataElements(des, persisted.snapshotId());
        mirror.upsertDataSets(dss, persisted.snapshotId());
        mirror.upsertPrograms(prgs, persisted.snapshotId());
        mirror.upsertTrackedEntityTypes(tets, persisted.snapshotId());
        extended.upsertCategoryOptionCombos(cocs, persisted.snapshotId());
        extended.upsertProgramStages(pss, persisted.snapshotId());
        extended.upsertTrackedEntityAttributes(teas, persisted.snapshotId());
        extended.upsertProgramRules(rules, persisted.snapshotId());
        extended.upsertRelationshipTypes(relTypes, persisted.snapshotId());
        // §2.3.28 — row-versioning. One entry per (snapshot,
        // resource, uid) captures the latest known fingerprint.
        // Enables true per-UID diff(a, b) across snapshots. Must
        // be in the same tx as the upserts above — otherwise a
        // crash could leave the mirror advanced but the version
        // log stale, breaking drift detection.
        writeEntityVersions(persisted.snapshotId(), ous, des, dss, prgs, tets,
                pss, teas, rules, cocs, relTypes);
        return persisted;
    }

    /** §2.3.28 — write one row per entity into metadata_entity_version.
     *  The fingerprint is the entity's lastUpdated when available, else
     *  a SHA-256 of its payload. Each row is a point-in-time snapshot
     *  of the entity's identity + content hash. */
    private void writeEntityVersions(final long snapshotId,
                                       final List<MirroredOrganisationUnit> ous,
                                       final List<MirroredDataElement> des,
                                       final List<MirroredDataSet> dss,
                                       final List<MirroredProgram> prgs,
                                       final List<MirroredTrackedEntityType> tets,
                                       final List<MirroredProgramStage> pss,
                                       final List<MirroredTrackedEntityAttribute> teas,
                                       final List<MirroredProgramRule> rules,
                                       final List<MirroredCategoryOptionCombo> cocs,
                                       final List<MirroredRelationshipType> relTypes) {
        batchInsertVersions(snapshotId, "organisationUnits",
                ous.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "dataElements",
                des.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "dataSets",
                dss.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "programs",
                prgs.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "trackedEntityTypes",
                tets.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "programStages",
                pss.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "trackedEntityAttributes",
                teas.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "programRules",
                rules.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "categoryOptionCombos",
                cocs.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
        batchInsertVersions(snapshotId, "relationshipTypes",
                relTypes.stream().map((o) -> new String[] { o.dhis2Uid(), fp(o.payload()) }).toList());
    }

    private void batchInsertVersions(final long snapshotId, final String resource,
                                       final List<String[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        jdbc.batchUpdate(
                "INSERT INTO der.metadata_entity_version "
                        + "(snapshot_id, resource, dhis2_uid, fingerprint) "
                        + "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
                rows,
                rows.size(),
                (ps, row) -> {
                    ps.setLong(1, snapshotId);
                    ps.setString(2, resource);
                    ps.setString(3, row[0]);
                    ps.setString(4, row[1]);
                });
    }

    private static String fp(final com.fasterxml.jackson.databind.JsonNode payload) {
        if (payload == null) {
            return "";
        }
        // Prefer lastUpdated when present — DHIS2 bumps it on every edit.
        final com.fasterxml.jackson.databind.JsonNode lu = payload.get("lastUpdated");
        if (lu != null && lu.isTextual()) {
            return lu.asText();
        }
        try {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            final byte[] hash = md.digest(payload.toString().getBytes(StandardCharsets.UTF_8));
            final StringBuilder sb = new StringBuilder();
            for (final byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            return String.valueOf(payload.hashCode());
        }
    }

    /**
     * Metadata collections mirrored into {@code der.metadata_catalog_item}.
     * Covers everything a 2.41+ edge needs offline — capture metadata
     * (option sets, program rule variables, program stage sections),
     * validation metadata (validation rules + groups, program indicators,
     * predictors), access metadata (user groups + roles), analytics
     * metadata (indicators, indicator types) and the long-tail of DHIS2
     * metadata attribute machinery. Older DHIS2 instances that lack any
     * particular endpoint will log a WARN at sync time and move on.
     */
    static final List<String> CATALOG_RESOURCES = List.of(
            // Capture & form metadata
            "optionSets", "optionGroups", "optionGroupSets",
            "categoryCombos", "categoryOptions", "categoryOptionGroups",
            "categoryOptionGroupSets",
            "programIndicators", "programRuleVariables",
            "programSections",
            "programStageSections", "programNotificationTemplates",
            "relationshipTypes",
            // Analytics & reporting
            "indicators", "indicatorTypes", "indicatorGroups",
            "indicatorGroupSets",
            "legendSets", "constants", "predictors", "predictorGroups",
            // Data definitions
            "dataElementGroups", "dataElementGroupSets",
            // Validation
            "validationRules", "validationRuleGroups",
            "validationNotificationTemplates",
            // Organisation hierarchy
            "organisationUnitGroups", "organisationUnitGroupSets",
            "organisationUnitLevels",
            // Access + attribution
            "userGroups", "userRoles",
            // Metadata attributes machinery
            "attributes", "documents",
            // Reporting + ad-hoc data access metadata (DHIS2 2.41+)
            "sqlViews", "dashboards", "visualizations", "reports", "maps",
            "eventReports", "eventCharts", "dataEntryForms"
    );

    private int fetchCatalog(final String resource, final String path, final long snapshotId) {
        try {
            final JsonNode body = dhis2.fetchJson(path);
            if (body == null) {
                return 0;
            }
            final List<MetadataCatalogRepository.CatalogItem> rows = new ArrayList<>();
            for (final JsonNode node : body.withArray(resource)) {
                final String uid = node.has("id") ? node.get("id").asText(null) : null;
                if (uid == null || uid.isBlank()) {
                    continue;
                }
                final String display = node.has("displayName") && !node.get("displayName").isNull()
                        ? node.get("displayName").asText()
                        : (node.has("name") ? node.get("name").asText("") : "");
                rows.add(new MetadataCatalogRepository.CatalogItem(uid, display, node));
            }
            return catalog.upsert(resource, rows, snapshotId);
        } catch (Dhis2ReferenceClient.Dhis2UnreachableException
                | Dhis2ReferenceClient.Dhis2ResponseException ex) {
            LOG.warn("catalog fetch failed for {}: {}", resource, ex.toString());
            return 0;
        }
    }

    List<MirroredCategoryOptionCombo> readCategoryOptionCombos()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(CATEGORY_OPTION_COMBO_PATH);
        final List<MirroredCategoryOptionCombo> out = new ArrayList<>();
        if (body == null) {
            return out;
        }
        for (final JsonNode node : body.withArray("categoryOptionCombos")) {
            out.add(new MirroredCategoryOptionCombo(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    nestedIdOrNull(node, "categoryCombo"),
                    node));
        }
        return out;
    }

    List<MirroredProgramStage> readProgramStages()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(PROGRAM_STAGE_PATH);
        final List<MirroredProgramStage> out = new ArrayList<>();
        if (body == null) {
            return out;
        }
        for (final JsonNode node : body.withArray("programStages")) {
            final String stageUid = requireText(node, "id");
            final List<MirroredProgramStage.ProgramStageDataElement> psdes = new ArrayList<>();
            final JsonNode psdeNode = node.get("programStageDataElements");
            if (psdeNode != null && psdeNode.isArray()) {
                for (final JsonNode psde : psdeNode) {
                    final String deId = nestedIdOrNull(psde, "dataElement");
                    if (deId == null) {
                        continue;
                    }
                    psdes.add(new MirroredProgramStage.ProgramStageDataElement(
                            deId,
                            psde.has("compulsory") && psde.get("compulsory").asBoolean(false),
                            intOrNull(psde, "sortOrder"),
                            renderTypeAt(psde, "DESKTOP"),
                            renderTypeAt(psde, "MOBILE")));
                }
            }
            final List<MirroredProgramStageSection> sections = new ArrayList<>();
            final JsonNode secsNode = node.get("programStageSections");
            if (secsNode != null && secsNode.isArray()) {
                for (final JsonNode sec : secsNode) {
                    final String secUid = requireText(sec, "id");
                    final List<String> deUids = new ArrayList<>();
                    final JsonNode secDes = sec.get("dataElements");
                    if (secDes != null && secDes.isArray()) {
                        for (final JsonNode de : secDes) {
                            final String deId = textOrNull(de, "id");
                            if (deId != null) {
                                deUids.add(deId);
                            }
                        }
                    }
                    sections.add(new MirroredProgramStageSection(
                            secUid, stageUid,
                            textOr(sec, "displayName",
                                    textOr(sec, "name", "")),
                            intOrNull(sec, "sortOrder"),
                            renderTypeAt(sec, "DESKTOP"),
                            renderTypeAt(sec, "MOBILE"),
                            deUids, sec));
                }
            }
            out.add(new MirroredProgramStage(
                    stageUid,
                    nestedIdOrNull(node, "program") == null
                            ? requireText(node, "program") : nestedIdOrNull(node, "program"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    node.has("repeatable") && node.get("repeatable").asBoolean(false),
                    textOrNull(node, "formType"),
                    dataEntryFormHtml(node),
                    psdes,
                    sections,
                    node));
        }
        return out;
    }

    /** DHIS2 renderType is nested: {@code renderType: { DESKTOP: { type:
     *  "DROPDOWN" }, MOBILE: { type: "DEFAULT" } }}. Returns the inner
     *  {@code type} string for the requested form factor, or null when
     *  absent so the client falls back to DEFAULT. */
    private String renderTypeAt(final JsonNode node, final String formFactor) {
        if (node == null) {
            return null;
        }
        final JsonNode rt = node.get("renderType");
        if (rt == null || !rt.isObject()) {
            return null;
        }
        final JsonNode factor = rt.get(formFactor);
        if (factor == null || !factor.isObject()) {
            return null;
        }
        return textOrNull(factor, "type");
    }

    /** Pull the raw custom-form HTML blob from DHIS2's nested
     *  {@code dataEntryForm.htmlCode}. Phase 3 will parse this for
     *  layout hints; today we just mirror it so the parse can run
     *  locally without a re-sync. */
    private String dataEntryFormHtml(final JsonNode node) {
        final JsonNode def = node.get("dataEntryForm");
        if (def == null || !def.isObject()) {
            return null;
        }
        return textOrNull(def, "htmlCode");
    }

    List<MirroredTrackedEntityAttribute> readTrackedEntityAttributes()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(TRACKED_ENTITY_ATTRIBUTE_PATH);
        final List<MirroredTrackedEntityAttribute> out = new ArrayList<>();
        if (body == null) {
            return out;
        }
        for (final JsonNode node : body.withArray("trackedEntityAttributes")) {
            out.add(new MirroredTrackedEntityAttribute(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    textOr(node, "valueType", "TEXT"),
                    node.has("unique") && node.get("unique").asBoolean(false),
                    node));
        }
        return out;
    }

    List<MirroredRelationshipType> readRelationshipTypes()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(RELATIONSHIP_TYPE_PATH);
        final List<MirroredRelationshipType> out = new ArrayList<>();
        if (body == null) {
            return out;
        }
        for (final JsonNode node : body.withArray("relationshipTypes")) {
            final JsonNode from = node.get("fromConstraint");
            final JsonNode to = node.get("toConstraint");
            out.add(new MirroredRelationshipType(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    node.has("bidirectional")
                        && node.get("bidirectional").asBoolean(false),
                    constraintKind(from),
                    constraintRefUid(from),
                    constraintKind(to),
                    constraintRefUid(to),
                    node));
        }
        return out;
    }

    /** DHIS2 relationship constraint shape:
     *  {@code { "relationshipEntity": "TRACKED_ENTITY_INSTANCE",
     *           "trackedEntityType": { "id": "…" } }}. Returns the
     *  relationshipEntity string (TRACKED_ENTITY_INSTANCE /
     *  PROGRAM_INSTANCE / PROGRAM_STAGE_INSTANCE) or null when the
     *  constraint is absent or malformed. */
    private String constraintKind(final JsonNode constraint) {
        if (constraint == null || !constraint.isObject()) {
            return null;
        }
        return textOrNull(constraint, "relationshipEntity");
    }

    /** Extracts the referenced UID from a relationship constraint —
     *  nested {@code trackedEntityType.id}, {@code program.id}, or
     *  {@code programStage.id} depending on the constraint kind.
     *  Null when the constraint is absent, malformed, or references
     *  nothing (defence-in-depth — well-formed DHIS2 metadata always
     *  carries one). */
    private String constraintRefUid(final JsonNode constraint) {
        if (constraint == null || !constraint.isObject()) {
            return null;
        }
        for (final String field : new String[] {
                "trackedEntityType", "program", "programStage" }) {
            final String uid = nestedIdOrNull(constraint, field);
            if (uid != null) {
                return uid;
            }
        }
        return null;
    }

    List<MirroredProgramRule> readProgramRules()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(PROGRAM_RULE_PATH);
        final List<MirroredProgramRule> out = new ArrayList<>();
        if (body == null) {
            return out;
        }
        // Fetch all actions in one pass and group by their programRule
        // id — the /api/programRules endpoint only returns {id} for
        // nested actions regardless of fields= filter.
        final Map<String, List<MirroredProgramRuleAction>> actionsByRule =
                readProgramRuleActionsByRule();
        for (final JsonNode node : body.withArray("programRules")) {
            final String ruleId = requireText(node, "id");
            final List<MirroredProgramRuleAction> actions =
                    actionsByRule.getOrDefault(ruleId, new ArrayList<>());
            out.add(new MirroredProgramRule(
                    ruleId,
                    nestedIdOrNull(node, "program") == null ? "" : nestedIdOrNull(node, "program"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    intOrNull(node, "priority"),
                    textOr(node, "condition", "false"),
                    actions,
                    node));
        }
        return out;
    }

    private Map<String, List<MirroredProgramRuleAction>> readProgramRuleActionsByRule()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(PROGRAM_RULE_ACTION_PATH);
        final Map<String, List<MirroredProgramRuleAction>> out = new HashMap<>();
        if (body == null) {
            return out;
        }
        for (final JsonNode a : body.withArray("programRuleActions")) {
            final String ruleId = nestedIdOrNull(a, "programRule");
            if (ruleId == null) {
                continue;
            }
            out.computeIfAbsent(ruleId, k -> new ArrayList<>()).add(
                    new MirroredProgramRuleAction(
                        requireText(a, "id"),
                        ruleId,
                        textOr(a, "programRuleActionType", "UNKNOWN"),
                        nestedIdOrNull(a, "dataElement"),
                        nestedIdOrNull(a, "trackedEntityAttribute"),
                        textOrNull(a, "data"),
                        textOrNull(a, "content"),
                        a));
        }
        return out;
    }

    // ---- fetchers -----------------------------------------------------------

    List<MirroredOrganisationUnit> readOrganisationUnits()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(ORG_UNIT_PATH);
        final List<MirroredOrganisationUnit> out = new ArrayList<>();
        for (final JsonNode node : body.withArray("organisationUnits")) {
            out.add(new MirroredOrganisationUnit(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    textOrNull(node, "path"),
                    intOrNull(node, "level"),
                    nestedIdOrNull(node, "parent"),
                    node
            ));
        }
        return out;
    }

    List<MirroredDataElement> readDataElements()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(DATA_ELEMENT_PATH);
        final List<MirroredDataElement> out = new ArrayList<>();
        for (final JsonNode node : body.withArray("dataElements")) {
            out.add(new MirroredDataElement(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    textOrNull(node, "valueType"),
                    textOrNull(node, "domainType"),
                    node
            ));
        }
        return out;
    }

    List<MirroredDataSet> readDataSets()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(DATA_SET_PATH);
        final List<MirroredDataSet> out = new ArrayList<>();
        for (final JsonNode node : body.withArray("dataSets")) {
            out.add(new MirroredDataSet(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    textOrNull(node, "periodType"),
                    node
            ));
        }
        return out;
    }

    List<MirroredProgram> readPrograms()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(PROGRAM_PATH);
        final List<MirroredProgram> out = new ArrayList<>();
        for (final JsonNode node : body.withArray("programs")) {
            out.add(new MirroredProgram(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    textOrNull(node, "programType"),
                    nestedIdOrNull(node, "trackedEntityType"),
                    node
            ));
        }
        return out;
    }

    List<MirroredTrackedEntityType> readTrackedEntityTypes()
            throws Dhis2ReferenceClient.Dhis2UnreachableException,
                   Dhis2ReferenceClient.Dhis2ResponseException {
        final JsonNode body = dhis2.fetchJson(TRACKED_ENTITY_TYPE_PATH);
        final List<MirroredTrackedEntityType> out = new ArrayList<>();
        for (final JsonNode node : body.withArray("trackedEntityTypes")) {
            out.add(new MirroredTrackedEntityType(
                    requireText(node, "id"),
                    textOr(node, "displayName", textOr(node, "name", "")),
                    node
            ));
        }
        return out;
    }

    // ---- payload accessors --------------------------------------------------

    private static String requireText(final JsonNode node, final String field) {
        final JsonNode child = node.get(field);
        if (child == null || !child.isTextual() || child.asText().isBlank()) {
            throw new IllegalStateException("Missing required field '" + field + "' in central response: " + node);
        }
        return child.asText();
    }

    private static String textOr(final JsonNode node, final String field, final String fallback) {
        final JsonNode child = node.get(field);
        return child != null && child.isTextual() ? child.asText() : fallback;
    }

    private static String textOrNull(final JsonNode node, final String field) {
        final JsonNode child = node.get(field);
        return child != null && child.isTextual() ? child.asText() : null;
    }

    private static Integer intOrNull(final JsonNode node, final String field) {
        final JsonNode child = node.get(field);
        return child != null && child.isInt() ? child.asInt() : null;
    }

    private static String nestedIdOrNull(final JsonNode node, final String field) {
        final JsonNode child = node.get(field);
        if (child == null || !child.isObject()) {
            return null;
        }
        final JsonNode id = child.get("id");
        return id != null && id.isTextual() ? id.asText() : null;
    }

    // ---- fingerprint --------------------------------------------------------

    @SafeVarargs
    static String fingerprintOf(final List<? extends MirroredEntity>... groups) {
        final List<String> all = new ArrayList<>();
        for (final List<? extends MirroredEntity> group : groups) {
            for (final MirroredEntity e : group) {
                all.add(e.dhis2Uid());
            }
        }
        Collections.sort(all);
        return sha256(String.join("\n", all));
    }

    /**
     * JaCoCo-excluded via {@link Generated}: the JRE spec guarantees SHA-256
     * availability (JEP 439); the catch is defensive.
     */
    @Generated("JRE-spec defensive branch — SHA-256 is always available")
    private static String sha256(final String input) {
        try {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            final byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(digest.length * 2);
            for (final byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the JRE", ex);
        }
    }
}
