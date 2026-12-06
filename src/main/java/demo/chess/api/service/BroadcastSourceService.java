package demo.chess.api.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Downloads a bounded public PGN without exposing a general-purpose URL proxy.
 *
 * <p>Only HTTPS on port 443 is accepted. Redirects, credentials in URLs and
 * non-public DNS addresses are rejected. Lichess broadcast page URLs are
 * converted to the documented PGN endpoints. Network access is synchronous
 * only for the lifetime of an explicit request; CAT does not poll remotely
 * while no viewer is connected.</p>
 */
@Service
public class BroadcastSourceService {
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9]{8}");
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient client;
    private final String lichessToken;

    @Autowired
    public BroadcastSourceService(@Value("${cat.broadcast.lichess-token:${CAT_BROADCAST_LICHESS_TOKEN:}}") String lichessToken) {
        this(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build(), lichessToken);
    }

    BroadcastSourceService(HttpClient client, String lichessToken) {
        this.client = client;
        this.lichessToken = lichessToken == null ? "" : lichessToken.strip();
    }

    /** Resolves both official Lichess broadcast pages and direct public PGN URLs. */
    public static URI resolveUrl(String input) {
        if (input == null || input.isBlank()) throw new IllegalArgumentException("Broadcast URL is required.");
        final URI uri;
        try {
            uri = new URI(input.strip());
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("Invalid broadcast URL.", exception);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null
                || uri.getPort() != -1 && uri.getPort() != 443
                || uri.getHost() == null) {
            throw new IllegalArgumentException("Only public HTTPS URLs without credentials are supported.");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (!host.equals("lichess.org") && !host.equals("www.lichess.org")) {
            if (uri.getRawPath() == null || !uri.getRawPath().toLowerCase(Locale.ROOT).endsWith(".pgn")) {
                throw new IllegalArgumentException("Custom broadcast sources must be HTTPS PGN URLs.");
            }
            return uri;
        }
        String[] parts = uri.getPath().split("/");
        if (parts.length >= 3 && parts[1].equals("broadcast")) {
            String id = parts[parts.length - 1];
            if (!ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid Lichess broadcast ID.");
            boolean round = parts.length >= 5;
            return URI.create("https://lichess.org/api/broadcast/"
                    + (round ? "round/" : "") + id + ".pgn");
        }
        if (parts.length >= 4 && parts[1].equals("api") && parts[2].equals("broadcast")
                && uri.getRawQuery() == null) {
            // Permit only the documented download URLs, not arbitrary API routes.
            String path = uri.getPath();
            if (path.matches("/api/broadcast/(round/)?[a-zA-Z0-9]{8}\\.pgn")) {
                return URI.create("https://lichess.org" + path);
            }
        }
        throw new IllegalArgumentException("Use a Lichess broadcast page or PGN download URL.");
    }

    /** Fetches the source once; callers control the polling rate. */
    public String fetch(String sourceUrl) throws IOException, InterruptedException {
        URI uri = resolveUrl(sourceUrl);
        validatePublicHost(uri.getHost());
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/x-chess-pgn, text/plain;q=0.9")
                .header("User-Agent", "ChessAnalysisTool-Broadcast/1.0")
                .GET();
        if (uri.getHost().equalsIgnoreCase("lichess.org") && !lichessToken.isBlank()) {
            request.header("Authorization", "Bearer " + lichessToken);
        }
        long startedAt = System.nanoTime();
        RuntimeDiagnosticService.event("BROADCAST_FETCH_START", "host=" + uri.getHost());
        HttpResponse<InputStream> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException | InterruptedException error) {
            RuntimeDiagnosticService.event("BROADCAST_FETCH_ERROR", error.getClass().getSimpleName());
            throw error;
        }
        RuntimeDiagnosticService.event("BROADCAST_FETCH_RESPONSE",
                "status=" + response.statusCode() + " elapsedMs=" + (System.nanoTime() - startedAt) / 1_000_000L);
        try (InputStream stream = response.body()) {
            if (response.statusCode() != 200) {
                throw new BroadcastFetchException(response.statusCode(),
                        "Broadcast source returned HTTP " + response.statusCode());
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = stream.read(chunk)) != -1) {
                if (buffer.size() + read > MAX_BYTES) {
                    throw new IOException("Broadcast PGN exceeds the 2 MiB limit.");
                }
                buffer.write(chunk, 0, read);
            }
            RuntimeDiagnosticService.event("BROADCAST_FETCH_OK", "bytes=" + buffer.size()
                    + " elapsedMs=" + (System.nanoTime() - startedAt) / 1_000_000L);
            return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void validatePublicHost(String host) throws IOException {
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                    || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                    || address.isMulticastAddress()) {
                throw new IllegalArgumentException("Local or private network sources are not allowed.");
            }
            byte[] bytes = address.getAddress();
            if (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc) {
                throw new IllegalArgumentException("Private IPv6 sources are not allowed.");
            }
        }
    }

    public static final class BroadcastFetchException extends IOException {
        private final int httpStatus;

        public BroadcastFetchException(int httpStatus, String message) {
            super(message);
            this.httpStatus = httpStatus;
        }

        public int httpStatus() {
            return httpStatus;
        }
    }
}
