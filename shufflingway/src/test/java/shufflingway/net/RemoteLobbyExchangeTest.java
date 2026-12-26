package shufflingway.net;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import shufflingway.DeckFormat;
import shufflingway.UpdateChecker;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Drives {@link RemoteLobbyExchange} against a scripted server over loopback. */
class RemoteLobbyExchangeTest {

    private ServerSocket listener;
    private GameConnection client;
    private GameConnection server;

    /** Records what the lobby loop hands over, in order. */
    private static final class Recorder implements RemoteLobbyExchange.LobbyListener {
        final List<Object> events = new ArrayList<>();
        @Override public void onLobbies(List<RemoteLobbyExchange.LobbyInfo> lobbies) { events.add(lobbies); }
        @Override public void onError(String reason) { events.add(reason); }
        @Override public void onSettings(LobbyExchange.LobbySettings settings) { events.add(settings); }
        @Override public void onLeft(String reason) { events.add("left: " + reason); }
    }

    @BeforeEach
    void connect() throws IOException {
        listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Socket c = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        c.setSoTimeout(5_000);
        client = new GameConnection(c);
        server = new GameConnection(listener.accept());
    }

    @AfterEach
    void close() throws IOException {
        client.close();
        server.close();
        listener.close();
    }

    private static GameAction opponentDeck() {
        return GameAction.of(ActionType.DECK_LIST, new JSONObject()
                .put("deckName", "Wind Haste")
                .put("username", "Zidane")
                .put("serials", new JSONArray(List.of("1-001H", "1-001H", "2-002R"))));
    }

    private static GameAction gameSetup(String seat) {
        JSONObject p = new JSONObject()
                .put("seed", 42L)
                .put("hostGoesFirst", true)
                .put("debug", false)
                .put("banlist", true)
                .put("matchId", "m-1");
        if (seat != null) p.put("seat", seat);
        return GameAction.of(ActionType.GAME_SETUP, p);
    }

    @Test
    void welcomeAcceptsHelloAndSurfacesARejectionsReason() throws IOException {
        server.send(GameAction.of(ActionType.HELLO));
        RemoteLobbyExchange.awaitWelcome(client);

        server.send(GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Version mismatch")));
        IOException ex = assertThrows(IOException.class, () -> RemoteLobbyExchange.awaitWelcome(client));
        assertEquals("Version mismatch", ex.getMessage());
    }

    @Test
    void browsingThenJoiningEndsInTheMatchTheServerStarted() throws IOException {
        Recorder rec = new Recorder();
        server.send(GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("lobbies", new JSONArray()
                .put(new JSONObject().put("name", "Den").put("creator", "Zidane")
                        .put("password", true).put("banlist", true).put("debug", false)))));
        server.send(GameAction.of(ActionType.LOBBY_ERROR, new JSONObject().put("reason", "Wrong password")));
        server.send(GameAction.of(ActionType.PING));
        server.send(LobbyExchange.lobbySettingsAction(new LobbyExchange.LobbySettings(false, true, 0)));
        server.send(opponentDeck());
        server.send(gameSetup("joiner"));

        RemoteLobbyExchange.RemoteMatch match = RemoteLobbyExchange.awaitMatch(client, rec);
        assertEquals(List.of(
                List.of(new RemoteLobbyExchange.LobbyInfo("Den", "Zidane", true, true, false)),
                "Wrong password",
                new LobbyExchange.LobbySettings(false, true, 0)), rec.events);

        MatchSetup setup = match.toSetup(7);
        assertEquals("m-1", match.matchId());
        assertEquals(7, setup.localDeckId());
        assertEquals(List.of("1-001H", "1-001H", "2-002R"), setup.remoteSerials());
        assertEquals("Wind Haste", setup.remoteDeckName());
        assertEquals("Zidane", setup.remoteUsername());
        assertFalse(setup.localIsHost());
        assertFalse(setup.localGoesFirst());
        assertTrue(setup.banlistEnabled());
        // The joiner seat shuffles its own deck from the joiner stream, as on LAN.
        assertEquals(new Random(43).nextLong(), setup.localDeckRandom().nextLong());
    }

    @Test
    void theWelcomeSaysWhetherTheServerBrowses() throws IOException {
        server.send(GameAction.of(ActionType.HELLO, new JSONObject().put(RemoteLobbyExchange.LOBBY_BROWSER, true)));
        assertTrue(RemoteLobbyExchange.awaitWelcome(client));
        server.send(GameAction.of(ActionType.HELLO));
        assertFalse(RemoteLobbyExchange.awaitWelcome(client), "an older server says nothing of it");
    }

    @Test
    void aBrowserServersListSaysWhereEachGameStandsAndAnOlderOnesIsAllOpen() {
        GameAction list = GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("lobbies", new JSONArray()
                .put(new JSONObject().put("name", "Den").put("creator", "Zidane").put("password", true)
                        .put("state", "playing").put("opponent", "Garnet").put("yours", false))
                .put(new JSONObject().put("name", "Nook").put("creator", "Vivi")
                        .put("state", "open").put("yours", true))
                .put(new JSONObject().put("name", "Old").put("creator", "Steiner"))));
        List<RemoteLobbyExchange.LobbyInfo> lobbies = RemoteLobbyExchange.lobbiesOf(list);

