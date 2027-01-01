package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import shufflingway.net.ChoiceKind;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior01Test extends CardBehaviorSupport {

    // =========================================================================================
    // Hien 17-016L: "If you control 5 or more Fire Characters and/or Category XIV Characters,
    // Hien gains Haste."
    //
    // A count condition could only AND its filters together, so there was no way to express
    // "Fire OR Category XIV" — the text produced no IfControlBoost at all and Hien never gained
    // Haste. Count conditions now carry a list of alternatives, and the count is a union over one
    // pool: a card that is both Fire and Category XIV still only counts once.
    // =========================================================================================

    private static final String HIEN_HASTE =
            "If you control 5 or more Fire Characters and/or Category XIV Characters, Hien gains Haste.";

    /** Puts Hien plus {@code allies} on P1's field and reports whether Hien has Haste. */
    private static boolean hienHasHaste(CardData... allies) {
        MainWindow mw = new MainWindow();
        CardData hien = new CardData(null, "Hien", "Fire", 4, 8000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), CardData.parseFieldAbilities(HIEN_HASTE, "Forward"),
                CardData.parseIfControlBoosts(HIEN_HASTE, "Hien"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, "XIV", null, HIEN_HASTE);
        mw.placeCardInForwardZone(hien);
        for (CardData ally : allies) mw.placeCardInForwardZone(ally);
        return mw.effectiveP1HasTrait(0, CardData.Trait.HASTE);
    }

    @Test
    void hienGainsHasteFromAMixedFireAndCategoryXivBoard() {
        // Hien himself is Fire and Category XIV, so 4 more qualifying Characters reach 5.
        assertTrue(hienHasHaste(
                makeForward("Ally A", "Fire", 2, 5000),                 // Fire only
                makeForward("Ally B", "Fire", 2, 5000),                 // Fire only
                makeCategoryForward("Ally C", "Ice", "XIV"),            // Category only
                makeCategoryForward("Ally D", "Wind", "XIV")),          // Category only
                "the count is a union of the two filters, not an intersection");
    }

    @Test
    void hienDoesNotGainHasteBelowFiveQualifyingCharacters() {
        assertFalse(hienHasHaste(
                makeForward("Ally A", "Fire", 2, 5000),
                makeCategoryForward("Ally C", "Ice", "XIV")),
                "3 qualifying Characters is short of the 5 required");
    }

    @Test
    void charactersMatchingNeitherFilterDoNotCountTowardHiensHaste() {
        assertFalse(hienHasHaste(
                makeForward("Ally A", "Fire", 2, 5000),
                makeCategoryForward("Ally C", "Ice", "XIV"),
                makeForward("Stranger A", "Water", 2, 5000),
                makeForward("Stranger B", "Water", 2, 5000),
                makeForward("Stranger C", "Water", 2, 5000)),
                "6 Characters on the field but only 3 satisfy either filter");
    }

    @Test
    void aCardMatchingBothOfHiensFiltersIsCountedOnce() {
        // Four Fire Category-XIV Characters (plus Hien, also both) is 5 cards, not 10.
        assertTrue(hienHasHaste(
                makeCategoryForward("Ally A", "Fire", "XIV"),
                makeCategoryForward("Ally B", "Fire", "XIV"),
                makeCategoryForward("Ally C", "Fire", "XIV"),
                makeCategoryForward("Ally D", "Fire", "XIV")),
                "5 dual-matching Characters is exactly the threshold");
        assertFalse(hienHasHaste(
                makeCategoryForward("Ally A", "Fire", "XIV"),
                makeCategoryForward("Ally B", "Fire", "XIV"),
                makeCategoryForward("Ally C", "Fire", "XIV")),
                "4 of them is still 4 — matching both filters must not count twice");
    }

    // =========================================================================================
    // Ramada 17-125R: "[Sharp Spear] 《S》: Until the end of the turn, Ramada gains +2000 power,
    // Haste and 'If Ramada deals damage to your opponent, the damage becomes 2 instead.'"
    //
    // The power/traits half already worked; the quoted ability did not, so the whole effect failed
    // to parse. "the damage becomes N instead" was only ever modelled for damage coming IN to a
    // card — there was no outgoing form, so nothing set the damage a card deals to a player.
    // It is a replacement, not a multiplier: N may be 0 (Ba'Gamnan 2-088C prints exactly this
    // ability with N = 0, and was dealing 1 damage).
    // =========================================================================================

    private static final String RAMADA_SHARP_SPEAR =
            "Until the end of the turn, Ramada gains +2000 power, Haste and "
            + "\"If Ramada deals damage to your opponent, the damage becomes 2 instead.\"";

    /** Puts a Forward on P1's field and resolves {@code effect} with it as the source. */
    private static MainWindow resolveSelfEffect(CardData self, String effect) {
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(self);
        Consumer<GameContext> fn = ActionResolver.parse(effect, self);
        assertNotNull(fn, "effect should parse: " + effect);
        fn.accept(mw.buildGameContext(true));
        return mw;
    }

    @Test
    void ramadasSharpSpearSetsHisCombatDamageToTwo() {
        CardData ramada = makeForward("Ramada", "Water", 4, 7000);
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(ramada);

        assertEquals(1, mw.combatDamagePointsToOpponent(ramada), "1 point before the ability is used");

        ActionResolver.parse(RAMADA_SHARP_SPEAR, ramada).accept(mw.buildGameContext(true));

        assertEquals(2, mw.combatDamagePointsToOpponent(mw.p1ForwardCards.get(0)),
                "Sharp Spear replaces his damage to the opponent with 2");
    }

    @Test
    void ramadasSharpSpearAlsoGrantsThePowerAndHaste() {
        CardData ramada = makeForward("Ramada", "Water", 4, 7000);
        MainWindow mw = resolveSelfEffect(ramada, RAMADA_SHARP_SPEAR);

        assertEquals(9000, mw.effectiveP1ForwardPower(0), "+2000 power still applies alongside the grant");
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "and Haste");
    }

    @Test
    void ramadasDamageOverrideExpiresAtEndOfTurn() {
        CardData ramada = makeForward("Ramada", "Water", 4, 7000);
        MainWindow mw = resolveSelfEffect(ramada, RAMADA_SHARP_SPEAR);
        CardData onField = mw.p1ForwardCards.get(0);

        for (Consumer<GameContext> eot : new ArrayList<>(mw.endOfTurnEffects))
            eot.accept(mw.buildGameContext(true));

        assertEquals(1, mw.combatDamagePointsToOpponent(onField),
                "\"until the end of the turn\" — back to 1 point next turn");
    }

    @Test
    void baGamnanPrintsTheSameAbilityWithZeroAndDealsNoDamage() {
        // 2-088C prints it rather than granting it, so the printed path must honour N = 0 too.
        String printed = "If Ba'Gamnan deals damage to your opponent, the damage becomes 0 instead.";
        CardData baGamnan = new CardData(null, "Ba'Gamnan", "Wind", 3, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), CardData.parseFieldAbilities(printed, "Forward"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, printed);
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(baGamnan);

        assertEquals(0, mw.combatDamagePointsToOpponent(baGamnan),
                "the replacement sets the damage to 0 — it is not a multiplier");
    }

    @Test
    void aDamageReplacementOverridesTheDoubler() {
        // Whichever order they are acquired in, "becomes N" replaces rather than stacks.
        CardData ramada = makeForward("Ramada", "Water", 4, 7000);
        MainWindow mw = resolveSelfEffect(ramada, RAMADA_SHARP_SPEAR);
        CardData onField = mw.p1ForwardCards.get(0);
        ActionResolver.parse("Ramada gains \"If Ramada deals damage to a Forward or your opponent, "
                + "double the damage instead.\" until the end of the turn.", onField)
                .accept(mw.buildGameContext(true));

        assertEquals(2, mw.combatDamagePointsToOpponent(onField),
                "still 2 — the replacement wins over doubling rather than yielding 4");
    }

    // =========================================================================================
    // Caius 18-108H: "When Caius attacks, select 1 of the 2 following actions. / 'Your opponent
    // discards 1 card.' / 'Caius gains "If Caius deals damage to a Forward or your opponent,
    // double the damage instead." until the end of the turn.'"
    //
    // The damage paths already understood that field ability when printed on a card, but a granted
    // one landed nowhere they looked, and the grant itself did not even parse: the quoted-ability
    // grant handled only three specific abilities, and its pattern required double quotes while
    // the nested wording inside a "select 1 of 2" option is printed with single ones. So picking
    // the second option silently did nothing and Caius kept dealing 1 damage.
    // =========================================================================================

    private static final String CAIUS_DOUBLER_OPTION =
            "Caius gains 'If Caius deals damage to a Forward or your opponent, "
            + "double the damage instead.' until the end of the turn.";

    /** Puts Caius on P1's field and resolves his damage-doubler option, returning the window. */
    private static MainWindow caiusGrantsDoubler() {
        MainWindow mw = new MainWindow();
        CardData caius = makeForward("Caius", "Fire", 2, 9000);
        mw.placeCardInForwardZone(caius);
        Consumer<GameContext> fn = ActionResolver.parse(CAIUS_DOUBLER_OPTION, caius);
        assertNotNull(fn, "the granted-doubler option should parse");
        fn.accept(mw.buildGameContext(true));
        return mw;
    }

    @Test
    void caiusDealsDoubleDamageToTheOpponentOnceGranted() {
        MainWindow mw = new MainWindow();
        CardData caius = makeForward("Caius", "Fire", 2, 9000);
        mw.placeCardInForwardZone(caius);

        assertFalse(mw.sourceHasOutgoingDmgToOpponentDoubler(caius),
                "no doubler before the option is taken — this is the 1-damage case");

        ActionResolver.parse(CAIUS_DOUBLER_OPTION, caius).accept(mw.buildGameContext(true));

        assertTrue(mw.sourceHasOutgoingDmgToOpponentDoubler(mw.p1ForwardCards.get(0)),
                "after the grant his combat damage to the opponent doubles");
    }

    @Test
    void caiusDealsDoubleCombatDamageToAForwardOnceGranted() {
        MainWindow mw = caiusGrantsDoubler();
        CardData caius  = mw.p1ForwardCards.get(0);
        CardData victim = makeForward("Victim", "Ice", 3, 7000);

        assertEquals(2, mw.fieldAbilityCombatOutgoingMult(caius, victim),
                "the same granted ability covers damage dealt to a Forward");
    }

    @Test
    void aGrantedFieldAbilityReadsBackThroughTheEffectiveView() {
        MainWindow mw = caiusGrantsDoubler();
        CardData caius = mw.p1ForwardCards.get(0);

        assertTrue(caius.fieldAbilities().isEmpty(), "nothing is printed on the card itself");
        assertEquals(1, mw.effectiveFieldAbilities(caius).size(),
                "the grant is only visible through the effective-abilities view");
    }

    @Test
    void caiusDamageDoublerExpiresAtEndOfTurn() {
        MainWindow mw = caiusGrantsDoubler();
        CardData caius = mw.p1ForwardCards.get(0);

        for (Consumer<GameContext> eot : new ArrayList<>(mw.endOfTurnEffects))
            eot.accept(mw.buildGameContext(true));

        assertFalse(mw.sourceHasOutgoingDmgToOpponentDoubler(caius),
                "\"until the end of the turn\" — the grant does not carry into the next turn");
        assertTrue(mw.effectiveFieldAbilities(caius).isEmpty());
    }

    @Test
    void theDoublerGrantIsNotHandedToAnUnrelatedCard() {
        MainWindow mw = caiusGrantsDoubler();
        CardData other = makeForward("Other", "Fire", 2, 5000);
        mw.placeCardInForwardZone(other);

        assertFalse(mw.sourceHasOutgoingDmgToOpponentDoubler(other),
                "the grant is keyed to the instance that gained it");
    }

    // =========================================================================================
    // Cissnei 22-028H: "When 1 or more Job Member of the Turks Forwards other than Cissnei you
    // control attack, activate Cissnei. Cissnei can attack once more this turn."
    //
    // The subject combines a Job filter with an "other than <self>" exclusion and a count form,
    // which no existing trigger subject covered — it fell through to the plain "attacks" trigger,
    // whose triggerCard must equal the card's own name, so the ability never fired at all.
    // The count form ("1 or more …") describes the declaration, so a party of qualifying Turks
    // fires it once rather than once per member.
    // =========================================================================================

    private static final String CISSNEI_TEXT =
            "Haste[[br]]   Cissnei enters the field dull.[[br]]   When 1 or more Job Member of the Turks "
            + "Forwards other than Cissnei you control attack, activate Cissnei. "
            + "Cissnei can attack once more this turn.";

    private static final String TURK = "Member of the Turks";

    /** P1 field with a dull Cissnei in slot 0, then {@code allies} in the following slots. */
    private static MainWindow cissneiSetUp(CardData... allies) {
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(makeJobForwardWithAutos("Cissnei", "Ice", 6000, TURK, CISSNEI_TEXT));
        mw.p1ForwardStates.set(0, CardState.DULL);
        for (CardData ally : allies) mw.placeCardInForwardZone(ally);
        return mw;
    }

    @Test
    void cissneiActivatesWhenAnotherTurkAttacks() {
        CardData reno = makeJobCard("Reno", "Ice", "Forward", TURK);
        MainWindow mw = cissneiSetUp(reno);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reno, true);

        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
                "a fellow Turk attacking activates Cissnei");
    }

    @Test
    void cissneiDoesNotActivateOnHerOwnAttack() {
        MainWindow mw = cissneiSetUp();
        CardData cissnei = mw.p1ForwardCards.get(0);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(cissnei, true);

        assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
                "\"other than Cissnei\" excludes her own attack");
    }

    @Test
    void cissneiDoesNotActivateWhenANonTurkAttacks() {
        CardData cloud = makeJobCard("Cloud", "Ice", "Forward", "SOLDIER");
        MainWindow mw = cissneiSetUp(cloud);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(cloud, true);

        assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
                "the Job filter keeps non-Turks from triggering it");
    }

    @Test
    void cissneiDoesNotActivateForAnOpposingTurk() {
        MainWindow mw = cissneiSetUp();
        CardData rude = makeJobCard("Rude", "Ice", "Forward", TURK);
        mw.placeP2CardInForwardZone(rude);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(rude, false);

        assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
                "the subject is \"you control\" — an opponent's Turk does not count");
    }

    @Test
    void aPartyOfTurksFiresCissneiOnlyOnce() {
        CardData reno = makeJobCard("Reno", "Ice", "Forward", TURK);
        CardData rude = makeJobCard("Rude", "Ice", "Forward", TURK);
        MainWindow mw = cissneiSetUp(reno, rude);
        mw.p1Turn.attackDeclarationsThisTurn = 1;   // one declaration covering both attackers

        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reno, true);
        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(rude, true);

        assertEquals(1, mw.autoAbilityTriggers.firedThisDeclaration.size(),
                "\"1 or more … attack\" is one event for the declaration, not one per attacker");
    }

    @Test
    void aSecondAttackDeclarationFiresCissneiAgain() {
        CardData reno = makeJobCard("Reno", "Ice", "Forward", TURK);
        MainWindow mw = cissneiSetUp(reno);

        mw.p1Turn.attackDeclarationsThisTurn = 1;
        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reno, true);
        mw.p1ForwardStates.set(0, CardState.DULL);   // Cissnei attacked, so she is dull again
        mw.p1Turn.attackDeclarationsThisTurn = 2;
        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reno, true);

        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
                "the once-per-declaration guard resets for a new attack declaration");
    }

    // Cissnei carries no "This effect will trigger only once per turn." clause (contrast Noel
    // 10-097R, which does), so every separate declaration by another Turk hands her another attack.
    // Three attacks off two allies is the intended reading, not a bug.
    @Test
    void chainedTurkDeclarationsEachGiveCissneiAnotherAttack() {
        CardData elena = makeJobCard("Elena", "Ice", "Forward", TURK);
        CardData reeve = makeJobCard("Reeve", "Ice", "Forward", TURK);
        MainWindow mw = cissneiSetUp(elena, reeve);
        CardData cissnei = mw.p1ForwardCards.get(0);
        assertFalse(cissnei.autoAbilities().get(0).oncePerTurn(),
                "no once-per-turn clause is what allows the chain");

        // Cissnei attacks on her own declaration and dulls.
        mw.p1Turn.attackDeclarationsThisTurn = 1;
        mw.recordAttackDeclared(cissnei);
        mw.p1ForwardStates.set(0, CardState.DULL);
        assertFalse(mw.hasAttackRemaining(cissnei), "one attack is all she gets unaided");

        // Elena declares separately — Cissnei is activated and handed a second attack.
        mw.p1Turn.attackDeclarationsThisTurn = 2;
        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(elena, true);
        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "activated for the second attack");
        assertTrue(mw.hasAttackRemaining(cissnei), "and permitted to take it");

        // She takes it and dulls again.
        mw.recordAttackDeclared(cissnei);
        mw.p1ForwardStates.set(0, CardState.DULL);
        mw.p1Turn.attackDeclarationsThisTurn = 3;
        assertFalse(mw.hasAttackRemaining(cissnei), "the second grant is spent");

        // Reeve declares separately — a third attack.
        mw.p1Turn.attackDeclarationsThisTurn = 4;
        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reeve, true);
        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "activated again");
        assertTrue(mw.hasAttackRemaining(cissnei), "third attack granted");
        assertEquals(3, mw.attacksAllowed(cissnei), "one base attack plus one grant per declaration");
    }

    // Both halves of Cissnei's trigger matter: "activate Cissnei" satisfies the active requirement,
    // and "can attack once more" raises the count. Neither alone lets her attack again.
    @Test
    void activatingCissneiWithoutTheGrantWouldNotBeEnough() {
        CardData reno = makeJobCard("Reno", "Ice", "Forward", TURK);
        MainWindow mw = cissneiSetUp(reno);
        CardData cissnei = mw.p1ForwardCards.get(0);
        mw.recordAttackDeclared(cissnei);

        // Activation alone — the state is right but the count is spent.
        mw.p1ForwardStates.set(0, CardState.ACTIVE);
        assertFalse(mw.hasAttackRemaining(cissnei),
                "re-activating an attacked Forward must not by itself buy another attack");

        // The trigger supplies both halves.
        mw.p1Turn.attackDeclarationsThisTurn = 1;
        mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reno, true);
        assertTrue(mw.hasAttackRemaining(cissnei));
    }

    // Odin (XVI) 24-112L Iron Flash, the action-ability twin of Cissnei's trigger.
    @Test
    void odinIronFlashActivatesAndReportsBothHalves() {
        CardData odin = makeForward("Odin (XVI)", "Lightning", 5, 9000);
        String effect = "Activate Odin (XVI). Odin (XVI) can attack once more this turn.";
        // Both halves must be named AND described; the description chain was missing AttackOnceMore,
        // which is what reported this ability as only partially parsed.
        assertEquals("ActivateNamedCard + AttackOnceMore",
                ActionResolver.matchedPatternName(effect, odin));
        assertEquals("ActivateNamedCard + AttackOnceMore",
                ActionResolver.fullDescription(effect, odin));

        Consumer<GameContext> fn = ActionResolver.parse(effect, odin);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        // The activate half resolves through selectCharacters/activateTarget; that route is covered
        // end to end against a real board by the Cissnei tests above.
        verify(ctx).grantAttackOnceMore("Odin (XVI)");
    }

    // A Brave Forward does not dull when it attacks, so it stays active. What stops it attacking
    // again is the attack count — and a multi-attack permission is what lifts that. Before attacks
    // were counted this was gated on being DULL, so Brave attackers could never use one at all.
    @Test
    void aBraveForwardStaysActiveAndAttacksAgainOnlyWithAPermission() {
        MainWindow mw = new MainWindow();
        CardData gilgamesh = makeTraitForward("Gilgamesh", "Wind", 5, 9000, CardData.Trait.BRAVE);
        mw.placeCardInForwardZone(gilgamesh);
        mw.gameState.getIdentity().put(gilgamesh, true);

        mw.executeP1Attack(List.of(0));
        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "Brave does not dull on attack");
        assertFalse(mw.hasAttackRemaining(gilgamesh), "but one attack per turn is still the limit");

        mw.buildGameContext(true).grantMaxAttacksUntilEndOfTurn(gilgamesh, 2);
        assertTrue(mw.hasAttackRemaining(gilgamesh), "\"can attack twice\" now actually applies");

        mw.executeP1Attack(List.of(0));
        assertFalse(mw.hasAttackRemaining(gilgamesh), "and stops after the second");
    }

    // Ravana 14-087L: "can attack 4 times in the same turn" — the count form the old boolean
    // could not express at all.
    @Test
    void aFourAttackPermissionIsReadAsFour() {
        assertEquals(4, CardData.parseMaxAttacksPerTurn(
                "Ravana, Savior of the Gnath can attack 4 times in the same turn.",
                "Ravana, Savior of the Gnath"));
        assertEquals(2, CardData.parseMaxAttacksPerTurn(
                "Tifa can attack twice in the same turn.", "Tifa"));
        assertEquals(2, CardData.parseMaxAttacksPerTurn(
                "This Forward can attack twice per turn.", "This Forward"));
        assertEquals(1, CardData.parseMaxAttacksPerTurn("Tifa gains Haste.", "Tifa"));
    }

    // =========================================================================================
    // Cocytus 8-031R: "When Cocytus enters the field, choose up to 2 Forwards. If you control 4 or
    // more Ice Characters, Freeze them."  The "if you control" clause gates the Freeze, not the
    // choosing — the targets are picked either way, but they are only frozen when the condition
    // holds. Only the "deal it X damage" form of this followup was condition-aware, so every other
    // action (Freeze here) fell through to a matcher that scanned for the verb and ignored the
    // condition entirely.
    // =========================================================================================

    private static final String COCYTUS_EFFECT =
            "choose up to 2 Forwards. If you control 4 or more Ice Characters, Freeze them.";

    /** Resolves Cocytus's enters-the-field effect with {@code iceCount} Ice Characters controlled. */
    private static GameContext resolveCocytus(ForwardTarget chosen, int iceCount) {
        Consumer<GameContext> fn = ActionResolver.parse(COCYTUS_EFFECT, makeForward("Cocytus", "Ice", 4, 8000));
        assertNotNull(fn, "Cocytus's conditional-freeze effect should parse");
        GameContext ctx = mock(GameContext.class);
        // A mock returns an empty list here, which selectTargets reads as "targets were preloaded"
        // and short-circuits on — null is what an ordinary choose-your-own-target effect sees.
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));
        when(ctx.selfFieldCount(eq("Ice"), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(iceCount);
        fn.accept(ctx);
        return ctx;
    }

    @Test
    void cocytusFreezesTheChosenForwardsWithFourIceCharacters() {
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        verify(resolveCocytus(t, 4)).freezeTarget(t);
    }

    @Test
    void cocytusDoesNotFreezeWithFewerThanFourIceCharacters() {
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        verify(resolveCocytus(t, 3), never()).freezeTarget(any());
    }

    @Test
    void firionDiscardConditionalElementBranchesParsesCorrectly() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(FIRION_TEXT);
        assertEquals(1, abilities.size());
        List<ActionResolver.DiscardElementBranch> branches =
                ActionResolver.discardConditionalElementBranches(abilities.get(0).effectText());
        assertNotNull(branches);
        assertEquals(2, branches.size());
        assertEquals("Fire", branches.get(0).element());
        assertTrue(branches.get(0).effectText().toLowerCase().contains("first strike"));
        assertEquals("Water", branches.get(1).element());
        assertTrue(branches.get(1).effectText().toLowerCase().contains("activate"));
    }

    // =========================================================================================
    // The two "If the discarded card is of X Element" clauses are independent conditions, not an
    // if/else. Discarding a multi-element card such as a Water/Fire Forward satisfies both, so
    // both effects apply. The resolver used to read only the discarded card's *primary* element
    // and then run at most one branch, so a Water/Fire discard silently lost the other half.
    // =========================================================================================

    /** Resolves Firion's discard ability against a mock, with the given discarded-card elements. */
    private static GameContext resolveFirionDiscard(CardData firion, List<String> discardedElements) {
        ActionAbility ab = CardData.parseActionAbilities(FIRION_TEXT).get(0);
        Consumer<GameContext> fn = ActionResolver.parse(ab.effectText(), firion);
        assertNotNull(fn, "Firion's discard-conditional ability should parse");
        GameContext ctx = mock(GameContext.class);
        when(ctx.lastDiscardedCostCardElements()).thenReturn(discardedElements);
        fn.accept(ctx);
        return ctx;
    }

    /** The trait sets Firion was boosted with, in call order. */
    private static List<EnumSet<CardData.Trait>> capturedBoostTraits(GameContext ctx, CardData firion, int times) {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<EnumSet<CardData.Trait>> traits = ArgumentCaptor.forClass(EnumSet.class);
        verify(ctx, times(times)).boostSourceForward(eq(firion), eq(2000), traits.capture());
        return traits.getAllValues();
    }

    @Test
    void aWaterFireDiscardTriggersBothOfFirionsBranches() {
        CardData firion = makeFirion(7000);
        GameContext ctx = resolveFirionDiscard(firion, List.of("Water", "Fire"));

        List<EnumSet<CardData.Trait>> traits = capturedBoostTraits(ctx, firion, 2);
        assertTrue(traits.stream().anyMatch(t -> t.contains(CardData.Trait.FIRST_STRIKE)),
                "the Fire branch grants First Strike");
        verify(ctx).logEntry("Effect: Activate Firion");
    }

    @Test
    void aFireOnlyDiscardTriggersOnlyFirionsFireBranch() {
        CardData firion = makeFirion(7000);
        GameContext ctx = resolveFirionDiscard(firion, List.of("Fire"));

        List<EnumSet<CardData.Trait>> traits = capturedBoostTraits(ctx, firion, 1);
        assertTrue(traits.get(0).contains(CardData.Trait.FIRST_STRIKE));
        verify(ctx, never()).logEntry("Effect: Activate Firion");
    }

    @Test
    void aWaterOnlyDiscardTriggersOnlyFirionsWaterBranch() {
        CardData firion = makeFirion(7000);
        GameContext ctx = resolveFirionDiscard(firion, List.of("Water"));

        List<EnumSet<CardData.Trait>> traits = capturedBoostTraits(ctx, firion, 1);
        assertFalse(traits.get(0).contains(CardData.Trait.FIRST_STRIKE),
                "the Water branch is a plain boost — First Strike belongs to the Fire branch");
        verify(ctx).logEntry("Effect: Activate Firion");
    }

    @Test
    void anUnmatchedDiscardTriggersNeitherOfFirionsBranches() {
        CardData firion = makeFirion(7000);
        GameContext ctx = resolveFirionDiscard(firion, List.of("Earth"));

        verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
        verify(ctx, never()).logEntry("Effect: Activate Firion");
    }

    @Test
    void firionsWaterBranchLogsItsPowerBoostOnlyOnce() {
        // boostSourceForward is what actually reports the boost (and reports suppression instead
        // when it does not land), so the resolver must not announce the same sentence itself.
        CardData firion = makeFirion(7000);
        GameContext ctx = resolveFirionDiscard(firion, List.of("Water"));

        verify(ctx, never()).logEntry("Firion gains +2000 power until end of turn");
    }

    @Test
    void firionDeclinesToBlockAndDoesNotDiscardWhenHandHasNoMatchingElement() {
        // Firion (4000) can't survive a 6000-power attacker unblocked-boosted; hand has only an
        // Earth card, so neither branch of the ability can do anything — must not be used.
        MainWindow mw = firionSetUp(CardState.ACTIVE, 4000, 6000,
                List.of(makeForward("Filler", "Earth", 1, 1000)));
        int handSizeBefore = mw.gameState.getP2Hand().size();

        ForwardTarget blk = new ComputerPlayer(mw).chooseBlocker(6000,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

        assertNull(blk, "should decline to block rather than lose Firion for nothing");
        assertEquals(handSizeBefore, mw.gameState.getP2Hand().size(), "must not waste a card with no benefit");
    }

    @Test
    void firionUsesFireBranchToWinAnOtherwiseLosingBlock() {
        // Firion (4000) alone can't survive/break a 5000-power attacker, but +2000 power and
        // First Strike (6000) does. Hand has the needed Fire card plus an unrelated one.
        CardData fireCard = makeForward("Fire Fodder", "Fire", 1, 1000);
        MainWindow mw = firionSetUp(CardState.ACTIVE, 4000, 5000,
                List.of(makeForward("Filler", "Earth", 1, 1000), fireCard));

        ForwardTarget blk = new ComputerPlayer(mw).chooseBlocker(5000,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

        assertNotNull(blk, "should use the Fire branch to turn this into a winning block");
        assertEquals(0, blk.idx());
        assertEquals(ForwardTarget.CardZone.FORWARD, blk.zone());
        assertFalse(mw.gameState.getP2Hand().contains(fireCard), "the Fire card should have been discarded");
        assertEquals(6000, mw.effectiveP2ForwardPower(0), "Firion should now be boosted to 6000 power");
        assertTrue(mw.p2ForwardTempTraits.get(0).contains(CardData.Trait.FIRST_STRIKE), "Firion should have gained First Strike");
    }

    @Test
    void firionUsesWaterBranchToActivateADullFirionSoItCanBlock() {
        // Dull Firion is normally not even a candidate; the Water branch both boosts power and
        // activates it, so it should become the chosen blocker against a 5000-power attacker.
        CardData waterCard = makeForward("Water Fodder", "Water", 1, 1000);
        MainWindow mw = firionSetUp(CardState.DULL, 4000, 5000,
                List.of(makeForward("Filler", "Earth", 1, 1000), waterCard));

        ForwardTarget blk = new ComputerPlayer(mw).chooseBlocker(5000,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

        assertNotNull(blk, "should activate dull Firion via the Water branch so it can block");
        assertEquals(0, blk.idx());
        assertFalse(mw.gameState.getP2Hand().contains(waterCard), "the Water card should have been discarded");
        assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "Firion should now be active");
        assertEquals(6000, mw.effectiveP2ForwardPower(0), "Firion should now be boosted to 6000 power");
    }

    @Test
    void firionDoesNotUseTrickWhenAnAdequateBlockerAlreadyExists() {
        // Firion (7000, active) already survives/breaks a 5000-power attacker unaided — the
        // ability must not be spent for no reason.
        CardData fireCard = makeForward("Fire Fodder", "Fire", 1, 1000);
        MainWindow mw = firionSetUp(CardState.ACTIVE, 7000, 5000,
                List.of(fireCard));
        int handSizeBefore = mw.gameState.getP2Hand().size();

        ForwardTarget blk = new ComputerPlayer(mw).chooseBlocker(5000,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

        assertNotNull(blk);
        assertEquals(0, blk.idx());
        assertEquals(handSizeBefore, mw.gameState.getP2Hand().size(), "must not spend the card when already winning");
    }

    // =========================================================================================
    // Llednar: "Discard 2 cards: Remove all Fortune Counters from Llednar. Each player can use
    // this ability." — the "Remove all [Name] Counters from [CardName]." action and the
    // "Each player can use this ability." flag.
    // =========================================================================================

    @Test
    void llednarAbilityParsesDiscardCostAndUsableByEitherPlayerFlag() {
        String text = "When Llednar enters the field due to your cast, place 1 Fortune Counter on Llednar.[[br]]   "
                + "If a Fortune Counter is placed on Llednar, Llednar cannot be broken.[[br]]   "
                + "Discard 2 cards: Remove all Fortune Counters from Llednar. Each player can use this ability.";

        List<ActionAbility> abilities = CardData.parseActionAbilities(text);
        assertEquals(1, abilities.size());
        ActionAbility ability = abilities.get(0);

        assertTrue(ability.usableByEitherPlayer());
        assertEquals(1, ability.discardCosts().size());
        assertEquals(2, ability.discardCosts().get(0).count());
        assertEquals("Remove all Fortune Counters from Llednar. Each player can use this ability.",
                ability.effectText());
    }

    @Test
    void llednarRemoveAllCountersClearsExactCurrentCount() {
        CardData source = mock(CardData.class);
        when(source.name()).thenReturn("Llednar");
        GameContext ctx = mock(GameContext.class);
        when(ctx.getCounters(source, "Fortune")).thenReturn(3);

        Consumer<GameContext> fn = ActionResolver.parse(
                "Remove all Fortune Counters from Llednar. Each player can use this ability.", source);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).removeCounters(source, "Fortune", 3);
    }

    @Test
    void llednarRemoveAllCountersIsNoOpWhenNonePresent() {
        CardData source = mock(CardData.class);
        when(source.name()).thenReturn("Llednar");
        GameContext ctx = mock(GameContext.class);
        when(ctx.getCounters(source, "Fortune")).thenReturn(0);

        Consumer<GameContext> fn = ActionResolver.parse(
                "Remove all Fortune Counters from Llednar. Each player can use this ability.", source);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx, never()).removeCounters(any(), any(), anyInt());
    }

    @Test
    void llednarRemoveAllCountersOnlyAppliesToNamedTarget() {
        // "Llednar" refers to itself; a differently-named source must not match.
        CardData source = mock(CardData.class);
        when(source.name()).thenReturn("Someone Else");

        Consumer<GameContext> fn = ActionResolver.parse(
                "Remove all Fortune Counters from Llednar. Each player can use this ability.", source);
        assertNull(fn);
    }

    // =========================================================================================
    // Samurai / Bard / Summoner: the CP_FIXED "extra cost" pattern — "If you cast [Name], you
    // may pay 《Element》《N》 as an extra cost." plus the paired "If you paid the extra cost,
    // [effect]" auto-ability clause.
    // =========================================================================================

    private static CardData makeExtraCostCard(String name, String element, String textEn) {
        return new CardData(null, name, element, 1, 4000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, textEn);
    }

    @Test
    void samuraiParsesAsWindPlusTwoGenericFixedCp() {
        CardData samurai = makeExtraCostCard("Samurai", "Fire",
                "If you cast Samurai, you may pay 《Wind》《2》 as an extra cost.[[br]]"
                + "When Samurai enters the field, choose 1 Forward of cost 6 or more. If you paid the extra cost, break it.");
        ExtraCost ec = samurai.extraCost();
        assertNotNull(ec);
        assertEquals(ExtraCost.Type.CP_FIXED, ec.type());
        assertEquals(List.of("Wind", "", ""), ec.cpElements());
    }

    @Test
    void bardParsesAsEarthPlusThreeGenericFixedCp() {
        CardData bard = makeExtraCostCard("Bard", "Ice",
                "If you cast Bard, you may pay 《Earth》《3》 as an extra cost.[[br]]"
                + "When Bard enters the field, choose 1 dull Forward. If you paid the extra cost, break it.");
        ExtraCost ec = bard.extraCost();
        assertNotNull(ec);
        assertEquals(ExtraCost.Type.CP_FIXED, ec.type());
        assertEquals(List.of("Earth", "", "", ""), ec.cpElements());
    }

    @Test
    void samuraiBreaksTargetOnlyWhenExtraCostPaid() {
        String rawEffect = "choose 1 Forward of cost 6 or more. If you paid the extra cost, break it.";

        String paidText = ActionResolver.applyExtraCostPaid(rawEffect);
        String notPaidText = ActionResolver.stripExtraCostClause(rawEffect);

        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of(t));

        Consumer<GameContext> paidFn = ActionResolver.parse(paidText, null);
        assertNotNull(paidFn, "paid-branch text should parse: " + paidText);
        paidFn.accept(ctx);
        verify(ctx).breakTarget(t);

        // Not-paid branch: the clause is stripped entirely, leaving just "choose a Forward" with
        // no follow-up action — nothing should break.
        Consumer<GameContext> notPaidFn = ActionResolver.parse(notPaidText, null);
        if (notPaidFn != null) {
            GameContext ctx2 = mock(GameContext.class);
            notPaidFn.accept(ctx2);
            verify(ctx2, never()).breakTarget(any());
        }
    }

    // Summoner's whole ability is the condition itself — no unconditional lead-in before
    // "If you paid the extra cost" (unlike Samurai's "Choose 1 Forward … If you paid …").
    // This shape previously broke applyExtraCostPaid/stripExtraCostClause (both require a
    // non-empty prefix before the clause), which — worse — meant ActionResolver.parse() was
    // handed the raw, still-conditional text and would NPE on the null-source smoke test,
    // or silently execute the effect unconditionally in the real (non-null source) game path.
    @Test
    void summonerSelectsOpponentForwardOnlyWhenExtraCostPaid() {
        CardData summoner = mock(CardData.class);
        when(summoner.name()).thenReturn("Summoner");
        String rawEffect = "if you paid the extra cost, your opponent selects 1 Forward they control. Put it into the Break Zone.";

        String paidText = ActionResolver.applyExtraCostPaid(rawEffect);
        assertEquals("Your opponent selects 1 Forward they control. Put it into the Break Zone.", paidText);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        // "Your opponent selects" hands the pick to the opponent, so the effect asks for it
        // through the select primitive rather than choosing from their board itself.
        when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
                any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
                .thenReturn(List.of(t));

        Consumer<GameContext> paidFn = ActionResolver.parse(paidText, summoner);
        assertNotNull(paidFn, "paid-branch text should parse: " + paidText);
        paidFn.accept(ctx);
        verify(ctx).forceTargetToBreakZone(t);

        // Not-paid: the whole ability was the condition, so stripping it leaves nothing at all.
        String notPaidText = ActionResolver.stripExtraCostClause(rawEffect);
        assertTrue(notPaidText.isBlank(), "not-paid text should be empty: [" + notPaidText + "]");
    }

    /** A board with a single Forward on P2's side, which is what Summoner's ability takes. */
    private static MainWindow summonerBoard() {
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));
        return mw;
    }

    @Test
    void aBackupCarriesItsPaidExtraCostToItsEnterTheFieldTrigger() {
        MainWindow mw = summonerBoard();
        CardData summoner = summoner27064C();
        mw.gameState.getIdentity().put(summoner, true);

        mw.placeCardInFirstBackupSlot(summoner, true);

        assertTrue(mw.p2ForwardCards.isEmpty(), "the opponent gave up their only Forward");
        assertEquals(1, mw.gameState.getP2BreakZone().size());
        assertEquals("Victim", mw.gameState.getP2BreakZone().get(0).name());
    }

    @Test
    void andTheWholeAbilityIsDroppedWhenTheCostWentUnpaid() {
        // The no-argument overload is every other route onto the field — played by an effect,
        // returned from a zone — none of which pays an extra cost. Summoner's whole ability sits
        // behind the condition, so there is nothing left to do at all.
        MainWindow mw = summonerBoard();
        CardData summoner = summoner27064C();
        mw.gameState.getIdentity().put(summoner, true);

        mw.placeCardInFirstBackupSlot(summoner);

        assertEquals(1, mw.p2ForwardCards.size(), "no condition met, nothing happens");
        assertTrue(mw.gameState.getP2BreakZone().isEmpty());
    }

    @Test
    void theStackGateReadsTheTextThatWillResolveNotTheTextThatIsPrinted() {
        // The second half of why Summoner was dead. The gate in front of the Stack parsed the
        // printed text, which for this card is "if you paid the extra cost, …" — a conditional
        // parse() declines on purpose, since it cannot know whether the cost was paid. So the
        // ability was rejected before the rewrite that makes it readable ever ran, and no value of
        // the flag above could have saved it.
        String raw = "if you paid the extra cost, your opponent selects 1 Forward they control. "
                + "Put it into the Break Zone.";
        assertNull(ActionResolver.parse(raw, summoner27064C()),
                "the printed text stays unreadable — reading it loosely would fire it either way");
        assertNotNull(ActionResolver.parse(ActionResolver.applyExtraCostPaid(raw), summoner27064C()),
                "the text that actually resolves is the one the gate now asks about");
    }

    @Test
    void anAbilityWithNoExtraCostClauseIsUnaffectedByThatGate() {
        // Both rewrites are no-ops on text that never mentions an extra cost, so widening the gate
        // to the resolved text changed nothing for the rest of the corpus.
        String plain = "choose 1 Forward. Deal it 7000 damage.";
        assertEquals(plain, ActionResolver.applyExtraCostPaid(plain));
        assertEquals(plain, ActionResolver.stripExtraCostClause(plain));
    }

    @Test
    void theCoverageReportStopsCallingSummonerUnimplemented() {
        // Summoner works — the two tests above put a Forward in the Break Zone through the real
        // dispatch — but the reports called it unparsed, because they ask parse() of the printed
        // text and this card's printed text is a conditional parse() declines on purpose.
        // dispatchedByTriggers is the exclusion that exists for exactly this, and it had no arm
        // for the extra-cost rewrite the executor performs before it asks parse() anything.
        CardData summoner = summoner27064C();
        AutoAbility etf = summoner.autoAbilities().get(0);

        assertNull(ActionResolver.parse(etf.effectText(), summoner),
                "the printed text is still, correctly, unreadable");
        assertTrue(AutoAbilityTriggers.dispatchedByTriggers(etf, summoner),
                "but the branch that actually resolves is recognised, so the reports say so");
        assertTrue(AutoAbilityParsingTest.isAutoAbilityRecognized(etf, summoner));
    }

    @Test
    void theExtraCostArmChecksThePayoffRatherThanMatchingTheWording() {
        // The property that keeps the arm honest: it claims an ability only when the branch that
        // will actually resolve parses, so a card whose payoff is unimplemented keeps reporting as
        // the gap it is. An arm that claimed the shape on sight would hide every one of them.
        //
        // The payoff here is invented — no printing carries it — because the corpus has none left:
        // Prishe 14-128H was the last extra-cost ability whose payoff did not parse, and she does
        // now (see prisheRevealsAndPlaysFromEitherOfTwoElements).
        CardData probe = makeExtraCostBackup("Probe", "Wind",
                "If you cast Probe, you may pay 《Wind》《2》 as an extra cost.[[br]]"
                + "When Probe enters the field, if you paid the extra cost, do something no "
                + "printed card has ever asked for.");
        AutoAbility etf = probe.autoAbilities().get(0);

        assertNull(ActionResolver.parse(ActionResolver.applyExtraCostPaid(etf.effectText()), probe),
                "the paid branch is what is unimplemented");
        assertFalse(AutoAbilityTriggers.dispatchedByTriggers(etf, probe));
        assertFalse(AutoAbilityParsingTest.isAutoAbilityRecognized(etf, probe));
    }

    @Test
    void theExtraCostArmNeverDisclaimsACardTheOrdinaryCheckRecognises() {
        // Samurai's shape has an unconditional lead-in, so parse() claims its printed text and the
        // new arm must not get in the way. Phrased as a bare `return parse(paid) != null` it would
        // have answered false here and short-circuited the rest of dispatchedByTriggers.
        CardData samurai = makeExtraCostBackup("Samurai", "Fire",
                "If you cast Samurai, you may pay 《Fire》《2》 as an extra cost.[[br]]"
                + "When Samurai enters the field, choose 1 Forward of cost 6 or more. "
                + "If you paid the extra cost, break it.");
        AutoAbility etf = samurai.autoAbilities().get(0);
        assertTrue(AutoAbilityParsingTest.isAutoAbilityRecognized(etf, samurai));
    }

    // =========================================================================================
    // Yuffie: regression test for a bug where activating a "Choose any number of [targets]..."
    // action ability (e.g. "Doom of the Living": "Choose any number of Forwards. Divide 24000
    // damage among them as you like.") silently failed — no target prompt, no effect, nothing on
    // the stack — because ActionResolver.preSelectTargets had its own separate copy of the
    // "Choose N" count extraction that didn't know about the "any number of" branch and threw a
    // NumberFormatException parsing a null count group, which aborted activation before the
    // ability ever reached the stack.
    // =========================================================================================

    private static CardData makePreSelectCard(String name) {
        return new CardData(null, name, "Wind", 3, 6000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    @Test
    void anyNumberChooseDoesNotThrowAndPromptsWithUnboundedMax() {
        CardData yuffie = makePreSelectCard("Yuffie");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(
                eq(Integer.MAX_VALUE), eq(true), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of(t));

        List<ForwardTarget> result = assertDoesNotThrow(() ->
                ActionResolver.preSelectTargets(
                        "Choose any number of Forwards. Divide 24000 damage among them as you like. (Units must be 1000.)",
                        yuffie, 0, ctx));

        assertEquals(List.of(t), result);
        verify(ctx).selectCharacters(eq(Integer.MAX_VALUE), eq(true), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
    }

    @Test
    void plainChooseCountStillWorks() {
        // Regression guard: the fix must not break the ordinary "Choose N" path.
        CardData card = makePreSelectCard("Barret");
        GameContext ctx = mock(GameContext.class);
        when(ctx.selectCharacters(
                eq(2), eq(true), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of());

        List<ForwardTarget> result = assertDoesNotThrow(() ->
                ActionResolver.preSelectTargets(
                        "Choose up to 2 Forwards. Divide 10000 damage among them as you like. (Units must be 1000.)",
                        card, 0, ctx));

        assertNotNull(result);
    }

    // =========================================================================================
    // Mime: "Mime's power becomes the same as your opponent's weakest Forward until the end of
    // the turn."
    // =========================================================================================

    private static final String MIME_TEXT =
            "Mime's power becomes the same as your opponent's weakest Forward until the end of the turn.";

    @Test
    void mimeSetsSourcePowerToOpponentsLowestForwardPower() {
        CardData mime = mock(CardData.class);
        when(mime.name()).thenReturn("Mime");

        Consumer<GameContext> fn = ActionResolver.parse(MIME_TEXT, mime);
        assertNotNull(fn, "Expected Mime's ability text to parse");

        GameContext ctx = mock(GameContext.class);
        when(ctx.opponentLowestForwardPower()).thenReturn(3000);

        fn.accept(ctx);

        verify(ctx).setSourceForwardBasePower(mime, 3000, EnumSet.noneOf(CardData.Trait.class));
    }

    @Test
    void mimeDoesNotFireWhenSourceNameDoesNotMatch() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Mime");

        Consumer<GameContext> fn = ActionResolver.parse(MIME_TEXT, other);

        assertNull(fn, "Ability text naming Mime should not resolve for a differently-named source");
    }

    // =========================================================================================
    // "《Dull》, discard 1 card: Choose 3 cards in your opponent's Break Zone. Remove them from
    // the game. If the discarded card is of Water Element, also draw 1 card, then discard 1
    // card." — the single-branch, additive-only discard-element conditional attached as a
    // secondary effect after a "Choose ... Remove them from the game" primary.
    // =========================================================================================

    private static final String DISCARD_RFG_EFFECT_TEXT =
            "Choose 3 cards in your opponent's Break Zone. Remove them from the game. "
            + "If the discarded card is of Water Element, also draw 1 card, then discard 1 card.";

    private static void stubOpponentBzTargets(GameContext ctx, List<ForwardTarget> result) {
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharactersFromBreakZone(
                eq(3), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(result);
    }

    @Test
    void removesThreeChosenCardsFromOpponentBzRegardlessOfDiscardElement() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);
        ForwardTarget t1 = new ForwardTarget(false, 1, ForwardTarget.CardZone.BREAK_ZONE);
        ForwardTarget t2 = new ForwardTarget(false, 2, ForwardTarget.CardZone.BREAK_ZONE);
        stubOpponentBzTargets(ctx, List.of(t0, t1, t2));
        when(ctx.lastDiscardedCostCardElements()).thenReturn(List.of("Fire"));

        Consumer<GameContext> fn = ActionResolver.parse(DISCARD_RFG_EFFECT_TEXT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).removeTargetFromGame(t0);
        verify(ctx).removeTargetFromGame(t1);
        verify(ctx).removeTargetFromGame(t2);
        verify(ctx, never()).drawCards(anyInt());
        verify(ctx, never()).selfDiscard(anyInt());
    }

    @Test
    void alsoDrawsThenDiscardsWhenDiscardedCardIsWater() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);
        stubOpponentBzTargets(ctx, List.of(t0));
        when(ctx.lastDiscardedCostCardElements()).thenReturn(List.of("Water"));

        Consumer<GameContext> fn = ActionResolver.parse(DISCARD_RFG_EFFECT_TEXT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).removeTargetFromGame(t0);
        verify(ctx).drawCards(1);
        verify(ctx).selfDiscard(1);
    }

    // Sahagin Chief self-bounce classification — the CPU uses these to avoid sacrificing a card to
    // the Break Zone just to return its own Forward to hand (a self-defeating proactive play).
    @Test
    void classifiesSahaginSelfOnlyForwardBounce() {
        String selfOnly = "Choose 1 Forward you control. Return it to its owner's hand.";
        assertTrue(ActionResolver.isReturnForwardToHandEffect(selfOnly));
        assertTrue(ActionResolver.isReturnOwnForwardToHandEffect(selfOnly),
                "\"Forward you control\" bounce must be recognised as self-only");
    }

    @Test
    void classifiesSahaginAnyTargetForwardBounceAsNotSelfOnly() {
        String anyTarget = "Choose up to 2 Forwards. Return them to their owners' hands. "
                + "You can only use this ability if 3 or more Monster Counters are placed on Sahagin Chief.";
        assertTrue(ActionResolver.isReturnForwardToHandEffect(anyTarget));
        assertFalse(ActionResolver.isReturnOwnForwardToHandEffect(anyTarget),
                "an unqualified \"Forwards\" bounce can hit the opponent and is not self-only");
    }

    @Test
    void nonBounceEffectIsNotClassifiedAsForwardBounce() {
        assertFalse(ActionResolver.isReturnForwardToHandEffect(
                "Choose 1 Forward. Deal it 8000 damage."));
        assertFalse(ActionResolver.isReturnForwardToHandEffect(
                "Choose 1 Backup. Return it to its owner's hand."));
    }

    // Delita (16-014R): "Remove 1 Forward other than Delita from the game: Delita gains \"If Delita
    // deals damage to a Forward, the damage increases by 2000 instead.\" until the end of the turn."
    // The action ability grants the source its own outgoing-flat-boost field ability for the turn.
    private static final String DELITA_GRANT_EFFECT =
            "Delita gains \"If Delita deals damage to a Forward, the damage increases by 2000 instead.\" "
            + "until the end of the turn.";

    @Test
    void delitaGrantsSelfOutgoingDamageBoostUntilEot() {
        CardData delita = makeForward("Delita", "Ice", 4, 8000);
        assertEquals("GainOutgoingDmgBoostUntilEot",
                ActionResolver.matchedPatternName(DELITA_GRANT_EFFECT, delita));
        Consumer<GameContext> fn = ActionResolver.parse(DELITA_GRANT_EFFECT, delita);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).boostSelfOutgoingDamageThisTurn(delita, 2000);
    }

    @Test
    void delitaGrantActionAbilityParsesFromCardText() {
        String abilityLine = "Remove 1 Forward other than Delita from the game: " + DELITA_GRANT_EFFECT;
        CardData delita = makeForward("Delita", "Ice", 4, 8000);
        ActionAbility ab = CardData.parseActionAbilities(abilityLine).stream().findFirst().orElse(null);
        assertNotNull(ab, "the action ability should parse");
        assertFalse(ab.removeFromGameCosts().isEmpty(), "its cost is remove-from-game");
        assertNotNull(ActionResolver.parse(ab.effectText(), delita),
                "the granted-ability effect text (with its quotes) should be recognized");
    }

    // Hilda (6-122H): "draw 1 card for each Forward you control. You can only draw up to 4 cards
    // with this ability." — draws min(Forwards, 4).
    private static final String HILDA_DRAW =
            "draw 1 card for each Forward you control. You can only draw up to 4 cards with this ability.";

    @Test
    void hildaDrawsOnePerForwardBelowCap() {
        Consumer<GameContext> fn = ActionResolver.parse(HILDA_DRAW, null);
        assertNotNull(fn, "Hilda's draw-per-Forward ability should parse");
        GameContext ctx = mock(GameContext.class);
        when(ctx.selfForwardCount()).thenReturn(2);
        fn.accept(ctx);
        verify(ctx).drawCards(2);
    }

    @Test
    void hildaDrawCapsAtFour() {
        Consumer<GameContext> fn = ActionResolver.parse(HILDA_DRAW, null);
        GameContext ctx = mock(GameContext.class);
        when(ctx.selfForwardCount()).thenReturn(6);
        fn.accept(ctx);
        verify(ctx).drawCards(4);
    }

    @Test
    void hildaDrawsNothingWithNoForwards() {
        Consumer<GameContext> fn = ActionResolver.parse(HILDA_DRAW, null);
        GameContext ctx = mock(GameContext.class);
        when(ctx.selfForwardCount()).thenReturn(0);
        fn.accept(ctx);
        verify(ctx, never()).drawCards(anyInt());
    }

    // "Choose 1 Forward. Remove the top card of your deck from the game. If the removed card is a
    // Forward, break it. If not, deal it 3000 damage." — both branches act on the chosen Forward.
    private static final String RFP_TOP_DECK_IF_FWD =
            "Choose 1 Forward. Remove the top card of your deck from the game. "
            + "If the removed card is a Forward, break it. If not, deal it 3000 damage.";

    private static GameContext rfpTopDeckMock(ForwardTarget t, boolean removedForward) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.removeTopCardOfDeckFromGameIsForward()).thenReturn(removedForward);
        return ctx;
    }

    @Test
    void topDeckRemovalCountReportsNeededCardsForActivationGate() {
        // canActivateAbility uses this to forbid the ability when the deck can't supply the removal.
        assertEquals(1, ActionResolver.topDeckRemovalCount(RFP_TOP_DECK_IF_FWD));
        assertEquals(3, ActionResolver.topDeckRemovalCount("Remove the top 3 cards of your deck from the game."));
        assertEquals(0, ActionResolver.topDeckRemovalCount("Choose 1 Forward. Break it."));
    }

    @Test
    void removeTopDeckBreaksChosenTargetWhenRemovedIsForward() {
        Consumer<GameContext> fn = ActionResolver.parse(RFP_TOP_DECK_IF_FWD, null);
        assertNotNull(fn, "the remove-top-deck conditional ability should parse");
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = rfpTopDeckMock(t, true);
        fn.accept(ctx);
        verify(ctx).breakTarget(t);
        verify(ctx, never()).damageTarget(eq(t), anyInt());
    }

    @Test
    void removeTopDeckDamagesChosenTargetWhenRemovedIsNotForward() {
        Consumer<GameContext> fn = ActionResolver.parse(RFP_TOP_DECK_IF_FWD, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = rfpTopDeckMock(t, false);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 3000);
        verify(ctx, never()).breakTarget(t);
    }

    // 28-091R Vorpal Bunny — the mill sibling of the block above: the chosen Forward is broken only
    // when the milled card MISSES the printed type, so the two arms are the reverse of Gilgamesh's.
    private static final String VORPAL_BUNNY_MILL =
            "Choose 1 Forward of cost 3 or less opponent controls. Put the top card of your deck "
            + "into the Break Zone. If the card put into the Break Zone is not a Forward, break the "
            + "chosen Forward.";

    private static GameContext millTopDeckMock(ForwardTarget t, boolean milledIsNotForward) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.millTopDeckIsNotType("Forward")).thenReturn(milledIsNotForward);
        return ctx;
    }

    @Test
    void vorpalBunnyIsNamedForTheWholeCompoundFollowup() {
        // The ". " split described it as "ChooseCharacter / ? + ?" — a mill that gates nothing and a
        // break with no condition in front of it.
        assertEquals("ChooseCharacter / MillTopDeckIfNotForwardBreak",
                ActionResolver.fullDescription(VORPAL_BUNNY_MILL, null));
    }

    @Test
    void vorpalBunnyBreaksChosenForwardWhenMilledCardIsNotAForward() {
        Consumer<GameContext> fn = ActionResolver.parse(VORPAL_BUNNY_MILL, null);
        assertNotNull(fn, "the mill-then-conditional-break ability should parse");
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = millTopDeckMock(t, true);
        fn.accept(ctx);
        verify(ctx).millTopDeckIsNotType("Forward");
        verify(ctx).breakTarget(t);
    }

    @Test
    void vorpalBunnySparesChosenForwardWhenMilledCardIsAForward() {
        Consumer<GameContext> fn = ActionResolver.parse(VORPAL_BUNNY_MILL, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = millTopDeckMock(t, false);
        fn.accept(ctx);
        // The mill is unconditional; only the break is gated on the type mismatch.
        verify(ctx).millTopDeckIsNotType("Forward");
        verify(ctx, never()).breakTarget(any());
    }

    @Test
    void vorpalBunnyMillsEvenWhenTheChoiceFindsNoForward() {
        // "Choose" with no legal target still resolves the rest of the ability.
        Consumer<GameContext> fn = ActionResolver.parse(VORPAL_BUNNY_MILL, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of());
        when(ctx.millTopDeckIsNotType("Forward")).thenReturn(true);
        fn.accept(ctx);
        verify(ctx).millTopDeckIsNotType("Forward");
        verify(ctx, never()).breakTarget(any());
    }

    // 2-097H Al-Cid — "You may play …. If you do so, deal it N damage." inside a choose followup.
    // The payoff's "it" is the Forward the header chose, not the Forward just played.
    private static final String AL_CID_MAY_PLAY =
            "Choose 1 active Forward opponent controls. You may play 1 Lightning Forward of cost 3 "
            + "or less from your hand onto the field. If you do so, deal it 6000 damage.";

    private static GameContext mayPlayFromHandMock(ForwardTarget t, boolean played) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        // The real playCharacterFromHand marks the effect fizzled when nothing is played; a mock
        // does neither, so the progress flag is stubbed directly.
        when(ctx.effectMadeProgress()).thenReturn(played);
        return ctx;
    }

    @Test
    void alCidIsNamedForTheWholeOptionalPlayFollowup() {
        // The ". " split described it as "ChooseCharacter / ? + Damage" — a burn owed only on the
        // optional play reported as one that always happens.
        assertEquals("ChooseCharacter / YouMayPlayFromHand[Damage]",
                ActionResolver.fullDescription(AL_CID_MAY_PLAY, null));
    }

    @Test
    void alCidOffersThePlayWithThePrintedElementAndCostFilters() {
        Consumer<GameContext> fn = ActionResolver.parse(AL_CID_MAY_PLAY, null);
        assertNotNull(fn, "the optional play-from-hand followup should parse");
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = mayPlayFromHandMock(t, true);
        fn.accept(ctx);
        // Forwards only, Lightning only, cost 3 or less — read by PLAY_FROM_HAND_PATTERN, not
        // re-specified by the new followup pattern.
        verify(ctx).playCharacterFromHand(eq(true), eq(false), eq(false), eq(3), eq("less"),
                anyInt(), any(), any(), any(), eq("Lightning"), any(), anyBoolean(), any(),
                anyBoolean(), any());
    }

    @Test
    void alCidDamagesTheChosenForwardOnlyWhenAForwardWasPlayed() {
        Consumer<GameContext> fn = ActionResolver.parse(AL_CID_MAY_PLAY, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = mayPlayFromHandMock(t, true);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
    }

    @Test
    void alCidDealsNoDamageWhenThePlayIsDeclined() {
        // The regression this wiring closes: the ". " split ran the damage unconditionally.
        Consumer<GameContext> fn = ActionResolver.parse(AL_CID_MAY_PLAY, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = mayPlayFromHandMock(t, false);
        fn.accept(ctx);
        verify(ctx).resetEffectProgress();
        verify(ctx, never()).damageTarget(any(), anyInt());
    }

    // The Opus 23 "instead" cycle — "choose 1 Forward. <do X to it>. If you control 5 or more
    // Backups, <do X to a whole row> instead." The word that carries the whole ability is
    // "instead": one arm or the other, never both. Before this was read off the whole followup the
    // split ran the base AND the gated sweep on top of it whenever the condition held.
    private static final String DANCER_SWEEP_INSTEAD =
            "Choose 1 Forward. It loses 2000 power until the end of the turn. If you control 5 or "
            + "more Backups, all the Forwards opponent controls lose 4000 power until the end of "
            + "the turn instead.";

    private static final String PUPPETMASTER_SWEEP_INSTEAD =
            "Choose 1 Forward. Dull it. If you control 5 or more Backups, dull all the Forwards "
            + "opponent controls instead.";

    private static GameContext sweepInsteadMock(ForwardTarget t, boolean conditionMet) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.controlConditionMet(any())).thenReturn(conditionMet);
        return ctx;
    }

    @Test
    void dancerIsNamedForBothArmsOfTheInstead() {
        assertEquals("IfControl(5+ Backup: AllFieldPowerBoost | else ChooseCharacter / PowerReduce)",
                ActionResolver.fullDescription(DANCER_SWEEP_INSTEAD, null));
    }

    @Test
    void dancerReducesOnlyTheChosenForwardBelowTheBackupThreshold() {
        Consumer<GameContext> fn = ActionResolver.parse(DANCER_SWEEP_INSTEAD, null);
        assertNotNull(fn, "the control-gated sweep followup should parse");
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = sweepInsteadMock(t, false);
        fn.accept(ctx);
        verify(ctx).reduceTarget(eq(t), eq(2000), any());
        verify(ctx, never()).applyMassFieldPowerBoost(anyInt(), anyBoolean(), anyBoolean(),
                anyBoolean(), anyBoolean(), any(), anyInt(), any(), any(), any(), any());
    }

    @Test
    void dancerSweepsInsteadOfReducingAtFiveBackups() {
        // The regression: "instead" means the chosen Forward is NOT also reduced.
        Consumer<GameContext> fn = ActionResolver.parse(DANCER_SWEEP_INSTEAD, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = sweepInsteadMock(t, true);
        fn.accept(ctx);
        // -4000 across the opponent's Forwards only.
        verify(ctx).applyMassFieldPowerBoost(eq(-4000), eq(true), anyBoolean(), eq(true), eq(false),
                any(), anyInt(), any(), any(), any(), any());
        verify(ctx, never()).reduceTarget(any(), anyInt(), any());
    }

    @Test
    void puppetmasterTakesTheSameBranchWithADullBase() {
        // The second member of the cycle, and the reason the branch reads both halves through the
        // existing parsers rather than spelling out a power reduction: nothing here is Dancer-shaped.
        assertEquals("IfControl(5+ Backup: AllFieldEffect | else ChooseCharacter / Dull)",
                ActionResolver.fullDescription(PUPPETMASTER_SWEEP_INSTEAD, null));

        Consumer<GameContext> fn = ActionResolver.parse(PUPPETMASTER_SWEEP_INSTEAD, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

        GameContext below = sweepInsteadMock(t, false);
        fn.accept(below);
        verify(below).dullTarget(t);

        GameContext at = sweepInsteadMock(t, true);
        fn.accept(at);
        verify(at).controlConditionMet(any());
        verify(at, never()).dullTarget(any());
    }

    // Granted field abilities via "gains \"…\" until the end of the turn":
    // Tsukinowa (cannot be blocked by cost), Ace/Tifa (can attack twice, with traits/power).
    @Test
    void tsukinowaGrantsSelfCannotBeBlockedByCost() {
        CardData tsukinowa = makeForward("Tsukinowa", "Wind", 2, 5000);
        String effect = "Tsukinowa gains \"Tsukinowa cannot be blocked by a Forward of cost 5 or more.\" "
                + "until the end of the turn.";
        assertEquals("GainsQuotedFieldAbilityUntilEot", ActionResolver.matchedPatternName(effect, tsukinowa));
        Consumer<GameContext> fn = ActionResolver.parse(effect, tsukinowa);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).grantSelfCannotBeBlockedByCost(tsukinowa, 5, true);
    }

    // Layle 28-076C: the grant is followed by "Each player can use this ability.", a restriction
    // sentence captured as a flag on the ability — it must not defeat the end-anchored grant pattern.
    @Test
    void layleGrantsSelfCannotBlockDespiteTrailingEachPlayerSentence() {
        CardData layle = makeForward("Layle", "Wind", 1, 3000);
        String effect = "Layle gains \"Layle cannot block.\" until the end of the turn. "
                + "Each player can use this ability.";
        assertEquals("GainsQuotedFieldAbilityUntilEot", ActionResolver.matchedPatternName(effect, layle));
        Consumer<GameContext> fn = ActionResolver.parse(effect, layle);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).grantSelfCannotBlockUntilEndOfTurn(layle);
    }

    @Test
    void layleActionAbilityIsUsableByEitherPlayer() {
        String text = "If Layle is dealt damage, the damage becomes 0 instead.[[br]]"
                + "《1》: Layle gains \"Layle cannot block.\" until the end of the turn. "
                + "Each player can use this ability.";
        List<ActionAbility> abilities = CardData.parseActionAbilities(text);
        assertEquals(1, abilities.size());
        ActionAbility ability = abilities.get(0);
        assertTrue(ability.usableByEitherPlayer());
        CardData layle = makeForward("Layle", "Wind", 1, 3000);
        assertNotNull(ActionResolver.parse(ability.effectText(), layle),
                "Layle's action ability effect should resolve");
    }

    @Test
    void aceGrantsBraveAndAttackTwice() {
        CardData ace = makeForward("Ace", "Fire", 3, 7000);
        String effect = "Until the end of the turn, Ace gains Brave and \"Ace can attack twice in the same turn.\"";
        Consumer<GameContext> fn = ActionResolver.parse(effect, ace);
        assertNotNull(fn, "Ace's grant (Brave + attack twice) should parse");
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).boostSourceForward(eq(ace), eq(0), eq(java.util.EnumSet.of(CardData.Trait.BRAVE)));
        verify(ctx).grantMaxAttacksUntilEndOfTurn(ace, 2);
    }

    @Test
    void tifaGrantsPowerHasteAndAttackTwice() {
        CardData tifa = makeForward("Tifa", "Fire", 4, 8000);
        String effect = "Until the end of the turn, Tifa gains +2000 power, Haste and "
                + "\"Tifa can attack twice in the same turn.\"";
        Consumer<GameContext> fn = ActionResolver.parse(effect, tifa);
        assertNotNull(fn, "Tifa's grant (power + Haste + attack twice) should parse");
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).boostSourceForward(eq(tifa), eq(2000), eq(java.util.EnumSet.of(CardData.Trait.HASTE)));
        verify(ctx).grantMaxAttacksUntilEndOfTurn(tifa, 2);
    }

    // Gladiolus: "Choose 1 Forward. Deal it damage equal to Gladiolus' power." — the card's own
    // text uses a bare apostrophe (no trailing 's'), so "<name>'s power" must accept "'s?".
    @Test
    void dealDamageEqualToNamedPowerAllowsApostropheWithoutS() {
        String full = "Choose 1 Forward. Deal it damage equal to Gladiolus' power.";
        Consumer<GameContext> fn = ActionResolver.parse(full, null);
        assertNotNull(fn, "\"Gladiolus' power\" (apostrophe, no s) should parse");
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.fieldForwardPowerByName("Gladiolus")).thenReturn(6000);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
    }

    @Test
    void dealDamageEqualToNamedPowerStillWorksWithApostropheS() {
        String full = "Choose 1 Forward. Deal it damage equal to Ifrit's power.";
        Consumer<GameContext> fn = ActionResolver.parse(full, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.fieldForwardPowerByName("Ifrit")).thenReturn(9000);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 9000);
    }

    // Amarant: "When Amarant enters the field, choose 1 Forward. Deal it 3000 damage for every
    // 2 Fire Characters you control." — "for every N" scales by groups of N, rounding down, and
    // must not be claimed by the flat-damage followup (which would drop the scaling entirely).
    private static final String AMARANT_DAMAGE_PER_TWO_FIRE =
            "Choose 1 Forward. Deal it 3000 damage for every 2 Fire Characters you control.";

    /** Stubs a single chosen Forward and the Fire-Character count Amarant scales off. */
    private static ForwardTarget stubChooseWithFireCharacterCount(GameContext ctx, int fireCharacters) {
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.countSelfFieldCards(true, true, true, null, null, null, "fire", -1))
                .thenReturn(fireCharacters);
        return t;
    }

    @Test
    void damageForEveryTwoScalesByGroupCount() {
        Consumer<GameContext> fn = ActionResolver.parse(AMARANT_DAMAGE_PER_TWO_FIRE, null);
        assertNotNull(fn, "\"for every 2 Fire Characters you control\" should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithFireCharacterCount(ctx, 4);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
    }

    @Test
    void damageForEveryTwoRoundsGroupCountDown() {
        Consumer<GameContext> fn = ActionResolver.parse(AMARANT_DAMAGE_PER_TWO_FIRE, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithFireCharacterCount(ctx, 5);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
    }

    @Test
    void damageForEveryTwoDealsNothingBelowOneFullGroup() {
        Consumer<GameContext> fn = ActionResolver.parse(AMARANT_DAMAGE_PER_TWO_FIRE, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithFireCharacterCount(ctx, 1);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 0);
    }

    // Tonberry: "When Tonberry is put from the field into the Break Zone, choose 1 Forward opponent
    // controls. Deal it 1000 damage for every 2 Forwards in your Break Zone." — a Break Zone count
    // filtered by card type, which the Card-Name-only Break Zone branch could not express.
    private static final String TONBERRY_DAMAGE_PER_TWO_BZ_FORWARDS =
            "Choose 1 Forward opponent controls. Deal it 1000 damage for every 2 Forwards in your Break Zone.";

    @Test
    void damageForEveryTwoBreakZoneForwardsScalesByGroupCount() {
        Consumer<GameContext> fn = ActionResolver.parse(TONBERRY_DAMAGE_PER_TWO_BZ_FORWARDS, null);
        assertNotNull(fn, "\"for every 2 Forwards in your Break Zone\" should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCardsByType(true, false, false, false)).thenReturn(7);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 3000);
    }

    // The Break Zone count is type-filtered, so Backups/Monsters/Summons sharing the zone must not
    // inflate it — Tonberry itself is a Monster and lands there before its own ability resolves.
    @Test
    void damageForEveryTwoBreakZoneForwardsCountsForwardsOnly() {
        Consumer<GameContext> fn = ActionResolver.parse(TONBERRY_DAMAGE_PER_TWO_BZ_FORWARDS, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCardsByType(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
                .thenReturn(0);
        when(ctx.countSelfBreakZoneCardsByType(true, false, false, false)).thenReturn(4);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 2000);
        verify(ctx, never()).countSelfBreakZoneCards(any(), any());
    }

    // Yuna 20-117L (Holy): "Deal it 3000 damage for each Summon in your Break Zone." — the same
    // Break-Zone-by-type source, ungrouped, over the Summon type.
    @Test
    void damageForEachBreakZoneSummonScalesPerSummon() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 3000 damage for each Summon in your Break Zone.", null);
        assertNotNull(fn, "\"for each Summon in your Break Zone\" should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCardsByType(false, false, false, true)).thenReturn(3);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 9000);
    }

    // Atomos 25-053H and Cyan 24-003H: "Deal it 1000 damage for each card in your Break Zone."
    // "card" means the whole zone, so it must reach the unfiltered count rather than the
    // type-filtered one that backs "Forwards in your Break Zone".
    @Test
    void damageForEachBreakZoneCardCountsTheWholeZone() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 1000 damage for each card in your Break Zone.", null);
        assertNotNull(fn, "\"for each card in your Break Zone\" should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCards(null, null)).thenReturn(6);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
        verify(ctx, never()).countSelfBreakZoneCardsByType(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
    }

    // "Card Name X in your Break Zone" must still reach the name-filtered count, not the type one.
    @Test
    void damageForEachNamedBreakZoneCardStillUsesNameFilter() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 1000 damage for each Card Name Shiva in your Break Zone.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCards("Shiva", null)).thenReturn(2);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 2000);
        verify(ctx, never()).countSelfBreakZoneCardsByType(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
    }

    // "for each" stays group size 1 — the widened pattern must not change the ungrouped form.
    @Test
    void damageForEachStillScalesOnePerCharacter() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 1000 damage for each Fire Character you control.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithFireCharacterCount(ctx, 3);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 3000);
    }

    // Luneth 16-019R, second Attack-Phase option: "Deal it 1000 damage for each Job Warrior of
    // Light or Fire Character you control." Two source halves on different axes — a job and an
    // element+type. The plain Job branch of FOLLOWUP_DAMAGE_FOR_EACH used to swallow the whole
    // phrase as one job name ("Warrior of Light or Fire Character"), which no card ever has, so
    // the ability always dealt 0. The union branch has to be checked ahead of it.
    private static final String LUNETH_DAMAGE_PER_WOL_OR_FIRE =
            "Choose 1 Forward. Deal it 1000 damage for each Job Warrior of Light or Fire Character you control.";

    /**
     * Stubs the three counts the union source is built from: the job half over all card types,
     * the element half over the types its noun spans, and their overlap.
     */
    private static ForwardTarget stubChooseWithJobOrElementCounts(
            GameContext ctx, String job, String element, int jobCount, int elemCount, int bothCount) {
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfFieldCards(true, true, true, job, null)).thenReturn(jobCount);
        when(ctx.countSelfFieldCards(true, true, true, null, null, null, element, -1)).thenReturn(elemCount);
        when(ctx.countSelfFieldCards(true, true, true, job, null, null, element, -1)).thenReturn(bothCount);
        return t;
    }

    // A Fire Warrior of Light satisfies both halves, and Luneth's own board is full of them —
    // summing the two counts would double every one of them.
    @Test
    void damageForEachJobOrElementCountsOverlapOnce() {
        Consumer<GameContext> fn = ActionResolver.parse(LUNETH_DAMAGE_PER_WOL_OR_FIRE, null);
        assertNotNull(fn, "\"for each Job X or [Element] Type you control\" should parse");
        GameContext ctx = mock(GameContext.class);
        // 3 Warriors of Light, 4 Fire Characters, 2 cards that are both → 5 distinct cards.
        ForwardTarget t = stubChooseWithJobOrElementCounts(ctx, "Warrior of Light", "fire", 3, 4, 2);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 5000);
    }

    // The job half is not type-restricted, so a non-Fire Warrior of Light Backup still counts
    // even though the element half only reaches Characters of that Element.
    @Test
    void damageForEachJobOrElementCountsEitherHalfAlone() {
        Consumer<GameContext> fn = ActionResolver.parse(LUNETH_DAMAGE_PER_WOL_OR_FIRE, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithJobOrElementCounts(ctx, "Warrior of Light", "fire", 2, 0, 0);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 2000);
    }

    // Ace 25-005H (Jackpot Shot) prints the same source with "and/or" instead of "or".
    @Test
    void damageForEachJobAndOrElementUsesTheSameUnion() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 2000 damage for each Job Class Zero Cadet and/or Fire Character you control.",
                null);
        assertNotNull(fn, "the \"and/or\" spelling should reach the same union source");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithJobOrElementCounts(ctx, "Class Zero Cadet", "fire", 2, 3, 1);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 8000);
    }

    // Monk 11-079C and Gekkou 11-006C: "for each Job Ninja or Card Name Ninja you control" — the
    // union's second half is a card name rather than an element. The generic vanilla cards named
    // after a job all carry the Job "Standard Unit", so in printed card data the two halves are
    // disjoint; they can still overlap in play, because a job-granting effect can put the Job
    // Ninja on a card already named Ninja.
    private static ForwardTarget stubChooseWithJobOrNameCounts(
            GameContext ctx, String job, String name, int jobCount, int nameCount, int bothCount) {
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfFieldCards(true, true, true, job, null)).thenReturn(jobCount);
        when(ctx.countSelfFieldCards(true, true, true, null, name)).thenReturn(nameCount);
        when(ctx.countSelfFieldCards(true, true, true, job, name)).thenReturn(bothCount);
        return t;
    }

    @Test
    void damageForEachJobOrCardNameAddsTheTwoDisjointHalves() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 2000 damage for each Job Ninja or Card Name Ninja you control.", null);
        assertNotNull(fn, "\"for each Job X or Card Name Y you control\" should parse");
        GameContext ctx = mock(GameContext.class);
        // 2 Forwards with the Job Ninja plus 3 vanilla cards named Ninja, no overlap → 5.
        ForwardTarget t = stubChooseWithJobOrNameCounts(ctx, "Ninja", "Ninja", 2, 3, 0);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 10000);
    }

    @Test
    void damageForEachJobOrCardNameCountsOverlapOnce() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 3000 damage for each Job Monk or Card Name Monk you control.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        // A card named Monk that has also been granted the Job Monk is in both halves → 3, not 4.
        ForwardTarget t = stubChooseWithJobOrNameCounts(ctx, "Monk", "Monk", 2, 2, 1);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 9000);
    }

    // Freya 26-095R prints both zones: her attack trigger counts the field, Dragon's Crest counts
    // the Break Zone. The Break Zone union must reach the zone counts and leave the field alone.
    @Test
    void damageForEachJobOrCardNameInBreakZoneUsesTheZoneCounts() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 2000 damage for each Job Dragoon and/or Card Name Dragoon in your Break Zone.",
                null);
        assertNotNull(fn, "the Break Zone union should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCards(null, "Dragoon")).thenReturn(2);
        when(ctx.countSelfBreakZoneCards("Dragoon", null)).thenReturn(4);
        when(ctx.countSelfBreakZoneCards("Dragoon", "Dragoon")).thenReturn(1);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 10000);
        verify(ctx, never()).countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(), any(), any());
    }

    // Freya's other half, over the field, on the same "and/or" spelling.
    @Test
    void damageForEachJobAndOrCardNameOnTheFieldStaysOnTheField() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 2000 damage for each Job Dragoon and/or Card Name Dragoon you control.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseWithJobOrNameCounts(ctx, "Dragoon", "Dragoon", 1, 2, 0);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
        verify(ctx, never()).countSelfBreakZoneCards(any(), any());
    }

    // The plain "Card Name X in your Break Zone" source shares the zone phrasing with the new
    // Break Zone union, so it must still reach the name-only count.
    @Test
    void damageForEachPlainBreakZoneNameIsNotClaimedByTheUnionBranch() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 1000 damage for each Card Name Dragoon in your Break Zone.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneCards("Dragoon", null)).thenReturn(3);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 3000);
        verify(ctx, never()).countSelfBreakZoneCards(any(), eq("Dragoon"));
    }

    // Fran 10-060L: "Deal it 1000 damage for each Job Sky Pirate other than Fran you control."
    // Fran has the Job Sky Pirate herself, so the exclusion is what stops her from counting
    // herself — and it drops every card named Fran, not just the ability's source.
    private static final String FRAN_DAMAGE_PER_OTHER_SKY_PIRATE =
            "Choose 1 Forward. Deal it 1000 damage for each Job Sky Pirate other than Fran you control.";

    @Test
    void damageForEachJobOtherThanNameSubtractsTheExcludedCards() {
        Consumer<GameContext> fn = ActionResolver.parse(FRAN_DAMAGE_PER_OTHER_SKY_PIRATE, null);
        assertNotNull(fn, "\"for each Job X other than Name you control\" should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        // 3 Sky Pirates on the field, one of which is Fran → 2 count.
        when(ctx.countSelfFieldCards(true, true, true, "Sky Pirate", null)).thenReturn(3);
        when(ctx.countSelfFieldCards(true, true, true, "Sky Pirate", "Fran")).thenReturn(1);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 2000);
    }

    // With Fran as the only Sky Pirate the ability does nothing — the case the old parse got
    // wrong in the other direction, matching a job named "Sky Pirate other than Fran".
    @Test
    void damageForEachJobOtherThanNameIsZeroWhenOnlyTheExcludedCardQualifies() {
        Consumer<GameContext> fn = ActionResolver.parse(FRAN_DAMAGE_PER_OTHER_SKY_PIRATE, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfFieldCards(true, true, true, "Sky Pirate", null)).thenReturn(1);
        when(ctx.countSelfFieldCards(true, true, true, "Sky Pirate", "Fran")).thenReturn(1);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 0);
    }

    // Joshua 26-009L: "for each Job Eikon in your Break Zone and/or Job Eikon you own removed
    // from the game" — one job counted across two zones. The zones are disjoint, so this one sums
    // outright; countSelfBreakZoneAndRfgCards already does that.
    @Test
    void damageForEachJobAcrossBreakZoneAndRemovedFromGameSumsBothZones() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 2000 damage for each Job Eikon in your Break Zone and/or Job Eikon you own removed from the game.",
                null);
        assertNotNull(fn, "the Break-Zone-plus-removed-from-game source should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfBreakZoneAndRfgCards(null, "Eikon")).thenReturn(3);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 6000);
    }

    // The backreference ties both halves to one job, because the count behind them takes a single
    // job filter. A card naming two different jobs must not quietly be counted as only the first.
    @Test
    void damageForEachAcrossZonesDoesNotClaimTwoDifferentJobs() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 2000 damage for each Job Eikon in your Break Zone and/or Job Dominant you own removed from the game.",
                null);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        if (fn != null) fn.accept(ctx);
        verify(ctx, never()).countSelfBreakZoneAndRfgCards(any(), eq("Eikon"));
        verify(ctx, never()).damageTarget(t, 6000);
    }

    // The union branch sits ahead of the plain Job branch, so the plain form must still reach the
    // single job count and must not consult the element counts.
    @Test
    void damageForEachPlainJobStillUsesTheSingleJobCount() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 1000 damage for each Job Warrior of Light you control.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = stubChooseOneTarget(ctx);
        when(ctx.countSelfFieldCards(true, true, true, "Warrior of Light", null)).thenReturn(4);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 4000);
        verify(ctx, never()).countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyInt());
    }

    // "If the discarded card is of Wind Element, it also loses all its abilities until the end of the
    // turn." — the target-additive discard conditional tacked onto a "Choose 1 Forward" primary.
    private static final String DISCARD_COND_LOSE_ABILITIES =
            "If the discarded card is of Wind Element, it also loses all its abilities until the end of the turn.";

    @Test
    void discardConditionalTargetLosesAbilitiesWhenElementMatches() {
        Consumer<GameContext> fn = ActionResolver.parse(DISCARD_COND_LOSE_ABILITIES, null);
        assertNotNull(fn, "target-additive discard conditional (\"it also loses...\") should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.lastChosenTargets()).thenReturn(List.of(t));
        when(ctx.lastDiscardedCostCardElements()).thenReturn(List.of("Wind"));
        fn.accept(ctx);
        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
    }

    @Test
    void discardConditionalTargetNoAbilityLossWhenElementDiffers() {
        Consumer<GameContext> fn = ActionResolver.parse(DISCARD_COND_LOSE_ABILITIES, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.lastDiscardedCostCardElements()).thenReturn(List.of("Fire"));
        fn.accept(ctx);
        verify(ctx, never()).targetLoseAllAbilitiesUntilEndOfTurn(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void discardConditionalRoutesThroughChooseForwardPrimary() {
        String full = "Choose 1 Forward. It loses 1000 power until the end of the turn. "
                + "If the discarded card is of Wind Element, it also loses all its abilities until the end of the turn.";
        Consumer<GameContext> fn = ActionResolver.parse(full, null);
        assertNotNull(fn, "the full Choose-Forward + conditional-followup effect should parse");
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        when(ctx.lastChosenTargets()).thenReturn(List.of(t));
        when(ctx.lastDiscardedCostCardElements()).thenReturn(List.of("Wind"));
        fn.accept(ctx);
        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
    }

    // Corsair: "draw 1 card, then discard 1 card from your hand. If the discarded card is a
    // Multi-Element card, draw 1 card, then discard 1 card from your hand." — additive repeat.
    private static final String CORSAIR_DRAW_DISCARD =
            "draw 1 card, then discard 1 card from your hand. If the discarded card is a "
            + "Multi-Element card, draw 1 card, then discard 1 card from your hand.";

    @Test
    void drawDiscardRepeatsWhenDiscardIsMultiElement() {
        Consumer<GameContext> fn = ActionResolver.parse(CORSAIR_DRAW_DISCARD, null);
        assertNotNull(fn, "draw/discard + Multi-Element conditional should parse");
        GameContext ctx = mock(GameContext.class);
        when(ctx.lastDiscardedCardIsMultiElement()).thenReturn(true);
        fn.accept(ctx);
        verify(ctx, times(2)).drawCards(1);
        verify(ctx, times(2)).selfDiscard(1);
    }

    @Test
    void drawDiscardDoesNotRepeatWhenDiscardNotMultiElement() {
        Consumer<GameContext> fn = ActionResolver.parse(CORSAIR_DRAW_DISCARD, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.lastDiscardedCardIsMultiElement()).thenReturn(false);
        fn.accept(ctx);
        verify(ctx, times(1)).drawCards(1);
        verify(ctx, times(1)).selfDiscard(1);
    }

    // Prishe: "Discard 1 card: Prishe gains +2000 power ... If the discarded card is a Card Name
    // Prishe, Prishe gains +4000 power ... instead." — the "instead" (replacement) discard conditional.
    private static final String PRISHE_INSTEAD =
            "Prishe gains +2000 power until the end of the turn. If the discarded card is a Card Name "
            + "Prishe, Prishe gains +4000 power until the end of the turn instead.";

    @Test
    void discardConditionalSelfBoostUsesInsteadWhenNameMatches() {
        CardData prishe = makeForward("Prishe", "Wind", 3, 5000);
        Consumer<GameContext> fn = ActionResolver.parse(PRISHE_INSTEAD, prishe);
        assertNotNull(fn, "self-boost 'instead' discard conditional should parse");
        GameContext ctx = mock(GameContext.class);
        when(ctx.lastDiscardedCostCardName()).thenReturn("Prishe");
        fn.accept(ctx);
        verify(ctx).boostSourceForward(eq(prishe), eq(4000), any());
        verify(ctx, never()).boostSourceForward(eq(prishe), eq(2000), any());
    }

    @Test
    void discardConditionalSelfBoostUsesBaseWhenNameDiffers() {
        CardData prishe = makeForward("Prishe", "Wind", 3, 5000);
        Consumer<GameContext> fn = ActionResolver.parse(PRISHE_INSTEAD, prishe);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.lastDiscardedCostCardName()).thenReturn("Ulmia");
        fn.accept(ctx);
        verify(ctx).boostSourceForward(eq(prishe), eq(2000), any());
        verify(ctx, never()).boostSourceForward(eq(prishe), eq(4000), any());
    }

    // Porom 11-121C: "discard 1 card from your hand. If the discarded card is not a Category IV
    // card, draw 1 card. If the discarded card is a Category IV card, draw 2 cards then discard 1
    // card from your hand." Both branches used to be dropped by the sentence-splitting fallback,
    // which resolved the opening discard on its own and reported the ability handled.
    private static final String POROM_CATEGORY_BRANCHES =
            "discard 1 card from your hand. If the discarded card is not a Category IV card, draw 1 "
            + "card. If the discarded card is a Category IV card, draw 2 cards then discard 1 card "
            + "from your hand.";

    @Test
    void poromDiscardCategoryBranchTakesMatchingBranch() {
        Consumer<GameContext> fn = ActionResolver.parse(POROM_CATEGORY_BRANCHES, null);
        assertNotNull(fn, "Porom's two-branch Category discard conditional should parse");
        GameContext ctx = mock(GameContext.class);
        when(ctx.effectMadeProgress()).thenReturn(true);
        when(ctx.lastDiscardedCard()).thenReturn(makeForward("Fodder", "Water", 1, 1000));
        when(ctx.lastDiscardedCardIsCategory("IV")).thenReturn(true);
        fn.accept(ctx);
        verify(ctx).drawCards(2);
        verify(ctx, never()).drawCards(1);
        // Once for the ability's own discard, once for the discard the matching branch adds.
        verify(ctx, times(2)).selfDiscard(1);
    }

    @Test
    void poromDiscardCategoryBranchTakesNonMatchingBranch() {
        Consumer<GameContext> fn = ActionResolver.parse(POROM_CATEGORY_BRANCHES, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.effectMadeProgress()).thenReturn(true);
        when(ctx.lastDiscardedCard()).thenReturn(makeForward("Fodder", "Water", 1, 1000));
        when(ctx.lastDiscardedCardIsCategory("IV")).thenReturn(false);
        fn.accept(ctx);
        verify(ctx).drawCards(1);
        verify(ctx, never()).drawCards(2);
        verify(ctx, times(1)).selfDiscard(1);
    }

    @Test
    void poromDiscardCategoryBranchReportsItsName() {
        assertEquals("DiscardConditionalCategoryBranches",
                ActionResolver.matchedPatternName(POROM_CATEGORY_BRANCHES, null));
    }

    // Playtest: P2 cast Porom with an empty hand, discarded nothing and still drew 1. With no card
    // discarded there is no "discarded card" to be or not be Category IV, so neither branch runs.
    @Test
    void poromWithAnEmptyHandDrawsNothing() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().clear();
        CardData top = makeForward("Top", "Water", 1, 1000);
        stackP2Deck(mw, top);

        ActionResolver.parse(POROM_CATEGORY_BRANCHES, makeForward("Porom", "Water", 2, 5000))
                .accept(mw.buildGameContext(false));

        assertTrue(mw.gameState.getP2Hand().isEmpty(), "nothing discarded, so nothing drawn");
        assertTrue(mw.gameState.getP2MainDeck().contains(top));
    }

    @Test
    void poromDiscardingANonCategoryIvCardDrawsOne() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().clear();
        CardData fodder = makeForward("Fodder", "Water", 1, 1000);
        mw.gameState.getIdentity().put(fodder, false);
        mw.gameState.getP2Hand().add(fodder);
        CardData top = makeForward("Top", "Water", 1, 1000);
        stackP2Deck(mw, top);

        ActionResolver.parse(POROM_CATEGORY_BRANCHES, makeForward("Porom", "Water", 2, 5000))
                .accept(mw.buildGameContext(false));

        assertEquals(List.of(top), mw.gameState.getP2Hand());
    }

    // The branches have to agree on the Category and disagree on the negation, or the parser is
    // not reading a two-way branch and must not claim the text. (What it falls through to is the
    // sentence-splitting fallback, which takes the opening discard alone — the pre-existing
    // behaviour, and not something these texts should be promoted out of by a guess.)
    @Test
    void discardCategoryBranchesRejectedWhenCategoriesDiffer() {
        assertNotEquals("DiscardConditionalCategoryBranches", ActionResolver.matchedPatternName(
                "discard 1 card from your hand. If the discarded card is not a Category IV card, "
                + "draw 1 card. If the discarded card is a Category VII card, draw 2 cards.", null));
    }

    @Test
    void discardCategoryBranchesRejectedWhenBothBranchesAgreeOnNegation() {
        assertNotEquals("DiscardConditionalCategoryBranches", ActionResolver.matchedPatternName(
                "discard 1 card from your hand. If the discarded card is a Category IV card, "
                + "draw 1 card. If the discarded card is a Category IV card, draw 2 cards.", null));
    }

    // Gogo (15-028H) "Mimic": replay a special ability used this turn, without paying its cost.
    private static final String GOGO_TEXT =
            "When a Forward or Monster you control uses an action ability, Gogo uses the same action "
            + "ability without paying the cost. This effect will trigger only once per turn.[[br]]   "
            + "[[s]]Mimic [[/]]《S》《Dull》: Use 1 special ability that a Character has used this turn "
            + "other than Ability Name Mimic without paying the cost.";

    private static final String MIMIC_EFFECT =
            "Use 1 special ability that a Character has used this turn other than Ability Name Mimic "
            + "without paying the cost.";

    @Test
    void gogoMimicSpecialAbilityParses() {
        ActionAbility mimic = CardData.parseActionAbilities(GOGO_TEXT).stream()
                .filter(a -> a.abilityName().equalsIgnoreCase("Mimic")).findFirst().orElse(null);
        assertNotNull(mimic, "Gogo's Mimic special ability should parse");
        assertTrue(mimic.isSpecial(),   "Mimic has an 《S》 cost");
        assertTrue(mimic.requiresDull(), "Mimic has a 《Dull》 cost");
        assertEquals(MIMIC_EFFECT, mimic.effectText());
    }

    @Test
    void mimicEffectIsRecognizedAndImplemented() {
        assertTrue(ActionResolver.isUseSpecialAbilityUsedThisTurnEffect(MIMIC_EFFECT));
        CardData gogo = makeForward("Gogo", "Fire", 5, 9000);
        assertNotNull(ActionResolver.parse(MIMIC_EFFECT, gogo),
                "Mimic must resolve to an implemented effect so the ability is activatable");
    }

    @Test
    void mimicEffectDelegatesToContextExcludingItself() {
        CardData gogo = makeForward("Gogo", "Fire", 5, 9000);
        Consumer<GameContext> fn = ActionResolver.parse(MIMIC_EFFECT, gogo);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        // The excluded ability name ("Mimic") is threaded through so Gogo can't copy another Mimic.
        verify(ctx).useSpecialAbilityUsedThisTurn(gogo, "Mimic");
    }

    // Kadaj's second modal action: "Choose up to 2 cards from either player's Break Zone.
    // Remove them from the game." must offer BOTH break zones (bothZones=true), not just the
    // controller's. Regression guard for the dropped bothZones flag on the RFG followup path.
    @Test
    void eitherPlayerBreakZoneRfgOffersBothZones() {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharactersFromBreakZone(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of());

        String text = "Choose up to 2 cards from either player's Break Zone. Remove them from the game.";
        Consumer<GameContext> fn = ActionResolver.parse(text, null);
        assertNotNull(fn);
        fn.accept(ctx);

        // maxCount=2, upTo=true, bothZones=true (4th arg)
        verify(ctx).selectCharactersFromBreakZone(
                eq(2), eq(true), anyBoolean(), eq(true),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
    }

    // 19-116C Paine, the same scope carried through the board-state gate instead: "choose 2 cards
    // from either player's Break Zone. If you control 3 or more Category X Characters, remove them
    // from the game and draw 1 card."
    //
    // The selection runs before the gate is tested, so the mock's failing gate does not hide it —
    // and nothing else can see this argument. The golden file records parse outcome, pattern name
    // and description, none of which move when a flag is dropped on the way to the selection layer,
    // and logChooseHeader is built from bothZones directly, so the log would read "in either
    // player's Break Zone" over a one-zone offer.
    @Test
    void eitherPlayerBreakZoneUnderControlGateOffersBothZones() {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharactersFromBreakZone(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of());

        String text = "choose 2 cards from either player's Break Zone. If you control 3 or more "
                + "Category X Characters, remove them from the game and draw 1 card.";
        Consumer<GameContext> fn = ActionResolver.parse(text, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).selectCharactersFromBreakZone(
                eq(2), anyBoolean(), anyBoolean(), eq(true),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
    }

    // "from your opponent's Break Zone" is the flag's other side: opponentZone is set and
    // bothZones stays false. Pinned alongside the two above because the derivation suppresses one
    // when the other holds — a fix that hard-coded bothZones true would satisfy both of those and
    // only this one would notice.
    @Test
    void opponentBreakZoneDoesNotOfferBothZones() {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharactersFromBreakZone(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of());

        String text = "Choose up to 2 cards from your opponent's Break Zone. Remove them from the game.";
        Consumer<GameContext> fn = ActionResolver.parse(text, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).selectCharactersFromBreakZone(
                eq(2), eq(true), eq(true), eq(false),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
    }

    // =========================================================================================
    // Rubicante: "Name 1 Element. During this turn, if Rubicante is dealt damage by abilities of
    // the named Element, the damage becomes 0 instead." — ability-only element damage
    // nullification, distinct from Hein's combined immunity+nullification block.
    // =========================================================================================

    @Test
    void rubicanteNullifiesDamageFromNamedElementAbilitiesOnly() {
        CardData rubicante = mock(CardData.class);
        when(rubicante.name()).thenReturn("Rubicante");

        Consumer<GameContext> fn = ActionResolver.parse(
                "Name 1 Element. During this turn, if Rubicante is dealt damage by abilities of the named Element, "
                + "the damage becomes 0 instead.", rubicante);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        when(ctx.selectElement(anyString())).thenReturn("Fire");

        fn.accept(ctx);

        verify(ctx).nullifyNamedCardDamageByElementAbilityOnly("Rubicante", "Fire");
        verify(ctx, never()).shieldNamedCardCannotBeChosenByElement(any(), any());
    }

    @Test
    void rubicanteDoesNotFireWhenSourceNameDoesNotMatch() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Rubicante");

        Consumer<GameContext> fn = ActionResolver.parse(
                "Name 1 Element. During this turn, if Rubicante is dealt damage by abilities of the named Element, "
                + "the damage becomes 0 instead.", other);

        assertNull(fn);
    }

    // =========================================================================================
    // Necron: ETB "choose 1 Forward of cost 5 or less opponent controls. Remove it from the
    // game for as long as Necron is on the field." + action "《Ice》《Dull》: Choose 1 card
    // removed by Necron's ability. Put it into the Break Zone." — temporary exile that returns
    // when Necron leaves the field, unless first sent to the Break Zone.
    // =========================================================================================

    @Test
    void necronEtbRemovesChosenForwardWhileNecronOnField() {
        CardData necron = mock(CardData.class);
        when(necron.name()).thenReturn("Necron");

        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward of cost 5 or less opponent controls. "
                + "Remove it from the game for as long as Necron is on the field.", necron);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).removeTargetFromGameWhileNamedCardOnField(t, "Necron");
        verify(ctx, never()).removeTargetFromGame(any());
    }

    @Test
    void necronActionPutsRemovedCardIntoBreakZone() {
        CardData necron = mock(CardData.class);
        when(necron.name()).thenReturn("Necron");

        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 card removed by Necron's ability. Put it into the Break Zone.", necron);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).putCardRemovedBySourceIntoBreakZone(necron);
    }

    @Test
    void necronActionDoesNotFireForDifferentlyNamedSource() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Necron");

        assertNull(ActionResolver.parse(
                "Choose 1 card removed by Necron's ability. Put it into the Break Zone.", other));
    }

    // =========================================================================================
    // Auron: "During this turn, the next damage dealt to you becomes 0 and deal Auron 8000
    // damage instead. You can only use this ability once per turn." — player shield whose
    // consumption redirects the damage to Auron.
    // =========================================================================================

    @Test
    void auronPlayerShieldWithRedirectParses() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "During this turn, the next damage dealt to you becomes 0 and deal Auron 8000 damage "
                + "instead. You can only use this ability once per turn.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).shieldPlayerNextDamageRedirect("Auron", 8000);
        verify(ctx, never()).shieldPlayerNextDamage();
    }

    // =========================================================================================
    // Sephiroth (hand ability): "《Ice》《2》, remove Sephiroth in your hand from the game:
    // Choose 1 dull Forward. Break it. Until the end of your turn, you can cast Sephiroth
    // removed by this ability's cost. You can only use this ability if Sephiroth is in your
    // hand." — RFG-from-hand cost + break + RFP-castable-this-turn followup.
    // =========================================================================================

    private static final String SEPHIROTH_EFFECT_TEXT =
            "Choose 1 dull Forward. Break it. Until the end of your turn, you can cast Sephiroth "
            + "removed by this ability's cost. You can only use this ability if Sephiroth is in your hand.";

    @Test
    void sephirothAbilityCostParsesAsHandRfgWithHandRestriction() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(
                "《Ice》《2》, remove Sephiroth in your hand from the game: " + SEPHIROTH_EFFECT_TEXT);
        assertEquals(1, abilities.size());
        ActionAbility a = abilities.get(0);
        assertTrue(a.whileCardInHand(), "hand-only restriction should be set");
        assertEquals(1, a.removeFromGameCosts().size());
        RemoveFromGameCost rfg = a.removeFromGameCosts().get(0);
        assertEquals("HAND", rfg.zone());
        assertEquals("Sephiroth", rfg.cardName());
        assertEquals(1, rfg.count());
    }

    @Test
    void sephirothBreaksDullForwardAndRegistersRfgCostCardCastable() {
        Consumer<GameContext> fn = ActionResolver.parse(SEPHIROTH_EFFECT_TEXT, null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).breakTarget(t);
        verify(ctx).makeRfgCostCardCastableThisTurn("Sephiroth");
    }

    // =========================================================================================
    // Chaos: "Choose 1 Forward. Break it. You can only use this ability during your turn and if
    // Chaos is in the Break Zone." — combined your-turn-only + BZ-activation restriction.
    // =========================================================================================

    private static final String CHAOS_ABILITY_TEXT =
            "Choose 1 Forward. Break it. You can only use this ability during your turn "
            + "and if Chaos is in the Break Zone.";

    @Test
    void chaosCombinedRestrictionIsFullyRecognized() {
        // The combined restriction must be stripped as one sentence: the coverage description
        // should see a clean "Choose 1 Forward. Break it." with no "?" (unrecognized) layer.
        String desc = ActionResolver.fullDescription(CHAOS_ABILITY_TEXT, null);
        assertNotNull(desc);
        assertFalse(desc.contains("?"), "restriction fragment left a partially-recognized layer: " + desc);
    }

    @Test
    void chaosEffectBreaksChosenForwardAndKeepsRestrictions() {
        Consumer<GameContext> fn = ActionResolver.parse(CHAOS_ABILITY_TEXT, null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).breakTarget(t);
    }

    // =========================================================================================
    // Gau: "Dull active Gau: Choose 1 Monster. Until the end of the turn, it also becomes a
    // Forward with 8000 power." — bare-name dull cost + chosen-Monster temporary-Forward effect.
    // =========================================================================================

    @Test
    void gauAbilityCostParsesAsBareNameDull() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(
                "Dull active Gau: Choose 1 Monster. Until the end of the turn, "
                + "it also becomes a Forward with 8000 power.");
        assertEquals(1, abilities.size());
        ActionAbility a = abilities.get(0);
        assertEquals(1, a.dullForwardCosts().size());
        DullForwardCost dc = a.dullForwardCosts().get(0);
        assertEquals("Gau", dc.cardName());
        assertEquals("active", dc.condition());
        assertEquals("Choose 1 Monster. Until the end of the turn, it also becomes a Forward with 8000 power.",
                a.effectText().trim());
    }

    @Test
    void gauChosenMonsterBecomesForwardUntilEot() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Monster. Until the end of the turn, it also becomes a Forward with 8000 power.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).makeTargetTemporaryForward(t, 8000);
    }

    // =========================================================================================
    // Yuna Doublecast: "When you cast a Summon this turn, you may cast 1 Summon from your hand
    // with a cost inferior to that of the Summon you cast without paying its cost." — turn-long
    // rolling free-Summon field effect.
    // =========================================================================================

    @Test
    void doublecastActivatesRollingFreeSummonEffect() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "When you cast a Summon this turn, you may cast 1 Summon from your hand with a cost "
                + "inferior to that of the Summon you cast without paying its cost.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).activateDoublecastFreeSummons();
    }

    // =========================================================================================
    // Maat: "Maat gains "Maat cannot be broken by opposing Summons or abilities that don't deal
    // damage." until the end of the turn." — standalone quoted-gains form of the non-damage-only
    // cannot-be-broken shield.
    // =========================================================================================

    private static final String MAAT_SHIELD_TEXT =
            "Maat gains \"Maat cannot be broken by opposing Summons or abilities that don't deal "
            + "damage.\" until the end of the turn.";

    @Test
    void maatGainsNonDamageBreakShieldUntilEndOfTurn() {
        CardData maat = mock(CardData.class);
        when(maat.name()).thenReturn("Maat");

        Consumer<GameContext> fn = ActionResolver.parse(MAAT_SHIELD_TEXT, maat);
        assertNotNull(fn);

        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Zidane");

        GameContext ctx = mock(GameContext.class);
        when(ctx.isP1()).thenReturn(true);
        when(ctx.p1ForwardCount()).thenReturn(2);
        when(ctx.p1Forward(0)).thenReturn(other);
        when(ctx.p1Forward(1)).thenReturn(maat);

        fn.accept(ctx);

        verify(ctx).shieldCannotBeBrokenByNonDmg(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD));
        verify(ctx, never()).shieldSourceForward(any());
    }

    @Test
    void maatShieldDoesNotFireForDifferentlyNamedSource() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Maat");

        assertNull(ActionResolver.parse(MAAT_SHIELD_TEXT, other));
    }

    // =========================================================================================
    // "During this turn, if a Job Dancer or Card Name Dancer you control is dealt damage by a
    // Summon or an ability, the damage becomes 0 instead." — persistent turn-scoped, filtered
    // own-side Summon/ability damage nullification (also covers Dancers entering later).
    // =========================================================================================

    private static final String DANCER_SHIELD_TEXT =
            "During this turn, if a Job Dancer or Card Name Dancer you control is dealt damage "
            + "by a Summon or an ability, the damage becomes 0 instead.";

    @Test
    void registersPersistentFilterShieldingOnlyDancers() {
        Consumer<GameContext> fn = ActionResolver.parse(DANCER_SHIELD_TEXT, null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        // The captured filter reads the Job back through the context, not off the CardData, so
        // that the shield sees a Job granted or stripped after it was registered.
        stubPrintedJobAndElement(ctx);
        fn.accept(ctx);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Predicate<CardData>> captor =
                ArgumentCaptor.forClass((Class<Predicate<CardData>>) (Class<?>) Predicate.class);
        verify(ctx).shieldOwnForwardsAbilityDamageFilter(captor.capture());
        Predicate<CardData> filter = captor.getValue();

        CardData jobDancer = mock(CardData.class);
        when(jobDancer.hasJob("Dancer")).thenReturn(true);
        CardData namedDancer = mock(CardData.class);
        when(namedDancer.hasJob("Dancer")).thenReturn(false);
        when(namedDancer.name()).thenReturn("Dancer");
        CardData other = mock(CardData.class);
        when(other.hasJob("Dancer")).thenReturn(false);
        when(other.name()).thenReturn("Warrior of Light");

        assertTrue(filter.test(jobDancer), "Job Dancer should be shielded");
        assertTrue(filter.test(namedDancer), "Card Name Dancer should be shielded");
        assertFalse(filter.test(other), "Non-Dancer should not be shielded");
    }

    @Test
    void theShieldSeesAJobGrantedAfterItWasRegistered() {
        // The filter is turn-scoped and outlives this resolution — the card's own text says it
        // covers Dancers entering later — so the Job has to be read when damage lands rather than
        // when the shield was registered. Against the printed CardData this assertion is fixed at
        // registration time and the second half cannot move.
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeJobCategoryForward("Latecomer", "Mage", "I"));
        CardData onField = mw.p1ForwardCards.get(0);
        GameContext live = mw.buildGameContext(true);

        Consumer<GameContext> fn = ActionResolver.parse(DANCER_SHIELD_TEXT, null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        when(ctx.effectiveHasJob(any(), any())).thenAnswer(inv ->
                live.effectiveHasJob(inv.getArgument(0), inv.getArgument(1)));
        fn.accept(ctx);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Predicate<CardData>> captor =
                ArgumentCaptor.forClass((Class<Predicate<CardData>>) (Class<?>) Predicate.class);
        verify(ctx).shieldOwnForwardsAbilityDamageFilter(captor.capture());
        Predicate<CardData> filter = captor.getValue();

        assertFalse(filter.test(onField), "a Mage named Latecomer is neither prong");
        mw.permanentExtraJobMap.put(onField, "Dancer");
        assertTrue(filter.test(onField), "and is covered once the Job is granted");
    }

    // =========================================================================================
    // "Choose 1 Summon in your Break Zone. Remove it from the game. During this game, you can
    // cast it at any time you could normally cast it." — the plain-phrasing variant (no "as
    // though you owned it") of the Shantotto-style BZ-Summon-castable-forever pattern.
    // =========================================================================================

    @Test
    void chooseSummonInOwnBzRemoveFromGameCastableDuringGameParses() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Summon in your Break Zone. Remove it from the game. "
                + "During this game, you can cast it at any time you could normally cast it.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).chooseSummonsFromBzMakeCastable(1, false, false, false, false);
    }

    // =========================================================================================
    // Cloud / Strago / Vivi / Zell / Bahamut / Eden / Barret: the "Divide N damage [equally]
    // among ..." action-ability pattern, exercised against real card texts pulled from
    // shufflingway.db. These assert on the actual damage amounts/targets dealt via a mocked
    // GameContext, not just that the text parses.
    // =========================================================================================

    private static GameContext divideMockContext(boolean isP1) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.isP1()).thenReturn(isP1);
        // Mockito's default answer returns an empty List (not null) for collection-typed methods;
        // selectTargets() treats a non-null return from consumePreloadedTargets() as "already
        // chosen" and skips selectCharacters() entirely, so this must be explicitly null here.
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        return ctx;
    }

    private static void divideStubSelectCharacters(GameContext ctx, List<ForwardTarget> result) {
        when(ctx.selectCharacters(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(result);
    }

    private static Consumer<GameContext> divideParse(String effectText) {
        Consumer<GameContext> fn = ActionResolver.parse(effectText, null);
        assertNotNull(fn, "Expected \"" + effectText + "\" to parse");
        return fn;
    }

    // --- Cloud: "Choose up to 2 Forwards. Divide 10000 damage among them equally." ---

    @Test
    void cloudSplitsEquallyAcrossTwoTargets() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget t1 = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0, t1));

        divideParse("Choose up to 2 Forwards. Divide 10000 damage among them equally.").accept(ctx);

        verify(ctx).damageTarget(t0, 5000);
        verify(ctx).damageTarget(t1, 5000);
        verify(ctx, never()).divideDamageAmount(anyInt(), any(), any());
    }

    @Test
    void cloudDealsFullAmountToSingleTarget() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));

        divideParse("Choose up to 2 Forwards. Divide 10000 damage among them equally.").accept(ctx);

        verify(ctx).damageTarget(t0, 10000);
    }

    // --- Strago: "Divide 12000 damage equally among all the Forwards opponent controls
    //             (round up to the nearest 1000)." — no Choose clause, blanket target. ---

    @Test
    void stragoRoundsUpPerTargetWhenNotEvenlyDivisible() {
        GameContext ctx = divideMockContext(true);
        when(ctx.p2ForwardCount()).thenReturn(5);
        when(ctx.p1ForwardCount()).thenReturn(0);

        divideParse("Divide 12000 damage equally among all the Forwards opponent controls (round up to the nearest 1000).")
                .accept(ctx);

        // 12000 / 5 = 2400 -> rounds up to 3000 per target; total dealt (15000) exceeds the stated 12000.
        for (int i = 0; i < 5; i++) {
            verify(ctx).damageTarget(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD), 3000);
        }
    }

    // --- Vivi: "...Divide 7000 damage among them as you like. If you control a Category IX
    //           Forward other than Vivi, divide 10000 damage among them instead..." ---

    @Test
    void viviDealsBoostedDamageWhenOtherCategoryForwardPresent() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));
        when(ctx.controlConditionMetExcluding(any(), eq("Vivi"))).thenReturn(true);

        divideParse("Choose any number of Forwards opponent controls. Divide 7000 damage among them as you like. "
                + "If you control a Category IX Forward other than Vivi, divide 10000 damage among them instead. "
                + "(Units must be 1000.)").accept(ctx);

        verify(ctx).controlConditionMetExcluding(any(), eq("Vivi"));
        verify(ctx).damageTarget(t0, 10000);
    }

    @Test
    void viviDealsBaseDamageWhenNoOtherCategoryForwardPresent() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));
        when(ctx.controlConditionMetExcluding(any(), eq("Vivi"))).thenReturn(false);

        divideParse("Choose any number of Forwards opponent controls. Divide 7000 damage among them as you like. "
                + "If you control a Category IX Forward other than Vivi, divide 10000 damage among them instead. "
                + "(Units must be 1000.)").accept(ctx);

        verify(ctx).damageTarget(t0, 7000);
    }

    // --- Zell: "...Divide 5000 damage among them as you like. If you control 4 or more
    //           Category VIII Characters, divide 9000 damage among them as you like instead..." ---

    @Test
    void zellDealsBoostedDamageWhenCountThresholdMet() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));
        when(ctx.controlConditionMet(any())).thenReturn(true);

        divideParse("Choose any number of Forwards. Divide 5000 damage among them as you like. "
                + "If you control 4 or more Category VIII Characters, divide 9000 damage among them as you like instead. "
                + "(Units must be 1000.)").accept(ctx);

        // No "other than" clause in Zell's condition — must use the non-excluding check.
        verify(ctx).controlConditionMet(any());
        verify(ctx, never()).controlConditionMetExcluding(any(), any());
        verify(ctx).damageTarget(t0, 9000);
    }

    @Test
    void zellDealsBaseDamageWhenCountThresholdNotMet() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));
        when(ctx.controlConditionMet(any())).thenReturn(false);

        divideParse("Choose any number of Forwards. Divide 5000 damage among them as you like. "
                + "If you control 4 or more Category VIII Characters, divide 9000 damage among them as you like instead. "
                + "(Units must be 1000.)").accept(ctx);

        verify(ctx).damageTarget(t0, 5000);
    }

    // --- Bahamut: "...Divide 10000 damage among them as you like. If you have received 5 points
    //              of damage or more, divide 15000 damage among those instead..." ---

    @Test
    void bahamutDealsBoostedDamageWhenSelfDamageThresholdMet() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));
        when(ctx.selfDamageCount()).thenReturn(5);

        divideParse("Choose up to 2 Forwards. Divide 10000 damage among them as you like. "
                + "If you have received 5 points of damage or more, divide 15000 damage among those instead. "
                + "(Units must be 1000.)").accept(ctx);

        verify(ctx).damageTarget(t0, 15000);
    }

    @Test
    void bahamutDealsBaseDamageWhenSelfDamageThresholdNotMet() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));
        when(ctx.selfDamageCount()).thenReturn(2);

        divideParse("Choose up to 2 Forwards. Divide 10000 damage among them as you like. "
                + "If you have received 5 points of damage or more, divide 15000 damage among those instead. "
                + "(Units must be 1000.)").accept(ctx);

        verify(ctx).damageTarget(t0, 10000);
    }

    // --- Eden: "...Divide 30000 damage among them as you like. (Units must be 1000.)
    //           This damage cannot be reduced." ---

    @Test
    void edenUsesUnreducedDamageWhenCannotBeReduced() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0));

        divideParse("Choose up to 2 Forwards. Divide 30000 damage among them as you like. (Units must be 1000.) "
                + "This damage cannot be reduced.").accept(ctx);

        verify(ctx).damageTargetUnreduced(t0, 30000);
        verify(ctx, never()).damageTarget(any(), anyInt());
    }

    // --- Barret: "Choose up to 2 Forwards. Divide 10000 damage among them as you like.
    //             (Units must be 1000.)" — baseline multi-target "as you like" dialog path. ---

    @Test
    void barretInvokesAllocationDialogForMultipleTargets() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget t1 = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0, t1));
        CardData c0 = mock(CardData.class);
        CardData c1 = mock(CardData.class);
        when(ctx.p2Forward(0)).thenReturn(c0);
        when(ctx.p2Forward(1)).thenReturn(c1);
        when(ctx.divideDamageAmount(eq(10000), any(), eq(List.of(c0, c1))))
                .thenReturn(List.of(4000, 6000));

        divideParse("Choose up to 2 Forwards. Divide 10000 damage among them as you like. (Units must be 1000.)")
                .accept(ctx);

        verify(ctx).damageTarget(t0, 4000);
        verify(ctx).damageTarget(t1, 6000);
    }

    @Test
    void barretSkipsZeroAllocationTargets() {
        GameContext ctx = divideMockContext(true);
        ForwardTarget t0 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget t1 = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        divideStubSelectCharacters(ctx, List.of(t0, t1));
        when(ctx.p2Forward(anyInt())).thenReturn(mock(CardData.class));
        when(ctx.divideDamageAmount(eq(10000), any(), any()))
                .thenReturn(List.of(10000, 0));

        divideParse("Choose up to 2 Forwards. Divide 10000 damage among them as you like. (Units must be 1000.)")
                .accept(ctx);

        verify(ctx).damageTarget(t0, 10000);
        verify(ctx, never()).damageTarget(eq(t1), anyInt());
    }

    // =========================================================================================
    // Leon: "When Leon enters the field, your opponent gains control of Leon." / "When a
    // Category II Character enters your opponent's field, your opponent gains control of Leon."
    // — permanent control transfer of the source card itself to its own controller's opponent.
    // =========================================================================================

    private static final String LEON_TEXT =
            "When Leon enters the field, your opponent gains control of Leon.[[br]]   "
            + "When a Category II Character enters your opponent's field, your opponent gains control of Leon.";

    @Test
    void leonAutoAbilitiesParseWithExpectedTriggersAndSubjects() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(LEON_TEXT);
        assertEquals(2, autos.size());

        assertEquals("enters the field", autos.get(0).trigger());
        assertEquals("Leon", autos.get(0).triggerCard());
        assertTrue(autos.get(0).effectText().equalsIgnoreCase("your opponent gains control of Leon."));

        assertEquals("enters opponent's field", autos.get(1).trigger());
        assertEquals("a Category II Character", autos.get(1).triggerCard());
        assertTrue(autos.get(1).effectText().equalsIgnoreCase("your opponent gains control of Leon."));
    }

    @Test
    void opponentGainsControlOfSourceParsesAndDelegatesToGameContext() {
        CardData leon = mock(CardData.class);
        when(leon.name()).thenReturn("Leon");

        Consumer<GameContext> fn = ActionResolver.parse("Your opponent gains control of Leon.", leon);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).giveSourceControlToOpponent(leon);
    }

    @Test
    void opponentGainsControlDoesNotFireWhenSourceNameDoesNotMatch() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Leon");

        Consumer<GameContext> fn = ActionResolver.parse("Your opponent gains control of Leon.", other);

        assertNull(fn);
    }

    @Test
    void giveForwardControlToOpponentMovesFromP1ToP2PreservingDamageAndState() {
        MainWindow mw = new MainWindow();
        CardData leon = makeForward("Leon", "Fire", 3, 5000);
        mw.placeCardInForwardZone(leon); // P1 idx 0
        mw.p1ForwardStates.set(0, CardState.DULL);
        mw.p1ForwardDamage.set(0, 2000);

        mw.giveForwardControlToOpponent(leon);

        assertFalse(mw.p1ForwardCards.contains(leon), "Leon should have left P1's field");
        assertEquals(1, mw.p2ForwardCards.size());
        assertSame(leon, mw.p2ForwardCards.get(0));
        assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "state should carry over");
        assertEquals(2000, (int) mw.p2ForwardDamage.get(0), "damage should carry over");
    }

    @Test
    void giveForwardControlToOpponentMovesFromP2ToP1() {
        MainWindow mw = new MainWindow();
        CardData leon = makeForward("Leon", "Fire", 3, 5000);
        mw.placeP2CardInForwardZone(leon); // P2 idx 0

        mw.giveForwardControlToOpponent(leon);

        assertFalse(mw.p2ForwardCards.contains(leon), "Leon should have left P2's field");
        assertEquals(1, mw.p1ForwardCards.size());
        assertSame(leon, mw.p1ForwardCards.get(0));
    }

    @Test
    void giveForwardControlToOpponentAppliesUniquenessRuleAgainstExistingCopy() {
        // The opponent already controls their own Leon; once control crosses over, the two
        // same-named copies conflict under the uniqueness rule and both go to the Break Zone.
        MainWindow mw = new MainWindow();
        CardData incomingLeon  = makeForward("Leon", "Fire", 3, 5000);
        CardData existingLeon  = makeForward("Leon", "Fire", 3, 5000);
        mw.gameState.getIdentity().put(incomingLeon, true);   // owned by P1
        mw.gameState.getIdentity().put(existingLeon, false);  // owned by P2
        mw.placeCardInForwardZone(incomingLeon);    // P1 idx 0
        mw.placeP2CardInForwardZone(existingLeon);  // P2 idx 0

        mw.giveForwardControlToOpponent(incomingLeon);

        assertFalse(mw.p1ForwardCards.contains(incomingLeon));
        assertFalse(mw.p2ForwardCards.contains(existingLeon));
        assertTrue(mw.gameState.getP1BreakZone().contains(incomingLeon));
        assertTrue(mw.gameState.getP2BreakZone().contains(existingLeon));
    }

    @Test
    void aPrimedForwardChangesSidesWithItsTopCard() {
        // Joshua primed into Phoenix is one Forward: the opponent taking Phoenix controls a primed
        // Phoenix, not a bare Joshua with the top card lost.
        MainWindow mw = new MainWindow();
        CardData joshua  = makeForward("Joshua", "Fire", 3, 7000);
        CardData phoenix = makeForward("Phoenix", "Fire", 5, 9000);
        placeP1Forward(mw, joshua);
        mw.gameState.getIdentity().put(phoenix, true);   // came out of P1's deck
        mw.stackPrimed(true, 0, phoenix);

        mw.giveControlToOpponent(phoenix);   // named by its top card

        assertTrue(mw.p1ForwardCards.isEmpty());
        int i = mw.p2ForwardCards.indexOf(phoenix);
        assertTrue(i >= 0, "the slot crossed over");
        assertTrue(mw.isPrimedForward(false, i), "still primed into Phoenix");
        assertSame(joshua, Priming.beneath(phoenix));
        assertEquals(9000, mw.effectiveP2ForwardPower(i), "it acts as Phoenix on the new side");
    }

    @Test
    void aPrimedForwardMeetsAnotherCopyOfItsTopCardUnderTheUniquenessRule() {
        // The uniqueness rule reads the card acting in the slot: a primed Phoenix crossing over to
        // a player who already controls a Phoenix sends both to the Break Zone.
        MainWindow mw = new MainWindow();
        CardData joshua  = makeForward("Joshua", "Fire", 3, 7000);
        CardData phoenix = makeForward("Phoenix", "Fire", 5, 9000);
        placeP1Forward(mw, joshua);
        mw.gameState.getIdentity().put(phoenix, true);   // came out of P1's deck
        mw.stackPrimed(true, 0, phoenix);
        CardData theirPhoenix = makeForward("Phoenix", "Fire", 5, 9000);
        placeP2Forward(mw, theirPhoenix);

        mw.giveControlToOpponent(joshua);

        assertTrue(mw.p1ForwardCards.isEmpty());
        assertFalse(mw.p2ForwardCards.contains(theirPhoenix));
        assertFalse(mw.p2ForwardCards.contains(joshua));
    }

    // =========================================================================================
    // "Choose N" with fewer than N to choose from is no legal choice — on the field as in the
    // Break Zone (rules 11.3.3 / 11.6.5 / 11.8.9, read as Yuffie 28-054L's and Shantotto 23-067R's
    // FAQs read them; decided with the user 2026-11-24). "Up to N" takes what there is.
    // =========================================================================================

    private static final String CHOOSE_TWO_DAMAGE =
            "Choose 2 Forwards opponent controls. Deal them 5000 damage.";

    @Test
    void aChooseTwoWithOneForwardThereChoosesNothing() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Only", "Fire", 3, 9000));

        ActionResolver.parse(CHOOSE_TWO_DAMAGE, makeForward("Caster", "Ice", 3, 7000))
                .accept(mw.buildGameContext(false));

        assertEquals(0, mw.p1ForwardDamage.get(0), "one Forward is not two — nothing is dealt");
    }

    @Test
    void aChooseTwoWithTwoForwardsThereDealsBoth() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("First", "Fire", 3, 9000));
        placeP1Forward(mw, makeForward("Second", "Fire", 3, 9000));

        ActionResolver.parse(CHOOSE_TWO_DAMAGE, makeForward("Caster", "Ice", 3, 7000))
                .accept(mw.buildGameContext(false));

        assertEquals(5000, mw.p1ForwardDamage.get(0));
        assertEquals(5000, mw.p1ForwardDamage.get(1));
    }

    @Test
    void anUpToTwoWithOneForwardThereStillTakesIt() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Only", "Fire", 3, 9000));

        ActionResolver.parse("Choose up to 2 Forwards opponent controls. Deal them 5000 damage.",
                makeForward("Caster", "Ice", 3, 7000)).accept(mw.buildGameContext(false));

        assertEquals(5000, mw.p1ForwardDamage.get(0));
    }

    @Test
    void aChooseTwoSummonCannotBeCastWithOneForwardThere() {
        MainWindow mw = new MainWindow();
        CardData bolt = makeSummon("Twin Bolt", "Lightning", 3, CHOOSE_TWO_DAMAGE);
        mw.gameState.getIdentity().put(bolt, false);
        placeP1Forward(mw, makeForward("Only", "Fire", 3, 9000));
        assertFalse(mw.summonHasCastTarget(bolt, false), "rule 11.3.3: no legal choice, so it cannot be cast");

        placeP1Forward(mw, makeForward("Second", "Fire", 3, 9000));
        assertTrue(mw.summonHasCastTarget(bolt, false));
    }

    // =========================================================================================
    // Sahagin Chief: "When a Water Character other than Sahagin Chief enters your field, place 1
    // Monster Counter on Sahagin Chief." — "other than Sahagin Chief" excludes only the source
    // instance (a card naming itself means that specific card), so another copy of Sahagin Chief
    // entering the field must still place a counter on the existing one.
    // =========================================================================================

    private static final String SAHAGIN_CHIEF_TEXT =
            "When a Water Character other than Sahagin Chief enters your field, place 1 Monster Counter on Sahagin Chief.[[br]]   "
            + "Put Sahagin Chief into the Break Zone: Choose 1 Forward you control. Return it to its owner's hand.[[br]]   "
            + "Put Sahagin Chief into the Break Zone: Choose up to 2 Forwards. Return them to their owners' hands. "
            + "You can only use this ability if 3 or more Monster Counters are placed on Sahagin Chief.";

    private static CardData makeSahaginChief() {
        // multicard = true: Sahagin Chief is exempt from the same-name uniqueness rule, so two
        // copies can share the field.
        return new CardData(null, "Sahagin Chief", "Water", 2, 5000, "Monster", false, 0, false, true,
                Set.of(), 0, List.of(), null, List.of(),
                CardData.parseActionAbilities(SAHAGIN_CHIEF_TEXT), CardData.parseAutoAbilities(SAHAGIN_CHIEF_TEXT),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, SAHAGIN_CHIEF_TEXT);
    }

    @Test
    void sahaginChiefCountersFromAnotherCopyButNotItself() {
        MainWindow mw = new MainWindow();
        CardData chiefA = makeSahaginChief();
        CardData chiefB = makeSahaginChief();
        mw.gameState.getIdentity().put(chiefA, true);
        mw.gameState.getIdentity().put(chiefB, true);

        // Placing chiefA fires its own enters-field trigger; its watcher sees chiefA entering and
        // must self-exclude ("other than Sahagin Chief" = this instance), so no counter yet.
        mw.placeCardInMonsterZone(chiefA);
        assertEquals(0, mw.gameState.getCounters(chiefA, "Monster"),
                "Sahagin Chief entering must not counter itself");

        // chiefB enters: chiefA's watcher fires (a different Sahagin Chief instance, still a Water
        // Character "other than" the source), while chiefB self-excludes. Both stay on the field
        // because the multicard is exempt from the same-name uniqueness rule.
        mw.placeCardInMonsterZone(chiefB);
        assertEquals(2, mw.p1MonsterCards.size(), "multicard Sahagin Chiefs both remain on the field");
        assertEquals(1, mw.gameState.getCounters(chiefA, "Monster"),
                "A different Sahagin Chief entering should counter the existing one");
        assertEquals(0, mw.gameState.getCounters(chiefB, "Monster"),
                "The entering Sahagin Chief must not counter itself");
    }

    // Sahagin Chief's "Choose up to 2 Forwards. Return them to their owners' hands." — regression
    // for two return-to-hand bugs:
    //  1) Returning two Forwards controlled by the SAME player must return both. Each return
    //     compacts that player's Forward list, so processing them in selection (ascending) order
    //     left the second target's index stale and only one card came back.
    //  2) A Monster (or Backup) that has become a Forward this turn is a legal target and must be
    //     returned from its actual zone, not silently skipped because its zone isn't FORWARD.
    private static Consumer<GameContext> sahaginReturnEffect() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose up to 2 Forwards. Return them to their owners' hands.", null);
        assertNotNull(fn, "Sahagin Chief return-to-hand effect should parse");
        return fn;
    }

    @Test
    void sahaginChiefReturnsBothForwardsControlledBySamePlayer() {
        MainWindow mw = new MainWindow();
        CardData a = makeForward("Opp A", "Water", 2, 5000);
        CardData b = makeForward("Opp B", "Water", 3, 6000);
        mw.gameState.getIdentity().put(a, false);   // owned by P2
        mw.gameState.getIdentity().put(b, false);
        mw.placeP2CardInForwardZone(a);             // P2 idx 0
        mw.placeP2CardInForwardZone(b);             // P2 idx 1

        GameContext ctx = mw.buildGameContext(true); // P1 activates the ability
        ctx.preloadTargets(List.of(
                new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
                new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));

        sahaginReturnEffect().accept(ctx);

        assertTrue(mw.p2ForwardCards.isEmpty(), "both opponent Forwards should leave the field");
        assertTrue(mw.gameState.getP2Hand().contains(a), "Opp A should be back in P2's hand");
        assertTrue(mw.gameState.getP2Hand().contains(b), "Opp B should be back in P2's hand");
    }

    @Test
    void sahaginChiefReturnsMonsterActingAsForward() {
        MainWindow mw = new MainWindow();
        CardData monster = new CardData(null, "Water Beast", "Water", 2, 5000, "Monster",
                false, 0, false, false, Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
        mw.gameState.getIdentity().put(monster, true);  // owned by P1
        mw.placeCardInMonsterZone(monster);             // P1 monster idx 0
        // The monster becomes a Forward until end of turn — now a legal "Forward" target.
        mw.p1MonsterTempForwardPower.put(monster, 5000);
        assertTrue(mw.isP1MonsterTemporarilyForward(0), "monster should count as a Forward");

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER)));

        sahaginReturnEffect().accept(ctx);

        assertTrue(mw.p1MonsterCards.isEmpty(), "the monster-as-Forward should leave the field");
        assertTrue(mw.gameState.getP1Hand().contains(monster), "the monster should be back in P1's hand");
    }

    // =========================================================================================
    // Moogle (XIV): "At the end of each of your turns, reveal the top 3 cards of your deck. Play
    // up to 1 Card Name Moogle (XIV) or Job Moogle of cost 3 or less among them onto the field
    // and return the other cards to the bottom of your deck in any order." — the combined
    // Card-Name-or-Job filter with a cost ceiling on a "reveal top N, play up to M" effect.
    // =========================================================================================

    private static final String MOOGLE_XIV_TEXT =
            "At the end of each of your turns, reveal the top 3 cards of your deck. Play up to 1 "
            + "Card Name Moogle (XIV) or Job Moogle of cost 3 or less among them onto the field "
            + "and return the other cards to the bottom of your deck in any order.";

    @Test
    void moogleXivAutoAbilityParsesAsEndOfTurnGlobalTrigger() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(MOOGLE_XIV_TEXT);
        assertEquals(1, autos.size());
        AutoAbility fa = autos.get(0);
        assertEquals("end of your turn", fa.trigger());
        assertEquals("", fa.triggerCard());
        assertTrue(fa.effectText().toLowerCase().startsWith("reveal the top 3 cards of your deck"));
    }

    @Test
    void moogleXivRevealPlayNamedOrJobMaxCostParsesAndResolves() {
        String effectText = CardData.parseAutoAbilities(MOOGLE_XIV_TEXT).get(0).effectText();

        Consumer<GameContext> fn = ActionResolver.parse(effectText, null);
        assertNotNull(fn, "Expected \"" + effectText + "\" to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).revealTopNPlayUpToNamedOrJobWithMaxCostOntoFieldRestBottom(3, 1, "Moogle (XIV)", "Moogle", 3);
    }

    // =========================================================================================
    // Wakka: "EX BURST When Wakka enters the field, reveal the top 3 cards of your deck. Add 1
    // Water or Category X card among them to your hand and return the other cards to the bottom
    // of your deck in any order." — the element-OR-category disjunction on the hand-add filter,
    // fired via the "enters the field" auto ability (despite also carrying the EX Burst marker).
    // =========================================================================================

    private static final String WAKKA_TEXT =
            "[[ex]]EX BURST[[/]] When Wakka enters the field, reveal the top 3 cards of your deck. "
            + "Add 1 Water or Category X card among them to your hand and return the other cards to "
            + "the bottom of your deck in any order.";

    @Test
    void wakkaAutoAbilityParsesAsEntersFieldTrigger() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(WAKKA_TEXT);
        assertEquals(1, autos.size());
        AutoAbility fa = autos.get(0);
        assertTrue(fa.trigger().contains("enter"), "Expected an 'enters the field' trigger, got: " + fa.trigger());
        assertEquals("Wakka", fa.triggerCard());
        assertTrue(fa.effectText().toLowerCase().startsWith("reveal the top 3 cards of your deck"),
                "Unexpected effect text: " + fa.effectText());
    }

    @Test
    void wakkaRevealAddWaterOrCategoryXParsesAndResolves() {
        String effectText = CardData.parseAutoAbilities(WAKKA_TEXT).get(0).effectText();

        Consumer<GameContext> fn = ActionResolver.parse(effectText, null);
        assertNotNull(fn, "Expected \"" + effectText + "\" to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        // element "Water" is a disjunct (orElementFilter, last arg), NOT the AND-gate elementFilter.
        verify(ctx).revealTopAddUpToMatchingRestBottom(3, 1, null, "X", null, null, -1, null, "Water", true);
    }

    private static CardData makeWakka() {
        return new CardData(null, "Wakka", "Water", 4, 7000, "Forward", false, 0, true, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, WAKKA_TEXT);
    }

    @Test
    void wakkaExBurstStripsWhenClauseAndResolvesReveal() {
        CardData wakka = makeWakka();
        // When revealed as EX Burst damage the "When Wakka enters the field," trigger clause is
        // dropped and the bare reveal action runs.
        String ex = wakka.exBurstEffect();
        assertTrue(ex.toLowerCase().startsWith("reveal the top 3 cards of your deck"),
                "EX Burst effect should drop the 'When … enters the field,' clause: " + ex);

        Consumer<GameContext> fn = ActionResolver.parse(ex, wakka);
        assertNotNull(fn, "Expected EX Burst text to parse: " + ex);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).revealTopAddUpToMatchingRestBottom(3, 1, null, "X", null, null, -1, null, "Water", true);
    }

    // =========================================================================================
    // Jet Bahamut: "When Jet Bahamut enters the field, choose 1 Forward. Deal it 5000 damage. If
    // it is put from the field into the Break Zone this turn, remove it from the game instead."
    // — the secondary clause must mark the chosen target so that ANY later break-to-BZ this turn
    // (battle, another ability, etc.) redirects it to RFG instead.
    // =========================================================================================

    private static final String JET_BAHAMUT_EFFECT_TEXT =
            "choose 1 Forward. Deal it 5000 damage. If it is put from the field into the Break "
            + "Zone this turn, remove it from the game instead.";

    @Test
    void jetBahamutDealsDamageAndMarksTargetForRfgInstead() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of(t));
        when(ctx.lastChosenTargets()).thenReturn(List.of(t));
        // The rider is armed ahead of the selection and consumed by it.
        when(ctx.consumeRfgInsteadOfBzMark()).thenReturn(true, false);

        Consumer<GameContext> fn = ActionResolver.parse(JET_BAHAMUT_EFFECT_TEXT, null);
        assertNotNull(fn, "Expected Jet Bahamut's effect text to parse");
        fn.accept(ctx);

        // Marked before the damage: a lethal hit breaks the Forward inside the damage call.
        InOrder order = inOrder(ctx);
        order.verify(ctx).markTargetRfgInsteadOfBzThisTurn(t);
        order.verify(ctx).damageTarget(t, 5000);
    }

    @Test
    void rfgInsteadOfBzMarkerRedirectsFieldBreakToRemovedFromGame() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 5000);
        mw.gameState.getIdentity().put(victim, true); // owned by P1
        mw.placeCardInForwardZone(victim); // P1 idx 0

        mw.buildGameContext(true).markTargetRfgInsteadOfBzThisTurn(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
        mw.breakP1Forward(0);

        assertFalse(mw.gameState.getP1BreakZone().contains(victim), "should not land in the Break Zone");
        assertTrue(mw.gameState.getP1PermanentRfp().contains(victim), "should be removed from the game instead");
    }

    @Test
    void rfgInsteadOfBzMarkerDoesNotAffectUnmarkedForwards() {
        // Regression guard: an ordinary break (no marker set) must still go to the Break Zone.
        MainWindow mw = new MainWindow();
        CardData bystander = makeForward("Bystander", "Fire", 3, 5000);
        mw.gameState.getIdentity().put(bystander, true); // owned by P1
        mw.placeCardInForwardZone(bystander); // P1 idx 0

        mw.breakP1Forward(0);

        assertTrue(mw.gameState.getP1BreakZone().contains(bystander));
        assertFalse(mw.gameState.getP1PermanentRfp().contains(bystander));
    }

    // =========================================================================================
    // Vayne: "When Vayne enters the field or at the beginning of your Main Phase 1 during each
    // of your turns, choose 1 card removed from the game with a Warp Counter on it. You may
    // remove 1 Warp Counter from it.[[br]]   When a Warp Counter is removed from any player's
    // card, draw 1 card. This effect will trigger only once per turn." — the compound
    // ETF-or-phase trigger, plus the optional-removal Warp Counter effect.
    // =========================================================================================

    private static final String VAYNE_TEXT =
            "When Vayne enters the field or at the beginning of your Main Phase 1 during each of "
            + "your turns, choose 1 card removed from the game with a Warp Counter on it. You may "
            + "remove 1 Warp Counter from it.[[br]]   When a Warp Counter is removed from any "
            + "player's card, draw 1 card. This effect will trigger only once per turn.";

    private static final String VAYNE_CHOOSE_EFFECT_TEXT =
            "choose 1 card removed from the game with a Warp Counter on it. You may remove 1 Warp Counter from it.";

    @Test
    void vayneAutoAbilitiesParseAsThreeCleanEntries() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(VAYNE_TEXT);
        assertEquals(3, autos.size(), "expected ETF + phase + warp-counter-removed entries");

        AutoAbility etf = autos.stream().filter(a -> a.trigger().equals("enters the field")).findFirst().orElse(null);
        assertNotNull(etf);
        assertEquals("Vayne", etf.triggerCard());
        assertEquals(VAYNE_CHOOSE_EFFECT_TEXT, etf.effectText());

        AutoAbility phase = autos.stream().filter(a -> a.trigger().equals("beginning of main phase 1")).findFirst().orElse(null);
        assertNotNull(phase);
        assertEquals("", phase.triggerCard());
        assertEquals(VAYNE_CHOOSE_EFFECT_TEXT, phase.effectText());

        AutoAbility warp = autos.stream().filter(a -> a.trigger().equals("warp counter removed")).findFirst().orElse(null);
        assertNotNull(warp);
        assertEquals("draw 1 card", warp.effectText());
        assertTrue(warp.oncePerTurn(), "the once-per-turn restriction must not leak into the ETF/phase abilities");
        assertFalse(etf.oncePerTurn());
        assertFalse(phase.oncePerTurn());
    }

    @Test
    void vayneChooseEffectTextParsesAndDelegates() {
        Consumer<GameContext> fn = ActionResolver.parse(VAYNE_CHOOSE_EFFECT_TEXT, null);
        assertNotNull(fn, "Expected Vayne's choose/may-remove effect text to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).chooseAndMayRemoveWarpCounter();
    }

    @Test
    void chooseAndMayRemoveWarpCounterIsNoOpWhenWarpZoneEmpty() {
        MainWindow mw = new MainWindow();
        mw.buildGameContext(true).chooseAndMayRemoveWarpCounter();
        // No exception, no crash — nothing to assert on an empty zone beyond it staying empty.
        assertTrue(mw.gameState.getP1WarpZone().isEmpty());
    }

    @Test
    void chooseAndMayRemoveWarpCounterAiDeclinesForItsOpponentsCard() {
        MainWindow mw = new MainWindow();
        CardData warped = makeForward("Warped One", "Fire", 3, 5000);
        mw.gameState.addToP1WarpZone(warped, 2);

        mw.buildGameContext(false).chooseAndMayRemoveWarpCounter();

        List<GameState.WarpEntry> zone = mw.gameState.getP1WarpZone();
        assertEquals(1, zone.size());
        assertEquals(2, zone.get(0).counters, "AI must decline, leaving the counter count unchanged");
    }

    // =========================================================================================
    // Cid (II): "When Cid (II) enters the field, you may search for 1 card with Warp and add it
    // to your hand." — the generic "search deck" pattern had no way to restrict results to cards
    // with the Warp trait, so this always failed to parse.
    // =========================================================================================

    private static final String CID_II_TEXT =
            "When Cid (II) enters the field, you may search for 1 card with Warp and add it to "
            + "your hand.[[br]]   《Dull》, put Cid (II) into the Break Zone: Choose 1 card removed "
            + "from the game. Remove 1 Warp Counter from it. You can only use this ability during your turn.";

    @Test
    void cidIiEnterTheFieldAutoAbilityParsesAsOptionalSearchWithWarp() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(CID_II_TEXT);
        assertEquals(1, autos.size(), "the 《Dull》 action ability must not be picked up as an auto-ability");
        AutoAbility fa = autos.get(0);
        assertEquals("enters the field", fa.trigger());
        assertEquals("Cid (II)", fa.triggerCard());
        assertTrue(fa.youMay());
        assertEquals("search for 1 card with Warp and add it to your hand.", fa.effectText());
    }

    @Test
    void searchForCardWithWarpParsesAndRequiresWarpTrait() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "search for 1 card with Warp and add it to your hand.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
                anyInt(), any(), any(), any(), any(), any(), any(), any(),
                eq("hand"), eq(1), eq(false), eq(CardData.Trait.WARP));
    }

    @Test
    void searchDeckForCardWithWarpFindsOnlyTheWarpCard() {
        // AI (P2) path avoids the modal card-picker dialog used for a single P1 match.
        MainWindow mw = new MainWindow();
        CardData plain  = makeForwardWithWarp("Plain One", "Fire", 3, 5000, 0);
        CardData warped = makeForwardWithWarp("Warp One", "Fire", 3, 5000, 2);
        mw.gameState.getP2MainDeck().add(plain);
        mw.gameState.getP2MainDeck().add(warped);

        mw.searchDeckForCard(false, true, true, true, true,
                -1, null, null, null, null, null, null, null,
                "hand", 1, false, CardData.Trait.WARP);

        assertTrue(mw.gameState.getP2Hand().contains(warped), "the Warp card should have been found");
        assertFalse(mw.gameState.getP2Hand().contains(plain), "the non-Warp card must not match");
    }

    // =========================================================================================
    // Job-scoped "put from the field into the Break Zone this turn" restriction: "Choose 1
    // Forward opponent controls. Break it. You can only use this ability if a Job AVALANCHE
    // Operative you controlled has been put from the field into the Break Zone this turn."
    // =========================================================================================

    private static final String JOB_BROKEN_ABILITY_TEXT =
            "《Dull》: Choose 1 Forward opponent controls. Break it. You can only use this "
            + "ability if a Job AVALANCHE Operative you controlled has been put from the field into "
            + "the Break Zone this turn.";

    @Test
    void jobBrokenThisTurnRestrictionParsesJobNameAndStripsFromEffectText() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(JOB_BROKEN_ABILITY_TEXT);
        assertEquals(1, abilities.size());
        ActionAbility ability = abilities.get(0);

        assertEquals("avalanche operative", ability.requiresJobPutToBZThisTurn());
        assertFalse(ability.requiresForwardPutToBZThisTurn(),
                "the generic (non-job) restriction must not also fire for the job-qualified sentence");
    }

    @Test
    void jobBrokenThisTurnRestrictionGatesActivation() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(JOB_BROKEN_ABILITY_TEXT);
        ActionAbility ability = abilities.get(0);

        MainWindow mw = new MainWindow();
        CardData source = makeForward("Source", "Fire", 1, 5000);
        mw.placeCardInForwardZone(source);
        // The restriction is what this test is about, so the ability has to be able to choose:
        // "Choose 1 Forward opponent controls" is unusable against an empty board either way.
        placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));

        assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, source, true),
                "must not be usable when no Job AVALANCHE Operative has gone to the BZ this turn");

        // A Backup: the printing asks for a Character, broken or not, and as many AVALANCHE
        // Operatives are Backups as are Forwards.
        CardData jessie = makeJobCard("Jessie", "Water", "Backup", "AVALANCHE Operative");
        mw.gameState.getIdentity().put(jessie, true);
        mw.p1BackupCards[0] = jessie;
        mw.autoAbilityTriggers.breakP1BackupSlot(0);
        assertTrue(mw.gameState.getP1BreakZone().contains(jessie));
        assertTrue(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, source, true),
                "must be usable once a Job AVALANCHE Operative was put from the field into the BZ this turn");
    }

    // =========================================================================================
    // Queen's Speedrush special ability: "Queen gains Haste and 'Queen cannot be blocked.' until
    // the end of the turn." — trailing-order sibling of the EOT-prefixed
    // "Until the end of the turn, [name] gains [traits] and '[name] cannot be blocked.'" pattern.
    // =========================================================================================

    @Test
    void queenGainsTraitsAndCannotBeBlockedTrailingParsesAndResolves() {
        CardData queen = makeForward("Queen", "Lightning", 2, 5000);
        String effectText = "Queen gains Haste and \"Queen cannot be blocked\" until the end of the turn.";

        Consumer<GameContext> fn = ActionResolver.parse(effectText, queen);
        assertNotNull(fn, "Expected \"" + effectText + "\" to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).boostSourceForward(queen, 0, java.util.EnumSet.of(CardData.Trait.HASTE));
        verify(ctx).setSourceForwardCannotBeBlocked(queen);
    }

    // =========================================================================================
    // Quina's action ability: "Until the end of the turn, Quina gains +2000 power and Quina
    // cannot be chosen by your opponent's abilities. You can only use this ability once per
    // turn." — EOT power boost + opponent-targeting protection in a single sentence.
    // =========================================================================================

    private static final String QUINA_ABILITY_TEXT =
            "Remove the top 5 cards of your deck from the game: Until the end of the turn, "
            + "Quina gains +2000 power and Quina cannot be chosen by your opponent's abilities. "
            + "You can only use this ability once per turn.";

    @Test
    void quinaPowerBoostAndCannotBeChosenParsesCostAndOncePerTurnRestriction() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(QUINA_ABILITY_TEXT);
        assertEquals(1, abilities.size());
        ActionAbility ability = abilities.get(0);

        assertTrue(ability.oncePerTurn());
        assertEquals(1, ability.removeFromGameCosts().size());
        RemoveFromGameCost cost = ability.removeFromGameCosts().get(0);
        assertEquals("DECK", cost.zone());
        assertEquals(5, cost.count());
    }

    @Test
    void quinaPowerBoostAndCannotBeChosenResolves() {
        CardData quina = makeForward("Quina", "Water", 2, 5000);
        List<ActionAbility> abilities = CardData.parseActionAbilities(QUINA_ABILITY_TEXT);
        assertEquals(1, abilities.size());

        Consumer<GameContext> fn = ActionResolver.parse(abilities.get(0).effectText(), quina);
        assertNotNull(fn, "Expected Quina's effect text to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).boostSourceForward(quina, 2000, java.util.EnumSet.noneOf(CardData.Trait.class));
        verify(ctx).shieldNamedCardCannotBeChosen("Quina", false, true);
    }

    // =========================================================================================
    // "Choose 1 ability that is choosing only 1 [Category N] Forward you control. Cancel its
    // effect." — 24-003H Cyan (Category VI) and 26-110R Sylvestre (any Forward). 25-110R Aerith,
    // the auto-ability-only member, is tested in LimitBehaviorTest.
    //
    // All three put their card into the Break Zone to pay for it, so the gate matters as much as
    // the resolution: with nothing on the Stack that the clause reaches, the ability cannot be
    // used. The clause used to be read only as far as "you control".
    // =========================================================================================

    private static final String CYAN_CANCEL_24_003H = "Put Cyan into the Break Zone: Choose 1 ability that is "
            + "choosing only 1 Category VI Forward you control. Cancel its effect.";
    private static final String SYLVESTRE_CANCEL_26_110R = "《Water》《Water》《Water》《Dull》, put Sylvestre into "
            + "the Break Zone: Choose 1 ability that is choosing only 1 Forward you control. Cancel its effect.";

    @Test
    void cyanReachesOnlyAnAbilityChoosingOneCategoryViForwardOfHers() {
        MainWindow mw = new MainWindow();
        CardData cyan = makeForward("Cyan", "Fire", 4, 7000, CardData.parseActionAbilities(CYAN_CANCEL_24_003H));
        placeP1Forward(mw, cyan);                                         // P1 idx 0
        placeP1Forward(mw, makeCategoryForward("Sabin", "Earth", "VI"));  // P1 idx 1
        placeP1Forward(mw, makeCategoryForward("Cloud", "Wind", "VII"));  // P1 idx 2

        StackEntry atCloud = p2AbilityChoosing(mw, p1Fwd(2));
        assertFalse(canUseOnlyAbility(mw, cyan), "a Category VII Forward is not one Cyan protects");

        StackEntry atSabin = p2AbilityChoosing(mw, p1Fwd(1));
        assertTrue(canUseOnlyAbility(mw, cyan));
        ActionResolver.parse(cyan.actionAbilities().get(0).effectText(), cyan).accept(mw.buildGameContext(true));

        assertTrue(mw.cancelledStackEntries.contains(atSabin));
        assertFalse(mw.cancelledStackEntries.contains(atCloud));
    }

    @Test
    void sylvestreReachesAnyForwardOfHisButOnlyOne() {
        MainWindow mw = new MainWindow();
        CardData sylvestre = makeTextCard("Sylvestre", "Water", "Backup", 6, 0, null, SYLVESTRE_CANCEL_26_110R);
        TestCards.placeP1Backup(mw, sylvestre);
        placeP1Forward(mw, makeForward("Ally A", "Water", 3, 7000));  // P1 idx 0
        placeP1Forward(mw, makeForward("Ally B", "Water", 3, 7000));  // P1 idx 1

        StackEntry atBoth = p2AbilityChoosing(mw, p1Fwd(0), p1Fwd(1));
        StackEntry atOne  = p2AbilityChoosing(mw, p1Fwd(1));

        // Resolved rather than gated: the gate also asks for his three Water CP. With one entry in
        // reach the pick is made without a dialog.
        ActionResolver.parse(sylvestre.actionAbilities().get(0).effectText(), sylvestre)
                .accept(mw.buildGameContext(true));

        assertTrue(mw.cancelledStackEntries.contains(atOne), "any Forward you control, with no Category named");
        assertFalse(mw.cancelledStackEntries.contains(atBoth), "an ability choosing two is not choosing only 1");
    }

    @Test
    void theOnlyOneClauseDecodesItsCategoryAndNothingElse() {
        assertEquals(new ActionResolver.ChoosingOnlyOwnForward("VI"),
                ActionResolver.cancelChoosingOnlyOwnForward(CYAN_CANCEL_24_003H.split(": ", 2)[1]));
        assertEquals(new ActionResolver.ChoosingOnlyOwnForward(null),
                ActionResolver.cancelChoosingOnlyOwnForward(SYLVESTRE_CANCEL_26_110R.split(": ", 2)[1]));
        assertNull(ActionResolver.cancelChoosingOnlyOwnForward(
                "Choose 1 ability that is choosing a Forward you control. Cancel its effect."),
                "17-123L Minwu prints no \"only 1\"");
    }

    // =========================================================================================
    // "Cancel unless opponent pays" (Dull-style) — Tier 1: "Choose 1 [Summon/ability]. If your
    // opponent doesn't pay 《N》, cancel its effect." and Tier 2: the standalone body of a
    // "chosen by opponent's Summons or abilities" auto-ability.
    // =========================================================================================

    @Test
    void cancelSummonChoosingMyForwardParsesAndDelegatesToGameContext() {
        // "choosing a Forward you control" variant of the existing "targeting a Character you control" pattern.
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Summon choosing a Forward you control. Cancel its effect.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelFilteredAbilityOnStack(any(), any(), eq(true));
    }

    // Y'shtola 10-063C: "Summon or ability" widens the eligible stack entries beyond Summons, and
    // "a Backup you control" is a third target noun alongside Character/Forward.
    @Test
    void yshtolaCancelSummonOrAbilityChoosingMyBackupParses() {
        String effect = "Choose 1 Summon or ability choosing a Backup you control. "
                + "Cancel its effect. Draw 1 card.";
        assertEquals("CancelSummonTargetingMyCharacter + DrawCards",
                ActionResolver.matchedPatternName(effect, null));
        Consumer<GameContext> fn = ActionResolver.parse(effect, null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelFilteredAbilityOnStack(any(), any(), eq(true));
        verify(ctx).drawCards(1);
    }

    // The gate that keeps the ability off the menu with nothing eligible on the stack. The filter
    // reported here is the same one the resolution applies, so the two cannot disagree.
    @Test
    void yshtolaCancelFilterAcceptsSummonsAndAbilitiesButNotExBursts() {
        Predicate<StackEntry> filter = ActionResolver.stackCancelFilter(
                "Choose 1 Summon or ability choosing a Backup you control. Cancel its effect. Draw 1 card.",
                true);
        assertNotNull(filter, "a stack-cancel effect must report a filter so activation can be gated");
        assertTrue(filter.test(stackEntry(true, true, false, false)),  "a Summon is eligible");
        assertTrue(filter.test(stackEntry(false, false, true, false)), "an auto-ability is eligible");
        assertFalse(filter.test(stackEntry(false, false, false, true)), "an EX Burst entry is not");
    }

    @Test
    void nonCancelEffectReportsNoStackFilterSoActivationIsUngated() {
        assertNull(ActionResolver.stackCancelFilter("Draw 1 card.", true));
    }

    @Test
    void cancelUnlessPaySummonParsesAndDelegatesToGameContext() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Summon. If your opponent doesn't pay 《2》, cancel its effect.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelFilteredAbilityOnStackUnlessOpponentPays(any(), any(), eq(2));
    }

    @Test
    void cancelUnlessPayOpponentsAutoAbilityParses() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 opponent's auto-ability. If your opponent doesn't pay 《2》, cancel its effect.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelFilteredAbilityOnStackUnlessOpponentPays(any(), any(), eq(2));
    }

    @Test
    void cancelUnlessPayOpponentsAutoAbilityParsesWithIndefiniteArticle() {
        // Qun'mi/Vanille-style variants use "Choose an opponent's..." instead of "Choose 1 opponent's...".
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose an opponent's auto-ability. If your opponent doesn't pay 《2》, cancel its effect.", null);
        assertNotNull(fn);
    }

    @Test
    void cancelUnlessPaySummonOrAutoAbilityParsesInsideSelectFollowingActions() {
        String text = "Select 1 of the 3 following actions. "
                + "\"Choose up to 2 Forwards. Dull them.\" "
                + "\"Choose 1 Character. Freeze it.\" "
                + "\"Choose 1 Summon or auto-ability. If your opponent doesn't pay 《1》, cancel its effect.\"";
        Consumer<GameContext> fn = ActionResolver.parse(text, null);
        assertNotNull(fn, "Expected the select-list wrapper to parse");

        GameContext ctx = mock(GameContext.class);
        when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(
                List.of("Choose 1 Summon or auto-ability. If your opponent doesn't pay 《1》, cancel its effect."));
        fn.accept(ctx);

        verify(ctx).cancelFilteredAbilityOnStackUnlessOpponentPays(any(), any(), eq(1));
    }

    @Test
    void cancelChosenTargetUnlessPayParsesStandaloneAndDelegatesToGameContext() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "If your opponent doesn't pay 《2》, cancel their effects.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelChosenSelectionUnlessOpponentPays(2);
    }

    @Test
    void cancelChosenTargetUnlessDiscardParsesAndDelegatesToGameContext() {
        // Kuja / Charlotte real card text: discard-cost variant of the pay-to-avoid-cancel mechanic.
        Consumer<GameContext> fn = ActionResolver.parse(
                "If your opponent doesn't discard 1 card, cancel its effect.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelChosenSelectionUnlessOpponentDiscards(1);
    }

    @Test
    void bareCancelChosenTargetParsesToUnconditionalCancel() {
        // Consequent of Phantasmal Girl / Regis / Tama / Yuna after the optional cost is paid upstream:
        // a bare "cancel their effects" / "cancel its effect" just cancels the in-progress selection.
        for (String txt : new String[]{"Cancel their effects.", "Cancel its effect."}) {
            Consumer<GameContext> fn = ActionResolver.parse(txt, null);
            assertNotNull(fn, "Expected \"" + txt + "\" to parse");
            GameContext ctx = mock(GameContext.class);
            fn.accept(ctx);
            verify(ctx).cancelChosenSelection();
        }
    }

    @Test
    void bareCancelDoesNotMatchStackCancelWordings() {
        // Clione ("cancel the Summon's effect") and Hill Gigas ("cancel its effect and break…") must
        // NOT be swallowed by the bare-cancel pattern.
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> a = ActionResolver.parse("Cancel the Summon's effect.", null);
        if (a != null) { a.accept(ctx); }
        Consumer<GameContext> b = ActionResolver.parse("Cancel its effect and break that Character.", null);
        if (b != null) { b.accept(ctx); }
        verify(ctx, never()).cancelChosenSelection();
    }

    @Test
    void banonRevealTopIfBackupCancelParsesAndDelegates() {
        // Banon real card text.
        Consumer<GameContext> fn = ActionResolver.parse(
                "Reveal the top card of your deck. If it is a Backup, cancel all effects choosing Banon.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).revealTopDeckCancelChosenIfType("Backup");
    }

    @Test
    void sirenMillTopIfNotForwardCancelParsesAndDelegates() {
        // Siren (V) real card text (post "you may" strip).
        Consumer<GameContext> fn = ActionResolver.parse(
                "Put the top card of your deck into the Break Zone. If the card put into the Break Zone "
                + "is not a Forward, cancel its effects.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).millTopDeckCancelChosenIfNotType("Forward");
    }

    @Test
    void cancelChosenTargetUnlessPayOrCrystalParsesAndDelegatesToGameContext() {
        // Zeromus real card text: opponent may pay 4 CP OR 1 Crystal to avoid the cancel.
        Consumer<GameContext> fn = ActionResolver.parse(
                "If your opponent doesn't pay 《4》 or 《C》, cancel its effects.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelChosenSelectionUnlessOpponentPaysOrCrystal(4, 1);
        verify(ctx, never()).cancelChosenSelectionUnlessOpponentPays(anyInt());
    }

    @Test
    void cancelChosenTargetUnlessPayWithoutCrystalStaysPlainPay() {
        // Regression guard: the plain pay form must not route to the crystal variant.
        Consumer<GameContext> fn = ActionResolver.parse(
                "If your opponent doesn't pay 《2》, cancel their effects.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelChosenSelectionUnlessOpponentPays(2);
        verify(ctx, never()).cancelChosenSelectionUnlessOpponentPaysOrCrystal(anyInt(), anyInt());
    }

    @Test
    void cancelChosenTargetUnlessPayParsesReversedClauseOrder() {
        // White Tiger l'Cie Qun'mi's real card text: "its effect is cancelled if your opponent
        // doesn't pay 《N》." instead of "if your opponent doesn't pay 《N》, cancel its effect."
        Consumer<GameContext> fn = ActionResolver.parse(
                "its effect is cancelled if your opponent doesn't pay 《3》.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).cancelChosenSelectionUnlessOpponentPays(3);
    }

    @Test
    void chosenByOpponentSummonOrAbilityTriggerIsExtractedAsDistinctAutoAbility() {
        // Real Cecil text: plural subject ("are chosen") and the "or abilities" suffix previously
        // fell outside AUTO_ABILITY_PATTERN's trigger vocabulary entirely, so this clause was
        // silently dropped rather than merely failing to parse.
        String text = "When Cecil enters the field, draw 1 card.[[br]]"
                + "When 1 or more Characters you control are chosen by your opponent's Summons or abilities, "
                + "if your opponent doesn't pay 《2》, cancel their effects.";
        List<AutoAbility> abilities = CardData.parseAutoAbilities(text);

        AutoAbility chosenFa = abilities.stream()
                .filter(fa -> fa.trigger().equals("chosen by opponent's summon or ability"))
                .findFirst().orElse(null);
        assertNotNull(chosenFa, "Expected a distinct AutoAbility for the chosen-by trigger");
        assertEquals("if your opponent doesn't pay 《2》, cancel their effects.", chosenFa.effectText());

        Consumer<GameContext> fn = ActionResolver.parse(chosenFa.effectText(), null);
        assertNotNull(fn);
    }

    @Test
    void chosenByOpponentSummonOnlyTriggerStaysNarrowWhenAbilitiesNotMentioned() {
        // Existing cards that only say "...Summons" (no "or abilities") must keep the narrow
        // trigger key so they don't start reacting to ability-driven targeting too.
        String text = "First Strike[[br]] When 1 or more Forwards you control are chosen by "
                + "your opponent's Summon, its effect is cancelled if your opponent doesn't pay 《3》.";
        List<AutoAbility> abilities = CardData.parseAutoAbilities(text);

        AutoAbility chosenFa = abilities.stream()
                .filter(fa -> fa.trigger().startsWith("chosen by opponent's summon"))
                .findFirst().orElse(null);
        assertNotNull(chosenFa, "Expected a distinct AutoAbility for the chosen-by trigger");
        assertEquals("chosen by opponent's summon", chosenFa.trigger());
    }

    @Test
    void remediBreakEnteringUnlessOpponentPaysParsesAndDelegates() {
        // Remedi body: "it" is the entering card, supplied via preloaded targets.
        Consumer<GameContext> fn = ActionResolver.parse(
                "If your opponent doesn't pay 《2》, break it.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget entering = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(entering));
        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(ctx).opponentMayPayToPreventAction(eq(2), any());

        fn.accept(ctx);

        verify(ctx).opponentMayPayToPreventAction(eq(2), any());
        verify(ctx).breakTarget(entering);
    }

    @Test
    void ifOppNotPayActionIsGenericOverStandardActions() {
        // The wrapper must reuse standard target actions, not be hardcoded to "break".
        assertTrue(ActionResolver.isIfOppNotPayAction("If your opponent doesn't pay 《2》, break it."));
        assertTrue(ActionResolver.isIfOppNotPayAction("If your opponent doesn't pay 《1》, Freeze it."));
        // Cid Raines' self-sacrifice form is NOT this wrapper (so it isn't inline-fired).
        assertFalse(ActionResolver.isIfOppNotPayAction(
                "put Cid Raines into the Break Zone. When you do so, break it."));

        // Freeze variant delegates to freezeTarget on the preloaded target.
        Consumer<GameContext> fn = ActionResolver.parse("If your opponent doesn't pay 《1》, Freeze it.", null);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget entering = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(entering));
        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(ctx).opponentMayPayToPreventAction(eq(1), any());
        fn.accept(ctx);
        verify(ctx).freezeTarget(entering);
    }

    @Test
    void arkasodaraChooseThenBreakUnlessOpponentPaysParsesAndDelegates() {
        // Arkasodara (20-064C) ETF: choose a dull Forward, then break it unless the opponent pays 3.
        Consumer<GameContext> fn = ActionResolver.parse(
                "choose 1 dull Forward. If your opponent doesn't pay 《3》, break it.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        // Selection returns one opponent Forward target.
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of(t));
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        // Opponent declines to pay → the action runs.
        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(ctx).opponentMayPayToPreventAction(eq(3), any());

        fn.accept(ctx);

        verify(ctx).opponentMayPayToPreventAction(eq(3), any());
        verify(ctx).breakTarget(t);
    }

    @Test
    void ceodoreChooseWarpCardFromBreakZoneParsesAndDelegates() {
        // Ceodore (25-044C) ETF effect body.
        Consumer<GameContext> fn = ActionResolver.parse(
                "choose 1 Card with Warp in your Break Zone. Add it to your hand.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        verify(ctx).chooseWarpCardFromBreakZoneToHand();
    }

    // =========================================================================================
    // Cloud of Darkness: "When Cloud of Darkness enters the field, if your opponent has 2 cards
    // or less in their hand, your opponent selects 1 Forward they control. Put it into the Break
    // Zone." — an ETF trigger gated on the opponent's hand size, whose inner effect makes the
    // opponent send one of their own Forwards to the Break Zone. Regression guard for the
    // OPPONENT_HAND_CONDITION_PATTERN bug where "N cards or less in their hand" (the real card
    // wording, one "cards") never matched because the pattern demanded a second "cards".
    // =========================================================================================

    private static final String CLOUD_OF_DARKNESS_TEXT =
            "When Cloud of Darkness enters the field, if your opponent has 2 cards or less in their hand, "
            + "your opponent selects 1 Forward they control. Put it into the Break Zone.";

    private static CardData makeCloudOfDarkness() {
        return new CardData(null, "Cloud of Darkness", "Dark", 5, 9000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(CLOUD_OF_DARKNESS_TEXT),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, CLOUD_OF_DARKNESS_TEXT);
    }

    @Test
    void cloudOfDarknessParsesAsEntersFieldTriggerWithHandGatedBreak() {
        CardData cloud = makeCloudOfDarkness();
        List<AutoAbility> autos = cloud.autoAbilities();
        assertEquals(1, autos.size(), "Cloud of Darkness has one auto-ability");
        AutoAbility fa = autos.get(0);
        assertEquals("enters the field", fa.trigger());
        assertEquals("Cloud of Darkness", fa.triggerCard());
        assertNotNull(ActionResolver.parse(fa.effectText(), cloud),
                "the hand-gated opponent-break effect should parse");
    }

    /** Drives the parsed ETF effect against a P1-activated context and returns the MainWindow. */
    private static MainWindow runCloudEffect(int opponentHandSize) {
        MainWindow mw = new MainWindow();
        CardData cloud = makeCloudOfDarkness();
        mw.gameState.getIdentity().put(cloud, true);           // Cloud owned/controlled by P1

        CardData oppForward = makeForward("Opp Forward", "Fire", 2, 5000);
        mw.gameState.getIdentity().put(oppForward, false);     // owned by P2
        mw.placeP2CardInForwardZone(oppForward);               // P2 idx 0

        for (int i = 0; i < opponentHandSize; i++) {
            CardData filler = makeForward("Filler " + i, "Ice", 1, 1000);
            mw.gameState.getIdentity().put(filler, false);
            mw.gameState.getP2Hand().add(filler);
        }

        GameContext ctx = mw.buildGameContext(true);           // P1 activates (opponent = P2)
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));

        AutoAbility fa = cloud.autoAbilities().get(0);
        ActionResolver.parse(fa.effectText(), cloud).accept(ctx);
        return mw;
    }

    @Test
    void cloudOfDarknessBreaksOpponentForwardWhenHandIsSmall() {
        MainWindow mw = runCloudEffect(2);   // opponent hand size 2 → condition met (≤ 2)
        assertTrue(mw.p2ForwardCards.isEmpty(), "the opponent's Forward should leave the field");
        assertEquals(1, mw.gameState.getP2BreakZone().size(),
                "the opponent's Forward should be in their Break Zone");
    }

    @Test
    void cloudOfDarknessDoesNothingWhenOpponentHandTooLarge() {
        MainWindow mw = runCloudEffect(3);   // opponent hand size 3 → condition fails (> 2)
        assertEquals(1, mw.p2ForwardCards.size(), "the opponent's Forward should remain on the field");
        assertTrue(mw.gameState.getP2BreakZone().isEmpty(),
                "nothing should be put into the Break Zone");
    }

    // =========================================================================================
    // Yuzuki 13-125R: "If a Fire Forward you control is dealt damage by your opponent's abilities,
    // the damage becomes 0 instead. / If a Water Forward you control is dealt damage, reduce the
    // damage by 2000 instead." — two field-wide protections keyed on the damaged Forward's element.
    // FA_FIELD_DAMAGE_MODIFIER had no element qualifier and no ability source clause, so neither
    // clause matched and Yuzuki reduced nothing. Yuzuki is itself Water/Fire, so it satisfies both:
    // against opponent ability damage the Fire clause zeroes it, which subsumes the Water clause.
    // =========================================================================================

    private static final String YUZUKI_TEXT =
            "If a Fire Forward you control is dealt damage by your opponent's abilities, the damage becomes 0 instead."
            + "[[br]]   If a Water Forward you control is dealt damage, reduce the damage by 2000 instead.";

    /** Yuzuki on P1 idx 0, plus {@code others} from idx 1 up, with a P2-owned ability resolving. */
    private static MainWindow boardWithYuzuki(CardData... others) {
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(makeFieldAbilityCard("Yuzuki", "Water/Fire", "Forward", YUZUKI_TEXT));
        for (CardData c : others) mw.placeCardInForwardZone(c);
        // currentAbilitySourceIsP1 defaults to false, so this stands in for an opponent's ability
        // resolving against P1's board.
        mw.currentAbilitySource = makeForward("Opp Caster", "Wind", 3, 5000);
        return mw;
    }

    @Test
    void yuzukiZeroesOpponentAbilityDamageToAFireForward() {
        MainWindow mw = boardWithYuzuki(makeForward("Fire Ally", "Fire", 3, 8000));
        assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 5000, true, false),
                "Fire Forward, opponent's ability — damage becomes 0");
    }

    @Test
    void yuzukiOnlyReducesOpponentAbilityDamageToAWaterForward() {
        MainWindow mw = boardWithYuzuki(makeForward("Water Ally", "Water", 3, 8000));
        assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 5000, true, false),
                "Water Forward — only the 2000 reduction applies, not the Fire nullification");
    }

    @Test
    void yuzukiProtectsItselfAsAWaterFireForward() {
        MainWindow mw = boardWithYuzuki();
        assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
                "Yuzuki is Water/Fire — the Fire clause wins against opponent ability damage");
        assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
                "battle damage is not ability damage — only the Water reduction applies");
    }

    @Test
    void yuzukiIgnoresForwardsOfOtherElements() {
        MainWindow mw = boardWithYuzuki(makeForward("Wind Ally", "Wind", 3, 8000));
        assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 5000, true, false),
                "neither clause covers a Wind Forward");
    }

    @Test
    void yuzukiFireClauseSkipsItsControllersOwnAbilities() {
        // Mirror board: Yuzuki and the damaged Forward belong to P2, and the resolving ability
        // source is P2's too, so "your opponent's abilities" is not satisfied.
        MainWindow mw = new MainWindow();
        mw.placeP2CardInForwardZone(makeFieldAbilityCard("Yuzuki", "Water/Fire", "Forward", YUZUKI_TEXT));
        mw.placeP2CardInForwardZone(makeForward("Fire Ally", "Fire/Water", 3, 8000));
        mw.currentAbilitySource = makeForward("Own Caster", "Wind", 3, 5000);
        assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 1, 5000, true, false),
                "a friendly ability does not trigger the Fire nullification; the Water clause still applies");
    }

    // =========================================================================================
    // Party block damage: MainWindow.resolvePartyBlockDamage. The party's combined power is one
    // blow to the blocker, and the blocker's power is one blow to the party as one Forward, then
    // spread by the blocker's controller. A "becomes 0 instead" replacement on the blocker
    // (Archer 4-070C) answers that blow whole, before it is spread; increases (Gladiolus
    // 18-135S) and reductions (Yuzuki 13-125R) apply to each share as damage to a Forward. A
    // First Strike blocker against a party without it strikes first, and only the members that
    // survive its spread strike back.
    // =========================================================================================


    @Test
    void yuzukiReducesEachShareOfABlockersDamageSpreadAcrossAParty() {
        // Yuzuki and Yuna attack as a party into an 8000 blocker, which spreads 7000 onto Yuzuki
        // and 1000 onto Yuna. Each share is its own instance of damage, so each loses 2000.
        MainWindow mw = new MainWindow();
        CardData yuzuki = makeFieldAbilityCard("Yuzuki", "Water/Fire", "Forward", YUZUKI_TEXT);
        CardData yuna   = makeForward("Yuna", "Water", 3, 7000);
        CardData hugh   = makeForward("Hugh Yurg", "Earth", 4, 8000);
        placeP1Forward(mw, yuzuki);
        placeP1Forward(mw, yuna);
        placeP2Forward(mw, hugh);

        p2BlocksP1Party(mw, hugh, Map.of(0, 7000, 1, 1000));

        assertTrue(mw.gameState.getP2BreakZone().contains(hugh), "the party's 14000 breaks the blocker");
        assertEquals(List.of(yuzuki, yuna), mw.p1ForwardCards, "both members survive");
        assertEquals(5000, mw.p1ForwardDamage.get(0), "Yuzuki's 7000 share is reduced by 2000");
        assertEquals(0,    mw.p1ForwardDamage.get(1), "Yuna's 1000 share is reduced to 0");
    }

    @Test
    void yuzukiBlockingAPartyTakesItsCombinedPowerLess2000AndKeepsTheDamage() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Earth", 3, 4000));
        placeP1Forward(mw, makeForward("Ally B", "Earth", 3, 4000));
        CardData yuzuki = makeFieldAbilityCard("Yuzuki", "Water/Fire", "Forward", YUZUKI_TEXT);
        placeP2Forward(mw, yuzuki);

        p2BlocksP1Party(mw, yuzuki, Map.of(0, 3000));

        assertTrue(mw.p2ForwardCards.contains(yuzuki), "8000 less Yuzuki's own 2000 is 6000, short of her 7000 power");
        assertEquals(6000, mw.p2ForwardDamage.get(0), "the surviving blocker keeps the damage it took");
    }

    @Test
    void aPartyBreaksABlockerThatAlreadyCarriesDamage() {
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("Rival A", "Fire", 3, 3000));
        placeP2Forward(mw, makeForward("Rival B", "Fire", 3, 3000));
        CardData blocker = makeForward("Blocker", "Earth", 4, 8000);
        placeP1Forward(mw, blocker);
        mw.p1ForwardDamage.set(0, 3000);

        List<Map<Integer, Integer>> landed = new ArrayList<>();
        mw.resolvePartyBlockDamage(false, mw.partyMemberBaseCards(false, List.of(0, 1)), blocker,
                (live, power, onSpread) -> onSpread.accept(Map.of(0, 2000)), landed::add);

        assertFalse(mw.p1ForwardCards.contains(blocker), "3000 already on it plus the party's 6000 reaches its 8000 power");
        assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
        assertEquals(2000, mw.p2ForwardDamage.get(0), "a blocker broken by the party still deals its damage back");
    }

    @Test
    void aBlockersDamageIncreaseAppliesToEveryShareOfItsSpread() {
        // Gladiolus spreads 7000 onto Yuzuki and 2000 onto Yuna; each share is damage he deals to
        // a Forward, so each gains his 2000, and then loses Yuzuki's 2000.
        MainWindow mw = new MainWindow();
        CardData yuzuki = makeFieldAbilityCard("Yuzuki", "Water/Fire", "Forward", YUZUKI_TEXT);
        CardData yuna   = makeForward("Yuna", "Water", 3, 7000);
        CardData glad   = makeForwardWithText("Gladiolus", "Earth", 5, 9000, GLADIOLUS_TEXT);
        placeP1Forward(mw, yuzuki);
        placeP1Forward(mw, yuna);
        placeP2Forward(mw, glad);

        p2BlocksP1Party(mw, glad, Map.of(0, 7000, 1, 2000));

        assertTrue(mw.gameState.getP1BreakZone().contains(yuzuki), "7000 + 2000 - 2000 is Yuzuki's 7000 power");
        assertEquals(List.of(yuna), mw.p1ForwardCards);
        assertEquals(2000, mw.p1ForwardDamage.get(0), "2000 + 2000 - 2000 lands on Yuna");
    }

    @Test
    void aBlockersNextDamageBecomesZeroStopsTheWholeBlowBeforeItIsSpread() {
        // Archer 4-070C on the blocker: "the next damage it deals to a Forward becomes 0 instead".
        // The party is one Forward for that replacement, so the whole blow is 0 — there is no
        // spread to ask for, and nothing for Gladiolus's increase to increase.
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Wind", 3, 5000));
        placeP1Forward(mw, makeForward("Ally B", "Wind", 3, 5000));
        CardData glad = makeForwardWithText("Gladiolus", "Earth", 5, 9000, GLADIOLUS_TEXT);
        placeP2Forward(mw, glad);
        mw.nextOutgoingDmgZeroSet.add(glad);

        List<Map<Integer, Integer>> landed = new ArrayList<>();
        mw.resolvePartyBlockDamage(true, mw.partyMemberBaseCards(true, List.of(0, 1)), glad,
                (live, power, onSpread) -> fail("no damage is left to spread"), landed::add);

        assertEquals(List.of(Map.of()), landed, "the resolution completes with nothing spread");
        assertEquals(List.of(0, 0), mw.p1ForwardDamage, "neither member is dealt damage");
        assertFalse(mw.nextOutgoingDmgZeroSet.contains(glad), "the one-shot is spent on the blow");
        assertEquals(List.of(), mw.p2ForwardCards, "the party's own blow still lands and breaks Gladiolus");
    }

    @Test
    void aBlockersOneShotDoublerIsSpentOnceAndDoublesEveryShare() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Wind", 3, 9000));
        placeP1Forward(mw, makeForward("Ally B", "Wind", 3, 9000));
        CardData hugh = makeForward("Hugh Yurg", "Earth", 4, 20000);
        placeP2Forward(mw, hugh);
        mw.nextOutgoingDmgDoublerSet.add(hugh);

        p2BlocksP1Party(mw, hugh, Map.of(0, 3000, 1, 2000));

        assertEquals(List.of(6000, 4000), mw.p1ForwardDamage, "both shares are doubled");
        assertFalse(mw.nextOutgoingDmgDoublerSet.contains(hugh), "off one use");
    }

    @Test
    void aFirstStrikeBlockerRemovesAMemberBeforeThePartyStrikesBack() {
        // Together the party's 10000 would break the 8000 blocker, but First Strike lands first:
        // the 5000 share breaks Ally A, and only Ally B's 5000 comes back.
        MainWindow mw = new MainWindow();
        CardData allyA = makeForward("Ally A", "Wind", 3, 5000);
        CardData allyB = makeForward("Ally B", "Wind", 3, 5000);
        placeP1Forward(mw, allyA);
        placeP1Forward(mw, allyB);
        CardData blocker = makeTraitForward("Blocker", "Earth", 4, 8000, CardData.Trait.FIRST_STRIKE);
        placeP2Forward(mw, blocker);

        p2BlocksP1Party(mw, blocker, Map.of(0, 5000, 1, 3000));

        assertTrue(mw.gameState.getP1BreakZone().contains(allyA), "the First Strike share breaks Ally A");
        assertEquals(List.of(allyB), mw.p1ForwardCards);
        assertEquals(3000, mw.p1ForwardDamage.get(0), "Ally B keeps its share");
        assertTrue(mw.p2ForwardCards.contains(blocker), "only the survivor's 5000 reaches the blocker");
        assertEquals(5000, mw.p2ForwardDamage.get(0));
    }

    @Test
    void aFirstStrikeBlockerThatBreaksTheWholePartyTakesNothingBack() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Wind", 3, 5000));
        placeP1Forward(mw, makeForward("Ally B", "Wind", 3, 5000));
        CardData blocker = makeTraitForward("Blocker", "Earth", 4, 10000, CardData.Trait.FIRST_STRIKE);
        placeP2Forward(mw, blocker);

        p2BlocksP1Party(mw, blocker, Map.of(0, 5000, 1, 5000));

        assertEquals(List.of(), mw.p1ForwardCards, "both members are broken by the first strike");
        assertTrue(mw.p2ForwardCards.contains(blocker));
        assertEquals(0, mw.p2ForwardDamage.get(0), "no member survives to strike back");
    }

    @Test
    void firstStrikeOnBothSidesKeepsAPartyBlockSimultaneous() {
        MainWindow mw = new MainWindow();
        CardData allyA = makeTraitForward("Ally A", "Wind", 3, 5000, CardData.Trait.FIRST_STRIKE);
        placeP1Forward(mw, allyA);
        placeP1Forward(mw, makeTraitForward("Ally B", "Wind", 3, 5000, CardData.Trait.FIRST_STRIKE));
        CardData blocker = makeTraitForward("Blocker", "Earth", 4, 8000, CardData.Trait.FIRST_STRIKE);
        placeP2Forward(mw, blocker);

        p2BlocksP1Party(mw, blocker, Map.of(0, 5000, 1, 3000));

        assertTrue(mw.gameState.getP1BreakZone().contains(allyA));
        assertTrue(mw.gameState.getP2BreakZone().contains(blocker),
                "neither side strikes first, so Ally A's power still counts toward the 10000");
    }

    @Test
    void aPartysPowerIsReadWhenItsDamageIsDealtNotWhenItAttacked() {
        // Two 4000 Forwards attack as a party into a 9000 blocker. A +2000 given to one of them in
        // a priority round after the attack was declared makes the blow 10000, which breaks it.
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Wind", 3, 4000));
        placeP1Forward(mw, makeForward("Ally B", "Wind", 3, 4000));
        CardData blocker = makeForward("Blocker", "Earth", 4, 9000);
        placeP2Forward(mw, blocker);
        assertEquals(8000, mw.partyPower(true, List.of(0, 1)), "the party's power as it attacks");

        mw.p1ForwardPowerBoost.set(0, 2000);
        p2BlocksP1Party(mw, blocker, Map.of(0, 1000));

        assertTrue(mw.gameState.getP2BreakZone().contains(blocker), "the boosted 10000 reaches its 9000 power");
    }

    @Test
    void aPartyMemberThatLeavesBeforeDamageDoesNotHandItsPlaceToTheForwardBehindIt() {
        // Ally A and Ally B attack as a party, and Bystander, who did not attack, stands behind
        // them. Ally A is broken before damage, so the row closes up: Ally B moves to slot 0 and
        // Bystander to slot 1, where Ally B was declared. Only Ally B is still in the battle.
        MainWindow mw = new MainWindow();
        CardData allyA     = makeForward("Ally A", "Wind", 3, 4000);
        CardData allyB     = makeForward("Ally B", "Wind", 3, 5000);
        CardData bystander = makeForward("Bystander", "Wind", 3, 9000);
        placeP1Forward(mw, allyA);
        placeP1Forward(mw, allyB);
        placeP1Forward(mw, bystander);
        CardData blocker = makeForward("Blocker", "Earth", 4, 8000);
        placeP2Forward(mw, blocker);
        List<CardData> party = mw.partyMemberBaseCards(true, List.of(0, 1));

        mw.breakP1Forward(0);
        List<List<Integer>> offered = new ArrayList<>();
        mw.resolvePartyBlockDamage(true, party, blocker,
                (live, power, onSpread) -> { offered.add(live); onSpread.accept(Map.of(0, 3000)); }, spread -> { });

        assertEquals(List.of(List.of(0)), offered, "only Ally B, now in slot 0, is offered a share");
        assertEquals(5000, mw.p2ForwardDamage.get(0), "Ally B's 5000 alone reaches the blocker, not Bystander's with it");
        assertEquals(List.of(allyB, bystander), mw.p1ForwardCards);
        assertEquals(3000, mw.p1ForwardDamage.get(0), "the share lands on Ally B");
        assertEquals(0,    mw.p1ForwardDamage.get(1), "Bystander was never in the battle");
    }

    @Test
    void aBlockerWhoseRowClosesUpBeforeDamageIsStillTheOneHit() {
        // The blocker stands in P2's slot 1. The Forward in slot 0 leaves before damage, so the
        // blocker moves up to slot 0 and is found there.
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Wind", 3, 4000));
        placeP1Forward(mw, makeForward("Ally B", "Wind", 3, 4000));
        CardData blocker = makeForward("Blocker", "Earth", 4, 9000);
        placeP2Forward(mw, makeForward("Other", "Earth", 3, 3000));
        placeP2Forward(mw, blocker);

        mw.breakP2Forward(0);
        p2BlocksP1Party(mw, blocker, Map.of(0, 1000));

        assertEquals(List.of(blocker), mw.p2ForwardCards);
        assertEquals(8000, mw.p2ForwardDamage.get(0), "the party's 8000 lands on the blocker in its new slot");
        assertEquals(1000, mw.p1ForwardDamage.get(0), "and its spread still comes back");
    }

    @Test
    void aBlockerThatLeavesBeforeDamageLeavesThePartyBlockedAndUnhurt() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Ally A", "Wind", 3, 4000));
        placeP1Forward(mw, makeForward("Ally B", "Wind", 3, 4000));
        CardData blocker = makeForward("Blocker", "Earth", 4, 9000);
        placeP2Forward(mw, blocker);
        List<CardData> party = mw.partyMemberBaseCards(true, List.of(0, 1));

        mw.breakP2Forward(0);
        List<Map<Integer, Integer>> landed = new ArrayList<>();
        mw.resolvePartyBlockDamage(true, party, blocker,
                (live, power, onSpread) -> fail("no blocker is left to spread anything"), landed::add);

        assertEquals(List.of(Map.of()), landed, "the resolution completes with nothing dealt");
        assertEquals(List.of(0, 0), mw.p1ForwardDamage);
    }

    // =========================================================================================
    // Fina 8-060L: "If you pay the cost to play Fina onto the field, you may pay an extra
    // 《Wind》《Wind》《Wind》. / When Fina enters the field, select 1 of the 2 following actions. If
    // you paid the extra cost, select 2 of the 2 following actions instead. / "Deal 5000 damage to
    // all the Forwards opponent controls." / "Activate all the Characters you control.""
    //
    // The surcharge's named Wind is CP like any other: the cast with it costs 9, 4 of them Wind.
    // The payment dialog was asked for 6 with "at least 1 Wind", and the paid upgrade never reached
    // the inline select shape, which read the printed "select 1" whether or not it was paid.
    // =========================================================================================

    private static final String FINA_TEXT =
            "If you pay the cost to play Fina onto the field, you may pay an extra 《Wind》《Wind》《Wind》.[[br]]"
            + " When Fina enters the field, select 1 of the 2 following actions. If you paid the extra cost,"
            + " select 2 of the 2 following actions instead.[[br]]"
            + " \"Deal 5000 damage to all the Forwards opponent controls.\"[[br]]"
            + " \"Activate all the Characters you control.\"";

    private static CardData makeFina() {
        return makeForwardWithText("Fina", "Wind", 6, 9000, FINA_TEXT);
    }

    @Test
    void finasExtraCostAddsItsThreeWindToTheCastCost() {
        CardData fina = makeFina();
        assertEquals(3, ExtraPayment.cpFixed().extraCp(fina.extraCost()), "every token is CP, named or not");
        assertEquals(Map.of("Wind", 4),
                CpPaymentUtils.requiredCpByElement(fina.elements(), new String[]{ "Wind", "Wind", "Wind" }),
                "her own 1 Wind plus the surcharge's 3");
        Map<String, Integer> need = Map.of("Wind", 4);
        assertFalse(CpPaymentUtils.requiredCpMet(Map.of("Wind", 3), need));
        assertTrue(CpPaymentUtils.requiredCpMet(Map.of("Wind", 4), need));
    }

    /** P1 holding {@code fina} and the cards in {@code hand}, with {@code windBackups} active Wind Backups. */
    private static MainWindow boardToCastFina(CardData fina, int windBackups, CardData... hand) {
        MainWindow mw = new MainWindow();
        mw.gameState.getP1Hand().add(fina);
        for (CardData c : hand) mw.gameState.getP1Hand().add(c);
        for (int i = 0; i < windBackups; i++) {
            mw.p1BackupCards[i]  = makePlainBackup("Wind Backup " + i, "Wind", 2);
            mw.p1BackupStates[i] = CardState.ACTIVE;
        }
        return mw;
    }

    @Test
    void finasExtraCostIsUnaffordableWithoutFourWind() {
        CardData fina = makeFina();
        // 3 Wind Backups and 6 CP of Fire discards: 9 CP, but only 3 of it Wind.
        MainWindow mw = boardToCastFina(fina, 3,
                makeForward("F1", "Fire", 2, 5000), makeForward("F2", "Fire", 2, 5000),
                makeForward("F3", "Fire", 2, 5000));
        assertTrue(mw.costs.canAffordCard(fina, 0), "the printed 6 is payable");
        assertFalse(mw.costs.canAffordExtraCost(fina, 0, fina.extraCost()), "the surcharge needs a 4th Wind");
    }

    @Test
    void finasExtraCostIsAffordableWithFourWindAmongNine() {
        CardData fina = makeFina();
        // 3 Wind Backups, a Wind discard (2 more Wind) and 4 CP of Fire discards: 5 Wind among 11.
        MainWindow mw = boardToCastFina(fina, 3,
                makeForward("W1", "Wind", 2, 5000), makeForward("F1", "Fire", 2, 5000),
                makeForward("F2", "Fire", 2, 5000));
        assertTrue(mw.costs.canAffordExtraCost(fina, 0, fina.extraCost()));
    }

    @Test
    void finasModalOptionsSurviveBothExtraCostRewrites() {
        String effect = makeFina().autoAbilities().get(0).effectText();
        assertEquals("Select 2 of the 2 following actions. \"Deal 5000 damage to all the Forwards opponent"
                + " controls.\" \"Activate all the Characters you control.\"",
                ActionResolver.applyExtraCostPaid(effect));
        assertEquals("select 1 of the 2 following actions. \"Deal 5000 damage to all the Forwards opponent"
                + " controls.\" \"Activate all the Characters you control.\"",
                ActionResolver.stripExtraCostClause(effect));
    }

    /**
     * P2's Fina enters over a dull P2 Forward, facing a 9000 P1 Forward; the AI declares her
     * selection as the ability goes on the Stack, and the Stack resolves it.
     */
    private static MainWindow finaEnters(boolean paidExtraCost) {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Target", "Fire", 3, 9000));
        placeP2Forward(mw, makeForward("Ally", "Wind", 3, 7000));
        mw.p2ForwardStates.set(0, CardState.DULL);
        CardData fina = makeFina();
        mw.gameState.getIdentity().put(fina, false);
        mw.placeP2CardInForwardZone(fina, paidExtraCost);
        assertEquals(1, mw.gameState.stackSize(), "her select goes on the Stack");
        mw.resolveTopOfStack();
        return mw;
    }

    @Test
    void finaWithHerExtraCostPaidResolvesBothActions() {
        MainWindow mw = finaEnters(true);
        assertEquals(5000, mw.p1ForwardDamage.get(0), "the 5000 sweep resolved");
        assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "and so did the activation");
    }

    @Test
    void finaWithoutHerExtraCostResolvesExactlyOneAction() {
        MainWindow mw = finaEnters(false);
        boolean swept     = mw.p1ForwardDamage.get(0) == 5000;
        boolean activated = mw.p2ForwardStates.get(0) == CardState.ACTIVE;
        assertTrue(swept ^ activated, "one of the two, not both and not neither");
    }

    // =========================================================================================
    // A select auto ability's "if …," (Cloud 15-139S, Physalis 13-028L, Frimelda 23-107L) is a
    // trigger condition, checked as it triggers and again as it resolves (rule 11.8.13). The select
    // parser reads past the condition, so AutoAbilityTriggers.selectConditionHolds makes both checks.
    // =========================================================================================

    private static final String CLOUD_15_139S = "When Cloud enters the field, if you control a Job AVALANCHE "
            + "Operative Forward, select up to 2 of the 3 following actions. \"Choose 1 Forward. Deal it 10000 "
            + "damage.\" \"Choose 1 Job AVALANCHE Operative of cost 4 or less in your Break Zone. Play it onto the "
            + "field.\" \"All the Forwards you control gain Haste until the end of the turn.\"";

    /** P1 holds a 9000 Forward; P2 has Barret, an AVALANCHE Operative, when {@code withBarret}. */
    private static MainWindow cloudsBoard(boolean withBarret) {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Theirs", "Water", 5, 9000));
        if (withBarret) placeP2Forward(mw, TestCards.makeForwardWithJob("Barret", "Fire", 3, 7000, "AVALANCHE Operative"));
        return mw;
    }

    private static void cloudEnters(MainWindow mw) {
        placeP2Forward(mw, makeForwardWithText("Cloud", "Fire", 6, 8000, CLOUD_15_139S));
    }

    @Test
    void cloudsSelectResolvesWhileTheOperativeStays() {
        MainWindow mw = cloudsBoard(true);
        cloudEnters(mw);
        assertEquals(1, mw.gameState.stackSize());

        mw.resolveTopOfStack();

        assertEquals(1, mw.gameState.getP1BreakZone().size(), "10000 to the 9000 Forward");
    }

    @Test
    void cloudsSelectDoesNotTriggerWithoutAnOperative() {
        MainWindow mw = cloudsBoard(false);
        cloudEnters(mw);
        assertEquals(0, mw.gameState.stackSize());
        assertEquals(1, mw.p1ForwardCards.size());
    }

    @Test
    void cloudsSelectIsCancelledIfTheOperativeIsGoneByTheTimeItResolves() {
        MainWindow mw = cloudsBoard(true);
        cloudEnters(mw);
        assertEquals(1, mw.gameState.stackSize());
        mw.breakP2Forward(0);   // Barret, answered while the select waits on the Stack

        mw.resolveTopOfStack();

        assertEquals(1, mw.p1ForwardCards.size(), "the condition is read again as it resolves");
        assertTrue(mw.declaredSelectActions.isEmpty(), "and the declaration goes with the entry");
    }

    // =========================================================================================
    // Stack order when P1's cast fires a CPU trigger. "When your opponent casts a Summon, …" goes on
    // the Stack above the Summon and resolves first (rule 11.8.7: triggered abilities are put on the
    // Stack the next time a player would gain priority, over what is already there). Gladiator
    // 7-090C chooses nothing as its trigger goes on; Nelapa 23-014H declares a select and chooses
    // its target then — with P1's Summon on top of the Stack while it does.
    // =========================================================================================

    private static final String NELAPA_23_014H = "When your opponent casts a Summon, select up to 2 of the 2 "
            + "following actions.[[br]]   \"Choose 1 Forward. Deal it 10000 damage.\"[[br]]   \"Nelapa deals your "
            + "opponent 1 point of damage.\"";

    /** P1, with cards to draw and a Forward on the field, casts a Summon that only draws. */
    private static CardData p1CastsADrawSummon(MainWindow mw) {
        for (int i = 0; i < 3; i++) {
            CardData c = makeForward("P1 Deck " + i, "Fire", 1, 1000);
            mw.gameState.getIdentity().put(c, true);
            mw.gameState.getP1MainDeck().addFirst(c);
        }
        CardData draw = makeSummon("Insight", "Water", 1, "Draw 1 card.");
        mw.gameState.getIdentity().put(draw, true);
        mw.showSummonOnStack(draw, true);
        return draw;
    }

    @Test
    void aCastTriggerThatChoosesNothingGoesOnTheStackAboveTheSummon() {
        MainWindow mw = new MainWindow();
        CardData gladiator = makeForwardWithText("Gladiator", "Lightning", 4, 8000,
                "When your opponent casts a Summon, Gladiator gains +2000 power until the end of the turn.");
        placeP2Forward(mw, gladiator);
        int handBefore = mw.gameState.getP1Hand().size();

        CardData draw = p1CastsADrawSummon(mw);

        assertEquals(2, mw.gameState.stackSize(), "the Summon and the trigger above it");
        assertSame(gladiator, mw.gameState.peekStack().source());
        assertSame(draw, mw.gameState.getStack().get(0).source());
        assertEquals(handBefore, mw.gameState.getP1Hand().size(), "the Summon has not resolved");
    }

    @Test
    void aCastTriggerThatChoosesAsItGoesOnStillGoesOnAboveTheSummon() {
        MainWindow mw = new MainWindow();
        CardData nelapa = makeForwardWithText("Nelapa", "Fire", 2, 5000, NELAPA_23_014H);
        placeP2Forward(mw, nelapa);
        CardData theirs = makeForward("Theirs", "Water", 3, 7000);
        placeP1Forward(mw, theirs);
        int handBefore = mw.gameState.getP1Hand().size();

        CardData draw = p1CastsADrawSummon(mw);

        assertEquals(2, mw.gameState.stackSize(), "the Summon and Nelapa's trigger above it");
        assertSame(nelapa, mw.gameState.peekStack().source());
        assertSame(draw, mw.gameState.getStack().get(0).source());
        assertEquals(handBefore, mw.gameState.getP1Hand().size(), "the Summon has not resolved");
        assertTrue(mw.p1ForwardCards.contains(theirs), "nor has Nelapa's trigger");

        // Nelapa's trigger resolves first; then P1's Summon comes back to the top, where the CPU
        // passes on it and it resolves too.
        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP1BreakZone().contains(theirs), "10000 to the Forward");
        assertEquals(handBefore + 1, mw.gameState.getP1Hand().size(), "and then the Summon's draw");
        assertTrue(mw.gameState.getStack().isEmpty());
    }

    @Test
    void p1sOwnCastTriggerThatChoosesResolvesAheadOfTheSummon() {
        // The same hazard from P1's side: P1's "When you cast a Summon" trigger chooses as it goes on
        // the Stack, with P1's Summon on top. The order shows in where P2's Forward ends up: the
        // trigger's 1000 breaks it first, and the Summon's return then finds it gone. In the other
        // order the Summon returns it to hand and the trigger finds nothing to damage.
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForwardWithText("Caller", "Fire", 2, 5000,
                "When you cast a Summon, choose 1 Forward opponent controls. Deal it 1000 damage."));
        CardData theirs = makeForward("Theirs", "Water", 1, 1000);
        placeP2Forward(mw, theirs);
        CardData bounce = makeSummon("Gust", "Wind", 1, "Choose 1 Forward opponent controls. Return it to its owner's hand.");
        mw.gameState.getIdentity().put(bounce, true);

        mw.showSummonOnStack(bounce, true);   // one eligible target each: no dialog

        assertTrue(mw.gameState.getP2BreakZone().contains(theirs), "broken by the trigger, which resolved first");
        assertFalse(mw.gameState.getP2Hand().contains(theirs));
        assertTrue(mw.gameState.getStack().isEmpty());
    }

    // =========================================================================================
    // "X. When you do so, Y": Y is a delayed auto ability of its own (rule 11.8.17), with the
    // source and controller of the ability that made it (11.8.17.5). It goes on the Stack as X is
    // done, choosing its targets then (11.8.9), and both players get priority before it resolves.
    // "If you do so, Y" is the rest of the same effect and resolves at once. Both routes are here:
    // an inline shape's executor (a self-sacrifice) and parse()'s sequence (a self-dull). The
    // abilities are P2's, so their choices are the AI's.
    // =========================================================================================

    private static final String MARTYR_WHEN = "When Martyr enters the field, put Martyr into the Break Zone. "
            + "When you do so, choose 1 Forward opponent controls. Deal it 9000 damage.";

    /** P1 fields a 7000 Forward; then P2 fields Martyr ({@code text}), whose arrival goes on the Stack. */
    private static CardData martyrArrives(MainWindow mw, String text) {
        return arrivesOverAP1Forward(mw, "Martyr", text);
    }

    /** P1 fields a 7000 Forward; then P2 fields {@code name} ({@code text}), whose arrival goes on the Stack. */
    private static CardData arrivesOverAP1Forward(MainWindow mw, String name, String text) {
        placeP1Forward(mw, makeForward("Theirs", "Water", 3, 7000));
        CardData card = makeForwardWithText(name, "Fire", 2, 5000, text);
        placeP2Forward(mw, card);
        assertEquals(1, mw.gameState.stackSize(), name + "'s arrival is on the Stack");
        return card;
    }

    /** The response P1 makes in the window before a payoff resolves: its Forward goes back to hand. */
    private static void p1ReturnsItsForward(MainWindow mw) {
        GameContext p1 = mw.buildGameContext(true);
        p1.preloadTargets(List.of(fwd(true, 0)));
        ActionResolver.parse("Choose 1 Forward you control. Return it to its owner's hand.",
                makeSummon("Retreat", "Wind", 1, "")).accept(p1);
    }

    @Test
    void thePayoffGoesOnTheStackOnceThePriceIsPaid() {
        MainWindow mw = new MainWindow();
        CardData martyr = martyrArrives(mw, MARTYR_WHEN);
        CardData theirs = mw.p1ForwardCards.get(0);

        mw.resolveTopOfStack();

        assertTrue(mw.gameState.getP2BreakZone().contains(martyr), "the price is paid as the ability resolves");
        assertEquals(1, mw.gameState.stackSize(), "and the payoff is its own entry");
        StackEntry payoff = mw.gameState.peekStack();
        assertTrue(payoff.autoAbility().isWhenYouDoSo());
        assertSame(martyr, payoff.source(), "with the source of the ability that made it");
        assertFalse(payoff.isP1());
        assertEquals(List.of(fwd(true, 0)), payoff.preSelectedTargets(), "having chosen as it went on");
        assertEquals(0, mw.p1ForwardDamage.get(0), "nothing dealt yet");

        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP1BreakZone().contains(theirs), "9000 to the 7000 Forward");
        assertTrue(mw.whenYouDoSoPayoffs.isEmpty(), "and what resolved it goes with the entry");
    }

    @Test
    void aResponseBetweenThePriceAndThePayoffCanAnswerIt() {
        MainWindow mw = new MainWindow();
        CardData martyr = martyrArrives(mw, MARTYR_WHEN);
        CardData theirs = mw.p1ForwardCards.get(0);
        mw.resolveTopOfStack();

        p1ReturnsItsForward(mw);   // in the window the payoff's own entry opens
        mw.resolveTopOfStack();

        assertTrue(mw.gameState.getP1Hand().contains(theirs), "saved: the payoff's target has left the field");
        assertTrue(mw.gameState.getP2BreakZone().contains(martyr), "and the price stays paid");
        assertTrue(mw.gameState.getStack().isEmpty());
    }

    @Test
    void ifYouDoSoResolvesAsPartOfTheSameEffect() {
        MainWindow mw = new MainWindow();
        martyrArrives(mw, MARTYR_WHEN.replace("When you do so", "If you do so"));
        CardData theirs = mw.p1ForwardCards.get(0);

        mw.resolveTopOfStack();

        assertTrue(mw.gameState.getP1BreakZone().contains(theirs), "the payoff resolved with the price");
        assertTrue(mw.gameState.getStack().isEmpty(), "and was never an entry of its own");
    }

    @Test
    void theSequencesPayoffChoosesItsTargetsOnlyOnceThePriceIsPaid() {
        // Through parse() rather than an executor. The first "choose" in the text is the payoff's,
        // and it used to be answered as the parent went on the Stack.
        String text = "When Terra enters the field, dull active Terra. When you do so, choose 1 Forward "
                + "opponent controls. Deal it 8000 damage.";
        MainWindow mw = new MainWindow();
        CardData terra = arrivesOverAP1Forward(mw, "Terra", text);
        CardData theirs = mw.p1ForwardCards.get(0);
        assertNull(AutoAbilityTriggers.inlineShapeOf(terra.autoAbilities().get(0).effectText()));
        assertNull(mw.gameState.peekStack().preSelectedTargets(), "the parent chose nothing for the payoff");

        mw.resolveTopOfStack();
        assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "the price");
        assertTrue(mw.gameState.peekStack().autoAbility().isWhenYouDoSo());
        assertEquals(List.of(fwd(true, 0)), mw.gameState.peekStack().preSelectedTargets(), "the payoff did, going on");

        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP1BreakZone().contains(theirs));
    }

    @Test
    void cyanGainsTheCrystalsHerPaymentBoughtFromThePayoffsOwnEntry() {
        // 21-004L: "you may pay 《X》. When you do so, gain 《C》 for each CP paid as X." X travels on
        // the payoff's entry. The AI buys X with every Backup it can spare: here, its one.
        MainWindow mw = new MainWindow();
        mw.opponent = new ComputerPlayer(mw);
        CardData backup = makePlainBackup("Payer", "Water", 2);
        mw.gameState.getIdentity().put(backup, false);
        mw.placeP2CardInFirstBackupSlot(backup);
        mw.p2BackupStates[0] = CardState.ACTIVE;
        CardData cyan = makeForwardWithText("Cyan", "Water", 3, 7000, "When Cyan enters the field, you may pay 《X》. "
                + "When you do so, gain 《C》 for each CP paid as X. The maximum you can pay for 《X》 is 5.");
        placeP2Forward(mw, cyan);
        int crystalsBefore = mw.gameState.getP2Crystals();

        mw.resolveTopOfStack();
        assertEquals(CardState.DULL, mw.p2BackupStates[0], "1 CP paid as X");
        assertEquals(crystalsBefore, mw.gameState.getP2Crystals(), "nothing gained yet");
        assertEquals(1, mw.gameState.peekStack().xValue(), "X rides on the payoff");

        mw.resolveTopOfStack();
        assertEquals(crystalsBefore + 1, mw.gameState.getP2Crystals());
    }

    @Test
    void cyanGainsNoMoreThanFiveCrystalsHoweverMuchCpIsProducedForX() {
        // 21-004L: "The maximum you can pay for 《X》 is 5." Any amount of CP may be produced, and what
        // is not spent is lost (11.2.2.3.1): 3 Backups and 2 discards make 7 CP and buy X = 5. A
        // remote seat's answer never passes the payment dialog's cap, so the clamp at resolution is
        // all that holds it here.
        MainWindow mw = new MainWindow();
        RemoteOpponent remote = seatAgainstRemote(mw);
        for (int i = 0; i < 3; i++) {
            CardData backup = makePlainBackup("Payer " + i, "Water", 2);
            mw.gameState.getIdentity().put(backup, false);
            mw.p2BackupCards[i]  = backup;
            mw.p2BackupStates[i] = CardState.ACTIVE;
        }
        inP2Hand(mw, makeForward("First", "Fire", 2, 5000));
        inP2Hand(mw, makeForward("Second", "Fire", 2, 5000));
        remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.MAY, List.of(1)));
        remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CP_PAYMENT, List.of(3, 0, 1, 2, 0, 1)));
        CardData cyan = makeForwardWithText("Cyan", "Water", 3, 7000, "When Cyan enters the field, you may pay 《X》. "
                + "When you do so, gain 《C》 for each CP paid as X. The maximum you can pay for 《X》 is 5.");
        placeP2Forward(mw, cyan);
        int crystalsBefore = mw.gameState.getP2Crystals();

        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP2Hand().isEmpty(), "both cards were discarded for CP");
        assertEquals(5, mw.gameState.peekStack().xValue(), "7 CP produced, 5 of them paid as X");

        mw.resolveTopOfStack();
        assertEquals(crystalsBefore + 5, mw.gameState.getP2Crystals());
    }

    @Test
    void kolkaDealsThePowerOfTheForwardHerPriceDiscardedNotOfOneDiscardedSince() {
        // 18-057C: "discard 1 Forward. When you do so, … damage equal to the discarded Forward's
        // power." A discard made in the window before the payoff resolves records over the same
        // fields, so the payoff holds what its own price recorded.
        MainWindow mw = new MainWindow();
        CardData heavy = makeForward("Heavy", "Earth", 4, 8000);
        mw.gameState.getIdentity().put(heavy, false);
        mw.gameState.getP2Hand().add(heavy);
        placeP1Forward(mw, makeForward("Theirs", "Water", 5, 10000));
        // 8000 breaks nothing here, so the CPU would decline the offer; this is about what the
        // payoff reads, not about that choice.
        boolean wasTakingEveryOffer = CPUOptional.acceptsEveryOffer;
        CPUOptional.acceptsEveryOffer = true;
        try {
            placeP2Forward(mw, makeForwardWithText("Kolka", "Earth", 2, 5000, "When Kolka enters the field, you may "
                    + "discard 1 Forward. When you do so, choose 1 Forward opponent controls. Deal it damage equal to "
                    + "the discarded Forward's power."));
        } finally {
            CPUOptional.acceptsEveryOffer = wasTakingEveryOffer;
        }

        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP2BreakZone().contains(heavy), "the price");
        CardData light = makeForward("Light", "Earth", 1, 1000);
        mw.gameState.getIdentity().put(light, false);
        mw.gameState.getP2Hand().add(light);
        ActionResolver.parse("Discard 1 Forward.", makeSummon("Toss", "Earth", 1, "")).accept(mw.buildGameContext(false));
        assertTrue(mw.gameState.getP2BreakZone().contains(light), "the discard in between");

        mw.resolveTopOfStack();
        assertEquals(8000, (int) mw.p1ForwardDamage.get(0), "Heavy's power, not Light's");
    }

    @Test
    void miraBreaksTheArrivingForwardFromItsOwnEntry() {
        // 20-102L: "you may pay 《1》 and discard 1 Monster. When you do so, break that Forward." The
        // CP and the discard are both the price; "that Forward" is the one whose arrival fired her,
        // which the payoff's entry carries rather than choosing anew.
        MainWindow mw = new MainWindow();
        CardData backup = makePlainBackup("Payer", "Wind", 2);
        mw.gameState.getIdentity().put(backup, false);
        mw.placeP2CardInFirstBackupSlot(backup);
        mw.p2BackupStates[0] = CardState.ACTIVE;
        CardData monster = makeMonsterWithText("Bomb", "Wind", "");
        mw.gameState.getIdentity().put(monster, false);
        mw.gameState.getP2Hand().add(monster);
        mw.suppressAutoAbilityForNextCards = 1;
        placeP2Forward(mw, makeForwardWithText("Mira", "Wind", 2, 5000, "When an opponent's Forward enters the "
                + "field, you may pay 《1》 and discard 1 Monster. When you do so, break that Forward."));
        CardData arriving = makeForward("Arriving", "Fire", 3, 7000);
        placeP1Forward(mw, arriving);
        assertEquals(1, mw.gameState.stackSize(), "Mira's watcher");

        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP2BreakZone().contains(monster), "the Monster went with the CP");
        assertTrue(mw.p1ForwardCards.contains(arriving), "not broken yet");
        assertEquals(List.of(fwd(true, 0)), mw.gameState.peekStack().preSelectedTargets(), "aimed at the arrival");

        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP1BreakZone().contains(arriving));
    }

    @Test
    void tamasCancelStillLandsInsideTheChoiceThatFiredIt() {
        // 18-059R: "When a Forward you control is chosen by your opponent's Summon or ability, you
        // may put Tama into the Break Zone. When you do so, cancel its effect." The trigger resolves
        // inside the selection that fired it, so the cancel has to land there too. On the Stack it
        // would resolve after the Summon had dealt its damage.
        MainWindow mw = new MainWindow();
        CardData tama = makeForwardWithText("Tama", "Water", 2, 3000, "When a Forward you control is chosen by "
                + "your opponent's Summon or ability, you may put Tama into the Break Zone. When you do so, cancel "
                + "its effect.");
        placeP2Forward(mw, tama);
        CardData ally = makeForward("Ally", "Water", 3, 7000);
        placeP2Forward(mw, ally);
        // Of cost 3 or more: Ally is the one eligible target, so no dialog is needed.
        String text = "Choose 1 Forward of cost 3 or more opponent controls. Deal it 5000 damage.";
        CardData summon = makeSummon("Bolt", "Lightning", 3, text);
        mw.currentSummonSource = summon;
        mw.currentSummonSourceIsP1 = true;
        mw.currentResolutionIsSummon = true;
        try {
            ActionResolver.parse(text, summon).accept(mw.buildGameContext(true));
        } finally {
            mw.currentSummonSource = null;
            mw.currentResolutionIsSummon = false;
        }

        assertTrue(mw.gameState.getP2BreakZone().contains(tama), "Tama paid");
        assertEquals(0, (int) mw.p2ForwardDamage.get(mw.p2ForwardCards.indexOf(ally)), "and the 5000 was cancelled");
        assertTrue(mw.gameState.getStack().isEmpty(), "with no payoff left waiting on the Stack");
    }

    // =========================================================================================
    // A select Summon declares its option as it is cast (rule 11.3.4), and the targets it chooses
    // then are that option's. Read off the whole menu instead, the first "choose" inside it was
    // answered whichever option was taken — 51 of the corpus's 54 select Summons — and the option
    // picked at resolution consumed those targets as its own.
    // =========================================================================================

    private static final String TWO_CHOICE_SELECT = "Select 1 of the 2 following actions. \"Choose 1 Forward of "
            + "cost 2 or less. Deal it 5000 damage.\" \"Choose 1 dull Forward. Deal it 7000 damage.\"";

    @Test
    void aSelectSummonChoosesTheTargetsOfTheOptionItDeclares() {
        // Nothing of P1's costs 2 or less, so the CPU declares the second option. The first one's
        // "Forward of cost 2 or less" names no side and reaches P2's own Ally — the target a read
        // of the whole menu would have taken, and the 7000 would have landed on it.
        MainWindow mw = new MainWindow();
        CardData ally = makeForward("Ally", "Fire", 2, 9000);
        CardData dull = makeForward("Dull", "Water", 5, 7000);
        placeP2Forward(mw, ally);
        placeP1Forward(mw, dull);
        mw.p1ForwardStates.set(0, CardState.DULL);
        CardData bolt = makeSummon("Bolt", "Lightning", 3, TWO_CHOICE_SELECT);
        mw.gameState.getIdentity().put(bolt, false);

        mw.showSummonOnStack(bolt, false);

        StackEntry e = mw.gameState.peekStack();
        assertEquals(List.of("Choose 1 dull Forward. Deal it 7000 damage."), mw.declaredSelectActions.get(e),
                "declared as it was cast");
        assertEquals(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)), e.preSelectedTargets());
        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP1BreakZone().contains(dull));
        assertEquals(0, mw.p2ForwardDamage.get(0), "the Ally is untouched");
    }

    @Test
    void aSelectActionAbilityChoosesTheTargetsOfTheOptionItDeclares() {
        // The same board and menu as the Summon above, used as an action ability: its option is
        // declared as it is used (rule 11.6.6), and the targets are that option's.
        MainWindow mw = new MainWindow();
        CardData user = makeForwardWithText("Shout", "Fire", 3, 5000, "《Dull》: " + TWO_CHOICE_SELECT);
        CardData ally = makeForward("Ally", "Fire", 2, 9000);
        CardData dull = makeForward("Dull", "Water", 5, 7000);
        placeP2Forward(mw, user);
        placeP2Forward(mw, ally);
        placeP1Forward(mw, dull);
        mw.p1ForwardStates.set(0, CardState.DULL);

        assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user,
                () -> mw.p2ForwardStates.set(0, CardState.DULL), new ArrayList<>(), new ArrayList<>(), 0));

        StackEntry e = mw.gameState.peekStack();
        assertEquals(List.of("Choose 1 dull Forward. Deal it 7000 damage."), mw.declaredSelectActions.get(e),
                "declared as it was used");
        assertEquals(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)), e.preSelectedTargets());
        mw.resolveTopOfStack();
        assertTrue(mw.gameState.getP1BreakZone().contains(dull));
        assertEquals(0, mw.p2ForwardDamage.get(mw.p2ForwardCards.indexOf(ally)), "the Ally is untouched");
    }

    // =========================================================================================
    // Onion Knight 1-181H: "Haste / 《1》《Dull》, return Onion Knight to its owner's hand: You may
    // play 1 Card Name Onion Knight from your hand onto the field. You can only use this ability
    // during your turn." The AI used it on every pass through its main phase: once returned, the
    // only Onion Knight in hand was the source itself, which the AI's first-eligible pick played
    // straight back, active with Haste, for 1 CP a time until it ran out. Used proactively it is a
    // swap, worth only an Onion Knight dearer than its 2 + 1 — and the pick takes the dearest.
    // =========================================================================================

    private static final String ONION_KNIGHT_SWAP_TEXT = "Haste[[br]] 《1》《Dull》, return Onion Knight to its"
            + " owner's hand: You may play 1 Card Name Onion Knight from your hand onto the field. You can"
            + " only use this ability during your turn.";

    private static CardData makeSwapOnionKnight() {
        return makeForwardWithText("Onion Knight", "Light", 2, 5000, ONION_KNIGHT_SWAP_TEXT);
    }

    /** Whether the AI holds 1-181H's swap with P2 holding {@code hand}. */
    private static boolean aiHoldsOnionKnightSwap(CardData... hand) {
        MainWindow mw = new MainWindow();
        CardData knight = makeSwapOnionKnight();
        placeP2Forward(mw, knight);
        for (CardData c : hand) mw.gameState.getP2Hand().add(c);
        return new ComputerPlayer(mw).p2ShouldHoldSelfBounceSwap(knight.actionAbilities().get(0), knight);
    }

    @Test
    void aiHoldsOnionKnightsSwapWithNoOtherOnionKnightInHand() {
        assertTrue(aiHoldsOnionKnightSwap());
    }

    @Test
    void aiHoldsOnionKnightsSwapForASecondCopyOfItself() {
        assertTrue(aiHoldsOnionKnightSwap(makeSwapOnionKnight()), "trading a 2 for a 2 gains nothing");
    }

    @Test
    void aiHoldsOnionKnightsSwapForAThreeCostOnionKnight() {
        assertTrue(aiHoldsOnionKnightSwap(makeForward("Onion Knight", "Lightning", 3, 6000)),
                "3 is no more than the 2 + 1 the swap spends");
    }

    @Test
    void aiHoldsOnionKnightsSwapForADearCardThatIsNoOnionKnight() {
        assertTrue(aiHoldsOnionKnightSwap(makeForward("Bruiser", "Fire", 5, 9000)), "the play is Card Name Onion Knight");
    }

    @Test
    void aiUsesOnionKnightsSwapForAFourCostOnionKnight() {
        assertFalse(aiHoldsOnionKnightSwap(makeForward("Onion Knight", "Wind", 4, 8000)));
    }

    @Test
    void aiPlaysTheDearestCardAPlayFromHandAllowsIt() {
        MainWindow mw = new MainWindow();
        CardData source = makeSwapOnionKnight();
        CardData cheap  = makeSwapOnionKnight();
        CardData dear   = makeForward("Onion Knight", "Wind", 4, 8000);
        mw.gameState.getP2Hand().add(cheap);
        mw.gameState.getP2Hand().add(dear);

        ActionResolver.parse("You may play 1 Card Name Onion Knight from your hand onto the field.", source)
                .accept(mw.buildGameContext(false));

        assertTrue(mw.p2ForwardCards.contains(dear), "the 4-cost Onion Knight, not the first one in hand");
        assertEquals(List.of(cheap), mw.gameState.getP2Hand());
    }

    // --- A Stack entry's targets follow the cards they chose, not the slots --------------------

    /** P1's Bolt on the Stack, aimed at P2's Forward slot {@code idx}; nothing resolved yet. */
    private static StackEntry p1BoltAt(MainWindow mw, int idx, int damage) {
        CardData bolt = makeSummon("Bolt", "Fire", 2, "Choose 1 Forward. Deal it " + damage + " damage.");
        mw.gameState.getIdentity().put(bolt, true);
        mw.pushSummonOnStack(bolt, true, 0, 0, false,
                List.of(new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD)), true);
        return mw.gameState.peekStack();
    }

    @Test
    void aStackTargetFollowsItsCardWhenAnEarlierSlotEmpties() {
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("First", "Wind", 3, 7000));
        CardData second = makeForward("Second", "Wind", 3, 7000);
        placeP2Forward(mw, second);
        StackEntry bolt = p1BoltAt(mw, 1, 5000);

        mw.breakFieldCard(false, ForwardTarget.CardZone.FORWARD, 0);

        assertEquals(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), mw.liveTargets(bolt),
                "Second slid down to slot 0, and the target went with it");
    }

    @Test
    void aStackTargetThatLeftTheFieldHitsNothingInItsOldSlot() {
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("First", "Wind", 3, 7000));
        CardData second = makeForward("Second", "Wind", 3, 7000);
        placeP2Forward(mw, second);
        StackEntry bolt = p1BoltAt(mw, 0, 5000);

        mw.breakFieldCard(false, ForwardTarget.CardZone.FORWARD, 0);
        assertEquals(List.of(), mw.liveTargets(bolt), "the chosen Forward is gone, so nothing is chosen");
        mw.showStackWindow();

        assertEquals(0, mw.gameState.stackSize());
        assertEquals(0, mw.p2ForwardDamage.get(0), "Second, now in slot 0, was never chosen and takes nothing");
    }

    // --- The AI saves its Onion Knight from a Stack effect that would break it -------------------

    /**
     * P2's turn: its Onion Knight 1-181H active in Forward slot 0 beside an Ally, an active Backup
     * to pay the 《1》, and {@code hand} in hand; P1 then aims a Bolt of {@code damage} at the Knight.
     */
    private static MainWindow boltAimedAtP2OnionKnight(boolean p2sTurn, int damage, CardData... hand) {
        MainWindow mw = new MainWindow();
        mw.opponent = new ComputerPlayer(mw);
        mw.gameState.startFirstTurn(p2sTurn ? GameState.Player.P2 : GameState.Player.P1);
        while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
        placeP2Forward(mw, makeSwapOnionKnight());
        // On the field since an earlier turn, so its 《Dull》 is payable — the factory reads no Haste.
        mw.p2ForwardPlayedOnTurn.set(0, 0);
        placeP2Forward(mw, makeForward("Ally", "Wind", 3, 8000));
        mw.p2BackupCards[0]  = makePlainBackup("Backup", "Light", 2);
        mw.p2BackupStates[0] = CardState.ACTIVE;
        for (CardData c : hand) mw.gameState.getP2Hand().add(c);
        p1BoltAt(mw, 0, damage);
        mw.showStackWindow();
        return mw;
    }

    @Test
    void aiSavesItsOnionKnightFromALethalSummonOnItsOwnTurn() {
        CardData dear = makeForward("Onion Knight", "Wind", 4, 8000);
        MainWindow mw = boltAimedAtP2OnionKnight(true, 5000, dear);

        assertEquals(2, mw.gameState.stackSize(), "its ability went on top of the Bolt, which still waits");
        assertTrue(mw.gameState.getP2Hand().stream().anyMatch(c -> c.name().equals("Onion Knight") && c.cost() == 2),
                "the Knight returned to hand as the cost");

        mw.passStackPriority();   // P1 passes on the Knight's ability; the Bolt follows

        assertEquals(0, mw.gameState.stackSize());
        assertTrue(mw.p2ForwardCards.contains(dear), "the ability played the 4-cost Onion Knight");
        for (int i = 0; i < mw.p2ForwardCards.size(); i++)
            assertEquals(0, mw.p2ForwardDamage.get(i), "the Bolt's Forward is gone, so it hits no one");
    }

    @Test
    void aiLetsANonLethalSummonResolveOnItsOnionKnight() {
        MainWindow mw = boltAimedAtP2OnionKnight(true, 3000);
        assertEquals(0, mw.gameState.stackSize(), "3000 does not break a 5000 Knight, so no response");
        assertEquals(3000, mw.p2ForwardDamage.get(0));
    }

    @Test
    void aiCannotSaveItsOnionKnightOnItsOpponentsTurn() {
        MainWindow mw = boltAimedAtP2OnionKnight(false, 5000);
        assertEquals(0, mw.gameState.stackSize(), "\"only during your turn\"");
        assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c.name().equals("Onion Knight")));
    }

    // =========================================================================================
    // Black Mage 27-097C: "When Black Mage enters the field, your opponent selects 1 Forward of
    // cost 2 or less they control. Put it into the Break Zone. If you control a Multi-Element
    // Forward, your opponent selects 1 Forward of cost 4 or less they control instead. Put it into
    // the Break Zone." — the "instead" clause replaces the whole base effect (it does not stack),
    // so exactly one of the two cost thresholds applies.
    // =========================================================================================

    private static final String BLACK_MAGE_TEXT =
            "When Black Mage enters the field, your opponent selects 1 Forward of cost 2 or less they control. "
            + "Put it into the Break Zone. If you control a Multi-Element Forward, your opponent selects 1 Forward "
            + "of cost 4 or less they control instead. Put it into the Break Zone.";

    private static CardData makeBlackMage() {
        return new CardData(null, "Black Mage", "Water", 3, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(BLACK_MAGE_TEXT),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, BLACK_MAGE_TEXT);
    }

    @Test
    void blackMageParsesAsEntersFieldTriggerWithControlGatedUpgrade() {
        CardData blackMage = makeBlackMage();
        List<AutoAbility> autos = blackMage.autoAbilities();
        assertEquals(1, autos.size(), "Black Mage has one auto-ability");
        AutoAbility fa = autos.get(0);
        assertEquals("enters the field", fa.trigger());
        assertEquals("Black Mage", fa.triggerCard());
        assertNotNull(ActionResolver.parse(fa.effectText(), blackMage),
                "the cost-gated opponent-break effect with its 'instead' upgrade should parse");
    }

    /**
     * Drives the parsed ETF effect against a P1-activated context. P2 controls a single Forward of
     * {@code oppForwardCost}; P1 additionally controls a Multi-Element Forward when
     * {@code withMultiElement} is set. With one eligible target the selection resolves without a
     * dialog, so the cost filter alone decides whether anything is broken.
     */
    private static MainWindow runBlackMageEffect(int oppForwardCost, boolean withMultiElement) {
        MainWindow mw = new MainWindow();
        CardData blackMage = makeBlackMage();
        mw.gameState.getIdentity().put(blackMage, true);        // Black Mage owned/controlled by P1

        if (withMultiElement) {
            CardData multi = makeForward("Multi Forward", "Fire/Water", 3, 5000);
            mw.gameState.getIdentity().put(multi, true);
            mw.placeCardInForwardZone(multi);                   // P1 idx 0
        }

        CardData oppForward = makeForward("Opp Forward", "Fire", oppForwardCost, 5000);
        mw.gameState.getIdentity().put(oppForward, false);
        mw.placeP2CardInForwardZone(oppForward);                // P2 idx 0

        GameContext ctx = mw.buildGameContext(true);            // P1 activates (opponent = P2)
        AutoAbility fa = blackMage.autoAbilities().get(0);
        ActionResolver.parse(fa.effectText(), blackMage).accept(ctx);
        return mw;
    }

    @Test
    void blackMageBreaksCheapForwardWithoutMultiElement() {
        MainWindow mw = runBlackMageEffect(2, false);
        assertTrue(mw.p2ForwardCards.isEmpty(), "the cost 2 Forward is within the base threshold");
        assertEquals(1, mw.gameState.getP2BreakZone().size(),
                "the opponent's Forward should be in their Break Zone");
    }

    @Test
    void blackMageSparesExpensiveForwardWithoutMultiElement() {
        MainWindow mw = runBlackMageEffect(4, false);
        assertEquals(1, mw.p2ForwardCards.size(),
                "cost 4 exceeds the base threshold of 2 — the Forward should remain");
        assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "nothing should be put into the Break Zone");
    }

    @Test
    void blackMageBreaksExpensiveForwardWithMultiElement() {
        MainWindow mw = runBlackMageEffect(4, true);
        assertTrue(mw.p2ForwardCards.isEmpty(),
                "the Multi-Element upgrade raises the threshold to cost 4");
        assertEquals(1, mw.gameState.getP2BreakZone().size(),
                "the opponent's Forward should be in their Break Zone");
    }

    // =========================================================================================
    // Physalis: "When Physalis enters the field or attacks, if your opponent has 3 cards or less
    // in their hand, select 1 of the 2 following actions. If your opponent has no cards in their
    // hand, select up to 2 of the 2 following actions instead. "Choose 1 Character. Dull it and
    // Freeze it." "Draw 1 card."" plus a "《S》《Ice》《Ice》: Choose 1 Forward. Deal it 10000 damage.
    // That Forward's controller discards 1 card." special ability.
    //
    // Three things had to be wired up:
    //  1) The "Dull it and Freeze it" quoted sub-action used to collide with ACTION_ABILITY_PATTERN
    //     (the case-insensitive bare-name dull-cost branch matched the pronoun "it" and its "and …"
    //     continuation devoured the following [[s]] ability's name and 《S》 cost).
    //  2) The base gate — the modal must only fire when the opponent has ≤ 3 cards in hand.
    //  3) The empty-hand upgrade — with an empty opponent hand the player selects up to 2 (not 1).
    // =========================================================================================

    private static final String PHYSALIS_TEXT =
            "When Physalis enters the field or attacks, if your opponent has 3 cards or less in their hand, "
            + "select 1 of the 2 following actions. If your opponent has no cards in their hand, select up to 2 "
            + "of the 2 following actions instead. \"Choose 1 Character. Dull it and Freeze it.\" \"Draw 1 card.\"[[br]]   "
            + "[[s]]Premium Physalis Bullet [[/]]《S》《Ice》《Ice》: Choose 1 Forward. "
            + "Deal it 10000 damage. That Forward's controller discards 1 card from their hand.";

    @Test
    void physalisParsesModalAutoAbilityAndSpecialAbilityWithoutCollision() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(PHYSALIS_TEXT);
        assertEquals(1, autos.size(), "one auto-ability (the modal ETF/attack trigger)");
        AutoAbility fa = autos.get(0);
        assertEquals("enters the field or attacks", fa.trigger());
        assertEquals("Physalis", fa.triggerCard());
        assertNotNull(ActionResolver.parse(fa.effectText(), null), "the modal effect should parse");

        // The [[s]] special ability must survive parsing alongside the "Dull it and Freeze it" quote.
        List<ActionAbility> actions = CardData.parseActionAbilities(PHYSALIS_TEXT);
        assertEquals(1, actions.size(), "one action ability (the S ability)");
        ActionAbility s = actions.get(0);
        assertEquals("Premium Physalis Bullet", s.abilityName());
        assertTrue(s.isSpecial(), "the 《S》 cost must mark it Special");
        assertEquals(List.of("Ice", "Ice"), s.cpCost());
    }

    @Test
    void physalisSelectsOneNormallyButUpToTwoWhenOpponentHandEmpty() {
        String effect = CardData.parseAutoAbilities(PHYSALIS_TEXT).get(0).effectText();
        Consumer<GameContext> fn = ActionResolver.parse(effect, null);
        assertNotNull(fn);

        // Opponent has cards (2): base modal — select exactly 1.
        GameContext some = mock(GameContext.class);
        when(some.opponentHandSize()).thenReturn(2);
        fn.accept(some);
        verify(some).chooseActions(any(), any(), eq(1), eq(false));

        // Opponent hand empty: upgrade — select up to 2.
        GameContext empty = mock(GameContext.class);
        when(empty.opponentHandSize()).thenReturn(0);
        fn.accept(empty);
        verify(empty).chooseActions(any(), any(), eq(2), eq(true));
    }

    @Test
    void physalisBaseGateChecksOpponentHandSize() throws Exception {
        MainWindow mw = new MainWindow();
        java.lang.reflect.Method check = AutoAbilityTriggers.class
                .getDeclaredMethod("checkAutoAbilityCondition", String.class, boolean.class);
        check.setAccessible(true);
        String cond = "your opponent has 3 cards or less in their hand";

        // P1 owns the ability → opponent is P2.
        setHandSize(mw, false, 3);
        assertEquals(true,  check.invoke(mw.autoAbilityTriggers, cond, true), "3 ≤ 3 — condition met");
        setHandSize(mw, false, 4);
        assertEquals(false, check.invoke(mw.autoAbilityTriggers, cond, true), "4 > 3 — condition fails");
        setHandSize(mw, false, 0);
        assertEquals(true,  check.invoke(mw.autoAbilityTriggers, cond, true), "empty hand — condition met");
    }

    /** Sets the given player's hand to exactly {@code n} filler cards. */
    private static void setHandSize(MainWindow mw, boolean isP1, int n) {
        List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
        hand.clear();
        for (int i = 0; i < n; i++) hand.add(makeForward("Filler " + i, "Ice", 1, 1000));
    }

    // =========================================================================================
    // Mog (VI) 9-117C "Dusk Requiem" (《S》《Water》《Water》《Dull》): "Choose 1 Forward. Reveal the top
    // card of your deck. If the revealed card's CP cost is an even number, return chosen Forward to
    // its owner's hand … If … odd …, deal the chosen Forward 4000 damage, dull it and Freeze it …"
    //
    // Guards two bugs that broke this wired-up ability:
    //  1) The preceding "…leaves the field, discard 2 cards from your hand." auto-ability let the
    //     discard-cost group of ACTION_ABILITY_PATTERN run across the [[br]][[s]] markup to the S
    //     ability's colon, swallowing its name and 《S》 cost (name lost, isSpecial cleared).
    //  2) The dedicated reveal-cost-parity parser sat AFTER tryParseChooseCharacter in the parse
    //     chain, so the generic ChooseCharacter parser claimed the effect and only partially
    //     handled it — the parity branch has to be tried first.
    // =========================================================================================


    @Test
    void mogViDuskRequiemKeepsSpecialIdentityAndRoutesToParityParser() {
        List<ActionAbility> actions = CardData.parseActionAbilities(MOG_VI_TEXT);
        assertEquals(1, actions.size(), "one action ability (the S ability)");
        ActionAbility s = actions.get(0);

        // (1) The [[s]] identity must survive the neighbouring discard-cost auto-ability.
        assertEquals("Dusk Requiem", s.abilityName());
        assertTrue(s.isSpecial(), "《S》 must mark it Special");
        assertTrue(s.requiresDull(), "《Dull》 is part of the cost");
        assertEquals(List.of("Water", "Water"), s.cpCost());

        // (2) The effect must reach the dedicated reveal-cost-parity parser, not generic ChooseCharacter.
        assertEquals("ChooseFwdRevealCostParity",
                ActionResolver.matchedPatternName(s.effectText(), null));
        assertNotNull(ActionResolver.parse(s.effectText(), null));
    }

    // =========================================================================================
    // Ability-granting cards. These grant a quoted "《cost》: effect" ability to a chosen Forward.
    // The quoted grant used to (a) truncate the ETB auto-ability effect at the 《cost》: inside the
    // quote and (b) be mis-parsed as the granting card's OWN action ability. Now the grant text is
    // captured whole, the card exposes no spurious own-abilities, and the grant is applied.
    //   • Machinist 12-057C — grants an EOT ability to up to 2 Forwards.
    //   • Medusa 22-034H     — places a Petrification Counter (drives a cannot-attack/block
    //                          restriction + a "《5》: remove counters" ability off the counter).
    //   • Innocence 13-137S  — a Break-Zone-gated SELF grant; must stay intact (regression guard).
    // =========================================================================================

    private static final String MACHINIST_TEXT =
            "When Machinist enters the field, choose up to 2 Forwards. Until the end of the turn, "
            + "they gain \"《Dull》: Choose 1 Forward. Deal it 4000 damage.\"";
    private static final String MEDUSA_TEXT =
            "When Medusa enters the field, choose 1 Forward. Place 1 Petrification Counter on it and it gains "
            + "\"If a Petrification Counter is placed on this Forward, this Forward cannot attack or block.\" and "
            + "\"《5》: Remove all Petrification Counters from this Forward.\" (These effects do not end at the end of the turn.)";
    private static final String INNOCENCE_TEXT =
            "Brave[[br]]If you have a Card Name Innocence in your Break Zone, Innocence gains "
            + "\"《Fire》《Dull》: Choose 1 Forward. Deal it 10000 damage.\" and "
            + "\"《Ice》《Dull》: Your opponent discards 2 cards from their hand. You can only use this ability during your turn and only once per turn.\"";

    @Test
    void grantingCardsExposeNoOwnAbilitiesAndTheirEtbEffectsParse() {
        // Neither granting card should surface the quoted grant as its OWN action ability.
        assertTrue(CardData.parseActionAbilities(MACHINIST_TEXT).isEmpty(), "Machinist has no own action ability");
        assertTrue(CardData.parseActionAbilities(MEDUSA_TEXT).isEmpty(),    "Medusa has no own action ability");

        // The full ETB effect (grant text no longer truncated at the 《cost》: inside the quote) parses.
        String machEtb = CardData.parseAutoAbilities(MACHINIST_TEXT).get(0).effectText();
        assertEquals("ChooseForwardsGainAbilityEot", ActionResolver.matchedPatternName(machEtb, null));
        String medusaEtb = CardData.parseAutoAbilities(MEDUSA_TEXT).get(0).effectText();
        assertEquals("ChooseForwardPlacePetrification", ActionResolver.matchedPatternName(medusaEtb, null));

        // Innocence's Break-Zone-gated self-grant must remain two intact, gated action abilities.
        List<ActionAbility> inno = CardData.parseActionAbilities(INNOCENCE_TEXT);
        assertEquals(2, inno.size(), "Innocence keeps its two self-granted abilities");
        assertTrue(inno.stream().allMatch(a -> "Innocence".equalsIgnoreCase(a.ownBreakZoneNameRequired())),
                "both abilities stay gated on Innocence being in the Break Zone");
    }

    @Test
    void machinistGrantsEotAbilityToChosenForward() {
        MainWindow mw = new MainWindow();
        CardData machinist = makeForward("Machinist", "Fire", 2, 5000);
        CardData target    = makeForward("Target", "Ice", 3, 7000);
        mw.gameState.getIdentity().put(target, true);
        mw.placeCardInForwardZone(target);   // P1 idx 0

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
        String etb = CardData.parseAutoAbilities(MACHINIST_TEXT).get(0).effectText();
        ActionResolver.parse(etb, machinist).accept(ctx);

        List<ActionAbility> granted = mw.p1TempGrantedAbilities.get(target);
        assertNotNull(granted, "the chosen Forward should have a granted ability");
        assertEquals(1, granted.size());
        assertEquals("Choose 1 Forward. Deal it 4000 damage.", granted.get(0).effectText());
        assertTrue(granted.get(0).requiresDull(), "the granted ability keeps its 《Dull》 cost");
    }

    @Test
    void medusaPetrifiesForwardAndTheFiveCostAbilityRemovesIt() {
        MainWindow mw = new MainWindow();
        CardData medusa = makeForward("Medusa", "Earth", 4, 8000);
        CardData target = makeForward("Victim", "Fire", 3, 7000);
        mw.gameState.getIdentity().put(target, true);
        mw.placeCardInForwardZone(target);   // P1 idx 0

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
        String etb = CardData.parseAutoAbilities(MEDUSA_TEXT).get(0).effectText();
        ActionResolver.parse(etb, medusa).accept(ctx);

        assertEquals(1, mw.gameState.getCounters(target, "Petrification"), "target is petrified");
        assertTrue(mw.isFieldAbilityCannotAttackOrBlock(target, true),
                "a petrified Forward cannot attack or block");

        // The granted "《5》: Remove all Petrification Counters from this Forward." lifts it.
        ActionResolver.parse("Remove all Petrification Counters from this Forward.", target)
                .accept(mw.buildGameContext(true));
        assertEquals(0, mw.gameState.getCounters(target, "Petrification"), "counters removed");
        assertFalse(mw.isFieldAbilityCannotAttackOrBlock(target, true), "restriction lifted");
    }

    // =========================================================================================
    // Gippal (12-058C): "When a party you control attacks, all Forwards in that party gain +5000
    // power until the end of the turn."  The party-attack trigger must record the attacking party
    // and the followup must boost exactly those Forwards (not other Forwards on the field).
    // =========================================================================================

    private static final String GIPPAL_TEXT =
            "The Forwards forming a party you control gain Brave.[[br]]   "
            + "When a party you control attacks, all Forwards in that party gain +5000 power until the end of the turn.";

    private static CardData makeGippal(int power) {
        return new CardData(null, "Gippal", "Lightning", 5, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(GIPPAL_TEXT), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, GIPPAL_TEXT);
    }

    @Test
    void gippalPartyAttackBoostsAllPartyForwardsBy5000() {
        MainWindow mw = new MainWindow();
        CardData gippal = makeGippal(9000);
        CardData ally   = makeForward("Ally", "Lightning", 3, 7000);
        CardData bench  = makeForward("Bench", "Lightning", 2, 5000);
        mw.placeCardInForwardZone(gippal); // P1 idx 0
        mw.placeCardInForwardZone(ally);   // P1 idx 1
        mw.placeCardInForwardZone(bench);  // P1 idx 2

        // Gippal + Ally form a party and attack; Bench stays home. P1 acted, so the CPU has
        // priority and Gippal's auto-ability resolves off the stack immediately.
        List<CardData> party = List.of(gippal, ally);
        mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(true, party);

        // The attacking party is recorded, and every Forward in it gained +5000 power.
        assertEquals(party, mw.p1Turn.currentPartyAttackers);
        assertEquals(14000, mw.effectiveP1ForwardPower(0), "Gippal (in party) should be +5000");
        assertEquals(12000, mw.effectiveP1ForwardPower(1), "Ally (in party) should be +5000");
        assertEquals(5000,  mw.effectiveP1ForwardPower(2), "Bench (not in party) should be unchanged");
    }

    // =========================================================================================
    // Chocobo (9-050C): "When a Card Name Chocobo you control forms a party and attacks, all
    // Forwards in that party gain +1000 power until the end of the turn."  The "a Card Name X you
    // control" subject must resolve to a card-name party filter (partyCardName = "Chocobo") so the
    // followup fires only when a Chocobo is actually in the attacking party.
    // =========================================================================================

    private static final String CHOCOBO_TEXT =
            "When a Card Name Chocobo you control forms a party and attacks, all Forwards in that party gain +1000 power until the end of the turn.";

    private static CardData makeChocobo(int power) {
        return new CardData(null, "Chocobo", "Wind", 2, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(CHOCOBO_TEXT), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, CHOCOBO_TEXT);
    }

    @Test
    void chocoboPartyAttackFiresOnlyWhenAChocoboIsInTheParty() {
        // Positive: Chocobo + ally attack together — the Card-Name filter matches, both get +1000.
        MainWindow mw = new MainWindow();
        CardData chocobo = makeChocobo(3000);
        CardData ally    = makeForward("Ally", "Wind", 3, 7000);
        mw.placeCardInForwardZone(chocobo); // P1 idx 0
        mw.placeCardInForwardZone(ally);    // P1 idx 1
        mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(true, List.of(chocobo, ally));
        assertEquals(4000, mw.effectiveP1ForwardPower(0), "Chocobo (in party) should be +1000");
        assertEquals(8000, mw.effectiveP1ForwardPower(1), "Ally (in party) should be +1000");

        // Negative: two non-Chocobo Forwards attack while Chocobo sits out — filter fails, no boost.
        MainWindow mw2 = new MainWindow();
        CardData benched = makeChocobo(3000);
        CardData a1 = makeForward("A1", "Wind", 3, 7000);
        CardData a2 = makeForward("A2", "Wind", 3, 6000);
        mw2.placeCardInForwardZone(benched); // P1 idx 0 — owns the ability but does not attack
        mw2.placeCardInForwardZone(a1);      // P1 idx 1
        mw2.placeCardInForwardZone(a2);      // P1 idx 2
        mw2.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(true, List.of(a1, a2));
        assertEquals(7000, mw2.effectiveP1ForwardPower(1), "A1 unchanged — no Chocobo in the party");
        assertEquals(6000, mw2.effectiveP1ForwardPower(2), "A2 unchanged — no Chocobo in the party");
    }

    // =========================================================================================
    // "Cannot be returned to its owner's hand by your opponent's Summons or abilities" family:
    //   • Krile (6-071H)     — action ability followup granting EOT return protection
    //   • Gilgamesh (1-207S) — named permanent field ability
    //   • Ritz (4-072H)      — blanket "Characters you control" field ability
    //   • Black Tortoise l'Cie Gilgamesh (10-069R) — compound dull/return/BZ protection clauses
    //   • Exodus (11-070R)   — EX Burst single-target buff upgrading to all Forwards at 5+ damage
    //   • Asura (23-039R)    — activate-all + return/power-decrease protection grants
    // =========================================================================================


    private static final String KRILE_TEXT =
            "《Earth》《1》《Dull》: Choose 1 Forward you control. During this turn, it cannot be "
            + "returned to its owner's hand by your opponent's Summons or abilities.";

    @Test
    void krileFollowupGrantsReturnToHandProtectionUntilEot() {
        List<ActionAbility> abilities = CardData.parseActionAbilities(KRILE_TEXT);
        assertEquals(1, abilities.size());
        ActionAbility ability = abilities.get(0);
        assertTrue(ability.requiresDull());
        assertEquals(List.of("Earth", ""), ability.cpCost());

        Consumer<GameContext> fn = ActionResolver.parse(ability.effectText(), null);
        assertNotNull(fn, "Krile's followup should parse");

        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of(t));
        fn.accept(ctx);
        verify(ctx).boostTarget(t, 0,
                java.util.EnumSet.of(CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP));
    }

    private static final String GILGAMESH_TEXT =
            "Gilgamesh cannot be returned to its owner's hand by opponent's Summons or abilities.[[br]] "
            + "《Lightning》《Lightning》: Gilgamesh gains +1000 power until the end of the turn.";

    @Test
    void gilgameshNamedFieldAbilityBlocksOnlyOpponentReturnToHand() {
        CardData gilgamesh = makeForwardWithText("Gilgamesh", "Lightning", 4, 8000, GILGAMESH_TEXT);
        assertTrue(ActionResolver.hasCannotBeReturnedToHandByOppFieldAbility(gilgamesh, DMG_GATES_MET));

        MainWindow mw = new MainWindow();
        mw.gameState.getIdentity().put(gilgamesh, true);
        mw.placeCardInForwardZone(gilgamesh);

        // Opponent (P2) attempts the return — must be prevented.
        mw.buildGameContext(false).returnP1ForwardToHand(0);
        assertEquals(1, mw.p1ForwardCards.size(), "Gilgamesh must still be on the field");
        assertTrue(mw.gameState.getP1Hand().isEmpty());

        // The controller's own effect may still return it.
        mw.buildGameContext(true).returnP1ForwardToHand(0);
        assertTrue(mw.p1ForwardCards.isEmpty(), "own effects may return Gilgamesh to hand");
        assertEquals(1, mw.gameState.getP1Hand().size());
    }

    private static final String RITZ_TEXT =
            "Characters you control cannot be returned to their owner's hand by your opponent's "
            + "Summons or abilities. [[br]] If you control Card Name Shara, Ritz gains +2000 power.";

    @Test
    void ritzBlanketFieldAbilityProtectsAllOwnCharacters() {
        CardData ritz = makeForwardWithText("Ritz", "Wind", 4, 7000, RITZ_TEXT);
        assertTrue(ActionResolver.hasCharactersCannotBeReturnedFieldAbility(ritz));

        MainWindow mw = new MainWindow();
        CardData ally = makeForward("Ally", "Wind", 2, 5000);
        mw.gameState.getIdentity().put(ritz, true);
        mw.gameState.getIdentity().put(ally, true);
        mw.placeCardInForwardZone(ritz);   // P1 idx 0
        mw.placeCardInForwardZone(ally);   // P1 idx 1

        // Opponent cannot return the ally while Ritz is on the field.
        mw.buildGameContext(false).returnP1ForwardToHand(1);
        assertEquals(2, mw.p1ForwardCards.size(), "ally must still be on the field");

        // P2's own characters are unaffected by P1's Ritz.
        CardData oppFwd = makeForward("Opp Forward", "Fire", 2, 5000);
        mw.gameState.getIdentity().put(oppFwd, false);
        mw.placeP2CardInForwardZone(oppFwd);
        mw.buildGameContext(true).returnP2ForwardToHand(0);
        assertTrue(mw.p2ForwardCards.isEmpty(), "P1 may still return P2's characters");
    }

    private static final String BLACK_TORTOISE_TEXT =
            "Brave[[br]]   Black Tortoise l'Cie Gilgamesh cannot become dull by your opponent's "
            + "Summons or abilities, cannot be returned to its owner's hand by your opponent's Summons "
            + "or abilities, and cannot be put into the Break Zone by your opponent's Summons or "
            + "abilities (If Black Tortoise l'Cie Gilgamesh is broken, put it into the Break Zone).";

    @Test
    void blackTortoiseCompoundClausesSplitIntoIndividualFieldAbilities() {
        List<FieldAbility> fas = CardData.parseFieldAbilities(BLACK_TORTOISE_TEXT, "Forward");
        assertEquals(3, fas.size(), "the compound sentence must split into three individual clauses: " + fas);

        CardData tortoise = makeForwardWithText("Black Tortoise l'Cie Gilgamesh", "Earth", 5, 9000, BLACK_TORTOISE_TEXT);
        assertTrue(ActionResolver.hasCannotBeDulledByOppFieldAbility(tortoise, DMG_GATES_MET));
        assertTrue(ActionResolver.hasCannotBeReturnedToHandByOppFieldAbility(tortoise, DMG_GATES_MET));
        assertTrue(ActionResolver.hasCannotBePutIntoBzByOppFieldAbility(tortoise, DMG_GATES_MET));
    }

    // 8-006L Cloud: "choose 1 Forward opponent controls. Deal it 3000 damage and 1000 more damage
    // for each point of damage you have received." The multiplier was read off p1DamageCount(), so
    // when the AI cast it the scaling came from its opponent's damage zone — Cloud got stronger the
    // more damage the player it was attacking had taken.
    private static final String CLOUD_DAMAGE_SCALED =
            "Choose 1 Forward opponent controls. Deal it 3000 damage and 1000 more damage "
            + "for each point of damage you have received.";

    @Test
    void cloudScalesOffItsOwnControllersDamage() {
        Consumer<GameContext> fn = ActionResolver.parse(CLOUD_DAMAGE_SCALED, null);
        assertNotNull(fn);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        // The seat-relative accessor is what the effect must ask for. It is a default method, so a
        // mock intercepts it rather than delegating to p1DamageCount/p2DamageCount.
        when(ctx.selfDamageCount()).thenReturn(2);
        fn.accept(ctx);
        verify(ctx).damageTarget(t, 5000);   // 3000 + 1000×2
        verify(ctx).selfDamageCount();
        verify(ctx, never()).p1DamageCount();
    }

    // 1-113R Lightning: "Choose 1 Forward. Dull it or activate it. You can only use this ability
    // once per turn." The CPU spent it dulling a blocker with no attacker of its own on the board —
    // a cost paid for nothing, and against a Dadaluma that refused the dull outright.
    @Test
    void theOffensiveDullGuardRecognisesTheTogglesAndThePlainDull() {
        assertTrue(ActionResolver.isOffensiveDullEffect(
                "Choose 1 Forward. Dull it or activate it. You can only use this ability once per turn."),
                "the once-per-turn note is a usage restriction, not part of what the ability does");
        assertTrue(ActionResolver.isOffensiveDullEffect("Choose 1 Forward. Dull it."));
        assertTrue(ActionResolver.isOffensiveDullEffect("Choose 1 Forward opponent controls. Dull it."));
        assertTrue(ActionResolver.isDullOrActivateToggle(
                "Choose 1 Forward. Dull it or activate it. You can only use this ability once per turn."));
        assertFalse(ActionResolver.isDullOrActivateToggle("Choose 1 Forward. Dull it."));
    }

    @Test
    void theOffensiveDullGuardDoesNotClaimADullWithAnythingAttached() {
        // Anchored on purpose: "no attacker, so no point" reasons about a bare dull only. A dull
        // bundled with damage or a freeze is a different bargain, and skipping it on that reasoning
        // would have the CPU sitting on abilities that are worth using.
        assertFalse(ActionResolver.isOffensiveDullEffect("Choose 1 Forward. Dull it and deal it 3000 damage."));
        assertFalse(ActionResolver.isOffensiveDullEffect("Choose 1 Forward. Dull it and freeze it."));
        assertFalse(ActionResolver.isOffensiveDullEffect("Choose 1 Forward. Break it."));
        assertFalse(ActionResolver.isOffensiveDullEffect("Activate all the Forwards you control."));
        assertFalse(ActionResolver.isOffensiveDullEffect(null));
    }

    @Test
    void ungatedProtectionsDoNotNeedAnyDamageAtAll() {
        // The other side of the gate: a protection printed with no "Damage N --" prefix is live
        // from turn one, and threading a damage count through must not have made it conditional.
        CardData tortoise = makeForwardWithText("Black Tortoise l'Cie Gilgamesh", "Earth", 5, 9000, BLACK_TORTOISE_TEXT);
        assertTrue(ActionResolver.hasCannotBeDulledByOppFieldAbility(tortoise, 0));
        assertTrue(ActionResolver.hasCannotBeReturnedToHandByOppFieldAbility(tortoise, 0));
        assertTrue(ActionResolver.hasCannotBePutIntoBzByOppFieldAbility(tortoise, 0));
    }

    // 11-011R Dadaluma: "Damage 3 -- Dadaluma gains Brave and "Dadaluma cannot become dull by your
    // opponent's Summons or abilities."" The protection scans read effectText() alone and never
    // consulted the threshold the "Damage 3 --" prefix parses into, so the shield was permanent —
    // it turned away a dull on turn one, with the controller on no damage at all.
    private static final String DADALUMA_DULL_SHIELD_TEXT =
            "Damage 3 -- Dadaluma gains Brave and \"Dadaluma cannot become dull by your "
            + "opponent's Summons or abilities.\"";

    @Test
    void dadalumaDullShieldIsOffBelowItsDamageThreshold() {
        CardData dadaluma = makeForwardWithText("Dadaluma", "Fire", 4, 8000, DADALUMA_DULL_SHIELD_TEXT);
        assertFalse(ActionResolver.hasCannotBeDulledByOppFieldAbility(dadaluma, 0),
                "with no damage received the Damage 3 shield is not active");
        assertFalse(ActionResolver.hasCannotBeDulledByOppFieldAbility(dadaluma, 2),
                "and it is still not active one short of the threshold");
    }

    @Test
    void dadalumaDullShieldTurnsOnAtItsDamageThreshold() {
        CardData dadaluma = makeForwardWithText("Dadaluma", "Fire", 4, 8000, DADALUMA_DULL_SHIELD_TEXT);
        assertTrue(ActionResolver.hasCannotBeDulledByOppFieldAbility(dadaluma, 3),
                "at exactly 3 damage the shield is live");
        assertTrue(ActionResolver.hasCannotBeDulledByOppFieldAbility(dadaluma, 5),
                "and stays live above it");
    }

    @Test
    void theDamageGateReadsTheControllersDamageNotTheChoosers() {
        // The whole point of threading the count: dulling Dadaluma is something the opponent does,
        // so the obvious wrong wiring is to hand this scan the damage of whoever is choosing.
        // Against a real board, where the two sides can differ.
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForwardWithText("Dadaluma", "Fire", 4, 8000, DADALUMA_DULL_SHIELD_TEXT));

        // P2 (the chooser) on 3 damage, P1 (Dadaluma's controller) on none: the shield is off, so
        // P2's ability dulls it. Reading the chooser's damage would protect it here.
        for (int i = 0; i < 3; i++) mw.gameState.getP2DamageZone().add(makeForward("Filler", "Fire", 1, 1000));
        assertEquals(3, mw.damageReceivedBy(false));
        assertEquals(0, mw.damageReceivedBy(true));

        mw.buildGameContext(false).dullP1Forward(0);
        assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
                "Dadaluma's own controller has taken no damage, so the Damage 3 shield is off");
    }

    @Test
    void blackTortoiseProtectionsBlockOpponentDullReturnAndBreak() {
        CardData tortoise = makeForwardWithText("Black Tortoise l'Cie Gilgamesh", "Earth", 5, 9000, BLACK_TORTOISE_TEXT);
        MainWindow mw = new MainWindow();
        mw.gameState.getIdentity().put(tortoise, true);
        mw.placeCardInForwardZone(tortoise);

        GameContext opp = mw.buildGameContext(false);
        opp.dullP1Forward(0);
        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "opponent's effects cannot dull it");
        opp.returnP1ForwardToHand(0);
        assertEquals(1, mw.p1ForwardCards.size(), "opponent's effects cannot return it to hand");
        opp.forceTargetToBreakZone(p1Fwd(0));
        assertEquals(1, mw.p1ForwardCards.size(), "opponent's effects cannot put it into the Break Zone");

        // The controller's own effects are unrestricted.
        GameContext own = mw.buildGameContext(true);
        own.dullP1Forward(0);
        assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "own effects may still dull it");
        own.forceTargetToBreakZone(p1Fwd(0));
        assertTrue(mw.p1ForwardCards.isEmpty(), "own effects may still put it there");
    }

    @Test
    void blackTortoiseIsStillBrokenByAnOpponentsBreak() {
        // The card's own reminder: "(If … is broken, put it into the Break Zone)".
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForwardWithText("Black Tortoise l'Cie Gilgamesh", "Earth", 5, 9000, BLACK_TORTOISE_TEXT));
        mw.buildGameContext(false).breakTarget(p1Fwd(0));
        assertTrue(mw.p1ForwardCards.isEmpty());
    }

    private static final String EXODUS_TEXT =
            "[[ex]]EX BURST[[/]] Choose 1 Forward you control. Until the end of the turn, it gains "
            + "+3000 power, Brave and \"This Forward cannot become dull by your opponent's Summons or "
            + "abilities.\" and \"This Forward cannot be returned to its owner's hand by your opponent's "
            + "Summons or abilities.\" If your opponent has received 5 points of damage or more, all the "
            + "Forwards you control gain all previous effects instead.";

    @Test
    void exodusBuffsSingleForwardBelowDamageThreshold() {
        Consumer<GameContext> fn = ActionResolver.parse(EXODUS_TEXT, null);
        assertNotNull(fn, "Exodus's EX Burst should parse");

        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.opponentDamageCount()).thenReturn(4);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(
                anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
        )).thenReturn(List.of(t));
        fn.accept(ctx);

        verify(ctx).boostTarget(t, 3000, java.util.EnumSet.of(
                CardData.Trait.BRAVE,
                CardData.Trait.CANNOT_BE_DULLED_BY_OPP,
                CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP));
        verify(ctx, never()).applyMassFieldPowerBoost(anyInt(), anyBoolean(), anyBoolean(),
                anyBoolean(), anyBoolean(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void exodusBuffsAllOwnForwardsAtDamageThreshold() {
        Consumer<GameContext> fn = ActionResolver.parse(EXODUS_TEXT, null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        when(ctx.opponentDamageCount()).thenReturn(5);
        fn.accept(ctx);

        verify(ctx).applyMassFieldPowerBoost(3000, true, false, false, true, null, -1, null, null, null);
        verify(ctx).applyMassFieldKeywordGrant(java.util.EnumSet.of(
                CardData.Trait.BRAVE,
                CardData.Trait.CANNOT_BE_DULLED_BY_OPP,
                CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP),
                true, false, false, true, null, -1, null, null);
        verify(ctx, never()).boostTarget(any(), anyInt(), any());
    }

    private static final String ASURA_TEXT =
            "Activate all the Forwards you control. Until the end of the turn, all the Forwards you "
            + "control gain \"This Forward cannot be returned to its owner's hand by your opponent's "
            + "Summons or abilities.\" and \"The power of this Forward cannot be decreased by your "
            + "opponent's Summons or abilities.\"";

    @Test
    void asuraActivatesAllAndGrantsReturnAndPowerDecreaseProtection() {
        Consumer<GameContext> fn = ActionResolver.parse(ASURA_TEXT, null);
        assertNotNull(fn, "Asura's effect should parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).applyMassFieldEffect(GameContext.MassAction.ACTIVATE, true, false, false, false, true,
                null, -1, null, -1, null, null);
        verify(ctx).applyMassFieldKeywordGrant(java.util.EnumSet.of(
                CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP,
                CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP),
                true, false, false, true, null, -1, null, null);
    }

    @Test
    void grantedTraitsBlockOpponentReturnAndPowerDecreaseUntilEot() {
        MainWindow mw = new MainWindow();
        CardData fwd = makeForward("Warrior of Light", "Light", 4, 7000);
        mw.gameState.getIdentity().put(fwd, true);
        mw.placeCardInForwardZone(fwd);
        mw.p1ForwardTempTraits.get(0).add(CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP);
        mw.p1ForwardTempTraits.get(0).add(CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP);

        GameContext opp = mw.buildGameContext(false);
        opp.returnP1ForwardToHand(0);
        assertEquals(1, mw.p1ForwardCards.size(), "granted trait must block the opponent's return");

        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        opp.boostTarget(t, -2000, java.util.EnumSet.noneOf(CardData.Trait.class));
        assertEquals(0, mw.p1ForwardPowerBoost.get(0),
                "granted trait must block the opponent's power decrease");

        // The controller's own debuff still applies (protection is opponent-only).
        mw.buildGameContext(true).boostTarget(t, -2000, java.util.EnumSet.noneOf(CardData.Trait.class));
        assertEquals(-2000, mw.p1ForwardPowerBoost.get(0));
    }

    // =========================================================================================
    // Cecil: "When Cecil enters the field, if you have a Card Name Cecil with Job Dark Knight
    // in your Break Zone, draw 1 card." — the "if you have a Card Name X with Job Y in your
    // Break Zone" prefix becomes a bzConditionCard + bzConditionJob firing gate.
    // =========================================================================================

    private static final String CECIL_BZ_COND_TEXT =
            "When Cecil enters the field, if you have a Card Name Cecil with Job Dark Knight "
            + "in your Break Zone, draw 1 card.";

    @Test
    void cecilBzNameAndJobConditionParsesAsFiringGate() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(CECIL_BZ_COND_TEXT);
        assertEquals(1, autos.size());
        AutoAbility fa = autos.get(0);
        assertEquals("enters the field", fa.trigger());
        assertEquals("Cecil", fa.triggerCard());
        assertEquals("Cecil", fa.bzConditionCard());
        assertEquals("Dark Knight", fa.bzConditionJob());
        assertEquals("draw 1 card.", fa.effectText());
        assertNotNull(ActionResolver.parse(fa.effectText(), null), "stripped effect should parse");
    }

    @Test
    void bzNameConditionWithoutJobLeavesJobEmpty() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(
                "When Cecil enters the field, if you have a Card Name Golbez in your Break Zone, draw 1 card.");
        assertEquals(1, autos.size());
        AutoAbility fa = autos.get(0);
        assertEquals("Golbez", fa.bzConditionCard());
        assertEquals("", fa.bzConditionJob());
        assertEquals("draw 1 card.", fa.effectText());
    }

    // =========================================================================================
    // Yugiri: "If your opponent doesn't control Forwards, Yugiri gains Haste." — a conditional
    // field boost gated on the opponent controlling exactly zero Forwards.
    // =========================================================================================

    private static final String YUGIRI_TEXT =
            "If your opponent doesn't control Forwards, Yugiri gains Haste.";

    @Test
    void yugiriNoOpponentForwardsHasteParsesAsIfControlBoost() {
        List<IfControlBoost> boosts = CardData.parseIfControlBoosts(YUGIRI_TEXT, "Forward");
        assertEquals(1, boosts.size());
        IfControlBoost icb = boosts.get(0);
        assertEquals("Yugiri", icb.targetCardName());
        assertEquals(Set.of(CardData.Trait.HASTE), icb.grantedTraits());
        assertEquals(0, icb.powerBonus());
        assertEquals(1, icb.conditions().size());
        ControlCondition cond = icb.conditions().get(0);
        assertTrue(cond.opponentControls(), "condition must check the opponent's field");
        assertTrue(cond.exactCount(), "condition must be an exact-count check");
        assertEquals(0, cond.minCount(), "condition must require exactly zero Forwards");
        assertEquals("Forward", cond.cardType());
    }

    @Test
    void yugiriHasteConditionTracksOpponentForwardCount() {
        IfControlBoost icb = CardData.parseIfControlBoosts(YUGIRI_TEXT, "Forward").get(0);
        MainWindow mw = new MainWindow();
        assertTrue(mw.icbConditionsMet(icb, true), "no opponent Forwards — condition met");
        mw.placeP2CardInForwardZone(makeForward("Amon", "Lightning", 3, 7000));
        assertFalse(mw.icbConditionsMet(icb, true), "opponent Forward present — condition unmet");
    }

    // =========================================================================================
    // Other "If your opponent doesn't control …" instances. Famed Mimic Gogo's self-break and
    // King/Queen of Eblan's attack restriction ride pre-existing ActionResolver machinery;
    // Kelger's cost-qualified variant extends the IfControlBoost condition with a minCost filter.
    // =========================================================================================


    @Test
    void famedMimicGogoSelfBreakParsesWithSourceCard() {
        CardData gogo = makeForward("Famed Mimic Gogo", "Fire", 5, 9000);
        assertNotNull(ActionResolver.parse(
                "If your opponent doesn't control Forwards, put Famed Mimic Gogo into the Break Zone.", gogo),
                "Gogo's conditional self-break should be recognized");
        // Verbiage variant: "any Forwards" must parse the same way
        assertNotNull(ActionResolver.parse(
                "If your opponent doesn't control any Forwards, put Famed Mimic Gogo into the Break Zone.", gogo),
                "the 'any Forwards' wording should also be recognized");
    }

    @Test
    void kingOfEblanCannotAttackGatesOnOpponentForwards() {
        String text = "If your opponent doesn't control any Forwards, King of Eblan cannot attack.";
        CardData king = makeFieldAbilityForward("King of Eblan", text);
        assertNotNull(ActionResolver.parse(text, king), "restriction sentence should be recognized");

        MainWindow mw = new MainWindow();
        assertTrue(mw.isFieldAbilityCannotAttack(king, true), "no opponent Forwards — cannot attack");
        mw.placeP2CardInForwardZone(makeForward("Amon", "Lightning", 3, 7000));
        assertFalse(mw.isFieldAbilityCannotAttack(king, true), "opponent Forward present — attack allowed");

        // Verbiage variant: without "any" must gate the same way
        CardData queen = makeFieldAbilityForward("Queen of Eblan",
                "If your opponent doesn't control Forwards, Queen of Eblan cannot attack.");
        MainWindow mw2 = new MainWindow();
        assertTrue(mw2.isFieldAbilityCannotAttack(queen, true),
                "the wording without 'any' should also be recognized");
    }

    private static final String KELGER_TEXT =
            "If your opponent doesn't control a Forward of cost 5 or more, "
            + "Kelger gains Haste, First Strike, and Brave.";

    @Test
    void kelgerCostQualifiedBoostParsesWithMinCostCondition() {
        List<IfControlBoost> boosts = CardData.parseIfControlBoosts(KELGER_TEXT, "Forward");
        assertEquals(1, boosts.size());
        IfControlBoost icb = boosts.get(0);
        assertEquals("Kelger", icb.targetCardName());
        assertEquals(Set.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE),
                icb.grantedTraits());
        assertEquals(1, icb.conditions().size());
        ControlCondition cond = icb.conditions().get(0);
        assertTrue(cond.opponentControls());
        assertTrue(cond.exactCount());
        assertEquals(0, cond.minCount());
        assertEquals(5, cond.minCost(), "cost qualifier must carry into the condition");
        assertEquals("Forward", cond.cardType());
    }

    @Test
    void kelgerConditionIgnoresCheapOpponentForwards() {
        IfControlBoost icb = CardData.parseIfControlBoosts(KELGER_TEXT, "Forward").get(0);
        MainWindow mw = new MainWindow();
        assertTrue(mw.icbConditionsMet(icb, true), "empty opponent field — condition met");
        mw.placeP2CardInForwardZone(makeForward("Cheap", "Fire", 3, 5000));
        assertTrue(mw.icbConditionsMet(icb, true), "cost-3 Forward doesn't break the condition");
        mw.placeP2CardInForwardZone(makeForward("Big", "Fire", 5, 9000));
        assertFalse(mw.icbConditionsMet(icb, true), "cost-5 Forward breaks the condition");
    }

    // =========================================================================================
    // Tilika / Spiritus: "You can discard [Light and Dark|Dark] Element cards from your hand
    // to produce CP." — a field-wide payment grant handled as a static card property.
    // =========================================================================================

    private static final String TILIKA_DISCARD_CP_TEXT =
            "You can discard Light and Dark Element cards from your hand to produce CP. "
            + "(Light cards produce 2 Light CP each and Dark cards produce 2 Dark CP each.)";

    @Test
    void tilikaLightAndDarkDiscardCpGrantParses() {
        CardData tilika = makeFieldAbilityForward("Tilika", TILIKA_DISCARD_CP_TEXT);
        assertEquals(List.of("Light", "Dark"), tilika.grantsLightDarkDiscardCp());
        // The segment must count as recognized so it doesn't show as an unparsed field ability
        assertNotNull(ActionResolver.parse(TILIKA_DISCARD_CP_TEXT, tilika),
                "discard-for-CP grant should be recognized as a no-op field ability");
    }

    /** Boss card variation: Dark-only grant embedded among Spiritus's other field abilities. */
    private static final String SPIRITUS_TEXT =
            "Spiritus cannot leave the field due to your opponent's Summons or abilities.[[br]]   "
            + "You can play 2 or more Dark Characters onto the field.[[br]]   "
            + "If Spiritus is on the field, Spiritus can produce CP of any Element. [[br]]   "
            + "You can discard Dark Element cards from your hand to produce CP. "
            + "(Dark cards produce 2 Dark CP each.)";

    @Test
    void spiritusDarkOnlyDiscardCpGrantParsesAmongOtherSegments() {
        CardData spiritus = makeFieldAbilityForward("Spiritus", SPIRITUS_TEXT);
        assertEquals(List.of("Dark"), spiritus.grantsLightDarkDiscardCp());
        assertEquals("Dark", spiritus.grantsMultiLightDarkPlay(),
                "sibling multi-play grant segment must still parse");
    }

    @Test
    void hypotheticalLightOnlyDiscardCpGrantParses() {
        CardData card = makeFieldAbilityForward("Materia",
                "You can discard Light Element cards from your hand to produce CP. "
                + "(Light cards produce 2 Light CP each.)");
        assertEquals(List.of("Light"), card.grantsLightDarkDiscardCp());
    }

    @Test
    void noDiscardCpGrantYieldsEmptyList() {
        CardData plain = makeForward("Amon", "Lightning", 3, 7000);
        assertEquals(List.of(), plain.grantsLightDarkDiscardCp());
    }

    // =========================================================================================
    // Wiring: the discard-for-CP grant feeds payment eligibility and affordability.
    // =========================================================================================

    @Test
    void canDiscardForCpGatesLightDarkOnGrant() {
        CardData light = makeForward("Rem", "Light", 3, 7000);
        CardData fire  = makeForward("Ifrit", "Fire", 3, 7000);
        assertTrue(CpPaymentUtils.canDiscardForCp(fire, Set.of()), "non-L/D always discardable");
        assertFalse(CpPaymentUtils.canDiscardForCp(light, Set.of()), "Light blocked without grant");
        assertFalse(CpPaymentUtils.canDiscardForCp(light, Set.of("Dark")), "Dark-only grant doesn't cover Light");
        assertTrue(CpPaymentUtils.canDiscardForCp(light, Set.of("Light", "Dark")), "grant covers Light");
    }

    @Test
    void lightDarkDiscardGrantsCollectFromControlledFieldCards() {
        MainWindow mw = new MainWindow();
        assertEquals(Set.of(), mw.lightDarkDiscardGrants(true), "no grant by default");

        CardData tilika = makeFieldAbilityForward("Tilika", TILIKA_DISCARD_CP_TEXT);
        mw.p1ForwardCards.add(tilika);
        assertEquals(Set.of("Light", "Dark"), mw.lightDarkDiscardGrants(true));
        assertEquals(Set.of(), mw.lightDarkDiscardGrants(false), "P1's grant doesn't apply to P2");

        mw.p2BackupCards[0] = makeFieldAbilityForward("Spiritus", SPIRITUS_TEXT);
        assertEquals(Set.of("Dark"), mw.lightDarkDiscardGrants(false), "Spiritus grants Dark to P2");

        // A card that has lost its abilities stops granting
        mw.lostAbilitiesCards.add(tilika);
        assertEquals(Set.of(), mw.lightDarkDiscardGrants(true));
    }

    @Test
    void tilikaGrantMakesLightHandCardCountTowardAffordability() {
        MainWindow mw = new MainWindow();
        CardData earthCast = makeForward("Enkidu", "Earth", 4, 7000);
        List<CardData> hand = mw.gameState.getP1Hand();
        hand.add(earthCast);                                // idx 0 — the card being cast
        hand.add(makeForward("Gaia", "Earth", 2, 5000));    // idx 1 — 2 CP, satisfies Earth
        hand.add(makeForward("Rem", "Light", 2, 5000));     // idx 2 — Light, needs the grant
        assertFalse(mw.canAffordCard(earthCast, 0), "only 2 CP available without the grant");

        mw.p1ForwardCards.add(makeFieldAbilityForward("Tilika", TILIKA_DISCARD_CP_TEXT));
        assertTrue(mw.canAffordCard(earthCast, 0), "Light discard adds 2 CP once granted");
    }

    @Test
    void spiritusGrantMakesDarkHandCardCountForDarkCast() {
        MainWindow mw = new MainWindow();
        CardData darkCast = makeForward("Cloud of Darkness", "Dark", 4, 9000);
        List<CardData> hand = mw.gameState.getP1Hand();
        hand.add(darkCast);                                     // idx 0 — the card being cast
        hand.add(makeForward("Nightmare", "Dark", 2, 5000));    // idx 1 — Dark, needs the grant
        hand.add(makeForward("Ifrit", "Fire", 2, 5000));        // idx 2 — 2 CP toward L/D cast
        assertFalse(mw.canAffordCard(darkCast, 0), "only 2 CP available without the grant");

        mw.p1BackupCards[0] = makeFieldAbilityForward("Spiritus", SPIRITUS_TEXT);
        assertTrue(mw.canAffordCard(darkCast, 0), "Dark discard adds 2 CP once granted");
    }

    // =========================================================================================
    // P2 payment planner: off-color hand discards act as generic filler (Phase 2b), matching
    // the engine's rules model where only per-element minimums need matching sources.
    // =========================================================================================

    @Test
    void p2PlannerUsesOffColorDiscardsAsGenericFiller() {
        MainWindow mw = new MainWindow();
        ComputerPlayer cpu = new ComputerPlayer(mw);
        CardData darkCast = makeForward("Nightmare", "Dark", 2, 5000);
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(darkCast);                                 // idx 0 — the card being cast
        hand.add(makeForward("Ifrit", "Fire", 3, 7000));    // idx 1 — off-color filler
        List<Integer> backups = new ArrayList<>();
        Map<Integer, String> backupElems = new LinkedHashMap<>();
        List<Integer> discards = new ArrayList<>();
        Map<Integer, String> discardElems = new LinkedHashMap<>();
        assertTrue(cpu.p2PlanPayment(darkCast, 2, 0, -1, backups, backupElems, discards, discardElems),
                "off-color Fire discard covers the Dark cast as generic filler");
        assertEquals(List.of(1), discards);
        assertEquals("Dark", discardElems.get(1), "off-color CP deposits into the cast element bucket");
    }

    // Playtest: "[P2] Discards Porom for CP" / "[P2] Plays Ninja" — a cost-2 Lightning Forward
    // paid with a single Water discard. Every cast needs at least 1 CP of the card's Element; the
    // planner only asked that of multi-Element cards, so off-color CP alone paid a single-Element one.

    @Test
    void p2CannotPayASingleElementCardWithOnlyOffColorCp() {
        MainWindow mw = new MainWindow();
        ComputerPlayer cpu = new ComputerPlayer(mw);
        CardData ninja = makeForward("Ninja", "Lightning", 2, 5000);
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(ninja);                                    // idx 0 — the card being cast
        hand.add(makeForward("Porom", "Water", 2, 5000));   // idx 1 — 2 Water CP, no Lightning
        assertFalse(cpu.p2PlanPayment(ninja, 2, 0, -1, new ArrayList<>(), new LinkedHashMap<>(),
                        new ArrayList<>(), new LinkedHashMap<>()),
                "2 Water CP covers the total but not the 1 Lightning CP the cast needs");
    }

    @Test
    void offColorCpStillFillsTheRestOnceTheElementIsCovered() {
        MainWindow mw = new MainWindow();
        ComputerPlayer cpu = new ComputerPlayer(mw);
        CardData ninja = makeForward("Ninja", "Lightning", 3, 5000);
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(ninja);                                        // idx 0 — the card being cast
        hand.add(makeForward("Porom", "Water", 2, 5000));       // idx 1 — off-color filler
        mw.p2BackupCards[0] = makePlainBackup("Spark", "Lightning", 2);
        mw.p2BackupStates[0] = CardState.ACTIVE;
        List<Integer> backups = new ArrayList<>();
        Map<Integer, String> backupElems = new LinkedHashMap<>();
        List<Integer> discards = new ArrayList<>();
        Map<Integer, String> discardElems = new LinkedHashMap<>();
        assertTrue(cpu.p2PlanPayment(ninja, 3, 0, -1, backups, backupElems, discards, discardElems),
                "1 Lightning from the Backup meets the minimum; the Water discard pays the rest");
        assertEquals(List.of(0), backups);
        assertEquals(List.of(1), discards);
    }

    @Test
    void p2AffordCheckAppliesTheElementMinimumToSingleElementCards() {
        String[] lightning = { "Lightning" };
        assertFalse(ComputerPlayer.p2CanAfford(2, lightning, new int[] { 0 }, 2, true));
        assertTrue(ComputerPlayer.p2CanAfford(2, lightning, new int[] { 1 }, 1, true));
        assertTrue(ComputerPlayer.p2CanAfford(2, lightning, new int[] { 0 }, 2, false),
                "a Light or Dark card takes any CP");
        assertTrue(ComputerPlayer.p2CanAfford(0, lightning, new int[] { 0 }, 0, true),
                "a free cast needs no CP at all");
    }

    // =========================================================================================
    // P2's LB play: why it never made one.
    //
    // The planner tested the CP cost against banked CP alone —
    //   if (mw.gameState.getP2CpForElement(element) < card.cost()) continue;
    // — which no LB card could pass. P2 banks no standing CP: it generates CP only while paying
    // for a play it has already chosen, and spends and clears it in the same step. The LB deck is
    // the first thing the main phase looks at, so the pool is empty every time it asks. Nothing
    // about the LB deck was wrong; the affordability test was asking a question whose answer was
    // structurally always no.
    //
    // It now raises the cost through p2PlanPayment, the same assembler every other P2 play uses,
    // and the play itself runs through the shared executeLbPlay rather than a third hand-written
    // copy of the rule.
    // =========================================================================================


    /** P2 holding a 3-card LB deck, with {@code handFiller} cards to discard for CP. */
    private static MainWindow p2WithLbDeck(int handFiller) {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2LbDeck().add(lbForward("Limit Cast", "Fire", 2, 1));
        mw.gameState.getP2LbDeck().add(lbForward("Limit Pay A", "Fire", 5, 2));
        mw.gameState.getP2LbDeck().add(lbForward("Limit Pay B", "Fire", 5, 2));
        for (int i = 0; i < handFiller; i++)
            mw.gameState.getP2Hand().add(makeForward("Filler " + i, "Fire", 3, 7000));
        return mw;
    }

    @Test
    void p2RaisesTheCpForAnLbCardRatherThanWaitingForAPoolItNeverFills() {
        // The regression this closes: P2 holds no banked CP, which is its normal state, and one
        // discardable card. That is enough to pay a cost-2 LB card, and used to be enough for
        // nothing at all.
        MainWindow mw = p2WithLbDeck(1);
        assertEquals(0, mw.gameState.getP2CpForElement("Fire"), "P2 banks no standing CP");

        ComputerPlayer.P2LbPlan plan = new ComputerPlayer(mw).findLbPlayPlan();

        assertNotNull(plan, "a discard covers the cost, so there is a play here");
        assertEquals(0, plan.castIdx());
        assertEquals(List.of(1), plan.payment(), "one face-down card pays the LB cost of 1");
        assertEquals(List.of(0), plan.discardIndices());
    }

    // -----------------------------------------------------------------------------------------
    // The human's side of the same rule. The LB dialog decided what a player could cast out of
    // their LB deck without asking the cast-limit gate — so on a turn Vayne 28-117H said they
    // could not cast at all, the LB deck was still open. The hand menu had always asked.
    // -----------------------------------------------------------------------------------------

    @Test
    void anLbCardCannotBeCastOnATurnThePlayerCannotCastAtAll() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        CardData lb = lbForward("Limit Cast", "Fire", 2, 1);
        assertFalse(mw.lbCastBlocked(lb), "nothing stands in its way yet");

        mw.p1Turn.cannotCastThisTurn = true;

        assertTrue(mw.lbCastBlocked(lb), "an LB card is cast, so an outright ban binds it");
    }

    @Test
    void aPerTurnCastLimitClosesTheWholeLbDeckNotOneCard() {
        // "You can only cast up to 2 cards per turn" is a limit on the player, so once it bites it
        // blocks every card in the LB deck — including one with no name or Element conflict of
        // its own.
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        mw.placeCardInForwardZone(makeFieldAbilityForward("Warden",
                "You can only cast up to 2 cards per turn."));
        CardData lb = lbForward("Unconflicted", "Fire", 2, 1);
        assertFalse(mw.lbCastBlocked(lb), "under the limit, still castable");

        mw.p1Turn.cardsCastThisTurn = 2;

        assertTrue(mw.lbCastBlocked(lb));
    }

    @Test
    void theLbDeckStillBlocksWhatItAlwaysBlocked() {
        // The cast limit is an addition, not a replacement: a duplicate name on the field is
        // still a block, with no limit in force.
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        mw.placeCardInForwardZone(makeForward("Twin", "Fire", 2, 7000));

        assertTrue(mw.lbCastBlocked(lbForward("Twin", "Fire", 2, 1)),
                "a second copy of a name already on the field cannot be cast");
        assertFalse(mw.lbCastBlocked(lbForward("Someone Else", "Fire", 2, 1)));
    }

    // -----------------------------------------------------------------------------------------
    // Timing. The LB deck asked no timing question at all, so a Forward could be cast out of it
    // on the opponent's turn. It now gets the same timing check as a card in hand.
    // -----------------------------------------------------------------------------------------

    @Test
    void anLbCharacterIsCastableOnlyInTheOwnersMainPhase() {
        MainWindow mw = new MainWindow();
        CardData lb = lbForward("Limit Forward", "Fire", 2, 1);

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertFalse(mw.lbCastBlocked(lb), "P1's own Main Phase is open to it");

        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
        assertTrue(mw.lbCastBlocked(lb), "not on the opponent's turn");

        mw.offerP1MainPhasePriority(() -> {}, () -> {});
        assertTrue(mw.lbCastBlocked(lb),
                "not even holding priority there: a Character without Back Attack is not Summon speed");

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.END);
        assertTrue(mw.lbCastBlocked(lb), "and not outside a Main Phase on P1's own turn");
    }

    @Test
    void anLbBackupNeedsAFreeBackupSlotAsOneFromHandDoes() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        CardData lb = new CardData(null, "Limit Backup", "Fire", 2, 0, "Backup", true, 1, false, false,
                Set.of(), 0, List.of(), "", List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
        assertFalse(mw.lbCastBlocked(lb), "a slot is free");

        for (int i = 0; i < 5; i++) placeBackup(mw, makePlainBackup("Row " + i, "Water", 1), true);
        assertTrue(mw.lbCastBlocked(lb), "all five Backup slots are taken");
    }

    @Test
    void p2MakesNoLbPlayItCannotRaiseTheCostFor() {
        MainWindow mw = p2WithLbDeck(0);   // no hand, no Backups, no CP

        assertNull(new ComputerPlayer(mw).findLbPlayPlan());
    }

    @Test
    void p2NeedsAFaceDownCardForEveryPointOfLbCost() {
        // "Limit Pay A" costs 2 face-down cards. With its two deck-mates spent there is one left,
        // and the cheaper card ahead of it is spent too, so nothing is playable.
        MainWindow mw = p2WithLbDeck(4);
        mw.p2SpentLbIndices.add(0);
        mw.p2SpentLbIndices.add(2);

        assertNull(new ComputerPlayer(mw).findLbPlayPlan(),
                "one face-down card left cannot pay an LB cost of 2");
    }

    @Test
    void p2PlaysOneLbCardPerTurnAndThenLeavesTheDeckAlone() {
        // A placeholder allowance, not a rule. Without it P2 plays LB cards until it cannot raise
        // the CP — the LB deck is the first thing the main phase looks at — and spends the whole
        // turn's Backups and hand on them before considering anything it drew.
        MainWindow mw = p2WithLbDeck(4);
        ComputerPlayer cpu = new ComputerPlayer(mw);
        assertNotNull(cpu.findLbPlayPlan(), "the first LB play of the turn is available");

        cpu.lbPlaysThisTurn = 1;

        assertNull(cpu.findLbPlayPlan(),
                "and the second is not, though nothing about the board has changed");
    }

    @Test
    void theLbAllowanceComesBackForTheNextTurn() {
        MainWindow mw = p2WithLbDeck(4);
        ComputerPlayer cpu = new ComputerPlayer(mw);
        cpu.lbPlaysThisTurn = 1;
        assertNull(cpu.findLbPlayPlan());

        cpu.resetTurnAllowances();

        assertNotNull(cpu.findLbPlayPlan(),
                "one controller lasts the whole game, so the allowance has to be cleared per turn");
    }

    @Test
    void p2WillNotPlayAnLbCardPastACastLimit() {
        // An LB card is cast, so "you cannot cast cards this turn" binds it. The planner never
        // asked, which was invisible while it never produced a play at all.
        MainWindow mw = p2WithLbDeck(1);
        mw.p2Turn.cannotCastThisTurn = true;

        assertNull(new ComputerPlayer(mw).findLbPlayPlan());
    }

    @Test
    void p2sLbPlayLeavesTheSameRecordAHumansDoes() {
        // It runs the shared executor now, so the payment record is the one executeLbPlay writes
        // rather than a hand-kept copy that never set lastCastPaymentDistinctElements.
        MainWindow mw = p2WithLbDeck(1);
        ComputerPlayer.P2LbPlan plan = new ComputerPlayer(mw).findLbPlayPlan();
        CardData card = mw.gameState.getP2LbDeck().get(plan.castIdx());

        mw.executeLbPlay(false, card, plan.castIdx(), Set.copyOf(plan.payment()),
                plan.discardIndices(), plan.dullBackups(), Map.of());

        assertEquals("Limit Cast", mw.p2ForwardCards.get(0).name());
        assertEquals(Set.of(0, 1), mw.p2SpentLbIndices);
        assertEquals(1, mw.turn(false).cardsCastThisTurn);
        assertSame(card, mw.lastCastPaymentCard);
        assertEquals(1, mw.lastCastPaymentDistinctElements,
                "the record the old copy never wrote");
    }

    // -----------------------------------------------------------------------------------------
    // No source the payment does not need. Playtest: P2 dulled Red Mage and discarded Hugh Yurg and
    // Reeve for a cost-4 LB Cloud (22-120H) — 5 CP, when the discards alone made the 4. Backups are
    // picked first and a discard makes 2 CP, so an odd Backup is left over whenever hand cards finish
    // the payment.
    // -----------------------------------------------------------------------------------------

    @Test
    void p2DullsNoBackupItsDiscardsMakeNeedless() {
        MainWindow mw = p2MainPhase();
        mw.gameState.getP2LbDeck().add(lbForward("Cloud", "Lightning", 4, 2));
        for (int i = 0; i < 2; i++) mw.gameState.getP2LbDeck().add(lbForward("Limit " + i, "Fire", 9, 2));
        placeBackup(mw, makePlainBackup("Red Mage", "Lightning", 2), false);
        mw.gameState.getP2Hand().addAll(List.of(makePlainBackup("Reeve", "Lightning", 3), makeForward("Hugh Yurg", "Earth", 4, 8000)));

        ComputerPlayer.P2LbPlan plan = new ComputerPlayer(mw).findLbPlayPlan();

        assertEquals(List.of(), plan.dullBackups(), "Reeve makes the Lightning and the two discards make the 4");
        assertEquals(Set.of(0, 1), Set.copyOf(plan.discardIndices()));
    }

    @Test
    void p2sCastKeepsOnlyTheSourcesItNeeds() {
        record Pay(String element, int cost, List<String> backups, List<String> hand, int dulled, int discarded) {}
        for (Pay p : List.of(
                new Pay("Lightning", 4, List.of("Lightning"), List.of("Lightning", "Earth"), 0, 2),
                new Pay("Lightning", 4, List.of("Lightning"), List.of("Earth", "Earth"), 1, 2),      // the only Lightning
                new Pay("Lightning", 4, List.of("Earth"), List.of("Lightning", "Earth"), 0, 2),
                new Pay("Lightning", 5, List.of("Lightning"), List.of("Lightning", "Earth"), 1, 2),
                new Pay("Lightning", 5, List.of("Lightning", "Earth"), List.of("Lightning", "Earth"), 1, 2),
                new Pay("Light", 4, List.of("Fire"), List.of("Ice", "Earth"), 0, 2),
                new Pay("Fire/Ice", 4, List.of(), List.of("Fire", "Fire", "Fire", "Ice"), 0, 2),     // Ice came last
                new Pay("Fire/Ice", 4, List.of("Ice"), List.of("Fire", "Fire"), 1, 2))) {
            MainWindow mw = p2MainPhase();
            for (String e : p.backups()) placeBackup(mw, makePlainBackup("B" + e, e, 1), false);
            CardData cast = makeForward("Cast", p.element(), p.cost(), 7000);
            mw.gameState.getP2Hand().add(cast);
            for (String e : p.hand()) mw.gameState.getP2Hand().add(makeForward("H" + e, e, 1, 1000));
            List<Integer> dulled = new ArrayList<>(), discarded = new ArrayList<>();
            Map<Integer, String> dullElems = new LinkedHashMap<>(), discardElems = new LinkedHashMap<>();

            assertTrue(new ComputerPlayer(mw).p2PlanPayment(cast, p.cost(), 0, -1, dulled, dullElems, discarded, discardElems), p.toString());

            assertEquals(List.of(p.dulled(), p.discarded()), List.of(dulled.size(), discarded.size()), p.toString());
            assertEquals(Set.copyOf(dulled), dullElems.keySet(), p.toString());
            assertEquals(Set.copyOf(discarded), discardElems.keySet(), p.toString());
        }
    }

    @Test
    void p2sAbilityPaymentKeepsOnlyTheSourcesItNeeds() {
        record Pay(String cost, List<String> backups, String hand, int dulled) {}
        for (Pay p : List.of(
                new Pay("《Fire》《1》", List.of("Fire"), "Fire", 0),
                new Pay("《Fire》《1》", List.of("Fire"), "Water", 1),           // the only Fire
                new Pay("《2》", List.of("Fire"), "Water", 0),
                new Pay("《Fire》《Fire》", List.of("Fire"), "Fire", 0),
                new Pay("《Fire》《Fire》《1》", List.of("Fire", "Fire"), "Water", 2))) {  // both Fire are owed
            MainWindow mw = p2MainPhase();
            CardData user = makeTraitCard("User", "Fire", "Forward", p.cost() + ": Draw 1 card.");
            for (String e : p.backups()) placeBackup(mw, makePlainBackup("B" + e, e, 1), false);
            mw.gameState.getP2Hand().add(makeForward("H", p.hand(), 1, 1000));
            List<Integer> dulled = new ArrayList<>(), discarded = new ArrayList<>();

            assertTrue(new ComputerPlayer(mw).p2PlanAbilityPayment(user.actionAbilities().get(0), user,
                    dulled, new LinkedHashMap<>(), discarded, new LinkedHashMap<>()), p.toString());

            assertEquals(List.of(p.dulled(), 1), List.of(dulled.size(), discarded.size()), p.toString());
        }
    }

    @Test
    void p2sFixedPriceAsAnEffectResolvesKeepsOnlyTheSourcesItNeeds() {
        for (boolean fixed : new boolean[] {true, false}) {
            MainWindow mw = p2MainPhase();
            placeBackup(mw, makePlainBackup("Red Mage", "Lightning", 2), false);
            mw.gameState.getP2Hand().add(makePlainBackup("Reeve", "Lightning", 3));

            AutoAbilityTriggers.CpPlan plan = mw.autoAbilityTriggers.aiPlanCp(false, 2, Map.of("Lightning", 1), null, fixed);

            assertEquals(1, plan.discards().size());
            assertEquals(fixed ? 0 : 1, plan.dulls().size(), "an 《X》 is made bigger by the third CP, a fixed 《2》 wastes it");
        }
    }

    @Test
    void p2sWarpKeepsOnlyTheSourcesItNeeds() {
        for (List<String> cost : List.of(List.of("Water", "Water"), List.of("Water", ""))) {
            MainWindow mw = p2MainPhase();
            CardData rinoa = makeWarpForward("Rinoa", "Water", 5, 2, cost);
            mw.gameState.getIdentity().put(rinoa, false);
            placeBackup(mw, makePlainBackup("Payer", cost.get(1).isEmpty() ? "Fire" : "Water", 1), false);
            mw.gameState.getP2Hand().addAll(List.of(rinoa, makeForward("Drop", "Water", 1, 1000)));

            assertTrue(new ComputerPlayer(mw).castFromHandIfAble(), cost.toString());

            assertEquals(1, mw.gameState.getP2WarpZone().size(), cost.toString());
            assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "the discard makes both CP of " + cost);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Every named token of an ability's cost owes 1 CP of its own Element. P2 stopped at the first
    // payment with 1 CP of each, so 《Fire》《Fire》《1》 went for a Fire Backup and a Water card while
    // the Fire card that would have paid it stayed in hand.
    // -----------------------------------------------------------------------------------------

    @Test
    void p2PaysEveryNamedElementOfAnAbilitysCost() {
        record Pay(String cost, List<String> backups, List<String> hand, List<Integer> dulled, List<Integer> discarded) {}
        for (Pay p : List.of(
                new Pay("《Fire》《Fire》《1》", List.of("Fire"), List.of("Water"), null, null),
                new Pay("《Fire》《Fire》《1》", List.of("Fire"), List.of("Water", "Fire"), List.of(0), List.of(1)),
                new Pay("《Fire》《Fire》《1》", List.of(), List.of("Water", "Fire"), List.of(), List.of(0, 1)),
                new Pay("《Fire》《Fire》《1》", List.of("Water"), List.of("Fire"), List.of(0), List.of(0)),
                new Pay("《Fire》《Fire》", List.of("Fire"), List.of("Water"), null, null),
                // The Fire/Ice card makes the Ice or a Fire, not both.
                new Pay("《Fire》《Fire》《Ice》", List.of("Fire"), List.of("Fire/Ice"), null, null),
                new Pay("《Fire》《Fire》《Ice》", List.of("Fire"), List.of("Fire/Ice", "Fire"), List.of(), List.of(0, 1)))) {
            MainWindow mw = p2MainPhase();
            CardData user = makeTraitCard("User", "Fire", "Forward", p.cost() + ": Draw 1 card.");
            for (String e : p.backups()) placeBackup(mw, makePlainBackup("B" + e, e, 1), false);
            // Cheapest first, the order P2 throws them in.
            for (String e : p.hand()) mw.gameState.getP2Hand().add(makeForward("H" + e, e, 1 + mw.gameState.getP2Hand().size(), 1000));
            List<Integer> dulled = new ArrayList<>(), discarded = new ArrayList<>();

            boolean pays = new ComputerPlayer(mw).p2PlanAbilityPayment(user.actionAbilities().get(0), user,
                    dulled, new LinkedHashMap<>(), discarded, new LinkedHashMap<>());

            assertEquals(p.dulled() != null, pays, p.toString());
            if (!pays) continue;
            assertEquals(p.dulled(), dulled, p.toString());
            assertEquals(p.discarded(), discarded.stream().sorted().toList(), p.toString());
        }
    }

    @Test
    void p2DiscardsTheFireCardItsAbilityOwesRatherThanTheCheaperWaterOne() {
        MainWindow mw = p2MainPhase();
        CardData foe = makeForward("Foe", "Ice", 5, 9000);
        placeP1Forward(mw, foe);
        CardData user = makeTraitCard("User", "Fire", "Forward",
                "《Fire》《Fire》《1》: Choose 1 Forward opponent controls. Break it.");
        placeP2Forward(mw, user);
        placeBackup(mw, makePlainBackup("Fire Backup", "Fire", 1), false);
        CardData water = makeForward("Water Card", "Water", 1, 1000), fire = makeForward("Fire Card", "Fire", 5, 9000);
        for (CardData c : List.of(water, fire)) { mw.gameState.getIdentity().put(c, false); mw.gameState.getP2Hand().add(c); }

        assertTrue(new ComputerPlayer(mw).tryP2UseAbility(user, false, CardState.ACTIVE, 0, () -> {}, () -> {}));
        resolveStack(mw);

        assertEquals(List.of(water), mw.gameState.getP2Hand(), "2 Fire from the card and 1 from the Backup");
        assertEquals(CardState.DULL, mw.p2BackupStates[0]);
        assertFalse(mw.p1ForwardCards.contains(foe));
    }

    @Test
    void p2sWarpDiscardPaysAGenericWithItsSecondCp() {
        record Warp(List<String> cost, List<String> hand, boolean payable, int dulled, int discarded) {}
        for (Warp w : List.of(
                new Warp(List.of("Wind", ""), List.of("Wind"), true, 0, 1),
                new Warp(List.of("Wind", "", ""), List.of("Wind"), true, 1, 1),
                new Warp(List.of("Wind", "", "", ""), List.of("Wind"), false, 0, 0),
                new Warp(List.of("Wind", "Ice", "", ""), List.of("Wind", "Ice"), true, 0, 2),
                new Warp(List.of("Wind", "Wind", "", ""), List.of("Wind"), false, 0, 0),
                new Warp(List.of("Wind", "Ice"), List.of("Wind"), false, 0, 0))) {
            MainWindow mw = p2MainPhase();
            CardData sophie = makeWarpForward("Sophie", "Wind", 9, 1, w.cost());
            mw.gameState.getP2Hand().add(sophie);
            for (String e : w.hand()) mw.gameState.getP2Hand().add(makeForward("H" + e, e, 2, 5000));
            giveP2Backup(mw, 0, "Fire Backup", "Fire");

            assertEquals(w.payable(), new ComputerPlayer(mw).warpCastIfAble(), w.toString());

            assertEquals(w.dulled(), mw.p2BackupStates[0] == CardState.DULL ? 1 : 0, w.toString());
            assertEquals(w.discarded(), mw.gameState.getP2BreakZone().size(), w.toString());
            assertEquals(w.payable() ? 1 : 0, mw.gameState.getP2WarpZone().size(), w.toString());
        }
    }

    @Test
    void p2PlannerOffColorDiscardsCannotSatisfyPerElementMinimums() {
        MainWindow mw = new MainWindow();
        ComputerPlayer cpu = new ComputerPlayer(mw);
        CardData dual = makeForward("Fusoya", "Fire/Ice", 2, 7000);
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(dual);                                          // idx 0 — the card being cast
        hand.add(makeForward("Ramuh", "Lightning", 3, 7000));    // off-color only
        hand.add(makeForward("Ixion", "Lightning", 3, 7000));
        List<Integer> backups = new ArrayList<>();
        Map<Integer, String> backupElems = new LinkedHashMap<>();
        List<Integer> discards = new ArrayList<>();
        Map<Integer, String> discardElems = new LinkedHashMap<>();
        assertFalse(cpu.p2PlanPayment(dual, 2, 0, -1, backups, backupElems, discards, discardElems),
                "a Fire/Ice cast still needs 1 Fire and 1 Ice from matching sources");
    }

    // =========================================================================================
    // Gladiolus / Foulander: "If [self] deals damage to a Forward, the damage increases by 2000
    // instead." — a self, unconditional outgoing flat boost, optionally behind a "Damage N --"
    // threshold. Applies to both combat and ability damage the source deals to a Forward.
    // =========================================================================================

    private static final String GLADIOLUS_BOOST_TEXT =
            "If Gladiolus deals damage to a Forward, the damage increases by 2000 instead.";

    /** Foulander's full text: the boost segment sits behind a Damage-3 threshold, among siblings. */
    private static final String FOULANDER_TEXT =
            "During your turn, Foulander also becomes a Forward with 4000 power.[[br]]   "
            + "When Foulander attacks, choose 1 Forward opponent controls. Deal it 3000 damage.[[br]]   "
            + "Damage 3 -- If Foulander deals damage to a Forward, the damage increases by 2000 instead.";

    /** Returns the FieldAbility whose text is the self outgoing-flat-boost, or null. */
    private static FieldAbility findOutgoingFlatBoost(CardData card) {
        for (FieldAbility fa : card.fieldAbilities())
            if (AutoAbilityTriggers.FA_OUTGOING_FLAT_BOOST.matcher(fa.effectText()).find()) return fa;
        return null;
    }

    @Test
    void gladiolusOutgoingBoostParsesUnconditional() {
        CardData gladiolus = makeFieldAbilityForward("Gladiolus", GLADIOLUS_BOOST_TEXT);
        FieldAbility fa = findOutgoingFlatBoost(gladiolus);
        assertNotNull(fa, "self outgoing flat boost should parse");
        assertEquals(0, fa.damageThreshold(), "no Damage-N prefix — always active");
        java.util.regex.Matcher m = AutoAbilityTriggers.FA_OUTGOING_FLAT_BOOST.matcher(fa.effectText());
        assertTrue(m.find());
        assertEquals("Gladiolus", m.group("card").trim());
        assertEquals("2000", m.group("amount"));
    }

    @Test
    void foulanderOutgoingBoostCarriesDamageThresholdAmongSiblings() {
        CardData foulander = makeFieldAbilityForward("Foulander", FOULANDER_TEXT);
        FieldAbility fa = findOutgoingFlatBoost(foulander);
        assertNotNull(fa, "the boost segment should parse out from the sibling abilities");
        assertEquals(3, fa.damageThreshold(), "the 'Damage 3 --' prefix must carry onto the boost");
    }

    @Test
    void grantFormsDoNotMatchSelfBoostPattern() {
        // "a Fire Character you control" and "your Fire Summon or ..." are field-wide grants, not
        // self boosts — they name no specific card and must be left to their own handlers.
        assertFalse(AutoAbilityTriggers.FA_OUTGOING_FLAT_BOOST.matcher(
                "If a Fire Character you control deals damage to a Forward, the damage increases by 1000 instead.").find(),
                "friendly-Character grant must not match the self pattern");
        assertFalse(AutoAbilityTriggers.FA_OUTGOING_FLAT_BOOST.matcher(
                "If your Fire Summon or a Fire Character you control deals damage to a Forward, the damage increases by 2000 instead.").find(),
                "Summon/Character grant must not match the self pattern");
        // The cost-qualified self variant is a different pattern and must not match this one either.
        assertFalse(AutoAbilityTriggers.FA_OUTGOING_FLAT_BOOST.matcher(
                "If Gilgamesh deals damage to a Forward of cost 5 or more, the damage increases by 2000 instead.").find(),
                "cost-qualified variant belongs to FA_OUTGOING_FLAT_BOOST_VS_COST");
    }

    // Vincent 23-119R: "you may put 1 Fire Backup you control into the Break Zone. When you do so,
    // choose 1 Forward opponent controls. Deal it 9000 damage." The element qualifier used to leave
    // FA_PUT_INTO_BZ_WHEN_DO_SO unmatched, so dispatch fell through to the self-break pattern, whose
    // card-name group swallowed "1 Fire Backup you control" and then rejected it for not naming Vincent.
    private static final String VINCENT_PUT_FIRE_BACKUP =
            "put 1 Fire Backup you control into the Break Zone. When you do so, "
            + "choose 1 Forward opponent controls. Deal it 9000 damage.";

    @Test
    void putIntoBreakZoneAcceptsElementQualifiedType() {
        java.util.regex.Matcher m = AutoAbilityTriggers.FA_PUT_INTO_BZ_WHEN_DO_SO.matcher(VINCENT_PUT_FIRE_BACKUP);
        assertTrue(m.find(), "\"1 Fire Backup you control\" should match the put-into-Break-Zone pattern");
        assertEquals("1", m.group("count"));
        assertEquals("Fire", m.group("element"));
        assertEquals("Backup", m.group("type"));
        assertEquals("choose 1 Forward opponent controls. Deal it 9000 damage.", m.group("sub").trim());
    }

    // The bug was a misdispatch: the self-break pattern read "1 Fire Backup you control" as a card
    // name. The generic pattern is still checked first, and the self-break pattern no longer takes a
    // subject that opens with a count, so either alone keeps this text on the right handler.
    @Test
    void elementQualifiedPutIntoBreakZoneIsNotClaimedBySelfBreak() {
        assertTrue(AutoAbilityTriggers.FA_PUT_INTO_BZ_WHEN_DO_SO.matcher(VINCENT_PUT_FIRE_BACKUP).find(),
                "generic put-into-BZ is checked first and must match");
        assertFalse(AutoAbilityTriggers.FA_PUT_SELF_INTO_BZ_IF_DO_SO.matcher(VINCENT_PUT_FIRE_BACKUP).find(),
                "a counted subject is no card's name");
    }

    @Test
    void putIntoBreakZoneStillMatchesUnqualifiedAndJobForms() {
        java.util.regex.Matcher plain = AutoAbilityTriggers.FA_PUT_INTO_BZ_WHEN_DO_SO.matcher(
                "put 1 Character you control into the Break Zone. When you do so, draw 1 card.");
        assertTrue(plain.find(), "the optional element must not break the unqualified form");
        assertNull(plain.group("element"));
        assertEquals("Character", plain.group("type"));

        java.util.regex.Matcher job = AutoAbilityTriggers.FA_PUT_INTO_BZ_WHEN_DO_SO.matcher(
                "put 1 Job Kingsglaive you control into the Break Zone. When you do so, draw 1 card.");
        assertTrue(job.find(), "the Job branch must still win over the element-qualified type branch");
        assertEquals("Kingsglaive", job.group("job").trim());
        assertNull(job.group("type"));
    }

    @Test
    void selfOutgoingBoostHelperRespectsNameLostAbilitiesAndThreshold() {
        MainWindow mw = new MainWindow();
        CardData gladiolus = makeFieldAbilityForward("Gladiolus", GLADIOLUS_BOOST_TEXT);
        assertEquals(2000, mw.selfOutgoingFlatBoostVsForward(gladiolus, true), "unconditional boost applies");

        mw.lostAbilitiesCards.add(gladiolus);
        assertEquals(0, mw.selfOutgoingFlatBoostVsForward(gladiolus, true), "no boost while abilities are lost");

        // A card that doesn't own the ability text gets nothing (name guard).
        assertEquals(0, mw.selfOutgoingFlatBoostVsForward(makeForward("Amon", "Fire", 3, 7000), true));

        // Foulander's boost is gated on 3 damage in its controller's Damage Zone.
        CardData foulander = makeFieldAbilityForward("Foulander", FOULANDER_TEXT);
        assertEquals(0, mw.selfOutgoingFlatBoostVsForward(foulander, true), "no damage yet — gated off");
        List<CardData> dmgZone = mw.gameState.getP1DamageZone();
        dmgZone.add(makeForward("D1", "Fire", 1, 1000));
        dmgZone.add(makeForward("D2", "Fire", 1, 1000));
        assertEquals(0, mw.selfOutgoingFlatBoostVsForward(foulander, true), "2 damage — still gated off");
        dmgZone.add(makeForward("D3", "Fire", 1, 1000));
        assertEquals(2000, mw.selfOutgoingFlatBoostVsForward(foulander, true), "3 damage — boost active");
    }

    @Test
    void gladiolusCombatDamageToForwardIsBoosted() {
        MainWindow mw = new MainWindow();
        CardData gladiolus = makeFieldAbilityForward("Gladiolus", GLADIOLUS_BOOST_TEXT);
        mw.placeCardInForwardZone(gladiolus); // P1 idx 0
        CardData target = makeForward("Amon", "Lightning", 3, 7000);
        assertEquals(10000, mw.modifyOutgoingCombatDamage(true, 0, 8000, target),
                "combat damage to a Forward gains +2000");
        // No target Forward (e.g. direct opponent damage) → the vs-Forward boost doesn't apply.
        assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 0, 8000, null),
                "boost is scoped to dealing damage to a Forward");
    }

    // =========================================================================================
    // Monster/Backup acting as a Forward: a card acting as a Forward is a Forward for every
    // eligible purpose, so combat damage modifiers (self boost, doubler) and incoming-damage
    // protections now apply to it via the zone-aware combat pipeline.
    // =========================================================================================

    @Test
    void monsterAsForwardCombatDamageGetsSelfBoost() {
        MainWindow mw = new MainWindow();
        // Foulander is a Monster; its boost sits behind a Damage-3 threshold.
        CardData foulander = makeFieldAbilityCard("Foulander", "Fire", "Monster", FOULANDER_TEXT);
        mw.p1MonsterCards.add(foulander);
        mw.p1MonsterStates.add(CardState.ACTIVE);
        mw.p1MonsterDamage.add(0);
        CardData target = makeForward("Amon", "Lightning", 3, 7000);

        // Below threshold: no boost.
        assertEquals(4000, mw.modifyOutgoingCombatDamage(true, ForwardTarget.CardZone.MONSTER, 0, 4000, target),
                "monster-as-forward with <3 damage deals unmodified combat damage");

        // At threshold: the self boost applies to its combat damage, just like a real Forward.
        List<CardData> dz = mw.gameState.getP1DamageZone();
        dz.add(makeForward("D1", "Fire", 1, 1000));
        dz.add(makeForward("D2", "Fire", 1, 1000));
        dz.add(makeForward("D3", "Fire", 1, 1000));
        assertEquals(6000, mw.modifyOutgoingCombatDamage(true, ForwardTarget.CardZone.MONSTER, 0, 4000, target),
                "monster-as-forward combat damage now gains +2000");
    }

    @Test
    void backupAsForwardCombatDamageGetsOutgoingDoubler() {
        MainWindow mw = new MainWindow();
        // A backup acting as a Forward with the generic outgoing doubler.
        CardData bruiser = makeFieldAbilityCard("Bruiser", "Fire", "Backup",
                "If Bruiser deals damage to a Forward or your opponent, double the damage instead.");
        mw.p1BackupCards[0] = bruiser;
        mw.p1BackupStates[0] = CardState.ACTIVE;
        CardData target = makeForward("Amon", "Lightning", 3, 7000);
        assertEquals(6000, mw.modifyOutgoingCombatDamage(true, ForwardTarget.CardZone.BACKUP, 0, 3000, target),
                "backup-as-forward combat damage is doubled by its own field ability");
    }

    @Test
    void backupAsForwardReceivesSelfIncomingReduction() {
        MainWindow mw = new MainWindow();
        // A backup acting as a Forward with a self incoming-damage reduction.
        CardData ward = makeFieldAbilityCard("Ward", "Earth", "Backup",
                "If Ward is dealt damage by a Forward, reduce the damage by 3000 instead.");
        mw.p1BackupCards[0] = ward;
        mw.p1BackupStates[0] = CardState.ACTIVE;
        // Combat damage (fromAbility=false) to the backup-as-forward is reduced.
        assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.BACKUP, 0, 8000, false, false),
                "incoming combat damage to a backup-as-forward is reduced by its field ability");
    }

    @Test
    void forwardZoneCombatDamageUnchangedByZoneAwareRefactor() {
        // Regression: routing through the zone-aware path must not change real Forward-vs-Forward.
        MainWindow mw = new MainWindow();
        CardData gladiolus = makeFieldAbilityForward("Gladiolus", GLADIOLUS_BOOST_TEXT);
        mw.placeCardInForwardZone(gladiolus);
        CardData target = makeForward("Amon", "Lightning", 3, 7000);
        assertEquals(10000, mw.modifyOutgoingCombatDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, target));
        assertEquals(10000, mw.modifyOutgoingCombatDamage(true, 0, 8000, target),
                "the FORWARD overload matches the explicit-zone call");
    }

    // =========================================================================================
    // An auto ability that AutoAbilityTriggers resolves inline — the "pay 《…》. When you do so, …"
    // family and its siblings — runs under its own card as the ability source, exactly as the
    // Stack route does. Ursula 28-001R is the card that showed the gap: her own "Damage 3 -- If
    // Ursula deals damage to a Forward, the damage increases by 1000 instead." never reached her
    // trigger's 4000, because every "who is dealing this?" check reads currentAbilitySource and
    // nothing had set it.
    // =========================================================================================

    /** Ursula 28-001R, one copy of her twice-printed trigger plus her Damage-3 boost. */
    private static final String URSULA_TEXT =
            "When Ursula enters the field, you may pay 《Fire》. When you do so, choose 1 Forward. "
            + "Deal it 4000 damage.[[br]]"
            + "Damage 3 -- If Ursula deals damage to a Forward, the damage increases by 1000 instead.";

    /** Builds a Forward whose autoAbilities and fieldAbilities are both parsed from {@code text}. */
    private static CardData makeAutoAndFieldAbilityForward(String name, String element, int cost,
            int power, String text) {
        return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(text), CardData.parseFieldAbilities(text, "Forward"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    @Test
    void inlineResolvedPayWhenDoSoAbilityRunsUnderItsOwnSource() {
        // Ursula is P2's, so the AI pays the 《Fire》 without a dialog; P1 holds the only Forward,
        // which is therefore what her trigger damages.
        MainWindow mw = new MainWindow();
        CardData ursula = makeAutoAndFieldAbilityForward("Ursula", "Fire", 2, 5000, URSULA_TEXT);

        List<CardData> dmgZone = mw.gameState.getP2DamageZone();
        for (int i = 0; i < 3; i++) dmgZone.add(makeForward("D" + i, "Fire", 1, 1000));
        mw.p2BackupCards[0]  = makePlainBackup("Backup", "Fire", 1);
        mw.p2BackupStates[0] = CardState.ACTIVE;

        mw.placeCardInForwardZone(makeForward("Amon", "Lightning", 3, 9000)); // P1 idx 0
        mw.suppressAutoAbilityForNextCards = 1;                               // her arrival is fired below
        mw.placeP2CardInForwardZone(ursula);                                  // P2 idx 0
        mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(ursula, false);
        resolveStack(mw);

        assertEquals(5000, (int) mw.p1ForwardDamage.get(0),
                "her own Damage-3 boost raises the trigger's 4000 to 5000");
    }

    // =========================================================================================
    // Breaktouch parity: "deals damage to a Forward, break it" and battle Breaktouch resolve
    // against a Monster/Backup acting as a Forward, not only real Forwards.
    // =========================================================================================


    @Test
    void breaktouchBreaksBackupActingAsForward() {
        MainWindow mw = new MainWindow();
        CardData slayer = makeAutoAbilityForward("Slayer", "When Slayer deals damage to a Forward, break it.");
        // The damaged card is an opponent Backup acting as a Forward.
        CardData golem = makeFieldAbilityCard("Golem", "Earth", "Backup", "");
        mw.gameState.getIdentity().put(golem, false); // owned by P2
        mw.p2BackupCards[0]  = golem;
        mw.p2BackupStates[0] = CardState.ACTIVE;
        assertTrue(mw.fireBreaktouchForDamage(slayer, true, false, ForwardTarget.CardZone.BACKUP, 0, 7000),
                "'deals damage to a Forward, break it' fires against a backup acting as a Forward");
        assertNull(mw.p2BackupCards[0], "the backup-as-forward was broken");
    }

    @Test
    void breaktouchWithoutTriggerLeavesActingForwardIntact() {
        MainWindow mw = new MainWindow();
        CardData plain = makeForward("Bench", "Fire", 3, 7000); // no break trigger
        CardData golem = makeFieldAbilityCard("Golem", "Earth", "Backup", "");
        mw.gameState.getIdentity().put(golem, false); // owned by P2
        mw.p2BackupCards[0]  = golem;
        mw.p2BackupStates[0] = CardState.ACTIVE;
        assertFalse(mw.fireBreaktouchForDamage(plain, true, false, ForwardTarget.CardZone.BACKUP, 0, 7000),
                "no break trigger — nothing fires");
        assertNotNull(mw.p2BackupCards[0], "the backup-as-forward survives");
    }

    // =========================================================================================
    // Counter-conditioned grants: "Each Forward you control with a [X] Counter on it gains
    // [+N power | \"ability\"]." (Legendary Turk, Kimahri, Tidus)
    // =========================================================================================

    private static final String LEGENDARY_TURK_TEXT =
            "Each Forward you control with a Turks Counter on it gains +5000 power.[[br]]   "
            + "Discard 2 cards: Choose 1 Category VII Forward you control. Place 1 Turks Counter on it.[[br]]   "
            + "Put Legendary Turk into the Break Zone: Choose 1 Forward. Break it. "
            + "You can only use this ability if a Turks Counter is placed on Legendary Turk.";

    private static final String KIMAHRI_TEXT =
            "Each Forward you control with a Ronso Counter on it gains \"If this Forward is dealt "
            + "damage by your opponent's Summons or abilities, the damage becomes 0 instead.\"[[br]]   "
            + "When Kimahri enters the field, choose 1 Forward you control. Place 1 Ronso Counter on it.";

    @Test
    void legendaryTurkParsesAsCounterPowerGrant() {
        CardData turk = makeFieldAbilityCard("Legendary Turk", "Ice", "Forward", LEGENDARY_TURK_TEXT);
        List<CounterGrant> grants = turk.counterGrants();
        assertEquals(1, grants.size(), "the power grant parses out from the sibling action abilities");
        CounterGrant cg = grants.get(0);
        assertEquals("Turks", cg.counterName());
        assertEquals(5000, cg.powerBonus());
        assertNull(cg.grantedAbilityText());
    }

    @Test
    void kimahriAndTidusParseAsCounterAbilityGrants() {
        CounterGrant ronso = makeFieldAbilityCard("Kimahri", "Water", "Backup", KIMAHRI_TEXT)
                .counterGrants().get(0);
        assertEquals("Ronso", ronso.counterName());
        assertEquals(0, ronso.powerBonus());
        assertEquals("If this Forward is dealt damage by your opponent's Summons or abilities, "
                + "the damage becomes 0 instead.", ronso.grantedAbilityText());
        // The granted text must be recognized by the incoming damage-modifier parser.
        assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(ronso.grantedAbilityText()).find());

        CounterGrant guardian = makeFieldAbilityCard("Tidus", "Water", "Forward", TIDUS_TEXT)
                .counterGrants().get(0);
        assertEquals("Guardian", guardian.counterName());
        assertEquals("If this Forward is dealt damage by abilities, reduce the damage by 5000 instead.",
                guardian.grantedAbilityText());
        // "by abilities" (no article) must now match the incoming damage-modifier parser.
        assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(guardian.grantedAbilityText()).find(),
                "bare 'by abilities' should be recognized");
    }

    @Test
    void turksCounterPowerGrantAppliesOnlyToCountedForward() {
        MainWindow mw = new MainWindow();
        CardData turk    = makeFieldAbilityCard("Legendary Turk", "Ice", "Forward", LEGENDARY_TURK_TEXT);
        CardData counted = makeForward("Rufus", "Ice", 3, 7000);
        mw.placeCardInForwardZone(turk);    // P1 idx 0
        mw.placeCardInForwardZone(counted); // P1 idx 1
        assertEquals(7000, mw.effectiveP1ForwardPower(1), "no counter yet — no boost");

        mw.gameState.placeCounters(counted, "Turks", 1);
        assertEquals(12000, mw.effectiveP1ForwardPower(1), "Turks Counter → +5000");
        // A different counter type does not qualify.
        CardData other = makeForward("Reno", "Ice", 3, 6000);
        mw.placeCardInForwardZone(other);   // P1 idx 2
        mw.gameState.placeCounters(other, "Shuriken", 1);
        assertEquals(6000, mw.effectiveP1ForwardPower(2), "wrong counter type → no boost");
    }

    @Test
    void ronsoCounterGrantZeroesOpponentAbilityDamage() {
        MainWindow mw = new MainWindow();
        mw.p1BackupCards[0] = makeFieldAbilityCard("Kimahri", "Water", "Backup", KIMAHRI_TEXT);
        mw.p1BackupStates[0] = CardState.ACTIVE;
        CardData counted = makeForward("Yuna", "Water", 3, 7000);
        mw.placeCardInForwardZone(counted); // P1 idx 0

        // No counter yet: ability damage passes through unchanged.
        assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, true, false),
                "no Ronso Counter — damage unmodified");

        mw.gameState.placeCounters(counted, "Ronso", 1);
        assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, true, false),
                "Ronso Counter — ability damage becomes 0");
        // Combat damage (not from an ability/summon) is unaffected by the grant.
        assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, false, false),
                "grant only covers Summons/abilities, not battle damage");
    }

    @Test
    void guardianCounterGrantReducesAbilityDamageBy5000() {
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(makeFieldAbilityCard("Tidus", "Water", "Forward", TIDUS_TEXT)); // idx 0
        CardData counted = makeForward("Wakka", "Water", 3, 9000);
        mw.placeCardInForwardZone(counted); // idx 1
        mw.gameState.placeCounters(counted, "Guardian", 1);
        assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false),
                "Guardian Counter — ability damage reduced by 5000");
    }

    // The placing half of the family. The tests above seat the counter with gameState.placeCounters,
    // so for a long time none of them noticed that the printed ability placed nothing: the Choose
    // chain logged "followup not yet implemented" and stopped.

    @Test
    void legendaryTurksActionPlacesATurksCounterOnTheChosenForward() {
        MainWindow mw = new MainWindow();
        CardData turk    = makeFieldAbilityCard("Legendary Turk", "Ice", "Forward", LEGENDARY_TURK_TEXT);
        CardData counted = makeForward("Rufus", "Ice", 3, 7000);
        mw.placeCardInForwardZone(turk);    // P1 idx 0
        mw.placeCardInForwardZone(counted); // P1 idx 1

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(CardData.parseActionAbilities(LEGENDARY_TURK_TEXT).get(0).effectText(), turk)
                .accept(ctx);

        assertEquals(1, mw.gameState.getCounters(counted, "Turks"));
        assertEquals(0, mw.gameState.getCounters(turk, "Turks"), "only the chosen Forward");
        assertEquals(12000, mw.effectiveP1ForwardPower(1), "and the standing grant reads it");
    }

    @Test
    void tidusPlacesAGuardianCounterOnTheChosenForwardAndHimself() {
        MainWindow mw = new MainWindow();
        CardData tidus   = makeFieldAbilityCard("Tidus", "Water", "Forward", TIDUS_TEXT);
        CardData counted = makeForward("Wakka", "Water", 3, 9000);
        mw.placeCardInForwardZone(tidus);   // idx 0
        mw.placeCardInForwardZone(counted); // idx 1

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(CardData.parseAutoAbilities(TIDUS_TEXT).get(0).effectText(), tidus).accept(ctx);

        assertEquals(1, mw.gameState.getCounters(counted, "Guardian"), "the chosen Forward");
        assertEquals(1, mw.gameState.getCounters(tidus, "Guardian"), "and Tidus");
    }

    @Test
    void orphanPlacesDoomCountersThenBreaksWhatReachedThree() {
        String orphanEtb = "choose up to 2 Forwards or Monsters opponent controls. Place 1 Doom Counter on them. "
                + "Then, break all Characters with 3 or more Doom Counters placed on them.";
        MainWindow mw = new MainWindow();
        CardData orphan = makeForward("Orphan", "Light", 5, 9000);
        CardData ripe   = makeForward("Ripe", "Fire", 3, 7000);
        CardData fresh  = makeForward("Fresh", "Fire", 3, 7000);
        mw.placeCardInForwardZone(orphan);
        placeP2Forward(mw, ripe);  // P2 idx 0
        placeP2Forward(mw, fresh); // P2 idx 1
        mw.gameState.placeCounters(ripe, "Doom", 2);

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
                                   new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(orphanEtb, orphan).accept(ctx);

        assertTrue(mw.gameState.getP2BreakZone().contains(ripe), "the third Doom Counter breaks it");
        assertFalse(mw.gameState.getP2BreakZone().contains(fresh), "one counter is not three");
        assertEquals(1, mw.gameState.getCounters(fresh, "Doom"));
    }

    @Test
    void aPlacementNamingAnotherCardThanTheSourceIsNotRead() {
        // "on it and <Name>" places on the source only when it names the source; anything else
        // would put the counter on a card nobody chose, so it stays unread.
        CardData tidus = makeForward("Tidus", "Water", 4, 8000);
        assertEquals("ChooseCharacter", ActionResolver.matchedPatternName(
                "choose 1 Forward. Place 1 Guardian Counter on it and Tidus.", tidus));
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse("choose 1 Forward. Place 1 Guardian Counter on it and Yuna.", tidus).accept(ctx);
        verify(ctx, never()).placeCounters(any(), any(), anyInt());
    }

    @Test
    void cidFfccRemovesOneCounterFromTheChosenCharacter() {
        MainWindow mw = new MainWindow();
        CardData cid    = makeForward("Cid (FFCC)", "Wind", 2, 5000);
        CardData victim = makeForward("Victim", "Fire", 3, 7000);
        mw.placeCardInForwardZone(cid);
        placeP2Forward(mw, victim);
        mw.gameState.placeCounters(victim, "Doom", 2);

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse("Choose 1 Character opponent controls. Select 1 Counter placed on it, "
                + "and remove the selected Counter.", cid).accept(ctx);

        assertEquals(1, mw.gameState.getCounters(victim, "Doom"));
    }

    // =========================================================================================
    // The threshold twin of the family above: "The Forwards with 2 or more EXP Counters on them
    // you control gain …" (Palom 23-018R, Porom 23-110R). Same standing grant, same two payload
    // shapes, but it holds off until the second counter — so a single counter, which is what every
    // other printing pays out at, must buy nothing here.
    // =========================================================================================

    private static final String PALOM_23_TEXT =
            "If you control a Card Name Porom, the cost required to cast Palom is reduced by 2.[[br]]   "
            + "The Forwards with 2 or more EXP Counters on them you control gain +2000 power.[[br]]   "
            + "When Palom enters the field, choose 1 Forward. Place 2 EXP Counters on it.";

    private static final String POROM_23_TEXT =
            "If you control a Card Name Palom, the cost required to cast Porom is reduced by 2.[[br]]   "
            + "The Forwards with 2 or more EXP Counters on them you control gain \"If this Forward is "
            + "dealt damage, reduce the damage by 2000 instead.\"[[br]]   "
            + "When Porom enters the field, choose 1 Forward. Place 2 EXP Counters on it.";

    @Test
    void palomAndPoromParseAsThresholdedCounterGrants() {
        CounterGrant palom = makeFieldAbilityCard("Palom", "Fire", "Forward", PALOM_23_TEXT)
                .counterGrants().get(0);
        assertEquals("EXP", palom.counterName());
        assertEquals(2, palom.minCount(), "\"2 or more\" is the threshold, not the payout");
        assertEquals(2000, palom.powerBonus());
        assertFalse(palom.perCounter(), "the bonus is flat — it does not scale with the count");
        assertNull(palom.grantedAbilityText());

        CounterGrant porom = makeFieldAbilityCard("Porom", "Water", "Forward", POROM_23_TEXT)
                .counterGrants().get(0);
        assertEquals("EXP", porom.counterName());
        assertEquals(2, porom.minCount());
        assertEquals(0, porom.powerBonus());
        assertEquals("If this Forward is dealt damage, reduce the damage by 2000 instead.",
                porom.grantedAbilityText());
        assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(porom.grantedAbilityText()).find(),
                "the granted text has to be readable by the incoming damage-modifier parser");
    }

    @Test
    void theUnthresholdedPrintingsStillPayOutAtOneCounter() {
        assertEquals(1, makeFieldAbilityCard("Legendary Turk", "Ice", "Forward", LEGENDARY_TURK_TEXT)
                .counterGrants().get(0).minCount(),
                "a printing that names no threshold pays out at one or more");
    }

    @Test
    void palomsPowerGrantWaitsForTheSecondCounter() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeFieldAbilityCard("Palom", "Fire", "Forward", PALOM_23_TEXT)); // idx 0
        CardData counted = makeForward("Ceodore", "Fire", 3, 7000);
        placeP1Forward(mw, counted);                                                      // idx 1

        assertEquals(7000, mw.effectiveP1ForwardPower(1), "no counters — no boost");

        mw.gameState.placeCounters(counted, "EXP", 1);
        assertEquals(7000, mw.effectiveP1ForwardPower(1),
                "one EXP Counter is below the threshold this grant names");

        mw.gameState.placeCounters(counted, "EXP", 1);
        assertEquals(9000, mw.effectiveP1ForwardPower(1), "two EXP Counters → +2000");

        mw.gameState.placeCounters(counted, "EXP", 2);
        assertEquals(9000, mw.effectiveP1ForwardPower(1),
                "the bonus is flat, so a third and fourth counter add nothing");
    }

    @Test
    void palomsGrantDoesNotReachTheOpponentsCountedForwards() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeFieldAbilityCard("Palom", "Fire", "Forward", PALOM_23_TEXT));
        CardData enemy = makeForward("Enemy", "Fire", 3, 7000);
        mw.placeP2CardInForwardZone(enemy);
        mw.gameState.placeCounters(enemy, "EXP", 3);

        assertEquals(7000, mw.effectiveP2ForwardPower(0), "\"you control\" scopes the grant");
    }

    @Test
    void poromsAbilityGrantWaitsForTheSecondCounterToo() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeFieldAbilityCard("Porom", "Water", "Forward", POROM_23_TEXT)); // idx 0
        CardData counted = makeForward("Ceodore", "Water", 3, 9000);
        placeP1Forward(mw, counted);                                                        // idx 1

        mw.gameState.placeCounters(counted, "EXP", 1);
        assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false),
                "one counter — the shield is not there yet");

        mw.gameState.placeCounters(counted, "EXP", 1);
        assertEquals(6000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false),
                "two counters — damage reduced by 2000");
    }

    // =========================================================================================
    // Zenos: "You can cast Zenos from your Break Zone." — a self-referential Break-Zone ability
    // that registers the card as castable from the Break Zone while it sits there.
    // =========================================================================================

    private static final String ZENOS_TEXT =
            "You can cast Zenos from your Break Zone.[[br]]   "
            + "When Zenos enters the field from the Break Zone, at the end of the turn, remove Zenos from the game.";

    private static final String ACE_BZ_TEXT =
            "You can only cast up to 2 cards per turn.[[br]]   "
            + "You can cast Forwards from your Break Zone.[[br]]   "
            + "If a card is put into your Break Zone in any situation, remove it from the game instead.[[br]]   "
            + "When Ace enters the field, discard your hand.";

    @Test
    void zenosSelfCastFromBzParsesDistinctlyFromForwardsGrant() {
        CardData zenos = makeFieldAbilityCard("Zenos", "Dark", "Forward", ZENOS_TEXT);
        assertTrue(AutoAbilityTriggers.canCastSelfFromBz(zenos), "Zenos grants itself a Break-Zone cast");
        assertFalse(AutoAbilityTriggers.hasCastForwardsFromBz(zenos), "not the field-wide Forwards grant");

        // Ace's "cast Forwards from BZ" must NOT be read as a self-cast (its name isn't "Forwards").
        CardData ace = makeFieldAbilityCard("Ace", "Light", "Forward", ACE_BZ_TEXT);
        assertTrue(AutoAbilityTriggers.hasCastForwardsFromBz(ace), "Ace grants the field-wide Forwards cast");
        assertFalse(AutoAbilityTriggers.canCastSelfFromBz(ace), "Ace's grant is not a self-cast");
    }

    @Test
    void zenosRegistersAsBzPlayableWhileInBreakZoneAndPrunesWhenItLeaves() {
        MainWindow mw = new MainWindow();
        CardData zenos = makeFieldAbilityCard("Zenos", "Dark", "Forward", ZENOS_TEXT);
        CardData plain = makeForward("Grunt", "Dark", 2, 5000); // no self-cast ability

        mw.gameState.getP1BreakZone().add(zenos);
        mw.gameState.getP1BreakZone().add(plain);
        mw.syncBzSelfCastPlayables(true);

        assertTrue(mw.bzPlayableP1.containsKey(zenos), "Zenos is castable from its own Break Zone");
        assertEquals(PlayableEntry.SourceZone.BREAK_ZONE, mw.bzPlayableP1.get(zenos).source());
        assertFalse(mw.bzPlayableP1.containsKey(plain), "an ordinary Break-Zone card is not registered");

        // Once Zenos leaves the Break Zone, the entry is pruned on the next sync.
        mw.gameState.getP1BreakZone().remove(zenos);
        mw.syncBzSelfCastPlayables(true);
        assertFalse(mw.bzPlayableP1.containsKey(zenos), "entry removed after Zenos leaves the Break Zone");
    }

    // =========================================================================================
    // Forza (12-015H): "You cannot cast Forza." — an absolute cast prohibition. Forza may never be
    // cast from hand, from the Break Zone, or from removed-from-game; only effects that *put* it
    // onto the field can bring it in, at which point its enters-the-field auto ability fires.
    // =========================================================================================

    private static final String FORZA_TEXT =
            "You cannot cast Forza.[[br]]   "
            + "When Forza enters the field, choose 1 Forward opponent controls. Deal it 7000 damage.";

    private static CardData makeForza() {
        return new CardData(null, "Forza", "Fire", 3, 9000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(FORZA_TEXT),
                CardData.parseFieldAbilities(FORZA_TEXT, "Forward"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, FORZA_TEXT);
    }

    @Test
    void forzaCastProhibitionParsesAsAStaticRestrictionNotAFieldAbility() {
        CardData forza = makeForza();

        assertTrue(forza.castProhibited(), "\"You cannot cast Forza.\" is an absolute cast prohibition");
        CastRestriction cr = forza.castRestriction();
        assertNotNull(cr);
        assertTrue(cr.castProhibited());

        // The sentence is consumed as a static property, so it must not surface as a field ability.
        assertTrue(forza.fieldAbilities().isEmpty(),
                "the prohibition is a static property, not an unrecognized field ability");

        // The enters-the-field half still parses and resolves.
        assertEquals(1, forza.autoAbilities().size());
        AutoAbility etf = forza.autoAbilities().get(0);
        assertEquals("enters the field", etf.trigger());
        assertNotNull(ActionResolver.parse(etf.effectText(), forza),
                "the ETF damage effect is unaffected by the cast prohibition");
    }

    @Test
    void forzaCastProhibitionDoesNotLeakToSimilarWordings() {
        // Duration-scoped and global "cannot cast" wordings are not properties of their own card.
        CardData vayne = makeForwardWithText("Vayne", "Dark", 5, 9000,
                "When Vayne is put from the field into the Break Zone, during this turn, "
                + "your opponent cannot cast any cards.");
        assertFalse(vayne.castProhibited(), "an opponent-facing, turn-scoped prohibition is not a self-restriction");
        assertNull(vayne.castRestriction());

        CardData shantotto = makeForwardWithText("Shantotto", "Wind", 4, 8000,
                "Players cannot cast Summons.");
        assertFalse(shantotto.castProhibited(), "the global Summon lock is not a self-restriction");
    }

    @Test
    void forzaCannotBeCastFromHandBreakZoneOrRemovedFromGame() {
        MainWindow mw = new MainWindow();
        CardData forza = makeForza();

        assertFalse(mw.castRestrictionMet(forza), "Forza is never castable from hand");

        // "You can cast Forwards from your Break Zone" (Ace) must skip Forza.
        mw.placeCardInForwardZone(makeFieldAbilityCard("Ace", "Light", "Forward", ACE_BZ_TEXT));
        CardData castable = makeForward("Grunt", "Fire", 2, 5000);
        mw.gameState.getP1BreakZone().add(forza);
        mw.gameState.getP1BreakZone().add(castable);
        mw.syncBzForwardPlayables(true);

        assertFalse(mw.bzPlayableP1.containsKey(forza), "Forza is not registered as a Break-Zone cast");
        assertTrue(mw.bzPlayableP1.containsKey(castable), "an ordinary Forward still is");

        // Nor by an explicit borrowed-cast grant from either zone.
        mw.registerBorrowedPlayable(true, forza,
                new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, true, false, true));
        mw.registerBorrowedPlayable(true, forza,
                new PlayableEntry(PlayableEntry.SourceZone.RFP, 0, false, true, false, true));
        assertFalse(mw.bzPlayableP1.containsKey(forza), "a borrowed-cast grant cannot override the prohibition");
    }

    // =========================================================================================
    // Palom / Porom: "For each EXP Counter placed on [self], [self] gains +1000 power." — a
    // self power boost scaling by the count of a named counter on the card itself.
    // =========================================================================================

    private static final String PALOM_TEXT =
            "At the end of each of your turns, place 1 EXP Counter on each Job Apprentice Mage you control.[[br]]   "
            + "For each EXP Counter placed on Palom, Palom gains +1000 power.[[br]]   "
            + "《0》: Choose 1 Forward. Deal it 2000 damage. If there are 3 or more EXP Counters placed on Palom, "
            + "deal it 8000 damage instead. You can only use this ability once per turn.";

    @Test
    void palomParsesAsSelfCounterScalingBoost() {
        List<ScalingSelfPowerBoost> boosts = CardData.parseScalingSelfPowerBoosts(PALOM_TEXT, "Forward", "Palom");
        assertEquals(1, boosts.size(), "only the 'For each EXP Counter' segment scales power");
        ScalingSelfPowerBoost ssb = boosts.get(0);
        assertEquals(ScalingSelfPowerBoost.Source.COUNTERS_ON_SELF, ssb.source());
        assertEquals(1000, ssb.perUnit());
        assertEquals("EXP", ssb.cardNameFilter(), "the counter name is carried in cardNameFilter");
        assertEquals(1, ssb.groupSize());
    }

    @Test
    void palomPowerScalesWithExpCountersOnItself() {
        MainWindow mw = new MainWindow();
        CardData palom = makeScalingSelfForward("Palom", "Fire", 5000, PALOM_TEXT);
        mw.placeCardInForwardZone(palom); // P1 idx 0
        assertEquals(5000, mw.effectiveP1ForwardPower(0), "no counters — base power");

        mw.gameState.placeCounters(palom, "EXP", 2);
        assertEquals(7000, mw.effectiveP1ForwardPower(0), "2 EXP Counters → +2000");

        mw.gameState.placeCounters(palom, "EXP", 1);
        assertEquals(8000, mw.effectiveP1ForwardPower(0), "3 EXP Counters → +3000");

        // Counters of a different name do not feed this scaling.
        mw.gameState.placeCounters(palom, "Turks", 5);
        assertEquals(8000, mw.effectiveP1ForwardPower(0), "unrelated counters don't scale power");
    }

    // =========================================================================================
    // Jill (26-034L): "When Jill enters the field, choose up to the same number of Characters as
    // the Job Eikon in your Break Zone and/or Job Eikon you own removed from the game. Dull them."
    // Count = (Job Eikon in own Break Zone) + (Job Eikon the acting player owns removed from game).
    // =========================================================================================

    private static final String JILL_TEXT =
            "Priming \"Shiva (XVI)\" -- 《Ice》《2》[[br]]"
            + "When Jill enters the field, choose up to the same number of Characters as the Job Eikon "
            + "in your Break Zone and/or Job Eikon you own removed from the game. Dull them.[[br]]"
            + "At the beginning of the Attack Phase during each of your turns, you may pay 《Ice》. "
            + "When you do so, choose 1 dull Forward. Break it.";

    private static final String JILL_ETB =
            "choose up to the same number of Characters as the Job Eikon in your Break Zone "
            + "and/or Job Eikon you own removed from the game. Dull them.";

    @Test
    void jillEnterFieldAbilityParsesAsBzRfgJobChoose() {
        boolean recognized = CardData.parseAutoAbilities(JILL_TEXT).stream()
                .anyMatch(a -> "ChooseAsManyAsBzRfgJobCount".equals(
                        ActionResolver.matchedPatternName(a.effectText(), null)));
        assertTrue(recognized, "Jill's ETF ability is recognized as a BZ/RFG job-count dull");
    }

    @Test
    void jillDullsCharactersEqualToEikonInBzAndRfg() {
        MainWindow mw = new MainWindow();
        CardData jill = makeForward("Jill", "Ice", 3, 7000);
        // 1 Job Eikon in P1 Break Zone + 1 Job Eikon P1 owns removed from game = count 2.
        mw.gameState.getP1BreakZone().add(makeJobCard("Ifrit", "Fire", "Summon", "Eikon"));
        CardData rfgEikon = makeJobCard("Garuda", "Wind", "Summon", "Eikon");
        mw.gameState.getIdentity().put(rfgEikon, true); // owned by P1
        mw.gameState.addToPermanentRfp(rfgEikon);
        // A non-Eikon Break Zone card must not be counted.
        mw.gameState.getP1BreakZone().add(makeJobCard("Warrior of Light", "Light", "Forward", "Warrior of Light"));

        mw.placeP2CardInForwardZone(makeForward("A", "Fire", 3, 7000)); // P2 idx 0
        mw.placeP2CardInForwardZone(makeForward("B", "Ice",  3, 7000)); // P2 idx 1

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(
                new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
                new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(JILL_ETB, jill).accept(ctx);

        assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "first chosen Character dulled");
        assertEquals(CardState.DULL, mw.p2ForwardStates.get(1), "second chosen Character dulled");
    }

    @Test
    void jillWithNoEikonChoosesNothing() {
        MainWindow mw = new MainWindow();
        CardData jill = makeForward("Jill", "Ice", 3, 7000);
        mw.placeP2CardInForwardZone(makeForward("A", "Fire", 3, 7000)); // P2 idx 0

        GameContext ctx = mw.buildGameContext(true);
        // No preloaded targets: with count 0 the effect must not attempt any selection.
        ActionResolver.parse(JILL_ETB, jill).accept(ctx);
        assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "no Eikon anywhere — nothing dulled");
    }

    // =========================================================================================
    // Forward break rule process — a Forward must break when its power falls to meet or go below
    // its already-accumulated damage, not only when fresh damage lands on it.
    //
    // applyDamageToForward compares damage against power at the moment damage is dealt, so every
    // path that lowers power instead had to gain a check: reduceTarget, setTargetBasePower, and the
    // withdrawal of a field power grant when the granting card leaves the field.
    // =========================================================================================


    @Test
    void powerReductionBreaksForwardWhoseExistingDamageIsNowLethal() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 5000);

        // 9000 power − 5000 = 4000 effective, with 5000 damage already on it.
        mw.buildGameContext(true).reduceTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                5000, EnumSet.noneOf(CardData.Trait.class));

        assertTrue(mw.p1ForwardCards.isEmpty(), "damage 5000 ≥ power 4000 — Victim must break");
        assertTrue(mw.gameState.getP1BreakZone().contains(victim), "Victim goes to its owner's Break Zone");
    }

    @Test
    void powerReductionLeavesForwardAliveWhileDamageStaysBelowPower() {
        MainWindow mw = new MainWindow();
        CardData survivor = makeForward("Survivor", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, survivor, 3000);

        mw.buildGameContext(true).reduceTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                5000, EnumSet.noneOf(CardData.Trait.class));

        assertEquals(1, mw.p1ForwardCards.size(), "damage 3000 < power 4000 — Survivor stays on the field");
        assertEquals(4000, mw.effectiveP1ForwardPower(0), "the reduction still applied");
    }

    @Test
    void setTargetBasePowerBreaksForwardWhoseExistingDamageIsNowLethal() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 5000);

        // "Its power becomes 4000 until the end of the turn" against 5000 accumulated damage.
        mw.buildGameContext(true).setTargetBasePower(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), 4000);

        assertTrue(mw.p1ForwardCards.isEmpty(), "damage 5000 ≥ power 4000 — Victim must break");
    }

    @Test
    void withdrawnFieldPowerGrantBreaksForwardWhoseDamageIsNowLethal() {
        MainWindow mw = new MainWindow();
        CardData buffer = makeBackupWithPowerGrant(
                "Buffer", "Fire", "The Forwards you control gain +2000 power.");
        assertFalse(buffer.fieldPowerGrants().isEmpty(), "the +2000 field grant should parse");
        mw.gameState.getIdentity().put(buffer, true);
        mw.p1BackupCards[0] = buffer;

        CardData victim = makeForward("Victim", "Fire", 3, 7000);
        placeDamagedP1Forward(mw, victim, 8000);
        assertEquals(9000, mw.effectiveP1ForwardPower(0), "the Backup's grant keeps Victim above its damage");
        assertEquals(1, mw.p1ForwardCards.size(), "Victim survives while the grant stands");

        // The granting Backup leaves the field — Victim drops to 7000 against 8000 damage.
        mw.returnP1BackupToHand(0);

        assertTrue(mw.p1ForwardCards.isEmpty(), "grant withdrawn — damage 8000 ≥ power 7000, Victim must break");
    }

    @Test
    void cannotBeBrokenForwardStillLeavesFieldWhenReducedToZeroPower() {
        MainWindow mw = new MainWindow();
        // Base 3000 power; dropping it by 3000 reaches 0 → rule process, shield does not apply.
        CardData shielded = makeForwardWithTraits("Shielded", "Fire", 3000,
                EnumSet.of(CardData.Trait.CANNOT_BE_BROKEN));
        mw.gameState.getIdentity().put(shielded, true);
        mw.placeCardInForwardZone(shielded);
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "trait is present");

        mw.buildGameContext(true).reduceTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                3000, EnumSet.noneOf(CardData.Trait.class));

        assertTrue(mw.p1ForwardCards.isEmpty(),
                "0-power rule process moves it to the Break Zone despite 'cannot be broken'");
        assertTrue(mw.gameState.getP1BreakZone().contains(shielded), "it lands in its owner's Break Zone");
    }

    @Test
    void cannotBeBrokenForwardSurvivesLethalDamageWhenPowerStaysPositive() {
        MainWindow mw = new MainWindow();
        CardData shielded = makeForwardWithTraits("Shielded", "Fire", 9000,
                EnumSet.of(CardData.Trait.CANNOT_BE_BROKEN));
        placeDamagedP1Forward(mw, shielded, 5000);

        // 9000 − 5000 = 4000 power, still positive, against 5000 damage: the shield holds.
        mw.buildGameContext(true).reduceTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                5000, EnumSet.noneOf(CardData.Trait.class));

        assertEquals(1, mw.p1ForwardCards.size(),
                "lethal *damage* is survived because the Forward cannot be broken");
        assertEquals(4000, mw.effectiveP1ForwardPower(0), "the reduction still applied");
    }

    // =========================================================================================
    // Lightning (15-041L) — "At the end of each of your turns, if each player has no cards in
    // their hands, Lightning deals your opponent 1 point of damage."
    //
    // The leading ".+?" of DEAL_PLAYER_DAMAGE_TO_OPPONENT used to swallow the whole "if each
    // player has no cards…" clause, so the damage fired unconditionally every end phase.
    // =========================================================================================


    @Test
    void lightningEndOfTurnDamageRequiresBothHandsEmpty() {
        AutoAbility eot = CardData.parseAutoAbilities(LIGHTNING_TEXT).stream()
                .filter(a -> "end of your turn".equals(a.trigger()))
                .findFirst().orElse(null);
        assertNotNull(eot, "the end-of-your-turn auto ability should parse");

        Consumer<GameContext> fn = ActionResolver.parse(eot.effectText(), null);
        assertNotNull(fn, "the gated damage effect should parse");

        // Both hands empty — damage fires.
        GameContext both = mock(GameContext.class);
        when(both.yourHandSize()).thenReturn(0);
        when(both.opponentHandSize()).thenReturn(0);
        fn.accept(both);
        verify(both).dealDamageToOpponent(1);

        // Controller holds cards — no damage (the reported bug).
        GameContext mine = mock(GameContext.class);
        when(mine.yourHandSize()).thenReturn(8);
        when(mine.opponentHandSize()).thenReturn(0);
        fn.accept(mine);
        verify(mine, never()).dealDamageToOpponent(anyInt());

        // Opponent holds cards — no damage.
        GameContext theirs = mock(GameContext.class);
        when(theirs.yourHandSize()).thenReturn(0);
        when(theirs.opponentHandSize()).thenReturn(3);
        fn.accept(theirs);
        verify(theirs, never()).dealDamageToOpponent(anyInt());
    }

    // =========================================================================================
    // Bartz 7-059L, Dual-Wield 《S》: "Until the end of the turn, Bartz gains First Strike and
    // Bartz's power becomes 10000." — the power clause replaces Bartz's BASE power, so other
    // boosts and reductions stack on top of it rather than being wiped out by it.
    // =========================================================================================

    private static final String BARTZ_DUAL_WIELD_TEXT =
            "Until the end of the turn, Bartz gains First Strike and Bartz's power becomes 10000.";

    @Test
    void bartzDualWieldSetsBasePowerAndGrantsFirstStrike() {
        CardData bartz = mock(CardData.class);
        when(bartz.name()).thenReturn("Bartz");

        Consumer<GameContext> fn = ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, bartz);
        assertNotNull(fn, "Expected Dual-Wield's effect text to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).setSourceForwardBasePower(bartz, 10000,
                EnumSet.of(CardData.Trait.FIRST_STRIKE));
    }

    @Test
    void bartzDualWieldDoesNotFireWhenSourceNameDoesNotMatch() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Bartz");

        assertNull(ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, other),
                "Ability text naming Bartz should not resolve for a differently-named source");
    }

    @Test
    void dualWieldIsParsedOffTheFullCardTextAsASpecialAbility() {
        String cardText =
                "When Bartz enters the field, choose up to 2 Category V Characters. Activate them.[[br]]"
                + "[[s]]Spellblade [[/]]《S》: Choose 1 Forward. Deal it 5000 damage.[[br]]"
                + "[[s]]Dual-Wield[[/]] 《S》: " + BARTZ_DUAL_WIELD_TEXT;

        ActionAbility dualWield = CardData.parseActionAbilities(cardText).stream()
                .filter(a -> "Dual-Wield".equals(a.abilityName()))
                .findFirst().orElse(null);

        assertNotNull(dualWield, "Dual-Wield should be picked up as a named Special Ability");
        assertTrue(dualWield.isSpecial(), "《S》 makes Dual-Wield a Special Ability");
        assertEquals(BARTZ_DUAL_WIELD_TEXT, dualWield.effectText());
    }

    @Test
    void baseWordingWithoutATraitClauseAlsoParses() {
        CardData bartz = mock(CardData.class);
        when(bartz.name()).thenReturn("Bartz");

        Consumer<GameContext> fn = ActionResolver.parse(
                "Until the end of the turn, Bartz's power becomes 10000.", bartz);
        assertNotNull(fn, "the trait-less wording should parse too");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).setSourceForwardBasePower(bartz, 10000,
                EnumSet.noneOf(CardData.Trait.class));
    }

    @Test
    void dualWieldRaisesBartzToTenThousandAndGrantsFirstStrike() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 5, 7000);
        placeDamagedP1Forward(mw, bartz, 0);

        ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, bartz).accept(mw.buildGameContext(true));

        assertEquals(10000, mw.effectiveP1ForwardPower(0));
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
    }

    @Test
    void boostsAppliedAfterDualWieldStackOnTopOfTheNewBasePower() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 5, 7000);
        placeDamagedP1Forward(mw, bartz, 0);

        ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, bartz).accept(mw.buildGameContext(true));
        mw.buildGameContext(true).boostTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                2000, EnumSet.noneOf(CardData.Trait.class));

        assertEquals(12000, mw.effectiveP1ForwardPower(0), "the +2000 stacks on the 10000 base");
    }

    @Test
    void boostsAppliedBeforeDualWieldSurviveTheBasePowerChange() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 5, 7000);
        placeDamagedP1Forward(mw, bartz, 0);

        mw.buildGameContext(true).boostTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                2000, EnumSet.noneOf(CardData.Trait.class));
        ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, bartz).accept(mw.buildGameContext(true));

        assertEquals(12000, mw.effectiveP1ForwardPower(0),
                "an earlier boost is not wiped out by the base-power change");
    }

    @Test
    void reductionsAppliedAfterDualWieldStillApplyToTheNewBasePower() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 5, 7000);
        placeDamagedP1Forward(mw, bartz, 0);

        ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, bartz).accept(mw.buildGameContext(true));
        mw.buildGameContext(true).reduceTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                3000, EnumSet.noneOf(CardData.Trait.class));

        assertEquals(7000, mw.effectiveP1ForwardPower(0), "the −3000 applies to the 10000 base");
    }

    @Test
    void basePowerOverrideExpiresAtEndOfTurn() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 5, 7000);
        placeDamagedP1Forward(mw, bartz, 0);

        ActionResolver.parse(BARTZ_DUAL_WIELD_TEXT, bartz).accept(mw.buildGameContext(true));
        assertEquals(10000, mw.effectiveP1ForwardPower(0));

        mw.fireEndOfTurnEffects(true);

        assertEquals(7000, mw.effectiveP1ForwardPower(0), "the override lasts only for the turn");
        assertTrue(mw.basePowerOverrides.isEmpty(), "the override entry is dropped, not left to leak");
    }

    // =========================================================================================
    // "Its power becomes N until the end of the turn." (Barbariccia, Diablos, Lulu, Matoya,
    // Penelo, Yagudo) and the self-targeted "[Name]'s power becomes …" (Blue Mage, Mime) both
    // replace the card's BASE power, so boosts and reductions layer on top instead of being
    // wiped out — the same rule Bartz's Dual-Wield follows.
    // =========================================================================================

    private static final String MATOYA_ETF_TEXT =
            "Choose 1 Forward. Its power becomes 4000 until the end of the turn.";

    @Test
    void itsPowerBecomesRoutesThroughTheBasePowerLayer() {
        Consumer<GameContext> fn = ActionResolver.parse(MATOYA_ETF_TEXT, null);
        assertNotNull(fn, "Expected the \"its power becomes N\" wording to parse");

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).setTargetBasePower(t, 4000);
    }

    @Test
    void boostsAppliedAfterItsPowerBecomesStackOnTheNewBase() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 0);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

        mw.buildGameContext(true).setTargetBasePower(t, 4000);
        mw.buildGameContext(true).boostTarget(t, 2000, EnumSet.noneOf(CardData.Trait.class));

        assertEquals(6000, mw.effectiveP1ForwardPower(0), "the +2000 stacks on the 4000 base");
    }

    @Test
    void boostsAppliedBeforeItsPowerBecomesSurviveIt() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 0);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

        mw.buildGameContext(true).boostTarget(t, 2000, EnumSet.noneOf(CardData.Trait.class));
        mw.buildGameContext(true).setTargetBasePower(t, 4000);

        assertEquals(6000, mw.effectiveP1ForwardPower(0),
                "the earlier +2000 is no longer wiped out by the power-becomes effect");
    }

    @Test
    void reductionsAppliedBeforeItsPowerBecomesSurviveIt() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 0);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

        mw.buildGameContext(true).reduceTarget(t, 1000, EnumSet.noneOf(CardData.Trait.class));
        mw.buildGameContext(true).setTargetBasePower(t, 4000);

        assertEquals(3000, mw.effectiveP1ForwardPower(0), "the earlier −1000 still applies");
    }

    @Test
    void itsPowerBecomesAppliesToAnOpponentForwardToo() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        mw.gameState.getIdentity().put(victim, false);
        mw.placeP2CardInForwardZone(victim);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

        mw.buildGameContext(true).setTargetBasePower(t, 4000);

        assertEquals(4000, mw.effectiveP2ForwardPower(0));
    }

    @Test
    void itsPowerBecomesExpiresAtEndOfTurn() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 0);

        mw.buildGameContext(true).setTargetBasePower(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), 4000);
        assertEquals(4000, mw.effectiveP1ForwardPower(0));

        mw.fireEndOfTurnEffects(true);

        assertEquals(9000, mw.effectiveP1ForwardPower(0), "the override lasts only for the turn");
        assertTrue(mw.basePowerOverrides.isEmpty(), "the override entry is dropped, not left to leak");
    }

    @Test
    void sourcePowerBecomesAlsoLeavesEarlierBoostsInPlace() {
        MainWindow mw = new MainWindow();
        CardData mime = makeForward("Mime", "Earth", 2, 4000);
        placeDamagedP1Forward(mw, mime, 0);

        mw.buildGameContext(true).boostTarget(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
                1000, EnumSet.noneOf(CardData.Trait.class));
        mw.buildGameContext(true).setSourceForwardBasePower(mime, 3000,
                EnumSet.noneOf(CardData.Trait.class));

        assertEquals(4000, mw.effectiveP1ForwardPower(0),
                "Mime copies a 3000 base and keeps the +1000 it was already carrying");
    }

    // =========================================================================================
    // Wakka 1-216S, Status Reels 《S》《Water》: "Choose 1 Forward. Until the end of the turn, it
    // loses all its abilities and its power becomes 1000."
    //
    // With the duration clause leading, FOLLOWUP_LOSE_ALL_ABILITIES_EOT's "abilities until end of
    // turn" adjacency fails and FOLLOWUP_POWER_REDUCE_UNTIL matched "Until …, it loses" with empty
    // amount and trait groups — so the ability wipe AND the power change were both silently
    // dropped, leaving a no-op reduction.
    // =========================================================================================

    private static final String WAKKA_STATUS_REELS_TEXT =
            "Choose 1 Forward. Until the end of the turn, it loses all its abilities "
            + "and its power becomes 1000.";

    @Test
    void statusReelsWipesAbilitiesAndSetsBasePower() {
        Consumer<GameContext> fn = ActionResolver.parse(WAKKA_STATUS_REELS_TEXT, null);
        assertNotNull(fn, "Expected Status Reels to parse");

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
        verify(ctx).setTargetBasePower(t, 1000);
    }

    @Test
    void statusReelsIsNoLongerMisreadAsABarePowerReduction() {
        assertEquals("ChooseCharacter / LoseAllAbilitiesAndPowerBecomes",
                ActionResolver.fullDescription(WAKKA_STATUS_REELS_TEXT, null),
                "the combined clause must win over the bare power-reduction pattern");
    }

    @Test
    void trailingDurationWordOrderParsesTheSameWay() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. It loses all its abilities and its power becomes 1000 "
                + "until the end of the turn.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
        verify(ctx).setTargetBasePower(t, 1000);
    }

    @Test
    void plainLoseAllAbilitiesFollowupStillParsesOnItsOwn() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. It loses all its abilities until the end of the turn.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        fn.accept(ctx);

        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
        verify(ctx, never()).setTargetBasePower(any(), anyInt());
    }

    @Test
    void statusReelsAppliesBothHalvesOnTheField() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForwardWithTraits("Victim", "Fire", 9000,
                Set.of(CardData.Trait.BRAVE));
        mw.gameState.getIdentity().put(victim, false);
        mw.placeP2CardInForwardZone(victim);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

        GameContext ctx = mw.buildGameContext(true);
        ctx.targetLoseAllAbilitiesUntilEndOfTurn(t);
        ctx.setTargetBasePower(t, 1000);

        assertEquals(1000, mw.effectiveP2ForwardPower(0));
        assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE), "Brave is suppressed with the rest");
    }

    @Test
    void statusReelsPowerDropBreaksAnAlreadyDamagedForward() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeDamagedP1Forward(mw, victim, 5000);

        mw.buildGameContext(true).setTargetBasePower(
                new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), 1000);

        assertTrue(mw.p1ForwardCards.isEmpty(), "damage 5000 ≥ power 1000 — Victim must break");
    }

    // =========================================================================================
    // Shadow Lord 12-071R, 《Earth》: "Until the end of the turn, Shadow Lord gains Brave and
    // \"EX Bursts of cards put into the Damage Zone due to Shadow Lord cannot be used.\""
    //
    // The quoted clause is source-scoped, not resolution-scoped: it follows Shadow Lord for the
    // rest of the turn, so it needs its own primitive rather than the existing per-ability
    // suppressExBurstsThisAbility flag.
    // =========================================================================================

    private static final String SHADOW_LORD_TEXT =
            "Until the end of the turn, Shadow Lord gains Brave and \"EX Bursts of cards put "
            + "into the Damage Zone due to Shadow Lord cannot be used.\"";

    @Test
    void shadowLordGrantsBraveAndSourceScopedExBurstSuppression() {
        CardData shadowLord = mock(CardData.class);
        when(shadowLord.name()).thenReturn("Shadow Lord");

        Consumer<GameContext> fn = ActionResolver.parse(SHADOW_LORD_TEXT, shadowLord);
        assertNotNull(fn, "Expected Shadow Lord's 《Earth》 ability to parse");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).boostSourceForward(shadowLord, 0, EnumSet.of(CardData.Trait.BRAVE));
        verify(ctx).grantSelfExBurstSuppression(shadowLord);
        verify(ctx, never()).suppressExBurstsThisAbility();
    }

    @Test
    void shadowLordDoesNotFireWhenSourceNameDoesNotMatch() {
        CardData other = mock(CardData.class);
        when(other.name()).thenReturn("Not Shadow Lord");

        assertNull(ActionResolver.parse(SHADOW_LORD_TEXT, other),
                "the quoted clause names Shadow Lord — it must not resolve for another card");
    }

    @Test
    void grantedSuppressionIsRecordedAndExpiresAtEndOfTurn() {
        MainWindow mw = new MainWindow();
        CardData shadowLord = makeForward("Shadow Lord", "Earth", 2, 9000);
        placeDamagedP1Forward(mw, shadowLord, 0);

        ActionResolver.parse(SHADOW_LORD_TEXT, shadowLord).accept(mw.buildGameContext(true));

        assertTrue(mw.exBurstSuppressingSources.containsKey(shadowLord));
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "Brave is granted alongside");

        mw.fireEndOfTurnEffects(true);

        assertFalse(mw.exBurstSuppressingSources.containsKey(shadowLord),
                "the suppression lasts only for the turn");
    }

    @Test
    void damageCreditedToTheSuppressorSuppressesTheExBurst() {
        MainWindow mw = new MainWindow();
        CardData shadowLord = makeForward("Shadow Lord", "Earth", 2, 9000);
        placeDamagedP1Forward(mw, shadowLord, 0);
        ActionResolver.parse(SHADOW_LORD_TEXT, shadowLord).accept(mw.buildGameContext(true));

        assertTrue(mw.exBurstSuppressedBy(shadowLord, makeForward("Burst", "Fire", 5, 7000)),
                "damage dealt by Shadow Lord suppresses the revealed card's EX Burst");
    }

    @Test
    void damageCreditedToAnotherCardStillTriggersTheExBurst() {
        MainWindow mw = new MainWindow();
        CardData shadowLord = makeForward("Shadow Lord", "Earth", 2, 9000);
        CardData bystander  = makeForward("Bystander", "Earth", 2, 5000);
        placeDamagedP1Forward(mw, shadowLord, 0);
        ActionResolver.parse(SHADOW_LORD_TEXT, shadowLord).accept(mw.buildGameContext(true));

        CardData burst = makeForward("Burst", "Fire", 5, 7000);
        assertFalse(mw.exBurstSuppressedBy(bystander, burst), "another attacker's damage is unaffected");
        assertFalse(mw.exBurstSuppressedBy(null, burst), "sourceless damage is unaffected");
    }

    @Test
    void theDamageSourceIsConsumedSoItCannotLeakIntoTheNextPoint() {
        MainWindow mw = new MainWindow();
        CardData shadowLord = makeForward("Shadow Lord", "Earth", 2, 9000);
        placeDamagedP1Forward(mw, shadowLord, 0);

        mw.setPlayerDamageSource(shadowLord);
        assertEquals(shadowLord, mw.consumePlayerDamageSource());
        assertNull(mw.consumePlayerDamageSource(),
                "a second point with no source re-declared must not inherit the first's");
    }

    @Test
    void anUnblockedPartyIsCreditedToItsSuppressingMember() {
        MainWindow mw = new MainWindow();
        CardData ally       = makeForward("Ally", "Earth", 2, 5000);
        CardData shadowLord = makeForward("Shadow Lord", "Earth", 2, 9000);
        placeDamagedP1Forward(mw, ally, 0);
        placeDamagedP1Forward(mw, shadowLord, 0);
        ActionResolver.parse(SHADOW_LORD_TEXT, shadowLord).accept(mw.buildGameContext(true));

        assertEquals(shadowLord, mw.partyExBurstSuppressor(List.of(0, 1), true),
                "one suppressing member is enough to credit the party's damage to it");
        assertNull(mw.partyExBurstSuppressor(List.of(0), true),
                "a party without Shadow Lord credits nobody");
    }

    // =========================================================================================
    // Printed source-scoped EX Burst suppression, the permanent counterpart to Shadow Lord
    // 12-071R's granted clause:
    //   Exdeath 1-122H            "Any card put in the Damage Zone due to Exdeath cannot use its EX Burst."
    //   Arborous Simulacrum 2-118C  same, restricted to cards "of cost 2 or less"
    //   Shadow Lord B-007         the "EX Bursts of cards … cannot be used" wording, printed
    // These are read straight off the source's field abilities — nothing is registered up front.
    // =========================================================================================


    private static final String EXDEATH_TEXT =
            "Any card put in the Damage Zone due to Exdeath cannot use its EX Burst.";
    private static final String ARBOROUS_TEXT =
            "Any card of cost 2 or less put in the Damage Zone due to Arborous Simulacrum "
            + "cannot use its EX Burst.";
    private static final String SHADOW_LORD_PRINTED_TEXT =
            "EX Bursts of cards put into the Damage Zone due to Shadow Lord cannot be used.";

    @Test
    void bothPrintedWordingsAreRecognizedForTheirOwnCard() {
        assertEquals(Integer.MAX_VALUE,
                ActionResolver.exBurstSuppressionMaxCost(EXDEATH_TEXT, "Exdeath"),
                "Exdeath suppresses regardless of cost");
        assertEquals(2,
                ActionResolver.exBurstSuppressionMaxCost(ARBOROUS_TEXT, "Arborous Simulacrum"),
                "Arborous Simulacrum only suppresses cost 2 or less");
        assertEquals(Integer.MAX_VALUE,
                ActionResolver.exBurstSuppressionMaxCost(SHADOW_LORD_PRINTED_TEXT, "Shadow Lord"),
                "the printed Shadow Lord wording is the same rule");
    }

    @Test
    void suppressionDoesNotApplyToADifferentlyNamedSource() {
        assertNull(ActionResolver.exBurstSuppressionMaxCost(EXDEATH_TEXT, "Bartz"),
                "the text names Exdeath — another card's damage is unaffected");
        assertNull(ActionResolver.exBurstSuppressionMaxCost(
                "Any card put in the Damage Zone cannot use its EX Burst.", "Exdeath"),
                "text with no \"due to [Name]\" clause is not a source-scoped suppression");
    }

    @Test
    void exdeathSuppressesTheExBurstOfAnyCostCard() {
        MainWindow mw = new MainWindow();
        CardData exdeath = makeForwardWithFieldAbility("Exdeath", 5, EXDEATH_TEXT);

        assertTrue(mw.exBurstSuppressedBy(exdeath, makeForward("Cheap", "Fire", 1, 2000)));
        assertTrue(mw.exBurstSuppressedBy(exdeath, makeForward("Pricey", "Fire", 9, 9000)));
    }

    @Test
    void arborousSimulacrumOnlySuppressesCheapCards() {
        MainWindow mw = new MainWindow();
        CardData arborous = makeForwardWithFieldAbility("Arborous Simulacrum", 3, ARBOROUS_TEXT);

        assertTrue(mw.exBurstSuppressedBy(arborous, makeForward("Two", "Fire", 2, 3000)),
                "cost 2 is within \"cost 2 or less\"");
        assertFalse(mw.exBurstSuppressedBy(arborous, makeForward("Three", "Fire", 3, 5000)),
                "cost 3 is outside the filter — its EX Burst still fires");
    }

    @Test
    void printedShadowLordWordingWorksWithoutTheGrant() {
        MainWindow mw = new MainWindow();
        CardData printed = makeForwardWithFieldAbility("Shadow Lord", 2, SHADOW_LORD_PRINTED_TEXT);

        assertTrue(mw.exBurstSuppressedBy(printed, makeForward("Burst", "Fire", 5, 7000)));
        assertTrue(mw.exBurstSuppressingSources.isEmpty(),
                "the printed form is read off field abilities, not registered as a grant");
    }

    @Test
    void aSuppressorThatHasLostItsAbilitiesStopsSuppressing() {
        MainWindow mw = new MainWindow();
        CardData exdeath = makeForwardWithFieldAbility("Exdeath", 5, EXDEATH_TEXT);
        CardData burst   = makeForward("Burst", "Fire", 5, 7000);
        assertTrue(mw.exBurstSuppressedBy(exdeath, burst));

        mw.lostAbilitiesCards.add(exdeath);

        assertFalse(mw.exBurstSuppressedBy(exdeath, burst),
                "\"loses all abilities\" takes the printed suppression with it");
    }

    @Test
    void aPrintedSuppressorIsFoundInAnUnblockedParty() {
        MainWindow mw = new MainWindow();
        CardData ally    = makeForward("Ally", "Earth", 2, 5000);
        CardData exdeath = makeForwardWithFieldAbility("Exdeath", 5, EXDEATH_TEXT);
        placeDamagedP1Forward(mw, ally, 0);
        placeDamagedP1Forward(mw, exdeath, 0);

        assertEquals(exdeath, mw.partyExBurstSuppressor(List.of(0, 1), true));
    }

    // =========================================================================================
    // Back Attack — "Like Summons and abilities, this card can be played during either player's
    // Attack Phase or Main Phase."  The trait was parsed but inert: a Back Attack Character was
    // still restricted to its controller's own Main Phase, like any other Character.  It must now
    // share the Summons' cast timing — every priority window in either player's Main or Attack
    // Phase — while keeping every other cast requirement (cost, name conflict, slot, cast limit).
    // =========================================================================================

    private static final String JINNAI_TEXT =
            "Back Attack[[br]] First Strike[[br]] "
            + "When Jinnai enters the field, choose 1 Forward opponent controls. Deal it 4000 damage.";

    private static final String CARBUNCLE_TEXT =
            "Back Attack (Like Summons and abilities, this card can be played during either "
            + "player's Attack Phase or Main Phase.)";

    private static final String GOGO_BACK_ATTACK_TEXT =
            "Back Attack[[br]]You can only cast Gogo during your opponent's turn.[[br]]"
            + "When Gogo enters the field due to your cast, choose 1 auto-ability triggered from "
            + "your opponent's Forward of cost 4 or less. Gogo triggers the same auto-ability.";

    /** Drives the game to {@code phase} on {@code player}'s turn and syncs the phase tracker. */
    /**
     * Puts two cards of {@code element} in P1's hand, whose discard pays up to 4 CP — enough for
     * the 3-cost Back Attack fixtures here. A priority window only stays open for a card P1 could
     * actually cast, so one that tests the window needs the card to be affordable.
     */
    private static void addCpFodder(MainWindow mw, String element) {
        mw.gameState.getP1Hand().add(makeForward("Fodder A", element, 5, 1000));
        mw.gameState.getP1Hand().add(makeForward("Fodder B", element, 5, 1000));
    }

    @Test
    void backAttackGrantsSummonCastTimingToACharacter() {
        assertTrue(makeTraitCard("Jinnai", "Wind", "Forward", JINNAI_TEXT).castsAtSummonSpeed());
        assertTrue(makeTraitCard("Carbuncle", "Earth", "Backup", CARBUNCLE_TEXT).castsAtSummonSpeed(),
                "the reminder-text-only printing carries the trait too");
        assertTrue(makeTraitCard("Wicked Mask", "Earth", "Monster", "Back Attack").castsAtSummonSpeed(),
                "Back Attack appears on Monsters as well as Forwards and Backups");

        assertTrue(makeForward("Grunt", "Fire", 2, 5000).isSummon() == false);
        assertFalse(makeForward("Grunt", "Fire", 2, 5000).castsAtSummonSpeed(),
                "an ordinary Character is Main-Phase-only");
        assertTrue(makeTraitCard("Ifrit", "Fire", "Summon", "Choose 1 Forward. Deal it 7000 damage.")
                .castsAtSummonSpeed(), "Summons have the timing by card type");
    }

    @Test
    void backAttackCharacterIsCastableDuringOpponentsMainPhase() {
        MainWindow mw = new MainWindow();
        CardData jinnai = makeTraitCard("Jinnai", "Wind", "Forward", JINNAI_TEXT);
        CardData grunt  = makeForward("Grunt", "Fire", 2, 5000);

        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
        // P2 has not yet passed, so nobody may act.
        assertFalse(mw.castTimingWindowOpen(jinnai), "no window before P2 passes priority");

        // In hand and affordable, so the window has something to be spent on and does not pass itself.
        mw.gameState.getP1Hand().add(jinnai);
        addCpFodder(mw, "Wind");
        mw.offerP1MainPhasePriority(() -> {}, () -> {});
        assertTrue(mw.castTimingWindowOpen(jinnai), "Back Attack may be cast in P2's Main Phase");
        assertFalse(mw.castTimingWindowOpen(grunt),  "an ordinary Forward may not");
    }

    @Test
    void backAttackCharacterIsCastableAtAnAttackPhasePriorityWindow() {
        MainWindow mw = new MainWindow();
        CardData jinnai = makeTraitCard("Jinnai", "Wind", "Forward", JINNAI_TEXT);
        CardData grunt  = makeForward("Grunt", "Fire", 2, 5000);

        // P1's own Attack Preparation.
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
        mw.attackSubStep = 0;
        assertTrue(mw.p1MayActInAttackPhase());
        assertTrue(mw.castTimingWindowOpen(jinnai), "Back Attack may be cast in the Attack Phase");
        assertFalse(mw.castTimingWindowOpen(grunt),  "an ordinary Forward may not");

        // P2's Attack Phase, with P1 holding the Attack Preparation priority window.
        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);
        mw.gameState.getP1Hand().add(jinnai);
        addCpFodder(mw, "Wind");
        mw.offerP1AttackPrepPriority(() -> {});
        assertTrue(mw.castTimingWindowOpen(jinnai), "Back Attack may be cast during P2's Attack Phase");
        assertFalse(mw.castTimingWindowOpen(grunt));
    }

    @Test
    void ordinaryCastTimingIsUnchanged() {
        MainWindow mw = new MainWindow();
        CardData jinnai = makeTraitCard("Jinnai", "Wind", "Forward", JINNAI_TEXT);
        CardData grunt  = makeForward("Grunt", "Fire", 2, 5000);

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertTrue(mw.castTimingWindowOpen(grunt),  "P1's own Main Phase is open to everything");
        assertTrue(mw.castTimingWindowOpen(jinnai));

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.END);
        assertFalse(mw.castTimingWindowOpen(grunt),  "the End Phase is not a cast window");
        assertFalse(mw.castTimingWindowOpen(jinnai), "not even for Back Attack — it is neither Main nor Attack");
    }

    @Test
    void aBackAttackCardInHandEarnsAPriorityStopInsteadOfAnAutoPass() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);

        // Nothing to act with: the checkpoint passes itself so combat does not stall.
        boolean[] passed = { false };
        mw.offerP1AttackPrepPriority(() -> passed[0] = true);
        assertTrue(passed[0], "an empty board and hand auto-passes the priority window");

        // A Back Attack card in hand that P1 can pay for is now something the window could be spent on.
        mw.gameState.getP1Hand().add(makeTraitCard("Jinnai", "Wind", "Forward", JINNAI_TEXT));
        addCpFodder(mw, "Wind");
        boolean[] passedAgain = { false };
        mw.offerP1AttackPrepPriority(() -> passedAgain[0] = true);
        assertFalse(passedAgain[0], "P1 keeps the window to consider casting the Back Attack card");
    }

    @Test
    void gogoCombinesBackAttackTimingWithItsOpponentTurnOnlyRestriction() {
        CardData gogo = makeTraitCard("Gogo", "Water", "Forward", GOGO_BACK_ATTACK_TEXT);
        assertTrue(gogo.castsAtSummonSpeed());
        CastRestriction cr = gogo.castRestriction();
        assertNotNull(cr);
        assertTrue(cr.opponentTurnOnly(), "\"only cast Gogo during your opponent's turn\"");

        MainWindow mw = new MainWindow();

        // P1's own Main Phase: the timing window is open, but the card's own restriction shuts it.
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertTrue(mw.castTimingWindowOpen(gogo));
        assertFalse(mw.castRestrictionMet(gogo), "Gogo may not be cast on P1's own turn");

        // P2's Main Phase with priority: both halves agree, which is the only time Gogo is castable.
        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
        // In hand and affordable, so the window has something to be spent on and does not pass itself.
        mw.gameState.getP1Hand().add(gogo);
        addCpFodder(mw, "Water");
        mw.offerP1MainPhasePriority(() -> {}, () -> {});
        assertTrue(mw.castTimingWindowOpen(gogo));
        assertTrue(mw.castRestrictionMet(gogo));
    }

    // =========================================================================================
    // "Per turn" cast tracking is scoped to a single turn, and each player gets a fresh allowance
    // on every turn — not only their own.  P1's counters were cleared just once, at the start of
    // P1's turn, so casts made on P1's own turn carried across the boundary and were still counted
    // while P1 held priority during P2's turn: after casting 2 cards under Ace 12-118L, P1 could
    // not cast a Summon or a Back Attack Character on the opponent's turn at all.
    // =========================================================================================

    private static final String ACE_CAST_LIMIT_TEXT = "You can only cast up to 2 cards per turn.";

    @Test
    void castTrackingIsClearedWhenP1sTurnEnds() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.END);

        mw.p1Turn.cardsCastThisTurn = 2;
        mw.p1Turn.summonCastThisTurn = true;
        mw.p1Turn.castJobsThisTurn.add("dragoon");
        mw.p1Turn.castNamesThisTurn.add("kain");
        mw.p1Turn.castCountByNameThisTurn.put("kain", 1);

        mw.opponent = new ComputerPlayer(mw);
        mw.onNextPhase();                    // END → P2's turn
        mw.gameState.setP1GameOver(true);    // parks the CPU's queued turn timer before it can fire

        assertEquals(0, mw.p1Turn.cardsCastThisTurn, "the count refreshes for the turn now beginning");
        assertFalse(mw.p1Turn.summonCastThisTurn);
        assertTrue(mw.p1Turn.castJobsThisTurn.isEmpty());
        assertTrue(mw.p1Turn.castNamesThisTurn.isEmpty());
        assertTrue(mw.p1Turn.castCountByNameThisTurn.isEmpty());
    }

    @Test
    void aceCastLimitDoesNotFollowP1IntoTheOpponentsTurn() {
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(makeFieldAbilityCard("Ace", "Light", "Forward", ACE_CAST_LIMIT_TEXT));
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.END);

        mw.p1Turn.cardsCastThisTurn = 2;
        assertTrue(mw.p1CastLimitReached(), "two casts on P1's own turn exhausts Ace's limit for that turn");

        mw.opponent = new ComputerPlayer(mw);
        mw.onNextPhase();                    // END → P2's turn
        mw.gameState.setP1GameOver(true);

        assertFalse(mw.p1CastLimitReached(),
                "P2's turn is a new turn — P1 may again cast Summons and Back Attack Characters");
    }

    @Test
    void castTrackingIsClearedAgainWhenP1sNextTurnBegins() {
        // The start-of-turn reset still matters in the other direction: casts P1 made while holding
        // priority during P2's turn belong to that turn, not to P1's.
        MainWindow mw = new MainWindow();
        mw.p1Turn.cardsCastThisTurn = 2;
        mw.p1Turn.summonCastThisTurn = true;
        mw.p1Turn.castNamesThisTurn.add("jinnai");

        mw.p1Turn.resetCastTracking();

        assertEquals(0, mw.p1Turn.cardsCastThisTurn);
        assertFalse(mw.p1Turn.summonCastThisTurn);
        assertTrue(mw.p1Turn.castNamesThisTurn.isEmpty());
    }

    // =========================================================================================
    // Titania 13-132S: "You can only cast Titania if you have a Forward, Backup, Monster and a
    // Summon in your Break Zone."  castRestrictionMet only ever read P1's zones, and the CPU's
    // planner never called it at all — so P2 could cast Titania (and every other restricted card)
    // with an empty Break Zone, while P1 was correctly held to the condition.
    // =========================================================================================

    private static final String TITANIA_TEXT =
            "You can only cast Titania if you have a Forward, Backup, Monster and a Summon in your "
            + "Break Zone (before paying the cost for Titania).[[br]]When Titania enters the field, "
            + "choose up to 2 Characters opponent controls. Dull them and Freeze them.";

    private static CardData makeTitania() {
        return makeTraitCard("Titania", "Water", "Forward", TITANIA_TEXT);
    }

    /** Fills {@code bz} with one card of each named type. */
    private static void stockBreakZone(List<CardData> bz, String... types) {
        for (String t : types) bz.add(makeTraitCard("BZ " + t, "Fire", t, ""));
    }

    @Test
    void titaniaBreakZoneRequirementIsReadFromTheCastersOwnZones() {
        MainWindow mw = new MainWindow();
        CardData titania = makeTitania();

        CastRestriction cr = titania.castRestriction();
        assertNotNull(cr);
        assertEquals(Set.of("Forward", "Backup", "Monster", "Summon"), cr.requiredBZTypes());

        // Neither player qualifies on an empty board.
        assertFalse(mw.castRestrictionMet(titania, true));
        assertFalse(mw.castRestrictionMet(titania, false));

        // Stocking P1's Break Zone must not let P2 cast it — the bug was reading P1's zones
        // regardless of who was casting.
        stockBreakZone(mw.gameState.getP1BreakZone(), "Forward", "Backup", "Monster", "Summon");
        assertTrue(mw.castRestrictionMet(titania, true));
        assertFalse(mw.castRestrictionMet(titania, false),
                "P2's requirement is P2's Break Zone, not P1's");

        // P2 with three of the four types still falls short — the reported case was a missing Monster.
        stockBreakZone(mw.gameState.getP2BreakZone(), "Forward", "Backup", "Summon");
        assertFalse(mw.castRestrictionMet(titania, false), "no Monster in P2's Break Zone");

        stockBreakZone(mw.gameState.getP2BreakZone(), "Monster");
        assertTrue(mw.castRestrictionMet(titania, false));
    }

    @Test
    void turnRelativeCastRestrictionsAreRelativeToTheCaster() {
        MainWindow mw = new MainWindow();
        // Gogo 27-099H — "You can only cast Gogo during your opponent's turn."
        CardData gogo = makeTraitCard("Gogo", "Water", "Forward", GOGO_BACK_ATTACK_TEXT);

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertFalse(mw.castRestrictionMet(gogo, true),  "P1 may not cast it on P1's own turn");
        assertTrue(mw.castRestrictionMet(gogo, false),  "but P2 may, since it is P2's opponent's turn");

        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
        assertTrue(mw.castRestrictionMet(gogo, true));
        assertFalse(mw.castRestrictionMet(gogo, false));
    }

    @Test
    void theCpuWillNotPlanACastItCannotLegallyMake() {
        MainWindow mw = new MainWindow();
        CardData titania = makeTitania();
        mw.gameState.getP2Hand().add(titania);
        // Enough CP that affordability is never what blocks the plan.
        for (String e : Elements.ALL) mw.gameState.addP2Cp(e, 10);

        ComputerPlayer cpu = new ComputerPlayer(mw);
        assertFalse(cpu.hasLegalHandCast(),
                "P2's Break Zone is empty, so Titania is not a legal cast");

        stockBreakZone(mw.gameState.getP2BreakZone(), "Forward", "Backup", "Monster", "Summon");
        assertTrue(cpu.hasLegalHandCast(),
                "with all four types in the Break Zone the CPU may plan it");
    }

    // =========================================================================================
    // Chocobo 1-075C / 4-062C (+3000) and 1-076C (+2000): "When Chocobo forms a party and
    // attacks, Chocobo and all the Forwards forming a party with it gain +N power until the end
    // of the turn."  The "party attacks" trigger already parsed and fired; what did not resolve
    // was this phrasing of the effect.  It names the same set as the "all Forwards in that party"
    // wording already handled (Gippal, Celestia, Chocobo 9-050C) — the card forming the party is
    // itself in it — so both now route to applyCurrentPartyForwardsPowerBoost.
    // =========================================================================================

    private static final String CHOCOBO_PARTY_TEXT =
            "When Chocobo forms a party and attacks, Chocobo and all the Forwards forming a party "
            + "with it gain +3000 power until the end of the turn.";

    @Test
    void chocoboPartyBoostParsesAsAPartyAttackTrigger() {
        CardData chocobo = makeTraitCard("Chocobo", "Wind", "Forward", CHOCOBO_PARTY_TEXT);
        assertEquals(1, chocobo.autoAbilities().size());
        AutoAbility aa = chocobo.autoAbilities().get(0);
        assertEquals("party attacks", aa.trigger());
        assertEquals("Chocobo", aa.triggerCard());
        assertNotNull(ActionResolver.parse(aa.effectText(), chocobo),
                "the \"[self] and all the Forwards forming a party with it\" effect must resolve");
    }

    @Test
    void chocoboPartyBoostLiftsEveryMemberOfTheAttackingParty() {
        MainWindow mw = new MainWindow();
        CardData chocobo = makeTraitCard("Chocobo", "Wind", "Forward", CHOCOBO_PARTY_TEXT);
        CardData ally    = makeForward("Ally", "Wind", 3, 7000);
        CardData bystander = makeForward("Bystander", "Wind", 3, 7000);
        mw.placeCardInForwardZone(chocobo);   // idx 0
        mw.placeCardInForwardZone(ally);      // idx 1
        mw.placeCardInForwardZone(bystander); // idx 2
        for (CardData c : List.of(chocobo, ally, bystander)) mw.gameState.getIdentity().put(c, true);

        int chocoboBase   = mw.effectiveP1ForwardPower(0);
        int allyBase      = mw.effectiveP1ForwardPower(1);
        int bystanderBase = mw.effectiveP1ForwardPower(2);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(true, List.of(chocobo, ally));

        assertEquals(chocoboBase + 3000, mw.effectiveP1ForwardPower(0),
                "Chocobo boosts itself — it is a member of the party it formed");
        assertEquals(allyBase + 3000, mw.effectiveP1ForwardPower(1),
                "and every Forward forming the party with it");
        assertEquals(bystanderBase, mw.effectiveP1ForwardPower(2),
                "a Forward outside the party is untouched");
    }

    // =========================================================================================
    // Benedikta 29-053L: "When Benedikta enters the field, choose up to 2 Wind Backups.
    // Activate them."
    //
    // No parser work: ChooseCharacter already reaches the Backup zone with an element filter, and
    // "Activate them." is an existing followup. What this pins is that the pieces compose into the
    // right selection — the card is Wind, and an element filter dropped on the floor would let it
    // activate anything. The corpus text reads "choose up 2", missing the printed "to"; that is a
    // data defect fixed in the ETL, so the ability is tested against what the card actually says.
    // =========================================================================================

    @Test
    void benediktaActivatesUpToTwoWindBackups() {
        GameContext ctx = mock(GameContext.class);
        // Without this the mock hands back an empty preloaded list and the selection no-ops.
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget one = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
        ForwardTarget two = new ForwardTarget(true, 3, ForwardTarget.CardZone.BACKUP);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(new ArrayList<>(List.of(one, two)));

        List<AutoAbility> autos = CardData.parseAutoAbilities(
                "When Benedikta enters the field, choose up to 2 Wind Backups. Activate them.");
        assertEquals(1, autos.size());
        assertEquals("enters the field", autos.get(0).trigger());

        Consumer<GameContext> fn = ActionResolver.parse(autos.get(0).effectText(),
                makeForward("Benedikta", "Wind", 4, 8000));
        assertNotNull(fn, "the effect has to resolve, not just split off the trigger");
        fn.accept(ctx);

        verify(ctx).selectCharacters(eq(2), eq(true), anyBoolean(), anyBoolean(), any(), eq("Wind"),
                anyInt(), any(), anyInt(), any(),
                eq(false), eq(true), eq(false),          // Backups only — not Forwards, not Monsters
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
        verify(ctx).activateTarget(one);
        verify(ctx).activateTarget(two);
    }

    // =========================================================================================
    // "You can play 2 or more Card Name X onto the field" is a permission its own controller
    // holds, so the uniqueness rule has to read it from that player's field.
    //
    // isMultiNameExceptionActive scanned P1's zones whoever was asking, and the rule process hid
    // that by only consulting it when the incoming card was P1's. The result was that P2 lost a
    // second copy to a rule a card on their own field says does not apply to them — and, had the
    // guard not been there, P1's granter would have licensed P2's duplicate instead.
    // =========================================================================================

    private static final String MULTI_NAME_GRANT =
            "You can play 2 or more Card Name Cid onto the field.";

    @Test
    void aMultiNameGrantOnP2sFieldProtectsP2sSecondCopy() {
        MainWindow mw = new MainWindow();
        mw.placeP2CardInFirstBackupSlot(
                makeFieldAbilityCard("Cid Grantor", "Fire", "Backup", MULTI_NAME_GRANT));

        placeP2Forward(mw, makeForward("Cid", "Fire", 3, 7000));
        placeP2Forward(mw, makeForward("Cid", "Fire", 3, 7000));

        assertEquals(2, mw.p2ForwardCards.size(),
                "the grant is on P2's own field, so both copies stay");
    }

    @Test
    void withoutTheGrantP2sSecondCopyStillGoesToTheBreakZone() {
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("Cid", "Fire", 3, 7000));
        placeP2Forward(mw, makeForward("Cid", "Fire", 3, 7000));

        assertEquals(0, mw.p2ForwardCards.size(),
                "with no grant anywhere the uniqueness rule applies to P2, taking both copies");
    }

    @Test
    void aMultiNameGrantOnP1sFieldDoesNotLicenseP2sDuplicate() {
        MainWindow mw = new MainWindow();
        mw.placeCardInFirstBackupSlot(
                makeFieldAbilityCard("Cid Grantor", "Fire", "Backup", MULTI_NAME_GRANT));

        placeP2Forward(mw, makeForward("Cid", "Fire", 3, 7000));
        placeP2Forward(mw, makeForward("Cid", "Fire", 3, 7000));

        assertEquals(0, mw.p2ForwardCards.size(),
                "the permission belongs to P1 — reading it for P2 is the same seat mix-up in reverse");
    }

    // =========================================================================================
    // The rule takes both copies, and it has to empty the whole slot when it does.
    //
    // Two same-named Backups (Gnash 18-046 then Gnash 20-052) left the first copy still painted in
    // its slot while the second seated itself in the next one along. Two faults met there: the rule
    // spared the arriving copy instead of breaking it alongside the resident one, and the Backup
    // branch nulled the slot's card without nulling its art URL — which is the field
    // refreshP2BackupSlot reads to decide whether the slot is empty, so it kept drawing a card that
    // had already gone to the Break Zone.
    // =========================================================================================

    @Test
    void twoSameNamedBackupsBothLeaveAndNeitherGoesOnPaintingItsSlot() {
        MainWindow mw = new MainWindow();
        CardData first  = makeFieldAbilityCard("Gnash", "Water", "Backup", "");
        CardData second = makeFieldAbilityCard("Gnash", "Water", "Backup", "");
        mw.gameState.getIdentity().put(first,  false);
        mw.gameState.getIdentity().put(second, false);

        // Seat the resident copy the way the real app leaves a slot — card and art together, which
        // is the state the stale-URL fault needs to show itself.
        mw.p2BackupCards[0]  = first;
        mw.p2BackupUrls[0]   = "gnash-18-046.png";
        mw.p2BackupStates[0] = CardState.DULL;

        mw.placeP2CardInFirstBackupSlot(second);

        assertNull(mw.p2BackupCards[0], "the resident copy leaves the field");
        assertNull(mw.p2BackupUrls[0],
                "and its art leaves with it — a surviving URL keeps the slot painting a broken card");
        assertNull(mw.p2BackupCards[1], "the arriving copy goes too: the rule takes both, not one");
        assertNull(mw.p2BackupUrls[1]);
        assertTrue(mw.gameState.getP2BreakZone().contains(first),  "resident copy → Break Zone");
        assertTrue(mw.gameState.getP2BreakZone().contains(second), "arriving copy → Break Zone");
    }

    @Test
    void aLoneBackupIsLeftAloneByTheUniquenessRule() {
        MainWindow mw = new MainWindow();
        CardData only = makeFieldAbilityCard("Gnash", "Water", "Backup", "");
        mw.gameState.getIdentity().put(only, false);

        mw.placeP2CardInFirstBackupSlot(only);

        assertSame(only, mw.p2BackupCards[0],
                "a card overlaps its own name, so the rule must not fire on a single copy");
        assertTrue(mw.gameState.getP2BreakZone().isEmpty());
    }
}
