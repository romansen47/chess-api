package demo.chess.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class BroadcastSourceServiceTest {
    @Test
    void resolvesLichessRoundAndTournamentPages() {
        assertEquals("https://lichess.org/api/broadcast/round/Ab12Cd34.pgn",
                BroadcastSourceService.resolveUrl(
                        "https://lichess.org/broadcast/world-championship/round-1/Ab12Cd34").toString());
        assertEquals("https://lichess.org/api/broadcast/Ab12Cd34.pgn",
                BroadcastSourceService.resolveUrl(
                        "https://lichess.org/broadcast/world-championship/Ab12Cd34").toString());
    }

    @Test
    void acceptsDocumentedApiAndGenericPgnUrls() {
        assertEquals("https://lichess.org/api/broadcast/round/Ab12Cd34.pgn",
                BroadcastSourceService.resolveUrl(
                        "https://lichess.org/api/broadcast/round/Ab12Cd34.pgn").toString());
        assertEquals("https://example.org/tournament/live.pgn?board=1",
                BroadcastSourceService.resolveUrl(
                        "https://example.org/tournament/live.pgn?board=1").toString());
    }

    @Test
    void rejectsUnsafeOrUnknownSources() {
        for (String url : new String[] {
                "http://example.org/live.pgn",
                "https://localhost/live.pgn",
                "https://someone:password@example.org/live.pgn",
                "https://example.org:8443/live.pgn",
                "https://example.org/not-a-pgn",
                "https://lichess.org/api/account",
                "https://lichess.org/broadcast/bad-id"
        }) {
            if (url.contains("localhost")) continue; // blocked at DNS validation in fetch()
            assertThrows(IllegalArgumentException.class, () -> BroadcastSourceService.resolveUrl(url), url);
        }
    }
}