        assertEquals(new RemoteLobbyExchange.LobbyInfo("Den", "Zidane", true, false, false, DeckFormat.STANDARD,
                RemoteLobbyExchange.LobbyState.PLAYING, "Garnet", false), lobbies.get(0));
        assertFalse(lobbies.get(0).joinable());
        assertFalse(lobbies.get(1).joinable(), "the player's own lobby");
        assertEquals(new RemoteLobbyExchange.LobbyInfo("Old", "Steiner", false, false, false), lobbies.get(2));
        assertTrue(lobbies.get(2).joinable());
    }

    @Test
    void aGameMarkedAsMismatchedCannotBeJoinedWhateverTheMark() {
        GameAction list = GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("lobbies", new JSONArray()
                .put(new JSONObject().put("name", "Den").put("state", "open").put("mismatch", "version").put("version", "0.2.9"))
                .put(new JSONObject().put("name", "Nook").put("state", "open").put("mismatch", "cards"))
                .put(new JSONObject().put("name", "Loft").put("state", "open").put("mismatch", "something newer"))));
        List<RemoteLobbyExchange.LobbyInfo> lobbies = RemoteLobbyExchange.lobbiesOf(list);

        assertEquals(RemoteLobbyExchange.Mismatch.VERSION, lobbies.get(0).mismatch());
        assertEquals("0.2.9", lobbies.get(0).version());
        assertEquals(RemoteLobbyExchange.Mismatch.CARDS, lobbies.get(1).mismatch());
        assertTrue(lobbies.stream().noneMatch(RemoteLobbyExchange.LobbyInfo::joinable));
    }

    @Test
    void theMismatchNoteSaysWhoNeedsToUpdate() {
        assertTrue(LobbyTable.mismatchNote(onVersion("0.2.10"), "0.2.9").contains("Update Shufflingway to play in it"));
        assertTrue(LobbyTable.mismatchNote(onVersion("0.2.9"), "0.2.10").contains("Its players need to update"));
        assertNull(LobbyTable.mismatchNote(new RemoteLobbyExchange.LobbyInfo("Den", "Vivi", false, false, false), "0.2.9"));
    }

    // Neither side can put it right by updating.
    @Test
    void theMismatchNoteAsksNobodyToUpdateWhenEitherIsADevelopmentBuild() {
        String dev = UpdateChecker.DEV_NETWORK_VERSION;
        for (String note : List.of(LobbyTable.mismatchNote(onVersion(dev), "0.2.9"),
                LobbyTable.mismatchNote(onVersion("0.2.9"), dev))) {
            assertTrue(note.contains("Development builds can only play each other"), note);
            assertFalse(note.toLowerCase().contains("update"), note);
        }
    }

    private static RemoteLobbyExchange.LobbyInfo onVersion(String version) {
        return new RemoteLobbyExchange.LobbyInfo("Den", "Vivi", false, false, false, DeckFormat.STANDARD,
                RemoteLobbyExchange.LobbyState.OPEN, "", false, RemoteLobbyExchange.Mismatch.VERSION, version);
    }

    @Test
    void leavingIsHandedToTheListenerAndTheWaitGoesOn() throws IOException {
        Recorder rec = new Recorder();
        server.send(LobbyExchange.lobbySettingsAction(new LobbyExchange.LobbySettings(false, false, 0)));
        server.send(RemoteLobbyExchange.leftAction("The lobby's creator left"));
        server.send(GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("lobbies", new JSONArray())));
        server.send(opponentDeck());
        server.send(gameSetup("joiner"));

        RemoteLobbyExchange.awaitMatch(client, rec);
        assertEquals(List.of(new LobbyExchange.LobbySettings(false, false, 0), "left: The lobby's creator left", List.of()),
                rec.events);
    }

    @Test
    void hostSeatIsOnlyEverGrantedExplicitly() throws IOException {
        server.send(opponentDeck());
        server.send(gameSetup(RemoteLobbyExchange.SEAT_HOST));
        assertTrue(RemoteLobbyExchange.awaitMatch(client, new Recorder()).toSetup(1).localIsHost());

        server.send(opponentDeck());
        server.send(gameSetup(null));
        assertFalse(RemoteLobbyExchange.awaitMatch(client, new Recorder()).toSetup(1).localIsHost());
    }

    @Test
    void setupWithoutAnOpponentsDeckIsRefused() {
        server.send(gameSetup(RemoteLobbyExchange.SEAT_HOST));
        assertThrows(IOException.class, () -> RemoteLobbyExchange.awaitMatch(client, new Recorder()));
    }

    @Test
    void serverClosingTheLobbyEndsTheWaitWithItsReason() {
        server.send(GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Lobby expired")));
        IOException ex = assertThrows(IOException.class,
                () -> RemoteLobbyExchange.awaitMatch(client, new Recorder()));
        assertEquals("Lobby expired", ex.getMessage());
    }
}
