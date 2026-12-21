package shufflingway.server;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import shufflingway.net.ActionType;
import shufflingway.net.ConnectionListener;
import shufflingway.net.CuttableProxy;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.GatedRejoin;
import shufflingway.net.LobbyExchange;
import shufflingway.net.RejoinDialer;
import shufflingway.net.RemoteLobbyExchange;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two connections that rejoin, as the app opens them, playing through a real {@link RelayServer}.
 * The host's route runs through a proxy the test cuts mid-game, as a dropped Wi-Fi link or a
 * forgetful router would; what each side sent around the cut must arrive once, in order.
 */
@Timeout(30)
class RelayRejoinEndToEndTest {

    private static final String LOOPBACK = InetAddress.getLoopbackAddress().getHostAddress();

    private RelayServer server;
    private CuttableProxy proxy;
    private final List<GameConnection> connections = new ArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = new RelayServer(0, RelayServer.Limits.DEFAULT.withMaxPerAddress(64).withLobbyListIntervalMs(0), m -> { });
        server.start();
        proxy = new CuttableProxy(server.port());
    }

    @AfterEach
    void stop() {
        connections.forEach(GameConnection::close);
        proxy.close();
        server.close();
    }

    private static GameAction hello(String username) {
        return GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", "1.2.3").put("cardChecksum", "abc123").put("username", username)
                .put(RemoteLobbyExchange.HEARTBEAT, true).put(RemoteLobbyExchange.REJOIN, true));
    }

    private static GameAction deck(String name, String serial) {
        return GameAction.of(ActionType.DECK_LIST, new JSONObject()
                .put("deckName", name).put("username", "").put("resets", 0)
                .put("serials", new JSONArray(List.of(serial))));
    }

    private static GameAction chat(String text) {
        return GameAction.of(ActionType.CHAT, new JSONObject().put("message", text));
    }

    private static final RemoteLobbyExchange.LobbyListener IGNORE = new RemoteLobbyExchange.LobbyListener() {
        @Override public void onLobbies(List<RemoteLobbyExchange.LobbyInfo> lobbies) { }
        @Override public void onError(String reason) { fail("unexpected LOBBY_ERROR: " + reason); }
        @Override public void onSettings(LobbyExchange.LobbySettings settings) { }
    };

    /** One side of the game: its connection, the chats it has been delivered, and what it was told. */
    private record Side(GameConnection conn, BlockingQueue<String> chats, BlockingQueue<String> events) {

        List<String> chats(int n) throws InterruptedException {
            List<String> got = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String c = chats.poll(10, TimeUnit.SECONDS);
                assertNotNull(c, "only " + got + " arrived");
                got.add(c);
            }
            return got;
        }
    }

    private GameConnection open(int port, String username) throws IOException {
        GameConnection c = new GameConnection(new Socket(LOOPBACK, port), 100, 3_000);
        connections.add(c);
        c.send(hello(username));
        assertTrue(RemoteLobbyExchange.awaitWelcomeOffer(c).rejoins());
        return c;
    }

    @Test
    void aCutRouteIsRejoinedAndEverythingSentAroundTheCutArrivesOnceInOrder() throws Exception {
        GameConnection hostConn = open(proxy.port(), "Host");
        hostConn.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        assertEquals(ActionType.LOBBY_SETTINGS, hostConn.receiveSync().type());
        GameConnection joinerConn = open(server.port(), "Joiner");
        joinerConn.send(RemoteLobbyExchange.joinAction("Den", ""));
        assertEquals(ActionType.LOBBY_SETTINGS, joinerConn.receiveSync().type());
        hostConn.send(deck("deck-a", "1-001H"));
        joinerConn.send(deck("deck-b", "2-002R"));
        RemoteLobbyExchange.RemoteMatch hostMatch = RemoteLobbyExchange.awaitMatch(hostConn, IGNORE);
        RemoteLobbyExchange.RemoteMatch joinerMatch = RemoteLobbyExchange.awaitMatch(joinerConn, IGNORE);

        // A rejoin dials the relay itself: only the first route runs through the proxy.
        Side host = start(hostConn, "Host", hostMatch);
        Side joiner = start(joinerConn, "Joiner", joinerMatch);

        for (int i = 1; i <= 5; i++) host.conn().send(chat("h" + i));
        assertEquals(List.of("h1", "h2", "h3", "h4", "h5"), joiner.chats(5));

        proxy.cut();
        for (int i = 6; i <= 10; i++) host.conn().send(chat("h" + i));
        for (int i = 1; i <= 3; i++) joiner.conn().send(chat("j" + i));

        assertEquals(List.of("h6", "h7", "h8", "h9", "h10"), joiner.chats(5));
        assertEquals(List.of("j1", "j2", "j3"), host.chats(3));
        assertNull(joiner.chats().poll(300, TimeUnit.MILLISECONDS), "nothing twice");
        assertNull(host.chats().poll(100, TimeUnit.MILLISECONDS), "nothing twice");

        assertTrue(host.events().take().startsWith("interrupted ours: "));
        assertEquals("resumed", host.events().take());
        assertTrue(host.conn().isConnected());
        assertTrue(joiner.conn().isConnected());
        assertEquals(1, server.registry().matchCount());
    }

    @Test
    void aPlayerWhoQuitsWhileCutOffIsGoneForTheirOpponentAtOnce() throws Exception {
        GameConnection hostConn = open(proxy.port(), "Host");
        hostConn.send(RemoteLobbyExchange.createAction("Den", "", false, false));
        assertEquals(ActionType.LOBBY_SETTINGS, hostConn.receiveSync().type());
        GameConnection joinerConn = open(server.port(), "Joiner");
        joinerConn.send(RemoteLobbyExchange.joinAction("Den", ""));
        assertEquals(ActionType.LOBBY_SETTINGS, joinerConn.receiveSync().type());
        hostConn.send(deck("deck-a", "1-001H"));
        joinerConn.send(deck("deck-b", "2-002R"));
        RemoteLobbyExchange.RemoteMatch hostMatch = RemoteLobbyExchange.awaitMatch(hostConn, IGNORE);
        RemoteLobbyExchange.RemoteMatch joinerMatch = RemoteLobbyExchange.awaitMatch(joinerConn, IGNORE);

        AtomicBoolean shut = new AtomicBoolean(true);
        Side host = start(hostConn, "Host", hostMatch, way -> new GatedRejoin(way, shut));
        Side joiner = start(joinerConn, "Joiner", joinerMatch, way -> way);
        host.conn().send(chat("hello"));
        assertEquals(List.of("hello"), joiner.chats(1));

        proxy.cut();
        assertTrue(host.events().take().startsWith("interrupted ours: "));
        assertTrue(joiner.events().take().startsWith("interrupted theirs: "), "the relay holds the seat");

        Thread carrying = host.conn().leave(GameAction.of(ActionType.DISCONNECT,
                new JSONObject().put("reason", "Player left")));
        assertNotNull(carrying);
        assertEquals("ended: Player left", joiner.events().poll(10, TimeUnit.SECONDS),
                "told why, rather than waiting out the seat's grace period");
        carrying.join(5_000);
        assertFalse(carrying.isAlive());
        assertEquals(0, server.registry().matchCount());
        assertNull(host.events().poll(200, TimeUnit.MILLISECONDS), "the host chose to go: no report");
    }

    /** Readies {@code conn} for play as the app does once its match has started, and starts it. */
    private Side start(GameConnection conn, String username, RemoteLobbyExchange.RemoteMatch match) {
        return start(conn, username, match, way -> way);
    }

    /** As above, with its way back wrapped by {@code wayBack}. */
    private Side start(GameConnection conn, String username, RemoteLobbyExchange.RemoteMatch match,
                       UnaryOperator<GameConnection.Rejoin> wayBack) {
        GameAction resume = match.resumeAction();
        assertNotNull(resume, "both clients rejoin, so the match has a secret");
        conn.enableRejoin(wayBack.apply(new RejoinDialer(LOOPBACK, server.port(), hello(username), resume, false)));
        conn.setRejoinTimings(10_000, 100);
        BlockingQueue<String> chats = new LinkedBlockingQueue<>();
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        conn.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) {
                if (action.type() == ActionType.CHAT) chats.add(action.payload().getString("message"));
            }
            @Override public void onDisconnected(String reason) { events.add("ended: " + reason); }
            @Override public void onInterrupted(boolean ourEnd, String reason) {
                events.add("interrupted " + (ourEnd ? "ours" : "theirs") + ": " + reason);
            }
            @Override public void onResumed() { events.add("resumed"); }
        });
        conn.start();
        return new Side(conn, chats, events);
    }
}
