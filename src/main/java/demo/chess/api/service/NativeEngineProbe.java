package demo.chess.api.service;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import demo.chess.api.engine.NativeEngineAvailabilityReason;
import demo.chess.definitions.ChessStartingPosition;
import demo.chess.definitions.engines.UciEngineConfig;
import demo.chess.definitions.engines.UciEngineDefinition;
import demo.chess.definitions.engines.UciEngineInspector;

/**
 * Performs operating-system, UCI-health and variant-capability checks for one
 * native engine executable.
 *
 * <p>This component intentionally knows nothing about engine roles, profile
 * priorities, browser fallbacks or game-analysis policy. The application uses
 * Chess960 UCI semantics for every Scharnagl position, including 518, so a
 * usable executable must advertise {@code UCI_Chess960} in addition to
 * completing the UCI handshake.</p>
 */
final class NativeEngineProbe {

    /** Returns a stable cache key for an engine path where possible. */
    String key(String enginePath) {
        try {
            return Path.of(enginePath).toAbsolutePath().normalize().toString();
        } catch (InvalidPathException | NullPointerException e) {
            return enginePath;
        }
    }

    /** Checks one engine for availability under the unified Chess960 protocol. */
    NativeEngineAvailabilityReason probe(UciEngineConfig config) {
        return probe(config, ChessStartingPosition.STANDARD);
    }

    /**
     * Checks file existence, executability, a real UCI handshake and
     * advertised Chess960 support.
     *
     * @param config native UCI configuration
     * @param startingPosition selected game starting position
     * @return availability reason
     */
    NativeEngineAvailabilityReason probe(
            UciEngineConfig config,
            ChessStartingPosition startingPosition) {
        if (config == null || config.getEngine() == null || config.getEngine().isBlank()) {
            return NativeEngineAvailabilityReason.EXECUTABLE_NOT_FOUND;
        }

        Path executable;
        try {
            executable = Path.of(config.getEngine()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return NativeEngineAvailabilityReason.EXECUTABLE_NOT_FOUND;
        }
        if (!Files.isRegularFile(executable)) return NativeEngineAvailabilityReason.EXECUTABLE_NOT_FOUND;
        if (!Files.isExecutable(executable)) return NativeEngineAvailabilityReason.NOT_EXECUTABLE;
        long startedAt = System.nanoTime();
        RuntimeDiagnosticService.event("ENGINE_PROBE_START", "engine=" + executable.getFileName());
        try {
            UciEngineDefinition definition = UciEngineInspector.inspect(executable.toString());
            RuntimeDiagnosticService.event("ENGINE_PROBE_END", "engine=" + executable.getFileName()
                    + " elapsedMs=" + (System.nanoTime() - startedAt) / 1_000_000L
                    + " chess960=" + definition.supportsChess960());
            if (!definition.supportsChess960()) {
                return NativeEngineAvailabilityReason.CHESS960_UNSUPPORTED;
            }
            return NativeEngineAvailabilityReason.AVAILABLE;
        } catch (Exception e) {
            RuntimeDiagnosticService.event("ENGINE_PROBE_ERROR", "engine=" + executable.getFileName()
                    + " elapsedMs=" + (System.nanoTime() - startedAt) / 1_000_000L
                    + " reason=" + e.getClass().getSimpleName());
            return NativeEngineAvailabilityReason.UCI_UNRESPONSIVE;
        }
    }
}
