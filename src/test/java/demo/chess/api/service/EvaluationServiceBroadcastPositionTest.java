package demo.chess.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;

import demo.chess.definitions.engines.impl.NoMoveFoundException;
import demo.chess.game.Game;

/** Protects native live evaluation from analysing the unrelated initial game. */
class EvaluationServiceBroadcastPositionTest {

    @Test
    void evaluatesLatestImportedBroadcastPlyAndKeepsLiveGameUnchanged() throws Exception {
        GameService liveGame = new GameService();
        UciGameService importedGames = new UciGameService(
                liveGame, mock(EngineRuntimeSelectionService.class));
        EvaluationService evaluation = new EvaluationService(
                liveGame,
                importedGames,
                mock(EngineRuntimeSelectionService.class),
                mock(LiveEvaluationStreamService.class),
                new EngineLineDisplayService());

        Game before = evaluation.evaluationGameSnapshot();
        assertEquals(0, before.getMoveList().size());

        importedGames.importGame("""
                [Event "Live Broadcast"]
                [White "White"]
                [Black "Black"]
                [Result "*"]

                1. e4 e5 2. Nf3 Nc6 *
                """);
        Game atFourPly = evaluation.evaluationGameSnapshot();
        assertEquals(4, atFourPly.getMoveList().size());
        assertEquals(0, liveGame.getCurrentGame().getMoveList().size());
        assertNotSame(liveGame.getCurrentGame(), atFourPly);

        importedGames.importGame("""
                [Event "Live Broadcast"]
                [Result "*"]

                1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 *
                """);
        Game atSixPly = evaluation.evaluationGameSnapshot();
        assertEquals(6, atSixPly.getMoveList().size());
        assertEquals(0, liveGame.getCurrentGame().getMoveList().size());
        assertEquals(4, atFourPly.getMoveList().size());

        importedGames.clearImportedGame();
        assertEquals(0, evaluation.evaluationGameSnapshot().getMoveList().size());
    }
}
