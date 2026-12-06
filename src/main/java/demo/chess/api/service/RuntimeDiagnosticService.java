package demo.chess.api.service;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.stereotype.Service;

import demo.chess.definitions.engines.management.UciEngineProcessManager;

/**
 * Low-overhead, crash-survivable diagnostic journal. Only runs with -DdebugMode.
 * Each sample is flushed to disk so the final lines remain available when the
 * HTTP server stops answering. A machine-wide hard freeze still requires an
 * external OS monitor (see README).
 */
@Service
public final class RuntimeDiagnosticService {
    private static volatile RuntimeDiagnosticService active;
    private static final long SAMPLE_PERIOD_SECONDS = 2L;
    private static final int MAX_ENGINE_DETAILS = 12;
    private static final int MAX_RECENT_EVENTS = 60;

    private final ProgramFeatureService features;
    private final ScheduledExecutorService sampler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "cat-diagnostic-sampler");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicLong lastSampleEpochMillis = new AtomicLong();
    private final Path path;
    private final Object fileLock = new Object();
    private final Deque<String> recentEvents = new ArrayDeque<>();
    private volatile String lastSample = "";

    public RuntimeDiagnosticService(ProgramFeatureService features) {
        this.features = features;
        this.path = Path.of(System.getProperty("cat.diagnostics.path",
                "logs/cat-runtime-diagnostics.tsv")).toAbsolutePath().normalize();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!features.isDebugModeEnabled()) return;
        try {
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);
            append("START", "pid=" + ProcessHandle.current().pid()
                    + " java=" + System.getProperty("java.version"));
        } catch (IOException e) {
            System.err.println("[CAT diagnostics] Cannot initialize " + path + ": " + e);
            return;
        }
        active = this;
        sampler.scheduleWithFixedDelay(this::safeSample, 0, SAMPLE_PERIOD_SECONDS, TimeUnit.SECONDS);
        System.out.println("[CAT diagnostics] Writing to " + path);
    }

    /** Records a lifecycle event without retaining PGNs, credentials or URLs. */
    public static void event(String kind, String detail) {
        RuntimeDiagnosticService service = active;
        if (service != null) {
            service.record(kind, detail);
        }
    }

    public String filePath() {
        return features.isDebugModeEnabled() ? path.toString() : "";
    }

    public List<String> recentEvents() {
        synchronized (fileLock) {
            return List.copyOf(recentEvents);
        }
    }

    public String lastSample() {
        return features.isDebugModeEnabled() ? lastSample : "";
    }

    public long lastSampleEpochMillis() {
        return lastSampleEpochMillis.get();
    }

    private void safeSample() {
        try {
            String sample = snapshot();
            lastSample = sample;
            lastSampleEpochMillis.set(System.currentTimeMillis());
            record("SAMPLE", sample);
        } catch (Throwable error) {
            record("SAMPLER_ERROR", error.getClass().getSimpleName());
        }
    }

    private String snapshot() {
        Runtime runtime = Runtime.getRuntime();
        long mb = 1024L * 1024L;
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        var operatingSystem = ManagementFactory.getOperatingSystemMXBean();
        double processCpu = -1;
        long totalMemoryMb = -1;
        long freeMemoryMb = -1;
        if (operatingSystem instanceof com.sun.management.OperatingSystemMXBean os) {
            processCpu = os.getProcessCpuLoad();
            totalMemoryMb = os.getTotalMemorySize() / mb;
            freeMemoryMb = os.getFreeMemorySize() / mb;
        }
        List<ProcessHandle> children = ProcessHandle.current().descendants()
                .filter(ProcessHandle::isAlive).limit(256).toList();
        List<String> engines = new ArrayList<>();
        long childCpuMillis = 0;
        int engineCount = 0;
        for (ProcessHandle child : children) {
            String command = child.info().command().orElse("");
            String name = Path.of(command.isBlank() ? "unknown" : command).getFileName().toString();
            if (!name.toLowerCase(Locale.ROOT).matches(".*(stockfish|lc0|plenty|berserk|leela).*")) continue;
            engineCount++;
            long cpu = child.info().totalCpuDuration().map(java.time.Duration::toMillis).orElse(-1L);
            if (cpu >= 0) childCpuMillis += cpu;
            if (engines.size() < MAX_ENGINE_DETAILS) {
                engines.add(name.replaceAll("[\\t\\r\\n]", "_") + ":" + child.pid() + ":" + cpu);
            }
        }
        long registered = UciEngineProcessManager.list().stream()
                .filter(info -> info.processAlive()).count();
        return "heapUsedMB=" + (runtime.totalMemory() - runtime.freeMemory()) / mb
                + " heapCommittedMB=" + runtime.totalMemory() / mb
                + " heapMaxMB=" + runtime.maxMemory() / mb
                + " systemFreeMB=" + freeMemoryMb
                + " systemTotalMB=" + totalMemoryMb
                + " jvmCpuPercent=" + (processCpu < 0 ? -1 : Math.round(processCpu * 100))
                + " threads=" + threads.getThreadCount()
                + " systemLoad=" + operatingSystem.getSystemLoadAverage()
                + " childProcesses=" + children.size()
                + " detectedEngines=" + engineCount
                + " managedEngines=" + registered
                + " childEngineCpuMillisCumulative=" + childCpuMillis
                + " engines=" + String.join(",", engines);
    }

    private void record(String kind, String detail) {
        try {
            append(kind, detail);
        } catch (IOException error) {
            System.err.println("[CAT diagnostics] Write failed: " + error);
        }
    }

    private void append(String kind, String detail) throws IOException {
        String line = Instant.now() + "\t" + kind + "\t"
                + detail.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ') + "\n";
        synchronized (fileLock) {
            Files.writeString(path, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (!"SAMPLE".equals(kind)) {
                recentEvents.addLast(line.stripTrailing());
                while (recentEvents.size() > MAX_RECENT_EVENTS) recentEvents.removeFirst();
            }
        }
    }
}
