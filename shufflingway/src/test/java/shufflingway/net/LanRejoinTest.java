package shufflingway.net;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Rejoining a LAN game, where there is no server: the joiner dials the host again
 * ({@link RejoinDialer}), and the host listens on its lobby's port for it
 * ({@link RejoinAcceptor}), taking back only a caller with the match's secret.
 */
@Timeout(30)
class LanRejoinTest {

    private static final String LOOPBACK = InetAddress.getLoopbackAddress().getHostAddress();

    private final List<AutoCloseable> toClose = new ArrayList<>();

    @AfterEach
    void closeAll() throws Exception {
        for (AutoCloseable c : toClose) c.close();
    }

    private static GameAction hello(boolean host) {
        return GameAction.of(ActionType.HELLO, new JSONObject()
                .put("version", "1.2.3").put("cardChecksum", "abc123")
                .put(RemoteLobbyExchange.REJOIN, true)
                .put("from", host ? "host" : "joiner"));
    }

    private static GameAction chat(String text) {
        return GameAction.of(ActionType.CHAT, new JSONObject().put("message", text));
    }

    // ---------------------------------------------------------------------------------------------
    // A whole game's link, cut and rejoined
    // ---------------------------------------------------------------------------------------------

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

    private Side start(GameConnection conn, GameConnection.Rejoin rejoin) {
        toClose.add(conn::close);
        conn.enableRejoin(rejoin);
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

    /** A LAN game under way: the host's lobby port, and the joiner's link through a proxy to cut. */
    private record Game(Side host, Side joiner, CuttableProxy proxy, int port) {}

    /**
     * Starts a LAN game as the lobby would: a joiner connects, and the host's port is closed once
     * it is in. The joiner's route runs through a proxy the test can cut; its rejoin dials the
     * host's port itself.
     *
     * @param joinerWay wraps the joiner's way back, or returns it as it is
     */
    private Game startGame(UnaryOperator<GameConnection.Rejoin> joinerWay) throws IOException {
        ServerSocket lobby = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        int port = lobby.getLocalPort();
        CuttableProxy proxy = new CuttableProxy(port);
        toClose.add(proxy);
        Socket joinerSocket = new Socket(LOOPBACK, proxy.port());
        Socket hostSocket = lobby.accept();
        lobby.close();

        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        Side host = start(new GameConnection(hostSocket, 100, 3_000),
                new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true)));
        Side joiner = start(new GameConnection(joinerSocket, 100, 3_000),
                joinerWay.apply(new RejoinDialer(LOOPBACK, port, hello(false),
                        RemoteLobbyExchange.resumeAction(ticket.matchId(), ticket.secret(), RemoteLobbyExchange.SEAT_JOINER),
                        true)));
        return new Game(host, joiner, proxy, port);
    }

    @Test
    void aCutLinkIsRejoinedByTheJoinerDialingTheHostBack() throws Exception {
        Game game = startGame(way -> way);
        Side host = game.host();
        Side joiner = game.joiner();
        CuttableProxy proxy = game.proxy();
        int port = game.port();

        for (int i = 1; i <= 5; i++) host.conn().send(chat("h" + i));
        assertEquals(List.of("h1", "h2", "h3", "h4", "h5"), joiner.chats(5));

        proxy.cut();
        for (int i = 6; i <= 10; i++) host.conn().send(chat("h" + i));
        for (int i = 1; i <= 3; i++) joiner.conn().send(chat("j" + i));

        assertEquals(List.of("h6", "h7", "h8", "h9", "h10"), joiner.chats(5));
        assertEquals(List.of("j1", "j2", "j3"), host.chats(3));
        assertNull(joiner.chats().poll(300, TimeUnit.MILLISECONDS), "nothing twice");
        assertNull(host.chats().poll(100, TimeUnit.MILLISECONDS), "nothing twice");

        for (Side s : List.of(host, joiner)) {
            assertTrue(s.events().take().startsWith("interrupted ours: "));
            assertEquals("resumed", s.events().take(), "no server to say so: back the moment the link is");
        }

        joiner.conn().send(chat("still listening?"));
        assertEquals(List.of("still listening?"), host.chats(1));
        assertThrows(ConnectException.class, () -> new Socket(LOOPBACK, port).close(),
                "the host stops listening once its joiner is back");
    }

    // ---------------------------------------------------------------------------------------------
    // Leaving while apart
    // ---------------------------------------------------------------------------------------------

    private static GameAction playerLeft() {
        return GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Player left"));
    }

    @Test
    void aJoinerWhoLeavesWhileApartEndsTheHostsGameAtOnce() throws Exception {
        AtomicBoolean shut = new AtomicBoolean(true);
        Game game = startGame(way -> new GatedRejoin(way, shut));
        game.proxy().cut();
        for (Side s : List.of(game.host(), game.joiner()))
            assertTrue(s.events().take().startsWith("interrupted ours: "));

        Thread carrying = game.joiner().conn().leave(playerLeft());
        assertNotNull(carrying);
        assertEquals("ended: Player left", game.host().events().poll(10, TimeUnit.SECONDS),
                "told why, well inside its rejoin window");
        carrying.join(5_000);
        assertFalse(carrying.isAlive(), "the goodbye is done once it has landed");
        assertNull(game.joiner().events().poll(300, TimeUnit.MILLISECONDS), "the joiner chose to go: no report");
        assertThrows(ConnectException.class, () -> new Socket(LOOPBACK, game.port()).close(),
                "the host stops listening");
    }

    @Test
    void aHostWhoLeavesWhileApartTurnsTheJoinersNextRedialAway() throws Exception {
        AtomicBoolean shut = new AtomicBoolean(true);
        Game game = startGame(way -> new GatedRejoin(way, shut));
        game.proxy().cut();
        for (Side s : List.of(game.host(), game.joiner()))
            assertTrue(s.events().take().startsWith("interrupted ours: "));

        Thread carrying = game.host().conn().leave(playerLeft());
        assertNotNull(carrying);
        shut.set(false);
        assertEquals("ended: Player left", game.joiner().events().poll(10, TimeUnit.SECONDS));
        carrying.join(5_000);
        assertFalse(carrying.isAlive(), "the goodbye is done once it has been said");
        assertNull(game.host().events().poll(300, TimeUnit.MILLISECONDS), "the host chose to go: no report");
        assertThrows(ConnectException.class, () -> new Socket(LOOPBACK, game.port()).close(),
                "the host stops listening");
    }

    // ---------------------------------------------------------------------------------------------
    // The host's listener, alone
    // ---------------------------------------------------------------------------------------------

    /** A port nothing is listening on, for an acceptor to open. */
    private static int freePort() throws IOException {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return ss.getLocalPort();
        }
    }

    private CompletableFuture<GameConnection.Link> waitingFor(RejoinAcceptor acceptor) {
        toClose.add(acceptor::stop);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return acceptor.reconnect();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    /** A bare client of {@code port}, dialing until the acceptor has opened it. */
    private Socket call(int port) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            try {
                Socket s = new Socket(LOOPBACK, port);
                s.setSoTimeout(5_000);
                toClose.add(s);
                return s;
            } catch (ConnectException notYet) {
                if (System.nanoTime() > deadline) throw notYet;
                Thread.sleep(20);
            }
        }
    }

    private static void say(Socket s, GameAction... actions) throws IOException {
        PrintWriter w = new PrintWriter(s.getOutputStream(), true, StandardCharsets.UTF_8);
        for (GameAction a : actions) w.println(a.serialize());
    }

    private static BufferedReader reader(Socket s) throws IOException {
        return new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
    }

    @Test
    void someoneElseCallingIsToldAGameIsUnderWayAndTheHostListensOn() throws Exception {
        int port = freePort();
        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        RejoinAcceptor acceptor = new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true));

        CompletableFuture<GameConnection.Link> first = waitingFor(acceptor);
        Socket stranger = call(port);
        say(stranger, hello(false), RemoteLobbyExchange.listAction());
        BufferedReader in = reader(stranger);
        assertEquals(ActionType.HELLO, GameAction.deserialize(in.readLine()).type());
        GameAction away = GameAction.deserialize(in.readLine());
        assertEquals(ActionType.DISCONNECT, away.type());
        assertEquals(RejoinAcceptor.IN_PROGRESS, away.payload().getString("reason"));
        assertFalse(away.payload().has(RemoteLobbyExchange.REJOIN), "nothing of theirs to stop rejoining");
        ExecutionException failed = assertThrows(ExecutionException.class, () -> first.get(5, TimeUnit.SECONDS));
        assertInstanceOf(IOException.class, failed.getCause(), "a failed attempt; the connection waits again");

        CompletableFuture<GameConnection.Link> second = waitingFor(acceptor);
        Socket joiner = call(port);
        say(joiner, hello(false),
                RemoteLobbyExchange.resumeAction(ticket.matchId(), ticket.secret(), RemoteLobbyExchange.SEAT_JOINER));
        BufferedReader jin = reader(joiner);
        assertEquals(ActionType.HELLO, GameAction.deserialize(jin.readLine()).type());
        assertEquals(ActionType.RESUMED, GameAction.deserialize(jin.readLine()).type());
        assertNotNull(second.get(5, TimeUnit.SECONDS));
    }

    @Test
    void aCallerWithTheWrongSecretIsRefusedForGood() throws Exception {
        int port = freePort();
        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        RejoinAcceptor acceptor = new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true));

        CompletableFuture<GameConnection.Link> waiting = waitingFor(acceptor);
        Socket caller = call(port);
        say(caller, hello(false), RemoteLobbyExchange.resumeAction(ticket.matchId(),
                LobbyExchange.RejoinTicket.fresh().secret(), RemoteLobbyExchange.SEAT_JOINER));
        BufferedReader in = reader(caller);
        assertEquals(ActionType.HELLO, GameAction.deserialize(in.readLine()).type());
        GameAction refused = GameAction.deserialize(in.readLine());
        assertEquals(ActionType.DISCONNECT, refused.type());
        assertEquals(RejoinAcceptor.NOT_REJOINABLE, refused.payload().getString("reason"));
        assertEquals(RemoteLobbyExchange.REFUSED, refused.payload().getString(RemoteLobbyExchange.REJOIN));
        assertThrows(ExecutionException.class, () -> waiting.get(5, TimeUnit.SECONDS));
    }

    @Test
    void aJoinersGoodbyeEndsTheWaitWithItsReason() throws Exception {
        int port = freePort();
        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        RejoinAcceptor acceptor = new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true));
        CompletableFuture<GameConnection.Link> waiting = waitingFor(acceptor);

        RejoinDialer joiner = new RejoinDialer(LOOPBACK, port, hello(false),
                RemoteLobbyExchange.resumeAction(ticket.matchId(), ticket.secret(), RemoteLobbyExchange.SEAT_JOINER), true);
        CompletableFuture<Void> saying = CompletableFuture.runAsync(() -> {
            try {
                joiner.farewell(playerLeft(), 5_000);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
        ExecutionException ended = assertThrows(ExecutionException.class, () -> waiting.get(5, TimeUnit.SECONDS));
        GameConnection.RejoinRefused refused = assertInstanceOf(GameConnection.RejoinRefused.class, ended.getCause(),
                "final: the joiner is not coming back");
        assertEquals("Player left", refused.getMessage());
        saying.get(2, TimeUnit.SECONDS);
    }

    @Test
    void aHostsGoodbyeIsTheAnswerToTheJoinersNextDial() throws Exception {
        int port = freePort();
        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        RejoinAcceptor acceptor = new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true));
        CompletableFuture<Void> saying = CompletableFuture.runAsync(() -> {
            try {
                acceptor.farewell(playerLeft(), 5_000);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });

        RejoinDialer joiner = new RejoinDialer(LOOPBACK, port, hello(false),
                RemoteLobbyExchange.resumeAction(ticket.matchId(), ticket.secret(), RemoteLobbyExchange.SEAT_JOINER), true);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        GameConnection.RejoinRefused refused = null;
        while (refused == null) {
            try {
                joiner.reconnect().close();
                fail("taken back by a host that has left");
            } catch (GameConnection.RejoinRefused r) {
                refused = r;
            } catch (ConnectException notYet) {
                if (System.nanoTime() > deadline) throw notYet;
                Thread.sleep(20);
            }
        }
        assertEquals("Player left", refused.getMessage());
        saying.get(2, TimeUnit.SECONDS);
        assertThrows(ConnectException.class, () -> new Socket(LOOPBACK, port).close(), "and the port is closed");
    }

    @Test
    void aHostsGoodbyeWithNoOneCallingGivesUpAtItsTimeout() throws Exception {
        int port = freePort();
        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        RejoinAcceptor acceptor = new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true));
        long start = System.nanoTime();
        acceptor.farewell(playerLeft(), 300);
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(tookMs >= 250 && tookMs < 2_000, "took " + tookMs + " ms");
        assertThrows(ConnectException.class, () -> new Socket(LOOPBACK, port).close());
    }

    @Test
    void stoppingClosesThePortAndEndsTheWait() throws Exception {
        int port = freePort();
        LobbyExchange.RejoinTicket ticket = LobbyExchange.RejoinTicket.fresh();
        RejoinAcceptor acceptor = new RejoinAcceptor(port, ticket.matchId(), ticket.secret(), hello(true));
        CompletableFuture<GameConnection.Link> waiting = waitingFor(acceptor);
        Thread.sleep(200);   // into its wait
        acceptor.stop();
        assertThrows(ExecutionException.class, () -> waiting.get(2, TimeUnit.SECONDS),
                "ended well before its own " + RejoinAcceptor.ACCEPT_WAIT_MS + " ms wait would have");
        assertThrows(ConnectException.class, () -> new Socket(LOOPBACK, port).close());
    }
}
