package demo.chess.api.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import demo.chess.api.service.ProgramFeatureService;
import demo.chess.api.service.RuntimeDiagnosticService;

class RuntimeDiagnosticControllerTest {
    private final ProgramFeatureService features = new ProgramFeatureService();
    private final RuntimeDiagnosticController controller =
            new RuntimeDiagnosticController(features, new RuntimeDiagnosticService(features));

    @AfterEach
    void cleanup() {
        System.clearProperty("debugMode");
    }

    @Test
    void isUnavailableOutsideDebugMode() {
        System.clearProperty("debugMode");
        assertEquals(HttpStatus.NOT_FOUND, controller.status().getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.clientEvent(
                new RuntimeDiagnosticController.ClientEvent("BROADCAST_POLL_START", "gameIndex=0"))
                .getStatusCode());
    }

    @Test
    void acceptsOnlyBoundedDiagnosticEventsInDebugMode() {
        System.setProperty("debugMode", "true");
        assertEquals(HttpStatus.NO_CONTENT, controller.clientEvent(
                new RuntimeDiagnosticController.ClientEvent("BROADCAST_POLL_START", "gameIndex=0"))
                .getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, controller.clientEvent(
                new RuntimeDiagnosticController.ClientEvent("OTHER", "ignored"))
                .getStatusCode());
    }

    @Test
    void showsLogLocationOnlyWhenDebugModeIsEnabled() {
        System.setProperty("debugMode", "true");
        var result = controller.status();
        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertTrue(((String) result.getBody().get("file")).endsWith("cat-runtime-diagnostics.tsv"));
    }
}
