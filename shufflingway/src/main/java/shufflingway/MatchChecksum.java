package shufflingway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Hashes the parts of a networked game that both clients must agree on, so a divergence is
 * caught where it happened instead of surfacing ten turns later as an impossible board.
 *
 * <p>A digest is a map from each zone to a hash of what is in it, not one hash of everything, so two
 * that disagree say where ({@link #differences}). Only the hashes cross the wire and only the zones'
 * names reach the log: a player's hand and deck are not theirs to read there.
 *
 * <p>Zones are named from the <em>host/joiner</em> point of view rather than P1/P2: each client shows
 * itself as P1, so the two disagree about which player any given zone belongs to. Naming them by
 * owner makes the two digests directly comparable.
 *
 * <p>The wire addresses a card by its position in its zone, so the order counts. A hand or a deck is
 * hashed in its order: two clients holding one in different orders play, or draw, different cards next.
 * An open pile (the Break Zone, the Damage Zone, the cards removed from the game) has a second hash for
 * its order, which goes wrong only once a card is picked out of it ({@link #differOnlyInOrder}).
 */
final class MatchChecksum {

	/** What a zone's name in a digest begins with: whose it is. */
	private static final String HOST = "host ", JOINER = "joiner ";

	/** What the name of a pile's second hash ends with: the order of its cards, which the first leaves out. */
	private static final String ORDER = " order";

	private MatchChecksum() {}

	/**
	 * Digests both decks in their freshly shuffled order plus the agreed first player.
	 * Call before any card is drawn — this is the assertion that the deal itself matched.
	 *
	 * @param localIsHost   whether this client hosted, i.e. whether P1 here is the host
	 * @param hostGoesFirst the agreed coin flip
	 */
	static Map<String, String> ofOpeningDeal(GameState state, boolean localIsHost, boolean hostGoesFirst) {
		Map<String, String> digest = new LinkedHashMap<>();
		digest.put("first player", hostGoesFirst ? "host" : "joiner");
		for (boolean isP1Seat : new boolean[] { localIsHost, !localIsHost }) {
			String side = isP1Seat == localIsHost ? HOST : JOINER;
			put(digest, side + "deck",    cardLines(isP1Seat ? state.getP1MainDeck() : state.getP2MainDeck()));
			put(digest, side + "LB deck", cardLines(isP1Seat ? state.getP1LbDeck()   : state.getP2LbDeck()));
		}
		return digest;
	}

	/**
	 * Digests the whole board as a turn's Main Phase 1 begins. Cheap enough to run every turn, and
	 * catches drift as soon as it appears rather than at whatever later point it first becomes visible.
	 *
	 * @param localIsHost whether P1 on this client is the host
	 */
	static Map<String, String> ofTurnStart(MainWindow mw, boolean localIsHost, int turn) {
		return ofBoard(mw, localIsHost, "turn", turn);
	}

	/**
	 * Digests the board at a combat boundary — the end of one battle.
	 *
	 * <p>Combat is where the two clients do the most independent work: each resolves the same
	 * battle from its own side, off a declaration and an answer that crossed the wire. Waiting for
	 * the next turn to compare would let a mis-assigned point of damage sit undetected through
	 * every attack that followed it.
	 *
	 * @param battle the battle's sequence number, which is what pairs this digest with the
	 *               opponent's for the same combat — see {@code MainWindow.sendCombatChecksum}
	 */
	static Map<String, String> ofCombat(MainWindow mw, boolean localIsHost, int battle) {
		return ofBoard(mw, localIsHost, "battle", battle);
	}

	/**
	 * What two digests of one moment disagree on, as this client's player would name it — "your hand,
	 * deck; their Break Zone" — or an empty string when they agree.
	 */
	static String differences(Map<String, String> local, Map<String, String> remote, boolean localIsHost) {
		Set<String> zones = new LinkedHashSet<>(local.keySet());
		zones.addAll(remote.keySet());
		List<String> yours = new ArrayList<>(), theirs = new ArrayList<>(), parts = new ArrayList<>();
		for (String zone : zones) {
			if (!differs(local, remote, zone)) continue;
			// A pile holding different cards has them in a different order too, which says nothing more.
			if (zone.endsWith(ORDER) && differs(local, remote, zone.substring(0, zone.length() - ORDER.length()))) continue;
			if      (zone.startsWith(HOST))   (localIsHost ? yours : theirs).add(zone.substring(HOST.length()));
			else if (zone.startsWith(JOINER)) (localIsHost ? theirs : yours).add(zone.substring(JOINER.length()));
			else parts.add(zone);
		}
		if (!yours.isEmpty())  parts.add("your "  + String.join(", ", yours));
		if (!theirs.isEmpty()) parts.add("their " + String.join(", ", theirs));
		return String.join("; ", parts);
	}

	/** Whether all that two digests disagree on is the order of a pile that both agree on the cards of. */
	static boolean differOnlyInOrder(Map<String, String> local, Map<String, String> remote) {
		Set<String> zones = new LinkedHashSet<>(local.keySet());
		zones.addAll(remote.keySet());
		zones.removeIf(zone -> !differs(local, remote, zone));
		return !zones.isEmpty() && zones.stream().allMatch(zone -> zone.endsWith(ORDER));
	}

	private static boolean differs(Map<String, String> local, Map<String, String> remote, String zone) {
		return !Objects.equals(local.get(zone), remote.get(zone));
	}

	private static Map<String, String> ofBoard(MainWindow mw, boolean localIsHost, String moment, int number) {
		Map<String, String> digest = new LinkedHashMap<>();
		digest.put(moment, String.valueOf(number));
		putSide(digest, HOST,   mw, localIsHost);
		putSide(digest, JOINER, mw, !localIsHost);
		return digest;
	}

	/** Adds one player's zones, chosen by whether they sit in the P1 or P2 seat here. */
	private static void putSide(Map<String, String> digest, String side, MainWindow mw, boolean isP1Seat) {
		GameState state = mw.gameState;
		put(digest, side + "hand",        cardLines(isP1Seat ? state.getP1Hand()       : state.getP2Hand()));
		put(digest, side + "deck",        cardLines(isP1Seat ? state.getP1MainDeck()   : state.getP2MainDeck()));
		putPile(digest, side + "Break Zone",  cardLines(isP1Seat ? state.getP1BreakZone()  : state.getP2BreakZone()));
		putPile(digest, side + "Damage Zone", cardLines(isP1Seat ? state.getP1DamageZone() : state.getP2DamageZone()));

		StringBuilder removed = new StringBuilder(), warped = new StringBuilder();
		for (CardData c : isP1Seat ? state.getP1PermanentRfp() : state.getP2PermanentRfp())
			removed.append(cardLine(c)).append(state.isFaceDownInRfp(c) ? "|face down" : "").append('\n');
		for (GameState.WarpEntry e : isP1Seat ? state.getP1WarpZone() : state.getP2WarpZone())
			warped.append(cardLine(e.card)).append('|').append(e.counters).append('\n');
		putPile(digest, side + "removed cards", removed);
		put(digest, side + "Warp cards",    warped);
		digest.put(side + "Crystals", String.valueOf(isP1Seat ? state.getP1Crystals() : state.getP2Crystals()));
		// Which LB cards are face up, not the deck's contents — those never change and are already
		// digested at the opening deal. A card played out of the LB deck stays in the list and is
		// marked here instead. Sorted, because the set's own order is not something two clients share.
		put(digest, side + "used LB cards",
				new TreeSet<>(isP1Seat ? mw.spentLbIndices : mw.p2SpentLbIndices).toString());

		putField(digest, side, mw, isP1Seat);
	}

	/**
	 * One player's field: the cards in each row, and apart from them the state a battle moves, what the
	 * cards count as in one, and their counters.
	 *
	 * <p>Names alone would let two clients agree on a board where one had applied a battle's damage and
	 * the other had not — exactly the divergence a combat digest exists to catch, and one that stays
	 * invisible until the damaged card is broken by something else entirely. Dull state is in for the
	 * same reason: attacking dulls, and a missed dull is a free extra attack. Power and traits are in
	 * because a grant only one client applied decides the next battle, not this one.
	 */
	private static void putField(Map<String, String> digest, String side, MainWindow mw, boolean isP1Seat) {
		Map<ForwardTarget.CardZone, StringBuilder> rows = new LinkedHashMap<>();
		rows.put(ForwardTarget.CardZone.FORWARD, new StringBuilder());
		rows.put(ForwardTarget.CardZone.BACKUP,  new StringBuilder());
		rows.put(ForwardTarget.CardZone.MONSTER, new StringBuilder());
		StringBuilder states = new StringBuilder(), strengths = new StringBuilder(), counters = new StringBuilder();
		for (ForwardTarget t : mw.slotsOfType(isP1Seat, true, true, true)) {
			CardData card = mw.fieldCardDataOrNull(t);
			String   slot = t.zone() + " " + t.idx();
			rows.get(t.zone()).append(slot).append('|').append(cardLine(card)).append('\n');
			states.append(slot)
					.append('|').append(mw.fieldCombatDamage(isP1Seat, t.zone(), t.idx()))
					.append('|').append(mw.fieldSlotStateAt(t))
					.append('|').append(mw.fieldSlotFrozenAt(t)).append('\n');
			if (mw.isFieldForward(card, isP1Seat)) {
				Set<CardData.Trait> traits = EnumSet.noneOf(CardData.Trait.class);
				for (CardData.Trait trait : CardData.Trait.values())
					if (mw.fieldForwardTrait(isP1Seat, t.zone(), t.idx(), trait)) traits.add(trait);
				strengths.append(slot)
						.append('|').append(mw.fieldForwardPower(isP1Seat, t.zone(), t.idx()))
						.append('|').append(traits).append('\n');
			}
			Map<String, Integer> held = new TreeMap<>(mw.gameState.getCountersMap(card));
			if (!held.isEmpty()) counters.append(slot).append('|').append(held).append('\n');
		}
		put(digest, side + "Forwards", rows.get(ForwardTarget.CardZone.FORWARD));
		put(digest, side + "Backups",  rows.get(ForwardTarget.CardZone.BACKUP));
		put(digest, side + "Monsters", rows.get(ForwardTarget.CardZone.MONSTER));
		put(digest, side + "damage or dull state", states);
		put(digest, side + "power or traits",      strengths);
		put(digest, side + "counters",             counters);
	}

	private static StringBuilder cardLines(Collection<CardData> cards) {
		StringBuilder sb = new StringBuilder();
		for (CardData c : cards) sb.append(cardLine(c)).append('\n');
		return sb;
	}

	/**
	 * What tells {@code c} from another card. The lobby has already compared the two card databases, text
	 * included, so this only has to tell printings apart, not prove that they are what they claim.
	 */
	private static String cardLine(CardData c) {
		return c.name() + '|' + c.cost() + '|' + c.element() + '|' + c.type() + '|' + c.power()
				+ '|' + Objects.requireNonNullElse(c.textEn(), "").hashCode();
	}

	/** Records a pile's cards, one to a line, under {@code zone} whatever their order, and the order beside them. */
	private static void putPile(Map<String, String> digest, String zone, CharSequence lines) {
		put(digest, zone, lines.toString().lines().sorted().collect(Collectors.joining("\n")));
		put(digest, zone + ORDER, lines);
	}

	/** Records {@code contents} under {@code zone} as a hash short enough to send one for every zone. */
	private static void put(Map<String, String> digest, String zone, CharSequence contents) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256")
					.digest(contents.toString().getBytes(StandardCharsets.UTF_8));
			digest.put(zone, HexFormat.of().formatHex(hash, 0, 8));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
	}
}
