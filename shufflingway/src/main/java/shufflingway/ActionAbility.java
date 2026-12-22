package shufflingway;

import java.util.List;

/**
 * A single parsed Action Ability or Special Ability from a card's text_en.
 *
 * <p>Action abilities follow the format:
 * <pre>  CostTokens: EffectText</pre>
 *
 * <p>Special abilities add a named header and additionally require the player
 * to discard a card with the same name as the activating card:
 * <pre>  [[s]]Name[[/]] CostTokens: EffectText</pre>
 *
 * <h3>Cost token semantics</h3>
 * <ul>
 *   <li>{@link #cpCost} — CP elements the player must pay (element names or {@code ""}
 *       for generic CP).  Excludes {@code Dull} and {@code S} tokens.</li>
 *   <li>{@link #requiresDull} — {@code true} when {@code 《Dull》} appears in the cost
 *       (the card itself must be dulled as part of payment).</li>
 *   <li>{@link #isSpecial} — {@code true} when {@code [[s]]…[[/]]} markup is present
 *       or {@code 《S》} appears in the cost.  Requires discarding a same-name card
 *       from hand in addition to the other costs.</li>
 *   <li>{@link #crystalCost} — number of Crystals the player must spend ({@code 《C》} tokens).</li>
 *   <li>{@link #selfMillCost} — {@code > 0}: put the top N cards of the deck into the Break Zone as cost.</li>
 *   <li>{@link #xCost} — how many times {@code 《X》} appears in the cost.  The player may pay any
 *       amount of CP beyond the fixed requirements; that surplus becomes the value of X passed to
 *       effect resolution, at one CP per printed {@code 《X》} ({@link #xBoughtBy}): 8-078L Nacht's
 *       《X》《X》 costs 2 for each 1 of X.</li>
 *   <li>{@link #breakZoneCosts} — one entry per "put X into the Break Zone" cost item;
 *       empty when no such cost is present.</li>
 *   <li>{@link #discardCosts} — one entry per "discard X from hand" cost item;
 *       empty when no such cost is present.</li>
 *   <li>{@link #removeFromGameCosts} — one entry per "remove X from the game" cost item;
 *       empty when no such cost is present.</li>
 *   <li>{@link #dullForwardCosts} — one entry per "Dull N [active] [elem] Forward(s)" cost item;
 *       empty when no such cost is present.</li>
 * </ul>
 *
 * <p>{@link #effectText} is stored as a raw string for now and will be parsed
 * into discrete effects in a future iteration.
 */
