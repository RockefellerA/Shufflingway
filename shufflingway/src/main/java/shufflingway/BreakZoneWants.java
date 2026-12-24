package shufflingway;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Which cards in its Break Zone the CPU, always P2, may want back, so that a cost or an effect that takes
 * cards out of there takes the ones it will miss least. Read off the board once, as it stands when built.
 *
 * <p>A card is wanted back when another of P2's cards could fetch it — "Choose 1 Forward in your Break Zone.
 * Add it to your hand." — or when it can be used or cast from where it is. A fetcher wants what it would
 * choose: the dearest cards its choice takes, as many as it takes, and no card another fetcher has claimed.
 * One in P2's hand or on its field claims ahead of one still in its deck, whose cards P2 knows, though not
 * their order.
 */
final class BreakZoneWants {

	/** The CP a card in hand is worth: what discarding it makes. */
	private static final int CP_PER_CARD = 2;

	/** How soon P2 could want a card back: not at all, once it draws the card that fetches it, or now. */
	private enum Want { NONE, LATER, NOW }

	/**
	 * A choice in its controller's Break Zone a card prints: what it reaches, whether what it takes goes to
	 * the field or to hand, and how many of the cards chosen do.
	 */
	private record Fetch(TargetSpec spec, Rider rider, boolean ontoField, int most) {}

	/**
	 * What a choice asks of its picks that a {@link TargetSpec} has no slot for: the words that say so, taken
	 * out of the text before the rest of the choice is read, and the test they stand for.
	 */
	private enum Rider {
		/** 25-044C Ceodore. */
		HAS_WARP("\\s+with\\s+Warp\\b"),
		/** 27-027L Kefka: within the cost of the P1 Forward chosen with it. */
		WITHIN_A_FOE("\\s+with\\s+a\\s+cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+that\\s+Forward\\b"),
		/** 14-072R Hojo: below the cost of the Forward of P2's own given up for it. */
		BELOW_ONE_OF_ITS_OWN("\\s+with\\s+a\\s+cost\\s+inferior\\s+to\\s+that\\s+of\\s+the\\s+removed\\s+Forward\\b"),
		/** 5-076C Botanist: another of a Character P2 controls. */
		NAMED_AS_ONE_OF_ITS_OWN("\\s+with\\s+the\\s+same\\s+name\\b"),
		/** 3-087H Zeromus, the Condemner. */
		WITHIN_ITS_DAMAGE("\\s+of\\s+cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+damage\\s+you\\s+have\\s+been\\s+dealt\\b"),
		/** 23-061H Warrior of Light, whose player names the X, and 13-110H Unei: any card the rest admits. */
		ANY("\\s+of\\s+cost\\s+X\\b|,\\s+each\\s+with\\s+a\\s+different\\s+cost\\b");

		private final Pattern words;

		Rider(String words) { this.words = Pattern.compile("(?i)" + words); }

		/** The rider {@code choice} carries; {@link #ANY} when it has none. */
		static Rider in(String choice) {
			return Arrays.stream(values()).filter(r -> r.words.matcher(choice).find()).findFirst().orElse(ANY);
		}

		boolean admits(CardData c, CardData source, MainWindow mw) {
			return switch (this) {
				case ANY          -> true;
				case HAS_WARP     -> c.hasWarp();
				case WITHIN_A_FOE -> mw.p1ForwardCards.stream().anyMatch(foe -> c.cost() <= foe.cost());
				case BELOW_ONE_OF_ITS_OWN -> Stream.concat(mw.p2ForwardCards.stream(), Stream.of(source))
						.anyMatch(own -> own.isForward() && c.cost() < own.cost());
				case NAMED_AS_ONE_OF_ITS_OWN -> fieldOf(mw).anyMatch(own -> !own.multicard() && own.name().equalsIgnoreCase(c.name()));
				case WITHIN_ITS_DAMAGE -> c.cost() <= mw.gameState.getP2DamageZone().size();
			};
		}
	}

