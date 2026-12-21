package shufflingway.net;

import org.json.JSONObject;

import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/**
 * A LAN host's way back into a game after a drop. There is no server to dial, so the host listens
 * on its port again for the joiner to dial it ({@link RejoinDialer}), and takes back only a caller
 * that names the match and its secret. Anyone else who calls meanwhile is told a game is under way
 * here and turned away, and the host goes on listening.
 *
 * <p>The port is opened when the link drops and closed once it is back ({@link #stop()}), so
 * between drops the host listens for no one.
 */
public final class RejoinAcceptor implements GameConnection.Rejoin {

    /** How long one wait for the joiner lasts; the connection then waits again, until its window ends. */
    static final int ACCEPT_WAIT_MS = 5_000;
    /** How long a caller has, once connected, to say it is the joiner coming back. */
    static final int ANSWER_TIMEOUT_MS = 5_000;

    /** What a caller other than the joiner is told. */
    static final String IN_PROGRESS = "A game is already in progress on this host";
    /** What a caller with the wrong match or secret is told. */
    static final String NOT_REJOINABLE = "That game cannot be rejoined";

    private final int port;
    private final String matchId;
    private final String secret;
    private final GameAction hello;
    /** Open from a drop until the link is back. Guarded by this. */
    private ServerSocket listening;

    /**
     * @param port    the port the lobby was hosted on, which the joiner dials
     * @param matchId the match's id, as GAME_SETUP gave it to the joiner
     * @param secret  the match's secret, likewise
     * @param hello   the HELLO this host answered the joiner's with in the lobby
     */
    public RejoinAcceptor(int port, String matchId, String secret, GameAction hello) {
        this.port = port;
        this.matchId = matchId;
        this.secret = secret;
        this.hello = hello;
    }

    @Override
    public boolean direct() {
        return true;
    }

    /**
     * Takes the joiner back. A joiner who has left while apart says goodbye instead
     * ({@link RemoteLobbyExchange#GOODBYE}), which ends the game with its reason.
     */
    @Override
    public GameConnection.Link reconnect() throws IOException {
        Socket socket = listen().accept();
        try {
            GameConnection.Link link = GameConnection.Link.open(socket);
            GameAction resume = greet(link);
            if (resume == null) throw new IOException("turned away a caller who was not the joiner");
            String goodbye = resume.payload().optString(RemoteLobbyExchange.GOODBYE, "");
            if (!goodbye.isEmpty()) {
                socket.shutdownOutput();
                throw new GameConnection.RejoinRefused(ChatText.clean(goodbye, 200));
            }
            link.writer().println(GameAction.of(ActionType.RESUMED).serialize());
            socket.setSoTimeout(0);
            return link;
        } catch (IOException | RuntimeException e) {
            try { socket.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /**
     * Answers a caller's HELLO, and returns its RESUME of this match; or turns away anyone else,
     * and returns {@code null}.
     */
    private GameAction greet(GameConnection.Link link) throws IOException {
        link.socket().setSoTimeout(ANSWER_TIMEOUT_MS);
        String first = link.reader().readLine();
        if (first == null || GameAction.deserialize(first).type() != ActionType.HELLO)
            throw new IOException("a caller did not say HELLO");
        link.writer().println(hello.serialize());

        GameAction resume;
        try {
            String second = link.reader().readLine();
            resume = second == null ? null : GameAction.deserialize(second);
        } catch (SocketTimeoutException quiet) {
            resume = null;   // someone else, waiting for the lobby a host would open
        }
        if (resume == null || resume.type() != ActionType.RESUME) {
            turnAway(link, IN_PROGRESS, false);
            return null;
        }
        if (!isThisMatch(resume.payload())) {
            turnAway(link, NOT_REJOINABLE, true);
            return null;
        }
        return resume;
    }

    /**
     * The host has left while apart: listens, for at most {@code timeoutMs}, for the joiner's
     * next redial, and turns it away with {@code goodbye}'s reason, marked final so that it stops.
     * The joiner redials every few seconds, so one usually comes in time.
     */
    @Override
    public void farewell(GameAction goodbye, long timeoutMs) throws IOException {
        String reason = goodbye.payload().optString("reason", "they left the game");
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        try (ServerSocket ss = bindBefore(deadline)) {
            if (ss == null) return;
            while (true) {
                long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (left <= 0) return;
                ss.setSoTimeout((int) left);
                Socket socket;
                try {
                    socket = ss.accept();
                } catch (SocketTimeoutException noOneCame) {
                    return;
                }
                try (socket) {
                    GameConnection.Link link = GameConnection.Link.open(socket);
                    if (greet(link) != null) {
                        turnAway(link, reason, true);
                        return;
                    }
                } catch (IOException | RuntimeException oneCaller) {
                    // Not the joiner, or not able to say so; listen on.
                }
            }
        }
    }

    /**
     * Opens the port for {@link #farewell}, trying again while it is still held (a wait in
     * {@link #reconnect} may only now be letting go of it); {@code null} past the deadline.
     */
    private ServerSocket bindBefore(long deadline) throws IOException {
        while (true) {
            try {
                return new ServerSocket(port);
            } catch (BindException held) {
                if (System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100) - deadline >= 0) return null;
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    return null;
                }
            }
        }
    }

    private boolean isThisMatch(JSONObject resume) {
        return matchId.equals(resume.optString("matchId"))
                && RemoteLobbyExchange.SEAT_JOINER.equals(resume.optString("seat"))
                && MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),
                        resume.optString("secret").getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Says why, and closes. A refusal marked final ({@link RemoteLobbyExchange#REFUSED}) stops the
     * caller trying: it is the joiner's own match, which will never take that secret.
     */
    private static void turnAway(GameConnection.Link link, String reason, boolean refused) {
        JSONObject p = new JSONObject().put("reason", reason);
        if (refused) p.put(RemoteLobbyExchange.REJOIN, RemoteLobbyExchange.REFUSED);
        link.writer().println(GameAction.of(ActionType.DISCONNECT, p).serialize());
        try {
            link.socket().shutdownOutput();
        } catch (IOException ignored) {
            // Closing anyway.
        }
    }

    /** The listening socket, opened on the first wait after a drop. */
    private synchronized ServerSocket listen() throws IOException {
        if (listening == null) {
            ServerSocket ss = new ServerSocket(port);
            ss.setSoTimeout(ACCEPT_WAIT_MS);
            listening = ss;
        }
        return listening;
    }

    @Override
    public synchronized void stop() {
        if (listening == null) return;
        try {
            listening.close();
        } catch (IOException ignored) {
            // Nothing left to release.
        }
        listening = null;
    }
}
