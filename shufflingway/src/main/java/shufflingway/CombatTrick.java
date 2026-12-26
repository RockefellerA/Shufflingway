package shufflingway;

import java.util.EnumSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a combat trick does to a Forward of its controller's, read off an effect's text: power until
 * the end of the turn, First Strike, a shield against the damage that would break it
 * (HANDOFF-cpu-opponents-turn decision 5). The CPU plays one on P1's turn to win a battle.
 *
 * <p>Read anchored end to end, and only from the wordings below, so a text this does not wholly
 * understand is no trick: a trick the CPU misreads could be paid for and do nothing.
 *
 * @param subject     the choice that picks its Forward ("choose 1 Forward you control."), read with
 *                    {@link ActionResolver#targetSpec}; {@code null} for one that reaches every Forward
 *                    its controller has. One that reaches all of a Category or an Element has the choice of one of them
 * @param power       power gained until the end of the turn
 * @param firstStrike whether it grants First Strike
 * @param shield      whether it keeps the Forward from being broken — "the next damage dealt to it
 *                    becomes 0", "it cannot be broken this turn"
 * @param dulls       whether it dulls the Forward too (1-110C Titan), which no Forward that has yet to
 *                    block can afford
 * @param unbreakable whether the shield is "[it] cannot be broken", which stops a break effect as well as
 *                    lethal damage — "the next damage becomes 0" stops only the damage
 * @param turns       whether the next damage dealt to the Forward is dealt to an opposing one instead
 *                    (22-037R Alexander), chosen with {@link #FOE_CHOICE}: in a battle, the one it fights
 * @param reduces     how much less the next damage dealt to the Forward is (2-144C Rosa): in a battle, as
 *                    good as that much more power to outlast it by, and none to deal
 * @param raises      how much more damage the Forward deals to the one it fights (4-011C Sage)
 * @param exposes     how much more damage it is dealt itself, by a trick that adds to everyone's (2-018C Summoner)
 * @param doomed      whether it breaks the Forward at the end of the turn, whatever comes of the battle ({@link #ofDoomed})
 * @param deadly      whether it has the Forward break what it damages in a battle (15-089C Sky Soldier)
 * @param taker       another Forward of its side that is dealt the next damage in its place (20-073C Kimahri),
 *                    as it stands; {@code null} for none
 */
record CombatTrick(String subject, int power, boolean firstStrike, boolean shield, boolean dulls, boolean unbreakable,
		boolean turns, int reduces, int raises, int exposes, boolean doomed, boolean deadly,
		ComputerPlayer.Fighter taker) {

	/** The second choice of a trick that {@link #turns} damage, as a text {@link ActionResolver#targetSpec} reads. */
	static final String FOE_CHOICE = "Choose 1 Forward opponent controls. The next damage is dealt to it.";

	/** The first choice of such a trick, as a text {@link ActionResolver#targetSpec} reads. */
	String ownChoice() { return subject + " The next damage is not dealt to it."; }

	/** A trick that adds to no damage. */
	CombatTrick(String subject, int power, boolean firstStrike, boolean shield, boolean dulls, boolean unbreakable, boolean turns, int reduces) {
		this(subject, power, firstStrike, shield, dulls, unbreakable, turns, reduces, 0, 0, false, false, null);
	}

	/** One that only adds {@code by} to the damage its Forward deals — and is dealt, when it adds to {@code everyone}'s. */
	static CombatTrick raising(int by, boolean everyone) {
		return new CombatTrick(null, 0, false, false, false, false, false, 0, by, everyone ? by : 0, false, false, null);
	}

	/** One that only has the Forward its {@code subject} picks ({@code null}: whichever fights) break what it damages. */
	static CombatTrick deadly(String subject) {
		return new CombatTrick(subject, 0, false, false, false, false, false, 0, 0, 0, false, true, null);
	}

	/** One that only has {@code taker} dealt the next damage in its Forward's place. */
	static CombatTrick movedOnto(ComputerPlayer.Fighter taker) {
		return new CombatTrick(null, 0, false, false, false, false, false, 0, 0, 0, false, false, taker);
	}

	/** A trick that reduces no damage. */
	CombatTrick(String subject, int power, boolean firstStrike, boolean shield, boolean dulls, boolean unbreakable, boolean turns) {
		this(subject, power, firstStrike, shield, dulls, unbreakable, turns, 0);
	}

	/** A trick that turns no damage. */
	CombatTrick(String subject, int power, boolean firstStrike, boolean shield, boolean dulls, boolean unbreakable) {
		this(subject, power, firstStrike, shield, dulls, unbreakable, false);
	}

	/** A trick that is no "cannot be broken" shield. */
	CombatTrick(String subject, int power, boolean firstStrike, boolean shield, boolean dulls) {
		this(subject, power, firstStrike, shield, dulls, false);
	}

	/** A leading EX BURST tag, which changes nothing about what the effect does. */
	private static final Pattern EX_BURST = Pattern.compile("(?i)^(?:\\[\\[ex\\]\\])?\\s*EX\\s+BURST\\s*(?:\\[\\[/\\]\\])?\\s*");

	/**
	 * Sentences a trick may end with that cost nothing: "Draw 1 card.", "If …, [also] draw 1 card.", the note of
	 * when an ability can be used, which is asked before it is ("You can only use this ability once per turn."), and a
	 * price paid only where the trick fails its Forward (7-055R Chocobo).
	 */
	private static final Pattern HARMLESS_TAIL = Pattern.compile("(?i)^(?:\\s*(?:(?:If\\s+[^,.]+,\\s+)?(?:also\\s+)?draw\\s+\\d+\\s+cards?"
			+ "|You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*"
			+ "|[^.\"]+?\\s+will\\s+not\\s+activate\\s+during\\s+your\\s+next\\s+Active\\s+Phase"
			+ "|When\\s+that\\s+Forward\\s+leaves\\s+the\\s+field\\s+this\\s+turn,\\s+put\\s+[^.]+\\s+into\\s+the\\s+Break\\s+Zone)\\.)*\\s*$");

	/** "choose 1 [filters] Forward [you control / other than X you control]." — the Forward the trick lands on. */
	private static final String OWN_CHOICE =
			"(?<subject>choose\\s+1\\s+(?:(?!opponent\\b)[^.])*?\\bForward\\b(?:(?!opponent\\b)[^.])*?)\\.\\s+";

	/** "… it gains +N power[, Haste] and First Strike until the end of the turn." in either order of clauses. */
	private static final Pattern CHOSEN_GAINS = Pattern.compile("(?is)^" + OWN_CHOICE
			+ "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+gains\\s+(?<g1>[^.\"]+?)"
			+ "|it\\s+gains\\s+(?<g2>[^.\"]+?)\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\s*\\.(?<rest>.*)$");

	/**
	 * "All the Forwards you control gain +N power until the end of the turn." (14-060R Carbuncle), the duration before or
	 * after; or those of a Category or an Element (27-060R Gladiolus).
	 */
	private static final Pattern ALL_OWN_GAIN = Pattern.compile("(?is)^(?<first>until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?all\\s+the\\s+"
			+ "(?<which>Category\\s+\\S+\\s+|(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?Forwards\\s+you\\s+control\\s+"
			+ "gain\\s+(?<g>[^.\"]+?)(?<last>\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?\\s*\\.(?<rest>.*)$");

	/** "Until the end of the turn, all the Forwards you control gain +2000 power and all the Forwards opponent controls lose 2000 power." (23-114R Lilisette) */
	private static final Pattern OWN_GAIN_FOES_LOSE = Pattern.compile("(?is)^until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+all\\s+the\\s+Forwards\\s+you\\s+control\\s+"
			+ "gain\\s+\\+(?<p>\\d+)\\s+power\\s+and\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls\\s+lose\\s+(?<l>\\d+)\\s+power\\s*\\.(?<rest>.*)$");

	/** "… During this turn, the next damage dealt to it becomes 0 instead." (24-099C Siren) */
	private static final Pattern CHOSEN_NEXT_DAMAGE_ZERO = Pattern.compile("(?is)^" + OWN_CHOICE
			+ "(?:during\\s+this\\s+turn,\\s+)?the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+becomes\\s+0\\s+instead\\s*\\.(?<rest>.*)$");

	/** How the wordings that lessen the next damage end, with a note of when the ability can be used (13-041C White Mage). */
	private static final String REDUCED_TAIL = "\\s*\\.(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.)?(?<rest>.*)$";

	/**
	 * "Choose 1 Forward. During this turn, the next damage dealt to it is reduced by 2000 instead." (6-114C
	 * Templar) and "… Reduce the next damage dealt to it this turn by 1000." (2-144C Rosa)
	 */
	private static final Pattern CHOSEN_NEXT_DAMAGE_REDUCED = Pattern.compile("(?is)^" + OWN_CHOICE
			+ "(?:(?:during\\s+this\\s+turn,\\s+)?the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+reduced\\s+by\\s+(?<n1>\\d+)\\s+instead"
			+ "|reduce\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+this\\s+turn\\s+by\\s+(?<n2>\\d+))" + REDUCED_TAIL);

	/** "Choose 1 Forward you control. Dull it. It cannot be broken this turn." (1-110C Titan) */
	private static final Pattern CHOSEN_DULL_UNBREAKABLE = Pattern.compile("(?is)^" + OWN_CHOICE
			+ "(?<dull>dull\\s+it\\.\\s+)?it\\s+cannot\\s+be\\s+broken\\s+this\\s+turn\\s*\\.(?<rest>.*)$");

	/** The ability of a Forward that breaks what it damages in a battle, as an effect grants it. */
	private static final String DEADLY =
			"When\\s+this\\s+Forward\\s+deals\\s+battle\\s+damage\\s+to\\s+a\\s+Forward,\\s+break\\s+that\\s+Forward\\.?";

	/** "This Forward cannot be broken.", as an effect grants it. */
	private static final String UNBREAKABLE_GRANT = "[\"']This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+broken\\.?[\"']";

	/**
	 * "Choose 1 Forward you control. Dull it. Until the end of the turn, it gains +2000 power and "This
	 * Forward cannot be broken."" (11-066C Antlion), with or without the dull and the power, and with
	 * the duration before or after (21-009C Warrior).
	 */
	private static final Pattern CHOSEN_GAINS_UNBREAKABLE = Pattern.compile("(?is)^" + OWN_CHOICE
			+ "(?<dull>dull\\s+it(?:\\.|\\s+and)\\s+)?"
			+ "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+gains\\s+(?<g1>\\+\\d+\\s+power\\s+and\\s+)?" + UNBREAKABLE_GRANT + "\\.?"
			+ "|it\\s+gains\\s+(?<g2>\\+\\d+\\s+power\\s+and\\s+)?" + UNBREAKABLE_GRANT + "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\s*\\.)"
			+ "(?<rest>.*)$");

	/**
	 * "Choose 1 Forward you control and 1 Forward opponent controls. During this turn, the next damage
	 * dealt to the former is dealt to the latter instead." (22-037R Alexander)
	 */
	private static final Pattern NEXT_DAMAGE_TO_FOE = Pattern.compile("(?is)^(?<subject>choose\\s+1\\s+Forward\\s+you\\s+control)"
			+ "\\s+and\\s+1\\s+Forward\\s+opponent\\s+controls\\.\\s+(?:during\\s+this\\s+turn,\\s+)?the\\s+next\\s+damage\\s+"
			+ "dealt\\s+to\\s+the\\s+former\\s+is\\s+dealt\\s+to\\s+the\\s+latter\\s+instead\\s*\\.(?<rest>.*)$");

	/**
	 * "Choose 1 Forward you control. Until the end of the turn, it gains "When this Forward deals battle
	 * damage to a Forward, break that Forward."" (15-089C Sky Soldier)
	 */
	private static final Pattern CHOSEN_GAINS_DEADLY = Pattern.compile("(?is)^" + OWN_CHOICE
			+ "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+gains\\s+(?<q1>[\"'])" + DEADLY + "\\k<q1>\\.?"
			+ "|it\\s+gains\\s+(?<q2>[\"'])" + DEADLY + "\\k<q2>\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\s*\\.)(?<rest>.*)$");

	private static final Pattern PLUS_POWER = Pattern.compile("(?i)\\+(\\d+)\\s+power");

	/**
	 * The trick {@code effectText} plays, or {@code null} when it is none this reads. "You can only use
	 * this ability if Antlion is in your hand." says where the ability is used from, not what it does.
	 */
	static CombatTrick of(String effectText) {
		if (effectText == null) return null;
		String text = EX_BURST.matcher(effectText.trim()).replaceFirst("");
		text = CardData.WHILE_CARD_IN_HAND_PATTERN.matcher(text).replaceFirst("").trim();
		Matcher m = CHOSEN_GAINS.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) {
			CombatTrick t = gains(m.group("subject"), m.group("g1") != null ? m.group("g1") : m.group("g2"));
			if (t != null) return t;
		}
		m = ALL_OWN_GAIN.matcher(text);
		if (m.matches() && harmless(m.group("rest")) && (m.group("first") == null) != (m.group("last") == null)) {
			CombatTrick t = gains(m.group("which") == null ? null : "Choose 1 " + m.group("which") + "Forward you control.", m.group("g"));
			if (t != null) return t;
		}
		m = OWN_GAIN_FOES_LOSE.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) {
			// Power the other side loses is as much less damage from it, and as much more on it.
			int lost = Integer.parseInt(m.group("l"));
			return new CombatTrick(null, Integer.parseInt(m.group("p")), false, false, false, false, false, lost, lost, 0, false, false, null);
		}
		m = CHOSEN_NEXT_DAMAGE_ZERO.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) return new CombatTrick(subject(m), 0, false, true, false);
		m = CHOSEN_NEXT_DAMAGE_REDUCED.matcher(text);
		if (m.matches() && harmless(m.group("rest")))
			return new CombatTrick(subject(m), 0, false, false, false, false, false,
					Integer.parseInt(m.group("n1") != null ? m.group("n1") : m.group("n2")));
		m = CHOSEN_DULL_UNBREAKABLE.matcher(text);
		if (m.matches() && harmless(m.group("rest")))
			return new CombatTrick(subject(m), 0, false, true, m.group("dull") != null, true);
		m = CHOSEN_GAINS_UNBREAKABLE.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) {
			Matcher p = PLUS_POWER.matcher(m.group("g1") != null ? m.group("g1") : m.group("g2") != null ? m.group("g2") : "");
			return new CombatTrick(subject(m), p.find() ? Integer.parseInt(p.group(1)) : 0, false, true, m.group("dull") != null, true);
		}
		m = NEXT_DAMAGE_TO_FOE.matcher(text);
		if (m.matches() && harmless(m.group("rest")))
			return new CombatTrick(subject(m), 0, false, false, false, false, true);
		m = CHOSEN_GAINS_DEADLY.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) return deadly(subject(m));
		return null;
	}

	private static final Pattern DOOMS = Pattern.compile("(?i)\\s*At\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+break\\s+(?<who>[^.]+?)\\s*\\.\\s*$");

	/**
	 * The trick {@code effectText} plays on a Forward it breaks at the end of the turn — "Choose 1 Forward you
	 * control. It gains +5000 power until the end of the turn. At the end of the turn, break it." (1-104H
	 * Kefka), or on the card named {@code selfName} it is printed on (17-013C Berserker; {@code null}: not asked)
	 * — or {@code null}. No {@link #of} trick: it saves nothing, and is for a Forward lost already.
	 */
	static CombatTrick ofDoomed(String effectText, String selfName) {
		if (effectText == null) return null;
		Matcher m = DOOMS.matcher(effectText);
		if (!m.find()) return null;
		String boost = effectText.substring(0, m.start());
		CombatTrick t = m.group("who").equalsIgnoreCase("it") ? of(boost)
				: m.group("who").equalsIgnoreCase(selfName) ? ofSelf(boost, selfName) : null;
		return t == null ? null : new CombatTrick(t.subject, t.power, t.firstStrike, t.shield, t.dulls, t.unbreakable, t.turns,
				t.reduces, t.raises, t.exposes, true, t.deadly, t.taker);
	}

	/** "Choose 1 Forward. Until the end of the turn, it gains "This Forward must attack once per turn if possible." and …" (23-077H Azul) */
	private static final String SENT_TO_ATTACK = "(?i)^choose\\s+1\\s+Forward\\.\\s+Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+gains\\s+"
			+ "\"This\\s+Forward\\s+must\\s+attack\\s+once\\s+per\\s+turn\\s+if\\s+possible\\.\"\\s+and\\s+";

	/** "for each …": a rate, not an amount, which a "gains" clause read for its "+N power" would get wrong. */
	private static final Pattern RATE = Pattern.compile("(?i)\\bfor\\s+each\\b");

	/**
	 * What {@code effectText} grants the card it is printed on, named {@code selfName} or "this
	 * Forward": "Fang gains First Strike until the end of the turn.", "Until the end of the turn, Delita
	 * gains +2000 power." — the trick a "When … attacks" or "When … blocks" ability plays on its own
	 * card. A rate ("+1000 power for each …") is no amount and reads as nothing. {@code subject} is
	 * {@code null}: nothing is chosen, or what is chosen gains nothing the battle turns on (23-077H Azul).
	 */
	static CombatTrick ofSelf(String effectText, String selfName) {
		if (effectText == null || selfName == null) return null;
		String text = EX_BURST.matcher(effectText.trim()).replaceFirst("").trim();
		String self = "(?:" + Pattern.quote(selfName) + "|this\\s+(?:Forward|Character|Monster|Backup))";
		text = Pattern.compile(SENT_TO_ATTACK + "(?=" + self + "\\s+gains\\s)").matcher(text).replaceFirst("Until the end of the turn, ");
		Matcher m = Pattern.compile("(?is)^(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+" + self + "\\s+gains\\s+(?<g1>[^.\"]+?)"
				+ "|" + self + "\\s+gains\\s+(?<g2>[^.\"]+?)\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\s*\\.(?<rest>.*)$").matcher(text);
		if (!m.matches() || !harmless(m.group("rest"))) return null;
		String granted = m.group("g1") != null ? m.group("g1") : m.group("g2");
		return RATE.matcher(granted).find() ? null : gains(null, granted);
	}

	/**
	 * The keywords {@code effectText} has the Forward it chooses gain until the end of the turn ("Choose 1 Forward. It gains Brave
	 * until the end of the turn."), doing nothing else a trick may not; empty when it is no such effect.
	 */
	static EnumSet<CardData.Trait> keywordsGiven(String effectText) {
		Matcher m = effectText == null ? null : CHOSEN_GAINS.matcher(EX_BURST.matcher(effectText.trim()).replaceFirst(""));
		return m != null && m.matches() && harmless(m.group("rest"))
				? ActionResolver.parseTraits(m.group("g1") != null ? m.group("g1") : m.group("g2")) : EnumSet.noneOf(CardData.Trait.class);
	}

	/** {@code trick}, or no trick at all when {@code null}, whose Forward {@code effectText} chooses, with {@code more} power for that Forward. */
	static CombatTrick withPower(CombatTrick trick, String effectText, int more) {
		if (trick != null) return new CombatTrick(trick.subject, trick.power + more, trick.firstStrike, trick.shield, trick.dulls, trick.unbreakable,
				trick.turns, trick.reduces, trick.raises, trick.exposes, trick.doomed, trick.deadly, trick.taker);
		Matcher m = CHOSEN_GAINS.matcher(EX_BURST.matcher(effectText.trim()).replaceFirst(""));
		return m.matches() ? new CombatTrick(subject(m), more, false, false, false) : null;
	}

	/** What a "gains …" clause grants; {@code null} when it grants nothing a battle turns on. */
	private static CombatTrick gains(String subject, String granted) {
		Matcher p = PLUS_POWER.matcher(granted);
		int power = p.find() ? Integer.parseInt(p.group(1)) : 0;
		boolean firstStrike = granted.toLowerCase(Locale.ROOT).contains("first strike");
		if (power <= 0 && !firstStrike) return null;
		return new CombatTrick(subject == null ? null : subject.trim() + ".", power, firstStrike, false, false);
	}

	private static String subject(Matcher m) {
		return m.group("subject").trim() + ".";
	}

	private static boolean harmless(String rest) {
		return rest == null || HARMLESS_TAIL.matcher(rest).matches();
	}
}
