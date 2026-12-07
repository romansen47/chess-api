package demo.chess.api.controller;

import java.io.IOException;
import java.io.StringReader;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import demo.chess.api.service.BroadcastSourceService;
import demo.chess.api.service.GameLifecycleService;
import demo.chess.api.service.RuntimeDiagnosticService;
import demo.chess.api.service.UciGameService;
import demo.chess.definitions.engines.impl.NoMoveFoundException;
import demo.chess.load.SinglePgnGameReader;
import demo.chess.api.service.BroadcastSourceService.BroadcastFetchException;

/**
 * Read-only PGN source endpoint for the local broadcast viewer.
 *
 * <p>Unlike normal PGN import, downloading a broadcast does not alter the
 * currently selected game or write to the chess database.</p>
 */
@RestController
@RequestMapping("/api/broadcast")
public class BroadcastController {
    private final BroadcastSourceService sources;
    private final GameLifecycleService lifecycle;
    private final UciGameService games;
    private final SinglePgnGameReader singleGameReader = new SinglePgnGameReader();

    public BroadcastController(BroadcastSourceService sources, GameLifecycleService lifecycle, UciGameService games) {
        this.sources = sources;
        this.lifecycle = lifecycle;
        this.games = games;
    }

    /**
     * Selects exactly one game from the downloaded PGN without importing a
     * new database record on every broadcast refresh.
     */
    @PostMapping(value = "/game", consumes = MediaType.TEXT_PLAIN_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> selectGame(@RequestBody String pgn,
            @RequestParam(name = "refresh", defaultValue = "false") boolean refresh) {
        long startedAt = System.nanoTime();
        RuntimeDiagnosticService.event("BROADCAST_IMPORT_START", "refresh=" + refresh + " bytes=" + pgn.length());
        try {
            SinglePgnGameReader.Result probe = singleGameReader.read(new StringReader(pgn));
            if (probe.gameCount() == 0) {
                return ResponseEntity.badRequest().body("This broadcast game has no moves yet. Choose a round that has started.");
            }
            if (probe.gameCount() > 1) {
                return ResponseEntity.badRequest().body("Select exactly one complete PGN game.");
            }
            if (!refresh) lifecycle.prepareForGameReplacement();
            var selected = games.importGame(probe.content());
            RuntimeDiagnosticService.event("BROADCAST_IMPORT_OK",
                    "refresh=" + refresh + " elapsedMs=" + (System.nanoTime() - startedAt) / 1_000_000L);
            return ResponseEntity.ok(selected);
        } catch (IllegalArgumentException | NoMoveFoundException exception) {
            RuntimeDiagnosticService.event("BROADCAST_IMPORT_ERROR", exception.getClass().getSimpleName());
            return ResponseEntity.badRequest().body(exception.getMessage());
        } catch (IllegalStateException exception) {
            RuntimeDiagnosticService.event("BROADCAST_IMPORT_ERROR", exception.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(exception.getMessage());
        } catch (IOException exception) {
            RuntimeDiagnosticService.event("BROADCAST_IMPORT_ERROR", exception.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Could not import broadcast game.");
        }
    }

    @GetMapping(value = "/pgn", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> pgn(@RequestParam String url) {
        try {
            return ResponseEntity.ok().body(sources.fetch(url));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(exception.getMessage());
        } catch (BroadcastFetchException exception) {
            HttpStatus status = exception.httpStatus() == 429 ? HttpStatus.TOO_MANY_REQUESTS
                    : exception.httpStatus() == 401 || exception.httpStatus() == 403 ? HttpStatus.BAD_GATEWAY
                    : HttpStatus.BAD_GATEWAY;
            return ResponseEntity.status(status).body(exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Broadcast download interrupted.");
        } catch (IOException exception) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("Broadcast download failed: " + exception.getMessage());
        }
    }
}
