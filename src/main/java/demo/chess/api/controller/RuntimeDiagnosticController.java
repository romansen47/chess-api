package demo.chess.api.controller;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import demo.chess.api.service.ProgramFeatureService;
import demo.chess.api.service.RuntimeDiagnosticService;

/** Debug-only view of the disk-backed diagnostic sampler. */
@RestController
@RequestMapping("/api/program/diagnostics")
public final class RuntimeDiagnosticController {
    private final ProgramFeatureService features;
    private final RuntimeDiagnosticService diagnostics;

    public RuntimeDiagnosticController(
            ProgramFeatureService features,
            RuntimeDiagnosticService diagnostics) {
        this.features = features;
        this.diagnostics = diagnostics;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> status() {
        if (!features.isDebugModeEnabled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return ResponseEntity.ok(Map.of(
                "file", diagnostics.filePath(),
                "lastSampleEpochMillis", diagnostics.lastSampleEpochMillis(),
                "lastSample", diagnostics.lastSample(),
                "recentEvents", diagnostics.recentEvents()));
    }
    @PostMapping("/event")
    public ResponseEntity<Void> clientEvent(@RequestBody ClientEvent event) {
        if (!features.isDebugModeEnabled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        if (event == null || event.kind() == null
                || !event.kind().matches("(BROADCAST|EVALUATION)_[A-Z0-9_]{2,64}")) {
            return ResponseEntity.badRequest().build();
        }
        // Client breadcrumbs carry only counts, durations and stage names;
        // never allow PGNs, credentials or URLs into the diagnostics journal.
        String detail = event.detail() == null ? "" : event.detail();
        detail = detail.replaceAll("[^A-Za-z0-9_= .:-]", "_");
        if (detail.length() > 300) detail = detail.substring(0, 300);
        RuntimeDiagnosticService.event("BROWSER_" + event.kind(), detail);
        return ResponseEntity.noContent().build();
    }

    public record ClientEvent(String kind, String detail) {}
}
