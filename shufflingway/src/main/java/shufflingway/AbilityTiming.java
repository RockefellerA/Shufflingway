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
			+ "(?:Select\\s+1\\s+number\\.\\s+)?(?:(?:(?:It|They|All\\s+Forwards\\s+of\\s+that\\s+cost)\\s+cannot\\s+attack"
			+ "|No\\s+Forwards?\\b[^.]*\\s+can\\s+attack)\\s+this\\s+turn"
			+ "|During\\s+this\\s+turn,\\s+your\\s+opponent\\s+may\\s+only\\s+declare\\s+attack\\s+once)\\." + USE_NOTE + "$");

	/** Whether {@code text} only keeps Forwards from attacking this turn, which on the CPU's own turn reaches nobody's attack but its own. */
	static boolean onlyBarsAttacks(String text) {
		return BARS_ATTACKS.matcher(text.trim()).matches();
	}

	private static final Pattern RAISES_DAMAGE = Pattern.compile("(?is)^(?<choice>" + CHOICE.substring(3, CHOICE.length() - 2) + ")?"
			+ "(?:(?:During\\s+this\\s+turn,\\s+)?If\\s+(?<who>[^,.]+)\\s+(?:deals|(?<receives>receives))\\s+damage\\b[^,.]*,\\s+"
			+ "(?:(?:the\\s+damage\\s+increases|increase\\s+the\\s+damage)\\s+by\\s+(?<n1>\\d+)|double\\s+the\\s+damage)"
			+ "|During\\s+this\\s+turn,\\s+the\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+increased\\s+by\\s+(?<n2>\\d+)"
			+ "|During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+it\\s+deals\\s+to\\s+a\\s+Forward\\s+becomes\\s+double\\s+the\\s+damage)"
			+ "\\s+instead\\." + USE_NOTE + "$");

	/** "Freeze all the Forwards opponent controls." (2-026L Emperor), "… other than Ultimecia." (1-152L), which takes in one's own. */
	static final Pattern FREEZES_ALL = Pattern.compile(
			"(?i)^Freeze\\s+all\\s+the\\s+Forwards\\s+(?:(?<theirs>opponent\\s+controls)|other\\s+than\\s+(?<but>[^.]+))\\." + USE_NOTE + "$");

	/** "[Self] can attack as many times as your points of damage this turn." (1-163L Tidus) */
	static final Pattern ATTACKS_PER_DAMAGE = Pattern.compile("(?i)\\bcan\\s+attack\\s+as\\s+many\\s+times\\s+as\\s+your\\s+points\\s+of\\s+damage\\b");

	private static final Pattern WAKES_ALL = Pattern.compile("(?i)^Activate\\s+all\\s+(?:the\\s+)?(?:Job\\s+(?<job>[^.]+?)"
			+ "|(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?<kind>Forward|Character|Backup)s)"
			+ "(?:\\s+other\\s+than\\s+(?<but>[^.]+?))?\\s+you\\s+control\\."
			+ "(?:\\s+They\\s+(?:cannot\\s+be\\s+chosen\\s+by\\s+[^.]+\\s+this\\s+turn|gain\\s+\\+\\d+\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\.)?"
			+ USE_NOTE + "$");

	/**
	 * The cards a mass activation wakes: of {@code element} or {@code job}, {@code null} for any, but for the one named
	 * {@code but}, {@code null} for none; {@code forwards}, {@code backups} or both.
	 */
	record Waking(String element, String job, String but, boolean forwards, boolean backups) {}

	/**
	 * "Activate all Forwards you control. They cannot be chosen by Summons or abilities this turn." (1-064R Aerith), with
	 * or without the second sentence (8-117C White Mage), all the Characters (28-044H Edward), Backups (7-053C Zu) or cards
	 * of a Job (25-051L Rem), or with power for them (17-017H Sabin); {@code null} for any other text.
	 */
	static Waking wakesAll(String text) {
		Matcher m = WAKES_ALL.matcher(text.trim());
		if (!m.matches()) return null;
		String kind = m.group("kind") == null ? "Character" : m.group("kind");
		return new Waking(m.group("element"), m.group("job"), m.group("but"), !kind.equalsIgnoreCase("Backup"), !kind.equalsIgnoreCase("Forward"));
	}

	/** "[Self] will not activate during your next Active Phase.", behind what the ability does (1-013H Sazh). */
	static final Pattern KEEPS_ITSELF_DULL = Pattern.compile("(?i)\\bwill\\s+not\\s+activate\\s+during\\s+your\\s+next\\s+Active\\s+Phase\\b");

	private static final Pattern PLACES_ON_ITSELF = Pattern.compile("(?i)^Place\\s+\\d+\\s+(?<counter>[^.]+?)\\s+Counters?\\s+on\\s+(?<who>[^.]+?)\\." + USE_NOTE + "$");

	/** The Counter that placing on its own card, {@code name}, is all {@code text} does (19-115H Veriaulde), or {@code null}. */
	static String countersItPlacesOnItself(String text, String name) {
		Matcher m = PLACES_ON_ITSELF.matcher(text.trim());
		return m.matches() && m.group("who").equalsIgnoreCase(name) ? m.group("counter") : null;
	}

	/** "Choose 1 Character. Dull it and Freeze it." (19-034C Nu Mou) and nothing more. */
	static final Pattern DULLS_AND_FREEZES_ONE = Pattern.compile("(?i)^Choose\\s+1\\s+[^.]+\\.\\s+Dull\\s+it\\s+and\\s+Freeze\\s+it\\." + USE_NOTE + "$");

	private static final Pattern ONLY_MARKS = Pattern.compile("(?i)^Choose\\s+1\\s+[^.]+\\.\\s+If\\s+it\\s+is\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the"
			+ "\\s+Break\\s+Zone\\s+this\\s+turn,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is send a chosen card out of the game should it be broken this turn (21-008R Caetuna), which waits on the blow. */
	static boolean onlyMarksTheChosen(String text) { return ONLY_MARKS.matcher(text.trim()).matches(); }

	private static final Pattern ATTACKS_AGAIN = Pattern.compile("(?i)\\bcan\\s+attack\\s+(?:twice|once\\s+more)\\b");
	private static final Pattern GIVEN_AS_IT_ATTACKS = Pattern.compile("(?i)\"When\\s+(?<who>[^\",]+?)\\s+attacks,\\s+(?<what>[^\"]+)\"");

	/**
	 * What {@code text}, of the card {@code name}, has the Forward it is about do as it attacks — "Until the end of the turn,
	 * Black Mage gains … "When Black Mage attacks, choose 1 Forward. Deal it 5000 damage."" (21-005C) — or {@code null}.
	 */
	static String givenAsItAttacks(String text, String name) {
		Matcher m = GIVEN_AS_IT_ATTACKS.matcher(text);
		return m.find() && (m.group("who").equalsIgnoreCase(name) || m.group("who").equalsIgnoreCase("this Forward")) ? m.group("what") : null;
	}

	/** Whether what {@code text}, of the card {@code name}, gives is made of attacking: one more attack, or something done by attacking. */
	static boolean buysAttacks(String text, String name) {
		return ATTACKS_AGAIN.matcher(text).find() || givenAsItAttacks(text, name) != null;
	}

	/** "+3000 power", "doubles its power". */
	static final Pattern RAISES_ITS_POWER = Pattern.compile("(?i)\\+\\d+\\s+power\\b|\\bdoubles\\s+its\\s+power\\b");

	private static final Pattern GIVES_HASTE_TOO = Pattern.compile("(?i)\\bgains?\\b[^.\"]*\\bHaste\\b");

	private static final Pattern ITS_OWN_FORWARDS = Pattern.compile("(?i)\\bForwards?\\b[^.]*\\byou\\s+control\\b");

	/** Whether {@code text} speaks of Forwards its player controls: "All the Forwards you control gain +1000 power …" */
	static boolean speaksOfItsOwnForwards(String text) { return ITS_OWN_FORWARDS.matcher(text).find(); }

	/** Whether {@code text} gives Haste, among whatever else. */
	static boolean givesHaste(String text) { return GIVES_HASTE_TOO.matcher(text).find(); }

	/** Whether {@code text}, of the card {@code name}, activates that card: "Activate Estinien. Estinien can attack once more this turn." (6-088L) */
	static boolean readiesItself(String text, String name) {
		return Pattern.compile("(?i)\\bactivate\\s+" + Pattern.quote(name) + "(?!\\w)").matcher(text).find();
	}

	/** "Choose 1 Forward. It gains Brave until the end of the turn." (15-080C Geomancer) and nothing more. */
	static final Pattern GIVES_BRAVE = Pattern.compile("(?i)^choose\\s+1\\s+[^.]*\\bForward\\b[^.]*\\.\\s+"
			+ "it\\s+gains\\s+Brave\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** "Choose 1 Forward. It gains Haste until the end of the turn." (1-121C Red Mage), or 1 card of a Job (23-095R Rosso), and nothing more. */
	private static final Pattern GIVES_HASTE = Pattern.compile("(?i)^choose\\s+1\\s+(?![^.]*\\b(?:Backup|Monster|Summon)\\b)[^.]*\\.\\s+"
			+ "it\\s+gains\\s+Haste\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	private static final Pattern FORCES_A_BLOCK = Pattern.compile("(?i)^Choose\\s+1\\s+Forward\\.\\s+It\\s+gains\\s+\"This\\s+Forward\\s+must\\s+block"
			+ "\\s+(?<name>[^\"]+?)\\s+if\\s+possible\\.\"\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether all {@code text}, of the card {@code name}, does is have a chosen Forward block it (26-075C Dio). */
	static boolean forcesABlock(String text, String name) {
		Matcher m = FORCES_A_BLOCK.matcher(text.trim());
		return m.matches() && m.group("name").equalsIgnoreCase(name);
	}

	private static final Pattern MAKES_THE_CHOSEN_BLOCK = Pattern.compile("(?i)^Choose\\s+1\\s+[^.]*\\bForward\\b[^.]*\\.\\s+If\\s+possible,\\s+it\\s+must\\s+block\\s+this\\s+turn\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is have a chosen Forward block this turn, whatever attacks (3-014C Cinque). */
	static boolean makesTheChosenBlock(String text) { return MAKES_THE_CHOSEN_BLOCK.matcher(text.trim()).matches(); }

	private static final Pattern ONLY_GIVES_A_JOB = Pattern.compile("(?i)^Choose\\s+1\\s+[^.]+\\.\\s+Select\\s+a\\s+Job\\.\\s+It\\s+gains\\s+that\\s+Job"
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is give a chosen Forward a Job for the turn (5-143C Orator). */
	static boolean onlyGivesAJob(String text) { return ONLY_GIVES_A_JOB.matcher(text.trim()).matches(); }

	/** "Until the end of the turn, all the Monsters you control also become Forwards with 7000 power." (4-147H Kefka) */
	static final Pattern WAKES_ITS_MONSTERS = Pattern.compile("(?i)\\ball\\s+the\\s+Monsters\\s+you\\s+control\\s+also\\s+become\\s+Forwards\\b");

	/** "Randomly reveal 1 card from your hand. If it is a Summon, you may cast it without paying the cost." (11-110L Garnet) */
	static final Pattern REVEALS_A_SUMMON_FROM_HAND = Pattern.compile("(?i)^Randomly\\s+reveal\\s+1\\s+card\\s+from\\s+your\\s+hand\\.\\s+If\\s+it\\s+is\\s+a\\s+Summon,");

	private static final Pattern GIVES_ALL_HASTE = Pattern.compile("(?i)^all\\s+the\\s+Forwards(?:\\s+of\\s+cost\\s+(?<most>\\d+)\\s+or\\s+less)?"
			+ "\\s+you\\s+control\\s+gain\\s+Haste\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/**
	 * The most a Forward may cost for {@code text}, which only gives Haste to all its controller's (8-134L Rain) or those of
	 * a cost or less (27-017R Luneth), to give it any; -1 for any other text.
	 */
	static int hastensAllUpTo(String text) {
		Matcher m = GIVES_ALL_HASTE.matcher(text.trim());
		return !m.matches() ? -1 : m.group("most") == null ? Integer.MAX_VALUE : Integer.parseInt(m.group("most"));
	}

	/** Whether all {@code text} does is give Haste to the Forward it chooses. */
	static boolean onlyGivesHaste(String text) { return GIVES_HASTE.matcher(text.trim()).matches(); }

	/** "Choose up to 2 Forwards. Activate them.", whatever the choice, and nothing more. */
	private static final Pattern ONLY_ACTIVATES = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+(?:[^.]|(?<=\\bDr)\\.)+\\.\\s+"
			+ "activate\\s+(?:it|them)\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is activate the Characters it chooses. */
	static boolean onlyActivates(String text) { return ONLY_ACTIVATES.matcher(text.trim()).matches(); }

	private static final String CONDITION = "(?:If\\s+[^.]+?,\\s+)?";
	private static final Pattern CHOOSES_A_FORWARD = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+[^.]*\\b(?:Forward|Character)s?\\b[^.]*$");
	/** "Deal it 3000 damage for each Backup you control", "it loses 8000 power until the end of the turn instead", under a condition or not. */
	private static final Pattern HITS_THE_CHOSEN = Pattern.compile("(?i)^" + CONDITION + "(?:"
			+ "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?:it|they|that\\s+Forward)\\s+loses?\\s+(?:all\\s+(?:its\\s+)?abilities\\s+and\\s+)?\\d+\\s+power"
			+ "(?:\\s+for\\s+each\\s+[^.]+?)?(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?(?:\\s+instead)?"
			+ "|deal\\s+(?:it|them)\\s+\\d+\\s+damage\\s+and\\s+dull\\s+(?:it|them)"
			+ "|deal\\s+(?:it|them|that\\s+Forward)\\s+(?:\\d+\\s+damage(?:\\s+and\\s+\\d+\\s+more\\s+damage)?(?:\\s+for\\s+each\\s+[^.]+?)?(?:\\s+instead)?"
			+ "|damage\\s+equal\\s+to\\s+[^.]+?))$");
	/** What such an ability may say besides without giving its player anything more. */
	private static final Pattern ADDS_NOTHING_TO_A_HIT = Pattern.compile("(?i)^(?:this\\s+damage\\s+cannot\\s+be\\s+reduced\\b[^.]*"
			+ "|if\\s+it\\s+is\\s+put\\s+(?:from\\s+the\\s+field\\s+)?into\\s+the\\s+Break\\s+Zone(?:\\s+from\\s+the\\s+field)?\\s+this\\s+turn,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead"
			+ "|[^.]+?\\s+will\\s+not\\s+activate\\s+during\\s+your\\s+next\\s+Active\\s+Phase"
			+ "|remove\\s+the\\s+top\\s+(?:\\d+\\s+)?cards?\\s+of\\s+your\\s+deck\\s+from\\s+the\\s+game"
			+ "|" + CONDITION + "it\\s+also\\s+loses\\s+all\\s+its\\s+abilities\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn"
			+ "|you\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.]*)$");

	/**
	 * Whether all {@code text} does is damage the Forwards it chooses, or take power from them for the turn — by a printed
	 * number or a counted one, more of it under a condition — which is worth nothing where none of them breaks.
	 */
	static boolean onlyHitsItsChoice(String text) {
		String[] sentences = text.trim().replaceFirst("\\.$", "").split("\\.\\s+");
		if (!CHOOSES_A_FORWARD.matcher(sentences[0]).matches()) return false;
		boolean hits = false;
		for (int i = 1; i < sentences.length; i++) {
			if (HITS_THE_CHOSEN.matcher(sentences[i]).matches()) hits = true;
			else if (!ADDS_NOTHING_TO_A_HIT.matcher(sentences[i]).matches()) return false;
		}
		return hits;
	}

	/** "Deal 5000 damage to all the dull Forwards opponent controls." (25-029R Nooj) */
	static final Pattern DAMAGES_ALL_DULL = Pattern.compile("(?i)^Deal\\s+(?<n>\\d+)\\s+damage\\s+to\\s+all\\s+the\\s+dull\\s+Forwards\\s+opponent\\s+controls\\." + USE_NOTE + "$");

	/** Whether {@code text} dulls a Forward it damages (25-069C Varghidpolis), which an attack past it can use. */
	static boolean dullsWhatItHits(String text) { return HITS_AND_DULLS.matcher(text).find(); }

	private static final Pattern HITS_AND_DULLS = Pattern.compile("(?i)\\bdamage\\s+and\\s+dull\\s+(?:it|them)\\.");

	/** "Choose 1 Forward opponent controls. It loses all its abilities until the end of the turn." (25-087C Abzu Shoat) and nothing more. */
	private static final Pattern ONLY_SILENCES = Pattern.compile("(?i)^choose\\s+1\\s+[^.]+\\.\\s+It\\s+loses\\s+all\\s+(?:its\\s+)?abilities"
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is take a chosen card's abilities for the turn. */
	static boolean onlySilences(String text) { return ONLY_SILENCES.matcher(text.trim()).matches(); }

	/** "Remove the top 2 cards of your deck from the game for each CP required to cast the chosen Forward." (27-078R Kylma) */
	static final Pattern MILLS_BY_THE_CHOSEN = Pattern.compile("(?i)\\bRemove\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards\\s+of\\s+your\\s+deck\\s+from\\s+the\\s+game"
			+ "\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+cast\\s+the\\s+chosen\\s+Forward\\b");

	/** "Break all the dull Backups." (12-023H Eduardo), either side's. */
	static final Pattern BREAKS_ALL_DULL_BACKUPS = Pattern.compile("(?i)^Break\\s+all\\s+the\\s+dull\\s+Backups\\." + USE_NOTE + "$");

	/** "Choose 1 Forward. Freeze it." (26-040R Menphina) and nothing more. */
	private static final Pattern ONLY_FREEZES = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+[^.]+\\.\\s+Freeze\\s+(?:it|them)\\." + USE_NOTE + "$");

	/** Whether all {@code text} does is Freeze what it chooses, which only a dull card feels. */
	static boolean onlyFreezes(String text) { return ONLY_FREEZES.matcher(text.trim()).matches(); }

	private static final Pattern DIGS = Pattern.compile("(?i)^Reveal\\s+the\\s+top\\s+\\d+\\s+cards\\s+of\\s+your\\s+deck\\.\\s+Add\\s+(?:up\\s+to\\s+)?\\d+\\s+"
			+ "(?<what>[^.]+?)\\s+among\\s+them\\s+to\\s+your\\s+hand\\b");

	/** What {@code text} looks for among the top cards of its player's deck: "Job Dragoon or Card Name Dragoon" (27-090C); {@code null} for no such text. */
	static String digsFor(String text) {
		Matcher m = DIGS.matcher(text.trim());
		return m.find() ? m.group("what") : null;
	}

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
		if (m.group("receives") != null) return who.equalsIgnoreCase("a Forward") && by != DOUBLED ? new Raise(Raised.EVERYONES, by) : null;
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

	/** Which Forwards a {@link Ban} reaches: those it chooses, those of a cost its player names, all up to a cost, or all but the first to attack. */
	enum Barred { CHOSEN, OF_A_COST, UP_TO_A_COST, ALL_BUT_ONE }

	/** An attack ban for the turn: on up to {@code n} chosen Forwards, or on every Forward of cost {@code n} or less. */
	record Ban(Barred which, int n) {}

	private static final Pattern BANS = Pattern.compile("(?is)^(?:(?<once>During\\s+this\\s+turn,\\s+your\\s+opponent\\s+may\\s+only\\s+declare\\s+attack\\s+once)"
			+ "|(?:Choose\\s+(?:up\\s+to\\s+)?(?<chosen>\\d+)\\s+[^.]*\\.\\s+"
			+ "(?:If\\s+your\\s+opponent\\s+doesn't\\s+pay\\s+[^,.]+,\\s+)?(?:it|they)\\s+cannot\\s+attack(?:\\s+or\\s+block)?"
			+ "|(?<number>Select\\s+1\\s+number)\\.\\s+All\\s+Forwards\\s+of\\s+that\\s+cost\\s+cannot\\s+attack"
			+ "|No\\s+Forwards?(?:\\s+of\\s+cost\\s+(?<most>\\d+)\\s+or\\s+less)?\\s+can\\s+attack)"
			+ "\\s+(?:this\\s+turn|until\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn))\\." + USE_NOTE + "$");

	private static final Pattern DULLS_THE_CHOSEN = Pattern.compile("(?is)^Choose\\s+(?:up\\s+to\\s+)?(?<chosen>\\d+)\\s+[^.]*\\bForwards?\\b[^.]*\\.\\s+"
			+ "dull\\s+(?:it|them)(?:\\s+and\\s+freeze\\s+(?:it|them))?\\." + USE_NOTE + "$");

	/**
	 * The ban on attacks {@code text} is, whatever else it bars the same Forwards from, or {@code null} when it is none. A
	 * Forward that is dulled cannot attack either.
	 */
	static Ban ban(String text) {
		Matcher dulls = DULLS_THE_CHOSEN.matcher(text.trim());
		if (dulls.matches()) return new Ban(Barred.CHOSEN, Integer.parseInt(dulls.group("chosen")));
		Matcher m = BANS.matcher(text.trim());
		if (!m.matches()) return null;
		if (m.group("once") != null) return new Ban(Barred.ALL_BUT_ONE, 1);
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

	private static final Pattern BARS_ITS_OWN_BLOCK = Pattern.compile("(?is)^(?<who>[^.\"]+?)\\s+gains\\s+\"\\k<who>\\s+cannot\\s+block\\.\""
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.(?:\\s+Each\\s+player\\s+can\\s+use\\s+this\\s+ability\\.)?$");

	/** Whether {@code text}, on the card named {@code selfName}, only keeps that card from blocking this turn (28-076C Layle). */
	static boolean onlyBarsItsOwnBlock(String text, String selfName) {
		Matcher m = BARS_ITS_OWN_BLOCK.matcher(text.trim());
		return m.matches() && m.group("who").equalsIgnoreCase(selfName);
	}

	private static final Pattern TAKES_COUNTERS_OFF = Pattern.compile("(?i)^Remove\\s+all\\s+(?<counter>[^.]+?)\\s+Counters\\s+from\\s+(?<who>[^.]+)\\.");

	/** The counters {@code text}, on the card named {@code selfName}, takes off that card, all there are, or {@code null}. */
	static String countersItTakesOff(String text, String selfName) {
		Matcher m = TAKES_COUNTERS_OFF.matcher(text.trim());
		return m.find() && m.group("who").equalsIgnoreCase(selfName) ? m.group("counter") : null;
	}

	private static final Pattern STEPS_OUT = Pattern.compile("(?is)^Remove\\s+(?<who>[^.]+?)\\s+from\\s+the\\s+game\\.\\s+(?:If\\s+you\\s+do\\s+so,\\s+)?Play\\s+\\k<who>"
			+ "\\s+onto\\s+the\\s+field\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether {@code text}, on the card named {@code selfName}, has that card leave the game and come back as the turn ends. */
	static boolean stepsOut(String text, String selfName) {
		Matcher m = STEPS_OUT.matcher(text.trim());
		return m.matches() && m.group("who").equalsIgnoreCase(selfName);
	}

	private static final Pattern COMES_STRAIGHT_BACK = Pattern.compile("(?is)^Remove\\s+(?<who>[^.]+?)\\s+from\\s+the\\s+game\\.\\s+(?:Then,?\\s+|If\\s+you\\s+do\\s+so,\\s+)?"
			+ "(?:play|return)\\s+\\k<who>\\s+onto\\s+the\\s+field(?<dull>\\s+dull)?\\." + USE_NOTE + "$");

	/**
	 * The state in which the card named {@code selfName} is back on the field where {@code text}, on it, has it leave the game and
	 * come straight back (4-115L Lightning: dull; 17-135S Edge: active), or {@code null} where that is not all {@code text} does.
	 */
	static CardState comesStraightBack(String text, String selfName) {
		Matcher m = COMES_STRAIGHT_BACK.matcher(text.trim());
		if (!m.matches() || !m.group("who").equalsIgnoreCase(selfName)) return null;
		return m.group("dull") != null ? CardState.DULL : CardState.ACTIVE;
	}

	private static final Pattern WARPS_ITSELF_OUT = Pattern.compile("(?i)^Remove\\s+(?<who>[^.]+?)\\s+from\\s+the\\s+game\\.\\s+If\\s+you\\s+do\\s+so,"
			+ "\\s+place\\s+\\d+\\s+Warp\\s+Counters?\\s+on\\s+\\k<who>\\." + USE_NOTE + "$");

	/** Whether {@code text}, on the card named {@code selfName}, has that card leave the game and come back turns later (24-041C Onion Knight). */
	static boolean warpsItselfOut(String text, String selfName) {
		Matcher m = WARPS_ITSELF_OUT.matcher(text.trim());
		return m.matches() && m.group("who").equalsIgnoreCase(selfName);
	}

	/**
	 * What lets a Forward past the blocks of this turn: its own card, or the one it chooses ({@code chosen}), past every
	 * Forward or those of a cost of {@code fromCost} or more; {@code haste}: it gives Haste as well.
	 */
	record Passage(boolean chosen, boolean haste, int fromCost) {}

	private static final Pattern PASSES_BLOCKS = Pattern.compile("(?i)^(?:(?<choice>Choose\\s+1\\s+[^.]*)\\.\\s+It|(?<self>[^\".]+?))\\s+(?:cannot\\s+be\\s+blocked\\s+this\\s+turn"
			+ "|gains\\s+(?:(?<haste>Haste)\\s+and\\s+)?\"[^\"]+?\\s+cannot\\s+be\\s+blocked(?:\\s+by\\s+(?:a\\s+Forward|Forwards)\\s+of\\s+cost\\s+(?<from>\\d+)\\s+or\\s+more)?\\.?\""
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\." + USE_NOTE + "$");

	/** The {@link Passage} all {@code text}, on the card named {@code selfName}, gives (23-054C Yuffie, 2-148H Zemus, 11-051C Tsukinowa), or {@code null}. */
	static Passage passesBlocks(String text, String selfName) {
		Matcher m = PASSES_BLOCKS.matcher(text.trim());
		if (!m.matches() || m.group("choice") == null && !m.group("self").equalsIgnoreCase(selfName)) return null;
		return new Passage(m.group("choice") != null, m.group("haste") != null, m.group("from") == null ? 0 : Integer.parseInt(m.group("from")));
	}

	private static final Pattern BARS_BLOCKS = Pattern.compile("(?i)^(?:(?<choice>Choose\\s+1\\s+[^.]*\\bForward\\b[^.]*)\\.\\s+It\\s+(?:cannot\\s+block\\s+this\\s+turn"
			+ "|gains\\s+\"This\\s+Forward\\s+cannot\\s+block\\.\"\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)"
			+ "|All\\s+(?:the\\s+)?Forwards(?:\\s+of\\s+cost\\s+(?<most>\\d+)\\s+or\\s+less|\\s+opponent\\s+controls)?\\s+cannot\\s+block"
			+ "(?:\\s+Forwards\\s+with\\s+a\\s+power\\s+inferior\\s+to\\s+their\\s+own)?\\s+this\\s+turn)\\." + USE_NOTE + "$");

	/**
	 * The most a Forward may cost for {@code text}, which only keeps Forwards from blocking this turn — one it chooses (22-002C
	 * Red Mage), or all of them (3-113R Nine), some by cost (2-011L Tifa) — to reach it; -1 for any other text.
	 */
	static int barsBlocksUpTo(String text) {
		Matcher m = BARS_BLOCKS.matcher(text.trim());
		return !m.matches() ? -1 : m.group("most") == null ? Integer.MAX_VALUE : Integer.parseInt(m.group("most"));
	}

	/** "During this turn, the power of Forwards opponent controls cannot be increased by Summons or abilities." (23-088L Serah), which answers a boost. */
	static final Pattern KEEPS_POWER_DOWN = Pattern.compile(
			"(?i)^During\\s+this\\s+turn,\\s+the\\s+power\\s+of\\s+Forwards\\s+opponent\\s+controls\\s+cannot\\s+be\\s+increased\\s+by\\s+Summons\\s+or\\s+abilities\\." + USE_NOTE + "$");

	/** "Your opponent removes all their hand from the game face down. …" until the end of the turn (23-022R Aemo). */
	static final Pattern HIDES_HAND = Pattern.compile("(?i)^Your\\s+opponent\\s+removes\\s+all\\s+their\\s+hand\\s+from\\s+the\\s+game\\s+face\\s+down\\.");

	/** "[Self]'s power becomes 9000. (This effect does not end at the end of the turn.)" (23-100L Young Excenmille) */
	static final Pattern SETS_ITS_POWER_FOR_GOOD = Pattern.compile("(?i)\\b(?<who>[^.\"]+?)'s\\s+power\\s+becomes\\s+(?<n>\\d+)\\.\\s+"
			+ "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.\\)");

	/** "Choose 1 … you control. Remove it from the game. Play it onto the field at the end of the turn." */
	static final Pattern STEPS_ANOTHER_OUT = Pattern.compile("(?i)^Choose\\s+1\\s+[^.]*\\byou\\s+control\\.\\s+Remove\\s+it\\s+from\\s+the\\s+game\\."
			+ "\\s+Play\\s+it\\s+onto\\s+the\\s+field\\b");

	/** "Cast 1 Summon … from your hand": without paying its cost, or for less. */
	static final Pattern CASTS_A_SUMMON_FROM_HAND = Pattern.compile("(?i)^Cast\\s+1\\s+Summon\\b[^.]*\\bfrom\\s+your\\s+hand\\b");
}
