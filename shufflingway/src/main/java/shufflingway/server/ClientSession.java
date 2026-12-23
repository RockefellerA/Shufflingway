package shufflingway.server;

import org.json.JSONArray;
import org.json.JSONObject;
import shufflingway.DeckFormat;
import shufflingway.net.ActionType;
import shufflingway.net.GameAction;
import shufflingway.net.LobbyExchange;
import shufflingway.net.RemoteLobbyExchange;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One client's connection to the relay server, read on its own thread.
 *
 * <p>Until its match starts the session speaks the lobby protocol (see {@link RemoteLobbyExchange})
 * and asks the {@link LobbyRegistry} for everything. Once paired it is a pipe: each line the client
 * sends is checked to be a well-formed action and written, unchanged, to its opponent. The pairing
 * itself is what keeps games apart — a session only ever writes to the one peer the registry gave
 * it, so nothing a client sends can name, and so reach, another game. While the opponent is away
 * after a drop, the session keeps its seat and drops what its client sends, which the client sends
 * again once the opponent is back.
 *
 * <p>The wire is the client's: newline-delimited JSON {@link GameAction}s, UTF-8. Lines are read
 * with a length cap, since an unbounded {@code readLine} lets one client exhaust the server's
 * memory by never sending a newline.
 */
final class ClientSession implements Runnable {

    /** Longest line accepted. A 60-card deck list is under 2 KiB; in-game actions are smaller. */
    static final int MAX_LINE_BYTES = 64 * 1024;
    /** How long a new connection has to say HELLO. */
    static final int HANDSHAKE_TIMEOUT_MS = 15_000;
    /** Wrong lobby passwords tolerated on one connection before it is hung up. */
    static final int MAX_PASSWORD_FAILURES = 5;
    static final int MAX_DECK_SIZE = 200;

    private static final AtomicLong IDS = new AtomicLong();

    private final long id = IDS.incrementAndGet();
    private final Socket socket;
    private final RelayServer server;
    private final LobbyRegistry registry;
    private final InputStream in;
    private final OutputStream out;
    /** Guards {@link #out}; held across a whole match start by {@link #sendToBoth}. */
    private final Object sendLock = new Object();
    private final ByteArrayOutputStream lineBuf = new ByteArrayOutputStream(256);
    /** Size in bytes of the line {@link #readLine} last returned, without its terminator. */
    private int lastLineBytes;

    // Abuse limits (RelayServer.Limits); read on this session's own thread only.
    private final TokenBucket messageBudget;
    private final TokenBucket byteBudget;
    private final long lobbyListIntervalNanos;
    private long lastLobbyListNanos;

    // Set by the handshake, before the session is visible to the registry.
    private String username = "";
    private String version = "";
    private String cardChecksum = "";
    /** Whether the client's HELLO asked for LOBBY_OPPONENT; one that did not would hang up on it. */
    private boolean wantsLobbyNotices;
    /** Whether the client's HELLO asked for the lobby browser ({@link RemoteLobbyExchange#LOBBY_BROWSER}). */
    private boolean browses;
    /** Whether the client's HELLO asked for the games it cannot play in too ({@link RemoteLobbyExchange#LIST_MISMATCHED}). */
    private boolean listsMismatched;
    /**
     * Whether the client's HELLO said it beats in a match ({@link RemoteLobbyExchange#HEARTBEAT}):
     * it is sent its opponent's PINGs, and its own silence in a match means it is gone.
     */
    private boolean beats;
    /** Whether this session's reads now time out ({@link RelayServer.Limits#matchSilenceMs()}). */
    private boolean silenceLimited;
    /**
     * Whether the client's HELLO said it can rejoin a match ({@link RemoteLobbyExchange#REJOIN}),
     * so that its drop holds the match open rather than ending it.
     */
    private boolean rejoins;

