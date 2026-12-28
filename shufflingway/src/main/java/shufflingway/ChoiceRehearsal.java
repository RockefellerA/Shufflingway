package shufflingway;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Makes an effect's choices as it goes on the Stack (rules 11.3.3, 11.6.5, 11.8.9) by running the
 * effect up to the first thing it would do. Every selection it asks for on the way is asked of the
 * player and recorded; the first call that is neither a selection nor a plain question about the
 * board ends the run, with nothing done.
 *
 * <p>For the effects one {@link TargetSpec} cannot state — two sets of cards, a pool drawn from two
 * zones, a ceiling counted off the board — so their choice is read off the parser that will resolve
 * them, not off a second reading of the text. {@link ActionResolver#preSelectTargets} still makes
 * the single-set choices.
 *
 * <p>Fails closed: a primitive not named here stops the run, and what it would have chosen is left
 * to resolution.
 */
final class ChoiceRehearsal {

    private ChoiceRehearsal() {}

    /** Selections that hand back what was chosen and do nothing with it. */
    private static final Set<String> SELECTS = Set.of("selectCharacters", "selectCharactersFromBreakZone",
            "selectCharactersEitherSpec", "selectForwardsWithTotalCostAtMost", "selectForwardsOppFieldOrOwnBreakZone",
            "selectTwoOwnBreakZoneForwards");

    /** Primitives that choose and then act on the choice; run for the choice alone ({@link GameContext#chooseOnly}). */
    private static final Set<String> CHOOSE_THEN_ACT = Set.of("chooseSummonInBzByMaxCostFreeCastRfgAfterUse",
            "chooseSummonsFromBzMakeCastable", "chooseFromOpponentBzMakeCastable", "chooseSummonInBzMakeCastable",
            "chooseCardsInOwnBzRemoveFromGame", "chooseSummonFromOwnBzToHand", "chooseWarpCardFromBreakZoneToHand",
            "chooseSummonsFromBzPickOneToHandRestRfg", "chooseAnyNumberReturnToHand",
            // An entry on the Stack.
            "cancelStackEntry", "cancelChosenSummonOnStack", "chooseStackEntryZeroItsDamageThisTurn",
            "chooseStackSummonDamageToForwardsIncreasesThisTurn",
            "cancelAutoAbilityAndDamageSourceIfForward", "copyChosenAutoAbilityOnStack", "cancelFilteredAbilityOnStack",
            "chooseAbilityOnStack", "cancelAnyNumberOfAbilitiesOnStack", "cancelFilteredAbilityOnStackUnlessOpponentPays",
            "redirectChosenTarget",
            // A card in a Damage Zone or removed from the game.
            "swapDamageZoneCardWithHandCard", "triggerExBurstFromDamageZone", "chooseAndRemoveWarpCounter",
            "chooseAndMayRemoveWarpCounter", "putCardRemovedBySourceIntoBreakZone");

    /** Questions about the board, and the bookkeeping a selection does on its own context. */
    static final Set<String> PASSED_ON = Set.of("isP1", "p1Forward", "p2Forward", "p1ForwardCount",
            "p2ForwardCount", "p1ForwardState", "p2ForwardState", "p1ForwardCurrentDamage", "p2ForwardCurrentDamage",
            "isP1ForwardAttacking", "isP2ForwardAttacking", "isP1ForwardBlocking", "isP2ForwardBlocking",
            "p1BreakZoneCard", "p2BreakZoneCard", "p1Monster", "p2Monster", "p1Backup", "p2Backup", "targetCard", "fieldSlotOf", "combatBlockerOf", "isInState", "isForwardNow", "forwardsOf", "actingForwards",
            "powerOf", "effectiveTargetPower", "effectiveTargetHasTrait", "highestFieldCost", "selfFieldCount",
            "selfDamageCount", "opponentDamageCount", "selfDistinctElementCount", "countSelfFieldCards",
            "countSelfBreakZoneCards", "countSelfBreakZoneAndRfgCards", "countSelfBreakZoneMatching",
            "countSelfPutFromFieldToBzThisTurn", "lastRemovedFromGameCardCost", "cardsRemovedByThisAbilitysCost", "namedJob", "controlConditionMet",
            "recordChosenTargets", "lastChosenTargets", "setSelectionExclusions", "clearSelectionExclusions",
            "setAiDamageTargetHint", "setAiPowerLossTargetHint", "setAiFight", "setAiPrefersOwnTargets", "setAiOwnPick", "setAiTargetStateHint", "setAiTargetOrder", "setAiPickCondition", "setAiSearchesByPick", "setAiPickForTheRest", "setAiLossAimedAt", "mayStillBlock", "ownBreakZoneHoldsCharacterNamed", "setAiHelpsSecondPick", "setAiAlsoActsOnSource", "setAiPicksCounters", "setAiGivesElement", "setAiCountedHarm", "worthOfMakingBlock", "setAiPicksOneKind",
            "setAiMostPicks", "aiLeastBackupsToBreak", "aiOpposingWorthHarming", "setAiCostCeiling",
            "setAiCostExactly", "setAiPowerCeiling", "setAiTotalPower", "setAiElementsWanted", "aiMostCp", "adviseDoSoPayoff", "adviseOptionalHarm", "hasStackChoices", "lacksChoice", "neededByLaterPicks", "sourceEnteredViaWarp", "choosingOnlyOwnForward", "stackEntryChoosingOwn", "stackEntryChoosingOwnType", "stackEntryChoosing");

    /** What belongs to the resolution, not to the choice: skipped, and the run goes on. */
    private static final Set<String> SKIPPED = Set.of("logEntry", "logChooseHeader", "markEffectFizzled",
            "resetEffectProgress");

    /** Ends the run at the effect's first act. */
    private static final class FirstAct extends RuntimeException {
        FirstAct() { super(null, null, false, false); }
    }

    /**
     * The selections {@code effect} asks for before it does anything, each made on {@code ctx} by its
     * player, in order; empty when it asks for none.
     */
    static List<StackChoice> of(Consumer<GameContext> effect, GameContext ctx) {
        List<StackChoice> made = new ArrayList<>();
        GameContext guard = (GameContext) Proxy.newProxyInstance(GameContext.class.getClassLoader(),
                new Class<?>[] { GameContext.class }, (proxy, method, args) -> {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class)
                return switch (name) {
                    case "equals"   -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default         -> "ChoiceRehearsal";
                };
            if (SKIPPED.contains(name)) return null;
            // Nothing is preloaded and no mark is armed: both are the resolution's.
            if (name.equals("consumeRfgInsteadOfBzMark")) return false;
            if (name.equals("consumePreloadedTargets") || name.equals("consumeEffectOnFieldToBzMark")) return null;
            try {
                if (SELECTS.contains(name)) {
                    @SuppressWarnings("unchecked")
                    List<ForwardTarget> chosen = (List<ForwardTarget>) method.invoke(ctx, args);
                    made.add(new StackChoice(name, chosen, null, name.equals("selectCharacters") ? specOf(args) : null));
                    return chosen;
                }
                if (name.equals("selectOppForwardsForTieredDamage")) {
                    @SuppressWarnings("unchecked")
                    List<GameContext.TieredDamagePick> picks =
                            (List<GameContext.TieredDamagePick>) method.invoke(ctx, args);
                    made.add(new StackChoice(name, picks.stream().map(GameContext.TieredDamagePick::target).toList(),
                            picks.stream().map(GameContext.TieredDamagePick::damage).toList(), null));
                    return picks;
                }
                if (PASSED_ON.contains(name)) return method.invoke(ctx, args);
                if (CHOOSE_THEN_ACT.contains(name)) {
                    StackChoice chosen = ctx.chooseOnly(name, () -> {
                        try {
                            method.invoke(ctx, args);
                        } catch (IllegalAccessException | InvocationTargetException e) {
                            throw new IllegalStateException(e);
                        }
                    });
                    if (chosen != null) made.add(chosen);
                }
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            throw new FirstAct();
        });
        try {
            effect.accept(guard);
        } catch (FirstAct reached) {
            // Everything it chooses before acting has been chosen.
        }
        return made;
    }

    /** The arguments of a {@link GameContext#selectCharacters} call as the spec they spell out. */
    private static TargetSpec specOf(Object[] a) {
        return new TargetSpec((int) a[0], (boolean) a[1], (boolean) a[2], (boolean) a[3], (String) a[4], (String) a[5],
                (int) a[6], (String) a[7], (int) a[8], (String) a[9], (boolean) a[10], (boolean) a[11], (boolean) a[12],
                (String) a[13], (String) a[14], (String) a[15], (String) a[16], (boolean) a[17], (String) a[18],
                (boolean) a[19], null, false, false);
    }
}