	/** One of P2's cards that could fetch now, and the cards it could take, dearest first. */
	private record Fetcher(Fetch fetch, List<CardData> takes) {}

	/**
	 * "Choose 1 Forward of cost 4 or less in your Break Zone. Play it onto the field.", and what follows it,
	 * which may be in the same sentence: "select 1 Card Name Ultros in your Break Zone and play it onto the
	 * field." (14-101R)
	 */
	private static final Pattern CHOICE = Pattern.compile(
			"(?i)\\b(?:choose|select)\\s+(?=(?:up\\s+to\\s+)?\\d|any\\s+number\\s+of\\b)"
			+ "(?<what>[^.]*?\\b(?:in|from)\\s+your\\s+Break\\s+Zone\\b(?:(?!\\s+and\\s+(?:add|play|return)\\b)[^.])*)"
			+ "(?:\\.|\\s+and\\b)(?<then>[^.]*(?:\\.[^.]*)?)");
	/** "play all the Card Name Wendigo from your Break Zone onto the field dull" (27-047H), with no choice made. */
	private static final Pattern ALL_OF = Pattern.compile(
			"(?i)\\bplay\\s+all\\s+(?:the\\s+)?(?<what>[^.]*?)\\s+from\\s+your\\s+Break\\s+Zone\\s+onto\\s+the\\s+field\\b");
	private static final Pattern ANY_NUMBER_OF = Pattern.compile("(?i)^any\\s+number\\s+of\\b");
	/** The part of a two-part choice — "1 Forward opponent controls and 1 Forward … in your Break Zone" — made there. */
	private static final Pattern PART_THERE = Pattern.compile(
			"(?i)(?:up\\s+to\\s+)?\\d+\\s+(?:(?!\\band\\s+(?:up\\s+to\\s+)?\\d).)*?\\bin\\s+your\\s+Break\\s+Zone\\b");
	private static final Pattern ONTO_FIELD = Pattern.compile(
			"(?i)\\bplay\\s+(?:it|them|the\\s+(?:former|latter))\\s+onto\\s+(?:the|your)\\s+field\\b");
	/** Group {@code some}: how many of the cards chosen, where it is not all of them (3-126H Eiko). */
	private static final Pattern TO_HAND_OR_CAST = Pattern.compile(
			"(?i)\\b(?:add|return)\\s+(?:it|them|(?<some>\\d+)\\s+of\\s+them|the\\s+(?:former|latter))\\s+to\\s+your\\s+hand\\b"
			+ "|\\bcast\\s+(?:it|them|the\\s+other\\s+Summon)\\b");
	/** As many cards as a choice of any number takes. */
	private static final String ANY_NUMBER = "up to 99";

	/** The choices each card prints, read once. */
	private static final Map<CardData, List<Fetch>> PRINTED = Collections.synchronizedMap(new WeakHashMap<>());

	private final MainWindow mw;
	private final List<CardData> zone;
	/** The fetches P2 could make now: those of its hand, then those of its field. */
	private final List<Fetcher> held = new ArrayList<>();
	private final Map<CardData, Want> wants = new IdentityHashMap<>();
	private final Set<CardData> usableThere = Collections.newSetFromMap(new IdentityHashMap<>());

	BreakZoneWants(MainWindow mw) {
		this.mw   = mw;
		this.zone = List.copyOf(mw.gameState.getP2BreakZone());
		if (zone.isEmpty()) return;
		for (CardData c : zone)
			if (mw.bzPlayableP2.containsKey(c) || c.actionAbilities().stream().anyMatch(a -> a.breakZoneOnly() != null)) usableThere.add(c);
		mw.gameState.getP2Hand().forEach(c -> held.addAll(fetchersOn(c, false)));
		fieldOf(mw).filter(c -> !mw.lostAbilitiesCards.contains(c)).forEach(c -> held.addAll(fetchersOn(c, true)));
		Set<CardData> claimed = Collections.newSetFromMap(new IdentityHashMap<>());
		claimAll(Set.of(), claimed);
		claimed.addAll(usableThere);
		claimed.forEach(c -> wants.put(c, Want.NOW));
		for (CardData c : mw.gameState.getP2MainDeck())
			for (Fetcher f : fetchersOn(c, false))
				for (CardData wanted : claim(f, Set.of(), claimed)) wants.put(wanted, Want.LATER);
	}