    /**
     * The opponent, while both are connected in a match. Set and cleared by the registry, under
     * its lock; every change is followed by {@link #tellPeerState()}.
     */
    private volatile ClientSession peer;
    /** Set by the registry once this session holds a seat in a match, from its start or a RESUME. */
    private volatile boolean seated;
    /**
     * Counts this session's pairings, so that a pairing is told to the client even when the loss
     * before it never was: two changes can land before either is told.
     */
    private volatile int pairEpoch;
    /** When the registry stops holding the match for an opponent who dropped, by {@link System#nanoTime()}. */
    private volatile long heldUntilNanos;
    /** Set when a RESUME of this session's seat replaced it with a new connection. */
    private volatile boolean displaced;
    private volatile boolean hungUp;
    private int passwordFailures;

    // What the client has been told of its opponent. Guarded by sendLock.
    /** Whether the client knows it is in a match: GAME_SETUP or RESUMED has been written. */
    private boolean announced;
    /** Whether the client was last told its opponent is connected. */
    private boolean toldPresent;
    /** The {@link #pairEpoch} the client was last told of. */
    private int toldEpoch;

    ClientSession(Socket socket, RelayServer server) throws IOException {
        this.socket = socket;
        this.server = server;
        this.registry = server.registry();
        this.in = new BufferedInputStream(socket.getInputStream());
        this.out = new BufferedOutputStream(socket.getOutputStream());

        RelayServer.Limits limits = server.limits();
        long now = System.nanoTime();
        this.messageBudget = new TokenBucket(limits.messageBurst(), limits.messagesPerSecond(), now);
        this.byteBudget = new TokenBucket(limits.byteBurst(), limits.bytesPerSecond(), now);
        this.lobbyListIntervalNanos = limits.lobbyListIntervalMs() * 1_000_000L;
        // Backdated by one interval, so the first request is answered at once.
        this.lastLobbyListNanos = now - lobbyListIntervalNanos;
    }

    String username()     { return username; }
    String version()      { return version; }
    String cardChecksum() { return cardChecksum; }

    /** Tells this client that {@code username} has taken the seat opposite, or left it — if it asked to be told. */
    void tellOpponent(String username, boolean present) {
        if (wantsLobbyNotices) send(RemoteLobbyExchange.opponentAction(username, present));
    }

    /**
     * Whether this client is a lobby browser: listed every lobby and match, listed while it sits in
     * a lobby, and put back to browsing rather than hung up when its lobby closes.
     */
    boolean browses()     { return browses; }

    /** Whether this client is also listed the games on another version or card database, marked as such. */
    boolean listsMismatched() { return listsMismatched; }

    /** Whether this client beats in a match, and so takes its opponent's PINGs. */
    boolean beats()       { return beats; }

    /** Whether this client can rejoin a match after its connection drops. */
    boolean rejoins()     { return rejoins; }

    /**
     * The creator of the lobby this client had joined left, which closed it. A browser goes back to
     * the list; an older client knows no LOBBY_LEAVE, so it is hung up with the reason.
     */
    void lobbyClosed() {
        if (browses) send(RemoteLobbyExchange.leftAction(LOBBY_CLOSED));
        else hangUp(LOBBY_CLOSED);
    }

    static final String LOBBY_CLOSED = "The lobby's creator left";
    ClientSession peer()  { return peer; }
    InetAddress address() { return socket.getInetAddress(); }

    /** Called by the registry under its lock: {@code opponent} is connected opposite this session. */
    void pairWith(ClientSession opponent) {
        seated = true;
        pairEpoch++;
        peer = opponent;
    }

    /**
     * Called by the registry under its lock: the opponent's connection dropped, and the match is
     * held for them until {@code heldUntilNanos}.
     */
    void unpair(long heldUntilNanos) {
        this.heldUntilNanos = heldUntilNanos;
        peer = null;
    }

    /** Called by the registry under its lock: this session holds a seat, opponent or none. */
    void seat() {
        seated = true;
    }

    /**
     * Brings what this client has been told of its opponent up to date: PEER_LOST if it was last
     * told they were there and they are not, PEER_BACK if they are there since a pairing it has not
     * been told of. Each change the registry makes to {@link #peer} is followed by a call, and each
     * call reads the state as it is then, so the last message the client gets is always the truth,
     * whatever order the threads making the changes run in.
     */
    void tellPeerState() {
        synchronized (sendLock) {
            tellPeerStateLocked();
        }
    }

