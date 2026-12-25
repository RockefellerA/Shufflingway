package shufflingway;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an ability's text says about when it is worth using, for the CPU, which sweeps its abilities up in
 * its own Main Phase: whether what it does waits on something that has not happened yet. Each reading is
 * of the whole text, so an ability that does anything more is left to the other gates.
 */
final class AbilityTiming {

	private AbilityTiming() {}

	private static final String CHOICE   = "(?:Choose\\s+(?:up\\s+to\\s+)?\\d+\\s+[^.]*\\.\\s+)?";
	private static final String USE_NOTE = "(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.)*\\s*";

	/** Being chosen, or being dealt damage, that an effect would keep from a card. */
	private static final Pattern SHIELDS = Pattern.compile("(?i)\\bcannot\\s+be\\s+chosen\\s+by\\b"
			+ "|\\bnext\\s+damage\\s+(?:dealt\\s+to|it\\s+deals\\s+to)\\b|\\bis\\s+dealt\\s+damage\\b[^.]*\\bdamage\\s+becomes\\s+0\\b"
			+ "|\\bis\\s+dealt\\s+damage\\b[^.]*\\breduce\\s+the\\s+damage\\b");

	/** Anything beside the shield, or a shield that outlasts the turn (2-103H Kain, 28-072L Rydia). */
	private static final Pattern MORE_THAN_A_SHIELD = Pattern.compile("(?i)\\+\\d+\\s+power|\\bpower\\s+(?:becomes|will)\\b"
			+ "|\\b(?:First\\s+Strike|Haste|Brave|draws?|activate|Select|Search|cast)\\b|\\bbecomes?\\s+a\\s+Forward\\b"
			+ "|\\bdeal\\s+(?!damage\\b)|\\bdeals\\s+(?:it|them|\\d)|\\bbreak\\s+(?:it|them|all)\\b|\\byour\\s+opponent's\\s+turn\\b"
			+ "|\\bnext\\s+turn\\b|\\bdoes\\s+not\\s+end\\b|\\bGain\\s+《");

	/**
	 * Whether {@code text} only shields a card for the turn — from being chosen, or from damage — which is
	 * worth something against an effect on the Stack or in a battle, and nothing before there is one.
	 */
	static boolean onlyShields(String text) {
		return SHIELDS.matcher(text).find() && !MORE_THAN_A_SHIELD.matcher(text).find();
	}

	private static final Pattern BARS_ATTACKS = Pattern.compile("(?is)^" + CHOICE
			+ "(?:Select\\s+1\\s+number\\.\\s+)?(?:(?:It|They|All\\s+Forwards\\s+of\\s+that\\s+cost)\\s+cannot\\s+attack"
			+ "|No\\s+Forwards?\\b[^.]*\\s+can\\s+attack)\\s+this\\s+turn\\." + USE_NOTE + "$");

	/** Whether {@code text} only keeps Forwards from attacking this turn, which on the CPU's own turn reaches nobody's attack but its own. */
	static boolean onlyBarsAttacks(String text) {
		return BARS_ATTACKS.matcher(text.trim()).matches();
	}

	private static final Pattern RAISES_DAMAGE = Pattern.compile("(?is)^(?<choice>" + CHOICE.substring(3, CHOICE.length() - 2) + ")?"
			+ "(?:If\\s+(?<who>[^,.]+)\\s+(?:deals|(?<receives>receives))\\s+damage\\b[^,.]*,\\s+"
			+ "(?:the\\s+damage\\s+increases|increase\\s+the\\s+damage)\\s+by\\s+(?<n1>\\d+)"
			+ "|During\\s+this\\s+turn,\\s+the\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+increased\\s+by\\s+(?<n2>\\d+)"
			+ "|During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+it\\s+deals\\s+to\\s+a\\s+Forward\\s+becomes\\s+double\\s+the\\s+damage)"
			+ "\\s+instead\\." + USE_NOTE + "$");

	/** "Freeze all the Forwards opponent controls." (2-026L Emperor), "… other than Ultimecia." (1-152L), which takes in one's own. */
	static final Pattern FREEZES_ALL = Pattern.compile(
			"(?i)^Freeze\\s+all\\s+the\\s+Forwards\\s+(?:(?<theirs>opponent\\s+controls)|other\\s+than\\s+(?<but>[^.]+))\\." + USE_NOTE + "$");

