package shufflingway.net;

import org.json.JSONObject;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Wraps a connected TCP socket and exchanges {@link GameAction}s as
 * newline-delimited JSON. A daemon reader thread fires listener callbacks
 * for each incoming action; all Swing updates must use
 * {@code SwingUtilities.invokeLater} in the listener.
 *
 * <p><b>Heartbeat.</b> Once {@link #start()}ed, the connection sends a PING every
 * {@link #HEARTBEAT_MS}, whether or not the game has anything to say. That does two jobs:
 *
 * <ul>
 *   <li>It keeps the route open. A home router, a mobile network or a cloud host forgets a TCP
 *       connection that has carried nothing for a while, and a player thinking over a turn is
 *       exactly such a while. Once a route is forgotten, nothing sent on it arrives.</li>
 *   <li>It gives silence a meaning. A far side that is known to beat and then goes quiet for
 *       {@link #SILENCE_TIMEOUT_MS} is gone. No FIN or RST may ever arrive to say so: a dropped
 *       Wi-Fi link, a sleeping laptop and a forgotten route all look like a peer with nothing to
 *       say. Without the heartbeat the reader blocks in {@code readLine} for good, and a client
 *       waiting on its opponent waits for good.</li>
 * </ul>
 *
 * <p>Silence counts only once a PING has arrived. A far side that never beats (an older relay,
 * which drops PINGs in a match, or an older peer) leaves this side working as it always did,
 * instead of treating every quiet half-minute as a disconnect. PINGs belong to the transport and
 * never reach a listener.
 *
 * <p><b>Rejoining.</b> A connection given a {@link Rejoin} ({@link #enableRejoin}) outlives a
 * drop. Each game message it sends carries "seq", its place in this side's stream, and is kept
 * until the far side acknowledges it with the "ack" on its PINGs. When the link fails without a
 * goodbye, the connection dials again through the {@code Rejoin} for up to
 * {@link #REJOIN_WINDOW_MS}, and keeps what the game sends meanwhile. A relay player and a LAN
 * joiner dial ({@link RejoinDialer}); a LAN host listens for its joiner instead
 * ({@link RejoinAcceptor}). Once both sides are connected again (a relay's PEER_BACK, or at once
 * on a direct link), each sends SYNC with the last seq it has from the other, and the other sends
 * everything after it again. The receiver delivers each seq once and in order, so a message that
 * crossed the drop twice is acted on once, and the game never learns there was a drop beyond
 * {@link ConnectionListener#onInterrupted} and {@link ConnectionListener#onResumed}.
 */
public class GameConnection {

    /** How often a started connection sends a PING. */
    public static final long HEARTBEAT_MS = 5_000;

    /**
     * How long a far side that has beaten may then go silent before the connection is given up.
     * Longer than the relay's own limit for a silent player ({@code RelayServer.Limits}): when the
     * opponent's link is the one that died, the relay's explanation arrives first.
     */
    public static final long SILENCE_TIMEOUT_MS = 30_000;

    /**
     * How long a connection that rejoins goes on dialing after a drop before it gives the game up.
     * The relay holds a dropped player's seat as long ({@code RelayServer.Limits.resumeGraceMs}).
     */
    public static final long REJOIN_WINDOW_MS = 120_000;

    /** The pause between two attempts to rejoin. */
    public static final long REDIAL_PAUSE_MS = 3_000;

    /** One TCP connection's streams. A connection that rejoins moves to a new one. */
    public record Link(Socket socket, BufferedReader reader, PrintWriter writer) {

        public static Link open(Socket socket) throws IOException {
            return new Link(socket,
                    new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)),
                    new PrintWriter(new BufferedWriter(
                            new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)), true));
        }

        public void close() {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** The way back into the game after the connection drops. */
    @FunctionalInterface
    public interface Rejoin {
        /**
         * Opens a new connection and has the far side put it back in this game. Returns once the
         * far side has agreed, with the reader at the first line after its agreement.
         *
         * @throws RejoinRefused when the far side will not take this player back: the game is over
         * @throws IOException   for anything else; another attempt follows after a pause
         */
        Link reconnect() throws IOException;

        /**
         * Whether the far side is back in the game the moment {@link #reconnect} returns: a direct
         * connection, with no server between to say when both are there (PEER_BACK). The
         * connection then asks at once for what it missed.
         */
        default boolean direct() {
            return false;
        }

        /**
         * Releases what {@link #reconnect} holds open between attempts, such as a listening
         * socket, and makes one in progress return. Called each time rejoining stops: a link is
         * up, the game is over, or this side closed the connection. A later drop calls
         * {@link #reconnect} again.
         */
        default void stop() {}

        /**
         * Says {@code goodbye} for a player who has left while apart (see {@link #leave}): one
         * last try at reaching the far side, for at most {@code timeoutMs}, that tells it this
         * player has gone rather than putting them back. Called after {@link #stop()}, on a
         * thread of its own. Best effort: it returns quietly if the far side cannot be reached in
         * time, and the far side then waits out its own rejoin window.
         */
        default void farewell(GameAction goodbye, long timeoutMs) throws IOException {}
    }

    /**
     * Rejoining cannot go on, and the game is over: the far side refused this player, or said
     * while the two were apart that it has left. The message is what the listeners are told.
     */
    public static class RejoinRefused extends IOException {
        public RejoinRefused(String reason) {
            super(reason);
        }
    }

    /** The longest a goodbye said while apart ({@link #leave}) may take. */
    public static final long FAREWELL_MS = 5_000;

    /** A numbered message, kept until the far side has it. */
    private record Sent(long seq, String line) {}

    private final List<ConnectionListener> listeners = new CopyOnWriteArrayList<>();
    private final long heartbeatMs;
    private final long silenceMs;
    private final String remoteAddress;

    /** The link in use; {@code null} while dialing again after a drop. Written under this. */
    private volatile Link link;
    /**
     * Counts links, and the gaps between them. A reader, or a failure, from a link this has moved
     * on from is ignored. Written under this.
     */
    private volatile int linkNo;
    /** Set by {@link #enableRejoin}. Written under this. */
    private volatile Rejoin rejoin;

    // Rejoining. Guarded by this.
    private long rejoinWindowMs = REJOIN_WINDOW_MS;
    private long redialPauseMs = REDIAL_PAUSE_MS;
    /** The last seq this side gave a message. */
    private long sentSeq;
    /** Numbered messages the far side has not acknowledged, oldest first. */
    private final Deque<Sent> unacked = new ArrayDeque<>();
    /** Whether the far side is there to hear: false from a drop until both are connected again. */
    private boolean live = true;
    /** Whether the listeners have been told of a drop, and not yet that it is over. */
    private boolean interruptedTold;
    private Thread rejoiner;

    /** Held while a message is checked against {@link #receivedSeq} and handed to the listeners. */
    private final Object deliverLock = new Object();
    /** The last seq delivered from the far side. Written under {@link #deliverLock}. */
    private volatile long receivedSeq;
    /** The {@link #receivedSeq} a SYNC last asked the far side to send after. Under {@link #deliverLock}. */
    private long syncAskedFor = -1;

    /** When a line last arrived, by {@link System#nanoTime()}. */
    private volatile long lastHeardNanos = System.nanoTime();
    /** Whether a PING has arrived, which makes the far side's silence mean it is gone. */
    private volatile boolean farSideBeats;
    /** The reason the far side's DISCONNECT gave, reported again when the close behind it lands. */
    private volatile String goodbyeReason;
    /** Whether {@link #start()} has run: the reader is up, and a failed send has someone to tell. */
    private volatile boolean started;
    /** Set by {@link #close()}. This side ended the connection, so there is no one to tell. */
    private volatile boolean closedHere;
    /** Why this side gave the connection up for good, or {@code null}. */
    private volatile String lostReason;
    private final AtomicBoolean reported = new AtomicBoolean();
    private volatile ScheduledExecutorService heartbeat;

    public GameConnection(Socket socket) throws IOException {
        this(socket, HEARTBEAT_MS, SILENCE_TIMEOUT_MS);
    }

    /**
     * As {@link #GameConnection(Socket)}, on other timings. Tests cannot wait half a minute for a
     * silence.
     *
     * @param heartbeatMs how often to send a PING once started; 0 or less sends none
     * @param silenceMs   how long a far side that has beaten may then stay silent
     */
    public GameConnection(Socket socket, long heartbeatMs, long silenceMs) throws IOException {
        this.heartbeatMs = heartbeatMs;
        this.silenceMs = silenceMs;
        this.link = Link.open(socket);
        this.remoteAddress = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
    }

    /**
     * Adds a listener for what arrives once {@link #start()} has run. Its
     * {@link ConnectionListener#onDisconnected} is called at most once, and only for an end this
     * side did not choose: never after {@link #close()}.
     */
    public void addListener(ConnectionListener listener) {
        listeners.add(listener);
    }

    /**
     * Lets this connection outlive a drop: see the class comment. Call once both sides are known
     * to rejoin (for a relay match, a GAME_SETUP with a resume secret) and before the first game
     * message, since every one sent from here on is numbered, and the far side numbers its own.
     */
    public synchronized void enableRejoin(Rejoin rejoin) {
        this.rejoin = rejoin;
    }

    /** As {@link #REJOIN_WINDOW_MS} and {@link #REDIAL_PAUSE_MS}, on other timings, for tests. */
    public synchronized void setRejoinTimings(long windowMs, long pauseMs) {
        this.rejoinWindowMs = windowMs;
        this.redialPauseMs = pauseMs;
    }

    /** Whether {@link #enableRejoin} has run. */
    public boolean rejoins() {
        return rejoin != null;
    }

    /**
     * Messages that belong to the connection rather than the game. They are never numbered: the
     * transport acts on them as they come, and a goodbye must not wait behind a gap.
     */
    private static boolean transport(ActionType type) {
        return switch (type) {
            case PING, SYNC, DISCONNECT, HELLO, RESUME, RESUMED, PEER_LOST, PEER_BACK -> true;
            default -> false;
        };
    }

    /**
     * Serializes and sends an action. Thread-safe. A no-op once the connection has ended.
     *
     * <p>A {@link PrintWriter} never throws: a failed write only sets its error flag. So the flag is
     * read after every send. Once started, a failed send counts as the link failing, or a move made
     * into a dead socket would vanish without anyone being told. Before that, during a lobby's
     * handshake, the next read fails instead, and the lobby reports that.
     *
     * <p>On a connection that rejoins, a game message is numbered and kept until the far side
     * acknowledges it. While the far side is away it is only kept, and sent once both sides are
     * back.
     */
    public void send(GameAction action) {
        String failure = null;
        int no;
        synchronized (this) {
            if (closedHere || lostReason != null) return;
            no = linkNo;
            String line;
            if (rejoin != null && !transport(action.type())) {
                long seq = ++sentSeq;
                JSONObject obj = action.toJson();
                obj.put("seq", seq);
                line = obj.toString();
                unacked.addLast(new Sent(seq, line));
                if (!live) return;
            } else {
                line = action.serialize();
            }
            Link l = link;
            if (l == null) return;
            l.writer().println(line);
            if (l.writer().checkError() && started)
                failure = "this client could not send to them; the connection has dropped";
        }
        if (failure != null) linkFailed(no, failure);
    }

    /** Blocking read for use during the handshake before {@link #start()} is called. */
    public GameAction receiveSync() throws IOException {
        Link l = link;
        String line = l == null ? null : l.reader().readLine();
        if (line == null) throw new IOException("Connection closed during handshake");
        return GameAction.deserialize(line);
    }

    /** Starts the background reader thread and the heartbeat. Call once after construction. */
    public void start() {
        Link first;
        int no;
        synchronized (this) {
            started = true;
            first = link;
            no = linkNo;
        }
        if (first != null) startReader(first, no);
        if (heartbeatMs > 0) {
            ScheduledExecutorService beats = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread b = new Thread(r, "GameConnection-heartbeat");
                b.setDaemon(true);
                return b;
            });
            heartbeat = beats;
            beats.scheduleWithFixedDelay(this::beat, 0, heartbeatMs, TimeUnit.MILLISECONDS);
        }
    }

    private void startReader(Link l, int no) {
        Thread t = new Thread(() -> readLoop(l, no), "GameConnection-reader");
        t.setDaemon(true);
        t.start();
    }

    // ---------------------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------------------

    private void readLoop(Link l, int no) {
        String why;
        try {
            String line;
            while ((line = l.reader().readLine()) != null) {
                if (no != linkNo) return;
                lastHeardNanos = System.nanoTime();
                JSONObject obj;
                GameAction action;
                try {
                    obj = new JSONObject(line);
                    action = GameAction.fromJson(obj);
                } catch (RuntimeException e) {
                    // Left to escape, this would end the thread with no one told, and the game
                    // would wait on a reader that is no longer reading.
                    giveUp("they sent a message this client cannot read, so the two of you may be on different versions");
                    return;
                }
                if (!handle(no, obj, action)) return;
            }
            why = goodbyeReason != null ? goodbyeReason : "Connection closed";
        } catch (IOException e) {
            why = goodbyeReason != null ? goodbyeReason : e.getMessage();
        }
        // Closed at once rather than left to the far side: a relay still holding this player's
        // seat learns from the close that they are gone, and can tell their opponent now rather
        // than after its own silence limit.
        l.close();
        linkFailed(no, why);
    }

    /** Acts on one line from link {@code no}; false once there is no game left to read for. */
    private boolean handle(int no, JSONObject obj, GameAction action) {
        switch (action.type()) {
            case PING -> {
                farSideBeats = true;
                long ack = action.payload().optLong("ack", -1);
                if (ack >= 0) {
                    synchronized (this) {
                        trim(ack);
                    }
                }
                return true;
            }
            case SYNC -> {
                sendAgainAfter(no, action.payload().optLong("received", 0));
                return true;
            }
            case PEER_LOST -> {
                peerLost(no);
                return true;
            }
            case PEER_BACK -> {
                peerBack(no);
                return true;
            }
            case HELLO, RESUMED -> {
                return true;
            }
            case DISCONNECT -> goodbyeReason = action.payload().optString("reason", null);
            default -> { }
        }
        return deliver(no, obj.optLong("seq", 0), action);
    }

    /**
     * Hands a message to the listeners, if it is the next in the far side's stream: a numbered
     * message already delivered is dropped, and so is one past a gap, which a SYNC asks for again
     * from the gap on. Unnumbered messages go through as they come.
     *
     * @return false once there is no game left to deliver to
     */
    private boolean deliver(int no, long seq, GameAction action) {
        synchronized (deliverLock) {
            // Given up from another thread: what was still buffered is for a game that is over.
            if (reported.get() || closedHere || no != linkNo) return false;
            if (seq > 0) {
                long next = receivedSeq + 1;
                if (seq < next) return true;
                if (seq > next) {
                    // Something sent across a drop was lost. PEER_BACK should already have had
                    // this side ask for it, but asking costs one line, and a game stuck on a lost
                    // move costs the game.
                    if (syncAskedFor != receivedSeq) {
                        syncAskedFor = receivedSeq;
                        send(syncAction());
                    }
                    return true;
                }
                receivedSeq = seq;
            }
            for (ConnectionListener l : listeners) l.onActionReceived(action);
        }
        return true;
    }

    private GameAction syncAction() {
        return GameAction.of(ActionType.SYNC, new JSONObject().put("received", receivedSeq));
    }

    /** Forgets kept messages the far side has. Under this. */
    private void trim(long ack) {
        while (!unacked.isEmpty() && unacked.peekFirst().seq() <= ack) unacked.removeFirst();
    }

    /** The far side's SYNC: sends again every kept message after the last one it has. */
    private void sendAgainAfter(int no, long received) {
        String failure = null;
        synchronized (this) {
            Link l = link;
            if (rejoin == null || no != linkNo || closedHere || lostReason != null || l == null) return;
            trim(received);
            live = true;
            for (Sent s : unacked) l.writer().println(s.line());
            if (l.writer().checkError()) failure = "this client could not send to them; the connection has dropped";
        }
        if (failure != null) linkFailed(no, failure);
    }

    /** The server's PEER_LOST: the far side's link dropped, and the server is holding the game. */
    private void peerLost(int no) {
        boolean tell;
        synchronized (this) {
            if (rejoin == null || no != linkNo || closedHere || lostReason != null) return;
            live = false;
            tell = !interruptedTold;
            interruptedTold = true;
        }
        if (tell) for (ConnectionListener l : listeners) l.onInterrupted(false, "their connection dropped");
    }

    /** The server's PEER_BACK: both sides are connected. Asks the far side for what this side missed. */
    private void peerBack(int no) {
        synchronized (deliverLock) {
            syncAskedFor = receivedSeq;
        }
        boolean tell;
        String failure = null;
        synchronized (this) {
            Link l = link;
            if (rejoin == null || no != linkNo || closedHere || lostReason != null || l == null) return;
            live = true;
            l.writer().println(syncAction().serialize());
            if (l.writer().checkError()) failure = "this client could not send to them; the connection has dropped";
            tell = interruptedTold;
            interruptedTold = false;
        }
        if (failure != null) {
            linkFailed(no, failure);
            return;
        }
        if (tell) for (ConnectionListener l : listeners) l.onResumed();
    }

    // ---------------------------------------------------------------------------------------------
    // Failing and rejoining
    // ---------------------------------------------------------------------------------------------

    /**
     * Link {@code no} has failed. On a connection that rejoins, unless the far side said goodbye,
     * that starts dialing again; otherwise the connection is over.
     */
    private void linkFailed(int no, String why) {
        boolean interrupt;
        Thread redial = null;
        synchronized (this) {
            if (no != linkNo || closedHere || lostReason != null || reported.get()) return;
            interrupt = rejoin != null && goodbyeReason == null && started;
            if (interrupt) {
                linkNo++;
                Link l = link;
                if (l != null) l.close();
                link = null;
                live = false;
                interruptedTold = true;
                int gap = linkNo;
                redial = new Thread(() -> rejoinLoop(gap, why), "GameConnection-rejoin");
                redial.setDaemon(true);
                rejoiner = redial;
            }
        }
        if (!interrupt) {
            // A goodbye explains the end better than whatever failed behind it: a heartbeat
            // written into the socket the far side just closed, say.
            String goodbye = goodbyeReason;
            giveUp(goodbye != null ? goodbye : why);
            return;
        }
        // The dialing waits for this: a redial answered at once, by a refusal or a new link, would
        // otherwise report the end or the resumption ahead of the drop itself.
        try {
            for (ConnectionListener l : listeners) l.onInterrupted(true, why);
        } finally {
            redial.start();
        }
    }

    /** Dials again until a new link is up, the far side refuses, or the window runs out. */
    private void rejoinLoop(int gap, String why) {
        Rejoin r;
        long windowMs;
        long pauseMs;
        synchronized (this) {
            r = rejoin;
            windowMs = rejoinWindowMs;
            pauseMs = redialPauseMs;
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(windowMs);
        String problem = why;
        try {
            while (gap == linkNo && !closedHere) {
                try {
                    Link fresh = r.reconnect();
                    if (!adopt(gap, fresh, r.direct())) fresh.close();
                    return;
                } catch (RejoinRefused e) {
                    if (gap == linkNo) giveUp(e.getMessage());
                    return;
                } catch (IOException | RuntimeException e) {
                    problem = e.getMessage() != null ? e.getMessage() : e.toString();
                }
                if (System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(pauseMs) - deadline >= 0) break;
                try {
                    Thread.sleep(pauseMs);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (gap == linkNo && !closedHere) {
                giveUp("could not reconnect within " + Math.max(1, Math.round(windowMs / 1000.0))
                        + " seconds (" + problem + ")");
            }
        } finally {
            r.stop();
        }
    }

    /**
     * Moves to a new link, which the far side has taken back into the game. Through a server, the
     * far side counts as away until the server says both are connected (PEER_BACK); on a
     * {@code direct} link it is there already, so this side goes on as if told so.
     */
    private boolean adopt(int gap, Link fresh, boolean direct) {
        int no;
        synchronized (this) {
            if (gap != linkNo || closedHere || lostReason != null) return false;
            no = ++linkNo;
            link = fresh;
            lastHeardNanos = System.nanoTime();
        }
        // close() sets closedHere before it reads link: one of the two sees the other.
        if (closedHere) {
            fresh.close();
            return true;
        }
        startReader(fresh, no);
        if (direct) peerBack(no);
        return true;
    }

    /** One heartbeat: give up on a far side that has gone silent, and otherwise send a PING. */
    private void beat() {
        if (closedHere || lostReason != null || reported.get()) {
            stopHeartbeat();
            return;
        }
        int no;
        boolean numbered;
        synchronized (this) {
            if (link == null) return;   // dialing again
            no = linkNo;
            numbered = rejoin != null;
        }
        long silentMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastHeardNanos);
        if (farSideBeats && silentMs >= silenceMs) {
            linkFailed(no, "no word from them for " + Math.max(1, Math.round(silenceMs / 1000.0))
                    + " seconds; the connection dropped at their end or yours");
            return;
        }
        JSONObject p = new JSONObject();
        if (numbered) p.put("ack", receivedSeq);
        send(GameAction.of(ActionType.PING, p));
    }

    /**
     * Ends the connection for good, and says why. Closing the socket also ends the reader, whose
     * own report then finds this one already made.
     */
    private void giveUp(String reason) {
        if (closedHere || lostReason != null) return;
        lostReason = reason;
        stopHeartbeat();
        Link l = link;
        if (l != null) l.close();
        report(reason);
    }

    /** Tells the listeners the connection ended, once, unless this side ended it on purpose. */
    private void report(String reason) {
        if (closedHere || !reported.compareAndSet(false, true)) return;
        String why = lostReason != null ? lostReason : reason;
        for (ConnectionListener l : listeners) l.onDisconnected(why);
    }

    private void stopHeartbeat() {
        ScheduledExecutorService beats = heartbeat;
        if (beats != null) beats.shutdownNow();
    }

    /**
     * Ends the connection from this side, telling the far side why: {@code goodbye} is a
     * DISCONNECT. Listeners are not told, as for {@link #close()}.
     *
     * <p>While the link is up the goodbye goes on it, and the connection closes. While apart after
     * a drop there is no link to send it on, so the {@link Rejoin} carries it on one last try at
     * the far side ({@link Rejoin#farewell}), for at most {@link #FAREWELL_MS}. Otherwise the far
     * side would wait out its whole rejoin window for a player who has gone.
     *
     * @return the thread carrying the goodbye while apart, for a caller about to exit to wait on;
     *         {@code null} when it was sent at once, or there was no game left to leave
     */
    public Thread leave(GameAction goodbye) {
        Rejoin way;
        boolean sent = false;
        synchronized (this) {
            if (closedHere || lostReason != null || reported.get()) {
                close();
                return null;
            }
            way = rejoin;
            Link l = link;
            if (l != null) {
                l.writer().println(goodbye.serialize());
                sent = !l.writer().checkError();
            }
        }
        close();
        if (sent || way == null) return null;
        Thread t = new Thread(() -> {
            try {
                way.farewell(goodbye, FAREWELL_MS);
            } catch (IOException | RuntimeException ignored) {
                // Best effort: the far side waits out its rejoin window instead.
            }
        }, "GameConnection-farewell");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /**
     * Ends the connection from this side. Listeners are not told: this side already knows. Not
     * synchronized, so that it can end a send blocked on a full socket.
     */
    public void close() {
        closedHere = true;
        stopHeartbeat();
        Link l = link;
        if (l != null) l.close();
        Rejoin way = rejoin;
        if (way != null) way.stop();
        Thread r = rejoiner;
        if (r != null) r.interrupt();
    }

    /**
     * Whether the connection is still in the game. A connection that rejoins counts as connected
     * while it waits out a drop, since what is sent meanwhile is kept and delivered.
     */
    public boolean isConnected() {
        if (closedHere || lostReason != null || reported.get()) return false;
        if (rejoin != null) return true;
        Link l = link;
        return l != null && l.socket().isConnected() && !l.socket().isClosed();
    }

    public String getRemoteAddress() {
        return remoteAddress;
    }
}
