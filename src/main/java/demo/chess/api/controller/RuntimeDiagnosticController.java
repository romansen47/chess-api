package demo.chess.api.controller;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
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
                "lastSample", diagnostics.lastSample()));
    }
}