	/** "[Self] can attack as many times as your points of damage this turn." (1-163L Tidus) */
	static final Pattern ATTACKS_PER_DAMAGE = Pattern.compile("(?i)\\bcan\\s+attack\\s+as\\s+many\\s+times\\s+as\\s+your\\s+points\\s+of\\s+damage\\b");

	/** "Activate all Forwards you control. They cannot be chosen by Summons or abilities this turn." (1-064R Aerith), with or without the second sentence (8-117C White Mage). */
	static final Pattern WAKES_ALL = Pattern.compile("(?i)^Activate\\s+all\\s+(?:the\\s+)?Forwards\\s+you\\s+control\\."
			+ "(?:\\s+They\\s+cannot\\s+be\\s+chosen\\s+by\\s+[^.]+\\s+this\\s+turn\\.)?" + USE_NOTE + "$");

	/** "[Self] will not activate during your next Active Phase.", behind what the ability does (1-013H Sazh). */
	static final Pattern KEEPS_ITSELF_DULL = Pattern.compile("(?i)\\bwill\\s+not\\s+activate\\s+during\\s+your\\s+next\\s+Active\\s+Phase\\b");

	/** "Choose 1 Forward. It gains Brave until the end of the turn." (15-080C Geomancer) and nothing more. */
	static final Pattern GIVES_BRAVE = Pattern.compile("(?i)^choose\\s+1\\s+[^.]*\\bForward\\b[^.]*\\.\\s+"
			+ "it\\s+gains\\s+Brave\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** "Choose 1 Forward. It gains Haste until the end of the turn." (1-121C Red Mage) and nothing more. */
	private static final Pattern GIVES_HASTE = Pattern.compile("(?i)^choose\\s+1\\s+[^.]*\\bForward\\b[^.]*\\.\\s+"
			+ "it\\s+gains\\s+Haste\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is give Haste to the Forward it chooses. */
	static boolean onlyGivesHaste(String text) { return GIVES_HASTE.matcher(text.trim()).matches(); }

	/** "Choose up to 2 Forwards. Activate them.", whatever the choice, and nothing more. */
	private static final Pattern ONLY_ACTIVATES = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+(?:[^.]|(?<=\\bDr)\\.)+\\.\\s+"
			+ "activate\\s+(?:it|them)\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is activate the Characters it chooses. */
	static boolean onlyActivates(String text) { return ONLY_ACTIVATES.matcher(text.trim()).matches(); }

	/** "Choose 1 Forward. Deal it 2000 damage." and nothing more (1-078C Ninja). */
	private static final Pattern ONLY_DAMAGES_ITS_CHOICE = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+[^.]+\\.\\s+"
			+ "deal\\s+(?:it|them)\\s+\\d+\\s+damage\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is deal damage to what it chooses. */
	static boolean onlyDamagesItsChoice(String text) { return ONLY_DAMAGES_ITS_CHOICE.matcher(text.trim()).matches(); }

	/** Whose damage a {@link Raise} adds to: what its own card deals, what the one it chooses deals or is dealt, or all of it. */
	enum Raised { OWN, CHOSEN, DEALT_TO_CHOSEN, EVERYONES }

	/** Damage an ability adds to what is still to be dealt this turn: {@code by} more of it, or {@link #DOUBLED}. */
	record Raise(Raised whose, int by) {}

	/** {@link Raise#by} of an ability that has the damage dealt twice over (9-078C Rinok). */
	static final int DOUBLED = -1;

	/**
	 * "Terra gains "If Terra deals damage to a Forward, double the damage" until the end of the turn." (1-047R),
	 * "Delita gains "If Delita deals damage to a Forward, the damage increases by 2000 instead." until …" (16-014R).
	 */
	private static final Pattern GRANTS_ITSELF_A_RAISE = Pattern.compile("(?i)^(?<self>[^\".]+?)\\s+gains\\s+\"If\\s+(?<who>[^\",.]+?)\\s+deals\\s+damage\\s+to\\s+a\\s+Forward,\\s+"
			+ "(?:double\\s+the\\s+damage|the\\s+damage\\s+increases\\s+by\\s+(?<n>\\d+))(?:\\s+instead)?\\.?\"\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** What {@code text}, printed on the card named {@code selfName}, adds to the damage of this turn when it does nothing else, or {@code null}. */
	static Raise raise(String text, String selfName) {
		Matcher granted = GRANTS_ITSELF_A_RAISE.matcher(text.trim());
		if (granted.matches())
			return !granted.group("self").equalsIgnoreCase(selfName) || !granted.group("who").equalsIgnoreCase(selfName) ? null
					: new Raise(Raised.OWN, granted.group("n") == null ? DOUBLED : Integer.parseInt(granted.group("n")));
		Matcher m = RAISES_DAMAGE.matcher(text.trim());
		if (!m.matches()) return null;
		int by = m.group("n1") != null ? Integer.parseInt(m.group("n1")) : m.group("n2") != null ? Integer.parseInt(m.group("n2")) : DOUBLED;
		if (m.group("who") == null) return new Raise(m.group("n2") != null ? Raised.DEALT_TO_CHOSEN : Raised.CHOSEN, by);
		String who = m.group("who").trim();
		if (m.group("receives") != null) return who.equalsIgnoreCase("a Forward") ? new Raise(Raised.EVERYONES, by) : null;
		if (who.equalsIgnoreCase("it")) return m.group("choice") == null ? null : new Raise(Raised.CHOSEN, by);
		return who.equalsIgnoreCase(selfName) ? new Raise(Raised.OWN, by) : null;
	}

	private static final Pattern SOFTENS_THE_CHOSEN = Pattern.compile("(?is)^" + CHOICE
			+ "(?:During\\s+this\\s+turn,\\s+)?the\\s+next\\s+damage\\s+it\\s+deals\\s+to\\s+a\\s+Forward\\s+becomes\\s+0\\s+instead\\." + USE_NOTE + "$");

	/** Whether {@code text} makes the next damage the Forward it chooses deals to a Forward 0 (4-070C Archer). */
	static boolean softensTheChosen(String text) {
		return SOFTENS_THE_CHOSEN.matcher(text.trim()).matches();
	}

	private static final Pattern BREAKS_THE_CHOSEN_ONCE_HIT = Pattern.compile("(?is)^choose\\s+1\\s+Forward\\b[^.]*\\.\\s+It\\s+gains\\s+"
			+ "\"When\\s+this\\s+Forward\\s+is\\s+dealt\\s+damage,\\s+break\\s+this\\s+Forward\\.?\"\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether {@code text} has any damage dealt to a chosen Forward this turn break it (22-020R Vallaide). */
	static boolean breaksTheChosenOnceHit(String text) {
		return BREAKS_THE_CHOSEN_ONCE_HIT.matcher(text.trim()).matches();
	}

	/** Who is dealt the next damage in the place of the Forward an ability chooses: the card it is printed on, or another it chooses. */
	enum Taker { ITSELF, ANOTHER }

	private static final Pattern MOVES_ONTO_ITSELF = Pattern.compile("(?is)^Choose\\s+1\\s+Forward\\s+you\\s+control\\s+other\\s+than\\s+(?<other>[^.]+)\\.\\s+"
			+ "During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+dealt\\s+to\\s+(?<who>[^.]+?)\\s+instead\\." + USE_NOTE + "$");
	private static final Pattern MOVES_ONTO_ANOTHER = Pattern.compile("(?is)^Choose\\s+1\\s+Forward\\s+you\\s+control\\s+and\\s+1\\s+other\\s+Forward\\s+you\\s+control\\.\\s+"
			+ "During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+the\\s+former\\s+is\\s+(?:received\\s+by|dealt\\s+to)\\s+the\\s+latter\\s+instead\\." + USE_NOTE + "$");

	/**
	 * Who {@code text}, printed on the card named {@code selfName}, has take the next damage dealt to a chosen
	 * Forward of its side (20-073C Kimahri; 8-121C Paladin), or {@code null} when it does nothing of the kind.
	 */
	static Taker movesDamageOnto(String text, String selfName) {
		Matcher m = MOVES_ONTO_ITSELF.matcher(text.trim());
		if (m.matches() && m.group("who").equalsIgnoreCase(selfName) && m.group("other").equalsIgnoreCase(selfName)) return Taker.ITSELF;
		return MOVES_ONTO_ANOTHER.matcher(text.trim()).matches() ? Taker.ANOTHER : null;
	}

	/** "… deals your opponent 1 point of damage", "deal 1 point of damage to your opponent", "… to that Forward's controller", "deals that player …". */
	private static final Pattern POINTS_TO_A_PLAYER = Pattern.compile("(?i)\\b(?:deals?\\s+(?<who>your\\s+opponent|that\\s+player)\\s+(?<n1>\\d+)\\s+points?\\s+of\\s+damage"
			+ "|(?<n2>\\d+)\\s+points?\\s+of\\s+damage\\s+to\\s+(?<whose>your\\s+opponent|that\\s+Forward's\\s+controller))");

	/**
	 * The points of damage {@code text} is about to deal a player other than its controller, or 0: its opponent,
	 * the controller of a Forward it chose where that is its opponent ({@code chosenIsOpposing}), or "that player"
	 * where that is ({@code turnIsOpposing}). A later trigger it only sets up deals nothing yet.
	 */
	static int pointsDealtToOpponent(String text, boolean chosenIsOpposing, boolean turnIsOpposing) {
		for (String sentence : text.split("(?<=\\.)\\s+")) {
			Matcher m = POINTS_TO_A_PLAYER.matcher(sentence);
			if (!m.find() || sentence.matches("(?is).*\\bWhen\\b.*|.*\"[^\"]*points? of damage.*")) continue;
			String who = (m.group("who") != null ? m.group("who") : m.group("whose")).toLowerCase(Locale.ROOT);
			if (who.contains("forward") ? !chosenIsOpposing : who.contains("player") && !turnIsOpposing) continue;
			return Integer.parseInt(m.group("n1") != null ? m.group("n1") : m.group("n2"));
		}
		return 0;
	}

	private static final Pattern SHIELDS_ITS_PLAYER = Pattern.compile("(?is)^During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+you\\s+becomes\\s+0"
			+ "(?:\\s+and\\s+deal\\s+(?<who>[^.]+?)\\s+(?<n>\\d+)\\s+damage)?\\s+instead\\." + USE_NOTE + "$");

	/**
	 * The damage {@code text} has the card named {@code selfName} take in place of the next damage dealt to
	 * its controller (20-002H Auron) — 0 where that damage just becomes 0 (5-078R Gabranth) — or -1 when it
	 * is no such shield.
	 */
	static int shieldsItsPlayer(String text, String selfName) {
		Matcher m = SHIELDS_ITS_PLAYER.matcher(text.trim());
		if (!m.matches() || m.group("who") != null && !m.group("who").trim().equalsIgnoreCase(selfName)) return -1;
		return m.group("n") == null ? 0 : Integer.parseInt(m.group("n"));
	}

	/** Which Forwards a {@link Ban} reaches: those it chooses, those of a cost its player names, or all up to a cost. */
	enum Barred { CHOSEN, OF_A_COST, UP_TO_A_COST }

	/** An attack ban for the turn: on up to {@code n} chosen Forwards, or on every Forward of cost {@code n} or less. */
	record Ban(Barred which, int n) {}

	private static final Pattern BANS = Pattern.compile("(?is)^(?:Choose\\s+(?:up\\s+to\\s+)?(?<chosen>\\d+)\\s+[^.]*\\.\\s+"
			+ "(?:If\\s+your\\s+opponent\\s+doesn't\\s+pay\\s+[^,.]+,\\s+)?(?:it|they)\\s+cannot\\s+attack(?:\\s+or\\s+block)?"
			+ "|(?<number>Select\\s+1\\s+number)\\.\\s+All\\s+Forwards\\s+of\\s+that\\s+cost\\s+cannot\\s+attack"
			+ "|No\\s+Forwards?(?:\\s+of\\s+cost\\s+(?<most>\\d+)\\s+or\\s+less)?\\s+can\\s+attack)"
			+ "\\s+(?:this\\s+turn|until\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn)\\." + USE_NOTE + "$");

	/** The ban on attacks {@code text} is, whatever else it bars the same Forwards from, or {@code null} when it is none. */
	static Ban ban(String text) {
		Matcher m = BANS.matcher(text.trim());
		if (!m.matches()) return null;
		if (m.group("chosen") != null) return new Ban(Barred.CHOSEN, Integer.parseInt(m.group("chosen")));
		if (m.group("number") != null) return new Ban(Barred.OF_A_COST, 0);
		return new Ban(Barred.UP_TO_A_COST, m.group("most") == null ? Integer.MAX_VALUE : Integer.parseInt(m.group("most")));
	}

	private static final Pattern STRIPS_KEYWORDS = Pattern.compile("(?is)^(?:Choose\\s+1\\s+Forward(?:\\s+opponent\\s+controls)?\\.\\s+)?"
			+ "(?:Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?:it\\s+loses|all\\s+the\\s+Forwards\\s+opponent\\s+controls\\s+lose)\\s+"
			+ "(?<lost>(?:Haste|First\\s+Strike|Brave|,|and|\\s)+?)(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?\\." + USE_NOTE + "$");

	/** Whether {@code text} only takes Haste, First Strike or Brave from Forwards for the turn. */
	static boolean onlyStripsKeywords(String text) {
		return STRIPS_KEYWORDS.matcher(text.trim()).matches();
	}

	/** Whether what {@link #onlyStripsKeywords} takes includes First Strike, the one of the three a blocker has a use for. */
	static boolean stripsFirstStrike(String text) {
		Matcher m = STRIPS_KEYWORDS.matcher(text.trim());
		return m.matches() && m.group("lost").toLowerCase(Locale.ROOT).contains("first");
	}

	/** "Dull all the Forwards …": every one the opponent controls, theirs with a keyword, or anyone's of a cost the controller's Jobs count (2-043C Hurdy). */
	static final Pattern DULLS_ALL = Pattern.compile("(?is)^Dull\\s+all\\s+the\\s+Forwards\\s+(?:"
			+ "with\\s+a\\s+cost\\s+equal\\s+to\\s+the\\s+number\\s+of\\s+Job\\s+(?<job>[^.]+?)\\s+you\\s+control"
			+ "|(?<keyword>with\\s+Haste,\\s+First\\s+Strike\\s+or\\s+Brave\\s+)?opponent\\s+controls)\\." + USE_NOTE + "$");

	private static final Pattern SHOWS_HAND = Pattern.compile("(?i)^Your\\s+opponent\\s+(?:shows|reveals)\\s+(?:his/her|his|her|their)\\s+hand\\.");

	/** Whether {@code text} opens by having the opponent show their hand, which everything after it is about. */
	static boolean opensOpponentsHand(String text) {
		return SHOWS_HAND.matcher(text.trim()).find();
	}

	private static final Pattern NAMES_FOR_ITSELF = Pattern.compile("(?is)^Name\\s+1\\s+Element\\b[^.]*\\.\\s+(?<who>[^.]+?)\\s+becomes\\s+the\\s+named\\s+"
			+ "Element(?:\\s+and\\s+Job)?\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether {@code text} only gives its own card a named Element, or Element and Job, for the turn. */
	static boolean onlyRenamesItself(String text) {
		return NAMES_FOR_ITSELF.matcher(text.trim()).matches();
	}

	private static final Pattern BREAKS_WITH_ITS_FOE = Pattern.compile(
			"(?is)^Break\\s+[^.]+?\\s+as\\s+well\\s+as\\s+the\\s+Forward\\s+that\\s+blocks\\s+or\\s+is\\s+blocked\\s+by\\s+[^.]+\\.$");

	/** Whether {@code text} breaks its own card along with the Forward it is in a battle with (2-114C Ninja). */
	static boolean breaksWithItsFoe(String text) {
		return BREAKS_WITH_ITS_FOE.matcher(text.trim()).matches();
	}

	/** "Cast 1 Summon … from your hand": without paying its cost, or for less. */
	static final Pattern CASTS_A_SUMMON_FROM_HAND = Pattern.compile("(?i)^Cast\\s+1\\s+Summon\\b[^.]*\\bfrom\\s+your\\s+hand\\b");
}