    private void tellPeerStateLocked() {
        if (!announced) return;
        ClientSession p = peer;
        int epoch = pairEpoch;
        if (p != null && (!toldPresent || toldEpoch != epoch)) {
            writeLocked(GameAction.of(ActionType.PEER_BACK).serialize());
            toldPresent = true;
            toldEpoch = epoch;
        } else if (p == null && toldPresent) {
            long graceMs = Math.max(0, (heldUntilNanos - System.nanoTime()) / 1_000_000L);
            writeLocked(GameAction.of(ActionType.PEER_LOST, new JSONObject().put("graceMs", graceMs)).serialize());
            toldPresent = false;
        }
    }

    /** Answers a RESUME the registry took: RESUMED, then PEER_BACK if the opponent is there. */
    private void announceResumed() {
        synchronized (sendLock) {
            writeLocked(GameAction.of(ActionType.RESUMED).serialize());
            announced = true;
            toldPresent = false;
            tellPeerStateLocked();
        }
    }

    /**
     * Writes a line {@code from} sent, if {@code from} is still this session's opponent. A session
     * that a RESUME replaced may have lines in hand still; checked under the send lock, they cannot
     * reach the new pairing.
     */
    void relayFrom(ClientSession from, String line) {
        synchronized (sendLock) {
            if (peer == from) writeLocked(line);
        }
    }

    /**
     * Ends this session because a new connection took its seat: it is the player's old connection,
     * which they have left behind.
     */
    void displace() {
        displaced = true;
        close();
    }

    /** Called by the registry under its lock, on a wrong lobby password. */
    void passwordFailed() {
        passwordFailures++;
    }

    @Override
    public String toString() {
        return "#" + id + (username.isEmpty() ? "" : " " + username)
                + " (" + socket.getInetAddress().getHostAddress() + ")";
    }

    // ---------------------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------------------

    /** What the opponent is told when this player goes silent in a match. */
    static final String WENT_SILENT = "their connection timed out";

    @Override
    public void run() {
        boolean saidGoodbye = false;
        String why = "disconnected";
        String toldOpponent = LobbyRegistry.OPPONENT_DISCONNECTED;
        try {
            socket.setTcpNoDelay(true);
            // Lets the OS notice a peer that vanished without closing (a dropped Wi-Fi link, a
            // sleeping laptop), which would otherwise hold a match open indefinitely.
            socket.setKeepAlive(true);
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            if (!handshake()) return;
            socket.setSoTimeout(0);
            server.log(this + " connected (version " + version + ")");

            String line;
            while ((line = readLine()) != null) {
                // Over budget is hung up, not dropped: a dropped move would desync the match, and
                // the opponent is told their game is over either way.
                long now = System.nanoTime();
                if (!messageBudget.tryTake(1, now) || !byteBudget.tryTake(lastLineBytes, now)) {
                    why = "sent messages too fast";
                    hangUp("Sending too fast");
                    break;
                }
                ClientSession p = peer;
                GameAction action = GameAction.deserialize(line);
                if (p != null || seated) {
                    limitSilence();
                    if (action.type() == ActionType.DISCONNECT) {
                        if (p != null) p.relayFrom(this, line);
                        saidGoodbye = true;
                        break;
                    }
                    if (p == null) {
                        // The opponent is away. What this client sends is dropped: its client
                        // keeps it, and sends it again once both are back. A PING is answered, so
                        // that this client's heartbeat goes on hearing from its far side meanwhile.
                        if (action.type() == ActionType.PING && beats) send(GameAction.of(ActionType.PING));
                        continue;
                    }
                    // A PING is relayed only to a client that beats too: one that does not would
                    // take it for a game action it does not know.
                    if (action.type() == ActionType.PING) {
                        if (p.beats()) p.relayFrom(this, line);
                    } else if (!serverOnly(action.type())) {
                        p.relayFrom(this, line);
                    }
                } else if (!handleLobby(action)) {
                    break;
                }
            }
        } catch (SocketTimeoutException e) {
            if (silenceLimited) {
                why = "went silent in a match";
                toldOpponent = WENT_SILENT;
            } else {
                why = "timed out before saying HELLO";
            }
        } catch (IOException e) {
            why = e.getMessage();
        } catch (RuntimeException e) {
            // A malformed line: bad JSON, or a type this server does not know.
            why = "sent a malformed message";
            hangUp("Malformed message");
        } finally {
            registry.leave(this, saidGoodbye ? null : toldOpponent,
                    rejoins && !saidGoodbye && !hungUp && !displaced);
            // Closing a socket with unread input resets it, and the client could lose the reason a
            // hang-up just sent; a hung-up session is closed after the grace period instead.
            if (!hungUp) close();
            server.ended(this, displaced ? "was replaced by a new connection" : why);
        }
    }

