package shufflingway;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import shufflingway.dialog.CloseButton;
import shufflingway.dialog.StackOrderingDialog;
import shufflingway.audio.Sound;
import shufflingway.audio.SoundEffects;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.CardCaption;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;
import static shufflingway.CardFilters.matchesDiscardType;
import static shufflingway.CardFilters.meetsCardNameFilter;
import static shufflingway.CardFilters.discardTypeKey;
import static shufflingway.CardFilters.meetsDiscardCost;
import static shufflingway.CpPaymentUtils.contributingElement;
import static shufflingway.CpPaymentUtils.matchesAnyElement;
import shufflingway.dialog.AbilityPaymentDialog;
import shufflingway.net.ChoiceKind;

/**
 * Auto-ability trigger dispatch and resolution. Extracted from MainWindow to keep that
 * file under the JDT memory threshold. Holds a back-pointer to MainWindow for state access;
 * accessed MainWindow members are package-private rather than private.
 */
final class AutoAbilityTriggers {

	private final MainWindow mw;

	AutoAbilityTriggers(MainWindow mw) {
		this.mw = mw;
	}

	// -------------------------------------------------------------------------
	// Simultaneous-trigger batching
	//
	// When a single game event (e.g. a card entering the field) causes several
	// auto-abilities to trigger at once, the active player should be allowed to
	// pick the order they go on the stack. We achieve this by capturing
	// {@link #executeAutoAbility} calls into a batch while {@code pendingBatch}
	// is non-null, then dispatching them through an ordering dialog before
	// running them via {@link #executeAutoAbilityImpl}.
	// -------------------------------------------------------------------------

	private List<StackOrderingDialog.Item> pendingBatch;

	/** What paying for the play under way has set off so far, in that order ({@link #putPaymentTriggersOnStack}). */
	private final List<StackOrderingDialog.Item> setOffByPayment = new ArrayList<>();

	/** Whether what triggers now did so ahead of the payment under way ({@link #aheadOfPayment}). */
	private boolean aheadOfPayment = false;

	/**
	 * Answers in the stack-ordering dialog's place when set, as the dialog answers: resolution order,
	 * the ability to resolve first at index 0. Lets a test order P1's triggers without a modal.
	 */
	UnaryOperator<List<StackOrderingDialog.Item>> stackOrderChooser;

	/**
	 * Where the ordered batch item now running goes on the Stack, counted from the bottom; -1 for
	 * the top. {@link #runOrdered} sets it for one item and {@link #executeAutoAbilityImpl} takes it
	 * as it starts, so nothing that item's choices or inline resolution push on the way inherits it.
	 */
	private int batchInsertDepth = -1;


	// =========================================================================================
	// Batching and ordered dispatch
	// =========================================================================================
	/**
	 * Runs {@code collector} with batching enabled, then dispatches any
	 * abilities it collected through the stack-ordering UI (or CPU defaults).
	 * Re-entrant calls join the outer batch.
	 */
	void withBatch(Runnable collector) {
		if (pendingBatch != null) { collector.run(); return; }
		pendingBatch = new ArrayList<>();
		try {
			collector.run();
			List<StackOrderingDialog.Item> batch = pendingBatch;
			pendingBatch = null;
			dispatchSimultaneous(batch);
		} finally {
			pendingBatch = null;
		}
	}

	/**
	 * Runs {@code event} — battle damage and the breaks it causes — with every trigger it fires held
	 * until it is over. They go on the Stack together once the broken cards have left the field, so
	 * none of them is aimed at a card that is already on its way out (7-018L Lann).
	 */
	void asOneEvent(Runnable event) {
		withBatch(event);
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Whether an ability that triggers now waits for the play being paid for. A play is on the Stack with its
	 * targets chosen before its cost is paid (rules 11.3 and 11.6), and what the payment sets off goes there, and
	 * chooses, once a player would have priority again: after the play.
	 */
	private boolean waitsForPaidPlay() {
		return mw.isPayingForPlay() && !aheadOfPayment;
	}

	/**
	 * Puts what the payment of a play set off on the Stack, as one batch: it all triggered since a player last had
	 * priority. Called once the play has gone where it goes, or, when that is not the Stack, just before.
	 *
	 * @return whether there was anything
	 */
	boolean putPaymentTriggersOnStack() {
		if (setOffByPayment.isEmpty()) return false;
		List<StackOrderingDialog.Item> batch = List.copyOf(setOffByPayment);
		setOffByPayment.clear();
		dispatchSimultaneous(batch);
		return true;
	}

	/** Drops what a payment of the last game left behind. */
	void forgetPayment() { setOffByPayment.clear(); }

	/**
	 * Runs {@code landing}, the abilities of a card that arrived before the payment under way began and lands during a
	 * choice it asks for. They read how the card arrived, which does not keep until the play has been made.
	 */
	void aheadOfPayment(Runnable landing) {
		boolean before = aheadOfPayment;
		aheadOfPayment = true;
		try { landing.run(); } finally { aheadOfPayment = before; }
	}

	/**
	 * Splits the batch by controller relative to the active player, has a human controller order
	 * each side of two or more (the local player in the dialog, a remote one over the wire), then
	 * executes each ability in the chosen order. During the payment of a play it waits for that instead.
	 */
	private void dispatchSimultaneous(List<StackOrderingDialog.Item> batch) {
		if (batch.isEmpty()) return;
		if (waitsForPaidPlay()) { setOffByPayment.addAll(batch); return; }
		boolean apIsP1 = mw.gameState.getCurrentPlayer() == GameState.Player.P1;

		List<StackOrderingDialog.Item> apItems  = new ArrayList<>();
		List<StackOrderingDialog.Item> napItems = new ArrayList<>();
		for (StackOrderingDialog.Item it : batch) {
			if (it.controllerIsP1() == apIsP1) apItems.add(it);
			else                                napItems.add(it);
		}

		// AP pushes first (resolves last), NAP pushes second (resolves first).
		runOrdered(apItems,  apIsP1,  "Active Player");
		runOrdered(napItems, !apIsP1, "Non-Active Player");
	}

	/**
	 * Whether the order of {@code items} can make a difference: not where they are all one ability of one
	 * card, triggered several times (15-066C Galuf by two Forwards breaking together), unless its effect
	 * reads the card or the damage that triggered it (15-055H Bartz's "play it onto the field").
	 */
	static boolean orderMatters(List<StackOrderingDialog.Item> items) {
		StackOrderingDialog.Item first = items.get(0);
		for (StackOrderingDialog.Item it : items)
			if (it.source() != first.source() || !it.ability().effectText().equals(first.ability().effectText())
					|| it.damage() != first.damage()) return true;
		return NAMES_WHAT_TRIGGERED_IT.matcher(first.ability().effectText()).find();
	}

	/** "it", "that Forward", "the Forward placed …" with no "choose" or "select" ahead of it to be what it names. */
	private static final Pattern NAMES_WHAT_TRIGGERED_IT = Pattern.compile(
			"(?i)^(?:(?!\\b(?:choose|select|search)\\b).)*?\\b(?:it|its|them|that\\s+(?:Forward|Backup|Monster|Character|card)|the\\s+(?:Forward|Backup|Monster|Character|card))\\b");

	private void runOrdered(List<StackOrderingDialog.Item> items, boolean controllerIsP1, String role) {
		if (items.isEmpty()) return;
		// Nothing to ask with one trigger, or one ability several times over; nor of the built-in opponent; and nothing that can be asked
		// inside a networked cast (see insideCastWhoseChoicesTravelWithThePlay). These go on in the
		// order they were collected, the first collected at the bottom.
		boolean askable = items.size() >= 2 && orderMatters(items)
				&& (controllerIsP1 || mw.opponent instanceof RemoteOpponent)
				&& !mw.insideCastWhoseChoicesTravelWithThePlay();
		// The built-in opponent resolves one card's abilities in the order they are printed, which is
		// the order they are written to work in: 19-067C Monk gains its power before it fights.
		boolean cpuOrders = !askable && items.size() >= 2 && !controllerIsP1 && !(mw.opponent instanceof RemoteOpponent);
		if (!askable && !cpuOrders) {
			for (StackOrderingDialog.Item it : items) runBatchItem(it);
			return;
		}
		List<StackOrderingDialog.Item> ordered = cpuOrders ? cpuOrder(items) : chosenOrder(items, controllerIsP1, role);
		ComputerPlayer.AimedRemoval removal = cpuOrders ? mw.cpuSeat().removalAheadOfBreak(ordered) : null;
		// Run in the order chosen, each going on the Stack beneath the ones before it. The Stack ends
		// up the same as pushing bottom-first, but every ability chooses its targets as it goes on,
		// so the player meets the prompts in the order the dialog numbered them. Pushing bottom-first
		// would ask for the last-numbered ability's targets first.
		int base = mw.gameState.stackSize();
		for (StackOrderingDialog.Item it : ordered) {
			batchInsertDepth = base;
			CardData aimedBefore = mw.aiAimedTarget;
			boolean aimed = removal != null && it == removal.item();
			if (aimed) mw.aiAimedTarget = removal.at();
			try {
				runBatchItem(it);
			} finally {
				batchInsertDepth = -1;
				if (aimed) mw.aiAimedTarget = aimedBefore;
			}
		}
	}

	/**
	 * The built-in opponent's order for {@code items}, from the one to resolve first: the last card
	 * collected first, and each card's own abilities as printed.
	 */
	private static List<StackOrderingDialog.Item> cpuOrder(List<StackOrderingDialog.Item> items) {
		Map<CardData, List<StackOrderingDialog.Item>> bySource = new IdentityHashMap<>();
		for (StackOrderingDialog.Item it : items)
			bySource.computeIfAbsent(it.source(), k -> new ArrayList<>()).add(it);
		List<StackOrderingDialog.Item> ordered = new ArrayList<>(items.size());
		for (int i = items.size() - 1; i >= 0; i--) {
			List<StackOrderingDialog.Item> own = bySource.remove(items.get(i).source());
			if (own != null) ordered.addAll(own);
		}
		return ordered;
	}

	/**
	 * The order the controller puts {@code items} on the Stack in, from the one to resolve first:
	 * asked of the local player in the stack-ordering dialog, or the remote controller's answer.
	 * Crosses as {@link ChoiceKind#STACK_ORDER}, positions in {@link #wireOrder}; when nothing usable
	 * arrives — the game ended under the wait, or the answer was refused as a desync — the batch goes
	 * on in the order it was offered.
	 */
	private List<StackOrderingDialog.Item> chosenOrder(List<StackOrderingDialog.Item> items,
			boolean controllerIsP1, String role) {
		List<StackOrderingDialog.Item> named = wireOrder(items);
		int n = named.size();
		List<Integer> answer = mw.decide(PlayerChoice.by(controllerIsP1, ChoiceKind.STACK_ORDER)
				.prompting("Waiting for your opponent to order their auto abilities...")
				.locally(() -> {
					String header = "Choose Stack Order — " + role + " (" + (controllerIsP1 ? "P1" : "P2") + ")";
					List<StackOrderingDialog.Item> picked = stackOrderChooser != null
							? stackOrderChooser.apply(items)
							: StackOrderingDialog.show(mw.frame, header, items);
					List<Integer> positions = new ArrayList<>(picked.size());
					for (StackOrderingDialog.Item it : picked) positions.add(indexOfSame(named, it));
					return positions;
				})
				.legalWhen(a -> a.size() == n && new HashSet<>(a).size() == n
								&& a.stream().allMatch(i -> i >= 0 && i < n),
						"there are " + n + " abilities to order"));
		if (answer.size() != n) return items;
		List<StackOrderingDialog.Item> ordered = new ArrayList<>(n);
		for (int i : answer) ordered.add(named.get(i));
		return ordered;
	}

	/**
	 * {@code items} in the order a {@link ChoiceKind#STACK_ORDER} answer counts them: sorted on what
	 * both clients hold alike — the source's name, the trigger and its text, the cards that fired it.
	 * Collection order is not that: each client walks the board from its own seat. Ties keep
	 * collection order, and are abilities that read alike in everything the wire could name.
	 */
	static List<StackOrderingDialog.Item> wireOrder(List<StackOrderingDialog.Item> items) {
		List<StackOrderingDialog.Item> out = new ArrayList<>(items);
		out.sort(Comparator.comparing((StackOrderingDialog.Item it) -> it.source().name())
				.thenComparing(it -> Objects.toString(it.ability().trigger(), ""))
				.thenComparing(it -> Objects.toString(it.ability().effectText(), ""))
				.thenComparing(it -> it.triggerCard() == null ? "" : it.triggerCard().name())
				.thenComparing(it -> it.enteredCard() == null ? "" : it.enteredCard().name())
				.thenComparing(StackOrderingDialog.Item::damage));
		return out;
	}

	/**
	 * The position of {@code item} itself in {@code list}. Not {@link List#indexOf}: two triggers of
	 * one ability on one card can be equal records.
	 */
	private static int indexOfSame(List<StackOrderingDialog.Item> list, StackOrderingDialog.Item item) {
		for (int i = 0; i < list.size(); i++) if (list.get(i) == item) return i;
		return -1;
	}

	/** Runs one collected trigger with the arriving card and the damage it was collected under standing again. */
	private void runBatchItem(StackOrderingDialog.Item it) {
		CardData previousEntered = mw.triggeringEnteredCard;
		int      previousDamage  = mw.lastDealtDamageAmount;
		mw.triggeringEnteredCard = it.enteredCard();
		mw.lastDealtDamageAmount = it.damage();
		try {
			executeAutoAbilityImpl(it.ability(), it.source(), it.controllerIsP1(), it.paidExtraCost(),
					it.triggerCard());
		} finally {
			mw.triggeringEnteredCard = previousEntered;
			mw.lastDealtDamageAmount = previousDamage;
		}
	}


	/**
	 * Matches "remove N [Name] Counter(s) from [CardName][.] When/If you do so, sub-effect".
	 * Used for auto-ability costs that consume a named counter before resolving an effect.
	 */
	private static final Pattern FA_REMOVE_COUNTER_WHEN_DO_SO =
			Pattern.compile(
				"(?i)^remove\\s+(?<n>\\d+)\\s+(?<counterName>.+?)\\s+Counters?\\s+from" +
				"\\s+(?<target>.+?)[.,!]\\s+(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+(?<sub>.+?)$",
				Pattern.DOTALL
			);

	/**
	 * Matches "remove N [type] [without 《Keyword》] [you control / opponent controls]
	 * from the game. When/If you do so, sub-effect."
	 * <ul>
	 *   <li>{@code count}     — number of cards to remove</li>
	 *   <li>{@code targets}   — card type: Backup, Forward, Monster, or Character</li>
	 *   <li>{@code excludekw} — optional keyword exclusion (e.g. "Multicard") from "without 《Keyword》"</li>
	 *   <li>{@code control}   — "you control" or "opponent controls"</li>
	 *   <li>{@code sub}       — effect to execute after the removal succeeds</li>
	 * </ul>
	 */
	private static final Pattern FA_REMOVE_FIELD_WHEN_DO_SO =
			Pattern.compile(
				"(?i)^remove\\s+(?<count>\\d+)\\s+" +
				// 26-026R Kuja's "1 Ice Backup", 22-015C Meeth's "1 Backup other than Meeth".
				"(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
				"(?<targets>Backups?|Forwards?|Monsters?|Characters?)\\s+" +
				"(?:without\\s+《(?<excludekw>[^》]+)》\\s+)?" +
				"(?:other\\s+than\\s+(?<except>.+?)\\s+)?" +
				"(?<control>(?:your\\s+)?opponent\\s+controls|you\\s+control)\\s+" +
				"from\\s+the\\s+game[.,]?\\s+" +
				"(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+" +
				"(?<sub>.+?)$",
				Pattern.DOTALL
			);

	/**
	 * Matches "put N [Job jobname / Card Name name / [Element] type] you control into the Break Zone.
	 * When/If you do so, sub-effect."
	 *
	 * <p>The element qualifier is optional (Vincent: "put 1 Fire Backup you control into the Break
	 * Zone"). It has to be part of this pattern rather than left to a later one: an unmatched
	 * qualifier here falls through to {@link #FA_PUT_SELF_INTO_BZ_IF_DO_SO}, whose {@code .+?}
	 * card-name group swallows the whole phrase and then rejects it for not naming the source.
	 */
	static final Pattern FA_PUT_INTO_BZ_WHEN_DO_SO =
			Pattern.compile(
				"(?i)^put\\s+(?<count>\\d+)\\s+" +
				"(?:" +
					"Job\\s+(?<job>.+?)\\s+you\\s+control" +
				"|" +
					"Card\\s+Name\\s+(?<cardname>\\S+(?:\\s+\\([^)]+\\))?)\\s+you\\s+control" +
				"|" +
					"(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
					"(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
				")" +
				"\\s+into\\s+the\\s+Break\\s+Zone[.,]?\\s+" +
				"(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+" +
				"(?<sub>.+?)$",
				Pattern.DOTALL
			);

	/**
	 * Matches "dull [CardName] if it is active. If/When you do so, [sub-effect]" -- Yuna 1-214S and
	 * Mira 4-137L, the corpus's two printings.
	 *
	 * <p>A self-dull cost, in the same family as {@link #FA_PUT_SELF_INTO_BZ_IF_DO_SO}: the source
	 * pays with its own state and the payoff follows only if it could. "if it is active" is not a
	 * separate clause to parse but the whole of what makes the cost payable, so it is required
	 * here rather than optional -- a text that dulls unconditionally is a different sentence.
	 *
	 * <p>Groups: {@code cardname} (checked against the source at execution time), {@code sub}.
	 */
	static final Pattern FA_DULL_SELF_IF_DO_SO = Pattern.compile(
			"(?i)^dull\\s+(?<cardname>.+?)\\s+if\\s+it\\s+is\\s+active[.,]?\\s+" +
			"(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+(?<sub>.+?)$",
			Pattern.DOTALL
	);

	/**
	 * Matches "put [CardName] into the Break Zone. If/When you do so, [sub-effect]"
	 * where [CardName] is the source card itself (self-break with conditional follow-up).
	 * Distinct from {@link #FA_PUT_INTO_BZ_WHEN_DO_SO} which requires a numeric count and "you control".
	 *
	 * <p>{@code cardname} may not open with a quantity. "put the top 5 cards of your deck" (18-009H,
	 * 22-005R, 22-079L, 26-117R) and "put any number of Forwards and/or Monsters you control"
	 * (24-033L Bhunivelze) are no card's name, and claimed here the handler refused them as not
	 * naming the source — so all five did nothing at all, although parse() reads each whole.
	 */
	static final Pattern FA_PUT_SELF_INTO_BZ_IF_DO_SO = Pattern.compile(
			"(?i)^put\\s+(?!the\\s+top\\b|any\\s+number\\b|up\\s+to\\b|all\\b|\\d)" +
			"(?<cardname>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.,]?\\s+" +
			"(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+(?<sub>.+?)$",
			Pattern.DOTALL
	);

	/**
	 * "if [condition], you may [put … | pay …]" — a gate in front of an optional cost this layer
	 * already pays. Two conditions are read, and only these, so an unrecognised one never reaches
	 * the handler to be waved through:
	 * <ul>
	 *   <li>"you have cast N or M / N or more cards this turn" — 15-061H Lehko Habhoka's two
	 *       end-of-turn abilities ({@code castmin}, {@code castmax});</li>
	 *   <li>"you control N or more Forwards and/or Backups" — 22-122L Tidus ({@code ctrlmin},
	 *       {@code ctrltypes}).</li>
	 * </ul>
	 * Only a "you may put"/"you may pay" continuation is claimed: the other "if you have cast"
	 * printings are plain effects {@link ActionResolver#parse} reads with their gate.
	 * Group {@code rest} — the cost and its payoff, handed back to the table.
	 */
	static final Pattern FA_CONDITION_GATE_MAY = Pattern.compile(
			"(?i)^if\\s+you\\s+(?:" +
				"have\\s+cast\\s+(?<castmin>\\d+)\\s+or\\s+(?:(?<castmax>\\d+)|more)\\s+cards\\s+this\\s+turn" +
			"|" +
				"control\\s+(?<ctrlmin>\\d+)\\s+or\\s+more\\s+(?<ctrltypes>(?:Forwards|Backups|Monsters|Characters)" +
				"(?:\\s+and/or\\s+(?:Forwards|Backups|Monsters))*)" +
			"),\\s+you\\s+may\\s+(?<rest>(?:put|pay)\\s.+)$",
			Pattern.DOTALL
	);

	/**
	 * Matches a card's own passive field ability text:
	 * "If &lt;cardName&gt; is dealt damage by your opponent's Summons, the damage becomes 0 instead."
	 * Checked inline in {@link #modifyIncomingDamage} against the receiving card's field abilities.
	 */
	static final Pattern FA_NULLIFY_SUMMON_DAMAGE =
			Pattern.compile(
				"(?i)If\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+your\\s+opponent's\\s+Summons?,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?"
			);

	// "If <cardName> is dealt damage by abilities, reduce the damage by N instead." had its own
	// pattern (FA_REDUCE_ABILITY_DAMAGE) and its own block in modifyIncomingDamage. Removed: the
	// text is a strict subset of FA_DAMAGE_MODIFIER, whose "by abilities" source clause resolves to
	// the identical gate, so the two both fired and the reduction was applied twice. The surviving
	// copy also sits on the correct side of the "cannot be reduced" guard, which the old block did
	// not — see DamageResolver.modifyIncomingDamage.

	/** "If [name] is dealt damage by an ability, the damage becomes 0 instead." — persistent passive nullification vs non-Summon abilities. */
	static final Pattern FA_NULLIFY_ABILITY_DAMAGE =
			Pattern.compile(
				"(?i)If\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+an?\\s+abilit(?:y|ies),\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?"
			);

	/** "If [name] is dealt damage by your opponent's abilities, the damage becomes 0 instead." — nullifies non-Summon ability damage whose source is on the opposing side. */
	static final Pattern FA_NULLIFY_OPPONENT_ABILITY_DAMAGE =
			Pattern.compile(
				"(?i)If\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+your\\s+opponent's\\s+abilit(?:y|ies),\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?"
			);

	/**
	 * "The damage dealt by your abilities to Forwards opponent controls cannot be reduced." —
	 * Adelard 17-001H.
	 *
	 * <p>A field-wide, permanent version of what "This damage cannot be reduced." does for a single
	 * damage sentence, so {@link DamageResolver#modifyIncomingDamage} routes it into the same
	 * {@code unreduced} path rather than adding a second notion of unreducible damage.
	 *
	 * <p>"your abilities" excludes Summons. The corpus writes "Summons or abilities" when it means
	 * both, and Adelard's own sibling ability draws the same line ("if your ability deals damage to a
	 * Forward, double the damage instead"); the engine already reads a bare "ability" that way for
	 * {@code nullifyAbilityOnlyDmgSet}. Cu Chaspel 11-004C prints the turn-scoped, source-agnostic
	 * relative of this and routes through {@code disableOpponentDamageReduction} instead.
	 */
	static final Pattern FA_ABILITY_DAMAGE_TO_OPP_FORWARDS_UNREDUCIBLE = Pattern.compile(
		"(?i)^The\\s+damage\\s+dealt\\s+by\\s+your\\s+abilit(?:y|ies)\\s+to\\s+Forwards?\\s+" +
		"(?:your\\s+)?opponent\\s+controls?\\s+cannot\\s+be\\s+reduced[.!]?$"
	);

	/**
	 * General incoming-damage modifier field ability.
	 * Covers "reduce the damage by N", "the damage becomes N", and "the damage increases by N" variants,
	 * with optional source clauses: "by a Forward", "by a Character", "by [your opponent's] Summons
	 * [or abilities]", "by a Summon or an ability", "by [an] abilit[y|ies]", "other than battle
	 * damage", or no clause (any source).
	 * A leading "During your turn," / "During your opponent's turn," (Garland 3-004H), or the same
 * window spelled after "receives damage" (Cagnazzo 3-130R), restricts the modifier to one
 * player's turns; whichever position it is printed in, it lands in {@code turnpre} or
 * {@code turnpost} and is read against the carrier's own controller.
 * Also accepts "receives damage" as a synonym for "is dealt damage", and an optional threshold:
	 * "is dealt N damage or more" / "or less" (captured in {@code threshold}, with the direction in
	 * {@code threshcmp}) to apply the modifier only when the damage is on that side of N. Both
	 * comparisons are inclusive of N — Baigan 9-072H zeroes exactly 3000 as well as less.
	 * Groups: {@code card}, {@code threshold} (optional), {@code threshcmp} (present iff
	 * {@code threshold} is), {@code sourceclause} (optional), {@code reduceby} (optional),
	 * {@code setsto} (optional), {@code increaseby} (optional), {@code half} (optional).
	 *
	 * <p>{@code half} is Rosso 2-024R's "reduce the damage by half instead (numbers are rounded up to
	 * units of 1000)" — the one arm whose result is a function of the incoming amount rather than a
	 * printed number, which is why it carries no digits to capture.
	 *
	 * <p>The source clauses accept "from" as well as "by". Two printings word it that way and mean
	 * no different — Mystic Knight 3-048C ("receives damage from Summons or abilities") and the
	 * ability Behemoth 4-111H grants itself ("receives damage from a Forward"); every other printing
	 * says "by", which is why the alternative went unnoticed.
	 */
	static final Pattern FA_DAMAGE_MODIFIER = Pattern.compile(
		"(?i)^(?:During\\s+(?<turnpre>your\\s+opponent's|your)\\s+turn,\\s+)?" +
		"If\\s+(?<card>.+?)\\s+(?:is\\s+dealt|receives)\\s+(?:(?<threshold>\\d+)\\s+damage\\s+or\\s+(?<threshcmp>more|less)|damage)" +
		"(?<sourceclause>" +
			// Must precede the bare "by a Forward" branch, which covers a Forward's battle damage and
			// its abilities' alike (DamageResolver.dealtByForward). This one names the source of an
			// *ability's* damage (Gawain 7-107R), and applies to nothing else.
			"\\s+(?:by|from)\\s+a\\s+Forward(?:'s|s')\\s+abilit(?:y|ies)" +
			"|\\s+(?:by|from)\\s+a\\s+Forward" +
			// Ahead of the Summon and ability branches, which would otherwise never see it —
			// they are the narrower readings and "Character" names the source, not the effect.
			"|\\s+(?:by|from)\\s+a\\s+Character" +
			// "by a Dark card" — Ozma 5-124H, the one printing that names the source's ELEMENT
			// rather than the kind of effect. Every other arm here answers "what sort of thing
			// dealt this", and the answer decides which routes are in scope; this one answers
			// "what colour was it", which leaves every route in scope, battle damage included.
			// Its own group so the reader does not have to re-parse the clause it matched.
			"|\\s+(?:by|from)\\s+an?\\s+(?<srcelement>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
			"\\s+card" +
			// Its complement, "by Elements other than Ice" (30-094R Midgardsormr): every route again,
			// and the question is whether the dealer is of some Element besides the one named.
			"|\\s+(?:by|from)\\s+Elements?\\s+other\\s+than\\s+" +
			"(?<srcnotelement>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
			"|\\s+other\\s+than\\s+battle\\s+damage" +
			"|\\s+(?:by|from)\\s+(?:your\\s+opponent's\\s+)?(?:a\\s+)?Summons?(?:\\s+or\\s+(?:an?\\s+)?abilit(?:y|ies))?" +
			// Must precede the bare ability branch below, which stops at "abilities" and would
			// leave "other than special abilities" stranded against the comma this pattern
			// requires next — the whole sentence then fails to match rather than matching wrong.
			// Ghis 2-126R is the only printing that draws the line between the two kinds.
			"|\\s+(?:by|from)\\s+(?:your\\s+opponent's\\s+)?(?:an?\\s+)?abilit(?:y|ies)\\s+" +
			"other\\s+than\\s+special\\s+abilit(?:y|ies)" +
			"|\\s+(?:by|from)\\s+(?:your\\s+opponent's\\s+)?(?:a\\s+Summon\\s+or\\s+)?(?:an?\\s+)?abilit(?:y|ies)" +
			// The subject's own power, named either by pronoun or by repeating the card's name
			// (The Fiend 20-114L, Ifrit (XVI) 26-003R). Comma-free so the possessive branch cannot
			// reach past the clause into the effect half of the sentence.
			"|\\s+less\\s+than\\s+(?:his|her|its|[^,]+?'s)\\s+power" +
		")?" +
		// The window the shield is open in, when the printing states one at the far end of the
		// sentence instead of at the front (Cagnazzo 3-130R). Its own group rather than an arm of
		// the source clause above: that chain reads what *dealt* the damage, and its catch-all
		// would take a turn phrase for an ability source and answer the wrong question.
		"(?:\\s+during\\s+(?<turnpost>your\\s+opponent's|your)\\s+turn)?" +
		"\\s*,\\s+" +
		// Optional cost the replacement pays for itself: "remove 1 Barrier Counter from Number 24 and
		// the damage becomes 0 instead." (Number 24 20-036H, via its own self-named counter grant).
		// The removal is part of the replacement, not a separate effect — it happens only on the
		// resolutions this modifier actually claims, which is what makes one counter buy one shield.
		"(?:remove\\s+(?<rmcount>\\d+)\\s+(?<rmcounter>.+?)\\s+Counters?\\s+from\\s+(?<rmfrom>.+?)\\s+and\\s+)?" +
		// The halving arm precedes the numeric reduction it shares a prefix with, so "by half" is not
		// offered to a branch that can only read digits.
		"(?:(?<half>reduce\\s+the\\s+damage\\s+by\\s+half)|reduce\\s+the\\s+damage\\s+by\\s+(?<reduceby>\\d+)|the\\s+damage\\s+becomes\\s+(?<setsto>\\d+)|the\\s+damage\\s+increases\\s+by\\s+(?<increaseby>\\d+)|(?<double>double\\s+the\\s+damage))" +
		// A trailing parenthetical restating the rounding rule ("numbers are rounded up to units of
		// 1000" — Rosso 2-024R). Text, not a term: the rounding it describes is what the half arm
		// already does, so it is matched and discarded rather than captured.
		"\\s+instead(?:\\s*\\([^)]*\\))?[.!]?$"
	);

	/**
	 * "Auto-abilities, action abilities and special abilities of your Job [X] cannot be
	 * cancelled." — Yoran-Oran 29-075H.
	 *
	 * <p>The three kinds it lists are every kind of ability there is, so what the sentence
	 * actually draws is the line between abilities and Summons: a Summon its controller casts is
	 * not protected however the Job filter reads. Read per cancellation attempt by
	 * {@code MainWindow.stackEntryProtectedFromCancel}, off the entry's controller's field,
	 * because "your" in a card's own text is its controller.
	 * Group: {@code job}.
	 */
	static final Pattern FA_JOB_ABILITIES_CANNOT_BE_CANCELLED = Pattern.compile(
		"(?i)^Auto-abilities,\\s+action\\s+abilities\\s+and\\s+special\\s+abilities\\s+of\\s+your\\s+" +
		"Job\\s+(?<job>.+?)\\s+cannot\\s+be\\s+cancelled[.!]?$"
	);

	/**
	 * Outgoing damage doubler on the dealing card:
	 * "If [card] deals damage to a Forward or your opponent, double the damage instead."
	 * Checked against the DEALING card's field abilities (combat via {@code fieldAbilityCombatOutgoingMult},
	 * ability via {@code modifyIncomingDamage}/{@code dealDamageToOpponent}).
	 *
	 * <p>"a player" is Ardyn 28-002R's wording and is the widest of the three: his other ability
	 * damages whichever player failed to pay it, so the doubler is written to cover either side
	 * rather than the opponent alone. Readers that ask about damage to a player therefore test for
	 * "opponent" <em>or</em> "player" — matching on "opponent" alone silently dropped this printing.
	 * Groups: {@code card}, {@code target} (contains "Forward", "opponent" and/or "player"), and
	 * {@code telem} — the Element the damaged Forward must have, or {@code null} for any Forward.
	 *
	 * <p>{@code telem} sits <em>inside</em> {@code target} on purpose, so every reader that asks
	 * {@code target.contains("forward")} keeps answering as it did. Only the two readers that can
	 * double damage to a Forward — {@code DamageResolver.modifyIncomingDamage} and
	 * {@code MainWindow.fieldAbilityCombatOutgoingMult} — have to test it. The two that ask about
	 * damage to a <em>player</em> never see it, because an element-qualified clause names no player.
	 * <b>A reader that doubles to a Forward and ignores {@code telem} doubles against every
	 * Element</b>, which is strictly stronger than any card that prints this.
	 */
	static final Pattern FA_OUTGOING_DAMAGE_DOUBLER = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+deals\\s+damage\\s+to\\s+" +
		// Both orders of the two-target wording. Every printing but one says "a Forward or your
		// opponent"; Snovlinka 27-112H grants itself the same clause with the halves the other way
		// round. The reversed arm is listed ahead of the bare "your opponent" so the longer read
		// is tried first — every reader tests this group with contains(), so an arm naming both
		// answers to the Forward question and the opponent question alike.
		//
		// The optional Element belongs to 17-133S Scarmiglione, who names one on entering the
		// field and is granted this clause with it spelled in. No printing states an Element here
		// and also names a player, so the qualified arm carries no "or your opponent" tail.
		// "an" for the two Elements that need it — the clause is generated from the printed
		// template when the Element is named, and it is logged to the player as granted text.
		"(?<target>an?\\s+(?:(?<telem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
		"Forward(?:\\s+or\\s+your\\s+opponent)?" +
		"|your\\s+opponent\\s+or\\s+a\\s+Forward|your\\s+opponent|a\\s+player)" +
		// "instead" is optional: every printing of this doubler carries it except the one Terra
		// 1-047R grants itself ("… double the damage"), which is the only corpus text of this
		// shape without it. Requiring it left that grant matching nothing at all.
		",\\s+double\\s+the\\s+damage(?:\\s+instead)?\\.?$"
	);

	/**
	 * Outgoing damage replacement on the dealing card:
	 * "If [card] deals damage to your opponent, the damage becomes N instead."
	 * Printed on Ba'Gamnan 2-088C ({@code N} = 0) and granted until end of turn by Ramada 17-125R,
	 * Cecil 15-073H and Fang 19-131S ({@code N} = 2).
	 *
	 * <p>A replacement, not a multiplier — the result is exactly {@code amount}, so it overrides
	 * {@link #FA_OUTGOING_DAMAGE_DOUBLER} rather than stacking with it, and {@code N} = 0 means the
	 * card deals no damage to the opponent at all.
	 *
	 * <p>The qualified printings must not be treated as this unconditional form — they carry extra
	 * conditions it would silently drop. Lightning 26-098L ("If Lightning <em>forming a party</em>
	 * deals damage…") reaches the pattern all the same: {@code card} is lazy but unrestricted, so it
	 * absorbs the qualifier and the match succeeds with {@code card = "Lightning forming a party"}.
	 * What excludes an unread qualifier is the caller comparing {@code card} against the carrier's
	 * own name — every reader of this pattern must make that check, not assume the anchors did it.
	 * {@link #FA_SUBJECT_FORMING_PARTY} is how a reader that does honour the party qualifier takes
	 * it off first.
	 *
	 * <p>{@code notbyability} is Behemoth 24-084R's "other than by its ability", the one qualifier
	 * read here rather than left to the caller's name check — it narrows <em>which damage</em> the
	 * replacement covers rather than which card, so no name test could catch it. Present, it means
	 * combat damage only; the ability path has to consult
	 * {@link DamageResolver#abilityDamageToOpponentOverride} instead, which drops these.
	 * Groups: {@code card}, {@code notbyability} (optional), {@code amount}.
	 */
	static final Pattern FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+deals\\s+damage\\s+to\\s+your\\s+opponent" +
		"(?<notbyability>\\s+other\\s+than\\s+by\\s+its\\s+ability)?,\\s+" +
		"the\\s+damage\\s+becomes\\s+(?<amount>\\d+)\\s+instead\\.?$"
	);

	/**
	 * "[Name] forming a party" — the party qualifier a damage subject can carry, as Lightning
	 * 26-098L's does. Group {@code name} is the card name underneath it.
	 *
	 * <p>Its own pattern rather than an optional tail on each subject, because the readers that
	 * honour it have to do two things with it: match the name against their carrier, and ask the
	 * board whether a party is declared right now. A reader that does not know it exists still
	 * declines the printing, because the whole phrase fails its name check.
	 */
	static final Pattern FA_SUBJECT_FORMING_PARTY = Pattern.compile(
		"(?i)^(?<name>.+?)\\s+forming\\s+a\\s+party$"
	);

	/**
	 * Outgoing damage boost: "If a Forward is dealt damage by your [Element] Summon,
	 * the damage increases by N instead."
	 * Checked on the CASTER's side field cards (not the target's side).
	 * Groups: {@code element}, {@code amount}.
	 */
	static final Pattern FA_ELEMENT_SUMMON_DAMAGE_BOOST = Pattern.compile(
		"(?i)If\\s+a\\s+Forward\\s+is\\s+dealt\\s+damage\\s+by\\s+your\\s+" +
		"(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Summon,\\s+" +
		"the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead\\.?"
	);

	/**
	 * Outgoing Summon damage boost with no Element qualifier: "If a Forward is dealt damage by your
	 * Summon, the damage increases by N instead." — Terra 9-029C.
	 *
	 * <p>The unfiltered counterpart of {@link #FA_ELEMENT_SUMMON_DAMAGE_BOOST}, and kept as its own
	 * pattern for the same reason {@link #FA_FRIENDLY_FORWARD_BATTLE_DAMAGE_BOOST} is: making the
	 * element group optional there would let it claim this text with a null element, and every
	 * element-scoped card would then boost every Summon.
	 * Group: {@code amount}.
	 */
	static final Pattern FA_FRIENDLY_SUMMON_DAMAGE_BOOST = Pattern.compile(
		"(?i)^If\\s+a\\s+Forward\\s+is\\s+dealt\\s+damage\\s+by\\s+your\\s+Summon,\\s+" +
		"the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * "If a Forward is dealt damage, the damage increases by N instead." (Palom 3-016H): every
	 * Forward on either side, whatever deals the damage. Read from the whole field by
	 * {@link DamageResolver#modifyIncomingDamage}.
	 */
	static final Pattern FA_ANY_FORWARD_DAMAGE_INCREASE = Pattern.compile(
		"(?i)^If\\s+a\\s+Forward\\s+(?:is\\s+dealt|receives)\\s+damage,\\s+" +
		"the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * Outgoing combat damage boost from a friendly Forward to an opposing Forward.
	 * "If a Fire Forward [or a Category SOPFFO Forward] you control deals damage to a Forward, the
	 * damage increases by N instead." — and the Job-filtered spelling of the same sentence,
	 * "If a Job SOLDIER Forward you control deals damage to a Forward…" (Angeal 22-004H).
	 * Checked on the ATTACKER's side field cards (Forwards and Backups).
	 * Groups: {@code element}, {@code category} (optional), {@code job}, {@code amount}.
	 *
	 * <p>The Category arm is Neon 21-011H's, and it is a second way for the <em>same</em> boost to
	 * qualify rather than a second boost: a Fire Category SOPFFO Forward gets +1000 once, not twice.
	 * {@link #elementForwardBoostCovers} is what both readers ask, so neither can double-count it.
	 *
	 * <p>The Job arm is a sibling of the Element one rather than an addition to it — Angeal's
	 * sentence names no Element, so a Job printing must not be readable as an Element printing with a
	 * null filter, which is what would happen if the Element group were simply made optional. That is
	 * the same trap {@link #FA_FRIENDLY_FORWARD_BATTLE_DAMAGE_BOOST} is kept separate to avoid.
	 *
	 * <p>"you control" is printed once, after the last arm, which is why it sits outside the
	 * optional group rather than inside the first.
	 */
	static final Pattern FA_ELEMENT_FORWARD_DAMAGE_BOOST = Pattern.compile(
		"(?i)If\\s+a\\s+" +
		"(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Forward" +
			"(?:\\s+or\\s+a\\s+Category\\s+(?<category>\\S+)\\s+Forward)?" +
		"|Job\\s+(?<job>[^,]+?)\\s+Forward)" +
		"\\s+you\\s+control" +
		"\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward,\\s+the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead\\.?"
	);


	// =========================================================================================
	// Field-ability queries: boosts, arms and damage modifiers
	// =========================================================================================
	/**
	 * Whether {@code dealer} satisfies the filter a {@link #FA_ELEMENT_FORWARD_DAMAGE_BOOST} match
	 * captured — its Element, the Category the optional second arm named, or the Job named by the
	 * arm that carries no Element at all.
	 *
	 * <p>Shared by the combat reader ({@code MainWindow.friendlyElementForwardCombatBoost}) and the
	 * ability reader ({@code DamageResolver.applyCasterSideElementForwardDamageBoosts}), so the two
	 * cannot come to different answers about the same printing.
	 *
	 * <p>Every group is null-checked before it is consulted: the Job arm leaves {@code element}
	 * absent, so the Element test can no longer assume a value the way it could when that group was
	 * mandatory.
	 */
	static boolean elementForwardBoostCovers(Matcher m, CardData dealer, MainWindow mw) {
		if (dealer == null) return false;
		String element = m.group("element");
		if (element != null && mw.effectiveContainsElement(dealer, element)) return true;
		String category = m.group("category");
		if (category != null && mw.meetsCategoryFilter(dealer, category)) return true;
		String job = m.group("job");
		return job != null && mw.meetsJobFilterEffective(dealer, job.trim());
	}

	/**
	 * Outgoing damage boost worded from the DEALING side, covering an Element Summon, an Element
	 * Character you control, or both: "If [your [Element] Summon or ]a [Element] Character you
	 * control deals damage to a Forward, the damage increases by N instead." — Lehftia 21-020C
	 * (both arms) and Iroha 8-004R / Re-004C (the Character arm alone).
	 *
	 * <p>Distinct from both of the patterns above on the axis each of them fixes.
	 * {@link #FA_ELEMENT_SUMMON_DAMAGE_BOOST} says the same thing about Summons from the receiving
	 * side ("If a Forward is dealt damage by your Fire Summon"), and
	 * {@link #FA_ELEMENT_FORWARD_DAMAGE_BOOST} covers only Forwards where this covers every
	 * Character — a Backup or Monster whose ability deals the damage counts here and not there.
	 *
	 * <p>The Character arm filters on an Element, a Category (Chelinka 7-054L), a Job (Garnet
	 * Bahamut 17-035R) or a Card Name (Rapha 13-082C, Papalymo 5-159S) — four ways of naming which
	 * of your Characters carry the boost, never combined in one printing. The Job and Card Name
	 * spellings drop the word "Character" altogether ("If the Card Name Marach you control deals
	 * damage…"), which is why those branches end at "you control" rather than at a type token — and
	 * why the Job branch has to refuse a job that ends in one, or it would also claim the
	 * Forward-scoped printings {@link #FA_ELEMENT_FORWARD_DAMAGE_BOOST} owns.
	 *
	 * <p>The two halves are read separately by the caller: {@code summonelement} gates the Summon
	 * damage path, the Character filter the combat and ability paths, and either half may be absent.
	 * Readers ask {@link #characterArmCovers} rather than picking a group, so a printing that filters
	 * by Category cannot be silently read as one that filters by nothing.
	 * Groups: {@code summonelement} (optional), {@code element} / {@code element2} (optional, see
	 * {@link #characterArmElement}), {@code category} (optional), {@code cardname} (optional),
	 * {@code abilityof} (present when the Character arm covers only its abilities, not its combat
	 * damage), {@code amount}.
	 */
	static final Pattern FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST = Pattern.compile(
		"(?i)^If\\s+" +
		// Both halves of this arm may drop their Element, and Ifrit, Lord of the Inferno 14-006R
		// drops both: "If your Summon or an ability of a Character you control …" boosts every
		// Summon its controller casts and every ability their Characters use. summonarm is what
		// tells a reader the Summon half is present at all, now that its Element no longer does.
		"(?:your\\s+(?:(?<summonelement>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?<summonarm>Summon)" +
		"(?:\\s+or\\s+(?<abilityof>an?\\s+ability\\s+of\\s+)?an?\\s+" +
		"(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?<anycharacter>Character)\\s+you\\s+control)?" +
		"|(?:an?|the)\\s+(?:" +
			"(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Character" +
			"|Category\\s+(?<category>\\S+)\\s+Character" +
			// The Job arm names no card type at all (Garnet Bahamut 17-035R, "a Job Winged Chaos you
			// control"), so it must refuse a job that ends in one. Without the lookbehinds the lazy
			// group swallows the type token and this pattern also claims Angeal 22-004H's "a Job
			// SOLDIER Forward you control" — which FA_ELEMENT_FORWARD_DAMAGE_BOOST already claims,
			// and both readers add every match they find, so the boost would apply twice.
			"|Job\\s+(?<job>[^,]+?)(?<!Forward)(?<!Backup)(?<!Monster)(?<!Character)" +
			// Comma-free, so the lazy name cannot reach past the subject into the effect half.
			"|Card\\s+Name\\s+(?<cardname>[^,]+?)" +
		")\\s+you\\s+control)" +
		"\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward,\\s+" +
		// Papalymo 5-159S prints the imperative wording of the same boost; every other printing in
		// the corpus uses the declarative one.
		"(?:the\\s+damage\\s+increases\\s+by|increase\\s+the\\s+damage\\s+by)\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * The Element named by {@link #FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST}'s Character arm,
	 * whichever branch matched it, or {@code null} when the text has only the Summon arm. The
	 * alternation puts that arm in two different groups depending on whether the Summon arm
	 * preceded it, so every reader goes through here rather than picking a group and hoping.
	 */
	static String characterArmElement(Matcher m) {
		return m.group("element") != null ? m.group("element") : m.group("element2");
	}

	/**
	 * Whether {@code dealer} satisfies the Character arm of a
	 * {@link #FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST} match — its Element, its Category or its
	 * Card Name, whichever the printing named.
	 *
	 * <p>The counterpart of {@link #elementForwardBoostCovers} for the wider pattern, and shared by
	 * the same two readers ({@code MainWindow.friendlyElementForwardCombatBoost} and
	 * {@code DamageResolver.applyCasterSideElementForwardDamageBoosts}) for the same reason: the
	 * combat and ability paths must agree about which cards a printing covers.
	 *
	 * <p>Returns false when the match carries only the Summon arm — every filter group is absent
	 * there, and a Summon is not a Character. That is what stops the Summon-only printings from
	 * boosting every Character on the field.
	 */
	static boolean characterArmCovers(Matcher m, CardData dealer, MainWindow mw) {
		if (dealer == null) return false;
		String element = characterArmElement(m);
		if (element != null && mw.effectiveContainsElement(dealer, element)) return true;
		String category = m.group("category");
		if (category != null && mw.meetsCategoryFilter(dealer, category)) return true;
		String job = m.group("job");
		if (job != null && mw.meetsJobFilterEffective(dealer, job.trim())) return true;
		String cardname = m.group("cardname");
		if (cardname != null && CardFilters.meetsCardNameFilter(dealer, cardname.trim())) return true;
		// An unfiltered Character arm — "an ability of a Character you control" (Ifrit, Lord of the
		// Inferno 14-006R) — covers every one of them. Asked last, and off the arm's own group
		// rather than off the absence of filters: a Summon-only printing has no filters either, and
		// must not be read as covering every Character on the field.
		return m.group("anycharacter") != null && element == null
				&& category == null && job == null && cardname == null;
	}

	/**
	 * How a {@link #FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST} match names the Characters it
	 * covers, for the log line the damage paths write. Descriptive only — {@link #characterArmCovers}
	 * is what decides whether the boost applies.
	 */
	static String characterArmLabel(Matcher m) {
		String element = characterArmElement(m);
		if (element != null) return element + " Character";
		if (m.group("category") != null) return "Category " + m.group("category") + " Character";
		if (m.group("job") != null) return "Job " + m.group("job").trim();
		if (m.group("cardname") != null) return "Card Name " + m.group("cardname").trim();
		return "Character";
	}

	/**
	 * Field-wide incoming-damage modifier: "If a(n) [Category X | Job Y | Element] Forward
	 * [of cost N or less/more] [other than Z] you control [other than Z] is dealt damage
	 * [less than its power | by a Backup | by [your opponent's] Summons/abilities],
	 * [reduce the damage by N | the damage becomes N] instead."
	 *
	 * <p>The element qualifier is matched against the damaged Forward's effective elements, so a
	 * Multi-Element Forward satisfies every clause naming one of its elements — Yuzuki 13-125R
	 * protects Fire and Water Forwards separately and is itself Water/Fire.
	 * Groups: {@code category}, {@code job} / {@code job2} (see {@link #fieldDamageModifierJob}),
	 * {@code cardname}, {@code element}, {@code cost}, {@code costcmp},
	 * {@code except1} (before "you control"), {@code except2} (after "you control"),
	 * {@code sourceclause}, {@code reduceby}, {@code setsto}.
	 * A printing that names two subjects (21-106H Jed) is read one subject at a time
	 * ({@link CardData#fieldDamageAlternatives}).
	 */
	static final Pattern FA_FIELD_DAMAGE_MODIFIER = Pattern.compile(
		"(?i)^If\\s+an?\\s+" +
		"(?:" +
			"(?:Category\\s+(?<category>\\S+)\\s+" +
				"|Job\\s+(?<job>.+?)\\s+(?=Forward)" +
				"|Card\\s+Name\\s+(?<cardname>.+?)\\s+(?=Forward)" +
				"|(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
			"Forward(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<costcmp>less|more))?" +
			// The type-less Job spelling (Amber Bahamut 17-036R, "a Job Winged Chaos you control"),
			// which names no card type at all. Refuses a job ending in one so it cannot claim the
			// arm above by swallowing its "Forward" token — the same guard, and for the same reason,
			// as the Job arm of FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.
			"|Job\\s+(?<job2>[^,]+?)(?<!Forward)(?<!Backup)(?<!Monster)(?<!Character)" +
		")" +
		"(?:\\s+other\\s+than\\s+(?<except1>.+?))?" +
		"\\s+you\\s+control" +
		"(?:\\s+other\\s+than\\s+(?<except2>.+?))?" +
		"\\s+is\\s+dealt\\s+damage" +
		"(?<sourceclause>" +
			"\\s+less\\s+than\\s+its\\s+power" +
			"|\\s+by\\s+a\\s+Backup" +
			// Read as the same clause on FA_DAMAGE_MODIFIER is, battle or ability (Amber Bahamut
			// 17-036R). Must follow the Backup branch and precede nothing that starts "by a" —
			// the two name different sources and neither is a prefix of the other.
			"|\\s+by\\s+a\\s+Forward" +
			"|\\s+by\\s+(?:your\\s+opponent's\\s+)?(?:a\\s+)?Summons?(?:\\s+or\\s+(?:an?\\s+)?abilit(?:y|ies))?" +
			"|\\s+by\\s+(?:your\\s+opponent's\\s+)?(?:a\\s+Summon\\s+or\\s+)?(?:an?\\s+)?abilit(?:y|ies)" +
		")?" +
		"\\s*,\\s+" +
		"(?:reduce\\s+the\\s+damage\\s+by\\s+(?<reduceby>\\d+)|the\\s+damage\\s+becomes\\s+(?<setsto>\\d+))" +
		"\\s+instead\\.?$"
	);

	/**
	 * The Job a {@link #FA_FIELD_DAMAGE_MODIFIER} match filters on, whichever of its two arms
	 * carried it, or {@code null} when the printing names no Job.
	 *
	 * <p>The arm that names a card type puts it in {@code job} and the type-less one in
	 * {@code job2}, so every reader goes through here rather than picking a group and hoping —
	 * exactly as {@link #characterArmElement} exists for the boost pattern.
	 */
	static String fieldDamageModifierJob(Matcher m) {
		return m.group("job") != null ? m.group("job") : m.group("job2");
	}

	/**
	 * The imperative spelling of a {@link #FA_FIELD_DAMAGE_MODIFIER} reduction: "Reduce the damage
	 * dealt to the [Category X | Job Y | Element] [Forwards | Characters] you control by N." —
	 * Warrior of Light 2-145L.
	 *
	 * <p>Same effect, different sentence: that one states a condition ("If a … is dealt damage")
	 * and then an outcome, this one states the outcome directly. Kept separate rather than bolted
	 * onto that pattern as another alternative, because the two put their filter, their amount and
	 * their target-type token in different places and merging them would produce a regex neither
	 * printing could be read out of.
	 *
	 * <p>Unqualified by damage source: it reduces combat, ability and Summon damage alike, which is
	 * the difference from the {@code sourceclause} arms of its sibling.
	 * Groups: {@code category}, {@code job}, {@code element}, {@code types}, {@code amount}.
	 */
	static final Pattern FA_REDUCE_DAMAGE_TO_FILTER = Pattern.compile(
		"(?i)^Reduce\\s+the\\s+damage\\s+dealt\\s+to\\s+the\\s+" +
		"(?:Category\\s+(?<category>\\S+)\\s+" +
			"|Job\\s+(?<job>.+?)\\s+(?=Forwards?\\b|Characters?\\b|you\\s+control)" +
			"|(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
		"(?<types>Forwards?|Characters?)?\\s*" +
		"you\\s+control\\s+by\\s+(?<amount>\\d+)[.!]?$"
	);

	/**
	 * Field-wide exact-amount damage nullification:
	 * "If a Forward you control receives N damage, the damage becomes 0 instead."
	 * Group: {@code amount} — the exact damage value to intercept.
	 */
	static final Pattern FA_FIELD_DAMAGE_EXACT_NULLIFY = Pattern.compile(
		"(?i)^If\\s+a\\s+Forward\\s+you\\s+control\\s+receives\\s+(?<amount>\\d+)\\s+damage,?\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?$"
	);

	/**
	 * Party-forming damage protection: "If a Forward forming a party with [CardName] is dealt damage,
	 * the damage becomes 0 instead."
	 * Group: {@code source} — the card name whose party membership triggers the protection.
	 */
	static final Pattern FA_PARTY_DAMAGE_PROTECTION = Pattern.compile(
		"(?i)^If\\s+a\\s+Forward\\s+forming\\s+a\\s+party\\s+with\\s+(?<source>.+?)\\s+is\\s+dealt\\s+damage,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?$"
	);

	/**
	 * The reduction twin of {@link #FA_PARTY_DAMAGE_PROTECTION}, covering the carrier as well as
	 * its party: "If [card] or a Forward forming a party with [card] receives damage, the damage
	 * decreases by N instead." — White Mage 3-136C.
	 *
	 * <p>Two things separate it from that sibling. It reduces rather than replacing with 0, so it
	 * cannot ride the nullification path; and its first arm is unconditional — the carrier is
	 * protected whether or not it is in a party, while the second arm needs one. Both name captures
	 * are checked against the carrier by the caller, exactly as the neighbouring patterns require.
	 * Moogle Knight 8-086C prints the second arm alone, and protects only its party.
	 * Groups: {@code card} (null when only the party is named), {@code partner}, {@code amount}.
	 */
	static final Pattern FA_SELF_OR_PARTY_DAMAGE_REDUCTION = Pattern.compile(
		"(?i)^If\\s+(?:(?<card>.+?)\\s+or\\s+)?a\\s+Forward\\s+forming\\s+a\\s+party\\s+with\\s+(?<partner>.+?)\\s+" +
		"(?:receives|is\\s+dealt)\\s+damage,\\s+" +
		"(?:the\\s+damage\\s+decreases\\s+by|reduce\\s+the\\s+damage\\s+by)\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * The self-conditioned twin of {@link #FA_PARTY_DAMAGE_PROTECTION}: "If [card] forms a party,
	 * the damage dealt to [whom] becomes 0 instead." Chocobo 5-060C and Paladin 12-102C name
	 * themselves as the protected card; Chelinka 20-049R names the whole party instead.
	 *
	 * <p>The difference from its sibling is which side of the party the condition sits on. That one
	 * is printed on the protector and asks whether the <em>damaged</em> Forward is partied with it;
	 * this one asks whether the <em>printing</em> card is in a party at all, and then protects either
	 * itself or everyone alongside it.
	 *
	 * <p>Group {@code card} is the Forward whose party membership is the condition, checked against
	 * the carrier by the caller. {@code wholeparty} is present only for the Chelinka wording and is
	 * matched first, so the lazy {@code target} group cannot claim it; exactly one of the two is
	 * non-null on any match.
	 */
	static final Pattern FA_PARTY_SELF_DAMAGE_NULLIFY = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+forms\\s+a\\s+party,\\s+the\\s+damage\\s+dealt\\s+to\\s+" +
		"(?:(?<wholeparty>the\\s+Forwards?\\s+forming\\s+this\\s+party)|(?<target>.+?))" +
		"\\s+becomes\\s+0\\s+instead[.!]?$"
	);

	/**
	 * Field ability: "The power of Forwards opponent controls cannot be increased by Summons or abilities."
	 * Placed on any field card; suppresses positive power boosts to the opposing player's Forwards
	 * regardless of who is applying the boost.
	 */
	static final Pattern FA_OPP_FORWARD_POWER_BOOST_SUPPRESSED = Pattern.compile(
		"(?i)The\\s+power\\s+of\\s+Forwards?\\s+(?:your\\s+)?opponent\\s+controls?\\s+cannot\\s+be\\s+increased\\s+by\\s+Summons?\\s+or\\s+abilit(?:y|ies)[.!]?"
	);

	/**
	 * Field ability: "The power of Forwards opponent controls cannot be increased by your opponent's Summons or abilities."
	 * Like FA_OPP_FORWARD_POWER_BOOST_SUPPRESSED but only blocks the forward-controller's OWN boosts;
	 * the field card's controller may still increase those Forwards' power.
	 */
	static final Pattern FA_OPP_FORWARD_SELF_BOOST_SUPPRESSED = Pattern.compile(
		"(?i)The\\s+power\\s+of\\s+Forwards?\\s+(?:your\\s+)?opponent\\s+controls?\\s+cannot\\s+be\\s+increased\\s+by\\s+your\\s+opponent(?:'s|s')\\s+Summons?\\s+or\\s+abilit(?:y|ies)[.!]?"
	);

	/**
	 * Field ability: "The power of Forwards cannot be increased by Summons or abilities." —
	 * Meltigemini 8-128R.
	 *
	 * <p>The unscoped twin of {@link #FA_OPP_FORWARD_POWER_BOOST_SUPPRESSED}: naming no controller,
	 * it binds every Forward on the table, its own controller's included. The two cannot collide —
	 * this one requires "Forwards" to be followed straight by "cannot", where that one requires the
	 * controller clause in between.
	 */
	static final Pattern FA_ALL_FORWARD_POWER_BOOST_SUPPRESSED = Pattern.compile(
		"(?i)^The\\s+power\\s+of\\s+Forwards?\\s+cannot\\s+be\\s+increased\\s+by\\s+Summons?\\s+or\\s+abilit(?:y|ies)[.!]?$"
	);


	// =========================================================================================
	// Field-ability queries: suppressions, cast permissions and locks
	// =========================================================================================
	/** Returns true if {@code card} has the opponent-Forward-power-boost-suppression field ability. */
	static boolean hasOppForwardPowerBoostSuppression(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_OPP_FORWARD_POWER_BOOST_SUPPRESSED.matcher(fa.effectText()).find()) return true;
		return false;
	}

	/** Returns true if {@code card} has the both-sides power-boost-suppression field ability. */
	static boolean hasAllForwardPowerBoostSuppression(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_ALL_FORWARD_POWER_BOOST_SUPPRESSED.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	/** Returns true if {@code card} has the self-only power-boost-suppression field ability. */
	static boolean hasOppForwardSelfBoostSuppression(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_OPP_FORWARD_SELF_BOOST_SUPPRESSED.matcher(fa.effectText()).find()) return true;
		return false;
	}

	/**
	 * Field ability: "Opposing Forwards entering the field will not trigger any auto-abilities ..."
	 * Suppresses both the entering Forward's own ETF abilities and the opponent's same-side ETF watchers.
	 * The controller's own "when an opposing Forward enters" abilities are NOT suppressed.
	 */
	static final Pattern FA_OPP_FORWARD_ETF_SUPPRESSED = Pattern.compile(
		"(?i)Opposing\\s+Forwards?\\s+entering\\s+the\\s+field\\s+will\\s+not\\s+trigger\\s+any\\s+auto.?abilities"
	);

	/** "You can cast Forwards from your Break Zone." — passive field ability. */
	static final Pattern FA_CAST_FORWARDS_FROM_BZ = Pattern.compile(
		"(?i)^You\\s+can\\s+cast\\s+Forwards?\\s+from\\s+your\\s+Break\\s+Zone[.!]?$"
	);

	static boolean hasCastForwardsFromBz(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_CAST_FORWARDS_FROM_BZ.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	/**
	 * "If your opponent discards any number of cards due to your Summons or abilities, your opponent
	 * randomly discards that number of cards instead." — 30-034L Locke. A replacement on which cards
	 * go, not on how many: read by GameContextImpl at every route that has the opponent discard,
	 * whoever would have chosen the cards.
	 */
	static final Pattern FA_OPP_DISCARDS_RANDOMLY_INSTEAD = Pattern.compile(
		"(?i)^If\\s+your\\s+opponent\\s+discards\\s+any\\s+number\\s+of\\s+cards\\s+due\\s+to\\s+your\\s+" +
		"Summons\\s+or\\s+abilities,\\s+your\\s+opponent\\s+randomly\\s+discards\\s+that\\s+number\\s+of\\s+" +
		"cards\\s+instead[.!]?$"
	);

	static boolean hasOppDiscardsRandomlyInstead(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_OPP_DISCARDS_RANDOMLY_INSTEAD.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	/**
	 * "[Once per turn, ]you can cast [what] removed by [CardName]'s abilities at any time you could
	 * normally cast [it|them]." — Setzer 21-031H (any card, once a turn) and Rinoa 21-038R (Summons,
	 * as often as she likes).
	 *
	 * <p>Names the removing card rather than a zone: what it opens is the pile that card's own
	 * abilities have removed from the game, which {@code MainWindow.cardsRemovedBySource} already
	 * records for the counting printings. "At any time you could normally cast it" is ordinary
	 * casting timing, so the permission needs no clause of its own — it is the absence of "this
	 * turn" that makes the registration a standing one.
	 * Groups: {@code once} (present iff the printing limits itself), {@code what}, {@code card}.
	 */
	static final Pattern FA_CAST_REMOVED_BY_SELF = Pattern.compile(
		"(?i)^(?<once>Once\\s+per\\s+turn,\\s+)?you\\s+can\\s+cast\\s+" +
		"(?:an?\\s+(?<what1>card|Forward|Backup|Monster|Character|Summon)" +
		"|(?<what2>cards|Forwards|Backups|Monsters|Characters|Summons))\\s+removed\\s+by\\s+" +
		"(?<card>.+?)(?:'s|s')\\s+abilit(?:y|ies)\\s+at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+" +
		"cast\\s+(?:it|them)[.!]?$"
	);

	/**
	 * A card's standing permission to cast what its own abilities have removed from the game.
	 *
	 * <p>One record for every printing of the shape rather than a mechanism per card: the two in
	 * the corpus differ only in what they open and whether they cap it, and both are read by the
	 * one board sweep in {@code MainWindow.syncRfgRemovedPlayables}.
	 *
	 * @param cardType   the type filter, in the singular form {@link CardFilters#matchesDiscardType}
	 *                   takes; {@code "card"} for a printing that names no type
	 * @param oncePerTurn whether the printing caps its controller at one such cast per turn
	 */
	record CastRemovedPermission(String cardType, boolean oncePerTurn) {
		/** Whether this permission opens {@code card}. */
		boolean admits(CardData card) {
			return CardFilters.matchesDiscardType(card, cardType);
		}
	}

	/**
	 * The permission {@code card} prints over the cards its own abilities removed, or {@code null}
	 * when it prints none. Name-checked against its carrier, because the sentence names the card
	 * whose removals it opens and a card's own name in its own text means that card.
	 */
	static CastRemovedPermission castRemovedPermission(CardData card) {
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = FA_CAST_REMOVED_BY_SELF.matcher(fa.effectText().trim());
			if (!m.matches() || !m.group("card").trim().equalsIgnoreCase(card.name())) continue;
			String what = m.group("what1") != null ? m.group("what1") : m.group("what2");
			return new CastRemovedPermission(what.replaceAll("(?i)s$", ""), m.group("once") != null);
		}
		return null;
	}

	/**
	 * "You can cast [CardName] from your Break Zone." — a self-referential break-zone ability
	 * (e.g. Zenos) that lets the card cast itself while it sits in its owner's Break Zone.
	 * Distinct from {@link #FA_CAST_FORWARDS_FROM_BZ} by the name-vs-self check in
	 * {@link #canCastSelfFromBz}. Groups: {@code name}, and {@code cond} — 30-088R Garnet's "If you
	 * control a Card Name Zidane Forward, …" gate, absent for Zenos.
	 */
	static final Pattern FA_CAST_SELF_FROM_BZ = Pattern.compile(
		"(?i)^(?:If\\s+you\\s+control\\s+(?<cond>[^,]+),\\s+)?" +
		"You\\s+can\\s+cast\\s+(?<name>.+?)\\s+from\\s+your\\s+Break\\s+Zone[.!]?$"
	);

	/**
	 * Returns {@code true} if {@code card} has "You can cast [its own name] from your Break Zone.",
	 * gated or not. A gate that does not read is no permission at all: the card would otherwise be
	 * castable from the Break Zone whether or not the gate held.
	 */
	static boolean canCastSelfFromBz(CardData card) {
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = FA_CAST_SELF_FROM_BZ.matcher(fa.effectText().trim());
			if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(card.name())) continue;
			if (m.group("cond") == null || CardData.parseControlCondition(m.group("cond").trim()) != null) return true;
		}
		return false;
	}

	/**
	 * The gate on {@code card}'s "You can cast [Self] from your Break Zone" — 30-088R Garnet's
	 * "a Card Name Zidane Forward" — or {@code null} when it prints none.
	 */
	static ControlCondition selfCastFromBzCondition(CardData card) {
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = FA_CAST_SELF_FROM_BZ.matcher(fa.effectText().trim());
			if (m.matches() && m.group("name").trim().equalsIgnoreCase(card.name()) && m.group("cond") != null)
				return CardData.parseControlCondition(m.group("cond").trim());
		}
		return null;
	}

	/** "You can only cast up to 2 cards per turn." — limits the controlling player. */
	static final Pattern FA_SELF_CAST_LIMIT = Pattern.compile(
		"(?i)^You\\s+can\\s+only\\s+cast\\s+up\\s+to\\s+2\\s+cards?\\s+per\\s+turn[.!]?$"
	);

	/** "Each player can only cast up to 2 cards per turn." — limits both players. */
	static final Pattern FA_BOTH_CAST_LIMIT = Pattern.compile(
		"(?i)^Each\\s+player\\s+can\\s+only\\s+cast\\s+up\\s+to\\s+2\\s+cards?\\s+per\\s+turn[.!]?$"
	);

	static boolean hasSelfCastLimit(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_SELF_CAST_LIMIT.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	static boolean hasBothCastLimit(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_BOTH_CAST_LIMIT.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	/**
	 * "[Self] does not activate during your Active Phase." — the standing self-lock printed by
	 * Larkeicus 13-014R, Broden 25-098R, Alys the Ensorceled 17-118R, Ryid 5-023C, Unei 5-027R and
	 * Ghido 3-131H, who writes "the Active Phase" where the rest write "your".
	 *
	 * <p>A passive read off the card, not an instruction: nothing resolves it, {@code MainWindow
	 * .blockedFromActivating} asks it of every card the Active Phase walks. That makes it the
	 * permanent member of the family whose other two are held elsewhere — the warden-held lock in
	 * {@code MainWindow.nonActivatingWhileWardenOnField}, laid on a card a choice picked, and the
	 * one-shot {@code skipNextActivePhase}, spent by the phase it is charged for.
	 *
	 * <p>It gates the Active Phase only. Four of the six print an activate of their own — Ghido's
	 * 《Water》, Ryid's break-zone trigger — and those still turn the card back over.
	 *
	 * <p>Anchored end to end and name-checked against the carrier by {@link #hasSelfNeverActivates},
	 * which is what keeps the three apart: "your <em>next</em> Active Phase" fails the alternation,
	 * and both "As long as …" wordings — Vincent 16-024H's lock on someone else's card and Reeve
	 * 16-104R's lock on his own, held while a borrowed Forward stands — leave their prefix in
	 * {@code name} and fail the name check. Reeve is a real effect this does not implement; failing
	 * closed leaves him visibly unread rather than silently locked forever.
	 */
	static final Pattern FA_SELF_NEVER_ACTIVATES = Pattern.compile(
		"(?i)^(?<name>.+?)\\s+does\\s+not\\s+activate\\s+during\\s+(?:your|the)\\s+" +
		"Active\\s+Phase[.!]?$"
	);

	/**
	 * "The Forwards [of cost N or more/less] opponent controls won't activate at the controller's Active
	 * Phase." — Vayne 2-026L and his B-022 printing, a standing lock on the other side's Forwards that
	 * {@code MainWindow.blockedFromActivating} reads off the card laying it. Groups {@code cost} and
	 * {@code costcmp} are absent when it holds them all.
	 */
	static final Pattern FA_OPPONENT_FORWARDS_NEVER_ACTIVATE = Pattern.compile(
		"(?i)^The\\s+Forwards(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>more|less))?)?\\s+" +
		"(?:your\\s+)?opponent\\s+controls\\s+(?:won't|(?:will|do)\\s+not)\\s+activate\\s+(?:at|during)\\s+" +
		"(?:the|their)\\s+controller's\\s+Active\\s+Phase[.!]?$"
	);

	/**
	 * "If you don't control any Forwards, [Self] does not activate during your Active Phase." —
	 * Aria (III) 10-108R, the one printing of {@link #FA_SELF_NEVER_ACTIVATES} that names a
	 * condition, and the price her 《Dull》 power pump pays for costing 1.
	 *
	 * <p>Checked ahead of the unconditional pattern, which would otherwise take the whole sentence
	 * with the condition swallowed into {@code name} — where the name check turns it down, so the
	 * order is what makes her readable rather than what keeps her safe.
	 *
	 * <p>"You" is Aria's controller, so the query is asked of that side's Forwards; and it is asked
	 * live, because a Forward breaking mid-phase is exactly when the answer changes.
	 */
	static final Pattern FA_SELF_NEVER_ACTIVATES_WITHOUT_FORWARDS = Pattern.compile(
		"(?i)^If\\s+you\\s+don'?t\\s+control\\s+any\\s+Forwards,\\s+(?<name>.+?)\\s+does\\s+not\\s+" +
		"activate\\s+during\\s+your\\s+Active\\s+Phase[.!]?$"
	);

	/** Returns true if {@code card} prints the unconditional standing "does not activate" lock. */
	static boolean hasSelfNeverActivates(CardData card) {
		return namesSelf(card, FA_SELF_NEVER_ACTIVATES);
	}

	/** Returns true if {@code card} prints Aria (III) 10-108R's Forward-less arm of that lock. */
	static boolean hasSelfNeverActivatesWithoutForwards(CardData card) {
		return namesSelf(card, FA_SELF_NEVER_ACTIVATES_WITHOUT_FORWARDS);
	}

	/**
	 * Whether any of {@code card}'s field abilities matches {@code p} end to end with its
	 * {@code name} group naming {@code card} itself.
	 */
	private static boolean namesSelf(CardData card, Pattern p) {
		if (card == null || card.name() == null) return false;
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = p.matcher(fa.effectText().trim());
			if (m.matches() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
		}
		return false;
	}

	/** "If [Self] leaves the field, remove [Self] from the game instead." — 19-106H Sin, 25-017R Red XIII. */
	private static final Pattern FA_LEAVES_FIELD_RFG_INSTEAD = Pattern.compile(
		"(?i)^If\\s+(?<name>.+?)\\s+leaves\\s+the\\s+field,\\s+remove\\s+(?:it|\\k<name>)\\s+from\\s+the\\s+game\\s+instead[.!]?$"
	);

	/** "If [Self] leaves the field, return [Self] to your hand instead." — 5-147L Eald'narche. */
	private static final Pattern FA_LEAVES_FIELD_TO_HAND_INSTEAD = Pattern.compile(
		"(?i)^If\\s+(?<name>.+?)\\s+leaves\\s+the\\s+field,\\s+return\\s+(?:it|\\k<name>)\\s+to\\s+your\\s+hand\\s+instead[.!]?$"
	);

	/** 4-109H Hildibrand's form of it, for the opponent's Summons and abilities only. */
	private static final Pattern FA_LEAVES_FIELD_BY_OPPONENT_TO_HAND_INSTEAD = Pattern.compile(
		"(?i)^If\\s+(?<name>.+?)\\s+leaves\\s+the\\s+field\\s+due\\s+to\\s+your\\s+opponent's\\s+Summons\\s+or\\s+abilities,\\s+" +
		"return\\s+(?:it|him|her|\\k<name>)\\s+to\\s+your\\s+hand\\s+instead[.!]?(?:\\s*\\(.*\\))?$"
	);

	static boolean hasLeavesFieldRfgInstead(CardData card)    { return namesSelf(card, FA_LEAVES_FIELD_RFG_INSTEAD); }
	static boolean hasLeavesFieldToHandInstead(CardData card) { return namesSelf(card, FA_LEAVES_FIELD_TO_HAND_INSTEAD); }
	static boolean hasLeavesFieldByOpponentToHandInstead(CardData card) {
		return namesSelf(card, FA_LEAVES_FIELD_BY_OPPONENT_TO_HAND_INSTEAD);
	}

	/** "If a card is put into your Break Zone in any situation, remove it from the game instead." */
	static final Pattern FA_BZ_TO_RFG_ANY_SITUATION = Pattern.compile(
		"(?i)^If\\s+a\\s+card\\s+is\\s+put\\s+into\\s+your\\s+Break\\s+Zone\\s+in\\s+any\\s+situation,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?$"
	);

	/** "If a Character is put from the field into the Break Zone, you may remove it from the game instead." */
	static final Pattern FA_CHARACTER_FIELD_TO_BZ_MAY_RFG = Pattern.compile(
		"(?i)^If\\s+a\\s+Character\\s+is\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone,\\s+you\\s+may\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?$"
	);

	/** "If a damaged Forward opponent controls is put from the field into the Break Zone, remove it from the game instead." */
	static final Pattern FA_OPP_DAMAGED_FORWARD_FIELD_TO_BZ_RFG = Pattern.compile(
		"(?i)^If\\s+a\\s+damaged\\s+Forward\\s+opponent\\s+controls?\\s+is\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?$"
	);

	static boolean hasBzToRfgAnySituation(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_BZ_TO_RFG_ANY_SITUATION.matcher(fa.effectText()).find()) return true;
		return false;
	}

	static boolean hasCharacterFieldToBzMayRfg(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_CHARACTER_FIELD_TO_BZ_MAY_RFG.matcher(fa.effectText()).find()) return true;
		return false;
	}

	static boolean hasOppDamagedForwardFieldToBzRfg(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_OPP_DAMAGED_FORWARD_FIELD_TO_BZ_RFG.matcher(fa.effectText()).find()) return true;
		return false;
	}

	/**
	 * "If a Forward damaged by [name] is put from the field into the Break Zone on the same turn,
	 * remove it from the game instead." — Susano, Lord of the Revel 14-011H.
	 *
	 * <p>Unlike {@link #FA_OPP_DAMAGED_FORWARD_FIELD_TO_BZ_RFG}, which asks only whether the
	 * departing Forward carries damage, this one asks <em>who dealt it</em>: the redirect is owed to
	 * the carrier's own damage and to nothing else. That is why it needs
	 * {@code MainWindow.damagedBySourcesThisTurn} behind it rather than a damage count.
	 *
	 * <p>The name capture is checked against the carrier by {@link #hasDamagedBySelfFieldToBzRfg} —
	 * "Susano, Lord of the Revel" contains a comma, so {@code card} is anchored on both sides rather
	 * than stopped at one.
	 */
	static final Pattern FA_DAMAGED_BY_SELF_FIELD_TO_BZ_RFG = Pattern.compile(
		"(?i)^If\\s+(?:a|the)\\s+Forward\\s+damaged\\s+by\\s+(?<card>.+?)\\s+is\\s+put\\s+from\\s+the\\s+field\\s+" +
		"into\\s+the\\s+Break\\s+Zone\\s+(?:on|during)\\s+the\\s+same\\s+turn,\\s+" +
		"remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?$"
	);

	/**
	 * The same replacement written as a sentence inside an auto ability instead of as a field
	 * ability of its own, and scoped to that ability rather than to the card: "If a Forward damaged
	 * by this ability is put into the Break Zone this turn, remove it from the game instead." —
	 * Shantotto 4-083L.
	 *
	 * <p>Honoured as "damaged by this card", which is what {@code damagedBySourcesThisTurn}
	 * records — it keys on the source card, not on which of its abilities dealt the blow. The two
	 * readings differ only for a Shantotto who also deals battle damage in the same turn, where
	 * this is the more generous one. Narrowing it would mean tracking damage per ability, which
	 * nothing else in the corpus asks for.
	 */
	static final Pattern FA_DAMAGED_BY_THIS_ABILITY_TO_BZ_RFG = Pattern.compile(
		"(?i)If\\s+(?:a|the)\\s+Forward\\s+damaged\\s+by\\s+this\\s+ability\\s+is\\s+put\\s+" +
		"(?:from\\s+the\\s+field\\s+)?into\\s+the\\s+Break\\s+Zone\\s+" +
		"(?:this\\s+turn|(?:on|during)\\s+the\\s+same\\s+turn),\\s+" +
		"remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?"
	);

	/**
	 * Whether {@code card} carries the damaged-Forward remove-from-game replacement — as a field
	 * ability naming itself (14-011H Susano, Lord of the Revel), or as a sentence inside an auto
	 * ability saying "this ability" (4-083L Shantotto).
	 *
	 * <p>Both spellings describe one continuous replacement read as the damaged Forward leaves the
	 * field, so both are answered here rather than one of them being resolved as a step of its
	 * ability. Searched rather than matched whole for the auto form: it is one sentence of an
	 * effect whose other sentence is what the ability actually does.
	 */
	static boolean hasDamagedBySelfFieldToBzRfg(CardData card) {
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = FA_DAMAGED_BY_SELF_FIELD_TO_BZ_RFG.matcher(fa.effectText().trim());
			if (m.matches() && m.group("card").trim().equalsIgnoreCase(card.name())) return true;
		}
		for (AutoAbility fa : card.autoAbilities())
			if (FA_DAMAGED_BY_THIS_ABILITY_TO_BZ_RFG.matcher(fa.effectText()).find()) return true;
		return false;
	}

	/**
	 * "During each turn, when an auto-ability triggered from your opponent's Forward is put on the
	 * stack for the first time in that turn, cancel its effect." — Bahamut (XVI) 29-115L.
	 *
	 * <p>Its subject is the Stack rather than the board, so it is read where an auto ability is
	 * pushed ({@code MainWindow.cancelFirstOppForwardAuto}) rather than at resolution: the rule is
	 * about what goes on, not what comes off.
	 *
	 * <p>The trailing period is optional because this printing has none — its text ends mid-clause
	 * with a trailing space, which is how it scrapes.
	 */
	static final Pattern FA_CANCEL_FIRST_OPP_FORWARD_AUTO = Pattern.compile(
		"(?i)^During\\s+each\\s+turn,\\s+when\\s+an\\s+auto-abilit(?:y|ies)\\s+triggered\\s+from\\s+" +
		"your\\s+opponent's\\s+Forwards?\\s+is\\s+put\\s+on\\s+the\\s+stack\\s+for\\s+the\\s+first\\s+time\\s+" +
		"in\\s+that\\s+turn,\\s+cancel\\s+its\\s+effect[.!]?\\s*$"
	);

	/** "If [name] deals damage to a Forward of cost N or more, double the damage instead." */
	static final Pattern FA_DOUBLE_DAMAGE_VS_COST_THRESHOLD =
			Pattern.compile(
				"(?i)If\\s+(?<name>.+?)\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward\\s+of\\s+cost\\s+(?<cost>\\d+)" +
				"\\s+or\\s+more,\\s+double\\s+the\\s+damage\\s+instead[.!]?"
			);

	/** "If [card] deals damage to a Forward of cost N or more, [increase the damage by | the damage increases by] X instead." */
	static final Pattern FA_OUTGOING_FLAT_BOOST_VS_COST = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+more," +
		"\\s+(?:increase\\s+the\\s+damage\\s+by|the\\s+damage\\s+increases\\s+by)\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * Self, unconditional outgoing flat boost vs any Forward:
	 * "If [card] deals damage to a Forward, [increase the damage by | the damage increases by] X instead."
	 * Checked against the DEALING card's own field abilities, matched on the card's name — this is the
	 * self variant, distinct from the "a Fire Forward you control" / "your Summon" grants which name no
	 * specific card ({@link #FA_ELEMENT_FORWARD_DAMAGE_BOOST}, {@link #FA_ELEMENT_SUMMON_DAMAGE_BOOST}).
	 * Applies to both combat and ability damage the source deals to a Forward; may carry a
	 * "Damage N --" threshold. Groups: {@code card}, {@code amount}.
	 */
	static final Pattern FA_OUTGOING_FLAT_BOOST = Pattern.compile(
		"(?i)^If\\s+(?<card>(?!(?:a|an|your|the)\\s)\\S.*?)\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward," +
		"\\s+(?:increase\\s+the\\s+damage\\s+by|the\\s+damage\\s+increases\\s+by)\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/** "If [card] is dealt damage by a Forward of cost N or more, reduce the damage by X instead." */
	static final Pattern FA_INCOMING_REDUCTION_VS_COST = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+a\\s+Forward\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+more," +
		"\\s+reduce\\s+the\\s+damage\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/** "Opponent must block [cardName] if possible." — forces the opponent to declare a blocker when the named card attacks. */
	static final Pattern FA_OPPONENT_MUST_BLOCK = Pattern.compile(
		"(?i)^Opponent\\s+must\\s+block\\s+(?<cardname>.+?)\\s+if\\s+possible[.!]?$"
	);

	/**
	 * The field-wide block compulsion: "The Forwards you control must block if possible."
	 * (General Leo 15-021R), "The Forwards opponent controls must block if possible."
	 * (Jack Garland 24-079L), and "All Forwards must block if possible." (Layle 16-083H). The three
	 * differ only in whose Forwards they name, so one pattern reads all of them.
	 *
	 * <p>Unlike {@link #FA_OPPONENT_MUST_BLOCK} this sits on neither the attacker nor the blocker:
	 * it names a whole side, and every Forward on it is compelled. Since only one Forward can block
	 * a given attack, the effect is that the named side may not decline a block it could make — it
	 * constrains the answer, not which Forward gives it.
	 *
	 * <p>Group {@code scope} is the controller clause, and is absent for the "All Forwards" form.
	 */
	static final Pattern FA_FIELD_FORWARDS_MUST_BLOCK = Pattern.compile(
		"(?i)^(?:The\\s+Forwards?\\s+(?<scope>you\\s+control|(?:your\\s+)?opponent\\s+controls?)" +
		"|All\\s+Forwards?)\\s+must\\s+block\\s+if\\s+possible[.!]?$"
	);

	/**
	 * The attack-side twin of {@link #FA_FIELD_FORWARDS_MUST_BLOCK}: "All Forwards must attack once
	 * per turn if possible." (Layle 16-083H) and "The Forwards opponent controls must attack once
	 * per turn if possible." (Jack Garland 24-079L). "at least once" is accepted as the same thing —
	 * older printings word it that way and mean no different.
	 *
	 * <p>Group {@code scope} is the controller clause, absent for the "All Forwards" form.
	 */
	static final Pattern FA_FIELD_FORWARDS_MUST_ATTACK = Pattern.compile(
		"(?i)^(?:The\\s+Forwards?\\s+(?<scope>you\\s+control|(?:your\\s+)?opponent\\s+controls?)" +
		"|All\\s+Forwards?)\\s+must\\s+attack\\s+(?:at\\s+least\\s+)?once\\s+per\\s+turn\\s+if\\s+possible[.!]?$"
	);

	/**
	 * "[During your opponent's turn, ]the Forwards opponent controls cannot use action abilities."
	 * — Sin 14-045H with the turn clause, Charlotte 27-128S without it.
	 *
	 * <p>Both clauses name the same player, and it is not the carrier's controller: the lock lands
	 * on the opposing player's Forwards. Sin adds that it bites only while that player is the one
	 * taking the turn, which shuts down responses to the carrier's own attacks rather than the
	 * opponent's whole game; Charlotte's holds on every turn, so an opposing Forward's action
	 * ability is dead for as long as she stands.
	 *
	 * <p>Group {@code turngate} is present only for Sin's printing, and
	 * {@link #oppForwardsActionAbilityLock} is what turns it into the window each one means. Left
	 * as one pattern rather than two because the lock and its scoping are identical and only the
	 * window differs — and reading it as a group is what keeps a missing clause from silently
	 * inheriting the other card's timing.
	 *
	 * <p>Action abilities only. Under rule 6-1-1 a Special Ability is its own kind of ability
	 * rather than a form of action ability, so it is not caught here; nor are auto or field
	 * abilities, which nobody "uses".
	 */
	static final Pattern FA_OPP_FORWARDS_CANNOT_USE_ACTION_ABILITIES = Pattern.compile(
		"(?i)^(?<turngate>During\\s+your\\s+opponent.?s\\s+turn,\\s+)?the\\s+Forwards?\\s+" +
		"(?:your\\s+)?opponent\\s+controls?\\s+cannot\\s+use\\s+action\\s+abilit(?:y|ies)[.!]?$"
	);

	/** When an opposing-Forwards action-ability lock bites. */
	enum ActionAbilityLockWindow {
		/** The card prints no such lock. */
		NONE,
		/** Sin 14-045H: only while the locked player is the one taking the turn. */
		LOCKED_PLAYERS_TURN,
		/** Charlotte 27-128S: on every turn, for as long as the carrier is on the field. */
		ALWAYS
	}

	/**
	 * The window in which {@code card} locks the opposing player's Forwards out of action
	 * abilities, or {@link ActionAbilityLockWindow#NONE} when it prints no such ability.
	 *
	 * <p>A card printing both would be bound by the wider of the two, so {@code ALWAYS} returns as
	 * soon as it is found. No printing does, but the alternative — first match wins — would make
	 * the answer depend on the order the abilities happen to be listed in.
	 */
	static ActionAbilityLockWindow oppForwardsActionAbilityLock(CardData card) {
		if (card == null) return ActionAbilityLockWindow.NONE;
		ActionAbilityLockWindow found = ActionAbilityLockWindow.NONE;
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = FA_OPP_FORWARDS_CANNOT_USE_ACTION_ABILITIES.matcher(fa.effectText().trim());
			if (!m.matches()) continue;
			if (m.group("turngate") == null) return ActionAbilityLockWindow.ALWAYS;
			found = ActionAbilityLockWindow.LOCKED_PLAYERS_TURN;
		}
		return found;
	}

	/**
	 * "The Characters opponent controls cannot use special or action abilities."
	 * (The Emperor 2-147L.)
	 *
	 * <p>The unconditional, whole-board twin of
	 * {@link #FA_OPP_FORWARDS_CANNOT_USE_ACTION_ABILITIES}, and wider on all three axes that one is
	 * narrow on: every Character rather than Forwards alone, Special Abilities as well as action
	 * ones, and at all times rather than only while the locked player is taking their turn. What it
	 * keeps is the side scoping — it binds the opposing player's Characters, never its controller's.
	 *
	 * <p>Auto and field abilities are untouched: nobody "uses" those, so a locked Character keeps
	 * every trigger it prints. Nor does the lock reach an ability used from hand or from the Break
	 * Zone, since the text speaks of Characters on the field.
	 */
	static final Pattern FA_OPP_CHARACTERS_CANNOT_USE_ABILITIES = Pattern.compile(
		"(?i)^The\\s+Characters?\\s+(?:your\\s+)?opponent\\s+controls?\\s+cannot\\s+use\\s+" +
		"special\\s+or\\s+action\\s+abilit(?:y|ies)[.!]?$"
	);

	/**
	 * "[Self and] the [filter] you control can use action abilities [and special abilities] with
	 * 《Dull》 in the cost as though they had Haste." — Cherukiki 19-109H and Zangan 26-070H.
	 *
	 * <p>Not a Haste grant. It lifts one specific consequence of Haste — that a Character may pay a
	 * 《Dull》 cost the turn it arrives — and leaves the rest alone: a Forward under this permission
	 * still cannot attack on the turn it enters. Modelling it as {@code Trait.HASTE} would hand out
	 * the attack too, so it is asked as its own question at the point the dull cost is checked.
	 *
	 * <p>Zangan's printing shows both halves the grammar allows: an optional leading self-reference
	 * ("Zangan and …"), and a filtered set that names no card type ("the Card Name Tifa you
	 * control"), which reaches any Character. Cherukiki's names a type but no self ("The Category XI
	 * Forwards you control"). Which kinds of ability are covered differs too — only Zangan's extends
	 * to Special Abilities, which rule 6-1-1 makes a separate kind.
	 */
	static final Pattern FA_DULL_COST_AS_THOUGH_HASTE = Pattern.compile(
		"(?i)^(?:(?<selfname>[^,]+?)\\s+and\\s+)?(?:The\\s+)?" +
		"(?:Category\\s+(?<category>\\S+)|Card\\s+Name\\s+(?<cardname>.+?)|Job\\s+(?<job>.+?))\\s*" +
		"(?<type>Forwards?|Backups?|Monsters?|Characters?)?\\s*" +
		"you\\s+control\\s+can\\s+use\\s+action\\s+abilit(?:y|ies)" +
		"(?<special>\\s+and\\s+special\\s+abilit(?:y|ies))?\\s+" +
		"with\\s+《Dull》\\s+in\\s+the\\s+cost\\s+as\\s+though\\s+(?:they|it)\\s+had\\s+Haste[.!]?$"
	);

	/**
	 * Who may pay a 《Dull》 cost the turn they arrive, and for which kinds of ability.
	 *
	 * @param selfName    the carrier named alongside the filtered set, or {@code null}; checked by
	 *     identity against the carrier, since a card naming itself means that copy
	 * @param inclSpecial whether Special Abilities are covered as well as action abilities
	 */
	record DullCostHasteGrant(String selfName, String cardName, String category, String job,
			boolean inclForwards, boolean inclBackups, boolean inclMonsters, boolean inclSpecial) {

		/** True when this grant speaks to {@code ability} at all — a dull cost of a covered kind. */
		boolean coversAbility(ActionAbility ability) {
			return ability.requiresDull() && (inclSpecial || !ability.isSpecial());
		}

		/**
		 * True when {@code c} is inside the filtered set, using the shared field-filter rules.
		 *
		 * @param jobsNow      {@code c}'s Jobs when they are not the printed ones ({@code MainWindow#jobsNow}), else {@code null}
		 * @param forwardNow   whether {@code c} is a Monster or Backup acting as a Forward
		 */
		boolean coversCard(CardData c, Set<String> jobsNow, boolean forwardNow) {
			if (c == null) return false;
			boolean typeOk = (inclForwards && (c.isForward() || forwardNow))
			              || (inclBackups  && c.isBackup())
			              || (inclMonsters && (c.isMonster() || c.alsoCountsAsMonster()));
			return typeOk
				&& CardFilters.meetsCardNameFilter(c, cardName)
				&& CardFilters.meetsCategoryFilter(c, category)
				&& CardFilters.meetsJobFilter(c, job, jobsNow);
		}
	}

	/** Reads a {@link DullCostHasteGrant} out of a field ability, or {@code null} if it is not one. */
	static DullCostHasteGrant parseDullCostHasteGrant(String effectText) {
		if (effectText == null) return null;
		Matcher m = FA_DULL_COST_AS_THOUGH_HASTE.matcher(effectText.trim());
		if (!m.matches()) return null;
		String type = m.group("type");
		String t    = type == null ? "character" : type.toLowerCase(Locale.ROOT);
		boolean any = t.startsWith("character");
		return new DullCostHasteGrant(
				m.group("selfname") != null ? m.group("selfname").trim() : null,
				m.group("cardname") != null ? m.group("cardname").trim() : null,
				m.group("category") != null ? m.group("category").trim() : null,
				m.group("job")      != null ? m.group("job").trim()      : null,
				any || t.startsWith("forward"),
				any || t.startsWith("backup"),
				any || t.startsWith("monster"),
				m.group("special") != null);
	}

	/** Returns true if {@code card} locks the opposing player's Characters out of used abilities. */
	static boolean hasOppCharacterAbilityLock(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_OPP_CHARACTERS_CANNOT_USE_ABILITIES.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	/**
	 * "During each turn, when your opponent casts a Summon for the first time in that turn, cancel
	 * its effect." (The Fiend 20-114L.)
	 *
	 * <p>Read off the board by {@code MainWindow.pushSummonOnStack} rather than dispatched as an
	 * auto-ability: the existing {@code "cast summon"} trigger fires on the <em>casting</em> player's
	 * own field and only after the Summon has resolved, so neither the side nor the timing this needs
	 * is available there. Both matter — the cancel has to land while the Summon is still on the
	 * Stack, and it has to land on the Summon its controller's opponent cast.
	 *
	 * <p>"for the first time in that turn" counts the caster's Summons within the turn, not the
	 * carrier's uses: a second Summon in the same turn resolves normally even if the first was never
	 * cancelled because the carrier had only just arrived.
	 */
	static final Pattern FA_CANCEL_OPP_FIRST_SUMMON_EACH_TURN = Pattern.compile(
		"(?i)^During\\s+each\\s+turn,\\s+when\\s+your\\s+opponent\\s+casts\\s+a\\s+Summon\\s+" +
		"for\\s+the\\s+first\\s+time\\s+in\\s+that\\s+turn,\\s+cancel\\s+its\\s+effect[.!]?$"
	);

	/** Returns true if {@code card} cancels the first Summon its controller's opponent casts each turn. */
	static boolean hasOppFirstSummonCancel(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_CANCEL_OPP_FIRST_SUMMON_EACH_TURN.matcher(fa.effectText().trim()).matches()) return true;
		return false;
	}

	/**
	 * A standing self-named block compulsion: "[card] must block if possible." (Ricard 6-103H) and
	 * the reversed printing "If possible, [card] must block." (Cecil 2-129L).
	 *
	 * <p>Unlike {@link #FA_THIS_FORWARD_MUST_BLOCK_NAMED} it names no attacker, so it binds against
	 * everything that attacks rather than one card. The {@code card} capture is checked against the
	 * carrier's own name by the caller, which is what keeps it off the granted "This Forward must
	 * block if possible." wording — that one is handled by the turn-scoped index set instead.
	 */
	static final Pattern FA_SELF_MUST_BLOCK = Pattern.compile(
		"(?i)^(?:If\\s+possible,\\s+)?(?<card>.+?)\\s+must\\s+block(?:\\s+if\\s+possible)?[.!]?$"
	);

	/**
	 * A standing self-named attack compulsion: "[card] must attack [at least] once per turn if
	 * possible." — Berserker 15-078C and 3-091C, Umaro 17-022H, Reddas 2-072C. The printed
	 * counterpart of the granted compulsion {@code permanentMustAttackOncePerTurn} already holds
	 * for Roche 29-076H, and satisfied the same way: one attack settles it for the turn.
	 */
	static final Pattern FA_SELF_MUST_ATTACK = Pattern.compile(
		"(?i)^(?<card>.+?)\\s+must\\s+attack\\s+(?:at\\s+least\\s+)?once\\s+per\\s+turn\\s+if\\s+possible[.!]?$"
	);

	/**
	 * "[card] cannot be blocked by a Monster that is also a Forward." — Jack Garland 29-123R.
	 *
	 * <p>A restriction on the blocker's card type, so it bars exactly the Monsters some effect has
	 * turned into Forwards — the only Monsters eligible to block at all — and leaves Backups acting
	 * as Forwards alone, since those are not Monsters. Group: {@code card}.
	 */
	static final Pattern FA_CANNOT_BE_BLOCKED_BY_MONSTER_FORWARD = Pattern.compile(
		"(?i)^(?<card>.+?)\\s+cannot\\s+be\\s+blocked\\s+by\\s+a\\s+Monster\\s+that\\s+is\\s+also\\s+a\\s+Forward[.!]?$"
	);

	/**
	 * "[card] cannot form parties." — Berserker 3-091C. A restriction on joining a party, not on
	 * attacking: the card may still attack on its own. Group: {@code card}.
	 */
	static final Pattern FA_SELF_CANNOT_FORM_PARTIES = Pattern.compile(
		"(?i)^(?<card>.+?)\\s+cannot\\s+form\\s+parties[.!]?$"
	);

	/**
	 * "[card] can only attack if you control N or more Forwards, or if you control a Job [job]
	 * Forward other than [card]." — Elena 11-088R.
	 *
	 * <p>Read directly rather than through {@link ControlCondition}: the two arms differ in both
	 * count and filter, and the second carries a name exclusion, which that record's per-card
	 * {@code orAlternatives} cannot express — it ORs filters within one count, not whole conditions.
	 * Groups: {@code card}, {@code count}, {@code job}, {@code except}.
	 */
	static final Pattern FA_SELF_ATTACK_REQUIRES_CONTROL = Pattern.compile(
		"(?i)^(?<card>.+?)\\s+can\\s+only\\s+attack\\s+if\\s+you\\s+control\\s+(?<count>\\d+)\\s+or\\s+more\\s+Forwards,?" +
		"\\s+or\\s+if\\s+you\\s+control\\s+an?\\s+Job\\s+(?<job>.+?)\\s+Forward\\s+other\\s+than\\s+(?<except>.+?)[.!]?$"
	);

	/**
	 * Outgoing battle-damage boost from any friendly Forward: "If a Forward you control deals battle
	 * damage to a Forward, the damage increases by N instead." — Tulien 21-072H.
	 *
	 * <p>The unfiltered counterpart of {@link #FA_ELEMENT_FORWARD_DAMAGE_BOOST}, kept as its own
	 * pattern rather than made by relaxing that one's element group: optional there would let it
	 * claim this text with a null element, and an element-scoped card would then boost every Forward.
	 * Group: {@code amount}.
	 */
	static final Pattern FA_FRIENDLY_FORWARD_BATTLE_DAMAGE_BOOST = Pattern.compile(
		"(?i)^If\\s+a\\s+Forward\\s+you\\s+control\\s+deals?\\s+battle\\s+damage\\s+to\\s+a\\s+Forward,\\s+" +
		"the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * The same boost without "battle": "If a Forward you control deals damage to a Forward, the
	 * damage increases by N instead." — the grant 27-122S Wuk Lamat hands herself while you control
	 * 7 or more Characters. Battle damage and a Forward's ability damage both count. Anchored at
	 * both ends, so it reads the grant once published and never the gated sentence it sits in.
	 * Group: {@code amount}.
	 */
	static final Pattern FA_FRIENDLY_FORWARD_DAMAGE_BOOST = Pattern.compile(
		"(?i)^If\\s+a\\s+Forward\\s+you\\s+control\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward,\\s+" +
		"the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * "The cost required for the Characters opponent controls to use action abilities is increased
	 * by 《N》." — The Emperor 20-092R.
	 *
	 * <p>Read off the <em>opposing</em> field, like the Haste-suppression sentences: whoever
	 * controls this taxes the other player.
	 *
	 * <p>The 《N》 markup reaches this intact — {@code SUMMON_MARKUP} strips only {@code [[…]]} tags
	 * — so the guillemets are matched rather than assumed away. The bare form is accepted too, so a
	 * reprint that drops the markup still reads.
	 * Group: {@code amount}.
	 */
	static final Pattern FA_OPP_ACTION_ABILITY_COST_INCREASE = Pattern.compile(
		"(?i)^The\\s+cost\\s+required\\s+for\\s+the\\s+Characters\\s+opponent\\s+controls\\s+" +
		"to\\s+use\\s+action\\s+abilities\\s+is\\s+increased\\s+by\\s+" +
		"(?:《(?<amount>\\d+)》|(?<bare>\\d+))[.!]?$"
	);

	/** The 《N》 or bare amount from a {@link #FA_OPP_ACTION_ABILITY_COST_INCREASE} match. */
	static int actionAbilityCostIncreaseAmount(Matcher m) {
		return Integer.parseInt(m.group("amount") != null ? m.group("amount") : m.group("bare"));
	}

	/**
	 * "Your opponent may only declare as many attacks in the same turn as the number of Backups
	 * they control." — The Night Dancer 17-078R.
	 *
	 * <p>A cap on attack <em>declarations</em>, not on attackers: a party attack is one declaration
	 * however many Forwards join it, which is the unit {@code PlayerTurnState.attackDeclarationsThisTurn}
	 * already counts for Folka 22-104R's one-shot version.
	 *
	 * <p>"they" is the opponent — the attacking player counts their own Backups, not this card's
	 * controller's. The count is live, so a Backup entering mid-phase raises the cap and one
	 * leaving lowers it, which is why this is evaluated at declaration time rather than written
	 * into the turn state the way Folka's is.
	 */
	static final Pattern FA_OPP_ATTACKS_LIMITED_BY_OWN_BACKUPS = Pattern.compile(
		"(?i)^Your\\s+opponent\\s+may\\s+only\\s+declare\\s+as\\s+many\\s+attacks\\s+in\\s+the\\s+same\\s+turn\\s+" +
		"as\\s+the\\s+number\\s+of\\s+Backups\\s+they\\s+control[.!]?$"
	);

	/**
	 * "[Summons and/or ]abilities of your opponent must choose [cardName] if possible." — the
	 * targeting counterpart of {@link #FA_OPPONENT_MUST_BLOCK}: while the named card is a legal
	 * target, the opposing player's effects have to point at it.
	 *
	 * <p>Printings differ on the conjunction with no change in meaning — Yaag Rosch 1-174R and
	 * Cecil 1-162R print "Summons or abilities", Auron 16-136S and five others print "Summons and
	 * abilities" — so both are accepted. The Summons half is optional because Angeal 28-060R prints
	 * the abilities-only form, and whether it is present is what decides if Summons are bound.
	 * Groups: {@code summons} (present only when Summons are named), {@code cardname}.
	 */
	static final Pattern FA_OPPONENT_MUST_CHOOSE = Pattern.compile(
		"(?i)^(?:(?<summons>Summons?)\\s+(?:and|or)\\s+)?Abilit(?:y|ies)\\s+of\\s+your\\s+opponent\\s+" +
		"must\\s+choose\\s+(?<cardname>.+?)\\s+if\\s+possible[.!]?$"
	);

	/**
	 * "If [card] deals damage or is dealt damage while dull, the damage becomes 0 instead (this
	 * includes player damage)." — Cagnazzo 2-124H, whose own "When Cagnazzo blocks, dull Cagnazzo"
	 * auto ability is what normally puts it in that state mid-battle.
	 *
	 * <p>One sentence covering three damage paths — outgoing combat damage, damage to the opposing
	 * player, and incoming damage — each gated on the card being dull at the moment the damage
	 * would apply, not when the battle began.
	 * Groups: {@code card}.
	 */
	static final Pattern FA_DAMAGE_ZERO_WHILE_DULL = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+deals\\s+damage\\s+(?:or|and)\\s+is\\s+dealt\\s+damage\\s+while\\s+dull,\\s+" +
		"the\\s+damage\\s+becomes\\s+0\\s+instead" +
		"(?:\\s*\\(this\\s+includes\\s+player\\s+damage\\))?[.!]?$"
	);

	/**
	 * "This Forward must block [cardName] if possible." — the blocker-side counterpart of
	 * {@link #FA_OPPONENT_MUST_BLOCK}. That one sits on the attacker and compels <em>any</em>
	 * eligible blocker; this one sits on one specific Forward and compels only that Forward,
	 * and only against the named attacker. Granted until end of turn by Dio 26-075C, so it is
	 * read through {@link MainWindow#effectiveFieldAbilities} rather than off the printed card.
	 */
	static final Pattern FA_THIS_FORWARD_MUST_BLOCK_NAMED = Pattern.compile(
		"(?i)^This\\s+Forward\\s+must\\s+block\\s+(?<cardname>.+?)\\s+if\\s+possible[.!]?$"
	);

	/** "All Forwards lose Haste." — global suppression that strips Haste from every Forward in play. */
	static final Pattern FA_ALL_FORWARDS_LOSE_HASTE = Pattern.compile(
		"(?i)^All\\s+Forwards?\\s+lose\\s+Haste[.!]?$"
	);

	/** "Forwards cannot gain Haste." — global suppression that prevents any Forward from having Haste. */
	static final Pattern FA_FORWARDS_CANNOT_GAIN_HASTE = Pattern.compile(
		"(?i)^Forwards?\\s+cannot\\s+gain\\s+Haste[.!]?$"
	);

	/**
	 * "The Forwards opponent controls lose Haste." — the one-sided twin of
	 * {@link #FA_ALL_FORWARDS_LOSE_HASTE}, suppressing Haste only across the printing card's
	 * opponent's Forwards (The Magus Sisters (XIV) 20-083R).
	 */
	static final Pattern FA_OPP_FORWARDS_LOSE_HASTE = Pattern.compile(
		"(?i)^The\\s+Forwards?\\s+opponent\\s+controls\\s+lose\\s+Haste[.!]?$"
	);

	/**
	 * "During your turn, the Backups opponent controls cannot produce CP." — Titan (XVI) 29-068L.
	 *
	 * <p>Read off the opposing field by {@link MainWindow#backupCpSuppressed}, alongside the
	 * Haste-suppression sentences it is shaped like: the controller of the printing taxes the other
	 * player, and "during your turn" scopes it to the printer's own turn — which is precisely when
	 * the taxed player would be paying at instant speed.
	 */
	static final Pattern FA_OPP_BACKUPS_CANNOT_PRODUCE_CP = Pattern.compile(
		"(?i)^During\\s+your\\s+turn,\\s+the\\s+Backups?\\s+(?:your\\s+)?opponent\\s+controls?\\s+" +
		"cannot\\s+produce\\s+CP[.!]?$"
	);

	/**
	 * "The dull Forwards opponent controls lose their abilities." — Gentiana 11-033R.
	 *
	 * <p>Not the field-ability form of Halicarnassus 7-119H's "all the Forwards opponent controls
	 * lose their abilities <em>until the end of the turn</em>", which is a one-shot that writes into
	 * {@code lostAbilitiesCards} and schedules its own removal. This one carries no duration and a
	 * state filter, so it has to be a live query: a Forward it covers gets its abilities back the
	 * moment it activates, and there is no event to hang that restoration on. It is answered inside
	 * {@code MainWindow.lostAbilitiesCards}'s own membership test for that reason.
	 *
	 * <p>"their abilities" and "all abilities" are the same statement, so both spellings are taken.
	 */
	static final Pattern FA_OPP_DULL_FORWARDS_LOSE_ABILITIES = Pattern.compile(
		"(?i)^The\\s+dull\\s+Forwards?\\s+(?:your\\s+)?opponent\\s+controls?\\s+" +
		"lose\\s+(?:their|all)\\s+abilities[.!]?$"
	);

	/** "The Forwards opponent controls cannot gain Haste." — one-sided twin of {@link #FA_FORWARDS_CANNOT_GAIN_HASTE}. */
	static final Pattern FA_OPP_FORWARDS_CANNOT_GAIN_HASTE = Pattern.compile(
		"(?i)^The\\s+Forwards?\\s+opponent\\s+controls\\s+cannot\\s+gain\\s+Haste[.!]?$"
	);

	/**
	 * "If you receive damage while [cardName] is active, dull [cardName]. The damage becomes 0 instead."
	 * Groups: {@code card} (the self-dulling card name that must be active).
	 */
	/**
	 * "[If you control &lt;cond&gt;, ]you can't lose the game." — PR-143 Garnet. Groups: {@code cond}
	 * (a {@link ControlCondition} phrase, or {@code null} when the protection is unconditional).
	 */
	static final Pattern FA_CANNOT_LOSE_THE_GAME = Pattern.compile(
		"(?i)^(?:If\\s+you\\s+control\\s+(?<cond>.+?),\\s+)?you\\s+(?:can't|cannot)\\s+lose\\s+the\\s+game[.!]?$"
	);

	static final Pattern FA_RECV_PLAYER_DAMAGE_ACTIVE_DULL_ZERO = Pattern.compile(
		"(?i)^If\\s+you\\s+receive\\s+damage\\s+while\\s+(?<card>.+?)\\s+is\\s+active,\\s+" +
		"dull\\s+(?<dullcard>.+?)[.,]?\\s+The\\s+damage\\s+becomes\\s+0\\s+instead[.!]?$"
	);

	/** "If [card] receives damage while dull, the damage is reduced by N instead." */
	static final Pattern FA_DAMAGE_WHILE_DULL_REDUCTION = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+(?:receives|is\\s+dealt)\\s+damage\\s+while\\s+dull,\\s+" +
		"the\\s+damage\\s+is\\s+reduced\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
	);

	/**
	 * "If [card] is dealt damage by a Forward with [Trait1] or [Trait2], the damage becomes 0 instead."
	 * Nullifies battle damage when the attacking Forward has any of the listed traits.
	 * Groups: {@code card}, {@code trait1}, {@code trait2} (optional).
	 */
	static final Pattern FA_NULLIFY_TRAIT_FORWARD_DAMAGE = Pattern.compile(
		"(?i)^If\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+a\\s+Forward\\s+with\\s+" +
		"(?<trait1>[^,]+?)(?:\\s+or\\s+(?<trait2>[^,]+?))?" +
		",\\s+the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?$"
	);

	/**
	 * "During each turn, if [card] is dealt damage by your opponent's Summons or abilities for the
	 * first time in that turn, the damage becomes 0 instead." — Edge 15-045H.
	 *
	 * <p>A once-per-turn replacement rather than a standing one, so unlike
	 * {@link #FA_NULLIFY_OPPONENT_ABILITY_DAMAGE} it has to record that it fired. The slot is spent
	 * only on a resolution it actually claims — damage that is already 0, or that comes from the
	 * carrier's own side, leaves the shield up.
	 *
	 * <p>"Summons or abilities" names both, so no distinction is drawn between the two; what the
	 * clause does exclude is battle damage, and anything originating on the carrier's own side.
	 * Group: {@code card}.
	 */
	static final Pattern FA_FIRST_OPP_EFFECT_DAMAGE_ZERO_EACH_TURN = Pattern.compile(
		"(?i)^During\\s+each\\s+turn,\\s+if\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+" +
		"your\\s+opponent's\\s+Summons?(?:\\s+or\\s+abilit(?:y|ies))?\\s+" +
		"for\\s+the\\s+first\\s+time\\s+in\\s+that\\s+turn,\\s+" +
		"the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?$"
	);

	/** "If [name] deals damage to a Forward due to an ability, double the damage instead." */
	static final Pattern FA_DOUBLE_ABILITY_DAMAGE =
			Pattern.compile(
				"(?i)If\\s+(?<name>.+?)\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward\\s+due\\s+to\\s+an\\s+ability,\\s+double\\s+the\\s+damage\\s+instead[.!]?"
			);

	/**
	 * "You can discard N Job [Job] (instead of paying the CP cost) to cast [CardName]."
	 * An alternate cast cost for a named card: discard matching cards from hand (no CP generated)
	 * instead of paying the normal cost. The cards may be named by Category instead of Job — 30-001H
	 * Auron's "discard 2 Category X cards".
	 * Groups: {@code count}, {@code job} or {@code category}, {@code target} (card name to cast).
	 *
	 * <p>King 9-010R prints the tail as "to play King from your hand onto the field" rather than
	 * "to cast King". Same cost, same timing — the only cast a hand card has — so the tail carries
	 * both. The {@code target} group stops before "from your hand" so the name stays a name.
	 *
	 * <p>Both printings in the corpus put this sentence on the card the cost buys, so the entry has
	 * to be read off the card in hand as well as off the field; see
	 * {@code MainWindow.findDiscardCastGrants}.
	 */
	static final Pattern FA_DISCARD_JOB_TO_CAST = Pattern.compile(
		"(?i)^You\\s+can\\s+discard\\s+(?<count>\\d+)\\s+" +
		"(?:Job\\s+(?<job>.+?)|Category\\s+(?<category>\\S+)\\s+cards?)\\s+" +
		"\\(instead\\s+of\\s+paying\\s+the\\s+CP\\s+cost\\)\\s+to\\s+" +
		"(?:cast\\s+(?<target>[^.!]+?)|play\\s+(?<playtarget>[^.!]+?)\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field)" +
		"\\s*\\.?$"
	);

	/** The card named by {@link #FA_DISCARD_JOB_TO_CAST}, whichever of its two tails matched. */
	static String discardJobToCastTarget(Matcher m) {
		String target = m.group("target") != null ? m.group("target") : m.group("playtarget");
		return target == null ? null : target.trim();
	}

	/**
	 * Matches "select [up to] N of the M following actions. "action1" "action2" ..."
	 * with an optional leading "if condition, " clause.
	 * <ul>
	 *   <li>{@code condition} — optional "if" clause text (without "if " prefix), e.g.
	 *       {@code "you control a Job AVALANCHE Operative Forward"}</li>
	 *   <li>{@code upTo}     — non-null when "up to" is present</li>
	 *   <li>{@code select}   — how many actions the player chooses</li>
	 *   <li>{@code total}    — total number of options listed, absent on the spellings that print no
	 *       count: "from the following" (2-109H Golbez), "of the following actions" (3-154S Zidane)</li>
	 *   <li>{@code actions}  — the remainder containing the quoted action strings</li>
	 * </ul>
	 */
	private static final Pattern FA_SELECT_FOLLOWING_ACTIONS =
		Pattern.compile(
			"(?i)^(?:if\\s+(?<condition>[^,]+),\\s+)?(?<opp>your\\s+opponent\\s+)?selects?\\s+(?<upTo>up\\s+to\\s+)?" +
			"(?<select>\\d+)\\s+(?:of\\s+the\\s+(?<total>\\d+)\\s+following\\s+actions?|(?:from|of)\\s+the\\s+following(?:\\s+actions?)?)" +
			"[.!]?\\s*(?<actions>.+)$",
			Pattern.DOTALL
		);

	/** Fusoya 16-119H's shape, whose menu is declared by {@link #declareDynamicElementsMenu}. */
	private static final String DYNAMIC_ELEMENTS_MENU = "SelectFollowingActionsDynamicElements";

	/**
	 * Matches "select the following actions from top to bottom up to the same number of Elements
	 * other than [excludeelem] as the cost you paid to cast [cardname]. "a." "b." ..."
	 * Groups: {@code excludeelem}, {@code cardname}, {@code actions}.
	 */
	private static final Pattern FA_SELECT_FOLLOWING_ACTIONS_DYNAMIC_ELEMENTS = Pattern.compile(
		"(?i)^select\\s+the\\s+following\\s+actions?\\s+from\\s+top\\s+to\\s+bottom\\s+" +
		"up\\s+to\\s+the\\s+same\\s+number\\s+of\\s+Elements?\\s+other\\s+than\\s+" +
		"(?<excludeelem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+" +
		"as\\s+the\\s+cost\\s+you\\s+paid\\s+to\\s+cast\\s+(?<cardname>.+?)[.!]?\\s*" +
		"(?<actions>.+)$",
		Pattern.DOTALL
	);

	/**
	 * Matches "reveal any number of Summons from your hand.
	 * When you reveal no Summons, [effect0].
	 * When you reveal N or more Summons, [effectN]."
	 */
	private static final Pattern FA_REVEAL_SUMMONS_CONDITIONAL = Pattern.compile(
		"(?i)^reveal\\s+any\\s+number\\s+of\\s+Summons?\\s+from\\s+your\\s+hand[.,]?\\s+" +
		"When\\s+you\\s+reveal\\s+no\\s+Summons?,?\\s+(?<effect0>.+?)[.]\\s+" +
		"When\\s+you\\s+reveal\\s+(?<n>\\d+)\\s+or\\s+more\\s+Summons?,?\\s+(?<effectN>.+?)$",
		Pattern.DOTALL
	);

	/**
	 * Matches "reveal any number of Summons from your hand. When you do so, [effect]" where the
	 * effect counts "up to the same number of [Type] as the Summons you revealed" — 15-037L Terra.
	 *
	 * <p>Sibling of {@link #FA_REVEAL_SUMMONS_CONDITIONAL} and mutually exclusive with it: that one
	 * branches on how many were revealed, this one uses the number itself as the target count.
	 * Group {@code effect} is the whole follow-up sentence, {@code type} the counted noun.
	 */
	private static final Pattern FA_REVEAL_SUMMONS_SAME_NUMBER = Pattern.compile(
		"(?i)^reveal\\s+any\\s+number\\s+of\\s+Summons?\\s+from\\s+your\\s+hand[.,]?\\s+" +
		"When\\s+you\\s+do\\s+so,?\\s+(?<effect>.*?up\\s+to\\s+the\\s+same\\s+number\\s+of\\s+" +
		"(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+as\\s+the\\s+Summons?\\s+you\\s+revealed.*)$",
		Pattern.DOTALL
	);

	/** The clause {@link #FA_REVEAL_SUMMONS_SAME_NUMBER} rewrites once the count is known. */
	private static final Pattern SAME_NUMBER_AS_REVEALED = Pattern.compile(
		"(?i)the\\s+same\\s+number\\s+of\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)" +
		"\\s+as\\s+the\\s+Summons?\\s+you\\s+revealed"
	);

	/**
	 * Matches "pay 《cost》…[.] When/If you do so, sub-effect[. The maximum you can pay for 《X》 is N]".
	 *
	 * <p>The cost is a <em>run</em> of tokens, not one: 25-057R Cutter prints 《X》《X》, meaning two
	 * CP for every 1 it buys of X. Written as a single token the pattern stopped at the first 》,
	 * found no whitespace before the second 《, and the card went unwired. Group 1 is the whole run
	 * — {@link #executePayWhenDoSoAutoAbility} tallies it; group 2 is the sub-effect.
	 */
	private static final Pattern FA_PAY_WHEN_DO_SO = Pattern.compile(
		"(?i)^pay\\s+((?:《[^》]+》)+)[.,]?\\s+(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+(.+?)(?:[.,]?\\s+The\\s+maximum\\s+you\\s+can\\s+pay\\s+for\\s+《X》\\s+is\\s+\\d+\\.?)?$",
		Pattern.DOTALL
	);
	/**
	 * "pay 《CP run》 or 《C》《C》. When/If you do so, sub-effect" — 25-010H Salamander (III): the
	 * price may be paid in CP or in Crystals, the payer's choice. Group 1 is the CP run, group 2
	 * the Crystal run, group 3 the sub-effect.
	 */
	private static final Pattern FA_PAY_OR_CRYSTALS_WHEN_DO_SO = Pattern.compile(
		"(?i)^pay\\s+((?:《[^》]+》)+)\\s+or\\s+((?:《C》)+)[.,]?\\s+(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+(.+?)$",
		Pattern.DOTALL
	);
	/**
	 * "pay 《cost》 and discard 1 &lt;type&gt;. When you do so, sub-effect" — 20-102L Mira. Group 1 is
	 * the cost run, group 2 the discard type, group 3 the sub-effect.
	 */
	private static final Pattern FA_PAY_AND_DISCARD_WHEN_DO_SO = Pattern.compile(
		"(?i)^pay\\s+((?:《[^》]+》)+)\\s+and\\s+discard\\s+1\\s+(Summon|Forward|Backup|Monster|Character|card)[.,]?\\s+" +
		"(?:When|If)\\s+you\\s+do\\s+so[,.]?\\s+(.+?)$",
		Pattern.DOTALL
	);
	/** One 《…》 token of a {@link #FA_PAY_WHEN_DO_SO} cost run. */
	private static final Pattern FA_COST_TOKEN = Pattern.compile("《([^》]+)》");
	private static final Pattern FA_MAX_X = Pattern.compile(
		"(?i)The\\s+maximum\\s+you\\s+can\\s+pay\\s+for\\s+《X》\\s+is\\s+(\\d+)"
	);
	private static final Set<String> ELEMENT_NAMES = Set.of(
		"fire", "ice", "wind", "earth", "lightning", "water", "light", "dark"
	);

	/** Strips the "When [name] attacks, " prefix from ICB specialText to extract the effect. */
	private static final Pattern ICB_WHEN_ATTACKS = Pattern.compile(
		"(?i)^When\\s+.+?\\s+attacks?,\\s*(?<effect>.+)$", Pattern.DOTALL
	);

	/**
	 * Returns true if {@code card} has an ETF auto-ability with the reveal-summons-conditional
	 * pattern. Static, so it reads the printed abilities only — granted ones are never of this
	 * shape, and its callers are asking about the card itself rather than a board state.
	 */
	static boolean hasRevealSummonsConditionalEtf(CardData card) {
		for (AutoAbility fa : card.autoAbilities()) {
			if (!fa.trigger().contains("enter")) continue;
			if (FA_REVEAL_SUMMONS_CONDITIONAL.matcher(fa.effectText()).find()) return true;
		}
		return false;
	}


	// =========================================================================================
	// Enters-the-field triggers
	// =========================================================================================
	void triggerAutoAbilitiesForEntersField(CardData card, boolean isP1) {
		triggerAutoAbilitiesForEntersField(card, isP1, false);
	}

	/**
	 * Whether the card entering {@code isP1}'s field is doing so "due to" what {@code trigger} names
	 * (see {@code CardData.entersByEffectTrigger}). A Summon resolving — or its EX Burst, which runs
	 * under the Summon as ability source — is a Summon, not an ability. A card arriving by Warp is
	 * put there by its own auto-ability (rule 15.2.7), whatever happens to be resolving.
	 */
	private boolean enteredByEffect(CardData card, String trigger, boolean isP1) {
		if (mw.lastCardWarpedIn) {
			String of = "enters the field by ability of ";
			return !trigger.startsWith(of)
					|| CardFilters.meetsCardNameFilter(card, trigger.substring(of.length()));
		}
		CardData abil = mw.currentAbilitySource;
		boolean bySummon  = (mw.currentResolutionIsSummon && mw.currentSummonSource != null)
				|| (abil != null && abil.isSummon());
		boolean byAbility = abil != null && !abil.isSummon() && !mw.currentResolutionIsSummon;
		boolean summonIsP1 = mw.currentSummonSource != null ? mw.currentSummonSourceIsP1 : mw.currentAbilitySourceIsP1;
		switch (trigger) {
			case "enters the field by ability":            return byAbility;
			case "enters the field by summon or ability":  return byAbility || bySummon;
			case "enters the field by own summon or ability":
				return (byAbility && mw.currentAbilitySourceIsP1 == isP1) || (bySummon && summonIsP1 == isP1);
			default:
				String prefix = "enters the field by ability of ";
				return trigger.startsWith(prefix) && byAbility
						&& CardFilters.meetsCardNameFilter(abil, trigger.substring(prefix.length()));
		}
	}

	/** @param paidExtraCost whether {@code card}'s optional extra cost was paid when it was cast (threaded to its own "enters the field" trigger only, not to watcher abilities on other cards). */
	void triggerAutoAbilitiesForEntersField(CardData card, boolean isP1, boolean paidExtraCost) {
		// Recorded ahead of the suppression below: a card whose abilities do not trigger has still
		// entered the field.
		mw.turn(isP1).charactersEnteredThisTurn.add(card);
		// Why it entered, for "entered the field due to an ability of …" (26-035R Snow). An
		// ability resolving right now is the cause; a Summon is not an ability.
		CardData cause = mw.currentAbilitySource;
		if (cause != null && cause != card && !cause.isSummon()) mw.enteredFieldByAbilityOf.put(card, cause);
		else mw.enteredFieldByAbilityOf.remove(card);
		if (mw.lastCardWarpedIn) mw.enteredViaWarp.add(card); else mw.enteredViaWarp.remove(card);
		if (mw.lastCardWasCast || mw.borrowedCastArriving) mw.enteredByCast.add(card); else mw.enteredByCast.remove(card);
		mw.noteCharacterCastPayment(card, mw.enteredByCast.contains(card));
		// Consumed here whether or not anything fires: the next arrival of this card is a new one.
		MainWindow.EntryOrigin origin = mw.entryOrigin.remove(card);
		// From a hand only if its last move was out of one and nothing else claims the entry
		// (28-064H Cactuar's "other than from any player's hand").
		boolean fromHand = mw.leftHandAwaitingArrival.remove(card) && origin == null && !mw.lastCardWarpedIn;
		if (fromHand) mw.enteredOtherThanFromHandThisTurn.remove(card);
		else          mw.enteredOtherThanFromHandThisTurn.add(card);
		// An arrival can start a can't-lose condition (PR-143 Garnet's eighth Forward) or end one
		// (a card whose field ability takes hers away).
		mw.refreshCannotLoseTheGame();
		if (mw.suppressAutoAbilityForNextCards > 0) {
			mw.suppressAutoAbilityForNextCards--;
			// Re-evaluate field boosts even when ETF auto-abilities are suppressed
			mw.refreshAllForwardSlots();
			for (int i = 0; i < mw.p2ForwardCards.size(); i++) mw.refreshP2ForwardSlot(i);
			mw.enforceForwardBreakRuleProcess();
			return;
		}
		// Check if the opponent suppresses this Forward's ETF abilities.
		// Suppresses only the entering card's own abilities and the opponent's same-side watchers.
		// The controller's own "enters opponent's field" watchers are NOT suppressed.
		boolean ownEtfSuppressed = isForwardOnField(card) && oppSuppressesForwardEtf(!isP1);
		withBatch(() -> {
			if (!ownEtfSuppressed) {
				for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
					if (!fa.triggerCard().equalsIgnoreCase(card.name())) continue;
					if (!fa.trigger().contains("enter")) continue;
					// "enters your field other than from your hand" (Palom 2-015H) and its inverse,
					// "enters the field from your hand" (Kain 13-073H): where it came from, cast or
					// played by an effect alike.
					if (fa.trigger().equals("enters your field not from hand") && fromHand) continue;
					if (fa.trigger().equals("enters the field from hand") && !fromHand) continue;
					// "enters the field due to an ability / a Summon or an ability / your Summons or
					// abilities / an ability of Card Name X" — answered by what is resolving as it arrives.
					if (fa.trigger().startsWith("enters the field by ") && !enteredByEffect(card, fa.trigger(), isP1)) continue;
					// "enters the field from the Break Zone / from the deck" (20-130L Zenos, 15-109R Ultros).
					if (fa.trigger().equals("enters the field from break zone") && origin != MainWindow.EntryOrigin.BREAK_ZONE) continue;
					if (fa.trigger().equals("enters the field from deck") && origin != MainWindow.EntryOrigin.DECK) continue;
					executeAutoAbility(fa, card, isP1, paidExtraCost);
				}
				// Watcher dispatch: "When a <Type> enters your field, ..." abilities live on other field cards
				// on the same side as the entering card.
				fireEntersYourFieldWatchers(card, isP1);
				// Also fire watcher abilities on break-zone cards (only those gated by bzConditionCard).
				fireEntersYourFieldBreakZoneWatchers(card, isP1);
				// And on removed cards, for the abilities they use from there (23-060L Vincent).
				for (CardData w : removedFromGameResidents(isP1))
					for (AutoAbility fa : warpZoneAbilities(w))
						if (fa.trigger().equals("enters your field")
								&& matchesEntersFieldSubject(fa.triggerCard(), card, w))
							executeAutoAbility(fa, w, isP1);
			}
			// Watcher dispatch: "When a <Type> of your opponent enters the field, ..." lives on the
			// opponent's cards and uses trigger "enters opponent's field".
			// Not suppressed — the controller still gets their own triggers.
			fireEntersOpponentFieldWatchers(card, isP1);
			fireEntersEitherFieldWatchers(card);
		});
		// Remedi-style watchers ("a Character enters your opponent's field other than from their
		// hand") — only when the entering card did not come from a hand. Run inline (outside the
		// batch) with the entering card supplied as the target, so "break it" can act on it.
		if (!fromHand) fireEntersOpponentFieldNotFromHandWatchers(card, isP1);
		// Re-evaluate all conditional field boosts now that the field composition has changed
		mw.refreshAllForwardSlots();
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) mw.refreshP2ForwardSlot(i);
		// A Forward can enter already at 0 power — PR-171 Warrior of Light without a Crystal.
		mw.enforceForwardBreakRuleProcess();
		mw.showStackWindowIfNeeded();
	}

	/**
	 * The enters-the-field abilities of {@code card}, on {@code isP1}'s field, that would trigger
	 * were it blinked by {@code blinker}'s ability: removed from the game and played straight back.
	 * The loop in {@link #triggerAutoAbilitiesForEntersField} asked ahead of time, for that one kind
	 * of entry. It is not a cast and not from a hand, it comes from the removed zone (not the Break
	 * Zone or the deck), and it is due to {@code blinker}. Read off the printed abilities: whatever
	 * was granted to the card or taken from it does not survive the trip. Answers for the AI's
	 * blink pick ({@link MainWindow#aiBestOwnBlinkTargets}).
	 */
	List<AutoAbility> selfEntryAbilitiesOnBlink(CardData card, boolean isP1, CardData blinker) {
		if (card.isForward() && oppSuppressesForwardEtf(!isP1)) return List.of();
		boolean bySummon  = blinker != null && blinker.isSummon();
		boolean byAbility = blinker != null && !blinker.isSummon();
		boolean ownTurn   = (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1;
		List<AutoAbility> fires = new ArrayList<>();
		for (AutoAbility fa : card.autoAbilities()) {
			String trigger = fa.trigger();
			// "When Lightning or a Forward enters your field other than from your hand" (30-108R) sees her own arrival too.
			if (!fa.triggerCard().equalsIgnoreCase(card.name())
					&& !(trigger.equals("enters your field not from hand") && matchesEntersFieldSubject(fa.triggerCard(), card, card))) continue;
			if (!trigger.contains("enter")) continue;
			if (trigger.equals("enters the field from hand")
					|| trigger.equals("enters the field from break zone")
					|| trigger.equals("enters the field from deck")) continue;
			if (fa.castOnly() || fa.warpOnly() || fa.altCostOnly() || fa.castPaymentMinElements() > 0) continue;
			if ((fa.yourTurnOnly() && !ownTurn) || (fa.opponentTurnOnly() && ownTurn)) continue;
			if (trigger.startsWith("enters the field by ")) {
				String prefix = "enters the field by ability of ";
				boolean due = switch (trigger) {
					case "enters the field by ability"            -> byAbility;
					case "enters the field by summon or ability",
					     "enters the field by own summon or ability" -> byAbility || bySummon;
					default -> trigger.startsWith(prefix) && byAbility
							&& CardFilters.meetsCardNameFilter(blinker, trigger.substring(prefix.length()));
				};
				if (!due) continue;
			}
			fires.add(fa);
		}
		return fires;
	}

	/**
	 * Whether the card at {@code t} leaves the game as soon as its opponent's Summon or ability chooses it, and comes back as the
	 * turn ends (12-024H Emet-Selch): whatever chose it does nothing to it.
	 */
	boolean stepsOutWhenChosen(ForwardTarget t) {
		CardData card = mw.fieldCardDataOrNull(t);
		return card != null && !mw.lostAbilitiesCards.contains(card) && mw.effectiveAutoAbilities(card).stream()
				.anyMatch(fa -> fa.trigger().equals("chosen by opponent's summon or ability")
						&& fa.triggerCard().equalsIgnoreCase(card.name()) && AbilityTiming.stepsOut(fa.effectText(), card.name()));
	}

	/**
	 * Whether the opposing card at {@code t} cancels, now, a Summon or an ability of {@code source}'s that chooses it, asking
	 * nothing for it: the first each turn (17-092R Owe, 5-099H Illua, the ability of 20-114L The Fiend) or every cheap one
	 * (10-098L Feolthanos).
	 */
	boolean cancelsWhatChooses(ForwardTarget t, CardData source) { return !cancelsOf(t, source).isEmpty(); }

	/** {@link #cancelsWhatChooses}, where it does so no more than once each turn. */
	boolean cancelsOnlyOnce(ForwardTarget t, CardData source) {
		List<AutoAbility> cancels = cancelsOf(t, source);
		return !cancels.isEmpty() && cancels.stream().allMatch(AutoAbility::oncePerTurn);
	}

	/** Whether the card at {@code t} has yet to cancel a choice of it this turn, and will do so once. */
	boolean hasACancelToSpend(ForwardTarget t) { return cancelsLeft(t).stream().anyMatch(AutoAbility::oncePerTurn); }

	/** Those of {@link #cancelsLeft} that answer a choice made for {@code source}. */
	private List<AutoAbility> cancelsOf(ForwardTarget t, CardData source) {
		return source == null ? List.of() : cancelsLeft(t).stream().filter(fa -> answersTheChoiceOf(fa.trigger(), source)).toList();
	}

	/** The abilities of the card at {@code t} that cancel what chooses it, unasked and for nothing, and may still this turn. */
	private List<AutoAbility> cancelsLeft(ForwardTarget t) {
		CardData card = mw.fieldCardDataOrNull(t);
		if (card == null || mw.lostAbilitiesCards.contains(card)) return List.of();
		Set<String> used = mw.usedOncePerTurnAbilities.getOrDefault(card, Set.of());
		int damage = (t.isP1() ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		return mw.effectiveAutoAbilities(card).stream()
				.filter(fa -> PAYOFF_CANCELS_THE_CHOICE.matcher(fa.effectText().trim()).matches() && !fa.youMay() && !fa.opponentMay()
						&& fa.triggerCard().equalsIgnoreCase(card.name()) && damage >= fa.damageThreshold()
						&& !(fa.oncePerTurn() && used.contains(fa.effectText())) && fa.trigger().startsWith("chosen by opponent's"))
				.toList();
	}

	/** Whether {@code trigger} is being chosen by an opponent's {@code source}: a Summon, or a card with the ability. */
	private static boolean answersTheChoiceOf(String trigger, CardData source) {
		return switch (trigger) {
			case "chosen by opponent's summon or ability" -> true;
			case "chosen by opponent's summon"            -> source.isSummon();
			case "chosen by opponent's ability"           -> !source.isSummon();
			default -> {
				Matcher cheap = CHOSEN_BY_CHEAP_TRIGGER.matcher(trigger);
				yield cheap.matches() && source.cost() <= Integer.parseInt(cheap.group("cap"));
			}
		};
	}

	/**
	 * Whether a choice of {@code spec} for {@code source}, made among those of the opponent's cards in {@code theirs}, has to take
	 * one that {@code cancels} it, and with it whatever it does to the others: there are too few others, or that one must be
	 * chosen if possible (10-098L Feolthanos).
	 */
	boolean hasToBeCancelled(TargetSpec spec, List<ForwardTarget> theirs, CardData source, Predicate<ForwardTarget> cancels) {
		List<ForwardTarget> cancelling = theirs.stream().filter(cancels).toList();
		return !cancelling.isEmpty() && (!spec.upTo() && theirs.size() - cancelling.size() < Math.min(spec.maxCount(), theirs.size())
				|| cancelling.stream().anyMatch(t -> mw.mustBeChosenByOpponent(mw.fieldCardDataOrNull(t), source.isSummon())));
	}

	/** Whether choosing the opposing card at {@code t} for {@code source} does nothing to it: it leaves, or cancels the effect. */
	boolean wastesAChoice(ForwardTarget t, CardData source) { return stepsOutWhenChosen(t) || cancelsWhatChooses(t, source); }

	/**
	 * Locates {@code card} on its controller's field and returns a {@link ForwardTarget} for it,
	 * or {@code null} if it is not currently on the field.
	 */
	private ForwardTarget enteringCardTarget(CardData card, boolean enteringIsP1) {
		List<CardData> fwds = enteringIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		int fi = fwds.indexOf(card);
		if (fi >= 0) return new ForwardTarget(enteringIsP1, fi, ForwardTarget.CardZone.FORWARD);
		CardData[] bkps = enteringIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
		for (int i = 0; i < bkps.length; i++) if (bkps[i] == card) return new ForwardTarget(enteringIsP1, i, ForwardTarget.CardZone.BACKUP);
		List<CardData> mons = enteringIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
		int mi = mons.indexOf(card);
		if (mi >= 0) return new ForwardTarget(enteringIsP1, mi, ForwardTarget.CardZone.MONSTER);
		return null;
	}

	/**
	 * Fires "a &lt;Type&gt; enters your opponent's field other than from their hand" watcher abilities
	 * (Remedi) on the opposite side from {@code enteringCard}. Each goes on the Stack with the
	 * entering card as its target, so effects like "break it" act on the entering card.
	 */
	private void fireEntersOpponentFieldNotFromHandWatchers(CardData enteringCard, boolean enteringIsP1) {
		boolean watcherIsP1 = !enteringIsP1;
		List<CardData> fwds = new ArrayList<>(watcherIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		CardData[]     bkps = watcherIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
		List<CardData> mons = new ArrayList<>(watcherIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData c : fwds) fireEntersOppNotFromHandWatcher(c, enteringCard, watcherIsP1);
		for (CardData c : bkps) if (c != null) fireEntersOppNotFromHandWatcher(c, enteringCard, watcherIsP1);
		for (CardData c : mons) fireEntersOppNotFromHandWatcher(c, enteringCard, watcherIsP1);
	}

	private void fireEntersOppNotFromHandWatcher(CardData watcher, CardData enteringCard, boolean watcherIsP1) {
		if (mw.lostAbilitiesCards.contains(watcher)) return;
		for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
			if (!fa.trigger().equals("enters opponent's field not from hand")) continue;
			if (!matchesEntersFieldSubject(fa.triggerCard(), enteringCard, watcher)) continue;
			// The self-sacrifice form (26-031H Cid Raines, 28-010R Jack Garland: "you may put [Self]
			// into the Break Zone. When you do so, break it / deal that Forward 9000 damage") goes
			// through the trigger layer with the entering card standing behind "it".
			if ("PutSelfIntoBzIfDoSo".equals(inlineShapeOf(fa.effectText()))) {
				executeWithEnteredCard(fa, watcher, watcherIsP1, enteringCard);
				continue;
			}
			// Otherwise the "if your opponent doesn't pay 《N》, [action]" form (Remedi) and a bare
			// action on the entering card (30-108R Lightning's "break that Forward") are wired, with
			// the entering card as their target; any other watcher stays dormant.
			if (!actsOnEnteringCard(fa.effectText(), watcher)) continue;
			executeWithEnteredCard(fa, watcher, watcherIsP1, enteringCard);
		}
	}

	/** True if the player identified by {@code oppIsP1} controls a card with {@link #FA_OPP_FORWARD_ETF_SUPPRESSED}. */
	private boolean oppSuppressesForwardEtf(boolean oppIsP1) {
		List<CardData> fwds = oppIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		CardData[]     bkps = oppIsP1 ? mw.p1BackupCards  : mw.p2BackupCards;
		List<CardData> mons = oppIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
		for (CardData c : fwds) if (!mw.lostAbilitiesCards.contains(c) && hasOppForwardEtfSuppression(c)) return true;
		for (CardData c : bkps) if (c != null && !mw.lostAbilitiesCards.contains(c) && hasOppForwardEtfSuppression(c)) return true;
		for (CardData c : mons) if (!mw.lostAbilitiesCards.contains(c) && hasOppForwardEtfSuppression(c)) return true;
		return false;
	}

	private static boolean hasOppForwardEtfSuppression(CardData card) {
		for (FieldAbility fa : card.fieldAbilities())
			if (FA_OPP_FORWARD_ETF_SUPPRESSED.matcher(fa.effectText()).find()) return true;
		return false;
	}

	/**
	 * Fires a card's own "When a &lt;Name&gt; Counter is placed on [Self]" abilities — 16-031R
	 * Scarlet, the corpus's one counter-placed trigger.
	 *
	 * <p>The trigger's subject is the counter rather than a card, so {@link AutoAbility#triggerCard()}
	 * holds "a Development Counter" and the counter's name is read back out of it. An ability whose
	 * name does not match the counter just placed is not this placement's trigger and does not fire.
	 *
	 * <p>Called from the single-card placement route, which is the only one that can put a counter
	 * on a named card: the mass routes beside it place one counter name across a whole field, and
	 * nothing in the corpus places a watched counter that way.
	 */
	void fireCounterPlacedWatchers(CardData card, String counterName) {
		if (card == null || counterName == null) return;
		Boolean side = mw.fieldSideOf(card);
		if (side == null) return;
		for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
			if (!fa.trigger().equals("counter placed")) continue;
			Matcher cm = FA_COUNTER_PLACED_SUBJECT.matcher(fa.triggerCard().trim());
			if (!cm.matches() || !cm.group("counter").trim().equalsIgnoreCase(counterName)) continue;
			executeAutoAbility(fa, card, side);
		}
	}

	/** The counter-placed trigger's subject — "a Development Counter". */
	private static final Pattern FA_COUNTER_PLACED_SUBJECT = Pattern.compile(
		"(?i)^(?:an?\\s+)?(?<counter>.+?)\\s+Counters?$"
	);

	/**
	 * Fires "{@code <Type>} enters your field" auto-abilities on other field cards owned by the
	 * same player as {@code enteringCard}. The watcher's {@link AutoAbility#triggerCard()} encodes
	 * the type subject (e.g. "a Monster", "a Forward", "a Character") which is matched against
	 * the entering card's type.
	 */
	private void fireEntersYourFieldWatchers(CardData enteringCard, boolean enteringIsP1) {
		List<CardData> fwds = new ArrayList<>(enteringIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		CardData[]     bkps = enteringIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
		List<CardData> mons = new ArrayList<>(enteringIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData c : fwds) fireEntersYourFieldWatcher(c, enteringCard, enteringIsP1);
		for (CardData c : bkps) if (c != null) fireEntersYourFieldWatcher(c, enteringCard, enteringIsP1);
		for (CardData c : mons) fireEntersYourFieldWatcher(c, enteringCard, enteringIsP1);
	}

	/**
	 * "When a Monster enters either player's field" — 23-103C Quina. Watchers on both sides, each
	 * resolving under its own controller.
	 */
	private void fireEntersEitherFieldWatchers(CardData enteringCard) {
		for (boolean watcherIsP1 : new boolean[] { true, false })
			for (CardData watcher : fieldCards(watcherIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
					if (fa.trigger().equals("enters either player's field")
							&& matchesEntersFieldSubject(fa.triggerCard(), enteringCard, watcher))
						executeAutoAbility(fa, watcher, watcherIsP1);
	}

	private void fireEntersYourFieldWatcher(CardData watcher, CardData enteringCard, boolean enteringIsP1) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
			// "enters your field other than from your hand" (30-108R Lightning); one that watches only itself
			// (2-015H Palom) has been asked with its own abilities.
			boolean notFromHand = fa.trigger().equals("enters your field not from hand")
					&& mw.enteredOtherThanFromHandThisTurn.contains(enteringCard) && !fa.triggerCard().equalsIgnoreCase(watcher.name());
			if (!notFromHand && !fa.trigger().equals("enters your field")) continue;
			if (!matchesEntersFieldSubject(fa.triggerCard(), enteringCard, watcher)) continue;
			// The arriving card stands as the trigger's subject for the whole resolution, so an
			// effect can name it alongside a target of its own — Noctis 18-139S. An effect about
			// that card alone (8-097H Jake's "that Forward gains +4000 power …", 30-082H Barbara's
			// grant) takes it as its target as it goes on the Stack (see enteringCardStackTarget).
			executeWithEnteredCard(fa, watcher, enteringIsP1, enteringCard);
		}
	}

	/**
	 * Fires "enters your field" watcher abilities that live on break-zone cards.
	 * Only abilities with {@link AutoAbility#bzConditionCard()} set are considered — plain
	 * field-watcher abilities on break-zone cards must not fire from there.
	 */
	private void fireEntersYourFieldBreakZoneWatchers(CardData enteringCard, boolean enteringIsP1) {
		List<CardData> bz = new ArrayList<>(enteringIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone());
		for (CardData c : bz) {
			for (AutoAbility fa : mw.effectiveAutoAbilities(c)) {
				if (!fa.trigger().equals("enters your field")) continue;
				if (fa.bzConditionCard().isEmpty()) continue;
				if (!matchesEntersFieldSubject(fa.triggerCard(), enteringCard, c)) continue;
				executeAutoAbility(fa, c, enteringIsP1);
			}
		}
	}

	/**
	 * Fires "enters opponent's field" watcher abilities that live on the opponent's field cards.
	 * Triggered when {@code enteringCard} (owned by {@code enteringIsP1}) enters the field;
	 * watchers on the opposite side use trigger {@code "enters opponent's field"}.
	 */
	private void fireEntersOpponentFieldWatchers(CardData enteringCard, boolean enteringIsP1) {
		boolean watcherIsP1 = !enteringIsP1;
		List<CardData> fwds = new ArrayList<>(watcherIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		CardData[]     bkps = watcherIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
		List<CardData> mons = new ArrayList<>(watcherIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData c : fwds) fireEntersOpponentFieldWatcher(c, enteringCard, watcherIsP1);
		for (CardData c : bkps) if (c != null) fireEntersOpponentFieldWatcher(c, enteringCard, watcherIsP1);
		for (CardData c : mons) fireEntersOpponentFieldWatcher(c, enteringCard, watcherIsP1);
	}

	private void fireEntersOpponentFieldWatcher(CardData watcher, CardData enteringCard, boolean watcherIsP1) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
			if (!fa.trigger().equals("enters opponent's field")) continue;
			if (!matchesEntersFieldSubject(fa.triggerCard(), enteringCard, watcher)) continue;
			// "dull it and Freeze it" (26-032L Charlotte) names no target of its own — "it" is the
			// card that entered, which becomes its target as it goes on the Stack. So do the "if
			// your opponent doesn't pay 《N》, [action]" form (4-035R Cid Randell), whose action is
			// applied to that card unless the opponent buys it off, and 10-052L Cid (FFBE)'s damage.
			if (actsOnEnteringCard(fa.effectText(), watcher)) {
				executeWithEnteredCard(settledOnArrival(fa), watcher, watcherIsP1, enteringCard);
				continue;
			}
			// A watcher that points at the entering card in some other way is left dormant rather
			// than run on the stack, where it has no target to point at — unless an inline shape
			// runs it with the entering card standing behind "that Forward": the self-sacrifice
			// form, and 20-102L Mira's "pay 《1》 and discard 1 Monster. When you do so, break that
			// Forward."
			String shape = AutoAbilityTriggers.inlineShapeOf(fa.effectText());
			if (REFERS_TO_ENTERING_CARD.matcher(fa.effectText()).find()
					&& !"PutSelfIntoBzIfDoSo".equals(shape) && !"PayAndDiscardWhenDoSo".equals(shape)) {
				mw.logEntry("[AutoAbility] " + watcher.name()
						+ " — not wired to act on the entering card; skipped");
				continue;
			}
			executeWithEnteredCard(fa, watcher, watcherIsP1, enteringCard);
		}
	}

	/**
	 * Runs {@code fa} with {@code enteringCard} standing as the card whose arrival fired it, as
	 * {@link #fireEntersYourFieldWatcher} does. The self-sacrifice payoffs name it as "it" or "that
	 * Forward" — see {@link #readSelfSacrificePayoff}.
	 */
	private void executeWithEnteredCard(AutoAbility fa, CardData watcher, boolean watcherIsP1,
			CardData enteringCard) {
		CardData previousEntered = mw.triggeringEnteredCard;
		mw.triggeringEnteredCard = enteringCard;
		try {
			executeAutoAbility(fa, watcher, watcherIsP1);
		} finally {
			mw.triggeringEnteredCard = previousEntered;
		}
	}

	/**
	 * A watcher sentence pointing at the card that just entered, rather than at something it
	 * chooses for itself. What such a sentence needs is the entering card preloaded as its target.
	 */
	private static final java.util.regex.Pattern REFERS_TO_ENTERING_CARD =
			java.util.regex.Pattern.compile("(?i)\\bthat\\s+(?:Forward|Character|Backup|Monster)\\b");

	/**
	 * Whether {@code text}, as the whole effect of one of {@code watcher}'s arrival watchers, acts on
	 * the card that arrived and nothing else: it names no target of its own, so that card is its
	 * target. Jake 8-097H's "that Forward gains …", Barbara 30-082H's "until the end of the turn, it
	 * gains …", Charlotte 26-032L's "dull it and Freeze it", the "if your opponent doesn't pay 《N》,
	 * [action]" form (Remedi, Cid Randell 4-035R), Cid (FFBE) 10-052L's damage and Lightning
	 * 30-108R's "break that Forward".
	 */
	private static boolean actsOnEnteringCard(String text, CardData watcher) {
		return ActionResolver.isTriggeredTargetAction(text)
				|| ActionResolver.isWatcherEnteringCardGrant(text, watcher)
				|| ActionResolver.isIfOppNotPayAction(text)
				|| ActionResolver.isEnteredUnpaidDamage(text)
				|| ActionResolver.isWatcherBreakEnteringForward(text, watcher);
	}

	/**
	 * {@code fa} with any choice its effect makes on how the card arrived settled now, while the
	 * arrival flags still describe that card: 10-052L Cid (FFBE)'s "If the Forward entered play
	 * without paying for its CP cost, deal it M damage instead." By the time the ability resolves off
	 * the Stack those flags have been put back, and every arrival would read as unpaid — as
	 * {@link #atDealer} rewrites a dealer payoff before it is pushed, and for the same reason.
	 */
	private AutoAbility settledOnArrival(AutoAbility fa) {
		String settled = ActionResolver.settleEnteredUnpaidDamage(fa.effectText(), !mw.lastCardWasCast);
		return settled == null ? fa : fa.withEffectText(settled);
	}

	/** The arrival watchers {@link #actsOnEnteringCard} is asked about. */
	private static final Set<String> ARRIVAL_WATCHER_TRIGGERS = Set.of(
			"enters your field", "enters opponent's field", "enters opponent's field not from hand");

	/** The attack and block watchers whose attacker or blocker {@link #attackerTarget} can stand as an effect's target. */
	private static final Set<String> ATTACK_WATCHER_TRIGGERS = Set.of(
			"other forward attacks", "filtered forward attacks", "filtered forward blocks");


	// =========================================================================================
	// Trigger-subject matching
	// =========================================================================================
	/**
	 * A subject ending in a cost or power bound: "… of cost 4 or less", "… of cost 1", "… with 8000
	 * power or less", "… of power 9000 or more". Group {@code base} is the rest of the subject.
	 */
	private static final Pattern SUBJECT_COST_OR_POWER = Pattern.compile(
			"(?i)^(?<base>.+?)\\s+(?:of\\s+cost\\s+(?<cost>\\d+)"
			+ "|with\\s+(?<power>\\d+)\\s+power|of\\s+power\\s+(?<power2>\\d+))"
			+ "(?:\\s+or\\s+(?<cmp>less|more))?$");

	/** "a Forward of your opponent" — group 1 is the subject without the side. */
	private static final Pattern SUBJECT_OF_YOUR_OPPONENT = Pattern.compile(
			"(?i)^(.+?)\\s+of\\s+your\\s+opponent$");

	/** "a Forward with 《LB》" — group 1 is the subject without the LB mark. */
	private static final Pattern SUBJECT_WITH_LB = Pattern.compile(
			"(?i)^(.+?)\\s+with\\s+《LB》$");

	/**
	 * "a Forward of an Element other than Water" (28-111H Yuna) — {@code base} is the subject without
	 * the exclusion, {@code elems} the Element or Elements it excludes.
	 */
	private static final Pattern SUBJECT_OF_ELEMENT_OTHER_THAN = Pattern.compile(
			"(?i)^(?<base>.+?)\\s+of\\s+an\\s+Element\\s+other\\s+than\\s+(?<elems>.+)$");

	/**
	 * Returns {@code true} if {@code enteringCard} matches the watcher's subject phrase.
	 * Compound disjunctive subjects ("X or a Y or a Card Name Z") produced by
	 * {@code CardData#expandMultiSubjectTriggers} are split on " or " and any matching
	 * sub-subject succeeds. A sub-subject may be:
	 * <ul>
	 *   <li>a bare card name ({@code "Yshe"}) — matched by {@link CardData#name()};</li>
	 *   <li>a type phrase ({@code "a Forward"}, {@code "a Character"}) — matched by card type;</li>
	 *   <li>a job phrase ({@code "a Job Warrior"}) — matched by {@link CardData#hasJob};</li>
	 *   <li>a card-name phrase ({@code "a Card Name Warrior"}) — matched by name/aliases.</li>
	 * </ul>
	 */
	/**
	 * "a Wind or Earth Forward other than Noctis" (18-139S) — an Element alternation sharing one
	 * type and one tail. Split on "or" as written, it came apart into "a Wind", which names no type
	 * and matched nothing, and "Earth Forward …": a Wind Forward never fired the trigger.
	 */
	private static final Pattern SUBJECT_ELEMENT_ALTERNATION = Pattern.compile(
			"(?i)^(?:an?\\s+)?(?<elems>(?:" + String.join("|", Elements.ALL) + ")"
			+ "(?:\\s*,\\s*|\\s+or\\s+)(?:(?:" + String.join("|", Elements.ALL) + ")(?:\\s*,\\s*|\\s+or\\s+))*"
			+ "(?:" + String.join("|", Elements.ALL) + "))\\s+(?<rest>(?:Forward|Backup|Character|Monster)s?\\b.*)$");

	private boolean matchesEntersFieldSubject(String subject, CardData enteringCard, CardData self) {
		if (subject == null || subject.isBlank()) return false;
		Matcher alt = SUBJECT_ELEMENT_ALTERNATION.matcher(subject.trim());
		if (alt.matches()) {
			for (String elem : alt.group("elems").split("(?i)\\s*,\\s*(?:or\\s+)?|\\s+or\\s+"))
				if (matchesSingleSubject("a " + elem.trim() + " " + alt.group("rest").trim(), enteringCard, self))
					return true;
			return false;
		}
		// "A or B other than X": the exclusion closes the whole list, not just its last item.
		Matcher listExcl = SUBJECT_LIST_OTHER_THAN.matcher(subject.trim());
		if (listExcl.matches()) {
			String tail = " other than " + listExcl.group("excl").trim();
			for (String part : SUBJECT_LIST_OR.split(listExcl.group("head")))
				if (matchesSingleSubject(part.trim() + tail, enteringCard, self)) return true;
			return false;
		}
		for (String part : SUBJECT_LIST_OR.split(subject)) {
			if (matchesSingleSubject(part.trim(), enteringCard, self)) return true;
		}
		return false;
	}

	/**
	 * "a Job Dragoon Forward or a Card Name Dragoon Forward other than Barbara" (30-082H), "a Job
	 * Ninja or a Card Name Ninja other than Edge" (11-045H), and Ayame 22-003R's Samurai twin. Split
	 * on "or" as written, the exclusion stayed on the last item, and each card — a Dragoon, a Ninja,
	 * a Samurai by Job — fired its own watcher on arriving. The head is greedy, so it ends at the
	 * last "other than" and an exclusion that itself reads "Light or Dark" is left whole.
	 */
	private static final Pattern SUBJECT_LIST_OTHER_THAN = Pattern.compile(
			"(?i)^(?<head>.+\\s+or\\s+(?!(?:less|more)\\b).+)\\s+other\\s+than\\s+(?<excl>.+)$");

	/**
	 * The "or" between two subjects of a list, and not the one in a bound: "a Forward of your
	 * opponent of cost 4 or less" (5-106R Black Knight) split there into an exact "of cost 4" and a
	 * card named "less", so the watcher fired only on cost 4. Grenade 5-008R's "with 8000 power or
	 * less", Zaghnal 7-070R's "of cost 6 or more" and four more printings read the same way.
	 */
	private static final Pattern SUBJECT_LIST_OR = Pattern.compile("(?i)\\s+or\\s+(?!(?:less|more)\\b)");

	/**
	 * @param self the card that owns the trigger (the "source"); used to resolve "other than
	 *             [self name]" as a reference to that specific instance rather than every copy
	 *             of the name. May be {@code null} when no source context is available.
	 */
	/**
	 * The Elements an "other than …" exclusion names, or {@code null} when it names something else.
	 *
	 * <p>Only the two-or-more form is read as Elements — "Light and Dark", "Light or Dark", the
	 * nineteen printings that spell it that way. A bare single Element name is deliberately left to
	 * the card-name reading, because the two are genuinely ambiguous there: "a Job Manikin other
	 * than Lightning" (Delusory Warlock 13-070C) and "a Category XIII Character other than
	 * Lightning" (Lightning 4-115L) both mean the character, and every printing that means the
	 * Element instead says "of an Element other than X".
	 */
	private static List<String> excludedElementsOrNull(String phrase) {
		List<String> names = elementNamesOrNull(phrase);
		return names != null && names.size() >= 2 ? names : null;
	}

	/** The Elements "Water" / "Light and Dark" / "Light or Dark" names, or {@code null} when any part is not an Element. */
	private static List<String> elementNamesOrNull(String phrase) {
		String[] parts = phrase.split("(?i)\\s+(?:and|or)\\s+");
		List<String> out = new ArrayList<>(parts.length);
		for (String part : parts) {
			String name = null;
			for (String e : Elements.ALL)
				if (e.equalsIgnoreCase(part.trim())) { name = e; break; }
			if (name == null) return null;
			out.add(name);
		}
		return out;
	}

	private boolean matchesSingleSubject(String subject, CardData enteringCard, CardData self) {
		if (subject.isEmpty()) return false;
		// A cost or power qualifier on any other subject — "a Forward of your opponent with 8000
		// power or less" (5-008R Grenade), "a Character of cost 6 or more" (7-070R), eight printings.
		// Without it the whole phrase fell through to the card-name match below and never fired.
		Matcher qualM = SUBJECT_COST_OR_POWER.matcher(subject);
		if (qualM.matches()) {
			if (!matchesSingleSubject(qualM.group("base").trim(), enteringCard, self)) return false;
			boolean orLess = "less".equalsIgnoreCase(qualM.group("cmp"));
			boolean exact  = qualM.group("cmp") == null;
			int value, bound;
			if (qualM.group("cost") != null) {
				value = enteringCard.cost();
				bound = Integer.parseInt(qualM.group("cost"));
			} else {
				boolean side = Boolean.TRUE.equals(mw.gameState.getIdentity().get(enteringCard));
				ForwardTarget at = enteringCardTarget(enteringCard, side);
				value = at != null ? mw.fieldForwardPower(side, at.zone(), at.idx()) : enteringCard.power();
				bound = Integer.parseInt(qualM.group("power") != null ? qualM.group("power") : qualM.group("power2"));
			}
			return exact ? value == bound : orLess ? value <= bound : value >= bound;
		}
		// "of your opponent" says only which side, which the trigger itself already says.
		Matcher sideM = SUBJECT_OF_YOUR_OPPONENT.matcher(subject);
		if (sideM.matches()) return matchesSingleSubject(sideM.group(1).trim(), enteringCard, self);
		// "a Forward with 《LB》" (30-048R Malebranche) — a card from the LB deck.
		Matcher lbM = SUBJECT_WITH_LB.matcher(subject);
		if (lbM.matches())
			return enteringCard.isLb() && matchesSingleSubject(lbM.group(1).trim(), enteringCard, self);
		// "a Forward of an Element other than Water" (28-111H Yuna). A Multi-Element card carrying
		// an excluded Element does not qualify. Must precede the "other than [Name]" arm, which
		// read "Water" as a card name and "a Forward of an Element" as a subject nothing matches.
		Matcher elemExclM = SUBJECT_OF_ELEMENT_OTHER_THAN.matcher(subject);
		if (elemExclM.matches()) {
			List<String> excluded = elementNamesOrNull(elemExclM.group("elems").trim());
			if (excluded != null) {
				if (!matchesSingleSubject(elemExclM.group("base").trim(), enteringCard, self)) return false;
				for (String e : excluded)
					if (mw.effectiveContainsElement(enteringCard, e)) return false;
				return true;
			}
		}
		// "a [X] other than [Name]" — match base subject but exclude the named card
		Matcher otherThanM = java.util.regex.Pattern.compile(
				"(?i)^(.+?)\\s+other\\s+than\\s+(.+)$").matcher(subject);
		if (otherThanM.matches()) {
			String excludeName = otherThanM.group(2).trim();
			if (!matchesSingleSubject(otherThanM.group(1).trim(), enteringCard, self)) return false;
			// "a Forward other than Light and Dark you control" — Elements, not a card name.
			List<String> excludedElements = excludedElementsOrNull(excludeName);
			if (excludedElements != null) {
				for (String e : excludedElements)
					if (mw.effectiveContainsElement(enteringCard, e)) return false;
				return true;
			}
			// "other than [self name]" refers to THIS specific card (the rule that a card naming
			// itself means only that instance), so exclude only the source — another copy of the
			// same name entering still qualifies.
			if (self != null && CardFilters.meetsCardNameFilter(self, excludeName))
				return enteringCard != self;
			return !CardFilters.meetsCardNameFilter(enteringCard, excludeName);
		}
		// "a Job X Forward/Backup/Monster/Character" — job + type (must precede plain "a Job X"). The
		// article is optional here and below: "1 or more Job Manikin Forwards" (18-032C Phantasmal Girl)
		// arrives with its count taken off.
		Matcher jobTypeM = java.util.regex.Pattern.compile(
				"(?i)^(?:an?\\s+)?Job\\s+(?<job>.+?)\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)$").matcher(subject);
		if (jobTypeM.matches())
			return mw.meetsJobFilterEffective(enteringCard, jobTypeM.group("job").trim())
				&& meetsSubjectTypeFilter(enteringCard, jobTypeM.group("type"));
		// "a Category X Forward/Backup/Monster/Character" — category + type
		Matcher catTypeM = java.util.regex.Pattern.compile(
				"(?i)^(?:an?\\s+)?Category\\s+(?<cat>.+?)\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)$").matcher(subject);
		if (catTypeM.matches())
			return CardFilters.meetsCategoryFilter(enteringCard, catTypeM.group("cat").trim())
				&& meetsSubjectTypeFilter(enteringCard, catTypeM.group("type"));
		// "a [Element] Forward/Backup/Monster/Character" — element + type (includes Multi-Element)
		Matcher elemTypeM = java.util.regex.Pattern.compile(
				"(?i)^(?:an?\\s+)?(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element)\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)$").matcher(subject);
		if (elemTypeM.matches())
			return mw.effectiveContainsElement(enteringCard, elemTypeM.group("elem"))
				&& meetsSubjectTypeFilter(enteringCard, elemTypeM.group("type"));
		// "a Fire Job Primal" — element + job, any type (the beast-tribe Backups, 14-001C Amalj'aa and
		// its five siblings).
		Matcher elemJobM = java.util.regex.Pattern.compile(
				"(?i)^an?\\s+(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Job\\s+(?<job>.+)$").matcher(subject);
		if (elemJobM.matches())
			return mw.effectiveContainsElement(enteringCard, elemJobM.group("elem"))
				&& mw.meetsJobFilterEffective(enteringCard, elemJobM.group("job").trim());
		// "a Job X" / "an Job X" — match by job (any type)
		Matcher jobM = java.util.regex.Pattern.compile(
				"(?i)^an?\\s+Job\\s+(?<job>.+)$").matcher(subject);
		if (jobM.matches()) return mw.meetsJobFilterEffective(enteringCard, jobM.group("job").trim());
		// "a Card Name X Forward" — name and type (1-213S Tidus's "the Forward Card Name Yuna"). Tried
		// only when the name part names the card, so a card whose own name ends in a type word
		// still falls through to the plain name arm below.
		Matcher nameTypeM = java.util.regex.Pattern.compile(
				"(?i)^(?:an?\\s+)?Card\\s+Name\\s+(?<name>.+?)\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)$").matcher(subject);
		if (nameTypeM.matches() && CardFilters.meetsCardNameFilter(enteringCard, nameTypeM.group("name").trim()))
			return meetsSubjectTypeFilter(enteringCard, nameTypeM.group("type"));
		// "a Card Name X", or "Card Name Lugae" bare (5-045H Barnabas) — match by card name or alias
		Matcher nameM = java.util.regex.Pattern.compile(
				"(?i)^(?:an?\\s+)?Card\\s+Name\\s+(?<name>.+)$").matcher(subject);
		if (nameM.matches()) return CardFilters.meetsCardNameFilter(enteringCard, nameM.group("name").trim());
		// "a [Type]" — match by card type
		String s = subject.toLowerCase(java.util.Locale.ROOT).replaceAll("^(?:a|an)\\s+", "");
		switch (s) {
			case "monster", "monsters"     -> { return enteringCard.countsAsMonster(); }
			case "forward", "forwards"     -> { return wasForward(enteringCard); }
			// 26-102C Blue Mage, of one that has left the field.
			case "monster that is also a forward" -> { return enteringCard.countsAsMonster() && wasForward(enteringCard); }
			case "backup", "backups"       -> { return enteringCard.isBackup(); }
			case "summon", "summons"       -> { return enteringCard.isSummon(); }
			case "character", "characters" -> { return enteringCard.isForward() || enteringCard.isBackup() || enteringCard.isMonster(); }
		}
		// Bare card name (e.g. "Yshe") — exact name or alias match
		return CardFilters.meetsCardNameFilter(enteringCard, subject);
	}

	/**
	 * Whether {@code c} is a Forward by its type or as a Monster or Backup acting as one, or was one as it
	 * left the field ({@link MainWindow#forwardsOnLeaving}).
	 */
	private boolean wasForward(CardData c) { return isForwardOnField(c) || mw.forwardsOnLeaving.contains(c); }

	/** Whether {@code c} is a Forward by its type, or a Monster or Backup acting as one on either field. */
	private boolean isForwardOnField(CardData c) { return c.isForward() || mw.sourceIsActingForward(c); }

	private boolean meetsSubjectTypeFilter(CardData c, String type) {
		return switch (type.toLowerCase(java.util.Locale.ROOT).replaceAll("s$", "")) {
			case "forward"   -> wasForward(c);
			case "backup"    -> c.isBackup();
			case "monster"   -> c.countsAsMonster();
			case "character" -> c.isForward() || c.isBackup() || c.isMonster();
			default          -> false;
		};
	}

	private static final java.util.regex.Pattern OTHER_FORWARD_SUBJECT_WITH_NAME =
			java.util.regex.Pattern.compile(
				"(?i)^a\\s+Forward\\s+other\\s+than\\s+(?<name>.+?)\\s+you\\s+control$");

	/**
	 * Returns true when {@code attacker} matches "a Forward other than [excluded] you control", or
	 * the unrestricted "a Forward you control" (Cloud 1-187S), which excludes nobody — the carrier
	 * attacking answers its own subject.
	 */
	private boolean matchesOtherForwardSubject(String triggerCard, CardData attacker, boolean isP1) {
		boolean forward = attacker.isForward() || mw.actsAsForward(attacker, isP1);
		if (CardData.ANY_OWN_FORWARD_SUBJECT.matcher(triggerCard.trim()).matches())
			return forward;
		java.util.regex.Matcher m = OTHER_FORWARD_SUBJECT_WITH_NAME.matcher(triggerCard);
		if (!m.matches()) return false;
		String excludedName = m.group("name").trim();
		return forward && !CardFilters.meetsCardNameFilter(attacker, excludedName);
	}

	/**
	 * Returns true when {@code attacker} satisfies a {@link CardData#FILTER_FORWARD_SUBJECT}
	 * subject — "[a | N or more] Job X [or a Card Name Y] [Forward(s)] [other than Z] you control".
	 */
	private boolean matchesFilteredForwardSubject(String triggerCard, CardData attacker, boolean isP1) {
		Matcher am = CardData.ATTRIBUTE_FORWARD_SUBJECT.matcher(triggerCard.trim());
		if (am.matches()) {
			// A Monster or Backup acting as a Forward attacks as one.
			if (!attacker.isForward() && !mw.actsAsForward(attacker, isP1)) return false;
			if (am.group("trait") != null)
				return mw.effectiveCardHasTrait(attacker, isP1, MainWindow.traitFromName(am.group("trait")));
			ForwardTarget slot = mw.findFieldSlot(attacker, isP1);
			return slot != null
					&& mw.fieldForwardPower(isP1, slot.zone(), slot.idx()) >= Integer.parseInt(am.group("power"));
		}
		Matcher em = CardData.ELEMENT_FORWARD_SUBJECT.matcher(triggerCard.trim());
		if (em.matches()) {
			if (!attacker.isForward() && !mw.actsAsForward(attacker, isP1)) return false;
			String exclude = em.group("exclude");
			if (exclude != null && CardFilters.meetsCardNameFilter(attacker, exclude.trim())) return false;
			for (String elem : em.group("elems").split("(?i)\\s+or\\s+"))
				if (mw.effectiveContainsElement(attacker, elem.trim())) return true;
			return false;
		}
		java.util.regex.Matcher m = CardData.FILTER_FORWARD_SUBJECT.matcher(triggerCard);
		if (!m.matches()) return false;
		// "…Forwards…" restricts the trigger to actual Forwards; without the noun any attacking
		// card type qualifies, which is what the plain "a Job X you control" subjects expect.
		if (m.group("fwdnoun") != null && !attacker.isForward() && !mw.actsAsForward(attacker, isP1)) return false;
		String exclude = m.group("exclude");
		if (exclude != null && CardFilters.meetsCardNameFilter(attacker, exclude.trim())) return false;
		String type1 = m.group("type1").trim();
		String val1  = m.group("val1").trim();
		String type2 = m.group("type2") != null ? m.group("type2").trim() : null;
		String val2  = m.group("val2")  != null ? m.group("val2").trim()  : null;
		return meetsSubjectFilter(attacker, type1, val1)
				|| type2 != null && meetsSubjectFilter(attacker, type2, val2);
	}

	/**
	 * {@link #matchesFilteredForwardSubject} for {@code watcher}'s ability, whose subject may also name
	 * the watcher itself: "Ignis or a Card Name Noctis you control" (18-133S).
	 */
	private boolean matchesWatchedForwardSubject(String triggerCard, CardData watcher, CardData mover, boolean isP1) {
		if (matchesFilteredForwardSubject(triggerCard, mover, isP1)) return true;
		if (CardData.FILTER_FORWARD_SUBJECT.matcher(triggerCard).matches()) return false;
		Matcher m = CardData.SELF_OR_FILTER_FORWARD_SUBJECT.matcher(triggerCard.trim());
		return m.matches() && m.group("self").trim().equalsIgnoreCase(watcher.name())
				&& (mover == watcher || matchesFilteredForwardSubject(m.group("rest"), mover, isP1));
	}

	/** {@code card} against one "Job X", "Card Name X" or "Category X" filter of an attack subject. */
	private boolean meetsSubjectFilter(CardData card, String type, String value) {
		if (type.equalsIgnoreCase("Job"))      return mw.meetsJobFilterEffective(card, value);
		if (type.equalsIgnoreCase("Category")) return mw.meetsCategoryFilter(card, value);
		return CardFilters.meetsCardNameFilter(card, value);
	}

	/**
	 * True when {@code triggerCard} uses the "N or more …" count form, which describes the attack
	 * declaration as a whole rather than an individual attacker.
	 */
	private static boolean isCountFormSubject(String triggerCard) {
		java.util.regex.Matcher m = CardData.FILTER_FORWARD_SUBJECT.matcher(triggerCard);
		return m.matches() && m.group("count") != null;
	}


	// =========================================================================================
	// Attack, block and party triggers
	// =========================================================================================
	/** One count-form watcher ability that has already fired for the current attack declaration. */
	private record DeclarationFire(CardData watcher, AutoAbility ability) {}

	final Set<DeclarationFire> firedThisDeclaration = new HashSet<>();
	private int     lastDeclarationSeen   = -1;
	private boolean lastDeclarationWasP1;

	/**
	 * Resets the once-per-declaration guard when a new attack declaration begins. Attack triggers
	 * fire once per attacker, so the declaration counter (bumped at each declaration site before
	 * any trigger runs) is what distinguishes "next member of the same party" from "a new attack".
	 */
	private void startAttackDeclarationScope(boolean isP1) {
		int decl = mw.turn(isP1).attackDeclarationsThisTurn;
		if (decl != lastDeclarationSeen || isP1 != lastDeclarationWasP1) {
			firedThisDeclaration.clear();
			lastDeclarationSeen  = decl;
			lastDeclarationWasP1 = isP1;
		}
	}

	/** "this Forward" and friends — a self-reference spelled without the card's name. */
	private static final Pattern DAMAGE_TO_OPPONENT_SUBJECT_SELF =
			Pattern.compile("(?i)^this\\s+(?:forward|backup|monster|character)$");

	void triggerAutoAbilitiesForDealsDamageToOpponent(CardData attacker, boolean attackerIsP1) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(attacker)) {
				// The same self-reference triggerAutoAbilitiesForAttack accepts, and for the same
				// reason: a granted ability spells its subject "this Forward" rather than naming a
				// card, so the name test alone drops it. Ninja 27-104C hands out "When this Forward
				// deals damage to your opponent, draw 1 card."; without this the grant landed and
				// then sat inert. No further identity check is needed — effectiveAutoAbilities has
				// already scoped this list to the attacking card.
				if (!fa.triggerCard().equalsIgnoreCase(attacker.name())
						&& !DAMAGE_TO_OPPONENT_SUBJECT_SELF.matcher(fa.triggerCard().trim()).matches()) continue;
				if (fa.trigger().equals("deals damage to opponent")
						|| fa.trigger().equals("deals damage to opponent or forward"))
					executeAutoAbility(fa, attacker, attackerIsP1);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/** "When a party you control deals damage to your opponent" — 5-121R Andoria, 12-053C Boko, 17-081H Lyse. */
	private static final Pattern DAMAGE_TO_OPPONENT_PARTY_WATCHER =
			Pattern.compile("(?i)^a\\s+party\\s+you\\s+control$");

	/**
	 * A filter over the controller's own cards watching them deal damage to the opponent: "a Forward
	 * you control" (7-006R Varuna), "1 or more Job Ninja or Card Name Ninja you control" (23-054C
	 * Yuffie). Group {@code filter} is the subject without its count or article.
	 */
	private static final Pattern DAMAGE_TO_OPPONENT_FILTER_WATCHER =
			Pattern.compile("(?i)^(?:1\\s+or\\s+more|an?)\\s+(?<filter>.+?)\\s+you\\s+control$");

	/**
	 * Fires the "deals damage to your opponent" watchers on {@code dealersAreP1}'s field for one hit
	 * {@code dealers} have just landed: an unblocked attacker, or every member of an unblocked party,
	 * which deals its point of damage together. A watcher fires once for the hit, however many of
	 * the dealers its subject covers. The dealers' own "When [Self] deals damage" abilities are
	 * {@link #triggerAutoAbilitiesForDealsDamageToOpponent}'s.
	 */
	void triggerWatchersForDamageToOpponent(List<CardData> dealers, boolean dealersAreP1, boolean byParty) {
		withBatch(() -> {
			for (CardData watcher : fieldCards(dealersAreP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
					if (!fa.trigger().equals("deals damage to opponent")) continue;
					String subject = fa.triggerCard().trim();
					if (DAMAGE_TO_OPPONENT_PARTY_WATCHER.matcher(subject).matches()) {
						if (byParty) executeAutoAbility(fa, watcher, dealersAreP1);
						continue;
					}
					Matcher fm = DAMAGE_TO_OPPONENT_FILTER_WATCHER.matcher(subject);
					if (!fm.matches()) continue;
					String filter = "a " + fm.group("filter").trim();
					for (CardData dealer : dealers)
						if (matchesEntersFieldSubject(filter, dealer, watcher)) {
							executeAutoAbility(fa, watcher, dealersAreP1);
							break;
						}
				}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "When [Self] deals damage to your opponent or to a Forward" (10-001H Ignacio, 7-013R
	 * Berserker, 7-018L Lann) for damage {@code dealer} has just dealt to a Forward of
	 * {@code damagedIsP1}'s, in battle or with an ability — once per damage instance, broken or not.
	 * Not Breaktouch's "deals damage to forward", whose payoff acts on the damaged card and which
	 * {@code DamageResolver} resolves itself.
	 */
	void triggerAutoAbilitiesForDealsDamageToForward(CardData dealer, boolean dealerIsP1, boolean damagedIsP1) {
		if (dealer == null) return;
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(dealer)) {
				if (!fa.trigger().equals("deals damage to opponent or forward")) continue;
				if (!fa.triggerCard().equalsIgnoreCase(dealer.name())
						&& !DAMAGE_TO_OPPONENT_SUBJECT_SELF.matcher(fa.triggerCard().trim()).matches()) continue;
				executeAutoAbility(fa, dealer, dealerIsP1);
			}
			// Watchers on the dealer's side — 20-014R Tifa's "a Category VII Character you control
			// deals damage to a Forward opponent controls".
			if (damagedIsP1 == dealerIsP1) return;
			for (CardData watcher : fieldCards(dealerIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
					if (!fa.trigger().equals("watched character deals damage to forward")) continue;
					String subject = fa.triggerCard().replaceFirst("(?i)\\s+you\\s+control$", "").trim();
					if (matchesEntersFieldSubject(subject, dealer, watcher)) executeAutoAbility(fa, watcher, dealerIsP1);
				}
		});
		mw.showStackWindowIfNeeded();
	}

	void triggerAutoAbilitiesForPrimedInto(CardData primingCard, CardData primedCard, boolean primedCardIsP1) {
		withBatch(() -> primedInto(primingCard, primedCard)
				.forEach(p -> executeAutoAbility(p.ability(), p.source(), primedCardIsP1)));
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "When [subject] is priming" abilities on {@code primingCard}'s controller's field.
	 *
	 * <p>Priming does not use the stack, so nothing downstream would ever see it — this is called
	 * from the two sites where a prime completes, alongside the "primed into" dispatch that watches
	 * the other end of the same act.
	 *
	 * <p>{@code primingCard} watches beside the cards on the field: the row holds the card on top of
	 * it by now, and its ability was still live at the instant it paid.
	 */
	void triggerAutoAbilitiesForPriming(CardData primingCard, boolean isP1) {
		withBatch(() -> watchingPriming(primingCard, isP1).forEach(w -> executeAutoAbility(w.ability(), w.source(), isP1)));
		mw.showStackWindowIfNeeded();
	}

	/** An auto ability and the card it is on. */
	record SourcedAuto(CardData source, AutoAbility ability) {}

	/** What priming {@code primingCard} into {@code primedCard} would trigger for {@code isP1}, its controller. */
	List<SourcedAuto> triggeredByPriming(CardData primingCard, CardData primedCard, boolean isP1) {
		List<SourcedAuto> out = new ArrayList<>(primedInto(primingCard, primedCard));
		out.addAll(watchingPriming(primingCard, isP1));
		return out;
	}

	private List<SourcedAuto> primedInto(CardData primingCard, CardData primedCard) {
		return mw.effectiveAutoAbilities(primedCard).stream()
				.filter(fa -> fa.trigger().equals("primed into") && fa.triggerCard().equalsIgnoreCase(primingCard.name()))
				.map(fa -> new SourcedAuto(primedCard, fa)).toList();
	}

	private List<SourcedAuto> watchingPriming(CardData primingCard, boolean isP1) {
		List<CardData> watchers = new ArrayList<>();
		watchers.add(primingCard);
		for (CardData c : fieldCards(isP1)) if (c != primingCard) watchers.add(c);

		List<SourcedAuto> out = new ArrayList<>();
		for (CardData watcher : watchers)
			for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
				if (fa.trigger().equals("is priming") && matchesPrimingSubject(fa.triggerCard(), watcher, primingCard))
					out.add(new SourcedAuto(watcher, fa));
		return out;
	}

	/**
	 * Returns true when {@code priming} satisfies an "is priming" trigger's subject.
	 *
	 * <p>Shares the reading {@link #matchesChosenSubject} uses: a part naming the watcher itself is
	 * matched by <em>identity</em> — a card naming itself means that copy, so a second Dion priming
	 * must not fire the first one's ability — while every other part is a filter over the priming
	 * card. Both printed shapes are disjunctions ("Dion or a Character you control"), whose second
	 * half subsumes the first; the identity reading is what keeps the halves from disagreeing when
	 * a card of the same name primes on the same field.
	 */
	private boolean matchesPrimingSubject(String subject, CardData watcher, CardData priming) {
		if (subject == null || subject.isBlank()) return priming == watcher;
		for (String rawPart : subject.trim().split("(?i)\\s+or\\s+")) {
			String part = TRIGGER_SUBJECT_CTRL.matcher(rawPart.trim()).replaceFirst("").trim();
			if (part.isEmpty()) continue;
			if (CardFilters.meetsCardNameFilter(watcher, part)) {
				if (priming == watcher) return true;
				continue;
			}
			if (matchesSingleSubject(part, priming, watcher)) return true;
		}
		return false;
	}

	/**
	 * Breaktouch proper: "break it." and nothing else, as the whole effect of a "deals damage to a
	 * Forward" trigger — Tonberry 19-097C and its two reprints. 17-082R Lich prints it as "break
	 * that Forward.", the damaged Forward all the same.
	 *
	 * <p>The break used to be the <em>fallback</em> for that trigger, taken by anything the damaged-
	 * card path did not claim. Only three shapes are printed, and the third is Gulool Ja Ja 27-007H's
	 * choice — which was therefore breaking the Forward it damaged, a Breaktouch it does not have.
	 * Naming the effect is what confines the break to the cards that print it.
	 */
	static final Pattern FA_BREAKTOUCH_BREAK_IT =
			Pattern.compile("(?i)^break\\s+(?:it|that\\s+Forward)\\s*[.!]?$");

	/**
	 * "choose 1 Forward opponent controls other than that Forward. Deal it the same amount of
	 * damage." — Gulool Ja Ja 27-007H, the echo half of a "deals damage to a Forward" trigger.
	 *
	 * <p>Neither of the two things this sentence points at is in the text: "that Forward" is the
	 * card the trigger just damaged, and "the same amount" is how much it took. Both are facts of
	 * the event, so {@code DamageResolver} substitutes them and hands the result to the ordinary
	 * chain rather than a parser here reinventing the choice and the damage.
	 * Group: {@code head} — the selection with the pronoun exclusion still to be filled in.
	 */
	static final Pattern FA_DAMAGE_ECHO_TO_OTHER_FORWARD = Pattern.compile(
		"(?i)^(?<head>choose\\s+1\\s+Forward\\s+(?:your\\s+)?opponent\\s+controls)\\s+other\\s+than\\s+" +
		"that\\s+Forward[.,]\\s+Deal\\s+it\\s+the\\s+same\\s+amount\\s+of\\s+damage\\s*[.!]?$"
	);

	/** "this Forward" and friends — a self-reference spelled without the card's name. */
	private static final Pattern ATTACK_SUBJECT_SELF =
			Pattern.compile("(?i)^this\\s+(?:forward|backup|monster|character)$");

	/** A triggered ability's effect, with the card it belongs to — the source its choice is made for. */
	record TriggeredEffect(CardData source, String effectText) {}

	/**
	 * The effects that trigger when {@code card} attacks alone for {@code isP1}: its own "When …
	 * attacks" abilities, and "When 1 or more Forwards you control attack" on the cards of its side —
	 * the first two walks {@link #triggerAutoAbilitiesForAttack} makes, read without firing them, for
	 * the CPU foreseeing what an attack brings with it. The filtered watchers are left out.
	 */
	List<TriggeredEffect> attackEffects(CardData card, boolean isP1) {
		List<TriggeredEffect> out = new ArrayList<>();
		if (!mw.lostAbilitiesCards.contains(card))
			for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
				if (!fa.triggerCard().equalsIgnoreCase(card.name())
						&& !ATTACK_SUBJECT_SELF.matcher(fa.triggerCard().trim()).matches()) continue;
				if (!fa.trigger().equals("party attacks") && fa.trigger().contains("attack"))
					out.add(new TriggeredEffect(card, fa.effectText()));
			}
		List<CardData> side = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		side.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData c : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (c != null) side.add(c);
		for (CardData c : side) {
			if (mw.lostAbilitiesCards.contains(c)) continue;
			for (AutoAbility fa : mw.effectiveAutoAbilities(c))
				if (fa.trigger().equals("attack")) out.add(new TriggeredEffect(c, fa.effectText()));
		}
		return out;
	}

	/** {@code card}'s own effects that trigger when it blocks — what {@link #triggerAutoAbilitiesForBlock} fires. */
	List<String> blockEffects(CardData card) {
		return ownEffects(card, Set.of("blocks", "attacks or blocks", "blocks or is blocked"));
	}

	/** {@code card}'s own effects that trigger when it is blocked — what {@link #triggerAutoAbilitiesForIsBlocked} fires. */
	List<String> isBlockedEffects(CardData card) {
		return ownEffects(card, Set.of("is blocked", "blocks or is blocked", "is blocked or chosen by opponent's ability"));
	}

	private List<String> ownEffects(CardData card, Set<String> triggers) {
		if (card == null || mw.lostAbilitiesCards.contains(card)) return List.of();
		List<String> out = new ArrayList<>();
		for (AutoAbility fa : mw.effectiveAutoAbilities(card))
			if (fa.triggerCard().equalsIgnoreCase(card.name()) && triggers.contains(fa.trigger())) out.add(fa.effectText());
		return out;
	}

	void triggerAutoAbilitiesForAttack(CardData card, boolean isP1) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
				// A granted ability spells its subject "this Forward" instead of naming a card, so
				// the name test alone drops it: effectiveAutoAbilities hands this loop the abilities
				// the card was given as well as the ones it prints, and Ellone 27-020R's "When this
				// Forward attacks, draw 1 card." never fired for want of this. No further identity
				// check is needed — every ability in this list is already the attacking card's, the
				// same reasoning matchesChosenSubject and matchesDamagedSubject spell out for the
				// walks that do have to tell watcher from subject.
				if (!fa.triggerCard().equalsIgnoreCase(card.name())
						&& !ATTACK_SUBJECT_SELF.matcher(fa.triggerCard().trim()).matches()) continue;
				// "party attacks" contains "attack" too, but it belongs to triggerAutoAbilitiesForPartyAttack,
				// which checks the party's make-up. Firing it here as well skipped that check: 12-044R
				// Shikaree X dealt 3 twice when X, Y and Z attacked together, and Lenne 2-142R fired
				// when she attacked alone.
				if (fa.trigger().equals("party attacks")) continue;
				if (fa.trigger().contains("attack")) executeAutoAbility(fa, card, isP1);
			}
			// "When 1 or more Forwards you control attack" — fires on any controller field card
			List<CardData> fwds = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
			for (CardData c : fwds)
				for (AutoAbility fa : mw.effectiveAutoAbilities(c))
					if (fa.trigger().equals("attack")) executeAutoAbility(fa, c, isP1);
			List<CardData> monsters = new ArrayList<>(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
			for (CardData c : monsters)
				for (AutoAbility fa : mw.effectiveAutoAbilities(c))
					if (fa.trigger().equals("attack")) executeAutoAbility(fa, c, isP1);
			CardData[] bkps = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
			for (CardData c : bkps)
				if (c != null)
					for (AutoAbility fa : mw.effectiveAutoAbilities(c))
						if (fa.trigger().equals("attack")) executeAutoAbility(fa, c, isP1);
			// "When a Forward opponent controls attacks" (Babus 4-042C, Leyak 5-071R, Scorpion Sentinel
			// 25-071R) — a watcher on the defending side. It goes on the Stack as the watcher's own
			// ability, so "opponent" in its effect is the attacker's side.
			{
				List<CardData> defenders = new ArrayList<>(isP1 ? mw.p2ForwardCards : mw.p1ForwardCards);
				for (CardData c : isP1 ? mw.p2BackupCards : mw.p1BackupCards) if (c != null) defenders.add(c);
				defenders.addAll(isP1 ? mw.p2MonsterCards : mw.p1MonsterCards);
				for (CardData watcherCard : defenders)
					for (AutoAbility fa : mw.effectiveAutoAbilities(watcherCard))
						if (fa.trigger().equals("opponent forward attacks")) executeAutoAbility(fa, watcherCard, !isP1);
			}
			// "When a Forward [other than watcherCard] you control attacks" — watcher on same-side field
			// cards of every row (7-033R Snow is a Backup). On the Stack as the watcher's own ability,
			// with the attacker as the card whose event fired it: "it gains +1000 power" (1-187S Cloud)
			// is the attacker, which goes on the Stack as that entry's target (see attackerTarget).
			if (card.isForward() || mw.actsAsForward(card, isP1)) {
				List<CardData> watchers = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
				for (CardData c : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (c != null) watchers.add(c);
				watchers.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
				for (CardData watcherCard : watchers) {
					if (mw.lostAbilitiesCards.contains(watcherCard)) continue;
					for (AutoAbility fa : mw.effectiveAutoAbilities(watcherCard)) {
						if (!fa.trigger().equals("other forward attacks")) continue;
						if (!matchesOtherForwardSubject(fa.triggerCard(), card, isP1)) continue;
						executeAutoAbility(fa, watcherCard, isP1, false, card);
					}
				}
			}
			// "When a Job X or Card Name Y you control attacks" — filtered watcher on all same-side cards
			{
				startAttackDeclarationScope(isP1);
				List<CardData> allWatchers = new ArrayList<>();
				for (CardData c : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards) allWatchers.add(c);
				for (CardData c : isP1 ? mw.p1BackupCards  : mw.p2BackupCards)  if (c != null) allWatchers.add(c);
				for (CardData c : isP1 ? mw.p1MonsterCards : mw.p2MonsterCards) allWatchers.add(c);
				for (CardData watcherCard : allWatchers) {
					if (mw.lostAbilitiesCards.contains(watcherCard)) continue;
					for (AutoAbility fa : mw.effectiveAutoAbilities(watcherCard)) {
						if (!fa.trigger().equals("filtered forward attacks")) continue;
						if (!matchesWatchedForwardSubject(fa.triggerCard(), watcherCard, card, isP1)) continue;
						// A count-form subject ("1 or more …") is one event for the whole declaration:
						// a party of three qualifying attackers still fires it once. This method runs
						// per attacker, so the second and later members must be dropped here.
						if (isCountFormSubject(fa.triggerCard())
								&& !firedThisDeclaration.add(new DeclarationFire(watcherCard, fa)))
							continue;
						executeAutoAbility(fa, watcherCard, isP1, false, card);
					}
				}
			}
			// ICB specialText — "When [name] attacks, [effect]" granted by conditional field boosts
			// (12-111R Vayne, 9-101R Adel (VIII)). Read as an auto ability and fired as the card's own,
			// so it goes on the Stack, and an optional or "when you do so" effect is offered as it
			// resolves rather than read as one sentence.
			List<CardData> icbOwners = new ArrayList<>();
			for (CardData c : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards) icbOwners.add(c);
			for (CardData c : isP1 ? mw.p1BackupCards  : mw.p2BackupCards)  if (c != null) icbOwners.add(c);
			for (CardData c : isP1 ? mw.p1MonsterCards : mw.p2MonsterCards) icbOwners.add(c);
			for (CardData owner : icbOwners) {
				if (mw.lostAbilitiesCards.contains(owner)) continue;
				for (IfControlBoost icb : owner.ifControlBoosts()) {
					if (icb.specialText().isEmpty()) continue;
					if (!icb.appliesToCard(card, owner, mw.actsAsForward(card, isP1), mw.jobsNow(card))
							|| !mw.categoryStands(icb, card)) continue;
					if (!mw.icbConditionsMetFor(icb, isP1, owner)) continue;
					String special = icb.specialText().trim();
					if (!ICB_WHEN_ATTACKS.matcher(special).find()) continue;
					List<AutoAbility> granted = CardData.parseAutoAbilities(special);
					if (granted.isEmpty()) {
						mw.logEntry("[AutoAbility] Unrecognized ICB specialText attack ability: " + special);
						continue;
					}
					for (AutoAbility fa : granted)
						if (fa.trigger().contains("attack") && !fa.trigger().equals("party attacks"))
							executeAutoAbility(fa, card, isP1);
				}
			}
		});
		mw.showStackWindowIfNeeded();
	}

	void triggerAutoAbilitiesForBlock(CardData card, boolean isP1) {
		mw.blockedThisTurn.add(card);
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
				if (!fa.triggerCard().equalsIgnoreCase(card.name())) continue;
				String t = fa.trigger();
				if (t.equals("blocks") || t.equals("attacks or blocks") || t.equals("blocks or is blocked"))
					executeAutoAbility(fa, card, isP1);
			}
			// "When a Category VII Forward you control blocks" (8-143S Cloud), with the blocker as the
			// card whose event fired it.
			for (CardData watcher : fieldCards(isP1)) {
				if (mw.lostAbilitiesCards.contains(watcher)) continue;
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
					if (fa.trigger().equals("filtered forward blocks")
							&& matchesWatchedForwardSubject(fa.triggerCard(), watcher, card, isP1))
						executeAutoAbility(fa, watcher, isP1, false, card);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	void triggerAutoAbilitiesForIsBlocked(CardData card, boolean isP1) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
				if (!fa.triggerCard().equalsIgnoreCase(card.name())) continue;
				String t = fa.trigger();
				// The combat half of Ifrit (XVI) 26-003R's compound trigger; its other half is
				// fired by triggerAutoAbilitiesForChosenByOpponentAbility.
				if (t.equals("is blocked") || t.equals("blocks or is blocked")
						|| t.equals("is blocked or chosen by opponent's ability"))
					executeAutoAbility(fa, card, isP1);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "party attacks" field abilities on every card the controller has on the field,
	 * filtering by any party-composition requirements encoded in the {@link AutoAbility}.
	 *
	 * @param partyMembers the CardData objects that are attacking in the party
	 */
	void triggerAutoAbilitiesForPartyAttack(boolean isP1, List<CardData> partyMembers) {
		// Record the attacking party so "all Forwards in that party" followups can act on it
		// when their auto-ability resolves off the stack (see applyCurrentPartyForwardsPowerBoost).
		if (isP1) mw.p1Turn.currentPartyAttackers = new ArrayList<>(partyMembers);
		else      mw.p2Turn.currentPartyAttackers = new ArrayList<>(partyMembers);
		withBatch(() -> {
			for (CardData card : fieldCards(isP1)) {
				for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
					if (!fa.trigger().equals("party attacks")) continue;
					if (!partyAttackMatchesFilter(fa, partyMembers)) continue;
					executeAutoAbility(fa, card, isP1);
				}
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Returns true when the party composition satisfies all filter fields of a "party attacks"
	 * ability. Package-private so the tests can put a composition to it directly — the alternative
	 * is standing up a whole attack, and the question here is about the filter, not about combat.
	 */
	boolean partyAttackMatchesFilter(AutoAbility fa, List<CardData> partyMembers) {
		// Every listed name has to be in the party, not just one of them: "forms a party with Card
		// Name Shikaree Y and Card Name Shikaree Z" (12-044R) names two partners, and the carrier's
		// own name is on the list too — the ability says the carrier forms the party, so a copy
		// sitting at home while its partners attack is not what triggered.
		for (String required : fa.partyCardNames()) {
			boolean found = partyMembers.stream().anyMatch(m -> meetsCardNameFilter(m, required));
			if (!found) return false;
		}
		if (fa.partyMinCount() > 0) {
			// "When Terra forms a party with a Category VI Forward" (20-034R): another one, whatever Terra is herself.
			List<CardData> counted = new ArrayList<>(partyMembers);
			if (!fa.partyCardNames().isEmpty())
				counted.stream().filter(m -> meetsCardNameFilter(m, fa.triggerCard())).findFirst().ifPresent(counted::remove);
			long qualifying = counted.stream()
					.filter(m -> partyMemberMatchesCountFilter(m, fa))
					.count();
			if (qualifying < fa.partyMinCount()) return false;
		}
		return true;
	}

	/** Returns true when {@code member} satisfies the category/job filter of a party-attack ability. */
	private boolean partyMemberMatchesCountFilter(CardData member, AutoAbility fa) {
		if (fa.partyCategory() != null) {
			boolean hasCategory =
					mw.meetsCategoryFilter(member, fa.partyCategory());
			if (!hasCategory) return false;
		}
		if (fa.partyJob() != null) {
			boolean hasJob = member.jobs().stream()
					.anyMatch(j -> j.equalsIgnoreCase(fa.partyJob()));
			if (!hasJob) return false;
		}
		return true;
	}

	/**
	 * Trailing "you control" / "opponent controls" suffix on a break-zone trigger subject.
	 * Used to extract the controller check, leaving the filter clause(s) for separate matching.
	 */
	private static final Pattern BZ_SUBJECT_CTRL = Pattern.compile(
		"(?i)\\s+(?<ctrl>you|opponent|either\\s+player)\\s+controls?$"
	);
	/** "Chocobo forming a party" — fires when the named card itself was in a party when broken. */
	private static final Pattern BZ_SUBJECT_SELF_PARTY = Pattern.compile(
		"(?i)^(?<name>.+?)\\s+forming\\s+a\\s+party$"
	);
	/** "a Forward forming a party with Bobby Corwen" — fires when another party member of the source card is broken. */
	private static final Pattern BZ_SUBJECT_PARTY_MEMBER = Pattern.compile(
		"(?i)^a\\s+Forward\\s+forming\\s+a\\s+party\\s+with\\s+(?<name>.+?)$"
	);


	// =========================================================================================
	// Break Zone and leaves-field triggers
	// =========================================================================================
	/**
	 * Returns true when the broken card satisfies the break-zone trigger subject of {@code fa}.
	 * Handles named cards ("Geomancer"), type+controller phrases ("a Forward you control"),
	 * and "forming a party" variants.
	 *
	 * @param source       the card that owns the auto-ability
	 * @param partyMembers CardData objects that were in the attacker's party when the break occurred
	 */
	private boolean matchesBreakZoneSubject(AutoAbility fa, CardData source, CardData broken,
			boolean brokenIsP1, boolean abilityOwnerIsP1, Set<CardData> partyMembers) {
		String subject = fa.triggerCard().trim();

		// A card's own name in its own text refers to that card and nothing else, so a self-named
		// subject is settled by identity rather than by name. Without this, every other printing
		// sharing the name answered for it: blocking with Dark Knight 1-054C and losing it fired
		// the opposing Dark Knight 1-055C's "deals you 1 point of damage" — the opponent's card
		// reading a stranger's death as its own.
		if (subjectNamesItsOwnCard(fa, source) && broken != source) return false;

		// "Chocobo forming a party" — broken card is the named card and was in a party
		Matcher selfPartyM = BZ_SUBJECT_SELF_PARTY.matcher(subject);
		if (selfPartyM.matches()) {
			String name = selfPartyM.group("name").trim();
			return broken.name().equalsIgnoreCase(name) && partyMembers.contains(broken);
		}

		// "a Forward forming a party with Bobby Corwen" — another member of source's party was
		// broken. Every member attacked as a Forward, so a Monster or Backup acting as one answers
		// although its printed type is not Forward, and the card has left the field that made it one.
		Matcher partyMemberM = BZ_SUBJECT_PARTY_MEMBER.matcher(subject);
		if (partyMemberM.matches()) {
			String sourceName = partyMemberM.group("name").trim();
			return !broken.name().equalsIgnoreCase(sourceName)
				&& partyMembers.contains(broken)
				&& partyMembers.contains(source);
		}

		// "a [filter] [you|opponent] control[s]" — filter may be a type, Job, Card Name,
		// or an OR combination thereof (e.g. "a Job Warrior or a Card Name Warrior you control")
		Matcher ctrlM = BZ_SUBJECT_CTRL.matcher(subject);
		if (ctrlM.find()) {
			// "either player controls" (11-101H Meia) names no side.
			if (!ctrlM.group("ctrl").toLowerCase(Locale.ROOT).startsWith("either")) {
				boolean selfCtrl      = ctrlM.group("ctrl").equalsIgnoreCase("you");
				boolean brokenByOwner = (brokenIsP1 == abilityOwnerIsP1);
				if (selfCtrl != brokenByOwner) return false;
			}
			// Same "or" split as before, with "a Light or Dark Character" read as one Element list
			// over a shared type first — split as written it came apart into "a Light", nothing.
			return matchesEntersFieldSubject(subject.substring(0, ctrlM.start()), broken, source);
		}

		// A filter that names no side is either player's card: "a Character" (14-087L / 30-083H
		// Ravana, 17-104C Learte), "a Backup" (14-007L Garland), "a Forward" (18-140S Ardyn), "a
		// Forward other than Vargas" (15-010R Vargas, 30-026R Zenos). Read as an entering-field
		// subject is, which also takes "other than [its own name]" to mean the watcher alone.
		if (subject.matches("(?i)^an?\\s.+")) return matchesEntersFieldSubject(subject, broken, source);

		// Fall back to named card match (handles "Geomancer", etc.)
		return CardFilters.meetsCardNameFilter(broken, subject);
	}

	/** Whether {@code subject} is a granted ability's name for the card carrying it — "this Forward" (13-090L Ovelia). */
	private static boolean isThisCard(String subject) {
		return subject.trim().matches("(?i)this\\s+(?:Forward|Character)");
	}

	/**
	 * True when {@code fa}'s break-zone subject names the card carrying it — "Dark Knight" on Dark
	 * Knight 1-055C, "Chocobo forming a party" on Chocobo 25-045C.
	 *
	 * <p>Such a subject can only ever be answered by the carrier itself, so only
	 * {@link #triggerAutoAbilitiesForBreakZone}'s look at the broken card can fire it: no card still
	 * on the field can be the card that just left it.
	 */
	private static boolean subjectNamesItsOwnCard(AutoAbility fa, CardData source) {
		String subject = fa.triggerCard().trim();
		if (subject.equalsIgnoreCase(source.name()) || isThisCard(subject)) return true;
		Matcher m = BZ_SUBJECT_SELF_PARTY.matcher(subject);
		return m.matches() && m.group("name").trim().equalsIgnoreCase(source.name());
	}

	/**
	 * Fires "put into break zone" field abilities on all field cards whose subject matches
	 * the card that just broke.  Must be called after the card is removed from the field.
	 *
	 * @param partyMembers the party the broken card was forming as it left, held by identity
	 *                     ({@link MainWindow#partyOf}); empty when it was in none
	 */
	void triggerAutoAbilitiesForBreakZone(CardData broken, boolean brokenIsP1,
			Set<CardData> partyMembers) {
		if (mw.forwardsOnLeaving.contains(broken)) mw.turn(brokenIsP1).forwardPutToBZThisTurn = true;
		withBatch(() -> {
			for (int pass = 0; pass < 2; pass++) {
				boolean ownerIsP1 = (pass == 0);
				List<CardData> fwds = new ArrayList<>(ownerIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
				CardData[]     bkps = ownerIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
				List<CardData> mons = new ArrayList<>(ownerIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
				for (CardData c : fwds) fireBreakZoneTriggers(c, ownerIsP1, broken, brokenIsP1, partyMembers);
				for (CardData c : bkps) if (c != null) fireBreakZoneTriggers(c, ownerIsP1, broken, brokenIsP1, partyMembers);
				for (CardData c : mons) fireBreakZoneTriggers(c, ownerIsP1, broken, brokenIsP1, partyMembers);
			}
			// A card that left ahead of this one in the same event still answers for it.
			for (MainWindow.Departed d : mw.departedAlongside())
				if (d.card() != broken)
					fireBreakZoneTriggers(d.abilities(), d.card(), d.isP1(), broken, brokenIsP1, partyMembers);
			// And the broken card answers for its own departure: by name ("When [card] is put from the
			// field into the Break Zone, …"), or as one of what it watches for ("a Forward you
			// control" on Cecil 28-011H, "a Backup you control" on Biggs 1-206S). It has left the
			// field lists walked above, so it is asked here, with the abilities it had as it left.
			//
			// "… by your opponent's Summons or abilities" (11-065H Ardyn): the cause is whatever is
			// resolving as the card leaves; battle, costs and rules have none.
			Boolean causeSide = mw.resolvingEffectSide();
			boolean byOpponentsEffect = causeSide != null && causeSide != brokenIsP1;
			List<AutoAbility> onLeaving = mw.autoAbilitiesOnLeaving.remove(broken);
			for (AutoAbility fa : onLeaving != null ? onLeaving : mw.effectiveAutoAbilities(broken)) {
				if (fa.trigger().equals("put into break zone by opponent's effect")
						|| fa.trigger().equals("put into break zone any way by opponent's effect")) {
					if (byOpponentsEffect && subjectNamesItsOwnCard(fa, broken))
						executeAutoAbility(fa, broken, brokenIsP1);
					continue;
				}
				if (!subjectNamesItsOwnCard(fa, broken)) {
					fireBreakZoneTriggers(List.of(fa), broken, brokenIsP1, broken, brokenIsP1, partyMembers);
					continue;
				}
				if (!fa.trigger().equals("enters the field or put into break zone")
						&& !fa.trigger().equals("put into break zone")) continue;
				// The subject may still qualify how the card left — "Chocobo forming a party" only
				// answers for a Chocobo that was in one — so it is put through the same matcher the
				// board scan uses, with the broken card standing as its own source.
				if (!isThisCard(fa.triggerCard())
						&& !matchesBreakZoneSubject(fa, broken, broken, brokenIsP1, brokenIsP1, partyMembers))
					continue;
				executeAutoAbility(fa, bearerInZone(fa, broken), brokenIsP1);
			}
			// Then the delayed ones an action ability left on this card for the turn, in the same
			// batch as the triggers above. Removed as they trigger: "when … during this turn"
			// answers the first time, and a card returned to the field by its own trigger must not
			// come back again from the same activation. Both maps are asked because the controller
			// is whoever used the ability, which need not be the side the card was on when it broke.
			for (boolean registrantIsP1 : new boolean[] { true, false }) {
				List<AutoAbility> pending = (registrantIsP1
						? mw.p1TempBreakZoneTriggers : mw.p2TempBreakZoneTriggers).remove(broken);
				if (pending == null) continue;
				for (AutoAbility fa : pending) executeDelayedAutoAbility(fa, Priming.remaining(broken), registrantIsP1, null);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * The card an ability of a Forward that has left names as itself: "play this Forward from the
	 * Break Zone" given to a primed Forward finds the card that was beneath, since the top one is
	 * removed from the game. An ability printed on the top card speaks of that card.
	 */
	private static CardData bearerInZone(AutoAbility fa, CardData departed) {
		return departed.autoAbilities().contains(fa) ? departed : Priming.remaining(departed);
	}

	private void fireBreakZoneTriggers(CardData card, boolean ownerIsP1, CardData broken,
			boolean brokenIsP1, Set<CardData> partyMembers) {
		fireBreakZoneTriggers(mw.effectiveAutoAbilities(card), card, ownerIsP1, broken, brokenIsP1, partyMembers);
	}

	/** Those of {@code card}'s {@code abilities} that watch for a card like {@code broken}. */
	private void fireBreakZoneTriggers(List<AutoAbility> abilities, CardData card, boolean ownerIsP1, CardData broken,
			boolean brokenIsP1, Set<CardData> partyMembers) {
		for (AutoAbility fa : abilities) {
			if (fa.trigger().equals("damaged card put into break zone")) {
				if (matchesDamagedByBreakZoneSubject(fa, card, broken, brokenIsP1, ownerIsP1))
					executeAutoAbility(fa, card, ownerIsP1);
				continue;
			}
			if (!fa.trigger().equals("put into break zone")) continue;
			if (!matchesBreakZoneSubject(fa, card, broken, brokenIsP1, ownerIsP1, partyMembers)) continue;
			// The broken card travels with the trigger: an effect may name it back rather than only
			// the watcher ("play the Forward placed in the Break Zone onto the field dull").
			executeAutoAbility(fa, card, ownerIsP1, false, Priming.remaining(broken));
		}
	}

	/**
	 * Returns true when {@code broken} satisfies a "[a Forward] damaged by [watcher] is put from the
	 * field into the Break Zone on the same turn" subject — Galuf 15-066C, Firion 16-120C, Tifa
	 * 23-012C, Delita 16-014R, Machina 3-022H, Vermilion Bird l'Cie Zhuyu 5-011H, Bahamut 24-015C,
	 * and the copy Morrow 11-013R hands itself.
	 *
	 * <p>Two questions, in the order that makes the cheap one first: did this card deal the damage,
	 * and is the departing card the kind the subject describes. The damage half is settled by
	 * identity against {@code MainWindow}'s per-turn record, not by name — a second copy of Galuf
	 * elsewhere on the board did not deal this damage and does not get the trigger. The name check
	 * ahead of it only confirms the subject names its own carrier, which every printing does.
	 *
	 * <p>"the same turn" needs no check of its own: the record is emptied at end of turn and when a
	 * card arrives on the field, so an entry existing at all means the damage was dealt this turn to
	 * this incarnation of the card.
	 */
	private boolean matchesDamagedByBreakZoneSubject(AutoAbility fa, CardData watcher, CardData broken,
			boolean brokenIsP1, boolean watcherIsP1) {
		Matcher m = CardData.DAMAGED_BY_BZ_SUBJECT.matcher(fa.triggerCard().trim());
		if (!m.matches()) return false;
		// "this Forward" is a granted copy's name for its carrier — 14-029R Shivalry's grant.
		String damager = m.group("name").trim();
		if (!damager.matches("(?i)this\\s+(?:Forward|Character)")
				&& !CardFilters.meetsCardNameFilter(watcher, damager)) return false;
		if (!mw.wasDamagedBy(broken, watcher)) return false;

		// The half ahead of "damaged by" is an ordinary break-zone subject: an optional controller
		// clause over a type word.
		String subject = m.group("subject").trim();
		Matcher ctrlM = BZ_SUBJECT_CTRL.matcher(subject);
		if (ctrlM.find()) {
			boolean eitherPlayer = ctrlM.group("ctrl").toLowerCase(Locale.ROOT).startsWith("either");
			boolean selfCtrl = ctrlM.group("ctrl").equalsIgnoreCase("you");
			if (!eitherPlayer && selfCtrl != (brokenIsP1 == watcherIsP1)) return false;
			subject = subject.substring(0, ctrlM.start()).trim();
		}
		// These printings use the definite and indefinite article interchangeably for the same
		// thing — "the Forward damaged by Machina", "a Forward damaged by Galuf" — and
		// matchesSingleSubject only strips the indefinite one.
		return matchesSingleSubject(subject.replaceFirst("(?i)^the\\s+", "a "), broken, watcher);
	}

	/** What an auto ability does that its own player would rather it did not (1-055C Dark Knight, 5-004R Caius, 6-090H Kain, 12-069H Borghen). */
	private static final Pattern HARMS_ITS_PLAYER = Pattern.compile("(?i)^(?:[^.,]*\\bdeals\\s+you\\s+\\d+\\s+points?\\s+of\\s+damage\\b"
			+ "|(?:you\\s+)?discard\\b|your\\s+opponent\\s+(?:draws|gains\\s+control|selects\\s+\\d+\\s+\\w+\\s+in\\s+their\\s+Break\\s+Zone)\\b)");

	/**
	 * Whether {@code fallen}, on {@code isP1}'s field, sets off an auto ability its player has face up and is glad of when the other
	 * side's effect breaks it: its own ("When Kefka is put from the field into the Break Zone, …"), or one that watches for a card
	 * like it ("When a Forward you control is put from the field into the Break Zone, …"). Removed from the game, it sets off neither.
	 */
	boolean paysToBeBroken(CardData fallen, boolean isP1) {
		boolean ownTurn = (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1;
		int damage = (isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		for (CardData c : fieldCards(isP1))
			for (AutoAbility fa : mw.effectiveAutoAbilities(c)) {
				boolean own = subjectNamesItsOwnCard(fa, c);
				if (own && c != fallen || HARMS_ITS_PLAYER.matcher(fa.effectText().trim()).find()) continue;
				if (fa.yourTurnOnly() && !ownTurn || fa.opponentTurnOnly() && ownTurn || damage < fa.damageThreshold()) continue;
				boolean triggers = switch (fa.trigger()) {
					case "put into break zone" -> own && isThisCard(fa.triggerCard())
							|| matchesBreakZoneSubject(fa, c, fallen, isP1, isP1, Set.of());
					case "enters the field or put into break zone", "put into break zone by opponent's effect",
							"put into break zone any way by opponent's effect" -> own;
					default -> false;
				};
				if (triggers) return true;
			}
		return false;
	}

	/** Those of {@code watcher}'s {@code abilities} that watch a kind of card, {@code departing} among it, leave the field. */
	private void fireLeavesFieldWatchers(List<AutoAbility> abilities, CardData watcher, boolean watcherIsP1,
			CardData departing, boolean departingIsP1) {
		for (AutoAbility fa : abilities)
			if (fa.trigger().equals("leaves the field")
					&& BZ_SUBJECT_CTRL.matcher(fa.triggerCard().trim()).find()
					&& matchesBreakZoneSubject(fa, watcher, departing, departingIsP1, watcherIsP1, Set.of()))
				executeAutoAbility(fa, watcher, watcherIsP1, false, departing);
	}

	/**
	 * Fires the "leaves the field" abilities of {@code departing} itself, and those of the cards
	 * that watch for a card like it.
	 * Call this after the card has been removed from all field tracking lists.
	 */
	void triggerAutoAbilitiesForLeavesField(CardData departing, boolean isP1) {
		// Already noted for a card on its way to the Break Zone, while it was still in its slot.
		mw.noteAutoAbilitiesOnLeaving(departing);
		// The Forward row counts its own as they go ({@code forwardsLeftFieldThisTurn}).
		if (mw.forwardsOnLeaving.contains(departing))
			mw.turn(mw.gameState.getCurrentPlayer() == GameState.Player.P1).forwardsLeftFieldThisTurn++;
		// Fire the departing card's own triggers first — a granted one is still its ability while it
		// is leaving — then drop everything an outlasts-the-turn effect had handed it.
		withBatch(() -> {
			List<AutoAbility> own = List.copyOf(mw.autoAbilitiesOnLeaving.getOrDefault(departing, List.of()));
			for (AutoAbility fa : own) {
				if (!fa.trigger().equals("leaves the field")
						&& !fa.trigger().equals("enters the field or leaves the field")) continue;
				if (!fa.triggerCard().equalsIgnoreCase(departing.name())) continue;
				executeAutoAbility(fa, bearerInZone(fa, departing), isP1);
			}
			// The cards still on the field that watch for one like it: "a Forward opponent controls"
			// (Noel 19-136S, Doctor Cid 25-097H), "a Backup you control" (Antlion (IV) 20-065H). Then
			// those that left ahead of it in the same event, and the card itself.
			for (boolean watcherIsP1 : new boolean[] { true, false })
				for (CardData watcher : fieldCards(watcherIsP1))
					fireLeavesFieldWatchers(mw.effectiveAutoAbilities(watcher), watcher, watcherIsP1, departing, isP1);
			for (MainWindow.Departed d : mw.departedAlongside())
				fireLeavesFieldWatchers(d.abilities(), d.card(), d.isP1(), departing, isP1);
			fireLeavesFieldWatchers(own, departing, isP1, departing, isP1);
			mw.noteDeparted(departing, isP1);
			// Then "When that Forward leaves the field this turn, …" (7-055R Chocobo), in the same
			// batch: the same departure fires both. Removed as they trigger, since a Forward leaves
			// the field once and one that is replayed owes nothing.
			List<MainWindow.DelayedTrigger> delayed = mw.delayedLeavesFieldTriggers.remove(departing);
			if (delayed != null)
				for (MainWindow.DelayedTrigger d : delayed)
					executeDelayedAutoAbility(d, Priming.remaining(departing));
			// And "When it is put from the field into the Break Zone this turn, …" (1-211S Rygdea).
			for (MainWindow.DelayedTrigger d : mw.takeFieldToBzTriggers(departing))
				executeDelayedAutoAbility(d, Priming.remaining(departing));
		});
		mw.clearPermanentGrants(departing);
		// Per-turn attack/block restrictions are keyed by instance, so they have to be dropped
		// here or they would follow the card back in when it is replayed from the Break Zone.
		mw.clearCombatRestrictionsFor(departing);
		// Necron: cards the departing card had removed "for as long as it is on the field"
		// re-enter their owner's field.
		mw.returnTempExiledOnLeave(departing, isP1);
		// Don Corneo: a Forward taken "for as long as [it] is on the field" goes back.
		mw.restoreStolenOnLeave(departing, isP1);
		// Garland / Lunafreya: what the departing card was granting "as long as [it] is on the
		// field" goes with it. Ahead of the refresh and the break sweep below, which is what
		// resolves a Forward the withdrawn power has left at or below its damage.
		mw.revokeWardenHeldGrantsOnLeave(departing);
		mw.gameState.clearCounters(departing);
		// Jack Garland 27-111L's named Job, on the same footing as the counters above: it is a
		// property of this copy's stay on the field, not of the card.
		mw.gameState.clearNamedJob(departing);
		mw.enteredFieldByAbilityOf.remove(departing);
		mw.enteredViaWarp.remove(departing);
		mw.enteredByCast.remove(departing);
		// Re-evaluate all conditional field boosts now that the field composition has changed
		mw.refreshAllForwardSlots();
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) mw.refreshP2ForwardSlot(i);
		// A withdrawn power grant can leave a Forward at 0 power or below its accumulated damage.
		mw.enforceForwardBreakRuleProcess();
		mw.showStackWindowIfNeeded();
		// If a Forward just left, check the other player's field cards for
		// "if your opponent doesn't control Forwards" field abilities
		if (wasForward(departing)) mw.fireOppNoForwardsFieldAbilities(!isP1);
	}


	// =========================================================================================
	// Cast, chosen-by-opponent and search triggers
	// =========================================================================================
	/**
	 * Fires the cast-a-Summon triggers for a Summon {@code casterIsP1} has just put on the Stack.
	 *
	 * <p>Three canonical triggers share this event and they do not share a side. "When you cast a
	 * Summon" belongs to the caster; "When your opponent casts a Summon" (Lenne 1-215S, Ezel 4-053R,
	 * Gladiator 7-090C, Nelapa 23-014H) belongs to the player who did not cast, and is precisely the
	 * side the text excludes; "When either player casts a Summon" (Clione 4-125C) belongs to both.
	 * Dispatching all three on the caster's field fired the opponent-side printings for whichever
	 * player they were not watching, and never for the one they were.
	 *
	 * <p>All three are collected in one batch, so a cast that wakes abilities on both sides is
	 * ordered once — active player's first onto the Stack, and so last to resolve — rather than in
	 * two independent rounds whose relative order would be an artefact of the call sequence here.
	 *
	 * <p>Deliberately does not open the Stack overlay, unlike every other event dispatcher here.
	 * Its caller is {@code MainWindow.pushSummonOnStack}, which runs before the Summon's own
	 * {@code showStackWindow}; showing it from here would resolve the Stack — the overlay resolves
	 * a P1-owned top entry on the spot — while the cast that is putting entries on it is still
	 * running. The old call site sat inside {@code resolveTopOfStack}, where the same call was a
	 * no-op because {@code isResolvingStack} was already set.
	 */
	void triggerAutoAbilitiesForCastSummon(boolean casterIsP1) {
		withBatch(() -> {
			collectEventTriggers("cast summon", casterIsP1);
			collectEventTriggers("opponent casts summon", !casterIsP1);
			collectEventTriggers("either player casts summon", casterIsP1);
			collectEventTriggers("either player casts summon", !casterIsP1);
		});
	}

	/**
	 * Fires "When you cast a card removed from the game, …" — 29-008L Zidane, the corpus's only
	 * printing, and one whose other ability is what stocks the zone it watches.
	 *
	 * <p>Only the caster's own field is walked: the printing says "you", so the event and the
	 * ability watching it belong to the same player. Every route out of the removed-from-game zone
	 * goes through the borrowed-cast path, which is where this is called from — a card cast out of
	 * a Break Zone or off the top of a deck reaches the same code and is deliberately not this
	 * event, because the zone is what the trigger names.
	 */
	/**
	 * Fires "When you cast a/an &lt;filter&gt;, …" (10-078H Doga, 16-044L Wol, 27-014H Terra …) on the
	 * caster's own field, for each ability whose filter {@code cast} satisfies.
	 */
	void triggerAutoAbilitiesForFilteredCast(CardData cast, boolean casterIsP1) {
		withBatch(() -> {
			for (CardData c : fieldCards(casterIsP1)) {
				if (c == null) continue;
				for (AutoAbility fa : mw.effectiveAutoAbilities(c))
					if (fa.trigger().startsWith("you cast ")
							&& CardData.castFilterMatches(fa.trigger().substring("you cast ".length()), cast))
						executeAutoAbility(fa, c, casterIsP1);
			}
		});
	}

	void triggerAutoAbilitiesForCastRemovedCard(boolean casterIsP1) {
		withBatch(() -> collectEventTriggers("cast removed card", casterIsP1));
	}

	/**
	 * Fires the ordinal cast triggers for the card {@code isP1} has just cast — "During each turn,
	 * when you cast the second card you've cast, …" (Shikaree G 15-051C, Atomos 16-043H) and
	 * Rosa 14-057H's "…this turn" spelling of the same trigger.
	 *
	 * <p>Only the caster's own field is walked: every printing in the family says "you", so the
	 * count and the abilities watching it belong to the same player. Nothing on the opposing side
	 * watches this event.
	 *
	 * <p>Deliberately does not open the Stack overlay, for the reason
	 * {@link #triggerAutoAbilitiesForCastSummon} does not: this runs while the cast that woke it is
	 * still being recorded, and the overlay resolves a P1-owned top entry on the spot.
	 *
	 * @param countThisTurn how many cards {@code isP1} has now cast this turn, this one included
	 */
	void triggerAutoAbilitiesForNthCardCast(boolean isP1, int countThisTurn) {
		withBatch(() -> collectEventTriggers(CardData.nthCastTrigger(false, countThisTurn), isP1));
	}

	/**
	 * The Summon-counting twin of {@link #triggerAutoAbilitiesForNthCardCast} (Belgemine 24-052L),
	 * fired by {@code MainWindow.pushSummonOnStack} — the single point every Summon cast funnels
	 * through, and where {@link PlayerTurnState#summonsCastThisTurn} is kept.
	 *
	 * @param countThisTurn how many Summons {@code isP1} has now cast this turn, this one included
	 */
	void triggerAutoAbilitiesForNthSummonCast(boolean isP1, int countThisTurn) {
		withBatch(() -> collectEventTriggers(CardData.nthCastTrigger(true, countThisTurn), isP1));
	}

	/**
	 * Fires "chosen by opponent's summon" field abilities on {@code chosenSideIsP1}'s side — called
	 * when that player's Forward was selected as a target by the opponent's Summon.
	 *
	 * @param chosen the Forwards actually selected, all on {@code chosenSideIsP1}'s side
	 */
	void triggerAutoAbilitiesForChosenByOpponentSummon(boolean chosenSideIsP1, List<CardData> chosen) {
		triggerChosenByOpponentEvent(chosenSideIsP1, chosen, "chosen by opponent's summon");
	}

	/**
	 * Fires "chosen by opponent's summon or ability" field abilities on {@code chosenSideIsP1}'s
	 * side — called when that player's Character was selected as a target by the opponent's Summon
	 * *or* action/auto-ability (broader than
	 * {@link #triggerAutoAbilitiesForChosenByOpponentSummon}, which only covers Summons).
	 *
	 * @param chosen the Characters actually selected, all on {@code chosenSideIsP1}'s side
	 */
	void triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(boolean chosenSideIsP1,
			List<CardData> chosen) {
		// The second trigger is 11-015L Braska's Final Aeon's compound, whose other half is fired
		// by triggerAutoAbilitiesForAttack.
		triggerChosenByOpponentEvent(chosenSideIsP1, chosen,
				"chosen by opponent's summon or ability", "attacks or chosen by opponent's summon or ability");
	}

	/**
	 * Fires the ability-only chosen-by triggers on {@code chosenSideIsP1}'s side — called when that
	 * player's Character was selected by the opponent's action or auto ability, and <em>not</em>
	 * when a Summon selected it. A Summon's effect is not an ability, the line
	 * {@link DamageResolver#applyDamageModifierMatch} already draws for the damage shields worded
	 * the same way.
	 *
	 * <p>Two triggers, because Ifrit (XVI) 26-003R prints this event joined to being blocked and is
	 * carried as one compound trigger; this is the half of it that watches targeting.
	 *
	 * @param chosen the Characters actually selected, all on {@code chosenSideIsP1}'s side
	 */
	void triggerAutoAbilitiesForChosenByOpponentAbility(boolean chosenSideIsP1, List<CardData> chosen) {
		triggerChosenByOpponentEvent(chosenSideIsP1, chosen,
				"chosen by opponent's ability", "is blocked or chosen by opponent's ability");
	}

	/**
	 * Fires 3-088L Delita's "when [Self] is chosen by an ability of a Character your opponent
	 * controls" — the one chosen-by trigger that cares <em>which card</em> did the choosing, because
	 * its effect is "break that Character".
	 *
	 * <p>Kept apart from {@link #triggerAutoAbilitiesForChosenByOpponentAbility} rather than folded
	 * into it for that reason: the acting card has to be carried down and preloaded as the effect's
	 * target, the same way {@link #triggerAutoAbilitiesForSearch} carries the searching Character to
	 * 5-130R Tonberry's identical payoff. The broad watcher takes no such argument, and adding one
	 * there would oblige every caller of it to know something none of its printings ask about.
	 *
	 * <p>{@code actingCard} not being on {@code actingIsP1}'s field is how "a Character your opponent
	 * controls" is enforced: an ability resolving from hand, from the Break Zone or off a Summon has
	 * no Character on the board to break, so the trigger declines rather than breaking something else.
	 *
	 * @param chosen     the Characters the ability selected, all on {@code chosenSideIsP1}'s side
	 * @param actingCard the card whose ability made the selection, or {@code null} when none is known
	 * @param actingIsP1 which side {@code actingCard} is controlled by
	 */
	void triggerAutoAbilitiesForChosenByOpponentCharacterAbility(boolean chosenSideIsP1,
			List<CardData> chosen, CardData actingCard, boolean actingIsP1) {
		if (chosen.isEmpty() || actingCard == null) return;
		ForwardTarget actingTarget = findFieldTarget(actingCard, actingIsP1);
		if (actingTarget == null) return;
		withBatch(() -> {
			for (CardData watcher : fieldCards(chosenSideIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
					if (!fa.trigger().equals("chosen by opponent's character ability")) continue;
					if (chosenSubjectMatch(fa.triggerCard(), watcher, chosen) == null) continue;
					runWithPreloadedTarget(fa, watcher, chosenSideIsP1, actingTarget);
				}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires the chosen-by triggers that do not care whose effect did the choosing, on
	 * {@code chosenSideIsP1}'s side: "chosen by Summons or abilities" (17-120H Princess Sarah,
	 * 14-032R Proto fal'Cie Adam, 4-087R Delita, 21-076C Qun'mi, 22-068R Prishe), "chosen by a
	 * Summon" (2-017R Bergan) and "chosen by a Forward's ability" (13-079L Behemoth K, 26-066L
	 * Vincent), whose payoff acts on the Forward that chose — it is applied to that card directly.
	 * 30-007L Jecht's "chosen by your opponent's ability of a Forward" is that last trigger with the
	 * chooser's side checked.
	 *
	 * @param chosen     the Characters selected, all on {@code chosenSideIsP1}'s side
	 * @param bySummon   whether a Summon is what chose them
	 * @param actingCard the card whose ability chose them, or {@code null}
	 * @param actingIsP1 which side {@code actingCard} is controlled by
	 */
	void triggerAutoAbilitiesForChosenByAnyone(boolean chosenSideIsP1, List<CardData> chosen,
			boolean bySummon, CardData actingCard, boolean actingIsP1) {
		if (chosen.isEmpty()) return;
		if (bySummon) triggerChosenByOpponentEvent(chosenSideIsP1, chosen, "chosen by summon or ability", "chosen by summon");
		else          triggerChosenByOpponentEvent(chosenSideIsP1, chosen, "chosen by summon or ability");
		if (bySummon || actingCard == null || !isForwardOnField(actingCard)) return;
		ForwardTarget actingTarget = findFieldTarget(actingCard, actingIsP1);
		if (actingTarget == null) return;
		for (CardData watcher : fieldCards(chosenSideIsP1))
			for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
				// "… chosen by your opponent's ability of a Forward" (30-007L Jecht): the opponent's
				// Forwards only.
				boolean byOpponentsForward = fa.trigger().equals("chosen by opponent's forward ability")
						&& actingIsP1 != chosenSideIsP1;
				if (!fa.trigger().equals("chosen by forward ability") && !byOpponentsForward) continue;
				if (chosenSubjectMatch(fa.triggerCard(), watcher, chosen) == null) continue;
				BiConsumer<GameContext, List<ForwardTarget>> payoff = chosenByForwardPayoff(fa.effectText());
				if (payoff == null) {
					mw.logEntry("[AutoAbility] Unrecognized effect: " + fa.effectText());
					continue;
				}
				mw.logEntry("[AutoAbility] " + watcher.name() + " — chosen by " + actingCard.name()
						+ "'s ability: " + fa.effectText());
				withAbilitySource(watcher, chosenSideIsP1, fa.effectText(), () -> {
					payoff.accept(mw.buildGameContext(chosenSideIsP1), List.of(actingTarget));
					return true;
				});
			}
		mw.showStackWindowIfNeeded();
	}

	/**
	 * The payoff of a "chosen by a Forward's ability" trigger, applied to the Forward that chose:
	 * "break that Forward" / "deal that Forward 9000 damage" read as a target action on "it", so
	 * Breaktouch's own sentence never becomes a triggered-target form. {@code null} when unread.
	 */
	static BiConsumer<GameContext, List<ForwardTarget>> chosenByForwardPayoff(String effectText) {
		String action = effectText.trim().replaceAll("[.!]+$", "")
				.replaceAll("(?i)\\bthat\\s+Forward\\b", "it");
		return ActionResolver.parseTargetAction(action, 0);
	}

	/**
	 * Walks the chosen player's field and fires {@code triggerType} abilities whose subject the
	 * selection actually satisfies.
	 *
	 * <p>Unlike most event triggers, these are not "something happened to my side, everyone
	 * reacts": the subject decides which cards being chosen count. Two printings exist — a card
	 * naming itself ("When Emet-Selch is chosen…"), which fires only for the copy that was chosen,
	 * and a filter ("When a Forward you control is chosen…"), which fires on every watcher whenever
	 * a matching card was chosen. Dispatching field-wide regardless of subject made every
	 * self-naming card fire on any friendly Character being targeted.
	 */
	private void triggerChosenByOpponentEvent(boolean isP1, List<CardData> chosen,
			String... triggerTypes) {
		if (chosen.isEmpty()) return;
		Set<String> types = Set.of(triggerTypes);
		// Held for the whole walk, batch drain included, so executeAutoAbilityImpl can tell that a
		// compound trigger is firing on its chosen-by half and must resolve inline — see the
		// inline-resolution guard there. withBatch dispatches what it collects before returning,
		// so the flag is still up when each ability actually runs.
		boolean outer = resolvingChosenBySelection;
		resolvingChosenBySelection = true;
		try {
			withBatch(() -> {
				List<CardData> fwds = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
				CardData[]     bkps = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				List<CardData> mons = new ArrayList<>(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
				for (CardData c : fwds) fireChosenByOpponentTriggers(c, isP1, types, chosen);
				for (CardData c : bkps) if (c != null) fireChosenByOpponentTriggers(c, isP1, types, chosen);
				for (CardData c : mons) fireChosenByOpponentTriggers(c, isP1, types, chosen);
			});
		} finally {
			resolvingChosenBySelection = outer;
		}
		mw.showStackWindowIfNeeded();
	}

	private void fireChosenByOpponentTriggers(CardData watcher, boolean isP1, Set<String> triggerTypes,
			List<CardData> chosen) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
			if (!triggerTypes.contains(fa.trigger()) && !cheapChosenByMatches(fa.trigger(), triggerTypes)) continue;
			CardData subject = chosenSubjectMatch(fa.triggerCard(), watcher, chosen);
			if (subject == null) continue;
			// "you may return it to its owner's hand" (2-136R Porom) names no target of its own:
			// "it" is the card the opponent chose, which is the watcher on most printings and is
			// not on Porom's, who watches Palom as well. Resolved inline with that card preloaded,
			// the way this class already handles the other pronoun-only watcher effects.
			if (ActionResolver.isTriggeredTargetAction(fa.effectText())) {
				ForwardTarget t = findFieldTarget(subject, isP1);
				if (t == null) {
					mw.logEntry("[AutoAbility] " + watcher.name()
							+ " — the chosen card has left the field; skipped");
					continue;
				}
				runWithPreloadedTarget(fa, watcher, isP1, t);
				continue;
			}
			executeAutoAbility(fa, watcher, isP1);
		}
	}

	/** 10-098L Feolthanos's trigger name, as CardData builds it. */
	private static final Pattern CHOSEN_BY_CHEAP_TRIGGER =
			Pattern.compile("^chosen by opponent's summon or ability of cost (?<cap>\\d+) or less$");

	/**
	 * Whether a cost-capped chosen-by trigger (10-098L Feolthanos: "your opponent's Summon of cost 5
	 * or less or an ability of their Character of cost 5 or less") answers this walk: the walk is the
	 * uncapped "summon or ability" one, and what is choosing — the resolving Summon, or the Character
	 * whose ability it is — costs no more than the cap. An ability of anything but a Character (an
	 * EX Burst resolving off a Summon card) does not count.
	 */
	private boolean cheapChosenByMatches(String trigger, Set<String> triggerTypes) {
		Matcher m = CHOSEN_BY_CHEAP_TRIGGER.matcher(trigger);
		if (!m.matches() || !triggerTypes.contains("chosen by opponent's summon or ability")) return false;
		int cap = Integer.parseInt(m.group("cap"));
		CardData actor;
		if (mw.currentResolutionIsSummon) actor = mw.currentSummonSource;
		else {
			actor = mw.currentAbilitySource;
			if (actor != null && !(actor.isForward() || actor.isBackup() || actor.isMonster())) return false;
		}
		return actor != null && actor.cost() <= cap;
	}

	/**
	 * True while a chosen-by-opponent walk is running, including the batch drain that resolves what
	 * it collected. Read only by the inline-resolution guard in {@link #executeAutoAbilityImpl},
	 * which needs to know <em>which event</em> fired a trigger that watches two of them.
	 */
	private boolean resolvingChosenBySelection;

	/** "1 or more Forwards you control" — the count prefix, stripped before splitting on " or ". */
	private static final Pattern CHOSEN_SUBJECT_COUNT = Pattern.compile("(?i)^\\d+\\s+or\\s+more\\s+");
	/**
	 * Trailing controller clause; the dispatch side already establishes the controller. Shared by
	 * the chosen-by-opponent and is-priming subject matchers, which read subjects the same way.
	 */
	private static final Pattern TRIGGER_SUBJECT_CTRL =
			Pattern.compile("(?i)\\s+(?:you\\s+control|opponent\\s+controls?)$");
	/** "this Forward" and friends — a self-reference spelled without the card's name. */
	private static final Pattern CHOSEN_SUBJECT_SELF =
			Pattern.compile("(?i)^this\\s+(?:forward|backup|monster|character)$");

	/**
	 * Returns true when {@code chosen} satisfies a chosen-by-opponent trigger's subject.
	 *
	 * <p>A subject naming the watcher itself — by card name, or as "this Forward" — is matched by
	 * <em>identity</em>, not by name, following the rule that a card naming itself refers to that
	 * specific copy. Every other subject is a filter, satisfied by any chosen card matching it.
	 *
	 * <p>The count prefix comes off before the disjunction is split, because "1 or more" itself
	 * contains an " or ".
	 */
	private boolean matchesChosenSubject(String subject, CardData watcher, List<CardData> chosen) {
		return chosenSubjectMatch(subject, watcher, chosen) != null;
	}

	/**
	 * As {@link #matchesChosenSubject}, but returns <em>which</em> chosen card satisfied the
	 * subject rather than only that one did.
	 *
	 * <p>Split out for 2-136R Porom, whose effect is "you may return it to its owner's hand" — "it"
	 * is the card the opponent chose, and Porom's subject is a disjunction ("Porom or the Card Name
	 * Palom you control"), so the chosen card is not always the watcher. Answering with a boolean
	 * left nothing to return but the watcher, which would have bounced Porom when Palom was
	 * targeted.
	 */
	private CardData chosenSubjectMatch(String subject, CardData watcher, List<CardData> chosen) {
		// A subject-less printing can only be about the watcher, so fall back to identity rather
		// than to firing unconditionally — the latter is the bug this method exists to prevent.
		if (subject == null || subject.isBlank())
			return chosen.stream().filter(c -> c == watcher).findFirst().orElse(null);

		String stripped = CHOSEN_SUBJECT_COUNT.matcher(subject.trim()).replaceFirst("");
		for (String rawPart : stripped.split("(?i)\\s+or\\s+")) {
			String named = TRIGGER_SUBJECT_CTRL.matcher(rawPart.trim()).replaceFirst("").trim();
			// "the Card Name Palom" — normalise the article so the shared subject matcher, which
			// expects "a"/"an", recognises it. A card named with one (20-114L The Fiend) keeps it.
			String part = named.replaceAll("(?i)^the\\s+", "a ");
			if (part.isEmpty()) continue;
			if (CHOSEN_SUBJECT_SELF.matcher(part).matches()
					|| CardFilters.meetsCardNameFilter(watcher, named)) {
				if (chosen.stream().anyMatch(c -> c == watcher)) return watcher;
				continue;
			}
			for (CardData c : chosen)
				if (matchesSingleSubject(part, c, watcher)) return c;
		}
		return null;
	}

	/**
	 * Fires "opponent searches" auto abilities when {@code searcherIsP1} searches their deck.
	 * The watchers are the searcher's opponent, so the abilities fire on the other side.
	 *
	 * <p>{@code searchingCard} is the card whose ability performed the search, or {@code null}
	 * when the search came from something else (a cast Summon, a game action). It matters for two
	 * reasons: 5-130R Tonberry only triggers on "a Character opponent controls" searching — a
	 * search with no Character behind it is not that — and its effect breaks that same Character,
	 * so the card has to be carried through to the effect as a preloaded target.
	 */
	void triggerAutoAbilitiesForSearch(CardData searchingCard, boolean searcherIsP1) {
		boolean watcherIsP1 = !searcherIsP1;
		ForwardTarget searcherTarget = searchingCard == null
				? null : findFieldTarget(searchingCard, searcherIsP1);
		withBatch(() -> {
			List<CardData> fwds = new ArrayList<>(watcherIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
			CardData[]     bkps = watcherIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
			List<CardData> mons = new ArrayList<>(watcherIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
			List<CardData> watchers = new ArrayList<>(fwds);
			for (CardData c : bkps) if (c != null) watchers.add(c);
			watchers.addAll(mons);
			for (CardData watcher : watchers) fireSearchTriggers(watcher, watcherIsP1, searchingCard, searcherTarget);
		});
		mw.showStackWindowIfNeeded();
	}

	private void fireSearchTriggers(CardData watcher, boolean watcherIsP1,
			CardData searchingCard, ForwardTarget searcherTarget) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
			if (!fa.trigger().equals("opponent searches")) continue;
			// "a Character opponent controls searches" needs a Character behind the search;
			// "your opponent searches" is satisfied by the player searching at all.
			boolean needsCharacter = SEARCH_SUBJECT_IS_CHARACTER.matcher(fa.triggerCard()).find();
			if (needsCharacter && searchingCard == null) continue;
			// Only an effect that points back at the searcher needs it preloaded. Preloading
			// unconditionally would hand a target to any unrelated selection the effect makes.
			if (searcherTarget != null && REFERS_TO_TRIGGERING_CARD.matcher(fa.effectText()).find()) {
				runWithPreloadedTarget(fa, watcher, watcherIsP1, searcherTarget);
				continue;
			}
			executeAutoAbility(fa, watcher, watcherIsP1);
		}
	}

	/** Subject phrases that require a Character to have done the searching, not just the player. */
	private static final Pattern SEARCH_SUBJECT_IS_CHARACTER = Pattern.compile(
			"(?i)\\b(Character|Forward|Backup|Monster)\\b");

	/** An effect that points back at the card which fired the trigger. */
	private static final Pattern REFERS_TO_TRIGGERING_CARD = Pattern.compile(
			"(?i)\\bthat\\s+(?:Character|Forward)\\b");

	/** Resolves {@code fa} immediately with {@code target} preloaded, for effects naming it. */
	private void runWithPreloadedTarget(AutoAbility fa, CardData watcher,
			boolean watcherIsP1, ForwardTarget target) {
		Consumer<GameContext> effect = ActionResolver.parse(fa.effectText(), watcher);
		if (effect == null) return;
		// The offer, for the printings that print one — 2-136R Porom's "you may return it to its
		// owner's hand". The stack path makes it for every other optional auto-ability; this one
		// resolves inline, so it has to make it here or an optional effect would be compulsory.
		if (!acceptsOptional(fa, watcherIsP1, watcher, watcher.name() + " — " + optionalPrompt(fa, fa.effectText()),
				() -> aiAccepts("optional ability"))) {
			mw.logEntry("[AutoAbility] " + watcher.name() + " — optional effect declined");
			return;
		}
		GameContext ctx = mw.buildGameContext(watcherIsP1);
		ctx.preloadTargets(List.of(target));
		withAbilitySource(watcher, watcherIsP1, fa.effectText(), () -> {
			mw.logEntry("[AutoAbility] " + watcher.name() + " — " + fa.effectText());
			effect.accept(ctx);
			return true;
		});
	}

	/**
	 * Puts an auto ability's "you may" or "your opponent may" to the player it names, and reports
	 * whether they took it up; {@code true} outright when the ability offers no choice.
	 *
	 * <p>The offer used to go to the local player whenever it was theirs and be accepted for anyone
	 * else — right against the AI, wrong against a remote human, whose client asked them while this
	 * one assumed a yes. One declined offer was enough to part the two boards.
	 *
	 * @param controllerIsP1 the ability's controller; "your opponent may" asks the other seat
	 * @param source         the card making the offer, whose name {@link CPUOptional#costOf} reads
	 * @param question       the whole question, as the dialog shows it
	 * @param cpuAnswer      the AI's answer, which {@link CPUOptional} weighs
	 */
	private boolean acceptsOptional(AutoAbility fa, boolean controllerIsP1, CardData source, String question,
			BooleanSupplier cpuAnswer) {
		return acceptsOptional(fa, controllerIsP1, source, question, "OK", "Decline", cpuAnswer);
	}

	/** As above, with the buttons worded for the offer — "Pay" and "Decline". */
	private boolean acceptsOptional(AutoAbility fa, boolean controllerIsP1, CardData source, String question,
			String yes, String no, BooleanSupplier cpuAnswer) {
		if (!fa.youMay() && !fa.opponentMay()) return true;
		boolean chooserIsP1 = fa.youMay() ? controllerIsP1 : !controllerIsP1;
		return mw.decideYesNo(chooserIsP1, "Waiting for your opponent to decide: " + question,
				() -> mw.showEffectOptionDialog(question, "Auto Ability", new Object[]{yes, no}) == 0,
				weighedByCpu(fa, chooserIsP1, source, question, cpuAnswer));
	}

	/** {@code cpuAnswer} to {@code fa}'s offer, as {@link CPUOptional} weighs it on {@code chooserIsP1}'s board. */
	private BooleanSupplier weighedByCpu(AutoAbility fa, boolean chooserIsP1, CardData source, String question,
			BooleanSupplier cpuAnswer) {
		CPUOptional.Offer offer = new CPUOptional.Offer(CPUOptional.costOf(fa.effectText(), source), question,
				CPUOptional.drawsIn(fa.effectText()), CPUOptional.millsIn(fa.effectText()),
				CPUOptional.selfDamageIn(fa.effectText()), cpuAnswer);
		return CPUOptional.ask(offer, () -> boardOf(chooserIsP1, fa, source), mw::logEntry);
	}

	/** What {@link CPUOptional#decide} reads of {@code isP1}'s side, for {@code source}'s offer {@code fa}. */
	private CPUOptional.Board boardOf(boolean isP1, AutoAbility fa, CardData source) {
		CPUOptional.Cost cost = CPUOptional.costOf(fa.effectText(), source);
		String payoff = cost == CPUOptional.Cost.SACRIFICE_SELF && CPUOptional.payoffOf(fa.effectText()) == null
				? ownDepartureEffect(source) : CPUOptional.payoffOf(fa.effectText());
		String idle = nothingToActOn(payoff, source, isP1);
		if (idle == null && payoff != null && !CPUOptional.CARD_PRICES.contains(cost)) {
			int[] sweep = sweepCosts(payoff, isP1);
			if (sweep != null && sweep[0] <= sweep[1])
				idle = "its sweep takes cost " + sweep[0] + " of the opponent's and " + sweep[1] + " of its own";
		}
		TargetSpec aims = payoff == null || ActionResolver.chooseEffectBenefitsTarget(payoff) ? null : ActionResolver.targetSpec(payoff, source);
		if (idle == null && aims != null && aims.zone() == null) {
			List<ForwardTarget> reached = mw.eligibleChoiceTargets(aims, source, isP1, false).stream().filter(t -> t.isP1() != isP1).toList();
			ForwardTarget cancelling = reached.stream().filter(t -> cancelsWhatChooses(t, source)).findFirst().orElse(null);
			if (cancelling != null && hasToBeCancelled(aims, reached, source, t -> cancelsWhatChooses(t, source)))
				idle = fieldCardData(cancelling).name() + " would cancel it";
			else if (!reached.isEmpty() && reached.stream().allMatch(t -> wastesAChoice(t, source)))
				idle = fieldCardData(reached.get(0)).name() + (stepsOutWhenChosen(reached.get(0)) ? " would leave the game as it is chosen, and come back"
						: " would cancel it");
		}
		if (idle == null && Boolean.FALSE.equals(winsItsFight(payoff, source, isP1)))
			idle = "its fight would take nothing worth what it loses";
		// A card that puts itself into the Break Zone for damage pays only for damage that breaks, now
		// or with a follow-up still to come this turn (decision 16).
		// Nor is a Counter, or a Forward's attack, worth less than that (20-061C Yuffie, 21-050H Sophia).
		if (idle == null && (cost == CPUOptional.Cost.SACRIFICE_SELF || cost == CPUOptional.Cost.REMOVE_COUNTERS
						|| cost == CPUOptional.Cost.DULL && String.valueOf(CPUOptional.priceOf(fa.effectText())).contains("Forward"))
				&& Boolean.FALSE.equals(sacrificedDamageFinishes(payoff, source, isP1, cost == CPUOptional.Cost.SACRIFICE_SELF ? source : null)))
			idle = "its damage would break nothing, and nothing it can still play this turn would finish the Forward";
		if (idle == null && !isP1 && cost == CPUOptional.Cost.REMOVE_COUNTERS && payoff != null && PAYOFF_UNBREAKABLE.matcher(payoff.trim()).matches()
				&& !mw.cpuSeat().aboutToBeBroken(source)) idle = "nothing on the Stack is about to break " + source.name();
		if (idle == null && payoff != null && (cost == CPUOptional.Cost.REMOVE_OTHER || cost == CPUOptional.Cost.OTHER)) idle = whyNotSwapBackups(payoff, fa.effectText(), isP1);
		if (idle == null && !isP1 && payoff != null && PAYOFF_CANCELS_THE_CHOICE.matcher(payoff.trim()).matches() && mw.cpuSeat().shrugsOffWhatChoosesIt())
			idle = "what chose its card would only damage it";
		if (idle == null && cost == CPUOptional.Cost.SACRIFICE_OTHER && payoff != null && payoff.trim().toLowerCase(Locale.ROOT).startsWith("play " + source.name().toLowerCase(Locale.ROOT) + " from the break zone")) {
			Matcher price = PRICE_FIELD_CARDS.matcher(CPUOptional.priceOf(fa.effectText()).trim());
			int given = price.matches() ? cheapestOwnFieldCost(price.group("what").trim(), Integer.parseInt(price.group("n")), isP1) : -1;
			if (given > source.cost()) idle = "it would give up a card of cost " + given + " for one of cost " + source.cost();
		}
		if (idle == null) idle = whyNotMakeUpCount(payoff, fa.effectText(), cost, source, isP1);
		if (idle == null && cost == CPUOptional.Cost.DULL) idle = whyNotDullForHaste(payoff, fa.effectText(), source, isP1);
		return new CPUOptional.Board(
				(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size(),
				(isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size(),
				mw.cannotLoseTheGame(isP1),
				idle,
				breakTargetCost(payoff, source, isP1),
				cardTrade(fa.effectText(), source, isP1, cost));
	}

	/** "cancel its effects", of what chose a card of its player's (20-117L Yuna). */
	private static final Pattern PAYOFF_CANCELS_THE_CHOICE = Pattern.compile("(?i)^cancel\\s+(?:its|their)\\s+effects?\\.?$");

	/** "Omega gains "Omega cannot be broken." until the end of the turn." (14-117L), paid for with a Counter as something chooses it. */
	private static final Pattern PAYOFF_UNBREAKABLE = Pattern.compile(
			"(?i)^(?<self>.+?)\\s+gains\\s+\"\\k<self>\\s+cannot\\s+be\\s+broken\\.?\"\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?$");

	private static final Pattern PRICE_ONE_BACKUP = Pattern.compile(
			"(?i)^remove\\s+1\\s+Backup(?<single>\\s+without\\s+《Multicard》)?\\s+you\\s+control\\s+from\\s+the\\s+game\\.?$");
	private static final Pattern PAYOFF_PLAYS_A_BACKUP = Pattern.compile("(?i)^play\\s+1\\s+Backup\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field\\b");

	/**
	 * Why {@code isP1} should not take {@code offer}, one of its Backups out of the game for another out of its hand (20-045C
	 * Botanist), or {@code null} when the one it would play costs more than the one it would remove, or for any other offer.
	 */
	private String whyNotSwapBackups(String payoff, String offer, boolean isP1) {
		String price = CPUOptional.priceOf(offer);
		Matcher gives = price == null ? null : PRICE_ONE_BACKUP.matcher(price.trim());
		if (gives == null || !gives.matches() || !PAYOFF_PLAYS_A_BACKUP.matcher(payoff.trim()).find()) return null;
		int given = Arrays.stream(mw.playerBackupCards(isP1)).filter(Objects::nonNull)
				.filter(c -> gives.group("single") == null || !c.multicard()).mapToInt(CardData::cost).min().orElse(0);
		int played = mw.playerHand(isP1).stream().filter(CardData::isBackup).mapToInt(CardData::cost).max().orElse(-1);
		return played > given ? null : "it would remove a Backup of cost " + given + " to play none that costs more";
	}

	/**
	 * What {@code source}'s own "When [it] is put from the field into the Break Zone, …" does, for an offer to put it there
	 * and nothing more (24-105R Malboro); {@code null} when it has none.
	 */
	private static String ownDepartureEffect(CardData source) {
		return source.autoAbilities().stream().filter(a -> a.trigger().equals("put into break zone"))
				.filter(a -> a.triggerCard() == null || a.triggerCard().isBlank() || a.triggerCard().trim().equalsIgnoreCase(source.name()))
				.map(AutoAbility::effectText).findFirst().orElse(null);
	}

	/**
	 * Whether the fight {@code effect} has {@code source} pick with one opposing Forward ("Morse and the chosen Forward deal
	 * damage equal to their respective power to the other.", 24-068H) can break one worth no less than it loses
	 * ({@link ComputerPlayer#fightEnd}); {@code null} for any other effect, or with no one to fight.
	 */
	Boolean winsItsFight(String effect, CardData source, boolean isP1) {
		if (effect == null) return null;
		GameContext.Fight fight = ActionResolver.aiFightOf(effect, source, new GameContextImpl(mw, isP1, false));
		List<ForwardTarget> foes = fight == null ? List.of() : opposingChoiceTargets(effect, source, isP1);
		return foes.isEmpty() ? null : foes.stream().filter(t -> !wastesAChoice(t, source)).map(t -> mw.cpuSeat().fightEnd(fight.striker(), t, fight.struckBack(), fight.boost()))
				.anyMatch(end -> end.foeFalls() && end.gain() >= 0);
	}

	/**
	 * Why {@code isP1} should not pay for {@code payoff}, a harm to an exact number of cards that the opponent has too
	 * few of, so that the rest is chosen from its own; {@code null} for any other payoff. "Dull them and Freeze them."
	 * (20-029C Jihl Nabaat, 23-028L Cecil) is weighed against what {@code offer} charges for it
	 * ({@link ComputerPlayer#whyNotHoldOwnToo}); nothing else is worth one of its own.
	 */
	private String whyNotMakeUpCount(String payoff, String offer, CPUOptional.Cost cost, CardData source, boolean isP1) {
		if (payoff == null || !PAYOFF_CHOICE.matcher(payoff).find()) return null;
		TargetSpec spec = ActionResolver.targetSpec(payoff, source);
		if (spec == null || spec.zone() != null || spec.upTo() || spec.opponentOnly() || choiceIsForOwn(payoff, spec)) return null;
		Map<Boolean, List<ForwardTarget>> bySide = mw.eligibleChoiceTargets(spec, source, isP1, false).stream()
				.collect(Collectors.partitioningBy(choiceServes(payoff, spec, isP1)));
		List<ForwardTarget> serve = bySide.get(true), own = bySide.get(false);
		if (serve.isEmpty() || serve.size() >= spec.maxCount()) return null;
		int owed = Math.min(own.size(), spec.maxCount() - serve.size());
		if (isP1 || !PAYOFF_HOLDS_DOWN.matcher(payoff).matches())
			return owed == 0 ? null : "its payoff has fewer opposing cards than it has to choose";
		String price = cost == CPUOptional.Cost.CP ? CPUOptional.priceOf(offer) : null;
		int[] tally = price == null ? null : tallyPayRun(price);
		CpPlan paid = tally == null || tally[0] == 0 ? null : aiPlanCp(false, tally[0], payRunElementNeeds(price), null, true);
		return mw.cpuSeat().whyNotHoldOwnToo(serve, own, owed, paid == null ? List.of() : paid.dulls(),
				paid == null ? List.of() : paid.discards(), CPUOptional.selfDamageIn(offer));
	}

	/** A payoff of nothing but Haste: "Chocobo gains Haste until the end of the turn." */
	private static final Pattern PAYOFF_IS_HASTE = Pattern.compile(
			"(?i)^(?<self>.+?)\\s+gains\\s+Haste\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?$");

	/**
	 * Why {@code isP1} should not dull what {@code offer} asks for so that {@code source} gains Haste (29-050C
	 * Chocobo), or {@code null} when the attack it buys is worth it: there has to be another card to dull, and one
	 * that could not attack this turn anyway or is no stronger than {@code source}.
	 */
	private String whyNotDullForHaste(String payoff, String offer, CardData source, boolean isP1) {
		Matcher haste = payoff == null ? null : PAYOFF_IS_HASTE.matcher(payoff.trim());
		if (haste == null || !haste.matches() || !haste.group("self").equalsIgnoreCase(source.name())) return null;
		ForwardTarget self = mw.findFieldSlot(source, isP1);
		if (self == null || !mw.attacksOnlyWithHaste(self)) return source.name() + " has no attack to gain by it";
		TargetSpec price = ActionResolver.targetSpec(CPUOptional.priceOf(offer).replaceFirst("(?i)^dull\\b", "choose") + ". Dull it.", source);
		if (price == null) return null;
		List<ForwardTarget> others = mw.eligibleChoiceTargets(price, source, isP1, false).stream().filter(t -> !t.equals(self)).toList();
		if (others.size() < price.maxCount()) return "it would have to dull " + source.name() + " itself";
		int power = mw.fieldForwardPower(isP1, self.zone(), self.idx());
		return mw.aiDullsFirst(others, price.maxCount(), source).stream().allMatch(t -> !mw.couldAttackThisTurn(t)
				|| mw.fieldForwardPower(isP1, t.zone(), t.idx()) <= power) ? null : "what it would dull attacks better than " + source.name();
	}

	/** "choose 2 Characters. Dull them and Freeze them." and nothing more. */
	private static final Pattern PAYOFF_HOLDS_DOWN = Pattern.compile(
			"(?i)^choose\\s+\\d+\\s+[^.]+\\.\\s+Dull\\s+(?:it|them)\\s+and\\s+Freeze\\s+(?:it|them)\\.?$");

	/**
	 * For a payoff dealing damage to one opposing Forward — the one whose arrival fired it ("deal that
	 * Forward 9000 damage", 28-010R Jack Garland; "deal it 8000 damage", 19-008R Buffasaur) or one it
	 * chooses ("choose 1 Forward. Deal it 10000 damage.", 16-018C Lilty) — whether it is worth what is
	 * sacrificed for it (you-may decision 16): the damage breaks a Forward it reaches by itself — the one
	 * that takes it, where that is another ({@link DamageResolver#takerOf}) — or a
	 * follow-up the AI can still play this turn would then finish it
	 * ({@link ComputerPlayer#followUpFinishes}, without {@code spent}). {@code null} for any other
	 * payoff, or where the arrival cannot be found — the site's answer stands.
	 */
	Boolean sacrificedDamageFinishes(String payoff, CardData source, boolean isP1, CardData spent) {
		if (payoff == null) return null;
		String first = payoff.trim().split("(?<=[.!])\\s+(?=[A-Z])", 2)[0].trim();
		int damage;
		List<ForwardTarget> reach;
		Matcher arrival = SACRIFICE_PAYOFF_ON_ARRIVAL.matcher(first);
		Matcher chosen = PAYOFF_DAMAGES_ONE.matcher(payoff.trim());
		if (arrival.matches() && arrival.group("verb").equalsIgnoreCase("deal") && arrival.group("tail") != null) {
			CardData arrived = mw.triggeringEnteredCard;
			if (arrived == null || !Boolean.valueOf(!isP1).equals(mw.gameState.getIdentity().get(arrived))) return null;
			ForwardTarget t = enteringCardTarget(arrived, !isP1);
			if (t == null) return null;
			damage = Integer.parseInt(arrival.group("tail").replaceAll("\\D", ""));
			reach = List.of(t);
		} else if (chosen.matches()) {
			damage = Integer.parseInt(chosen.group("n"));
			reach = opposingChoiceTargets(payoff, source, isP1).stream().filter(t -> !wastesAChoice(t, source)).toList();
		} else {
			return null;
		}
		ComputerPlayer cpu = !isP1 && mw.opponent instanceof ComputerPlayer c ? c : null;
		for (ForwardTarget aimed : reach) {
			ForwardTarget t = mw.damageResolver.takerOf(aimed);
			if (t.isP1() != aimed.isP1()) continue;   // it would be dealt to the AI's own side
			if (mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), 0)) continue;   // doomed already
			if (mw.fieldForwardTrait(t.isP1(), t.zone(), t.idx(), CardData.Trait.CANNOT_BE_BROKEN)) continue;
			if (mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), damage)) return true;
			if (cpu != null && cpu.followUpFinishes(t, damage, spent)) return true;
		}
		return false;
	}

	/** "deal N damage to all the Forwards opponent controls." — 9-048C Seven's arrival. */
	private static final Pattern EFFECT_DAMAGES_ALL_OPPOSING = Pattern.compile(
			"(?is)^deal\\s+(?<n>\\d+)\\s+damage\\s+to\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls\\s*\\.?(?:\\s*This\\s+damage\\s+cannot\\s+be\\s+reduced\\.)?"
			+ "(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.)*$");

	/** The N of an effect that is "deal N damage to all the Forwards opponent controls." and nothing else; 0 otherwise. */
	static int damageToAllOpposing(String effect) {
		if (effect == null) return 0;
		Matcher m = EFFECT_DAMAGES_ALL_OPPOSING.matcher(effect.trim());
		return m.matches() ? Integer.parseInt(m.group("n")) : 0;
	}

	/** {@code card}'s own enters-the-field abilities' effects. */
	static List<String> ownArrivalEffects(CardData card) {
		return ownArrivals(card).stream().map(fa -> fa.effectText().trim()).toList();
	}

	/** {@code card}'s own "When [it] enters the field, …" abilities. */
	static List<AutoAbility> ownArrivals(CardData card) {
		List<AutoAbility> out = new ArrayList<>();
		for (AutoAbility fa : card.autoAbilities()) {
			if (!fa.trigger().equals("enters the field")) continue;
			String subject = fa.triggerCard() == null ? "" : fa.triggerCard().trim();
			if (subject.isEmpty() || subject.equalsIgnoreCase(card.name())) out.add(fa);
		}
		return out;
	}

	/**
	 * Whether {@code payoff}, what {@code source} does as it enters, is worth a hand card to {@code isP1}'s side, {@code source} being
	 * yet to be cast: as the same payoff would be, offered for "discard 1 card" ({@link CPUOptional}). A fight it picks is judged on its
	 * printed power.
	 */
	boolean arrivalWorthACard(String payoff, CardData source, boolean isP1) {
		if (ActionResolverPatterns.FOLLOWUP_MUTUAL_POWER_DAMAGE.matcher(payoff).find()
				&& opposingChoiceTargets(payoff, source, isP1).stream().noneMatch(t -> !wastesAChoice(t, source) && mw.damageResolver.breaksTaker(t, source.power())
						&& (mw.fieldForwardPower(t.isP1(), t.zone(), t.idx()) < source.power() || fieldCardData(t).cost() >= source.cost()))) return false;
		AutoAbility offer = ownArrivals(source).get(0).withOptionalEffectText("discard 1 card. When you do so, " + payoff);
		String text = offer.effectText();
		return CPUOptional.decide(new CPUOptional.Offer(CPUOptional.costOf(text, source), text, CPUOptional.drawsIn(text), CPUOptional.millsIn(text),
				CPUOptional.selfDamageIn(text), () -> true), boardOf(isP1, offer, source)).accept();
	}

	/** "choose 1 Forward opponent controls. Return it to its owner's hand." (21-112C Ninja) and nothing more. */
	private static final Pattern PAYOFF_RETURNS_ONE = Pattern.compile(
			"(?i)^choose\\s+1\\s+(?:(?!you\\s+control)[^.])*?\\bForward\\b(?:(?!you\\s+control)[^.])*\\.\\s+Return\\s+it\\s+to\\s+its\\s+owner's\\s+hand\\.?$");

	/**
	 * Whether {@code card}'s own enters-the-field ability is a removal of an opposing Forward, by its
	 * wording alone: a lone break (18-116L Sephiroth) or return to hand (21-112C Ninja) of a chosen one, damage to a chosen one (8-100R
	 * Jinnai, 28-041C Edge), damage to all of them (9-048C Seven), power taken from the second of two
	 * chosen (18-123L Sonon). The arrival use a Back Attack
	 * Character is kept in hand for (cpu-decisions.md OT 4); {@link #arrivalRemoves}
	 * says whether it would land now.
	 */
	static boolean arrivalIsRemoval(CardData card) {
		for (String e : ownArrivalEffects(card)) {
			Matcher breaks = PAYOFF_BREAKS_ONE.matcher(e);
			if (breaks.matches() && breaks.group("choice") != null) return true;
			if (PAYOFF_RETURNS_ONE.matcher(e).matches() || PAYOFF_DAMAGES_ONE.matcher(e).matches() || EFFECT_DAMAGES_ALL_OPPOSING.matcher(e).matches()
					|| ARRIVAL_LATTER_LOSES.matcher(e).find()) return true;
		}
		return false;
	}

	/**
	 * What {@code card}'s own enters-the-field removal would take if it arrived on {@code isP1}'s side
	 * now — "it breaks a cost-4 Forward", "its 4000 damage breaks a Forward" — or {@code null} when it
	 * would remove nothing (no eligible opposing Forward, damage that breaks none) or is no removal.
	 * Printed damage against power left, so a damage boost is not counted.
	 */
	String arrivalRemoves(CardData card, boolean isP1) {
		for (String e : ownArrivalEffects(card)) {
			Matcher breaks = PAYOFF_BREAKS_ONE.matcher(e);
			if (breaks.matches() && breaks.group("choice") != null) {
				int cost = breakTargetCost(e, card, isP1);
				if (cost >= 0) return "its arrival breaks a cost-" + cost + " Forward";
				continue;
			}
			if (PAYOFF_RETURNS_ONE.matcher(e).matches()) {
				int cost = opposingChoiceTargets(e, card, isP1).stream().filter(t -> !wastesAChoice(t, card)).mapToInt(t -> fieldCardData(t).cost()).max().orElse(-1);
				if (cost >= 0) return "its arrival returns a cost-" + cost + " Forward to hand";
				continue;
			}
			Matcher one = PAYOFF_DAMAGES_ONE.matcher(e);
			if (one.matches()) {
				int n = Integer.parseInt(one.group("n"));
				if (opposingChoiceTargets(e, card, isP1).stream()
						.anyMatch(t -> !wastesAChoice(t, card) && mw.damageResolver.breaksTaker(t, n) && !mw.damageResolver.breaksTaker(t, 0)))
					return "its arrival's " + n + " damage breaks a Forward";
				continue;
			}
			Matcher all = EFFECT_DAMAGES_ALL_OPPOSING.matcher(e);
			if (all.matches()) {
				int n = Integer.parseInt(all.group("n"));
				if (mw.damageResolver.sweepBreaks(forwardSlots(!isP1, null), n).stream().anyMatch(t -> t.isP1() != isP1
						&& !mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), 0)))
					return "its arrival's " + n + " damage to every opposing Forward breaks one";
			}
		}
		int taken = costTakenByArrivalPowerLoss(card, isP1);
		return taken < 0 ? null : "its arrival leaves a cost-" + taken + " Forward no power";
	}

	/** "…, the former gains +5000 power and the latter loses 5000 power." — 18-123L Sonon's arrival. */
	private static final Pattern ARRIVAL_LATTER_LOSES = Pattern.compile(
			"(?i)\\bchoose\\s+1\\s+Forward\\s+and\\s+up\\s+to\\s+1\\s+other\\s+Forward\\.[^.]*\\bthe\\s+latter\\s+loses\\s+(?<n>\\d+)\\s+power\\b");

	/**
	 * The printed cost of the cheapest opposing Forward that {@code card}'s own arrival, on {@code isP1}'s
	 * side now, would leave with no power ({@link #ARRIVAL_LATTER_LOSES}), or {@code -1} when there is none.
	 */
	int costTakenByArrivalPowerLoss(CardData card, boolean isP1) {
		int cheapest = -1;
		for (String e : ownArrivalEffects(card)) {
			Matcher m = ARRIVAL_LATTER_LOSES.matcher(e);
			if (!m.find()) continue;
			int n = Integer.parseInt(m.group("n"));
			for (ForwardTarget t : forwardSlots(!isP1, null)) {
				CardData c = fieldCardData(t);
				if (mw.isProtectedFromChoice(c, t.isP1(), false, false, card)
						|| mw.fieldForwardPower(t.isP1(), t.zone(), t.idx()) - mw.fieldCombatDamage(t.isP1(), t.zone(), t.idx()) > n) continue;
				if (cheapest < 0 || c.cost() < cheapest) cheapest = c.cost();
			}
		}
		return cheapest;
	}

	/** "discard N &lt;what&gt;" — a discard price, as {@link CPUOptional#priceOf} reads it. */
	private static final Pattern PRICE_DISCARDS = Pattern.compile(
			"(?is)^discard\\s+(?<n>\\d+)\\s+(?<what>.+?)(?:\\s+from\\s+your\\s+hand)?\\s*\\.?$");

	/**
	 * "put / remove / return N &lt;what&gt; … into the Break Zone / from the game / to its owner's
	 * hand" — a price paid with the controller's own field cards.
	 */
	private static final Pattern PRICE_FIELD_CARDS = Pattern.compile(
			"(?is)^(?:put|remove|return)\\s+(?<n>\\d+)\\s+(?<what>.+?)\\s+"
			+ "(?:into\\s+the\\s+Break\\s+Zone|from\\s+the\\s+game|to\\s+its\\s+owner's\\s+hand)\\s*\\.?$");

	/** "choose 1 …. Deal it N damage." — damage to one chosen Forward, and nothing else. */
	private static final Pattern PAYOFF_DAMAGES_ONE = Pattern.compile(
			"(?is)^choose\\s+1\\s+[^.]+\\.\\s+deal\\s+it\\s+(?<n>\\d+)\\s+damage\\s*\\.?$");

	/** "choose 1 …. It loses N power until the end of the turn." — 15-112R's, which breaks as damage would. */
	private static final Pattern PAYOFF_POWER_LOSS_ONE = Pattern.compile(
			"(?is)^choose\\s+1\\s+[^.]+\\.\\s+it\\s+loses\\s+(?<n>\\d+)\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\s*\\.?$");

	/** "deal N damage to all the Forwards [other than X]." — 14-011H Susano's, both sides. */
	private static final Pattern PAYOFF_SWEEP_DAMAGE = Pattern.compile(
			"(?is)^deal\\s+(?<n>\\d+)\\s+damage\\s+to\\s+all\\s+the\\s+Forwards(?:\\s+other\\s+than\\s+(?<other>.+?))?\\s*\\.?$");

	/** "all the Forwards [other than X] lose N power until the end of the turn." — 26-114H Asura's, both sides. */
	private static final Pattern PAYOFF_SWEEP_POWER_LOSS = Pattern.compile(
			"(?is)^all\\s+the\\s+Forwards(?:\\s+other\\s+than\\s+(?<other>.+?))?\\s+lose\\s+(?<n>\\d+)\\s+power\\s+"
			+ "until\\s+the\\s+end\\s+of\\s+the\\s+turn\\s*\\.?$");

	/**
	 * What {@code effectText}'s price in cards trades on {@code isP1}'s board, for
	 * {@link CPUOptional}'s card-price rules; {@code null} for a price not paid in cards
	 * ({@link CPUOptional#CARD_PRICES}), or one not printed as "discard N …" / "put / remove / return
	 * N … you control …".
	 */
	CPUOptional.CardTrade cardTrade(String effectText, CardData source, boolean isP1, CPUOptional.Cost cost) {
		if (!CPUOptional.CARD_PRICES.contains(cost)) return null;
		String price = CPUOptional.priceOf(effectText);
		String payoff = CPUOptional.payoffOf(effectText);
		if (price == null || payoff == null) return null;
		boolean discard = cost == CPUOptional.Cost.DISCARD;
		Matcher pm = (discard ? PRICE_DISCARDS : PRICE_FIELD_CARDS).matcher(price.trim());
		if (!pm.matches()) return null;
		int cards = Integer.parseInt(pm.group("n"));
		// What the AI would give up — its cheapest — told for a discard of any card, and for its own
		// field cards of a type (and Element) the price names.
		int thrown = -1;
		List<CardData> hand = mw.playerHand(isP1);
		if (discard && pm.group("what").trim().matches("(?i)cards?") && hand.size() >= cards) {
			List<CardData> pool = new ArrayList<>(hand);
			thrown = 0;
			for (int i = 0; i < cards; i++) thrown += pool.remove(MainWindow.pickWorstHandCard0(pool)).cost();
		} else if (!discard) {
			thrown = cheapestOwnFieldCost(pm.group("what").trim(), cards, isP1);
		}
		boolean noLandingCard = false;
		if (discard) {
			DiscardPlan plan = discardPlan(effectText, source, isP1);
			noLandingCard = plan.keyed() && plan.pick() == null;
		}
		int[] sweep = sweepCosts(payoff, isP1);
		// Putting a card of its own into the Break Zone for damage counts a follow-up that would
		// finish the Forward (decision 16, 23-119R Vincent's shape); a discard does not (decision 12).
		boolean weak = damageBreaksNothing(payoff, source, isP1);
		if (weak && cost == CPUOptional.Cost.SACRIFICE_OTHER
				&& Boolean.TRUE.equals(sacrificedDamageFinishes(payoff, source, isP1, null))) weak = false;
		return new CPUOptional.CardTrade(cards, thrown, boughtCost(payoff, source, isP1),
				weak, noLandingCard,
				sweep == null ? -1 : sweep[0], sweep == null ? -1 : sweep[1],
				!discard && PAYOFF_OPPONENT_GIVES_UP_ONE.matcher(payoff.trim()).matches());
	}

	/** "your opponent selects 1 Forward they control. Put it into the Break Zone." — 22-103C Faris's, and 10-028L Cloud of Darkness's of a dull one. */
	private static final Pattern PAYOFF_OPPONENT_GIVES_UP_ONE = Pattern.compile(
			"(?is)^your\\s+opponent\\s+selects\\s+1\\s+(?<dull>dull\\s+)?Forward\\s+(?:they\\s+control|he/she\\s+controls)\\.\\s+"
			+ "Put\\s+it\\s+into\\s+the\\s+Break\\s+Zone\\s*\\.?$");

	/**
	 * For a payoff that sweeps every Forward on both sides, the summed printed cost of what it would
	 * break — {@code [opponent's, own]} — or {@code null} for any other payoff. The Forward the sweep
	 * excepts by name is left out; printed damage, or power lost, against power left. Damage is dealt to
	 * whoever takes it ({@link DamageResolver#sweepBreaks}); power is lost by the Forward itself.
	 */
	private int[] sweepCosts(String payoff, boolean isP1) {
		Matcher all = PAYOFF_SWEEP_ALL.matcher(payoff.trim());
		if (all.matches()) {
			int[] taken = new int[2];
			for (boolean side : new boolean[] { isP1, !isP1 })
				taken[side == isP1 ? 1 : 0] = mw.slotsOfType(side, true, false, all.group("monsters") != null).stream()
						.map(mw::fieldCardDataOrNull)
						.filter(c -> (all.group("other") == null || !c.name().equalsIgnoreCase(all.group("other").trim())))
						.mapToInt(CardData::cost).sum();
			return taken;
		}
		Matcher m = PAYOFF_SWEEP_DAMAGE.matcher(payoff.trim());
		boolean damage = m.matches();
		if (!damage) m = PAYOFF_SWEEP_POWER_LOSS.matcher(payoff.trim());
		if (!m.matches()) return null;
		int amount = Integer.parseInt(m.group("n"));
		String other = m.group("other") == null ? null : m.group("other").trim();
		int[] broken = new int[2];
		List<ForwardTarget> swept = new ArrayList<>(forwardSlots(false, other));
		swept.addAll(forwardSlots(true, other));
		List<ForwardTarget> falls = damage ? mw.damageResolver.sweepBreaks(swept, amount)
				: swept.stream().filter(t -> mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), amount)).toList();
		for (ForwardTarget t : falls)
			broken[t.isP1() == isP1 ? 1 : 0] += mw.fieldCardAt(t.isP1(), t.zone(), t.idx()).cost();
		return broken;
	}

	/** "remove all the Forwards and Monsters other than Shantotto from the game." (22-118H) — both sides, whatever their power. */
	private static final Pattern PAYOFF_SWEEP_ALL = Pattern.compile(
			"(?is)^(?:break|remove)\\s+all\\s+the\\s+Forwards(?<monsters>\\s+and\\s+Monsters)?"
			+ "(?:\\s+other\\s+than\\s+(?<other>.+?))?(?:\\s+from\\s+the\\s+game)?\\s*\\.?$");

	/** The slots of {@code isP1}'s Forwards, but for any named {@code except} ({@code null}: none). */
	private List<ForwardTarget> forwardSlots(boolean isP1, String except) {
		return mw.slotsOfType(isP1, true, false, false).stream()
				.filter(t -> except == null || !mw.fieldCardDataOrNull(t).name().equalsIgnoreCase(except)).toList();
	}

	/**
	 * The printed cost of what {@code payoff} buys: the opposing card it breaks
	 * ({@link #breakTargetCost}), the cheapest of those the opponent may give up where the pick is theirs
	 * ({@link #PAYOFF_OPPONENT_GIVES_UP_ONE}), or the source itself brought back — 14-031R Good King Moggle Mog
	 * XII's "return [Self] to your hand", 23-002L Caius's "play [Self] from the Break Zone onto the
	 * field dull". {@code -1} for anything else.
	 */
	private int boughtCost(String payoff, CardData source, boolean isP1) {
		int broken = breakTargetCost(payoff, source, isP1);
		if (broken >= 0) return broken;
		Matcher theirs = PAYOFF_OPPONENT_GIVES_UP_ONE.matcher(payoff.trim());
		if (theirs.matches())
			return mw.fieldCards(!isP1).stream().filter(c -> c != null && (c.isForward() || mw.actsAsForward(c, !isP1)))
					.filter(c -> theirs.group("dull") == null || mw.fieldSlotStateAt(mw.findFieldSlot(c, !isP1)) == CardState.DULL)
					.mapToInt(CardData::cost).min().orElse(-1);
		String self = Pattern.quote(source.name());
		if (payoff.trim().matches("(?is)^(?:return\\s+" + self + "\\s+to\\s+your\\s+hand"
				+ "|play\\s+" + self + "\\s+from\\s+the\\s+Break\\s+Zone\\s+onto\\s+the\\s+field(?:\\s+dull)?)\\s*\\.?$"))
			return source.cost();
		Matcher dig = PAYOFF_DIGS_CHARACTERS_ONTO_FIELD.matcher(payoff.trim());
		if (dig.find()) {
			// The deck's own Characters, which its owner can count: what N of them are worth on average.
			String not = dig.group("not") == null ? null : dig.group("not").trim();
			double[] costs = (isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).stream()
					.filter(c -> c.isForward() || c.isBackup() || c.isMonster())
					.filter(c -> not == null || !c.name().equalsIgnoreCase(not))
					.mapToDouble(CardData::cost).toArray();
			if (costs.length == 0) return -1;
			return (int) Math.round(Integer.parseInt(dig.group("n")) * Arrays.stream(costs).average().orElse(0));
		}
		return -1;
	}

	/**
	 * "turn over one card at a time from the top of your deck until N Characters [other than Card Name
	 * X] are revealed. Play them onto the field." — 20-001R Ardyn's dig.
	 */
	private static final Pattern PAYOFF_DIGS_CHARACTERS_ONTO_FIELD = Pattern.compile(
			"(?is)^turn\\s+over\\s+one\\s+card\\s+at\\s+a\\s+time\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+until\\s+"
			+ "(?<n>\\d+)\\s+Characters(?:\\s+other\\s+than\\s+Card\\s+Name\\s+(?<not>[^.]+?))?\\s+are\\s+revealed\\.\\s+"
			+ "Play\\s+them\\s+onto\\s+the\\s+field\\b");

	/** "[Element] Backup(s) / Forward(s) / Character(s) / Monster(s) [other than X] you control" — a field price's cards. */
	private static final Pattern OWN_FIELD_CARDS = Pattern.compile(
			"(?i)^(?:(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?<type>Backup|Forward|Character|Monster)s?"
			+ "(?:\\s+other\\s+than\\s+(?<other>.+?))?\\s+you\\s+control$");

	/**
	 * The summed printed cost of the {@code count} cheapest of {@code isP1}'s own field cards that
	 * {@code what} names — what the AI would pay with — or {@code -1} when {@code what} is not read
	 * or the field holds too few.
	 */
	private int cheapestOwnFieldCost(String what, int count, boolean isP1) {
		Matcher m = OWN_FIELD_CARDS.matcher(what);
		if (!m.matches()) return -1;
		String type = m.group("type").toLowerCase(Locale.ROOT);
		String elem = m.group("elem");
		String other = m.group("other") == null ? null : m.group("other").trim();
		int[] costs = mw.fieldCards(isP1).stream()
				.filter(c -> c != null)
				.filter(c -> switch (type) {
					case "backup"  -> c.isBackup();
					case "forward" -> isForwardOnField(c);
					case "monster" -> c.countsAsMonster();
					default        -> c.isForward() || c.isBackup() || c.isMonster();
				})
				.filter(c -> elem == null || mw.effectiveContainsElement(c, elem))
				.filter(c -> other == null || !c.name().equalsIgnoreCase(other))
				.mapToInt(CardData::cost).sorted().toArray();
		if (costs.length < count) return -1;
		return Arrays.stream(costs, 0, count).sum();
	}

	/**
	 * Whether {@code payoff} is damage, or a loss of power until the end of the turn, to one chosen
	 * Forward that would break none of the opposing ones it can choose, as the board stands — printed
	 * amount against power left, so a damage boost is not counted. {@code false} when there is no
	 * opposing Forward to choose at all, which {@link #nothingToActOn} answers.
	 */
	private boolean damageBreaksNothing(String payoff, CardData source, boolean isP1) {
		Matcher m = PAYOFF_DAMAGES_ONE.matcher(payoff.trim());
		boolean damage = m.matches();
		if (!damage) m = PAYOFF_POWER_LOSS_ONE.matcher(payoff.trim());
		if (!m.matches()) return false;
		List<ForwardTarget> opposing = opposingChoiceTargets(payoff, source, isP1);
		int n = Integer.parseInt(m.group("n"));
		return !opposing.isEmpty() && opposing.stream().filter(t -> !wastesAChoice(t, source)).noneMatch(t -> damage
				? mw.damageResolver.breaksTaker(t, n) : mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), n));
	}

	/** The opposing Forwards and Monsters the choice leading {@code payoff} can reach. */
	private List<ForwardTarget> opposingChoiceTargets(String payoff, CardData source, boolean isP1) {
		TargetSpec spec = ActionResolver.targetSpec(payoff, source);
		if (spec == null || spec.zone() != null) return List.of();
		return mw.eligibleChoiceTargets(spec, source, isP1, false).stream()
				.filter(t -> t.isP1() != isP1 && t.zone() != ForwardTarget.CardZone.BACKUP)
				.toList();
	}

	/**
	 * Which card in a seat's hand to discard so that a payoff turning on the discarded card lands
	 * best. {@code keyed} is false for a payoff that does not, which the AI pays with its cheapest
	 * cards as ever; {@code pick} is {@code null} when no card in hand would make it land.
	 */
	record DiscardPlan(boolean keyed, CardData pick) {
		static final DiscardPlan NOT_KEYED = new DiscardPlan(false, null);
	}

	/** "choose 1 …. Deal it damage equal to the discarded Forward's power." (18-057C Kolka) */
	private static final Pattern PAYOFF_DAMAGE_IS_DISCARDED_POWER = Pattern.compile(
			"(?is)^choose\\s+1\\s+[^.]+\\.\\s+deal\\s+it\\s+damage\\s+equal\\s+to\\s+the\\s+discarded\\s+Forward's\\s+power\\s*\\.?$");

	/**
	 * "choose 1 …. Deal it 1000 damage for each CP required to cast the discarded card. If the
	 * discarded card is a Job Member of the Turks, also deal it 5000 damage." (17-098R Cissnei)
	 */
	private static final Pattern PAYOFF_DAMAGE_PER_DISCARDED_CP = Pattern.compile(
			"(?is)^choose\\s+1\\s+[^.]+\\.\\s+deal\\s+it\\s+(?<per>\\d+)\\s+damage\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+cast\\s+"
			+ "the\\s+discarded\\s+card\\.(?:\\s+If\\s+the\\s+discarded\\s+card\\s+is\\s+a\\s+Job\\s+(?<job>[^,]+),\\s+also\\s+"
			+ "deal\\s+it\\s+(?<extra>\\d+)\\s+damage\\s*\\.?)?\\s*$");

	/** "… all the Forwards of cost N opponent controls" — 8-039C Time Mage's freeze, filled in. */
	private static final Pattern PAYOFF_OPPOSING_FORWARDS_OF_COST = Pattern.compile(
			"(?i)\\ball\\s+the\\s+Forwards\\s+of\\s+cost\\s+(\\d+)\\s+opponent\\s+controls\\b");

	/** "search for 1 Forward of cost N …" — 7-017H Meeth's search, filled in. */
	private static final Pattern PAYOFF_SEARCHES_FORWARD_OF_COST = Pattern.compile(
			"(?i)^search\\s+for\\s+1\\s+Forward\\s+of\\s+cost\\s+(\\d+)\\b");

	/**
	 * The discard that makes {@code effectText}'s payoff land best, for a payoff that turns on the
	 * discarded card: 27-067C Pictomancer, 8-039C Time Mage and 7-017H Meeth's "of the same cost as
	 * the discarded card", 18-057C Kolka's damage equal to the discarded Forward's power, 17-098R
	 * Cissnei's 1000 per CP. Each card the price can take is scored by what its discard would do —
	 * the dearest opposing card broken, the most opposing Forwards frozen, a Forward left in the deck
	 * to find — and the cheapest of the best-scoring is the pick.
	 */
	DiscardPlan discardPlan(String effectText, CardData source, boolean isP1) {
		if (effectText == null) return DiscardPlan.NOT_KEYED;
		String text = effectText.trim();
		Predicate<CardData> takes = c -> true;
		ToIntFunction<CardData> score;
		Matcher same = ActionResolverPatterns.DISCARD_THEN_SAME_AS_DISCARDED.matcher(text);
		if (same.matches() && ActionResolverPatterns.SAME_COST_AS_DISCARDED.matcher(same.group("payoff")).find()) {
			String payoff = same.group("payoff").trim();
			score = c -> sameCostScore(ActionResolverHand.fillSameAsDiscarded(payoff, true, String.valueOf(c.cost())),
					source, isP1);
		} else {
			String price = CPUOptional.priceOf(text);
			String payoff = CPUOptional.payoffOf(text);
			if (price == null || payoff == null) return DiscardPlan.NOT_KEYED;
			Matcher pm = PRICE_DISCARDS.matcher(price.trim());
			if (!pm.matches() || !pm.group("n").equals("1")) return DiscardPlan.NOT_KEYED;
			String what = pm.group("what").trim();
			Matcher power = PAYOFF_DAMAGE_IS_DISCARDED_POWER.matcher(payoff.trim());
			Matcher perCp = PAYOFF_DAMAGE_PER_DISCARDED_CP.matcher(payoff.trim());
			if (power.matches() && what.equalsIgnoreCase("Forward")) {
				takes = CardData::isForward;
				score = c -> dearestBrokenBy(c.power(), payoff, source, isP1);
			} else if (perCp.matches() && what.equalsIgnoreCase("card")) {
				int per = Integer.parseInt(perCp.group("per"));
				String job = perCp.group("job");
				int extra = perCp.group("extra") != null ? Integer.parseInt(perCp.group("extra")) : 0;
				score = c -> dearestBrokenBy(per * c.cost()
						+ (job != null && CardFilters.meetsJobFilter(c, job.trim()) ? extra : 0), payoff, source, isP1);
			} else return DiscardPlan.NOT_KEYED;
		}
		int best = -1;
		List<CardData> bestCards = new ArrayList<>();
		for (CardData c : mw.playerHand(isP1)) {
			if (!takes.test(c)) continue;
			int s = score.applyAsInt(c);
			if (s < 0) continue;
			if (s > best) { best = s; bestCards.clear(); }
			if (s == best) bestCards.add(c);
		}
		return new DiscardPlan(true, bestCards.isEmpty() ? null : bestCards.get(MainWindow.pickWorstHandCard0(bestCards)));
	}

	/**
	 * What a "same cost as the discarded card" payoff, filled in with one card's cost, would do:
	 * the most opposing Forwards a freeze of that cost reaches, the dearest opposing card a choice of
	 * it can take, 0 for a search the deck can answer — and {@code -1} when it would do nothing. A
	 * filled payoff this does not read scores 0, landing as far as can be told.
	 */
	private int sameCostScore(String filled, CardData source, boolean isP1) {
		Matcher all = PAYOFF_OPPOSING_FORWARDS_OF_COST.matcher(filled);
		if (all.find()) {
			int cost = Integer.parseInt(all.group(1));
			long n = mw.controlledForwards(!isP1).stream().filter(f -> f.cost() == cost).count();
			return n > 0 ? (int) n : -1;
		}
		Matcher search = PAYOFF_SEARCHES_FORWARD_OF_COST.matcher(filled);
		if (search.find()) {
			int cost = Integer.parseInt(search.group(1));
			return (isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).stream()
					.anyMatch(c -> c.isForward() && c.cost() == cost) ? 0 : -1;
		}
		if (!PAYOFF_CHOICE.matcher(filled).find() || ActionResolver.targetSpec(filled, source) == null) return 0;
		return opposingChoiceTargets(filled, source, isP1).stream().filter(t -> !wastesAChoice(t, source))
				.mapToInt(t -> fieldCardData(t).cost()).max().orElse(-1);
	}

	/** The printed cost of the dearest opposing Forward {@code damage} would break, wherever it lands, or {@code -1}. */
	private int dearestBrokenBy(int damage, String payoff, CardData source, boolean isP1) {
		if (damage <= 0) return -1;
		return opposingChoiceTargets(payoff, source, isP1).stream()
				.filter(t -> !wastesAChoice(t, source) && mw.damageResolver.breaksTaker(t, damage))
				.mapToInt(t -> fieldCardData(mw.damageResolver.takerOf(t)).cost()).max().orElse(-1);
	}

	/** A payoff that breaks one card and does nothing else: "break it." or "choose 1 … Break it." */
	private static final Pattern PAYOFF_BREAKS_ONE = Pattern.compile(
			"(?is)^(?:(?<choice>choose\\s+1\\s+[^.]+)\\.\\s+)?break\\s+it\\s*\\.?$");

	/**
	 * The printed cost of the opposing card {@code payoff} would break, for {@link CPUOptional}'s break
	 * chance, or {@code -1} when the payoff is not a lone break of an opposing card or there is none
	 * to break. "break it." is the card whose arrival fired the ability (26-031H Cid Raines); "choose 1
	 * … Break it." is the dearest opposing card the choice reaches (28-058R Arciela, 12-073C Red Mage),
	 * which is the one the AI picks for a removal ({@code GameContextImpl.aiSelectCharacters}).
	 */
	int breakTargetCost(String payoff, CardData source, boolean isP1) {
		if (payoff == null) return -1;
		Matcher m = PAYOFF_BREAKS_ONE.matcher(payoff.trim());
		if (!m.matches()) return -1;
		if (m.group("choice") == null) {
			CardData arrived = mw.triggeringEnteredCard;
			if (arrived == null || !Boolean.valueOf(!isP1).equals(mw.gameState.getIdentity().get(arrived))) return -1;
			return enteringCardTarget(arrived, !isP1) != null ? arrived.cost() : -1;
		}
		TargetSpec spec = ActionResolver.targetSpec(payoff, source);
		if (spec == null || spec.zone() != null) return -1;
		return mw.eligibleChoiceTargets(spec, source, isP1, false).stream()
				.filter(t -> t.isP1() != isP1 && !wastesAChoice(t, source))
				.mapToInt(t -> fieldCardData(t).cost())
				.max().orElse(-1);
	}

	/** "Your opponent discards …", "your opponent reveals their hand. …" (24-046R Leech Bat): it needs a card in the opponent's hand. */
	private static final Pattern PAYOFF_OPPONENT_DISCARDS = Pattern.compile(
			"(?i)^your\\s+opponent\\s+(?:(?:randomly\\s+)?discards|reveals\\s+their\\s+hand)\\b");

	/** "gain 《C》…" — Crystals, which keep from turn to turn but are worth having only to spend. */
	private static final Pattern PAYOFF_GAINS_CRYSTALS = Pattern.compile("(?i)^gain\\s+《C》");

	/** A gain of Crystals in a card's text, which is not a use of them: "gain 《C》《C》", "gain 《C》 for each CP paid as X". */
	private static final Pattern GAINS_CRYSTALS = Pattern.compile("(?i)\\bgains?\\s+(?:《C》)+(?:\\s+for\\s+each\\b[^.]*)?");

	/** Crystals in a card's text once its gains are taken out: a 《C》 cost, "for each Crystal you have". */
	private static final Pattern SPENDS_CRYSTALS = Pattern.compile("《C》|\\bCrystals?\\b");

	/** Whether {@code card}'s text uses Crystals — a 《C》 cost, or a reading of them — rather than only gaining them. */
	static boolean usesCrystals(CardData card) {
		String text = card == null ? null : card.textEn();
		return text != null && SPENDS_CRYSTALS.matcher(GAINS_CRYSTALS.matcher(text).replaceAll("")).find();
	}

	/** Whether any of {@code isP1}'s own cards — deck, hand, field, LB deck — uses Crystals. */
	private boolean ownCardsUseCrystals(boolean isP1) {
		return Stream.of(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck(),
						mw.playerHand(isP1), mw.fieldCards(isP1),
						isP1 ? mw.gameState.getP1LbDeck() : mw.gameState.getP2LbDeck())
				.flatMap(Collection::stream)
				.anyMatch(AutoAbilityTriggers::usesCrystals);
	}

	/**
	 * A payoff that reaches the opponent's Forwards without choosing among them: "your opponent
	 * selects 1 Forward they control" (23-117L) and a sweep of "all the Forwards opponent controls"
	 * (21-086C). The selection is read only where nothing else is selected beside the Forward —
	 * 27-101L's "… and up to 1 Backup they control" is not. Group {@code dull}: only a dull one will
	 * do (10-028L Cloud of Darkness). Group {@code monsters}: a Monster will do as well (24-077H The Emperor).
	 */
	private static final Pattern PAYOFF_OPPOSING_FORWARDS = Pattern.compile(
			"(?i)^(?:your\\s+opponent\\s+selects\\s+(?:up\\s+to\\s+)?\\d+\\s+(?<dull>dull\\s+)?Forwards?\\s+"
			+ "(?:they|he/she)\\s+controls?(?=\\s*[.!]|\\s+for\\s+each\\b)"
			+ "|[^.]*\\ball\\s+the\\s+Forwards(?<monsters>\\s+and\\s+Monsters)?\\s+opponent\\s+controls\\b)");

	/** 16-071C Gladiator's "until the end of the turn, all the Forwards you control gain +10000 power and Brave". */
	private static final Pattern PAYOFF_OWN_FORWARDS = Pattern.compile("(?i)\\ball\\s+the\\s+Forwards\\s+you\\s+control\\b");

	/** A payoff opening on a choice, "up to" included: a choice of nothing buys nothing either. */
	private static final Pattern PAYOFF_CHOICE = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s");

	/** "play 1 Card Name Paine from your hand onto the field" (28-050C), read by {@link ActionResolverHand#bestPlayableFromHand}. */
	private static final Pattern PAYOFF_PLAYS_FROM_HAND = Pattern.compile("(?i)^play\\b[^.]*\\bfrom\\s+your\\s+hand\\b");

	/** "remove all the cards in your opponent's Break Zone from the game" (27-120R Terra). */
	private static final Pattern PAYOFF_EMPTIES_BREAK_ZONE = Pattern.compile(
			"(?i)^remove\\s+all\\s+(?:the\\s+)?cards\\s+in\\s+your\\s+opponent's\\s+Break\\s+Zone\\s+from\\s+the\\s+game\\b");

	/** "search for 1 Card Name Palom, and play it onto the field" (2-016R) — a copy the deck has to hold. */
	private static final Pattern PAYOFF_SEARCHES_BY_NAME = Pattern.compile(
			"(?i)^search\\s+for\\s+(?:1|up\\s+to\\s+\\d+)\\s+Card\\s+Name\\s+(?<name>[^,.]+?)(?=\\s+(?:of|with|other|and)\\b|\\s*[,.])");

	/** A sentence about what the payoff chose — "Dull it and Freeze it.", "Put them into the Break Zone." */
	private static final Pattern ABOUT_THE_CHOSEN = Pattern.compile(
			"(?i)^\\(|\\b(?:it|them|its|their|that\\s+Forward|the\\s+chosen|the\\s+removed)\\b");

	private static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=[.!])\\s+(?=[A-Z(])");

	/**
	 * Why {@code payoff} would do nothing if {@code isP1} took the offer now, or {@code null} when it
	 * would do something — or when that cannot be told, so an offer is only ever turned away on a
	 * payoff known to be empty. Each part has to be empty: 28-032H Cecil's "choose 1 Character. Dull
	 * it and Freeze it. Your opponent discards 1 card." still buys the discard with no Character to
	 * choose, and a part this cannot read ("If the discarded card is Category VII, also draw 1 card.")
	 * counts as doing something.
	 *
	 * <p>A choice is judged on the side the AI would aim it at ({@code GameContextImpl}'s target
	 * picker): a help at the AI's own cards, anything else at the opponent's. A pick of its own the
	 * effect is for — a blink, a shield — counts on either side. A play from hand with no card in
	 * hand to play (28-050C Paine) acts on nothing, and so does a search by name with no copy left in
	 * the deck (2-016R Palom) — the deck's contents, not its order, which its owner can count.
	 * Damage that would break nothing is not counted as nothing: it lasts the turn, and a damage
	 * boost the printed amount does not show (28-001R Ursula's Damage 3) can make it break after all.
	 *
	 * <p>The parts after an opening choice count only while that choice has something to take. One
	 * with nothing there to choose cancels the whole payoff ({@link #opposingChoiceFindsNothing}), so
	 * 30-116H Yiazmat's "Yiazmat deals your opponent 1 point of damage." buys nothing against a board
	 * with neither a Forward nor a Monster to choose.
	 */
	String nothingToActOn(String payoff, CardData source, boolean isP1) {
		if (payoff == null) return null;
		List<String> menu = ActionResolverChoose.singleOptionMenuOptions(payoff, source);
		if (!menu.isEmpty() && payoff.trim().regionMatches(true, 0, "select ", 0, 7))
			return new GameContextImpl(mw, isP1, false).aiFindsNothingIn(menu, source) ? "its payoff has " + IDLE_MENU : null;
		List<String> parts = payoffParts(payoff);
		if (!parts.isEmpty() && opposingChoiceFindsNothing(parts.get(0), source, isP1))
			return "its payoff opens on a choice with no opposing card to choose, which cancels all of it";
		if (parts.size() > 1 && fallsOnOwnAlone(parts.get(0), source, isP1))
			return "its payoff has no opposing card to choose, and would fall on one of its own";
		List<String> empty = new ArrayList<>();
		for (String part : parts) {
			String why = partActsOnNothing(part, source, isP1);
			if (why == null) return null;
			empty.add(why);
		}
		return "its payoff has " + String.join(" and ", empty);
	}

	/**
	 * {@code payoff}'s sentences, each one that speaks of what was chosen ("Play them onto the
	 * field.") kept with the choice before it.
	 */
	private static List<String> payoffParts(String payoff) {
		List<String> parts = new ArrayList<>();
		for (String sentence : SENTENCE_BREAK.split(payoff.trim())) {
			if (!parts.isEmpty() && ABOUT_THE_CHOSEN.matcher(sentence).find())
				parts.set(parts.size() - 1, parts.get(parts.size() - 1) + " " + sentence);
			else parts.add(sentence);
		}
		return parts;
	}

	/** A payoff part opening on a choice — the "choose" {@link ActionResolver#targetSpec} reads. */
	private static final Pattern PAYOFF_OPENS_ON_CHOICE = Pattern.compile("(?i)^choose\\b");

	/**
	 * Whether every part of {@code payoff} is a choice out of a Break Zone that finds nothing there
	 * — 15-140S Rufus's "choose any number of Job Member of the Turks … in your Break Zone. Play
	 * them onto the field." with no Member of the Turks in it. Such an offer buys nothing whoever is
	 * asked, so it is not made.
	 *
	 * <p>Narrower than {@link #nothingToActOn}, which also weighs which side the AI would aim a
	 * choice at: that is a judgement for the CPU's answer, not grounds to withhold a player's offer.
	 * A part that is anything else — a draw, a field choice — keeps the offer.
	 */
	boolean payoffFindsNothingInBreakZone(String payoff, CardData source, boolean isP1) {
		if (payoff == null || payoff.isBlank()) return false;
		for (String part : payoffParts(payoff)) {
			if (!PAYOFF_OPENS_ON_CHOICE.matcher(part).find()) return false;
			TargetSpec spec = ActionResolver.targetSpec(part, source);
			if (spec == null || spec.zone() == null) return false;
			if (!mw.eligibleChoiceTargets(spec, source, isP1, false).isEmpty()) return false;
		}
		return true;
	}

	private static final String IDLE_MENU = "none of its actions with anything to do";

	/** What {@code part} of a payoff lacks — "no opposing card to choose" — or {@code null}. */
	private String partActsOnNothing(String part, CardData source, boolean isP1) {
		if (PAYOFF_OPPONENT_DISCARDS.matcher(part).find())
			return mw.playerHand(!isP1).isEmpty() ? "no card in the opponent's hand to take" : null;
		Matcher opposing = PAYOFF_OPPOSING_FORWARDS.matcher(part);
		if (opposing.find()) {
			if (opposing.group("dull") != null)
				return mw.slotsOfType(!isP1, true, false, false).stream().anyMatch(t -> mw.fieldSlotStateAt(t) == CardState.DULL)
						? null : "no dull opposing Forward to reach";
			return mw.slotsOfType(!isP1, true, false, opposing.group("monsters") != null).isEmpty()
					? "no opposing Forward to reach" : null;
		}
		List<String> menu = ActionResolverChoose.singleOptionMenuOptions(part, source);
		if (!menu.isEmpty())
			return new GameContextImpl(mw, isP1, false).aiFindsNothingIn(menu, source) ? IDLE_MENU : null;
		if (PAYOFF_OWN_FORWARDS.matcher(part).find())
			return mw.forwardCount(isP1) == 0 ? "no Forward of its own to reach" : null;
		if (PAYOFF_GAINS_CRYSTALS.matcher(part).find())
			return ownCardsUseCrystals(isP1) ? null : "no card of its own that spends Crystals";
		if (PAYOFF_PLAYS_FROM_HAND.matcher(part).find()) {
			Function<GameContext, CardData> play = ActionResolverHand.bestPlayableFromHand(part, c -> false);
			return play != null && play.apply(new GameContextImpl(mw, isP1, false)) == null
					? "no card in hand for it to play" : null;
		}
		// A search measured in X (22-004H Angeal) is read at the most X the seat could pay, as a choice
		// is below: nothing in the deck within that reach is nothing at any X.
		if (PAYOFF_OPENS_ON_SEARCH.matcher(part).find() && PAYOFF_COST_X.matcher(part).find()) {
			int mostX = mostCpFor(isP1);
			Integer x = aiXFor(part, source, isP1, mostX);
			if (x != null) return x >= 0 ? null : "nothing of cost " + mostX + " or less in the deck for it to find";
		}
		Matcher named = PAYOFF_SEARCHES_BY_NAME.matcher(part);
		if (named.find()) {
			String name = named.group("name").trim();
			return (isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).stream()
					.noneMatch(c -> CardFilters.meetsCardNameFilter(c, name)) ? "no " + name + " left in the deck to find" : null;
		}
		if (PAYOFF_OPENS_ON_SEARCH.matcher(part).find()) {
			SearchProbe.Found found = SearchProbe.finds(mw, part, source, isP1);
			return found != null && found.cards().isEmpty() ? "nothing left in the deck for it to find" : null;
		}
		if (PAYOFF_EMPTIES_BREAK_ZONE.matcher(part).find())
			return (isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone()).stream().allMatch(c -> mw.bzCardProtectedFromOppRfg(c, !isP1)) ? "nothing in the opponent's Break Zone to remove" : null;
		CostReductionModifier discount = SearchProbe.discountOf(part, source);
		if (discount != null) return mw.playerHand(isP1).stream().noneMatch(discount::matches) ? "no card in hand for it to make cheaper" : null;
		if (!PAYOFF_CHOICE.matcher(part).find()) return null;
		// A cost measured in X (18-097R Rinoa's "of cost X or less") is read at the most X the seat
		// could pay: nothing within that reach is nothing at any X.
		boolean xCost = PAYOFF_COST_X.matcher(part).find();
		int mostX = xCost ? mostCpFor(isP1) : -1;
		TargetSpec spec = ActionResolver.targetSpec(xCost ? withCostXAtMost(part, mostX) : part, source);
		if (spec == null) return null;
		List<ForwardTarget> eligible = mw.eligibleChoiceTargets(spec, source, isP1, false);
		if (spec.zone() != null)
			return eligible.isEmpty() ? "nothing in the Break Zone to choose" : null;
		if (eligible.stream().anyMatch(choiceServes(part, spec, isP1))) return null;
		String reach = xCost ? " of cost " + mostX + " or less" : "";
		return choiceIsForOwn(part, spec) ? "no card of its own" + reach + " to choose"
				: "no opposing card" + reach + " to choose";
	}

	/**
	 * Whether the choice {@code part} opens on has too few there to choose: every group of it reaches
	 * only opposing cards on the field, and finds none, or fewer than the exact number it asks for
	 * (23-084C G'raha Tia's "choose 2 Forwards opponent controls"). 30-116H Yiazmat's "choose up to 1 Forward
	 * opponent controls and up to 1 Monster opponent controls" needs both a Forward and a Monster
	 * missing. The engine cancels such a payoff whole (rule 11.11.2): {@link MainWindow#hasNoTargetLeft}
	 * for a choice made as the payoff goes on the Stack, and
	 * {@link ActionResolverChoose#tryParseChooseTwoJointAction} for a two-group one.
	 *
	 * <p>Opposing field choices only. The price is paid out of the payer's own cards, so paying it
	 * cannot give the opponent a card to choose. A choice in a Break Zone, or among the payer's own
	 * cards, can gain a target from the price itself (a card the price put into the Break Zone, a
	 * Forward it dulled), and is left to {@link #partActsOnNothing}. A group this cannot read, or a
	 * compound choice it cannot split into groups, is never called empty.
	 */
	private boolean opposingChoiceFindsNothing(String part, CardData source, boolean isP1) {
		if (!PAYOFF_CHOICE.matcher(part).find()) return false;
		String reach = PAYOFF_COST_X.matcher(part).find() ? withCostXAtMost(part, mostCpFor(isP1)) : part;
		List<String> groups = new ArrayList<>();
		Matcher pair = ActionResolverPatterns.CHOOSE_FORMER_LATTER_PATTERN.matcher(reach);
		if (pair.find()) {
			// Each group keeps the action after it: targetSpec reads a choice only with its effect.
			String effects = pair.group("effects").trim();
			for (int g = 1; g <= 2; g++) {
				String desc = pair.group("desc" + g);
				if (desc.indexOf('.') >= 0) return false;
				groups.add("choose " + (pair.group("upTo" + g) != null ? "up to " : "")
						+ pair.group("count" + g) + " " + desc + ". " + effects);
			}
		} else if (ActionResolverPatterns.CHOOSE_COMPOUND_SET.matcher(reach).find()) {
			return false;
		} else {
			groups.add(reach);
		}
		for (String group : groups) {
			TargetSpec spec = ActionResolver.targetSpec(group, source);
			if (spec == null || !spec.opponentOnly() || spec.zone() != null) return false;
			int needed = spec.upTo() || spec.maxCount() == Integer.MAX_VALUE ? 1 : spec.maxCount();
			if (mw.eligibleChoiceTargets(spec, source, isP1, false).size() >= needed) return false;
		}
		return true;
	}

	/**
	 * Whether {@code part} opens on a choice that has to be made and can only be made among the payer's own
	 * cards, to break, return or damage one: 28-093H Lightning's "choose 1 Forward. Break it." against an
	 * empty board, whatever the sentences after it are worth.
	 */
	private boolean fallsOnOwnAlone(String part, CardData source, boolean isP1) {
		if (!PAYOFF_CHOICE.matcher(part).find()) return false;
		TargetSpec spec = ActionResolver.targetSpec(part, source);
		if (spec == null || spec.upTo() || spec.zone() != null || choiceIsForOwn(part, spec)) return false;
		GameContext.AiOwnPick pick = ActionResolver.aiOwnPickOf(part);
		if (pick != GameContext.AiOwnPick.SPEND && pick != GameContext.AiOwnPick.BOUNCE
				&& !Pattern.compile("(?i)\\bdeal\\s+(?:it|them)\\b").matcher(part).find()) return false;
		List<ForwardTarget> eligible = mw.eligibleChoiceTargets(spec, source, isP1, false);
		return !eligible.isEmpty() && eligible.stream().allMatch(t -> t.isP1() == isP1);
	}

	/** Whether a payoff's choice is aimed at the AI's own cards: a help, or a choice that names them. */
	private static boolean choiceIsForOwn(String part, TargetSpec spec) {
		return spec.selfOnly() || (!spec.opponentOnly() && ActionResolver.chooseEffectBenefitsTarget(part));
	}

	/**
	 * Which of a payoff choice's picks do the AI any good, as {@code GameContextImpl}'s target picker
	 * aims it: its own cards for a help, the opponent's for anything else, and its own either way
	 * for a pick the effect is for — a blink, a shield.
	 */
	private static Predicate<ForwardTarget> choiceServes(String part, TargetSpec spec, boolean isP1) {
		boolean forOwn = choiceIsForOwn(part, spec);
		GameContext.AiOwnPick pick = ActionResolver.aiOwnPickOf(part);
		boolean ownServes = forOwn || pick == GameContext.AiOwnPick.BLINK || pick == GameContext.AiOwnPick.SHIELD;
		boolean oppServes = !forOwn;
		return t -> t.isP1() == isP1 ? ownServes : oppServes;
	}

	/** "of cost X" or "of cost X or less" — a choice bounded by the 《X》 paid (18-097R Rinoa). */
	private static final Pattern PAYOFF_COST_X =
			Pattern.compile("(?i)\\bof\\s+cost\\s+X(?:\\s+or\\s+less)?\\b(?!\\s+or\\s+more)");

	/**
	 * {@code part} with its cost of X read as "of cost {@code n} or less" — every card some X up to
	 * {@code n} reaches, which an exact "of cost X" reaches as well, X being the payer's to name.
	 */
	private static String withCostXAtMost(String part, int n) {
		return PAYOFF_COST_X.matcher(part).replaceFirst("of cost " + Math.max(0, n) + " or less");
	}

	/**
	 * Whether the AI on {@code isP1}'s side would get something out of a menu option reading "You may
	 * pay 《…》. When you do so, …" (10-131S Ace): it can pay the run now, in CP or Crystals, and the
	 * payoff has something to act on. {@code true} of any other option.
	 */
	boolean aiCouldTakePaidOption(String option, CardData source, boolean isP1) {
		Matcher m = ActionResolverPatterns.YOU_MAY_PAY_CP_RUN_THEN_EFFECT.matcher(option.trim());
		if (!m.matches()) return true;
		String costs = m.group("costs");
		int crystals = (int) ActionResolverPatterns.COST_TOKEN.matcher(costs).results()
				.filter(t -> t.group(1).trim().equalsIgnoreCase("C")).count();
		if (crystals > 0) {
			if (mw.playerCrystals(isP1) < crystals) return false;
		} else {
			int[] tally = tallyPayRun(costs);
			if (tally != null && tally[0] > 0
					&& aiPlanCp(isP1, tally[0], payRunElementNeeds(costs), null, true) == null) return false;
		}
		return nothingToActOn(m.group("effect").trim(), source, isP1) == null;
	}

	/** The most CP {@code isP1} could produce now — every active Backup, and 2 for every card in hand. */
	int mostCpFor(boolean isP1) {
		return aiPlanCp(isP1, Integer.MAX_VALUE).produced();
	}

	/** A payoff part opening on a deck search — 22-004H Angeal's "search for 1 Job SOLDIER Forward of cost X …". */
	private static final Pattern PAYOFF_OPENS_ON_SEARCH = Pattern.compile("(?i)^search\\s+for\\b");

	/**
	 * The X the AI pays for a payoff that takes a card by a cost measured in X: the printed cost of
	 * the dearest card it reaches within {@code maxX}, which is the least X that still reaches the
	 * card the AI then takes — and for an exact "of cost X", the only X that takes it at all.
	 * <ul>
	 *   <li>a field choice — 18-097R Rinoa's "choose 1 Forward of cost X or less. Put it into the
	 *       Break Zone." — counts the cards on the side it serves ({@link #choiceServes});</li>
	 *   <li>a Break Zone choice — 23-061H Warrior of Light's "choose 1 Job Standard Unit of cost X in
	 *       your Break Zone. Play it onto the field." — counts the cards it can choose there;</li>
	 *   <li>a deck search — 22-004H Angeal's "search for 1 Job SOLDIER Forward of cost X and play it
	 *       onto the field" — counts the cards the search would find ({@link SearchProbe});</li>
	 *   <li>a choice gated on the cost of what was chosen — 20-067R Ifalna's "Choose 1 Earth Forward in
	 *       your Break Zone. If its cost is X, play it onto the field." — counts either kind of choice,
	 *       within {@code maxX};</li>
	 *   <li>a play or a cast from hand — 1-111C Tama's "Play 1 Character Card of cost X or less from
	 *       your hand onto the field." — counts the cards of that type in hand.</li>
	 * </ul>
	 * A card the payoff plays onto the field is counted only when it could stay there
	 * ({@link #couldEnterField}). {@code -1} when nothing is in reach; {@code null} when the payoff
	 * has no such part, or one this cannot read, and one unit of X stands.
	 */
	Integer aiXFor(String payoff, CardData source, boolean isP1, int maxX) {
		if (payoff == null || maxX < 0) return null;
		Matcher pair = ActionResolverPatterns.DUAL_SEARCH_NAME_TO_FIELD_TYPE_TO_HAND.matcher(payoff.trim());
		if (pair.matches()) return dearestPairX(pair.group("name").trim(), pair.group("type"), source, isP1, maxX);
		Matcher several = PAYOFF_CHOOSES_X.matcher(payoff.trim());
		if (several.find()) {
			String reach = "choose up to " + Math.max(1, maxX) + payoff.trim().substring(several.end());
			TargetSpec spec = ActionResolver.targetSpec(reach, source);
			if (spec == null) return null;
			long good = maxX < 1 ? 0 : mw.eligibleChoiceTargets(spec, source, isP1, false).stream().filter(choiceServes(reach, spec, isP1)).count();
			return good == 0 ? -1 : (int) Math.min(maxX, good);
		}
		if (ActionResolverPatterns.CHOSEN_COST_IS_X.matcher(payoff).find()) {
			if (!PAYOFF_OPENS_ON_CHOICE.matcher(payoff.trim()).find()) return null;
			TargetSpec spec = ActionResolver.targetSpec(payoff, source);
			return spec == null ? null : dearestChoice(payoff, spec, source, isP1, maxX);
		}
		for (String part : payoffParts(payoff)) {
			if (!PAYOFF_COST_X.matcher(part).find()) continue;
			Matcher fromHand = PAYOFF_FROM_HAND_COST_X.matcher(part);
			if (fromHand.find()) {
				String type = fromHand.group("type");
				boolean cast = type.equalsIgnoreCase("Summon");
				return mw.playerHand(isP1).stream()
						.filter(c -> cast ? c.isSummon() : CardFilters.matchesDiscardType(c, type) && couldEnterField(c, isP1))
						.mapToInt(CardData::cost).filter(c -> c <= maxX).max().orElse(-1);
			}
			String reach = withCostXAtMost(part, maxX);
			if (PAYOFF_OPENS_ON_SEARCH.matcher(part).find()) {
				SearchProbe.Found found = SearchProbe.finds(mw, reach, source, isP1);
				if (found == null) return null;
				boolean toField = "field".equals(found.destination());
				return found.cards().stream()
						.filter(c -> !toField || couldEnterField(c, isP1))
						.mapToInt(CardData::cost).max().orElse(-1);
			}
			if (!PAYOFF_OPENS_ON_CHOICE.matcher(part).find()) return null;
			TargetSpec spec = ActionResolver.targetSpec(reach, source);
			return spec == null ? null : dearestChoice(part, spec, source, isP1, maxX);
		}
		return null;
	}

	/**
	 * The X at which 24-092R Gau's search for a card called {@code name} to play and a {@code type} for the hand, each of cost X,
	 * finds the most printed cost in the deck, the least of equals; -1 where it finds nothing up to {@code maxX}. {@code source},
	 * given up for it, is in nobody's way.
	 */
	private int dearestPairX(String name, String type, CardData source, boolean isP1, int maxX) {
		Collection<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
		boolean clash = mw.fieldCards(isP1).stream().anyMatch(c -> c != null && c != source && c.name().equalsIgnoreCase(name));
		int best = -1, most = 0;
		for (int x = 0; x <= maxX; x++) {
			int cost = x;
			int found = (deck.stream().anyMatch(c -> c.cost() == cost && CardFilters.meetsCardNameFilter(c, name) && (c.multicard() || !clash)) ? 1 + x : 0)
					+ (deck.stream().anyMatch(c -> c.cost() == cost && CardFilters.matchesDiscardType(c, type)) ? 1 + x : 0);
			if (found <= most) continue;
			most = found;
			best = x;
		}
		return best;
	}

	/** "choose X dull Forwards. Break them." (25-057R Cutter) */
	private static final Pattern PAYOFF_CHOOSES_X = Pattern.compile("(?i)^choose\\s+X(?=\\s)");

	/** "Play 1 Character Card of cost X or less from your hand", "Cast 1 Summon of cost X or less from your hand". */
	private static final Pattern PAYOFF_FROM_HAND_COST_X = Pattern.compile(
			"(?i)^(?:play|cast)\\s+1\\s+(?<type>Character|Forward|Backup|Monster|Summon)(?:\\s+card)?"
			+ "\\s+of\\s+cost\\s+X(?:\\s+or\\s+less)?\\s+from\\s+your\\s+hand\\b");

	/**
	 * The cost of the dearest card, at most {@code maxX}, that the choice {@code spec} read off
	 * {@code part} could take to the AI's good, or -1 when there is none; see {@link #aiXFor}.
	 */
	private int dearestChoice(String part, TargetSpec spec, CardData source, boolean isP1, int maxX) {
		boolean played = PLAYS_ONTO_FIELD.matcher(part).find();
		List<ForwardTarget> eligible = mw.eligibleChoiceTargets(spec, source, isP1, false);
		Stream<CardData> cards = spec.zone() != null
				? eligible.stream().map(t -> breakZoneCard(t)).filter(c -> !played || couldEnterField(c, isP1))
				: eligible.stream().filter(choiceServes(part, spec, isP1)).map(mw::fieldCardDataOrNull)
						.filter(Objects::nonNull);
		return cards.mapToInt(CardData::cost).filter(c -> c <= maxX).max().orElse(-1);
	}

	private CardData breakZoneCard(ForwardTarget t) {
		return (t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).get(t.idx());
	}

	/** "… play it onto the field", "… play it onto your field" — a payoff that puts what it takes into play. */
	private static final Pattern PLAYS_ONTO_FIELD =
			Pattern.compile("(?i)\\bplay\\s+(?:it|them)\\s+onto\\s+(?:the|your)\\s+field\\b");

	/**
	 * Whether {@code card} could enter {@code isP1}'s field and stay: no copy of its name there already
	 * (the unique-name rule puts both into the Break Zone), no Light or Dark conflict, and a
	 * free slot for a Backup.
	 */
	boolean couldEnterField(CardData card, boolean isP1) {
		if (card.isSummon()) return false;
		if (!card.multicard() && mw.hasUniquenessClashOnField(card, isP1)) return false;
		if (mw.lightDarkConflict(card, isP1)) return false;
		return !card.isBackup() || Arrays.stream(mw.playerBackupCards(isP1)).anyMatch(Objects::isNull);
	}

	/** "You may: …" or "Your opponent may: …", as the offer dialogs word it. */
	private static String optionalPrompt(AutoAbility fa, String what) {
		return (fa.youMay() ? "You may: " : "Your opponent may: ") + what;
	}

	private static final Pattern REMOVES_ITSELF_FOR = Pattern.compile(
			"(?i)^remove\\s+(?<name>[^.]+?)\\s+from\\s+the\\s+game\\.\\s+(?:When|If)\\s+you\\s+do\\s+so,\\s+(?<payoff>choose\\b.*)$");

	/** Whether {@code text} has {@code source} leave the game for a choice in a Break Zone that could take no other card (26-065L Vanille). */
	private boolean removesItselfForNothing(String text, CardData source, boolean isP1) {
		Matcher m = REMOVES_ITSELF_FOR.matcher(text.trim());
		if (!m.matches() || !m.group("name").equalsIgnoreCase(source.name())) return false;
		TargetSpec spec = ActionResolver.targetSpec(m.group("payoff"), source);
		return spec != null && spec.zone() != null
				&& mw.eligibleChoiceTargets(spec, source, isP1, false).stream().allMatch(t -> breakZoneCard(t) == source);
	}

	/** The AI's usual answer to an offer: it takes it, and says so. */
	private boolean aiAccepts(String what) {
		mw.logEntry("[AutoAbility] [AI] auto-accepts " + what);
		return true;
	}

	/** The AI turning an offer down, and saying why. */
	private boolean aiDeclines(String what, String why) {
		mw.logEntry("[AutoAbility] [AI] declines " + what + ComputerPlayer.reasoning(" (" + why + ")"));
		return false;
	}

	/** Locates {@code card} in {@code isP1}'s field zones, or {@code null} if it has left. */
	private ForwardTarget findFieldTarget(CardData card, boolean isP1) { return mw.findFieldSlot(card, isP1); }


	// =========================================================================================
	// Phase, damage and end-of-turn triggers
	// =========================================================================================
	/**
	 * Fires "opponent discards … due to your Summons or abilities" abilities on {@code causerIsP1}'s
	 * field cards, for the card their effect just made the opponent discard.
	 *
	 * <p>Three trigger labels share this path because the printings differ in what they watch for:
	 * any card, a Character, or a Summon (27-036L Locke carries the last two simultaneously). The
	 * discarded card decides which fire.
	 */
	void triggerAutoAbilitiesForDiscardByEffect(CardData discarded, boolean causerIsP1) {
		if (discarded == null) return;
		List<String> labels = new ArrayList<>();
		labels.add("opponent discards by effect");
		if (discarded.isForward() || discarded.isBackup() || discarded.isMonster())
			labels.add("opponent discards character by effect");
		if (discarded.isSummon())
			labels.add("opponent discards summon by effect");
		for (String label : labels) {
			triggerAutoAbilitiesForEvent(label, causerIsP1);
			// The "1 or more" printings: once per resolution per label, however many cards go.
			String once = label + " (1 or more)";
			Map<String, Integer> fired = oneOrMoreDiscardSerial.computeIfAbsent(causerIsP1, k -> new HashMap<>());
			if (!Integer.valueOf(mw.resolutionSerial).equals(fired.get(once))) {
				fired.put(once, mw.resolutionSerial);
				triggerAutoAbilitiesForEvent(once, causerIsP1);
			}
		}
	}

	/** The resolution each "1 or more" discard label last fired in, by the causing side. */
	private final Map<Boolean, Map<String, Integer>> oneOrMoreDiscardSerial = new HashMap<>();

	/**
	 * Fires "When you discard 1 or more cards due to Summons or abilities" (16-114C White Mage) on
	 * {@code discarderIsP1}'s own field. The caller fires it once per effect, not per card.
	 */
	void triggerAutoAbilitiesForOwnDiscardByEffect(boolean discarderIsP1, boolean byAbility) {
		withBatch(() -> {
			collectEventTriggers("you discard by effect", discarderIsP1);
			// 29-040H Adelle: "due to an ability" — not a Summon.
			if (byAbility) collectEventTriggers("you discard by ability", discarderIsP1);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires the draw watchers for {@code count} cards {@code drawerIsP1} has just drawn, once per
	 * card: "When you draw a card" (15-063C Romaa Mihgo) on the drawer's field, and "When your
	 * opponent draws a card outside of his/her Draw Phase" (5-036L The Emperor) on the other side,
	 * except while the Draw Phase is running.
	 */
	void triggerAutoAbilitiesForDraw(boolean drawerIsP1, int count) {
		if (count <= 0) return;
		boolean inDrawPhase = mw.gameState.getCurrentPhase() == GameState.GamePhase.DRAW;
		withBatch(() -> {
			for (int i = 0; i < count; i++) {
				collectEventTriggers("you draw a card", drawerIsP1);
				if (!inDrawPhase) collectEventTriggers("opponent draws outside draw phase", !drawerIsP1);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires a card's own "When [Self] in any zone is removed from the game" (28-115L Lightning).
	 * Registered on {@link GameState#setRemovedFromGameListener}, so every removal reaches it —
	 * from the field, the Break Zone, the hand or the deck. The card resolves from where it now is.
	 */
	void triggerAutoAbilitiesForRemovedFromGame(CardData card) {
		Boolean ownerIsP1 = mw.gameState.getIdentity().get(card);
		if (ownerIsP1 == null) return;
		fireOwnRemovalTriggers(card, ownerIsP1, "removed from game");
	}

	/**
	 * Fires "When a card is removed from your opponent's deck from the game" (30-011R Blank) on the
	 * field of the opponent of {@code deckIsP1}, once for {@code card}. Registered on
	 * {@link GameState#setRemovedFromDeckListener}, so every deck-to-removed move reaches it,
	 * whoever's effect or cost made it — the deck's own player's included. Three cards removed are
	 * three triggers.
	 */
	void triggerAutoAbilitiesForRemovedFromDeck(CardData card, boolean deckIsP1) {
		triggerAutoAbilitiesForEvent("card removed from opponent's deck", !deckIsP1);
	}

	/**
	 * Fires a Forward's own "When [Self] on the field is removed from the game" (29-063R Exdeath),
	 * from the field exit that files it there ({@code MainWindow.removeP1ForwardToRfg}).
	 */
	void triggerAutoAbilitiesForRemovedFromField(CardData card, boolean controllerIsP1) {
		fireOwnRemovalTriggers(card, controllerIsP1, "removed from game from field");
	}

	/**
	 * Fires a Forward's own "When [Self] is put from the field into its owner's deck" (16-116L
	 * Tidus), from the four field → deck moves. It resolves from the deck, under its owner.
	 */
	void triggerAutoAbilitiesForPutIntoDeck(CardData card) {
		Boolean ownerIsP1 = mw.gameState.getIdentity().get(card);
		if (ownerIsP1 == null) return;
		fireOwnRemovalTriggers(card, ownerIsP1, "put from field into deck");
	}

	/**
	 * The hand and deck routes of 12-074H Argy's "put into the Break Zone in any situation by your
	 * opponent's Summons or abilities" — called by the discard and the mill for each card they move
	 * while an effect of the owner's opponent is resolving. The field route is the break-zone dispatch.
	 */
	void triggerAutoAbilitiesForPutIntoBzByOpponent(CardData card, boolean ownerIsP1) {
		fireOwnRemovalTriggers(card, ownerIsP1, "put into break zone any way by opponent's effect");
	}

	/**
	 * 29-043R Aerith's "When a Category VII Character is put from your hand or your deck into the
	 * Break Zone due to Summons or abilities, add it to your hand" — watchers on the owner's field,
	 * called by the discard and the mill for each card they move while any Summon or ability is
	 * resolving. The card travels as the trigger card, which "add it to your hand" returns by identity.
	 */
	void triggerAutoAbilitiesForOwnCardToBzByEffect(CardData card, boolean ownerIsP1) {
		withBatch(() -> {
			for (CardData watcher : fieldCards(ownerIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
					if (fa.trigger().equals("own card to break zone from hand or deck by effect")
							&& matchesEntersFieldSubject(fa.triggerCard(), card, watcher))
						executeAutoAbility(fa, watcher, ownerIsP1, false, card);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * 23-029R Zenos's "When a card in your opponent's Break Zone leaves the Break Zone, your
	 * opponent discards 1 card." Registered on {@link GameState#setBreakZoneLeftListener}, so every
	 * departure reaches it — a cast, a cost, a recovery to hand or field, a removal from the game.
	 * The watchers are on the field of the Break Zone owner's opponent.
	 */
	void triggerAutoAbilitiesForBreakZoneLeft(CardData card, boolean zoneIsP1) {
		boolean watcherIsP1 = !zoneIsP1;
		withBatch(() -> {
			for (CardData watcher : fieldCards(watcherIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
					if (fa.trigger().equals("opponent card leaves break zone"))
						executeAutoAbility(fa, watcher, watcherIsP1, false, card);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * 2-041H Doctor Cid's "When a Backup you control is broken by your opponent's Summon or ability,
	 * your opponent puts 1 Character from his field into the Break Zone." Called by the paths that
	 * break a Backup — {@code breakTarget}, the mass break, damage to a Backup acting as a Forward —
	 * and not by the put-into-the-Break-Zone ones, which are not a break. Fires only while the
	 * opponent's Summon or ability is resolving: a battle or a cost has no effect side.
	 *
	 * <p>The broken card watches too, from the Break Zone: a Doctor Cid broken this way is itself "a
	 * Backup you control" as it leaves.
	 */
	void triggerAutoAbilitiesForBrokenByOpponent(CardData broken, boolean controllerIsP1) {
		Boolean effectSide = mw.resolvingEffectSide();
		if (effectSide == null || effectSide == controllerIsP1) return;
		List<CardData> watchers = new ArrayList<>(fieldCards(controllerIsP1));
		watchers.add(broken);
		withBatch(() -> {
			for (CardData watcher : watchers)
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
					if (fa.trigger().equals("broken by opponent's effect") && matchesEntersFieldSubject(
							fa.triggerCard().replaceFirst("(?i)\\s+you\\s+control$", "").trim(), broken, watcher))
						executeAutoAbility(fa, watcher, controllerIsP1, false, broken);
		});
		mw.showStackWindowIfNeeded();
	}

	private void fireOwnRemovalTriggers(CardData card, boolean isP1, String trigger) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(card))
				if (fa.trigger().equals(trigger) && meetsCardNameFilter(card, fa.triggerCard()))
					executeAutoAbility(fa, card, isP1);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires a card's own "When [Self] is added to your hand from the Break Zone" (14-079R Aphmau,
	 * 9-091H Nero (XIV)), "… from the deck due to a search effect" (16-140S Sin), or both (27-059C
	 * Galuf). The card is in its owner's hand and resolves from there.
	 *
	 * @param fromBreakZone the Break Zone; otherwise a search took it from the deck
	 */
	void triggerAutoAbilitiesForAddedToHand(CardData card, boolean ownerIsP1, boolean fromBreakZone) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
				boolean fires = switch (fa.trigger()) {
					case "added to hand from break zone"           -> fromBreakZone;
					case "added to hand by search"                 -> !fromBreakZone;
					case "added to hand from break zone or search" -> true;
					default                                        -> false;
				};
				if (fires && meetsCardNameFilter(card, fa.triggerCard())) executeAutoAbility(fa, card, ownerIsP1);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires the triggers on one card put from {@code ownerIsP1}'s deck into the Break Zone: its own
	 * "When [Self] is put from the deck into the Break Zone" (22-084R Fujin, 22-087R Raijin),
	 * resolved from the Break Zone, and the opponent's "When a card is put from your opponent's deck
	 * into the Break Zone" watchers (10-050C Thief). Once per card.
	 */
	void triggerAutoAbilitiesForMilled(CardData milled, boolean ownerIsP1) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(milled))
				if (fa.trigger().equals("milled") && meetsCardNameFilter(milled, fa.triggerCard()))
					executeAutoAbility(fa, milled, ownerIsP1);
			collectEventTriggers("opponent card milled", !ownerIsP1);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires the discarded card's own "When [Self] is discarded from your hand due to …" — 16-027C /
	 * 16-007R / 16-088L Black Waltz 1-3 ("an ability") and 19-039R Emerald Weapon ("your
	 * opponent's Summons or abilities"). The card is in its owner's Break Zone by now and resolves
	 * from there.
	 *
	 * @param byAbility    whether an ability (not a Summon) is what made it be discarded
	 * @param byOpponent   whether that Summon or ability is the owner's opponent's
	 */
	void triggerAutoAbilitiesForSelfDiscarded(CardData discarded, boolean ownerIsP1,
			boolean byAbility, boolean byOpponent) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(discarded)) {
				boolean fires = fa.trigger().equals("discarded by ability") ? byAbility
						: fa.trigger().equals("discarded by opponent's effect") && byOpponent;
				if (!fires || !meetsCardNameFilter(discarded, fa.triggerCard())) continue;
				executeAutoAbility(fa, discarded, ownerIsP1);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires the watchers of an opposing card returning from the field to its owner's hand, on the
	 * side opposite the one it was on: "a Forward opponent controls returns / is returned …"
	 * (7-111R Geosgaeno, 16-117H Tros, 21-133S / 27-121R) for a Forward, and "a Character opponent
	 * controls is returned …" (24-095C Jecht, 24-101C Tidus) for any Character.
	 */
	void triggerAutoAbilitiesForCharacterReturnedToHand(boolean returnedFromP1Field, boolean wasForward) {
		withBatch(() -> {
			if (wasForward) collectEventTriggers("opponent forward returns to hand", !returnedFromP1Field);
			collectEventTriggers("opponent character returns to hand", !returnedFromP1Field);
			// "When a Character is returned …" with no side named — 14-042L Bismarck, 14-102L Leviathan.
			collectEventTriggers("character returns to hand", true);
			collectEventTriggers("character returns to hand", false);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "1 or more cards are added to your opponent's hand from the Break Zone" abilities.
	 * {@code handOwnerIsP1} is the player who salvaged, so the watchers are on the other side.
	 */
	void triggerAutoAbilitiesForBreakZoneToHand(boolean handOwnerIsP1) {
		triggerAutoAbilitiesForEvent("opponent salvages from break zone", !handOwnerIsP1);
	}

	/** Fires "damage zone" field abilities for all field cards belonging to the player who took damage. */
	void triggerAutoAbilitiesForDamageZone(boolean isP1) {
		triggerAutoAbilitiesForEvent("damage zone", isP1);
	}

	/**
	 * "When a card with EX Burst is put into your opponent's Damage Zone" — 30-083H Ravana. Fires
	 * the watchers across the table from the Damage Zone {@code card} landed in, each against the
	 * card itself: its subject "a card with EX Burst" asks for an EX Burst, and a bare "a card" for
	 * nothing. Called as the card lands, beside the damaged player's own Damage Zone triggers.
	 */
	void triggerAutoAbilitiesForCardIntoOpponentDamageZone(CardData card, boolean zoneIsP1) {
		if (card == null) return;
		boolean watcherIsP1 = !zoneIsP1;
		withBatch(() -> {
			for (CardData watcher : fieldCards(watcherIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher))
					if (fa.trigger().equals("card into opponent damage zone")
							&& damageZoneSubjectAdmits(fa.triggerCard(), card))
						executeAutoAbility(fa, watcher, watcherIsP1, false, card);
		});
		mw.showStackWindowIfNeeded();
	}

	/** Whether {@code card} is what a Damage Zone watcher's subject names; any other subject declines. */
	private static boolean damageZoneSubjectAdmits(String subject, CardData card) {
		String s = subject == null ? "" : subject.trim().toLowerCase(Locale.ROOT);
		if (s.matches("an?\\s+card\\s+with\\s+ex\\s+burst")) return card.exBurst();
		return s.isEmpty() || s.matches("an?\\s+card");
	}

	/** Fires "beginning of attack phase" auto-abilities on all field cards belonging to the active player. */
	void triggerAutoAbilitiesForBeginningOfAttackPhase(boolean isP1) {
		triggerAutoAbilitiesForEvent("beginning of attack phase", isP1);
	}

	/**
	 * Fires "beginning of attack phase each turn" auto-abilities for all field cards on both sides —
	 * the "during each player's turn" wording triggers regardless of whose turn it is.  The active
	 * player's abilities are dispatched first, matching {@link #dispatchSimultaneous}'s AP-then-NAP
	 * order.
	 *
	 * @param activeIsP1 whether the player whose Attack Phase is beginning is P1
	 */
	void triggerAutoAbilitiesForBeginningOfAttackPhaseEachTurn(boolean activeIsP1) {
		triggerAutoAbilitiesForEvent("beginning of attack phase each turn", activeIsP1);
		triggerAutoAbilitiesForEvent("beginning of attack phase each turn", !activeIsP1);
	}

	/**
	 * Fires "beginning of opponent's attack phase" auto-abilities (Ardyn 8-068L) for all field cards
	 * controlled by the player whose Attack Phase this is <em>not</em>. Call alongside
	 * {@link #triggerAutoAbilitiesForBeginningOfAttackPhase} at the start of {@code activeIsP1}'s
	 * Attack Phase.
	 *
	 * @param activeIsP1 whether the player whose Attack Phase is beginning is P1
	 */
	void triggerAutoAbilitiesForBeginningOfOppAttackPhase(boolean activeIsP1) {
		triggerAutoAbilitiesForEvent("beginning of opponent's attack phase", !activeIsP1);
	}

	/**
	 * Fires every end-of-turn auto-ability as {@code turnIsP1}'s turn ends: "end of your turn" on their
	 * field, "end of opponent's turn" on the other, and "end of each player's turn" on both. They
	 * trigger together (rule 9.5.1.1), so each condition is asked before any of them has resolved, and
	 * a player with several orders them in one go. Then come the ones a card on the field grants to
	 * that player's Forwards (Vayne 9-022L).
	 */
	void triggerAutoAbilitiesForEndOfTurn(boolean turnIsP1) {
		withBatch(() -> {
			collectEventTriggers("end of your turn", turnIsP1);
			collectEventTriggers("end of each player's turn", true);
			collectEventTriggers("end of each player's turn", false);
			collectEventTriggers("end of opponent's turn", !turnIsP1);
		});
		mw.showStackWindowIfNeeded();
		mw.fireGrantedEndOfTurnForwardAbilities(turnIsP1);
	}

	/**
	 * Fires "is dealt damage" auto-abilities for one instance of damage dealt to {@code damaged}.
	 * Called from every path that deals damage to a Forward — ability damage once the damage has
	 * been recorded and before any break check, and battle damage as combat resolves — because the
	 * trigger is on being dealt damage, not on surviving it.
	 *
	 * <p>Called <em>per instance</em>: an effect that damages three Forwards deals three separate
	 * damages and so meets the trigger three times, and a watcher of all three fires three times.
	 * That is the same reading {@link #triggerAutoAbilitiesForGainCrystal} takes of "gain a 《C》".
	 *
	 * <p>Dispatch walks the damaged card's controller's whole field rather than only the damaged
	 * card, because two subject forms exist. Most printings name the card itself ("When Gi Nattak
	 * is dealt damage"), and those fire only for the copy that took the damage. 18-012L Faris is
	 * the watcher form — "When Faris or a Job Warrior of Light Forward you control is dealt damage"
	 * — which reacts to damage dealt to some other card, so its ability lives on a card the walk
	 * has to reach independently of what was damaged. Both are decided by
	 * {@link #matchesDamagedSubject}, so the self-naming printings keep firing exactly once.
	 */
	void fireIsDealtDamageTriggers(CardData damaged, boolean damagedIsP1) {
		fireIsDealtDamageTriggers(damaged, damagedIsP1, 0);
	}

	/**
	 * @param amount the size of this one damage instance, for the effects whose text names it
	 *     rather than a number — Shantotto 4-083L's "deal the same amount of damage". Held on
	 *     {@link MainWindow#lastDealtDamageAmount} for the length of the dispatch, and restored
	 *     afterwards so a damage dealt inside one of these triggers cannot overwrite the amount the
	 *     outer one is still reading.
	 */
	void fireIsDealtDamageTriggers(CardData damaged, boolean damagedIsP1, int amount) {
		fireIsDealtDamageTriggers(damaged, damagedIsP1, amount, null);
	}

	/**
	 * Who dealt one instance of damage, for the triggers that say — "is dealt damage by a Forward
	 * opponent controls" (15-077H Dadaluma), "by a Character" (5-037R Zeid), "by your opponent's
	 * Summons or abilities" (21-073R Zazarg).
	 *
	 * @param card     the dealing card: the other combatant in battle, else the Summon or the card
	 *     whose ability is resolving
	 * @param isP1     which side controls {@code card}
	 * @param byEffect whether a Summon or ability dealt it, rather than battle
	 */
	record DamageDealer(CardData card, boolean isP1, boolean byEffect) {}

	/**
	 * @param dealer who dealt the damage, or {@code null} when unknown — a trigger that names its
	 *     dealer then declines rather than guessing.
	 */
	void fireIsDealtDamageTriggers(CardData damaged, boolean damagedIsP1, int amount, DamageDealer dealer) {
		if (damaged == null) return;
		int previousAmount = mw.lastDealtDamageAmount;
		mw.lastDealtDamageAmount = amount;
		try {
			// Batched: one damage can meet the trigger on more than one card — the Forward's own
			// printing and a Faris watching it — and those are simultaneous, so their controller picks
			// the order they go on the stack.
			withBatch(() -> {
				for (CardData watcher : fieldCards(damagedIsP1))
					fireIsDealtDamageTriggers(watcher, damagedIsP1, damaged, amount, dealer);
			});
		} finally {
			mw.lastDealtDamageAmount = previousAmount;
		}
		mw.showStackWindowIfNeeded();
	}

	/**
	 * The qualifiers CardData carries on an "is dealt damage" subject: a size floor ("Baigan 4000
	 * damage or more") and the dealer clause ("Zeid by a character opponent controls").
	 */
	private static final Pattern DEALT_DAMAGE_QUALIFIER = Pattern.compile(
			"(?i)^(?<subject>.*?)(?:\\s+(?<min>\\d+)\\s+damage\\s+or\\s+more)?(?:\\s+by\\s+(?<by>.+))?$");

	private void fireIsDealtDamageTriggers(CardData watcher, boolean watcherIsP1, CardData damaged,
			int amount, DamageDealer dealer) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
			if (!fa.trigger().equals("is dealt damage")) continue;
			Matcher q = DEALT_DAMAGE_QUALIFIER.matcher(fa.triggerCard() == null ? "" : fa.triggerCard().trim());
			if (!q.matches()) continue;
			if (!matchesDamagedSubject(q.group("subject"), watcher, damaged)) continue;
			if (q.group("min") != null && amount < Integer.parseInt(q.group("min"))) continue;
			if (q.group("by") != null && !dealerMatches(q.group("by"), dealer, watcherIsP1)) continue;
			if (paysOffAtDealer(fa)) {
				executeAutoAbility(atDealer(fa, dealer, watcherIsP1), watcher, watcherIsP1, false, dealer.card());
				continue;
			}
			executeAutoAbility(fa, watcher, watcherIsP1);
		}
	}

	/**
	 * Whether {@code dealer} satisfies a trigger's "by …" clause. "Opponent" is relative to the
	 * watcher, which is on the damaged side. A Forward's or Character's ability counts as dealt by
	 * that card, the same reading {@link MainWindow#recordDamagedBy} takes; a Summon is neither.
	 */
	private boolean dealerMatches(String by, DamageDealer dealer, boolean watcherIsP1) {
		if (dealer == null || dealer.card() == null) return false;
		String b = by.toLowerCase(Locale.ROOT);
		if (b.contains("opponent") && dealer.isP1() == watcherIsP1) return false;
		if (b.contains("summons or abilities")) return dealer.byEffect();
		CardData c = dealer.card();
		if (b.contains("forward")) return c.isForward() || mw.actsAsForward(c, dealer.isP1());
		return c.isForward() || c.isBackup() || c.isMonster();
	}

	/** A payoff that acts on the card that dealt the damage — "deal that Forward 5000 damage". */
	private static final Pattern REFERS_TO_DEALER = Pattern.compile(
			"(?i)\\bthat\\s+(?:Forward|Character)(?:'s)?\\b");

	/**
	 * A dealt-damage payoff about the dealer, in the form the Stack resolves: 26-083H Elena's "deal
	 * that Forward 5000 damage", 17-082R Lich's "break that Forward", 5-037R Zeid's "that
	 * Character's controller discards 1 card from his/her hand". The dealer travels as the entry's
	 * trigger card and is preloaded as the target when the ability goes on the Stack (see
	 * {@link #dealerTarget}); the controller form needs only the side, so it is settled here.
	 *
	 * <p>"break that Forward" is Breaktouch's wording, which must not become a triggered-target
	 * form, so it goes on as "break that Character" — the same card, as 20-102L Mira's does.
	 */
	private static AutoAbility atDealer(AutoAbility fa, DamageDealer dealer, boolean watcherIsP1) {
		String text = fa.effectText().trim();
		Matcher controller = DEALER_CONTROLLER_DISCARDS.matcher(text);
		if (controller.matches())
			return fa.withEffectText(dealer.isP1() == watcherIsP1
					? "discard " + controller.group("count") + " from your hand."
					: "your opponent discards " + controller.group("count") + " from his/her hand.");
		return fa.withEffectText(text.replaceAll("(?i)\\bbreak\\s+that\\s+Forward\\b", "break that Character"));
	}

	/**
	 * The target an effect about the card whose event fired it goes on the Stack with: the dealer of
	 * an "is dealt damage by …" payoff, the attacker an attack watcher grants power to, the card
	 * whose arrival an arrival watcher acts on. {@code card} where it stands now, or {@code null}
	 * when it is off the field (or never stood there — a Summon), in which case the effect finds no
	 * target and does nothing.
	 */
	private List<ForwardTarget> triggerCardTarget(CardData card) {
		Boolean side = mw.fieldSideOf(card);
		ForwardTarget t = side == null ? null : findFieldTarget(card, side);
		return t == null ? null : List.of(t);
	}

	/** "that Character's controller discards 1 card from his/her hand." — 5-037R Zeid. */
	private static final Pattern DEALER_CONTROLLER_DISCARDS = Pattern.compile(
			"(?i)^that\\s+(?:Forward|Character)'s\\s+controller\\s+discards\\s+(?<count>\\d+\\s+cards?)\\s+from\\s+"
			+ "(?:his/her|his|her|their)\\s+hand[.!]?$");

	/** Every card {@code isP1} has on the field, in Forward / Backup / Monster order. */
	List<CardData> fieldCards(boolean isP1) {
		List<CardData> cards = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		for (CardData c : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (c != null) cards.add(c);
		cards.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		return cards;
	}

	/** "this Forward" and friends — a self-reference spelled without the card's name. */
	private static final Pattern DAMAGED_SUBJECT_SELF =
			Pattern.compile("(?i)^this\\s+(?:forward|backup|monster|character)$");

	/**
	 * The qualifying clause this dispatch has already settled: "you control", since the walk only
	 * visits the damaged card's own side. (A "by …" dealer clause is peeled off earlier, by
	 * {@link #DEALT_DAMAGE_QUALIFIER}.)
	 *
	 * <p>Deliberately not "opponent controls": the walk cannot satisfy that, so such a subject is
	 * left intact and declines on the filter below rather than being read as its own side.
	 */
	private static final Pattern DAMAGED_SUBJECT_TAIL =
			Pattern.compile("(?i)\\s+you\\s+control$");

	/**
	 * True when {@code damaged} satisfies the subject of an "is dealt damage" trigger carried by
	 * {@code watcher}.
	 *
	 * <p>A subject naming the watcher — by card name, or as "this Forward" — is matched by
	 * <em>identity</em> rather than by name, following the rule that a card naming itself means
	 * that copy. Name equality would be the wrong test here: the walk now visits every card on the
	 * side, and {@code effectiveAutoAbilities} can hand a card an ability granted from elsewhere,
	 * whose text names its granter. Every other subject is a filter over the damaged card, so it
	 * fires on however many watchers match.
	 *
	 * <p>The subject may be compound — Faris reads "Faris or a Job Warrior of Light Forward you
	 * control" — and one match anywhere in it fires the ability once, not once per half. Faris
	 * being damaged satisfies both halves, and answers with a single trigger.
	 */
	private boolean matchesDamagedSubject(String subject, CardData watcher, CardData damaged) {
		// A subject-less printing can only be about the watcher itself, so fall back to identity
		// rather than firing unconditionally.
		if (subject == null || subject.isBlank()) return damaged == watcher;

		for (String rawPart : subject.split("(?i)\\s+or\\s+")) {
			String part = DAMAGED_SUBJECT_TAIL.matcher(rawPart.trim()).replaceFirst("").trim();
			if (part.isEmpty()) continue;
			if (DAMAGED_SUBJECT_SELF.matcher(part).matches()
					|| meetsCardNameFilter(watcher, part)) {
				if (damaged == watcher) return true;
				continue;
			}
			if (matchesSingleSubject(part, damaged, watcher)) return true;
		}
		return false;
	}

	/** Fires "beginning of main phase 1" auto-abilities for all cards controlled by {@code isP1}. */
	void triggerAutoAbilitiesForBeginningOfMainPhase1(boolean isP1) {
		triggerAutoAbilitiesForEvent("beginning of main phase 1", isP1);
	}

	/** Fires "beginning of main phase 2" auto-abilities for all cards controlled by {@code isP1}. */
	void triggerAutoAbilitiesForBeginningOfMainPhase2(boolean isP1) {
		triggerAutoAbilitiesForEvent("beginning of main phase 2", isP1);
	}

	/** Fires "beginning of main phase 1 each turn" auto-abilities for all cards on both sides. */
	void triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn() {
		triggerAutoAbilitiesForEvent("beginning of main phase 1 each turn", true);
		triggerAutoAbilitiesForEvent("beginning of main phase 1 each turn", false);
	}

	/**
	 * Fires "beginning of opponent's main phase 1" auto-abilities for all cards controlled by
	 * {@code isP1}. Call at the start of {@code !isP1}'s Main Phase 1.
	 */
	void triggerAutoAbilitiesForBeginningOfOppMainPhase1(boolean isP1) {
		triggerAutoAbilitiesForEvent("beginning of opponent's main phase 1", isP1);
	}

	/** Fires "either player receives damage" abilities on all field cards from both sides. */
	void triggerAutoAbilitiesForEitherPlayerReceivesDamage() {
		// Batch both sides together so the player sees one ordering dialog, not two.
		withBatch(() -> {
			triggerAutoAbilitiesForEvent("either player receives damage", true);
			triggerAutoAbilitiesForEvent("either player receives damage", false);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "you receive damage" abilities on the field cards of {@code isP1}, who took the damage, and
	 * "your opponent is dealt damage" (3-035R Shelke) on those across from them.
	 */
	void triggerAutoAbilitiesForYouReceiveDamage(boolean isP1) {
		withBatch(() -> {
			triggerAutoAbilitiesForEvent("you receive damage", isP1);
			triggerAutoAbilitiesForEvent("opponent receives damage", !isP1);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "When you receive a fifth point of damage" — 17-019R Marilith, 17-054R Tiamat, 17-082R
	 * Lich, 17-112R Kraken. Called as a point of damage takes {@code isP1}'s Damage Zone to 5.
	 *
	 * <p>Every printing says "This effect will trigger only if [Self] is in the Break Zone", so only
	 * the Break Zone is walked, and only abilities carrying that condition.
	 */
	void triggerAutoAbilitiesForFifthDamage(boolean isP1) {
		withBatch(() -> {
			for (CardData c : new ArrayList<>(isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()))
				for (AutoAbility fa : mw.effectiveAutoAbilities(c))
					if (fa.trigger().equals("you receive fifth damage") && !fa.bzConditionCard().isEmpty())
						executeAutoAbility(fa, c, isP1);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "when you gain a 《C》" abilities on the gaining player's field cards
	 * (16-115H Sarah (MOBIUS)).
	 *
	 * <p>Called once per Crystal, not once per effect: an ability that hands over 《C》《C》 gains
	 * two Crystals and so meets "gain a 《C》" twice. That matches how this engine already treats
	 * the closest analogue — a multi-point damage effect fires "you receive damage" per point,
	 * because each point is dealt as its own action.
	 */
	void triggerAutoAbilitiesForGainCrystal(boolean isP1) {
		triggerAutoAbilitiesForEvent("gain crystal", isP1);
	}


	// =========================================================================================
	// Becomes-dull, EX Burst and Warp triggers
	// =========================================================================================
	/**
	 * Fires "becomes dull" auto abilities on {@code card} (owned by {@code isP1}) after it
	 * transitions from ACTIVE to DULL.  Only abilities whose {@code triggerCard} matches the
	 * card's name are executed.
	 */
	void triggerAutoAbilitiesForBecomesDull(CardData card, boolean isP1) {
		withBatch(() -> collectBecomesDullTriggers(card, isP1));
		mw.showStackWindowIfNeeded();
	}

	/**
	 * The half of the dull event that does not ask what caused it: the card's own abilities, and the
	 * watchers of either side ("when a Forward opponent controls becomes dull", 7-091H The Emperor).
	 * Split out of {@link #triggerAutoAbilitiesForBecomesDull} so
	 * {@link #triggerAutoAbilitiesForBecomesDullByEffect} can gather it and the by-effect watchers
	 * inside a single {@link #withBatch} — they are simultaneous triggers on one event, and two
	 * batches would ask their controller to order them in two separate dialogs.
	 */
	private void collectBecomesDullTriggers(CardData card, boolean isP1) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(card)) {
			if (!fa.trigger().equals("becomes dull")) continue;
			if (!fa.triggerCard().equalsIgnoreCase(card.name())) continue;
			executeAutoAbility(fa, card, isP1);
		}
		for (boolean side : new boolean[] { isP1, !isP1 })
			for (CardData watcher : fieldCards(side))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
					if (!fa.trigger().equals("becomes dull")) continue;
					// A subject naming its side is a watcher's; one without is a card's own name.
					if (!STATE_CHANGE_SUBJECT_SIDE.matcher(fa.triggerCard()).find()) continue;
					if (matchesStateChangeSubject(fa.triggerCard(), card, isP1, watcher, side))
						executeAutoAbility(fa, watcher, side);
				}
	}

	/**
	 * The dull event as caused by a Summon or an ability, rather than by an attack declaration or a
	 * 《Dull》 cost payment. Fires the self-naming "becomes dull" abilities on {@code dulled} exactly
	 * as {@link #triggerAutoAbilitiesForBecomesDull} does, and additionally the watcher printings —
	 * "When an active Forward opponent controls becomes dull due to your Summon or ability, …"
	 * (PR-156 Zack) — which live on the causing player's field and react to some other card dulling.
	 *
	 * <p>Only the two {@code GameContext} dull primitives call this. The other dulls are attack
	 * declarations, costs of abilities and of casts, and damage-negation costs, and a cost is not an ability
	 * effect, so the watcher must not see them. Mass sweeps need no separate wiring: the Forward
	 * arms of {@code applyMassFieldEffect} route through those same two primitives.
	 *
	 * <p>The "active" in the printed subject needs no check of its own — both primitives return
	 * early on a card that is already dull, so only an ACTIVE→DULL transition reaches this.
	 *
	 * @param dulledIsP1 the side the dulled Forward is on
	 * @param causerIsP1 the side whose Summon or ability caused it, and so whose field is walked
	 *     for watchers — "due to <em>your</em> Summon or ability"
	 */
	void triggerAutoAbilitiesForBecomesDullByEffect(CardData dulled, boolean dulledIsP1, boolean causerIsP1) {
		if (dulled == null) return;
		ForwardTarget dulledTarget = findFieldTarget(dulled, dulledIsP1);
		withBatch(() -> {
			collectBecomesDullTriggers(dulled, dulledIsP1);
			for (CardData watcher : fieldCards(causerIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
					if (!fa.trigger().equals("becomes dull by effect")) continue;
					if (!matchesStateChangeSubject(fa.triggerCard(), dulled, dulledIsP1, watcher, causerIsP1))
						continue;
					// Hope 13-109R prints "Freeze it." and nothing else: the whole effect is about
					// the card that just dulled, so it is resolved inline with that card preloaded
					// as its target. Zack and Reno choose targets of their own and must not be
					// preloaded — handing them one would aim their choice for them.
					if (ActionResolver.isTriggeredTargetAction(fa.effectText())) {
						if (dulledTarget == null) {
							mw.logEntry("[AutoAbility] " + watcher.name()
									+ " — the dulled card has left the field; skipped");
							continue;
						}
						runWithPreloadedTarget(fa, watcher, causerIsP1, dulledTarget);
						continue;
					}
					executeAutoAbility(fa, watcher, causerIsP1);
				}
		});
		mw.showStackWindowIfNeeded();
	}

	/** The side clause closing a state-change watcher's subject, and what it demands of the card. */
	private static final Pattern STATE_CHANGE_SUBJECT_SIDE =
			Pattern.compile("(?i)\\s+(?<side>(?:your\\s+)?opponent\\s+controls|you\\s+control)$");

	/** The state qualifier opening it — "an active Forward …", "a dull Character …" — article and all. */
	private static final Pattern STATE_CHANGE_SUBJECT_STATE =
			Pattern.compile("(?i)^(?:an?\\s+)?(?:active|dull)\\s+");

	/**
	 * True when {@code changed} satisfies the subject of a "becomes dull / becomes active by effect"
	 * watcher carried by {@code watcher}.
	 *
	 * <p>The side clause is read rather than assumed. Zack's "a Forward opponent controls" and
	 * Hope's "a Character you control" are the printings today, and the caller already knows the
	 * watcher sits on the causing side, so it would be tempting to hard-code the relation — but the
	 * two cards demand opposite ones, and Hope carries both at once. A subject with no side clause
	 * is left unconstrained, matching either.
	 *
	 * <p>The opening state qualifier is dropped rather than checked. It says which transition the
	 * card has to have made ("an <em>active</em> Forward becomes dull"), and every caller has
	 * already established that by comparing the state before and after, so re-reading it here would
	 * only be a second chance to get it wrong.
	 */
	private boolean matchesStateChangeSubject(String subject, CardData changed, boolean changedIsP1,
			CardData watcher, boolean watcherIsP1) {
		if (subject == null || subject.isBlank()) return false;
		String part = subject.trim();
		Matcher side = STATE_CHANGE_SUBJECT_SIDE.matcher(part);
		if (side.find()) {
			boolean wantsOpponent = !side.group("side").toLowerCase(Locale.ROOT).startsWith("you ");
			if (wantsOpponent != (changedIsP1 != watcherIsP1)) return false;
			part = part.substring(0, side.start()).trim();
		}
		// "1 or more dull Backups" names the same single card a watcher checks as "a dull Backup";
		// how often it fires, and after how many, is the dispatcher's business.
		Matcher nOrMore = N_OR_MORE_SUBJECT.matcher(part);
		if (nOrMore.lookingAt())
			part = "a " + part.substring(nOrMore.end())
					.replaceFirst("(?i)\\b(Forward|Backup|Monster|Character)s\\b", "$1");
		part = STATE_CHANGE_SUBJECT_STATE.matcher(part).replaceFirst("a ").trim();
		return matchesSingleSubject(part, changed, watcher);
	}

	/**
	 * The mirror of {@link #triggerAutoAbilitiesForBecomesDullByEffect} — "When a dull Character you
	 * control becomes active due to your Summons or abilities, …" (13-109R Hope, the corpus's only
	 * printing, which carries this and the dull watcher as its two halves).
	 *
	 * <p>Hooked at {@code activateTarget}, the single primitive every effect-driven activation goes
	 * through, Backups and Monsters included. Unlike the dull primitives it has no already-in-state
	 * guard of its own, so the caller establishes the DULL→ACTIVE transition and only then calls
	 * this: activating an already-active card is not something "becomes active" describes.
	 *
	 * @param causerIsP1 the side whose Summon or ability caused it — "due to <em>your</em> …"
	 */
	void triggerAutoAbilitiesForBecomesActiveByEffect(CardData activated, boolean activatedIsP1,
			boolean causerIsP1) {
		if (activated == null) return;
		withBatch(() -> {
			for (CardData watcher : fieldCards(causerIsP1))
				for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
					if (!fa.trigger().equals("becomes active by effect")) continue;
					if (!matchesStateChangeSubject(fa.triggerCard(), activated, activatedIsP1,
							watcher, causerIsP1)) continue;
					// "1 or more dull Backups … is activated" (12-114R Baralai): one event per effect,
					// however many it wakes — the White Mage reading of "1 or more". "2 or more dull
					// Characters … are activated" (30-038R Gordon) fires as the same effect wakes its
					// second, and not again for a third.
					Matcher nOrMore = N_OR_MORE_SUBJECT.matcher(fa.triggerCard());
					if (nOrMore.lookingAt()) {
						ActivatedCount last = nOrMoreActivated.get(watcher);
						int count = last != null && last.serial() == mw.resolutionSerial ? last.count() + 1 : 1;
						nOrMoreActivated.put(watcher, new ActivatedCount(mw.resolutionSerial, count));
						if (count != Integer.parseInt(nOrMore.group("n"))) continue;
					}
					executeAutoAbility(fa, watcher, causerIsP1);
				}
		});
		mw.showStackWindowIfNeeded();
	}

	/** "N or more …" opening a subject — a trigger that fires once an effect has changed N cards. */
	private static final Pattern N_OR_MORE_SUBJECT = Pattern.compile("(?i)^(?<n>\\d+)\\s+or\\s+more\\s+");

	/** How many cards one resolution has activated for an "N or more … is activated" watcher. */
	private record ActivatedCount(int serial, int count) {}

	/** Each "N or more … is activated" watcher's count in the resolution it last counted in, by watcher. */
	private final Map<CardData, ActivatedCount> nOrMoreActivated = new java.util.IdentityHashMap<>();

	/**
	 * Resolves the EX Burst effect on {@code card} for the player whose damage zone received it.
	 * The controlling player may decline; if accepted the effect resolves immediately, bypassing
	 * the stack so neither player can respond.
	 * Summon effects run the full card effect; forward/backup/monster effects strip the auto-ability
	 * trigger prefix and run the bare effect text.
	 */
	void triggerExBurst(CardData card, boolean isP1) {
		try {
			triggerExBurstImpl(card, isP1);
		} finally {
			// Every exit from the resolution passes through here, including one that throws part
			// way through an effect — a glow left spinning on a settled board is worse than none.
			if (isP1) mw.stopExBurstGlow();
		}
	}

	/**
	 * What {@code card}'s EX Burst runs as, whether it resolves off damage or off the Stack.
	 *
	 * @param text         its effect, without any extra cost clause: nothing was cast that could have paid one
	 * @param discardOffer the printed ability behind a burst reading "you may discard …" ({@link #discardOfferOf}), or {@code null}
	 * @param effect       what using it does, or {@code null} where nothing reads the text
	 */
	record BurstRun(String text, AutoAbility discardOffer, Consumer<GameContext> effect) {}

	BurstRun burstRun(CardData card) {
		String text = card.exBurstEffect();
		if (card.extraCost() != null) text = ActionResolver.stripExtraCostClause(text);
		Consumer<GameContext> effect = ActionResolver.parse(text, card);
		AutoAbility discardOffer = effect == null ? discardOfferOf(card, text) : null;
		if (discardOffer != null) effect = ActionResolver.parse(discardOffer.effectText(), card);
		return new BurstRun(text, discardOffer, effect);
	}

	/**
	 * Whether {@code card} has an EX Burst {@code isP1}'s side could trigger now. One printed behind "Damage N --"
	 * (17-080R Ewen) is no EX Burst until that much damage has been received (rule 15.2.6.3).
	 */
	boolean hasExBurstNow(CardData card, boolean isP1) {
		return card.exBurst() && !card.exBurstEffect().isEmpty()
				&& (isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size() >= card.exBurstDamageThreshold();
	}

	/**
	 * Puts {@code card}'s EX Burst on the Stack for {@code isP1}'s side, which used it without taking damage (13-002L
	 * Akstar, 23-129H Lunafreya). The cards that answer an EX Burst trigger as it goes there, so their abilities resolve
	 * before it does; off damage they come after it (official FAQ, 26-030C Cid (WOFF)).
	 */
	void putBurstOnStack(CardData card, boolean isP1) {
		mw.gameState.pushStack(new StackEntry(card, isP1, true));
		withBatch(() -> collectEventTriggers(OPPONENT_USES_EX_BURST, !isP1));
		if (isP1) mw.showStackWindow(); else mw.showStackWindowIfNeeded();
	}

	private void triggerExBurstImpl(CardData card, boolean isP1) {
		if (card.exBurstEffect().isEmpty()) {
			mw.logEntry("[EX BURST] " + card.name() + " — no parseable effect");
			return;
		}
		// "Damage 3 -- EX BURST …" (17-080R Ewen): counted with the card that was just revealed,
		// which is already in the Damage Zone.
		int needed = card.exBurstDamageThreshold();
		int received = (isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		if (received < needed) {
			mw.logEntry("[EX BURST] " + card.name() + " — needs " + needed + " points of damage (has " + received + ")");
			return;
		}
		BurstRun burst = burstRun(card);
		String effect = burst.text();
		AutoAbility discardOffer = burst.discardOffer();
		Consumer<GameContext> fn = burst.effect();
		if (fn == null) {
			mw.logEntry("[EX BURST] Effect not yet implemented: " + effect);
			return;
		}
		if (discardOffer != null) {
			int price = ActionResolver.youMayDiscardCount(discardOffer.effectText());
			int held = (isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).size();
			if (held < price) {
				mw.logEntry("[EX BURST] " + card.name() + " — need " + price + " card(s) to discard, have " + held);
				return;
			}
		}
		// Lit from here rather than from the top of the method: a burst with no effect this engine
		// can run resolves to a log line, and a glow that blinks on and straight off reads as a
		// glitch.  From this point there is always a dialog and possibly target picks to make.
		// Heard from here for the same reason, on either side: a burst that does nothing is not one.
		SoundEffects.play(Sound.EX_BURST);
		if (isP1) mw.startExBurstGlow(exBurstDamageSlot(card));
		// Asked of the damaged player, whoever holds that seat; the AI activates, but for a burst that would do it more
		// harm than good, and for a discard it would not make for the same offer on the Stack.
		boolean activate = mw.decideYesNoAs(isP1, shufflingway.net.ChoiceKind.EX_BURST,
				"Waiting for your opponent to decide on " + card.name() + "'s EX Burst...",
				() -> askExBurst(card, effect),
				() -> {
					if (!cpuUsesBurst(card, burst, isP1, false)) return false;
					mw.logEntry("[EX BURST] [AI] " + card.name() + " — auto-activates");
					return true;
				});
		if (!activate) {
			mw.logEntry("[EX BURST] " + card.name() + " — declined");
			return;
		}
		mw.logEntry("[EX BURST] " + card.name() + " — " + effect);
		// An effect opening with "you may search …" had that search answered by accepting it: nothing
		// happens between that yes and the search's own prompt, so asking again could only repeat it.
		// A "you may search" later in the effect stays a choice of its own, made after what comes first.
		GameContext ctx = mw.buildAcceptedExBurstContext(isP1, OPENS_WITH_YOU_MAY_SEARCH.matcher(effect).find());
		// Using the burst is what the other side's cards answer (26-030C Cid (WOFF)), so it is the cards
		// on the field now that do, one the burst itself takes off the field included.
		Map<CardData, List<AutoAbility>> watchers = new LinkedHashMap<>();
		for (CardData c : fieldCards(!isP1)) watchers.put(c, List.copyOf(mw.effectiveAutoAbilities(c)));
		if (card.isSummon()) { mw.currentResolutionIsSummon = true; mw.currentSummonSource = card; }
		try { fn.accept(ctx); } finally { mw.currentResolutionIsSummon = false; mw.currentSummonSource = null; }
		withBatch(() -> {
			collectEventTriggers(OPPONENT_USES_EX_BURST, !isP1);
			watchers.keySet().removeAll(fieldCards(!isP1));
			watchers.forEach((c, abilities) -> abilities.stream().filter(fa -> fa.trigger().equals(OPPONENT_USES_EX_BURST))
					.forEach(fa -> executeAutoAbility(fa, c, !isP1)));
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * The printed ability behind an EX Burst reading "you may discard … . If you do so, …" (7-063C Rem,
	 * 17-003C Elfe, 19-007C Dajh), its effect without the "you may": using the burst is the yes, since
	 * nothing in it comes before the discard. {@code null} for any other burst.
	 */
	private static AutoAbility discardOfferOf(CardData card, String effect) {
		if (!effect.regionMatches(true, 0, "you may discard ", 0, 16)) return null;
		String taken = effect.substring(8).trim();
		for (AutoAbility fa : card.autoAbilities())
			if (fa.youMay() && fa.effectText().trim().equalsIgnoreCase(taken)) return fa;
		return null;
	}

	/** The trigger of "When your opponent uses an EX Burst, …": the burst was used, not merely revealed. */
	private static final String OPPONENT_USES_EX_BURST = "opponent uses ex burst";

	/** What those abilities do: Feolthanos's "deals your opponent 3 points of damage", Cid (WOFF)'s discard, Lenna's draw. */
	private static final Pattern BURST_ANSWER = Pattern.compile("(?i)\\bdeals\\s+your\\s+opponent\\s+(?<damage>\\d+)\\s+points?\\s+of\\s+damage\\b"
			+ "|^your\\s+opponent\\s+(?:randomly\\s+)?discards\\s+(?<discards>\\d+)\\s+cards?\\b|^draw\\s+(?<draws>\\d+)\\s+cards?\\b");

	/** Whether the CPU on {@code isP1}'s side uses {@code card}'s EX Burst, which goes on the Stack ({@link #putBurstOnStack}). */
	boolean cpuUsesBurstOnStack(CardData card, boolean isP1) { return cpuUsesBurst(card, burstRun(card), isP1, true); }

	/** {@link #cpuUsesBurstOnStack} for a card it may yet come to hold, with nothing said of the answer. */
	boolean cpuWouldUseBurstOnStack(CardData card, boolean isP1) {
		return hasExBurstNow(card, isP1) && weighBurst(card, burstRun(card), isP1, true).accept();
	}

	/**
	 * The place in {@code cards} of the one whose EX Burst is worth most to the CPU on {@code isP1}'s side, the first of
	 * equals, or -1 when it would use none of them.
	 */
	int cpuBurstPick(List<CardData> cards, boolean isP1) {
		int best = -1;
		double most = 0;
		for (int i = 0; i < cards.size(); i++) {
			CardData card = cards.get(i);
			if (!cpuWouldUseBurstOnStack(card, isP1)) continue;
			String does = burstDoes(burstRun(card), card);
			double worth = burstBuysNothing(does, card, isP1) != null ? 0 : mw.cpuSeat().worthOf(does, card);
			if (best >= 0 && worth <= most) continue;
			best = i;
			most = worth;
		}
		if (best < 0) for (CardData card : cards) cpuUsesBurstOnStack(card, isP1);
		return best;
	}

	private boolean cpuUsesBurst(CardData card, BurstRun burst, boolean isP1, boolean onStack) {
		CPUOptional.Decision d = weighBurst(card, burst, isP1, onStack);
		if (!d.accept())
			mw.logEntry("[CPU] declines" + (d.reason() == null ? "" : ComputerPlayer.reasoning(" (" + d.reason() + ")")) + ": " + card.name() + "'s EX Burst");
		return d.accept();
	}

	/** What {@code card}'s {@code burst} does once it is used and any discard it asks for is paid. */
	private static String burstDoes(BurstRun burst, CardData card) {
		String text = burst.discardOffer() == null ? burst.text() : CPUOptional.payoffOf(burst.discardOffer().effectText());
		return ActionResolver.resolveExBurstInstead(text.trim(), card, true).replaceFirst("(?i)^you\\s+may\\s+", "");
	}

	/**
	 * Whether the CPU on {@code isP1}'s side should use {@code card}'s EX Burst, as {@link CPUOptional} weighs it.
	 *
	 * @param onStack the burst goes on the Stack, under whatever answers it, so a discard made for it comes before the burst
	 *                does anything and may take the card Lunafreya has only just added
	 */
	private CPUOptional.Decision weighBurst(CardData card, BurstRun burst, boolean isP1, boolean onStack) {
		if (burst.effect() == null) return new CPUOptional.Decision(false, "nothing reads what it does");
		AutoAbility discardOffer = burst.discardOffer();
		int paid = discardOffer == null ? 0 : ActionResolver.youMayDiscardCount(discardOffer.effectText());
		String text = burstDoes(burst, card);
		int damage = 0, discards = 0, draws = 0;
		for (CardData c : fieldCards(!isP1))
			for (AutoAbility fa : mw.effectiveAutoAbilities(c)) {
				Matcher m = BURST_ANSWER.matcher(fa.effectText().trim());
				if (!fa.trigger().equals(OPPONENT_USES_EX_BURST) || !m.find()) continue;
				if (m.group("damage") != null) damage += Integer.parseInt(m.group("damage"));
				else if (m.group("discards") != null) discards += Integer.parseInt(m.group("discards"));
				else draws += Integer.parseInt(m.group("draws"));
			}
		List<CardData> damageZone = isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone();
		int held = mw.playerHand(isP1).size();
		// A card still being looked at is one Lunafreya would have added before its burst is used.
		if (onStack && MainWindow.identityIndexOf(mw.playerHand(isP1), card) < 0 && MainWindow.identityIndexOf(damageZone, card) < 0) held++;
		if (held < paid) return new CPUOptional.Decision(false, "it has no card to discard for it");
		int left = held - (onStack ? Math.min(discards, held) : 0);
		int added = addsToHand(text, card, isP1);
		CPUOptional.Burst brings = new CPUOptional.Burst(damage, discards, draws, onStack ? held : held - paid, added < 0 ? -1 : held - paid + added,
				takesOnlyItsOwn(text, card, isP1), onStack);
		CPUOptional.Offer offer = new CPUOptional.Offer(CPUOptional.Cost.NONE, card.name() + "'s EX Burst",
				CPUOptional.drawsIn(text), CPUOptional.millsIn(text), CPUOptional.selfDamageIn(text), () -> true);
		CPUOptional.Decision d = CPUOptional.decide(offer, new CPUOptional.Board(
				(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size(), damageZone.size(), mw.cannotLoseTheGame(isP1),
				left < paid ? "the discard would leave nothing to pay it with" : burstBuysNothing(text, card, isP1), -1, null, brings));
		if (!d.accept() || discardOffer == null) return d;
		CPUOptional.Offer price = new CPUOptional.Offer(CPUOptional.costOf(discardOffer.effectText(), card), offer.what(), offer.draws(), offer.mills(),
				offer.selfDamage(), () -> true);
		return CPUOptional.decide(price, boardOf(isP1, discardOffer, card));
	}

	/** Why {@code text}, an EX Burst's effect, would do nothing for {@code isP1}'s side now, or {@code null} when it would, or that cannot be told. */
	private String burstBuysNothing(String text, CardData card, boolean isP1) {
		if (payoffParts(text).size() == 1 && Boolean.FALSE.equals(triggerConditionHolds(text, card, isP1))) return "its condition is not met";
		String idle = nothingToActOn(text, card, isP1);
		if (idle != null) return idle;
		return !isP1 && mw.cpuSeat().worthNothing(text, card) ? "it would change nothing that matters" : null;
	}

	/**
	 * Whether {@code text} is one choice that has to be made and could only be made among {@code isP1}'s own cards, none of
	 * which it does any good, with nothing drawn for it.
	 */
	private boolean takesOnlyItsOwn(String text, CardData card, boolean isP1) {
		TargetSpec spec = PAYOFF_CHOICE.matcher(text).find() && payoffParts(text).size() == 1 && CPUOptional.drawsIn(text) == 0
				? ActionResolver.targetSpec(text, card) : null;
		if (spec == null || spec.upTo() || spec.zone() != null) return false;
		List<ForwardTarget> eligible = mw.eligibleChoiceTargets(spec, card, isP1, false).stream()
				.filter(t -> !mw.shieldedFromExBursts(fieldCardData(t), t.isP1())).toList();
		return !eligible.isEmpty() && eligible.stream().allMatch(t -> t.isP1() == isP1) && eligible.stream().noneMatch(choiceServes(text, spec, isP1));
	}

	/** "draw 1 card.", "draw 2 cards, then discard 1 card.", after a condition or not. */
	private static final Pattern PART_DRAWS = Pattern.compile("(?i)^(?:if\\s+(?<cond>[^,]+),\\s+)?draw\\s+(?<n>\\d+)\\s+cards?"
			+ "(?:,?\\s+then\\s+(?:discard|put|place)\\s+(?<back>\\d+)\\s+cards?\\b[^.]*|\\s+(?<instead>instead))?\\.?$");
	/** A part that puts one card into the hand and does nothing else, found in the deck or the Break Zone. */
	private static final Pattern PART_ADDS_ONE = Pattern.compile("(?i)^(?:search\\s+for\\s+1\\s|choose\\s+1\\s[^.]*\\b(?:in|from)\\s+your\\s+Break\\s+Zone\\b|(?:reveal|look\\s+at)\\s+the\\s+top\\s)[^.]*"
			+ "(?:\\.\\s+(?:If\\s+it\\s+is\\s+[^.,]+,\\s+)?)?\\badd\\s+(?:it|1\\s+[^.]+?)\\s+to\\s+your\\s+hand"
			+ "(?:\\s+and\\s+return\\s+the\\s+other\\s+cards\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck(?:\\s+in\\s+any\\s+order)?)?\\.?$");

	/** How many cards {@code text} leaves {@code isP1}'s side up in hand where that is all it does; {@code -1} for a text that does more, or adds none. */
	private int addsToHand(String text, CardData card, boolean isP1) {
		int added = 0;
		boolean adds = false;
		for (String part : payoffParts(text)) {
			Matcher draws = PART_DRAWS.matcher(part);
			if (draws.matches()) {
				boolean instead = draws.group("instead") != null;
				DamageInsteadCondition cond = instead ? ActionResolver.parseDamageInsteadCondition(draws.group("cond")) : null;
				if (instead ? cond == null || !ActionResolver.insteadConditionMet(new GameContextImpl(mw, isP1, true), cond)
						: Boolean.FALSE.equals(triggerConditionHolds(part, card, isP1))) continue;
				int net = Integer.parseInt(draws.group("n")) - (draws.group("back") == null ? 0 : Integer.parseInt(draws.group("back")));
				added = instead ? net : added + net;
			} else if (PART_ADDS_ONE.matcher(part).matches()) {
				added++;
			} else {
				if (nothingToActOn(part, card, isP1) == null) return -1;
				continue;
			}
			adds = true;
		}
		return adds ? added : -1;
	}

	/** An EX Burst effect whose first words are "you may search". */
	private static final Pattern OPENS_WITH_YOU_MAY_SEARCH = Pattern.compile("(?i)^\\s*you\\s+may\\s+search\\b");

	/** The component name of the button in {@link #askExBurst}'s prompt that uses the burst. */
	static final String EX_BURST_OK = "ex burst ok";

	/**
	 * The local player's EX Burst prompt: the card, its effect, OK or Decline. Closing it declines, but
	 * not in the tutorial, whose next step plays the burst out.
	 */
	private boolean askExBurst(CardData card, String effect) {
		JDialog dlg = new JDialog(mw.frame, "EX Burst — " + card.name(), true);
		dlg.setResizable(false);
		CloseButton.keepIf(dlg, mw.tutorial == null);

		JLabel cardLabel = new JLabel("...", SwingConstants.CENTER);
		cardLabel.setPreferredSize(new Dimension(CARD_W, CARD_H));
		cardLabel.setMinimumSize(new Dimension(CARD_W, CARD_H));
		cardLabel.setOpaque(true);
		cardLabel.setBackground(Color.DARK_GRAY);
		cardLabel.setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
		cardLabel.addMouseListener(new MouseAdapter() {
			@Override public void mouseEntered(MouseEvent e) { mw.showZoomAt(card.imageUrl()); }
			@Override public void mouseExited(MouseEvent e)  { mw.hideZoom(); }
		});
		new SwingWorker<ImageIcon, Void>() {
			@Override protected ImageIcon doInBackground() throws Exception {
				Image img = ImageCache.load(card.imageUrl());
				return img == null ? null : CardAnimation.cardIcon(img, CARD_W, CARD_H);
			}
			@Override protected void done() {
				try { ImageIcon ic = get(); if (ic != null) { cardLabel.setIcon(ic); cardLabel.setText(null); } }
				catch (InterruptedException | ExecutionException ignored) {}
			}
		}.execute();

		JLabel nameLabel = new CardCaption(card.name());

		JLabel effectLabel = new JLabel(
				"<html><div style='text-align:center;width:" + CARD_W + "px'>"
						+ MainWindow.capitalizeFirst(effect) + "</div></html>",
				SwingConstants.CENTER);

		JPanel infoPanel = new JPanel();
		infoPanel.setLayout(new BoxLayout(infoPanel, BoxLayout.Y_AXIS));
		nameLabel.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
		effectLabel.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
		infoPanel.add(nameLabel);
		infoPanel.add(effectLabel);

		JPanel wrapper = new JPanel(new BorderLayout(0, 4));
		wrapper.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
		wrapper.add(cardLabel,  BorderLayout.CENTER);
		wrapper.add(infoPanel,  BorderLayout.SOUTH);

		boolean[] activated = {false};
		JButton declineBtn = new JButton("Decline");
		declineBtn.setFont(FontLoader.loadPixelFont(11));
		declineBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
		JButton okBtn = new JButton("OK");
		okBtn.setName(EX_BURST_OK);
		okBtn.setFont(FontLoader.loadPixelFont(11));
		okBtn.addActionListener(ae -> { activated[0] = true; mw.hideZoom(); dlg.dispose(); });

		JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
		south.add(declineBtn);
		south.add(okBtn);
		south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));

		dlg.getContentPane().setLayout(new BorderLayout(0, 4));
		dlg.getContentPane().add(wrapper, BorderLayout.CENTER);
		dlg.getContentPane().add(south,   BorderLayout.SOUTH);
		dlg.pack();
		dlg.setLocationRelativeTo(mw.frame);
		dlg.setVisible(true);
		return activated[0];
	}

	/**
	 * P1 damage-zone index of the card whose EX Burst is being resolved, or -1 if it is not there.
	 *
	 * <p>Searched by identity from the back, not by {@code indexOf}: {@link CardData} is a record,
	 * so a second copy of the same printing already in the Damage Zone is {@code equals()} to this
	 * one and would light the wrong slot.
	 */
	private int exBurstDamageSlot(CardData card) {
		List<CardData> dz = mw.gameState.getP1DamageZone();
		for (int i = dz.size() - 1; i >= 0; i--) if (dz.get(i) == card) return i;
		return -1;
	}

	/**
	 * Fires {@code warped}'s own "When [it] in your hand is removed from the game due to Warp, …" (19-111L
	 * Prishe) as it goes from the hand to the Warp zone. A copy of it on the field watches for nothing.
	 */
	void triggerAutoAbilitiesForWarpPlaced(CardData warped, boolean isP1) {
		withBatch(() -> {
			for (AutoAbility fa : mw.effectiveAutoAbilities(warped))
				if (fa.trigger().equals("warp placed") && fa.triggerCard().equalsIgnoreCase(warped.name()))
					executeAutoAbility(fa, warped, isP1);
		});
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Fires "warp counter removed" field abilities on the field cards and Warp-zone residents whose
	 * {@code triggerCard} matches the card whose counter was just decremented. The warping player's
	 * cards answer any matching subject; the other player's only "any player's card" (19-036L Vayne
	 * on the field, 24-048L Tidus in the Warp zone).
	 */
	void triggerAutoAbilitiesForWarpCounterRemoved(CardData target, boolean isP1) {
		withBatch(() -> {
			for (boolean ownerIsP1 : new boolean[] { isP1, !isP1 }) {
				List<CardData> holders = new ArrayList<>(fieldCards(ownerIsP1));
				holders.addAll(warpZoneResidents(ownerIsP1));
				for (CardData card : holders)
					for (AutoAbility fa : mw.effectiveAutoAbilities(card))
						if (fa.trigger().equals("warp counter removed")
								&& (ownerIsP1 == isP1 || warpCounterSubjectIsAnyPlayers(fa.triggerCard()))
								&& warpCounterSubjectMatches(fa.triggerCard(), target))
							executeAutoAbility(fa, card, ownerIsP1);
			}
		});
		mw.showStackWindowIfNeeded();
	}

	/** "any player's card[ other than Card Name X]" — the subject that is not a single named card. */
	private static final Pattern WARP_COUNTER_ANY_PLAYERS_SUBJECT = Pattern.compile(
			"(?i)^any\\s+player's\\s+card(?:\\s+other\\s+than\\s+(?:Card\\s+Name\\s+)?(?<except>.+))?$");

	private static boolean warpCounterSubjectIsAnyPlayers(String subject) {
		return WARP_COUNTER_ANY_PLAYERS_SUBJECT.matcher(subject.trim()).matches();
	}

	/**
	 * Whether a "warp counter removed" subject covers the card that lost a counter: its own name,
	 * or "any player's card", less the card an "other than Card Name X" spares. The exclusion is
	 * what keeps 24-048L Tidus from answering its own removal and taking its counters off one after
	 * another in a single chain.
	 */
	private static boolean warpCounterSubjectMatches(String subject, CardData target) {
		Matcher any = WARP_COUNTER_ANY_PLAYERS_SUBJECT.matcher(subject.trim());
		if (any.matches())
			return any.group("except") == null || !any.group("except").trim().equalsIgnoreCase(target.name());
		return subject.equalsIgnoreCase(target.name());
	}


	// =========================================================================================
	// Generic event dispatch and ability execution
	// =========================================================================================
	private void triggerAutoAbilitiesForEvent(String triggerType, boolean isP1) {
		withBatch(() -> collectEventTriggers(triggerType, isP1));
		mw.showStackWindowIfNeeded();
	}

	/**
	 * Walks {@code isP1}'s field and fires every {@code triggerType} ability on it.
	 *
	 * <p>Split out of {@link #triggerAutoAbilitiesForEvent} so an event whose triggers span both
	 * sides can gather all of them inside a single {@link #withBatch}. Callers that open no batch of
	 * their own must go through {@code triggerAutoAbilitiesForEvent} instead — {@link #withBatch} is
	 * re-entrant, so nesting is safe, but calling this bare would push each ability straight onto the
	 * Stack and skip the simultaneous-trigger ordering entirely.
	 */
	private void collectEventTriggers(String triggerType, boolean isP1) {
		List<CardData> fwds = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		CardData[]     bkps = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
		List<CardData> mons = new ArrayList<>(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData c : fwds) fireEventTriggers(c, isP1, triggerType);
		for (CardData c : bkps) if (c != null) fireEventTriggers(c, isP1, triggerType);
		for (CardData c : mons) fireEventTriggers(c, isP1, triggerType);
		for (CardData c : removedFromGameResidents(isP1))
			for (AutoAbility fa : warpZoneAbilities(c))
				if (fa.trigger().equals(triggerType)) executeAutoAbility(fa, c, isP1);
	}

	/** The cards in {@code isP1}'s Warp zone, copied so a trigger that warps one in cannot disturb the walk. */
	private List<CardData> warpZoneResidents(boolean isP1) {
		List<CardData> out = new ArrayList<>();
		for (GameState.WarpEntry we : isP1 ? mw.gameState.getP1WarpZone() : mw.gameState.getP2WarpZone())
			if (we != null) out.add(we.card);
		return out;
	}

	/**
	 * Every card {@code isP1} has removed from the game: the Warp zone and the permanent RFP pile,
	 * copied for the same reason. Walked with {@link #warpZoneAbilities}, so only the abilities a
	 * card says it uses while removed can fire — 16-067L Aerith's Reraise countdown ticks from the
	 * permanent pile, where no Warp entry holds her.
	 */
	private List<CardData> removedFromGameResidents(boolean isP1) {
		List<CardData> out = warpZoneResidents(isP1);
		out.addAll(isP1 ? mw.gameState.getP1PermanentRfp() : mw.gameState.getP2PermanentRfp());
		return out;
	}

	/**
	 * The abilities {@code card} uses from the Warp zone: those that say they trigger only while it
	 * is removed from the game — 23-050H Noel, 23-060L Vincent, 24-048L Tidus, 29-086H Shadow,
	 * 21-007L Shadow. A card in the Warp zone is not on the field, so none of the field walks reach
	 * it; every other ability it prints is for when it arrives, and must stay silent until then.
	 */
	private List<AutoAbility> warpZoneAbilities(CardData card) {
		List<AutoAbility> out = new ArrayList<>();
		for (AutoAbility fa : card.autoAbilities())
			if (fa.rfpConditionCard().equalsIgnoreCase(card.name())) out.add(fa);
		return out;
	}

	private void fireEventTriggers(CardData card, boolean isP1, String triggerType) {
		for (AutoAbility fa : mw.effectiveAutoAbilities(card))
			if (fa.trigger().equals(triggerType))
				executeAutoAbility(fa, card, isP1);
	}

	/**
	 * Resolves a triggered auto ability.  When the ability is optional ({@code youMay} or
	 * {@code opponentMay}), P1 is shown a Decline / OK dialog; the AI always accepts.
	 *
	 * <p>For {@code opponentMay} effects the execution context is flipped to the opponent's
	 * perspective so that "play from hand" and similar effects target the correct player.
	 */
	/**
	 * Batch-aware front door. When a simultaneous-trigger batch is open
	 * ({@link #withBatch}), this only records the ability — the actual
	 * execution is deferred until the batch is dispatched in the player-
	 * chosen order. Otherwise it runs immediately via
	 * {@link #executeAutoAbilityImpl}.
	 */
	private void executeAutoAbility(AutoAbility fa, CardData source, boolean isP1) {
		executeAutoAbility(fa, source, isP1, false);
	}

	/** @param paidExtraCost whether {@code source}'s optional extra cost was paid when it was cast. */
	private void executeAutoAbility(AutoAbility fa, CardData source, boolean isP1, boolean paidExtraCost) {
		executeAutoAbility(fa, source, isP1, paidExtraCost, null);
	}

	/**
	 * @param triggerCard the card whose event fired this trigger, for the effects that name it back
	 *     ("play the Forward placed in the Break Zone …" — Lunafreya 8-132L); {@code null} otherwise.
	 *     Carried on the batch item rather than in a field, so a batch holding two triggers on one
	 *     watcher resolves each against its own event.
	 */
	private void executeAutoAbility(AutoAbility fa, CardData source, boolean isP1, boolean paidExtraCost,
			CardData triggerCard) {
		if (mw.lostAbilitiesCards.contains(source)) return;
		triggerUnlessGated(fa, source, isP1, paidExtraCost, triggerCard);
	}

	/**
	 * Triggers {@code fa}, a delayed auto ability an effect set up (rule 11.8.17): 3-082R
	 * Scarmiglione's return, 7-055R Chocobo's debt, and the "When it is put from the field into the
	 * Break Zone this turn, …" marks (1-192S Cid Raines, 20-062R Ritz, …). It goes through the same
	 * gates, batch and Stack a printed ability does — a condition in front of its effect is checked
	 * as it triggers (rule 11.8.13), and it chooses as it goes on the Stack — and resolves by its
	 * text like one. {@code source} is the card of the ability that set it up and
	 * {@code controllerIsP1} the player who used that ability (rule 11.8.17.5). It is not an ability
	 * of {@code source}'s, so a source that has lost its abilities since does not stop it.
	 *
	 * @param triggerCard the card whose event fired it, as for a printed trigger; {@code null} when
	 *                    the effect never names it back
	 */
	void executeDelayedAutoAbility(AutoAbility fa, CardData source, boolean controllerIsP1, CardData triggerCard) {
		triggerUnlessGated(fa, source, controllerIsP1, false, triggerCard);
	}

	/**
	 * {@link #executeDelayedAutoAbility(AutoAbility, CardData, boolean, CardData)} for one a marked
	 * card was holding, which remembers the source it refers to: its own instance, so the
	 * {@link MainWindow.DelayedTrigger#source} it carries cannot be another's, rides with it through
	 * any batch to its Stack entry ({@link MainWindow#delayedSourceRefs}).
	 */
	void executeDelayedAutoAbility(MainWindow.DelayedTrigger d, CardData triggerCard) {
		AutoAbility own = d.ability().withEffectText(d.ability().effectText());
		mw.delayedSourceRefs.put(own, d.source());
		executeDelayedAutoAbility(own, d.source().card(), d.controllerIsP1(), triggerCard);
	}

	private void triggerUnlessGated(AutoAbility fa, CardData source, boolean isP1, boolean paidExtraCost,
			CardData triggerCard) {
		if (!conditionsHoldAtTrigger(fa, source, isP1, paidExtraCost)) return;
		List<StackOrderingDialog.Item> batch = pendingBatch != null ? pendingBatch : waitsForPaidPlay() ? setOffByPayment : null;
		if (batch != null) {
			batch.add(new StackOrderingDialog.Item(fa, source, isP1, paidExtraCost, triggerCard,
					mw.triggeringEnteredCard, mw.lastDealtDamageAmount));
			return;
		}
		executeAutoAbilityImpl(fa, source, isP1, paidExtraCost, triggerCard);
	}

	/**
	 * Whether {@code fa} of {@code source}'s triggers on the event in progress, logging why when it
	 * does not. Checked before batching as well as at dispatch: an ability whose gate fails did not
	 * trigger at all, so it must not appear in the stack-ordering dialog beside the triggers that did
	 * (17-140S Golbez's discount drawback on a full-price cast; 17-088R Alisaie's "Damage 3 --"
	 * entry trigger below 3 damage). {@code source}'s own payment stands in for the length of the
	 * question, as it does at dispatch: a card an effect put onto the field was not paid for, whatever
	 * the last cast was paid with.
	 */
	private boolean conditionsHoldAtTrigger(AutoAbility fa, CardData source, boolean isP1, boolean paidExtraCost) {
		CastPaymentRecord lastCast = mw.standInOwnCastPayment(source);
		try {
			if (triggerGateFails(fa, source, isP1)) return false;
			// "If you paid the extra cost, …" with nothing in front of it (14-128H Prishe, 27-064C
			// Summoner) is a condition too, and leaves nothing behind when the cost was not paid.
			String text = extraCostBranch(fa, paidExtraCost);
			if (text.isBlank()) {
				mw.logEntry("[AutoAbility] " + source.name() + " — extra cost not paid, so it does not trigger");
				return false;
			}
			// A conditional auto-ability whose condition fails as it triggers does not trigger (rule
			// 11.8.13): 17-022H Umaro's discard with 5 or more Category VI Characters.
			if (Boolean.FALSE.equals(triggerConditionHolds(text, source, isP1))) {
				mw.logEntry("[AutoAbility] " + source.name() + " — its condition is not met, so it does not trigger");
				return false;
			}
			return true;
		} finally {
			if (lastCast != null) lastCast.restore(mw);
		}
	}

	/** {@code fa}'s text as its extra cost left it: an "If you paid the extra cost, …" clause carried out or gone. */
	private static String extraCostBranch(AutoAbility fa, boolean paidExtraCost) {
		return paidExtraCost ? ActionResolver.applyExtraCostPaid(fa.effectText())
				: ActionResolver.stripExtraCostClause(fa.effectText());
	}

	/**
	 * {@link ActionResolverGate#triggerConditionHolds} for {@code text}, an ability of {@code source}'s. The
	 * condition is the source's own text, so the resolution fields name it for the length of the
	 * question: "other than [its own name]" leaves out that card alone, not a second copy. A
	 * condition only {@link #FA_CONDITION_GATE_MAY} reads — 15-061H Lehko Habhoka's "3 or 4 cards",
	 * 22-122L Tidus's "Forwards and/or Backups" — is asked of that shape's own reader. A plain
	 * context, not buildGameContext, which resets per-ability flags a resolution in progress may hold.
	 */
	private Boolean triggerConditionHolds(String text, CardData source, boolean isP1) {
		boolean  savedIsSummon = mw.currentResolutionIsSummon;
		CardData savedSource   = mw.currentAbilitySource;
		mw.currentResolutionIsSummon = false;
		mw.currentAbilitySource      = source;
		try {
			Boolean holds = ActionResolverGate.triggerConditionHolds(text, source, new GameContextImpl(mw, isP1, false));
			if (holds != null) return holds;
			Matcher gate = FA_CONDITION_GATE_MAY.matcher(text.trim());
			return gate.find() ? conditionGateHolds(gate, conditionGateCount(gate, isP1)) : null;
		} finally {
			mw.currentResolutionIsSummon = savedIsSummon;
			mw.currentAbilitySource      = savedSource;
		}
	}

	private void executeAutoAbilityImpl(AutoAbility fa, CardData source, boolean isP1) {
		executeAutoAbilityImpl(fa, source, isP1, false);
	}

	/**
	 * Whether {@code fa} is gated on how its card arrived and the arrival in progress is not that
	 * one. Reads MainWindow's arrival flags, which hold while the card's enter-the-field triggers
	 * are collected and dispatched ({@link FieldEntryAnimator#fireEntersField} restores them for a
	 * queued run).
	 */
	private boolean arrivalGateFails(AutoAbility fa) {
		// "due to your cast" — only fires when the card entered the field by being cast from hand
		if (fa.castOnly() && !mw.lastCardWasCast) return true;
		// "due to Warp" — only fires when the card entered the field via Warp resolution
		if (fa.warpOnly() && !mw.lastCardWarpedIn) return true;
		// "If you do so" — only fires when the card was cast under its own optional cost
		// reduction. The discount is what buys this drawback, so a full-price cast skips it.
		return fa.altCostOnly() && !mw.lastCardCastViaAltCost;
	}

	/**
	 * Whether {@code fa} does not trigger at all on the event in progress, by the gates printed on it
	 * rather than in its effect: a damage threshold, a turn restriction, a cast-payment, arrival or
	 * zone condition, or a once-per-turn already spent. Pure reads, so both the batch's front door
	 * ({@link #executeAutoAbility}) and the dispatch ({@link #executeAutoAbilityImpl}) ask it.
	 */
	private boolean triggerGateFails(AutoAbility fa, CardData source, boolean isP1) {
		// "Damage N --": the controlling player must have at least N damage counters
		if (fa.damageThreshold() > 0) {
			int dmg = isP1 ? mw.gameState.getP1DamageZone().size() : mw.gameState.getP2DamageZone().size();
			if (dmg < fa.damageThreshold()) return true;
		}

		// "only during your turn" — skip when the ability owner is not the active player. Read off the
		// turn, as the mirror below is: a P2 ability used to never fire, and a P1 one fired on both turns.
		if (fa.yourTurnOnly()
				&& (mw.gameState.getCurrentPlayer() == GameState.Player.P1) != isP1) {
			mw.logEntry("[AutoAbility] " + source.name() + " — only triggers during your turn");
			return true;
		}

		// "During your opponent's turn, when …" — the mirror, and read off the turn rather than off
		// the side: the events this gates (a Forward of yours being broken) happen on both players'
		// turns, so the question is whose turn it is now, not who owns the ability.
		if (fa.opponentTurnOnly()
				&& (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1) {
			mw.logEntry("[AutoAbility] " + source.name() + " — only triggers during your opponent's turn");
			return true;
		}
		if (fa.attackPhaseOnly() && mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK) {
			mw.logEntry("[AutoAbility] " + source.name() + " — only triggers during the Attack Phase");
			return true;
		}

		// cast payment element condition: "if the cost to cast X was paid with CP of N or more different Elements"
		if (fa.castPaymentMinElements() > 0 && mw.lastCastPaymentDistinctElements < fa.castPaymentMinElements()) {
			mw.logEntry("[AutoAbility] " + source.name() + " — cast payment condition not met ("
					+ mw.lastCastPaymentDistinctElements + " distinct element(s), needed "
					+ fa.castPaymentMinElements() + ")");
			return true;
		}

		if (arrivalGateFails(fa)) return true;

		// "only if [card] is removed from the game" — skip if that card is not in the RFP zone
		if (!fa.rfpConditionCard().isEmpty()) {
			String cond = fa.rfpConditionCard();
			List<GameState.WarpEntry> warpZone = isP1
					? mw.gameState.getP1WarpZone() : mw.gameState.getP2WarpZone();
			List<CardData> permRfp = isP1
					? mw.gameState.getP1PermanentRfp() : mw.gameState.getP2PermanentRfp();
			boolean inRfp = warpZone.stream().anyMatch(e -> e.card.name().equalsIgnoreCase(cond))
					|| permRfp.stream().anyMatch(c -> c.name().equalsIgnoreCase(cond));
			if (!inRfp) return true;
		}

		// "only if [card] is in the Break Zone" — skip if that card is not in the owner's Break Zone
		// (with an optional Job requirement: "a Card Name X with Job Y in your Break Zone")
		if (!fa.bzConditionCard().isEmpty()) {
			String cond    = fa.bzConditionCard();
			String condJob = fa.bzConditionJob().isEmpty() ? null : fa.bzConditionJob();
			List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
			if (bz.stream().noneMatch(c -> CardFilters.meetsCardNameFilter(c, cond)
					&& CardFilters.meetsJobFilter(c, condJob))) return true;
		}

		// "only once per turn" — skip if already fired this turn
		if (fa.oncePerTurn() && mw.usedOncePerTurnAbilities
				.getOrDefault(source, Set.of()).contains(fa.effectText())) {
			mw.logEntry("[AutoAbility] " + source.name() + " — already used this turn, skipping");
			return true;
		}
		return false;
	}

	/**
	 * Runs one triggered ability with {@code triggerCard} standing as the card whose event fired it,
	 * for the whole of the resolution. Held on {@link MainWindow#triggeringBrokenCard} rather than
	 * passed down, because the effect that reads it is reached through
	 * {@link ActionResolver#parse}'s {@code Consumer}, which carries no room for a second card.
	 * Restored afterwards so a nested resolution cannot leave its own event behind.
	 */
	private void executeAutoAbilityImpl(AutoAbility fa, CardData source, boolean isP1,
			boolean paidExtraCost, CardData triggerCard) {
		CardData previous = mw.triggeringBrokenCard;
		mw.triggeringBrokenCard = triggerCard;
		CastPaymentRecord lastCast = mw.standInOwnCastPayment(source);
		try {
			executeAutoAbilityImpl(fa, source, isP1, paidExtraCost);
		} finally {
			mw.triggeringBrokenCard = previous;
			if (lastCast != null) lastCast.restore(mw);
		}
	}

	/**
	 * Whether this dispatcher resolves {@code fa}'s effect itself, rather than handing it to
	 * {@link ActionResolver#parse}.
	 *
	 * <p>Exists for the coverage reports. {@code parse()} is what every other check asks, and it
	 * answers {@code null} for these shapes — most are dispatched by {@link #executeAutoAbilityImpl}
	 * before it ever reaches the parseability check, because each pays a cost or makes a choice
	 * before the payoff can run. Asking {@code parse()} alone therefore reported working cards as
	 * unimplemented: Noctis 20-078H trades a Character to return from the Break Zone and has done
	 * so all along.
	 *
	 * <p>Every arm mirrors what the matching executor actually requires, so this cannot claim a card
	 * the engine would reject. The inline shapes are read off {@link #INLINE_SHAPES} through
	 * {@link #inlineClaimOf} and {@link #inlinePayoffReadable}, the table and the readers the
	 * runtime dispatches with, so the two cannot drift.
	 */
	static boolean dispatchedByTriggers(AutoAbility fa, CardData source) {
		String text = fa.effectText();
		// Dispatchers that match the effect themselves and never call executeAutoAbility.
		switch (fa.trigger()) {
			case "opponent character uses action ability" -> {
				Matcher m = FA_SACRIFICE_CANCEL_AND_BREAK_USER.matcher(text.trim());
				return m.matches() && m.group("name").trim().equalsIgnoreCase(source.name());
			}
			case "own character uses action ability" -> {
				Matcher m = FA_USES_SAME_ACTION_ABILITY.matcher(text.trim());
				return m.matches() && m.group("name").trim().equalsIgnoreCase(source.name());
			}
			case "chosen by forward ability", "chosen by opponent's forward ability" -> {
				return chosenByForwardPayoff(text) != null;
			}
			default -> { }
		}
		// A payoff about the dealer reaches executeAutoAbility rewritten by the dealer's side
		// (atDealer), so both rewrites are what has to resolve.
		if (paysOffAtDealer(fa)) {
			for (boolean dealerOnWatcherSide : new boolean[]{ true, false }) {
				String rewritten = atDealer(fa, new DamageDealer(null, dealerOnWatcherSide, false), true).effectText();
				Boolean inline = inlineClaimResolves(rewritten, fa, source);
				if (!(inline != null ? inline : ActionResolver.parse(rewritten, source) != null)) return false;
			}
			return true;
		}
		Boolean inline = inlineClaimResolves(text, fa, source);
		if (inline != null) return inline;
		// "If you paid the extra cost, …". executeAutoAbilityImpl rewrites the effect into the
		// branch that was actually taken before it asks parse() anything, so the printed text is
		// the wrong thing to ask about — parse() declines it on purpose, because reading it loosely
		// would fire the payoff whether or not the cost was paid.
		//
		// Only the paid branch is checked. The unpaid one is either an unconditional lead-in, in
		// which case the ordinary parse() check on the printed text has already claimed the card
		// and this arm never decides anything (Samurai 27-009C and its four siblings), or nothing
		// at all — Summoner 27-064C's whole ability sits behind the condition, so unpaid it does
		// not trigger (conditionsHoldAtTrigger), which is implemented behaviour rather than a gap.
		//
		// Phrased to only ever claim, never disclaim: unlike the arms above, parse() on the printed
		// text is not known to be null here, so returning this comparison directly would let a card
		// the ordinary check recognises be reported as unimplemented.
		String paidBranch = ActionResolver.applyExtraCostPaid(text);
		if (!paidBranch.equals(text) && ActionResolver.parse(paidBranch, source) != null) return true;
		// Dispatched by DamageResolver rather than by this class, but for the same reason and with
		// the same consequence for the reports: Gulool Ja Ja 27-007H's echo names the damaged card
		// and the amount it took, neither of which is in the text, so it is resolved where the
		// event is and parse() answers null for it.
		if (FA_DAMAGE_ECHO_TO_OTHER_FORWARD.matcher(text.trim()).matches()) return true;
		// Breaktouch, the other DamageResolver-dispatched shape. "break it." carries no target of
		// its own — "it" is the card just damaged, which only the damage event knows — so parse()
		// answers null and the reports called Tonberry 19-097C and Ramuh 14-090R unimplemented
		// while they had been breaking Forwards all along.
		//
		// Gated on the trigger as well as the text, mirroring what fireBreaktouchForDamage
		// requires: a "break it." hanging off any other trigger reaches no executor at all, and
		// claiming it here would report a card as working on the strength of two words.
		return isBreaktouchTrigger(fa.trigger())
				&& FA_BREAKTOUCH_BREAK_IT.matcher(text.trim()).matches();
	}

	/**
	 * Whether the {@link #INLINE_SHAPES} entry that claims {@code text} can resolve it, asked the
	 * way its handler asks; {@code null} when no shape claims it and it goes to the Stack.
	 */
	private static Boolean inlineClaimResolves(String text, AutoAbility fa, CardData source) {
		InlineClaim c = inlineClaimOf(text);
		if (c == null) return null;
		// A gate whose rest no shape takes is logged as unrecognised by its handler.
		if (c.shape().equals("ConditionGateMay")) return false;
		if (c.shape().endsWith("PutSelfIntoBzIfDoSo") && !arrivalPayoffResolves(text, fa)) return false;
		return c.payoffs().stream().allMatch(p -> inlinePayoffReadable(c.shape(), p, source));
	}

	/**
	 * The arrival sentence of a self-sacrifice payoff ("deal it 8000 damage" — 5-008R Grenade), which
	 * {@link #selfSacrificePayoffs} leaves out because {@link #readSelfSacrificePayoff} reads it
	 * itself: only against an entering card, so only behind an enters-field trigger. True when the
	 * payoff has no such sentence.
	 */
	private static boolean arrivalPayoffResolves(String text, AutoAbility fa) {
		Matcher m = FA_PUT_SELF_INTO_BZ_IF_DO_SO.matcher(text);
		if (!m.find()) return true;
		String first = m.group("sub").trim().split("(?<=[.!])\\s+(?=[A-Z])", 2)[0].trim();
		Matcher em = SACRIFICE_PAYOFF_ON_ARRIVAL.matcher(first);
		if (!em.matches()) return true;
		return fa.trigger().contains("enters") && ActionResolver.parseTargetAction(arrivalAction(em), 0) != null;
	}

	/** A {@link #SACRIFICE_PAYOFF_ON_ARRIVAL} match as the target action it performs: "Deal it 8000 damage". */
	private static String arrivalAction(Matcher em) {
		String verb = em.group("verb").trim();
		return Character.toUpperCase(verb.charAt(0)) + verb.substring(1).toLowerCase(Locale.ROOT)
				+ " it" + (em.group("tail") != null ? em.group("tail") : "");
	}

	/**
	 * Whether an "is dealt damage by …" trigger's payoff is about the dealer ("break that Forward",
	 * "that Character's controller discards …"), which {@link #atDealer} rewrites before it goes on
	 * the Stack. Only a trigger that names its dealer means the dealer by "that Forward": in the
	 * unqualified form (27-007H Gulool Ja Ja's echo) it is the damaged card.
	 */
	private static boolean paysOffAtDealer(AutoAbility fa) {
		if (!fa.trigger().equals("is dealt damage")) return false;
		Matcher q = DEALT_DAMAGE_QUALIFIER.matcher(fa.triggerCard() == null ? "" : fa.triggerCard().trim());
		return q.matches() && q.group("by") != null && REFERS_TO_DEALER.matcher(fa.effectText()).find();
	}

	/**
	 * "dull [CardName] if it is active. If you do so, [sub-effect]" -- Yuna 1-214S, Mira 4-137L.
	 *
	 * <p>The self-dull twin of {@link #executePutSelfIntoBzIfDoSoAutoAbility}, and it reads its
	 * clauses the same way: a printed "you may" is the declinable part (the parser has already
	 * lifted it into {@code youMay}/{@code opponentMay}), while "if you do so" only gates the
	 * payoff on a cost that has by then been paid.
	 *
	 * <p>"if it is active" is checked before the offer rather than after it. A dull source cannot
	 * pay, so there is nothing to decline, and prompting anyway would put a choice in front of a
	 * player who has none -- Yuna's trigger fires on every Summon cast and would ask every time.
	 *
	 * <p>The sub-effect resolves after the dull, so an effect that reads the board sees the cost
	 * already paid. Mira's payoff reads the trigger's own card instead
	 * ({@link GameContext#searchDeckMatchingTriggeringBrokenCardName}), which
	 * {@code executeAutoAbilityImpl} has standing for the whole of this call.
	 */
	private void executeDullSelfIfDoSoAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		String cardName  = m.group("cardname").trim();
		String subEffect = m.group("sub").trim();

		if (!CardFilters.meetsCardNameFilter(source, cardName)) {
			mw.logEntry("[AutoAbility] " + source.name() + " — self-dull: '" + cardName
					+ "' does not match source, skipping");
			return;
		}

		// Located by identity, as the self-break sibling locates its own: the text names the card
		// but it is this copy of it that is paying.
		ForwardTarget slot = mw.findFieldSlot(source, isP1);
		if (slot == null) {
			mw.logEntry("[AutoAbility] " + source.name() + " — no longer on field, sub-effect skipped");
			return;
		}
		if (mw.fieldTargetState(slot) != CardState.ACTIVE) {
			mw.logEntry("[AutoAbility] " + source.name() + " — already dull, sub-effect skipped");
			return;
		}

		Consumer<GameContext> effect = ActionResolver.parse(subEffect, source);
		if (effect == null) {
			mw.logEntry("[AutoAbility] Unrecognized sub-effect: " + subEffect);
			return;
		}

		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + fa.effectText(),
				"Dull " + source.name(), "Decline", () -> aiAccepts("self-dull for " + source.name()))) {
			mw.logEntry("[AutoAbility] " + source.name() + " — self-dull declined");
			return;
		}

		mw.buildGameContext(isP1).dullTarget(slot);
		runPayoff(followsWhenYouDoSo(fa.effectText(), m.start("sub")), source, isP1, effectIsP1, subEffect, 0, effect);
	}

	/**
	 * The two triggers {@code DamageResolver.fireBreaktouchForDamage} answers to: the card dealing
	 * the damage itself, and — for 14-090R Ramuh, Lord of Levin, the one printing that names both —
	 * a Summon of a given Element the card's controller cast.
	 */
	private static boolean isBreaktouchTrigger(String trigger) {
		return trigger.equals("deals damage to forward")
				|| trigger.endsWith(" summon deals damage to forward");
	}

	private void executeAutoAbilityImpl(AutoAbility fa, CardData source, boolean isP1, boolean paidExtraCost) {
		int insertAt = batchInsertDepth;
		batchInsertDepth = -1;
		if (triggerGateFails(fa, source, isP1)) return;

		// opponentMay effects run from the opponent's context
		boolean effectIsP1 = fa.opponentMay() ? !isP1 : isP1;

		// The text this ability will actually resolve, which is not always the text it prints: an
		// "If you paid the extra cost, …" clause is rewritten into the branch that was taken. Worked
		// out once here, ahead of the inline shapes as well as the push below, so every route
		// resolves the branch that was taken — Fina 8-060L's "select 2 of the 2" upgrade is read by
		// the inline select shape, which on the printed text only ever offered 1.
		// One left with no text did not trigger (conditionsHoldAtTrigger).
		String branchText   = extraCostBranch(fa, paidExtraCost);
		String resolvedText = ActionResolverGate.pastExactElementsGate(branchText, source);
		AutoAbility resolvedFa = resolvedText.equals(fa.effectText()) ? fa : fa.withEffectText(resolvedText);

		// The "when you do so" family and its siblings (INLINE_SHAPES) pay a cost or make a choice
		// before their payoff can be read, and their executors do both. They go on the Stack like any
		// other ability and the executor runs as the entry resolves (resolveInlineShapeOnStack): a
		// "you may" ability is put on the Stack whatever its controller means to do, and the choice
		// — here, the payment — is made as it resolves (rule 11.8.14). The few that cannot wait
		// resolve here and now (resolvesInlineAtTrigger), under the source established here.
		boolean shapeOnStack = inlineShapeOf(resolvedText) != null && !resolvesInlineAtTrigger(resolvedFa);
		if (!shapeOnStack && withAbilitySource(source, effectIsP1, resolvedText,
				() -> atTrigger(() -> dispatchInlineAutoAbility(resolvedFa, source, isP1, effectIsP1))))
			return;

		// A select ability's "if …," decides whether it triggers at all (rule 11.8.13); it is read
		// again as the ability resolves.
		if (!selectConditionHolds(resolvedText, isP1)) {
			mw.logEntry("[AutoAbility] " + source.name() + " — condition not met, does not trigger");
			return;
		}

		// Verify the effect is parseable before putting it on the stack. Asked of the resolved text
		// rather than the printed text: Summoner's prints as "if you paid the extra cost, your
		// opponent selects …", which parse() declines on purpose — it cannot know whether the cost
		// was paid, and reading the conditional loosely would fire the effect either way. Checking
		// the raw text here rejected the ability before the rewrite that makes it readable ever ran,
		// so it never reached the Stack however the cost was paid. An inline shape is read by its
		// executor, not by parse().
		if (!shapeOnStack && ActionResolver.parse(resolvedText, source) == null) {
			mw.logEntry("[AutoAbility] Unrecognized effect: " + resolvedText);
			return;
		}

		// "you may remove 3 … When you do so, …" with fewer than 3 there to take: resolution would
		// refuse the price, so there is nothing to offer — to P1 or to the AI.
		if ((fa.youMay() || fa.opponentMay())
				&& ActionResolver.whenYouDoSoPriceUnpayable(resolvedText, mw.buildGameContext(effectIsP1))) {
			mw.logEntry("[AutoAbility] " + source.name() + " — cannot pay the removal, offer skipped");
			return;
		}

		// youMay / opponentMay: player decides at trigger time whether to put ability on stack. Not an
		// inline shape's: its executor makes that offer as it resolves.
		if (!shapeOnStack && (fa.youMay() || fa.opponentMay())) {
			// If the effect requires discarding a card of a specific type, skip offering
			// when the player has no eligible cards in hand — nothing to choose from. Read off the
			// board, so both clients skip together whoever is being offered.
			String discardType = ActionResolver.youMayDiscardType(fa.effectText());
			if (discardType != null) {
				List<CardData> hand = effectIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				boolean hasEligible = hand.stream().anyMatch(c -> matchesDiscardType(c, discardType));
				if (!hasEligible) {
					mw.logEntry("[AutoAbility] " + source.name() + " — no " + discardType + " in hand, offer skipped");
					return;
				}
			}
			int discardCount = ActionResolver.youMayDiscardCount(fa.effectText());
			if (discardCount > 0) {
				List<CardData> hand = effectIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				if (hand.size() < discardCount) {
					mw.logEntry("[AutoAbility] " + source.name() + " — need " + discardCount + " cards to discard, have " + hand.size() + ", offer skipped");
					return;
				}
			}
			if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
					() -> CPUOptional.returnsItselfToHand(resolvedText, source)
							? aiDeclines("optional ability", source.name() + " is worth more on the field")
							: removesItselfForNothing(resolvedText, source, isP1)
							? aiDeclines("optional ability", "nothing for it to choose once " + source.name() + " is gone")
							: aiAccepts("optional ability"))) {
				mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
				// "You may search for …. Gain 《C》." (21-134S Bartz): the refusal covers the search, and
				// the sentence after it happens all the same.
				String rest = fa.youMay() ? afterDeclinedSearch(resolvedText, source) : null;
				if (rest == null) return;
				batchInsertDepth = insertAt;
				executeAutoAbilityImpl(fa.withMandatoryEffectText(rest), source, isP1, paidExtraCost);
				if (fa.oncePerTurn())
					mw.usedOncePerTurnAbilities.computeIfAbsent(source, k -> new HashSet<>()).add(fa.effectText());
				return;
			}
		}

		if (fa.oncePerTurn())
			mw.usedOncePerTurnAbilities.computeIfAbsent(source, k -> new HashSet<>()).add(fa.effectText());

		// Reactive "chosen by opponent's Summons or abilities" triggers resolve INLINE, synchronously
		// within the opponent's in-progress target selection (see GameContextImpl.selectCharacters),
		// rather than being pushed onto the Stack.
		//
		// Under the rules the trigger goes on the Stack *above* the Summon or ability that chose it
		// and therefore resolves first. This engine cannot express that once the chooser is already
		// resolving — the selection can happen mid-resolution, at which point the chooser is off the
		// Stack and about to act on what it picked. Stacking the trigger there defers it behind the
		// chooser and inverts the order: a cancel becomes a no-op, and Emet-Selch (12-024H) is dealt
		// its lethal damage and broken before the removal that should have made that damage fizzle
		// ever runs. Resolving here reproduces the rules order in every path the selection can take.
		//
		// The compound triggers Ifrit (XVI) 26-003R and Braska's Final Aeon 11-015L carry watch two
		// events, and only one of them is a selection in progress: fired by being blocked or by
		// attacking it is an ordinary combat trigger and belongs on the Stack, so the flag — not the
		// trigger name — is what decides.
		if (fa.trigger().startsWith("chosen by opponent's")
				|| (resolvingChosenBySelection && CHOSEN_BY_COMPOUND_TRIGGERS.contains(fa.trigger()))) {
			Consumer<GameContext> effect = ActionResolver.parse(fa.effectText(), source);
			mw.logEntry("[AutoAbility] " + source.name() + " — " + fa.effectText());
			// Inline, so the source is established here rather than by the Stack entry.
			withAbilitySource(source, effectIsP1, fa.effectText(),
					() -> atTrigger(() -> { effect.accept(mw.buildGameContext(effectIsP1)); return true; }));
			return;
		}

		mw.logEntry("[AutoAbility] " + source.name() + " — pushed to stack");
		// An ability chooses its targets as it goes on the Stack, not when it resolves, so the
		// opponent can respond to what it is pointed at. The text is transformed the same way
		// resolution will transform it, or a conditional clause could change the eligible set.
		// The depth is taken first so any "when this is chosen" trigger the selection fires lands
		// above this entry and resolves before it (see GameState.insertStack). An ordered batch item
		// goes beneath the items ordered ahead of it (runOrdered).
		int depth = insertAt >= 0 ? Math.min(insertAt, mw.gameState.stackSize()) : mw.gameState.stackSize();
		String effectText = resolvedText;
		// The size of the damage instance that fired an "is dealt damage" trigger travels as the
		// entry's xValue, which is what that field means: the number this activation supplied, not
		// one the text names. Shantotto 4-083L's "deal the same amount of damage" is the effect
		// that reads it, and it reads it at resolution — long after the dispatcher has restored
		// MainWindow.lastDealtDamageAmount, which is why the value cannot be left on that field.
		// Auto abilities have no X cost of their own, so nothing else is competing for it.
		int entryX = fa.trigger().equals("is dealt damage") ? mw.lastDealtDamageAmount : 0;
		GameContext selectCtx = mw.buildGameContext(effectIsP1);
		// A select menu declares its options now, as it goes on the Stack (rule 11.8.10), and only the
		// declared option's targets are chosen with them (ActionResolver.chooseForStack).
		// An inline shape chooses nothing yet: its payoff's targets are chosen once the price is paid,
		// as the entry resolves. Fusoya's actions are the exception: a menu with its own count.
		ActionResolver.StackChoices choices = null;
		List<ForwardTarget> preTargets = null;
		if (shapeOnStack && DYNAMIC_ELEMENTS_MENU.equals(inlineShapeOf(resolvedText))) {
			List<String> declared = declareDynamicElementsMenu(resolvedText, source, isP1, selectCtx);
			if (declared.isEmpty()) return;
			choices = mw.withAbilityFocus(source, effectText, () -> mw.whileChoosingForStack(source, effectIsP1, false, false,
					() -> ActionResolver.chooseForStack(effectText, declared, source, entryX, selectCtx)));
			preTargets = targetsJustChosen(choices, source, selectCtx);
		}
		if (!effectText.isBlank() && !shapeOnStack) {
			choices = mw.withAbilityFocus(source, effectText, () -> mw.whileChoosingForStack(source, effectIsP1, false, false,
					() -> ActionResolver.chooseForStack(effectText, source, entryX, selectCtx)));
			preTargets = targetsJustChosen(choices, source, selectCtx);
		}
		// "When X is dealt damage by a Forward …, deal that Forward …": the dealer came down as the
		// trigger card (fireIsDealtDamageTriggers), and "that Forward" is it.
		if (fa.trigger().equals("is dealt damage") && mw.triggeringBrokenCard != null
				&& ActionResolver.isTriggeredTargetAction(effectText))
			preTargets = triggerCardTarget(mw.triggeringBrokenCard);
		// An arrival watcher's effect that acts on the card that arrived (8-097H Jake, 26-032L
		// Charlotte) takes that card as its target now, as a choice would: one that leaves the field
		// in response is no longer a target, and the effect does nothing.
		if (ARRIVAL_WATCHER_TRIGGERS.contains(fa.trigger()) && mw.triggeringEnteredCard != null
				&& actsOnEnteringCard(effectText, source))
			preTargets = triggerCardTarget(mw.triggeringEnteredCard);
		// "When a Forward you control attacks, it gains +1000 power …" (1-187S Cloud): "it" is the
		// attacker, which came down as the trigger card.
		if (ATTACK_WATCHER_TRIGGERS.contains(fa.trigger()) && mw.triggeringBrokenCard != null
				&& ActionResolver.isWatcherAttackerGrant(effectText, source))
			preTargets = triggerCardTarget(mw.triggeringBrokenCard);
		// The trigger's own card travels with the entry. The field it is read from here is unwound
		// the moment this push returns — resolution comes later, off the Stack — so an effect that
		// names the card back ("add it to your hand") found nothing there and fizzled.
		// A payment condition met as it triggered is settled, and the entry carries what is behind it.
		AutoAbility pushed = resolvedText.equals(branchText) ? fa : fa.withEffectText(resolvedText);
		StackEntry entry = new StackEntry(source, null, pushed, effectIsP1, entryX, false, preTargets, false,
				paidExtraCost, 0, 0, mw.triggeringBrokenCard, mw.triggeringEnteredCard)
				.withCastSummonCost(mw.lastCastSummonCost);
		mw.gameState.insertStack(depth, entry);
		mw.recordStackChoices(entry, choices);
		if (choices != null) mw.settleChoiceFallout(entry);
		mw.cancelFirstOppForwardAuto(entry);
		// "When your opponent's auto-ability is put on the stack" — 10-074C Suzuhisa. Only the ones
		// that actually go on it: the shapes this layer resolves inline never do. Collected, not
		// shown: this runs mid-push, and showing the Stack here would start resolving it under the
		// caller that is still putting things on it.
		withBatch(() -> collectEventTriggers("opponent auto-ability put on stack", !isP1));
	}


	/** Words that tie a sentence after a search to what the search found. */
	private static final Pattern SPEAKS_OF_THE_SEARCH = Pattern.compile(
			"(?i)\\b(?:it|its|them|they|their|among|(?:when|if)\\s+you\\s+(?:do|did|cast)|you\\s+removed|the\\s+other|"
			+ "this\\s+(?:effect|ability|way))\\b");

	/**
	 * What is left of {@code effectText}, an optional "search for …" ability, once the search is
	 * declined: the sentences after it, when they stand on their own — "Gain 《C》." (21-134S Bartz),
	 * "Then, activate all the Backups you control." (14-125L Vaan). {@code null} when there are none,
	 * when they speak of what the search found, or when they cannot be read alone.
	 */
	static String afterDeclinedSearch(String effectText, CardData source) {
		String text = effectText.trim();
		if (!text.regionMatches(true, 0, "search for ", 0, 11)) return null;
		int stop = ActionResolverChoose.sentenceBreakOutsideQuotes(text);
		if (stop < 0) return null;
		String rest = text.substring(stop + 1).trim().replaceFirst("(?i)^Then,\\s+", "");
		if (rest.isEmpty() || SPEAKS_OF_THE_SEARCH.matcher(rest).find()) return null;
		rest = Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
		return ActionResolver.parse(rest, source) == null ? null : rest;
	}

	/**
	 * {@link #targetsForStack(ActionResolver.StackChoices, CardData, GameContext)} for the choice just
	 * made, once what being chosen set off is known: one whose every pick has left the field since
	 * has chosen, and does not choose again as it resolves (12-024H Emet-Selch).
	 */
	List<ForwardTarget> targetsJustChosen(ActionResolver.StackChoices choices, CardData source, GameContext ctx) {
		return mw.stackChoiceLeft() && choices.targets() != null ? choices.targets()
				: targetsForStack(choices, source, ctx);
	}

	/**
	 * What an auto ability carries onto the Stack from its push-time target selection: the picks,
	 * or {@code null} to choose again as it resolves.
	 *
	 * <p>An empty selection can mean three things. An "up to" choice the player was offered and
	 * declined — Gilgamesh 27-079H's "choose up to 2 Forwards" with none picked — is a choice made,
	 * and asking again at resolution would make them decline it twice. Nothing eligible at all, for
	 * a text whose whole choice was this one, is an ability with no legal target: it triggers and
	 * is removed from the Stack (rule 11.8.4), so it carries the empty choice and its resolution is
	 * cancelled ({@link MainWindow#hasNoTargetLeft}) — Sky Samurai 26-044C, with no Backup to
	 * choose, gains no power. Only a choice of Characters on the field is read that way: the
	 * eligibility check looks at the field alone, so a Summon or an ability on the Stack — Seven
	 * 9-048C's "choose 1 Summon. Cancel its effect." — would always look like nothing to choose.
	 * A Break Zone choice made just now ({@link ActionResolver#preSelectTargets}) that came back
	 * empty found nothing to choose, too few for a "choose 2", or was an "up to" declined — a
	 * choice of none each time. Anything else falls back to choosing at resolution.
	 */
	static List<ForwardTarget> targetsForStack(ActionResolver.StackChoices choices, CardData source, GameContext ctx) {
		// A rehearsed choice was made whole, and choosing nothing is part of it.
		return choices.selections() != null ? choices.targets()
				: targetsForStack(choices.targets(), choices.targetText(), source, ctx);
	}

	/** {@link #targetsForStack(ActionResolver.StackChoices, CardData, GameContext)}, for a choice read off one spec. */
	static List<ForwardTarget> targetsForStack(List<ForwardTarget> picked, String effectText,
			CardData source, GameContext ctx) {
		if (picked == null || !picked.isEmpty()) return picked;
		TargetSpec spec = ActionResolver.targetSpec(effectText, source);
		if (spec == null || !(ctx instanceof GameContextImpl impl)) return null;
		if (spec.zone() != null) return ActionResolver.stackPickIsWholeChoice(effectText) ? picked : null;
		// Too few for the count is as much "nothing to choose" as none at all: "choose 2" with one
		// there is no legal choice (MainWindow.requiredChoiceCount).
		boolean noLegalChoice = impl.eligibleCharacters(spec).size() < MainWindow.requiredChoiceCount(spec);
		if (spec.upTo() && !noLegalChoice) return picked;
		boolean choosesFieldCharacters = !spec.inclSummons()
				&& (spec.inclForwards() || spec.inclBackups() || spec.inclMonsters());
		if (noLegalChoice && choosesFieldCharacters && ActionResolver.stackPickIsWholeChoice(effectText)) return picked;
		return null;
	}


	// =========================================================================================
	// "When you do so" auto abilities
	// =========================================================================================

	/** The handler an {@link InlineShape} hands its match to. */
	@FunctionalInterface
	private interface InlineHandler {
		void run(AutoAbilityTriggers self, AutoAbility fa, CardData source, boolean isP1,
				boolean effectIsP1, Matcher m);
	}

	/**
	 * One shape {@link #dispatchInlineAutoAbility} resolves itself, found with {@code find()}.
	 *
	 * <p>{@code payoffs} names the text(s) the handler parses for the same match, so the
	 * partial-parse report can measure what the layer actually runs; {@link #inlinePayoffReadable}
	 * says which reader that is. {@code null} when {@link #inlineClaimOf} supplies them itself.
	 */
	private record InlineShape(String name, Pattern pattern, InlineHandler handler,
			Function<Matcher, List<String>> payoffs) {}

	/** The payoff of the many shapes that parse their {@code sub} group. */
	private static List<String> subPayoff(Matcher m) {
		return List.of(m.group("sub").trim());
	}

	/**
	 * What {@link #readSelfSacrificePayoff} hands to {@link ActionResolver#parse}: the whole payoff,
	 * or only the sentences after an arrival sentence it reads itself.
	 */
	private static List<String> selfSacrificePayoffs(Matcher m) {
		String sub = m.group("sub").trim();
		String[] parts = sub.split("(?<=[.!])\\s+(?=[A-Z])", 2);
		if (!SACRIFICE_PAYOFF_ON_ARRIVAL.matcher(parts[0].trim()).matches()) return List.of(sub);
		return parts.length > 1 ? List.of(parts[1].trim()) : List.of();
	}

	/**
	 * The shapes {@code executeAutoAbilityImpl} resolves itself instead of pushing onto the Stack —
	 * the ones that have to charge a cost, take a choice or read a revealed hand before their
	 * sub-effect can be parsed at all.
	 *
	 * <p>Ordering is load-bearing in the same way the resolver's chains are: every matcher here uses
	 * {@code find()}, so a broader shape placed ahead of a narrower one claims its text. One table
	 * serves both the runtime ({@link #dispatchInlineAutoAbility}) and the partial-parse report
	 * ({@link #inlineShapeOf}), so the two cannot disagree about which texts this layer takes.
	 */
	private static final List<InlineShape> INLINE_SHAPES = List.of(
		// "remove N [Name] Counter(s) from [CardName]. When you do so, [effect]"
		new InlineShape("RemoveCounterWhenDoSo", FA_REMOVE_COUNTER_WHEN_DO_SO,
				AutoAbilityTriggers::executeCounterRemovalWhenDoSoAutoAbility,
				AutoAbilityTriggers::subPayoff),
		// "pay 《X/N》. When you do so, [effect]" — requires a payment dialog before resolving.
		new InlineShape("PayWhenDoSo", FA_PAY_WHEN_DO_SO,
				AutoAbilityTriggers::executePayWhenDoSoAutoAbility,
				m -> List.of(withoutXPaymentSource(m.group(2).trim()).replaceAll("[.!,]+$", ""))),
		// "pay 《…》 and discard 1 <type>. When you do so, [effect]" — the discard joins the payoff,
		// behind a check that the payer holds one, so the CP is never spent on a discard that
		// cannot happen.
		new InlineShape("PayAndDiscardWhenDoSo", FA_PAY_AND_DISCARD_WHEN_DO_SO,
				AutoAbilityTriggers::executePayAndDiscardWhenDoSoAutoAbility,
				m -> List.of(m.group(3).trim().replaceAll("[.!,]+$", ""))),
		// "pay 《…》 or 《C》《C》. When you do so, [effect]" — CP or Crystals, the payer's choice
		new InlineShape("PayOrCrystalsWhenDoSo", FA_PAY_OR_CRYSTALS_WHEN_DO_SO,
				AutoAbilityTriggers::executePayOrCrystalsWhenDoSoAutoAbility,
				m -> List.of(m.group(3).trim().replaceAll("[.!,]+$", ""))),
		// "remove N [type] [without 《Keyword》] you control from the game. When you do so, [effect]"
		new InlineShape("RemoveFieldWhenDoSo", FA_REMOVE_FIELD_WHEN_DO_SO,
				AutoAbilityTriggers::executeRemoveFieldWhenDoSoAutoAbility,
				AutoAbilityTriggers::subPayoff),
		// "put N [Job/CardName/type] you control into the Break Zone. When you do so, [effect]"
		new InlineShape("PutIntoBzWhenDoSo", FA_PUT_INTO_BZ_WHEN_DO_SO,
				AutoAbilityTriggers::executePutIntoBzWhenDoSoAutoAbility,
				AutoAbilityTriggers::subPayoff),
		// "dull [CardName] if it is active. If/When you do so, [effect]" (self-dull)
		new InlineShape("DullSelfIfDoSo", FA_DULL_SELF_IF_DO_SO,
				AutoAbilityTriggers::executeDullSelfIfDoSoAutoAbility,
				AutoAbilityTriggers::subPayoff),
		// "put [CardName] into the Break Zone. If/When you do so, [effect]" (self-break)
		new InlineShape("PutSelfIntoBzIfDoSo", FA_PUT_SELF_INTO_BZ_IF_DO_SO,
				AutoAbilityTriggers::executePutSelfIntoBzIfDoSoAutoAbility,
				AutoAbilityTriggers::selfSacrificePayoffs),
		// "reveal any number of Summons from your hand. When you reveal no Summons, [effect0]. When you reveal N or more Summons, [effectN]."
		new InlineShape("RevealSummonsConditional", FA_REVEAL_SUMMONS_CONDITIONAL,
				AutoAbilityTriggers::executeRevealSummonsConditionalAutoAbility,
				m -> List.of(m.group("effect0").trim(), m.group("effectN").trim())),
		// "reveal any number of Summons from your hand. When you do so, [effect on up to the same number of Characters]."
		new InlineShape("RevealSummonsSameNumber", FA_REVEAL_SUMMONS_SAME_NUMBER,
				AutoAbilityTriggers::executeRevealSummonsSameNumberAutoAbility,
				m -> List.of(withRevealedCount(m.group("effect").trim(), 2))),
		// "select the following actions from top to bottom up to the same number of Elements other than X as the cost you paid to cast [CardName]."
		new InlineShape(DYNAMIC_ELEMENTS_MENU, FA_SELECT_FOLLOWING_ACTIONS_DYNAMIC_ELEMENTS,
				AutoAbilityTriggers::executeSelectFollowingActionsDynamicElements,
				m -> ActionResolver.selectFollowingOptions(m.group("actions"))),
		// "if [cast count | control count], you may put/pay …" — gate, then the rest re-dispatched
		new InlineShape("ConditionGateMay", FA_CONDITION_GATE_MAY,
				AutoAbilityTriggers::executeConditionGateMayAutoAbility,
				m -> {
					InlineClaim inner = inlineClaimOf(m.group("rest").trim());
					return inner == null ? List.of() : inner.payoffs();
				}));

	/**
	 * What {@link #INLINE_SHAPES} does with one auto-ability's text, for the partial-parse report:
	 * the shape that claims it, the payoff text(s) its handler parses ({@code null} when the handler
	 * does not use {@link ActionResolver#parse}), and the text either side of the shape's
	 * {@code find()} match, which no handler reads.
	 */
	record InlineClaim(String shape, List<String> payoffs, String before, String after) {}

	/**
	 * Whether a payoff {@link #inlineClaimOf} reported is one its handler can read, asked the way
	 * the handler asks. The pay shapes resolve through {@link #applyPayWhenDoSoEffect}, which knows X
	 * (one unit here, as the AI buys) and falls back to {@link ActionResolver#parsePayGatedFollowup}.
	 */
	/**
	 * 20-102L Mira's payoff as her handler resolves it. "break that Forward" is Breaktouch's
	 * wording, which the resolver keeps off the triggered-target form on purpose; here it means the
	 * Forward whose arrival fired the trigger, so it is handed over in the "that Character" form that
	 * reads it that way (5-130R Tonberry).
	 */
	static String payAndDiscardPayoff(String payoff) {
		return payoff.trim().replaceAll("(?i)\\bbreak\\s+that\\s+Forward\\b", "break that Character");
	}

	/**
	 * Triggers whose dispatcher matches the effect itself instead of calling {@link #executeAutoAbility},
	 * so no inline shape runs for them: 5-090R Hill Gigas and 15-028H Gogo. The partial-parse report
	 * reads this to leave them out of the shapes it credits.
	 */
	static final Set<String> OWN_DISPATCHER_TRIGGERS =
			Set.of("opponent character uses action ability", "own character uses action ability");

	static boolean inlinePayoffReadable(String shape, String payoff, CardData source) {
		if (shape.endsWith("PayAndDiscardWhenDoSo"))
			return ActionResolver.parsePayGatedFollowup(payAndDiscardPayoff(payoff), source, 1) != null
					|| ActionResolver.parse(payAndDiscardPayoff(payoff), source) != null;
		if (shape.endsWith("PayWhenDoSo") || shape.endsWith("PayOrCrystalsWhenDoSo"))
			return ActionResolver.isGainCrystalPerX(payoff)
					|| ActionResolver.parsePayGatedFollowup(payoff, source, 1) != null;
		return ActionResolver.parse(payoff, source) != null;
	}

	/** The {@link InlineClaim} for {@code effectText}, or {@code null} when no shape takes it. */
	static InlineClaim inlineClaimOf(String effectText) {
		for (InlineShape s : INLINE_SHAPES) {
			Matcher m = s.pattern().matcher(effectText);
			if (!m.find()) continue;
			String before = effectText.substring(0, m.start());
			String after  = effectText.substring(m.end());
			// The gate re-dispatches its rest, so what lies outside the inner match is outside too.
			if (s.name().equals("ConditionGateMay")) {
				InlineClaim inner = inlineClaimOf(m.group("rest").trim());
				if (inner != null)
					return new InlineClaim(s.name() + ">" + inner.shape(), inner.payoffs(),
							before + inner.before(), inner.after() + after);
			}
			return new InlineClaim(s.name(), s.payoffs().apply(m), before, after);
		}
		return null;
	}

	/**
	 * The name of the inline shape that claims {@code effectText}, or {@code null} when it goes to
	 * the Stack and {@link ActionResolver#parse}. For the partial-parse report: an auto-ability this
	 * layer takes charges its own cost before parsing the rest, so a cost sentence the resolver never
	 * reads is not a dropped one.
	 */
	static String inlineShapeOf(String effectText) {
		for (InlineShape s : INLINE_SHAPES)
			if (s.pattern().matcher(effectText).find()) return s.name();
		return null;
	}

	/**
	 * The inline shapes that still resolve as they trigger instead of going on the Stack: a "chosen
	 * by your opponent's …" trigger, which has to resolve inside the selection that fired it — see
	 * the matching branch in {@link #executeAutoAbilityImpl}.
	 */
	private boolean resolvesInlineAtTrigger(AutoAbility fa) {
		return fa.trigger().startsWith("chosen by opponent's")
				|| (resolvingChosenBySelection && CHOSEN_BY_COMPOUND_TRIGGERS.contains(fa.trigger()));
	}

	/**
	 * The compound triggers that join a combat event to a chosen-by one — Ifrit (XVI) 26-003R's
	 * "is blocked or chosen" and 11-015L Braska's Final Aeon's "attacks or is chosen". They resolve
	 * inline only when the selection fired them; fired by combat they go on the Stack.
	 */
	private static final Set<String> CHOSEN_BY_COMPOUND_TRIGGERS = Set.of(
			"is blocked or chosen by opponent's ability",
			"attacks or chosen by opponent's summon or ability");

	/**
	 * Resolves a Stack entry whose ability takes one of the {@link #INLINE_SHAPES} through that
	 * shape's executor, which makes the payment and runs the payoff it buys — the same executor that
	 * used to run as the ability triggered. {@code false} when {@code effectText} (the entry's text,
	 * extra-cost branch applied) takes no such shape, and the caller resolves it through
	 * {@link ActionResolver#parse}.
	 *
	 * <p>Not through {@code parse()}: for 30 of the pay shapes it reads the payoff out of the middle
	 * of "pay 《…》. When you do so, …" and drops the payment, which would make them free.
	 */
	boolean resolveInlineShapeOnStack(StackEntry entry, String effectText) {
		if (inlineShapeOf(effectText) == null) return false;
		AutoAbility ab = entry.autoAbility();
		// Fusoya's actions were declared as the ability went on the Stack, and their targets chosen.
		List<String> declared = mw.declaredSelectActions.get(entry);
		if (declared != null) {
			mw.logEntry("[AutoAbility] Resolving \"" + entry.source().name() + "\": " + effectText);
			GameContext ctx = mw.buildGameContext(entry.isP1());
			mw.preloadForResolution(entry, ctx);
			withAbilitySource(entry.source(), entry.isP1(), effectText, () -> {
				ActionResolverChoose.resolveOptions(declared, entry.source(), entry.isP1(), true, ctx);
				return true;
			});
			return true;
		}
		AutoAbility resolved = effectText.equals(ab.effectText()) ? ab : ab.withEffectText(effectText);
		// The entry carries the side the effect runs for; the controller is the other side only for
		// an "opponent may" ability.
		boolean controllerIsP1 = ab.opponentMay() ? !entry.isP1() : entry.isP1();
		mw.logEntry("[AutoAbility] Resolving \"" + entry.source().name() + "\": " + effectText);
		withAbilitySource(entry.source(), entry.isP1(), effectText,
				() -> dispatchInlineAutoAbility(resolved, entry.source(), controllerIsP1, entry.isP1()));
		return true;
	}

	/**
	 * How many abilities are resolving as they trigger rather than off the Stack
	 * ({@link #resolvesInlineAtTrigger}, and the "chosen by opponent's" branch of
	 * {@link #executeAutoAbilityImpl}). A "When you do so" payoff inside one of them runs at once.
	 */
	private int resolvingAtTrigger = 0;

	/** Runs {@code body} counted in {@link #resolvingAtTrigger}. */
	private boolean atTrigger(BooleanSupplier body) {
		resolvingAtTrigger++;
		try { return body.getAsBoolean(); } finally { resolvingAtTrigger--; }
	}

	/**
	 * Puts the payoff of "X. When you do so, Y" on the Stack as the delayed auto ability it is, now
	 * that X is done — see {@link GameContext#triggerWhenYouDoSo}. The controller is
	 * {@code controllerIsP1}, and {@code effectIsP1} is the side the payoff runs for, which differs
	 * only for an "opponent may" ability. It chooses its targets now, as any auto ability does going
	 * on the Stack, and {@code payoff} resolves it ({@link MainWindow#whenYouDoSoPayoffs}).
	 *
	 * <p>{@code carried} are targets the parent settled for the payoff, which it takes instead of
	 * choosing: "break that Character" in Mira 20-102L's payoff is the Forward whose arrival set
	 * her off, preloaded by the parent. {@code null} when there are none. The card whose event
	 * fired the parent rides on the entry too, as it does on any triggered entry.
	 *
	 * @param payoff resolves the payoff; in the {@link #resolvingAtTrigger} case it is given the
	 *               context {@code carried} came from, so those targets are still standing
	 */
	void triggerWhenYouDoSo(CardData source, boolean controllerIsP1, boolean effectIsP1, String payoffText,
			int xValue, List<ForwardTarget> carried, Consumer<GameContext> payoff) {
		if (carried != null && carried.isEmpty()) carried = null;
		if (resolvingAtTrigger > 0) {
			mw.logEntry("[AutoAbility] " + source.name() + " — when you do so: " + payoffText);
			GameContext now = mw.buildGameContext(effectIsP1);
			if (carried != null) now.preloadTargets(carried);
			payoff.accept(now);
			return;
		}
		mw.logEntry("[AutoAbility] " + source.name() + " — when you do so: " + payoffText + " — pushed to stack");
		// Taken first, so a "when this is chosen" trigger the selection fires lands above this entry.
		int depth = mw.gameState.stackSize();
		GameContext selectCtx = mw.buildGameContext(effectIsP1);
		ActionResolver.StackChoices choices = carried != null
				? new ActionResolver.StackChoices(null, carried, payoffText)
				: mw.withAbilityFocus(source, payoffText, () -> mw.whileChoosingForStack(source, effectIsP1, false, false,
						() -> ActionResolver.chooseForStack(payoffText, source, xValue, selectCtx)));
		List<ForwardTarget> preTargets = carried != null ? carried
				: targetsJustChosen(choices, source, selectCtx);
		StackEntry entry = new StackEntry(source, null, AutoAbility.whenYouDoSo(payoffText), effectIsP1, xValue,
				false, preTargets, false, false, 0, 0, mw.triggeringBrokenCard, mw.triggeringEnteredCard)
				.withCastSummonCost(mw.lastCastSummonCost);
		mw.gameState.insertStack(depth, entry);
		PriceRecord paid = PriceRecord.capture(mw);
		mw.whenYouDoSoPayoffs.put(entry, ctx -> {
			PriceRecord since = PriceRecord.capture(mw);
			paid.restore(mw);
			try { payoff.accept(ctx); } finally { since.restore(mw); }
		});
		mw.recordStackChoices(entry, choices);
		if (carried == null) mw.settleChoiceFallout(entry);
		mw.cancelFirstOppForwardAuto(entry);
		withBatch(() -> collectEventTriggers("opponent auto-ability put on stack", !controllerIsP1));
		mw.showStackWindowIfNeeded();
	}

	/**
	 * What a price just settled that a payoff reads back by name: "the discarded card" (17-098R
	 * Cissnei, 18-057C Kolka, 20-122R Leslie), "the removed Forward" (14-072R Hojo) and "the cards
	 * put into the Break Zone" (18-009H Tidus). Taken as a
	 * {@link #triggerWhenYouDoSo} payoff goes on the Stack, and stood back up while it resolves,
	 * because a response in between discards or removes over the same fields.
	 */
	private record PriceRecord(int discardedPower, String discardedName, CardData discarded,
			CardData discardedAsCost, int removedCost, int removedPower, List<CardData> milled) {
		static PriceRecord capture(MainWindow mw) {
			return new PriceRecord(mw.lastDiscardedForwardPower, mw.lastDiscardedCardName, mw.lastDiscardedCard,
					mw.lastDiscardedCostCard, mw.lastRemovedFromGameCardCost, mw.lastRemovedFromGameCardPower,
					mw.lastMilledCards);
		}

		void restore(MainWindow mw) {
			mw.lastDiscardedForwardPower    = discardedPower;
			mw.lastDiscardedCardName        = discardedName;
			mw.lastDiscardedCard            = discarded;
			mw.lastDiscardedCostCard        = discardedAsCost;
			mw.lastRemovedFromGameCardCost  = removedCost;
			mw.lastRemovedFromGameCardPower = removedPower;
			mw.lastMilledCards              = milled;
		}
	}

	/**
	 * Whether the payoff starting at {@code at} in {@code text} follows "When you do so", making it
	 * a delayed auto ability of its own, rather than "If you do so", which keeps it part of the
	 * same effect.
	 */
	static boolean followsWhenYouDoSo(String text, int at) {
		return WHEN_YOU_DO_SO_BEFORE_PAYOFF.matcher(text.substring(0, at)).find();
	}

	private static final Pattern WHEN_YOU_DO_SO_BEFORE_PAYOFF =
			Pattern.compile("(?i)\\bWhen\\s+you\\s+do\\s+so[,.]?\\s*$");

	/**
	 * Runs an {@link #INLINE_SHAPES} executor's payoff once its price is paid: on the Stack as its
	 * own ability when it follows "When you do so" ({@link #triggerWhenYouDoSo}), at once when it
	 * follows "If you do so".
	 */
	private void runPayoff(boolean whenYouDoSo, CardData source, boolean isP1, boolean effectIsP1,
			String payoffText, int xValue, Consumer<GameContext> payoff) {
		if (whenYouDoSo) {
			triggerWhenYouDoSo(source, isP1, effectIsP1, payoffText, xValue, null, payoff);
			return;
		}
		mw.logEntry("[AutoAbility] " + source.name() + " — if you do so: " + payoffText);
		payoff.accept(mw.buildGameContext(effectIsP1));
	}

	/** Resolves {@code fa} through the first {@link #INLINE_SHAPES} entry that claims it. */
	private boolean dispatchInlineAutoAbility(AutoAbility fa, CardData source, boolean isP1,
			boolean effectIsP1) {
		for (InlineShape s : INLINE_SHAPES) {
			Matcher m = s.pattern().matcher(fa.effectText());
			if (m.find()) {
				s.handler().run(this, fa, source, isP1, effectIsP1, m);
				return true;
			}
		}
		return false;
	}

	/**
	 * Runs {@code body} with {@code source} standing as the source of an ability of {@code isP1}'s,
	 * restoring whatever was there before. Every effect that asks "who is dealing this?" reads
	 * {@link MainWindow#currentAbilitySource} — the self outgoing boosts and doublers in
	 * {@link DamageResolver}, the damage credit the "damaged by [X]" printings need, and the card
	 * name the logs and dialogs label an effect with — so an ability that resolves without it
	 * silently loses all of them. Saved and restored rather than cleared, because these resolutions
	 * nest.
	 *
	 * <p>The ability is also put in focus ({@link MainWindow#withAbilityFocus}) under
	 * {@code effectText}, so a choice it stops for shows the card glowing and says what it is for.
	 */
	private boolean withAbilitySource(CardData source, boolean isP1, String effectText, BooleanSupplier body) {
		boolean  prevIsSummon = mw.currentResolutionIsSummon;
		CardData prevSource   = mw.currentAbilitySource;
		boolean  prevSourceP1 = mw.currentAbilitySourceIsP1;
		boolean  prevSpecial  = mw.currentAbilityIsSpecial;
		mw.currentResolutionIsSummon = false;
		mw.currentAbilitySource      = source;
		mw.currentAbilitySourceIsP1  = isP1;
		mw.currentAbilityIsSpecial   = false;
		int prevSerial = mw.resolutionSerial;
		mw.resolutionSerial = mw.nextResolutionSerial();
		try {
			return mw.withAbilityFocus(source, effectText, body::getAsBoolean);
		} finally {
			mw.currentResolutionIsSummon = prevIsSummon;
			mw.currentAbilitySource      = prevSource;
			mw.currentAbilitySourceIsP1  = prevSourceP1;
			mw.currentAbilityIsSpecial   = prevSpecial;
			mw.resolutionSerial          = prevSerial;
		}
	}

	/**
	 * How much {@code isP1} has of what {@code m}, a {@link #FA_CONDITION_GATE_MAY} match, counts:
	 * cards cast this turn, or Characters on the field of the types it names.
	 */
	private int conditionGateCount(Matcher m, boolean isP1) {
		if (m.group("castmin") != null) return mw.turn(isP1).cardsCastThisTurn;
		String types = m.group("ctrltypes").toLowerCase(Locale.ROOT);
		boolean any = types.contains("character");
		return mw.slotsOfType(isP1, any || types.contains("forward"), any || types.contains("backup"),
				any || types.contains("monster")).size();
	}

	/** Whether {@code count} ({@link #conditionGateCount}) is within the bounds {@code m} prints. */
	private static boolean conditionGateHolds(Matcher m, int count) {
		if (m.group("castmin") == null) return count >= Integer.parseInt(m.group("ctrlmin"));
		return count >= Integer.parseInt(m.group("castmin"))
				&& (m.group("castmax") == null || count <= Integer.parseInt(m.group("castmax")));
	}

	/**
	 * 15-061H Lehko Habhoka and 22-122L Tidus. The gate is settled here; past it, the rest is an
	 * optional cost this table already pays ("put Lehko Habhoka into the Break Zone. If you do so,
	 * …", "pay 《Water》《Water》《Water》. When you do so, …"), so it is handed back to the table
	 * rather than resolved here. A remainder the table does not claim is left unread rather than
	 * run without its cost.
	 */
	private void executeConditionGateMayAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		int count = conditionGateCount(m, isP1);
		if (!conditionGateHolds(m, count)) {
			mw.logEntry("[AutoAbility] " + source.name() + " — " + (m.group("castmin") != null
					? count + " card(s) cast this turn" : "controls " + count + " " + m.group("ctrltypes"))
					+ "; condition not met");
			return;
		}
		AutoAbility rest = fa.withOptionalEffectText(m.group("rest").trim());
		if (!dispatchInlineAutoAbility(rest, source, isP1, effectIsP1))
			mw.logEntry("[AutoAbility] Unrecognized effect after condition: " + rest.effectText());
	}

	private void executeCounterRemovalWhenDoSoAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		int    n           = Integer.parseInt(m.group("n"));
		String counterName = m.group("counterName").trim();
		String subEffect   = m.group("sub").trim();

		// Require enough counters to be present; skip silently if not.
		if (mw.gameState.getCounters(source, counterName) < n) {
			mw.logEntry("[AutoAbility] " + source.name() + " — not enough " + counterName
					+ " Counters (need " + n + ", have " + mw.gameState.getCounters(source, counterName) + ")");
			return;
		}

		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
				() -> aiAccepts("optional ability"))) {
			mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
			return;
		}

		// Remove the counter(s)
		int removed = mw.gameState.removeCounters(source, counterName, n);
		mw.logEntry("[AutoAbility] " + source.name() + " — removed " + removed + " " + counterName
				+ " Counter(s)  [remaining: " + mw.gameState.getCounters(source, counterName) + "]");

		// Execute the sub-effect
		Consumer<GameContext> effect = ActionResolver.parse(subEffect, source);
		if (effect == null) {
			mw.logEntry("[AutoAbility] Unrecognized counter-removal sub-effect: " + subEffect);
			return;
		}
		runPayoff(followsWhenYouDoSo(fa.effectText(), m.start("sub")), source, isP1, effectIsP1, subEffect, 0, effect);
	}

	private void executeRemoveFieldWhenDoSoAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		int     count          = Integer.parseInt(m.group("count"));
		String  targetsRaw     = m.group("targets").toLowerCase(java.util.Locale.ROOT);
		String  rawExcludeKw   = m.group("excludekw");
		boolean withoutMulticard = "Multicard".equalsIgnoreCase(rawExcludeKw != null ? rawExcludeKw.trim() : null);
		String  control        = m.group("control").toLowerCase(java.util.Locale.ROOT);
		boolean opponentOnly   = !control.contains("you control");
		boolean selfOnly       = !opponentOnly;
		boolean inclForwards   = targetsRaw.contains("forward") || targetsRaw.contains("character");
		boolean inclBackups    = targetsRaw.contains("backup")  || targetsRaw.contains("character");
		boolean inclMonsters   = targetsRaw.contains("monster") || targetsRaw.contains("character");
		String  subEffect      = m.group("sub").trim();

		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
				() -> aiAccepts("optional ability"))) {
			mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
			return;
		}

		// Select the card(s) to remove from the field — a price, when they are the controller's own,
		// which the AI pays with its cheapest (without the hint it picked one at random).
		GameContext ctx = mw.buildGameContext(effectIsP1);
		if (selfOnly) ctx.setAiOwnPick(GameContext.AiOwnPick.SPEND, source);
		String element = m.group("element");
		String except  = m.group("except") != null ? m.group("except").trim() : null;
		java.util.List<ForwardTarget> targets = ctx.selectCharacters(count, false,
				opponentOnly, selfOnly, null, element, -1, null, -1, null,
				inclForwards, inclBackups, inclMonsters, null, null, null, except, false, null, withoutMulticard);
		if (targets.isEmpty()) {
			mw.logEntry("[AutoAbility] " + source.name() + " — no valid target for field removal");
			return;
		}

		// Rebuild ctx after selectCharacters in case field indices shifted; remove targets
		GameContext ctx2 = mw.buildGameContext(effectIsP1);
		targets.forEach(t -> ctx2.removeTargetFromGame(t));

		// Parse and execute the sub-effect ("Its auto-ability will not trigger." is handled inside tryParsePlayFromHand)
		Consumer<GameContext> effect = ActionResolver.parse(subEffect, source);
		if (effect == null) {
			mw.logEntry("[AutoAbility] Unrecognized sub-effect: " + subEffect);
			return;
		}
		runPayoff(followsWhenYouDoSo(fa.effectText(), m.start("sub")), source, isP1, effectIsP1, subEffect, 0, effect);
	}

	private void executePutIntoBzWhenDoSoAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		int    count         = Integer.parseInt(m.group("count"));
		String jobRaw        = m.group("job");
		String cardNameRaw   = m.group("cardname");
		String typeRaw       = m.group("type");
		String elementRaw    = m.group("element");
		String subEffect     = m.group("sub").trim();

		String jobFilter      = jobRaw      != null ? jobRaw.trim()      : null;
		String cardNameFilter = cardNameRaw != null ? cardNameRaw.trim() : null;
		String elementFilter  = elementRaw  != null ? elementRaw.trim()  : null;
		boolean inclForwards, inclBackups, inclMonsters;
		if (jobFilter != null || cardNameFilter != null) {
			inclForwards = inclBackups = inclMonsters = true;
		} else if (typeRaw != null) {
			String tl = typeRaw.toLowerCase(java.util.Locale.ROOT);
			inclForwards = tl.contains("forward") || tl.contains("character");
			inclBackups  = tl.contains("backup")  || tl.contains("character");
			inclMonsters = tl.contains("monster") || tl.contains("character");
		} else {
			inclForwards = inclBackups = inclMonsters = true;
		}

		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
				() -> aiAccepts("optional ability"))) {
			mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
			return;
		}

		// Select the card(s) to put into the Break Zone: the price, which the AI pays with its
		// cheapest (without the hint it picked one at random).
		GameContext ctx = mw.buildGameContext(effectIsP1);
		ctx.setAiOwnPick(GameContext.AiOwnPick.SPEND, source);
		java.util.List<ForwardTarget> targets = ctx.selectCharacters(count, false,
				false, true, null, elementFilter, -1, null, -1, null,
				inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, null, null, false, null, false);
		if (targets.isEmpty()) {
			mw.logEntry("[AutoAbility] " + source.name() + " — no eligible target to put into Break Zone, sub-effect skipped");
			return;
		}

		// Rebuild ctx after selectCharacters in case field indices shifted; break the targets
		GameContext ctx2 = mw.buildGameContext(effectIsP1);
		targets.forEach(t -> ctx2.forceTargetToBreakZone(t));

		// Parse and execute the sub-effect
		Consumer<GameContext> effect = ActionResolver.parse(subEffect, source);
		if (effect == null) {
			mw.logEntry("[AutoAbility] Unrecognized sub-effect: " + subEffect);
			return;
		}
		runPayoff(followsWhenYouDoSo(fa.effectText(), m.start("sub")), source, isP1, effectIsP1, subEffect, 0, effect);
	}

	private void executePutSelfIntoBzIfDoSoAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		String cardName  = m.group("cardname").trim();
		String subEffect = m.group("sub").trim();

		if (!CardFilters.meetsCardNameFilter(source, cardName)) {
			mw.logEntry("[AutoAbility] " + source.name() + " — self-break: '" + cardName + "' does not match source, skipping");
			return;
		}

		// Read before anything is paid: a payoff nothing reads leaves the card where it is rather
		// than breaking it for no effect (5-008R Grenade and 5-106R Black Knight, which are not
		// optional, used to do exactly that on every trigger).
		Consumer<GameContext> effect = readSelfSacrificePayoff(subEffect, source);
		if (effect == null) {
			mw.logEntry("[AutoAbility] " + source.name() + " — unrecognized sub-effect, not paying for it: " + subEffect);
			return;
		}

		// Only a printed "you may put …" is declinable, which the parser has already lifted into
		// youMay/opponentMay. "If you do so" is not the choice it looks like: it gates the
		// sub-effect on a step that has just happened unconditionally, and reading it as an offer
		// let the player refuse Clione 4-125C's own cost and keep it on the field — declining the
		// downside of a card whose upside is the cancel. Nine printings in this family are
		// mandatory (Clione, Grenade 5-008R, Buccaboo 5-046R, Leyak 5-071R, Black Knight 5-106R,
		// Tonberry 5-130R among them); the other thirty-one do say "you may".
		//
		// Gated exactly as the sibling executePutIntoBzWhenDoSoAutoAbility gates it, which had this
		// right already — the two differ only in whether the card put into the Break Zone is the
		// source itself or one it selects.
		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + fa.effectText(),
				"Put into Break Zone", "Decline", () -> {
					String why = selfBreakBuysTooLittle(subEffect, source);
					return why == null ? aiAccepts("self-break for " + source.name()) : aiDeclines("self-break for " + source.name(), why);
				})) {
			mw.logEntry("[AutoAbility] " + source.name() + " — self-break declined");
			return;
		}

		// Break the source where it actually stands (no selection dialog needed — the text names it).
		//
		// All three rows are searched, not the Monsters alone. The family is mostly Backups (Bard
		// 12-028C, Summoner 12-031C, Red Mage 12-073C, Lilty 16-018C, Selkie 16-052C, Gladiator
		// 16-071C, Yuke 16-101C, Clavat 16-110C, Larsa 26-058H, Jack Garland 28-010R, Arciela
		// 28-058R) and Forwards (Tama 18-059R, Seifer 22-079L, Bhunivelze 24-033L, Cid Raines
		// 26-031H); a Monster-only lookup left every one of them logging "no longer on field" and
		// silently dropping the sub-effect it had just paid for.
		//
		// Matched by identity, which is what a card naming itself means and what findFieldSlot
		// already does. No corpus case distinguishes it from the name scan it replaces — the
		// same-name rule breaks the older copy on placement, so one side never holds two — but the
		// identity check is the one that stays right if that ever stops holding.
		ForwardTarget slot = mw.findFieldSlot(source, isP1);
		if (slot == null) {
			mw.logEntry("[AutoAbility] " + source.name() + " — no longer on field, sub-effect skipped");
			return;
		}
		mw.buildGameContext(isP1).forceTargetToBreakZone(slot);

		runPayoff(followsWhenYouDoSo(fa.effectText(), m.start("sub")), source, isP1, effectIsP1, subEffect, 0, effect);
	}

	/**
	 * Why putting {@code source} into the Break Zone is not worth {@code payoff} to the AI, or {@code null}: the card it would
	 * take back to hand (26-058H Larsa) or break as it arrives (28-010R Jack Garland) is worth less than {@code source} is on
	 * the field. Whether its damage breaks that card at all is {@link #sacrificedDamageFinishes}'s question.
	 */
	private String selfBreakBuysTooLittle(String payoff, CardData source) {
		int worth = mw.cpuSeat().worthOnField(source);
		if (TAKES_IT_BACK.matcher(payoff.trim()).matches()) {
			CardData left = mw.triggeringBrokenCard;
			return left != null && left.cost() < worth ? source.name() + " is worth more than " + left.name() : null;
		}
		Matcher em = SACRIFICE_PAYOFF_ON_ARRIVAL.matcher(payoff.trim().split("(?<=[.!])\\s+(?=[A-Z])", 2)[0].trim());
		CardData arrived = mw.triggeringEnteredCard;
		if (!em.matches() || arrived == null) return null;
		return arrived.cost() < worth ? source.name() + " is worth more than " + arrived.name() : null;
	}

	private static final Pattern TAKES_IT_BACK = Pattern.compile("(?i)^add\\s+it\\s+to\\s+your\\s+hand\\.?$");

	/**
	 * The payoff of "put [Self] into the Break Zone. If/When you do so, [payoff]".
	 *
	 * <p>Every printing whose first payoff sentence says "it" or "that Forward" is a watcher of a
	 * card entering the field — 5-008R Grenade, 5-106R Black Knight, 19-008R Buffasaur, 26-031H Cid
	 * Raines, 28-010R Jack Garland — and the source is already in the Break Zone, so the card meant
	 * is the one that arrived. That sentence is read here, against the arriving card, and never
	 * reaches {@link ActionResolver#parse}, whose chain reads "it" as a card a Choose picked (see
	 * {@link ActionResolverPatterns#TRIGGERED_TARGET_ACTION_BARE}). Any sentences after it parse as
	 * usual and must all be read, so Buffasaur's self-damage cannot run without its 8000.
	 *
	 * <p>{@code null} when any part is unread, or when no arriving card stands behind the trigger.
	 */
	private Consumer<GameContext> readSelfSacrificePayoff(String sub, CardData source) {
		String[] parts = sub.trim().split("(?<=[.!])\\s+(?=[A-Z])", 2);
		Matcher em = SACRIFICE_PAYOFF_ON_ARRIVAL.matcher(parts[0].trim());
		if (!em.matches()) return ActionResolver.parse(sub, source);

		// Set by the enters-field watchers around the dispatch. Absent (a trigger resolved from a
		// batch, or some other event), the payoff is declined rather than guessed at.
		CardData arrived = mw.triggeringEnteredCard;
		if (arrived == null) return null;
		boolean arrivedIsP1 = Boolean.TRUE.equals(mw.gameState.getIdentity().get(arrived));
		if (enteringCardTarget(arrived, arrivedIsP1) == null) return null;
		BiConsumer<GameContext, List<ForwardTarget>> onArrival = ActionResolver.parseTargetAction(arrivalAction(em), 0);
		if (onArrival == null) return null;
		Consumer<GameContext> rest = null;
		if (parts.length > 1) {
			rest = ActionResolver.parse(parts[1].trim(), source);
			if (rest == null) return null;
		}
		Consumer<GameContext> then = rest;
		return ctx -> {
			// Looked up when the payoff runs, after the source has left: it may have shared a row.
			ForwardTarget t = enteringCardTarget(arrived, arrivedIsP1);
			if (t == null) ctx.logEntry(arrived.name() + " is no longer on the field");
			else onArrival.accept(ctx, List.of(t));
			if (then != null) then.accept(ctx);
		};
	}

	/**
	 * The first sentence of a self-sacrifice payoff that acts on the card whose arrival fired the
	 * trigger: "deal it 8000 damage", "break it", "deal that Forward 9000 damage". Group
	 * {@code verb} is the verb, and {@code tail} whatever follows the object.
	 */
	private static final Pattern SACRIFICE_PAYOFF_ON_ARRIVAL = Pattern.compile(
			"(?i)^(?<verb>deal|break)\\s+(?:it|that\\s+(?:Forward|Character))(?<tail>\\s+\\d+\\s+damage)?\\s*[.!]?$");

	private void executeRevealSummonsConditionalAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		String effect0 = m.group("effect0").trim();
		int    minN    = Integer.parseInt(m.group("n"));
		String effectN = m.group("effectN").trim();

		List<CardData> hand = effectIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
		List<CardData> summonsInHand = new ArrayList<>();
		for (CardData c : hand) if (c.isSummon()) summonsInHand.add(c);

		List<CardData> revealed;
		if (summonsInHand.isEmpty()) {
			// Nothing to choose, so nobody is asked: revealing none is the only reveal there is, and
			// both clients read that off the same hand.
			mw.logEntry("[AutoAbility] " + source.name() + " — no Summons in hand, reveals 0");
			revealed = Collections.emptyList();
		} else {
			if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
					"Reveal...", "Decline", () -> true)) {
				mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
				return;
			}
			// CPU logic: reveal 1 if fewer than minN are held, else exactly minN.
			revealed = revealSummons(effectIsP1, hand, summonsInHand,
					() -> mw.showRevealSummonsFromHandDialog(summonsInHand, source.name(), minN),
					() -> new ArrayList<>(summonsInHand.subList(0,
							summonsInHand.size() < minN ? 1 : minN)),
					source);
		}

		int count = revealed.size();
		if (count == 0) {
			mw.logEntry("[AutoAbility] " + source.name() + " — revealed 0 Summons → " + effect0);
			Consumer<GameContext> fn = ActionResolver.parse(effect0, source);
			if (fn != null) triggerWhenYouDoSo(source, isP1, effectIsP1, effect0, 0, null, fn);
			else mw.logEntry("[AutoAbility] Unrecognized zero-reveal effect: " + effect0);
		} else if (count >= minN) {
			mw.logEntry("[AutoAbility] " + source.name() + " — revealed " + count + " Summon(s) → " + effectN);
			Consumer<GameContext> fn = ActionResolver.parse(effectN, source);
			if (fn != null) triggerWhenYouDoSo(source, isP1, effectIsP1, effectN, 0, null, fn);
			else mw.logEntry("[AutoAbility] Unrecognized min-reveal effect: " + effectN);
		} else {
			mw.logEntry("[AutoAbility] " + source.name() + " — revealed " + count + " Summon(s), no additional effect");
		}
	}

	/**
	 * The seat at {@code revealerIsP1} reveals any number of {@code summons} from their own
	 * {@code hand}; returns the cards shown. Crosses as {@link ChoiceKind#REVEAL_HAND} hand indices.
	 *
	 * @param localPick asks the local human, answering with cards out of {@code summons}
	 * @param cpuPick   the AI's reveal, out of {@code summons}
	 */
	private List<CardData> revealSummons(boolean revealerIsP1, List<CardData> hand, List<CardData> summons,
			Supplier<List<CardData>> localPick, Supplier<List<CardData>> cpuPick, CardData source) {
		List<Integer> eligible = new ArrayList<>();
		for (CardData c : summons) eligible.add(MainWindow.identityIndexOf(hand, c));
		List<Integer> shown = mw.decide(PlayerChoice.by(revealerIsP1, ChoiceKind.REVEAL_HAND)
				.prompting("Waiting for your opponent to reveal Summons...")
				.locally(() -> handIndicesOf(hand, localPick.get()))
				.byCpu(() -> handIndicesOf(hand, cpuPick.get()))
				.legalWhen(a -> eligible.containsAll(a) && new HashSet<>(a).size() == a.size(),
						"only Summons in their hand can be revealed here"));
		List<CardData> revealed = new ArrayList<>(shown.size());
		for (int i : shown) revealed.add(hand.get(i));
		mw.noteShownInHand(revealerIsP1, revealed);
		mw.logEntry("[AutoAbility] " + (revealerIsP1 ? "" : "[P2] ") + source.name() + " — reveals "
				+ revealed.size() + " Summon(s)"
				+ (revealed.isEmpty() ? "" : ": " + revealed.stream().map(CardData::name)
						.collect(java.util.stream.Collectors.joining(", "))));
		return revealed;
	}

	/** Where each of {@code cards} sits in {@code hand}, by identity; cards not there are dropped. */
	private static List<Integer> handIndicesOf(List<CardData> hand, List<CardData> cards) {
		List<Integer> out = new ArrayList<>();
		if (cards == null) return out;
		for (CardData c : cards) {
			int i = MainWindow.identityIndexOf(hand, c);
			if (i >= 0 && !out.contains(i)) out.add(i);
		}
		return out;
	}

	/**
	 * Writes the revealed count into the follow-up sentence: "up to the same number of Characters
	 * as the Summons you revealed" becomes "up to 2 Characters", which the resolver already reads.
	 */
	static String withRevealedCount(String effectText, int count) {
		return SAME_NUMBER_AS_REVEALED.matcher(effectText).replaceAll(count + " ${type}");
	}

	/**
	 * 15-037L Terra: reveal any number of Summons from hand, then run a follow-up effect on up to
	 * that many Characters.
	 *
	 * <p>The count is only known once the reveal is done, so the follow-up is written back into its
	 * own sentence — "up to the same number of Characters as the Summons you revealed" becomes
	 * "up to N Characters" — and handed to the resolver, which already reads that shape. Revealing
	 * nothing means "when you do so" never happened, so no follow-up runs at all.
	 */
	private void executeRevealSummonsSameNumberAutoAbility(AutoAbility fa, CardData source,
			boolean isP1, boolean effectIsP1, Matcher m) {
		String effectText = m.group("effect").trim();

		List<CardData> hand = effectIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
		List<CardData> summonsInHand = new ArrayList<>();
		for (CardData c : hand) if (c.isSummon()) summonsInHand.add(c);

		if (summonsInHand.isEmpty()) {
			mw.logEntry("[AutoAbility] " + source.name() + " — no Summons in hand, reveals 0");
			return;
		}
		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
				"Reveal...", "Decline", () -> true)) {
			mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
			return;
		}
		// The AI reveals everything it can: the count is the target count, and a revealed Summon
		// stays in hand, so there is nothing to weigh against taking the maximum.
		List<CardData> revealed = revealSummons(effectIsP1, hand, summonsInHand,
				() -> mw.showRevealSummonsFromHandDialog(summonsInHand, source.name(),
						"Reveal any number — you then get that many targets."),
				() -> new ArrayList<>(summonsInHand),
				source);

		int count = revealed.size();
		if (count == 0) {
			mw.logEntry("[AutoAbility] " + source.name() + " — revealed 0 Summons, no effect");
			return;
		}
		String resolved = withRevealedCount(effectText, count);
		Consumer<GameContext> fn = ActionResolver.parse(resolved, source);
		if (fn == null) {
			mw.logEntry("[AutoAbility] Unrecognized reveal-scaled effect: " + resolved);
			return;
		}
		mw.logEntry("[AutoAbility] " + source.name() + " — revealed " + count + " Summon(s)");
		// The count is written into the payoff's own text, so it goes on the Stack already settled.
		runPayoff(true, source, isP1, effectIsP1, resolved, 0, fn);
	}

	/**
	 * Prices a {@link #FA_PAY_WHEN_DO_SO} cost run as {@code {fixedCp, cpPerUnitOfX}}, or
	 * {@code null} when it holds a token the payment dialog cannot charge (《C》 for a Crystal).
	 *
	 * <p>Every printing but one is a single token, and a lone 《X》 prices at one CP per unit — the
	 * reading the single-token code had. 25-057R Cutter prints 《X》《X》, two CP for each 1 of X.
	 * An element token counts as the one CP it is here; which element is
	 * {@link #payRunElementNeeds}'s to say.
	 */
	static int[] tallyPayRun(String costRun) {
		int fixedCp = 0, cpPerUnitOfX = 0;
		Matcher tok = FA_COST_TOKEN.matcher(costRun);
		while (tok.find()) {
			String costToken = tok.group(1).trim();
			if (costToken.equalsIgnoreCase("X")) { cpPerUnitOfX++; continue; }
			String lower = costToken.toLowerCase(Locale.ROOT);
			if (ELEMENT_NAMES.stream().anyMatch(lower::contains)) { fixedCp++; continue; }
			try { fixedCp += Integer.parseInt(costToken); }
			catch (NumberFormatException e) { return null; }
		}
		return new int[]{ fixedCp, cpPerUnitOfX };
	}

	/**
	 * The Element CP a cost run insists on, e.g. {@code {"Fire": 1}} for 《Fire》, in printed order;
	 * empty when every token is generic or 《X》. The payment has to include these, not merely add
	 * up to {@link #tallyPayRun}'s total.
	 */
	static Map<String, Integer> payRunElementNeeds(String costRun) {
		Map<String, Integer> needs = new LinkedHashMap<>();
		Matcher tok = FA_COST_TOKEN.matcher(costRun);
		while (tok.find()) {
			String costToken = tok.group(1).trim();
			if (ELEMENT_NAMES.contains(costToken.toLowerCase(Locale.ROOT))) needs.merge(costToken, 1, Integer::sum);
		}
		return needs;
	}

	/**
	 * The X that {@code paid} CP buys, given a cost run of {@code fixedCp} plus {@code cpPerUnitOfX}
	 * for each 1 of X. CP left over after the fixed part and the whole units is overpayment and
	 * buys nothing. A run with no 《X》 in it passes the amount straight through, which is what the
	 * sub-effects of the fixed-cost printings are resolved with.
	 */
	static int xBoughtBy(int paid, int fixedCp, int cpPerUnitOfX) {
		if (cpPerUnitOfX == 0) return paid;
		return Math.max(0, paid - fixedCp) / cpPerUnitOfX;
	}

	/**
	 * The Backup slots the AI dulls for an 《X》 that gains a Crystal per unit — 21-004L Cyan — as
	 * many whole units as its spare Backups buy, up to {@code maxCp}; empty when they buy none.
	 * {@code null} for any other payoff, a cost that names an Element, or a payer that is not the
	 * built-in CPU.
	 *
	 * <p>Spare Backups only ({@link ComputerPlayer#spareBackupsForX}), never a card from hand: a
	 * Crystal is worth a Backup with nothing else to pay for this turn, not a card, nor the CP of the
	 * play the CPU would make next. Crystals keep from turn to turn, so a Backup that would stand idle
	 * until the next Active Phase buys them for nothing.
	 */
	private List<Integer> aiCrystalBackupsForX(boolean payerIsP1, String subEffect, int fixedCost, int xPerUnit,
			int maxCp, Map<String, Integer> elementNeeds, Predicate<CardData> cpSource) {
		if (payerIsP1 || xPerUnit == 0 || !elementNeeds.isEmpty() || !ActionResolver.isGainCrystalPerX(subEffect))
			return null;
		if (!(mw.opponent instanceof ComputerPlayer cpu)) return null;
		CardData[] row = mw.playerBackupCards(false);
		List<Integer> spare = new ArrayList<>();
		for (int bi : cpu.spareBackupsForX()) if (cpSource == null || cpSource.test(row[bi])) spare.add(bi);
		int units = xBoughtBy(Math.min(spare.size(), maxCp), fixedCost, xPerUnit);
		return units < 1 ? List.of() : List.copyOf(spare.subList(0, fixedCost + units * xPerUnit));
	}

	/**
	 * A rule on which cards may produce the CP paid for 《X》, as a test of the card producing it —
	 * the Backup dulled or the card discarded. {@code null} when the text states none.
	 * <ul>
	 *   <li>"You can only use Ice CP to pay 《X》." — 17-020R Montblanc;</li>
	 *   <li>"You can only pay 《X》 with CP produced by Job The Twelve Backups and/or discarding Job
	 *       The Twelve cards." — 26-040R Menphina.</li>
	 * </ul>
	 */
	static Predicate<CardData> xPaymentSource(String text) {
		Matcher elem = FA_X_ONLY_ELEMENT_CP.matcher(text);
		if (elem.find()) {
			String e = elem.group("elem");
			return c -> c.containsElement(e);
		}
		Matcher job = FA_X_ONLY_JOB_CP.matcher(text);
		if (job.find() && job.group("job").trim().equalsIgnoreCase(job.group("job2").trim())) {
			String j = job.group("job").trim();
			return c -> c.hasJob(j);
		}
		return null;
	}

	/** {@code text} without the sentence {@link #xPaymentSource} reads, which is enforced at payment. */
	static String withoutXPaymentSource(String text) {
		String t = FA_X_ONLY_ELEMENT_CP.matcher(text).replaceAll("");
		return FA_X_ONLY_JOB_CP.matcher(t).replaceAll("").trim();
	}

	private static final Pattern FA_X_ONLY_ELEMENT_CP = Pattern.compile(
			"(?i)\\s*You\\s+can\\s+only\\s+use\\s+(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)"
			+ "\\s+CP\\s+to\\s+pay\\s+《X》[.!]?");

	private static final Pattern FA_X_ONLY_JOB_CP = Pattern.compile(
			"(?i)\\s*You\\s+can\\s+only\\s+pay\\s+《X》\\s+with\\s+CP\\s+produced\\s+by\\s+Job\\s+(?<job>.+?)"
			+ "\\s+Backups\\s+and/or\\s+discarding\\s+Job\\s+(?<job2>.+?)\\s+cards[.!]?");

	/** The card the AI would play from {@code isP1}'s hand with {@code payoff}, or {@code null} when it plays none. */
	private CardData aiHandPlayOf(String payoff, boolean isP1) {
		for (String part : payoffParts(payoff)) {
			String play = part.replaceFirst("(?i)^you\\s+may\\s+", "");
			if (!PAYOFF_PLAYS_FROM_HAND.matcher(play).find()) continue;
			Function<GameContext, CardData> pick = ActionResolverHand.bestPlayableFromHand(play, 0);
			if (pick != null) return pick.apply(new GameContextImpl(mw, isP1, false));
		}
		return null;
	}

	private void executePayWhenDoSoAutoAbility(AutoAbility fa, CardData source, boolean isP1,
			boolean effectIsP1, Matcher payM) {
		executePayWhenDoSoAutoAbility(fa, source, isP1, effectIsP1, payM, null);
	}

	/**
	 * As above, with {@code heldBack} naming the cards the CP may come from when the payoff still
	 * needs one of the payer's hand cards — 20-102L Mira's Monster, which discarding for CP would
	 * spend before the discard that follows could take it. {@code null} holds nothing back.
	 */
	private void executePayWhenDoSoAutoAbility(AutoAbility fa, CardData source, boolean isP1,
			boolean effectIsP1, Matcher payM, Predicate<CardData> heldBack) {
		String costRun   = payM.group(1).trim();
		Predicate<CardData> xSource = xPaymentSource(payM.group(2));
		String subEffect = withoutXPaymentSource(payM.group(2).trim()).replaceAll("[.!,]+$", "");

		int[] tally = tallyPayRun(costRun);
		if (tally == null) {
			// A token this dialog cannot charge (e.g. 《C》 for crystal) — resolve normally.
			Consumer<GameContext> effect = ActionResolver.parse(fa.effectText(), source);
			if (effect != null) { mw.logEntry("[AutoAbility] " + source.name() + " — " + fa.effectText()); effect.accept(mw.buildGameContext(effectIsP1)); }
			else mw.logEntry("[AutoAbility] Unrecognized effect: " + fa.effectText());
			return;
		}
		final int fixedCost = tally[0];
		final int xPerUnit  = tally[1];
		final boolean isXCost = xPerUnit > 0;
		// The rule covers 《X》 only. Both printings pay nothing else, so the whole payment is X; a
		// run with a fixed part as well would need the two halves sourced apart, which nothing does.
		if (xSource != null && fixedCost > 0) {
			mw.logEntry("[AutoAbility] " + source.name() + " — 《X》 source rule beside a fixed cost is not supported, skipping");
			return;
		}
		Predicate<CardData> cpSource = xSource == null ? heldBack
				: heldBack == null ? xSource : xSource.and(heldBack);

		Matcher maxM = FA_MAX_X.matcher(fa.effectText());
		// "The maximum you can pay for 《X》 is N" bounds X, so the CP ceiling is the fixed part plus
		// N units of it.
		int maxCp = isXCost
				? (maxM.find() ? fixedCost + Integer.parseInt(maxM.group(1)) * xPerUnit : Integer.MAX_VALUE)
				: fixedCost;

		Map<String, Integer> elementNeeds = payRunElementNeeds(costRun);

		// For fixed CP costs, check whether the paying player can actually generate enough CP, of
		// the right Element where the cost names one. effectIsP1 identifies the player who would
		// pay (already accounts for opponentMay). Skip the ability entirely if they cannot.
		if (!isXCost && fixedCost > 0) {
			List<String> tokens = new ArrayList<>();
			elementNeeds.forEach((elem, n) -> tokens.addAll(Collections.nCopies(n, elem)));
			while (tokens.size() < fixedCost) tokens.add("");
			if (!mw.canAffordCpTokens(tokens, fixedCost, effectIsP1)) {
				mw.logEntry("[AutoAbility] " + source.name() + " — cannot afford " + costRun + ", skipping");
				return;
			}
		}

		// Nor is the offer made when all it buys is a choice out of an empty Break Zone. Read off
		// the board both clients share, so both skip it and neither waits on the other's answer.
		if (payoffFindsNothingInBreakZone(subEffect, source, effectIsP1)) {
			mw.logEntry("[AutoAbility] " + source.name() + " — nothing in the Break Zone to choose, skipping");
			return;
		}

		// The AI buys one unit of X, which is what it has always done for a plain 《X》. A payoff that
		// takes a card by a cost measured in X is bought the X that card costs (aiXFor), read
		// against what this payment can draw on (cpSource): one unit of Rinoa's "of cost X or less"
		// reached nothing, and a discard for it then paid 2 for nothing at all. A Crystal per unit
		// is bought with every Backup the AI can spare (aiCrystalBackupsForX).
		Integer xPick = null;
		if (isXCost && (PAYOFF_COST_X.matcher(subEffect).find() || PAYOFF_CHOOSES_X.matcher(subEffect.trim()).find())) {
			int mostCp = aiPlanCp(effectIsP1, Integer.MAX_VALUE, elementNeeds, cpSource, false) instanceof CpPlan all
					? Math.min(all.produced(), maxCp) : 0;
			xPick = aiXFor(subEffect, source, effectIsP1, xBoughtBy(mostCp, fixedCost, xPerUnit));
		}
		boolean nothingInReach = xPick != null && xPick < 0;
		List<Integer> crystalBackups = aiCrystalBackupsForX(effectIsP1, subEffect, fixedCost, xPerUnit, maxCp,
				elementNeeds, cpSource);
		boolean noBackupToSpare = crystalBackups != null && crystalBackups.isEmpty();
		// The AI does not discard for the price the card the payoff plays from its hand (14-079R Aphmau).
		CardData aiPlays = aiHandPlayOf(subEffect, effectIsP1);
		Predicate<CardData> aiSource = aiPlays == null ? cpSource
				: cpSource == null ? c -> c != aiPlays : cpSource.and(c -> c != aiPlays);

		// The payer is asked, then pays. A CPU payer turns down a payoff with nothing to act on
		// (CPUOptional, from nothingToActOn), nothing the 《X》 it can pay reaches, or Crystals it has
		// no Backup to spare for, and otherwise takes the offer.
		String finalSubEffect = subEffect;
		if (!acceptsOptional(fa, isP1, source, source.name() + " — " + optionalPrompt(fa, fa.effectText()),
				() -> nothingInReach ? aiDeclines("optional ability", "nothing the 《X》 it can pay reaches")
						: aiPlays != null && fixedCost > 0
								&& aiPlanCp(effectIsP1, fixedCost, elementNeeds, aiSource, true) == null
								? aiDeclines("optional ability", "paying would spend " + aiPlays.name() + ", the card it plays")
						: noBackupToSpare ? aiDeclines("optional ability", "no Backup to spare for 《X》")
						: aiAccepts("optional ability"))) {
			mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
			return;
		}

		IntUnaryOperator xFromPaid = paid -> xBoughtBy(paid, fixedCost, xPerUnit);
		boolean whenYouDoSo = followsWhenYouDoSo(payM.group(), payM.start(2) - payM.start());
		// ... and pays nothing when it cannot reach the fixed part.
		int aiX = xPick != null && xPick >= 0 ? xPick : 1;
		int aiTarget = isXCost ? fixedCost + aiX * xPerUnit : fixedCost;
		payCpAtResolution(source.name(), fixedCost, maxCp, effectIsP1, 0, elementNeeds, cpSource,
				() -> {
					if (crystalBackups != null) return CpPlan.of(crystalBackups, List.of());
					CpPlan plan = aiPlanCp(effectIsP1, aiTarget, elementNeeds, aiSource, !isXCost);
					if (plan == null || plan.produced() < fixedCost) {
						mw.logEntry("[AutoAbility] " + source.name() + " — [AI] could not pay " + costRun);
						return null;
					}
					return plan;
				},
				paid -> applyPayWhenDoSoEffect(finalSubEffect, source, xFromPaid.applyAsInt(paid), isP1, effectIsP1,
						whenYouDoSo), null);
	}

	/**
	 * 20-102L Mira — see {@link #FA_PAY_AND_DISCARD_WHEN_DO_SO}. Both halves are the price, so the
	 * payer must hold a card to discard before any CP is asked for; the discard then runs as the
	 * first step after payment, and the payoff only when it happened.
	 */
	private void executePayAndDiscardWhenDoSoAutoAbility(AutoAbility fa, CardData source, boolean isP1,
			boolean effectIsP1, Matcher m) {
		String type = m.group(2);
		CardData kept = mw.playerHand(effectIsP1).stream()
				.filter(c -> CardFilters.matchesDiscardType(c, type)).findFirst().orElse(null);
		if (kept == null) {
			mw.logEntry("[AutoAbility] " + source.name() + " — no " + type + " in hand to discard, skipping");
			return;
		}
		String payoff = payAndDiscardPayoff(m.group(3));
		// The discard is half of the price, so it follows the CP as part of the same effect; the
		// payoff after both is the delayed ability.
		String rewritten = "pay " + m.group(1) + ". If you do so, discard 1 " + type
				+ ". When you do so, " + payoff;
		Matcher payM = FA_PAY_WHEN_DO_SO.matcher(rewritten);
		if (!payM.matches()) return;
		// One of the Monsters is held back from the CP payment, so paying cannot spend the card
		// the discard needs. Any others may still be discarded for CP.
		executePayWhenDoSoAutoAbility(fa, source, isP1, effectIsP1, payM, c -> c != kept);
	}

	/**
	 * 25-010H Salamander (III) — see {@link #FA_PAY_OR_CRYSTALS_WHEN_DO_SO}. Offers whichever of
	 * the two prices the payer can meet; the AI spends CP when it can and keeps its Crystals.
	 */
	private void executePayOrCrystalsWhenDoSoAutoAbility(AutoAbility fa, CardData source, boolean isP1,
			boolean effectIsP1, Matcher m) {
		String costRun   = m.group(1).trim();
		int    crystals  = m.group(2).split("》", -1).length - 1;
		String subEffect = m.group(3).trim().replaceAll("[.!,]+$", "");
		int[] tally = tallyPayRun(costRun);
		if (tally == null || tally[1] > 0) {
			mw.logEntry("[AutoAbility] Unrecognized cost run: " + costRun);
			return;
		}
		int fixedCost = tally[0];
		Map<String, Integer> elementNeeds = payRunElementNeeds(costRun);
		List<String> tokens = new ArrayList<>();
		elementNeeds.forEach((elem, n) -> tokens.addAll(Collections.nCopies(n, elem)));
		while (tokens.size() < fixedCost) tokens.add("");
		boolean canCp      = mw.canAffordCpTokens(tokens, fixedCost, effectIsP1);
		int     held       = effectIsP1 ? mw.gameState.getP1Crystals() : mw.gameState.getP2Crystals();
		boolean canCrystal = held >= crystals;
		if (!canCp && !canCrystal) {
			mw.logEntry("[AutoAbility] " + source.name() + " — cannot pay " + costRun + " or " + crystals + " Crystal(s)");
			return;
		}

		// Whoever pays chooses how; effectIsP1 is the payer, "your opponent may" included. Three
		// answers — CP, Crystals, decline — as a position in the options offered, which both
		// clients build from the same board. The AI spends CP when it can and keeps its Crystals.
		List<String> options = new ArrayList<>();
		if (canCp)      options.add("Pay " + costRun);
		if (canCrystal) options.add("Pay " + crystals + " Crystal" + (crystals == 1 ? "" : "s"));
		options.add("Decline");
		int choice = mw.decideOption(effectIsP1, options.size(),
				"Waiting for your opponent to decide how to pay for " + source.name() + "...",
				() -> mw.showEffectOptionDialog(source.name() + " — " + fa.effectText(),
						"Auto Ability", options.toArray()),
				() -> {
					if (subEffect.toLowerCase(Locale.ROOT).contains("forward")
							&& mw.forwardCount(!effectIsP1) == 0) {
						mw.logEntry("[AutoAbility] [AI] declines optional ability — no opponent Forwards to target");
						return options.size() - 1;
					}
					return 0;
				});
		if (choice < 0 || choice == options.size() - 1) {
			mw.logEntry("[AutoAbility] " + source.name() + " — optional effect declined");
			return;
		}

		boolean whenYouDoSo = followsWhenYouDoSo(fa.effectText(), m.start(3));
		if (options.get(choice).contains("Crystal")) {
			mw.playerSpendCrystals(effectIsP1, crystals);
			mw.refreshCrystalDisplays();
			mw.logEntry((effectIsP1 ? "" : "[P2] ") + "Paid " + crystals + " Crystal(s)");
			applyPayWhenDoSoEffect(subEffect, source, 0, isP1, effectIsP1, whenYouDoSo);
		} else {
			payCpAtResolution(source.name(), fixedCost, fixedCost, effectIsP1, 0, elementNeeds, null,
					() -> {
						CpPlan plan = aiPlanCp(effectIsP1, fixedCost, elementNeeds, null, true);
						if (plan == null) mw.logEntry("[AutoAbility] " + source.name() + " — [AI] could not pay " + costRun);
						return plan;
					},
					paid -> applyPayWhenDoSoEffect(subEffect, source, 0, isP1, effectIsP1, whenYouDoSo), null);
		}
	}

	/**
	 * Runs a pay shape's payoff, X now known: on the Stack as its own ability after "When you do so",
	 * at once after "If you do so" ({@link #runPayoff}).
	 */
	private void applyPayWhenDoSoEffect(String subEffect, CardData source, int xValue, boolean isP1,
			boolean effectIsP1, boolean whenYouDoSo) {
		Consumer<GameContext> payoff = payWhenDoSoPayoff(subEffect, source, xValue, effectIsP1);
		if (payoff != null) runPayoff(whenYouDoSo, source, isP1, effectIsP1, subEffect, xValue, payoff);
	}

	/**
	 * What resolves a pay shape's payoff for {@code xValue}, or {@code null}, logged, when nothing
	 * reads it. A payoff naming the card whose arrival fired the trigger holds that card and finds
	 * it as it resolves. Once the payoff is its own Stack entry, the card may have moved in
	 * between, and if it has left the field the payoff does nothing to it (rule 11.8.17.3).
	 */
	private Consumer<GameContext> payWhenDoSoPayoff(String subEffect, CardData source, int xValue,
			boolean effectIsP1) {
		// "Gain 《C》 for each CP paid as X" must be resolved with the known xValue directly —
		// the generic parse chain would see xValue=0 for this pattern and give 0 crystals.
		if (ActionResolver.isGainCrystalPerX(subEffect)) {
			return ctx -> {
				ctx.logEntry("Effect: Gain " + xValue + " Crystal(s) (for each CP paid as X)");
				ctx.gainCrystal(xValue);
			};
		}
		CardData arrived = mw.triggeringEnteredCard;
		Consumer<GameContext> effect = ActionResolver.parse(subEffect, source, xValue);
		// "… break that Forward" — 20-102L Mira: the payoff names the card whose arrival fired the
		// trigger, so it stands as the preloaded target, as for the self-sacrifice shapes.
		if (effect != null && arrived != null && REFERS_TO_ENTERING_CARD.matcher(subEffect).find()) {
			Consumer<GameContext> onArrived = effect;
			return ctx -> {
				// Either side: Mira watches the opponent's field.
				ForwardTarget entered = enteringCardTarget(arrived, true);
				if (entered == null) entered = enteringCardTarget(arrived, false);
				if (entered == null) {
					mw.logEntry("[AutoAbility] " + source.name() + " — entering card no longer on field; skipped");
					return;
				}
				ctx.preloadTargets(List.of(entered));
				onArrived.accept(ctx);
			};
		}
		if (effect != null) return effect;
		// "Until the end of the turn, it gains …" — 13-009H Selphie, whose "it" is the Forward
		// whose arrival fired the trigger. Preloaded here rather than by the caller because this
		// is where the wording is recognised; the cost has already been charged by the time a
		// sub-effect is read, so a grant left unwired would be paid for and dropped.
		Consumer<GameContext> grant = ActionResolver.parsePayGatedFollowup(subEffect, source, xValue);
		if (grant != null) {
			return ctx -> {
				ForwardTarget entered = arrived != null ? enteringCardTarget(arrived, effectIsP1) : null;
				if (entered == null) {
					mw.logEntry("[AutoAbility] " + source.name() + " — entering card no longer on field; skipped");
					return;
				}
				ctx.preloadTargets(List.of(entered));
				grant.accept(ctx);
			};
		}
		// A sub-effect measured in X has nothing to do at X = 0, and declines rather than
		// resolving as an empty one. That is a payment of nothing, not an unread ability.
		if (xValue == 0 && subEffect.matches("(?i).*\\bX\\b.*"))
			mw.logEntry("[AutoAbility] " + source.name() + " — nothing paid for 《X》; no effect");
		else
			mw.logEntry("[AutoAbility] Unrecognized 'when you do so' effect: " + subEffect);
		return null;
	}

	/**
	 * Has the AI pay up to {@code target} CP by dulling active backups then discarding hand cards.
	 * Returns the amount actually paid.
	 */
	int aiPayCp(boolean payerIsP1, int target) {
		if (target <= 0) return 0;
		CpPlan plan = aiPlanCp(payerIsP1, target);
		applyCpPlan(payerIsP1, plan, "[AI] Pay CP: ");
		return Math.min(plan.produced(), target);
	}

	/**
	 * Which Backups a payer dulls and which hand cards they discard to produce CP — a payment
	 * decided but not yet made. {@code crystals} stands for the whole cost paid in Crystals instead,
	 * where a cost offers that.
	 *
	 * <p>Kept apart from the spending because the two happen on different clients' say-so: the
	 * payer decides, and both clients spend what was decided.
	 */
	record CpPlan(boolean crystals, List<Integer> dulls, List<Integer> discards) {
		static final CpPlan CRYSTALS = new CpPlan(true, List.of(), List.of());

		static CpPlan of(List<Integer> dulls, List<Integer> discards) {
			return new CpPlan(false, List.copyOf(dulls), List.copyOf(discards));
		}

		/** CP this plan produces: 1 per Backup dulled, 2 per card discarded. */
		int produced() { return dulls.size() + discards.size() * 2; }

		/** The {@link ChoiceKind#CP_PAYMENT} answer: {@code [-1]}, or {@code [n, dulls…, discards…]}. */
		List<Integer> toAnswer() {
			if (crystals) return List.of(-1);
			List<Integer> out = new ArrayList<>(1 + dulls.size() + discards.size());
			out.add(dulls.size());
			out.addAll(dulls);
			out.addAll(discards);
			return out;
		}

		/** Reads back a {@link #toAnswer}; {@code null} for an empty answer — a payment declined. */
		static CpPlan fromAnswer(List<Integer> answer) {
			if (answer.isEmpty()) return null;
			if (answer.size() == 1 && answer.get(0) == -1) return CRYSTALS;
			int n = answer.get(0);
			if (n < 0 || n > answer.size() - 1) return null;
			return of(answer.subList(1, 1 + n), answer.subList(1 + n, answer.size()));
		}
	}

	/** The plain plan {@link #aiPayCp(boolean, int)} spends: active Backups ({@link MainWindow#backupSlotsToDull}), then hand cards from the end. */
	private CpPlan aiPlanCp(boolean payerIsP1, int target) {
		CardData[]  bkpCards  = mw.playerBackupCards(payerIsP1);
		CardState[] bkpStates = mw.playerBackupStates(payerIsP1);
		List<Integer> dulls = new ArrayList<>();
		int planned = 0;
		for (int i : mw.backupSlotsToDull(payerIsP1)) {
			if (planned >= target) break;
			if (bkpCards[i] != null && bkpStates[i] == CardState.ACTIVE) { dulls.add(i); planned++; }
		}
		List<Integer> discards = new ArrayList<>();
		List<CardData> hand = mw.playerHand(payerIsP1);
		for (int i = hand.size() - 1; i >= 0 && planned < target; i--) { discards.add(i); planned += 2; }
		return CpPlan.of(dulls, discards);
	}

	/**
	 * Spends {@code plan} from {@code payerIsP1}'s side: dulls its Backups, then discards its hand
	 * cards highest index first so each index still names the card it was picked as. Returns the
	 * CP produced. The Crystal route is left to the caller, which knows how many to spend.
	 */
	private int applyCpPlan(boolean payerIsP1, CpPlan plan, String logPrefix) {
		CardData[]  bkpCards  = mw.playerBackupCards(payerIsP1);
		CardState[] bkpStates = mw.playerBackupStates(payerIsP1);
		for (int i : plan.dulls()) {
			bkpStates[i] = CardState.DULL;
			mw.playerDullBackupSlot(payerIsP1, i);
			mw.logEntry(logPrefix + "dull " + bkpCards[i].name());
		}
		List<CardData> hand = mw.playerHand(payerIsP1);
		List<Integer> discards = new ArrayList<>(plan.discards());
		discards.sort(Comparator.reverseOrder());
		for (int di : discards) {
			mw.logEntry(logPrefix + "discard " + hand.get(di).name() + " from hand");
			mw.playerBreakFromHand(payerIsP1, di);
		}
		return plan.produced();
	}

	/**
	 * {@link #aiPayCp(boolean, int)} with per-element minimums ({@code {"Fire": 1}} for 《Fire》),
	 * the AI half of {@link #showAutoAbilityPaymentDialog}'s element check. The whole payment is
	 * planned before anything is dulled or discarded: element needs first, from matching Backups and
	 * then matching hand cards, the rest of {@code target} from whatever is left. If an element
	 * cannot be covered nothing is spent and 0 is returned — the cost is not partly payable.
	 */
	int aiPayCp(boolean payerIsP1, int target, Map<String, Integer> elementNeeds) {
		return aiPayCp(payerIsP1, target, elementNeeds, null);
	}

	/**
	 * As above, with {@code cpSource} limiting which Backups may be dulled and which cards discarded
	 * ({@link #xPaymentSource}); {@code null} for any.
	 */
	int aiPayCp(boolean payerIsP1, int target, Map<String, Integer> elementNeeds, Predicate<CardData> cpSource) {
		return aiPayCp(payerIsP1, target, elementNeeds, cpSource, false);
	}

	/**
	 * As above; with {@code allOrNothing}, a plan short of {@code target} spends nothing and returns
	 * 0. The optional-cost payers want that — a cost they cannot meet in full buys nothing — where an
	 * 《X》 payment keeps what it could buy.
	 */
	int aiPayCp(boolean payerIsP1, int target, Map<String, Integer> elementNeeds, Predicate<CardData> cpSource,
			boolean allOrNothing) {
		if (elementNeeds.isEmpty() && cpSource == null && !allOrNothing) return aiPayCp(payerIsP1, target);
		CpPlan plan = aiPlanCp(payerIsP1, target, elementNeeds, cpSource, allOrNothing);
		if (plan == null) return 0;
		applyCpPlan(payerIsP1, plan, "[AI] Pay CP: ");
		return Math.min(plan.produced(), target);
	}

	/**
	 * The payment {@link #aiPayCp(boolean, int, Map, Predicate, boolean)} would make, without
	 * making it; {@code null} when it would pay nothing — an Element it cannot produce, or, with
	 * {@code allOrNothing}, a plan short of {@code target}. A cost paid all or nothing is a fixed one, so
	 * nothing past it is spent; an 《X》 is made bigger by the CP over, and keeps it.
	 */
	CpPlan aiPlanCp(boolean payerIsP1, int target, Map<String, Integer> elementNeeds, Predicate<CardData> cpSource,
			boolean allOrNothing) {
		if (elementNeeds.isEmpty() && cpSource == null && !allOrNothing) return aiPlanCp(payerIsP1, target);
		Predicate<CardData> may = cpSource != null ? cpSource : c -> true;
		CardData[]     bkpCards  = mw.playerBackupCards(payerIsP1);
		CardState[]    bkpStates = mw.playerBackupStates(payerIsP1);
		List<CardData> hand      = mw.playerHand(payerIsP1);
		List<Integer>  slots     = mw.backupSlotsToDull(payerIsP1);
		List<Integer>  dulls     = new ArrayList<>();
		List<Integer>  discards  = new ArrayList<>();
		int planned = 0;
		for (Map.Entry<String, Integer> need : elementNeeds.entrySet()) {
			int shortBy = need.getValue();
			for (int i : slots) {
				if (shortBy <= 0) break;
				if (bkpCards[i] == null || bkpStates[i] != CardState.ACTIVE || dulls.contains(i)) continue;
				if (!mw.cpElementsOf(bkpCards[i], payerIsP1, null).contains(need.getKey()) || !may.test(bkpCards[i])) continue;
				dulls.add(i); shortBy--; planned++;
			}
			for (int i = hand.size() - 1; i >= 0 && shortBy > 0; i--) {
				if (discards.contains(i) || !hand.get(i).containsElement(need.getKey())) continue;
				if (!CpPaymentUtils.canDiscardForCp(hand.get(i), Set.of()) || !may.test(hand.get(i))) continue;
				discards.add(i); shortBy -= 2; planned += 2;
			}
			if (shortBy > 0) {
				mw.logEntry("[AI] Cannot produce 《" + need.getKey() + "》 — pays nothing");
				return null;
			}
		}
		// CP of any Element comes first from the Backups no ability of the payer's still waiting on the
		// Stack needs: 3-030L Kuja's 《1》 leaves an Ice Backup for his 《Ice》.
		Set<String> asked = elementsStillAsked(payerIsP1);
		List<Integer> freeFirst = asked.isEmpty() ? slots : slots.stream().sorted(Comparator.comparing(i ->
				bkpCards[i] != null && !Collections.disjoint(mw.cpElementsOf(bkpCards[i], payerIsP1, null), asked))).toList();
		for (int i : freeFirst) {
			if (planned >= target) break;
			if (bkpCards[i] == null || bkpStates[i] != CardState.ACTIVE || dulls.contains(i)) continue;
			if (!may.test(bkpCards[i])) continue;
			dulls.add(i); planned++;
		}
		for (int i = hand.size() - 1; i >= 0 && planned < target; i--) {
			if (discards.contains(i)) continue;
			if (cpSource != null && (!CpPaymentUtils.canDiscardForCp(hand.get(i), Set.of()) || !may.test(hand.get(i))))
				continue;
			discards.add(i); planned += 2;
		}
		if (allOrNothing && planned < target) {
			mw.logEntry("[AI] Cannot cover 《" + target + "》 — pays nothing");
			return null;
		}
		if (allOrNothing)
			CpPaymentUtils.takeBackSpares(dulls, discards, () -> dulls.size() + 2 * discards.size() >= target
					&& CpPaymentUtils.elementNeedsMet(dulls.stream().map(i -> bkpCards[i]).toList(),
							discards.stream().map(hand::get).toList(), elementNeeds, b -> mw.cpElementsOf(b, payerIsP1, null)));
		return CpPlan.of(dulls, discards);
	}

	/** A price in an ability's text — "pay 《1》《Ice》". Group {@code cost}. */
	private static final Pattern PAYS_CP = Pattern.compile("(?i)\\bpay\\s+(?<cost>(?:《[^》]+》)+)");

	/** The Elements {@code isP1}'s auto abilities waiting on the Stack will be asked to pay. */
	private Set<String> elementsStillAsked(boolean isP1) {
		Set<String> asked = new HashSet<>();
		for (StackEntry e : mw.gameState.getStack()) {
			if (e.isP1() != isP1 || e.autoAbility() == null) continue;
			Matcher m = PAYS_CP.matcher(e.autoAbility().effectText());
			while (m.find()) asked.addAll(payRunElementNeeds(m.group("cost")).keySet());
		}
		return asked;
	}

	// =========================================================================================
	// Select-following-actions abilities
	// =========================================================================================

	/**
	 * Whether a select ability's "if …," still holds — Physalis 13-028L, Cloud 15-139S, Frimelda
	 * 23-107L. True for any other text. A conditional auto ability's condition is checked as it
	 * triggers and again as it resolves (rule 11.8.13); the select parser reads past it, so both
	 * checks are made here, by {@link #executeAutoAbilityImpl} and by MainWindow's auto-ability arm.
	 */
	boolean selectConditionHolds(String effectText, boolean isP1) {
		Matcher m = FA_SELECT_FOLLOWING_ACTIONS.matcher(effectText);
		if (!m.find() || m.group("condition") == null) return true;
		return checkAutoAbilityCondition(m.group("condition").trim(), isP1);
	}

	/**
	 * The actions Fusoya 16-119H takes, from the top, declared as his ability goes on the Stack: up
	 * to one for each Element other than the named one in the CP paid to cast him. The count is
	 * settled then too (rule 11.8.10.1), before a cast made in response replaces the payment on
	 * record. Empty when it comes to none, or the player takes none.
	 */
	private List<String> declareDynamicElementsMenu(String effectText, CardData source, boolean isP1, GameContext ctx) {
		Matcher m = FA_SELECT_FOLLOWING_ACTIONS_DYNAMIC_ELEMENTS.matcher(effectText);
		if (!m.find()) return List.of();
		String excludeElem = m.group("excludeelem");
		List<String> actions = ActionResolver.selectFollowingOptions(m.group("actions"));

		// The payment on record counts only if it was made for this copy: nothing clears it when a
		// card reaches the field without being cast, and such a Fusoya was paid for by nothing.
		int max = mw.lastCastPaymentCard != source ? 0 : Math.min(actions.size(),
				(int) mw.lastCastActualPaymentElements.stream().filter(e -> !e.equalsIgnoreCase(excludeElem)).count());
		mw.logEntry("[AutoAbility] " + source.name() + " — " + max + " non-" + excludeElem
				+ " element(s) used, up to " + max + " action(s) available");
		if (max == 0) return List.of();

		// How many to take, from 0 to max — the answer is the number itself, a position in that range.
		// The AI takes them all, less any at the end with nothing to choose.
		int taken = Math.max(0, mw.decideOption(isP1, max + 1,
				"Waiting for your opponent to choose how many actions to take...",
				() -> showChooseActionCountDialog(source, actions, max, excludeElem),
				() -> {
					int n = max;
					while (n > 0 && ctx instanceof GameContextImpl impl
							&& !impl.aiHasTargetFor(actions.get(n - 1), source)) n--;
					mw.logEntry("[AutoAbility] [AI] " + source.name() + " takes " + n + " action(s) from top");
					return n;
				}));
		return List.copyOf(actions.subList(0, Math.min(taken, max)));
	}

	/** A Fusoya ability put on the Stack without being declared, as a retrigger is: declared as it resolves. */
	private void executeSelectFollowingActionsDynamicElements(
			AutoAbility fa, CardData source, boolean isP1, boolean effectIsP1, Matcher m) {
		GameContext ctx = mw.buildGameContext(effectIsP1);
		ActionResolverChoose.resolveOptions(declareDynamicElementsMenu(fa.effectText(), source, isP1, ctx), source, isP1,
				false, ctx);
	}

	private int showChooseActionCountDialog(
			CardData source, List<String> actions, int maxCount, String excludeElem) {
		StringBuilder msg = new StringBuilder("<html><body style='width:340px'>");
		msg.append("Non-").append(excludeElem).append(" elements paid: <b>").append(maxCount)
		   .append("</b>. Select how many actions to take from the top, in order:<br><br>");
		for (int i = 0; i < actions.size(); i++) {
			if (i < maxCount)
				msg.append("&nbsp;").append(i + 1).append(". ").append(actions.get(i)).append("<br>");
			else
				msg.append(String.format("<font color='#%06x'>&nbsp;", ThemeColors.smallPrint().getRGB() & 0xFFFFFF)).append(i + 1).append(". ")
				   .append(actions.get(i)).append("</font><br>");
		}
		msg.append("</body></html>");

		Object[] options = new Object[maxCount + 1];
		for (int i = 0; i <= maxCount; i++) options[i] = "Take " + i;

		int choice = mw.showEffectOptionDialog(msg.toString(),
				source.name() + " — Select Actions (Top to Bottom)", options);
		return (choice >= 0 && choice <= maxCount) ? choice : 0;
	}

	/**
	 * Shows a modal dialog for P1 to choose actions from a "select N of M" list.
	 * Uses radio buttons when exactly 1 must be chosen, checkboxes otherwise.
	 * Returns the chosen action texts. Closing the window selects none of an {@code upTo} list; a list
	 * that has to be selected from has no way out but Confirm.
	 */
	List<String> showSelectActionsDialog(
			CardData source, List<String> actions, int selectCount, boolean upTo) {

		int  n             = actions.size();
		boolean singlePick = selectCount == 1 && !upTo;
		String title = source.name() + " — Select "
				+ (upTo ? "up to " : "") + selectCount + " action" + (selectCount != 1 || upTo ? "s" : "");

		JDialog dlg = new JDialog(mw.frame, title, true);
		dlg.setResizable(false);
		CloseButton.keepIf(dlg, upTo);

		List<String> result = new ArrayList<>();

		JPanel choicesPanel = new JPanel(new GridLayout(0, 1, 0, 6));
		choicesPanel.setBorder(BorderFactory.createEmptyBorder(10, 12, 6, 12));

		JButton confirmBtn = new JButton("Confirm");
		confirmBtn.setFont(FontLoader.loadPixelFont(11));

		if (singlePick) {
			// ── Radio buttons — exactly one action ──
			javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
			javax.swing.JRadioButton[] radios = new javax.swing.JRadioButton[n];
			for (int i = 0; i < n; i++) {
				javax.swing.JRadioButton rb = new javax.swing.JRadioButton(
						"<html><body style='width:340px'>" + actions.get(i) + "</body></html>");
				rb.setFont(FontLoader.loadPixelFont(10));
				group.add(rb);
				radios[i] = rb;
				choicesPanel.add(rb);
			}
			radios[0].setSelected(true);
			confirmBtn.addActionListener(ae -> {
				for (int i = 0; i < radios.length; i++)
					if (radios[i].isSelected()) { result.add(actions.get(i)); break; }
				dlg.dispose();
			});
		} else {
			// ── Checkboxes — up to N, or exactly N ──
			javax.swing.JCheckBox[] checks = new javax.swing.JCheckBox[n];
			JLabel countLbl = new JLabel(
					"Selected: 0 / " + selectCount + (upTo ? " (up to)" : ""),
					SwingConstants.CENTER);
			countLbl.setFont(FontLoader.loadPixelFont(10));

			for (int i = 0; i < n; i++) {
				javax.swing.JCheckBox cb = new javax.swing.JCheckBox(
						"<html><body style='width:340px'>" + actions.get(i) + "</body></html>");
				cb.setFont(FontLoader.loadPixelFont(10));
				checks[i] = cb;
				cb.addItemListener(ie -> {
					int sel = 0;
					for (javax.swing.JCheckBox c : checks) if (c.isSelected()) sel++;
					countLbl.setText("Selected: " + sel + " / " + selectCount + (upTo ? " (up to)" : ""));
					// Disable unchecked boxes once limit is reached (applies to both exact and up-to)
					if (sel >= selectCount) {
						for (javax.swing.JCheckBox c : checks) if (!c.isSelected()) c.setEnabled(false);
					} else {
						for (javax.swing.JCheckBox c : checks) c.setEnabled(true);
					}
					// All of them will do when there are fewer than it asks for: Confirm is the only way out.
					confirmBtn.setEnabled(upTo || sel == Math.min(selectCount, n));
				});
				choicesPanel.add(cb);
			}
			confirmBtn.setEnabled(upTo); // "up to" can confirm with 0; exact needs N selected
			confirmBtn.addActionListener(ae -> {
				for (int i = 0; i < checks.length; i++)
					if (checks[i].isSelected()) result.add(actions.get(i));
				dlg.dispose();
			});

			JPanel countRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 2));
			countRow.add(countLbl);
			choicesPanel.add(countRow);
		}

		JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
		south.add(confirmBtn);

		dlg.getContentPane().setLayout(new BorderLayout(0, 4));
		dlg.getContentPane().add(choicesPanel, BorderLayout.CENTER);
		dlg.getContentPane().add(south,        BorderLayout.SOUTH);
		dlg.pack();
		dlg.setLocationRelativeTo(mw.frame);
		dlg.setVisible(true);
		return result;
	}


	// =========================================================================================
	// Activation conditions and payment dialogs
	// =========================================================================================
	/**
	 * Evaluates a simple auto-ability precondition such as
	 * "you control a Job AVALANCHE Operative Forward".
	 * Returns {@code false} for a condition it cannot read: an ability is not carried out
	 * without the condition printed in front of it.
	 */
	private boolean checkAutoAbilityCondition(String condition, boolean isP1) {
		String lo = condition.toLowerCase(java.util.Locale.ROOT).trim();
		if (lo.startsWith("you control a") || lo.startsWith("you control an")) {
			String spec = lo.replaceFirst("^you\\s+control\\s+an?\\s+", "").trim();
			return controlsMatchingCard(spec, isP1);
		}
		// "your opponent has [no|N cards or less] cards in their hand"
		Matcher oppHandM = OPP_HAND_AT_MOST_CONDITION.matcher(lo);
		if (oppHandM.matches()) {
			int threshold = oppHandM.group("n") != null ? Integer.parseInt(oppHandM.group("n")) : 0;
			int oppHand   = (isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand()).size();
			return oppHand <= threshold;
		}
		Matcher elements = ELEMENTS_AMONG_CHARACTERS_CONDITION.matcher(lo);
		if (elements.matches())
			return mw.buildGameContext(isP1).selfDistinctElementCount(true, true, true) >= Integer.parseInt(elements.group("n"));
		mw.logEntry("[AutoAbility] Unrecognized condition, ability not used: " + condition);
		return false;
	}

	/** "there are 4 or more different Elements among Characters you control" (23-107L Frimelda). */
	private static final Pattern ELEMENTS_AMONG_CHARACTERS_CONDITION = Pattern.compile(
		"(?i)^there\\s+are\\s+(?<n>\\d+)\\s+or\\s+more\\s+different\\s+Elements\\s+among\\s+(?:the\\s+)?Characters\\s+you\\s+control$");

	/** "your opponent has [no|N cards or less] cards in their hand" — {@code n} absent means "no cards" (0). */
	private static final Pattern OPP_HAND_AT_MOST_CONDITION = Pattern.compile(
		"(?i)^your\\s+opponent\\s+has\\s+(?:no\\s+cards?|(?<n>\\d+)\\s+cards?\\s+or\\s+less)\\s+in\\s+" +
		"(?:his/her|his|her|their)\\s+hand$");

	/**
	 * Returns {@code true} if the given player has at least one card on the field that matches
	 * a description such as "forward", "job avalanche operative forward", "ice backup", etc.
	 */
	private boolean controlsMatchingCard(String spec, boolean isP1) {
		// Collect all field cards for this player
		List<CardData> field = new ArrayList<>();
		field.addAll(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		for (CardData c : (isP1 ? mw.p1BackupCards : mw.p2BackupCards)) if (c != null) field.add(c);
		field.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);

		// Determine target type restriction
		String specLo = spec.toLowerCase(java.util.Locale.ROOT);
		String requiredType = null;
		if      (specLo.endsWith("forward"))   requiredType = "Forward";
		else if (specLo.endsWith("backup"))    requiredType = "Backup";
		else if (specLo.endsWith("monster"))   requiredType = "Monster";
		else if (specLo.endsWith("character")) requiredType = null; // any type matches

		// Strip the type suffix to isolate job / element qualifiers
		String qualifiers = specLo
				.replaceAll("(?i)\\s+(forward|backup|monster|character)$", "").trim();
		// Strip leading "job " keyword if present (keep the actual job name)
		String jobFilter = qualifiers.startsWith("job ")
				? qualifiers.replaceFirst("^job\\s+", "").trim()
				: (qualifiers.isEmpty() ? null : qualifiers);

		for (CardData c : field) {
			if (c == null) continue;
			if (requiredType != null && !c.type().equalsIgnoreCase(requiredType)
					&& !(requiredType.equalsIgnoreCase("Monster") && c.alsoCountsAsMonster())
					&& !(requiredType.equalsIgnoreCase("Forward") && mw.actsAsForward(c, isP1))) continue;
			if (jobFilter != null && !c.job().toLowerCase(java.util.Locale.ROOT).contains(jobFilter)) continue;
			return true;
		}
		return false;
	}

	/**
	 * Payment dialog for a auto ability that requires CP payment.
	 * Shows backup cards (1 CP each) and hand cards to discard (2 CP each), and calls
	 * {@code onConfirm} with total CP paid after dulling backups / discarding cards.
	 *
	 * <p>When {@code crystalAltCost > 0}, also adds a "Pay N Crystal" button that lets the player
	 * satisfy the whole cost with Crystals instead of assembling CP (disabled when the player holds
	 * fewer than {@code crystalAltCost} Crystals); pass {@code 0} and a {@code null} {@code onCrystalPaid}
	 * when there is no Crystal alternative. Exactly one of the callbacks fires when the player commits:
	 * {@code onConfirm} (with CP paid) for the CP route, or {@code onCrystalPaid} for the Crystal route
	 * (Crystals already spent). Neither fires on Cancel.
	 */
	void showAutoAbilityPaymentDialog(String cardName, int minCp, int maxCp,
			boolean isP1, int crystalAltCost, java.util.function.IntConsumer onConfirm, Runnable onCrystalPaid) {
		showAutoAbilityPaymentDialog(cardName, minCp, maxCp, isP1, crystalAltCost, Map.of(),
				onConfirm, onCrystalPaid);
	}

	/**
	 * As above, with per-element minimums: {@code elementNeeds} maps an element to the CP of it the
	 * payment must include ({@code {"Fire": 1}} for 《Fire》). Confirm stays disabled until the
	 * selection meets every one, whatever its total — 28-001R Ursula's 《Fire》 used to accept any
	 * 1 CP. The element CP counts toward {@code minCp}, which is the whole cost.
	 */
	void showAutoAbilityPaymentDialog(String cardName, int minCp, int maxCp,
			boolean isP1, int crystalAltCost, Map<String, Integer> elementNeeds,
			java.util.function.IntConsumer onConfirm, Runnable onCrystalPaid) {
		showAutoAbilityPaymentDialog(cardName, minCp, maxCp, isP1, crystalAltCost, elementNeeds, null,
				onConfirm, onCrystalPaid);
	}

	/**
	 * As above, with {@code cpSource} limiting which cards may produce the CP — the Backup dulled or
	 * the card discarded ({@link #xPaymentSource}); {@code null} for any card.
	 */
	void showAutoAbilityPaymentDialog(String cardName, int minCp, int maxCp,
			boolean isP1, int crystalAltCost, Map<String, Integer> elementNeeds, Predicate<CardData> cpSource,
			java.util.function.IntConsumer onConfirm, Runnable onCrystalPaid) {
		payCpAtResolution(cardName, minCp, maxCp, isP1, crystalAltCost, elementNeeds, cpSource,
				() -> aiCpPaymentPlan(isP1, minCp, crystalAltCost, elementNeeds, cpSource),
				onConfirm, onCrystalPaid);
	}

	/**
	 * The AI's answer to a payment it did not plan for itself: the whole of {@code minCp} if it can
	 * produce it, else the Crystals when the cost offers them and it holds enough, else nothing.
	 * A cost paid for its effect is one the AI takes whenever it can, which is what the optional-
	 * cost payers beside this one already decide.
	 */
	private CpPlan aiCpPaymentPlan(boolean payerIsP1, int minCp, int crystalAltCost,
			Map<String, Integer> elementNeeds, Predicate<CardData> cpSource) {
		CpPlan plan = aiPlanCp(payerIsP1, minCp, elementNeeds, cpSource, true);
		if (plan != null) return plan;
		return crystalAltCost > 0 && mw.playerCrystals(payerIsP1) >= crystalAltCost ? CpPlan.CRYSTALS : null;
	}

	/**
	 * Has the seat at {@code payerIsP1} pay CP as an effect resolves, and spends what they paid on
	 * both clients.
	 *
	 * <p>The payer's own client shows the payment dialog; the other waits for the answer under
	 * {@link ChoiceKind#CP_PAYMENT}; the AI answers with {@code cpuPlan}. Nothing is spent until the
	 * answer is in, and then the same plan is spent on either client — which is what the dialog
	 * alone could not do. It used to dull and discard as it confirmed, so the far client learned
	 * nothing, and it had no AI half at all: a payment the CPU owed was put to the local human, over
	 * the CPU's own Backups and hand.
	 *
	 * @param cpuPlan the AI's payment; {@code null} declines
	 */
	void payCpAtResolution(String cardName, int minCp, int maxCp, boolean payerIsP1, int crystalAltCost,
			Map<String, Integer> elementNeeds, Predicate<CardData> cpSource, Supplier<CpPlan> cpuPlan,
			java.util.function.IntConsumer onConfirm, Runnable onCrystalPaid) {
		List<Integer> answer = mw.decide(PlayerChoice.by(payerIsP1, ChoiceKind.CP_PAYMENT)
				.prompting("Waiting for your opponent to pay for " + cardName + "...")
				.locally(() -> askCpPayment(cardName, minCp, maxCp, payerIsP1, crystalAltCost,
						elementNeeds, cpSource))
				.byCpu(() -> {
					CpPlan plan = cpuPlan.get();
					return plan == null ? List.of() : plan.toAnswer();
				})
				.legalWhen(a -> cpPaymentProblem(a, minCp, payerIsP1, crystalAltCost, elementNeeds,
						cpSource) == null, "that payment does not cover the cost here"));
		CpPlan plan = CpPlan.fromAnswer(answer);
		String who = payerIsP1 ? "" : "[P2] ";
		if (plan == null) {
			mw.logEntry("[AutoAbility] " + who + cardName + " — payment declined");
			return;
		}
		if (plan.crystals()) {
			mw.playerSpendCrystals(payerIsP1, crystalAltCost);
			mw.refreshCrystalDisplays();
			mw.logEntry("[AutoAbility] " + who + cardName + " — paid " + crystalAltCost + " Crystal"
					+ (crystalAltCost == 1 ? "" : "s"));
			if (onCrystalPaid != null) onCrystalPaid.run();
			return;
		}
		int produced = applyCpPlan(payerIsP1, plan, "[AutoAbility] " + who + cardName + " — pay CP: ");
		// Producing CP beyond the cost is legal but the surplus is not part of the payment:
		// clamp so an odd fixed cost paid with a 2-CP discard can't inflate X.
		int paid = maxCp == Integer.MAX_VALUE ? produced : Math.min(produced, maxCp);
		mw.logEntry("[AutoAbility] " + who + cardName + " — paid " + paid + " CP"
				+ (produced > paid ? " (" + (produced - paid) + " excess CP wasted)" : ""));
		if (payerIsP1) { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
		else           { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
		onConfirm.accept(paid);
	}

	/**
	 * Why {@code answer} is not a payment {@code payerIsP1} could have made here, or {@code null}
	 * when it is. The dialog enforces all of this as it is filled in; a remote answer is the one
	 * thing that reaches the spending without having gone through it.
	 */
	private String cpPaymentProblem(List<Integer> answer, int minCp, boolean payerIsP1, int crystalAltCost,
			Map<String, Integer> elementNeeds, Predicate<CardData> cpSource) {
		if (answer.isEmpty()) return null;
		CpPlan plan = CpPlan.fromAnswer(answer);
		if (plan == null) return "malformed payment";
		if (plan.crystals())
			return crystalAltCost > 0 && mw.playerCrystals(payerIsP1) >= crystalAltCost
					? null : "no Crystal alternative they can afford";
		CardData[]  bkpCards  = mw.playerBackupCards(payerIsP1);
		CardState[] bkpStates = mw.playerBackupStates(payerIsP1);
		List<CardData> hand   = mw.playerHand(payerIsP1);
		if (new HashSet<>(plan.dulls()).size() != plan.dulls().size()
				|| new HashSet<>(plan.discards()).size() != plan.discards().size()) return "a card paid twice";
		List<CardData> dulled = new ArrayList<>();
		for (int slot : plan.dulls()) {
			if (slot < 0 || slot >= bkpCards.length || bkpCards[slot] == null
					|| bkpStates[slot] != CardState.ACTIVE) return "no active Backup in slot " + slot;
			if (cpSource != null && !cpSource.test(bkpCards[slot])) return bkpCards[slot].name() + " cannot pay this";
			dulled.add(bkpCards[slot]);
		}
		Set<String> ldGrants = mw.lightDarkDiscardGrants(payerIsP1);
		List<CardData> discarded = new ArrayList<>();
		for (int hi : plan.discards()) {
			if (hi < 0 || hi >= hand.size()) return "no card at hand index " + hi;
			CardData c = hand.get(hi);
			if (!CpPaymentUtils.canDiscardForCp(c, ldGrants) || (cpSource != null && !cpSource.test(c)))
				return c.name() + " cannot be discarded for CP";
			discarded.add(c);
		}
		if (plan.produced() < minCp) return "only " + plan.produced() + " CP of " + minCp;
		if (!CpPaymentUtils.elementNeedsMet(dulled, discarded, elementNeeds,
				b -> mw.cpElementsOf(b, payerIsP1, null))) return "the Elements the cost names are not all paid";
		return null;
	}

	/**
	 * The local half of {@link #payCpAtResolution}: shows the payer their Backups and hand, and
	 * returns what they chose as a {@link ChoiceKind#CP_PAYMENT} answer. Spends nothing.
	 */
	private List<Integer> askCpPayment(String cardName, int minCp, int maxCp,
			boolean isP1, int crystalAltCost, Map<String, Integer> elementNeeds, Predicate<CardData> cpSource) {
		List<List<Integer>> result = new ArrayList<>(List.of(List.of()));
		CardData[]     bkpCards  = mw.playerBackupCards(isP1);
		CardState[]    bkpStates = mw.playerBackupStates(isP1);
		String[]       bkpUrls  = mw.playerBackupUrls(isP1);
		List<CardData> hand      = mw.playerHand(isP1);

		String elemLabel = elementNeeds.entrySet().stream()
				.map(e -> ("《" + e.getKey() + "》").repeat(e.getValue()))
				.collect(java.util.stream.Collectors.joining());
		String title = !elemLabel.isEmpty() && maxCp == minCp
				? cardName + " — Pay " + elemLabel
						+ (minCp > elementNeeds.values().stream().mapToInt(Integer::intValue).sum()
								? " (" + minCp + " CP total)" : "")
				: (maxCp == minCp)
				? cardName + " — Pay " + minCp + " CP"
				: cardName + " — Pay up to " + (maxCp == Integer.MAX_VALUE ? "any" : maxCp) + " CP";
		JDialog dlg = new JDialog(mw.frame, title, true);
		dlg.setResizable(false);
		dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

		List<Integer> selectedBackups  = new ArrayList<>();
		List<Integer> selectedDiscards = new ArrayList<>();

		JLabel   cpLabel    = new JLabel();
		cpLabel.setFont(FontLoader.loadPixelFont(11));
		cpLabel.setHorizontalAlignment(SwingConstants.CENTER);

		JButton confirmBtn = new JButton("Confirm");
		confirmBtn.setFont(FontLoader.loadPixelFont(11));

		List<JLabel>  backupLbls  = new ArrayList<>();
		List<Integer> backupSlots = new ArrayList<>();
		List<JLabel>  discardLbls = new ArrayList<>();
		List<Integer> discardIdxs = new ArrayList<>();

		boolean[] canAddBackup  = {true};
		boolean[] canAddDiscard = {true};

		Runnable updateAll = () -> {
			int total  = selectedBackups.size() + selectedDiscards.size() * 2;
			if (minCp == maxCp) {
				// Fixed cost: any amount of CP may be produced when paying it, and CP produced
				// beyond the cost is wasted rather than counted as paid (see the Confirm handler).
				canAddBackup[0]  = true;
				canAddDiscard[0] = true;
			} else {
				// Variable X cost: maxCp is the effect's own "up to N" bound on X. It bounds what is
				// paid, not what is produced (11.2.2.3.1), so a discard may carry the total past it
				// and payCpAtResolution clamps the surplus away. Once the bound is reached, nothing
				// more is offered: anything further would be produced only to be lost.
				boolean atMax = maxCp != Integer.MAX_VALUE && total >= maxCp;
				canAddBackup[0]  = !atMax;
				canAddDiscard[0] = !atMax;
			}
			List<CardData> dulled    = selectedBackups.stream().map(i -> bkpCards[i]).toList();
			List<CardData> discarded = selectedDiscards.stream().map(hand::get).toList();
			Map<String, Integer> elemPaid = CpPaymentUtils.elementCpPaid(dulled, discarded, elementNeeds);
			confirmBtn.setEnabled(total >= minCp
					&& CpPaymentUtils.elementNeedsMet(dulled, discarded, elementNeeds,
							b -> mw.cpElementsOf(b, isP1, null)));

			String cap = maxCp == Integer.MAX_VALUE ? "" : " / " + maxCp;
			StringBuilder elemProgress = new StringBuilder();
			for (Map.Entry<String, Integer> need : elementNeeds.entrySet())
				elemProgress.append("  ").append(need.getKey()).append(": ")
						.append(Math.min(elemPaid.getOrDefault(need.getKey(), 0), need.getValue()))
						.append("/").append(need.getValue());
			cpLabel.setText("CP produced: " + total + cap
					+ (minCp > 0 ? "  (min " + minCp + ")" : "") + elemProgress);

			for (int i = 0; i < backupLbls.size(); i++) {
				JLabel  lbl = backupLbls.get(i);
				boolean sel = selectedBackups.contains(backupSlots.get(i));
				lbl.setBorder(sel ? MainWindow.createCardGlowBorder(Color.YELLOW) : BorderFactory.createLineBorder(canAddBackup[0] ? Color.GRAY : new Color(80, 80, 80), 1));
				lbl.setBackground(sel || canAddBackup[0] ? Color.DARK_GRAY : new Color(50, 50, 50));
				lbl.setCursor(sel || canAddBackup[0]
						? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
			}
			for (int i = 0; i < discardLbls.size(); i++) {
				JLabel  lbl = discardLbls.get(i);
				boolean sel = selectedDiscards.contains(discardIdxs.get(i));
				lbl.setBorder(sel ? MainWindow.createCardGlowBorder(Color.YELLOW) : BorderFactory.createLineBorder(canAddDiscard[0] ? Color.GRAY : new Color(80, 80, 80), 1));
				lbl.setBackground(sel || canAddDiscard[0] ? Color.DARK_GRAY : new Color(50, 50, 50));
				lbl.setCursor(sel || canAddDiscard[0]
						? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
			}
		};
		updateAll.run();

		JPanel center = new JPanel();
		center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

		List<Integer> eligibleBackupSlots = new ArrayList<>();
		for (int i = 0; i < bkpCards.length; i++)
			if (bkpCards[i] != null && bkpStates[i] == CardState.ACTIVE
					&& (cpSource == null || cpSource.test(bkpCards[i]))) eligibleBackupSlots.add(i);

		if (!eligibleBackupSlots.isEmpty()) {
			JLabel hdr = new JLabel("Backups — dull for 1 CP each:");
			hdr.setFont(FontLoader.loadPixelFont(9)); hdr.setAlignmentX(Component.LEFT_ALIGNMENT);
			JPanel bp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); bp.setAlignmentX(Component.LEFT_ALIGNMENT);
			for (int slot : eligibleBackupSlots) {
				JLabel lbl = new JLabel("...", SwingConstants.CENTER);
				lbl.setPreferredSize(new Dimension(CARD_W, CARD_H)); lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
				lbl.setOpaque(true); lbl.setBackground(Color.DARK_GRAY); lbl.setForeground(Color.WHITE);
				lbl.setFont(FontLoader.loadPixelFont(10)); lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY, 1));
				lbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
				final String url = bkpUrls[slot];
				lbl.addMouseListener(new MouseAdapter() {
					@Override public void mousePressed(MouseEvent ev) {
						if (!selectedBackups.remove(Integer.valueOf(slot)) && canAddBackup[0]) selectedBackups.add(slot);
						updateAll.run();
					}
					@Override public void mouseEntered(MouseEvent ev) { if (lbl.getIcon() != null) mw.showZoomAt(url); }
					@Override public void mouseExited(MouseEvent ev)  { mw.hideZoom(); }
				});
				new SwingWorker<ImageIcon, Void>() {
					@Override protected ImageIcon doInBackground() throws Exception {
						Image img = ImageCache.load(url);
						return img == null ? null : CardAnimation.cardIcon(img, CARD_W, CARD_H);
					}
					@Override protected void done() {
						try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
						catch (InterruptedException | ExecutionException ignored) {}
					}
				}.execute();
				backupLbls.add(lbl); backupSlots.add(slot); bp.add(lbl);
			}
			center.add(hdr); center.add(bp);
		}

		if (!hand.isEmpty()) {
			java.util.Set<String> ldGrants = mw.lightDarkDiscardGrants(isP1);
			JLabel discHdr = new JLabel("Hand — discard for 2 CP each:");
			discHdr.setFont(FontLoader.loadPixelFont(9)); discHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
			JPanel dp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); dp.setAlignmentX(Component.LEFT_ALIGNMENT);
			for (int i = 0; i < hand.size(); i++) {
				final int hi = i; CardData hc = hand.get(i);
				boolean payable = CpPaymentUtils.canDiscardForCp(hc, ldGrants)
						&& (cpSource == null || cpSource.test(hc));
				JLabel lbl = new JLabel("...", SwingConstants.CENTER);
				lbl.setPreferredSize(new Dimension(CARD_W, CARD_H)); lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
				lbl.setOpaque(true); lbl.setBackground(payable ? Color.DARK_GRAY : new Color(50, 50, 50));
				lbl.setForeground(Color.WHITE); lbl.setFont(FontLoader.loadPixelFont(10));
				lbl.setBorder(BorderFactory.createLineBorder(payable ? Color.GRAY : new Color(80, 80, 80), 1));
				lbl.setCursor(payable ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
				final String imgUrl = hc.imageUrl();
				if (payable) {
					lbl.addMouseListener(new MouseAdapter() {
						@Override public void mousePressed(MouseEvent ev) {
							if (!selectedDiscards.remove(Integer.valueOf(hi)) && canAddDiscard[0]) selectedDiscards.add(hi);
							updateAll.run();
						}
						@Override public void mouseEntered(MouseEvent ev) { if (lbl.getIcon() != null) mw.showZoomAt(imgUrl); }
						@Override public void mouseExited(MouseEvent ev)  { mw.hideZoom(); }
					});
					discardLbls.add(lbl); discardIdxs.add(hi);
				} else {
					lbl.addMouseListener(new MouseAdapter() {
						@Override public void mouseEntered(MouseEvent ev) { if (lbl.getIcon() != null) mw.showZoomAt(imgUrl); }
						@Override public void mouseExited(MouseEvent ev)  { mw.hideZoom(); }
					});
				}
				new SwingWorker<ImageIcon, Void>() {
					@Override protected ImageIcon doInBackground() throws Exception {
						Image img = ImageCache.load(imgUrl);
						return img == null ? null : CardAnimation.cardIcon(img, CARD_W, CARD_H);
					}
					@Override protected void done() {
						try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
						catch (InterruptedException | ExecutionException ignored) {}
					}
				}.execute();
				dp.add(lbl);
			}
			center.add(discHdr); center.add(dp);
		}

		JButton cancelBtn = new JButton("Cancel");
		cancelBtn.setFont(FontLoader.loadPixelFont(11));
		cancelBtn.addActionListener(ev -> dlg.dispose());
		confirmBtn.addActionListener(ev -> {
			dlg.dispose();
			result.set(0, CpPlan.of(selectedBackups, selectedDiscards).toAnswer());
		});

		JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
		buttonPanel.add(confirmBtn);
		if (crystalAltCost > 0) {
			JButton crystalBtn = new JButton("Pay " + crystalAltCost + " Crystal" + (crystalAltCost == 1 ? "" : "s"));
			crystalBtn.setFont(FontLoader.loadPixelFont(11));
			crystalBtn.setEnabled(mw.playerCrystals(isP1) >= crystalAltCost);
			crystalBtn.addActionListener(ev -> {
				dlg.dispose();
				result.set(0, CpPlan.CRYSTALS.toAnswer());
			});
			buttonPanel.add(crystalBtn);
		}
		buttonPanel.add(cancelBtn);

		JPanel topPanel = new JPanel(new BorderLayout(0, 4));
		topPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
		topPanel.add(cpLabel, BorderLayout.CENTER);

		JPanel mainPanel = new JPanel(new BorderLayout(0, 4));
		mainPanel.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
		mainPanel.add(new JScrollPane(center), BorderLayout.CENTER);
		mainPanel.add(buttonPanel,             BorderLayout.SOUTH);

		dlg.getContentPane().setLayout(new BorderLayout());
		dlg.getContentPane().add(topPanel,  BorderLayout.NORTH);
		dlg.getContentPane().add(mainPanel, BorderLayout.CENTER);
		dlg.pack(); dlg.setLocationRelativeTo(mw.frame); dlg.setVisible(true);
		return result.get(0);
	}

	/**
	 * Whether the deck holds every card a "put the top N cards of your deck into the Break Zone" cost
	 * takes (11-134S Don Corneo). A cost is paid whole or the ability cannot be used; one that takes
	 * the last card is payable.
	 */
	boolean selfMillCostSatisfied(ActionAbility ability, boolean isP1) {
		return (isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size() >= ability.selfMillCost();
	}

	/**
	 * Whether the phase lets {@code isP1} use an ability now, from the field, the hand or the Break
	 * Zone: in a Main Phase, or wherever they hold priority in an Attack Phase (rule 9.3.1.7). P1
	 * holds it in their own Attack Preparation, at a combat checkpoint, and once they press Respond on
	 * an entry on the Stack — an entry they are not answering is for the caller to rule out first, by
	 * {@link MainWindow#stackLetsP1Act}. P2 is only ever asked in a window of its own.
	 */
	private boolean abilityPhaseOpen(boolean isP1) {
		GameState.GamePhase p = mw.gameState.getCurrentPhase();
		if (p == GameState.GamePhase.MAIN_1 || p == GameState.GamePhase.MAIN_2) return true;
		return p == GameState.GamePhase.ATTACK
				&& (!isP1 || mw.p1MayActInAttackPhase() || !mw.gameState.getStack().isEmpty());
	}

	/** Whether {@code ability}, used from hand ("… if [the card] is in your hand"), can be used and paid for now. */
	boolean canActivateHandAbility(ActionAbility ability, CardData source, boolean isP1) {
		// P1's use waits on Respond while the opponent's entry is on the Stack (stackLetsP1Act).
		if (isP1 && !mw.stackLetsP1Act()) return false;
		if (ability.yourTurnOnly() || ability.mainPhaseOnly()) {
			GameState.Player activePlayer = isP1 ? GameState.Player.P1 : GameState.Player.P2;
			if (mw.gameState.getCurrentPlayer() != activePlayer) return false;
		}
		if (ability.oncePerTurn()
				&& mw.usedOncePerTurnAbilities.getOrDefault(source, Set.of()).contains(ability.effectText()))
			return false;
		if (!abilityPhaseOpen(isP1)) return false;
		// "during your Main Phase" (28-116H Louise) rules out the Attack Phase.
		if (ability.mainPhaseOnly() && mw.gameState.getCurrentPhase() == GameState.GamePhase.ATTACK) return false;
		if (ability.crystalCost() > 0 && mw.playerCrystals(isP1) < ability.crystalCost()) return false;
		if (!selfMillCostSatisfied(ability, isP1)) return false;
		if (!bzCostsSatisfied(ability, source, isP1)) return false;
		if (!rfgCostsSatisfied(ability, source, isP1)) return false;
		for (ReturnToHandCost rth : ability.returnToHandCosts())
			if (!rfthCostSatisfied(rth, isP1)) return false;
		for (CounterCost cc : ability.counterCosts())
			if (!counterCostSatisfied(cc, source)) return false;
		if (!UseConditions.met(mw, ability, source, isP1)) return false;
		if (!mw.stackHoldsWhatItActsOn(ability, source, isP1)) return false;
		if (!mw.abilityHasActivationTarget(ability, source, isP1)) return false;
		return mw.canAffordAbilityCost(ability, isP1, mw.cardsReservedByOtherCosts(ability, source, isP1));
	}

	/**
	 * Returns {@code true} if an action ability whose source is in the Break Zone
	 * can currently be activated.
	 */
	boolean canActivateBzAbility(ActionAbility ability, CardData source, boolean isP1) {
		// P1's use waits on Respond while the opponent's entry is on the Stack (stackLetsP1Act).
		if (isP1 && !mw.stackLetsP1Act()) return false;
		if (!abilityPhaseOpen(isP1)) return false;
		// "during your Main Phase" (The Emperor 14-027R) rules out the Attack Phase.
		if (ability.mainPhaseOnly() && mw.gameState.getCurrentPhase() == GameState.GamePhase.ATTACK) return false;
		if (ability.yourTurnOnly() || ability.mainPhaseOnly()) {
			GameState.Player activePlayer = isP1 ? GameState.Player.P1 : GameState.Player.P2;
			if (mw.gameState.getCurrentPlayer() != activePlayer) return false;
		}
		if (ability.oncePerTurn()
				&& mw.usedOncePerTurnAbilities.getOrDefault(source, Set.of()).contains(ability.effectText()))
			return false;
		// The same use conditions a field ability answers to — "Damage N --" (Ardyn 26-122H), a
		// control condition (25-017R, 21-134S), a card that entered this turn (21-057R Fran).
		if (!UseConditions.met(mw, ability, source, isP1)) return false;
		if (ability.crystalCost() > 0 && mw.playerCrystals(isP1) < ability.crystalCost()) return false;
		if (!selfMillCostSatisfied(ability, isP1)) return false;
		if (!bzCostsSatisfied(ability, source, isP1)) return false;
		if (!rfgCostsSatisfied(ability, source, isP1)) return false;
		for (ReturnToHandCost rth : ability.returnToHandCosts())
			if (!rfthCostSatisfied(rth, isP1)) return false;
		for (CounterCost cc : ability.counterCosts())
			if (!counterCostSatisfied(cc, source)) return false;
		for (DiscardCost dc : ability.discardCosts())
			if (!discardCostSatisfied(dc, isP1)) return false;
		if (!dullForwardCostsSatisfied(ability.dullForwardCosts(), isP1, source)) return false;
		// An ability used from the Break Zone is an action ability like any other, so rule 11.6.5
		// binds it too: Undead Princess 19-052C's "Choose 1 Earth Forward." cannot be used while
		// no Earth Forward is on the board, and removing her from the game to find that out is
		// exactly the cost the rule exists to stop being paid.
		if (!mw.abilityHasActivationTarget(ability, source, isP1)) return false;
		return mw.canAffordAbilityCost(ability, isP1);
	}

	/**
	 * Resolves "put N [type] into the Break Zone" costs for a break-zone-origin ability
	 * by selecting the appropriate field cards. Named-card costs are auto-selected; type-
	 * based costs prompt the player to choose. Returns {@code null} if cancelled or unpayable.
	 */
	private List<ForwardTarget> resolveBzCostTargetsForBzAbility(List<BreakZoneCost> bzCosts, boolean isP1) {
		List<ForwardTarget> all = new ArrayList<>();
		for (BreakZoneCost bz : bzCosts) {
			List<ForwardTarget> eligible = eligibleBzFieldCards(bz, isP1);
			if (eligible.size() < bz.count()) {
				mw.logEntry("Not enough eligible field cards for Break Zone cost.");
				return null;
			}
			if (!bz.name().isEmpty()) {
				all.add(eligible.get(0)); // named card: auto-select first match
			} else if (eligible.size() == bz.count()) {
				all.addAll(eligible); // only one possible selection
			} else {
				String typeLabel = bz.cardType().isEmpty() ? "card" : bz.cardType();
				List<ForwardTarget> picks = mw.showForwardSelectDialog(eligible, bz.count(), false,
						"Break Zone Cost: Break " + bz.count() + " " + typeLabel + "(s)");
				if (picks == null || picks.size() < bz.count()) return null;
				all.addAll(picks);
			}
		}
		return all;
	}

	/** Payment dialog for an action ability activated from the Break Zone. */
	void showBzAbilityPaymentDialog(ActionAbility ability, CardData source, boolean isP1) {
		// Own discount then the opposing field's tax (The Emperor 20-092R) — see effectiveAbilityCost.
		final ActionAbility eff = mw.effectiveAbilityCost(ability, isP1);
		List<String> rawCost = eff.cpCost();
		List<BreakZoneCost> bzCosts = eff.breakZoneCosts();

		if (rawCost.isEmpty() && !eff.hasXCost()) {
			List<ForwardTarget> bzTargets = resolveBzCostTargetsForBzAbility(bzCosts, isP1);
			if (bzTargets == null) return;
			payAndReport(ability, eff, source, () -> {},
					new AbilityPayment(List.of(), List.of(), bzTargets, 0, -1, Map.of()), isP1);
			return;
		}

		new AbilityPaymentDialog(mw.frame, eff, source,
				mw.playerHand(isP1), mw.cpPayableBackupCards(isP1), mw.playerBackupStates(isP1), mw.playerBackupUrls(isP1),
				mw::showZoomAt, mw::hideZoom, null, mw.lightDarkDiscardGrants(isP1),
				eff.isSpecial() && mw.canPaySpecialCostWithCrystal(source, isP1),
				(discards, backups, xValue, sCostIdx, breaks) -> {
					List<ForwardTarget> bzTargets = resolveBzCostTargetsForBzAbility(bzCosts, isP1);
					if (bzTargets == null) return;
					payAndReport(ability, eff, source, () -> {},
							new AbilityPayment(discards, backups, bzTargets, xValue, sCostIdx, breaks), isP1);
				}, mw.breakForCpBackupSlots(isP1), b -> mw.cpElementsOf(b, isP1, null))
			.show();
	}

	/**
	 * Builds the BZ-target list for an action ability's "put ... into the Break Zone" cost.
	 * A cost that names the source's own card ("Put [self] into the Break Zone") is a
	 * self-reference to THIS instance, so it breaks the source directly with no player choice —
	 * even when other copies of the same name are on the field.  Other costs select among the
	 * eligible field cards when more than {@code count} qualify: P1 is prompted, and P2 — only
	 * ever the CPU here, through {@link #executeP2AbilityActivation} — gives up its cheapest.
	 */
	List<ForwardTarget> autoResolveBzTargets(CardData source, List<BreakZoneCost> bzCosts, boolean isP1) {
		if (bzCosts.isEmpty()) return List.of();
		List<ForwardTarget> result = new ArrayList<>();
		ForwardTarget own = namesItself(source, bzCosts) ? findSourceOnField(source, isP1) : null;

		for (BreakZoneCost bz : bzCosts) {
			// "Put [self] into the Break Zone" — the card naming itself means this specific instance.
			if (!bz.name().isEmpty() && meetsCardNameFilter(source, bz.name())) {
				ForwardTarget self = findSourceOnField(source, isP1);
				if (self != null) { result.add(self); continue; }
			}
			List<ForwardTarget> eligible = eligibleBzFieldCards(bz, isP1).stream().filter(t -> !t.equals(own)).toList();
			if (eligible.size() <= bz.count()) result.addAll(eligible);
			else if (!isP1) result.addAll(mw.aiCheapestOwnTargets(eligible, bz.count(), source));
			else {
				String strAmt = bz.count() > 1 ? " cards" : " card";
				String text = "Select " + bz.count() + strAmt + " to put into the Break Zone.";
				result.addAll(mw.selectFieldTargetsInPlace(eligible, bz.count(), false, text));
			}
		}
		return result;
	}

	/** Finds the field position of {@code source} by object identity, or {@code null} if not found. */
	private ForwardTarget findSourceOnField(CardData source, boolean isP1) { return mw.findFieldSlot(source, isP1); }


	// =========================================================================================
	// Cost satisfaction checks
	// =========================================================================================
	boolean bzCostSatisfied(BreakZoneCost bz, boolean isP1) {
		return eligibleBzFieldCards(bz, isP1).size() >= bz.count();
	}

	/**
	 * Whether {@code isP1} has the cards {@code ability} of {@code source} puts into the Break Zone. "put Notsugo and 1
	 * Monster into the Break Zone" (23-015C) is two cards, though Notsugo is a Monster itself.
	 */
	boolean bzCostsSatisfied(ActionAbility ability, CardData source, boolean isP1) {
		ForwardTarget own = namesItself(source, ability.breakZoneCosts()) ? findSourceOnField(source, isP1) : null;
		return ability.breakZoneCosts().stream().allMatch(bz -> own == null || !bz.name().isEmpty() ? bzCostSatisfied(bz, isP1)
				: eligibleBzFieldCards(bz, isP1).stream().filter(t -> !t.equals(own)).count() >= bz.count());
	}

	/** Whether {@code source} is itself one of the cards {@code bzCosts} asks for by name. */
	private static boolean namesItself(CardData source, List<BreakZoneCost> bzCosts) {
		return bzCosts.stream().anyMatch(bz -> !bz.name().isEmpty() && meetsCardNameFilter(source, bz.name()));
	}

	/**
	 * How many counters a variable ("remove X …") cost spends this activation, between 1 and the
	 * number currently on {@code source}.
	 *
	 * <p>The effect these costs pay for reads X as an exact cost to match in the Break Zone
	 * (Lenna 12-109L, Leo 13-067L: "If its cost is X, play it onto the field."), so the amounts
	 * worth choosing are the costs actually sitting there. The human is offered those, and the AI
	 * takes the most expensive one it can reach — spending more counters than any Break Zone card
	 * costs would buy nothing.
	 *
	 * <p>Crosses as an {@link ChoiceKind#OPTION}, a position in that list: both clients build it
	 * from the same Break Zone, and a list of one is taken on both without asking.
	 */
	private int chooseVariableCounterAmount(CounterCost cc, String effectText, CardData source, boolean isP1) {
		int available = mw.gameState.getCounters(source, cc.counterName());
		if (available <= 1) return available;

		// The distinct costs within reach of the Break Zone Forwards the effect can choose,
		// ascending — the only X values that can pay off: Leo's "other than Card Name Leo, Light or
		// Dark" leaves those out. Falls back to the full range when the zone offers nothing, so the
		// player is never blocked from spending by a heuristic.
		TargetSpec spec = ActionResolver.targetSpec(effectText, source);
		Stream<CardData> choosable = spec != null && spec.zone() != null
				? mw.eligibleChoiceTargets(spec, source, isP1, false).stream().map(this::breakZoneCard)
				: (isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).stream()
						.filter(CardData::isForward);
		List<Integer> useful = choosable
				.map(CardData::cost)
				.filter(c -> c >= 1 && c <= available)
				.distinct().sorted().toList();
		if (useful.isEmpty()) {
			List<Integer> all = new ArrayList<>();
			for (int i = 1; i <= available; i++) all.add(i);
			useful = all;
		}

		if (useful.size() == 1) return useful.get(0);

		List<Integer> amounts = useful;
		List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.OPTION)
				.prompting("Waiting for your opponent to choose how many " + cc.counterName()
						+ " Counters to remove...")
				.locally(() -> {
					Object[] options = amounts.stream().map(n -> "X = " + n).toArray();
					int choice = mw.showEffectOptionDialog(
							"<html><body style='width:320px'>" + source.name() + " has <b>" + available + "</b> "
							+ cc.counterName() + " Counter(s).<br><br>Remove how many? The number removed is the "
							+ "cost this ability can play back from your Break Zone.</body></html>",
							source.name() + " — remove " + cc.counterName() + " Counters", options);
					return List.of(choice >= 0 && choice < amounts.size() ? choice : 0);
				})
				// AI: the biggest it can actually use
				.byCpu(() -> {
					Integer x = aiXFor(effectText, source, isP1, available);
					return List.of(x != null && amounts.contains(x) ? amounts.indexOf(x) : amounts.size() - 1);
				})
				.legalWhen(a -> a.size() == 1 && a.get(0) >= 0 && a.get(0) < amounts.size(),
						"only " + amounts + " are amounts it can remove here"));
		return answer.isEmpty() ? amounts.get(0) : amounts.get(answer.get(0));
	}

	/**
	 * The Characters that may give up counters for {@code cc}, a {@link CounterCost#fromChosenCharacter}
	 * cost of an ability of {@code isP1}'s: either player's, unless it says "you control", holding the
	 * whole amount — or any of it, when it may be gathered from several.
	 */
	private List<ForwardTarget> counterCostHolders(CounterCost cc, boolean isP1) {
		int each = cc.fromSeveralCharacters() ? 1 : cc.count();
		List<ForwardTarget> holders = new ArrayList<>();
		for (boolean side : new boolean[] { isP1, !isP1 }) {
			if (side != isP1 && cc.fromOwnCharacterOnly()) continue;
			for (ForwardTarget t : fieldTargetsOf(side)) {
				CardData c = fieldCardData(t);
				if (c != null && mw.gameState.getCounters(c, cc.counterName()) >= each) holders.add(t);
			}
		}
		return holders;
	}

	/** Every card on {@code side}'s field: Forwards, then Backups, then Monsters. */
	private List<ForwardTarget> fieldTargetsOf(boolean side) {
		List<ForwardTarget> all = new ArrayList<>();
		for (int i = 0; i < mw.playerForwardCards(side).size(); i++)
			all.add(new ForwardTarget(side, i, ForwardTarget.CardZone.FORWARD));
		CardData[] backups = mw.playerBackupCards(side);
		for (int i = 0; i < backups.length; i++)
			if (backups[i] != null) all.add(new ForwardTarget(side, i, ForwardTarget.CardZone.BACKUP));
		for (int i = 0; i < mw.playerMonsterCards(side).size(); i++)
			all.add(new ForwardTarget(side, i, ForwardTarget.CardZone.MONSTER));
		return all;
	}

	/**
	 * Pays a {@link CounterCost#fromChosenCharacter} cost: the payer picks the Character that gives up
	 * the counters, one pick per counter when they may come from several. A single holder is not asked
	 * about. The CPU takes them from the opponent's Characters first, then from the fullest of its own.
	 */
	private void payCounterCostFromCharacters(CounterCost cc, CardData source, boolean isP1) {
		boolean several = cc.fromSeveralCharacters();
		int per = several ? 1 : cc.count();
		for (int owed = cc.count(); owed > 0; owed -= per) {
			List<ForwardTarget> holders = counterCostHolders(cc, isP1);
			if (holders.isEmpty()) return;
			ForwardTarget from = holders.get(0);
			if (holders.size() > 1) {
				String title = source.name() + " — remove " + per + " " + cc.counterName() + " Counter from"
						+ (several ? " (" + owed + " left)" : "");
				List<ForwardTarget> picks = mw.selectChosenTargets(isP1, holders, 1, title,
						"Waiting for your opponent to choose where to remove a counter from...",
						() -> mw.selectFieldTargetsInPlace(holders, 1, false, title),
						() -> List.of(holders.stream()
								.min(Comparator.comparing((ForwardTarget t) -> t.isP1() == isP1)
										.thenComparingInt(t -> -mw.gameState.getCounters(fieldCardData(t), cc.counterName())))
								.orElse(holders.get(0))));
				if (!picks.isEmpty()) from = picks.get(0);
			}
			mw.buildGameContext(isP1).removeCounters(fieldCardData(from), cc.counterName(), per);
		}
	}

	/** True when {@code cc}, a cost of {@code source}'s ability, has enough counters to be paid with. */
	boolean counterCostSatisfied(CounterCost cc, CardData source) {
		if (cc.fromChosenCharacter()) {
			boolean isP1 = findSourceOnField(source, true) != null;
			List<ForwardTarget> holders = counterCostHolders(cc, isP1);
			return cc.fromSeveralCharacters()
					? holders.stream().mapToInt(t -> mw.gameState.getCounters(fieldCardData(t), cc.counterName())).sum()
							>= cc.count()
					: !holders.isEmpty();
		}
		if (!source.name().equalsIgnoreCase(cc.cardName())) return false;
		// A variable cost names no amount, so what it needs is something to spend: X = 0 buys
		// nothing, since no Forward in the corpus costs 0.
		int required = cc.variable() ? 1 : cc.count();
		return mw.gameState.getCounters(source, cc.counterName()) >= required;
	}

	/**
	 * Every active card on {@code isP1}'s field that may pay {@code dfc}, by where it is: Forwards,
	 * then Backups, then Monsters.
	 *
	 * <p>{@link DullForwardCost#cardType} says which types the cost accepts, {@code null} being a
	 * Forward. A Monster or a Backup that is also a Forward right now is one, and pays as one.
	 *
	 * <p>Read by both the availability check and the payment: an ability offered on a pool the
	 * payment then refuses is an ability that cannot be used, so the two have to ask the same
	 * question. An alternate cast cost's dull clause ({@link MainWindow#canPayAltDullCost}) asks it too.
	 */
	Map<ForwardTarget, CardData> dullCostPayers(DullForwardCost dfc, boolean isP1) {
		String  type       = dfc.cardType() == null ? "Forward" : dfc.cardType();
		boolean characters = "Character".equalsIgnoreCase(type);
		boolean either     = DullForwardCost.FORWARD_OR_BACKUP.equalsIgnoreCase(type);
		boolean forwards   = characters || either || "Forward".equalsIgnoreCase(type);
		boolean backups    = characters || either || "Backup".equalsIgnoreCase(type);
		boolean monsters   = characters || "Monster".equalsIgnoreCase(type);
		List<CardData>  fwds  = isP1 ? mw.p1ForwardCards  : mw.p2ForwardCards;
		List<CardState> fwdSt = isP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
		CardData[]      bkps  = isP1 ? mw.p1BackupCards   : mw.p2BackupCards;
		CardState[]     bkpSt = isP1 ? mw.p1BackupStates  : mw.p2BackupStates;
		List<CardData>  mons  = isP1 ? mw.p1MonsterCards  : mw.p2MonsterCards;
		List<CardState> monSt = isP1 ? mw.p1MonsterStates : mw.p2MonsterStates;
		Map<ForwardTarget, CardData> out = new LinkedHashMap<>();
		for (int i = 0; i < fwds.size(); i++)
			if (forwards && fwdSt.get(i) == CardState.ACTIVE && dullForwardCostMatches(dfc, fwds.get(i)))
				out.put(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD), fwds.get(i));
		for (int i = 0; i < bkps.length; i++)
			if (bkps[i] != null && bkpSt[i] == CardState.ACTIVE
					&& (backups || forwards && mw.actsAsForward(bkps[i], isP1)) && dullForwardCostMatches(dfc, bkps[i]))
				out.put(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP), bkps[i]);
		for (int i = 0; i < mons.size(); i++)
			if (monSt.get(i) == CardState.ACTIVE
					&& (monsters || forwards && mw.actsAsForward(mons.get(i), isP1)) && dullForwardCostMatches(dfc, mons.get(i)))
				out.put(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER), mons.get(i));
		return out;
	}

	/** Overload for callers with no source card in hand; the source can then never stand in. */
	boolean dullForwardCostSatisfied(DullForwardCost dfc, boolean isP1) {
		return dullForwardCostSatisfied(dfc, isP1, null);
	}

	boolean dullForwardCostSatisfied(DullForwardCost dfc, boolean isP1, CardData source) {
		List<CardData> payers = dullCostPayerPool(dfc, isP1);
		// 7-128H Yuri may dull himself in place of one of the cards asked for, so the pool needs
		// one fewer from the field. The source is exempt from the same-Element rule: the printed
		// alternative asks it of the Backups, not of him.
		int needed = dfc.count();
		if (dfc.sourceReplacesOne() && activeFieldSlotOf(source, isP1) != null) needed--;
		if (needed <= 0) return true;
		if (!dfc.sameElement()) return payers.size() >= needed;

		// One Element has to run through the whole set, so the pool is only as deep as its best
		// Element — six Backups across six Elements pay for nothing.
		return largestSameElementGroup(payers) >= needed;
	}

	/**
	 * Whether all of {@code costs} can be paid together, no card dulled for two of them: 28-111H
	 * Yuna's "Dull active Yuna and 1 active Category X Character" needs a Category X Character
	 * other than Yuna, though Yuna alone meets each half on its own. 11-117R Ceodore's Cecil and
	 * Rosa are the other pair.
	 *
	 * <p>The set-wide rules (one shared Element, the source standing in for one) belong to costs
	 * printed alone (7-128H Yuri), so a set carrying one is judged a cost at a time.
	 */
	boolean dullForwardCostsSatisfied(List<DullForwardCost> costs, boolean isP1, CardData source) {
		for (DullForwardCost dfc : costs)
			if (!dullForwardCostSatisfied(dfc, isP1, source)) return false;
		if (costs.size() < 2 || costs.stream().anyMatch(d -> d.sameElement() || d.sourceReplacesOne()))
			return true;
		// One slot per card asked for, each holding the pool its cost draws on.
		List<List<CardData>> slots = new ArrayList<>();
		for (DullForwardCost dfc : costs) {
			List<CardData> pool = dullCostPayerPool(dfc, isP1);
			for (int k = 0; k < dfc.count(); k++) slots.add(pool);
		}
		return fillDistinct(slots, 0, new ArrayList<>());
	}

	/** Whether slots {@code i} onward can each take a card from their pool not already in {@code used}. */
	private static boolean fillDistinct(List<List<CardData>> slots, int i, List<CardData> used) {
		if (i == slots.size()) return true;
		for (CardData c : slots.get(i)) {
			if (used.contains(c)) continue;
			used.add(c);
			if (fillDistinct(slots, i + 1, used)) return true;
			used.remove(used.size() - 1);
		}
		return false;
	}

	/** The cards of {@link #dullCostPayers}. */
	List<CardData> dullCostPayerPool(DullForwardCost dfc, boolean isP1) {
		return new ArrayList<>(dullCostPayers(dfc, isP1).values());
	}

	/**
	 * The cards to dull for {@code dfc}, or {@code null} when the board cannot pay or P1 backed
	 * out. {@code targets} is every field card that matches the cost's per-card filters.
	 *
	 * <p>Most costs are a plain counted pick out of that pool. 7-128H Yuri is not: his picks must
	 * share an Element <em>with one another</em>, and dulling Yuri himself may stand in for one of
	 * them. A constraint between picks is not something one counted dialog can express, so P1
	 * takes them one at a time and the pool narrows to the Elements still in play after each.
	 *
	 * <p>Asked after the payment has committed, so each pick goes through {@link MainWindow#decide}:
	 * a remote payer's client sends it, and this one — replaying the same payment — waits for it.
	 * A pool with no choice in it (exactly as many cards as the cost takes, or one left for a step)
	 * is taken on both clients without asking, so nothing crosses for it.
	 */
	private List<ForwardTarget> selectDullCostTargets(DullForwardCost dfc, List<ForwardTarget> targets,
			Map<ForwardTarget, CardData> cardOf, CardData source, boolean isP1) {
		ForwardTarget sourceTarget = dfc.sourceReplacesOne() ? activeFieldSlotOf(source, isP1) : null;
		String waitPrompt = "Waiting for your opponent to choose what to dull for "
				+ source.name() + "'s cost...";
		if (!dfc.sameElement() && sourceTarget == null) {
			if (targets.size() < dfc.count()) return null;
			if (targets.size() == dfc.count()) return new ArrayList<>(targets);
			List<ForwardTarget> picks = mw.selectOwnFieldTargets(isP1, targets, dfc.count(), false,
					"Dull Cost", waitPrompt, () -> new ArrayList<>(mw.aiDullsFirst(targets, dfc.count(), source)));
			return picks.size() < dfc.count() ? null : picks;
		}
		// The CPU plans the whole set up front and answers each step from the plan.
		List<ForwardTarget> plan = isP1 ? null : planP2DullCostTargets(dfc, targets, cardOf, sourceTarget);

		List<ForwardTarget> chosen = new ArrayList<>();
		Set<String> shared = null;            // null until the first field pick fixes the Elements
		for (int n = 0; n < dfc.count(); n++) {
			List<ForwardTarget> step = new ArrayList<>();
			for (ForwardTarget t : targets) {
				if (chosen.contains(t)) continue;
				if (shared != null && Collections.disjoint(shared, mw.effectiveElements(cardOf.get(t))))
					continue;
				step.add(t);
			}
			// The source is offered alongside, and is exempt from the shared-Element rule: the
			// printed alternative asks that of the Backups, not of Yuri.
			if (sourceTarget != null && !chosen.contains(sourceTarget)) step.add(sourceTarget);
			if (step.isEmpty()) return null;
			int stepIdx = n;
			ForwardTarget t = step.size() == 1 ? step.get(0)
					: mw.selectOwnFieldTarget(isP1, step, "Dull Cost", waitPrompt,
							() -> plan == null || plan.size() <= stepIdx ? null : plan.get(stepIdx));
			if (t == null) return null;
			chosen.add(t);
			if (t.equals(sourceTarget)) continue;
			List<String> elems = mw.effectiveElements(cardOf.get(t));
			if (shared == null) shared = new LinkedHashSet<>(elems);
			else shared.retainAll(elems);
		}
		return chosen;
	}

	/**
	 * P2's version: take the deepest single-Element group outright, and fall back on dulling the
	 * source only when the field is one card short of paying on its own.
	 */
	private List<ForwardTarget> planP2DullCostTargets(DullForwardCost dfc, List<ForwardTarget> targets,
			Map<ForwardTarget, CardData> cardOf, ForwardTarget sourceTarget) {
		List<ForwardTarget> group = dfc.sameElement()
				? deepestSameElementGroup(targets, cardOf) : targets;
		if (group.size() >= dfc.count()) return new ArrayList<>(group.subList(0, dfc.count()));
		if (sourceTarget != null && group.size() >= dfc.count() - 1) {
			List<ForwardTarget> out = new ArrayList<>(group.subList(0, dfc.count() - 1));
			out.add(sourceTarget);
			return out;
		}
		return null;
	}

	/** The largest set of {@code targets} sharing one Element, as targets rather than a count. */
	private List<ForwardTarget> deepestSameElementGroup(List<ForwardTarget> targets,
			Map<ForwardTarget, CardData> cardOf) {
		Map<String, List<ForwardTarget>> byElement = new LinkedHashMap<>();
		for (ForwardTarget t : targets)
			for (String e : mw.effectiveElements(cardOf.get(t)))
				byElement.computeIfAbsent(e, k -> new ArrayList<>()).add(t);
		return byElement.values().stream()
				.max(Comparator.comparingInt(List::size)).orElse(List.of());
	}

	/** The field slot {@code source} occupies while active, or {@code null} if it cannot be dulled. */
	ForwardTarget activeFieldSlotOf(CardData source, boolean isP1) {
		if (source == null) return null;
		List<CardData>  fwds  = isP1 ? mw.p1ForwardCards  : mw.p2ForwardCards;
		List<CardState> fwdSt = isP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
		for (int i = 0; i < fwds.size(); i++)
			if (fwds.get(i) == Priming.acting(source) && fwdSt.get(i) == CardState.ACTIVE)
				return new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD);
		CardData[]  bkps  = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
		CardState[] bkpSt = isP1 ? mw.p1BackupStates : mw.p2BackupStates;
		for (int i = 0; i < bkps.length; i++)
			if (bkps[i] == source && bkpSt[i] == CardState.ACTIVE)
				return new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP);
		return null;
	}

	/**
	 * The size of the largest subset of {@code pool} sharing one Element. A multi-element card
	 * counts towards every Element it carries, which is what lets it join whichever group the
	 * player is assembling.
	 */
	private int largestSameElementGroup(List<CardData> pool) {
		Map<String, Integer> byElement = new LinkedHashMap<>();
		for (CardData c : pool)
			for (String e : mw.effectiveElements(c))
				byElement.merge(e, 1, Integer::sum);
		return byElement.values().stream().mapToInt(Integer::intValue).max().orElse(0);
	}

	boolean discardCostSatisfied(DiscardCost dc, boolean isP1) {
		// Payers, not candidates: an "each of a different card type" cost is not satisfied by a hand
		// of three Forwards, and offering the ability on that hand only leads P1 to a picker that
		// will not let them complete the selection.
		return discardCostPayerIdxs(dc, mw.playerHand(isP1), Set.of()).size() >= dc.count();
	}

	/**
	 * Hand slots that can pay {@code dc}, skipping {@code excludedIdxs} — slots already spoken for
	 * by another cost on the same activation.  The shape
	 * {@code ComputerPlayer.p2PlanAbilityPayment} needs to reserve payers before its CP planner
	 * spends the hand, and the same order the P2 payment below selects in, so the slots the planner
	 * sets aside are slots the payment will accept.
	 */
	List<Integer> discardCostCandidateIdxs(DiscardCost dc, List<CardData> hand,
			Collection<Integer> excludedIdxs) {
		List<Integer> eligible = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			if (excludedIdxs.contains(i)) continue;
			if (meetsDiscardCost(hand.get(i), dc)) eligible.add(i);
		}
		return eligible;
	}

	/**
	 * {@link #discardCostCandidateIdxs} for {@code ability} of {@code source}'s: a cost naming the card
	 * itself, on an ability used from hand (18-043C Thief's "discard Thief"), is paid with that card and
	 * not with another of its name.
	 */
	List<Integer> discardCostCandidateIdxs(ActionAbility ability, CardData source, DiscardCost dc,
			List<CardData> hand, Collection<Integer> excludedIdxs) {
		if (!ability.whileCardInHand() || dc.cardName() == null || !meetsCardNameFilter(source, dc.cardName()))
			return discardCostCandidateIdxs(dc, hand, excludedIdxs);
		int itself = hand.indexOf(source);
		return itself < 0 || excludedIdxs.contains(itself) ? List.of() : List.of(itself);
	}

	/**
	 * {@link #discardCostCandidateIdxs} narrowed to slots P2 may spend <em>together</em>: the same
	 * list when {@code dc} constrains nothing but the individual card, and one slot per card type
	 * when it reads "each of a different card type" (Ashe 5-114L). A caller pays {@code dc} when the
	 * result holds at least {@code dc.count()} slots, and spends its first {@code dc.count()}.
	 *
	 * <p>Taking the first card of each type is what makes that test correct rather than merely
	 * convenient: it yields as many distinct types as the hand can offer, so a shortfall here means
	 * no selection of any kind could have paid the cost.
	 *
	 * <p>Read by both P2's payment and {@code ComputerPlayer.p2PlanAbilityPayment}. The set rule has
	 * to be shared exactly as the per-card rule is — a planner that reserves three Forwards for a
	 * cost the payment then refuses to pay with them has planned for a cost it cannot pay.
	 * {@link CardFilters#discardTypeKey} is the same reading of "card type" that P1's picker
	 * enforces by hand, so the two players are held to one rule.
	 */
	List<Integer> discardCostPayerIdxs(DiscardCost dc, List<CardData> hand,
			Collection<Integer> excludedIdxs) {
		return payersAmong(discardCostCandidateIdxs(dc, hand, excludedIdxs), dc, hand);
	}

	/**
	 * {@link #discardCostPayerIdxs} for {@code ability} of {@code source}'s, whose cost may name the card itself; cards of the
	 * Element its effect does more for come first.
	 */
	List<Integer> discardCostPayerIdxs(ActionAbility ability, CardData source, DiscardCost dc,
			List<CardData> hand, Collection<Integer> excludedIdxs) {
		List<Integer> eligible = new ArrayList<>(discardCostCandidateIdxs(ability, source, dc, hand, excludedIdxs));
		Matcher more = DISCARD_ADDS_TO_IT.matcher(ability.effectText());
		if (more.find()) eligible.sort(Comparator.comparing(i -> !hand.get(i).containsElement(more.group("element"))));
		return payersAmong(eligible, dc, hand);
	}

	/** "If the discarded card is of Earth Element, deal it 6000 damage instead." (26-010C Onion Knight) */
	private static final Pattern DISCARD_ADDS_TO_IT = Pattern.compile("(?i)\\bIf\\s+the\\s+discarded\\s+card\\s+is\\s+(?:of\\s+|an?\\s+)?"
			+ "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\b");

	private static List<Integer> payersAmong(List<Integer> eligible, DiscardCost dc, List<CardData> hand) {
		if (!dc.eachDifferentType()) return eligible;
		List<Integer> distinct = new ArrayList<>();
		Set<String> typesTaken = new HashSet<>();
		for (int i : eligible)
			if (typesTaken.add(discardTypeKey(hand.get(i)))) distinct.add(i);
		return distinct;
	}

	/**
	 * Whether {@code card} satisfies the filters on {@code dfc}. Shared with the dull-based
	 * alternate cast cost (Nine 13-123L), which pays with the same kind of requirement.
	 */
	boolean dullForwardCostMatches(DullForwardCost dfc, CardData card) {
		// "other than [Name]" — Steiner 4-129L cannot pay his own cost with himself, and the bar is
		// by name, so a second copy of him cannot pay it either.
		if (dfc.exceptCardName() != null
				&& CardFilters.meetsCardNameFilter(card, dfc.exceptCardName())) return false;
		if (dfc.cardName() != null) {
			// Cloud 29-005L pays with either of two named Forwards ("dull 1 active Card Name Tifa
			// or Card Name Aerith"), the same alternative the Job branch below reads off the same
			// field. Without it his special ability could never be paid for with Aerith.
			boolean nameMatch   = CardFilters.meetsCardNameFilter(card, dfc.cardName());
			boolean orNameMatch = dfc.orCardName() != null
					&& CardFilters.meetsCardNameFilter(card, dfc.orCardName());
			if (!nameMatch && !orNameMatch) return false;
		}
		if (dfc.element()  != null && !dfc.element().isEmpty() && !mw.effectiveContainsElement(card, dfc.element())) return false;
		if (dfc.job() != null) {
			boolean jobMatch    = mw.meetsJobFilterEffective(card, dfc.job());
			boolean orNameMatch = dfc.orCardName() != null && CardFilters.meetsCardNameFilter(card, dfc.orCardName());
			if (!jobMatch && !orNameMatch) return false;
		}
		if (dfc.category() != null) {
			if (!mw.meetsCategoryFilter(card, dfc.category())) return false;
		}
		if (dfc.maxCost() >= 0 && card.cost() > dfc.maxCost()) return false;
		return true;
	}

	/**
	 * Every field card of {@code type} the given player controls — "N Backups you control", with
	 * no filter beyond the type. "Character" means all three; a Monster or Backup acting as a Forward is one.
	 */
	List<ForwardTarget> ownFieldCardsOfType(String type, boolean isP1) {
		String t = type == null ? "" : type.toLowerCase(Locale.ROOT).replaceAll("s$", "");
		boolean any = t.equals("character");
		return mw.slotsOfType(isP1, any || t.equals("forward"), any || t.equals("backup"), any || t.equals("monster"));
	}

	/**
	 * A Break Zone cost's type read by Job or name: "Job Rebel other than Leila" (30-099H), "Job Monk
	 * or Card Name Monk other than Ursula" (11-064L), "Job PSICOM" (23-027C Jihl Nabaat), "Card Name
	 * Ormi or 1 Card Name Logos" (2-096H Leblanc). Any Character of that Job or name, less the cards
	 * named after "other than".
	 */
	private static final Pattern BZ_COST_JOB_OR_NAME = Pattern.compile(
		"(?i)^(?:Job\\s+(?<job>.+?)(?:\\s+or\\s+Card\\s+Name\\s+(?<orName>.+?))?"
		+ "|Card\\s+Name\\s+(?<name>.+?)(?:\\s+or\\s+(?:1\\s+)?Card\\s+Name\\s+(?<altName>.+?))?)"
		+ "(?:\\s+other\\s+than\\s+(?<except>.+))?$");

	/**
	 * A Break Zone cost's type read by card type, singular or plural: "Backups" (21-008R), "Ice
	 * Backups" (6-027L Kuja), "Characters" (14-106H Golbez), "Category VII Forward" (11-136S Cloud),
	 * "Backup other than Cannoneer" (3-115C), "Forward without 《Multicard》" (4-094R Magic Pot),
	 * "Character you control owned by your opponent" (16-129L Chaos).
	 */
	private static final Pattern BZ_COST_CARD_TYPE = Pattern.compile(
		"(?i)^(?:Category\\s+(?<category>\\S+)\\s+|(?<element>\\S+)\\s+)?(?<type>Forward|Backup|Monster|Character)s?"
		+ "(?:\\s+other\\s+than\\s+(?<except>.+?))?(?<single>\\s+without\\s+《Multicard》)?"
		+ "(?:\\s+you\\s+control(?<borrowed>\\s+owned\\s+by\\s+your\\s+opponent)?)?$");

	private List<ForwardTarget> eligibleBzFieldCards(BreakZoneCost bz, boolean isP1) {
		List<ForwardTarget> result = new ArrayList<>();
		List<CardData> fwds = mw.playerForwardCards(isP1);
		List<CardData> mons = mw.playerMonsterCards(isP1);
		CardData[]     bkps = mw.playerBackupCards(isP1);
		Matcher jobOrName = bz.name().isEmpty() ? BZ_COST_JOB_OR_NAME.matcher(bz.cardType().trim()) : null;
		if (jobOrName != null && jobOrName.matches()) {
			String job    = jobOrName.group("job");
			String name   = jobOrName.group("name") != null ? jobOrName.group("name") : jobOrName.group("orName");
			String except = jobOrName.group("except");
			String alt    = jobOrName.group("altName");
			Predicate<CardData> fits = c -> (job != null && mw.meetsJobFilterEffective(c, job.trim())
					|| name != null && meetsCardNameFilter(c, name.trim())
					|| alt != null && meetsCardNameFilter(c, alt.trim()))
					&& (except == null || !c.name().equalsIgnoreCase(except.trim()));
			for (int i = 0; i < fwds.size(); i++)
				if (fits.test(fwds.get(i))) result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
			for (int i = 0; i < mons.size(); i++)
				if (fits.test(mons.get(i))) result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
			for (int i = 0; i < bkps.length; i++)
				if (bkps[i] != null && fits.test(bkps[i]))
					result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
			return result;
		}
		if (!bz.name().isEmpty()) {
			for (int i = 0; i < fwds.size(); i++)
				if (meetsCardNameFilter(fwds.get(i), bz.name()))
					result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
			for (int i = 0; i < mons.size(); i++)
				if (meetsCardNameFilter(mons.get(i), bz.name()))
					result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
			for (int i = 0; i < bkps.length; i++)
				if (bkps[i] != null && meetsCardNameFilter(bkps[i], bz.name()))
					result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
			return result;
		}
		Matcher m = BZ_COST_CARD_TYPE.matcher(bz.cardType().trim());
		if (!m.matches()) return result;
		String type     = m.group("type").toLowerCase(Locale.ROOT);
		String category = m.group("category");
		String element  = m.group("element");
		String except   = m.group("except");
		boolean single   = m.group("single") != null;
		boolean borrowed = m.group("borrowed") != null;
		boolean any      = type.equals("character");
		Predicate<CardData> fits = c -> mw.meetsCategoryFilter(c, category)
				&& (element == null || mw.effectiveContainsElement(c, element))
				&& (except == null || !meetsCardNameFilter(c, except.trim()))
				&& (!single || !c.multicard())
				&& (!borrowed || Boolean.valueOf(!isP1).equals(mw.gameState.getIdentity().get(c)));
		for (ForwardTarget t : mw.slotsOfType(isP1, any || type.equals("forward"), any || type.equals("backup"),
				any || type.equals("monster")))
			if (fits.test(mw.fieldCardDataOrNull(t))) result.add(t);
		result.sort(Comparator.comparing(t -> t.zone() != ForwardTarget.CardZone.MONSTER));
		return result;
	}

	boolean rfgCostSatisfied(RemoveFromGameCost rfg, boolean isP1) {
		if (rfg.count() == -1) return true; // "all" — always payable
		return switch (rfg.zone()) {
			case "DECK"       -> (isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size() >= rfg.count();
			case "HAND"       -> eligibleRfgHandIndices(rfg, null, isP1).size() >= rfg.count();
			case "BREAK_ZONE" -> eligibleRfgBzIndices(rfg, isP1).size() >= rfg.count();
			default           -> eligibleRfgFieldTargets(rfg, isP1).size() >= rfg.count();
		};
	}

	/**
	 * Whether {@code source}'s remove-from-game costs can all be paid at once. A card pays one of
	 * them: Chaos 20-069H, himself a Dark Character, does not also stand in for one of the 2 Dark
	 * Characters removed with him, and Gadgeteer 11-089C, himself a Backup, is not the 1 Backup
	 * removed with him.
	 */
	boolean rfgCostsSatisfied(ActionAbility ability, CardData source, boolean isP1) {
		Set<Integer> taken = new HashSet<>();
		Set<ForwardTarget> takenOnField = new HashSet<>();
		for (RemoveFromGameCost rfg : ability.removeFromGameCosts()) {
			if ("FIELD".equals(rfg.zone()) && rfg.count() != -1) {
				List<ForwardTarget> payers = new ArrayList<>(eligibleRfgFieldTargets(rfg, source, isP1));
				payers.removeAll(takenOnField);
				if (payers.size() < rfg.count()) return false;
				takenOnField.addAll(payers.subList(0, rfg.count()));
				continue;
			}
			if (!"BREAK_ZONE".equals(rfg.zone()) || rfg.count() == -1) {
				if (!rfgCostSatisfied(rfg, isP1)) return false;
				continue;
			}
			List<Integer> payers = new ArrayList<>(eligibleRfgBzIndices(rfg, ability, source, isP1));
			payers.removeAll(taken);
			if (payers.size() < rfg.count()) return false;
			taken.addAll(payers.subList(0, rfg.count()));
		}
		return true;
	}

	/**
	 * Hand slots that can pay {@code rfg} for an ability of {@code source}'s: a cost that names
	 * {@code source} itself (16-030L's "remove Shantotto in your hand") is paid with it, not with another
	 * card of its name.
	 */
	List<Integer> eligibleRfgHandIndices(RemoveFromGameCost rfg, CardData source, boolean isP1) {
		List<CardData> hand = mw.playerHand(isP1);
		if (rfg.bareName() && source != null && meetsCardNameFilter(source, rfg.cardName())) {
			int itself = hand.indexOf(source);
			if (itself >= 0) return List.of(itself);
		}
		List<Integer> result = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (rfg.cardName() != null && !meetsCardNameFilter(c, rfg.cardName())) continue;
			if (rfg.element()  != null && !c.containsElement(rfg.element()))       continue;
			if (rfg.cardType() != null && !matchesDiscardType(c, rfg.cardType()))  continue;
			result.add(i);
		}
		return result;
	}

	private List<Integer> eligibleRfgBzIndices(RemoveFromGameCost rfg, boolean isP1) {
		return eligibleRfgBzIndices(rfg, null, null, isP1);
	}

	/** The start of an ability that plays its own card, which therefore has to be there to be played. */
	private static final Pattern PLAYS_NAMED_CARD = Pattern.compile("(?i)^Play\\s+(?<name>.+?)\\s+onto\\s+the\\s+field\\b");

	/**
	 * As above, for a cost of {@code source}'s {@code ability}. One that names itself is paid by
	 * {@code source} alone. One that takes cards {@code source} is only one of leaves {@code source}
	 * out when the ability goes on to play it: Lightning 18-126L removes another Card Name Lightning,
	 * and The Emperor 14-027R is not one of his own 15 Ice cards.
	 */
	private List<Integer> eligibleRfgBzIndices(RemoveFromGameCost rfg, ActionAbility ability, CardData source,
			boolean isP1) {
		List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
		List<Integer> result = new ArrayList<>();
		if (rfg.bareName() && source != null && meetsCardNameFilter(source, rfg.cardName())) {
			for (int i = 0; i < bz.size(); i++) if (bz.get(i) == source) result.add(i);
			return result;
		}
		Matcher plays = PLAYS_NAMED_CARD.matcher(ability == null ? "" : ability.effectText().trim());
		boolean keepsSource = source != null && plays.find() && meetsCardNameFilter(source, plays.group("name"));
		for (int i = 0; i < bz.size(); i++) {
			CardData c = bz.get(i);
			if (keepsSource && c == source) continue;
			if (rfg.cardName() != null && !meetsCardNameFilter(c, rfg.cardName())) continue;
			if (rfg.element()  != null && !c.containsElement(rfg.element()))          continue;
			if (rfg.cardType() != null && !matchesDiscardType(c, rfg.cardType()))     continue;
			result.add(i);
		}
		return result;
	}

	/** The cards the CPU takes out of its Break Zone to pay for {@code ability} of {@code source}'s: those it will miss least. */
	List<CardData> cpuBreakZonePayment(ActionAbility ability, CardData source) {
		List<CardData> bz = mw.gameState.getP2BreakZone();
		Comparator<CardData> leastMissed = new BreakZoneWants(mw).leastMissedFirst();
		Set<Integer> taken = new LinkedHashSet<>();
		for (RemoveFromGameCost rfg : ability.removeFromGameCosts()) {
			if (!"BREAK_ZONE".equals(rfg.zone())) continue;
			List<Integer> payers = new ArrayList<>(eligibleRfgBzIndices(rfg, ability, source, false));
			payers.removeAll(taken);
			payers.sort(Comparator.comparing(bz::get, leastMissed));
			taken.addAll(rfg.count() == -1 ? payers : payers.subList(0, Math.min(rfg.count(), payers.size())));
		}
		return taken.stream().map(bz::get).toList();
	}

	/**
	 * The cards the CPU removes from its own field to pay {@code rfg} for an ability of {@code source}'s:
	 * its cheapest, and of two as cheap a dull one, which has given this turn's CP already.
	 */
	List<ForwardTarget> cpuFieldRemovals(RemoveFromGameCost rfg, CardData source) {
		List<ForwardTarget> payers = new ArrayList<>(eligibleRfgFieldTargets(rfg, source, false));
		payers.sort(Comparator.comparing(t -> mw.fieldSlotStateAt(t) != CardState.DULL));
		return mw.aiCheapestOwnTargets(payers, rfg.count(), source);
	}

	/** As below, for a cost of {@code source}'s: one that names it is paid with {@code source}, not with another copy. */
	private List<ForwardTarget> eligibleRfgFieldTargets(RemoveFromGameCost rfg, CardData source, boolean isP1) {
		if (rfg.bareName() && source != null && meetsCardNameFilter(source, rfg.cardName())) {
			ForwardTarget itself = mw.findFieldSlot(source, isP1);
			if (itself != null) return List.of(itself);
		}
		return eligibleRfgFieldTargets(rfg, isP1);
	}

	private List<ForwardTarget> eligibleRfgFieldTargets(RemoveFromGameCost rfg, boolean isP1) {
		List<ForwardTarget> result = new ArrayList<>();
		List<CardData> fwds = mw.playerForwardCards(isP1);
		List<CardData> mons = mw.playerMonsterCards(isP1);
		CardData[]     bkps = mw.playerBackupCards(isP1);
		for (int i = 0; i < fwds.size(); i++) {
			CardData c = fwds.get(i);
			if (!matchesRfgFieldFilter(c, rfg, isP1)) continue;
			result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
		}
		for (int i = 0; i < bkps.length; i++) {
			if (bkps[i] == null) continue;
			if (!matchesRfgFieldFilter(bkps[i], rfg, isP1)) continue;
			result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
		}
		for (int i = 0; i < mons.size(); i++) {
			if (!matchesRfgFieldFilter(mons.get(i), rfg, isP1)) continue;
			result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
		}
		return result;
	}

	/** Whether {@code c}, on {@code isP1}'s field, is of a field cost's {@code cardType}: a Monster or Backup acting as a Forward is one. */
	private boolean fieldCardMeetsCostType(CardData c, String cardType, boolean isP1) {
		return matchesDiscardType(c, cardType) || !c.isForward() && mw.actsAsForward(c, isP1)
				&& matchesDiscardType(c, cardType.replaceAll("(?i)\\bForward\\b", "Character"));
	}

	private boolean matchesRfgFieldFilter(CardData c, RemoveFromGameCost rfg, boolean isP1) {
		if (rfg.cardName()    != null && !meetsCardNameFilter(c, rfg.cardName()))     return false;
		if (rfg.element()     != null && !mw.effectiveContainsElement(c, rfg.element()))           return false;
		if (rfg.cardType()    != null && !fieldCardMeetsCostType(c, rfg.cardType(), isP1)) return false;
		if (rfg.excludeName() != null &&  c.name().equalsIgnoreCase(rfg.excludeName())) return false;
		return true;
	}

	boolean rfthCostSatisfied(ReturnToHandCost rth, boolean isP1) {
		return eligibleRfthFieldTargets(rth, isP1).size() >= rth.count();
	}

	private List<ForwardTarget> eligibleRfthFieldTargets(ReturnToHandCost rth, boolean isP1) {
		List<ForwardTarget> result = new ArrayList<>();
		List<CardData> fwds = mw.playerForwardCards(isP1);
		List<CardData> mons = mw.playerMonsterCards(isP1);
		CardData[]     bkps = mw.playerBackupCards(isP1);
		for (int i = 0; i < fwds.size(); i++)
			if (matchesRfthFilter(fwds.get(i), rth, isP1)) result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
		for (int i = 0; i < bkps.length; i++)
			if (bkps[i] != null && matchesRfthFilter(bkps[i], rth, isP1)) result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
		for (int i = 0; i < mons.size(); i++)
			if (matchesRfthFilter(mons.get(i), rth, isP1)) result.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
		return result;
	}

	private boolean matchesRfthFilter(CardData c, ReturnToHandCost rth, boolean isP1) {
		if (rth.cardName()    != null && !meetsCardNameFilter(c, rth.cardName()))       return false;
		if (rth.cardType()    != null && !fieldCardMeetsCostType(c, rth.cardType(), isP1)) return false;
		if (rth.category()    != null && !mw.meetsCategoryFilter(c, rth.category()))    return false;
		if (rth.excludeName() != null &&  c.name().equalsIgnoreCase(rth.excludeName())) return false;
		return true;
	}


	// =========================================================================================
	// Return-to-hand costs and field helpers
	// =========================================================================================
	private void executeReturnToHandCost(ReturnToHandCost rth, boolean isP1) {
		GameContext ctx = mw.buildGameContext(isP1);
		if (rth.cardName() != null) {
			// Auto-find named card and return it
			List<ForwardTarget> eligible = eligibleRfthFieldTargets(rth, isP1);
			for (int i = 0; i < rth.count() && i < eligible.size(); i++)
				returnTargetToHand(ctx, eligible.get(i));
		} else {
			List<ForwardTarget> eligible = eligibleRfthFieldTargets(rth, isP1);
			if (eligible.isEmpty()) { mw.logEntry("No eligible field card for return-to-hand cost."); return; }
			// Asked after the payment committed, so through decide — see selectDullCostTargets.
			List<ForwardTarget> picks = eligible.size() <= rth.count() ? eligible
					: mw.selectOwnFieldTargets(isP1, eligible, rth.count(), false, "Return to Hand (cost)",
							"Waiting for your opponent to choose what to return to their hand...",
							() -> new ArrayList<>(eligible.subList(0, rth.count())));
			mw.applyTargetsHighestIndexFirst(picks, t -> returnTargetToHand(ctx, t));
		}
	}

	private void returnTargetToHand(GameContext ctx, ForwardTarget t) {
		switch (t.zone()) {
			case FORWARD -> { if (t.isP1()) ctx.returnP1ForwardToHand(t.idx()); else ctx.returnP2ForwardToHand(t.idx()); }
			case BACKUP  -> { if (t.isP1()) ctx.returnP1BackupToHand(t.idx());  else ctx.returnP2BackupToHand(t.idx()); }
			case MONSTER -> { if (t.isP1()) ctx.returnP1MonsterToHand(t.idx()); else ctx.returnP2MonsterToHand(t.idx()); }
		}
	}

	CardData fieldCardData(ForwardTarget t) {
		if (t.isP1()) return switch (t.zone()) {
			case FORWARD -> mw.p1ForwardCards.get(t.idx());
			case BACKUP  -> mw.p1BackupCards[t.idx()];
			case MONSTER -> mw.p1MonsterCards.get(t.idx());
			default      -> null;
		};
		return switch (t.zone()) {
			case FORWARD -> mw.p2ForwardCards.get(t.idx());
			case BACKUP  -> mw.p2BackupCards[t.idx()];
			case MONSTER -> mw.p2MonsterCards.get(t.idx());
			default      -> null;
		};
	}

	void breakP1BackupSlot(int idx) {
		CardData c = mw.p1BackupCards[idx];
		if (c == null) return;
		Set<CardData> party = mw.partyOf(true, c);
		mw.startBreakAnim(mw.p1BackupLabels[idx]);
		mw.logEntry(c.name() + " → Break Zone");
		boolean arrived = mw.addToBreakZone(c, true);
		mw.p1BackupTempForwardPower.remove(c); mw.p1BackupForwardBoost.remove(c);
		mw.p1BackupTempTraits.remove(c);       mw.p1BackupForwardDamage.remove(c);
		mw.dropFromAttackSelection(ForwardTarget.CardZone.BACKUP, idx);
		mw.p1BackupCards[idx]   = null;
		mw.p1BackupUrls[idx]    = null;
		mw.p1BackupStates[idx]  = CardState.ACTIVE;
		mw.p1BackupFrozen[idx]  = false;
		if (mw.p1BackupLabels[idx] != null) {
			mw.p1BackupLabels[idx].setIcon(null);
			mw.p1BackupLabels[idx].setText(null);
		}
		mw.syncBzForwardPlayables(true);
		mw.refreshP1BreakLabel();
		triggerAutoAbilitiesForLeavesField(c, true);
		if (arrived) triggerAutoAbilitiesForBreakZone(c, true, party);
	}

	void breakP1MonsterSlot(int idx) {
		if (idx >= mw.p1MonsterCards.size()) return;
		mw.startBreakAnim(mw.p1MonsterLabels.get(idx));
		CardData c = mw.p1MonsterCards.get(idx);
		Set<CardData> party = mw.partyOf(true, c);
		mw.logEntry(c.name() + " → Break Zone");
		boolean arrived = mw.addToBreakZone(c, true);
		mw.p1MonsterTempForwardPower.remove(c);
		mw.p1MonsterPowerBoost.remove(c);
		mw.p1MonsterTempTraits.remove(c);
		mw.p1MonsterCards.remove(idx);
		mw.p1MonsterStates.remove(idx);
		mw.p1MonsterFrozen.remove(idx);
		mw.p1MonsterPlayedOnTurn.remove(idx);
		mw.p1MonsterDamage.remove(idx);
		mw.p1MonsterUrls.remove(idx);
		JLabel lbl = mw.p1MonsterLabels.remove(idx);
		if (mw.p1MonsterPanel != null) {
			mw.p1MonsterPanel.remove(lbl);
			mw.p1MonsterPanel.revalidate();
			mw.p1MonsterPanel.repaint();
		}
		mw.syncBzForwardPlayables(true);
		mw.refreshP1BreakLabel();
		triggerAutoAbilitiesForLeavesField(c, true);
		if (arrived) triggerAutoAbilitiesForBreakZone(c, true, party);
	}


	// =========================================================================================
	// Field abilities and activation
	// =========================================================================================
	/** One action ability P1 can reach on a field card, and whether it could be used right now. */
	record FieldAbilityChoice(ActionAbility ability, boolean enabled) {}

	/**
	 * The action abilities P1 can reach on {@code card} from the field, in order, each with whether
	 * it could be used right now — what the card's action buttons are built from.
	 *
	 * <p>The human only ever acts as P1. P2's own abilities are P2's to use — the CPU's or the
	 * remote player's — so a P2 card offers only its "each player can use this ability" abilities,
	 * which P1 pays for.
	 */
	List<FieldAbilityChoice> fieldAbilityChoices(CardData card, boolean isFrozen, CardState state,
			int playedTurn, boolean isP1) {
		List<FieldAbilityChoice> out = new ArrayList<>();
		forEachFieldAbility(card, isFrozen, state, playedTurn, isP1, (ability, activatorIsP1, enabled) -> {
			if (activatorIsP1) out.add(new FieldAbilityChoice(ability, enabled));
		});
		return out;
	}

	/**
	 * Whether P1 could use any action ability {@code card} offers from the field right now — the
	 * question {@link #fieldAbilityChoices} answers per ability, asked of the card as a whole. For a
	 * P2 card only its "each player can use this ability" abilities count, since those are the
	 * only ones P1 can reach.
	 */
	boolean hasUsableFieldAbility(CardData card, boolean isFrozen, CardState state, int playedTurn, boolean isP1) {
		boolean[] found = { false };
		forEachFieldAbility(card, isFrozen, state, playedTurn, isP1, (ability, activatorIsP1, enabled) -> {
			if (enabled && activatorIsP1) found[0] = true;
		});
		return found[0];
	}

	/** One of a card's field abilities: the ability, who pays for it, and whether it is usable now. */
	@FunctionalInterface
	private interface FieldAbilityVisitor {
		void visit(ActionAbility ability, boolean activatorIsP1, boolean enabled);
	}

	/**
	 * Walks every action ability {@code card} offers from the field, in order, with the
	 * activation verdict for each. Shared by the action buttons and {@link #hasUsableFieldAbility}
	 * so the two cannot disagree about what the player can do.
	 */
	/**
	 * The three groups a card's action abilities come in, in the order {@link #abilityCatalogue}
	 * lists them: its own and those it borrows, those granted to it for the turn, and the
	 * Petrification removal it is offered while petrified ({@code null} when it is not).
	 */
	private record AbilityGroups(List<ActionAbility> ownAndBorrowed, List<ActionAbility> granted,
	                             ActionAbility petrifyRemoval) {
		List<ActionAbility> all() {
			List<ActionAbility> out = new ArrayList<>(ownAndBorrowed);
			out.addAll(granted);
			if (petrifyRemoval != null) out.add(petrifyRemoval);
			return out;
		}
	}

	private AbilityGroups abilityGroups(CardData card, boolean ownerIsP1) {
		// Printed abilities first, then the ones borrowed from the removed-from-game zone (Clive
		// 26-005H). Borrowed specials join this list rather than the temp-granted one below so they
		// go through the same phase and 《S》-cost checks a printed special does; the temp list is
		// for cost-free once-per-turn copies, which these are not.
		List<ActionAbility> abilities = new ArrayList<>(card.actionAbilities());
		abilities.addAll(mw.rfgJobSpecialAbilities(card, ownerIsP1));
		List<ActionAbility> tempAbilities = (ownerIsP1 ? mw.p1TempGrantedAbilities : mw.p2TempGrantedAbilities)
				.getOrDefault(card, List.of());
		// Medusa grants a petrified Forward "《5》: Remove all Petrification Counters from this Forward."
		// It's driven off the counter's presence rather than a stored grant (which wouldn't survive the
		// turn), so synthesize the menu item whenever the card carries a Petrification Counter.
		boolean petrified = mw.gameState.getCounters(card, "Petrification") > 0;
		return new AbilityGroups(abilities, tempAbilities, petrified ? petrificationRemovalAbility() : null);
	}

	/**
	 * Every action ability {@code card} offers as it stands, in a fixed order: printed, borrowed,
	 * granted for the turn, and the Petrification removal. An activation crosses the wire as a
	 * position in this list, which both clients build from state they hold alike — the card's
	 * text, the removed-from-game zone the borrowed ones come from, the grants effects have made,
	 * and its counters. The printed abilities come first, so their positions are the card's own.
	 *
	 * @param ownerIsP1 whose card it is, which decides whose zone and grants are read
	 */
	List<ActionAbility> abilityCatalogue(CardData card, boolean ownerIsP1) {
		return abilityGroups(card, ownerIsP1).all();
	}

	/** The abilities {@code card} acts with: printed, borrowed and granted for the turn, the last two its own while it has them. */
	List<ActionAbility> actingAbilities(CardData card, boolean ownerIsP1) {
		AbilityGroups groups = abilityGroups(card, ownerIsP1);
		List<ActionAbility> out = new ArrayList<>(groups.ownAndBorrowed());
		out.addAll(groups.granted());
		return out;
	}

	private void forEachFieldAbility(CardData card, boolean isFrozen, CardState state, int playedTurn,
			boolean isP1, FieldAbilityVisitor visitor) {
		if (mw.lostAbilitiesCards.contains(card)) return;
		AbilityGroups groups = abilityGroups(card, isP1);
		List<ActionAbility> abilities = groups.ownAndBorrowed();
		List<ActionAbility> tempAbilities = groups.granted();
		boolean petrified = groups.petrifyRemoval() != null;
		if (abilities.isEmpty() && tempAbilities.isEmpty() && !petrified) return;

		// Every verdict here is for P1's controls, and the opponent's entry on the Stack holds them
		// all until Respond is pressed in its window.
		boolean stackOk = mw.stackLetsP1Act();
		boolean phaseOpen = abilityPhaseOpen(true);
		boolean isAttackPhase = mw.gameState.getCurrentPhase() == GameState.GamePhase.ATTACK;

		for (ActionAbility ability : abilities) {
			if (ability.whileCardInHand()) continue; // only usable from hand, not from the field
			if (ability.breakZoneOnly() != null) continue; // only usable from Break Zone
			// "While [card] is attacking" can be lined up on the attackers P1 is still picking, before
			// any priority round opens.
			boolean hasAttackRestriction = ability.whileCardAttacking() != null
					|| ability.whileCardBlocking() != null || ability.whilePartyAttacking();
			boolean phaseOk = hasAttackRestriction ? isAttackPhase : phaseOpen;

			// "Each player can use this ability." — P1 (the human) is always the one driving this
			// menu, so when the card belongs to P2 (the CPU), let P1 activate it too, paying costs
			// from P1's own resources instead of P2's (P2's hand/backups aren't human-interactive).
			boolean activatorIsP1 = (!isP1 && ability.usableByEitherPlayer()) ? true : isP1;

			visitor.visit(ability, activatorIsP1,
					stackOk && phaseOk && mw.canActivateAbility(ability, isFrozen, state, playedTurn, card, activatorIsP1));
		}

		for (ActionAbility ability : tempAbilities)
			visitor.visit(ability, isP1,
					stackOk && phaseOpen && mw.canActivateAbility(ability, isFrozen, state, playedTurn, card, isP1));

		ActionAbility petrifyRemoval = groups.petrifyRemoval();
		if (petrifyRemoval != null)
			visitor.visit(petrifyRemoval, isP1,
					stackOk && phaseOpen && mw.canActivateAbility(petrifyRemoval, isFrozen, state, playedTurn, card, isP1));
	}

	/** Lazily-parsed "《5》: Remove all Petrification Counters from this Forward." — Medusa's granted ability. */
	private static ActionAbility petrificationRemovalAbility;
	private static ActionAbility petrificationRemovalAbility() {
		if (petrificationRemovalAbility == null) {
			List<ActionAbility> parsed = CardData.parseActionAbilities(
					"《5》: Remove all Petrification Counters from this Forward.");
			if (!parsed.isEmpty()) petrificationRemovalAbility = parsed.get(0);
		}
		return petrificationRemovalAbility;
	}

	/**
	 * Payment dialog for an action ability.  Mirrors the Priming payment dialog
	 * but also handles Dull cost (dulls the source card) and Special cost (discards
	 * a same-name card from hand).  On successful payment calls
	 * {@link ActionResolver#resolve}.
	 */
	void showActionAbilityPaymentDialog(ActionAbility ability, CardData source,
			Runnable applyDull, boolean isP1) {
		// Own discount then the opposing field's tax (The Emperor 20-092R) — see effectiveAbilityCost.
		final ActionAbility eff = mw.effectiveAbilityCost(ability, isP1);
		List<BreakZoneCost> bzCosts = eff.breakZoneCosts();

		// Wakka 16-138S: Reel Counters buy the whole cost. Offered ahead of the payment dialog
		// because what it waives is the dialog's entire subject — the CP, the 《S》 discard and the
		// 《Dull》 alike. Declining falls through to the ordinary payment, which may still be the
		// better line when the counters are wanted for something else.
		CardData.SpecialCostCounterWaiver waiver = eff.isSpecial()
				? mw.specialCostCounterWaiver(source, isP1) : null;
		if (waiver != null && isP1) {
			String label = "Remove " + waiver.count() + " " + waiver.counterName() + " Counter"
					+ (waiver.count() == 1 ? "" : "s");
			Object[] options = { label, "Pay the cost" };
			int choice = mw.showEffectOptionDialog("Use " + source.name()
					+ "'s special ability without paying the cost?", "Special Cost", options);
			if (choice < 0) return; // dismissed — nothing committed yet
			if (choice == 0) {
				spendCounterWaiver(source, waiver);
				// A cost-stripped copy rather than a flag threaded through the payment: the waiver
				// says "without paying the cost", and an ability with no costs is exactly that.
				// Its restrictions travel with it, so a once-per-turn or your-turn-only ability is
				// no more usable than it was.
				payAndReport(ability, eff.withCostsWaived(), source, () -> {},
						AbilityPayment.none().waivedByCounters(), isP1);
				return;
			}
		}

		// Zero CP + no X: confirm immediately.  Any S cost is resolved inside executeAbilityPayment,
		// which prompts when more than one hand card can pay it.
		if (paysWithoutAWindow(eff)) {
			payAndReport(ability, eff, source, applyDull, new AbilityPayment(List.of(), List.of(),
					autoResolveBzTargets(source, bzCosts, isP1), 0, -1, Map.of()), isP1);
			return;
		}

		CardData.SpecialAbilityProxy proxy = eff.isSpecial()
				? mw.effectiveSpecialAbilityProxy(source, isP1) : null;
		// 17-002L Edgar's "without paying 《S》": the dialog is shown the ability with no S slot to
		// fill, and the payment below skips the discard on the same waiver.
		ActionAbility shown = eff.isSpecial() && mw.specialSCostWaivedThisTurn.contains(source)
				? eff.withSpecialCostWaived() : eff;
		new AbilityPaymentDialog(mw.frame, shown, source,
				mw.playerHand(isP1), mw.cpPayableBackupCards(isP1), mw.playerBackupStates(isP1), mw.playerBackupUrls(isP1),
				mw::showZoomAt, mw::hideZoom, proxy, mw.lightDarkDiscardGrants(isP1),
				eff.isSpecial() && mw.canPaySpecialCostWithCrystal(source, isP1),
				(discards, backups, xValue, sCostIdx, breaks) -> payAndReport(ability, eff, source, applyDull,
						new AbilityPayment(discards, backups, autoResolveBzTargets(source, bzCosts, isP1),
								xValue, sCostIdx, breaks), isP1),
				mw.breakForCpBackupSlots(isP1), b -> mw.cpElementsOf(b, isP1, null))
			.show();
	}


	/** Whether {@link #showActionAbilityPaymentDialog} pays for {@code eff} at once, with no payment dialog. */
	private static boolean paysWithoutAWindow(ActionAbility eff) {
		return eff.cpCost().isEmpty() && !eff.hasXCost();
	}

	/**
	 * Whether {@link #showActionAbilityPaymentDialog} would put a window in front of the player
	 * before anything is paid — the CP payment dialog, or the offer to waive a 《S》 cost with
	 * counters — so they can still back out. When it would not, using the ability commits at once.
	 */
	boolean paymentOffersAWayBack(ActionAbility ability, CardData source, boolean isP1) {
		ActionAbility eff = mw.effectiveAbilityCost(ability, isP1);
		if (eff.isSpecial() && isP1 && mw.specialCostCounterWaiver(source, isP1) != null) return true;
		return !paysWithoutAWindow(eff);
	}

	/** Removes the counters a 《S》-cost waiver spends (Wakka 16-138S), as both clients do. */
	private void spendCounterWaiver(CardData source, CardData.SpecialCostCounterWaiver waiver) {
		int removed = mw.gameState.removeCounters(source, waiver.counterName(), waiver.count());
		mw.logEntry(source.name() + " — removed " + removed + " " + waiver.counterName()
				+ " Counter(s): special ability used without paying the cost"
				+ "  [remaining: " + mw.gameState.getCounters(source, waiver.counterName()) + "]");
	}

	/**
	 * Pays for an activation and, when it was the local player's, tells the opponent about it.
	 *
	 * <p>Sent from the payment's commit point, not after it returns. An activation the player
	 * backs out of never reaches it, so an abandoned ability is never sent; and a cost that takes
	 * the source off the field — "put [self] into the Break Zone", Bartz 19-048C's bottom-of-deck —
	 * has not been paid yet, so the source is still in the slot the message names. Everything the
	 * payment asks after the commit crosses as a {@code CHOICE} to a far client already running the
	 * same payment.
	 *
	 * <p>{@code offered} is the ability as the card offers it — printed, borrowed or granted —
	 * which is what the index on the wire addresses; {@code eff} is that ability with the board's
	 * discounts and surcharges applied. Only the first is transmitted — the receiver derives the
	 * second from its own copy of the board, the same way it derives every other cost.
	 */
	private boolean payAndReport(ActionAbility offered, ActionAbility eff, CardData source,
			Runnable applyDull, AbilityPayment payment, boolean isP1) {
		return executeAbilityPayment(eff, source, applyDull, payment, isP1, settled -> {
			if (isP1) mw.sendAbilityActivation(offered, source, settled);
		});
	}

	/**
	 * Replays a remote player's activation: the same payment, run against the board this client
	 * holds them on, dulling the source at {@code at} for a 《Dull》 cost exactly as their client did.
	 *
	 * <p>The effective cost is recomputed here rather than taken from the wire, so the discount a
	 * card on their field gives them is read off that field as this client sees it. The choices
	 * they settled before committing are checked against that board before any of it is spent —
	 * see {@link #remotePaymentProblem}.
	 *
	 * @param at where the source sits on this board — almost always one of their zones, but their
	 *           own use of an "each player can use this ability" ability of one of this player's
	 *           cards sits on this side
	 */
	boolean executeRemoteAbilityActivation(ActionAbility ability, CardData source, AbilitySource at,
			AbilityPayment payment) {
		ActionAbility eff = mw.effectiveAbilityCost(ability, false);
		if (payment.counterWaiver()) {
			CardData.SpecialCostCounterWaiver waiver = eff.isSpecial()
					? mw.specialCostCounterWaiver(source, false) : null;
			if (waiver == null) {
				mw.reportDesync("opponent used \"" + source.name() + "\"'s special ability by removing "
						+ "counters, but it has no such waiver open here");
				return false;
			}
			spendCounterWaiver(source, waiver);
			eff = eff.withCostsWaived();
		}
		String problem = remotePaymentProblem(eff, source, payment);
		if (problem != null) {
			mw.reportDesync("opponent paid for \"" + source.name() + "\"'s ability with " + problem);
			return false;
		}
		return executeAbilityPayment(eff, source, mw.abilityCostDull(at), payment, false, settled -> {});
	}

	/**
	 * What is wrong with the choices a remote player settled before committing an activation, as
	 * this board sees them, or {@code null} when every one of them is a choice they could have
	 * made here. Only the pre-commit choices are checked: each post-commit answer is checked by
	 * {@link MainWindow#decide} as it arrives.
	 *
	 * <p>Checked before the payment runs rather than inside it, because a refusal part-way through
	 * would leave a half-paid cost on one board and none on the other.
	 */
	private String remotePaymentProblem(ActionAbility ability, CardData source, AbilityPayment payment) {
		List<CardData> hand = mw.playerHand(false);
		Set<Integer> reserved = new HashSet<>(payment.discards());
		int s = payment.sCostHandIdx();
		boolean sOwed = ability.isSpecial() && !mw.specialSCostWaivedThisTurn.contains(source);
		if (sOwed) {
			if (s == AbilityPaymentDialog.S_COST_CRYSTAL) {
				if (!mw.canPaySpecialCostWithCrystal(source, false))
					return "a Crystal for the 《S》, which nothing lets them do here";
			} else if (!specialCostCandidateIdxs(source, hand, payment.discards(), false).contains(s)) {
				return "hand slot " + s + " for the 《S》, which cannot pay it here";
			} else {
				reserved.add(s);
			}
		}
		List<DiscardCost> costs = ability.discardCosts();
		List<List<Integer>> picks = payment.discardCostPicks();
		if (picks.isEmpty()) return costs.isEmpty() ? null : "no cards for its discard cost";
		if (picks.size() != costs.size())
			return picks.size() + " discard-cost picks for " + costs.size() + " discard cost(s)";
		for (int d = 0; d < costs.size(); d++) {
			DiscardCost dc = costs.get(d);
			List<Integer> pick = picks.get(d);
			if (pick.size() != dc.count())
				return pick.size() + " card(s) for a discard cost of " + dc.count();
			List<Integer> eligible = discardCostCandidateIdxs(ability, source, dc, hand, reserved);
			Set<String> types = new HashSet<>();
			for (int slot : pick) {
				if (!eligible.contains(slot) || !reserved.add(slot))
					return "hand slot " + slot + " for a discard cost it cannot pay here";
				if (dc.eachDifferentType() && !types.add(discardTypeKey(hand.get(slot))))
					return "two cards of one type for a cost that wants each of a different type";
			}
		}
		return null;
	}

	/**
	 * Executes a P2 (CPU) action ability with pre-computed payment lists.
	 * Skips all UI dialogs; discard-cost and dull-forward-cost extras are auto-resolved.
	 * {@code xValue} is the chosen X for X-cost abilities (active backups remaining after base
	 * payment, min 1); pass 0 for abilities that have no X in their cost.
	 *
	 * @return {@code true} when the ability reached the stack.  A {@code false} answer means the
	 *         payment abandoned the activation, and the caller must move on to the next ability
	 *         rather than restarting its scan — see {@link #executeAbilityPayment}.
	 */
	boolean executeP2AbilityActivation(ActionAbility ability, CardData source,
			Runnable applyDull, List<Integer> backupDullIndices, List<Integer> discardIndices, int xValue) {
		return executeP2AbilityActivation(ability, source, applyDull, backupDullIndices, discardIndices, xValue, Map.of());
	}

	/** As above, with the Backups in {@code backupBreaks} put into the Break Zone for CP, slot to the Element each makes. */
	boolean executeP2AbilityActivation(ActionAbility ability, CardData source, Runnable applyDull,
			List<Integer> backupDullIndices, List<Integer> discardIndices, int xValue, Map<Integer, String> backupBreaks) {
		// Wakka 16-138S: counters on hand always buy the ability, as ComputerPlayer.p2PlanAbilityPayment plans.
		CardData.SpecialCostCounterWaiver waiver = ability.isSpecial()
				? mw.specialCostCounterWaiver(source, false) : null;
		if (waiver != null) {
			spendCounterWaiver(source, waiver);
			return executeAbilityPayment(ability.withCostsWaived(), source, () -> {},
					AbilityPayment.none().waivedByCounters(), false, settled -> {});
		}
		List<ForwardTarget> bzTargets = autoResolveBzTargets(source, ability.breakZoneCosts(), false);
		return executeAbilityPayment(ability, source, applyDull,
				new AbilityPayment(discardIndices, backupDullIndices, bzTargets, xValue, -1, backupBreaks),
				false, settled -> {});
	}

	/**
	 * Hand slots that can pay a Special ability's S cost: those sharing the source's name, those
	 * sharing the name of the primer beneath it (a primed Forward counts as having both names, so
	 * a primed Ifrit (XVI) accepts a Clive as well), and those meeting the source's proxy
	 * substitute.  Indices in {@code excludedIdxs} are already committed to CP payment.
	 *
	 * <p>Read by the payment above and by {@code ComputerPlayer.p2PlanAbilityPayment}, which
	 * reserves one of them from the CP payment it is planning.  Both read this one rule, so the slot
	 * the planner sets aside is always a slot the payment will accept.
	 */
	List<Integer> specialCostCandidateIdxs(CardData source, List<CardData> hand,
			Collection<Integer> excludedIdxs, boolean isP1) {
		CardData.SpecialAbilityProxy proxy = mw.effectiveSpecialAbilityProxy(source, isP1);
		List<Integer> eligible = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			if (excludedIdxs.contains(i)) continue;
			CardData hc = hand.get(i);
			if (CardFilters.cardNamesOverlap(source, hc) || (proxy != null && proxy.meetsSubstitute(hc))) eligible.add(i);
		}
		return eligible;
	}

	/**
	 * The slot in {@code idxs} holding the lowest-cost card, or -1 when {@code idxs} is empty; ties
	 * go to the earliest slot.
	 *
	 * <p>How P2 settles which of several eligible copies pays a 《S》 cost, read from both ends of
	 * the activation — {@code ComputerPlayer.p2SpecialCostPayerSlot} reserving one from its CP plan,
	 * and the payment below choosing one to discard. The reserved slot is never passed between them,
	 * so agreeing on the rule is what makes the reservation mean anything.
	 */
	static int cheapest(List<CardData> hand, List<Integer> idxs) {
		int best = -1;
		for (int i : idxs)
			if (best < 0 || hand.get(i).cost() < hand.get(best).cost()) best = i;
		return best;
	}

	/** Names accepted for {@code source}'s S cost, for the chooser title. */
	private String specialCostDescription(CardData source, boolean isP1) {
		StringBuilder sb = new StringBuilder(CardFilters.anyOfItsNames(source));
		CardData.SpecialAbilityProxy proxy = mw.effectiveSpecialAbilityProxy(source, isP1);
		if (proxy != null) sb.append(" or ").append(proxy.substituteDescription());
		return sb.toString();
	}

	/**
	 * Pays "put [self] at the bottom of its owner's deck", if this ability prints one.
	 *
	 * <p>The cost names a card, and it is only paid when that name is the source's own — the
	 * printing is a statement about its own carrier, and the same sentence can appear quoted
	 * inside an ability granted to somebody else.
	 *
	 * <p>The slot is found by identity: two copies of the same card are different cards, and the
	 * first copy on the row must not be moved instead.
	 */
	void payBottomOfDeckCost(ActionAbility ability, CardData source, boolean isP1) {
		String named = ability.bottomOfDeckCostCardName();
		if (named == null || !named.equalsIgnoreCase(source.name())) return;
		List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		for (int i = 0; i < fwds.size(); i++) {
			if (fwds.get(i) != Priming.acting(source)) continue;
			GameContext ctx = mw.buildGameContext(isP1);
			if (isP1) ctx.returnP1ForwardToDeckBottom(i);
			else      ctx.returnP2ForwardToDeckBottom(i);
			mw.logEntry((isP1 ? "" : "[P2] ") + source.name()
					+ " put at the bottom of its owner's deck (cost)");
			return;
		}
	}


	// =========================================================================================
	// Paying an ability's costs
	// =========================================================================================
	/**
	 * How many different Elements the CP of an ability payment can come in: each Backup dulled and
	 * each card discarded for CP produces one Element, a Multi-Element card whichever of its own
	 * the payer likes, and a Backup broken for CP the Element it was broken for. The payer picks
	 * to suit themselves, so this is the most the cards can cover — a matching of payers to
	 * Elements, which a greedy pass can undercount when Multi-Element cards overlap.
	 */
	int paidCpElementCount(boolean isP1, List<Integer> backupDulls, List<Integer> discards,
			Map<Integer, String> backupBreaks) {
		List<Set<String>> payers = new ArrayList<>();
		CardData[] bkps = mw.playerBackupCards(isP1);
		for (int bi : backupDulls)
			if (bi >= 0 && bi < bkps.length && bkps[bi] != null)
				payers.add(new LinkedHashSet<>(mw.effectiveElements(bkps[bi])));
		List<CardData> hand = mw.playerHand(isP1);
		for (int di : discards)
			if (di >= 0 && di < hand.size())
				payers.add(new LinkedHashSet<>(Arrays.asList(hand.get(di).elements())));
		for (String e : backupBreaks.values())
			if (e != null && !e.isEmpty()) payers.add(Set.of(e));
		Map<String, Integer> payerOf = new HashMap<>();
		int matched = 0;
		for (int p = 0; p < payers.size(); p++)
			if (assignElement(p, payers, payerOf, new HashSet<>())) matched++;
		return matched;
	}

	/** One augmenting step of {@link #paidCpElementCount}'s matching. */
	private static boolean assignElement(int p, List<Set<String>> payers, Map<String, Integer> payerOf,
			Set<String> tried) {
		for (String e : payers.get(p)) {
			if (e.isEmpty() || !tried.add(e)) continue;
			Integer holder = payerOf.get(e);
			if (holder == null || assignElement(holder, payers, payerOf, tried)) {
				payerOf.put(e, p);
				return true;
			}
		}
		return false;
	}

	/**
	 * Pays for an activation in two halves split by a commit point.
	 *
	 * <p>Before it, nothing is spent: the choices a player can still back out of are settled — the
	 * card or Crystal that pays a 《S》 cost, and the cards a discard cost takes — and a cancel
	 * abandons the whole activation. At it, {@code onCommit} is told the payment with those
	 * choices filled in. After it, every cost is spent in printed order, and any choice left (which
	 * Forwards to dull, which card to remove from the game) is put through {@link MainWindow#decide}.
	 *
	 * <p>The split is what lets the activation cross the wire. The payment {@code onCommit} sees is
	 * everything the far client cannot work out for itself up to that point, and it is sent from
	 * there — before any cost has moved the source off the field, so the slot it names is still
	 * the source's — and the far client then runs this same method over the same board, standing at
	 * the same post-commit questions as the activator and waiting for each answer.
	 *
	 * @param payment  what the activator settled before calling: CP, X, Break Zone costs, and any
	 *                 《S》 payer or discard-cost picks already made. The last two are settled here
	 *                 when the payment leaves them open
	 * @param onCommit told the settled payment once, when the activation stops being abandonable
	 *                 and before anything is spent; never told when it is abandoned
	 * @return {@code true} when the ability reached the stack, {@code false} when the activation
	 *         was abandoned — a cancelled dialog, a lapsed permission, or a cost that turned out
	 *         to be unpayable.  P2's callers must not re-offer an ability that answered
	 *         {@code false}: an abandonment that commits nothing leaves the board exactly as the
	 *         Main Phase scan found it, which is the shape of an infinite loop.
	 */
	private boolean executeAbilityPayment(ActionAbility ability, CardData source, Runnable applyDull,
			AbilityPayment payment, boolean isP1, Consumer<AbilityPayment> onCommit) {
		if (!selfMillCostSatisfied(ability, isP1)) return false;
		// A card discarded for CP is not there to be removed from the hand as well.
		for (RemoveFromGameCost rfg : ability.removeFromGameCosts()) {
			if (!"HAND".equals(rfg.zone()) || rfg.count() == -1) continue;
			List<Integer> payers = new ArrayList<>(eligibleRfgHandIndices(rfg, source, isP1));
			payers.removeAll(payment.discards());
			if (payers.size() >= rfg.count()) continue;
			mw.logEntry(source.name() + " — a card discarded for CP cannot also be removed from the game to pay the cost");
			return false;
		}
		List<Integer> discardIndices      = payment.discards();
		List<Integer> backupDullIndices   = payment.backupDulls();
		List<ForwardTarget> bzTargets     = payment.bzTargets();
		int xValue                        = payment.xValue();
		int sCostHandIdx                  = payment.sCostHandIdx();
		Map<Integer, String> backupBreaks = payment.backupBreaks();
		List<String> rawCost = ability.cpCost();
		LinkedHashMap<String, Integer> costByElem = new LinkedHashMap<>();
		for (String e : rawCost) if (!e.isEmpty()) costByElem.merge(e, 1, Integer::sum);
		String[] elems = costByElem.keySet().toArray(String[]::new);

		// Special (S) cost: settle which hand card pays it before anything is committed, so a
		// cancelled choice backs out of the whole activation.  Held as a CardData rather than an
		// index because the CP discards below shift the hand.
		CardData sCostCard = null;
		int      sCostSlot = -1;          // sCostCard's slot in the hand as it stands now
		boolean  sCostFromCrystal = false;
		// 17-002L Edgar's waiver: no 《S》 at all this time. Spent below, once the activation commits,
		// so an activation backed out of partway keeps it.
		final boolean sCostWaived = ability.isSpecial() && mw.specialSCostWaivedThisTurn.contains(source);
		if (ability.isSpecial() && !sCostWaived) {
			List<CardData> hand = mw.playerHand(isP1);
			// Glaciela Wezette 17-113L: a Crystal pays the 《S》 in place of the discard. Asked again
			// here rather than trusted from the dialog, because she can leave the field between the
			// choice and the payment.
			boolean crystalPays = mw.canPaySpecialCostWithCrystal(source, isP1);
			if (sCostHandIdx == AbilityPaymentDialog.S_COST_CRYSTAL) {
				// The player ticked "pay 《C》". If the permission has since lapsed the activation
				// backs out rather than silently falling back to a discard they did not choose.
				if (!crystalPays) return false;
				sCostFromCrystal = true;
			} else if (sCostHandIdx >= 0 && sCostHandIdx < hand.size()) {
				sCostCard = hand.get(sCostHandIdx);
				sCostSlot = sCostHandIdx;
			} else {
				List<Integer> eligibleIdxs = specialCostCandidateIdxs(source, hand, discardIndices, isP1);
				List<CardData> eligible = new ArrayList<>();
				for (int i : eligibleIdxs) eligible.add(hand.get(i));
				if (eligible.isEmpty()) {
					// No card can pay, so the Crystal is the only reason this activation was legal.
					if (!crystalPays) return false;
					sCostFromCrystal = true;
				} else if (crystalPays && !isP1) {
					// The CPU spends the Crystal rather than the card: a card in hand is CP, a body
					// or an answer, and is the scarcer of the two often enough to be the default.
					// It can cost the CPU a 《C》 cost later; no printing in the corpus makes that
					// trade sharp enough to plan around.
					sCostFromCrystal = true;
				} else if (crystalPays) {
					// Both are open and no dialog settled it (a zero-CP special skips the payment
					// dialog entirely), so P1 is asked outright.
					Object[] options = {"Pay 《C》", "Discard a card"};
					int choice = mw.showEffectOptionDialog("Pay " + source.name()
							+ "'s S cost with a Crystal, or by discarding?", "S Cost", options);
					if (choice < 0) return false; // dismissed — nothing committed yet
					sCostFromCrystal = choice == 0;
				}
				if (!sCostFromCrystal && !eligible.isEmpty()) {
					if (eligible.size() > 1 && isP1) {
						int pick = mw.showCardImageChooser(eligible,
								"S Cost — discard 1 " + specialCostDescription(source, isP1), true);
						if (pick < 0) return false; // cancelled — nothing committed yet
						sCostCard = eligible.get(pick);
						sCostSlot = eligibleIdxs.get(pick);
					} else {
						// P2, or P1 holding a single candidate: the cheapest copy. P2's planner
						// reserved a slot by that same rule and kept it out of the CP payment, so
						// reading it the same way here is what makes the reservation hold — the slot
						// itself never travels between them.
						sCostSlot = cheapest(hand, eligibleIdxs);
						sCostCard = hand.get(sCostSlot);
					}
				}
			}
		}

		// Pre-select discard-cost cards before committing any payment.
		// This lets the player cancel the discard dialog and back out of the entire activation.
		// We exclude indices already committed to CP payment and the S-cost slot to prevent overlap.
		// A payment that arrives with its picks already made (a remote player's) takes them as given;
		// the CPU picks its own after the commit, below.
		List<List<CardData>> discardCostPicks = Collections.emptyList();
		List<List<Integer>>  discardCostSlots = List.of();
		boolean picksGiven = !payment.discardCostPicks().isEmpty();
		if ((isP1 || picksGiven) && !ability.discardCosts().isEmpty()) {
			Set<Integer> reservedIdxs = new HashSet<>(discardIndices);
			if (sCostSlot >= 0) reservedIdxs.add(sCostSlot);
			List<List<CardData>> picks = new ArrayList<>();
			List<List<Integer>>  slots = new ArrayList<>();
			for (int d = 0; d < ability.discardCosts().size(); d++) {
				DiscardCost dc = ability.discardCosts().get(d);
				List<CardData> hand = mw.playerHand(isP1);
				List<Integer> pickedSlots;
				if (picksGiven) {
					pickedSlots = payment.discardCostPicks().get(d);
				} else {
					// The picker is offered every candidate — which Forward of three to spend is P1's
					// call — but only opened when a completable selection exists, since the picker
					// enforces "each of a different card type" by refusing clicks and would otherwise
					// strand the player in a dialog they cannot satisfy.
					List<Integer> eligibleIdx = discardCostCandidateIdxs(ability, source, dc, hand, reservedIdxs);
					if (discardCostPayerIdxs(ability, source, dc, hand, reservedIdxs).size() < dc.count()) {
						mw.logEntry("[P1] Not enough eligible cards for discard cost.");
						return false;
					}
					List<CardData> eligible = new ArrayList<>();
					for (int i : eligibleIdx) eligible.add(hand.get(i));
					List<Integer> chosen = mw.showCardMultiImageChooser(eligible, "Discard Cost",
							dc.count(), dc.eachDifferentType(), false);
					if (chosen == null || chosen.size() != dc.count()) return false; // cancelled — nothing committed yet
					pickedSlots = new ArrayList<>();
					for (int p : chosen) pickedSlots.add(eligibleIdx.get(p));
				}
				List<CardData> pickedCards = new ArrayList<>();
				for (int slot : pickedSlots) {
					pickedCards.add(hand.get(slot));
					reservedIdxs.add(slot);
				}
				picks.add(pickedCards);
				slots.add(pickedSlots);
			}
			discardCostPicks = picks;
			discardCostSlots = slots;
		}

		// The Elements the CP comes in, for an effect that asks (27-062L Krile (XIV)). Read before
		// anything moves: the discards shift the hand and the breaks empty their slots.
		int paidElementCount = ActionResolverState.asksAbilityPaymentElements(ability.effectText())
				? paidCpElementCount(isP1, backupDullIndices, discardIndices, backupBreaks) : -1;

		// ── Commit point ── nothing above has been spent, and nothing below can be taken back.
		onCommit.accept(payment.settled(
				sCostFromCrystal ? AbilityPaymentDialog.S_COST_CRYSTAL : sCostSlot, discardCostSlots));

		boolean alreadyPaying = mw.payingForPlay(true);
		CardData[]  bkpCards  = mw.playerBackupCards(isP1);
		CardState[] bkpStates = mw.playerBackupStates(isP1);
		// Logged for the same reason the cast path logs it (payP2CostViaBackupsAndDiscards):
		// without it an ability's CP payment is invisible, and a CPU that paid from the wrong slot
		// reads exactly like a CPU that paid from the right one. Collected and written as one line
		// rather than one per Backup, which is what MainWindow.logCpPayment is for.
		List<String> dulledForCp = new ArrayList<>();
		for (int bi : backupDullIndices) {
			bkpStates[bi] = CardState.DULL;
			mw.playerDullBackupSlot(isP1, bi);
			String cpElem = matchesAnyElement(bkpCards[bi], elems)
					? contributingElement(bkpCards[bi], elems) : (elems.length > 0 ? elems[0] : "");
			if (!cpElem.isEmpty()) mw.playerAddCp(isP1, cpElem, 1);
			dulledForCp.add(bkpCards[bi].name());
		}
		mw.logCpPayment(isP1, dulledForCp, List.of());
		// Break-for-CP payments (Sherlotta 8-053H), after the dull step so a Backup paying both
		// ways is still on the field for it. Its Element joins the clear set below, so CP this cost
		// did not need is not left in the bank.
		Set<String> abilityCpToClear = new java.util.LinkedHashSet<>(java.util.Arrays.asList(elems));
		abilityCpToClear.addAll(mw.breakBackupsForCp(isP1, backupBreaks).keySet());
		// Copied before being reordered. The caller still holds the list it passed and the wire
		// action is built from it afterwards, so reordering it here would send the other client
		// a different payment order than the one just spent — and an immutable one would throw.
		List<Integer> discardRemovalOrder = new ArrayList<>(discardIndices);
		discardRemovalOrder.sort(Collections.reverseOrder());
		for (int di : discardRemovalOrder) {
			CardData discarded = mw.playerHand(isP1).get(di);
			String cpElem = matchesAnyElement(discarded, elems)
					? contributingElement(discarded, elems) : (elems.length > 0 ? elems[0] : "");
			if (!cpElem.isEmpty()) mw.playerAddCp(isP1, cpElem, 2);
			mw.playerBreakFromHand(isP1, di);
		}
		for (String e : abilityCpToClear) { mw.playerSpendCp(isP1, e, mw.playerCpForElem(isP1, e)); mw.playerClearCp(isP1, e); }

		// Crystal cost
		if (ability.crystalCost() > 0) {
			mw.playerSpendCrystals(isP1, ability.crystalCost());
			mw.refreshCrystalDisplays();
		}

		// Mark once-per-turn ability as used for this turn
		if (ability.oncePerTurn())
			mw.usedOncePerTurnAbilities.computeIfAbsent(source, k -> new HashSet<>()).add(ability.effectText());
		mw.abilityUsesThisTurn.computeIfAbsent(source, k -> new LinkedHashMap<>())
				.merge(ability.effectText(), 1, Integer::sum);

		// Dull source card
		if (ability.requiresDull()) {
			applyDull.run();
			mw.logEntry("Dull cost: \"" + source.name() + "\" dulled");
		}

		// Special: spend the Crystal settled on above, or discard the card it stands in for. The
		// Crystal is spent here rather than at the choice, so a cancel anywhere above leaves it
		// unspent along with everything else.
		if (sCostFromCrystal) {
			mw.playerSpendCrystals(isP1, 1);
			mw.refreshCrystalDisplays();
			mw.logEntry((isP1 ? "" : "[P2] ") + "Special: paid 《C》 instead of discarding");
		}
		// Special: discard the card settled on above (looked up by identity — the CP discards
		// may have shifted the hand since).
		if (sCostCard != null) {
			int sIdx = mw.playerHand(isP1).indexOf(sCostCard);
			if (sIdx >= 0) {
				mw.playerBreakFromHand(isP1, sIdx);
				mw.logEntry("Special: discarded \"" + sCostCard.name() + "\" from hand");
			}
		}

		// Monster Counter-based abilities: read the counter count on the source card NOW, before the
		// BZ cost payment clears it, so the count can be passed as xValue to effect resolution.
		if (ability.counterScaleName() != null) {
			xValue = mw.gameState.getCounters(source, ability.counterScaleName());
			mw.logEntry(ability.counterScaleName() + " Counters on " + source.name() + ": " + xValue);
		}

		// Break-zone costs: process in reverse index order within each zone to avoid index shifting.
		// "Put X into the Break Zone" is a put, not a break: a Forward paid this way must not count
		// as one broken this turn (see MainWindow.putP1ForwardIntoBreakZone).
		List<ForwardTarget> sortedBz = new ArrayList<>(bzTargets);
		sortedBz.sort((a, b) -> a.zone() == b.zone() ? Integer.compare(b.idx(), a.idx()) : 0);
		mw.lastBzCostForwardPower = 0;
		mw.lastBzCostForwards.clear();
		mw.asOneDeparture(() -> { for (ForwardTarget t : sortedBz) {
			mw.pendingCostBreakDestLabel = t.isP1() ? mw.p1BreakLabel : mw.p2BreakLabel;
			CardData paid = fieldCardData(t);
			boolean  acting = mw.actsAsForward(paid, t.isP1());
			if (acting || t.zone() == ForwardTarget.CardZone.FORWARD) {
				mw.lastBzCostForwardPower += acting ? mw.fieldForwardPower(t.isP1(), t.zone(), t.idx()) : paid.power();
				mw.lastBzCostForwards.add(paid);
			}
			if (t.isP1()) {
				switch (t.zone()) {
					case FORWARD -> mw.putP1ForwardIntoBreakZone(t.idx());
					case BACKUP  -> breakP1BackupSlot(t.idx());
					case MONSTER -> breakP1MonsterSlot(t.idx());
				}
			} else {
				switch (t.zone()) {
					case FORWARD -> mw.putP2ForwardIntoBreakZone(t.idx());
					case BACKUP  -> mw.breakP2BackupSlot(t.idx());
					case MONSTER -> mw.breakP2MonsterSlot(t.idx());
				}
			}
		} });

		// Discard costs — paid from hand, no CP generated.
		// Picked before the commit: apply the cards settled above (looked up by identity since CP
		// discards may have shifted indices). The CPU: auto-select now.
		int dcPickIdx = 0;
		for (DiscardCost dc : ability.discardCosts()) {
			List<CardData> hand = mw.playerHand(isP1);
			List<CardData> toDiscard;
			if (!discardCostPicks.isEmpty()) {
				toDiscard = discardCostPicks.get(dcPickIdx++);
			} else {
				// Payers rather than candidates: "each of a different card type" constrains the set,
				// not the card, and P2 used to take the first N eligible and pay a three-different-
				// types cost with three Forwards.
				List<Integer> payerIdx = discardCostPayerIdxs(ability, source, dc, hand, Set.of());
				if (payerIdx.size() < dc.count()) {
					mw.logEntry("[P2] Not enough eligible cards for discard cost.");
					mw.payingForPlay(alreadyPaying);
					mw.putPaymentTriggersOnStack();
					mw.showStackWindowAfterPayment();
					return false;
				}
				toDiscard = new ArrayList<>();
				for (int p = 0; p < dc.count(); p++) toDiscard.add(hand.get(payerIdx.get(p)));
			}
			List<Integer> handIdxs = new ArrayList<>();
			for (CardData c : toDiscard) {
				int idx = mw.playerHand(isP1).indexOf(c);
				if (idx >= 0) handIdxs.add(idx);
			}
			handIdxs.sort(Collections.reverseOrder());
			for (int handIdx : handIdxs) {
				String discardedName = mw.playerHand(isP1).get(handIdx).name();
				mw.lastDiscardedCostCard = mw.playerBreakFromHand(isP1, handIdx);
				mw.logEntry("Discard cost: \"" + discardedName + "\" discarded");
			}
		}

		// Remove-from-game costs
		mw.lastRfgCostCards.clear();
		for (RemoveFromGameCost rfg : ability.removeFromGameCosts())
			executeRemoveFromGameCost(rfg, ability, source, isP1);

		// Return-to-hand costs
		for (ReturnToHandCost rth : ability.returnToHandCosts())
			executeReturnToHandCost(rth, isP1);

		// Counter removal costs
		for (CounterCost cc : ability.counterCosts()) {
			if (cc.fromChosenCharacter()) {
				payCounterCostFromCharacters(cc, source, isP1);
				continue;
			}
			// "remove X …" names no amount: the player picks it here, and what they pick becomes the
			// X the effect reads — the same xValue a 《X》 CP cost produces for Zemus 5-108L, which
			// prints Lenna's effect verbatim.
			int toRemove = cc.variable()
					? chooseVariableCounterAmount(cc, ability.effectText(), source, isP1)
					: cc.count();
			int removed = mw.gameState.removeCounters(source, cc.counterName(), toRemove);
			if (cc.variable()) xValue = removed;
			mw.logEntry(source.name() + " — removed " + removed + " " + cc.counterName()
					+ " Counter(s) (cost)" + (cc.variable() ? " — X = " + removed : "")
					+ "  [remaining: " + mw.gameState.getCounters(source, cc.counterName()) + "]");
		}

		// Dull-forward costs: player picks active forward(s) (and Backups and Monsters for a
		// "Character" cost) to dull
		mw.lastDullForwardCostPower = 0;
		// Cards dulled to pay this cost still "become dull", so their auto abilities owe a
		// trigger — 29-051C Stray Chocobo activating itself off 29-056R Lucil's dull cost. They
		// are collected here and fired once the whole cost is paid rather than mid-loop, so an
		// ability that resolves off the trigger cannot disturb a payment still in progress.
		List<CardData> dulledPayingCost = new ArrayList<>();
		for (DullForwardCost dfc : ability.dullForwardCosts()) {
			List<CardData>  fwds  = isP1 ? mw.p1ForwardCards  : mw.p2ForwardCards;
			List<CardState> fwdSt = isP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
			CardData[]      bkps  = isP1 ? mw.p1BackupCards   : mw.p2BackupCards;
			CardState[]     bkpSt = isP1 ? mw.p1BackupStates  : mw.p2BackupStates;
			List<CardData>  mons  = isP1 ? mw.p1MonsterCards  : mw.p2MonsterCards;
			List<CardState> monSt = isP1 ? mw.p1MonsterStates : mw.p2MonsterStates;
			Map<ForwardTarget, CardData> cardOf = dullCostPayers(dfc, isP1);
			List<ForwardTarget> targets = new ArrayList<>(cardOf.keySet());
			if (targets.isEmpty() && !dfc.sourceReplacesOne()) {
				mw.logEntry("No eligible active card for Dull cost."); continue;
			}
			List<ForwardTarget> picks = selectDullCostTargets(dfc, targets, cardOf, source, isP1);
			if (picks == null || picks.size() < dfc.count()) continue;
			for (ForwardTarget pick : picks) {
				// "The power of the dull Forward" (4-020R Marche) is what it has as it is dulled.
				boolean asForward = pick.zone() == ForwardTarget.CardZone.FORWARD
						|| mw.actsAsForward(cardOf.get(pick), isP1);
				int pow = asForward ? mw.fieldForwardPower(isP1, pick.zone(), pick.idx()) : 0;
				mw.lastDullForwardCostPower += pow;
				if (pick.zone() == ForwardTarget.CardZone.BACKUP) {
					int bi = pick.idx();
					bkpSt[bi] = CardState.DULL;
					dulledPayingCost.add(bkps[bi]);
					mw.playerDullBackupSlot(isP1, bi);
					mw.logEntry("Dull cost: \"" + bkps[bi].name() + "\" (backup) dulled");
				} else if (pick.zone() == ForwardTarget.CardZone.MONSTER) {
					int mi = pick.idx();
					monSt.set(mi, CardState.DULL);
					dulledPayingCost.add(mons.get(mi));
					if (isP1) mw.animateDullMonster(mi); else mw.animateDullP2Monster(mi);
					mw.logEntry("Dull cost: \"" + mons.get(mi).name() + "\" (monster) dulled");
				} else {
					int fi = pick.idx();
					fwdSt.set(fi, CardState.DULL);
					dulledPayingCost.add(fwds.get(fi));
					if (isP1) mw.animateDullForward(fi, null); else mw.animateDullP2Forward(fi, null);
					mw.logEntry("Dull cost: \"" + fwds.get(fi).name() + "\" dulled (power " + pow + ")");
				}
			}
		}
		for (CardData dulled : dulledPayingCost)
			triggerAutoAbilitiesForBecomesDull(dulled, isP1);

		// Self-mill cost
		if (ability.selfMillCost() > 0) mw.buildGameContext(isP1).millCards(ability.selfMillCost());

		// Reveal cost (Rinoa 18-097R), settled before the bottom-of-deck cost below can move the
		// source: the cards shown stay in hand, so the only thing it leaves behind is the power the
		// effect will read, carried to resolution on the stack entry.
		int revealedPower = mw.payRevealCost(ability.revealCost(), isP1);

		// Bottom-of-deck cost (Bartz 19-048C), paid last of all: it takes the source off the field,
		// so every index-based cost above has already been settled against the board it was chosen
		// on, and the effect goes onto the stack with the card gone — which is the printed order.
		payBottomOfDeckCost(ability, source, isP1);

		mw.logEntry("\"" + source.name() + "\" activated ability");
		if (sCostWaived) {
			mw.specialSCostWaivedThisTurn.remove(source);
			mw.logEntry(source.name() + " — special ability used without paying 《S》");
		}

		// Record special abilities used this turn so Gogo's "Mimic" can replay one later.
		if (ability.isSpecial())
			mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(source, ability));
		mw.payingForPlay(alreadyPaying);

		// Depth before selection: a "when this is chosen" trigger fired by the selection has to
		// stay above this ability so it resolves first (see GameState.insertStack).
		int depth = mw.gameState.stackSize();
		// A select menu declares its option as it is used (rule 11.6.6), and the targets are that
		// option's (ActionResolver.chooseForStack).
		final int chosenX = xValue;
		// A card its own cost put into the Break Zone is not there to be chosen (6-087R Edea) —
		// see ActionResolver.costPutsSourceIntoBreakZone.
		GameContext chooseCtx = mw.buildGameContext(isP1);
		if (ActionResolver.costPutsSourceIntoBreakZone(ability, source)) chooseCtx.excludeFromBreakZoneChoices(source);
		ActionResolver.StackChoices choices = mw.whileChoosingForStack(source, isP1, false, ability.isSpecial(),
				() -> ActionResolver.chooseForStack(ability.effectText(), source, chosenX, chooseCtx));
		StackEntry pushed = new StackEntry(source, ability, isP1, xValue, choices.targets(), revealedPower);
		mw.gameState.insertStack(depth, pushed);
		mw.recordStackChoices(pushed, choices);
		mw.settleChoiceFallout(pushed);
		if (paidElementCount >= 0) mw.abilityPaymentElementCounts.put(pushed, paidElementCount);
		mw.abilityCostCards.put(pushed, MainWindow.AbilityCostCards.capture(mw));
		mw.putPaymentTriggersOnStack();
		triggerAutoAbilitiesForOpponentUsesActionAbility(pushed, source, isP1);
		triggerAutoAbilitiesForOwnUsesActionAbility(pushed, source, isP1);
		mw.showStackWindow();
		// The payer's zones. Every cost above spends from one seat's hand and files into one seat's
		// Break Zone, and repainting P1's regardless left P2's activations invisible until the next
		// thing that happened to touch them.
		if (isP1) { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
		else      { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
		return true;
	}

	/**
	 * "When a Character opponent controls uses an action ability, put Hill Gigas into the Break
	 * Zone. If you do so, cancel its effect and break that Character." — 5-090R Hill Gigas, the one
	 * printing. Called right after the ability goes on the Stack.
	 *
	 * <p>Resolved here rather than put on the Stack: its payoff names the entry just pushed ("its
	 * effect") and the card that used it ("that Character"), and a Stack entry can carry neither.
	 * The outcome is the one the rules give — the trigger would sit above the ability and resolve
	 * first. The cancel goes through {@link MainWindow#cancelStackEntry}, so a protected ability
	 * refuses it; the price is paid either way, as "put … If you do so" prints it.
	 *
	 * <p>The user must be a Character on the field: an ability used from the Break Zone or the hand
	 * is not a Character's the opponent controls.
	 *
	 * <p>What his going and the break set off waits with the ability on the Stack, whose window the
	 * caller opens once this is done; opened by either of them, it would let the ability resolve
	 * before it is cancelled.
	 */
	void triggerAutoAbilitiesForOpponentUsesActionAbility(StackEntry entry, CardData user, boolean userIsP1) {
		if (!Boolean.valueOf(userIsP1).equals(mw.fieldSideOf(user))) return;
		boolean watcherIsP1 = !userIsP1;
		for (CardData watcher : fieldCards(watcherIsP1)) {
			if (mw.lostAbilitiesCards.contains(watcher)) continue;
			for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
				if (!fa.trigger().equals("opponent character uses action ability")) continue;
				String subject = fa.triggerCard().replaceFirst("(?i)\\s+opponent\\s+controls$", "").trim();
				if (!matchesEntersFieldSubject(subject, user, watcher)) continue;
				Matcher m = FA_SACRIFICE_CANCEL_AND_BREAK_USER.matcher(fa.effectText().trim());
				if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(watcher.name())) {
					mw.logEntry("[AutoAbility] Unrecognized effect: " + fa.effectText());
					continue;
				}
				ForwardTarget self = findFieldTarget(watcher, watcherIsP1);
				if (self == null) continue;
				mw.logEntry("[AutoAbility] " + watcher.name() + " — " + user.name() + " used an action ability");
				withAbilitySource(watcher, watcherIsP1, fa.effectText(), () -> mw.withStackWindowShut(() -> {
					mw.buildGameContext(watcherIsP1).forceTargetToBreakZone(self);
					boolean paid = (watcherIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone())
							.stream().anyMatch(c -> c == watcher);
					if (!paid) return true;
					if (mw.cancelStackEntry(entry))
						mw.logEntry(watcher.name() + " — cancelled " + user.name() + "'s ability");
					ForwardTarget userAt = findFieldTarget(user, userIsP1);
					if (userAt != null) mw.buildGameContext(watcherIsP1).breakTarget(userAt);
					return true;
				}));
				return;   // the watcher has left the field; nothing else of its fires
			}
		}
	}

	/**
	 * "When a Forward or Monster you control uses an action ability, Gogo uses the same action
	 * ability without paying the cost. This effect will trigger only once per turn." — 15-028H Gogo,
	 * the one printing. Called right after the ability goes on the Stack.
	 *
	 * <p>The copy goes on the Stack above the original, so it resolves first — the order the rules
	 * give, with the trigger itself skipped: a Stack entry could not carry the ability it copies.
	 * Resolved with Gogo as its source and his name put in for the user's, as Mimic does. Costs are
	 * not paid, so X is 0. A copy is itself a use (Hill Gigas can answer it) but does not trigger
	 * this again.
	 */
	private void triggerAutoAbilitiesForOwnUsesActionAbility(StackEntry entry, CardData user, boolean userIsP1) {
		if (!Boolean.valueOf(userIsP1).equals(mw.fieldSideOf(user))) return;
		for (CardData watcher : fieldCards(userIsP1)) {
			if (mw.lostAbilitiesCards.contains(watcher)) continue;
			for (AutoAbility fa : mw.effectiveAutoAbilities(watcher)) {
				if (!fa.trigger().equals("own character uses action ability")) continue;
				String subject = fa.triggerCard().replaceFirst("(?i)\\s+you\\s+control$", "").trim();
				if (!matchesEntersFieldSubject(subject, user, watcher)) continue;
				Matcher m = FA_USES_SAME_ACTION_ABILITY.matcher(fa.effectText().trim());
				if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(watcher.name())) {
					mw.logEntry("[AutoAbility] Unrecognized effect: " + fa.effectText());
					continue;
				}
				Set<String> used = mw.usedOncePerTurnAbilities.getOrDefault(watcher, Set.of());
				if (fa.oncePerTurn() && used.contains(fa.effectText())) continue;
				if (fa.oncePerTurn())
					mw.usedOncePerTurnAbilities.computeIfAbsent(watcher, k -> new HashSet<>()).add(fa.effectText());

				String text = ActionResolver.substituteSourceName(entry.ability().effectText(), user.name(), watcher.name());
				ActionAbility copy = entry.ability().withEffectText(text);
				mw.logEntry("[AutoAbility] " + watcher.name() + " uses " + user.name() + "'s action ability → " + text);
				int depth = mw.gameState.stackSize();
				// The copy is used anew, so a select menu in it declares again.
				ActionResolver.StackChoices choices = mw.withAbilityFocus(watcher, text, () -> mw.whileChoosingForStack(
						watcher, userIsP1, false, copy.isSpecial(),
						() -> ActionResolver.chooseForStack(text, watcher, 0, mw.buildGameContext(userIsP1))));
				StackEntry pushed = new StackEntry(watcher, copy, userIsP1, 0, choices.targets(), entry.revealedForwardPower());
				mw.gameState.insertStack(depth, pushed);
				mw.recordStackChoices(pushed, choices);
				mw.settleChoiceFallout(pushed);
				if (copy.isSpecial()) mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(watcher, copy));
				triggerAutoAbilitiesForOpponentUsesActionAbility(pushed, watcher, userIsP1);
			}
		}
	}

	/** "[Self] uses the same action ability without paying the cost." */
	private static final Pattern FA_USES_SAME_ACTION_ABILITY = Pattern.compile(
			"(?i)^(?<name>.+?)\\s+uses\\s+the\\s+same\\s+action\\s+ability\\s+without\\s+paying\\s+the\\s+cost[.!]?$");

	/** "put [Self] into the Break Zone. If you do so, cancel its effect and break that Character." */
	private static final Pattern FA_SACRIFICE_CANCEL_AND_BREAK_USER = Pattern.compile(
			"(?i)^put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone\\.\\s+If\\s+you\\s+do\\s+so,\\s+cancel\\s+its\\s+effect\\s+"
			+ "and\\s+break\\s+that\\s+Character[.!]?$");

	/**
	 * Moves {@code c} to the permanent RFP zone as an ability cost and records the instance in
	 * {@link MainWindow#lastRfgCostCards} so "you can cast [X] removed by this ability's cost"
	 * followups (Sephiroth) can find it.
	 *
	 * <p>{@code payerIsP1} is only the fallback owner: the zone is kept by owner, and a card that
	 * reached play the ordinary way is already in the identity map, which wins. It matters for a
	 * card the map has never heard of, where the old single-argument call filed it under P1 by
	 * default — so an ability P2 paid for put the card in the player's removed zone.
	 *
	 * <p>The label is refreshed here rather than by the callers because every route into the RFP
	 * zone is one of them, and the zone is on screen without being asked for: a removal none of
	 * them repainted left the card visibly still wherever it came from.
	 */
	private void removeCardAsCost(CardData c, boolean payerIsP1) {
		removeCardAsCost(c, payerIsP1, false);
	}

	/** As above; {@code fromDeck} for a card taken off the top of the payer's deck, which is reported as such. */
	private void removeCardAsCost(CardData c, boolean payerIsP1, boolean fromDeck) {
		if (fromDeck) mw.gameState.addToPermanentRfpFromDeck(c, payerIsP1);
		else          mw.gameState.addToPermanentRfp(c, payerIsP1);
		mw.lastRfgCostCards.add(c);
		mw.logEntry(c.name() + " → Removed From Game (cost)");
		mw.refreshP1WarpZoneUI();
		mw.refreshP2WarpZoneUI();
	}

	private void executeRemoveFromGameCost(RemoveFromGameCost rfg, ActionAbility ability, CardData source, boolean isP1) {
		switch (rfg.zone()) {
			case "DECK" -> {
				java.util.Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				for (int i = 0; i < rfg.count() && !deck.isEmpty(); i++) {
					removeCardAsCost(deck.pollFirst(), isP1, true);
				}
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}
			case "HAND" -> {
				List<Integer> eligible = eligibleRfgHandIndices(rfg, source, isP1);
				List<CardData> hand = mw.playerHand(isP1);
				if (eligible.isEmpty()) mw.logEntry("No eligible hand card for remove-from-game cost.");
				List<Integer> slots = eligible.size() <= rfg.count() ? eligible
						: mw.decide(PlayerChoice.by(isP1, ChoiceKind.HAND_CARDS)
							.prompting("Waiting for your opponent to choose what to remove from the game...")
							.locally(() -> {
								List<CardData> pool = new ArrayList<>();
								for (int i : eligible) pool.add(hand.get(i));
								List<Integer> chosen = mw.showCardMultiImageChooser(pool,
										"Remove from game (cost)", rfg.count(), false, true);
								List<Integer> out = new ArrayList<>();
								if (chosen != null) for (int p : chosen) out.add(eligible.get(p));
								return out;
							})
							// The CPU spends its cheapest cards.
							.byCpu(() -> eligible.stream()
									.sorted(Comparator.comparingInt(i -> hand.get(i).cost()))
									.limit(rfg.count()).toList())
							.legalWhen(sel -> sel.size() <= rfg.count() && eligible.containsAll(sel)
									&& new HashSet<>(sel).size() == sel.size(),
									"only a matching card in hand can pay a remove-from-game cost"));
				List<Integer> descending = new ArrayList<>(slots);
				descending.sort(Collections.reverseOrder());
				for (int handIdx : descending) removeCardAsCost(hand.remove(handIdx), isP1);
				if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
			}
			case "BREAK_ZONE" -> {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<Integer> eligible = eligibleRfgBzIndices(rfg, ability, source, isP1);
				List<Integer> slots;
				if (rfg.count() == -1 || eligible.size() <= rfg.count()) {
					// All matching cards, or no more than the cost takes: nothing to choose.
					if (eligible.isEmpty()) mw.logEntry("No eligible Break Zone card for remove-from-game cost.");
					slots = eligible;
				} else {
					List<ForwardTarget> pool = new ArrayList<>();
					for (int i : eligible) pool.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BREAK_ZONE));
					slots = mw.selectOwnBreakZoneTargets(isP1, pool, bz, rfg.count(),
							"Remove from game (cost)",
							"Waiting for your opponent to choose what to remove from the game...",
							// The CPU spends the cards it will miss least.
							() -> pool.stream().sorted(Comparator.comparing((ForwardTarget t) -> bz.get(t.idx()),
									new BreakZoneWants(mw).leastMissedFirst())).limit(rfg.count()).toList())
						.stream().map(ForwardTarget::idx).toList();
				}
				List<Integer> descending = new ArrayList<>(slots);
				descending.sort(Collections.reverseOrder());
				for (int bzIdx : descending) removeCardAsCost(bz.remove(bzIdx), isP1);
				// The payer's zone, not P1's: an ability P2 used from its own Break Zone left the
				// card it had just removed still showing on top of that pile.
				if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
			}
			default -> {
				// FIELD
				GameContext ctx = mw.buildGameContext(isP1);
				if (rfg.cardName() != null) {
					// Auto-find named card(s) and remove
					List<ForwardTarget> eligible = eligibleRfgFieldTargets(rfg, source, isP1);
					List<ForwardTarget> payers = eligible.subList(0, Math.min(rfg.count(), eligible.size()));
					for (ForwardTarget t : payers) mw.lastRfgCostCards.add(fieldCardData(t));
					mw.applyTargetsHighestIndexFirst(payers, ctx::removeTargetFromGame);
				} else {
					List<ForwardTarget> eligible = eligibleRfgFieldTargets(rfg, isP1);
					if (eligible.isEmpty()) { mw.logEntry("No eligible field card for remove-from-game cost."); }
					else {
						List<ForwardTarget> picks = eligible.size() <= rfg.count() ? eligible
								: mw.selectOwnFieldTargets(isP1, eligible, rfg.count(), false,
										"Remove from Game (field)",
										"Waiting for your opponent to choose what to remove from the game...",
										() -> cpuFieldRemovals(rfg, source));
						for (ForwardTarget t : picks) mw.lastRfgCostCards.add(fieldCardData(t));
						mw.applyTargetsHighestIndexFirst(picks, ctx::removeTargetFromGame);
					}
				}
			}
		}
	}
}
