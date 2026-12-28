package shufflingway.net;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import shufflingway.AppSettings;
import shufflingway.DeckFormat;

/**
 * The client's half of a lobby on the relay server ({@code shufflingway.server.RelayServer}),
 * where neither player hosts: the server lists the open lobbies, lets a player create one (named,
 * optionally password-protected) or join one, picks the seed and the coin flip once both decks are
 * in, and then relays every in-game action between the two players unchanged.
 *
 * <p>The in-game protocol is the LAN one. The server gives the lobby's creator the host
 * <em>seat</em> ({@link MatchSetup#localIsHost()}), which keys the shuffle streams, the desync
 * checksums and who authors a later NEW_GAME's GAME_SETUP, exactly as hosting a LAN lobby does.
 *
 * <p>Order on the wire:
 * <pre>
 *   client → server : HELLO          (version, card checksum, username)
 *   server → client : HELLO          (accepted) or DISCONNECT (rejected, with a reason)
 *   client → server : LOBBY_LIST     (any number of times; while in a lobby, only to a browser server)
 *   server → client : LOBBY_LIST     (the lobbies this client could join, and to a browser the rest)
 *   client → server : LOBBY_CREATE or LOBBY_JOIN
 *   server → client : LOBBY_SETTINGS (now in the lobby) or LOBBY_ERROR (still browsing)
 *   server → client : LOBBY_OPPONENT (whenever someone takes or leaves the seat opposite)
 *   client → server : LOBBY_LEAVE    (browser server only: back out to the list; answered in kind)
 *   client → server : DECK_LIST      (the confirmed deck, plus the "resets" it was confirmed under)
 *   server → client : DECK_LIST      (the opponent's deck, once both are in)
 *   server → client : GAME_SETUP     (seed, coin flip, final settings, "seat", "matchId")
 *   ...then each side's in-game actions, relayed to the other as they arrive.
 * </pre>
 */
public final class RemoteLobbyExchange {

	private RemoteLobbyExchange() {}

	/** GAME_SETUP's {@code "seat"} value for the client given the host seat. */
	public static final String SEAT_HOST   = "host";
	public static final String SEAT_JOINER = "joiner";

	public static final int LOBBY_NAME_MAX_LENGTH = 24;
	public static final int PASSWORD_MAX_LENGTH   = 32;

	/**
	 * What a lobby name or username may not contain: the characters a Discord mention is written
	 * with, since the Discord bot posts the lobbies on the server and who is in them.
	 */
	public static final Pattern NAME_BANNED = Pattern.compile("[@<>]");

	/** {@code name} with every one of {@link #NAME_BANNED} taken out. */
	public static String withoutBanned(String name) {
		return NAME_BANNED.matcher(name).replaceAll("");
	}

	/**
	 * Client → server: who this client is, so the server can list it and pair it with a match — and
	 * that it understands LOBBY_OPPONENT and the lobby browser, which a server uses only with a
	 * client that says so.
	 */
	public static GameAction helloAction(String version, String cardChecksum) {
		return GameAction.of(ActionType.HELLO, new JSONObject()
				.put("version", version)
				.put("cardChecksum", cardChecksum)
				.put("username", AppSettings.getUsername())
				.put(LOBBY_NOTICES, true)
				.put(LOBBY_BROWSER, true)
				.put(LIST_MISMATCHED, true)
				.put(HEARTBEAT, true)
				.put(REJOIN, true));
	}

	/**
	 * The HELLO field a client sets to say it beats in a match: it sends a PING every
	 * {@link GameConnection#HEARTBEAT_MS} and swallows the ones it is sent. A server relays PINGs
	 * only to a client that says so, and gives up on one that says so and then goes silent.
	 */
	public static final String HEARTBEAT = "heartbeat";

	/** The HELLO field a client sets to be sent LOBBY_OPPONENT. */
	public static final String LOBBY_NOTICES = "lobbyNotices";

	/**
	 * The HELLO field each side sets to use the lobby browser: on the client's, to be listed every
	 * lobby and match and to be sent LOBBY_LEAVE; on the server's, that it takes LOBBY_LEAVE. Either
	 * side without it hangs up on a LOBBY_LEAVE, so neither sends one to the other.
	 */
	public static final String LOBBY_BROWSER = "lobbyBrowser";