    /**
     * Once this player is in a match and beats, makes its reads time out after
     * {@link RelayServer.Limits#matchSilenceMs()}. A client that beats sends a PING every few seconds
     * whatever else is happening, so a read that long with nothing in it means the client is gone,
     * though its socket may never say so. Done on this session's own thread, at its first line in
     * the match: a read already waiting would not see a timeout set from the registry's.
     */
    private void limitSilence() throws IOException {
        if (silenceLimited || !beats) return;
        socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, server.limits().matchSilenceMs()));
        silenceLimited = true;
    }

    /**
     * Types that only ever pass between a client and the server. Dropped rather than relayed: a
     * keep-alive or a lobby-list poll still in flight when the match started means nothing to the
     * opponent, whose game would otherwise have to ignore it. A PING to an opponent who beats is
     * the one exception, and the read loop makes it before asking here.
     */
    private static boolean serverOnly(ActionType type) {
        return switch (type) {
            case HELLO, PING, LOBBY_LIST, LOBBY_CREATE, LOBBY_JOIN, LOBBY_ERROR, LOBBY_LEAVE,
                 RESUME, RESUMED, PEER_LOST, PEER_BACK -> true;
            default -> false;
        };
    }

    /** Reads one line, without its terminator; {@code null} at end of stream. */
    private String readLine() throws IOException {
        lineBuf.reset();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                int n = lineBuf.size();
                byte[] bytes = lineBuf.toByteArray();
                // Clients on Windows end lines with CRLF (PrintWriter.println).
                if (n > 0 && bytes[n - 1] == '\r') n--;
                lastLineBytes = n;
                return new String(bytes, 0, n, StandardCharsets.UTF_8);
            }
            if (lineBuf.size() >= MAX_LINE_BYTES) throw new IOException("sent a message over the size limit");
            lineBuf.write(b);
        }
        return null;
    }

    private boolean handshake() throws IOException {
        String line = readLine();
        if (line == null) return false;
        GameAction hello = GameAction.deserialize(line);
        if (hello.type() != ActionType.HELLO) {
            hangUp("Expected HELLO");
            return false;
        }
        JSONObject p = hello.payload();
        version      = clean(p.optString("version"), 32);
        cardChecksum = clean(p.optString("cardChecksum"), 128);
        username     = clean(p.optString("username"), 8);
        wantsLobbyNotices = p.optBoolean(RemoteLobbyExchange.LOBBY_NOTICES, false);
        browses      = p.optBoolean(RemoteLobbyExchange.LOBBY_BROWSER, false);
        listsMismatched = p.optBoolean(RemoteLobbyExchange.LIST_MISMATCHED, false);
        beats        = p.optBoolean(RemoteLobbyExchange.HEARTBEAT, false);
        rejoins      = p.optBoolean(RemoteLobbyExchange.REJOIN, false);
        if (version.isEmpty() || cardChecksum.isEmpty()) {
            hangUp("Missing version or card checksum");
            return false;
        }
        send(GameAction.of(ActionType.HELLO, new JSONObject()
                .put("server", "Shufflingway relay")
                .put(RemoteLobbyExchange.LOBBY_BROWSER, true)
                .put(RemoteLobbyExchange.REJOIN, true)));
        return true;
    }

    /** Handles one action from a client not yet in a match; false ends the session. */
    private boolean handleLobby(GameAction action) {
        JSONObject p = action.payload();
        switch (action.type()) {
            case LOBBY_LIST -> {
                // At most one list per interval. A request in between is ignored rather than
                // refused: the client polls well inside the limit, so only a flood ever hits it, and
                // answering a flood is exactly the outbound traffic it is after.
                long now = System.nanoTime();
                if (now - lastLobbyListNanos < lobbyListIntervalNanos) return true;
                lastLobbyListNanos = now;
                // An older client's lobby screen is gone once it is in a lobby, so a poll it sent
                // just before joining goes unanswered; a browser keeps its list in view.
                if (browses || !registry.inLobby(this)) send(registry.listFor(this));
            }
            case LOBBY_LEAVE -> {
                // Answered even when the lobby has already closed under the client, so it always
                // hears that it is browsing. A fresh list follows if one is due, as for a poll:
                // leaving must not be a way round the list interval.
                boolean left = registry.leaveLobby(this);
                send(RemoteLobbyExchange.leftAction(""));
                long now = System.nanoTime();
                if (left && now - lastLobbyListNanos >= lobbyListIntervalNanos) {
                    lastLobbyListNanos = now;
                    send(registry.listFor(this));
                }
            }
            case LOBBY_CREATE -> {
                String name = clean(p.optString("name"), Integer.MAX_VALUE);
                String password = p.optString("password");
                if (name.isEmpty() || name.length() > RemoteLobbyExchange.LOBBY_NAME_MAX_LENGTH) {
                    send(error("Lobby names are 1 to " + RemoteLobbyExchange.LOBBY_NAME_MAX_LENGTH + " characters"));
                } else if (password.length() > RemoteLobbyExchange.PASSWORD_MAX_LENGTH) {
                    send(error("Passwords are at most " + RemoteLobbyExchange.PASSWORD_MAX_LENGTH + " characters"));
                } else {
                    // A format the clients cannot play yet is not one a lobby can be opened in.
                    DeckFormat format = LobbyExchange.formatOf(p);
                    if (!format.available()) format = DeckFormat.STANDARD;
                    send(registry.create(this, name, password,
                            p.optBoolean("banlist", false), p.optBoolean("debug", false), format));
                }
            }
            case LOBBY_JOIN -> {
                GameAction reply = registry.join(this, clean(p.optString("name"), Integer.MAX_VALUE), p.optString("password"));
                send(reply);
                // After the settings, which are what tell the joiner it is in: then who is opposite.
                if (reply.type() == ActionType.LOBBY_SETTINGS) {
                    ClientSession creator = registry.opponentInLobby(this);
                    if (creator != null) tellOpponent(creator.username(), true);
                }
                if (passwordFailures >= MAX_PASSWORD_FAILURES) {
                    hangUp("Too many wrong passwords");
                    return false;
                }
            }
            case DECK_LIST -> {
                String problem = deckProblem(p);
                if (problem != null) send(error(problem));
                else registry.submitDeck(this, p);
            }
            case RESUME -> {
                String goodbye = clean(p.optString(RemoteLobbyExchange.GOODBYE), 200);
                LobbyRegistry.Resumption r = registry.resume(this,
                        p.optString("matchId"), p.optString("secret"), p.optString("seat"),
                        goodbye.isEmpty() ? null : goodbye);
                if (r.refusal() != null) {
                    server.log(this + " could not rejoin: " + r.refusal());
                    refuseRejoin(r.refusal());
                    return false;
                }
                if (r.displaced() != null) r.displaced().displace();
                if (r.goodbye() != null) {
                    // The player has gone: their opponent hears it now, and this connection, which
                    // only came to say so, is closed.
                    if (r.opponent() != null) r.opponent().hangUp(r.goodbye());
                    hangUp((String) null);
                    return false;
                }
                announceResumed();
                if (r.opponent() != null) r.opponent().tellPeerState();
            }
            case PING -> { }
            case DISCONNECT -> { return false; }
            default -> {
                hangUp("Unexpected " + action.type() + " before the match started");
                return false;
            }
        }
        return true;
    }

    /** Why a DECK_LIST payload is unfit to forward, or {@code null}. Card legality is the clients'. */
    private static String deckProblem(JSONObject deck) {
        JSONArray serials = deck.optJSONArray("serials");
        if (serials == null || serials.isEmpty()) return "Your deck is empty";
        if (serials.length() > MAX_DECK_SIZE) return "Your deck is too large";
        for (int i = 0; i < serials.length(); i++) {
            if (!(serials.opt(i) instanceof String s) || s.isEmpty() || s.length() > 32) {
                return "Your deck list is malformed";
            }
        }
        return null;
    }

    private static String clean(String s, int maxLength) {
        String v = s == null ? "" : s.strip().replaceAll("\\p{Cntrl}", "");
        return v.length() > maxLength ? v.substring(0, maxLength) : v;
    }

    private static GameAction error(String reason) {
        return GameAction.of(ActionType.LOBBY_ERROR, new JSONObject().put("reason", reason));
    }

    // ---------------------------------------------------------------------------------------------
    // Writing
    // ---------------------------------------------------------------------------------------------

    void send(GameAction action) {
        sendLine(action.serialize());
    }

    /**
     * Writes one line. A failure closes the socket rather than throwing, which ends this session's
     * own reader and so cleans it up on its own thread; the caller is usually the opponent's
     * thread, which has nothing to do about it.
     */
    void sendLine(String line) {
        synchronized (sendLock) {
            writeLocked(line);
        }
    }

    private void writeLocked(String line) {
        try {
            out.write(line.getBytes(StandardCharsets.UTF_8));
            out.write('\n');
            out.flush();
        } catch (IOException e) {
            close();
        }
    }

    /**
     * Starts a match: writes each player's opening messages while holding both players' send
     * locks, so neither can relay a first move to the other until both have their GAME_SETUP. A
     * fast client answering its setup would otherwise land a KEEP_HAND in a lobby that is still
     * waiting for the setup. Locks are taken in id order, and a relay holds only one, so this
     * cannot deadlock.
     *
     * <p>From then on each client is told when its opponent drops and comes back. One who dropped
     * before their setup was even written is told of at once.
     */
    static void sendToBoth(ClientSession a, List<GameAction> toA, ClientSession b, List<GameAction> toB) {
        ClientSession first  = a.id < b.id ? a : b;
        ClientSession second = first == a ? b : a;
        synchronized (first.sendLock) {
            synchronized (second.sendLock) {
                for (GameAction m : toA) a.writeLocked(m.serialize());
                for (GameAction m : toB) b.writeLocked(m.serialize());
                for (ClientSession s : List.of(a, b)) {
                    s.announced = true;
                    s.toldPresent = true;
                    s.toldEpoch = s.pairEpoch;
                    s.tellPeerStateLocked();
                }
            }
        }
    }

    /**
     * Ends the connection from the server's side: says why (unless {@code reason} is null), then
     * half-closes, so the client reads the reason before end of stream. The client is expected to
     * close its end; the server closes anyway shortly after.
     */
    void hangUp(String reason) {
        hangUp(reason == null ? null
                : GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", reason)));
    }

    /**
     * Hangs up on a RESUME that cannot be taken. Its DISCONNECT says so ("rejoin": "refused"), so
     * that the client stops trying: a refusal for any other reason, such as a full server, is one
     * it may try again.
     */
    private void refuseRejoin(String reason) {
        hangUp(GameAction.of(ActionType.DISCONNECT,
                new JSONObject().put("reason", reason).put(RemoteLobbyExchange.REJOIN, RemoteLobbyExchange.REFUSED)));
    }

    private void hangUp(GameAction goodbye) {
        hungUp = true;
        if (goodbye != null) send(goodbye);
        try {
            socket.shutdownOutput();
        } catch (IOException ignored) {
            // Already closed.
        }
        server.closeLater(this);
    }

    void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Nothing left to release.
        }
    }
}
