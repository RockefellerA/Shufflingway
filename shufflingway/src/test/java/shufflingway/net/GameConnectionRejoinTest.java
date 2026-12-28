package shufflingway.net;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A connection that rejoins ({@link GameConnection#enableRejoin}): numbered messages, delivered
 * once and in order; SYNC, and the acks that trim what it keeps; and dialing again after a drop.
 *
 * <p>The far end is a bare socket standing in for the relay and the opponent at once. A rejoin
 * dials the same listener, and the test accepts it as the new far end.
 */
@Timeout(20)
class GameConnectionRejoinTest {

    private static final long BEAT_MS    = 50;
    private static final long SILENCE_MS = 1_000;

    private ServerSocket listener;
    private Socket farEnd;
    private BufferedReader farIn;
    private GameConnection near;

    private final BlockingQueue<GameAction> received = new LinkedBlockingQueue<>();
    /** "interrupted ours|theirs: reason", "resumed", "ended: reason", in the order they came. */
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    private final AtomicInteger dials = new AtomicInteger();

    @BeforeEach
    void connect() throws IOException {
        listener = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
        Socket nearSide = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        acceptFarEnd();
        near = new GameConnection(nearSide, BEAT_MS, SILENCE_MS);
        near.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) { received.add(action); }
            @Override public void onDisconnected(String reason) { events.add("ended: " + reason); }
            @Override public void onInterrupted(boolean ourEnd, String reason) {
                events.add("interrupted " + (ourEnd ? "ours" : "theirs") + ": " + reason);
            }
            @Override public void onResumed() { events.add("resumed"); }
        });
    }

    @AfterEach
    void close() throws IOException {
        near.close();
        farEnd.close();
        listener.close();
    }

    private void acceptFarEnd() throws IOException {
        farEnd = listener.accept();
        farEnd.setSoTimeout(3_000);
        farIn = new BufferedReader(new InputStreamReader(farEnd.getInputStream(), StandardCharsets.UTF_8));
    }

    /** A {@link GameConnection.Rejoin} that dials this test's listener, as a relay would be dialed. */
    private GameConnection.Rejoin dialsBack() {
        return () -> {
            dials.incrementAndGet();
            return GameConnection.Link.open(new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort()));
        };
    }

    private void farSends(GameAction action) throws IOException {
        farSendsRaw(action.serialize());
    }

    /** Sends {@code action} as the far side's message number {@code seq}. */
    private void farSends(long seq, GameAction action) throws IOException {
        farSendsRaw(action.toJson().put("seq", seq).toString());
    }

    private void farSendsRaw(String line) throws IOException {
        OutputStream out = farEnd.getOutputStream();
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** The next line the far end reads, PINGs skipped. */
    private JSONObject farReads() throws IOException {
        while (true) {
            String line = farIn.readLine();
            assertNotNull(line, "the near end closed");
            JSONObject obj = new JSONObject(line);
            if (!"PING".equals(obj.getString("type"))) return obj;
        }
    }

    /** Asserts the far end reads nothing but PINGs for {@code ms}. */
    private void farReadsNothingFor(long ms) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        farEnd.setSoTimeout(50);
        try {
            while (System.nanoTime() < deadline) {
                try {
                    String line = farIn.readLine();
                    assertNotNull(line, "the near end closed");
                    assertEquals("PING", new JSONObject(line).getString("type"), line);
                } catch (SocketTimeoutException quiet) {
                    // Nothing yet: as it should be.
                }
            }
        } finally {
            farEnd.setSoTimeout(3_000);
        }
    }

    private static GameAction chat(String text) {
        return GameAction.of(ActionType.CHAT, new JSONObject().put("message", text));
    }

    private static void assertChat(JSONObject obj, long seq, String text) {
        assertEquals("CHAT", obj.getString("type"), obj.toString());
        assertEquals(seq, obj.getLong("seq"), obj.toString());
        assertEquals(text, obj.getJSONObject("payload").getString("message"));
    }

    private static void assertSync(JSONObject obj, long received) {
        assertEquals("SYNC", obj.getString("type"), obj.toString());
        assertFalse(obj.has("seq"), "a SYNC is the transport's, never numbered");
        assertEquals(received, obj.getJSONObject("payload").getLong("received"));
    }

    private String nextEvent() throws InterruptedException {
        String e = events.poll(5, TimeUnit.SECONDS);
        assertNotNull(e, "no event came");
        return e;
    }

    private List<String> chatsReceived(int n) throws InterruptedException {
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            GameAction a = received.poll(5, TimeUnit.SECONDS);
            assertNotNull(a, "only " + texts + " arrived");
            texts.add(a.payload().getString("message"));
        }
        return texts;
    }

    // ---------------------------------------------------------------------------------------------
    // Numbering
    // ---------------------------------------------------------------------------------------------

    @Test
    void gameMessagesAreNumberedAndPingsCarryTheAckInstead() throws IOException {
        near.enableRejoin(dialsBack());
        near.start();
        near.send(chat("a"));
        near.send(chat("b"));
        assertChat(farReads(), 1, "a");
        assertChat(farReads(), 2, "b");

        JSONObject ping;
        do {
            ping = new JSONObject(farIn.readLine());
        } while (!"PING".equals(ping.getString("type")));
        assertFalse(ping.has("seq"));
        assertEquals(0, ping.getJSONObject("payload").getLong("ack"), "nothing received yet");
    }

    @Test
    void aConnectionThatDoesNotRejoinNumbersNothing() throws IOException {
        near.start();
        near.send(chat("a"));
        JSONObject obj = farReads();
        assertFalse(obj.has("seq"), "a peer that does not rejoin has no use for it");
    }

    @Test
    void eachMessageIsDeliveredOnceAndInOrder() throws Exception {
        near.enableRejoin(dialsBack());
        near.start();
        farSends(1, chat("one"));
        farSends(1, chat("one"));     // sent again across a drop
        farSends(3, chat("three"));   // past a gap: two was lost
        assertSync(farReads(), 1);
        farSends(2, chat("two"));
        farSends(3, chat("three"));
        assertEquals(List.of("one", "two", "three"), chatsReceived(3));
        assertNull(received.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void anUnnumberedMessageGoesStraightThrough() throws Exception {
        near.enableRejoin(dialsBack());
        near.start();
        farSends(chat("from the server"));
        assertEquals(List.of("from the server"), chatsReceived(1));
    }

    // ---------------------------------------------------------------------------------------------
    // SYNC and acks
    // ---------------------------------------------------------------------------------------------

    @Test
    void aSyncSendsAgainEverythingAfterTheLastOneTheFarSideHas() throws IOException {
        near.enableRejoin(dialsBack());
        near.start();
        for (String s : List.of("a", "b", "c")) near.send(chat(s));
        for (int i = 0; i < 3; i++) farReads();

        farSends(GameAction.of(ActionType.SYNC, new JSONObject().put("received", 1)));
        assertChat(farReads(), 2, "b");
        assertChat(farReads(), 3, "c");
    }

    @Test
    void anAcknowledgedMessageIsNoLongerKept() throws IOException {
        near.enableRejoin(dialsBack());
        near.start();
        for (String s : List.of("a", "b", "c")) near.send(chat(s));
        for (int i = 0; i < 3; i++) farReads();

        farSends(GameAction.of(ActionType.PING, new JSONObject().put("ack", 2)));
        farSends(GameAction.of(ActionType.SYNC, new JSONObject().put("received", 0)));
        assertChat(farReads(), 3, "c");
    }

    // ---------------------------------------------------------------------------------------------
    // The far side's drop (PEER_LOST, PEER_BACK)
    // ---------------------------------------------------------------------------------------------

    @Test
    void whileTheFarSideIsAwayWhatIsSentIsKeptForTheSync() throws Exception {
        near.enableRejoin(dialsBack());
        near.start();
        farSends(GameAction.of(ActionType.PEER_LOST, new JSONObject().put("graceMs", 60_000)));
        assertEquals("interrupted theirs: their connection dropped", nextEvent());
        assertTrue(near.isConnected(), "or the game would stop sending");

        near.send(chat("meanwhile"));
        farReadsNothingFor(300);

        farSends(1, chat("before they went"));
        farSends(GameAction.of(ActionType.PEER_BACK));
        assertSync(farReads(), 1);
        assertEquals("resumed", nextEvent());
        farSends(GameAction.of(ActionType.SYNC, new JSONObject().put("received", 0)));
        assertChat(farReads(), 1, "meanwhile");
    }

    // ---------------------------------------------------------------------------------------------
    // This side's drop
    // ---------------------------------------------------------------------------------------------

    @Test
    void aDroppedLinkIsDialedAgainAndTheGameCarriesOn() throws Exception {
        near.enableRejoin(dialsBack());
        near.setRejoinTimings(5_000, 50);
        near.start();
        farSends(1, chat("before"));
        assertEquals(List.of("before"), chatsReceived(1));
        near.send(chat("a"));
        assertChat(farReads(), 1, "a");

        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        assertTrue(near.isConnected(), "still in the game while it dials");
        near.send(chat("during"));

        acceptFarEnd();
        assertEquals(1, dials.get());
        farSends(GameAction.of(ActionType.PEER_BACK));
        assertSync(farReads(), 1);
        assertEquals("resumed", nextEvent());
        farSends(GameAction.of(ActionType.SYNC, new JSONObject().put("received", 1)));
        assertChat(farReads(), 2, "during");

        farSends(1, chat("before"));
        farSends(2, chat("after"));
        assertEquals(List.of("after"), chatsReceived(1), "\"before\" was had already");
    }

    @Test
    void aDirectLinkCountsTheFarSideBackAtOnceAndAsksForWhatItMissed() throws Exception {
        Semaphore stops = new Semaphore(0);
        near.enableRejoin(new GameConnection.Rejoin() {
            @Override public GameConnection.Link reconnect() throws IOException {
                return dialsBack().reconnect();
            }
            @Override public boolean direct() { return true; }
            @Override public void stop() { stops.release(); }
        });
        near.setRejoinTimings(5_000, 50);
        near.start();
        farSends(1, chat("before"));
        assertEquals(List.of("before"), chatsReceived(1));

        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        acceptFarEnd();
        assertSync(farReads(), 1);   // with no PEER_BACK: there is no server to send one
        assertEquals("resumed", nextEvent());
        // Comes just after "resumed", on the thread that dialed.
        assertTrue(stops.tryAcquire(3, TimeUnit.SECONDS), "told to let go of whatever it held open while rejoining");
        assertEquals(0, stops.availablePermits(), "and only once");
    }

    @Test
    void silenceOnAConnectionThatRejoinsDialsAgainRatherThanEndingTheGame() throws Exception {
        near.enableRejoin(dialsBack());
        near.setRejoinTimings(5_000, 50);
        near.start();
        farSends(GameAction.of(ActionType.PING));
        // ...and then nothing, while the socket stays open.
        String e = nextEvent();
        assertTrue(e.startsWith("interrupted ours: no word from them"), e);
        acceptFarEnd();
        assertEquals(1, dials.get());
    }

    @Test
    void aRefusedRejoinEndsTheGame() throws Exception {
        near.enableRejoin(() -> {
            throw new GameConnection.RejoinRefused("That game has ended");
        });
        near.start();
        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        assertEquals("ended: That game has ended", nextEvent());
        assertFalse(near.isConnected());
    }

    @Test
    void aRejoinThatNeverGetsThroughGivesUpAtTheEndOfItsWindow() throws Exception {
        near.enableRejoin(() -> {
            dials.incrementAndGet();
            throw new IOException("Connection refused");
        });
        near.setRejoinTimings(300, 50);
        near.start();
        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        String e = nextEvent();
        assertTrue(e.startsWith("ended: could not reconnect within"), e);
        assertTrue(e.contains("Connection refused"), e);
        assertTrue(dials.get() > 1, "it tried again in between");
    }

    @Test
    void aGoodbyeEndsTheGameEvenOnAConnectionThatRejoins() throws Exception {
        near.enableRejoin(dialsBack());
        near.start();
        farSends(GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Player left")));
        // Closed once the goodbye is read, as the relay does: closed at once, a PING written into
        // the closed socket can draw a reset that throws the goodbye away unread.
        GameAction goodbye = received.poll(5, TimeUnit.SECONDS);
        assertNotNull(goodbye);
        assertEquals(ActionType.DISCONNECT, goodbye.type());
        farEnd.close();
        assertEquals("ended: Player left", nextEvent());
        assertEquals(0, dials.get(), "the far side chose to go; there is nothing to rejoin");
    }

    @Test
    void closingThisEndStopsARejoin() throws Exception {
        near.enableRejoin(() -> {
            dials.incrementAndGet();
            throw new IOException("Connection refused");
        });
        near.setRejoinTimings(5_000, 50);
        near.start();
        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        near.close();
        Thread.sleep(150);
        int after = dials.get();
        Thread.sleep(300);
        assertEquals(after, dials.get(), "no more dialing once closed");
        assertNull(events.poll(100, TimeUnit.MILLISECONDS), "and no report: this side chose to close");
    }

    // ---------------------------------------------------------------------------------------------
    // Leaving
    // ---------------------------------------------------------------------------------------------

    private static GameAction playerLeft() {
        return GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Player left"));
    }

    /** A rejoin that never gets through, and keeps what it is asked to say on its last try. */
    private GameConnection.Rejoin neverGetsThrough(BlockingQueue<String> farewells) {
        return new GameConnection.Rejoin() {
            @Override public GameConnection.Link reconnect() throws IOException {
                dials.incrementAndGet();
                throw new IOException("Connection refused");
            }
            @Override public void farewell(GameAction goodbye, long timeoutMs) {
                farewells.add(goodbye.type() + " " + goodbye.payload().getString("reason") + " within " + timeoutMs);
            }
        };
    }

    @Test
    void leavingWhileLinkedSaysGoodbyeOnTheLinkAndCloses() throws Exception {
        BlockingQueue<String> farewells = new LinkedBlockingQueue<>();
        near.enableRejoin(neverGetsThrough(farewells));
        near.start();
        assertNull(near.leave(playerLeft()), "nothing left to wait on");
        JSONObject goodbye = farReads();
        assertEquals("DISCONNECT", goodbye.getString("type"));
        assertFalse(goodbye.has("seq"), "a goodbye is the transport's, never numbered");
        assertEquals("Player left", goodbye.getJSONObject("payload").getString("reason"));
        String line;
        while ((line = farIn.readLine()) != null) assertEquals("PING", new JSONObject(line).getString("type"), line);
        assertTrue(farewells.isEmpty());
        assertFalse(near.isConnected());
        assertNull(events.poll(100, TimeUnit.MILLISECONDS), "no report: this side chose to go");
    }

    @Test
    void leavingWhileApartCarriesTheGoodbyeOnOneLastTryAndStopsRejoining() throws Exception {
        BlockingQueue<String> farewells = new LinkedBlockingQueue<>();
        near.enableRejoin(neverGetsThrough(farewells));
        near.setRejoinTimings(5_000, 50);
        near.start();
        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));

        Thread carrying = near.leave(playerLeft());
        assertNotNull(carrying, "the goodbye goes on in the background");
        carrying.join(2_000);
        assertEquals("DISCONNECT Player left within " + GameConnection.FAREWELL_MS,
                farewells.poll(1, TimeUnit.SECONDS));
        assertFalse(near.isConnected());
        Thread.sleep(150);
        int after = dials.get();
        Thread.sleep(300);
        assertEquals(after, dials.get(), "no more dialing once gone");
        assertNull(events.poll(100, TimeUnit.MILLISECONDS), "no report: this side chose to go");
    }

    @Test
    void aDropIsReportedBeforeItsRedialCanEndTheGame() throws Exception {
        BlockingQueue<String> told = new LinkedBlockingQueue<>();
        near.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) { }
            @Override public void onInterrupted(boolean ourEnd, String reason) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                told.add("interrupted");
            }
            @Override public void onDisconnected(String reason) { told.add("ended"); }
        });
        near.enableRejoin(() -> { throw new GameConnection.RejoinRefused("That game has ended"); });
        near.start();
        farEnd.close();
        assertEquals("interrupted", told.poll(5, TimeUnit.SECONDS), "a listener slow to hear of the drop still hears it first");
        assertEquals("ended", told.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void leavingAsTheDropIsReportedStopsTheRedial() throws Exception {
        near.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) { }
            @Override public void onInterrupted(boolean ourEnd, String reason) { near.close(); }
            @Override public void onDisconnected(String reason) { }
        });
        near.enableRejoin(dialsBack());
        near.start();
        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        assertNull(events.poll(300, TimeUnit.MILLISECONDS), "no report: this side chose to go");
        assertEquals(0, dials.get());
    }

    @Test
    void leavingAGameAlreadyOverSaysNothing() throws Exception {
        BlockingQueue<String> farewells = new LinkedBlockingQueue<>();
        near.enableRejoin(new GameConnection.Rejoin() {
            @Override public GameConnection.Link reconnect() throws IOException {
                throw new GameConnection.RejoinRefused("That game has ended");
            }
            @Override public void farewell(GameAction goodbye, long timeoutMs) {
                farewells.add("said");
            }
        });
        near.start();
        farEnd.close();
        assertTrue(nextEvent().startsWith("interrupted ours: "));
        assertEquals("ended: That game has ended", nextEvent());
        assertNull(near.leave(playerLeft()));
        assertNull(farewells.poll(200, TimeUnit.MILLISECONDS), "there was no one left to tell");
    }
}
