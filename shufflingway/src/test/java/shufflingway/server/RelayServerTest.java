package shufflingway.server;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import shufflingway.DeckFormat;
import shufflingway.net.ActionType;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.LobbyExchange;
import shufflingway.net.MatchSetup;
import shufflingway.net.RemoteLobbyExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Real sockets against a real {@link RelayServer} on a free loopback port. */
@Timeout(20)
class RelayServerTest {

    private static final String VERSION  = "1.2.3";
    private static final String CHECKSUM = "abc123";

    private RelayServer server;
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final List<GameConnection> clients = new ArrayList<>();

    /**
     * The defaults, loosened where a test client is not a real one: every test client shares the
     * loopback address, and polling helpers ask for the lobby list far faster than the app does.
     */
    private static final RelayServer.Limits TEST_LIMITS =
            RelayServer.Limits.DEFAULT.withMaxPerAddress(64).withLobbyListIntervalMs(0);

    @BeforeEach
    void startServer() throws IOException {
        server = new RelayServer(0, TEST_LIMITS, log::add);
        server.start();
    }

    /** Replaces the running server with one under {@code limits}, for a test about the limits. */
    private void restartWith(RelayServer.Limits limits) throws IOException {
        server.close();
        server = new RelayServer(0, limits, log::add);
        server.start();
    }

    @AfterEach
    void stopServer() {
        clients.forEach(GameConnection::close);
        server.close();
    }

    // ---------------------------------------------------------------------------------------------
    // A scripted client
    // ---------------------------------------------------------------------------------------------