	/** The Characters P2 controls. */
	private static Stream<CardData> fieldOf(MainWindow mw) {
		return Stream.of(mw.p2ForwardCards, Arrays.asList(mw.p2BackupCards), mw.p2MonsterCards)
				.flatMap(Collection::stream).filter(Objects::nonNull);
	}

	private List<Fetcher> fetchersOn(CardData card, boolean onField) {
		return printedBy(card, onField).stream().map(f -> new Fetcher(f, takenBy(f, card))).toList();
	}

	/** Cards P2 will not want back, then those it may once it draws what fetches them, then those it could have back now. */
	Comparator<CardData> leastWantedFirst() {
		return Comparator.comparing((CardData c) -> wants.getOrDefault(c, Want.NONE));
	}

	/** Cards in the order P2 gives them up: {@link #leastWantedFirst}, the cheapest of each first. */
	Comparator<CardData> leastMissedFirst() {
		return leastWantedFirst().thenComparingInt(CardData::cost);
	}

	/**
	 * What P2 loses, in CP, when {@code gone} leave its Break Zone: what the fetches it could make now would
	 * have brought back that they no longer do — a card, and its cost where it goes straight to the field —
	 * and a card for each of them it could have used from there.
	 */
	int lostWith(Collection<CardData> gone) {
		if (held.isEmpty() && usableThere.isEmpty()) return 0;
		Set<CardData> removed = Collections.newSetFromMap(new IdentityHashMap<>());
		removed.addAll(gone);
		int fetched = claimAll(Set.of(), Collections.newSetFromMap(new IdentityHashMap<>()))
				- claimAll(removed, Collections.newSetFromMap(new IdentityHashMap<>()));
		return Math.max(0, fetched) + CP_PER_CARD * (int) removed.stream().filter(usableThere::contains).count();
	}

	/**
	 * What {@code text}, resolving now for P2 off {@code source}, brings back out of the Break Zone, in CP as
	 * {@link #lostWith} counts it, or {@code null} when it is not one such choice and nothing else.
	 */
	Integer broughtBackBy(String text, CardData source) {
		Matcher m = CHOICE.matcher(text);
		if (!m.matches()) return null;
		String then = m.group("then").replaceFirst("\\.$", "").trim();
		if (!ONTO_FIELD.matcher(then).matches() && !TO_HAND_OR_CAST.matcher(then).matches()) return null;
		List<Fetch> fetches = fetchesIn(List.of(text), source);
		if (fetches.isEmpty()) return null;
		int worth = 0;
		for (Fetch f : fetches)
			for (CardData c : takenBy(f, source).stream().limit(f.most()).toList()) worth += CP_PER_CARD + (f.ontoField() ? c.cost() : 0);
		return worth;
	}

	/** What the fetches P2 could make now bring back between them with {@code gone} out of the zone, noting it in {@code claimed}. */
	private int claimAll(Set<CardData> gone, Set<CardData> claimed) {
		int worth = 0;
		for (Fetcher f : held)
			for (CardData c : claim(f, gone, claimed)) worth += CP_PER_CARD + (f.fetch().ontoField() ? c.cost() : 0);
		return worth;
	}

	/** The cards {@code f} takes with {@code gone} out of the zone, passing over those {@code claimed} and adding its own. */
	private static List<CardData> claim(Fetcher f, Set<CardData> gone, Set<CardData> claimed) {
		List<CardData> takes = f.takes().stream().filter(c -> !gone.contains(c) && !claimed.contains(c))
				.limit(f.fetch().most()).toList();
		claimed.addAll(takes);
		return takes;
	}

