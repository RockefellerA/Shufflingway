package shufflingway.net;

import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

/**
 * The way back into a game after a drop for a client that dials: a relay player, or a LAN game's
 * joiner. It dials again, says HELLO as the lobby did, and asks for this player's seat with RESUME.
 * The far side answers HELLO, then RESUMED.
 *
 * <p>A relay then says PEER_BACK once the opponent is connected too. A LAN host ({@link
 * RejoinAcceptor}) is the opponent, so a link to it is {@link #direct()}.
 */
public final class RejoinDialer implements GameConnection.Rejoin {

    static final int CONNECT_TIMEOUT_MS = 10_000;
    /** How long the far side has to answer, once connected. */
    static final int ANSWER_TIMEOUT_MS = 15_000;

    private final String host;
    private final int port;
    private final GameAction hello;
    private final GameAction resume;
    private final boolean direct;

    /**
     * @param hello  the HELLO the lobby sent
     * @param resume the match's RESUME ({@link RemoteLobbyExchange#resumeAction})
     * @param direct whether {@code host} is the opponent itself rather than a relay
     */
    public RejoinDialer(String host, int port, GameAction hello, GameAction resume, boolean direct) {
        this.host = host;
        this.port = port;
        this.hello = hello;
        this.resume = resume;
        this.direct = direct;
    }

    @Override
    public boolean direct() {
        return direct;
    }

    @Override
    public GameConnection.Link reconnect() throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(ANSWER_TIMEOUT_MS);
            GameConnection.Link link = GameConnection.Link.open(socket);
            link.writer().println(hello.serialize());
            link.writer().println(resume.serialize());
            while (true) {
                String line = link.reader().readLine();
                if (line == null) throw new IOException("the connection was closed before they answered");
                GameAction answer = GameAction.deserialize(line);
                switch (answer.type()) {
                    case RESUMED -> {
                        socket.setSoTimeout(0);
                        return link;
                    }
                    case HELLO -> {
                        if (!answer.payload().optBoolean(RemoteLobbyExchange.REJOIN, false))
                            throw new GameConnection.RejoinRefused("they no longer offer rejoining a game");
                    }
                    case DISCONNECT -> {
                        String reason = answer.payload().optString("reason", "they refused");
                        if (RemoteLobbyExchange.REFUSED.equals(answer.payload().optString(RemoteLobbyExchange.REJOIN)))
                            throw new GameConnection.RejoinRefused(reason);
                        throw new IOException(reason);
                    }
                    // A PING, or a message the opponent sent the moment the seat was theirs again:
                    // dropped, and sent again after the SYNC that follows.
                    default -> { }
                }
            }
        } catch (IOException | RuntimeException e) {
            try { socket.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /** The pause between two tries at reaching the far side to say goodbye. */
    static final long FAREWELL_PAUSE_MS = 500;

    /**
     * Dials once more, if it can get through in time, with the RESUME carrying {@code goodbye}'s
     * reason ({@link RemoteLobbyExchange#GOODBYE}): the far side ends the game with it rather
     * than putting this player back, and closes. Only dialing is tried again; once the goodbye is
     * sent, whatever follows ends the attempt.
     */
    @Override
    public void farewell(GameAction goodbye, long timeoutMs) throws IOException {
        JSONObject p = new JSONObject(resume.payload().toString())
                .put(RemoteLobbyExchange.GOODBYE, goodbye.payload().optString("reason", "they left the game"));
        GameAction last = GameAction.of(ActionType.RESUME, p);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (left <= 0) return;
            try (Socket socket = new Socket()) {
                try {
                    socket.connect(new InetSocketAddress(host, port), (int) left);
                } catch (IOException notThrough) {
                    if (left <= FAREWELL_PAUSE_MS) return;
                    try {
                        Thread.sleep(FAREWELL_PAUSE_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                    continue;
                }
                socket.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
                GameConnection.Link link = GameConnection.Link.open(socket);
                link.writer().println(hello.serialize());
                link.writer().println(last.serialize());
                socket.shutdownOutput();
                // Read to the end, so that the goodbye has landed before this side closes: closed
                // with an answer unread, the connection could be reset, and a reset can throw
                // the goodbye away at the far side.
                while (link.reader().readLine() != null) { }
                return;
            }
        }
    }
}
