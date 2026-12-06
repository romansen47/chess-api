package demo.chess.api.controller;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import demo.chess.api.service.BroadcastSourceService;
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

    public BroadcastController(BroadcastSourceService sources) {
        this.sources = sources;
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
