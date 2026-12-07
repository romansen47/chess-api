package demo.chess.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

class LichessBroadcastCatalogServiceTest {
    private final LichessBroadcastCatalogService service =
            new LichessBroadcastCatalogService(null, JsonMapper.builder().build());

    @Test
    void parsesOfficialBroadcastNdjsonAndBuildsSafeRoundUrls() throws Exception {
        String ndjson = """
                {"tour":{"name":"Knight Invitational","url":"https://lichess.org/broadcast/knight-invitational/z0ySxJ2n"},"rounds":[{"id":"ymK2ujEG","name":"Round 1","ongoing":true,"startsAt":1796188767157},{"id":"o3hLsFIn","name":"Round 2","ongoing":false}],"defaultRoundId":"ymK2ujEG"}
                {"tour":{"name":"Another Event","url":"https://lichess.org/broadcast/another-event/Ab12Cd34"},"rounds":[{"id":"shYDKsTN","name":"Final","ongoing":false}],"defaultRoundId":"shYDKsTN"}
                """;
        var broadcasts = service.parse(ndjson);
        assertEquals(2, broadcasts.size());
        assertEquals("Knight Invitational", broadcasts.get(0).name());
        assertEquals("ymK2ujEG", broadcasts.get(0).defaultRoundId());
        assertEquals(2, broadcasts.get(0).rounds().size());
        assertTrue(broadcasts.get(0).rounds().get(0).ongoing());
        assertFalse(broadcasts.get(0).rounds().get(1).ongoing());
        assertEquals("https://lichess.org/api/broadcast/round/ymK2ujEG.pgn",
                broadcasts.get(0).rounds().get(0).pgnUrl());
    }

    @Test
    void rejectsMalformedRoundIdsAndBlankTournaments() throws Exception {
        String ndjson = """
                {"tour":{"name":"Event"},"rounds":[{"id":"unsafe/id","name":"Bad"},{"id":"Ab12Cd34","name":"Valid"}]}
                {"tour":{"name":""},"rounds":[{"id":"Bb12Cd34"}]}
                """;
        var broadcasts = service.parse(ndjson);
        assertEquals(1, broadcasts.size());
        assertEquals(1, broadcasts.get(0).rounds().size());
        assertEquals("Ab12Cd34", broadcasts.get(0).rounds().get(0).id());
    }
}