	/**
	 * The HELLO field a browser client sets to be listed the games it cannot play in too, those on
	 * another version or card database, each marked with its {@link Mismatch}. A client that does
	 * not say so would offer to join them, so it is not sent them.
	 */
	public static final String LIST_MISMATCHED = "listMismatched";

	/** Client → server: leave the lobby this client is in, and go back to the list. */
	public static GameAction leaveAction() {
		return GameAction.of(ActionType.LOBBY_LEAVE);
	}

	/** Server → client: the client is out of its lobby; {@code reason} is blank if it asked to leave. */
	public static GameAction leftAction(String reason) {
		return GameAction.of(ActionType.LOBBY_LEAVE, new JSONObject().put("reason", reason));
	}

	/** Server → client: {@code username} has taken the seat opposite ({@code present}), or left it. */
	public static GameAction opponentAction(String username, boolean present) {
		return GameAction.of(ActionType.LOBBY_OPPONENT, new JSONObject()
				.put("username", username)
				.put("present", present));
	}

	/** Client → server: asks for the lobbies this client could join. */
	public static GameAction listAction() {
		return GameAction.of(ActionType.LOBBY_LIST);
	}

	/**
	 * Client → server: opens a lobby; {@code password} may be blank for an open one. The format
	 * and banlist are fixed for the lobby's life.
	 */
	public static GameAction createAction(String name, String password, boolean banlist, boolean debug,
			DeckFormat format) {
		return GameAction.of(ActionType.LOBBY_CREATE, new JSONObject()
				.put("name", name.trim())
				.put("password", password)
				.put("banlist", banlist)
				.put("debug", debug)
				.put("format", format.id()));
	}

	/** {@link #createAction(String, String, boolean, boolean, DeckFormat)} in Standard. */
	public static GameAction createAction(String name, String password, boolean banlist, boolean debug) {
		return createAction(name, password, banlist, debug, DeckFormat.STANDARD);
	}

	/** Client → server: takes the second seat in the lobby called {@code name}. */
	public static GameAction joinAction(String name, String password) {
		return GameAction.of(ActionType.LOBBY_JOIN, new JSONObject()
				.put("name", name)
				.put("password", password));
	}

	/**
	 * Client → server: the confirmed deck, as of the LOBBY_SETTINGS {@code resets} it was confirmed
	 * under. The server ignores one from before its latest reset.
	 */
	public static GameAction deckAction(int deckId, String deckName, int resets) throws SQLException {
		GameAction deck = LobbyExchange.deckListAction(deckId, deckName);
		deck.payload().put("resets", resets);
		return deck;
	}

	/**
	 * Reads the server's answer to {@link #helloAction}.
	 *
	 * @return whether the server offers the lobby browser ({@link #LOBBY_BROWSER}); an older one
	 *         lists only open lobbies, and only to a client in none, and has no LOBBY_LEAVE
	 * @throws IOException carrying the server's reason if it rejected this client, or if it answered
	 *                     with anything else
	 */
	public static boolean awaitWelcome(GameConnection conn) throws IOException {
		return awaitWelcomeOffer(conn).browses();
	}

	/** Where a listed lobby stands: a seat open, both taken but not started, or its match under way. */
	public enum LobbyState {
		OPEN("open"), FULL("full"), PLAYING("playing");

		private final String id;

		LobbyState(String id) { this.id = id; }

		public String id() { return id; }

		/** The state {@code id} names; a server that sends none, or one this client does not know, means open. */
		public static LobbyState of(String id) {
			for (LobbyState s : values()) if (s.id.equals(id)) return s;
			return OPEN;
		}
	}

	/** Why this client cannot play in a listed game, whoever sits in it: the client is not the same as its creator's. */
	public enum Mismatch {
		NONE(""), VERSION("version"), CARDS("cards");

		private final String id;

		Mismatch(String id) { this.id = id; }

		public String id() { return id; }

		/** The mismatch {@code id} names; none if blank, and a version one if this client does not know it. */
		public static Mismatch of(String id) {
			for (Mismatch m : values()) if (m.id.equals(id)) return m;
			return VERSION;
		}
	}

