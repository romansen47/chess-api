package demo.chess.api.controller;

import demo.chess.api.service.LichessBroadcastCatalogService;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/broadcast/catalog")
public final class LichessBroadcastCatalogController {
    private final LichessBroadcastCatalogService catalog;

    public LichessBroadcastCatalogController(LichessBroadcastCatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    public ResponseEntity<List<LichessBroadcastCatalogService.Broadcast>> list()
            throws InterruptedException {
        try {
            return ResponseEntity.ok(catalog.discover());
        } catch (IOException error) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }
    }
}
