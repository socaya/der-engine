package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;

/**
 * Shared organisation-unit tree expansion helper for DHIS2 2.41–2.44 emulator
 * endpoints ({@code orgUnitMode} / {@code ouMode} = {@code SELECTED},
 * {@code CHILDREN}, {@code DESCENDANTS}, {@code ACCESSIBLE}, {@code CAPTURE},
 * {@code ALL}; and {@code children=true} on {@code GET /api/dataValueSets}).
 */
final class OrgUnitTreeHelper {

    private OrgUnitTreeHelper() { }

    /** Split one or more comma/semicolon-separated org-unit params into a clean ordered list. */
    static List<String> parseOrgUnits(final String... rawParams) {
        final Set<String> out = new LinkedHashSet<>();
        if (rawParams != null) {
            for (final String raw : rawParams) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                for (final String part : raw.split("[,;]")) {
                    final String trimmed = part.trim();
                    if (!trimmed.isEmpty()) {
                        out.add(trimmed);
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * Expand seed org-unit UIDs according to DHIS2 {@code orgUnitMode} / {@code ouMode}.
     *
     * <p>Returns an empty list when the caller requested {@code ALL} / {@code ACCESSIBLE}
     * / {@code CAPTURE} with no seed and no binding (meaning "unrestricted on edge").</p>
     */
    static List<String> expand(final JdbcTemplate jdbc,
                               final List<String> seeds,
                               final String orgUnitMode,
                               final OrgUnitBindingService bindingService) {
        final String mode = (orgUnitMode == null || orgUnitMode.isBlank())
                ? "SELECTED"
                : orgUnitMode.trim().toUpperCase(Locale.ROOT);
        final Set<String> resolved = new LinkedHashSet<>();
        if (seeds != null) {
            for (final String s : seeds) {
                if (s != null && !s.isBlank()) {
                    resolved.add(s.trim());
                }
            }
        }
        if ("ALL".equals(mode) && resolved.isEmpty()) {
            return List.of();
        }
        if (("ACCESSIBLE".equals(mode) || "CAPTURE".equals(mode)) && resolved.isEmpty()) {
            final EdgeOrgUnitBinding b = bindingService == null ? null : bindingService.current();
            if (b != null && b.isBound() && b.orgUnitId() != null) {
                resolved.add(b.orgUnitId());
            } else {
                return List.of();
            }
        }
        if (resolved.isEmpty() || jdbc == null) {
            return new ArrayList<>(resolved);
        }
        if ("SELECTED".equals(mode)) {
            return new ArrayList<>(resolved);
        }
        final Set<String> expanded = new LinkedHashSet<>(resolved);
        if ("CHILDREN".equals(mode)) {
            for (final String parent : resolved) {
                try {
                    final List<String> children = jdbc.queryForList(
                            "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                                    + "WHERE parent_uid = ?",
                            String.class, parent);
                    expanded.addAll(children);
                } catch (final DataAccessException ignored) {
                    // Fallback to seed when mirror table is unavailable in tests.
                }
            }
            return new ArrayList<>(expanded);
        }
        // DESCENDANTS / ACCESSIBLE / CAPTURE: expand full subtree via OU path.
        for (final String root : resolved) {
            try {
                final String path = jdbc.queryForObject(
                        "SELECT path FROM der.metadata_organisation_unit WHERE dhis2_uid = ?",
                        String.class, root);
                if (path != null && !path.isBlank()) {
                    final List<String> desc = jdbc.queryForList(
                            "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                                    + "WHERE path = ? OR path LIKE ?",
                            String.class, path, path + "/%");
                    expanded.addAll(desc);
                }
            } catch (final DataAccessException ignored) {
                // Seed UID may not be mirrored or JdbcTemplate is mocked.
            }
        }
        return new ArrayList<>(expanded);
    }
}
