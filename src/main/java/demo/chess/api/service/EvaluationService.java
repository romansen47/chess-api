package demo.chess.api.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import demo.chess.api.dto.EngineEvaluationDto;
import demo.chess.api.dto.EngineLineDto;
import demo.chess.api.engine.NativeEngineRole;
import demo.chess.api.exception.NativeEngineUnavailableException;
import demo.chess.definitions.engines.EngineLine;
import demo.chess.definitions.engines.UciEngineConfig;
import demo.chess.definitions.engines.UciPositionKey;
import demo.chess.definitions.engines.EvaluationEngine;
import demo.chess.definitions.engines.impl.EvaluationUciEngine;
import demo.chess.game.Game;
import demo.chess.game.impl.Simulation;

@Service
public class EvaluationService {

    private static final Log logger = LogFactory.getLog(EvaluationService.class);

    private final GameService gameService;
    private final UciGameService uciGameService;
    private final EngineRuntimeSelectionService engineRuntimeSelectionService;
    private final LiveEvaluationStreamService liveEvaluationStreamService;
    private final EngineLineDisplayService engineLineDisplayService;
    private final ExecutorService liveEvaluationPushExecutor;

    private EvaluationEngine evaluationEngine;
    private String currentEvaluationEnginePath;
    private long lastSeenSettingsVersion = -1L;

    /**
     * Creates a new EvaluationService instance.
     * @param gameService the game service
     * @param engineRuntimeSelectionService runtime engine profile selections
     * @param liveEvaluationStreamService SSE stream publisher
     * @param engineLineDisplayService canonical engine-line display converter
     */
    public EvaluationService(
            GameService gameService,
            UciGameService uciGameService,
            EngineRuntimeSelectionService engineRuntimeSelectionService,
            LiveEvaluationStreamService liveEvaluationStreamService,
            EngineLineDisplayService engineLineDisplayService) {
        this.gameService = gameService;
        this.uciGameService = uciGameService;
        this.engineRuntimeSelectionService = engineRuntimeSelectionService;
        this.liveEvaluationStreamService = liveEvaluationStreamService;
        this.engineLineDisplayService = engineLineDisplayService;
        this.currentEvaluationEnginePath = null;
        this.evaluationEngine = null;
        this.liveEvaluationPushExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "live-evaluation-sse-publisher");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Returns the evaluation.
     * @return the evaluation
     */
    public synchronized EngineEvaluationDto getEvaluation() {
        Game game = evaluationGameSnapshot();
        UciEngineConfig engineConfig = engineRuntimeSelectionService.requireEvaluationConfig();
        EvaluationEngine engine = getEvaluationEngine(engineConfig.getEngine());
        long settingsVersion = engineRuntimeSelectionService.getEvaluationVersion();

        logger.debug("Requesting best lines from engine (single snapshot)...");

        if (settingsVersion != lastSeenSettingsVersion) {
            engine.clearCachedLines();
            lastSeenSettingsVersion = settingsVersion;
        }

        List<EngineLine> bestLines;
        try {
            bestLines = engine.getBestLines(game, engineConfig);
        } catch (Exception e) {
            logger.error("Engine error while getting best lines: " + e.getMessage());
            e.printStackTrace();
            return new EngineEvaluationDto(0.0, 0.5, List.of());
        }

        int size = bestLines == null ? -1 : bestLines.size();
        logger.debug("Engine returned lines size=" + size);

        if (bestLines == null || bestLines.isEmpty()) {
            return new EngineEvaluationDto(0.0, 0.5, List.of());
        }

        return toEvaluationDto(
                game,
                bestLines,
                engineConfig.getEngineName());
    }


    /**
     * Resets the for new game.
     */
    public synchronized void resetForNewGame() {
        logger.info("Resetting evaluation engine for new game");
        closeEvaluationEngine(evaluationEngine);
        evaluationEngine = null;
        currentEvaluationEnginePath = null;
        lastSeenSettingsVersion = -1L;
    }

    /**
     * Stops the live evaluation.
     */
    public synchronized void stopLiveEvaluation() {
        logger.info("Stopping live evaluation engine");
        closeEvaluationEngine(evaluationEngine);
        evaluationEngine = null;
        lastSeenSettingsVersion = -1L;
    }

