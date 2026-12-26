package shufflingway;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;

import shufflingway.dialog.CardPickerDialog;
import shufflingway.dialog.NameSelectionDialogs;
import shufflingway.net.ChoiceKind;

import static shufflingway.CardFilters.formatCostFilterLabel;
import static shufflingway.CardFilters.isBlockingTargetFilter;
import static shufflingway.CardFilters.isEnteredThisTurnCondition;
import static shufflingway.CardFilters.isLimitBreakCondition;
import static shufflingway.CardFilters.isMonsterAlsoForwardCondition;
import static shufflingway.CardFilters.isTraitCondition;
import static shufflingway.CardFilters.matchesDiscardType;
import static shufflingway.CardFilters.meetsCardNameFilter;
import static shufflingway.CardFilters.meetsCostConstraint;
import static shufflingway.CardFilters.meetsElementExclusion;
import static shufflingway.CardFilters.meetsElementFilter;
import static shufflingway.CardFilters.meetsPowerConstraint;
import static shufflingway.CardFilters.meetsTargetCondition;
import static shufflingway.CardFilters.isFormingPartyCondition;
import static shufflingway.CardFilters.parseTraitFromCondition;
import shufflingway.graphics.CardAnimation;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;

/**
 * Stateless adapter that lets {@link ActionResolver} reach back into {@link MainWindow}
 * to mutate game state. Extracted from MainWindow.buildGameContext to keep MainWindow
 * smaller (JDT memory pressure on a 17K-line file). Holds a back-pointer to MainWindow;
 * MainWindow members accessed through {@code mw.} are package-private rather than private.
 */
final class GameContextImpl implements GameContext {

	private final MainWindow mw;
	private final boolean isP1;
	private final boolean exBurst;
	private List<ForwardTarget> lastChosenTargets = List.of();
	private List<ForwardTarget> preloadedTargets  = null;
	/** Whether this effect's cards added to the hand from a Break Zone have been announced: once, however many it adds. */
	private boolean announcedBreakZoneToHand = false;
	/** The division of damage settled as the ability went on the Stack — see {@link GameContext#preloadSettledDivision}. */
	private List<Integer> settledDivision = null;
	/** The options a select ability declared as it went on the Stack — see {@link GameContext#preloadSelectedActions}. */
	private List<String> preloadedSelectedActions = null;
	/**
	 * Pending "when it is put from the field into the Break Zone this turn, …" mark, applied at
	 * target selection so it lands before the primary effect that may break the target.
	 */
	private GameContext.DelayedBzEffect armedBzEffectMark = null;
	/** See {@link GameContext#armRfgInsteadOfBzMark}. */
	private boolean armedRfgInsteadMark = false;
	/**
	 * Damage the selection about to be made will be dealt, or {@code 0} when the effect deals none.
	 * Set by {@link ActionResolver#preSelectTargets} and read only by the AI's auto-selection branch
	 * in {@link #selectCharacters}; an instance field rather than MainWindow state because the hint
	 * is only ever true of the one selection this context is being used for.
	 */
	private int aiDamageTargetHint = 0;
	/** Power the selection about to be made will lose, or {@code 0}: {@link #aiDamageTargetHint}'s other half. */
	private int aiPowerLossTargetHint = 0;
	/**
	 * The printed-cost ceiling the selection about to be made is gated on, or {@code -1} when it is
	 * not — see {@link GameContext#setAiCostCeiling}. An instance field for the same reason as
	 * {@link #aiDamageTargetHint}.
	 */
	private int aiCostCeiling = -1;
	/** The one printed cost the payoff reaches, or {@code -1} — see {@link GameContext#setAiCostExactly}. */
	private int aiCostExactly = -1;
	/** The most power the payoff reaches, or {@code -1} — see {@link GameContext#setAiPowerCeiling}. */
	private int aiPowerCeiling = -1;
	/** What the picks' powers have to add up to, or {@code -1} — see {@link GameContext#setAiTotalPower}. */
	private int aiTotalPower = -1;
	/** How many different Elements the picks need among them, 0 for none — see {@link GameContext#setAiElementsWanted}. */
	private int aiElementsWanted = 0;
	/**
	 * What the selection about to be made does to a pick of the AI's own, and the card whose
	 * ability is asking — see {@link GameContext#setAiOwnPick}. Instance fields for the same reason
	 * as {@link #aiDamageTargetHint}.
	 */
	private AiOwnPick aiOwnPick       = AiOwnPick.NONE;
	private CardData  aiOwnPickSource = null;
	/** Whether the next effect does the same for its own card as for the pick — see {@link GameContext#setAiAlsoActsOnSource}. */
	private CardData  aiActsOnToo     = null;
	/**
	 * The state an opponent's pick should be in for the selection about to be made to change it, or
	 * {@code null} — see {@link GameContext#setAiTargetStateHint}. An instance field for the same
	 * reason as {@link #aiDamageTargetHint}.
	 */
	private CardState aiTargetStateHint = null;
	/** The order the AI takes the opponent's cards in, or {@code null} — see {@link GameContext#setAiTargetOrder}. */
	private ToIntBiFunction<GameContext, ForwardTarget> aiTargetOrder = null;
	/** What the pick has to be for the effect to reach it, or {@code null} — see {@link GameContext#setAiPickCondition}. */
	private BiPredicate<GameContext, ForwardTarget> aiPickCondition = null;
	/** The picks that cost nothing where one has to be made, or {@code null} — see {@link GameContext#setAiPickForTheRest}. */
	private BiPredicate<GameContext, CardState> aiPickForTheRest = null;
	/** The card the next power amount is lost by, or {@code null} — see {@link GameContext#setAiLossAimedAt}. */
	private ForwardTarget aiLossAimedAt = null;
	/** Whether the second of two picks is helped and the first harmed — see {@link GameContext#setAiHelpsSecondPick}. */
	private boolean aiHelpsSecondPick = false;
	/** Whether the selection about to be made acts on Counters its pick carries — see {@link GameContext#setAiPicksCounters}. */
	private boolean aiPicksCounters = false;
	/** The Element the next selection gives its pick, or {@code null} — see {@link GameContext#setAiGivesElement}. */
	private String aiGivesElement = null;
	/** Whether the search after the next selection could take the second card with the first picked, or {@code null} — see {@link GameContext#setAiSearchesByPick}. */
	private BiPredicate<CardData, CardData> aiSearchesByPick = null;
	private Fight aiFight = null;
	/** The most cards the AI's next selection takes, or -1 for no cap — see {@link GameContext#setAiMostPicks}. */
	private int aiMostPicks = -1;
	/**
	 * The hand card the AI's next discard leads with, chosen for a payoff that turns on it — see
	 * {@link GameContext#planAiDiscard}. Taken, and cleared, by the next {@link #worstHandCards}.
	 */
	private CardData aiDiscardPick = null;
	/** The type of the card the AI's next discard leads with, for what discarding one buys — see {@link GameContext#planAiDiscardOfType}. */
	private String aiDiscardType = null;
	/** What makes the cards of a Break Zone choice one kind, worth more picked alone — see {@link GameContext#setAiPicksOneKind}. */
	private Function<CardData, String> aiKindOfPick = null;
	/** What the next {@link #promptYouMay}'s search would upgrade — see {@link GameContext#adviseSearchUpgrade}. */
	private record SearchUpgrade(List<ForwardTarget> chosen, String ifDone, String ifNot, Predicate<CardData> sought) {}
	private SearchUpgrade searchUpgradeAdvice = null;
	/** The payoff an enclosing "If you do so, …" runs — see {@link GameContext#adviseDoSoPayoff}. */
	private String doSoPayoffAdvice = null;
	/** What the next selected number is compared with — see {@link GameContext#adviseNumberUse}. */
	private GameContext.NumberUse numberUseAdvice = null;
	/** The number the AI's next {@link #selectNumber} answers — see {@link GameContext#adviseNumber}. */
	private OptionalInt numberAdvice = OptionalInt.empty();
	/** Whether the next named Element picks what is damaged — see {@link GameContext#adviseElementHurtsForwards}. */
	private boolean elementHurtsForwards = false;
	/** The damage it does them, or 0 for some other harm. */
	private int elementDamage = 0;
	/** Whether the next named Element reads the opponent's Forwards alone — see {@link GameContext#adviseElementOfOpposingForwards}. */
	private boolean elementOfOpposingForwards = false;
	/** Whether the next named Element is one to be kept safe from — see {@link GameContext#adviseElementToShieldFrom}. */
	private boolean elementToShieldFrom = false;
	/** The card the next named Element is to be shared with — see {@link GameContext#adviseElementOfOwnForwards}. */
	private CardData elementSharedWith = null;
	/** What the next optional price buys in damage — see {@link GameContext#adviseOptionalDamage}. */
	private record OptionalDamage(List<ForwardTarget> chosen, String chooseText, int ifDone, int ifNot) {}
	private OptionalDamage optionalDamageAdvice = null;
	/** Whom the next optional discard is bad for — see {@link GameContext#adviseOptionalHarm}. */
	private List<ForwardTarget> optionalHarmAdvice = null;
	/**
	 * Budget the selection about to be made must keep its chosen Forwards' printed costs within,
	 * or {@code -1} when the selection is unbounded. Set for the length of one call by
	 * {@link #selectForwardsWithTotalCostAtMost} and read by {@link #selectCharacters} -- an
	 * instance field for the same reason {@link #aiDamageTargetHint} is one: it is only ever true
	 * of the single selection this context is being used for.
	 */
	private int totalCostBudget = -1;
	/**
	 * Targets the selection about to be made must not offer, or empty when it may offer anything.
	 * Set for the length of one call by {@link #selectOppForwardsForTieredDamage} and read by
	 * {@link #selectCharacters}, an instance field for the same reason the two above are.
	 *
	 * <p>Identity is by slot, which is only sound because that method makes every one of its picks
	 * before any damage lands: nothing leaves the field mid-selection, so a recorded index still
	 * names the card it was recorded for.
	 */
	private List<ForwardTarget> excludedTargets = List.of();
	/** The one card a Break Zone choice leaves out, by identity — see {@link #excludeFromBreakZoneChoices}. */
	private CardData excludedBzCard = null;
	/**
	 * Whether the pool about to be gathered is for a <em>select</em> rather than a <em>choose</em>,
	 * in which case the "cannot be chosen" immunities do not narrow it.
	 *
	 * <p>The comprehensive rules draw the line in as many words, once per ability kind — 11.3.3 for
	 * Summons, 11.6.5 for action abilities, 11.7.5 for special abilities, 11.8.4 / 11.8.9 / 11.8.19
	 * for auto-abilities: <em>"To 'select' something is not the same as to 'choose' something."</em>
	 * A card that cannot be chosen by its opponent's abilities is still perfectly selectable by its
	 * own controller, which is the whole reason the printings that want to get past those shields
	 * say "your opponent selects 1 Forward they control" instead of "choose 1 Forward".
	 *
	 * <p>Set for the length of one call by {@link #opponentSelectsOwnCharacters} and read by
	 * {@code eligibleCharacters}, an instance field for the same reason the three above are.
	 */
	private boolean selectionIsSelectNotChoose = false;
	/**
	 * Damage the pick about to be made will be dealt, shown in the selection's title so successive
	 * prompts of a tiered selection can be told apart, or {@code 0} when the title says nothing.
	 */
	private int tieredDamageLabel = 0;
	/** Card the most recent {@link #lookAtTopDeck} put into hand; read by riders on that look. */
	private CardData lastLookAddedToHand = null;

	/**
	 * Set on the context of an EX Burst whose effect opens with "you may search", which its player
	 * has just accepted: saying yes to the EX Burst already said yes to that search. The first
	 * {@link #promptYouMay} of the resolution uses it up, and it answers that prompt only if it is
	 * the search's own. Any other prompt coming first means the opening search was not asked
	 * through this route, and it is asked as usual.
	 */
	private boolean openingSearchAccepted;

	/**
	 * The card of the Stack entry this context resolves, as the entry refers to it; {@code null} for
	 * a context that resolves no entry. Set by {@link #noteOwnCard}.
	 */
	private CardRef ownCard = null;
	/**
	 * The card of the ability this context runs, when that card has changed zones since the ability
	 * referred to it; {@code null} otherwise. See {@link #isMovedOwnCard}.
	 */
	private CardData movedOwnCard = null;
	/** Whether {@link #isMovedOwnCard} has said so in the log yet. */
	private boolean movedOwnCardLogged = false;

	/**
	 * Tells the context of a Stack entry which card is its own, as the entry went on
	 * ({@link GameState#stackSourceRef}). One that has changed zones since is a new card (rule 7.4),
	 * which the entry's effects on "itself" do not reach. Set by {@code MainWindow.resolveTopOfStack}
	 * on the context it builds for that resolution, and on no other: a trigger the card there now
	 * fires meanwhile resolves in a context of its own, and reaches it.
	 */
	void noteOwnCard(CardRef ref) {
		ownCard = ref;
		movedOwnCard = ref != null && !mw.gameState.isCurrent(ref) ? ref.card() : null;
		movedOwnCardLogged = false;
	}

	/**
	 * Whether {@code source} is the ability's own card, back as a new card since the ability
	 * referred to it: the one check every effect on "itself" makes before it acts, and does nothing
	 * when it holds. 7-055R Chocobo's debt does not put a replayed Chocobo into the Break Zone;
	 * 4-017R Marauder's attack boost does not reach a Marauder played back from the Break Zone.
	 * Said in the log the first time it stops something.
	 */
	private boolean isMovedOwnCard(CardData source) {
		if (source == null || source != movedOwnCard) return false;
		if (!movedOwnCardLogged) {
			movedOwnCardLogged = true;
			logEntry(source.name() + " has changed zones since its ability referred to it — the "
					+ source.name() + " there now is a new card, and effects on itself do not reach it");
		}
		return true;
	}

	/**
	 * {@code effect}, queued to run later, still meaning this ability's own card as it is now
	 * (rule 7.4): should the card change zones in the meantime, the effects on "itself" it runs do
	 * nothing to the new card ({@link #isMovedOwnCard}). "At the end of the turn, remove [itself]
	 * from the game" does not take a card that has left and come back since.
	 *
	 * <p>The card it means is the one this ability refers to: as it is now when it is still the
	 * same card — which follows a move this resolution made itself, such as the removal before
	 * "play it onto the field at the end of the turn" — and the moved card's old incarnation when
	 * the ability's own card had already moved before it resolved. An ability resolved off the
	 * Stack (an inline trigger, a damage replacement) has no entry to name its card, and the source
	 * it runs under ({@code currentAbilitySource}) does instead; with neither, {@code effect} is
	 * queued as it is.
	 */
	private Consumer<GameContext> followingOwnCard(Consumer<GameContext> effect) {
		CardRef base = ownCard != null ? ownCard
				: mw.currentAbilitySource != null ? mw.gameState.refTo(mw.currentAbilitySource) : null;
		if (base == null) return effect;
		CardRef own = movedOwnCard != null ? base : mw.gameState.refTo(base.card());
		return later -> {
			if (mw.gameState.isCurrent(own) || !(later instanceof GameContextImpl at)) { effect.accept(later); return; }
			// Contexts are shared by everything queued for the same moment, so the mark is lifted
			// again for the next one.
			CardData savedMoved = at.movedOwnCard;
			boolean savedLogged = at.movedOwnCardLogged;
			at.movedOwnCard = own.card();
			at.movedOwnCardLogged = false;
			try {
				effect.accept(later);
			} finally {
				at.movedOwnCard = savedMoved;
				at.movedOwnCardLogged = savedLogged;
			}
		};
	}

	/**
	 * {@code effect}, queued for the end of a turn: it reads "you" and "your opponent" from the
	 * player who queued it, whoever's turn is ending. The Goddess 20-057L breaks a Forward her own
	 * opponent controls at the end of that opponent's turn.
	 */
	private Consumer<GameContext> asQueuedBy(Consumer<GameContext> effect) {
		Consumer<GameContext> following = stillTheEffectOf(followingOwnCard(effect));
		return later -> following.accept(
				later instanceof GameContextImpl at && at.isP1 != isP1 ? mw.buildGameContext(isP1) : later);
	}

	/**
	 * {@code effect}, queued to run later, still the doing of the Summon or ability that queues it:
	 * what it plays onto the field enters "by Summons or abilities" (Kain 28-081L, back from his
	 * Jump), and what it deals is that card's damage.
	 */
	private Consumer<GameContext> stillTheEffectOf(Consumer<GameContext> effect) {
		CardData ability = mw.currentAbilitySource, summon = mw.currentSummonSource;
		boolean abilityIsP1 = mw.currentAbilitySourceIsP1, special = mw.currentAbilityIsSpecial;
		boolean bySummon = mw.currentResolutionIsSummon, summonIsP1 = mw.currentSummonSourceIsP1;
		if (ability == null && !bySummon) return effect;
		return later -> {
			CardData wasAbility = mw.currentAbilitySource, wasSummon = mw.currentSummonSource;
			boolean wasAbilityP1 = mw.currentAbilitySourceIsP1, wasSpecial = mw.currentAbilityIsSpecial;
			boolean wasBySummon = mw.currentResolutionIsSummon, wasSummonP1 = mw.currentSummonSourceIsP1;
			mw.currentAbilitySource      = ability;
			mw.currentAbilitySourceIsP1  = abilityIsP1;
			mw.currentAbilityIsSpecial   = special;
			mw.currentResolutionIsSummon = bySummon;
			mw.currentSummonSource       = summon;
			mw.currentSummonSourceIsP1   = summonIsP1;
			try {
				effect.accept(later);
			} finally {
				mw.currentAbilitySource      = wasAbility;
				mw.currentAbilitySourceIsP1  = wasAbilityP1;
				mw.currentAbilityIsSpecial   = wasSpecial;
				mw.currentResolutionIsSummon = wasBySummon;
				mw.currentSummonSource       = wasSummon;
				mw.currentSummonSourceIsP1   = wasSummonP1;
			}
		};
	}

	/**
	 * {@code effect}, queued to act later on {@code card} as it is now: should {@code card} change
	 * zones in the meantime, it is a new card (rule 7.4), and {@code effect} is skipped with a log
	 * line naming {@code what} it would have done. For a delayed action on a card this ability
	 * captured — returned, removed or broken at the end of the turn, played back from where an
	 * effect put it.
	 */
	private Consumer<GameContext> whileStill(CardData card, String what, Consumer<GameContext> effect) {
		CardRef ref = mw.gameState.refTo(card);
		return later -> {
			if (mw.gameState.isCurrent(ref)) effect.accept(later);
			else later.logEntry(card.name() + " has changed zones since — the " + card.name()
					+ " there now is a new card, and is not " + what);
		};
	}

	GameContextImpl(MainWindow mw, boolean isP1, boolean exBurst) {
		this(mw, isP1, exBurst, false);
	}

	/** @param openingSearchAccepted see {@link #openingSearchAccepted} */
	GameContextImpl(MainWindow mw, boolean isP1, boolean exBurst, boolean openingSearchAccepted) {
		this.mw = mw;
		this.isP1 = isP1;
		this.exBurst = exBurst;
		this.openingSearchAccepted = openingSearchAccepted;
	}

	/**
	 * Where a card revealed off the top of a deck goes when an effect plays it: onto the field of
	 * whoever is resolving the effect, in the row its type belongs to.
	 *
	 * <p>Shared by the whole reveal-and-play family, and the sharing is the point. Each of those
	 * effects used to build this lambda inline against P1's zones — {@code placeCardInForwardZone}
	 * and its two siblings are P1-only, the P2 seat has its own trio — so every one of them put
	 * P2's revealed card onto P1's board. Silent in a solo game against the AI right up until the
	 * opponent hands you a free Forward.
	 */
	private Consumer<CardData> revealPlacement() {
		return c -> {
			mw.entryOrigin.put(c, MainWindow.EntryOrigin.DECK);
			placeOnField(c, isP1);
		};
	}

	/** Puts {@code card} onto {@code onP1}'s field, in the row its type belongs to. */
	private void placeOnField(CardData card, boolean onP1) {
		if (card.isBackup())       { if (onP1) mw.placeCardInFirstBackupSlot(card); else mw.placeP2CardInFirstBackupSlot(card); }
		else if (card.isMonster()) { if (onP1) mw.placeCardInMonsterZone(card);     else mw.placeP2CardInMonsterZone(card); }
		else                       { if (onP1) mw.placeCardInForwardZone(card);     else mw.placeP2CardInForwardZone(card); }
	}

	/**
	 * Whether this effect may not put {@code card} onto {@code onP1}'s field
	 * ({@link MainWindow#effectMayPlayOntoField}), said in the log when so. Asked before the card is
	 * taken out of its zone: a card that cannot be played stays where it is.
	 *
	 * @param from the zone it stays in, as the log names it
	 */
	private boolean cannotEnterField(CardData card, boolean onP1, boolean fromHand, String from) {
		if (mw.effectMayPlayOntoField(card, onP1, fromHand)) return false;
		logEntry(card.name() + " cannot be played onto the field — it stays in the " + from);
		return true;
	}

	/**
	 * Asks the resolving player which of {@code hand} they reveal, and hands back the cards shown.
	 *
	 * <p>Shared by the two reveal-any-number primitives so there is one dialog, one AI rule and
	 * one log line between them; what differs is only the question asked of the answer. Nothing
	 * leaves the hand — revealing shows the cards and puts them back.
	 *
	 * <p>The AI reveals everything. Nothing is spent by revealing, and no effect in this family
	 * pays for a smaller reveal, so more shown can only be worth the same or more.
	 */
	private List<CardData> revealAnyNumberFromHand(List<CardData> hand) {
		List<Integer> picked = mw.decide(PlayerChoice.by(isP1, ChoiceKind.REVEAL_HAND)
				.prompting("Waiting for your opponent to reveal cards from their hand...")
				.locally(() -> shufflingway.dialog.HandPickDialog.showRevealAnyNumber(
						mw.frame, hand, "Reveal any number of cards from your hand.",
						mw::showZoomAt, mw::hideZoom))
				.byCpu(() -> {
					List<Integer> all = new ArrayList<>();
					for (int i = 0; i < hand.size(); i++) all.add(i);
					return all;
				})
				.legalWhen(a -> new HashSet<>(a).size() == a.size()
								&& a.stream().allMatch(i -> i >= 0 && i < hand.size()),
						"their hand holds " + hand.size() + " cards here"));
		List<CardData> shown = new ArrayList<>();
		for (int i : picked) if (i >= 0 && i < hand.size()) shown.add(hand.get(i));
		mw.noteShownInHand(isP1, shown);
		return shown;
	}

	/**
	 * Runs {@code body}, then records as shown each of {@code revealed} it put into this player's
	 * hand — both players watched it go in. For the reveal-then-choose dialogs, which add to the hand
	 * themselves; matched by identity against the hand as it stood before.
	 */
	private void revealedIntoHand(List<CardData> revealed, Runnable body) {
		List<CardData> hand   = mw.playerHand(isP1);
		List<CardData> before = new ArrayList<>(hand);
		body.run();
		List<CardData> arrived = new ArrayList<>();
		for (CardData c : hand)
			if (MainWindow.identityIndexOf(before, c) < 0 && MainWindow.identityIndexOf(revealed, c) >= 0)
				arrived.add(c);
		mw.noteShownInHand(isP1, arrived);
	}

	/** A card's Elements, lowercased — one entry per Element a multi-Element card prints. */
	private static List<String> elementsOf(CardData card) {
		List<String> out = new ArrayList<>();
		for (String e : card.element().split("/")) {
			String t = e.trim();
			if (!t.isEmpty()) out.add(t.toLowerCase(java.util.Locale.ROOT));
		}
		return out;
	}

	/** The shared log line for a reveal-any-number, with {@code tally} naming what was counted. */
	private void logRevealed(List<CardData> shown, String tally) {
		mw.logEntry((isP1 ? "" : "[P2] ") + "Revealed " + shown.size() + " card(s) from hand: "
				+ (shown.isEmpty() ? "(none)"
						: shown.stream().map(CardData::name).collect(Collectors.joining(", ")))
				+ " — " + tally);
	}

	/** "twice" / "3 times" — how a permitted attack count reads inside a granted ability's text. */
	private static String attackCountPhrase(int maxAttacks) {
		return maxAttacks == 2 ? "twice" : maxAttacks + " times";
	}

	/**
	 * True if {@code card} carries any of {@code excludedElements} and so is left alone by a sweep
	 * printed as "other than &lt;Elements&gt;" — 2-138L Yuna's "other than Light and Dark".
	 *
	 * <p>Any, not all: a multi-Element printing has every Element it names, so a Light/Fire
	 * Character is a Light Character and Yuna spares it. Reading the exclusion the other way would
	 * silence exactly the cards the word "other" is there to protect.
	 */
	private static boolean sparedByElement(CardData card, Set<String> excludedElements) {
		if (card == null || excludedElements == null || excludedElements.isEmpty()) return false;
		for (String e : card.elements())
			for (String excluded : excludedElements)
				if (e.trim().equalsIgnoreCase(excluded)) return true;
		return false;
	}

	/**
	 * Counts the cards in {@code breakZone} whose printed type is one of the enabled ones and that
	 * pass the optional element and cost-ceiling filters. Backs both
	 * {@link GameContext#countP1BreakZoneCardsByType} and {@link GameContext#countP1BreakZoneMatching}.
	 */
	private static int countBreakZoneByType(List<CardData> breakZone, boolean inclForwards,
			boolean inclBackups, boolean inclMonsters, boolean inclSummons,
			String elementFilter, int maxCost) {
		int count = 0;
		for (CardData c : breakZone) {
			if (c == null) continue;
			boolean typeOk = (inclForwards && c.isForward())
					|| (inclBackups  && c.isBackup())
					|| (inclMonsters && c.countsAsMonster())
					|| (inclSummons  && c.isSummon());
			if (!typeOk) continue;
			if (elementFilter != null && !c.containsElement(elementFilter)) continue;
			if (maxCost != -1 && c.cost() > maxCost) continue;
			count++;
		}
		return count;
	}

	/** The cards of {@code zone} in {@code category}, for {@link #countBreakZoneByType} to count. */
	private static List<CardData> ofCategory(List<CardData> zone, String category) {
		List<CardData> out = new ArrayList<>();
		for (CardData c : zone) if (c != null && CardFilters.meetsCategoryFilter(c, category)) out.add(c);
		return out;
	}

	/**
	 * How many distinct Elements are represented among the cards in one Break Zone.
	 *
	 * <p>Split on "/" so a Fire/Ice card counts as both, which is the same reading
	 * {@code selfDistinctElementCount} gives the field. Printed elements rather than effective
	 * ones: nothing on the board reaches into a Break Zone to change a card's Element, so the two
	 * are the same answer and the printed one needs no board to ask.
	 */
	static int breakZoneDistinctElementCount(List<CardData> breakZone) {
		Set<String> elems = new HashSet<>();
		for (CardData c : breakZone) {
			if (c == null) continue;
			for (String e : c.element().split("/")) elems.add(e);
		}
		return elems.size();
	}

	/**
	 * Counts the cards one player had put <em>from the field</em> into their Break Zone this turn,
	 * narrowed to {@code type} and {@code category}. Backs
	 * {@link GameContext#countP1PutFromFieldToBzThisTurn} and its P2 twin; see that javadoc for what
	 * the underlying set does and does not promise.
	 *
	 * <p>The type test reads the printed type rather than what the card was doing on the field: a
	 * Backup that a grant had made a Forward when it left counts as a Backup here. The gates that
	 * read this ask about "a Forward"/"a Character" as printed, and the card is already in the
	 * Break Zone by the time they run, where any such grant is long gone.
	 */
	private int countPutFromFieldToBzThisTurn(boolean sideIsP1, String type, String category) {
		int count = 0;
		for (CardData c : mw.turn(sideIsP1).putToBzFromFieldThisTurn) {
			if (c == null) continue;
			boolean typeOk = type == null
					? (c.isForward() || c.isBackup() || c.isMonster())
					: "Forward".equalsIgnoreCase(type) ? c.isForward()
					: "Backup".equalsIgnoreCase(type)  ? c.isBackup()
					: "Monster".equalsIgnoreCase(type) ? c.countsAsMonster()
					: false;
			if (typeOk && meetsCategoryFilter(c, category)) count++;
		}
		return count;
	}


	// =========================================================================================
	// Effect bookkeeping: seat, log, chosen targets, progress flag
	// =========================================================================================
			@Override public void logEntry(String msg) { if (!choosingOnly) mw.logEntry(msg); }
			@Override public void logChooseHeader(String msg) {
				if (mw.summonEffectTextAlreadyLogged) return;
				mw.logEntry(msg);
			}
			@Override public boolean isP1() { return isP1; }

			@Override public void recordChosenTargets(List<ForwardTarget> targets) {
				lastChosenTargets = targets == null ? List.of() : List.copyOf(targets);
			}
			@Override public List<ForwardTarget> lastChosenTargets() { return lastChosenTargets; }

			@Override public void preloadTargets(java.util.List<ForwardTarget> targets) { preloadedTargets = targets; }
			@Override public java.util.List<ForwardTarget> consumePreloadedTargets() {
				java.util.List<ForwardTarget> t = preloadedTargets; preloadedTargets = null; return t;
			}
			@Override public void preloadSettledDivision(List<Integer> amounts) { settledDivision = amounts; }
			@Override public List<Integer> consumeSettledDivision() {
				List<Integer> d = settledDivision; settledDivision = null; return d;
			}

			/** See {@link GameContext#setAiAlreadyRemoving}. */
			private List<ForwardTarget> aiAlreadyRemoving = List.of();
			/** See {@link GameContext#setAiMenuAim}. */
			private ForwardTarget       aiMenuAim         = null;

			/** The selections still to be replayed to the primitives that made them ({@link #preloadStackChoices}). */
			private final Deque<StackChoice> stackChoices = new ArrayDeque<>();
			/** Whether a primitive that chooses and then acts is running for its choice alone ({@link #chooseOnly}). */
			private boolean             choosingOnly;
			/** What it chose: nothing, until it says otherwise. */
			private List<ForwardTarget> chosenOnly = List.of();
			private List<StackPick>     picksOnly  = List.of();

			/** The cards {@link #stackChoices} chose, held from the start of the resolution, by the target that named each then. */
			private final Map<ForwardTarget, CardRef> stackChoiceCards = new HashMap<>();

			@Override public void preloadStackChoices(List<StackChoice> choices) {
				stackChoices.clear();
				stackChoices.addAll(choices);
				stackChoiceCards.clear();
				for (StackChoice c : choices)
					for (ForwardTarget t : c.targets()) {
						CardData card = mw.stackTargetCardOrNull(t);
						if (card != null) stackChoiceCards.put(t, mw.gameState.refTo(card));
					}
			}

			@Override public boolean lacksChoice(TwoSetChoice choice) {
				return !MainWindow.canFillBoth(choice, this::eligibleTargets);
			}

			/** What {@code spec} could choose now, in the zone it names. */
			List<ForwardTarget> eligibleTargets(TargetSpec spec) {
				return spec.zone() != null ? eligibleCharactersFromBreakZone(spec) : eligibleCharacters(spec);
			}

			@Override public boolean hasStackChoices() {
				return stackChoices.stream().anyMatch(c -> !c.isOptionStart());
			}

			@Override public void beginMenuOption() {
				if (stackChoices.stream().noneMatch(StackChoice::isOptionStart)) return;
				while (!stackChoices.poll().isOptionStart()) { }
			}

			@Override public StackChoice chooseOnly(String name, Runnable primitive) {
				choosingOnly = true;
				chosenOnly   = List.of();
				picksOnly    = List.of();
				try {
					primitive.run();
					return new StackChoice(name, chosenOnly, null, null, picksOnly);
				} finally {
					choosingOnly = false;
				}
			}

			/** What {@code primitive} chose as this effect went on the Stack, or {@code null} when it is still to ask. */
			private StackChoice takeStackChoice(String primitive) {
				StackChoice next = stackChoices.peek();
				if (next == null || !next.primitive().equals(primitive)) return null;
				stackChoices.poll();
				// An option of the menu resolved before this one may have moved the slots, or taken the card.
				List<ForwardTarget> targets = new ArrayList<>();
				List<Integer>       amounts = next.amounts() == null ? null : new ArrayList<>();
				for (int i = 0; i < next.targets().size(); i++) {
					ForwardTarget t = next.targets().get(i);
					CardRef chosen  = stackChoiceCards.get(t);
					ForwardTarget now = chosen == null ? t : mw.targetNow(t, chosen);
					if (now == null) continue;
					targets.add(now);
					if (amounts != null) amounts.add(next.amounts().get(i));
				}
				return next.with(targets, amounts);
			}

			private List<ForwardTarget> settledChoice(String primitive) {
				StackChoice made = takeStackChoice(primitive);
				return made == null ? null : made.targets();
			}

			/** {@link #settledChoice} as the cards themselves, for a primitive that acts on more than one. */
			private List<CardData> settledCards(String primitive) {
				List<ForwardTarget> made = settledChoice(primitive);
				return made == null ? null : made.stream().map(this::cardAtTarget).filter(Objects::nonNull).toList();
			}

			/**
			 * The entry {@code primitive} acts on, 1 of {@code targets}: the one it chose as its effect
			 * went on the Stack, or else {@code ask}'s answer. {@code null} — so that the caller does
			 * nothing — when the one chosen can no longer be, and when only the choice is wanted
			 * ({@link #chooseOnly}).
			 *
			 * @param legal what the choice asks of an entry; see {@link StackPick}
			 */
			private StackEntry chosenEntry(String primitive, List<StackEntry> targets, Predicate<StackEntry> legal,
					Supplier<StackEntry> ask) {
				StackChoice made = takeStackChoice(primitive);
				if (made != null)
					return made.picks().stream().map(StackPick::entry).filter(e -> indexOfEntry(targets, e) >= 0)
							.findFirst().orElse(null);
				StackEntry chosen = targets.size() == 1 ? targets.get(0) : ask.get();
				if (!choosingOnly) return chosen;
				if (chosen != null) picksOnly = List.of(StackPick.of(chosen, legal));
				return null;
			}

			/**
			 * {@link #chosenEntry} for a card in a zone no {@link ForwardTarget} names: its place in
			 * {@code candidates}, or -1.
			 */
			private int chosenCardIndex(String primitive, List<CardData> candidates, IntSupplier ask) {
				StackChoice made = takeStackChoice(primitive);
				if (made != null)
					return made.picks().isEmpty() ? -1
							: MainWindow.identityIndexOf(candidates, made.picks().get(0).card().card());
				int at = ask.getAsInt();
				if (!choosingOnly) return at;
				if (at >= 0) picksOnly = List.of(StackPick.of(mw.gameState.refTo(candidates.get(at))));
				return -1;
			}

			/** Records {@code cards}, each in a Break Zone, as what {@link #chooseOnly} was asked for. */
			private void recordChosenOnly(List<CardData> cards) {
				List<ForwardTarget> out = new ArrayList<>(cards.size());
				for (CardData c : cards)
					for (boolean side : new boolean[] { true, false }) {
						int at = MainWindow.identityIndexOf(
								side ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone(), c);
						if (at >= 0) out.add(new ForwardTarget(side, at, ForwardTarget.CardZone.BREAK_ZONE));
					}
				chosenOnly = out;
			}

			@Override public void resetEffectProgress() { mw.effectProgress = true; }
			@Override public void markEffectFizzled()   { if (!choosingOnly) mw.effectProgress = false; }
			@Override public boolean effectMadeProgress() { return mw.effectProgress; }

			@Override public void triggerWhenYouDoSo(CardData source, String payoffText, int xValue,
					Consumer<GameContext> payoff) {
				// The delayed ability's source is its parent's (rule 11.8.17.5). With none known, as
				// only a parse with no source can leave it, there is nothing to put on the Stack.
				CardData owner = source != null ? source : mw.currentAbilitySource;
				if (owner == null) {
					payoff.accept(this);
					return;
				}
				// Targets still preloaded here were meant for the payoff — the primary before it chose
				// nothing of them — so they go with it rather than being chosen again.
				mw.autoAbilityTriggers.triggerWhenYouDoSo(owner, isP1, isP1, payoffText, xValue,
						consumePreloadedTargets(), payoff);
			}


	// =========================================================================================
	// Forward slots: reads, state, and slot-addressed damage
	// =========================================================================================
			@Override public int p1ForwardCount()                    { return mw.p1ForwardCards.size(); }
			@Override public boolean fieldCardHasElement(CardData card, String elem) {
				return mw.effectiveContainsElement(card, elem);
			}

			@Override public CardData p1Forward(int idx)             { return mw.p1ForwardCards.get(idx); }
			@Override public int       p1ForwardCurrentDamage(int idx) { return mw.p1ForwardDamage.get(idx); }
			@Override public CardState p1ForwardState(int idx)          { return mw.p1ForwardStates.get(idx); }
			@Override public void damageP1Forward(int idx, int amount) {
				int scaled = abilityScaled(amount);
				if (idx < mw.p1ForwardCards.size()) scaled = applyOutgoingFieldAbilityMult(scaled, mw.p1ForwardCards.get(idx));
				mw.applyDamageToForward(true, idx, scaled, true, false);
			}

			@Override public int p2ForwardCount()                    { return mw.p2ForwardCards.size(); }
			@Override public CardData p2Forward(int idx)             { return mw.p2ForwardCards.get(idx); }
			@Override public int       p2ForwardCurrentDamage(int idx) { return mw.p2ForwardDamage.get(idx); }
			@Override public CardState p2ForwardState(int idx)          { return mw.p2ForwardStates.get(idx); }
			@Override public void damageP2Forward(int idx, int amount) {
				int scaled = abilityScaled(amount);
				if (idx < mw.p2ForwardCards.size()) scaled = applyOutgoingFieldAbilityMult(scaled, mw.p2ForwardCards.get(idx));
				mw.applyDamageToForward(false, idx, scaled, true, false);
			}

			// Straight delegation to the readers every other gameplay caller already uses, so a
			// resolver filter and the engine cannot disagree about what a card's Job or Element is.
			@Override public boolean effectiveHasElement(CardData card, String element) {
				return mw.effectiveContainsElement(card, element);
			}
			@Override public boolean effectiveHasJob(CardData card, String jobFilter) {
				return mw.meetsJobFilterEffective(card, jobFilter);
			}

			@Override public void damageP1ForwardUnreduced(int idx, int amount) {
				int scaled = abilityScaled(amount);
				if (idx < mw.p1ForwardCards.size()) scaled = applyOutgoingFieldAbilityMult(scaled, mw.p1ForwardCards.get(idx));
				mw.applyDamageToForward(true, idx, scaled, true, true);
			}
			@Override public void damageP2ForwardUnreduced(int idx, int amount) {
				int scaled = abilityScaled(amount);
				if (idx < mw.p2ForwardCards.size()) scaled = applyOutgoingFieldAbilityMult(scaled, mw.p2ForwardCards.get(idx));
				mw.applyDamageToForward(false, idx, scaled, true, true);
			}

			private int abilityScaled(int amount) {
				CardData src = mw.damageResolver.damageSource();
				int mult = mw.currentAbilitySource == null ? 1 : mw.turn(isP1).abilityOutgoingDmgMult;
				if (src == null) return amount * mult;
				mult *= mw.outgoingDmgMultiplierMap.getOrDefault(src, 1);
				if (mw.nextOutgoingDmgDoublerSet.remove(src)) mult *= 2;
				int flat = mw.outgoingDmgFlatBoostMap.getOrDefault(src, 0);
				return amount * mult + flat;
			}

			/**
			 * The source's own outgoing multipliers against {@code target} — Warrior of Light
			 * 1-005R's cost-gated doubler and Sophie 16-076R's ability-damage one.
			 *
			 * <p>Read through {@code MainWindow.effectiveFieldAbilities} and gated on
			 * {@code lostAbilitiesCards} and the printing's own "Damage N --" threshold, exactly
			 * as {@code MainWindow.combatDamageFieldAbilityMult} reads the same two patterns for
			 * combat damage. The two are one rule asked at two moments; reading the printed list
			 * here meant a granted copy doubled nothing and a source that had lost its abilities
			 * doubled anyway.
			 */
			private int applyOutgoingFieldAbilityMult(int amount, CardData target) {
				CardData src = mw.damageResolver.damageSource();
				if (src == null || mw.lostAbilitiesCards.contains(src)) return amount;
				Boolean side = mw.fieldSideOf(src);
				int dmg = side == null ? 0
						: (side ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
				for (FieldAbility fa : mw.effectiveFieldAbilities(src)) {
					if (fa.damageThreshold() > 0 && dmg < fa.damageThreshold()) continue;
					Matcher m = AutoAbilityTriggers.FA_DOUBLE_DAMAGE_VS_COST_THRESHOLD.matcher(fa.effectText());
					if (m.find() && m.group("name").trim().equalsIgnoreCase(src.name())
							&& target.cost() >= Integer.parseInt(m.group("cost")))
						amount *= 2;
					Matcher m2 = AutoAbilityTriggers.FA_DOUBLE_ABILITY_DAMAGE.matcher(fa.effectText());
					if (mw.currentAbilitySource != null && m2.find() && m2.group("name").trim().equalsIgnoreCase(src.name()))
						amount *= 2;
				}
				return amount;
			}


	// =========================================================================================
	// Damage scaling: doubling and outgoing boosts
	// =========================================================================================
			@Override public void doubleOutgoingDamage(CardData source) {
				int cur = mw.outgoingDmgMultiplierMap.getOrDefault(source, 1);
				mw.outgoingDmgMultiplierMap.put(source, cur * 2);
				logEntry(source.name() + " — outgoing damage ×" + (cur * 2) + " until end of turn");
			}

			@Override public void boostForwardOutgoingDamageThisTurn(ForwardTarget t, int amount) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				mw.outgoingDmgFlatBoostMap.merge(card, amount, Integer::sum);
				logEntry(card.name() + " — outgoing combat damage +" + amount + " vs Forwards until end of turn");
			}

			@Override public void boostOutgoingDamageToOpposingForwardsThisTurn(ForwardTarget t, int amount) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				mw.outgoingDmgToOpposingBoostMap.merge(card, amount, Integer::sum);
				logEntry(card.name() + " — outgoing damage +" + amount + " vs the opponent's Forwards until end of turn");
			}

			@Override public void boostSelfOutgoingDamageThisTurn(CardData source, int amount) {
				if (isMovedOwnCard(source)) return;
				mw.outgoingDmgFlatBoostMap.merge(source, amount, Integer::sum);
				logEntry(source.name() + " — outgoing combat damage +" + amount + " vs Forwards until end of turn");
			}


	// =========================================================================================
	// Warp Counters
	// =========================================================================================
			@Override public void chooseAndRemoveWarpCounter() {
				ChosenWarpEntry chosen = pickWarpEntry("chooseAndRemoveWarpCounter");
				if (chosen != null) removeOneWarpCounter(chosen.entry(), chosen.ownerIsP1());
			}

			@Override public void chooseAndMayRemoveWarpCounter() {
				ChosenWarpEntry chosen = pickWarpEntry("chooseAndMayRemoveWarpCounter");
				if (chosen == null) return;
				GameState.WarpEntry e = chosen.entry();
				String prompt = "Remove 1 Warp Counter from \"" + e.card.name() + "\" ("
						+ e.counters + " → " + (e.counters - 1) + ")?";
				// The AI hurries its own cards in and leaves its opponent's to wait.
				if (!askYesNo(isP1, ChoiceKind.MAY, prompt, "You May", "Waiting for your opponent: " + prompt,
						CPUOptional.ask(CPUOptional.Cost.ON_CHOSEN, prompt, () -> chosen.ownerIsP1() == isP1, this::logEntry))) {
					logEntry((isP1 ? "" : "[P2] ") + "Declined to remove Warp Counter from \"" + e.card.name() + "\"");
					return;
				}
				removeOneWarpCounter(e, chosen.ownerIsP1());
			}

			/** Takes 1 Warp Counter off {@code entry}, in {@code ownerIsP1}'s Warp zone. */
			private void removeOneWarpCounter(GameState.WarpEntry entry, boolean ownerIsP1) {
				logEntry((isP1 ? "" : "[P2] ") + "Remove Warp Counter from \"" + entry.card.name()
						+ "\" (" + entry.counters + " → " + (entry.counters - 1) + ")");
				// Push warp-resolve first (sits below the trigger on the stack) so the
				// counter-removed auto-ability resolves before the card enters the field.
				boolean willResolve = entry.counters - 1 <= 0;
				if (willResolve) mw.gameState.pushStack(StackEntry.forWarpResolve(entry.card, ownerIsP1));
				mw.autoAbilityTriggers.triggerAutoAbilitiesForWarpCounterRemoved(entry.card, ownerIsP1);
				mw.gameState.removeOneWarpCounterFrom(entry.card, ownerIsP1);
				if (willResolve) {
					if (ownerIsP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				}
				if (ownerIsP1) mw.refreshP1WarpZoneUI(); else mw.refreshP2WarpZoneUI();
			}

			/** A card picked out of a Warp zone, and whose zone it is. */
			private record ChosenWarpEntry(GameState.WarpEntry entry, boolean ownerIsP1) {}

			/**
			 * This context's player picks 1 card in either player's Warp zone — "choose 1 card removed
			 * from the game" names no owner — or {@code null} when they picked none. A lone card is
			 * taken without asking. The chooser's own cards come first, each zone in the order the
			 * cards were Warped, so both clients number them alike and the position is the answer. The
			 * AI takes its own card nearest to arriving, or the opponent's furthest from it.
			 */
			private ChosenWarpEntry pickWarpEntry(String primitive) {
				List<ChosenWarpEntry> all = new ArrayList<>();
				for (boolean owner : new boolean[] { isP1, !isP1 })
					for (GameState.WarpEntry e : owner ? mw.gameState.getP1WarpZone() : mw.gameState.getP2WarpZone())
						all.add(new ChosenWarpEntry(e, owner));
				if (all.isEmpty()) {
					logEntry((isP1 ? "" : "[P2] ") + "No card with a Warp Counter on it — no target.");
					return null;
				}
				List<CardData> cards = new ArrayList<>();
				for (ChosenWarpEntry e : all) cards.add(e.entry().card);
				int idx = chosenCardIndex(primitive, cards, () -> all.size() == 1 ? 0 : mw.decideOption(isP1, all.size(),
						"Waiting for your opponent to choose a card with a Warp Counter...",
						() -> mw.showCardImageChooser(cards, "Choose 1 card — Remove Warp Counter", false),
						() -> cpuWarpPick(all)));
				return idx < 0 ? null : all.get(idx);
			}

			private int cpuWarpPick(List<ChosenWarpEntry> all) {
				int best = 0;
				for (int i = 1; i < all.size(); i++) {
					ChosenWarpEntry a = all.get(i), b = all.get(best);
					if (a.ownerIsP1() != b.ownerIsP1()) continue;
					int fewer = Integer.compare(b.entry().counters, a.entry().counters);
					if ((a.ownerIsP1() == isP1 ? fewer : -fewer) > 0) best = i;
				}
				return best;
			}

			@Override public int warpCountersOnNamed(String cardName) {
				for (GameState.WarpEntry e : isP1 ? mw.gameState.getP1WarpZone() : mw.gameState.getP2WarpZone())
					if (e.card.name().equalsIgnoreCase(cardName)) return e.counters;
				return 0;
			}

			@Override public void removeWarpCountersFromNamed(String cardName, int count) {
				String p = isP1 ? "" : "[P2] ";
				for (int removed = 0; removed < count; removed++) {
					List<GameState.WarpEntry> zone = isP1
							? mw.gameState.getP1WarpZone() : mw.gameState.getP2WarpZone();
					GameState.WarpEntry entry = null;
					for (GameState.WarpEntry e : zone)
						if (e.card.name().equalsIgnoreCase(cardName)) { entry = e; break; }
					if (entry == null) {
						// Either the card was never in the zone or the previous pass took its last
						// counter and resolved it onto the field. Both mean there is nothing left
						// to remove, so stop rather than logging a miss per remaining iteration.
						if (removed == 0) logEntry(p + "No \"" + cardName + "\" in the Warp zone — nothing to remove");
						return;
					}
					logEntry(p + "Remove Warp Counter from \"" + cardName
							+ "\" (" + entry.counters + " → " + (entry.counters - 1) + ")");
					// Same ordering as removeOneWarpCounter: the warp-resolve is pushed
					// first so it sits below the counter-removed trigger and the card enters the
					// field after that trigger has resolved.
					boolean willResolve = entry.counters - 1 <= 0;
					if (willResolve) mw.gameState.pushStack(StackEntry.forWarpResolve(entry.card, isP1));
					mw.autoAbilityTriggers.triggerAutoAbilitiesForWarpCounterRemoved(entry.card, isP1);
					mw.gameState.removeOneWarpCounterFrom(entry.card, isP1);
					if (willResolve) {
						if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
					}
					if (isP1) mw.refreshP1WarpZoneUI(); else mw.refreshP2WarpZoneUI();
				}
			}


	// =========================================================================================
	// Incoming-damage modifiers and extra-cost readbacks
	// =========================================================================================
			@Override public void doubleOpponentForwardIncomingDamage() {
				if (isP1) {
					mw.p2Turn.forwardIncomingDmgMult *= 2;
					logEntry("Opponent's Forwards — incoming damage ×" + mw.p2Turn.forwardIncomingDmgMult + " until end of turn");
				} else {
					mw.p1Turn.forwardIncomingDmgMult *= 2;
					logEntry("Opponent's Forwards — incoming damage ×" + mw.p1Turn.forwardIncomingDmgMult + " until end of turn");
				}
			}
			@Override public void increaseAllForwardIncomingDamage(int amount) {
				mw.globalForwardIncomingDmgIncrease += amount;
				logEntry("All Forwards — incoming damage +" + amount + " until end of turn (total +" + mw.globalForwardIncomingDmgIncrease + ")");
			}
			@Override public void doubleForwardIncomingDamageThisTurn(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				int cur = mw.perCardIncomingDmgMultiplierMap.getOrDefault(card, 1);
				mw.perCardIncomingDmgMultiplierMap.put(card, cur * 2);
				logEntry(card.name() + " — incoming damage ×" + (cur * 2) + " until end of turn");
			}
			@Override public void doubleForwardNextOutgoingDamage(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				mw.nextOutgoingDmgDoublerSet.add(card);
				logEntry(card.name() + " — next outgoing damage doubled this turn");
			}
			@Override public void doublePlayerAbilityOutgoingDamage() {
				if (isP1) {
					mw.p1Turn.abilityOutgoingDmgMult *= 2;
					logEntry("P1's abilities — outgoing damage ×" + mw.p1Turn.abilityOutgoingDmgMult + " until end of turn");
				} else {
					mw.p2Turn.abilityOutgoingDmgMult *= 2;
					logEntry("P2's abilities — outgoing damage ×" + mw.p2Turn.abilityOutgoingDmgMult + " until end of turn");
				}
			}
			@Override public boolean wasExtraCostPaid()          { return mw.currentSummonPaidExtraCost; }
			@Override public int extraCostRemovedCardPower()     { return mw.currentExtraCostRemovedCardPower; }
			@Override public int revealedForwardPower()          { return mw.currentRevealedForwardPower; }
			@Override public int abilityPaymentElementCount()    { return mw.currentAbilityPaymentElements; }
			@Override public int extraCostDiscardedCardCost()    { return mw.currentExtraCostDiscardedCardCost; }
			@Override public void damageTargetUnreduced(ForwardTarget t, int amount) {
				if (t.zone() == ForwardTarget.CardZone.BACKUP) { mw.applyDamageToBackup(t.isP1(), t.idx(), amount); return; }
				if (t.zone() == ForwardTarget.CardZone.MONSTER) { mw.applyDamageToMonster(t.isP1(), t.idx(), amount); return; }
				if (t.isP1()) damageP1ForwardUnreduced(t.idx(), amount);
				else          damageP2ForwardUnreduced(t.idx(), amount);
			}

			@Override public List<ActingForward> actingForwards(boolean p1Side) {
				List<ActingForward> out = new ArrayList<>();
				List<CardData> declared = p1Side ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers;
				List<CardData> monsters = p1Side ? mw.p1MonsterCards : mw.p2MonsterCards;
				for (int i = 0; i < monsters.size(); i++) {
					if (!(p1Side ? mw.isP1MonsterTemporarilyForward(i) : mw.isP2MonsterTemporarilyForward(i))) continue;
					CardData c = monsters.get(i);
					out.add(new ActingForward(new ForwardTarget(p1Side, i, ForwardTarget.CardZone.MONSTER), c,
							(p1Side ? mw.p1MonsterStates : mw.p2MonsterStates).get(i),
							mw.fieldCombatDamage(p1Side, ForwardTarget.CardZone.MONSTER, i),
							mw.fieldForwardPower(p1Side, ForwardTarget.CardZone.MONSTER, i),
							MainWindow.identityIndexOf(declared, c) >= 0, actingForwardBlocking(p1Side, c)));
				}
				CardData[] backups = p1Side ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; i < backups.length; i++) {
					if (backups[i] == null) continue;
					if (!(p1Side ? mw.isP1BackupTemporarilyForward(i) : mw.isP2BackupTemporarilyForward(i))) continue;
					CardData c = backups[i];
					out.add(new ActingForward(new ForwardTarget(p1Side, i, ForwardTarget.CardZone.BACKUP), c,
							(p1Side ? mw.p1BackupStates : mw.p2BackupStates)[i],
							mw.fieldCombatDamage(p1Side, ForwardTarget.CardZone.BACKUP, i),
							mw.fieldForwardPower(p1Side, ForwardTarget.CardZone.BACKUP, i),
							MainWindow.identityIndexOf(declared, c) >= 0, actingForwardBlocking(p1Side, c)));
				}
				return out;
			}

			/**
			 * Whether {@code card}, a Monster or Backup acting as a Forward, is blocking. Only P1's
			 * declared blocker is recorded for these rows; the Forward row's blockers are read by
			 * index instead.
			 */
			private boolean actingForwardBlocking(boolean p1Side, CardData card) {
				return p1Side && card == mw.p1DeclaredBlocker;
			}


	// =========================================================================================
	// Damage shields: reduction, redirection and negation
	// =========================================================================================
			@Override public void shieldNextIncomingDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nextIncomingDmgZeroSet.add(c);
			}
			@Override public void shieldAllIncomingDamageThisTurn(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.allIncomingDmgZeroThisTurnSet.add(c);
				logEntry(c.name() + " — damage dealt to it becomes 0 for the rest of the turn");
			}
			@Override public void zeroAllOutgoingDamageThisTurn(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.allOutgoingDmgZeroThisTurnSet.add(c);
				logEntry(c.name() + " — damage it deals becomes 0 for the rest of the turn");
			}
			@Override public void barOpponentFromCastingName(String cardName) {
				mw.barCastName(cardName, !isP1);
			}
			@Override public void barOpponentFromPlayingNameWhileOnField(String cardName, CardData source) {
				mw.barPlayNameWhileOnField(cardName, !isP1, source);
			}
			@Override public void zeroOutgoingAbilityDamageToForwardsThisTurn(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.abilityDmgToForwardZeroedThisTurnSet.add(c);
				logEntry(c.name() + " — non-battle damage it deals to a Forward becomes 0 for the rest of the turn");
			}
			@Override public void shieldNextOpponentEffectDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.nextOppEffectDmgZeroSet.add(c);
				logEntry(c.name() + " — next damage from your opponent's Summons or abilities becomes 0");
			}
			@Override public void shieldNextEffectDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nextEffectDmgZeroSet.add(c);
			}
			@Override public void shieldNextDamageFromForward(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nextForwardDmgZeroSet.add(c);
			}
			@Override public void redirectNextIncomingDamage(ForwardTarget from, ForwardTarget to) {
				CardData cFrom = mw.autoAbilityTriggers.fieldCardData(from);
				CardData cTo   = mw.autoAbilityTriggers.fieldCardData(to);
				if (cFrom != null && cTo != null) mw.nextIncomingDmgRedirectMap.put(cFrom, cTo);
			}
			@Override public void shieldNextIncomingDamageReduction(ForwardTarget t, int reduction) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nextIncomingDmgReduceMap.merge(c, reduction, Integer::sum);
			}
			@Override public void shieldNextIncomingDamageReductionKickback(ForwardTarget t, int reduction,
					CardData bearer, int damage) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c == null) return;
				mw.nextIncomingDmgReduceMap.merge(c, reduction, Integer::sum);
				mw.nextIncomingDmgReduceKickbackMap.put(c, new MainWindow.ShieldKickback(isP1, bearer, damage));
			}
			@Override public void shieldNextAbilityIncomingDamageReduction(ForwardTarget t, int reduction) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nextAbilityDmgReduceMap.merge(c, reduction, Integer::sum);
			}
			@Override public void debuffIncomingDamageIncrease(ForwardTarget t, int amount) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.incomingDmgIncreaseMap.merge(c, amount, Integer::sum);
			}
			@Override public void shieldAbilityDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nullifyAbilityDmgSet.add(c);
			}
			@Override public void shieldOwnForwardsSummonDamage() {
				mw.turn(isP1).forwardsTakeNoSummonDamage = true;
			}
			@Override public void shieldOwnForwardsAbilityDamageFilter(Predicate<CardData> filter) {
				(mw.turn(isP1).nullifyAbilityDmgFilters).add(filter);
			}
			@Override public void activateDoublecastFreeSummons() {
				if (isP1) { mw.p1DoublecastFreeSummons = true; mw.p1DoublecastLastSummonCost = -1; }
				else      { mw.p2DoublecastFreeSummons = true; mw.p2DoublecastLastSummonCost = -1; }
			}
			/*
			 * "Remove it from the game for as long as [X] is on the field." Any Character on the field
			 * can be the one removed — Kraken (III) 25-091H takes a Backup — and X can stand in any
			 * zone of the field: Deathgaze (IX) 8-056R and Chocobo Eater 19-027R are Monsters.
			 *
			 * An X that has left the field before this resolves removes nothing: the time it names is
			 * already over (the FAQ for Necron 25-019C, Kraken (III), Chocobo Eater, Deathgaze (IX) and
			 * Dorgann 7-056H).
			 */
			@Override public void removeTargetFromGameWhileNamedCardOnField(ForwardTarget t, String watcherName) {
				CardData exiled = mw.fieldCardDataOrNull(t);
				if (exiled == null) return;
				CardData watcher = watcherOnField(watcherName);
				if (watcher == null) {
					logEntry(watcherName + " is no longer on the field — " + exiled.name() + " is not removed");
					markEffectFizzled();
					return;
				}
				mw.tempExiledCards.put(exiled, watcher);
				logEntry(exiled.name() + " — removed from the game while " + watcher.name() + " is on the field");
				removeTargetFromGame(t);
			}

			/**
			 * The card a "for as long as [X] is on the field" duration is tied to, if it is on the field
			 * now. X names the ability's own card, so that instance is the one asked about — a second
			 * copy that arrived in the meantime is a different card, whose stay lends this one nothing.
			 * A name that is not the resolving ability's own card is looked for on its controller's side.
			 */
			private CardData watcherOnField(String watcherName) {
				CardData source = mw.currentAbilitySource;
				if (source != null && source.name().equalsIgnoreCase(watcherName))
					return mw.currentFieldTargetOf(source, true, -1) != null
							|| mw.currentFieldTargetOf(source, false, -1) != null ? source : null;
				for (CardData c : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards)
					if (CardFilters.meetsCardNameFilter(c, watcherName)) return c;
				for (CardData c : isP1 ? mw.p1BackupCards : mw.p2BackupCards)
					if (c != null && CardFilters.meetsCardNameFilter(c, watcherName)) return c;
				for (CardData c : isP1 ? mw.p1MonsterCards : mw.p2MonsterCards)
					if (CardFilters.meetsCardNameFilter(c, watcherName)) return c;
				return null;
			}

			@Override public void putCardRemovedBySourceIntoBreakZone(CardData source) {
				List<CardData> removed = new ArrayList<>();
				for (Map.Entry<CardData, CardData> e : mw.tempExiledCards.entrySet())
					if (e.getValue() == source) removed.add(e.getKey());
				if (removed.isEmpty()) {
					logEntry("No card removed by " + source.name() + "'s ability — effect fizzles");
					markEffectFizzled();
					return;
				}
				// tempExiledCards iterates in identity-hash order, which differs between the two
				// clients; the order the cards reached the zone does not.
				List<CardData> rfgOrder = new ArrayList<>(mw.gameState.getP1RemovedFromGame());
				rfgOrder.addAll(mw.gameState.getP2RemovedFromGame());
				removed.sort(Comparator.comparingInt(c -> MainWindow.identityIndexOf(rfgOrder, c)));
				int idx = chosenCardIndex("putCardRemovedBySourceIntoBreakZone", removed,
						() -> removed.size() == 1 ? 0 : mw.decideOption(isP1, removed.size(),
						"Waiting for your opponent to choose a card removed by " + source.name() + "...",
						() -> mw.showCardImageChooser(removed,
								"Choose 1 card removed by " + source.name() + "'s ability", true),
						() -> 0));
				if (idx < 0) { markEffectFizzled(); return; }
				CardData pick = removed.get(idx);
				mw.tempExiledCards.remove(pick);
				mw.gameState.removeFromPermanentRfp(pick);
				mw.addToBreakZone(pick);
				boolean ownerP1 = Boolean.TRUE.equals(mw.gameState.getIdentity().get(pick));
				if (ownerP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				logEntry(pick.name() + " → Break Zone (no longer returns to the field)");
			}

			@Override public void makeRfgCostCardCastableThisTurn(String cardName) {
				// "Until the end of your turn": used on the opponent's turn, that is the turn after it.
				boolean ownTurn = (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1;
				boolean any = false;
				for (CardData c : mw.lastRfgCostCards) {
					if (!CardFilters.meetsCardNameFilter(c, cardName)) continue;
					mw.registerBorrowedPlayable(isP1, c, new PlayableEntry(PlayableEntry.SourceZone.RFP, 0, false, false, false, ownTurn));
					if (!ownTurn) scheduleAtEndOfControllerNextTurn(ctx -> {
						(isP1 ? mw.bzPlayableP1 : mw.bzPlayableP2).remove(c);
						mw.refreshPlayableCardsButton();
					});
					logEntry((isP1 ? "" : "[P2] ") + c.name() + " — castable from Removed From Game until the end of "
							+ (ownTurn ? "the turn" : (isP1 ? "your" : "P2's") + " next turn"));
					any = true;
				}
				if (!any) logEntry("No " + cardName + " was removed by this ability's cost — nothing to register");
			}
			@Override public void shieldAbilityOnlyDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nullifyAbilityOnlyDmgSet.add(c);
			}
			@Override public void shieldOpponentAbilityOnlyDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nullifyOppAbilityOnlyDmgSet.add(c);
			}
			@Override public void shieldNonLethal(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.perCardNonLethalDmgSet.add(c);
			}
			@Override public void shieldPlayerNextDamage() {
				if (isP1) { mw.p1Turn.nextDamageZero = true; if (mw.p1ShieldIcon != null) mw.p1ShieldIcon.reset(); }
				else       { mw.p2Turn.nextDamageZero = true; if (mw.p2ShieldIcon != null) mw.p2ShieldIcon.reset(); }
			}
			@Override public void shieldPlayerNextDamageRedirect(String cardName, int damage) {
				shieldPlayerNextDamage();
				if (isP1) { mw.p1Turn.nextDamageZeroRedirectName = cardName; mw.p1Turn.nextDamageZeroRedirectDmg = damage; }
				else      { mw.p2Turn.nextDamageZeroRedirectName = cardName; mw.p2Turn.nextDamageZeroRedirectDmg = damage; }
			}
			@Override public void disableOpponentDamageReduction() {
				if (isP1) mw.p2Turn.dmgReductionDisabled = true; else mw.p1Turn.dmgReductionDisabled = true;
			}
			@Override public void shieldNextOutgoingDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t); if (c != null) mw.nextOutgoingDmgZeroSet.add(c);
			}
			@Override public void shieldActivePlayerNonLethal() {
				if (isP1) mw.p1Turn.nonLethalProtection = true; else mw.p2Turn.nonLethalProtection = true;
			}
			@Override public void shieldActivePlayerDamageReduction(int reduction) {
				if (isP1) mw.p1Turn.globalDmgReduction += reduction; else mw.p2Turn.globalDmgReduction += reduction;
			}

			@Override public void negateAllDamage(ForwardTarget t) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) return;
				if (t.isP1()) {
					int idx = t.idx();
					if (idx < 0 || idx >= mw.p1ForwardCards.size() || mw.p1ForwardDamage.get(idx) == 0) return;
					logEntry(p1Forward(idx).name() + " — all damage negated");
					mw.p1ForwardDamage.set(idx, 0);
					mw.refreshP1ForwardSlot(idx);
					mw.animateDamageNegated(true, idx);
				} else {
					int idx = t.idx();
					if (idx < 0 || idx >= mw.p2ForwardCards.size() || mw.p2ForwardDamage.get(idx) == 0) return;
					logEntry("[P2] " + mw.p2ForwardCards.get(idx).name() + " — all damage negated");
					mw.p2ForwardDamage.set(idx, 0);
					mw.refreshP2ForwardSlot(idx);
					mw.animateDamageNegated(false, idx);
				}
			}

			@Override public void negateAllDamageOwnForwards() {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<Integer>  dmg  = isP1 ? mw.p1ForwardDamage : mw.p2ForwardDamage;
				for (int i = 0; i < fwds.size(); i++) {
					if (dmg.get(i) == 0) continue;
					logEntry((isP1 ? "" : "[P2] ") + fwds.get(i).name() + " — all damage negated");
					dmg.set(i, 0);
					if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
					mw.animateDamageNegated(isP1, i);
				}
			}


	// =========================================================================================
	// Cannot-be-chosen and cannot-be-broken protections
	// =========================================================================================
			@Override public void shieldCannotBeChosen(ForwardTarget t, boolean bySummons, boolean byAbilities) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				if (bySummons)   mw.cannotBeChosenBySummons.add(c);
				if (byAbilities) mw.cannotBeChosenByAbilities.add(c);
			}

			@Override public void shieldCannotBeBroken(ForwardTarget t) {
				CardData c = grantTraitThisTurn(t, CardData.Trait.CANNOT_BE_BROKEN);
				if (c == null) return;
				logEntry((t.isP1() ? "" : "[P2] ") + c.name() + " cannot be broken until end of turn");
			}

			@Override public void shieldCannotBeBrokenByNonDmg(ForwardTarget t) {
				CardData c = grantTraitThisTurn(t, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG);
				if (c == null) return;
				logEntry((t.isP1() ? "" : "[P2] ") + c.name() + " cannot be broken by opposing non-damage Summons or abilities until end of turn");
			}

			/**
			 * Gives the card at {@code t} {@code trait} until the end of the turn, wherever on the
			 * field it stands — "it cannot be broken" is as good on a Backup as on a Forward (18-053C
			 * Delusory Knight, 5-087R Doga). Returns the card, or {@code null} when there is none.
			 */
			private CardData grantTraitThisTurn(ForwardTarget t, CardData.Trait trait) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return null;
				switch (t.zone()) {
					case FORWARD -> (t.isP1() ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits).get(t.idx()).add(trait);
					case BACKUP  -> {
						(t.isP1() ? mw.p1BackupTempTraits : mw.p2BackupTempTraits)
								.computeIfAbsent(c, k -> EnumSet.noneOf(CardData.Trait.class)).add(trait);
						if (t.isP1()) mw.refreshP1BackupSlot(t.idx()); else mw.refreshP2BackupSlot(t.idx());
					}
					case MONSTER -> {
						(t.isP1() ? mw.p1MonsterTempTraits : mw.p2MonsterTempTraits)
								.computeIfAbsent(c, k -> EnumSet.noneOf(CardData.Trait.class)).add(trait);
						if (t.isP1()) mw.refreshP1MonsterSlot(t.idx()); else mw.refreshP2MonsterSlot(t.idx());
					}
					case BREAK_ZONE -> { return null; }
				}
				return c;
			}


	// =========================================================================================
	// Delayed marks armed on a target
	// =========================================================================================
			@Override public void markTargetRfgInsteadOfBzThisTurn(ForwardTarget t) {
				// Any card on the field: a Monster or Backup acting as a Forward is swept with the
				// Forwards, and every field row's break files through addToBreakZone(card, true).
				if (t.zone() != ForwardTarget.CardZone.FORWARD && t.zone() != ForwardTarget.CardZone.MONSTER
						&& t.zone() != ForwardTarget.CardZone.BACKUP) return;
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.rfgInsteadOfBzThisTurn.add(c);
				logEntry((t.isP1() ? "" : "[P2] ") + c.name()
						+ " — if put from the field into the Break Zone this turn, removed from the game instead");
			}

			@Override public void armEffectOnFieldToBzMark(DelayedBzEffect armed) { armedBzEffectMark = armed; }

			@Override public void armRfgInsteadOfBzMark() { armedRfgInsteadMark = true; }

			@Override public boolean consumeRfgInsteadOfBzMark() {
				boolean a = armedRfgInsteadMark; armedRfgInsteadMark = false; return a;
			}

			@Override public DelayedBzEffect consumeEffectOnFieldToBzMark() {
				DelayedBzEffect a = armedBzEffectMark; armedBzEffectMark = null; return a;
			}

			@Override public void markTargetEffectOnFieldToBzThisTurn(ForwardTarget t, DelayedBzEffect armed) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) return;
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				// isP1, not t.isP1(): the trigger belongs to whoever resolved the ability, while the
				// marked Forward is usually the opponent's.
				mw.effectOnFieldToBzThisTurn
						.computeIfAbsent(c, k -> new ArrayList<>())
						.add(new MainWindow.DelayedTrigger(mw.gameState.refTo(armed.source()), isP1, armed.ability()));
				logEntry((t.isP1() ? "" : "[P2] ") + c.name()
						+ " — when put from the field into the Break Zone this turn, "
						+ (isP1 ? "P1" : "P2") + ": " + armed.label());
			}

			@Override public void markTargetLeavesFieldTriggerThisTurn(ForwardTarget t, CardData source,
					AutoAbility trigger) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD || source == null) return;
				CardData marked = mw.autoAbilityTriggers.fieldCardData(t);
				if (marked == null) return;
				mw.delayedLeavesFieldTriggers
						.computeIfAbsent(marked, k -> new ArrayList<>())
						.add(new MainWindow.DelayedTrigger(mw.gameState.refTo(source), isP1, trigger));
				logEntry((t.isP1() ? "" : "[P2] ") + marked.name()
						+ " — when it leaves the field this turn, " + source.name() + ": " + trigger.effectText());
			}


	// =========================================================================================
	// Source-card protections and granted abilities
	// =========================================================================================
			@Override public void dullSourceForward(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) == Priming.acting(source)) {
						dullTarget(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
						return;
					}
				}
			}

			@Override public boolean dullActiveSource(CardData source) {
				if (isMovedOwnCard(source)) return false;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<CardState> states = isP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) != Priming.acting(source)) continue;
					if (states.get(i) != CardState.ACTIVE) return false;
					dullTarget(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
					return states.get(i) == CardState.DULL;
				}
				return false;
			}

			@Override public void shieldSourceForward(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<EnumSet<CardData.Trait>> tempList =
						isP1 ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) == Priming.acting(source)) {
						tempList.get(i).add(CardData.Trait.CANNOT_BE_BROKEN);
						logEntry((isP1 ? "" : "[P2] ") + fwds.get(i).name() + " cannot be broken until end of turn");
						return;
					}
				}
			}

			@Override public void shieldSourceForwardUntilOpponentTurnEnd(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : fwds) {
					if (c != source) continue;
					// Keyed by the instance on the field rather than by row, so the shield follows
					// the card across a row reshuffle the way every other outlasting grant does.
					(isP1 ? mw.p1CannotBeBrokenUntilOppTurnEnd : mw.p2CannotBeBrokenUntilOppTurnEnd).add(c);
					logEntry((isP1 ? "" : "[P2] ") + c.name()
							+ " cannot be broken until the end of your opponent's turn");
					return;
				}
			}

			@Override public void shieldAllOwnForwards() {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<EnumSet<CardData.Trait>> tempList =
						isP1 ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits;
				for (int i = 0; i < fwds.size(); i++) {
					tempList.get(i).add(CardData.Trait.CANNOT_BE_BROKEN);
					logEntry((isP1 ? "" : "[P2] ") + fwds.get(i).name() + " cannot be broken until end of turn");
				}
			}

			@Override public void shieldBreaktouchBattle(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.breaktouchBattleSet.add(c);
				logEntry((t.isP1() ? "" : "[P2] ") + c.name() + " — Breaktouch (battle damage) until end of turn");
			}

			@Override public void gainTargetActionAbilitiesUntilEndOfTurn(CardData source, ForwardTarget target) {
				CardData donor = mw.autoAbilityTriggers.fieldCardData(target);
				if (source == null || donor == null) return;
				List<ActionAbility> gained = new ArrayList<>();
				for (ActionAbility aa : donor.actionAbilities()) {
					if (aa.isSpecial() || aa.breakZoneOnly() != null || aa.whileCardInHand()) continue;
					gained.add(aa.withEffectText(ActionResolver.substituteSourceName(
							aa.effectText(), donor.name(), source.name())));
				}
				if (gained.isEmpty()) {
					logEntry(donor.name() + " has no action abilities for " + source.name() + " to gain");
					return;
				}
				// The borrower's own side, not the donor's: the abilities are used by source, and
				// this is the map fieldAbilityChoices reads when source's buttons are built.
				Map<CardData, List<ActionAbility>> map = isP1 ? mw.p1TempGrantedAbilities : mw.p2TempGrantedAbilities;
				map.computeIfAbsent(source, k -> new ArrayList<>()).addAll(gained);
				// Dropped at end of turn with the rest of the temp-grant map
				// (MainWindow.clearBackupForwardState), which is what "until the end of the turn"
				// means here; an explicit end-of-turn effect would double up with it.
				for (ActionAbility aa : gained)
					logEntry(source.name() + " gains until end of turn: " + aa.effectText());
			}

			@Override public void grantBreakWhenDealtDamage(ForwardTarget t) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null) return;
				mw.breakWhenDealtDamageSet.add(c);
				logEntry((t.isP1() ? "" : "[P2] ") + c.name()
						+ " gains \"When this Forward is dealt damage, break this Forward.\" until end of turn");
			}

			@Override public void shieldAllOwnForwardsCannotBeChosen(boolean bySummons, boolean byAbilities) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : fwds) {
					if (bySummons)   mw.cannotBeChosenBySummons.add(c);
					if (byAbilities) mw.cannotBeChosenByAbilities.add(c);
				}
				logEntry("Effect: all own Forwards cannot be chosen by opponent's" +
						(bySummons && byAbilities ? " Summons or abilities" : bySummons ? " Summons" : " abilities"));
			}

			@Override public void shieldAllOwnForwardsCannotBeChosenByAnyone(boolean bySummons, boolean byAbilities) {
				for (CardData c : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards) {
					if (bySummons)   mw.cannotBeChosenBySummonsAnyone.add(c);
					if (byAbilities) mw.cannotBeChosenByAbilitiesAnyone.add(c);
				}
				logEntry("Effect: all own Forwards cannot be chosen by" +
						(bySummons && byAbilities ? " Summons or abilities" : bySummons ? " Summons" : " abilities"));
			}

			@Override public void shieldAllOwnCharactersCannotBeChosen(boolean bySummons, boolean byAbilities) {
				List<CardData> chars = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
				for (CardData c : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (c != null) chars.add(c);
				chars.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
				for (CardData c : chars) {
					if (bySummons)   mw.cannotBeChosenBySummons.add(c);
					if (byAbilities) mw.cannotBeChosenByAbilities.add(c);
				}
				logEntry("Effect: all own Characters cannot be chosen by opponent's" +
						(bySummons && byAbilities ? " Summons or abilities" : bySummons ? " Summons" : " abilities"));
			}

			@Override public void shieldAllForwardsCannotBeChosenByExBurst() {
				mw.forwardsCannotBeChosenByExBurstThisTurn = true;
				logEntry("Effect: no Forward can be chosen by an EX Burst this turn");
			}

			@Override public void shieldOwnForwardsCannotBeChosenByExBurst() {
				mw.turn(isP1).forwardsCannotBeChosenByExBurstThisTurn = true;
				logEntry("Effect: your Forwards cannot be chosen by EX Bursts this turn");
			}

			@Override public void shieldCannotBeChosenByExBurst(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				mw.cannotBeChosenByExBurstThisTurn.add(card);
				logEntry("Effect: " + card.name() + " cannot be chosen by EX Bursts this turn");
			}

			@Override public void shieldCannotBeChosenUntilYourNextTurn(
					ForwardTarget t, boolean bySummons, boolean byAbilities) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				if (bySummons)   mw.cannotBeChosenBySummonsUntilNextTurn.add(card);
				if (byAbilities) mw.cannotBeChosenByAbilitiesUntilNextTurn.add(card);
				logEntry("Effect: " + card.name() + " cannot be chosen by your opponent's"
						+ (bySummons && byAbilities ? " Summons or abilities"
								: bySummons ? " Summons" : " abilities")
						+ " until the beginning of your next turn");
			}

			@Override public void boostUntilYourNextTurn(ForwardTarget t, int amount) {
				if (t == null || t.zone() != ForwardTarget.CardZone.FORWARD) return;
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null || amount <= 0) return;
				if (mw.oppForwardPowerBoostSuppressedFor(t.isP1()) || mw.oppForwardSelfBoostSuppressedFor(t.isP1())) {
					logEntry(card.name() + " — power boost suppressed (opponent's field ability)");
					return;
				}
				mw.powerBoostUntilNextTurn.merge(card, amount, Integer::sum);
				logEntry(card.name() + " gains +" + amount + " power until the end of the opponent's turn");
				if (t.isP1()) mw.refreshP1ForwardSlot(t.idx()); else mw.refreshP2ForwardSlot(t.idx());
			}

			@Override public void shieldNamedCardCannotBeChosen(String name, boolean bySummons, boolean byAbilities) {
				// A Backup shields itself too: 3-029R Edward's Escape.
				for (CardData c : mw.fieldCards(isP1)) {
					if (!CardFilters.meetsCardNameFilter(c, name)) continue;
					if (bySummons)   mw.cannotBeChosenBySummons.add(c);
					if (byAbilities) mw.cannotBeChosenByAbilities.add(c);
				}
			}

			@Override public void shieldNamedCardCannotBeChosenByAnySummon(String name) {
				for (CardData c : mw.fieldCards(isP1)) {
					if (CardFilters.meetsCardNameFilter(c, name)) mw.cannotBeChosenBySummonsAnyone.add(c);
				}
				logEntry("Effect: " + name + " cannot be chosen by any Summon this turn");
			}

			@Override public void shieldSelfCannotBeChosenByAnySummonOrAbility(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				mw.cannotBeChosenBySummonsAnyone.add(source);
				mw.cannotBeChosenByAbilitiesAnyone.add(source);
			}

			@Override public void shieldNamedCardCannotBeChosenByElement(String cardName, String element) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : fwds) {
					if (CardFilters.meetsCardNameFilter(c, cardName)) {
						mw.cannotBeChosenByElement.put(c, element);
						return;
					}
				}
				logEntry("shieldByElement: " + cardName + " not found on field");
			}

			@Override public void nullifyNamedCardDamageByElement(String cardName, String element) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : fwds) {
					if (CardFilters.meetsCardNameFilter(c, cardName)) {
						mw.nullifyElementDamageMap.put(c, element);
						return;
					}
				}
				logEntry("nullifyDamageByElement: " + cardName + " not found on field");
			}

			@Override public void nullifyNamedCardDamageByElementAbilityOnly(String cardName, String element) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : fwds) {
					if (CardFilters.meetsCardNameFilter(c, cardName)) {
						mw.nullifyElementDamageAbilityOnlyMap.put(c, element);
						return;
					}
				}
				logEntry("nullifyDamageByElementAbilityOnly: " + cardName + " not found on field");
			}


	// =========================================================================================
	// Element assignment and player prompts
	// =========================================================================================
			@Override public void setCardElement(String cardName, String element) {
				for (boolean p1s : new boolean[]{isP1, !isP1}) {
					List<CardData> fwds = p1s ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (CardData c : fwds) {
						if (CardFilters.meetsCardNameFilter(c, cardName)) {
							mw.elementOverrideMap.put(c, element);
							logEntry("[Field] " + cardName + " → element becomes " + element);
							return;
						}
					}
					CardData[] bkps = p1s ? mw.p1BackupCards : mw.p2BackupCards;
					for (CardData c : bkps) {
						if (c != null && CardFilters.meetsCardNameFilter(c, cardName)) {
							mw.elementOverrideMap.put(c, element);
							logEntry("[Field] " + cardName + " → element becomes " + element);
							return;
						}
					}
				}
				logEntry("[Field] setCardElement: " + cardName + " not found");
			}

			@Override public void setTargetElement(ForwardTarget t, String element) {
				CardData card = targetCard(t);
				if (card == null) {
					logEntry("[Field] setTargetElement: no card at " + t);
					return;
				}
				mw.elementOverrideMap.put(card, element);
				logEntry("[Field] " + card.name() + " → element becomes " + element);
				// The element is on the card face and gates who may block whom, so both boards
				// have to redraw — the same refresh setCardElement's callers do by hand.
				mw.refreshAllForwardSlots();
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) mw.refreshP2ForwardSlot(i);
			}

			@Override public void setSourceElementUntilEndOfTurn(CardData source, String element) {
				if (isMovedOwnCard(source)) return;
				if (source == null || element == null) return;
				mw.elementOverrideMap.put(source, element);
				logEntry(source.name() + " → element becomes " + element + " until the end of the turn");
				addEndOfTurnEffect(later -> {
					if (element.equals(mw.elementOverrideMap.get(source))) mw.elementOverrideMap.remove(source);
				});
			}

			@Override public String selectElement(String prompt) {
				return selectElement(prompt, Set.of());
			}

			@Override public String selectElement(String prompt, Set<String> excluded) {
				String best = elementToShieldFrom ? aiElementToShieldFrom(excluded)
						: elementHurtsForwards || elementOfOpposingForwards
						? aiElementAgainstForwards(excluded, !elementOfOpposingForwards)
						: elementSharedWith != null ? aiElementOfOwnForwards(excluded, elementSharedWith) : null;
				elementHurtsForwards = false;
				elementDamage = 0;
				elementOfOpposingForwards = false;
				elementToShieldFrom = false;
				elementSharedWith = null;
				return firstNamed(askToName("Waiting for your opponent to name an Element...",
						interactive -> {
							if (!interactive && best != null) {
								logEntry("[AI] selected Element: " + best);
								return NamedThing.of(NamedThing.Vocabulary.ELEMENT, best);
							}
							return NamedThing.of(NamedThing.Vocabulary.ELEMENT,
									NameSelectionDialogs.selectElement(mw.frame, prompt, excluded,
											interactive, mw::logEntry));
						}));
			}

			@Override public void adviseElementHurtsForwards() { elementHurtsForwards = true; }

			@Override public void adviseElementHurtsForwards(int damage) { elementHurtsForwards = true; elementDamage = damage; }

			@Override public void adviseElementOfOpposingForwards() { elementOfOpposingForwards = true; }

			@Override public void adviseElementToShieldFrom() { elementToShieldFrom = true; }

			/** The Element of the opponent's newest entry on the Stack, or what most of their Forwards have; {@code null} with neither. */
			private String aiElementToShieldFrom(Set<String> excluded) {
				List<StackEntry> stack = mw.gameState.getStack();
				for (int i = stack.size() - 1; i >= 0; i--) {
					StackEntry entry = stack.get(i);
					if (entry.isP1() == isP1) continue;
					for (String e : mw.effectiveElements(entry.source()))
						if (excluded.stream().noneMatch(e::equalsIgnoreCase)) return e;
				}
				return aiElementAgainstForwards(excluded, false);
			}

			@Override public void adviseElementOfOwnForwards(CardData source) { elementSharedWith = source; }

			/** The Element most of the CPU's Forwards other than {@code source} have, or {@code null} when it has none. */
			private String aiElementOfOwnForwards(Set<String> excluded, CardData source) {
				String best = null;
				int most = 0;
				for (String e : Elements.ALL) {
					if (excluded.stream().anyMatch(e::equalsIgnoreCase)) continue;
					int n = 0;
					for (CardData c : mw.playerForwardCards(isP1))
						if (c != source && mw.effectiveContainsElement(c, e)) n++;
					if (n > most) { best = e; most = n; }
				}
				return best;
			}

			/**
			 * The Element the most opposing Forwards have — net of the CPU's own when
			 * {@code sparingOwn} — or {@code null} when none comes out ahead. For damage, the one it breaks the most printed
			 * cost of (20-007L The Demon), where it breaks any.
			 */
			private String aiElementAgainstForwards(Set<String> excluded, boolean sparingOwn) {
				String best = null;
				int bestNet = 0;
				for (String e : elementDamage > 0 ? Elements.ALL : List.<String>of()) {
					if (excluded.stream().anyMatch(e::equalsIgnoreCase)) continue;
					int net = Stream.concat(forwardSlots(!isP1).stream(), forwardSlots(isP1).stream())
							.filter(t -> mw.effectiveContainsElement(cardAtTarget(t), e) && mw.damageResolver.breaksTaker(t, elementDamage))
							.mapToInt(t -> t.isP1() == isP1 ? -cardAtTarget(t).cost() : cardAtTarget(t).cost()).sum();
					if (net > bestNet) { best = e; bestNet = net; }
				}
				if (best != null) return best;
				for (String e : Elements.ALL) {
					if (excluded.stream().anyMatch(e::equalsIgnoreCase)) continue;
					int net = 0;
					for (CardData c : mw.playerForwardCards(!isP1)) if (mw.effectiveContainsElement(c, e)) net++;
					if (sparingOwn)
						for (CardData c : mw.playerForwardCards(isP1)) if (mw.effectiveContainsElement(c, e)) net--;
					if (net > bestNet) { best = e; bestNet = net; }
				}
				return best;
			}

			@Override public String selectOption(String prompt, String[] choices) {
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.OPTION)
						.prompting("Waiting for your opponent to choose...")
						.locally(() -> {
							// One button per option rather than a dropdown: these choice lists are
							// short (a pair of traits), and a button apiece is one click not three.
							int idx = mw.showEffectOptionDialog(prompt, "Choose", (Object[]) choices);
							return idx >= 0 && idx < choices.length ? List.of(idx) : List.of();
						})
						.byCpu(() -> List.of((int) (Math.random() * choices.length)))
						.legalWhen(a -> a.stream().allMatch(i -> i >= 0 && i < choices.length),
								"this ability offers " + choices.length + " options here"));
				return answer.isEmpty() ? null : choices[answer.get(0)];
			}

			/**
			 * Asks the seat this effect belongs to to name something, and returns what they named.
			 *
			 * <p>{@code ask} is handed the old {@code interactive} flag, but it no longer means
			 * "am I P1" — {@link MainWindow#decide} calls it with {@code true} to put the dialog in
			 * front of the local human and with {@code false} to run the AI's heuristic, and calls
			 * it not at all when a remote player is the one naming. That is the whole fix: the AI's
			 * random pick used to stand in for <em>every</em> seat that was not this one, so two
			 * clients resolving one ability named two different Jobs and neither ever found out.
			 */
			private List<NamedThing> askToName(String waitPrompt,
					Function<Boolean, List<NamedThing>> ask) {
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.NAMED)
						.prompting(waitPrompt)
						.locally(() -> NamedThing.toAnswer(ask.apply(true),  mw::logEntry))
						.byCpu(()   -> NamedThing.toAnswer(ask.apply(false), mw::logEntry))
						.legalWhen(a -> NamedThing.fromAnswer(a, mw::logEntry) != null,
								"they named something this client has never heard of"));
				List<NamedThing> named = NamedThing.fromAnswer(answer, mw::logEntry);
				return named == null ? List.of() : named;
			}

			/** The first thing named, or null — for the abilities that ask for exactly one. */
			private String firstNamed(List<NamedThing> named) {
				return named.isEmpty() ? null : named.get(0).value();
			}

			/**
			 * Takes {@code count} cards at random out of a pool of {@code poolSize}, and returns
			 * where each one was — rolled once, on the controller's client, and sent.
			 *
			 * <p>Each index is a position in the pool <em>as it stood for that pick</em>, so the
			 * caller must remove them in the order given: the pool is one smaller each time.
			 *
			 * <p>An empty list means either an empty pool or a roll this client rejected, and both
			 * come to the same thing — nothing is taken. Falling back to a local roll would be the
			 * one response guaranteed to desync, which is what this replaced.
			 */
			private List<Integer> randomPicks(int count, int poolSize, String what) {
				int rolls = Math.min(count, poolSize);
				if (rolls <= 0) return List.of();
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.RANDOM)
						.prompting("Waiting for your opponent to determine " + what + "...")
						// Nobody is asked anything: whichever client holds the controller's seat
						// rolls, and the other applies what it is told.
						.locally(() -> RandomPicks.roll(rolls, poolSize))
						.byCpu(()   -> RandomPicks.roll(rolls, poolSize))
						.legalWhen(a -> a.size() == rolls && RandomPicks.fitPool(a, poolSize),
								"there are " + poolSize + " card(s) to pick from here"));
				return answer.size() == rolls ? answer : List.of();
			}

			@Override public void shieldJobForwardsCannotBeChosen(String job, String excludeName,
					boolean bySummons, boolean byAbilities) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : fwds) {
					if (!mw.meetsJobFilterEffective(c, job)) continue;
					if (excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName)) continue;
					if (bySummons)   mw.cannotBeChosenBySummons.add(c);
					if (byAbilities) mw.cannotBeChosenByAbilities.add(c);
				}
			}


	// =========================================================================================
	// Control changes
	// =========================================================================================
			@Override public void gainControlOfForward(ForwardTarget t, String condition, boolean activate) {
				// Only a Forward the other player controls can be taken.
				if (t == null || t.isP1() == isP1 || t.zone() != ForwardTarget.CardZone.FORWARD) return;
				mw.stealForwardControl(isP1, t.idx(), condition, activate);
			}

			@Override public void giveSourceControlToOpponent(CardData source) {
				if (isMovedOwnCard(source)) return;
				mw.giveControlToOpponent(source);
			}

			/** Current effective Forward power of the Character at {@code t}, whichever row it stands in. */
			private int fieldPowerAt(ForwardTarget t) {
				return mw.fieldForwardPower(t.isP1(), t.zone(), t.idx());
			}

			/** {@link MainWindow#fieldForwardBreakableBy} for a whole target. */
			private boolean wouldBreakUnderDamage(ForwardTarget t, int damage) {
				return mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), damage);
			}

			/** {@link #wouldBreakUnderDamage} of the effect resolving, whose card may break whatever it damages. */
			private boolean wouldBreakUnderEffectDamage(ForwardTarget t, int damage) {
				return wouldBreakUnderDamage(t, damage)
						|| damage > 0 && mw.damageResolver.resolvingDamageBreaks() && !cannotBreak(t);
			}

			/**
			 * The targets in {@code pool} for the AI to aim {@link #aiDamageTargetHint} damage at, best
			 * first, or none where it would break nothing of the opponent's. Judged on the card that
			 * takes each one's damage ({@link DamageResolver#takerOf}; Daisy 18-060H): the biggest it
			 * breaks first — same cost, strictly more removed — and each such card once before any is
			 * hit twice. Where no one hit breaks anything, the hits of a choice of several that break
			 * a card between them. Equal ones are left in random order. A Summon's damage counts what
			 * the AI can add to it once it is on the Stack ({@link MainWindow#aiSummonDamageBoost}).
			 */
			private List<ForwardTarget> aiDamageAims(List<ForwardTarget> pool, int maxCount) {
				int damage = aiDamageTargetHint + mw.aiSummonDamageBoost;
				List<ForwardTarget> shuffled = new ArrayList<>(pool);
				java.util.Collections.shuffle(shuffled);
				Set<ForwardTarget> alreadyHit = new HashSet<>();
				if (tieredDamageLabel > 0) excludedTargets.forEach(t -> alreadyHit.add(mw.damageResolver.takerOf(t)));
				Map<ForwardTarget, List<ForwardTarget>> byTaker = new LinkedHashMap<>();
				for (ForwardTarget t : shuffled) {
					ForwardTarget on = mw.damageResolver.takerOf(t);
					// Not one the damage already on it dooms: mid-resolution it is still on the field,
					// and a second hit on it (18-033R Yuna's replay) is a hit wasted.
					if (on.isP1() == isP1 || alreadyHit.contains(on) || wouldBreakUnderDamage(on, 0)) continue;
					byTaker.computeIfAbsent(on, k -> new ArrayList<>()).add(t);
				}
				List<ForwardTarget> takers = new ArrayList<>(byTaker.keySet());
				takers.sort(Comparator.comparingInt(this::fieldPowerAt).reversed());
				for (ForwardTarget on : takers)
					byTaker.get(on).sort(Comparator.comparing((ForwardTarget t) -> !t.equals(on)));   // itself, when it can be chosen
				List<ForwardTarget> first = new ArrayList<>(), again = new ArrayList<>();
				for (ForwardTarget on : takers) {
					if (!wouldBreakUnderEffectDamage(on, damage)) continue;
					List<ForwardTarget> ways = byTaker.get(on);
					first.add(ways.get(0));
					again.addAll(ways.subList(1, ways.size()));
				}
				first.addAll(again);
				if (!first.isEmpty()) return first;
				for (ForwardTarget on : takers) {
					List<ForwardTarget> ways = byTaker.get(on);
					int hits = Math.min(maxCount, ways.size());
					if (hits > 1 && wouldBreakUnderDamage(on, hits * damage)) return ways.subList(0, hits);
				}
				return List.of();
			}

			/**
			 * Every target a {@link #selectCharacters} call with these filters could offer: the
			 * whole of that method bar the prompt that picks from the list.
			 *
			 * <p>Split out so a cast-legality check can ask what a Summon would be able to choose
			 * without asking anybody to choose it. The rule that needs the answer — a Summon whose
			 * text opens with a mandatory choice cannot be cast while nothing answers it — has to
			 * agree with what the prompt would really offer, and one method building the list is
			 * what makes that agreement structural rather than a second reading of the card text
			 * that can drift from this one.
			 */
			List<ForwardTarget> eligibleCharacters(
					int maxCount, boolean upTo, boolean opponentOnly,
					boolean selfOnly, String condition, String element,
					int costVal, String costCmp, int powerVal, String powerCmp,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters,
					String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean inclSummons,
					String excludeElement, boolean withoutMulticard) {
				List<ForwardTarget> eligible = new ArrayList<>();
				// Build the "cannot be chosen" sets — checked in all four targeting quadrants.
				// They come in two scopes, and the card text is what decides which:
				//   *ImmuneAnyone — "cannot be chosen by Summons" with no qualifier. Blocks whoever
				//       is choosing, the card's own controller included.
				//   *ImmuneFromOpp — "cannot be chosen by YOUR OPPONENT'S Summons or abilities".
				//       Blocks only effects controlled by the target's opponent; its controller may
				//       still choose it, which is the whole point of e.g. buffing your own shielded
				//       Forward with your own ability.
				// Sources: turn-scoped shields (action abilities), standalone field abilities,
				// conditional IfControlBoost grants, and element-based immunity.
				CardData resCard = mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
				List<String> resElems = (resCard != null) ? mw.effectiveElements(resCard) : List.of();
				final Set<CardData> summonImmuneAnyone;
				final Set<CardData> abilityImmuneAnyone;
				final Set<CardData> summonImmuneFromOpp;
				final Set<CardData> abilityImmuneFromOpp;
				{
					// Identity sets, as the ones they copy are: a shield on one of two copies of a card
					// must not shield the other (see MainWindow.cardIdentitySet).
					Set<CardData> sumTmp = MainWindow.cardIdentitySet(mw.cannotBeChosenBySummonsAnyone);
					// Balthier 2-065L's turn-scoped shield is the one that names no player, so it
					// seeds the symmetric ability set rather than the opponent-scoped one below.
					Set<CardData> ablTmp = MainWindow.cardIdentitySet(mw.cannotBeChosenByAbilitiesAnyone);
					// The turn-scoped shields are all printed "by your opponent's ...", so they seed
					// the opponent-scoped sets rather than the symmetric ones.
					Set<CardData> sumOpp = MainWindow.cardIdentitySet(mw.cannotBeChosenBySummons);
					Set<CardData> ablOpp = MainWindow.cardIdentitySet(mw.cannotBeChosenByAbilities);
					// Their outlasts-the-turn twins: 23-100L Young Excenmille's self-shield, and
					// the one 15-125R Lunafreya hands a Forward for as long as she is on the field.
					// Also printed "by your opponent's ...", so they seed the same opponent-scoped
					// sets. Read here as well as in MainWindow.isProtectedFromChoice, which is the
					// per-card form of these sets and has to agree with them: an immunity honoured
					// against a redirect but not when the target is first chosen is a card that is
					// only protected from the second effect pointed at it.
					sumOpp.addAll(mw.permanentCannotBeChosenBySummons);
					ablOpp.addAll(mw.permanentCannotBeChosenByAbilities);
					// Adel (VIII) 27-074H's cost-capped form, which only an ability of a cheap enough
					// Character is barred by — so it is read against this resolution's source.
					if (!mw.currentResolutionIsSummon)
						for (Map.Entry<CardData, Integer> e : mw.permanentCannotBeChosenByCheapCharacterAbilities.entrySet())
							if (mw.isCharacterAbilityOfCostAtMost(resCard, e.getValue())) ablOpp.add(e.getKey());
					// Rubicante-style: "cannot be chosen by [element] Summons/abilities this turn"
					for (java.util.Map.Entry<CardData, String> e : mw.cannotBeChosenByElement.entrySet()) {
						if (resElems.contains(e.getValue())) { sumTmp.add(e.getKey()); ablTmp.add(e.getKey()); }
					}
					for (boolean p1side : new boolean[]{true, false}) {
						List<CardData> zone = new ArrayList<>(p1side ? mw.p1ForwardCards : mw.p2ForwardCards);
						for (CardData b : p1side ? mw.p1BackupCards : mw.p2BackupCards) if (b != null) zone.add(b);
						zone.addAll(p1side ? mw.p1MonsterCards : mw.p2MonsterCards);
						for (CardData c : zone) {
							if (ActionResolver.hasCannotBeChosenByAnySummonFieldAbility(c, mw.damageReceivedBy(p1side))) sumTmp.add(c);
							// PR-150 The Scions of the Seventh Dawn, printed with no player named.
							// Seeds the symmetric sets, so its own controller cannot choose it either.
							if (ActionResolver.hasCannotBeChosenByAnyFieldAbility(c, true,  mw.damageReceivedBy(p1side))) sumTmp.add(c);
							if (ActionResolver.hasCannotBeChosenByAnyFieldAbility(c, false, mw.damageReceivedBy(p1side))) ablTmp.add(c);
							// The opponent-scoped printing (Terra 1-046H, Seiryu 16-049R). Seeds the
							// opponent-scoped sets, so the card's own controller can still choose it.
							if (ActionResolver.hasCannotBeChosenByOppFieldAbility(c, true,  mw.damageReceivedBy(p1side))) sumOpp.add(c);
							if (ActionResolver.hasCannotBeChosenByOppFieldAbility(c, false, mw.damageReceivedBy(p1side))) ablOpp.add(c);
							// Its quoted twin, behind a gate (Oschon 26-047H's power, Weiss 18-019R's damage).
							if (mw.grantedSelfCannotBeChosenByOpp(c, p1side, true))  sumOpp.add(c);
							if (mw.grantedSelfCannotBeChosenByOpp(c, p1side, false)) ablOpp.add(c);
							// Jack Garland 27-111L: only an ability of a Character with the Job he named.
							if (mw.shieldedFromNamedJobAbility(c, resCard, mw.currentResolutionIsSummon)) ablOpp.add(c);
							// Royal Ripeness 5-007H: printed immunity to one named Element, both
							// halves of it — its Summons and its abilities alike.
							String pe = ActionResolver.cannotBeChosenByElementFieldAbility(c);
							if (pe != null && resElems.contains(pe)) { sumTmp.add(c); ablTmp.add(c); }
							if (mw.shieldedFromOwnElements(c, resElems, false)) { sumTmp.add(c); ablTmp.add(c); }
							if (mw.shieldedFromOwnElements(c, resElems, true))  { sumOpp.add(c); ablOpp.add(c); }
							// 30-083H Ravana's printed self form of the EX Burst shield below: both sets,
							// for the reason Wol's gives, and only while an EX Burst resolves.
							if (exBurst && !mw.lostAbilitiesCards.contains(c)
									&& ActionResolver.hasCannotBeChosenByExBurstsFieldAbility(c)) {
								sumTmp.add(c);
								ablTmp.add(c);
							}
							// Ability-only by construction: the source test rejects a Summon outright,
							// so this seeds the ability set alone.
							if (ActionResolver.hasCannotBeChosenByMultiElementForwardAbility(c)
									&& mw.isMultiElementForwardAbilitySource(resCard, mw.currentResolutionIsSummon))
								ablTmp.add(c);
							if (mw.icbGrantsImmunity(c, p1side, true,  false, resCard)) sumTmp.add(c);
							if (mw.icbGrantsImmunity(c, p1side, false, false, resCard)) ablTmp.add(c);
							if (mw.icbGrantsImmunity(c, p1side, true,  true,  resCard)) sumOpp.add(c);
							if (mw.icbGrantsImmunity(c, p1side, false, true,  resCard)) ablOpp.add(c);
						}
					}
					// 5-075L Wol: for the rest of the turn no Forward can be chosen by an EX Burst.
					// Seeded into both symmetric sets because an EX Burst resolves as its card does
					// — a Summon's through the Summon set, a Character's through the ability one —
					// and Wol's sentence names both. Read off the resolution's own exBurst flag, so
					// an ordinary cast of either passes through untouched.
					if (mw.forwardsCannotBeChosenByExBurstThisTurn && exBurst) {
						sumTmp.addAll(mw.p1ForwardCards);
						sumTmp.addAll(mw.p2ForwardCards);
						ablTmp.addAll(mw.p1ForwardCards);
						ablTmp.addAll(mw.p2ForwardCards);
					}
					// 21-048L Princess Sarah's one-Forward form of the same shield, and 21-061H
					// Ursula's one-side form.
					if (exBurst) {
						sumTmp.addAll(mw.cannotBeChosenByExBurstThisTurn);
						ablTmp.addAll(mw.cannotBeChosenByExBurstThisTurn);
						if (mw.p1Turn.forwardsCannotBeChosenByExBurstThisTurn) {
							sumTmp.addAll(mw.p1ForwardCards);
							ablTmp.addAll(mw.p1ForwardCards);
						}
						if (mw.p2Turn.forwardsCannotBeChosenByExBurstThisTurn) {
							sumTmp.addAll(mw.p2ForwardCards);
							ablTmp.addAll(mw.p2ForwardCards);
						}
					}
					summonImmuneAnyone   = sumTmp;
					abilityImmuneAnyone  = ablTmp;
					summonImmuneFromOpp  = sumOpp;
					abilityImmuneFromOpp = ablOpp;
				}
				// Two sets for this resolution, one per side of the field relative to the effect's
				// controller. Each targeting quadrant iterates a known side, so it consults exactly
				// one of them and needs no further scope test.
				//
				// Both are empty for a select: every one of these immunities is printed "cannot be
				// chosen", and a select is not a choose. See selectionIsSelectNotChoose.
				final Set<CardData> immuneOwn = selectionIsSelectNotChoose ? Set.of()
						: mw.currentResolutionIsSummon ? summonImmuneAnyone : abilityImmuneAnyone;
				final Set<CardData> immuneOpp = MainWindow.cardIdentitySet(immuneOwn);
				if (!selectionIsSelectNotChoose)
					immuneOpp.addAll(mw.currentResolutionIsSummon ? summonImmuneFromOpp : abilityImmuneFromOpp);
				// "own" = cards belonging to effect controller; "opp" = other player's cards.
				// isP1 captures the controller's perspective, so the two blocks below must
				// flip which physical side they iterate when isP1 is false (P2 controls).
				if (!opponentOnly) {
					if (isP1) {
						if (inclForwards || inclMonsters) for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
							CardData card = p1Forward(i);
							if (!inclForwards && !card.alsoCountsAsMonster()) continue;
							if (immuneOwn.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(true, ForwardTarget.CardZone.FORWARD, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p1ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition) && !mw.isFormingParty(true, i)) continue;
							if (isTraitCondition(condition) && !mw.effectiveP1HasTrait(i, parseTraitFromCondition(condition))) continue;
							if (isBlockingTargetFilter(condition)
									? mw.meetsBlockingTargetFilter(true, i, condition)
									: isEnteredThisTurnCondition(condition)
									? mw.p1ForwardPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p1ForwardStates.get(i), mw.p1ForwardDamage.get(i),
											mw.isForwardAttacking(true, i), mw.isForwardBlocking(true, i), condition))
								eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
						}
						if (inclBackups || inclForwards) for (int i = 0; i < mw.p1BackupCards.length; i++) {
							if (isBlockingTargetFilter(condition)) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (mw.p1BackupCards[i] == null) continue;
							if (!inclBackups && !mw.isP1BackupTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)) continue;
							if (immuneOwn.contains(mw.p1BackupCards[i])) continue;
							if (element != null && !mw.effectiveContainsElement(mw.p1BackupCards[i], element)) continue;
							if (!meetsCostConstraint(mw.p1BackupCards[i].cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(true, ForwardTarget.CardZone.BACKUP, i, mw.p1BackupCards[i]), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(mw.p1BackupCards[i], jobFilter, cardNameFilter, mw.p1ForwardCards)) continue;
							if (!meetsCategoryFilter(mw.p1BackupCards[i], categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(mw.p1BackupCards[i], excludeName)) continue;
							if (withoutMulticard && mw.p1BackupCards[i].multicard()) continue;
							if (isLimitBreakCondition(condition) && !mw.p1BackupCards[i].isLb()) continue;
							if (meetsTargetCondition(mw.p1BackupStates[i], 0, false, false, condition))
								eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.BACKUP));
						}
						if (inclMonsters || inclForwards) for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
							if (!inclMonsters && !mw.isP1MonsterTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)
									&& !mw.isP1MonsterTemporarilyForward(i)) continue;
							CardData card = mw.p1MonsterCards.get(i);
							if (immuneOwn.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(true, ForwardTarget.CardZone.MONSTER, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p1ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (isEnteredThisTurnCondition(condition)
									? mw.p1MonsterPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p1MonsterStates.get(i), 0, false, false, condition))
								eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER));
						}
					} else {
						if (inclForwards || inclMonsters) for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
							CardData card = mw.p2ForwardCards.get(i);
							if (!inclForwards && !card.alsoCountsAsMonster()) continue;
							if (immuneOwn.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(false, ForwardTarget.CardZone.FORWARD, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p2ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition) && !mw.isFormingParty(false, i)) continue;
							if (isTraitCondition(condition) && !mw.effectiveP2HasTrait(i, parseTraitFromCondition(condition))) continue;
							if (isBlockingTargetFilter(condition)
									? mw.meetsBlockingTargetFilter(false, i, condition)
									: isEnteredThisTurnCondition(condition)
									? mw.p2ForwardPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p2ForwardStates.get(i), mw.p2ForwardDamage.get(i),
											mw.isForwardAttacking(false, i), mw.isForwardBlocking(false, i), condition))
								eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
						}
						if (inclBackups || inclForwards) for (int i = 0; i < mw.p2BackupCards.length; i++) {
							if (isBlockingTargetFilter(condition)) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (mw.p2BackupCards[i] == null) continue;
							if (!inclBackups && !mw.isP2BackupTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)) continue;
							if (immuneOwn.contains(mw.p2BackupCards[i])) continue;
							if (element != null && !mw.effectiveContainsElement(mw.p2BackupCards[i], element)) continue;
							if (!meetsCostConstraint(mw.p2BackupCards[i].cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(false, ForwardTarget.CardZone.BACKUP, i, mw.p2BackupCards[i]), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(mw.p2BackupCards[i], jobFilter, cardNameFilter, mw.p2ForwardCards)) continue;
							if (!meetsCategoryFilter(mw.p2BackupCards[i], categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(mw.p2BackupCards[i], excludeName)) continue;
							if (withoutMulticard && mw.p2BackupCards[i].multicard()) continue;
							if (isLimitBreakCondition(condition) && !mw.p2BackupCards[i].isLb()) continue;
							if (meetsTargetCondition(mw.p2BackupStates[i], 0, false, false, condition))
								eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP));
						}
						if (inclMonsters || inclForwards) for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
							if (!inclMonsters && !mw.isP2MonsterTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)
									&& !mw.isP2MonsterTemporarilyForward(i)) continue;
							CardData card = mw.p2MonsterCards.get(i);
							if (immuneOwn.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(false, ForwardTarget.CardZone.MONSTER, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p2ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (isEnteredThisTurnCondition(condition)
									? mw.p2MonsterPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p2MonsterStates.get(i), 0, false, false, condition))
								eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER));
						}
					}
				}
				if (!selfOnly) {
					if (isP1) {
						if (inclForwards || inclMonsters) for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
							CardData card = mw.p2ForwardCards.get(i);
							if (!inclForwards && !card.alsoCountsAsMonster()) continue;
							if (immuneOpp.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(false, ForwardTarget.CardZone.FORWARD, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p2ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition) && !mw.isFormingParty(false, i)) continue;
							if (isTraitCondition(condition) && !mw.effectiveP2HasTrait(i, parseTraitFromCondition(condition))) continue;
							if (isBlockingTargetFilter(condition)
									? mw.meetsBlockingTargetFilter(false, i, condition)
									: isEnteredThisTurnCondition(condition)
									? mw.p2ForwardPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p2ForwardStates.get(i), mw.p2ForwardDamage.get(i),
											mw.isForwardAttacking(false, i), mw.isForwardBlocking(false, i), condition))
								eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
						}
						if (inclBackups || inclForwards) for (int i = 0; i < mw.p2BackupCards.length; i++) {
							if (isBlockingTargetFilter(condition)) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (mw.p2BackupCards[i] == null) continue;
							if (!inclBackups && !mw.isP2BackupTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)) continue;
							if (immuneOpp.contains(mw.p2BackupCards[i])) continue;
							if (element != null && !mw.effectiveContainsElement(mw.p2BackupCards[i], element)) continue;
							if (!meetsCostConstraint(mw.p2BackupCards[i].cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(false, ForwardTarget.CardZone.BACKUP, i, mw.p2BackupCards[i]), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(mw.p2BackupCards[i], jobFilter, cardNameFilter, mw.p2ForwardCards)) continue;
							if (!meetsCategoryFilter(mw.p2BackupCards[i], categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(mw.p2BackupCards[i], excludeName)) continue;
							if (withoutMulticard && mw.p2BackupCards[i].multicard()) continue;
							if (isLimitBreakCondition(condition) && !mw.p2BackupCards[i].isLb()) continue;
							if (meetsTargetCondition(mw.p2BackupStates[i], 0, false, false, condition))
								eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP));
						}
						if (inclMonsters || inclForwards) for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
							if (!inclMonsters && !mw.isP2MonsterTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)
									&& !mw.isP2MonsterTemporarilyForward(i)) continue;
							CardData card = mw.p2MonsterCards.get(i);
							if (immuneOpp.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(false, ForwardTarget.CardZone.MONSTER, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p2ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (isEnteredThisTurnCondition(condition)
									? mw.p2MonsterPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p2MonsterStates.get(i), 0, false, false, condition))
								eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER));
						}
					} else {
						// P2 is targeting P1's cards — check "cannot be chosen" protection
						if (inclForwards || inclMonsters) for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
							CardData card = p1Forward(i);
							if (!inclForwards && !card.alsoCountsAsMonster()) continue;
							if (immuneOpp.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(true, ForwardTarget.CardZone.FORWARD, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, mw.p1ForwardCards)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition) && !mw.isFormingParty(true, i)) continue;
							if (isTraitCondition(condition) && !mw.effectiveP1HasTrait(i, parseTraitFromCondition(condition))) continue;
							if (isBlockingTargetFilter(condition)
									? mw.meetsBlockingTargetFilter(true, i, condition)
									: isEnteredThisTurnCondition(condition)
									? mw.p1ForwardPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p1ForwardStates.get(i), mw.p1ForwardDamage.get(i),
											mw.isForwardAttacking(true, i), mw.isForwardBlocking(true, i), condition))
								eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
						}
						if (inclBackups || inclForwards) for (int i = 0; i < mw.p1BackupCards.length; i++) {
							if (isBlockingTargetFilter(condition)) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (mw.p1BackupCards[i] == null) continue;
							if (!inclBackups && !mw.isP1BackupTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)) continue;
							if (immuneOpp.contains(mw.p1BackupCards[i])) continue;
							if (element != null && !mw.effectiveContainsElement(mw.p1BackupCards[i], element)) continue;
							if (!meetsCostConstraint(mw.p1BackupCards[i].cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(true, ForwardTarget.CardZone.BACKUP, i, mw.p1BackupCards[i]), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(mw.p1BackupCards[i], jobFilter, cardNameFilter, mw.p1ForwardCards)) continue;
							if (!meetsCategoryFilter(mw.p1BackupCards[i], categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(mw.p1BackupCards[i], excludeName)) continue;
							if (withoutMulticard && mw.p1BackupCards[i].multicard()) continue;
							if (isLimitBreakCondition(condition) && !mw.p1BackupCards[i].isLb()) continue;
							if (meetsTargetCondition(mw.p1BackupStates[i], 0, false, false, condition))
								eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.BACKUP));
						}
						if (inclMonsters || inclForwards) for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
							if (!inclMonsters && !mw.isP1MonsterTemporarilyForward(i)) continue;
							if (isMonsterAlsoForwardCondition(condition)
									&& !mw.isP1MonsterTemporarilyForward(i)) continue;
							CardData card = mw.p1MonsterCards.get(i);
							if (immuneOpp.contains(card)) continue;
							if (element != null && !mw.effectiveContainsElement(card, element)) continue;
							if (!meetsElementExclusion(card, excludeElement)) continue;
							if (!meetsCostConstraint(card.cost(), costVal, costCmp)) continue;
							if (!meetsPowerConstraint(filterPower(true, ForwardTarget.CardZone.MONSTER, i, card), powerVal, powerCmp)) continue;
							if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, null)) continue;
							if (!meetsCategoryFilter(card, categoryFilter)) continue;
							if (mw.excludedByOtherThanClause(card, excludeName)) continue;
							if (withoutMulticard && card.multicard()) continue;
							if (isLimitBreakCondition(condition) && !card.isLb()) continue;
							if (isFormingPartyCondition(condition)) continue;
							if (isEnteredThisTurnCondition(condition)
									? mw.p1MonsterPlayedOnTurn.get(i) == mw.gameState.getTurnNumber()
									: meetsTargetCondition(mw.p1MonsterStates.get(i), 0, false, false, condition))
								eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER));
						}
					}
				}
				// "Summons and abilities of your opponent must choose X if possible." — a taunt only
				// binds the player across the field from it, so only the effect controller's
				// opponent's cards are considered. Narrowing the eligible set is what enforces it:
				// every pick the selection can still make is then a compelled one.
				//
				// Only applied while the whole selection has to come from the taunting cards. An
				// effect choosing more cards than there are taunts must include them and is then
				// free with the surplus, which the select dialog has no way to express — such a
				// selection is left unrestricted rather than over-constrained.
				//
				// The redirect path re-chooses an entry's target without coming back through here,
				// so it narrows its own candidate pool — see MainWindow.narrowToCompelledTargets.
				if (!eligible.isEmpty()) {
					List<ForwardTarget> compelled = eligible.stream()
							.filter(t -> t.isP1() != isP1)
							.filter(t -> mw.mustBeChosenByOpponent(cardAtTarget(t), mw.currentResolutionIsSummon))
							.toList();
					if (!compelled.isEmpty() && maxCount <= compelled.size()) eligible.retainAll(compelled);
				}
				// Picks a tiered selection has already made. Removed last, after every other filter
				// and after the taunt narrowing above, so a Forward that is out of the running for
				// any other reason stays out for the reason that actually applies.
				if (!excludedTargets.isEmpty()) eligible.removeAll(excludedTargets);
				return eligible;
			}

			/** {@link #eligibleCharacters} for the filters a {@link TargetSpec} carries. */
			List<ForwardTarget> eligibleCharacters(TargetSpec spec) {
				return eligibleCharacters(spec.maxCount(), spec.upTo(), spec.opponentOnly(), spec.selfOnly(),
						spec.condition(), spec.element(), spec.costVal(), spec.costCmp(), spec.powerVal(),
						spec.powerCmp(), spec.inclForwards(), spec.inclBackups(), spec.inclMonsters(),
						spec.jobFilter(), spec.cardNameFilter(), spec.categoryFilter(), spec.excludeName(),
						spec.inclSummons(), spec.excludeElement(), spec.withoutMulticard());
			}

			@Override
			public List<ForwardTarget> selectCharacters(
					int maxCount, boolean upTo, boolean opponentOnly,
					boolean selfOnly, String condition, String element,
					int costVal, String costCmp, int powerVal, String powerCmp,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters,
					String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean inclSummons,
					String excludeElement, boolean withoutMulticard) {
				List<ForwardTarget> settled = settledChoice("selectCharacters");
				if (settled != null) return settled;
				List<ForwardTarget> eligible = eligibleCharacters(
						maxCount, upTo, opponentOnly, selfOnly, condition, element,
						costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
						jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
						excludeElement, withoutMulticard);
				// "Choose 2" with one to choose from is no legal choice, on the field as in the Break
				// Zone — see MainWindow.requiredChoiceCount. "Up to N" takes what there is.
				if (!upTo && maxCount > 1 && maxCount != Integer.MAX_VALUE
						&& !eligible.isEmpty() && eligible.size() < maxCount) {
					logEntry("Only " + eligible.size() + " to choose from, " + maxCount + " required — no legal choice");
					return new ArrayList<>();
				}
				String costLabel  = formatCostFilterLabel(costVal, costCmp);
				String powerLabel = powerVal >= 0 ? " of power " + powerVal + (powerCmp != null ? " or " + powerCmp : "") : "";
				String targetNoun = inclForwards && !inclBackups && !inclMonsters ? "Forward"
						: inclBackups && !inclForwards && !inclMonsters ? "Backup"
						: inclMonsters && !inclForwards && !inclBackups ? "Monster"
						: "Character";
				String preCondLabel  = (condition == null || isTraitCondition(condition)) ? ""
						: " " + condition;
				String postCondLabel = !isTraitCondition(condition) ? ""
						: " with " + condition.substring("trait:".length()).charAt(0)
						  + condition.substring("trait:".length()).substring(1).toLowerCase(java.util.Locale.ROOT).replace("_", " ");
				String strUpto = upTo && maxCount == Integer.MAX_VALUE ? "any number of"
						: upTo ? "up to " + maxCount
						: String.valueOf(maxCount);
				String title = "Choose " + strUpto
						+ preCondLabel
						+ (element != null ? " " + element : "")
						+ " " + targetNoun + (maxCount != 1 ? "s" : "") + postCondLabel + costLabel + powerLabel
						+ (totalCostBudget >= 0 ? " with a total cost of " + totalCostBudget + " or less" : "")
						+ (tieredDamageLabel > 0 ? " to deal " + tieredDamageLabel + " damage" : "")
						+ (opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "");
				// One question, three ways of answering it: the controller's own client asks them
				// in a dialog and transmits the answer, a remote controller's client waits for it,
				// and the AI computes one. Routed through MainWindow.decide so the remote seat is
				// no longer answered by the heuristic below — which picks at random among equally
				// good targets, and so broke a different Forward on each client.
				Supplier<List<ForwardTarget>> cpuPick =
						() -> aiSelectCharacters(eligible, maxCount, upTo, opponentOnly, selfOnly);
				return fireChosenByOpponentTriggers(mw.selectChosenTargets(isP1, eligible, maxCount,
						title, "Waiting for your opponent to choose targets...",
						() -> totalCostBudget >= 0
								? mw.showForwardSelectWithinTotalCostDialog(eligible, totalCostBudget, title)
								: mw.showForwardSelectDialog(eligible, maxCount, upTo, title),
						cpuPick));
			}

			/**
			 * The AI's answer to a target selection: which of {@code eligible} it would point the
			 * effect at. Lifted out of {@link #selectCharacters} unchanged when that method learned
			 * to route its question by seat — it is now one of three answers rather than the branch
			 * every non-local seat fell into.
			 */
			/**
			 * The AI's picks among its own cards, by what the effect does to them ({@link #aiOwnPick}).
			 * An "up to" choice that spends or returns its picks is answered with none — the AI
			 * gives nothing up it does not have to — save that a return still pulls back a card the
			 * opponent's Stack entry is aimed at.
			 */
			private List<ForwardTarget> aiOwnPicks(List<ForwardTarget> all, int maxCount, boolean upTo) {
				List<ForwardTarget> others = aiActsOnToo == null ? all : all.stream().filter(t -> cardAtTarget(t) != aiActsOnToo).toList();
				List<ForwardTarget> pool = others.size() < Math.min(maxCount, all.size()) ? all : others;
				// A combat trick or a readying is aimed at one Forward (MainWindow.aiAimedTarget): a
				// buff, a shield or an activation goes there when it is among the picks it may make, and
				// the aim is spent.
				if ((aiOwnPick == AiOwnPick.BUFF || aiOwnPick == AiOwnPick.HASTE || aiOwnPick == AiOwnPick.SHIELD
						|| aiOwnPick == AiOwnPick.ACTIVATE || mw.aiAimedTarget == mw.aiAimedSecond) && mw.aiAimedTarget != null) {
					for (ForwardTarget t : pool)
						if (cardAtTarget(t) == mw.aiAimedTarget) {
							mw.aiAimTaken();
							if (aiOwnPick != AiOwnPick.ACTIVATE || maxCount == 1) return List.of(t);
							// "Activate them." wakes others beside it, the dull ones.
							List<ForwardTarget> dull = pool.stream()
									.filter(o -> !o.equals(t) && mw.fieldSlotStateAt(o) == CardState.DULL).toList();
							return Stream.concat(Stream.of(t), mw.aiBestOwnBuffTargets(dull, maxCount - 1, true).stream()).toList();
						}
				}
				return switch (aiOwnPick) {
					case SPEND    -> upTo ? List.of() : mw.aiCheapestOwnTargets(pool, maxCount, aiOwnPickSource);
					case DULL     -> mw.aiDullsFirst(pool, maxCount, aiOwnPickSource);
					case BLINK    -> mw.aiBestOwnBlinkTargets(pool, maxCount, aiOwnPickSource);
					case BOUNCE   -> {
						if (!upTo) yield mw.aiOwnBounceTargets(pool, maxCount, aiOwnPickSource);
						Set<CardData> threatened = mw.threatenedOnStack(isP1);
						yield pool.stream().filter(t -> threatened.contains(cardAtTarget(t)))
								.limit(maxCount).toList();
					}
					case SHIELD   -> mw.aiBestOwnShieldTargets(pool, maxCount);
					case ACTIVATE -> mw.aiBestOwnBuffTargets(pool, maxCount, true);
					case BUFF     -> mw.aiBestOwnBuffTargets(pool, maxCount, false);
					case HASTE    -> mw.aiBestOwnHasteTargets(pool, maxCount);
					case SPECIAL  -> {
						List<ForwardTarget> able = pool.stream().filter(t -> cardAtTarget(t).actionAbilities()
								.stream().anyMatch(ActionAbility::isSpecial)).toList();
						yield mw.aiBestOwnBuffTargets(able.isEmpty() ? pool : able, maxCount, false);
					}
					case NONE     -> List.copyOf(pool.subList(0, Math.min(maxCount, pool.size())));
				};
			}

			/** How many Counters, of every type, the card at {@code t} carries. */
			private int countersAt(ForwardTarget t) {
				return mw.gameState.getCountersMap(cardAtTarget(t)).values().stream().mapToInt(Integer::intValue).sum();
			}

			/**
			 * The AI's picks for a choice of {@code maxCount} of {@code eligible}. An exact count is met as long
			 * as there are the cards for it, on either side of the board: "Choose 2 Forwards. Break them."
			 * (13-009H Selphie) against one Forward takes one of the AI's own as well.
			 */
			private List<ForwardTarget> aiSelectCharacters(List<ForwardTarget> eligible, int maxCount,
					boolean upTo, boolean opponentOnly, boolean selfOnly) {
				if (aiHelpsSecondPick && maxCount == 2) {
					List<ForwardTarget> theirs = eligible.stream().filter(t -> t.isP1() != isP1).toList();
					List<ForwardTarget> own    = eligible.stream().filter(t -> t.isP1() == isP1).toList();
					if (!theirs.isEmpty() && !own.isEmpty()) {
						CardState hint = aiTargetStateHint;
						aiTargetStateHint = CardState.ACTIVE;
						List<ForwardTarget> picked = new ArrayList<>(aiPreferredCharacters(theirs, 1, false, true, false));
						aiTargetStateHint = hint;
						picked.addAll(mw.aiBestOwnBuffTargets(own, 1, true));
						logEntry("[AI] chose " + cardAtTarget(picked.get(picked.size() - 1)).name());
						return picked;
					}
				}
				List<ForwardTarget> picked = aiPreferredCharacters(eligible, maxCount, upTo, opponentOnly, selfOnly);
				int owed = upTo || totalCostBudget >= 0 ? 0 : Math.min(maxCount, eligible.size()) - picked.size();
				if (owed <= 0) return picked;
				// A dull or a freeze takes the rest from the AI's own, the cards it misses least. Any other effect first
				// from the side it is meant for, then what it matters least on: a card in the state the effect would
				// put it in, and the cheapest.
				boolean preferOwn = mw.aiPrefersOwnTargets;
				CardState unmoved = preferOwn ? CardState.ACTIVE : CardState.DULL;
				List<ForwardTarget> left = eligible.stream().filter(t -> !picked.contains(t)).toList();
				List<ForwardTarget> rest = !isP1 && !preferOwn && aiTargetStateHint != null
						? mw.cpuSeat().ownToHoldDown(picked, left, owed, List.of())
						: left.stream().sorted(Comparator.comparing((ForwardTarget t) -> (t.isP1() == isP1) != preferOwn)
								.thenComparing(t -> mw.fieldSlotStateAt(t) != unmoved)
								.thenComparingInt(t -> cardAtTarget(t).cost()))
						.limit(owed).toList();
				rest.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
				return Stream.concat(picked.stream(), rest.stream()).toList();
			}

			/** The ones of {@code pool} whose costs add up to the most without passing {@code budget}; of two such sets, the larger. */
			private List<ForwardTarget> aiMostWithinBudget(List<ForwardTarget> pool, int budget) {
				Map<Integer, List<ForwardTarget>> bySpent = new HashMap<>();
				bySpent.put(0, List.of());
				for (ForwardTarget t : pool.stream().sorted(Comparator.comparingInt(
						(ForwardTarget x) -> cardAtTarget(x).cost()).reversed()).toList()) {
					int cost = cardAtTarget(t).cost();
					for (var e : List.copyOf(bySpent.entrySet())) {
						if (e.getKey() + cost > budget) continue;
						List<ForwardTarget> with = Stream.concat(e.getValue().stream(), Stream.of(t)).toList();
						bySpent.merge(e.getKey() + cost, with, (was, now) -> now.size() > was.size() ? now : was);
					}
				}
				return bySpent.get(Collections.max(bySpent.keySet()));
			}

			/**
			 * Those of {@code eligible} by which the search after the choice finds something in the AI's deck
			 * ({@link GameContext#setAiSearchesByPick}), the one that finds it the most first; none for any other effect.
			 */
			private List<ForwardTarget> aiPicksItCanSearchBy(List<ForwardTarget> eligible) {
				if (aiSearchesByPick == null) return List.of();
				List<CardData> deck = List.copyOf(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck());
				Map<ForwardTarget, Integer> found = new HashMap<>();
				for (ForwardTarget t : eligible)
					deck.stream().filter(c -> aiSearchesByPick.test(cardAtTarget(t), c))
							.mapToInt(c -> isP1 ? c.cost() : mw.cpuSeat().worthInHand(c)).max().ifPresent(worth -> found.put(t, worth));
				return found.keySet().stream().sorted(Comparator.comparing((ForwardTarget t) -> found.get(t)).reversed()
						.thenComparingInt(t -> cardAtTarget(t).cost())).toList();
			}

			/** The cards the AI would rather choose, which may be fewer than an exact count asks for. */
			private List<ForwardTarget> aiPreferredCharacters(List<ForwardTarget> eligible, int maxCount,
					boolean upTo, boolean opponentOnly, boolean selfOnly) {
				int most = aiMostPicks;
				aiMostPicks = -1;
				Fight fight = aiFight;
				aiFight = null;
				if (upTo && most >= 0) maxCount = Math.min(maxCount, most);
				if (eligible.isEmpty() || maxCount == 0) return List.of();
				// A budgeted selection spends rather than counts, so it gets its own pick: the
				// opponent's Forwards whose costs use up the most of the allowance, since the effect
				// that asks for it is a break.
				if (totalCostBudget >= 0) {
					List<ForwardTarget> affordable = aiMostWithinBudget(eligible.stream()
							.filter(t -> t.isP1() != isP1).toList(), totalCostBudget);
					affordable.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
					return affordable;
				}
				List<ForwardTarget> findable = aiPicksItCanSearchBy(eligible);
				if (!findable.isEmpty()) {
					List<ForwardTarget> picked = List.copyOf(findable.subList(0, Math.min(maxCount, findable.size())));
					picked.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
					return picked;
				}
				// For unqualified targeting, prefer whichever side the effect actually helps or
				// hurts: buffs go to the AI's own cards, everything else to the opponent's.
				// When the preferred side has nothing eligible, a choice the AI must make still
				// takes from the full pool; an "up to" choice it can decline, and does — aiming a
				// help at the opponent's cards or a harm at its own is never the better play
				// (27-113R Firion's "choose up to 3 Fire Backups and/or Wind Backups. Activate them.").
				List<ForwardTarget> pool = eligible;
				if (!opponentOnly && !selfOnly) {
					boolean preferOwn = mw.aiPrefersOwnTargets;
					List<ForwardTarget> preferred = eligible.stream()
							.filter(t -> t.isP1() != preferOwn).toList();
					// "Dull it or activate it." (1-113R Lightning) with nobody opposite left to dull wakes a card of its own.
					if (aiOwnPick == AiOwnPick.ACTIVATE && !preferOwn
							&& preferred.stream().noneMatch(t -> mw.fieldSlotStateAt(t) == CardState.ACTIVE)) {
						List<ForwardTarget> asleep = eligible.stream()
								.filter(t -> t.isP1() == isP1 && mw.fieldSlotStateAt(t) == CardState.DULL).toList();
						if (!asleep.isEmpty()) preferred = asleep;
					}
					if (!preferred.isEmpty()) pool = preferred;
					else if (upTo) {
						ForwardTarget harmless = aiPickForTheRest == null ? null
								: eligible.stream().filter(t -> aiPickForTheRest.test(this, mw.fieldSlotStateAt(t))).findFirst().orElse(null);
						if (harmless != null) {
							logEntry("[AI] chose " + cardAtTarget(harmless).name());
							return List.of(harmless);
						}
						logEntry("[AI] chose nothing — no " + (preferOwn ? "card of its own" : "opposing card")
								+ " for the effect to reach");
						return List.of();
					}
				}
				// An effect on Counters goes to the card carrying the most of them; with none in the
				// pool the pick is as good anywhere.
				if (aiPicksCounters) {
					List<ForwardTarget> carriers = pool.stream().filter(t -> countersAt(t) > 0)
							.sorted(Comparator.comparingInt(this::countersAt).reversed())
							.limit(maxCount).toList();
					if (!carriers.isEmpty()) {
						carriers.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
						return carriers;
					}
				}
				// An Element is given to a card that is not that Element already, a Backup last: it
				// pays its CP in the Element it has. Of those the strongest.
				if (aiGivesElement != null) {
					List<ForwardTarget> order = pool.stream()
							.sorted(Comparator.comparing((ForwardTarget t) ->
											mw.effectiveElements(cardAtTarget(t)).equals(List.of(aiGivesElement)))
									.thenComparing(t -> t.zone() == ForwardTarget.CardZone.BACKUP)
									.thenComparing(Comparator.comparingInt(this::fieldPowerAt).reversed()))
							.limit(maxCount).toList();
					order.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
					return order;
				}
				// One card is not taken off the field twice (setAiAlreadyRemoving).
				if (!aiAlreadyRemoving.isEmpty()) {
					List<ForwardTarget> others = pool.stream().filter(t -> !aiAlreadyRemoving.contains(t)).toList();
					if (upTo && others.isEmpty()) return List.of();
					if (upTo || others.size() >= Math.min(maxCount, pool.size())) pool = others;
				}
				// Nor one that an entry of this side's own, waiting on the Stack, is about to take off it:
				// both of 8-082R Prompto's triggers choose before either resolves. An aim already settled stands.
				if (mw.aiAimedTarget == null && aiMenuAim == null) {
					Set<ForwardTarget> leaving = aiTargetsLeaving();
					List<ForwardTarget> others = pool.stream().filter(t -> !leaving.contains(t)).toList();
					if (others.size() >= Math.min(maxCount, pool.size())) pool = others;
				}
				// The payoff only reaches a pick within the cost ceiling (setAiCostCeiling). A harm
				// to the opponent, or a help to itself, is aimed inside it: 11-107C Izayoi chooses
				// a Forward his Ninja count can bounce, not the dearest one on the board. A harm
				// forced onto its own cards is aimed outside it, where the gate skips the payoff.
				// The pool is one-sided by here, so its first card says whose it is.
				if (aiCostIsGated() && !pool.isEmpty()) {
					boolean landIt = (pool.get(0).isP1() == isP1) == mw.aiPrefersOwnTargets;
					List<ForwardTarget> narrowed = pool.stream()
							.filter(t -> cardAtTarget(t) != null
									&& aiCostGateAdmits(cardAtTarget(t)) == landIt)
							.toList();
					if (!narrowed.isEmpty()) pool = narrowed;
					else if (landIt && upTo) {
						logEntry("[AI] chose nothing — no card of cost "
								+ (aiCostExactly >= 0 ? aiCostExactly : aiCostCeiling + " or less")
								+ " for the effect to reach");
						return List.of();
					}
				}
				// The same for a payoff gated on power (setAiPowerCeiling).
				if (aiPowerCeiling >= 0 && !pool.isEmpty()) {
					boolean landIt = (pool.get(0).isP1() == isP1) == mw.aiPrefersOwnTargets;
					List<ForwardTarget> narrowed = pool.stream()
							.filter(t -> (effectiveTargetPower(t) <= aiPowerCeiling) == landIt).toList();
					if (!narrowed.isEmpty()) pool = narrowed;
				}
				// And for one that asks something of the pick itself (setAiPickCondition).
				if (aiPickCondition != null && !pool.isEmpty()) {
					boolean landIt = (pool.get(0).isP1() == isP1) == mw.aiPrefersOwnTargets;
					List<ForwardTarget> narrowed = pool.stream()
							.filter(t -> aiPickCondition.test(this, t) == landIt).toList();
					if (!narrowed.isEmpty()) pool = narrowed;
				}
				if (fight != null && maxCount == 1 && mw.aiAimedTarget == null) return aiFightPick(fight, pool, upTo);
				// Every pick left is the AI's own and the effect says what it does to it (AiOwnPick).
				// Left to the shuffle below, Graff 25-116H removed himself as often as the ally
				// beside him.
				if (aiOwnPick != AiOwnPick.NONE && pool.stream().allMatch(t -> t.isP1() == isP1)) {
					List<ForwardTarget> picked = aiOwnPicks(pool, maxCount, upTo);
					picked.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
					return picked;
				}
				// A play the AI has worked out is aimed at one Forward (MainWindow.aiAimedTarget) — P1's
				// attacker, the dearest a removal breaks, its own whose damage is to be raised — or, where
				// the choice takes two, at the next as well. The choice goes there when it can.
				if (mw.aiAimedTarget != null) {
					List<ForwardTarget> aimed = new ArrayList<>();
					for (int n = 0; n < maxCount && mw.aiAimedTarget != null; n++) {
						ForwardTarget at = pool.stream().filter(t -> cardAtTarget(t) == mw.aiAimedTarget).findFirst().orElse(null);
						if (at == null) break;
						mw.aiAimTaken();
						logEntry("[AI] chose " + cardAtTarget(at).name());
						aimed.add(at);
					}
					if (!aimed.isEmpty()) return List.copyOf(aimed);
				}
				// One option of a menu whose options were aimed together (planAiMenuAims).
				if (aiMenuAim != null && maxCount == 1 && pool.contains(aiMenuAim)) {
					logEntry("[AI] chose " + cardAtTarget(aiMenuAim).name());
					return List.of(aiMenuAim);
				}
				// The selection is about to be dealt damage: aim it at an opponent's Character
				// the damage would actually break. Left to the shuffle below, a 5000-damage
				// ability is as likely to pick the 7000-power Forward that shrugs it off as
				// the 5000-power one it would remove — the same cost paid for nothing.
				if (aiDamageTargetHint > 0) {
					List<ForwardTarget> aims = aiDamageAims(pool, maxCount);
					if (!aims.isEmpty()) {
						List<ForwardTarget> picked = List.copyOf(aims.subList(0, Math.min(maxCount, aims.size())));
						picked.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
						return picked;
					}
					// Nor at one whose damage would come back on a card of the AI's own (22-037R Alexander).
					List<ForwardTarget> landsThere = pool.stream()
							.filter(t -> t.isP1() == isP1 || mw.damageResolver.takerOf(t).isP1() != isP1).toList();
					if (!landsThere.isEmpty()) pool = landsThere;
					else if (upTo) {
						logEntry("[AI] chose nothing — the damage would be dealt to its own side");
						return List.of();
					}
					if (!upTo && pool.stream().allMatch(t -> t.isP1() == isP1)) {
						// Nothing but its own to deal it to: one that outlasts it, or else its cheapest.
						int dealt = aiDamageTargetHint;
						List<ForwardTarget> spared = pool.stream()
								.sorted(Comparator.comparingInt(t -> mw.damageResolver.breaksTaker(t, dealt) ? 1 + cardAtTarget(mw.damageResolver.takerOf(t)).cost() : 0))
								.limit(maxCount).toList();
						spared.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
						return spared;
					}
				}
				// Power lost is aimed the same way, at the card itself: no other loses it in its place.
				// Narrowing the pool rather than sorting it keeps the pick random among the
				// choices that are equally the best one.
				boolean orderByPower = false;
				if (aiPowerLossTargetHint > 0) {
					List<ForwardTarget> lethal = pool.stream()
							.filter(t -> t.isP1() != isP1)
							.filter(t -> wouldBreakUnderDamage(t, aiPowerLossTargetHint) && !wouldBreakUnderDamage(t, 0))
							.toList();
					if (!lethal.isEmpty()) { pool = lethal; orderByPower = true; }
				}
				// A removal aimed at the opponent — broken, put into the Break Zone, removed from the
				// game — takes their dearest card: the most board it removes for the same effect, and
				// the pick CPUOptional's break chance is judged on (26-031H Cid Raines' family).
				// So does a payoff gated on the pick, once the pool is what it reaches (12-124L Thancred's
				// "If its cost is equal to or less than …, break it.").
				boolean gated = (aiCostIsGated() || aiPowerCeiling >= 0 || aiPickCondition != null)
						&& aiTargetStateHint == null;
				boolean orderByCost = !orderByPower && (aiOwnPick == AiOwnPick.SPEND || gated)
						&& pool.stream().allMatch(t -> t.isP1() != isP1);
				// A dull or a lone freeze aimed at the opponent goes where it changes something
				// (aiTargetStateHint): "Dull it" at an active card, "Freeze it" at a dull one. Yazoo
				// 11-040C dulled an already-dull Forward beside an active one. Among those, the
				// opponent's Forwards first and the strongest of them, which is the blocker or attacker
				// the effect takes out of play. A card another of its own entries is about to do the
				// same to comes last: both of 10-024R Eald'narche's triggers wait on the Stack
				// together. Ordered rather than narrowed, so a "choose 2" with one
				// card in the wanted state still makes both its picks.
				boolean orderByState = !orderByPower && !orderByCost && aiTargetStateHint != null
						&& pool.stream().allMatch(t -> t.isP1() != isP1);
				List<ForwardTarget> copy = new ArrayList<>(pool);
				java.util.Collections.shuffle(copy);
				// Biggest of the breakable first — same cost, strictly more removed — so a
				// choose of several fills up from the top of the board downwards. The sort is
				// stable, so the shuffle above still decides between equal Forwards.
				if (orderByPower)
					copy.sort(java.util.Comparator.comparingInt(
							(ForwardTarget t) -> fieldPowerAt(t)).reversed());
				else if (orderByCost)
					copy.sort(Comparator.comparingInt((ForwardTarget t) -> cardAtTarget(t).cost()).reversed());
				else if (orderByState) {
					Set<ForwardTarget> spokenFor = aiTargetsSpokenFor(aiTargetStateHint);
					copy.sort(Comparator
							.comparingInt((ForwardTarget t) -> mw.fieldSlotStateAt(t) == aiTargetStateHint
									&& !spokenFor.contains(t)
									// A lone freeze does nothing to a card already frozen.
									&& !(aiTargetStateHint == CardState.DULL && mw.fieldSlotFrozenAt(t)) ? 0 : 1)
							.thenComparingInt(t -> t.zone() == ForwardTarget.CardZone.FORWARD ? 0 : 1)
							.thenComparing(Comparator.comparingInt(
									(ForwardTarget t) -> t.zone() == ForwardTarget.CardZone.FORWARD
											? fieldPowerAt(t) : 0).reversed()));
				} else if (pool.stream().allMatch(t -> t.isP1() != isP1))
					// With no order of its own (a return to hand, a lost ability …), the opponent's dearest, then strongest.
					copy.sort(aiTargetOrder != null ? Comparator.comparingInt((ForwardTarget t) -> aiTargetOrder.applyAsInt(this, t)).reversed()
							: Comparator.comparingInt((ForwardTarget t) -> cardAtTarget(t).cost())
									.thenComparingInt(t -> t.zone() == ForwardTarget.CardZone.FORWARD ? fieldPowerAt(t) : 0).reversed());
				List<ForwardTarget> picked = List.copyOf(copy.subList(0, Math.min(maxCount, copy.size())));
				picked.forEach(t -> {
					CardData c = switch (t.zone()) {
						case BACKUP  -> t.isP1() ? mw.p1BackupCards[t.idx()] : mw.p2BackupCards[t.idx()];
						case MONSTER -> t.isP1() ? mw.p1MonsterCards.get(t.idx()) : mw.p2MonsterCards.get(t.idx());
						default      -> t.isP1() ? p1Forward(t.idx()) : mw.p2ForwardCards.get(t.idx());
					};
					logEntry("[AI] chose " + c.name());
				});
				return picked;
			}


			/**
			 * The one of {@code pool} the AI takes for {@code fight}: the one that wins it the most printed cost
			 * ({@link ComputerPlayer#fightEnd}), of equal ones the strongest striker or the dearest foe. Nothing, where it
			 * may decline ({@code upTo}) and each would lose it more than it wins.
			 */
			private List<ForwardTarget> aiFightPick(Fight fight, List<ForwardTarget> pool, boolean upTo) {
				List<ForwardTarget> foes = forwardSlots(!isP1);
				ToIntFunction<ForwardTarget> wins = fight.striker() != null
						? t -> mw.cpuSeat().fightEnd(fight.striker(), t, fight.struckBack(), fight.boost()).gain()
						: s -> foes.stream().mapToInt(t -> mw.cpuSeat().fightEnd(s, t, fight.struckBack(), fight.boost()).gain()).max().orElse(0);
				ForwardTarget best = pool.stream().max(Comparator.comparingInt(wins)
						.thenComparingInt(t -> fight.striker() == null ? 0 : cardAtTarget(t).cost()).thenComparingInt(this::fieldPowerAt)).orElseThrow();
				if (upTo && wins.applyAsInt(best) < 0) {
					logEntry("[AI] chose nothing — it would lose more than it wins");
					return List.of();
				}
				logEntry("[AI] chose " + cardAtTarget(best).name());
				return List.of(best);
			}

			/** The slots of the Forwards on {@code side}'s Forward row. */
			private List<ForwardTarget> forwardSlots(boolean side) {
				return IntStream.range(0, mw.playerForwardCards(side).size())
						.mapToObj(i -> new ForwardTarget(side, i, ForwardTarget.CardZone.FORWARD)).toList();
			}

			/** What this side's entries waiting on the Stack have chosen for an effect that wants its pick in {@code state}. */
			private Set<ForwardTarget> aiTargetsSpokenFor(CardState state) {
				return ownWaitingPicks(entry -> ActionResolver.aiTargetStateOf(entry.effectText()) == state);
			}

			/** The opponent's cards that this side's entries waiting on the Stack are going to take off the field. */
			private Set<ForwardTarget> aiTargetsLeaving() {
				Set<ForwardTarget> out = ownWaitingPicks(entry ->
						ActionResolver.willSpendItsPick(mw.resolvingEffectText(entry), entry.source(), this));
				out.removeIf(t -> t.isP1() == isP1);
				return out;
			}

			/** The picks of this side's entries waiting on the Stack that {@code which} admits, where they are now. */
			private Set<ForwardTarget> ownWaitingPicks(Predicate<StackEntry> which) {
				Set<ForwardTarget> out = new HashSet<>();
				for (StackEntry entry : mw.gameState.getStack()) {
					if (entry.isP1() != isP1 || !which.test(entry)) continue;
					List<ForwardTarget> chosen = mw.liveTargets(entry, false);
					if (chosen != null) out.addAll(chosen);
				}
				return out;
			}


	// =========================================================================================
	// Multi-target selection helpers
	// =========================================================================================
			/**
			 * Runs an ordinary unbounded Forward selection with {@link #totalCostBudget} set, which
			 * is what swaps in the budgeted dialog and the budgeted AI pick. Going through
			 * {@link #selectCharacters} rather than gathering the Forwards here is deliberate: the
			 * "cannot be chosen" sets, the taunt narrowing and the chosen-by-opponent triggers all
			 * live in that method, and a selection that skipped them would be choosing cards the
			 * rest of the engine says are not choosable.
			 *
			 * <p>The budget is cleared in a finally block, so a dialog the player dismisses cannot
			 * leave it set for the next selection this context makes.
			 */
			/**
			 * Sets and lifts {@link #excludedTargets} for a caller that runs its own selection —
			 * the second group of a former/latter choose, which must not offer the cards the first
			 * group took. Same field, same slot-identity caveat, as
			 * {@link #selectOppForwardsForTieredDamage}; the difference is only that the two
			 * selections here are made by the resolver rather than by one method of this class.
			 */
			@Override public void setSelectionExclusions(List<ForwardTarget> excluded) {
				excludedTargets = excluded == null ? List.of() : List.copyOf(excluded);
			}

			@Override public void clearSelectionExclusions() {
				excludedTargets = List.of();
			}

			@Override public void excludeFromBreakZoneChoices(CardData card) {
				excludedBzCard = card;
			}

			@Override public List<ForwardTarget> selectCharactersEitherSpec(
					TargetSpec first, TargetSpec second, String title) {
				List<ForwardTarget> settled = settledChoice("selectCharactersEitherSpec");
				if (settled != null) return settled;
				// Both halves go through the ordinary eligibility builder, so each honours the
				// "cannot be chosen" sets, the must-be-chosen taunt narrowing and every other rule
				// a lone selectCharacters would apply to it.
				List<ForwardTarget> pool = new ArrayList<>(eligibleCharacters(first));
				for (ForwardTarget t : eligibleCharacters(second))
					if (!pool.contains(t)) pool.add(t);   // a card answering both is offered once
				if (pool.isEmpty()) {
					logEntry("Choose: nothing on the board answers either description");
					return List.of();
				}
				int     maxCount = first.maxCount();
				boolean upTo     = first.upTo();
				// The taunt rule over the whole choice. Each half was narrowed on its own, so a
				// taunting card in one half left the other half free; it must still win over both.
				List<ForwardTarget> compelled = pool.stream()
						.filter(t -> t.isP1() != isP1)
						.filter(t -> mw.mustBeChosenByOpponent(cardAtTarget(t), mw.currentResolutionIsSummon))
						.toList();
				if (!compelled.isEmpty() && maxCount <= compelled.size()) pool.retainAll(compelled);
				return fireChosenByOpponentTriggers(mw.selectChosenTargets(isP1, pool, maxCount,
						title, "Waiting for your opponent to choose targets...",
						() -> mw.showForwardSelectDialog(pool, maxCount, upTo, title),
						() -> {
							// The AI's pick, on the same reasoning selectCharacters uses for a break:
							// the dearest of the opponent's cards the choice reaches is the one worth
							// removing. Only when the choice reaches none of theirs does it spend one
							// of its own, and then the cheapest — 30-026R Zenos's "1 Forward you
							// control or 1 Job Warrior of Light Forward opponent controls".
							List<ForwardTarget> theirs = new ArrayList<>(pool.stream()
									.filter(t -> t.isP1() != isP1).toList());
							List<ForwardTarget> ranked = theirs.isEmpty() ? new ArrayList<>(pool) : theirs;
							Comparator<ForwardTarget> byCost = Comparator.comparingInt(
									(ForwardTarget t) -> cardAtTarget(t).cost());
							ranked.sort(theirs.isEmpty() ? byCost : byCost.reversed());
							List<ForwardTarget> picked =
									List.copyOf(ranked.subList(0, Math.min(maxCount, ranked.size())));
							picked.forEach(t -> logEntry("[AI] chose " + cardAtTarget(t).name()));
							return picked;
						}));
			}

			@Override public List<ForwardTarget> selectForwardsWithTotalCostAtMost(int maxTotalCost) {
				List<ForwardTarget> settled = settledChoice("selectForwardsWithTotalCostAtMost");
				if (settled != null) return settled;
				totalCostBudget = Math.max(0, maxTotalCost);
				try {
					return selectCharacters(Integer.MAX_VALUE, true, false, false, null, null,
							-1, null, -1, null, true, false, false,
							null, null, null, null, false, null, false);
				} finally {
					totalCostBudget = -1;
				}
			}

			/**
			 * One prompt per amount, each labelled with the damage it carries and each blind to the
			 * Forwards the earlier prompts took.
			 *
			 * <p>Delegates to {@link #selectCharacters} rather than walking the board itself, for
			 * the same reason {@link #selectForwardsWithTotalCostAtMost} does: every "cannot be
			 * chosen" shield, the must-be-chosen taunt narrowing and the AI's auto-pick all live in
			 * that method. The per-prompt damage is also handed to the AI hint, so an AI controller
			 * aims the 6000 at something 6000 actually breaks rather than spending it on a Forward
			 * the 2000 would have finished.
			 *
			 * <p>Both scratch fields are cleared in a finally block, so a dialog the player
			 * dismisses cannot leave them set for the next selection this context makes.
			 */
			@Override public List<GameContext.TieredDamagePick> selectOppForwardsForTieredDamage(int[] amounts) {
				List<GameContext.TieredDamagePick> picks = new ArrayList<>();
				StackChoice settled = takeStackChoice("selectOppForwardsForTieredDamage");
				if (settled != null) {
					for (int i = 0; i < settled.targets().size(); i++)
						picks.add(new GameContext.TieredDamagePick(settled.targets().get(i), settled.amounts().get(i)));
					return picks;
				}
				List<ForwardTarget> taken = new ArrayList<>();
				for (int amount : amounts) {
					List<ForwardTarget> pick;
					excludedTargets  = List.copyOf(taken);
					tieredDamageLabel = amount;
					setAiDamageTargetHint(amount);
					try {
						pick = selectCharacters(1, true, true, false, null, null,
								-1, null, -1, null, true, false, false,
								null, null, null, null, false, null, false);
					} finally {
						excludedTargets   = List.of();
						tieredDamageLabel = 0;
						setAiDamageTargetHint(0);
					}
					if (pick.isEmpty()) continue;
					taken.add(pick.get(0));
					picks.add(new GameContext.TieredDamagePick(pick.get(0), amount));
				}
				return picks;
			}

			/**
			 * Fires the "chosen by opponent's summon" (Summon-only, Forward-only — unchanged scope)
			 * and "chosen by opponent's summon or ability" (Summon or ability, any zone) triggers for
			 * whichever of {@code selected}'s cards belong to this context's opponent, then returns
			 * the selection re-anchored to where those cards now sit.
			 *
			 * <p>Where one of them cancels the effect that is choosing, an effect on its way to the
			 * Stack keeps its choice and is cancelled there ({@link MainWindow#cancelsStackChoice}); one
			 * already resolving is given an empty list instead, so it sees no targets at all and
			 * no-ops, per its usual "nothing eligible" handling.
			 */
			private List<ForwardTarget> fireChosenByOpponentTriggers(List<ForwardTarget> selected) {
				mw.castTargetsChosen(selected);
				List<ForwardTarget> left = answeredByChosenTriggers(selected);
				if (left.isEmpty() && !selected.isEmpty()) mw.noteStackChoiceLeft();
				return left;
			}

			/**
			 * {@link #fireChosenByOpponentTriggers} for a Summon's targets the other client has chosen
			 * already: this one fires what being chosen sets off, as theirs did.
			 */
			List<ForwardTarget> chosenOnTheOtherClient(List<ForwardTarget> selected) {
				return fireChosenByOpponentTriggers(selected);
			}

			/** The body of {@link #fireChosenByOpponentTriggers}. */
			private List<ForwardTarget> answeredByChosenTriggers(List<ForwardTarget> selected) {
				// Only cards on the *other* side are events these triggers can see — they all read
				// "when [something of mine] is chosen by your opponent's …". The cards themselves,
				// not just a yes/no, are handed down: which of them was chosen decides whether a
				// given watcher's subject is satisfied.
				List<CardData> oppCharactersChosen = selected.stream()
						.filter(t -> t.isP1() != isP1)
						.map(this::cardAtTarget)
						.filter(Objects::nonNull)
						.toList();
				List<CardData> oppForwardsChosen = selected.stream()
						.filter(t -> t.zone() == ForwardTarget.CardZone.FORWARD && t.isP1() != isP1)
						.map(this::cardAtTarget)
						.filter(Objects::nonNull)
						.toList();

				// What each slot held before the triggers ran, so the selection can be re-anchored
				// afterwards — the triggers resolve inline and may move the very cards it names.
				List<CardData> chosenCards = selected.stream().map(this::cardAtTarget).toList();

				// The chosen-by triggers that ignore whose effect chose (17-120H Princess Sarah, 2-017R
				// Bergan, 13-079L Behemoth K …), on both sides. Ahead of the early return below, which
				// is about the opponent-only watchers.
				boolean anyChosenFired = false;
				for (boolean side : new boolean[] { true, false }) {
					List<CardData> onSide = selected.stream()
							.filter(t -> t.isP1() == side)
							.map(this::cardAtTarget)
							.filter(Objects::nonNull)
							.toList();
					if (onSide.isEmpty()) continue;
					anyChosenFired = true;
					mw.lastChosenSelectionCancelled = false;
					mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByAnyone(side, onSide,
							mw.currentResolutionIsSummon, mw.currentAbilitySource, mw.currentAbilitySourceIsP1);
					// 14-032R Proto fal'Cie Adam: "… If you do so, cancel its effect."
					if (mw.lastChosenSelectionCancelled && !mw.cancelsStackChoice()) {
						logEntry("Selection cancelled");
						return List.of();
					}
				}
				if (oppCharactersChosen.isEmpty() && oppForwardsChosen.isEmpty())
					return anyChosenFired ? reanchorSelection(selected, chosenCards) : selected;

				// Read once they have all run: any of them may be the one that cancels, the Summon-only
				// (3-045R Qun'mi) and the ability-only (20-114L The Fiend) included.
				mw.lastChosenSelectionCancelled = false;
				if (mw.currentResolutionIsSummon && !oppForwardsChosen.isEmpty())
					mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummon(
							!isP1, oppForwardsChosen);
				// The ability-only complement, on the same side of the line the damage shields draw:
				// a Summon's effect is not an ability, so a resolving Summon fires the broad
				// trigger above and this one not at all.
				if (!mw.currentResolutionIsSummon && !oppCharactersChosen.isEmpty())
					mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentAbility(
							!isP1, oppCharactersChosen);
				// 3-088L Delita's narrower twin of the line above: his trigger names the Character
				// doing the choosing, because his effect breaks it. The card is this resolution's
				// ability source, which is only meaningful while an ability — not a Summon — is
				// what is resolving, hence the same guard.
				if (!mw.currentResolutionIsSummon && !oppCharactersChosen.isEmpty())
					mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentCharacterAbility(
							!isP1, oppCharactersChosen, mw.currentAbilitySource, isP1);
				if (!oppCharactersChosen.isEmpty())
					mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(
							!isP1, oppCharactersChosen);
				if (mw.lastChosenSelectionCancelled && !mw.cancelsStackChoice()) {
					logEntry("Selection cancelled");
					return List.of();
				}
				return reanchorSelection(selected, chosenCards);
			}

			/**
			 * Re-points {@code selected} at wherever {@code chosenCards} now sit, dropping the slots
			 * whose card has left the zone it was chosen in.
			 *
			 * <p>A {@link ForwardTarget} is a position, not a card, and the zone lists close up when
			 * a Character leaves them. Emet-Selch (12-024H) removing itself from the game in response
			 * to being chosen therefore invalidates the very selection that named it: the index either
			 * runs off the end or slides onto its neighbour, which would take the damage meant for the
			 * card that just left. Dropping the slot is what makes that damage fizzle, and shifting
			 * the survivors is what keeps a multi-target effect pointed at the cards it picked.
			 */
			private List<ForwardTarget> reanchorSelection(List<ForwardTarget> selected,
					List<CardData> chosenCards) {
				List<ForwardTarget> out = new ArrayList<>(selected.size());
				for (int i = 0; i < selected.size(); i++) {
					ForwardTarget t    = selected.get(i);
					CardData      card = chosenCards.get(i);
					// Break-zone picks and slots that were already empty carry no card to follow.
					if (card == null || t.zone() == ForwardTarget.CardZone.BREAK_ZONE) { out.add(t); continue; }
					if (cardAtTarget(t) == card) { out.add(t); continue; }
					int now = currentIndexOf(card, t.isP1(), t.zone());
					if (now >= 0) out.add(new ForwardTarget(t.isP1(), now, t.zone()));
					else logEntry(card.name() + " is no longer on the field — it is no longer chosen");
				}
				return out;
			}

			/** {@code card}'s current index in the given side's zone list, or -1 once it has left. */
			private int currentIndexOf(CardData card, boolean cardIsP1, ForwardTarget.CardZone zone) {
				switch (zone) {
					case FORWARD -> {
						List<CardData> l = cardIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
						for (int i = 0; i < l.size(); i++) if (l.get(i) == Priming.acting(card)) return i;
					}
					case BACKUP -> {
						CardData[] a = cardIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
						for (int i = 0; i < a.length; i++) if (a[i] == card) return i;
					}
					case MONSTER -> {
						List<CardData> l = cardIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
						for (int i = 0; i < l.size(); i++) if (l.get(i) == Priming.acting(card)) return i;
					}
					default -> { }
				}
				return -1;
			}


	// =========================================================================================
	// Dull, freeze and activate by slot
	// =========================================================================================
			@Override public void dullP1Forward(int idx) {
				if (idx >= mw.p1ForwardStates.size()) return;
				CardData c = p1Forward(idx);
				if (!isP1 && (ActionResolver.hasCannotBeDulledByOppFieldAbility(c, mw.damageReceivedBy(true))
						|| mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_DULLED_BY_OPP))) {
					logEntry(c.name() + " cannot become dull by opponent's effects");
					return;
				}
				// A dull Forward does not "become dull" again: no rotation to replay, and no
				// becomes-dull abilities to fire.
				if (mw.p1ForwardStates.get(idx) == CardState.DULL) {
					logEntry(c.name() + " is already dull");
					return;
				}
				mw.p1ForwardStates.set(idx, CardState.DULL);
				logEntry(c.name() + " is dulled");
				mw.animateDullForward(idx, null);
				// By-effect, not by cost: this primitive is only reached from a Summon or an
				// ability, so the watcher printings see it and the attack/cost paths do not.
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBecomesDullByEffect(c, true, isP1);
			}

			@Override public void dullP2Forward(int idx) {
				if (idx >= mw.p2ForwardStates.size()) return;
				CardData c = mw.p2ForwardCards.get(idx);
				if (isP1 && (ActionResolver.hasCannotBeDulledByOppFieldAbility(c, mw.damageReceivedBy(false))
						|| mw.effectiveP2HasTrait(idx, CardData.Trait.CANNOT_BE_DULLED_BY_OPP))) {
					logEntry("[P2] " + c.name() + " cannot become dull by opponent's effects");
					return;
				}
				// A dull Forward does not "become dull" again: no rotation to replay, and no
				// becomes-dull abilities to fire.
				if (mw.p2ForwardStates.get(idx) == CardState.DULL) {
					logEntry("[P2] " + c.name() + " is already dull");
					return;
				}
				mw.p2ForwardStates.set(idx, CardState.DULL);
				logEntry("[P2] " + c.name() + " is dulled");
				mw.animateDullP2Forward(idx, null);
				// The mirror of dullP1Forward's call — see there.
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBecomesDullByEffect(c, false, isP1);
			}

			@Override public void freezeP1Forward(int idx) {
				if (idx >= mw.p1ForwardStates.size()) return;
				mw.p1ForwardFrozen.set(idx, true);
				logEntry(p1Forward(idx).name() + " is frozen");
				mw.refreshP1ForwardSlot(idx);
			}

			@Override public void freezeP2Forward(int idx) {
				if (idx >= mw.p2ForwardStates.size()) return;
				mw.p2ForwardFrozen.set(idx, true);
				logEntry("[P2] " + mw.p2ForwardCards.get(idx).name() + " is frozen");
				mw.refreshP2ForwardSlot(idx);
			}


	// =========================================================================================
	// Attack and block restrictions; granted keywords
	// =========================================================================================
			// The row-index API is kept because the effects that use it genuinely mean "the Forward
			// in slot N" — several sweep the whole row. Storage is by card instance, so the index
			// is resolved here and never held.
			@Override public void setP1ForwardCannotBlock(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) mw.p1CannotBlock.add(mw.p1ForwardCards.get(idx));
			}
			@Override public void setP2ForwardCannotBlock(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) mw.p2CannotBlock.add(mw.p2ForwardCards.get(idx));
			}
			@Override public void limitActingForward(ForwardTarget t, CombatLimit... limits) {
				CardData card = targetCard(t);
				if (card == null) return;
				for (CombatLimit limit : limits)
					(switch (limit) {
						case CANNOT_ATTACK         -> t.isP1() ? mw.p1CannotAttack : mw.p2CannotAttack;
						case CANNOT_BLOCK          -> t.isP1() ? mw.p1CannotBlock : mw.p2CannotBlock;
						case CANNOT_BE_BLOCKED     -> t.isP1() ? mw.p1CannotBeBlocked : mw.p2CannotBeBlocked;
						case CANNOT_ATTACK_LASTING -> t.isP1() ? mw.p1CannotAttackPersistent : mw.p2CannotAttackPersistent;
						case CANNOT_BLOCK_LASTING  -> t.isP1() ? mw.p1CannotBlockPersistent : mw.p2CannotBlockPersistent;
					}).add(card);
			}
			@Override public void limitActingForwardBlockedByCost(ForwardTarget t, int costVal, boolean isMore) {
				CardData card = targetCard(t);
				if (card != null) (t.isP1() ? mw.p1CannotBeBlockedByCost : mw.p2CannotBeBlockedByCost)
						.put(card, new int[]{costVal, isMore ? 1 : 0});
			}
			@Override public boolean mayStillBlock(ForwardTarget t) {
				return mw.mayStillBlock(t)
						&& !ownWaitingPicks(e -> ActionResolver.barsItsPickFromBlocking(e.effectText())).contains(t);
			}
			@Override public void setP1ForwardCannotBeBlocked(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) mw.p1CannotBeBlocked.add(mw.p1ForwardCards.get(idx));
			}
			@Override public void setP2ForwardCannotBeBlocked(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) mw.p2CannotBeBlocked.add(mw.p2ForwardCards.get(idx));
			}
			@Override public void setP1ForwardCannotBeBlockedByCost(int idx, int costVal, boolean isMore) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size())
					mw.p1CannotBeBlockedByCost.put(mw.p1ForwardCards.get(idx), new int[]{costVal, isMore ? 1 : 0});
			}
			@Override public void setP2ForwardCannotBeBlockedByCost(int idx, int costVal, boolean isMore) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size())
					mw.p2CannotBeBlockedByCost.put(mw.p2ForwardCards.get(idx), new int[]{costVal, isMore ? 1 : 0});
			}
			// Instance keying makes the grant a direct write: no row search, so it reaches a source
			// attacking from the Monster or Backup row as readily as one on the Forward row.
			@Override public void grantSelfCannotBeBlockedByCost(CardData source, int costVal, boolean isMore) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				(isP1 ? mw.p1CannotBeBlockedByCost : mw.p2CannotBeBlockedByCost)
						.put(source, new int[]{costVal, isMore ? 1 : 0});
				logEntry(source.name() + " gains \"cannot be blocked by a Forward of cost " + costVal
						+ " or " + (isMore ? "more" : "less") + "\" until end of turn");
			}
			@Override public void grantOwnForwardsCannotBeBlockedByCost(int costVal, boolean isMore) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				Map<CardData, int[]> store = isP1 ? mw.p1CannotBeBlockedByCost : mw.p2CannotBeBlockedByCost;
				if (fwds.isEmpty()) {
					logEntry((isP1 ? "P1" : "[P2]") + " controls no Forwards — nothing to grant");
					return;
				}
				for (CardData c : fwds) store.put(c, new int[]{costVal, isMore ? 1 : 0});
				logEntry("All " + fwds.size() + " Forward(s) " + (isP1 ? "P1" : "[P2]")
						+ " controls gain \"cannot be blocked by a Forward of cost " + costVal
						+ " or " + (isMore ? "more" : "less") + "\" until end of turn");
			}
			@Override public void grantSelfCannotBeBlockedByPower(CardData source, int powerVal, boolean isMore) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				(isP1 ? mw.p1CannotBeBlockedByPower : mw.p2CannotBeBlockedByPower)
						.put(source, new int[]{powerVal, isMore ? 1 : 0});
				logEntry(source.name() + " gains \"cannot be blocked by a Forward of power " + powerVal
						+ " or " + (isMore ? "more" : "less") + "\" until end of turn");
			}
			@Override public void grantSelfCannotBeBlockedByHigherPower(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				(isP1 ? mw.p1CannotBeBlockedByHigherPower : mw.p2CannotBeBlockedByHigherPower).add(source);
				logEntry(source.name() + " gains \"cannot be blocked by a Forward with a power"
						+ " greater than its own\" until end of turn");
			}
			@Override public void grantSelfCannotBlockUntilEndOfTurn(CardData source) {
				if (isMovedOwnCard(source)) return;
				boolean applied = false;
				for (int i = 0; i < mw.p1ForwardCards.size() && !applied; i++)
					if (mw.p1ForwardCards.get(i) == Priming.acting(source)) { setP1ForwardCannotBlock(i); applied = true; }
				for (int i = 0; i < mw.p2ForwardCards.size() && !applied; i++)
					if (mw.p2ForwardCards.get(i) == Priming.acting(source)) { setP2ForwardCannotBlock(i); applied = true; }
				if (applied)
					logEntry(source.name() + " gains \"" + source.name() + " cannot block.\" until end of turn");
			}
			@Override public void grantMaxAttacksUntilEndOfTurn(CardData source, int maxAttacks) {
				mw.grantedMaxAttacks.merge(source, maxAttacks, Math::max);
				mw.endOfTurnEffects.add(ctx -> mw.grantedMaxAttacks.remove(source));
				logEntry(source.name() + " gains \"can attack " + attackCountPhrase(maxAttacks)
						+ " in the same turn\" until end of turn");
			}
			@Override public boolean grantSelfAutoAbilityPermanently(CardData source, String abilityText) {
				if (isMovedOwnCard(source)) return false;
				List<AutoAbility> granted = CardData.parseAutoAbilities(abilityText);
				if (granted.isEmpty()) return false;
				mw.grantedAutoAbilities.computeIfAbsent(source, k -> new ArrayList<>()).addAll(granted);
				logEntry(source.name() + " gains \"" + abilityText + "\" (does not end at end of turn)");
				return true;
			}
			@Override public boolean grantSelfAutoAbilityUntilEndOfTurn(CardData source, String abilityText) {
				if (isMovedOwnCard(source)) return false;
				List<AutoAbility> granted = CardData.parseAutoAbilities(abilityText);
				if (granted.isEmpty()) return false;
				mw.grantedAutoAbilities.computeIfAbsent(source, k -> new ArrayList<>()).addAll(granted);
				// Withdrawn by identity on the entries this call added, not by clearing the card's
				// list: a second grant to the same card in the same turn, or one that outlasts the
				// turn, has to survive this one expiring. Mirrors grantSelfFieldAbilityUntilEndOfTurn.
				mw.endOfTurnEffects.add(ctx -> {
					List<AutoAbility> list = mw.grantedAutoAbilities.get(source);
					if (list == null) return;
					for (AutoAbility a : granted) list.remove(a);
					if (list.isEmpty()) mw.grantedAutoAbilities.remove(source);
				});
				logEntry(source.name() + " gains \"" + abilityText + "\" until end of turn");
				return true;
			}
			@Override public void grantMaxAttacksPermanently(CardData source, int maxAttacks) {
				mw.permanentMaxAttacks.merge(source, maxAttacks, Math::max);
				logEntry(source.name() + " gains \"can attack " + attackCountPhrase(maxAttacks)
						+ " in the same turn\" (does not end at end of turn)");
			}
			@Override public void grantSelfFieldAbilityUntilEndOfTurn(CardData source, String abilityText) {
				if (isMovedOwnCard(source)) return;
				FieldAbility granted = new FieldAbility(abilityText, 0);
				mw.grantedFieldAbilities.computeIfAbsent(source, k -> new ArrayList<>()).add(granted);
				mw.endOfTurnEffects.add(ctx -> {
					List<FieldAbility> list = mw.grantedFieldAbilities.get(source);
					if (list != null && list.remove(granted) && list.isEmpty())
						mw.grantedFieldAbilities.remove(source);
				});
				logEntry(source.name() + " gains \"" + abilityText + "\" until end of turn");
			}
			@Override public void grantFieldAbilityUntilEndOfTurn(ForwardTarget target, String abilityText) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(target);
				if (card == null) return;
				grantSelfFieldAbilityUntilEndOfTurn(card, abilityText);
			}
			@Override public void grantAutoAbilityPermanently(ForwardTarget target, String abilityText) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(target);
				if (card == null) return;
				grantSelfAutoAbilityPermanently(card, abilityText);
			}
			@Override public void grantAutoAbilityUntilEndOfTurn(ForwardTarget target, String abilityText) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(target);
				if (card == null) return;
				grantSelfAutoAbilityUntilEndOfTurn(card, abilityText);
			}
			@Override public void boostTargetWhileWardenOnField(ForwardTarget target, CardData warden,
					int amount, EnumSet<CardData.Trait> traits,
					boolean shieldFromSummons, boolean shieldFromAbilities) {
				if (target.zone() != ForwardTarget.CardZone.FORWARD || warden == null) return;
				CardData card = mw.autoAbilityTriggers.fieldCardData(target);
				if (card == null) return;
				boolean tgtP1 = target.isP1();
				if (amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(tgtP1)
						|| mw.oppForwardSelfBoostSuppressedFor(tgtP1))) {
					logEntry((tgtP1 ? "" : "[P2] ") + card.name()
							+ " — power boost suppressed (opponent's field ability)");
					amount = 0;
				}
				// Recorded as the delta this grant actually contributes, which is what makes the
				// withdrawal on the warden's departure exact: a trait or shield the card already
				// held from elsewhere is not this grant's to take back.
				if (amount > 0) mw.permanentPowerBoost.merge(card, amount, Integer::sum);
				EnumSet<CardData.Trait> added = EnumSet.noneOf(CardData.Trait.class);
				if (!traits.isEmpty()) {
					EnumSet<CardData.Trait> held = mw.permanentTraits
							.computeIfAbsent(card, k -> EnumSet.noneOf(CardData.Trait.class));
					for (CardData.Trait tr : traits) if (held.add(tr)) added.add(tr);
				}
				boolean addedSummons   = shieldFromSummons
						&& mw.permanentCannotBeChosenBySummons.add(card);
				boolean addedAbilities = shieldFromAbilities
						&& mw.permanentCannotBeChosenByAbilities.add(card);
				mw.wardenHeldGrants.add(new MainWindow.WardenHeldGrant(
						warden, card, amount, added, addedSummons, addedAbilities));
				List<String> parts = new ArrayList<>();
				if (amount > 0)       parts.add("+" + amount + " power");
				if (!traits.isEmpty()) parts.add(ActionResolver.traitNamesOnly(traits));
				if (shieldFromSummons || shieldFromAbilities)
					parts.add("cannot be chosen by your opponent's "
							+ (shieldFromSummons && shieldFromAbilities ? "Summons or abilities"
									: shieldFromSummons ? "Summons" : "abilities"));
				logEntry((tgtP1 ? "" : "[P2] ") + card.name() + " gains " + String.join(" and ", parts)
						+ " for as long as " + warden.name() + " is on the field");
				if (tgtP1) mw.refreshP1ForwardSlot(target.idx()); else mw.refreshP2ForwardSlot(target.idx());
			}
			@Override public void boostSourceWhileWardenOnField(CardData source, ForwardTarget warden,
					int amount, EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				if (source == null || warden == null) return;
				CardData wardenCard = mw.autoAbilityTriggers.fieldCardData(warden);
				if (wardenCard == null) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) != Priming.acting(source)) continue;
					boostTargetWhileWardenOnField(
							new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD),
							wardenCard, amount, traits, false, false);
					return;
				}
			}
			@Override public void boostTargetPermanently(ForwardTarget target, int amount,
					EnumSet<CardData.Trait> traits) {
				// A Monster's traits are read in every row it acts from (7-006R Varuna's Brave). Its power
				// is not: nothing reads permanentPowerBoost there, so a boost recorded would never show.
				if (target.zone() == ForwardTarget.CardZone.MONSTER && !traits.isEmpty()) {
					List<CardData> mons = target.isP1() ? mw.p1MonsterCards : mw.p2MonsterCards;
					if (target.idx() < 0 || target.idx() >= mons.size()) return;
					CardData mon = mons.get(target.idx());
					mw.permanentTraits.computeIfAbsent(mon, k -> EnumSet.noneOf(CardData.Trait.class)).addAll(traits);
					logEntry((target.isP1() ? "" : "[P2] ") + mon.name() + " gains "
							+ ActionResolver.traitNamesOnly(traits) + " (does not end at end of turn)");
					mw.refreshFieldSlotFor(mon, target.isP1());
					return;
				}
				if (target.zone() != ForwardTarget.CardZone.FORWARD) return;
				boolean tgtP1 = target.isP1();
				List<CardData> fwds = tgtP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				int idx = target.idx();
				if (idx < 0 || idx >= fwds.size()) return;
				CardData card = fwds.get(idx);
				// Only the increase is stopped (rule 2.3); a trait granted beside it still lands.
				if (amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(tgtP1)
						|| mw.oppForwardSelfBoostSuppressedFor(tgtP1))) {
					logEntry((tgtP1 ? "" : "[P2] ") + card.name()
							+ " — power boost suppressed (opponent's field ability)");
					if (traits.isEmpty()) return;
					amount = 0;
				}
				// merge/addAll, not put — the grant outlasts the turn, so a repeat application finds
				// the earlier one still standing and has to stack on it (Ellone 27-020R).
				if (amount > 0) mw.permanentPowerBoost.merge(card, amount, Integer::sum);
				if (!traits.isEmpty())
					mw.permanentTraits.computeIfAbsent(card, k -> EnumSet.noneOf(CardData.Trait.class))
							.addAll(traits);
				logEntry((tgtP1 ? "" : "[P2] ") + card.name() + " gains "
						+ (amount > 0 ? "+" + amount + " power" : "")
						+ (amount > 0 && !traits.isEmpty() ? " and " : "")
						+ (traits.isEmpty() ? "" : ActionResolver.traitNamesOnly(traits))
						+ " (does not end at end of turn)");
				if (tgtP1) mw.refreshP1ForwardSlot(idx); else mw.refreshP2ForwardSlot(idx);
			}
			@Override public void setOppForwardsCannotBlockInferiorPowerThisTurn() {
				if (isP1()) mw.p2Turn.forwardCannotBlockInferiorPower = true;
				else        mw.p1Turn.forwardCannotBlockInferiorPower = true;
				logEntry("Effect: Opponent Forwards cannot block Forwards with power inferior to their own this turn");
			}
			@Override public void barForwardsThisTurn(boolean fromAttacking, int cost, String costCmp) {
				mw.forwardBansThisTurn.add(new MainWindow.ForwardBan(fromAttacking, cost, costCmp));
			}
			@Override public void setAllForwardsCannotBeBlockedByHigherCostThisTurn() {
				mw.allForwardsCannotBeBlockedByHigherCostThisTurn = true;
			}
			@Override public void setOppFwdPowerBoostSuppressedThisTurn() {
				if (isP1()) mw.p2Turn.fwdBoostSuppressedThisTurn = true;
				else        mw.p1Turn.fwdBoostSuppressedThisTurn = true;
				logEntry("Effect: Opponent Forwards cannot have their power increased this turn");
			}
			@Override public void oppForwardsLoseAllAbilitiesUntilEndOfTurn() {
				List<CardData> oppFwds = isP1() ? mw.p2ForwardCards : mw.p1ForwardCards;
				for (CardData fwd : oppFwds) {
					if (mw.lostAbilitiesCards.add(fwd)) {
						mw.endOfTurnEffects.add(ctx -> mw.lostAbilitiesCards.remove(fwd));
					}
				}
				logEntry("Effect: All opponent Forwards lose all abilities until end of turn");
			}
			@Override public void opponentCharactersLoseAllAbilitiesUntilEndOfTurn(
					boolean inclForwards, boolean inclBackups, boolean inclMonsters,
					Set<String> excludedElements) {
				List<CardData> swept = new ArrayList<>();
				if (inclForwards) swept.addAll(isP1 ? mw.p2ForwardCards : mw.p1ForwardCards);
				if (inclMonsters) swept.addAll(isP1 ? mw.p2MonsterCards : mw.p1MonsterCards);
				if (inclBackups)
					for (CardData c : (isP1 ? mw.p2BackupCards : mw.p1BackupCards))
						if (c != null) swept.add(c);
				int silenced = 0;
				for (CardData c : swept) {
					if (sparedByElement(c, excludedElements)) {
						logEntry(c.name() + " is spared — its Element is excluded");
						continue;
					}
					silenced++;
					if (!mw.lostAbilitiesCards.add(c)) continue;
					mw.endOfTurnEffects.add(ctx -> mw.lostAbilitiesCards.remove(c));
					logEntry(c.name() + " loses all its abilities until end of turn");
				}
				if (silenced == 0) logEntry("No opposing Characters to silence");
			}
			@Override public void targetLoseCategoriesUntilEndOfTurn(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				if (mw.categoriesLostCards.add(card))
					mw.endOfTurnEffects.add(ctx -> mw.categoriesLostCards.remove(card));
				logEntry("Effect: " + card.name() + " loses all its Categories until end of turn");
			}
			/** {@link MainWindow#meetsCategoryFilter}: a card on the field may have lost its Categories. */
			private boolean meetsCategoryFilter(CardData card, String categoryFilter) {
				return mw.meetsCategoryFilter(card, categoryFilter);
			}
			@Override public void targetLoseAllAbilitiesUntilEndOfTurn(ForwardTarget t) {
				List<CardData> fwds = t.isP1() ? mw.p1ForwardCards : mw.p2ForwardCards;
				if (t.idx() < 0 || t.idx() >= fwds.size()) return;
				CardData card = fwds.get(t.idx());
				if (mw.lostAbilitiesCards.add(card)) {
					mw.endOfTurnEffects.add(ctx -> mw.lostAbilitiesCards.remove(card));
				}
				logEntry("Effect: " + card.name() + " loses all abilities until end of turn");
			}
			@Override public void targetLoseAllAbilitiesPermanently(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				// No end-of-turn removal registered, unlike the sibling above: the effect outlasts
				// the turn. clearPermanentGrants drops it when the card leaves the field.
				mw.lostAbilitiesCards.add(card);
				logEntry((t.isP1() ? "" : "[P2] ") + card.name() + " loses all its abilities");
			}
			@Override public void opponentCharactersLoseJobsUntilEndOfTurn(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters) {
				List<CardData> stripped = new ArrayList<>();
				if (inclForwards) stripped.addAll(isP1 ? mw.p2ForwardCards : mw.p1ForwardCards);
				if (inclMonsters) stripped.addAll(isP1 ? mw.p2MonsterCards : mw.p1MonsterCards);
				if (inclBackups)
					for (CardData c : (isP1 ? mw.p2BackupCards : mw.p1BackupCards))
						if (c != null) stripped.add(c);
				for (CardData c : stripped) {
					if (!mw.jobsLostCards.add(c)) continue;
					mw.endOfTurnEffects.add(ctx -> mw.jobsLostCards.remove(c));
					logEntry(c.name() + " loses its Jobs until end of turn");
				}
				if (stripped.isEmpty()) logEntry("No opposing Characters to strip Jobs from");
			}

			@Override public void selfLoseAllAbilitiesUntilEndOfTurn(CardData source) {
				if (source == null) return;
				if (mw.lostAbilitiesCards.add(source))
					mw.endOfTurnEffects.add(ctx -> mw.lostAbilitiesCards.remove(source));
				logEntry("Effect: " + source.name() + " loses all abilities until end of turn");
			}

			@Override public void targetLoseAllAbilitiesWhileWardenOnField(ForwardTarget t, CardData warden) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null || warden == null) return;
				mw.abilitiesStrippedWhileWardenOnField.put(card, warden);
				logEntry("Effect: " + card.name() + " loses all abilities while "
						+ warden.name() + " is on the field");
			}

			@Override public void targetDoesNotActivateWhileWardenOnField(ForwardTarget t, CardData warden) {
				// fieldCardData, not targetCard: the chosen card is a Backup on Vincent 16-024H and a
				// Forward on Unei 5-027R, and only this accessor answers for every row.
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null || warden == null) return;
				mw.nonActivatingWhileWardenOnField.put(card, warden);
				logEntry("Effect: " + card.name() + " does not activate during its controller's"
						+ " Active Phase while " + warden.name() + " is on the field");
			}

			@Override public void sourceDoesNotActivateWhileWardenOnField(CardData source, CardData warden) {
				// No field lookup on either side: both cards are already in hand -- the source is the
				// printing that resolved the trigger, and the warden is the instance the play moved
				// out of the Break Zone. The same map the target-side lock writes, keyed the same
				// way, so blockedFromActivating and its staleness rule serve this with no change.
				if (source == null || warden == null) return;
				mw.nonActivatingWhileWardenOnField.put(source, warden);
				logEntry("Effect: " + source.name() + " does not activate during your Active Phase"
						+ " while " + warden.name() + " is on the field");
			}

			@Override public void sourceSkipsNextActivePhase(CardData source) {
				if (source == null) return;
				mw.skipNextActivePhaseFor(source);
				logEntry("Effect: " + source.name() + " will not activate during your next Active Phase");
			}
			@Override public void skipOpponentMainPhasesNextTurn() {
				mw.addPhaseSkip(!isP1, GameState.GamePhase.MAIN_1);
				mw.addPhaseSkip(!isP1, GameState.GamePhase.MAIN_2);
			}
			@Override public void skipOpponentAttackPhaseNextTurn() {
				mw.addPhaseSkip(!isP1, GameState.GamePhase.ATTACK);
			}

			@Override public boolean wasElementCpPaid(String element) {
				return element != null && mw.lastCastPaymentElements.stream()
						.anyMatch(e -> e.equalsIgnoreCase(element));
			}
			@Override public void setP1ForwardMustBlock(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) mw.p1MustBlock.add(mw.p1ForwardCards.get(idx));
			}
			@Override public void setP2ForwardMustBlock(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) mw.p2MustBlock.add(mw.p2ForwardCards.get(idx));
			}
			@Override public void setP1ForwardCannotAttack(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) mw.p1CannotAttack.add(mw.p1ForwardCards.get(idx));
			}
			@Override public void setP2ForwardCannotAttack(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) mw.p2CannotAttack.add(mw.p2ForwardCards.get(idx));
			}
			@Override public void setP1ForwardMustAttack(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) mw.p1MustAttack.add(mw.p1ForwardCards.get(idx));
			}
			@Override public void setP2ForwardMustAttack(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) mw.p2MustAttack.add(mw.p2ForwardCards.get(idx));
			}
			@Override public void setP1ForwardCannotAttackPersistent(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size())
					mw.p1CannotAttackPersistent.add(mw.p1ForwardCards.get(idx));
			}
			@Override public void setP2ForwardCannotAttackPersistent(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size())
					mw.p2CannotAttackPersistent.add(mw.p2ForwardCards.get(idx));
			}
			@Override public void setP1ForwardCannotAttackOrBlockPersistent(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) {
					CardData card = mw.p1ForwardCards.get(idx);
					mw.p1CannotAttackPersistent.add(card);
					mw.p1CannotBlockPersistent.add(card);
				}
			}
			@Override public void setP2ForwardCannotAttackOrBlockPersistent(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) {
					CardData card = mw.p2ForwardCards.get(idx);
					mw.p2CannotAttackPersistent.add(card);
					mw.p2CannotBlockPersistent.add(card);
				}
			}
			@Override public void setTargetCannotAttackOrBlockThisTurn(ForwardTarget t) {
				CardData card = targetCard(t);
				if (card == null) return;
				// The target names the side the Character sits on, which is the side whose end
				// phase clears the restriction.
				if (t.isP1()) { mw.p1CannotAttack.add(card); mw.p1CannotBlock.add(card); }
				else          { mw.p2CannotAttack.add(card); mw.p2CannotBlock.add(card); }
				logEntry(card.name() + " cannot attack or block this turn");
			}
			@Override public void setTargetCannotUseActionAbilitiesThisTurn(ForwardTarget t) {
				CardData card = targetCard(t);
				if (card == null) return;
				mw.cannotUseActionAbilitiesThisTurn.add(card);
				logEntry(card.name() + " cannot use action abilities this turn");
			}

	// =========================================================================================
	// Returning Forwards to hand and deck
	// =========================================================================================
			@Override public void returnP1ForwardToHand(int idx) {
				if (!isP1 && idx >= 0 && idx < mw.p1ForwardCards.size()) {
					CardData c = p1Forward(idx);
					if (leaveFieldProtected(c, true)) return;
					if (ActionResolver.hasCannotBeReturnedToHandByOppFieldAbility(c, mw.damageReceivedBy(true))
							|| mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP)
							|| mw.charactersProtectedFromOppReturnToHand(true)) {
						logEntry(c.name() + " cannot be returned to its owner's hand by opponent's effects");
						return;
					}
				}
				mw.returnP1ForwardToHand(idx);
			}
			@Override public void returnP2ForwardToHand(int idx) {
				if (isP1 && idx >= 0 && idx < mw.p2ForwardCards.size()) {
					CardData c = mw.p2ForwardCards.get(idx);
					if (leaveFieldProtected(c, false)) return;
					if (ActionResolver.hasCannotBeReturnedToHandByOppFieldAbility(c, mw.damageReceivedBy(false))
							|| mw.effectiveP2HasTrait(idx, CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP)
							|| mw.charactersProtectedFromOppReturnToHand(false)) {
						logEntry("[P2] " + c.name() + " cannot be returned to its owner's hand by opponent's effects");
						return;
					}
				}
				mw.returnP2ForwardToHand(idx);
			}
			@Override public boolean askTopOrBottom(String cardName) {
				// Option 0 is the top. Closing the dialog is read as the top too, as it always was.
				int pick = mw.decideOption(isP1, 2,
						"Waiting for your opponent to place " + cardName + " on their deck...",
						() -> {
							Object[] options = { "Top", "Bottom" };
							int result = JOptionPane.showOptionDialog(mw.frame,
									"Place " + cardName + " at the top or bottom of the deck?",
									"Choose Deck Position",
									JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE,
									null, options, options[0]);
							return result == 1 ? 1 : 0;
						},
						() -> {
							logEntry("[AI] places " + cardName + " on top of the deck");
							return 0;
						});
				return pick != 1;
			}
			@Override public int selectNumber(int min, int max, String prompt) {
				NumberUse use = numberUseAdvice;
				numberUseAdvice = null;
				OptionalInt advised = numberAdvice;
				numberAdvice = OptionalInt.empty();
				// Sent as the distance from min, a position in the range the dialog offered.
				int pick = mw.decideOption(isP1, max - min + 1,
						"Waiting for your opponent to choose a number...",
						() -> mw.showNumberSelectDialog(prompt, min, max) - min,
						() -> {
							Integer aimed = mw.aiAimedNumber;
							mw.aiAimedNumber = null;
							int n = aimed != null && aimed >= min && aimed <= max ? aimed
									: advised.isPresent() ? Math.max(min, Math.min(max, advised.getAsInt()))
									: use == null ? max : aiNumberFor(use, min, max);
							logEntry("[AI] selected " + n + " (" + prompt + ")");
							return n - min;
						});
				return pick < 0 ? min : min + pick;
			}

			@Override public void adviseNumberUse(NumberUse use) { numberUseAdvice = use; }

			@Override public void adviseNumber(OptionalInt number) { numberAdvice = number == null ? OptionalInt.empty() : number; }

			@Override public OptionalInt aiOpposingWorthHarming(String effectText, CardData source) {
				TargetSpec spec = isP1 ? null : ActionResolver.targetSpec(effectText, source);
				int damage = ActionResolver.chooseTargetDamageAmount(effectText);
				if (spec == null || spec.zone() != null || damage <= 0 && ActionResolver.aiTargetStateOf(effectText) == null) return OptionalInt.empty();
				return OptionalInt.of((int) eligibleCharacters(spec).stream().filter(t -> t.isP1() != isP1)
						.filter(t -> damage > 0 ? mw.damageResolver.breaksTaker(t, damage) && !mw.damageResolver.breaksTaker(t, 0)
								: !(isDull(t) && mw.fieldSlotFrozenAt(t))).count());
			}

			/**
			 * The CPU's number for {@code use}: the cost that catches the most opposing Forwards net
			 * of its own, by power where that ties; or the cost of its known deck top, else the
			 * commonest cost left in its deck.
			 */
			private int aiNumberFor(NumberUse use, int min, int max) {
				long[] score = new long[max - min + 1];
				if (use == NumberUse.COST_OF_OWN_DECK_TOP) {
					CardData top = mw.gameState.knownDeckTop(isP1);
					if (top != null && top.cost() >= min && top.cost() <= max) return top.cost();
					for (CardData c : isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck())
						if (c.cost() >= min && c.cost() <= max) score[c.cost() - min]++;
				} else {
					for (boolean side : new boolean[] { true, false }) {
						if (side == isP1 && use == NumberUse.COST_OF_OPPONENT_FORWARDS) continue;
						List<CardData> fwds = side ? mw.p1ForwardCards : mw.p2ForwardCards;
						for (int i = 0; i < fwds.size(); i++) {
							int cost = fwds.get(i).cost();
							if (cost < min || cost > max) continue;
							long worth = 1_000_000L
									+ (side ? mw.effectiveP1ForwardPower(i) : mw.effectiveP2ForwardPower(i));
							score[cost - min] += side == isP1 ? -worth : worth;
						}
					}
				}
				int best = score.length - 1;
				for (int i = score.length - 2; i >= 0; i--) if (score[i] > score[best]) best = i;
				return min + best;
			}
			@Override public int opponentSelectsNumber(int min, int max, String prompt) {
				int pick = mw.decideOption(!isP1, max - min + 1,
						"Waiting for your opponent to choose a number...",
						() -> mw.showNumberSelectDialog(prompt, min, max) - min,
						() -> {
							int n = mostCommonForwardCost(isP1, min, max);
							logEntry("[AI] selected " + n + " (" + prompt + ")");
							return n - min;
						});
				return pick < 0 ? min : min + pick;
			}

			/** The cost most Forwards on {@code seatIsP1}'s side share, within range; {@code min} if none. */
			private int mostCommonForwardCost(boolean seatIsP1, int min, int max) {
				Map<Integer, Integer> freq = new HashMap<>();
				for (CardData c : seatIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards)
					if (c.cost() >= min && c.cost() <= max) freq.merge(c.cost(), 1, Integer::sum);
				return freq.entrySet().stream()
						.max(Map.Entry.comparingByValue())
						.map(Map.Entry::getKey)
						.orElse(min);
			}
			@Override public int selectPowerAmount(int maxAmount, String prompt) {
				ForwardTarget lossAt = aiLossAimedAt;
				aiLossAimedAt = null;
				// The dialog steps in thousands from 0, so the answer is how many steps.
				int steps = Math.max(0, maxAmount / 1000);
				int pick = mw.decideOption(isP1, steps + 1,
						"Waiting for your opponent to choose an amount...",
						() -> mw.showPowerAmountDialog(maxAmount, prompt) / 1000,
						() -> {
							int taken = lossAt == null ? steps : IntStream.rangeClosed(1, steps)
									.filter(k -> mw.fieldForwardBreakableBy(lossAt.isP1(), lossAt.zone(), lossAt.idx(), k * 1000)).findFirst().orElse(0);
							logEntry("[AI] selected " + taken * 1000 + " (" + prompt + ")");
							return taken;
						});
				return pick < 0 ? 0 : pick * 1000;
			}

			@Override public List<Integer> divideDamageAmount(int damage, String prompt, List<CardData> cards) {
				// The amounts themselves cross, one per card in the order given. Both clients build
				// that list from the same targets, and what makes an answer legal is that it hands
				// out exactly the damage there is — no per-card check could say that.
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.OPTION)
						.prompting("Waiting for your opponent to divide the damage...")
						.locally(() -> mw.showDivideDamageDialog(damage, prompt, cards))
						.byCpu(() -> aiDivideDamage(damage, cards))
						.legalWhen(a -> a.size() == cards.size() && a.stream().allMatch(n -> n >= 0)
										&& a.stream().mapToInt(Integer::intValue).sum() == damage,
								"the " + damage + " damage is not divided among the " + cards.size() + " cards"));
				if (answer.size() == cards.size()) return answer;
				// Nothing usable came back. Everything on the first card is at least a division.
				List<Integer> fallback = new ArrayList<>(Collections.nCopies(cards.size(), 0));
				if (!fallback.isEmpty()) fallback.set(0, damage);
				return fallback;
			}

			/**
			 * The AI's division: enough to break each card in turn, weakest first, and whatever is
			 * left over onto the last card it reached. Printed power, since the card is all this
			 * question is handed.
			 */
			private List<Integer> aiDivideDamage(int damage, List<CardData> cards) {
				List<Integer> out = new ArrayList<>(Collections.nCopies(cards.size(), 0));
				if (cards.isEmpty()) return out;
				List<Integer> order = new ArrayList<>();
				for (int i = 0; i < cards.size(); i++) order.add(i);
				order.sort(Comparator.comparingInt(i -> cards.get(i) == null ? 0 : cards.get(i).power()));
				int left = damage, last = order.get(0);
				for (int i : order) {
					if (left <= 0) break;
					int power = cards.get(i) == null ? 0 : cards.get(i).power();
					int need  = Math.max(1000, (power + 999) / 1000 * 1000);
					int give  = Math.min(left, need);
					out.set(i, give);
					left -= give;
					last = i;
				}
				out.set(last, out.get(last) + left);
				return out;
			}
			@Override public void returnP1ForwardToDeckBottom(int idx)   { mw.returnP1ForwardToDeck(idx, true);  }
			@Override public void returnP2ForwardToDeckBottom(int idx)   { mw.returnP2ForwardToDeck(idx, true);  }
			@Override public void returnP1ForwardToDeckTop(int idx)      { mw.returnP1ForwardToDeck(idx, false); }
			@Override public void returnP2ForwardToDeckTop(int idx)      { mw.returnP2ForwardToDeck(idx, false); }
			@Override public void putBackupTargetOnDeck(ForwardTarget t, boolean toBottom) {
				mw.returnBackupToDeck(t.isP1(), t.idx(), toBottom);
			}
			@Override public void returnP1ForwardUnderDeckTop(int idx, int position) { mw.returnP1ForwardUnderDeckTop(idx, position); }
			@Override public void returnP2ForwardUnderDeckTop(int idx, int position) { mw.returnP2ForwardUnderDeckTop(idx, position); }

	// =========================================================================================
	// Deck search
	// =========================================================================================
			@Override public boolean searchDeckForCard(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons,
					int costVal, String costCmp, String cardNameFilter, String jobFilter,
					String categoryFilter, String elementFilter, String excludeName, String excludeElem,
					String destination, int count, boolean entersDull, CardData.Trait requireTrait) {
				return mw.searchDeckForCard(isP1, inclForwards, inclBackups, inclMonsters, inclSummons,
						costVal, costCmp, cardNameFilter, jobFilter, categoryFilter, elementFilter, excludeName, excludeElem, destination, count, entersDull, requireTrait);
			}

			@Override public List<CardData> searchDeckForCardCollecting(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons,
					int costVal, String costCmp, String cardNameFilter, String jobFilter,
					String categoryFilter, String elementFilter, String excludeName, String excludeElem,
					String destination, int count, boolean entersDull, CardData.Trait requireTrait) {
				return mw.searchDeckCollecting(() -> mw.searchDeckForCard(isP1, inclForwards, inclBackups,
						inclMonsters, inclSummons, costVal, costCmp, cardNameFilter, jobFilter, categoryFilter,
						elementFilter, excludeName, excludeElem, destination, count, entersDull, requireTrait));
			}

			@Override public boolean searchDeckForCardWithPower(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons,
					int costVal, String costCmp, int powerVal, String powerCmp,
					String cardNameFilter, String jobFilter, String categoryFilter,
					String elementFilter, String excludeName, String excludeElem,
					String destination, int count, boolean entersDull, CardData.Trait requireTrait) {
				return mw.searchDeckForCardWithPower(isP1, inclForwards, inclBackups, inclMonsters,
						inclSummons, costVal, costCmp, powerVal, powerCmp, cardNameFilter, jobFilter,
						categoryFilter, elementFilter, excludeName, excludeElem, destination, count,
						entersDull, requireTrait);
			}

			@Override public boolean searchDeckForCardWithRiders(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons,
					int costVal, String costCmp, String cardNameFilter, String jobFilter,
					String categoryFilter, String elementFilter, String excludeName, String excludeElem,
					String destination, int count, boolean entersDull, CardData.Trait requireTrait,
					PickGate gate, boolean suppressAutoAbilities, int maxTotalCost, boolean exactCount) {
				return mw.searchDeckForCardWithRiders(isP1, inclForwards, inclBackups, inclMonsters, inclSummons,
						costVal, costCmp, cardNameFilter, jobFilter, categoryFilter, elementFilter, excludeName,
						excludeElem, destination, count, entersDull, requireTrait, gate, suppressAutoAbilities,
						maxTotalCost, exactCount);
			}
			@Override public boolean searchDeckForNamedCardWithJob(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons,
					int costVal, String costCmp, String cardNameFilter, String jobFilter,
					String elementFilter, String excludeName, String excludeElem,
					String destination, int count, boolean entersDull, CardData.Trait requireTrait) {
				return mw.searchDeckForNamedCardWithJob(isP1, inclForwards, inclBackups, inclMonsters, inclSummons,
						costVal, costCmp, cardNameFilter, jobFilter, elementFilter, excludeName, excludeElem, destination, count, entersDull, requireTrait);
			}
			@Override public boolean searchDeckForJobInCategory(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons,
					int costVal, String costCmp, String jobFilter, String categoryFilter,
					String elementFilter, String excludeName, String excludeElem,
					String destination, int count, boolean entersDull, CardData.Trait requireTrait) {
				return mw.searchDeckForJobInCategory(isP1, inclForwards, inclBackups, inclMonsters, inclSummons,
						costVal, costCmp, jobFilter, categoryFilter, elementFilter, excludeName, excludeElem,
						destination, count, entersDull, requireTrait);
			}
			@Override public boolean searchDeckForNamedCardOrType(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons, int costVal, String costCmp,
					String cardName, String destination, int count) {
				return mw.searchDeckForNamedCardOrType(isP1, inclForwards, inclBackups, inclMonsters, inclSummons,
						costVal, costCmp, cardName, destination, count);
			}
			@Override public void searchDeckJobAndTypeDontShareElements(String jobFilter, String typeName) {
				mw.searchDeckJobAndTypeDontShareElements(isP1, jobFilter, typeName);
			}
			@Override public void searchDeckElementOrCategoryCharsDifferentCost(String element, String category) {
				mw.searchDeckElementOrCategoryCharsDifferentCost(isP1, element, category);
			}
			@Override public void searchDeckNElementSummonsDifferentCost(int count, String element) {
				mw.searchDeckNElementSummonsDifferentCost(isP1, count, element);
			}

			@Override public void playAllByNameFromOwnBreakZoneDull(String cardName, boolean dull) {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> named = new ArrayList<>();
				for (int i = bz.size() - 1; i >= 0; i--)
					if (meetsCardNameFilter(bz.get(i), cardName)) named.add(bz.get(i));
				for (CardData card : named) {
					// Asked card by card, so a second copy of a name finds the first one already there.
					if (cannotEnterField(card, isP1, false, "Break Zone")) continue;
					bz.removeIf(c -> c == card);
					mw.entryOrigin.put(card, MainWindow.EntryOrigin.BREAK_ZONE);
					logEntry(card.name() + " played from Break Zone → field" + (dull ? " dull" : ""));
					placeOnField(card, isP1);
					if (dull) dullSlotHolding(card, isP1);
				}
				if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
			}

			@Override public void returnSourceFromBreakZoneToHand(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				Boolean ownerIsP1 = mw.gameState.getIdentity().get(source);
				if (ownerIsP1 == null) return;
				List<CardData> bz = ownerIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				for (int i = bz.size() - 1; i >= 0; i--) {
					if (bz.get(i) != source) continue;
					bz.remove(i);
					(ownerIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(source);
					logEntry((ownerIsP1 ? "" : "[P2] ") + source.name() + " → hand from Break Zone");
					if (ownerIsP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
					else           { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
					mw.noteAddedToHand(source, ownerIsP1, true);
					mw.notifyCardsAddedToHandFromBreakZone(ownerIsP1);
					return;
				}
			}

			@Override public boolean returnSourceFromBreakZoneToField(CardData source, boolean dull) {
				if (isMovedOwnCard(source)) return false;
				if (source == null) return false;
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				// Identity, not name: the trigger names the copy that just left the field, and a
				// twin already in the Break Zone is a different card that stays where it is.
				int at = -1;
				for (int i = bz.size() - 1; i >= 0 && at < 0; i--) if (bz.get(i) == source) at = i;
				if (at < 0 || cannotEnterField(source, isP1, false, "Break Zone")) return false;
				CardData card = bz.remove(at);
				mw.entryOrigin.put(card, MainWindow.EntryOrigin.BREAK_ZONE);
				logEntry(card.name() + " returned from Break Zone → field" + (dull ? " dull" : ""));
				placeOnField(card, isP1);
				if (dull) dullSlotHolding(card, isP1);
				if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				return true;
			}

			@Override public void playSourceFromBreakZoneOntoOpponentField(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				// Identity, as in the sibling above: the trigger names the copy that just left the
				// field, not every card of that name sitting in the zone.
				int at = -1;
				for (int i = bz.size() - 1; i >= 0 && at < 0; i--) if (bz.get(i) == source) at = i;
				if (at < 0 || cannotEnterField(source, !isP1, false, "Break Zone")) return;
				CardData card = bz.remove(at);
				mw.entryOrigin.put(card, MainWindow.EntryOrigin.BREAK_ZONE);
				logEntry(card.name() + " played from Break Zone → opponent's field");
				placeOnField(card, !isP1);
				if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
			}


	// =========================================================================================
	// Returning Backups and Monsters
	// =========================================================================================
			@Override public void returnP1BackupToHand(int idx) {
				CardData c = idx >= 0 && idx < mw.p1BackupCards.length ? mw.p1BackupCards[idx] : null;
				if (!isP1 && c != null && characterReturnToHandProtected(c, true)) return;
				mw.returnP1BackupToHand(idx);
			}
			@Override public void returnP2BackupToHand(int idx) {
				CardData c = idx >= 0 && idx < mw.p2BackupCards.length ? mw.p2BackupCards[idx] : null;
				if (isP1 && c != null && characterReturnToHandProtected(c, false)) return;
				mw.returnP2BackupToHand(idx);
			}
			@Override public void returnP1MonsterToHand(int idx) {
				CardData c = idx >= 0 && idx < mw.p1MonsterCards.size() ? mw.p1MonsterCards.get(idx) : null;
				if (!isP1 && c != null && characterReturnToHandProtected(c, true)) return;
				mw.returnP1MonsterToHand(idx);
			}
			@Override public void returnP2MonsterToHand(int idx) {
				CardData c = idx >= 0 && idx < mw.p2MonsterCards.size() ? mw.p2MonsterCards.get(idx) : null;
				if (isP1 && c != null && characterReturnToHandProtected(c, false)) return;
				mw.returnP2MonsterToHand(idx);
			}

			/**
			 * True when {@code card} (a backup or monster controlled by {@code targetIsP1}) is protected
			 * from being returned to hand by the acting opponent — via its own named field ability or a
			 * controller-wide "Characters you control cannot be returned…" field card. Logs when protected.
			 */
			/**
			 * True when {@code card}, controlled by {@code targetIsP1}, may not leave the field
			 * because this context's effect belongs to the other player. Logs when it applies, so
			 * every exit point reports the block the same way.
			 */
			private boolean leaveFieldProtected(CardData card, boolean targetIsP1) {
				if (!mw.isProtectedFromLeavingField(card, targetIsP1, isP1)) return false;
				logEntry((targetIsP1 ? "" : "[P2] ") + card.name()
						+ " cannot leave the field due to your opponent's Summons or abilities");
				return true;
			}

			private boolean characterReturnToHandProtected(CardData card, boolean targetIsP1) {
				if (leaveFieldProtected(card, targetIsP1)) return true;
				if (ActionResolver.hasCannotBeReturnedToHandByOppFieldAbility(card, mw.damageReceivedBy(targetIsP1))
						|| mw.charactersProtectedFromOppReturnToHand(targetIsP1)) {
					logEntry((targetIsP1 ? "" : "[P2] ") + card.name()
							+ " cannot be returned to its owner's hand by opponent's effects");
					return true;
				}
				return false;
			}


	// =========================================================================================
	// Combat: attacking, blocking, breaking and removal
	// =========================================================================================
			@Override public boolean isP1ForwardAttacking(int idx) { return mw.isForwardAttacking(true, idx); }
			@Override public boolean isP2ForwardAttacking(int idx) { return mw.isForwardAttacking(false, idx); }
			@Override public boolean isP1ForwardBlocking(int idx)  { return mw.isForwardBlocking(true, idx); }
			@Override public boolean isP2ForwardBlocking(int idx)  { return mw.isForwardBlocking(false, idx); }

			@Override public void breakBlockingForward() {
				if (isP1) {
					// P1's card was blocked — the blocking Forward is on P2's side
					if (mw.p2BlockingIdx >= 0 && mw.p2BlockingIdx < mw.p2ForwardCards.size())
						breakP2Forward(mw.p2BlockingIdx);
				} else {
					// P2's card was blocked — the blocking Forward is on P1's side
					if (mw.p1BlockingIdx >= 0 && mw.p1BlockingIdx < mw.p1ForwardCards.size())
						breakP1Forward(mw.p1BlockingIdx);
				}
			}

			@Override public void breakForwardBlockingAttacker(String attackerName) {
				int idx = combatBlockerIdxForAttacker(attackerName, isP1);
				if (idx < 0) return;
				if (isP1) {
					if (idx < mw.p2ForwardCards.size()) breakP2Forward(idx);
				} else {
					if (idx < mw.p1ForwardCards.size()) breakP1Forward(idx);
				}
			}

			@Override public void breakP1Forward(int idx) {
				if (idx >= 0 && idx < mw.p1ForwardCards.size()) {
					if (mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN)) {
						logEntry(mw.p1ForwardCards.get(idx).name() + " cannot be broken");
						return;
					}
					if (breakRefused(new ForwardTarget(true, idx, ForwardTarget.CardZone.FORWARD))) return;
				}
				mw.breakP1Forward(idx);
			}
			@Override public void breakP2Forward(int idx) {
				if (idx >= 0 && idx < mw.p2ForwardCards.size()) {
					if (mw.effectiveP2HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN)) {
						logEntry("[P2] " + mw.p2ForwardCards.get(idx).name() + " cannot be broken");
						return;
					}
					if (breakRefused(new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD))) return;
				}
				mw.breakP2Forward(idx);
			}

			@Override public void removeP1ForwardFromGame(int idx) {
				if (idx >= mw.p1ForwardCards.size()) return;
				mw.lastRemovedFromGameCardCost  = p1Forward(idx).cost();
				mw.lastRemovedFromGameCardPower = p1Forward(idx).power();
				logEntry(p1Forward(idx).name() + " → Removed From Game");
				mw.startRfpAnim(idx, true);
				// Straight to the removed-from-game zone. This used to break the Forward and then move
				// it out of the Break Zone, so every removal fired the card's own "put into the Break
				// Zone" triggers and counted as a Forward broken this turn.
				mw.suppressNextBreakAnim = true;
				mw.removeP1ForwardToRfg(idx);
			}

			@Override public void removeP2ForwardFromGame(int idx) {
				if (idx >= mw.p2ForwardCards.size()) return;
				mw.lastRemovedFromGameCardCost  = mw.p2ForwardCards.get(idx).cost();
				mw.lastRemovedFromGameCardPower = mw.p2ForwardCards.get(idx).power();
				logEntry("[P2] " + mw.p2ForwardCards.get(idx).name() + " → Removed From Game");
				mw.startRfpAnim(idx, false);
				// Straight to the removed-from-game zone. This used to break the Forward and then move
				// it out of the Break Zone, so every removal fired the card's own "put into the Break
				// Zone" triggers and counted as a Forward broken this turn.
				mw.suppressNextBreakAnim = true;
				mw.removeP2ForwardToRfg(idx);
			}

			/**
			 * Whether one Break Zone card answers these filters — the test the gathering loops
			 * below used to spell out a line at a time, once per zone.
			 */
			private boolean breakZoneCardMatches(CardData card, String element,
					int costVal, String costCmp, int powerVal, String powerCmp,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters, boolean inclSummons,
					String jobFilter, String cardNameFilter, String categoryFilter, String excludeName,
					String excludeElement, boolean withoutMulticard) {
				// The card must be one of the named types, and "is also a Monster in all situations"
				// (7-004C Fritt) is a Monster here as well: rejecting a Forward for not being asked
				// for left Fritt out of "Choose 1 Monster in your Break Zone". No type named is any.
				boolean anyType = !inclForwards && !inclBackups && !inclMonsters && !inclSummons;
				if (!anyType) {
					boolean typeOk = (inclForwards && card.isForward())
							|| (inclBackups  && card.isBackup())
							|| (inclMonsters && (card.isMonster() || card.alsoCountsAsMonster()))
							|| (inclSummons  && card.isSummon());
					if (!typeOk) return false;
				}
				if (element != null && !card.containsElement(element)) return false;
				if (!meetsElementExclusion(card, excludeElement)) return false;
				if (!meetsCostConstraint(card.cost(), costVal, costCmp)) return false;
				if (!meetsPowerConstraint(card.power(), powerVal, powerCmp)) return false;
				if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, null)) return false;
				if (!meetsCategoryFilter(card, categoryFilter)) return false;
				if (mw.excludedByOtherThanClause(card, excludeName)) return false;
				return !(withoutMulticard && card.multicard());
			}

			/**
			 * Every Break Zone card a {@link #selectCharactersFromBreakZone} call with these filters
			 * could offer, each indexed into the zone it actually sits in.
			 *
			 * <p>The Break Zone twin of {@link #eligibleCharacters}, split out for the same reason: the
			 * cast-legality check has to know whether a Summon opening "Choose 1 Forward in your Break
			 * Zone." would find one, and asking the method that builds the prompt is what keeps that
			 * answer from drifting away from what the prompt would offer.
			 */
			List<ForwardTarget> eligibleCharactersFromBreakZone(
					int maxCount, boolean upTo, boolean opponentZone, boolean bothZones,
					String condition, String element, int costVal, String costCmp,
					int powerVal, String powerCmp,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters,
					String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean inclSummons,
					String excludeElement, boolean withoutMulticard) {
				List<ForwardTarget> eligible = new ArrayList<>();
				// Kalmia 18-090R shields a player's whole Break Zone from the other player's effects.
				// It is opponent-scoped, so only the far half of a choice can close; the chooser's own
				// half stays open to them.
				boolean[] sides = bothZones ? new boolean[]{true, false} : new boolean[]{isP1 != opponentZone};
				for (boolean sideIsP1 : sides) {
					if (sideIsP1 != isP1 && mw.bzCardsProtectedFromOppChoice(sideIsP1)) continue;
					List<CardData> bz = sideIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
					// "…put in your Break Zone from the field during this turn": the card carries no
					// record of how it got there, so the per-turn arrival set answers it, read on the
					// side whose zone is being searched. By identity, since a Break Zone holds several
					// copies of a name and only the one that left the field this turn qualifies.
					boolean fromFieldThisTurnOnly =
							CardFilters.isPutToBzFromFieldThisTurnCondition(condition);
					for (int i = 0; i < bz.size(); i++) {
						if (bz.get(i) == excludedBzCard) continue;
						if (!breakZoneCardMatches(bz.get(i), element, costVal, costCmp, powerVal, powerCmp,
								inclForwards, inclBackups, inclMonsters, inclSummons,
								jobFilter, cardNameFilter, categoryFilter, excludeName, excludeElement,
								withoutMulticard))
							continue;
						if (fromFieldThisTurnOnly
								&& !mw.inBreakZoneSincePutFromFieldThisTurn(sideIsP1, bz.get(i)))
							continue;
						eligible.add(new ForwardTarget(sideIsP1, i, ForwardTarget.CardZone.BREAK_ZONE));
					}
				}
				return eligible;
			}

			/** {@link #eligibleCharactersFromBreakZone} for the filters a {@link TargetSpec} carries. */
			List<ForwardTarget> eligibleCharactersFromBreakZone(TargetSpec spec) {
				return eligibleCharactersFromBreakZone(spec.maxCount(), spec.upTo(), spec.opponentZone(),
						spec.bothZones(), spec.condition(), spec.element(), spec.costVal(), spec.costCmp(),
						spec.powerVal(), spec.powerCmp(), spec.inclForwards(), spec.inclBackups(),
						spec.inclMonsters(), spec.jobFilter(), spec.cardNameFilter(), spec.categoryFilter(),
						spec.excludeName(), spec.inclSummons(), spec.excludeElement(), spec.withoutMulticard());
			}

			@Override
			public List<ForwardTarget> selectCharactersFromBreakZone(
					int maxCount, boolean upTo, boolean opponentZone, boolean bothZones,
					String condition, String element, int costVal, String costCmp,
					int powerVal, String powerCmp,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters,
					String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean inclSummons,
					String excludeElement, boolean withoutMulticard) {
				List<ForwardTarget> settled = settledChoice("selectCharactersFromBreakZone");
				if (settled != null) return settled;
				if (bothZones) {
					List<CardData> p1bz = mw.gameState.getP1BreakZone();
					List<CardData> p2bz = mw.gameState.getP2BreakZone();
					List<ForwardTarget> eligible = eligibleCharactersFromBreakZone(
							maxCount, upTo, opponentZone, bothZones, condition, element, costVal, costCmp,
							powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
							jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
							excludeElement, withoutMulticard);
					// Flat list for display, in the same order: an index into it is what the tabbed
					// dialog hands back, and what the mapping at the end of this branch undoes.
					List<CardData> combined = new ArrayList<>();
					for (ForwardTarget t : eligible) combined.add((t.isP1() ? p1bz : p2bz).get(t.idx()));
					String costLabel  = formatCostFilterLabel(costVal, costCmp);
					String powerLabel = powerVal >= 0 ? " of power " + powerVal + (powerCmp != null ? " or " + powerCmp : "") : "";
					String typeLabel  = breakZoneTypeLabel(inclForwards, inclBackups, inclMonsters, inclSummons, maxCount);
					String title = "Choose " + (upTo ? "up to " : "") + maxCount
							+ (element != null ? " " + element : "")
							+ typeLabel + costLabel + powerLabel
							+ " from either player's Break Zone";
					// Decided rather than branched on the seat: a remote player's pick has to arrive
					// from their client, where the AI's random pick used to stand in for it.
					List<ForwardTarget> picked = mw.selectChosenTargets(ChoiceKind.BREAK_ZONE_TARGETS,
							isP1, eligible, maxCount, title,
							"Waiting for your opponent to choose from a Break Zone...",
							() -> {
								// For the dialog, we need eligible targets that index into combined[]
								// Re-index eligible so idx refers to combined list position
								List<ForwardTarget> reindexed = new ArrayList<>();
								for (int ci = 0; ci < eligible.size(); ci++) {
									reindexed.add(new ForwardTarget(eligible.get(ci).isP1(), ci, ForwardTarget.CardZone.BREAK_ZONE));
								}
								List<ForwardTarget> chosen = mw.showBreakZoneSelectDialog(reindexed, combined, maxCount, upTo, title,
										PickGate.ANY, CardPickerDialog.Sides.BREAK_ZONES);
								// Map chosen reindexed targets back to original targets so callers use real BZ indices
								List<ForwardTarget> result = new ArrayList<>();
								for (ForwardTarget t : chosen) result.add(eligible.get(t.idx()));
								return result;
							},
							() -> aiBreakZonePicks(eligible, maxCount));
					if (!isP1) picked.forEach(t -> logEntry("[P2] chose " + combined.get(eligible.indexOf(t)).name()));
					return picked;
				}
				boolean useP1Zone = isP1 != opponentZone;
				List<CardData> bz = useP1Zone
						? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = eligibleCharactersFromBreakZone(
						maxCount, upTo, opponentZone, bothZones, condition, element, costVal, costCmp,
						powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
						jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
						excludeElement, withoutMulticard);
				String costLabel  = formatCostFilterLabel(costVal, costCmp);
				String powerLabel = powerVal >= 0 ? " of power " + powerVal + (powerCmp != null ? " or " + powerCmp : "") : "";
				String typeLabel  = breakZoneTypeLabel(inclForwards, inclBackups, inclMonsters, inclSummons, maxCount);
				String title = "Choose " + (upTo ? "up to " : "") + maxCount
						+ (element != null ? " " + element : "")
						+ typeLabel + costLabel + powerLabel
						+ " in " + (opponentZone ? "opponent's" : "your") + " Break Zone";
				List<ForwardTarget> picked = mw.selectChosenTargets(ChoiceKind.BREAK_ZONE_TARGETS,
						isP1, eligible, maxCount, title,
						"Waiting for your opponent to choose from a Break Zone...",
						() -> mw.showBreakZoneSelectDialog(eligible, bz, maxCount, upTo, title),
						() -> aiBreakZonePicks(eligible, maxCount));
				if (!isP1) picked.forEach(t -> logEntry("[P2] chose " + bz.get(t.idx()).name()));
				return picked;
			}

			@Override
			public List<ForwardTarget> selectCharactersFromBreakZone(TargetSpec spec, PickGate gate) {
				if (spec.bothZones())
					throw new IllegalArgumentException("the either-player Break Zone picker takes no pick gate");
				List<ForwardTarget> settled = settledChoice("selectCharactersFromBreakZone");
				if (settled != null) return settled;
				PickGate g = gate == null ? PickGate.ANY : gate;
				List<CardData> bz = isP1 != spec.opponentZone()
						? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = eligibleCharactersFromBreakZone(spec);
				int count = spec.maxCount();
				String title = "Choose "
						+ (count == Integer.MAX_VALUE ? "any number of" : (spec.upTo() ? "up to " : "") + count)
						+ (spec.element() != null ? " " + spec.element() : "")
						+ (spec.jobFilter() != null ? " Job " + spec.jobFilter() : "")
						+ (spec.categoryFilter() != null ? " Category " + spec.categoryFilter() : "")
						+ (spec.cardNameFilter() != null ? " Card Name " + spec.cardNameFilter() : "")
						+ breakZoneTypeLabel(spec.inclForwards(), spec.inclBackups(), spec.inclMonsters(),
								spec.inclSummons(), count)
						+ formatCostFilterLabel(spec.costVal(), spec.costCmp())
						+ " in " + (spec.opponentZone() ? "opponent's" : "your") + " Break Zone";
				// The AI takes as many as the gate allows: of its own cards, where the effect spends them, those
				// it will miss least, as a Break Zone removal does; else the first in zone order.
				Supplier<List<ForwardTarget>> cpuPick = () -> {
					List<ForwardTarget> ordered = aiOwnPick == AiOwnPick.SPEND && !isP1 ? leastMissedFirst(eligible) : eligible;
					return g.largestPick(ordered.stream().map(t -> bz.get(t.idx())).toList(), count).stream().map(ordered::get).toList();
				};
				List<ForwardTarget> picked = mw.selectBreakZoneTargets(ChoiceKind.BREAK_ZONE_TARGETS,
						isP1, eligible, bz, count, spec.upTo(), g, title,
						"Waiting for your opponent to choose from a Break Zone...", cpuPick);
				if (!isP1) picked.forEach(t -> logEntry("[P2] chose " + bz.get(t.idx()).name()));
				return picked;
			}

			/** Whether the payoff of the selection being made reaches only some costs. */
			private boolean aiCostIsGated() {
				return aiCostCeiling >= 0 || aiCostExactly >= 0;
			}

			/** Whether that payoff reaches {@code card}. */
			private boolean aiCostGateAdmits(CardData card) {
				return (aiCostCeiling < 0 || card.cost() <= aiCostCeiling)
						&& (aiCostExactly < 0 || card.cost() == aiCostExactly);
			}

			/**
			 * The dearest set of at most {@code left} more cards from {@code eligible}, read from
			 * {@code from} on, that brings {@code taken} to {@code power} more, or {@code null} when none
			 * does. Two Forwards of one name are never taken together unless both are Multicards: they
			 * would not stay on the field side by side.
			 */
			private List<ForwardTarget> aiPicksOfTotalPower(List<ForwardTarget> eligible, int from, int left,
					int power, List<ForwardTarget> taken) {
				if (power == 0 && !taken.isEmpty()) return taken;
				if (left == 0 || power <= 0) return null;
				List<ForwardTarget> best = null;
				int bestCost = -1;
				for (int i = from; i < eligible.size(); i++) {
					CardData c = cardAtTarget(eligible.get(i));
					if (c == null || c.power() <= 0 || c.power() > power
							|| !mw.autoAbilityTriggers.couldEnterField(c, isP1)) continue;
					if (taken.stream().map(t -> cardAtTarget(t)).anyMatch(o ->
							o.name().equalsIgnoreCase(c.name()) && !(o.multicard() && c.multicard()))) continue;
					List<ForwardTarget> with = new ArrayList<>(taken);
					with.add(eligible.get(i));
					List<ForwardTarget> found = aiPicksOfTotalPower(eligible, i + 1, left - 1, power - c.power(), with);
					if (found == null) continue;
					int cost = found.stream().mapToInt(t -> cardAtTarget(t).cost()).sum();
					if (cost > bestCost) { best = found; bestCost = cost; }
				}
				return best;
			}

			/**
			 * Break Zone {@code targets} in the order the CPU, P2, gives the cards up: P1's as they stand, then its
			 * own, those it will miss least first ({@link BreakZoneWants}).
			 */
			private List<ForwardTarget> leastMissedFirst(List<ForwardTarget> targets) {
				List<ForwardTarget> out = new ArrayList<>(targets.stream().filter(ForwardTarget::isP1).toList());
				List<CardData> own = mw.gameState.getP2BreakZone();
				Comparator<CardData> missed = new BreakZoneWants(mw).leastMissedFirst();
				targets.stream().filter(t -> !t.isP1()).sorted(Comparator.comparing(t -> own.get(t.idx()), missed)).forEach(out::add);
				return out;
			}

			/** {@code targets} with those first that each add an Element to the ones before it, until {@link #aiElementsWanted} are there. */
			private List<ForwardTarget> elementsFirst(List<ForwardTarget> targets) {
				List<ForwardTarget> first = new ArrayList<>(), rest = new ArrayList<>();
				Set<String> seen = new HashSet<>();
				for (ForwardTarget t : targets)
					(seen.size() < aiElementsWanted && seen.addAll(List.of(cardAtTarget(t).elements())) ? first : rest).add(t);
				first.addAll(rest);
				return first;
			}

			/** Whether {@code source} gives the cards it removes from the game back to their owner's hand: "add the card removed by Wind Drake's ability to your hand." (29-121R). */
			private static boolean returnsWhatItRemoves(CardData source) {
				return source != null && source.autoAbilities().stream().anyMatch(a -> Pattern.compile("(?i)\\bremoved\\s+by\\s+"
						+ Pattern.quote(source.name()) + "'s?\\s+ability(?:,\\s+add\\s+them)?\\s+to\\s+(?:your|its\\s+owner's)\\s+hand")
						.matcher(a.effectText()).find());
			}

			/** The AI's pick among {@code eligible}: up to {@code maxCount}, at random. */
			private List<ForwardTarget> randomPicks(List<ForwardTarget> eligible, int maxCount) {
				List<ForwardTarget> copy = new ArrayList<>(eligible);
				java.util.Collections.shuffle(copy);
				return List.copyOf(copy.subList(0, Math.min(maxCount, copy.size())));
			}

			/**
			 * The AI's Break Zone picks: the dearest cards, or the least missed of its own when the
			 * effect spends them ({@link AiOwnPick#SPEND}); of both players' cards (30-044L Fickblix), its
			 * opponent's go first. One that could not stay on the field is passed over for one that could,
			 * whether it comes back to the field or to the hand.
			 *
			 * <p>When the payoff is gated on a cost ceiling ({@link GameContext#setAiCostCeiling}) a
			 * card over it is taken only when nothing is under it, and a payoff that reaches one exact
			 * cost ({@link GameContext#setAiCostExactly}) is aimed at a card of that cost. One gated on
			 * the picks' total power takes the dearest set that adds up to it
			 * ({@link GameContext#setAiTotalPower}).
			 */
			private List<ForwardTarget> aiBreakZonePicks(List<ForwardTarget> all, int maxCount) {
				List<ForwardTarget> findable = aiPicksItCanSearchBy(all);
				if (!findable.isEmpty()) return List.copyOf(findable.subList(0, Math.min(maxCount, findable.size())));
				if (aiTotalPower >= 0) {
					List<ForwardTarget> fitting = aiPicksOfTotalPower(all, 0, maxCount, aiTotalPower, List.of());
					if (fitting != null) return fitting;
				}
				if (aiKindOfPick != null) {
					Map<String, List<ForwardTarget>> kinds = all.stream().filter(t -> aiKindOfPick.apply(cardAtTarget(t)) != null)
							.sorted(Comparator.comparingInt((ForwardTarget t) -> cardAtTarget(t).cost()).reversed())
							.collect(Collectors.groupingBy(t -> aiKindOfPick.apply(cardAtTarget(t))));
					List<ForwardTarget> one = kinds.values().stream().filter(k -> k.size() >= maxCount).map(k -> k.subList(0, maxCount))
							.max(Comparator.comparingInt(k -> k.stream().mapToInt(t -> cardAtTarget(t).cost()).sum())).orElse(null);
					if (one != null) return List.copyOf(one);
				}
				// Not a card another of its abilities on the Stack has already chosen, while there are
				// others to take: 19-120C Garnet warping in chooses twice, one Summon each time.
				List<ForwardTarget> unclaimed = all.stream().filter(t -> mw.gameState.getStack().stream()
						.noneMatch(e -> e.isP1() == isP1 && e.preSelectedTargets() != null
								&& mw.liveTargets(e, false).contains(t))).toList();
				List<ForwardTarget> eligible = unclaimed.size() >= maxCount ? unclaimed : all;
				List<ForwardTarget> within = new ArrayList<>(eligible.stream()
						.filter(t -> cardAtTarget(t) != null && aiCostGateAdmits(cardAtTarget(t)))
						.toList());
				List<ForwardTarget> theirs = within.stream().filter(t -> t.isP1() != isP1).toList();
				if (aiOwnPick == AiOwnPick.SPEND && !theirs.isEmpty()) {
					List<ForwardTarget> spent = new ArrayList<>(theirs);
					spent.sort(Comparator.comparingInt((ForwardTarget t) -> cardAtTarget(t).cost()).reversed());
					List<ForwardTarget> own = within.stream().filter(t -> t.isP1() == isP1).toList();
					spent.addAll(isP1 ? own : leastMissedFirst(own));
					return List.copyOf(spent.subList(0, Math.min(maxCount, spent.size())));
				}
				boolean spendsOwn = aiOwnPick == AiOwnPick.SPEND && !returnsWhatItRemoves(aiOwnPickSource);
				List<ForwardTarget> staying = within.stream().filter(t -> cardAtTarget(t).isSummon()
						|| mw.autoAbilityTriggers.couldEnterField(cardAtTarget(t), isP1)).toList();
				if (!spendsOwn && staying.size() >= maxCount) within = new ArrayList<>(staying);
				if (within.isEmpty()) return randomPicks(eligible, maxCount);
				java.util.Collections.shuffle(within);
				if (spendsOwn && !isP1) within = aiElementsWanted > 0 ? elementsFirst(leastMissedFirst(within)) : leastMissedFirst(within);
				else within.sort(Comparator.comparingInt((ForwardTarget t) -> cardAtTarget(t).cost()).reversed());
				return List.copyOf(within.subList(0, Math.min(maxCount, within.size())));
			}


	// =========================================================================================
	// The stack: cancelling abilities and Summons
	// =========================================================================================
			@Override public void cancelStackEntry() {
				StackEntry chosen = chooseSummonOrAutoAbilityOnStack("cancelStackEntry", "cancel", true);
				if (chosen == null) return;
				if (mw.cancelStackEntry(chosen)) {
					String type = chosen.isSummon() ? "Summon" : "auto-ability";
					logEntry("Effect: " + chosen.source().name() + "'s " + type + " effect will be cancelled");
				}
			}

			@Override public void cancelChosenSummonOnStack(int costVal, String costCmp) {
				StackEntry chosen = chooseStackEntry("cancelChosenSummonOnStack", "cancel", true, "Summon",
						e -> e.isSummon() && meetsCostConstraint(e.source().cost(), costVal, costCmp));
				if (chosen == null) return;
				if (mw.cancelStackEntry(chosen))
					logEntry("Effect: " + chosen.source().name() + "'s Summon effect will be cancelled");
			}

			@Override public void chooseStackEntryZeroItsDamageThisTurn() {
				// Not a cancel, so cancel protection (29-116H Madeen, Yoran-Oran 29-075H) does not
				// keep an entry out of reach: the effect still resolves, only its damage becomes 0.
				StackEntry chosen = chooseSummonOrAutoAbilityOnStack("chooseStackEntryZeroItsDamageThisTurn",
						"blank the damage of", false);
				if (chosen == null) return;
				// Keyed on the source card, which is how both damage paths identify whatever is
				// dealing right now (mw.currentAbilitySource).
				mw.damageZeroedSourcesThisTurn.add(chosen.source());
				String type = chosen.isSummon() ? "Summon" : "auto-ability";
				logEntry("Effect: " + chosen.source().name() + "'s " + type
						+ " deals 0 damage this turn");
			}

			@Override public void chooseStackSummonDamageToForwardsIncreasesThisTurn(int amount) {
				StackEntry chosen = chooseStackEntry("chooseStackSummonDamageToForwardsIncreasesThisTurn",
						"increase the damage of", false, "Summon", StackEntry::isSummon, this::latestOwnEntry);
				if (chosen == null) return;
				mw.summonDmgToForwardBoostThisTurn.merge(chosen.source(), amount, Integer::sum);
				logEntry("Effect: " + chosen.source().name() + "'s damage to Forwards increases by " + amount
						+ " this turn");
			}

			/**
			 * Prompts for one Summon or auto-ability on the Stack, or returns {@code null} when
			 * there is none to pick or the player cancelled. {@code verb} names the action in the
			 * dialog so the same chooser can serve Y'shtola's cancel and Neon's Runic.
			 *
			 * <p>Action abilities are excluded: every printing of this choice says "Summon or
			 * auto-ability" and means exactly those two.
			 */
			/**
			 * @param forCancel {@code true} when the choice is for a cancel, which leaves out entries
			 *                  that cannot be cancelled; other uses of the choice may reach them
			 */
			private StackEntry chooseSummonOrAutoAbilityOnStack(String primitive, String verb, boolean forCancel) {
				return chooseStackEntry(primitive, verb, forCancel, "Summon or auto-ability",
						e -> e.isSummon() || e.isAutoAbility());
			}

			/**
			 * {@link #chooseSummonOrAutoAbilityOnStack} over the entries {@code eligible} admits,
			 * {@code what} naming them in the dialog — "Summon" for the Summon-only cancels.
			 */
			private StackEntry chooseStackEntry(String primitive, String verb, boolean forCancel, String what,
					Predicate<StackEntry> eligible) {
				return chooseStackEntry(primitive, verb, forCancel, what, eligible, this::latestOpponentEntry);
			}

			/** The same choice, with {@code cpuPick} answering for the AI. */
			private StackEntry chooseStackEntry(String primitive, String verb, boolean forCancel, String what,
					Predicate<StackEntry> eligible, Function<List<StackEntry>, StackEntry> cpuPick) {
				List<StackEntry> targets = mw.gameState.getStack().stream()
						.filter(eligible)
						.filter(e -> !forCancel || !mw.stackEntryProtectedFromCancel(e))
						.collect(java.util.stream.Collectors.toList());
				if (targets.isEmpty()) {
					logEntry("No " + what + " on the stack to " + verb);
					return null;
				}
				String[] options = new String[targets.size()];
				for (int i = 0; i < targets.size(); i++) {
					StackEntry e = targets.get(i);
					String type  = e.isSummon() ? "Summon" : "Auto";
					String owner = e.isP1() ? "P1" : "P2";
					options[i] = e.source().name() + " (" + type + ", " + owner + ")";
				}
				return chosenEntry(primitive, targets, eligible, () -> pickOneStackEntry(targets,
						() -> askFromList("Choose 1 " + what + " to " + verb + ":",
								"Choose Effect", options),
						() -> {
							StackEntry chosen = cpuPick.apply(targets);
							logEntry("[AI] Chose to " + verb + ": " + chosen.source().name());
							return chosen;
						}));
			}

			/**
			 * This context's player picks 1 of {@code targets}, all entries on the Stack; {@code null}
			 * when they picked none. Both clients hold the same Stack in the same order, so the
			 * position in {@code targets} — filtered the same way on both — is the answer.
			 *
			 * @param localPick asks the local human, answering a position in {@code targets} or -1
			 * @param cpuPick   the AI's answer, one of {@code targets}
			 */
			private StackEntry pickOneStackEntry(List<StackEntry> targets,
					IntSupplier localPick, Supplier<StackEntry> cpuPick) {
				int idx = mw.decideOption(isP1, targets.size(),
						"Waiting for your opponent to choose an effect on the Stack...",
						localPick, () -> indexOfEntry(targets, cpuPick.get()));
				return idx < 0 ? null : targets.get(idx);
			}

			private static int indexOfEntry(List<StackEntry> entries, StackEntry entry) {
				for (int i = 0; i < entries.size(); i++) if (entries.get(i) == entry) return i;
				return -1;
			}

			/** The AI's usual Stack pick: the newest of its opponent's entries, else the newest of any. */
			private StackEntry latestOpponentEntry(List<StackEntry> targets) {
				return targets.stream().filter(e -> e.isP1() != isP1)
						.reduce((a, b) -> b).orElse(targets.get(targets.size() - 1));
			}

			/** The AI's pick for a boost: the newest of its own entries, else the newest of any. */
			private StackEntry latestOwnEntry(List<StackEntry> targets) {
				return targets.stream().filter(e -> e.isP1() == isP1)
						.reduce((a, b) -> b).orElse(targets.get(targets.size() - 1));
			}

			/** A single-choice list dialog; the position of the option chosen, or -1 when dismissed. */
			private int askFromList(String prompt, String title, String[] options) {
				Object sel = JOptionPane.showInputDialog(mw.frame, prompt, title,
						JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
				return sel == null ? -1 : java.util.Arrays.asList(options).indexOf(sel.toString());
			}

			@Override public void cancelTriggeringSummon() {
				List<StackEntry> stack = mw.gameState.getStack();
				// Top down: the trigger resolving now was pushed above the Summon that fired it,
				// so the first Summon found walking back down is that one. A Summon cast in
				// response would sit above it and be found first, which is also correct — that
				// is the Summon whose cast triggered the copy resolving now.
				for (int i = stack.size() - 1; i >= 0; i--) {
					StackEntry e = stack.get(i);
					if (!e.isSummon()) continue;
					if (mw.cancelStackEntry(e))
						logEntry("Effect: \"" + e.source().name() + "\"'s effect will be cancelled");
					return;
				}
				logEntry("No Summon on the stack to cancel");
			}

			@Override public void cancelAutoAbilityAndDamageSourceIfForward(int damage) {
				List<StackEntry> targets = mw.gameState.getStack().stream()
						.filter(StackEntry::isAutoAbility)
						.filter(e -> !mw.stackEntryProtectedFromCancel(e))
						.collect(java.util.stream.Collectors.toList());
				if (targets.isEmpty()) {
					logEntry("No auto-abilities on the stack to cancel");
					return;
				}
				String[] options = new String[targets.size()];
				for (int i = 0; i < targets.size(); i++) options[i] = describeStackEntry(targets.get(i));
				StackEntry chosen = chosenEntry("cancelAutoAbilityAndDamageSourceIfForward", targets,
						StackEntry::isAutoAbility, () -> pickOneStackEntry(targets,
								() -> askFromList("Choose 1 auto-ability to cancel:", "Cancel Effect", options),
								() -> {
									StackEntry pick = latestOpponentEntry(targets);
									logEntry("[AI] Chose to cancel: " + pick.source().name());
									return pick;
								}));
				if (chosen == null) return;
				if (mw.cancelStackEntry(chosen))
					logEntry("Effect: " + chosen.source().name() + "'s auto-ability effect will be cancelled");

				if (!chosen.source().isForward()) {
					logEntry(chosen.source().name() + " is not a Forward — no damage");
					return;
				}
				// "That Forward" is the one the ability triggered from, by identity: another copy of
				// the same printing is a different card and takes nothing.
				CardData src = chosen.source();
				ForwardTarget slot = fieldSlotOf(src);
				if (slot == null || slot.zone() != ForwardTarget.CardZone.FORWARD) {
					logEntry(src.name() + " is no longer on the field — no damage");
					return;
				}
				logEntry(src.name() + " is a Forward — dealing " + damage + " damage");
				damageTarget(slot, damage);
			}

			@Override public void copyChosenAutoAbilityOnStack(
					java.util.function.Predicate<StackEntry> filter, String prompt, CardData newSource) {
				List<StackEntry> targets = mw.gameState.getStack().stream()
						.filter(StackEntry::isAutoAbility)
						.filter(e -> e.autoAbility() != null)
						.filter(filter)
						.collect(java.util.stream.Collectors.toList());
				if (targets.isEmpty()) {
					logEntry("No matching auto-ability on the stack to copy");
					return;
				}
				String[] options = new String[targets.size()];
				for (int i = 0; i < targets.size(); i++) options[i] = describeStackEntry(targets.get(i));
				StackEntry chosen = chosenEntry("copyChosenAutoAbilityOnStack", targets, filter,
						() -> pickOneStackEntry(targets,
								() -> askFromList(prompt, "Copy Auto-Ability", options),
								() -> {
									// The AI copies the dearest source it can reach, on the reading that a
									// bigger Forward's trigger is the better one to have twice.
									StackEntry pick = targets.stream()
											.max(Comparator.comparingInt(e -> e.source().cost()))
											.orElse(targets.get(0));
									logEntry("[AI] copying " + pick.source().name() + "'s auto-ability");
									return pick;
								}));
				if (chosen == null) return;

				// A fresh selection for the copy: its targets are chosen by its new controller,
				// against the board as it stands now, and are not the ones the original picked. A
				// select menu in it is declared afresh the same way, save Fusoya's, whose count is what
				// was paid for him: the copy takes the actions he declared.
				AutoAbility copied = chosen.autoAbility();
				GameContext selectCtx = mw.buildGameContext(isP1);
				List<String> declared = AutoAbilityTriggers.inlineShapeOf(copied.effectText()) == null ? null
						: mw.declaredSelectActions.get(chosen);
				ActionResolver.StackChoices choices = mw.withAbilityFocus(newSource, copied.effectText(),
						() -> mw.whileChoosingForStack(newSource, isP1, false, false, () -> declared != null
								? ActionResolver.chooseForStack(copied.effectText(), declared, newSource, 0, selectCtx)
								: ActionResolver.chooseForStack(copied.effectText(), newSource, 0, selectCtx)));
				List<ForwardTarget> preTargets = mw.autoAbilityTriggers.targetsJustChosen(choices, newSource, selectCtx);
				StackEntry copyEntry = new StackEntry(newSource, null, copied, isP1, 0, false, preTargets,
						false, false, 0, 0, chosen.triggerCard(), chosen.enteredCard());
				mw.gameState.insertStack(mw.gameState.stackSize(), copyEntry);
				mw.recordStackChoices(copyEntry, choices);
				mw.settleChoiceFallout(copyEntry);
				logEntry(newSource.name() + " triggers " + chosen.source().name()
						+ "'s auto-ability: " + copied.effectText());
				mw.showStackWindowIfNeeded();
			}

			@Override public StackEntry cancelFilteredAbilityOnStack(java.util.function.Predicate<StackEntry> filter, String prompt, boolean requiresControllerTarget) {
				java.util.function.Predicate<StackEntry> fullFilter = requiresControllerTarget
						? ActionResolver.withControllerTargetRequirement(filter, isP1)
						: filter;
				StackEntry chosen = pickStackEntry("cancelFilteredAbilityOnStack", fullFilter,
						e -> !mw.stackEntryProtectedFromCancel(e), prompt, "Cancel Effect", "to cancel");
				if (chosen == null) return null;
				if (!mw.cancelStackEntry(chosen)) return null;
				String type = chosen.isSummon() ? "Summon" : chosen.isAutoAbility() ? "auto-ability"
						: chosen.isSpecialAbility() ? "special ability" : "action ability";
				logEntry("Effect: " + chosen.source().name() + "'s " + type + " effect will be cancelled");
				return chosen;
			}

			@Override public Predicate<StackEntry> choosingOnlyOwnForward(ActionResolver.ChoosingOnlyOwnForward spec) {
				return mw.choosingOnlyOwnForward(spec, isP1);
			}

			@Override public Predicate<StackEntry> stackEntryChoosingOwn(Predicate<CardData> filter) {
				return mw.stackEntryChoosingOwn(filter, isP1);
			}

			@Override public Predicate<StackEntry> stackEntryChoosingOwnType(String type) {
				return mw.stackEntryChoosingOwnType(type, isP1);
			}

			@Override public Predicate<StackEntry> stackEntryChoosing(CardData card) {
				return mw.stackEntryChoosing(card);
			}

			@Override public StackEntry chooseAbilityOnStack(java.util.function.Predicate<StackEntry> filter, String prompt) {
				StackEntry chosen = pickStackEntry("chooseAbilityOnStack", filter, e -> true, prompt,
						"Choose Ability", "to choose");
				if (chosen != null) logEntry("Chose " + chosen.source().name() + "'s ability on the stack");
				return chosen;
			}

			/**
			 * One Stack entry matching {@code filter}, chosen by this context's player: the only
			 * candidate outright, a dialog for P1, and for the AI the most recent of P1's entries
			 * (falling back to the newest of any). {@code null} when none match or P1 declines.
			 *
			 * @param offered narrows what is offered beyond what the choice itself asks for
			 */
			private StackEntry pickStackEntry(String primitive, Predicate<StackEntry> filter,
					Predicate<StackEntry> offered, String prompt, String dialogTitle, String purpose) {
				List<StackEntry> targets = mw.gameState.getStack().stream()
						.filter(filter)
						.filter(offered)
						.collect(java.util.stream.Collectors.toList());
				if (targets.isEmpty()) {
					logEntry("No matching abilities on the stack " + purpose);
					return null;
				}
				String[] options = new String[targets.size()];
				for (int i = 0; i < targets.size(); i++) options[i] = describeStackEntry(targets.get(i));
				return chosenEntry(primitive, targets, filter, () -> pickOneStackEntry(targets,
						() -> askFromList(prompt, dialogTitle, options),
						() -> {
							StackEntry chosen = latestOpponentEntry(targets);
							logEntry("[AI] Chose " + purpose + ": " + chosen.source().name());
							return chosen;
						}));
			}

			@Override public ForwardTarget fieldSlotOf(CardData card) {
				if (card == null) return null;
				// The ability's own card, back as a new card since the ability referred to it, is not
				// the card the ability means (rule 7.4).
				if (isMovedOwnCard(card)) return null;
				ForwardTarget slot = mw.findFieldSlot(card, true);
				return slot != null ? slot : mw.findFieldSlot(card, false);
			}

			@Override public List<ForwardTarget> ownFieldSlots() {
				List<ForwardTarget> out = new ArrayList<>();
				int nf = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).size();
				for (int i = 0; i < nf; i++) out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
				CardData[] bkps = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; i < bkps.length; i++)
					if (bkps[i] != null) out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
				int nm = (isP1 ? mw.p1MonsterCards : mw.p2MonsterCards).size();
				for (int i = 0; i < nm; i++) out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
				return out;
			}

			@Override public int countSelfCharactersEnteredThisTurn(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String categoryFilter) {
				int n = 0;
				for (CardData c : mw.turn(isP1).charactersEnteredThisTurn)
					if (((inclForwards && c.isForward()) || (inclBackups && c.isBackup()) || (inclMonsters && c.countsAsMonster()))
							&& meetsCategoryFilter(c, categoryFilter)) n++;
				return n;
			}

			@Override public List<CardRef> holdForLater(List<ForwardTarget> targets) {
				List<CardRef> held = new ArrayList<>();
				for (ForwardTarget t : targets) {
					CardData card = targetCard(t);
					if (card != null) held.add(mw.gameState.refTo(card));
				}
				return held;
			}

			@Override public List<ForwardTarget> slotsNowOf(List<CardRef> held) {
				List<ForwardTarget> now = new ArrayList<>();
				for (CardRef ref : held) {
					CardData card = ref.card();
					if (!mw.gameState.isCurrent(ref)) {
						logEntry(card.name() + " has changed zones since it was chosen — the " + card.name()
								+ " there now is a new card");
						continue;
					}
					ForwardTarget at = fieldSlotOf(card);
					if (at != null) now.add(at);
				}
				return now;
			}

			/**
			 * The multi-pick sibling of {@link #cancelFilteredAbilityOnStack}. The list is
			 * multi-selection and starts empty: "any number" includes none, so an empty confirm and
			 * a cancelled dialog both mean nothing is cancelled, and neither falls back to a
			 * default pick the way the single-target form does.
			 *
			 * <p>The AI cancels everything on the far side of the field and nothing of its own —
			 * its entries are there because it wants them to resolve.
			 */
			@Override public void cancelAnyNumberOfAbilitiesOnStack(
					java.util.function.Predicate<StackEntry> filter, String prompt) {
				List<StackEntry> targets = mw.gameState.getStack().stream()
						.filter(filter)
						.filter(e -> !mw.stackEntryProtectedFromCancel(e))
						.collect(java.util.stream.Collectors.toList());
				if (targets.isEmpty()) {
					logEntry("No matching abilities on the stack to cancel");
					return;
				}
				StackChoice made = takeStackChoice("cancelAnyNumberOfAbilitiesOnStack");
				List<Integer> picks = made != null
						? made.picks().stream().map(p -> indexOfEntry(targets, p.entry())).filter(i -> i >= 0).toList()
						: mw.decideOptions(isP1, targets.size(), targets.size(),
						"Waiting for your opponent to choose effects on the Stack to cancel...",
						() -> {
							String[] options = new String[targets.size()];
							for (int i = 0; i < targets.size(); i++) options[i] = describeStackEntry(targets.get(i));
							JList<String> list = new JList<>(options);
							list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
							int ok = JOptionPane.showConfirmDialog(mw.frame,
									new Object[]{prompt, new JScrollPane(list)},
									"Cancel Effects", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
							List<Integer> out = new ArrayList<>();
							if (ok == JOptionPane.OK_OPTION) for (int i : list.getSelectedIndices()) out.add(i);
							return out;
						},
						() -> {
							List<Integer> out = new ArrayList<>();
							for (int i = 0; i < targets.size(); i++) {
								if (targets.get(i).isP1() == isP1) continue;
								out.add(i);
								logEntry("[AI] Chose to cancel: " + targets.get(i).source().name());
							}
							return out;
						});
				List<StackEntry> chosen = new ArrayList<>(picks.size());
				for (int i : picks) chosen.add(targets.get(i));
				if (choosingOnly) {
					picksOnly = chosen.stream().map(e -> StackPick.of(e, filter)).toList();
					return;
				}
				if (chosen.isEmpty()) { logEntry("Cancel — none chosen"); return; }
				for (StackEntry e : chosen) {
					if (mw.cancelStackEntry(e))
						logEntry("Effect: " + e.source().name() + "'s "
								+ stackEntryKind(e) + " effect will be cancelled");
				}
			}

			/** "Name (Kind, seat)" — the one-line label the cancel dialogs list an entry under. */
			private String describeStackEntry(StackEntry e) {
				String type = e.isSummon() ? "Summon" : e.isAutoAbility() ? "Auto"
						: e.isSpecialAbility() ? "Special" : "Action";
				return e.source().name() + " (" + type + ", " + (e.isP1() ? "P1" : "P2") + ")";
			}

			/** The entry's kind as the log spells it out. */
			private String stackEntryKind(StackEntry e) {
				return e.isSummon() ? "Summon" : e.isAutoAbility() ? "auto-ability"
						: e.isSpecialAbility() ? "special ability" : "action ability";
			}

			@Override public void cancelFilteredAbilityOnStackUnlessOpponentPays(java.util.function.Predicate<StackEntry> filter, String prompt, int cost) {
				List<StackEntry> targets = mw.gameState.getStack().stream()
						.filter(filter)
						.filter(e -> !mw.stackEntryProtectedFromCancel(e))
						.collect(java.util.stream.Collectors.toList());
				if (targets.isEmpty()) {
					logEntry("No matching abilities on the stack to threaten");
					return;
				}
				String[] options = new String[targets.size()];
				for (int i = 0; i < targets.size(); i++) options[i] = describeStackEntry(targets.get(i));
				StackEntry chosen = chosenEntry("cancelFilteredAbilityOnStackUnlessOpponentPays", targets, filter,
						() -> pickOneStackEntry(targets,
								() -> askFromList(prompt, "Cancel Effect", options),
								() -> {
									StackEntry pick = latestOpponentEntry(targets);
									logEntry("[AI] Chose to threaten: " + pick.source().name());
									return pick;
								}));
				if (chosen == null) return;
				String type = chosen.isSummon() ? "Summon" : chosen.isAutoAbility() ? "auto-ability"
						: chosen.isSpecialAbility() ? "special ability" : "action ability";
				int[] paidHolder = {-1};
				String label = chosen.source().name() + " — pay 《" + cost + "》 or its effect is cancelled";
				mw.autoAbilityTriggers.showAutoAbilityPaymentDialog(label, cost, cost, !isP1, 0, paid -> paidHolder[0] = paid, null);
				if (paidHolder[0] < cost) {
					if (mw.cancelStackEntry(chosen))
						logEntry("Effect: opponent declined to pay 《" + cost + "》 — " + chosen.source().name() + "'s " + type + " effect will be cancelled");
				} else {
					logEntry("Effect: opponent paid 《" + cost + "》 — " + chosen.source().name() + "'s " + type + " effect proceeds");
				}
			}

			@Override public void cancelChosenSelectionUnlessOpponentPays(int cost) {
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				String label = src + " — pay 《" + cost + "》 or the effect choosing your Character(s) is cancelled";
				int[] paidHolder = {-1};
				mw.autoAbilityTriggers.showAutoAbilityPaymentDialog(label, cost, cost, !isP1, 0, paid -> paidHolder[0] = paid, null);
				if (paidHolder[0] < cost) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("Effect: opponent declined to pay 《" + cost + "》 — selection cancelled");
				} else {
					logEntry("Effect: opponent paid 《" + cost + "》 — selection proceeds");
				}
			}

			@Override public void cancelChosenSelectionUnlessOpponentPaysOrCrystal(int cpCost, int crystalCost) {
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				String label = src + " — pay 《" + cpCost + "》 or " + crystalCost + " Crystal"
						+ (crystalCost == 1 ? "" : "s") + " or the effect choosing your Character(s) is cancelled";
				int[] paidHolder = {-1};
				boolean[] paidByCrystal = {false};
				mw.autoAbilityTriggers.showAutoAbilityPaymentDialog(label, cpCost, cpCost, !isP1, crystalCost,
						paid -> paidHolder[0] = paid,
						() -> paidByCrystal[0] = true);
				if (paidByCrystal[0]) {
					logEntry("Effect: opponent paid " + crystalCost + " Crystal" + (crystalCost == 1 ? "" : "s") + " — selection proceeds");
				} else if (paidHolder[0] < cpCost) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("Effect: opponent declined to pay — selection cancelled");
				} else {
					logEntry("Effect: opponent paid 《" + cpCost + "》 — selection proceeds");
				}
			}

			@Override public void cancelChosenSelection() {
				mw.lastChosenSelectionCancelled = true;
				logEntry("Effect: the effect choosing your Character(s) is cancelled");
			}

			@Override public void revealTopDeckCancelChosenIfType(String type) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) { logEntry("Reveal: your deck is empty — no cancel"); return; }
				CardData top = deck.peekFirst();   // revealed; stays on top
				mw.noteKnownInDeck(top);
				logEntry((isP1 ? "" : "[P2] ") + "Revealed top of deck: " + top.name() + " (" + top.type() + ")");
				if (ComputerPlayer.cardMatchesType(top, type)) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("Revealed card is a " + type + " — the effect choosing your Character is cancelled");
				} else {
					logEntry("Revealed card is not a " + type + " — the effect proceeds");
				}
			}

			@Override public void millTopDeckCancelChosenIfNotType(String type) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) { logEntry("Your deck is empty — nothing to put into the Break Zone"); return; }
				CardData top = deck.pollFirst();
				logEntry((isP1 ? "" : "[P2] ") + top.name() + " (" + top.type() + ") → Break Zone (top of deck)");
				mw.addToBreakZoneFromDeck(top);
				if (isP1) { mw.refreshP1DeckLabel(); mw.refreshP1BreakLabel(); }
				else      { mw.refreshP2DeckLabel(); mw.refreshP2BreakLabel(); }
				if (!ComputerPlayer.cardMatchesType(top, type)) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("The milled card is not a " + type + " — the effect choosing your Character(s) is cancelled");
				} else {
					logEntry("The milled card is a " + type + " — the effect proceeds");
				}
			}

			@Override public boolean millTopDeckIsNotType(String type) {
				CardData top = millTopForCancelCompare(isP1);
				if (top == null) { logEntry("Your deck is empty — nothing to put into the Break Zone"); return false; }
				boolean matches = ComputerPlayer.cardMatchesType(top, type);
				logEntry("The milled card is " + (matches ? "a " + type : "not a " + type));
				return !matches;
			}

			@Override public void millTopDeckBothCancelChosenIfSameType() {
				CardData mine  = millTopForCancelCompare(isP1);
				CardData theirs = millTopForCancelCompare(!isP1);
				if (mine == null || theirs == null) {
					logEntry("A deck was empty — no pair to compare, the effect proceeds");
					return;
				}
				if (mine.type() != null && mine.type().equalsIgnoreCase(theirs.type())) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("Both milled cards are " + mine.type() + "s — the effect choosing your "
							+ "Character(s) is cancelled");
				} else {
					logEntry("The milled cards differ in card type — the effect proceeds");
				}
			}

			/**
			 * Mills {@code sideIsP1}'s top deck card into their Break Zone and returns it, or
			 * {@code null} when that deck is empty.
			 */
			private CardData millTopForCancelCompare(boolean sideIsP1) {
				Deque<CardData> deck = sideIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) return null;
				CardData top = deck.pollFirst();
				logEntry((sideIsP1 ? "" : "[P2] ") + top.name() + " (" + top.type() + ") → Break Zone (top of deck)");
				mw.addToBreakZoneFromDeck(top);   // routed to its owner's Break Zone by card identity
				if (sideIsP1) { mw.refreshP1DeckLabel(); mw.refreshP1BreakLabel(); }
				else          { mw.refreshP2DeckLabel(); mw.refreshP2BreakLabel(); }
				return top;
			}

			@Override public void cancelChosenSelectionUnlessOpponentDiscards(int count) {
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				boolean opponentIsP1 = !isP1;   // the player being asked to discard
				List<CardData> oppHand = opponentIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();

				// Can't discard the full amount → automatic cancel, no choice offered.
				if (oppHand.size() < count) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("Effect: opponent cannot discard " + count + " card(s) — selection cancelled");
					return;
				}

				// The AI always pays to keep its effect.
				boolean discarded = seatMayDiscard(opponentIsP1, count,
						src + " — discard " + count + " card" + (count == 1 ? "" : "s")
								+ " or the effect choosing your Character(s) is cancelled?",
						"Discard or Cancel", () -> true);

				if (!discarded) {
					mw.lastChosenSelectionCancelled = true;
					logEntry("Effect: opponent declined to discard — selection cancelled");
				} else {
					logEntry("Effect: opponent discarded " + count + " card(s) — selection proceeds");
				}
			}


	// =========================================================================================
	// Redirection, forced moves and milling
	// =========================================================================================
			@Override public void redirectChosenTarget(TargetRedirect spec, CardData source) {
				List<StackEntry> eligible = mw.gameState.getStack().stream()
						.filter(mw.redirectEligibility(spec, source, isP1))
						.collect(java.util.stream.Collectors.toList());
				if (eligible.isEmpty()) {
					logEntry("No Summon or ability on the stack is choosing what " + source.name()
							+ " can redirect");
					return;
				}
				StackEntry chosen = chosenEntry("redirectChosenTarget", eligible,
						mw.redirectEligibility(spec, source, isP1), () -> pickRedirectEntry(eligible));
				if (chosen == null) return;

				ForwardTarget replacement = switch (spec.replacement()) {
					case TO_SOURCE              -> sourceAsRedirectTarget(chosen, source);
					case OWN_FORWARD_OF_ELEMENT -> askForRedirectTarget(chosen,
							mw.redirectCandidates(chosen, isP1, spec.newTargetElement(), source),
							"another " + spec.newTargetElement() + " Forward you control");
					case ANY_CHARACTER          -> askForRedirectTarget(chosen,
							mw.redirectCandidatesAnywhere(chosen, currentTargetOf(chosen)),
							"another Character");
				};
				if (replacement == null) return;

				CardData newCard = mw.fieldCardDataOrNull(replacement);
				mw.redirectStackEntryTargets(chosen, List.of(replacement));
				logEntry("Effect: " + chosen.source().name() + "'s " + entryTypeLabel(chosen)
						+ " is now choosing " + (newCard != null ? newCard.name() : "a new target")
						+ " instead");
			}

			/** Lets the player settle which eligible entry to redirect; the AI takes the topmost. */
			private StackEntry pickRedirectEntry(List<StackEntry> eligible) {
				String[] options = new String[eligible.size()];
				for (int i = 0; i < eligible.size(); i++) {
					StackEntry e = eligible.get(i);
					options[i] = e.source().name() + " (" + entryTypeLabel(e) + ", "
							+ (e.isP1() ? "P1" : "P2") + ")";
				}
				return pickOneStackEntry(eligible,
						() -> mw.showEffectOptionDialog(
								"Choose 1 Summon or ability to redirect:", "Redirect Target", options),
						() -> {
							StackEntry pick = eligible.get(eligible.size() - 1);
							logEntry("[AI] Chose to redirect: " + pick.source().name());
							return pick;
						});
			}

			/** The card {@code entry} is currently choosing — what "another" excludes. */
			private CardData currentTargetOf(StackEntry entry) {
				List<ForwardTarget> chosen = mw.liveTargets(entry, false);
				return chosen == null || chosen.isEmpty() ? null
						: mw.fieldCardDataOrNull(chosen.get(0));
			}

			/**
			 * The source card's own slot, or {@code null} when it cannot legally be chosen by
			 * {@code entry} — the "if possible" on Edge and Calbrena, which covers the source
			 * having left the field as well as protection against being chosen.
			 */
			private ForwardTarget sourceAsRedirectTarget(StackEntry entry, CardData source) {
				ForwardTarget slot = mw.redirectSourceSlot(entry, source, isP1);
				if (slot == null)
					logEntry(source.name() + " cannot be chosen by " + entry.source().name()
							+ "'s effect — no redirect");
				return slot;
			}

			/**
			 * The optional player pick shared by Faris, Wicked Mask and Aemo. Returns {@code null}
			 * when nothing qualifies or the player declines — both legal outcomes of "You may".
			 */
			private ForwardTarget askForRedirectTarget(StackEntry entry,
					List<ForwardTarget> candidates, String poolDescription) {
				if (candidates.isEmpty()) {
					logEntry("No " + poolDescription + " is a valid choice — no redirect");
					return null;
				}
				// A field card, so it crosses as a target code: the candidate list is built from this
				// seat's point of view, and a position in it would name different cards on each client.
				List<ForwardTarget> picked = mw.selectChosenTargets(isP1, candidates, 1,
						"Redirect Target", "Waiting for your opponent to choose a new target...",
						() -> {
							// "You may" — declining is a legal outcome, so the list carries its own opt-out.
							String[] options = new String[candidates.size() + 1];
							for (int i = 0; i < candidates.size(); i++) {
								ForwardTarget t = candidates.get(i);
								options[i] = mw.fieldCardDataOrNull(t).name()
										+ (t.isP1() ? " (yours)" : " (opponent's)");
							}
							options[candidates.size()] = "Don't redirect";
							int idx = mw.showEffectOptionDialog(
									"Choose the new target for " + entry.source().name() + "'s effect:",
									"Redirect Target", options);
							return idx >= 0 && idx < candidates.size()
									? List.of(candidates.get(idx)) : List.of();
						},
						() -> {
							ForwardTarget pick = mw.cpuSeat().bestRedirect(entry, candidates);
							logEntry("[AI] redirects onto " + mw.fieldCardDataOrNull(pick).name());
							return List.of(pick);
						});
				if (picked.isEmpty()) {
					logEntry("Declined to redirect " + entry.source().name() + "'s effect");
					return null;
				}
				return picked.get(0);
			}

			private String entryTypeLabel(StackEntry e) {
				return e.isSummon() ? "Summon" : e.isAutoAbility() ? "auto-ability"
						: e.isSpecialAbility() ? "special ability" : "action ability";
			}

			@Override public void forceTargetToBreakZone(ForwardTarget t) {
				mw.pendingCostBreakDestLabel = t.isP1() ? mw.p1BreakLabel : mw.p2BreakLabel;
				switch (t.zone()) {
					case FORWARD -> putForwardIntoBreakZone(t);
					case BACKUP  -> { if (t.isP1()) mw.autoAbilityTriggers.breakP1BackupSlot(t.idx()); else mw.breakP2BackupSlot(t.idx()); }
					case MONSTER -> { if (t.isP1()) mw.autoAbilityTriggers.breakP1MonsterSlot(t.idx()); else mw.breakP2MonsterSlot(t.idx()); }
				}
			}

			/**
			 * The Forward at {@code t} put into the Break Zone. A put is not a break, so "cannot be
			 * broken" does not stop it and it does not count as a Forward broken this turn. "Cannot be
			 * put into the Break Zone by your opponent's effects" does, and stops only this: 10-069R
			 * Gilgamesh's own reminder says he goes there when he is broken.
			 */
			private void putForwardIntoBreakZone(ForwardTarget t) {
				List<CardData> row = t.isP1() ? mw.p1ForwardCards : mw.p2ForwardCards;
				if (t.idx() < 0 || t.idx() >= row.size()) return;
				CardData card = row.get(t.idx());
				if (t.isP1() != isP1
						&& ActionResolver.hasCannotBePutIntoBzByOppFieldAbility(card, mw.damageReceivedBy(t.isP1()))) {
					logEntry((t.isP1() ? "" : "[P2] ") + card.name() + " cannot be put into the Break Zone by opponent's effects");
					return;
				}
				if (t.isP1()) mw.putP1ForwardIntoBreakZone(t.idx());
				else          mw.putP2ForwardIntoBreakZone(t.idx());
			}

			/**
			 * The row is taken whole off the board rather than through {@link #selectCharacters}:
			 * the effect divides <em>all</em> the Forwards its opponent controls, so nothing is
			 * chosen, no "cannot be chosen" shield applies and no chosen-by-opponent trigger fires.
			 *
			 * <p>The two questions are put in the order the card prints them and each is answered
			 * by a different seat, so on a networked table one client sends the division and waits
			 * for the selection while the other does the reverse. An answer that does not survive
			 * its legality check comes back empty, and the effect then does nothing at all — a
			 * half-applied division would put the two boards further apart than an abandoned one.
			 */
			@Override public void divideOpponentForwardsIntoGroups(int groupCount) {
				List<CardData> oppForwards =
						new ArrayList<>(isP1 ? mw.p2ForwardCards : mw.p1ForwardCards);
				if (oppForwards.isEmpty()) {
					logEntry("Divide into groups — opponent controls no Forwards");
					return;
				}
				List<Integer> assignment =
						mw.divideForwardsIntoGroups(isP1, oppForwards, groupCount);
				if (!MainWindow.isGroupAssignment(assignment, oppForwards.size(), groupCount)) {
					logEntry("Divide into groups — no division was made");
					return;
				}
				for (int g = 0; g < groupCount; g++) {
					StringBuilder members = new StringBuilder();
					for (int i = 0; i < oppForwards.size(); i++) {
						if (assignment.get(i) != g) continue;
						if (members.length() > 0) members.append(", ");
						members.append(oppForwards.get(i).name());
					}
					logEntry("Group " + (g + 1) + ": "
							+ (members.length() == 0 ? "(no Forwards)" : members));
				}

				int kept = mw.selectGroupToKeep(!isP1, oppForwards, assignment, groupCount);
				if (kept < 0) {
					logEntry("Divide into groups — no group was chosen");
					return;
				}
				logEntry("[Opponent] Keeps group " + (kept + 1));

				mw.putUnkeptForwardGroupsIntoBreakZone(this, !isP1, assignment, groupCount, kept);
			}

			@Override public void opponentMillCards(int count) {
				millTop(!isP1, count);
			}

			@Override public void opponentMillIfSameElementDraw(int millCount, int drawCount) {
				List<CardData> milled = millOpponentTop(millCount);
				if (milled.size() < 2) return;
				// Check if all milled cards share at least one common element
				boolean sameElement = false;
				for (String e : List.of("fire","ice","wind","earth","lightning","water","light","dark")) {
					boolean allHave = true;
					for (CardData c : milled) if (!c.containsElement(e)) { allHave = false; break; }
					if (allHave) { sameElement = true; break; }
				}
				if (sameElement) {
					logEntry("All milled cards share an element — draw " + drawCount);
					drawCards(drawCount);
				} else {
					logEntry("Milled cards do not share an element — no draw");
				}
			}

			@Override public void opponentMillIfSameTypeDraw(int millCount, int drawCount) {
				List<CardData> milled = millOpponentTop(millCount);
				if (milled.size() < 2) return;
				String type = milled.get(0).type();
				boolean sameType = milled.stream().allMatch(c -> c.type().equalsIgnoreCase(type));
				if (sameType) {
					logEntry("All milled cards are " + type + "s — draw " + drawCount);
					drawCards(drawCount);
				} else {
					logEntry("Milled cards are not all the same type — no draw");
				}
			}

			/** Mills up to {@code millCount} cards off the opponent's deck, animated, and returns them. */
			private List<CardData> millOpponentTop(int millCount) {
				return millTop(!isP1, millCount);
			}

			// Every card there is goes, and a deck shorter than the count has not done it: "put the top 3
			// cards of your deck into the Break Zone. When you do so, …" mills the 2 that are left and
			// triggers nothing after (the FAQ for 22-005R Ignacio, 22-079L Seifer, 18-009H Tidus) — the
			// convention selfDiscard keeps for a discard that falls short.
			@Override public void millCards(int count) {
				if (millTop(isP1, count).size() < count) markEffectFizzled();
			}

			/**
			 * Mills up to {@code count} cards off {@code deckIsP1}'s deck into its owner's Break Zone,
			 * animated, and returns them. Relative to the side, not the seat: both public forms used to
			 * name P1's and P2's deck outright, so a P2 "put the top 2 cards of your deck into the Break
			 * Zone" (22-084R Fujin) milled P1. Each card is announced to the mill watchers as it lands.
			 */
			private List<CardData> millTop(boolean deckIsP1, int count) {
				Deque<CardData> deck = deckIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				JLayeredPane lp = mw.frame.getRootPane().getLayeredPane();
				JLabel deckLbl  = deckIsP1 ? mw.p1DeckLabel  : mw.p2DeckLabel;
				JLabel breakLbl = deckIsP1 ? mw.p1BreakLabel : mw.p2BreakLabel;
				Point start = SwingUtilities.convertPoint(deckLbl,  deckLbl.getWidth() / 2,  deckLbl.getHeight() / 2,  lp);
				Point end   = SwingUtilities.convertPoint(breakLbl, breakLbl.getWidth() / 2, breakLbl.getHeight() / 2, lp);
				BufferedImage img = CardAnimation.fieldCard(mw.loadCardbackImage());
				List<CardData> milled = new ArrayList<>();
				mw.lastMilledCards = milled;
				for (int i = 0; i < count && !deck.isEmpty(); i++) {
					CardData card = deck.pop();
					// addToBreakZone places the card by its owner; a card in a deck belongs to that deck's player.
					mw.gameState.getIdentity().putIfAbsent(card, deckIsP1);
					mw.addToBreakZoneFromDeck(card);
					logEntry((deckIsP1 ? "[P1] " : "[P2] ") + "Mill: \"" + card.name() + "\" → Break Zone");
					mw.cardSlideAnimator.startSlide(img, start, end, i * 5);
					milled.add(card);
				}
				if (!milled.isEmpty()) {
					if (deckIsP1) { mw.refreshP1DeckLabel(); mw.refreshP1BreakLabel(); }
					else          { mw.refreshP2DeckLabel(); mw.refreshP2BreakLabel(); }
				}
				// The "put from the deck into the Break Zone" triggers fired as each card arrived
				// (MainWindow.addToBreakZoneFromDeck), and only for the ones that did.
				return milled;
			}


	// =========================================================================================
	// Reveal effects driven by a dialog
	// =========================================================================================
			@Override public void revealOpponentHand() {
				List<CardData> hand = mw.playerHand(!isP1);
				if (hand.isEmpty()) {
					logEntry("Opponent's hand is empty.");
					return;
				}
				StringBuilder sb = new StringBuilder((isP1 ? "" : "[P2] ") + "Opponent's hand revealed: ");
				for (int i = 0; i < hand.size(); i++) {
					if (i > 0) sb.append(", ");
					sb.append(hand.get(i).name());
				}
				logEntry(sb.toString());
				mw.noteShownInHand(!isP1, hand);
				// The window is for the player looking. When P2 resolves this it is P1's own hand
				// being shown, which P1 already holds — the eyes on their fan say what P2 now knows.
				if (!isP1) return;

				JDialog dlg = new JDialog(mw.frame, "Opponent's Hand (" + hand.size() + " cards)", false);
				dlg.setResizable(false);
				dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

				JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
				for (CardData cd : hand) {
					JLabel lbl = new JLabel("...", SwingConstants.CENTER);
					lbl.setPreferredSize(new Dimension(CARD_W, CARD_H));
					lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
					lbl.setOpaque(true);
					lbl.setBackground(Color.DARK_GRAY);
					lbl.setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
					lbl.addMouseListener(new MouseAdapter() {
						@Override public void mouseEntered(MouseEvent e) { mw.showZoomAt(cd.imageUrl()); }
						@Override public void mouseExited(MouseEvent e)  { mw.hideZoom(); }
					});
					new SwingWorker<ImageIcon, Void>() {
						@Override protected ImageIcon doInBackground() throws Exception {
							Image img = ImageCache.load(cd.imageUrl());
							return img == null ? null
									: CardAnimation.cardIcon(img, CARD_W, CARD_H);
						}
						@Override protected void done() {
							try {
								ImageIcon icon = get();
								if (icon != null) { lbl.setIcon(icon); lbl.setText(null); }
							} catch (InterruptedException | ExecutionException ignored) {}
						}
					}.execute();

					JPanel wrapper = new JPanel(new BorderLayout(0, 4));
					wrapper.setBackground(cardsPanel.getBackground());
					JLabel nameLabel = new JLabel(cd.name(), SwingConstants.CENTER);
					nameLabel.setFont(FontLoader.loadPixelFont(9));
					nameLabel.setPreferredSize(new Dimension(CARD_W, 18));
					wrapper.add(lbl,       BorderLayout.CENTER);
					wrapper.add(nameLabel, BorderLayout.SOUTH);
					cardsPanel.add(wrapper);
				}

				JScrollPane scrollPane = new JScrollPane(cardsPanel,
						JScrollPane.VERTICAL_SCROLLBAR_NEVER,
						JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
				scrollPane.setPreferredSize(new Dimension(
						Math.min(hand.size() * (CARD_W + 16) + 16, 900), CARD_H + 60));

				int[] countdown = { 10 };
				boolean vsCpu = mw.isP2Cpu();
				JLabel countdownLabel = new JLabel(vsCpu ? "" : "Closing in 10...", SwingConstants.CENTER);
				countdownLabel.setFont(FontLoader.loadPixelFont(10));

				JButton okBtn = new JButton("OK");
				okBtn.setFont(FontLoader.loadPixelFont(11));
				okBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });

				JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
				if (!vsCpu) south.add(countdownLabel);
				south.add(okBtn);
				south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));

				dlg.getContentPane().setLayout(new BorderLayout(0, 4));
				dlg.getContentPane().add(scrollPane, BorderLayout.CENTER);
				dlg.getContentPane().add(south,      BorderLayout.SOUTH);
				dlg.pack();
				dlg.setLocationRelativeTo(mw.frame);
				dlg.setVisible(true);

				if (!vsCpu) {
					Timer[] timerRef = { null };
					timerRef[0] = new Timer(1000, null);
					timerRef[0].addActionListener(te -> {
						countdown[0]--;
						if (countdown[0] <= 0) { timerRef[0].stop(); mw.hideZoom(); dlg.dispose(); }
						else countdownLabel.setText("Closing in " + countdown[0] + "...");
					});
					timerRef[0].start();
				}
			}

			@Override public void revealTopDeckCard(List<RevealClause> clauses, boolean opponentDeck) {
				// opponentDeck is relative to the acting player: own deck = isP1 XOR opponentDeck selects P1 deck
				boolean revealFromP1 = isP1 != opponentDeck;
				Deque<CardData> deck = revealFromP1
						? mw.gameState.getP1MainDeck()
						: mw.gameState.getP2MainDeck();
				Runnable refreshDeck = revealFromP1 ? mw::refreshP1DeckLabel : mw::refreshP2DeckLabel;
				String p = isP1 ? "" : "[P2] ";
				String deckLabel = opponentDeck ? "opponent's deck" : "your deck";
				if (deck.isEmpty()) {
					logEntry(p + "Reveal: " + deckLabel + " is empty.");
					return;
				}
				CardData card = deck.pollFirst();
				logEntry(p + "Revealed from " + deckLabel + ": " + card.name() + " (" + card.type() + ")");

				boolean castFreeApplicable = (card.isSummon() &&
						clauses.stream().anyMatch(c -> "castSummonFree".equals(c.cardOp())))
						|| clauses.stream().anyMatch(c -> "mayPlayOntoField".equals(c.cardOp())
								&& c.condition().test(card));
				boolean castPaidApplicable = clauses.stream()
						.anyMatch(c -> "castSummonPaid".equals(c.cardOp()) && c.condition().test(card));
				// Shows the card with a button for each offer beside Decline, and answers which was taken; -1 for none.
				ToIntFunction<List<MainWindow.RevealOffer>> shownHere = offers -> {
					int[] activated = {-1};
					JDialog dlg = new JDialog(mw.frame, "Reveal", true);
					dlg.setResizable(false);
					dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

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
							return img == null ? null
									: CardAnimation.cardIcon(img, CARD_W, CARD_H);
						}
						@Override protected void done() {
							try {
								ImageIcon icon = get();
								if (icon != null) { cardLabel.setIcon(icon); cardLabel.setText(null); }
							} catch (InterruptedException | ExecutionException ignored) {}
						}
					}.execute();

					JPanel wrapper = new JPanel(new BorderLayout(0, 4));
					wrapper.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
					JLabel nameLabel = new JLabel(card.name(), SwingConstants.CENTER);
					nameLabel.setFont(FontLoader.loadPixelFont(9));
					nameLabel.setPreferredSize(new Dimension(CARD_W, 18));
					wrapper.add(cardLabel,  BorderLayout.CENTER);
					wrapper.add(nameLabel,  BorderLayout.SOUTH);

					JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
					south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
					if (!offers.isEmpty()) {
						JButton declineBtn = new JButton("Decline");
						declineBtn.setFont(FontLoader.loadPixelFont(11));
						declineBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
						south.add(declineBtn);
						for (int i = 0; i < offers.size(); i++) {
							int offer = i;
							JButton takeBtn = new JButton(offers.get(i).label());
							takeBtn.setFont(FontLoader.loadPixelFont(11));
							takeBtn.setEnabled(offers.get(i).payable());
							takeBtn.addActionListener(ae -> { activated[0] = offer; mw.hideZoom(); dlg.dispose(); });
							south.add(takeBtn);
						}
					} else {
						JButton okBtn = new JButton("OK");
						okBtn.setFont(FontLoader.loadPixelFont(11));
						okBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
						south.add(okBtn);
					}

					dlg.getContentPane().setLayout(new BorderLayout(0, 4));
					dlg.getContentPane().add(wrapper, BorderLayout.CENTER);
					dlg.getContentPane().add(south,   BorderLayout.SOUTH);
					dlg.pack();
					dlg.setLocationRelativeTo(mw.frame);
					dlg.setVisible(true); // modal — blocks until dismissed
					return activated[0];
				};
				// The offer to play the card or cast it is its controller's, whichever client they sit at; the
				// CPU takes a free one. With nothing to decide, the card is only shown.
				Runnable paidCast = castPaidApplicable ? mw.offerRevealedCast(card, isP1, shownHere) : null;
				boolean taken = false;
				if (castFreeApplicable)
					taken = mw.decideYesNo(isP1, "Waiting for your opponent to decide on " + card.name() + "...",
							() -> shownHere.applyAsInt(List.of(new MainWindow.RevealOffer("OK", true))) == 0, () -> true);
				else if (isP1 && !castPaidApplicable)
					shownHere.applyAsInt(List.of());

				// Every matching clause resolves, in printed order: the "If it is …" sentences are
				// independent, and a multi-Element card can meet two of them — 28-029C Shantotto's
				// Ice/Fire reveal both makes the opponent discard and draws, and 17-059C Hope's Category
				// XIII Character goes to the hand and also activates him. The card can only go one
				// place, so once it has one — moved by a clause, or put back on the deck for an effect —
				// a later clause that would move it is skipped.
				boolean cardPlaced = false;
				boolean anyMatched = false;
				for (RevealClause clause : clauses) {
					if (!clause.condition().test(card)) continue;
					anyMatched = true;
					logEntry(p + "Condition matched for " + card.name());
					if (clause.cardOp() != null && cardPlaced) continue;
					// A card that may not enter the field stays where it is — on top of the deck. A
					// revealed Arc beside the Arc already there "cannot be played" (27-017R Luneth's
					// FAQ); played anyway, the uniqueness rule took both.
					if (clause.cardOp() != null && clause.cardOp().startsWith("playOntoField")
							|| "mayPlayOntoField".equals(clause.cardOp())) {
						if (!mw.effectMayPlayOntoField(card, isP1, false)) {
							logEntry(p + card.name() + " cannot be played onto the field — it stays on top of the deck");
							deck.addFirst(card);
							mw.noteKnownInDeck(card);
							refreshDeck.run();
							return;
						}
					}
					if (clause.cardOp() != null) {
						switch (clause.cardOp()) {
							case "playOntoField", "mayPlayOntoField" -> {
								if ("mayPlayOntoField".equals(clause.cardOp()) && !taken) {
									logEntry(card.name() + " — play declined, returned to top of deck");
									deck.addFirst(card);
									mw.noteKnownInDeck(card);
									refreshDeck.run();
									return;
								}
								logEntry(p + card.name() + " played from reveal onto field");
								if (isP1) {
									if (card.isBackup())       mw.placeCardInFirstBackupSlot(card);
									else if (card.isMonster()) mw.placeCardInMonsterZone(card);
									else                       mw.placeCardInForwardZone(card);
								} else {
									if (card.isBackup())       mw.placeP2CardInFirstBackupSlot(card);
									else if (card.isMonster()) mw.placeP2CardInMonsterZone(card);
									else                       mw.placeP2CardInForwardZone(card);
								}
							}
							case "playOntoFieldDull" -> {
								logEntry(p + card.name() + " played from reveal onto field (dull)");
								if (isP1) {
									if (card.isBackup()) {
										mw.placeCardInFirstBackupSlot(card);
									} else if (card.isMonster()) {
										mw.placeCardInMonsterZone(card);
										int idx = mw.p1MonsterCards.size() - 1;
										mw.p1MonsterStates.set(idx, CardState.DULL);
										mw.refreshP1MonsterSlot(idx);
									} else {
										mw.placeCardInForwardZone(card);
										dullP1Forward(mw.p1ForwardCards.size() - 1);
									}
								} else {
									if (card.isBackup()) {
										mw.placeP2CardInFirstBackupSlot(card);
									} else if (card.isMonster()) {
										mw.placeP2CardInMonsterZone(card);
										int idx = mw.p2MonsterCards.size() - 1;
										mw.p2MonsterStates.set(idx, CardState.DULL);
										mw.refreshP2MonsterSlot(idx);
									} else {
										mw.placeP2CardInForwardZone(card);
										dullP2Forward(mw.p2ForwardCards.size() - 1);
									}
								}
							}
							case "addToHand" -> {
								if (isP1) {
									mw.gameState.getP1Hand().add(card);
									mw.animateCardDraw(true, 1);
									mw.refreshP1HandLabel();
								} else {
									mw.gameState.getP2Hand().add(card);
									mw.refreshP2HandCountLabel();
								}
								mw.noteShownInHand(isP1, List.of(card));
								logEntry(p + card.name() + " added to hand from reveal");
							}
							case "putToBreakZone" -> {
								mw.addToBreakZone(card);
								logEntry(p + card.name() + " put into Break Zone from reveal");
								if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
							}
							case "castSummonFree" -> {
								if (!taken) {
									logEntry(card.name() + " — free cast declined, returned to top of deck");
									deck.addFirst(card);
									mw.noteKnownInDeck(card);
									refreshDeck.run();
									return;
								}
								logEntry(p + card.name() + " — cast for free from reveal");
								mw.noteSummonCast(card, isP1);
								mw.showFreeSummonOnStack(card, isP1);
							}
							case "castSummonPaid" -> {
								if (paidCast == null) {
									logEntry(p + card.name() + " — not cast, returned to top of deck");
									deck.addFirst(card);
									mw.noteKnownInDeck(card);
									refreshDeck.run();
									return;
								}
								logEntry(p + card.name() + " — cast from reveal");
								paidCast.run();
							}
						}
						refreshDeck.run();
						cardPlaced = true;
						continue;
					}
					// Standalone effect — a card still in the air goes back on top of its deck first,
					// so any subsequent draw includes it
					if (!cardPlaced) {
						deck.addFirst(card);
						mw.noteKnownInDeck(card);
						refreshDeck.run();
						cardPlaced = true;
					}
					clause.effect().accept(this);
				}
				if (anyMatched) return;
				// No clause matched — put card back on top
				logEntry(p + "No condition matched — returning " + card.name() + " to top of " + deckLabel);
				deck.addFirst(card);
				mw.noteKnownInDeck(card);
				refreshDeck.run();
			}

			@Override public void revealTopDeckCostParityEffect(java.util.function.Consumer<GameContext> onEven,
					java.util.function.Consumer<GameContext> onOdd, boolean addRevealedToHand) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) { logEntry((isP1 ? "" : "[P2] ") + "Reveal: deck is empty."); return; }
				CardData card = deck.pollFirst();
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
				logEntry((isP1 ? "" : "[P2] ") + "Revealed: " + card.name() + " (cost " + card.cost() + ")");

				if (isP1) {
					JDialog dlg = new JDialog(mw.frame, "Reveal", true);
					dlg.setResizable(false);
					dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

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
							return img == null ? null
									: CardAnimation.cardIcon(img, CARD_W, CARD_H);
						}
						@Override protected void done() {
							try {
								ImageIcon icon = get();
								if (icon != null) { cardLabel.setIcon(icon); cardLabel.setText(null); }
							} catch (InterruptedException | ExecutionException ignored) {}
						}
					}.execute();

					JPanel wrapper = new JPanel(new BorderLayout(0, 4));
					wrapper.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
					JLabel nameLabel = new JLabel(card.name(), SwingConstants.CENTER);
					nameLabel.setFont(FontLoader.loadPixelFont(9));
					nameLabel.setPreferredSize(new Dimension(CARD_W, 18));
					wrapper.add(cardLabel,  BorderLayout.CENTER);
					wrapper.add(nameLabel,  BorderLayout.SOUTH);

					JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
					south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
					JButton okBtn = new JButton("OK");
					okBtn.setFont(FontLoader.loadPixelFont(11));
					okBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
					south.add(okBtn);

					dlg.getContentPane().setLayout(new BorderLayout(0, 4));
					dlg.getContentPane().add(wrapper, BorderLayout.CENTER);
					dlg.getContentPane().add(south,   BorderLayout.SOUTH);
					dlg.pack();
					dlg.setLocationRelativeTo(mw.frame);
					dlg.setVisible(true); // modal — blocks until dismissed
				}

				boolean even = (card.cost() % 2 == 0);
				logEntry((isP1 ? "" : "[P2] ") + "Cost " + card.cost() + " is " + (even ? "even" : "odd")
						+ " — applying " + (even ? "even" : "odd") + " branch");
				(even ? onEven : onOdd).accept(this);

				if (!addRevealedToHand) {
					// Named no disposition, so it goes back where it was revealed from. Pushed
					// rather than dropped: the card was already taken off the deck above to be
					// shown, and losing it here would mill the player one card per use.
					deck.addFirst(card);
					mw.noteKnownInDeck(card);
					if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
					logEntry((isP1 ? "" : "[P2] ") + card.name() + " returned to the top of the deck");
					return;
				}
				if (isP1) {
					mw.gameState.getP1Hand().add(card);
					mw.animateCardDraw(true, 1);
					mw.refreshP1HandLabel();
				} else {
					mw.gameState.getP2Hand().add(card);
					mw.refreshP2HandCountLabel();
				}
				mw.noteShownInHand(isP1, List.of(card));
				logEntry((isP1 ? "" : "[P2] ") + card.name() + " added to hand from reveal");
			}

			/**
			 * "Each player reveals the top card of their deck. Each player who revealed … may play it
			 * onto the field."
			 *
			 * <p>Both cards are turned up before either player is asked, so each decides knowing what
			 * the other revealed. They are then asked a seat at a time, controller first. That order is
			 * what makes the two clients agree: each seats its own player as P1, so running it as
			 * {@code isP1} then {@code !isP1} has both walk the same two players in the same
			 * order — and it falls out that each client asks its own player exactly once and
			 * waits for the other exactly once.
			 */
			@Override public void revealEachPlayerTopDeckMayPlay(Predicate<CardData> eligibleCondition) {
				CardData own    = revealTopOfDeck(isP1);
				CardData theirs = revealTopOfDeck(!isP1);
				offerRevealedTopCard(isP1,  own,    theirs, eligibleCondition);
				offerRevealedTopCard(!isP1, theirs, own,    eligibleCondition);
			}

			/** Turns up the top card of a seat's deck, which stays there; {@code null} for an empty deck. */
			private CardData revealTopOfDeck(boolean seatIsP1) {
				CardData card = (seatIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).peekFirst();
				if (card == null) {
					logEntry("Reveal: " + (seatIsP1 ? "P1" : "P2") + "'s deck is empty.");
					return null;
				}
				mw.noteKnownInDeck(card);
				// A reveal is public, so both clients name the card whichever seat turned it up.
				logEntry((seatIsP1 ? "P1" : "P2") + " revealed: " + card.name() + " (" + card.type() + ")");
				return card;
			}

			/**
			 * One seat's answer to the above: ask them whether to play {@code card}, the top card of
			 * their deck, and carry it out. The card is fixed — the deck decides it — so the only thing
			 * that crosses the wire is the yes or no.
			 *
			 * @param otherRevealed what the other player turned up; {@code null} for nothing
			 */
			private void offerRevealedTopCard(boolean seatIsP1, CardData card, CardData otherRevealed,
					Predicate<CardData> eligibleCondition) {
				if (card == null) return;
				Deque<CardData> deck = seatIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				boolean wanted   = eligibleCondition.test(card);
				boolean eligible = wanted && !cannotEnterField(card, seatIsP1, false, "deck");
				boolean cpuMayPlay = eligible && !aiAvoidsDuplicate(seatIsP1, card);
				List<String> notes = new ArrayList<>();
				if (wanted && !eligible) notes.add("It cannot enter your field");
				if (otherRevealed != null) notes.add("Opponent revealed: " + otherRevealed.name());

				List<Integer> answer = mw.decide(PlayerChoice.by(seatIsP1, ChoiceKind.REVEAL_MAY_PLAY)
						.prompting("Waiting for your opponent to decide on the card they revealed...")
						.locally(() -> showRevealMayPlayDialog(card, eligible, notes) ? List.of(1) : List.of(0))
						.byCpu(()   -> List.of(cpuMayPlay ? 1 : 0))
						.legalWhen(a -> a.size() == 1 && (a.get(0) == 0 || (a.get(0) == 1 && eligible)),
								"that card is not one they may play here"));

				boolean play = !answer.isEmpty() && answer.get(0) == 1;
				// The spectator's view of the other seat's reveal. Only worth a dialog against the
				// AI: a remote opponent has already held this client on the wait prompt above.
				if (!seatIsP1 && mw.isP2Cpu()) showRevealSpectatorDialog(card, play);

				if (play) {
					deck.removeIf(c -> c == card);
					logEntry((seatIsP1 ? "P1" : "P2") + " plays " + card.name() + " onto field from reveal");
					mw.entryOrigin.put(card, MainWindow.EntryOrigin.DECK);
					placeOnField(card, seatIsP1);
				} else {
					logEntry((seatIsP1 ? "P1" : "P2") + " leaves " + card.name() + " on top of the deck");
				}
				if (seatIsP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}

			/**
			 * Whether playing {@code card} would put a second copy of a non-multicard on that
			 * side, now or when one arriving from Warp lands ({@link MainWindow#clashesOnFieldOrFromWarp})
			 * — the same check {@link ComputerPlayer} makes before any ordinary play, so the AI
			 * behaves the same way here as it does everywhere else.
			 */
			private boolean aiAvoidsDuplicate(boolean seatIsP1, CardData card) {
				return !card.multicard() && mw.clashesOnFieldOrFromWarp(card, seatIsP1);
			}

			/**
			 * Shows the local player the card they revealed and returns whether they played it.
			 * When {@code mayPlay} is false there is nothing to decide and the dialog is only
			 * telling them what came up.
			 *
			 * @param notes lines to show above the buttons
			 */
			private boolean showRevealMayPlayDialog(CardData card, boolean mayPlay, List<String> notes) {
				boolean[] play = { false };
				JDialog dlg = new JDialog(mw.frame, "Reveal", true);
				dlg.setResizable(false);
				dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

				JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
				south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
				if (mayPlay) {
					JButton declineBtn = new JButton("Decline");
					declineBtn.setFont(FontLoader.loadPixelFont(11));
					declineBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
					JButton okBtn = new JButton("Play onto field");
					okBtn.setFont(FontLoader.loadPixelFont(11));
					okBtn.addActionListener(ae -> { play[0] = true; mw.hideZoom(); dlg.dispose(); });
					south.add(declineBtn);
					south.add(okBtn);
				} else {
					JButton okBtn = new JButton("OK");
					okBtn.setFont(FontLoader.loadPixelFont(11));
					okBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
					south.add(okBtn);
				}
				JPanel notesAndButtons = new JPanel(new BorderLayout());
				if (!notes.isEmpty()) {
					JPanel lines = new JPanel(new GridLayout(0, 1, 0, 2));
					lines.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
					for (String note : notes) {
						JLabel line = new JLabel(note, SwingConstants.CENTER);
						line.setFont(FontLoader.loadPixelFont(9));
						lines.add(line);
					}
					notesAndButtons.add(lines, BorderLayout.NORTH);
				}
				notesAndButtons.add(south, BorderLayout.CENTER);
				showRevealCardDialog(dlg, card, card.name(), notesAndButtons);
				return play[0];
			}

			/** The other seat's reveal, shown to this client after that seat has decided. */
			private void showRevealSpectatorDialog(CardData card, boolean played) {
				JDialog dlg = new JDialog(mw.frame, "Opponent Reveal", true);
				dlg.setResizable(false);
				dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

				JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
				south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
				JButton okBtn = new JButton("OK");
				okBtn.setFont(FontLoader.loadPixelFont(11));
				okBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
				south.add(okBtn);
				showRevealCardDialog(dlg, card, card.name() + (played ? " → field" : " → deck"), south);
			}

			/** The card art, its caption and the caller's buttons, shown modally. */
			private void showRevealCardDialog(JDialog dlg, CardData card, String caption, JPanel south) {
				JLabel cardLabel = new JLabel("...", SwingConstants.CENTER);
				cardLabel.setPreferredSize(new Dimension(CARD_W, CARD_H));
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
						try { ImageIcon icon = get(); if (icon != null) { cardLabel.setIcon(icon); cardLabel.setText(null); } }
						catch (InterruptedException | ExecutionException ignored) {}
					}
				}.execute();

				JPanel wrapper = new JPanel(new BorderLayout(0, 4));
				wrapper.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
				JLabel nameLabel = new JLabel(caption, SwingConstants.CENTER);
				nameLabel.setFont(FontLoader.loadPixelFont(9));
				nameLabel.setPreferredSize(new Dimension(CARD_W, 18));
				wrapper.add(cardLabel, BorderLayout.CENTER);
				wrapper.add(nameLabel, BorderLayout.SOUTH);

				dlg.getContentPane().setLayout(new BorderLayout(0, 4));
				dlg.getContentPane().add(wrapper, BorderLayout.CENTER);
				dlg.getContentPane().add(south,   BorderLayout.SOUTH);
				dlg.pack();
				dlg.setLocationRelativeTo(mw.frame);
				dlg.setVisible(true);
			}

			@Override public void revealTopBreakSameCostAddToHand() {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) {
					logEntry("Deck is empty — effect fizzles");
					markEffectFizzled();
					return;
				}
				CardData card = deck.pollFirst();
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
				logEntry((isP1 ? "" : "[P2] ") + "Revealed from top of deck: " + card.name() + " (cost " + card.cost() + ")");

				if (isP1) {
					JDialog dlg = new JDialog(mw.frame, "Reveal", true);
					dlg.setResizable(false);
					dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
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
							try { ImageIcon icon = get(); if (icon != null) { cardLabel.setIcon(icon); cardLabel.setText(null); } }
							catch (InterruptedException | ExecutionException ignored) {}
						}
					}.execute();
					JPanel wrapper = new JPanel(new BorderLayout(0, 4));
					wrapper.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
					JLabel nameLabel = new JLabel(card.name() + " (cost " + card.cost() + ")", SwingConstants.CENTER);
					nameLabel.setFont(FontLoader.loadPixelFont(9));
					nameLabel.setPreferredSize(new Dimension(CARD_W, 18));
					wrapper.add(cardLabel, BorderLayout.CENTER);
					wrapper.add(nameLabel, BorderLayout.SOUTH);
					JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
					south.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
					JButton okBtn = new JButton("OK");
					okBtn.setFont(FontLoader.loadPixelFont(11));
					okBtn.addActionListener(ae -> { mw.hideZoom(); dlg.dispose(); });
					south.add(okBtn);
					dlg.getContentPane().setLayout(new BorderLayout(0, 4));
					dlg.getContentPane().add(wrapper, BorderLayout.CENTER);
					dlg.getContentPane().add(south,   BorderLayout.SOUTH);
					dlg.pack();
					dlg.setLocationRelativeTo(mw.frame);
					dlg.setVisible(true);
				}

				// Break all opponent Forwards with the same cost as the revealed card
				applyMassFieldEffect(GameContext.MassAction.BREAK, true, false, false,
						true, false, null, card.cost(), null, -1, null, null);

				// Add the revealed card to hand
				if (isP1) {
					mw.gameState.getP1Hand().add(card);
					mw.animateCardDraw(true, 1);
					mw.refreshP1HandLabel();
				} else {
					mw.gameState.getP2Hand().add(card);
					mw.refreshP2HandCountLabel();
				}
				mw.noteShownInHand(isP1, List.of(card));
				logEntry((isP1 ? "" : "[P2] ") + card.name() + " added to hand");
			}


	// =========================================================================================
	// Playing and casting from hand
	// =========================================================================================
			@Override public CardData playCharacterFromHand(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, int costVal, String costCmp, int costVal2,
					String jobFilter, String cardNameFilter, String categoryFilter,
					String elementFilter, String excludeName, boolean entersDull, String excludeElement,
					boolean suppressAutoAbility, String withTrait) {
				CardData played = playCharacterFromHandFor(isP1, inclForwards, inclBackups, inclMonsters,
						costVal, costCmp, costVal2, jobFilter, cardNameFilter, categoryFilter,
						elementFilter, excludeName, entersDull, excludeElement, suppressAutoAbility,
						withTrait);
				if (played == null) markEffectFizzled();
				return played;
			}

			@Override public CardData bestPlayableFromHand(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, int costVal, String costCmp, int costVal2,
					String jobFilter, String cardNameFilter, String categoryFilter,
					String elementFilter, String excludeName, String excludeElement, String withTrait) {
				return bestPlayableFromHand(new HandPlayFilter(inclForwards, inclBackups, inclMonsters, costVal, costCmp,
						costVal2, jobFilter, cardNameFilter, categoryFilter, elementFilter, excludeName, excludeElement,
						withTrait), c -> false);
			}

			@Override public CardData bestPlayableFromHand(HandPlayFilter f, Predicate<CardData> leaveOut) {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<Integer> eligible = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++)
					if (playableFromHand(isP1, hand.get(i), f.inclForwards(), f.inclBackups(), f.inclMonsters(), f.costVal(),
							f.costCmp(), f.costVal2(), f.jobFilter(), f.cardNameFilter(), f.categoryFilter(), f.elementFilter(),
							f.excludeName(), f.excludeElement(), f.withTrait(), false)) eligible.add(i);
				int pick = aiPlayFromHand(hand, eligible,
						c -> leaveOut.test(c) || !c.multicard() && mw.clashesWithWarpArrival(c, isP1));
				return pick < 0 ? null : hand.get(pick);
			}

			/**
			 * The hand index among {@code eligible} the AI plays when a "play 1 … from your hand"
			 * effect lets it pick, or -1 to play none: the dearest card, the first of them on a tie,
			 * leaving out one {@code clashes} names. The play costs nothing, so the dearest is the
			 * most it saves — and an Onion Knight 1-181H just returned to hand by its own ability is
			 * never picked over the 4-cost Onion Knight beside it. A clashing card is no play at all:
			 * 26-038H Physalis's trigger resolves as Physalis comes back from Warp, and a second
			 * Physalis played from hand then goes to the Break Zone with the first as it lands.
			 */
			private static int aiPlayFromHand(List<CardData> hand, List<Integer> eligible, Predicate<CardData> clashes) {
				int best = -1;
				for (int i : eligible) {
					if (clashes.test(hand.get(i))) continue;
					if (best < 0 || hand.get(i).cost() > hand.get(best).cost()) best = i;
				}
				return best;
			}

			/**
			 * Whether a play-from-hand under these filters may take {@code card} out of
			 * {@code playerIsP1}'s hand — see {@link #playCharacterFromHandFor}. The player is named
			 * because it need not be the resolving one ("your opponent may play …").
			 *
			 * <p>{@code asPlayed} asks it of the play itself, which may not put the card where it
			 * cannot enter ({@link MainWindow#effectMayPlayOntoField}): beside a Character of its name
			 * (27-017R Luneth's FAQ, "cannot be played"), as a second Light or Dark Character, or as a
			 * Backup with no slot free. Without it the question is asked ahead of a cost that may
			 * change that ({@link #bestPlayableFromHand}): 1-181H Onion Knight returns itself to hand
			 * to play another, and the other is offered once the first has gone.
			 */
			private boolean playableFromHand(boolean playerIsP1, CardData card, boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, int costVal, String costCmp, int costVal2, String jobFilter,
					String cardNameFilter, String categoryFilter, String elementFilter, String excludeName,
					String excludeElement, String withTrait, boolean asPlayed) {
				if (card.isForward()  && !inclForwards && !(inclMonsters && card.alsoCountsAsMonster())) return false;
				if (card.isBackup()   && !inclBackups)  return false;
				if (card.isMonster()  && !inclMonsters) return false;
				if (card.isSummon()) return false;
				boolean costOk = meetsCostConstraint(card.cost(), costVal, costCmp)
				               || (costVal2 >= 0 && card.cost() == costVal2);
				if (!costOk) return false;
				// Job+name: OR when both are set; AND otherwise. This rule started here and now
				// lives in the shared helper, which the two board selections use as well.
				if (!mw.meetsJobOrCardNameFilter(card, jobFilter, cardNameFilter, null)) return false;
				if (!meetsCategoryFilter(card, categoryFilter)) return false;
				if (!meetsElementFilter(card, elementFilter)) return false;
				if (!meetsElementExclusion(card, excludeElement)) return false;
				if (mw.excludedByOtherThanClause(card, excludeName)) return false;
				if ("Warp".equalsIgnoreCase(withTrait) && !card.hasWarp()) return false;
				// "You cannot play X from your hand due to Summons or abilities.", and the restrictions
				// printed with "play" (Rursan Arbiter 21-040R, Red XIII 20-021R).
				return asPlayed ? mw.effectMayPlayOntoField(card, playerIsP1, true) : mw.effectMayPlay(card, playerIsP1, true);
			}

			@Override public void eachPlayerMayPlayCharacterFromHand(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, int costVal, String costCmp,
					int costVal2, String jobFilter, String cardNameFilter, String categoryFilter,
					String elementFilter, String excludeName, boolean entersDull,
					String excludeElement, boolean suppressAutoAbility, String withTrait) {
				// Turn player first — an "each player" effect resolves in turn order, and here the
				// order is visible: whoever goes second sees what the first one played before
				// choosing. Not the controller first: the ability's controller need not be the
				// turn player (28-051R Black Cat can enter on either side's turn via other cards).
				boolean turnPlayerIsP1 = mw.gameState.getCurrentPlayer() == GameState.Player.P1;
				boolean playedFirst = playCharacterFromHandFor(turnPlayerIsP1, inclForwards,
						inclBackups, inclMonsters, costVal, costCmp, costVal2, jobFilter,
						cardNameFilter, categoryFilter, elementFilter, excludeName, entersDull,
						excludeElement, suppressAutoAbility, withTrait) != null;
				boolean playedSecond = playCharacterFromHandFor(!turnPlayerIsP1, inclForwards,
						inclBackups, inclMonsters, costVal, costCmp, costVal2, jobFilter,
						cardNameFilter, categoryFilter, elementFilter, excludeName, entersDull,
						excludeElement, suppressAutoAbility, withTrait) != null;
				// One player passing is not the effect failing; both passing is.
				if (!playedFirst && !playedSecond) markEffectFizzled();
			}

			@Override public CardData opponentMayPlayCharacterFromHand(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, int costVal, String costCmp,
					int costVal2, String jobFilter, String cardNameFilter, String categoryFilter,
					String elementFilter, String excludeName, boolean entersDull,
					String excludeElement, boolean suppressAutoAbility, String withTrait) {
				return playCharacterFromHandFor(!isP1, inclForwards, inclBackups, inclMonsters,
						costVal, costCmp, costVal2, jobFilter, cardNameFilter, categoryFilter,
						elementFilter, excludeName, entersDull, excludeElement, suppressAutoAbility,
						withTrait);
			}

			@Override public boolean isInBreakZone(CardData card) {
				if (card == null) return false;
				for (CardData c : mw.gameState.getP1BreakZone()) if (c == card) return true;
				for (CardData c : mw.gameState.getP2BreakZone()) if (c == card) return true;
				return false;
			}

			/**
			 * Plays 1 matching Character from {@code forP1}'s hand onto their field — the body
			 * shared by the single-player {@link #playCharacterFromHand} and the two-player
			 * {@link #eachPlayerMayPlayCharacterFromHand}, so both apply the same eligibility
			 * rules, the same decline path and the same placement.
			 *
			 * <p>Takes the player explicitly rather than reading {@code isP1}, which names the
			 * ability's controller and so is the wrong side for one of the two calls above.
			 *
			 * <p>Optionality lives in the choice itself: P1 gets a cancellable chooser, and the
			 * AI takes the first eligible card. Fizzling is left to the caller, since "neither
			 * player played" and "this player did not play" are different conditions.
			 *
			 * @return the card that was played, or {@code null} if none was.
			 */
			private CardData playCharacterFromHandFor(boolean forP1, boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, int costVal, String costCmp,
					int costVal2, String jobFilter, String cardNameFilter, String categoryFilter,
					String elementFilter, String excludeName, boolean entersDull,
					String excludeElement, boolean suppressAutoAbility, String withTrait) {
				List<CardData> hand = forP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<Integer> eligible = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++)
					if (playableFromHand(forP1, hand.get(i), inclForwards, inclBackups, inclMonsters, costVal, costCmp,
							costVal2, jobFilter, cardNameFilter, categoryFilter, elementFilter, excludeName,
							excludeElement, withTrait, true)) eligible.add(i);
				return playEligibleFromHand(forP1, hand, eligible, entersDull, suppressAutoAbility);
			}

			@Override public CardData playCharacterFromHandEither(HandPlayFilter first, HandPlayFilter second) {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<Integer> eligible = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++)
					if (playableFromHand(isP1, hand.get(i), first) || playableFromHand(isP1, hand.get(i), second))
						eligible.add(i);
				CardData played = playEligibleFromHand(isP1, hand, eligible, false, false);
				if (played == null) markEffectFizzled();
				return played;
			}

			/** {@link #playableFromHand} asked of the play itself, under one half of a union. */
			private boolean playableFromHand(boolean playerIsP1, CardData card, HandPlayFilter f) {
				return playableFromHand(playerIsP1, card, f.inclForwards(), f.inclBackups(), f.inclMonsters(),
						f.costVal(), f.costCmp(), f.costVal2(), f.jobFilter(), f.cardNameFilter(),
						f.categoryFilter(), f.elementFilter(), f.excludeName(), f.excludeElement(),
						f.withTrait(), true);
			}

			/**
			 * Has {@code forP1} pick 1 of the hand cards {@code eligible} indexes and places it — the
			 * choice and placement shared by every play-from-hand primitive, whatever decided which
			 * cards are eligible.
			 *
			 * @return the card that was played, or {@code null} if none was
			 */
			private CardData playEligibleFromHand(boolean forP1, List<CardData> hand, List<Integer> eligible,
					boolean entersDull, boolean suppressAutoAbility) {
				if (eligible.isEmpty()) {
					logEntry((forP1 ? "" : "[P2] ") + "No eligible cards in hand to play.");
					return null;
				}
				// Cancelling the chooser is how "may" is declined. The AI plays the dearest eligible card
				// that would not clash, and declines when every one would.
				int handIdx = pickOneOwnHandCard(forP1, hand, eligible, "play onto the field",
						candidates -> mw.showCardImageChooser(candidates, "Play a card onto the field", true, false),
						() -> aiPlayFromHand(hand, eligible, c -> aiAvoidsDuplicate(forP1, c)));
				if (handIdx < 0) return null;
				Point origin = mw.handCardOrigin(forP1, handIdx);
				CardData card = hand.remove(handIdx);
				logEntry((forP1 ? "" : "[P2] ") + card.name() + " played from hand onto field"
						+ (entersDull ? " (dull)" : "") + (suppressAutoAbility ? " (no ETF auto-ability)" : ""));
				if (suppressAutoAbility) mw.suppressAutoAbilityForNextCards = 1;
				placeFromHand(forP1, card, entersDull, origin);
				return card;
			}

			/**
			 * The seat at {@code seatIsP1} picks 1 of the cards in their hand that {@code eligible}
			 * indexes; returns its hand index, or -1 when they picked none.
			 *
			 * @param localPick shown the eligible cards, answers a position among them or -1
			 * @param cpuPick   the AI's answer, a hand index
			 */
			private int pickOneOwnHandCard(boolean seatIsP1, List<CardData> hand, List<Integer> eligible,
					String verb, Function<List<CardData>, Integer> localPick, IntSupplier cpuPick) {
				List<Integer> picked = mw.selectOwnHandCards(seatIsP1, eligible, 1,
						"Waiting for your opponent to choose a card to " + verb + "...",
						() -> {
							List<CardData> candidates = new ArrayList<>();
							for (int i : eligible) candidates.add(hand.get(i));
							int listIdx = localPick.apply(candidates);
							return listIdx >= 0 && listIdx < eligible.size()
									? List.of(eligible.get(listIdx)) : List.of();
						},
						() -> {
							int handIdx = cpuPick.getAsInt();
							return handIdx >= 0 ? List.of(handIdx) : List.of();
						});
				return picked.isEmpty() ? -1 : picked.get(0);
			}

			@Override public void playSourceFromHandOntoField(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				int handIdx = -1;
				for (int i = 0; i < hand.size(); i++) if (hand.get(i) == source) { handIdx = i; break; }
				if (handIdx < 0) handIdx = hand.indexOf(source);
				if (handIdx < 0) {
					logEntry(source.name() + " is not in hand — nothing to play");
					markEffectFizzled();
					return;
				}
				if (cannotEnterField(source, isP1, true, "hand")) {
					markEffectFizzled();
					return;
				}
				Point origin = mw.handCardOrigin(isP1, handIdx);
				CardData card = hand.remove(handIdx);
				logEntry((isP1 ? "" : "[P2] ") + card.name() + " played from hand onto field");
				placeFromHand(isP1, card, false, origin);
			}

			/**
			 * Puts a card just taken out of {@code forP1}'s hand into the matching field zone, sliding
			 * it there from {@code origin} (see {@link MainWindow#placeFromHandWithAnim}).
			 *
			 * @param origin where the card sat in hand, read before it was removed
			 */
			private void placeFromHand(boolean forP1, CardData card, boolean entersDull, Point origin) {
				mw.placeFromHandWithAnim(card, forP1, origin, () -> placeFromHandNow(forP1, card, entersDull));
			}

			private void placeFromHandNow(boolean forP1, CardData card, boolean entersDull) {
				if (forP1) {
					if (card.isBackup()) {
						mw.placeCardInFirstBackupSlot(card);
					} else if (card.isMonster()) {
						mw.placeCardInMonsterZone(card);
					} else {
						mw.placeCardInForwardZone(card);
						if (entersDull) {
							int newIdx = mw.p1ForwardCards.size() - 1;
							mw.p1ForwardStates.set(newIdx, CardState.DULL);
							mw.refreshP1ForwardSlot(newIdx);
						}
					}
					mw.refreshP1HandLabel();
				} else {
					if (card.isBackup()) {
						mw.placeP2CardInFirstBackupSlot(card);
					} else if (card.isMonster()) {
						mw.placeP2CardInMonsterZone(card);
					} else {
						mw.placeP2CardInForwardZone(card);
						if (entersDull) {
							int newIdx = mw.p2ForwardCards.size() - 1;
							mw.p2ForwardStates.set(newIdx, CardState.DULL);
							mw.refreshP2ForwardSlot(newIdx);
						}
					}
					mw.refreshP2HandCountLabel();
				}
			}

			@Override public void playAnyNumberFromHand(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter,
					String elementFilter) {
				while (true) {
					List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
					List<Integer> eligible = new ArrayList<>();
					for (int i = 0; i < hand.size(); i++) {
						CardData c = hand.get(i);
						if (c.isForward()  && !inclForwards && !(inclMonsters && c.alsoCountsAsMonster())) continue;
						if (c.isBackup()   && !inclBackups)  continue;
						if (c.isMonster()  && !inclMonsters) continue;
						if (c.isSummon()) continue;
						if (!mw.meetsJobOrCardNameFilter(c, jobFilter, cardNameFilter, null)) continue;
						if (!meetsCategoryFilter(c, categoryFilter)) continue;
						if (!meetsElementFilter(c, elementFilter)) continue;
						if (!mw.effectMayPlay(c, isP1, true)) continue;
						eligible.add(i);
					}
					if (eligible.isEmpty()) return;
					// One card per question, and declining the question is how the loop ends.
					int handIdx = pickOneOwnHandCard(isP1, hand, eligible, "play onto the field",
							candidates -> mw.showCardImageChooser(candidates,
									"Play a card onto the field (any number)", true, true),
							() -> eligible.get(0));
					if (handIdx < 0) return;
					Point origin = mw.handCardOrigin(isP1, handIdx);
					CardData card = hand.remove(handIdx);
					logEntry((isP1 ? "" : "[P2] ") + card.name() + " played from hand onto field");
					placeFromHand(isP1, card, false, origin);
				}
			}

			@Override public void chooseAnyNumberReturnToHand(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean opponentOnly, boolean selfOnly) {
				// Which player zones to include (from the ability user's perspective)
				boolean includeP1 = opponentOnly ? !isP1 : (selfOnly ? isP1 : true);
				boolean includeP2 = opponentOnly ?  isP1 : (selfOnly ? !isP1 : true);

				List<ForwardTarget> settled = settledChoice("chooseAnyNumberReturnToHand");
				if (settled != null) {
					returnEachToHand(settled);
					return;
				}
				// One card per question, until the chooser declines; then all of them go together.
				List<CardData>      tried  = new ArrayList<>();
				List<ForwardTarget> chosen = new ArrayList<>();
				String title = "Return a Character to hand (cancel when done)";
				while (true) {
					List<ForwardTarget> eligible = new ArrayList<>();
					for (boolean side : new boolean[]{ true, false }) {
						if (side ? !includeP1 : !includeP2) continue;
						if (inclForwards)
							for (int i = 0; i < mw.playerForwardCards(side).size(); i++)
								eligible.add(new ForwardTarget(side, i, ForwardTarget.CardZone.FORWARD));
						if (inclBackups)
							for (int i = 0; i < mw.playerBackupCards(side).length; i++)
								if (mw.playerBackupCards(side)[i] != null)
									eligible.add(new ForwardTarget(side, i, ForwardTarget.CardZone.BACKUP));
						if (inclMonsters)
							for (int i = 0; i < mw.playerMonsterCards(side).size(); i++)
								eligible.add(new ForwardTarget(side, i, ForwardTarget.CardZone.MONSTER));
					}
					eligible.removeIf(t -> cardAtTarget(t) == null
							|| MainWindow.identityIndexOf(tried, cardAtTarget(t)) >= 0);
					if (eligible.isEmpty()) break;
					List<ForwardTarget> picked = mw.selectChosenTargets(isP1, eligible, 1, title,
							"Waiting for your opponent to choose a Character to return...",
							() -> {
								List<CardData> candidates = new ArrayList<>();
								for (ForwardTarget t : eligible) candidates.add(cardAtTarget(t));
								int pick = mw.showCardImageChooser(candidates, title, true);
								return pick >= 0 && pick < eligible.size() ? List.of(eligible.get(pick)) : List.of();
							},
							// The AI returns its opponent's Characters, one after another, and none of its own.
							() -> eligible.stream().filter(t -> t.isP1() != isP1).limit(1).toList());
					if (picked.isEmpty()) break;
					tried.add(cardAtTarget(picked.get(0)));
					chosen.add(picked.get(0));
				}
				if (choosingOnly) chosenOnly = chosen;
				else              returnEachToHand(chosen);
			}

			/** Returns each of {@code targets} to its owner's hand, following the card as the slots close up behind it. */
			private void returnEachToHand(List<ForwardTarget> targets) {
				List<CardData> cards = targets.stream().map(this::cardAtTarget).toList();
				for (int i = 0; i < cards.size(); i++) {
					ForwardTarget was = targets.get(i);
					ForwardTarget t = cards.get(i) == null ? null
							: mw.currentFieldTargetOf(cards.get(i), was.isP1(), was.idx());
					if (t == null) continue;
					switch (t.zone()) {
						case FORWARD -> { if (t.isP1()) returnP1ForwardToHand(t.idx()); else returnP2ForwardToHand(t.idx()); }
						case BACKUP  -> { if (t.isP1()) returnP1BackupToHand(t.idx());  else returnP2BackupToHand(t.idx()); }
						case MONSTER -> { if (t.isP1()) returnP1MonsterToHand(t.idx()); else returnP2MonsterToHand(t.idx()); }
						default      -> { }
					}
				}
			}

			@Override public void castSummonFromHandFree(int maxCost, boolean returnToHandAfterUse, String excludeElements) {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<Integer> eligible = new ArrayList<>();
				java.util.Set<String> excludeSet = excludeElements == null ? java.util.Set.of()
						: java.util.Arrays.stream(excludeElements.split("\\|"))
								.map(String::toLowerCase).collect(java.util.stream.Collectors.toSet());
				for (int i = 0; i < hand.size(); i++) {
					CardData c = hand.get(i);
					if (!c.isSummon() || !castableByEffect(c)) continue;
					if (maxCost >= 0 && c.cost() > maxCost) continue;
					if (!excludeSet.isEmpty() && java.util.Arrays.stream(c.elements())
							.map(String::toLowerCase).anyMatch(excludeSet::contains)) continue;
					eligible.add(i);
				}
				if (eligible.isEmpty()) {
					logEntry("No eligible Summon in hand — effect fizzles");
					markEffectFizzled();
					return;
				}
				String title = "Cast 1 Summon from hand for free"
						+ (maxCost >= 0 ? " (cost " + maxCost + " or less)" : "")
						+ (excludeElements != null ? " (not " + excludeElements + ")" : "");
				int handIdx = pickOneOwnHandCard(isP1, hand, eligible, "cast",
						candidates -> mw.showCardImageChooser(candidates, title, true),
						() -> {
							Set<CardData> offered = Collections.newSetFromMap(new IdentityHashMap<>());
							eligible.forEach(i -> offered.add(hand.get(i)));
							CardData best = mw.cpuSeat().bestFreeSummon(offered::contains);
							return eligible.stream().filter(i -> hand.get(i) == best).findFirst().orElse(-1);
						});
				if (handIdx < 0) { markEffectFizzled(); return; }
				CardData card = hand.remove(handIdx);
				if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
				if (returnToHandAfterUse) mw.returnToHandAfterUseSummons.add(card);
				mw.turn(isP1).summonCastThisTurn = true;
				mw.noteCardCast(card, isP1);
				mw.noteDoublecastSummonCast(isP1, card);
				mw.lastCardWasCast = true;
				logEntry((isP1 ? "" : "[P2] ") + "Cast \"" + card.name() + "\" from hand for free"
						+ (returnToHandAfterUse ? " (return to hand after use)" : ""));
				mw.showFreeSummonOnStack(card, isP1);
				mw.lastCardWasCast = false;
			}

			@Override public void randomRevealHandCastIfSummonFree() {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				if (hand.isEmpty()) {
					logEntry("Hand is empty — effect fizzles");
					markEffectFizzled();
					return;
				}
				List<Integer> picks = randomPicks(1, hand.size(), "which card is revealed");
				if (picks.isEmpty()) return;
				int idx = picks.get(0);
				CardData revealed = hand.get(idx);
				// A revealed card is public, so it is named for both players whoever revealed it.
				logEntry((isP1 ? "" : "[P2] ") + "Randomly revealed: " + revealed.name());
				mw.noteShownInHand(isP1, List.of(revealed));
				if (!revealed.isSummon()) {
					logEntry(revealed.name() + " is not a Summon — no cast");
					return;
				}
				// The AI never turns down a free Summon, which is what its branch used to do.
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.MAY)
						.prompting("Waiting for your opponent to decide on a free Summon...")
						.locally(() -> List.of(mw.showEffectOptionDialog(
								"Randomly revealed: " + revealed.name()
										+ " (Summon)\nCast it without paying the cost?",
								"May Cast Summon", new Object[]{"Cast", "Decline"}) == 0 ? 1 : 0))
						.byCpu(()   -> List.of(1))
						.legalWhen(a -> a.size() == 1 && (a.get(0) == 0 || a.get(0) == 1),
								"a yes or a no is the only answer that fits"));
				if (answer.isEmpty() || answer.get(0) != 1) {
					logEntry("Declined to cast " + revealed.name());
					return;
				}
				hand.remove(idx);
				if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
				mw.turn(isP1).summonCastThisTurn = true;
				mw.noteCardCast(revealed, isP1);
				mw.noteDoublecastSummonCast(isP1, revealed);
				mw.lastCardWasCast = true;
				logEntry((isP1 ? "" : "[P2] ") + "Cast \"" + revealed.name() + "\" from hand for free");
				mw.showFreeSummonOnStack(revealed, isP1);
				mw.lastCardWasCast = false;
			}

			@Override public void castSummonFromHandDiscounted(int discount) {
				castSummonFromHandDiscounted(discount, false, false);
			}

			@Override public void castSummonFromHandDiscountedAnyElement(int discount, boolean rfgAfterUse) {
				castSummonFromHandDiscounted(discount, true, rfgAfterUse);
			}

			/** Whether an effect lets this player cast {@code summon} now: no ban on it, and its own "You can only cast …" holds. */
			private boolean castableByEffect(CardData summon) {
				return !mw.summonCastBlocked(summon, isP1) && mw.castRestrictionMet(summon, isP1);
			}

			private void castSummonFromHandDiscounted(int discount, boolean anyElement, boolean rfgAfterUse) {
				String riders = anyElement ? ", any Element" : "";
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<Integer> eligible = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++)
					if (hand.get(i).isSummon() && castableByEffect(hand.get(i))) eligible.add(i);
				if (eligible.isEmpty()) {
					logEntry("No Summon to cast in hand — effect fizzles");
					markEffectFizzled();
					return;
				}
				// Each question to the caster crosses on its own: which Summon, whether with its extra cost, and
				// how it was paid for. The AI casts the first Summon it would pay for.
				EffectCastPlan plan = i -> withHandCastTerms(hand.get(i), discount, anyElement, rfgAfterUse,
						() -> mw.cpuSeat().planEffectCast(hand.get(i), i));
				int handIdx = pickOneOwnHandCard(isP1, hand, eligible, "cast",
						candidates -> mw.showCardImageChooser(candidates,
								"Cast a Summon (cost reduced by " + discount + ", min 1" + riders + ")", true,
								c -> Math.max(1, mw.effectiveCastCost(c) - discount)),
						() -> eligible.stream().filter(i -> plan.at(i) != null).findFirst().orElse(-1));
				if (handIdx < 0) { markEffectFizzled(); return; }
				CardData card = hand.get(handIdx);
				MainWindow.EffectCast planned = isP1 || mw.opponent instanceof RemoteOpponent ? null : plan.at(handIdx);
				withHandCastTerms(card, discount, anyElement, rfgAfterUse, () -> {
					MainWindow.EffectCast cast = mw.decideHandCast(card, handIdx, isP1, planned);
					if (cast == null) {
						logEntry((isP1 ? "" : "[P2] ") + "Did not cast \"" + card.name() + "\"");
						return null;
					}
					logEntry((isP1 ? "" : "[P2] ") + "Casts \"" + card.name() + "\" from hand (cost -"
							+ discount + riders + ")");
					mw.castFromHandInsideResolution(isP1, card, handIdx, cast);
					return null;
				});
			}

			/** The AI's cast of the Summon at a hand index, {@code null} for none. */
			private interface EffectCastPlan { MainWindow.EffectCast at(int handIdx); }

			/**
			 * Runs {@code body} with {@code card} cast from this player's hand on the terms an effect sets, and lifts
			 * them after: they are for this one cast, whether or not it goes ahead.
			 */
			private <T> T withHandCastTerms(CardData card, int discount, boolean anyElement, boolean rfgAfterUse, Supplier<T> body) {
				CostReductionModifier mod = new CostReductionModifier(
						discount, true, true,
						false, false, false, true,
						null, null, card.name().toLowerCase(), null, false);
				List<CostReductionModifier> reductions = mw.activeCostReductions(isP1);
				reductions.add(mod);
				if (anyElement)  mw.anyElementHandCasts.add(card);
				if (rfgAfterUse) mw.rfgAfterUseHandCasts.add(card);
				try {
					return body.get();
				} finally {
					reductions.remove(mod);
					mw.anyElementHandCasts.remove(card);
					mw.rfgAfterUseHandCasts.remove(card);
				}
			}

			@Override public int searchAndCastSummonFreeFromDeck(int maxCost, String elementFilter) {
				if (mw.turn(isP1).cannotSearchThisTurn) {
					logEntry("Search blocked — opponent cannot search this turn");
					return -1;
				}
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				java.util.List<CardData> matches = new java.util.ArrayList<>();
				for (CardData c : deck) {
					if (!c.isSummon()) continue;
					if (maxCost >= 0 && c.cost() > maxCost) continue;
					if (elementFilter != null && !c.containsElement(elementFilter)) continue;
					matches.add(c);
				}
				if (matches.isEmpty()) {
					mw.shuffleDeck(isP1);
					logEntry("Search: no matching " + (elementFilter != null ? elementFilter + " " : "") + "Summon found — effect fizzles");
					markEffectFizzled();
					return -1;
				}
				List<CardData> pickedList = mw.chooseFromDeckSearch(isP1, matches, 1,
						() -> java.util.Optional.ofNullable(mw.cardPickerDialog.pickFromDeckSearch(matches))
								.map(List::of).orElse(List.of()),
						() -> {
							java.util.List<CardData> copy = new java.util.ArrayList<>(matches);
							java.util.Collections.shuffle(copy);
							return List.of(copy.get(0));
						},
						picks -> true);
				CardData picked = pickedList.isEmpty() ? null : pickedList.get(0);
				if (picked == null) {
					mw.shuffleDeck(isP1);
					logEntry("Search: no card selected");
					return -1;
				}
				if (!isP1) logEntry("[P2] chose " + picked.name());
				// The picked card itself, not the first equal one, so both clients take the same copy.
				for (java.util.Iterator<CardData> it = deck.iterator(); it.hasNext(); )
					if (it.next() == picked) { it.remove(); break; }
				mw.shuffleDeck(isP1);

				// Decided like the pick: a remote player may put it into the Break Zone instead,
				// which the old "the other seat always casts" assumption would not have followed.
				List<Integer> castAnswer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.OPTION)
						.prompting("Waiting for your opponent to decide whether to cast " + picked.name() + "...")
						.locally(() -> List.of(mw.showEffectOptionDialog(
								"Cast \"" + picked.name() + "\" without paying its cost?",
								"Search — Cast Summon?", new Object[]{"Cast", "Put into Break Zone"}) == 0 ? 0 : 1))
						.byCpu(() -> List.of(0))
						.legalWhen(a -> a.size() == 1 && (a.get(0) == 0 || a.get(0) == 1),
								"cast or Break Zone is the only answer that fits"));
				boolean castIt = castAnswer.get(0) == 0;

				if (castIt) {
					mw.turn(isP1).summonCastThisTurn = true;
					mw.noteCardCast(picked, isP1);
					mw.noteDoublecastSummonCast(isP1, picked);
					mw.lastCardWasCast = true;
					logEntry((isP1 ? "" : "[P2] ") + "Cast \"" + picked.name() + "\" from deck search for free");
					mw.showFreeSummonOnStack(picked, isP1);
					mw.lastCardWasCast = false;
					return picked.cost();
				}
				if (isP1) { mw.addToBreakZone(picked); mw.refreshP1BreakLabel(); }
				else      { mw.addToBreakZone(picked); mw.refreshP2BreakLabel(); }
				logEntry((isP1 ? "" : "[P2] ") + "\"" + picked.name() + "\" put into the Break Zone (chose not to cast)");
				return -1;
			}


	// =========================================================================================
	// Damage, crystals and each-player effects
	// =========================================================================================
			/** Who deals the next damages ({@link #nextDamageDealtBy}), first to last. */
			private final Deque<DamageResolver.EffectDealer> nextDealers = new ArrayDeque<>();

			@Override public void nextDamageDealtBy(ForwardTarget... dealers) {
				nextDealers.clear();
				for (ForwardTarget t : dealers) nextDealers.add(mw.damageResolver.standingDealer(targetCard(t)));
			}

			@Override public void damageTarget(ForwardTarget t, int amount) {
				if (nextDealers.isEmpty()) dealDamageTo(t, amount);
				else mw.damageResolver.dealAs(nextDealers.poll(), () -> dealDamageTo(t, amount));
			}

			private void dealDamageTo(ForwardTarget t, int amount) {
				if (t.zone() == ForwardTarget.CardZone.BACKUP) { mw.applyDamageToBackup(t.isP1(), t.idx(), amount); return; }
				if (t.zone() == ForwardTarget.CardZone.MONSTER) { mw.applyDamageToMonster(t.isP1(), t.idx(), amount); return; }
				if (t.isP1()) damageP1Forward(t.idx(), amount);
				else          damageP2Forward(t.idx(), amount);
			}

			@Override public void gainCrystal(int count) {
				if (isP1) mw.gameState.addP1Crystals(count);
				else      mw.gameState.addP2Crystals(count);
				mw.refreshCrystalDisplays();
				// One trigger per Crystal — see triggerAutoAbilitiesForGainCrystal. Fired after
				// the Crystals are on the counter so an ability that reads the total sees it.
				for (int i = 0; i < count; i++)
					mw.autoAbilityTriggers.triggerAutoAbilitiesForGainCrystal(isP1);
			}

			@Override public int crystalCount()         { return mw.playerCrystals(isP1);  }
			@Override public int castPaymentDistinctElements() { return mw.lastCastPaymentDistinctElements; }
			@Override public int castPaymentDistinctElementsFor(CardData card) {
				// Identity, not name: the question is what this copy's own arrival was paid with,
				// and a second copy still in hand has been paid for by nothing.
				return card != null && mw.lastCastPaymentCard == card
						? mw.lastCastPaymentElements.size() : 0;
			}
			@Override public int cardsDiscardedToCast(CardData card) {
				// Identity on the payer, like castPaymentDistinctElementsFor above.
				return card != null && mw.lastCastPaymentCard == card
						? mw.lastCastPaymentDiscardCount : 0;
			}
			@Override public int totalCostOfCardsDiscardedToCast(CardData card) {
				// Identity on the payer, like its count sibling above.
				return card != null && mw.lastCastPaymentCard == card
						? mw.lastCastPaymentDiscardTotalCost : 0;
			}
			@Override public boolean castPaymentWasOnlyElement(CardData card, String element) {
				// Identity on the payer, like castPaymentDistinctElementsFor: a card that reached
				// the field without being paid for must not inherit the previous cast's payment.
				if (card == null || element == null || mw.lastCastPaymentCard != card) return false;
				return mw.lastCastPaymentElements.size() == 1
						&& mw.lastCastPaymentElements.iterator().next().equalsIgnoreCase(element);
			}
			@Override public boolean castCpOnlyFromBackups(CardData card, String category) {
				if (card == null || mw.lastCastPaymentCard != card) return false;
				if (!mw.lastCastWasPaidByBackupsOnly || mw.lastCastPaymentBackups.isEmpty()) return false;
				if (category == null) return true;
				return mw.lastCastPaymentBackups.stream().allMatch(b -> b != null
						&& (category.equalsIgnoreCase(b.category1()) || category.equalsIgnoreCase(b.category2())));
			}
			@Override public int opponentCrystalCount() { return mw.playerCrystals(!isP1); }

			@Override public void damageFieldForwardByName(String cardName, int amount) {
				// The ability user's side first: the name is its own card's (Prishe 28-069L), and in
				// a mirror match the opponent controls a Forward of that name too.
				for (boolean side : new boolean[] { isP1, !isP1 }) {
					List<CardData> row = side ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (int i = 0; i < row.size(); i++) {
						if (CardFilters.meetsCardNameFilter(row.get(i), cardName)) {
							if (side) damageP1Forward(i, amount); else damageP2Forward(i, amount);
							return;
						}
					}
				}
				logEntry("[ActionResolver] damageFieldForwardByName: \"" + cardName + "\" not found on field");
			}

			@Override public void eachPlayerMaySearchForwardMinPowerToHand(int count, int minPower) {
				// P1's half then P2's on both clients, so each asks its own player first and then
				// waits for the other's — the two questions cross in opposite directions.
				maySearchForwardMinPowerToHand(true,  minPower);
				maySearchForwardMinPowerToHand(false, minPower);
			}

			/** One seat's half of {@link #eachPlayerMaySearchForwardMinPowerToHand}. */
			private void maySearchForwardMinPowerToHand(boolean seatIsP1, int minPower) {
				String who = seatIsP1 ? "P1" : "[P2]";
				String whose = seatIsP1 ? "P1's" : "P2's";
				Deque<CardData> deck = seatIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				List<CardData> matches = new ArrayList<>();
				for (CardData c : deck) if (c.isForward() && c.power() >= minPower) matches.add(c);
				// Each half is blocked on its own: "your opponent cannot search" binds one player, and
				// the other still gets the search this card offers them.
				if (mw.turn(seatIsP1).cannotSearchThisTurn) {
					logEntry(whose + " search blocked — cannot search this turn");
					return;
				}
				if (matches.isEmpty()) {
					logEntry(whose + " search: no Forward of " + minPower + "+ power in deck");
					mw.shuffleDeck(seatIsP1);
					return;
				}
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				// The AI always searches, and takes the most powerful Forward it finds.
				boolean search = mw.decideYesNo(seatIsP1, "Waiting for your opponent to decide whether to search...",
						() -> mw.showEffectOptionDialog(
								src + " — Search for 1 Forward of power " + minPower + " or more?",
								"You May Search", new Object[]{"Search", "Pass"}) == 0,
						CPUOptional.ask(CPUOptional.Cost.NONE,
								src + " — Search for 1 Forward of power " + minPower + " or more", () -> true, this::logEntry));
				if (search) {
					List<CardData> picked = mw.chooseFromDeckSearch(seatIsP1, matches, 1,
							() -> java.util.Optional.ofNullable(mw.cardPickerDialog.pickFromDeckSearch(matches))
									.map(List::of).orElse(List.of()),
							() -> List.of(matches.stream()
									.max(Comparator.comparingInt(CardData::power)).orElseThrow()),
							picks -> true);
					if (!picked.isEmpty()) {
						CardData pick = picked.get(0);
						// The picked card itself, not the first equal one, so both clients take the same copy.
						for (java.util.Iterator<CardData> it = deck.iterator(); it.hasNext(); )
							if (it.next() == pick) { it.remove(); break; }
						mw.playerHand(seatIsP1).add(pick);
						mw.noteShownInHand(seatIsP1, List.of(pick));
						logEntry((seatIsP1 ? "" : "[P2] ") + pick.name() + " → hand (search)");
						if (seatIsP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
						mw.animateCardDraw(seatIsP1, 1);
					}
				} else {
					logEntry(who + " passes on search");
				}
				mw.shuffleDeck(seatIsP1);
			}

			/**
			 * Both seats choose one of their own Forwards, so both clients ask their own player and
			 * wait for the other's answer.  The two questions travel in opposite directions and are
			 * asked in the same order on both clients — local first, remote second — so neither side
			 * is waiting when the other is.
			 */
			@Override public void eachPlayerSelectForwardAndDamage(int amount) {
				ForwardTarget p1Pick = eachPlayerForwardPick(true,
						"Each player selects 1 Forward — choose yours",
						() -> mw.aiPickForwardToSurvive(amount));
				ForwardTarget p2Pick = eachPlayerForwardPick(false,
						"Each player selects 1 Forward — choose yours",
						() -> mw.aiPickForwardToSurvive(amount));

				mw.asOneDeparture(() -> {
					if (p1Pick != null) damageP1Forward(p1Pick.idx(), amount);
					if (p2Pick != null) damageP2Forward(p2Pick.idx(), amount);
				});
			}

			@Override public void eachPlayerSelectForwardAndBreak(int costVal, String costCmp, boolean asBreak) {
				String title = "Both players select 1 Forward"
						+ (costVal < 0 ? "" : " of cost " + costVal + " or " + costCmp)
						+ (asBreak ? " — choose yours to break" : " — choose yours to put in Break Zone");
				// Both seats are asked before either loses anything, so each choice is made against
				// the board the effect found — the same reason eachPlayerSelectForwardsBreakRest
				// collects first and breaks second.
				ForwardTarget p1Pick = eachPlayerForwardPick(true,  title,
						() -> aiPickForwardForBreakOfCost(costVal, costCmp), costVal, costCmp);
				ForwardTarget p2Pick = eachPlayerForwardPick(false, title,
						() -> aiPickForwardForBreakOfCost(costVal, costCmp), costVal, costCmp);

				// A break leaves a pick that cannot be broken by an ability that deals no damage where
				// it is: Wicked Thunder itself at Damage 3. A put moves it anyway.
				Consumer<ForwardTarget> remove = asBreak ? this::breakTarget : this::forceTargetToBreakZone;
				if (p1Pick != null) remove.accept(p1Pick);
				if (p2Pick != null) remove.accept(p2Pick);
			}

			/**
			 * The AI's own pick for the effect above: its cheapest Forward that clears the
			 * threshold, or {@code null} when none does. The unfiltered chooser cannot be reused —
			 * it answers with the cheapest Forward on the board, which under a "cost N or more"
			 * threshold is exactly the one that is not eligible.
			 */
			private ForwardTarget aiPickForwardForBreakOfCost(int costVal, String costCmp) {
				if (costVal < 0) return mw.aiPickForwardForBreak();
				int bestIdx = -1, bestCost = Integer.MAX_VALUE;
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
					int cost = mw.p2ForwardCards.get(i).cost();
					if (!CardFilters.meetsCostConstraint(cost, costVal, costCmp)) continue;
					if (cost < bestCost) { bestCost = cost; bestIdx = i; }
				}
				return bestIdx < 0 ? null : new ForwardTarget(false, bestIdx, ForwardTarget.CardZone.FORWARD);
			}

			@Override public void selectControlledForwardAndBreak() {
				List<ForwardTarget> eligible = ownForwards(isP1);
				if (eligible.isEmpty()) {
					logEntry((isP1 ? "P1" : "[P2]") + " has no Forwards — skipping selection");
					return;
				}
				ForwardTarget pick = mw.selectOwnFieldTarget(isP1, eligible,
						"Select 1 Forward you control to put into the Break Zone",
						"Waiting for your opponent to select a Forward to break...",
						mw::aiPickForwardForBreak);
				if (pick != null) {
					logSelectedOwnCard(isP1, pick);
					forceTargetToBreakZone(pick);
				}
			}

			@Override public void selectOwnForwardToBzThenGainControlOfSameCost() {
				List<ForwardTarget> eligible = ownForwards(isP1);
				if (eligible.isEmpty()) {
					logEntry((isP1 ? "P1" : "[P2]") + " controls no Forwards — nothing to give up");
					return;
				}
				ForwardTarget pick = mw.selectOwnFieldTarget(isP1, eligible,
						"Select 1 Forward you control to put into the Break Zone",
						"Waiting for your opponent to select a Forward to put into the Break Zone...",
						mw::aiPickForwardForBreak);
				if (pick == null) return;
				// Read before the put: afterwards the card is out of the zone the target indexes.
				CardData given = mw.fieldCardDataOrNull(pick);
				if (given == null) return;
				int cost = given.cost();
				logSelectedOwnCard(isP1, pick);
				forceTargetToBreakZone(pick);
				// "When you do so" — the payoff hangs off the put actually having happened, which
				// it now has, and is its own ability on the Stack with the cost written in. The cost
				// is exact, and the choice spans both fields: the card says "choose 1 Forward" with
				// no side named, so the user's own Forwards qualify too.
				triggerWhenYouDoSo(null, "choose 1 Forward of cost " + cost + ". You gain control of it.", 0, c -> {
					c.logEntry("Effect: choose 1 Forward of cost " + cost + " — you gain control of it");
					List<ForwardTarget> chosen = c.consumePreloadedTargets();
					if (chosen == null)
						chosen = c.selectCharacters(1, false, false, false, null, null,
								cost, null, -1, null, true, false, false,
								null, null, null, null, false, null, false);
					for (ForwardTarget t : chosen) c.gainControlOfForward(t, "permanent", false);
				});
			}

			/**
			 * One seat's half of an "each player selects 1 Forward" effect.  A seat with an empty
			 * field is skipped rather than asked, and that is derived on both clients from a board
			 * they already agree on — so it costs no round trip and cannot be answered wrongly.
			 */
			private ForwardTarget eachPlayerForwardPick(boolean seatIsP1, String title,
			                                            Supplier<ForwardTarget> cpuPick) {
				return eachPlayerForwardPick(seatIsP1, title, cpuPick, -1, null);
			}

			/**
			 * @param costVal CP threshold the seat's Forwards must clear to be selectable;
			 *                {@code -1} = every Forward the seat controls is eligible
			 */
			private ForwardTarget eachPlayerForwardPick(boolean seatIsP1, String title,
			                                            Supplier<ForwardTarget> cpuPick,
			                                            int costVal, String costCmp) {
				List<ForwardTarget> eligible = new ArrayList<>(ownForwards(seatIsP1));
				if (costVal >= 0) {
					List<CardData> fwds = seatIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
					eligible.removeIf(t -> !CardFilters.meetsCostConstraint(
							fwds.get(t.idx()).cost(), costVal, costCmp));
				}
				if (eligible.isEmpty()) {
					logEntry((seatIsP1 ? "P1" : "[P2]") + " has no eligible Forwards — skipping selection");
					return null;
				}
				ForwardTarget pick = mw.selectOwnFieldTarget(seatIsP1, eligible, title,
						"Waiting for your opponent to select their Forward...", cpuPick);
				if (pick != null) logSelectedOwnCard(seatIsP1, pick);
				return pick;
			}

			/** Every Forward on one seat's side of the board, as targets. */
			private List<ForwardTarget> ownForwards(boolean seatIsP1) {
				List<CardData> forwards = seatIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<ForwardTarget> out = new ArrayList<>(forwards.size());
				for (int i = 0; i < forwards.size(); i++)
					out.add(new ForwardTarget(seatIsP1, i, ForwardTarget.CardZone.FORWARD));
				return out;
			}

			/** Names the card a seat picked from its own field, whoever was sitting there. */
			private void logSelectedOwnCard(boolean seatIsP1, ForwardTarget pick) {
				CardData c = mw.fieldCardDataOrNull(pick);
				if (c != null) logEntry("[" + (seatIsP1 ? "P1" : "P2") + "] selected " + c.name());
			}

			/** One seat's Characters in the named zones, as targets. */
			private List<ForwardTarget> ownCharacters(boolean seatIsP1, boolean inclForwards,
					boolean inclBackups, boolean inclMonsters) {
				List<ForwardTarget> out = new ArrayList<>();
				if (inclForwards) out.addAll(ownForwards(seatIsP1));
				if (inclBackups) {
					CardData[] backups = seatIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
					for (int i = 0; i < backups.length; i++)
						if (backups[i] != null)
							out.add(new ForwardTarget(seatIsP1, i, ForwardTarget.CardZone.BACKUP));
				}
				if (inclMonsters) {
					List<CardData> monsters = seatIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					for (int i = 0; i < monsters.size(); i++)
						out.add(new ForwardTarget(seatIsP1, i, ForwardTarget.CardZone.MONSTER));
				}
				return out;
			}

			@Override public boolean opponentMayBreakOwnCharacter(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String sourceName) {
				boolean oppIsP1 = !isP1;
				List<ForwardTarget> eligible = ownCharacters(oppIsP1, inclForwards, inclBackups, inclMonsters);
				if (eligible.isEmpty()) {
					logEntry((oppIsP1 ? "P1" : "[P2]") + " has no eligible Characters — no offer made");
					return false;
				}

				// Declining is the point of the offer, so the AI weighs it rather than always taking
				// it: the cheapest Character it can spare buys the opening, but it will not empty its
				// board for one. Returning null from the supplier is how a seat declines.
				Supplier<ForwardTarget> cpuPick = () -> {
					if (eligible.size() < 2) return null;
					ForwardTarget best = null;
					int bestCost = Integer.MAX_VALUE;
					for (ForwardTarget t : eligible) {
						CardData c = mw.fieldCardDataOrNull(t);
						if (c != null && c.cost() < bestCost) { bestCost = c.cost(); best = t; }
					}
					return best;
				};

				ForwardTarget pick = mw.selectOwnFieldTarget(oppIsP1, eligible,
						"You may put 1 Character you control into the Break Zone — if you do, "
								+ sourceName + " cannot block this turn",
						"Waiting for your opponent to decide whether to put a Character into the Break Zone...",
						cpuPick);
				if (pick == null) {
					logEntry("Effect: opponent declined — " + sourceName + " may still block");
					return false;
				}
				logSelectedOwnCard(oppIsP1, pick);
				forceTargetToBreakZone(pick);
				return true;
			}

			@Override public List<ForwardTarget> opponentSelectsOwnCharacters(int count, boolean upTo,
					String condition, String element, String excludeElement, int costVal, String costCmp,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters, String what) {
				boolean oppIsP1 = !isP1;
				// The pool is the opponent's side under the printed filters, gathered as a select
				// rather than a choose so the "cannot be chosen" shields do not narrow it.
				List<ForwardTarget> eligible;
				selectionIsSelectNotChoose = true;
				try {
					eligible = eligibleCharacters(count, upTo, true, false, condition, element,
							costVal, costCmp, -1, null, inclForwards, inclBackups, inclMonsters,
							null, null, null, null, false, excludeElement, false);
				} finally {
					selectionIsSelectNotChoose = false;
				}
				if (eligible.isEmpty()) {
					logEntry((oppIsP1 ? "P1" : "[P2]") + " has no eligible Characters to select");
					return List.of();
				}
				// Choosing which of your own Characters to give up is a question about what you can
				// spare, so the AI answers it as one: the cheapest first, as many as it is made to.
				Supplier<List<ForwardTarget>> cpuPick = () -> eligible.stream()
						.sorted(java.util.Comparator.comparingInt(t -> {
							CardData c = mw.fieldCardDataOrNull(t);
							return c == null ? Integer.MAX_VALUE : c.cost();
						}))
						.limit(count)
						.toList();

				// Without upTo the count is min(count, eligible), so a board holding no more than the
				// count leaves nothing to decide: it all goes, and the seat is not asked, the way
				// Famfrit's selection does it. Asking would also hang, because the exact-count picker
				// closes only on the full count.
				List<ForwardTarget> picks = !upTo && eligible.size() <= count ? eligible
						: mw.selectOwnFieldTargets(oppIsP1, eligible, count, upTo,
								"Select " + what + " you control",
								"Waiting for your opponent to select " + what + " they control...",
								cpuPick);
				picks.forEach(t -> logSelectedOwnCard(oppIsP1, t));
				// Deliberately no fireChosenByOpponentTriggers: those watchers all read "when [this]
				// is chosen by your opponent's Summon or ability", and this was a select.
				return picks;
			}

			@Override public void opponentSelectsOwnBreakZoneCardsToHand(int count,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters,
					boolean inclSummons, String what) {
				boolean oppIsP1 = !isP1;
				List<CardData> bz = oppIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = new ArrayList<>();
				for (int i = 0; i < bz.size(); i++) {
					CardData c = bz.get(i);
					boolean typeMatch = (inclForwards && c.isForward())
					                 || (inclBackups  && c.isBackup())
					                 || (inclMonsters && (c.isMonster() || c.alsoCountsAsMonster()))
					                 || (inclSummons  && c.isSummon());
					if (!typeMatch) continue;
					eligible.add(new ForwardTarget(oppIsP1, i, ForwardTarget.CardZone.BREAK_ZONE));
				}
				if (eligible.isEmpty()) {
					logEntry((oppIsP1 ? "P1" : "[P2]") + " has no eligible card in their Break Zone");
					return;
				}
				// Taking a card back is a gain, so the AI answers it as one — the dearest body its
				// Break Zone holds, which is the most board presence per card drawn.
				Supplier<List<ForwardTarget>> cpuPick = () -> eligible.stream()
						.sorted(java.util.Comparator.comparingInt(
								(ForwardTarget t) -> bz.get(t.idx()).cost()).reversed())
						.limit(count)
						.toList();
				List<ForwardTarget> picks = mw.selectOwnBreakZoneTargets(oppIsP1, eligible, bz, count,
						"Select " + what + " in your Break Zone to add to your hand",
						"Waiting for your opponent to select " + what + " in their Break Zone...",
						cpuPick);
				if (picks.isEmpty()) return;
				// Highest index first: every removal shifts the entries behind it, and the picks
				// were recorded against the zone as it stood before any of them were taken.
				List<Integer> idxs = new ArrayList<>();
				for (ForwardTarget t : picks) idxs.add(t.idx());
				idxs.sort(java.util.Comparator.reverseOrder());
				List<CardData> hand = oppIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				for (int i : idxs) {
					if (i < 0 || i >= bz.size()) continue;
					CardData card = bz.remove(i);
					hand.add(card);
					logEntry(card.name() + " → " + (oppIsP1 ? "P1's" : "P2's") + " hand from Break Zone");
					mw.noteAddedToHand(card, oppIsP1, true);
				}
				if (oppIsP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
				else         { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
				mw.notifyCardsAddedToHandFromBreakZone(oppIsP1);
			}

			@Override public void opponentSplitsChosenBreakAndReturnToHand(List<ForwardTarget> chosen) {
				if (chosen == null || chosen.isEmpty()) return;
				boolean oppIsP1 = !isP1;
				// The card offers the opponent their own Forwards, which is what the choose above
				// was filtered to. Anything else in the list is not theirs to weigh.
				List<ForwardTarget> offered = new ArrayList<>();
				for (ForwardTarget t : chosen)
					if (t != null && t.isP1() == oppIsP1
							&& t.zone() == ForwardTarget.CardZone.FORWARD) offered.add(t);
				if (offered.isEmpty()) return;

				// Bounced is kept and can be replayed; broken is gone. So the cheapest is what
				// they can most afford to lose outright — the same weighing the AI does when an
				// effect makes it give up one of its own.
				List<ForwardTarget> finalOffered = List.copyOf(offered);
				Supplier<List<ForwardTarget>> cpuPick = () -> List.of(finalOffered.stream()
						.min(java.util.Comparator.comparingInt(t -> {
							CardData c = mw.fieldCardDataOrNull(t);
							return c == null ? Integer.MAX_VALUE : c.cost();
						}))
						.orElse(finalOffered.get(0)));

				List<ForwardTarget> picks = mw.selectOwnFieldTargets(oppIsP1, offered, 1, false,
						"Select 1 of the chosen Forwards to put into the Break Zone",
						"Waiting for your opponent to choose which Forward goes to the Break Zone...",
						cpuPick);
				// Declining leaves nothing selected. Read as breaking the first on offer rather
				// than as sparing them all: an unanswered select must not be worth more to the
				// player who declined it than any answer they could have given.
				ForwardTarget broken = picks.isEmpty() ? offered.get(0) : picks.get(0);

				// Captured before anything moves: a break shifts the indices of the Forwards
				// behind it, so the survivors are re-located by identity once it has resolved.
				CardData brokenCard = mw.fieldCardDataOrNull(broken);
				List<CardData> returning = new ArrayList<>();
				for (ForwardTarget t : offered) {
					if (t.idx() == broken.idx()) continue;
					CardData c = mw.fieldCardDataOrNull(t);
					if (c != null) returning.add(c);
				}

				if (brokenCard != null)
					logEntry("Opponent puts " + brokenCard.name() + " into the Break Zone");
				breakTarget(broken);

				List<CardData> row = oppIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (CardData c : returning) {
					int idx = MainWindow.identityIndexOf(row, c);
					if (idx < 0) continue;   // already gone — a break trigger reached it first
					if (oppIsP1) returnP1ForwardToHand(idx); else returnP2ForwardToHand(idx);
				}
			}

			@Override public boolean opponentMayDiscardCards(int count, String sourceName) {
				boolean oppIsP1 = !isP1;
				List<CardData> oppHand = oppIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				// All-or-nothing, as the discard-cost sibling is: an opponent who cannot pay the
				// whole price is not offered the choice, and the consequence lands.
				if (oppHand.size() < count) {
					logEntry("Effect: opponent cannot discard " + count + " card(s) — declined by default");
					return false;
				}
				// The AI weighs the two prices rather than always paying: two cards is steep, so it
				// only buys out while it can spare them.
				if (!seatMayDiscard(oppIsP1, count,
						sourceName + " — discard " + count + " card" + (count == 1 ? "" : "s") + "?",
						"Discard or Decline", () -> oppHand.size() > count + 1)) {
					logEntry("Effect: opponent declined to discard");
					return false;
				}
				logEntry("Effect: opponent discarded " + count + " card(s)");
				return true;
			}

			@Override public void opponentMayDiscardToPreventAction(int count, String sourceName,
					List<ForwardTarget> at, Runnable onNotDiscarded) {
				boolean oppIsP1 = !isP1;
				if (mw.playerHand(oppIsP1).size() < count) {
					logEntry("Effect: opponent cannot discard " + count + " card(s) — effect applies");
					onNotDiscarded.run();
					return;
				}
				String aimedAt = at.stream().map(this::targetCard).filter(Objects::nonNull)
						.map(CardData::name).collect(Collectors.joining(", "));
				if (seatMayDiscard(oppIsP1, count,
						sourceName + " (choosing " + aimedAt + ") — discard " + count + " card"
								+ (count == 1 ? "" : "s") + " to prevent its effect?",
						"Discard or Decline", () -> at.stream().anyMatch(t -> t.isP1() == oppIsP1))) {
					logEntry("Effect: opponent discarded " + count + " card(s) — effect prevented");
				} else {
					logEntry("Effect: opponent declined to discard — effect applies");
					onNotDiscarded.run();
				}
			}

			/**
			 * Offers the seat at {@code seatIsP1} a discard of exactly {@code count} cards, and makes
			 * it if they accept; reports whether they did. The caller has already checked that the
			 * hand can cover it. Two questions, each crossing on its own: whether to discard, then
			 * which cards — the AI throwing away its least valuable.
			 *
			 * @param cpuAccepts whether the AI takes the offer
			 */
			private boolean seatMayDiscard(boolean seatIsP1, int count, String prompt, String title,
					BooleanSupplier cpuAccepts) {
				boolean accepted = mw.decideYesNo(seatIsP1,
						"Waiting for your opponent to decide whether to discard...",
						() -> mw.showEffectOptionDialog(prompt, title,
								new Object[]{"Discard", "Decline"}) == 0,
						CPUOptional.ask(CPUOptional.Cost.DISCARD, prompt, cpuAccepts, this::logEntry));
				if (!accepted) return false;
				List<Integer> all = new ArrayList<>();
				for (int i = 0; i < mw.playerHand(seatIsP1).size(); i++) all.add(i);
				discardOwnHandCards(seatIsP1, all, count, false, "discard", " (forced by opponent)");
				return true;
			}

			/**
			 * The seat at {@code seatIsP1} discards up to {@code count} of the cards in their hand
			 * that {@code eligible} indexes — exactly {@code count} where the hand allows, unless
			 * {@code upTo}. Returns what they discarded. A pool no bigger than the count is taken
			 * without asking, the choice being no choice.
			 *
			 * <p>The AI throws away its least valuable cards; the local human picks in the hand
			 * dialog, or in a narrowed chooser when only some of the hand qualifies.
			 */
			private List<CardData> discardOwnHandCards(boolean seatIsP1, List<Integer> eligible, int count,
					boolean upTo, String verb, String logSuffix) {
				List<CardData> hand = mw.playerHand(seatIsP1);
				int must = Math.min(count, eligible.size());
				if (must <= 0) return List.of();
				// An "up to" discard leaves the number to the player, which Locke's replacement then
				// keeps; no opposing route asks for one, so it is left to the chooser below.
				if (!upTo && discardsBecomeRandom(seatIsP1)) return randomDiscardInstead(seatIsP1, must);
				List<Integer> picks = !upTo && eligible.size() <= must ? eligible
						: mw.selectOwnHandCards(seatIsP1, eligible, must,
								"Waiting for your opponent to choose cards to " + verb + "...",
								() -> askOwnHandCards(hand, eligible, must, upTo, verb),
								() -> worstHandCards(hand, eligible, upTo ? 0 : must));
				return mw.discardFromHand(seatIsP1, picks, logSuffix);
			}

			/**
			 * 30-034L Locke: "If your opponent discards any number of cards due to your Summons or
			 * abilities, your opponent randomly discards that number of cards instead." Whether a
			 * discard this resolution makes {@code victimIsP1} take is replaced that way — true only
			 * for its controller's opponent, and only while the controller has a Locke on the field.
			 *
			 * <p>Read at every route that has the opponent discard, including the ones where this
			 * resolution's controller would have selected the cards: the replacement names the
			 * discard, not who chooses it.
			 */
			private boolean discardsBecomeRandom(boolean victimIsP1) {
				return victimIsP1 != isP1 && mw.randomizingDiscardSource(isP1) != null;
			}

			/**
			 * The discard {@link #discardsBecomeRandom} puts in place of a chosen one: {@code count}
			 * cards out of {@code victimIsP1}'s whole hand, rolled through {@link #randomPicks} so both
			 * clients take the same cards. Marked as one this resolution caused, as the chosen
			 * discard would have been.
			 */
			private List<CardData> randomDiscardInstead(boolean victimIsP1, int count) {
				CardData source = mw.randomizingDiscardSource(isP1);
				String suffix = " (at random, " + (source != null ? source.name() : "replacement") + ")";
				List<CardData> out = new ArrayList<>();
				// Each roll is a position in the hand as it stands for that pick, so each is taken
				// before the next is read.
				for (int idx : randomPicks(count, mw.playerHand(victimIsP1).size(), "a random discard"))
					out.addAll(mw.discardFromHand(victimIsP1, List.of(idx), suffix));
				if (!out.isEmpty()) mw.turn(isP1).causedOpponentDiscardThisTurn = true;
				return out;
			}

			/**
			 * The local human's half of a pick from their own hand: the whole-hand dialog when every
			 * card qualifies, else a chooser over just the ones that do. Answers in hand indices.
			 */
			private List<Integer> askOwnHandCards(List<CardData> hand, List<Integer> eligible, int count,
					boolean upTo, String verb) {
				List<Integer> out = new ArrayList<>();
				if (eligible.size() == hand.size()) {
					shufflingway.dialog.HandPickDialog.showForcedDiscard(mw.frame, hand, count, upTo,
							mw::showZoomAt, mw::hideZoom, out::addAll);
					return out;
				}
				List<CardData> pool = new ArrayList<>();
				for (int i : eligible) pool.add(hand.get(i));
				List<Integer> chosen = mw.showCardMultiImageChooser(pool,
						Character.toUpperCase(verb.charAt(0)) + verb.substring(1) + " " + count
								+ " card" + (count == 1 ? "" : "s"), count, false, false);
				if (chosen != null) for (int p : chosen) if (p >= 0 && p < eligible.size()) out.add(eligible.get(p));
				return out;
			}

			/**
			 * The AI's pick: {@code count} of the eligible hand cards, least valuable first — led by the
			 * card {@link #planAiDiscard} chose, when that card is among them.
			 */
			private List<Integer> worstHandCards(List<CardData> hand, List<Integer> eligible, int count) {
				List<Integer> pool = new ArrayList<>(eligible);
				List<Integer> out  = new ArrayList<>();
				CardData planned = aiDiscardPick;
				aiDiscardPick = null;
				String type = aiDiscardType;
				aiDiscardType = null;
				if (planned == null && type != null) {
					List<CardData> wanted = pool.stream().map(hand::get).filter(c -> c.type().equalsIgnoreCase(type)).toList();
					if (!wanted.isEmpty()) planned = wanted.get(MainWindow.pickWorstHandCard0(wanted));
				}
				if (planned != null && count > 0)
					for (int i : pool)
						if (hand.get(i) == planned) { out.add(i); pool.remove(Integer.valueOf(i)); break; }
				while (out.size() < count && !pool.isEmpty()) {
					List<CardData> cards = new ArrayList<>();
					for (int i : pool) cards.add(hand.get(i));
					out.add(pool.remove(MainWindow.pickWorstHandCard0(cards)));
				}
				return out;
			}

			@Override public void turnPlayerBreaksOwnCharacterOrTakesDamage(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, int damage, String sourceName) {
				boolean turnIsP1 = mw.gameState.getCurrentPlayer() == GameState.Player.P1;
				List<ForwardTarget> eligible = ownCharacters(turnIsP1, inclForwards, inclBackups, inclMonsters);
				ForwardTarget pick = null;
				int points = playerDamageDealt(damage, turnIsP1 != isP1);
				if (!eligible.isEmpty()) {
					// The AI pays a Character only to stay alive. A point of damage is cheaper than a
					// body almost every time; the exception is the point that would end the game.
					int taken = (turnIsP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
					Supplier<ForwardTarget> cpuPick = () -> {
						if (taken + points < 7) return null;
						ForwardTarget cheapest = null;
						int bestCost = Integer.MAX_VALUE;
						for (ForwardTarget t : eligible) {
							CardData c = mw.fieldCardDataOrNull(t);
							if (c != null && c.cost() < bestCost) { bestCost = c.cost(); cheapest = t; }
						}
						return cheapest;
					};
					pick = mw.selectOwnFieldTarget(turnIsP1, eligible,
							"You may put 1 Character you control into the Break Zone — if you do not, "
									+ sourceName + " deals you " + points + " point(s) of damage",
							"Waiting for your opponent to decide whether to put a Character into the Break Zone...",
							cpuPick);
				}
				if (pick != null) {
					logSelectedOwnCard(turnIsP1, pick);
					forceTargetToBreakZone(pick);
					return;
				}
				logEntry((turnIsP1 ? "P1" : "[P2]") + " takes " + points + " point(s) from "
						+ sourceName + " rather than put a Character into the Break Zone");
				for (int i = 0; i < points; i++) {
					if (turnIsP1) mw.p1TakeDamage(); else mw.p2TakeDamage();
				}
			}

			@Override public void selectControlledTypeAndBreak(boolean inclForwards, boolean inclBackups, boolean inclMonsters) {
				ForwardTarget pick = pickOwnCharacterToLose(inclForwards, inclBackups, inclMonsters,
						"Select 1 Character you control to put into the Break Zone");
				// Nothing to select is nothing done, so an "If you do so" behind it (23-074C Wrieg's
				// draw) does not follow.
				if (pick == null) { markEffectFizzled(); return; }
				forceTargetToBreakZone(pick);
			}

			@Override public void selectControlledTypeAndBreakRespectingProtection(
					boolean inclForwards, boolean inclBackups, boolean inclMonsters) {
				ForwardTarget pick = pickOwnCharacterToLose(inclForwards, inclBackups, inclMonsters,
						"Select 1 Character you control to break");
				if (pick == null) { markEffectFizzled(); return; }
				breakTarget(pick);
			}

			/**
			 * The selection the two methods above share: eligible cards, the AI's pick — the cheapest,
			 * of any type — the prompt, and the log line naming what was picked. Only what happens to the
			 * pick differs, and that difference is the point — see
			 * {@link GameContext#selectControlledTypeAndBreakRespectingProtection}.
			 */
			private ForwardTarget pickOwnCharacterToLose(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String prompt) {
				List<ForwardTarget> eligible = ownCharacters(isP1, inclForwards, inclBackups, inclMonsters);
				if (eligible.isEmpty()) {
					logEntry((isP1 ? "P1" : "[P2]") + " has no eligible characters — skipping");
					return null;
				}

				ForwardTarget pick = mw.selectOwnFieldTarget(isP1, eligible, prompt,
						"Waiting for your opponent to select a Character to break...",
						() -> mw.aiCheapestOwnTargets(eligible, 1, mw.currentAbilitySource).get(0));
				if (pick != null) logSelectedOwnCard(isP1, pick);
				return pick;
			}

			@Override
			public List<ForwardTarget> selectForwardsOppFieldOrOwnBreakZone(int maxCount, boolean upTo) {
				List<ForwardTarget> settled = settledChoice("selectForwardsOppFieldOrOwnBreakZone");
				if (settled != null) return settled;
				// Both halves are gathered through the ordinary eligibility builders, so the field
				// pool honours the "cannot be chosen" sets and the Break Zone pool honours the
				// shields that zone has of its own.
				List<ForwardTarget> pool = new ArrayList<>(eligibleCharacters(
						maxCount, upTo, true, false, null, null, -1, null, -1, null,
						true, false, false, null, null, null, null, false, null, false));
				pool.addAll(eligibleCharactersFromBreakZone(
						maxCount, upTo, false, false, null, null, -1, null, -1, null,
						true, false, false, null, null, null, null, false, null, false));
				if (pool.isEmpty()) {
					logEntry("Choose: no eligible Forwards on opponent's field or in your Break Zone");
					return List.of();
				}
				// A flat card list parallel to the pool: the picker works in card images, and an
				// index into this list is what it hands back.
				List<CardData> shown = new ArrayList<>(pool.size());
				for (ForwardTarget t : pool) shown.add(cardAtTarget(t));

				String title = "Choose " + (upTo ? "up to " : "") + maxCount + " Forward"
						+ (maxCount != 1 ? "s" : "")
						+ " opponent controls or in your Break Zone";
				List<ForwardTarget> picked = mw.selectChosenTargets(ChoiceKind.BREAK_ZONE_TARGETS,
						isP1, pool, maxCount, title,
						"Waiting for your opponent to choose a Forward...",
						() -> {
							// Re-indexed so each target's idx() addresses `shown`, which is what the
							// dialog reads; the picks are mapped back to the real zone positions
							// straight after.
							List<ForwardTarget> reindexed = new ArrayList<>(pool.size());
							for (int i = 0; i < pool.size(); i++)
								reindexed.add(new ForwardTarget(pool.get(i).isP1(), i, ForwardTarget.CardZone.BREAK_ZONE));
							List<ForwardTarget> chosen =
									mw.showBreakZoneSelectDialog(reindexed, shown, maxCount, upTo, title, PickGate.ANY,
											new CardPickerDialog.Sides("Your Break Zone", "Opponent's field"));
							List<ForwardTarget> result = new ArrayList<>(chosen.size());
							for (ForwardTarget t : chosen) result.add(pool.get(t.idx()));
							return result;
						},
						() -> randomPicks(pool, maxCount));
				if (!isP1) picked.forEach(t -> logEntry("[P2] chose " + cardAtTarget(t).name()));
				return fireChosenByOpponentTriggers(picked);
			}

			@Override public void eachPlayerSalvageFromBreakZone(int count, boolean fwds, boolean bkps,
					boolean mons, boolean smns) {
				List<CardData> p1Bz = mw.gameState.getP1BreakZone();
				List<CardData> p2Bz = mw.gameState.getP2BreakZone();
				java.util.function.Predicate<CardData> eligibleCard = c ->
						  c.isForward() ? fwds || mons && c.alsoCountsAsMonster()
						: c.isBackup()  ? bkps
						: c.isMonster() ? mons
						:                 smns;
				String what = (fwds && bkps && mons && smns) ? "card" : "eligible card";
				String title = "Each player salvages " + count + " " + what + "(s) — choose from your Break Zone";

				// Both seats choose before anything moves, P1's question first on both clients.
				List<ForwardTarget> p1Picks = salvagePicks(true,  count, eligibleCard, what, title);
				List<ForwardTarget> p2Picks = salvagePicks(false, count, eligibleCard, what, title);

				// Apply picks in reverse-index order to preserve indices during removal
				List<ForwardTarget> p1Sorted = new ArrayList<>(p1Picks);
				p1Sorted.sort(java.util.Comparator.comparingInt(ForwardTarget::idx).reversed());
				for (ForwardTarget t : p1Sorted) {
					CardData card = p1Bz.remove(t.idx());
					mw.gameState.getP1Hand().add(card);
					logEntry(card.name() + " → P1's hand from Break Zone");
					mw.noteAddedToHand(card, true, true);
				}
				List<ForwardTarget> p2Sorted = new ArrayList<>(p2Picks);
				p2Sorted.sort(java.util.Comparator.comparingInt(ForwardTarget::idx).reversed());
				for (ForwardTarget t : p2Sorted) {
					CardData card = p2Bz.remove(t.idx());
					mw.gameState.getP2Hand().add(card);
					logEntry("[P2] " + card.name() + " → P2's hand from Break Zone");
					mw.noteAddedToHand(card, false, true);
				}

				if (!p1Picks.isEmpty()) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
				if (!p2Picks.isEmpty()) { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
				if (!p1Picks.isEmpty()) mw.notifyCardsAddedToHandFromBreakZone(true);
				if (!p2Picks.isEmpty()) mw.notifyCardsAddedToHandFromBreakZone(false);
			}

			/**
			 * The seat at {@code seatIsP1} picks up to {@code count} cards out of their own Break Zone
			 * that {@code eligibleCard} admits; the AI takes the costliest.
			 */
			private List<ForwardTarget> salvagePicks(boolean seatIsP1, int count,
					Predicate<CardData> eligibleCard, String what, String title) {
				List<CardData> bz = seatIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = new ArrayList<>();
				for (int i = 0; i < bz.size(); i++) {
					CardData c = bz.get(i);
					if (!eligibleCard.test(c)) continue;
					ForwardTarget.CardZone cz = c.isBackup() ? ForwardTarget.CardZone.BACKUP
							: c.isMonster() ? ForwardTarget.CardZone.MONSTER
							: ForwardTarget.CardZone.FORWARD;
					eligible.add(new ForwardTarget(seatIsP1, i, cz));
				}
				if (eligible.isEmpty()) {
					logEntry((seatIsP1 ? "P1's" : "P2's") + " Break Zone holds no " + what + " — skipping salvage");
					return List.of();
				}
				return mw.selectOwnBreakZoneTargets(seatIsP1, eligible, bz, count, title,
						"Waiting for your opponent to choose from their Break Zone...",
						() -> costliestInBreakZone(eligible, bz, count));
			}

			/** The AI's Break Zone pick: up to {@code count} of {@code eligible}, costliest first. */
			private List<ForwardTarget> costliestInBreakZone(List<ForwardTarget> eligible, List<CardData> bz, int count) {
				List<ForwardTarget> copy = new ArrayList<>(eligible);
				copy.sort((a, b) -> Integer.compare(bz.get(b.idx()).cost(), bz.get(a.idx()).cost()));
				List<ForwardTarget> picks = List.copyOf(copy.subList(0, Math.min(count, copy.size())));
				picks.forEach(t -> logEntry("[AI] salvaged " + bz.get(t.idx()).name() + " from Break Zone"));
				return picks;
			}

			@Override public void salvageCharacterFromOwnBreakZone(int count, boolean fwds, boolean bkps, boolean mons) {
				salvageCharacterFromOwnBreakZone(count, fwds, bkps, mons, null);
			}

			@Override public boolean ownBreakZoneHoldsCharacterNamed(String cardName) {
				return (isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).stream()
						.anyMatch(c -> !c.isSummon() && CardFilters.meetsCardNameFilter(c, cardName));
			}

			@Override public void salvageCharacterFromOwnBreakZone(int count, boolean fwds, boolean bkps, boolean mons,
					String cardName) {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = new ArrayList<>();
				for (int i = 0; i < bz.size(); i++) {
					CardData c = bz.get(i);
					if (c.isSummon()) continue;
					if (!CardFilters.meetsCardNameFilter(c, cardName)) continue;
					if (c.isForward() && !fwds && !(mons && c.alsoCountsAsMonster())) continue;
					if (c.isBackup()  && !bkps) continue;
					if (c.isMonster() && !mons) continue;
					ForwardTarget.CardZone cz = c.isBackup()  ? ForwardTarget.CardZone.BACKUP
					                          : c.isMonster() ? ForwardTarget.CardZone.MONSTER
					                          :                 ForwardTarget.CardZone.FORWARD;
					eligible.add(new ForwardTarget(isP1, i, cz));
				}
				if (eligible.isEmpty()) {
					logEntry((isP1 ? "P1's" : "P2's") + " Break Zone has no eligible character(s) — salvage skipped");
					return;
				}
				List<ForwardTarget> picks = mw.selectOwnBreakZoneTargets(isP1, eligible, bz, count,
						"Choose " + count + " Character(s) from your Break Zone to add to hand",
						"Waiting for your opponent to choose from their Break Zone...",
						() -> costliestInBreakZone(eligible, bz, count));
				List<ForwardTarget> sorted = new ArrayList<>(picks);
				sorted.sort(java.util.Comparator.comparingInt(ForwardTarget::idx).reversed());
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				for (ForwardTarget t : sorted) {
					CardData card = bz.remove(t.idx());
					hand.add(card);
					logEntry(card.name() + " → " + (isP1 ? "P1's" : "P2's") + " hand from Break Zone");
					mw.noteAddedToHand(card, isP1, true);
				}
				if (isP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
				else       { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
				if (!sorted.isEmpty()) mw.notifyCardsAddedToHandFromBreakZone(isP1);
			}

			@Override public void chooseWarpCardFromBreakZoneToHand() {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = new ArrayList<>();
				for (int i = 0; i < bz.size(); i++) {
					CardData c = bz.get(i);
					if (!c.hasWarp()) continue;
					eligible.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BREAK_ZONE));
				}
				if (eligible.isEmpty()) {
					logEntry((isP1 ? "P1's" : "P2's") + " Break Zone has no card with Warp — skipped");
					return;
				}
				List<ForwardTarget> settled = settledChoice("chooseWarpCardFromBreakZoneToHand");
				List<ForwardTarget> picks = settled != null ? settled : mw.selectOwnBreakZoneTargets(isP1, eligible, bz, 1,
						"Choose 1 Card with Warp from your Break Zone to add to hand",
						"Waiting for your opponent to choose from their Break Zone...",
						() -> costliestInBreakZone(eligible, bz, 1));
				if (choosingOnly) { chosenOnly = picks; return; }
				if (picks.isEmpty()) return;
				ForwardTarget pick = picks.get(0);
				CardData card = bz.remove(pick.idx());
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				hand.add(card);
				logEntry(card.name() + " → " + (isP1 ? "P1's" : "P2's") + " hand from Break Zone");
				mw.noteAddedToHand(card, isP1, true);
				if (isP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
				else       { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
				mw.notifyCardsAddedToHandFromBreakZone(isP1);
			}

			@Override public void eachPlayerSelectUpToNAndBreak(int count, boolean inclForwards, boolean inclMonsters) {
				// Build P1 eligible list
				List<ForwardTarget> p1Eligible = new ArrayList<>();
				if (inclForwards)
					for (int i = 0; i < mw.p1ForwardCards.size(); i++)
						p1Eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
				if (inclMonsters)
					for (int i = 0; i < mw.p1MonsterCards.size(); i++)
						p1Eligible.add(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER));

				List<ForwardTarget> p2Eligible = new ArrayList<>();
				if (inclForwards)
					for (int i = 0; i < mw.p2ForwardCards.size(); i++)
						p2Eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
				if (inclMonsters)
					for (int i = 0; i < mw.p2MonsterCards.size(); i++)
						p2Eligible.add(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER));

				String title = "Select up to " + count + " Forwards/Monsters to put in Break Zone";
				String wait  = "Waiting for your opponent to select what they put into the Break Zone...";
				// Both seats choose before anything breaks, P1's question first on both clients.
				if (p1Eligible.isEmpty()) logEntry("P1 has no eligible targets — skipping selection");
				// "Select as many as possible": up to the count, but never fewer than the seat has.
				// With no more than the count there is nothing to choose, so the seat is not asked.
				List<ForwardTarget> p1Picks = p1Eligible.size() <= count ? p1Eligible
						: mw.selectOwnFieldTargets(true, p1Eligible, count, false,
								title, wait, () -> mw.aiPickForwardsOrMonstersForBreak(true, count, inclForwards, inclMonsters));
				List<ForwardTarget> p2Picks = p2Eligible.size() <= count ? p2Eligible
						: mw.selectOwnFieldTargets(false, p2Eligible, count, false,
								title, wait, () -> mw.aiPickForwardsOrMonstersForBreak(false, count, inclForwards, inclMonsters));
				for (ForwardTarget t : p2Picks) logSelectedOwnCard(false, t);

				// Break in descending index order to avoid shifting
				p1Picks.stream().sorted(java.util.Comparator.comparingInt(ForwardTarget::idx).reversed())
						.forEach(this::forceTargetToBreakZone);
				p2Picks.stream().sorted(java.util.Comparator.comparingInt(ForwardTarget::idx).reversed())
						.forEach(this::forceTargetToBreakZone);
			}


			@Override public void opponentSelectsUpToNForwardsBreakRest(int count) {
				boolean oppIsP1 = !isP1;
				breakForwardsOtherThan(oppIsP1, forwardsKeptBySeat(oppIsP1, count, true,
						"Select up to " + count + " Forward(s) you control to keep — the rest are broken",
						"Waiting for your opponent to select the Forwards they keep..."));
			}

			@Override public void eachPlayerSelectForwardsBreakRest(int count) {
				// Both seats are asked before anything breaks, so each choice is made against the
				// board as the effect found it. Resolving one side's break in between would move
				// the row the other side had already been shown.
				String title = "Each player selects " + count + " Forward(s) — choose yours to keep";
				List<ForwardTarget> p1Kept = forwardsKeptBySeat(true, count, false, title,
						"Waiting for your opponent to select the Forward they keep...");
				List<ForwardTarget> p2Kept = forwardsKeptBySeat(false, count, false, title,
						"Waiting for your opponent to select the Forward they keep...");

				mw.asOneDeparture(() -> {
					breakForwardsOtherThan(true,  p1Kept);
					breakForwardsOtherThan(false, p2Kept);
				});
			}

			/**
			 * One seat's half of a "select N Forwards you control" effect whose picks are the ones
			 * that <em>survive</em>. Returns what that seat kept, empty when they control nothing.
			 *
			 * @param upTo whether the seat may confirm on fewer than {@code count} — "up to N" lets
			 *             them keep nothing at all, a plain "N" does not
			 */
			private List<ForwardTarget> forwardsKeptBySeat(boolean seatIsP1, int count, boolean upTo,
					String title, String waitPrompt) {
				List<ForwardTarget> eligible = ownForwards(seatIsP1);
				if (eligible.isEmpty()) {
					logEntry((seatIsP1 ? "P1" : "[P2]") + " controls no Forwards — nothing to select");
					return List.of();
				}
				List<ForwardTarget> kept = mw.selectOwnFieldTargets(seatIsP1, eligible, count, upTo,
						title, waitPrompt, () -> aiForwardsWorthKeeping(seatIsP1, count));
				for (ForwardTarget t : kept) logSelectedOwnCard(seatIsP1, t);
				return kept;
			}

			/**
			 * The {@code count} Forwards on {@code seatIsP1}'s row the AI can least afford to lose —
			 * the mirror of the pick it makes when a card asks it to give one up, so costliest first.
			 */
			private List<ForwardTarget> aiForwardsWorthKeeping(boolean seatIsP1, int count) {
				List<ForwardTarget> byValue = new ArrayList<>(ownForwards(seatIsP1));
				byValue.sort(Comparator.comparingInt((ForwardTarget t) -> {
					CardData c = cardAtTarget(t);
					return c == null ? 0 : c.cost();
				}).reversed());
				return List.copyOf(byValue.subList(0, Math.min(count, byValue.size())));
			}

			/** Puts every Forward on {@code seatIsP1}'s row except those in {@code kept} into the Break Zone. */
			private void breakForwardsOtherThan(boolean seatIsP1, List<ForwardTarget> kept) {
				mw.asOneDeparture(() -> putForwardsOtherThan(seatIsP1, kept));
			}

			private void putForwardsOtherThan(boolean seatIsP1, List<ForwardTarget> kept) {
				// Descending row index, so removing one Forward cannot shift the index of another
				// still waiting. The kept picks name indices in the row as it stands, which is why
				// nothing may have been broken before this runs.
				Set<Integer> keptIdx = new HashSet<>();
				for (ForwardTarget t : kept) keptIdx.add(t.idx());
				List<CardData> row = seatIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = row.size() - 1; i >= 0; i--) {
					if (keptIdx.contains(i)) continue;
					forceTargetToBreakZone(new ForwardTarget(seatIsP1, i, ForwardTarget.CardZone.FORWARD));
				}
			}

			@Override public void eachPlayerSelectUpToNActiveAndDullFreeze(int count,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters) {
				List<ForwardTarget> p1Eligible =
						activeCharacters(true, inclForwards, inclBackups, inclMonsters);
				List<ForwardTarget> p2Eligible =
						activeCharacters(false, inclForwards, inclBackups, inclMonsters);

				// "(select as many as possible)" is not a choice about how many, so the prompt asks
				// for exactly what is there: an "up to" bar would let the player confirm on none.
				List<ForwardTarget> p1Picks = selectActiveToDullFreeze(true,  count, p1Eligible);
				List<ForwardTarget> p2Picks = selectActiveToDullFreeze(false, count, p2Eligible);

				p1Picks.forEach(this::dullAndFreezeTarget);
				p2Picks.forEach(this::dullAndFreezeTarget);
			}

			/**
			 * One seat's half of {@link #eachPlayerSelectUpToNActiveAndDullFreeze}. "(select as many
			 * as possible)" is not a choice about how many, so the seat is asked for exactly what is
			 * there: an "up to" bar would let them confirm on none. The AI gives up its cheapest, the
			 * same reading of "which hurts least" the break selections take.
			 */
			private List<ForwardTarget> selectActiveToDullFreeze(boolean seatIsP1, int count,
					List<ForwardTarget> eligible) {
				int n = Math.min(count, eligible.size());
				if (n == 0) return List.of();
				List<ForwardTarget> picks = mw.selectOwnFieldTargets(seatIsP1, eligible, n, false,
						"Select " + n + " active Character(s) to dull and Freeze",
						"Waiting for your opponent to select what they dull and Freeze...",
						() -> {
							List<ForwardTarget> byCost = new ArrayList<>(eligible);
							byCost.sort(Comparator.comparingInt(t -> {
								CardData c = cardAtTarget(t);
								return c == null ? 0 : c.cost();
							}));
							return List.copyOf(byCost.subList(0, n));
						});
				for (ForwardTarget t : picks) logSelectedOwnCard(seatIsP1, t);
				return picks;
			}

			/** Every active Character {@code isP1Side} controls, in the rows the caller asked for. */
			private List<ForwardTarget> activeCharacters(boolean isP1Side, boolean inclForwards,
					boolean inclBackups, boolean inclMonsters) {
				List<ForwardTarget> out = new ArrayList<>();
				if (inclForwards) {
					List<CardState> states = isP1Side ? mw.p1ForwardStates : mw.p2ForwardStates;
					for (int i = 0; i < states.size(); i++)
						if (states.get(i) == CardState.ACTIVE)
							out.add(new ForwardTarget(isP1Side, i, ForwardTarget.CardZone.FORWARD));
				}
				if (inclBackups) {
					CardData[] cards  = isP1Side ? mw.p1BackupCards  : mw.p2BackupCards;
					CardState[] states = isP1Side ? mw.p1BackupStates : mw.p2BackupStates;
					for (int i = 0; i < cards.length; i++)
						if (cards[i] != null && states[i] == CardState.ACTIVE)
							out.add(new ForwardTarget(isP1Side, i, ForwardTarget.CardZone.BACKUP));
				}
				if (inclMonsters) {
					List<CardState> states = isP1Side ? mw.p1MonsterStates : mw.p2MonsterStates;
					for (int i = 0; i < states.size(); i++)
						if (states.get(i) == CardState.ACTIVE)
							out.add(new ForwardTarget(isP1Side, i, ForwardTarget.CardZone.MONSTER));
				}
				return out;
			}


	// =========================================================================================
	// Target-addressed state changes and breaks
	// =========================================================================================
			@Override public void activateTarget(ForwardTarget t) {
				// Read before the switch, so "becomes active" fires only on a card that was dull.
				// This primitive has no already-active guard of its own — activating an active card
				// is a no-op the rest of the engine relies on — so the transition is established
				// here rather than by the arms below.
				CardState before = targetState(t);
				activateTargetState(t);
				if (before == CardState.DULL) {
					CardData activated = cardAtTarget(t);
					if (activated != null)
						mw.autoAbilityTriggers.triggerAutoAbilitiesForBecomesActiveByEffect(
								activated, t.isP1(), isP1);
				}
			}

			private void activateTargetState(ForwardTarget t) {
				switch (t.zone()) {
					case FORWARD -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1ForwardCards.size()) { mw.p1ForwardStates.set(i, CardState.ACTIVE); logEntry(p1Forward(i).name() + " is activated"); mw.refreshP1ForwardSlot(i); } }
						else          { if (i < mw.p2ForwardCards.size()) { mw.p2ForwardStates.set(i, CardState.ACTIVE); logEntry("[P2] " + mw.p2ForwardCards.get(i).name() + " is activated"); mw.refreshP2ForwardSlot(i); } }
					}
					case BACKUP -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1BackupCards.length && mw.p1BackupCards[i] != null) { mw.p1BackupStates[i] = CardState.ACTIVE; logEntry(mw.p1BackupCards[i].name() + " is activated"); mw.refreshP1BackupSlot(i); } }
						else          { if (i < mw.p2BackupCards.length && mw.p2BackupCards[i] != null) { mw.p2BackupStates[i] = CardState.ACTIVE; logEntry("[P2] " + mw.p2BackupCards[i].name() + " is activated"); mw.refreshP2BackupSlot(i); } }
					}
					case MONSTER -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1MonsterCards.size()) { mw.p1MonsterStates.set(i, CardState.ACTIVE); logEntry(mw.p1MonsterCards.get(i).name() + " is activated"); mw.refreshP1MonsterSlot(i); } }
						else          { if (i < mw.p2MonsterCards.size()) { mw.p2MonsterStates.set(i, CardState.ACTIVE); logEntry("[P2] " + mw.p2MonsterCards.get(i).name() + " is activated"); mw.refreshP2MonsterSlot(i); } }
					}
				}
			}

			@Override public void dullTarget(ForwardTarget t) {
				// Read before the switch for the Backup and Monster rows. The Forward arm delegates
				// to dullP1Forward/dullP2Forward, which fire their own becomes-dull triggers because
				// the rest of the engine calls them directly; the other two rows have no such
				// primitive and set the state inline, so their transition is fired below. Without
				// it 13-109R Hope's "an active Character opponent controls becomes dull" watched
				// only Forwards, which is not what "Character" says.
				CardState beforeDull = targetState(t);
				switch (t.zone()) {
					case FORWARD -> { if (t.isP1()) dullP1Forward(t.idx()); else dullP2Forward(t.idx()); }
					case BACKUP  -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1BackupCards.length && mw.p1BackupCards[i] != null) { mw.p1BackupStates[i] = CardState.DULL; logEntry(mw.p1BackupCards[i].name() + " is dulled"); mw.refreshP1BackupSlot(i); } }
						else          { if (i < mw.p2BackupCards.length && mw.p2BackupCards[i] != null) { mw.p2BackupStates[i] = CardState.DULL; logEntry("[P2] " + mw.p2BackupCards[i].name() + " is dulled"); mw.refreshP2BackupSlot(i); } }
					}
					case MONSTER -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1MonsterCards.size()) { mw.p1MonsterStates.set(i, CardState.DULL); logEntry(mw.p1MonsterCards.get(i).name() + " is dulled"); mw.refreshP1MonsterSlot(i); } }
						else          { if (i < mw.p2MonsterCards.size()) { mw.p2MonsterStates.set(i, CardState.DULL); logEntry("[P2] " + mw.p2MonsterCards.get(i).name() + " is dulled"); mw.refreshP2MonsterSlot(i); } }
					}
				}
				if (t.zone() != ForwardTarget.CardZone.FORWARD && beforeDull == CardState.ACTIVE) {
					CardData dulled = cardAtTarget(t);
					if (dulled != null)
						mw.autoAbilityTriggers.triggerAutoAbilitiesForBecomesDullByEffect(
								dulled, t.isP1(), isP1);
				}
			}

			/** The dull/active state of whatever sits at {@code t}, or {@code null} if nothing does. */
			private CardState targetState(ForwardTarget t) {
				return switch (t.zone()) {
					case FORWARD -> t.isP1()
							? (t.idx() < mw.p1ForwardStates.size() ? mw.p1ForwardStates.get(t.idx()) : null)
							: (t.idx() < mw.p2ForwardStates.size() ? mw.p2ForwardStates.get(t.idx()) : null);
					case BACKUP  -> t.isP1()
							? (t.idx() < mw.p1BackupCards.length && mw.p1BackupCards[t.idx()] != null ? mw.p1BackupStates[t.idx()] : null)
							: (t.idx() < mw.p2BackupCards.length && mw.p2BackupCards[t.idx()] != null ? mw.p2BackupStates[t.idx()] : null);
					case MONSTER -> t.isP1()
							? (t.idx() < mw.p1MonsterStates.size() ? mw.p1MonsterStates.get(t.idx()) : null)
							: (t.idx() < mw.p2MonsterStates.size() ? mw.p2MonsterStates.get(t.idx()) : null);
					default -> null;
				};
			}

			@Override public void toggleTargetDullActivate(ForwardTarget t) {
				CardState state = targetState(t);
				if (state == null) return;
				if (state == CardState.DULL) activateTarget(t);
				else                         dullTarget(t);
			}

			@Override public void freezeTarget(ForwardTarget t) {
				switch (t.zone()) {
					case FORWARD -> { if (t.isP1()) freezeP1Forward(t.idx()); else freezeP2Forward(t.idx()); }
					case BACKUP  -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1BackupCards.length && mw.p1BackupCards[i] != null) { mw.p1BackupFrozen[i] = true; logEntry(mw.p1BackupCards[i].name() + " is frozen"); mw.refreshP1BackupSlot(i); } }
						else          { if (i < mw.p2BackupCards.length && mw.p2BackupCards[i] != null) { mw.p2BackupFrozen[i] = true; logEntry("[P2] " + mw.p2BackupCards[i].name() + " is frozen"); mw.refreshP2BackupSlot(i); } }
					}
					case MONSTER -> {
						int i = t.idx();
						if (t.isP1()) { if (i < mw.p1MonsterCards.size()) { mw.p1MonsterFrozen.set(i, true); logEntry(mw.p1MonsterCards.get(i).name() + " is frozen"); mw.refreshP1MonsterSlot(i); } }
						else          { if (i < mw.p2MonsterCards.size()) { mw.p2MonsterFrozen.set(i, true); logEntry("[P2] " + mw.p2MonsterCards.get(i).name() + " is frozen"); mw.refreshP2MonsterSlot(i); } }
					}
				}
			}

			@Override public void dullOrFreezeTarget(ForwardTarget t) {
				CardState state = switch (t.zone()) {
					case FORWARD -> t.isP1()
							? (t.idx() < mw.p1ForwardStates.size() ? mw.p1ForwardStates.get(t.idx()) : null)
							: (t.idx() < mw.p2ForwardStates.size() ? mw.p2ForwardStates.get(t.idx()) : null);
					case BACKUP  -> t.isP1()
							? (t.idx() < mw.p1BackupCards.length && mw.p1BackupCards[t.idx()] != null ? mw.p1BackupStates[t.idx()] : null)
							: (t.idx() < mw.p2BackupCards.length && mw.p2BackupCards[t.idx()] != null ? mw.p2BackupStates[t.idx()] : null);
					case MONSTER -> t.isP1()
							? (t.idx() < mw.p1MonsterStates.size() ? mw.p1MonsterStates.get(t.idx()) : null)
							: (t.idx() < mw.p2MonsterStates.size() ? mw.p2MonsterStates.get(t.idx()) : null);
					default -> null;
				};
				if (state == null) return;
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				String name = card != null ? card.name() : "Forward";
				// Option 0 dulls, 1 freezes; a closed dialog dulls, as it always did.
				int pick = mw.decideOption(isP1, 2,
						"Waiting for your opponent to choose Dull or Freeze...",
						() -> {
							Object[] options = { "Dull", "Freeze" };
							int result = JOptionPane.showOptionDialog(mw.frame,
									"Dull or Freeze " + name + "?",
									"Dull or Freeze",
									JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE,
									null, options, options[0]);
							return result == 1 ? 1 : 0;
						},
						() -> {
							// AI picks the option that actually changes state
							boolean dull = state != CardState.DULL;
							logEntry("[AI] chooses to " + (dull ? "Dull" : "Freeze") + " " + name);
							return dull ? 0 : 1;
						});
				boolean chooseDull = pick != 1;
				if (chooseDull) dullTarget(t);
				else            freezeTarget(t);
			}

			@Override public void dullAndFreezeTarget(ForwardTarget t) { dullTarget(t); freezeTarget(t); }

			@Override public void breakTarget(ForwardTarget t) {
				if (breakRefused(t)) return;
				switch (t.zone()) {
					case FORWARD -> { if (t.isP1()) breakP1Forward(t.idx()); else breakP2Forward(t.idx()); }
					case BACKUP  -> breakBackupSlot(t.isP1(), t.idx());
					case MONSTER -> breakMonsterSlot(t.isP1(), t.idx());
				}
			}

			/**
			 * Whether something keeps the card at {@code t} from being broken by this effect, logged when so. Every
			 * break an effect makes asks it: of a chosen card, of each card a "Break all the Forwards." reaches
			 * (6-083H Y'shtola stands through it), and of the Forward that blocked.
			 */
			private boolean breakRefused(ForwardTarget t) {
				CardData breakCard = mw.autoAbilityTriggers.fieldCardData(t);
				if (leaveFieldProtected(breakCard, t.isP1())) return true;
				if (breakCard != null && !mw.lostAbilitiesCards.contains(breakCard)) {
					if (breakCard.hasTrait(CardData.Trait.CANNOT_BE_BROKEN)) {
						logEntry((t.isP1() ? "" : "[P2] ") + breakCard.name() + " cannot be broken (protected until end of turn)");
						return true;
					}
					if (nonDmgShieldAnswers(t.isP1(), breakCard::hasTrait)) {
						logEntry((t.isP1() ? "" : "[P2] ") + breakCard.name() + " cannot be broken by this effect (protected from non-damage breaks)");
						return true;
					}
					if (t.zone() == ForwardTarget.CardZone.FORWARD && t.idx() >= 0) {
						EnumSet<CardData.Trait> tmp = t.isP1()
								? mw.p1ForwardTempTraits.get(t.idx())
								: mw.p2ForwardTempTraits.get(t.idx());
						if (tmp.contains(CardData.Trait.CANNOT_BE_BROKEN)
								|| (t.isP1() ? mw.effectiveP1HasTrait(t.idx(), CardData.Trait.CANNOT_BE_BROKEN)
								             : mw.effectiveP2HasTrait(t.idx(), CardData.Trait.CANNOT_BE_BROKEN))) {
							logEntry((t.isP1() ? "" : "[P2] ") + breakCard.name() + " cannot be broken");
							return true;
						}
						if (nonDmgShieldAnswers(t.isP1(), trait -> tmp.contains(trait)
								|| (t.isP1() ? mw.effectiveP1HasTrait(t.idx(), trait) : mw.effectiveP2HasTrait(t.idx(), trait)))) {
							logEntry((t.isP1() ? "" : "[P2] ") + breakCard.name() + " cannot be broken by this effect (protected from non-damage breaks)");
							return true;
						}
					} else {
						// A Backup or Monster is shielded by what this turn's effects gave it (18-053C
						// Delusory Knight) and by the field grants (Auron 1-002R's "The Backups you
						// control cannot be broken by your opponent's Summons or abilities.").
						if (mw.effectiveCardHasTrait(breakCard, t.isP1(), CardData.Trait.CANNOT_BE_BROKEN)) {
							logEntry((t.isP1() ? "" : "[P2] ") + breakCard.name() + " cannot be broken");
							return true;
						}
						if (nonDmgShieldAnswers(t.isP1(), trait -> mw.effectiveCardHasTrait(breakCard, t.isP1(), trait))) {
							logEntry((t.isP1() ? "" : "[P2] ") + breakCard.name() + " cannot be broken by this effect (protected from non-damage breaks)");
							return true;
						}
					}
				}
				return false;
			}

			/**
			 * Whether one of the "cannot be broken by … that don't deal damage" shields among the traits
			 * {@code has} answers this effect, breaking a card on {@code cardIsP1}'s side. Each printing
			 * names what it stops: opposing Summons and abilities (18-029R Hein), opposing abilities
			 * (25-044C Ceodore), or abilities of either side (28-077R Wicked Thunder).
			 */
			private boolean nonDmgShieldAnswers(boolean cardIsP1, Predicate<CardData.Trait> has) {
				boolean opposing = cardIsP1 != isP1;
				if (opposing && has.test(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG)) return true;
				if (mw.summonIsResolving()) return false;
				return has.test(CardData.Trait.CANNOT_BE_BROKEN_BY_ABILITY_NON_DMG)
						|| opposing && has.test(CardData.Trait.CANNOT_BE_BROKEN_BY_OPP_ABILITY_NON_DMG);
			}

			/**
			 * Breaks the Backup in {@code isP1}'s slot {@code i} by an effect. The slot helpers are the
			 * one exit Backups share with a put into the Break Zone — replacements ("remove it from the
			 * game instead"), the card's own leaves-the-field and Break Zone triggers — and a break adds
			 * only its own watchers on top (2-041H Doctor Cid).
			 */
			private void breakBackupSlot(boolean isP1, int i) {
				CardData[] cards = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				if (i < 0 || i >= cards.length || cards[i] == null) return;
				CardData c = cards[i];
				if (isP1) mw.autoAbilityTriggers.breakP1BackupSlot(i); else mw.breakP2BackupSlot(i);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBrokenByOpponent(c, isP1);
			}

			/** The Monster twin of {@link #breakBackupSlot}. */
			private void breakMonsterSlot(boolean isP1, int i) {
				List<CardData> cards = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				if (i < 0 || i >= cards.size()) return;
				if (isP1) mw.autoAbilityTriggers.breakP1MonsterSlot(i); else mw.breakP2MonsterSlot(i);
			}

			@Override public void removeTargetFromGame(ForwardTarget t) {
				// A Break Zone card is not on the field, so the shield has nothing to say about it.
				if (t.zone() != ForwardTarget.CardZone.BREAK_ZONE
						&& leaveFieldProtected(mw.autoAbilityTriggers.fieldCardData(t), t.isP1())) return;
				// The Break Zone has a shield of its own (Lenna 18-100L, Ultimecia 22-073L, and
				// Terra 23-011L for Summons). Checked ahead of the crediting below: a removal that
				// never happens must not be credited to the resolving ability, or a later "the
				// cards removed by this ability" wording would call back a card still in the zone.
				if (t.zone() == ForwardTarget.CardZone.BREAK_ZONE && t.isP1() != isP1) {
					CardData shielded = cardAtTarget(t);
					if (shielded != null && staysInOppBreakZone(shielded)) return;
				}
				// Credit the removal to the ability resolving right now, so wordings like "cards
				// removed by Anima's ability" (19-123H, whose enter-the-field effect removes Break
				// Zone cards) can call them back later. Resolved per zone because the field-card
				// lookup does not cover the Break Zone.
				if (mw.currentAbilitySource != null) {
					CardData removedCard = cardAtTarget(t);
					if (removedCard != null)
						mw.cardsRemovedBySource.computeIfAbsent(mw.currentAbilitySource, k -> new ArrayList<>())
								.add(removedCard);
				}
				switch (t.zone()) {
					case FORWARD -> { if (t.isP1()) removeP1ForwardFromGame(t.idx()); else removeP2ForwardFromGame(t.idx()); }
					case BACKUP  -> mw.removeBackupFromGame(t.isP1(), t.idx());
					case MONSTER -> mw.removeMonsterFromGame(t.isP1(), t.idx());
					case BREAK_ZONE -> {
						int i = t.idx();
						List<CardData> bz = t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
						if (i >= bz.size()) return;
						CardData c = bz.remove(i);
						mw.lastRemovedFromGameCardCost  = c.cost();
						mw.lastRemovedFromGameCardPower = c.power();
						logEntry((t.isP1() ? "" : "[P2] ") + c.name() + " → Removed From Game (from Break Zone)");
						mw.gameState.addToPermanentRfp(c, t.isP1());
						if (t.isP1()) { mw.refreshP1BreakLabel(); mw.refreshP1WarpZoneUI(); }
						else          { mw.refreshP2BreakLabel(); mw.refreshP2WarpZoneUI(); }
					}
				}
			}


	// =========================================================================================
	// Remove from game; deck-top manipulation
	// =========================================================================================
			@Override public List<CardData> removeTopCardsOfDeckFromGame(int count, CardData source) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				List<CardData> removed = new ArrayList<>();
				for (int i = 0; i < count && !deck.isEmpty(); i++) {
					CardData c = deck.pollFirst();
					mw.gameState.addToPermanentRfpFromDeck(c, isP1);
					if (source != null)
						mw.cardsRemovedBySource.computeIfAbsent(source, k -> new ArrayList<>()).add(c);
					logEntry(c.name() + " → Removed From Game (top of deck)");
					removed.add(c);
				}
				if (isP1) { mw.refreshP1DeckLabel(); mw.refreshP1WarpZoneUI(); }
				else      { mw.refreshP2DeckLabel(); mw.refreshP2WarpZoneUI(); }
				return removed;
			}

			@Override public List<CardData> opponentRemovesTopCardsOfDeckFromGame(int count) {
				boolean oppIsP1 = !isP1;
				Deque<CardData> deck = oppIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				List<CardData> removed = new ArrayList<>();
				for (int i = 0; i < count && !deck.isEmpty(); i++) {
					CardData c = deck.pollFirst();
					mw.gameState.addToPermanentRfpFromDeck(c, oppIsP1);
					logEntry(c.name() + " → Removed From Game (top of opponent's deck)");
					removed.add(c);
				}
				if (oppIsP1) { mw.refreshP1DeckLabel(); mw.refreshP1WarpZoneUI(); }
				else         { mw.refreshP2DeckLabel(); mw.refreshP2WarpZoneUI(); }
				return removed;
			}

			@Override public int ownDeckSize() {
				return (isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size();
			}

			@Override public void removeTopCardsOfDeckFromGameCastableThisTurn(int count,
					CardData source, int costReduction, boolean floorAtOne) {
				removeTopCardsOfDeckFromGameCastableThisTurn(count, source, costReduction, floorAtOne, null);
			}

			@Override public void removeTopCardsOfDeckFromGameCastableThisTurn(int count,
					CardData source, int costReduction, boolean floorAtOne, String category) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				for (int i = 0; i < count && !deck.isEmpty(); i++) {
					CardData c = deck.pollFirst();
					mw.gameState.addToPermanentRfpFromDeck(c, isP1);
					if (source != null)
						mw.cardsRemovedBySource.computeIfAbsent(source, k -> new ArrayList<>()).add(c);
					if (category != null && !meetsCategoryFilter(c, category)) {
						logEntry((isP1 ? "" : "[P2] ") + c.name() + " → Removed From Game (top of deck) — not Category "
								+ category + ", so not castable");
						continue;
					}
					// "It cannot become 0" is a floor on the price, and the card whose price it is
					// is known right here — so the discount is trimmed to what this card can take
					// rather than teaching PlayableEntry a rule only one printing states.
					int reduction = floorAtOne
							? Math.max(0, Math.min(costReduction, c.cost() - 1))
							: costReduction;
					mw.registerBorrowedPlayable(isP1, c, new PlayableEntry(
							PlayableEntry.SourceZone.RFP, reduction, false, false, false, true));
					logEntry((isP1 ? "" : "[P2] ") + c.name()
							+ " → Removed From Game (top of deck) — castable this turn"
							+ (reduction > 0 ? " (cost -" + reduction + ")" : ""));
				}
				if (isP1) { mw.refreshP1DeckLabel(); mw.refreshP1WarpZoneUI(); }
				else      { mw.refreshP2DeckLabel(); mw.refreshP2WarpZoneUI(); }
			}

			@Override public void lookOpponentTopRemoveOneCastableRestBottom(int look, boolean freeCast) {
				Deque<CardData> oppDeck = isP1 ? mw.gameState.getP2MainDeck() : mw.gameState.getP1MainDeck();
				int n = Math.min(look, oppDeck.size());
				if (n == 0) { logEntry("Look at opponent's top: deck is empty."); return; }
				List<CardData> seen = new ArrayList<>();
				for (CardData c : oppDeck) { seen.add(c); if (seen.size() >= n) break; }
				String[] names = seen.stream().map(CardData::name).toArray(String[]::new);
				// Answered by index, so two copies of one printing are still two choices; the AI
				// takes the dearer card, which is the one worth casting for free.
				int dearest = 0;
				for (int i = 1; i < seen.size(); i++) if (seen.get(i).cost() > seen.get(dearest).cost()) dearest = i;
				final int aiPick = dearest;
				List<Integer> answer = n == 1 ? List.of(0) : mw.decide(PlayerChoice.by(isP1, ChoiceKind.OPTION)
						.prompting("Waiting for your opponent to choose...")
						.locally(() -> {
							int idx = mw.showEffectOptionDialog("Remove 1 card from the game (you can cast it this turn):",
									"Opponent's top " + n, (Object[]) names);
							return idx >= 0 && idx < names.length ? List.of(idx) : List.of(aiPick);
						})
						.byCpu(() -> List.of(aiPick))
						.legalWhen(a -> a.size() == 1 && a.get(0) >= 0 && a.get(0) < names.length,
								"there are " + names.length + " cards to choose from here"));
				CardData removed = seen.get(answer.isEmpty() ? aiPick : answer.get(0));
				// Out of the deck by identity: two copies of one printing are two cards.
				for (int i = 0; i < n; i++) oppDeck.removeFirst();
				mw.gameState.addToPermanentRfpFromDeck(removed, !isP1);
				for (CardData c : seen) if (c != removed) oppDeck.addLast(c);
				logEntry((isP1 ? "" : "[P2] ") + "Removes " + removed.name() + " from the top of the opponent's deck; "
						+ (seen.size() - 1) + " other card(s) to the bottom");
				if (isP1) { mw.refreshP2DeckLabel(); mw.refreshP2WarpZoneUI(); }
				else      { mw.refreshP1DeckLabel(); mw.refreshP1WarpZoneUI(); }
				makeRemovedCardCastable(removed, freeCast, true);
			}

			@Override public void makeRemovedCardCastable(CardData card, boolean freeCast, boolean thisTurnOnly) {
				if (card == null) return;
				mw.registerBorrowedPlayable(isP1, card, new PlayableEntry(
						PlayableEntry.SourceZone.RFP, 0, false, freeCast, false, thisTurnOnly));
				logEntry((isP1 ? "" : "[P2] ") + card.name() + " — castable "
						+ (thisTurnOnly ? "this turn" : "during this game")
						+ (freeCast ? " without paying the cost" : ""));
			}

			/** The card {@code t} currently points at, in any zone including the Break Zone; null if none. */
			private CardData cardAtTarget(ForwardTarget t) {
				if (t == null) return null;
				int i = t.idx();
				switch (t.zone()) {
					case FORWARD -> {
						List<CardData> l = t.isP1() ? mw.p1ForwardCards : mw.p2ForwardCards;
						return i >= 0 && i < l.size() ? l.get(i) : null;
					}
					case BACKUP -> {
						CardData[] a = t.isP1() ? mw.p1BackupCards : mw.p2BackupCards;
						return i >= 0 && i < a.length ? a[i] : null;
					}
					case MONSTER -> {
						List<CardData> l = t.isP1() ? mw.p1MonsterCards : mw.p2MonsterCards;
						return i >= 0 && i < l.size() ? l.get(i) : null;
					}
					case BREAK_ZONE -> {
						List<CardData> l = t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
						return i >= 0 && i < l.size() ? l.get(i) : null;
					}
					default -> { return null; }
				}
			}

			@Override public void returnCardsRemovedBySourceToOwnersHands(CardData source) {
				List<CardData> removed = source == null ? null : mw.cardsRemovedBySource.remove(source);
				if (removed == null || removed.isEmpty()) {
					logEntry((source != null ? source.name() : "Effect")
							+ " removed nothing from the game — no cards to return");
					return;
				}
				for (CardData c : removed) {
					// The pile is what this source removed, but a card can have left the RFP zone
					// since — cast out of it, or called back by something else. Only what is still
					// there comes home.
					if (!mw.gameState.removeFromPermanentRfp(c)) {
						logEntry(c.name() + " is no longer removed from the game — left where it is");
						continue;
					}
					Boolean ownedByP1 = mw.gameState.getIdentity().get(c);
					boolean toP1 = ownedByP1 == null || ownedByP1;
					(toP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(c);
					logEntry((toP1 ? "" : "[P2] ") + c.name() + " → owner's hand (was removed by "
							+ source.name() + ")");
				}
				mw.refreshP1HandLabel();
				mw.refreshP2HandCountLabel();
				mw.refreshP1WarpZoneUI();
				mw.refreshP2WarpZoneUI();
			}

			@Override public int cardsRemovedBySourceCount(CardData source) {
				List<CardData> removed = source == null ? null : mw.cardsRemovedBySource.get(source);
				return removed == null ? 0 : removed.size();
			}

			@Override public int charactersRemovedBySourceCount(CardData source) {
				List<CardData> removed = source == null ? null : mw.cardsRemovedBySource.get(source);
				if (removed == null) return 0;
				int n = 0;
				for (CardData c : removed)
					if (c.isForward() || c.isBackup() || c.isMonster()) n++;
				return n;
			}

			@Override public void putCardsRemovedBySourceIntoBreakZone(CardData source) {
				List<CardData> removed = source == null ? null : mw.cardsRemovedBySource.remove(source);
				if (removed == null || removed.isEmpty()) return;
				for (CardData c : removed) {
					mw.gameState.removeFromPermanentRfp(c);
					mw.addToBreakZone(c, false);
					logEntry(c.name() + " → Break Zone (was removed by " + source.name() + ")");
				}
				if (isP1) mw.refreshP1WarpZoneUI(); else mw.refreshP2WarpZoneUI();
				mw.refreshP1BreakLabel();
				mw.refreshP2BreakLabel();
			}

			@Override public int addCardsRemovedBySourceToHand(CardData source, int count) {
				List<CardData> removed = source == null ? null : mw.cardsRemovedBySource.get(source);
				if (removed == null || removed.isEmpty()) {
					logEntry((source != null ? source.name() : "Effect")
							+ " — no cards left removed by its earlier effect");
					return 0;
				}
				String title = (source.name() + " — add 1 removed card to your hand");
				for (int i = 0; i < count && !removed.isEmpty(); i++) {
					int pick = removed.size() == 1 ? 0 : mw.decideOption(isP1, removed.size(),
							"Waiting for your opponent to choose a removed card...",
							() -> {
								int p = mw.cardPickerDialog.pickCardImage(removed, title, false);
								return p < 0 ? 0 : p;   // dialog dismissed — take the first rather than stall
							},
							() -> {
								int best = 0;           // AI takes the costliest of what it set aside
								for (int j = 1; j < removed.size(); j++)
									if (removed.get(j).cost() > removed.get(best).cost()) best = j;
								return best;
							});
					if (pick < 0) pick = 0;
					CardData c = removed.remove(pick);
					mw.gameState.removeFromPermanentRfp(c);
					(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(c);
					logEntry((isP1 ? "" : "[P2] ") + c.name() + " → hand (removed by " + source.name() + ")");
				}
				if (isP1) { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
				else      { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }
				if (removed.isEmpty()) mw.cardsRemovedBySource.remove(source);
				return removed.size();
			}

			@Override public int removeTopCardOfDeckFromGameAndGetCost() {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) { logEntry("Deck is empty — no card removed"); return 0; }
				CardData c = deck.pollFirst();
				mw.gameState.addToPermanentRfpFromDeck(c, isP1);
				logEntry(c.name() + " → Removed From Game (top of deck, cost=" + c.cost() + ")");
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
				return c.cost();
			}

			@Override public boolean removeTopCardOfDeckFromGameIsForward() {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) { logEntry("Deck is empty — no card removed"); return false; }
				CardData c = deck.pollFirst();
				mw.gameState.addToPermanentRfpFromDeck(c, isP1);
				boolean fwd = c.isForward();
				logEntry(c.name() + " → Removed From Game (top of deck, " + (fwd ? "Forward" : c.type()) + ")");
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
				return fwd;
			}

			@Override public int revealTopNAndAddAllToHandGetTotalCP(int n) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				int take = Math.min(n, deck.size());
				if (take == 0) { logEntry("Deck is empty — no cards revealed"); return 0; }
				List<CardData> revealed = new ArrayList<>();
				for (int i = 0; i < take; i++) revealed.add(deck.pollFirst());
				int totalCp = revealed.stream().mapToInt(CardData::cost).sum();
				String prefix = isP1 ? "" : "[P2] ";
				logEntry(prefix + "Reveal top " + take + " card(s): " +
						revealed.stream().map(CardData::name).collect(Collectors.joining(", ")) +
						" (total CP=" + totalCp + ")");
				hand.addAll(revealed);
				mw.noteShownInHand(isP1, revealed);
				if (isP1) { mw.refreshP1DeckLabel(); mw.refreshP1HandLabel(); }
				else       { mw.refreshP2DeckLabel(); mw.refreshP2HandCountLabel(); }
				return totalCp;
			}

			@Override public int revealTopNCountJobPlaceAllAtBottom(int n, String job) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int take = Math.min(n, deck.size());
				if (take == 0) { logEntry("Deck is empty — no cards revealed"); return 0; }
				List<CardData> revealed = new ArrayList<>();
				for (int i = 0; i < take; i++) revealed.add(deck.pollFirst());
				int matchCount = (int) revealed.stream().filter(c -> CardFilters.meetsJobFilter(c, job)).count();
				String prefix = isP1 ? "" : "[P2] ";
				logEntry(prefix + "Reveal top " + take + " card(s): " +
						revealed.stream().map(CardData::name).collect(Collectors.joining(", ")) +
						" (Job " + job + " matches: " + matchCount + ")");
				java.util.Collections.shuffle(revealed, mw.deckRandom(isP1));
				for (CardData c : revealed) { deck.addLast(c); logEntry(c.name() + " → bottom of deck"); }
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
				return matchCount;
			}

			@Override public int revealTopNCountDistinctElementsPlaceAllAtBottom(int n) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int take = Math.min(n, deck.size());
				if (take == 0) { logEntry("Deck is empty — no cards revealed"); return 0; }
				List<CardData> revealed = new ArrayList<>();
				for (int i = 0; i < take; i++) revealed.add(deck.pollFirst());
				Set<String> elements = new HashSet<>();
				for (CardData c : revealed) elements.addAll(PickGate.elementsOf(c));
				String prefix = isP1 ? "" : "[P2] ";
				logEntry(prefix + "Reveal top " + take + " card(s): "
						+ revealed.stream().map(CardData::name).collect(Collectors.joining(", "))
						+ " (" + elements.size() + " different Element(s): "
						+ String.join(", ", new java.util.TreeSet<>(elements)) + ")");
				java.util.Collections.shuffle(revealed, mw.deckRandom(isP1));
				for (CardData c : revealed) { deck.addLast(c); logEntry(c.name() + " → bottom of deck"); }
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
				return elements.size();
			}

			@Override public void shuffleDeck() {
				mw.shuffleDeck(isP1);
				logEntry("Shuffled deck");
			}


	// =========================================================================================
	// Playing targets onto the field; Break Zone moves
	// =========================================================================================
			@Override public ForwardTarget playTargetOntoField(ForwardTarget t) {
				return playFromBreakZone(t, false, false);
			}

			@Override public ForwardTarget playTargetOntoFieldNoAutoAbility(ForwardTarget t) {
				return playFromBreakZone(t, true, false);
			}

			@Override public ForwardTarget playTargetOntoOwnField(ForwardTarget t) {
				return playFromBreakZone(t, false, true);
			}

			/**
			 * @param suppressAutoAbility hold back the card's own enters-the-field trigger. Armed
			 *                            after the guards above have passed and immediately before
			 *                            placement, which fires that trigger: set any earlier and a
			 *                            play that turns out to be prohibited would leave the flag
			 *                            standing for whatever card entered next.
			 */
			private ForwardTarget playFromBreakZone(ForwardTarget t, boolean suppressAutoAbility,
					boolean ontoOwnField) {
				List<CardData> bz = t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				if (t.idx() >= bz.size()) return null;
				// Which side the card lands on: normally the one whose Break Zone it came from,
				// but "onto your field" puts it on the resolving player's instead.
				boolean landsOnP1 = ontoOwnField ? isP1 : t.isP1();
				if (cannotEnterField(bz.get(t.idx()), landsOnP1, false, "Break Zone")) {
					markEffectFizzled();
					return null;
				}
				CardData card = bz.remove(t.idx());
				mw.entryOrigin.put(card, MainWindow.EntryOrigin.BREAK_ZONE);
				String src = t.isP1() == isP1 ? "Break Zone" : "opponent's Break Zone";
				logEntry(card.name() + " played from " + src + " onto "
						+ (ontoOwnField && t.isP1() != isP1 ? "your field" : "field")
						+ (suppressAutoAbility ? " (no ETF auto-ability)" : ""));
				if (suppressAutoAbility) mw.suppressAutoAbilityForNextCards = 1;
				ForwardTarget landed;
				if (landsOnP1) {
					if (card.isBackup())       { mw.placeCardInFirstBackupSlot(card); landed = ownBackupTargetOf(true, card); }
					else if (card.isMonster()) { mw.placeCardInMonsterZone(card);     landed = new ForwardTarget(true, mw.p1MonsterCards.size() - 1, ForwardTarget.CardZone.MONSTER); }
					else                       { mw.placeCardInForwardZone(card);     landed = new ForwardTarget(true, mw.p1ForwardCards.size() - 1, ForwardTarget.CardZone.FORWARD); }
				} else {
					if (card.isBackup())       { mw.placeP2CardInFirstBackupSlot(card); landed = ownBackupTargetOf(false, card); }
					else if (card.isMonster()) { mw.placeP2CardInMonsterZone(card);     landed = new ForwardTarget(false, mw.p2MonsterCards.size() - 1, ForwardTarget.CardZone.MONSTER); }
					else                       { mw.placeP2CardInForwardZone(card);     landed = new ForwardTarget(false, mw.p2ForwardCards.size() - 1, ForwardTarget.CardZone.FORWARD); }
				}
				if (t.isP1()) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				return landed;
			}

			/** The backup slot {@code card} occupies after being placed, or {@code null} if not found. */
			private ForwardTarget ownBackupTargetOf(boolean p1, CardData card) {
				CardData[] slots = p1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; i < slots.length; i++)
					if (slots[i] == card) return new ForwardTarget(p1, i, ForwardTarget.CardZone.BACKUP);
				return null;
			}

			@Override public List<ForwardTarget> selectTwoOwnBreakZoneForwards(
					String element, int maxCost1, int maxCost2) {
				List<ForwardTarget> settled = settledChoice("selectTwoOwnBreakZoneForwards");
				if (settled != null) return settled;
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				ForwardTarget first = pickOwnBzForward(bz, element, maxCost1, -1);
				if (first == null) return List.of();
				ForwardTarget second = pickOwnBzForward(bz, element, maxCost2, first.idx());
				if (second == null) return List.of();
				return List.of(first, second);
			}

			/**
			 * Picks one Break Zone Forward of {@code element} costing at most {@code maxCost},
			 * skipping Break Zone index {@code excludeIdx} ({@code -1} to skip nothing).
			 */
			private ForwardTarget pickOwnBzForward(List<CardData> bz, String element, int maxCost, int excludeIdx) {
				List<ForwardTarget> eligible = new ArrayList<>();
				for (int i = 0; i < bz.size(); i++) {
					if (i == excludeIdx) continue;
					CardData card = bz.get(i);
					if (!card.isForward()) continue;
					if (element != null && !card.containsElement(element)) continue;
					if (card.cost() > maxCost) continue;
					eligible.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BREAK_ZONE));
				}
				if (eligible.isEmpty()) return null;
				String title = "Choose 1 " + element + " Forward of cost " + maxCost
						+ " or less in your Break Zone";
				List<ForwardTarget> chosen = mw.selectOwnBreakZoneTargets(isP1, eligible, bz, 1, title,
						"Waiting for your opponent to choose from their Break Zone...",
						() -> {
							ForwardTarget pick = eligible.get(new java.util.Random().nextInt(eligible.size()));
							logEntry("[AI] chose " + bz.get(pick.idx()).name());
							return List.of(pick);
						});
				return chosen.isEmpty() ? null : chosen.get(0);
			}

			@Override public ForwardTarget playTargetOntoFieldDull(ForwardTarget t) {
				ForwardTarget landed = playFromBreakZone(t, false, false);
				if (landed == null || landed.zone() != ForwardTarget.CardZone.FORWARD) return landed;
				// It enters dull rather than becoming dull, so the state is set, not dulled.
				logEntry("  (enters dull)");
				if (landed.isP1()) {
					mw.p1ForwardStates.set(landed.idx(), CardState.DULL);
					mw.refreshP1ForwardSlot(landed.idx());
				} else {
					mw.p2ForwardStates.set(landed.idx(), CardState.DULL);
					mw.refreshP2ForwardSlot(landed.idx());
				}
				return landed;
			}

			@Override public void playTriggeringBrokenCardOntoFieldDull() {
				ForwardTarget t = triggeringBrokenCardInBreakZone();
				if (t != null) playTargetOntoFieldDull(t);
			}

			@Override public void playTriggeringBrokenCardOntoField() {
				ForwardTarget t = triggeringBrokenCardInBreakZone();
				if (t != null) playTargetOntoField(t);
			}

			/**
			 * Where the card whose departure fired the resolving trigger stands in the resolving
			 * player's Break Zone, or {@code null} (logged, and the effect fizzled) when there is no
			 * such card or it has left. Found by identity: the zone routinely holds several copies of
			 * a name, and it is this instance's return that was earned.
			 */
			private ForwardTarget triggeringBrokenCardInBreakZone() {
				CardData broken = mw.triggeringBrokenCard;
				if (broken == null) {
					logEntry("No card was placed in the Break Zone by this trigger");
					markEffectFizzled();
					return null;
				}
				List<CardData> bz = isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				for (int i = 0; i < bz.size(); i++)
					if (bz.get(i) == broken) return new ForwardTarget(isP1(), i, ForwardTarget.CardZone.FORWARD);
				logEntry(broken.name() + " is no longer in the Break Zone");
				markEffectFizzled();
				return null;
			}

			@Override public boolean playFaceDownLbCardOntoFieldDull(String cardName) {
				List<CardData> lbDeck = isP1 ? mw.gameState.getP1LbDeck() : mw.gameState.getP2LbDeck();
				Set<Integer>   spent  = isP1 ? mw.spentLbIndices          : mw.p2SpentLbIndices;
				int idx = -1;
				for (int i = 0; i < lbDeck.size(); i++) {
					if (spent.contains(i)) continue;
					if (!meetsCardNameFilter(lbDeck.get(i), cardName)) continue;
					idx = i;
					break;
				}
				if (idx < 0) {
					logEntry("No face down " + cardName + " in " + (isP1 ? "P1" : "P2") + "'s LB deck");
					markEffectFizzled();
					return false;
				}
				CardData card = lbDeck.get(idx);
				if (cannotEnterField(card, isP1, false, "LB deck")) {
					markEffectFizzled();
					return false;
				}
				// Spent before placing: the card is leaving the deck either way, and the LIMIT
				// counter and the viewer both read this set. FieldGrantCalculator subtracts LB
				// cards standing on the field from its face-up tally, so marking it here does not
				// make it count as one of the face-up cards a "for each face up" ability reads.
				spent.add(idx);
				logEntry(card.name() + " played from " + (isP1 ? "P1" : "P2") + "'s LB deck onto field (dull)");
				if (isP1) {
					mw.placeCardInForwardZone(card);
					int newIdx = mw.p1ForwardCards.size() - 1;
					if (newIdx >= 0 && mw.p1ForwardCards.get(newIdx) == card) {
						mw.p1ForwardStates.set(newIdx, CardState.DULL);
						mw.refreshP1ForwardSlot(newIdx);
					}
					mw.refreshP1LimitLabel();
				} else {
					mw.placeP2CardInForwardZone(card);
					int newIdx = mw.p2ForwardCards.size() - 1;
					if (newIdx >= 0 && mw.p2ForwardCards.get(newIdx) == card) {
						mw.p2ForwardStates.set(newIdx, CardState.DULL);
						mw.refreshP2ForwardSlot(newIdx);
					}
					mw.refreshP2LimitButton();
				}
				return true;
			}

			@Override public boolean turnOneFaceDownLbCardFaceUp() {
				List<CardData> lbDeck = isP1 ? mw.gameState.getP1LbDeck() : mw.gameState.getP2LbDeck();
				Set<Integer>   spent  = isP1 ? mw.spentLbIndices          : mw.p2SpentLbIndices;
				List<Integer> faceDown = new ArrayList<>();
				for (int i = 0; i < lbDeck.size(); i++) if (!spent.contains(i)) faceDown.add(i);
				if (faceDown.isEmpty()) {
					// Not a fizzle to report against the ability: Ardyn's play half has already
					// happened and the FAQ is explicit that it happens whether or not this half
					// can. Logged, because a player watching the LIMIT counter not move is owed
					// the reason.
					logEntry("No face down cards left in " + (isP1 ? "P1" : "P2")
							+ "'s LB deck — nothing to turn face up");
					return false;
				}
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.LB_DECK_CARD)
						.prompting("Waiting for your opponent to turn an LB card face up...")
						.locally(() -> {
							Integer picked = mw.chooseFaceDownLbCardDialog(lbDeck, faceDown);
							return picked == null ? List.of() : List.of(picked);
						})
						// The AI turns up the first card it has left. Which one costs it least is a
						// judgement about a deck it does not plan around, and any face-down index is
						// a legal answer.
						.byCpu(() -> List.of(faceDown.get(0)))
						.legalWhen(a -> a.size() == 1 && faceDown.contains(a.get(0)),
								"only a face down card in that LB deck can be turned face up"));
				if (answer.isEmpty()) {
					logEntry((isP1 ? "P1" : "P2") + " turned no LB card face up");
					return false;
				}
				int idx = answer.get(0);
				spent.add(idx);
				logEntry(lbDeck.get(idx).name() + " turned face up in "
						+ (isP1 ? "P1" : "P2") + "'s LB deck");
				if (isP1) mw.refreshP1LimitLabel(); else mw.refreshP2LimitButton();
				return true;
			}

			@Override public void addTriggeringBrokenCardToHand() {
				CardData broken = mw.triggeringBrokenCard;
				if (broken == null) {
					logEntry("No card was placed in the Break Zone by this trigger");
					markEffectFizzled();
					return;
				}
				// By identity, as the sibling above: the Break Zone routinely holds several copies
				// of a name and it is this instance the trigger watched arrive.
				List<CardData> bz = isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				int idx = -1;
				for (int i = 0; i < bz.size(); i++) if (bz.get(i) == broken) { idx = i; break; }
				if (idx < 0) {
					logEntry(broken.name() + " is no longer in the Break Zone");
					markEffectFizzled();
					return;
				}
				addTargetToHand(new ForwardTarget(isP1(), idx, ForwardTarget.CardZone.BREAK_ZONE));
			}

			@Override public void searchDeckMatchingTriggeringBrokenCardName(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, boolean inclSummons,
					String destination, int count) {
				CardData broken = mw.triggeringBrokenCard;
				if (broken == null) {
					logEntry("No card was placed in the Break Zone by this trigger");
					markEffectFizzled();
					return;
				}
				// Only the name travels, so the card is not looked up in the Break Zone the way its
				// two siblings look theirs up: it may have been moved on again by now, and the name
				// it lent this search is no less true for that.
				logEntry("Searching for a card named " + broken.name());
				searchDeckForCard(inclForwards, inclBackups, inclMonsters, inclSummons,
						-1, null, broken.name(), null, null, null, null, null,
						destination, count, false, null);
			}

			@Override public void searchDeckMatchingTriggeringBrokenCardType(String categoryFilter,
					String destination, int count) {
				CardData broken = mw.triggeringBrokenCard;
				if (broken == null) {
					logEntry("No card was placed in the Break Zone by this trigger");
					markEffectFizzled();
					return;
				}
				// Only the type travels, so the card is not looked up in the Break Zone — the same
				// reasoning the name sibling above states for itself.
				String typeLabel = broken.isForward() ? "Forward"
						: broken.isBackup()  ? "Backup"
						: broken.isMonster() ? "Monster" : null;
				if (typeLabel == null) {
					// A Summon is not a Character, so there is no Character of "the same card type"
					// for this sentence to fetch. Declined rather than widened to every type.
					logEntry(broken.name() + " is not a Character — no card type to match");
					markEffectFizzled();
					return;
				}
				logEntry("Searching for a Category " + categoryFilter + " " + typeLabel
						+ " (the same card type as " + broken.name() + ")");
				searchDeckForCard(broken.isForward(), broken.isBackup(), broken.isMonster(), false,
						-1, null, null, null, categoryFilter, null, null, null,
						destination, count, false, null);
			}


			@Override public void addTargetToHand(ForwardTarget t) {
				List<CardData> bz = t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				if (t.idx() >= bz.size()) return;
				CardData card = bz.remove(t.idx());
				// "Add it to your hand" — the hand belongs to whoever is resolving the effect, which
				// is the target's own side for a salvage but the other side when the effect reaches
				// into the opponent's Break Zone.
				(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(card);
				logEntry((isP1 ? "" : "[P2] ") + card.name()
						+ (t.isP1() == isP1 ? " returned from Break Zone to hand"
						                    : " taken from opponent's Break Zone to hand"));
				if (t.isP1()) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
				if (!announcedBreakZoneToHand) mw.notifyCardsAddedToHandFromBreakZone(isP1);
				announcedBreakZoneToHand = true;
				mw.noteAddedToHand(card, isP1, true);
			}

			@Override public void putBreakZoneTargetOnTopOfDeck(ForwardTarget t) {
				List<CardData> bz = t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				if (t.idx() < 0 || t.idx() >= bz.size()) return;
				CardData card = bz.remove(t.idx());
				(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).addFirst(card);
				mw.noteKnownInDeck(card);
				logEntry((isP1 ? "" : "[P2] ") + card.name() + " → Break Zone to top of deck");
				if (t.isP1()) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}

			@Override public void putBreakZoneTargetOnBottomOfDeck(ForwardTarget t) {
				List<CardData> bz = t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				if (t.idx() < 0 || t.idx() >= bz.size()) return;
				CardData card = bz.remove(t.idx());
				(t.isP1() ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).addLast(card);
				mw.noteKnownInDeck(card);
				logEntry((t.isP1() ? "" : "[P2] ") + card.name() + " → Break Zone to bottom of deck");
				if (t.isP1()) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				if (t.isP1()) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}

			@Override public CardData p1BreakZoneCard(int idx) {
				List<CardData> bz = mw.gameState.getP1BreakZone();
				return (idx >= 0 && idx < bz.size()) ? bz.get(idx) : null;
			}

			@Override public CardData p2BreakZoneCard(int idx) {
				List<CardData> bz = mw.gameState.getP2BreakZone();
				return (idx >= 0 && idx < bz.size()) ? bz.get(idx) : null;
			}


	// =========================================================================================
	// Power and trait changes on a target
	// =========================================================================================
			/**
			 * Whether a raise to the power of {@code card}, a Forward or a Character acting as one on
			 * {@code targetIsP1}'s side, is stopped — 25-086R Abzu, 8-128R Meltigemini — and logs it
			 * when it is. Only the raise: what else the same effect grants still lands (rule 2.3).
			 */
			private boolean forwardRaiseSuppressed(boolean targetIsP1, CardData card) {
				if (!mw.oppForwardPowerBoostSuppressedFor(targetIsP1) && !mw.oppForwardSelfBoostSuppressedFor(targetIsP1))
					return false;
				logEntry((targetIsP1 ? "" : "[P2] ") + card.name() + " — power boost suppressed (opponent's field ability)");
				return true;
			}

			@Override public void boostTarget(ForwardTarget t, int amount,
					EnumSet<CardData.Trait> traits) {
				boolean isP1    = t.isP1();
				boolean monster = t.zone() == ForwardTarget.CardZone.MONSTER;
				int     idx     = t.idx();

				// Backups are only valid Forward-targets while they are acting as a Forward.
				if (t.zone() == ForwardTarget.CardZone.BACKUP) {
					boolean asFwd = isP1 ? mw.isP1BackupTemporarilyForward(idx) : mw.isP2BackupTemporarilyForward(idx);
					CardData[] bcards = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
					if (!asFwd || idx < 0 || idx >= bcards.length || bcards[idx] == null) return;
					CardData bcard = bcards[idx];
					// Acting as a Forward, it is one that 25-086R Abzu keeps from being raised.
					if (amount > 0 && forwardRaiseSuppressed(isP1, bcard)) amount = 0;
					(isP1 ? mw.p1BackupForwardBoost : mw.p2BackupForwardBoost).merge(bcard, amount, Integer::sum);
					EnumSet<CardData.Trait> bGranted = EnumSet.noneOf(CardData.Trait.class);
					if (!traits.isEmpty()) {
						(isP1 ? mw.p1BackupTempTraits : mw.p2BackupTempTraits)
								.computeIfAbsent(bcard, k -> EnumSet.noneOf(CardData.Trait.class))
								.addAll(traits);
						bGranted.addAll(traits);
					}
					StringBuilder bsb = new StringBuilder();
					if (!bGranted.isEmpty())
						bsb.append(bGranted.stream().map(CardData.Trait::displayName)
								.collect(Collectors.joining(" and ")));
					if (amount != 0) {
						if (bsb.length() > 0) bsb.append(" and ");
						bsb.append("+").append(amount).append(" power");
					}
					if (bsb.length() > 0) logEntry((isP1 ? "" : "[P2] ") + bcard.name() + " gains " + bsb + " until end of turn");
					if (isP1) mw.refreshP1BackupSlot(idx); else mw.refreshP2BackupSlot(idx);
					return;
				}

				List<CardData> cards = monster ? (isP1 ? mw.p1MonsterCards : mw.p2MonsterCards)
				                               : (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
				if (idx < 0 || idx >= cards.size()) return;
				CardData card = cards.get(idx);

				// A Monster only keeps granted traits while it is actually acting as a Forward.
				EnumSet<CardData.Trait> grantedTraits = EnumSet.noneOf(CardData.Trait.class);
				if (monster) {
					boolean asForward = isP1 ? mw.isP1MonsterTemporarilyForward(idx)
					                         : mw.isP2MonsterTemporarilyForward(idx);
					// A Monster acting as a Forward is a Forward to 25-086R Abzu, as its field-grant
					// half already reads it (MainWindow.computeConditionalBoostForTarget).
					if (amount > 0 && asForward && forwardRaiseSuppressed(isP1, card)) amount = 0;
					(isP1 ? mw.p1MonsterPowerBoost : mw.p2MonsterPowerBoost).merge(card, amount, Integer::sum);
					if (asForward && !traits.isEmpty()) {
						(isP1 ? mw.p1MonsterTempTraits : mw.p2MonsterTempTraits)
								.computeIfAbsent(card, k -> EnumSet.noneOf(CardData.Trait.class))
								.addAll(traits);
						grantedTraits.addAll(traits);
					}
				} else {
					List<Integer> boost = isP1 ? mw.p1ForwardPowerBoost : mw.p2ForwardPowerBoost;
					int effectiveAmount = amount;
					if (amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(isP1) || mw.oppForwardSelfBoostSuppressedFor(isP1))) {
						logEntry((isP1 ? "" : "[P2] ") + card.name() + " — power boost suppressed (opponent's field ability)");
						effectiveAmount = 0;
					}
					// NOTE: local isP1 is the TARGET's side (shadows the acting player); isP1() is the actor.
					if (amount < 0 && isP1 != isP1()
							&& (isP1 ? mw.effectiveP1HasTrait(idx, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP)
							         : mw.effectiveP2HasTrait(idx, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP))) {
						logEntry((isP1 ? "" : "[P2] ") + card.name() + " — power cannot be decreased by opponent's effects");
						effectiveAmount = 0;
					}
					boost.set(idx, boost.get(idx) + effectiveAmount);
					(isP1 ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits).get(idx).addAll(traits);
					grantedTraits.addAll(traits);
				}

				StringBuilder sb = new StringBuilder();
				if (!grantedTraits.isEmpty()) {
					sb.append(grantedTraits.stream().map(CardData.Trait::displayName)
							.collect(Collectors.joining(" and ")));
				}
				if (amount != 0) {
					if (sb.length() > 0) sb.append(" and ");
					sb.append("+").append(amount).append(" power");
				}

				if (sb.length() > 0) logEntry((isP1 ? "" : "[P2] ") + card.name() + " gains " + sb + " until end of turn");
				if (monster) { if (isP1) mw.refreshP1MonsterSlot(idx); else mw.refreshP2MonsterSlot(idx); }
				else         { if (isP1) mw.refreshP1ForwardSlot(idx); else mw.refreshP2ForwardSlot(idx); }
			}

			@Override public void removeTraitsUntilEotFromTarget(ForwardTarget t,
					EnumSet<CardData.Trait> traits) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) return;
				List<EnumSet<CardData.Trait>> removedList =
						t.isP1() ? mw.p1ForwardRemovedTraits : mw.p2ForwardRemovedTraits;
				if (t.idx() >= removedList.size()) return;
				removedList.get(t.idx()).addAll(traits);
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c != null) logEntry((t.isP1() ? "" : "[P2] ") + c.name() + " loses "
						+ traits.stream().map(tr -> tr.name().toLowerCase().replace('_', ' '))
						        .collect(Collectors.joining(", "))
						+ " until end of turn");
				if (t.isP1()) mw.refreshP1ForwardSlot(t.idx());
				else           mw.refreshP2ForwardSlot(t.idx());
			}

			@Override public boolean effectiveTargetHasTrait(ForwardTarget t, CardData.Trait trait) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) return false;
				return t.isP1() ? mw.effectiveP1HasTrait(t.idx(), trait)
				                : mw.effectiveP2HasTrait(t.idx(), trait);
			}


	// =========================================================================================
	// Source-card power, traits and permanent grants
	// =========================================================================================
			// Was a row search matching on name(), which granted to the wrong copy when two of the
			// same card were on the field and missed a source attacking from another row entirely.
			// The set is keyed by instance, so the source can just be written in.
			@Override public void setSourceForwardCannotBeBlocked(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				(isP1 ? mw.p1CannotBeBlocked : mw.p2CannotBeBlocked).add(source);
			}

			@Override public void boostSourceForward(CardData source, int amount,
					EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<Integer> powerBoost = isP1 ? mw.p1ForwardPowerBoost : mw.p2ForwardPowerBoost;
				List<EnumSet<CardData.Trait>> tempTraits = isP1 ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) == Priming.acting(source)) {
						// Only the increase is stopped (rule 2.3: the part that cannot be carried out is
						// ignored). 9-014L Nael's "+2000 power and Haste" still gains Haste under 25-086R
						// Abzu.
						if (amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(isP1) || mw.oppForwardSelfBoostSuppressedFor(isP1))) {
							logEntry(source.name() + " — power boost suppressed (opponent's field ability)");
							if (traits.isEmpty()) return;
							tempTraits.get(i).addAll(traits);
							logEntry(source.name() + " gains " + ActionResolver.traitNamesOnly(traits) + " until end of turn");
						} else {
							powerBoost.set(i, powerBoost.get(i) + amount);
							tempTraits.get(i).addAll(traits);
							logEntry(source.name() + " gains +" + amount + " power until end of turn");
						}
						if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
						return;
					}
				}
			}

			@Override public void boostSourceForwardPermanently(CardData source, int amount,
					EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					CardData card = fwds.get(i);
					if (card != source) continue;
					// Only the increase is stopped (rule 2.3); a trait granted beside it still lands.
					if (amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(isP1) || mw.oppForwardSelfBoostSuppressedFor(isP1))) {
						logEntry(source.name() + " — power boost suppressed (opponent's field ability)");
						if (traits.isEmpty()) return;
						amount = 0;
					}
					if (amount > 0) mw.permanentPowerBoost.merge(card, amount, Integer::sum);
					if (!traits.isEmpty())
						mw.permanentTraits.computeIfAbsent(card, k -> EnumSet.noneOf(CardData.Trait.class)).addAll(traits);
					logEntry(source.name() + " gains "
							+ (amount > 0 ? "+" + amount + " power" : "")
							+ (amount > 0 && !traits.isEmpty() ? " and " : "")
							+ (traits.isEmpty() ? "" : traits.toString())
							+ " (does not end at end of turn)");
					if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
					return;
				}
			}

			@Override public void doubleSourceForwardPower(CardData source,
					EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<Integer> powerBoost = isP1 ? mw.p1ForwardPowerBoost : mw.p2ForwardPowerBoost;
				List<EnumSet<CardData.Trait>> tempTraits = isP1 ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) == Priming.acting(source)) {
						if (mw.oppForwardPowerBoostSuppressedFor(isP1) || mw.oppForwardSelfBoostSuppressedFor(isP1)) {
							logEntry(source.name() + " — power doubling suppressed (opponent's field ability)");
							return;
						}
						int current = isP1 ? mw.effectiveP1ForwardPower(i) : mw.effectiveP2ForwardPower(i);
						powerBoost.set(i, powerBoost.get(i) + current);
						tempTraits.get(i).addAll(traits);
						logEntry(source.name() + " — power doubled to " + (current * 2) + " until end of turn");
						if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
						return;
					}
				}
			}

			@Override public void setSourceForwardBasePower(CardData source, int power,
					EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<EnumSet<CardData.Trait>> tempTraits = isP1 ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits;
				for (int i = 0; i < fwds.size(); i++) {
					CardData card = fwds.get(i);
					if (card != source) continue;
					applyBasePowerOverride(card, power);
					tempTraits.get(i).addAll(traits);
					String traitList = ActionResolver.traitNamesOnly(traits);
					logEntry(source.name() + " — base power becomes " + power
							+ (traitList.isEmpty() ? "" : ", gains " + traitList)
							+ " until end of turn");
					if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
					mw.enforceForwardBreakRuleProcess();
					return;
				}
			}

			@Override public void setSourceForwardBasePowerPermanently(CardData source, int power,
					EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					CardData card = fwds.get(i);
					if (card != source) continue;
					// Same map as the end-of-turn override, minus the end-of-turn removal hook —
					// that hook is the only thing that makes the other one temporary.
					mw.basePowerOverrides.put(card, power);
					if (!traits.isEmpty())
						mw.permanentTraits.computeIfAbsent(card, k -> EnumSet.noneOf(CardData.Trait.class)).addAll(traits);
					String traitList = ActionResolver.traitNamesOnly(traits);
					logEntry(source.name() + " — base power becomes " + power
							+ (traitList.isEmpty() ? "" : ", gains " + traitList)
							+ " (does not end at end of turn)");
					if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
					mw.enforceForwardBreakRuleProcess();
					return;
				}
			}

			@Override public void grantSelfFieldAbilityPermanently(CardData source, String abilityText) {
				if (isMovedOwnCard(source)) return;
				mw.permanentFieldAbilities.computeIfAbsent(source, k -> new ArrayList<>())
						.add(new FieldAbility(abilityText, 0));
				logEntry(source.name() + " gains \"" + abilityText + "\" (does not end at end of turn)");
			}

			@Override public void shieldSelfCannotBeChosenPermanently(CardData source, boolean bySummons,
					boolean byAbilities) {
				if (isMovedOwnCard(source)) return;
				if (bySummons)   mw.permanentCannotBeChosenBySummons.add(source);
				if (byAbilities) mw.permanentCannotBeChosenByAbilities.add(source);
				logEntry(source.name() + " cannot be chosen by your opponent's "
						+ (bySummons && byAbilities ? "Summons or abilities"
								: bySummons ? "Summons" : "abilities")
						+ " (does not end at end of turn)");
			}

			@Override public void shieldSelfCannotBeChosenByCheapCharacterAbilitiesPermanently(CardData source,
					int maxCost) {
				if (isMovedOwnCard(source)) return;
				mw.permanentCannotBeChosenByCheapCharacterAbilities.merge(source, maxCost, Math::max);
				logEntry(source.name() + " cannot be chosen by your opponent's abilities of Characters of cost "
						+ maxCost + " or less (does not end at end of turn)");
			}

			@Override public void grantSelfMustAttackOncePerTurnPermanently(CardData source) {
				if (isMovedOwnCard(source)) return;
				mw.permanentMustAttackOncePerTurn.add(source);
				logEntry(source.name() + " must attack once per turn if possible"
						+ " (does not end at end of turn)");
			}

			/**
			 * Written into the same set the permanent grant uses, with an end-of-turn hook to take
			 * it out again — the arrangement {@code basePowerOverrides} already uses to hold both
			 * durations of one effect, and what keeps the compulsion's single reader
			 * ({@code MainWindow.p1ForwardCompelledToAttackIdx}) from needing a second set.
			 *
			 * <p>A card already carrying the standing compulsion is left alone: adding it again
			 * would be a no-op on a set, but the removal hook would then strip a grant that was
			 * never meant to lapse.
			 */
			@Override public void grantMustAttackOncePerTurnUntilEndOfTurn(ForwardTarget target) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(target);
				if (card == null) return;
				if (!mw.permanentMustAttackOncePerTurn.add(card)) return;
				mw.endOfTurnEffects.add(ctx -> mw.permanentMustAttackOncePerTurn.remove(card));
				logEntry(card.name() + " must attack once per turn if possible (until end of turn)");
			}

			/**
			 * Records a base-power override for {@code card} and queues its removal at the end of
			 * the turn.  Boosts and reductions are deliberately left alone — they layer on top of
			 * the new base rather than being replaced by it.
			 */
			private void applyBasePowerOverride(CardData card, int power) {
				mw.basePowerOverrides.put(card, power);
				mw.endOfTurnEffects.add(ctx -> {
					mw.basePowerOverrides.remove(card);
					refreshSlotFor(card);
				});
			}

			@Override public void addPendingMainPhase1Effect(Consumer<GameContext> effect) {
				mw.pendingMainPhase1Effects.add(new MainWindow.PendingMainPhase1(isP1, false, followingOwnCard(effect), mw.currentAbilitySource));
			}

			@Override public void addPendingNextMainPhase1Effect(Consumer<GameContext> effect) {
				mw.pendingMainPhase1Effects.add(new MainWindow.PendingMainPhase1(isP1, true, followingOwnCard(effect), mw.currentAbilitySource));
			}

			@Override public void setTargetBasePower(ForwardTarget t, int power) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) return;
				List<CardData> fwds = t.isP1() ? mw.p1ForwardCards : mw.p2ForwardCards;
				int idx = t.idx();
				if (idx < 0 || idx >= fwds.size()) return;
				CardData card = fwds.get(idx);
				applyBasePowerOverride(card, power);
				logEntry((t.isP1() ? "" : "[P2] ") + card.name()
						+ " — base power becomes " + power + " until end of turn");
				if (t.isP1()) mw.refreshP1ForwardSlot(idx); else mw.refreshP2ForwardSlot(idx);
				mw.enforceForwardBreakRuleProcess();
			}


	// =========================================================================================
	// Counters
	// =========================================================================================
			@Override public void placeCounters(CardData card, String counterName, int count) {
				// A Warp Counter lives on the removed card's entry in the Warp zone, where it ticks down.
				if ("Warp".equalsIgnoreCase(counterName)) {
					if (!mw.gameState.placeWarpCounters(card, count)) {
						logEntry(card.name() + " is not removed from the game — no Warp Counter placed");
						return;
					}
					logEntry(card.name() + " — placed " + count + " Warp Counter(s)");
					mw.refreshP1WarpZoneUI();
					mw.refreshP2WarpZoneUI();
					return;
				}
				mw.gameState.placeCounters(card, counterName, count, isP1);
				Map<String, Integer> all = mw.gameState.getCountersMap(card);
				logEntry(card.name() + " — placed " + count + " " + counterName
						+ " Counter(s)  [now: " + all + "]");
				refreshSlotFor(card);
				// After the pile has grown, so an ability counting it sees the counter that fired it.
				mw.autoAbilityTriggers.fireCounterPlacedWatchers(card, counterName);
				// Counters can cost a Forward power (17-045R Gargas's Poison Counters).
				mw.enforceForwardBreakRuleProcess();
			}

			@Override public int getCounters(CardData card, String counterName) {
				return mw.gameState.getCounters(card, counterName);
			}

			@Override public int lastKnownCounters(CardData card, String counterName) {
				if (card == null) return 0;
				// On the field, the live pile is the answer and the snapshot is a previous stay's.
				// Off it, the live pile has been swept and the snapshot is all there is.
				return mw.fieldSideOf(card) != null
						? mw.gameState.getCounters(card, counterName)
						: mw.gameState.getCountersWhenLeftField(card, counterName);
			}

			@Override public void placeCountersOnOwnJobCards(String counterName, int count, String jobFilter) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					if (!mw.meetsJobFilterEffective(fwds.get(i), jobFilter)) continue;
					mw.gameState.placeCounters(fwds.get(i), counterName, count, isP1);
					if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
					logEntry((isP1 ? "" : "[P2] ") + fwds.get(i).name() + " — " + count + " "
							+ counterName + " Counter(s) placed");
				}
				CardData[] bkps = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; i < bkps.length; i++) {
					if (bkps[i] == null || !mw.meetsJobFilterEffective(bkps[i], jobFilter)) continue;
					mw.gameState.placeCounters(bkps[i], counterName, count, isP1);
					if (isP1) mw.refreshP1BackupSlot(i); else mw.refreshP2BackupSlot(i);
					logEntry((isP1 ? "" : "[P2] ") + bkps[i].name() + " — " + count + " "
							+ counterName + " Counter(s) placed");
				}
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				for (int i = 0; i < mons.size(); i++) {
					if (!mw.meetsJobFilterEffective(mons.get(i), jobFilter)) continue;
					mw.gameState.placeCounters(mons.get(i), counterName, count, isP1);
					if (isP1) mw.refreshP1MonsterSlot(i); else mw.refreshP2MonsterSlot(i);
					logEntry((isP1 ? "" : "[P2] ") + mons.get(i).name() + " — " + count + " "
							+ counterName + " Counter(s) placed");
				}
			}

			@Override public void placeCountersOnAllForwards(String counterName, int count,
					boolean opponentOnly, boolean selfOnly) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				int touched = 0;
				if (touchP1) {
					for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
						mw.gameState.placeCounters(mw.p1ForwardCards.get(i), counterName, count, isP1);
						mw.refreshP1ForwardSlot(i);
						touched++;
					}
				}
				if (touchP2) {
					for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
						mw.gameState.placeCounters(mw.p2ForwardCards.get(i), counterName, count, isP1);
						mw.refreshP2ForwardSlot(i);
						touched++;
					}
				}
				logEntry("Placed " + count + " " + counterName + " Counter(s) on " + touched + " Forward(s)");
				mw.enforceForwardBreakRuleProcess();
			}

			@Override public void grantEotActionAbility(ForwardTarget target, String abilityText) {
				if (target.zone() != ForwardTarget.CardZone.FORWARD) return;
				List<ActionAbility> parsed = CardData.parseActionAbilities(abilityText);
				if (parsed.isEmpty()) return;
				List<CardData> fwds = target.isP1() ? mw.p1ForwardCards : mw.p2ForwardCards;
				if (target.idx() < 0 || target.idx() >= fwds.size()) return;
				CardData fwd = fwds.get(target.idx());
				if (fwd == null) return;
				// Keyed by card identity (not index) so it survives Forward-list compaction; the
				// end-of-turn reset (clearBackupForwardState) wipes the whole temp-grant map.
				Map<CardData, List<ActionAbility>> map = target.isP1()
						? mw.p1TempGrantedAbilities : mw.p2TempGrantedAbilities;
				map.computeIfAbsent(fwd, k -> new ArrayList<>()).add(parsed.get(0));
				logEntry(fwd.name() + " gains until end of turn: " + parsed.get(0).effectText());
			}

			@Override public void removeCounters(CardData card, String counterName, int count) {
				int removed = mw.gameState.removeCounters(card, counterName, count);
				Map<String, Integer> all = mw.gameState.getCountersMap(card);
				logEntry(card.name() + " — removed " + removed + " " + counterName
						+ " Counter(s)  [now: " + all + "]");
				refreshSlotFor(card);
			}

			/** Refreshes whichever field slot currently holds {@code card}, if any. */
			private void refreshSlotFor(CardData card) {
				for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
					if (mw.p1ForwardCards.get(i) == Priming.acting(card)) { mw.refreshP1ForwardSlot(i); return; }
				}
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
					if (mw.p2ForwardCards.get(i) == Priming.acting(card)) { mw.refreshP2ForwardSlot(i); return; }
				}
				for (int i = 0; i < mw.p1BackupCards.length; i++) {
					if (mw.p1BackupCards[i] == card) { mw.refreshP1BackupSlot(i); return; }
				}
				for (int i = 0; i < mw.p2BackupCards.length; i++) {
					if (mw.p2BackupCards[i] == card) { mw.refreshP2BackupSlot(i); return; }
				}
				for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
					if (mw.p1MonsterCards.get(i) == card) { mw.refreshP1MonsterSlot(i); return; }
				}
				for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
					if (mw.p2MonsterCards.get(i) == card) { mw.refreshP2MonsterSlot(i); return; }
				}
			}

			@Override public void removeOneCounterFromTarget(ForwardTarget t) {
				CardData card = switch (t.zone()) {
					case BACKUP  -> t.isP1() ? mw.p1BackupCards[t.idx()] : mw.p2BackupCards[t.idx()];
					case MONSTER -> t.isP1() ? mw.p1MonsterCards.get(t.idx()) : mw.p2MonsterCards.get(t.idx());
					default      -> t.isP1() ? mw.p1ForwardCards.get(t.idx()) : mw.p2ForwardCards.get(t.idx());
				};
				if (card == null) { logEntry("removeOneCounter — target card not found"); return; }
				Map<String, Integer> counters = mw.gameState.getCountersMap(card);
				if (counters.isEmpty()) {
					logEntry(card.name() + " — no counters to remove (fizzle)");
					return;
				}
				String chosen;
				if (counters.size() == 1) {
					chosen = counters.keySet().iterator().next();
				} else {
					String[] types = counters.keySet().toArray(new String[0]);
					chosen = selectOption("Select a Counter to remove from " + card.name(), types);
					if (chosen == null) chosen = types[0];
				}
				mw.gameState.removeCounters(card, chosen, 1);
				logEntry(card.name() + " — removed 1 " + chosen + " Counter  [remaining: "
						+ mw.gameState.getCountersMap(card) + "]");
				int ridx = t.idx();
				switch (t.zone()) {
					case BACKUP  -> { if (t.isP1()) mw.refreshP1BackupSlot(ridx); else mw.refreshP2BackupSlot(ridx); }
					case MONSTER -> { if (t.isP1()) mw.refreshP1MonsterSlot(ridx); else mw.refreshP2MonsterSlot(ridx); }
					default      -> { if (t.isP1()) mw.refreshP1ForwardSlot(ridx); else mw.refreshP2ForwardSlot(ridx); }
				}
			}

			@Override public void duplicateOneCounterOnTarget(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) { logEntry("duplicateOneCounter — target card not found"); return; }
				Map<String, Integer> counters = mw.gameState.getCountersMap(card);
				if (counters.isEmpty()) {
					logEntry(card.name() + " — no counters to copy (fizzle)");
					return;
				}
				String chosen;
				if (counters.size() == 1) {
					chosen = counters.keySet().iterator().next();
				} else {
					String[] types = counters.keySet().toArray(new String[0]);
					chosen = selectOption("Select a Counter to duplicate on " + card.name(), types);
					if (chosen == null) chosen = types[0];
				}
				mw.gameState.placeCounters(card, chosen, 1, isP1);
				logEntry(card.name() + " — placed 1 additional " + chosen + " Counter  [now: "
						+ mw.gameState.getCountersMap(card) + "]");
				switch (t.zone()) {
					case BACKUP  -> { if (t.isP1()) mw.refreshP1BackupSlot(t.idx()); else mw.refreshP2BackupSlot(t.idx()); }
					case MONSTER -> { if (t.isP1()) mw.refreshP1MonsterSlot(t.idx()); else mw.refreshP2MonsterSlot(t.idx()); }
					default      -> { if (t.isP1()) mw.refreshP1ForwardSlot(t.idx()); else mw.refreshP2ForwardSlot(t.idx()); }
				}
			}

			@Override public void doubleOneCounterTypeOnTarget(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) { logEntry("doubleOneCounterType — target card not found"); return; }
				Map<String, Integer> counters = mw.gameState.getCountersMap(card);
				if (counters.isEmpty()) {
					logEntry(card.name() + " — no counters to double (fizzle)");
					return;
				}
				String chosen;
				if (counters.size() == 1) {
					chosen = counters.keySet().iterator().next();
				} else {
					String[] types = counters.keySet().toArray(new String[0]);
					chosen = selectOption("Select a Counter to double on " + card.name(), types);
					if (chosen == null) chosen = types[0];
				}
				// Doubling is adding the pile to itself, which is what "double all Counters of the
				// same type" asks for — three become six, not four. Read from the map rather than
				// assumed to be 1 for exactly that reason.
				int have = counters.getOrDefault(chosen, 0);
				if (have <= 0) { logEntry(card.name() + " — no " + chosen + " Counters to double (fizzle)"); return; }
				mw.gameState.placeCounters(card, chosen, have, isP1);
				logEntry(card.name() + " — doubled " + chosen + " Counters (" + have + " → " + (have * 2)
						+ ")  [now: " + mw.gameState.getCountersMap(card) + "]");
				switch (t.zone()) {
					case BACKUP  -> { if (t.isP1()) mw.refreshP1BackupSlot(t.idx()); else mw.refreshP2BackupSlot(t.idx()); }
					case MONSTER -> { if (t.isP1()) mw.refreshP1MonsterSlot(t.idx()); else mw.refreshP2MonsterSlot(t.idx()); }
					default      -> { if (t.isP1()) mw.refreshP1ForwardSlot(t.idx()); else mw.refreshP2ForwardSlot(t.idx()); }
				}
			}


	// =========================================================================================
	// Look at / reveal the top of the deck
	// =========================================================================================
			@Override public CardData lastLookPutIntoBreakZone() {
				return mw.lookDialogs().lastPutIntoBreakZone();
			}

			@Override public void lookAtTopDeck(LookConfig config) {
				// A private look adds a card nobody else saw; only a reveal makes it known.
				if (!config.reveal() || config.opponentDeck()) {
					lastLookAddedToHand = mw.lookDialogs().show(config, isP1, mw.isP2Cpu());
					return;
				}
				List<CardData> top = new ArrayList<>();
				for (CardData c : isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()) {
					if (top.size() >= config.count()) break;
					top.add(c);
				}
				revealedIntoHand(top, () -> lastLookAddedToHand = mw.lookDialogs().show(config, isP1, mw.isP2Cpu()));
			}

			@Override public void revealTopAddToHandIfType(String cardType) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) { logEntry("Reveal top card: deck is empty."); return; }
				CardData top = deck.peekFirst();
				if (!CardFilters.matchesDiscardType(top, cardType)) {
					// The miss is a player decision, and lookAtTopDeck logs the reveal itself —
					// so no reveal line here, or the card would be announced twice.
					lookAtTopDeck(new LookConfig(1, LookConfig.LookAction.TOP_OR_BOTTOM_ORDERED,
							null, null, true));
					return;
				}
				deck.pollFirst();
				if (isP1) { mw.gameState.getP1Hand().add(top); mw.refreshP1HandLabel();      mw.refreshP1DeckLabel(); }
				else      { mw.gameState.getP2Hand().add(top); mw.refreshP2HandCountLabel(); mw.refreshP2DeckLabel(); }
				mw.noteShownInHand(isP1, List.of(top));
				logEntry("Reveal top card: " + top.name() + " — a " + cardType + " → hand");
			}

			@Override public CardData cardAddedToHandByLook() {
				return lastLookAddedToHand;
			}

			@Override public void triggerExBurstOfCardAddedToHand() {
				CardData added = lastLookAddedToHand;
				if (added == null) {
					logEntry("[EX Burst] No card was added to hand");
					return;
				}
				if (!added.exBurst() || added.exBurstEffect().isEmpty()) {
					logEntry("[EX Burst] " + added.name() + " has no EX Burst to trigger");
					return;
				}
				// The card stays in hand — only its EX Burst effect goes on the stack, as with
				// Akstar's Damage Zone version. The AI always takes a free EX Burst, which is what
				// it did when this was a P2-only branch.
				if (!askYesNo(isP1, ChoiceKind.EX_BURST,
						"Trigger " + added.name() + "'s EX Burst effect?", "EX Burst",
						"Waiting for your opponent to decide on an EX Burst...", () -> true)) {
					logEntry("[EX Burst] " + added.name() + " — declined");
					return;
				}
				logEntry("[EX Burst] " + added.name() + " — placed on stack");
				mw.gameState.pushStack(new StackEntry(added, isP1, true));
				if (isP1) mw.showStackWindow(); else mw.showStackWindowIfNeeded();
			}

			@Override public void lookAtTopDeckCastFreeRestBottom(int count, int maxCost,
					String excludeElement, boolean summonsOnly, boolean orderRest) {
				castFreeFromTopOfDeck(count, maxCost, excludeElement, summonsOnly, orderRest, false, false);
			}

			@Override public void revealTopDeckCastUpToOneSummonFreeRestToBreakZone(int count) {
				castFreeFromTopOfDeck(count, -1, null, true, false, true, true);
			}

			/**
			 * The shared body of the free cast from the top of the deck. {@code optional} lets the
			 * player skip the cast ("cast up to 1"); {@code restToBreakZone} sends what is left to the
			 * Break Zone instead of the bottom of the deck, in which case {@code orderRest} is moot.
			 */
			private void castFreeFromTopOfDeck(int count, int maxCost, String excludeElement,
					boolean summonsOnly, boolean orderRest, boolean optional, boolean restToBreakZone) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(count, deck.size());
				if (n == 0) { logEntry("Look at top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Look at top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));

				// What the printing says may be cast, in the words it says it, so the chooser title
				// and the "nothing eligible" log both read as the card does.
				String what = (summonsOnly ? "Summon" : "card")
						+ (maxCost >= 0 ? " (cost " + maxCost + " or less)" : "")
						+ (excludeElement != null
								? " (not " + excludeElement.replace("|", "/") + ")" : "");
				List<CardData> eligible = peeked.stream()
						.filter(c -> !summonsOnly || c.isSummon())
						.filter(c -> maxCost < 0 || c.cost() <= maxCost)
						// An excluded Element disqualifies a multi-element card that merely contains
						// it: "other than Light and Dark" is about what the card is, and a
						// Light/Fire Summon is a Light one.
						.filter(c -> excludeElement == null
								|| !CardFilters.meetsElementFilter(c, excludeElement))
						// Free of its cost, not of what else a cast needs (Leo 16-126R casts any card).
						.filter(c -> mw.castRestrictionMet(c, isP1) && mw.fieldHasRoomFor(c, isP1))
						.collect(Collectors.toList());

				CardData picked = null;
				if (eligible.isEmpty()) {
					logEntry("No eligible " + what + " among top " + n + " card(s)");
				} else {
					// The peeked cards come off the same seeded deck on both clients, in the same order.
					String title = "Cast 1 " + what + " from top " + n + " for free";
					int listIdx = mw.decideOption(isP1, eligible.size(),
							"Waiting for your opponent to choose a card to cast...",
							() -> mw.showCardImageChooser(eligible, title, optional),
							() -> {
								int best = 0;
								for (int j = 1; j < eligible.size(); j++)
									if (eligible.get(j).cost() > eligible.get(best).cost()) best = j;
								logEntry("[AI] chose " + eligible.get(best).name());
								return best;
							});
					if (listIdx >= 0) picked = eligible.get(listIdx);
				}

				for (int i = 0; i < n; i++) deck.pollFirst();

				if (picked != null) {
					if (picked.isSummon()) mw.turn(isP1).summonCastThisTurn = true;
					mw.noteCardCast(picked, isP1);
					logEntry((isP1 ? "" : "[P2] ") + "Cast \"" + picked.name() + "\" from top of deck for free");
					if (picked.isSummon()) {
						mw.noteDoublecastSummonCast(isP1, picked);
						mw.lastCardWasCast = true;
						mw.showFreeSummonOnStack(picked, isP1);
						mw.lastCardWasCast = false;
					} else {
						mw.borrowedCastArriving = true;
						try {
							revealPlacement().accept(picked);
						} finally {
							mw.borrowedCastArriving = false;
						}
					}
				}

				List<CardData> rest = new ArrayList<>(peeked);
				if (picked != null) rest.remove(picked);
				if (restToBreakZone) {
					for (CardData c : rest) {
						mw.addToBreakZoneFromDeck(c);
						logEntry(c.name() + " → Break Zone");
					}
					if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				} else if (orderRest && !rest.isEmpty()) {
					// "in any order" is the player's choice, not a shuffle. The reveal dialog
					// already does exactly this arrangement with nothing to take, so it is reused
					// with a take allowance of 0 rather than given a dialog of its own. It takes the
					// cards it arranges off the top of the deck, so they go back there first.
					for (int i = rest.size() - 1; i >= 0; i--) deck.addFirst(rest.get(i));
					mw.lookDialogs().revealAddUpToMatchingRestBottom(rest, deck, isP1, 0,
							null, null, null, null, -1, null, null);
				} else {
					java.util.Collections.shuffle(rest, mw.deckRandom(isP1));
					for (CardData c : rest) {
						deck.addLast(c);
						logEntry(c.name() + " → bottom of deck");
					}
				}
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}


	// =========================================================================================
	// Cost reductions and last-action readbacks
	// =========================================================================================
			@Override public void reduceTarget(ForwardTarget t, int amount,
					EnumSet<CardData.Trait> traits) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) {
					reduceActingForward(t, amount);
					return;
				}
				// "The power of this Forward cannot be decreased by your opponent's Summons or
				// abilities." (23-039R Asura) — the power half is refused; lost traits still apply.
				if (amount > 0 && t.isP1() != isP1
						&& (t.isP1() ? t.idx() < mw.p1ForwardCards.size()
								&& mw.effectiveP1HasTrait(t.idx(), CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP)
							: t.idx() < mw.p2ForwardCards.size()
								&& mw.effectiveP2HasTrait(t.idx(), CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP))) {
					logEntry((t.isP1() ? "" : "[P2] ")
							+ (t.isP1() ? mw.p1ForwardCards : mw.p2ForwardCards).get(t.idx()).name()
							+ " — power cannot be decreased by opponent's effects");
					if (traits.isEmpty()) return;
					amount = 0;
				}
				if (t.isP1()) {
					int idx = t.idx();
					if (idx >= mw.p1ForwardCards.size()) return;
					mw.p1ForwardPowerReduction.set(idx, mw.p1ForwardPowerReduction.get(idx) + amount);
					mw.p1ForwardRemovedTraits.get(idx).addAll(traits);
					logEntry(p1Forward(idx).name() + " loses " + amount + " power"
							+ (!traits.isEmpty() ? (amount > 0 ? " and " : "") + traits : "") + " until end of turn");
					mw.refreshP1ForwardSlot(idx);
				} else {
					int idx = t.idx();
					if (idx >= mw.p2ForwardCards.size()) return;
					mw.p2ForwardPowerReduction.set(idx, mw.p2ForwardPowerReduction.get(idx) + amount);
					mw.p2ForwardRemovedTraits.get(idx).addAll(traits);
					logEntry("[P2] " + mw.p2ForwardCards.get(idx).name() + " loses "
							+ (amount > 0 ? amount + " power" : "")
							+ (!traits.isEmpty() ? (amount > 0 ? " and " : "") + traits : "") + " until end of turn");
					mw.refreshP2ForwardSlot(idx);
				}
				// Covers both the 0-power rule process and a Forward whose existing damage is now lethal.
				mw.enforceForwardBreakRuleProcess();
			}

			/**
			 * {@link #reduceTarget} for a Monster or Backup acting as a Forward, whose power this turn
			 * is kept by card rather than by Forward slot. One that is not acting as a Forward has no
			 * power to lose. There is no store for a trait taken from one, so only power is.
			 */
			private void reduceActingForward(ForwardTarget t, int amount) {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				if (c == null || amount <= 0 || !mw.actsAsForward(c, t.isP1())) return;
				String tag = t.isP1() ? "" : "[P2] ";
				if (t.isP1() != isP1 && mw.oppCannotLowerPowerOf(c, t.isP1(), true)) {
					logEntry(tag + c.name() + " — power cannot be decreased by opponent's effects");
					return;
				}
				if (t.zone() == ForwardTarget.CardZone.MONSTER) {
					(t.isP1() ? mw.p1MonsterPowerBoost : mw.p2MonsterPowerBoost).merge(c, -amount, Integer::sum);
					if (t.isP1()) mw.refreshP1MonsterSlot(t.idx()); else mw.refreshP2MonsterSlot(t.idx());
				} else if (t.zone() == ForwardTarget.CardZone.BACKUP) {
					(t.isP1() ? mw.p1BackupForwardBoost : mw.p2BackupForwardBoost).merge(c, -amount, Integer::sum);
					if (t.isP1()) mw.refreshP1BackupSlot(t.idx()); else mw.refreshP2BackupSlot(t.idx());
				}
				logEntry(tag + c.name() + " loses " + amount + " power until end of turn");
				mw.enforceForwardBreakRuleProcess();
			}

			@Override public void reduceSourceForward(CardData source, int amount,
					EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					if (fwds.get(i) == Priming.acting(source)) {
						reduceTarget(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD), amount, traits);
						return;
					}
				}
			}

			@Override public int dullForwardCostPower() { return mw.lastDullForwardCostPower; }
			@Override public int lastDiscardedForwardPower() { return mw.lastDiscardedForwardPower; }
			@Override public int bzCostForwardPower() { return mw.lastBzCostForwardPower; }
			@Override public List<CardData> bzCostForwards() { return List.copyOf(mw.lastBzCostForwards); }
			@Override public void suppressExBurstsThisAbility() { mw.suppressExBurstsThisAbility = true; }
			@Override public void setAiPrefersOwnTargets(boolean preferOwn) { mw.aiPrefersOwnTargets = preferOwn; }
			@Override public void setAiDamageTargetHint(int damage) { aiDamageTargetHint = Math.max(0, damage); }
			@Override public void setAiPowerLossTargetHint(int powerLoss) { aiPowerLossTargetHint = Math.max(0, powerLoss); }
			@Override public void setAiCostCeiling(int ceiling) { aiCostCeiling = ceiling; }

			@Override public void setAiCostExactly(int cost) { aiCostExactly = cost; }

			@Override public void setAiPowerCeiling(int power) { aiPowerCeiling = power; }

			@Override public void setAiTotalPower(int total) { aiTotalPower = total; }
			@Override public void setAiElementsWanted(int elements) { aiElementsWanted = elements; }

			@Override public int aiMostCp() { return mw.autoAbilityTriggers.mostCpFor(isP1); }
			@Override public void setAiAlreadyRemoving(List<ForwardTarget> targets) { aiAlreadyRemoving = List.copyOf(targets); }
			@Override public void setAiMenuAim(ForwardTarget target) { aiMenuAim = target; }

			@Override public List<ForwardTarget> planAiMenuAims(List<AiMenuHit> hits) {
				if (isP1 || mw.opponent instanceof RemoteOpponent || hits.stream().allMatch(Objects::isNull)) return List.of();
				return Arrays.asList(aiPlanMenu(hits).aims());
			}

			/** The best aims for a menu's options together, and what they come to ({@link #aiMenuAimsWorth}). */
			private record MenuPlan(ForwardTarget[] aims, int[] worth) {}

			private MenuPlan aiPlanMenu(List<AiMenuHit> hits) {
				List<List<ForwardTarget>> reach = new ArrayList<>();
				for (AiMenuHit hit : hits) {
					List<ForwardTarget> pool = aiMenuReach(hit);
					Collections.shuffle(pool);   // equally good plans are taken at random
					reach.add(pool);
				}
				ForwardTarget[] best = new ForwardTarget[hits.size()];
				return new MenuPlan(best, searchAiMenuAims(hits, reach, new ForwardTarget[hits.size()], 0, best, null));
			}

			/** The opponent's cards {@code hit} may choose, less those whose damage would come back on the AI's own. */
			private List<ForwardTarget> aiMenuReach(AiMenuHit hit) {
				List<ForwardTarget> pool = new ArrayList<>();
				if (hit != null && hit.spec() != null)
					for (ForwardTarget t : eligibleCharacters(hit.spec()))
						if (t.isP1() != isP1 && (hit.damage() == 0 || mw.damageResolver.takerOf(t).isP1() != isP1)) pool.add(t);
				return pool;
			}

			/**
			 * Tries every way to aim the hits from {@code at} on, keeping the best in {@code best};
			 * returns what that one is worth ({@link #aiMenuAimsWorth}).
			 */
			private int[] searchAiMenuAims(List<AiMenuHit> hits, List<List<ForwardTarget>> reach, ForwardTarget[] aims,
					int at, ForwardTarget[] best, int[] bestWorth) {
				if (at == aims.length) {
					int[] worth = aiMenuAimsWorth(hits, aims);
					if (bestWorth != null && Arrays.compare(worth, bestWorth) <= 0) return bestWorth;
					System.arraycopy(aims, 0, best, 0, aims.length);
					return worth;
				}
				if (reach.get(at).isEmpty()) return searchAiMenuAims(hits, reach, aims, at + 1, best, bestWorth);
				for (ForwardTarget t : reach.get(at)) {
					aims[at] = t;
					bestWorth = searchAiMenuAims(hits, reach, aims, at + 1, best, bestWorth);
				}
				aims[at] = null;
				return bestWorth;
			}

			/**
			 * What {@code hits} aimed at {@code aims} come to, most important first: what they take off the
			 * opponent's field between them — twice a card's cost, or once for one returned to hand, which
			 * can be played again — the power of those cards, and how many others they leave damaged or
			 * weakened. Damage is judged on the card that takes it ({@link DamageResolver#takerOf}).
			 */
			private int[] aiMenuAimsWorth(List<AiMenuHit> hits, ForwardTarget[] aims) {
				Map<ForwardTarget, Integer> gone = new HashMap<>();
				Map<ForwardTarget, Integer> harm = new HashMap<>();
				for (int i = 0; i < aims.length; i++) {
					AiMenuHit hit = hits.get(i);
					if (hit == null) continue;
					int damage = hit.damage() > 0 ? hit.damage() + mw.aiSummonDamageBoost : 0;
					if (hit.spec() == null) {
						for (int f = 0; f < mw.playerForwardCards(!isP1).size(); f++) {
							ForwardTarget on = mw.damageResolver.takerOf(new ForwardTarget(!isP1, f, ForwardTarget.CardZone.FORWARD));
							if (on.isP1() != isP1) harm.merge(on, damage, Integer::sum);
						}
						continue;
					}
					if (aims[i] == null) continue;
					switch (hit.removal()) {
						case BREAKS  -> { if (!cannotBreak(aims[i])) gone.merge(aims[i], 2, Math::max); }
						case OTHER   -> gone.merge(aims[i], 2, Math::max);
						case TO_HAND -> gone.merge(aims[i], 1, Math::max);
						case NONE    -> { }
					}
					if (hit.powerLoss() > 0) harm.merge(aims[i], hit.powerLoss(), Integer::sum);
					if (damage > 0)          harm.merge(mw.damageResolver.takerOf(aims[i]), damage, Integer::sum);
				}
				harm.forEach((t, amount) -> {
					if (wouldBreakUnderEffectDamage(t, amount) && !cannotBreak(t)) gone.merge(t, 2, Math::max);
				});
				int value = 0, power = 0;
				for (Map.Entry<ForwardTarget, Integer> e : gone.entrySet()) {
					if (wouldBreakUnderDamage(e.getKey(), 0)) continue;   // doomed already
					value += e.getValue() * cardAtTarget(e.getKey()).cost();
					power += Math.max(0, fieldPowerAt(e.getKey()));
				}
				return new int[] { value, power, (int) harm.keySet().stream().filter(t -> !gone.containsKey(t)).count() };
			}

			private boolean cannotBreak(ForwardTarget t) {
				return mw.effectiveCardHasTrait(cardAtTarget(t), t.isP1(), CardData.Trait.CANNOT_BE_BROKEN);
			}

			/**
			 * {@code actions} in the order the AI wants them, for {@link CPUActionPicker} to take from the
			 * front. The options that harm the opponent's cards share the places they are printed in, those
			 * that together take the most off the field first ({@link #aiMenuAimsWorth}); one that would
			 * take nothing goes behind every other option. One that takes a card goes ahead of an option
			 * worth less than that ({@link ActionResolver#aiMenuOptionIsSlight}): 12-113C Leon's 3000
			 * damage, where it breaks a Forward, over his dull. An option of any other kind is not
			 * weighed against them: it keeps its place.
			 *
			 * @param printedPick what the picker takes from the printed order, which says how many of the
			 *                    harming options there is room for
			 */
			private List<String> aiRankMenu(CardData source, List<String> actions, List<String> printedPick) {
				List<AiMenuHit> hits = new ArrayList<>();
				List<Integer>   live = new ArrayList<>();
				for (int i = 0; i < actions.size(); i++) {
					AiMenuHit hit = aiMenuHitOf(actions.get(i), source);
					hits.add(hit);
					if (hit != null && mw.autoAbilityTriggers.aiCouldTakePaidOption(actions.get(i), source, isP1)
							&& (hit.spec() == null ? !mw.playerForwardCards(!isP1).isEmpty() : !aiMenuReach(hit).isEmpty()))
						live.add(i);
				}
				boolean removes = live.stream().anyMatch(i -> worthOf(hits, List.of(i))[0] > 0);
				Predicate<Integer> slight = i -> removes && !live.contains(i)
						&& ActionResolver.aiMenuOptionIsSlight(actions.get(i));
				int room = (int) positionsOf(actions, printedPick).stream().filter(i -> live.contains(i) || slight.test(i)).count();
				room = Math.min(room, live.size());
				if (room == 0) return actions;
				List<Integer> useful = List.of();
				int[] most = null;
				for (int mask = 1; mask < 1 << live.size(); mask++) {   // ascending: of equals, the one printed first
					if (Integer.bitCount(mask) != room) continue;
					List<Integer> some = new ArrayList<>();
					for (int b = 0; b < live.size(); b++) if ((mask >> b & 1) != 0) some.add(live.get(b));
					int[] worth = worthOf(hits, some);
					if (most != null && Arrays.compare(worth, most) <= 0) continue;
					most   = worth;
					useful = some;
				}
				for (int i = useful.size() - 1; i >= 0; i--) {
					List<Integer> without = new ArrayList<>(useful);
					without.remove(i);
					if (worthOf(hits, without)[0] == worthOf(hits, useful)[0]) useful = without;
				}
				List<Integer> inPlace = new ArrayList<>(useful), idle = new ArrayList<>();
				for (int i : live) {
					if (useful.contains(i)) continue;
					List<Integer> with = new ArrayList<>(useful);
					with.add(i);
					boolean adds = worthOf(hits, with)[0] > worthOf(hits, useful)[0];
					(adds || !ActionResolver.aiMenuHitIsAllItDoes(actions.get(i)) ? inPlace : idle).add(i);
				}
				List<Integer> order = new ArrayList<>();
				for (int i = 0; i < actions.size(); i++) {
					if (!live.contains(i))       order.add(i);
					else if (!inPlace.isEmpty()) order.add(inPlace.remove(0));
				}
				order.addAll(idle);
				for (Integer i : useful) {
					int at = 0;
					while (at < order.size() && !slight.test(order.get(at))) at++;
					if (at >= order.indexOf(i)) continue;
					order.remove(i);
					order.add(at, i);
				}
				return order.stream().map(actions::get).toList();
			}

			/** A harm to one chosen card that is counted, or conditioned, on the AI's own board: "it loses 2000 power for each … you control". */
			private static final Pattern HARM_BY_OWN_BOARD = Pattern.compile(
					"(?i)^Choose\\b[^.]*\\.(?=[^.]*\\b(?:loses|damage|break)\\b)[^.]*\\byou\\s+control\\b[^.]*\\.?$");

			/** {@link ActionResolver#aiMenuHit}, or, for a {@link #HARM_BY_OWN_BOARD}, what it would come to now ({@link DamageForecast}). */
			private AiMenuHit aiMenuHitOf(String option, CardData source) {
				AiMenuHit hit = ActionResolver.aiMenuHit(option, source);
				if (hit != null || !HARM_BY_OWN_BOARD.matcher(option.trim()).matches()) return hit;
				TargetSpec spec = ActionResolver.targetSpec(option, source);
				if (spec == null || spec.zone() != null || spec.selfOnly() || spec.maxCount() != 1) return null;
				DamageForecast.Hit told = aiForecast(option, spec, source);
				return told == null ? null : new AiMenuHit(spec, told.damage(), told.powerLost(), AiMenuRemoval.NONE);
			}

			/** What {@code effect}, choosing by {@code spec}, would do to the first of the opponent's cards it reaches; {@code null} where that cannot be told. */
			private DamageForecast.Hit aiForecast(String effect, TargetSpec spec, CardData source) {
				ForwardTarget foe = eligibleCharacters(spec).stream().filter(t -> t.isP1() != isP1 && t.zone() == ForwardTarget.CardZone.FORWARD).findFirst().orElse(null);
				Consumer<GameContext> parsed = foe == null ? null : ActionResolver.parse(effect, source);
				return parsed == null ? null : DamageForecast.on(foe, parsed, this, null);
			}

			@Override public void setAiCountedHarm(String effectText, CardData source) {
				if (isP1) return;
				TargetSpec spec = ActionResolver.targetSpec(effectText, source);
				DamageForecast.Hit told = spec == null || spec.zone() != null || spec.maxCount() != 1 ? null : aiForecast(effectText, spec, source);
				if (told == null || told.damage() >= DamageForecast.BROKEN) return;
				aiDamageTargetHint    = told.damage();
				aiPowerLossTargetHint = told.damage() > 0 ? 0 : told.powerLost();
			}

			@Override public int worthOfMakingBlock(ForwardTarget foe, CardData source, boolean wakesIt) {
				return isP1 || foe.isP1() == isP1 ? 0 : mw.cpuSeat().worthOfMakingBlock(foe, source, wakesIt);
			}

			/** What the options at {@code picks} come to, aimed as well as they can be. */
			private int[] worthOf(List<AiMenuHit> hits, List<Integer> picks) {
				return aiPlanMenu(picks.stream().map(hits::get).toList()).worth();
			}

			@Override public void setAiTargetStateHint(CardState preferred) { aiTargetStateHint = preferred; }

			@Override public void setAiTargetOrder(ToIntBiFunction<GameContext, ForwardTarget> rank) { aiTargetOrder = rank; }
			@Override public void setAiPickCondition(BiPredicate<GameContext, ForwardTarget> met) { aiPickCondition = met; }

			@Override public void setAiSearchesByPick(BiPredicate<CardData, CardData> finds) { aiSearchesByPick = finds; }
			@Override public void setAiPickForTheRest(BiPredicate<GameContext, CardState> harmless) { aiPickForTheRest = harmless; }
			@Override public void setAiLossAimedAt(ForwardTarget target) { aiLossAimedAt = target; }
			@Override public void setAiHelpsSecondPick(boolean helps) { aiHelpsSecondPick = helps; }
			@Override public void setAiPicksCounters(boolean onCounters) { aiPicksCounters = onCounters; }
			@Override public void setAiAlsoActsOnSource(CardData source) { aiActsOnToo = source; }
			@Override public void setAiGivesElement(String element) { aiGivesElement = element; }
			@Override public void setAiFight(Fight fight) { aiFight = fight; }
			@Override public void setAiMostPicks(OptionalInt most) { aiMostPicks = most == null ? -1 : most.orElse(-1); }

			@Override public OptionalInt aiLeastBackupsToBreak(int damageEach, String element) {
				if (isP1) return OptionalInt.empty();
				int able = eligibleCharacters(new TargetSpec(5, true, false, true, "active", element,
						-1, null, -1, null, false, true, false, null, null, null, null, false, null, false, null, false, false)).size();
				int least = 0, dearest = -1;
				for (int n = 1; n <= able; n++)
					for (int i = 0; i < mw.playerForwardCards(!isP1).size(); i++) {
						ForwardTarget t = mw.damageResolver.takerOf(new ForwardTarget(!isP1, i, ForwardTarget.CardZone.FORWARD));
						if (t.isP1() == isP1 || cannotBreak(t) || wouldBreakUnderDamage(t, 0)
								|| !wouldBreakUnderDamage(t, n * damageEach) || cardAtTarget(t).cost() <= dearest) continue;
						dearest = cardAtTarget(t).cost();
						least   = n;
					}
				return OptionalInt.of(least);
			}
			@Override public void planAiDiscard(String effectText, CardData source) {
				aiDiscardPick = mw.autoAbilityTriggers.discardPlan(effectText, source, isP1).pick();
			}
			@Override public void planAiDiscardOfType(String type, String payoff, CardData source) {
				aiDiscardType = mw.autoAbilityTriggers.nothingToActOn(payoff, source, isP1) == null ? type : null;
			}
			@Override public void setAiPicksOneKind(Function<CardData, String> kind) { aiKindOfPick = kind; }
			@Override public void setAiOwnPick(AiOwnPick pick, CardData source) {
				aiOwnPick       = pick == null ? AiOwnPick.NONE : pick;
				aiOwnPickSource = aiOwnPick == AiOwnPick.NONE ? null : source;
			}
			@Override public void grantSelfExBurstSuppression(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				// No printed grant wording carries a cost filter, so the grant covers any cost.
				if (mw.exBurstSuppressingSources.put(source, Integer.MAX_VALUE) == null) {
					mw.endOfTurnEffects.add(ctx -> mw.exBurstSuppressingSources.remove(source));
				}
				logEntry(source.name() + " — EX Bursts of cards it puts into the Damage Zone "
						+ "cannot be used until end of turn");
			}
			@Override public String lastDiscardedCardName() { return mw.lastDiscardedCardName; }
			@Override public List<String> lastDiscardedCostCardElements() {
				return mw.lastDiscardedCostCard == null ? List.of() : List.of(mw.lastDiscardedCostCard.elements());
			}
			@Override public boolean lastDiscardedCostCardIsSummon() {
				return mw.lastDiscardedCostCard != null && mw.lastDiscardedCostCard.isSummon();
			}
			@Override public CardData lastDiscardedCostCard() { return mw.lastDiscardedCostCard; }
			@Override public String lastDiscardedCostCardName() {
				return mw.lastDiscardedCostCard == null ? null : mw.lastDiscardedCostCard.name();
			}
			@Override public boolean lastDiscardedCardIsMultiElement() {
				return mw.lastDiscardedCard != null && mw.lastDiscardedCard.containsElement("Multi-Element");
			}
			@Override public CardData lastDiscardedCard() { return mw.lastDiscardedCard; }
			@Override public boolean lastMilledAllOfElement(String element) {
				return !mw.lastMilledCards.isEmpty()
						&& mw.lastMilledCards.stream().allMatch(c -> c.containsElement(element));
			}
			@Override public List<CardData> cardsDiscardedByEffect() { return List.copyOf(mw.discardedByEffect); }
			@Override public boolean lastDiscardedCardIsCategory(String category) {
				return mw.lastDiscardedCard != null
					&& meetsCategoryFilter(mw.lastDiscardedCard, category);
			}
			@Override public int lastRemovedFromGameCardCost()  { return mw.lastRemovedFromGameCardCost; }
			@Override public int lastRemovedFromGameCardPower() { return mw.lastRemovedFromGameCardPower; }
			@Override public int countRemovedFromGame() {
				return mw.gameState.getP1RemovedFromGame().size() + mw.gameState.getP2RemovedFromGame().size();
			}


	// =========================================================================================
	// Retriggering and action choice
	// =========================================================================================
			@Override public void retriggerAutoAbility(CardData source, String triggerType) {
				for (AutoAbility fa : source.autoAbilities()) {
					if (fa.trigger().equals(triggerType)) {
						mw.logEntry("[AutoAbility] " + source.name() + " — retriggered (" + triggerType + ")");
						StackEntry retriggered = new StackEntry(source, null, fa, isP1, 0, false, null, false, false, 0, 0);
						mw.gameState.pushStack(retriggered);
						// A retrigger is an auto ability going on the Stack like any other, so
						// Bahamut (XVI) 29-115L sees it — and it is the first one of the turn as
						// readily as a first trigger is.
						mw.cancelFirstOppForwardAuto(retriggered);
						mw.showStackWindowIfNeeded();
						return;
					}
				}
				mw.logEntry("[AutoAbility] " + source.name() + " — no ability with trigger '" + triggerType + "' to retrigger");
			}

			@Override public void preloadSelectedActions(List<String> actions) {
				preloadedSelectedActions = actions == null ? null : List.copyOf(actions);
			}

			@Override public boolean hasPreloadedSelectedActions() {
				return preloadedSelectedActions != null;
			}

			@Override public Set<String> menuActionsSelectedThisTurn(CardData source) {
				Set<String> taken = mw.turn(isP1).menuActionsSelectedThisTurn.get(source);
				return taken == null ? Set.of() : Set.copyOf(taken);
			}

			@Override public void noteMenuActionsSelectedThisTurn(CardData source, List<String> actions) {
				if (source == null || actions == null || actions.isEmpty()) return;
				mw.turn(isP1).menuActionsSelectedThisTurn
						.computeIfAbsent(source, k -> new HashSet<>()).addAll(actions);
			}

			/**
			 * The declared options, taken once, kept to those {@code actions} still offers — the same
			 * text read twice yields the same options, so in practice that is all of them.
			 */
			private List<String> takeDeclaredActions(List<String> actions) {
				List<String> declared = preloadedSelectedActions;
				preloadedSelectedActions = null;
				if (declared == null) return null;
				List<String> out = new ArrayList<>();
				for (String a : declared) if (actions.contains(a)) out.add(a);
				return out;
			}

			@Override public List<String> chooseActions(CardData source,
					List<String> actions, int selectCount, boolean upTo) {
				List<String> declared = takeDeclaredActions(actions);
				if (declared != null) return declared;
				return actionsChosenBy(isP1, source, actions, selectCount, upTo,
						() -> aiChooseActions(source, actions, selectCount, upTo));
			}

			/**
			 * The seat at {@code chooserIsP1} picks up to {@code selectCount} of {@code actions}, the
			 * options printed on the card. Positions in that list cross, since both clients read it
			 * off the same text; the actions come back in the order they were picked.
			 */
			private List<String> actionsChosenBy(boolean chooserIsP1, CardData source, List<String> actions,
					int selectCount, boolean upTo, Supplier<List<String>> cpuPick) {
				List<Integer> picks = mw.decideOptions(chooserIsP1, actions.size(), selectCount,
						"Waiting for your opponent to select actions...",
						() -> positionsOf(actions,
								mw.autoAbilityTriggers.showSelectActionsDialog(source, actions, selectCount, upTo)),
						() -> positionsOf(actions, cpuPick.get()));
				List<String> out = new ArrayList<>(picks.size());
				for (int i : picks) out.add(actions.get(i));
				return out;
			}

			/** Where each of {@code chosen} sits in {@code actions}, a repeated wording taking the next copy. */
			private static List<Integer> positionsOf(List<String> actions, List<String> chosen) {
				List<Integer> out = new ArrayList<>();
				if (chosen == null) return out;
				for (String a : chosen) {
					for (int i = 0; i < actions.size(); i++) {
						if (!out.contains(i) && actions.get(i).equals(a)) { out.add(i); break; }
					}
				}
				return out;
			}

			/**
			 * The AI's picks from a menu it controls: the option it chose before activating
			 * ({@link MainWindow#aiDeclaredActions}) — Rosa 17-138S readying a Forward, or boosting one
			 * as a combat trick — and otherwise the picker's reading of the board. An exact count the
			 * planned option falls short of is made up from the picker's choices.
			 */
			private List<String> aiChooseActions(CardData source, List<String> actions, int selectCount, boolean upTo) {
				List<String> planned = mw.aiDeclaredActions;
				mw.aiDeclaredActions = null;
				List<String> out = new ArrayList<>();
				if (planned != null)
					for (String a : planned) if (actions.contains(a) && out.size() < selectCount) out.add(a);
				if (out.isEmpty()) return aiPickActions(source, actions, selectCount, upTo);
				if (!upTo)
					for (String a : aiPickActions(source, actions, selectCount, upTo))
						if (out.size() < selectCount && !out.contains(a)) out.add(a);
				return out;
			}

			/** The AI's picks from a menu it controls, judged against the board; see {@link CPUActionPicker}. */
			private List<String> aiPickActions(CardData source, List<String> actions, int selectCount, boolean upTo) {
				CPUActionPicker.Board board = aiMenuBoard(source, actions);
				List<String> ranked = aiRankMenu(source, actions, CPUActionPicker.pick(actions, selectCount, upTo, board));
				return CPUActionPicker.pick(ranked, selectCount, upTo, board);
			}

			/** Whether not one of {@code options}, a menu of {@code source}'s, has anything to do as the board stands. */
			boolean aiFindsNothingIn(List<String> options, CardData source) {
				return !CPUActionPicker.anyLive(options, aiMenuBoard(source, options));
			}

			/** "Choose 1 Forward in your Break Zone. Add it to your hand." */
			private static final Pattern TAKES_ONE_BACK = Pattern.compile("(?i)^\\W*choose\\s+1\\s+[^.]*\\bin\\s+your\\s+Break\\s+Zone\\.\\s+Add\\s+it\\s+to\\s+your\\s+hand\\b");

			/** "Remove all the cards in your opponent's Break Zone from the game. Deal it 1000 damage for each card removed by this effect." */
			private static final Pattern EMPTIES_FOR_DAMAGE = Pattern.compile("(?i)\\bRemove\\s+all\\s+the\\s+cards\\s+in\\s+your\\s+opponent's\\s+Break\\s+Zone\\s+from\\s+the\\s+game\\."
					+ "\\s+Deal\\s+it\\s+(?<per>\\d+)\\s+damage\\s+for\\s+each\\s+card\\s+removed\\b");

			/** Whether {@code option} empties the opponent's Break Zone for damage by the card (20-007L The Demon) that would break none of its Forwards. */
			private boolean emptiesItForNothing(String option) {
				Matcher m = EMPTIES_FOR_DAMAGE.matcher(option);
				if (!m.find()) return false;
				int damage = Integer.parseInt(m.group("per")) * (isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone()).size();
				return forwardSlots(!isP1).stream().noneMatch(t -> mw.damageResolver.breaksTaker(t, damage));
			}

			/** What {@link CPUActionPicker} asks about the board, for the menu {@code options} of {@code source}'s. */
			private CPUActionPicker.Board aiMenuBoard(CardData source, List<String> options) {
				boolean oppIsP1 = !isP1;
				List<CardData>  oppForwardCards  = oppIsP1 ? mw.p1ForwardCards  : mw.p2ForwardCards;
				List<CardState> oppForwardStates = oppIsP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
				List<Integer>   oppForwardDamage = oppIsP1 ? mw.p1ForwardDamage : mw.p2ForwardDamage;
				List<CardState> oppMonsterStates = oppIsP1 ? mw.p1MonsterStates : mw.p2MonsterStates;
				CardData[]  oppBackupCards  = oppIsP1 ? mw.p1BackupCards  : mw.p2BackupCards;
				CardState[] oppBackupStates = oppIsP1 ? mw.p1BackupStates : mw.p2BackupStates;
				int activeForwards = 0, dullForwards = 0, activeOthers = 0, dullOthers = 0, backups = 0;
				List<CPUActionPicker.OpposingForward> oppForwards = new ArrayList<>();
				for (int i = 0; i < oppForwardCards.size(); i++) {
					boolean dull = oppForwardStates.get(i) == CardState.DULL;
					if (dull) dullForwards++; else activeForwards++;
					oppForwards.add(new CPUActionPicker.OpposingForward(
							oppForwardCards.get(i).cost(), dull, oppForwardDamage.get(i) > 0));
				}
				for (CardState s : oppMonsterStates) {
					if (s == CardState.DULL) dullOthers++; else activeOthers++;
				}
				for (int i = 0; i < oppBackupCards.length; i++) {
					if (oppBackupCards[i] == null) continue;
					backups++;
					if (oppBackupStates[i] == CardState.DULL) dullOthers++; else activeOthers++;
				}
				List<CardData> ownHand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				return new CPUActionPicker.Board(
						(oppIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).isEmpty()
								|| options.stream().anyMatch(this::emptiesItForNothing)
								// A card back in hand is worth more than one or two gone from over there (19-110H The Emperor).
								|| (oppIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).size() < 3
										&& options.stream().anyMatch(o -> TAKES_ONE_BACK.matcher(o).find() && aiHasTargetFor(o, source)),
						oppForwards, activeForwards + activeOthers, dullForwards + dullOthers,
						backups, (oppIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).size(),
						ownHand.stream().anyMatch(CardData::isSummon),
						option -> {
							// The card the play would take, as the play itself would pick it. A
							// wording that reading does not cover is taken at face value.
							Function<GameContext, CardData> best = ActionResolverHand.bestPlayableFromHand(option, 0);
							return best == null || best.apply(this) != null;
						},
						option -> aiHasTargetFor(option, source), option -> aiLosesBy(option, source),
						mw.cannotLoseTheGame(!isP1) ? Integer.MAX_VALUE : CPUOptional.LOSING_DAMAGE
								- (oppIsP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size());
			}

			/**
			 * Whether {@code option} would cost the AI a card of its own and take none worth it: a fight it loses
			 * ({@link AutoAbilityTriggers#winsItsFight}), or a harm that has to be chosen with only its own cards to choose from.
			 */
			private boolean aiLosesBy(String option, CardData source) {
				if (Boolean.FALSE.equals(mw.autoAbilityTriggers.winsItsFight(option, source, isP1))) return true;
				TargetSpec spec = ActionResolver.targetSpec(option, source);
				if (spec == null || spec.upTo() || spec.zone() != null || ActionResolver.chooseEffectBenefitsTarget(option)) return false;
				List<ForwardTarget> eligible = eligibleCharacters(spec);
				return !eligible.isEmpty() && eligible.stream().allMatch(t -> t.isP1() == isP1);
			}

			/** "Activate all the Backups you control.", "Until the end of the turn, all the Forwards you control gain …" — group {@code kind}, and {@code power} for a gain of power. */
			private static final Pattern OPTION_ON_ALL_OWN = Pattern.compile(
					"(?i)^(?:Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?<activate>Activate\\s+)?all\\s+the\\s+"
					+ "(?<kind>Forward|Backup|Character)s\\s+you\\s+control\\b(?<power>\\s+gain\\s+\\+\\d+\\s+power\\b)?");
			/** "Choose up to the same number of Characters as the Ice Backups you control. Dull them and Freeze them." (22-024L Kurasame) */
			private static final Pattern OPTION_HOLDS_AS_MANY = Pattern.compile(
					"(?i)^Choose\\s+up\\s+to\\s+the\\s+same\\s+number\\s+of\\s+Characters\\s+as\\s+the\\s+(?<elem>\\w+)\\s+Backups\\s+you\\s+control\\.\\s*"
					+ "Dull\\s+them\\s+and\\s+Freeze\\s+them\\.?$");
			/** "Choose up to 3 Backups. Activate them." and nothing more. */
			private static final Pattern OPTION_ONLY_ACTIVATES = Pattern.compile(
					"(?i)^Choose\\b[^.]*\\.\\s*Activate\\s+(?:it|them)[.!]?$");
			/** "Choose 1 Forward you control and 1 Forward opponent controls. Each Forward deals damage equal to its power to the other." */
			private static final Pattern OPTION_FIGHT = Pattern.compile(
					"(?i)^Choose\\s+1\\s+Forward\\s+you\\s+control\\s+and\\s+1\\s+Forward\\s+(?:your\\s+)?opponent\\s+controls\\.\\s*"
					+ "Each\\s+Forward\\s+deals\\s+damage\\s+equal\\s+to\\s+its\\s+power\\s+to\\s+the\\s+other\\b");

			/** "Cast 1 Summon of cost 7 or less from your hand without paying the cost." — group {@code cost}, absent for any. */
			private static final Pattern OPTION_CASTS_FREE = Pattern.compile(
					"(?i)^Cast\\s+1\\s+Summon(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+less)?\\s+from\\s+your\\s+hand\\s+without\\s+paying\\s+the\\s+cost[.!]?$");

			/** "Search for 1 Card Name Wakka and add it to your hand." */
			private static final Pattern OPTION_SEARCHES = Pattern.compile("(?i)^(?:You\\s+may\\s+)?search\\s+for\\s+");
			/** "Firion gains First Strike until the end of the turn." and nothing more. */
			private static final Pattern OPTION_ONLY_FIRST_STRIKE = Pattern.compile(
					"(?i)^[^.]+?\\s+gains\\s+First\\s+Strike\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?$");

			private boolean isDull(ForwardTarget t) {
				CardState s = switch (t.zone()) {
					case FORWARD -> (t.isP1() ? mw.p1ForwardStates : mw.p2ForwardStates).get(t.idx());
					case BACKUP  -> (t.isP1() ? mw.p1BackupStates : mw.p2BackupStates)[t.idx()];
					case MONSTER -> (t.isP1() ? mw.p1MonsterStates : mw.p2MonsterStates).get(t.idx());
					default      -> CardState.ACTIVE;
				};
				return s == CardState.DULL;
			}

			/** The slots of the AI's own cards {@code kind} names — "Forward", "Backup" or "Character". */
			private List<ForwardTarget> ownSlots(String kind) {
				boolean all = kind.equalsIgnoreCase("Character");
				List<ForwardTarget> out = new ArrayList<>();
				if (all || kind.equalsIgnoreCase("Forward"))
					for (int i = 0; i < mw.playerForwardCards(isP1).size(); i++)
						out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
				CardData[] backups = mw.playerBackupCards(isP1);
				if (all || kind.equalsIgnoreCase("Backup"))
					for (int i = 0; i < backups.length; i++)
						if (backups[i] != null) out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
				if (all)
					for (int i = 0; i < (isP1 ? mw.p1MonsterCards : mw.p2MonsterCards).size(); i++)
						out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
				return out;
			}

			/** Whether one of the AI's Forwards would break an opposing one it trades damage with, and one worth no less than it loses. */
			private boolean aiWinsAFight() {
				return forwardSlots(isP1).stream().anyMatch(s -> forwardSlots(!isP1).stream()
						.map(t -> mw.cpuSeat().fightEnd(s, t, true, 0)).anyMatch(end -> end.foeFalls() && end.gain() >= 0));
			}

			/**
			 * Whether {@code option} has the cards it opens by choosing: enough for an exact count, one
			 * for an "up to". On the field, where either side may be chosen, only the side the effect is
			 * meant for counts — an own card for one that benefits it, an opposing one for damage, a dull,
			 * a freeze or a break. One that only activates needs an own card that is dull, and one that
			 * has two Forwards deal each other damage needs a fight worth picking. One that chooses off
			 * the Stack ("Choose 1 action ability. Cancel its effect.", 6-125R Leviathan) needs an
			 * entry of the opponent's there to take. One that is paid for
			 * needs the price and something for it to buy. One that casts a Summon from hand for free
			 * (6-064H Ajido-Marujido), or from a Break Zone (22-048H Nanaa Mihgo), needs one there worth casting. A search needs a card in the deck to
			 * find, and First Strike for the source alone an active opposing Forward it might fight. An
			 * option that chooses nothing, or whose choice cannot be decoded, is taken to have them.
			 */
			boolean aiHasTargetFor(String option, CardData source) {
				Matcher onAll = OPTION_ON_ALL_OWN.matcher(option);
				if (onAll.find()) {
					List<ForwardTarget> own = ownSlots(onAll.group("kind"));
					if (onAll.group("activate") != null) return own.stream().anyMatch(this::isDull);
					return own.stream().anyMatch(t -> onAll.group("power") == null || !isDull(t));
				}
				Matcher holds = OPTION_HOLDS_AS_MANY.matcher(option.trim());
				if (holds.matches()) {
					// As many as it could take cards from the opponent's hand instead, or else the cards.
					int many = countSelfFieldCards(false, true, false, null, null, null, holds.group("elem"));
					long held = eligibleCharacters(new TargetSpec(many, true, true, false, null, null, -1, null, -1, null, true, true, true,
							null, null, null, null, false, null, false, null, false, false)).stream().filter(t -> !(isDull(t) && mw.fieldSlotFrozenAt(t))).count();
					return held > 0 && Math.min(held, many) >= Math.min(many, mw.playerHand(!isP1).size());
				}
				if (OPTION_FIGHT.matcher(option).find()) return aiWinsAFight();
				if (Boolean.FALSE.equals(mw.autoAbilityTriggers.winsItsFight(option, source, isP1))) return false;
				if (OPTION_SEARCHES.matcher(option.trim()).find()) {
					SearchProbe.Found found = SearchProbe.finds(mw, option.trim(), source, isP1);
					if (found != null) return !found.cards().isEmpty();
				}
				if (OPTION_ONLY_FIRST_STRIKE.matcher(option.trim()).matches())
					return forwardSlots(!isP1).stream().anyMatch(t -> !isDull(t));
				Matcher casts = OPTION_CASTS_FREE.matcher(option.trim());
				if (casts.matches()) {
					int most = casts.group("cost") == null ? Integer.MAX_VALUE : Integer.parseInt(casts.group("cost"));
					return mw.cpuSeat().bestFreeSummon(c -> c.cost() <= most) != null;
				}
				if (ActionResolver.castsBreakZoneSummonFree(option)) return mw.cpuSeat().hasBreakZoneSummonFor(option, source);
				if (!mw.autoAbilityTriggers.aiCouldTakePaidOption(option, source, isP1)) return false;
				if (!option.regionMatches(true, 0, "choose ", 0, 7)) return true;
				Predicate<StackEntry> onStack = ActionResolver.mandatoryCastStackChoice(option, isP1);
				if (onStack != null) {
					Predicate<StackEntry> takes = onStack.and(mw.cancelChoiceClause(option, isP1));
					return mw.gameState.getStack().stream().anyMatch(e -> e.isP1() != isP1 && takes.test(e));
				}
				TargetSpec spec = ActionResolver.targetSpec(option, source);
				if (spec == null) return true;
				int needed = spec.upTo() || spec.maxCount() == Integer.MAX_VALUE ? 1 : spec.maxCount();
				if (spec.zone() != null) return eligibleCharactersFromBreakZone(spec).size() >= needed;
				List<ForwardTarget> eligible = eligibleCharacters(spec);
				if (eligible.size() < needed) return false;
				if (OPTION_ONLY_ACTIVATES.matcher(option.trim()).matches())
					return eligible.stream().anyMatch(t -> t.isP1() == isP1 && isDull(t));
				if (ActionResolver.chooseEffectBenefitsTarget(option))
					return eligible.stream().anyMatch(t -> t.isP1() == isP1);
				return (ActionResolver.chooseTargetDamageAmount(option) <= 0
							&& (spec.selfOnly() || !ActionResolver.chooseEffectPlainlyHarmsTarget(option)))
						|| eligible.stream().anyMatch(t -> t.isP1() != isP1);
			}

			@Override public List<String> chooseActionsByOpponent(CardData source,
					List<String> actions, int selectCount, boolean upTo) {
				List<String> declared = takeDeclaredActions(actions);
				if (declared != null) return declared;
				// The chooser is the other seat.
				return actionsChosenBy(!isP1, source, actions, selectCount, upTo, () -> {
					// Printed order, deliberately: the preference the sibling above applies was
					// written for a player choosing effects to inflict, and here every option is aimed
					// at the chooser instead. Picking well under those terms means weighing damage to
					// oneself, which this AI has no notion of; taking them in order is at least
					// predictable and never pretends to a judgement it is not making.
					mw.logEntry("[AI] " + source.name() + " — selecting " + Math.min(selectCount, actions.size())
							+ " action(s) in printed order");
					return new ArrayList<>(actions.subList(0, Math.min(selectCount, actions.size())));
				});
			}


	// =========================================================================================
	// Board queries: power extremes and combat partners
	// =========================================================================================
			@Override public int highestP1ForwardPower() {
				int max = 0;
				for (int i = 0; i < mw.p1ForwardCards.size(); i++)
					max = Math.max(max, mw.effectiveP1ForwardPower(i));
				return max;
			}

			@Override public int highestP2ForwardPower() {
				int max = 0;
				for (int i = 0; i < mw.p2ForwardCards.size(); i++)
					max = Math.max(max, mw.effectiveP2ForwardPower(i));
				return max;
			}

			@Override public int lowestP1ForwardPower() {
				int min = Integer.MAX_VALUE;
				for (int i = 0; i < mw.p1ForwardCards.size(); i++)
					min = Math.min(min, mw.effectiveP1ForwardPower(i));
				return min == Integer.MAX_VALUE ? 0 : min;
			}

			@Override public int lowestP2ForwardPower() {
				int min = Integer.MAX_VALUE;
				for (int i = 0; i < mw.p2ForwardCards.size(); i++)
					min = Math.min(min, mw.effectiveP2ForwardPower(i));
				return min == Integer.MAX_VALUE ? 0 : min;
			}

			@Override public int allForwardsLosePowerCountingZeroed(int amount) {
				massFieldPowerChange(-amount, true, false, false, false,
						null, -1, null, null, null, EnumSet.noneOf(CardData.Trait.class));
				int n = 0;
				for (int i = 0; i < mw.p1ForwardCards.size(); i++) if (mw.effectiveP1ForwardPower(i) <= 0) n++;
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) if (mw.effectiveP2ForwardPower(i) <= 0) n++;
				mw.enforceForwardBreakRuleProcess();
				return n;
			}

			@Override public int fieldForwardPowerByName(String cardName) {
				// The ability user's side first, as in damageFieldForwardByName.
				for (boolean side : new boolean[] { isP1, !isP1 }) {
					List<CardData> fwds = side ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (int i = 0; i < fwds.size(); i++)
						if (CardFilters.meetsCardNameFilter(fwds.get(i), cardName))
							return side ? mw.effectiveP1ForwardPower(i) : mw.effectiveP2ForwardPower(i);
					List<CardData> mons = side ? mw.p1MonsterCards : mw.p2MonsterCards;
					for (int i = 0; i < mons.size(); i++)
						if (CardFilters.meetsCardNameFilter(mons.get(i), cardName))
							return side ? mw.effectiveP1MonsterPower(i) : mw.effectiveP2MonsterPower(i);
				}
				// The ability's own card has left the field: its power as it last stood there (rule
				// 11.11.4) — Soldier (FFTS) 29-088C, Onion Knight 10-139S's Meteor.
				CardData source = mw.currentAbilitySource;
				Integer last = source != null && source.name().equalsIgnoreCase(cardName)
						? mw.lastKnownPower.get(source) : null;
				if (last != null) {
					logEntry(cardName + " has left the field — its power there was " + last);
					return last;
				}
				logEntry("[ActionResolver] fieldForwardPowerByName: \"" + cardName + "\" not found on field");
				return -1;
			}

			@Override public int powerOf(CardData card) {
				if (card == null) return -1;
				ForwardTarget at = fieldSlotOf(card);
				if (at != null) return effectiveTargetPower(at);
				Integer last = mw.lastKnownPower.get(card);
				if (last != null) {
					logEntry(card.name() + " has left the field — its power there was " + last);
					return last;
				}
				return -1;
			}

			@Override public int combatBlockerIdxForAttacker(String attackerName, boolean attackerIsP1) {
				if (mw.blockedAttackers(!attackerIsP1).stream().noneMatch(a -> CardFilters.meetsCardNameFilter(a, attackerName))) return -1;
				return attackerIsP1 ? mw.p2BlockingIdx : mw.p1BlockingIdx;
			}

			@Override public List<ForwardTarget> combatBattlePartnersOf(CardData card) {
				for (boolean attackerIsP1 : new boolean[] { true, false }) {
					List<CardData> attackers = mw.blockedAttackers(!attackerIsP1);
					if (attackers.isEmpty()) continue;
					ForwardTarget blocker = new ForwardTarget(!attackerIsP1,
							attackerIsP1 ? mw.p2BlockingIdx : mw.p1BlockingIdx, ForwardTarget.CardZone.FORWARD);
					if (blocker.equals(mw.currentFieldTargetOf(card, !attackerIsP1, blocker.idx())))
						return mw.partyCodesNow(attackerIsP1, attackers).stream()
								.map(code -> mw.partyMember(attackerIsP1, code)).toList();
					// By slot as well as by card: a primed Forward attacks as its top card, and the
					// ability may be the card's underneath.
					ForwardTarget slot = mw.currentFieldTargetOf(card, attackerIsP1, -1);
					if (attackers.contains(card) || slot != null && attackers.stream()
							.anyMatch(a -> slot.equals(mw.currentFieldTargetOf(a, attackerIsP1, slot.idx()))))
						return List.of(blocker);
				}
				return List.of();
			}

			/**
			 * The power an "of power N or less / or more" target filter reads for the card at
			 * {@code idx} in {@code zone}: its power right now, as combat and every display see it,
			 * so a Forward its controller has boosted past the line is out of reach. A Backup or
			 * Monster acting as a Forward is read as that Forward; one that is not keeps its printed
			 * value, which is all the filter has ever had to go on for it.
			 */
			private int filterPower(boolean side, ForwardTarget.CardZone zone, int idx, CardData card) {
				boolean asForward = switch (zone) {
					case FORWARD -> true;
					case BACKUP  -> side ? mw.isP1BackupTemporarilyForward(idx)  : mw.isP2BackupTemporarilyForward(idx);
					case MONSTER -> side ? mw.isP1MonsterTemporarilyForward(idx) : mw.isP2MonsterTemporarilyForward(idx);
					default      -> false;
				};
				return asForward ? mw.fieldForwardPower(side, zone, idx) : card.power();
			}

			@Override public int effectiveTargetPower(ForwardTarget t) {
				if (t.zone() == ForwardTarget.CardZone.BACKUP) return 0;
				if (t.zone() == ForwardTarget.CardZone.FORWARD)
					return t.isP1()
							? (t.idx() < mw.p1ForwardCards.size() ? mw.effectiveP1ForwardPower(t.idx()) : 0)
							: (t.idx() < mw.p2ForwardCards.size() ? mw.effectiveP2ForwardPower(t.idx()) : 0);
				return t.isP1()
						? (t.idx() < mw.p1MonsterCards.size() ? mw.effectiveP1MonsterPower(t.idx()) : 0)
						: (t.idx() < mw.p2MonsterCards.size() ? mw.effectiveP2MonsterPower(t.idx()) : 0);
			}

			@Override public boolean targetHasDealtDamageToForwardThisTurn(ForwardTarget t) {
				CardData card = cardAtTarget(t);
				return card != null && mw.dealtDamageToForwardThisTurn.contains(card);
			}

			@Override public boolean targetBlockedForwardThisTurn(ForwardTarget t) {
				return mw.blockedThisTurn.stream().anyMatch(card -> mw.targetHolds(t, card));
			}

			@Override public boolean targetEnteredOtherThanFromHandThisTurn(ForwardTarget t) {
				CardData card = cardAtTarget(t);
				return card != null && mw.enteredOtherThanFromHandThisTurn.contains(card);
			}

			@Override public boolean targetPowerHasChanged(ForwardTarget t) {
				CardData card = cardAtTarget(t);
				if (card == null) return false;
				int printed = card.power();
				if (printed <= 0) return false;
				return effectiveTargetPower(t) != printed;
			}


	// =========================================================================================
	// Opponent hand disruption
	// =========================================================================================
			@Override public void forceOpponentDiscard(int count) {
				// The opponent chooses what they discard.
				boolean victimIsP1 = !isP1;
				List<Integer> all = new ArrayList<>();
				for (int i = 0; i < mw.playerHand(victimIsP1).size(); i++) all.add(i);
				if (!discardOwnHandCards(victimIsP1, all, count, false, "discard", " (forced)").isEmpty())
					mw.turn(isP1).causedOpponentDiscardThisTurn = true;
			}

			@Override public void forceOpponentRandomDiscard(int count) {
				boolean victimIsP1 = !isP1;
				List<CardData> hand = victimIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				for (int idx : randomPicks(count, hand.size(), "a random discard")) {
					CardData d = mw.playerBreakFromHand(victimIsP1, idx);
					if (d == null) continue;
					logEntry("[" + (victimIsP1 ? "P1" : "P2") + "] Randomly discards " + d.name());
					(victimIsP1 ? mw.p1Turn : mw.p2Turn).discardedByEffectThisTurn    = true;
					(victimIsP1 ? mw.p2Turn : mw.p1Turn).causedOpponentDiscardThisTurn = true;
				}
				if (victimIsP1) { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
				else            { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
			}

			@Override public void eachPlayerRandomDiscardThenCategoryDraw(int count,
					String category, int draw) {
				// The controller first, then their opponent. "Each player" leaves the order to the
				// rules, and the resolving player acting first is the order every other two-sided
				// effect here uses; nothing either roll does can change what the other may take.
				boolean earnedSelf = randomDiscardEarnsCategory(isP1, count, category);
				boolean earnedOpp  = randomDiscardEarnsCategory(!isP1, count, category);
				if (earnedSelf) {
					logEntry((isP1 ? "" : "[P2] ") + "Discarded a Category " + category
							+ " card — draws " + draw);
					mw.drawCardsForPlayer(isP1, draw);
				}
				if (earnedOpp) {
					logEntry((isP1 ? "[P2] " : "") + "Discarded a Category " + category
							+ " card — draws " + draw);
					mw.drawCardsForPlayer(!isP1, draw);
				}
			}

			/**
			 * Randomly discards {@code count} cards from {@code victimIsP1}'s hand and reports
			 * whether any of them carried {@code category}.
			 *
			 * <p>The roll goes through {@link #randomPicks} on the controller's client, as every
			 * random discard does, so both clients discard the same cards and reach the same
			 * answer here rather than each drawing their own conclusion.
			 */
			private boolean randomDiscardEarnsCategory(boolean victimIsP1, int count, String category) {
				List<CardData> hand = victimIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				boolean earned = false;
				for (int idx : randomPicks(count, hand.size(), "a random discard")) {
					CardData d = mw.playerBreakFromHand(victimIsP1, idx);
					if (d == null) continue;
					logEntry("[" + (victimIsP1 ? "P1" : "P2") + "] Randomly discards " + d.name());
					(victimIsP1 ? mw.p1Turn : mw.p2Turn).discardedByEffectThisTurn = true;
					// The seat that caused it is the ability's controller, whichever hand this is:
					// their own discard is still theirs to have caused.
					(isP1 ? mw.p1Turn : mw.p2Turn).causedOpponentDiscardThisTurn |= victimIsP1 != isP1;
					if (meetsCategoryFilter(d, category)) earned = true;
				}
				if (victimIsP1) { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
				else            { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
				return earned;
			}

			@Override public void drawCardsForOpponent(int count) {
				if (isP1) {
					int drew = mw.drawP2Cards(count).size();
					mw.animateCardDraw(false, drew);
					mw.refreshP2DeckLabel();
					mw.refreshP2HandCountLabel();
					// Forcing the opponent to draw more than their deck holds loses the game for them.
					if (drew < count) mw.playerLoses(false, "P2 milled out — You Win!");
				} else {
					int drew = mw.drawP1Cards(count).size();
					mw.animateCardDraw(true, drew);
					mw.refreshP1HandLabel();
					mw.refreshP1DeckLabel();
					if (drew < count) mw.playerLoses(true, "Milled Out - You Lose!");
				}
			}

			@Override public void forceOpponentRandomHandRfp(int count) {
				boolean victimIsP1 = !isP1;
				List<CardData> hand = victimIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				for (int idx : randomPicks(count, hand.size(), "a random card to remove from the game")) {
					// P1's hand goes through GameState so its own bookkeeping runs; P2's is the
					// list itself. Kept as it was rather than made uniform in passing.
					CardData d = victimIsP1 ? mw.gameState.removeFromHand(idx) : hand.remove(idx);
					if (d == null) continue;
					mw.gameState.addToPermanentRfp(d);
					logEntry("[" + (victimIsP1 ? "P1" : "P2") + "] Randomly removed from game: " + d.name());
				}
				if (victimIsP1) { mw.refreshP1HandLabel(); mw.refreshP1WarpZoneUI(); }
				else            { mw.refreshP2HandCountLabel(); }
			}

			@Override public void forceOpponentRandomHandToBottomOfDeck(int count) {
				boolean victimIsP1 = !isP1;
				List<CardData> hand = victimIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				for (int idx : randomPicks(count, hand.size(), "a random card to put on the bottom of their deck")) {
					CardData d = victimIsP1 ? mw.gameState.removeFromHand(idx) : hand.remove(idx);
					if (d == null) continue;
					(victimIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).addLast(d);
					logEntry("[" + (victimIsP1 ? "P1" : "P2") + "] Randomly placed " + d.name() + " at bottom of deck");
				}
				if (victimIsP1) { mw.refreshP1HandLabel();      mw.refreshP1DeckLabel(); }
				else            { mw.refreshP2HandCountLabel(); mw.refreshP2DeckLabel(); }
			}

			@Override public void selectFromOpponentHandAndRfp(int count) {
				List<CardData> hand = mw.playerHand(!isP1);
				List<CardData> picked = pickFromOpponentHand(hand, null, count,
						"remove from the game", "Remove From Game");
				for (CardData d : picked) {
					int idx = indexByIdentity(hand, d);
					if (idx < 0) continue;
					hand.remove(idx);
					mw.gameState.addToPermanentRfp(d);
					logEntry("[Opponent] " + d.name() + " removed from game (selected from their hand)");
				}
				if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }
				else      { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
			}

			/**
			 * This context's player picks up to {@code count} cards out of their opponent's hand,
			 * which they are looking at, among those {@code eligible} admits ({@code null} for any);
			 * returns them in the order picked. The AI takes the costliest.
			 *
			 * <p>Positions in the opponent's hand cross the wire, not positions among the eligible
			 * cards: the hand is the one list both clients hold in the same order.
			 */
			private List<CardData> pickFromOpponentHand(List<CardData> hand, Predicate<CardData> eligible,
					int count, String verbPhrase, String buttonLabel) {
				// The whole hand is in view, so all of it is known whichever cards are taken.
				mw.noteShownInHand(!isP1, hand);
				List<Integer> idxs = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++) if (eligible == null || eligible.test(hand.get(i))) idxs.add(i);
				List<Integer> picks = mw.selectOpponentHandCards(isP1, idxs, count,
						"Waiting for your opponent to choose from your hand...",
						() -> {
							List<CardData> choices = new ArrayList<>();
							for (int i : idxs) choices.add(hand.get(i));
							List<Integer> out = new ArrayList<>();
							for (CardData c : mw.showHandSelectionDialog(choices, count, verbPhrase, buttonLabel)) {
								int i = indexByIdentity(hand, c);
								if (i >= 0 && !out.contains(i)) out.add(i);
							}
							return out;
						},
						() -> {
							List<Integer> byCost = new ArrayList<>(idxs);
							byCost.sort((x, y) -> hand.get(y).cost() - hand.get(x).cost());
							return new ArrayList<>(byCost.subList(0, Math.min(count, byCost.size())));
						});
				List<CardData> out = new ArrayList<>(picks.size());
				for (int i : picks) out.add(hand.get(i));
				return out;
			}

			@Override public void selectFromOpponentHandAndDiscard(int count, Predicate<CardData> eligible, String eligibleDesc) {
				List<CardData> hand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
				if (hand.stream().noneMatch(c -> eligible == null || eligible.test(c))) {
					logEntry("Opponent's hand holds no " + eligibleDesc + " — nothing discarded.");
					return;
				}
				if (discardsBecomeRandom(!isP1)) {
					int would = (int) Math.min(count, hand.stream().filter(c -> eligible == null || eligible.test(c)).count());
					randomDiscardInstead(!isP1, would);
					return;
				}
				List<CardData> picked = pickFromOpponentHand(hand, eligible, count, "discard", "Discard");
				for (CardData d : picked) {
					int idx = indexByIdentity(hand, d);
					if (idx < 0) continue;
					// playerBreakFromHand takes whose hand, which is the opponent's — not the user's.
					if (mw.playerBreakFromHand(!isP1, idx) == null) continue;
					logEntry("[Opponent] Discards " + d.name() + " (selected from revealed hand)");
					mw.turn(!isP1).discardedByEffectThisTurn = true;
					mw.turn(isP1).causedOpponentDiscardThisTurn = true;
				}
				if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
				else      { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
			}

			@Override public void opponentRevealsSelectOneDiscard(int revealCount) {
				// Read here rather than when the ability went on the Stack: a response can have put
				// cards into their hand in the meantime, and it is this hand that gets revealed.
				List<CardData> oppHand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
				if (oppHand.isEmpty()) {
					logEntry("Opponent's hand is empty — nothing revealed, nothing discarded.");
					return;
				}
				// Hand indices, not cards: they survive the trip between clients unchanged, both
				// sides holding the same hand in the same order.
				List<Integer> revealed = mw.revealHandCards(!isP1, revealCount);
				if (revealed.isEmpty()) return;
				StringBuilder shown = new StringBuilder();
				for (int i : revealed) {
					if (i < 0 || i >= oppHand.size()) continue;
					if (shown.length() > 0) shown.append(", ");
					shown.append(oppHand.get(i).name());
				}
				logEntry("[Opponent] Reveals " + revealed.size() + " card(s) from hand: " + shown);

				if (discardsBecomeRandom(!isP1)) { randomDiscardInstead(!isP1, 1); return; }
				int chosen = mw.selectRevealedHandCard(isP1, revealed);
				if (chosen < 0) return;
				CardData d = mw.playerBreakFromHand(!isP1, chosen);
				if (d == null) return;
				logEntry("[Opponent] Discards " + d.name() + " (selected from the revealed cards)");
				mw.turn(!isP1).discardedByEffectThisTurn = true;
				mw.turn(isP1).causedOpponentDiscardThisTurn = true;
				if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
				else      { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
			}

			@Override public void opponentRandomRevealsSelectElementDiscard(int revealCount, String element) {
				if (element == null || element.isBlank()) return;
				List<CardData> oppHand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
				if (oppHand.isEmpty()) {
					logEntry("Opponent's hand is empty — nothing revealed, nothing discarded.");
					return;
				}
				// randomPicks answers against a pool that shrinks by one per roll — the convention
				// its callers rely on, because they remove each pick as they take it. Nothing is
				// removed here until the discard, so the rolls are walked back into absolute hand
				// indices the same way RandomPicks.fitPool validates them. Taken as-is they would
				// collide, and two "different" reveals could be the same card.
				List<Integer> remaining = new ArrayList<>();
				for (int i = 0; i < oppHand.size(); i++) remaining.add(i);
				List<Integer> revealed = new ArrayList<>();
				for (int roll : randomPicks(revealCount, oppHand.size(), "which cards are revealed"))
					if (roll >= 0 && roll < remaining.size()) revealed.add(remaining.remove(roll));
				if (revealed.isEmpty()) return;

				StringBuilder shown = new StringBuilder();
				List<CardData> shownCards = new ArrayList<>();
				for (int i : revealed) {
					if (shown.length() > 0) shown.append(", ");
					shown.append(oppHand.get(i).name());
					shownCards.add(oppHand.get(i));
				}
				logEntry("[Opponent] Randomly reveals " + revealed.size() + " card(s) from hand: " + shown);
				mw.noteShownInHand(!isP1, shownCards);

				// A multi-Element card is a card of each of its Elements, so containsElement is
				// the test rather than an equality on the printed string.
				List<Integer> matching = new ArrayList<>();
				for (int i : revealed) if (oppHand.get(i).containsElement(element)) matching.add(i);
				if (matching.isEmpty()) {
					logEntry("None of the revealed cards are " + element + " — nothing discarded");
					return;
				}

				if (discardsBecomeRandom(!isP1)) { randomDiscardInstead(!isP1, 1); return; }
				int chosen = mw.selectRevealedHandCard(isP1, matching);
				if (chosen < 0) return;
				CardData d = mw.playerBreakFromHand(!isP1, chosen);
				if (d == null) return;
				logEntry("[Opponent] Discards " + d.name() + " (selected from the revealed "
						+ element + " cards)");
				mw.turn(!isP1).discardedByEffectThisTurn = true;
				mw.turn(isP1).causedOpponentDiscardThisTurn = true;
				if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
				else      { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
			}

			@Override public void selectFromOpponentHandRfpUntilEndOfOpponentTurn(int count) {
				List<CardData> hand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
				if (hand.isEmpty()) { logEntry("Opponent's hand is empty."); return; }
				List<CardData> picked = pickFromOpponentHand(hand, null, count,
						"remove from the game", "Remove From Game");
				List<CardData> removed = new ArrayList<>();
				for (CardData d : picked) {
					int idx = indexByIdentity(hand, d);
					if (idx < 0) continue;
					hand.remove(idx);
					mw.gameState.addToPermanentRfp(d);
					removed.add(d);
					logEntry("[Opponent] " + d.name() + " removed from game until the end of their turn");
				}
				if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }
				else      { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
				if (removed.isEmpty()) return;
				List<CardRef> filed = removed.stream().map(mw.gameState::refTo).toList();
				addEndOfOpponentTurnEffect(ctx -> {
					for (CardRef ref : filed) {
						CardData d = ref.card();
						if (!mw.gameState.isCurrent(ref) || !mw.gameState.removeFromPermanentRfp(d)) continue;
						Boolean ownerIsP1 = mw.gameState.getIdentity().get(d);
						if (ownerIsP1 == null) continue;
						(ownerIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(d);
						ctx.logEntry(d.name() + " returns to its owner's hand");
					}
					mw.refreshP1HandLabel();
					mw.refreshP2HandCountLabel();
					mw.refreshP1WarpZoneUI();
					mw.refreshP2WarpZoneUI();
				});
			}

			/**
			 * The whole hand moves, so there is no selection to put to either seat and nothing to
			 * synchronise -- both clients run this off state they already agree on.
			 *
			 * <p>The returning effect closes over the cards it removed rather than re-reading the
			 * zone, so a card the opponent gets back some other way in the meantime is not returned
			 * twice: {@code removeFromPermanentRfp} reports whether it was still there, and one
			 * that was not is skipped.
			 */
			@Override public void opponentRemovesHandFaceDownUntilEndOfTurn() {
				boolean victimIsP1 = !isP1;
				List<CardData> hand = victimIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				if (hand.isEmpty()) { logEntry("Opponent's hand is empty — nothing to remove."); return; }

				List<CardData> removed = new ArrayList<>(hand);
				hand.clear();
				for (CardData d : removed) mw.gameState.addToPermanentRfpFaceDown(d);
				logEntry("[" + (victimIsP1 ? "P1" : "P2") + "] removes their hand ("
						+ removed.size() + " card" + (removed.size() != 1 ? "s" : "")
						+ ") from the game face down until the end of the turn");

				if (victimIsP1) { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
				else            { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }

				// Each as it is now: one that has left the zone and come back by the end of the turn
				// is a new card (rule 7.4), and stays.
				List<CardRef> filed = removed.stream().map(mw.gameState::refTo).toList();
				addEndOfTurnEffect(ctx -> {
					for (CardRef ref : filed) {
						CardData d = ref.card();
						if (!mw.gameState.isCurrent(ref) || !mw.gameState.removeFromPermanentRfp(d)) continue;
						Boolean ownerIsP1 = mw.gameState.getIdentity().get(d);
						if (ownerIsP1 == null) continue;
						(ownerIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(d);
					}
					ctx.logEntry("[" + (victimIsP1 ? "P1" : "P2")
							+ "] takes their removed hand back at the end of the turn");
					mw.refreshP1HandLabel();
					mw.refreshP2HandCountLabel();
					mw.refreshP1WarpZoneUI();
					mw.refreshP2WarpZoneUI();
				});
			}

			@Override public void revealHandOptPickDiscardOpponentDraws() {
				List<CardData> hand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
				if (hand.isEmpty()) { logEntry("Opponent's hand is empty."); return; }
				CardData picked = pickOptionallyFromRevealedHand(hand, hand);
				if (picked == null) return;
				if (discardsBecomeRandom(!isP1)) {
					// The pick decided that a card goes; Locke decides which.
					if (randomDiscardInstead(!isP1, 1).isEmpty()) return;
				} else {
					int idx = indexByIdentity(hand, picked);
					if (idx < 0 || mw.playerBreakFromHand(!isP1, idx) == null) return;
					logEntry("[Opponent] Discards " + picked.name() + " (selected from revealed hand)");
					mw.turn(!isP1).discardedByEffectThisTurn = true;
					mw.turn(isP1).causedOpponentDiscardThisTurn = true;
					if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2BreakLabel(); }
					else      { mw.refreshP1HandLabel();      mw.refreshP1BreakLabel(); }
				}
				drawCardsForOpponent(1);
			}

			/** Index of {@code card} in {@code list} by identity, or -1. Hands can hold duplicates. */
			private int indexByIdentity(List<CardData> list, CardData card) {
				for (int i = 0; i < list.size(); i++) if (list.get(i) == card) return i;
				return -1;
			}

			@Override public void revealHandOptPickRfpOpponentDraws(Predicate<CardData> eligible, String eligibleDesc) {
				List<CardData> oppHand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
				if (oppHand.isEmpty()) { logEntry("Opponent's hand is empty."); return; }
				List<CardData> choices = new ArrayList<>();
				for (CardData c : oppHand) if (eligible == null || eligible.test(c)) choices.add(c);
				if (choices.isEmpty()) {
					logEntry("Opponent's hand holds no " + eligibleDesc + " — nothing removed.");
					return;
				}
				CardData picked = pickOptionallyFromRevealedHand(oppHand, choices);
				if (picked == null) return;
				oppHand.remove(indexByIdentity(oppHand, picked));
				mw.gameState.addToPermanentRfp(picked);
				logEntry("[Opponent] " + picked.name() + " removed from game (selected from revealed hand)");
				if (isP1) { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }
				else      { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
				drawCardsForOpponent(1);
			}

			/**
			 * This context's player may pick 1 of {@code choices} out of their opponent's revealed
			 * {@code hand}, or none; the AI takes the costliest. Crosses as a position in the hand.
			 */
			private CardData pickOptionallyFromRevealedHand(List<CardData> hand, List<CardData> choices) {
				mw.noteShownInHand(!isP1, hand);
				List<Integer> idxs = new ArrayList<>();
				for (CardData c : choices) {
					int i = indexByIdentity(hand, c);
					if (i >= 0) idxs.add(i);
				}
				List<Integer> picks = mw.selectOpponentHandCards(isP1, idxs, 1,
						"Waiting for your opponent to choose from your revealed hand...",
						() -> {
							CardData c = mw.showRevealHandOptPickDialog(choices);
							int i = c == null ? -1 : indexByIdentity(hand, c);
							return i < 0 ? List.of() : List.of(i);
						},
						() -> {
							int best = idxs.get(0);
							for (int i : idxs) if (hand.get(i).cost() > hand.get(best).cost()) best = i;
							return List.of(best);
						});
				return picks.isEmpty() ? null : hand.get(picks.get(0));
			}

			@Override public void forceOpponentHandRfp(int count) {
				// The opponent chooses what they remove.
				boolean victimIsP1 = !isP1;
				List<CardData> hand = mw.playerHand(victimIsP1);
				int must = Math.min(count, hand.size());
				if (must == 0) return;
				List<Integer> all = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++) all.add(i);
				List<Integer> picks = all.size() <= must ? all
						: mw.selectOwnHandCards(victimIsP1, all, must,
								"Waiting for your opponent to choose cards to remove from the game...",
								() -> {
									List<Integer> out = new ArrayList<>();
									shufflingway.dialog.HandPickDialog.showHandRfp(mw.frame, hand, must,
											mw::showZoomAt, mw::hideZoom, out::addAll);
									return out;
								},
								() -> worstHandCards(hand, all, must));
				List<Integer> descending = new ArrayList<>(picks);
				descending.sort(Collections.reverseOrder());
				for (int i : descending) {
					CardData d = hand.remove(i);
					mw.gameState.addToPermanentRfp(d);
					logEntry((victimIsP1 ? "" : "[P2] ") + "Removes from game: " + d.name());
				}
				if (victimIsP1) { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
				else            { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }
			}


	// =========================================================================================
	// Removed-from-game zone and named-card moves
	// =========================================================================================
			@Override public void removeNamedCardFromGame(String cardName) {
				// P1 forwards
				for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p1ForwardCards.get(i), cardName)) { removeP1ForwardFromGame(i); return; }
				}
				// P1 backups
				for (int i = 0; i < mw.p1BackupCards.length; i++) {
					if (mw.p1BackupCards[i] != null && CardFilters.meetsCardNameFilter(mw.p1BackupCards[i], cardName)) {
						mw.removeBackupFromGame(true, i); return;
					}
				}
				// P1 monsters
				for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p1MonsterCards.get(i), cardName)) {
						removeTargetFromGame(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER)); return;
					}
				}
				// P2 forwards
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p2ForwardCards.get(i), cardName)) { removeP2ForwardFromGame(i); return; }
				}
				// P2 backups
				for (int i = 0; i < mw.p2BackupCards.length; i++) {
					if (mw.p2BackupCards[i] != null && CardFilters.meetsCardNameFilter(mw.p2BackupCards[i], cardName)) {
						mw.removeBackupFromGame(false, i); return;
					}
				}
				// P2 monsters
				for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p2MonsterCards.get(i), cardName)) {
						removeTargetFromGame(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER)); return;
					}
				}
				logEntry("[Warning] removeNamedCardFromGame: \"" + cardName + "\" not found on field");
			}

			@Override public void removeSourceCardFromGame(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) { markEffectFizzled(); return; }
				// Field first, by identity. Each zone delegates to the removal that already knows
				// how to tear that row down and refresh it.
				for (int i = 0; i < mw.p1ForwardCards.size(); i++)
					if (mw.p1ForwardCards.get(i) == Priming.acting(source)) { removeP1ForwardFromGame(i); return; }
				for (int i = 0; i < mw.p2ForwardCards.size(); i++)
					if (mw.p2ForwardCards.get(i) == Priming.acting(source)) { removeP2ForwardFromGame(i); return; }
				for (int i = 0; i < mw.p1MonsterCards.size(); i++)
					if (mw.p1MonsterCards.get(i) == source) {
						removeTargetFromGame(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER)); return;
					}
				for (int i = 0; i < mw.p2MonsterCards.size(); i++)
					if (mw.p2MonsterCards.get(i) == source) {
						removeTargetFromGame(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER)); return;
					}
				for (int i = 0; i < mw.p1BackupCards.length; i++)
					if (mw.p1BackupCards[i] == source) {
						mw.removeBackupFromGame(true, i); return;
					}
				for (int i = 0; i < mw.p2BackupCards.length; i++)
					if (mw.p2BackupCards[i] == source) {
						mw.removeBackupFromGame(false, i); return;
					}
				// Then the Break Zones — where a "when put from the field into the Break Zone"
				// trigger always finds its own card, because the move happens before the trigger
				// resolves.
				for (boolean p1Side : new boolean[] { true, false }) {
					List<CardData> bz = p1Side ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
					for (int i = 0; i < bz.size(); i++) {
						if (bz.get(i) != source) continue;
						bz.remove(i);
						mw.gameState.addToPermanentRfp(source);
						logEntry((p1Side ? "" : "[P2] ") + source.name()
								+ " → Removed From Game (from Break Zone)");
						if (p1Side) { mw.refreshP1BreakLabel(); } else { mw.refreshP2BreakLabel(); }
						return;
					}
				}
				logEntry("[Warning] removeSourceCardFromGame: \"" + source.name()
						+ "\" is neither on the field nor in a Break Zone");
				markEffectFizzled();
			}

			@Override public List<CardData> ownRemovedFromGame() {
				return new ArrayList<>(isP1 ? mw.gameState.getP1RemovedFromGame() : mw.gameState.getP2RemovedFromGame());
			}

			@Override public List<CardData> opponentRemovedFromGame() {
				return new ArrayList<>(isP1 ? mw.gameState.getP2RemovedFromGame() : mw.gameState.getP1RemovedFromGame());
			}

			@Override public int removeCardsFromBreakZoneFromGame(int maxCount, boolean upTo,
					boolean opponentZone, boolean bothZones, String element, int costVal, String costCmp,
					boolean forwards, boolean backups, boolean monsters, boolean summons,
					String jobFilter, String cardNameFilter, String categoryFilter, PickGate gate) {
				List<ForwardTarget> eligible = eligibleCharactersFromBreakZone(
						maxCount, upTo, opponentZone, bothZones, null, element, costVal, costCmp,
						-1, null, forwards, backups, monsters,
						jobFilter, cardNameFilter, categoryFilter, null, summons, null, false);
				String title = "Choose " + (upTo ? "up to " : "")
						+ (maxCount == Integer.MAX_VALUE ? "any number of" : String.valueOf(Math.min(maxCount, eligible.size())))
						+ (element != null ? " " + element : "")
						+ (jobFilter != null ? " Job " + jobFilter : "")
						+ (categoryFilter != null ? " Category " + categoryFilter : "")
						+ (cardNameFilter != null ? " Card Name " + cardNameFilter : "")
						+ breakZoneTypeLabel(forwards, backups, monsters, summons, Math.min(maxCount, eligible.size()))
						+ formatCostFilterLabel(costVal, costCmp)
						+ " in " + (bothZones ? "either player's" : opponentZone ? "opponent's" : "your")
						+ " Break Zone to remove from the game";
				return removeChosenFromBreakZone(eligible, maxCount, upTo, opponentZone, bothZones, title, gate).size();
			}

			@Override public List<CardData> chooseCardsInOwnBzRemoveFromGame(int count) {
				// Every type admitted and no filter: "N cards in your Break Zone" restricts nothing
				// but the zone and the number.
				List<ForwardTarget> eligible = eligibleCharactersFromBreakZone(
						count, false, false, false, null, null, -1, null,
						-1, null, true, true, true,
						null, null, null, null, true, null, false);
				List<ForwardTarget> settled = settledChoice("chooseCardsInOwnBzRemoveFromGame");
				return settled != null ? removePicksFromBreakZone(settled)
						: removeChosenFromBreakZone(eligible, count, false, false, false,
								"Choose " + Math.min(count, eligible.size())
										+ " cards in your Break Zone to remove from the game",
								PickGate.ANY);
			}

			/**
			 * Removes up to {@code maxCount} of {@code eligible} from the game, prompting P1 with
			 * {@code title} and letting the AI take a largest legal run, of its own the cards it will miss least.
			 *
			 * <p>Split out of {@link #removeCardsFromBreakZoneFromGame} so the union-pool variant
			 * beside it can reuse every part of a removal that is not the building of the pool —
			 * the dialog, the gate, the highest-index-first ordering and the "what actually went"
			 * accounting are all identical whether the pool came from one filter or two.
			 *
			 * <p>Returns the cards it removed rather than a count. Most callers want only the size,
			 * but the identities are what the removal itself already had to work out — a card left
			 * standing by a zone shield is not one this effect removed — and 22-110L Citra's
			 * "if all the cards removed by this effect are of the same Element" cannot be answered
			 * from a number.
			 */
			private List<CardData> removeChosenFromBreakZone(List<ForwardTarget> eligible, int maxCount,
					boolean upTo, boolean opponentZone, boolean bothZones, String title, PickGate gate) {
				if (gate == null) gate = PickGate.ANY;
				if (eligible.isEmpty()) {
					logEntry("Effect: no eligible cards in " + (opponentZone ? "opponent's" : "your")
							+ " Break Zone to remove from the game");
					markEffectFizzled();
					return List.of();
				}
				List<CardData> p1bz = mw.gameState.getP1BreakZone();
				List<CardData> p2bz = mw.gameState.getP2BreakZone();
				// One flat list in eligible order, which is what both the dialog and the gate index
				// into; a bothZones selection spans two zones and has no single backing list.
				List<CardData> pool = new ArrayList<>(eligible.size());
				for (ForwardTarget t : eligible) pool.add((t.isP1() ? p1bz : p2bz).get(t.idx()));

				int cap = Math.min(maxCount, eligible.size());
				int most = upTo && aiMostPicks >= 0 ? Math.min(cap, aiMostPicks) : cap;
				aiMostPicks = -1;
				PickGate g = gate;
				// Target codes cross, so the side flips on arrival; the gate is checked again on the
				// answer, because a remote one never went through the dialog that enforces it.
				List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.BREAK_ZONE_TARGETS)
						.prompting("Waiting for your opponent to choose from a Break Zone...")
						.locally(() -> {
							// Re-indexed onto pool so one dialog can show cards drawn from either zone,
							// then mapped back to real zone indices before anything is removed.
							List<ForwardTarget> reindexed = new ArrayList<>(eligible.size());
							for (int i = 0; i < eligible.size(); i++)
								reindexed.add(new ForwardTarget(eligible.get(i).isP1(), i, ForwardTarget.CardZone.BREAK_ZONE));
							List<ForwardTarget> chosen =
									mw.showBreakZoneSelectDialog(reindexed, pool, cap, upTo, title, g,
											bothZones ? CardPickerDialog.Sides.BREAK_ZONES : null);
							List<Integer> codes = new ArrayList<>(chosen.size());
							for (ForwardTarget t : chosen) codes.add(eligible.get(t.idx()).choiceCode());
							return codes;
						})
						.byCpu(() -> {
							// The AI takes as many as the gate allows.
							List<ForwardTarget> ordered = leastMissedFirst(eligible);
							List<CardData> cards = ordered.stream().map(t -> (t.isP1() ? p1bz : p2bz).get(t.idx())).toList();
							List<Integer> codes = new ArrayList<>();
							for (int i : g.largestPick(cards, most)) {
								codes.add(ordered.get(i).choiceCode());
								logEntry("[AI] removes " + cards.get(i).name() + " from the game");
							}
							return codes;
						})
						.arrivingAs(ForwardTarget::flipChoiceSide)
						.legalWhen(codes -> {
							if (codes.size() > cap) return false;
							List<CardData> taken = new ArrayList<>();
							for (int code : codes) {
								ForwardTarget t = ForwardTarget.fromChoiceCode(code);
								int i = t == null ? -1 : eligible.indexOf(t);
								if (i < 0 || !g.allows(taken, pool.get(i))) return false;
								taken.add(pool.get(i));
							}
							return true;
						}, "no such card in that Break Zone may be removed here"));
				List<ForwardTarget> picks = new ArrayList<>(answer.size());
				for (int code : answer) {
					ForwardTarget t = ForwardTarget.fromChoiceCode(code);
					if (t != null) picks.add(t);
				}
				if (choosingOnly) { chosenOnly = picks; return List.of(); }
				return removePicksFromBreakZone(picks);
			}

			/** The removal half of {@link #removeChosenFromBreakZone}: takes {@code picks} out of the game. */
			private List<CardData> removePicksFromBreakZone(List<ForwardTarget> picks) {
				List<CardData> p1bz = mw.gameState.getP1BreakZone();
				List<CardData> p2bz = mw.gameState.getP2BreakZone();
				if (picks.isEmpty()) {
					logEntry("Effect: no cards removed from the game");
					markEffectFizzled();
					return List.of();
				}
				// Highest index first within each side: removing a card compacts that Break Zone and
				// would otherwise shift the index every later pick was recorded at.
				List<ForwardTarget> ordered = new ArrayList<>(picks);
				ordered.sort((a, b) -> a.isP1() == b.isP1() ? Integer.compare(b.idx(), a.idx())
						: Boolean.compare(a.isP1(), b.isP1()));
				List<CardData> removed = new ArrayList<>(ordered.size());
				for (ForwardTarget t : ordered) {
					List<CardData> bz = t.isP1() ? p1bz : p2bz;
					if (t.idx() >= bz.size()) continue;
					CardData before = bz.get(t.idx());
					removeTargetFromGame(t);
					// The zone shields a card can carry leave it standing, and an untaken card is not
					// one this effect removed — what is reported is what went, not what was picked.
					if (t.idx() >= bz.size() || bz.get(t.idx()) != before) removed.add(before);
				}
				if (removed.isEmpty()) markEffectFizzled();
				return removed;
			}

			private static final String[] CARD_TYPES = {"Forward", "Backup", "Monster", "Summon"};

			/**
			 * This context's player names 1 card type; {@code null} when they dismissed the dialog.
			 * A position in {@link #CARD_TYPES} crosses, the four types being a list both clients
			 * hold without being told.
			 *
			 * @param cpuName the AI's type, one of {@link #CARD_TYPES}
			 */
			private String nameCardType(String prompt, String title, Supplier<String> cpuName) {
				int pick = mw.decideOption(isP1, CARD_TYPES.length,
						"Waiting for your opponent to name a card type...",
						() -> {
							Object sel = JOptionPane.showInputDialog(mw.frame, prompt, title,
									JOptionPane.QUESTION_MESSAGE, null, CARD_TYPES, CARD_TYPES[0]);
							return sel == null ? -1 : java.util.Arrays.asList(CARD_TYPES).indexOf(sel);
						},
						() -> {
							String name = cpuName.get();
							for (int i = 0; i < CARD_TYPES.length; i++)
								if (CARD_TYPES[i].equalsIgnoreCase(name)) return i;
							return 0;
						});
				return pick < 0 ? null : CARD_TYPES[pick];
			}

			@Override public int removeCardsFromBreakZoneFromGameEitherSpec(
					TargetSpec first, TargetSpec second, int maxCount, boolean upTo, String title) {
				// Both halves go through the ordinary Break Zone eligibility builder, so each
				// honours the zone shields and every other rule a lone removal would apply to it —
				// the same reasoning selectCharactersEitherSpec takes on the field.
				List<ForwardTarget> pool = new ArrayList<>(eligibleCharactersFromBreakZone(first));
				for (ForwardTarget t : eligibleCharactersFromBreakZone(second))
					if (!pool.contains(t)) pool.add(t);   // a card answering both is offered once
				return removeChosenFromBreakZone(pool, maxCount, upTo, first.opponentZone(),
						first.bothZones() || second.bothZones(), title, PickGate.ANY).size();
			}

			@Override public int breakZoneRemovalCapacity(TargetSpec first, TargetSpec second,
					int maxCount, PickGate gate) {
				List<ForwardTarget> pool = new ArrayList<>(eligibleCharactersFromBreakZone(first));
				if (second != null)
					for (ForwardTarget t : eligibleCharactersFromBreakZone(second))
						if (!pool.contains(t)) pool.add(t);
				PickGate g = gate == null ? PickGate.ANY : gate;
				return g.maxSelectable(pool.stream().map(this::cardAtTarget).toList(), maxCount);
			}

			/** Whether a shield of the opponent's (27-126S Sphene, 18-100L Lenna) keeps {@code card} in its Break Zone; says so if it does. */
			private boolean staysInOppBreakZone(CardData card) {
				if (!mw.bzCardProtectedFromOppRfg(card, !isP1)) return false;
				logEntry(card.name() + " cannot be removed from the game by your opponent's Summons or abilities");
				return true;
			}

			@Override public int removeAllOpponentBzFromGame() {
				List<CardData> bz = isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone();
				int removed = 0;
				for (int i = bz.size() - 1; i >= 0; i--) {
					if (staysInOppBreakZone(bz.get(i))) continue;
					CardData card = bz.remove(i);
					logEntry((isP1 ? "[P2] " : "") + card.name() + " (opponent BZ) → Removed From Game");
					mw.gameState.addToPermanentRfp(card);
					removed++;
				}
				if (isP1) { mw.refreshP2BreakLabel(); mw.refreshP2WarpZoneUI(); }
				else      { mw.refreshP1BreakLabel(); mw.refreshP1WarpZoneUI(); }
				return removed;
			}

			@Override public void removeAllBreakZonesFromGame() {
				emptyBreakZoneIntoRfg(mw.gameState.getP1BreakZone(), true,  null);
				emptyBreakZoneIntoRfg(mw.gameState.getP2BreakZone(), false, null);
			}

			@Override public void nameCardTypeRemoveAllOfTypeFromOppBzFromGame() {
				// The type that takes the most out of the zone it is aimed at, which is the whole of
				// what this naming decides — unlike Setzer 17-030H's, which is a guess at a hidden
				// hand and so picks from what the AI can see there instead.
				String namedType = nameCardType("Name 1 card type:", "Name a Card Type",
						() -> mostCommonCardType(isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone()));
				if (namedType == null) { logEntry("Ability cancelled"); return; }
				logEntry((isP1 ? "" : "[P2] ") + "Names card type: " + namedType);
				emptyBreakZoneIntoRfg(isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone(),
						!isP1, namedType);
			}

			/**
			 * Moves every card of {@code type} (all of them when {@code type} is null) out of
			 * {@code bz} and into its owner's removed-from-game zone, newest first so the removal
			 * cannot shift an index it has yet to reach.
			 */
			private void emptyBreakZoneIntoRfg(List<CardData> bz, boolean zoneIsP1, String type) {
				int removed = 0;
				for (int i = bz.size() - 1; i >= 0; i--) {
					CardData card = bz.get(i);
					if (type != null && !type.equalsIgnoreCase(card.type())) continue;
					if (zoneIsP1 != isP1 && staysInOppBreakZone(card)) continue;
					bz.remove(i);
					logEntry((zoneIsP1 ? "" : "[P2] ") + card.name() + " (Break Zone) → Removed From Game");
					mw.gameState.addToPermanentRfp(card, zoneIsP1);
					removed++;
				}
				if (removed == 0) logEntry("Nothing in that Break Zone to remove");
				if (zoneIsP1) { mw.refreshP1BreakLabel(); mw.refreshP1WarpZoneUI(); }
				else          { mw.refreshP2BreakLabel(); mw.refreshP2WarpZoneUI(); }
			}

			/** The card type most represented in {@code cards}, or "Forward" when there are none. */
			private String mostCommonCardType(List<CardData> cards) {
				Map<String, Integer> freq = new HashMap<>();
				for (CardData c : cards) freq.merge(c.type(), 1, Integer::sum);
				return freq.entrySet().stream()
						.max(Map.Entry.comparingByValue())
						.map(Map.Entry::getKey)
						.orElse("Forward");
			}

			@Override public void playNamedFromRfpOntoField(String cardName) {
				for (boolean ownerIsP1 : new boolean[] { true, false }) {
					for (CardData card : ownerIsP1
							? mw.gameState.getP1PermanentRfp() : mw.gameState.getP2PermanentRfp()) {
						if (!card.name().equalsIgnoreCase(cardName)) continue;
						if (cannotEnterField(card, ownerIsP1, false, "removed-from-game zone")) {
							markEffectFizzled();
							return;
						}
						mw.gameState.removeFromPermanentRfp(card);
						logEntry(card.name() + " returns from RFP → " + (ownerIsP1 ? "P1" : "P2") + "'s field");
						mw.placeFromRfgWithAnim(card, ownerIsP1, () -> placeOnField(card, ownerIsP1));
						return;
					}
				}
				logEntry("[Warning] playNamedFromRfpOntoField: \"" + cardName + "\" not found in RFP");
			}

			@Override public void playSourceFromRfpOntoField(CardData source) {
				if (isMovedOwnCard(source)) return;
				playSourceFromRfpOntoField(source, false);
			}

			@Override public void playSourceFromRfpOntoField(CardData source, boolean dull) {
				if (isMovedOwnCard(source)) return;
				for (boolean ownerIsP1 : new boolean[] { true, false }) {
					List<CardData> rfp = ownerIsP1
							? mw.gameState.getP1PermanentRfp() : mw.gameState.getP2PermanentRfp();
					if (rfp.stream().noneMatch(c -> c == source)) continue;
					if (cannotEnterField(source, ownerIsP1, false, "removed-from-game zone")) {
						markEffectFizzled();
						return;
					}
					mw.gameState.removeFromPermanentRfp(source);
					logEntry((ownerIsP1 ? "" : "[P2] ") + source.name() + " returns from RFP → field"
							+ (dull ? " (dull)" : ""));
					mw.placeFromRfgWithAnim(source, ownerIsP1, () -> {
						placeOnField(source, ownerIsP1);
						if (dull) dullSlotHolding(source, ownerIsP1);
					});
					return;
				}
				// An LB card is the expected case: it left the field for the LB deck, not for here.
				logEntry(source.name() + (source.isLb()
						? " went to the LB deck as it left the field — nothing comes back"
						: " is no longer removed from the game — not played"));
				markEffectFizzled();
			}

			/** Dulls whichever slot {@code card} now occupies on {@code isP1}'s field. */
			private void dullSlotHolding(CardData card, boolean isP1) {
				ForwardTarget slot = mw.findFieldSlot(card, isP1);
				if (slot == null) return;
				switch (slot.zone()) {
					case FORWARD -> (isP1 ? mw.p1ForwardStates : mw.p2ForwardStates).set(slot.idx(), CardState.DULL);
					case BACKUP  -> (isP1 ? mw.p1BackupStates  : mw.p2BackupStates)[slot.idx()] = CardState.DULL;
					case MONSTER -> (isP1 ? mw.p1MonsterStates : mw.p2MonsterStates).set(slot.idx(), CardState.DULL);
					default      -> { return; }
				}
				mw.refreshFieldSlotFor(card, isP1);
			}

			@Override public void playNamedFromHoldingZoneOntoField(String cardName) {
				for (CardData card : mw.gameState.getP1PermanentRfp())
					if (card.name().equalsIgnoreCase(cardName)) { playNamedFromRfpOntoField(cardName); return; }
				for (CardData card : mw.gameState.getP2PermanentRfp())
					if (card.name().equalsIgnoreCase(cardName)) { playNamedFromRfpOntoField(cardName); return; }
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				if (bz.stream().anyMatch(c -> c.name().equalsIgnoreCase(cardName))) {
					playAllByNameFromOwnBreakZoneDull(cardName, false);
					return;
				}
				logEntry("[Warning] playNamedFromHoldingZoneOntoField: \"" + cardName
						+ "\" is in neither the RFG zone nor the Break Zone");
			}

			@Override public boolean returnCardToOwnersHandIfOnField(CardData card) {
				if (card == null) return false;
				for (boolean side : new boolean[] { true, false }) {
					ForwardTarget slot = mw.currentFieldTargetOf(card, side, -1);
					if (slot == null) continue;
					ActionResolver.returnTargetsToOwnersHand(this, List.of(slot));
					return true;
				}
				logEntry(card.name() + " is no longer on the field — not returned");
				return false;
			}

			/**
			 * The ability's own card when {@code cardName} is its name: the one card "return Ninja to your
			 * hand" means (7-118C), whatever other copies stand beside it. {@code null} for a Summon, and
			 * for an effect naming another card.
			 */
			private CardData ownCardCalled(String cardName) {
				CardData own = mw.currentResolutionIsSummon ? null : mw.currentAbilitySource;
				return own != null && own.name().equalsIgnoreCase(cardName) ? own : null;
			}

			@Override public void returnNamedCardToOwnersHand(String cardName) {
				// A Summon naming itself (21-028H Shiva) is on the Stack, not the field: it goes to its
				// owner's hand once it has resolved, instead of to the Break Zone.
				if (mw.currentResolutionIsSummon && mw.currentSummonSource != null
						&& mw.currentSummonSource.name().equalsIgnoreCase(cardName)) {
					mw.pendingSummonReturnToP1Hand = mw.gameState.getIdentity()
							.getOrDefault(mw.currentSummonSource, mw.currentSummonSourceIsP1);
					return;
				}
				CardData own = ownCardCalled(cardName);
				if (own != null) {
					if (!isMovedOwnCard(own)) returnCardToOwnersHandIfOnField(own);
					return;
				}
				for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p1ForwardCards.get(i), cardName)) { returnP1ForwardToHand(i); return; }
				}
				for (int i = 0; i < mw.p1BackupCards.length; i++) {
					if (mw.p1BackupCards[i] != null && CardFilters.meetsCardNameFilter(mw.p1BackupCards[i], cardName)) { returnP1BackupToHand(i); return; }
				}
				for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p1MonsterCards.get(i), cardName)) { returnP1MonsterToHand(i); return; }
				}
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p2ForwardCards.get(i), cardName)) { returnP2ForwardToHand(i); return; }
				}
				for (int i = 0; i < mw.p2BackupCards.length; i++) {
					if (mw.p2BackupCards[i] != null && CardFilters.meetsCardNameFilter(mw.p2BackupCards[i], cardName)) { returnP2BackupToHand(i); return; }
				}
				for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
					if (CardFilters.meetsCardNameFilter(mw.p2MonsterCards.get(i), cardName)) { returnP2MonsterToHand(i); return; }
				}
				logEntry("[Warning] returnNamedCardToOwnersHand: \"" + cardName + "\" not found on field");
			}

			@Override public void grantAttackOnceMore(String cardName) {
				List<CardData> fwds    = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				Set<CardData>  blocked = isP1 ? mw.p1CannotAttack : mw.p2CannotAttack;
				for (int i = 0; i < fwds.size(); i++) {
					if (!CardFilters.meetsCardNameFilter(fwds.get(i), cardName)) continue;
					blocked.remove(fwds.get(i));
					mw.grantExtraAttack(fwds.get(i));
					logEntry(cardName + " may attack once more this turn");
					if (isP1) mw.refreshP1ForwardSlot(i); else mw.refreshP2ForwardSlot(i);
					return;
				}
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				for (CardData m : mons)
					if (CardFilters.meetsCardNameFilter(m, cardName)) { mw.grantExtraAttack(m); return; }
				logEntry("[Warning] grantAttackOnceMore: \"" + cardName + "\" not found on "
						+ (isP1 ? "P1" : "P2") + "'s field");
			}

			@Override public void limitOpponentAttackDeclarationsThisTurn(int max) {
				if (isP1) {
					mw.p2Turn.attackDeclarationLimit = max;
				} else {
					mw.p1Turn.attackDeclarationLimit = max;
				}
				logEntry("Effect: Opponent may only declare attack " + max + " time(s) this turn");
			}

			@Override public void setOppFieldEntryRemovedFromGameThisTurn() {
				mw.turn(isP1).oppFieldEntryBecomesRfg = true;
				logEntry("Effect: this turn, Characters entering the field by your opponent's "
						+ "Summons or abilities are removed from the game instead");
			}

			@Override public void setOpponentCannotSearchThisTurn() {
				if (isP1) mw.p2Turn.cannotSearchThisTurn = true; else mw.p1Turn.cannotSearchThisTurn = true;
				logEntry("Effect: Opponent cannot search this turn");
			}

			@Override public void setSelfCannotCastThisTurn() {
				mw.turn(isP1).cannotCastThisTurn = true;
				logEntry("Effect: " + (isP1 ? "P1" : "P2") + " cannot cast any cards this turn");
				mw.refreshHandCardStates();
			}

			@Override public void skipOwnAttackPhaseThisTurn() {
				mw.skipPhasesNextTurn(isP1).add(GameState.GamePhase.ATTACK);
				logEntry("Effect: " + (isP1 ? "P1" : "P2") + " will skip the Attack Phase this turn");
			}

			@Override public void setOpponentCannotCastThisTurn() {
				mw.turn(!isP1).cannotCastThisTurn = true;
				logEntry("Effect: Opponent cannot cast any cards this turn");
				// The hand's playability highlighting is computed once and cached; without this the
				// cards stay lit and clickable until something else happens to refresh them.
				mw.refreshHandCardStates();
			}

			@Override public void setOpponentCannotCastSummonsThisTurn() {
				mw.turn(!isP1).cannotCastSummonsThisTurn = true;
				logEntry("Effect: Opponent cannot cast Summons this turn");
				// Refreshed for the reason the total ban refreshes: the highlighting is cached, and
				// a Summon left lit is a Summon the player can still click.
				mw.refreshHandCardStates();
			}

			@Override public void returnNamedCardToYourHand(String cardName) {
				if (mw.currentResolutionIsSummon && mw.currentSummonSource != null
						&& mw.currentSummonSource.name().equalsIgnoreCase(cardName)) {
					mw.pendingSummonReturnToP1Hand = mw.currentSummonSourceIsP1;
					return;
				}
				CardData own = ownCardCalled(cardName);
				if (own != null && isMovedOwnCard(own)) return;
				if (own != null && mw.currentFieldTargetOf(own, isP1, -1) != null) {
					returnCardToOwnersHandIfOnField(own);
					return;
				}
				List<CardData> forwards = own != null ? List.of() : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < forwards.size(); i++) {
					if (!CardFilters.meetsCardNameFilter(forwards.get(i), cardName)) continue;
					if (isP1) returnP1ForwardToHand(i); else returnP2ForwardToHand(i);
					return;
				}
				CardData[] backups = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; own == null && i < backups.length; i++) {
					if (backups[i] == null || !CardFilters.meetsCardNameFilter(backups[i], cardName)) continue;
					if (isP1) returnP1BackupToHand(i); else returnP2BackupToHand(i);
					return;
				}
				List<CardData> monsters = own != null ? List.of() : isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				for (int i = 0; i < monsters.size(); i++) {
					if (!CardFilters.meetsCardNameFilter(monsters.get(i), cardName)) continue;
					if (isP1) returnP1MonsterToHand(i); else returnP2MonsterToHand(i);
					return;
				}
				// Fallback: search the Break Zone (for break-zone-origin abilities)
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				for (int i = bz.size() - 1; i >= 0; i--) {
					if (own != null ? bz.get(i) == own : bz.get(i).name().equalsIgnoreCase(cardName)) {
						CardData c = bz.remove(i);
						(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(c);
						logEntry(cardName + " Break Zone → " + (isP1 ? "P1's" : "P2's") + " hand");
						if (isP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
						else      { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
						mw.notifyCardsAddedToHandFromBreakZone(isP1);
						mw.noteAddedToHand(c, isP1, true);
						return;
					}
				}
				logEntry("[Warning] returnNamedCardToYourHand: \"" + cardName + "\" not found on field or Break Zone");
			}

			@Override public void removeFromBattle(String cardName) {
				// The user's own card first: the other player may have one of the same name in play.
				for (boolean side : new boolean[] { isP1, !isP1 })
					for (CardData c : mw.playerForwardCards(side))
						if (c.name().equalsIgnoreCase(cardName)) {
							mw.escapedFromBattle.add(c);
							return;
						}
				logEntry("[Warning] removeFromBattle: \"" + cardName + "\" not found on field");
			}

			@Override public void takeExtraTurnThenLose() {
				logEntry("Effect: Take 1 more turn — you will lose at the end of that turn");
				mw.p1ExtraTurnThenLose = true;
			}

			@Override public boolean isNamedCardOnField(String name) {
				return Stream.concat(mw.fieldCards(true).stream(), mw.fieldCards(false).stream())
						.anyMatch(c -> CardFilters.meetsCardNameFilter(c, name));
			}

			@Override public void causeOpponentToLose() {
				mw.playerLoses(!isP1, isP1 ? "Opponent Loses — You Win!" : "Opponent Loses — You Lose!");
			}

			@Override public void scheduleAtEndOfControllerNextTurn(Consumer<GameContext> effect) {
				// Adds a wrapper to endOfTurnEffects. When the current END phase fires that wrapper,
				// it inserts the real effect into scheduledForP1/P2EndTurn AFTER that list was already
				// cleared, so the real effect survives until the controller's next END phase.
				Consumer<GameContext> later = followingOwnCard(effect);
				mw.endOfTurnEffects.add(outerCtx ->
					(isP1 ? mw.scheduledForP1EndTurn : mw.scheduledForP2EndTurn).add(later));
			}


	// =========================================================================================
	// Draw and discard
	// =========================================================================================
			@Override public void drawCards(int count) {
				mw.drawCardsForPlayer(isP1, count);
			}

			// Fizzles when it could not discard everything it was told to, which is what every
			// filtered sibling here already does — selfDiscardByType, …ByJob and …ByElement all
			// mark the effect fizzled on an empty-handed discard, and only this unfiltered form
			// did not. That left "discard 1 card from your hand. If you do so, draw 2 cards."
			// (16-015H Morrow) drawing on an empty hand: effectProgress starts true and nothing
			// here ever cleared it, so the "if you do so" gate was open however the discard went.
			//
			// Short of the count is treated as not having done it. No printing tells anyone to
			// discard more than 1 under an "if you do so", so this reading and "discarded none"
			// agree everywhere in the corpus; it is the sentence, not a card, that decides it.
			@Override public void selfDiscard(int count) {
				// Not "up to" — this is an instruction.
				int discarded = discardOwnHandCards(isP1, handIndices(isP1), count, false, "discard", "").size();
				if (discarded < count) markEffectFizzled();
			}

			/** Every index in {@code seatIsP1}'s hand. */
			private List<Integer> handIndices(boolean seatIsP1) {
				List<Integer> all = new ArrayList<>();
				for (int i = 0; i < mw.playerHand(seatIsP1).size(); i++) all.add(i);
				return all;
			}

			/** How many of the opponent's Forwards {@code damage} each would break, whoever takes it for them. */
			int opposingForwardsBrokenBy(int damage) {
				int n = 0;
				for (int i = 0; i < mw.playerForwardCards(!isP1).size(); i++)
					if (mw.damageResolver.breaksTaker(new ForwardTarget(!isP1, i, ForwardTarget.CardZone.FORWARD), damage)) n++;
				return n;
			}

			@Override public int mayDiscardAnyNumberFromHand(int aiCap) {
				List<CardData> hand = mw.playerHand(isP1);
				List<Integer> all = handIndices(isP1);
				if (all.isEmpty()) return 0;
				// "Any number" includes none, so declining is discarding nothing — CPUOptional's call.
				BooleanSupplier cpuDiscards = CPUOptional.ask(CPUOptional.Cost.DISCARD,
						"Discard any number of cards", () -> true, this::logEntry);
				List<Integer> picks = mw.selectOwnHandCards(isP1, all, all.size(),
						"Waiting for your opponent to choose cards to discard...",
						() -> askOwnHandCards(hand, all, all.size(), true, "discard"),
						() -> cpuDiscards.getAsBoolean()
								? worstHandCards(hand, all, Math.min(Math.max(aiCap, 0), hand.size())) : List.of());
				return mw.discardFromHand(isP1, picks, "").size();
			}

			/**
			 * The seat at {@code seatIsP1} discards 1 card from their hand that {@code matches}
			 * admits, and the card is returned; {@code null} when they hold none. The picker shows
			 * the whole hand with the eligible cards lit, and cannot be dismissed — a player reaching
			 * it has already committed. The AI throws away the least valuable eligible card.
			 *
			 * @param label names the kind of card in the picker — "Summon", "Job Knight"
			 */
			private CardData discardOneMatching(boolean seatIsP1, Predicate<CardData> matches, String label) {
				List<CardData> hand = mw.playerHand(seatIsP1);
				List<Integer> eligible = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++) if (matches.test(hand.get(i))) eligible.add(i);
				if (eligible.isEmpty()) return null;
				List<Integer> picks = mw.selectOwnHandCards(seatIsP1, eligible, 1,
						"Waiting for your opponent to choose a card to discard...",
						() -> {
							List<Integer> out = new ArrayList<>();
							shufflingway.dialog.HandPickDialog.showDiscardByType(mw.frame, hand, eligible, label,
									mw::showZoomAt, mw::hideZoom, out::add);
							return out;
						},
						() -> worstHandCards(hand, eligible, 1));
				List<CardData> gone = mw.discardFromHand(seatIsP1, picks, "");
				return gone.isEmpty() ? null : gone.get(0);
			}

			@Override public void selfDiscardByType(String cardType) {
				if (!discardOneFromHandByType(cardType)) markEffectFizzled();
			}

			@Override public void mayDiscardCardOfTypeFromHandOrElse(String cardType,
					java.util.function.Consumer<GameContext> ifDiscarded,
					java.util.function.Consumer<GameContext> ifNot) {
				// No markEffectFizzled() here, unlike selfDiscardByType: declining is not a dead
				// end for these cards, it is the branch ifNot spells out.
				List<ForwardTarget> harmed = optionalHarmAdvice;
				optionalHarmAdvice = null;
				BooleanSupplier cpuWants = () -> harmed == null || harmed.stream().anyMatch(t -> t.isP1() != isP1);
				if (offerDiscardOfType(cardType, takeOptionalDamageAdvice(), cpuWants)) ifDiscarded.accept(this);
				else                                                                    ifNot.accept(this);
			}

			@Override public void adviseOptionalHarm(List<ForwardTarget> chosen) { optionalHarmAdvice = List.copyOf(chosen); }

			@Override public void discardCardOfTypeFromHandThenIfDidSo(String cardType,
					java.util.function.Consumer<GameContext> ifDiscarded) {
				// Straight to the picker, skipping offerDiscardOfType's "Discard / Pass" prompt:
				// this printing gives no such choice. Everything below that — what counts as a
				// discard, and what the AI throws away — is the shared helper's, unchanged.
				if (discardOneFromHandByType(cardType)) ifDiscarded.accept(this);
				else                                    markEffectFizzled();
			}

			/**
			 * Puts one optional discard of a card matching {@code cardType} to the ability user and
			 * reports whether one happened.
			 *
			 * <p>The offer comes first and the picker second, which is the shape the picker is
			 * built for: {@code HandPickDialog}'s chooser has no Pass button and cannot be
			 * dismissed, precisely because the player is taken to have committed by accepting a
			 * "you may?" prompt. Reaching it without that prompt is what left 1-190S Bahamut Fury's
			 * "You may discard 1 card from your hand" with no way to decline — P1 was shown a modal
			 * that only closes by discarding, so the "If not, deal it 5000 damage" branch could
			 * never be taken.
			 *
			 * <p>Eligibility is checked before the offer so a player holding nothing is not asked a
			 * question with one answer.
			 *
			 * <p>The AI weighs {@code advice} when the caller has some (the damage the discard adds), and
			 * otherwise accepts whenever {@code cpuWants} holds.
			 */
			private boolean offerDiscardOfType(String cardType, OptionalDamage advice, BooleanSupplier cpuWants) {
				List<CardData> hand = mw.playerHand(isP1);
				boolean anyEligible = hand.stream().anyMatch(c -> matchesDiscardType(c, cardType));
				if (!anyEligible) {
					logEntry("[Effect] No " + cardType + " in hand — optional discard skipped");
					return false;
				}
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				boolean taken = advice == null ? offerOptionalDiscard("Discard 1 " + cardType + " from hand?", cpuWants)
						: mayDoAdvised(CPUOptional.Cost.DISCARD, src + " — Discard 1 " + cardType + " from hand?",
								"You May Discard", "Discard", "Pass", () -> true, advice, () -> true);
				if (!taken) {
					logEntry("[Effect] Declined to discard a " + cardType);
					return false;
				}
				return discardOneFromHandByType(cardType);
			}

			/**
			 * Asks this context's player whether to take up an optional discard — the "you may?" that
			 * comes before the picker, which cannot itself be declined. The AI accepts when
			 * {@code cpuWants} holds.
			 */
			private boolean offerOptionalDiscard(String question, BooleanSupplier cpuWants) {
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				return mw.decideYesNo(isP1, "Waiting for your opponent to decide whether to discard...",
						() -> mw.showEffectOptionDialog(src + " — " + question,
								"You May Discard", new Object[]{"Discard", "Pass"}) == 0,
						CPUOptional.ask(CPUOptional.Cost.DISCARD, src + " — " + question, cpuWants, this::logEntry));
			}

			/**
			 * Discards 1 card matching {@code cardType} ({@code "card"} for any) from this context's
			 * player's hand, and reports whether one actually went to the Break Zone. Shared by the
			 * methods above so they cannot drift in what counts as a discard.
			 */
			private boolean discardOneFromHandByType(String cardType) {
				return discardOneMatching(isP1, c -> matchesDiscardType(c, cardType), cardType) != null;
			}

			@Override public void selfDiscardByJob(String jobName) {
				if (discardOneMatching(isP1, c -> CardFilters.meetsJobFilter(c, jobName), "Job " + jobName) == null)
					markEffectFizzled();
			}

			@Override public void mayDiscardCardOfJobFromHand(String jobName) {
				List<CardData> hand = mw.playerHand(isP1);
				boolean anyEligible = hand.stream().anyMatch(c -> CardFilters.meetsJobFilter(c, jobName));
				if (!anyEligible) {
					logEntry("[Effect] No Job " + jobName + " in hand — optional discard skipped");
					markEffectFizzled();
					return;
				}
				if (!offerOptionalDiscard("Discard 1 Job " + jobName + " from hand?", () -> true)) {
					logEntry("[Effect] Declined to discard a Job " + jobName);
					markEffectFizzled();
					return;
				}
				// The pick itself is no longer optional — the offer has been accepted.
				selfDiscardByJob(jobName);
			}

			@Override public void selfDiscardByElement(String element) {
				if (discardOneMatching(isP1, c -> c.containsElement(element), element + " card") == null)
					markEffectFizzled();
			}

			@Override public void mayRevealCardByElementFromHand(String element) {
				List<CardData> hand = mw.playerHand(isP1);
				if (hand.stream().noneMatch(c -> c.containsElement(element))) { markEffectFizzled(); return; }
				List<Integer> eligible = new ArrayList<>();
				for (int i = 0; i < hand.size(); i++) if (hand.get(i).containsElement(element)) eligible.add(i);
				// Only whether a card was shown matters to the effect, but which one crosses too: the
				// card is public once shown, and both fans draw it. Nothing chosen is a pass. The AI
				// always shows one.
				List<Integer> shown = mw.decide(PlayerChoice.by(isP1, ChoiceKind.REVEAL_HAND)
						.prompting("Waiting for your opponent to decide whether to reveal a card...")
						.locally(() -> {
							int i = mw.showRevealByElementFromHandDialog(element);
							return i < 0 ? List.of() : List.of(i);
						})
						.byCpu(() -> List.of(eligible.get(0)))
						.legalWhen(a -> a.size() <= 1 && eligible.containsAll(a),
								"only one " + element + " card in their hand can be revealed here"));
				if (shown.isEmpty()) { markEffectFizzled(); return; }
				CardData card = hand.get(shown.get(0));
				logEntry((isP1 ? "" : "[P2] ") + "Reveals " + card.name() + " (" + element + ") from hand");
				mw.noteShownInHand(isP1, List.of(card));
			}


	// =========================================================================================
	// Optional payments and "you may" prompts
	// =========================================================================================
			@Override public void adviseOptionalDamage(List<ForwardTarget> chosen, String chooseText, int ifDone, int ifNot) {
				optionalDamageAdvice = new OptionalDamage(chosen, chooseText, ifDone, ifNot);
			}

			/** The advice for the offer about to be made, taken so it cannot reach a later one. */
			private OptionalDamage takeOptionalDamageAdvice() {
				OptionalDamage advice = optionalDamageAdvice;
				optionalDamageAdvice = null;
				return advice;
			}

			/**
			 * {@link #mayDo}, answered for the CPU on {@code advice} when there is any: it pays — when
			 * {@code canPay} — unless the damage bought breaks no opposing Forward that declining
			 * would not ({@link #optionalDamageIdle}). Without advice, {@code cpuAnswer} as ever.
			 */
			private boolean mayDoAdvised(CPUOptional.Cost cost, String question, String title, String yes, String no,
					BooleanSupplier cpuAnswer, OptionalDamage advice, BooleanSupplier canPay) {
				if (advice == null) return mayDo(cost, question, title, yes, no, cpuAnswer);
				CPUOptional.Offer offer = new CPUOptional.Offer(cost, question, 0, 0, 0, canPay);
				return mw.decideYesNo(isP1, "Waiting for your opponent: " + question,
						() -> mw.showEffectOptionDialog(question, title, new Object[]{yes, no}) == 0,
						CPUOptional.ask(offer, () -> new CPUOptional.Board(
								(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size(),
								(isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size(),
								mw.cannotLoseTheGame(isP1), optionalDamageIdle(advice)), this::logEntry));
			}

			/**
			 * Why the damage an optional price buys is not worth it, or {@code null} when it is: it
			 * breaks no opposing Forward it can reach, or that takes the damage of one it can — printed
			 * damage against power left — or every one it would break, declining breaks too.
			 */
			private String optionalDamageIdle(OptionalDamage advice) {
				List<ForwardTarget> reach;
				if (advice.chosen() != null) {
					reach = advice.chosen();
				} else {
					TargetSpec spec = ActionResolver.targetSpec(advice.chooseText(), mw.currentAbilitySource);
					reach = spec == null || spec.zone() != null ? List.of()
							: mw.eligibleChoiceTargets(spec, mw.currentAbilitySource, isP1, mw.currentAbilityIsSpecial);
				}
				// A Forward the damage already on it dooms is going to the Break Zone whatever is paid:
				// mid-resolution it is still on the field, which is when a replay is offered.
				List<ForwardTarget> theirs = reach.stream()
						.filter(t -> t.isP1() != isP1 && (t.zone() == ForwardTarget.CardZone.FORWARD
								|| t.zone() == ForwardTarget.CardZone.MONSTER))
						.filter(t -> !mw.damageResolver.breaksTaker(t, 0))
						.toList();
				if (theirs.isEmpty()) return "no opposing Forward for its damage to reach";
				Predicate<ForwardTarget> brokenByIt = t -> mw.damageResolver.breaksTaker(t, advice.ifDone());
				if (theirs.stream().noneMatch(brokenByIt)) return "its damage would break no opposing Forward";
				if (advice.ifNot() > 0 && theirs.stream().filter(brokenByIt)
						.allMatch(t -> mw.damageResolver.breaksTaker(t, advice.ifNot())))
					return advice.ifNot() + " damage already breaks what " + advice.ifDone() + " would";
				return null;
			}

			@Override public void mayPayToReplayAbility(String element, java.util.function.Consumer<GameContext> replayAction) {
				OptionalDamage advice = takeOptionalDamageAdvice();
				String label = "Pay 《" + element + "》 to use this ability again?";
				String src   = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				Map<String, Integer> needs = element != null ? Map.of(element, 1) : Map.of();
				if (!mayDoAdvised(CPUOptional.Cost.CP, src + " — " + label, "Replay Ability", "Pay", "Pass", () -> {
					logEntry("[P2 AI] Passes on ability replay (pay 《" + element + "》)");
					return false;
				}, advice, () -> mw.autoAbilityTriggers.aiPlanCp(isP1, 1, needs, null, true) != null)) {
					logEntry("Replay: declined to pay 《" + element + "》"); return;
				}
				mw.autoAbilityTriggers.showAutoAbilityPaymentDialog(src + " (replay)", 1, 1, isP1, 0,
						element != null ? Map.of(element, 1) : Map.of(), paid -> {
					if (paid >= 1) { logEntry("Replay: paid 《" + element + "》 — using ability again"); replayAction.accept(this); }
				}, null);
			}

			@Override public void mayPayElementCpToEffect(String element, int count,
					java.util.function.Consumer<GameContext> onPay) {
				mayPayElementAndGenericCpToEffect(element, count, 0, onPay);
			}

			@Override public void mayPayElementAndGenericCpToEffect(String element, int count, int generic,
					java.util.function.Consumer<GameContext> onPay) {
				final int elementCp = Math.max(1, count);
				final int need = elementCp + Math.max(0, generic);
				String cost = ("《" + element + "》").repeat(elementCp) + (generic > 0 ? "《" + generic + "》" : "");
				Map<String, Integer> elementNeeds = Map.of(element, elementCp);
				String src    = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				String label  = "Pay " + cost + "?";
				// The AI pays whenever it can cover the whole cost.
				if (!mayDo(CPUOptional.Cost.CP, src + " — " + label, "Optional Cost", "Pay", "Pass",
						() -> mw.autoAbilityTriggers.aiPlanCp(isP1, need, elementNeeds, null, true) != null)) {
					logEntry("Optional pay: declined " + cost);
					return;
				}
				mw.autoAbilityTriggers.showAutoAbilityPaymentDialog(src, need, need, isP1, 0, elementNeeds, paid -> {
					if (paid >= need) { logEntry("Optional pay: paid " + cost + " — applying effect"); onPay.accept(this); }
				}, null);
			}

			/**
			 * Puts a "you may" to this context's player as a two-button dialog, answered under
			 * {@link ChoiceKind#MAY}; {@code yes} is the button that takes it up.
			 *
			 * @param cost      what taking it up costs, for {@link CPUOptional}
			 * @param cpuAnswer whether the AI takes it up, which {@link CPUOptional} weighs
			 */
			private boolean mayDo(CPUOptional.Cost cost, String question, String title, String yes, String no,
					BooleanSupplier cpuAnswer) {
				return mw.decideYesNo(isP1, "Waiting for your opponent: " + question,
						() -> mw.showEffectOptionDialog(question, title, new Object[]{yes, no}) == 0,
						CPUOptional.ask(cost, question, cpuAnswer, this::logEntry));
			}

			@Override public void mayPayCostOrElse(int cp, String element, int crystals, Runnable onNotPaid) {
				String src  = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				String cost = crystals > 0 ? "《C》" + (crystals > 1 ? " ×" + crystals : "")
						: element != null ? "《" + element + "》" : "《" + cp + "》";

				if (!mw.canPayOptionalCost(isP1, cp, element, crystals)) {
					logEntry((isP1 ? "" : "[P2] ") + src + " — cannot pay " + cost + "; effect applies");
					onNotPaid.run();
					return;
				}

				// Every printed consequence (self-break, self-damage, discard) costs the AI more than
				// the cost itself, so it pays whenever it can.
				if (!mayDo(CPUOptional.Cost.CP, src + " — pay " + cost + "?", "Optional Cost", "Pay", "Decline", () -> true)) {
					logEntry(src + " — declined to pay " + cost + "; effect applies");
					onNotPaid.run();
					return;
				}
				if (payOptionalCost(src, cp, element, crystals, null)) {
					logEntry((isP1 ? "" : "[P2] ") + src + " — paid " + cost);
				} else {
					logEntry((isP1 ? "" : "[P2] ") + src + " — did not pay " + cost + "; effect applies");
					onNotPaid.run();
				}
			}

			/**
			 * Pays the optional cost this context's player has just agreed to: the Crystals outright,
			 * or the CP through the routed payment. Reports whether it was paid in full.
			 *
			 * @param keep a card the AI must not spend on the CP — the payoff needs it — or null
			 */
			private boolean payOptionalCost(String src, int cp, String element, int crystals, CardData keep) {
				if (crystals > 0) {
					mw.playerSpendCrystals(isP1, crystals);
					mw.refreshCrystalDisplays();
					return true;
				}
				int need = element != null ? 1 : cp;
				Map<String, Integer> needs = element != null ? Map.of(element, 1) : Map.of();
				boolean[] paidInFull = { false };
				// Short of the whole cost the AI pays nothing: a cost it cannot meet buys nothing.
				mw.autoAbilityTriggers.payCpAtResolution(src, need, need, isP1, 0, needs, null,
						() -> mw.autoAbilityTriggers.aiPlanCp(isP1, need, needs,
								keep == null ? null : c -> c != keep, true),
						paid -> paidInFull[0] = paid >= need, null);
				return paidInFull[0];
			}

			@Override public void mayPayCostToEffect(int cp, String element, int crystals,
					java.util.function.Consumer<GameContext> onPay) {
				mayPayCostToEffect(cp, element, crystals, onPay, null);
			}

			@Override public void mayPayCostToEffect(int cp, String element, int crystals,
					java.util.function.Consumer<GameContext> onPay, CardData keep) {
				String src  = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				String cost = crystals > 0 ? "《C》" + (crystals > 1 ? " ×" + crystals : "")
						: element != null ? "《" + element + "》" : "《" + cp + "》";

				if (!mw.canPayOptionalCost(isP1, cp, element, crystals)) {
					logEntry((isP1 ? "" : "[P2] ") + src + " — cannot pay " + cost + "; effect skipped");
					return;
				}

				// The payment buys a strictly positive effect, so the AI takes it when it can and it finds
				// something to act on — and a card the payoff needs is not paid away for the CP; short
				// without it, it pays nothing.
				String payoff = doSoPayoffAdvice;
				CardData source = mw.currentAbilitySource;
				if (!mayDo(CPUOptional.Cost.CP, src + " — pay " + cost + "?", "Optional Cost", "Pay", "Decline",
						() -> source == null || mw.autoAbilityTriggers.nothingToActOn(payoff, source, isP1) == null
								&& !(crystals > 0 && Boolean.FALSE.equals(mw.autoAbilityTriggers.sacrificedDamageFinishes(payoff, source, isP1, null))))) {
					logEntry(src + " — declined to pay " + cost + "; effect skipped");
					return;
				}
				if (payOptionalCost(src, cp, element, crystals, keep)) {
					logEntry((isP1 ? "" : "[P2] ") + src + " — paid " + cost);
					onPay.accept(this);
				} else {
					logEntry((isP1 ? "" : "[P2] ") + src + " — did not pay " + cost + "; effect skipped");
				}
			}

			@Override public void breakAfterCombatAndDealNoDamage(CardData source) {
				if (source == null) return;
				mw.dealsNoCombatDamageSet.add(source);
				mw.breakAfterCombatSet.add(source);
				logEntry((isP1 ? "" : "[P2] ") + source.name()
						+ " deals no damage this battle and breaks once it ends");
			}

			@Override public void opponentMayPayToPreventAction(int cost, Runnable onNotPaid) {
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				String label = src + " — pay 《" + cost + "》 to prevent its effect";
				int[] paidHolder = {-1};
				mw.autoAbilityTriggers.showAutoAbilityPaymentDialog(label, cost, cost, !isP1, 0,
						paid -> paidHolder[0] = paid, null);
				if (paidHolder[0] < cost) {
					logEntry("Effect: opponent declined to pay 《" + cost + "》 — effect applies");
					onNotPaid.run();
				} else {
					logEntry("Effect: opponent paid 《" + cost + "》 — effect prevented");
				}
			}

			@Override public void mayDullActiveCardToReplayAbility(String cardName, java.util.function.Consumer<GameContext> replayAction) {
				OptionalDamage advice = takeOptionalDamageAdvice();
				// Find an active card of that name on the ability user's side
				List<CardData>  fwds      = mw.playerForwardCards(isP1);
				List<CardState> fwdStates = isP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
				int fwdIdx = -1;
				for (int i = 0; i < fwds.size(); i++) {
					if (CardFilters.meetsCardNameFilter(fwds.get(i), cardName)
							&& fwdStates.get(i) == CardState.ACTIVE) { fwdIdx = i; break; }
				}
				CardData[]  bkps      = mw.playerBackupCards(isP1);
				CardState[] bkpStates = mw.playerBackupStates(isP1);
				int bkpIdx = -1;
				if (fwdIdx < 0) {
					for (int i = 0; i < bkps.length; i++) {
						if (bkps[i] != null && CardFilters.meetsCardNameFilter(bkps[i], cardName)
								&& bkpStates[i] == CardState.ACTIVE) { bkpIdx = i; break; }
					}
				}
				if (fwdIdx < 0 && bkpIdx < 0) {
					logEntry("Replay: no active " + cardName + " on field — offer skipped");
					return;
				}
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				if (!mayDoAdvised(CPUOptional.Cost.DULL, src + " — Dull active " + cardName + " to use this ability again?",
						"Replay Ability", "Dull", "Pass", () -> {
							logEntry("[P2 AI] Passes on ability replay (dull " + cardName + ")");
							return false;
						}, advice, () -> true)) { logEntry("Replay: declined to dull " + cardName); return; }
				if (fwdIdx >= 0) {
					if (isP1) dullP1Forward(fwdIdx); else dullP2Forward(fwdIdx);
				} else {
					bkpStates[bkpIdx] = CardState.DULL;
					if (isP1) mw.refreshP1BackupSlot(bkpIdx); else mw.refreshP2BackupSlot(bkpIdx);
				}
				logEntry("Replay: dulled " + cardName + " — using ability again");
				replayAction.accept(this);
			}

			@Override public void mayDiscardCardNameToReplayAbility(String cardName, java.util.function.Consumer<GameContext> replayAction) {
				OptionalDamage advice = takeOptionalDamageAdvice();
				List<CardData> hand = mw.playerHand(isP1);
				int handIdx = -1;
				for (int i = 0; i < hand.size(); i++) {
					if (hand.get(i).name().equalsIgnoreCase(cardName)) { handIdx = i; break; }
				}
				if (handIdx < 0) { logEntry("Replay: no " + cardName + " in hand — offer skipped"); return; }
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				if (!mayDoAdvised(CPUOptional.Cost.DISCARD, src + " — Discard " + cardName + " from hand to use this ability again?",
						"Replay Ability", "Discard", "Pass", () -> {
							logEntry("[P2 AI] Passes on ability replay (discard " + cardName + ")");
							return false;
						}, advice, () -> true)) { logEntry("Replay: declined to discard " + cardName); return; }
				mw.discardFromHand(isP1, List.of(handIdx), " (replay)");
				logEntry("Replay: using ability again");
				replayAction.accept(this);
			}

			@Override public void mayDiscardCardNameFromHandOrElse(String cardName,
					java.util.function.Consumer<GameContext> ifDiscarded,
					java.util.function.Consumer<GameContext> ifNot) {
				OptionalDamage advice = takeOptionalDamageAdvice();
				List<CardData> hand = mw.playerHand(isP1);
				int handIdx = -1;
				for (int i = 0; i < hand.size(); i++) {
					if (hand.get(i).name().equalsIgnoreCase(cardName)) { handIdx = i; break; }
				}
				if (handIdx < 0) { logEntry("[Effect] No " + cardName + " in hand — optional discard skipped"); ifNot.accept(this); return; }
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				if (!mayDoAdvised(CPUOptional.Cost.DISCARD, src + " — Discard " + cardName + " from hand?", "You May Discard", "Discard", "Pass", () -> {
					logEntry("[P2 AI] Passes on optional discard of " + cardName);
					return false;
				}, advice, () -> true)) { logEntry("[Effect] Declined to discard " + cardName); ifNot.accept(this); return; }
				mw.discardFromHand(isP1, List.of(handIdx), "");
				ifDiscarded.accept(this);
			}

			@Override public void putOwnTypeToBzThenDoSo(int count, String type,
					java.util.function.Consumer<GameContext> whenDoSo) {
				List<ForwardTarget> eligible = mw.autoAbilityTriggers.ownFieldCardsOfType(type, isP1);
				if (eligible.size() < count) {
					logEntry("[Effect] Not enough " + type + "s to put into the Break Zone — nothing happens");
					return;
				}
				List<ForwardTarget> picks = eligible.size() == count ? eligible   // no choice to make
						: mw.selectOwnFieldTargets(isP1, eligible, count, false,
								"Put " + count + " " + type + "(s) into the Break Zone",
								"Waiting for your opponent to choose what to put into the Break Zone...",
								// The AI already accepted the ability; what is left is which cards to
								// spend, and the cheapest are the ones it wants back least.
								() -> cheapestOf(eligible, count));
				if (picks == null || picks.size() < count) {
					logEntry("[Effect] Break Zone cost cancelled — nothing happens");
					return;
				}
				mw.applyTargetsHighestIndexFirst(picks, this::breakTarget);
				whenDoSo.accept(this);
			}

			@Override public void mayPayWithOwnFieldCardThenDoSo(java.util.function.Predicate<CardData> eligible,
					boolean returnToHand, String what, Runnable whenDoSo) {
				List<ForwardTarget> candidates = new ArrayList<>();
				List<CardData> fwds = mw.playerForwardCards(isP1);
				for (int i = 0; i < fwds.size(); i++)
					if (eligible.test(fwds.get(i))) candidates.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
				CardData[] bkps = mw.playerBackupCards(isP1);
				for (int i = 0; i < bkps.length; i++)
					if (bkps[i] != null && eligible.test(bkps[i]))
						candidates.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				for (int i = 0; i < mons.size(); i++)
					if (eligible.test(mons.get(i))) candidates.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
				if (candidates.isEmpty()) {
					logEntry("[Effect] No " + what + " to pay with — nothing happens");
					markEffectFizzled();
					return;
				}
				// "You may", so the pick is "up to" 1 and none declines. The AI pays with the card it
				// will miss least, when CPUOptional takes the offer.
				String offer = (returnToHand ? "You may return " : "You may put ") + what
						+ (returnToHand ? " to its owner's hand" : " into the Break Zone");
				BooleanSupplier cpuPays = CPUOptional.ask(
						returnToHand ? CPUOptional.Cost.RETURN_TO_HAND : CPUOptional.Cost.SACRIFICE_OTHER,
						offer, () -> true, this::logEntry);
				List<ForwardTarget> picks = mw.selectOwnFieldTargets(isP1, candidates, 1, true, offer,
						"Waiting for your opponent to choose what to pay with...",
						() -> cpuPays.getAsBoolean() ? cheapestOf(candidates, 1) : List.of());
				ForwardTarget pick = picks.isEmpty() ? null : picks.get(0);
				if (pick == null) {
					logEntry("[Effect] Declined to pay — nothing happens");
					markEffectFizzled();
					return;
				}
				if (!returnToHand) forceTargetToBreakZone(pick);
				else switch (pick.zone()) {
					case FORWARD -> { if (isP1) returnP1ForwardToHand(pick.idx()); else returnP2ForwardToHand(pick.idx()); }
					case BACKUP  -> { if (isP1) returnP1BackupToHand(pick.idx());  else returnP2BackupToHand(pick.idx()); }
					case MONSTER -> { if (isP1) returnP1MonsterToHand(pick.idx()); else returnP2MonsterToHand(pick.idx()); }
					default      -> { }
				}
				whenDoSo.run();
			}

			@Override public int putAnyNumberOfOwnCharactersToBz(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, String what) {
				List<ForwardTarget> eligible = new ArrayList<>();
				if (inclForwards) {
					List<CardData> fwds = mw.playerForwardCards(isP1);
					for (int i = 0; i < fwds.size(); i++)
						eligible.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
				}
				if (inclBackups) {
					CardData[] bkps = mw.playerBackupCards(isP1);
					for (int i = 0; i < bkps.length; i++)
						if (bkps[i] != null)
							eligible.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP));
				}
				if (inclMonsters) {
					List<CardData> mons = mw.playerMonsterCards(isP1);
					for (int i = 0; i < mons.size(); i++)
						eligible.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER));
				}
				if (eligible.isEmpty()) {
					logEntry("[Effect] No " + what + " to put into the Break Zone");
					return 0;
				}

				// upTo, with the whole eligible board as the ceiling: "any number" spans none through
				// all of them, so unlike a counted selection this must never auto-pick — a board
				// that happens to be small is still the player's choice to spend.
				List<ForwardTarget> picks = mw.selectOwnFieldTargets(isP1, eligible, eligible.size(), true,
						"Put any number of " + what + " into the Break Zone",
						"Waiting for your opponent to choose what to put into the Break Zone...",
						() -> {
							// The AI has already accepted the trigger's "you may"; what is left is how
							// many to spend. Each costs the opponent the cheapest Forward they have left,
							// theirs being the selection, and a card from their hand. Cheapest first, up to
							// the first that costs more than it takes.
							List<ForwardTarget> byCost = new ArrayList<>(eligible);
							CardData src = mw.currentAbilitySource;
							// The carrier is itself eligible, and it has just arrived: spending the card
							// that bought the effect to pay for the effect is never what the AI wants.
							if (src != null) byCost.removeIf(t -> cardAtTarget(t) == src);
							List<ForwardTarget> mine = cheapestOf(byCost, byCost.size());
							int[] theirs = mw.playerForwardCards(!isP1).stream().mapToInt(CardData::cost).sorted().toArray();
							int cards = mw.playerHand(!isP1).size(), n = 0;
							while (n < mine.size() && n < theirs.length
									&& cardAtTarget(mine.get(n)).cost() <= theirs[n] + (n < cards ? CPUOptional.CARD_IN_CP : 0)) n++;
							return mine.subList(0, n);
						});
				if (picks.isEmpty()) {
					logEntry("[Effect] Nothing put into the Break Zone");
					return 0;
				}
				logEntry("[Effect] Puts " + picks.size() + " " + what + " into the Break Zone");
				mw.applyTargetsHighestIndexFirst(picks, this::forceTargetToBreakZone);
				return picks.size();
			}

			/** The {@code count} cheapest of {@code targets} — what the AI gives up when it pays with its own cards. */
			private List<ForwardTarget> cheapestOf(List<ForwardTarget> targets, int count) {
				List<ForwardTarget> byCost = new ArrayList<>(targets);
				byCost.sort(Comparator.comparingInt(
						t -> { CardData c = cardAtTarget(t); return c == null ? 0 : c.cost(); }));
				return List.copyOf(byCost.subList(0, Math.min(count, byCost.size())));
			}

			@Override public void mayBreakSourceWhenDoSo(CardData source, java.util.function.Consumer<GameContext> whenDoSo) {
				String title = (mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : source.name());
				if (!mayDo(CPUOptional.Cost.SACRIFICE_SELF, title + " — Put " + source.name() + " into the Break Zone?", "You May", "Break", "Pass", () -> {
					logEntry("[P2 AI] Passes on optional break of " + source.name());
					return false;
				})) { logEntry("[Effect] Declined to break " + source.name()); return; }
				logEntry("[Effect] " + source.name() + " → Break Zone (by choice)");
				putSourceIntoBreakZone(source);
				whenDoSo.accept(this);
			}

			@Override public void revealElementCardFromHandDraw(String element, int drawCount) {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<CardData> eligible = hand.stream()
						.filter(c -> c.containsElement(element))
						.collect(Collectors.toList());
				if (eligible.isEmpty()) { logEntry("[Effect] No " + element + " card in hand — fizzle"); return; }
				// Which card is shown changes nothing but the log, but the answer still crosses so
				// both logs name the same one.
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				int pick = eligible.size() == 1 ? 0 : mw.decideOption(isP1, eligible.size(),
						"Waiting for your opponent to reveal a card...",
						() -> {
							Object[] names = eligible.stream().map(CardData::name).toArray();
							int p = mw.showEffectOptionDialog(src + " — Choose " + element + " card to reveal:", "Reveal", names);
							return Math.max(0, Math.min(p, eligible.size() - 1));
						},
						() -> 0);
				CardData toReveal = eligible.get(Math.max(0, pick));
				logEntry("[Effect] Reveals " + toReveal.name() + " from hand");
				mw.noteShownInHand(isP1, List.of(toReveal));
				drawCards(drawCount);
			}

			@Override public void playerMayDoEffect(String prompt, java.util.function.Consumer<GameContext> effect) {
				String src = mw.currentAbilitySource != null ? mw.currentAbilitySource.name() : "Ability";
				if (!mayDo(CPUOptional.costOfPrompt(prompt, mw.currentAbilitySource), src + " — " + prompt, "You May", "OK", "Decline", () -> {
					logEntry("[P2 AI] Auto-accepts: " + prompt);
					return true;
				})) { declinedMay(prompt); return; }
				effect.accept(this);
			}

			/**
			 * A declined "you may" did nothing, so an enclosing "If you do so, …" must not run its
			 * payoff: 5-067R Miounne's draw used to follow a declined return, the choice before it
			 * having counted as progress.
			 */
			private void declinedMay(String prompt) {
				logEntry("[Effect] Declined: " + prompt);
				markEffectFizzled();
			}

			@Override public void playerMayDoEffectOn(String prompt, List<ForwardTarget> chosen, String buys,
					java.util.function.Consumer<GameContext> effect) {
				CardData source = mw.currentAbilitySource;
				String question = (source != null ? source.name() : "Ability") + " — " + prompt;
				CPUOptional.Offer offer = new CPUOptional.Offer(CPUOptional.costOfPrompt(prompt, source), question,
						0, 0, 0, () -> {
							logEntry("[P2 AI] Auto-accepts: " + prompt);
							return true;
						});
				boolean taken = mw.decideYesNo(isP1, "Waiting for your opponent: " + question,
						() -> mw.showEffectOptionDialog(question, "You May", new Object[]{"OK", "Decline"}) == 0,
						CPUOptional.ask(offer, () -> new CPUOptional.Board(
								(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size(),
								(isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size(),
								mw.cannotLoseTheGame(isP1),
								onlyOwnCardsGain(prompt, chosen, buys != null ? buys : doSoPayoffAdvice, source)),
								this::logEntry));
				if (!taken) { declinedMay(prompt); return; }
				effect.accept(this);
			}

			@Override public void adviseDoSoPayoff(String payoff) { doSoPayoffAdvice = payoff; }

			@Override public void adviseSearchUpgrade(List<ForwardTarget> chosen, String ifDone, String ifNot,
					Predicate<CardData> sought) {
				searchUpgradeAdvice = new SearchUpgrade(chosen, ifDone, ifNot, sought);
			}

			/** {@link #promptYouMay} for the search {@code advice} describes — see {@link GameContext#adviseSearchUpgrade}. */
			private boolean promptSearchUpgrade(String prompt, SearchUpgrade advice) {
				CardData source = mw.currentAbilitySource;
				CPUOptional.Offer offer = new CPUOptional.Offer(CPUOptional.costOfPrompt(prompt, source), prompt, 0, 0, 0,
						() -> {
							logEntry("[P2 AI] Searches: \"" + advice.ifDone() + "\" does what \"" + advice.ifNot()
									+ "\" would not");
							return true;
						});
				return askYesNo(isP1, ChoiceKind.MAY, prompt, "You May", "Waiting for your opponent: " + prompt,
						CPUOptional.ask(offer, () -> new CPUOptional.Board(
								(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).size(),
								(isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size(),
								mw.cannotLoseTheGame(isP1),
								searchUpgradeIdle(advice.chosen(), advice.ifDone(), advice.ifNot(), advice.sought())),
								this::logEntry));
			}

			/**
			 * Why paying for a search-upgrade would change nothing, or {@code null} when it would: the
			 * deck holds no card to pay with; damage the "if not" branch deals already breaks every
			 * chosen opposing Forward (29-117H Ark); a break already sticks on every one — none of them
			 * cannot be broken or has an ability that fires as it goes to the Break Zone (29-116H
			 * Madeen). Any other pair of branches cannot be weighed, and is declined.
			 */
			private String searchUpgradeIdle(List<ForwardTarget> chosen, String ifDone, String ifNot,
					Predicate<CardData> sought) {
				if ((isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).stream().noneMatch(sought))
					return "no card in its deck for the search to find";
				List<ForwardTarget> theirs = chosen.stream()
						.filter(t -> t.isP1() != isP1 && t.zone() != ForwardTarget.CardZone.BREAK_ZONE).toList();
				if (theirs.isEmpty()) return "nothing of the opponent's is chosen";
				String done = ifDone.trim().toLowerCase(Locale.ROOT);
				String not  = ifNot.trim().toLowerCase(Locale.ROOT);
				Matcher dmg = Pattern.compile("^deal\\s+(\\d+)\\s+damage\\s+to\\s+the\\s+chosen\\s+forwards?\\.?$").matcher(not);
				boolean breaks = done.matches("^break\\s+the\\s+chosen\\s+forwards?\\.?$");
				if (breaks && dmg.matches()) {
					int n = Integer.parseInt(dmg.group(1));
					return theirs.stream().allMatch(t -> mw.damageResolver.breaksAimed(t, n))
							? n + " damage already breaks every chosen Forward" : null;
				}
				if (not.matches("^break\\s+the\\s+chosen\\s+forwards?\\.?$")
						&& done.matches("^remove\\s+the\\s+chosen\\s+forwards?\\s+from\\s+the\\s+game\\.?$")) {
					boolean wontStick = theirs.stream().anyMatch(t -> {
						CardData c = mw.autoAbilityTriggers.fieldCardData(t);
						if (c == null) return false;
						if (t.zone() == ForwardTarget.CardZone.FORWARD
								&& mw.effectiveHasTrait(t.isP1(), t.idx(), CardData.Trait.CANNOT_BE_BROKEN)) return true;
						return mw.effectiveAutoAbilities(c).stream()
								.anyMatch(fa -> fa.trigger().toLowerCase(Locale.ROOT).contains("break zone"));
					});
					return wontStick ? null : "a break already sticks on every chosen Forward";
				}
				return "it cannot tell what the search is worth";
			}

			/**
			 * Why an effect on {@code chosen} would only cost the AI — "it would damage its own Cloud" —
			 * or {@code null} when it acts on an opposing card, or on the AI's own for a reason: a
			 * return that pulls a card out of the way of the opponent's Stack entry, or one that buys
			 * something that lands ({@code buys}, read as {@code AutoAbilityTriggers.nothingToActOn}
			 * reads a payoff).
			 */
			private String onlyOwnCardsGain(String prompt, List<ForwardTarget> chosen, String buys, CardData source) {
				List<CardData> own = new ArrayList<>();
				for (ForwardTarget t : chosen)
					if (t.isP1() == isP1 && t.zone() != ForwardTarget.CardZone.BREAK_ZONE) {
						CardData c = mw.autoAbilityTriggers.fieldCardData(t);
						if (c != null) own.add(c);
					}
				if (own.isEmpty()) return null;
				String names = own.stream().map(CardData::name).collect(Collectors.joining(" and "));
				String p = prompt.trim().toLowerCase(Locale.ROOT);
				if (p.startsWith("deal it")) return "it would damage its own " + names;
				if (!p.startsWith("return it")) return null;
				Set<CardData> threatened = mw.threatenedOnStack(isP1);
				if (own.stream().anyMatch(threatened::contains)) return null;
				String payoff = buys == null ? null
						: buys.trim().replaceFirst("(?i)^(?:If|When)\\s+you\\s+do\\s+so,?\\s+", "").trim();
				if (payoff != null && !payoff.isEmpty() && mw.autoAbilityTriggers.nothingToActOn(payoff, source, isP1) == null)
					return null;
				return "returning its own " + names + " neither saves it nor buys anything";
			}

			@Override public int placeUpToFromHandToBottomOfDeck(int max) {
				// The AI always cycles as many of its worst cards as it can: the returned cards go
				// under the deck before the redraw, so the deck never gets shorter.
				return placeHandCardsOnDeckBottom(max, true);
			}

			@Override public void placeFromHandToBottomOfDeck(int count) {
				placeHandCardsOnDeckBottom(count, false);
			}

			@Override public void placeFromHandOnTopOrBottomOfDeck(int count) {
				List<CardData> hand = mw.playerHand(isP1);
				int must = Math.min(count, hand.size());
				if (must == 0) return;
				List<Integer> all = handIndices(isP1);
				List<Integer> picks = mw.selectOwnHandCards(isP1, all, must,
						"Waiting for your opponent to choose cards to put on their deck...",
						() -> {
							List<Integer> out = new ArrayList<>();
							shufflingway.dialog.HandPickDialog.showHandSelect(mw.frame, hand, must,
									"put on the top or bottom of your deck", "Choose",
									mw::showZoomAt, mw::hideZoom, out::addAll);
							return out;
						},
						() -> worstHandCards(hand, all, must));
				List<Integer> descending = new ArrayList<>(picks);
				descending.sort(Collections.reverseOrder());
				List<CardData> taken = new ArrayList<>();
				for (int i : descending) taken.add(hand.remove(i));
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				for (CardData d : taken) {
					// askTopOrBottom's question, with the AI's answer turned round: this is its own
					// card, picked as its worst, and the top would hand it straight back.
					int pick = mw.decideOption(isP1, 2,
							"Waiting for your opponent to place a card on their deck...",
							() -> {
								Object[] options = { "Top", "Bottom" };
								int result = JOptionPane.showOptionDialog(mw.frame,
										"Place " + d.name() + " at the top or bottom of your deck?",
										"Choose Deck Position",
										JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE,
										null, options, options[0]);
								return result == 1 ? 1 : 0;
							},
							() -> 1);
					if (pick == 1) deck.addLast(d); else deck.addFirst(d);
					logEntry((isP1 ? "" : "[P2] ") + "Places a card at the " + (pick == 1 ? "bottom" : "top") + " of deck");
				}
				if (isP1) { mw.refreshP1HandLabel();      mw.refreshP1DeckLabel(); }
				else      { mw.refreshP2HandCountLabel(); mw.refreshP2DeckLabel(); }
			}

			/**
			 * This context's player puts {@code count} cards from their hand on the bottom of their
			 * deck — up to that many with {@code upTo}. Highest hand index goes under first, the
			 * order the dialog always placed them in. Returns how many went.
			 */
			private int placeHandCardsOnDeckBottom(int count, boolean upTo) {
				List<CardData> hand = mw.playerHand(isP1);
				int must = Math.min(count, hand.size());
				if (must == 0) return 0;
				List<Integer> all = handIndices(isP1);
				List<Integer> picks = mw.selectOwnHandCards(isP1, all, must,
						"Waiting for your opponent to choose cards to put on the bottom of their deck...",
						() -> {
							List<Integer> out = new ArrayList<>();
							shufflingway.dialog.HandPickDialog.showPlaceToBottom(mw.frame, hand, must, upTo,
									mw::showZoomAt, mw::hideZoom, out::addAll);
							return out;
						},
						() -> worstHandCards(hand, all, must));
				List<Integer> descending = new ArrayList<>(picks);
				descending.sort(Collections.reverseOrder());
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				for (int i : descending) {
					CardData d = hand.remove(i);
					deck.addLast(d);
					logEntry((isP1 ? "" : "[P2] ") + "Places " + d.name() + " at bottom of deck");
				}
				if (isP1) { mw.refreshP1HandLabel();      mw.refreshP1DeckLabel(); }
				else      { mw.refreshP2HandCountLabel(); mw.refreshP2DeckLabel(); }
				return descending.size();
			}

			@Override public void selfDiscardEntireHand() {
				if (isP1) {
					List<CardData> hand = mw.gameState.getP1Hand();
					for (int i = hand.size() - 1; i >= 0; i--) {
						CardData d = hand.remove(i);
						mw.animateCardDiscard(true, d);
						logEntry("Discards " + d.name());
						mw.p1Turn.discardedByEffectThisTurn = true;
						mw.addToBreakZone(d, false);
						mw.noteDiscardedFromHand(d, true);
					}
					mw.refreshP1HandLabel();
				} else {
					List<CardData> hand = mw.gameState.getP2Hand();
					for (int i = hand.size() - 1; i >= 0; i--) {
						CardData d = hand.remove(i);
						mw.animateCardDiscard(false, d);
						logEntry("[P2] Discards " + d.name());
						mw.p2Turn.discardedByEffectThisTurn = true;
						mw.addToBreakZone(d, false);
						mw.noteDiscardedFromHand(d, false);
					}
					mw.refreshP2HandCountLabel();
				}
			}


	// =========================================================================================
	// Player damage
	// =========================================================================================
			/**
			 * What {@code amount} points of damage the ability resolving deals a player come to, as the card
			 * dealing them has it: its controller's opponent, or ({@code toOpponent} false) its controller.
			 */
			private int playerDamageDealt(int amount, boolean toOpponent) {
				// Neon's Runic and Shiva both cover "a Forward or a player", so the player half is
				// blanked here exactly as DamageResolver blanks the Forward half — before any
				// doubling below.
				CardData dealer = mw.damageResolver.effectDamageDealer();
				if (mw.sourceDamageIsZeroedThisTurn(dealer)) {
					logEntry(dealer.name() + " — its damage becomes 0 this turn");
					return 0;
				}
				if (mw.currentAbilitySource != null
						&& !mw.lostAbilitiesCards.contains(mw.currentAbilitySource)) {
					// Read the same way DamageResolver.sourceHasOutgoingDmgToOpponentDoubler reads it,
					// so the combat and ability paths agree: a "Damage N --" gate on the printing
					// has to be met, and "a player" is the wider spelling of "your opponent".
					Boolean doublerSide = mw.fieldSideOf(mw.currentAbilitySource);
					int doublerDmg = doublerSide == null ? 0
							: (doublerSide ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
					doubler:
					for (FieldAbility fa : mw.effectiveFieldAbilities(mw.currentAbilitySource)) {
						if (fa.damageThreshold() > 0 && doublerDmg < fa.damageThreshold()) continue;
						// Kefka 23-004R prints his doubler inside a self grant; the clause list carries
						// the printed sentence first, so nothing that used to match stops matching.
						for (String clause : CardData.selfPassiveClauses(fa.effectText(),
								mw.currentAbilitySource.name())) {
							Matcher m = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(clause);
							if (!m.find()) continue;
							if (!m.group("card").trim().equalsIgnoreCase(mw.currentAbilitySource.name())) continue;
							String doublerTarget = m.group("target").toLowerCase();
							if (!(toOpponent && doublerTarget.contains("opponent")) && !doublerTarget.contains("player")) continue;
							logEntry(mw.currentAbilitySource.name() + " — outgoing damage to " + (toOpponent ? "opponent" : "its controller") + " doubled ("
									+ amount + " → " + (amount * 2) + ")");
							amount *= 2;
							break doubler;
						}
					}
					// A "becomes N instead" replacement wins over the doubler — it sets the damage
					// rather than scaling it, and the wording covers ability damage as well as
					// combat. Except where the printing says otherwise: Behemoth 24-084R's grant
					// reads "other than by its ability", which this reader drops.
					Integer override = toOpponent ? mw.abilityDamageToOpponentOverride(mw.currentAbilitySource) : null;
					if (override != null && override != amount) {
						logEntry(mw.currentAbilitySource.name() + " — damage to opponent becomes "
								+ override + " instead of " + amount);
						amount = override;
					}
				}
				return Math.max(amount, 0);
			}

			@Override public int dealDamageToOpponent(int amount) {
				int points = playerDamageDealt(amount, true);
				for (int i = 0; i < points; i++) {
					mw.setPlayerDamageSource(mw.currentAbilitySource);
					if (isP1) mw.p2TakeDamage(); else mw.p1TakeDamage();
				}
				return points;
			}

			@Override public void fireDealtDamageToOpponent(CardData dealer) {
				if (dealer == null || !Boolean.valueOf(isP1).equals(mw.fieldSideOf(dealer))) return;
				mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(dealer, isP1);
				mw.autoAbilityTriggers.triggerWatchersForDamageToOpponent(List.of(dealer), isP1,
						mw.isFormingParty(dealer, isP1));
			}

			@Override public void dealDamageToSelf(int amount) {
				int points = playerDamageDealt(amount, false);
				for (int i = 0; i < points; i++) {
					if (isP1) mw.p1TakeDamage(); else mw.p2TakeDamage();
				}
			}

			private boolean forwardHasAnyTrait(boolean p1Side, int idx, EnumSet<CardData.Trait> traitFilter) {
				if (traitFilter.isEmpty()) return true;
				List<EnumSet<CardData.Trait>> tempList = p1Side ? mw.p1ForwardTempTraits : mw.p2ForwardTempTraits;
				List<EnumSet<CardData.Trait>> rmList   = p1Side ? mw.p1ForwardRemovedTraits : mw.p2ForwardRemovedTraits;
				CardData c = p1Side ? p1Forward(idx) : mw.p2ForwardCards.get(idx);
				Set<CardData.Trait> base = c.traits();
				EnumSet<CardData.Trait> temp = idx < tempList.size() ? tempList.get(idx) : null;
				EnumSet<CardData.Trait> rem  = idx < rmList.size()   ? rmList.get(idx)   : null;
				for (CardData.Trait t : traitFilter) {
					boolean has = base.contains(t) || (temp != null && temp.contains(t));
					if (has && (rem == null || !rem.contains(t))) return true;
				}
				return false;
			}

			/**
			 * Whether {@code st} answers a {@code "dull"} / {@code "active"} sweep filter.
			 * A null filter matches every state, and an unrecognised one matches none — the
			 * parser only ever passes the two words, so a third could only be a mistake, and a
			 * sweep is the last effect that should widen when its filter goes unread.
			 */
			private boolean meetsStateFilter(CardState st, String stateFilter) {
				if (stateFilter == null) return true;
				return switch (stateFilter.toLowerCase(java.util.Locale.ROOT)) {
					case "dull"   -> st == CardState.DULL;
					case "active" -> st == CardState.ACTIVE;
					default       -> false;
				};
			}

			/** Whether {@code c} answers a "Card Name X" sweep filter; null matches any name. */
			private boolean meetsNameFilter(CardData c, String nameFilter) {
				return CardFilters.meetsCardNameFilter(c, nameFilter);
			}

			/**
			 * The cards on the swept sides that {@code extraFilter} accepts, asked of every one
			 * before any is touched. Held by identity: two copies of a printing are different
			 * cards, and one can meet a power filter the other does not.
			 */
			private Set<CardData> massSweepExtraPass(boolean touchP1, boolean touchP2,
					Predicate<ForwardTarget> extraFilter) {
				Set<CardData> pass = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
				for (boolean p1 : new boolean[] { true, false }) {
					if (p1 ? !touchP1 : !touchP2) continue;
					List<CardData> fwds = p1 ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (int i = 0; i < fwds.size(); i++) {
						ForwardTarget t = new ForwardTarget(p1, i, ForwardTarget.CardZone.FORWARD);
						if (extraFilter.test(t)) pass.add(p1 ? p1Forward(i) : fwds.get(i));
					}
					CardData[] backups = p1 ? mw.p1BackupCards : mw.p2BackupCards;
					for (int i = 0; i < backups.length; i++) {
						if (backups[i] == null) continue;
						if (extraFilter.test(new ForwardTarget(p1, i, ForwardTarget.CardZone.BACKUP)))
							pass.add(backups[i]);
					}
					List<CardData> monsters = p1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					for (int i = 0; i < monsters.size(); i++) {
						if (extraFilter.test(new ForwardTarget(p1, i, ForwardTarget.CardZone.MONSTER)))
							pass.add(monsters.get(i));
					}
				}
				return pass;
			}

			/**
			 * The Monsters and Backups acting as Forwards on one side ({@link #actingForwards}) that
			 * {@code include} admits, in field order: to a sweep that names Forwards they are
			 * Forwards. A row the sweep names itself is left out, since its own arm takes every card
			 * in it.
			 */
			private List<CardData> massSweepActingForwards(boolean p1Side, boolean monstersSwept,
					boolean backupsSwept, Predicate<ActingForward> include) {
				List<CardData> picked = new ArrayList<>();
				for (ActingForward af : actingForwards(p1Side)) {
					boolean monster = af.slot().zone() == ForwardTarget.CardZone.MONSTER;
					if (monster ? monstersSwept : backupsSwept) continue;
					if (include.test(af)) picked.add(af.card());
				}
				return picked;
			}

			/** Whether the Monster or Backup in {@code t} has any trait in {@code traitFilter}; true for an empty filter. */
			private boolean actingForwardHasAnyTrait(ForwardTarget t, EnumSet<CardData.Trait> traitFilter) {
				if (traitFilter.isEmpty()) return true;
				for (CardData.Trait trait : traitFilter) {
					boolean has = t.zone() == ForwardTarget.CardZone.MONSTER
							? mw.effectiveMonsterHasTrait(t.isP1(), t.idx(), trait)
							: mw.effectiveBackupHasTrait(t.isP1(), t.idx(), trait);
					if (has) return true;
				}
				return false;
			}

			/**
			 * A sweep's {@code action} on the acting Forwards {@link #massSweepActingForwards} picked,
			 * from the last back. Each is found again by identity first, because the arms that ran
			 * before can shift its row; one that has since left the field is passed over. Counted as
			 * Forwards, for {@link #lastMassBreakForwardCount} as for everything else.
			 */
			private void massActOnActingForwards(GameContext.MassAction action, boolean p1Side,
					List<CardData> picked) {
				for (int k = picked.size() - 1; k >= 0; k--) {
					CardData c = picked.get(k);
					ForwardTarget slot = mw.findFieldSlot(c, p1Side);
					if (slot == null || slot.zone() == ForwardTarget.CardZone.FORWARD) continue;
					boolean monster = slot.zone() == ForwardTarget.CardZone.MONSTER;
					switch (action) {
						case BREAK          -> { breakTarget(slot);
						                         if (mw.findFieldSlot(c, p1Side) == null) mw.lastMassBreakForwardCount++; }
						case DULL           -> dullTarget(slot);
						case FREEZE         -> freezeTarget(slot);
						case DULL_AND_FREEZE -> { dullTarget(slot); freezeTarget(slot); }
						case ACTIVATE       -> { if (targetState(slot) == CardState.DULL) mw.lastMassActivateCount++;
						                         activateTarget(slot); }
						case RETURN_TO_HAND -> {
							if (monster) { if (p1Side) returnP1MonsterToHand(slot.idx()); else returnP2MonsterToHand(slot.idx()); }
							else         { if (p1Side) returnP1BackupToHand(slot.idx());  else returnP2BackupToHand(slot.idx()); }
						}
						case REMOVE_FROM_GAME -> removeTargetFromGame(slot);
					}
				}
			}

			/** Runs {@code event}, whose cards all leave the field at once ({@link MainWindow#asOneDeparture}). */
			void asOneDeparture(Runnable event) { mw.asOneDeparture(event); }

			@Override
			public void applyMassFieldEffect(GameContext.MassAction action,
					boolean forwards, boolean backups, boolean monsters,
					boolean opponentOnly, boolean selfOnly,
					String element, int costVal, String costCmp, int excludeCostVal,
					String job, String category, EnumSet<CardData.Trait> traitFilter,
					String counterFilter, String excludeName,
					String stateFilter, String nameFilter, String excludeJob,
					Predicate<ForwardTarget> extraFilter) {
				Runnable sweep = () -> sweepField(action, forwards, backups, monsters, opponentOnly, selfOnly,
						element, costVal, costCmp, excludeCostVal, job, category, traitFilter, counterFilter,
						excludeName, stateFilter, nameFilter, excludeJob, extraFilter);
				switch (action) {
					case BREAK, RETURN_TO_HAND, REMOVE_FROM_GAME -> mw.asOneDeparture(sweep);
					default                                      -> sweep.run();
				}
			}

			/** The body of {@link #applyMassFieldEffect}, one event when it takes cards off the field. */
			private void sweepField(GameContext.MassAction action,
					boolean forwards, boolean backups, boolean monsters,
					boolean opponentOnly, boolean selfOnly,
					String element, int costVal, String costCmp, int excludeCostVal,
					String job, String category, EnumSet<CardData.Trait> traitFilter,
					String counterFilter, String excludeName,
					String stateFilter, String nameFilter, String excludeJob,
					Predicate<ForwardTarget> extraFilter) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				Set<CardData> extraPass = extraFilter == null ? null
						: massSweepExtraPass(touchP1, touchP2, extraFilter);
				// The Forward row's filters, for the Monsters and Backups acting as Forwards. They
				// are picked on both sides before anything is touched, as extraPass is.
				Predicate<ActingForward> actingPasses = af -> {
					CardData c = af.card();
					if (element != null && !mw.effectiveContainsElement(c, element)) return false;
					if (!meetsCostConstraint(c.cost(), costVal, costCmp)) return false;
					if (excludeCostVal >= 0 && c.cost() == excludeCostVal) return false;
					if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) return false;
					if (mw.excludedByOtherThanClause(c, excludeName)) return false;
					if (!meetsNameFilter(c, nameFilter)) return false;
					if (extraPass != null && !extraPass.contains(c)) return false;
					if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) return false;
					if (!mw.meetsJobFilterEffective(c, job)) return false;
					if (!meetsCategoryFilter(c, category)) return false;
					if (!meetsStateFilter(af.state(), stateFilter)) return false;
					return actingForwardHasAnyTrait(af.slot(), traitFilter);
				};
				List<CardData> actingP1 = forwards && touchP1
						? massSweepActingForwards(true, monsters, backups, actingPasses) : List.of();
				List<CardData> actingP2 = forwards && touchP2
						? massSweepActingForwards(false, monsters, backups, actingPasses) : List.of();
				// Reset for every action, not just ACTIVATE, so a later sweep of any kind cannot
				// leave an earlier one's tally standing to be read as its own.
				mw.lastMassActivateCount = 0;
				mw.lastMassBreakForwardCount = 0;
				if (touchP1) {
					if (forwards || monsters) {
						for (int i = mw.p1ForwardCards.size() - 1; i >= 0; i--) {
							CardData c = p1Forward(i);
							if (!forwards && !c.alsoCountsAsMonster()) continue;
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (excludeCostVal >= 0 && c.cost() == excludeCostVal) continue;
							if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) continue;
							if (mw.excludedByOtherThanClause(c, excludeName)) continue;
							if (!meetsNameFilter(c, nameFilter)) continue;
							if (extraPass != null && !extraPass.contains(c)) continue;
							if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) continue;
							if (!mw.meetsJobFilterEffective(c, job)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (!meetsStateFilter(mw.p1ForwardStates.get(i), stateFilter)) continue;
							if (!forwardHasAnyTrait(true, i, traitFilter)) continue;
							switch (action) {
								case BREAK          -> { int n = mw.p1ForwardCards.size(); breakP1Forward(i);
								                         if (mw.p1ForwardCards.size() < n) mw.lastMassBreakForwardCount++; }
								case DULL           -> dullP1Forward(i);
								case FREEZE         -> freezeP1Forward(i);
								case DULL_AND_FREEZE -> { dullP1Forward(i); freezeP1Forward(i); }
								// Delegated for the reason the Backup and Monster arms below are, and
								// the count is taken first because activateTarget leaves nothing
								// behind to distinguish a card it woke from one already active.
								case ACTIVATE       -> { if (mw.p1ForwardStates.get(i) == CardState.DULL) mw.lastMassActivateCount++;
								                         activateTarget(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD)); }
								case RETURN_TO_HAND -> returnP1ForwardToHand(i);
								case REMOVE_FROM_GAME -> removeTargetFromGame(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
							}
						}
					}
					massActOnActingForwards(action, true, actingP1);
					if (backups) {
						for (int i = 0; i < mw.p1BackupCards.length; i++) {
							if (mw.p1BackupCards[i] == null) continue;
							CardData c = mw.p1BackupCards[i];
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (excludeCostVal >= 0 && c.cost() == excludeCostVal) continue;
							if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) continue;
							if (mw.excludedByOtherThanClause(c, excludeName)) continue;
							if (!meetsNameFilter(c, nameFilter)) continue;
							if (extraPass != null && !extraPass.contains(c)) continue;
							if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) continue;
							if (!mw.meetsJobFilterEffective(c, job)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							// The state-change actions delegate to the single-target primitives
							// rather than repeating their bodies. Those are where the becomes-dull
							// and becomes-active watchers hang, so a sweep that set the state here
							// was invisible to 13-109R Hope; the Forward arm above has always
							// delegated, which is why only these two rows were dark.
							if (!meetsStateFilter(mw.p1BackupStates[i], stateFilter)) continue;
							ForwardTarget slot = new ForwardTarget(true, i, ForwardTarget.CardZone.BACKUP);
							switch (action) {
								case BREAK          -> breakTarget(slot);
								case DULL           -> dullTarget(slot);
								case FREEZE         -> freezeTarget(slot);
								case DULL_AND_FREEZE -> { dullTarget(slot); freezeTarget(slot); }
								case ACTIVATE       -> { if (mw.p1BackupStates[i] == CardState.DULL) mw.lastMassActivateCount++;
								                         activateTarget(slot); }
								case RETURN_TO_HAND -> returnP1BackupToHand(i);
								case REMOVE_FROM_GAME -> removeTargetFromGame(slot);
							}
						}
					}
					if (monsters) {
						for (int i = mw.p1MonsterCards.size() - 1; i >= 0; i--) {
							// A break fires the Monster's own triggers, which can take more than it off the row.
							if (i >= mw.p1MonsterCards.size()) continue;
							CardData c = mw.p1MonsterCards.get(i);
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (excludeCostVal >= 0 && c.cost() == excludeCostVal) continue;
							if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) continue;
							if (mw.excludedByOtherThanClause(c, excludeName)) continue;
							if (!meetsNameFilter(c, nameFilter)) continue;
							if (extraPass != null && !extraPass.contains(c)) continue;
							if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) continue;
							if (!mw.meetsJobFilterEffective(c, job)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (!meetsStateFilter(mw.p1MonsterStates.get(i), stateFilter)) continue;
							ForwardTarget slot = new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER);
							switch (action) {
								case BREAK          -> breakTarget(slot);
								case DULL           -> dullTarget(slot);
								case FREEZE         -> freezeTarget(slot);
								case DULL_AND_FREEZE -> { dullTarget(slot); freezeTarget(slot); }
								case ACTIVATE       -> { if (mw.p1MonsterStates.get(i) == CardState.DULL) mw.lastMassActivateCount++;
								                         activateTarget(slot); }
								case RETURN_TO_HAND -> returnP1MonsterToHand(i);
								case REMOVE_FROM_GAME -> removeTargetFromGame(slot);
							}
						}
					}
				}
				if (touchP2) {
					if (forwards || monsters) {
						for (int i = mw.p2ForwardCards.size() - 1; i >= 0; i--) {
							CardData c = mw.p2ForwardCards.get(i);
							if (!forwards && !c.alsoCountsAsMonster()) continue;
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (excludeCostVal >= 0 && c.cost() == excludeCostVal) continue;
							if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) continue;
							if (mw.excludedByOtherThanClause(c, excludeName)) continue;
							if (!meetsNameFilter(c, nameFilter)) continue;
							if (extraPass != null && !extraPass.contains(c)) continue;
							if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) continue;
							if (!mw.meetsJobFilterEffective(c, job)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (!meetsStateFilter(mw.p2ForwardStates.get(i), stateFilter)) continue;
							if (!forwardHasAnyTrait(false, i, traitFilter)) continue;
							switch (action) {
								case BREAK          -> { int n = mw.p2ForwardCards.size(); breakP2Forward(i);
								                         if (mw.p2ForwardCards.size() < n) mw.lastMassBreakForwardCount++; }
								case DULL           -> dullP2Forward(i);
								case FREEZE         -> freezeP2Forward(i);
								case DULL_AND_FREEZE -> { dullP2Forward(i); freezeP2Forward(i); }
								case ACTIVATE       -> { if (mw.p2ForwardStates.get(i) == CardState.DULL) mw.lastMassActivateCount++;
								                         activateTarget(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD)); }
								case RETURN_TO_HAND -> returnP2ForwardToHand(i);
								case REMOVE_FROM_GAME -> removeTargetFromGame(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
							}
						}
					}
					massActOnActingForwards(action, false, actingP2);
					if (backups) {
						for (int i = 0; i < mw.p2BackupCards.length; i++) {
							if (mw.p2BackupCards[i] == null) continue;
							CardData c = mw.p2BackupCards[i];
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (excludeCostVal >= 0 && c.cost() == excludeCostVal) continue;
							if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) continue;
							if (mw.excludedByOtherThanClause(c, excludeName)) continue;
							if (!meetsNameFilter(c, nameFilter)) continue;
							if (extraPass != null && !extraPass.contains(c)) continue;
							if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) continue;
							if (!mw.meetsJobFilterEffective(c, job)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (!meetsStateFilter(mw.p2BackupStates[i], stateFilter)) continue;
							ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP);
							switch (action) {
								case BREAK          -> breakTarget(slot);
								case DULL           -> dullTarget(slot);
								case FREEZE         -> freezeTarget(slot);
								case DULL_AND_FREEZE -> { dullTarget(slot); freezeTarget(slot); }
								case ACTIVATE       -> { if (mw.p2BackupStates[i] == CardState.DULL) mw.lastMassActivateCount++;
								                         activateTarget(slot); }
								case RETURN_TO_HAND -> returnP2BackupToHand(i);
								case REMOVE_FROM_GAME -> removeTargetFromGame(slot);
							}
						}
					}
					if (monsters) {
						for (int i = mw.p2MonsterCards.size() - 1; i >= 0; i--) {
							if (i >= mw.p2MonsterCards.size()) continue;
							CardData c = mw.p2MonsterCards.get(i);
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (excludeCostVal >= 0 && c.cost() == excludeCostVal) continue;
							if (counterFilter != null && mw.gameState.getCounters(c, counterFilter) <= 0) continue;
							if (mw.excludedByOtherThanClause(c, excludeName)) continue;
							if (!meetsNameFilter(c, nameFilter)) continue;
							if (extraPass != null && !extraPass.contains(c)) continue;
							if (excludeJob != null && mw.meetsJobFilterEffective(c, excludeJob)) continue;
							if (!mw.meetsJobFilterEffective(c, job)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (!meetsStateFilter(mw.p2MonsterStates.get(i), stateFilter)) continue;
							ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER);
							switch (action) {
								case BREAK          -> breakTarget(slot);
								case DULL           -> dullTarget(slot);
								case FREEZE         -> freezeTarget(slot);
								case DULL_AND_FREEZE -> { dullTarget(slot); freezeTarget(slot); }
								case ACTIVATE       -> { if (mw.p2MonsterStates.get(i) == CardState.DULL) mw.lastMassActivateCount++;
								                         activateTarget(slot); }
								case RETURN_TO_HAND -> returnP2MonsterToHand(i);
								case REMOVE_FROM_GAME -> removeTargetFromGame(slot);
							}
						}
					}
				}
			}


	// =========================================================================================
	// Mass field effects: party boosts and keyword grants
	// =========================================================================================
			@Override public int lastMassActivateCount() { return mw.lastMassActivateCount; }
			@Override public int lastMassBreakForwardCount() { return mw.lastMassBreakForwardCount; }

			@Override
			public void applyMassFieldPowerBoost(int amount, boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly,
					String element, int costVal, String costCmp, String category, String excludeName,
					EnumSet<CardData.Trait> traitFilter) {
				massFieldPowerChange(amount, inclForwards, inclMonsters, opponentOnly, selfOnly,
						element, costVal, costCmp, category, excludeName, traitFilter);
				// A loss can leave a Forward at 0 power, or below the damage it already carries;
				// the rule process puts those into the Break Zone, as a single-target loss does.
				if (amount < 0) mw.enforceForwardBreakRuleProcess();
			}

			/** {@link #applyMassFieldPowerBoost} without the rule process that follows a loss. */
			private void massFieldPowerChange(int amount, boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly,
					String element, int costVal, String costCmp, String category, String excludeName,
					EnumSet<CardData.Trait> traitFilter) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				boolean p1BoostSuppressed = inclForwards && amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(true) || (isP1 && mw.oppForwardSelfBoostSuppressedFor(true)));
				boolean p2BoostSuppressed = inclForwards && amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(false) || (!isP1 && mw.oppForwardSelfBoostSuppressedFor(false)));
				if (touchP1) {
					if (inclForwards) {
						for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
							CardData c = p1Forward(i);
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName)) continue;
							if (!forwardHasAnyTrait(true, i, traitFilter)) continue;
							if (p1BoostSuppressed) { logEntry(c.name() + " — power boost suppressed"); continue; }
							if (amount < 0 && !isP1
									&& mw.effectiveP1HasTrait(i, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP)) {
								logEntry(c.name() + " — power cannot be decreased by opponent's effects");
								continue;
							}
							mw.p1ForwardPowerBoost.set(i, mw.p1ForwardPowerBoost.get(i) + amount);
							logEntry(c.name() + " gains +" + amount + " power until end of turn");
							mw.refreshP1ForwardSlot(i);
						}
					}
					if (inclMonsters) {
						for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
							CardData c = mw.p1MonsterCards.get(i);
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName)) continue;
							logEntry(c.name() + " gains +" + amount + " power until end of turn");
						}
					}
				}
				if (touchP2) {
					if (inclForwards) {
						for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
							CardData c = mw.p2ForwardCards.get(i);
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName)) continue;
							if (!forwardHasAnyTrait(false, i, traitFilter)) continue;
							if (p2BoostSuppressed) { logEntry("[P2] " + c.name() + " — power boost suppressed"); continue; }
							if (amount < 0 && isP1
									&& mw.effectiveP2HasTrait(i, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP)) {
								logEntry("[P2] " + c.name() + " — power cannot be decreased by opponent's effects");
								continue;
							}
							mw.p2ForwardPowerBoost.set(i, mw.p2ForwardPowerBoost.get(i) + amount);
							logEntry("[P2] " + c.name() + " gains +" + amount + " power until end of turn");
							mw.refreshP2ForwardSlot(i);
						}
					}
					if (inclMonsters) {
						for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
							CardData c = mw.p2MonsterCards.get(i);
							if (element != null && !mw.effectiveContainsElement(c, element)) continue;
							if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
							if (!meetsCategoryFilter(c, category)) continue;
							if (excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName)) continue;
							logEntry("[P2] " + c.name() + " gains +" + amount + " power until end of turn");
						}
					}
				}
			}

			@Override public void applyCurrentPartyForwardsPowerBoost(int amount) {
				List<CardData> party = mw.turn(isP1).currentPartyAttackers;
				List<CardData> fwds  = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				// The booster is always the party controller, so self-boost suppression applies too.
				boolean suppressed = amount > 0
						&& (mw.oppForwardPowerBoostSuppressedFor(isP1) || mw.oppForwardSelfBoostSuppressedFor(isP1));
				for (CardData member : party) {
					int i = fwds.indexOf(member);
					if (i < 0) continue; // party member has since left the field
					if (suppressed) { logEntry((isP1 ? "" : "[P2] ") + member.name() + " — power boost suppressed"); continue; }
					if (isP1) {
						mw.p1ForwardPowerBoost.set(i, mw.p1ForwardPowerBoost.get(i) + amount);
						logEntry(member.name() + " gains +" + amount + " power until end of turn");
						mw.refreshP1ForwardSlot(i);
					} else {
						mw.p2ForwardPowerBoost.set(i, mw.p2ForwardPowerBoost.get(i) + amount);
						logEntry("[P2] " + member.name() + " gains +" + amount + " power until end of turn");
						mw.refreshP2ForwardSlot(i);
					}
				}
			}

			@Override public List<ForwardTarget> currentPartyForwardTargets() {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				List<ForwardTarget> out = new ArrayList<>();
				for (CardData member : mw.turn(isP1).currentPartyAttackers) {
					int i = fwds.indexOf(member);
					if (i >= 0) out.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD));
				}
				return out;
			}

			@Override public int lastCastSummonCost() {
				return mw.lastCastSummonCost;
			}

			@Override public int currentPartyAttackerCount() {
				List<CardData> party = mw.turn(isP1).currentPartyAttackers;
				List<CardData> fwds  = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				int count = 0;
				for (CardData member : party) if (MainWindow.identityIndexOf(fwds, member) >= 0) count++;
				return count;
			}

			@Override public void allForwardsSameElementAsNamedGainPowerUntilEOT(
					String cardName, int amount, boolean opponentOnly, boolean selfOnly) {
				// Find the named card on the caster's own field to determine its element(s)
				List<CardData> myFwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				CardData[] myBkps    = isP1 ? mw.p1BackupCards   : mw.p2BackupCards;
				List<CardData> myMons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				CardData named = null;
				for (CardData c : myFwds) if (CardFilters.meetsCardNameFilter(c, cardName)) { named = c; break; }
				if (named == null) for (CardData c : myBkps) if (c != null && CardFilters.meetsCardNameFilter(c, cardName)) { named = c; break; }
				if (named == null) for (CardData c : myMons) if (CardFilters.meetsCardNameFilter(c, cardName)) { named = c; break; }
				if (named == null) {
					logEntry(cardName + " not found on field — effect fizzles");
					markEffectFizzled();
					return;
				}
				final CardData src = named;
				java.util.function.Predicate<CardData> sharesElement = c -> {
					for (String e : List.of("fire","ice","wind","earth","lightning","water","light","dark"))
						if (mw.effectiveContainsElement(c, e) && mw.effectiveContainsElement(src, e)) return true;
					return false;
				};
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				if (touchP1) {
					boolean suppressed = amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(true) || (isP1 && mw.oppForwardSelfBoostSuppressedFor(true)));
					for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
						CardData c = p1Forward(i);
						if (!sharesElement.test(c)) continue;
						if (suppressed) { logEntry(c.name() + " — power boost suppressed"); continue; }
						mw.p1ForwardPowerBoost.set(i, mw.p1ForwardPowerBoost.get(i) + amount);
						logEntry(c.name() + " gains +" + amount + " power until end of turn");
						mw.refreshP1ForwardSlot(i);
					}
				}
				if (touchP2) {
					boolean suppressed = amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(false) || (!isP1 && mw.oppForwardSelfBoostSuppressedFor(false)));
					for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
						CardData c = p2Forward(i);
						if (!sharesElement.test(c)) continue;
						if (suppressed) { logEntry("[P2] " + c.name() + " — power boost suppressed"); continue; }
						mw.p2ForwardPowerBoost.set(i, mw.p2ForwardPowerBoost.get(i) + amount);
						logEntry("[P2] " + c.name() + " gains +" + amount + " power until end of turn");
						mw.refreshP2ForwardSlot(i);
					}
				}
			}

			/**
			 * The job-OR-name test these mass grants share: a card qualifies by matching either
			 * filter that is actually stated.
			 *
			 * <p>Its own method because the inline form was wrong when only a name was given.
			 * {@code meetsJobFilterEffective} answers true for a null filter -- "any Job, or none",
			 * which is right when the job is the only filter and disastrous as the left half of an
			 * OR: it short-circuited the name test away, so "The Card Name Ceodore Forward and Card
			 * Name Cecil Forward you control gain +1000 power" (Rosa 16-063R) boosted every Forward
			 * on the field. A null filter contributes nothing here rather than matching everything.
			 */
			private boolean matchesJobOrCardName(CardData c, String jobFilter, String cardNameFilter) {
				if (jobFilter == null && cardNameFilter == null) return true;
				return (jobFilter != null && mw.meetsJobFilterEffective(c, jobFilter))
						|| (cardNameFilter != null && CardFilters.meetsCardNameFilter(c, cardNameFilter));
			}

			@Override public int highestFieldCost(boolean opponentOnly, boolean selfOnly,
					boolean inclForwards, boolean inclBackups, boolean inclMonsters) {
				// The same two lines every mass sweep on this class opens with, so "opponent" here
				// means the ability user's opponent whichever seat is resolving.
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				int highest = -1;
				if (touchP1) {
					if (inclForwards) for (CardData c : mw.p1ForwardCards) if (c != null) highest = Math.max(highest, c.cost());
					if (inclBackups)  for (CardData c : mw.p1BackupCards)  if (c != null) highest = Math.max(highest, c.cost());
					if (inclMonsters) for (CardData c : mw.p1MonsterCards) if (c != null) highest = Math.max(highest, c.cost());
				}
				if (touchP2) {
					if (inclForwards) for (CardData c : mw.p2ForwardCards) if (c != null) highest = Math.max(highest, c.cost());
					if (inclBackups)  for (CardData c : mw.p2BackupCards)  if (c != null) highest = Math.max(highest, c.cost());
					if (inclMonsters) for (CardData c : mw.p2MonsterCards) if (c != null) highest = Math.max(highest, c.cost());
				}
				return highest;
			}

			/**
			 * Whether {@code c} answers to an Element-or-Category pair the way
			 * {@link #matchesJobOrCardName} answers to a Job-or-name one — as alternatives.
			 *
			 * <p>Graff 13-057H prints them that way: "all the Earth Forwards and Category MOBIUS
			 * Forwards you control". A Forward that is both is still one Forward and is boosted
			 * once, which is the reason this is a predicate over the union rather than two sweeps.
			 */
			private boolean matchesElementOrCategory(CardData c, String element, String category) {
				if (element == null && category == null) return true;
				return (element  != null && mw.effectiveContainsElement(c, element))
						|| (category != null && meetsCategoryFilter(c, category));
			}

			@Override public void applyMassFieldElementOrCategoryPowerBoost(int amount,
					boolean inclForwards, boolean inclMonsters, boolean opponentOnly,
					boolean selfOnly, String element, String category, String excludeName) {
				massFieldPowerBoostWhere(amount, inclForwards, inclMonsters, opponentOnly, selfOnly,
						c -> matchesElementOrCategory(c, element, category)
								&& !mw.excludedByOtherThanClause(c, excludeName));
			}

			@Override public void applyMassFieldJobCardNamePowerBoost(int amount, boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly, String jobFilter, String cardNameFilter,
					String excludeName) {
				// One predicate for all four loops below rather than four copies of the guard, so
				// the exclusion cannot end up applied to three of them.
				massFieldPowerBoostWhere(amount, inclForwards, inclMonsters, opponentOnly, selfOnly,
						c -> matchesJobOrCardName(c, jobFilter, cardNameFilter)
								&& !mw.excludedByOtherThanClause(c, excludeName));
			}

			/**
			 * The sweep behind every union-filtered mass power boost: the four row walks, the
			 * two suppression checks and the logging, with {@code eligible} the only thing that
			 * differs between callers.
			 *
			 * <p>Shared rather than copied because the filters are what vary and the rest is what
			 * must not: a second copy is where an exclusion gets applied to three rows out of four.
			 */
			private void massFieldPowerBoostWhere(int amount, boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly, Predicate<CardData> eligible) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				boolean p1JobBoostSuppressed = inclForwards && amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(true) || (isP1 && mw.oppForwardSelfBoostSuppressedFor(true)));
				boolean p2JobBoostSuppressed = inclForwards && amount > 0 && (mw.oppForwardPowerBoostSuppressedFor(false) || (!isP1 && mw.oppForwardSelfBoostSuppressedFor(false)));
				if (touchP1) {
					if (inclForwards) {
						for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
							CardData c = p1Forward(i);
							if (!eligible.test(c)) continue;
							if (p1JobBoostSuppressed) { logEntry(c.name() + " — power boost suppressed"); continue; }
							mw.p1ForwardPowerBoost.set(i, mw.p1ForwardPowerBoost.get(i) + amount);
							logEntry(c.name() + " gains +" + amount + " power until end of turn");
							mw.refreshP1ForwardSlot(i);
						}
					}
					if (inclMonsters) {
						for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
							CardData c = mw.p1MonsterCards.get(i);
							if (!eligible.test(c)) continue;
							logEntry(c.name() + " gains +" + amount + " power until end of turn");
						}
					}
				}
				if (touchP2) {
					if (inclForwards) {
						for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
							CardData c = mw.p2ForwardCards.get(i);
							if (!eligible.test(c)) continue;
							if (p2JobBoostSuppressed) { logEntry("[P2] " + c.name() + " — power boost suppressed"); continue; }
							mw.p2ForwardPowerBoost.set(i, mw.p2ForwardPowerBoost.get(i) + amount);
							logEntry("[P2] " + c.name() + " gains +" + amount + " power until end of turn");
							mw.refreshP2ForwardSlot(i);
						}
					}
					if (inclMonsters) {
						for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
							CardData c = mw.p2MonsterCards.get(i);
							if (!eligible.test(c)) continue;
							logEntry("[P2] " + c.name() + " gains +" + amount + " power until end of turn");
						}
					}
				}
			}

			@Override public void applyOppFwdsCostScaledPowerDebuff(int powerPerCp) {
				List<CardData> oppFwds  = isP1 ? mw.p2ForwardCards       : mw.p1ForwardCards;
				List<Integer>  oppBoost = isP1 ? mw.p2ForwardPowerBoost   : mw.p1ForwardPowerBoost;
				String prefix = isP1 ? "[P2] " : "";

				// First pass: apply per-cost debuff to every opponent Forward
				for (int i = 0; i < oppFwds.size(); i++) {
					CardData c = oppFwds.get(i);
					int reduction = c.cost() * powerPerCp;
					oppBoost.set(i, oppBoost.get(i) - reduction);
					logEntry(prefix + c.name() + " loses " + reduction + " power until end of turn");
					if (isP1) mw.refreshP2ForwardSlot(i); else mw.refreshP1ForwardSlot(i);
				}

				// Second pass: the rule process takes any that dropped to 0, or below the damage already on them.
				mw.enforceForwardBreakRuleProcess();
			}

			@Override public void applyMassFieldKeywordGrant(EnumSet<CardData.Trait> traits,
					boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly,
					String element, int costVal, String costCmp, String category) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				if (touchP1 && inclForwards) {
					for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
						CardData c = p1Forward(i);
						if (element != null && !mw.effectiveContainsElement(c, element)) continue;
						if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
						if (!meetsCategoryFilter(c, category)) continue;
						mw.p1ForwardTempTraits.get(i).addAll(traits);
						logEntry(c.name() + " gains " + traits + " until end of turn");
						mw.refreshP1ForwardSlot(i);
					}
				}
				if (touchP2 && inclForwards) {
					for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
						CardData c = mw.p2ForwardCards.get(i);
						if (element != null && !mw.effectiveContainsElement(c, element)) continue;
						if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
						if (!meetsCategoryFilter(c, category)) continue;
						mw.p2ForwardTempTraits.get(i).addAll(traits);
						logEntry("[P2] " + c.name() + " gains " + traits + " until end of turn");
						mw.refreshP2ForwardSlot(i);
					}
				}
			}

			@Override public void applyMassFieldJobCardNameKeywordGrant(EnumSet<CardData.Trait> traits,
					boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly,
					String jobFilter, String cardNameFilter) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				if (touchP1 && inclForwards) {
					for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
						CardData c = p1Forward(i);
						if (!matchesJobOrCardName(c, jobFilter, cardNameFilter)) continue;
						mw.p1ForwardTempTraits.get(i).addAll(traits);
						logEntry(c.name() + " gains " + traits + " until end of turn");
						mw.refreshP1ForwardSlot(i);
					}
				}
				if (touchP2 && inclForwards) {
					for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
						CardData c = mw.p2ForwardCards.get(i);
						if (!matchesJobOrCardName(c, jobFilter, cardNameFilter)) continue;
						mw.p2ForwardTempTraits.get(i).addAll(traits);
						logEntry("[P2] " + c.name() + " gains " + traits + " until end of turn");
						mw.refreshP2ForwardSlot(i);
					}
				}
			}

			@Override public void applyMassFieldJobCardNameMaxAttacks(int maxAttacks,
					boolean opponentOnly, boolean selfOnly,
					String jobFilter, String cardNameFilter) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				// Routed through the single-card grant rather than writing the map directly, so the
				// end-of-turn revocation it registers is the one that already works.
				if (touchP1)
					for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
						CardData c = p1Forward(i);
						if (matchesJobOrCardName(c, jobFilter, cardNameFilter))
							grantMaxAttacksUntilEndOfTurn(c, maxAttacks);
					}
				if (touchP2)
					for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
						CardData c = mw.p2ForwardCards.get(i);
						if (matchesJobOrCardName(c, jobFilter, cardNameFilter))
							grantMaxAttacksUntilEndOfTurn(c, maxAttacks);
					}
			}

			@Override public void applyMassFieldMaxAttacks(int maxAttacks, boolean opponentOnly,
					boolean selfOnly, String element, int costVal, String costCmp, String category,
					String excludeName) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				// Collected first, then granted, as the job/name sibling does per side: the grant goes
				// through the single-card form for its end-of-turn revocation.
				List<CardData> grantees = new ArrayList<>();
				if (touchP1) for (int i = 0; i < mw.p1ForwardCards.size(); i++) grantees.add(p1Forward(i));
				if (touchP2) grantees.addAll(mw.p2ForwardCards);
				for (CardData c : grantees) {
					if (c == null) continue;
					if (element != null && !mw.effectiveContainsElement(c, element)) continue;
					if (!meetsCostConstraint(c.cost(), costVal, costCmp)) continue;
					if (!meetsCategoryFilter(c, category)) continue;
					if (excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName)) continue;
					grantMaxAttacksUntilEndOfTurn(c, maxAttacks);
				}
			}

			@Override public void applyMassFieldJobKeywordGrant(EnumSet<CardData.Trait> traits,
					boolean inclForwards, boolean inclMonsters,
					boolean opponentOnly, boolean selfOnly,
					String jobFilter) {
				boolean touchP1 = isP1 ? !opponentOnly : !selfOnly;
				boolean touchP2 = isP1 ? !selfOnly     : !opponentOnly;
				if (touchP1 && inclForwards) {
					for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
						CardData c = p1Forward(i);
						if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
						mw.p1ForwardTempTraits.get(i).addAll(traits);
						logEntry(c.name() + " gains " + traits + " until end of turn");
						mw.refreshP1ForwardSlot(i);
					}
				}
				if (touchP2 && inclForwards) {
					for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
						CardData c = mw.p2ForwardCards.get(i);
						if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
						mw.p2ForwardTempTraits.get(i).addAll(traits);
						logEntry("[P2] " + c.name() + " gains " + traits + " until end of turn");
						mw.refreshP2ForwardSlot(i);
					}
				}
			}


	// =========================================================================================
	// Scheduled effects and temporary triggers
	// =========================================================================================
			@Override public void addEndOfTurnEffect(Consumer<GameContext> effect) {
				mw.endOfTurnEffects.add(asQueuedBy(effect));
			}

			@Override public boolean joinAttackAsParty(CardData joiner, CardData partner) {
				return joiner != null && partner != null && mw.joinAttackAsParty(joiner, partner, isP1);
			}

			@Override public void removeFromGameWhenItLeavesField(CardData card) {
				if (card != null) mw.rfgWhenLeavesField.add(card);
			}

			@Override public void removeFromGameAtEndOfTurn(CardData card) {
				if (card == null) return;
				addEndOfTurnEffect(whileStill(card, "removed from the game at the end of the turn", ctx -> {
					for (boolean side : new boolean[] { true, false }) {
						ForwardTarget at = mw.findFieldTarget(card, side);
						if (at == null) continue;
						ctx.logEntry(card.name() + " — removed from the game at the end of the turn");
						mw.rfgWhenLeavesField.remove(card);
						ctx.removeTargetFromGame(at);
						return;
					}
				}));
			}

			@Override public void breakAtEndOfTurn(CardData card) {
				if (card == null) return;
				addEndOfTurnEffect(whileStill(card, "broken at the end of the turn", ctx -> {
					ForwardTarget at = ctx.fieldSlotOf(card);
					if (at != null) ctx.breakTarget(at);
				}));
			}

			@Override public void playRemovedOntoFieldAtEndOfTurn(List<CardData> cards) {
				if (cards == null || cards.isEmpty()) return;
				List<Consumer<GameContext>> plays = new ArrayList<>();
				for (CardData card : cards)
					plays.add(whileStill(card, "played onto the field at the end of the turn",
							ctx -> ctx.playSourceFromRfpOntoField(card)));
				addEndOfTurnEffect(ctx -> plays.forEach(play -> play.accept(ctx)));
			}

			@Override public void returnToOwnersHandAtEndOfTurn(CardData card) {
				if (card == null) return;
				addEndOfTurnEffect(whileStill(card, "returned to its owner's hand at the end of the turn", ctx -> {
					for (boolean side : new boolean[] { true, false }) {
						ForwardTarget at = mw.findFieldTarget(card, side);
						if (at == null) continue;
						ctx.logEntry(card.name() + " — returned to its owner's hand at the end of the turn");
						switch (at.zone()) {
							case FORWARD -> { if (side) ctx.returnP1ForwardToHand(at.idx()); else ctx.returnP2ForwardToHand(at.idx()); }
							case BACKUP  -> { if (side) ctx.returnP1BackupToHand(at.idx());  else ctx.returnP2BackupToHand(at.idx()); }
							case MONSTER -> { if (side) ctx.returnP1MonsterToHand(at.idx()); else ctx.returnP2MonsterToHand(at.idx()); }
							default      -> { }
						}
						return;
					}
				}));
			}

			@Override public void addEndOfOpponentTurnEffect(Consumer<GameContext> effect) {
				// Schedule to fire when the OTHER player ends their turn.
				if (isP1) mw.scheduledForP2EndTurn.add(asQueuedBy(effect));
				else      mw.scheduledForP1EndTurn.add(asQueuedBy(effect));
			}

			@Override public void addEndOfOpponentNextTurnEffect(Consumer<GameContext> effect) {
				if ((mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1) {
					addEndOfOpponentTurnEffect(effect);
					return;
				}
				// Queued as this turn ends, once what was due with it has been taken.
				Consumer<GameContext> later = asQueuedBy(effect);
				mw.endOfTurnEffects.add(ending ->
						(isP1 ? mw.scheduledForP2EndTurn : mw.scheduledForP1EndTurn).add(later));
			}

			@Override public boolean promptYouMay(String prompt) {
				// Decided the same way on both clients, so neither waits on an answer the other skips.
				boolean answered = openingSearchAccepted && ActionResolverSearch.MAY_SEARCH_PROMPT.equals(prompt);
				openingSearchAccepted = false;
				if (answered) return true;
				SearchUpgrade advice = searchUpgradeAdvice;
				searchUpgradeAdvice = null;
				if (advice != null) return promptSearchUpgrade(prompt, advice);
				// The AI declines every optional effect. That is not a considered heuristic — it
				// is what the P2 branch used to hardcode — but it is the safe answer of the two,
				// since every caller treats "no" as the effect simply not happening.
				return askYesNo(isP1, ChoiceKind.MAY, prompt, "You May", "Waiting for your opponent: " + prompt,
						CPUOptional.ask(CPUOptional.costOfPrompt(prompt, mw.currentAbilitySource), prompt,
								() -> false, this::logEntry));
			}

			@Override public boolean promptPayToAvert(String prompt) {
				return askYesNo(isP1, ChoiceKind.MAY, prompt, "Optional Cost", "Waiting for your opponent: " + prompt,
						CPUOptional.ask(CPUOptional.Cost.CP, prompt, () -> true, this::logEntry));
			}

			/**
			 * Puts a yes/no question to the seat at {@code seatIsP1} and returns their answer.
			 *
			 * <p>Both of this engine's yes/no questions used to be written as
			 * {@code if (isP1) ask(); else <fixed answer>;}, which quietly meant the opposite of
			 * what it looked like once the other seat could hold a human: their client asked them,
			 * this one assumed, and the two resolved the same ability differently. Routing it
			 * through {@link MainWindow#decide} is what makes the fixed answer the <em>AI's</em>
			 * rather than everyone-who-is-not-me's.
			 *
			 * @param cpuAnswer what the AI says when it holds the seat — asked only then
			 */
			private boolean askYesNo(boolean seatIsP1, ChoiceKind kind, String prompt, String title,
					String waitPrompt, BooleanSupplier cpuAnswer) {
				List<Integer> answer = mw.decide(PlayerChoice.by(seatIsP1, kind)
						.prompting(waitPrompt)
						.locally(() -> List.of(
								JOptionPane.showConfirmDialog(mw.frame, prompt, title,
										JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION ? 1 : 0))
						.byCpu(()   -> List.of(cpuAnswer.getAsBoolean() ? 1 : 0))
						// Nothing about the board makes one answer illegal — only the shape.
						.legalWhen(a -> a.size() == 1 && (a.get(0) == 0 || a.get(0) == 1),
								"a yes or a no is the only answer that fits"));
				return !answer.isEmpty() && answer.get(0) == 1;
			}

			@Override public void addTempBreakZoneTrigger(CardData card, AutoAbility trigger) {
				Map<CardData, List<AutoAbility>> map
						= isP1 ? mw.p1TempBreakZoneTriggers : mw.p2TempBreakZoneTriggers;
				map.computeIfAbsent(card, k -> new ArrayList<>()).add(trigger);
			}

			@Override public boolean abilityUserControlsCard(String cardName) {
				return mw.fieldCards(isP1).stream().anyMatch(c -> CardFilters.meetsCardNameFilter(c, cardName));
			}

			@Override public void applyNextCastCostReduction(CostReductionModifier modifier) {
				List<CostReductionModifier> pending = mw.activeCostReductions(isP1);
				pending.add(modifier);
				mw.endOfTurnEffects.add(ctx -> pending.remove(modifier));
			}

			@Override public void allowNextCastAnyElement(CostReductionModifier filter) {
				List<CostReductionModifier> pending = mw.turn(isP1).nextCastAnyElement;
				pending.add(filter);
				mw.endOfTurnEffects.add(ctx -> pending.remove(filter));
			}


	// =========================================================================================
	// Break Zone salvage and cast-from-Break-Zone
	// =========================================================================================
			/**
			 * This context's player picks 1 of {@code candidates}; {@code null} when they picked
			 * none. The AI takes the first.
			 *
			 * <p>The position crosses, so {@code candidates} must be built in the same order on both
			 * clients — one zone, or the controller's zone before their opponent's. Never "P1's
			 * first": the seats are swapped on the other client.
			 */
			private CardData pickCard(List<CardData> candidates, String what, Supplier<CardData> localPick) {
				return pickCard(candidates, what, localPick, () -> 0);
			}

			/** {@link #pickCard} with the AI's own pick, {@code cpuPick}, as a position in {@code candidates}. */
			private CardData pickCard(List<CardData> candidates, String what, Supplier<CardData> localPick,
					IntSupplier cpuPick) {
				int idx = mw.decideOption(isP1, candidates.size(),
						"Waiting for your opponent to choose " + what + "...",
						() -> {
							CardData c = localPick.get();
							return c == null ? -1 : MainWindow.identityIndexOf(candidates, c);
						},
						cpuPick);
				return idx < 0 ? null : candidates.get(idx);
			}

			/**
			 * The AI's pick of a Summon it is about to be allowed to cast: the dearest that has
			 * something to hit as the board stands, or the dearest of all when none has.
			 */
			private int cpuSummonToCast(List<CardData> candidates) {
				int best = 0;
				for (int i = 1; i < candidates.size(); i++) {
					boolean useful = cpuCouldUse(candidates.get(i)), bestUseful = cpuCouldUse(candidates.get(best));
					if (useful != bestUseful ? useful : candidates.get(i).cost() > candidates.get(best).cost()) best = i;
				}
				return best;
			}

			private boolean cpuCouldUse(CardData summon) {
				return !mw.summonCastBlocked(summon, isP1)
						&& !(mw.opponent instanceof ComputerPlayer cpu && !cpu.summonHasSomethingToHit(summon));
			}

			/**
			 * {@link #pickCard} for a primitive that chooses 1 card in a Break Zone and then acts on it:
			 * the card it chose as its effect went on the Stack, when it chose one there. {@code null}
			 * — so that the caller does nothing — when that card has left {@code candidates} since, and
			 * when only the choice is wanted ({@link #chooseOnly}).
			 */
			private CardData pickChosenCard(String primitive, List<CardData> candidates, String what,
					Supplier<CardData> localPick) {
				return pickChosenCard(primitive, candidates, what, localPick, () -> 0);
			}

			/** {@link #pickChosenCard} with the AI's own pick, {@code cpuPick}, as a position in {@code candidates}. */
			private CardData pickChosenCard(String primitive, List<CardData> candidates, String what,
					Supplier<CardData> localPick, IntSupplier cpuPick) {
				List<CardData> settled = settledCards(primitive);
				if (settled != null)
					return settled.isEmpty() || MainWindow.identityIndexOf(candidates, settled.get(0)) < 0
							? null : settled.get(0);
				CardData picked = pickCard(candidates, what, localPick, cpuPick);
				if (!choosingOnly) return picked;
				if (picked != null) recordChosenOnly(List.of(picked));
				return null;
			}

			@Override public void chooseSummonFromOwnBzToHand() {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> candidates = new ArrayList<>();
				for (CardData c : bz) if (c.isSummon()) candidates.add(c);
				if (candidates.isEmpty()) {
					logEntry((isP1 ? "P1's" : "P2's") + " Break Zone has no Summon — effect fizzles");
					return;
				}
				CardData picked = pickChosenCard("chooseSummonFromOwnBzToHand", candidates, "a Summon from their Break Zone",
						() -> mw.chooseCardFromBzDialog(candidates, "Choose 1 Summon from your Break Zone"));
				if (picked == null) return;
				bz.remove(picked);
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				hand.add(picked);
				mw.noteShownInHand(isP1, List.of(picked));
				logEntry(picked.name() + " → " + (isP1 ? "P1's" : "P2's") + " hand from Break Zone");
				if (isP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
				else       { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
			}

			@Override public void chooseNamedFromOwnRfgToHand(String cardName) {
				// The RFG zone proper, not the Warp zone — the same reading countP1RfgCards takes
				// of "removed from the game", so the two never disagree about what is in there.
				List<CardData> rfg = isP1 ? mw.gameState.getP1PermanentRfp() : mw.gameState.getP2PermanentRfp();
				List<CardData> candidates = new ArrayList<>();
				for (CardData c : rfg) if (meetsCardNameFilter(c, cardName)) candidates.add(c);
				if (candidates.isEmpty()) {
					logEntry((isP1 ? "P1" : "P2") + " has no Card Name " + cardName
							+ " removed from the game — effect fizzles");
					markEffectFizzled();
					return;
				}
				CardData picked = pickCard(candidates, "a card removed from the game",
						() -> mw.chooseCardFromBzDialog(candidates,
								"Select 1 Card Name " + cardName + " removed from the game"));
				if (picked == null) return;
				if (!mw.gameState.removeFromPermanentRfp(picked)) return;
				(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(picked);
				logEntry(picked.name() + " → " + (isP1 ? "P1's" : "P2's") + " hand from Removed From Game");
				if (isP1) { mw.refreshP1HandLabel();      mw.refreshP1WarpZoneUI(); }
				else      { mw.refreshP2HandCountLabel(); mw.refreshP2WarpZoneUI(); }
			}

			@Override public void chooseSummonsFromBzPickOneToHandRestRfg(int total) {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> allSummons = new ArrayList<>();
				for (CardData c : bz) if (c.isSummon()) allSummons.add(c);
				if (allSummons.isEmpty()) {
					logEntry((isP1 ? "P1's" : "P2's") + " Break Zone has no Summons — effect fizzles");
					return;
				}
				// Build the pool of up to `total` Summons to choose from
				List<CardData> settled = settledCards("chooseSummonsFromBzPickOneToHandRestRfg");
				List<CardData> pool;
				if (settled != null) {
					pool = settled;
				} else if (allSummons.size() <= total) {
					pool = new ArrayList<>(allSummons);
				} else {
					// One question per Summon, each over what is left; declining stops early.
					pool = new ArrayList<>();
					List<CardData> remaining = new ArrayList<>(allSummons);
					for (int i = 0; i < total && !remaining.isEmpty(); i++) {
						String title = "Choose Summon " + (i + 1) + " of " + total + " from your Break Zone";
						CardData pick = pickCard(remaining, "Summons from their Break Zone",
								() -> mw.chooseCardFromBzDialog(remaining, title));
						if (pick == null) break;
						pool.add(pick);
						remaining.remove(MainWindow.identityIndexOf(remaining, pick));
					}
				}
				if (choosingOnly) { recordChosenOnly(pool); return; }
				if (pool.isEmpty()) return;
				// Pick 1 from the pool to add to hand
				CardData kept = pickCard(pool, "a Summon to add to their hand",
						() -> mw.chooseCardFromBzDialog(pool, "Choose 1 Summon to add to your hand"));
				if (kept == null) return;
				bz.remove(kept);
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				hand.add(kept);
				mw.noteShownInHand(isP1, List.of(kept));
				logEntry((isP1 ? "" : "[P2] ") + kept.name() + " → hand from Break Zone");
				// Remove the rest from the game
				for (CardData c : pool) {
					if (c == kept) continue;
					bz.remove(c);
					mw.gameState.addToPermanentRfp(c);
					logEntry((isP1 ? "" : "[P2] ") + c.name() + " → Removed From Game");
				}
				if (isP1) { mw.refreshP1BreakLabel(); mw.refreshP1HandLabel(); }
				else       { mw.refreshP2BreakLabel(); mw.refreshP2HandCountLabel(); }
			}

			@Override public void chooseSummonInBzMakeCastable(String element, int costReduction) {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> candidates = new ArrayList<>();
				for (CardData c : bz)
					if (c.isSummon() && c.containsElement(element)) candidates.add(c);
				if (candidates.isEmpty()) {
					logEntry("[ChooseSummonInBz] No " + element + " Summon in "
							+ (isP1 ? "your" : "P2's") + " Break Zone — effect fizzles");
					return;
				}
				CardData picked = pickChosenCard("chooseSummonInBzMakeCastable", candidates, "a Summon in their Break Zone",
						() -> mw.chooseSummonFromBzDialog(candidates, element), () -> cpuSummonToCast(candidates));
				if (picked == null) return;
				mw.registerBorrowedPlayable(isP1, picked, PlayableEntry.bzThisTurn(costReduction));
				logEntry((isP1 ? "" : "[P2] ") + picked.name()
						+ " in Break Zone is castable this turn (cost -" + costReduction + ")");
				if (isP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
			}

			@Override public void opponentRfpTopDeckMakeCastable(int costReduction, boolean anyElement) {
				Deque<CardData> oppDeck = isP1 ? mw.gameState.getP2MainDeck() : mw.gameState.getP1MainDeck();
				if (oppDeck.isEmpty()) { logEntry("Opponent's deck is empty — nothing removed"); return; }
				CardData top = oppDeck.pollFirst();
				mw.gameState.addToPermanentRfpFromDeck(top, !isP1);
				if (isP1) mw.refreshP2DeckLabel(); else mw.refreshP1DeckLabel();
				PlayableEntry entry = new PlayableEntry(PlayableEntry.SourceZone.RFP,
						costReduction, anyElement, false, false, false);
				mw.registerBorrowedPlayable(isP1, top, entry);
				logEntry((isP1 ? "" : "[P2] ") + "Opponent's top deck card (" + top.name()
						+ ") removed from game — castable as your own"
						+ (costReduction > 0 ? " (cost -" + costReduction + ")" : "")
						+ (anyElement ? " [any Element]" : ""));
			}

			@Override public void chooseFromOpponentBzMakeCastable(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters) {
				List<CardData> oppBz = mw.bzCardsProtectedFromOppChoice(!isP1)
						? List.<CardData>of()   // Kalmia 18-090R — nothing there may be chosen
						: isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone();
				List<CardData> candidates = new ArrayList<>();
				for (CardData c : oppBz) {
					if (c.isForward() && inclForwards) candidates.add(c);
					else if (c.isBackup() && inclBackups) candidates.add(c);
					else if (c.countsAsMonster() && inclMonsters) candidates.add(c);
				}
				if (candidates.isEmpty()) {
					logEntry("No eligible card in opponent's Break Zone — effect fizzles");
					return;
				}
				CardData picked = pickChosenCard("chooseFromOpponentBzMakeCastable", candidates, "a card in your Break Zone",
						() -> mw.chooseCardFromBzDialog(candidates, "Choose 1 card in opponent's Break Zone"),
						() -> IntStream.range(0, candidates.size()).boxed()
								.max(Comparator.comparingInt(i -> mw.cpuSeat().worthInHand(candidates.get(i)))).orElse(0));
				if (picked == null) return;
				List<CardData> ownerBz = isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone();
				ownerBz.remove(picked);
				mw.gameState.addToPermanentRfp(picked);
				if (isP1) mw.refreshP2BreakLabel(); else mw.refreshP1BreakLabel();
				PlayableEntry entry = new PlayableEntry(PlayableEntry.SourceZone.RFP, 0, false, false, false, false);
				mw.registerBorrowedPlayable(isP1, picked, entry);
				logEntry((isP1 ? "" : "[P2] ") + picked.name()
						+ " removed from opponent's Break Zone — castable as your own during this game");
			}

			@Override public void chooseSummonsFromBzMakeCastable(int count, boolean eitherBz,
					boolean expiresThisTurn, boolean rfgAfterUse, boolean freeCast) {
				// "Choose 2 Summons" with one there is no legal choice (rule 11.8.9): 23-067R
				// Shantotto's FAQ — "Two Summons must be selected. If only one Summon is present in
				// the Break Zone, it is not possible to select it." One from each zone makes two.
				List<CardData> settled = settledCards("chooseSummonsFromBzMakeCastable");
				int available = summonsChoosableFromBz(eitherBz).size();
				if (settled == null && available < count) {
					logEntry("Only " + available + " Summon(s) to choose from, " + count + " required — effect fizzles");
					markEffectFizzled();
					return;
				}
				List<CardData> ownBz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> oppBz = isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone();
				List<CardData> chosen = new ArrayList<>(settled == null ? List.of() : settled);
				for (int picks = 0; settled == null && picks < count; picks++) {
					List<CardData> candidates = summonsChoosableFromBz(eitherBz);
					candidates.removeIf(c -> MainWindow.identityIndexOf(chosen, c) >= 0);
					if (candidates.isEmpty()) break;
					// The controller's Break Zone first, then their opponent's — the same order on
					// both clients, since it is the same player's.
					CardData picked = pickCard(candidates, "a Summon from a Break Zone",
							() -> mw.chooseCardFromBzDialog(candidates, "Choose a Summon from the Break Zone"),
							() -> cpuSummonToCast(candidates));
					if (picked == null) break;
					chosen.add(picked);
				}
				if (choosingOnly) { recordChosenOnly(chosen); return; }
				for (CardData picked : chosen) {
					// The pick may come from either Break Zone; try our own first, then the opponent's.
					// addToPermanentRfp resolves the card's true owner from the identity map.
					boolean inOwnBz = ownBz.remove(picked);
					if (!inOwnBz) oppBz.remove(picked);
					mw.gameState.addToPermanentRfp(picked);
					mw.refreshP1BreakLabel(); mw.refreshP2BreakLabel();
					PlayableEntry entry = new PlayableEntry(PlayableEntry.SourceZone.RFP, 0, false,
							freeCast, rfgAfterUse, expiresThisTurn);
					mw.registerBorrowedPlayable(isP1, picked, entry);
					logEntry((isP1 ? "" : "[P2] ") + picked.name()
							+ " removed from game — castable as your own"
							+ (expiresThisTurn ? " this turn" : " during this game")
							+ (freeCast ? " without paying its cost" : ""));
				}
			}

			/**
			 * The Summons {@link #chooseSummonsFromBzMakeCastable} may choose: the controller's Break
			 * Zone first, then (when {@code eitherBz}) the opponent's — skipping any already borrowed,
			 * and the opponent's whole zone when it is shielded from removal or from being chosen.
			 */
			private List<CardData> summonsChoosableFromBz(boolean eitherBz) {
				List<CardData> candidates = new ArrayList<>();
				List<CardData> ownBz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> oppBz = isP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone();
				for (CardData c : ownBz) if (c.isSummon() && !mw.bzPlayableP1.containsKey(c) && !mw.bzPlayableP2.containsKey(c)) candidates.add(c);
				// Two shields on the same half of this choice: one against removal from the
				// game specifically, one against being chosen at all (Kalmia 18-090R).
				if (eitherBz && !mw.bzSummonsProtectedFromOppRfg(!isP1)
						&& !mw.bzCardsProtectedFromOppChoice(!isP1))
					for (CardData c : oppBz) if (c.isSummon() && !mw.bzPlayableP1.containsKey(c) && !mw.bzPlayableP2.containsKey(c)) candidates.add(c);
				return candidates;
			}

			@Override public void armNextOwnSummonRecast(int maxCost) {
				mw.turn(isP1).summonRecastArmedMaxCost = maxCost;
				logEntry((isP1 ? "" : "[P2] ") + "Next Summon of cost " + maxCost
						+ " or less cast from hand: removed from the game instead of the Break Zone,"
						+ " then cast again free");
			}

			/**
			 * This player casts {@code summon} without paying its cost, now, out of the Break Zone it is in; it is removed from
			 * the game after use. It stays there when it cannot be cast, and when a player who {@code may} cast it passes on it.
			 */
			private void castFreeFromBreakZone(CardData summon, boolean may) {
				String side = isP1 ? "" : "[P2] ";
				if (!castableByEffect(summon)) {
					logEntry(side + summon.name() + " cannot be cast now — it stays in the Break Zone");
					return;
				}
				if (may) {
					List<Integer> answer = mw.decide(PlayerChoice.by(isP1, ChoiceKind.MAY)
							.prompting("Waiting for your opponent to decide on a free Summon...")
							.locally(() -> List.of(mw.showEffectOptionDialog(
									"Cast " + summon.name() + " without paying the cost?\nIt is removed from the game after use.",
									"May Cast Summon", new Object[]{"Cast", "Decline"}) == 0 ? 1 : 0))
							.byCpu(()   -> List.of(cpuCouldUse(summon) ? 1 : 0))
							.legalWhen(a -> a.size() == 1 && (a.get(0) == 0 || a.get(0) == 1),
									"a yes or a no is the only answer that fits"));
					if (answer.isEmpty() || answer.get(0) != 1) {
						logEntry(side + "Declined to cast " + summon.name());
						return;
					}
				}
				boolean inP1Zone = MainWindow.identityIndexOf(mw.gameState.getP1BreakZone(), summon) >= 0;
				List<CardData> bz = inP1Zone ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				int at = MainWindow.identityIndexOf(bz, summon);
				if (at < 0) return;
				bz.remove(at);
				if (inP1Zone) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
				mw.rfgAfterUseSummons.add(summon);
				mw.castSummonFreeNow(isP1, summon, "Break Zone");
			}

			@Override public void chooseSummonInBzByMaxCostFreeCastRfgAfterUse(int maxCost,
					Set<String> excludedElements, boolean opponentZone, String elementFilter, boolean may) {
				// Kalmia 18-090R shields a player's whole Break Zone from the other player's
				// effects — checked only when reaching across, never against your own zone.
				if (opponentZone && mw.bzCardsProtectedFromOppChoice(!isP1)) {
					logEntry("Opponent's Break Zone cannot be chosen from — effect fizzles");
					return;
				}
				boolean readP1Bz = opponentZone != isP1;
				List<CardData> bz = readP1Bz ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<CardData> candidates = new ArrayList<>();
				for (CardData c : bz) {
					if (!c.isSummon() || c.cost() > maxCost) continue;
					// A Multi-Element Summon qualifies on any one of its Elements, and is excluded
					// by any one of them — the positive and negative filters read it the same way.
					if (elementFilter != null && !c.containsElement(elementFilter)) continue;
					boolean excluded = false;
					for (String e : excludedElements) if (c.containsElement(e)) { excluded = true; break; }
					if (excluded) continue;
					candidates.add(c);
				}
				String elemLabel = elementFilter != null ? elementFilter + " " : "";
				String zoneLabel = opponentZone ? "opponent's Break Zone" : "Break Zone";
				if (candidates.isEmpty()) {
					logEntry((isP1 ? "" : "[P2] ") + "No " + elemLabel + "Summon of cost ≤ " + maxCost
							+ " in " + zoneLabel + " — effect fizzles");
					return;
				}
				CardData picked = pickChosenCard("chooseSummonInBzByMaxCostFreeCastRfgAfterUse", candidates, "a Summon in a Break Zone",
						() -> mw.chooseCardFromBzDialog(candidates,
								"Choose a " + elemLabel + "Summon of cost ≤ " + maxCost + " in " + zoneLabel),
						() -> cpuSummonToCast(candidates));
				if (picked != null) castFreeFromBreakZone(picked, may);
			}

			@Override public void chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg(int count) {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				List<ForwardTarget> eligible = new ArrayList<>();
				for (int i = 0; i < bz.size(); i++)
					if (bz.get(i).isSummon())
						eligible.add(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BREAK_ZONE));
				if (eligible.isEmpty()) {
					logEntry((isP1 ? "" : "[P2] ") + "No Summon in Break Zone — effect fizzles");
					return;
				}
				// The AI names the dearest Summons it can, one per cost — the offer it would rather
				// have either half of, since the opponent is about to take the better one away. It casts
				// what is left at once, so those it has a use for come first.
				Supplier<List<ForwardTarget>> cpuChoose = () -> {
					List<ForwardTarget> byCostDesc = eligible.stream()
							.sorted(Comparator.comparing((ForwardTarget t) -> cpuCouldUse(bz.get(t.idx())))
									.thenComparingInt(t -> bz.get(t.idx()).cost()).reversed())
							.toList();
					List<ForwardTarget> out = new ArrayList<>();
					List<CardData> taken = new ArrayList<>();
					for (ForwardTarget t : byCostDesc) {
						if (out.size() >= count) break;
						CardData c = bz.get(t.idx());
						if (!PickGate.DISTINCT_COSTS.allows(taken, c)) continue;
						out.add(t);
						taken.add(c);
					}
					return out;
				};
				List<ForwardTarget> chosen = mw.selectBreakZoneTargets(isP1, eligible, bz, count,
						PickGate.DISTINCT_COSTS,
						"Choose " + count + " Summons in your Break Zone",
						"Waiting for your opponent to choose " + count + " Summons in their Break Zone...",
						cpuChoose);
				if (chosen.isEmpty()) {
					logEntry((isP1 ? "" : "[P2] ") + "No Summon chosen — effect fizzles");
					return;
				}
				StringBuilder named = new StringBuilder();
				for (ForwardTarget t : chosen) {
					if (named.length() > 0) named.append(", ");
					named.append(bz.get(t.idx()).name());
				}
				logEntry((isP1 ? "" : "[P2] ") + "Chose " + named + " — opponent selects 1 of them");
				// The opponent takes the dearest on offer: they are removing an option, so the one
				// worth most is the one worth denying.
				Supplier<List<ForwardTarget>> cpuSelect = () -> List.of(chosen.stream()
						.max(java.util.Comparator.comparingInt(t -> bz.get(t.idx()).cost()))
						.orElse(chosen.get(0)));
				List<ForwardTarget> denied = mw.selectBreakZoneTargets(!isP1, chosen, bz, 1,
						PickGate.ANY,
						"Select 1 Summon among them — your opponent may cast the other",
						"Waiting for your opponent to select 1 of the Summons...",
						cpuSelect);
				// No answer leaves nothing selected, and every Summon on offer is then "the other".
				// Reading it the other way — treating an unanswered select as denying them all —
				// would give the opponent a better outcome than the choice they declined to make.
				ForwardTarget kept = denied.isEmpty() ? null : denied.get(0);
				if (kept != null)
					logEntry("Opponent selected " + bz.get(kept.idx()).name());
				// Cards rather than positions: each cast moves the ones behind it.
				List<CardData> others = chosen.stream().filter(t -> kept == null || t.idx() != kept.idx())
						.map(t -> bz.get(t.idx())).toList();
				if (others.isEmpty()) logEntry("No Summon left over — nothing to cast");
				for (CardData summon : others) castFreeFromBreakZone(summon, true);
			}

			@Override public void searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(int count) {
				mw.searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(isP1, count);
			}

			@Override public void searchSummonRfgFreeCastThisTurn(int maxCost, String element) {
				mw.searchSummonRfgFreeCastThisTurn(isP1, maxCost, element);
			}

			@Override public void searchSummonRfgThenCastFree(int maxCost, String element) {
				mw.searchSummonRfgThenCastFree(isP1, maxCost, element);
			}


	// =========================================================================================
	// Counting queries: field, Break Zone, RFG, hand
	// =========================================================================================
			@Override public List<FieldAbility> getActiveFieldAbilities() {
				List<FieldAbility> active = new ArrayList<>();
				for (CardData c : mw.p1ForwardCards) active.addAll(c.fieldAbilities());
				for (CardData c : mw.p1MonsterCards)  active.addAll(c.fieldAbilities());
				for (CardData c : mw.p1BackupCards)   if (c != null) active.addAll(c.fieldAbilities());
				for (CardData c : mw.p2ForwardCards)  active.addAll(c.fieldAbilities());
				for (CardData c : mw.p2MonsterCards)  active.addAll(c.fieldAbilities());
				for (CardData c : mw.p2BackupCards)   if (c != null) active.addAll(c.fieldAbilities());
				return active;
			}

			@Override public int ownDamageCount() { return isP1 ? p1DamageCount() : p2DamageCount(); }
			@Override public boolean triggeringCardEnteredWithoutPayingCost() { return !mw.lastCardWasCast; }

			@Override public boolean revealOpponentTopCardIsType(String type) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP2MainDeck() : mw.gameState.getP1MainDeck();
				CardData top = deck.peekFirst();
				if (top == null) {
					logEntry("Reveal opponent's top card: their deck is empty");
					return false;
				}
				// Named in the shared log: a reveal is public, and the card stays on top either way.
				boolean matches = switch (type.toLowerCase(java.util.Locale.ROOT)) {
					case "forward"   -> top.isForward();
					case "backup"    -> top.isBackup();
					case "monster"   -> top.countsAsMonster();
					case "summon"    -> top.isSummon();
					case "character" -> top.isForward() || top.isBackup() || top.isMonster();
					default          -> false;
				};
				logEntry("Revealed opponent's top card: " + top.name() + " (" + top.type() + ") — "
						+ (matches ? "is" : "is not") + " a " + type);
				mw.noteKnownInDeck(top);
				return matches;
			}

			@Override public int revealOpponentTopCardCost() {
				Deque<CardData> deck = isP1 ? mw.gameState.getP2MainDeck() : mw.gameState.getP1MainDeck();
				CardData top = deck.peekFirst();
				if (top == null) {
					logEntry("Reveal opponent's top card: their deck is empty");
					return -1;
				}
				// Named in the shared log, as the type-reading twin above does: the reveal is public
				// and the card stays on top either way.
				logEntry("Revealed opponent's top card: " + top.name() + " (cost " + top.cost() + ")");
				mw.noteKnownInDeck(top);
				return top.cost();
			}

			@Override public int revealAnyNumberFromHandDistinctElements() {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				if (hand.isEmpty()) { logEntry("Reveal from hand: hand is empty — 0 Elements"); return 0; }
				List<CardData> shown = revealAnyNumberFromHand(hand);
				Set<String> elements = new java.util.LinkedHashSet<>();
				for (CardData c : shown) elements.addAll(elementsOf(c));
				logRevealed(shown, elements.size() + " different Element(s)");
				return elements.size();
			}

			@Override public int revealAnyNumberFromHandMatching(Predicate<CardData> eligible, String label) {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<CardData> offered = new ArrayList<>();
				for (CardData c : hand) if (eligible.test(c)) offered.add(c);
				if (offered.isEmpty()) { logEntry("Reveal from hand: no " + label + " in hand — 0 revealed"); return 0; }
				List<CardData> shown = revealAnyNumberFromHand(offered);
				logRevealed(shown, shown.size() + " " + label + "(s)");
				return shown.size();
			}

			@Override public Map<String, Integer> revealAnyNumberFromHandElementCounts() {
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				if (hand.isEmpty()) { logEntry("Reveal from hand: hand is empty"); return Map.of(); }
				List<CardData> shown = revealAnyNumberFromHand(hand);
				Map<String, Integer> counts = new java.util.LinkedHashMap<>();
				// Each Element a card prints counts it once, so a Water/Fire card is a Fire card
				// and a Water card at the same time — how Arciela satisfies both thresholds at
				// once off a hand that is short of either on its own.
				for (CardData c : shown)
					for (String e : elementsOf(c)) counts.merge(e, 1, Integer::sum);
				logRevealed(shown, counts.isEmpty() ? "no Elements"
						: counts.entrySet().stream().map(e -> e.getValue() + " " + e.getKey())
								.collect(Collectors.joining(", ")));
				return counts;
			}

			@Override public ForwardTarget triggeringEnteredForwardTarget() {
				CardData entered = mw.triggeringEnteredCard;
				if (entered == null) return null;
				for (int i = 0; i < mw.p1ForwardCards.size(); i++)
					if (mw.p1ForwardCards.get(i) == entered) return new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD);
				for (int i = 0; i < mw.p2ForwardCards.size(); i++)
					if (mw.p2ForwardCards.get(i) == entered) return new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
				return null;
			}

			@Override public CardData triggeringEnteredCard() { return mw.triggeringEnteredCard; }

			@Override public boolean enteredFieldByAbilityOfCategory(CardData card, String category) {
				CardData cause = card == null ? null : mw.enteredFieldByAbilityOf.get(card);
				return cause != null && !cause.isSummon() && meetsCategoryFilter(cause, category);
			}

			@Override public boolean enteredFieldByAbilityOfCardName(CardData card, String cardName) {
				CardData cause = card == null ? null : mw.enteredFieldByAbilityOf.get(card);
				return cause != null && !cause.isSummon() && meetsCardNameFilter(cause, cardName);
			}

			@Override public List<CardData> cardsDiscardedToCastList(CardData card) {
				return card != null && mw.lastCastPaymentCard == card
						? new ArrayList<>(mw.lastCastPaymentDiscards) : List.of();
			}

			@Override public List<CardData> cardsRemovedByThisAbilitysCost() {
				return List.copyOf(mw.lastRfgCostCards);
			}

			@Override public int selfCardsDrawnThisTurn() {
				return mw.turn(isP1).cardsDrawnThisTurn;
			}

			@Override public int selfCrystalsPaidThisTurn() {
				return mw.turn(isP1).crystalsPaidThisTurn;
			}

			@Override public int triggeringEnteredCardPower() {
				CardData entered = mw.triggeringEnteredCard;
				if (entered == null) return 0;
				int idx = mw.p1ForwardCards.indexOf(entered);
				if (idx >= 0) return Math.max(0, mw.effectiveP1ForwardPower(idx));
				idx = mw.p2ForwardCards.indexOf(entered);
				if (idx >= 0) return Math.max(0, mw.effectiveP2ForwardPower(idx));
				return 0;   // already gone from the field — nothing left to deal its power
			}
			@Override public int p1DamageCount() { return mw.gameState.getP1DamageZone().size(); }
			@Override public int p2DamageCount() { return mw.gameState.getP2DamageZone().size(); }

			@Override public int opponentHandSize() {
				return (isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand()).size();
			}

			@Override public int yourHandSize() {
				return (isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).size();
			}

			@Override public int countSelfFieldCardsExcluding(boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, CardData excluded) {
				int count = 0;
				if (inclForwards || inclMonsters) for (CardData c : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards)
					if (c != excluded && (inclForwards || c.alsoCountsAsMonster())) count++;
				if (inclBackups) for (CardData c : isP1 ? mw.p1BackupCards : mw.p2BackupCards)
					if (c != null && c != excluded) count++;
				if (inclMonsters) for (CardData c : isP1 ? mw.p1MonsterCards : mw.p2MonsterCards)
					if (c != excluded) count++;
				return count;
			}

			@Override public int countP1FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter) {
				return countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, null);
			}

			@Override public int countP1FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter) {
				return countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, null);
			}

			@Override public int countP1FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter) {
				return countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter, -1);
			}

			/**
			 * Job and card name are ANDed here, unlike in the selections — deliberately, and not
			 * an oversight to "fix" later. A caller wanting the union of the two asks three times
			 * and subtracts: job, name, then both, the last of which is this method's conjunctive
			 * answer (see the "for each Job X or Card Name Y" scaling sources in
			 * {@code ActionResolverChoose}). Making this OR would make that overlap term the union
			 * itself, and the inclusion-exclusion would undercount every time.
			 */
			@Override public int countP1FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter, int costFilter) {
				int count = 0;
				if (inclForwards || inclMonsters) for (CardData c : mw.p1ForwardCards) {
					if (!inclForwards && !c.alsoCountsAsMonster()) continue;
					if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!meetsCategoryFilter(c, categoryFilter)) continue;
					if (elementFilter != null && !mw.effectiveContainsElement(c, elementFilter)) continue;
					if (costFilter != -1 && c.cost() != costFilter) continue;
					count++;
				}
				if (inclBackups) for (CardData c : mw.p1BackupCards) {
					if (c == null) continue;
					if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!meetsCategoryFilter(c, categoryFilter)) continue;
					if (elementFilter != null && !mw.effectiveContainsElement(c, elementFilter)) continue;
					if (costFilter != -1 && c.cost() != costFilter) continue;
					count++;
				}
				if (inclMonsters) for (CardData c : mw.p1MonsterCards) {
					if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!meetsCategoryFilter(c, categoryFilter)) continue;
					if (elementFilter != null && !mw.effectiveContainsElement(c, elementFilter)) continue;
					if (costFilter != -1 && c.cost() != costFilter) continue;
					count++;
				}
				return count;
			}

			@Override public int countP1BreakZoneCards(String cardNameFilter, String jobFilter) {
				int count = 0;
				for (CardData c : mw.gameState.getP1BreakZone()) {
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!CardFilters.meetsJobFilter(c, jobFilter)) continue;
					count++;
				}
				return count;
			}

			@Override public int countP2BreakZoneCards(String cardNameFilter, String jobFilter) {
				int count = 0;
				for (CardData c : mw.gameState.getP2BreakZone()) {
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!CardFilters.meetsJobFilter(c, jobFilter)) continue;
					count++;
				}
				return count;
			}

			@Override public int countP1BreakZoneCardsByType(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons) {
				return countBreakZoneByType(mw.gameState.getP1BreakZone(), inclForwards, inclBackups, inclMonsters, inclSummons, null, -1);
			}

			@Override public int countP2BreakZoneCardsByType(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons) {
				return countBreakZoneByType(mw.gameState.getP2BreakZone(), inclForwards, inclBackups, inclMonsters, inclSummons, null, -1);
			}

			@Override public int countP1BreakZoneCardsOfCategory(String category, boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, boolean inclSummons) {
				return countBreakZoneByType(ofCategory(mw.gameState.getP1BreakZone(), category),
						inclForwards, inclBackups, inclMonsters, inclSummons, null, -1);
			}

			@Override public int countP2BreakZoneCardsOfCategory(String category, boolean inclForwards,
					boolean inclBackups, boolean inclMonsters, boolean inclSummons) {
				return countBreakZoneByType(ofCategory(mw.gameState.getP2BreakZone(), category),
						inclForwards, inclBackups, inclMonsters, inclSummons, null, -1);
			}

			@Override public int countP1BreakZoneMatching(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons, String elementFilter, int maxCost) {
				return countBreakZoneByType(mw.gameState.getP1BreakZone(), inclForwards, inclBackups, inclMonsters, inclSummons, elementFilter, maxCost);
			}

			@Override public int countP2BreakZoneMatching(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, boolean inclSummons, String elementFilter, int maxCost) {
				return countBreakZoneByType(mw.gameState.getP2BreakZone(), inclForwards, inclBackups, inclMonsters, inclSummons, elementFilter, maxCost);
			}

			@Override public int countP1RfgCards(String cardNameFilter, String jobFilter) {
				int count = 0;
				for (CardData c : mw.gameState.getP1RemovedFromGame()) {
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!CardFilters.meetsJobFilter(c, jobFilter)) continue;
					count++;
				}
				return count;
			}

			@Override public int countP2RfgCards(String cardNameFilter, String jobFilter) {
				int count = 0;
				for (CardData c : mw.gameState.getP2RemovedFromGame()) {
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!CardFilters.meetsJobFilter(c, jobFilter)) continue;
					count++;
				}
				return count;
			}

			@Override public int countP1PutFromFieldToBzThisTurn(String type, String category) {
				return countPutFromFieldToBzThisTurn(true, type, category);
			}

			@Override public int countP2PutFromFieldToBzThisTurn(String type, String category) {
				return countPutFromFieldToBzThisTurn(false, type, category);
			}

			@Override public int countP2FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter) {
				return countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, null);
			}

			@Override public int countP2FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter) {
				return countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, null);
			}

			@Override public int countP2FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter) {
				return countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter, -1);
			}

			/** Conjunctive for the reason {@link #countP1FieldCards} is — the overlap term. */
			@Override public int countP2FieldCards(boolean inclForwards, boolean inclBackups,
					boolean inclMonsters, String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter, int costFilter) {
				int count = 0;
				if (inclForwards || inclMonsters) for (CardData c : mw.p2ForwardCards) {
					if (!inclForwards && !c.alsoCountsAsMonster()) continue;
					if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!meetsCategoryFilter(c, categoryFilter)) continue;
					if (elementFilter != null && !mw.effectiveContainsElement(c, elementFilter)) continue;
					if (costFilter != -1 && c.cost() != costFilter) continue;
					count++;
				}
				if (inclBackups) for (CardData c : mw.p2BackupCards) {
					if (c == null) continue;
					if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!meetsCategoryFilter(c, categoryFilter)) continue;
					if (elementFilter != null && !mw.effectiveContainsElement(c, elementFilter)) continue;
					if (costFilter != -1 && c.cost() != costFilter) continue;
					count++;
				}
				if (inclMonsters) for (CardData c : mw.p2MonsterCards) {
					if (!mw.meetsJobFilterEffective(c, jobFilter)) continue;
					if (!meetsCardNameFilter(c, cardNameFilter)) continue;
					if (!meetsCategoryFilter(c, categoryFilter)) continue;
					if (elementFilter != null && !mw.effectiveContainsElement(c, elementFilter)) continue;
					if (costFilter != -1 && c.cost() != costFilter) continue;
					count++;
				}
				return count;
			}


	// =========================================================================================
	// Condition checks and per-turn history
	// =========================================================================================
			@Override public boolean controlConditionMet(ControlCondition cond) {
				return mw.controlConditionMet(cond, isP1);
			}

			@Override public boolean controlConditionMetExcluding(ControlCondition cond, String excludeName) {
				// The resolving card is the one whose text this is, so "other than [its own name]" is
				// that card alone — 2-020C Imitation Liegeman, a Multicard, counts a second copy.
				CardData resCard = mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
				return mw.controlConditionMetExcluding(cond, excludeName, isP1, resCard);
			}

			@Override public boolean opponentControlsCard(String cardType, String cardCondition) {
				boolean oppIsP1 = !isP1;
				String norm = cardType == null ? null : cardType.toLowerCase().replaceAll("s$", "");
				if (norm == null || norm.equals("forward") || norm.equals("character")) {
					List<CardData>  fwds   = oppIsP1 ? mw.p1ForwardCards  : mw.p2ForwardCards;
					List<Integer>   dmg    = oppIsP1 ? mw.p1ForwardDamage  : mw.p2ForwardDamage;
					List<CardState> states = oppIsP1 ? mw.p1ForwardStates  : mw.p2ForwardStates;
					for (int i = 0; i < fwds.size(); i++) {
						int d = i < dmg.size()    ? dmg.get(i)    : 0;
						CardState s = i < states.size() ? states.get(i) : CardState.ACTIVE;
						if (CardFilters.meetsTargetCondition(s, d, mw.isForwardAttacking(oppIsP1, i),
								mw.isForwardBlocking(oppIsP1, i), cardCondition)) return true;
					}
				}
				if (norm == null || norm.equals("monster") || norm.equals("character")) {
					List<CardData>  mons   = oppIsP1 ? mw.p1MonsterCards  : mw.p2MonsterCards;
					List<CardState> states = oppIsP1 ? mw.p1MonsterStates : mw.p2MonsterStates;
					for (int i = 0; i < mons.size(); i++) {
						CardState s = i < states.size() ? states.get(i) : CardState.ACTIVE;
						if (CardFilters.meetsTargetCondition(s, 0, false, false, cardCondition)) return true;
					}
				}
				if (norm == null || norm.equals("backup") || norm.equals("character")) {
					CardData[] bkps = oppIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
					for (CardData c : bkps) {
						if (c != null && CardFilters.meetsTargetCondition(CardState.ACTIVE, 0, false, false, cardCondition)) return true;
					}
				}
				return false;
			}

			@Override public int countOppFieldCardsWithCondition(boolean inclForwards, boolean inclBackups, boolean inclMonsters, String condition) {
				boolean oppIsP1 = !isP1;
				int count = 0;
				if (inclForwards) {
					List<CardData>  fwds   = oppIsP1 ? mw.p1ForwardCards  : mw.p2ForwardCards;
					List<Integer>   dmg    = oppIsP1 ? mw.p1ForwardDamage  : mw.p2ForwardDamage;
					List<CardState> states = oppIsP1 ? mw.p1ForwardStates  : mw.p2ForwardStates;
					for (int i = 0; i < fwds.size(); i++) {
						int d = i < dmg.size()    ? dmg.get(i)    : 0;
						CardState s = i < states.size() ? states.get(i) : CardState.ACTIVE;
						if (CardFilters.meetsTargetCondition(s, d, mw.isForwardAttacking(oppIsP1, i),
								mw.isForwardBlocking(oppIsP1, i), condition)) count++;
					}
				}
				if (inclMonsters) {
					List<CardData>  mons   = oppIsP1 ? mw.p1MonsterCards  : mw.p2MonsterCards;
					List<CardState> states = oppIsP1 ? mw.p1MonsterStates : mw.p2MonsterStates;
					for (int i = 0; i < mons.size(); i++) {
						CardState s = i < states.size() ? states.get(i) : CardState.ACTIVE;
						if (CardFilters.meetsTargetCondition(s, 0, false, false, condition)) count++;
					}
				}
				if (inclBackups) {
					CardData[]  bkps   = oppIsP1 ? mw.p1BackupCards  : mw.p2BackupCards;
					CardState[] states = oppIsP1 ? mw.p1BackupStates : mw.p2BackupStates;
					for (int i = 0; i < bkps.length; i++) {
						if (bkps[i] == null) continue;
						CardState s = states[i] != null ? states[i] : CardState.ACTIVE;
						if (CardFilters.meetsTargetCondition(s, 0, false, false, condition)) count++;
					}
				}
				return count;
			}

			@Override public boolean selfReceivedDamageThisTurn() {
				return mw.turn(isP1).receivedDamageThisTurn;
			}

			@Override public boolean sourceUsedSpecialThisTurn(CardData source, String specialName) {
				if (source == null || specialName == null) return false;
				// The record Gogo's Mimic already keeps, read for a second purpose: it lists every
				// Special activated this turn with the card that activated it, which is exactly the
				// question Rapid Fire asks. Identity on the source — what this Bartz has done, not
				// what a second copy of him did.
				for (UsedSpecialAbility used : mw.specialAbilitiesUsedThisTurn)
					if (used.source() == source
							&& used.ability().abilityName().equalsIgnoreCase(specialName.trim()))
						return true;
				return false;
			}

			@Override public boolean ownForwardFormedPartyThisTurn() {
				return mw.turn(isP1).formedPartyThisTurn;
			}

			@Override public boolean opponentDiscardedFromHandDueToYourEffectsThisTurn() {
				// The flag is kept on the causing player's own turn state, which is why this reads
				// this seat's rather than the opponent's — the same side CostCalculator reads it on
				// for Cloud of Darkness 14-130H and Mustadio 16-040R.
				return mw.turn(isP1).causedOpponentDiscardThisTurn;
			}

			@Override public int forwardsAttackingThisTurnCount() {
				// Keys are Forwards, so size() counts cards rather than declarations — a Forward
				// with a second attack is already in the map. The map spans both sides and is
				// emptied with the rest of the turn state, which is the window the wording names.
				return mw.attacksMadeThisTurn.size();
			}

			@Override public int forwardsAttackingThisTurnCount(String categoryFilter) {
				int n = 0;
				for (CardData c : mw.attacksMadeThisTurn.keySet())
					if (meetsCategoryFilter(c, categoryFilter)) n++;
				return n;
			}

			@Override public boolean characterYouControlledAttackedThisTurn(Predicate<CardData> test) {
				if (isP1 != (mw.gameState.getCurrentPlayer() == GameState.Player.P1)) return false;
				for (CardData c : mw.attacksMadeThisTurn.keySet()) if (test.test(c)) return true;
				return false;
			}

			@Override public int ownFieldCount(String cardType) {
				String t = cardType.toLowerCase().replaceAll("s$", "");
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				CardData[]     bkps = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				int count = 0;
				if (t.equals("forward")   || t.equals("character")) count += fwds.size();
				if (t.equals("monster")   || t.equals("character")) count += mons.size();
				if (t.equals("backup")    || t.equals("character")) { for (CardData c : bkps) if (c != null) count++; }
				return count;
			}

			@Override public int ownFieldCountByCategory(String category, String type) {
				String t = type.toLowerCase().replaceAll("s$", "");
				List<CardData> all = new ArrayList<>();
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				CardData[]     bkps = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				if (t.equals("forward")   || t.equals("character")) all.addAll(fwds);
				if (t.equals("monster")   || t.equals("character")) all.addAll(mons);
				if (t.equals("backup")    || t.equals("character")) { for (CardData c : bkps) if (c != null) all.add(c); }
				return (int) all.stream().filter(c -> meetsCategoryFilter(c, category)).count();
			}

			@Override public boolean selfHasSummonInBreakZone() {
				List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				return bz.stream().anyMatch(CardData::isSummon);
			}

			@Override public int opponentDamageCount() {
				return (isP1 ? mw.gameState.getP2DamageZone() : mw.gameState.getP1DamageZone()).size();
			}

			@Override public int selfCardsCastThisTurn() { return mw.turn(isP1).cardsCastThisTurn; }

			@Override public int countCardsNamedCastThisTurn(String name) {
				Map<String, Integer> counts = mw.turn(isP1).castCountByNameThisTurn;
				return counts.getOrDefault(name.toLowerCase(java.util.Locale.ROOT), 0);
			}

			@Override public boolean selfSummonCastThisTurn() { return mw.turn(isP1).summonCastThisTurn; }

			@Override public int selfForwardCount() {
				return isP1 ? mw.p1ForwardCards.size() : mw.p2ForwardCards.size();
			}

			@Override public int opponentForwardCount() {
				return isP1 ? mw.p2ForwardCards.size() : mw.p1ForwardCards.size();
			}

			@Override public int selfFieldCount(String element, boolean inclForwards, boolean inclBackups, boolean inclMonsters) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				CardData[]     bkps = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				int count = 0;
				if (inclForwards) for (CardData c : fwds) if (element == null || mw.effectiveContainsElement(c, element)) count++;
				if (inclBackups)  for (CardData c : bkps) if (c != null && (element == null || mw.effectiveContainsElement(c, element))) count++;
				if (inclMonsters) for (CardData c : mons) if (element == null || mw.effectiveContainsElement(c, element)) count++;
				return count;
			}

			@Override public int selfDistinctElementCount(boolean inclForwards, boolean inclBackups, boolean inclMonsters) {
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				CardData[]     bkps = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				java.util.Set<String> elems = new java.util.HashSet<>();
				if (inclForwards) for (CardData c : fwds) for (String e : c.element().split("/")) elems.add(e);
				if (inclBackups)  for (CardData c : bkps) { if (c != null) for (String e : c.element().split("/")) elems.add(e); }
				if (inclMonsters) for (CardData c : mons) for (String e : c.element().split("/")) elems.add(e);
				return elems.size();
			}

			@Override public int p1BreakZoneDistinctElementCount() {
				return breakZoneDistinctElementCount(mw.gameState.getP1BreakZone());
			}

			@Override public int p2BreakZoneDistinctElementCount() {
				return breakZoneDistinctElementCount(mw.gameState.getP2BreakZone());
			}

			@Override public boolean isExBurst() { return exBurst; }
			@Override public boolean castWasPaidByBackupsOnly() { return mw.lastCastWasPaidByBackupsOnly; }
			@Override public boolean sourceEnteredViaWarp() {
				// The resolving ability's own card, by identity: the placement flag is gone by the time
				// a trigger resolves off the Stack. The flag answers only outside any resolution.
				CardData src = mw.currentAbilitySource;
				return src != null ? mw.enteredViaWarp.contains(src) : mw.lastCardWarpedIn;
			}
			@Override public boolean sourceEnteredByCast() {
				CardData src = mw.currentAbilitySource;
				return src != null ? mw.enteredByCast.contains(src) : mw.lastCardWasCast;
			}


	// =========================================================================================
	// Monsters as temporary Forwards; special abilities
	// =========================================================================================
			@Override public void makeMonsterTemporaryForward(CardData source, int power) {
				// By identity: two copies of a Multi-card Monster (4-018R Bomb) are two cards,
				// and the one promoted is the one whose ability it was.
				if (isP1) {
					int idx = MainWindow.identityIndexOf(mw.p1MonsterCards, source);
					if (idx < 0) { mw.makeP1BackupTemporaryForward(source, power); return; }
					mw.p1MonsterTempForwardPower.put(source, power);
					mw.endOfTurnEffects.add(ctx -> {
						mw.p1MonsterTempForwardPower.remove(source);
						int stillIdx = MainWindow.identityIndexOf(mw.p1MonsterCards, source);
						if (stillIdx >= 0) mw.refreshP1MonsterSlot(stillIdx);
					});
					mw.refreshP1MonsterSlot(idx);
				} else {
					int idx = MainWindow.identityIndexOf(mw.p2MonsterCards, source);
					if (idx < 0) { mw.makeP2BackupTemporaryForward(source, power); return; }
					mw.p2MonsterTempForwardPower.put(source, power);
					mw.endOfTurnEffects.add(ctx -> {
						mw.p2MonsterTempForwardPower.remove(source);
						int stillIdx = MainWindow.identityIndexOf(mw.p2MonsterCards, source);
						if (stillIdx >= 0) mw.refreshP2MonsterSlot(stillIdx);
					});
					mw.refreshP2MonsterSlot(idx);
				}
			}

			@Override public void makeMonsterTemporaryForwardWithTraits(CardData source, int power,
					EnumSet<CardData.Trait> traits) {
				makeMonsterTemporaryForward(source, power);
				// After the promotion: a Monster takes a granted keyword only while it is a Forward.
				ForwardTarget at = mw.currentFieldTargetOf(source, isP1, -1);
				if (at != null) boostTarget(at, 0, traits);
			}

			@Override public void makeTargetTemporaryForward(ForwardTarget t, int power) {
				if (t.zone() == ForwardTarget.CardZone.BACKUP) {
					// The end-of-turn sweep empties the Backup map wholesale, so nothing is registered here.
					CardData backup = (t.isP1() ? mw.p1BackupCards : mw.p2BackupCards)[t.idx()];
					if (backup == null) return;
					(t.isP1() ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower).put(backup, power);
					logEntry((t.isP1() ? "" : "[P2] ") + backup.name() + " also becomes a Forward with "
							+ power + " power until end of turn");
					if (t.isP1()) mw.refreshP1BackupSlot(t.idx()); else mw.refreshP2BackupSlot(t.idx());
					return;
				}
				if (t.zone() != ForwardTarget.CardZone.MONSTER) return;
				if (t.isP1()) {
					CardData card = mw.p1MonsterCards.get(t.idx());
					mw.p1MonsterTempForwardPower.put(card, power);
					logEntry(card.name() + " also becomes a Forward with " + power + " power until end of turn");
					mw.endOfTurnEffects.add(ctx -> {
						mw.p1MonsterTempForwardPower.remove(card);
						int stillIdx = MainWindow.identityIndexOf(mw.p1MonsterCards, card);
						if (stillIdx >= 0) mw.refreshP1MonsterSlot(stillIdx);
					});
					mw.refreshP1MonsterSlot(t.idx());
				} else {
					CardData card = mw.p2MonsterCards.get(t.idx());
					mw.p2MonsterTempForwardPower.put(card, power);
					logEntry("[P2] " + card.name() + " also becomes a Forward with " + power + " power until end of turn");
					mw.endOfTurnEffects.add(ctx -> {
						mw.p2MonsterTempForwardPower.remove(card);
						int stillIdx = MainWindow.identityIndexOf(mw.p2MonsterCards, card);
						if (stillIdx >= 0) mw.refreshP2MonsterSlot(stillIdx);
					});
					mw.refreshP2MonsterSlot(t.idx());
				}
			}

			@Override public void makeTargetForwardPermanently(ForwardTarget t, int power) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				// No end-of-turn removal registered, unlike makeTargetTemporaryForward above.
				// Backups live in a map the end-of-turn sweep empties wholesale, so the card is
				// also enrolled in the exemption set that sweep now honours; Monsters are cleared
				// entry by entry and need only the missing registration.
				switch (t.zone()) {
					case BACKUP -> {
						(t.isP1() ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower).put(card, power);
						mw.backupPermanentForwards.add(card);
						if (t.isP1()) mw.refreshP1BackupSlot(t.idx());
						else          mw.refreshP2BackupSlot(t.idx());
					}
					case MONSTER -> {
						(t.isP1() ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower).put(card, power);
						if (t.isP1()) mw.refreshP1MonsterSlot(t.idx());
						else          mw.refreshP2MonsterSlot(t.idx());
					}
					default -> { return; }   // already a Forward, or not on the field
				}
				logEntry((t.isP1() ? "" : "[P2] ") + card.name()
						+ " also becomes a Forward with " + power + " power");
			}

			@Override public boolean makeSourceForwardPermanently(
					CardData source, int power, EnumSet<CardData.Trait> traits) {
				if (isMovedOwnCard(source)) return false;
				if (source == null) return false;
				// Located on the resolving player's own side, by identity: the ability names the
				// card that printed it, so an opposing copy of the same Monster is a different card.
				int idx = (isP1 ? mw.p1MonsterCards : mw.p2MonsterCards).indexOf(source);
				if (idx >= 0) {
					return promoteIfNotAlreadyForward(
							new ForwardTarget(isP1, idx, ForwardTarget.CardZone.MONSTER),
							source, power, traits,
							isP1 ? mw.isP1MonsterTemporarilyForward(idx) : mw.isP2MonsterTemporarilyForward(idx));
				}
				CardData[] backups = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; i < backups.length; i++) {
					if (backups[i] != source) continue;
					return promoteIfNotAlreadyForward(
							new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP),
							source, power, traits,
							isP1 ? mw.isP1BackupTemporarilyForward(i) : mw.isP2BackupTemporarilyForward(i));
				}
				// Already a Forward in its own right, or gone from the field before this resolved.
				logEntry(source.name() + " is not a Backup or Monster on the field — nothing becomes a Forward");
				return false;
			}

			/**
			 * The promotion, unless the card is standing as a Forward already.
			 *
			 * <p>The guard is the set-7 cycle's, and it has to be asked of the promotion state
			 * rather than of the row: a Monster that has already been promoted is still in the
			 * Monster row, so "is it on this row" answers yes and would let the ability fire again
			 * on every later trigger.
			 */
			private boolean promoteIfNotAlreadyForward(ForwardTarget t, CardData source, int power,
					EnumSet<CardData.Trait> traits, boolean alreadyForward) {
				if (alreadyForward) {
					logEntry(source.name() + " is already a Forward — nothing to promote");
					return false;
				}
				makeTargetForwardPermanently(t, power);
				if (!traits.isEmpty()) boostTargetPermanently(t, 0, traits);
				return true;
			}

			@Override public void makeAllMonstersTemporaryForwards(int power) {
				List<CardData> monsters = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				Map<CardData, Integer> tempMap = isP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower;
				for (int i = 0; i < monsters.size(); i++) {
					CardData card = monsters.get(i);
					tempMap.put(card, power);
					logEntry((isP1 ? "" : "[P2] ") + card.name() + " also becomes a Forward with " + power + " power until end of turn");
					final int idx = i;
					mw.endOfTurnEffects.add(ctx -> {
						tempMap.remove(card);
						int stillIdx = monsters.indexOf(card);
						if (stillIdx >= 0) {
							if (isP1) mw.refreshP1MonsterSlot(stillIdx);
							else      mw.refreshP2MonsterSlot(stillIdx);
						}
					});
					if (isP1) mw.refreshP1MonsterSlot(idx);
					else      mw.refreshP2MonsterSlot(idx);
				}
			}

			@Override public void grantTempBzActionAbility(CardData source, String bzCardName, String effectText) {
				ActionAbility ability = ActionAbility.makeBzCostTempAbility(bzCardName, effectText);
				Map<CardData, List<ActionAbility>> map = isP1 ? mw.p1TempGrantedAbilities : mw.p2TempGrantedAbilities;
				map.computeIfAbsent(source, k -> new ArrayList<>()).add(ability);
				mw.endOfTurnEffects.add(ctx -> {
					List<ActionAbility> list = map.get(source);
					if (list != null) { list.remove(ability); if (list.isEmpty()) map.remove(source); }
				});
				logEntry(source.name() + " gains: Put " + bzCardName + " into the Break Zone: " + effectText);
			}

			@Override public void grantAutoAbilityToOwnForwardsUntilEndOfTurn(Predicate<CardData> filter,
					String abilityText) {
				for (CardData card : List.copyOf(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards))
					if (card != null && filter.test(card)) grantSelfAutoAbilityUntilEndOfTurn(card, abilityText);
			}
			@Override public void grantSelfAutoAbilityUntilEndOfYourNextTurn(CardData source, String abilityText) {
				if (isMovedOwnCard(source)) return;
				List<AutoAbility> granted = CardData.parseAutoAbilities(abilityText);
				if (granted.isEmpty()) return;
				mw.grantedAutoAbilities.computeIfAbsent(source, k -> new ArrayList<>()).addAll(granted);
				// Withdrawn by identity on the entries added here, as the end-of-turn grant is.
				scheduleAtEndOfControllerNextTurn(ctx -> {
					List<AutoAbility> list = mw.grantedAutoAbilities.get(source);
					if (list == null) return;
					for (AutoAbility a : granted) list.remove(a);
					if (list.isEmpty()) mw.grantedAutoAbilities.remove(source);
				});
				logEntry(source.name() + " gains \"" + abilityText + "\" until the end of your next turn");
			}
			@Override public void waiveNextSpecialSCostThisTurn(ForwardTarget t) {
				CardData card = mw.autoAbilityTriggers.fieldCardData(t);
				if (card == null) return;
				mw.specialSCostWaivedThisTurn.add(card);
				logEntry(card.name() + " — its next special ability this turn can be used without paying 《S》");
			}
			@Override public void makeBreakZoneCardCastableThisTurnWhileHandEmpty(CardData card) {
				if (card == null) return;
				mw.registerBorrowedPlayable(isP1, card, new PlayableEntry(
						PlayableEntry.SourceZone.BREAK_ZONE, 0, false, false, false, true, true));
				logEntry(card.name() + " can be cast from the Break Zone this turn while your hand is empty");
			}
			@Override public void grantCopiedSpecialAbilityFreeOnce(CardData source, ActionAbility original) {
				ActionAbility copy = new ActionAbility(
					original.abilityName(), false, false, 0, 0, false,
					List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
					false, false, true, false,
					null, null, false, false, false,
					original.effectText(),
					0, null, null, null, false, false, false, null, null, null, false, false, null, false, false, null, null, null, null, 0, null, -1, false, -1, null, null, null, false, false,
					original.requiresSelfPowerAtLeast()
				);
				Map<CardData, List<ActionAbility>> map = isP1 ? mw.p1TempGrantedAbilities : mw.p2TempGrantedAbilities;
				List<ActionAbility> granted = map.computeIfAbsent(source, k -> new ArrayList<>());
				// A copy already used gives way to this one, which may be used once itself.
				Set<String> used = mw.usedOncePerTurnAbilities.get(source);
				if (used != null && used.remove(copy.effectText())) granted.removeIf(a -> a.effectText().equals(copy.effectText()));
				granted.add(copy);
				mw.endOfTurnEffects.add(ctx -> {
					List<ActionAbility> list = map.get(source);
					if (list != null) { list.remove(copy); if (list.isEmpty()) map.remove(source); }
				});
				logEntry(source.name() + " gains " + original.abilityName() + " (free, once): " + original.effectText());
			}

			@Override public void useSpecialAbilityUsedThisTurn(CardData mimicSource, String excludedAbilityName) {
				List<UsedSpecialAbility> options = new ArrayList<>();
				for (UsedSpecialAbility u : mw.specialAbilitiesUsedThisTurn) {
					if (excludedAbilityName != null && !excludedAbilityName.isBlank()
							&& excludedAbilityName.equalsIgnoreCase(u.ability().abilityName())) continue;
					options.add(u);
				}
				if (options.isEmpty()) {
					logEntry(mimicSource.name() + " — Mimic: no special ability has been used this turn to copy");
					return;
				}
				// Both clients record the specials used this turn in the order they were used.
				// The AI replays the earliest eligible one.
				int pick = mw.decideOption(isP1, options.size(),
						"Waiting for your opponent to choose a special ability to copy...",
						() -> {
							UsedSpecialAbility c = mw.chooseMimicSpecialAbility(options);
							return c == null ? -1 : options.indexOf(c);
						},
						() -> 0);
				if (pick < 0) { logEntry(mimicSource.name() + " — Mimic cancelled"); return; }
				UsedSpecialAbility chosen = options.get(pick);
				// Substitute the mimicking card's name for the original user's where the effect names it.
				String substituted = ActionResolver.substituteSourceName(
						chosen.ability().effectText(), chosen.source().name(), mimicSource.name());
				String label = chosen.ability().abilityName().isEmpty()
						? "" : chosen.ability().abilityName() + " ";
				logEntry((isP1 ? "" : "[P2] ") + mimicSource.name() + " — Mimic uses "
						+ chosen.source().name() + "'s " + label + "→ " + substituted);
				Consumer<GameContext> eff = ActionResolver.parse(substituted, mimicSource);
				if (eff != null) eff.accept(this);
				else logEntry("[Mimic] Effect not implemented: " + substituted);
			}

			@Override public void swapDamageZoneCardWithHandCard(boolean drawCardBetween) {
				List<CardData> dz   = isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone();
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand()       : mw.gameState.getP2Hand();
				if (dz.isEmpty()) { logEntry("Damage Zone swap — no cards in Damage Zone"); return; }

				// The Damage Zone is public and held in the same order on both clients.
				int dzIdx = chosenCardIndex("swapDamageZoneCardWithHandCard", dz, () -> mw.decideOption(isP1, dz.size(),
						"Waiting for your opponent to choose a card from their Damage Zone...",
						() -> mw.showPickOneCardDialog(
								"Choose a card from your Damage Zone",
								"Pick 1 card to add to your hand.",
								dz, "Add to Hand", false),
						() -> {
							// The one worth most in hand, but an EX Burst last for a card that counts those there (14-112L Larsa).
							CardData asking = mw.currentAbilitySource;
							boolean counts = asking != null && asking.textEn() != null
									&& asking.textEn().contains("cards with EX Burst in your Damage Zone");
							return IntStream.range(0, dz.size()).boxed().max(Comparator.comparing((Integer i) -> !(counts && dz.get(i).exBurst()))
									.thenComparing(i -> mw.cpuSeat().worthInHand(dz.get(i)))).orElse(0);
						}));
				if (dzIdx < 0) { logEntry("Damage Zone swap — cancelled"); return; }

				CardData taken = dz.remove(dzIdx);
				hand.add(taken);
				// The Damage Zone is face up, so the card it gives up is known in hand.
				mw.noteShownInHand(isP1, List.of(taken));
				logEntry((isP1 ? "" : "[P2] ") + "Adds " + taken.name() + " from Damage Zone to hand");
				mw.refreshDamageZoneSlots(isP1);
				if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();

				if (drawCardBetween) drawCards(1);

				if (hand.isEmpty()) { logEntry("Damage Zone swap — hand empty, no card to return"); return; }

				int handIdx = pickOneOwnHandCard(isP1, hand, handIndices(isP1), "put into their Damage Zone",
						candidates -> mw.showPickOneCardDialog(
								"Choose a card from your hand",
								"Pick 1 card to put into your Damage Zone (its EX Burst will not trigger).",
								candidates, "Put into Damage Zone", false),
						() -> MainWindow.pickWorstHandCard0(hand));
				if (handIdx < 0) { logEntry("Damage Zone swap — cancelled at return step"); return; }

				CardData returned = hand.remove(handIdx);
				dz.add(returned);
				logEntry((isP1 ? "" : "[P2] ") + "Puts " + returned.name()
						+ " from hand into Damage Zone (EX Burst suppressed)");
				mw.refreshDamageZoneSlots(isP1);
				if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();

				mw.autoAbilityTriggers.triggerAutoAbilitiesForDamageZone(isP1);
			}

			@Override public void triggerExBurstFromDamageZone() {
				List<CardData> dmg = isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone();
				List<CardData> eligible = new ArrayList<>();
				for (CardData c : dmg) {
					if (c.exBurst() && !c.exBurstEffect().isEmpty()) eligible.add(c);
				}
				if (eligible.isEmpty()) {
					logEntry("[EX Burst] No triggerable EX Burst cards in Damage Zone");
					return;
				}
				int pick = chosenCardIndex("triggerExBurstFromDamageZone", eligible, () -> mw.decideOption(isP1, eligible.size(),
						"Waiting for your opponent to choose an EX Burst...",
						() -> {
							CardData chosen = mw.showPickExBurstFromDamageZoneDialog(eligible);
							return chosen == null ? -1 : MainWindow.identityIndexOf(eligible, chosen);
						},
						() -> 0));
				if (pick < 0) return;
				CardData chosen = eligible.get(pick);
				logEntry((isP1 ? "" : "[P2] ") + "[EX Burst] " + chosen.name() + " — placed on stack");
				mw.gameState.pushStack(new StackEntry(chosen, isP1, true));
				if (isP1) mw.showStackWindow(); else mw.showStackWindowIfNeeded();
			}


	// =========================================================================================
	// Source-card identity, jobs and elements
	// =========================================================================================
			@Override public CardData targetCard(ForwardTarget t) {
				return t == null ? null : mw.autoAbilityTriggers.fieldCardData(t);
			}

			@Override public ForwardTarget locateOnField(CardData card) {
				if (card == null) return null;
				ForwardTarget t = mw.findFieldTarget(card, true);
				return t != null ? t : mw.findFieldTarget(card, false);
			}

			@Override public boolean selfControlsCard(CardData card) {
				if (card == null) return false;
				// Identity, not equals: a second copy of the same card is a different permanent.
				for (CardData c : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards) if (c == card) return true;
				for (CardData c : isP1 ? mw.p1MonsterCards : mw.p2MonsterCards) if (c == card) return true;
				for (CardData b : isP1 ? mw.p1BackupCards  : mw.p2BackupCards)  if (b == card) return true;
				return false;
			}

			@Override public void breakSourceCard(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int fi = 0; fi < fwds.size(); fi++) {
					if (fwds.get(fi) == source) {
						breakTarget(new ForwardTarget(isP1, fi, ForwardTarget.CardZone.FORWARD));
						return;
					}
				}
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				int mi = mons.indexOf(source);
				if (mi >= 0) { breakTarget(new ForwardTarget(isP1, mi, ForwardTarget.CardZone.MONSTER)); return; }
				// A Backup breaks itself too — 28-080C Gurdy's "break it and Gurdy".
				CardData[] bkps = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int bi = 0; bi < bkps.length; bi++)
					if (bkps[bi] == source) { breakTarget(new ForwardTarget(isP1, bi, ForwardTarget.CardZone.BACKUP)); return; }
			}

			@Override public void putSourceIntoBreakZone(CardData source) {
				if (isMovedOwnCard(source)) return;
				if (source == null) return;
				ForwardTarget t = locateOnField(source);
				if (t == null) {
					logEntry(source.name() + " is no longer on the field — nothing to put into the Break Zone");
					return;
				}
				forceTargetToBreakZone(t);
			}

			@Override public void breakOwnFieldCardNamed(String name) {
				List<CardData> own = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
				own.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
				for (CardData b : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (b != null) own.add(b);
				for (CardData c : own)
					if (meetsCardNameFilter(c, name)) { breakSourceCard(c); return; }
				logEntry(name + " is no longer on the field — nothing to break");
			}

			@Override public void breakSourceAtEndOfTurn(CardData source) {
				if (isMovedOwnCard(source)) return;
				addEndOfTurnEffect(whileStill(source, "broken at the end of the turn", ctx -> {
					List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (int fi = 0; fi < fwds.size(); fi++) {
						if (fwds.get(fi) == source) {
							ctx.breakTarget(new ForwardTarget(isP1, fi, ForwardTarget.CardZone.FORWARD));
							return;
						}
					}
					List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					int mi = mons.indexOf(source);
					if (mi >= 0) ctx.breakTarget(new ForwardTarget(isP1, mi, ForwardTarget.CardZone.MONSTER));
				}));
			}

			@Override public String selectJobFromDatabase() {
				// The AI's shortlist, not the human's: the dialog offers every Job in the database
				// either way. Both clients could derive it — it is drawn from the naming player's
				// own field — but only the client running the AI ever needs it.
				List<String> candidates = NameSelectionDialogs.collectFieldJobs(
						isP1 ? mw.p1ForwardCards : mw.p2ForwardCards,
						isP1 ? mw.p1BackupCards  : mw.p2BackupCards,
						isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
				return firstNamed(askToName("Waiting for your opponent to name a Job...",
						interactive -> NamedThing.of(NamedThing.Vocabulary.JOB,
								NameSelectionDialogs.selectJob(mw.frame, candidates, interactive,
										mw::logEntry))));
			}

			@Override public String selectJobNamedAgainstOpponent() {
				List<String> candidates = NameSelectionDialogs.jobsToNameAgainstOpponent(
						NameSelectionDialogs.collectFieldJobs(
								isP1 ? mw.p2ForwardCards : mw.p1ForwardCards,
								isP1 ? mw.p2BackupCards  : mw.p1BackupCards,
								isP1 ? mw.p2MonsterCards : mw.p1MonsterCards),
						NameSelectionDialogs.collectFieldJobs(
								isP1 ? mw.p1ForwardCards : mw.p2ForwardCards,
								isP1 ? mw.p1BackupCards  : mw.p2BackupCards,
								isP1 ? mw.p1MonsterCards : mw.p2MonsterCards),
						NameSelectionDialogs.collectJobs(isP1
								? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone()),
						mw.playerForwardCards(!isP1));
				return firstNamed(askToName("Waiting for your opponent to name a Job...",
						interactive -> NamedThing.of(NamedThing.Vocabulary.JOB,
								NameSelectionDialogs.selectJob(mw.frame, candidates, interactive,
										mw::logEntry))));
			}

			@Override public void recordNamedJob(CardData source, String job) {
				mw.gameState.setNamedJob(source, job);
			}

			@Override public String namedJob(CardData source) {
				return mw.gameState.getNamedJob(source);
			}

			@Override public void grantJobUntilEndOfTurn(ForwardTarget t, String job) {
				if (t.zone() != ForwardTarget.CardZone.FORWARD) return;
				if (t.isP1()) {
					int idx = t.idx();
					if (idx < 0 || idx >= mw.p1ForwardCards.size()) return;
					mw.p1ForwardTempJobs.set(idx, job);
					logEntry(p1Forward(idx).name() + " gains the Job [" + job + "] until end of turn");
				} else {
					int idx = t.idx();
					if (idx < 0 || idx >= mw.p2ForwardCards.size()) return;
					mw.p2ForwardTempJobs.set(idx, job);
					logEntry("[P2] " + mw.p2ForwardCards.get(idx).name() + " gains the Job [" + job + "] until end of turn");
				}
			}

			@Override public String[] selectElementAndJob(String prompt, Set<String> excluded) {
				// One question naming two things, so both travel in one answer — an Element pair
				// followed by a Job pair.
				List<NamedThing> named = askToName(
						"Waiting for your opponent to name an Element and a Job...",
						interactive -> {
							String[] pair = interactive ? null : aiElementAndJob(excluded);
							if (pair == null) pair = NameSelectionDialogs.selectElementAndJob(
									mw.frame, prompt, excluded, interactive, mw::logEntry);
							if (pair == null || pair[0] == null || pair[1] == null) return List.of();
							return List.of(new NamedThing(NamedThing.Vocabulary.ELEMENT, pair[0]),
							               new NamedThing(NamedThing.Vocabulary.JOB,     pair[1]));
						});
				return named.size() < 2 ? null
						: new String[] { named.get(0).value(), named.get(1).value() };
			}

			/**
			 * The Element and Job the AI gives the card asking — 18-047H Bartz, who counts the
			 * Forwards sharing his Job and cannot be chosen by what shares his Element. The Job is
			 * the one most of its other Forwards have that shares none with the card yet, and the
			 * Element the one most of the opponent's Characters are of. {@code null} when its other
			 * Forwards offer no Job, which leaves both to chance.
			 */
			private String[] aiElementAndJob(Set<String> excluded) {
				CardData asking = mw.currentAbilitySource;
				if (asking == null) return null;
				Map<String, Integer> jobs = new LinkedHashMap<>();
				for (CardData c : mw.playerForwardCards(isP1)) {
					if (c == asking || c.jobs().stream().anyMatch(asking::hasJob)) continue;
					for (String j : c.jobs()) jobs.merge(j, 1, Integer::sum);
				}
				if (jobs.isEmpty()) return null;
				String job = Collections.max(jobs.entrySet(), Map.Entry.comparingByValue()).getKey();
				Map<String, Integer> elements = new LinkedHashMap<>();
				for (String e : Elements.ALL)
					if (excluded.stream().noneMatch(e::equalsIgnoreCase) && !mw.effectiveContainsElement(asking, e))
						elements.put(e, 0);
				if (elements.isEmpty()) return null;
				for (CardData c : mw.autoAbilityTriggers.fieldCards(!isP1))
					for (String e : mw.effectiveElements(c)) elements.computeIfPresent(e, (k, n) -> n + 1);
				String element = Collections.max(elements.entrySet(), Map.Entry.comparingByValue()).getKey();
				logEntry("[AI] named Element: " + element + ", Job: " + job);
				return new String[] { element, job };
			}

			@Override public String[] selectElementAndJob(String prompt) {
				return selectElementAndJob(prompt, Set.of());
			}

			@Override public void addCardJobPermanently(CardData card, String job) {
				if (isMovedOwnCard(card)) return;
				if (card == null || job == null || mw.fieldSideOf(card) == null) return;
				mw.permanentExtraJobMap.put(card, job);
				logEntry("[Field] " + card.name() + " gains permanent Job [" + job + "]");
			}

			@Override public void gainElementPermanently(CardData card, String element) {
				if (isMovedOwnCard(card)) return;
				if (card == null || element == null || mw.fieldSideOf(card) == null) return;
				mw.permanentGainedElements.computeIfAbsent(card, k -> new LinkedHashSet<>()).add(element);
				logEntry("[Field] " + card.name() + " gains the Element " + element);
				mw.refreshAllForwardSlots();
				for (int i = 0; i < mw.p2ForwardCards.size(); i++) mw.refreshP2ForwardSlot(i);
			}

			@Override public String[] selectJobOrElement(String prompt) {
				return namedWithLabel(askToName("Waiting for your opponent to name a Job or Element...",
						interactive -> taggedPair(NameSelectionDialogs.selectJobOrElement(
								mw.frame, prompt, interactive, mw::logEntry))));
			}

			@Override public String[] selectJobOrCategory(String prompt) {
				return namedWithLabel(askToName("Waiting for your opponent to name a Job or Category...",
						interactive -> taggedPair(NameSelectionDialogs.selectJobOrCategory(
								mw.frame, prompt, interactive, mw::logEntry))));
			}

			/**
			 * Reads a {@code {"job"|"element"|"category", value}} answer from the dialogs into the
			 * form the wire takes. Which vocabulary was used is part of what the player decided
			 * here — these abilities let them pick the kind of thing to name, not just the thing.
			 */
			private List<NamedThing> taggedPair(String[] tagged) {
				if (tagged == null || tagged[0] == null || tagged[1] == null) return List.of();
				NamedThing.Vocabulary v = switch (tagged[0].toLowerCase()) {
					case "element"  -> NamedThing.Vocabulary.ELEMENT;
					case "category" -> NamedThing.Vocabulary.CATEGORY;
					default         -> NamedThing.Vocabulary.JOB;
				};
				return List.of(new NamedThing(v, tagged[1]));
			}

			/** Puts a named thing back into the {@code {label, value}} shape the callers expect. */
			private String[] namedWithLabel(List<NamedThing> named) {
				if (named.isEmpty()) return null;
				NamedThing t = named.get(0);
				return new String[] { t.vocabulary().name().toLowerCase(), t.value() };
			}


	// =========================================================================================
	// Reveal top N: add to hand, play, or send to the bottom
	// =========================================================================================
			@Override public void revealTopAddAllMatchingRestBottom(int reveal,
				String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
					peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				// maxAdd is n because every revealed card may match; mandatoryAll makes the take forced.
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddUpToMatchingRestBottom(peeked, deck, isP1, n,
					jobFilter, categoryFilter, cardNameFilter, typeFilter, -1, null, null, true));
			}

			@Override public void revealTopAddUpToMatchingRestBottom(int reveal, int maxAdd,
					String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter, int maxCost,
					String elementFilter, String orElementFilter, boolean mustAdd) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				// Remembered for cardAddedToHandByLook, as lookAtTopDeck does — 18-038C Kytes's "If it
				// is a Category XII Character". Found by identity among the revealed cards.
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				List<CardData> handBefore = new ArrayList<>(hand);
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddUpToMatchingRestBottom(peeked, deck, isP1, maxAdd,
						jobFilter, categoryFilter, cardNameFilter, typeFilter, maxCost,
						elementFilter, orElementFilter, false, mustAdd));
				lastLookAddedToHand = null;
				for (CardData c : hand) {
					boolean isNew = handBefore.stream().noneMatch(b -> b == c);
					if (isNew && peeked.stream().anyMatch(p -> p == c)) { lastLookAddedToHand = c; break; }
				}
			}

			@Override public void revealTopAddUpToTypeMinCostRestBottom(int reveal, int maxAdd,
					String typeFilter, int minCost, boolean mustAdd) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddUpToMatchingRestBottom(peeked, deck, isP1, maxAdd,
						null, null, null, typeFilter, -1, minCost, null, null, false, mustAdd));
			}

			@Override public void revealTopNRemoveOneFromGameCastableThisTurnRestBottom(
					int reveal, String categoryFilter, int costReduction) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				PlayableEntry castable = new PlayableEntry(PlayableEntry.SourceZone.RFP, costReduction, false, false, false, true);
				mw.lookDialogs().revealRemoveOneFromGameRestBottom(peeked, deck, isP1, categoryFilter,
						card -> mw.cpuSeat().couldCastAs(card, castable),
						card -> {
							// The reveal has already lifted the card off the deck, so removing it is
							// only a matter of putting it in the removed-from-game zone; the leftovers
							// went to the bottom in the arrangement the player chose.
							mw.gameState.addToPermanentRfpFromDeck(card, isP1);
							mw.registerBorrowedPlayable(isP1, card, castable);
							logEntry((isP1 ? "" : "[P2] ") + card.name()
									+ " — castable from Removed From Game until end of turn"
									+ (costReduction > 0 ? " (cost -" + costReduction + ")" : ""));
						});
			}

			@Override public void revealTopAddUpToExcludingNameRestBz(int reveal, int maxAdd, String excludeName) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () ->
						mw.lookDialogs().revealAddUpToExcludingNameRestBz(peeked, deck, isP1, maxAdd, excludeName));
			}

			@Override public void revealTopAddUpToMatchingRestBz(int reveal, int maxAdd,
					String categoryFilter, String typeFilter) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddUpToMatchingRestBz(peeked, deck, isP1, maxAdd,
						categoryFilter, typeFilter));
			}

			@Override public void revealTopAddAllMatchingRestBz(int reveal, Predicate<CardData> matches,
					String matchDesc) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", "))
						+ " — all " + matchDesc + " to hand, the rest to the Break Zone");
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddAllMatchingRestBz(peeked, deck, isP1, matches));
			}

			@Override public void revealTopAddUpToMatchingRestShuffledBottom(int reveal, int maxAdd,
					String jobFilter, String categoryFilter, String typeFilter, String excludeName) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddUpToMatchingRestShuffledBottom(peeked, deck,
						isP1, maxAdd, jobFilter, categoryFilter, typeFilter, excludeName));
			}

			@Override public void revealTopNPlayCategoryTypeRestShuffledBottomGrantElementJob(
					int reveal, int maxPlay, String category, String type, String element, String job) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> place = revealPlacement();
				mw.lookDialogs().revealPlayCategoryTypeRestShuffledBottom(peeked, deck, isP1, maxPlay,
						category, type, card -> {
					place.accept(card);
					// Keyed by instance, not by name: the same two maps the by-name grants write,
					// reached directly because this effect already holds the card it played.
					if (element != null) mw.elementOverrideMap.put(card, element);
					if (job     != null) mw.permanentExtraJobMap.put(card, job);
					logEntry(card.name() + " — Element becomes " + element
							+ " and it gains Job [" + job + "] (does not end at end of turn)");
					mw.refreshAllForwardSlots();
					// A Forward made Dark beside a Light or Dark Character breaks the one-of rule, and
					// both go — 27-006R Chaos Advent's FAQ. It arrived as its own Element, so the
					// check its arrival made could not see this.
					enforceLightDarkRule(isP1);
				});
			}

			/**
			 * The Light/Dark rule process (rule 7.7.5): with two or more Light or Dark Characters on
			 * {@code sideIsP1}'s field — read by their Elements now, not as printed — all of them are
			 * put into the Break Zone. Unless a "You can play 2 or more [Light|Dark] Characters" grant
			 * on that side covers them all, as it would have covered their play. A put rather than a
			 * break, as the uniqueness rule's is, so "cannot be broken" does not stop it.
			 */
			private void enforceLightDarkRule(boolean sideIsP1) {
				List<ForwardTarget> lightDark = new ArrayList<>();
				Set<String> elementsSeen = new java.util.HashSet<>();
				List<CardData> fwds = sideIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = 0; i < fwds.size(); i++) {
					CardData c = fwds.get(i);
					if (noteLightDark(c, elementsSeen)) lightDark.add(new ForwardTarget(sideIsP1, i, ForwardTarget.CardZone.FORWARD));
				}
				CardData[] bkps = sideIsP1 ? mw.p1BackupCards : mw.p2BackupCards;
				for (int i = 0; i < bkps.length; i++)
					if (bkps[i] != null && noteLightDark(bkps[i], elementsSeen))
						lightDark.add(new ForwardTarget(sideIsP1, i, ForwardTarget.CardZone.BACKUP));
				List<CardData> mons = sideIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				for (int i = 0; i < mons.size(); i++)
					if (noteLightDark(mons.get(i), elementsSeen))
						lightDark.add(new ForwardTarget(sideIsP1, i, ForwardTarget.CardZone.MONSTER));
				if (lightDark.size() < 2) return;
				if (elementsSeen.size() == 1) {
					String only = elementsSeen.iterator().next();
					for (CardData c : mw.fieldCards(sideIsP1))
						if (only.equalsIgnoreCase(c.grantsMultiLightDarkPlay())) return;
				}
				logEntry("[Light/Dark] " + lightDark.size() + " Light or Dark Characters on one field — all to the Break Zone");
				// Highest index first within each zone, so a removal does not shift a later target.
				mw.asOneDeparture(() -> ActionResolver.sortedByIdxDesc(lightDark, sideIsP1).forEach(this::forceTargetToBreakZone));
			}

			/** Whether {@code c} is Light or Dark now, adding which to {@code seen}. */
			private boolean noteLightDark(CardData c, Set<String> seen) {
				boolean any = false;
				for (String e : new String[]{"Light", "Dark"})
					if (mw.effectiveContainsElement(c, e)) { seen.add(e); any = true; }
				return any;
			}

			@Override public void revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(
					int reveal, int counters) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				mw.lookDialogs().revealRemoveWarpCardRestShuffledBottom(peeked, deck, isP1, card -> {
					// Into the Warp zone with the counter the ability places, not the card's own
					// Warp value. Deliberately without firing the warp-placed triggers: those
					// belong to a card *played* via Warp, and this one was removed by an ability.
					mw.gameState.addToWarpZoneFromDeck(card, counters, isP1);
					logEntry((isP1 ? "" : "[P2] ") + card.name() + " → Removed From Game with "
							+ counters + " Warp Counter" + (counters == 1 ? "" : "s"));
					if (isP1) mw.refreshP1WarpZoneUI(); else mw.refreshP2WarpZoneUI();
				});
			}

			@Override public void revealTopAddOnePerTypeToHandRestBz(int reveal, List<String> types) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddOnePerTypeToHandRestBz(peeked, deck, isP1, types));
			}

			@Override public void revealTopAddPerElementQuota(int reveal, List<RevealQuota> quotas,
					boolean restToBreakZone) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () ->
						mw.lookDialogs().revealAddPerElementQuota(peeked, deck, isP1, quotas, restToBreakZone));
			}

			@Override public void flipUntilCharactersPlayOntoFieldRestShuffleBottom(int count,
					String type, int maxCost, String excludeName) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) {
					// Not a loss: turning cards over is not drawing, so an empty deck just means
					// there is nothing to reveal.
					logEntry("Reveal from top: deck is empty — nothing revealed");
					return;
				}
				List<CardData> passed = new ArrayList<>();
				List<CardData> found  = new ArrayList<>();
				while (!deck.isEmpty() && found.size() < count) {
					CardData c = deck.pollFirst();
					logEntry("Revealed: " + c.name());
					boolean matches = meetsRevealTypeFilter(c, type)
							&& (maxCost < 0 || c.cost() <= maxCost)
							&& (excludeName == null || !CardFilters.meetsCardNameFilter(c, excludeName));
					if (matches) found.add(c); else passed.add(c);
				}
				if (found.isEmpty()) {
					logEntry("No matching " + type + " found — deck exhausted, nothing played");
				} else {
					// Placed after the search rather than as each one turns up, so a card played here
					// cannot change what the rest of the search is looking at.
					Consumer<CardData> place = revealPlacement();
					for (CardData c : found) {
						logEntry(c.name() + " → field");
						place.accept(c);
					}
					if (found.size() < count)
						logEntry("Deck exhausted after " + found.size() + " of " + count + " — played what was found");
				}
				if (!passed.isEmpty()) {
					java.util.Collections.shuffle(passed, mw.deckRandom(isP1));
					for (CardData c : passed) deck.addLast(c);
					logEntry(passed.size() + " revealed card(s) shuffled to bottom of deck");
				}
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}

			private boolean meetsRevealTypeFilter(CardData c, String type) {
				return switch (type.toLowerCase()) {
					case "monster"   -> c.countsAsMonster();
					case "forward"   -> c.isForward();
					case "backup"    -> c.isBackup();
					case "character" -> c.isForward() || c.isBackup() || c.isMonster();
					case "summon"    -> c.isSummon();
					default          -> false;
				};
			}


	// =========================================================================================
	// Source to deck; flip-until effects
	// =========================================================================================
			@Override public void putSourceToBottomOfDeck(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = fwds.size() - 1; i >= 0; i--) {
					if (fwds.get(i) == Priming.acting(source)) {
						logEntry("Effect: " + source.name() + " → bottom of its owner's deck");
						if (isP1) mw.returnP1ForwardToDeck(i, true);
						else      mw.returnP2ForwardToDeck(i, true);
						return;
					}
				}
				markEffectFizzled();
				logEntry("Effect: " + source.name() + " not found on field — fizzle");
			}

			/**
			 * Two printings reach this by different routes: Fiona 16-118C is still on the field
			 * when its "chosen by your opponent's Summons or abilities" trigger resolves, while
			 * Ewen 17-080R triggers on being put into the Break Zone and so is already there.
			 * The field is checked first, the Break Zone second; missing both is a real fizzle.
			 */
			@Override public void putSourceOnTopOfDeck(CardData source) {
				if (isMovedOwnCard(source)) return;
				List<CardData> fwds = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				for (int i = fwds.size() - 1; i >= 0; i--) {
					if (fwds.get(i) == Priming.acting(source)) {
						logEntry("Effect: " + source.name() + " → top of its owner's deck");
						if (isP1) mw.returnP1ForwardToDeck(i, false);
						else      mw.returnP2ForwardToDeck(i, false);
						return;
					}
				}
				// The Break Zone the card actually landed in belongs to its owner, which control
				// transfer can make someone other than this context's player — so both are checked.
				for (int pass = 0; pass < 2; pass++) {
					boolean bzIsP1 = (pass == 0) == isP1;
					List<CardData> bz = bzIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
					int idx = indexByIdentity(bz, source);
					if (idx < 0) continue;
					bz.remove(idx);
					Boolean ownerIsP1 = mw.gameState.getIdentity().get(source);
					(Boolean.TRUE.equals(ownerIsP1) ? mw.gameState.getP1MainDeck()
					                                : mw.gameState.getP2MainDeck()).addFirst(source);
					mw.noteKnownInDeck(source);
					logEntry("Effect: " + source.name() + " → Break Zone to top of its owner's deck");
					if (bzIsP1) mw.refreshP1BreakLabel(); else mw.refreshP2BreakLabel();
					if (Boolean.TRUE.equals(ownerIsP1)) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
					return;
				}
				markEffectFizzled();
				logEntry("Effect: " + source.name() + " not found on field or in the Break Zone — fizzle");
			}

			@Override public void revealTopNPlayUpToTypeOntoFieldRestBottom(int reveal, int maxPlay, String typeFilter, String categoryFilter, String jobFilter, boolean mustPlay) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayTypeOntoFieldRestBottom(peeked, deck, isP1, maxPlay,
						typeFilter, categoryFilter, jobFilter, mustPlay, playOntoField);
			}

			@Override public void revealTopNPlayUpToElementTypeCostOntoField(int reveal, int maxPlay, List<String> elements, String typeFilter, int costVal, String costCmp, boolean mustPlay, RevealRest rest) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayElementTypeCostOntoField(peeked, deck, isP1, maxPlay,
						elements, typeFilter, costVal, costCmp, mustPlay, rest, playOntoField);
			}

			@Override public void revealTopNPlayUpToNamedOrJobWithMaxCostOntoFieldRestBottom(
					int reveal, int maxPlay, String cardName, String job, int maxCost) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayNamedOrJobMaxCostOntoFieldRestBottom(peeked, deck, isP1,
						maxPlay, cardName, job, maxCost, playOntoField);
			}

			@Override public void revealTopNPlayUpToJobTypeWithTotalCostOntoFieldRestBottom(
					int reveal, int maxPlay, String job, String typeFilter, int totalCost) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayUpToJobTypeTotalCostOntoFieldRestBottom(peeked, deck, isP1,
						maxPlay, job, typeFilter, totalCost, playOntoField);
			}

			@Override public void revealTopNPlayPerTypeQuotaWithTotalCostOntoField(
					int reveal, List<String> types, int totalCost, RevealRest rest) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayPerTypeQuotaTotalCostOntoField(peeked, deck, isP1,
						types, totalCost, rest, playOntoField);
			}

			@Override public void revealTopNPlayPerQuotaOntoField(int reveal, List<RevealQuota> quotas,
					RevealRest rest) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				mw.lookDialogs().revealPlayPerQuotaOntoField(peeked, deck, isP1, quotas, rest,
						revealPlacement());
			}

			@Override public void revealTopNPlayTypeCostOrNamedCostOntoFieldRestBottom(
					int reveal, String typeFilter, int typeMaxCost, boolean excludeMultiElement,
					String cardName, int nameMaxCost) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayTypeCostOrNamedCostOntoFieldRestBottom(peeked, deck, isP1,
						typeFilter, typeMaxCost, excludeMultiElement, cardName, nameMaxCost, playOntoField);
			}

			@Override public void revealTopNAddToHandOrPlayOntoField(
					int reveal, RevealBranch hand, RevealBranch field, RevealRest rest) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddToHandOrPlayOntoField(
						peeked, deck, isP1, hand, field, rest, playOntoField));
			}

			@Override public void revealTopNPlayOntoFieldAndAddToHand(
					int reveal, RevealBranch field, RevealBranch hand, RevealRest rest) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				revealedIntoHand(peeked, () -> mw.lookDialogs().revealAddToHandOrPlayOntoField(
						peeked, deck, isP1, hand, field, rest, true, revealPlacement()));
			}

			@Override public void revealTopNPlayNamedOntoFieldRestBottom(int reveal, String cardName) {
				// "Play 1 Card Name X …" with no cost cap — same effect as the cost-capped variant
				// with an unbounded cap.
				revealTopNPlayNamedWithMaxCostOntoFieldRestBottom(reveal, cardName, -1);
			}

			@Override public void revealTopNPlayNamedWithMaxCostOntoFieldRestBottom(int reveal, String cardName, int maxCost) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				int n = Math.min(reveal, deck.size());
				if (n == 0) { logEntry("Reveal top: deck is empty."); return; }
				List<CardData> peeked = new ArrayList<>();
				for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }
				logEntry("Reveal top " + n + " card(s): " +
						peeked.stream().map(CardData::name).collect(Collectors.joining(", ")));
				Consumer<CardData> playOntoField = revealPlacement();
				mw.lookDialogs().revealPlayNamedOntoFieldRestBottom(peeked, deck, isP1, cardName,
						maxCost, playOntoField);
			}

			@Override public void flipUntilTypeToHandRestShuffleBottom() {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				String selectedType = nameCardType("Select 1 card type:", "Select Card Type",
						() -> ComputerPlayer.pickMostCommonCardType(new ArrayList<>(deck)));
				if (selectedType == null) { logEntry("Card type selection cancelled."); return; }
				logEntry((isP1 ? "" : "[P2] ") + "Selected card type: " + selectedType);
				List<CardData> revealed = new ArrayList<>();
				CardData found = null;
				while (!deck.isEmpty()) {
					CardData c = deck.pollFirst();
					String typeLabel = c.isForward() ? "Forward" : c.isBackup() ? "Backup"
							: c.isMonster() ? "Monster" : "Summon";
					logEntry("Revealed: " + c.name() + " [" + typeLabel + "]");
					if (ComputerPlayer.cardMatchesType(c, selectedType)) {
						found = c;
						break;
					}
					revealed.add(c);
				}
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				if (found != null) {
					hand.add(found);
					mw.noteShownInHand(isP1, List.of(found));
					logEntry(found.name() + " → hand");
					if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
				} else {
					logEntry("No " + selectedType + " found in deck — deck exhausted");
				}
				if (!revealed.isEmpty()) {
					java.util.Collections.shuffle(revealed, mw.deckRandom(isP1));
					for (CardData c : revealed) deck.addLast(c);
					logEntry(revealed.size() + " revealed card(s) shuffled to bottom of deck");
				}
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}

			@Override public void flipUntilElementToHandRestShuffleBottom(String elem1, String elem2) {
				Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
				if (deck.isEmpty()) {
					// Not a loss: turning cards over is not drawing, so an empty deck just means
					// there is nothing to reveal.
					logEntry("Reveal from top: deck is empty — nothing revealed");
					return;
				}
				List<CardData> revealed = new ArrayList<>();
				CardData found = null;
				while (!deck.isEmpty()) {
					CardData c = deck.pollFirst();
					logEntry("Revealed: " + c.name() + " [" + c.element() + "]");
					// Multi-Element cards match on any of their Elements, which is what
					// meetsElementFilter's "|" list already means.
					if (meetsElementFilter(c, elem1 + "|" + elem2)) {
						found = c;
						break;
					}
					revealed.add(c);
				}
				if (found != null) {
					List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
					hand.add(found);
					mw.noteShownInHand(isP1, List.of(found));
					logEntry(found.name() + " → hand");
					if (isP1) mw.refreshP1HandLabel(); else mw.refreshP2HandCountLabel();
				} else {
					logEntry("No " + elem1 + " or " + elem2 + " card found — deck exhausted, nothing added to hand");
				}
				if (!revealed.isEmpty()) {
					java.util.Collections.shuffle(revealed, mw.deckRandom(isP1));
					for (CardData c : revealed) deck.addLast(c);
					logEntry(revealed.size() + " revealed card(s) shuffled to bottom of deck");
				}
				if (isP1) mw.refreshP1DeckLabel(); else mw.refreshP2DeckLabel();
			}


	// =========================================================================================
	// Name a type; mass job and element grants
	// =========================================================================================
			@Override public void nameCardTypeOpponentDiscardDrawIfMatch() {
				// Step 1: Name 1 card type. The AI guesses from its opponent's hand.
				String namedType = nameCardType("Name 1 card type:", "Name a Card Type",
						() -> ComputerPlayer.pickMostCommonCardType(mw.playerHand(!isP1)));
				if (namedType == null) { logEntry("Ability cancelled"); return; }
				logEntry((isP1 ? "" : "[P2] ") + "Names card type: " + namedType);

				// Step 2: Opponent discards 1 card of their choosing — the AI avoiding the named type
				// where it can.
				boolean victimIsP1 = !isP1;
				List<CardData> hand = mw.playerHand(victimIsP1);
				if (hand.isEmpty()) { logEntry((victimIsP1 ? "P1's" : "P2's") + " hand is empty — no card to discard"); return; }
				List<CardData> gone;
				if (discardsBecomeRandom(victimIsP1)) {
					gone = randomDiscardInstead(victimIsP1, 1);
				} else {
					int idx = pickOneOwnHandCard(victimIsP1, hand, handIndices(victimIsP1), "discard",
							candidates -> mw.showPickOneCardDialog("Discard 1 card",
									"Choose 1 card to discard.", candidates, "Discard", false),
							() -> ComputerPlayer.pickWorstAvoidingType(hand, namedType));
					if (idx < 0) { logEntry("Discard cancelled"); return; }
					gone = mw.discardFromHand(victimIsP1, List.of(idx), " (forced)");
				}
				CardData discarded = gone.isEmpty() ? null : gone.get(0);
				if (discarded != null) mw.turn(isP1).causedOpponentDiscardThisTurn = true;

				// Step 3: Draw 1 if type matches
				if (discarded != null) {
					if (ComputerPlayer.cardMatchesType(discarded, namedType)) {
						logEntry((isP1 ? "" : "[P2] ") + discarded.name() + " is " + namedType + " — draw 1 card");
						drawCards(1);
					} else {
						logEntry(discarded.name() + " is not " + namedType + " — no draw");
					}
				}
			}

			@Override public void grantAllControlledForwardsJobUntilEOT(String job) {
				List<CardData> fwds     = isP1 ? mw.p1ForwardCards    : mw.p2ForwardCards;
				List<String>   tempJobs = isP1 ? mw.p1ForwardTempJobs : mw.p2ForwardTempJobs;
				String prefix = isP1 ? "" : "[P2] ";
				for (int i = 0; i < fwds.size(); i++) {
					if (i < tempJobs.size()) {
						tempJobs.set(i, job);
						logEntry(prefix + fwds.get(i).name() + " gains the Job [" + job + "] until end of turn");
					}
				}
			}

			@Override public void grantAllControlledForwardsElementUntilEOT(String element) {
				List<CardData> fwds   = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
				String prefix = isP1 ? "" : "[P2] ";
				// "Gain" adds the Element: a Fire Forward that gains Ice is Fire and Ice, not Ice alone.
				for (CardData c : new ArrayList<>(fwds)) {
					Set<String> gained = mw.tempGainedElements.computeIfAbsent(c, k -> new LinkedHashSet<>());
					if (!gained.add(element)) continue;
					mw.endOfTurnEffects.add(x -> {
						Set<String> g = mw.tempGainedElements.get(c);
						if (g == null) return;
						g.remove(element);
						if (g.isEmpty()) mw.tempGainedElements.remove(c);
					});
					logEntry(prefix + c.name() + " gains the Element " + element + " until EOT");
				}
			}

			@Override public void changeSourceCardElementAndJobUntilEOT(CardData source, String element, String job) {
				if (isMovedOwnCard(source)) return;
				for (boolean p1s : new boolean[]{true, false}) {
					List<CardData> fwds = p1s ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (int i = 0; i < fwds.size(); i++) {
						if (fwds.get(i) != Priming.acting(source)) continue;
						final String prevElem = mw.elementOverrideMap.get(source);
						mw.elementOverrideMap.put(source, element);
						mw.endOfTurnEffects.add(x -> {
							if (prevElem != null) mw.elementOverrideMap.put(source, prevElem);
							else                  mw.elementOverrideMap.remove(source);
						});
						// "becomes": the Jobs it had are gone while it lasts.
						if (mw.jobReplacedCards.add(source)) mw.endOfTurnEffects.add(x -> mw.jobReplacedCards.remove(source));
						List<String> tempJobs = p1s ? mw.p1ForwardTempJobs : mw.p2ForwardTempJobs;
						final int idx = i;
						final String prevJob = idx < tempJobs.size() ? tempJobs.get(idx) : null;
						if (idx < tempJobs.size()) tempJobs.set(idx, job);
						// By the card, not the slot: the row may have closed up by the end of the turn. One that
						// has left the field took its slot's Job with it, and comes back with its own.
						CardRef held = mw.gameState.refTo(source);
						mw.endOfTurnEffects.add(x -> {
							int at = MainWindow.identityIndexOf(fwds, source);
							if (at >= 0 && at < tempJobs.size() && mw.gameState.isCurrent(held)) tempJobs.set(at, prevJob);
						});
						logEntry(source.name() + " → becomes " + element + " element, Job [" + job + "] until end of turn");
						return;
					}
				}
				logEntry("[changeSourceCardElementAndJobUntilEOT] " + source.name() + " not found in forward slots");
			}

			@Override public void changeSourceCardElementUntilEOT(CardData source, String element) {
				if (isMovedOwnCard(source)) return;
				for (boolean p1s : new boolean[]{true, false}) {
					List<CardData> fwds = p1s ? mw.p1ForwardCards : mw.p2ForwardCards;
					for (int i = 0; i < fwds.size(); i++) {
						if (fwds.get(i) != Priming.acting(source)) continue;
						final String prevElem = mw.elementOverrideMap.get(source);
						mw.elementOverrideMap.put(source, element);
						mw.endOfTurnEffects.add(x -> {
							if (prevElem != null) mw.elementOverrideMap.put(source, prevElem);
							else                  mw.elementOverrideMap.remove(source);
						});
						logEntry(source.name() + " → becomes " + element + " element until end of turn");
						return;
					}
				}
				logEntry("[changeSourceCardElementUntilEOT] " + source.name() + " not found in forward slots");
			}

			@Override public void grantForwardsPartyAnyElementThisTurn() {
				if (isP1) {
					mw.p1Turn.partyAnyElementThisTurn = true;
					mw.endOfTurnEffects.add(x -> mw.p1Turn.partyAnyElementThisTurn = false);
				} else {
					mw.p2Turn.partyAnyElementThisTurn = true;
					mw.endOfTurnEffects.add(x -> mw.p2Turn.partyAnyElementThisTurn = false);
				}
				logEntry((isP1 ? "P1's" : "P2's") + " Forwards can form a party with Forwards of any Element this turn");
			}

	/** Returns a display label like " Card(s)", " Forward(s)", " Character(s)", etc. for BZ-selection dialog titles. */
	static String breakZoneTypeLabel(boolean inclForwards, boolean inclBackups,
			boolean inclMonsters, boolean inclSummons, int count) {
		String s = count != 1 ? "s" : "";
		if (inclForwards && inclBackups && inclMonsters && inclSummons) return " Card" + s;
		if (inclSummons && !inclForwards && !inclBackups && !inclMonsters) return " Summon" + s;
		if (inclForwards && !inclBackups && !inclMonsters && !inclSummons) return " Forward" + s;
		if (inclBackups  && !inclForwards && !inclMonsters && !inclSummons) return " Backup" + s;
		if (inclMonsters && !inclForwards && !inclBackups  && !inclSummons) return " Monster" + s;
		return " Character" + s;
	}
}