	/**
	 * One listed lobby. An older server lists only open lobbies, with no {@code state}, {@code
	 * opponent} or {@code yours}, and sends no format for Standard; one that predates {@link
	 * #LIST_MISMATCHED} lists only games this client could play in.
	 *
	 * @param opponent who holds the second seat, blank if no one does (or they set no name)
	 * @param yours    whether this client sits in it
	 * @param mismatch why this client cannot play in it, or {@link Mismatch#NONE}
	 * @param version  the client version it is on; sent only with a mismatch, else blank
	 */
	public record LobbyInfo(String name, String creator, boolean hasPassword, boolean banlist, boolean debug,
			DeckFormat format, LobbyState state, String opponent, boolean yours, Mismatch mismatch, String version) {

		public LobbyInfo(String name, String creator, boolean hasPassword, boolean banlist, boolean debug,
				DeckFormat format, LobbyState state, String opponent, boolean yours) {
			this(name, creator, hasPassword, banlist, debug, format, state, opponent, yours, Mismatch.NONE, "");
		}

		public LobbyInfo(String name, String creator, boolean hasPassword, boolean banlist, boolean debug,
				DeckFormat format) {
			this(name, creator, hasPassword, banlist, debug, format, LobbyState.OPEN, "", false);
		}

		public LobbyInfo(String name, String creator, boolean hasPassword, boolean banlist, boolean debug) {
			this(name, creator, hasPassword, banlist, debug, DeckFormat.STANDARD);
		}

		/** Whether this client could ask to take its open seat. */
		public boolean joinable() {
			return state == LobbyState.OPEN && !yours && mismatch == Mismatch.NONE;
		}
	}

	public static List<LobbyInfo> lobbiesOf(GameAction action) {
		JSONArray arr = action.payload().optJSONArray("lobbies");
		List<LobbyInfo> out = new ArrayList<>();
		if (arr == null) return out;
		for (int i = 0; i < arr.length(); i++) {
			JSONObject o = arr.optJSONObject(i);
			if (o == null) continue;
			out.add(new LobbyInfo(o.optString("name"), o.optString("creator"),
					o.optBoolean("password"), o.optBoolean("banlist"), o.optBoolean("debug"),
					LobbyExchange.formatOf(o), LobbyState.of(o.optString("state")),
					o.optString("opponent"), o.optBoolean("yours"),
					Mismatch.of(o.optString("mismatch")), o.optString("version")));
		}
		return out;
	}

	/** What the server says while this client browses and waits; each runs on the reading thread. */
	public interface LobbyListener {
		void onLobbies(List<LobbyInfo> lobbies);
		/** A create, join or deck was refused; the connection stays open. */
		void onError(String reason);
		/** The server's lobby options: the first one means this client is now in a lobby. */
		void onSettings(LobbyExchange.LobbySettings settings);
		/**
		 * {@code username} (blank if they set none) has taken the seat opposite, or left it
		 * ({@code present} false). Never sent by a server that predates it.
		 */
		default void onOpponent(String username, boolean present) { }
		/**
		 * This client is out of its lobby and browsing again: it asked to leave ({@code reason}
		 * blank), or the lobby's creator left. Sent only by a browser server.
		 */
		default void onLeft(String reason) { }
	}

	/** What the server sent to start the match: the opponent's deck and the GAME_SETUP. */
	public record RemoteMatch(LobbyExchange.RemoteDeck opponent, GameAction gameSetup) {

		/** The match as this client plays it, with {@code localDeckId} as the deck it confirmed. */
		public MatchSetup toSetup(int localDeckId) {
			JSONObject p = gameSetup.payload();
			return new MatchSetup(localDeckId, opponent.serials(), opponent.name(), opponent.username(),
					p.getLong("seed"),
					SEAT_HOST.equals(p.optString("seat")),
					p.getBoolean("hostGoesFirst"),
					p.optBoolean("debug", false),
					p.optBoolean("banlist", false),
					opponent.counterColor(),
					LobbyExchange.formatOf(p));
		}

		/** The server's id for this game, for its logs; {@code ""} if it sent none. */
		public String matchId() {
			return gameSetup.payload().optString("matchId", "");
		}

		/** Which seat this client holds: {@link #SEAT_HOST} or {@link #SEAT_JOINER}. */
		public String seat() {
			return gameSetup.payload().optString("seat", "");
		}

		/**
		 * The secret that lets this client back into the game after its connection drops, shared
		 * only with the two players; {@code ""} from a server that does not offer rejoining.
		 */
		public String resumeSecret() {
			return gameSetup.payload().optString(RESUME_SECRET, "");
		}

