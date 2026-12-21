package shufflingway.net;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The transport's own behaviour: the heartbeat, and when a connection says it has ended.
 *
 * <p>The far end is a bare socket the test writes lines to, so it can beat, fall silent, or send
 * what no client would, on cue. Timings are a few hundred milliseconds rather than the real
 * seconds; what is asserted is the order of events, not the numbers.
 */
@Timeout(20)
class GameConnectionTest {

    private static final long BEAT_MS    = 50;
    private static final long SILENCE_MS = 400;

    private ServerSocket listener;
    private Socket farEnd;
    private GameConnection near;

    private final BlockingQueue<GameAction> received = new ArrayBlockingQueue<>(64);
    private final BlockingQueue<String> ended = new ArrayBlockingQueue<>(8);

    @BeforeEach
    void connect() throws IOException {
        listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Socket nearSide = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        farEnd = listener.accept();
        near = new GameConnection(nearSide, BEAT_MS, SILENCE_MS);
        near.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) { received.add(action); }
            @Override public void onDisconnected(String reason) { ended.add(String.valueOf(reason)); }
        });
    }

    @AfterEach
    void close() throws IOException {
        near.close();
        farEnd.close();
        listener.close();
    }

    private void farSends(GameAction action) throws IOException {
        farSendsRaw(action.serialize());
    }

    private void farSendsRaw(String line) throws IOException {
        OutputStream out = farEnd.getOutputStream();
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static GameAction chat(String text) {
        return GameAction.of(ActionType.CHAT, new JSONObject().put("message", text));
    }

    @Test
    void aStartedConnectionBeats() throws IOException {
        near.start();
        farEnd.setSoTimeout(2_000);
        BufferedReader in = new BufferedReader(new InputStreamReader(farEnd.getInputStream(), StandardCharsets.UTF_8));
        assertEquals(ActionType.PING, GameAction.deserialize(in.readLine()).type(),
                "a PING goes out with nothing else to say: that is what keeps a router from forgetting the route");
        assertEquals(ActionType.PING, GameAction.deserialize(in.readLine()).type(), "and goes on going out");
    }

    @Test
    void pingsNeverReachTheGame() throws Exception {
        near.start();
        farSends(GameAction.of(ActionType.PING));
        farSends(chat("hello"));
        GameAction first = received.poll(2, TimeUnit.SECONDS);
        assertNotNull(first);
        assertEquals(ActionType.CHAT, first.type(),
                "the game would log a PING as an unsupported action every few seconds");
    }

    @Test
    void aFarSideThatBeatsAndThenFallsSilentIsGivenUp() throws Exception {
        near.start();
        farSends(GameAction.of(ActionType.PING));
        // ...and then nothing, while the socket stays open: a dropped link, as this end sees it.
        String reason = ended.poll(5, TimeUnit.SECONDS);
        assertNotNull(reason, "nothing ever closed the socket, so only the silence can end the wait");
        assertTrue(reason.startsWith("no word from them"), reason);
        assertFalse(near.isConnected());
    }

    @Test
    void aFarSideThatNeverBeatsIsNeverTimedOut() throws Exception {
        near.start();
        // An older relay drops PINGs in a match, so the opponent's never arrive.
        assertNull(ended.poll(SILENCE_MS * 3, TimeUnit.MILLISECONDS),
                "without a PING to go by, a quiet opponent is only a quiet opponent");
        assertTrue(near.isConnected());
    }

    @Test
    void twoEndsThatBothBeatKeepEachOtherAlive() throws Exception {
        GameConnection far = new GameConnection(farEnd, BEAT_MS, SILENCE_MS);
        BlockingQueue<String> farEnded = new ArrayBlockingQueue<>(1);
        far.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) { }
            @Override public void onDisconnected(String reason) { farEnded.add(reason); }
        });
        near.start();
        far.start();
        try {
            assertNull(ended.poll(SILENCE_MS * 3, TimeUnit.MILLISECONDS),
                    "neither side has anything to say, and neither may take that for a drop");
            assertNull(farEnded.poll(10, TimeUnit.MILLISECONDS));
        } finally {
            far.close();
        }
    }

    @Test
    void aGoodbyesReasonIsWhatTheCloseBehindItReports() throws Exception {
        // A connection that does not beat: a PING written into the closed socket would draw a
        // reset, and a reset can throw away the goodbye before it is read, which no client can
        // prevent and this test is not about.
        Socket quietSide = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        try (Socket quietFar = listener.accept()) {
            GameConnection quiet = new GameConnection(quietSide, 0, SILENCE_MS);
            BlockingQueue<GameAction> heard = new ArrayBlockingQueue<>(4);
            BlockingQueue<String> quietEnded = new ArrayBlockingQueue<>(4);
            quiet.addListener(new ConnectionListener() {
                @Override public void onActionReceived(GameAction action) { heard.add(action); }
                @Override public void onDisconnected(String reason) { quietEnded.add(reason); }
            });
            quiet.start();
            OutputStream out = quietFar.getOutputStream();
            out.write((GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Player left"))
                    .serialize() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            quietFar.close();
            GameAction goodbye = heard.poll(2, TimeUnit.SECONDS);
            assertNotNull(goodbye);
            assertEquals(ActionType.DISCONNECT, goodbye.type());
            assertEquals("Player left", quietEnded.poll(2, TimeUnit.SECONDS),
                    "the close itself carries no reason; the goodbye in front of it does");
            quiet.close();
        }
    }

    @Test
    void closingThisEndIsNotReportedBackToIt() throws Exception {
        near.start();
        near.close();
        assertNull(ended.poll(SILENCE_MS, TimeUnit.MILLISECONDS),
                "this side chose to leave and already knows it; a second notice would say the opponent left");
    }

    @Test
    void anUnreadableMessageEndsTheConnectionWithAReason() throws Exception {
        near.start();
        farSendsRaw("{\"type\":\"NO_SUCH_ACTION\",\"payload\":{}}");
        String reason = ended.poll(2, TimeUnit.SECONDS);
        assertNotNull(reason, "the reader used to die here with no one told, and the game waited on it for good");
        assertTrue(reason.contains("cannot read"), reason);
    }

    @Test
    void aDropIsReportedOnce() throws Exception {
        near.start();
        farSends(GameAction.of(ActionType.PING));
        farEnd.close();
        assertNotNull(ended.poll(2, TimeUnit.SECONDS));
        assertNull(ended.poll(SILENCE_MS * 2, TimeUnit.MILLISECONDS),
                "the reader and the heartbeat can both notice; the player is told once");
    }
}