public record ActionAbility(
        String                  abilityName,          // "" for regular abilities; named (e.g. "Mug") for specials
        boolean                 requiresDull,          // 《Dull》 present in cost
        boolean                 isSpecial,             // [[s]]…[[/]] or 《S》 present — requires same-name hand discard
        int                     crystalCost,           // number of Crystals the player must spend (《C》 tokens)
        int                     selfMillCost,          // > 0: put top N cards of deck into Break Zone as cost
        int                     xCost,                 // number of 《X》 tokens — surplus CP beyond fixed costs, divided by it, becomes X
        List<String>            cpCost,                // CP cost elements (element names or "" for generic)
        List<BreakZoneCost>     breakZoneCosts,        // "put X into the Break Zone" costs (may be empty)
        List<DiscardCost>       discardCosts,          // "discard X" hand-card costs (may be empty)
        List<RemoveFromGameCost> removeFromGameCosts,  // "remove X from the game" costs (may be empty)
        List<ReturnToHandCost>   returnToHandCosts,    // "return X to its owner's hand" costs (may be empty)
        List<CounterCost>        counterCosts,         // "remove N [Name] Counter(s) from [CardName]" costs
        List<DullForwardCost>    dullForwardCosts,     // "Dull N [active] [elem] Forward(s)" costs (may be empty)
        boolean                 yourTurnOnly,          // "can only use this ability during your turn" restriction
        boolean                 opponentTurnOnly,      // "can only use this ability during your opponent's turn" restriction
        boolean                 oncePerTurn,           // "can only use this ability once per turn" restriction
        boolean                 mainPhaseOnly,         // "can only use this ability during your Main Phase" restriction
        String                  whileCardAttacking,    // non-null = named card must be among the declared attackers
        String                  whileCardBlocking,     // non-null = named P1 forward must be the declared blocker
        boolean                 whilePartyAttacking,   // true = the declared attackers must number ≥ 2
        boolean                 whileCardInHand,       // true = ability can only be activated while this card is in hand
        boolean                 hasBlockingTargetEffect, // true = effect targets a Forward blocking a named card/job
        String                  effectText,            // raw effect text — future work will parse this further
        int                     damageThreshold,       // > 0: only usable when controlling player has ≥ this many damage counters
        ControlCondition        controlCondition,      // null = no "if you control X" restriction; non-null = must be satisfied
        String                  cpBackupElement,       // null = no restriction; "" = any Backup CP; "Wind" etc. = specific element
        String                  cpAllowedElements,     // null = no restriction; "Fire|Ice|Lightning" = only these elements (source-agnostic)
        boolean                 sourceInBattle,        // true = source card must be in Battle (attacking or blocking) to activate
        boolean                 requiresOppDiscardedThisTurn, // true = opponent must have discarded from hand via P1's Summons/abilities this turn
        boolean                 requiresCastSummonThisTurn,   // true = controller must have cast a Summon this turn
        String                  requiresElementForwardEnteredThisTurn, // null = no restriction; else = element (lower-case) that must have entered your field this turn
        String                  requiresCardNameEnteredThisTurn,      // null = no restriction; else = card name that must have entered your field this turn
        String                  breakZoneOnly,                // null = usable from field; non-null = card name that must be in the Break Zone (can only activate from BZ)
        boolean                 requiresOpponentEmptyHand,    // true = can only use when opponent has no cards in hand
        boolean                 requiresSelfEmptyHand,        // true = can only use when controller has no cards in hand
        String                  requiresNamedCardTookDamageThisTurn, // null = no restriction; non-null = card name that must have received damage this turn
        boolean                 requiresSelfReceivedDamageThisTurn,  // true = controller must have received ≥1 point of game damage this turn
        boolean                 requiresForwardPutToBZThisTurn,      // true = a Forward the controller controlled must have been put from the field into the BZ this turn
        String                  requiresJobPutToBZThisTurn,          // null = no restriction; else = job name (lower-case) of which a controlled card must have been put from the field into the BZ this turn
        String                  blockerForAttacker,           // null = no restriction; non-null = that named attacker must currently have a blocker declared against it (substep 3 only)
        String                  ownBreakZoneNameRequired,     // null = no restriction; non-null = named card must be in the controller's own BZ (ability used from the field)
        String                  counterScaleName,             // null = normal; non-null = counter type name (e.g. "Monster") whose count on the source card becomes xValue at activation, captured before BZ cost is paid
        int                     minCounterRequired,           // 0 = no restriction; >0 = min counter count needed to activate
        String                  minCounterType,               // null = no restriction; else = counter type name (e.g. "Monster") that must appear in sufficient quantity
        int                     maxOpponentHandSize,          // -1 = no restriction; >=0 = opponent's hand must have at most this many cards
        boolean                 requiresSourceIsForward,      // true = source card must currently be acting as a Forward (for Monster cards that temporarily become Forwards)
        int                     maxCounterAllowed,            // -1 = no restriction; >=0 = source card must have ≤ this many of maxCounterType to activate
        String                  maxCounterType,               // null = no restriction; else = counter type name (e.g. "Flyer")
        String                  inlineCostReductionJob,       // null = no modifier; else = job name for "reduced by 1 for each Job X other than Y you control"
        String                  inlineCostReductionExcludeName, // null = no exclusion; else = card name excluded from the reduction count
        boolean                 requiresOwnWarpCard,          // true = ability disabled when the controller has no cards in the Warp zone
        boolean                 usableByEitherPlayer,         // "Each player can use this ability." — the non-controller may also activate it, paying costs from their own resources
        int                     requiresSelfPowerAtLeast,     // 0 = no restriction; >0 = source's current power must be at least this to activate
        String                  bottomOfDeckCostCardName,     // null = no such cost; else the card named by "put X at the bottom of its owner's deck" (Bartz 19-048C)
        RevealCost              revealCost,                   // null = no such cost; else the "reveal N X in your hand" payment (Rinoa 18-097R)
        int                     requiresSelfDamageAtLeast     // 0 = no restriction; >0 = source must have received at least this much damage (12-017H Magissa, 20-053H Number 128)
) {
    /** Whether 《X》 appears in the cost. */
    public boolean hasXCost() {
        return xCost > 0;
    }

    /** The X that {@code surplus} CP beyond the fixed cost buys; 0 when the cost has no 《X》. */
    public int xBoughtBy(int surplus) {
        return xCost > 0 ? Math.max(0, surplus) / xCost : 0;
    }

    /**
     * Compatibility constructor preserving the prior 53-arg signature; no self-damage restriction.
     * Only three printings carry one, applied by {@link #withSelfDamageAtLeast}.
     */
    public ActionAbility(String abilityName, boolean requiresDull, boolean isSpecial, int crystalCost,
            int selfMillCost, boolean hasXCost, List<String> cpCost, List<BreakZoneCost> breakZoneCosts,
            List<DiscardCost> discardCosts, List<RemoveFromGameCost> removeFromGameCosts,
            List<ReturnToHandCost> returnToHandCosts, List<CounterCost> counterCosts,
            List<DullForwardCost> dullForwardCosts, boolean yourTurnOnly, boolean opponentTurnOnly,
            boolean oncePerTurn, boolean mainPhaseOnly, String whileCardAttacking, String whileCardBlocking,
            boolean whilePartyAttacking, boolean whileCardInHand, boolean hasBlockingTargetEffect,
            String effectText, int damageThreshold, ControlCondition controlCondition,
            String cpBackupElement, String cpAllowedElements, boolean sourceInBattle,
            boolean requiresOppDiscardedThisTurn, boolean requiresCastSummonThisTurn,
            String requiresElementForwardEnteredThisTurn, String requiresCardNameEnteredThisTurn,
            String breakZoneOnly, boolean requiresOpponentEmptyHand, boolean requiresSelfEmptyHand,
            String requiresNamedCardTookDamageThisTurn, boolean requiresSelfReceivedDamageThisTurn,
            boolean requiresForwardPutToBZThisTurn, String requiresJobPutToBZThisTurn,
            String blockerForAttacker, String ownBreakZoneNameRequired, String counterScaleName,
            int minCounterRequired, String minCounterType, int maxOpponentHandSize,
            boolean requiresSourceIsForward, int maxCounterAllowed, String maxCounterType,
            String inlineCostReductionJob, String inlineCostReductionExcludeName,
            boolean requiresOwnWarpCard, boolean usableByEitherPlayer, int requiresSelfPowerAtLeast,
            String bottomOfDeckCostCardName, RevealCost revealCost) {
        this(abilityName, requiresDull, isSpecial, crystalCost, selfMillCost, hasXCost ? 1 : 0, cpCost,
                breakZoneCosts, discardCosts, removeFromGameCosts, returnToHandCosts, counterCosts,
                dullForwardCosts, yourTurnOnly, opponentTurnOnly, oncePerTurn, mainPhaseOnly,
                whileCardAttacking, whileCardBlocking, whilePartyAttacking, whileCardInHand,
                hasBlockingTargetEffect, effectText, damageThreshold, controlCondition, cpBackupElement,
                cpAllowedElements, sourceInBattle, requiresOppDiscardedThisTurn, requiresCastSummonThisTurn,
                requiresElementForwardEnteredThisTurn, requiresCardNameEnteredThisTurn, breakZoneOnly,
                requiresOpponentEmptyHand, requiresSelfEmptyHand, requiresNamedCardTookDamageThisTurn,
                requiresSelfReceivedDamageThisTurn, requiresForwardPutToBZThisTurn, requiresJobPutToBZThisTurn,
                blockerForAttacker, ownBreakZoneNameRequired, counterScaleName, minCounterRequired,
                minCounterType, maxOpponentHandSize, requiresSourceIsForward, maxCounterAllowed,
                maxCounterType, inlineCostReductionJob, inlineCostReductionExcludeName, requiresOwnWarpCard,
                usableByEitherPlayer, requiresSelfPowerAtLeast, bottomOfDeckCostCardName, revealCost, 0);
    }

    /**
     * Compatibility constructor preserving the prior 51-arg signature; no bottom-of-deck cost.
     * Only Bartz 19-048C prints one, so every other construction site reads as it did.
     */
    public ActionAbility(String abilityName, boolean requiresDull, boolean isSpecial, int crystalCost,
            int selfMillCost, boolean hasXCost, List<String> cpCost, List<BreakZoneCost> breakZoneCosts,
            List<DiscardCost> discardCosts, List<RemoveFromGameCost> removeFromGameCosts,
            List<ReturnToHandCost> returnToHandCosts, List<CounterCost> counterCosts,
            List<DullForwardCost> dullForwardCosts, boolean yourTurnOnly, boolean opponentTurnOnly,
            boolean oncePerTurn, boolean mainPhaseOnly, String whileCardAttacking, String whileCardBlocking,
            boolean whilePartyAttacking, boolean whileCardInHand, boolean hasBlockingTargetEffect,
            String effectText, int damageThreshold, ControlCondition controlCondition,
            String cpBackupElement, String cpAllowedElements, boolean sourceInBattle,
            boolean requiresOppDiscardedThisTurn, boolean requiresCastSummonThisTurn,
            String requiresElementForwardEnteredThisTurn, String requiresCardNameEnteredThisTurn,
            String breakZoneOnly, boolean requiresOpponentEmptyHand, boolean requiresSelfEmptyHand,
            String requiresNamedCardTookDamageThisTurn, boolean requiresSelfReceivedDamageThisTurn,
            boolean requiresForwardPutToBZThisTurn, String requiresJobPutToBZThisTurn,
            String blockerForAttacker, String ownBreakZoneNameRequired, String counterScaleName,
            int minCounterRequired, String minCounterType, int maxOpponentHandSize,
            boolean requiresSourceIsForward, int maxCounterAllowed, String maxCounterType,
            String inlineCostReductionJob, String inlineCostReductionExcludeName,
            boolean requiresOwnWarpCard, boolean usableByEitherPlayer, int requiresSelfPowerAtLeast) {
        this(abilityName, requiresDull, isSpecial, crystalCost, selfMillCost, hasXCost, cpCost,
                breakZoneCosts, discardCosts, removeFromGameCosts, returnToHandCosts, counterCosts,
                dullForwardCosts, yourTurnOnly, opponentTurnOnly, oncePerTurn, mainPhaseOnly,
                whileCardAttacking, whileCardBlocking, whilePartyAttacking, whileCardInHand,
                hasBlockingTargetEffect, effectText, damageThreshold, controlCondition, cpBackupElement,
                cpAllowedElements, sourceInBattle, requiresOppDiscardedThisTurn, requiresCastSummonThisTurn,
                requiresElementForwardEnteredThisTurn, requiresCardNameEnteredThisTurn, breakZoneOnly,
                requiresOpponentEmptyHand, requiresSelfEmptyHand, requiresNamedCardTookDamageThisTurn,
                requiresSelfReceivedDamageThisTurn, requiresForwardPutToBZThisTurn, requiresJobPutToBZThisTurn,
                blockerForAttacker, ownBreakZoneNameRequired, counterScaleName, minCounterRequired,
                minCounterType, maxOpponentHandSize, requiresSourceIsForward, maxCounterAllowed,
                maxCounterType, inlineCostReductionJob, inlineCostReductionExcludeName, requiresOwnWarpCard,
                usableByEitherPlayer, requiresSelfPowerAtLeast, null, null);
    }

    /**
     * A copy with every cost stripped and every restriction kept — the shape "use [it] without
     * paying the cost" produces (Wakka 16-138S, who buys it with Reel Counters).
     *
     * <p>Costs only. When the timing and legality clauses go too the ability stops being the one
     * the card prints: a once-per-turn ability would become repeatable and a your-turn-only one
     * usable on the opponent's turn, neither of which the waiver says anything about. The 《S》 flag
     * is a cost like the rest, so it clears with them — which is the point, since the waived
     * activation must not go back and ask for a same-named discard.
     */
    public ActionAbility withCostsWaived() {
        return new ActionAbility(abilityName(), false, false, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), null, null, requiresSelfDamageAtLeast());
    }

    /**
     * Whether the ability costs nothing at all — a printed 《0》 (11-018H Sabin). Checks the same
     * costs {@link #withCostsWaived} strips, so the two agree on what a cost is.
     */
    public boolean hasNoCost() {
        return !requiresDull() && !isSpecial() && crystalCost() == 0 && selfMillCost() == 0 && !hasXCost()
                && cpCost().isEmpty() && breakZoneCosts().isEmpty() && discardCosts().isEmpty()
                && removeFromGameCosts().isEmpty() && returnToHandCosts().isEmpty() && counterCosts().isEmpty()
                && dullForwardCosts().isEmpty() && bottomOfDeckCostCardName() == null && revealCost() == null;
    }

    /**
     * A copy with the 《S》 alone cleared and every other cost kept — what the payment dialog is shown
     * when "you can do so without paying 《S》" is open (17-002L Edgar), so it does not ask for a
     * same-named card. For display only: the payment is still handed the ability itself, which is
     * still a special ability to everything that asks.
     */
    public ActionAbility withSpecialCostWaived() {
        if (!isSpecial()) return this;
        return new ActionAbility(abilityName(), requiresDull(), false, crystalCost(),
                selfMillCost(), xCost(), cpCost(), breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), bottomOfDeckCostCardName(), revealCost(),
                requiresSelfDamageAtLeast());
    }

    /**
     * A copy carrying {@code newEffectText} in place of {@link #effectText()}, with every cost and
     * restriction left as printed. Used when an ability is lent to a card other than the one that
     * printed it and its text has to be re-pointed at the borrower
     * ({@code MainWindow.rfgJobSpecialAbilities}).
     */
    public ActionAbility withEffectText(String newEffectText) {
        if (newEffectText.equals(effectText())) return this;
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), xCost(), cpCost(), breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), newEffectText, damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), bottomOfDeckCostCardName(), revealCost(),
                requiresSelfDamageAtLeast());
    }

    /** A copy whose cost prints {@code count} 《X》 tokens (8-078L Nacht's 《X》《X》). */
    public ActionAbility withXCost(int count) {
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), count, cpCost(), breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), bottomOfDeckCostCardName(), revealCost(),
                requiresSelfDamageAtLeast());
    }

    /** A copy whose cost also reveals cards from hand (Rinoa 18-097R). */
    public ActionAbility withRevealCost(RevealCost cost) {
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), xCost(), cpCost(), breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), bottomOfDeckCostCardName(), cost,
                requiresSelfDamageAtLeast());
    }

    /** A copy whose cost also puts {@code cardName} at the bottom of its owner's deck. */
    public ActionAbility withBottomOfDeckCost(String cardName) {
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), xCost(), cpCost(), breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), cardName, revealCost(),
                requiresSelfDamageAtLeast());
    }

    /** A copy usable only once the source has received {@code damage} or more (Magissa 12-017H). */
    public ActionAbility withSelfDamageAtLeast(int damage) {
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), xCost(), cpCost(), breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(),
                ownBreakZoneNameRequired(), counterScaleName(), minCounterRequired(), minCounterType(),
                maxOpponentHandSize(), requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), bottomOfDeckCostCardName(), revealCost(),
                damage);
    }

    public ActionAbility {
        cpCost            = List.copyOf(cpCost);
        breakZoneCosts    = List.copyOf(breakZoneCosts);
        discardCosts      = List.copyOf(discardCosts);
        removeFromGameCosts = List.copyOf(removeFromGameCosts);
        returnToHandCosts   = List.copyOf(returnToHandCosts);
        counterCosts        = List.copyOf(counterCosts);
        dullForwardCosts    = List.copyOf(dullForwardCosts);
    }

    /**
     * Returns a copy of this ability with {@code reduction} generic CP slots removed from
     * {@link #cpCost}, floored at 0.  Used to apply inline cost-modifier text at activation time.
     */
    /**
     * A copy whose CP cost carries {@code increase} more generic CP — the tax The Emperor 20-092R
     * lays on the opposing side ("The cost required for the Characters opponent controls to use
     * action abilities is increased by 《2》").
     *
     * <p>Generic, because the printed 《2》 is generic: the extra may be paid with CP of any Element,
     * unlike the Element-specific entries the ability itself prints. That makes this the exact
     * inverse of {@link #withReducedCp}, which removes generic entries and leaves the Element ones
     * alone.
     */
    public ActionAbility withIncreasedCp(int increase) {
        if (increase <= 0) return this;
        List<String> raised = new java.util.ArrayList<>(cpCost());
        for (int i = 0; i < increase; i++) raised.add("");
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), xCost(), raised, breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(), ownBreakZoneNameRequired(),
                counterScaleName(), minCounterRequired(), minCounterType(), maxOpponentHandSize(),
                requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(), bottomOfDeckCostCardName(), revealCost(),
                requiresSelfDamageAtLeast());
    }

    public ActionAbility withReducedCp(int reduction) {
        if (reduction <= 0) return this;
        List<String> orig = cpCost();
        long genericCount = orig.stream().filter(String::isEmpty).count();
        int toRemove = (int) Math.min(reduction, genericCount);
        if (toRemove == 0) return this;
        List<String> reduced = new java.util.ArrayList<>(orig);
        for (int i = 0; i < toRemove; i++) reduced.remove("");
        return new ActionAbility(abilityName(), requiresDull(), isSpecial(), crystalCost(),
                selfMillCost(), xCost(), reduced, breakZoneCosts(), discardCosts(),
                removeFromGameCosts(), returnToHandCosts(), counterCosts(), dullForwardCosts(),
                yourTurnOnly(), opponentTurnOnly(), oncePerTurn(), mainPhaseOnly(),
                whileCardAttacking(), whileCardBlocking(), whilePartyAttacking(), whileCardInHand(),
                hasBlockingTargetEffect(), effectText(), damageThreshold(), controlCondition(),
                cpBackupElement(), cpAllowedElements(), sourceInBattle(), requiresOppDiscardedThisTurn(),
                requiresCastSummonThisTurn(), requiresElementForwardEnteredThisTurn(),
                requiresCardNameEnteredThisTurn(), breakZoneOnly(), requiresOpponentEmptyHand(),
                requiresSelfEmptyHand(), requiresNamedCardTookDamageThisTurn(), requiresSelfReceivedDamageThisTurn(),
                requiresForwardPutToBZThisTurn(), requiresJobPutToBZThisTurn(), blockerForAttacker(), ownBreakZoneNameRequired(),
                counterScaleName(), minCounterRequired(), minCounterType(), maxOpponentHandSize(),
                requiresSourceIsForward(), maxCounterAllowed(), maxCounterType(),
                inlineCostReductionJob(), inlineCostReductionExcludeName(), requiresOwnWarpCard(),
                usableByEitherPlayer(), requiresSelfPowerAtLeast(),
                // Carried explicitly: routing through the compatibility constructor would silently
                // drop the cost from the reduced copy.
                bottomOfDeckCostCardName(), revealCost(), requiresSelfDamageAtLeast());
    }

    /** Creates an action ability whose sole cost is "Put {@code bzCardName} into the Break Zone." */
    public static ActionAbility makeBzCostTempAbility(String bzCardName, String effectText) {
        return new ActionAbility(
            "", false, false, 0, 0, false,
            List.of(),
            List.of(new BreakZoneCost(bzCardName, 1, "")),
            List.of(), List.of(), List.of(), List.of(), List.of(),
            true, false, false, false,
            null, null, false, false, false,
            effectText,
            0, null, null, null, false, false, false, null, null, null, false, false, null, false, false, null, null, null, null, 0, null, -1, false, -1, null, null, null, false, false, 0
        );
    }
}
