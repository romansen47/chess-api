package demo.chess.api.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import demo.chess.api.dto.UciGameDto;
import demo.chess.api.service.BroadcastSourceService;
import demo.chess.api.service.GameLifecycleService;
import demo.chess.api.service.UciGameService;

class BroadcastControllerTest {
    private final BroadcastSourceService source = mock(BroadcastSourceService.class);
    private final GameLifecycleService lifecycle = mock(GameLifecycleService.class);
    private final UciGameService games = mock(UciGameService.class);
    private final BroadcastController controller = new BroadcastController(source, lifecycle, games);

    @Test
    void refreshImportsWithoutSavingToTheDatabase() throws Exception {
        String pgn = """
                [Event "Live"]
                [White "White"]
                [Black "Black"]
                [Result "*"]

                1. e4 e5 *
                """;
        UciGameDto selected = new UciGameDto();
        when(games.importGame(pgn)).thenReturn(selected);
        var response = controller.selectGame(pgn, false);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(selected, response.getBody());
        verify(lifecycle).prepareForGameReplacement();
        verify(games).importGame(pgn);
    }

    @Test
    void incrementalRefreshDoesNotStopEngineRuntime() throws Exception {
        String pgn = """
                [White "White"]
                [Black "Black"]

                1. e4 e5 *
                """;
        controller.selectGame(pgn, true);
        verifyNoInteractions(lifecycle);
        verify(games).importGame(pgn);
    }

    @Test
    void rejectsMultiGamePayloadBeforeReplacingCurrentGame() {
        String pgn = """
                [Event "A"]

                1. e4 *

                [Event "B"]

                1. d4 *
                """;
        assertEquals(HttpStatus.BAD_REQUEST, controller.selectGame(pgn, false).getStatusCode());
        verifyNoInteractions(lifecycle, games);
    }

    @Test
    void emptyUpcomingRoundExplainsWhyNoGameCanBeImported() {
        String pgn = """
                [Event "Upcoming tournament"]
                [White "White"]
                [Black "Black"]
                [Result "*"]

                *
                """;
        var response = controller.selectGame(pgn, false);
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("This broadcast game has no moves yet. Choose a round that has started.",
                response.getBody());
        verifyNoInteractions(lifecycle, games);
    }

    @Test
    void propagatesLichessRateLimits() throws Exception {
        when(source.fetch("https://lichess.org/broadcast/a/b/Ab12Cd34"))
                .thenThrow(new BroadcastSourceService.BroadcastFetchException(429, "Rate limited"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                controller.pgn("https://lichess.org/broadcast/a/b/Ab12Cd34").getStatusCode());
    }
}
