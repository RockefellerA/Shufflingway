package shufflingway.server;

import org.json.JSONArray;
import org.json.JSONObject;
import shufflingway.DeckFormat;
import shufflingway.net.ActionType;
import shufflingway.net.GameAction;
import shufflingway.net.LobbyExchange;
import shufflingway.net.RemoteLobbyExchange;
import shufflingway.net.RemoteLobbyExchange.Mismatch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Every lobby and match on the server, behind one lock.
 *
 * <p>A lobby is listed as open from the moment its creator opens it until a second player takes the
 * other seat; it then keeps its name, listed as full to a browser and not at all to an older
 * client, until both players have confirmed a deck and the match starts. From then on it is a
 * {@link Match}, filed under its id and listed to a browser as playing, and the two sessions relay
 * to each other directly (see {@link ClientSession#peer()}) without consulting the registry. A
 * player whose connection drops in a match between two clients that rejoin has their seat held
 * open for them ({@link #leave}, {@link #resume}).
 *
 * <p>State changes happen under the lock; the messages they produce are sent after it is released,
 * so one slow client cannot hold up every other lobby on the server.
 */
final class LobbyRegistry {

    static final int MAX_LOBBIES = 256;

    private static final class Lobby {
        final String name;
        final String password;
        final boolean banlist;
        final boolean debug;
        final DeckFormat format;
        final ClientSession creator;
        ClientSession joiner;
        JSONObject creatorDeck;
        JSONObject joinerDeck;

        Lobby(String name, String password, boolean banlist, boolean debug, DeckFormat format,
              ClientSession creator) {
            this.name = name;
            this.password = password;
            this.banlist = banlist;
            this.debug = debug;
            this.format = format;
            this.creator = creator;
        }

        GameAction settings() {
            return LobbyExchange.lobbySettingsAction(new LobbyExchange.LobbySettings(debug, banlist, 0, format));
        }
    }

    /**
     * A started game. The creator of the lobby it started from holds the host seat. A seat is empty
     * while its player is away after a drop; see {@link #leave}.
     */
    private static final class Match {
        final UUID id;
        /** The lobby it started from; {@code null} for one reopened by a RESUME after a restart. */
        final Lobby lobby;
        /**
         * What a RESUME must carry to take a seat back; {@code null} when either player's client
         * cannot rejoin, so that a drop ends the game.
         */
        final byte[] secret;
        ClientSession host;
        ClientSession joiner;
        /** Ends the match unless both players are back first; set while a seat is empty. */
        ScheduledFuture<?> expiry;
        /** When {@link #expiry} runs, by {@link System#nanoTime()}. */
        long expiresAtNanos;

        Match(UUID id, Lobby lobby, byte[] secret) {
            this.id = id;
            this.lobby = lobby;
            this.secret = secret;
        }

        String lobbyName() { return lobby == null ? "(reopened)" : lobby.name; }
        ClientSession seat(boolean host) { return host ? this.host : joiner; }

        void seat(boolean host, ClientSession s) {
            if (host) this.host = s;
            else joiner = s;
        }
    }

    /**
     * A match that has ended, remembered for a while so that a RESUME for it is told so: without
     * this, a player back from a long drop would reopen it as if the server had restarted, and
     * wait out the grace period for an opponent who has gone.
     */
    private record Ended(String reason, long forgetAtNanos) {}

    /** How long an ended match is remembered. */
    static final long ENDED_MEMORY_MS = 30 * 60_000;

    /**
     * Most ended matches remembered at once. A goodbye for a match the server does not know is
     * remembered too, and anyone can send one, so the memory is capped.
     */
    static final int MAX_ENDED_REMEMBERED = 10_000;

    /** Most matches under way listed to one browser, so a busy server's list stays a sane size. */
    static final int MAX_LISTED_MATCHES = 100;

    private final Map<String, Lobby> lobbies = new HashMap<>();
    private final Map<ClientSession, Lobby> lobbyOf = new HashMap<>();
    private final Map<UUID, Match> matches = new HashMap<>();
    private final Map<ClientSession, Match> matchOf = new HashMap<>();
    private final Map<UUID, Ended> ended = new LinkedHashMap<>();
    private final Random random = new SecureRandom();
    private final Consumer<String> log;
    private final ScheduledExecutorService scheduler;
    private final long resumeGraceMs;

    /**
     * @param scheduler     runs the expiry of a match held open for a player who dropped
     * @param resumeGraceMs how long that is ({@link RelayServer.Limits#resumeGraceMs()})
     */
    LobbyRegistry(Consumer<String> log, ScheduledExecutorService scheduler, long resumeGraceMs) {
        this.log = log;
        this.scheduler = scheduler;
        this.resumeGraceMs = resumeGraceMs;
    }

    private static String key(String lobbyName) {
        return lobbyName.toLowerCase(Locale.ROOT);
    }

    /**
     * What keeps {@code joiner} from playing {@code creator}, if anything. They need matching versions
     * and card databases, as a LAN host requires, except that a client calling itself plain "dev"
     * passes the version check. A development build that sends {@code UpdateChecker.networkVersion()}
     * does not call itself that, and is matched like any other version.
     */
    private static Mismatch mismatch(ClientSession creator, ClientSession joiner) {
        boolean dev = "dev".equals(creator.version()) || "dev".equals(joiner.version());
        if (!dev && !creator.version().equals(joiner.version())) return Mismatch.VERSION;
        if (!creator.cardChecksum().equals(joiner.cardChecksum())) return Mismatch.CARDS;
        return Mismatch.NONE;
    }

    /** Why {@code joiner} cannot play {@code creator}, as they are told it, or {@code null} if they can. */
    static String incompatibility(ClientSession creator, ClientSession joiner) {
        return switch (mismatch(creator, joiner)) {
            case NONE -> null;
            case VERSION -> "Version mismatch (lobby: " + creator.version() + ", you: " + joiner.version() + ")";
            case CARDS -> "Card database mismatch — re-sync card data and try again";
        };
    }

    private static GameAction error(String reason) {
        return GameAction.of(ActionType.LOBBY_ERROR, new JSONObject().put("reason", reason));
    }

    // ---------------------------------------------------------------------------------------------
    // Browsing
    // ---------------------------------------------------------------------------------------------

    /**
     * The lobbies {@code s} could join: waiting for a second player, and compatible with it. A
     * browser ({@link ClientSession#browses()}) is also listed the full lobbies, its own, and up to
     * {@link #MAX_LISTED_MATCHES} matches under way, each with its state. Those on another version
     * or card database are listed only to a client that asked for them
     * ({@link ClientSession#listsMismatched()}), marked with what differs.
     */
    GameAction listFor(ClientSession s) {
        List<JSONObject> rows = new ArrayList<>();
        synchronized (this) {
            if (!s.browses()) {
                for (Lobby l : lobbies.values()) {
                    if (l.joiner == null && l.creator != s && incompatibility(l.creator, s) == null) rows.add(entry(l));
                }
            } else {
                Lobby mine = lobbyOf.get(s);
                for (Lobby l : lobbies.values()) {
                    if (!listed(l, s)) continue;
                    rows.add(entry(l, l.joiner == null ? RemoteLobbyExchange.LobbyState.OPEN
                            : RemoteLobbyExchange.LobbyState.FULL, l.joiner, l == mine, s));
                }
                // Named after the lobby's sessions, which keep their names and versions after they
                // end, so that a match goes on being listed while a player is away. Those on the
                // client's own version come first, so that the others never crowd them out.
                matches.values().stream()
                        .filter(m -> m.lobby != null && listed(m.lobby, s))
                        .sorted(Comparator.comparing((Match m) -> mismatch(m.lobby.creator, s) != Mismatch.NONE))
                        .limit(MAX_LISTED_MATCHES)
                        .forEach(m -> rows.add(entry(m.lobby, RemoteLobbyExchange.LobbyState.PLAYING, m.lobby.joiner, false, s)));
            }
        }
        rows.sort((a, b) -> a.getString("name").compareToIgnoreCase(b.getString("name")));
        return GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("lobbies", new JSONArray(rows)));
    }

    /** Whether browser {@code s} is listed {@code l}: it could play in it, or asked for the ones it could not. */
    private static boolean listed(Lobby l, ClientSession s) {
        return s.listsMismatched() || mismatch(l.creator, s) == Mismatch.NONE;
    }

    /** {@code l} as an older client is listed it. */
    private static JSONObject entry(Lobby l) {
        return new JSONObject()
                .put("name", l.name)
                .put("creator", l.creator.username())
                .put("password", !l.password.isEmpty())
                .put("banlist", l.banlist)
                .put("debug", l.debug)
                .put("format", l.format.id());
    }

    /**
     * {@code l} as browser {@code s} is listed it: with its state, who holds its second seat, whether
     * it is the browser's, and if the browser cannot play in it, what differs and the version it is on.
     */
    private static JSONObject entry(Lobby l, RemoteLobbyExchange.LobbyState state, ClientSession second, boolean yours,
                                    ClientSession s) {
        JSONObject row = entry(l)
                .put("state", state.id())
                .put("opponent", second == null ? "" : second.username())
                .put("yours", yours);
        Mismatch mismatch = mismatch(l.creator, s);
        if (mismatch != Mismatch.NONE) row.put("mismatch", mismatch.id()).put("version", l.creator.version());
        return row;
    }

    synchronized boolean inLobby(ClientSession s) {
        return lobbyOf.containsKey(s);
    }

    /** {@link #create(ClientSession, String, String, boolean, boolean, DeckFormat)} in Standard. */
    GameAction create(ClientSession s, String name, String password, boolean banlist, boolean debug) {
        return create(s, name, password, banlist, debug, DeckFormat.STANDARD);
    }

    /** Opens a lobby with {@code s} in its first seat; answers LOBBY_SETTINGS or LOBBY_ERROR. */
    GameAction create(ClientSession s, String name, String password, boolean banlist, boolean debug,
                      DeckFormat format) {
        Lobby lobby;
        synchronized (this) {
            if (lobbyOf.containsKey(s) || matchOf.containsKey(s)) return error("You are already in a lobby");
            if (lobbies.containsKey(key(name))) return error("A lobby called \"" + name + "\" already exists");
            if (lobbies.size() >= MAX_LOBBIES) return error("The server has too many open lobbies; try again later");
            lobby = new Lobby(name, password, banlist, debug, format, s);
            lobbies.put(key(name), lobby);
            lobbyOf.put(s, lobby);
        }
        log.accept(s + " opened lobby '" + name + "'" + (password.isEmpty() ? "" : " (password)"));
        return lobby.settings();
    }

    /**
     * Seats {@code s} opposite a lobby's creator, which unlists the lobby; answers LOBBY_SETTINGS
     * or LOBBY_ERROR. A wrong password counts against {@code s} (see
     * {@link ClientSession#MAX_PASSWORD_FAILURES}).
     */
    GameAction join(ClientSession s, String name, String password) {
        Lobby lobby;
        synchronized (this) {
            if (lobbyOf.containsKey(s) || matchOf.containsKey(s)) return error("You are already in a lobby");
            lobby = lobbies.get(key(name));
            if (lobby == null || lobby.creator == s) return error("No open lobby called \"" + name + "\"");
            if (lobby.joiner != null) return error("That lobby is full");
            if (!MessageDigest.isEqual(lobby.password.getBytes(StandardCharsets.UTF_8),
                    password.getBytes(StandardCharsets.UTF_8))) {
                s.passwordFailed();
                return error("Wrong password");
            }
            String why = incompatibility(lobby.creator, s);
            if (why != null) return error(why);
            lobby.joiner = s;
            lobbyOf.put(s, lobby);
        }
        log.accept(s + " joined lobby '" + lobby.name + "'");
        lobby.creator.tellOpponent(s.username(), true);
        return lobby.settings();
    }

    /** Who sits opposite {@code s} in its lobby, or {@code null}: no lobby, or no one yet. */
    synchronized ClientSession opponentInLobby(ClientSession s) {
        Lobby lobby = lobbyOf.get(s);
        if (lobby == null) return null;
        return lobby.creator == s ? lobby.joiner : lobby.creator;
    }

    // ---------------------------------------------------------------------------------------------
    // Starting a match
    // ---------------------------------------------------------------------------------------------

    /**
     * Records {@code s}'s deck, and starts the match once both are in. The deck replaces any
     * earlier one, so a player can change their mind until the opponent's deck arrives.
     */
    void submitDeck(ClientSession s, JSONObject deck) {
        Match match;
        JSONObject hostDeck;
        JSONObject joinerDeck;
        Lobby lobby;
        synchronized (this) {
            lobby = lobbyOf.get(s);
            if (lobby == null) {
                match = null; hostDeck = null; joinerDeck = null;
            } else {
                // The server never re-issues its settings, so every deck is confirmed under resets 0.
                if (lobby.creator == s) lobby.creatorDeck = deck;
                else lobby.joinerDeck = deck;
                if (lobby.joiner == null || lobby.creatorDeck == null || lobby.joinerDeck == null) return;

                byte[] secret = null;
                if (lobby.creator.rejoins() && lobby.joiner.rejoins()) {
                    secret = new byte[16];
                    random.nextBytes(secret);
                }
                match = new Match(UUID.randomUUID(), lobby, secret);
                match.host = lobby.creator;
                match.joiner = lobby.joiner;
                hostDeck = lobby.creatorDeck;
                joinerDeck = lobby.joinerDeck;
                lobbies.remove(key(lobby.name));
                lobbyOf.remove(match.host);
                lobbyOf.remove(match.joiner);
                matches.put(match.id, match);
                matchOf.put(match.host, match);
                matchOf.put(match.joiner, match);
                match.host.pairWith(match.joiner);
                match.joiner.pairWith(match.host);
            }
        }
        if (match == null) {
            s.send(error("Join or create a lobby before choosing a deck"));
            return;
        }
        long seed = random.nextLong();
        boolean hostGoesFirst = random.nextBoolean();
        ClientSession.sendToBoth(
                lobby.creator, List.of(
                        deckOf(joinerDeck),
                        setup(match, seed, hostGoesFirst, lobby, RemoteLobbyExchange.SEAT_HOST)),
                lobby.joiner, List.of(
                        deckOf(hostDeck),
                        setup(match, seed, hostGoesFirst, lobby, RemoteLobbyExchange.SEAT_JOINER)));
        log.accept("match " + match.id + " started in lobby '" + match.lobbyName() + "': "
                + lobby.creator + " (host) vs " + lobby.joiner
                + (match.secret == null ? "" : ", rejoinable"));
    }

    private static GameAction deckOf(JSONObject deck) {
        JSONObject p = new JSONObject(deck.toString());
        p.remove("resets");
        return GameAction.of(ActionType.DECK_LIST, p);
    }

    private static GameAction setup(Match m, long seed, boolean hostGoesFirst, Lobby lobby, String seat) {
        JSONObject p = new JSONObject()
                .put("seed", seed)
                .put("hostGoesFirst", hostGoesFirst)
                .put("debug", lobby.debug)
                .put("banlist", lobby.banlist)
                .put("format", lobby.format.id())
                .put("seat", seat)
                .put("matchId", m.id.toString());
        if (m.secret != null) p.put(RemoteLobbyExchange.RESUME_SECRET, HexFormat.of().formatHex(m.secret));
        return GameAction.of(ActionType.GAME_SETUP, p);
    }

    // ---------------------------------------------------------------------------------------------
    // Rejoining
    // ---------------------------------------------------------------------------------------------

    /** Why a RESUME was refused when the refusal should not say more. */
    static final String NOT_REJOINABLE = "That game cannot be rejoined";
    /** Why a RESUME was refused: the match ended while this player was away. */
    static final String GAME_ENDED = "That game has ended";
    /** Why a RESUME was refused: the opponent left while this player was away. */
    static final String OPPONENT_LEFT = "Your opponent left the game while you were away";
    /** Why a RESUME was refused: this player was away longer than the server held the match. */
    static final String AWAY_TOO_LONG = "You were away too long, and the game has ended";

    /**
     * What a RESUME came to: refused (with the reason the client is told), or taken. A taken one
     * names the opponent it paired with, if they are there, and the session that held the seat
     * before, if any; the caller tells the one and closes the other.
     *
     * <p>A RESUME carrying a goodbye ends the match instead, and {@code goodbye} is its reason:
     * the opponent, if there, is to be hung up with it.
     */
    record Resumption(String refusal, ClientSession opponent, ClientSession displaced, String goodbye) {}

    private static Resumption refused(String reason) {
        return new Resumption(reason, null, null, null);
    }

    /**
     * Puts {@code s} back in the seat it held in a match, after its connection dropped.
     *
     * <p>A seat still held by another session is taken from it: that is this player's old
     * connection, which the server has not yet found dead. A match the server does not know, it
     * reopens, keyed by the id and secret the RESUME carries, since that is a match it lost in a
     * restart: the first player back waits in it, and the second pairs with them. It expires like
     * any match held open for a player who dropped.
     *
     * @param goodbye why the player left while apart ({@link RemoteLobbyExchange#GOODBYE}), which
     *                ends the match rather than seating them; {@code null} to come back
     */
    Resumption resume(ClientSession s, String matchId, String secret, String seat, String goodbye) {
        ClientSession opponent;
        ClientSession displaced;
        synchronized (this) {
            if (lobbyOf.containsKey(s) || matchOf.containsKey(s)) return refused("You are already in a game");
            UUID id;
            byte[] key;
            try {
                id = UUID.fromString(matchId);
                key = HexFormat.of().parseHex(secret);
            } catch (IllegalArgumentException e) {
                return refused(NOT_REJOINABLE);
            }
            boolean host;
            if (RemoteLobbyExchange.SEAT_HOST.equals(seat)) host = true;
            else if (RemoteLobbyExchange.SEAT_JOINER.equals(seat)) host = false;
            else return refused(NOT_REJOINABLE);
            if (key.length == 0) return refused(NOT_REJOINABLE);

            forgetEnded();
            Ended gone = ended.get(id);
            if (gone != null) return refused(gone.reason());
            Match m = matches.get(id);
            if (m != null && (m.secret == null || !MessageDigest.isEqual(m.secret, key))) {
                return refused(NOT_REJOINABLE);
            }
            if (goodbye != null) {
                ClientSession other = null;
                ClientSession old = null;
                if (m != null) {
                    old = m.seat(host);
                    other = m.seat(!host);
                    if (old != null) {
                        matchOf.remove(old);
                        old.unpair(System.nanoTime());
                    }
                    if (other != null) matchOf.remove(other);
                    end(m, OPPONENT_LEFT);
                } else {
                    // Lost in a restart: remembered as ended, so that the opponent coming back is
                    // told, rather than reopening it to wait for a player who has gone.
                    rememberEnded(id, OPPONENT_LEFT);
                }
                log.accept("match " + id + " ended: " + s + " said goodbye for a player who had dropped");
                return new Resumption(null, other, old, goodbye);
            }
            if (m == null) {
                m = new Match(id, null, key);
                matches.put(id, m);
                log.accept("match " + id + " reopened by " + s + ", the server having restarted");
            }

            displaced = m.seat(host);
            if (displaced != null) {
                matchOf.remove(displaced);
                displaced.unpair(System.nanoTime());
            }
            m.seat(host, s);
            matchOf.put(s, m);
            s.seat();
            opponent = m.seat(!host);
            if (opponent != null) {
                s.pairWith(opponent);
                opponent.pairWith(s);
                if (m.expiry != null) {
                    m.expiry.cancel(false);
                    m.expiry = null;
                }
                log.accept(s + " is back in match " + id);
            } else {
                holdOpen(m);
                log.accept(s + " is back in match " + id + "; their opponent is not");
            }
        }
        return new Resumption(null, opponent, displaced, null);
    }

    /** Starts the clock on a match with an empty seat, unless it is already running. Under the lock. */
    private void holdOpen(Match m) {
        if (m.expiry != null) return;
        m.expiresAtNanos = System.nanoTime() + resumeGraceMs * 1_000_000L;
        try {
            m.expiry = scheduler.schedule(() -> expire(m), resumeGraceMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException shuttingDown) {
            // The server is stopping; the match goes with it.
        }
    }

    /** What the player left waiting is told when the opponent does not come back in time. */
    String opponentNotBack() {
        long s = Math.round(resumeGraceMs / 1000.0);
        String span = s % 60 == 0 ? (s / 60) + (s == 60 ? " minute" : " minutes")
                : s + (s == 1 ? " second" : " seconds");
        return "they did not reconnect within " + span;
    }

    /** Ends a match whose empty seat was not filled in time, and hangs up whoever is still in it. */
    private void expire(Match m) {
        ClientSession hangUp;
        synchronized (this) {
            if (matches.get(m.id) != m || (m.host != null && m.joiner != null)) return;
            m.expiry = null;
            hangUp = m.host != null ? m.host : m.joiner;
            end(m, AWAY_TOO_LONG);
            if (hangUp != null) matchOf.remove(hangUp);
            log.accept("match " + m.id + " ended: a player did not come back");
        }
        if (hangUp != null) hangUp.hangUp(opponentNotBack());
    }

    /** Forgets a match, and remembers that it ended and why. Under the lock. */
    private void end(Match m, String reason) {
        matches.remove(m.id);
        if (m.expiry != null) {
            m.expiry.cancel(false);
            m.expiry = null;
        }
        if (m.secret != null) rememberEnded(m.id, reason);
    }

    /**
     * Remembers that a match ended and why, for {@link #ENDED_MEMORY_MS}, and at most
     * {@link #MAX_ENDED_REMEMBERED} of them, forgetting the oldest first. Under the lock.
     */
    private void rememberEnded(UUID id, String reason) {
        forgetEnded();
        ended.put(id, new Ended(reason, System.nanoTime() + ENDED_MEMORY_MS * 1_000_000L));
        Iterator<UUID> it = ended.keySet().iterator();
        while (ended.size() > MAX_ENDED_REMEMBERED && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    /** Drops ended matches remembered past {@link #ENDED_MEMORY_MS}, oldest first. Under the lock. */
    private void forgetEnded() {
        long now = System.nanoTime();
        Iterator<Ended> it = ended.values().iterator();
        while (it.hasNext() && it.next().forgetAtNanos() - now <= 0) it.remove();
    }

    // ---------------------------------------------------------------------------------------------
    // Leaving
    // ---------------------------------------------------------------------------------------------

    /** What the player left behind in a match is told when their opponent's connection ends. */
    static final String OPPONENT_DISCONNECTED = "Opponent disconnected";

    /**
     * Forgets {@code s}, which has disconnected. Its lobby, if it was in one, it leaves as
     * {@link #leaveLobby} does.
     *
     * <p>In a match, a player who may come back has their seat held open for
     * {@link RelayServer.Limits#resumeGraceMs()}, and the opponent is told to wait (PEER_LOST).
     * Otherwise the match ends, and the opponent is hung up.
     *
     * @param toldOpponent why the opponent is hung up ({@link #OPPONENT_DISCONNECTED}, or
     *                     {@link ClientSession#WENT_SILENT}); {@code null} when {@code s} already
     *                     said goodbye, so that the opponent is not told a second time
     * @param mayRejoin    whether {@code s} dropped rather than left: no goodbye, no hang-up, and a
     *                     client that rejoins. Only a match both of whose clients rejoin is held.
     */
    void leave(ClientSession s, String toldOpponent, boolean mayRejoin) {
        ClientSession hangUp = null;
        ClientSession waiting = null;
        synchronized (this) {
            Match match = matchOf.remove(s);
            if (match != null) {
                boolean host = match.host == s;
                ClientSession other = match.seat(!host);
                match.seat(host, null);
                if (mayRejoin && match.secret != null) {
                    holdOpen(match);
                    if (other != null) {
                        other.unpair(match.expiresAtNanos);
                        waiting = other;
                    }
                    log.accept("match " + match.id + ": " + s + " dropped; holding their seat for "
                            + resumeGraceMs / 1000 + " s");
                } else {
                    end(match, toldOpponent == null ? OPPONENT_LEFT : GAME_ENDED);
                    if (other != null) {
                        matchOf.remove(other);
                        hangUp = other;
                    }
                    log.accept("match " + match.id + " ended: " + s + " left");
                }
            }
        }
        if (waiting != null) waiting.tellPeerState();
        if (hangUp != null) hangUp.hangUp(toldOpponent);
        leaveLobby(s);
    }

    /**
     * Takes {@code s} out of the lobby it is in, if any. A joiner leaving re-lists the lobby and
     * tells its creator; a creator leaving closes it, and its joiner is put back to browsing or,
     * if it is an older client, hung up ({@link ClientSession#lobbyClosed}).
     *
     * @return whether {@code s} was in a lobby
     */
    boolean leaveLobby(ClientSession s) {
        ClientSession closedOn = null;     // a joiner whose lobby's creator left
        ClientSession leftBehind = null;   // a creator whose joiner left before the start
        synchronized (this) {
            Lobby lobby = lobbyOf.remove(s);
            if (lobby == null) return false;
            if (lobby.creator == s) {
                lobbies.remove(key(lobby.name));
                if (lobby.joiner != null) {
                    lobbyOf.remove(lobby.joiner);
                    closedOn = lobby.joiner;
                }
                log.accept("lobby '" + lobby.name + "' closed: " + s + " left");
            } else {
                lobby.joiner = null;
                lobby.joinerDeck = null;
                leftBehind = lobby.creator;
                log.accept(s + " left lobby '" + lobby.name + "'; it is open again");
            }
        }
        if (closedOn != null) closedOn.lobbyClosed();
        if (leftBehind != null) leftBehind.tellOpponent(s.username(), false);
        return true;
    }

    synchronized int lobbyCount() {
        return lobbies.size();
    }

    synchronized int matchCount() {
        return matches.size();
    }
}
