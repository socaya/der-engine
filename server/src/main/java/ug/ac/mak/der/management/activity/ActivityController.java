package ug.ac.mak.der.management.activity;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Recent-activity feed and detail lookup for DC-04 "Recent work".
 * Surfaces clinical data capture, workflow runs, tracker events, and
 * security/account actions authored by the authenticated operator.
 */
@RestController
@RequestMapping(path = "/edge-api/v1/activity", produces = MediaType.APPLICATION_JSON_VALUE)
public class ActivityController {

    private final ActivityService activity;

    public ActivityController(final ActivityService activity) {
        this.activity = activity;
    }

    @GetMapping("/recent")
    public ResponseEntity<RecentActivityResponse> recent(
            final Authentication authentication,
            @RequestParam(name = "limit", defaultValue = "20") final int limit) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final List<Entry> entries = activity.recentForUser(principal.userId(), limit).stream()
                .map(Entry::of)
                .toList();
        return ResponseEntity.ok(new RecentActivityResponse(entries));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ActivityDetailResponse> detail(
            final Authentication authentication,
            @PathVariable("id") final String id) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final boolean isAdmin = principal.user().roles().contains(EdgeRole.ADMIN);
        return activity.findDetailForUser(principal.userId(), isAdmin, id)
                .map(e -> ResponseEntity.ok(new ActivityDetailResponse(Entry.of(e))))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    public record RecentActivityResponse(@JsonProperty("entries") List<Entry> entries) { }

    public record ActivityDetailResponse(@JsonProperty("entry") Entry entry) { }

    public record Entry(
            @JsonProperty("id") String id,
            @JsonProperty("auditId") long auditId,
            @JsonProperty("source") String source,
            @JsonProperty("category") String category,
            @JsonProperty("eventType") String eventType,
            @JsonProperty("title") String title,
            @JsonProperty("summary") String summary,
            @JsonProperty("targetRef") String targetRef,
            @JsonProperty("outcome") String outcome,
            @JsonProperty("observedAt") String observedAt,
            @JsonProperty("details") Map<String, Object> details
    ) {
        static Entry of(final ActivityService.ActivityEntry e) {
            return new Entry(
                    e.id(),
                    e.auditId(),
                    e.source(),
                    e.category(),
                    e.eventType(),
                    e.title(),
                    e.summary(),
                    e.targetRef(),
                    e.outcome(),
                    e.observedAt().toString(),
                    e.details());
        }
    }
}
