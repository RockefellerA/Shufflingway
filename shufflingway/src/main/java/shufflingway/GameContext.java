package shufflingway;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Function;
import java.util.function.ToIntBiFunction;

/**
 * Bridge interface that gives {@link ActionResolver} controlled access to the
 * live game state without coupling it directly to {@code MainWindow}'s private
 * fields.
 *
 * <p>MainWindow creates an anonymous implementation of this interface when
 * invoking {@link ActionResolver#resolve} and supplies the lambdas that dip
 * into the correct parallel lists.
 */
public interface GameContext {

    /** Appends a timestamped line to the game log. */
    void logEntry(String message);

    /**
     * Logs a choose effect's own header — "Choose 1 Forward opponent controls — Break" — the line
     * that says what was chosen and what is about to happen to it.
     *
     * <p>Suppressed while a Summon resolves off the Stack, where the "[Summon] Resolving …" line
     * printed a moment earlier already carries the card's whole effect and this only restates it.
     * Auto and action abilities print no such line, so their header is the only account the log
     * gives of the choose and always appears.
     *
     * <p>Separate from {@link #logEntry(String)} rather than a flag inside it because the two are
     * not interchangeable: an effect's outcomes ("Duncan → returned to hand") and its skipped-gate
     * notes are wanted in every case, and only this one restates something already said.
     */
    default void logChooseHeader(String message) { logEntry(message); }

    /** Returns {@code true} if P1 is the ability user for this context. */
    boolean isP1();

    /**
     * Records {@code targets} as the most-recently chosen target set for this ability's resolution.
     * Used so a follow-up clause (e.g. "That Forward's controller …") can refer back to the
     * controllers of the targets picked by the primary.
     */
    void recordChosenTargets(java.util.List<ForwardTarget> targets);

    /** Returns the targets recorded by the most recent {@link #recordChosenTargets} call, or an empty list. */
    java.util.List<ForwardTarget> lastChosenTargets();

    // ---- Sequential "X. When you do so, Y." progress signalling --------------

    /**
     * Resets the per-effect progress flag to {@code true} before a primary effect runs.
     * Used by sequential "X. When you do so, Y." effects to decide whether the follow-up runs.
     */
    void resetEffectProgress();

    /**
     * Marks the current effect as fizzled (it did nothing — e.g. no eligible target was
     * available or the player declined). Suppresses any "When you do so" follow-up.
     */
    void markEffectFizzled();

    /** Returns {@code true} if the most recent effect made progress (was not fizzled). */
    boolean effectMadeProgress();

    /**
     * The payoff of "X. When you do so, Y", now that X is done. Y is a delayed auto ability of its
     * own (rule 11.8.17), with the source and controller of the ability that created it (11.8.17.5).
     * It goes on the Stack choosing its targets (11.8.9), and both players get priority before it
     * resolves. "If you do so, Y" is the rest of the same effect and never comes here.
     *
     * <p>{@code payoffText} is Y, read for those targets and shown on the Stack. {@code payoff} is
     * what resolves it, carrying whatever X settled: X itself, a count, a card. Inside an ability
     * that resolves as it triggers, which only the "chosen by your opponent's …" ones do, the
     * payoff runs at once: a cancel has to land before the choice that fired it.
     */
    void triggerWhenYouDoSo(CardData source, String payoffText, int xValue, Consumer<GameContext> payoff);

    // ---- P1 forwards --------------------------------------------------------

    /** Number of P1 forwards currently on the field. */
    int p1ForwardCount();

    /**
     * The effective {@link CardData} for P1's forward at {@code idx}.
     * Returns the top (primed) card when the slot is in a Primed state.
     */
    CardData p1Forward(int idx);

    /**
     * Whether the field card {@code card} counts as {@code elem} right now — its printed Elements
     * plus any it has gained from the board (Kimahri 1-103C). Use this rather than
     * {@link CardData#containsElement} whenever the card being tested is on the field.
     *
     * <p>The default answers from the printed Elements alone, which is all a caller without a
     * board can know; the live implementation consults the board.
     */
    default boolean fieldCardHasElement(CardData card, String elem) {
        return card != null && card.containsElement(elem);
    }

    /** Accumulated damage on P1's forward at {@code idx}. */
    int p1ForwardCurrentDamage(int idx);

    /** Field state (ACTIVE / DULL) of P1's forward at {@code idx}. */
    CardState p1ForwardState(int idx);

    /**
     * Applies {@code amount} damage to P1's forward at {@code idx}, refreshes
     * the slot, and breaks the forward if its remaining power reaches zero.
     */
    void damageP1Forward(int idx, int amount);

    // ---- P2 forwards --------------------------------------------------------

    /** Number of P2 forwards currently on the field. */
    int p2ForwardCount();

    /** The {@link CardData} for P2's forward at {@code idx}. */
    CardData p2Forward(int idx);

    /** Accumulated damage on P2's forward at {@code idx}. */
    int p2ForwardCurrentDamage(int idx);

    /** Field state of P2's forward at {@code idx}. */
    CardState p2ForwardState(int idx);

    /**
     * Applies {@code amount} damage to P2's forward at {@code idx}, refreshes
     * the slot, and breaks the forward if its remaining power reaches zero.
     */
    void damageP2Forward(int idx, int amount);

    // ---- Effective Job and Element ------------------------------------------
    //
    // A card's printed Job and Element are on the CardData; what it counts as *right now* is
    // board state, so it can only be answered here. A filter inside a one-shot effect that asks
    // the CardData directly gets the printed answer and spares or hits the wrong card —
    // invisible to the golden file and to both reports, because no parse, name or description
    // moves. The two accessors below are how a parser asks the live question instead.
    //
    // For cards ON THE FIELD only. Two of the three stores behind the Element answer
    // (MainWindow.elementOverrideMap, permanentExtraJobMap) are keyed by equality rather than by
    // identity, and CardData is a record — so asking about a copy in hand, deck or the Break Zone
    // can return an override standing on a different copy of the same printing that is on the
    // field. Every caller today passes a field card; a filter over a revealed, searched or
    // Break-Zone card must keep reading the printed value off the CardData.

    /**
     * Whether {@code card} counts as {@code element} right now — after "becomes the named
     * Element" (Yuna 12-105L, Yuna 2-138L, Shantotto 7-071R), after Elements gained from the
     * opposing board (Kimahri 1-103C), and after a self-granted set (Shantotto Re-099L/1-107L).
     *
     * <p>Accepts the bar-separated form and {@code "Multi-Element"}, exactly as the printed
     * {@link CardData#containsElement} does, so a call site converts without changing its filter
     * string.
     *
     * @param card    a card on the field; see the note above for why that matters
     * @param element the Element to test, or a {@code '|'}-separated set of them
     */
    boolean effectiveHasElement(CardData card, String element);

    /**
     * Whether {@code card} satisfies {@code jobFilter} right now — after a Job grant
     * (MainWindow.permanentExtraJobMap) and after Exdeath 3-100L has stripped every Job the
     * opponent controls for the turn, which a Job filter must then pass over.
     *
     * @param card      a card on the field; see the note above for why that matters
     * @param jobFilter the Job to test, or a {@code '|'}-separated set of them
     */
    boolean effectiveHasJob(CardData card, String jobFilter);

    // ---- Targeted selection -------------------------------------------------

    /**
     * Shows a modal dialog letting P1 choose up to {@code maxCount} eligible
     * field cards and returns their targets.
     *
     * @param maxCount     maximum number of cards the player may select
     * @param upTo         if {@code true} the player may confirm with fewer than {@code maxCount}
     * @param opponentOnly if {@code true} only P2's cards are offered as targets
     * @param selfOnly     if {@code true} only P1's cards are eligible
     * @param condition    optional eligibility filter: {@code "active"}, {@code "dull"},
     *                     {@code "damaged"}, {@code "attacking"}, {@code "blocking"},
     *                     or {@code null} for any
     * @param element      optional element name to restrict targets; {@code null} = any
     * @param costVal      CP cost filter value; {@code -1} = no filter
     * @param costCmp      {@code "less"}, {@code "more"}, or {@code null} for exact
     * @param forwards        include Forwards as eligible targets
     * @param backups         include Backups as eligible targets
     * @param monsters        include Monsters as eligible targets
     * @param jobFilter       optional job name(s) to restrict targets; {@code null} = any;
     *                        bar-separated (e.g. {@code "Standard Unit|Warrior of Light"}) for OR
     * @param cardNameFilter  optional exact card name to restrict targets; {@code null} = any
     * @param categoryFilter  optional category substring to restrict targets; {@code null} = any
     * @param excludeName     optional card name to exclude; {@code null} = none excluded
     */
    List<ForwardTarget> selectCharacters(int maxCount, boolean upTo, boolean opponentOnly,
            boolean selfOnly, String condition, String element, int costVal, String costCmp,
            int powerVal, String powerCmp,
            boolean forwards, boolean backups, boolean monsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean summons,
            String excludeElement, boolean withoutMulticard);

    /**
     * Lets the resolving player pick from the union of two independent target descriptions —
     * Gnash 7-057R's "choose 1 Forward of cost 1 opponent controls or 1 Monster of cost 2 or less
     * opponent controls", and 30-026R Zenos's "choose 1 Forward you control or 1 Job Warrior of
     * Light Forward opponent controls", whose halves name different sides.
     *
     * <p>Cannot be expressed as one {@link #selectCharacters} call: its filters are a conjunction
     * narrowing a single pool, and this offers two pools whose card type and cost ceiling travel
     * together. Each spec is resolved through the same eligibility rules a lone
     * {@code selectCharacters} would apply, so the "cannot be chosen" shields on either half hold,
     * and a taunting card in either half narrows the whole choice.
     *
     * <p>Both printings break what they choose, and the AI answers for that: the opponent's dearest
     * card the choice reaches, or, when it reaches none of theirs, the cheapest of its own.
     *
     * <p>How many to pick and whether the count is a ceiling are read from {@code first}; the
     * second spec contributes only its filters. A card answering both descriptions is offered once.
     *
     * <p>Picking none is a legal answer, and returns an empty list — as it is when nothing on
     * either description is on the board.
     */
    List<ForwardTarget> selectCharactersEitherSpec(TargetSpec first, TargetSpec second, String title);

    /**
     * Lets the resolving player pick any number of Forwards whose printed costs sum to at most
     * {@code maxTotalCost}, and returns them — Vincent 2-077L's Death Penalty.
     *
     * <p>A budget rather than a per-card ceiling, so it cannot be expressed as one of
     * {@link #selectCharacters}'s filters: which Forwards are still affordable depends on what has
     * already been picked. The selection runs on the board like any other, with a running total on
     * the confirm bar and the confirm held shut while the picks overspend.
     *
     * <p>Picking none is a legal answer, and returns an empty list.
     */
    List<ForwardTarget> selectForwardsWithTotalCostAtMost(int maxTotalCost);

    /** One target picked for a tiered-damage selection, paired with the damage its tier carries. */
    record TieredDamagePick(ForwardTarget target, int damage) {}

    /**
     * Lets the resolving player pick the opponent's Forwards for a selection that deals a
     * <em>different</em> amount to each pick — Palom 3-016H's Meteor, "Deal 1 of them 6000 damage,
     * 1 of them 4000 damage, and 1 of them 2000 damage."
     *
     * <p>Cannot be expressed as a single {@link #selectCharacters} call: that returns an unordered
     * set of picks with nothing saying which one takes which amount, so the mapping would fall to
     * selection order — which the board dialog neither shows nor lets the player control. This
     * asks once per amount instead, labelling each prompt with the damage that pick will take, and
     * never offers a Forward already picked. Declining a prompt drops that amount and the sequence
     * carries on, which is what "up to" means here.
     *
     * <p>No damage is dealt — the picks are returned for the caller to apply, so the whole
     * selection is made against an unchanged board. Applying damage between prompts would let the
     * first break shift the indices the remaining picks are recorded at.
     *
     * @param amounts the damage each successive pick will be dealt, in prompt order
     * @return one entry per prompt that was answered, in prompt order; empty when none were
     */
    List<TieredDamagePick> selectOppForwardsForTieredDamage(int[] amounts);

    /**
     * Shows a modal dialog letting P1 choose up to {@code maxCount} eligible
     * cards from a Break Zone and returns their targets.
     *
     * @param opponentZone    if {@code true}, selects from P2's Break Zone; otherwise P1's
     * @param condition       optional eligibility filter; {@code null} = any
     * @param element         optional element name to restrict targets; {@code null} = any
     * @param costVal         CP cost filter value; {@code -1} = no filter
     * @param costCmp         {@code "less"}, {@code "more"}, or {@code null} for exact
     * @param forwards        include Forwards as eligible targets
     * @param backups         include Backups as eligible targets
     * @param monsters        include Monsters as eligible targets
     * @param jobFilter       optional job name(s); {@code null} = any; bar-separated for OR
     * @param cardNameFilter  optional exact card name; {@code null} = any
     * @param categoryFilter  optional category substring; {@code null} = any
     * @param excludeName     optional card name to exclude; {@code null} = none excluded
     */
    List<ForwardTarget> selectCharactersFromBreakZone(int maxCount, boolean upTo,
            boolean opponentZone, boolean bothZones, String condition, String element, int costVal, String costCmp,
            int powerVal, String powerCmp,
            boolean forwards, boolean backups, boolean monsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean summons,
            String excludeElement, boolean withoutMulticard);

    /**
     * As the method above, with {@code gate} refusing combinations the card text rules out —
     * "choose any number of Job Member of the Turks with different names in your Break Zone"
     * (15-140S Rufus). It binds the selection, not the pool: every eligible card is still offered,
     * and it is taking a second card of a name already picked that is refused.
     *
     * <p>One Break Zone only: {@code spec.bothZones()} is refused, since the either-player picker
     * takes no gate. The spec's field-only members ({@code opponentOnly}, {@code selfOnly}) are
     * not read.
     */
    List<ForwardTarget> selectCharactersFromBreakZone(TargetSpec spec, PickGate gate);

    /**
     * Presents the ability user with a list of Summons and auto-abilities on the stack
     * and cancels the one they choose, preventing its effect from resolving.
     */
    void cancelStackEntry();

    /**
     * "Choose 1 Summon [of cost N or less]. Cancel its effect." — a Summon on the Stack only, and
     * within the cost bound: 4-136C Summoner (3 or less), 8-088C Layle (4), 9-068H Mist Dragon (5),
     * and at any cost 1-053C Summoner, 5-031H Edward, 4-038L Celes and 23-043R Venat.
     * {@link #cancelStackEntry} also offers auto-abilities, which only the "Summon or auto-ability"
     * printings allow.
     *
     * @param costVal the printed-cost bound, or {@code -1} for none
     * @param costCmp {@code "less"} or {@code "more"}; ignored without a bound
     */
    void cancelChosenSummonOnStack(int costVal, String costCmp);

    /**
     * Prompts for one Summon or auto-ability on the Stack — the same choice
     * {@link #cancelStackEntry()} offers — and makes the damage it deals become 0 for the rest of
     * this turn instead of cancelling it: 29-012H Neon's Runic.
     *
     * <p>A replacement, not a reduction, and it covers damage to Forwards and to a player alike,
     * so both damage paths read it before anything that would scale the figure.
     */
    void chooseStackEntryZeroItsDamageThisTurn();

    /**
     * Prompts for one Summon on the Stack, either player's, and increases the damage it deals to a
     * Forward this turn by {@code amount} — 13-065R Rydia.
     */
    void chooseStackSummonDamageToForwardsIncreasesThisTurn(int amount);

    /**
     * Cancels the Summon whose casting triggered the ability now resolving — Clione 4-125C's
     * "cancel the Summon's effect". Nothing is chosen: "the Summon" is definite, and it is the
     * topmost Summon on the Stack, which is the one this trigger was pushed on top of.
     *
     * <p>Does nothing when no Summon is on the Stack, which is what an ability reaching this from
     * anywhere but its cast-time trigger would find.
     */
    void cancelTriggeringSummon();

    /**
     * Cancels one auto-ability on the stack (chosen by the active player), then if the source
     * card is a Forward currently on the field, deals {@code damage} to it — 12-002H Amaterasu.
     * The Forward is found by identity, so another copy of the same printing is untouched.
     */
    void cancelAutoAbilityAndDamageSourceIfForward(int damage);

    /**
     * Filters the stack to entries matching {@code filter}, presents a selection dialog to the
     * human player (or AI logic), then marks the chosen entry as cancelled so its effect is
     * suppressed when it resolves.  If no entries match the filter, logs a message and returns.
     * {@code prompt} is the dialog header shown to the human player.
     *
     * <p>When {@code requiresControllerTarget} is {@code true}, the filter is further restricted
     * to entries whose {@link StackEntry#preSelectedTargets()} include at least one target owned
     * by the cancelling player ("that is choosing a Forward you control").  Entries with no stored
     * targets are treated as passing the check (permissive fallback).
     */
    /**
     * Chooses one Stack entry matching {@code filter} and puts a second copy of its auto-ability
     * on the Stack, triggered from {@code newSource} and controlled by this context's player —
     * Gogo 27-099H.
     *
     * <p>The original is left alone: this copies, it does not steal. The copy goes on top, so it
     * resolves before the entry it was taken from.
     */
    void copyChosenAutoAbilityOnStack(java.util.function.Predicate<StackEntry> filter,
            String prompt, CardData newSource);

    /**
     * Chooses one Stack entry matching {@code filter} and cancels it.
     *
     * @return the entry that was cancelled, or {@code null} when nothing matched, the choice was
     *     declined, or the cancel did not take. Leviathan 18-096C reads it to find "that Forward",
     *     the card the cancelled auto-ability was triggered from.
     */
    StackEntry cancelFilteredAbilityOnStack(java.util.function.Predicate<StackEntry> filter, String prompt, boolean requiresControllerTarget);

    /**
     * The Stack entries choosing exactly one card, a Forward this context's player controls that
     * meets {@code spec} — what a "that is choosing only 1 [Category N] Forward you control" cancel
     * may take (Cyan 24-003H, Aerith 25-110R, Sylvestre 26-110R). The same predicate the activation
     * gate applies, from {@link MainWindow#choosingOnlyOwnForward}.
     */
    Predicate<StackEntry> choosingOnlyOwnForward(ActionResolver.ChoosingOnlyOwnForward spec);

    /**
     * The Stack entries choosing at least one card this context's player controls that passes
     * {@code filter} — what a "that is choosing a [filter] you control" cancel may take (27-055R
     * Ignis). The same predicate the activation gate applies, from
     * {@link MainWindow#stackEntryChoosingOwn}.
     */
    Predicate<StackEntry> stackEntryChoosingOwn(Predicate<CardData> filter);

    /**
     * The Stack entries choosing at least one {@code type} — Forward, Backup, Monster or Character —
     * this context's player controls: what a "choosing a [type] you control" cancel may take (10-063C
     * Y'shtola, 17-123L Minwu, 2-080C Carbuncle). The same predicate the activation and cast gates
     * apply, from {@link MainWindow#stackEntryChoosingOwnType}.
     */
    Predicate<StackEntry> stackEntryChoosingOwnType(String type);

    /**
     * The Stack entries one of whose targets is {@code card}, as they stand now — what 30-076L
     * Cloud's "ability that is choosing Cloud" may take. The same predicate the activation gate
     * applies, from {@link MainWindow#stackEntryChoosing}.
     */
    Predicate<StackEntry> stackEntryChoosing(CardData card);

    /**
     * Chooses one Stack entry matching {@code filter} and leaves it where it is — the choice is
     * the whole of this call, for effects that act on what the ability came from rather than on
     * the ability. 25-088H Famfrit, the Darkening Cloud: "Choose 1 auto-ability triggered from a
     * Forward. Put that Forward into the Break Zone."
     *
     * <p>Chosen the way {@link #cancelFilteredAbilityOnStack} chooses, except that protection from
     * being cancelled does not apply: nothing is being cancelled.
     *
     * @return the chosen entry, or {@code null} when nothing matched or the choice was declined
     */
    StackEntry chooseAbilityOnStack(java.util.function.Predicate<StackEntry> filter, String prompt);

    /**
     * Where {@code card} — this very card, by identity — sits on either player's field, or
     * {@code null} if it is not there. For effects that name a card they did not choose on the
     * board ("that Forward", reached through a Stack entry), which must not act on another copy
     * of the same printing.
     *
     * <p>{@code null} too for the resolving ability's own card when it has changed zones since the
     * ability went onto the Stack: back on the field, it is a new card (rule 7.4), not the one the
     * ability's "[Self]" means.
     */
    ForwardTarget fieldSlotOf(CardData card);

    /**
     * The slot of every Character this context's player controls, Forwards, Backups and Monsters,
     * for a parser to narrow through {@link #targetCard}: 25-102C Rosa's "the Card Name Cecil and
     * Card Name Ceodore you control", where a Backup qualifies as surely as a Forward.
     */
    List<ForwardTarget> ownFieldSlots();

    /**
     * How many times a Character of the given printed types (and Category, when not {@code null})
     * has entered this context's player's field this turn — 25-065R Tifa's "for each Category VII
     * Forward that has entered your field this turn". A card that left and came back entered
     * twice, as two cards (rule 7.4), so it counts twice; one still on the field counts no less
     * than one that has since left.
     */
    int countSelfCharactersEnteredThisTurn(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String categoryFilter);

    /**
     * The cards at {@code targets} as they are now, held for an effect that acts on them later —
     * 9-020R Rhitahtyn's damage at the end of the turn, 28-043R Gi Nattak's break at the end of the
     * opponent's. A slot is no way to hold a card that long: the row closes up as cards leave it.
     * {@link #slotsNowOf} finds them again.
     */
    List<CardRef> holdForLater(List<ForwardTarget> targets);

    /**
     * Where the cards {@code held} ({@link #holdForLater}) sit on the field now, in order. One
     * that has left the field, or left it and come back as a new card (rule 7.4), is not among them.
     */
    List<ForwardTarget> slotsNowOf(List<CardRef> held);

    /**
     * The plural form of {@link #cancelFilteredAbilityOnStack}: lets the resolving player pick as
     * many matching Stack entries as they like and cancels every one of them — Jecht 14-108H's
     * Jecht Block and Shelke 16-029R's Countertek.
     *
     * <p>Choosing none is a legal answer ("any number" includes zero), so a cancelled dialog
     * cancels nothing rather than falling back to a default pick. Entries protected from being
     * cancelled are never offered.
     */
    void cancelAnyNumberOfAbilitiesOnStack(java.util.function.Predicate<StackEntry> filter, String prompt);

    /**
     * Filters the stack to entries matching {@code filter} and presents a selection dialog the same
     * way as {@link #cancelFilteredAbilityOnStack}, but the chosen entry is only cancelled if the
     * canceller's opponent declines (or is unable) to pay the full {@code cost} in CP. The payment
     * is pay-in-full-or-decline — there is no partial payment that still averts the cancellation.
     */
    void cancelFilteredAbilityOnStackUnlessOpponentPays(java.util.function.Predicate<StackEntry> filter, String prompt, int cost);

    /**
     * Body of a "chosen by opponent's Summons or abilities" auto-ability: gates the *implicit*
     * target — whatever Summon/ability just triggered this reaction, currently mid-selection of a
     * Character this context's controller owns — behind a pay-in-full-or-decline CP tax. If the
     * opponent declines (or is unable) to pay the full {@code cost}, the in-progress selection is
     * cancelled so the triggering Summon/ability ends up choosing nothing.
     */
    void cancelChosenSelectionUnlessOpponentPays(int cost);

    /**
     * Discard-cost sibling of {@link #cancelChosenSelectionUnlessOpponentPays}: the opponent must
     * discard {@code count} cards from hand (in full) to prevent the in-progress selection from
     * being cancelled. Declining — or holding fewer than {@code count} cards — cancels the triggering
     * Summon/ability's choice of this context's controller's Character(s).
     */
    void cancelChosenSelectionUnlessOpponentDiscards(int count);

    /**
     * Crystal-alternative sibling of {@link #cancelChosenSelectionUnlessOpponentPays}: the opponent may
     * prevent the in-progress selection from being cancelled by paying EITHER {@code cpCost} CP the
     * normal way OR {@code crystalCost} Crystals. The Crystal option is unavailable when the opponent
     * holds fewer than {@code crystalCost} Crystals. Declining both cancels the triggering
     * Summon/ability's choice of this context's controller's Character(s).
     */
    void cancelChosenSelectionUnlessOpponentPaysOrCrystal(int cpCost, int crystalCost);

    /**
     * Unconditionally cancels the in-progress selection that triggered this reactive "chosen by
     * opponent's Summons or abilities" auto-ability — used when the controller has already paid the
     * ability's optional cost upstream (Phantasmal Girl's "you may pay 《2》. When you do so, cancel
     * their effects."; Regis/Tama/Yuna's "…put/discard…, cancel its effect."), so no further choice
     * is offered. The triggering Summon/ability ends up choosing nothing.
     */
    void cancelChosenSelection();

    /**
     * Banon: reveals (peeks) the top card of the controller's deck; if it is of {@code type}
     * (e.g. {@code "Backup"}), cancels the in-progress selection. The revealed card stays on top.
     */
    void revealTopDeckCancelChosenIfType(String type);

    /**
     * Siren (V): mills the top card of the controller's deck into their Break Zone; if that card is
     * NOT of {@code type} (e.g. {@code "Forward"}), cancels the in-progress selection.
     */
    void millTopDeckCancelChosenIfNotType(String type);

    /**
     * Vorpal Bunny (28-091R): mills the top card of the controller's deck into their Break Zone and
     * answers whether that card is NOT of {@code type} (e.g. {@code "Forward"}) — the mismatch that
     * buys the card's follow-up effect on the Forward it already chose. Mills exactly as
     * {@link #millTopDeckCancelChosenIfNotType} does, but hands the comparison back to the caller
     * instead of cancelling the selection with it.
     *
     * <p>An empty deck puts no card into the Break Zone, so there is nothing for "the card put into
     * the Break Zone" to refer to and the answer is {@code false} — the follow-up does not happen.
     */
    boolean millTopDeckIsNotType(String type);

    /**
     * Colkhab (18-041C): both players mill the top card of their deck; if the two milled cards share
     * a card type, the in-progress selection is cancelled. Two-sided sibling of
     * {@link #millTopDeckCancelChosenIfNotType}, and cancels on a match rather than on a mismatch.
     *
     * <p>An empty deck on either side mills nothing and cancels nothing — with only one card there is
     * no pair to compare.
     */
    void millTopDeckBothCancelChosenIfSameType();

    /**
     * Loads {@code targets} as the pre-selected targets for the ability about to be resolved.
     * Called by {@link MainWindow} just before running the resolution lambda, so that
     * {@link ActionResolver}'s {@code selectTargets} can return them without showing a dialog.
     */
    void preloadTargets(java.util.List<ForwardTarget> targets);

    /**
     * Consumes and returns the targets loaded by {@link #preloadTargets}, or {@code null} if none
     * were loaded.  Subsequent calls return {@code null} until the next {@link #preloadTargets}.
     */
    java.util.List<ForwardTarget> consumePreloadedTargets();

    /**
     * Loads the division of damage an ability settled as it went on the Stack, one amount per target
     * it still has, in the order {@link #preloadTargets} hands them over ({@code MainWindow.stackDivisions}).
     */
    default void preloadSettledDivision(java.util.List<Integer> amounts) {}

    /**
     * Consumes and returns the division loaded by {@link #preloadSettledDivision}, or {@code null}
     * when none was — a division nobody settled, divided as it resolves.
     */
    default java.util.List<Integer> consumeSettledDivision() { return null; }

    /**
     * Loads the selections the effect about to resolve made as it went on the Stack
     * ({@link ChoiceRehearsal}), each cut down to the targets still there. The primitive that made
     * each one answers from it rather than asking again.
     */
    default void preloadStackChoices(java.util.List<StackChoice> choices) {}

    /** Whether a selection loaded by {@link #preloadStackChoices} is still to be replayed. */
    default boolean hasStackChoices() { return false; }

    /**
     * Whether {@code choice} cannot be made: one of its sets, or the two together, has too few cards
     * to choose from ({@link MainWindow#canFillBoth}). A question only: nothing is chosen.
     */
    default boolean lacksChoice(TwoSetChoice choice) { return false; }

    /**
     * The cards {@code pick} may not take because {@code later}, the picks made after it, would then find
     * fewer than they could: with one Backup, which is also a Forward, "Choose 1 Forward and 1 Backup"
     * (2-047L Rinoa) leaves it for the Backup. A player may leave an "up to" pick short, so only the CPU
     * is held to filling those. A question only: nothing is chosen.
     *
     * @param taken    the cards earlier picks took, which none of these can
     * @param isSelect whether the text says "select", which "cannot be chosen" does not stop
     */
    default List<ForwardTarget> neededByLaterPicks(List<ForwardTarget> taken, TargetSpec pick, List<TargetSpec> later,
            boolean isSelect) { return List.of(); }

    /**
     * Runs {@code primitive}, one that chooses and then acts on the choice, for its choice alone:
     * the player chooses, nothing is done, and the choice is handed back under {@code name}.
     * {@code null} when this context cannot.
     */
    default StackChoice chooseOnly(String name, Runnable primitive) { return null; }

    /**
     * Moves a Stack entry's chosen target, for the five abilities whose criteria {@code spec}
     * describes (see {@link TargetRedirect}). Picks an eligible entry — prompting when more than
     * one qualifies — works out the replacement, and rewrites the entry via
     * {@link StackEntry#preSelectedTargets()} so it resolves against the new permanent. The entry
     * is NOT cancelled; it still resolves, just against something else.
     *
     * <p>Does nothing when no entry qualifies, when no legal replacement exists ("if possible"),
     * or when the player declines an optional redirect.
     *
     * <p>Legality of the replacement is checked as far as the board can answer it: the card must
     * be in the right zone, of the right Element, and not protected from being chosen by an
     * effect of that kind. Restrictions belonging to the redirected effect itself — "choose 1
     * Forward of cost 3 or less" — are not re-derived, matching how the cancel family already
     * treats its own target filters.
     */
    void redirectChosenTarget(TargetRedirect spec, CardData source);

    /**
     * Puts {@code t} into the Break Zone — "put it into the Break Zone" (12-107R Lunafreya, 24-100C
     * Cecil). A put is not a break: "cannot be broken" protection that {@link #breakTarget} would
     * respect does not stop it, and a Forward put this way is not one broken this turn.
     */
    void forceTargetToBreakZone(ForwardTarget t);

    /**
     * Kefka 15-071H: the resolving player divides every Forward their opponent controls into
     * {@code groupCount} groups, that opponent keeps one group, and the rest are put into the
     * Break Zone.
     *
     * <p>Two players decide in turn, which is what separates this from every other removal on this
     * interface: the shape of the choice is set by one of them and its outcome by the other, so
     * neither can be reduced to a target list the caller passes in.
     *
     * <p>Nothing is <em>chosen</em> here in the rules' sense — the effect names the whole row — so
     * a Forward that cannot be chosen by Summons or abilities is divided up with the rest, and the
     * cards that leave do so by being put into the Break Zone rather than broken.
     *
     * <p>An opponent with no Forwards is left alone, and a group may legally be empty: keeping the
     * empty one loses the player everything, which is the threat the card trades on.
     */
    void divideOpponentForwardsIntoGroups(int groupCount);

    /**
     * Moves the top {@code count} cards from the opponent's main deck into their Break Zone.
     */
    void opponentMillCards(int count);

    /**
     * Mills the top {@code millCount} cards from the opponent's deck into their Break Zone,
     * then draws {@code drawCount} cards for the ability user if all milled cards share
     * at least one common element.
     */
    void opponentMillIfSameElementDraw(int millCount, int drawCount);

    /**
     * {@link #opponentMillIfSameElementDraw} with card type in place of Element — 8-055C Selkie,
     * "If both cards are of the same type, draw 1 card."
     */
    void opponentMillIfSameTypeDraw(int millCount, int drawCount);

    /**
     * Moves the top {@code count} cards from the ability user's own main deck into their Break Zone,
     * animating each card sliding from deck to break zone.
     */
    void millCards(int count);

    /**
     * Displays the opponent's hand to the ability user in a timed popup window.
     */
    void revealOpponentHand();

    /**
     * Reveals the top card of the specified deck in a modal popup, then evaluates
     * each clause in order against the revealed card. Every matching effect clause fires, since
     * the printed "If it is …" sentences are independent (28-029C Shantotto's Ice/Fire reveal
     * meets two); the first matching clause that moves the card ends the reveal. If no clause
     * matches, the card is returned to the top of the deck.
     *
     * @param clauses      ordered list of condition/action pairs built by the parser
     * @param opponentDeck {@code true} to reveal from the opponent's deck instead of the ability user's
     */
    void revealTopDeckCard(List<RevealClause> clauses, boolean opponentDeck);

    /**
     * Reveals the top card of the player's deck in a modal popup, then applies {@code onEven} or
     * {@code onOdd} depending on whether the revealed card's CP cost is even or odd.
     *
     * <p>{@code addRevealedToHand} says what becomes of the card afterwards, and the two printings
     * disagree, so it is not a default either way. 9-117C Mog (VI) prints "Add the revealed card
     * to your hand" after each branch and passes {@code true}. 11-035R Setzer names no disposition
     * at all, so his card goes back on top of the deck where it was revealed from — passing
     * {@code true} for him would hand his controller a card the printing never gives them.
     */
    void revealTopDeckCostParityEffect(java.util.function.Consumer<GameContext> onEven,
                                       java.util.function.Consumer<GameContext> onOdd,
                                       boolean addRevealedToHand);

    /**
     * Each player reveals the top card of their deck. Each player whose revealed card satisfies
     * {@code eligibleCondition} and may enter their field may play it there; otherwise it stays on
     * top of their deck. Both cards are revealed before either player decides.
     */
    void revealEachPlayerTopDeckMayPlay(Predicate<CardData> eligibleCondition);

    /**
     * Reveals the top card of the player's deck in a modal popup, breaks all opponent Forwards
     * with the same cost as the revealed card, then adds the revealed card to the player's hand.
     */
    void revealTopBreakSameCostAddToHand();

    /**
     * Lets P1 choose one eligible card from their hand and places it onto the field
     * without paying costs.
     *
     * @param inclForwards include Forwards as eligible choices
     * @param inclBackups  include Backups as eligible choices
     * @param inclMonsters include Monsters as eligible choices
     * @param costVal      maximum (or exact) cost threshold
     * @param costCmp      {@code "less"}, {@code "more"}, or {@code null} for exact match
     */
    /**
     * @param jobFilter      bar-separated job name(s); {@code null} = any
     * @param cardNameFilter exact card name; {@code null} = any
     * @param categoryFilter category substring; {@code null} = any
     *                       When both {@code jobFilter} and {@code cardNameFilter} are non-null
     *                       a card is eligible if it matches <em>either</em> (OR logic).
     */
    /**
     * @param costVal2    second exact cost value for "cost N or M" two-value filter; {@code -1} = unused
     * @param excludeName card name to exclude from eligible choices; {@code null} = none
     * @param entersDull  if {@code true} the placed card enters the field in a dulled state
     * @return the card that was played, or {@code null} when none was — nothing eligible, or the
     *     player declined. 16-089H Zack's "If its cost is 5 or more, …" reads it.
     */
    CardData playCharacterFromHand(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            int costVal, String costCmp, int costVal2,
            String jobFilter, String cardNameFilter, String categoryFilter,
            String elementFilter, String excludeName, boolean entersDull, String excludeElement,
            boolean suppressAutoAbility, String withTrait);

    /**
     * The card the AI would take if {@link #playCharacterFromHand} played from this player's hand
     * under the same filters — the dearest eligible card, the first of them on a tie, other than
     * one that would clash with a Character arriving from Warp — or {@code null} when none is
     * eligible. Asked, not played, and usually before a cost is paid: a clash on the field now is
     * left to the play itself, since the cost may take the other copy off the field first (1-181H
     * Onion Knight returning itself to play another).
     */
    CardData bestPlayableFromHand(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            int costVal, String costCmp, int costVal2,
            String jobFilter, String cardNameFilter, String categoryFilter,
            String elementFilter, String excludeName, String excludeElement, String withTrait);

    /** {@link #bestPlayableFromHand} under {@code filter}, passing over the cards {@code leaveOut} names. */
    CardData bestPlayableFromHand(HandPlayFilter filter, Predicate<CardData> leaveOut);

    /**
     * The "each player may play 1 [type] … from their hand onto the field" wording — 28-051R
     * Black Cat. Both players get the same offer, applied to their own hand and their own field,
     * with the same filters and the same meaning for every parameter as
     * {@link #playCharacterFromHand}.
     *
     * <p>Resolves in turn order: the turn player chooses first, then their opponent, who by then
     * can see what was played. The controller of the ability has no priority here — it is "each
     * player", not "you, then your opponent".
     *
     * <p>Either player may decline, and one declining does not stop the other. The effect counts
     * as having fizzled only if neither played.
     */
    void eachPlayerMayPlayCharacterFromHand(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, int costVal, String costCmp, int costVal2,
            String jobFilter, String cardNameFilter, String categoryFilter,
            String elementFilter, String excludeName, boolean entersDull, String excludeElement,
            boolean suppressAutoAbility, String withTrait);

    /**
     * The resolving player's opponent may play 1 matching Character from their hand onto their
     * own field — "your opponent may play 1 Forward from their hand onto the field" (3-071H Chaos,
     * Walker of the Wheel). Same filters, and the same meaning for every parameter, as
     * {@link #playCharacterFromHand}; the opponent chooses, and may decline.
     *
     * @return the card played, or {@code null} if none was
     */
    CardData opponentMayPlayCharacterFromHand(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, int costVal, String costCmp, int costVal2,
            String jobFilter, String cardNameFilter, String categoryFilter,
            String elementFilter, String excludeName, boolean entersDull, String excludeElement,
            boolean suppressAutoAbility, String withTrait);

    /**
     * One half of a "play 1 A or 1 B from your hand onto the field" union: the filters of
     * {@link #playCharacterFromHand}, each with the same meaning, bundled so that two can be passed
     * to {@link #playCharacterFromHandEither}.
     */
    record HandPlayFilter(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            int costVal, String costCmp, int costVal2, String jobFilter, String cardNameFilter,
            String categoryFilter, String elementFilter, String excludeName, String excludeElement,
            String withTrait) {}

    /**
     * Plays 1 card from the resolving player's hand that either filter admits — 29-067C Krile:
     * "Play 1 Card Name Galuf of cost 6 or less or 1 Earth Forward of cost 4 or less from your hand
     * onto the field." One choice over the union, so each half keeps its own cost cap: a 6-cost
     * Galuf qualifies under the first, a 5-cost Earth Forward under neither. Declined the way
     * {@link #playCharacterFromHand} is, by cancelling the choice.
     *
     * @return the card played, or {@code null} if none was
     */
    CardData playCharacterFromHandEither(HandPlayFilter first, HandPlayFilter second);

    /**
     * Whether {@code card} is in either player's Break Zone, by identity — "if that Forward is put
     * into the Break Zone" read after the break, which a protection or a replacement (removed from
     * the game instead) may have stopped (3-071H Chaos, Walker of the Wheel).
     */
    boolean isInBreakZone(CardData card);

    /**
     * Repeatedly prompts the ability user to play matching characters from their hand onto the
     * field until no eligible cards remain or they decline.
     */
    void playAnyNumberFromHand(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter);

    /**
     * "Choose any number of [Forwards/Backups/Monsters/Characters] [opponent/you] control.
     * Return them to their owners' hands."
     *
     * <p>For P1 (human): loops showing a cancellable chooser drawn from the eligible zones;
     * each pick returns one card.  For P2 (AI): returns all eligible opponent-controlled cards
     * automatically; returns none of its own.
     *
     * @param opponentOnly restrict candidates to the ability user's opponent's field
     * @param selfOnly     restrict candidates to the ability user's own field
     */
    void chooseAnyNumberReturnToHand(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly);

    /**
     * Prompts the ability user to choose 1 Summon from their hand and casts it immediately
     * without paying its cost.
     *
     * @param maxCost            cost ceiling for eligible Summons; {@code -1} = no restriction
     * @param returnToHandAfterUse when {@code true}, the Summon returns to the caster's hand
     *                           after resolving instead of going to the Break Zone
     */
    void castSummonFromHandFree(int maxCost, boolean returnToHandAfterUse, String excludeElements);

    default void castSummonFromHandFree(int maxCost, boolean returnToHandAfterUse) {
        castSummonFromHandFree(maxCost, returnToHandAfterUse, null);
    }

    /**
     * Randomly reveals 1 card from the player's hand.  If it is a Summon, the player
     * may cast it without paying the cost.  The card stays in hand if it is not a Summon
     * or the player declines to cast.
     */
    void randomRevealHandCastIfSummonFree();

    /**
     * Shows all Summons in the player's hand with their effective cast cost reduced by
     * {@code discount} (floored at 1).  The player selects one to cast at that reduced cost,
     * or cancels.  Existing cost modifiers are also applied before the additional discount.
     */
    void castSummonFromHandDiscounted(int discount);

    /**
     * {@link #castSummonFromHandDiscounted} with the cost payable using CP of any Element, and,
     * when {@code rfgAfterUse}, the Summon removed from the game after it resolves instead of
     * going to the Break Zone — 16-123L Meia. Both riders belong to this one cast only.
     */
    void castSummonFromHandDiscountedAnyElement(int discount, boolean rfgAfterUse);

    /**
     * Searches the deck for a Summon matching the element and cost filters, then offers
     * the player a choice to cast it for free.  If the player declines to cast, the Summon
     * is put into the Break Zone.  The deck is shuffled after the search regardless.
     *
     * @param maxCost       cost ceiling; {@code -1} = no restriction
     * @param elementFilter element the Summon must have (e.g. {@code "Fire"}); {@code null} = any
     */
    /**
     * @return the CP cost of the Summon this search actually cast, or {@code -1} when none was —
     *         nothing matched, nothing was picked, or the player chose the Break Zone instead.
     *         2-142R Lenne's rider breaks its own card when the Summon it cast cost 5 or more, and
     *         that is the only place the cast Summon's cost is still in reach.
     */
    int searchAndCastSummonFreeFromDeck(int maxCost, String elementFilter);

    // ---- Zone-dispatch single-target effects --------------------------------

    /**
     * Applies {@code amount} damage to the target.
     * Only meaningful for Forwards and Monsters (Backups are ignored).
     */
    void damageTarget(ForwardTarget t, int amount);

    /**
     * Has the cards at {@code dealers} deal the next damages of {@link #damageTarget}, one each in
     * order, rather than the card whose Summon or ability is resolving: "each Forward deals damage
     * equal to its power to the other" (19-062R Nacht, 4-093R Hecatoncheir). A fight's two damages are
     * dealt at once, so each dealer is taken as it stands now, even if the first damage takes it off
     * the field. With no dealers, any damage not dealt yet is the resolving card's again.
     */
    void nextDamageDealtBy(ForwardTarget... dealers);

    /**
     * A Monster or Backup that is a Forward right now, with what an "all the Forwards" sweep reads
     * off a Forward: its card, state, damage, power as a Forward, and whether it is attacking or
     * blocking.
     */
    record ActingForward(ForwardTarget slot, CardData card, CardState state, int damage, int power,
            boolean attacking, boolean blocking) {}

    /**
     * The Monsters and Backups on {@code p1Side}'s field that are Forwards right now. One acting as
     * a Forward is a Forward for every eligible purpose, so a sweep over "all the Forwards" reaches
     * them as well as the Forward row — 4-018R Bomb's granted 4000 to all Forwards hits a Monster
     * another effect has made a Forward. Monsters first, then Backups, each in slot order, so a
     * sweep that may break them works from the end of the list back.
     */
    List<ActingForward> actingForwards(boolean p1Side);

    /**
     * Like {@link #damageP1Forward} but the damage bypasses all reduction effects.
     * One-shot shields are still consumed; persistent shields remain but provide no reduction.
     */
    void damageP1ForwardUnreduced(int idx, int amount);

    /**
     * Like {@link #damageP2Forward} but the damage bypasses all reduction effects.
     * One-shot shields are still consumed; persistent shields remain but provide no reduction.
     */
    void damageP2ForwardUnreduced(int idx, int amount);

    /**
     * Like {@link #damageTarget} but the damage bypasses all reduction effects.
     * One-shot shields are still consumed; persistent shields remain but provide no reduction.
     */
    void damageTargetUnreduced(ForwardTarget t, int amount);

    /**
     * Deals {@code amount} damage to the first Forward whose name matches {@code cardName}
     * (case-insensitive), searching the ability user's Forwards before the opponent's. Logs a
     * warning if no matching card is found.
     */
    void damageFieldForwardByName(String cardName, int amount);

    /**
     * Each player selects 1 Forward they control, then both receive {@code amount} damage.
     * P1 picks via dialog; P2 (AI) picks automatically — preferring a Forward whose effective
     * power exceeds {@code amount} so it survives, otherwise picking the lowest-cost Forward.
     * Skips a side that has no Forwards.
     */
    void eachPlayerSelectForwardAndDamage(int amount);

    /**
     * Each player may search their deck for up to {@code count} Forward(s) with power
     * &ge; {@code minPower} and add the chosen card(s) to their hand.
     * P1 is shown a yes/no offer then a search dialog; P2 AI always searches.
     */
    void eachPlayerMaySearchForwardMinPowerToHand(int count, int minPower);

    /**
     * Both players each select 1 Forward they control, which then breaks or is put into the Break
     * Zone. P1 picks via dialog; P2 (AI) picks automatically (lowest-cost Forward).
     * Skips a side that has no eligible Forwards.
     *
     * <p>The threshold narrows the pool each side picks from, and each side's pool is judged on its
     * own: 28-077R Wicked Thunder's "1 Forward of cost 3 or more" costs a player nothing when every
     * Forward they control is cheaper than that, even while the other player loses one.
     *
     * @param costVal CP threshold on what may be selected; {@code -1} = no threshold
     * @param costCmp {@code "less"} or {@code "more"} — both inclusive of {@code costVal};
     *                ignored when {@code costVal} is {@code -1}
     * @param asBreak {@code true} for "Break them." (Wicked Thunder), which "cannot be broken"
     *                stops; {@code false} for "put it into the Break Zone" (3-123R Famfrit), which it
     *                does not
     */
    void eachPlayerSelectForwardAndBreak(int costVal, String costCmp, boolean asBreak);

    /**
     * The controller selects 1 Forward they control and puts it into the Break Zone.
     * P1 picks via dialog; P2 (AI) picks automatically (lowest-cost Forward).
     * No-ops if the controller has no Forwards.
     */
    void selectControlledForwardAndBreak();

    /**
     * Prompts the ability user to select 1 controlled card of the specified type(s)
     * and put it into the Break Zone. AI picks the lowest-cost Forward, then Backup, then Monster.
     */
    void selectControlledTypeAndBreak(boolean inclForwards, boolean inclBackups, boolean inclMonsters);

    /**
     * The same selection as {@link #selectControlledTypeAndBreak}, but the card is <em>broken</em>
     * rather than forced into the Break Zone — so a "cannot be broken" protection stops it.
     *
     * <p>Which of the two a card wants is decided by the verb it prints, and the distinction is
     * not cosmetic. "Put it into the Break Zone" (10-004H Caius and its siblings) is not a break
     * and no break protection answers it; "Break it" (13-111C Delita) is one and every such
     * protection does. Kept as a separate method rather than a flag on the existing one so no
     * caller silently changes meaning.
     */
    void selectControlledTypeAndBreakRespectingProtection(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters);

    /**
     * 14-098R Ultimecia: the ability user puts one of their own Forwards into the Break Zone, then
     * chooses a Forward anywhere on the field costing exactly what the one they gave up cost, and
     * gains control of it permanently.
     *
     * <p>One primitive rather than a break followed by a choose, because the price the second half
     * asks for is only known once the first half has been answered — the cost belongs to the card
     * the player picked, not to Ultimecia. Nothing happens at all when the user controls no
     * Forward: the whole ability hangs off "When you do so".
     */
    void selectOwnForwardToBzThenGainControlOfSameCost();

    /**
     * Each player selects up to {@code count} Forwards and/or Monsters they control, "select as many
     * as possible", and puts them into the Break Zone — 9-113H Famfrit. "Up to" only caps the
     * number: each player gives up {@code min(count, what they control)}. A player with no more
     * than that has no choice to make and is not asked; the rest pick exactly that many. The AI
     * picks its lowest-cost eligible targets.
     */
    void eachPlayerSelectUpToNAndBreak(int count, boolean inclForwards, boolean inclMonsters);

    /**
     * The opponent selects up to {@code count} Forwards they control to keep; every other Forward
     * they control is put into the Break Zone — Cloud of Darkness 25-092C.
     *
     * <p>The choice belongs to the opponent, not to the ability's controller: what they pick is
     * what survives, so the two readings are opposites and only theirs is the card's. Nothing at
     * all is a legal answer — "up to" — and it costs them their whole row.
     *
     * <p>The ability's controller's own Forwards are untouched.
     */
    void opponentSelectsUpToNForwardsBreakRest(int count);

    /**
     * Each player selects {@code count} Forwards they control to keep; every other Forward on the
     * board — both sides — is put into the Break Zone. Cloud of Darkness 1-158H and 18-091R.
     *
     * <p>The two-sided sibling of {@link #opponentSelectsUpToNForwardsBreakRest}, and it costs the
     * ability's controller their own row too: they keep {@code count} Forwards like anybody else.
     *
     * <p>Both seats are asked before anything is broken, so each chooses against the board the
     * effect found rather than one the other side's losses have already shifted. A seat with no
     * Forwards is skipped rather than asked, which both clients derive from a board they already
     * agree on.
     */
    void eachPlayerSelectForwardsBreakRest(int count);

    /**
     * Both players dull and Freeze up to {@code count} active Characters of their own, each
     * choosing their own — Cloud of Darkness 10-028L.
     *
     * <p>Neither player chooses how many: "(select as many as possible)" makes it min({@code
     * count}, whatever they have active). The pool is the active cards alone, so nothing already
     * dull is taken a second time.
     */
    void eachPlayerSelectUpToNActiveAndDullFreeze(int count, boolean inclForwards,
            boolean inclBackups, boolean inclMonsters);

    /**
     * Each player selects {@code count} card(s) from their own Break Zone and adds them to their hand.
     * P1 picks via dialog; P2 (AI) picks automatically (highest-cost first). Each player is limited
     * by the size of their own Break Zone, so one side retrieving nothing does not stop the other.
     *
     * @param fwds include Forwards as eligible cards
     * @param bkps include Backups as eligible cards
     * @param mons include Monsters as eligible cards
     * @param smns include Summons as eligible cards — only "1 card" wording is that unrestricted
     */
    void eachPlayerSalvageFromBreakZone(int count, boolean fwds, boolean bkps, boolean mons, boolean smns);

    /**
     * The ability user selects {@code count} Character(s) from their own Break Zone and adds them to their hand.
     * P1 picks via dialog; P2 (AI) picks automatically (highest-cost first).
     *
     * @param fwds include Forwards as eligible targets
     * @param bkps include Backups as eligible targets
     * @param mons include Monsters as eligible targets
     */
    void salvageCharacterFromOwnBreakZone(int count, boolean fwds, boolean bkps, boolean mons);

    /**
     * {@link #salvageCharacterFromOwnBreakZone(int, boolean, boolean, boolean)} among the cards named
     * {@code cardName} (5-076C Botanist), or of any name when it is {@code null}.
     */
    void salvageCharacterFromOwnBreakZone(int count, boolean fwds, boolean bkps, boolean mons, String cardName);

    /** Whether the ability user's Break Zone holds a Character named {@code cardName}. Advisory. */
    boolean ownBreakZoneHoldsCharacterNamed(String cardName);

    /**
     * Ceodore: chooses 1 card with the Warp trait ({@link CardData#hasWarp()}) — of any type — from
     * the controller's own Break Zone and adds it to their hand. P1 picks via dialog; P2 (AI) picks
     * the highest-cost eligible card. No-op if the Break Zone holds no Warp card.
     */
    void chooseWarpCardFromBreakZoneToHand();

    /** Grants the ability user {@code count} Crystals. */
    void gainCrystal(int count);

    /** Returns the number of Crystal tokens (《C》) currently held by the ability user. */
    int crystalCount();

    /** Returns the number of distinct element types used in the CP payment for the most recently cast card. */
    int castPaymentDistinctElements();

    /**
     * Like {@link #castPaymentDistinctElements()}, but answers for {@code card} specifically:
     * {@code 0} unless the payment on record is the one that put <em>that</em> card into play.
     *
     * <p>The seat-wide counter is a running record of the last payment made, and nothing clears it
     * when a card reaches the field some other way. A gate asking what its own arrival cost — Livia
     * 9-099R's "if the cost to play Livia didn't include CP of 3 or more different Elements" — would
     * otherwise read the previous cast's payment and let a Livia played out of the Break Zone by an
     * effect keep a board slot she was never paid for.
     *
     * @param card the card whose own arrival payment is being asked about; identity, so two copies
     *             answer separately
     */
    int castPaymentDistinctElementsFor(CardData card);

    /**
     * How many cards were discarded from hand for CP to pay for {@code card}'s own arrival —
     * 26-073C Dyne's "Deal it 4000 damage for each card you discarded to cast Dyne".
     *
     * <p>Cards, not CP: a discard produces 2 CP, and the text counts the cards.
     *
     * <p>Owner-checked by identity for the same reason
     * {@link #castPaymentDistinctElementsFor(CardData)} is — the seat-wide record is the last
     * payment made and nothing clears it when a card arrives some other way, so a Dyne put onto
     * the field by an effect would otherwise bill the opponent for discards that paid for a
     * different card entirely. Returns {@code 0} for a card that was not the one paid for.
     */
    int cardsDiscardedToCast(CardData card);

    /**
     * What the cards discarded from hand to pay for {@code card} cost, added up — 16-107R Ezel's
     * "1 Forward of the same cost as the total cost of discarded cards to cast Ezel".
     *
     * <p>A different question from {@link #cardsDiscardedToCast}, not a scaling of it: a discard
     * produces 2 CP whatever the card cost, so two discards can total anything from 2 to 20. The
     * two move independently and are recorded separately.
     *
     * <p>Owner-checked by identity for the same reason that one is, and {@code 0} both for a card
     * that was not the one paid for and for one paid for without discarding at all.
     */
    int totalCostOfCardsDiscardedToCast(CardData card);

    /**
     * Whether {@code card}'s own arrival was paid for entirely with CP of {@code element} — the
     * "only paid with [Element] CP" gate (7-029H Kefka, 7-046R Vata and their siblings).
     *
     * <p>Stricter than {@link #wasElementCpPaid(String)}, which asks only whether that Element
     * appeared among the CP spent: this requires it to have been the <em>sole</em> Element.
     * Owner-checked by identity for the same reason
     * {@link #castPaymentDistinctElementsFor(CardData)} is — a card that reached the field without
     * being paid for must not inherit the previous cast's payment and pass a gate it never met.
     *
     * @param card    the card whose own arrival payment is being asked about
     * @param element the Element the whole payment must have been made in
     */
    boolean castPaymentWasOnlyElement(CardData card, String element);

    /**
     * Whether {@code card}'s own arrival was paid for entirely with CP produced by Backups, and —
     * when {@code category} is non-null — by Backups all carrying that Category. 7-092C Thancred's
     * "if the CP paid to play Thancred was only produced by Category XIV Backups".
     *
     * <p>False when nothing was spent on Backups at all, and false for a card that reached the
     * field some way other than being paid for: owner-checked by identity, like the rest of the
     * cast-payment family.
     *
     * @param card     the card whose own arrival payment is being asked about
     * @param category Category every paying Backup must carry, or {@code null} for any Backup
     */
    boolean castCpOnlyFromBackups(CardData card, String category);

    /** Returns the number of Crystal tokens (《C》) currently held by the opponent. */
    int opponentCrystalCount();

    /**
     * Until end of turn, damage dealt by {@code source} to Forwards is doubled.
     * Stacks multiplicatively: a second call for the same source yields ×4 damage.
     */
    void doubleOutgoingDamage(CardData source);

    /**
     * Until end of turn, damage received by any Forward the opponent controls is doubled.
     * Stacks multiplicatively with itself.
     */
    void doubleOpponentForwardIncomingDamage();

    /**
     * Until end of turn, any Forward that receives damage takes {@code amount} additional damage.
     * Applies globally to all Forwards on the field regardless of controller.
     * Stacks additively with itself.
     */
    void increaseAllForwardIncomingDamage(int amount);

    /** Sets the target back to Active state and refreshes its slot. */
    void activateTarget(ForwardTarget t);

    /** Dulls the target and refreshes its slot. */
    void dullTarget(ForwardTarget t);

    /**
     * Toggles the target between Active and Dull. If the target is currently dull it is
     * activated; if active it is dulled. Used by "Dull it or activate it." effects where the
     * action depends on the chosen card's current state.
     */
    void toggleTargetDullActivate(ForwardTarget t);

    /** Freezes the target (skips activation next Active Phase) and refreshes its slot. */
    void freezeTarget(ForwardTarget t);

    /**
     * Prompts the active player to choose between dulling or freezing the target.
     * (The choices are independent — picking Freeze on an active target stacks with
     * any later Dull effect, enabling combined dull+freeze outcomes.)
     * The AI picks whichever option actually changes the target's state.
     */
    void dullOrFreezeTarget(ForwardTarget t);

    /** Dulls and freezes the target. */
    void dullAndFreezeTarget(ForwardTarget t);

    /** Breaks the target (sends to the owning player's Break Zone). */
    void breakTarget(ForwardTarget t);

    /**
     * "[You may] put {@code count} [{@code type}] you control into the Break Zone. If you do so,
     * {@code whenDoSo}." — Ardyn 20-001R.
     *
     * <p>A price paid in the player's own board, with everything the ability does hanging off it.
     * Nothing happens at all unless the full count is available: a partial payment buys nothing,
     * so a board with too few cards declines rather than spending what it has for no effect.
     *
     * <p><b>Does not ask whether to pay.</b> The "you may" on the printed card is the auto-ability's
     * {@link AutoAbility#youMay()} flag, and the trigger has already put that question to the
     * controller before the effect resolves. Asking again here would make one printed "may" into
     * two prompts. What is still the player's to decide is <em>which</em> cards go, and that is
     * what this asks.
     */
    void putOwnTypeToBzThenDoSo(int count, String type,
            java.util.function.Consumer<GameContext> whenDoSo);

    /**
     * "You may put 1 &lt;filter&gt; you control into the Break Zone | return 1 &lt;filter&gt; you
     * control to its owner's hand. If you do so, {@code whenDoSo}." printed inside a choose followup
     * — 7-020C Lulu, 4-087R Delita, 2-051L Vaan.
     *
     * <p>The sibling of {@link #putOwnTypeToBzThenDoSo} for a price its type filter cannot say:
     * {@code eligible} is tested against each of the controller's own field cards, and is built at
     * resolution, so Delita's "of the same cost" can read the Forward just chosen. The card is
     * <em>selected</em>, not chosen, so nothing that watches choices sees it.
     *
     * <p><b>Asks whether to pay:</b> the "you may" sits inside the effect, after the choice, not on
     * the trigger. P1 answers by picking a card or none; the AI pays with its cheapest eligible
     * card. Nothing eligible, or declined, and {@code whenDoSo} does not run.
     */
    void mayPayWithOwnFieldCardThenDoSo(java.util.function.Predicate<CardData> eligible,
            boolean returnToHand, String what, Runnable whenDoSo);

    /**
     * "Put any number of [Characters] you control into the Break Zone" and answers how many
     * actually went — Bhunivelze 24-033L, where that count is the ability's whole scaling term:
     * the opponent then loses that many Forwards and discards that many cards.
     *
     * <p>The counted sibling of {@link #putOwnTypeToBzThenDoSo}, which pays a fixed price and
     * tells the effect nothing. Here the price <em>is</em> the argument to everything downstream,
     * so a short payment is not a failed purchase the way it is there: every count from zero
     * upwards is a legal choice, and zero is how a player who has already accepted the trigger's
     * "you may" still ends up doing nothing.
     *
     * <p>Puts into the Break Zone rather than breaking, which is what the printed wording asks
     * for — a put is not a break, so "cannot be broken" does not stop one and no "when this is
     * broken" ability triggers off it.
     *
     * @param what names the sacrifice in the picker's title and the log, e.g.
     *             {@code "Forwards and/or Monsters"}
     * @return how many Characters were actually put into the Break Zone
     */
    int putAnyNumberOfOwnCharactersToBz(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, String what);

    /** Removes the target from the game permanently (not to the Break Zone). */
    void removeTargetFromGame(ForwardTarget t);

    /** Removes the top {@code count} cards of the active player's deck from the game. */
    /**
     * @param source the card whose ability is removing them, recorded so a later ability on that
     *               same card can retrieve them via {@link #addCardsRemovedBySourceToHand}; may be
     *               {@code null} when nothing refers back to them
     * @return the cards removed, top first; fewer than {@code count} when the deck ran out. Read by
     *         "If it's a Forward, …" (1-131R Cait Sith).
     */
    List<CardData> removeTopCardsOfDeckFromGame(int count, CardData source);

    /**
     * The opposing mirror of {@link #removeTopCardsOfDeckFromGame}: removes the top {@code count}
     * cards of the opponent's deck from the game — "Your opponent removes the top card of their
     * deck from the game." (30-011R Blank), "… the top 3 cards …" (30-103L Ultima Weapon). The
     * opponent owns them, so they go to the opponent's removed-from-game zone, and nothing is made
     * castable; that is {@link #opponentRfpTopDeckMakeCastable}.
     *
     * @return the cards removed, top first; fewer than {@code count} when the deck ran out
     */
    List<CardData> opponentRemovesTopCardsOfDeckFromGame(int count);

    /** The number of cards in the acting player's deck — "until there are only 3 cards left in the deck" (24-014H Bahamut). */
    int ownDeckSize();

    /**
     * As above, and then registers each removed card as castable by the ability user out of the
     * removed-from-game zone until the end of the turn — "Remove the top 2 cards of your deck from
     * the game. You can cast them at any time you could normally cast them this turn." (29-008L
     * Zidane, 18-030H Physalis; 25-034L Lenne and 17-040C Mog (XIII-2) with one card).
     *
     * <p>The permission is the point of the removal, and without it these four cards spent deck
     * cards for nothing. The cards stay where they are until cast, exactly as with every other
     * {@link PlayableEntry} registration.
     *
     * @param costReduction CP subtracted from each card's printed cost; {@code 0} for the three
     *                      printings that name no discount
     * @param floorAtOne    Mog's "(it cannot become 0)" — the discount is trimmed per card so the
     *                      cost stops at 1 rather than reaching 0. Applied at registration, where
     *                      the card and so its printed cost are already known, which is why
     *                      {@link PlayableEntry} needs no floor of its own
     */
    void removeTopCardsOfDeckFromGameCastableThisTurn(int count, CardData source,
            int costReduction, boolean floorAtOne);

    /**
     * {@link #removeTopCardsOfDeckFromGameCastableThisTurn(int, CardData, int, boolean)}, the cast
     * permission given only to a card of {@code category} — 30-031C Mog (XIII-2)'s "If it is a
     * Category XIII card, you can cast it …". Every card is removed either way.
     */
    void removeTopCardsOfDeckFromGameCastableThisTurn(int count, CardData source,
            int costReduction, boolean floorAtOne, String category);

    /**
     * Moves up to {@code count} of the cards {@code source} removed from the game into the ability
     * user's hand — "cards removed by the previous effect" (Libroarian 8-084R). P1 picks which when
     * there is a choice; the AI takes the costliest.
     *
     * @return how many of {@code source}'s removed cards are still out of the game afterwards
     */
    int addCardsRemovedBySourceToHand(CardData source, int count);

    /** How many cards {@code source} has removed from the game and not yet retrieved. */
    int cardsRemovedBySourceCount(CardData source);

    /**
     * {@link #cardsRemovedBySourceCount} narrowed to Characters — Forwards, Backups and Monsters,
     * which is what the word means; a Summon in a Break Zone is a card and not a Character.
     *
     * <p>Read as a before-and-after around a removal, which is the only way to ask "how many
     * Characters did <em>this</em> effect remove": the tally behind both counts is cumulative over
     * the source's whole game, since wordings like "cards removed by Anima's ability" call them
     * back long afterwards. Irvine 21-081L is the card that asks — "If 2 Characters are removed
     * from the game by this effect".
     *
     * <p>What was <em>credited</em> rather than what was chosen, which is the point of asking the
     * engine instead of counting the selection: a Break Zone shield (Lenna 18-100L, Ultimecia
     * 22-073L, Terra 23-011L) can refuse a removal, and a payoff counting the cards it picked
     * rather than the cards that went would pay out on a removal that never happened.
     */
    int charactersRemovedBySourceCount(CardData source);

    /**
     * Puts every card {@code source} still has removed from the game into its owner's Break Zone —
     * "put the rest of the cards into the Break Zone" (Cloud of Darkness 10-140S).
     */
    void putCardsRemovedBySourceIntoBreakZone(CardData source);

    /**
     * Removes the top card of the active player's deck from the game and returns its CP cost.
     * Returns 0 if the deck is empty.
     */
    int removeTopCardOfDeckFromGameAndGetCost();

    /**
     * Removes the top card of the active player's deck from the game and returns whether it is a
     * Forward. Returns {@code false} if the deck is empty (nothing removed).
     */
    boolean removeTopCardOfDeckFromGameIsForward();

    /**
     * Reveals the top {@code n} cards of the active player's deck, adds them all to hand,
     * and returns the total CP cost of the revealed cards. Returns 0 if the deck is empty.
     */
    int revealTopNAndAddAllToHandGetTotalCP(int n);

    /**
     * Reveals the top {@code n} cards of the active player's deck, counts how many have the
     * given {@code job}, then places all revealed cards at the bottom of the deck.
     * Returns the count of cards that matched the job.
     */
    int revealTopNCountJobPlaceAllAtBottom(int n, String job);

    /**
     * Reveals the top {@code n} cards of the active player's deck, counts how many <em>different</em>
     * Elements appear across them, then places all of them at the bottom of the deck. Returns that
     * count — G'raha Tia 27-044L, whose three payoffs are tiers of it.
     *
     * <p>The Element twin of {@link #revealTopNCountJobPlaceAllAtBottom}, and it counts the way the
     * rest of the engine does: a Multi-Element card contributes each of its Elements, as in
     * {@link #p1BreakZoneDistinctElementCount()}.
     *
     * <p>"In any order" is the printed wording for the return, and like its Job sibling this
     * shuffles rather than asking. The cards go under a deck that will not be drawn to the bottom
     * in any reachable game, so the order is a decision with no consequence to weigh — and putting
     * a five-card ordering prompt in front of the player for one would be worse than answering it.
     */
    int revealTopNCountDistinctElementsPlaceAllAtBottom(int n);

    /** Shuffles the active player's deck. */
    void shuffleDeck();

    /**
     * Plays the target (chosen from a Break Zone) onto the field without
     * paying costs.  Forwards go to the forward zone, Backups to a backup
     * slot, Monsters to the monster zone.
     *
     * @return where the card landed, so a follow-on effect can act on it ("play them onto the
     *         field. They gain Haste until the end of the turn."), or {@code null} if it could
     *         not be played. Callers that only need the move may ignore it.
     */
    ForwardTarget playTargetOntoField(ForwardTarget t);

    /**
     * Like {@link #playTargetOntoField} but the card arrives with its enters-the-field
     * auto-ability suppressed — "Play it onto the field. Its auto-ability will not trigger."
     * (22-058H Qator Bashtar).
     *
     * <p>Its own method rather than a flag on the caller's side because the suppression has to be
     * armed between the card leaving the Break Zone and it being placed: placement fires the
     * trigger synchronously, so there is no moment afterwards in which to hold it back.
     *
     * @return where the card landed, or {@code null} if it could not be played
     */
    ForwardTarget playTargetOntoFieldNoAutoAbility(ForwardTarget t);

    /**
     * Plays a Break Zone card onto the <em>resolving player's</em> field, whichever Break Zone it
     * came from — "Choose 1 Monster in your opponent's Break Zone. Play it onto your field."
     * (19-127L Relm; 22-048H Nanaa Mihgo for a Forward of cost 2 or less).
     *
     * <p>The distinction from {@link #playTargetOntoField} is the side it lands on. That one puts
     * the card back on the field belonging to the Break Zone it came out of, which is right for
     * salvaging your own and exactly wrong here: it would hand the opponent their Monster back.
     *
     * <p>Ownership is deliberately left alone. Control is which row the card sits in, and the
     * owner is what decides whose Break Zone it goes to when it later leaves the field — so a
     * Monster taken this way is yours to use and theirs to get back once it breaks, which is what
     * the rules say and what the identity map already models.
     */
    ForwardTarget playTargetOntoOwnField(ForwardTarget t);

    /**
     * Asks for two distinct Forwards of {@code element} in the ability user's own Break Zone, the
     * first costing at most {@code maxCost1} and the second at most {@code maxCost2}. Returns both
     * targets in choice order, or an empty list if either choice could not be made.
     *
     * <p>Its own method because the two picks must be distinct <em>cards</em>. A Break Zone
     * routinely holds several copies of a name, and the general selection can only exclude by
     * name — which would wrongly bar the first pick's twin from the second choice.
     */
    List<ForwardTarget> selectTwoOwnBreakZoneForwards(String element, int maxCost1, int maxCost2);

    /**
     * Bars the exact cards at {@code excluded} from the next field selection this context makes,
     * until {@link #clearSelectionExclusions()} lifts it.
     *
     * <p>How the picks of one effect are kept to different cards, and what "other" means in "choose
     * up to 2 Backups and up to 2 <em>other</em> Backups" (Melvien 18-115L): a different card, not a
     * different name. The general selection can only
     * exclude by name, which both under- and over-excludes here — it lets the second pick take the
     * first group's other member, and it bars a copy that was never chosen. This is the same
     * slot-identity exclusion the tiered-damage selection makes its successive prompts with.
     *
     * <p>Identity is by slot, so it is only sound while nothing leaves the field between the two
     * selections. Every caller chooses both groups before either group is acted on.
     *
     * <p>Always lift it in a {@code finally}: a dialog the player dismisses must not leave the
     * exclusion set for the next selection this context makes.
     */
    void setSelectionExclusions(List<ForwardTarget> excluded);

    /** Lifts whatever {@link #setSelectionExclusions} last set. */
    void clearSelectionExclusions();

    /**
     * Leaves {@code card} — by identity — out of every Break Zone choice this context makes until
     * lifted with {@code null}. 9-056H The Magus Sisters' "remove 1 Card Name The Magus Sisters in
     * your Break Zone" must take another copy than the one just put there (her FAQ).
     */
    void excludeFromBreakZoneChoices(CardData card);


    /**
     * Like {@link #playTargetOntoField} but the card enters the field in a dulled state — "Choose
     * 1 … in your Break Zone. Play it onto the field dull." (Fenrir 12-068H, Phoenix 26-017R,
     * Tama 4-086H, Lenna 21-119H, Alphinaud 23-098C). Only meaningful for Forwards; Backups and
     * Monsters enter normally, in their own zones.
     *
     * @return where the card landed, or {@code null} when the play did not happen
     */
    ForwardTarget playTargetOntoFieldDull(ForwardTarget t);

    /**
     * Plays the card whose departure fired the "put into the Break Zone" trigger now resolving back
     * onto the resolving player's field, dull — Lunafreya 8-132L's "play the Forward placed in the
     * Break Zone onto the field dull".
     *
     * <p>The card is named by the event rather than chosen, which is why it takes no target: "the
     * Forward placed in the Break Zone" is the one this very trigger watched arrive there. Does
     * nothing when it has since left that Break Zone, or when no such trigger is resolving.
     */
    void playTriggeringBrokenCardOntoFieldDull();

    /**
     * The active twin of {@link #playTriggeringBrokenCardOntoFieldDull} — Bartz 15-055H's "When a
     * Job Warrior of Light you control is put from the field into the Break Zone, you may pay
     * 《C》《C》《C》. When you do so, play it onto the field." Found the same way, by identity in
     * the resolving player's Break Zone, and does nothing when it has left.
     */
    void playTriggeringBrokenCardOntoField();

    /**
     * "Play 1 face down Card Name &lt;name&gt; from your LB deck onto the field dull" — 23-118H
     * Ardyn, the corpus's one ability that reaches into its own LB deck for a card rather than
     * casting one. Returns whether a card was played.
     *
     * <p>Face down is this engine's "not spent": an LB deck index is face up once it has been cast
     * or spent paying for a cast, and that set is what the LIMIT counter and the LB viewer read.
     * Playing a card from there marks its index spent the same way a cast does — the card is on the
     * field, not in the deck, and {@code FieldGrantCalculator} already discounts an LB card standing
     * on the field from the face-up tally.
     *
     * <p>Nothing is paid. The ability says "play", not "cast", so no CP is spent and no LB cards
     * are turned face up as payment — the turn-up that follows it is a separate sentence and a
     * separate primitive, {@link #turnOneFaceDownLbCardFaceUp()}.
     *
     * <p>Which copy is played is not a decision: every face-down card the name matches is the same
     * printing, so the lowest matching index is taken. That keeps two clients in step without a
     * question crossing between them.
     */
    boolean playFaceDownLbCardOntoFieldDull(String cardName);

    /**
     * "Turn 1 face down card in your LB deck face up" — the second half of 23-118H Ardyn, and the
     * price of the first. Returns whether a card was turned.
     *
     * <p>The player chooses which, because they know their own LB deck and turning a card face up
     * is what makes it unplayable — so it is a real decision and crosses the wire as
     * {@link shufflingway.net.ChoiceKind#LB_DECK_CARD}.
     *
     * <p>Returns {@code false} rather than blocking when the deck holds no face-down card. Ardyn's
     * two sentences are joined by "If you do so", which gates the turn-up on the play and not the
     * other way about: the official FAQ confirms the play happens even with nothing left to turn
     * up. A caller must not read this answer as permission for the first half.
     */
    boolean turnOneFaceDownLbCardFaceUp();

    /**
     * Adds the card whose departure fired the "put into the Break Zone" trigger now resolving to the
     * resolving player's hand — Gogo 24-022H's "add it to your hand".
     *
     * <p>The salvage sibling of {@link #playTriggeringBrokenCardOntoFieldDull}, and it takes no
     * target for the same reason: "it" is the card this very trigger watched arrive. Does nothing
     * when it has since left that Break Zone, or when no such trigger is resolving.
     */
    void addTriggeringBrokenCardToHand();

    /**
     * Searches the resolving player's deck for a card sharing the name of the card whose departure
     * fired the "put into the Break Zone" trigger now resolving, and sends it to
     * {@code destination} -- Mira 4-137L's "search for a Monster with the same name and add it to
     * your hand".
     *
     * <p>The third of the trigger-card family, and it takes no target for the reason the other two
     * do not: the name is supplied by the event, not by the text and not by a choice. What it
     * copies off that card is only the name -- the type filter is the one the sentence prints, so
     * "a Monster with the same name" still fetches a Monster.
     *
     * <p>Does nothing when no such trigger is resolving. Unlike its siblings it does not care
     * whether the card is still in the Break Zone: the search reads a name, and the card that
     * supplied it has already done its part by the time this runs.
     */
    void searchDeckMatchingTriggeringBrokenCardName(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons, String destination, int count);

    /**
     * Searches the resolving player's deck for a {@code categoryFilter} card of the same <em>card
     * type</em> as the card whose departure fired the "put into the Break Zone" trigger now
     * resolving, and sends it to {@code destination} — Mira 11-122H's "search for 1 Category FFCC
     * Character of the same card type and add it to your hand".
     *
     * <p>The fourth of the trigger-card family, and the sibling of
     * {@link #searchDeckMatchingTriggeringBrokenCardName}: what is copied off the broken card is
     * the type rather than the name, and the category is the one the sentence prints. So a Backup
     * leaving fetches a Backup of that Category, and a Forward leaving fetches a Forward.
     *
     * <p>Like that sibling it does not check whether the card is still in the Break Zone — the
     * search reads a card type, and the card that supplied it has already done its part.
     *
     * <p>Does nothing when no such trigger is resolving, or when the broken card is a Summon: the
     * printings that use this wording watch Characters, and "the same card type" as a Summon names
     * a pool the sentence's own "Character" excludes.
     */
    void searchDeckMatchingTriggeringBrokenCardType(String categoryFilter, String destination,
            int count);


    /**
     * Moves the target (chosen from either Break Zone) to the resolving player's hand — P1's on a
     * {@link #isP1()} context, P2's otherwise — regardless of which Break Zone it came from.
     */
    void addTargetToHand(ForwardTarget t);

    /**
     * Adds {@code amount} power and optionally grants {@code traits} to the target
     * until the end of the turn.
     */
    void boostTarget(ForwardTarget t, int amount, EnumSet<CardData.Trait> traits);

    /**
     * Removes the specified {@code traits} from the target Forward until end of turn.
     * Traits the Forward does not currently have are silently ignored.
     */
    void removeTraitsUntilEotFromTarget(ForwardTarget t, EnumSet<CardData.Trait> traits);

    /**
     * Returns {@code true} if the target Forward currently has the given trait
     * (accounting for temporary grants and removals).
     */
    boolean effectiveTargetHasTrait(ForwardTarget t, CardData.Trait trait);

    /**
     * Finds {@code source} on P1's forward zone and adds {@code amount} power and
     * optionally grants {@code traits} to it until the end of the turn.
     * No-op if the source card is not found on the field.
     */
    void boostSourceForward(CardData source, int amount, EnumSet<CardData.Trait> traits);

    /**
     * Adds {@code amount} power and grants {@code traits} to {@code source} for as long as it
     * stays on the field — the "(This effect does not end at the end of the turn.)" wording, as
     * printed on 8-147S Fordola.  The outlasts-the-turn counterpart of
     * {@link #boostSourceForward(CardData, EnumSet)}'s end-of-turn boost.
     *
     * <p>Like the end-of-turn version this is a no-op when the source is not on the field, and it
     * respects the same opponent-side power-boost suppression.  The grant is dropped when the card
     * leaves the field, alongside the other permanent grants.
     */
    void boostSourceForwardPermanently(CardData source, int amount, EnumSet<CardData.Trait> traits);

    /**
     * Replaces the source card's base power with {@code power} until the end of the turn and
     * grants it {@code traits} for the same duration — the self-targeted form of
     * {@link #setTargetBasePower}.  Pass an empty set for wordings with no keyword clause
     * (e.g. Mime 4-141C).  No-op if the source card is not found on the field.
     */
    void setSourceForwardBasePower(CardData source, int power, EnumSet<CardData.Trait> traits);

    /**
     * The outlasts-the-turn counterpart of {@link #setSourceForwardBasePower}, for the
     * "[Self] gains [traits] and [Self]'s power becomes N." wording that states no duration
     * (Hyoh 16-097H, Ramza 16-017R) or spells the permanence out in a trailing parenthetical
     * (Roche 29-076H, Young Excenmille 23-100L).
     *
     * <p>Both halves persist: the base power is not withdrawn by the end phase, and the traits go
     * to the permanent trait store rather than the per-turn one. Like every permanent grant it is
     * dropped when the card leaves the field.
     */
    void setSourceForwardBasePowerPermanently(CardData source, int power, EnumSet<CardData.Trait> traits);

    /**
     * The outlasts-the-turn counterpart of {@link #grantSelfFieldAbilityUntilEndOfTurn}. The text
     * is stored verbatim for the same reason, and read back through the same effective-abilities
     * view, so a permanently granted field ability behaves exactly like a printed one.
     */
    void grantSelfFieldAbilityPermanently(CardData source, String abilityText);

    /**
     * Shields {@code source} from being chosen by the opponent's Summons and/or abilities for as
     * long as it stays on the field — the outlasts-the-turn form of
     * {@link #shieldNamedCardCannotBeChosen} (Young Excenmille 23-100L).
     */
    void shieldSelfCannotBeChosenPermanently(CardData source, boolean bySummons, boolean byAbilities);

    /**
     * The cost-capped form of {@link #shieldSelfCannotBeChosenPermanently}: "[Self] cannot be chosen
     * by your opponent's abilities of Characters of cost {@code maxCost} or less", for as long as
     * {@code source} stays on the field — Adel (VIII) 27-074H. A Summon, or a dearer Character's
     * ability, can still choose it.
     */
    void shieldSelfCannotBeChosenByCheapCharacterAbilitiesPermanently(CardData source, int maxCost);

    /**
     * Puts {@code source} under a standing "must attack once per turn if possible" compulsion
     * (Roche 29-076H). It re-arms every turn and is satisfied once that card has attacked, so
     * unlike the one-turn must-attack instruction it is held by instance rather than slot.
     */
    void grantSelfMustAttackOncePerTurnPermanently(CardData source);

    /**
     * Finds {@code source} on the field and doubles its power (and optionally grants
     * {@code traits}) until end of turn by boosting it by its current effective power.
     */
    void doubleSourceForwardPower(CardData source, java.util.EnumSet<CardData.Trait> traits);

    /**
     * Replaces the target's base power with {@code power} until the end of the turn — the
     * "its power becomes N" wording (Barbariccia, Diablos, Matoya, Yagudo, …).  This substitutes
     * the card's printed power rather than its effective power, so temporary boosts and
     * reductions — whether already applied or applied later this turn — stack on top of it.
     * No-op unless {@code t} names a card in a Forward zone.
     */
    void setTargetBasePower(ForwardTarget t, int power);

    /** Places {@code count} counters named {@code counterName} on {@code card}. */
    void placeCounters(CardData card, String counterName, int count);

    /** Returns the number of counters named {@code counterName} currently on {@code card}. */
    int getCounters(CardData card, String counterName);

    /**
     * {@link #getCounters} for a card that may already have left the field: the live pile while it
     * stands on the field, and what it carried as it left once it does not.
     *
     * <p>Counters are a property of a card's stay on the field and are swept the moment it leaves,
     * which is before any "when this is put into the Break Zone" ability resolves. An ability that
     * triggers on the departure and then asks about the departed card is asking about it as it
     * stood on the field — the rules' last known information — so it has to ask this rather than
     * {@link #getCounters}, which by then truthfully answers zero.
     *
     * <p>Kain 13-073H is the corpus's one printing that needs it: "When Kain is put from the field
     * into the Break Zone, if a Brainwashing Counter is placed on Kain, play Kain from your Break
     * Zone onto your opponent's field." Every other counter question in the corpus is asked of a
     * card still standing, and those keep reading {@link #getCounters}.
     */
    int lastKnownCounters(CardData card, String counterName);

    /** Removes up to {@code count} counters named {@code counterName} from {@code card} (no-op if fewer are present). */
    void removeCounters(CardData card, String counterName, int count);

    /**
     * Grants the Forward at {@code target} the single action ability parsed from {@code abilityText}
     * (e.g. "《Dull》: Choose 1 Forward. Deal it 4000 damage.") until the end of the turn. The grant is
     * keyed by the Forward's card identity and cleared with the rest of the end-of-turn state.
     */
    void grantEotActionAbility(ForwardTarget target, String abilityText);

    /**
     * Selects and removes one counter from the character at {@code t}.
     * If the card has no counters the effect fizzles.
     * If it has exactly one counter type the counter is removed silently.
     * If it has multiple counter types the active player is prompted to choose one.
     */
    void removeOneCounterFromTarget(ForwardTarget t);

    /**
     * Places one more Counter of a type already on the character at {@code t} — Gestahlian Empire
     * Cid 11-026H, "Select 1 Counter placed on it, and place 1 additional Counter of the same type
     * as the selected Counter on that Monster."
     *
     * <p>The mirror of {@link #removeOneCounterFromTarget} and it fizzles the same way: a card with
     * no counters has no type to copy. One type is copied silently, several put the choice to the
     * active player.
     */
    void duplicateOneCounterOnTarget(ForwardTarget t);

    /**
     * Doubles every Counter on the character at {@code t} that shares a type the active player
     * selects — Naja Salaheem 14-050R, "Select 1 Counter placed on it. Double all Counters of the
     * same type as the selected Counter on that Character."
     *
     * <p>Reads the same way {@link #duplicateOneCounterOnTarget} does and fizzles the same way: a
     * card with no counters has no type to select. One type is chosen silently, several put the
     * choice to the active player. "All Counters of the same type" is the whole pile of that one
     * type, so a card carrying three of them ends with six, not four.
     */
    void doubleOneCounterTypeOnTarget(ForwardTarget t);


    /**
     * General "look at the top N cards" effect.  The {@link LookConfig} specifies how
     * many cards to look at and what the player may do with them afterward.
     *
     * <p>The card this puts into hand, if any, is remembered for
     * {@link #triggerExBurstOfCardAddedToHand}.
     */
    void lookAtTopDeck(LookConfig config);

    /**
     * The card the last {@link #lookAtTopDeck} put into the Break Zone, or {@code null} when it put
     * none there — 30-074C Garland's "If the card put into the Break Zone is a Job Princess".
     */
    CardData lastLookPutIntoBreakZone();

    /**
     * "Reveal the top card of your deck. If it is a [type], add it to your hand. If it is not a
     * [type], put it at the top or bottom of your deck." (16-115H Sarah (MOBIUS))
     *
     * <p>The branch is decided by the revealed card, so only the miss needs a decision from the
     * player; it is delegated to {@link #lookAtTopDeck} with
     * {@link LookConfig.LookAction#TOP_OR_BOTTOM_ORDERED} over the single card, which is what
     * routes the choice correctly for a local seat, the AI and a remote opponent alike.
     */
    void revealTopAddToHandIfType(String cardType);

    /**
     * Offers the EX Burst of the card the preceding {@link #lookAtTopDeck} put into hand, placing
     * it on the stack when the player accepts (Lunafreya 23-129H).  The card itself stays in hand
     * — only its effect goes on the stack, as with {@link #triggerExBurstFromDamageZone}.  Does
     * nothing when that look added no card or the added card has no EX Burst.
     */
    void triggerExBurstOfCardAddedToHand();

    /**
     * The card the preceding {@link #lookAtTopDeck} put into hand, or {@code null} when it added
     * none — the same card {@link #triggerExBurstOfCardAddedToHand} would offer, exposed for
     * effects that read a property of it rather than its EX Burst (23-064R Golem burns the
     * chosen Forward for the added Forward's power).
     *
     * <p>It is the card in hand, so its power is the printed one; nothing on the field is
     * modifying it.
     */
    CardData cardAddedToHandByLook();

    /**
     * Looks at the top {@code count} cards of the player's deck, lets the player reveal and
     * cast 1 Summon of cost ≤ {@code maxCost} for free, then shuffles the remaining cards to
     * the bottom of the deck.
     *
     * @param count   how many cards from the top to look at
     * @param maxCost cost ceiling for eligible Summons; {@code -1} = no restriction
     */
    default void lookAtTopDeckCastSummonFreeRestBottom(int count, int maxCost) {
        lookAtTopDeckCastFreeRestBottom(count, maxCost, null, true, false);
    }

    /**
     * The general form the three printings of this effect need between them.
     *
     * <p>9-077L Rydia's two abilities restrict the Summon differently — her action ability by cost,
     * her enters-the-field ability by Element ("other than Light and Dark") — and 16-126R Leo casts
     * a card of <em>any</em> type with no restriction at all and lets the player order what is
     * left instead of shuffling it. The three differ only in these parameters, so they share the
     * one implementation rather than each getting a primitive that repeats the deck handling.
     *
     * @param count          how many cards from the top to look at
     * @param maxCost        cost ceiling for eligible cards; {@code -1} = no restriction
     * @param excludeElement bar-separated Elements that may <em>not</em> be cast; {@code null} = none
     * @param summonsOnly    {@code true} restricts the cast to Summons, as every printing but Leo's does
     * @param orderRest      {@code true} lets the player order the leftovers to the bottom ("in any
     *                       order"); {@code false} shuffles them first, which is what the printings
     *                       saying "shuffle the other cards" ask for
     */
    void lookAtTopDeckCastFreeRestBottom(int count, int maxCost, String excludeElement,
            boolean summonsOnly, boolean orderRest);

    /**
     * "Reveal the top N cards of your deck. Cast up to 1 Summon among them without paying the cost
     * and put the rest of the cards into the Break Zone." — 26-067H Eiko. The same free cast as
     * {@link #lookAtTopDeckCastFreeRestBottom}, except the cast may be skipped and every card not
     * cast goes to the Break Zone.
     */
    void revealTopDeckCastUpToOneSummonFreeRestToBreakZone(int count);

    /**
     * Reduces the target's power by {@code amount} and temporarily removes {@code traits}
     * until the end of the turn.  If effective power drops to 0 or below the card is sent
     * to the break zone (not treated as "broken" mechanically — distinction TBD).
     */
    void reduceTarget(ForwardTarget t, int amount, EnumSet<CardData.Trait> traits);

    /**
     * Finds {@code source} on P1's forward zone and applies the same reduction as
     * {@link #reduceTarget}.  No-op if the source card is not found on the field.
     */
    void reduceSourceForward(CardData source, int amount, EnumSet<CardData.Trait> traits);

    // ---- Damage-shield / damage-modifier effects --------------------------------

    /** Next damage received by target becomes 0 (consumed on first hit). */
    void shieldNextIncomingDamage(ForwardTarget t);

    /**
     * Every damage the target is dealt becomes 0 for the rest of the turn — 5-081C Cockatrice's
     * "if it is dealt damage, the damage becomes 0 instead", which names no number of hits.
     *
     * <p>The unspent form of {@link #shieldNextIncomingDamage(ForwardTarget)}: that one is
     * consumed by the first hit it stops, and a Forward that is dealt damage twice in a turn would
     * take the second.
     */
    void shieldAllIncomingDamageThisTurn(ForwardTarget t);

    /**
     * Every damage the target <em>deals</em> becomes 0 for the rest of the turn — 23-024R Shiva's
     * "if it deals damage to a Forward or a player, the damage becomes 0 instead". The outgoing
     * mirror of {@link #shieldAllIncomingDamageThisTurn(ForwardTarget)}, and unspent for the same
     * reason: the wording names no number of hits.
     *
     * <p>"To a Forward or a player" is every way the card can deal damage, so this covers its
     * combat damage and its own abilities alike, not just the one Stack entry
     * {@code chooseStackEntryZeroItsDamageThisTurn} marks.
     */
    void zeroAllOutgoingDamageThisTurn(ForwardTarget t);

    /**
     * The narrow form of the shield above: only the damage the target deals <em>to a Forward</em>,
     * and only when it is not battle damage — 17-027R Shiva's "if it deals damage other than battle
     * damage to a Forward this turn, the damage becomes 0 instead". Its combat damage and its
     * damage to a player both go through untouched.
     */
    void zeroOutgoingAbilityDamageToForwardsThisTurn(ForwardTarget t);

    /**
     * Bars the opponent from casting any card named {@code cardName} for the rest of this turn and
     * all of the next — 19-101R Leviathan, which bounces a Forward and then will not let it come
     * back. The ban is on the name, not on the copy that was bounced, which is what "any copies of
     * it" says.
     */
    void barOpponentFromCastingName(String cardName);

    /**
     * Bars the opponent from playing any card named {@code cardName}, by casting it or through an
     * effect, for as long as {@code source} stays on the field — 16-026L Cloud of Darkness.
     */
    void barOpponentFromPlayingNameWhileOnField(String cardName, CardData source);

    /**
     * The same shield, scoped to damage from the opposing player's Summons and abilities — Auron
     * 22-001R. Combat damage passes it untouched and does not consume it, which is the whole of the
     * difference from {@link #shieldNextIncomingDamage}.
     */
    void shieldNextOpponentEffectDamage(ForwardTarget t);

    /**
     * The next damage a Summon or an ability deals the target, either player's, becomes 0 — Mont
     * Leonis 16-082H. Battle damage passes it untouched and does not consume it.
     */
    void shieldNextEffectDamage(ForwardTarget t);

    /**
     * The next damage a Forward deals the target, in battle or by its ability, becomes 0 — Ark
     * Angel EV 8-089R. Any other damage passes it untouched and does not consume it.
     */
    void shieldNextDamageFromForward(ForwardTarget t);

    /** The next damage dealt to the effect controller (as a player) becomes 0 (consumed on first hit). */
    void shieldPlayerNextDamage();

    /**
     * Auron: like {@link #shieldPlayerNextDamage} (next damage to the active player becomes 0,
     * shield icon shown), but when the shield consumes, {@code damage} is dealt to the Forward
     * named {@code cardName} on the shield owner's field instead.
     */
    void shieldPlayerNextDamageRedirect(String cardName, int damage);

    /** The next damage dealt to {@code from} is received by {@code to} instead (consumed on first hit). */
    void redirectNextIncomingDamage(ForwardTarget from, ForwardTarget to);

    /** Next damage received by target is reduced by {@code reduction} (consumed on first hit). */
    void shieldNextIncomingDamageReduction(ForwardTarget t, int reduction);

    /**
     * Like {@link #shieldNextIncomingDamageReduction}, but the shield bills whoever lent it: Cecil
     * 9-109H reduces the next damage the chosen Forward would take by {@code reduction} and takes
     * {@code damage} himself when that happens.
     *
     * <p>The kickback is dealt after the shielded Forward's damage has fully resolved, so a
     * kickback that breaks {@code bearer} cannot shift the indices that resolution is using. It is
     * owed only when the reduction is actually applied — damage that cannot be reduced spends the
     * shield without billing anyone.
     */
    void shieldNextIncomingDamageReductionKickback(ForwardTarget t, int reduction,
                                                   CardData bearer, int damage);

    /** Reduces the next damage dealt to {@code t} by abilities or Summons by {@code reduction}. */
    void shieldNextAbilityIncomingDamageReduction(ForwardTarget t, int reduction);

    /** All damage received by target is increased by {@code amount} until end of turn. */
    void debuffIncomingDamageIncrease(ForwardTarget t, int amount);

    /**
     * Damage from Summons or abilities of target's opponent becomes 0 until end of turn (5-138C Moogle
     * Knight). Those of its own controller still damage it.
     */
    void shieldAbilityDamage(ForwardTarget t);

    /**
     * Until end of turn, every Forward the active player controls takes 0 damage from Summons, whenever
     * it entered the field; damage from any other ability is untouched. 6-125R Leviathan's third option
     * says "by a Summon" and stops there — its B-047 reprint says "by a Summon or an ability" and wants
     * {@link #shieldOwnForwardsAbilityDamageFilter} instead.
     */
    void shieldOwnForwardsSummonDamage();

    /**
     * Until end of turn: any Forward the active player controls matching {@code filter} takes 0
     * damage from Summons or abilities, whichever player's. Unlike {@link #shieldAbilityDamage}, this
     * is evaluated at damage time, so it also covers Forwards that enter the field after the shield
     * resolves.
     */
    void shieldOwnForwardsAbilityDamageFilter(Predicate<CardData> filter);

    /**
     * Doublecast (Yuna): until end of turn, each time the active player casts a Summon, hand
     * Summons with a printed cost lower than that Summon's printed cost cast for 0. The threshold
     * follows the most recently cast Summon, so successively lower costs can chain for free.
     */
    void activateDoublecastFreeSummons();

    /**
     * Sephiroth: registers the card instance(s) named {@code cardName} that were removed from
     * the game while paying the current ability's costs as castable from the RFP zone until end
     * of turn (at printed cost). They appear in the playable-cards window while registered.
     */
    void makeRfgCostCardCastableThisTurn(String cardName);

    /**
     * Necron: removes the Forward at {@code t} from the game "for as long as [watcherName] is on
     * the field". The watcher is resolved to the first card with that name on the ability user's
     * forward line; when it later leaves the field, the removed card re-enters its owner's field.
     * If no watcher is found the removal is permanent (the watcher already left).
     */
    void removeTargetFromGameWhileNamedCardOnField(ForwardTarget t, String watcherName);

    /**
     * Necron's action ability: choose 1 card removed by {@code source}'s ability (tracked by
     * instance identity) and put it into its owner's Break Zone, cancelling the pending return.
     * Fizzles when {@code source} has no tracked removal.
     */
    void putCardRemovedBySourceIntoBreakZone(CardData source);

    /**
     * Damage from abilities (not Summons, not battle) to target becomes 0 until end of turn — either
     * player's abilities, which is 30-091C White Mage's "if it is dealt damage by abilities".
     */
    void shieldAbilityOnlyDamage(ForwardTarget t);

    /**
     * {@link #shieldAbilityOnlyDamage} for the opponent's abilities only: target gains "If this
     * Forward is dealt damage by your opponent's abilities, the damage becomes 0 instead." until end
     * of turn (17-127H Engelbert, 23-041C Jornee, 23-083H Queen). "Your" is the target's controller,
     * so the abilities of whoever controls it still deal it damage.
     */
    void shieldOpponentAbilityOnlyDamage(ForwardTarget t);

    /** Next damage target deals to a Forward becomes 0 (consumed on first hit). */
    void shieldNextOutgoingDamage(ForwardTarget t);

    /**
     * Until end of turn: if this Forward is dealt damage less than its power, the damage becomes 0
     * instead (per-card variant of {@link #shieldActivePlayerNonLethal}).
     */
    void shieldNonLethal(ForwardTarget t);

    /**
     * Until end of turn: if any Forward the active player controls is dealt damage less than
     * its current effective power, that damage becomes 0 instead.
     */
    void shieldActivePlayerNonLethal();

    /**
     * Until end of turn: all Forwards the active player controls take {@code reduction} less
     * incoming damage (minimum 0).
     */
    void shieldActivePlayerDamageReduction(int reduction);

    /** Until end of turn: damage dealt to all Forwards the opponent controls cannot be reduced. */
    void disableOpponentDamageReduction();

    // ---- Cannot-be-chosen protection -----------------------------------------------

    /**
     * Registers that the Forward at {@code t} cannot be selected as a target by
     * the opponent's Summons (if {@code bySummons}) or abilities (if {@code byAbilities}) this turn.
     */
    void shieldCannotBeChosen(ForwardTarget t, boolean bySummons, boolean byAbilities);

    /**
     * As above, but the shield outlasts this turn and is lifted at the beginning of the granting
     * player's next turn — 14-126C Aerith's second option.
     *
     * <p>A different lifetime, not a longer one of the same kind, and the distinction is the whole
     * point of the wording. {@link #shieldCannotBeChosen} is swept with the rest of the turn's
     * state, so a shield granted on your own turn is gone before your opponent has a turn in which
     * to choose anything — which would make Aerith's option do nothing whatsoever. This one covers
     * exactly the window the opponent could act in.
     */
    void shieldCannotBeChosenUntilYourNextTurn(ForwardTarget t, boolean bySummons, boolean byAbilities);

    /**
     * +{@code amount} power for the Forward at {@code t} over the same lifetime as
     * {@link #shieldCannotBeChosenUntilYourNextTurn}: 18-050L Yuffie's "Until the end of your
     * opponent's turn, Yuffie gains +1000 power". A boost an opposing field ability suppresses is
     * not applied.
     */
    void boostUntilYourNextTurn(ForwardTarget t, int amount);

    /**
     * Applies "cannot be chosen" protection to every Forward the active player controls.
     */
    void shieldAllOwnForwardsCannotBeChosen(boolean bySummons, boolean byAbilities);

    /**
     * {@link #shieldAllOwnForwardsCannotBeChosen} against both players' Summons and abilities, for a
     * wording that names no player: 1-064R Aerith's "They cannot be chosen by Summons or abilities this turn."
     */
    void shieldAllOwnForwardsCannotBeChosenByAnyone(boolean bySummons, boolean byAbilities);

    /**
     * {@link #shieldAllOwnForwardsCannotBeChosen} over every Character the resolving player
     * controls — Forwards, Backups and Monsters. 13-045R Dryad: "all the Characters you control
     * gain "This Character cannot be chosen by your opponent's abilities.""
     */
    void shieldAllOwnCharactersCannotBeChosen(boolean bySummons, boolean byAbilities);

    /**
     * "All Forwards cannot be chosen by Summons' EX Bursts or Characters' EX Bursts this turn"
     * — 5-075L Wol's fourth option. No Forward on either field may be chosen by any EX Burst for
     * the rest of the turn, whoever controls it and whoever the EX Burst belongs to.
     *
     * <p>Only EX Bursts. An ordinarily cast Summon and an activated ability still choose whatever
     * they like; naming both kinds of EX Burst is the card spelling out "every EX Burst", not a
     * blanket immunity to Summons and abilities.
     *
     * <p>Covers Forwards that arrive after it resolves, since the sentence is about Forwards rather
     * than about the ones that happened to be standing there.
     */
    void shieldAllForwardsCannotBeChosenByExBurst();

    /**
     * The one-Forward form of {@link #shieldAllForwardsCannotBeChosenByExBurst}, until the end of
     * the turn — 21-048L Princess Sarah's "it gains 'This Forward cannot be chosen by EX Bursts.'"
     * Symmetric for the same reason: the quoted ability names no player, so no EX Burst of either
     * player's may choose it.
     */
    void shieldCannotBeChosenByExBurst(ForwardTarget t);

    /**
     * The one-side form of {@link #shieldAllForwardsCannotBeChosenByExBurst} — 21-061H Ursula's
     * "During this turn, the Forwards you control cannot be chosen by EX Bursts." The acting
     * player's Forwards, including ones that arrive later in the turn, against every EX Burst.
     */
    void shieldOwnForwardsCannotBeChosenByExBurst();

    /**
     * Finds the named card on the active player's field and applies "cannot be chosen" protection.
     */
    void shieldNamedCardCannotBeChosen(String name, boolean bySummons, boolean byAbilities);

    /** Prevents the named card from being chosen by any Summon (either player's) this turn. */
    void shieldNamedCardCannotBeChosenByAnySummon(String name);

    /**
     * Shields {@code source} from being chosen by any Summon <em>or</em> ability this turn, by
     * either player — 2-065L Balthier's Fires of War, the corpus's only unqualified both-halves
     * immunity.
     *
     * <p>Symmetric, unlike the shields spelled "by your opponent's …": nothing in the sentence
     * names a player, so Balthier's own controller cannot choose him either.
     *
     * <p>By identity rather than by name, as the card names its own printing: a second copy of it
     * on either side is a different card and is not shielded.
     */
    void shieldSelfCannotBeChosenByAnySummonOrAbility(CardData source);

    /**
     * Registers that the named card (on the ability user's field) cannot be chosen by
     * Summons or abilities whose element matches {@code element} this turn.
     */
    void shieldNamedCardCannotBeChosenByElement(String cardName, String element);

    /**
     * Registers that damage dealt to the named card by a Summon or ability whose element
     * matches {@code element} becomes 0 this turn — including AoE effects that do not target.
     */
    void nullifyNamedCardDamageByElement(String cardName, String element);

    /**
     * Registers that damage dealt to the named card by an ability (not a Summon) whose element
     * matches {@code element} becomes 0 this turn — including AoE effects that do not target.
     */
    void nullifyNamedCardDamageByElementAbilityOnly(String cardName, String element);

    /**
     * Finds the named card on the field and stores a permanent element override.
     * While active, the card's effective element is {@code element} instead of its printed element.
     * This override persists across turns until explicitly changed.
     */
    void setCardElement(String cardName, String element);

    /**
     * {@code card} gains {@code element} beside the Elements it already has, for as long as it stays
     * on the field — 18-047H Bartz's "gains named Job and Element". {@link #setCardElement} is the
     * other wording, "becomes", which replaces them.
     */
    void gainElementPermanently(CardData card, String element);

    /**
     * Stores a permanent element override on the card at {@code t} — the chosen-target twin of
     * {@link #setCardElement(String, String)}, which can only reach a card by name.
     *
     * <p>12-021R Necron ("choose 1 Character other than Necron you control. Its Element becomes
     * Dark.") needs the target form: the chooser picks one of several Characters, and naming is
     * ambiguous once two copies share a name. The override outlives the turn, as the printed
     * "(This effect does not end at the end of the turn.)" says.
     */
    void setTargetElement(ForwardTarget t, String element);

    /**
     * {@code source}'s Element becomes {@code element} until the end of the turn — 1-173C Mime.
     * The override is taken back at the end of the turn only if nothing has replaced it since.
     */
    void setSourceElementUntilEndOfTurn(CardData source, String element);

    /**
     * Shows a modal dialog for the ability user to name one Element, or picks randomly for the AI.
     *
     * @param prompt text shown above the picker
     * @return the selected element name, or {@code null} if cancelled
     */
    String selectElement(String prompt);

    /** Like {@link #selectElement(String)} but hides elements in {@code excluded} from the picker. */
    String selectElement(String prompt, java.util.Set<String> excluded);

    /**
     * Presents the ability user with a choice among {@code choices} and returns the selected value.
     * The AI picks randomly.
     *
     * @param prompt  text shown above the picker
     * @param choices the options to present
     * @return the selected option, or {@code null} if cancelled
     */
    String selectOption(String prompt, String[] choices);

    /**
     * Applies "cannot be chosen" protection to all Forwards matching {@code job} that the active
     * player controls, optionally excluding the card named {@code excludeName}.
     */
    void shieldJobForwardsCannotBeChosen(String job, String excludeName, boolean bySummons, boolean byAbilities);

    /**
     * Registers that the Character at {@code t} cannot be broken this turn.
     * Respected by {@link #breakTarget}; bypassed by {@link #forceTargetToBreakZone}.
     */
    void shieldCannotBeBroken(ForwardTarget t);

    /**
     * Registers that the Character at {@code t} cannot be broken this turn by
     * opposing Summons or abilities that don't deal damage.
     * Respected by {@link #breakTarget}; bypassed by damage-based breaks and {@link #forceTargetToBreakZone}.
     */
    void shieldCannotBeBrokenByNonDmg(ForwardTarget t);

    /**
     * Marks the Forward at {@code t} so that, if it is put from the field into the Break Zone at
     * any point this turn (by any effect — battle, another ability, etc.), it is removed from the
     * game instead. Cleared at end of turn if not triggered.
     */
    void markTargetRfgInsteadOfBzThisTurn(ForwardTarget t);

    /**
     * Marks {@code t} with {@code armed}'s delayed auto ability, controlled by the player resolving
     * this ability, to go on the Stack when {@code t} is put from the field into the Break Zone
     * during this turn, regardless of what later breaks it. Does not trigger if the card is removed
     * from the game instead of reaching the Break Zone.
     */
    void markTargetEffectOnFieldToBzThisTurn(ForwardTarget t, DelayedBzEffect armed);

    /**
     * Marks the Forward at {@code t} with {@code trigger}, a delayed auto ability of
     * {@code source}'s ability and the ability user's, to go on the Stack when it leaves the field
     * this turn — 7-055R Chocobo, which lends +3000 power and puts itself into the Break Zone if
     * the borrower goes.
     *
     * <p>Fires on leaving the field by any route, not just the Break Zone one, which is what the
     * printed "leaves the field" says and what separates it from
     * {@link #markTargetEffectOnFieldToBzThisTurn}. The mark is dropped with the rest of the turn's
     * state, so a borrower that survives the turn costs nothing.
     */
    void markTargetLeavesFieldTriggerThisTurn(ForwardTarget t, CardData source, AutoAbility trigger);

    /**
     * A delayed "when it is put from the field into the Break Zone this turn, …" auto ability,
     * waiting to be attached to whatever the current selection chooses: {@code ability}, of
     * {@code source}'s ability. {@code label} is what the log says when it is marked.
     */
    record DelayedBzEffect(String label, CardData source, AutoAbility ability) {}

    /**
     * Arms {@link #markTargetEffectOnFieldToBzThisTurn} to be applied to the next set of targets
     * chosen through this context, so the mark lands between choosing a target and acting on it.
     *
     * <p>That order is the whole point: the mark has to be on the Forward before the primary
     * effect that may break it outright, or a lethal primary would consume the target before
     * anything was watching it.
     */
    void armEffectOnFieldToBzMark(DelayedBzEffect armed);

    /** Returns and clears whatever {@link #armEffectOnFieldToBzMark} armed; {@code null} when none. */
    DelayedBzEffect consumeEffectOnFieldToBzMark();

    /**
     * Arms "If it is put from the field into the Break Zone this turn, remove it from the game
     * instead." for the next selection, which applies it to what it chose before the effect acts —
     * the Bahamut riders, whose damage usually breaks the Forward inside the damage call, so a mark
     * applied after it came too late. Consumed like {@link #armEffectOnFieldToBzMark}.
     */
    void armRfgInsteadOfBzMark();

    /** Returns and clears whether {@link #armRfgInsteadOfBzMark} was armed. */
    boolean consumeRfgInsteadOfBzMark();

    /** Finds {@code source} on the field by name and dulls it. No-op if not found. */
    void dullSourceForward(CardData source);

    /**
     * "dull active [Self]" as a price — 27-014H Terra's "you may dull active Terra. When you do so,
     * …". Dulls this very instance only if it is an active Forward on its controller's field, and
     * says whether it did: a Terra already dull, or gone, cannot pay, and the payoff must not run.
     */
    boolean dullActiveSource(CardData source);

    /** Registers that the named source card (found on own field) cannot be broken this turn. */
    void shieldSourceForward(CardData source);

    /**
     * As {@link #shieldSourceForward}, but the shield lasts "until the end of your opponent's
     * turn" — 29-058R Ardyn, whose grant has to outlive the end phase that clears every other
     * until-end-of-turn grant and expire at the following one instead.
     */
    void shieldSourceForwardUntilOpponentTurnEnd(CardData source);

    /** Registers that all own Forwards cannot be broken this turn. */
    void shieldAllOwnForwards();

    /**
     * Grants {@code t} the Breaktouch battle effect until end of turn:
     * when this Forward deals battle damage to a Forward, that Forward is broken.
     */
    void shieldBreaktouchBattle(ForwardTarget t);

    /**
     * Grants {@code t} "When this Forward is dealt damage, break this Forward." until end of turn
     * — Vallaide 22-020R.
     *
     * <p>The mirror image of {@link #shieldBreaktouchBattle}: that one arms the Forward that
     * <em>deals</em> the damage and only in battle, this one arms the Forward that
     * <em>receives</em> it, from any source.
     */
    void grantBreakWhenDealtDamage(ForwardTarget t);

    /**
     * Lends {@code source} every action ability of the card at {@code target} until end of turn —
     * Gogo 9-107C.
     *
     * <p>Action abilities only: Special abilities are a separate kind under rule 6-1-1 and the
     * printing does not name them. Abilities that cannot be used from the field at all (Break Zone
     * and in-hand ones) are left behind for the same reason.
     *
     * <p>Each borrowed ability's text is re-pointed at {@code source} through
     * {@link ActionResolver#substituteSourceName}, so one that names its own card acts on the
     * borrower rather than on the donor still standing across the table. Costs and restrictions
     * are copied as printed.
     */
    void gainTargetActionAbilitiesUntilEndOfTurn(CardData source, ForwardTarget target);

    /**
     * Moves the Forward at {@code t} (currently opponent-controlled) to the active player's field.
     * The card retains its current accumulated damage. No ETF auto-abilities fire.
     *
     * @param t        target — must be opponent-controlled; silently ignored otherwise
     * @param condition {@code "permanent"} to keep the card indefinitely;
     *                  {@code "endOfTurn"} to return it at end of turn;
     *                  {@code "whileCardOnField:Name"} to return it when the named card leaves the field
     * @param activate  {@code true} to force the card to ACTIVE state when it arrives
     */
    void gainControlOfForward(ForwardTarget t, String condition, boolean activate);

    /**
     * Permanently gives the ability user's opponent control of {@code source} (currently a
     * Forward on the field, either side). The reverse direction of {@link #gainControlOfForward}
     * — used for "your opponent gains control of [CardName]" effects (e.g. Leon). Preserves
     * accumulated damage and current state; no ETF auto-abilities fire.
     */
    void giveSourceControlToOpponent(CardData source);

    /**
     * Immediately removes all accumulated damage from the Forward at {@code t}, negating it.
     * Has no effect on non-Forward targets or targets with no damage.
     */
    void negateAllDamage(ForwardTarget t);

    /**
     * Immediately removes all accumulated damage from every Forward the active player controls.
     */
    void negateAllDamageOwnForwards();

    // ---- "For each" scaling queries -------------------------------------------

    /** Returns {@code true} if the "if you control" condition is met by the active player's field. */
    boolean controlConditionMet(ControlCondition cond);

    /**
     * Like {@link #controlConditionMet} but excludes all field cards named {@code excludeName}
     * before evaluating — used for "other than [name]" conditions.
     */
    boolean controlConditionMetExcluding(ControlCondition cond, String excludeName);

    /**
     * Returns {@code true} if the opponent controls at least one card of {@code cardType}
     * ("Forward", "Monster", "Backup", or "Character") satisfying {@code cardCondition}
     * ("damaged", "dull", "active", "attacking", "blocking", or {@code null} for any state).
     */
    boolean opponentControlsCard(String cardType, String cardCondition);

    /**
     * Counts how many of the opponent's field cards satisfy both the type filter and the condition.
     * {@code inclForwards}, {@code inclBackups}, {@code inclMonsters} select which card types to count.
     * {@code condition} is "dull", "damaged", "active", "attacking", "blocking", or {@code null} for any.
     */
    int countOppFieldCardsWithCondition(boolean inclForwards, boolean inclBackups, boolean inclMonsters, String condition);

    /** Returns {@code true} if the active player received at least one point of game damage this turn. */
    boolean selfReceivedDamageThisTurn();

    /** Returns {@code true} if a Forward the active player controls formed a party attack this turn. */
    boolean ownForwardFormedPartyThisTurn();

    /**
     * Whether the opponent has discarded a card from their hand this turn because of a Summon or
     * an ability the active player controlled — Werei 15-023R's end-of-turn draw, and the same
     * turn fact Kazusa 15-026C gates an action ability on.
     *
     * <p>Reads the flag the discard sites already set, so it covers every route a discard can take
     * rather than only the ones a parser knows the wording of.
     */
    boolean opponentDiscardedFromHandDueToYourEffectsThisTurn();

    /**
     * How many distinct Forwards have declared an attack this turn, counting both sides and
     * counting a Forward that attacked twice once — Jecht 14-108H's "if N or more Forwards were
     * attacking this turn".
     *
     * <p>Forwards, not attacks: the wording counts the cards, so an extra declaration by the same
     * Forward does not advance it. A Forward that has since left the field still counts — it was
     * attacking this turn either way.
     */
    int forwardsAttackingThisTurnCount();

    /**
     * {@link #forwardsAttackingThisTurnCount()} narrowed to one Category — 19-138S Lightning's "if
     * N or more Category XIII Forwards were attacking this turn". {@code null} counts every one.
     */
    int forwardsAttackingThisTurnCount(String categoryFilter);

    /**
     * Whether a Character this context's player controlled declared an attack this turn and passes
     * {@code test} — "if a Job Chocobo or a Card Name Chocobo you controlled attacked this turn"
     * (30-040C Chocobo), "if a Job Knight you controlled attacked this turn" (16-042R Lasswell).
     *
     * <p>Read off the record behind {@link #forwardsAttackingThisTurnCount()}, so a Character that
     * has since left the field still counts. That record does not keep sides; it does not need to,
     * since only the turn player declares attacks, and on the other player's turn the answer is no.
     */
    boolean characterYouControlledAttackedThisTurn(Predicate<CardData> test);


    /**
     * Whether {@code source} has activated the Special ability named {@code specialName} this turn
     * — 7-059L Bartz's Rapid Fire, which reads back Spellblade and Dual-Wield.
     *
     * <p>Recorded when an activation's costs are paid, so an ability that is cancelled on the stack
     * still counts as used, which is what "used … this turn" means.
     */
    boolean sourceUsedSpecialThisTurn(CardData source, String specialName);

    /**
     * Returns the number of cards of {@code cardType} ("Forward", "Backup", "Monster",
     * or "Character") the active player currently controls on the field. Here and in every count of
     * field cards below, a Monster or Backup acting as a Forward is one of the Forwards, and a card
     * that is two of the types asked for counts once.
     */
    int ownFieldCount(String cardType);

    /**
     * Returns the number of cards on the active player's field that match {@code type}
     * (Forward/Backup/Monster/Character) AND belong to {@code category}.
     */
    int ownFieldCountByCategory(String category, String type);

    /** Returns {@code true} if the active player has at least one Summon in their Break Zone. */
    boolean selfHasSummonInBreakZone();

    /** Returns the number of cards in the opponent's damage zone. */
    int opponentDamageCount();

    /** Returns the number of cards the active player has cast from hand this turn. */
    int selfCardsCastThisTurn();

    /**
     * Returns how many times the active player has cast a card with the given name this turn.
     * Used for "If you have cast a Card Name X other than X this turn" conditions.
     */
    int countCardsNamedCastThisTurn(String name);

    /** Returns {@code true} if the active player has cast a Summon this turn. */
    boolean selfSummonCastThisTurn();

    /** Returns the number of Forwards the active player controls, Monsters and Backups acting as Forwards included. */
    int selfForwardCount();

    /** Returns the number of Forwards the opponent controls, Monsters and Backups acting as Forwards included. */
    int opponentForwardCount();

    /**
     * Returns the count of field cards the active player controls, filtered by type and element.
     *
     * @param element      optional element filter (e.g. "Fire"); {@code null} = any
     * @param inclForwards  count Forwards
     * @param inclBackups   count Backups
     * @param inclMonsters  count Monsters
     */
    int selfFieldCount(String element, boolean inclForwards, boolean inclBackups, boolean inclMonsters);

    /**
     * Returns the count of distinct elements among the active player's field cards of the given types.
     * Multi-element cards (e.g. Fire/Ice) contribute each of their elements independently, and an
     * Element a card has gained or become counts in place of what is printed.
     */
    int selfDistinctElementCount(boolean inclForwards, boolean inclBackups, boolean inclMonsters);

    /**
     * Returns the count of distinct elements among every card in P1's Break Zone, whatever its
     * type. Multi-element cards contribute each of their elements, as on the field.
     *
     * <p>Built for 14-023L Gilgamesh (FFBE), whose whole design is the spread of Elements it has
     * lost rather than the number of cards: "If you have 5 or more different Elements among cards
     * in your Break Zone, dull it and Freeze it." No type filter, because the printing takes none
     * — a Summon in the Break Zone is as much an Element seen as a Forward is.
     */
    int p1BreakZoneDistinctElementCount();

    /** The opponent-side twin of {@link #p1BreakZoneDistinctElementCount()}. */
    int p2BreakZoneDistinctElementCount();

    /** Routes to P1 or P2 based on {@link #isP1()}. */
    default int selfBreakZoneDistinctElementCount() {
        return isP1() ? p1BreakZoneDistinctElementCount() : p2BreakZoneDistinctElementCount();
    }

    /** Returns {@code true} if this ability is resolving as the result of an EX Burst. */
    boolean isExBurst();

    /** Returns the number of cards in P1's damage zone. */
    int p1DamageCount();

    /** Returns the number of cards in P2's damage zone. */
    int p2DamageCount();

    /** Returns the number of cards in the ability user's own damage zone. */
    default int selfDamageCount() { return isP1() ? p1DamageCount() : p2DamageCount(); }

    /** Returns the number of cards in the opponent's hand. */
    int opponentHandSize();

    /** Returns the number of cards in the ability user's hand. */
    int yourHandSize();

    /**
     * Counts P1's field cards matching all supplied filters, each card once.
     *
     * @param inclForwards   include Forwards, Monsters and Backups acting as Forwards among them
     * @param inclBackups    include Backups
     * @param inclMonsters   include Monsters
     * @param jobFilter      bar-separated job name(s); {@code null} = any
     * @param cardNameFilter exact card name; {@code null} = any
     */
    int countP1FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter);

    /**
     * Counts P1's field cards matching all supplied filters, including an optional category filter.
     *
     * @param categoryFilter category substring (e.g. {@code "VII"}); {@code null} = any
     */
    int countP1FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter);

    /**
     * Counts P1's field cards matching all supplied filters, including an optional element filter.
     *
     * @param elementFilter element name (e.g. {@code "Earth"}); {@code null} = any
     */
    int countP1FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter);

    int countP2FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter);

    int countP2FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter);

    int countP2FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter);

    /** Counts the opponent's field cards — routes to P2 or P1 based on {@link #isP1()}. */
    default int countOppFieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter) {
        return isP1()
                ? countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter)
                : countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter);
    }

    /**
     * Counts the ability user's field cards of the given kinds, leaving out {@code excluded} itself
     * — "the Forwards you control other than Sophie" (19-045H Sophie), where the card named is the
     * one resolving the ability.
     *
     * <p>By identity, not by name. {@code CardData} is a record, so two copies of one printing are
     * {@code equals()}, and the wording excludes the card standing there rather than anything that
     * looks like it. The two answers only ever differ where a player controls a second Character of
     * the same name, which the game's own rules do not allow — but the wording says what it says,
     * and a count that agrees with it by accident is one nobody can check.
     *
     * <p>A {@code null} {@code excluded} counts everything, which is the unqualified wording.
     */
    int countSelfFieldCardsExcluding(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            CardData excluded);

    /** Counts the ability user's own field cards — routes to P1 or P2 based on {@link #isP1()}. */
    default int countSelfFieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter) {
        return isP1()
                ? countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter)
                : countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter);
    }

    default int countSelfFieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter) {
        return isP1()
                ? countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter)
                : countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter);
    }

    default int countSelfFieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter) {
        return isP1()
                ? countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter)
                : countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter);
    }

    /**
     * Counts the ability user's own field cards with an optional exact-cost filter.
     *
     * @param costFilter exact card cost to match; {@code -1} = any cost
     */
    default int countSelfFieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter, int costFilter) {
        return isP1()
                ? countP1FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter, costFilter)
                : countP2FieldCards(inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, elementFilter, costFilter);
    }

    int countP1FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter, int costFilter);

    int countP2FieldCards(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String elementFilter, int costFilter);

    /**
     * Counts cards in P1's Break Zone matching all supplied filters.
     *
     * @param cardNameFilter exact card name; {@code null} = any
     * @param jobFilter      bar-separated job name(s); {@code null} = any
     */
    int countP1BreakZoneCards(String cardNameFilter, String jobFilter);

    int countP2BreakZoneCards(String cardNameFilter, String jobFilter);

    /** Counts the ability user's own Break Zone cards — routes to P1 or P2 based on {@link #isP1()}. */
    default int countSelfBreakZoneCards(String cardNameFilter, String jobFilter) {
        return isP1()
                ? countP1BreakZoneCards(cardNameFilter, jobFilter)
                : countP2BreakZoneCards(cardNameFilter, jobFilter);
    }

    /**
     * Counts cards of the named types in P1's Break Zone (e.g. Tonberry's "for every 2 Forwards in
     * your Break Zone"). Unlike the field, a Break Zone holds every card type, so each type a count
     * accepts has to be named — including Summons, which have no field equivalent.
     *
     * <p>Types are the card's printed type. A Monster whose field ability makes it "also become a
     * Forward" is a Monster once it is in the Break Zone, so it is not counted as a Forward.
     */
    int countP1BreakZoneCardsByType(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons);

    int countP2BreakZoneCardsByType(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons);

    /** Counts the ability user's own Break Zone cards by type — routes to P1 or P2 based on {@link #isP1()}. */
    default int countSelfBreakZoneCardsByType(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons) {
        return isP1()
                ? countP1BreakZoneCardsByType(inclForwards, inclBackups, inclMonsters, inclSummons)
                : countP2BreakZoneCardsByType(inclForwards, inclBackups, inclMonsters, inclSummons);
    }

    /**
     * Counts cards of one Category, and of the named types, in P1's Break Zone — 30-095C Melo's
     * "If you have 10 or more Category FFBE cards in your Break Zone". The Category is matched
     * exactly against either of the card's two, as {@link CardFilters#meetsCategoryFilter} does.
     */
    int countP1BreakZoneCardsOfCategory(String category, boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons);

    int countP2BreakZoneCardsOfCategory(String category, boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons);

    /** Counts the ability user's own Break Zone cards of one Category — routes on {@link #isP1()}. */
    default int countSelfBreakZoneCardsOfCategory(String category, boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons) {
        return isP1()
                ? countP1BreakZoneCardsOfCategory(category, inclForwards, inclBackups, inclMonsters, inclSummons)
                : countP2BreakZoneCardsOfCategory(category, inclForwards, inclBackups, inclMonsters, inclSummons);
    }

    /**
     * Counts Break Zone cards matching a type, element and cost ceiling — what an effect needs to
     * know before offering a Break Zone target ("1 Fire Forward of cost 3 or less in your Break
     * Zone"), without opening the selection dialog to find out.
     *
     * @param elementFilter element the card must contain; {@code null} = any
     * @param maxCost       highest cost accepted; {@code -1} = any
     */
    int countP1BreakZoneMatching(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            boolean inclSummons, String elementFilter, int maxCost);

    int countP2BreakZoneMatching(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            boolean inclSummons, String elementFilter, int maxCost);

    /** Counts the ability user's own matching Break Zone cards — routes on {@link #isP1()}. */
    default int countSelfBreakZoneMatching(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons, String elementFilter, int maxCost) {
        return isP1()
                ? countP1BreakZoneMatching(inclForwards, inclBackups, inclMonsters, inclSummons, elementFilter, maxCost)
                : countP2BreakZoneMatching(inclForwards, inclBackups, inclMonsters, inclSummons, elementFilter, maxCost);
    }

    /** Counts cards owned by P1 that are removed from the game (P1's RFP zone), by name/job filter. */
    int countP1RfgCards(String cardNameFilter, String jobFilter);

    /** Counts cards owned by P2 that are removed from the game (P2's RFP zone), by name/job filter. */
    int countP2RfgCards(String cardNameFilter, String jobFilter);

    /**
     * Counts the cards P1 had put <em>from the field</em> into their Break Zone during this turn,
     * narrowed to {@code type}.
     *
     * <p>Answered against {@code PlayerTurnState.putToBzFromFieldThisTurn}, which is recorded at
     * the one point every field-to-Break-Zone route converges on — so a card the RFG replacement
     * effects divert never counts, because it never arrived — and is cleared at both turn
     * boundaries, so it means "this turn" literally. That is what separates it from the older
     * {@code forwardPutToBZThisTurn} flag beside it, which is cleared only at the start of its own
     * player's turn and so spans the opponent's turn on purpose, for Nox Suzaku's play restriction.
     *
     * <p>Keyed by the owner of the Break Zone rather than by who controlled the card on the field.
     * The two differ only for a stolen Character, which is the same approximation the set itself
     * already makes everywhere else it is read.
     *
     * @param type     {@code "Forward"} to count Forwards only, or {@code null} for any Character
     *                 (Forward, Backup or Monster) — a Summon never reaches the field, so it cannot
     *                 match either way
     * @param category a Category to narrow to (19-010H Sabin's "Category VI Characters"), or
     *                 {@code null} for any. Matched exactly rather than by substring, because the
     *                 categories are Roman numerals and "VI" would otherwise take "VII" with it.
     */
    int countP1PutFromFieldToBzThisTurn(String type, String category);

    /** P2's side of {@link #countP1PutFromFieldToBzThisTurn}. */
    int countP2PutFromFieldToBzThisTurn(String type, String category);

    /**
     * The ability user's own side of {@link #countP1PutFromFieldToBzThisTurn} — what
     * "a Forward you controlled has been put from the field into the Break Zone this turn"
     * (15-035H Setzer, 16-021C Rain, 22-060H Ghido) asks about.
     */
    default int countSelfPutFromFieldToBzThisTurn(String type, String category) {
        return isP1() ? countP1PutFromFieldToBzThisTurn(type, category)
                      : countP2PutFromFieldToBzThisTurn(type, category);
    }

    /**
     * The opposing side of {@link #countP1PutFromFieldToBzThisTurn} — what "2 or more
     * Forwards opponent controlled were put from the field into the Break Zone this turn"
     * (24-024R Shiva (XVI)) asks about.
     */
    default int countOpponentPutFromFieldToBzThisTurn(String type, String category) {
        return isP1() ? countP2PutFromFieldToBzThisTurn(type, category)
                      : countP1PutFromFieldToBzThisTurn(type, category);
    }

    /**
     * Both sides of {@link #countP1PutFromFieldToBzThisTurn} combined — what an unscoped
     * "if a Forward has been put from the field into the Break Zone this turn" (15-100R Ragelise)
     * asks about, where the printed text names no controller at all.
     */
    default int countEitherPutFromFieldToBzThisTurn(String type, String category) {
        return countP1PutFromFieldToBzThisTurn(type, category)
             + countP2PutFromFieldToBzThisTurn(type, category);
    }

    /**
     * Counts the cards the ability user owns that are removed from the game — their own RFP zone
     * only.  Routes to P1 or P2 based on {@link #isP1()}, which is what separates it from
     * {@link #countRemovedFromGame()}: card text saying "<em>your</em> cards have been removed
     * from the game" is scoped to the owner, not to both players' zones combined.
     */
    default int countSelfRfgCards(String cardNameFilter, String jobFilter) {
        return isP1()
                ? countP1RfgCards(cardNameFilter, jobFilter)
                : countP2RfgCards(cardNameFilter, jobFilter);
    }

    /**
     * Counts the ability user's own cards in their Break Zone plus the ones they own that are
     * removed from the game (e.g. Jill: "the Job Eikon in your Break Zone and/or Job Eikon you
     * own removed from the game"). Routes to P1 or P2 based on {@link #isP1()}.
     */
    default int countSelfBreakZoneAndRfgCards(String cardNameFilter, String jobFilter) {
        return countSelfBreakZoneCards(cardNameFilter, jobFilter)
                + (isP1() ? countP1RfgCards(cardNameFilter, jobFilter)
                          : countP2RfgCards(cardNameFilter, jobFilter));
    }

    /** The {@link CardData} at index {@code idx} in P1's Break Zone, or {@code null} if out of range. */
    CardData p1BreakZoneCard(int idx);

    /** The {@link CardData} at index {@code idx} in P2's Break Zone, or {@code null} if out of range. */
    CardData p2BreakZoneCard(int idx);

    // ---- Computed-damage queries -----------------------------------------------

    /**
     * The slots of {@code ofP1}'s Forwards now, a Monster or Backup acting as a Forward among them: what
     * "all the Forwards opponent controls" reaches.
     */
    List<ForwardTarget> forwardsOf(boolean ofP1);

    /**
     * Returns the highest effective power among all P1 Forwards on the field; {@code 0} if none. Here and in
     * the three below, a Monster or Backup acting as a Forward is one of them.
     */
    int highestP1ForwardPower();

    /** Returns the highest effective power among all P2 Forwards on the field; {@code 0} if none. */
    int highestP2ForwardPower();

    /** Returns the highest effective power among all own (ability-user's) Forwards; {@code 0} if none. */
    default int selfHighestForwardPower() { return isP1() ? highestP1ForwardPower() : highestP2ForwardPower(); }

    /** Returns the lowest effective power among all P1 Forwards on the field; {@code 0} if none. */
    int lowestP1ForwardPower();

    /** Returns the lowest effective power among all P2 Forwards on the field; {@code 0} if none. */
    int lowestP2ForwardPower();

    /**
     * All the Forwards on both fields lose {@code amount} power until the end of the turn, as
     * {@link #applyMassFieldPowerBoost} would, and the number left at 0 power or less — 8-135H
     * Ark's "Draw 1 card for each Forward whose power became 0 or less due to the previous effect".
     *
     * <p>One call rather than a loss and a separate count because the count has to fall between
     * the two halves of the loss: after the power drops, and before the rule process puts those
     * Forwards into the Break Zone. Read after the loss rather than predicted from it, so a Forward
     * whose power the effect could not lower is not counted.
     */
    int allForwardsLosePowerCountingZeroed(int amount);

    /** Returns the lowest effective power among the opponent's (of the ability-user) Forwards; {@code 0} if none. */
    default int opponentLowestForwardPower() { return isP1() ? lowestP2ForwardPower() : lowestP1ForwardPower(); }

    /**
     * Returns the effective power of the first field Forward or Monster whose name matches
     * {@code cardName} (case-insensitive), searching the ability user's zones before the
     * opponent's.
     * Returns {@code -1} if no matching card is found.
     */
    int fieldForwardPowerByName(String cardName);

    /**
     * The power of {@code card}, this very card: as the field has it now or, once it has left the
     * field, as it last stood there (rule 11.11.4); {@code -1} if neither. A card that has left and
     * come back since the resolving ability referred to it counts as having left ({@link
     * #fieldSlotOf}), and is read as it stood before it went. This is what "[Self]'s
     * power" means in a card's own text. {@link #fieldForwardPowerByName} answers for the first
     * card of the name instead, which is another card when a second copy of a multicard (23-068C
     * SOLDIER Candidate) or the opponent's copy in a mirror match is on the field.
     */
    int powerOf(CardData card);

    /**
     * The opponent's Forward blocking the ability user's card called {@code attackerName}, attacking
     * alone or in a party — a Monster or Backup acting as a Forward included — or {@code null} when
     * nothing blocks that card.
     */
    ForwardTarget combatBlockerOf(String attackerName);

    /**
     * Whether {@code card}, this very card, is {@code state} on the field now: "dull", "active" or
     * "attacking". One that has left the field is none of them. "If [Self] is dull" (15-046C Dancer).
     */
    boolean isInState(CardData card, String state);

    /**
     * Whether {@code card}, this very card, is a Forward on the field now: in the Forward row, or a
     * Monster or Backup an effect has made one. "If [Self] is not a Forward" (7-070R Zaghnal).
     */
    boolean isForwardNow(CardData card);

    /**
     * The Forwards {@code card} is in Battle with: the one blocking it, alone or in a party, or
     * those it is blocking — the lone attacker, or every member of a party still on the field, in
     * party order, since a party attacks and is blocked as one Character (rule 10.1.3.4). Empty when
     * {@code card} is not in a Battle or is unblocked.
     *
     * <p>Both directions, because 2-114C Ninja's "the Forward that blocks <b>or is blocked by</b>
     * Ninja" is one phrase for either role, and the ability can be activated from either side of the
     * pairing. {@link #combatBlockerOf} answers only the attacking half.
     */
    List<ForwardTarget> combatBattlePartnersOf(CardData card);

    /**
     * Returns the effective power of the Forward that was dulled as a "Dull N active Forward"
     * cost payment for the current ability.  Returns {@code 0} if no such payment was made.
     */
    int dullForwardCostPower();

    /**
     * Presents the player with a "Select N of M following actions" modal choice and returns
     * the chosen action texts (each later re-parsed and applied by the caller).
     * The human player picks interactively; the AI weighs each option against the board (see
     * {@code CPUActionPicker}). The actions resolve in the order they are returned.
     *
     * @param actions     the candidate action texts (the quoted sub-actions)
     * @param selectCount how many to choose
     * @param upTo        when {@code true}, the player may choose fewer than {@code selectCount}
     */
    java.util.List<String> chooseActions(CardData source, java.util.List<String> actions,
            int selectCount, boolean upTo);

    /**
     * The other player's version of {@link #chooseActions} — for "your opponent selects N of the M
     * following actions" (16-037R Babus, 29-080C Chaos), where the card decides <em>what</em> may
     * happen and the opponent decides <em>which</em> of it does.
     *
     * <p>Only the seat making the choice moves. The chosen texts are handed back to the same caller
     * and resolved in the same context as always, because the options are written from the
     * controller's side: "your opponent discards 2 cards" means the same hand whoever picked it.
     *
     * <p>Kept as its own method rather than a flag on {@link #chooseActions} so that the many tests
     * stubbing the four-argument form keep describing the case they were written for, and an
     * opponent-selects card cannot quietly satisfy one of them.
     */
    java.util.List<String> chooseActionsByOpponent(CardData source, java.util.List<String> actions,
            int selectCount, boolean upTo);

    /**
     * Loads the options a "select N of the M following actions" auto ability declared as it went on
     * the Stack (rule 11.8.10: the player declares which to use then, not when it resolves). The
     * next {@link #chooseActions} or {@link #chooseActionsByOpponent} call returns them, once,
     * instead of asking again. {@code null} clears it.
     */
    void preloadSelectedActions(java.util.List<String> actions);

    /** Whether {@link #preloadSelectedActions} has loaded options the next choice will return. */
    boolean hasPreloadedSelectedActions();

    /**
     * The options {@code source} has taken this turn from its menu of "actions that you have not
     * selected this turn" — 30-032L Roca. Empty when it has taken none.
     */
    java.util.Set<String> menuActionsSelectedThisTurn(CardData source);

    /** Records that {@code source} took {@code actions} from such a menu this turn. */
    void noteMenuActionsSelectedThisTurn(CardData source, java.util.List<String> actions);

  /**
     * Returns the printed power of the Forward most recently discarded as part of resolving the
     * current ability (e.g. Kolka's "you may discard 1 Forward. When you do so … the discarded
     * Forward's power"). Returns {@code 0} when no Forward has been discarded yet in the chain.
     */
    int lastDiscardedForwardPower();

    /**
     * Returns the total printed power of the Forward(s) put into the Break Zone as a cost
     * for the current ability. Returns {@code 0} when no Forward was put into the BZ as a cost.
     */
    int bzCostForwardPower();

    /**
     * The Forward(s) put into the Break Zone as a cost for the current ability, in payment order;
     * empty when none was. The card itself rather than its power, for effects keyed on its cost
     * (11-136S Cloud) or its name (4-094R Magic Pot).
     */
    List<CardData> bzCostForwards();

    /**
     * Suppresses EX Burst triggers for all cards put into any Damage Zone
     * due to this ability's resolution. Cleared automatically at the start of the next ability.
     */
    void suppressExBurstsThisAbility();

    /**
     * Marks the effect being resolved as one whose chosen targets only benefit from it, so an AI
     * controller aims an unqualified selection at its own cards.  No effect on a human's choice.
     */
    void setAiPrefersOwnTargets(boolean preferOwn);

    /**
     * Tells this context how much damage the targets it is about to select will be dealt, so an AI
     * controller can aim the selection at a Character the damage would actually break rather than
     * at one that survives it.  {@code 0} clears the hint.  Advisory, and scoped to this context
     * instance: no effect on a human's choice.
     */
    void setAiDamageTargetHint(int damage);

    /**
     * {@link #setAiDamageTargetHint} for power the targets are about to lose: a Character is broken by
     * it at the same amount, but no other card takes it in its place.
     */
    void setAiPowerLossTargetHint(int powerLoss);

    /**
     * Damage a Forward is to deal another by its power: {@code striker}, {@code boost} stronger than it stands
     * — {@code null} while that is what is being chosen — which is {@code struckBack} by the other's.
     */
    record Fight(ForwardTarget striker, boolean struckBack, int boost) {}

    /**
     * Tells this context that the selection it is about to make is for {@code fight}, so an AI controller picks
     * the striker that wins it most and then the Forward it wins that from. {@code null} clears it. Advisory,
     * and scoped to this context instance: no effect on a human's choice.
     */
    void setAiFight(Fight fight);

    /**
     * Tells this context the printed-cost ceiling that the payoff of the selection it is about to
     * make is gated on — "If its cost is equal to or less than the number of Job Ninja or Card Name
     * Ninja you control, return it to its owner's hand." (11-107C Izayoi) — so an AI controller
     * aims a payoff it wants at a card the gate lets through, and a harm it is forced to aim at
     * its own cards at one the gate skips. {@code -1} clears it. Advisory, and scoped to this
     * context instance: no effect on a human's choice.
     */
    void setAiCostCeiling(int ceiling);

    /**
     * As {@link #setAiCostCeiling}, for a payoff gated on one exact printed cost — "If its cost is X,
     * play it onto the field." (20-067R Ifalna), where X is what the activation paid. {@code -1}
     * clears it.
     */
    default void setAiCostExactly(int cost) {}

    /**
     * As {@link #setAiCostCeiling}, for a payoff that reaches only a pick of at most {@code power} power
     * — "If its power is less than The Crystal Exarch's power, break it." (13-133S). {@code -1} clears it.
     */
    default void setAiPowerCeiling(int power) {}

    /**
     * As {@link #setAiCostCeiling}, for a payoff gated on the picks' printed powers adding up to
     * {@code total} — "If the total of their power is 3000, play them onto the field." (15-012H
     * Faris). {@code -1} clears it.
     */
    default void setAiTotalPower(int total) {}

    /**
     * How many different Elements the picks have to have among them for the effect to pay off (30-021H Gestahlian
     * Empire Cid), or 0 when it asks for none. Advisory, for the AI's own pick.
     */
    default void setAiElementsWanted(int elements) {}

    /** The most CP the controller could produce now, for an AI hint; {@code -1} when not known. */
    default int aiMostCp() { return -1; }

    /**
     * Tells the AI's picker which cards the effect going on the Stack has already chosen to take off
     * the field, so another choice of the same effect is aimed at something else when it can be.
     */
    default void setAiAlreadyRemoving(List<ForwardTarget> targets) {}

    /** How a menu option takes the card it chooses off the field, if it does. */
    enum AiMenuRemoval { NONE, BREAKS, TO_HAND, OTHER }

    /**
     * One option of a select menu that harms the opponent's cards, as the AI weighs and aims it: the
     * choice it opens with — {@code null} for one that hits every Forward the opponent controls — and
     * what it does to the card chosen: {@code damage} dealt to it, {@code powerLoss} taken from it, or
     * {@code removal} outright.
     */
    record AiMenuHit(TargetSpec spec, int damage, int powerLoss, AiMenuRemoval removal) {}

    /**
     * Where the AI aims each of {@code hits}, one entry per hit, so that together they take the most
     * off the opponent's field; {@code null} in place of a hit that is {@code null} or has nothing to
     * reach, or chooses nothing. Empty when the AI is not the one choosing. All of a menu's choices are made before any of
     * its options acts, so no single choice can see what the others will do.
     */
    default List<ForwardTarget> planAiMenuAims(List<AiMenuHit> hits) { return List.of(); }

    /** The card the AI's next choice takes when it may, from {@link #planAiMenuAims}; {@code null} for no plan. */
    default void setAiMenuAim(ForwardTarget target) {}

    /**
     * The next option of a select menu is about to resolve: the choices replayed to it are the ones
     * made for it ({@link StackChoice#optionStart}), whatever the option before it left unread.
     */
    default void beginMenuOption() {}

    /**
     * {@code option} of {@code source}'s select menu chooses next, as the menu goes on the Stack: what a
     * target prompt says it is asking for.
     */
    default void focusOnMenuOption(CardData source, String option) {}

    /** What a "choose …" effect does to a pick that is its controller's own card — see {@link #setAiOwnPick}. */
    enum AiOwnPick {
        /** Nothing the AI's pick among its own cards is steered by. */
        NONE,
        /**
         * Spent for good: broken, put into the Break Zone, removed from the game
         * ({@link ActionResolver#chooseEffectSpendsTarget}). The AI gives up its cheapest
         * ({@link MainWindow#aiCheapestOwnTargets}), and from the opponent takes their dearest.
         */
        SPEND,
        /** Dulled as a price: what it misses least this turn first ({@link MainWindow#aiDullsFirst}). */
        DULL,
        /**
         * Removed and played straight back ({@link ActionResolver#chooseEffectBlinksTarget}). The AI
         * blinks the card whose enters-the-field ability pays off ({@link MainWindow#aiBestOwnBlinkTargets}).
         */
        BLINK,
        /**
         * Returned to its owner's hand (Tidus 7-117C, Luzaf 14-114R). A save for a card the
         * opponent's Stack entry is aimed at, and otherwise a price paid with the cheapest
         * ({@link MainWindow#aiOwnBounceTargets}).
         */
        BOUNCE,
        /**
         * Shielded — "cannot be broken", "the damage becomes 0" (Titan 1-110C, Mist Dragon 9-068H).
         * The AI shields what is threatened, then what is in battle, then its dearest
         * ({@link MainWindow#aiBestOwnShieldTargets}).
         */
        SHIELD,
        /** Activated ("Activate it."): a dull card first ({@link MainWindow#aiBestOwnBuffTargets}). */
        ACTIVATE,
        /**
         * Given power or a keyword ({@link ActionResolver#chooseEffectBenefitsTarget}): what is in
         * battle first, then the strongest ({@link MainWindow#aiBestOwnBuffTargets}).
         */
        BUFF,
        /**
         * Given Haste, alone or with more: an active Forward that entered the field this turn and can
         * attack only with it, then as {@link #BUFF} ({@link MainWindow#aiBestOwnHasteTargets}).
         */
        HASTE,
        /** Let off the 《S》 of its next special ability (17-002L Edgar): one that has a special ability. */
        SPECIAL
    }

    /**
     * Tells this context what the selection it is about to make does to a pick that is the AI
     * controller's own card, and which card's ability is asking: Graff 25-116H's "choose 1 Forward
     * you control. Remove it from the game." spends the pick, Rinoa 6-041L's "… Then, play the
     * removed Forward onto the field dull." blinks it. {@link AiOwnPick#NONE} clears the hint.
     * Advisory, and scoped to this context instance: no effect on a human's choice.
     */
    void setAiOwnPick(AiOwnPick pick, CardData source);

    /**
     * Tells this context the state an opponent's card should be in for the selection it is about to
     * make to change it: {@link CardState#ACTIVE} for a dull (Yazoo 11-040C's "Dull it." does nothing
     * to a card already dull), {@link CardState#DULL} for a lone freeze. {@code null} clears it.
     * Advisory, and scoped to this context instance: no effect on a human's choice.
     */
    void setAiTargetStateHint(CardState preferred);

    /**
     * Ranks the opponent's cards for the selection this context is about to make, highest first:
     * 11-025H Orphan's Doom Counter goes on the card that already holds the most. {@code rank} is
     * handed the context that picks. {@code null} clears it. Advisory: no effect on a human's choice.
     */
    default void setAiTargetOrder(ToIntBiFunction<GameContext, ForwardTarget> rank) {}

    /**
     * Tells this context what a card has to be for the selection it is about to make to do anything to
     * it: dull, for 10-033L Squall's "If it is dull, deal it 8000 damage." {@code met} is handed the
     * context that picks. {@code null} clears it. Advisory: no effect on a human's choice.
     */
    default void setAiPickCondition(BiPredicate<GameContext, ForwardTarget> met) {}

    /**
     * Tells this context that the choice it is about to make is what a search of its deck goes by (12-106R Relm's "with the
     * same name"): {@code finds} says whether, with the first card chosen, the search could take the second. {@code null}
     * clears it. Advisory: no effect on a human's choice.
     */
    default void setAiSearchesByPick(BiPredicate<CardData, CardData> finds) {}

    /**
     * Tells this context that the "up to" choice it is about to make has to take a card for the rest of the effect to
     * happen (26-037H Halone's "Your opponent discards 1 card."), and which cards it takes nothing from, or gives nothing:
     * {@code harmless} is handed the context that picks and the state a card is in. {@code null} clears it. Advisory: no effect on a human's choice.
     */
    default void setAiPickForTheRest(BiPredicate<GameContext, CardState> harmless) {}

    /**
     * Tells this context that the selection of 2 it is about to make harms the first and helps the other —
     * 6-107R Ultimecia's "Dull the first Forward and activate the other." — so the first is wanted from the
     * opponent's side and the other from the chooser's own. Advisory: no effect on a human's choice.
     */
    default void setAiHelpsSecondPick(boolean helps) {}

    /**
     * Tells this context that the effect it is about to choose for does the same to its own card, {@code source},
     * as to the pick — 28-072L Rydia's "Rydia and it gain …" — so another of the chooser's cards is the better
     * pick. {@code null} clears it. Advisory: no effect on a human's choice.
     */
    default void setAiAlsoActsOnSource(CardData source) {}

    /**
     * Tells this context that the selection it is about to make acts on Counters already on its pick
     * ("Select 1 Counter placed on it." — 14-050R Naja Salaheem), so a card with none is a wasted
     * one. Advisory, and scoped to this context instance: no effect on a human's choice.
     */
    default void setAiPicksCounters(boolean onCounters) {}

    /**
     * Tells this context that the selection it is about to make gives its pick {@code element} (12-021R
     * Necron's "Its Element becomes Dark."), which does nothing for a card that has it alone already;
     * {@code null} clears it. Advisory, and scoped to this context instance: no effect on a human's choice.
     */
    default void setAiGivesElement(String element) {}

    /**
     * Tells this context what {@code effectText}, an ability of {@code source}'s with an amount counted off the board
     * ("Deal it 1000 damage for each Backup you control."), comes to for its pick, as {@link #setAiDamageTargetHint} and
     * {@link #setAiPowerLossTargetHint} do for a printed amount. Advisory: no effect on a human's choice.
     */
    default void setAiCountedHarm(String effectText, CardData source) {}

    /**
     * What an AI controller stands to win by having the opponent's Forward at {@code foe} block this turn, {@code source}
     * attacking among others, the Forward activated first where {@code wakesIt}: the more the better. 0 for a human controller.
     */
    default int worthOfMakingBlock(ForwardTarget foe, CardData source, boolean wakesIt) { return 0; }

    /**
     * The fewest of its active Backups of {@code element} ({@code null} for any) an AI controller has to
     * dull, at {@code damageEach}, to break the dearest opposing Forward they can break between them; 0
     * when they can break none. Empty for a human controller, who decides for themselves.
     */
    default OptionalInt aiLeastBackupsToBreak(int damageEach, String element) { return OptionalInt.empty(); }

    /**
     * Caps the next selection an AI controller makes at {@code most} picks; empty leaves it uncapped.
     * Advisory, read by that selection only: no effect on a human's choice.
     */
    default void setAiMostPicks(OptionalInt most) {}

    /**
     * Tells this context that the discard it is about to make pays for {@code effectText}, whose
     * payoff turns on the discarded card — 27-067C Pictomancer's "of the same cost as the discarded
     * card", 18-057C Kolka's "damage equal to the discarded Forward's power" — so an AI controller
     * discards the card that makes the payoff land ({@code AutoAbilityTriggers.discardPlan}) rather
     * than its cheapest. Advisory, read by the next discard only: no effect on a human's choice.
     */
    default void planAiDiscard(String effectText, CardData source) {}

    /**
     * Tells this context that discarding a card of {@code type} next sets off {@code payoff}, an effect of {@code source}'s
     * (20-112C Frimelda), so an AI controller discards one where that has something to act on. Advisory, read by the next
     * discard only: no effect on a human's choice.
     */
    default void planAiDiscardOfType(String type, String payoff, CardData source) {}

    /**
     * Tells this context that the cards chosen next from a Break Zone buy more where {@code kind} answers the same for all of
     * them (21-085H Emperor Gestahl's "of the same card type"); {@code null} from it for a card that never does. Advisory:
     * no effect on a human's choice.
     */
    default void setAiPicksOneKind(Function<CardData, String> kind) {}

    /**
     * Grants {@code source} "EX Bursts of cards put into the Damage Zone due to [source] cannot be
     * used" until the end of the turn (Shadow Lord 12-071R).  Broader than
     * {@link #suppressExBurstsThisAbility}: it follows the card, so every point of player damage
     * credited to it for the rest of the turn — combat or ability — suppresses the revealed
     * card's EX Burst, not just the damage from this one resolution.
     */
    void grantSelfExBurstSuppression(CardData source);

    /**
     * Returns the name of the card most recently discarded by a self-discard effect in the
     * current ability chain, or {@code null} when no card has been discarded yet.
     */
    String lastDiscardedCardName();

    /**
     * Returns every element of the card most recently discarded as a cost payment, or an empty
     * list if no card has been discarded as a cost yet in the current ability chain. A
     * multi-element card (e.g. Water/Fire) reports both, since it counts as a card "of Water
     * Element" <em>and</em> "of Fire Element" for the conditionals that read this.
     */
    List<String> lastDiscardedCostCardElements();

    /**
     * Returns the name of the card most recently discarded as a cost payment in the current ability
     * chain, or {@code null} if none has been. Used by "If the discarded card is a Card Name X"
     * conditionals attached to a cost-discard ability.
     */
    String lastDiscardedCostCardName();

    /**
     * The card discarded to pay the current ability's cost, or {@code null} if none was — 13-026C
     * Tellah's "for each CP required to cast the discarded Summon".
     */
    CardData lastDiscardedCostCard();

    /**
     * Whether the card discarded to pay the current ability's cost was a Summon — 29-107C Seer
     * (FFTA2), whose damage doubles when the discard it paid with was one.
     *
     * <p>Reads the cost payment, not the last discard of any kind: an effect that discarded a card
     * earlier in the same ability must not be mistaken for the cost.
     */
    boolean lastDiscardedCostCardIsSummon();

    /**
     * Returns {@code true} when the card most recently discarded by an effect (not a cost) in the
     * current ability chain is a Multi-Element card. Used by "If the discarded card is a
     * Multi-Element card, …" conditionals attached to a draw/discard effect.
     */
    boolean lastDiscardedCardIsMultiElement();

    /**
     * The card most recently discarded by an effect (not a cost) in the current ability chain, or
     * {@code null} when none has been. For payoffs keyed on the card itself — "search for 1
     * Forward of the same cost as the discarded card" (7-017H Meeth), "of the same card type"
     * (11-125C Alchemist). Check {@link #effectMadeProgress()} first: after a discard that found
     * an empty hand this still names whatever was discarded earlier in the chain.
     */
    CardData lastDiscardedCard();

    /**
     * Whether every card the last "put the top N cards of your deck into the Break Zone" in the
     * current ability chain milled is of {@code element} — a Multi-Element card is of each of its
     * Elements. False when nothing was milled.
     */
    boolean lastMilledAllOfElement(String element);

    /**
     * Every card discarded by an effect (not a cost) since the stack last emptied, oldest first.
     * The list spans abilities, so a reader takes its size before its own discard and looks only
     * at what follows — 13-088H Elle's "If 1 or more discarded cards were Category FFBE".
     */
    List<CardData> cardsDiscardedByEffect();

    /**
     * Returns {@code true} when the card most recently discarded by an effect (not a cost) in the
     * current ability chain belongs to Category {@code category} (either of its two category
     * slots). Used by "If the discarded card is a Category X card, …" conditionals attached to a
     * discard effect — 11-121C Porom, whose draw depends on whether what she discarded was FFIV.
     */
    boolean lastDiscardedCardIsCategory(String category);

    /**
     * Returns the CP cost of the Forward most recently removed from the game by a
     * "remove it from the game" effect in the current ability chain.
     * Returns {@code 0} if no Forward has been removed yet.
     */
    int lastRemovedFromGameCardCost();

    /**
     * Returns the power of the Forward most recently removed from the game by a
     * "remove it from the game" effect in the current ability chain.
     * Returns {@code 0} if no Forward has been removed yet or the card has no power.
     */
    int lastRemovedFromGameCardPower();

    /** Returns the total number of cards permanently removed from the game (both players' RFP zones combined). */
    int countRemovedFromGame();

    /**
     * 13-081H Lightning: chooses up to {@code maxCount} Forwards from the union of the opponent's
     * field and the ability user's own Break Zone, and returns what was picked.
     *
     * <p>Two pools in one choice, which is why it cannot be built from {@code selectCharacters} and
     * {@code selectCharactersFromBreakZone}: the count is shared across both, so "up to 2" may be
     * spent as two from the field, two from the Break Zone, or one of each. Running the two
     * selections in sequence would offer two separate allowances instead.
     *
     * <p>The field half goes through the ordinary eligibility rules — "cannot be chosen" shields
     * and the chosen-by-opponent triggers both apply to it — while the Break Zone half answers to
     * that zone's own protections. Targets come back pointing into the zone each card was picked
     * from, so a caller acts on them with the zone-dispatching primitives.
     */
    List<ForwardTarget> selectForwardsOppFieldOrOwnBreakZone(int maxCount, boolean upTo);

    /**
     * Returns every card {@code source}'s abilities removed from the game to its owner's hand, and
     * forgets the pile — 13-081H Lightning's departure giving back what its arrival took.
     *
     * <p>The owner's hand, not the ability user's: the pile mixes the opponent's Forwards with the
     * user's own Break Zone cards, and each goes home to whoever owns it. That is what separates
     * this from {@link #addCardsRemovedBySourceToHand}, which is written for piles that came off
     * the user's own deck and puts everything in one hand.
     */
    void returnCardsRemovedBySourceToOwnersHands(CardData source);

    /**
     * Dulls all Forwards the opponent controls whose effective power is less than or equal to
     * {@code source}'s current effective power on the field.
     */
    default void dullOpponentForwardsByPowerAtMost(CardData source) {
        int sourcePower = powerOf(source);
        if (sourcePower <= 0) sourcePower = source.power();
        final int sp = sourcePower;
        logEntry(source.name() + " — Dull all opponent Forwards with power ≤ " + sp);
        boolean p1 = isP1();
        int count = p1 ? p2ForwardCount() : p1ForwardCount();
        for (int i = count - 1; i >= 0; i--) {
            ForwardTarget t = new ForwardTarget(!p1, i, ForwardTarget.CardZone.FORWARD);
            int power = effectiveTargetPower(t);
            if (power > 0 && power <= sp) {
                if (p1) dullP2Forward(i); else dullP1Forward(i);
            }
        }
        for (ActingForward af : actingForwards(!p1))
            if (af.power() > 0 && af.power() <= sp) dullTarget(af.slot());
    }

    /**
     * Breaks every Forward on <em>either</em> side whose effective power is strictly less than
     * {@code source}'s current effective power on the field, and reports how many were broken.
     * 14-062L Titan, Lord of Crags.
     *
     * <p>The two-sided sibling of {@link #dullOpponentForwardsByPowerAtMost(CardData)}, and reads
     * the threshold the same way: {@code source}'s power as the field has it, so a boosted Titan
     * sweeps wider, falling back to the printed power when it is not on the field to be read.
     *
     * <p>Strictly less than, so {@code source} never breaks itself — its own power is not less
     * than its own. Breaks highest index first within each side, because breaking one Forward
     * compacts that side's row and would otherwise shift a later target's index.
     *
     * <p>The count is the return value because a card can ask about it: Titan's second sentence
     * turns on how many Forwards this sweep actually put into the Break Zone. It counts the ones
     * that were broken, not the ones that qualified — a Forward with "cannot be broken" is left
     * standing by {@link #breakTarget} and must not be counted toward the payoff.
     *
     * @return the number of Forwards this sweep put into the Break Zone
     */
    default int breakForwardsWithPowerBelow(CardData source) {
        int sourcePower = powerOf(source);
        if (sourcePower <= 0) sourcePower = source.power();
        logEntry(source.name() + " — Break all Forwards with power < " + sourcePower);
        int broken = 0;
        for (boolean side : ActionResolver.controllerFirst(this)) {
            int count = side ? p1ForwardCount() : p2ForwardCount();
            for (int i = count - 1; i >= 0; i--) {
                ForwardTarget t = new ForwardTarget(side, i, ForwardTarget.CardZone.FORWARD);
                int power = effectiveTargetPower(t);
                if (power <= 0 || power >= sourcePower) continue;
                CardData before = side ? p1Forward(i) : p2Forward(i);
                breakTarget(t);
                CardData after = i < (side ? p1ForwardCount() : p2ForwardCount())
                        ? (side ? p1Forward(i) : p2Forward(i)) : null;
                if (after != before) broken++;
            }
            for (ActingForward af : actingForwards(side).reversed()) {
                if (af.power() <= 0 || af.power() >= sourcePower) continue;
                breakTarget(af.slot());
                if (locateOnField(af.card()) == null) broken++;
            }
        }
        return broken;
    }

    /**
     * Replaces every Forward's base power with {@code power} until the end of the turn, on both
     * sides of the table — 15-053H Diabolos's upgraded branch, the corpus's only board-wide form
     * of the single-target {@link #setTargetBasePower(ForwardTarget, int)}.
     *
     * <p>Last slot first within each side, for the reason the single-target followup gives:
     * dropping to the new power can break a Forward outright, and that shifts the index of every
     * Forward above it in the same row. The rows a side's slots come from each stand together.
     */
    default void setAllForwardsBasePower(int power) {
        logEntry("Effect: all Forwards' base power becomes " + power + " until end of turn");
        for (boolean side : ActionResolver.controllerFirst(this)) {
            for (ForwardTarget t : forwardsOf(side).reversed()) setTargetBasePower(t, power);
        }
    }

    /**
     * Pushes a new stack entry for the auto-ability on {@code source} whose trigger matches
     * {@code triggerType} (e.g. {@code "beginning of attack phase"}). Used to retrigger an
     * ability after a conditional self-discard.
     */
    void retriggerAutoAbility(CardData source, String triggerType);

    /**
     * The power of the card at {@code t} as the Forward it is now, a Monster or Backup acting as one
     * included. A resting Monster has its own power; a resting Backup and an empty slot have 0.
     */
    int effectiveTargetPower(ForwardTarget t);

    /**
     * Whether {@code t}'s power currently differs from the value printed on it — "If its power has
     * been increased or decreased" (12-049H Diabolos, the corpus's only printing of the question).
     *
     * <p>Asked as a comparison rather than as a log of what happened, because every way a power
     * can move ends in the same place: a until-end-of-turn boost, a reduction, a permanent boost,
     * a one-shot "its power becomes N", and a continuous field grant all show up as a difference
     * between the effective power and the printed one, and the card does not distinguish them.
     *
     * <p>A primed Forward is measured against the card on top, which is the one whose power is
     * printed on the stack. {@code false} for anything with no printed power to differ from.
     */
    boolean targetPowerHasChanged(ForwardTarget t);

    /**
     * Whether the card at {@code t} has dealt damage to a Forward this turn, in battle or by its
     * ability — 28-028H Shiva's "If it has dealt damage to a Forward this turn, break it." This very
     * card, by identity: one that left the field and came back is a new object with no history.
     */
    boolean targetHasDealtDamageToForwardThisTurn(ForwardTarget t);

    /**
     * Whether the card at {@code t} has blocked this turn — 30-058C Gladiator's "If it blocked a Forward
     * this turn, break it." This very card, by identity, as for
     * {@link #targetHasDealtDamageToForwardThisTurn}.
     */
    boolean targetBlockedForwardThisTurn(ForwardTarget t);

    /**
     * Whether the card at {@code t} entered the field this turn other than from a player's hand —
     * from a deck, a Break Zone, Warp, out of the game, … — 28-064H Cactuar's "If it has entered
     * the field other than from any player's hand this turn, break it."
     */
    boolean targetEnteredOtherThanFromHandThisTurn(ForwardTarget t);

    /**
     * The card currently occupying {@code t}, or {@code null} if the slot is empty. Useful for
     * holding on to a chosen card across an effect that moves it — a target's side and index go
     * stale the moment control of it changes.
     */
    CardData targetCard(ForwardTarget t);

    /**
     * Where {@code card} sits on either field now, by identity, or {@code null} once it has left —
     * the inverse of {@link #targetCard}. For an effect that acts on one chosen card and then
     * another: removing the first shifts the slots behind it, so the second has to be found again
     * (4-114L Raiden's "remove the first Forward from the game, and break the other").
     */
    ForwardTarget locateOnField(CardData card);

    /** True when the ability user currently controls {@code card} (by identity, any field zone). */
    boolean selfControlsCard(CardData card);

    /**
     * Forces the ability-user's opponent to discard {@code count} cards from hand
     * to their Break Zone.  No CP is generated.
     * When P1 is the ability user, P2 AI discards automatically (worst cards first).
     * When P2 is the ability user, P1 is prompted via a selection dialog.
     */
    void forceOpponentDiscard(int count);

    /**
     * Prompts the active player to name 1 of the 4 card types (Forward/Backup/Monster/Summon),
     * then forces the opponent to discard 1 card.  If the discarded card's type matches the
     * named type, the active player draws 1 card.
     * CPU: when naming, picks the type most common in the opponent's hand.
     * CPU: when discarding, prefers a card whose type does NOT match the named type.
     */
    void nameCardTypeOpponentDiscardDrawIfMatch();

    /**
     * Forces the ability-user's opponent to discard {@code count} randomly chosen cards
     * from hand to their Break Zone.  No CP is generated.  Neither player chooses —
     * cards are selected at random.
     */
    void forceOpponentRandomDiscard(int count);

    /**
     * Both players randomly discard {@code count} cards, and each player who turned up a
     * Category {@code category} card among their own then draws {@code draw} — 11-035R Setzer.
     *
     * <p>One method rather than two calls of {@link #forceOpponentRandomDiscard} and its
     * self-discard sibling because the payoff is decided by what each roll produced, and neither
     * of those reports back what it took.
     */
    void eachPlayerRandomDiscardThenCategoryDraw(int count, String category, int draw);

    /**
     * Randomly removes {@code count} cards from the ability-user's opponent's hand and
     * places them in the permanent RFP zone.  Neither player chooses — selected at random.
     */
    void forceOpponentRandomHandRfp(int count);

    /**
     * Randomly takes {@code count} cards from the ability-user's opponent's hand and
     * places them at the bottom of their deck.  Neither player chooses — selected at random.
     */
    void forceOpponentRandomHandToBottomOfDeck(int count);

    /**
     * Reveals the ability-user's opponent's hand, then lets the ability user select
     * {@code count} cards from it to remove from the game permanently.
     * When P1 is the ability user, P1 is shown a dialog with P2's hand.
     * When P2 is the ability user, the AI picks the highest-value cards from P1's hand.
     */
    void selectFromOpponentHandAndRfp(int count);

    /**
     * Reveals the ability-user's opponent's hand, then lets the ability user select {@code count}
     * cards from it for the opponent to discard to their Break Zone.  The discard is forced but
     * the choice is the ability user's, which is what separates this from
     * {@link #forceOpponentDiscard(int)}.
     *
     * <p>{@code eligible} narrows what may be selected — "1 Forward from their hand", "1 card of
     * cost 4 or more" — and is {@code null} when any card qualifies.  {@code eligibleDesc} names
     * that restriction for the log and the selection prompt.  When no card in hand qualifies,
     * nothing is discarded.
     *
     * <p>When P1 is the ability user, P1 is shown a dialog with the qualifying cards from P2's
     * hand.  When P2 is the ability user, the AI picks the highest-cost qualifying card.
     */
    void selectFromOpponentHandAndDiscard(int count, Predicate<CardData> eligible, String eligibleDesc);

    /**
     * The ability-user's opponent reveals {@code revealCount} cards of <em>their own</em> choosing
     * from hand; the ability user then selects 1 of those to be discarded.  (14-035C Don Corneo.)
     *
     * <p>Two players decide, which is what separates this from
     * {@link #selectFromOpponentHandAndDiscard(int, Predicate, String)}.  There the whole hand is
     * exposed and the ability user picks freely from all of it; here the opponent controls what is
     * ever shown, so a well-played hand only ever offers up its three least valuable cards.
     *
     * <p>Hand size is read when this runs, not when the ability was put on the Stack — a response
     * can add cards to the opponent's hand first.  An opponent holding {@code revealCount} cards or
     * fewer is not asked which to reveal, the choice being forced; one holding none reveals
     * nothing and discards nothing.
     */
    void opponentRevealsSelectOneDiscard(int revealCount);

    /**
     * The random sibling of {@link #opponentRevealsSelectOneDiscard(int)}: the ability user's
     * opponent reveals {@code revealCount} cards from hand <em>at random</em> — neither player
     * chooses which — and the ability user then selects 1 of {@code element} among them for the
     * opponent to discard. Thief 8-052C, whose Element is named before anything is revealed.
     *
     * <p>What separates it from its sibling is who controls the offer. There the opponent decides
     * what is ever shown, so a well-played hand only exposes what it can spare; here the hand has
     * no say, and the ability user's risk sits entirely in having had to name the Element blind.
     *
     * <p>A multi-Element card answers to either of its Elements, so a Wind/Water card is a legal
     * pick against a named Wind and against a named Water alike. When nothing revealed matches,
     * nothing is discarded — the reveal still happened and both players have seen it.
     *
     * <p>Hand size is read when this runs, not when the ability went on the Stack, and an
     * opponent holding {@code revealCount} cards or fewer reveals all of them.
     */
    void opponentRandomRevealsSelectElementDiscard(int revealCount, String element);

    /**
     * Reveals the ability-user's opponent's hand, then lets the ability user select up to
     * {@code count} cards to remove from the game <em>until the end of the opponent's next
     * turn</em>, at which point they return to their owner's hand.  The temporary removal is
     * what separates this from {@link #selectFromOpponentHandAndRfp(int)}.
     */
    void selectFromOpponentHandRfpUntilEndOfOpponentTurn(int count);

    /**
     * Reveals the opponent's hand, lets the ability user optionally select 1 card; if one is
     * selected, the opponent discards it and then draws 1 card.
     * (24-046R Leech Bat, 25-042C Zidane — the discard sibling of
     * {@link #revealHandOptPickRfpOpponentDraws()}.)
     */
    void revealHandOptPickDiscardOpponentDraws();

    /**
     * Reveals the opponent's hand, lets the ability user optionally select 1 card to remove from
     * the game permanently; if a card is removed, the opponent then draws 1 card.
     * (19-108L Zidane: "You may select 1 card. If you do so, remove it from the game and your
     * opponent draws 1 card.")
     *
     * <p>{@code eligible} limits what may be selected (11-133S Cait Sith, "other than a Backup");
     * {@code null} means any card. With nothing eligible, nothing is removed and nobody draws.
     */
    void revealHandOptPickRfpOpponentDraws(Predicate<CardData> eligible, String eligibleDesc);

    /**
     * Forces the ability-user's opponent to remove {@code count} cards from their own
     * hand from the game permanently.  The opponent (not the ability user) chooses which.
     * When P1 is the ability user, the P2 AI picks automatically.
     * When P2 is the ability user, P1 is prompted via a selection dialog.
     */
    void forceOpponentHandRfp(int count);

    /**
     * Aemo 23-022R: the ability-user's opponent removes their whole hand from the game face down
     * and takes it back at the end of the turn.
     *
     * <p>Nothing is selected and nothing is lost -- the hand comes back intact -- so what the card
     * actually does is deny its use for the rest of the turn: no blocks paid for out of hand, no
     * discard costs, and every "if your opponent has no cards in their hand" clause satisfied while
     * it lasts. That is why it goes to the removed-from-game zone rather than a private holding
     * area: effects that read that zone should see these cards, and hand size should not.
     *
     * <p>Face down means only that the ability user may not look at them; the owner may, at any
     * time, and the removal is public. {@link GameState#addToPermanentRfpFaceDown} carries that,
     * and the return clears it by taking the cards out of the zone.
     *
     * <p>Scheduled through {@link #addEndOfTurnEffect}, so the hand returns at the end of the turn
     * the ability was used in -- which is the turn it names, the card being usable only on its
     * controller's turn. An opponent holding no cards is left alone.
     */
    void opponentRemovesHandFaceDownUntilEndOfTurn();

    /**
     * Searches the field (both players' forwards, backups, and monsters) for a card
     * matching {@code cardName} and removes the first match from the game permanently.
     */
    void removeNamedCardFromGame(String cardName);

    /**
     * Removes {@code source} — the card whose ability is resolving — from the game, wherever it
     * currently is: the field first, then either Break Zone.
     *
     * <p>The Break Zone half is what the field-only {@link #removeNamedCardFromGame(String)} cannot
     * do, and nine cards need it. "When [Self] is put from the field into the Break Zone, you may
     * remove [Self] from the game" resolves <em>after</em> the card has arrived in the Break Zone,
     * so a field scan finds nothing and logs a warning — 13-138S The Oracle of Light, 14-101R
     * Ultros, 16-067L Aerith, 18-115L Melvien, 23-006R Soulcage, 25-035L Aerith, 26-065L Vanille
     * and 28-060R Angeal all read that way. The field is still searched first because the same
     * sentence is printed on cards whose trigger fires while they are standing.
     *
     * <p>Matched by <em>identity</em>, not by name: {@code CardData} is a record, so a second copy
     * of the same printing is {@code equals()} to this one, and a name scan would happily remove
     * the wrong Ultros — the one still in the Break Zone from an earlier turn rather than the one
     * that just died.
     *
     * <p>Calls {@link #markEffectFizzled()} when the card is nowhere to be found, so a
     * "When you do so, …" payoff hanging off the removal is suppressed rather than paid out for a
     * cost that was never met. That is the half the warning used to hide: progress defaults to
     * true, so the Oracle's revive fired while the Oracle itself stayed in the Break Zone.
     */
    void removeSourceCardFromGame(CardData source);

    /**
     * Removes all cards currently in the opponent's Break Zone from the game permanently, and
     * answers how many that was.
     *
     * <p>The count is what The Demon 20-007L scales its damage by — "Deal it 1000 damage for each
     * card removed by this effect" — and it is reported from here rather than counted by the
     * caller beforehand because this is the only place that knows what the removal actually took.
     * Callers with no use for it ignore it.
     */
    int removeAllOpponentBzFromGame();

    /**
     * Removes every card in <em>both</em> Break Zones from the game permanently — the unqualified
     * "all cards in the Break Zone" of Exdeath 3-100L's Grand Cross, which names no owner because
     * it means the lot.
     *
     * <p>Its own method rather than a flag on {@link #removeAllOpponentBzFromGame}, which is named
     * for the zone it empties and is called by parsers that mean exactly that one.
     */
    void removeAllBreakZonesFromGame();

    /**
     * Has the resolving player name a card type, then removes every card of that type from the
     * opponent's Break Zone — Baron Guardsman 17-072H, the corpus's one printing.
     *
     * <p>One primitive for both halves because the naming is not an effect on its own: nothing
     * else reads the named type, and splitting it would need somewhere to keep the answer between
     * two parsers. {@link #nameCardTypeOpponentDiscardDrawIfMatch} is the same shape for the same
     * reason.
     */
    void nameCardTypeRemoveAllOfTypeFromOppBzFromGame();

    /**
     * Chooses cards in a Break Zone matching the given filters, removes them from the game, and
     * reports how many actually went — "remove up to 3 Job Warring Triad with different names in
     * your Break Zone from the game" (20-008H Kefka).
     *
     * <p>The zone counterpart of the field-only {@link #removeNamedCardFromGame(String)}, which is
     * what this family used to fall to: that one searches the field for a literal name, so every
     * one of these sentences reached it with the whole filter phrase as the "name", found nothing,
     * and logged a warning. A Break Zone card is not on the field and cannot be addressed that way.
     *
     * <p>Removing nothing calls {@link #markEffectFizzled()}, so a "When you do so, …" followup on
     * the same sentence is suppressed rather than paid out for free. That includes a player
     * declining an "up to" selection, which is a legal answer and not progress.
     *
     * <p>Picks are removed highest index first within each side, because removing one card
     * compacts that zone and would otherwise shift a later pick's index.
     *
     * @param maxCount   how many may be taken; {@link Integer#MAX_VALUE} for "all"/"any number"
     * @param upTo       {@code true} when the count is a ceiling the player may come in under
     * @param gate       refuses combinations the text rules out — "with different names",
     *                   "each of a different Element"; {@link PickGate#ANY} when unconstrained
     * @return how many cards this call put out of the game
     */
    /**
     * A copy of the ability controller's removed-from-game zone, Warp cards included. Read before
     * and after a removal to learn which cards it took — 18-074L Gilgamesh's "the number of
     * Elements among removed cards", where {@link #removeCardsFromBreakZoneFromGame} reports only
     * how many.
     */
    List<CardData> ownRemovedFromGame();

    /**
     * {@link #ownRemovedFromGame()} for the opponent's zone — read around 14-127H Zidane's removal
     * from the opponent's hand to learn which card became castable.
     */
    List<CardData> opponentRemovedFromGame();

    int removeCardsFromBreakZoneFromGame(int maxCount, boolean upTo, boolean opponentZone,
            boolean bothZones, String element, int costVal, String costCmp,
            boolean forwards, boolean backups, boolean monsters, boolean summons,
            String jobFilter, String cardNameFilter, String categoryFilter, PickGate gate);

    /**
     * "Choose {@code count} cards in your Break Zone. Remove them from the game." — the unfiltered
     * form, reporting the cards it actually took rather than how many (22-110L Citra, 22-111L
     * Raegen).
     *
     * <p>Both printings follow it with a condition about <em>what</em> was removed — "if all the
     * cards removed by this effect are of the same Element", "if there are 4 or more different
     * Elements among cards removed by this effect" — which the count
     * {@link #removeCardsFromBreakZoneFromGame} returns cannot answer. The removal is otherwise
     * identical, shields and ordering included: it is the same code with the identities kept.
     *
     * <p>A Break Zone holding fewer than {@code count} cards gives up what it has, and the
     * condition is then read over that smaller set — which is what the printed wording says, since
     * it asks about the cards this effect removed and not about {@code count} of them.
     *
     * @return the cards this call put out of the game, in the order they were taken; empty when
     *         nothing was removed, in which case the effect has also been marked fizzled
     */
    List<CardData> chooseCardsInOwnBzRemoveFromGame(int count);

    /**
     * Removes up to {@code maxCount} cards from the Break Zone, drawn from the union of two
     * descriptions — the "remove N &lt;A&gt; in your Break Zone <b>and/or</b> &lt;B&gt; in your
     * Break Zone from the game" shape (29-005L Cloud, 23-117L Chaos).
     *
     * <p>One selection over two pools, not two selections: the count is shared, so Cloud's 3 may
     * be any mix of Fire cards and Category VII cards. A card answering both descriptions is
     * offered once.
     *
     * <p>{@link #removeCardsFromBreakZoneFromGame} cannot express this — its element, Job and
     * Category filters are a conjunction, so asking it for "Fire cards or Category VII cards"
     * gets Fire cards that are <em>also</em> Category VII, a strictly smaller pool that on most
     * boards is empty. That is why the filter parser declined the wording outright rather than
     * half-honouring it, and why this exists.
     *
     * @param first  the first description; its {@code opponentZone} decides whose Break Zone the
     *               prompt names, and both halves are expected to name the same one
     * @param second the second description
     * @param title  the prompt shown to the choosing player
     * @return how many cards this call actually put out of the game
     */
    int removeCardsFromBreakZoneFromGameEitherSpec(TargetSpec first, TargetSpec second,
            int maxCount, boolean upTo, String title);

    /**
     * How many cards, up to {@code maxCount}, one legal selection from the Break Zone can take —
     * asked before a counted removal that is the price of "When/If you do so" (28-097H Vaan's
     * "remove 3 Category MBM Characters …"), which is all N or nothing.
     *
     * <p>Counted the way the AI picks: a first legal run in zone order under {@code gate}. For a
     * distinct-Element gate over multi-Element cards that can come in under the true maximum, which
     * refuses a payable price rather than taking a short one.
     *
     * @param second a second description whose pool is united with {@code first}'s ("and/or" —
     *               29-005L Cloud), or {@code null}
     */
    int breakZoneRemovalCapacity(TargetSpec first, TargetSpec second, int maxCount, PickGate gate);

    /**
     * Searches P1 and P2 permanent RFP zones for a card matching {@code cardName} and places
     * the first match onto its owner's forward zone (triggering entering-field abilities).
     */
    void playNamedFromRfpOntoField(String cardName);

    /**
     * Plays {@code source} itself from its owner's permanent RFP zone onto their field, found by
     * identity. Marks the effect fizzled when that copy is not there.
     *
     * <p>{@link #playNamedFromRfpOntoField} matches by name and looks at P1's zone first, so with a
     * copy removed on each side it can return the wrong one. 16-067L Aerith's "Then, if there are
     * no Reraise Counters on Aerith, play Aerith onto the field" means the Aerith that ticked down.
     */
    void playSourceFromRfpOntoField(CardData source);

    /**
     * {@link #playSourceFromRfpOntoField(CardData)}, entering dull when {@code dull} is set. The
     * second half of a blink, handed the card the first half removed: "Remove it from the game.
     * Then, play the removed Forward onto the field dull." (Rinoa 6-041L), "Remove Lightning from
     * the game. Then, play Lightning onto the field dull." (Lightning 4-115L).
     *
     * <p>Found by identity, so only that card comes back, and only if it is in a removed zone. An LB
     * card never gets there: it leaves the field for the LB deck (rule 15.2.8.4.1), so blinking one
     * takes it off the field and returns nothing — no other removed card in its place.
     */
    void playSourceFromRfpOntoField(CardData source, boolean dull);

    /**
     * Plays {@code source} itself from the ability controller's hand onto their field. Marks the
     * effect fizzled when it is no longer there. 24-070L Lightning's hand ability: "Play Lightning
     * onto the field. You can only use this ability if Lightning is in your hand."
     */
    void playSourceFromHandOntoField(CardData source);

    /**
     * Plays the card named {@code cardName} onto the field from whichever holding zone currently
     * holds it — the RFG zone first, then the controller's Break Zone.
     *
     * <p>"Play [Name] onto the field at the end of the turn." names no zone, and by the time the
     * delayed effect fires the card's whereabouts depend on what put it there: Lightning 16-124H
     * removed itself from the game in the preceding sentence, while Ardyn B-024 triggers on being
     * put into the Break Zone. Logs a warning and does nothing when neither zone holds it.
     */
    void playNamedFromHoldingZoneOntoField(String cardName);

    /**
     * Searches the field for a card matching {@code cardName} and returns it to its owner's hand.
     * P1-zone cards go to P1's hand; P2-zone cards go to P2's hand. If the card is the currently
     * resolving Summon (21-028H Shiva), it returns to its owner's hand instead of the Break Zone.
     */
    void returnNamedCardToOwnersHand(String cardName);

    /**
     * Returns {@code card} to its owner's hand if that very card — by identity, not by name — is
     * on either player's field; does nothing otherwise. Leviathan 18-096C's "if … that Forward is
     * on the field, return that Forward to its owner's hand": a Forward that has since left the
     * field, or another copy of it, must not be the one returned.
     *
     * @return whether the card was found on the field and returned
     */
    boolean returnCardToOwnersHandIfOnField(CardData card);

    /**
     * Searches this player's field, then their Break Zone, for a card matching {@code cardName} and
     * returns it to their hand.
     * If the card is the currently resolving Summon, it returns to hand instead of the Break Zone.
     */
    void returnNamedCardToYourHand(String cardName);

    /**
     * Grants the named card permission to attack once more this turn —
     * clears any "cannot attack" restriction on it for this turn.
     */
    void grantAttackOnceMore(String cardName);

    /** Limits the opponent's attack declarations to {@code max} this turn. */
    void limitOpponentAttackDeclarationsThisTurn(int max);

    /** Prevents the opponent from searching their deck this turn. */
    void setOpponentCannotSearchThisTurn();

    /**
     * Bars the resolving player's opponent from casting anything for the rest of the turn — Vayne
     * 28-117H.
     *
     * <p>Turn-scoped state rather than a field ability, because Vayne states it on his way into the
     * Break Zone: the card is gone before the prohibition takes effect, so there is nothing on the
     * field left to read it off.
     */
    void setOpponentCannotCastThisTurn();

    /**
     * Bars the resolving player from casting anything for the rest of the turn — the price 29-086H
     * Shadow pays for taking two Warp Counters off itself. The self-facing twin of
     * {@link #setOpponentCannotCastThisTurn}, on the same turn-scoped flag.
     */
    void setSelfCannotCastThisTurn();

    /**
     * Makes the resolving player skip the Attack Phase of the turn in progress — the other half of
     * 29-086H Shadow's price, which it pays during Main Phase 1. Spent when that Attack Phase is
     * reached, like the next-turn skips it shares a mark with.
     */
    void skipOwnAttackPhaseThisTurn();

    /**
     * Bars the resolving player's opponent from casting Summons for the rest of the turn -- Sol
     * (FFBE) 18-106H's third modal action.
     *
     * <p>The narrow sibling of {@link #setOpponentCannotCastThisTurn}, and turn-scoped for a
     * different reason: Sol stays on the field while the ban runs, but the ban is stated by a
     * beginning-of-Attack-Phase trigger and lasts the turn, so it is an event's aftermath rather
     * than a property of the card. Reading it off the field would keep it alive on the turns the
     * option was not taken.
     */
    void setOpponentCannotCastSummonsThisTurn();

    /**
     * Arms Alhanalem 18-018R for the rest of the turn: any Character that would enter the field
     * because of a Summon or ability belonging to this player's opponent is removed from the game
     * instead, never arriving and so never firing its "enters the field" ability.
     *
     * <p>A cast is untouched — the sentence names Summons and abilities, and paying a card's cost
     * to put it on the field is neither.
     */
    void setOppFieldEntryRemovedFromGameThisTurn();

    /**
     * Removes the named card from the current Battle — marks it as having escaped so that
     * {@code resolveCombat} skips damage resolution for that pairing.
     * Only meaningful while the card is in Battle (attacking or blocking).
     */
    void removeFromBattle(String cardName);

    /**
     * Grants the ability user one additional turn immediately after the current turn ends.
     * At the end of that extra turn, the ability user loses the game.
     */
    void takeExtraTurnThenLose();

    /** Returns true if any Forward or Backup named {@code name} is anywhere on either player's field. */
    boolean isNamedCardOnField(String name);

    /** Causes the ability user's opponent to lose the game. */
    void causeOpponentToLose();

    /**
     * Schedules {@code effect} to fire at the end of the ability user's next turn
     * (the turn after the current one, not the current turn's end phase).
     */
    void scheduleAtEndOfControllerNextTurn(Consumer<GameContext> effect);

    /**
     * Draws {@code count} cards from the top of the ability user's deck into their hand.
     */
    void drawCards(int count);

    /**
     * Draws {@code count} cards from the top of the opponent's deck into their hand.
     * When P1 is the ability user the opponent is P2, and vice versa.
     */
    void drawCardsForOpponent(int count);

    /**
     * Prompts the ability user to discard {@code count} cards from their hand to
     * their Break Zone.  No CP is generated.
     * When P1 is the ability user, a selection dialog is shown.
     * When P2 is the ability user, the AI discards automatically (worst cards first).
     *
     * <p>Marks the effect fizzled when fewer than {@code count} cards were discarded, so a
     * following "If you do so, …" reads an impossible discard as nothing having happened. The
     * filtered forms — {@link #selfDiscardByType}, {@link #selfDiscardByJob} and
     * {@link #selfDiscardByElement} — have always done this; this one is simply the last to.
     */
    void selfDiscard(int count);

    /**
     * "Discard any number of cards." — offers the ability user their whole hand and answers how
     * many they actually gave up (28-071H Yang, the corpus's only printing).
     *
     * <p>Not {@link #selfDiscard(int)} with a count: that one is told how many must go and reports
     * nothing back, and here the number is the player's to pick and is the whole input to what
     * happens next. Zero is a legal answer — "any number" includes none — and callers whose next
     * clause reads "When you do so, …" should treat it as declining.
     *
     * <p>{@code aiCap} is how many the AI should spend, which the caller works out from what its
     * payoff can actually use: the AI cannot see past this call to know that a sixth discard buys
     * nothing when the opponent controls five Forwards, and left to
     * {@link #selectNumber}'s take-the-maximum convention it would empty its hand for one target.
     * P1 is never held to it — the card lets a human discard as much of their hand as they like.
     *
     * @return how many cards left the hand; 0 when the player declined or held nothing
     */
    int mayDiscardAnyNumberFromHand(int aiCap);

    /**
     * Prompts the active player to choose {@code count} card(s) from their hand and place
     * them at the bottom of their deck. The AI places its worst cards automatically.
     */
    void placeFromHandToBottomOfDeck(int count);

    /**
     * {@link #placeFromHandToBottomOfDeck}, with the top of the deck offered as well: the player
     * chooses {@code count} card(s) from their hand, then for each whether it goes on the top or
     * the bottom — 10-125H Leviathan's "put 1 card from your hand on the top or bottom of your
     * deck". The AI puts its worst cards on the bottom, where it will not draw them again.
     */
    void placeFromHandOnTopOrBottomOfDeck(int count);

    /**
     * Prompts the ability user to place <em>up to</em> {@code max} card(s) from their hand at the
     * bottom of their deck — placing none is a legal choice. The AI cycles its worst cards.
     *
     * @return how many cards were actually placed, for effects that pay out per card returned
     */
    int placeUpToFromHandToBottomOfDeck(int max);

    /**
     * Prompts the ability user to optionally discard exactly 1 card of the given type
     * (e.g. "Summon") from their hand to their Break Zone. No CP is generated.
     * The player may choose to pass (discard nothing). Sets effectMadeProgress only when
     * a card is actually discarded.
     * When P2 is the ability user the AI always passes (never voluntarily discards).
     */
    void selfDiscardByType(String cardType);

    /**
     * The two-branch form of {@link #selfDiscardByType}: offers the same optional discard, then
     * runs {@code ifDiscarded} or {@code ifNot} according to what happened — "You may discard 1
     * card from your hand. If you do so, deal it 7000 damage. If not, deal it 5000 damage."
     * (1-190S Bahamut Fury).
     *
     * <p>{@code cardType} takes the {@code CardFilters.matchesDiscardType} vocabulary, where
     * {@code "card"} means any card. Unlike {@code selfDiscardByType} this does not mark the
     * effect fizzled when nothing is discarded: for these cards declining is not a dead end but
     * the branch {@code ifNot} spells out.
     */
    void mayDiscardCardOfTypeFromHandOrElse(String cardType,
            java.util.function.Consumer<GameContext> ifDiscarded,
            java.util.function.Consumer<GameContext> ifNot);

    /**
     * Discards exactly 1 card matching {@code cardType} from the ability user's hand and runs
     * {@code ifDiscarded} only when one actually went to the Break Zone — "Discard 1 card from
     * your hand. If you do so, deal it 5000 damage." (11-007R Zack).
     *
     * <p>The mandatory sibling of {@link #mayDiscardCardOfTypeFromHandOrElse}: no offer is put to
     * the player, because the printing does not word one. The player still picks which card, and
     * an empty hand is the only way out — which is exactly what "If you do so" is there to cover,
     * so it is the sole reason {@code ifDiscarded} is skipped.
     *
     * <p>Marks the effect fizzled when nothing was discarded: there is no second branch here for a
     * following clause to read, so a failed discard has to read as nothing having happened.
     */
    void discardCardOfTypeFromHandThenIfDidSo(String cardType,
            java.util.function.Consumer<GameContext> ifDiscarded);

    /**
     * Prompts the ability user to discard 1 card with Job {@code jobName} from their hand.
     * Sets effectMadeProgress only when a card is actually discarded.
     * When P2 is the ability user the AI discards the worst eligible card automatically.
     */
    void selfDiscardByJob(String jobName);

    /**
     * Offers the ability user one optional discard of a card with Job {@code jobName}, and marks
     * the effect fizzled when none happens — so a following "When you do so, …" clause does not
     * run. The "you may" spelling of {@link #selfDiscardByJob}.
     *
     * <p>P2's AI takes the offer whenever it holds an eligible card, discarding its worst one.
     * Every printing of this clause pairs it with a payoff worth more than the card
     * ({@code draw 2}, {@code deal 8000}, {@code break a Forward}), so passing would only ever
     * mean the ability does nothing. That matches {@code mayDiscardCardOfTypeFromHandOrElse} and
     * differs from {@code mayDiscardCardNameFromHandOrElse}, where the AI always passes.
     */
    void mayDiscardCardOfJobFromHand(String jobName);

    /**
     * Prompts the ability user to optionally discard 1 card matching the given element
     * (e.g. "Multi-Element") from their hand to the Break Zone. No CP is generated.
     * Sets effectMadeProgress only when a card is actually discarded.
     * When P2 is the ability user the AI discards the worst eligible card automatically.
     */
    void selfDiscardByElement(String element);

    /**
     * Lets the ability user optionally reveal 1 card of {@code element} from their hand
     * (card stays in hand). Sets effectMadeProgress only when a card is actually revealed.
     * P2 AI auto-reveals if an eligible card is available.
     */
    void mayRevealCardByElementFromHand(String element);

    // ---- Special-ability replay offers ------------------------------------------

    /**
     * Offers the player the option to pay 1 CP of {@code element} to replay the ability.
     * Skips the offer if the player has no way to pay. Calls {@code replayAction} if accepted.
     */
    void mayPayToReplayAbility(String element, java.util.function.Consumer<GameContext> replayAction);

    /**
     * Offers the player the option to pay 1 CP of {@code element} to apply an optional effect.
     * Skips the offer if the player has no way to pay. Calls {@code onPay} if the player accepts.
     */
    void mayPayElementCpToEffect(String element, int count,
            java.util.function.Consumer<GameContext> onPay);

    /**
     * {@link #mayPayElementCpToEffect} with {@code generic} CP of any Element on top — 7-018L Lann's
     * "You may pay 《Fire》《Fire》《Fire》《1》. If you do so, …". A separate method rather than a wider
     * signature, so the mock tests naming the three-argument form keep verifying what runs.
     */
    void mayPayElementAndGenericCpToEffect(String element, int count, int generic,
            java.util.function.Consumer<GameContext> onPay);

    /** {@link #mayPayElementCpToEffect} for a cost naming a single CP of {@code element}. */
    default void mayPayElementCpToEffect(String element, java.util.function.Consumer<GameContext> onPay) {
        mayPayElementCpToEffect(element, 1, onPay);
    }

    /**
     * Offers the ability controller's <em>opponent</em> the chance to pay {@code cost} CP in full to
     * prevent a pending action (e.g. Arkasodara: "If your opponent doesn't pay 《3》, break it."). If
     * the opponent declines or cannot pay the full amount, {@code onNotPaid} runs; if they pay in
     * full, it does not. Pay-in-full-or-decline — there is no partial payment that still prevents it.
     */
    void opponentMayPayToPreventAction(int cost, Runnable onNotPaid);

    /**
     * Ardyn 8-068L: offers the ability controller's <em>opponent</em> the option to put 1 Character
     * they control into the Break Zone, and reports whether they took it. The cost is the opponent's
     * to weigh — it buys them something the printing card would rather they not have — so the
     * decision goes to them, not to the controller resolving the ability.
     *
     * <p>{@code forwards} / {@code backups} / {@code monsters} narrow which of their Characters are
     * eligible. With none eligible there is no offer to make and this returns {@code false} without
     * prompting. {@code sourceName} names the printing card in the prompt, so the opponent can see
     * what they are buying.
     *
     * @return {@code true} if a Character was actually put into the Break Zone
     */
    boolean opponentMayBreakOwnCharacter(boolean forwards, boolean backups, boolean monsters,
            String sourceName);

    /**
     * The ability controller's <em>opponent</em> picks {@code count} of their own Characters and
     * hands them back for the effect to act on — the "Your opponent selects N … they control"
     * wording, some forty printings of it.
     *
     * <p>Not {@link #selectCharacters} with {@code opponentOnly}, which is the controller picking
     * from the opponent's board. Three things separate the two, and the card text asks for all
     * three:
     * <ul>
     *   <li><b>Who decides.</b> Comprehensive rule 11.11.5.1 — "the player specified in the card
     *       text makes the required declaration". The text specifies the opponent, and which of
     *       their own Characters they can best afford to lose is theirs to weigh.</li>
     *   <li><b>"Cannot be chosen" does not apply.</b> A select is not a choose (11.3.3, 11.6.5,
     *       11.7.5, 11.8.4, 11.8.9, 11.8.19), and every one of those immunities is printed in terms
     *       of being <em>chosen</em>. Getting past them is what this wording is for.</li>
     *   <li><b>"When … is chosen by your opponent's Summon or ability" does not trigger</b>, for
     *       the same reason and out of the same rule.</li>
     * </ul>
     *
     * @param count  how many they must pick
     * @param upTo   whether they may confirm with fewer — a bare "up to N". Without it they select
     *               min(count, eligible), which is also what "(select as many as possible)" asks
     *               for, with or without "up to" in front of it
     * @param excludeElement Elements the selection may <em>not</em> include — "1 Forward other than
     *               Light or Dark they control" (16-129L Chaos); {@code null} for no exclusion.
     *               Narrows what may be offered rather than what the effect then does: a board of
     *               nothing but excluded Forwards offers nothing, which is not the same as the
     *               opponent handing one over and the effect declining to act on it
     * @param what   names the selection in both players' prompts, e.g. {@code "1 dull Forward"}
     * @return the picks, on the opponent's side of the board; empty when nothing was eligible
     */
    List<ForwardTarget> opponentSelectsOwnCharacters(int count, boolean upTo, String condition,
            String element, String excludeElement, int costVal, String costCmp,
            boolean inclForwards, boolean inclBackups, boolean inclMonsters, String what);

    /**
     * The ability controller's <em>opponent</em> picks {@code count} cards out of their own Break
     * Zone and adds them to their own hand — 12-069H Borghen.
     *
     * <p>The Break Zone counterpart of {@link #opponentSelectsOwnCharacters}, and it is a select
     * for the same reasons: the card names the opponent as the one who decides, and what they can
     * best use back is theirs to weigh. Nothing here is chosen, so no "cannot be chosen" shield
     * and no chosen-by-opponent watcher has anything to say about it.
     *
     * @param what names the selection in both players' prompts, e.g. {@code "1 Forward"}
     */
    void opponentSelectsOwnBreakZoneCardsToHand(int count, boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons, String what);

    /**
     * The ability controller's <em>opponent</em> decides which of {@code chosen} — Forwards of
     * theirs the controller has just chosen — goes to the Break Zone; every other one is returned
     * to its owner's hand. Ramza 13-121R: "choose 2 Forwards opponent controls. Your opponent puts
     * one of the chosen Forwards into the Break Zone and returns the other to its owner's hand."
     *
     * <p>Two players decide, in the shape
     * {@link #chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg} has: the controller names the
     * pair and the opponent says which half of the sentence each one takes. The naming is an
     * ordinary choose and answers to the "cannot be chosen" shields; what the opponent then does
     * is a <em>select</em>, so no shield and no chosen-by-opponent watcher narrows it, exactly as
     * on {@link #opponentSelectsOwnCharacters}.
     *
     * <p>The break is resolved first and the returns are re-located by identity afterwards,
     * because both removals shift the indices of the Forwards behind them. Each half goes through
     * the ordinary primitive, so a Forward that cannot be broken, or cannot be returned to hand by
     * an opponent's effect, is spared by the rule that already covers it rather than by anything
     * here.
     *
     * <p>A single chosen Forward — all the opponent's board could offer — is put into the Break
     * Zone, with nothing left to be "the other". The clauses are applied in the order they are
     * printed, which is the only reading that does not require inventing a second card.
     */
    void opponentSplitsChosenBreakAndReturnToHand(List<ForwardTarget> chosen);

    /**
     * Kefka 7-029H: offers the ability controller's <em>opponent</em> the option to discard
     * {@code count} cards from hand, and reports whether they took it. The card reads "your
     * opponent may discard 2 cards. If he/she doesn't, …" — the discard is the opponent's price
     * for avoiding the consequence, so the decision is theirs.
     *
     * <p>All-or-nothing, like the discard-cost sibling
     * {@link #cancelChosenSelectionUnlessOpponentDiscards(int)}: an opponent holding fewer than
     * {@code count} cards cannot take the offer and is not prompted. {@code sourceName} names the
     * printing card in the prompt so they can see what declining costs them.
     *
     * @return {@code true} if {@code count} cards were actually discarded
     */
    boolean opponentMayDiscardCards(int count, String sourceName);

    /**
     * Yotsuyu 17-041C: "If your opponent doesn't discard 1 card, break it." Offers the ability
     * controller's <em>opponent</em> a discard of exactly {@code count} cards; {@code onNotDiscarded}
     * runs if they decline or hold too few.
     *
     * @param at the cards the pending action is aimed at, which is what the AI weighs the discard
     *           against: it pays for its own cards and never for the other side's
     */
    void opponentMayDiscardToPreventAction(int count, String sourceName, List<ForwardTarget> at,
            Runnable onNotDiscarded);

    /**
     * Offers the <em>turn player</em> the chance to put one Character they control into the Break
     * Zone, and deals them {@code damage} points if they do not — Ardyn 28-002R's toll, collected
     * at the start of every Main Phase 1 on either player's turn.
     *
     * <p>The chooser is the turn player rather than the resolving player's opponent, which is what
     * separates this from {@link #opponentMayBreakOwnCharacter}: on the carrier's own turn the two
     * name opposite seats. A player with no eligible Character has nothing to decide and simply
     * takes the damage.
     */
    void turnPlayerBreaksOwnCharacterOrTakesDamage(boolean forwards, boolean backups, boolean monsters,
            int damage, String sourceName);

    /**
     * Offers the ability user the chance to pay an optional cost that averts a consequence — the
     * "if you don't pay 《…》, [consequence]" wording (Umaro 15-107H, Cecil 15-073H, Leon 28-056C).
     * Exactly one cost form applies. When the player cannot afford it there is no choice to make,
     * so no prompt is shown and {@code onNotPaid} runs straight away; the same happens when they
     * decline or back out of the payment. The AI pays whenever it can afford to.
     *
     * @param cp       generic CP required (《2》), or 0
     * @param element  element whose single CP is required (《Ice》), or {@code null}
     * @param crystals Crystals required (《C》), or 0
     */
    void mayPayCostOrElse(int cp, String element, int crystals, Runnable onNotPaid);

    /**
     * Offers the ability user an optional cost that unlocks an extra effect — the "you may pay
     * 《…》. If you do so, [effect]" wording (Jed 24-096R). The positive-form counterpart of
     * {@link #mayPayCostOrElse}: exactly one cost form applies, and {@code onPay} runs only when
     * the cost is actually paid in full. When the player cannot afford it there is no choice to
     * make, so no prompt is shown and nothing happens.
     *
     * @param cp       generic CP required (《2》), or 0
     * @param element  element whose single CP is required (《Ice》), or {@code null}
     * @param crystals Crystals required (《C》), or 0
     */
    void mayPayCostToEffect(int cp, String element, int crystals,
            java.util.function.Consumer<GameContext> onPay);

    /**
     * As above, with {@code keep} a hand card the payoff needs — the Forward 14-019R Red XIII's
     * payoff plays. The AI will not discard it for the CP, and declines rather than spend it; a
     * human chooses their own payment. {@code null} keeps nothing.
     */
    void mayPayCostToEffect(int cp, String element, int crystals,
            java.util.function.Consumer<GameContext> onPay, CardData keep);

    /**
     * Vincent 2-078R: {@code source} deals no damage for the rest of the battle it is in, and is
     * broken once that battle finishes — whether it was blocked, went unblocked, or survived.
     */
    void breakAfterCombatAndDealNoDamage(CardData source);

    /**
     * Offers the player the option to dull an active card named {@code cardName} to replay
     * the ability. Skips the offer silently if no active card of that name is on the field.
     * Calls {@code replayAction} if the player accepts.
     */
    void mayDullActiveCardToReplayAbility(String cardName, java.util.function.Consumer<GameContext> replayAction);

    /**
     * Offers the player the option to discard a card named {@code cardName} from hand to
     * replay the ability. Skips the offer silently if no such card is in hand.
     * Calls {@code replayAction} if the player accepts.
     */
    void mayDiscardCardNameToReplayAbility(String cardName, java.util.function.Consumer<GameContext> replayAction);

    /**
     * Offers the player the option to discard a card named {@code cardName} from hand, then runs
     * {@code ifDiscarded} or {@code ifNot} according to what happened: "You may discard 1 Card
     * Name Ifrit from your hand. If you do so, deal it 10000 damage. If not, deal it 5000 damage."
     * (5-003C Ifrit).
     *
     * <p>{@code ifNot} runs for every way the discard can fail to happen — no copy in hand, the
     * player declining, the AI passing — because each of them is the card's "if not". Pass a
     * no-op for the printings that end after the "if you do so" sentence; there is deliberately no
     * two-argument convenience overload, since silently having no else branch is what left Ifrit
     * dealing no damage on either branch.
     */
    void mayDiscardCardNameFromHandOrElse(String cardName,
            java.util.function.Consumer<GameContext> ifDiscarded,
            java.util.function.Consumer<GameContext> ifNot);

    /**
     * Prompts the controlling player to optionally put {@code source} into the Break Zone.
     * If the player accepts, the card is put there ({@link #putSourceIntoBreakZone}) and
     * {@code whenDoSo} is executed.
     * P2 AI always passes.
     */
    void mayBreakSourceWhenDoSo(CardData source, java.util.function.Consumer<GameContext> whenDoSo);

    /**
     * Reveals 1 card matching {@code element} from the ability user's hand (the card stays in hand),
     * then draws {@code drawCount} cards. The caller is responsible for any prior "you may" gating;
     * this method assumes the reveal-and-draw will happen. If no qualifying card is in hand, the
     * effect fizzles silently.
     */
    void revealElementCardFromHandDraw(String element, int drawCount);

    /**
     * Offers the ability user the option to carry out {@code effect}.
     * P1 is shown a dialog; P2 AI auto-accepts.
     */
    void playerMayDoEffect(String prompt, java.util.function.Consumer<GameContext> effect);

    /**
     * {@link #playerMayDoEffect} for an effect on cards already chosen — "Deal it 7000 damage?",
     * "Return it to its owner's hand?" — which the CPU weighs by whose they are: an effect on its
     * own card is taken only for a reason (CPUOptional decision 14).
     *
     * @param chosen  the cards the effect would act on
     * @param buys    what doing it buys — the sentence after it, "If you do so, draw 1 card." — or
     *                {@code null} when nothing follows
     */
    default void playerMayDoEffectOn(String prompt, List<ForwardTarget> chosen, String buys,
            java.util.function.Consumer<GameContext> effect) {
        playerMayDoEffect(prompt, effect);
    }

    /**
     * Tells this context that the next {@link #promptYouMay} offers a search whose find is removed
     * from the game to upgrade what happens to cards already chosen — 29-117H Ark's "If you do so,
     * break the chosen Forwards. If not, deal 8000 damage …", 29-116H Madeen's break into a removal —
     * so the CPU pays only where the upgrade changes something and its deck holds a card to pay with
     * (CPUOptional decision 14). Advisory, read by the next prompt only: no effect on a human's
     * answer. A hint rather than a prompt of its own, so a test stubbing {@link #promptYouMay} still
     * answers the question.
     *
     * @param ifDone what happens to {@code chosen} when the search is paid
     * @param ifNot  what happens to them when it is not
     * @param sought the deck card the search would remove
     */
    default void adviseSearchUpgrade(List<ForwardTarget> chosen, String ifDone, String ifNot,
            java.util.function.Predicate<CardData> sought) {}

    /**
     * Tells this context what an enclosing "X. If/When you do so, Y" runs once X is done — so a
     * "you may" inside X ({@link #playerMayDoEffectOn}) can weigh what saying yes buys: 5-067R
     * Miounne's return is worth its draw. {@code null} clears it. Advisory: no effect on a human's
     * answer.
     */
    default void adviseDoSoPayoff(String payoff) {}

    /**
     * Tells this context what the next optional price buys in damage, for the CPU's answer: 4-006L
     * Bahamut's and 5-003C Ifrit's discard ({@code chosen}: the Forward already chosen; {@code ifNot}:
     * what declining deals, 0 for nothing), and the replay offers ("You may pay 《Earth》. When you do
     * so, use this special ability again" — {@code chosen} null, the targets read off
     * {@code chooseText}). The CPU pays only when the damage bought breaks an opposing Forward that
     * declining would not (CPUOptional decision 15). Advisory, read by the next offer only.
     */
    default void adviseOptionalDamage(List<ForwardTarget> chosen, String chooseText, int ifDone, int ifNot) {}

    /**
     * Tells this context that the next optional discard buys something bad for {@code chosen}, for the
     * CPU's answer: 7-040C Yunalesca's Summon, which dulls and Freezes the Forward she chose. The CPU
     * discards only when that is one of its opponent's. Advisory, read by the next offer only.
     */
    default void adviseOptionalHarm(List<ForwardTarget> chosen) {}

    /**
     * Discards all cards from the ability user's hand to their Break Zone.  No CP is generated.
     * No selection dialog is shown — the entire hand is automatically discarded.
     */
    void selfDiscardEntireHand();

    /**
     * Flips {@code amount} cards from the opponent's deck into their damage zone,
     * using the same mechanic as attack-phase damage (EX Burst triggers included).
     * When P1 is the ability user the opponent is P2, and vice versa.
     *
     * @return the points dealt once the ability source's doublers and "becomes N" replacements
     *         have been applied: 0 when its damage is 0 this turn
     */
    int dealDamageToOpponent(int amount);

    /**
     * Fires what answers {@code dealer} having just dealt the opponent damage through an ability
     * that names it as the dealer ("Lyse deals your opponent 1 point of damage"): its own "When
     * [it] deals damage to your opponent" abilities and the watchers on its side, a party's among
     * them while it forms one (rule 15.1.1.9.10). Nothing fires for a dealer that is no longer on
     * the ability user's field.
     */
    void fireDealtDamageToOpponent(CardData dealer);

    /**
     * Flips {@code amount} cards from the ability user's own deck into their damage zone,
     * using the same mechanic as attack-phase damage (EX Burst triggers included).
     * When P1 is the ability user the self is P1, and vice versa.
     */
    void dealDamageToSelf(int amount);

    // ---- Dull effects (used by mass-effect; also available individually) ----

    /** Dulls P1's forward at {@code idx} and refreshes its slot. */
    void dullP1Forward(int idx);

    /** Dulls P2's forward at {@code idx} and refreshes its slot. */
    void dullP2Forward(int idx);

    /** Freezes P1's forward at {@code idx} (blue tint; skips activation next Active Phase). */
    void freezeP1Forward(int idx);

    /** Freezes P2's forward at {@code idx} (blue tint; skips activation next Active Phase). */
    void freezeP2Forward(int idx);

    // ---- Block restrictions -------------------------------------------------

    /** Prevents P1's forward at {@code idx} from being chosen as a blocker this turn. */
    void setP1ForwardCannotBlock(int idx);

    /** Prevents P2's forward at {@code idx} from being chosen as a blocker this turn. */
    void setP2ForwardCannotBlock(int idx);

    /** Finds {@code source} on own forward zone and marks it as unable to be blocked this turn. */
    void setSourceForwardCannotBeBlocked(CardData source);

    /** Marks P1's forward at {@code idx} as unable to be blocked this turn. */
    void setP1ForwardCannotBeBlocked(int idx);

    /** Marks P2's forward at {@code idx} as unable to be blocked this turn. */
    void setP2ForwardCannotBeBlocked(int idx);

    /** Marks P1's forward at {@code idx} as unable to be blocked by Forwards whose cost matches the filter. */
    void setP1ForwardCannotBeBlockedByCost(int idx, int costVal, boolean isMore);

    /** Marks P2's forward at {@code idx} as unable to be blocked by Forwards whose cost matches the filter. */
    void setP2ForwardCannotBeBlockedByCost(int idx, int costVal, boolean isMore);

    /**
     * Grants {@code source} "cannot be blocked by a Forward of cost N or more/less" until end of turn
     * (a temporarily-granted field ability), reusing the per-Forward this-turn block-restriction
     * store. Locates the source by identity on either field; no-op if it isn't on the field.
     */
    void grantSelfCannotBeBlockedByCost(CardData source, int costVal, boolean isMore);

    /**
     * Gives every Forward the ability user controls "cannot be blocked by a Forward of cost N or
     * more/less" until the end of the turn — 23-049C Ninja's replacement clause.
     *
     * <p>The mass form of {@link #grantSelfCannotBeBlockedByCost}, writing the same per-Forward
     * store so a granted restriction is read by exactly the rule that reads a printed one. Applies
     * to the row as it stands: a Forward that arrives later in the turn is not covered, which is
     * what "all the Forwards you control" means at resolution.
     */
    void grantOwnForwardsCannotBeBlockedByCost(int costVal, boolean isMore);

    /**
     * Grants {@code source} "cannot be blocked by a Forward of power N or more/less" until the end
     * of the turn — Iris 12-117R.  The power twin of
     * {@link #grantSelfCannotBeBlockedByCost}: an absolute threshold read against the blocker's
     * effective power, so a pump given to the blocker in response can lift it over the line.
     */
    void grantSelfCannotBeBlockedByPower(CardData source, int powerVal, boolean isMore);

    /**
     * Grants {@code source} "cannot be blocked by a Forward with a power greater than its own"
     * until the end of the turn — Deathgaze 5-063H, who hands it to himself along with the Forward
     * body it restricts.
     *
     * <p>The relative twin of {@link #grantSelfCannotBeBlockedByPower}: no threshold is recorded,
     * because the threshold is the attacker's own effective power at the moment the block is
     * declared. A pump on the attacker widens the restriction and a pump on the blocker beats it,
     * which is the interaction the printed version (Lann 1-027H) is read for too.
     */
    void grantSelfCannotBeBlockedByHigherPower(CardData source);

    /**
     * Grants {@code source} "[Self] cannot block." until end of turn (a temporarily-granted field
     * ability), reusing the per-Forward this-turn block-restriction set that
     * {@link #setP1ForwardCannotBlock(int)} writes. Locates the source by identity on either
     * field; no-op if it isn't on the field.
     */
    void grantSelfCannotBlockUntilEndOfTurn(CardData source);

    /** What an effect bars a chosen card from, or holds it to, in combat; see {@link #limitActingForward}. */
    enum CombatLimit {
        CANNOT_ATTACK, CANNOT_BLOCK, CANNOT_BE_BLOCKED,
        /** Until the end of its controller's next turn, as {@link #setP1ForwardCannotAttackPersistent}. */
        CANNOT_ATTACK_LASTING,
        /** {@link #CANNOT_ATTACK_LASTING}, for blocking. */
        CANNOT_BLOCK_LASTING,
        /** If possible, this turn. */
        MUST_ATTACK, MUST_BLOCK
    }

    /**
     * Lays {@code limits} on the card at {@code t}: a Monster or a Backup acting as a Forward, which
     * "choose 1 Forward. It cannot block this turn." reaches as it does a Forward. The Forward row has
     * the indexed setters above.
     */
    void limitActingForward(ForwardTarget t, CombatLimit... limits);

    /** The Monster and Backup row form of {@link #setP1ForwardCannotBeBlockedByCost}. */
    void limitActingForwardBlockedByCost(ForwardTarget t, int costVal, boolean isMore);

    /**
     * Whether the Forward at {@code t} could still be declared a blocker this turn, were it attacked:
     * active, with nothing barring it from blocking altogether and nothing of the ability user's waiting
     * on the Stack about to. Advisory.
     */
    boolean mayStillBlock(ForwardTarget t);

    /**
     * Grants {@code source} "can attack {@code maxAttacks} times in the same turn" until end of turn
     * (a temporarily-granted field ability). The attack code treats the card as if it printed the
     * permission. Raising an existing allowance wins; grants do not stack into a larger total.
     */
    void grantMaxAttacksUntilEndOfTurn(CardData source, int maxAttacks);

    /**
     * Hands {@code source} the field ability {@code abilityText} until end of turn, for the
     * "[Self] gains '&lt;ability&gt;' until the end of the turn" wording. The text is stored verbatim
     * so the checks that read printed field abilities match it the same way — callers must only
     * grant text those checks actually recognise.
     */
    void grantSelfFieldAbilityUntilEndOfTurn(CardData source, String abilityText);

    /**
     * The chosen-target counterpart of {@link #grantSelfFieldAbilityUntilEndOfTurn}, for the
     * "Choose 1 Forward. It gains '&lt;ability&gt;' until the end of the turn" wording (Dio 26-075C).
     * The grant is keyed to the card instance occupying {@code target}, so it survives the
     * re-indexing that happens when another card leaves the field, and is dropped by the same
     * end-of-turn hook. A target no longer on the field is a no-op.
     */
    void grantFieldAbilityUntilEndOfTurn(ForwardTarget target, String abilityText);

    /**
     * Compels the card at {@code target} to attack once this turn if it can — the turn-scoped
     * counterpart of {@link #grantSelfMustAttackOncePerTurnPermanently}, for the wording that
     * grants the compulsion to a chosen Forward rather than to the card printing it (Azul
     * 23-077H: "it gains "This Forward must attack once per turn if possible."").
     *
     * <p>Not routed through {@link #grantFieldAbilityUntilEndOfTurn}: the must-attack rule is
     * driven off a dedicated set rather than by scanning field-ability text, so granting the
     * clause verbatim would be silently inert.
     *
     * <p>"Once per turn" is satisfied by a single attack, and the compulsion lifts at the end of
     * the turn. A target no longer on the field is a no-op.
     */
    void grantMustAttackOncePerTurnUntilEndOfTurn(ForwardTarget target);

    /**
     * Hands the card at {@code target} an auto ability that outlasts the turn — the target-facing
     * twin of {@link #grantSelfAutoAbilityPermanently}, used by the "It gains "…" (This effect does
     * not end at the end of the turn.)" choose followup (Lich 21-079R).
     *
     * <p>The granted ability belongs to the grantee's controller, so a "your turn" trigger inside
     * it fires on <em>their</em> turns, not the granting player's.
     */
    void grantAutoAbilityPermanently(ForwardTarget target, String abilityText);

    /**
     * Hands the card at {@code target} the auto ability written in {@code abilityText} until the end
     * of the turn — the target-facing twin of {@link #grantSelfAutoAbilityUntilEndOfTurn}, for the
     * "Choose 1 Forward. It gains "…" until the end of the turn." wording (Ninja 12-013C, whose
     * grant is "When this Forward attacks, choose 1 Forward. Deal it 5000 damage.", and Ninja
     * 27-104C's "When this Forward deals damage to your opponent, draw 1 card.").
     *
     * <p>The quotation is stored parsed, not verbatim, so the trigger dispatcher sees the granted
     * ability exactly as it sees a printed one; the self-reference it spells "this Forward" is
     * resolved against the holder by the dispatch sites, not by this call. As with the permanent
     * twin, the ability belongs to the grantee's controller, so a trigger inside it fires on
     * <em>their</em> turns rather than the granting player's.
     *
     * <p>An empty target slot is a no-op, and so is a quotation that parses into no auto ability —
     * callers gate on that ahead of time rather than letting an inert grant be claimed. {@code
     * target} is expected to name a live field position, which is what the selection this follows
     * hands over; like every sibling primitive reading a row by index, it does not survive one that
     * has gone out of range.
     */
    void grantAutoAbilityUntilEndOfTurn(ForwardTarget target, String abilityText);

    /**
     * Adds {@code amount} power and optionally grants {@code traits} to the card at {@code target}
     * for as long as it stays on the field — the target-facing twin of
     * {@link #boostSourceForwardPermanently}, used by the "It gains +N power and "…" (This effect
     * does not end at the end of the turn.)" choose followup (Ellone 27-020R).
     *
     * <p>Additive rather than idempotent: a second application stacks on the first, so a Forward
     * handed the grant twice carries twice the power. That is the whole of what a second copy of
     * the granting card buys, since the permanence means the first grant is still there.
     *
     * <p>Scoped to the Forward row. The permanent power store is only read by the Forward power
     * calculation, so a Backup or Monster target is a no-op rather than a boost that is recorded
     * and never displayed; no printed card grants this outside the Forward row.
     *
     * <p>Respects the same opponent-side power-boost suppression as the end-of-turn
     * {@link #boostTarget}, and is dropped with the other permanent grants when the card leaves
     * the field.
     */
    void boostTargetPermanently(ForwardTarget target, int amount, EnumSet<CardData.Trait> traits);

    /**
     * Hands the card at {@code target} {@code amount} power, {@code traits} and, when the flags are
     * set, immunity to being chosen by {@code warden}'s controller's opponent — for exactly as long
     * as {@code warden} stays on the field. The "As long as [Self] is on the field, it gains …"
     * wording, printed by 16-066R Heretical Knight Garland (+4000 power and Brave) and 15-125R
     * Lunafreya (+2000 power and the cannot-be-chosen clause).
     *
     * <p>Neither an end-of-turn grant nor a permanent one, though it is stored as the latter: the
     * grant survives the end phase, and is withdrawn when the warden leaves rather than when the
     * grantee does. Both departures end it — the grantee's because it loses every granted thing on
     * the way out, the warden's because that is what the card says.
     *
     * <p>Additive, like {@link #boostTargetPermanently}: a second warden granting the same Forward
     * power stacks, and each grant is withdrawn on its own warden's departure.
     *
     * <p>Scoped to the Forward row, for the reason {@link #boostTargetPermanently} is — the
     * permanent power store is only read by the Forward power calculation. Both printings choose a
     * Forward, so nothing is lost.
     */
    void boostTargetWhileWardenOnField(ForwardTarget target, CardData warden, int amount,
            EnumSet<CardData.Trait> traits, boolean shieldFromSummons, boolean shieldFromAbilities);

    /**
     * {@link #boostTargetWhileWardenOnField} with the two roles swapped: {@code source} takes the
     * power and {@code warden} — the Forward the effect just chose — is what sustains it. Chocobo
     * 20-050C's "choose 1 Forward … you control. As long as it is on the field, Chocobo gains
     * +4000 power." is the printing, and the only difference from its sibling is which end of the
     * sentence the grant lands on.
     *
     * <p>Stored in the same place and withdrawn by the same walk, so the chosen Forward's
     * departure ends the boost and {@code source}'s own departure drops it with everything else
     * granted to it. Taking {@code warden} as a target rather than a {@code CardData} is what
     * keeps that exact: the live instance is looked up here, so the grant is keyed to the Forward
     * that was chosen rather than to any copy of that printing.
     *
     * <p>A no-op when {@code source} is not on its controller's Forward row — the wording only
     * reaches here from an enters-the-field trigger, but an effect that removed it in between has
     * nothing left to boost.
     */
    void boostSourceWhileWardenOnField(CardData source, ForwardTarget warden, int amount,
            EnumSet<CardData.Trait> traits);

    /**
     * Grants {@code source} the auto ability written in {@code abilityText} for as long as it stays
     * on the field — the "(This effect does not end at the end of the turn.)" wording, as printed on
     * Odin (XVI) 29-118L / 24-112L's priming payoff.
     *
     * <p>{@code abilityText} is a complete "When … , …" sentence; it is parsed the same way the
     * card's own text is, so the granted trigger fires on exactly the events a printed one would.
     * Returns {@code false} when the text does not parse into any auto ability, leaving the card
     * untouched, so a caller can decline to claim an effect it could not actually apply.
     */
    boolean grantSelfAutoAbilityPermanently(CardData source, String abilityText);

    /**
     * Grants {@code source} the auto ability written in {@code abilityText} until the end of the
     * turn — the turn-scoped twin of {@link #grantSelfAutoAbilityPermanently}, and what the
     * become-a-Forward abilities hand over along with the body: Tonberry 19-097C's "When Tonberry
     * deals damage to a Forward, break it.", and both of The Mandragoras 25-048R's clauses.
     *
     * <p>Written into the same store the permanent form uses, so the trigger dispatcher sees a
     * granted ability exactly as it sees a printed one and needs no notion of how long it lasts.
     * What differs is only the withdrawal, which is scheduled for the end of the turn.
     *
     * <p>Returns {@code false} when the text parses into no auto ability, leaving the card
     * untouched — a caller can then decline rather than claim a grant that would sit inert.
     */
    boolean grantSelfAutoAbilityUntilEndOfTurn(CardData source, String abilityText);

    /**
     * Grants {@code source} "can attack {@code maxAttacks} times in the same turn" for as long as it
     * stays on the field — the outlasts-the-turn counterpart of
     * {@link #grantMaxAttacksUntilEndOfTurn(CardData, int)}.
     */
    void grantMaxAttacksPermanently(CardData source, int maxAttacks);

    /** Marks all opponent Forwards as unable to block Forwards with power inferior to their own this turn. */
    void setOppForwardsCannotBlockInferiorPowerThisTurn();

    /**
     * Bars every Forward of the cost, on either side, from attacking ({@code fromAttacking}) or from blocking
     * for the rest of the turn, those that enter the field later in it included. {@code cost} is -1 for all
     * Forwards; {@code costCmp} is "more", "less" or {@code null} for exactly that cost.
     */
    void barForwardsThisTurn(boolean fromAttacking, int cost, String costCmp);

    /** Sets a global rule this turn: every Forward can only be blocked by a Forward with cost ≤ its own. */
    void setAllForwardsCannotBeBlockedByHigherCostThisTurn();

    /** During this turn, the power of Forwards the opponent controls cannot be increased by Summons or abilities. */
    void setOppFwdPowerBoostSuppressedThisTurn();

    /** Causes all opponent Forwards, those acting as Forwards included, to lose all abilities until end of turn. */
    void oppForwardsLoseAllAbilitiesUntilEndOfTurn();

    /**
     * Silences every Character the opponent controls in the named zones until the end of the turn,
     * skipping any card carrying one of {@code excludedElements} — 2-138L Yuna, "all Characters
     * other than Light and Dark opponent controls lose all their abilities until the end of the
     * turn", and 22-027R Shiva, which prints the same sweep with nothing excluded.
     *
     * <p>Not a widening of {@link #oppForwardsLoseAllAbilitiesUntilEndOfTurn} above, which stays as
     * it is: that one is named by several parsers and by mock-based tests, and changing its arity
     * would break every one of them while buying nothing — a Forward-only sweep is still what those
     * cards print.
     *
     * <p>A card is skipped when <em>any</em> of its Elements is excluded, which is what "other than
     * Light and Dark" means against a multi-Element printing: a Light/Fire Character is a Light
     * Character, so Yuna leaves it alone.
     *
     * @param excludedElements Element names to spare, matched case-insensitively; empty sweeps all
     */
    void opponentCharactersLoseAllAbilitiesUntilEndOfTurn(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, Set<String> excludedElements);

    /**
     * The chosen target loses all its Categories until end of turn (15-108C Dancer): nothing that
     * asks for a Category counts, reaches or chooses it.
     */
    void targetLoseCategoriesUntilEndOfTurn(ForwardTarget t);

    /** Causes the chosen Character, whichever row it is in, to lose all abilities until end of turn. */
    void targetLoseAllAbilitiesUntilEndOfTurn(ForwardTarget t);

    /**
     * Silences the card at {@code t} for as long as it stays on the field — the outlasts-the-turn
     * form printed on 17-128L Maria, so nothing is registered for the end-of-turn sweep. Works on
     * any field zone. The silence ends when the card leaves the field, which is where every
     * continuous effect on a copy ends; a card returning later comes back with its abilities.
     */
    void targetLoseAllAbilitiesPermanently(ForwardTarget t);

    /**
     * Silences the Character at {@code t} for as long as {@code warden} stays on the field —
     * 25-035L Aerith and 20-116R Meliadoul, "As long as [Self] is on the field, it loses all its
     * abilities."
     *
     * <p>Not a duration the turn ends: the pairing is held as state and answered live, so the
     * abilities come back the moment {@code warden} leaves and there is no cleanup to schedule.
     *
     * <p>{@code warden} is matched by identity, never by name. The ability names its own printing,
     * so an opposing card with the same name is a different card and must not keep the silence
     * alive — nor end it.
     */
    void targetLoseAllAbilitiesWhileWardenOnField(ForwardTarget t, CardData warden);

    /**
     * Holds {@code t} out of its controller's Active Phase for as long as {@code warden} is on the
     * field -- Vincent 16-024H's "choose 1 Backup. As long as Vincent is on the field, it does not
     * activate during its controller's Active Phase", and Unei 5-027R's identical sentence.
     *
     * <p>The third warden-held effect, beside
     * {@link #targetLoseAllAbilitiesWhileWardenOnField} and
     * {@link #boostTargetWhileWardenOnField}, and bounded the same way: not a duration in turns but
     * a live query against the warden still standing.
     *
     * <p>Note the phase is the <em>chosen</em> card's controller's, not the warden's. A lock laid
     * on an opponent's Backup bites at the start of the opponent's turn, and the card stays dull
     * through it.
     */
    void targetDoesNotActivateWhileWardenOnField(ForwardTarget t, CardData warden);

    /**
     * Holds {@code source} out of its own controller's Active Phase for as long as {@code warden}
     * is on the field -- Reeve 16-104R, "choose 1 Forward of cost 2 or less in your Break Zone.
     * Play it onto the field. As long as it is on the field, Reeve does not activate during your
     * Active Phase."
     *
     * <p>{@link #targetDoesNotActivateWhileWardenOnField} with the two cards swapped: there the
     * ability's own printing is the warden and the lock lands on a card a choice picked, here the
     * printing is what gets locked and the warden is the Forward it brought back. One pairing
     * serves both, so this is the same live query and the same release the moment {@code warden}
     * leaves -- Reeve is free again as soon as the Forward he paid for is gone.
     *
     * <p>{@code warden} is matched by identity. The card played out of the Break Zone is the
     * instance that lands on the field, so the pairing survives the move; another printing of the
     * same name is a different card and neither sustains the lock nor ends it.
     *
     * <p>Armed only when the play actually happened. A play the board refused leaves the card in
     * the Break Zone, and "as long as it is on the field" is false of a card that never reached it.
     */
    void sourceDoesNotActivateWhileWardenOnField(CardData source, CardData warden);

    /**
     * Holds {@code source} out of its controller's next Active Phase -- "[Self] will not activate
     * during your next Active Phase", the price Kain 1-127H, Barret 20-016R, Lorenzo 17-084C and
     * six other printings pay for an oversized effect.
     *
     * <p>The one-shot beside {@link #targetDoesNotActivateWhileWardenOnField}'s lock: it names the
     * card that printed it rather than one a choice picked, and it is spent by the phase it is
     * charged for rather than lasting while something stands. One phase, once -- a card that pays
     * the price twice before that phase arrives still only sits out one.
     */
    void sourceSkipsNextActivePhase(CardData source);

    /**
     * Makes the ability user's opponent sit out both Main Phases on their next turn — 16-037R
     * Babus, one of the four actions it offers.
     *
     * <p>Their Attack Phase is untouched: the card names the two Main Phases, so a Forward that can
     * attack still may. What is lost is the chance to cast, play a Backup, or use an ability at the
     * points in the turn where that is allowed.
     *
     * <p>A mark rather than an immediate effect. It is spent as each named phase is reached on that
     * turn, so it costs exactly one turn whoever holds priority in between.
     */
    void skipOpponentMainPhasesNextTurn();

    /**
     * Makes the ability user's opponent sit out their Attack Phase on their next turn — 6-127L
     * Hraesvelgr, the first of the three actions it offers. The Main Phases are untouched, so the
     * turn is still theirs to build on; they simply cannot attack in it.
     *
     * <p>Marked and spent exactly as {@link #skipOpponentMainPhasesNextTurn} is.
     */
    void skipOpponentAttackPhaseNextTurn();

    /**
     * Finds the source card on its owner's forward zone and returns it to the bottom of
     * its owner's deck.  Calls {@link #markEffectFizzled()} if the card is not found.
     */
    void putSourceToBottomOfDeck(CardData source);

    /**
     * Finds the source card on its owner's forward zone and returns it to the top of
     * its owner's deck.  Calls {@link #markEffectFizzled()} if the card is not found.
     */
    void putSourceOnTopOfDeck(CardData source);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck.
     * The player plays exactly 1 Card Name {@code cardName} among them onto the field
     * (or the AI auto-selects the first matching card); the remaining cards go to the
     * bottom of the deck in any order.
     */
    void revealTopNPlayNamedOntoFieldRestBottom(int reveal, String cardName);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck.
     * The player plays exactly 1 Card Name {@code cardName} of cost ≤ {@code maxCost} among them
     * onto the field (or the AI auto-selects the first matching card); the remaining cards go to
     * the bottom of the deck in any order.
     */
    void revealTopNPlayNamedWithMaxCostOntoFieldRestBottom(int reveal, String cardName, int maxCost);

    /**
     * The ability user selects 1 card type (Forward/Backup/Monster/Summon), then cards are turned
     * over one at a time from the top of their deck until a card of the selected type is revealed.
     * That card is added to their hand; all other revealed cards are shuffled and returned to the
     * bottom of their deck.
     */
    void flipUntilTypeToHandRestShuffleBottom();

    /**
     * Turns cards over one at a time from the top of the active player's deck until one of
     * {@code elem1} or {@code elem2} Element is revealed. That card is added to their hand; all
     * other revealed cards are shuffled and returned to the bottom of their deck.
     *
     * <p>Running the deck out is not a loss. A player only loses by being unable to draw, and this
     * turns cards over rather than drawing them — so an exhausted deck simply ends the reveal with
     * nothing added to hand, and an already-empty deck reveals nothing at all.
     *
     * <p>A multi-Element card counts if any of its Elements matches.
     */
    void flipUntilElementToHandRestShuffleBottom(String elem1, String elem2);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck.
     * The player plays up to {@code maxPlay} cards matching {@code typeFilter}
     * ("Forward", "Backup", "Monster", or "Character") and the optional {@code categoryFilter}
     * and {@code jobFilter} onto the field for free; all remaining cards go to the bottom of the
     * deck in any order.
     *
     * <p>{@code jobFilter} carries 7-049H Kelger's "Play 1 Job Dawn Warrior among them", which
     * names a Job and no card type at all — the parser passes "Character" for the type there, the
     * widest pool, so the Job does the filtering on its own. Bar-separated for OR, as elsewhere.
     */
    void revealTopNPlayUpToTypeOntoFieldRestBottom(int reveal, int maxPlay, String typeFilter,
            String categoryFilter, String jobFilter, boolean mustPlay);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck. The player plays up to
     * {@code maxPlay} Job {@code job} {@code typeFilter}s among them onto the field for free, so
     * long as their costs add up to {@code totalCost} or less; the rest go to the bottom of the
     * deck in any order. — Warrior of Light 10-065L and Curilla 22-097L.
     *
     * <p>The only member of this family to carry both caps. The sibling above limits how many
     * cards are played, the budget limits what they add up to, and these two cards sit either
     * side of that: Warrior of Light passes {@link Integer#MAX_VALUE} for the count and lets the
     * budget do all the work, while Curilla prints both ("up to 2 ... with a total cost of 4 or
     * less") and needs each of them enforced.
     */
    void revealTopNPlayUpToJobTypeWithTotalCostOntoFieldRestBottom(
            int reveal, int maxPlay, String job, String typeFilter, int totalCost);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck. The player plays one card
     * per entry in {@code types} among them onto the field for free — one Forward, one Backup and
     * one Monster for Mid Previa 26-115H — so long as their costs add up to {@code totalCost} or
     * less; the rest go where {@code rest} says.
     *
     * <p>A quota per card type, not one filter with a count, for the reason {@link RevealQuota}
     * states for its Element siblings: revealing two Forwards and a Backup plays one of each, not
     * two Forwards. Card types are mutually exclusive, so each revealed card answers to exactly one
     * quota and no matching is needed — which is why this takes a plain list of type names rather
     * than that record.
     *
     * <p>{@code types} holds one entry per card allowed, so a type named twice asks for two of it.
     */
    void revealTopNPlayPerTypeQuotaWithTotalCostOntoField(int reveal, List<String> types,
            int totalCost, RevealRest rest);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck. The player plays up to one
     * card per allowance in {@code quotas} among them onto the field for free; the rest go where
     * {@code rest} says. "Play up to 1 Category FFBE Character of cost 2 or less and up to 1
     * Category FFBE Character of cost 4 or less among them onto the field. Then, shuffle the other
     * cards and return them to the bottom of your deck." — Jayden Rundall 30-104H.
     *
     * <p>The play-onto-field sibling of {@link #revealTopAddPerElementQuota}, and like it matched as
     * a whole haul: the allowances overlap, so a card that fills both still spends only one.
     */
    void revealTopNPlayPerQuotaOntoField(int reveal, List<RevealQuota> quotas, RevealRest rest);

    /**
     * <p><b>Unused.</b> Nothing calls this convenience, and a Mockito mock cannot see through it to
     * the method above, so a test that named it would pass against a real context and fail against
     * a mock. Left in step with its delegate rather than trusted.
     */
    default void revealTopNPlayUpToTypeOntoFieldRestBottom(int reveal, int maxPlay, String typeFilter) {
        revealTopNPlayUpToTypeOntoFieldRestBottom(reveal, maxPlay, typeFilter, null, null, false);
    }

    /**
     * Reveals the top {@code reveal} cards. The player may play up to {@code maxPlay} cards
     * matching {@code elements}, {@code typeFilter}, and the {@code costVal}/{@code costCmp} cost
     * filter onto the field for free. The remaining cards go to the bottom of the deck in any order.
     *
     * <p><b>Unused.</b> Nothing calls this convenience, and a Mockito mock cannot see through it to
     * the method below, so a test that named it would pass against a real context and fail against
     * a mock. Left in step with its delegate rather than trusted.
     */
    default void revealTopNPlayUpToElementTypeCostOntoFieldRestBottom(int reveal, int maxPlay, List<String> elements, String typeFilter, int costVal, String costCmp) {
        revealTopNPlayUpToElementTypeCostOntoField(reveal, maxPlay, elements, typeFilter, costVal, costCmp, false, RevealRest.BOTTOM);
    }

    /**
     * As above, but {@code rest} decides where the revealed cards that were not played go.
     * Keeping it a parameter rather than a second effect keeps the reveal, the play and the
     * disposal in one interaction, which is what the card describes.
     *
     * <p>{@code elements} is the element filter, empty meaning "any element". A list rather than a
     * set because it is rendered back to the player as the picker's label, and it is kept in the
     * order the card prints — Prishe 14-128H's "Wind Character or Earth Character" is the only
     * printing here that names two.
     *
     * <p>The cost filter is the {@code costVal}/{@code costCmp} pair the rest of the engine uses
     * (see {@code CardFilters.meetsCostConstraint}), not a bare ceiling: {@code "less"} reads "of
     * cost N or less" and a null {@code costCmp} reads an exact "of cost N" — 16-070L Kirin's
     * "Play 1 Forward of cost 4" and 21-121L Warrior of Light's "up to 2 Characters of cost 3",
     * the only two printings here that name a cost without "or less". A ceiling would have let
     * either play something cheaper than the card allows.
     */
    void revealTopNPlayUpToElementTypeCostOntoField(int reveal, int maxPlay, List<String> elements,
            String typeFilter, int costVal, String costCmp, boolean mustPlay, RevealRest rest);

    /**
     * Reveals the top {@code reveal} cards. The player may play up to {@code maxPlay} cards
     * matching Card Name {@code cardName} OR Job {@code job}, with cost &le; {@code maxCost},
     * onto the field for free. The remaining cards go to the bottom of the deck in any order.
     */
    void revealTopNPlayUpToNamedOrJobWithMaxCostOntoFieldRestBottom(
            int reveal, int maxPlay, String cardName, String job, int maxCost);

    /**
     * Reveals the top {@code reveal} cards. The player plays exactly one of them onto the field
     * for free, satisfying <em>either</em> {@code typeFilter} at cost &le; {@code typeMaxCost}
     * (excluding Multi-Element cards when {@code excludeMultiElement}) <em>or</em> Card Name
     * {@code cardName} at cost &le; {@code nameMaxCost}. The rest go to the bottom of the deck in
     * any order.  (Syldra 29-101H.)
     *
     * <p>Unlike {@link #revealTopNPlayUpToNamedOrJobWithMaxCostOntoFieldRestBottom} the two
     * alternatives carry separate ceilings, so the named branch reaches costs the type branch
     * cannot — which is the whole point of printing it as a second alternative.
     */
    void revealTopNPlayTypeCostOrNamedCostOntoFieldRestBottom(int reveal, String typeFilter,
            int typeMaxCost, boolean excludeMultiElement, String cardName, int nameMaxCost);

    /**
     * Reveals the top {@code reveal} cards. The player either takes the {@code hand} branch or the
     * {@code field} branch — adding cards it accepts to their hand, or playing cards it accepts
     * onto the field for free. Only one branch fires; the rest of the revealed cards go where
     * {@code rest} says.
     *
     * <p>Serah 17-031L, Garuda (XVI) 29-046L and Yuri 16-061R. Each branch is a
     * {@link RevealBranch} rather than a count and a type, because between the three printings
     * every filter this engine has — type, Element, Job and cost — turns up on one side or the
     * other, and Yuri's hand side names none of them at all.
     */
    void revealTopNAddToHandOrPlayOntoField(int reveal, RevealBranch hand, RevealBranch field,
            RevealRest rest);

    /**
     * The "and" form of {@link #revealTopNAddToHandOrPlayOntoField}: both branches are taken, each
     * on its own card — "Play up to 1 … among them onto the field, add up to 1 … among them to your
     * hand, and return the other cards to the bottom of your deck in any order." (26-002R Ayame).
     */
    void revealTopNPlayOntoFieldAndAddToHand(int reveal, RevealBranch field, RevealBranch hand,
            RevealRest rest);

    /** Returns {@code true} if the specific element CP was included in the payment for the most recently cast card. */
    boolean wasElementCpPaid(String element);

    /** Requires P1's forward at {@code idx} to block this turn if it is eligible to do so. */
    void setP1ForwardMustBlock(int idx);

    /** Requires P2's forward at {@code idx} to block this turn if it is eligible to do so. */
    void setP2ForwardMustBlock(int idx);

    // ---- Return to deck -----------------------------------------------------

    /**
     * Prompts the active player to choose whether {@code cardName} should be placed on top
     * or at the bottom of the deck.
     *
     * @return {@code true} if the player chose "Top", {@code false} for "Bottom"
     */
    boolean askTopOrBottom(String cardName);

    /**
     * Shows a number-picker dialog and returns the chosen value.
     *
     * @param min    minimum selectable value (inclusive)
     * @param max    maximum selectable value (inclusive)
     * @param prompt label text displayed above the picker (e.g. "Select a number:" or
     *               "Opponent selects a number:")
     */
    int selectNumber(int min, int max, String prompt);

    /** What a number about to be selected is compared with — see {@link #adviseNumberUse}. */
    enum NumberUse {
        /** The cost of the Forwards an effect will hit, on both sides of the field. */
        COST_OF_ALL_FORWARDS,
        /** The cost of the Forwards an effect will hit, the opponent's only. */
        COST_OF_OPPONENT_FORWARDS,
        /** The cost of the top card of the resolving player's own deck. */
        COST_OF_OWN_DECK_TOP
    }

    /**
     * Tells this context what the next {@link #selectNumber} is for, so the CPU can name a number
     * that does something. Spent by that selection; without it the CPU answers the maximum.
     * Advisory: no effect on a human's answer.
     */
    default void adviseNumberUse(NumberUse use) {}

    /**
     * Tells this context the number an AI controller answers the next {@link #selectNumber} with, as near as its range
     * allows; empty leaves it to answer as it would. Advisory: no effect on a human's answer.
     */
    default void adviseNumber(OptionalInt number) {}

    /**
     * How many of the opponent's cards {@code effectText}, a "choose …" of {@code source}'s that damages or dulls what it
     * chooses, would break, or hold down where they are not held already. Empty for a human controller, or any other effect.
     */
    default OptionalInt aiOpposingWorthHarming(String effectText, CardData source) { return OptionalInt.empty(); }

    /**
     * Tells this context that the next {@link #selectElement} names the Forwards an effect will
     * damage (The Demon 20-007L), so the CPU names an Element its opponent has. Spent by that
     * selection; no effect on a human's answer.
     */
    default void adviseElementHurtsForwards() {}

    /** {@link #adviseElementHurtsForwards()}, by this much damage to each of them. */
    default void adviseElementHurtsForwards(int damage) { adviseElementHurtsForwards(); }

    /**
     * Tells this context that the next named Element is only ever read against the opponent's
     * Forwards (17-133S Scarmiglione hits Forwards of it for double), so the CPU names the one most
     * of them have without counting its own. Spent and advisory as
     * {@link #adviseElementHurtsForwards} is.
     */
    default void adviseElementOfOpposingForwards() {}

    /**
     * Tells this context that the next named Element is one its card is kept safe from this turn
     * (10-129L Hein, Rubicante), so the CPU names that of the opponent's newest entry on the Stack,
     * or failing one, what most of their Forwards have. Spent and advisory as
     * {@link #adviseElementHurtsForwards} is.
     */
    default void adviseElementToShieldFrom() {}

    /**
     * Tells this context that the next named Element is the one the CPU's own Forwards are to share
     * with {@code source} (11-128H Princess Sarah lifts the Forwards of her Element), so the CPU names
     * the one most of its other Forwards have. Spent and advisory as {@link #adviseElementHurtsForwards} is.
     */
    default void adviseElementOfOwnForwards(CardData source) {}

    /**
     * The resolving player's opponent picks a number in {@code [min, max]} — the second half of
     * "Select 1 number. Your opponent selects 1 number." (3-112H Exodus, the Judge-Sal). Asked of
     * whoever holds that seat: the local human, the CPU, or the remote player.
     *
     * <p>The CPU answers with the cost most common among the resolving player's Forwards — the
     * number that breaks the most of theirs.
     */
    int opponentSelectsNumber(int min, int max, String prompt);

    /**
     * Shows a power-amount picker: values 0, 1000, 2000 … {@code maxAmount} in steps of 1000.
     * Displays a 5-digit value label with ▲ / ▼ buttons and an OK button; defaults to
     * {@code maxAmount}.  Returns the chosen amount.
     */
    int selectPowerAmount(int maxAmount, String prompt);

    /**
     * Tells this context that the amount it is about to be asked for ({@link #selectPowerAmount}) is power the card at
     * {@code target} loses along with one of the chooser's own, so no more than breaks it is wanted. Advisory, read by that
     * question only: no effect on a human's choice.
     */
    default void setAiLossAimedAt(ForwardTarget target) {}

    /** Prompts the player to divide {@code damage} among {@code cards} (multiples of 1000); returns the chosen per-card allocation, parallel to {@code cards}. */
    List<Integer> divideDamageAmount(int damage, String prompt, List<CardData> cards);

    /** Removes P1's forward at {@code idx} from the field and adds it to P1's hand. */
    void returnP1ForwardToHand(int idx);

    /** Removes P2's forward at {@code idx} from the field and adds it to P2's hand. */
    void returnP2ForwardToHand(int idx);

    /** Removes P1's forward at {@code idx} from the field and places it at the bottom of P1's deck. */
    void returnP1ForwardToDeckBottom(int idx);

    /** Removes P2's forward at {@code idx} from the field and places it at the bottom of P2's deck. */
    void returnP2ForwardToDeckBottom(int idx);

    /**
     * Moves {@code t}, a card in a Break Zone, to the top of the ability user's deck.
     * Mirrors {@link #addTargetToHand(ForwardTarget)}: the target names the Break Zone the card
     * is taken from, while the destination deck is the ability user's, matching the card text
     * this serves ("Put it on top of <em>your</em> deck").
     *
     * <p>Callers moving more than one card must supply the targets in descending index order —
     * see {@code ActionResolver.sortedByIdxDesc} — since each removal shifts the ones after it.
     */
    void putBreakZoneTargetOnTopOfDeck(ForwardTarget t);

    /**
     * Moves {@code t}, a card in a Break Zone, to the bottom of its owner's deck: a Break Zone holds
     * its player's own cards, so that is also "your deck" for one in yours.
     *
     * <p>Callers moving more than one card must supply the targets in descending index order —
     * see {@code ActionResolver.sortedByIdxDesc} — since each removal shifts the ones after it.
     */
    void putBreakZoneTargetOnBottomOfDeck(ForwardTarget t);

    /** Removes P1's forward at {@code idx} from the field and places it on top of P1's deck. */
    void returnP1ForwardToDeckTop(int idx);

    /** Removes P2's forward at {@code idx} from the field and places it on top of P2's deck. */
    void returnP2ForwardToDeckTop(int idx);

    /**
     * Removes the Backup or Monster at {@code t} from the field and puts it on the top, or with
     * {@code toBottom} the bottom, of its owner's deck — 22-122L Tidus's "Choose 1 Backup. Put it
     * on top of its owner's deck." The Forward row has {@link #returnP1ForwardToDeckTop}.
     */
    void putSupportTargetOnDeck(ForwardTarget t, boolean toBottom);

    /** {@link #putSupportTargetOnDeck}, beneath the top {@code position} cards of that deck. */
    void putSupportTargetUnderDeckTop(ForwardTarget t, int position);

    /** Removes P1's forward at {@code idx} from the field and places it {@code position} cards from the top of P1's deck. */
    void returnP1ForwardUnderDeckTop(int idx, int position);

    /** Removes P2's forward at {@code idx} from the field and places it {@code position} cards from the top of P2's deck. */
    void returnP2ForwardUnderDeckTop(int idx, int position);

    /**
     * Searches P1's deck for a card matching the given filters, prompts the player to choose one,
     * moves it to the specified destination, then shuffles the deck.
     *
     * @param inclForwards   include Forwards as eligible search hits
     * @param inclBackups    include Backups as eligible search hits
     * @param inclMonsters   include Monsters as eligible search hits
     * @param inclSummons    include Summons as eligible search hits
     * @param costVal        CP cost filter; {@code -1} = no filter
     * @param costCmp        {@code "less"}, {@code "more"}, or {@code null} for exact
     * @param cardNameFilter exact card name to search for; {@code null} = any
     * @param jobFilter      bar-separated job name(s) to match; {@code null} = any
     * @param categoryFilter category substring to match; {@code null} = any
     * @param elementFilter  bar-separated element(s) — card must contain at least one; {@code null} = any
     * @param excludeName    exact card name to exclude from results; {@code null} = no exclusion
     * @param destination    {@code "hand"} — add to hand, {@code "field"} — play onto field,
     *                       {@code "deckTop"} — place on top of deck,
     *                       {@code "underTop"} — place second from top of deck,
     *                       {@code "breakZone"} — put into the Break Zone,
     *                       {@code "removedFromGame"} — remove it from the game
     * @param requireTrait   keyword the card must carry — the "1 Forward <b>with Brave</b>" /
     *                       "1 card <b>with Warp</b>" phrase; {@code null} = no keyword required
     * @return whether a card was actually found, chosen and moved. False covers all three ways a
     *         search can come up empty — blocked this turn, no match in the deck, or the player
     *         looked and picked nothing — which is what "If you do so, … If not, …" branches on
     *         (29-117H Ark). Callers that only search may ignore it.
     */
    boolean searchDeckForCard(boolean inclForwards, boolean inclBackups, boolean inclMonsters, boolean inclSummons,
            int costVal, String costCmp, String cardNameFilter, String jobFilter,
            String categoryFilter, String elementFilter, String excludeName, String excludeElem,
            String destination, int count, boolean entersDull, CardData.Trait requireTrait);

    /**
     * As {@link #searchDeckForCard}, returning the cards the search actually moved rather than
     * whether it moved any — for a followup that asks what was found: 29-093L Meia's "search for
     * 1 Category MOBIUS Character and add it to your hand. <b>If it is a Card Name Wol</b>, also
     * gain 《C》." Empty when the search came up empty in any of the three ways.
     */
    List<CardData> searchDeckForCardCollecting(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons,
            int costVal, String costCmp, String cardNameFilter, String jobFilter,
            String categoryFilter, String elementFilter, String excludeName, String excludeElem,
            String destination, int count, boolean entersDull, CardData.Trait requireTrait);

    /**
     * As {@link #searchDeckForCard}, with the two riders a multi-card search can print.
     *
     * <p>{@code gate} is the constraint on which cards may be taken <em>together</em> — "with
     * different names" (23-008H Zidane), "each of a different Element" (1-135L Golbez). It binds
     * the selection, not the pool: every match is still offered, and it is taking a second card of
     * a spoken-for name or Element that is illegal.
     *
     * <p>{@code suppressAutoAbilities} is "Their auto-abilities will not trigger" — every card this
     * search puts onto the field arrives silent, not just the first of them.
     *
     * <p>{@code maxTotalCost} is "with a total cost of N or less" (29-057L Luso), an allowance
     * spent across the picks together rather than a filter on any one of them; {@code -1} for the
     * searches that name no such cap. Distinct from {@code costVal}, which narrows the pool.
     *
     * <p>{@code exactCount} is a search for exactly {@code count} under its gate ("search for 2 …
     * with different names"), which finds that many or nothing: 24-111H Lucio's FAQ, and 12-033R
     * Snow's printed "(Snow cannot search for 1 card)". An "up to" search takes what it can.
     */
    boolean searchDeckForCardWithRiders(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons,
            int costVal, String costCmp, String cardNameFilter, String jobFilter,
            String categoryFilter, String elementFilter, String excludeName, String excludeElem,
            String destination, int count, boolean entersDull, CardData.Trait requireTrait,
            PickGate gate, boolean suppressAutoAbilities, int maxTotalCost, boolean exactCount);

    /**
     * As {@link #searchDeckForCard}, but requiring the name <em>and</em> the job together —
     * "Card Name Cecil with Job Paladin" (20-075L, 28-032H; 4-054L Onion Knight with Job Sage).
     *
     * <p>Its own method rather than a flag on the search above, whose sixteen arguments are passed
     * at some thirty call sites for the sake of one printed phrase. The ordinary search reads two
     * filled identity filters as alternatives, which is right for the thirty-odd "Job X or Card
     * Name X" printings and wrong for this one: it would fetch any Cecil, or any Paladin.
     *
     * <p>Takes no category filter — no printing combines "with Job" with one.
     *
     * @return whether a card was found, chosen and moved, as {@link #searchDeckForCard} does
     */
    /**
     * As {@link #searchDeckForCard}, with a power threshold as well as a cost one — "search for
     * 1 Fire Forward of cost 2 or less <b>and of power 5000 or less</b>" (29-005L Cloud).
     *
     * <p>Reads the printed power: a card in the deck is not on the field, so nothing is boosting
     * it. Pass {@code powerVal} {@code -1} for no threshold.
     *
     * @param powerCmp {@code "less"} or {@code "more"} — both inclusive of {@code powerVal}
     */
    boolean searchDeckForCardWithPower(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons,
            int costVal, String costCmp, int powerVal, String powerCmp,
            String cardNameFilter, String jobFilter, String categoryFilter,
            String elementFilter, String excludeName, String excludeElem,
            String destination, int count, boolean entersDull, CardData.Trait requireTrait);

    boolean searchDeckForNamedCardWithJob(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons,
            int costVal, String costCmp, String cardNameFilter, String jobFilter,
            String elementFilter, String excludeName, String excludeElem,
            String destination, int count, boolean entersDull, CardData.Trait requireTrait);

    /**
     * As {@link #searchDeckForCard}, for a card of {@code jobFilter} that is also of
     * {@code categoryFilter} — 11-058H Bel Dat's "1 Job Standard Unit Category FFCC Forward".
     */
    boolean searchDeckForJobInCategory(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons,
            int costVal, String costCmp, String jobFilter, String categoryFilter,
            String elementFilter, String excludeName, String excludeElem,
            String destination, int count, boolean entersDull, CardData.Trait requireTrait);

    /**
     * Searches for a card named {@code cardName}, of any type, or a card of one of the included types
     * — 11-053H Doned's "1 Card Name Marche or Monster".
     */
    boolean searchDeckForNamedCardOrType(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters, boolean inclSummons, int costVal, String costCmp,
            String cardName, String destination, int count);

    /**
     * Searches the deck for up to 1 card with {@code jobFilter} job and up to 1 card of {@code typeName} type
     * that don't share any element, adding the selected cards to the active player's hand.
     */
    void searchDeckJobAndTypeDontShareElements(String jobFilter, String typeName);

    /**
     * Searches the deck and adds 2 cards to the active player's hand — the player chooses one of:
     * 2 {@code element} Characters, 2 Category {@code category} Characters, or 1 of each.
     * The two chosen cards must have different costs.
     */
    void searchDeckElementOrCategoryCharsDifferentCost(String element, String category);

    /**
     * Searches the deck and adds up to {@code count} {@code element} Summons to the active
     * player's hand. The chosen Summons must each have a different cost.
     */
    void searchDeckNElementSummonsDifferentCost(int count, String element);

    /**
     * Moves all cards matching {@code cardName} from the active player's Break Zone onto the
     * field, entering dull if {@code dull} is true.
     */
    void playAllByNameFromOwnBreakZoneDull(String cardName, boolean dull);

    /**
     * Moves {@code source} itself out of the active player's Break Zone and back onto the field,
     * entering dull if {@code dull} is true — Calbrena 5-079H, "When Calbrena is put from the field
     * into the Break Zone, return Calbrena to the field dull."
     *
     * <p>By identity, which is the whole difference from
     * {@link #playAllByNameFromOwnBreakZoneDull}: the sentence is a leaves-field trigger and means
     * the copy that just died, so a second one already sitting in the Break Zone stays there. That
     * one answers a different question — "every card of this name" — and returning the pile would
     * be strictly more than the card prints.
     *
     * <p>Dull is honoured on whatever row the card lands on. Calbrena is a Monster that spent the
     * turn as a Forward, and comes back the Monster it is.
     *
     * <p>A no-op when {@code source} is not in that Break Zone — the trigger can fire for a card
     * some other effect has already moved on.
     *
     * @return whether it entered the field
     */
    boolean returnSourceFromBreakZoneToField(CardData source, boolean dull);

    /**
     * Moves {@code source} itself from its owner's Break Zone into its owner's hand — 12-074H
     * Argy's "add Argy to your hand at the end of the turn". By identity, so a second copy stays;
     * a no-op when the card has already left the Break Zone.
     */
    void returnSourceFromBreakZoneToHand(CardData source);

    /**
     * Moves {@code source} itself out of the active player's Break Zone and onto the <em>other</em>
     * player's field — Kain 13-073H, "play Kain from your Break Zone onto your opponent's field".
     *
     * <p>The side is the only difference from {@link #returnSourceFromBreakZoneToField}, and it is
     * a separate method rather than a flag on that one because widening a primitive's signature
     * silently rots every mock-based test that named the old arity. Everything else is shared: the
     * card is found by identity, so a twin already in the Break Zone stays there, and it is a no-op
     * when the trigger fires for a copy something else has already moved on.
     *
     * <p>Ownership does not move with control. The card goes to its opponent's row to be used by
     * them, and the identity map still calls it the original owner's — so when it leaves that field
     * it goes back to the Break Zone it came out of, which is what the rules say.
     *
     * <p>It is a play, so the card enters the field and its enters-the-field abilities fire. Kain's
     * own is gated on entering from hand and correctly stays quiet.
     */
    void playSourceFromBreakZoneOntoOpponentField(CardData source);

    /** Removes P1's backup at {@code idx} from the field and adds it to P1's hand. */
    void returnP1BackupToHand(int idx);

    /** Removes P2's backup at {@code idx} from the field and adds it to P2's hand. */
    void returnP2BackupToHand(int idx);

    /** Removes P1's monster at {@code idx} from the field and adds it to P1's hand. */
    void returnP1MonsterToHand(int idx);

    /** Removes P2's monster at {@code idx} from the field and adds it to P2's hand. */
    void returnP2MonsterToHand(int idx);

    // ---- Attack restrictions ------------------------------------------------

    /** Prevents P1's forward at {@code idx} from attacking this turn. */
    void setP1ForwardCannotAttack(int idx);

    /** Prevents P2's forward at {@code idx} from attacking this turn. */
    void setP2ForwardCannotAttack(int idx);

    /** Requires P1's forward at {@code idx} to attack this turn if it is eligible to do so. */
    void setP1ForwardMustAttack(int idx);

    /** Requires P2's forward at {@code idx} to attack this turn if it is eligible to do so. */
    void setP2ForwardMustAttack(int idx);

    /**
     * Prevents P1's forward at {@code idx} from attacking until the end of P1's turn (survives
     * P2's end-phase clearing, cleared at P1's end phase) — 7-061H Wind Drake. Blocking is left
     * alone, which is the whole difference from
     * {@link #setP1ForwardCannotAttackOrBlockPersistent}.
     */
    void setP1ForwardCannotAttackPersistent(int idx);

    /**
     * Prevents P2's forward at {@code idx} from attacking until the end of P2's turn (survives
     * P1's end-phase clearing, cleared at P2's end phase) — 7-061H Wind Drake.
     */
    void setP2ForwardCannotAttackPersistent(int idx);

    /**
     * Prevents P1's forward at {@code idx} from attacking or blocking until the end of P1's turn
     * (survives P2's end-phase clearing, cleared at P1's end phase).
     */
    void setP1ForwardCannotAttackOrBlockPersistent(int idx);

    /**
     * Prevents P2's forward at {@code idx} from attacking or blocking until the end of P2's turn
     * (survives P1's end-phase clearing, cleared at P2's end phase).
     */
    void setP2ForwardCannotAttackOrBlockPersistent(int idx);

    /**
     * Prevents the Character {@code t} names from using action abilities for the rest of the turn
     * (14-064R Kitone).  Special abilities are a separate kind of ability under rule 6-1-1 and are
     * left alone, matching how 14-045H Sin's field-wide lock is scoped.
     *
     * <p>Keyed by the card rather than by row index, because the choose that feeds this names a
     * Character and so may land on a Backup or a Monster as readily as a Forward.
     */
    void setTargetCannotUseActionAbilitiesThisTurn(ForwardTarget t);

    /**
     * Stops the Character {@code t} names from attacking or blocking for the rest of the turn.
     *
     * <p>The zone-agnostic form of {@link #setP1ForwardCannotAttack(int)} and its siblings, for
     * effects that choose a Character rather than a Forward. A Monster, or a Backup that something
     * later turns into a Forward, can still end up in combat, and the restriction has to bind it
     * there — so it is keyed by card rather than by Forward-row index.
     */
    void setTargetCannotAttackOrBlockThisTurn(ForwardTarget t);

    // ---- Attack / block state queries ---------------------------------------

    /** Returns {@code true} if P1's forward at {@code idx} is currently declared as an attacker. */
    boolean isP1ForwardAttacking(int idx);

    /** Returns {@code true} if P2's forward at {@code idx} is currently declared as an attacker. */
    boolean isP2ForwardAttacking(int idx);

    /** Returns {@code true} if P1's forward at {@code idx} is currently declared as a blocker. */
    boolean isP1ForwardBlocking(int idx);

    /** Returns {@code true} if P2's forward at {@code idx} is currently declared as a blocker. */
    boolean isP2ForwardBlocking(int idx);

    // ---- Break / Remove-from-game (forward-specific, used by mass effect) ---

    /** Breaks P1's forward at {@code idx} (sends to P1's Break Zone). */
    void breakP1Forward(int idx);

    /** Breaks P2's forward at {@code idx} (sends to P2's Break Zone). */
    void breakP2Forward(int idx);

    /** Removes P1's forward at {@code idx} from the game permanently. */
    void removeP1ForwardFromGame(int idx);

    /** Removes P2's forward at {@code idx} from the game permanently. */
    void removeP2ForwardFromGame(int idx);

    // ---- Mass field effects -------------------------------------------------

    // ---- End-of-turn delayed effects ----------------------------------------

    /**
     * Registers {@code effect} to execute at the beginning of the end phase this turn,
     * before turn-cleanup clearing.
     */
    void addEndOfTurnEffect(Consumer<GameContext> effect);

    /**
     * "At the end of the turn, return it to its owner's hand." for a card this effect just played —
     * 26-098L Lightning's party partner. At the end of the turn this very instance is found on
     * either field and returned; one that has already left the field is left alone.
     */
    void returnToOwnersHandAtEndOfTurn(CardData card);

    /**
     * "…forming a party with [partner] and attacking" for a card this effect just put onto the field
     * — 26-098L Lightning. Joins {@code joiner} to its controller's attack in progress, in a party with
     * {@code partner}; from the block step on the attack is a party attack. Nothing happens unless
     * {@code partner} is attacking.
     *
     * @return whether it joined
     */
    boolean joinAttackAsParty(CardData joiner, CardData partner);

    /**
     * "If it leaves the field for any reason, remove it from the game instead." for a card this
     * effect just played — 14-019R Red XIII. Marks this instance in
     * {@code MainWindow.rfgWhenLeavesField}; a Forward's way to the Break Zone, the hand or the deck
     * then ends in the removed-from-game zone instead.
     */
    void removeFromGameWhenItLeavesField(CardData card);

    /**
     * "At the end of the turn, remove it from the game." for a card this effect just played — 14-019R
     * Red XIII. Found on either field by identity at the end of the turn; one already gone is left alone.
     */
    void removeFromGameAtEndOfTurn(CardData card);

    /**
     * "At the end of the turn, break it." for a card this effect chose — 1-104H. Found on either
     * field by identity at the end of the turn; one that has left the field, or left it and come
     * back as a new card, is left alone.
     */
    void breakAtEndOfTurn(CardData card);

    /**
     * "At the end of the turn, play it onto the field." for the cards this effect just removed from
     * the game — 15-047R Kytes. Each is played from the removed-from-game zone at the end of the
     * turn; one that has left that zone in the meantime, even to come back, is not this one.
     */
    void playRemovedOntoFieldAtEndOfTurn(List<CardData> cards);

    /**
     * Schedules {@code effect} to fire at the end of the opponent's next turn.
     * If the current context is P1, the effect fires at the end of P2's turn; if P2, at P1's.
     */
    void addEndOfOpponentTurnEffect(Consumer<GameContext> effect);

    /**
     * Schedules {@code effect} for the end of the opponent's <em>next</em> turn (8-067R Ark Angel
     * TT): {@link #addEndOfOpponentTurnEffect}, except that an opponent's turn already under way is
     * not the one meant.
     */
    void addEndOfOpponentNextTurnEffect(Consumer<GameContext> effect);

    /**
     * Presents the active player with a yes/no "you may" prompt.
     * Asks the player this effect belongs to whether they take it up, and returns their answer.
     *
     * <p>Whoever is in that seat: the local human answers in a dialog, a remote human answers on
     * their own client and the answer crosses the wire, and the AI declines. Ask before acting —
     * several of these guard events other abilities react to, and a player who declines has to be
     * seen not to have acted at all.
     */
    boolean promptYouMay(String prompt);

    /**
     * {@link #promptYouMay} for a price that averts a consequence rather than buys an effect — the
     * "if you don't remove …, put [Self] into the Break Zone" wording (19-002L Ace). The AI accepts,
     * as it does in {@link #mayPayCostOrElse}: the consequence costs it more than the price. The
     * caller checks the price can be paid before asking.
     */
    boolean promptPayToAvert(String prompt);

    /**
     * Registers {@code trigger}, a delayed auto ability of the ability user's, to go on the Stack
     * the next time {@code card} is put from the field into the Break Zone this turn — 3-082R
     * Scarmiglione's "When Scarmiglione is put from the field into the Break Zone during this
     * turn, return Scarmiglione to the field." Triggers at most once, and is cleared at end of turn
     * if it never does.
     */
    void addTempBreakZoneTrigger(CardData card, AutoAbility trigger);

    /**
     * Registers {@code effect} to execute at the start of the ability user's own next Main Phase 1
     * ("your next Main Phase 1"), resolved as theirs (and persisting until the end of that turn via
     * normal boost expiry).
     */
    void addPendingMainPhase1Effect(Consumer<GameContext> effect);

    /**
     * "At the beginning of the next Main Phase 1, …" — whichever player's comes first, resolved as
     * the ability user's. 17-109R Cú Chulainn, usually cast as an EX Burst on the opponent's turn,
     * when the next one is its caster's.
     */
    void addPendingNextMainPhase1Effect(Consumer<GameContext> effect);

    /**
     * Returns {@code true} if the ability user controls a field card whose name
     * matches {@code cardName} (case-insensitive), checking forwards, monsters, and backups.
     */
    boolean abilityUserControlsCard(String cardName);

    // ---- Mass field effects -------------------------------------------------

    /** Action verbs for mass field effects. */
    enum MassAction { BREAK, DULL, FREEZE, DULL_AND_FREEZE, ACTIVATE, RETURN_TO_HAND,
        /**
         * Removes each swept card from the game — 21-074L Neo Exdeath's "and all the Forwards and
         * Monsters opponent controls". Goes through the ordinary targeted removal, so the
         * leave-the-field shields hold against it exactly as they do against a single one.
         */
        REMOVE_FROM_GAME }

    /**
     * Applies {@code action} to every field card that matches all filters.
     *
     * @param forwards        include Forwards in the sweep
     * @param backups         include Backups in the sweep
     * @param monsters        include Monsters in the sweep
     * @param opponentOnly    only affect P2's cards
     * @param selfOnly        only affect P1's cards
     * @param element         optional element filter; {@code null} = any
     * @param costVal         CP cost filter value; {@code -1} = no filter
     * @param costCmp         {@code "less"}, {@code "more"}, or {@code null} for exact
     * @param excludeCostVal  exact cost to exclude; {@code -1} = no exclusion
     * @param job             optional job filter (bar-separated for OR); {@code null} = any
     * @param category        optional category filter; {@code null} = any
     */
    default void applyMassFieldEffect(MassAction action,
            boolean forwards, boolean backups, boolean monsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, int excludeCostVal,
            String job, String category) {
        applyMassFieldEffect(action, forwards, backups, monsters,
                opponentOnly, selfOnly, element, costVal, costCmp, excludeCostVal,
                job, category, java.util.EnumSet.noneOf(CardData.Trait.class));
    }

    /**
     * Same as above but only affects Forwards that have at least one trait in {@code traitFilter}
     * (backups and monsters are unaffected by the trait filter; ignored when the set is empty).
     */
    default void applyMassFieldEffect(MassAction action,
            boolean forwards, boolean backups, boolean monsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, int excludeCostVal,
            String job, String category, java.util.EnumSet<CardData.Trait> traitFilter) {
        applyMassFieldEffect(action, forwards, backups, monsters, opponentOnly, selfOnly,
                element, costVal, costCmp, excludeCostVal, job, category, traitFilter, null);
    }

    /**
     * Same as above but also restricted to cards carrying at least one counter named
     * {@code counterFilter} ("break all the Forwards opponent controls with a Doom Counter on
     * them" — 20-057L The Goddess).  {@code null} applies no counter restriction.
     */
    default void applyMassFieldEffect(MassAction action,
            boolean forwards, boolean backups, boolean monsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, int excludeCostVal,
            String job, String category, java.util.EnumSet<CardData.Trait> traitFilter,
            String counterFilter) {
        applyMassFieldEffect(action, forwards, backups, monsters, opponentOnly, selfOnly,
                element, costVal, costCmp, excludeCostVal, job, category, traitFilter,
                counterFilter, null);
    }

    /**
     * Same as above but sparing every card named {@code excludeName} — the "other than [Self]"
     * the total sweeps carry so they do not take their own source with them: Shantotto 22-118H's
     * "remove all the Forwards and Monsters other than Shantotto from the game" and Exdeath
     * 3-100L's Grand Cross. {@code null} spares nothing.
     *
     * <p>By name, like every other {@code excludeName} in this interface, and that is wider than
     * the printed sentence strictly means: a card referring to itself by name means <em>that</em>
     * copy, so an opponent's card of the same name is spared too. The unique-name rule keeps this
     * to one card per side, and both printings are Legends that a player would rarely be facing a
     * mirror of — the narrower reading would need the source's identity threaded through the whole
     * filter chain for a case the corpus does not contain.
     */
    default void applyMassFieldEffect(MassAction action,
            boolean forwards, boolean backups, boolean monsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, int excludeCostVal,
            String job, String category, java.util.EnumSet<CardData.Trait> traitFilter,
            String counterFilter, String excludeName) {
        applyMassFieldEffect(action, forwards, backups, monsters, opponentOnly, selfOnly,
                element, costVal, costCmp, excludeCostVal, job, category, traitFilter,
                counterFilter, excludeName, null, null, null);
    }

    /**
     * Same as above but narrowed to cards in a given state and/or of a given printing.
     *
     * @param stateFilter {@code "dull"} or {@code "active"} — "Break all the dull Backups"
     *        (12-023H), "break all the active Forwards" (15-097H). {@code null} applies no state
     *        restriction. Read off the board, not the printing, which is the only thing it could
     *        mean: a card's state is not a property of its card face.
     * @param nameFilter the card name a swept card must carry — 2-092C Phantasmal Harlequin's
     *        "break all the Card Name Phantasmal Harlequin you control". The include twin of
     *        {@code excludeName}, and matched the same way. {@code null} matches any name.
     * @param excludeJob the job a swept card must <em>not</em> have — 29-027L Shantotto's "dull
     *        and Freeze all the Characters other than Job Mage", the corpus's one printing that
     *        spares by job rather than by name. Separate from {@code excludeName} because that one
     *        compares card names, so passing "Mage" to it would spare only a card actually called
     *        Mage and sweep every Mage the printing protects. Read effectively, like {@code job}.
     *
     * <p>Both filters exist because the sweep pattern used to discard the word it could not read
     * and sweep the whole board instead — including the side restriction, which trails the target
     * type in that pattern and was lost with it. Five printings were taking both players' entire
     * fields. A sweep is the last effect that should widen when its filter goes unread, so the
     * parser now declines any match that names no card type, job, category or card name at all.
     */
    default void applyMassFieldEffect(MassAction action,
            boolean forwards, boolean backups, boolean monsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, int excludeCostVal,
            String job, String category, java.util.EnumSet<CardData.Trait> traitFilter,
            String counterFilter, String excludeName,
            String stateFilter, String nameFilter, String excludeJob) {
        applyMassFieldEffect(action, forwards, backups, monsters, opponentOnly, selfOnly,
                element, costVal, costCmp, excludeCostVal, job, category, traitFilter,
                counterFilter, excludeName, stateFilter, nameFilter, excludeJob, null);
    }

    /**
     * Same as above, further narrowed by {@code extraFilter} — the qualifiers too varied to earn a
     * parameter each: "with 8000 power or less" (11-138S Sephiroth), "with 3 or more Doom Counters
     * placed on them" (11-025H Orphan), "of cost 5 and 10" (5-063H Deathgaze), "with a cost equal
     * to the number of Job Moogle you control" (2-043C Hurdy).
     *
     * <p>Every candidate is tested once, before anything is swept. The sweep is simultaneous, and
     * testing as it went would let an earlier break change a later card's answer — a Backup that
     * boosts power leaving the field, say, before the power filter reaches the Forwards it boosted.
     *
     * @param extraFilter asked of each candidate's slot; {@code null} applies no extra restriction
     */
    void applyMassFieldEffect(MassAction action,
            boolean forwards, boolean backups, boolean monsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, int excludeCostVal,
            String job, String category, java.util.EnumSet<CardData.Trait> traitFilter,
            String counterFilter, String excludeName,
            String stateFilter, String nameFilter, String excludeJob,
            Predicate<ForwardTarget> extraFilter);

    /**
     * How many dull cards the most recent {@link #applyMassFieldEffect} with
     * {@link MassAction#ACTIVATE} actually activated — cards already active are not counted,
     * because nothing happened to them.
     *
     * <p>For "activate all X. When N or more dull Characters are activated by this effect, …"
     * (19-102L Refia). Counted by the sweep rather than by a matching count taken beforehand so
     * that the payoff can never be measured against a different set of cards than the one the
     * sweep touched. Every {@code applyMassFieldEffect} call resets it, whatever its action, so it
     * only ever reports the sweep that just ran.
     */
    int lastMassActivateCount();

    /**
     * How many Forwards the most recent {@link #applyMassFieldEffect} with
     * {@link MassAction#BREAK} actually put into the Break Zone — one that could not be broken
     * stayed where it was and is not counted.
     *
     * <p>For "When N or more Forwards are put from the field into the Break Zone by this effect, …"
     * (17-079L Shadow Lord), counted by the sweep for the reason {@link #lastMassActivateCount}
     * is: the payoff must be measured against the cards the sweep really took. Reset by every
     * {@code applyMassFieldEffect} call.
     */
    int lastMassBreakForwardCount();

    /**
     * Places {@code count} counters named {@code counterName} on every Forward on the side(s) the
     * flags select — both sides when neither is set.  (20-057L The Goddess opens by putting a Doom
     * Counter on each of the opponent's Forwards.)
     */
    void placeCountersOnAllForwards(String counterName, int count,
            boolean opponentOnly, boolean selfOnly);

    /**
     * Places {@code count} counters named {@code counterName} on every card the ability user
     * controls whose Job matches {@code jobFilter} — Forwards, Backups and Monsters alike
     * (15-011L Palom, 15-119L Porom: "place 1 EXP Counter on each Job Apprentice Mage you
     * control").
     *
     * <p>The printing card is included when it carries the Job itself, which is what the text
     * says and what makes these two grow.
     */
    void placeCountersOnOwnJobCards(String counterName, int count, String jobFilter);

    /**
     * Adds {@code amount} power until end of turn to every matching field card.
     *
     * @param inclForwards  include Forwards in the sweep
     * @param inclMonsters  include Monsters in the sweep
     * @param opponentOnly  only affect opponent's cards
     * @param selfOnly      only affect own cards
     * @param element       optional element filter; {@code null} = any
     * @param costVal       CP cost filter value; {@code -1} = no filter
     * @param costCmp       {@code "less"}, {@code "more"}, or {@code null} for exact
     * @param excludeName   optional card name to exclude; {@code null} = no exclusion
     */
    default void applyMassFieldPowerBoost(int amount, boolean inclForwards, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, String category, String excludeName) {
        applyMassFieldPowerBoost(amount, inclForwards, inclMonsters, opponentOnly, selfOnly,
                element, costVal, costCmp, category, excludeName,
                EnumSet.noneOf(CardData.Trait.class));
    }

    /**
     * Same as above but only boosting Forwards that carry at least one keyword in
     * {@code traitFilter} — "all the Forwards with Haste or First Strike you control gain +2000
     * power until the end of the turn" (23-003C Kain). An empty set applies no filter.
     *
     * <p>Read off the board rather than the printing — granted keywords count and removed ones do
     * not, the same way {@link #applyMassFieldEffect}'s trait filter reads them. A filter on the
     * printed keywords alone would disagree with the board the player is looking at, and keyword
     * grants are common enough that the disagreement would be the normal case, not the corner one.
     *
     * <p>Forwards only, the same restriction {@link #applyMassFieldEffect} states for its own
     * trait filter: the Monster half of this sweep has no keyword to test. No printing combines
     * the two — {@code tryParseAllFieldPowerBoost} declines a trait filter over a set that
     * includes Monsters rather than applying it to one half of the sweep and not the other.
     */
    void applyMassFieldPowerBoost(int amount, boolean inclForwards, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, String category, String excludeName,
            EnumSet<CardData.Trait> traitFilter);

    /**
     * Adds {@code amount} power until end of turn to every Forward in the party that most
     * recently formed and attacked on the ability user's side — the "all Forwards in that
     * party" referent of a party-attack auto-ability followup (e.g. Gippal). Party members
     * no longer on the field are skipped, and the boost respects opponent power-boost
     * suppression the same way {@link #applyMassFieldPowerBoost} does.
     */
    void applyCurrentPartyForwardsPowerBoost(int amount);

    /**
     * Where the Forwards of the party that most recently formed and attacked on the ability user's
     * side stand now, skipping any that have left the field — the "all Forwards in that party" of a
     * party-attack followup that is not a power boost (15-134S Biggs's "gain "This Forward cannot be
     * broken."").
     */
    List<ForwardTarget> currentPartyForwardTargets();

    /**
     * How many Forwards of the party that most recently formed and attacked on the ability user's
     * side are still on the field — the "each attacking Forward" of 12-105L Yuna's party trigger.
     *
     * <p>Counted at resolution and filtered to the field, the same way
     * {@link #applyCurrentPartyForwardsPowerBoost} treats its party: a member that has already
     * left is no longer an attacking Forward. Only meaningful while a party attack is resolving;
     * outside one it reports 0.
     */
    int currentPartyAttackerCount();

    /**
     * The printed CP cost of the Summon whose cast woke the ability now resolving — 17-137S
     * Rydia's "for each CP required to cast that Summon".
     *
     * <p>The printed cost, which is what "required to cast" names: a cost reduction changes what
     * the player paid, not what the card costs. Reports 0 outside a cast-Summon trigger, which
     * makes the reduction 0 rather than some other card's number.
     */
    int lastCastSummonCost();

    /**
     * Boosts all Forwards (selected by {@code opponentOnly}/{@code selfOnly}) that share
     * any element with the card named {@code cardName} on the caster's own field.
     * Fizzles if the named card is not found on the field.
     */
    void allForwardsSameElementAsNamedGainPowerUntilEOT(String cardName, int amount,
            boolean opponentOnly, boolean selfOnly);

    /**
     * The highest CP cost among the field cards the given side controls, or {@code -1} when there
     * are none — the ceiling behind "1 Forward of the highest cost opponent controls"
     * (3-005C Imaginary Brawler).
     *
     * <p>Read at resolution, because that is when the card is read: a superlative names whatever
     * happens to be dearest as the ability resolves, and a Forward that arrives or leaves before
     * then changes the answer. The selection layer turns the number into an ordinary exact-cost
     * filter, so nothing downstream has to know a superlative was involved.
     *
     * <p>Ties are not broken here and must not be: two Forwards of equal highest cost are both
     * eligible and the choice between them belongs to whoever is choosing.
     *
     * <p>Scoped by side and card type only. The one printing filters on nothing else, and a future
     * card that pairs the superlative with, say, an Element would read its ceiling off a card that
     * the Element then excludes — leaving nothing eligible and the effect doing nothing, which is
     * the safe direction to be wrong in, but is why this takes the type flags rather than assuming.
     */
    int highestFieldCost(boolean opponentOnly, boolean selfOnly,
            boolean inclForwards, boolean inclBackups, boolean inclMonsters);

    /**
     * Applies a power boost until end of turn to all Forwards (and Monsters when
     * {@code inclMonsters} is true) that match {@code jobFilter} OR {@code cardNameFilter}.
     * Both filters use bar-separated OR semantics (see {@link CardFilters}).
     *
     * <p>{@code excludeName} drops one printing from the sweep by name — "all the Job Sky Pirate
     * Forwards other than Rikken you control" (10-126R Rikken), the shape a card takes when it
     * shares its own Job with what it is pumping. Matched by name rather than by identity, like
     * every other exclusion here: {@code CardData} is a record, so a second copy of the printing is
     * {@code equals()} to this one, and the printed words exclude the card by name too. {@code null}
     * excludes nothing.
     */
    void applyMassFieldJobCardNamePowerBoost(int amount, boolean inclForwards, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly, String jobFilter, String cardNameFilter,
            String excludeName);

    /**
     * The Element-or-Category twin of {@link #applyMassFieldJobCardNamePowerBoost}: the same
     * sweep, selecting on an Element <em>or</em> a Category rather than a Job or a card name.
     * Graff 13-057H — "all the Earth Forwards and Category MOBIUS Forwards you control gain
     * +2000 power until the end of the turn."
     *
     * <p>Printed "and", meant as a union, exactly as the Job-or-name pairing is. The distinction
     * matters because {@link #applyMassFieldPowerBoost} takes the same two filters and reads them
     * as a conjunction, which is the right reading of "all the Earth Category MOBIUS Forwards"
     * and the wrong one here — it would boost only the Forwards that are both.
     *
     * <p>A Forward answering to both halves is still one Forward and is boosted once, which is
     * why this is one sweep over a union rather than two sweeps run back to back.
     *
     * <p>A null filter contributes nothing rather than matching everything; both null matches
     * every card, as the unfiltered sweep does.
     */
    void applyMassFieldElementOrCategoryPowerBoost(int amount, boolean inclForwards,
            boolean inclMonsters, boolean opponentOnly, boolean selfOnly,
            String element, String category, String excludeName);

    /**
     * Applies a power debuff until end of turn to all opponent Forwards, where each Forward
     * loses {@code powerPerCp} × its CP cost. Forwards reduced to 0 or below are broken.
     */
    void applyOppFwdsCostScaledPowerDebuff(int powerPerCp);

    /**
     * Grants {@code traits} until end of turn to every matching Forward (and Monster when
     * {@code inclMonsters} is true) that satisfies the element, cost, and category filters.
     */
    void applyMassFieldKeywordGrant(java.util.EnumSet<CardData.Trait> traits,
            boolean inclForwards, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, String category);

    /**
     * Grants {@code traits} until end of turn to all Forwards (and Monsters when
     * {@code inclMonsters} is true) that have the given job.
     */
    void applyMassFieldJobKeywordGrant(java.util.EnumSet<CardData.Trait> traits,
            boolean inclForwards, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly,
            String jobFilter);

    /**
     * Grants {@code traits} until end of turn to every matching Forward (and Monster when
     * {@code inclMonsters}) that matches {@code jobFilter} OR {@code cardNameFilter} -- the same
     * job-or-name pairing {@link #applyMassFieldJobCardNamePowerBoost} selects on, so a printing
     * that boosts and grants in one sentence reaches the same set twice.
     *
     * <p>Both filters are bar-separated (see {@link CardFilters}); a null one contributes nothing
     * rather than matching everything.
     */
    void applyMassFieldJobCardNameKeywordGrant(java.util.EnumSet<CardData.Trait> traits,
            boolean inclForwards, boolean inclMonsters,
            boolean opponentOnly, boolean selfOnly,
            String jobFilter, String cardNameFilter);

    /**
     * Grants "can attack {@code maxAttacks} times in the same turn" until end of turn to every
     * Forward matching {@code jobFilter} OR {@code cardNameFilter} -- the mass form of
     * {@link #grantMaxAttacksUntilEndOfTurn}, and Tenzen 24-115R's third payload.
     *
     * <p>Forwards only, with no {@code inclMonsters} switch: attacking is something only a Forward
     * does, so a Monster in the matched set has nothing to be granted.
     */
    void applyMassFieldJobCardNameMaxAttacks(int maxAttacks,
            boolean opponentOnly, boolean selfOnly,
            String jobFilter, String cardNameFilter);

    /**
     * Grants "can attack {@code maxAttacks} times in the same turn" until end of turn to every
     * Forward matching the element / cost / category filters and not named {@code excludeName} —
     * the filters {@link #applyMassFieldKeywordGrant} takes, for a sweep that names its set that way.
     * 17-016L Hien: "activate all the Category XIV Forwards you control. Until the end of the turn,
     * they gain "This Forward can attack twice in the same turn."" Forwards only, as its job/name
     * sibling explains.
     */
    void applyMassFieldMaxAttacks(int maxAttacks, boolean opponentOnly, boolean selfOnly,
            String element, int costVal, String costCmp, String category, String excludeName);

    /**
     * Returns all {@link FieldAbility} instances currently active — that is, belonging to
     * any card (Forward, Backup, or Monster) on either player's field.
     *
     * <p>Because field abilities are "always on" while their owning card is on the field,
     * the caller can use this list to check whether a particular global effect (e.g.
     * "All Forwards lose Haste") is currently suppressing a game mechanic.
     */
    List<FieldAbility> getActiveFieldAbilities();

    /**
     * Registers a "during this turn, your next [filter] costs N less" modifier.
     * The modifier is consumed the first time a matching card is cast, or discarded
     * automatically at end of turn if unused.
     */
    void applyNextCastCostReduction(CostReductionModifier modifier);

    /**
     * "During this turn, the cost required to cast your next [filter] can be paid with CP of any
     * Element." — 30-037H Aerith. Lets this context's player pay for the next card they cast that
     * {@code filter} matches with CP of any Element; that cast spends it, and it ends with the turn
     * if unused. Only {@link CostReductionModifier#matches} is read — nothing is taken off the cost.
     *
     * <p>Kept against the player, unlike {@link #applyNextCastCostReduction}: "your next" is the
     * player's own cast, and the opponent casting a matching card first must neither use it nor
     * spend it.
     */
    void allowNextCastAnyElement(CostReductionModifier filter);

    /**
     * Prompts the ability user to choose 1 Summon from their own Break Zone and adds it to their hand.
     * No-op if the Break Zone contains no Summons.
     */
    void chooseSummonFromOwnBzToHand();

    /**
     * Resolves "Choose {@code total} Summons in your Break Zone. Add 1 of them to your hand,
     * and remove the rest from the game."
     * If fewer than {@code total} Summons are available, treats all available Summons as the pool.
     */
    void chooseSummonsFromBzPickOneToHandRestRfg(int total);

    /**
     * Lets the acting player take one of their own cards named {@code cardName} out of the
     * Removed From Game zone and add it to hand.  Name matching honours "is also Card Name X in
     * all situations" aliases.  No-ops when the zone holds no such card.
     */
    void chooseNamedFromOwnRfgToHand(String cardName);

    /**
     * Resolves a "Choose 1 [Element] Summon in your Break Zone. You can cast it at any time
     * you could normally cast it this turn. The cost required to cast it is reduced by N."
     * effect: prompts the ability user to pick a matching Summon from their own Break Zone,
     * moves it to their hand, and registers a cardname-targeted {@link CostReductionModifier}
     * so the existing hand-cast path applies the discount.  No-op if no Summon matches.
     */
    void chooseSummonInBzMakeCastable(String element, int costReduction);

    /**
     * "Your opponent removes the top card of their deck from the game [face down]. You can [look at
     * it and/or] cast it as though you owned it at any time you could normally cast it. The cost for
     * casting it [is reduced by N and] can be paid using CP of any Element."
     * (Lani 12-018H, Zidane 16-048H)
     *
     * <p>Moves the top card of the opponent's deck into the opponent's removed-from-game zone and
     * registers it as castable by the ability user for the rest of the game, with the given cost
     * reduction and any-element permission.  No-op if the opponent's deck is empty.
     */
    void opponentRfpTopDeckMakeCastable(int costReduction, boolean anyElement);

    /**
     * "Look at the top {@code look} cards of your opponent's deck. Remove 1 card among them from the
     * game and put the other to the bottom of your opponent's deck. You can cast the removed card
     * as though you owned it [without paying the cost] this turn." — 15-120H Mind Flayer.
     *
     * <p>The ability user picks; the removed card goes to its owner's removed-from-game zone and is
     * registered through {@link #makeRemovedCardCastable}. No-op on an empty deck.
     */
    void lookOpponentTopRemoveOneCastableRestBottom(int look, boolean freeCast);

    /**
     * "Choose 1 [Forward|Character] in your opponent's Break Zone. Remove it from the game.
     * [During this game,] you can cast it as though you owned it at any time you could normally
     * cast it." (Bel Dat 20-056H — Forward; Zidane 24-044H — Character)
     *
     * <p>Prompts the ability user to pick a matching card from the opponent's Break Zone, moves it
     * to the opponent's removed-from-game zone, and registers it as castable by the ability user for
     * the rest of the game.  No-op if no matching card is present.
     */
    void chooseFromOpponentBzMakeCastable(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters);

    /**
     * "Choose N Summon(s) from your [and/or your opponent's] Break Zone. Remove them from the game.
     * [During this game,|this turn,] you can cast them as though you owned them ... [If you cast it,
     * remove that Summon from the game after use instead of putting it in the Break Zone.]"
     * (Shantotto 23-067R — 2, either BZ, this game; Krile 12-061L — 1, either BZ, this turn, RFG after use)
     *
     * <p>Prompts the ability user to pick {@code count} Summons from the eligible Break Zone(s),
     * moves them to their owners' removed-from-game zones, and registers each as castable.
     */
    void chooseSummonsFromBzMakeCastable(int count, boolean eitherBz, boolean expiresThisTurn,
            boolean rfgAfterUse, boolean freeCast);

    /**
     * "Choose 1 Summon of cost N or less in your Break Zone. Cast it without paying the cost.
     * Remove that Summon from the game after use instead of putting it in the Break Zone."
     *
     * <p>The ability user picks a matching Summon and casts it there and then, as the ability resolves
     * (9-103R Iedolas). One that cannot be cast as things stand stays in the Break Zone; one that is
     * cast goes to its owner's removed-from-game zone when it resolves.
     *
     * @param excludedElements Elements no matching Summon may have — 29-033L Terra's "other than Light
     *                         or Dark"; an empty set excludes nothing
     * @param opponentZone     whether the Summon is chosen in the opponent's Break Zone (22-048H Nanaa
     *                         Mihgo), where the shield that protects that zone from the other player's
     *                         choices applies (18-090R Kalmia)
     * @param elementFilter    the Element it must have — 11-093H Man in Black's "1 Lightning Summon" —
     *                         or {@code null} for any; a Multi-Element Summon qualifies on any one of its
     *                         Elements, and is excluded by any one of them
     * @param may              "You may cast it": the player may leave the chosen Summon where it is
     *                         (19-057L Kefka)
     */
    void chooseSummonInBzByMaxCostFreeCastRfgAfterUse(int maxCost,
            java.util.Set<String> excludedElements, boolean opponentZone, String elementFilter, boolean may);

    /**
     * 13-110H Unei: "Choose {@code count} Summons, each with a different cost, in your Break Zone.
     * Your opponent selects 1 Summon among them. You may cast the other Summon without paying the
     * cost. If you cast it, remove that Summon from the game after use instead of putting it in the
     * Break Zone."
     *
     * <p>Two players decide, which is the whole shape of the card and why it is not
     * {@link #chooseSummonInBzByMaxCostFreeCastRfgAfterUse} with a count: the ability user names
     * the field of play and the opponent takes the piece of it they least want spent, so the user
     * is choosing which two Summons they are willing to be talked down to.
     *
     * <p>What the opponent does is a <em>select</em>, not a choose — the card names them as the one
     * deciding — so no "cannot be chosen" shield and no chosen-by-opponent watcher has anything to
     * say about it, as with {@link #opponentSelectsOwnCharacters}. What the ability user does one
     * sentence earlier is an ordinary choose and is subject to both.
     *
     * <p>The Summon that survives the selection is offered as the ability resolves: cast there and
     * then, and removed from the game after use, or left where it is. A Break Zone that cannot field
     * {@code count} Summons of distinct costs offers as many as it can: with one, the opponent
     * takes it and nothing is left over; with none, the ability fizzles.
     */
    void chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg(int count);

    /**
     * 17-137S Rydia: "you may search for {@code count} Summons each with a different cost. Then,
     * your opponent selects 1 card among them and puts it into the Break Zone. Add the other to
     * your hand."
     *
     * <p>The deck-search sibling of
     * {@link #chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg}, and two players decide for
     * the same reason: the searcher names the pair and the opponent takes the half they least want
     * kept, so what the search really picks is which two Summons its controller is willing to be
     * talked down to. Searching for the two best cards in the deck is the worst way to play it.
     *
     * <p>What the opponent does is a <em>select</em>, not a choose: the card names them as the one
     * deciding, and nothing here is on the field for a "cannot be chosen" shield to speak to.
     *
     * <p>Optional, as printed — declining the search takes nothing and puts nothing anywhere. A
     * deck that can field only one Summon of a distinct cost offers that one, the opponent takes
     * it, and there is nothing left over to be "the other"; a deck with none fizzles.
     */
    void searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(int count);

    /**
     * 23-124L Eiko: "You may search for 1 Summon and remove it from the game. You can cast it
     * without paying the cost this turn."
     *
     * <p>The searched Summon is registered as castable out of the removed-from-game zone, free and
     * for this turn only. It is <em>not</em> RFG-after-use: casting it is what finally puts it into
     * the Break Zone, where the Krile/Nanaa clause exists to keep a Summon out of one.
     *
     * <p>Runs as an ordinary deck search — a card the opponent has blocked search on finds nothing,
     * and the searched-the-deck triggers fire either way — so nothing is registered when the search
     * comes up empty or the player takes nothing.
     *
     * @param maxCost CP cost ceiling on the search, or {@code -1} for none
     * @param element the Element the search is narrowed to, or {@code null} for any
     */
    void searchSummonRfgFreeCastThisTurn(int maxCost, String element);

    /**
     * 22-110L Citra's payoff: "search for 1 [Element] Summon [of cost N or less] and remove it from
     * the game. Then, cast it without paying the cost."
     *
     * <p>The immediate sibling of {@link #searchSummonRfgFreeCastThisTurn}, and the difference is
     * the whole of what the two clauses say: Eiko hands over a permission the player may spend at
     * any point in the turn, Citra casts it here and now. Neither is
     * {@link #searchAndCastSummonFreeFromDeck}, which offers the player the Break Zone as an
     * alternative to casting; Citra's cast is not optional.
     *
     * <p>The removal is real and comes first, so a Summon the player never gets to cast — the
     * search found nothing, or the cast was cancelled — is out of the game rather than back in the
     * deck. Once cast, the Summon resolves into the Break Zone like any other: nothing here prints
     * the "remove it from the game after use" clause that would keep it out of one.
     *
     * @param maxCost CP cost ceiling on the search, or {@code -1} for none
     * @param element the Element the search is narrowed to, or {@code null} for any
     */
    void searchSummonRfgThenCastFree(int maxCost, String element);

    /**
     * Arms 19-127L Relm's second option: "During this turn, if your next Summon of cost
     * {@code maxCost} or less cast from your hand is put into the Break Zone, remove it from the
     * game instead. Then, cast it again without paying the cost."
     *
     * <p>A one-shot watching the ability user's own casts, consumed by the first Summon that
     * matches, and dropped at the end of the turn whether or not it ever fired. Nothing happens at
     * the moment it is armed — the payoff is entirely in what the next matching cast does.
     */
    void armNextOwnSummonRecast(int maxCost);

    /**
     * Returns {@code true} if the most recent card cast by the ability user
     * was paid entirely by dulling Backups (no hand-card discards were used).
     * Used for "If the CP paid to cast X was only produced by Backups" conditionals.
     */
    boolean castWasPaidByBackupsOnly();

    /**
     * Returns {@code true} if the source card of this auto-ability entered the field
     * via its Warp ability (played from the Break Zone), not from hand.
     * Used for "If [card] enters the field due to Warp" conditionals.
     * Read off the card whose ability is resolving, by identity, so it still holds when the
     * trigger resolves off the Stack after the placement has finished.
     */
    boolean sourceEnteredViaWarp();

    /**
     * Whether the source card of this auto ability was cast onto the field, from any zone — "If
     * Edge was cast" (20-044L). Read off the card, as {@link #sourceEnteredViaWarp} is.
     */
    boolean sourceEnteredByCast();

    /**
     * Marks {@code source} (a Monster on the ability user's field) as temporarily a Forward
     * with the given {@code power} until the end of the turn.  No-op if the source is not a
     * Monster currently on the field.
     */
    void makeMonsterTemporaryForward(CardData source, int power);

    /**
     * {@link #makeMonsterTemporaryForward}, the Forward also having {@code traits} for as long —
     * 16-010H Djinn's "also becomes a Forward with 7000 power and First Strike".
     */
    void makeMonsterTemporaryForwardWithTraits(CardData source, int power, EnumSet<CardData.Trait> traits);

    /**
     * Makes the Monster at {@code t} also a Forward with {@code power} until end of turn.
     * Handles targets on either side of the field. No-op if the target is not a Monster zone.
     */
    void makeTargetTemporaryForward(ForwardTarget t, int power);

    /**
     * Makes the Backup or Monster at {@code t} also a Forward with {@code power} for as long as it
     * stays on the field — the "(This effect does not end at the end of the turn.)" form printed on
     * 17-128L Maria, so nothing is registered for the end-of-turn sweep. No-op on a target that is
     * already a Forward. Handles targets on either side of the field.
     */
    void makeTargetForwardPermanently(ForwardTarget t, int power);

    /**
     * Makes {@code source} — the card printing the ability — also a Forward with {@code power} for
     * as long as it stays on the field, the "(This effect does not end at the end of the turn.)"
     * form the set-12 Monster cycle offers as the first of its two options.
     *
     * <p>The self-scoped twin of {@link #makeTargetForwardPermanently}, and the permanent twin of
     * {@link #makeMonsterTemporaryForward}. Kept separate from the target form because the card is
     * not one a choice picked: it is found in the resolving player's own rows, so an opposing copy
     * of the same Monster is untouched. No-op if it is already a Forward or has left the field.
     */
    default void makeSourceForwardPermanently(CardData source, int power) {
        makeSourceForwardPermanently(source, power, EnumSet.noneOf(CardData.Trait.class));
    }

    /**
     * As above, also granting {@code traits} permanently — 7-006R Varuna's "…with 8000 power and
     * Brave."
     *
     * <p>No-op when {@code source} is already a Forward, which is the set-7 cycle's own guard
     * ("This ability will not trigger if Varuna is a Forward") rather than an implementation
     * detail: those abilities fire on a recurring event, so without it Varuna would re-promote
     * every time a Forward of yours got through. Enforced here rather than read off the text
     * because "is a Forward" is a fact about the board, not about the sentence.
     *
     * @return whether it became a Forward now — {@code false} when it already was one or is gone,
     *         which is what gates a grant printed beside the promotion (7-026R Gremlin)
     */
    boolean makeSourceForwardPermanently(CardData source, int power, EnumSet<CardData.Trait> traits);

    /**
     * Makes all Monsters the ability user controls also become Forwards with {@code power}
     * until end of turn.
     */
    void makeAllMonstersTemporaryForwards(int power);

    /**
     * Grants {@code source} a temporary action ability whose sole cost is
     * "Put {@code bzCardName} into the Break Zone" until end of turn.
     */
    void grantTempBzActionAbility(CardData source, String bzCardName, String effectText);

    /**
     * Grants {@code source} a free, once-per-turn copy of {@code original} (a special ability)
     * until end of turn. All costs are removed; the ability retains its name and effect text.
     */
    void grantCopiedSpecialAbilityFreeOnce(CardData source, ActionAbility original);

    /**
     * "The next time you use its special ability this turn, you can do so without paying 《S》." —
     * 17-002L Edgar. The card at {@code t}'s next special ability this turn skips the same-named
     * discard (or its substitute); CP and every other cost are still paid. Kept by identity in
     * {@code MainWindow.specialSCostWaivedThisTurn}, spent when an activation commits.
     */
    void waiveNextSpecialSCostThisTurn(ForwardTarget t);

    /**
     * "Until the end of the turn, all the Forwards [of &lt;filter&gt;] you control gain "&lt;trigger&gt;"."
     * — 20-006C Blacksmith, 23-126L Edge. Each of the ability user's Forwards on the field as this
     * resolves that passes {@code filter} gains {@code abilityText} until the end of the turn, as
     * {@link #grantSelfAutoAbilityUntilEndOfTurn} grants it; one arriving later does not.
     */
    void grantAutoAbilityToOwnForwardsUntilEndOfTurn(Predicate<CardData> filter, String abilityText);

    /**
     * {@code source} gains {@code abilityText} until the end of its controller's next turn — 15-018C
     * Sabin's "At the beginning of Main Phase 1 during each of your turns, …". Granted as
     * {@link #grantSelfAutoAbilityUntilEndOfTurn} grants, and withdrawn by
     * {@link #scheduleAtEndOfControllerNextTurn}, so on the controller's own turn it outlasts this
     * turn and the opponent's and ends with the next one.
     */
    void grantSelfAutoAbilityUntilEndOfYourNextTurn(CardData source, String abilityText);

    /**
     * "During this turn, you can cast it at any time you could normally cast it as long as you have
     * no cards in hand." — Minwu (FFBE) 22-016H, of a card chosen in the ability user's Break Zone.
     * A {@link PlayableEntry} over the Break Zone, this turn only, with
     * {@link PlayableEntry#requiresEmptyHand} set: the hand is asked at every cast.
     */
    void makeBreakZoneCardCastableThisTurnWhileHandEmpty(CardData card);

    /**
     * Gogo's "Mimic": lets the acting player use one special ability that a Character has used this
     * turn — excluding any whose ability name equals {@code excludedAbilityName} — without paying its
     * cost. Where the copied effect names its original user, {@code mimicSource}'s name is substituted
     * in (e.g. Tidus's "Activate Tidus" becomes "Activate Gogo"). No-op with a log line when nothing
     * eligible has been used this turn.
     */
    void useSpecialAbilityUsedThisTurn(CardData mimicSource, String excludedAbilityName);

    /**
     * Shows the controlling player a picker for EX Burst cards in their own Damage Zone,
     * then places the chosen card's EX Burst effect on the resolution stack.
     * No-op when the Damage Zone has no cards with a parseable EX Burst effect.
     */
    void triggerExBurstFromDamageZone();

    /**
     * Swaps one card from the ability user's Damage Zone with one card from their hand.
     * <ol>
     *   <li>The ability user picks one card in their Damage Zone and moves it to their hand.</li>
     *   <li>If {@code drawCardBetween} is {@code true}, the ability user draws 1 card.</li>
     *   <li>The ability user picks one card from their hand and puts it into the Damage Zone.
     *       The replacement card's EX Burst is suppressed; other "card put into Damage Zone"
     *       auto-ability triggers still fire normally.</li>
     * </ol>
     * No-op when the Damage Zone is empty. Net Damage Zone size is unchanged.
     */
    void swapDamageZoneCardWithHandCard(boolean drawCardBetween);

    /**
     * Immediately breaks {@code source} — searches own Forwards, then Monsters, then Backups by
     * identity and calls {@link #breakTarget} on the first match. No-op if already off the field.
     */
    void breakSourceCard(CardData source);

    /**
     * Puts {@code source} into the Break Zone — "put [Self] into the Break Zone" (12-008R Princess
     * Goblin, 17-140S Golbez, 7-055R Chocobo's debt). Found by identity among the Forwards,
     * Backups and Monsters on either field, since a delayed ability's controller need not control
     * the card by then, and moved by {@link #forceTargetToBreakZone}: a put is not a break, so
     * "cannot be broken" does not stop it and nothing watching for a break sees it. A no-op, logged,
     * if the card has left the field.
     */
    void putSourceIntoBreakZone(CardData source);

    /**
     * Breaks the ability user's own field card named {@code name} — "break it and Leslie"
     * (16-084R, 19-082H Lightning, 28-080C Gurdy), where the ability's own card is named after the
     * targets. By name rather than identity because the per-target action reader has no source to
     * hand; the two agree, as a player can never control two Characters with one name. No-op when
     * the card has left the field.
     */
    void breakOwnFieldCardNamed(String name);

    /** Breaks the Forward currently blocking the source card's controller's attacker. */
    void breakBlockingForward();

    /**
     * Breaks the opponent's Forward that is blocking the named attacker.
     * No-op if no Forward is currently blocking that attacker.
     */
    void breakForwardBlockingAttacker(String attackerName);

    /**
     * Queues an end-of-turn break for {@code source} on the ability user's field.
     * Searches Forwards then Monsters; no-op if the card is no longer on the field at end of turn.
     */
    void breakSourceAtEndOfTurn(CardData source);

    /**
     * Grants the Forward at {@code t} a flat +{@code amount} bonus to outgoing combat damage
     * against Forwards for the rest of this turn.
     */
    void boostForwardOutgoingDamageThisTurn(ForwardTarget t, int amount);

    /**
     * {@link #boostForwardOutgoingDamageThisTurn} for damage to the opponent's Forwards alone: "If it
     * deals damage to a Forward opponent controls this turn, …" (Illusionist 20-091C).
     */
    void boostOutgoingDamageToOpposingForwardsThisTurn(ForwardTarget t, int amount);

    /** Grants {@code source} a flat +{@code amount} bonus to outgoing combat damage vs Forwards this turn. */
    void boostSelfOutgoingDamageThisTurn(CardData source, int amount);

    /**
     * Shows a selection dialog for the active player to choose 1 card from either player's Warp zone,
     * removes 1 Warp Counter from it, and enters it onto the field if the counter reaches 0.
     * Auto-chooses if only 1 card is present; no-ops if both zones are empty.
     */
    void chooseAndRemoveWarpCounter();

    /**
     * Like {@link #chooseAndRemoveWarpCounter()}, but the removal itself is optional: after the
     * card is chosen, the active player is asked "You may remove 1 Warp Counter from it." and the
     * counter is only decremented (and the "warp counter removed" trigger only fires) if accepted.
     * No-ops if both Warp zones are empty.
     */
    void chooseAndMayRemoveWarpCounter();

    /**
     * Counts the Warp Counters on the named card in the ability user's Warp zone, or 0 when no
     * card of that name is waiting there. An ability naming its own card means that copy of it.
     *
     * <p>Warp Counters are not ordinary counters: they live on the {@code WarpEntry} in the Warp
     * zone rather than in the counter map {@link #getCounters} reads, and the card they sit on is
     * removed from the game, so it cannot be found on the field either. Gates such as 21-007L
     * Shadow's "if 1 or more Warp Counters are placed on Shadow" have to ask the zone directly.
     */
    int warpCountersOnNamed(String cardName);

    /**
     * Removes up to {@code count} Warp Counters from the named card in the ability user's Warp
     * zone, one at a time — firing the "Warp Counter removed" trigger for each and entering the
     * card onto the field if the last one comes off. No-op when no such card is in the zone, and
     * stops early rather than going negative when fewer than {@code count} counters remain.
     *
     * <p>The named counterpart of {@link #chooseAndRemoveWarpCounter()}: the card is fixed by the
     * ability text ("remove 1 Warp Counter from Shadow"), so there is nothing to choose.
     */
    void removeWarpCountersFromNamed(String cardName, int count);

    /**
     * Shows a modal dialog listing every distinct Job name in the card database and returns
     * the one the player selected, or {@code null} if the dialog was cancelled.
     */
    String selectJobFromDatabase();

    /**
     * Remembers that {@code source} named {@code job}, for the abilities that read it back later.
     *
     * <p>Only Jack Garland 27-111L needs this: every other "name 1 Job" printing spends the Job in
     * the same sentence that names it. Recorded against the card rather than the player, so two
     * copies name their own Jobs, and dropped when the card leaves the field.
     */
    void recordNamedJob(CardData source, String job);

    /**
     * Strips the Jobs of every Character the ability user's opponent controls until the end of the
     * turn — Exdeath 3-100L.
     *
     * <p>A card with no Job is not caught by a Job filter, which is what Job removal is for: the
     * Job-gated buffs and searches across the table stop seeing their subjects.
     */
    void opponentCharactersLoseJobsUntilEndOfTurn(boolean inclForwards, boolean inclBackups,
            boolean inclMonsters);

    /**
     * Strips {@code source}'s own abilities until the end of the turn — Airborne Trooper 9-024C.
     *
     * <p>The self-naming form of {@link #targetLoseAllAbilitiesUntilEndOfTurn}, which addresses a
     * board position: this one is handed the card, because the ability that strips it is its own
     * and the position is whatever it happens to occupy.
     */
    void selfLoseAllAbilitiesUntilEndOfTurn(CardData source);

    /** The Job {@code source} named, or {@code null} if it has named none. */
    String namedJob(CardData source);

    /**
     * {@link #selectJobFromDatabase()} for a card that names a Job to use <em>against</em> its
     * opponent — Jack Garland 27-111L, whose named Job decides what his end-of-turn removal takes
     * and what he is protected from.
     *
     * <p>Identical for a human, who is offered the whole vocabulary either way. The difference is
     * which Jobs an AI shortlists: its own field for the default, the opponent's for this.
     */
    String selectJobNamedAgainstOpponent();

    /**
     * Shows a combined dialog for the player to name 1 Element and 1 Job simultaneously.
     * The OK button is disabled until both dropdowns have a valid selection.
     * The AI picks randomly for non-interactive contexts.
     *
     * @param prompt   text shown above the pickers
     * @param excluded element names to hide from the element picker
     * @return {@code {element, job}} array, or {@code null} if cancelled
     */
    String[] selectElementAndJob(String prompt, java.util.Set<String> excluded);

    /** Like {@link #selectElementAndJob(String, java.util.Set)} with no exclusions. */
    String[] selectElementAndJob(String prompt);

    /**
     * Permanently adds {@code job} as an additional job to {@code card}, while it stays on the field.
     * The extra job persists across turns and is considered in all job-filter checks.
     */
    void addCardJobPermanently(CardData card, String job);

    /**
     * Shows a modal dialog for the ability user to name either one Job or one Element.
     * Returns {@code {"job", value}} or {@code {"element", value}}, or {@code null} if cancelled.
     */
    String[] selectJobOrElement(String prompt);

    /**
     * Shows a modal dialog for the ability user to name either one Job or one Category.
     * Returns {@code {"job", value}} or {@code {"category", value}}, or {@code null} if cancelled.
     */
    String[] selectJobOrCategory(String prompt);

    /**
     * Reveals the top {@code reveal} cards of the active player's deck.
     * The player may add up to {@code maxAdd} Characters matching {@code jobFilter},
     * {@code categoryFilter}, {@code cardNameFilter}, {@code typeFilter}, or {@code orElementFilter}
     * (treated as a disjunction across the non-null filters) to their hand; the rest go to the
     * bottom of the deck in any order.  Pass {@code null} for unused filters.
     * {@code typeFilter} may be {@code "Monster"}, {@code "Forward"}, {@code "Backup"},
     * or {@code "Character"} (matches any character type).
     * {@code maxCost} restricts eligible cards to those with cost ≤ that value; {@code -1} = no restriction.
     * <p>
     * Note the two element parameters differ: {@code elementFilter} is an AND-gate — an eligible
     * card must contain that element <em>in addition</em> to matching the disjunction (e.g. "Fire
     * Forward"). {@code orElementFilter} is instead one of the disjunction's terms — a card is
     * eligible if it contains that element <em>or</em> matches any other filter (e.g. "Water or
     * Category X card"). Both are bar-separated; pass {@code null} to disable.
     */
    default void revealTopAddUpToMatchingRestBottom(int reveal, int maxAdd,
            String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter, int maxCost,
            String elementFilter, String orElementFilter) {
        revealTopAddUpToMatchingRestBottom(reveal, maxAdd, jobFilter, categoryFilter, cardNameFilter,
                typeFilter, maxCost, elementFilter, orElementFilter, false);
    }

    /**
     * As above, but with {@code mustAdd} the take is an instruction rather than an offer: the
     * player still chooses <em>which</em> of the revealed cards to take, and may take fewer than
     * {@code maxAdd} only because fewer qualify, but cannot decline one that does.
     *
     * <p>"Add 1 Category VI Character among them to your hand" is not the same sentence as "Add
     * <em>up to</em> 1", and the two were reaching this method indistinguishable — the count has
     * always been read as a ceiling, which is right, but the ceiling is not the whole instruction.
     * 109 printings across the reveal-add family say the first and 19 say the second; every one of
     * the 109 could be declined outright.
     *
     * <p>Distinct from {@link #revealTopAddAllMatchingRestBottom}, which is mandatory in a stronger
     * sense: there the take is settled before the dialog opens, because every match goes to hand
     * and there is nothing to choose. Here the cap still binds, so which cards to take is a real
     * decision and only declining is refused.
     */
    void revealTopAddUpToMatchingRestBottom(int reveal, int maxAdd,
            String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter, int maxCost,
            String elementFilter, String orElementFilter, boolean mustAdd);

    /**
     * The cost-floor form of {@link #revealTopAddUpToMatchingRestBottom}: "Reveal the top 5 cards of
     * your deck. Add up to 3 Characters of cost 5 or more among them to your hand and return the
     * other cards to the bottom of your deck in any order." — 11-023H Verstael.
     */
    void revealTopAddUpToTypeMinCostRestBottom(int reveal, int maxAdd, String typeFilter, int minCost,
            boolean mustAdd);

    /** Convenience overload without the disjunct element filter (passes {@code null}). */
    default void revealTopAddUpToMatchingRestBottom(int reveal, int maxAdd,
            String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter, int maxCost,
            String elementFilter) {
        revealTopAddUpToMatchingRestBottom(reveal, maxAdd, jobFilter, categoryFilter, cardNameFilter, typeFilter, maxCost, elementFilter, null);
    }

    /** Convenience overload without element filter (passes {@code null}). */
    default void revealTopAddUpToMatchingRestBottom(int reveal, int maxAdd,
            String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter, int maxCost) {
        revealTopAddUpToMatchingRestBottom(reveal, maxAdd, jobFilter, categoryFilter, cardNameFilter, typeFilter, maxCost, null, null);
    }

    /** Convenience overload with no cost or element restriction. */
    default void revealTopAddUpToMatchingRestBottom(int reveal, int maxAdd,
            String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter) {
        revealTopAddUpToMatchingRestBottom(reveal, maxAdd, jobFilter, categoryFilter, cardNameFilter, typeFilter, -1, null, null);
    }

    /**
     * "Reveal the top N cards of your deck. Add <b>all</b> [matching] among them to your hand and
     * return the other cards to the bottom of your deck in any order." — 9-051R Fat Chocobo.
     *
     * <p>Unlike {@link #revealTopAddUpToMatchingRestBottom} the take is not a choice: every
     * revealed card matching the filters goes to hand, and the player only orders the remainder.
     * Reveal no match and none is taken; reveal five and all five are.
     */
    void revealTopAddAllMatchingRestBottom(int reveal,
            String jobFilter, String categoryFilter, String cardNameFilter, String typeFilter);

    /**
     * "Reveal the top N cards of your deck. Add all the [matching] among them to your hand and put
     * the rest of the cards into the Break Zone." — 29-095H Ramuh (XVI), whose match is a union
     * ("the Lightning cards and Category XVI cards"), hence a predicate. No choice is involved.
     */
    void revealTopAddAllMatchingRestBz(int reveal, Predicate<CardData> matches, String matchDesc);

    /**
     * "Reveal the top {@code reveal} cards of your deck. Remove 1 [Category {@code categoryFilter}]
     * card among them from the game and return the other cards to the bottom of your deck in any
     * order. You can cast it at any time you could normally cast it this turn." — Snow 18-109C, and
     * Warrior of Light 20-004C with {@code categoryFilter} null.
     *
     * <p>The removal and the casting permission are one effect, not two: the card is removed so it
     * can be cast, and the permission is what the sentence is for. It is registered as a
     * {@link PlayableEntry} over the removed-from-game zone that expires at end of turn — so an
     * uncast card simply stops being offered and stays where it is, removed from the game.
     *
     * @param categoryFilter category a revealed card must match to be removable, or {@code null}
     *                       to offer every revealed card.
     * @param costReduction  CP knocked off the removed card's cost when it is cast, 0 for none —
     *                       Helena Leonis 22-052H discounts hers by 2.
     */
    void revealTopNRemoveOneFromGameCastableThisTurnRestBottom(int reveal, String categoryFilter,
            int costReduction);

    /**
     * Lets the ability's controller cast {@code card}, already removed from the game — a
     * {@link PlayableEntry} over the removed-from-game zone, as
     * {@link #revealTopNRemoveOneFromGameCastableThisTurnRestBottom} registers. 12-019R
     * Amidatelion: "If that card's cost is 4 or less, you may cast it without paying the cost this
     * turn." 27-015R Bakool Ja Ja: "During this game, you can cast it at any time you could
     * normally cast it."
     *
     * @param freeCast     {@code true} for "without paying the cost"
     * @param thisTurnOnly {@code true} for "this turn"; {@code false} for "during this game"
     */
    void makeRemovedCardCastable(CardData card, boolean freeCast, boolean thisTurnOnly);

    /**
     * Reveals the top {@code reveal} cards of the player's deck.  The player may add up to
     * {@code maxAdd} of them to hand, excluding any card whose name equals {@code excludeName}.
     * All remaining revealed cards go to the Break Zone.
     */
    void revealTopAddUpToExcludingNameRestBz(int reveal, int maxAdd, String excludeName);

    /**
     * "Reveal the top {@code reveal} cards of your deck. Add up to {@code maxAdd}
     * [Category {@code categoryFilter}] [{@code typeFilter}] among them to your hand and put the
     * rest of the cards into the Break Zone." — Nael 9-014L, Zenos 14-015R and their family.
     *
     * <p>The positive counterpart of {@link #revealTopAddUpToExcludingNameRestBz}: same shape, but
     * what may be taken is stated rather than excepted. Either filter may be {@code null}, and with
     * both null every revealed card may be taken.
     */
    void revealTopAddUpToMatchingRestBz(int reveal, int maxAdd, String categoryFilter,
            String typeFilter);

    /**
     * "Reveal the top {@code reveal} cards of your deck. Add up to {@code maxAdd} [filtered] among
     * them to your hand. Then shuffle the other cards and return them to the bottom of your deck."
     * — Bartz 27-110H, Ace 9-003L.
     *
     * <p>The shuffle is of the <b>revealed remainder</b>, not of the deck. What the player did not
     * take goes under the deck in an order nobody knows, which is the difference between this and
     * the "return the other cards to the bottom of your deck in any order" endings, where the
     * player orders them and therefore does know.
     *
     * @param excludeName a card name that may <em>not</em> be taken, or {@code null} — Ace 9-003L
     *                    may not take another Ace, the only exclusion this family prints.
     */
    void revealTopAddUpToMatchingRestShuffledBottom(int reveal, int maxAdd, String jobFilter,
            String categoryFilter, String typeFilter, String excludeName);

    /**
     * "Reveal the top {@code reveal} cards of your deck. Remove 1 card with Warp among them from
     * the game and place {@code counters} Warp Counter(s) on it. Then shuffle the other cards and
     * return them to the bottom of your deck." — Setzer 29-103H.
     *
     * <p>The removed card goes to the Warp zone rather than the plain removed-from-game pile,
     * because a Warp Counter is what that zone is: it ticks down each turn and the card becomes
     * castable when it runs out. Setzer places one counter, not the card's printed Warp value —
     * the point of the ability is that it arrives a turn away whatever it would normally cost.
     */
    void revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(int reveal, int counters);

    /**
     * Points of damage the player resolving this effect has received.
     *
     * <p>The seat-relative form of {@link #p1DamageCount()} / {@link #p2DamageCount()}, for effects
     * printed as "you have received" — which read the controller's damage whichever seat resolves
     * them, and would otherwise have to know which one they were.
     */
    int ownDamageCount();

    /**
     * Whether the card whose arrival is being resolved reached the field without paying CP for it.
     *
     * <p>Answered from the same signal the engine's "enters ... not from hand" triggers already
     * use: a card placed as a direct result of being cast from hand paid for itself, and one put
     * onto the field by an effect did not. Cid (FFBE) 10-052L is the card that asks.
     *
     * <p>The one case it does not separate is a card <em>cast</em> from hand without paying — Leo
     * 16-126R, Mind Flayer 15-120H and Nanaa Mihgo 22-048H can each do that to a Forward. Those
     * read as paid here. Distinguishing them would need a second flag threaded through all two
     * dozen writers of the first, where one missed site is a silently wrong answer; the engine
     * draws the line in this one place, and this question is answered consistently with it.
     */
    boolean triggeringCardEnteredWithoutPayingCost();

    /**
     * The current power of the card whose arrival fired the watcher being resolved, or {@code 0}
     * when there is none or it has already left the field.
     *
     * <p>Read by "the Forward that entered the field deals damage equal to its power" — Noctis
     * 18-139S — where the arriving card is the source of the damage and the target is chosen
     * separately. Effective power, not printed: a Forward that arrived under a buff hits for what
     * it is worth when the ability resolves.
     */
    int triggeringEnteredCardPower();

    /**
     * The field slot of the Forward whose arrival fired the watcher being resolved, found by
     * identity on either side, or {@code null} when there is none or it is no longer a Forward on
     * the field. 14-038H Lugae's "that Forward gains +2000 power and Brave".
     */
    ForwardTarget triggeringEnteredForwardTarget();

    /**
     * The card whose arrival fired the watcher being resolved, wherever it is now, or {@code null}
     * — 9-038R Rinoa's "If the Forward is Card Name Squall".
     */
    CardData triggeringEnteredCard();

    /**
     * Whether {@code card} last entered the field while an ability of a Character in
     * {@code category} was resolving — 26-035R Snow's "entered the field due to an ability of a
     * Category XIII Character". By identity; {@code false} for a card cast, or put out by a Summon.
     */
    boolean enteredFieldByAbilityOfCategory(CardData card, String category);

    /**
     * The Card Name form of {@link #enteredFieldByAbilityOfCategory}: whether {@code card} last
     * entered the field while an ability of a Character named {@code cardName} was resolving —
     * 27-032R Laguna's "entered the field due to the ability of Card Name Squall".
     */
    boolean enteredFieldByAbilityOfCardName(CardData card, String cardName);

    /**
     * The cards discarded for CP to pay for {@code card}, or an empty list when {@code card} was not
     * the last card paid for — 9-002H Ifrita's Break Zone "before paying the cost". Owner-checked by
     * identity like {@link #cardsDiscardedToCast}.
     */
    List<CardData> cardsDiscardedToCastList(CardData card);

    /**
     * The cards the current ability's cost removed from the game ("Remove the top 3 cards of your
     * deck from the game: …") — 29-098R Quina's "If a Category IX card is removed by this ability's
     * cost". The same record "you can cast [X] removed by this ability's cost" reads.
     */
    List<CardData> cardsRemovedByThisAbilitysCost();

    /**
     * How many cards the ability user has drawn this turn — 15-122L Mog (VI)'s "if you have drawn 4
     * or more cards". {@link PlayerTurnState#cardsDrawnThisTurn}.
     */
    int selfCardsDrawnThisTurn();

    /**
     * How many 《C》 the ability user has paid this turn — 20-129H Spiritus's "if you have paid 2 or
     * more 《C》 this turn". {@link PlayerTurnState#crystalsPaidThisTurn}.
     */
    int selfCrystalsPaidThisTurn();

    /**
     * Asks the resolving player to reveal any number of cards from their hand, and answers how many
     * <em>different Elements</em> were among them.
     *
     * <p>Nothing leaves the hand — revealing shows the cards and puts them back. Ace 16-002H is the
     * card: it deals 3000 for each Element revealed, so the count is the whole point and the cards
     * themselves need not travel any further than the log.
     *
     * <p>A multi-Element card contributes every Element it prints, and revealing nothing answers 0.
     */
    int revealAnyNumberFromHandDistinctElements();

    /**
     * "reveal any number of [kind] from your hand" where the count revealed is what the effect
     * reads — 19-080R Vivi's "Lightning cards", 12-089C Dragoon's "Job Dragoon or Card Name
     * Dragoon". Only cards {@code eligible} accepts are offered; nothing leaves the hand.
     *
     * @param label names the kind in the prompt and the log, e.g. "Lightning card"
     * @return how many were revealed; 0 when none were held or none were chosen
     */
    int revealAnyNumberFromHandMatching(Predicate<CardData> eligible, String label);

    /**
     * The same reveal as {@link #revealAnyNumberFromHandDistinctElements}, answered as how many
     * cards of <em>each</em> Element were shown rather than how many Elements appeared — keyed by
     * lowercase Element name, with absent meaning zero. Arciela 18-128H is the card: it asks two
     * separate questions of one reveal ("3 or more Fire cards", "3 or more Water cards").
     *
     * <p>One reveal, not one per question, and that is the whole reason this exists beside its
     * sibling rather than being called twice. Arciela's own reminder text settles it — "(If you
     * reveal 3 or more cards of each Element, both effects will be triggered.)" — so the player is
     * asked once and every threshold is measured against that same answer.
     *
     * <p>A multi-Element card counts once for each Element it prints, which is what makes Arciela
     * able to satisfy both thresholds off one Water/Fire card: a card of two Elements is a card of
     * each of them. Revealing nothing answers an empty map, and "you may" declining is exactly
     * that.
     */
    Map<String, Integer> revealAnyNumberFromHandElementCounts();

    /**
     * Reveals the top card of the opponent's deck and returns its printed cost, or {@code -1} when
     * their deck is empty — 12-042C Cactuar, the corpus's only effect that reads a cost off the
     * opponent's top card.
     *
     * <p>The cost twin of {@link #revealOpponentTopCardIsType}, and like it the card stays where it
     * is: a reveal is public information, not a move. {@code -1} rather than 0 for an empty deck,
     * because 0 is a cost a real card can have and Cactuar's low arm would deal damage for it.
     */
    int revealOpponentTopCardCost();

    /**
     * Reveals the top card of the opponent's deck and answers whether it is of {@code type}.
     *
     * <p>The card is shown and left where it is — revealing moves nothing, so the opponent's next
     * draw is the card both players have just seen. An empty deck reveals nothing and answers
     * {@code false}, which sends Shinryu 14-115L down its "is not a Forward" branch.
     *
     * @param type one of {@code "Forward"}, {@code "Backup"}, {@code "Monster"}, {@code "Summon"}
     *             or {@code "Character"} (Forwards, Backups and Monsters together)
     */
    boolean revealOpponentTopCardIsType(String type);

    /**
     * "Reveal the top {@code reveal} cards of your deck. Play up to {@code maxPlay} Category
     * {@code category} {@code type} among them onto the field. Then, shuffle the other cards
     * revealed and return them to the bottom of your deck. The {@code type}'s Element becomes
     * {@code element} and it gains Job {@code job}." — Chaos Advent 27-006R.
     *
     * <p>One method rather than a reveal followed by a grant, because the grant is about the card
     * this reveal played and nothing else names it. Both halves are permanent, as the card's
     * "(This effect does not end at the end of the turn.)" says, and both are applied to the played
     * instance rather than by name — two copies of one card must not both be caught.
     *
     * <p>Play nothing and nothing is granted: the reveal may turn up no eligible card at all, and
     * "up to" allows declining one that it does.
     */
    void revealTopNPlayCategoryTypeRestShuffledBottomGrantElementJob(int reveal, int maxPlay,
            String category, String type, String element, String job);

    /**
     * Reveals the top {@code reveal} cards of the player's deck and takes up to one of each card
     * type in {@code types} to hand — "Add 1 Forward, 1 Backup, and 1 Summon among them to your
     * hand" (10-138S Ramza). Every revealed card not taken goes to the Break Zone.
     *
     * <p>A quota per type, not a count over one filter: two revealed Forwards fill the Forward
     * quota once and the second is broken. A type listed twice asks for two of it, which is why
     * the list arrives as printed rather than as a set.
     */
    void revealTopAddOnePerTypeToHandRestBz(int reveal, java.util.List<String> types);

    /**
     * Reveals the top {@code reveal} cards and lets the player take cards against several separate
     * per-Element allowances -- "Add up to 1 Wind card and up to 1 Earth card among them to your
     * hand" (Shantotto 14-067H, Terra 27-014H, Cindy 27-063H). What is not taken goes to the Break
     * Zone when {@code restToBreakZone}, and otherwise to the bottom of the deck in an order the
     * player chooses.
     *
     * <p>The Element sibling of {@link #revealTopAddOnePerTypeToHandRestBz}, and it needs its own
     * method for a reason that one does not have to think about: card types are mutually exclusive,
     * so each revealed card answers to at most one quota, while a Wind/Earth multicard answers to
     * two of Shantotto's and may still be taken only once. See {@link RevealQuota}.
     *
     * <p>Distinct from passing a bar-separated element filter with a count of 2, which would let a
     * player take two Wind cards -- the thing these printings are worded to prevent.
     */
    void revealTopAddPerElementQuota(int reveal, java.util.List<RevealQuota> quotas,
            boolean restToBreakZone);

    /**
     * Turns cards over from the top of the deck one at a time until {@code count} cards matching
     * the filters have been revealed, plays them onto the field, and shuffles everything else
     * revealed to the bottom of the deck — 7-106L Agrias and 20-001R Ardyn.
     *
     * <p>Not a draw: an empty deck simply ends the search with fewer cards found (or none), and
     * costs the player nothing.
     *
     * @param count       how many matching cards to find; the search stops at the first
     *                    {@code count} of them, or when the deck runs out
     * @param type        printed card type the match must be — "Character" accepts all three rows
     * @param maxCost     cost ceiling a match must be at or under; {@code -1} for no ceiling
     * @param excludeName card name that cannot be a match, or {@code null}
     */
    void flipUntilCharactersPlayOntoFieldRestShuffleBottom(int count, String type, int maxCost,
            String excludeName);

    /**
     * Grants all Forwards controlled by the acting player the given {@code job} until end of turn.
     */
    void grantAllControlledForwardsJobUntilEOT(String job);

    /**
     * Grants all Forwards controlled by the acting player the given {@code element} until end of
     * turn. Temporarily overrides each Forward's element; reverted at end of turn.
     */
    void grantAllControlledForwardsElementUntilEOT(String element);

    /**
     * Grants the Forward at {@code t} the given {@code job} until the end of the turn.
     * No-op for Backup and Monster targets.
     */
    void grantJobUntilEndOfTurn(ForwardTarget t, String job);

    /**
     * Changes {@code source}'s element to {@code element} and grants it Job {@code job}
     * until the end of the turn. {@code source} must currently be in a Forward slot.
     * Both changes are reverted at end of turn.
     */
    void changeSourceCardElementAndJobUntilEOT(CardData source, String element, String job);

    /**
     * Changes {@code source}'s element to {@code element} until the end of the turn, whichever row
     * of the field it is in: 12-105L Yuna is a Forward, 7-071R Shantotto a Backup.
     */
    void changeSourceCardElementUntilEOT(CardData source, String element);

    /**
     * Grants all Forwards the controller controls the ability to form a party with Forwards of
     * any Element until the end of the turn.
     */
    void grantForwardsPartyAnyElementThisTurn();

    /**
     * Doubles the incoming damage taken by the Forward at {@code t} for the rest of this turn.
     * Stacks multiplicatively if called multiple times on the same target.
     */
    void doubleForwardIncomingDamageThisTurn(ForwardTarget t);

    /**
     * Marks the Forward at {@code t} so that the next damage it deals to a Forward this turn
     * is doubled.  The effect is consumed on the first damage event.
     */
    void doubleForwardNextOutgoingDamage(ForwardTarget t);

    /**
     * Doubles all outgoing ability damage dealt by the active player for the rest of this turn.
     * Stacks multiplicatively if called more than once.
     */
    void doublePlayerAbilityOutgoingDamage();

    /** Returns {@code true} if the summon currently resolving was cast with its optional extra cost paid. */
    boolean wasExtraCostPaid();

    /**
     * Returns the power of the Forward removed from the Break Zone as the extra cost.
     * Used by Titan's "deal it damage equal to the power of the Forward removed by the extra cost."
     * Returns {@code 0} if the extra cost was not paid or no Forward was removed.
     */
    int extraCostRemovedCardPower();

    /**
     * The power of the Forward revealed from hand to pay this ability's {@link RevealCost}, or
     * {@code 0} when none was — Rinoa 18-097R's Angelo Cannon deals damage equal to it.
     */
    int revealedForwardPower();

    /**
     * How many different Elements the CP paid for the action ability resolving came in — 27-062L
     * Krile (XIV)'s "If the cost to use this ability was paid with CP of 3 or more different
     * Elements". A Multi-Element card counts as whichever of its Elements gives the most;
     * {@code 0} when no CP was paid, or nothing resolving was paid for.
     */
    int abilityPaymentElementCount();

    /**
     * Returns the cost of the card discarded from hand as the extra cost (Fenrir).
     * Returns {@code 0} if the extra cost was not paid via a hand discard.
     */
    int extraCostDiscardedCardCost();
}
