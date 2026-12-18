package shufflingway.server;

import org.json.JSONArray;
import org.json.JSONObject;
import shufflingway.DeckFormat;
import shufflingway.net.ActionType;
import shufflingway.net.GameAction;
import shufflingway.net.LobbyExchange;
import shufflingway.net.RemoteLobbyExchange;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Every lobby and match on the server, behind one lock.
 *
 * <p>A lobby is listed as open from the moment its creator opens it until a second player takes the
 * other seat; it then keeps its name, listed as full to a browser and not at all to an older
 * client, until both players have confirmed a deck and the match starts. From then on it is a
 * {@link Match}, filed under its id and listed to a browser as playing, and the two sessions relay
 * to each other directly (see {@link ClientSession#peer()}) without consulting the registry.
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

    /** A started game, in the lobby it started from: the creator holds the host seat. */
    record Match(UUID id, Lobby lobby, ClientSession host, ClientSession joiner) {
        String lobbyName() { return lobby.name; }
    }

    /** Most matches under way listed to one browser, so a busy server's list stays a sane size. */
    static final int MAX_LISTED_MATCHES = 100;

    private final Map<String, Lobby> lobbies = new HashMap<>();
    private final Map<ClientSession, Lobby> lobbyOf = new HashMap<>();
    private final Map<UUID, Match> matches = new HashMap<>();
    private final Map<ClientSession, Match> matchOf = new HashMap<>();
    private final Random random = new SecureRandom();
    private final Consumer<String> log;

    LobbyRegistry(Consumer<String> log) {
        this.log = log;
    }

    private static String key(String lobbyName) {
        return lobbyName.toLowerCase(Locale.ROOT);
    }

    /**
     * Why {@code joiner} cannot play {@code creator}, or {@code null} if they can. The same rule a
     * LAN host applies: matching versions (unless either is a dev build) and card databases.
     */
    static String incompatibility(ClientSession creator, ClientSession joiner) {
        boolean dev = "dev".equals(creator.version()) || "dev".equals(joiner.version());
        if (!dev && !creator.version().equals(joiner.version())) {
            return "Version mismatch (lobby: " + creator.version() + ", you: " + joiner.version() + ")";
        }
        if (!creator.cardChecksum().equals(joiner.cardChecksum())) {
            return "Card database mismatch — re-sync card data and try again";
        }
        return null;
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
     * {@link #MAX_LISTED_MATCHES} matches under way, each with its state; still only those on its
     * version and card database.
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
                    if (incompatibility(l.creator, s) != null) continue;
                    rows.add(entry(l, l.joiner == null ? RemoteLobbyExchange.LobbyState.OPEN
                            : RemoteLobbyExchange.LobbyState.FULL, l.joiner, l == mine));
                }
                matches.values().stream()
                        .filter(m -> incompatibility(m.host(), s) == null)
                        .limit(MAX_LISTED_MATCHES)
                        .forEach(m -> rows.add(entry(m.lobby(), RemoteLobbyExchange.LobbyState.PLAYING, m.joiner(), false)));
            }
        }
        rows.sort((a, b) -> a.getString("name").compareToIgnoreCase(b.getString("name")));
        return GameAction.of(ActionType.LOBBY_LIST, new JSONObject().put("lobbies", new JSONArray(rows)));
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

    /** {@code l} as a browser is listed it: with its state, who holds its second seat, and whether it is the browser's. */
    private static JSONObject entry(Lobby l, RemoteLobbyExchange.LobbyState state, ClientSession second, boolean yours) {
        return entry(l)
                .put("state", state.id())
                .put("opponent", second == null ? "" : second.username())
                .put("yours", yours);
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

                match = new Match(UUID.randomUUID(), lobby, lobby.creator, lobby.joiner);
                hostDeck = lobby.creatorDeck;
                joinerDeck = lobby.joinerDeck;
                lobbies.remove(key(lobby.name));
                lobbyOf.remove(match.host());
                lobbyOf.remove(match.joiner());
                matches.put(match.id(), match);
                matchOf.put(match.host(), match);
                matchOf.put(match.joiner(), match);
                match.host().pairWith(match.joiner());
                match.joiner().pairWith(match.host());
            }
        }
        if (match == null) {
            s.send(error("Join or create a lobby before choosing a deck"));
            return;
        }
        long seed = random.nextLong();
        boolean hostGoesFirst = random.nextBoolean();
        ClientSession.sendToBoth(
                match.host(), List.of(
                        deckOf(joinerDeck),
                        setup(match, seed, hostGoesFirst, lobby, RemoteLobbyExchange.SEAT_HOST)),
                match.joiner(), List.of(
                        deckOf(hostDeck),
                        setup(match, seed, hostGoesFirst, lobby, RemoteLobbyExchange.SEAT_JOINER)));
        log.accept("match " + match.id() + " started in lobby '" + match.lobbyName() + "': "
                + match.host() + " (host) vs " + match.joiner());
    }

    private static GameAction deckOf(JSONObject deck) {
        JSONObject p = new JSONObject(deck.toString());
        p.remove("resets");
        return GameAction.of(ActionType.DECK_LIST, p);
    }

    private static GameAction setup(Match m, long seed, boolean hostGoesFirst, Lobby lobby, String seat) {
        return GameAction.of(ActionType.GAME_SETUP, new JSONObject()
                .put("seed", seed)
                .put("hostGoesFirst", hostGoesFirst)
                .put("debug", lobby.debug)
                .put("banlist", lobby.banlist)
                .put("format", lobby.format.id())
                .put("seat", seat)
                .put("matchId", m.id().toString()));
    }

    // ---------------------------------------------------------------------------------------------
    // Leaving
    // ---------------------------------------------------------------------------------------------

    /**
     * Forgets {@code s}, which has disconnected, and hangs up whoever it leaves behind in a match.
     * Its lobby, if it was in one, it leaves as {@link #leaveLobby} does.
     *
     * @param saidGoodbye whether {@code s} already told its opponent it was leaving, in which case
     *                    the opponent is not told a second time
     */
    void leave(ClientSession s, boolean saidGoodbye) {
        ClientSession hangUp = null;
        synchronized (this) {
            Match match = matchOf.remove(s);
            if (match != null) {
                matches.remove(match.id());
                hangUp = match.host() == s ? match.joiner() : match.host();
                matchOf.remove(hangUp);
                log.accept("match " + match.id() + " ended: " + s + " left");
            }
        }
        if (hangUp != null) hangUp.hangUp(saidGoodbye ? null : "Opponent disconnected");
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
