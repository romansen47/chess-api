package demo.chess.api.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Read-only Lichess official broadcast discovery (NDJSON).
 * The catalog is fetched only when users open the picker, never on a timer.
 */
@Service
public class LichessBroadcastCatalogService {
    private static final URI ENDPOINT = URI.create("https://lichess.org/api/broadcast?nb=60");
    private static final int MAX_BYTES = 1_000_000;
    private final HttpClient client;
    private final JsonMapper json;

    @Autowired
    public LichessBroadcastCatalogService(JsonMapper json) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build(), json);
    }

    LichessBroadcastCatalogService(HttpClient client, JsonMapper json) {
        this.client = client;
        this.json = json;
    }

    public List<Broadcast> discover() throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(9))
                .header("Accept", "application/x-ndjson")
                .header("User-Agent", "ChessAnalysisTool-Broadcast/1.0")
                .GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("Lichess broadcast directory returned HTTP " + response.statusCode());
        }
        byte[] bytes = response.body();
        if (bytes.length > MAX_BYTES) throw new IOException("Lichess broadcast directory too large.");
        return parse(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Package-visible for contract tests, using real Lichess NDJSON structure. */
    List<Broadcast> parse(String ndjson) throws IOException {
        List<Broadcast> result = new ArrayList<>();
        for (String line : ndjson.split("\\R")) {
            if (line.isBlank()) continue;
            JsonNode item = json.readTree(line);
            JsonNode tour = item.path("tour");
            String title = tour.path("name").asText("");
            if (title.isBlank()) continue;
            List<Round> rounds = new ArrayList<>();
            for (JsonNode round : item.path("rounds")) {
                String id = round.path("id").asText("");
                if (!id.matches("[A-Za-z0-9]{8}")) continue;
                rounds.add(new Round(id, round.path("name").asText("Round"),
                        round.path("ongoing").asBoolean(false),
                        round.path("startsAt").asLong(0),
                        "https://lichess.org/api/broadcast/round/" + id + ".pgn"));
            }
            if (!rounds.isEmpty()) {
                result.add(new Broadcast(title, tour.path("url").asText(""),
                        item.path("defaultRoundId").asText(rounds.get(0).id()), rounds));
            }
        }
        return result;
    }

    public record Round(String id, String name, boolean ongoing, long startsAt, String pgnUrl) {}
    public record Broadcast(String name, String url, String defaultRoundId, List<Round> rounds) {}
}