    private void handleEvaluationUpdate(UciPositionKey positionKey, List<EngineLine> lines) {
        if (lines == null || lines.isEmpty() || !liveEvaluationStreamService.hasSubscribers()) {
            return;
        }

        EngineLine principalLine = lines.get(0);
        int depth = principalLine.getDepth();
        if (!shouldPushDepth(depth)) {
            return;
        }

        double evaluation = principalLine.getEvaluation();
        liveEvaluationPushExecutor.execute(
                () -> publishBarSnapshot(positionKey, evaluation, depth));
    }

    /** Always evaluate the selected game; a broadcast is not the live GameService game. */
    private Game evaluationGameSnapshot() {
        return uciGameService.hasImportedGame()
                ? uciGameService.getSelectedEvaluationGameSnapshot()
                : gameService.getCurrentGame();
    }

    private boolean shouldPushDepth(int depth) {
        return depth == 5 || depth == 10 || depth >= 15;
    }

    private void publishBarSnapshot(UciPositionKey positionKey, double evaluation, int depth) {
        try {
            Game currentGame = evaluationGameSnapshot();
            if (!positionKey.equals(UciPositionKey.from(currentGame))) {
                return;
            }

            liveEvaluationStreamService.publish(
                    evaluation,
                    EvaluationBarMapper.toBar(evaluation),
                    depth);
        } catch (Exception e) {
            logger.debug("Could not publish live evaluation bar SSE snapshot: " + e.getMessage());
        }
    }

    /**
     * Converts one normal polled engine-line snapshot into the frontend DTO.
     * Chess notation is delegated to {@link EngineLineDisplayService}.
     */
    private EngineEvaluationDto toEvaluationDto(
            Game game,
            List<EngineLine> bestLines,
            String engineName) {
        double eval = bestLines.get(0).getEvaluation();
        double bar = EvaluationBarMapper.toBar(eval);

        List<EngineLineDto> lines = new ArrayList<>();
        for (EngineLine line : bestLines) {
            try {
                Game displayGame = Simulation.forkDummyFrom(game.getMoveList());
                lines.add(engineLineDisplayService.toDto(displayGame, line));
            } catch (Exception ex) {
                logger.error("Engine-line display conversion failed, fallback to UCI: " + ex.getMessage());
                double roundedEval = Math.round(line.getEvaluation() * 100.0) / 100.0;
                lines.add(new EngineLineDto(
                        roundedEval,
                        line.getDepth(),
                        line.getMateDistance(),
                        line.getMoves()));
            }
        }

        EngineEvaluationDto result = new EngineEvaluationDto(eval, bar, lines);
        result.setEngineName(engineName);
        return result;
    }

    private synchronized EvaluationEngine getEvaluationEngine(String configuredPath) {
        if (evaluationEngine == null || !configuredPath.equals(currentEvaluationEnginePath)) {
            EvaluationEngine replacement = createEvaluationEngine(configuredPath);
            EvaluationEngine previous = evaluationEngine;

            evaluationEngine = replacement;
            currentEvaluationEnginePath = configuredPath;
            lastSeenSettingsVersion = -1L;

            closeEvaluationEngine(previous);
        }
        return evaluationEngine;
    }

    private EvaluationEngine createEvaluationEngine(String enginePath) {
        logger.info("Initializing evaluation engine at path: " + enginePath);
        try {
            EvaluationUciEngine engine = new EvaluationUciEngine(enginePath);
            engine.setManagementLabel("evaluation");
            engine.setEvaluationUpdateListener(this::handleEvaluationUpdate);
            return engine;
        } catch (Exception e) {
            logger.error("Could not start evaluation engine: " + e.getMessage());
            throw NativeEngineUnavailableException.startFailure(
                    NativeEngineRole.EVALUATION,
                    e);
        }
    }

    private void closeEvaluationEngine(EvaluationEngine engine) {
        if (engine == null) {
            return;
        }
        try {
            engine.stopEvaluation();
        } catch (Exception e) {
            logger.warn("Could not stop old evaluation engine: " + e.getMessage());
        }
        try {
            engine.close();
        } catch (Exception e) {
            logger.warn("Could not close old evaluation engine: " + e.getMessage());
        }
    }

}