	/**
	 * The cards {@code f} on {@code source} could choose now, in the order the CPU would: one that could stay on
	 * the field ahead of one that could not, then the dearest.
	 */
	private List<CardData> takenBy(Fetch f, CardData source) {
		return mw.eligibleChoiceTargets(f.spec(), source, false, false).stream()
				.filter(t -> !t.isP1() && t.zone() == ForwardTarget.CardZone.BREAK_ZONE).map(t -> zone.get(t.idx()))
				.filter(c -> f.rider().admits(c, source, mw))
				.sorted(Comparator.comparing((CardData c) -> !c.isSummon() && !mw.autoAbilityTriggers.couldEnterField(c, false))
						.thenComparing(Comparator.comparingInt(CardData::cost).reversed()))
				.toList();
	}

	/** What {@code card} fetches — once on the field, without the enters-the-field ability it has already had. */
	private static List<Fetch> printedBy(CardData card, boolean onField) {
		if (card.textEn() == null || !card.textEn().contains("Break Zone")) return List.of();
		if (!onField) return PRINTED.computeIfAbsent(card, c -> fetchesIn(textsOf(c), c));
		List<String> spent = AutoAbilityTriggers.ownArrivalEffects(card);
		return fetchesIn(textsOf(card).stream().filter(t -> !spent.contains(t.trim())).toList(), card);
	}

	private static List<String> textsOf(CardData card) {
		List<String> texts = new ArrayList<>();
		if (card.isSummon()) texts.add(card.summonEffect());
		card.actionAbilities().stream().filter(a -> a.breakZoneOnly() == null).forEach(a -> texts.add(a.effectText()));
		card.autoAbilities().forEach(a -> texts.add(a.effectText()));
		// The abilities a Monster has only as a Forward (26-080C Mandragora).
		if (card.becomeForwardAbility() != null) texts.addAll(card.becomeForwardAbility().grantedClauses());
		texts.removeIf(Objects::isNull);
		return texts;
	}

	private static List<Fetch> fetchesIn(List<String> texts, CardData card) {
		List<Fetch> out = new ArrayList<>();
		for (String text : texts) {
			for (Matcher m = CHOICE.matcher(text); m.find(); ) {
				String then = m.group("then");
				boolean ontoField = ONTO_FIELD.matcher(then).find();
				Matcher toHand = TO_HAND_OR_CAST.matcher(then);
				if (!ontoField && !toHand.find()) continue;
				Rider rider = Rider.in(m.group("what"));
				String what = ANY_NUMBER_OF.matcher(rider.words.matcher(m.group("what")).replaceFirst("")).replaceFirst(ANY_NUMBER);
				TargetSpec spec = inOwnBreakZone("Choose " + what + "." + then + ".", card);
				Matcher part = PART_THERE.matcher(what);
				if (spec == null && part.find()) spec = inOwnBreakZone("Choose " + part.group() + "." + then + ".", card);
				if (spec == null) continue;
				String some = ontoField ? null : toHand.group("some");
				out.add(new Fetch(spec, rider, ontoField, some == null ? spec.maxCount() : Integer.parseInt(some)));
			}
			for (Matcher m = ALL_OF.matcher(text); m.find(); ) {
				TargetSpec spec = inOwnBreakZone(
						"Choose " + ANY_NUMBER + " " + m.group("what") + " in your Break Zone. Play them onto the field.", card);
				if (spec != null) out.add(new Fetch(spec, Rider.ANY, true, spec.maxCount()));
			}
		}
		return List.copyOf(out);
	}

	/** What {@code choice} takes, or {@code null} when it cannot be read or is not made in its player's own Break Zone. */
	private static TargetSpec inOwnBreakZone(String choice, CardData card) {
		TargetSpec spec = ActionResolver.targetSpec(choice, card);
		return spec == null || spec.zone() == null || spec.opponentZone() ? null : spec;
	}
}