    private GameConnection rawConnect() throws IOException {
        Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port());
        s.setSoTimeout(5_000);
        GameConnection c = new GameConnection(s);
        clients.add(c);
        return c;
    }

    private GameConnection connect(String username, String checksum) throws IOException {
        GameConnection c = rawConnect();
        c.send(GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", VERSION).put("cardChecksum", checksum).put("username", username)));
        RemoteLobbyExchange.awaitWelcome(c);
        return c;
    }

    private GameConnection connect(String username) throws IOException {
        return connect(username, CHECKSUM);
    }

    /** A client that asks, as the app's own HELLO does, to be told who sits opposite in its lobby. */
    private GameConnection connectAsking(String username) throws IOException {
        GameConnection c = rawConnect();
        c.send(GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", VERSION).put("cardChecksum", CHECKSUM).put("username", username)
                .put(RemoteLobbyExchange.LOBBY_NOTICES, true)));
        RemoteLobbyExchange.awaitWelcome(c);
        return c;
    }

    private static void assertOpponent(GameAction a, String username, boolean present) {
        assertEquals(ActionType.LOBBY_OPPONENT, a.type());
        assertEquals(username, a.payload().getString("username"));
        assertEquals(present, a.payload().getBoolean("present"));
    }

    private static List<RemoteLobbyExchange.LobbyInfo> list(GameConnection c) throws IOException {
        c.send(RemoteLobbyExchange.listAction());
        GameAction reply = c.receiveSync();
        assertEquals(ActionType.LOBBY_LIST, reply.type());
        return RemoteLobbyExchange.lobbiesOf(reply);
    }

    private static GameAction deck(String name, String... serials) {
        return GameAction.of(ActionType.DECK_LIST, new JSONObject()
                .put("deckName", name).put("username", "").put("resets", 0)
                .put("serials", new JSONArray(List.of(serials))));
    }

    private static GameAction chat(String text) {
        return GameAction.of(ActionType.CHAT, new JSONObject().put("message", text));
    }

    private static final RemoteLobbyExchange.LobbyListener IGNORE = new RemoteLobbyExchange.LobbyListener() {
        @Override public void onLobbies(List<RemoteLobbyExchange.LobbyInfo> lobbies) { }
        @Override public void onError(String reason) { fail("unexpected LOBBY_ERROR: " + reason); }
        @Override public void onSettings(LobbyExchange.LobbySettings settings) { }
    };

    /** Creator and joiner, paired in lobby {@code name} and through to the match start. */
    private record Pair(GameConnection host, GameConnection joiner,
                        RemoteLobbyExchange.RemoteMatch hostMatch, RemoteLobbyExchange.RemoteMatch joinerMatch) {}

    private Pair pair(String name) throws IOException {
        GameConnection a = connect("A-" + name);
        a.send(RemoteLobbyExchange.createAction(name, "", false, false));
        assertEquals(ActionType.LOBBY_SETTINGS, a.receiveSync().type());
        GameConnection b = connect("B-" + name);
        b.send(RemoteLobbyExchange.joinAction(name, ""));
        assertEquals(ActionType.LOBBY_SETTINGS, b.receiveSync().type());
        a.send(deck("deck-a", "1-001H"));
        b.send(deck("deck-b", "2-002R"));
        return new Pair(a, b, RemoteLobbyExchange.awaitMatch(a, IGNORE), RemoteLobbyExchange.awaitMatch(b, IGNORE));
    }

    // ---------------------------------------------------------------------------------------------
    // Lobbies
    // ---------------------------------------------------------------------------------------------

    @Test
    void passwordLobbyIsListedUntilSomeoneJoinsItWithTheRightPassword() throws IOException {
        GameConnection alice = connect("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "hunter2", true, false));
        assertEquals(new LobbyExchange.LobbySettings(false, true, 0), LobbyExchange.settingsOf(alice.receiveSync()));

        GameConnection bob = connect("Bob");
        assertEquals(List.of(new RemoteLobbyExchange.LobbyInfo("Den", "Alice", true, true, false)), list(bob));

        bob.send(RemoteLobbyExchange.joinAction("Den", "wrong"));
        GameAction refused = bob.receiveSync();
        assertEquals(ActionType.LOBBY_ERROR, refused.type());
        assertEquals("Wrong password", refused.payload().getString("reason"));

        bob.send(RemoteLobbyExchange.joinAction("den", "hunter2"));
        assertEquals(ActionType.LOBBY_SETTINGS, bob.receiveSync().type());

        // Both seats taken: no longer advertised.
        assertEquals(List.of(), list(connect("Carol")));
    }

    // The format a lobby is created in reaches both players and the match: the creator's settings,
    // the lobby list, the joiner's settings, and the GAME_SETUP that starts the game.
    @Test
    void aTitleLobbyCarriesItsFormatThroughToTheMatch() throws IOException {
        GameConnection alice = connect("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false, DeckFormat.TITLE));
        assertEquals(DeckFormat.TITLE, LobbyExchange.settingsOf(alice.receiveSync()).format());

        GameConnection bob = connect("Bob");
        assertEquals(DeckFormat.TITLE, list(bob).get(0).format());
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        assertEquals(DeckFormat.TITLE, LobbyExchange.settingsOf(bob.receiveSync()).format());

        alice.send(deck("deck-a", "1-001H"));
        bob.send(deck("deck-b", "2-002R"));
        assertEquals(DeckFormat.TITLE, RemoteLobbyExchange.awaitMatch(alice, IGNORE).toSetup(1).format());
        assertEquals(DeckFormat.TITLE, RemoteLobbyExchange.awaitMatch(bob, IGNORE).toSetup(1).format());
    }

    @Test
    void lobbyNamesAreUniqueIgnoringCase() throws IOException {
        GameConnection alice = connect("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        GameConnection bob = connect("Bob");
        bob.send(RemoteLobbyExchange.createAction("DEN", "", false, false));
        assertEquals(ActionType.LOBBY_ERROR, bob.receiveSync().type());
    }

    @Test
    void lobbiesOnAnotherCardDatabaseAreHiddenAndRefused() throws IOException {
        GameConnection alice = connect("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();

        GameConnection bob = connect("Bob", "different");
        assertEquals(List.of(), list(bob));
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        GameAction refused = bob.receiveSync();
        assertEquals(ActionType.LOBBY_ERROR, refused.type());
        assertTrue(refused.payload().getString("reason").contains("Card database"));
    }

    @Test
    void tooManyWrongPasswordsHangsUp() throws IOException {
        GameConnection alice = connect("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "pw", false, false));
        alice.receiveSync();

        GameConnection mallory = connect("Mallory");
        for (int i = 1; i < ClientSession.MAX_PASSWORD_FAILURES; i++) {
            mallory.send(RemoteLobbyExchange.joinAction("Den", "guess" + i));
            assertEquals(ActionType.LOBBY_ERROR, mallory.receiveSync().type());
        }
        mallory.send(RemoteLobbyExchange.joinAction("Den", "last guess"));
        assertEquals(ActionType.LOBBY_ERROR, mallory.receiveSync().type());
        assertEquals(ActionType.DISCONNECT, mallory.receiveSync().type());
        assertThrows(IOException.class, mallory::receiveSync);
    }

    @Test
    void joinerLeavingReopensTheLobbyAndCreatorLeavingClosesIt() throws IOException {
        GameConnection alice = connect("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        GameConnection bob = connect("Bob");
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        bob.receiveSync();

        GameConnection carol = connect("Carol");
        assertEquals(List.of(), list(carol));
        bob.close();
        assertEventually(() -> list(carol).size() == 1);

        carol.send(RemoteLobbyExchange.joinAction("Den", ""));
        carol.receiveSync();
        alice.close();
        GameAction bye = carol.receiveSync();
        assertEquals(ActionType.DISCONNECT, bye.type());
        assertEquals("The lobby's creator left", bye.payload().getString("reason"));
    }

    // ---------------------------------------------------------------------------------------------
    // Who sits opposite (LOBBY_OPPONENT)
    // ---------------------------------------------------------------------------------------------

    @Test
    void bothSeatsAreToldWhoIsOppositeAndTheCreatorWhenTheJoinerLeaves() throws IOException {
        GameConnection alice = connectAsking("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        assertEquals(ActionType.LOBBY_SETTINGS, alice.receiveSync().type());

        GameConnection bob = connectAsking("Bob");
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        assertEquals(ActionType.LOBBY_SETTINGS, bob.receiveSync().type(), "in the lobby first");
        assertOpponent(bob.receiveSync(), "Alice", true);
        assertOpponent(alice.receiveSync(), "Bob", true);

        bob.close();
        assertOpponent(alice.receiveSync(), "Bob", false);
    }

    @Test
    void aClientThatDidNotAskIsToldNothingInEitherSeat() throws IOException {
        // An older client hangs up on a message it does not know, so the notice must never reach one.
        GameConnection oldCreator = connect("Old");
        oldCreator.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        oldCreator.receiveSync();
        GameConnection bob = connectAsking("Bob");
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        bob.receiveSync();
        assertOpponent(bob.receiveSync(), "Old", true);
        oldCreator.send(deck("deck-a", "1-001H"));
        bob.send(deck("deck-b", "2-002R"));
        assertEquals(ActionType.DECK_LIST, oldCreator.receiveSync().type(), "no LOBBY_OPPONENT before the match");

        GameConnection carol = connectAsking("Carol");
        carol.send(RemoteLobbyExchange.createAction("Nook", "", false, false));
        carol.receiveSync();
        GameConnection oldJoiner = connect("Older");
        oldJoiner.send(RemoteLobbyExchange.joinAction("Nook", ""));
        assertEquals(ActionType.LOBBY_SETTINGS, oldJoiner.receiveSync().type());
        assertOpponent(carol.receiveSync(), "Older", true);
        carol.send(deck("deck-c", "1-001H"));
        oldJoiner.send(deck("deck-d", "2-002R"));
        assertEquals(ActionType.DECK_LIST, oldJoiner.receiveSync().type(), "no LOBBY_OPPONENT after the settings");
    }

    @Test
    void theLobbyLoopHandsTheNoticeToItsListener() throws IOException {
        GameConnection alice = connectAsking("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        GameConnection bob = connectAsking("Bob");
        List<String> heard = Collections.synchronizedList(new ArrayList<>());
        RemoteLobbyExchange.LobbyListener recording = new RemoteLobbyExchange.LobbyListener() {
            @Override public void onLobbies(List<RemoteLobbyExchange.LobbyInfo> lobbies) { }
            @Override public void onError(String reason) { fail(reason); }
            @Override public void onSettings(LobbyExchange.LobbySettings settings) { }
            @Override public void onOpponent(String username, boolean present) { heard.add(username + ":" + present); }
        };
        assertEquals(ActionType.LOBBY_SETTINGS, alice.receiveSync().type());
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        bob.send(deck("deck-b", "2-002R"));
        alice.send(deck("deck-a", "1-001H"));

        RemoteLobbyExchange.awaitMatch(alice, recording);
        assertEquals(List.of("Bob:true"), heard);
    }

    // ---------------------------------------------------------------------------------------------
    // The lobby browser (LOBBY_BROWSER, LOBBY_LEAVE)
    // ---------------------------------------------------------------------------------------------

    /** A client that says, as the app's own HELLO does, that it is a lobby browser and wants the notices. */
    private GameConnection connectBrowsing(String username) throws IOException {
        GameConnection c = rawConnect();
        c.send(GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", VERSION).put("cardChecksum", CHECKSUM).put("username", username)
                .put(RemoteLobbyExchange.LOBBY_NOTICES, true)
                .put(RemoteLobbyExchange.LOBBY_BROWSER, true)));
        assertTrue(RemoteLobbyExchange.awaitWelcome(c), "the server says it browses");
        return c;
    }

    private static RemoteLobbyExchange.LobbyInfo listed(String name, String creator, RemoteLobbyExchange.LobbyState state,
                                                        String opponent, boolean yours) {
        return new RemoteLobbyExchange.LobbyInfo(name, creator, false, false, false, DeckFormat.STANDARD,
                state, opponent, yours);
    }

    private static void assertLeft(GameAction a, String reason) {
        assertEquals(ActionType.LOBBY_LEAVE, a.type());
        assertEquals(reason, a.payload().getString("reason"));
    }

    @Test
    void aBrowserIsListedEveryGameItCouldPlayWithWhereEachStands() throws IOException {
        GameConnection alice = connectBrowsing("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        assertEquals(List.of(listed("Den", "Alice", RemoteLobbyExchange.LobbyState.OPEN, "", true)), list(alice),
                "listed to its creator, in it, as theirs");

        GameConnection bob = connectBrowsing("Bob");
        assertEquals(List.of(listed("Den", "Alice", RemoteLobbyExchange.LobbyState.OPEN, "", false)), list(bob));
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        assertEquals(ActionType.LOBBY_SETTINGS, bob.receiveSync().type());
        assertOpponent(bob.receiveSync(), "Alice", true);
        assertOpponent(alice.receiveSync(), "Bob", true);

        GameConnection carol = connectBrowsing("Carol");
        carol.send(RemoteLobbyExchange.createAction("Attic", "", false, false));
        carol.receiveSync();
        GameConnection dave = connectBrowsing("Dave");
        assertEquals(List.of(
                listed("Attic", "Carol", RemoteLobbyExchange.LobbyState.OPEN, "", false),
                listed("Den", "Alice", RemoteLobbyExchange.LobbyState.FULL, "Bob", false)), list(dave));

        alice.send(deck("deck-a", "1-001H"));
        bob.send(deck("deck-b", "2-002R"));
        RemoteLobbyExchange.awaitMatch(alice, IGNORE);
        assertEquals(List.of(
                listed("Attic", "Carol", RemoteLobbyExchange.LobbyState.OPEN, "", true),
                listed("Den", "Alice", RemoteLobbyExchange.LobbyState.PLAYING, "Bob", false)), list(carol));

        // An older client is listed only what it could join, as before.
        assertEquals(List.of(new RemoteLobbyExchange.LobbyInfo("Attic", "Carol", false, false, false)), list(connect("Old")));
    }

    @Test
    void aBrowserOnAnotherCardDatabaseIsListedNothing() throws IOException {
        GameConnection alice = connectBrowsing("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        pair("Hall");

        GameConnection eve = rawConnect();
        eve.send(GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", VERSION).put("cardChecksum", "different").put("username", "Eve")
                .put(RemoteLobbyExchange.LOBBY_BROWSER, true)));
        RemoteLobbyExchange.awaitWelcome(eve);
        assertEquals(List.of(), list(eve), "neither the open lobby nor the match under way");
    }

    @Test
    void aJoinerWhoLeavesIsBackOnTheListAndTheLobbyOpenForItsCreator() throws IOException {
        GameConnection alice = connectBrowsing("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        GameConnection bob = connectBrowsing("Bob");
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        bob.receiveSync();
        bob.receiveSync();
        assertOpponent(alice.receiveSync(), "Bob", true);

        bob.send(RemoteLobbyExchange.leaveAction());
        assertLeft(bob.receiveSync(), "");
        GameAction fresh = bob.receiveSync();
        assertEquals(ActionType.LOBBY_LIST, fresh.type(), "a fresh list follows the leave");
        assertEquals(List.of(listed("Den", "Alice", RemoteLobbyExchange.LobbyState.OPEN, "", false)),
                RemoteLobbyExchange.lobbiesOf(fresh));
        assertOpponent(alice.receiveSync(), "Bob", false);

        // Still connected, and browsing: free to join again.
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        assertEquals(ActionType.LOBBY_SETTINGS, bob.receiveSync().type());
    }

    @Test
    void aCreatorWhoLeavesClosesTheLobbyAndPutsItsJoinerBackToBrowsing() throws IOException {
        GameConnection alice = connectBrowsing("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        GameConnection bob = connectBrowsing("Bob");
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        bob.receiveSync();
        bob.receiveSync();
        alice.receiveSync();

        alice.send(RemoteLobbyExchange.leaveAction());
        assertLeft(alice.receiveSync(), "");
        assertEquals(List.of(), RemoteLobbyExchange.lobbiesOf(alice.receiveSync()));
        assertLeft(bob.receiveSync(), "The lobby's creator left");
        assertEquals(0, server.registry().lobbyCount());

        // Both stay connected, and either may open a lobby of the same name again.
        bob.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        assertEquals(ActionType.LOBBY_SETTINGS, bob.receiveSync().type());
        assertEquals(List.of(listed("Den", "Bob", RemoteLobbyExchange.LobbyState.OPEN, "", false)), list(alice));
    }

    @Test
    void aCreatorWhoLeavesStillHangsUpAnOlderJoiner() throws IOException {
        // An older client knows no LOBBY_LEAVE, so it is hung up with the reason, as before.
        GameConnection alice = connectBrowsing("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        GameConnection old = connect("Old");
        old.send(RemoteLobbyExchange.joinAction("Den", ""));
        old.receiveSync();

        alice.send(RemoteLobbyExchange.leaveAction());
        GameAction bye = old.receiveSync();
        assertEquals(ActionType.DISCONNECT, bye.type());
        assertEquals("The lobby's creator left", bye.payload().getString("reason"));
    }

    @Test
    void aBrowsingJoinerWhoseCreatorDisconnectsIsPutBackToBrowsing() throws IOException {
        GameConnection alice = connectBrowsing("Alice");
        alice.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        alice.receiveSync();
        GameConnection bob = connectBrowsing("Bob");
        bob.send(RemoteLobbyExchange.joinAction("Den", ""));
        bob.receiveSync();
        bob.receiveSync();

        alice.close();
        assertLeft(bob.receiveSync(), "The lobby's creator left");
        assertEquals(List.of(), list(bob));
    }

    @Test
    void leavingWhenInNoLobbyIsStillAnswered() throws IOException {
        // The lobby can close under a player as they leave it; they must still hear they are out.
        GameConnection bob = connectBrowsing("Bob");
        bob.send(RemoteLobbyExchange.leaveAction());
        assertLeft(bob.receiveSync(), "");
        bob.send(chat("not a lobby message"));
        assertEquals(ActionType.DISCONNECT, bob.receiveSync().type(), "no list came between");
    }

    // ---------------------------------------------------------------------------------------------
    // Matches
    // ---------------------------------------------------------------------------------------------

    @Test
    void matchStartGivesTheCreatorTheHostSeatAndBothTheSameDeal() throws IOException {
        Pair p = pair("Den");
        MatchSetup host   = p.hostMatch().toSetup(1);
        MatchSetup joiner = p.joinerMatch().toSetup(2);

        assertTrue(host.localIsHost());
        assertFalse(joiner.localIsHost());
        assertEquals(host.seed(), joiner.seed());
        assertEquals(host.hostGoesFirst(), joiner.hostGoesFirst());
        assertNotEquals(host.localGoesFirst(), joiner.localGoesFirst());
        assertEquals(List.of("2-002R"), host.remoteSerials());
        assertEquals(List.of("1-001H"), joiner.remoteSerials());
        assertFalse(p.hostMatch().matchId().isEmpty());
        assertEquals(p.hostMatch().matchId(), p.joinerMatch().matchId());
        assertEquals(1, server.registry().matchCount());
        assertEquals(0, server.registry().lobbyCount());
    }

    @Test
    void eachPlayersCounterColorReachesTheOtherUnchanged() throws IOException {
        GameConnection a = connect("A");
        a.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        a.receiveSync();
        GameConnection b = connect("B");
        b.send(RemoteLobbyExchange.joinAction("Den", ""));
        b.receiveSync();

        GameAction aDeck = deck("deck-a", "1-001H");
        aDeck.payload().put("counterColor", "#3060e0");
        GameAction bDeck = deck("deck-b", "2-002R");
        bDeck.payload().put("counterColor", "#e04030");
        a.send(aDeck);
        b.send(bDeck);

        assertEquals("#e04030", RemoteLobbyExchange.awaitMatch(a, IGNORE).toSetup(1).remoteCounterColor());
        assertEquals("#3060e0", RemoteLobbyExchange.awaitMatch(b, IGNORE).toSetup(2).remoteCounterColor());
    }

    @Test
    void inGameMessagesPassUnchangedInBothDirections() throws IOException {
        Pair p = pair("Den");
        GameAction keep = GameAction.of(ActionType.KEEP_HAND, new JSONObject().put("order", new JSONArray(List.of(2, 0, 1))));
        p.host().send(keep);
        assertEquals(keep.serialize(), p.joiner().receiveSync().serialize());
        p.joiner().send(chat("gl hf"));
        assertEquals("gl hf", p.host().receiveSync().payload().getString("message"));
    }

    @Test
    void concurrentMatchesNeverCrossTalk() throws IOException {
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < 5; i++) pairs.add(pair("Lobby" + i));
        for (int i = 0; i < pairs.size(); i++) {
            pairs.get(i).host().send(chat("to joiner " + i));
            pairs.get(i).joiner().send(chat("to host " + i));
        }
        for (int i = 0; i < pairs.size(); i++) {
            assertEquals("to joiner " + i, pairs.get(i).joiner().receiveSync().payload().getString("message"));
            assertEquals("to host " + i, pairs.get(i).host().receiveSync().payload().getString("message"));
        }
        assertEquals(5, server.registry().matchCount());
    }

    @Test
    void droppedPlayerIsReportedToTheirOpponent() throws IOException {
        Pair p = pair("Den");
        p.host().close();
        GameAction bye = p.joiner().receiveSync();
        assertEquals(ActionType.DISCONNECT, bye.type());
        assertEquals("Opponent disconnected", bye.payload().getString("reason"));
        assertThrows(IOException.class, p.joiner()::receiveSync);
        assertEquals(0, server.registry().matchCount());
    }

    @Test
    void playersOwnGoodbyeIsRelayedOnceWithItsReason() throws IOException {
        Pair p = pair("Den");
        p.joiner().send(GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Player left")));
        GameAction bye = p.host().receiveSync();
        assertEquals("Player left", bye.payload().getString("reason"));
        assertThrows(IOException.class, p.host()::receiveSync);
    }

    @Test
    void serverHopMessagesAreNotRelayed() throws IOException {
        Pair p = pair("Den");
        p.host().send(GameAction.of(ActionType.PING));
        p.host().send(RemoteLobbyExchange.listAction());
        // A Leave Lobby that crossed the match start on the wire: the match goes ahead.
        p.host().send(RemoteLobbyExchange.leaveAction());
        p.host().send(chat("only this"));
        assertEquals(ActionType.CHAT, p.joiner().receiveSync().type());
    }

    // ---------------------------------------------------------------------------------------------
    // Hostile input
    // ---------------------------------------------------------------------------------------------

    @Test
    void connectionsPastThePerAddressCapAreRefused() throws IOException {
        try (RelayServer capped = new RelayServer(0, RelayServer.Limits.DEFAULT.withMaxPerAddress(2), log::add)) {
            capped.start();
            List<Socket> open = new ArrayList<>();
            try {
                for (int i = 0; i < 2; i++) open.add(new Socket(InetAddress.getLoopbackAddress(), capped.port()));
                Socket third = new Socket(InetAddress.getLoopbackAddress(), capped.port());
                open.add(third);
                third.setSoTimeout(5_000);
                GameConnection c = new GameConnection(third);
                GameAction refused = c.receiveSync();
                assertEquals(ActionType.DISCONNECT, refused.type());
                assertEquals("Too many connections from your address", refused.payload().getString("reason"));
            } finally {
                for (Socket s : open) s.close();
            }
        }
    }

    @Test
    void anythingButHelloFirstIsRefused() throws IOException {
        GameConnection c = rawConnect();
        c.send(RemoteLobbyExchange.listAction());
        assertEquals(ActionType.DISCONNECT, c.receiveSync().type());
    }

    @Test
    void anOversizedLineEndsTheConnection() throws IOException {
        Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port());
        s.setSoTimeout(5_000);
        try (s) {
            OutputStream out = s.getOutputStream();
            byte[] junk = "x".repeat(ClientSession.MAX_LINE_BYTES + 1).getBytes(StandardCharsets.UTF_8);
            try {
                out.write(junk);
                out.flush();
            } catch (IOException closedMidWrite) {
                // The server may hang up before the whole line is written; that is the point.
            }
            assertEquals(-1, s.getInputStream().read());
        } catch (IOException reset) {
            // A reset rather than an orderly close also means the server dropped it.
        }
        assertEventually(() -> log.stream().anyMatch(l -> l.contains("size limit")));
    }

    @Test
    void malformedMessageIsHungUpWithoutDisturbingOtherMatches() throws IOException {
        Pair p = pair("Den");

        Socket raw = new Socket(InetAddress.getLoopbackAddress(), server.port());
        raw.setSoTimeout(5_000);
        GameConnection c = new GameConnection(raw);
        clients.add(c);
        c.send(GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", VERSION).put("cardChecksum", CHECKSUM).put("username", "Eve")));
        RemoteLobbyExchange.awaitWelcome(c);
        raw.getOutputStream().write("{\"type\":\"NO_SUCH_TYPE\"}\nnot json\n".getBytes(StandardCharsets.UTF_8));
        GameAction bye = c.receiveSync();
        assertEquals(ActionType.DISCONNECT, bye.type());
        assertEquals("Malformed message", bye.payload().getString("reason"));

        p.host().send(chat("still fine"));
        assertEquals("still fine", p.joiner().receiveSync().payload().getString("message"));
    }

    // ---------------------------------------------------------------------------------------------

    // ---------------------------------------------------------------------------------------------
    // Rate limits
    // ---------------------------------------------------------------------------------------------

    @Test
    void aLobbyListFloodIsAnsweredOncePerInterval() throws IOException {
        restartWith(TEST_LIMITS.withLobbyListIntervalMs(60_000));
        GameConnection c = connect("Flood");
        for (int i = 0; i < 5; i++) c.send(RemoteLobbyExchange.listAction());
        c.send(RemoteLobbyExchange.createAction("Den", "", false, false));

        assertEquals(ActionType.LOBBY_LIST, c.receiveSync().type(), "the first is answered");
        assertEquals(ActionType.LOBBY_SETTINGS, c.receiveSync().type(),
                "the other four are ignored, and the connection carries on");
    }

    @Test
    void aBurstWithinTheDefaultsIsRelayedInFull() throws IOException {
        restartWith(RelayServer.Limits.DEFAULT.withMaxPerAddress(64));
        Pair p = pair("Den");
        for (int i = 0; i < 150; i++) p.host().send(chat("move " + i));
        for (int i = 0; i < 150; i++)
            assertEquals("move " + i, p.joiner().receiveSync().payload().getString("message"));
    }

    @Test
    void aMessageFloodIsHungUpAndTheOpponentTold() throws IOException {
        restartWith(TEST_LIMITS.withMessageRate(20, 5));
        Pair p = pair("Den");
        for (int i = 0; i < 60; i++) p.host().send(chat("spam " + i));

        GameAction toFlooder = p.host().receiveSync();
        assertEquals(ActionType.DISCONNECT, toFlooder.type());
        assertEquals("Sending too fast", toFlooder.payload().getString("reason"));

        int relayed = 0;
        GameAction next;
        while ((next = p.joiner().receiveSync()).type() == ActionType.CHAT) relayed++;
        assertEquals(ActionType.DISCONNECT, next.type());
        assertEquals("Opponent disconnected", next.payload().getString("reason"));
        assertTrue(relayed < 60, "relaying stopped at the limit, not after the flood: " + relayed);
        assertEventually(() -> log.stream().anyMatch(l -> l.contains("sent messages too fast")));
    }

    @Test
    void aByteFloodIsHungUp() throws IOException {
        restartWith(TEST_LIMITS.withByteRate(4096, 1024));
        GameConnection c = connect("Bulk");
        String padding = "x".repeat(3000);
        c.send(GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("pad", padding)));
        assertEquals(ActionType.LOBBY_LIST, c.receiveSync().type(), "3 KB fits the 4 KB burst");

        c.send(GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("pad", padding)));
        GameAction bye = c.receiveSync();
        assertEquals(ActionType.DISCONNECT, bye.type(), "another 3 KB does not, at 1 KB/s");
        assertEquals("Sending too fast", bye.payload().getString("reason"));
    }

    // ---------------------------------------------------------------------------------------------

    private interface Check { boolean ok() throws IOException; }

    private static void assertEventually(Check check) throws IOException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            if (check.ok()) return;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        fail("condition not met within 5s");
    }
}