		/**
		 * The RESUME that puts a new connection back in this client's seat, or {@code null} when
		 * this match cannot be rejoined.
		 */
		public GameAction resumeAction() {
			return RemoteLobbyExchange.resumeAction(matchId(), resumeSecret(), seat());
		}
	}

	/**
	 * The RESUME that puts a new connection back in {@code seat} of match {@code matchId}, or
	 * {@code null} if any part is missing, so that the match cannot be rejoined.
	 */
	public static GameAction resumeAction(String matchId, String secret, String seat) {
		if (matchId.isEmpty() || secret.isEmpty() || seat.isEmpty()) return null;
		return GameAction.of(ActionType.RESUME, new JSONObject()
				.put("matchId", matchId)
				.put("secret", secret)
				.put("seat", seat));
	}

	/** GAME_SETUP's field for {@link RemoteMatch#resumeSecret()}. */
	public static final String RESUME_SECRET = "resumeSecret";

	/**
	 * The HELLO field each side sets to say it can rejoin a match: the client, that it sends
	 * RESUME after a drop and numbers its game messages; the server, that it holds a dropped
	 * player's seat open and takes a RESUME. A match is held open only when both players' clients
	 * said so. One that did not keeps the old rule: a drop ends the game.
	 */
	public static final String REJOIN = "rejoin";

	/**
	 * The value of {@link #REJOIN} on a DISCONNECT that answers a RESUME the server will not take:
	 * the game is over, and the client stops trying to rejoin it.
	 */
	public static final String REFUSED = "refused";

	/**
	 * The RESUME field of a player who has left while apart from the game, carrying the reason
	 * their goodbye gave. The far side ends the game with that reason instead of putting them back:
	 * its opponent is told at once, rather than waiting out the time a dropped player is given.
	 */
	public static final String GOODBYE = "goodbye";

	/** The server's answer to {@link #helloAction}: what it offers. */
	public record Welcome(boolean browses, boolean rejoins) {}

	/**
	 * Reads the server's answer to {@link #helloAction}.
	 *
	 * @throws IOException as {@link #awaitWelcome} does
	 */
	public static Welcome awaitWelcomeOffer(GameConnection conn) throws IOException {
		GameAction response = conn.receiveSync();
		if (response.type() == ActionType.DISCONNECT) {
			throw new IOException(response.payload().optString("reason", "Rejected by server"));
		}
		if (response.type() != ActionType.HELLO) {
			throw new IOException("Unexpected " + response.type() + " from server");
		}
		return new Welcome(response.payload().optBoolean(LOBBY_BROWSER, false),
				response.payload().optBoolean(REJOIN, false));
	}

	/**
	 * Reads the server until it starts the match, handing each lobby list, refusal and settings
	 * change to {@code listener} on this thread, in wire order. Requests (list, create, join, deck)
	 * are sent from outside, whenever the player makes them.
	 *
	 * @throws IOException if the connection drops, the server sends a DISCONNECT (its reason is the
	 *                     message), starts without having sent the opponent's deck, or sends
	 *                     anything else
	 */
	public static RemoteMatch awaitMatch(GameConnection conn, LobbyListener listener) throws IOException {
		LobbyExchange.RemoteDeck opponent = null;
		while (true) {
			GameAction action = conn.receiveSync();
			switch (action.type()) {
				case LOBBY_LIST -> listener.onLobbies(lobbiesOf(action));
				case LOBBY_ERROR -> listener.onError(action.payload().optString("reason", "Refused by server"));
				case LOBBY_SETTINGS -> listener.onSettings(LobbyExchange.settingsOf(action));
				case LOBBY_OPPONENT -> listener.onOpponent(action.payload().optString("username", ""),
						action.payload().optBoolean("present", true));
				case LOBBY_LEAVE -> listener.onLeft(action.payload().optString("reason", ""));
				case DECK_LIST -> opponent = LobbyExchange.remoteDeckOf(action);
				case GAME_SETUP -> {
					if (opponent == null) throw new IOException("Server started the match without an opponent's deck");
					return new RemoteMatch(opponent, action);
				}
				case PING -> { }
				case DISCONNECT -> throw new IOException(
						action.payload().optString("reason", "Server closed the lobby"));
				default -> throw new IOException("Unexpected " + action.type() + " in the lobby");
			}
		}
	}
}
