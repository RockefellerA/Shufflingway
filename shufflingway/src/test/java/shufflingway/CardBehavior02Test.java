package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior02Test extends CardBehaviorSupport {

    // =========================================================================================
    // Dragoon 6-104C: "When Dragoon enters the field, choose 1 Forward. It gains First Strike
    // until the end of the turn."  Three defects surfaced from one game log:
    //   1. the AI aimed the buff at the human's Forward (unqualified "choose 1 Forward" made it
    //      prefer the opponent, which is only right for harmful effects);
    //   2. the log printed the raw enum ("First_strike");
    //   3. a First Strike blow that failed to break its target dropped the return damage entirely.
    // =========================================================================================

    private static final String DRAGOON_ETF_TEXT =
            "choose 1 Forward. It gains First Strike until the end of the turn.";

    // =========================================================================================
    // The uniqueness rule gate on priming is per player, not per board.
    //
    // Priming is blocked when it would immediately break the card it just fetched. That check
    // used to scan both fields, so an opponent controlling the target locked you out of priming
    // your own copy — a board both players are entitled to. The rule process it mirrors,
    // sendToBreakZoneByUniquenessRule, walks one side's zones only.
    // =========================================================================================

    @Test
    void anOpponentsCopyDoesNotBlockPrimingYourOwn() {
        MainWindow mw = new MainWindow();
        mw.placeP2CardInForwardZone(makeForward("Odin", "Ice", 5, 9000));

        assertFalse(mw.priming.primingTargetOnField("Odin", true),
                "both players may control an Odin, so the opponent's must not gate P1's prime");
        assertTrue(mw.priming.primingTargetOnField("Odin", false),
                "the copy is P2's own, so it does gate P2 priming into that name");
    }

    @Test
    void yourOwnCopyStillBlocksPriming() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Odin", "Ice", 5, 9000));

        assertTrue(mw.priming.primingTargetOnField("Odin", true),
                "priming into a name you already control would break it on arrival");
        assertFalse(mw.priming.primingTargetOnField("Odin", false),
                "and it is no constraint at all on the opponent");
    }

    // Every version of the target in the deck is asked, not just the first one listed: versions
    // of one name can disagree about whether they clash.

    /** A Forward printed as {@code number}, a multicard or not. */
    private static CardData primingVersion(String name, String number, boolean multicard) {
        return new CardData("https://fftcg.cdn.sewest.net/images/cards/full/" + number + "_eg.jpg",
                name, "Ice", 5, 9000, "Forward", false, 0, false, multicard,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    @Test
    void inTitleALaterVersionWithAnotherNumberStillAllowsPriming() {
        MainWindow mw = new MainWindow();
        mw.setGameFormat(DeckFormat.TITLE);
        placeP1Forward(mw, primingVersion("Cloud", "1-182S", false));
        mw.gameState.getP1MainDeck().addLast(primingVersion("Cloud", "1-182S", false));   // listed first, clashes
        mw.gameState.getP1MainDeck().addLast(primingVersion("Cloud", "11-083R", false));  // a different number
        assertFalse(mw.priming.primingTargetOnField("Cloud", true),
                "11-083R can arrive beside 1-182S, so the first version listed must not decide");
    }

    @Test
    void inTitleOnlyClashingVersionsBlockPriming() {
        MainWindow mw = new MainWindow();
        mw.setGameFormat(DeckFormat.TITLE);
        placeP1Forward(mw, primingVersion("Cloud", "1-182S", false));
        mw.gameState.getP1MainDeck().addLast(primingVersion("Cloud", "1-182S", false));
        assertTrue(mw.priming.primingTargetOnField("Cloud", true));
    }

    @Test
    void aMulticardVersionAllowsPrimingWhereverItIsListed() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, primingVersion("Moogle", "2-001C", false));
        mw.gameState.getP1MainDeck().addLast(primingVersion("Moogle", "2-001C", false));   // clashes by name
        mw.gameState.getP1MainDeck().addLast(primingVersion("Moogle", "9-050C", true));    // exempt
        assertFalse(mw.priming.primingTargetOnField("Moogle", true),
                "the multicard version is exempt from the rule, so priming into it is legal");
    }

    // =========================================================================================
    // Priming is a Main Phase action: its controller's own Main Phase, Stack empty. The gate used
    // to read the phase alone, and the phase belongs to the game rather than to a player — P2's
    // Main Phase is a Main Phase to P1 too — so P1 could prime on the opponent's turn at any
    // priority window they were handed, and in response to something on the Stack.
    // =========================================================================================

    @Test
    void primingIsOfferedInYourOwnMainPhaseWithAnEmptyStack() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertTrue(mw.priming.primingTimingWindowOpen(true), "Main Phase 1 on your own turn");

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_2);
        assertTrue(mw.priming.primingTimingWindowOpen(true), "and Main Phase 2 likewise");
    }

    @Test
    void primingIsNotOfferedOnTheOpponentsTurn() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
        assertFalse(mw.priming.primingTimingWindowOpen(true),
                "P2's Main Phase is still a Main Phase — the turn player is what decides");

        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_2);
        assertFalse(mw.priming.primingTimingWindowOpen(true), "and the same for their Main Phase 2");
    }

    @Test
    void primingIsNotOfferedOutsideAMainPhase() {
        MainWindow mw = new MainWindow();
        for (GameState.GamePhase phase : List.of(GameState.GamePhase.ACTIVE, GameState.GamePhase.DRAW,
                GameState.GamePhase.ATTACK, GameState.GamePhase.END)) {
            advanceTo(mw, GameState.Player.P1, phase);
            assertFalse(mw.priming.primingTimingWindowOpen(true), phase + " is not a Main Phase");
        }
    }

    @Test
    void primingIsNotOfferedWhileTheStackHolds() {
        MainWindow mw = new MainWindow();
        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        CardData summon = makeSummon("Firaga", "Fire", 2, "Choose 1 Forward. Deal it 7000 damage.");
        mw.gameState.pushStack(new StackEntry(summon, null, null, true, 0, false, null, false,
                false, 0, 0, null));

        assertFalse(mw.priming.primingTimingWindowOpen(true),
                "a Main Phase action waits for the Stack to empty");
    }

    // =========================================================================================
    // The Priming payment dialog's running total. Its element segments and its generic "any"
    // segment were joined by hand against a "first segment?" flag the generic branch never
    // cleared, so a cost with no element in it — Dion 24-109R's 《3》 — printed the
    // nothing-to-pay fallback straight onto the end of its own segment: "(any: 3/3free)".
    // =========================================================================================

    @Test
    void primeCpLabelReadsAGenericOnlyCost() {
        // Dion 24-109R — Priming "Bahamut (XVI)" -- 《3》, four CP produced against it.
        assertEquals("Prime CP: 4 / 3  (any: 3/3)",
                Priming.primeCpLabel(4, 3, new String[0], Map.of(), Map.of(), 4, 3));
    }

    @Test
    void primeCpLabelReadsAMixedCost() {
        // Clive 24-005L — Priming "Ifrit (XVI)" -- 《Fire》《1》, nothing produced yet.
        assertEquals("Prime CP: 0 / 2  (Fire: 0/1, any: 0/1)",
                Priming.primeCpLabel(0, 2, new String[]{"Fire"}, Map.of(), Map.of("Fire", 1), 0, 1));
        // And the same cost once a Fire backup and a discard have paid it out.
        assertEquals("Prime CP: 3 / 2  (Fire: 1/1, any: 1/1)",
                Priming.primeCpLabel(3, 2, new String[]{"Fire"}, Map.of("Fire", 1), Map.of("Fire", 1), 2, 1));
    }

    @Test
    void primeCpLabelReadsAnElementOnlyCost() {
        // Shiva 26-042H — Priming "Shiva (XVI)" -- 《Ice》《Ice》, no generic part at all.
        assertEquals("Prime CP: 1 / 2  (Ice: 1/2)",
                Priming.primeCpLabel(1, 2, new String[]{"Ice"}, Map.of("Ice", 1), Map.of("Ice", 2), 0, 0));
    }

    // =========================================================================================
    // Odin (XVI) 29-118L / 24-112L: "When Barnabas (XVI) primes into Odin (XVI), Odin (XVI) gains
    // "<ability>" (This effect does not end at the end of the turn.)"  Two things were wrong:
    // parseAutoAbilities deleted quoted trigger-bearing spans outright, so the grant read
    // "Odin (XVI) gains  (This effect…)" with the granted ability missing; and the engine only had
    // an until-end-of-turn grant primitive, so the permanent wording resolved to nothing.
    // =========================================================================================

    private static final String ODIN_29_118L_TEXT =
            "First Strike[[br]]When Odin (XVI) enters the field or when Barnabas (XVI) primes into "
            + "Odin (XVI), choose 1 Forward opponent controls. Break it.[[br]]When Barnabas (XVI) "
            + "primes into Odin (XVI), Odin (XVI) gains \"When a Character enters your opponent's "
            + "field, dull it and Freeze it.\" (This effect does not end at the end of the turn.)";

    private static final String ODIN_24_112L_TEXT =
            "Haste First Strike[[br]]When Barnabas (XVI) primes into Odin (XVI), Odin (XVI) gains "
            + "\"When Odin (XVI) attacks, activate Odin (XVI).\" and \"Odin (XVI) can attack twice "
            + "in the same turn.\" (This effect does not end at the end of the turn.)";

    @Test
    void aGrantKeepsTheQuotedAbilityItConfers() {
        // The quoted span must survive parsing — deleting it lost the whole point of the grant.
        List<AutoAbility> odin29 = CardData.parseAutoAbilities(ODIN_29_118L_TEXT);
        AutoAbility grant29 = odin29.stream()
                .filter(a -> a.effectText().contains("gains")).findFirst().orElseThrow();
        assertEquals("primed into", grant29.trigger());
        assertEquals("Barnabas (XVI)", grant29.triggerCard());
        assertTrue(grant29.effectText().contains(
                "\"When a Character enters your opponent's field, dull it and Freeze it.\""),
                "the granted ability is part of the effect, not a hole where the quote was");

        // Two quoted clauses joined by "and" both survive.
        AutoAbility grant24 = CardData.parseAutoAbilities(ODIN_24_112L_TEXT).get(0);
        assertTrue(grant24.effectText().contains("\"When Odin (XVI) attacks, activate Odin (XVI).\""));
        assertTrue(grant24.effectText().contains("\"Odin (XVI) can attack twice in the same turn.\""));
    }

    @Test
    void primingGrantResolvesAndOutlastsTheTurn() {
        CardData odin = makeTraitCard("Odin (XVI)", "Lightning", "Forward", ODIN_29_118L_TEXT);
        AutoAbility grant = odin.autoAbilities().stream()
                .filter(a -> a.effectText().contains("gains")).findFirst().orElseThrow();
        assertNotNull(ActionResolver.parse(grant.effectText(), odin),
                "the permanent grant wording must resolve");

        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(odin);
        mw.gameState.getIdentity().put(odin, true);
        assertTrue(mw.effectiveAutoAbilities(odin).stream()
                .noneMatch(a -> a.trigger().equals("enters opponent's field")),
                "not granted until the priming happens");

        ActionResolver.parse(grant.effectText(), odin).accept(mw.buildGameContext(true));

        assertTrue(mw.effectiveAutoAbilities(odin).stream()
                .anyMatch(a -> a.trigger().equals("enters opponent's field")),
                "the granted trigger joins Odin's effective abilities");

        // "Does not end at the end of the turn" — an end-of-turn sweep must not take it away.
        mw.grantedFieldAbilities.clear();
        mw.grantedMaxAttacks.clear();
        assertTrue(mw.effectiveAutoAbilities(odin).stream()
                .anyMatch(a -> a.trigger().equals("enters opponent's field")),
                "the grant survives the end-of-turn clear-down");

        // Leaving the field does end it.
        mw.breakP1Forward(0);
        assertTrue(mw.effectiveAutoAbilities(odin).stream()
                .noneMatch(a -> a.trigger().equals("enters opponent's field")),
                "a Character that leaves the field loses what was granted to it");
    }

    @Test
    void aTwoClauseGrantAppliesBothHalves() {
        CardData odin = makeTraitCard("Odin (XVI)", "Lightning", "Forward", ODIN_24_112L_TEXT);
        AutoAbility grant = odin.autoAbilities().get(0);
        Consumer<GameContext> effect = ActionResolver.parse(grant.effectText(), odin);
        assertNotNull(effect, "both clauses are supported, so the grant resolves");

        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(odin);
        mw.gameState.getIdentity().put(odin, true);
        assertEquals(1, mw.maxAttacksPerTurn(odin));

        effect.accept(mw.buildGameContext(true));

        assertTrue(mw.effectiveAutoAbilities(odin).stream().anyMatch(a -> a.trigger().equals("attacks")),
                "first clause — the attack trigger");
        assertEquals(2, mw.maxAttacksPerTurn(odin), "second clause — the second-attack permission");
    }

    // =========================================================================================
    // Ifrit (XVI) 29-001R / 26-003R: "When Clive primes into Ifrit (XVI), Ifrit (XVI) gains "If
    // Ifrit (XVI) is dealt damage less than Ifrit (XVI)'s power, the damage becomes 0 instead."
    // (This effect does not end at the end of the turn.)"
    //
    // The Odin (XVI) sibling above grants a trigger-bearing auto ability, and that is all
    // GainsQuotedAbilitiesPermanent could route: it went through permanentGrantForClause, whose
    // two arms are the attack permission and a complete "When …, …" ability. Ifrit's clause is
    // neither — it is a passive damage modifier, of exactly the kind permanentGrantForSelfClause's
    // sibling grantedSelfFieldAbilityEffect already granted verbatim for the turn. Pointing the
    // self-subject parser at the self-clause helper (which delegates to the narrow one first, so
    // Odin is unaffected) and giving that helper the incoming-damage arm its end-of-turn twin has
    // is the whole fix.
    //
    // No new primitive on either side: FA_DAMAGE_MODIFIER's "less than <name>'s power" branch is
    // written for this printing by name, and DamageResolver reads it off effectiveFieldAbilities,
    // which permanentFieldAbilities is already part of.
    // =========================================================================================

    private static final String IFRIT_XVI_TEXT =
            "When Ifrit (XVI) is blocked or chosen by your opponent's ability, Ifrit (XVI) deals "
            + "your opponent 1 point of damage.[[br]]When Clive primes into Ifrit (XVI), "
            + "Ifrit (XVI) gains \"If Ifrit (XVI) is dealt damage less than Ifrit (XVI)'s power, "
            + "the damage becomes 0 instead.\" (This effect does not end at the end of the turn.)";

    private static final String IFRIT_XVI_SHIELD_CLAUSE =
            "If Ifrit (XVI) is dealt damage less than Ifrit (XVI)'s power, the damage becomes 0 instead.";

    /** Ifrit as printed — Fire, cost 6, 10000 power, both abilities parsed from his own text. */
    private static CardData makeIfritXvi() {
        return makeForwardWithText("Ifrit (XVI)", "Fire", 6, 10000, IFRIT_XVI_TEXT);
    }

    /** The priming payoff, picked off Ifrit's text by its trigger rather than by position. */
    private static AutoAbility ifritsPrimingPayoff(CardData ifrit) {
        return ifrit.autoAbilities().stream()
                .filter(a -> a.trigger().equals("primed into")).findFirst().orElseThrow();
    }

    @Test
    void ifritsPrimingPayoffGrantsItsShieldPermanently() {
        CardData ifrit = makeIfritXvi();
        AutoAbility payoff = ifritsPrimingPayoff(ifrit);
        assertEquals("Clive", payoff.triggerCard(),
                "the trigger watches the primer, which is what dispatch matches on");

        assertEquals("GainsQuotedAbilitiesPermanent",
                ActionResolver.matchedPatternName(payoff.effectText(), ifrit));

        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(payoff.effectText(), ifrit).accept(ctx);
        // Granted verbatim, and permanently — the parenthetical is the point of the ability.
        verify(ctx).grantSelfFieldAbilityPermanently(ifrit, IFRIT_XVI_SHIELD_CLAUSE);
    }

    @Test
    void ifritsGrantedShieldZeroesDamageBelowHisPower() {
        MainWindow mw = new MainWindow();
        CardData ifrit = makeIfritXvi();
        mw.placeCardInForwardZone(ifrit);

        mw.buildGameContext(true).damageP1Forward(0, 9000);
        assertEquals(9000, mw.p1ForwardDamage.get(0), "unprimed, the damage lands");

        mw.p1ForwardDamage.set(0, 0);
        ActionResolver.parse(ifritsPrimingPayoff(ifrit).effectText(), ifrit)
                .accept(mw.buildGameContext(true));

        mw.buildGameContext(true).damageP1Forward(0, 9000);
        assertEquals(0, mw.p1ForwardDamage.get(0),
                "9000 is less than his 10000 power, so the granted clause zeroes it");
    }

    @Test
    void ifritsGrantedShieldStillLetsLethalDamageThrough() {
        MainWindow mw = new MainWindow();
        CardData ifrit = makeIfritXvi();
        mw.placeCardInForwardZone(ifrit);
        mw.gameState.getIdentity().put(ifrit, true);   // lethal damage breaks him, which reads it
        ActionResolver.parse(ifritsPrimingPayoff(ifrit).effectText(), ifrit)
                .accept(mw.buildGameContext(true));

        // 10000 equals his power, so "less than" does not cover it and he breaks.
        mw.buildGameContext(true).damageP1Forward(0, 10000);
        assertTrue(mw.p1ForwardCards.isEmpty(),
                "\"less than his power\" — damage equal to it is not covered");
        assertTrue(mw.gameState.getP1BreakZone().contains(ifrit));
    }

    @Test
    void ifritsShieldOutlastsTheTurnButNotTheField() {
        MainWindow mw = new MainWindow();
        CardData ifrit = makeIfritXvi();
        mw.placeCardInForwardZone(ifrit);
        mw.gameState.getIdentity().put(ifrit, true);
        ActionResolver.parse(ifritsPrimingPayoff(ifrit).effectText(), ifrit)
                .accept(mw.buildGameContext(true));

        // The end-of-turn sweep empties the turn-scoped grant store; this one is not in it.
        mw.grantedFieldAbilities.clear();
        mw.buildGameContext(true).damageP1Forward(0, 9000);
        assertEquals(0, mw.p1ForwardDamage.get(0), "the shield survives the end-of-turn clear-down");

        // Leaving the field does end it: what comes back is a new object owed nothing.
        mw.breakP1Forward(0);
        assertTrue(mw.effectiveFieldAbilities(ifrit).stream()
                .noneMatch(fa -> fa.effectText().equals(IFRIT_XVI_SHIELD_CLAUSE)),
                "a Character that leaves the field loses what was granted to it");
    }

    // =========================================================================================
    // Jed 24-096R: "When Jed attacks, you may pay 《C》. If you do so, draw 1 card."  The optional
    // cost had no standalone parser — only a variant that applies after a "Choose 1 …" primary —
    // so the whole effect went unresolved. Cards whose payoff happened to be a search or a
    // play-from-hand looked fine only because those parsers match with find(): they located the
    // payoff inside the longer string and ran it without ever charging the cost.
    // =========================================================================================

    private static final String JED_TEXT =
            "If you have a 《C》, Jed gains +1000 power and Brave.[[br]]"
            + "When Jed attacks, you may pay 《C》. If you do so, draw 1 card.";

    @Test
    void jedsOptionalCrystalCostParses() {
        CardData jed = makeTraitCard("Jed", "Water", "Forward", JED_TEXT);
        AutoAbility aa = jed.autoAbilities().stream()
                .filter(a -> a.trigger().equals("attacks")).findFirst().orElseThrow();
        assertTrue(aa.youMay(), "\"you may\" is lifted onto the ability");
        assertEquals("pay 《C》. If you do so, draw 1 card.", aa.effectText());
        assertNotNull(ActionResolver.parse(aa.effectText(), jed));
    }

    @SuppressWarnings("unchecked")
    @Test
    void theOptionalCostIsChargedAndOnlyThenDoesTheEffectRun() {
        CardData jed = makeTraitCard("Jed", "Water", "Forward", JED_TEXT);
        AutoAbility aa = jed.autoAbilities().stream()
                .filter(a -> a.trigger().equals("attacks")).findFirst().orElseThrow();
        Consumer<GameContext> effect = ActionResolver.parse(aa.effectText(), jed);

        GameContext ctx = mock(GameContext.class);
        ArgumentCaptor<Consumer<GameContext>> onPay = ArgumentCaptor.forClass(Consumer.class);
        effect.accept(ctx);

        // One Crystal, no CP and no element — and nothing drawn until the cost is actually paid.
        verify(ctx).mayPayCostToEffect(eq(0), isNull(), eq(1), onPay.capture());
        verify(ctx, never()).drawCards(anyInt());

        onPay.getValue().accept(ctx);
        verify(ctx).drawCards(1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void theSameWordingIsPricedForCpAndElementCostsToo() {
        CardData src = makeForward("Src", "Ice", 3, 7000);
        ArgumentCaptor<Consumer<GameContext>> onPay = ArgumentCaptor.forClass(Consumer.class);

        GameContext generic = mock(GameContext.class);
        ActionResolver.parse("pay 《4》. If you do so, draw 1 card.", src).accept(generic);
        verify(generic).mayPayCostToEffect(eq(4), isNull(), eq(0), onPay.capture());

        GameContext elemental = mock(GameContext.class);
        ActionResolver.parse("pay 《Fire》. If you do so, draw 1 card.", src).accept(elemental);
        verify(elemental).mayPayCostToEffect(eq(0), eq("Fire"), eq(0), onPay.capture());

        // A cost the payment primitive cannot express is declined outright rather than under-charged.
        assertNull(ActionResolver.parse("pay 《X》. If you do so, draw 1 card.", src),
                "an X cost has no fixed price");
        assertNull(ActionResolver.parse("pay 《Fire》《1》. If you do so, draw 1 card.", src),
                "a mixed element-plus-generic cost is not a single payment");
    }

    @Test
    void cannotBeBrokenGetsATraitTabOnTheField() {
        // The tab feed is data-driven: MainWindow filters Trait.values() through hasGlyph, so a
        // trait is on every slot type (both players' Forwards and Monsters) or none of them.
        assertTrue(shufflingway.graphics.TraitTab.hasGlyph(CardData.Trait.CANNOT_BE_BROKEN));
        assertEquals("Cannot Be Broken", CardData.Trait.CANNOT_BE_BROKEN.displayName());

        // And the trait reaches the feed from ordinary printed card text.
        CardData ardyn = makeTraitCard("Ardyn", "Dark", "Forward",
                "Ardyn cannot be broken.");
        assertTrue(ardyn.hasTrait(CardData.Trait.CANNOT_BE_BROKEN));

        // The damage-only variant is a separate trait with no glyph of its own. It shows on this
        // tab only through MainWindow's status lines, which say that damage still breaks it.
        assertFalse(shufflingway.graphics.TraitTab.hasGlyph(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
    }

    // Cid (WOFF) 4-034R prints "Cid (WOFF) cannot be broken." on a Backup. breakTarget checks the
    // printed trait before it splits by zone, so the protection reaches a Backup — the parenthesised
    // card name is the part worth pinning, since it is what the sentence parser has to carry.
    @Test
    void unconditionalCannotBeBrokenAppliesToABackup() {
        String text = "Cid (WOFF) cannot be broken.[[br]] 《Dull》, put Cid (WOFF) into the Break Zone: "
                + "Choose 1 Monster of cost 2 or less in your Break Zone. Play it onto the field. "
                + "You can only use this ability during your turn.";
        CardData cid = makeTraitCard("Cid (WOFF)", "Water", "Backup", text);
        assertTrue(cid.hasTrait(CardData.Trait.CANNOT_BE_BROKEN),
                "the printed trait is what protects a Backup — breakTarget reads it in every zone");
        assertTrue(CardData.parseSelfCannotBeBroken("Cid (WOFF) cannot be broken.", "Cid (WOFF)"));
    }

    // The sentence parser is anchored at both ends and name-checked, so the qualified and
    // conditional forms must not read as unconditional protection. Each of these is a real card.
    @Test
    void unconditionalCannotBeBrokenRejectsTheQualifiedForms() {
        // Trailing qualifier — Galuf 7-067L is protected only on his controller's turn.
        assertFalse(CardData.parseSelfCannotBeBroken(
                "Galuf cannot be broken during your turn.", "Galuf"));
        // Leading condition — Galuf 12-056H, only during an Attack Phase.
        assertFalse(CardData.parseSelfCannotBeBroken(
                "During each Attack Phase, Galuf cannot be broken.", "Galuf"));
        // Leading condition — Llednar 13-108L, only while a Fortune Counter is on him.
        assertFalse(CardData.parseSelfCannotBeBroken(
                "If a Fortune Counter is placed on Llednar, Llednar cannot be broken.", "Llednar"));
        // The narrower non-damage shield is a different trait and has its own parser.
        assertFalse(CardData.parseSelfCannotBeBroken(
                "Vincent cannot be broken by opposing Summons or abilities that don't deal damage.", "Vincent"));
        // A sentence about somebody else's protection is not a self-grant.
        assertFalse(CardData.parseSelfCannotBeBroken(
                "The Backups you control cannot be broken.", "Auron"));
    }

    // =========================================================================================
    // Conditional "cannot be broken" — Galuf 7-067L, Galuf 12-056H, Llednar 13-108L
    //
    // The trait used to come from a find() over the whole card text, so a condition in front of
    // the sentence ("During each Attack Phase, …") or behind it ("… during your turn") was simply
    // not seen and all three were permanently unbreakable. They are now granted per query by
    // FieldGrantCalculator, which can answer differently as the turn and phase move.
    // =========================================================================================

    /** Puts {@code card} on P1's field as its owner and returns the MainWindow driving it. */
    private static MainWindow placeOwnP1Forward(MainWindow mw, CardData card) {
        mw.gameState.getIdentity().put(card, true);
        mw.placeCardInForwardZone(card);
        return mw;
    }

    @Test
    void cannotBeBrokenDuringYourTurnHoldsOnlyOnItsControllersTurn() {
        MainWindow mw = new MainWindow();
        CardData galuf = makeTraitCard("Galuf", "Earth", "Forward", "Galuf cannot be broken during your turn.");
        assertFalse(galuf.hasTrait(CardData.Trait.CANNOT_BE_BROKEN),
                "the qualifier means this is not an unconditional printed trait");
        placeOwnP1Forward(mw, galuf);

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "protected on his own turn");

        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "exposed on the opponent's turn");
    }

    @Test
    void cannotBeBrokenDuringEachAttackPhaseHoldsInBothPlayersAttackPhases() {
        MainWindow mw = new MainWindow();
        CardData galuf = makeTraitCard("Galuf", "Earth", "Forward",
                "During each Attack Phase, Galuf cannot be broken.");
        assertFalse(galuf.hasTrait(CardData.Trait.CANNOT_BE_BROKEN));
        placeOwnP1Forward(mw, galuf);

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "not in Main Phase 1");

        advanceTo(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "his own Attack Phase");

        // "each Attack Phase" is not "your Attack Phase" — the opponent's counts too.
        advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "the opponent's Attack Phase too");
    }

    @Test
    void cannotBeBrokenWithCounterFollowsTheCounterOnAndOff() {
        MainWindow mw = new MainWindow();
        CardData llednar = makeTraitCard("Llednar", "Fire", "Forward",
                "If a Fortune Counter is placed on Llednar, Llednar cannot be broken.");
        assertFalse(llednar.hasTrait(CardData.Trait.CANNOT_BE_BROKEN));
        placeOwnP1Forward(mw, llednar);

        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "no counter yet");

        mw.gameState.placeCounters(llednar, "Fortune", 1);
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "counter on → protected");

        // Llednar's own "Remove all Fortune Counters" ability is what turns it back off.
        mw.gameState.removeCounters(llednar, "Fortune", 1);
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "counter gone → exposed");

        // A different counter must not stand in for the named one.
        mw.gameState.placeCounters(llednar, "Petrification", 1);
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN), "wrong counter type");
    }

    // The four cards whose text only ever grants the shield to somebody else used to pick it up
    // themselves, because the whole-text scan could not tell a grant from a self-statement.
    @Test
    void grantingCannotBeBrokenToOthersDoesNotShieldTheGranter() {
        CardData regis = makeTraitCard("Regis", "Earth", "Forward",
                "[[s]]Royal Sigil[[/]] 《S》《Earth》《Lightning》: All the Forwards you control gain "
                + "\"This Forward cannot be broken\" until the end of the turn.");
        assertFalse(regis.hasTrait(CardData.Trait.CANNOT_BE_BROKEN), "Regis 12-122L grants it, he does not have it");

        CardData wol = makeTraitCard("Warrior of Light", "Light", "Forward",
                "Remove Warrior of Light from the game: All the Forwards you control gain "
                + "\"This Forward cannot be broken.\" until the end of the turn. "
                + "You can only use this ability during your opponent's turn.");
        assertFalse(wol.hasTrait(CardData.Trait.CANNOT_BE_BROKEN), "Warrior of Light 16-127L removes itself to grant it");

        CardData antlion = makeTraitCard("Antlion", "Earth", "Monster",
                "《Earth》, discard Antlion, remove 1 Backup from the game: Choose 1 Forward you control. "
                + "Dull it. Until the end of the turn, it gains +2000 power and \"This Forward cannot be broken.\" "
                + "You can only use this ability if Antlion is in your hand.");
        assertFalse(antlion.hasTrait(CardData.Trait.CANNOT_BE_BROKEN),
                "the quote does not follow 'gains' directly, which is what the old strip relied on");
    }

    // Qun'mi already had a correct opponent-hand-size conditional in FieldGrantCalculator; the
    // permanent trait sat on top of it and made the condition unreachable.
    @Test
    void opponentHandSizeCannotBeBrokenIsNoLongerShadowedByAPermanentTrait() {
        CardData qunmi = makeTraitCard("White Tiger l'Cie Qun'mi", "Ice", "Forward",
                "If your opponent has 1 card or less in their hand, White Tiger l'Cie Qun'mi cannot be broken.");
        assertFalse(qunmi.hasTrait(CardData.Trait.CANNOT_BE_BROKEN), "the condition has to be evaluated, not assumed");
        assertEquals(1, CardData.parseIfOpponentHandSizeCannotBeBrokenThreshold(
                "If your opponent has 1 card or less in their hand, White Tiger l'Cie Qun'mi cannot be broken.",
                "White Tiger l'Cie Qun'mi"));
    }

    // =========================================================================================
    // The non-damage break shield had the same whole-text defect as its unconditional sibling:
    // any card whose text merely mentioned it picked it up, ungated. It is now the printed trait
    // only for the bare self-statement; every other printing routes through FieldGrantCalculator.
    // =========================================================================================

    @Test
    void nonDamageBreakShieldStaysPrintedForTheBareSelfStatement() {
        CardData vincent = makeTraitCard("Vincent", "Earth", "Forward",
                "Vincent cannot be broken by opposing Summons or abilities that don't deal damage.");
        assertTrue(vincent.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));

        // Ceodore 25-044C drops the "Summons or": a shield of its own, against opposing abilities alone.
        CardData ceodore = makeTraitCard("Ceodore", "Wind", "Forward",
                "Ceodore cannot be broken by opposing abilities that don't deal damage.");
        assertTrue(ceodore.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_OPP_ABILITY_NON_DMG));
        assertFalse(ceodore.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
    }

    @Test
    void nonDamageBreakShieldIsNotPrintedForGrantsAndGates() {
        // Doga 5-087R hands it out with an action ability; he never has it himself.
        CardData doga = makeTraitCard("Doga", "Earth", "Backup",
                "《Earth》《Dull》, put Doga into the Break Zone: Choose 1 Character you control. "
                + "During this turn, it cannot be broken by opposing Summons or abilities that don't deal damage.");
        assertFalse(doga.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));

        // Wol 14-059R is gated behind Damage 3.
        CardData wol = makeTraitCard("Wol", "Earth", "Forward",
                "Damage 3 -- Wol gains +1000 power, Brave and \"Wol cannot be broken by opposing "
                + "Summons or abilities that don't deal damage.\"");
        assertFalse(wol.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "the Damage 3 gate has to be evaluated, not assumed");

        // Gilgamesh (XI) 10-111H is gated on controlling 5 or more Water Characters.
        CardData gilg = makeTraitCard("Gilgamesh (XI)", "Water", "Forward",
                "If you control 5 or more Water Characters, Gilgamesh (XI) cannot be broken by "
                + "opposing Summons or abilities that don't deal damage.");
        assertFalse(gilg.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
        assertNotNull(CardData.parseIfControlNonDmgBreakShield(
                "If you control 5 or more Water Characters, Gilgamesh (XI) cannot be broken by "
                + "opposing Summons or abilities that don't deal damage.", "Gilgamesh (XI)"));
    }

    // Wol's shield now arrives through the damage-gated self-grant path. The pattern had required
    // the quote to follow "gains" directly, so "gains +1000 power, Brave and \"…\"" slipped past it
    // and only the ungated whole-text scan was holding the card up.
    @Test
    void nonDamageBreakShieldFollowsTheDamageGate() {
        MainWindow mw = new MainWindow();
        CardData wol = makeTraitCard("Wol", "Earth", "Forward",
                "Damage 3 -- Wol gains +1000 power, Brave and \"Wol cannot be broken by opposing "
                + "Summons or abilities that don't deal damage.\"");
        placeOwnP1Forward(mw, wol);
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "no damage taken yet");

        for (int i = 0; i < 3; i++)
            mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "Damage 3 reached");
    }

    @Test
    void nonDamageBreakShieldControlConditionTurnsOnAndOff() {
        MainWindow mw = new MainWindow();
        CardData gilg = makeTraitCard("Gilgamesh (XI)", "Water", "Forward",
                "If you control 5 or more Water Characters, Gilgamesh (XI) cannot be broken by "
                + "opposing Summons or abilities that don't deal damage.");
        placeOwnP1Forward(mw, gilg);
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "he is only one Water Character");

        for (int i = 0; i < 4; i++)
            placeOwnP1Forward(mw, makeTraitCard("Water Ally " + i, "Water", "Forward", ""));
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "five Water Characters now");
    }

    // Celestia 13-128L grants to a filtered set she happens to belong to; Rasler 5-166S grants to
    // a set he does not. The old whole-text scan could not tell those apart and shielded both.
    @Test
    void nonDamageBreakShieldGrantCoversTheFilteredSetOnly() {
        MainWindow mw = new MainWindow();
        CardData celestia = makeTraitCard("Celestia", "Water/Ice", "Forward",
                "The Water Characters you control cannot be broken by opposing Summons or "
                + "abilities that don't deal damage.");
        placeOwnP1Forward(mw, celestia);
        placeOwnP1Forward(mw, makeTraitCard("Water Ally", "Water", "Forward", ""));
        placeOwnP1Forward(mw, makeTraitCard("Fire Ally", "Fire", "Forward", ""));

        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "Celestia is herself a Water Character");
        assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "the grant reaches other Water Characters, which it never used to");
        assertFalse(mw.effectiveP1HasTrait(2, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "a Fire Character is outside the filter");
    }

    @Test
    void nonDamageBreakShieldGrantDoesNotCoverAGranterOutsideItsOwnFilter() {
        MainWindow mw = new MainWindow();
        CardData rasler = makeTraitCard("Rasler", "Water", "Forward",
                "The Card Name Ashe you control cannot be broken by opposing Summons or "
                + "abilities that don't deal damage.");
        placeOwnP1Forward(mw, rasler);
        placeOwnP1Forward(mw, makeTraitCard("Ashe", "Water", "Forward", ""));

        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "Rasler is not named Ashe");
        assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
                "Ashe is");

        // Madam Edel 16-080H is an Adventurer handing the shield to Morze's Soiree Members.
        CardData edel = makeTraitCard("Madam Edel", "Earth", "Forward",
                "The Job Morze's Soiree Member you control gain \"If this Character is dealt damage "
                + "by your opponent's Summons or abilities, the damage becomes 0 instead.\" and "
                + "\"This Character cannot be broken by opposing Summons or abilities that don't deal damage.\"");
        assertFalse(edel.hasTrait(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
        CardData.NonDmgBreakShieldGrant g = CardData.parseFieldNonDmgBreakShieldGrant(
                edel.fieldAbilities().get(0).effectText());
        assertNotNull(g, "the quoted-grant wrapper should still parse");
        assertFalse(g.appliesToCard(edel, false, null), "an Adventurer is not a Morze's Soiree Member");
    }

    // =========================================================================================
    // Tidus 29-105L — "Damage 1 -- Tidus can attack as many times in the same turn as the points
    // of damage you have received."
    //
    // FIELD_CAN_ATTACK_TWICE deliberately skips this wording: the allowance moves with the damage
    // zone during the turn, so a static int on CardData cannot carry it. It is read per query
    // instead. (Tidus 1-163L's Blitz Ace is the resolved action-ability cousin, not this.)
    // =========================================================================================

    private static final String TIDUS_29_105L_ATTACKS =
            "Tidus can attack as many times in the same turn as the points of damage you have received.";

    @Test
    void attacksPerOwnDamageIsNotAStaticPrintedPermission() {
        assertEquals(1, CardData.parseMaxAttacksPerTurn(TIDUS_29_105L_ATTACKS, "Tidus"),
                "the varying count must not be frozen into maxAttacksPerTurn");
        assertTrue(CardData.parseAttacksPerOwnDamage(TIDUS_29_105L_ATTACKS, "Tidus"));
        assertFalse(CardData.parseAttacksPerOwnDamage(TIDUS_29_105L_ATTACKS, "Yuna"),
                "the sentence names its own card");
    }

    @Test
    void attacksPerOwnDamageTracksTheDamageZone() {
        MainWindow mw = new MainWindow();
        CardData tidus = makeTraitCard("Tidus", "Water", "Forward",
                "Damage 1 -- " + TIDUS_29_105L_ATTACKS);
        placeOwnP1Forward(mw, tidus);

        assertEquals(1, mw.maxAttacksPerTurn(tidus), "no damage — the ordinary single attack");

        for (int i = 0; i < 3; i++)
            mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
        assertEquals(3, mw.maxAttacksPerTurn(tidus), "three damage — three attacks");

        mw.gameState.getP1DamageZone().add(makeForward("Damage 3", "Fire", 1, 1000));
        assertEquals(4, mw.maxAttacksPerTurn(tidus), "the count follows the zone within the turn");
    }

    // The permission belongs to its controller's damage, not to whichever side asks.
    @Test
    void attacksPerOwnDamageReadsTheControllersDamageZone() {
        MainWindow mw = new MainWindow();
        CardData tidus = makeTraitCard("Tidus", "Water", "Forward",
                "Damage 1 -- " + TIDUS_29_105L_ATTACKS);
        mw.gameState.getIdentity().put(tidus, false);
        mw.placeP2CardInForwardZone(tidus);

        for (int i = 0; i < 2; i++)
            mw.gameState.getP1DamageZone().add(makeForward("P1 Damage " + i, "Fire", 1, 1000));
        assertEquals(1, mw.maxAttacksPerTurn(tidus), "P1's damage is not Tidus's");

        for (int i = 0; i < 2; i++)
            mw.gameState.getP2DamageZone().add(makeForward("P2 Damage " + i, "Fire", 1, 1000));
        assertEquals(2, mw.maxAttacksPerTurn(tidus), "his own controller's damage counts");
    }

    // =========================================================================================
    // Cast / play restrictions — Leo 16-126R and the "cannot play … due to Summons or abilities"
    // family (Graham 12-060R and five siblings).
    // =========================================================================================

    private static final String LEO_TEXT =
            "You must control Characters of cost 1, 2, 3, 4, 5 and 6 to cast Leo.[[br]]   "
            + "You cannot play Leo due to Summons or abilities.[[br]]   "
            + "When Leo enters the field, look at the top 5 cards of your deck. Cast 1 card among "
            + "them without paying the cost and return the other cards to the bottom of your deck in any order.";

    @Test
    void mustControlCostsParsesEveryListedCost() {
        CardData leo = makeTraitCard("Leo", "Light", "Forward", LEO_TEXT);
        CastRestriction cr = leo.castRestriction();
        assertNotNull(cr);
        assertEquals(java.util.Set.of(1, 2, 3, 4, 5, 6), cr.mustControlCosts());
    }

    @Test
    void mustControlCostsNeedsOneCharacterPerListedCost() {
        MainWindow mw = new MainWindow();
        CardData leo = makeTraitCard("Leo", "Light", "Forward", LEO_TEXT);

        // Five of the six costs present — one short, so still not castable.
        for (int cost = 1; cost <= 5; cost++)
            placeOwnP1Forward(mw, makeForward("Ally " + cost, "Fire", cost, 5000));
        assertFalse(mw.castRestrictionMet(leo, true),
                "cost 6 is missing, so the requirement is unmet");

        placeOwnP1Forward(mw, makeForward("Ally 6", "Fire", 6, 5000));
        assertTrue(mw.castRestrictionMet(leo, true), "all six costs covered");
    }

    // One Character has one cost, so duplicates of the same cost cannot cover two requirements.
    @Test
    void mustControlCostsIsNotSatisfiedByDuplicatesOfOneCost() {
        MainWindow mw = new MainWindow();
        CardData leo = makeTraitCard("Leo", "Light", "Forward", LEO_TEXT);
        for (int i = 0; i < 6; i++)
            placeOwnP1Forward(mw, makeForward("Ally " + i, "Fire", 1, 5000));
        assertFalse(mw.castRestrictionMet(leo, true),
                "six cost-1 Characters cover only the cost-1 requirement");
    }

    @Test
    void cannotPlayDueToEffectsDistinguishesTheZoneWording() {
        // Leo names no zone — an effect may not play him out of any of them.
        CardData leo = makeTraitCard("Leo", "Light", "Forward", LEO_TEXT);
        assertTrue(leo.playByEffectProhibited(true),  "blocked from hand");
        assertTrue(leo.playByEffectProhibited(false), "and from every other zone");

        // Graham's wording is narrower: only a play out of hand is blocked.
        CardData graham = makeTraitCard("Graham", "Earth", "Backup",
                "You can only pay with CP produced by Earth Backups to play Graham from your hand "
                + "onto the field.[[br]]You cannot play Graham from your hand due to Summons or "
                + "abilities. [[br]] When Graham enters the field, choose 1 Forward opponent "
                + "controls. Deal it 9000 damage. ");
        assertTrue(graham.playByEffectProhibited(true), "blocked from hand");
        assertFalse(graham.playByEffectProhibited(false),
                "an effect may still play him from the Break Zone");

        // An ordinary card is unaffected.
        CardData plain = makeTraitCard("Plain", "Fire", "Forward", "Brave");
        assertFalse(plain.playByEffectProhibited(true));
        assertFalse(plain.playByEffectProhibited(false));
    }

    // Neither sentence is an ability in its own right, so neither should surface as a field ability.
    @Test
    void castAndPlayRestrictionSentencesAreNotFieldAbilities() {
        CardData leo = makeTraitCard("Leo", "Light", "Forward", LEO_TEXT);
        for (FieldAbility fa : leo.fieldAbilities())
            assertFalse(fa.effectText().toLowerCase().contains("you must control")
                     || fa.effectText().toLowerCase().contains("you cannot play"),
                    "restriction sentence leaked into field abilities: " + fa.effectText());
    }

    @Test
    void traitNamesAreFormattedForTheLog() {
        assertEquals("First Strike", CardData.Trait.FIRST_STRIKE.displayName());
        assertEquals("Brave", CardData.Trait.BRAVE.displayName());
        assertEquals("Back Attack", CardData.Trait.BACK_ATTACK.displayName());
        assertEquals("Cannot Be Broken", CardData.Trait.CANNOT_BE_BROKEN.displayName());
    }

    @Test
    void aPureBuffIsRecognizedAsBenefitingItsTarget() {
        assertTrue(ActionResolver.chooseEffectBenefitsTarget(DRAGOON_ETF_TEXT));
        assertTrue(ActionResolver.chooseEffectBenefitsTarget(
                "Choose 1 Forward. It gains +2000 power until the end of the turn."));
        assertTrue(ActionResolver.chooseEffectBenefitsTarget(
                "Choose up to 2 Category V Characters. Activate them."));
    }

    @Test
    void harmfulAndMixedEffectsAreNotTreatedAsBuffs() {
        assertFalse(ActionResolver.chooseEffectBenefitsTarget(
                "Choose 1 Forward. Deal it 5000 damage."));
        assertFalse(ActionResolver.chooseEffectBenefitsTarget(
                "Choose 1 Forward. Its power becomes 4000 until the end of the turn."));
        assertFalse(ActionResolver.chooseEffectBenefitsTarget(
                "Choose 1 Forward. Break it."),
                "a break must never be pointed at the AI's own board");
        assertFalse(ActionResolver.chooseEffectBenefitsTarget(
                "Choose 1 Forward. Deal it 3000 damage. It gains Brave until the end of the turn."),
                "a mixed effect is not a pure buff");
    }

    @Test
    void dragoonMarksItsBuffAsSelfPreferredWhenResolved() {
        Consumer<GameContext> fn = ActionResolver.parse(DRAGOON_ETF_TEXT, null);
        assertNotNull(fn, "Expected Dragoon's enter-the-field ability to parse");

        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets())
                .thenReturn(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));

        fn.accept(ctx);

        verify(ctx).setAiPrefersOwnTargets(true);
    }

    @Test
    void aDamageEffectDoesNotMarkItselfAsSelfPreferred() {
        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose 1 Forward. Deal it 5000 damage.", null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets())
                .thenReturn(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));

        fn.accept(ctx);

        verify(ctx, never()).setAiPrefersOwnTargets(true);
    }

    @Test
    void aSurvivingAttackerStillTakesDamageFromAFirstStrikeBlocker() {
        MainWindow mw = new MainWindow();
        CardData thancred = makeForward("Thancred", "Water", 4, 8000);          // P2, attacker
        CardData gaius    = makeForwardWithTraits("Gaius", "Earth", 6000,
                Set.of(CardData.Trait.FIRST_STRIKE));                            // P1, blocker
        placeDamagedP2Forward(mw, thancred, 0);
        placeDamagedP1Forward(mw, gaius, 0);

        mw.resolveCombat(thancred, false, 0, gaius, true, 0);

        assertEquals(1, mw.p2ForwardCards.size(), "6000 damage vs 8000 power — Thancred survives");
        assertEquals(6000, mw.p2ForwardDamage.get(0),
                "Gaius struck first but did not break Thancred, so the damage still lands");
        assertTrue(mw.p1ForwardCards.isEmpty(), "Thancred strikes back for 8000 and breaks Gaius");
    }

    @Test
    void aFirstStrikeBlockerThatBreaksTheAttackerTakesNoReturnDamage() {
        MainWindow mw = new MainWindow();
        CardData weak  = makeForward("Weak", "Water", 2, 3000);                  // P2, attacker
        CardData gaius = makeForwardWithTraits("Gaius", "Earth", 8000,
                Set.of(CardData.Trait.FIRST_STRIKE));                            // P1, blocker
        placeDamagedP2Forward(mw, weak, 0);
        placeDamagedP1Forward(mw, gaius, 0);

        mw.resolveCombat(weak, false, 0, gaius, true, 0);

        assertTrue(mw.p2ForwardCards.isEmpty(), "8000 ≥ 3000 — the attacker breaks");
        assertEquals(0, mw.p1ForwardDamage.get(0),
                "First Strike broke the attacker before it could strike back");
    }

    @Test
    void aSurvivingBlockerStillTakesDamageFromAFirstStrikeAttacker() {
        MainWindow mw = new MainWindow();
        CardData striker = makeForwardWithTraits("Striker", "Water", 5000,
                Set.of(CardData.Trait.FIRST_STRIKE));                            // P1, attacker
        CardData wall    = makeForward("Wall", "Earth", 4, 9000);                // P2, blocker
        placeDamagedP1Forward(mw, striker, 0);
        placeDamagedP2Forward(mw, wall, 0);

        mw.resolveCombat(striker, true, 0, wall, false, 0);

        assertEquals(5000, mw.p2ForwardDamage.get(0),
                "the first strike did not break the 9000-power blocker, so its damage lands");
        assertTrue(mw.p1ForwardCards.isEmpty(), "and the surviving blocker strikes back for 9000");
    }

    // =========================================================================================
    // Krile (XIV) 6-071H: "《Earth》《1》《Dull》: Choose 1 Forward you control. During this turn,
    // it cannot be returned to its owner's hand by your opponent's Summons or abilities."
    //
    // The CPU was dulling Krile for this while controlling no Forwards at all. Two separate
    // reasons it should not: nothing to target, and the shield only pays off while an opponent's
    // effect is on the stack — a window the CPU never uses, since it passes priority.
    // =========================================================================================

    private static final String KRILE_XIV_TEXT =
            "Choose 1 Forward you control. During this turn, it cannot be returned to its "
            + "owner's hand by your opponent's Summons or abilities.";

    @Test
    void krilesShieldIsRecognizedAsAnOwnForwardProtection() {
        assertTrue(ActionResolver.targetsOnlyOwnForwards(KRILE_XIV_TEXT));
        assertTrue(ActionResolver.isOwnForwardProtectionEffect(KRILE_XIV_TEXT));
    }

    @Test
    void otherOpponentFacingShieldsAreRecognizedToo() {
        assertTrue(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Forward you control. It cannot be chosen by your opponent's Summons "
                + "or abilities this turn."));
        assertTrue(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Forward you control. It cannot be broken by your opponent's abilities "
                + "this turn."));
    }

    @Test
    void proactivelyUsefulOwnForwardBuffsAreNotTreatedAsShields() {
        assertTrue(ActionResolver.targetsOnlyOwnForwards(
                "Choose 1 Fire Forward you control. It gains +1000 power until the end of the turn."),
                "a buff still no-ops with no Forwards, so it is worth gating on an empty board");
        assertFalse(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Fire Forward you control. It gains +1000 power until the end of the turn."),
                "a power buff pays off immediately — it is not a reactive shield");
        assertFalse(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Forward you control. Activate it."));
    }

    @Test
    void effectsReachingTheOpponentsBoardAreNotOwnForwardOnly() {
        assertFalse(ActionResolver.targetsOnlyOwnForwards(
                "Choose 1 Forward you control and 1 Forward opponent controls. Break them."),
                "an effect that also reaches the opponent's board still does something");
        assertFalse(ActionResolver.targetsOnlyOwnForwards(
                "Choose 1 Forward. Deal it 5000 damage."),
                "unqualified targeting is not own-side only");
        assertFalse(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Forward opponent controls. It cannot be chosen by your opponent's "
                + "abilities this turn."),
                "the shield must protect the controller's own Forward to be reactive-only");
    }

    @Test
    void aShieldAgainstNobodyInParticularIsNotGated() {
        assertFalse(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Forward you control. During this turn, the next damage dealt to it is "
                + "reduced by 2000 instead."),
                "damage reduction pays off in combat the CPU initiates — not opponent-gated");
    }

    @Test
    void aShieldBundledWithAnImmediateBenefitIsStillWorthUsing() {
        // 20-109H — the power boost pays off on its own, so the whole ability must not be gated.
        assertFalse(ActionResolver.isOwnForwardProtectionEffect(
                "Choose 1 Category IV Forward you control. Until the end of the turn, it gains "
                + "+1000 power and \"This Forward cannot be chosen by your opponent's abilities.\""),
                "a shield packaged with +1000 power is not reactive-only");
        // 10-045C — activating your own Forwards is a real tempo gain regardless of the shield.
        assertFalse(ActionResolver.isOwnForwardProtectionEffect(
                "Activate all the Forwards you control. They cannot be chosen by your opponent's "
                + "Summons or abilities this turn."),
                "activation is an immediate benefit");
    }

    @Test
    void turnLongConditionalsAreNotGatedOnAnEmptyBoard() {
        // A Forward played later the same turn would still benefit, so an empty board now is not
        // proof the ability does nothing.
        assertFalse(ActionResolver.targetsOnlyOwnForwards(
                "During this turn, if a Forward you control is dealt damage, reduce the damage "
                + "by 2000 instead."),
                "no immediate target — the effect waits for whatever P2 plays next");
        assertTrue(ActionResolver.targetsOnlyOwnForwards(
                "All the Forwards you control gain +1000 power until the end of the turn."),
                "a board-wide pump does act on the Forwards standing right now");
    }

    // =========================================================================================
    // "If you don't pay 《…》, [consequence]" — an optional cost the controller may pay to avert a
    // consequence: Umaro 15-107H and Cecil 15-073H (《C》), Umaro 8-024C (《Ice》), Leon 28-056C (《2》,
    // behind a control check).  Before this gate existed the consequence patterns matched the text
    // on their own, so Cecil dealt itself damage and Leon broke with no chance to pay.
    // =========================================================================================

    private static final String UMARO_BZ_TEXT =
            "When Umaro enters the field, if you don't pay 《C》, put Umaro into the Break Zone.";
    private static final String UMARO_BZ_ETB =
            "if you don't pay 《C》, put Umaro into the Break Zone.";
    private static final String UMARO_DISCARD_ETB =
            "if you don't pay 《Ice》, discard 1 card from your hand.";
    private static final String CECIL_ETB =
            "if you don't pay 《C》, Cecil deals you 1 point of damage.";
    private static final String LEON_ETB =
            "if you don't control a Card Name Maria and if you don't pay 《2》, put Leon into the Break Zone.";

    private static CardData makeUmaro() {
        return makeForward("Umaro", "Ice", 3, 7000);
    }

    @Test
    void payOrElseAbilitiesParseAsAGateRatherThanTheBareConsequence() {
        List<AutoAbility> umaro = CardData.parseAutoAbilities(UMARO_BZ_TEXT);
        assertEquals(1, umaro.size());
        assertEquals("enters the field", umaro.get(0).trigger());
        assertEquals(UMARO_BZ_ETB, umaro.get(0).effectText());

        CardData src = makeUmaro();
        assertEquals("IfNotPayOrElse", ActionResolver.matchedPatternName(UMARO_BZ_ETB, src));
        assertEquals("IfNotPayOrElse", ActionResolver.matchedPatternName(UMARO_DISCARD_ETB, src));
        assertEquals("IfNotPayOrElse", ActionResolver.matchedPatternName(CECIL_ETB, makeForward("Cecil", "Dark", 3, 7000)));
        assertNotNull(ActionResolver.parse(LEON_ETB, makeForward("Leon", "Dark", 2, 5000)),
                "Leon resolves through the control gate into the pay gate");
    }

    @Test
    void payOrElseOffersTheRightCostAndRunsTheConsequenceOnlyWhenUnpaid() {
        CardData umaro = makeUmaro();
        Consumer<GameContext> crystalGate = ActionResolver.parse(UMARO_BZ_ETB, umaro);
        assertNotNull(crystalGate);

        // 《C》 is a Crystal cost, not CP.
        GameContext ctx = mock(GameContext.class);
        crystalGate.accept(ctx);
        ArgumentCaptor<Runnable> notPaid = ArgumentCaptor.forClass(Runnable.class);
        verify(ctx).mayPayCostOrElse(eq(0), isNull(), eq(1), notPaid.capture());
        verify(ctx, never()).putSourceIntoBreakZone(any());   // nothing happens until the cost goes unpaid
        notPaid.getValue().run();
        verify(ctx).putSourceIntoBreakZone(umaro);

        // 《Ice》 is one CP of an element; the consequence is the discard.
        GameContext ctx2 = mock(GameContext.class);
        ActionResolver.parse(UMARO_DISCARD_ETB, umaro).accept(ctx2);
        ArgumentCaptor<Runnable> notPaid2 = ArgumentCaptor.forClass(Runnable.class);
        verify(ctx2).mayPayCostOrElse(eq(0), eq("Ice"), eq(0), notPaid2.capture());
        notPaid2.getValue().run();
        verify(ctx2).selfDiscard(1);
    }

    // Vincent 2-078R: "When Vincent attacks or blocks, you may pay 《2》. If you don't pay 《2》,
    // Vincent breaks after the attack or the block and doesn't deal any damage."
    private static final String VINCENT_TEXT =
            "When Vincent attacks or blocks, you may pay 《2》. If you don't pay 《2》, Vincent breaks "
            + "after the attack or the block and doesn't deal any damage. [[br]]"
            + "When Vincent attacks or blocks, choose 1 Forward. Deal it 4000 damage.";
    private static final String VINCENT_GATE =
            "pay 《2》. If you don't pay 《2》, Vincent breaks after the attack or the block and doesn't deal any damage.";

    @Test
    void vincentsPrintedYouMayIsThePaymentNotAnOptionalAbility() {
        List<AutoAbility> abilities = CardData.parseAutoAbilities(VINCENT_TEXT);
        AutoAbility gate = abilities.stream()
                .filter(a -> a.effectText().startsWith("pay")).findFirst().orElseThrow();
        assertFalse(gate.youMay(),
                "declining an optional ability would skip the consequence — the gate asks about the cost itself");
        assertEquals("IfNotPayOrElse",
                ActionResolver.matchedPatternName(gate.effectText(), makeForward("Vincent", "Dark", 3, 7000)));
    }

    @Test
    void vincentUnpaidDealsNoCombatDamageAndBreaksAfterTheBattle() {
        MainWindow mw = new MainWindow();
        CardData vincent = makeForward("Vincent", "Dark", 3, 7000);
        mw.placeCardInForwardZone(vincent);
        mw.gameState.getIdentity().put(vincent, true);

        // P1 cannot assemble 《2》, so the consequence lands as soon as the trigger resolves.
        ActionResolver.parse(VINCENT_GATE, vincent).accept(mw.buildGameContext(true));
        assertTrue(mw.dealsNoCombatDamageSet.contains(vincent), "deals no damage for this battle");
        assertTrue(mw.breakAfterCombatSet.contains(vincent), "queued to break once the battle ends");

        // Damage he would deal in the battle is zeroed while the mark is up.
        assertEquals(0, mw.modifyOutgoingCombatDamage(true, 0, 7000, makeForward("Blocker", "Ice", 3, 9000)));

        mw.resolvePostCombatBreaks();
        assertTrue(mw.p1ForwardCards.isEmpty(), "broken once the battle finished");
        assertTrue(mw.gameState.getP1BreakZone().contains(vincent));
        assertTrue(mw.dealsNoCombatDamageSet.isEmpty(), "battle-scoped marks are cleared");
        assertTrue(mw.breakAfterCombatSet.isEmpty());
    }

    @Test
    void aVincentThatAlreadyDiedInCombatIsNotBrokenTwice() {
        MainWindow mw = new MainWindow();
        CardData vincent = makeForward("Vincent", "Dark", 3, 7000);
        mw.breakAfterCombatSet.add(vincent);   // marked, but the battle already killed him
        mw.resolvePostCombatBreaks();          // must not throw looking for a card that is gone
        assertTrue(mw.gameState.getP1BreakZone().isEmpty());
        assertTrue(mw.breakAfterCombatSet.isEmpty());
    }

    @Test
    void theAiPaysACrystalWhenItHasOneAndBreaksWhenItDoesNot() {
        // No Crystal — nothing to choose, so the consequence applies.
        MainWindow broke = new MainWindow();
        CardData umaro1 = makeUmaro();
        broke.placeP2CardInForwardZone(umaro1);
        broke.gameState.getIdentity().put(umaro1, false);   // owner, needed once it hits the Break Zone
        ActionResolver.parse(UMARO_BZ_ETB, umaro1).accept(broke.buildGameContext(false));
        assertTrue(broke.p2ForwardCards.isEmpty(), "unpaid — Umaro was broken");
        assertTrue(broke.gameState.getP2BreakZone().contains(umaro1));

        // Holding a Crystal — the AI pays it and stays on the field.
        MainWindow paid = new MainWindow();
        CardData umaro2 = makeUmaro();
        paid.placeP2CardInForwardZone(umaro2);
        paid.gameState.addP2Crystals(1);
        ActionResolver.parse(UMARO_BZ_ETB, umaro2).accept(paid.buildGameContext(false));
        assertEquals(List.of(umaro2), paid.p2ForwardCards, "paid — Umaro stayed");
        assertEquals(0, paid.gameState.getP2Crystals(), "the Crystal was spent");
    }

    // =========================================================================================
    // Ultimecia 27-092H: "…choose 1 Forward. You gain control of it. Then, if you don't pay 《1》 for
    // each CP required to cast chosen Forward, put it into the Break Zone."  The cost is the stolen
    // card's own cost, so it can only be priced once the target is picked — and the card must be
    // tracked by identity, because gaining control moves it to the other side of the board.
    // =========================================================================================

    private static final String ULTIMECIA_STEAL =
            "choose 1 Forward. You gain control of it. Then, if you don't pay 《1》 for each CP "
            + "required to cast chosen Forward, put it into the Break Zone.";

    @Test
    void ultimeciaBreaksTheStolenForwardWhenItsCostGoesUnpaid() {
        MainWindow mw = new MainWindow();
        CardData ultimecia = makeForward("Ultimecia", "Dark", 5, 9000);
        CardData victim    = makeForward("Victim", "Dark", 4, 8000);
        mw.placeP2CardInForwardZone(victim);
        mw.gameState.getIdentity().put(victim, false);   // P2 owns it

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(ULTIMECIA_STEAL, ultimecia).accept(ctx);

        // P1 has no CP source, so the 《4》 cannot be paid and the Forward it just took is broken.
        assertTrue(mw.p1ForwardCards.isEmpty(), "the stolen Forward did not stay");
        assertTrue(mw.p2ForwardCards.isEmpty());
        assertTrue(mw.gameState.getP2BreakZone().contains(victim),
                "a broken card goes to its owner's Break Zone, not its controller's");
    }

    // =========================================================================================
    // Combat sub-steps track priority, not declarations. Declaring an attacker does not advance to
    // Declare Blockers — that only happens once both players have passed on the declaration, and
    // the same holds for the block: turn player, then opponent, then damage.
    // =========================================================================================


    @Test
    void declaringAnAttackerHoldsOnTheDeclareAttackersStep() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, true);
        CardData attacker = makeForward("Attacker", "Fire", 3, 7000);
        mw.placeCardInForwardZone(attacker);
        mw.gameState.getIdentity().put(attacker, true);
        mw.attackSubStep = 1;

        mw.executeP1Attack(List.of(0));

        assertEquals(1, mw.attackSubStep,
                "the tracker stays on Declare Attackers until priority has been passed");
        assertEquals(List.of(attacker), mw.p1DeclaredAttackers, "the attacker is on record either way");
    }

    @Test
    void p2sDeclarationAlsoHoldsOnTheDeclareAttackersStep() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        CardData attacker = makeForward("P2 Attacker", "Fire", 3, 7000);
        mw.placeP2CardInForwardZone(attacker);
        mw.gameState.getIdentity().put(attacker, false);
        CardData blocker = makeForward("Blocker", "Ice", 3, 7000);
        mw.placeCardInForwardZone(blocker);
        mw.gameState.getIdentity().put(blocker, true);

        mw.initP1BlockDeclaration(attacker, 0, () -> { });

        assertEquals(1, mw.attackSubStep,
                "P2's declaration does not open the block step until both players have passed");
    }

    // =========================================================================================
    // A Forward leaving the field shifts every survivor above it down one slot, and all of P1's
    // per-slot state is keyed by that slot index.  Six removal paths each maintained their own
    // hand-written copy of the update list and had drifted apart: p1ForwardTempJobs was dropped by
    // only two of them (leaving that list a slot longer than its siblings, so every Forward above
    // the hole read the wrong entry), the uniqueness-rule path skipped the two "cannot be blocked"
    // collections. All six now route through removeP1ForwardSlotState. (Attack counts used to be
    // slot-keyed and belonged on this list too; they are keyed by card instance now, so a break
    // cannot misattribute them at all.)
    // =========================================================================================

    /** Every P1 per-slot list, so a test can assert they stay the same length as each other. */
    private static Map<String, Integer> p1SlotListSizes(MainWindow mw) {
        Map<String, Integer> sizes = new LinkedHashMap<>();
        sizes.put("cards",         mw.p1ForwardCards.size());
        sizes.put("states",        mw.p1ForwardStates.size());
        sizes.put("playedOnTurn",  mw.p1ForwardPlayedOnTurn.size());
        sizes.put("damage",        mw.p1ForwardDamage.size());
        sizes.put("powerBoost",    mw.p1ForwardPowerBoost.size());
        sizes.put("powerReduce",   mw.p1ForwardPowerReduction.size());
        sizes.put("tempTraits",    mw.p1ForwardTempTraits.size());
        sizes.put("removedTraits", mw.p1ForwardRemovedTraits.size());
        sizes.put("tempJobs",      mw.p1ForwardTempJobs.size());
        sizes.put("frozen",        mw.p1ForwardFrozen.size());
        return sizes;
    }

    private static void assertP1SlotListsAligned(MainWindow mw, int expected, String after) {
        p1SlotListSizes(mw).forEach((name, size) ->
                assertEquals(expected, size, name + " is out of step with the Forward zone after " + after));
    }

    private static MainWindow sixForwardBoard() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        for (int i = 0; i < 2; i++) {
            CardData f = makeForward("P2-" + i, "Fire", 3, 7000);
            mw.placeP2CardInForwardZone(f);
            mw.gameState.getIdentity().put(f, false);
        }
        for (int i = 0; i < 6; i++) {
            CardData f = makeForward("P1-" + i, "Ice", 3, 7000);
            mw.placeCardInForwardZone(f);
            mw.gameState.getIdentity().put(f, true);
        }
        return mw;
    }

    @Test
    void everyPathThatRemovesAForwardKeepsThePerSlotListsAligned() {
        // The bounce, deck-return and under-deck paths used to leave tempJobs one entry long.
        MainWindow mw = sixForwardBoard();
        mw.returnP1ForwardToHand(2);
        assertP1SlotListsAligned(mw, 5, "a return to hand");

        mw.returnP1ForwardToDeck(1, false);
        assertP1SlotListsAligned(mw, 4, "a return to the deck");

        mw.returnP1ForwardUnderDeckTop(0, 2);
        assertP1SlotListsAligned(mw, 3, "a return under the top of the deck");

        mw.breakP1Forward(1);
        assertP1SlotListsAligned(mw, 2, "a break");
    }

    // Every combat collection is now keyed by card, so a break renumbers nothing — the property
    // to hold is that each restriction stays with its own Forward and never lands on whoever
    // slides into the vacated slot. This is what retired shiftBlockSet/shiftBlockMap.
    @Test
    void breakingAForwardLeavesTheSurvivorsRestrictionsWithTheirOwnCards() {
        MainWindow mw = sixForwardBoard();
        CardData survivor4 = mw.p1ForwardCards.get(4);
        CardData survivor5 = mw.p1ForwardCards.get(5);
        CardData survivor3 = mw.p1ForwardCards.get(3);

        mw.p1CannotBlock.add(survivor4);            // defender-side
        mw.p1CannotBeBlocked.add(survivor5);        // attacker-side
        mw.grantExtraAttack(survivor3);

        mw.breakP1Forward(2);

        assertSame(survivor4, mw.p1ForwardCards.get(3));
        assertTrue(mw.p1CannotBlock.contains(survivor4),
                "the restriction is on the card, so the move to slot 3 cannot shake it off");
        assertFalse(mw.p1CannotBlock.contains(mw.p1ForwardCards.get(4)),
                "and never lands on the Forward that moved into the slot it used to hold");

        assertSame(survivor5, mw.p1ForwardCards.get(4));
        assertTrue(mw.p1CannotBeBlocked.contains(survivor5), "same for the attacker-side grant");
        assertFalse(mw.p1CannotBeBlocked.contains(mw.p1ForwardCards.get(3)));

        assertSame(survivor3, mw.p1ForwardCards.get(2));
        assertEquals(2, mw.attacksAllowed(survivor3),
                "a pending extra attack follows its Forward — it is keyed by card, not by slot");
        assertEquals(1, mw.attacksAllowed(mw.p1ForwardCards.get(3)),
                "and does not land on whoever moved into the vacated slot");
    }

    @Test
    void everySurvivingForwardCanStillBeChosenAsABlockerAfterACombatBreak() {
        MainWindow mw = sixForwardBoard();
        openPartyBlockStep(mw);
        for (int i = 0; i < 6; i++) assertTrue(mw.isForwardBlockSelectable(i));

        // P2's attacker and P1's blocker trade lethal damage; both leave the field.
        mw.p1BlockingIdx = 2;
        mw.resolveCombat(mw.p2ForwardCards.get(0), false, 0, mw.p1ForwardCards.get(2), true, 2);
        mw.p1BlockingIdx = -1;
        assertEquals(5, mw.p1ForwardCards.size());
        assertEquals(1, mw.p2ForwardCards.size());

        for (int i = 0; i < 5; i++)
            assertTrue(mw.isForwardBlockSelectable(i),
                    mw.p1ForwardCards.get(i).name() + " must still be a legal blocker for the next attack");
    }

    // =========================================================================================
    // The same question for the single-attacker path, which reaches the attacker-side checks
    // through pendingP2AttackerIdx rather than pendingP2PartyIndices. The party path rebuilds its
    // target list against the live Forward row on every call, so a member that has left the field
    // simply drops out; the single path carries one index and only bounds-checks it, so if the row
    // shifted underneath it that index still resolves — to whichever Forward moved into the slot.
    //
    // Reported symptom: after a blocker and its attacker trade, some survivors stop being offered
    // as blockers for the next attack. Green glow and clickability are the same predicate —
    // refreshP1ForwardSlot feeds isForwardBlockSelectable straight into the render — so "no glow"
    // and "cannot be chosen" are one fault, not two.
    // =========================================================================================

    /** Opens the block step against a single P2 Forward, the non-party path. */
    private static void openSingleBlockStep(MainWindow mw, int p2Idx) {
        mw.pendingP2PartyIndices = null;
        mw.pendingP2Attacker     = mw.p2ForwardCards.get(p2Idx);
        mw.pendingP2AttackerIdx  = p2Idx;
    }

    @Test
    void everySurvivingForwardCanStillBlockTheNextSingleAttackAfterATrade() {
        MainWindow mw = sixForwardBoard();
        openSingleBlockStep(mw, 0);
        for (int i = 0; i < 6; i++)
            assertTrue(mw.isForwardBlockSelectable(i), "P1-" + i + " starts out a legal blocker");

        // P2's attacker and P1's blocker trade lethal damage; both leave the field.
        mw.p1BlockingIdx = 2;
        mw.resolveCombat(mw.p2ForwardCards.get(0), false, 0, mw.p1ForwardCards.get(2), true, 2);
        mw.p1BlockingIdx = -1;
        assertEquals(5, mw.p1ForwardCards.size());
        assertEquals(1, mw.p2ForwardCards.size());
        assertP1SlotListsAligned(mw, 5, "a blocker traded with its attacker");

        // P2 declares its next attack with the Forward that survived — now at slot 0, not slot 1.
        openSingleBlockStep(mw, 0);
        for (int i = 0; i < 5; i++)
            assertTrue(mw.isForwardBlockSelectable(i),
                    mw.p1ForwardCards.get(i).name() + " must still be a legal blocker for the next attack");
    }

    /**
     * The same trade, but the next block step is opened while {@code pendingP2AttackerIdx} still
     * holds the slot the broken attacker occupied — the state a caller leaves behind if it declares
     * the next attack from indices read before the row shifted. The stale index is in range, so it
     * silently names the wrong attacker rather than failing.
     */
    @Test
    void aStaleAttackerIndexDoesNotSilentlyNameADifferentAttacker() {
        MainWindow mw = sixForwardBoard();
        CardData secondAttacker = mw.p2ForwardCards.get(1);

        mw.p1BlockingIdx = 2;
        mw.resolveCombat(mw.p2ForwardCards.get(0), false, 0, mw.p1ForwardCards.get(2), true, 2);
        mw.p1BlockingIdx = -1;

        // Slot 0 now holds the *second* attacker, so an index carried over from before the break
        // resolves to a live card either way — the check has to be on identity, not on range.
        assertSame(secondAttacker, mw.p2ForwardCards.get(0),
                "the survivor slid down into the broken attacker's slot");

        openSingleBlockStep(mw, 0);
        for (int i = 0; i < 5; i++)
            assertTrue(mw.isForwardBlockSelectable(i),
                    mw.p1ForwardCards.get(i).name() + " must be selectable against the survivor");
    }

    @Test
    void aForwardCanBeChosenAsBlockerAgainstAPartyAttack() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        mw.placeP2CardInForwardZone(makeForward("Party A", "Fire", 3, 7000));
        mw.placeP2CardInForwardZone(makeForward("Party B", "Fire", 3, 5000));
        CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
        mw.placeCardInForwardZone(blocker);
        mw.gameState.getIdentity().put(blocker, true);

        openPartyBlockStep(mw);

        assertTrue(mw.isForwardBlockSelectable(0),
                "an active, unrestricted Forward may block a party attack");
    }

    @Test
    void aPartyMemberThatCannotBeBlockedGatesTheWholeParty() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        mw.placeP2CardInForwardZone(makeForward("Party A", "Fire", 3, 7000));
        mw.placeP2CardInForwardZone(makeForward("Party B", "Fire", 3, 5000));
        CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
        mw.placeCardInForwardZone(blocker);
        mw.gameState.getIdentity().put(blocker, true);

        openPartyBlockStep(mw);
        mw.p2CannotBeBlocked.add(mw.p2ForwardCards.get(1));

        assertFalse(mw.isForwardBlockSelectable(0),
                "blocking the party means blocking every member, so one unblockable member stops it");
    }

    // A Monster attacking as a Forward used to be exempt from every attacker-side restriction:
    // the enumeration behind these checks returned Forward-row indices and gave back an empty
    // list for any other row. That was a gap in the representation, not a rule — a Character
    // attacking as a Forward is a Forward while it attacks.
    @Test
    void aMonsterAttackingAsAForwardCarriesItsCannotBeBlockedGrant() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        CardData ogre = makeFieldAbilityCard("Ogre", "Fire", "Monster", "");
        mw.gameState.getIdentity().put(ogre, false);
        mw.p2MonsterCards.add(ogre);
        mw.p2MonsterStates.add(CardState.ACTIVE);
        mw.p2MonsterFrozen.add(false);
        CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
        mw.placeCardInForwardZone(blocker);
        mw.gameState.getIdentity().put(blocker, true);

        mw.pendingP2Attacker         = ogre;
        mw.pendingP2AttackerIdx      = 0;
        mw.pendingP2AttackerIsMonster = true;

        assertTrue(mw.isForwardBlockSelectable(0), "blockable before the grant");
        mw.p2CannotBeBlocked.add(ogre);
        assertFalse(mw.isForwardBlockSelectable(0),
                "the grant binds a Monster attacker exactly as it binds a Forward one");
    }

    @Test
    void aDullForwardStillCannotBlockAParty() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        mw.placeP2CardInForwardZone(makeForward("Party A", "Fire", 3, 7000));
        mw.placeP2CardInForwardZone(makeForward("Party B", "Fire", 3, 5000));
        CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
        mw.placeCardInForwardZone(blocker);
        mw.gameState.getIdentity().put(blocker, true);
        mw.p1ForwardStates.set(0, CardState.DULL);

        openPartyBlockStep(mw);

        assertFalse(mw.isForwardBlockSelectable(0), "a dull Forward cannot block, party or not");
    }

    // =========================================================================================
    // Starting a New Game while P2's attack is waiting on P1's block declaration.
    //
    // The board is emptied, but the block step does not live on the board: pendingP2Attacker /
    // pendingP2PartyIndices are what make p1InBlockDeclaration() true, and that is what holds the
    // Attack button at "Take Damage" and enabled. Both survived the reset, so the button stayed
    // live over the fresh game's empty board and pressing it ran the abandoned attack's handler
    // against p2ForwardCards.get(0) on an empty row — IndexOutOfBoundsException on the EDT, with
    // the side buttons stuck reading "Next" and "Take Damage".
    // =========================================================================================

    /** A P2 party attack of two Forwards, waiting on P1's blocker choice. */
    private static MainWindow boardAwaitingPartyBlock() {
        MainWindow mw = new MainWindow();
        enterAttackDeclarationStep(mw, false);
        mw.placeP2CardInForwardZone(makeForward("Party A", "Fire", 3, 7000));
        mw.placeP2CardInForwardZone(makeForward("Party B", "Fire", 3, 5000));
        CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
        mw.placeCardInForwardZone(blocker);
        mw.gameState.getIdentity().put(blocker, true);
        openPartyBlockStep(mw);
        return mw;
    }

    @Test
    void aNewGameEndsAPendingPartyBlockDeclaration() {
        MainWindow mw = boardAwaitingPartyBlock();
        assertEquals(List.of(0, 1), mw.pendingP2PartyIndices, "the party is waiting on a blocker");

        mw.resetForNewGame();

        assertTrue(mw.p2ForwardCards.isEmpty(), "the row the stale indices pointed into is gone");
        assertNull(mw.pendingP2PartyIndices, "so the attack that indexed it must be gone too");
        assertNull(mw.pendingP2Attacker, "and the single-attacker half of the same step");
        assertEquals(-1, mw.attackSubStep, "the new game is not in an attack");
    }

    @Test
    void aNewGameEndsAPendingSingleBlockDeclaration() {
        MainWindow mw = boardAwaitingPartyBlock();
        openSingleBlockStep(mw, 0);
        mw.p1BlockingIdx = 0;

        mw.resetForNewGame();

        assertNull(mw.pendingP2Attacker);
        assertEquals(-1, mw.pendingP2AttackerIdx);
        assertEquals(-1, mw.p1BlockingIdx, "no blocker is mid-battle in a game that just started");
    }

    @Test
    void aNewGameStartsBothPlayersFromAFreshTurnState() {
        // Swept at the end of each turn but, until resetForNewGame replaced the objects, not
        // between games: a game ended mid-turn carried its bans and multipliers into the next.
        MainWindow mw = new MainWindow();
        for (PlayerTurnState t : List.of(mw.p1Turn, mw.p2Turn)) {
            t.fwdBoostSuppressedThisTurn = true;
            t.forwardsCannotBeChosenByExBurstThisTurn = true;
            t.cannotCastSummonsThisTurn = true;
            t.cannotSearchThisTurn = true;
            t.forwardIncomingDmgMult = 2;
            t.attackDeclarationLimit = 1;
            t.nonLethalProtection = true;
            t.cardsCastThisTurn = 3;
        }

        mw.resetForNewGame();

        for (PlayerTurnState t : List.of(mw.p1Turn, mw.p2Turn)) {
            assertFalse(t.fwdBoostSuppressedThisTurn);
            assertFalse(t.forwardsCannotBeChosenByExBurstThisTurn);
            assertFalse(t.cannotCastSummonsThisTurn);
            assertFalse(t.cannotSearchThisTurn);
            assertEquals(1, t.forwardIncomingDmgMult);
            assertEquals(Integer.MAX_VALUE, t.attackDeclarationLimit);
            assertFalse(t.nonLethalProtection);
            assertEquals(0, t.cardsCastThisTurn);
        }
        assertSame(mw.p1Turn, mw.turn(true), "turn() reads the replacement, not a stale copy");
        assertSame(mw.p2Turn, mw.turn(false));
    }

    // =========================================================================================
    // Louisoix 5-120C: "…you may search for 1 Card Name Alisaie or Card Name Alphinaud and add it
    // to your hand."  The name capture ran to the trailing "and", so the filter became the single
    // unmatchable name "Alisaie or Card Name Alphinaud" and the search found nothing. Names are now
    // split into the pipe-separated form the card-name filter already understood.
    // =========================================================================================

    /** Runs a deck-search effect against a mock and returns the card-name filter it asked for. */
    private static String searchNameFilterFor(String effectText, String sourceName) {
        Consumer<GameContext> fn = ActionResolver.parse(effectText, makeForward(sourceName, "Ice", 3, 7000));
        assertNotNull(fn, "search effect should parse: " + effectText);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        ArgumentCaptor<String> nameFilter = ArgumentCaptor.forClass(String.class);
        verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
                anyInt(), any(), nameFilter.capture(), any(), any(), any(), any(), any(),
                any(), anyInt(), anyBoolean(), any());
        return nameFilter.getValue();
    }

    @Test
    void aTwoNameSearchLooksForEitherName() {
        assertEquals("Alisaie|Alphinaud", searchNameFilterFor(
                "search for 1 Card Name Alisaie or Card Name Alphinaud and add it to your hand.", "Louisoix"));
        // The filter format is the one the matcher already splits on.
        CardData alphinaud = makeForward("Alphinaud", "Ice", 2, 5000);
        assertTrue(CardFilters.meetsCardNameFilter(alphinaud, "Alisaie|Alphinaud"));
        assertFalse(CardFilters.meetsCardNameFilter(alphinaud, "Alisaie or Card Name Alphinaud"),
                "the old single-name filter could never match either card");
    }

    @Test
    void longerNameListsSplitOnEveryPrintedJoiner() {
        // Comma with no space, comma then "or" (Refia 10-128L).
        assertEquals("Arc|Ingus|Luneth", searchNameFilterFor(
                "search for 1 Card Name Arc,Card Name Ingus, or Card Name Luneth of cost 4 or less "
                + "and play it onto the field.", "Refia"));
        // Comma then plain "or", with a parenthesised name (Nero (XIV), 9-007H).
        assertEquals("Nero (XIV)|Livia|Rhitahtyn", searchNameFilterFor(
                "search for 1 Card Name Nero (XIV), Card Name Livia, or Card Name Rhitahtyn "
                + "and add it to your hand.", "Gaius"));
        // Repeated "or" with no commas (Minwu 6-103H).
        assertEquals("Scott|Minwu|Josef", searchNameFilterFor(
                "search for 1 Card Name Scott or Card Name Minwu or Card Name Josef and add it to your hand.", "Hilda"));
    }

    @Test
    void aNameListMixedWithAJobKeepsBothFilters() {
        // 26-058H — two names OR a job; the names must still split.
        assertEquals("Ashe|Basch", searchNameFilterFor(
                "search for 1 Card Name Ashe, Card Name Basch or Job Judge and add it to your hand.", "Larsa"));
    }

    @Test
    void anOtherThanClauseEndsTheNameRatherThanJoiningIt() {
        // Cyan 11-003R — "other than Card Name Cyan" is an exclusion, not part of the name.
        assertEquals("Samurai", searchNameFilterFor(
                "search for 1 Job Samurai or Card Name Samurai other than Card Name Cyan and add it to your hand.",
                "Cyan"));
    }

    @Test
    void singleNameSearchesAreUnchanged() {
        assertEquals("Ovjang", searchNameFilterFor(
                "search for 1 Card Name Ovjang and add it to your hand.", "Aphmau"));
    }

    // =========================================================================================
    // Libroarian 8-084R: "When Libroarian enters the field, remove the top 4 cards of your deck
    // from the game. / At the end of your turn, add 1 card removed by the previous effect to your
    // hand. Then, if there are no more cards removed by the previous effect left, put Libroarian
    // into the Break Zone."  The second ability refers back to what the first removed, so the
    // removal is recorded against the source card.
    // =========================================================================================

    private static final String LIBROARIAN_TEXT =
            "When Libroarian enters the field, remove the top 4 cards of your deck from the game.[[br]] "
            + "At the end of your turn, add 1 card removed by the previous effect to your hand. Then, if "
            + "there are no more cards removed by the previous effect left, put Libroarian into the Break Zone.";

    private static CardData makeLibroarian() {
        return makeAutoAbilityForward("Libroarian", LIBROARIAN_TEXT);
    }

    @Test
    void aBareDeckTopRemovalIsNotReadAsACardName() {
        // "Remove [CardName] from the game" is loose enough to swallow "the top 4 cards of your
        // deck", which removed nothing at all. Every bare deck-top removal was affected.
        CardData lib = makeLibroarian();
        assertEquals("RemoveTopOfDeckFromGame",
                ActionResolver.matchedPatternName("remove the top 4 cards of your deck from the game.", lib));
        assertEquals("RemoveTopOfDeckFromGame",
                ActionResolver.matchedPatternName("remove the top 10 cards of your deck from the game.", lib));
        // Genuine named removals still resolve as such.
        assertEquals("RemoveNamedFromGame",
                ActionResolver.matchedPatternName("Remove Libroarian from the game.", lib));
    }

    // Lightning 16-124H (Switch Schemata): a self-blink. The two sentences resolve independently —
    // the first removes Lightning from the game, the second schedules it back for the end phase.
    @Test
    void lightningSwitchSchemataRemovesItselfAndSchedulesItsReturn() {
        CardData lightning = makeForward("Lightning", "Lightning", 3, 7000);
        String effect = "Remove Lightning from the game. Play Lightning onto the field at the end of the turn.";
        assertEquals("RemoveNamedFromGame + EndOfTurnPlayNamedOntoField",
                ActionResolver.matchedPatternName(effect, lightning));

        Consumer<GameContext> fn = ActionResolver.parse(effect, lightning);
        assertNotNull(fn);
        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        // The self-referential removal goes through the source-aware route, which searches the
        // field first and matches on identity. She is standing when this resolves, so the card
        // that goes is the same one either way — but with two Lightnings out, a name scan had no
        // way to say which, and this does.
        verify(ctx).removeSourceCardFromGame(lightning);
        verify(ctx, never()).removeNamedCardFromGame(any());
        // The return is queued, not immediate, and must not go through the Break Zone route.
        verify(ctx, never()).playAllByNameFromOwnBreakZoneDull(any(), anyBoolean());
        ArgumentCaptor<Consumer<GameContext>> delayed = ArgumentCaptor.forClass(Consumer.class);
        verify(ctx).addEndOfTurnEffect(delayed.capture());

        GameContext endPhase = mock(GameContext.class);
        delayed.getValue().accept(endPhase);
        // By identity — this Lightning, from wherever the first sentence left her — not by name.
        verify(endPhase).playSourceFromRfpOntoField(lightning);
        verify(endPhase, never()).playNamedFromHoldingZoneOntoField(anyString());
    }

    // The same wording with a pronoun (Kytes 15-047R, Ghost (VII) 20-046C) points at a card chosen
    // earlier in the ability, not at a name any holding zone could be searched for.
    @Test
    void playItOntoFieldAtEndOfTurnIsNotClaimedAsANamedPlay() {
        CardData kytes = makeForward("Kytes", "Wind", 2, 5000);
        assertNull(ActionResolver.parse("Play it onto the field at the end of the turn.", kytes),
                "\"it\" is not a card name the holding-zone lookup could resolve");
    }

    /** Puts Libroarian on P2's field without firing its enter-the-field trigger through the stack. */
    private static CardData placeLibroarianForP2(MainWindow mw) {
        CardData lib = makeLibroarian();
        mw.gameState.getIdentity().put(lib, false);
        mw.suppressAutoAbilityForNextCards = 1;
        mw.placeP2CardInForwardZone(lib);
        return lib;
    }

    private static Consumer<GameContext> libroarianAbility(CardData lib, String trigger) {
        AutoAbility a = lib.autoAbilities().stream()
                .filter(x -> trigger.equals(x.trigger())).findFirst().orElseThrow();
        return ActionResolver.parse(a.effectText(), lib);
    }

    @Test
    void libroarianHandsBackOneRemovedCardPerTurnThenBreaks() {
        MainWindow mw = new MainWindow();
        CardData lib = placeLibroarianForP2(mw);
        for (int i = 1; i <= 6; i++) {
            CardData deckCard = makeForward("Deck" + i, "Wind", i, 5000);
            mw.gameState.getIdentity().put(deckCard, false);   // owner, as a real deck registers
            mw.gameState.getP2MainDeck().add(deckCard);
        }

        libroarianAbility(lib, "enters the field").accept(mw.buildGameContext(false));
        assertEquals(2, mw.gameState.getP2MainDeck().size(), "4 of the 6 deck cards left the deck");
        assertEquals(4, mw.gameState.getP2PermanentRfp().size());
        assertEquals(4, mw.cardsRemovedBySource.get(lib).size(), "and were recorded against Libroarian");

        // One comes back per end phase; on the fourth the pile is empty and Libroarian breaks.
        Consumer<GameContext> endOfTurn = libroarianAbility(lib, "end of your turn");
        for (int turn = 1; turn <= 4; turn++) {
            endOfTurn.accept(mw.buildGameContext(false));
            assertEquals(turn, mw.gameState.getP2Hand().size(), "one card retrieved on turn " + turn);
            assertEquals(4 - turn, mw.gameState.getP2PermanentRfp().size());
        }
        assertTrue(mw.p2ForwardCards.isEmpty(), "the last retrieval empties the pile and breaks Libroarian");
        assertTrue(mw.gameState.getP2BreakZone().contains(lib));
        assertFalse(mw.cardsRemovedBySource.containsKey(lib), "the tracking entry is dropped when empty");
    }

    @Test
    void libroarianWithNothingRemovedBreaksImmediately() {
        MainWindow mw = new MainWindow();
        CardData lib = placeLibroarianForP2(mw);

        // Nothing was ever removed (an empty deck on entry), so there is nothing to hand back.
        libroarianAbility(lib, "end of your turn").accept(mw.buildGameContext(false));

        assertTrue(mw.p2ForwardCards.isEmpty(), "no cards left removed — Libroarian goes to the Break Zone");
        assertTrue(mw.gameState.getP2Hand().isEmpty());
    }

    @Test
    void eachLibroarianTracksItsOwnRemovedCards() {
        // One per side — the uniqueness rule forbids two on the same field.
        MainWindow mw = new MainWindow();
        CardData p2Lib = placeLibroarianForP2(mw);
        CardData p1Lib = makeLibroarian();
        mw.gameState.getIdentity().put(p1Lib, true);
        mw.suppressAutoAbilityForNextCards = 1;
        mw.placeCardInForwardZone(p1Lib);
        for (int i = 1; i <= 6; i++) {
            CardData deckCard = makeForward("Deck" + i, "Wind", i, 5000);
            mw.gameState.getIdentity().put(deckCard, false);   // owner, as a real deck registers
            mw.gameState.getP2MainDeck().add(deckCard);
        }

        libroarianAbility(p2Lib, "enters the field").accept(mw.buildGameContext(false));
        assertEquals(4, mw.cardsRemovedBySource.get(p2Lib).size());
        assertNull(mw.cardsRemovedBySource.get(p1Lib),
                "the piles are keyed by card identity, not by card name");

        // P1's copy removed nothing, so its end-of-turn ability breaks it — P2's pile is untouched.
        libroarianAbility(p1Lib, "end of your turn").accept(mw.buildGameContext(true));
        assertTrue(mw.p1ForwardCards.isEmpty(), "P1's copy broke with an empty pile");
        assertEquals(1, mw.p2ForwardCards.size(), "P2's copy is unaffected");
        assertEquals(4, mw.gameState.getP2PermanentRfp().size(), "and keeps its four removed cards");
    }

    // =========================================================================================
    // "Cards removed by [CardName]'s ability" — the same pile Libroarian tracks, called back by
    // name: Gutsco 14-010H and Cloud of Darkness B-012 take all of it on leaving the field,
    // Cloud of Darkness 10-140S takes 1 and bins the rest, and Anima 19-123H pays off at 5+.
    // The Cloud of Darkness cards also scale their power off the pile.
    // =========================================================================================

    private static final String GUTSCO_LEAVES =
            "add all the cards removed by Gutsco's ability to your hand.";
    private static final String COD_LEAVES_ONE =
            "add 1 card removed by Cloud of Darkness' ability to your hand, and put the rest of the "
            + "cards into the Break Zone.";
    private static final String ANIMA_END_OF_TURN =
            "remove the top card of your deck from the game. Then, if there are 5 or more cards removed "
            + "by Anima's ability, add them to your hand and break all the Forwards opponent controls.";

    /** Stocks P2's deck with {@code n} identified cards and returns them in deck order. */
    private static List<CardData> stockP2Deck(MainWindow mw, int n) {
        List<CardData> cards = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            CardData c = makeForward("Deck" + i, "Dark", 1, 3000);
            mw.gameState.getIdentity().put(c, false);
            mw.gameState.getP2MainDeck().add(c);
            cards.add(c);
        }
        return cards;
    }

    @Test
    void gutscoTakesItsWholePileBackOnLeavingTheField() {
        MainWindow mw = new MainWindow();
        CardData gutsco = makeAutoAbilityForward("Gutsco", "");
        mw.gameState.getIdentity().put(gutsco, false);
        stockP2Deck(mw, 5);
        GameContext ctx = mw.buildGameContext(false);

        // Three separate removals build one pile.
        for (int i = 0; i < 3; i++) ctx.removeTopCardsOfDeckFromGame(1, gutsco);
        assertEquals(3, mw.cardsRemovedBySource.get(gutsco).size());

        ActionResolver.parse(GUTSCO_LEAVES, gutsco).accept(ctx);
        assertEquals(3, mw.gameState.getP2Hand().size(), "all three came back");
        assertEquals(0, mw.gameState.getP2PermanentRfp().size());
        assertFalse(mw.cardsRemovedBySource.containsKey(gutsco));
    }

    @Test
    void cloudOfDarknessKeepsOneAndBinsTheRest() {
        MainWindow mw = new MainWindow();
        CardData cod = makeAutoAbilityForward("Cloud of Darkness", "");
        mw.gameState.getIdentity().put(cod, false);
        stockP2Deck(mw, 5);
        GameContext ctx = mw.buildGameContext(false);
        for (int i = 0; i < 4; i++) ctx.removeTopCardsOfDeckFromGame(1, cod);

        ActionResolver.parse(COD_LEAVES_ONE, cod).accept(ctx);

        assertEquals(1, mw.gameState.getP2Hand().size(), "one card to hand");
        assertEquals(3, mw.gameState.getP2BreakZone().size(), "the other three to the Break Zone");
        assertEquals(0, mw.gameState.getP2PermanentRfp().size(), "none left out of the game");
    }

    @Test
    void cloudOfDarknessPowerScalesWithItsPile() {
        String codText = "At the end of each of your turns, remove the top card of your deck from the game.[[br]] "
                + "Cloud of Darkness gains +1000 power for each card removed by Cloud of Darkness' ability.";
        List<ScalingSelfPowerBoost> boosts =
                CardData.parseScalingSelfPowerBoosts(codText, "Forward", "Cloud of Darkness");
        assertEquals(1, boosts.size());
        assertEquals(ScalingSelfPowerBoost.Source.CARDS_REMOVED_BY_OWN_ABILITY, boosts.get(0).source());
        assertEquals(1000, boosts.get(0).perUnit());

        MainWindow mw = new MainWindow();
        CardData cod = new CardData(null, "Cloud of Darkness", "Dark", 3, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), boosts,
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, codText);
        mw.placeCardInForwardZone(cod);
        mw.gameState.getIdentity().put(cod, true);
        assertEquals(7000, mw.effectiveP1ForwardPower(0), "empty pile — base power");

        for (int i = 1; i <= 3; i++) {
            CardData c = makeForward("Deck" + i, "Dark", 1, 3000);
            mw.gameState.getIdentity().put(c, true);
            mw.gameState.getP1MainDeck().add(c);
        }
        mw.buildGameContext(true).removeTopCardsOfDeckFromGame(3, cod);
        assertEquals(10000, mw.effectiveP1ForwardPower(0), "+1000 per card removed by its own ability");
    }

    @Test
    void animaPaysOffOnlyOnceFiveCardsAreRemoved() {
        MainWindow mw = new MainWindow();
        CardData anima = makeAutoAbilityForward("Anima", "");
        mw.gameState.getIdentity().put(anima, false);
        stockP2Deck(mw, 8);
        CardData victim = makeForward("Victim", "Fire", 3, 7000);
        mw.placeCardInForwardZone(victim);
        mw.gameState.getIdentity().put(victim, true);

        Consumer<GameContext> endOfTurn = ActionResolver.parse(ANIMA_END_OF_TURN, anima);
        assertNotNull(endOfTurn);

        // Turns 1-4: one card leaves the deck each turn and the payoff stays locked.
        for (int turn = 1; turn <= 4; turn++) {
            endOfTurn.accept(mw.buildGameContext(false));
            assertEquals(turn, mw.gameState.getP2PermanentRfp().size(), "pile grows on turn " + turn);
            assertEquals(List.of(victim), mw.p1ForwardCards, "no mass break below the threshold");
            assertTrue(mw.gameState.getP2Hand().isEmpty());
        }

        // Turn 5 reaches five removed cards: they all come back and the opponent's board is swept.
        endOfTurn.accept(mw.buildGameContext(false));
        assertEquals(5, mw.gameState.getP2Hand().size(), "all five returned to hand");
        assertEquals(0, mw.gameState.getP2PermanentRfp().size());
        assertTrue(mw.p1ForwardCards.isEmpty(), "all opposing Forwards broken");
    }

    @Test
    void animaCountsTheCardsItsEnterFieldAbilityRemovedToo() {
        // "cards removed by Anima's ability" covers the 2 Break Zone cards its ETF removes, not just
        // the deck cards — so the removal is credited to whichever ability is resolving.
        MainWindow mw = new MainWindow();
        CardData anima = makeAutoAbilityForward("Anima", "");
        mw.gameState.getIdentity().put(anima, false);
        CardData bz1 = makeForward("BzOne", "Dark", 2, 5000);
        CardData bz2 = makeForward("BzTwo", "Dark", 2, 5000);
        mw.gameState.getP2BreakZone().add(bz1);
        mw.gameState.getP2BreakZone().add(bz2);
        mw.gameState.getIdentity().put(bz1, false);
        mw.gameState.getIdentity().put(bz2, false);

        GameContext ctx = mw.buildGameContext(false);
        mw.currentAbilitySource = anima;                 // as the stack sets while an ability resolves
        try {
            ctx.removeTargetFromGame(new ForwardTarget(false, 1, ForwardTarget.CardZone.BREAK_ZONE));
            ctx.removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
        } finally {
            mw.currentAbilitySource = null;
        }

        assertEquals(2, ctx.cardsRemovedBySourceCount(anima),
                "Break Zone removals join the same pile as deck-top removals");
    }

    // =========================================================================================
    // Vayne 9-022L: All the Forwards opponent controls gain "At the end of your turn, if you don't
    // pay 《1》, break this Forward."  A continuous field grant, so it is read off Vayne at the
    // moment it fires; each granted Forward resolves its own copy, and "this Forward" means the
    // Forward that received the ability — not Vayne.
    // =========================================================================================


    @Test
    void vaynesGrantIsReadOffItsFieldAbility() {
        CardData vayne = makeVayne();
        ActionResolver.ForwardAbilityGrant grant =
                ActionResolverFieldAbility.tryParseForwardAbilityGrant(vayne.fieldAbilities().get(0).effectText());
        assertNotNull(grant, "the field ability is recognised as a grant");
        assertTrue(grant.affectsOpponent(), "it hits the Forwards the opponent controls");

        // "this Forward" resolves to the grantee, so the granted effect is built per Forward.
        CardData grantee = makeForward("Grantee", "Fire", 3, 7000);
        assertNotNull(ActionResolverFieldAbility.tryParseGrantedEndOfTurnEffect(grant.abilityText(), grantee));
        assertNull(ActionResolverFieldAbility.tryParseGrantedEndOfTurnEffect("At the beginning of your turn, draw 1 card.", grantee),
                "only end-of-turn grants fire from this path");
    }

    @Test
    void theBareEndOfYourTurnWordingIsTheSameTriggerAsEachOfYourTurns() {
        // Rem 9-059R and Death Machine 8-102R print the short form; both mean the controller's
        // own end phase, which is the trigger key "end of your turn".
        List<AutoAbility> rem = CardData.parseAutoAbilities("At the end of your turn, activate Rem.");
        assertEquals(1, rem.size());
        assertEquals("end of your turn", rem.get(0).trigger());
        assertEquals("activate Rem.", rem.get(0).effectText());

        List<AutoAbility> deathMachine = CardData.parseAutoAbilities(
                "At the end of your turn, choose 1 Forward opponent controls. Break it.");
        assertEquals(1, deathMachine.size());
        assertEquals("end of your turn", deathMachine.get(0).trigger());
        assertNotNull(ActionResolver.parse(deathMachine.get(0).effectText(),
                makeForward("Death Machine", "Fire", 5, 9000)));
    }

    @Test
    void vaynesQuotedTriggerDoesNotBecomeVaynesOwnAbility() {
        // The grant prints "At the end of your turn, …" inside quotes. Read as Vayne's own ability
        // it would charge Vayne's controller and break Vayne — it belongs to the Forwards it grants.
        assertTrue(CardData.parseAutoAbilities(VAYNE_9_022L_TEXT).isEmpty(),
                "quoted text is not the printing card's own auto ability");
        assertEquals(1, CardData.parseFieldAbilities(VAYNE_9_022L_TEXT, "Forward").size(),
                "the segment stays a field ability so the grant can be read off it");
    }

    @Test
    void vayneBreaksEachUnpaidOpposingForwardAtTheEndOfTheirTurn() {
        MainWindow mw = new MainWindow();
        CardData vayne = makeVayne();
        mw.placeP2CardInForwardZone(vayne);
        mw.gameState.getIdentity().put(vayne, false);
        CardData a = makeForward("VictimA", "Fire", 3, 7000);
        CardData b = makeForward("VictimB", "Fire", 2, 5000);
        mw.placeCardInForwardZone(a); mw.gameState.getIdentity().put(a, true);
        mw.placeCardInForwardZone(b); mw.gameState.getIdentity().put(b, true);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(true);

        assertTrue(mw.p1ForwardCards.isEmpty(), "P1 could pay for neither Forward");
        assertTrue(mw.gameState.getP1BreakZone().containsAll(List.of(a, b)),
                "each Forward broke on its own copy of the ability");
        assertEquals(List.of(vayne), mw.p2ForwardCards, "Vayne is not affected by its own grant");
    }

    @Test
    void vaynesGrantDoesNotFireOnItsControllersOwnTurn() {
        MainWindow mw = new MainWindow();
        CardData vayne = makeVayne();
        mw.placeP2CardInForwardZone(vayne);
        mw.gameState.getIdentity().put(vayne, false);
        CardData victim = makeForward("Victim", "Fire", 3, 7000);
        mw.placeCardInForwardZone(victim);
        mw.gameState.getIdentity().put(victim, true);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);   // end of P2's turn

        assertEquals(List.of(victim), mw.p1ForwardCards,
                "\"your turn\" is the granted Forward's controller's turn, not Vayne's");
    }

    @Test
    void theAiPaysVaynesTollOutOfItsBackups() {
        MainWindow mw = new MainWindow();
        CardData vayne = makeVayne();
        mw.placeCardInForwardZone(vayne);              // P1 controls Vayne this time
        mw.gameState.getIdentity().put(vayne, true);
        CardData aiForward = makeForward("Survivor", "Fire", 3, 7000);
        mw.placeP2CardInForwardZone(aiForward);
        mw.gameState.getIdentity().put(aiForward, false);
        CardData backup = makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", "");
        mw.p2BackupCards[0]  = backup;
        mw.p2BackupStates[0] = CardState.ACTIVE;

        mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);

        assertEquals(List.of(aiForward), mw.p2ForwardCards, "the AI paid rather than lose the Forward");
        assertEquals(CardState.DULL, mw.p2BackupStates[0], "it dulled a Backup for the 《1》");
    }

    @Test
    void aVayneThatHasLeftTheFieldGrantsNothing() {
        MainWindow mw = new MainWindow();
        CardData victim = makeForward("Victim", "Fire", 3, 7000);
        mw.placeCardInForwardZone(victim);
        mw.gameState.getIdentity().put(victim, true);

        mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(true);

        assertEquals(List.of(victim), mw.p1ForwardCards, "no granter on the field, no toll");
    }

    // =========================================================================================
    // Control transfer runs in both directions off one primitive: whichever side holds the card
    // gives it up to the other. Stealing, handing a card over, and returning a borrowed card at
    // end of turn are the same move, so P2 taking from P1 works exactly as P1 taking from P2.
    // =========================================================================================

    private static final String GAIN_CONTROL = "choose 1 Forward. You gain control of it.";
    private static final String BORROW_EOT =
            "choose 1 Forward. You gain control of it until the end of the turn.";

    /** Runs a "gain control" effect for {@code thiefIsP1} against the opponent's Forward at index 0. */
    private static void resolveSteal(MainWindow mw, boolean thiefIsP1, String effectText) {
        GameContext ctx = mw.buildGameContext(thiefIsP1);
        ctx.preloadTargets(List.of(new ForwardTarget(!thiefIsP1, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(effectText, makeForward("Thief", "Dark", 5, 9000)).accept(ctx);
    }

    @Test
    void eitherPlayerCanTakeControlOfTheOpponentsForward() {
        MainWindow p2Steals = new MainWindow();
        CardData victim1 = makeForward("Victim", "Dark", 4, 8000);
        p2Steals.placeCardInForwardZone(victim1);
        p2Steals.gameState.getIdentity().put(victim1, true);
        resolveSteal(p2Steals, false, GAIN_CONTROL);
        assertEquals(List.of(victim1), p2Steals.p2ForwardCards, "P2 took P1's Forward");
        assertTrue(p2Steals.p1ForwardCards.isEmpty());
        // The parallel per-slot lists must stay the same length as the card list on arrival.
        assertEquals(1, p2Steals.p2ForwardStates.size());
        assertEquals(1, p2Steals.p2ForwardDamage.size());

        MainWindow p1Steals = new MainWindow();
        CardData victim2 = makeForward("Victim", "Dark", 4, 8000);
        p1Steals.placeP2CardInForwardZone(victim2);
        p1Steals.gameState.getIdentity().put(victim2, false);
        resolveSteal(p1Steals, true, GAIN_CONTROL);
        assertEquals(List.of(victim2), p1Steals.p1ForwardCards, "the original direction still works");
        assertTrue(p1Steals.p2ForwardCards.isEmpty());
    }

    @Test
    void stealingIntoADuplicateSendsBothCopiesToTheirOwnersBreakZones() {
        MainWindow mw = new MainWindow();
        CardData p1Copy = makeForward("Victim", "Dark", 4, 8000);
        CardData p2Copy = makeForward("Victim", "Dark", 4, 8000);
        mw.placeCardInForwardZone(p1Copy);
        mw.gameState.getIdentity().put(p1Copy, true);
        mw.placeP2CardInForwardZone(p2Copy);
        mw.gameState.getIdentity().put(p2Copy, false);

        resolveSteal(mw, false, GAIN_CONTROL);   // P2 already controls a Victim

        assertTrue(mw.p1ForwardCards.isEmpty());
        assertTrue(mw.p2ForwardCards.isEmpty());
        assertTrue(mw.gameState.getP1BreakZone().contains(p1Copy), "each copy went to its own owner");
        assertTrue(mw.gameState.getP2BreakZone().contains(p2Copy));
    }

    @Test
    void aForwardP2BorrowedUntilEndOfTurnGoesBackToP1() {
        MainWindow mw = new MainWindow();
        CardData loaner = makeForward("Loaner", "Dark", 3, 6000);
        mw.placeCardInForwardZone(loaner);
        mw.gameState.getIdentity().put(loaner, true);

        resolveSteal(mw, false, BORROW_EOT);
        assertEquals(List.of(loaner), mw.p2ForwardCards, "borrowed by P2");

        mw.fireEndOfTurnEffects(false);
        assertEquals(List.of(loaner), mw.p1ForwardCards, "returned to P1 at end of turn");
        assertTrue(mw.p2ForwardCards.isEmpty());
    }

    @Test
    void ultimeciaWorksForTheAiNowThatP2CanTakeControl() {
        MainWindow mw = new MainWindow();
        CardData ultimecia = makeForward("Ultimecia", "Dark", 5, 9000);
        CardData victim    = makeForward("Victim", "Dark", 4, 8000);
        mw.placeCardInForwardZone(victim);
        mw.gameState.getIdentity().put(victim, true);   // P1 owns it

        GameContext ctx = mw.buildGameContext(false);   // the AI resolves Ultimecia
        ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(ULTIMECIA_STEAL, ultimecia).accept(ctx);

        assertTrue(mw.p1ForwardCards.isEmpty(), "the AI took it");
        assertTrue(mw.p2ForwardCards.isEmpty(), "and could not pay 《4》, so it broke");
        assertTrue(mw.gameState.getP1BreakZone().contains(victim),
                "it goes to P1's Break Zone — P1 still owns it");
    }

    @Test
    void ultimeciaChargesTheStolenForwardsOwnCost() {
        CardData ultimecia = makeForward("Ultimecia", "Dark", 5, 9000);
        Consumer<GameContext> steal = ActionResolver.parse(ULTIMECIA_STEAL, ultimecia);
        assertNotNull(steal);
        ForwardTarget target = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

        for (int cost : new int[]{4, 1}) {
            CardData victim = makeForward("Victim", "Dark", cost, 8000);
            GameContext ctx = mock(GameContext.class);
            when(ctx.consumePreloadedTargets()).thenReturn(List.of(target));
            when(ctx.targetCard(target)).thenReturn(victim);
            when(ctx.selfControlsCard(victim)).thenReturn(true);

            steal.accept(ctx);

            verify(ctx).gainControlOfForward(target, "permanent", false);
            verify(ctx).mayPayCostOrElse(eq(cost), isNull(), eq(0), any(Runnable.class));
        }
    }

    // =========================================================================================
    // Waltrill 8-047C: "When Waltrill enters the field, place up to 2 cards from your hand at the
    // bottom of your deck in any order. Then, draw the same number of cards as were returned to
    // your deck."  The redraw is sized by what was actually returned, and returning nothing is a
    // legal choice — so the count cannot be baked into the parsed effect.
    // =========================================================================================

    private static final String WALTRILL_TEXT =
            "When Waltrill enters the field, place up to 2 cards from your hand at the bottom of your "
            + "deck in any order. Then, draw the same number of cards as were returned to your deck.";

    private static final String WALTRILL_ETB =
            "place up to 2 cards from your hand at the bottom of your deck in any order. "
            + "Then, draw the same number of cards as were returned to your deck.";

    @Test
    void waltrillEnterFieldAbilityParsesAsAnUpToCycle() {
        List<AutoAbility> abilities = CardData.parseAutoAbilities(WALTRILL_TEXT);
        assertEquals(1, abilities.size());
        assertEquals("enters the field", abilities.get(0).trigger());
        assertEquals(WALTRILL_ETB, abilities.get(0).effectText());
        assertEquals("PlaceUpToHandToBottomThenRedraw",
                ActionResolver.matchedPatternName(abilities.get(0).effectText(), null));
    }

    @Test
    void waltrillDrawsExactlyAsManyCardsAsWereReturned() {
        Consumer<GameContext> fn = ActionResolver.parse(WALTRILL_ETB, null);
        assertNotNull(fn);

        // Returned 1 of the allowed 2 → draw 1.
        GameContext ctx = mock(GameContext.class);
        when(ctx.placeUpToFromHandToBottomOfDeck(2)).thenReturn(1);
        fn.accept(ctx);
        verify(ctx).drawCards(1);

        // Returned nothing → draw nothing.
        GameContext none = mock(GameContext.class);
        when(none.placeUpToFromHandToBottomOfDeck(2)).thenReturn(0);
        fn.accept(none);
        verify(none, never()).drawCards(anyInt());
    }

    @Test
    void waltrillCyclesTheAiHandWithoutChangingItsSize() {
        MainWindow mw = new MainWindow();
        CardData a = makeForward("A", "Wind", 2, 5000);
        CardData b = makeForward("B", "Wind", 3, 7000);
        mw.gameState.getP2Hand().add(a);
        mw.gameState.getP2Hand().add(b);
        CardData top1 = makeForward("Top1", "Wind", 1, 3000);
        CardData top2 = makeForward("Top2", "Wind", 1, 3000);
        mw.gameState.getP2MainDeck().add(top1);
        mw.gameState.getP2MainDeck().add(top2);

        ActionResolver.parse(WALTRILL_ETB, null).accept(mw.buildGameContext(false));

        assertEquals(2, mw.gameState.getP2Hand().size(), "returned 2, drew 2");
        assertEquals(List.of(top1, top2), mw.gameState.getP2Hand(),
                "the AI drew the two cards that were on top");
        assertEquals(2, mw.gameState.getP2MainDeck().size(), "deck size is unchanged by a cycle");
        assertTrue(mw.gameState.getP2MainDeck().containsAll(List.of(a, b)),
                "the returned cards went under the deck");
    }

    // =========================================================================================
    // Serafie 1-109R: "EX BURST When Serafie enters the field, each player selects 1 Forward from
    // his/her Break Zone and adds it to his/her hand."  Shares the both-players salvage effect with
    // Cu Chaspel 18-021R ("1 card"), which is unrestricted — Serafie's names a type, so Backups,
    // Monsters and Summons sitting in either Break Zone are not eligible.
    // =========================================================================================

    private static final String SERAFIE_TEXT =
            "[[ex]]EX BURST[[/]] When Serafie enters the field, each player selects 1 Forward "
            + "from his/her Break Zone and adds it to his/her hand.";

    private static final String SERAFIE_ETB =
            "each player selects 1 Forward from his/her Break Zone and adds it to his/her hand.";

    @Test
    void serafieEnterFieldAbilityParsesAsAnEachPlayerSalvage() {
        List<AutoAbility> abilities = CardData.parseAutoAbilities(SERAFIE_TEXT);
        assertEquals(1, abilities.size(), "one enter-the-field trigger");
        assertEquals("enters the field", abilities.get(0).trigger());
        assertEquals(SERAFIE_ETB, abilities.get(0).effectText());
        assertEquals("EachPlayerSalvageFromBreakZone",
                ActionResolver.matchedPatternName(abilities.get(0).effectText(), null));
    }

    @Test
    void serafieSalvagesForwardsOnlyWhileCuChaspelTakesAnyCard() {
        Consumer<GameContext> serafie = ActionResolver.parse(SERAFIE_ETB, null);
        assertNotNull(serafie, "Serafie's enter-the-field ability resolves");
        GameContext ctx = mock(GameContext.class);
        serafie.accept(ctx);
        verify(ctx).eachPlayerSalvageFromBreakZone(1, true, false, false, false);

        Consumer<GameContext> cuChaspel = ActionResolver.parse(
                "each player selects 1 card from their Break Zone and adds it to their hand.", null);
        assertNotNull(cuChaspel);
        GameContext ctx2 = mock(GameContext.class);
        cuChaspel.accept(ctx2);
        verify(ctx2).eachPlayerSalvageFromBreakZone(1, true, true, true, true);
    }

    @Test
    void serafieRetrievesEachPlayersOwnForwardAndSkipsOtherCardTypes() {
        MainWindow mw = new MainWindow();
        // P1's Break Zone holds nothing eligible, so no dialog is raised for P1.
        mw.gameState.getP1BreakZone().add(makeJobCard("Ifrit", "Fire", "Summon", "Eikon"));
        // P2 must skip the Summon and the Backup and take the one Forward.
        mw.gameState.getP2BreakZone().add(makeJobCard("Shiva", "Ice", "Summon", "Eikon"));
        mw.gameState.getP2BreakZone().add(makeJobCard("Sage", "Earth", "Backup", "Scholar"));
        CardData p2Forward = makeForward("Zidane", "Wind", 3, 7000);
        mw.gameState.getP2BreakZone().add(p2Forward);

        ActionResolver.parse(SERAFIE_ETB, null).accept(mw.buildGameContext(true));

        assertEquals(List.of(p2Forward), mw.gameState.getP2Hand(),
                "the AI salvaged its only eligible Forward");
        assertEquals(2, mw.gameState.getP2BreakZone().size(), "Summon and Backup stayed behind");
        assertTrue(mw.gameState.getP1Hand().isEmpty(), "P1 had no eligible Forward to take");
        assertEquals(1, mw.gameState.getP1BreakZone().size(), "P1's Summon stayed behind");
    }

    // =========================================================================================
    // Attack-conditional action abilities ("...while X is attacking", "...while a party you control
    // is attacking") must stay usable after the attack is declared, while P1 holds priority before
    // passing with Next. The Attack button empties p1AttackSelection when it fires the declaration,
    // so the gate reads the declared attackers instead.
    // =========================================================================================

    private static final String WHILE_ATTACKING_ABILITY =
            "《Dull》: Choose 1 Forward. Deal it 4000 damage. "
            + "You can only use this ability while Vaan is attacking.";

    private static final String WHILE_PARTY_ATTACKING_ABILITY =
            "《Dull》: Choose 1 Forward. Deal it 4000 damage. "
            + "You can only use this ability while a party you control is attacking.";

    @Test
    void whileAttackingAbilityIsUsableOnceTheAttackIsDeclared() {
        MainWindow mw = new MainWindow();
        enterP1AttackPhase(mw);
        ActionAbility ab = CardData.parseActionAbilities(WHILE_ATTACKING_ABILITY).get(0);
        CardData vaan = makeForward("Vaan", "Wind", 3, 7000, List.of(ab));
        mw.placeCardInForwardZone(vaan); // P1 idx 0

        assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, vaan, true),
                "nothing declared yet — Vaan is not attacking");

        // Sub-step 1: Vaan is picked but not yet declared; lining the ability up still works.
        mw.p1AttackSelection.add(0);
        assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, vaan, true),
                "selected as an attacker");

        // The Attack button clears the selection as it declares — the ability must survive that.
        mw.p1AttackSelection.clear();
        mw.p1DeclaredAttackers.add(vaan);
        assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, vaan, true),
                "declared attacker — usable while P1 holds priority");
    }

    @Test
    void whilePartyAttackingAbilityNeedsTwoDeclaredAttackers() {
        MainWindow mw = new MainWindow();
        enterP1AttackPhase(mw);
        ActionAbility ab = CardData.parseActionAbilities(WHILE_PARTY_ATTACKING_ABILITY).get(0);
        CardData firion = makeForward("Firion", "Fire", 2, 7000, List.of(ab));
        CardData ally   = makeForward("Ally", "Fire", 3, 7000);
        mw.placeCardInForwardZone(firion); // P1 idx 0
        mw.placeCardInForwardZone(ally);   // P1 idx 1

        mw.p1DeclaredAttackers.add(firion);
        assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, firion, true),
                "a lone attacker is not a party");

        mw.p1DeclaredAttackers.add(ally);
        assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, firion, true),
                "two declared attackers form the party");
    }

    @Test
    void p1AttackersDoNotEnableTheOpponentsAttackConditionalAbilities() {
        MainWindow mw = new MainWindow();
        enterP1AttackPhase(mw);
        ActionAbility ab = CardData.parseActionAbilities(WHILE_ATTACKING_ABILITY).get(0);
        CardData p2Vaan = makeForward("Vaan", "Wind", 3, 7000, List.of(ab));
        mw.placeP2CardInForwardZone(p2Vaan);

        CardData p1Vaan = makeForward("Vaan", "Wind", 3, 7000, List.of(ab));
        mw.placeCardInForwardZone(p1Vaan);
        mw.p1DeclaredAttackers.add(p1Vaan);

        assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, p1Vaan, true),
                "P1's Vaan is the one attacking");
        assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, p2Vaan, false),
                "the check is per side — P2 has declared no attackers");
    }

    @Test
    void p2sAttackerStaysAttackingAfterTheBlockIsCommitted() {
        MainWindow mw = new MainWindow();
        enterP1AttackPhase(mw);
        ActionAbility ab = CardData.parseActionAbilities(WHILE_ATTACKING_ABILITY).get(0);
        CardData p2Vaan = makeForward("Vaan", "Wind", 3, 7000, List.of(ab));
        mw.placeP2CardInForwardZone(p2Vaan);

        // P2 declared the attack. The engine drops its pending-blocker state the moment P1 commits
        // a block, so the ability must ride on the declared-attacker list, which lives until the
        // combat resolves — otherwise it goes dead at the blocker-declared checkpoint.
        mw.p2DeclaredAttackers.add(p2Vaan);
        assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, p2Vaan, false),
                "still attacking through blocker declaration and damage");

        mw.p2DeclaredAttackers.clear(); // combat resolved
        assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, p2Vaan, false),
                "no longer attacking once the combat is over");
    }

    // =========================================================================================
    // The Crystal Exarch 13-133S: "At the beginning of the Attack Phase during each player's
    // turn, choose 1 Forward. It gains +2000 power until the end of the turn."
    //
    // "during each player's turn" is the both-turns variant of the "during each of your turns"
    // wording, so it needs its own trigger key ("beginning of attack phase each turn") that the
    // Attack Phase fires for BOTH sides' cards, no matter whose turn it is.
    // =========================================================================================

    private static final String CRYSTAL_EXARCH_TEXT =
            "At the beginning of the Attack Phase during each player's turn, choose 1 Forward. "
            + "It gains +2000 power until the end of the turn.[[br]]"
            + "Damage 5 -- The Crystal Exarch gains \"When The Crystal Exarch attacks, choose 1 Forward. "
            + "If its power is less than The Crystal Exarch's power, break it.\"[[br]]";

    private static final String CRYSTAL_EXARCH_ATTACK_PHASE_EFFECT =
            "choose 1 Forward. It gains +2000 power until the end of the turn.";

    private static CardData makeCrystalExarch() {
        return new CardData(null, "The Crystal Exarch", "Earth", 5, 8000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(CRYSTAL_EXARCH_TEXT), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, CRYSTAL_EXARCH_TEXT);
    }

    @Test
    void crystalExarchAttackPhaseAbilityUsesTheEachPlayersTurnTrigger() {
        List<AutoAbility> abilities = CardData.parseAutoAbilities(CRYSTAL_EXARCH_TEXT);
        List<AutoAbility> attackPhase = abilities.stream()
                .filter(a -> "beginning of attack phase each turn".equals(a.trigger()))
                .toList();
        assertEquals(1, attackPhase.size(), "exactly one both-turns Attack Phase trigger");
        assertEquals(CRYSTAL_EXARCH_ATTACK_PHASE_EFFECT, attackPhase.get(0).effectText());
        assertTrue(abilities.stream().noneMatch(a -> "beginning of attack phase".equals(a.trigger())),
                "the your-turns-only trigger must not also match this wording");
        assertNotNull(ActionResolver.parse(attackPhase.get(0).effectText(), null),
                "the choose-and-boost effect resolves");
    }

    @Test
    void crystalExarchAttackPhaseAbilityIsNotLeftAsAnUnhandledFieldAbility() {
        assertTrue(CardData.parseFieldAbilities(CRYSTAL_EXARCH_TEXT, "Forward").stream()
                        .noneMatch(f -> f.effectText().contains("At the beginning of the Attack Phase")),
                "the auto-ability pass claims the segment, so it must not fall through to field abilities");
    }

    @Test
    void aGrantedEachPlayersTurnTriggerIsNotTheGrantingCardsOwnAbility() {
        // Lann 16-102R only grants this ability when its enter-the-field cost is paid, so the
        // quoted wording must not register as an unconditional trigger on Lann itself.
        String lannText = "When Lann enters the field, choose 1 Monster in your Break Zone. You may remove "
                + "it from the game. If you do so, Lann gains +2000 power and \"At the beginning of the "
                + "Attack Phase during each player's turn, choose 1 Forward opponent controls. Dull it.\" "
                + "(This effect does not end at the end of the turn.)";
        assertTrue(CardData.parseAutoAbilities(lannText).stream()
                        .noneMatch(a -> "beginning of attack phase each turn".equals(a.trigger())),
                "a quoted grant is not the card's own trigger");
    }

    @Test
    void crystalExarchBoostsTheChosenForwardBy2000() {
        MainWindow mw = new MainWindow();
        CardData exarch = makeCrystalExarch();
        mw.placeCardInForwardZone(exarch);                                  // P1 idx 0
        mw.placeP2CardInForwardZone(makeForward("Ally", "Earth", 3, 7000)); // P2 idx 0

        // Either side's Forward is a legal choice — here the opponent's is picked.
        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(CRYSTAL_EXARCH_ATTACK_PHASE_EFFECT, exarch).accept(ctx);

        assertEquals(9000, mw.effectiveP2ForwardPower(0), "the chosen Forward gains +2000");
        assertEquals(8000, mw.effectiveP1ForwardPower(0), "The Crystal Exarch itself is unchanged");
    }

    // =========================================================================================
    // Schultz 27-100R: "[[ex]]EX BURST[[/]] When Schultz enters the field, look at the top 3
    // cards of your deck. Return these to the top and/or bottom of your deck in any order.
    // Then, reveal the top card of your deck. If it is a Water card, add it to your hand."
    //
    // Two effects chained by "Then," — the look-at-deck clause used to be all that ran, and
    // before that the greedy "Return [name] to your hand" matcher claimed the whole text.
    // =========================================================================================

    private static final String SCHULTZ_TEXT =
            "[[ex]]EX BURST[[/]] When Schultz enters the field, look at the top 3 cards of your deck. "
            + "Return these to the top and/or bottom of your deck in any order. Then, reveal the top "
            + "card of your deck. If it is a Water card, add it to your hand.";

    @Test
    void schultzEntersTheFieldTriggerCarriesBothClauses() {
        List<AutoAbility> abilities = CardData.parseAutoAbilities(SCHULTZ_TEXT);
        assertEquals(1, abilities.size(), "one enter-the-field trigger");
        AutoAbility etf = abilities.get(0);
        assertEquals("enters the field", etf.trigger());
        assertEquals("Schultz", etf.triggerCard());
        assertTrue(etf.effectText().contains("Then, reveal the top card"),
                "the chained reveal stays in the effect text");
        assertEquals("LookTopDeckTopOrBottom + RevealTopDeck",
                ActionResolver.matchedPatternName(etf.effectText(), null));
    }

    @Test
    void schultzLooksAtTopThreeThenRevealsForAWaterCard() {
        AutoAbility etf = CardData.parseAutoAbilities(SCHULTZ_TEXT).get(0);
        Consumer<GameContext> fn = ActionResolver.parse(etf.effectText(), null);
        assertNotNull(fn);

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);

        verify(ctx).lookAtTopDeck(new LookConfig(3, LookConfig.LookAction.TOP_OR_BOTTOM_ORDERED, "Water"));

        ArgumentCaptor<List<RevealClause>> clauses = ArgumentCaptor.forClass(List.class);
        verify(ctx).revealTopDeckCard(clauses.capture(), eq(false));
        assertEquals(1, clauses.getValue().size());
        RevealClause clause = clauses.getValue().get(0);
        assertEquals("addToHand", clause.cardOp());
        assertTrue(clause.condition().test(makeForward("Leviathan", "Water", 3, 7000)),
                "a Water card satisfies the reveal condition");
        assertFalse(clause.condition().test(makeForward("Ifrit", "Fire", 3, 7000)),
                "a non-Water card does not");
    }

    // =========================================================================================
    // parseRevealCondition's Category arm — "If it is a Category X Forward, …"
    //
    // The filter is exact on either Category slot, through CardFilters.meetsCategoryFilter. Most
    // of the categories are Roman numerals, so they nest: a substring test answers "Category VII"
    // for every Category VIII card, and "Category X" for everything from IX to XVI, plus FFEX.
    // The set-name categories nest too — FFT inside FFTA, FFTA2 and FFTS.
    //
    // 61 printings name Category VII in a condition this reads, 28 name X and 30 name XV, so the
    // reading is worth pinning from both directions: the category asked for matches, and the ones
    // that merely contain it do not.
    // =========================================================================================

    @Test
    void aCategoryConditionTakesThatCategoryAndNoOther() {
        Predicate<CardData> vii = ActionResolver.parseRevealCondition("a Category VII card");
        assertNotNull(vii);
        assertTrue(vii.test(makeCategoryForward("Cloud", "Wind", "VII")));
        assertFalse(vii.test(makeCategoryForward("Squall", "Ice", "VIII")),
                "VIII merely contains VII");
    }

    @Test
    void theRomanNumeralsThatNestDoNotMatchEachOther() {
        Predicate<CardData> x = ActionResolver.parseRevealCondition("a Category X card");
        assertTrue(x.test(makeCategoryForward("Tidus", "Water", "X")));
        for (String other : List.of("IX", "XI", "XII", "XIII", "XIV", "XV", "XVI", "FFEX"))
            assertFalse(x.test(makeCategoryForward("Someone", "Fire", other)),
                    "Category " + other + " is not Category X");
    }

    @Test
    void theSetNameCategoriesDoNotNestEither() {
        Predicate<CardData> fft = ActionResolver.parseRevealCondition("a Category FFT card");
        assertTrue(fft.test(makeCategoryForward("Ramza", "Earth", "FFT")));
        for (String other : List.of("FFTA", "FFTA2", "FFTS"))
            assertFalse(fft.test(makeCategoryForward("Someone", "Fire", other)),
                    "Category " + other + " is not Category FFT");
    }

    @Test
    void aTypeQualifiedCategoryStillChecksBothHalves() {
        Predicate<CardData> viFwd = ActionResolver.parseRevealCondition("a Category VI Forward");
        assertTrue(viFwd.test(makeCategoryForward("Terra", "Fire", "VI")));
        assertFalse(viFwd.test(makeCategoryBackup("Strago", "Fire", "VI")), "right Category, wrong type");
        assertFalse(viFwd.test(makeCategoryForward("Zidane", "Wind", "IX")), "right type, wrong Category");
    }

    @Test
    void aNegatedCategoryIsTheExactTestInverted() {
        Predicate<CardData> notVii = ActionResolver.parseRevealCondition("not a Category VII card");
        assertFalse(notVii.test(makeCategoryForward("Cloud", "Wind", "VII")));
        assertTrue(notVii.test(makeCategoryForward("Squall", "Ice", "VIII")),
                "a VIII card is not a VII card, so the negation holds");
    }

    @Test
    void paineKeepsOnlyACategoryXForward() {
        // Through the reveal clause rather than the helper, so the gate a card actually resolves
        // against is the one being tested. Paine names the worst-nesting numeral of the lot.
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top card of your deck. If it is a Category X Forward, add it to your hand.",
                null).accept(ctx);

        ArgumentCaptor<List<RevealClause>> clauses = ArgumentCaptor.forClass(List.class);
        verify(ctx).revealTopDeckCard(clauses.capture(), anyBoolean());
        Predicate<CardData> cond = clauses.getValue().get(0).condition();
        assertTrue(cond.test(makeCategoryForward("Tidus", "Water", "X")));
        assertFalse(cond.test(makeCategoryForward("Vaan", "Wind", "XII")));
    }

    @Test
    void schultzOrdersTheLookBeforeTheReveal() {
        AutoAbility etf = CardData.parseAutoAbilities(SCHULTZ_TEXT).get(0);
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(etf.effectText(), null).accept(ctx);

        // The ordering dialog is modal, so the reveal must be queued behind it, not before it.
        InOrder order = inOrder(ctx);
        order.verify(ctx).lookAtTopDeck(any(LookConfig.class));
        order.verify(ctx).revealTopDeckCard(anyList(), anyBoolean());
    }

    @Test
    void returnNamedToHandDoesNotSwallowAWholeSentence() {
        // "Return [name] to your hand" must not stretch from an unrelated "Return" all the way to
        // a later "… to your hand" — that is what hijacked Schultz's ability.
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(
                "look at the top 3 cards of your deck. Return these to the top and/or bottom of your "
                + "deck in any order. Then, reveal the top card of your deck. If it is a Water card, "
                + "add it to your hand.", null);
        assertNotNull(fn);
        fn.accept(ctx);
        verify(ctx, never()).returnNamedCardToYourHand(anyString());
    }

    @Test
    void returnNamedToHandStillMatchesRealCardNames() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse("Return Good King Moggle Mog XII to your hand.", null).accept(ctx);
        verify(ctx).returnNamedCardToYourHand("Good King Moggle Mog XII");
    }

    // =========================================================================================
    // The add-to-hand look: "reveal" against "look at", and the riders it will and will not take.
    //
    // "Reveal" shows the cards to both players and "look at" keeps them private, with the same
    // card movement either way. The rider these guard is 23-129H Lunafreya's EX Burst offer,
    // tested in LimitBehaviorTest; these are the readings either side of hers.
    // =========================================================================================

    @Test
    void theElementalCycleRevealsRatherThanLooks() {
        // Kojin 14-012C and its set-14 siblings (Devout, Vanu Vanu, Paladin, Gnath, Ananta) all
        // reveal, so the opponent is entitled to see what was turned over.
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 2 cards of your deck. Add 1 Fire card among them to your hand and "
                + "put the rest into the Break Zone.", null).accept(ctx);
        verify(ctx).lookAtTopDeck(
                new LookConfig(2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, "Fire", null, true));
    }

    @Test
    void aLookAtStaysPrivateToItsController() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "Look at the top 2 cards of your deck. Add 1 Water card among them to your hand and "
                + "put the rest into the Break Zone.", null).accept(ctx);
        verify(ctx).lookAtTopDeck(
                new LookConfig(2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, "Water", null, false));
    }

    @Test
    void aPlainAddToHandLookGainsNoExBurstRider() {
        // Baderon 5-132R — same clause, nothing after it.
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(
                "look at the top 3 cards of your deck. Add 1 card among them to your hand and return "
                + "the other cards to the bottom of your deck in any order.", null);
        assertNotNull(fn);
        fn.accept(ctx);
        verify(ctx).lookAtTopDeck(new LookConfig(3, LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM));
        verify(ctx, never()).triggerExBurstOfCardAddedToHand();
    }

    @Test
    void anUnrecognisedRiderOnTheAddToHandLookLeavesTheAbilityUnparsed() {
        // Golem 23-064R's rider ("deal the chosen Forward damage equal to the power of the added
        // Forward") is not supported; running just the look half would quietly drop it.
        assertNull(ActionResolver.parse(
                "reveal the top 3 cards of your deck. Add 1 card among them to your hand and return "
                + "the other cards to the bottom of your deck in any order. If you added a Forward to "
                + "your hand, deal the chosen Forward damage equal to the power of the added Forward.",
                null));
    }

    // =========================================================================================
    // "Add 1 [Category X] card among them to your hand" — the category branch of the
    // add-to-hand/rest-to-break look.
    //
    // The pattern only understood an element filter, so four cards went unparsed (29-061L Vincent,
    // 25-112H Sarah, and the branch inside 28-031L Snow and 24-061L Basch). Worse, the element
    // filter it did parse was never applied: LookConfig carried it and the dialog ignored it, so
    // every one of those cards let you take any revealed card. Both halves are fixed here — the
    // filter now reaches the dialog, the AI, and the no-eligible-card case.
    // =========================================================================================

    private static final String VINCENT_REVEAL =
            "reveal the top 2 cards of your deck. Add 1 Category VII card among them to your hand "
            + "and put the rest of the cards into the Break Zone.";

    @Test
    void vincentFiltersTheAddToHandByCategory() {
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(VINCENT_REVEAL, null);
        assertNotNull(fn);
        fn.accept(ctx);
        verify(ctx).lookAtTopDeck(
                new LookConfig(2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, null, "VII", true));
    }

    @Test
    void vincentParsesAsOneEntersFieldAbility() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(
                "When Vincent enters the field, " + VINCENT_REVEAL);
        assertEquals(1, autos.size());
        assertEquals("enters the field", autos.get(0).trigger());
        assertNotNull(ActionResolver.parse(autos.get(0).effectText(), null));
    }

    // 25-112H Sarah names a category that is a word rather than a numeral, so the capture must not
    // stop at the first token boundary it finds.
    @Test
    void aWordCategoryIsCapturedWhole() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 4 cards of your deck. Add 1 Category MOBIUS card among them to "
                + "your hand and put the rest of the cards into the Break Zone.", null).accept(ctx);
        verify(ctx).lookAtTopDeck(
                new LookConfig(4, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, null, "MOBIUS", true));
    }

    // The element branch and the unfiltered form share this pattern, so widening it must leave
    // both alone.
    @Test
    void wideningForCategoriesLeavesTheElementAndUnfilteredFormsAlone() {
        GameContext elem = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 2 cards of your deck. Add 1 Earth card among them to your hand and "
                + "put the rest of the cards into the Break Zone.", null).accept(elem);
        verify(elem).lookAtTopDeck(
                new LookConfig(2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, "Earth", null, true));

        GameContext plain = mock(GameContext.class);
        ActionResolver.parse(
                "Look at the top 3 cards of your deck. Add 1 card among them to your hand and put "
                + "the rest of the cards into the Break Zone.", null).accept(plain);
        verify(plain).lookAtTopDeck(
                new LookConfig(3, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, null, null, false));
    }

    // The filter is what the dialog and the AI both consult, so it has to reject as well as accept.
    @Test
    void theHandFilterAcceptsOnlyMatchingCards() {
        LookConfig byCategory = new LookConfig(
                2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, null, "VII", true);
        assertTrue(byCategory.eligibleForHand(makeCategoryForward("Cloud", "Fire", "VII")));
        assertFalse(byCategory.eligibleForHand(makeCategoryForward("Vaan", "Wind", "XII")));

        LookConfig byElement = new LookConfig(
                2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, "Fire", null, true);
        assertTrue(byElement.eligibleForHand(makeCategoryForward("Cloud", "Fire", "VII")));
        assertFalse(byElement.eligibleForHand(makeCategoryForward("Vaan", "Wind", "XII")));

        LookConfig unfiltered = new LookConfig(2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK);
        assertTrue(unfiltered.eligibleForHand(makeCategoryForward("Vaan", "Wind", "XII")),
                "an unfiltered look must keep accepting everything");
    }

    @Test
    void theFilterLabelNamesWhicheverRestrictionApplies() {
        assertEquals("Category VII", new LookConfig(
                2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, null, "VII", true).handFilterLabel());
        assertEquals("Fire", new LookConfig(
                2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, "Fire", null, true).handFilterLabel());
        assertNull(new LookConfig(2, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK).handFilterLabel());
    }

    // =========================================================================================
    // Prishe 14-128H: "When Prishe enters the field, if you paid the extra cost, reveal the top 5
    // cards of your deck. Play up to 1 Wind Character or Earth Character of cost 5 or less among
    // them onto the field and return the other cards to the bottom of your deck in any order."
    //
    // The whole ability sat behind the extra cost like Summoner 27-064C's, so the printed text is
    // unreadable by design and only the paid rewrite is worth asking about. That rewrite is an
    // ordinary member of the reveal-and-play family — the one difference being a second element.
    // REVEAL_PLAY_ELEMENT_TYPE_COST_ONTO_FIELD_REST_BOTTOM allowed exactly one, so the sentence
    // fell through the whole chain and Prishe's payoff did nothing.
    //
    // The filter became a List rather than a Set on purpose: it is joined back into the picker's
    // label, so it has to keep the order the card prints it in.
    // =========================================================================================


    @Test
    void prisheRevealsAndPlaysFromEitherOfTwoElements() {
        CardData prishe = makeExtraCostBackup("Prishe", "Wind", PRISHE_14_128H);
        AutoAbility etf = prishe.autoAbilities().stream()
                .filter(a -> a.trigger().equals("enters the field")).findFirst().orElseThrow();

        assertNull(ActionResolver.parse(etf.effectText(), prishe),
                "the printed text stays conditional, as every extra-cost ability's does");

        String paid = ActionResolver.applyExtraCostPaid(etf.effectText());
        Consumer<GameContext> fn = ActionResolver.parse(paid, prishe);
        assertNotNull(fn, "the branch that resolves is an ordinary reveal-and-play");

        GameContext ctx = mock(GameContext.class);
        fn.accept(ctx);
        // Both elements, in the order printed, and the type they share.
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
                5, 1, List.of("Wind", "Earth"), "Character", 5, "less", false, RevealRest.BOTTOM);
    }

    @Test
    void prisheIsReportedAsImplemented() {
        CardData prishe = makeExtraCostBackup("Prishe", "Wind", PRISHE_14_128H);
        AutoAbility etf = prishe.autoAbilities().stream()
                .filter(a -> a.trigger().equals("enters the field")).findFirst().orElseThrow();
        assertTrue(AutoAbilityParsingTest.isAutoAbilityRecognized(etf, prishe));
    }

    @Test
    void aSingleElementRevealPlayIsUnchangedByTheSecondAlternative() {
        // The widening must not disturb the printings that name one element, or none at all. The
        // optional run needs "<Type> or <Element>" to match, which neither wording contains.
        GameContext one = mock(GameContext.class);
        ActionResolver.parse("Reveal the top 5 cards of your deck. Play up to 1 Wind Forward of "
                + "cost 2 or less among them onto the field and return the other cards to the "
                + "bottom of your deck in any order.", null).accept(one);
        verify(one).revealTopNPlayUpToElementTypeCostOntoField(
                5, 1, List.of("Wind"), "Forward", 2, "less", false, RevealRest.BOTTOM);

        GameContext none = mock(GameContext.class);
        ActionResolver.parse("Reveal the top 5 cards of your deck. Play up to 1 Forward of cost 2 "
                + "or less among them onto the field and return the other cards to the bottom of "
                + "your deck in any order.", null).accept(none);
        verify(none).revealTopNPlayUpToElementTypeCostOntoField(
                5, 1, List.of(), "Forward", 2, "less", false, RevealRest.BOTTOM);
    }

    @Test
    void aTwoElementFilterAcrossDifferentTypesIsDeclinedRatherThanGuessed() {
        // No printing crosses types, and the sentence carries one cost ceiling with no way to say
        // which half it binds to. Declining leaves it visibly unread instead of quietly picking.
        assertNull(ActionResolver.parse("Reveal the top 5 cards of your deck. Play up to 1 Wind "
                + "Forward or Earth Backup of cost 5 or less among them onto the field and return "
                + "the other cards to the bottom of your deck in any order.", null));
    }

    // =========================================================================================
    // Bartz 26-053L: "reveal the top 2 cards of your deck. Play up to 1 Character of cost 3 or
    // less among them onto the field and add the other cards to your hand."
    //
    // Every other card in this family sends the unplayed cards to the bottom of the deck; Bartz
    // adds them to hand, which is strictly better and so cannot share a destination. The tail also
    // made the whole ability vanish: ADD_NAMED_TO_YOUR_HAND read "add the other cards to your
    // hand" as a card literally named "the other cards", claimed the text, and Bartz did nothing.
    // =========================================================================================

    private static final String BARTZ_EFFECT =
            "reveal the top 2 cards of your deck. Play up to 1 Character of cost 3 or less "
            + "among them onto the field and add the other cards to your hand.";

    @Test
    void bartzRevealsPlaysAndKeepsTheRest() {
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(BARTZ_EFFECT, null);
        assertNotNull(fn, "the reveal-and-play must not be swallowed by the trailing 'add … to your hand'");
        fn.accept(ctx);
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(2, 1, List.of(), "Character", 3, "less", false, RevealRest.HAND);
        verify(ctx, never()).returnNamedCardToYourHand(any());
    }

    @Test
    void bartzParsesAsOneEntersFieldAbility() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(
                "When Bartz enters the field, " + BARTZ_EFFECT);
        assertEquals(1, autos.size());
        assertEquals("enters the field", autos.get(0).trigger());
        assertNotNull(ActionResolver.parse(autos.get(0).effectText(), null));
    }

    // The siblings keep sending the remainder to the bottom of the deck — the destination is the
    // only thing that separates them, so it must not leak across.
    @Test
    void theBottomOfDeckSiblingsAreUnaffected() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play 1 Forward of cost 2 or less among them "
                + "onto the field and return the other cards to the bottom of your deck in any order.",
                null).accept(ctx);
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(5, 1, List.of(), "Forward", 2, "less", true, RevealRest.BOTTOM);
    }

    // -----------------------------------------------------------------------------------------
    // Kirin 16-070L: "reveal the top 5 cards of your deck. Play 1 Forward of cost 4 among them
    // onto the field and return the other cards to the bottom of your deck in any order."
    // Warrior of Light 21-121L: the same sentence with "up to 2 Characters of cost 3".
    //
    // The only two printings in this family that name a cost and stop. Every other one says "or
    // less", which is why the clause used to require it and both cards went unread. The fix is
    // that the printed "or less" now decides the comparison rather than being assumed: the parser
    // passes the costVal/costCmp pair the rest of the engine already uses, so a null costCmp is an
    // exact cost and "less" is a ceiling.
    //
    // Reading the absent "or less" as a ceiling would have been the strictly stronger effect —
    // Kirin could have played a cost-1 Forward off a card that says cost 4.
    // -----------------------------------------------------------------------------------------

    @Test
    void kirinPlaysACardOfExactlyTheNamedCost() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play 1 Forward of cost 4 among them "
                + "onto the field and return the other cards to the bottom of your deck in any order.",
                null).accept(ctx);
        // Null costCmp is the exact filter; "less" would be the ceiling.
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(5, 1, List.of(), "Forward", 4, null, true, RevealRest.BOTTOM);
    }

    @Test
    void warriorOfLight21121LTakesUpToTwoAtAnExactCost() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play up to 2 Characters of cost 3 among them "
                + "onto the field and return the other cards to the bottom of your deck in any order.",
                null).accept(ctx);
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(5, 2, List.of(), "Character", 3, null, false, RevealRest.BOTTOM);
    }

    /**
     * The filter itself, against a real board rather than a mock: an exact cost has to refuse a
     * cheaper card that a ceiling would have taken. Run from P2's seat so the AI answers and no
     * dialog is shown.
     */
    @Test
    void anExactCostRefusesTheCheaperCardACeilingWouldTake() {
        MainWindow exact = new MainWindow();
        exact.gameState.getP2MainDeck().add(makeForward("Three", "Earth", 3, 7000));
        exact.gameState.getP2MainDeck().add(makeForward("Two", "Earth", 2, 7000));
        exact.buildGameContext(false).revealTopNPlayUpToElementTypeCostOntoField(
                2, 1, List.of(), "Forward", 4, null, false, RevealRest.BOTTOM);

        assertEquals(0, exact.p2ForwardCards.size(),
                "neither revealed card costs 4, so Kirin's filter plays nothing");

        MainWindow ceiling = new MainWindow();
        ceiling.gameState.getP2MainDeck().add(makeForward("Three", "Earth", 3, 7000));
        ceiling.gameState.getP2MainDeck().add(makeForward("Two", "Earth", 2, 7000));
        ceiling.buildGameContext(false).revealTopNPlayUpToElementTypeCostOntoField(
                2, 1, List.of(), "Forward", 4, "less", false, RevealRest.BOTTOM);

        assertEquals(1, ceiling.p2ForwardCards.size(),
                "the same board under \"or less\" plays the dearest card that fits");
        assertEquals("Three", ceiling.p2ForwardCards.get(0).name());
    }

    @Test
    void anExactCostStillTakesACardThatMatchesIt() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2MainDeck().add(makeForward("Four", "Earth", 4, 7000));
        mw.gameState.getP2MainDeck().add(makeForward("Two", "Earth", 2, 7000));
        mw.buildGameContext(false).revealTopNPlayUpToElementTypeCostOntoField(
                2, 1, List.of(), "Forward", 4, null, false, RevealRest.BOTTOM);

        assertEquals(1, mw.p2ForwardCards.size());
        assertEquals("Four", mw.p2ForwardCards.get(0).name(), "the cost-4 card, and not the cost-2 one");
    }

    // -----------------------------------------------------------------------------------------
    // The printed "up to", and what it is worth.
    //
    // "Play 1 Forward … among them" is an instruction; "Play up to 1 Forward …" is an offer. The
    // patterns used to match the words and throw them away, so both arrived as the same cap and a
    // human could decline a play their card demanded. 13 printings say it the mandatory way and 10
    // say "up to", against one — 10-065L Warrior of Light — that is optional in words instead
    // ("as many as you want"), which is why the flag is read off the "up to" group and not off
    // whether a count was printed.
    //
    // Only the human seat needed telling. cpuRevealPlayOntoField already fills to the cap, so the
    // AI satisfies either reading without knowing which one it is under.
    // -----------------------------------------------------------------------------------------

    @Test
    void aPrintedUpToMakesTheRevealPlayOptional() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play up to 1 Forward of cost 2 or less among "
                + "them onto the field and return the other cards to the bottom of your deck in any order.",
                null).accept(ctx);
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
                5, 1, List.of(), "Forward", 2, "less", false, RevealRest.BOTTOM);
    }

    @Test
    void theSameSentenceWithoutUpToIsMandatory() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play 1 Forward of cost 2 or less among "
                + "them onto the field and return the other cards to the bottom of your deck in any order.",
                null).accept(ctx);
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
                5, 1, List.of(), "Forward", 2, "less", true, RevealRest.BOTTOM);
    }

    /** Luso 14-093H against Ultimecia B-016 — the same distinction on the type-only sibling. */
    @Test
    void theTypeOnlySiblingReadsUpTooTheSameWay() {
        GameContext mandatory = mock(GameContext.class);
        ActionResolver.parse("reveal the top 5 cards of your deck. Play 1 Forward among them onto "
                + "the field and return the other cards to the bottom of your deck in any order.",
                null).accept(mandatory);
        verify(mandatory).revealTopNPlayUpToTypeOntoFieldRestBottom(5, 1, "Forward", null, null, true);

        GameContext optional = mock(GameContext.class);
        ActionResolver.parse("reveal the top 2 cards of your deck. Play up to 1 Forward among them onto "
                + "the field and return the other cards to the bottom of your deck in any order.",
                null).accept(optional);
        verify(optional).revealTopNPlayUpToTypeOntoFieldRestBottom(2, 1, "Forward", null, null, false);
    }

    /**
     * 10-065L Warrior of Light prints no "up to" but says "as many as you want", so it must stay
     * optional. It reaches a different parser, which is what keeps the group-based reading honest.
     */
    @Test
    void asManyAsYouWantIsNotMandatoryDespiteHavingNoUpTo() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play as many Job Standard Unit Forwards as "
                + "you want with a total cost of 5 or less among them onto the field and return "
                + "the other cards to the bottom of your deck in any order.", null).accept(ctx);

        // Its own primitive, which carries no mandatory flag at all — the dialog passes false.
        verify(ctx).revealTopNPlayUpToJobTypeWithTotalCostOntoFieldRestBottom(
                5, Integer.MAX_VALUE, "Standard Unit", "Forward", 5);
    }

    // -----------------------------------------------------------------------------------------
    // The rule the mandatory gate is built on, lifted out of the modal dialog so it can be run.
    //
    // The dialog enables each card's toggle by revealTakeStillOffered and, when the reveal is
    // mandatory, keeps Confirm shut while any untaken card still answers yes. Sharing the one rule
    // is what makes the gate impossible to strand: Confirm can only be shut while something is
    // clickable, because it is the same question in both places.
    // -----------------------------------------------------------------------------------------

    @Test
    void aRevealedCardIsOnOfferWhileTheFilterAndTheCapAllowIt() {
        CardData c = makeForward("Three", "Earth", 3, 7000);

        assertTrue(LookAtDeckDialogs.revealTakeStillOffered(c, 0, 0, 1, -1, x -> true));
        assertFalse(LookAtDeckDialogs.revealTakeStillOffered(c, 0, 0, 1, -1, x -> false),
                "the filter refuses it");
        assertFalse(LookAtDeckDialogs.revealTakeStillOffered(c, 1, 0, 1, -1, x -> true),
                "the cap is already met");
    }

    @Test
    void aBudgetClosesTheOfferBeforeTheCapDoes() {
        CardData three = makeForward("Three", "Earth", 3, 7000);

        assertTrue(LookAtDeckDialogs.revealTakeStillOffered(three, 1, 1, 9, 4, x -> true),
                "1 spent of 4 leaves room for a cost-3 card");
        assertFalse(LookAtDeckDialogs.revealTakeStillOffered(three, 1, 2, 9, 4, x -> true),
                "2 spent of 4 does not, though the count cap is nowhere near");
    }

    // -----------------------------------------------------------------------------------------
    // The take siblings — "Remove 1 [Category X] card among them from the game" (18-109C Snow,
    // 20-004C Warrior of Light, 22-052H Helena Leonis) and Setzer 29-103H's Warp removal.
    //
    // Instructions like their play siblings, and mandatory for the same reason. Neither pattern
    // carries an "up to" arm at all, so the dialog is told so outright rather than reading a group
    // that could never be filled — and an optional printing, if one ever appears, goes unparsed
    // instead of arriving here mislabelled as mandatory.
    // -----------------------------------------------------------------------------------------

    /**
     * The guard behind hardcoding the flag: these two dialogs are told "mandatory" outright, which
     * is only safe while the patterns that reach them cannot match an optional wording. Asserted on
     * the patterns rather than on {@code parse()}, because an "up to" sentence does not go unread —
     * the coarser RemoveNamedFromGame claims it on a fragment, dropping the reveal. That is a
     * pre-existing hazard for a card that does not exist; what matters here is only that such a
     * sentence never arrives at these dialogs labelled mandatory.
     */
    @Test
    void theRemoveFromGameRevealPatternAdmitsNoOptionalWording() {
        // Snow 18-109C as printed — the trailing "You can cast it …" is part of what this pattern
        // matches, not a restriction stripped ahead of it.
        String printed = "reveal the top 2 cards of your deck. Remove 1 Category XIII card among "
                + "them from the game and return the other cards to the bottom of your deck in any order. "
                + "You can cast it at any time you could normally cast it this turn.";
        assertTrue(ActionResolverPatterns.REVEAL_TOP_N_RFG_ONE_CASTABLE_REST_BOTTOM
                .matcher(printed).matches(), "the printed wording matches");
        assertFalse(ActionResolverPatterns.REVEAL_TOP_N_RFG_ONE_CASTABLE_REST_BOTTOM
                .matcher(printed.replace("Remove 1 Category", "Remove up to 1 Category")).matches(),
                "an 'up to' wording must not reach a dialog hardcoded to demand the take");
    }

    @Test
    void theWarpRemovalRevealPatternAdmitsNoOptionalWording() {
        String printed = "reveal the top 7 cards of your deck. Remove 1 card with Warp among them "
                + "from the game and place 1 Warp Counter on it. Then shuffle the other cards and "
                + "return them to the bottom of your deck.";
        assertTrue(ActionResolverPatterns.REVEAL_TOP_N_REMOVE_WARP_CARD_PLACE_COUNTERS_REST_SHUFFLED_BOTTOM
                .matcher(printed).matches(), "Setzer 29-103H as printed");
        assertFalse(ActionResolverPatterns.REVEAL_TOP_N_REMOVE_WARP_CARD_PLACE_COUNTERS_REST_SHUFFLED_BOTTOM
                .matcher(printed.replace("Remove 1 card", "Remove up to 1 card")).matches(),
                "same guard for Setzer's sibling");
    }

    /** The AI seat takes the removal either way; the gate only ever concerned the human one. */
    @Test
    void theAiStillRemovesTheWarpCardItIsOffered() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2MainDeck().add(makeForwardWithWarp("Warped", "Earth", 3, 7000, 2));
        mw.buildGameContext(false).revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(1, 1);

        assertEquals(0, mw.gameState.getP2MainDeck().size(),
                "the only revealed card was removed rather than put back");
    }

    /** The AI fills to the cap either way, so the flag changes nothing for that seat. */
    @Test
    void theAiPlaysToTheCapUnderEitherReading() {
        MainWindow mandatory = new MainWindow();
        mandatory.gameState.getP2MainDeck().add(makeForward("A", "Earth", 2, 7000));
        mandatory.buildGameContext(false).revealTopNPlayUpToElementTypeCostOntoField(
                1, 1, List.of(), "Forward", 2, "less", true, RevealRest.BOTTOM);

        MainWindow optional = new MainWindow();
        optional.gameState.getP2MainDeck().add(makeForward("A", "Earth", 2, 7000));
        optional.buildGameContext(false).revealTopNPlayUpToElementTypeCostOntoField(
                1, 1, List.of(), "Forward", 2, "less", false, RevealRest.BOTTOM);

        assertEquals(1, mandatory.p2ForwardCards.size());
        assertEquals(1, optional.p2ForwardCards.size(), "the AI was already taking it either way");
    }

    // "Then, shuffle the other cards revealed and return them to the bottom" — the third tail in
    // this family. Still a bottom-of-deck one, which is what this test was written to pin, but no
    // longer the same constant: BOTTOM is the destination whose dialog lets the player arrange the
    // leftovers, and a shuffled pile has no order to arrange. The two shared BOTTOM until Vaan
    // 10-133S became the first card to reach this branch and made the difference observable.
    @Test
    void theShuffleThenBottomTailIsStillBottom() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Play 1 Forward of cost 3 or less among them "
                + "onto the field. Then, shuffle the other cards revealed and return them to the "
                + "bottom of your deck in any order.", null).accept(ctx);
        verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
                5, 1, List.of(), "Forward", 3, "less", true, RevealRest.SHUFFLED_BOTTOM);
    }

    // A genuine "Add <card name> to your hand" must still be read as one.
    @Test
    void anActualNamedAddToHandStillResolvesAsOne() {
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse("Add Cloud to your hand.", null);
        assertNotNull(fn);
        fn.accept(ctx);
        verify(ctx).returnNamedCardToYourHand("Cloud");
    }

    // =========================================================================================
    // Sarah (FFL) 12-099R / 7-114H: searches that found nothing.
    //
    // Both failed in the regex, silently: a lazy group backtracked past its intended stopping
    // point and swallowed the rest of the sentence, so the search ran with a filter no card could
    // satisfy. The ability parsed, logged, and shuffled — it just never matched anything, which is
    // why the characterization test was blind to it.
    // =========================================================================================

    /** Captures the (job, category) a search text asks for. */
    private static String[] searchJobAndCategory(String text) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.promptYouMay(anyString())).thenReturn(true);
        Consumer<GameContext> fn = ActionResolver.parse(text, null);
        assertNotNull(fn, "text must parse: " + text);
        fn.accept(ctx);
        ArgumentCaptor<String> job = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> cat = ArgumentCaptor.forClass(String.class);
        verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
                anyInt(), any(), any(), job.capture(), cat.capture(), any(), any(), any(),
                any(), anyInt(), anyBoolean(), any());
        return new String[] { job.getValue(), cat.getValue() };
    }

    // 12-099R. The category group used to run on to the end of the phrase, so the search looked
    // for a category literally named "FFL Forwards or Job Warrior of Light".
    @Test
    void sarahSearchesForEitherTheCategoryOrTheJob() {
        String[] f = searchJobAndCategory(
                "you may search for up to 2 Category FFL Forwards or Job Warrior of Light Forwards "
                + "and add them to your hand.");
        assertEquals("FFL", f[1]);
        assertEquals("Warrior of Light", f[0]);
    }

    // The reprint says "and/or" for the same effect.
    @Test
    void theReprintsAndOrWordingReadsTheSameWay() {
        String[] f = searchJobAndCategory(
                "you may search for up to 2 Category FFL Forwards and/or Job Warrior of Light "
                + "Forwards and add them to your hand.");
        assertEquals("FFL", f[1]);
        assertEquals("Warrior of Light", f[0]);
    }

    // 7-114H, and 5-123H Aria. "Light" is an element as well as the tail of the job name, and the
    // job group stopped at it — searching for a job called "Warrior of".
    @Test
    void aJobNameEndingInAnElementWordIsNotTruncated() {
        assertEquals("Warrior of Light", searchJobAndCategory(
                "you may search for 1 Job Warrior of Light Forward and add it to your hand.")[0]);
        assertEquals("Warrior of Light", searchJobAndCategory(
                "you may search for 1 Job Warrior of Light Forward of cost 4 or less "
                + "other than Light and Dark and play it onto the field.")[0]);
    }

    @Test
    void anOrdinaryJobFilterIsUnaffected() {
        String[] f = searchJobAndCategory(
                "you may search for 1 Job Knight Forward of cost 3 or less and add it to your hand.");
        assertEquals("Knight", f[0]);
        assertNull(f[1]);
    }

    // The engine half: stated together, the job and the category are alternatives. Run on P2's
    // side, where the search picks without a dialog.
    @Test
    void categoryAndJobStatedTogetherMatchEitherNotBoth() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2MainDeck().addAll(List.of(
                makeJobCategoryForward("Warrior",  "Warrior of Light", null),
                makeJobCategoryForward("Native",   null,               "FFL"),
                makeJobCategoryForward("Stranger", "Knight",           "XIV")));

        mw.searchDeckForCard(false, true, false, false, false, -1, null,
                null, "Warrior of Light", "FFL", null, null, null, "hand", 2, false, null);

        List<String> hand = mw.gameState.getP2Hand().stream().map(CardData::name).sorted().toList();
        assertEquals(List.of("Native", "Warrior"), hand,
                "either the job or the category qualifies; the card with neither does not");
    }

    // Alone, a category is still a plain requirement rather than a free pass.
    @Test
    void aCategoryOnItsOwnStillExcludesNonMatchingCards() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2MainDeck().addAll(List.of(
                makeJobCategoryForward("Native",   null, "FFL"),
                makeJobCategoryForward("Stranger", null, "XIV")));

        mw.searchDeckForCard(false, true, false, false, false, -1, null,
                null, null, "FFL", null, null, null, "hand", 2, false, null);

        assertEquals(List.of("Native"),
                mw.gameState.getP2Hand().stream().map(CardData::name).toList());
    }

    // =========================================================================================
    // 2-093H Raubahn: "choose 1 Forward you control and 1 Forward opponent controls. The first
    // one deals the second damage equal to its power."
    //
    // The same effect as 23-069C Narasimha and 16-078C Demonolith ("the former deals damage equal
    // to its power to the latter"), written two ways: Raubahn names the recipient first, in the
    // ditransitive, and calls the two groups "the first one"/"the second" instead of
    // former/latter. The parser gated on the literal words "the former" and "the latter" before
    // any pattern ran, so Raubahn chose both targets and then did nothing at all.
    // =========================================================================================

    private static final String RAUBAHN_EFFECT =
            "choose 1 Forward you control and 1 Forward opponent controls. "
            + "The first one deals the second damage equal to its power.";

    private static final String NARASIMHA_EFFECT =
            "choose 1 Forward you control and 1 Forward opponent controls. "
            + "The former deals damage equal to its power to the latter.";

    @Test
    void raubahnResolvesAsTheSameEffectAsItsFormerLatterSiblings() {
        assertNotNull(ActionResolver.parse(RAUBAHN_EFFECT, null));
        assertEquals(ActionResolver.fullDescription(NARASIMHA_EFFECT, null),
                ActionResolver.fullDescription(RAUBAHN_EFFECT, null),
                "two wordings of one effect must resolve the same way");
        assertEquals("ChooseFormerLatter", ActionResolver.fullDescription(RAUBAHN_EFFECT, null));
    }

    // "its" is the first Forward's power, and only the second one takes the damage.
    @Test
    void raubahnDealsTheChosenAllysPowerToTheChosenEnemy() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget mine   = new ForwardTarget(true,  0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(List.of(mine), List.of(theirs));
        when(ctx.effectiveTargetPower(mine)).thenReturn(8000);

        ActionResolver.parse(RAUBAHN_EFFECT, null).accept(ctx);

        verify(ctx).damageTarget(theirs, 8000);
        verify(ctx, never()).damageTarget(eq(mine), anyInt());
    }

    // The mutual sibling: 19-062R Nacht, 4-093R Hecatoncheir, 13-118C Sarah (MOBIUS), 14-074C and
    // 12-070C Monk. Both Forwards deal damage, and both amounts are the powers as they stood
    // before either was applied — if the first damage broke a Forward or reduced its power, the
    // return damage would otherwise shrink or vanish.
    private static final String MUTUAL_EFFECT =
            "choose 1 Forward you control and 1 Forward opponent controls. "
            + "Each Forward deals damage equal to its power to the other.";

    @Test
    void mutualPowerDamageHitsBothForwardsWithPreDamagePowers() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget mine   = new ForwardTarget(true,  0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(List.of(mine), List.of(theirs));
        when(ctx.effectiveTargetPower(mine)).thenReturn(8000);
        when(ctx.effectiveTargetPower(theirs)).thenReturn(5000);

        Consumer<GameContext> fn = ActionResolver.parse(MUTUAL_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).damageTarget(theirs, 8000);
        verify(ctx).damageTarget(mine, 5000);
    }

    // 14-074C / 12-070C Monk restrict their own side to "1 Job Monk Forward or Card Name Monk
    // Forward you control". The mutual damage must still land on both.
    @Test
    void mutualPowerDamageSurvivesAJobFilterOnTheChoosersSide() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget mine   = new ForwardTarget(true,  0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(List.of(mine), List.of(theirs));
        when(ctx.effectiveTargetPower(mine)).thenReturn(8000);
        when(ctx.effectiveTargetPower(theirs)).thenReturn(5000);

        Consumer<GameContext> fn = ActionResolver.parse(
                "choose 1 Job Monk Forward or Card Name Monk Forward you control and "
                + "1 Forward opponent controls. "
                + "Each Forward deals damage equal to its power to the other.", null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).damageTarget(theirs, 8000);
        verify(ctx).damageTarget(mine, 5000);
    }

    // The mutual and one-way forms must not be confused: only one Forward takes damage in
    // Raubahn's, and only the opponent's.
    @Test
    void theOneWayFormDoesNotDamageTheChoosersOwnForward() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget mine   = new ForwardTarget(true,  0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(List.of(mine), List.of(theirs));
        when(ctx.effectiveTargetPower(mine)).thenReturn(8000);
        when(ctx.effectiveTargetPower(theirs)).thenReturn(5000);

        ActionResolver.parse(RAUBAHN_EFFECT, null).accept(ctx);

        verify(ctx).damageTarget(theirs, 8000);
        verify(ctx, never()).damageTarget(eq(mine), anyInt());
    }

    @Test
    void raubahnParsesAsOneEntersFieldAbility() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(
                "[[ex]]EX BURST [[/]]When Raubahn enters the field, " + RAUBAHN_EFFECT);
        assertEquals(1, autos.size());
        assertEquals("enters the field", autos.get(0).trigger());
        assertNotNull(ActionResolver.parse(autos.get(0).effectText(), null));
    }

    // Widening the pronoun gate must not let through a first/second text whose effects nothing
    // understands — that would turn "chose nothing useful" into a silent no-op that claims to work.
    @Test
    void anUnknownFirstSecondEffectIsStillRejected() {
        assertNull(ActionResolverChoose.tryParseChooseFormerLatter(
                "choose 1 Forward you control and 1 Forward opponent controls. "
                + "The first one waltzes with the second.", null));
    }

    // =========================================================================================
    // "Deal it and <Self> N damage" — the source is only damaged if a target was chosen.
    //
    // 4-096H Raubahn, 5-016C Fighter and 5-092C Master Monk all deal their damage to the chosen
    // Forward AND to themselves. The self-damage was applied unconditionally, outside the loop
    // over the chosen targets, so an empty selection — the opponent controls no Forward, none is
    // eligible, or an "up to" text let the player take zero — still burned the source. Raubahn
    // entering against an empty board dealt himself 9000.
    //
    // "it"/"them" and the named source are one effect: with no "it" there is nothing to deal.
    // =========================================================================================

    /** The text of 4-096H Raubahn's enters-the-field ability, as parseAutoAbilities yields it. */
    private static final String RAUBAHN_4_096H_EFFECT =
            "choose 1 Forward opponent controls. Deal it and Raubahn 9000 damage.";

    private static GameContext ctxSelecting(List<ForwardTarget> selection) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(selection);
        return ctx;
    }

    @Test
    void raubahnDoesNotDamageHimselfWhenNoForwardIsChosen() {
        GameContext ctx = ctxSelecting(List.of());

        Consumer<GameContext> fn = ActionResolver.parse(RAUBAHN_4_096H_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx, never()).damageFieldForwardByName(eq("Raubahn"), anyInt());
        verify(ctx, never()).damageTarget(any(), anyInt());
    }

    // The guard must not cost the normal case: with a Forward chosen, both still take the 9000.
    @Test
    void raubahnStillDamagesHimselfAlongsideAChosenForward() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxSelecting(List.of(theirs));

        ActionResolver.parse(RAUBAHN_4_096H_EFFECT, null).accept(ctx);

        verify(ctx).damageTarget(theirs, 9000);
        verify(ctx).damageFieldForwardByName("Raubahn", 9000);
    }

    // 5-092C Master Monk is "up to 2", so taking zero is a legal choice and must spare him too.
    @Test
    void masterMonkIsSparedWhenThePlayerChoosesNoForwards() {
        GameContext ctx = ctxSelecting(List.of());

        Consumer<GameContext> fn = ActionResolver.parse(
                "Choose up to 2 Forwards. Deal them and Master Monk 4000 damage.", null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx, never()).damageFieldForwardByName(eq("Master Monk"), anyInt());
    }

    // =========================================================================================
    // Chocobo wiring: reveal-and-add-all, and the self-dull price in front of "When you do so".
    //
    // Two separate gaps, both on Chocobo cards.
    //
    // 1. "Add all Card Name Chocobo among them" (9-051R Fat Chocobo). The reveal pattern only
    //    accepted a literal "Add 1", so the text fell past it to the standalone return-to-hand
    //    rule, which read "all Card Name Chocobo among them" as a card name and searched the
    //    field for it. 28-093H Lightning is the same shape with its two terms joined by "and".
    //
    // 2. "dull 1 active Wind Forward you control" (29-050C Chocobo) did not parse on its own, so
    //    the "When you do so" splitter could not resolve its primary half and gave up. The whole
    //    text then fell to the choose chain, which matched the payoff alone — Chocobo took the
    //    Haste without ever dulling anything, and eight siblings skipped their price the same way.
    // =========================================================================================

    private static final String FAT_CHOCOBO_9_051R =
            "reveal the top 5 cards of your deck. Add all Card Name Chocobo among them to your hand "
            + "and return the other cards to the bottom of your deck in any order.";

    private static final String CHOCOBO_29_050C_ETB =
            "dull 1 active Wind Forward you control. "
            + "When you do so, Chocobo gains Haste until the end of the turn.";

    @Test
    void fatChocoboAddsEveryChocoboAmongTheRevealedFive() {
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(FAT_CHOCOBO_9_051R, null);
        assertNotNull(fn);
        fn.accept(ctx);

        // The mandatory primitive, not the "add up to" prompt: the player gets no say in how
        // many of the revealed Chocobos they take.
        verify(ctx).revealTopAddAllMatchingRestBottom(5, null, null, "Chocobo", null);
        verify(ctx, never()).revealTopAddUpToMatchingRestBottom(
                anyInt(), anyInt(), any(), any(), any(), any());
    }

    // The wrong parser used to claim this text and hunt the field for a card called
    // "all Card Name Chocobo among them".
    @Test
    void fatChocoboDoesNotLookForACardNamedAfterTheWholePhrase() {
        assertEquals("RevealTopNJobOrNameToHand",
                ActionResolver.matchedPatternName(FAT_CHOCOBO_9_051R, null));
    }

    // 28-093H Lightning joins its two Card Name terms with "and"; both are still alternatives.
    @Test
    void lightningAddsEitherNamedCardAmongTheRevealedFive() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 5 cards of your deck. Add all the Card Name Odin and Card Name "
                + "Lightning among them to your hand and return the other cards to the bottom of "
                + "your deck in any order.", null).accept(ctx);

        verify(ctx).revealTopAddAllMatchingRestBottom(5, null, null, "Odin|Lightning", null);
    }

    // Widening "Add 1" to "Add 1|all" must not turn the singular form into a free-for-all.
    @Test
    void theAddOneFormStillAddsExactlyOne() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "reveal the top 3 cards of your deck. Add 1 Job Chocobo or Card Name Chocobo among "
                + "them to your hand and return the other cards to the bottom of your deck in any "
                + "order.", null).accept(ctx);

        verify(ctx).revealTopAddUpToMatchingRestBottom(3, 1, "Chocobo", null, "Chocobo", null,
                -1, null, null, true);
    }

    @Test
    void chocoboDullsAWindForwardThenGainsHaste() {
        CardData chocobo = makeForward("Chocobo", "Wind", 3, 7000);
        ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(mine));

        Consumer<GameContext> fn = ActionResolver.parse(CHOCOBO_29_050C_ETB, chocobo);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).dullTarget(mine);
        verify(ctx).boostSourceForward(eq(chocobo), eq(0),
                eq(java.util.EnumSet.of(CardData.Trait.HASTE)));
    }

    // The dull is the price: with nothing eligible to dull, the Haste must not be granted.
    @Test
    void chocoboGainsNoHasteWhenNothingIsDulled() {
        CardData chocobo = makeForward("Chocobo", "Wind", 3, 7000);
        GameContext ctx = ctxChoosing(List.of());

        ActionResolver.parse(CHOCOBO_29_050C_ETB, chocobo).accept(ctx);

        verify(ctx, never()).dullTarget(any());
        verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
    }

    // Snow 12-033R is one of eight siblings that used to resolve the payoff and skip the price.
    @Test
    void snowPaysItsDullPriceBeforeFreezing() {
        ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(mine));

        ActionResolver.parse(
                "dull 1 active Category XIII Forward you control. "
                + "When you do so, choose 1 Forward. Dull it and Freeze it.", null).accept(ctx);

        verify(ctx).dullTarget(mine);
        verify(ctx).dullAndFreezeTarget(mine);
    }

    @Test
    void snowSkipsItsPayoffWhenThePriceIsUnpayable() {
        GameContext ctx = ctxChoosing(List.of());

        ActionResolver.parse(
                "dull 1 active Category XIII Forward you control. "
                + "When you do so, choose 1 Forward. Dull it and Freeze it.", null).accept(ctx);

        verify(ctx, never()).dullAndFreezeTarget(any());
    }

    // =========================================================================================
    // Three Chocobo-adjacent wirings: a quoted attack lock, a different-names search, and an
    // effect that acts on the card whose departure fired the trigger.
    //
    // 1. 17-078R The Night Dancer grants its lock as a quoted ability — It gains "This Forward
    //    cannot attack." until the end of the turn — where the followups only knew the bare
    //    "it cannot attack this turn". The whole family read as ChooseCharacter / ?: Onion Knight,
    //    Man in Black and Gigas were losing their locks too.
    //
    // 2. "with different names" was never consumed. The identity groups are lazy runs bounded by
    //    a lookahead the phrase does not trip, so Glauca searched for a job literally called
    //    "Captain with different names" and found nothing; the Category arm had no lookahead at
    //    all, so 23-008H Zidane did not parse.
    //
    // 3. 24-022H Gogo's "add it to your hand" names the Forward that was put into the Break Zone,
    //    not a chosen target — nothing is chosen, so there is no selection to refer back to.
    // =========================================================================================

    private static final String NIGHT_DANCER_17_078R =
            "choose 1 Forward opponent controls. "
            + "It gains \"This Forward cannot attack.\" until the end of the turn.";

    @Test
    void theNightDancerLocksAChosenOpponentForwardOutOfAttacking() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));

        Consumer<GameContext> fn = ActionResolver.parse(NIGHT_DANCER_17_078R, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).setP2ForwardCannotAttack(0);
        // "cannot attack", not "cannot attack or block" — blocking is untouched.
        verify(ctx, never()).setP2ForwardCannotBlock(anyInt());
    }

    // The quoted arm must not swallow the wider lock its siblings print.
    @Test
    void theQuotedAttackLockKeepsAttackOnlyAndAttackOrBlockApart() {
        assertEquals("ChooseCharacter / CannotAttack",
                ActionResolver.fullDescription(NIGHT_DANCER_17_078R, null));
        assertEquals("ChooseCharacter / CannotAttackOrBlock",
                ActionResolver.fullDescription(
                        "choose 1 Forward. It gains \"This Forward cannot attack or block.\" "
                        + "until the end of the turn.", null));
    }

    // 20-072C Gigas runs to the end of the opponent's turn; that must not be shortened to one turn
    // by the pattern checked ahead of it.
    @Test
    void theQuotedLockKeepsGigasLongerDuration() {
        assertEquals("ChooseCharacter / CannotAttackOrBlockPersistent",
                ActionResolver.fullDescription(
                        "choose 1 Forward. It gains \"This Forward cannot attack or block.\" "
                        + "until the end of your opponent's turn.", null));
    }

    private static final String DARK_KNIGHT_4_074C =
            "choose 1 Forward you control. It gains +1000 power for each point of damage you have "
            + "received until the end of the turn.";

    // 4-074C Dark Knight prints the trailing-duration order of a followup the resolver only knew
    // in the leading order — 16-064C is the same character printed the other way round, and read
    // fine. The boost scales off the ability user's own damage, not P1's.
    @Test
    void darkKnightScalesTheBoostOffDamageReceivedInTheTrailingWordOrder() {
        ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(mine));
        when(ctx.selfDamageCount()).thenReturn(4);

        Consumer<GameContext> fn = ActionResolver.parse(DARK_KNIGHT_4_074C, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).boostTarget(mine, 4000, EnumSet.noneOf(CardData.Trait.class));
    }

    // Both word orders are one reading, and the leading one keeps the keywords it can carry.
    @Test
    void bothWordOrdersOfTheDamageScaledBoostAreNamedTheSame() {
        assertEquals("ChooseCharacter / PowerBoostUntilForEachSelfDmg",
                ActionResolver.fullDescription(DARK_KNIGHT_4_074C, null));
        assertEquals("ChooseCharacter / PowerBoostUntilForEachSelfDmg",
                ActionResolver.fullDescription(
                        "Choose 1 Forward. Until the end of the turn, it gains +1000 power for "
                        + "each point of damage you have received.", null));
    }

    // 10-075C Warrior pairs the leading order with a keyword, which the trailing arm must not
    // disturb: the traits group belongs to the leading arm alone.
    @Test
    void theLeadingOrderStillGrantsItsKeywordAlongsideTheBoost() {
        ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(mine));
        when(ctx.selfDamageCount()).thenReturn(2);

        ActionResolver.parse("Choose 1 Forward. Until the end of the turn, it gains Brave and it "
                + "gains +1000 power for each point of damage you have received.", null).accept(ctx);

        verify(ctx).boostTarget(mine, 2000, EnumSet.of(CardData.Trait.BRAVE));
    }

    // The plain trailing boost is a different followup and keeps its own reading — it needs
    // "until" directly after the power clause, which is what stops it claiming the scaled form.
    @Test
    void thePlainTrailingBoostIsUnaffected() {
        assertEquals("ChooseCharacter / PowerBoost",
                ActionResolver.fullDescription(
                        "choose 1 Forward. It gains +1000 power until the end of the turn.", null));
    }

    /** The modifier a "During this turn, … is reduced by N" sentence hands the engine. */
    private static CostReductionModifier nextCastReduction(String text) {
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(text, null);
        assertNotNull(fn, "did not parse: " + text);
        fn.accept(ctx);
        ArgumentCaptor<CostReductionModifier> cap =
                ArgumentCaptor.forClass(CostReductionModifier.class);
        verify(ctx).applyNextCastCostReduction(cap.capture());
        return cap.getValue();
    }

    // 24-025L Genesis's third selectable action. "Job SOLDIER" prints no type word, and the
    // pattern required one — so the option read as "?" and the whole action was unavailable.
    @Test
    void genesisReducesTheNextSoldierByThreeWithAFloorOfOne() {
        CostReductionModifier m = nextCastReduction(
                "During this turn, the cost required to cast your next Job SOLDIER is reduced by 3 "
                + "(it cannot become 0).");

        assertEquals(3, m.amount());
        assertTrue(m.floorAtOne());
        assertTrue(m.consumeOnUse(), "\"your next\" is consumed by the first matching cast");
        assertEquals("SOLDIER", m.jobFilter());
        // Job is a Character attribute, so an absent type word means Characters — Summons carry no
        // Job and are excluded rather than swept in by the "card" default.
        assertTrue(m.inclForwards() && m.inclBackups() && m.inclMonsters());
        assertFalse(m.inclSummons());
        assertNull(m.cardNameFilter());
        assertFalse(m.jobOrName());
    }

    // 12-128L Faris shares the gap with a multi-word Job, which is what makes the group's end
    // have to be pinned rather than left to run lazily.
    @Test
    void farisReadsAMultiWordJobWithNoTypeWord() {
        CostReductionModifier m = nextCastReduction(
                "During this turn, the cost required to cast your next Job Warrior of Light is "
                + "reduced by 2 (it cannot become 0).");

        assertEquals(2, m.amount());
        assertEquals("Warrior of Light", m.jobFilter());
    }

    // 26-015H Fang is the quiet one: it parsed, reported SearchDeck, and dropped the reduction
    // sentence entirely. Its own action ability prints a card name instead and always read both.
    @Test
    void fangsSearchNoLongerDropsItsReductionSentence() {
        assertEquals("SearchDeck + CostReductionThisTurn",
                ActionResolver.fullDescription(
                        "search for 1 Job L'Cie and add it to your hand. During this turn, the "
                        + "cost required to cast your next Job L'Cie is reduced by 1.", null));
    }

    // The job-only arm is read last, so the two more specific readings keep theirs.
    @Test
    void theTypedAndOrNamedJobReadingsStillWin() {
        CostReductionModifier typed = nextCastReduction(
                "During this turn, the cost required to cast your next Job Knight Forward is "
                + "reduced by 2 (it cannot become 0).");
        assertEquals("Knight", typed.jobFilter());
        assertTrue(typed.inclForwards());
        assertFalse(typed.inclBackups(), "\"Job Knight Forward\" names a type and keeps it");

        CostReductionModifier orName = nextCastReduction(
                "During this turn, the cost required to cast your next Job Warrior or Card Name "
                + "Warrior is reduced by 3.");
        assertEquals("Warrior", orName.jobFilter());
        assertEquals("Warrior", orName.cardNameFilter());
        assertTrue(orName.jobOrName());
    }

    private static final String NINJA_12_083C =
            "choose 1 Forward you control. Return it to its owner's hand. If you do so, you may "
            + "play 1 Forward that costs 1 CP more than it from your hand onto the field.";
    private static final String STRAGO_12_098H =
            "choose 1 Forward opponent controls. Return it to its owner's hand. Then, you may "
            + "play 1 Character of the same cost as it from your hand onto the field.";

    // 12-083C Ninja. The price of the play is the bounced card's cost, so it has to be read while
    // the card is still at the target's coordinates — after the return the row has compacted and
    // the index points at whatever slid into its place.
    @Test
    void ninjaOffersAPlayOneCostAboveTheForwardItBounced() {
        ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(mine));
        when(ctx.targetCard(mine)).thenReturn(makeForward("Shadow", "Lightning", 3, 7000));

        Consumer<GameContext> fn = ActionResolver.parse(NINJA_12_083C, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).returnP1ForwardToHand(0);
        // Exact cost 4, not a ceiling: "1 CP more than it" names one number.
        verify(ctx).playCharacterFromHand(true, false, false, 4, null, -1,
                null, null, null, null, null, false, null, false, null);
    }

    // 12-098H Strago prints the offset-zero form and admits any Character, not just Forwards.
    @Test
    void stragoOffersAPlayAtTheSameCostAsTheForwardItBounced() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));
        when(ctx.targetCard(theirs)).thenReturn(makeForward("Kefka", "Water", 5, 9000));

        ActionResolver.parse(STRAGO_12_098H, null).accept(ctx);

        verify(ctx).returnP2ForwardToHand(0);
        verify(ctx).playCharacterFromHand(true, true, true, 5, null, -1,
                null, null, null, null, null, false, null, false, null);
    }

    // Nothing chosen means nothing returned, and with nothing returned there is no cost to derive
    // — so no play is offered, and the ability reports that it did nothing.
    @Test
    void theBounceThenPlayOffersNoPlayWhenNothingWasReturned() {
        GameContext ctx = ctxChoosing(List.of());

        ActionResolver.parse(NINJA_12_083C, null).accept(ctx);

        // At least once: the empty choice marks it as well (ActionResolver.selectTargets).
        verify(ctx, atLeastOnce()).markEffectFizzled();
        verify(ctx, never()).playCharacterFromHand(anyBoolean(), anyBoolean(), anyBoolean(),
                anyInt(), any(), anyInt(), any(), any(), any(), any(), any(), anyBoolean(), any(),
                anyBoolean(), any());
    }

    // Both sentences are one clause. Read apart, the second reaches the secondary parser with no
    // cost to ask for — which is how both cards resolved as a bare bounce.
    @Test
    void theBounceThenPlayIsNamedAsOneClause() {
        assertEquals("ChooseCharacter / ReturnToOwnersHandAndPlayRelativeCost",
                ActionResolver.fullDescription(NINJA_12_083C, null));
        assertEquals("ChooseCharacter / ReturnToOwnersHandAndPlayRelativeCost",
                ActionResolver.fullDescription(STRAGO_12_098H, null));
    }

    // Its sibling on the same first sentence keeps its own reading — the branch is anchored end to
    // end, so neither can take the other's second sentence.
    @Test
    void theBounceThenBanCopiesSiblingIsUnaffected() {
        assertEquals("ChooseCharacter / ReturnToOwnersHandAndBanCopies",
                ActionResolver.fullDescription(
                        "choose 1 Forward. Return it to its owner's hand. Until the end of the "
                        + "next turn, your opponent cannot cast any copies of it.", null));
    }

    private static final String KURASAME_22_024L_OPTION =
            "Choose up to the same number of Characters as the Ice Backups you control. "
            + "Dull them and Freeze them.";

    // 22-024L Kurasame's first selectable action. Two things it needs that the rest of the
    // as-many-as family did not: an Element filter on what is counted, and a Dull-and-Freeze
    // followup rather than one of Dull/Activate/Freeze alone.
    @Test
    void kurasameCountsOnlyIceBackupsAndDullAndFreezesTheChosen() {
        ForwardTarget theirs = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));
        when(ctx.countSelfFieldCards(false, true, false, null, null, null, "Ice")).thenReturn(2);

        Consumer<GameContext> fn = ActionResolver.parse(KURASAME_22_024L_OPTION, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).countSelfFieldCards(false, true, false, null, null, null, "Ice");
        verify(ctx).dullAndFreezeTarget(theirs);
        // Not the plain Dull that "Dull them and Freeze them." contains, and not a bare Freeze.
        verify(ctx, never()).dullTarget(any());
        verify(ctx, never()).freezeTarget(any());
    }

    // The printing says "Characters", not "Characters you control" — 24-021H, the same character
    // printed with an explicit side, is what shows the omission is deliberate. Choosing off the
    // opponent's board is the whole point of a Dull-and-Freeze.
    @Test
    void kurasameChoosesFromEitherFieldBecauseNoSideIsPrinted() {
        ForwardTarget theirs = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));
        when(ctx.countSelfFieldCards(false, true, false, null, null, null, "Ice")).thenReturn(2);

        ActionResolver.parse(KURASAME_22_024L_OPTION, null).accept(ctx);

        verify(ctx).selectCharacters(eq(2), eq(true), eq(false), eq(false), any(), any(),
                anyInt(), any(), anyInt(), any(), eq(true), eq(true), eq(true), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean());
    }

    // 24-021H prints the side, and keeps it.
    @Test
    void theOtherKurasameKeepsItsPrintedOpponentSide() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));
        when(ctx.countSelfFieldCards(false, true, false, null, null, null, null)).thenReturn(1);

        ActionResolver.parse("choose up to the same number of Characters opponent controls as "
                + "the Backups you control. Freeze them.", null).accept(ctx);

        verify(ctx).selectCharacters(eq(1), eq(true), eq(true), eq(false), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(),
                any(), any(), any(), anyBoolean(), any(), anyBoolean());
        verify(ctx).freezeTarget(theirs);
    }

    // A count of zero fizzles rather than offering a free choose.
    @Test
    void kurasameFizzlesWithNoIceBackups() {
        GameContext ctx = ctxChoosing(List.of());
        when(ctx.countSelfFieldCards(false, true, false, null, null, null, "Ice")).thenReturn(0);

        ActionResolver.parse(KURASAME_22_024L_OPTION, null).accept(ctx);

        verify(ctx).markEffectFizzled();
        verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
                anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
    }

    private static final String QUISTIS_22_022R =
            "choose up to the same number of Characters as the Category VIII Forwards you control. "
            + "Dull them. If you control 3 or more Category VIII Forwards, also Freeze them.";

    // 22-022R Quistis parsed before this, and dropped its whole third sentence: the primary verb
    // read scanned the entire followup with find(), so the gated Freeze never ran and nothing in
    // the repo could see it was missing.
    @Test
    void quistisFreezesOnTopOfTheDullWhenTheGateHolds() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));
        when(ctx.countSelfFieldCards(true, false, false, null, null, "VIII", null)).thenReturn(3);

        Consumer<GameContext> fn = ActionResolver.parse(QUISTIS_22_022R, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).dullTarget(theirs);
        verify(ctx).freezeTarget(theirs);
    }

    // Below the threshold the Dull still happens and the Freeze does not — the gate governs the
    // second sentence only, not the choosing.
    @Test
    void quistisDullsButDoesNotFreezeBelowTheThreshold() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));
        when(ctx.countSelfFieldCards(true, false, false, null, null, "VIII", null)).thenReturn(2);

        ActionResolver.parse(QUISTIS_22_022R, null).accept(ctx);

        verify(ctx).dullTarget(theirs);
        verify(ctx, never()).freezeTarget(any());
    }

    // And the description says the gated sentence is there, so a future regression that drops it
    // again shows up in the golden file rather than only at the table.
    @Test
    void quistisNamesItsGatedSecondSentence() {
        assertEquals("ChooseAsManyAsFieldCount + IfSelfControlsNElementTypeAction",
                ActionResolver.fullDescription(QUISTIS_22_022R, null));
    }

    // A second sentence this parser cannot read declines the whole ability rather than silently
    // resolving the first half — the failure mode the family is otherwise prone to.
    @Test
    void theAsManyParserDeclinesAnUnreadableSecondSentence() {
        assertNull(ActionResolver.parse(
                "choose up to the same number of Characters as the Category VIII Forwards you "
                + "control. Dull them. Kweh kweh kweh, kweh.", null));
    }

    // =========================================================================================
    // 18-110H Xande: "When Xande enters the field, choose up to the same number of Forwards
    // opponent controls as the Characters put in the Break Zone from your field during this turn.
    // Deal them 9000 damage."
    //
    // The third count source in this family. Celes and Quistis count a board, Jill counts a Break
    // Zone and an RFG pile; Xande counts what happened during the turn, which is neither. A Break
    // Zone count would have been the easy reading and the wrong one — it holds cards that were
    // discarded, milled or lost on an earlier turn, and the sentence asks about none of them.
    //
    // PlayerTurnState.putToBzFromFieldThisTurn already recorded exactly this, for the "1 Forward put
    // in your Break Zone from the field during this turn" selections, so nothing new is tracked
    // here. What is new is the count source and a damage followup: the two siblings read only
    // Dull/Freeze/Activate.
    // =========================================================================================

    private static final String XANDE_18_110H =
            "choose up to the same number of Forwards opponent controls as the Characters put in "
            + "the Break Zone from your field during this turn. Deal them 9000 damage.";

    @Test
    void xandeIsNamedForTheTallyHeCounts() {
        assertEquals("ChooseAsManyAsPutToBzThisTurn",
                ActionResolver.matchedPatternName(XANDE_18_110H, null));
        assertEquals("ChooseAsManyAsPutToBzThisTurn",
                ActionResolver.fullDescription(XANDE_18_110H, null));
    }

    @Test
    void xandeDamagesAsManyAsLeftHisFieldThisTurn() {
        ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(a, b));
        when(ctx.countSelfPutFromFieldToBzThisTurn(null, null)).thenReturn(2);

        ActionResolver.parse(XANDE_18_110H, null).accept(ctx);

        verify(ctx).damageTarget(a, 9000);
        verify(ctx).damageTarget(b, 9000);
    }

    @Test
    void withNothingLostThisTurnXandeChoosesNothingAtAll() {
        // Not "chooses 0 and deals 0" — the selection must not be offered, because being chosen is
        // an event of its own that other cards trigger on.
        GameContext ctx = ctxChoosing(List.of());
        when(ctx.countSelfPutFromFieldToBzThisTurn(null, null)).thenReturn(0);

        ActionResolver.parse(XANDE_18_110H, null).accept(ctx);

        verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
                anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
        verify(ctx, never()).damageTarget(any(), anyInt());
        verify(ctx).markEffectFizzled();
    }

    @Test
    void onlyWhatLeftTheFieldCountsAndNotWhatElseIsInTheBreakZone() {
        // Against a real board, because the distinction is made where the card arrives rather than
        // by anything the parser can see: a discard reaches the same Break Zone and must not count.
        MainWindow mw = new MainWindow();
        CardData casualty = makeForward("Casualty", "Fire", 2, 5000);
        placeP1Forward(mw, casualty);
        mw.putP1ForwardIntoBreakZone(mw.p1ForwardCards.indexOf(casualty));

        CardData discarded = makeForward("Discarded", "Fire", 2, 5000);
        mw.gameState.getIdentity().put(discarded, true);
        mw.addToBreakZone(discarded);

        assertEquals(2, mw.gameState.getP1BreakZone().size(), "both are sitting in the Break Zone");
        assertEquals(1, mw.buildGameContext(true).countSelfPutFromFieldToBzThisTurn(null, null),
                "but only one of them was put there from the field");
    }

    // -- 19-010H Sabin: Xande's sentence narrowed to "Category VI Characters" --------------------
    //
    // The only difference between the two printings is the Category, so they share a parser and the
    // filter is what is worth testing. countPutFromFieldToBzThisTurn matches it through
    // CardFilters.meetsCategoryFilter, which is exact rather than substring — the categories are
    // Roman numerals, and a "contains" test would have counted every Category VII Character towards
    // Sabin's VI.

    private static final String SABIN_19_010H =
            "choose up to the same number of Forwards opponent controls as the Category VI "
            + "Characters put in the Break Zone from your field during this turn. Deal them 8000 damage.";

    @Test
    void sabinIsNamedAlongsideXande() {
        assertEquals("ChooseAsManyAsPutToBzThisTurn",
                ActionResolver.fullDescription(SABIN_19_010H, null));
    }

    @Test
    void sabinAsksTheTallyForHisCategoryAndXandeForNone() {
        ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext sabinCtx = ctxChoosing(List.of(a));
        when(sabinCtx.countSelfPutFromFieldToBzThisTurn(null, "VI")).thenReturn(1);
        ActionResolver.parse(SABIN_19_010H, null).accept(sabinCtx);
        verify(sabinCtx).damageTarget(a, 8000);

        GameContext xandeCtx = ctxChoosing(List.of(a));
        when(xandeCtx.countSelfPutFromFieldToBzThisTurn(null, null)).thenReturn(1);
        ActionResolver.parse(XANDE_18_110H, null).accept(xandeCtx);
        verify(xandeCtx).damageTarget(a, 9000);
    }

    @Test
    void theCategoryIsMatchedExactlySoViDoesNotTakeVii() {
        MainWindow mw = new MainWindow();
        for (CardData c : List.of(makeCategoryForward("Sixer", "Fire", "VI"),
                                  makeCategoryForward("Sevener", "Fire", "VII"))) {
            placeP1Forward(mw, c);
            mw.putP1ForwardIntoBreakZone(mw.p1ForwardCards.indexOf(c));
        }
        GameContext ctx = mw.buildGameContext(true);

        assertEquals(2, ctx.countSelfPutFromFieldToBzThisTurn(null, null), "both left the field");
        assertEquals(1, ctx.countSelfPutFromFieldToBzThisTurn(null, "VI"),
                "but only one of them is Category VI");
    }

    @Test
    void aFollowupThisCountSourceCannotReadDeclinesTheWholeAbility() {
        // Damage is the only verb read here, and choosing targets to do nothing to them would be
        // worse than reporting the ability unread.
        assertNull(ActionResolver.parse(
                "choose up to the same number of Forwards opponent controls as the Characters put "
                + "in the Break Zone from your field during this turn. Dull them.", null));
    }

    // The whole ability: the option must be readable from inside the select-1-of-2 wrapper, which
    // re-parses each quoted action, or Kurasame offers a choice with a blank half.
    @Test
    void kurasameSelectOneOfTwoNamesBothOptions() {
        assertEquals("SelectFollowingActions(1 of 2: ChooseAsManyAsFieldCount | OpponentDiscardForEach)",
                ActionResolver.fullDescription(
                        "select 1 of the 2 following actions. \"" + KURASAME_22_024L_OPTION
                        + "\"  \"Your opponent discards 1 card for each Ice Backup you control.\"",
                        null));
    }

    // 13-111C Delita's first selectable action. "Break it." is a break, so it goes through the
    // primitive that respects break protection — not the force-into-the-Break-Zone one its
    // "Put it into the Break Zone." siblings use, which bypasses it.
    @Test
    void delitaBreaksTheSelectedCharacterRatherThanForcingItIntoTheBreakZone() {
        GameContext ctx = mock(GameContext.class);

        Consumer<GameContext> fn = ActionResolver.parse("Select 1 Character you control. Break it.", null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).selectControlledTypeAndBreakRespectingProtection(true, true, true);
        verify(ctx, never()).selectControlledTypeAndBreak(anyBoolean(), anyBoolean(), anyBoolean());
    }

    // Its sibling keeps the force-move: "put it into the Break Zone" is not a break and no break
    // protection answers it.
    @Test
    void theSelectToBreakZoneSiblingStillForcesTheMove() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse("select 1 Forward you control. Put it into the Break Zone.", null)
                .accept(ctx);

        verify(ctx).selectControlledTypeAndBreak(true, false, false);
        verify(ctx, never()).selectControlledTypeAndBreakRespectingProtection(
                anyBoolean(), anyBoolean(), anyBoolean());
    }

    @Test
    void delitaSelectOneOfTwoNamesBothOptions() {
        assertEquals("SelectFollowingActions(1 of 2: SelectControlledCharacterBreak "
                + "| ChooseCharacter / AddToHand)",
                ActionResolver.fullDescription(
                        "select 1 of the 2 following actions. \"Select 1 Character you control. "
                        + "Break it.\" \"Choose 1 Character of cost 2 or less in your Break Zone. "
                        + "Add it to your hand.\"", null));
    }

    private static final String WIND_DRAKE_7_061H =
            "choose 1 Forward. It cannot attack until the end of your opponent's turn.";

    // 7-061H Wind Drake is the attack-only member of the persistent family: the lock outlives the
    // turn it was applied in, and blocking is never touched.
    @Test
    void windDrakeLocksAChosenForwardOutOfAttackingPastThisTurn() {
        ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = ctxChoosing(List.of(theirs));

        Consumer<GameContext> fn = ActionResolver.parse(WIND_DRAKE_7_061H, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).setP2ForwardCannotAttackPersistent(0);
        verify(ctx, never()).setP2ForwardCannotAttack(anyInt());
        // The or-block sibling is the only way to reach the block half of the persistent pair.
        verify(ctx, never()).setP2ForwardCannotAttackOrBlockPersistent(anyInt());
        verify(ctx, never()).setP2ForwardCannotBlock(anyInt());
    }

    // The three attack-lock durations stay apart: "this turn", "until the end of your opponent's
    // turn", and the or-block form that prints the same duration.
    @Test
    void theAttackLockDurationsStayApart() {
        assertEquals("ChooseCharacter / CannotAttackPersistent",
                ActionResolver.fullDescription(WIND_DRAKE_7_061H, null));
        assertEquals("ChooseCharacter / CannotAttack",
                ActionResolver.fullDescription("choose 1 Forward. It cannot attack this turn.", null));
        assertEquals("ChooseCharacter / CannotAttackOrBlockPersistent",
                ActionResolver.fullDescription(
                        "choose 1 Forward. It cannot attack or block until the end of your "
                        + "opponent's turn.", null));
    }

    @Test
    void zidaneSearchesTwoCategoryNineForwardsWithDifferentNames() {
        GameContext ctx = mock(GameContext.class);
        Consumer<GameContext> fn = ActionResolver.parse(
                "search for 2 Category IX Forwards with different names other than Card Name "
                + "Zidane and add them to your hand.", null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).searchDeckForCardWithRiders(true, false, false, false, -1, null,
                null, null, "IX", null, "Zidane", null, "hand", 2, false, null,
                PickGate.DISTINCT_NAMES, false, -1, true);
    }

    // The phrase used to be swallowed by the job filter, so Glauca hunted a job called
    // "Captain with different names" and could never find one.
    @Test
    void glaucaSearchesTheJobItselfNotTheJobPlusThePhrase() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse(
                "search for 2 Job Captain with different names and add them to your hand.", null)
                .accept(ctx);

        verify(ctx).searchDeckForCardWithRiders(true, true, true, true, -1, null,
                null, "Captain", null, null, null, null, "hand", 2, false, null,
                PickGate.DISTINCT_NAMES, false, -1, true);
    }

    // Without the phrase the search is unconstrained and still goes to the ordinary primitive.
    @Test
    void aSearchWithoutTheConstraintIsUnchanged() {
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse("search for 2 Job Captain and add them to your hand.", null).accept(ctx);

        verify(ctx).searchDeckForCard(true, true, true, true, -1, null,
                null, "Captain", null, null, null, null, "hand", 2, false, null);
        verify(ctx, never()).searchDeckForCardWithRiders(anyBoolean(), anyBoolean(), anyBoolean(),
                anyBoolean(), anyInt(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyInt(), anyBoolean(), any(), any(), anyBoolean(), anyInt(), anyBoolean());
    }

    // The picker's half of "different names": a name already taken cannot be taken twice.
    @Test
    void thePickerRefusesASecondCardOfTheSameName() {
        List<CardData> matches = List.of(
                makeForward("Vivi", "Ice", 2, 5000),
                makeForward("Vivi", "Ice", 2, 5000),
                makeForward("Garnet", "Wind", 3, 7000));
        assertTrue(shufflingway.dialog.CardPickerDialog.nameAlreadySelected(matches, List.of(0), 1),
                "the second Vivi shares a name with the first");
        assertFalse(shufflingway.dialog.CardPickerDialog.nameAlreadySelected(matches, List.of(0), 2),
                "Garnet is a different name");
    }

	// =========================================================================================
	// Trailing draw.
	//
	// A trailing "Draw 1 card." rides behind a complete effect. Whichever pattern matches the
	// leading sentences claims the whole text with find() and parse() returns, so its
	// sentence-splitting fallback never runs and the draw used to be discarded silently.
	// =========================================================================================

	// 19-126C Shadow Lord.
	@Test
	void trailingDrawRunsAfterOpponentDiscard() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"your opponent discards 1 card. Draw 1 card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).forceOpponentDiscard(1);
		verify(ctx).drawCards(1);
	}

	// 28-102R phrasing: the connector is kept out of the draw clause.
	@Test
	void trailingDrawAcceptsThenConnector() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"your opponent discards 1 card. Then, draw 1 card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).forceOpponentDiscard(1);
		verify(ctx).drawCards(1);
	}

	// "draw N, then discard M" is one effect, not a trailing addition: it must keep resolving
	// through tryParseDrawCards so the discard is not lost.
	@Test
	void drawThenDiscardIsNotTreatedAsATrailingDraw() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse("draw 1 card, then discard 1 card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).drawCards(1);
	}

	// The composer declines when the leading effect does not resolve, rather than half-resolving
	// it. parse() as a whole may still draw for such text, via the sentence-splitting fallback it
	// has always had — that path is unchanged and is what handles a head no pattern covers.
	@Test
	void trailingDrawComposerDeclinesWhenLeadingEffectDoesNotParse() {
		assertNull(ActionResolverHand.tryParseTrailingDraw(
				"Xyzzy the plugh into the frobnitz. Draw 1 card.", null, 0));
	}

	// =========================================================================================
	// Independent-sentence composition.
	//
	// A pattern anchored on one sentence claims the whole ability via find(), so every other
	// sentence used to be discarded. Where the sentences are independent, all of them resolve.
	// =========================================================================================

	// 16-036C Devout: the crystal was lost because the discard pattern matched the back half.
	@Test
	void independentSentencesBothResolve() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"gain 《C》. Your opponent discards 1 card from their hand.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).gainCrystal(1);
		verify(ctx).forceOpponentDiscard(1);
	}

	// 26-022C Undead Princess, same shape with the shorter discard phrasing.
	@Test
	void independentSentencesBothResolveShortForm() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"gain 《C》. Your opponent discards 1 card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).gainCrystal(1);
		verify(ctx).forceOpponentDiscard(1);
	}

	// The guard that keeps composition off linked text. Splitting "Choose 1 Forward. Deal it
	// 3000 damage." would leave the damage with no target, so a backward reference in any
	// sentence after the first must block the whole ability from being composed.
	@Test
	void sentencesReferringBackwardsAreNotIndependent() {
		assertTrue(ActionResolverPatterns.DEPENDS_ON_PREVIOUS_SENTENCE
				.matcher("Deal it 3000 damage.").find());
		assertTrue(ActionResolverPatterns.DEPENDS_ON_PREVIOUS_SENTENCE
				.matcher("Return them to their owners' hands.").find());
		assertTrue(ActionResolverPatterns.DEPENDS_ON_PREVIOUS_SENTENCE
				.matcher("If you do so, draw 1 card.").find());
		assertTrue(ActionResolverPatterns.DEPENDS_ON_PREVIOUS_SENTENCE
				.matcher("Break that Forward.").find());

		assertFalse(ActionResolverPatterns.DEPENDS_ON_PREVIOUS_SENTENCE
				.matcher("Your opponent discards 1 card.").find());
		assertFalse(ActionResolverPatterns.DEPENDS_ON_PREVIOUS_SENTENCE
				.matcher("Draw 1 card.").find());
	}

	// A linked ability keeps resolving through the normal chain: the chosen Forward still takes
	// the damage, rather than the two sentences running as unrelated effects. Composition would
	// log each sentence separately; staying linked logs the choose and the damage as one effect.
	@Test
	void linkedChooseAndDamageStillResolvesAsOneEffect() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse("Choose 1 Forward. Deal it 3000 damage.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).logEntry(argThat(s ->
				s.contains("Choose 1 Forward") && s.contains("Deal 3000 damage")));
	}

	// =========================================================================================
	// Conditional use restriction.
	//
	// 23-053R Meteion: "You can only use this ability if neither player controls Forwards."
	// The condition spans both fields, unlike "if you don't control any Forwards", which
	// inspects only the activating player's side.
	// =========================================================================================

	@Test
	void neitherPlayerControlsBecomesABothFieldsCondition() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(
				"《Dull》, put Meteion into the Break Zone: Activate all the Backups you "
				+ "control. Draw 1 card. You can only use this ability if neither player controls Forwards.");
		assertEquals(1, abilities.size());

		ControlCondition cond = abilities.get(0).controlCondition();
		assertNotNull(cond, "the use restriction should be captured as a control condition");
		assertTrue(cond.bothFields(), "must be checked across both players' fields");
		assertTrue(cond.exactCount());
		assertEquals(0, cond.minCount());
		assertEquals("Forward", cond.cardType());
	}

	// The restriction sentence must not remain in the effect text, or it strands what follows it.
	@Test
	void neitherPlayerRestrictionIsStrippedFromTheEffect() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Activate all the Backups you control. Draw 1 card. "
				+ "You can only use this ability if neither player controls Forwards.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).drawCards(1);
	}

	// =========================================================================================
	// Triggered target action.
	//
	// 26-032L Charlotte: "When a Character enters your opponent's field, dull it and Freeze it."
	// "it" is the card that fired the trigger, so the effect names no target of its own and the
	// followup pattern it matches is only ever reached behind a Choose primary.
	// =========================================================================================

	@Test
	void triggeredTargetActionDullsAndFreezesThePreloadedCard() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget entering = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(entering));

		Consumer<GameContext> fn = ActionResolver.parse("dull it and Freeze it.", null);
		assertNotNull(fn, "a bare triggered target action should parse");
		fn.accept(ctx);

		verify(ctx).dullAndFreezeTarget(entering);
	}

	// With no preloaded target the effect must do nothing rather than act on an arbitrary card.
	@Test
	void triggeredTargetActionDoesNothingWithoutAPreloadedTarget() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of());

		Consumer<GameContext> fn = ActionResolver.parse("dull it and Freeze it.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).dullAndFreezeTarget(any());
	}

	// The standalone hook is anchored: it must not claim the tail of a Choose ability, which
	// carries the same wording as a followup and already resolves through the Choose family.
	@Test
	void triggeredTargetActionDoesNotClaimAChooseFollowup() {
		assertEquals("ChooseCharacter", ActionResolver.matchedPatternName(
				"Choose 1 Forward opponent controls. Dull it and Freeze it.", null));
	}

	// 4-039R Rogue: "When Rogue deals damage to a Forward, dull it and Freeze it." The
	// "deals damage to forward" trigger used to break the damaged Forward unconditionally, so
	// Rogue broke it instead of dulling and freezing it. DamageResolver now keys the Breaktouch
	// shortcut off this predicate, so it must separate the two wordings exactly.
	@Test
	void rogueDamageTriggerIsNotBreaktouch() {
		assertTrue(ActionResolver.isTriggeredTargetAction("dull it and Freeze it."),
				"Rogue's effect must resolve as an action on the damaged card");

		// The genuine Breaktouch wordings must keep the dedicated break path.
		assertFalse(ActionResolver.isTriggeredTargetAction("break it."));
		assertFalse(ActionResolver.isTriggeredTargetAction("break that Forward."));
	}

	// The bare-action hook stays off text that only contains such a clause as a followup, which
	// is what every other corpus occurrence of these wordings actually is.
	@Test
	void bareActionHookIgnoresChooseFollowupsAndPlurals() {
		assertFalse(ActionResolver.isTriggeredTargetAction(
				"Choose 1 Forward opponent controls. Dull it and Freeze it."));
		assertFalse(ActionResolver.isTriggeredTargetAction("Dull them and Freeze them."));
		assertFalse(ActionResolver.isTriggeredTargetAction("If you do so, dull it."));
	}

	// =========================================================================================
	// Is-dealt-damage trigger.
	//
	// 28-043R Gi Nattak: "When Gi Nattak is dealt damage, choose 1 Forward opponent controls.
	// At the end of your opponent's turn, break it." The whole-text scan for delayed clauses used
	// to lift the second half out as its own ability, orphaning "break it" from the choose.
	// =========================================================================================

	@Test
	void giNattakParsesAsOneDamageTriggeredAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When Gi Nattak is dealt damage, choose 1 Forward opponent controls. "
				+ "At the end of your opponent's turn, break it. This effect will trigger only once per turn.");
		assertEquals(1, autos.size(), "the delayed clause must stay with its trigger");
		assertEquals("is dealt damage", autos.get(0).trigger());
		assertEquals("Gi Nattak", autos.get(0).triggerCard());
		assertTrue(autos.get(0).oncePerTurn());
	}

	// The chosen Forward is picked now and broken later, not broken immediately.
	@Test
	void chooseThenEndOfOpponentTurnQueuesTheActionOnTheChosenCard() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Forward opponent controls. At the end of your opponent's turn, break it", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).addEndOfOpponentTurnEffect(any());
		verify(ctx, never()).breakTarget(any());   // deferred, not applied now
	}

	// 20-057L The Goddess. A delayed clause inside a trigger is that trigger's one-shot, so it must
	// NOT also be lifted into a standalone ability: it used to be, and the card then broke Forwards
	// at the end of every opponent turn forever instead of once.
	@Test
	void delayedClauseInsideATriggerIsNotLiftedIntoItsOwnAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When The Goddess enters the field, at the end of your opponent's turn, break all the "
				+ "Forwards opponent controls with a Doom Counter on them.");
		assertEquals(1, autos.size(), "one trigger, one ability — the delay is part of it");
		assertEquals("enters the field", autos.get(0).trigger());
		assertTrue(autos.stream().noneMatch(x -> x.trigger().equals("end of opponent's turn")),
				"a recurring end-of-turn ability here would fire every opponent turn, not once");
	}

	// The delay governs the break, so the break must be queued rather than run on resolution.
	// Both clauses use find(), so an ordering slip here breaks every Forward the moment
	// The Goddess enters — which is what used to happen.
	@Test
	void theGoddessQueuesTheBreakRatherThanApplyingItOnEntry() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"at the end of your opponent's turn, break all the Forwards opponent controls "
				+ "with a Doom Counter on them.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).addEndOfOpponentTurnEffect(any());
		verify(ctx, never()).applyMassFieldEffect(any(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), anyInt(), any(), any(), any(), any(),
				any(), any(), any(), any());
	}

	@Test
	void theGoddessPlacesDoomCountersOnEveryOpposingForward() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"place 1 Doom Counter on all the Forwards opponent controls.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).placeCountersOnAllForwards("Doom", 1, true, false);
	}

	// The counter clause trails "opponent controls", past where the regex used to end. Under
	// find() the restriction was silently dropped and every opposing Forward broke.
	@Test
	void theDoomCounterRestrictionReachesTheMassEffect() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"break all the Forwards opponent controls with a Doom Counter on them.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(true), eq(false), eq(false), eq(true), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), eq("Doom"),
				isNull(), isNull(), isNull(), isNull());
	}

	// End to end on a real board: only the Doom-Countered Forward breaks.
	@Test
	void onlyDoomCounteredForwardsAreBroken() {
		MainWindow mw = new MainWindow();
		CardData doomed = makeForward("Doomed", "Fire", 3, 7000);
		CardData spared = makeForward("Spared", "Fire", 3, 7000);
		placeP2Forward(mw, doomed);
		placeP2Forward(mw, spared);
		mw.gameState.placeCounters(doomed, "Doom", 1);

		mw.buildGameContext(true).applyMassFieldEffect(GameContext.MassAction.BREAK,
				true, false, false, true, false, null, -1, null, -1, null, null,
				EnumSet.noneOf(CardData.Trait.class), "Doom");

		assertEquals(List.of(spared), mw.p2ForwardCards,
				"the Forward without a Doom Counter must survive");
	}

	// The same call with no counter filter still sweeps the whole field.
	@Test
	void anUnfilteredMassBreakStillTakesEveryForward() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("A", "Fire", 3, 7000));
		placeP2Forward(mw, makeForward("B", "Fire", 3, 7000));

		mw.buildGameContext(true).applyMassFieldEffect(GameContext.MassAction.BREAK,
				true, false, false, true, false, null, -1, null, -1, null, null);

		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	// =========================================================================================
	// "Your opponent reveals their hand. Select …" — 10 cards whose text used to be
	// claimed by the bare OPPONENT_REVEAL_HAND_PATTERN, which reveals the hand and
	// discards everything after it.
	// =========================================================================================

	// 3-056H Zidane: the plain, unrestricted form. Before, only the reveal happened.
	@Test
	void revealHandSelectAndDiscardActuallyDiscards() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals his/her hand. Select 1 card from their hand. "
				+ "Your opponent discards this card.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).selectFromOpponentHandAndDiscard(eq(1), isNull(), any());
	}

	// 6-044L Zidane / 5-055C Thief: the selection is restricted to a card type, so the
	// filter must actually reject the others rather than being decorative.
	@Test
	void revealHandSelectAndDiscardRestrictsToNamedCardType() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals his/her hand. Select 1 Forward from their hand. "
				+ "Your opponent discards this card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<Predicate<CardData>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).selectFromOpponentHandAndDiscard(eq(1), filter.capture(), any());
		assertTrue(filter.getValue().test(cardOfType("Forward")));
		assertFalse(filter.getValue().test(cardOfType("Backup")));
	}

	// 5-055C Thief says "Character", which is not a card type of its own but the
	// Forward/Backup/Monster union — everything except a Summon.
	@Test
	void revealHandSelectAndDiscardTreatsCharacterAsEveryNonSummon() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals his/her hand. Select 1 Character card from their hand. "
				+ "Your opponent discards this card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<Predicate<CardData>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).selectFromOpponentHandAndDiscard(eq(1), filter.capture(), any());
		assertTrue(filter.getValue().test(cardOfType("Forward")));
		assertTrue(filter.getValue().test(cardOfType("Backup")));
		assertTrue(filter.getValue().test(cardOfType("Monster")));
		assertFalse(filter.getValue().test(cardOfType("Summon")));
	}

	// 12-035C Belle restricts by cost instead of type.
	@Test
	void revealHandSelectAndDiscardRestrictsByCostFloor() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals their hand. Select 1 card of cost 4 or more in their hand. "
				+ "Your opponent discards this card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<Predicate<CardData>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).selectFromOpponentHandAndDiscard(eq(1), filter.capture(), any());
		assertTrue(filter.getValue().test(cardOfCost(4)));
		assertTrue(filter.getValue().test(cardOfCost(7)));
		assertFalse(filter.getValue().test(cardOfCost(3)));
	}

	// 17-029L Xezat states the restriction as an exclusion, and puts it after "in their hand"
	// rather than before, so the pattern has to accept it in that trailing position.
	@Test
	void revealHandSelectAndDiscardHonoursTrailingExclusion() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals their hand. Select 1 card in their hand other than a Backup. "
				+ "Your opponent discards this card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<Predicate<CardData>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).selectFromOpponentHandAndDiscard(eq(1), filter.capture(), any());
		assertFalse(filter.getValue().test(cardOfType("Backup")));
		assertTrue(filter.getValue().test(cardOfType("Forward")));
	}

	// 24-046R Leech Bat / 25-042C Zidane: optional pick, then discard AND draw. Must not be
	// confused with the RFP-and-draw sibling, which removes the card from the game instead.
	@Test
	void revealHandOptionalPickDiscardsAndDrawsRatherThanRemovingFromGame() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals their hand. You may select 1 card from their hand. "
				+ "If you do so, your opponent discards it and draws 1 card.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).revealHandOptPickDiscardOpponentDraws();
		verify(ctx, never()).revealHandOptPickRfpOpponentDraws(any(), any());
	}

	// 11-133S Cait Sith: the "other than a Backup" restriction reaches the selection. Unread, the
	// sentence fell to WhenYouDoSo, which drew the opponent a card and removed nothing.
	@Test
	void caitSithRevealHandRemovesNonBackupAndOpponentDraws() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals their hand. You may select 1 card in their hand other than a "
				+ "Backup. If you do so, remove it from the game and your opponent draws 1 card.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<Predicate<CardData>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).revealHandOptPickRfpOpponentDraws(filter.capture(), any());
		assertFalse(filter.getValue().test(cardOfType("Backup")));
		assertTrue(filter.getValue().test(cardOfType("Forward")));
		verify(ctx, never()).drawCardsForOpponent(anyInt());
	}

	// 15-129L Ardyn: discard the hand, then the opponent makes 1 + discarded picks from a menu that
	// allows repeats. Unread, the options never reached the resolver and the discard bought nothing.
	private static final String ARDYN_TEXT = "discard your hand. When you do so, your opponent selects "
			+ "1 more than the number of discarded cards from 3 following actions. Your opponent can "
			+ "select the same action more than once. \"Your opponent selects 1 Character they control. "
			+ "Put it into the Break Zone.\" \"Your opponent puts the top 20 cards of their deck into the "
			+ "Break Zone.\" \"Ardyn deals your opponent 1 point of damage.\"";

	@Test
	void ardynOpponentPicksOneMoreThanDiscardedWithRepeats() {
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.yourHandSize()).thenReturn(2);
		when(ctx.chooseActionsByOpponent(any(), anyList(), eq(1), eq(false)))
				.thenReturn(List.of("Ardyn deals your opponent 1 point of damage."));
		Consumer<GameContext> fn = ActionResolver.parse(ARDYN_TEXT, makeForward("Ardyn", "Dark", 5, 9000));
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).selfDiscardEntireHand();
		verify(ctx, times(3)).chooseActionsByOpponent(any(), anyList(), eq(1), eq(false));
		verify(ctx, times(3)).dealDamageToOpponent(1);
	}

	// 6-018R Neo Bahamut: "Discard all your hand." is the same effect as "Discard your hand." Unread,
	// the summon dealt its 8000 damage for free.
	@Test
	void neoBahamutDealsEightThousandThenDiscardsTheHand() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		Consumer<GameContext> fn = ActionResolver.parse(
				"Choose 1 Forward. Deal it 8000 damage. Discard all your hand.",
				makeSummon("Neo Bahamut", "Fire", 2, ""));
		assertNotNull(fn);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).damageTarget(theirs, 8000);
		order.verify(ctx).selfDiscardEntireHand();
	}

	// 26-067H Eiko: the tail after the stacking. SHUFFLE_DECK find()s "shuffle your deck" out of it,
	// and read that way the reveal and the free cast were dropped.
	@Test
	void eikoShufflesThenRevealsFourAndCastsUpToOneSummon() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		Consumer<GameContext> fn = ActionResolver.parse("choose 4 Summons in your Break Zone. Put them "
				+ "on the top of your deck in any order. Then, shuffle your deck and reveal the top 4 "
				+ "cards of your deck. Cast up to 1 Summon among them without paying the cost and put the "
				+ "rest of the cards into the Break Zone.", makeForward("Eiko", "Earth", 4, 7000));
		assertNotNull(fn);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).shuffleDeck();
		order.verify(ctx).revealTopDeckCastUpToOneSummonFreeRestToBreakZone(4);
	}

	@Test
	void ardynWithEmptyHandOffersNothing() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.yourHandSize()).thenReturn(0);
		ActionResolver.parse(ARDYN_TEXT, makeForward("Ardyn", "Dark", 5, 9000)).accept(ctx);

		verify(ctx, never()).chooseActionsByOpponent(any(), anyList(), anyInt(), anyBoolean());
	}

	// 29-054R Great Malboro: the removal is temporary. The three-sentence prefix is shared with
	// the permanent-RFP pattern, so the wrong one claiming it would silently make it permanent.
	@Test
	void greatMalboroRemovalIsTemporaryNotPermanent() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"your opponent reveals their hand. Select up to 2 cards in their hand. "
				+ "Your opponent removes them from the game. "
				+ "At the end of your opponent's turn, add them to their owner's hand.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).selectFromOpponentHandRfpUntilEndOfOpponentTurn(2);
		verify(ctx, never()).selectFromOpponentHandAndRfp(anyInt());
	}

	// The permanent form must keep working — the new guard sits in front of it.
	@Test
	void revealHandSelectRfpWithoutAReturnClauseStaysPermanent() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals their hand. Select 1 card in their hand. "
				+ "Your opponent removes it from the game.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).selectFromOpponentHandAndRfp(1);
		verify(ctx, never()).selectFromOpponentHandRfpUntilEndOfOpponentTurn(anyInt());
	}

	// Great Malboro's delayed clause must not also be lifted out as a standalone auto ability:
	// "add them to their owner's hand" has no antecedent once detached from the selection.
	@Test
	void greatMalboroParsesAsOneEntersFieldAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"If you control 5 or more Backups, Great Malboro also becomes a Forward with 8000 power."
				+ "[[br]]When Great Malboro enters the field, your opponent reveals their hand. "
				+ "Select up to 2 cards in their hand. Your opponent removes them from the game. "
				+ "At the end of your opponent's turn, add them to their owner's hand.");
		assertEquals(1, autos.size(), "the delayed return must stay with its trigger");
		assertEquals("enters the field", autos.get(0).trigger());
	}

	// =========================================================================================
	// Don Corneo 14-035C: "your opponent reveals 3 cards from their hand. Select 1 card among
	// them. Your opponent discards this card."
	//
	// Two players decide here — the opponent picks what to show, the ability user picks what dies
	// — which is why this cannot ride on the whole-hand reveal above. That one exposes the entire
	// hand and would let the user take the best card in it, making Don Corneo strictly stronger
	// than printed.
	// =========================================================================================

	private static final String DON_CORNEO_EFFECT =
			"your opponent reveals 3 cards from their hand. Select 1 card among them. "
			+ "Your opponent discards this card.";

	@Test
	void donCorneoRevealsThreeCardsRatherThanTheWholeHand() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(DON_CORNEO_EFFECT, null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).opponentRevealsSelectOneDiscard(3);
		verify(ctx, never()).selectFromOpponentHandAndDiscard(anyInt(), any(), any());
	}

	// The whole-hand sibling sits directly behind this pattern in all three dispatch chains and
	// opens with the same words, so it has to keep claiming its own text.
	@Test
	void wholeHandRevealIsStillClaimedByTheWholeHandParser() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Your opponent reveals their hand. Select 1 card from their hand. "
				+ "Your opponent discards this card.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).selectFromOpponentHandAndDiscard(eq(1), isNull(), any());
		verify(ctx, never()).opponentRevealsSelectOneDiscard(anyInt());
	}

	@Test
	void donCorneoReportsAPatternName() {
		assertEquals("OpponentRevealNSelectOneDiscard",
				ActionResolver.matchedPatternName(DON_CORNEO_EFFECT, null));
	}

	@Test
	void donCorneoParsesAsOneEntersFieldAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When Don Corneo enters the field, " + DON_CORNEO_EFFECT);
		assertEquals(1, autos.size());
		assertEquals("enters the field", autos.get(0).trigger());
		assertNotNull(ActionResolver.parse(autos.get(0).effectText(), null),
				"the effect text must still parse once split off from its trigger");
	}

	// An empty hand has nothing to reveal and nothing to discard, so neither player is owed a
	// dialog. Hand size is read here, as the effect resolves, not when it went on the Stack — a
	// response that refilled the hand in between still counts.
	@Test
	void emptyOpponentHandRevealsAndDiscardsNothing() {
		MainWindow mw = new MainWindow();
		mw.buildGameContext(false).opponentRevealsSelectOneDiscard(3);
		assertTrue(mw.gameState.getP1Hand().isEmpty());
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
	}

	// Holding 3 or fewer makes the reveal forced, so the revealing player is never asked which
	// cards to show — there is no decision in it. Both clients derive this case independently
	// rather than exchanging it.
	@Test
	void handOfThreeOrFewerIsRevealedWithoutAskingWhichCards() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().addAll(List.of(
				makeForward("Cheap", "Fire", 1, 3000),
				makeForward("Dear",  "Fire", 7, 9000)));
		assertEquals(List.of(0, 1), mw.revealHandCards(true, 3));
	}

	// What the CPU volunteers is a real decision: showing its best card would be a strictly worse
	// one, so the three it reveals are its least valuable.
	@Test
	void cpuRevealsItsLeastValuableCards() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().addAll(List.of(
				makeForward("Dear",    "Fire", 8, 9000),
				makeForward("Cheap",   "Fire", 1, 3000),
				makeForward("Middle",  "Fire", 4, 6000),
				makeForward("Cheaper", "Fire", 0, 1000)));
		List<Integer> revealed = mw.revealHandCards(false, 3);
		assertEquals(List.of(1, 2, 3), revealed);
		assertFalse(revealed.contains(0), "the CPU must not volunteer its best card");
	}

	@Test
	void cpuSelectsTheMostExpensiveCardItWasShown() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().addAll(List.of(
				makeForward("Cheap",  "Fire", 1, 3000),
				makeForward("Dear",   "Fire", 7, 9000),
				makeForward("Middle", "Fire", 4, 6000)));
		assertEquals(1, mw.selectRevealedHandCard(false, List.of(0, 1, 2)));
	}

	// The whole effect end to end, on the one path that needs no dialogs: P2 owns Don Corneo, P1
	// holds 2 cards so the reveal is forced, and the CPU selector takes the dearer of the two.
	@Test
	void donCorneoDiscardsTheBestCardOfAForcedReveal() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Fire", 1, 3000);
		CardData dear  = makeForward("Dear",  "Fire", 7, 9000);
		mw.gameState.getP1Hand().addAll(List.of(cheap, dear));
		mw.buildGameContext(false).opponentRevealsSelectOneDiscard(3);
		assertEquals(List.of(cheap), mw.gameState.getP1Hand());
		assertEquals(List.of(dear),  mw.gameState.getP1BreakZone());
	}

	// =========================================================================================
	// Shown hand cards — what each player knows is in the other's hand
	// A card revealed from a hand, or revealed on its way into one, is drawn face up in the
	// opponent's fan (and with an eye in its owner's) until it leaves the hand.
	// =========================================================================================

	@Test
	void revealedHandCardsStayShownUntilTheyLeaveTheHand() {
		MainWindow mw = new MainWindow();
		CardData a = makeForward("A", "Fire", 1, 3000);
		CardData b = makeForward("B", "Fire", 2, 4000);
		mw.gameState.getP2Hand().addAll(List.of(a, b));
		mw.revealHandCards(false, 3);
		assertEquals(List.of(a, b), mw.shownInHand(false));
		mw.gameState.getP2Hand().remove(0);
		assertEquals(List.of(b), mw.shownInHand(false));
	}

	// Two copies of one printing are equal records; only the copy that was shown is known.
	@Test
	void onlyTheCopyShownIsKnownNotItsTwin() {
		MainWindow mw = new MainWindow();
		CardData shown = makeForward("Twin", "Fire", 1, 3000);
		CardData twin  = makeForward("Twin", "Fire", 1, 3000);
		mw.gameState.getP2Hand().addAll(List.of(shown, twin));
		mw.noteShownInHand(false, List.of(shown));
		assertEquals(1, mw.shownInHand(false).size());
		assertSame(shown, mw.shownInHand(false).get(0));
		mw.gameState.getP2Hand().remove(0);
		assertTrue(mw.shownInHand(false).isEmpty(),
				"the twin still in hand was never shown");
	}

	// Leaving the hand forgets the card, so coming back to it is coming back unseen.
	@Test
	void aShownCardThatLeavesAndReturnsIsNoLongerShown() {
		MainWindow mw = new MainWindow();
		CardData c = makeForward("Bounced", "Fire", 1, 3000);
		mw.gameState.getP2Hand().add(c);
		mw.noteShownInHand(false, List.of(c));
		mw.gameState.getP2Hand().remove(0);
		mw.gameState.getP2Hand().add(c);
		assertTrue(mw.shownInHand(false).isEmpty());
	}

	@Test
	void aCardRevealedFromTheDeckIntoTheHandIsShown() {
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Top", "Fire", 1, 3000);
		mw.gameState.getP2MainDeck().addFirst(top);
		mw.buildGameContext(false).revealTopAddToHandIfType("Forward");
		assertSame(top, mw.gameState.getP2Hand().get(mw.gameState.getP2Hand().size() - 1));
		assertEquals(List.of(top), mw.shownInHand(false));
	}

	// "Your opponent reveals their hand" reveals the resolving player's opponent — P1's hand when P2
	// resolves it, not P2's own.
	@Test
	void revealOpponentHandResolvedByP2RevealsP1sHand() {
		MainWindow mw = new MainWindow();
		CardData x = makeForward("X", "Fire", 1, 3000);
		CardData y = makeForward("Y", "Water", 2, 4000);
		CardData own = makeForward("Own", "Ice", 3, 5000);
		mw.gameState.getP1Hand().addAll(List.of(x, y));
		mw.gameState.getP2Hand().add(own);
		mw.buildGameContext(false).revealOpponentHand();
		assertEquals(List.of(x, y), mw.shownInHand(true));
		assertTrue(mw.shownInHand(false).isEmpty(), "P2 revealed nothing of its own");
	}

	// A searched card is revealed before it goes to hand.
	@Test
	void aSearchedCardAddedToHandIsShown() {
		MainWindow mw = new MainWindow();
		CardData found = makeForward("Found", "Fire", 2, 5000);
		mw.gameState.getP2MainDeck().add(found);
		mw.searchDeckForCard(false, true, false, false, false, -1, null,
				null, null, null, null, null, null, "hand", 1, false, null);
		assertEquals(List.of(found), mw.shownInHand(false));
	}

	// "Reveal 1 [Element] card": the card shown crosses, not just that one was, so it is known.
	@Test
	void theCardRevealedByElementIsShown() {
		MainWindow mw = new MainWindow();
		CardData water = makeForward("Water", "Water", 1, 3000);
		CardData fire  = makeForward("Fire",  "Fire",  2, 4000);
		mw.gameState.getP2Hand().addAll(List.of(water, fire));
		mw.buildGameContext(false).mayRevealCardByElementFromHand("Fire");
		assertEquals(List.of(fire), mw.shownInHand(false));
	}

	@Test
	void aCardSalvagedFromTheBreakZoneIsShown() {
		MainWindow mw = new MainWindow();
		CardData salvaged = makeForward("Salvaged", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(salvaged, false);
		mw.gameState.getP2BreakZone().add(salvaged);
		mw.buildGameContext(false).salvageCharacterFromOwnBreakZone(1, true, false, false);
		assertSame(salvaged, mw.gameState.getP2Hand().get(0));
		assertEquals(List.of(salvaged), mw.shownInHand(false));
	}

	@Test
	void aForwardReturnedFromTheFieldIsShown() {
		MainWindow mw = new MainWindow();
		CardData bounced = makeForward("Bounced", "Water", 2, 5000);
		mw.gameState.getIdentity().put(bounced, false);
		mw.placeP2CardInForwardZone(bounced);
		mw.returnP2ForwardToHand(0);
		assertEquals(List.of(bounced), mw.shownInHand(false));
	}

	// A plain draw is the one way in that shows nothing.
	@Test
	void aDrawnCardIsNotShown() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().add(makeForward("Drawn", "Fire", 2, 5000));
		mw.buildGameContext(false).drawCards(1);
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertTrue(mw.shownInHand(false).isEmpty());
	}

	// =========================================================================================
	// Known deck cards — what both players know lies face down in a deck
	// A card put into a deck face up, or revealed there and left in place, is known until a shuffle
	// or until it comes back into the deck unseen. A known top card is drawn on the pile, face up
	// under an eye.
	// =========================================================================================

	/** P2's Forward {@code name}, on P2's field. */
	private static CardData p2ForwardOnField(MainWindow mw, String name) {
		CardData c = makeForward(name, "Fire", 2, 5000);
		mw.gameState.getIdentity().put(c, false);
		mw.placeP2CardInForwardZone(c);
		return c;
	}

	@Test
	void aForwardPutOnTopOfItsDeckIsTheKnownTop() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().add(makeForward("Below", "Fire", 1, 3000));
		CardData bounced = p2ForwardOnField(mw, "Bounced");
		mw.returnP2ForwardToDeck(0, false);
		assertSame(bounced, mw.gameState.knownDeckTop(false));
		assertTrue(mw.p2DeckLabel.getToolTipText().endsWith("top card revealed: Bounced"),
				mw.p2DeckLabel.getToolTipText());
	}

	@Test
	void aShuffleForgetsEveryKnownCard() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().add(makeForward("Below", "Fire", 1, 3000));
		p2ForwardOnField(mw, "Bounced");
		mw.returnP2ForwardToDeck(0, false);
		mw.shuffleDeck(false);
		assertNull(mw.gameState.knownDeckTop(false));
		assertEquals("Player 2 Deck", mw.p2DeckLabel.getToolTipText());
	}

	// Knowledge is of the card, not the position: covered, the known card is hidden; uncovered, it
	// is known again, because both players know it is still the next card down.
	@Test
	void aKnownCardCoveredByAnUnseenOneIsKnownAgainOnceUncovered() {
		MainWindow mw = new MainWindow();
		CardData bounced = p2ForwardOnField(mw, "Bounced");
		mw.returnP2ForwardToDeck(0, false);
		CardData hidden = makeForward("Hidden", "Fire", 1, 3000);
		mw.gameState.getP2MainDeck().addFirst(hidden);
		assertNull(mw.gameState.knownDeckTop(false));
		mw.gameState.getP2MainDeck().pollFirst();
		assertSame(bounced, mw.gameState.knownDeckTop(false));
	}

	// Every way into an ArrayDeque goes through addFirst or addLast, which is what forgets the mark.
	// This pins that the JDK still routes them so.
	@Test
	void everyWayBackIntoTheDeckComesBackUnknown() {
		MainWindow mw = new MainWindow();
		Deque<CardData> deck = mw.gameState.getP2MainDeck();
		CardData c = makeForward("Known", "Fire", 1, 3000);
		List<Consumer<CardData>> ways = List.of(deck::add, deck::push, deck::offer, deck::offerFirst,
				deck::offerLast, deck::addFirst, deck::addLast, x -> deck.addAll(List.of(x)));
		for (int i = 0; i < ways.size(); i++) {
			deck.clear();
			deck.add(c);
			assertTrue(mw.gameState.noteKnownInDeck(c));
			deck.pollFirst();
			ways.get(i).accept(c);
			assertFalse(mw.gameState.isKnownInDeck(c), "insertion route " + i + " kept the mark");
		}
	}

	// Two copies of one printing are equal records; only the copy that was seen is known.
	@Test
	void onlyTheCopyPutInFaceUpIsKnownNotItsTwin() {
		MainWindow mw = new MainWindow();
		CardData bounced = p2ForwardOnField(mw, "Twin");
		mw.returnP2ForwardToDeck(0, false);
		CardData twin = makeForward("Twin", "Fire", 2, 5000);
		assertNotEquals(bounced, twin, "two copies of one printing are two cards");
		mw.gameState.getP2MainDeck().addFirst(twin);
		assertNull(mw.gameState.knownDeckTop(false));
	}

	@Test
	void aNoteForACardInNoDeckRecordsNothing() {
		MainWindow mw = new MainWindow();
		assertFalse(mw.gameState.noteKnownInDeck(makeForward("Nowhere", "Fire", 1, 3000)));
	}

	@Test
	void anOpponentsTopCardRevealedInPlaceIsKnown() {
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Top", "Fire", 1, 3000);
		mw.gameState.getP2MainDeck().add(top);
		assertTrue(mw.buildGameContext(true).revealOpponentTopCardIsType("Forward"));
		assertSame(top, mw.gameState.knownDeckTop(false));
	}

	// The miss path reveals through the deck-look dialogs and leaves the card on top (the CPU keeps
	// it there), so a reveal is marked there too, after the cards go back.
	@Test
	void aTopCardRevealedAndKeptOnTopIsKnown() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Miss", "Fire", 2, "Deal 1000 damage.");
		mw.gameState.getP2MainDeck().add(summon);
		mw.buildGameContext(false).revealTopAddToHandIfType("Forward");
		assertSame(summon, mw.gameState.knownDeckTop(false));
	}

	// A private look at several cards may rearrange them unseen, so what was known of them is lost.
	@Test
	void aPrivateLookAtSeveralCardsForgetsTheKnownTop() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().add(makeForward("Below", "Fire", 1, 3000));
		p2ForwardOnField(mw, "Bounced");
		mw.returnP2ForwardToDeck(0, false);
		mw.buildGameContext(false).lookAtTopDeck(new LookConfig(2, LookConfig.LookAction.RETURN_TOP_ORDERED));
		assertNull(mw.gameState.knownDeckTop(false));
	}

	// A private look at one card cannot move it out of sight: kept on top, it is still the card it was.
	@Test
	void aPrivateLookAtTheKnownTopAloneKeepsItKnown() {
		MainWindow mw = new MainWindow();
		CardData bounced = p2ForwardOnField(mw, "Bounced");
		mw.returnP2ForwardToDeck(0, false);
		mw.buildGameContext(false).lookAtTopDeck(new LookConfig(1, LookConfig.LookAction.PEEK));
		assertSame(bounced, mw.gameState.knownDeckTop(false));
	}

	@Test
	void aKnownTopCardDrawnIsShownInHand() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().add(makeForward("Below", "Fire", 1, 3000));
		CardData bounced = p2ForwardOnField(mw, "Bounced");
		mw.returnP2ForwardToDeck(0, false);
		mw.buildGameContext(false).drawCards(2);
		assertEquals(List.of(bounced), mw.shownInHand(false),
				"only the known card is shown; the one under it was drawn unseen");
	}

	// "Put it under the top N cards" lifts those cards off and puts them back as they were: what was
	// known of them stays known, and the card from the field is known where it went.
	@Test
	void aForwardPutUnderTheTopCardKeepsTheKnownTopKnown() {
		MainWindow mw = new MainWindow();
		CardData first = p2ForwardOnField(mw, "First");
		mw.returnP2ForwardToDeck(0, false);
		CardData second = p2ForwardOnField(mw, "Second");
		mw.returnP2ForwardUnderDeckTop(0, 1);
		assertSame(first, mw.gameState.knownDeckTop(false));
		assertSame(second, List.copyOf(mw.gameState.getP2MainDeck()).get(1));
		assertTrue(mw.gameState.isKnownInDeck(second));
	}

	// A searched card is revealed, so one put back on top of the deck is known there.
	@Test
	void aSearchedCardPutOnTopIsKnown() {
		MainWindow mw = new MainWindow();
		CardData found = makeForward("Found", "Fire", 2, 5000);
		mw.gameState.getP2MainDeck().add(makeSummon("Other", "Fire", 1, "Deal 1000 damage."));
		mw.gameState.getP2MainDeck().add(found);
		mw.searchDeckForCard(false, true, false, false, false, -1, null,
				null, null, null, null, null, null, "deckTop", 1, false, null);
		assertSame(found, mw.gameState.knownDeckTop(false));
	}

	@Test
	void aBreakZoneCardPutOnTopIsKnown() {
		MainWindow mw = new MainWindow();
		CardData salvaged = makeForward("Salvaged", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(salvaged, false);
		mw.gameState.getP2BreakZone().add(salvaged);
		mw.buildGameContext(false).putBreakZoneTargetOnTopOfDeck(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
		assertSame(salvaged, mw.gameState.knownDeckTop(false));
	}

	// =========================================================================================
	// Title format: Special Rules
	// A Title game casts without the card's Element, and its uniqueness rule is by card number:
	// two Characters of one name may share a field when their numbers differ, and two copies of one
	// number may not. The ordinary rules hold in every other format.
	// =========================================================================================

	/** A Forward printed as card {@code number}, which Title's uniqueness rule reads off its image. */
	private static CardData numberedForward(String name, String number) {
		return new CardData("https://fftcg.cdn.sewest.net/images/cards/full/" + number + "_eg.jpg",
				name, "Fire", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	@Test
	void inTitleTwoCloudsOfDifferentNumbersShareAField() {
		MainWindow mw = new MainWindow();
		mw.setGameFormat(DeckFormat.TITLE);
		placeP2Forward(mw, numberedForward("Cloud", "1-182S"));
		placeP2Forward(mw, numberedForward("Cloud", "11-083R"));
		assertEquals(2, mw.p2ForwardCards.size(), "same name, different numbers: both stay");
	}

	@Test
	void inTitleTwoCopiesOfOneNumberBothGo() {
		MainWindow mw = new MainWindow();
		mw.setGameFormat(DeckFormat.TITLE);
		placeP2Forward(mw, numberedForward("Cloud", "1-182S"));
		placeP2Forward(mw, numberedForward("Cloud", "1-182S"));
		assertEquals(0, mw.p2ForwardCards.size(), "same number: both go to the Break Zone");
	}

	@Test
	void outsideTitleTwoCloudsStillClashByName() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, numberedForward("Cloud", "1-182S"));
		placeP2Forward(mw, numberedForward("Cloud", "11-083R"));
		assertEquals(0, mw.p2ForwardCards.size(), "Standard play keeps the name rule");
	}

	@Test
	void inTitleASecondCopyOfOneNumberCannotBePlayed() {
		MainWindow mw = new MainWindow();
		mw.setGameFormat(DeckFormat.TITLE);
		placeP2Forward(mw, numberedForward("Cloud", "1-182S"));
		assertTrue(mw.hasUniquenessClashOnField(numberedForward("Cloud", "1-182S"), false));
		assertFalse(mw.hasUniquenessClashOnField(numberedForward("Cloud", "11-083R"), false));
	}

	@Test
	void inTitleEveryCastMayBePaidWithAnyElement() {
		MainWindow mw = new MainWindow();
		CardData fire = numberedForward("Cloud", "1-182S");
		assertFalse(mw.isAnyElementCast(fire, true), "Standard play asks for the card's Element");
		mw.setGameFormat(DeckFormat.TITLE);
		assertTrue(mw.isAnyElementCast(fire, true));
		assertTrue(mw.isAnyElementCast(fire, false), "for either player");
	}

	// =========================================================================================
	// "Choose 1 … in your Break Zone. Put it on top of your deck."
	// The choose header was recognised but this followup was not, so the whole
	// ability resolved to a "followup not yet implemented" log line and did nothing.
	// =========================================================================================


	// 26-077R Noctis. The Category filter has to reach the Break Zone selection, and all three
	// Character types must be eligible — "Character" is not just Forwards.
	@Test
	void noctisPutsChosenCategoryCharacterFromBreakZoneOnTopOfDeck() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubOwnBzHit(ctx);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Category XV Character in your Break Zone. Put it on top of your deck.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).selectCharactersFromBreakZone(
				eq(1), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				eq(true), eq(true), eq(true),              // Forwards, Backups, Monsters
				any(), any(), eq("XV"), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).putBreakZoneTargetOnTopOfDeck(hit);
	}

	// 3-118H Odin words the same followup as optional, so it must ask before acting.
	@Test
	void optionalPutOnTopOfDeckIsSkippedWhenDeclined() {
		GameContext ctx = mock(GameContext.class);
		stubOwnBzHit(ctx);
		when(ctx.promptYouMay(any())).thenReturn(false);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Card Name Odin in your Break Zone. You may put it on top of your deck.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).promptYouMay(any());
		verify(ctx, never()).putBreakZoneTargetOnTopOfDeck(any());
	}

	@Test
	void optionalPutOnTopOfDeckActsWhenAccepted() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubOwnBzHit(ctx);
		when(ctx.promptYouMay(any())).thenReturn(true);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Card Name Odin in your Break Zone. You may put it on top of your deck.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).putBreakZoneTargetOnTopOfDeck(hit);
	}

	// The mandatory form must not ask.
	@Test
	void mandatoryPutOnTopOfDeckDoesNotPrompt() {
		GameContext ctx = mock(GameContext.class);
		stubOwnBzHit(ctx);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Category XV Character in your Break Zone. Put it on top of your deck.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).promptYouMay(any());
	}

	// =========================================================================================
	// "Choose 1 … in your Break Zone. Put/Place it at the bottom of your deck."
	// The bottom-of-deck twin of the section above, unrecognised for the same reason: the
	// choose header matched but nothing claimed a followup naming "your deck" rather than
	// "its owner's deck", so the whole ability logged "followup not yet implemented".
	// 24-094C Corsair gates the same followup on a board condition, which routes it through
	// the "If you control N or more …" branch and so through parseTargetAction instead.
	// =========================================================================================

	// 11-123R Yunalesca. "Place" rather than "put", and the plain ungated form.
	@Test
	void yunalescaPlacesChosenBreakZoneSummonAtBottomOfDeck() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubOwnBzHit(ctx);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Summon in your Break Zone. Place it at the bottom of your deck.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).putBreakZoneTargetOnBottomOfDeck(hit);
		verify(ctx, never()).promptYouMay(any());
	}

	// 24-094C Corsair. The condition gates the burial, not the choosing: the card is picked
	// either way, so a Break Zone selection still happens when the board test fails.
	private static final String CORSAIR_TEXT =
			"choose 1 card in your Break Zone. If you control 4 or more Water Backups, "
			+ "put it at the bottom of your deck.";

	@Test
	void corsairBuriesChosenCardWhenWaterBackupCountIsMet() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubOwnBzHit(ctx);
		when(ctx.selfFieldCount("Water", false, true, false)).thenReturn(4);

		Consumer<GameContext> fn = ActionResolver.parse(CORSAIR_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).putBreakZoneTargetOnBottomOfDeck(hit);
	}

	@Test
	void corsairStillChoosesButDoesNotBuryBelowFourWaterBackups() {
		GameContext ctx = mock(GameContext.class);
		stubOwnBzHit(ctx);
		when(ctx.selfFieldCount("Water", false, true, false)).thenReturn(3);

		Consumer<GameContext> fn = ActionResolver.parse(CORSAIR_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).selectCharactersFromBreakZone(
				eq(1), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx, never()).putBreakZoneTargetOnBottomOfDeck(any());
	}

	// 15-065C Scholar pairs the same burial with a deck-to-Break-Zone mill in one "and" clause,
	// so the resolver's ". " sentence split never separates them and the second effect has to be
	// pulled out of the followup itself.
	private static final String SCHOLAR_TEXT =
			"choose up to 1 card in your Break Zone. Place it at the bottom of your deck "
			+ "and put the top card of your deck into the Break Zone.";

	@Test
	void scholarBuriesChosenCardAndThenMills() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubOwnBzHit(ctx);

		Consumer<GameContext> fn = ActionResolver.parse(SCHOLAR_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).putBreakZoneTargetOnBottomOfDeck(hit);
		order.verify(ctx).millCards(1);
	}

	// "Up to 1" permits choosing nothing — an empty Break Zone is the ordinary case for a Backup
	// played early. The mill is a second instruction of the same effect, not a consequence of the
	// burial ("when you do so" would be the conditional wording), so it still resolves.
	@Test
	void scholarStillMillsWhenNothingWasChosen() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(new ArrayList<>());

		Consumer<GameContext> fn = ActionResolver.parse(SCHOLAR_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).putBreakZoneTargetOnBottomOfDeck(any());
		verify(ctx).millCards(1);
	}

	// The compound branch is guarded on the trailing effect having a parser of its own. When it
	// does not, burying the card and dropping the rest would be a half-applied effect, so the
	// whole followup has to decline instead.
	@Test
	void compoundBurialWithAnUnparseableTailIsDeclinedRatherThanHalfApplied() {
		GameContext ctx = mock(GameContext.class);
		stubOwnBzHit(ctx);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose up to 1 card in your Break Zone. Place it at the bottom of your deck "
				+ "and whistle a merry tune.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).putBreakZoneTargetOnBottomOfDeck(any());
	}

	// =========================================================================================
	// 14-064R Kitone: "choose 1 Character. During this turn, it cannot attack or block, and it
	// cannot use action abilities."
	// Three restrictions in one sentence. The plain cannot-attack-or-block pattern wants a
	// trailing "this turn", so nothing claimed this text and the whole ability was a no-op.
	// =========================================================================================

	private static final String KITONE_TEXT =
			"choose 1 Character. During this turn, it cannot attack or block, "
			+ "and it cannot use action abilities.";

	@Test
	void kitoneLocksChosenForwardOutOfAttackingBlockingAndActionAbilities() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubChooseOneTarget(ctx);   // P2 Forward at index 0

		Consumer<GameContext> fn = ActionResolver.parse(KITONE_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).setTargetCannotAttackOrBlockThisTurn(hit);
		verify(ctx).setTargetCannotUseActionAbilitiesThisTurn(hit);
	}

	// "Character" reaches Backups and Monsters, where there is no Forward-row index to restrict.
	// Both halves go through the zone-agnostic setters, so neither depends on the target sitting
	// on the Forward row — and the row-indexed setters must not be reached at all.
	@Test
	void kitoneRestrictsABackupThroughTheZoneAgnosticSetters() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = new ForwardTarget(true, 2, ForwardTarget.CardZone.BACKUP);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(hit));

		Consumer<GameContext> fn = ActionResolver.parse(KITONE_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).setTargetCannotAttackOrBlockThisTurn(hit);
		verify(ctx).setTargetCannotUseActionAbilitiesThisTurn(hit);
		verify(ctx, never()).setP1ForwardCannotAttack(anyInt());
		verify(ctx, never()).setP1ForwardCannotBlock(anyInt());
	}

	// The case that motivated moving off slot indices: a Backup restricted while it is still a
	// Backup, which something later turns into a Forward for the turn. The restriction is on the
	// card, so becoming a legal blocker does not shake it off.
	@Test
	void aRestrictedBackupStillCannotBlockAfterItBecomesAForward() {
		MainWindow mw = new MainWindow();
		CardData golem = makeFieldAbilityCard("Golem", "Earth", "Backup", "");
		mw.gameState.getIdentity().put(golem, false);   // owned by P2
		mw.p2BackupCards[0]  = golem;
		mw.p2BackupStates[0] = CardState.ACTIVE;
		mw.p2BackupTempForwardPower.put(golem, 5000);   // something turned it into a Forward
		assertTrue(mw.p2BackupCanBlockAsForward(0), "a legal blocker before the restriction");

		mw.buildGameContext(false).setTargetCannotAttackOrBlockThisTurn(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP));

		assertFalse(mw.p2BackupCanBlockAsForward(0),
				"the restriction is on the card, so becoming a Forward does not shake it off");
		assertFalse(mw.p2BackupCanAttackAsForward(0), "and it covers the attack half too");
	}

	// The other half of instance keying: a restriction must not ride the card back onto the field.
	// The same CardData goes to the Break Zone and returns when replayed, so the departure hook
	// has to drop it or a broken-and-replayed Character would come back still restricted.
	@Test
	void aRestrictionIsDroppedWhenTheCardLeavesTheField() {
		MainWindow mw = new MainWindow();
		CardData zell = makeForward("Zell", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(zell, true);   // breakP1Forward routes the card by owner
		mw.placeCardInForwardZone(zell);
		mw.buildGameContext(true).setTargetCannotAttackOrBlockThisTurn(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		assertTrue(mw.p1CannotAttack.contains(zell));

		mw.breakP1Forward(0);

		assertFalse(mw.p1CannotAttack.contains(zell), "a card that left the field is a new object");
		assertFalse(mw.p1CannotBlock.contains(zell));
	}

	// The lock has to reach canActivateAbility, the one gate the ability menu and the AI share,
	// and it has to stop at action abilities — a Special is a separate kind of ability under
	// rule 6-1-1, which is the same line 14-045H Sin's field-wide lock draws.
	@Test
	void kitoneLockBlocksActionAbilitiesButNotSpecials() {
		MainWindow mw = new MainWindow();
		ActionAbility action  = CardData.parseActionAbilities("《Dull》: Draw 1 card.").get(0);
		ActionAbility special =
				CardData.parseActionAbilities("《S》《Dull》: Choose 1 Forward. Deal it 4000 damage.").get(0);
		assertTrue(special.isSpecial(), "test fixture must actually parse as a Special Ability");
		CardData victim = makeForward("Victim", "Earth", 3, 7000, List.of(action, special));
		mw.placeCardInForwardZone(victim);
		// A Special Ability is paid for by discarding a same-named card, so the hand needs one
		// before the special is usable for reasons that have nothing to do with Kitone.
		mw.gameState.getP1Hand().add(makeForward("Victim", "Earth", 3, 7000));

		assertTrue(mw.canActivateAbility(action, false, CardState.ACTIVE, 0, victim, true),
				"unrestricted to begin with");

		mw.cannotUseActionAbilitiesThisTurn.add(victim);
		assertFalse(mw.canActivateAbility(action, false, CardState.ACTIVE, 0, victim, true),
				"Kitone's lock covers action abilities");
		assertTrue(mw.canActivateAbility(special, false, CardState.ACTIVE, 0, victim, true),
				"Special Abilities are a different kind of ability and stay usable");

		// Turn scoping is not exercised here: it comes from clearing the set alongside the other
		// per-turn restriction sets in onNextPhase, and driving the real end phase from a test
		// starts the EDT timers the board settles on.
		mw.cannotUseActionAbilitiesThisTurn.clear();
		assertTrue(mw.canActivateAbility(action, false, CardState.ACTIVE, 0, victim, true),
				"clearing the set lifts the restriction");
	}

	// =========================================================================================
	// 8-147S Fordola: "choose 1 Backup you control. You may remove it from the game.
	// If you do so, Fordola gains +1000 power, Haste, First Strike and Brave.
	// (This effect does not end at the end of the turn.)"
	// The "You may" used to be ignored (the Backup was removed unconditionally) and the
	// payoff was dropped, because the permanent self-buff had no parser.
	// =========================================================================================

	private static final String FORDOLA_TEXT =
			"choose 1 Backup you control. You may remove it from the game. If you do so, Fordola "
			+ "gains +1000 power, Haste, First Strike and Brave. (This effect does not end at the end of the turn.)";

	private static final EnumSet<CardData.Trait> FORDOLA_TRAITS =
			EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE);

	/** Stubs a single own-Backup hit plus the progress flag the "If you do so" wrapper reads. */
	private static ForwardTarget stubOwnBackupHit(GameContext ctx, boolean accepts) {
		ForwardTarget hit = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(hit)));
		when(ctx.promptYouMay(any())).thenReturn(accepts);
		when(ctx.effectMadeProgress()).thenReturn(accepts);
		return hit;
	}

	@Test
	void fordolaRemovesTheBackupAndTakesThePermanentBuffWhenAccepted() {
		CardData fordola = makeForward("Fordola", "Lightning", 4, 8000);
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = stubOwnBackupHit(ctx, true);

		Consumer<GameContext> fn = ActionResolver.parse(FORDOLA_TEXT, fordola);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).removeTargetFromGame(hit);
		verify(ctx).boostSourceForwardPermanently(fordola, 1000, FORDOLA_TRAITS);
		// Permanent, not the end-of-turn primitive.
		verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
	}

	@Test
	void fordolaRemovesNothingAndSkipsTheBuffWhenDeclined() {
		CardData fordola = makeForward("Fordola", "Lightning", 4, 8000);
		GameContext ctx = mock(GameContext.class);
		stubOwnBackupHit(ctx, false);

		Consumer<GameContext> fn = ActionResolver.parse(FORDOLA_TEXT, fordola);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).promptYouMay(any());
		verify(ctx).markEffectFizzled();
		verify(ctx, never()).removeTargetFromGame(any());
		verify(ctx, never()).boostSourceForwardPermanently(any(), anyInt(), any());
	}

	// A "Remove it from the game" with no "You may" must still act without asking.
	@Test
	void mandatoryRemoveFromGameFollowupDoesNotPrompt() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget hit = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(hit)));

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Forward opponent controls. Remove it from the game.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).removeTargetFromGame(hit);
		verify(ctx, never()).promptYouMay(any());
	}

	// The parenthetical is the only thing separating the permanent buff from the
	// otherwise identically worded end-of-turn one.
	@Test
	void selfBuffRoutesToPermanentOnlyWithTheParenthetical() {
		CardData fordola = makeForward("Fordola", "Lightning", 4, 8000);

		GameContext perm = mock(GameContext.class);
		Consumer<GameContext> permFn = ActionResolver.parse(
				"Fordola gains +1000 power, Haste, First Strike and Brave. "
				+ "(This effect does not end at the end of the turn.)", fordola);
		assertNotNull(permFn);
		permFn.accept(perm);
		verify(perm).boostSourceForwardPermanently(fordola, 1000, FORDOLA_TRAITS);

		// Same wording ending "until the end of the turn" is a different effect and must not
		// reach the permanent primitive.
		GameContext eot = mock(GameContext.class);
		Consumer<GameContext> eotFn = ActionResolver.parse(
				"Fordola gains +1000 power, Haste, First Strike and Brave until the end of the turn.", fordola);
		if (eotFn != null) {
			eotFn.accept(eot);
			verify(eot, never()).boostSourceForwardPermanently(any(), anyInt(), any());
		}
	}

	// 20-078H Noctis: "put 1 Character you control into the Break Zone. When you do so, play
	// Noctis from the Break Zone onto the field dull. Noctis gains +2000 power. (…)"
	// Only the last sentence parses. The compound-sentence fallback drops what it cannot resolve,
	// which would hand Noctis the buff without paying the cost that gates it.
	@Test
	void compoundFallbackStopsAtAnUnresolvedDoSoConditional() {
		CardData noctis = makeForward("Noctis", "Light", 3, 7000);
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(
				"put 1 Character you control into the Break Zone. "
				+ "When you do so, play Noctis from the Break Zone onto the field dull. "
				+ "Noctis gains +2000 power. (This effect does not end at the end of the turn.)", noctis);

		// Better unparsed than silently granting the payoff of a step that never ran.
		if (fn != null) {
			fn.accept(ctx);
			verify(ctx, never()).boostSourceForwardPermanently(any(), anyInt(), any());
		}
	}

	// Sentences before the conditional are still composed — the guard truncates, it does not
	// discard the whole ability.
	@Test
	void compoundFallbackKeepsSentencesBeforeTheConditional() {
		CardData firion = makeForward("Firion", "Fire", 3, 7000);
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(
				"Draw 1 card. When you do so, some effect that does not parse at all.", firion);
		assertNotNull(fn, "the resolvable leading sentence must still fire");
		fn.accept(ctx);
		verify(ctx).drawCards(1);
	}

	// 11-037L Barthandelus: "choose up to 2 Forwards opponent controls. Deal each of them damage
	// equal to its power minus 2000." The damage-expression followup only accepted "deal it/them",
	// so the plural wording fell through to the choose chain's not-implemented warning.
	// The amount is per target, not one amount shared across them.
	@Test
	void barthandelusDamagesEachChosenForwardByItsOwnPower() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget big   = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget small = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(big, small)));
		when(ctx.effectiveTargetPower(big)).thenReturn(9000);
		when(ctx.effectiveTargetPower(small)).thenReturn(3000);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose up to 2 Forwards opponent controls. "
				+ "Deal each of them damage equal to its power minus 2000.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		// up to 2 (upTo=true), opponent's side only
		verify(ctx).selectCharacters(eq(2), eq(true), eq(true), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).damageTarget(big, 7000);
		verify(ctx).damageTarget(small, 1000);
	}

	// Power below the subtrahend must floor at 0 rather than healing the Forward.
	@Test
	void powerMinusDamageFloorsAtZero() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget weak = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(weak)));
		when(ctx.effectiveTargetPower(weak)).thenReturn(1000);

		Consumer<GameContext> fn = ActionResolver.parse(
				"choose up to 2 Forwards opponent controls. "
				+ "Deal each of them damage equal to its power minus 2000.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).damageTarget(weak, 0);
	}

	// 28-046C Zidane: "reveal the top 5 cards of your deck. Add 1 card of cost 2 or less among
	// them to your hand and return the other cards to the bottom of your deck in any order."
	// The reveal-top-N family required a card type, so the untyped cost-only form did not parse.
	@Test
	void zidaneAddsAnyCardOfCostTwoOrLessFromTheRevealedFive() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"reveal the top 5 cards of your deck. Add 1 card of cost 2 or less among them "
				+ "to your hand and return the other cards to the bottom of your deck in any order.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		// No type/job/category/name filter — cost alone selects. reveal 5, add up to 1, cost <= 2.
		verify(ctx).revealTopAddUpToMatchingRestBottom(5, 1, null, null, null, null, 2, null, null, true);
	}

	// The typed forms keep their filter — the untyped arm must not swallow them.
	@Test
	void typedRevealTopNStillPassesItsTypeFilter() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"reveal the top 5 cards of your deck. Add 1 Character of cost 2 or less among them "
				+ "to your hand and return the other cards to the bottom of your deck in any order.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		verify(ctx).revealTopAddUpToMatchingRestBottom(5, 1, null, null, null, "Character", 2,
				null, null, true);
	}

	// A bare "Add 1 card among them" restricts nothing and belongs to the later, more general
	// parser. This one must not claim it, or that parser is shadowed.
	@Test
	void untypedRevealTopNWithoutACostClauseIsNotClaimedHere() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"reveal the top 5 cards of your deck. Add 1 card among them to your hand "
				+ "and return the other cards to the bottom of your deck in any order.", null);
		assertNotNull(fn);
		fn.accept(ctx);
		// Whatever handles it, it must not be the cost-filtered reveal-top-N path.
		verify(ctx, never()).revealTopAddUpToMatchingRestBottom(anyInt(), anyInt(),
				any(), any(), any(), any(), eq(2));
	}

	// =========================================================================================
	// 20-107H Urianger: "if 1 or more of your cards have been removed from the game,
	// you may search for 1 Category XIV Forward and add it to your hand."
	// The search parsed but the gate did not, so it searched unconditionally.
	// =========================================================================================

	private static final String URIANGER_TEXT =
			"if 1 or more of your cards have been removed from the game, "
			+ "you may search for 1 Category XIV Forward and add it to your hand.";

	@Test
	void uriangerDoesNotSearchWithAnEmptyRemovedFromGameZone() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		// countSelfRfgCards is a default method, so a plain mock would stub it out and never
		// reach the per-owner counts. Call it for real — the isP1 routing is what is under test.
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(any(), any())).thenReturn(0);

		Consumer<GameContext> fn = ActionResolver.parse(URIANGER_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
	}

	@Test
	void uriangerSearchesOnceAnyOwnedCardIsRemovedFromTheGame() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.promptYouMay(any())).thenReturn(true);   // the search is optional; accept it
		when(ctx.isP1()).thenReturn(true);
		// countSelfRfgCards is a default method, so a plain mock would stub it out and never
		// reach the per-owner counts. Call it for real — the isP1 routing is what is under test.
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(any(), any())).thenReturn(1);

		Consumer<GameContext> fn = ActionResolver.parse(URIANGER_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).searchDeckForCard(eq(true), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), eq("XIV"), any(), any(), any(), eq("hand"), eq(1),
				anyBoolean(), any());
	}

	// The zone is the ability user's own — the opponent filling theirs must not satisfy it.
	@Test
	void uriangerIgnoresTheOpponentsRemovedFromGameZone() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		// countSelfRfgCards is a default method, so a plain mock would stub it out and never
		// reach the per-owner counts. Call it for real — the isP1 routing is what is under test.
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(any(), any())).thenReturn(0);
		when(ctx.countP2RfgCards(any(), any())).thenReturn(5);

		Consumer<GameContext> fn = ActionResolver.parse(URIANGER_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
	}

	// As P2 the same text must read P2's zone, not P1's.
	@Test
	void selfRfgGateReadsTheAbilityUsersOwnZoneAsP2() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(false);
		// countSelfRfgCards is a default method, so a plain mock would stub it out and never
		// reach the per-owner counts. Call it for real — the isP1 routing is what is under test.
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(any(), any())).thenReturn(9);
		when(ctx.countP2RfgCards(any(), any())).thenReturn(0);

		Consumer<GameContext> fn = ActionResolver.parse(URIANGER_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
	}

	// 28-022L states the same gate with a threshold and a Job restriction, which must reach the count.
	@Test
	void selfRfgGateAppliesItsJobFilterAndThreshold() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		// countSelfRfgCards is a default method, so a plain mock would stub it out and never
		// reach the per-owner counts. Call it for real — the isP1 routing is what is under test.
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(null, "Remnant")).thenReturn(1);   // one short of the threshold

		Consumer<GameContext> fn = ActionResolver.parse(
				"if you have 2 or more Job Remnant you own removed from the game, "
				+ "your opponent discards 2 cards.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).countP1RfgCards(null, "Remnant");
		verify(ctx, never()).forceOpponentDiscard(anyInt());
	}

	// =========================================================================================
	// "You may search …" — searching is a public event that opponents' abilities react to
	// (5-130R Tonberry, 13-034H Remedi, 25-111H The Emperor), so declining has to mean the
	// search never happened, not that it happened and found nothing.
	// =========================================================================================

	private static void verifyNoSearch(GameContext ctx) {
		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
	}

	@Test
	void decliningAnOptionalSearchPerformsNoSearchAtAll() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.promptYouMay(any())).thenReturn(false);

		Consumer<GameContext> fn = ActionResolver.parse(
				"you may search for 1 Category XIV Forward and add it to your hand.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).promptYouMay(any());
		verifyNoSearch(ctx);
		verify(ctx).markEffectFizzled();
	}

	// The prompt must come BEFORE the search, or the opponent's search triggers have already
	// fired by the time the player is asked.
	@Test
	void optionalSearchAsksBeforeItSearches() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.promptYouMay(any())).thenReturn(true);

		Consumer<GameContext> fn = ActionResolver.parse(
				"you may search for 1 Category XIV Forward and add it to your hand.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).promptYouMay(any());
		order.verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
	}

	// A search with no "you may" is mandatory and must not ask.
	@Test
	void mandatorySearchDoesNotPrompt() {
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(
				"search for 1 Category XIV Forward and add it to your hand.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).promptYouMay(any());
		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), eq("XIV"), any(), any(), any(), eq("hand"), eq(1),
				anyBoolean(), any());
	}

	// Urianger gates on the RFG zone first: a failed condition must not even offer the search.
	@Test
	void uriangerDoesNotOfferTheSearchWhenItsConditionFails() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(any(), any())).thenReturn(0);

		Consumer<GameContext> fn = ActionResolver.parse(URIANGER_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).promptYouMay(any());
		verifyNoSearch(ctx);
	}

	// …and when it holds, the player still gets the choice.
	@Test
	void uriangerOffersTheSearchOnceItsConditionHolds() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(any(), any())).thenReturn(1);
		when(ctx.promptYouMay(any())).thenReturn(false);

		Consumer<GameContext> fn = ActionResolver.parse(URIANGER_TEXT, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).promptYouMay(any());
		verifyNoSearch(ctx);
	}

	// =========================================================================================
	// Searches whose filter comes off the card the player just chose:
	//   23-130H Luso    — "…search for 1 Job Standard Unit of the same Element as the chosen
	//                      Character and add it to your hand."
	//   12-106R Relm    — "…search for 1 Character with the same name and add it to your hand."
	//   23-078C Alisaie — same, choosing from the Break Zone instead of the field.
	//
	// None of these filters is written in the text. Before this followup existed, ChooseCharacter's
	// generic dispatch matched the trailing "add it to your hand" and returned the chosen Character
	// to hand — the wrong zone, the wrong card, and no search at all.
	// =========================================================================================

	private static final String LUSO_TEXT =
			"choose 1 Character you control. You may search for 1 Job Standard Unit "
			+ "of the same Element as the chosen Character and add it to your hand.";
	private static final String RELM_TEXT =
			"choose 1 Character without 《Multicard》 other than Relm. "
			+ "You may search for 1 Character with the same name and add it to your hand.";
	private static final String ALISAIE_TEXT =
			"choose 1 Character without 《Multicard》 in your Break Zone. "
			+ "You may search for 1 Character with the same name and add it to your hand.";

	/**
	 * Resolves a choose-then-search effect with {@code chosenCard} as the card the player picks.
	 * {@code fromBreakZone} routes the pick through the Break Zone accessor, as Alisaie needs.
	 */
	private static GameContext resolveChooseThenSearch(String text, CardData source,
			CardData chosenCard, boolean fromBreakZone, boolean acceptSearch) {
		Consumer<GameContext> fn = ActionResolver.parse(text, source);
		assertNotNull(fn, "choose-then-search effect should parse");
		ForwardTarget chosen = new ForwardTarget(true, 0,
				fromBreakZone ? ForwardTarget.CardZone.BREAK_ZONE : ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));
		when(ctx.targetCard(chosen)).thenReturn(chosenCard);
		when(ctx.p1BreakZoneCard(0)).thenReturn(chosenCard);
		when(ctx.promptYouMay(any())).thenReturn(acceptSearch);
		fn.accept(ctx);
		return ctx;
	}

	private static GameContext resolveLuso(CardData chosenCard, boolean acceptSearch) {
		return resolveChooseThenSearch(LUSO_TEXT, makeForward("Luso", "Light", 5, 5000),
				chosenCard, false, acceptSearch);
	}

	@Test
	void lusoSearchesForAStandardUnitOfTheChosenCharactersElement() {
		GameContext ctx = resolveLuso(makeForward("Shantotto", "Lightning", 3, 7000), true);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), eq("Standard Unit"), any(), eq("Lightning"),
				any(), any(), eq("hand"), eq(1), anyBoolean(), any());
	}

	// A Character with two Elements is each of them, so either satisfies "of the same Element as".
	@Test
	void lusoAcceptsEitherElementOfAMultiElementCharacter() {
		GameContext ctx = resolveLuso(makeForward("Y'shtola", "Water/Wind", 4, 7000), true);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), eq("Water|Wind"),
				any(), any(), eq("hand"), eq(1), anyBoolean(), any());
	}

	// The choose is mandatory but the search is not: declining must leave the deck unsearched,
	// since opponents' abilities react to the act of searching.
	@Test
	void lusoDoesNotSearchWhenThePlayerDeclines() {
		GameContext ctx = resolveLuso(makeForward("Shantotto", "Lightning", 3, 7000), false);

		verify(ctx).promptYouMay(any());
		verifyNoSearch(ctx);
	}

	// The chosen Character stays where it is — the trailing "add it to your hand" belongs to the
	// searched card, not to the target.
	@Test
	void lusoDoesNotReturnTheChosenCharacterToHand() {
		GameContext ctx = resolveLuso(makeForward("Shantotto", "Lightning", 3, 7000), true);

		verify(ctx, never()).addTargetToHand(any());
	}

	// Relm copies the chosen Character's name, not its Element.
	@Test
	void relmSearchesForACardSharingTheChosenCharactersName() {
		GameContext ctx = resolveChooseThenSearch(RELM_TEXT, makeForward("Relm", "Wind", 3, 5000),
				makeForward("Shantotto", "Lightning", 3, 7000), false, true);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), eq("Shantotto"), any(), any(), isNull(),
				any(), any(), eq("hand"), eq(1), anyBoolean(), any());
	}

	// Alisaie chooses from the Break Zone, where targetCard() cannot reach — the card has to be
	// read through the Break Zone accessor instead.
	@Test
	void alisaieReadsTheChosenNameFromTheBreakZone() {
		GameContext ctx = resolveChooseThenSearch(ALISAIE_TEXT, makeForward("Alisaie", "Fire", 2, 5000),
				makeForward("Shantotto", "Lightning", 3, 7000), true, true);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), eq("Shantotto"), any(), any(), isNull(),
				any(), any(), eq("hand"), eq(1), anyBoolean(), any());
	}

	@Test
	void chooseThenSearchIsAttributedToItsOwnFollowup() {
		assertEquals("ChooseCharacter / SearchMatchingChosen",
				ActionResolver.fullDescription(LUSO_TEXT, makeForward("Luso", "Light", 5, 5000)));
		assertEquals("ChooseCharacter / SearchMatchingChosen",
				ActionResolver.fullDescription(RELM_TEXT, makeForward("Relm", "Wind", 3, 5000)));
		assertEquals("ChooseCharacter / SearchMatchingChosen",
				ActionResolver.fullDescription(ALISAIE_TEXT, makeForward("Alisaie", "Fire", 2, 5000)));
	}

	// =========================================================================================
	// Searching is a public event. 5-130R Tonberry, 13-034H Remedi and 25-111H The Emperor
	// all watch for it; none of them parsed a single auto ability before.
	// =========================================================================================

	@Test
	void opponentSearchTriggerIsRecognisedInAllThreePrintings() {
		// "searches for 1 or more cards" (Tonberry, Remedi) and the "for"-less Emperor wording.
		List<AutoAbility> tonberry = CardData.parseAutoAbilities(
				"When a Character opponent controls searches for 1 or more cards, "
				+ "put Tonberry into the Break Zone. If you do so, break that Character.");
		assertEquals(1, tonberry.size());
		assertEquals("opponent searches", tonberry.get(0).trigger());
		assertEquals("a Character opponent controls", tonberry.get(0).triggerCard());

		List<AutoAbility> remedi = CardData.parseAutoAbilities(
				"When your opponent searches for 1 or more cards, "
				+ "your opponent discards 1 card from their hand.");
		assertEquals(1, remedi.size());
		assertEquals("opponent searches", remedi.get(0).trigger());
		assertEquals("your opponent", remedi.get(0).triggerCard());

		List<AutoAbility> emperor = CardData.parseAutoAbilities(
				"When your opponent searches 1 or more cards, draw 1 card.");
		assertEquals(1, emperor.size());
		assertEquals("opponent searches", emperor.get(0).trigger());
	}

	// A second "When …" trigger after a search trigger must start its own ability rather than
	// being swallowed into the search ability's effect text.
	@Test
	void aTriggerFollowingASearchTriggerStartsItsOwnAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When your opponent searches 1 or more cards, draw 1 card. "
				+ "When Someone enters the field, draw 1 card.");
		assertEquals(2, autos.size(), "the search effect must end where the next trigger begins");
		assertEquals("opponent searches", autos.get(0).trigger());
		assertEquals("draw 1 card.", autos.get(0).effectText().trim());
	}

	// Tonberry sacrifices itself first and only then breaks the searcher, which the trigger
	// supplies as a preloaded target ("that Character").
	@Test
	void tonberryBreaksTheSearchingCharacterAfterSacrificingItself() {
		CardData tonberry = makeForward("Tonberry", "Dark", 2, 3000);
		GameContext ctx = mock(GameContext.class);
		ForwardTarget searcher = new ForwardTarget(false, 2, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(new ArrayList<>(List.of(searcher)));
		when(ctx.effectMadeProgress()).thenReturn(true);

		Consumer<GameContext> fn = ActionResolver.parse(
				"put Tonberry into the Break Zone. If you do so, break that Character.", tonberry);
		assertNotNull(fn);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).putSourceIntoBreakZone(tonberry);
		order.verify(ctx).breakTarget(searcher);
	}

	// If Tonberry could not be put into the Break Zone, the searcher survives.
	@Test
	void tonberryDoesNotBreakTheSearcherIfItCouldNotSacrificeItself() {
		CardData tonberry = makeForward("Tonberry", "Dark", 2, 3000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets())
				.thenReturn(new ArrayList<>(List.of(new ForwardTarget(false, 2, ForwardTarget.CardZone.FORWARD))));
		when(ctx.effectMadeProgress()).thenReturn(false);

		Consumer<GameContext> fn = ActionResolver.parse(
				"put Tonberry into the Break Zone. If you do so, break that Character.", tonberry);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).breakTarget(any());
	}

	// With nothing preloaded the action has no target and must do nothing rather than guess.
	@Test
	void demonstrativeBreakDoesNothingWithoutAPreloadedTarget() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		Consumer<GameContext> fn = ActionResolver.parse("break that Character.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx, never()).breakTarget(any());
	}

	// "When you do so, break that Forward" (20-102L) binds to a card named earlier in its own
	// ability, not to a trigger's card. The anchored demonstrative must not claim it.
	@Test
	void demonstrativeBreakDoesNotClaimADoSoFollowup() {
		assertNotNull(ActionResolverState.tryParseTriggeredTargetAction("break that Character.", 0),
				"the bare demonstrative is the form Tonberry needs");
		assertNull(ActionResolverState.tryParseTriggeredTargetAction("When you do so, break that Forward.", 0),
				"a do-so followup binds to a card named earlier, not to the trigger's card");
		assertNull(ActionResolverState.tryParseTriggeredTargetAction("break it.", 0),
				"the ambiguous pronoun form stays out — see TRIGGERED_TARGET_ACTION_BARE");
		// Breaktouch's own wording. DamageResolver keys its dedicated break path off this
		// predicate, so admitting the Forward form here would divert Breaktouch.
		assertNull(ActionResolverState.tryParseTriggeredTargetAction("break that Forward.", 0),
				"\"that Forward\" is Breaktouch and must keep the damage path");
	}

	// =========================================================================================
	// "discards … due to your Summons or abilities" (an 11-card family) and
	// "1 or more cards are added to your opponent's hand from the Break Zone".
	// =========================================================================================

	@Test
	void discardByEffectTriggerAcceptsEveryPrintedWording() {
		// count and "from their hand" both vary across printings
		for (String text : List.of(
				"When your opponent discards a card from their hand due to your Summons or abilities, draw 1 card.",
				"When your opponent discards 1 or more cards from their hand due to your Summons or abilities, draw 1 card.",
				"When your opponent discards 1 or more cards due to your Summons or abilities, draw 1 card.",
				"When your opponent discards a card from his/her hand due to your Summons or abilities, draw 1 card.")) {
			List<AutoAbility> autos = CardData.parseAutoAbilities(text);
			assertEquals(1, autos.size(), text);
			// "1 or more" is one event per effect, so it carries its own name.
			assertEquals(text.contains("1 or more") ? "opponent discards by effect (1 or more)" : "opponent discards by effect",
					autos.get(0).trigger(), text);
		}
	}

	// 27-036L Locke watches Characters and Summons separately, so the discarded type has to
	// reach the trigger label — otherwise both of its abilities fire on any discard.
	@Test
	void discardByEffectTriggerSeparatesCharacterAndSummonWatchers() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When your opponent discards 1 or more Characters due to your Summons or abilities, "
				+ "choose 1 Character. Dull it and Freeze it.[[br]]"
				+ "When your opponent discards 1 or more Summons due to your Summons or abilities, draw 1 card.");
		assertEquals(2, autos.size());
		assertEquals("opponent discards character by effect (1 or more)", autos.get(0).trigger());
		assertEquals("opponent discards summon by effect (1 or more)",    autos.get(1).trigger());
	}

	// The cause clause always says "Summons", so classifying on the whole trigger would read
	// every one of these as watching for a discarded Summon.
	@Test
	void discardByEffectClassifiesOnWhatWasDiscardedNotOnTheCause() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When your opponent discards 1 or more cards due to your Summons or abilities, draw 1 card.");
		assertEquals(1, autos.size());
		assertEquals("opponent discards by effect (1 or more)", autos.get(0).trigger(),
				"\"due to your Summons\" names the cause, not the discarded card");
	}

	// 13-034H Remedi's second ability is optional and once per turn; both must survive.
	@Test
	void remediSecondAbilityKeepsItsOptionalAndOncePerTurnFlags() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When your opponent discards a card from their hand due to your Summons or abilities, "
				+ "you may search for 1 Card Name Cid Randell and add it to your hand. "
				+ "This effect will trigger only once per turn.");
		assertEquals(1, autos.size());
		assertEquals("opponent discards by effect", autos.get(0).trigger());
		assertTrue(autos.get(0).youMay(),      "the search is optional");
		assertTrue(autos.get(0).oncePerTurn(), "and limited to once per turn");
	}

	// 25-111H The Emperor: both of its triggers, and neither swallowing the other's text.
	@Test
	void emperorParsesBothSalvageAndSearchTriggers() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When 1 or more cards are added to your opponent's hand from the Break Zone, draw 1 card.[[br]]"
				+ "When your opponent searches 1 or more cards, draw 1 card.");
		assertEquals(2, autos.size());
		assertEquals("opponent salvages from break zone", autos.get(0).trigger());
		assertEquals("opponent searches", autos.get(1).trigger());
	}

	// "added to your opponent's hand from the Break Zone" contains "Break Zone", which the
	// put-into-break-zone branch would otherwise claim.
	@Test
	void salvageTriggerIsNotMistakenForPutIntoBreakZone() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When 1 or more cards are added to your opponent's hand from the Break Zone, draw 1 card.");
		assertEquals(1, autos.size());
		assertNotEquals("put into break zone", autos.get(0).trigger());
		assertEquals("opponent salvages from break zone", autos.get(0).trigger());
	}

	// 24-006C Clive states two Jobs. meetsJobFilter reads bar-separated names, so the printed
	// "Job Eikon or Job Dominant" has to be rewritten or the condition can never be satisfied.
	@Test
	void selfRfgGateNormalisesADisjunctiveJobList() {
		CardData clive = makeForward("Clive", "Fire", 5, 9000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.countSelfRfgCards(any(), any())).thenCallRealMethod();
		when(ctx.countP1RfgCards(null, "Eikon|Dominant")).thenReturn(1);

		Consumer<GameContext> fn = ActionResolver.parse(
				"If any Job Eikon or Job Dominant you own are removed from the game, "
				+ "Clive gains +4000 power and Brave.", clive);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).countP1RfgCards(null, "Eikon|Dominant");
		verify(ctx).boostSourceForward(eq(clive), eq(4000), any());
	}

	// 17-091L Exdeath's gate counts BOTH players' removed-from-game zones. The new owner-scoped
	// gate must not claim it — the two wordings mean different things and read different zones.
	@Test
	void combinedRfgGateStillCountsBothPlayersZones() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.countRemovedFromGame()).thenReturn(5);   // below the threshold

		Consumer<GameContext> fn = ActionResolver.parse(
				"If there are 20 or more cards removed from the game, "
				+ "your opponent selects 1 Character they control. Remove it from the game.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).countRemovedFromGame();
		verify(ctx, never()).countSelfRfgCards(any(), any());
	}

	// The permanent buff belongs to the source card only — a different card's name must not match.
	@Test
	void permanentSelfBuffRejectsAnotherCardsName() {
		CardData other = makeForward("Vincent", "Dark", 5, 9000);
		assertNull(ActionResolver.parse(
				"Fordola gains +1000 power, Haste, First Strike and Brave. "
				+ "(This effect does not end at the end of the turn.)", other));
	}

	// =========================================================================================
	// Emet-Selch (12-024H): "When Emet-Selch is chosen by your opponent's Summons or abilities,
	// remove Emet-Selch from the game. If you do so, play Emet-Selch onto the field at the end of
	// the turn."
	//
	// The subject names the card itself, so only the copy actually chosen may react. Dispatch used
	// to fire every "chosen by opponent's Summon or ability" ability across the chosen player's
	// whole field without consulting the subject, so targeting any friendly Character removed
	// Emet-Selch. The subject-driven cards ("a Forward you control") must keep firing field-wide.
	// =========================================================================================

	private static final String EMET_SELCH_TEXT =
			"When Emet-Selch is chosen by your opponent's Summons or abilities, "
			+ "remove Emet-Selch from the game. "
			+ "If you do so, play Emet-Selch onto the field at the end of the turn.";

	@Test
	void emetSelchDoesNotReactToAnotherFriendlyForwardBeingChosen() {
		MainWindow mw = new MainWindow();
		CardData emet = makeAutoAbilityForward("Emet-Selch", "Ice", 9000, EMET_SELCH_TEXT);
		CardData ally = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, emet);
		placeP1Forward(mw, ally);

		// The opponent's ability chooses Ally. Emet-Selch's subject names itself, so it sees nothing.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(true, List.of(ally));

		assertTrue(mw.p1ForwardCards.contains(emet),
				"Emet-Selch must stay put when a different Forward is the chosen card");
	}

	@Test
	void emetSelchReactsWhenItIsItselfChosen() {
		MainWindow mw = new MainWindow();
		CardData emet = makeAutoAbilityForward("Emet-Selch", "Ice", 9000, EMET_SELCH_TEXT);
		CardData ally = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, emet);
		placeP1Forward(mw, ally);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(true, List.of(emet));

		assertFalse(mw.p1ForwardCards.contains(emet),
				"Emet-Selch is the chosen card — it removes itself from the game");
		assertTrue(mw.p1ForwardCards.contains(ally), "the untargeted Forward is unaffected");
	}

	@Test
	void filterSubjectChosenTriggerStillFiresForAnyMatchingForward() {
		// Tama (18-059R) shape: "a Forward you control" is a filter, not a self-reference, so the
		// watcher reacts to any of its controller's Forwards being chosen — including another card.
		String text = "When a Forward you control is chosen by your opponent's Summon or ability, "
				+ "draw 1 card.";
		MainWindow mw = new MainWindow();
		mw.gameState.initializeDeck(List.of(makeForward("Deck Card", "Ice", 2, 5000)), List.of());
		mw.gameState.getP1Hand().clear();

		CardData watcher = makeAutoAbilityForward("Tama", "Ice", 7000, text);
		CardData ally    = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, watcher);
		placeP1Forward(mw, ally);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(true, List.of(ally));

		assertEquals(1, mw.gameState.getP1Hand().size(),
				"a filter subject is satisfied by any matching Forward, not just the watcher itself");
	}

	// =========================================================================================
	// "When [subject] is chosen by your opponent's ability, …" — the ability-only chosen-by family:
	// 20-117L Yuna, 24-090L Leon, 26-039H Star Sibyl, 27-021C Ilmatalle, and 26-003R / 29-001R
	// Ifrit (XVI), who joins it to being blocked in one sentence.
	//
	// None of the five produced an AutoAbility at all. AUTO_ABILITY_PATTERN's only chosen-by arm
	// requires a literal "Summon" ("…by your opponent's Summons or abilities"), and there was no
	// arm for Ifrit's compound either — "is blocked" satisfies the prefix and then fails on the
	// comma, so the sentence went unread. That is fail-closed and therefore invisible: CardProbe
	// and the characterization corpus both enumerate parsed ability objects, so text that dies at
	// trigger extraction has no record to report `parse=false` against.
	//
	// Two traps in the normalizer, both of which would have read these cards as stronger than they
	// print:
	//   - "chosen" + "abilit" already mapped to "chosen by opponent's summon or ability", which
	//     would have fired these on Summons. A Summon's effect is not an ability — the same line
	//     DamageResolver draws for the damage shields worded this way.
	//   - Ifrit's raw trigger contains both "block" and "is blocked", so the "blocks or is blocked"
	//     branch claimed it and the chosen-by half vanished.
	//
	// The dispatch needed no new walk: triggerChosenByOpponentEvent already matches subjects by
	// identity or filter. It only needed the ability-only entry point and the Summon guard at the
	// firing site.
	// =========================================================================================

	private static final String IFRIT_XVI_PING =
			"When Ifrit (XVI) is blocked or chosen by your opponent's ability, "
			+ "Ifrit (XVI) deals your opponent 1 point of damage.";
	private static final String STAR_SIBYL_TEXT =
			"When a Forward you control is chosen by your opponent's ability, your opponent "
			+ "discards 1 card. This effect will trigger only once per turn.";
	private static final String LEON_DEFECTS =
			"When Leon is chosen by your opponent's ability, your opponent gains control of Leon.";

	@Test
	void abilityOnlyChosenByTriggersAreNotWidenedToSummons() {
		// The whole point of the new canonical trigger: these cards say "ability", not "Summon".
		for (String text : List.of(STAR_SIBYL_TEXT, LEON_DEFECTS,
				"When Ilmatalle is chosen by your opponent's ability, your opponent discards 1 card.")) {
			AutoAbility aa = CardData.parseAutoAbilities(text).get(0);
			assertEquals("chosen by opponent's ability", aa.trigger(), text);
		}
		// The Summon-naming sibling is untouched and still takes the broad trigger.
		assertEquals("chosen by opponent's summon or ability",
				CardData.parseAutoAbilities(EMET_SELCH_TEXT).get(0).trigger());
	}

	@Test
	void ifritsCompoundTriggerKeepsBothHalves() {
		AutoAbility aa = CardData.parseAutoAbilities(IFRIT_XVI_PING).get(0);
		assertEquals("is blocked or chosen by opponent's ability", aa.trigger(),
				"filed as \"blocks or is blocked\", the chosen-by half would be lost silently");
		assertEquals("Ifrit (XVI)", aa.triggerCard());
		assertNotNull(ActionResolver.parse(aa.effectText(), makeIfritXvi()), "and the ping resolves");
	}

	@Test
	void theFiendsAbilityOnlyPrintingIsNoLongerWidened() {
		// 20-114L The Fiend states the per-turn limit up front, so it comes through the
		// "During each turn, when … for the first time in that turn" pass rather than the general
		// one. That pass deliberately widened an ability-only text to the Summon-or-ability
		// trigger, because no ability-only dispatch existed to send it to.
		//
		// The golden file cannot catch this: it records the effect's parse, and only the *trigger*
		// changed.
		String text = "During each turn, when The Fiend is chosen by your opponent's ability for "
				+ "the first time in that turn, cancel its effect.";
		AutoAbility aa = CardData.parseAutoAbilities(text).get(0);
		assertEquals("chosen by opponent's ability", aa.trigger());
		assertTrue(aa.oncePerTurn(), "\"for the first time in that turn\" is still the per-turn limit");
	}

	@Test
	void ifritPingsWhenBlockedAndWhenChosenByAnAbility() {
		MainWindow mw = chosenByBoard();
		CardData ifrit = makeAutoAbilityForward("Ifrit (XVI)", "Fire", 10000, IFRIT_XVI_PING);
		placeP1Forward(mw, ifrit);

		// Fired by being blocked, the compound trigger takes the ordinary combat route: it is pushed
		// to the Stack, and a P1 entry auto-resolves there because the CPU holds priority.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(ifrit, true);
		assertEquals(1, mw.gameState.getP2DamageZone().size(), "the combat half of the trigger");

		// Fired by the selection, the same ability resolves inline instead — the chooser is already
		// resolving, so stacking would invert the rules order the chosen-by family exists to keep.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentAbility(true, List.of(ifrit));
		assertEquals(2, mw.gameState.getP2DamageZone().size(), "the targeting half of the trigger");
	}

	@Test
	void ifritDoesNotPingWhenChosenByASummon() {
		MainWindow mw = chosenByBoard();
		CardData ifrit = makeAutoAbilityForward("Ifrit (XVI)", "Fire", 10000, IFRIT_XVI_PING);
		placeP1Forward(mw, ifrit);

		// A Summon's effect is not an ability, so the broad walk must leave this card alone.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(true, List.of(ifrit));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummon(true, List.of(ifrit));

		assertEquals(0, mw.gameState.getP2DamageZone().size(),
				"Ifrit prints \"ability\" — a Summon choosing him is not that event");
	}

	@Test
	void starSibylWatchesEveryFriendlyForwardButOnlyOncePerTurn() {
		MainWindow mw = chosenByBoard();
		CardData sibyl = makeAutoAbilityForward("Star Sibyl", "Ice", 5000, STAR_SIBYL_TEXT);
		CardData ally  = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, sibyl);
		placeP1Forward(mw, ally);
		mw.gameState.getP2Hand().clear();
		mw.gameState.getP2Hand().add(makeForward("Held", "Ice", 2, 5000));
		mw.gameState.getP2Hand().add(makeForward("Held 2", "Ice", 2, 5000));

		// "a Forward you control" is a filter, so another Forward being chosen satisfies it.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentAbility(true, List.of(ally));
		assertEquals(1, mw.gameState.getP2Hand().size(), "the filter subject fires on the ally");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentAbility(true, List.of(ally));
		assertEquals(1, mw.gameState.getP2Hand().size(), "and only once in the turn");
	}

	@Test
	void leonChangesSidesWhenAnOpponentsAbilityChoosesHim() {
		MainWindow mw = chosenByBoard();
		CardData leon = makeAutoAbilityForward("Leon", "Lightning", 3000, LEON_DEFECTS);
		placeP1Forward(mw, leon);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentAbility(true, List.of(leon));

		assertFalse(mw.p1ForwardCards.contains(leon), "Leon leaves his controller's field");
		assertTrue(mw.p2ForwardCards.contains(leon), "and arrives on the opponent's");
	}

	// =========================================================================================
	// Rydia (15-083L): "《0》: Cast 1 Summon of cost equal to or less than the number of Growth
	// Counters placed on Rydia from your hand without paying the cost. You can only use this
	// ability once per turn."
	//
	// The cost ceiling is not a literal, and is not known until the ability is activated, so it
	// travels the same xValue channel a printed "X" does: the ability carries counterScaleName
	// "Growth", the activation path reads that counter off the source card into xValue, and the
	// effect uses it as the cap. The counter itself comes from Rydia's own enters-field trigger,
	// so the two abilities have to agree on the counter's name for either to be worth anything.
	// =========================================================================================

	private static final String RYDIA_TEXT =
			"If Rydia is dealt damage by your opponent's Summons or abilities, the damage becomes 0 instead.[[br]]   "
			+ "When Rydia or a Category IV Character enters your field, place 2 Growth Counters on Rydia.[[br]]   "
			+ "《0》: Cast 1 Summon of cost equal to or less than the number of Growth Counters placed on Rydia "
			+ "from your hand without paying the cost. You can only use this ability once per turn.";

	private static CardData makeRydia() {
		return new CardData(null, "Rydia", "Earth", 2, 5000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(RYDIA_TEXT), CardData.parseAutoAbilities(RYDIA_TEXT),
				CardData.parseFieldAbilities(RYDIA_TEXT, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Summoner", "IV", null, RYDIA_TEXT);
	}

	@Test
	void rydiaActionAbilityCostsNothingAndScalesOffGrowthCounters() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(RYDIA_TEXT);
		assertEquals(1, abilities.size(), "only the 《0》 segment is an action ability");
		ActionAbility ab = abilities.get(0);
		assertTrue(ab.cpCost().isEmpty(), "《0》 is a real ability with no CP cost");
		assertFalse(ab.requiresDull(), "no 《Dull》 in the cost");
		assertTrue(ab.oncePerTurn(), "\"only once per turn\" gates re-activation");
		assertFalse(ab.hasXCost(), "the ceiling comes from counters, not from CP paid as X");
		assertEquals("Growth", ab.counterScaleName(),
				"activation must read Growth Counters off Rydia into xValue");
	}

	@Test
	void rydiaCastsASummonCappedAtItsGrowthCounterCount() {
		CardData rydia = makeRydia();
		String effect = rydia.actionAbilities().get(0).effectText();
		assertEquals("CastSummonFromHandFree", ActionResolver.matchedPatternName(effect, rydia));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(effect, rydia, 4).accept(ctx);
		verify(ctx).castSummonFromHandFree(4, false, null);

		// With no counters placed the cap is 0, not "any cost" — the absent-cost-clause reading
		// of this pattern would let Rydia cast anything in hand for free on turn one.
		GameContext noCounters = mock(GameContext.class);
		ActionResolver.parse(effect, rydia, 0).accept(noCounters);
		verify(noCounters).castSummonFromHandFree(0, false, null);
	}

	@Test
	void rydiaEnterFieldTriggerPlacesTheCountersHerActionAbilityReads() {
		MainWindow mw = new MainWindow();
		CardData rydia = makeRydia();
		placeP1Forward(mw, rydia);
		assertEquals(2, mw.gameState.getCounters(rydia, "Growth"),
				"Rydia's own entry satisfies the first half of the trigger's subject");

		placeP1Forward(mw, makeCategoryForward("Edge", "Earth", "IV"));
		assertEquals(4, mw.gameState.getCounters(rydia, "Growth"),
				"any Category IV Character entering adds 2 more");

		placeP1Forward(mw, makeCategoryForward("Vaan", "Wind", "XII"));
		assertEquals(4, mw.gameState.getCounters(rydia, "Growth"),
				"a Character of another Category does not feed Growth Counters");

		assertEquals("Growth", rydia.actionAbilities().get(0).counterScaleName(),
				"the action ability reads the counter name this trigger writes");
	}

	// =========================================================================================
	// Mog (XIII-2) (5-153S): "《Dull》: Choose 1 Card Name Serah or Card Name Noel. It gains
	// First Strike or Brave until the end of the turn."
	//
	// The only card in the corpus that offers a *choice* of trait rather than granting a fixed
	// set, so the followup has to be read as a disjunction — "First Strike and Brave" would be
	// two grants, "First Strike or Brave" is one grant the player picks. The pick happens after
	// the target is chosen, which is the printed order and also the useful one: which trait helps
	// depends on which Character got picked.
	// =========================================================================================

	private static final String MOG_XIII2_TEXT =
			"《Dull》: Choose 1 Card Name Serah or Card Name Noel. "
			+ "It gains First Strike or Brave until the end of the turn.";

	private static CardData makeMogXiii2() {
		return new CardData(null, "Mog (XIII-2)", "Ice", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(MOG_XIII2_TEXT), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Moogle", "XIII", null, MOG_XIII2_TEXT);
	}

	/** Stubs the target picker to return {@code chosen} and the option prompt to answer {@code pick}. */
	private static GameContext mogContext(ForwardTarget chosen, String pick) {
		GameContext ctx = mock(GameContext.class);
		// Unstubbed this returns an empty list, which selectTargets treats as a real preloaded
		// selection and the whole effect silently no-ops.
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
			.thenReturn(new ArrayList<>(List.of(chosen)));
		when(ctx.selectOption(any(), any())).thenReturn(pick);
		return ctx;
	}

	@Test
	void mogTraitChoiceAbilityIsFullyDescribed() {
		CardData mog = makeMogXiii2();
		List<ActionAbility> abilities = mog.actionAbilities();
		assertEquals(1, abilities.size());
		assertTrue(abilities.get(0).requiresDull(), "《Dull》 is the whole cost");

		String effect = abilities.get(0).effectText();
		// The description chain used to report "ChooseCharacter / ?" — the choice followup
		// resolved but had no name, so the ability read as only partially understood.
		assertEquals("ChooseCharacter / KeywordGrantChoice",
				ActionResolver.fullDescription(effect, mog));
	}

	@Test
	void mogOffersOnlySerahAndNoelThenAsksWhichTrait() {
		CardData mog = makeMogXiii2();
		ForwardTarget serah = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mogContext(serah, "Brave");

		ActionResolver.parse(mog.actionAbilities().get(0).effectText(), mog).accept(ctx);

		// Eligibility is a name filter over both printed names, not "any Forward".
		verify(ctx).selectCharacters(eq(1), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), eq("Serah|Noel"), any(), any(), anyBoolean(), any(), anyBoolean());

		ArgumentCaptor<String[]> choices = ArgumentCaptor.forClass(String[].class);
		verify(ctx).selectOption(any(), choices.capture());
		assertArrayEquals(new String[]{"First Strike", "Brave"}, choices.getValue(),
				"both traits are offered, each as its own option");

		// The target is settled before the trait is asked for — the printed order.
		InOrder order = inOrder(ctx);
		order.verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		order.verify(ctx).selectOption(any(), any());
		order.verify(ctx).boostTarget(eq(serah), eq(0), any());
	}

	@Test
	void mogGrantsWhicheverTraitWasPicked() {
		CardData mog = makeMogXiii2();
		String effect = mog.actionAbilities().get(0).effectText();
		ForwardTarget noel = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);

		GameContext brave = mogContext(noel, "Brave");
		ActionResolver.parse(effect, mog).accept(brave);
		verify(brave).boostTarget(noel, 0, EnumSet.of(CardData.Trait.BRAVE));

		GameContext firstStrike = mogContext(noel, "First Strike");
		ActionResolver.parse(effect, mog).accept(firstStrike);
		verify(firstStrike).boostTarget(noel, 0, EnumSet.of(CardData.Trait.FIRST_STRIKE));

		// Dismissing the picker still resolves the grant — the ability is already on the stack,
		// and the first printed trait is the standing default.
		GameContext dismissed = mogContext(noel, null);
		ActionResolver.parse(effect, mog).accept(dismissed);
		verify(dismissed).boostTarget(noel, 0, EnumSet.of(CardData.Trait.FIRST_STRIKE));
	}

	// =========================================================================================
	// Target redirection — Faris 21-114L and Edge 15-045H.
	//
	// Faris: "《0》: Choose 1 Summon or ability that is choosing only Faris. You may choose
	//        another Water Forward you control to become the new target (…)."
	// Edge:  "《0》: Choose 1 Summon or ability that is choosing only 1 Wind Forward you control.
	//        The Summon or ability is now choosing Edge instead, if possible."
	//
	// Mirror images: Faris is eligible on entries pointed at *her* and sends them elsewhere;
	// Edge is eligible on entries pointed at his side and pulls them onto *himself*. Both act on
	// an entry already on the Stack, which is why the redirect rewrites StackEntry rather than
	// doing anything at resolution time.
	// =========================================================================================

	private static final String EDGE_REDIRECT =
			"Choose 1 Summon or ability that is choosing only 1 Wind Forward you control. "
			+ "The Summon or ability is now choosing Edge instead, if possible.";

	private static CardData makeEdge() {
		return makeForward("Edge", "Wind", 2, 5000, CardData.parseActionAbilities("《0》: " + EDGE_REDIRECT));
	}

	@Test
	void eachRedirectSpecIsAnchoredToItsOwnCardsName() {
		TargetRedirect faris = ActionResolver.targetRedirect(FARIS_REDIRECT, makeFaris());
		assertNotNull(faris);
		assertTrue(faris.eligibleOnSourceItself(), "eligible on entries choosing Faris herself");
		assertEquals("Water", faris.newTargetElement());
		assertFalse(faris.toSource());
		assertTrue(faris.optional(), "\"You may choose\" — declining is legal");

		TargetRedirect edge = ActionResolver.targetRedirect(EDGE_REDIRECT, makeEdge());
		assertNotNull(edge);
		assertEquals("Wind", edge.eligibleElement());
		assertTrue(edge.toSource(), "the entry ends up choosing Edge");
		assertNull(edge.newTargetElement(), "no player pick — the destination is fixed");

		// The card named in the text has to *be* the source. Otherwise a future card quoting
		// this wording would redirect onto a permanent its own text never mentions.
		assertNull(ActionResolver.targetRedirect(FARIS_REDIRECT, makeForward("Lenna", "Water", 4, 8000)));
		assertNull(ActionResolver.targetRedirect(EDGE_REDIRECT, makeForward("Rydia", "Wind", 2, 5000)));
	}

	@Test
	void edgeIsEligibleOnlyForEntriesChoosingExactlyOneOfYourWindForwards() {
		MainWindow mw = new MainWindow();
		CardData edge   = makeEdge();
		CardData yuffie = makeForward("Yuffie", "Wind", 3, 7000);
		CardData vivi    = makeForward("Vivi", "Fire", 3, 7000);
		placeP1Forward(mw, edge);    // P1 idx 0
		placeP1Forward(mw, yuffie);  // P1 idx 1
		placeP1Forward(mw, vivi);    // P1 idx 2
		mw.placeP2CardInForwardZone(makeForward("Shantotto", "Wind", 3, 7000)); // P2 idx 0

		CardData summon = makeForward("Ramuh", "Wind", 3, 0);
		Predicate<StackEntry> eligible =
				mw.redirectEligibility(ActionResolver.targetRedirect(EDGE_REDIRECT, edge), edge, true);

		assertTrue(eligible.test(summonChoosing(summon, false, fwd(true, 1))),
				"an opponent's Summon choosing your Wind Forward is the whole point");
		assertFalse(eligible.test(summonChoosing(summon, false, fwd(true, 2))),
				"a Fire Forward is not a Wind Forward");
		assertFalse(eligible.test(summonChoosing(summon, false, fwd(false, 0))),
				"a Wind Forward the opponent controls is not one you control");
		assertFalse(eligible.test(summonChoosing(summon, false, fwd(true, 1), fwd(true, 2))),
				"\"choosing only 1\" excludes an entry choosing two");
		assertFalse(eligible.test(new StackEntry(summon, null, false)),
				"an entry that chose nothing has no target to move");
	}

	@Test
	void edgePullsTheChosenTargetOntoHimself() {
		MainWindow mw = new MainWindow();
		CardData edge   = makeEdge();
		CardData yuffie = makeForward("Yuffie", "Wind", 3, 7000);
		placeP1Forward(mw, edge);    // P1 idx 0
		placeP1Forward(mw, yuffie);  // P1 idx 1

		StackEntry entry = summonChoosing(makeForward("Ramuh", "Wind", 3, 0), false, fwd(true, 1));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(edge.actionAbilities().get(0).effectText(), edge)
				.accept(mw.buildGameContext(true));

		assertEquals(1, mw.gameState.getStack().size(), "the entry still resolves — this is not a cancel");
		assertEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"Ramuh is now choosing Edge instead of Yuffie");
	}

	@Test
	void edgeDoesNothingWhenHeIsNotAValidChoice() {
		MainWindow mw = new MainWindow();
		CardData edge   = makeEdge();
		CardData yuffie = makeForward("Yuffie", "Wind", 3, 7000);
		placeP1Forward(mw, edge);
		placeP1Forward(mw, yuffie);
		// "if possible" — Edge is shielded from the opponent's Summons, so he cannot be chosen.
		mw.cannotBeChosenBySummons.add(edge);

		StackEntry entry = summonChoosing(makeForward("Ramuh", "Wind", 3, 0), false, fwd(true, 1));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(edge.actionAbilities().get(0).effectText(), edge)
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(fwd(true, 1)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"the Summon keeps its original target");
	}

	@Test
	void farisPushesTheEffectOntoAnotherWaterForwardSheControls() {
		MainWindow mw = new MainWindow();
		// Run this from P2's side: the human's pick is a modal dialog, while the AI path takes
		// the first legal candidate and exercises the same eligibility and rewrite code.
		CardData faris = makeFaris();
		mw.placeP2CardInForwardZone(faris);                                  // P2 idx 0
		mw.placeP2CardInForwardZone(makeForward("Syldra", "Fire", 3, 7000)); // P2 idx 1 — wrong Element
		mw.placeP2CardInForwardZone(makeForward("Lenna", "Water", 3, 7000)); // P2 idx 2

		StackEntry entry = summonChoosing(makeForward("Shiva", "Ice", 2, 0), true, fwd(false, 0));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(faris.actionAbilities().get(0).effectText(), faris)
				.accept(mw.buildGameContext(false));

		assertEquals(List.of(fwd(false, 2)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"Shiva now chooses Lenna — Faris herself is excluded by \"another\", Syldra by Element");
	}

	@Test
	void aPendingCancellationSurvivesTheRedirectRewrite() {
		MainWindow mw = new MainWindow();
		CardData edge = makeEdge();
		placeP1Forward(mw, edge);
		placeP1Forward(mw, makeForward("Yuffie", "Wind", 3, 7000));

		StackEntry entry = summonChoosing(makeForward("Ramuh", "Wind", 3, 0), false, fwd(true, 1));
		mw.gameState.pushStack(entry);
		mw.cancelledStackEntries.add(entry);

		mw.redirectStackEntryTargets(entry, List.of(fwd(true, 0)));

		StackEntry updated = mw.gameState.getStack().get(0);
		assertNotSame(entry, updated, "StackEntry is a record, so the redirect substitutes a copy");
		assertTrue(mw.cancelledStackEntries.contains(updated),
				"the cancellation has to move to the copy or the entry quietly un-cancels");
		assertFalse(mw.cancelledStackEntries.contains(entry), "and must not linger on the stale instance");
	}

	private static final String CALBRENA_REDIRECT =
			"choose 1 ability that is choosing only 1 Character either player controls. "
			+ "The ability is now choosing Calbrena instead, if possible.";
	private static final String WICKED_MASK_REDIRECT =
			"choose 1 Summon that is choosing only 1 Character in any zone. You may choose another "
			+ "Character to become the new target (The newly chosen Character must be a valid choice).";
	private static final String AEMO_REDIRECT =
			"Choose 1 auto-ability or action ability that has only one target. You may choose "
			+ "another target to become the new target (The newly chosen target must be a valid choice).";

	@Test
	void theWholeRedirectFamilyIsRecognised() {
		assertNotNull(ActionResolver.targetRedirect(CALBRENA_REDIRECT, makeForward("Calbrena", "Ice", 3, 7000)));
		assertNotNull(ActionResolver.targetRedirect(WICKED_MASK_REDIRECT, makeForward("Wicked Mask", "Ice", 3, 6000)));
		// Aemo names no card, so any source will do — its eligibility is "has only one target".
		TargetRedirect aemo = ActionResolver.targetRedirect(AEMO_REDIRECT, makeForward("Aemo", "Water", 2, 0));
		assertNotNull(aemo);

		// Entry kind is the axis that separates the two free-pick cards.
		assertEquals(TargetRedirect.EntryKind.ABILITY, aemo.entryKind(), "Aemo cannot touch Summons");
		assertEquals(TargetRedirect.EntryKind.SUMMON,
				ActionResolver.targetRedirect(WICKED_MASK_REDIRECT, makeForward("Wicked Mask", "Ice", 3, 6000)).entryKind(),
				"Wicked Mask only touches Summons");
		assertEquals(TargetRedirect.EntryKind.ABILITY,
				ActionResolver.targetRedirect(CALBRENA_REDIRECT, makeForward("Calbrena", "Ice", 3, 7000)).entryKind());

		// Calbrena still has to name itself, like Edge does.
		assertNull(ActionResolver.targetRedirect(CALBRENA_REDIRECT, makeForward("Cid", "Ice", 3, 7000)));
	}

	@Test
	void entryKindDecidesWhichStackEntriesEachCardCanTouch() {
		MainWindow mw = new MainWindow();
		CardData calbrena = makeForward("Calbrena", "Ice", 3, 7000);
		CardData victim   = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, calbrena); // P1 idx 0
		placeP1Forward(mw, victim);   // P1 idx 1
		mw.placeP2CardInForwardZone(makeForward("Golbez", "Dark", 4, 8000)); // P2 idx 0

		CardData other = makeForward("Other", "Ice", 3, 0);
		Predicate<StackEntry> calbrenaCan = mw.redirectEligibility(
				ActionResolver.targetRedirect(CALBRENA_REDIRECT, calbrena), calbrena, true);
		Predicate<StackEntry> maskCan = mw.redirectEligibility(
				ActionResolver.targetRedirect(WICKED_MASK_REDIRECT, makeForward("Wicked Mask", "Ice", 3, 6000)),
				calbrena, true);

		assertTrue(calbrenaCan.test(abilityChoosing(other, false, fwd(true, 1))),
				"Calbrena redirects abilities");
		assertFalse(calbrenaCan.test(summonChoosing(other, false, fwd(true, 1))),
				"but never a Summon — its text says \"ability\"");
		assertTrue(maskCan.test(summonChoosing(other, false, fwd(true, 1))),
				"Wicked Mask redirects Summons");
		assertFalse(maskCan.test(abilityChoosing(other, false, fwd(true, 1))),
				"but never an ability");

		// Calbrena's pool is "either player controls" — a Break Zone selection is not on a field.
		assertTrue(calbrenaCan.test(abilityChoosing(other, false, fwd(false, 0))),
				"a Character the opponent controls still counts");
		assertFalse(calbrenaCan.test(new StackEntry(other, null, null, false, 0, false,
				List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE)), false, false, 0, 0)),
				"\"either player controls\" excludes a Break Zone target");
	}

	@Test
	void calbrenaPullsAnAbilityOntoHerself() {
		MainWindow mw = new MainWindow();
		CardData calbrena = makeForward("Calbrena", "Ice", 3, 7000);
		placeP1Forward(mw, calbrena);                            // P1 idx 0
		placeP1Forward(mw, makeForward("Ally", "Ice", 3, 7000));  // P1 idx 1

		StackEntry entry = abilityChoosing(makeForward("Sephiroth", "Dark", 5, 9000), false, fwd(true, 1));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(CALBRENA_REDIRECT, calbrena).accept(mw.buildGameContext(true));

		assertEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"the ability now points at Calbrena");
	}

	@Test
	void aemoCanPushAnAbilityOntoTheOpponentsOwnCharacter() {
		MainWindow mw = new MainWindow();
		CardData aemo = makeForward("Aemo", "Water", 2, 5000);
		// Driven from P2's side so the pick resolves without the modal chooser; the AI takes the
		// first legal candidate, which is P1's Forward at index 0.
		mw.placeP2CardInForwardZone(aemo);
		placeP1Forward(mw, makeForward("Zidane", "Wind", 2, 5000)); // P1 idx 0
		mw.placeP2CardInForwardZone(makeForward("Kuja", "Dark", 4, 8000)); // P2 idx 1 — currently chosen

		StackEntry entry = abilityChoosing(makeForward("Bahamut", "Fire", 5, 9000), true, fwd(false, 1));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(AEMO_REDIRECT, aemo).accept(mw.buildGameContext(false));

		List<ForwardTarget> after = mw.gameState.getStack().get(0).preSelectedTargets();
		assertEquals(List.of(fwd(true, 0)), after,
				"\"another target\" reaches either field — the pool is not limited to your own side");
	}

	@Test
	void aemoLeavesAnEntryAloneWhenNoOtherTargetIsAValidChoice() {
		MainWindow mw = new MainWindow();
		CardData aemo = makeForward("Aemo", "Water", 2, 5000);
		CardData kuja = makeForward("Kuja", "Dark", 4, 8000);
		mw.placeP2CardInForwardZone(aemo); // P2 idx 0
		mw.placeP2CardInForwardZone(kuja); // P2 idx 1
		placeP1Forward(mw, makeForward("Zidane", "Wind", 2, 5000)); // P1 idx 0 — currently chosen

		// The entry is P1's own ability, so P1's field offers nothing but the card it already
		// chose. Shielding P2's two Characters from the opponent's abilities empties the pool.
		mw.cannotBeChosenByAbilities.add(aemo);
		mw.cannotBeChosenByAbilities.add(kuja);

		StackEntry entry = abilityChoosing(makeForward("Bahamut", "Fire", 5, 9000), true, fwd(true, 0));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(AEMO_REDIRECT, aemo).accept(mw.buildGameContext(false));

		assertEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"no valid replacement — the entry keeps its original target");
	}

	@Test
	void protectionOnlyBlocksARedirectOntoTheEntryOwnersOpponent() {
		MainWindow mw = new MainWindow();
		CardData aemo     = makeForward("Aemo", "Water", 2, 5000);
		CardData ownShield = makeForward("Warded", "Wind", 2, 5000);
		mw.placeP2CardInForwardZone(aemo);                          // P2 idx 0
		placeP1Forward(mw, ownShield);                              // P1 idx 0
		placeP1Forward(mw, makeForward("Zidane", "Wind", 2, 5000));  // P1 idx 1 — currently chosen
		// "Cannot be chosen by your opponent's abilities" does not stop its own controller's
		// ability, so P1's own ability may still be pointed at it.
		mw.cannotBeChosenByAbilities.add(ownShield);

		StackEntry entry = abilityChoosing(makeForward("Bahamut", "Fire", 5, 9000), true, fwd(true, 1));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(AEMO_REDIRECT, aemo).accept(mw.buildGameContext(false));

		assertEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"the shield is against the opponent's abilities, and this ability is its controller's own");
	}

	// =========================================================================================
	// Targets are chosen when an effect goes on the Stack, not when it resolves.
	//
	// This is the rule the whole redirect family depends on: "choose 1 Summon that is choosing
	// only X" can only mean anything if a Summon on the Stack has already chosen. Action
	// abilities always worked this way; Summons and auto-abilities used to choose at resolution,
	// which left Wicked Mask inert and Faris/Edge unable to catch the Summons they exist for.
	// =========================================================================================


	@Test
	void aCastSummonRecordsItsTargetOnTheStackEntry() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Zidane", "Wind", 2, 5000)); // P1 idx 0 — the only Forward

		castSummon(mw, makeSummon("Shiva", "Ice", 2,
				"Choose 1 Forward. Deal it 7000 damage."));

		List<ForwardTarget> chosen = mw.gameState.getStack().get(0).preSelectedTargets();
		assertNotNull(chosen, "a Summon that chooses has to record the choice, or nothing can respond to it");
		assertEquals(List.of(fwd(true, 0)), chosen);
	}

	@Test
	void aSummonThatChoosesNothingUpFrontStoresNoTargets() {
		MainWindow mw = new MainWindow();
		castSummon(mw, makeSummon("Cure", "Water", 1, "Draw 1 card."));
		assertNull(mw.gameState.getStack().get(0).preSelectedTargets(),
				"nothing to choose means nothing preloaded — resolution behaves exactly as before");
	}

	@Test
	void edgeRedirectsASummonThatWasActuallyCast() {
		MainWindow mw = new MainWindow();
		CardData edge = makeEdge();
		placeP1Forward(mw, edge);                                   // P1 idx 0, cost 2
		placeP1Forward(mw, makeForward("Yuffie", "Wind", 3, 7000)); // P1 idx 1, cost 3

		// Cost-restricted so the cast's own choice is deterministic: only Yuffie qualifies.
		castSummon(mw, makeSummon("Ramuh", "Wind", 3,
				"Choose 1 Forward of cost 3 or more. Deal it 7000 damage."));
		assertEquals(List.of(fwd(true, 1)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"the Summon chose Yuffie as it was cast");

		ActionResolver.parse(edge.actionAbilities().get(0).effectText(), edge)
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"Edge pulls a genuinely cast Summon onto himself — the case that was unreachable "
				+ "while Summons chose at resolution time");
	}

	@Test
	void wickedMaskCanRedirectACastSummon() {
		MainWindow mw = new MainWindow();
		CardData mask = makeForward("Wicked Mask", "Ice", 3, 6000);
		mw.placeP2CardInForwardZone(mask);                          // P2 idx 0
		mw.placeP2CardInForwardZone(makeForward("Kuja", "Dark", 4, 8000)); // P2 idx 1
		placeP1Forward(mw, makeForward("Zidane", "Wind", 2, 5000)); // P1 idx 0 — the cast's target

		castSummon(mw, makeSummon("Shiva", "Ice", 2,
				"Choose 1 Forward. Deal it 7000 damage."));
		assertEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets());

		// Driven from P2's side so the pick resolves without the modal chooser.
		ActionResolver.parse(WICKED_MASK_REDIRECT, mask).accept(mw.buildGameContext(false));

		assertNotEquals(List.of(fwd(true, 0)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"Wicked Mask only ever touches Summons, so it was completely inert before this");
	}

	// =========================================================================================
	// A "when this is chosen by your opponent's Summons or abilities" trigger resolves BEFORE the
	// effect that chose it — under the rules it goes on the Stack above that effect.
	//
	// The engine cannot express that once the chooser is already resolving: a selection made
	// mid-resolution happens with the chooser off the Stack and about to act on what it picked, so
	// a stacked trigger resolves *after* it. Emet-Selch (12-024H) was dealt its lethal damage and
	// broken before the removal that should have made that damage fizzle ever ran. The whole
	// family therefore resolves inline, and the selection is re-anchored afterwards: a
	// ForwardTarget is a position, and the zone list closes up behind a card that just left.
	// =========================================================================================

	/** P2's ability chooses {@code maxCount} of P1's Forwards — the AI side, so no modal chooser. */
	private static List<ForwardTarget> opponentChoosesP1Forwards(MainWindow mw, int maxCount) {
		return mw.buildGameContext(false).selectCharacters(maxCount, false, true, false, null, null,
				-1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
	}

	@Test
	void aChosenTriggerResolvesInsteadOfWaitingOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData emet = makeAutoAbilityForward("Emet-Selch", "Ice", 9000, EMET_SELCH_TEXT);
		mw.placeP2CardInForwardZone(emet);
		mw.gameState.getIdentity().put(emet, false);

		// Fired for P2's side: a P2-owned entry is one the Stack overlay never auto-resolves, so
		// anything that reached the Stack here would still be sitting on it, unresolved.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(false, List.of(emet));

		assertTrue(mw.gameState.getStack().isEmpty(),
				"the trigger has to resolve now, not queue up behind the effect that chose");
		assertFalse(mw.p2ForwardCards.contains(emet),
				"Emet-Selch removes itself from the game as it is chosen");
	}

	@Test
	void aSelectionDropsTheCardThatLeftInResponseToBeingChosen() {
		MainWindow mw = new MainWindow();
		CardData emet = makeAutoAbilityForward("Emet-Selch", "Ice", 9000, EMET_SELCH_TEXT);
		placeP1Forward(mw, emet);                                   // P1 idx 0 — the only Forward

		assertEquals(List.of(), opponentChoosesP1Forwards(mw, 1),
				"the only chosen card left the field, so the effect has nothing left to act on — "
				+ "which is what makes its lethal damage fizzle");
		assertFalse(mw.p1ForwardCards.contains(emet), "and it warped away rather than being broken");
	}

	@Test
	void aSurvivingSelectionFollowsItsCardPastTheGapLeftBehind() {
		MainWindow mw = new MainWindow();
		CardData emet   = makeAutoAbilityForward("Emet-Selch", "Ice", 9000, EMET_SELCH_TEXT);
		CardData sephir = makeForward("Sephiroth", "Dark", 5, 9000);
		placeP1Forward(mw, emet);                                   // P1 idx 0
		placeP1Forward(mw, sephir);                                 // P1 idx 1

		// Both are chosen; Emet-Selch leaves, closing the gap Sephiroth then slides into.
		assertEquals(List.of(fwd(true, 0)), opponentChoosesP1Forwards(mw, 2),
				"Sephiroth is still chosen, now at index 0 — index 1 would point past the row, and "
				+ "keeping Emet-Selch's index 0 would land the damage meant for it on Sephiroth");
	}

	// =========================================================================================
	// Tidus (1-163L) — "Blitz Ace" 《S》《Water》《Water》: "Until the end of the turn Tidus gains
	// Brave. Tidus can attack as many times as your points of damage this turn."
	//
	// Two independent sentences, so they parse as two standalone effects and compose. The second
	// is a multi-attack permission whose size is read off the damage zone when the ability
	// resolves — a resolved special ability grants a fixed permission, not one that keeps pace
	// with damage taken later in the turn.
	// =========================================================================================

	private static final String BLITZ_ACE =
			"Until the end of the turn Tidus gains Brave. "
			+ "Tidus can attack as many times as your points of damage this turn.";

	@Test
	void blitzAceComposesItsTwoIndependentSentences() {
		CardData tidus = makeForward("Tidus", "Water", 4, 7000);
		assertEquals("SelfBoostUntilEot + SelfAttacksPerOwnDamage",
				ActionResolver.fullDescription(BLITZ_ACE, tidus));

		// The subject has to be the source in both halves — the sentences name Tidus, and a
		// grant that silently applied to whoever activated it would be a different card.
		CardData wakka = makeForward("Wakka", "Water", 3, 7000);
		assertNull(ActionResolver.parse(BLITZ_ACE, wakka));
	}

	@Test
	void blitzAceGrantsBraveAndOneAttackPerPointOfDamage() {
		MainWindow mw = new MainWindow();
		CardData tidus = makeForward("Tidus", "Water", 4, 7000);
		placeP1Forward(mw, tidus);
		dealP1Damage(mw, 3);

		ActionResolver.parse(BLITZ_ACE, tidus).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardTempTraits.get(0).contains(CardData.Trait.BRAVE), "gains Brave");
		assertEquals(3, mw.attacksAllowed(tidus), "3 points of damage — 3 attacks");
	}

	@Test
	void blitzAceFixesTheAttackCountWhenItResolves() {
		MainWindow mw = new MainWindow();
		CardData tidus = makeForward("Tidus", "Water", 4, 7000);
		placeP1Forward(mw, tidus);
		dealP1Damage(mw, 2);

		ActionResolver.parse(BLITZ_ACE, tidus).accept(mw.buildGameContext(true));
		assertEquals(2, mw.attacksAllowed(tidus));

		// Damage taken after the ability resolved does not enlarge a permission already granted.
		dealP1Damage(mw, 3);
		assertEquals(2, mw.attacksAllowed(tidus),
				"the permission was sized when it resolved, not re-read on each attack");
	}

	@Test
	void blitzAceOnAnUndamagedPlayerStillLeavesTidusHisNormalAttack() {
		MainWindow mw = new MainWindow();
		CardData tidus = makeForward("Tidus", "Water", 4, 7000);
		placeP1Forward(mw, tidus);

		ActionResolver.parse(BLITZ_ACE, tidus).accept(mw.buildGameContext(true));

		// A permission of 0 cannot take away the one attack every Forward has: the granted count
		// is the stronger of the two, never a cap.
		assertEquals(1, mw.attacksAllowed(tidus), "no damage — no extra attacks, but not zero either");
		assertTrue(mw.p1ForwardTempTraits.get(0).contains(CardData.Trait.BRAVE),
				"the Brave half does not depend on the damage count");
	}

	/** A bare hand card carrying only the two fields the reveal-hand filters read. */
	private static CardData handCard(String type, int cost) {
		return new CardData(null, "X", "Fire", cost, 7000, type, false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	private static CardData cardOfType(String type) { return handCard(type, 3); }

	private static CardData cardOfCost(int cost)    { return handCard("Forward", cost); }

	// =========================================================================================
	// Element-qualified Job/Category field grants: "The Ice Job Standard Unit Forwards you
	// control gain +2000 power." (3-040C DGS Trooper 1st Class). FIELD_GRANT_PATTERN carried a
	// Job/Category filter but no element, and FIELD_GRANT_BARE_PATTERN carried an element but no
	// Job/Category — so a text needing both fell between them and produced no grant at all. The
	// two filters stack: a card must clear both to be boosted.
	// =========================================================================================

	private static final String DGS_TROOPER_GRANT =
			"The Ice Job Standard Unit Forwards you control gain +2000 power.";

	@Test
	void elementQualifiedJobGrantCapturesBothFilters() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(DGS_TROOPER_GRANT, "Forward");

		assertEquals(1, grants.size(), "the grant must parse — it used to fall between two patterns");
		FieldPowerGrant g = grants.get(0);
		assertEquals("Ice", g.elementFilter(), "the element prefix is captured, not discarded");
		assertEquals("Standard Unit", g.jobFilter(), "the Job filter survives the added element prefix");
		assertTrue(g.inclForwards(), "Forwards are the target type");
		assertFalse(g.inclBackups(), "Backups are not");
		assertEquals(2000, g.powerBonus());
	}

	@Test
	void elementQualifiedJobGrantRequiresBothFilters() {
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, DGS_TROOPER_GRANT);

		placeP1Forward(mw, makeJobCard("Trooper",  "Ice",  "Forward", "Standard Unit")); // idx 0
		placeP1Forward(mw, makeJobCard("Burner",   "Fire", "Forward", "Standard Unit")); // idx 1
		placeP1Forward(mw, makeJobCard("Iceblade", "Ice",  "Forward", "Dragoon"));       // idx 2

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Ice and Standard Unit — both filters hold");
		assertEquals(7000, mw.effectiveP1ForwardPower(1), "right Job, wrong Element — no boost");
		assertEquals(7000, mw.effectiveP1ForwardPower(2), "right Element, wrong Job — no boost");
	}

	@Test
	void aJobGrantWithNoElementPrefixStillMatchesEveryElement() {
		// Regression on the widening: the element group is optional, so the unqualified form must
		// keep granting across elements rather than picking one up from the surrounding text.
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, "The Job Standard Unit Forwards you control gain +2000 power.");

		placeP1Forward(mw, makeJobCard("Trooper", "Ice",  "Forward", "Standard Unit"));
		placeP1Forward(mw, makeJobCard("Burner",  "Fire", "Forward", "Standard Unit"));

		assertNull(CardData.parseFieldPowerGrants(
						"The Job Standard Unit Forwards you control gain +2000 power.", "Forward")
					.get(0).elementFilter(),
				"no element prefix means no element filter");
		assertEquals(9000, mw.effectiveP1ForwardPower(0));
		assertEquals(9000, mw.effectiveP1ForwardPower(1), "an unqualified Job grant is element-blind");
	}

	@Test
	void aJobNameBeginningWithAnElementWordIsNotClippedByThePrefix() {
		// The element group sits ahead of the "Job" keyword, so it can only ever consume a word
		// before it — a Job whose own name starts with an element stays intact.
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(
				"The Job Ice Warrior Forwards you control gain +1000 power.", "Forward");

		assertEquals(1, grants.size());
		assertEquals("Ice Warrior", grants.get(0).jobFilter(), "the Job name keeps its leading element word");
		assertNull(grants.get(0).elementFilter(), "and nothing was lifted out of it into the element filter");
	}

	// =========================================================================================
	// "The Card Name Serah you control cannot be chosen by your opponent's Summons or abilities."
	// (10-097R Noel, 19-134S Mog (XIII-2); siblings protect Sazh, Balthier and Madam Edel) — a
	// permanent targeting immunity handed to a *named* card with no "If you control" condition.
	// The engine's continuous immunity check reads IfControlBoost, so this is stored as one with
	// an empty conditions list — the same shape the unconditional "cannot be blocked" grant
	// already uses — rather than a second immunity mechanism the targeting code would have to
	// consult separately.
	// =========================================================================================

	private static final String NOEL_SERAH_SHIELD =
			"The Card Name Serah you control cannot be chosen by your opponent's Summons or abilities.";

	/** One ability-scoped selection of a single Forward on the opponent's side, driven by P2 (the AI). */
	private static List<ForwardTarget> p2ChoosesOneOpposingForward(MainWindow mw) {
		return mw.buildGameContext(false).selectCharacters(
				1, false, true, false, null, null, -1, null, -1, null,
				true, false, false, null, null, null, null, false, null, false);
	}

	/** The same selection aimed at P2's own Forwards — the side the effect's controller owns. */
	private static List<ForwardTarget> p2ChoosesOneOfItsOwnForwards(MainWindow mw) {
		return mw.buildGameContext(false).selectCharacters(
				1, false, false, true, null, null, -1, null, -1, null,
				true, false, false, null, null, null, null, false, null, false);
	}

	@Test
	void namedCannotBeChosenGrantParsesAsAnUnconditionalIcb() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(NOEL_SERAH_SHIELD, "Forward");

		assertEquals(1, boosts.size(), "the grant must parse — it produced nothing at all before");
		IfControlBoost icb = boosts.get(0);
		assertEquals("Serah", icb.targetCardName(), "the protection is pinned to the named card");
		assertTrue(icb.conditions().isEmpty(), "there is no \"If you control\" clause to satisfy");
		assertTrue(icb.cannotBeChosenBySummons());
		assertTrue(icb.cannotBeChosenByAbilities());
		assertEquals(0, icb.powerBonus(), "it grants no power");
	}

	@Test
	void aSingleScopeVariantSetsOnlyItsOwnFlag() {
		// 16-062C Lexa shields Madam Edel from Summons only; 5-157S Fran shields Balthier from
		// abilities only. Reading "or abilities" onto either would hand out protection the card
		// does not print.
		IfControlBoost summonsOnly = CardData.parseIfControlBoosts(
				"The Card Name Madam Edel you control cannot be chosen by your opponent's Summons.",
				"Backup").get(0);
		assertTrue(summonsOnly.cannotBeChosenBySummons());
		assertFalse(summonsOnly.cannotBeChosenByAbilities(), "Summons only — abilities still reach it");

		IfControlBoost abilitiesOnly = CardData.parseIfControlBoosts(
				"The Card Name Balthier you control cannot be chosen by your opponent's abilities.",
				"Forward").get(0);
		assertFalse(abilitiesOnly.cannotBeChosenBySummons(), "abilities only — Summons still reach it");
		assertTrue(abilitiesOnly.cannotBeChosenByAbilities());
	}

	@Test
	void theOpponentsAbilityCannotChooseTheProtectedCard() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Serah", "Ice", 3, 7000));                          // idx 0
		placeP1Forward(mw, makeIcbCard("Noel", "Ice", "Forward", NOEL_SERAH_SHIELD));      // idx 1

		List<ForwardTarget> chosen = p2ChoosesOneOpposingForward(mw);

		assertEquals(1, chosen.size(), "Noel is still a legal target, so the effect resolves");
		assertEquals(1, chosen.get(0).idx(), "the only Forward P2 may choose is the granter itself");
	}

	@Test
	void withoutTheGranterOnTheFieldSerahIsChoosableAgain() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Serah", "Ice", 3, 7000));

		List<ForwardTarget> chosen = p2ChoosesOneOpposingForward(mw);

		assertEquals(1, chosen.size(), "with nothing granting immunity Serah is an ordinary target");
		assertEquals(0, chosen.get(0).idx());
	}

	// -----------------------------------------------------------------------------------------
	// Scope: "by your opponent's Summons or abilities" protects against the opponent only. The
	// controller may still choose their own shielded card — targeting your own Forward with your
	// own buff is a normal play. Texts that omit the qualifier ("cannot be chosen by Summons")
	// keep blocking whoever is choosing, so the two scopes are tracked separately end to end.
	// -----------------------------------------------------------------------------------------

	/**
	 * 1-201S Rikku's second sentence — the one card in the corpus whose targeting immunity omits
	 * "your opponent's", so it really does bind both players.
	 */
	private static final String RIKKU_SYMMETRIC_SHIELD =
			"If you control Card Name Paine, Rikku gains +2000 power and "
			+ "Rikku cannot be chosen by abilities.";

	/** 12-037L Ashe — the same construction with the qualifier present. */
	private static final String ASHE_OPPONENT_SHIELD =
			"If you control 6 or more Characters, Ashe gains +2000 power and "
			+ "\"Ashe cannot be chosen by your opponent's abilities.\"";

	@Test
	void theQualifierDecidesWhetherTheImmunityIsOpponentScoped() {
		IfControlBoost opponentScoped = CardData.parseIfControlBoosts(ASHE_OPPONENT_SHIELD, "Forward").get(0);
		assertTrue(opponentScoped.cannotBeChosenByAbilities());
		assertTrue(opponentScoped.chosenImmunityOpponentOnly(),
				"\"by your opponent's\" scopes the protection to the other player");

		IfControlBoost symmetric = CardData.parseIfControlBoosts(RIKKU_SYMMETRIC_SHIELD, "Forward").get(0);
		assertTrue(symmetric.cannotBeChosenByAbilities());
		assertFalse(symmetric.chosenImmunityOpponentOnly(),
				"with no qualifier the protection applies to either player");
	}

	@Test
	void theControllerMayStillChooseTheirOwnOpponentShieldedCard() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Serah", "Ice", 3, 7000));
		placeP2Forward(mw, makeIcbCard("Noel", "Ice", "Forward", NOEL_SERAH_SHIELD));

		// P2 owns both the granter and Serah, and is the one choosing.
		List<ForwardTarget> chosen = p2ChoosesOneOfItsOwnForwards(mw);

		assertEquals(1, chosen.size(), "the shield names the opponent, not the controller");
		assertTrue(chosen.stream().anyMatch(t -> !t.isP1()), "and the pick comes off P2's own row");
	}

	@Test
	void anUnqualifiedImmunityStillBlocksTheControllerToo() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeIcbCard("Rikku", "Water", "Forward", RIKKU_SYMMETRIC_SHIELD)); // idx 0
		placeP2Forward(mw, makeForward("Paine", "Water", 3, 7000));                           // idx 1

		List<ForwardTarget> chosen = p2ChoosesOneOfItsOwnForwards(mw);

		assertEquals(1, chosen.size(), "Paine is unprotected and still eligible");
		assertEquals(1, chosen.get(0).idx(),
				"Rikku is not — an unqualified \"cannot be chosen\" binds her own controller as well");
	}

	@Test
	void bothHalvesOfASummonsOrAbilitiesScopeAreRecorded() {
		// 21-051R Tiamat prints both halves under one "cannot be chosen by". A Summons matcher and
		// an abilities matcher both anchored on that shared prefix cannot each claim their half,
		// and the abilities one lost every time — Tiamat was immune to opposing Summons but not to
		// opposing abilities.
		IfControlBoost icb = CardData.parseIfControlBoosts(
				"If you control 7 or more Wind Characters, Tiamat gains \"Tiamat cannot be chosen "
				+ "by your opponent's Summons or abilities.\" and \"If Tiamat is dealt damage by "
				+ "your opponent's Summons or abilities, the damage becomes 0 instead.\"",
				"Forward").get(0);

		assertTrue(icb.cannotBeChosenBySummons(), "the Summons half");
		assertTrue(icb.cannotBeChosenByAbilities(), "and the abilities half, which used to be dropped");
		assertTrue(icb.chosenImmunityOpponentOnly());
	}

	// -----------------------------------------------------------------------------------------
	// Redirects. "The newly chosen target must be a valid choice", so a redirect has to judge
	// eligibility by the same rule the original selection did. It was consulting only the
	// turn-scoped shields, which left a permanently protected card protected right up until
	// someone pointed a redirect at it.
	// -----------------------------------------------------------------------------------------

	@Test
	void redirectLegalityHonoursTheSameTwoScopes() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Serah", "Ice", 3, 7000));
		placeP1Forward(mw, makeIcbCard("Noel", "Ice", "Forward", NOEL_SERAH_SHIELD));
		CardData serah = mw.p1ForwardCards.get(0);

		assertTrue(mw.isProtectedFromChoice(serah, true, false, true, null),
				"an opposing Summon may not be redirected onto her");
		assertFalse(mw.isProtectedFromChoice(serah, true, true, true, null),
				"her own controller's Summon may — the grant names the opponent");
	}

	@Test
	void aPermanentlyShieldedCardCannotBeRedirectedInto() {
		MainWindow mw = new MainWindow();
		CardData edge = makeEdge();
		placeP1Forward(mw, edge);                                        // idx 0
		placeP1Forward(mw, makeForward("Yuffie", "Wind", 3, 7000));      // idx 1
		// A field ability, not a turn-scoped shield: this is the case the redirect path missed.
		placeP1Forward(mw, makeIcbCard("Rydia", "Wind", "Forward",
				"The Card Name Edge you control cannot be chosen by your opponent's Summons or abilities."));

		StackEntry entry = summonChoosing(makeForward("Ramuh", "Wind", 3, 0), false, fwd(true, 1));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(edge.actionAbilities().get(0).effectText(), edge)
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(fwd(true, 1)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"Edge cannot be chosen by that Summon, so \"if possible\" fails and Yuffie keeps it");
	}

	@Test
	void theProtectionCoversOnlyTheGrantersOwnSideOfTheField() {
		// "you control" — P1's Noel must not shield a Serah sitting on P2's field.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Noel", "Ice", "Forward", NOEL_SERAH_SHIELD));
		placeP2Forward(mw, makeForward("Serah", "Ice", 3, 7000));

		assertTrue(mw.icbGrantsImmunity(makeForward("Serah", "Ice", 3, 7000), true, false),
				"a Serah on P1's field is covered by P1's Noel");
		assertFalse(mw.icbGrantsImmunity(makeForward("Serah", "Ice", 3, 7000), false, false),
				"a Serah on P2's field is not — the grant is scoped to the granter's controller");
	}

	@Test
	void theGrantWorksFromTheBackupRowToo() {
		// Mog (XIII-2) prints the same line as a Backup, so the immunity must not be tied to the
		// granter being a Forward.
		MainWindow mw = new MainWindow();
		CardData mog = makeIcbCard("Mog (XIII-2)", "Ice", "Backup", NOEL_SERAH_SHIELD);
		mw.gameState.getIdentity().put(mog, true);
		mw.p1BackupCards[0] = mog;
		placeP1Forward(mw, makeForward("Serah", "Ice", 3, 7000));

		assertTrue(p2ChoosesOneOpposingForward(mw).isEmpty(),
				"Serah is P1's only Forward and she is shielded — P2's ability finds nothing");

		// The same line names Summons as well, and the two halves are separate sets in the
		// targeting code — an immunity that only landed in one of them would pass the check above.
		mw.currentResolutionIsSummon = true;
		assertTrue(p2ChoosesOneOpposingForward(mw).isEmpty(),
				"and an opposing Summon finds nothing either");
	}

	@Test
	void elementQualifiedCategoryGrantCapturesBothFilters() {
		// The prefix precedes the whole Job/Category alternation, so the Category branch gains it too.
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(
				"The Water Category VII Forwards you control gain +1000 power.", "Forward");

		assertEquals(1, grants.size());
		assertEquals("Water", grants.get(0).elementFilter());
		assertEquals("VII", grants.get(0).categoryFilter());
	}

	// =========================================================================================
	// Lightning 4-115L: "Remove Lightning from the game. Then, play Lightning onto the field
	// dull." — an immediate self-blink, as against the delayed "…at the end of the turn" form on
	// Lightning 16-124H. Neither sentence refers back to the other with a pronoun, so the
	// independent-sentence rule accepted them and resolved the replay through
	// PLAY_SOURCE_ONTO_FIELD_PATTERN, which reads the Break Zone. The removal in front of it had
	// just put the card in the RFG zone, so the replay found nothing and the ability was a
	// one-way exile. Both sentences are now claimed together and the replay reads the RFG zone.
	// =========================================================================================

	private static final String LIGHTNING_BLINK =
			"Remove Lightning from the game. Then, play Lightning onto the field dull.";

	@Test
	void lightningRemovesItselfAndComesStraightBackDull() {
		CardData lightning = makeForward("Lightning", "Lightning", 5, 7000);

		Consumer<GameContext> fn = ActionResolver.parse(LIGHTNING_BLINK, lightning);
		assertNotNull(fn);
		GameContext ctx = contextWithOnTheField(lightning);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).removeSourceCardFromGame(lightning);
		// The RFG route, not the Break-Zone one — the card is in the RFG zone by this point.
		order.verify(ctx).playSourceFromRfpOntoField(lightning, true);
		verify(ctx, never()).playAllByNameFromOwnBreakZoneDull(any(), anyBoolean());
	}

	@Test
	void theSelfBlinkTakesItsOwnCardAndNotTheOpponentsCopy() {
		MainWindow mw = new MainWindow();
		CardData theirs = makeForward("Lightning", "Lightning", 5, 7000);
		CardData own    = makeForward("Lightning", "Lightning", 5, 7000);
		placeP1Forward(mw, theirs);
		placeP2Forward(mw, own);

		ActionResolver.parse(LIGHTNING_BLINK, own).accept(mw.buildGameContext(false));

		assertSame(theirs, mw.p1ForwardCards.get(0));
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "P1's never left");
		assertSame(own, mw.p2ForwardCards.get(0));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "P2's came back dull");
	}

	@Test
	void aBlinkerBrokenBeforeItsAbilityResolvesStaysInTheBreakZone() {
		// It is a new card there, which the ability does not reach (rule 7.4).
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 5, 7000);
		placeP2Forward(mw, lightning);
		mw.breakP2Forward(0);

		ActionResolver.parse(LIGHTNING_BLINK, lightning).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2BreakZone().contains(lightning));
	}

	/** A mocked context in which {@code card} stands on the field. */
	private static GameContext contextWithOnTheField(CardData card) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.locateOnField(card)).thenReturn(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		return ctx;
	}

	@Test
	void theSelfBlinkIsClaimedAsOneAbilityRatherThanTwoSentences() {
		CardData lightning = makeForward("Lightning", "Lightning", 5, 7000);
		assertEquals("RemoveSelfThenPlaySelfOntoField",
				ActionResolver.matchedPatternName(LIGHTNING_BLINK, lightning));
		assertEquals("RemoveSelfThenPlaySelfOntoField",
				ActionResolver.fullDescription(LIGHTNING_BLINK, lightning),
				"all three chains have to agree, or the characterization file records a split");
	}

	@Test
	void theDelayedSelfBlinkIsLeftToItsOwnParser() {
		// Lightning 16-124H (Switch Schemata) shares the whole first sentence and most of the
		// second. Its replay is scheduled for the end phase and must not be pulled forward.
		CardData lightning = makeForward("Lightning", "Lightning", 3, 7000);
		assertEquals("RemoveNamedFromGame + EndOfTurnPlayNamedOntoField",
				ActionResolver.matchedPatternName(
						"Remove Lightning from the game. Play Lightning onto the field at the end of the turn.",
						lightning));
	}

	@Test
	void theBlinkOnlyClaimsTextWhereBothHalvesNameTheSource() {
		// "Remove X from the game. Play Y onto the field" is two effects on two cards, and the
		// RFG-top lookup this parser uses would hand the wrong card back.
		CardData lightning = makeForward("Lightning", "Lightning", 5, 7000);
		assertNotEquals("RemoveSelfThenPlaySelfOntoField",
				ActionResolver.matchedPatternName(
						"Remove Lightning from the game. Then, play Snow onto the field dull.", lightning));
	}

	@Test
	void theBlinkCarriesTheDullFlagOffTheCardText() {
		CardData snow = makeForward("Snow", "Ice", 4, 8000);
		GameContext ctx = contextWithOnTheField(snow);
		ActionResolver.parse("Remove Snow from the game. Then, play Snow onto the field.", snow)
				.accept(ctx);
		verify(ctx).playSourceFromRfpOntoField(snow, false);
	}

	@Test
	void aFourWordCardNameStillBlinks() {
		// Shiva, Lady of Frost 14-036L is the same ability without the "dull", and it fared worse
		// than Lightning: PLAY_SOURCE_ONTO_FIELD_PATTERN caps the card name at three words, so the
		// second sentence did not parse at all, the independent-sentence rule declined, and
		// RemoveNamedFromGame claimed the whole text with find(). The replay was dropped outright.
		CardData shiva = makeForward("Shiva, Lady of Frost", "Ice", 5, 9000);
		String effect = "Remove Shiva, Lady of Frost from the game. "
				+ "Then, play Shiva, Lady of Frost onto the field.";
		assertEquals("RemoveSelfThenPlaySelfOntoField",
				ActionResolver.matchedPatternName(effect, shiva));

		GameContext ctx = contextWithOnTheField(shiva);
		ActionResolver.parse(effect, shiva).accept(ctx);
		verify(ctx).removeSourceCardFromGame(shiva);
		verify(ctx).playSourceFromRfpOntoField(shiva, false);
	}

	// =========================================================================================
	// Rule 7.4: a card that leaves the field while its own ability waits on the Stack is a new card
	// where it lands, and the ability does not reach it there. 28-081L Kain, broken in response to
	// his own Jump, stays in the Break Zone. An ability that went on the Stack with its card already
	// off the field ("when … is put from the field into the Break Zone", or one watching from the
	// Break Zone) is about that card where it lies, and does reach it.
	// =========================================================================================

	/** One card and the ability it is moved by; {@code comesBack} when that ability returns it to the field. */
	private record SelfMover(String name, String type, String text, boolean comesBack) {}

	private static final List<SelfMover> SELF_MOVING_ACTIONS = List.of(
			new SelfMover("Kain", "Forward", "[[s]]Jump[[/]] 《S》: Remove Kain from the game. Play Kain onto the field "
					+ "at the end of the turn.", true),
			new SelfMover("Lightning", "Forward", "[[s]]Switch Schemata[[/]] 《S》: Remove Lightning from the game. "
					+ "Play Lightning onto the field at the end of the turn.", true),
			new SelfMover("Rhus", "Forward", "Discard 1 card: Remove Rhus from the game. Play Rhus onto the field at "
					+ "the end of the turn.", true),
			new SelfMover("Onion Knight", "Forward", "《Wind》: Remove Onion Knight from the game. If you do so, place "
					+ "2 Warp Counters on Onion Knight.", false),
			new SelfMover("Chelinka", "Backup", "《Wind》《Wind》《Dull》: Return Chelinka to your hand.", false),
			new SelfMover("Ninja", "Forward", "《Water》《Dull》: Return Ninja to your hand.", false),
			new SelfMover("Gau", "Forward", "《1》《Dull》: Put Gau on top of its owner's deck and shuffle your deck. "
					+ "Draw 1 card.", false),
			new SelfMover("Ultros", "Forward", "《Water》《Water》: Put Ultros at the bottom of its owner's deck. If you do "
					+ "so, shuffle your deck. Then, reveal the top 5 cards of your deck. Play 1 Card Name Ultros among them "
					+ "onto the field and return the other cards to the bottom of your deck in any order.", false),
			new SelfMover("Onion Knight", "Forward", "[[s]]Job change: Ninja[[/]] 《S》: Place Onion Knight at the bottom "
					+ "of your deck. If you do so, search for 1 Card Name Onion Knight with Job Sage and play it onto the "
					+ "field.", false));

	/**
	 * P2 with {@code card} on the field and its action ability on the Stack, the cost paid, over a
	 * deck whose top card is another of that name with Job Sage: what the "If you do so" payoffs find.
	 */
	private static MainWindow p2UsingTheAbilityOf(CardData card) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 6; i++) {
			CardData inDeck = i == 0 ? makeTextCard(card.name(), "Wind", "Forward", 2, 5000, "Sage", "")
					: makeForward("Deck " + i, "Wind", 2, 5000);
			mw.gameState.getIdentity().put(inDeck, false);
			mw.gameState.getP2MainDeck().addLast(inDeck);
		}
		if (card.isBackup()) {
			mw.gameState.getIdentity().put(card, false);
			mw.placeP2CardInFirstBackupSlot(card);
		} else placeP2Forward(mw, card);
		mw.gameState.pushStack(new StackEntry(card, card.actionAbilities().get(0), false));
		return mw;
	}

	/** Seats at P2 another player who takes every "you may" offered. */
	private static void p2SaysYes(MainWindow mw) {
		RemoteOpponent p2 = mock(RemoteOpponent.class);
		when(p2.awaitAnswer(any())).thenReturn(List.of(1));
		mw.opponent = p2;
	}

	private static void breakOnP2sField(MainWindow mw, CardData card) {
		mw.buildGameContext(true).breakTarget(mw.findFieldTarget(card, false));
		assertTrue(mw.gameState.getP2BreakZone().contains(card), card.name() + " is broken in response");
	}

	@Test
	void aCardBrokenInResponseToItsOwnAbilityStaysInTheBreakZone() {
		for (SelfMover s : SELF_MOVING_ACTIONS) {
			CardData card = makeTextCard(s.name(), "Wind", s.type(), 2, 5000, null, s.text());
			MainWindow mw = p2UsingTheAbilityOf(card);

			breakOnP2sField(mw, card);
			resolveStack(mw);
			mw.fireEndOfTurnEffects(false);
			resolveStack(mw);

			assertEquals(List.of(card), mw.gameState.getP2BreakZone(), s.text());
			assertTrue(mw.p2ForwardCards.isEmpty(), "nothing it does \"if you do so\" happens: " + s.text());
			assertTrue(mw.gameState.getP2RemovedFromGame().isEmpty(), s.text());
		}
	}

	@Test
	void theSameAbilitiesMoveACardStillOnTheField() {
		for (SelfMover s : SELF_MOVING_ACTIONS) {
			CardData card = makeTextCard(s.name(), "Wind", s.type(), 2, 5000, null, s.text());
			MainWindow mw = p2UsingTheAbilityOf(card);
			CardRef before = mw.gameState.refTo(card);

			resolveStack(mw);

			// Ultros may be among the five he reveals, and play himself: a new card by then.
			assertFalse(mw.isOnField(card) && mw.gameState.isCurrent(before), "it left: " + s.text());
			assertFalse(mw.gameState.getP2BreakZone().contains(card), s.text());
			if (!s.comesBack()) continue;
			assertFalse(mw.isOnField(card), s.text());
			mw.fireEndOfTurnEffects(false);
			assertTrue(mw.p2ForwardCards.contains(card), s.text());
		}
	}

	@Test
	void kadajBrokenInResponseToHisEndOfTurnAbilityStaysInTheBreakZone() {
		for (String text : List.of(
				"At the end of each of your turns, you may remove Kadaj from the game. If you do so, at the end of your "
						+ "opponent's turn, play Kadaj onto the field.",
				"At the end of each of your turns, remove Kadaj from the game. At the end of your opponent's turn, play "
						+ "Kadaj onto the field.")) {
			for (boolean broken : new boolean[] { true, false }) {
				MainWindow mw = new MainWindow();
				p2SaysYes(mw);
				CardData kadaj = makeTextCard("Kadaj", "Ice", "Forward", 3, 9000, null, text);
				placeP2Forward(mw, kadaj);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
				assertEquals(List.of(kadaj), triggerSources(mw), text);

				if (broken) breakOnP2sField(mw, kadaj);
				resolveStack(mw);

				assertEquals(broken, mw.gameState.getP2BreakZone().contains(kadaj), text);
				assertEquals(!broken, mw.gameState.getP2RemovedFromGame().contains(kadaj), text);
			}
		}
	}

	@Test
	void lugaeBrokenInResponseStaysInTheBreakZoneAndGrantsNothing() {
		for (boolean broken : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData lugae = makeLugae(), arrival = makeForward("Arrival", "Ice", 3, 5000);
			mw.gameState.getIdentity().put(lugae, false);
			mw.placeP2CardInFirstBackupSlot(lugae);
			placeP2Forward(mw, arrival);
			assertEquals(List.of(lugae), triggerSources(mw));

			if (broken) breakOnP2sField(mw, lugae);
			resolveStack(mw);

			assertEquals(broken, mw.gameState.getP2BreakZone().contains(lugae));
			assertEquals(broken ? 5000 : 7000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(arrival)));
		}
	}

	@Test
	void zenosBrokenBeforeTheEndOfTheTurnStaysInTheBreakZone() {
		for (boolean broken : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData zenos = makeForwardWithText("Zenos", "Dark", 4, 8000, ZENOS_20_130L);
			p2PlaysFromBreakZone(mw, zenos);
			resolveStack(mw);

			if (broken) breakOnP2sField(mw, zenos);
			mw.fireEndOfTurnEffects(false);

			assertEquals(broken, mw.gameState.getP2BreakZone().contains(zenos));
			assertEquals(!broken, mw.gameState.getP2RemovedFromGame().contains(zenos));
		}
	}

	@Test
	void anAbilityThatWatchesFromTheBreakZoneStillReachesItsCardThere() {
		// 28-116H Louise: "This effect will trigger only if Louise is in the Break Zone."
		MainWindow mw = new MainWindow();
		p2SaysYes(mw);
		CardData louise = makeTextCard("Louise", "Light", "Forward", 1, 7000, null, "When a Job Warrior of the Crystal enters "
				+ "your field, you may remove Louise from the game. When you do so, gain 《C》. This effect will trigger only "
				+ "if Louise is in the Break Zone.");
		mw.gameState.getIdentity().put(louise, false);
		mw.gameState.getP2BreakZone().add(louise);

		placeP2Forward(mw, makeTextCard("Warrior", "Light", "Forward", 2, 5000, "Warrior of the Crystal", ""));
		assertEquals(List.of(louise), triggerSources(mw));
		resolveStack(mw);

		assertTrue(mw.gameState.getP2RemovedFromGame().contains(louise));
		assertEquals(1, mw.gameState.getP2Crystals());
	}

	@Test
	void ardynStillComesBackFromTheBreakZoneThatSetHimOff() {
		// 11-065H: he went there before his ability went on the Stack.
		MainWindow mw = new MainWindow();
		CardData ardyn = makeTextCard("Ardyn", "Earth", "Forward", 5, 9000, null, "When Ardyn is put from the field into the "
				+ "Break Zone by your opponent's Summons or abilities, play Ardyn onto the field at the end of the turn.");
		placeP2Forward(mw, ardyn);

		asAbilityOf(mw, makeForward("Breaker", "Fire", 2, 5000), true, () -> breakOnP2sField(mw, ardyn));
		assertEquals(List.of(ardyn), triggerSources(mw));
		resolveStack(mw);
		mw.fireEndOfTurnEffects(false);

		assertEquals(List.of(ardyn), mw.p2ForwardCards);
	}

	// =========================================================================================
	// Dio 26-075C: "Choose 1 Forward. It gains "This Forward must block Dio if possible." until
	// the end of the turn." The followup was unrecognised, so the ability chose a Forward and did
	// nothing at all. It is the blocker-side mirror of "Opponent must block [X] if possible":
	// that one sits on the attacker and compels any eligible blocker, this one sits on a single
	// Forward and compels only that Forward, and only against the named attacker — so the two
	// share neither the pattern nor the enforcement. The grant rides on grantedFieldAbilities,
	// which is keyed by card instance and dropped at end of turn.
	// =========================================================================================

	private static final String DIO_MUST_BLOCK = "Choose 1 Forward. It gains "
			+ "\"This Forward must block Dio if possible.\" until the end of the turn.";

	/** A board where P2's Dio attacks, P1 holds a compelled Blocker and an unaffected Bystander. */
	private static MainWindow dioCompelsABlocker() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		CardData dio = makeForward("Dio", "Earth", 3, 7000);
		mw.placeP2CardInForwardZone(dio);
		mw.gameState.getIdentity().put(dio, false);
		CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
		mw.placeCardInForwardZone(blocker);
		mw.gameState.getIdentity().put(blocker, true);
		CardData bystander = makeForward("Bystander", "Ice", 3, 8000);
		mw.placeCardInForwardZone(bystander);
		mw.gameState.getIdentity().put(bystander, true);

		mw.buildGameContext(true).grantFieldAbilityUntilEndOfTurn(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
				"This Forward must block Dio if possible.");
		mw.pendingP2Attacker = dio;
		return mw;
	}

	@Test
	void dioGrantsTheMustBlockAbilityToTheChosenForward() {
		CardData dio = makeForward("Dio", "Earth", 3, 7000);
		assertEquals("MustBlockNamed", ActionResolver.matchedFollowupName(
				"It gains \"This Forward must block Dio if possible.\" until the end of the turn.", dio));

		ForwardTarget chosen = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(new ArrayList<>(List.of(chosen)));
		ActionResolver.parse(DIO_MUST_BLOCK, dio).accept(ctx);

		// The text is stored verbatim, because the block rules match it as a printed field ability.
		verify(ctx).grantFieldAbilityUntilEndOfTurn(chosen, "This Forward must block Dio if possible.");
	}

	@Test
	void theGrantedCompulsionReadsBackThroughTheEffectiveView() {
		MainWindow mw = dioCompelsABlocker();
		CardData blocker = mw.p1ForwardCards.get(0);
		CardData dio     = mw.p2ForwardCards.get(0);

		assertTrue(blocker.fieldAbilities().isEmpty(), "nothing is printed on the card itself");
		assertTrue(mw.forwardCompelledToBlock(blocker, dio),
				"the compulsion is only visible through the effective-abilities view");
	}

	@Test
	void theCompelledForwardIsTheOnlyLegalBlockerAgainstDio() {
		MainWindow mw = dioCompelsABlocker();

		assertTrue(mw.isForwardBlockSelectable(0), "the compelled Forward must be declarable");
		assertFalse(mw.isForwardBlockSelectable(1),
				"and it is the only one — declaring the bystander would dodge the compulsion");
	}

	@Test
	void theCompulsionOnlyBitesAgainstTheNamedAttacker() {
		MainWindow mw = dioCompelsABlocker();
		CardData other = makeForward("Palmer", "Earth", 2, 5000);
		mw.placeP2CardInForwardZone(other);
		mw.gameState.getIdentity().put(other, false);
		mw.pendingP2Attacker = other;

		assertFalse(mw.forwardCompelledToBlock(mw.p1ForwardCards.get(0), other),
				"\"must block Dio\" says nothing about anyone else attacking");
		assertTrue(mw.isForwardBlockSelectable(1),
				"so the bystander is free to block a different attacker");
	}

	@Test
	void ifPossibleLiftsTheCompulsionWhenTheCompelledForwardCannotBlock() {
		MainWindow mw = dioCompelsABlocker();
		mw.p1ForwardStates.set(0, CardState.DULL);

		assertFalse(mw.isForwardBlockSelectable(0), "a dull Forward cannot block at all");
		assertTrue(mw.isForwardBlockSelectable(1),
				"\"if possible\" — an impossible compulsion frees the rest of the board rather "
						+ "than locking the block step");
	}

	@Test
	void theCompulsionExpiresAtEndOfTurn() {
		MainWindow mw = dioCompelsABlocker();
		CardData blocker = mw.p1ForwardCards.get(0);
		CardData dio     = mw.p2ForwardCards.get(0);
		assertTrue(mw.forwardCompelledToBlock(blocker, dio));

		for (Consumer<GameContext> eot : new ArrayList<>(mw.endOfTurnEffects))
			eot.accept(mw.buildGameContext(true));

		assertFalse(mw.forwardCompelledToBlock(blocker, dio),
				"\"until the end of the turn\" — the grant does not carry into the next turn");
	}

	@Test
	void theCompulsionFollowsTheCardRatherThanTheSlot() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		CardData dio = makeForward("Dio", "Earth", 3, 7000);
		mw.placeP2CardInForwardZone(dio);
		mw.gameState.getIdentity().put(dio, false);
		CardData doomed  = makeForward("Doomed", "Ice", 3, 8000);
		CardData blocker = makeForward("Blocker", "Ice", 3, 8000);
		mw.placeCardInForwardZone(doomed);    // slot 0
		mw.placeCardInForwardZone(blocker);   // slot 1
		mw.gameState.getIdentity().put(doomed, true);
		mw.gameState.getIdentity().put(blocker, true);
		mw.buildGameContext(true).grantFieldAbilityUntilEndOfTurn(
				new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD),
				"This Forward must block Dio if possible.");

		// The Forward below it leaves; every survivor shifts down a slot.
		mw.breakP1Forward(0);

		assertSame(blocker, mw.p1ForwardCards.get(0));
		assertTrue(mw.forwardCompelledToBlock(blocker, dio),
				"the grant is keyed by instance, so no slot re-indexing can lose it");
	}

	@Test
	void theCompulsionDoesNotLandOnAnUnrelatedForward() {
		MainWindow mw = dioCompelsABlocker();
		assertFalse(mw.forwardCompelledToBlock(mw.p1ForwardCards.get(1), mw.p2ForwardCards.get(0)),
				"only the chosen Forward is compelled");
	}

	// =========================================================================================
	// "Opponent must block [X] if possible." OpponentController.requestBlocker has carried a
	// forcedBlock parameter all along, and ComputerPlayer acts on it — but no call site ever
	// passed it true, so the compulsion was enforced only when the human was the one blocking.
	// Attacking into the AI with such a Forward, it simply declined the block and took the
	// damage. MainWindow now computes the flag at all four block-request sites (Forward, Monster
	// and Backup attackers, plus the party), and the party request gained the parameter its
	// single-attacker sibling already had.
	// =========================================================================================

	/** A P1 Forward whose printed text compels the opponent to block it. */
	private static CardData makeMustBeBlockedAttacker(String name) {
		return makeFieldAbilityCard(name, "Fire", "Forward",
				"Opponent must block " + name + " if possible.");
	}

	@Test
	void theMustBeBlockedRuleReadsThePrintedAbility() {
		MainWindow mw = new MainWindow();
		CardData bully = makeMustBeBlockedAttacker("Bully");
		assertTrue(mw.attackerMustBeBlocked(bully));
		assertFalse(mw.attackerMustBeBlocked(makeForward("Meek", "Fire", 3, 7000)));
	}

	@Test
	void theMustBeBlockedRuleAlsoSeesAGrantedCopy() {
		// The check read CardData.fieldAbilities() directly, so a granted copy of the same text
		// was invisible to it — the one thing effectiveFieldAbilities exists to prevent.
		MainWindow mw = new MainWindow();
		CardData bully = makeForward("Bully", "Fire", 3, 7000);
		mw.placeCardInForwardZone(bully);
		assertFalse(mw.attackerMustBeBlocked(bully), "nothing printed on the card");

		mw.buildGameContext(true).grantSelfFieldAbilityUntilEndOfTurn(
				bully, "Opponent must block Bully if possible.");

		assertTrue(mw.attackerMustBeBlocked(bully), "a grant compels the block exactly as printing it would");
	}

	/** P1 attacks with {@code attackerPower}; P2 holds two Forwards, neither able to survive it. */
	private static MainWindow doomedBlockerBoard(int attackerPower) {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Attacker", "Fire", 5, attackerPower));
		mw.placeP2CardInForwardZone(makeForward("Sturdy", "Ice", 3, 5000));
		mw.placeP2CardInForwardZone(makeForward("Frail",  "Ice", 2, 3000));
		return mw;
	}

	@Test
	void theAiDeclinesAHopelessBlockWhenItIsNotForced() {
		MainWindow mw = doomedBlockerBoard(9000);
		ComputerPlayer cp = new ComputerPlayer(mw);
		ForwardTarget attacker = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

		assertNull(cp.chooseBlocker(9000, attacker, false),
				"no Forward survives, so taking the damage is the better play");
	}

	@Test
	void theAiBlocksAHopelessAttackWhenItIsForced() {
		MainWindow mw = doomedBlockerBoard(9000);
		ComputerPlayer cp = new ComputerPlayer(mw);
		ForwardTarget attacker = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

		ForwardTarget chosen = cp.chooseBlocker(9000, attacker, true);
		assertNotNull(chosen, "declining is not on offer once the compulsion applies");
		assertEquals(1, chosen.idx(), "and the cheapest loss is the weakest Forward");
	}

	@Test
	void aForcedBlockStillPrefersASurvivorWhenThereIsOne() {
		MainWindow mw = doomedBlockerBoard(4000);   // Sturdy (5000) now survives
		ComputerPlayer cp = new ComputerPlayer(mw);
		ForwardTarget attacker = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

		ForwardTarget chosen = cp.chooseBlocker(4000, attacker, true);
		assertEquals(0, chosen.idx(),
				"the weakest-Forward fallback is for hopeless blocks only, not a blanket rule");
	}

	@Test
	void aForcedPartyBlockAlsoThrowsTheWeakestForwardInFront() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Party A", "Fire", 3, 7000));
		mw.placeCardInForwardZone(makeForward("Party B", "Fire", 3, 6000));
		mw.placeP2CardInForwardZone(makeForward("Sturdy", "Ice", 3, 4000));
		mw.placeP2CardInForwardZone(makeForward("Frail",  "Ice", 2, 2000));
		ComputerPlayer cp = new ComputerPlayer(mw);

		List<Integer> party = List.of(0, 1);
		List<Integer> answer = new ArrayList<>();
		cp.requestPartyBlocker(party, 13000, false, chosen -> answer.add(chosen));
		assertEquals(1, answer.size(), "the callback answers exactly once either way");
		assertNull(answer.get(0),
				"neither Forward survives the weakest party member, so the AI takes the damage");

		answer.clear();
		cp.requestPartyBlocker(party, 13000, true, chosen -> answer.add(chosen));
		assertEquals(List.of(1), answer, "forced, it blocks with the weakest Forward");
	}

	@Test
	void thePartyBlockRequestCarriesTheCompulsionFromAnySingleMember() {
		// Blocking a party means blocking every member, so one member with the ability is enough.
		MainWindow mw = new MainWindow();
		CardData plain = makeForward("Plain", "Fire", 3, 7000);
		CardData bully = makeMustBeBlockedAttacker("Bully");
		mw.placeCardInForwardZone(plain);
		mw.placeCardInForwardZone(bully);

		assertFalse(mw.attackerMustBeBlocked(mw.p1ForwardCards.get(0)));
		assertTrue(mw.attackerMustBeBlocked(mw.p1ForwardCards.get(1)));
	}
}
