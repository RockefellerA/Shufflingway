package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.dialog.NameSelectionDialogs;
import shufflingway.net.GameConnection;

/**
 * Consolidated behavioral tests for one-off card-specific action-ability logic — each section
 * below targets a single card or narrow bug fix, exercised against a mocked or minimally
 * constructed {@link GameContext}/{@link CardData} rather than just asserting that the text
 * parses.
 *
 * <p><b>How the tests are laid out.</b> They run on through the numbered classes, {@code
 * CardBehavior01Test} onwards, in the order they were written; this class holds what more than one
 * of them uses. A constant or helper only one class needs stays in that class, above its section.
 * To find a test, search for its name or its card across {@code CardBehavior*Test.java}. A new test
 * goes in the last class, and once that one holds about 600 tests, in a new one: JUnit sorts a
 * class's whole method list once per test before it runs any, so the cost of starting a class grows
 * with the square of its size. As one class of 5,400 tests this took 20 seconds.
 *
 * <p><b>Finding your way around.</b> The classes run to 8,000 lines each and must never be read
 * whole. Every section opens with a banner comment in one fixed shape, so a single search prints
 * the table of contents and the line to jump to:
 *
 * <pre>    Grep: pattern "^[[:blank:]]+// ={10,}", -A 1, one of these files</pre>
 *
 * then {@code Read} with an {@code offset} around the hit. Every section is delimited top and
 * bottom by the same rule: an opening banner is followed by its title, a closing one by a blank
 * line. A section whose helpers are shared has its banner here as well, over those helpers.
 *
 * <p>Adding a section means opening it with a banner in that same shape, or the search misses it.
 *
 * <p><b>Summons live elsewhere.</b> A test about a Summon card goes in {@link SummonBehaviorTest},
 * whose sections run in serial order; these keep only tests where a Summon is incidental.
 *
 * <p><b>So do LB cards.</b> A test about one LB card goes in {@link LimitBehaviorTest}, also in
 * serial order. Two kinds stay here: the LB deck's own rules, beside the cast-limit gates they
 * share with the hand, and an LB card tested as one member of a family read by a shared parser.
 *
 * <p><b>What lives here.</b> Sections run in the order they were written — roughly the order
 * cards were wired up — not grouped by theme, so the search above is the index rather than any
 * list kept here (a list with line numbers in it would be stale by the next commit). Each
 * section is one of three kinds, and its opening banner says which:
 *
 * <ul>
 *   <li><b>Effect wiring</b> — {@code ActionResolver.parse} against a
 *       {@code mock(GameContext.class)}, asserting the right primitive is called with the right
 *       arguments. Stub {@code consumePreloadedTargets()} or choose-target effects silently
 *       no-op.</li>
 *   <li><b>Board behaviour</b> — a real {@code new MainWindow()}: field state,
 *       combat, damage and break rules, control transfer, the Stack.</li>
 *   <li><b>Parsing</b> — parse outcome, {@code matchedPatternName},
 *       {@code fullDescription} and the {@code CardData.parse*Abilities} splitters, with no
 *       execution at all.</li>
 * </ul>
 *
 * <p><b>Shared factories.</b> Most helpers are local to their section and sit directly above it.
 * These are the ones used throughout — look here before writing another:
 *
 * <ul>
 *   <li>{@code makeForward}, and the {@code makeForwardWith…} variants for traits, raw text,
 *       Warp and field abilities</li>
 *   <li>{@code makeSummon}, {@code makeJobCard}, {@code makeCategoryForward},
 *       {@code makeTraitCard}, {@code makeFieldAbilityCard} / {@code makeFieldAbilityForward}</li>
 *   <li>{@code makeAutoAbilityForward} — two overloads: {@code (name, text)} and
 *       {@code (name, element, power, text)}</li>
 *   <li>{@code placeP1Forward} / {@code placeDamagedP1Forward} — seat a card on the board with
 *       its owner recorded, as a real game would</li>
 *   <li>{@code fwd(isP1, idx)} for a {@link ForwardTarget}; {@code summonChoosing} and
 *       {@code abilityChoosing} for a {@link StackEntry} that has already chosen</li>
 *   <li>{@code resolveStack} — resolves the Stack until it is empty, including the "When you do
 *       so" payoffs that go on it as their own entries; {@code resolvingPayoffsAtOnce} has a mock
 *       run those payoffs on itself</li>
 * </ul>
 */
abstract class CardBehaviorSupport {
    /**
     * A damage count past every printed "Damage N --" threshold, for the protection scans
     * that now take one. These tests are about whether a sentence is recognised, not about
     * the gate, so they assert against a controller for whom every gate is open; the gate
     * itself is covered separately.
     */
    static final int DMG_GATES_MET = 7;

    // =========================================================================================
    // Firion: "If you control 5 or more Characters, Firion gains Haste and 'When Firion attacks,
    // draw 1 card.'  Discard 1 card: If the discarded card is of Fire Element, until the end of
    // the turn, Firion gains +2000 power and First Strike. If the discarded card is of Water
    // Element, Firion gains +2000 power until the end of the turn and activate Firion."
    //
    // The CPU's block-selection logic must consider spending this discard trick, but only when
    // it actually changes the outcome of the block.
    // =========================================================================================

    static final String FIRION_TEXT =
            "If you control 5 or more Characters, Firion gains Haste and \"When Firion attacks, draw 1 card.\"[[br]]   "
            + "Discard 1 card: If the discarded card is of Fire Element, until the end of the turn, Firion gains +2000 power and First Strike. "
            + "If the discarded card is of Water Element, Firion gains +2000 power until the end of the turn and activate Firion.";

    static CardData makeForward(String name, String element, int cost, int power) {
        return makeForward(name, element, cost, power, List.of());
    }

    static CardData makeForward(String name, String element, int cost, int power, List<ActionAbility> abilities) {
        return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                abilities, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /**
     * Resolves everything on the Stack, top first, as the Stack does once both players have passed
     * on each entry ({@link MainWindow#resolveTopOfStack}).
     */
    static void resolveStack(MainWindow mw) {
        while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
    }

    /**
     * Has a mocked context resolve each "When you do so" payoff it is handed on itself, straight
     * away, as the Stack would once both players passed: a mock has no Stack to put it on. The
     * handover ({@link GameContext#triggerWhenYouDoSo}) is still recorded, so a test can verify the
     * payoff was deferred.
     */
    static GameContext resolvingPayoffsAtOnce(GameContext ctx) {
        doAnswer(i -> {
            i.<Consumer<GameContext>>getArgument(3).accept(ctx);
            return null;
        }).when(ctx).triggerWhenYouDoSo(any(), any(), anyInt(), any());
        return ctx;
    }

    static CardData makePlainBackup(String name, String element, int cost) {
        return new CardData(null, name, element, cost, 0, "Backup", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    static CardData makeSummon(String name, String element, int cost, String text) {
        return new CardData(null, name, element, cost, 0, "Summon", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    /** Builds a Forward carrying the given innate traits (e.g. CANNOT_BE_BROKEN). */
    static CardData makeForwardWithTraits(String name, String element, int power,
            Set<CardData.Trait> traits) {
        return new CardData(null, name, element, 3, power, "Forward", false, 0, false, false,
                traits, 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /** A Forward carrying {@code traits}, for the combat paths that read Brave / Haste. */
    static CardData makeTraitForward(String name, String element, int cost, int power,
            CardData.Trait... traits) {
        return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
                Set.of(traits), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /** Builds a Backup whose field ability grants power to its controller's Forwards. */
    static CardData makeBackupWithPowerGrant(String name, String element, String text) {
        return new CardData(null, name, element, 2, 0, "Backup", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(),
                CardData.parseFieldPowerGrants(text, "Backup"),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    /**
     * Skips a test that has a player name a Job on a machine without the app's own card database,
     * the one in its data folder ({@link scraper.AppPaths}). A named Job is an index into the Jobs
     * that database lists, so without it none can be named.
     */
    static void needsJobNames() {
        assumeFalse(NameSelectionDialogs.jobNames(msg -> { }).isEmpty(), "needs the app's card database");
    }

    /** Builds a card of the given type/element carrying a single {@code job}. */
    static CardData makeJobCard(String name, String element, String type, String job) {
        return new CardData(null, name, element, 3, 7000, type, false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                job, null, null, "");
    }

    /** Builds a Forward carrying {@code job} and the auto abilities parsed from {@code text}. */
    static CardData makeJobForwardWithAutos(String name, String element, int power,
            String job, String text) {
        return new CardData(null, name, element, 2, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                job, null, null, text);
    }

    static CardData makeFirion(int power) {
        return makeForward("Firion", "Fire", 2, power, CardData.parseActionAbilities(FIRION_TEXT));
    }

    /** Builds a real MainWindow (no window shown) with Firion on P2's field and a P1 attacker declared. */
    static MainWindow firionSetUp(CardState firionState, int firionPower, int attackerPower,
            List<CardData> p2HandCards) {
        MainWindow mw = new MainWindow();
        mw.placeCardInForwardZone(makeForward("Attacker", "Water", 3, attackerPower)); // P1 idx 0
        mw.placeP2CardInForwardZone(makeFirion(firionPower));                          // P2 idx 0
        mw.p2ForwardStates.set(0, firionState);
        mw.gameState.getP2Hand().addAll(p2HandCards);
        return mw;
    }

    // =========================================================================================
    // Hien 17-016L: "If you control 5 or more Fire Characters and/or Category XIV Characters,
    // Hien gains Haste."
    //
    // A count condition could only AND its filters together, so there was no way to express
    // "Fire OR Category XIV" — the text produced no IfControlBoost at all and Hien never gained
    // Haste. Count conditions now carry a list of alternatives, and the count is a union over one
    // pool: a card that is both Fire and Category XIV still only counts once.
    // =========================================================================================


    /**
     * Stubs {@link GameContext#effectiveHasElement} and {@link GameContext#effectiveHasJob} on a
     * mock context to answer from the printed {@link CardData}.
     *
     * <p>Needed by every mock-based test whose filter goes through those accessors. Mockito
     * answers {@code false} for an unstubbed boolean, so such a filter runs and matches nothing
     * — which reads as the effect having changed rather than as a missing stub, and is the trap
     * that makes converting a filter to the effective reading look like a regression.
     *
     * <p>The printed answer is the correct stand-in: a mock has no board, so no Element override
     * and no Job grant or strip can be standing on anything. A test that wants one of those has
     * to run against a real {@code MainWindow}, and by identity — the stores behind the effective
     * view are keyed by the instance, and {@code CardData} is a record.
     */
    static void stubPrintedJobAndElement(GameContext ctx) {
        when(ctx.effectiveHasElement(any(), any())).thenAnswer(inv -> {
            CardData c = inv.getArgument(0);
            return c != null && c.containsElement(inv.getArgument(1));
        });
        when(ctx.effectiveHasJob(any(), any())).thenAnswer(inv -> {
            CardData c = inv.getArgument(0);
            return c != null && c.hasJob(inv.getArgument(1));
        });
    }

    /** Builds a Forward with an element and a category (no job). */
    static CardData makeCategoryForward(String name, String element, String category) {
        return new CardData(null, name, element, 3, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, category, null, "");
    }

    // =========================================================================================
    // Samurai / Bard / Summoner: the CP_FIXED "extra cost" pattern — "If you cast [Name], you
    // may pay 《Element》《N》 as an extra cost." plus the paired "If you paid the extra cost,
    // [effect]" auto-ability clause.
    // =========================================================================================


    // The text half above has been right all along. What was missing is the delivery: every
    // printing of this shape in set 27 is a *Backup*, and the Backup entry path passed a hard
    // `false` where the Forward path threads the flag. The payment was offered and taken — the
    // play menu admits any CP_FIXED extra cost whatever the card type — and then had nowhere to
    // arrive, so all six of those abilities were dead: Summoner did nothing at all, and Samurai,
    // Bard, Red Mage, Machinist and Chemist did their unconditional lead-in and never the payoff.

    /** A Backup carrying an extra cost and the auto abilities parsed from {@code textEn}. */
    static CardData makeExtraCostBackup(String name, String element, String textEn) {
        return new CardData(null, name, element, 1, 0, "Backup", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(textEn), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, textEn);
    }

    static CardData summoner27064C() {
        return makeExtraCostBackup("Summoner", "Earth",
                "If you cast Summoner, you may pay 《Water》《3》 as an extra cost.[[br]]"
                + "When Summoner enters the field, if you paid the extra cost, your opponent "
                + "selects 1 Forward they control. Put it into the Break Zone.");
    }

    // =========================================================================================
    // "《Dull》, discard 1 card: Choose 3 cards in your opponent's Break Zone. Remove them from
    // the game. If the discarded card is of Water Element, also draw 1 card, then discard 1
    // card." — the single-branch, additive-only discard-element conditional attached as a
    // secondary effect after a "Choose ... Remove them from the game" primary.
    // =========================================================================================


    /** Stubs a single chosen Forward; Break Zone counts are stubbed per test. */
    static ForwardTarget stubChooseOneTarget(GameContext ctx) {
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
        return t;
    }

    // =========================================================================================
    // Cid (II): "When Cid (II) enters the field, you may search for 1 card with Warp and add it
    // to your hand." — the generic "search deck" pattern had no way to restrict results to cards
    // with the Warp trait, so this always failed to parse.
    // =========================================================================================


    static CardData makeForwardWithWarp(String name, String element, int cost, int power, int warpValue) {
        return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
                Set.of(), warpValue, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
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


    /** An action ability of P2's on the Stack, choosing {@code targets}. */
    static StackEntry p2AbilityChoosing(MainWindow mw, ForwardTarget... targets) {
        ActionAbility deal = CardData.parseActionAbilities("《1》: Choose 1 Forward. Deal it 5000 damage.").get(0);
        StackEntry entry = new StackEntry(makeForward("Caster", "Fire", 3, 7000), deal, false, 0, List.of(targets));
        mw.gameState.pushStack(entry);
        return entry;
    }

    static ForwardTarget p1Fwd(int idx) {
        return new ForwardTarget(true, idx, ForwardTarget.CardZone.FORWARD);
    }

    static boolean canUseOnlyAbility(MainWindow mw, CardData source) {
        return mw.canActivateAbility(source.actionAbilities().get(0), false, CardState.ACTIVE, 0, source, true);
    }

    // =========================================================================================
    // "Cancel unless opponent pays" (Dull-style) — Tier 1: "Choose 1 [Summon/ability]. If your
    // opponent doesn't pay 《N》, cancel its effect." and Tier 2: the standalone body of a
    // "chosen by opponent's Summons or abilities" auto-ability.
    // =========================================================================================


    /** A stack entry with no recorded targets, so controller-target filters leave it eligible. */
    static StackEntry stackEntry(boolean summon, boolean p1, boolean auto, boolean exBurst) {
        StackEntry e = mock(StackEntry.class);
        when(e.isSummon()).thenReturn(summon);
        when(e.isAutoAbility()).thenReturn(auto);
        when(e.isExBurstEntry()).thenReturn(exBurst);
        when(e.isP1()).thenReturn(p1);
        when(e.preSelectedTargets()).thenReturn(null);
        return e;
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

    /**
     * Resolves {@code blocker} on P2's side blocking P1's party in Forward slots 0 and 1, with the
     * blocker's controller answering {@code spread}. Returns the spread that landed.
     */
    static Map<Integer, Integer> p2BlocksP1Party(MainWindow mw, CardData blocker,
            Map<Integer, Integer> spread) {
        List<Map<Integer, Integer>> landed = new ArrayList<>();
        mw.resolvePartyBlockDamage(true, mw.partyMemberBaseCards(true, List.of(0, 1)), blocker,
                (live, power, onSpread) -> onSpread.accept(spread), landed::add);
        assertEquals(1, landed.size(), "the resolution completes exactly once");
        return landed.get(0);
    }

    static final String GLADIOLUS_TEXT =
            "If Gladiolus deals damage to a Forward, the damage increases by 2000 instead.";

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

    static final String MOG_VI_TEXT =
            "When Mog (VI) enters the field, draw 2 cards.[[br]] When Mog (VI) leaves the field, discard 2 cards from your hand.[[br]]"
            + "[[s]]Dusk Requiem[[/]] 《S》《Water》《Water》《Dull》: Choose 1 Forward. Reveal the top card of your deck. "
            + "If the revealed card's CP cost is an even number, return chosen Forward to its owner's hand. Add the revealed card to your hand. "
            + "If the revealed card's CP cost is an odd number, deal the chosen Forward 4000 damage, dull it and Freeze it. Add the revealed card to your hand.";

    // =========================================================================================
    // "Cannot be returned to its owner's hand by your opponent's Summons or abilities" family:
    //   • Krile (6-071H)     — action ability followup granting EOT return protection
    //   • Gilgamesh (1-207S) — named permanent field ability
    //   • Ritz (4-072H)      — blanket "Characters you control" field ability
    //   • Black Tortoise l'Cie Gilgamesh (10-069R) — compound dull/return/BZ protection clauses
    //   • Exodus (11-070R)   — EX Burst single-target buff upgrading to all Forwards at 5+ damage
    //   • Asura (23-039R)    — activate-all + return/power-decrease protection grants
    // =========================================================================================

    static CardData makeForwardWithText(String name, String element, int cost, int power, String textEn) {
        return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                CardData.parseActionAbilities(textEn), CardData.parseAutoAbilities(textEn),
                CardData.parseFieldAbilities(textEn, "Forward"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, textEn);
    }

    // =========================================================================================
    // Other "If your opponent doesn't control …" instances. Famed Mimic Gogo's self-break and
    // King/Queen of Eblan's attack restriction ride pre-existing ActionResolver machinery;
    // Kelger's cost-qualified variant extends the IfControlBoost condition with a minCost filter.
    // =========================================================================================

    /** Builds a Forward whose fieldAbilities are parsed from {@code text}. */
    static CardData makeFieldAbilityForward(String name, String text) {
        return makeFieldAbilityCard(name, "Fire", "Forward", text);
    }

    /** Builds a card of the given type/element whose fieldAbilities are parsed from {@code text}. */
    static CardData makeFieldAbilityCard(String name, String element, String type, String text) {
        return new CardData(null, name, element, 3, 7000, type, false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), CardData.parseFieldAbilities(text, type),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    /** Builds a Forward whose scalingSelfPowerBoosts (and fieldAbilities) are parsed from {@code text}. */
    static CardData makeScalingSelfForward(String name, String element, int power, String text) {
        return new CardData(null, name, element, 3, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
                List.of(), List.of(), CardData.parseScalingSelfPowerBoosts(text, "Forward", name),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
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

    /** An LB-deck Forward: {@code isLb} set, with an LB cost in face-down cards. */
    static CardData lbForward(String name, String element, int cost, int lbCost) {
        return new CardData(null, name, element, cost, 7000, "Forward", true, lbCost, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    // =========================================================================================
    // Breaktouch parity: "deals damage to a Forward, break it" and battle Breaktouch resolve
    // against a Monster/Backup acting as a Forward, not only real Forwards.
    // =========================================================================================

    /** Builds a Forward whose autoAbilities are parsed from {@code text}. */
    static CardData makeAutoAbilityForward(String name, String text) {
        return new CardData(null, name, "Fire", 3, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    // =========================================================================================
    // Counter-conditioned grants: "Each Forward you control with a [X] Counter on it gains
    // [+N power | \"ability\"]." (Legendary Turk, Kimahri, Tidus)
    // =========================================================================================


    static final String TIDUS_TEXT =
            "Each Forward you control with a Guardian Counter on it gains \"If this Forward is dealt "
            + "damage by abilities, reduce the damage by 5000 instead.\"[[br]]"
            + "When Tidus enters the field, choose 1 Forward. Place 1 Guardian Counter on it and Tidus.[[br]]"
            + "《Water》《1》: All the Forwards you control gain +1000 power until the end of the turn.";

    // =========================================================================================
    // Forward break rule process — a Forward must break when its power falls to meet or go below
    // its already-accumulated damage, not only when fresh damage lands on it.
    //
    // applyDamageToForward compares damage against power at the moment damage is dealt, so every
    // path that lowers power instead had to gain a check: reduceTarget, setTargetBasePower, and the
    // withdrawal of a field power grant when the granting card leaves the field.
    // =========================================================================================

    /** Places a Forward for P1 carrying {@code damage} already accumulated on it. */
    static void placeDamagedP1Forward(MainWindow mw, CardData fwd, int damage) {
        mw.gameState.getIdentity().put(fwd, true);
        mw.placeCardInForwardZone(fwd);
        mw.p1ForwardDamage.set(mw.p1ForwardCards.indexOf(fwd), damage);
    }

    // =========================================================================================
    // Lightning (15-041L) — "At the end of each of your turns, if each player has no cards in
    // their hands, Lightning deals your opponent 1 point of damage."
    //
    // The leading ".+?" of DEAL_PLAYER_DAMAGE_TO_OPPONENT used to swallow the whole "if each
    // player has no cards…" clause, so the damage fired unconditionally every end phase.
    // =========================================================================================

    static final String LIGHTNING_TEXT =
            "The cost required to cast Lightning is increased by 1 for each card in your opponent's hand."
            + "[[br]]   If you have 2 cards or less in your hand, Lightning gains +1000 power and Haste."
            + "[[br]]   At the end of each of your turns, if each player has no cards in their hands, "
            + "Lightning deals your opponent 1 point of damage.";

    // =========================================================================================
    // Printed source-scoped EX Burst suppression, the permanent counterpart to Shadow Lord
    // 12-071R's granted clause:
    //   Exdeath 1-122H            "Any card put in the Damage Zone due to Exdeath cannot use its EX Burst."
    //   Arborous Simulacrum 2-118C  same, restricted to cards "of cost 2 or less"
    //   Shadow Lord B-007         the "EX Bursts of cards … cannot be used" wording, printed
    // These are read straight off the source's field abilities — nothing is registered up front.
    // =========================================================================================

    /** Builds a Forward whose field abilities are parsed from {@code text}. */
    static CardData makeForwardWithFieldAbility(String name, int cost, String text) {
        return new CardData(null, name, "Dark", cost, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    // =========================================================================================
    // Back Attack — "Like Summons and abilities, this card can be played during either player's
    // Attack Phase or Main Phase."  The trait was parsed but inert: a Back Attack Character was
    // still restricted to its controller's own Main Phase, like any other Character.  It must now
    // share the Summons' cast timing — every priority window in either player's Main or Attack
    // Phase — while keeping every other cast requirement (cost, name conflict, slot, cast limit).
    // =========================================================================================


    /** Builds a card of any type with its Special Traits parsed from {@code text}, as the real ETL does. */
    static CardData makeTraitCard(String name, String element, String type, String text) {
        return new CardData(null, name, element, 3, 7000, type, false, 0, false, false,
                CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
                CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
                CardData.parseFieldAbilities(text, type),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    static void advanceTo(MainWindow mw, GameState.Player player, GameState.GamePhase phase) {
        mw.gameState.startFirstTurn(GameState.Player.P1);
        while (mw.gameState.getCurrentPlayer() != player || mw.gameState.getCurrentPhase() != phase) {
            mw.gameState.advancePhase();
        }
        mw.refreshPhaseTracker();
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


    /**
     * Seats {@code card} on P2's Forward row with its owner recorded. The owner matters here in a
     * way it does not for most placements: the uniqueness rule sends every copy to its owner's
     * Break Zone, and that lookup is by identity.
     */
    static void placeP2Forward(MainWindow mw, CardData card) {
        mw.gameState.getIdentity().put(card, false);
        mw.placeP2CardInForwardZone(card);
    }

    // =========================================================================================
    // Cast / play restrictions — Leo 16-126R and the "cannot play … due to Summons or abilities"
    // family (Graham 12-060R and five siblings).
    // =========================================================================================


    /** Places a Forward on P2's field carrying {@code damage} already accumulated on it. */
    static void placeDamagedP2Forward(MainWindow mw, CardData fwd, int damage) {
        mw.gameState.getIdentity().put(fwd, false);
        mw.placeP2CardInForwardZone(fwd);
        mw.p2ForwardDamage.set(mw.p2ForwardCards.indexOf(fwd), damage);
    }

    // =========================================================================================
    // Combat sub-steps track priority, not declarations. Declaring an attacker does not advance to
    // Declare Blockers — that only happens once both players have passed on the declaration, and
    // the same holds for the block: turn player, then opponent, then damage.
    // =========================================================================================

    /** Puts {@code mw} in the Attack Phase with {@code turnPlayerIsP1} to move, at Declare Attackers. */
    static void enterAttackDeclarationStep(MainWindow mw, boolean turnPlayerIsP1) {
        mw.gameState.startFirstTurn(turnPlayerIsP1 ? GameState.Player.P1 : GameState.Player.P2);
        mw.gameState.advancePhase();   // DRAW
        mw.gameState.advancePhase();   // MAIN_1
        mw.gameState.advancePhase();   // ATTACK
        assertEquals(GameState.GamePhase.ATTACK, mw.gameState.getCurrentPhase());
    }

    // =========================================================================================
    // A party attack sets pendingP2PartyIndices and leaves pendingP2AttackerIdx at -1, so every
    // attacker-side blocking restriction has to read the party rather than that single index —
    // otherwise the checks blew up on p2ForwardCards.get(-1) and no Forward ever came back as a
    // legal blocker, leaving "Take Damage" as P1's only move against a party.
    // =========================================================================================

    /** Opens the block step against a P2 party made of every P2 Forward on the field. */
    static void openPartyBlockStep(MainWindow mw) {
        List<Integer> party = new ArrayList<>();
        for (int i = 0; i < mw.p2ForwardCards.size(); i++) party.add(i);
        mw.pendingP2PartyIndices = party;
    }

    // =========================================================================================
    // Vayne 9-022L: All the Forwards opponent controls gain "At the end of your turn, if you don't
    // pay 《1》, break this Forward."  A continuous field grant, so it is read off Vayne at the
    // moment it fires; each granted Forward resolves its own copy, and "this Forward" means the
    // Forward that received the ability — not Vayne.
    // =========================================================================================

    static final String VAYNE_9_022L_TEXT =
            "All the Forwards opponent controls gain \"At the end of your turn, if you don't pay 《1》, "
            + "break this Forward.\"";

    static CardData makeVayne() {
        return makeFieldAbilityCard("Vayne", "Ice", "Forward", VAYNE_9_022L_TEXT);
    }

    // =========================================================================================
    // Attack-conditional action abilities ("...while X is attacking", "...while a party you control
    // is attacking") must stay usable after the attack is declared, while P1 holds priority before
    // passing with Next. The Attack button empties p1AttackSelection when it fires the declaration,
    // so the gate reads the declared attackers instead.
    // =========================================================================================


    /** Puts {@code mw} in P1's Attack Phase (ACTIVE → DRAW → MAIN_1 → ATTACK). */
    static void enterP1AttackPhase(MainWindow mw) {
        mw.gameState.startFirstTurn(GameState.Player.P1);
        mw.gameState.advancePhase();
        mw.gameState.advancePhase();
        mw.gameState.advancePhase();
        assertEquals(GameState.GamePhase.ATTACK, mw.gameState.getCurrentPhase());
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

    static final String PRISHE_14_128H =
            "If you cast Prishe, you may pay an extra 《Wind》《Earth》《1》.[[br]]   "
            + "When Prishe enters the field, if you paid the extra cost, reveal the top 5 cards of "
            + "your deck. Play up to 1 Wind Character or Earth Character of cost 5 or less among "
            + "them onto the field and return the other cards to the bottom of your deck in any "
            + "order.[[br]]   Damage 3 -- Prishe gains +1000 power and Brave.";

    // =========================================================================================
    // Sarah (FFL) 12-099R / 7-114H: searches that found nothing.
    //
    // Both failed in the regex, silently: a lazy group backtracked past its intended stopping
    // point and swallowed the rest of the sentence, so the search ran with a filter no card could
    // satisfy. The ability parsed, logged, and shuffled — it just never matched anything, which is
    // why the characterization test was blind to it.
    // =========================================================================================


    /** A Forward carrying a job and/or a category, the two things a search identifies cards by. */
    static CardData makeJobCategoryForward(String name, String job, String category) {
        return new CardData(null, name, "Fire", 3, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                job, category, null, "");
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


    /** A context whose target selection returns {@code picks}, with the progress flag modelled. */
    static GameContext ctxChoosing(List<ForwardTarget> picks) {
        GameContext ctx = mock(GameContext.class);
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.lastChosenTargets()).thenReturn(picks);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
                any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(picks);
        boolean[] progress = { true };
        doAnswer(i -> { progress[0] = true;  return null; }).when(ctx).resetEffectProgress();
        doAnswer(i -> { progress[0] = false; return null; }).when(ctx).markEffectFizzled();
        when(ctx.effectMadeProgress()).thenAnswer(i -> progress[0]);
        return resolvingPayoffsAtOnce(ctx);
    }

	// =========================================================================================
	// "Choose 1 … in your Break Zone. Put it on top of your deck."
	// The choose header was recognised but this followup was not, so the whole
	// ability resolved to a "followup not yet implemented" log line and did nothing.
	// =========================================================================================

	/** Stubs a single own-Break-Zone hit at index 0. */
	static ForwardTarget stubOwnBzHit(GameContext ctx) {
		ForwardTarget hit = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(new ArrayList<>(List.of(hit)));
		return hit;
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


	/** A Forward whose auto-abilities are parsed from {@code text}. */
	static CardData makeAutoAbilityForward(String name, String element, int power, String text) {
		return new CardData(null, name, element, 5, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** Seats {@code card} on P1's Forward row with its owner recorded, as a real game would. */
	static void placeP1Forward(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.placeCardInForwardZone(card);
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


	/**
	 * A board with <em>both</em> main decks stocked. Player damage draws the top card of the damaged
	 * player's deck into their damage zone and no-ops on an empty one, so P2 needs a real deck —
	 * which {@code initializeDeck} does not give it, its second argument being P1's Limit Break deck.
	 */
	static MainWindow chosenByBoard() {
		MainWindow mw = new MainWindow();
		mw.gameState.initializeDeck(
				List.of(makeForward("P1 Deck", "Fire", 2, 5000), makeForward("P1 Deck 2", "Fire", 2, 5000)),
				List.of());
		mw.gameState.initializeP2MainDeck(
				List.of(makeForward("P2 Deck", "Ice", 2, 5000), makeForward("P2 Deck 2", "Ice", 2, 5000)),
				new Random());
		return mw;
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

	static final String FARIS_REDIRECT =
			"Choose 1 Summon or ability that is choosing only Faris. You may choose another Water "
			+ "Forward you control to become the new target (The newly chosen Forward must be a valid choice).";

	static CardData makeFaris() {
		return makeForward("Faris", "Water", 4, 8000, CardData.parseActionAbilities("《0》: " + FARIS_REDIRECT));
	}

	/** A Summon entry belonging to {@code isP1} that has chosen exactly {@code targets}. */
	static StackEntry summonChoosing(CardData summon, boolean isP1, ForwardTarget... targets) {
		return new StackEntry(summon, null, isP1, 0, List.of(targets));
	}

	static ForwardTarget fwd(boolean isP1, int idx) {
		return new ForwardTarget(isP1, idx, ForwardTarget.CardZone.FORWARD);
	}

	/** An ability entry belonging to {@code isP1} that has chosen exactly {@code targets}. */
	static StackEntry abilityChoosing(CardData src, boolean isP1, ForwardTarget... targets) {
		return new StackEntry(src,
				CardData.parseActionAbilities("《Dull》: Choose 1 Forward. Break it.").get(0),
				isP1, 0, List.of(targets));
	}

	// =========================================================================================
	// Targets are chosen when an effect goes on the Stack, not when it resolves.
	//
	// This is the rule the whole redirect family depends on: "choose 1 Summon that is choosing
	// only X" can only mean anything if a Summon on the Stack has already chosen. Action
	// abilities always worked this way; Summons and auto-abilities used to choose at resolution,
	// which left Wicked Mask inert and Faris/Edge unable to catch the Summons they exist for.
	// =========================================================================================

	/** P2 casts {@code summon}: it chooses its targets and goes on the Stack, minus the overlay. */
	static void castSummon(MainWindow mw, CardData summon) {
		mw.pushSummonOnStack(summon, false, 0, 0, false, null, false);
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


	/** Puts {@code points} cards into P1's damage zone. */
	static void dealP1Damage(MainWindow mw, int points) {
		for (int i = 0; i < points; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
	}

	// =========================================================================================
	// Element-qualified Job/Category field grants: "The Ice Job Standard Unit Forwards you
	// control gain +2000 power." (3-040C DGS Trooper 1st Class). FIELD_GRANT_PATTERN carried a
	// Job/Category filter but no element, and FIELD_GRANT_BARE_PATTERN carried an element but no
	// Job/Category — so a text needing both fell between them and produced no grant at all. The
	// two filters stack: a card must clear both to be boosted.
	// =========================================================================================


	/** Puts a grant-carrying Backup into P1's first Backup slot, as the engine's field-grant scan expects. */
	static CardData placeP1GrantBackup(MainWindow mw, String grantText) {
		CardData backup = makeBackupWithPowerGrant("Granter", "Ice", grantText);
		mw.gameState.getIdentity().put(backup, true);
		mw.p1BackupCards[0] = backup;
		return backup;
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


	/** Builds a card whose field abilities and IfControlBoosts are both parsed from {@code text}. */
	static CardData makeIcbCard(String name, String element, String type, String text) {
		return new CardData(null, name, element, 3, 7000, type, false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, type),
				CardData.parseIfControlBoosts(text, type),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// Faris 18-012L: "When Faris enters the field or attacks, deal 1000 damage to all Forwards.
	// When Faris or a Job Warrior of Light Forward you control is dealt damage, choose up to 1
	// Forward opponent controls. Deal it 3000 damage.  Damage 3 -- When Faris enters the field,
	// you may search for 1 Job Warrior of Light other than Card Name Faris and add it to your hand."
	//
	// The middle ability is the watcher form of "is dealt damage". Every other printing of that
	// trigger names the card itself, so dispatch used to consult only the card that took the
	// damage; this one sits on Faris and watches damage dealt to her Warrior of Light stablemates,
	// so it fires only if the dispatch walks her controller's whole field.
	//
	// It fires per instance of damage, which is what makes it pay: her own first ability deals a
	// separate 1000 to every Forward, so a board of Warriors of Light answers with one 3000-damage
	// trigger each.
	//
	// Everything here is run from P2's seat. The trigger chooses its target as it goes on the
	// Stack, and that is a modal dialog for the human seat but the AI path for P2.
	// =========================================================================================


	/** A Job Warrior of Light Forward with no abilities of its own — something for Faris to watch. */
	static CardData makeWarriorOfLight(String name) {
		return makeJobForwardWithAutos(name, "Fire", 7000, "Warrior of Light", "");
	}

	/** The Forwards whose "is dealt damage" trigger is now waiting on the Stack, in push order. */
	static List<CardData> triggerSources(MainWindow mw) {
		return mw.gameState.getStack().stream().map(StackEntry::source).toList();
	}

	// =========================================================================================
	// "The Forwards opponent controls lose 2000 power for each Poison Counter on them."
	// (Gargas 17-045R) — the only printed counter grant that differs from the "Each Forward you
	// control with a [X] Counter on it gains …" family on both axes at once: it scales with the
	// counter count rather than paying out once at one or more, and it reaches across the field.
	// Both differences ride on CounterGrant, so the same accessor serves the whole family.
	// =========================================================================================

	static final String GARGAS_DEBUFF =
			"The Forwards opponent controls lose 2000 power for each Poison Counter on them.";

	// =========================================================================================
	// Four unrelated standing restrictions, one card each.
	//
	// Berserker 3-091C "cannot form parties" — a restriction on grouping, not on attacking: it
	// still attacks alone, so only a selection of two or more is barred.
	//
	// Elena 11-088R is phrased as a permission ("can only attack if …") with two arms that differ
	// in count and filter, so it is read directly rather than through ControlCondition. The second
	// arm's "other than Elena" is load-bearing: Elena is a Member of the Turks herself.
	//
	// Tulien 21-072H boosts battle damage from every Forward you control — the unfiltered form of
	// the Element-scoped boost that already existed.
	//
	// Ba'Gamnan 2-088C needed no wiring at all: DamageResolver has read this pattern since before
	// this session. Its test pins behaviour that was already correct, and the recognizer entry
	// closes a reporting gap.
	// =========================================================================================

	static final String ELENA_ATTACK_GATE =
			"Elena can only attack if you control 4 or more Forwards, "
			+ "or if you control a Job Member of the Turks Forward other than Elena.";

	/** A Forward carrying {@code job} whose field abilities are parsed from {@code text}. */
	static CardData makeJobFieldForward(String name, String element, String job, String text) {
		return new CardData(null, name, element, 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	// =========================================================================================
	// Mixed parties: a Monster or Backup that has become a Forward can party attack with Forwards.
	// Party members travel as slot codes (ForwardTarget#slotCode) — zone and index in one int, a
	// Forward's code being its plain index — so every party list can name any of the three rows.
	// =========================================================================================


	/** P1's Monster zone gets {@code monster}, made a Forward of {@code power} until end of turn. */
	static void placeP1MonsterForward(MainWindow mw, CardData monster, int power) {
		mw.gameState.getIdentity().put(monster, true);
		mw.placeCardInMonsterZone(monster);
		mw.p1MonsterTempForwardPower.put(monster, power);
	}

	// =========================================================================================
	// Element-filtered grants that hand out more than power — Poppy 18-048R, whose three field
	// abilities boost a different element each. Two are "+1000 power and <Trait>", which the
	// bare grant pattern could not express (it stopped at the power) and the Job/Category pattern
	// would not reach (Poppy names no Job). The third grants a quoted ability rather than a trait,
	// which is stored as a condition-less IfControlBoost carrying a cost filter — that path
	// existed for Vaan 15-044L's Job form and only needed the element branch.
	// =========================================================================================


	/** Builds a Forward whose field power grants and IfControlBoosts are both parsed from {@code text}. */
	static CardData makeGrantForward(String name, String element, String text) {
		return new CardData(null, name, element, 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				CardData.parseIfControlBoosts(text, "Forward"),
				CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// "For each Forward other than Bartz you control with the same Job as Bartz, Bartz gains
	// +2000 power." (18-047H). Every other scaling filter resolves from card text — a Job name, a
	// Category, an element — but this one compares against whatever Jobs the source has *on the
	// field*, and Bartz's own enters-the-field ability names a third Job onto himself. So the
	// filter is carried as a flag and resolved at count time against permanentExtraJobMap, rather
	// than being frozen into a job string at parse time.
	// =========================================================================================

	static final String BARTZ_TEXT =
			"When Bartz enters the field, name 1 Job and 1 Element other than Light or Dark. "
			+ "Bartz gains named Job and Element. (This effect does not end at the end of the turn.)[[br]]"
			+ "   For each Forward other than Bartz you control with the same Job as Bartz, Bartz gains +2000 power.[[br]]"
			+ "   Bartz cannot be chosen by your opponent's Summons or abilities that share its Element.";

	/** Builds a Forward carrying {@code job} whose scaling self boosts are parsed from {@code text}. */
	static CardData makeJobScalingForward(String name, String element, int power,
			String job, String text) {
		return new CardData(null, name, element, 2, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), CardData.parseScalingSelfPowerBoosts(text, "Forward", name),
				List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	// =========================================================================================
	// "Summons and/or abilities of your opponent must choose X if possible." — a taunt, and the
	// targeting counterpart of the existing "Opponent must block X if possible". Seven card names
	// print it across ten printings, split between "and" and "or" with no difference in meaning,
	// so the pattern accepts both; Angeal 28-060R prints an abilities-only form that must leave
	// Summons free. Enforced by narrowing the eligible target set, so every pick the selection can
	// still make is a compelled one.
	// =========================================================================================


	// -----------------------------------------------------------------------------------------
	// The same compulsion on the redirect path. A redirect re-chooses what an entry already on the
	// Stack is pointing at, and its candidate pool screens for immunity but used not to screen for
	// a taunt — so "The newly chosen target must be a valid choice", printed on every effect that
	// offers a free pick, was being enforced with half the rule.
	//
	// Note the direction. Every such effect says "*another* target", so the entry's current target
	// is always excluded: a taunt card already being chosen is never in the pool, and this can only
	// pull a redirect ONTO a taunt, never forbid one that moves off it. Reuses the redirect
	// section's summonChoosing/fwd/makeFaris helpers.
	// -----------------------------------------------------------------------------------------

	/** An action-ability entry belonging to {@code isP1} that has chosen exactly {@code targets}. */
	static StackEntry abilityChoosing(boolean isP1, ForwardTarget... targets) {
		CardData src = makeForward("Prompter", "Fire", 2, 5000,
				CardData.parseActionAbilities("《0》: Choose 1 Forward. Deal it 1000 damage."));
		return new StackEntry(src, src.actionAbilities().get(0), isP1, 0, List.of(targets));
	}

	// =========================================================================================
	// Cu Chaspel 11-004C: "《Dull》: The damage dealt to Forwards opponent controls cannot be
	// reduced this turn." — the turn-scoped, source-agnostic relative of Adelard 17-001H.
	//
	// The activated ability already parsed and already reached disableOpponentDamageReduction.
	// What it could not do was stop the one reduction that ran ahead of the guard: a duplicate
	// FA_REDUCE_ABILITY_DAMAGE block sat above the "cannot be reduced" check in
	// modifyIncomingDamage, matching text that FA_DAMAGE_MODIFIER below the check already
	// handled. Three defects fell out of that one block, and removing it fixes all three:
	//
	//   * the reduction was applied twice, once by each matcher (Brute Bomber 28-019R);
	//   * it escaped every "cannot be reduced" route — Cu Chaspel, Adelard, and the per-sentence
	//     "This damage cannot be reduced." — because all three are checked below it;
	//   * its "Damage N --" gate lived only in the removed block, so the surviving matcher
	//     ignored the gate entirely (Siren (V) 22-098H, Tidus 26-112H, Brute Bomber).
	//
	// The golden file could not have caught any of this: it records parse outcome, pattern name
	// and description, and the description for these cards was already coming from the surviving
	// matcher. Only the damage arithmetic was wrong.
	// =========================================================================================


	/** Puts {@code n} cards into {@code isP1}'s damage zone, for the "Damage N --" gates. */
	static void takeDamage(MainWindow mw, boolean isP1, int n) {
		List<CardData> zone = isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone();
		for (int i = 0; i < n; i++) zone.add(makeForward("Damage " + i, "Fire", 1, 1000));
	}

	// =========================================================================================
	// Auron 1-002R: "The Backups you control cannot be broken by your opponent's Summons or
	// abilities."
	//
	// Alone in the corpus on two counts: it filters on type with no Job/Category/Element/Card Name,
	// and it omits the "that don't deal damage" qualifier every other printing carries. Both are
	// handled by giving it its own pattern rather than loosening the shared one, whose required
	// filter and required qualifier are what keep it off the other 26 "cannot be broken" printings.
	//
	// The missing qualifier costs nothing: a Backup has no power, so it can never be broken by
	// damage, and the two wordings pick out the same set of breaks for it.
	//
	// Wiring it exposed a gap in breakTarget — off the Forward row it read traits straight off the
	// printed card, so no field-granted protection could reach a Backup at all.
	// =========================================================================================


	static ForwardTarget bkp(boolean isP1, int idx) {
		return new ForwardTarget(isP1, idx, ForwardTarget.CardZone.BACKUP);
	}

	// =========================================================================================
	// Daisy 18-060H: "If a Forward you control other than Daisy is dealt damage, the damage is
	// dealt to Daisy instead." — and Tidus 26-112H, the same effect filtered by card name rather
	// than by exclusion ("If a Card Name Yuna Forward you control is dealt damage…").
	//
	// A one-shot redirect map already existed for "the next damage dealt to A is received by B";
	// this is its continuous relative. Both are settled by DamageResolver.routeDamage, ahead of
	// modifyIncomingDamage, so it is the stand-in's own protections that apply to the damage rather
	// than the original target's. "Is dealt damage" names no source: battle damage moves too, in a
	// battle one on one, against a Monster acting as a Forward, and on either side of a party's.
	// =========================================================================================

	static final String DAISY_REDIRECT =
			"If a Forward you control other than Daisy is dealt damage, the damage is dealt to Daisy instead.";

	// =========================================================================================
	// Ace 16-002H: "When Ace attacks, Ace gains +1000 power for each different Element among
	// Characters you control until the end of the turn."
	//
	// Effect wiring. Same self-targeted frame as Noel above, but the multiplier counts distinct
	// Elements rather than cards, which no parser in the family read — the counted noun does not
	// follow "for each" directly, so the sibling parser cannot reach it and the ability was
	// unparsed. Multi-element Characters contribute each of their Elements, which is what makes
	// this a distinct count rather than a filtered card count.
	// =========================================================================================

	static final String ACE_16_002H_EFFECT =
			"Ace gains +1000 power for each different Element among Characters you control "
			+ "until the end of the turn.";

	// =========================================================================================
	// Board behaviour: Ellone 27-020R, whose action ability hands a Category VIII Forward two
	// permanent halves in one sentence — +2000 power and "When this Forward attacks, draw 1 card."
	//
	// Both halves outlast the turn, so a second use finds the first still standing and stacks on
	// it rather than replacing it. That is the whole point of paying for it twice, and it is only
	// reachable with a second copy of the card: the cost removes Ellone from the game.
	//
	// Everything sits on the P2 seat, as the Lich section above does — the AI answers the target
	// selection without a dialog, and dispatchSimultaneous only prompts for a resolution order
	// when P1 is the one controlling two or more simultaneous triggers.
	// =========================================================================================


	/** A Backup whose action abilities are parsed from {@code text}. */
	static CardData makeActionAbilityBackup(String name, String element, String text) {
		return new CardData(null, name, element, 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, "VIII", null, text);
	}

	// =========================================================================================
	// Board behaviour: three field abilities — Ark Angel EV 4-097H's "by a Character" incoming
	// damage reduction, and the "Damage 3 -- [Self] gains Brave and "…"" grants on Yumcax 18-067C
	// and Gilgamesh 18-074L, whose three halves (trait, multi-attack permission, quoted trigger)
	// each reach a different reader and all re-evaluate as the damage zone changes.
	// =========================================================================================


	/** A Forward built from its printed text, with every field-ability list parsed as a real card's is. */
	static CardData makeFieldTextForward(String name, String element, int power, String text) {
		return new CardData(null, name, element, 5, power, "Forward", false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, "Forward"),
				CardData.parseIfControlBoosts(text, "Forward"),
				CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false,
				CardData.parseMaxAttacksPerTurn(text, name),
				null, null, null, text);
	}

	/** Fills P1's damage zone to {@code points} and its deck with {@code deck} drawable cards. */
	static MainWindow boardWithP1Damage(int points, int deck) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1MainDeck().clear();
		mw.gameState.getP1Hand().clear();
		for (int i = 0; i < deck; i++) {
			CardData c = makeForward("Filler" + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1MainDeck().add(c);
		}
		for (int i = 0; i < points; i++) {
			CardData d = makeForward("Dmg" + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(d, true);
			mw.gameState.getP1DamageZone().add(d);
		}
		return mw;
	}

	// =========================================================================================
	// Cast taxes — "The cost required for [all players|your opponent] to cast X is increased by N."
	//
	// Ultimecia 18-105H prints both halves of the family on one card, and neither parsed before:
	// the affected player was hard-coded to "your opponent", and the spec had to be a positive
	// type list, so "cards other than a Backup" matched nothing.  Her second line is behind
	// "Damage 5 --", which FieldCostReduction had no way to record — the prefix simply sat in
	// front of a ^-anchored pattern and stopped it matching.  Garnet 28-098H shows the cost of
	// that gap in the other direction: her "Damage 3 -- … is reduced by 1" matched under find(),
	// which ignores the prefix, so the discount was live from turn one.
	//
	// Terra 1-046H prints "increases by 1" where every later card prints "is increased by 1".
	// Same effect, and it parsed as nothing at all.
	// =========================================================================================


	/** A Forward built from its printed text, with the cast-cost modifiers parsed alongside. */
	static CardData makeCostTextForward(String name, String element, int cost, String text) {
		return new CardData(null, name, element, cost, 7000, "Forward", false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, "Forward"),
				CardData.parseIfControlBoosts(text, "Forward"),
				CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(),
				CardData.parseFieldCostReductions(text, "Forward"),
				CardData.parseSelfCostModifiers(text),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// Nine 13-123L: "You can dull 1 active Fire Job Class Zero Cadet Forward you control and
	// 1 active Lightning Job Class Zero Cadet Forward you control (instead of paying the CP cost)
	// to cast Nine."
	//
	// The alternate-cost family could pay with Crystals, CP, a removed Backup or a Break Zone
	// removal, but not by dulling, so this sentence parsed as nothing and was reported as an
	// unrecognized field ability. It reuses DullForwardCost — the same record ability costs use —
	// so the filters and the eligibility test are the ones already written.
	//
	// The two clauses have to be solved together. A Fire/Lightning Cadet matches both and can only
	// be dulled once, so checking each clause on its own would call a board with one such Forward
	// payable.
	// =========================================================================================

	static final String NINE_13_123L_ALT_COST =
			"You can dull 1 active Fire Job Class Zero Cadet Forward you control and "
			+ "1 active Lightning Job Class Zero Cadet Forward you control "
			+ "(instead of paying the CP cost) to cast Nine.";

	static CardData nine() {
		return makeFieldTextForward("Nine", "Fire", 8000, NINE_13_123L_ALT_COST);
	}

	// =========================================================================================
	// "[Name] cannot leave the field due to your opponent's Summons or abilities."
	// Chaos B-001, Spiritus B-002, President Shinra B-029, Hojo B-030 — all Backups.
	//
	// Wider than the "cannot be broken" shield next to it: every way an opponent's effect could
	// move the card off the field is covered, so it is carried as its own printed trait and
	// consulted at each exit — break, remove from game, return to hand. What it does not cover is
	// anything that is not an opponent's Summon or ability: the controller's own effects, and
	// causes like combat damage or a cost its controller pays.
	// =========================================================================================


	/** A Backup built from its printed text, with traits and field abilities parsed. */
	static CardData makeTextBackup(String name, String element, String text) {
		return new CardData(null, name, element, 2, 0, "Backup", false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, "Backup"),
				CardData.parseIfControlBoosts(text, "Backup"),
				CardData.parseFieldPowerGrants(text, "Backup"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	static ForwardTarget p1Backup(int slot) {
		return new ForwardTarget(true, slot, ForwardTarget.CardZone.BACKUP);
	}

	// =========================================================================================
	// Kam'lanaut 18-072C: "Kam'lanaut cannot be chosen by a Multi-Element Forward's ability."
	//
	// The narrowest immunity in the family, and the only one that reads the card doing the
	// choosing rather than the card being chosen. Both halves of "Multi-Element Forward" are
	// load-bearing: a Summon is not a Forward, so it is never caught however many Elements it
	// carries, and a single-Element Forward's ability is ordinary.
	//
	// No player is named, so — like "cannot be chosen by Summons" and unlike the "by your
	// opponent's ..." printings — it also stops Kam'lanaut's own controller.
	// =========================================================================================

	static final String KAMLANAUT_18_072C_IMMUNITY =
			"Kam'lanaut cannot be chosen by a Multi-Element Forward's ability.";

	static CardData kamlanaut() {
		return makeForwardWithText("Kam'lanaut", "Light", 4, 8000, KAMLANAUT_18_072C_IMMUNITY);
	}

	// =========================================================================================
	// King 9-010R: "You can discard 1 Job Class Zero Cadet (instead of paying the CP cost) to
	// play King from your hand onto the field."
	//
	// The discard alt cost already existed for False Hero 18-087C's "… to cast False Hero", but
	// two things kept King's from working. His tail is the "play … from your hand onto the field"
	// wording, which the pattern did not carry; and the entry was only ever looked for on cards
	// already on the field. Both corpus printings put the sentence on the card the cost buys —
	// which is in hand at the moment it matters, so the field scan could never see it. False
	// Hero's cost parsed and was reported as recognized, but was never actually offered.
	// =========================================================================================

	static final String KING_9_010R_ALT_COST =
			"You can discard 1 Job Class Zero Cadet (instead of paying the CP cost) "
			+ "to play King from your hand onto the field.";

	// =========================================================================================
	// Threshold self-grants that read something other than the board's card counts.
	//
	// Galuf 3-077H  "If you have 4 or more cards in your hand, Galuf gains +2000 power."
	//               "If you have 5 or more cards in your hand, Galuf gains Brave."
	// Kefka 3-079H  "If you control 3 or more different Element Backups, Kefka gains +3000 power."
	//               "If you control 5 or more different Element Backups, Kefka gains Brave."
	//
	// Both print one line per threshold, so each card carries two independent IfControlBoosts that
	// switch on at different points — the power one alone between the thresholds, both above.
	//
	// IfControlBoost already had a hand-size condition, but only as a ceiling ("N cards or less",
	// Zidane-style); Galuf's is a floor and the comparison runs the other way, so it needed its
	// own field rather than a reused one. Kefka counts DISTINCT Elements among his Backups, which
	// is not the same question as the count of Backups that share no Element (the condition next
	// to it): two Fire Backups and an Ice one are 3 Backups but only 2 Elements.
	// =========================================================================================


	/** Puts {@code n} throwaway cards into P1's hand. */
	static void fillP1Hand(MainWindow mw, int n) {
		mw.gameState.getP1Hand().clear();
		for (int i = 0; i < n; i++) mw.gameState.getP1Hand().add(makeForward("Card" + i, "Fire", 1, 1000));
	}

	// =========================================================================================
	// Kimahri 1-103C: "Kimahri gains Elements of all the Characters opponent controls except
	// Light and Dark."
	//
	// Unlike "[Name] has all the Elements except X", which names a fixed set once and for all,
	// this is a standing query over the other side of the board — the Elements it grants change
	// as the opponent's Characters come and go. So it cannot be answered on the card, and instead
	// widens MainWindow's effectiveElements, which is what board-aware Element comparisons
	// already go through.
	// =========================================================================================

	static final String KIMAHRI_1_103C_TEXT =
			"Kimahri gains Elements of all the Characters opponent controls except Light and Dark.";

	/** Kimahri as printed: an Earth Backup whose only text is the Element-gaining ability. */
	static CardData kimahri() {
		return new CardData(null, "Kimahri", "Earth", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(),
				CardData.parseFieldAbilities(KIMAHRI_1_103C_TEXT, "Backup"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, KIMAHRI_1_103C_TEXT);
	}

	// =========================================================================================
	// Ravana, Savior of the Gnath 14-087L: "Ravana, Savior of the Gnath cannot gain Brave."
	//
	// A restriction on *gaining*, not on having. It sits beside "can attack 4 times in the same
	// turn", and Brave (attacking without dulling) is what would make that unbounded — so the
	// card bars the grant rather than removing a trait. Ravana prints no Brave of his own, but the
	// distinction is still the one the wording makes, and it is what separates this from the
	// "lose Haste" printings, which strip a trait already held.
	//
	// The suppression therefore applies only to the granted sources — temp traits, permanent
	// grants and conditional field grants — and leaves a printed trait alone.
	// =========================================================================================

	static final String RAVANA_14_087L_TEXT =
			"Ravana, Savior of the Gnath can attack 4 times in the same turn.[[br]]"
			+ "Ravana, Savior of the Gnath cannot gain Brave.";

	static CardData ravana() {
		return makeForwardWithText("Ravana, Savior of the Gnath", "Lightning", 5, 9000, RAVANA_14_087L_TEXT);
	}

	// =========================================================================================
	// Sin 14-045H — "During your opponent's turn, the Forwards opponent controls cannot use
	// action abilities." — and Charlotte 27-128S, who prints it with no turn clause.
	//
	// Doubly scoped, and both halves point at the same player — the one who does NOT control Sin.
	// It binds that player's Forwards, and only while the turn is theirs, which is what makes it
	// a tax on responding to Sin's controller rather than a blanket lock. Enforced in
	// canActivateAbility, the single gate the ability menu and the AI both pass through.
	//
	// Charlotte drops the turn clause and keeps everything else, so the two are one pattern with
	// the clause captured as a group rather than two patterns. Reading it as a group is the point:
	// matched as an optional literal and thrown away, Charlotte would have silently inherited Sin's
	// timing and gone quiet on half the turns she is supposed to bind.
	//
	// Action abilities only: under rule 6-1-1 a Special Ability is its own kind of ability, not a
	// form of action ability.
	// =========================================================================================

	static final String PLAIN_ACTION_ABILITY =
			"《Dull》: Choose 1 Forward. Deal it 4000 damage.";

	// =========================================================================================
	// A card's own name in its own text refers to that card, not to every printing sharing it
	//
	// The break-zone dispatch is the one trigger family that scans the whole board, because its
	// subjects may name somebody else ("a Forward you control", "Geomancer"). That scan ended in
	// a bare name compare, so a self-named subject answered for any card with the same name:
	// blocking with Dark Knight 1-054C and losing it fired the opposing Dark Knight 1-055C's
	// "Dark Knight deals you 1 point of damage" — a card reading a stranger's death as its own,
	// and damaging the wrong player for it.
	//
	// Every other trigger family is already safe by construction: they consult only the abilities
	// of the card that entered, attacked or departed, so the name compare there is a self-check.
	// =========================================================================================

	static final String DARK_KNIGHT_1_055C =
			"When Dark Knight is put from the field into the Break Zone, "
			+ "Dark Knight deals you 1 point of damage.";

	/**
	 * The auto-abilities the break put on the Stack, by the card each belongs to. A trigger that
	 * fires is pushed rather than resolved, so this is what "it fired" looks like from outside.
	 */
	static List<CardData> triggeredSources(MainWindow mw) {
		return mw.gameState.getStack().stream()
				.filter(StackEntry::isAutoAbility).map(StackEntry::source).toList();
	}

	/** Puts {@code card} on {@code isP1}'s Forward row and takes it straight off, as a break does. */
	static CardData broken(MainWindow mw, boolean isP1, CardData card) {
		if (isP1) { placeP1Forward(mw, card); mw.p1ForwardCards.remove(card); }
		else      { placeP2Forward(mw, card); mw.p2ForwardCards.remove(card); }
		return card;
	}

	// =========================================================================================
	// Vermilion Bird l'Cie Caetuna 6-010H: "If a Forward is dealt damage by your Fire Summon,
	// the damage increases by 1000 instead." — read on the CASTER's side, so it boosts the
	// Summon its controller cast rather than protecting the Forward being hit.
	// =========================================================================================

	static final String CAETUNA_6_010H =
			"If a Forward is dealt damage by your Fire Summon, the damage increases by 1000 instead.";

	// =========================================================================================
	// Damage-gated self grants: "Damage N -- [Self] gains [+P power] [traits] [and \"[quoted]\"]."
	// (Elle 13-088H, Ritz 11-063L, Charlotte 13-023R, The Fiend 20-114L)
	//
	// The power half of these had no reader at all: ActionResolverPower.tryParseFieldSelfPowerBoost
	// turns the same sentence into an effect, which is what an *ability* resolving it would run —
	// but a field ability is never resolved, so the coverage report's "OK" was hollow and the
	// Forward stood at its printed power. Read per query now, because the gate opens and shuts as
	// the damage zone fills.
	// =========================================================================================


	/** Builds a Forward whose fieldAbilities <em>and</em> fieldPowerGrants are parsed from {@code text}. */
	static CardData makeForwardWithPowerGrant(String name, String element, int power, String text) {
		return new CardData(null, name, element, 3, power, "Forward", false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), CardData.parseFieldPowerGrants(text, "Forward", name),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** Puts {@code n} cards into P1's damage zone, so a "Damage N --" gate can open. */
	static void giveP1Damage(MainWindow mw, int n) {
		for (int i = 0; i < n; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));
	}

	// =========================================================================================
	// Variable counter costs: "remove X [Name] Counters from [Self]:" (Lenna 12-109L, Leo 13-067L)
	//
	// The counter-cost pattern accepted only a literal count, so the whole ability failed to parse
	// as an action ability and fell through into the field-ability list. The effect half already
	// worked — Zemus 5-108L prints it verbatim behind a 《X》 CP cost — so what X means here is the
	// same xValue that cost produces, sourced from the counters spent instead of from CP.
	// =========================================================================================

	static final String LEO_13_067L_ABILITY =
			"《1》《Dull》, remove X Kingdom Counters from Leo: Choose 1 Forward other than Card Name "
			+ "Leo, Light or Dark in your Break Zone. If its cost is X, play it onto the field. "
			+ "You can only use this ability during your turn and only once per turn.";

	// =========================================================================================
	// Kain 13-073H: "Haste[[br]] When Kain enters the field from your hand, place 1 Brainwashing
	// Counter on Kain.[[br]] When Kain is put from the field into the Break Zone, if a Brainwashing
	// Counter is placed on Kain, play Kain from your Break Zone onto your opponent's field."
	//
	// Trigger reading + effect wiring. Neither half worked, and the first is why: "enters the field
	// from your hand" was not a trigger the auto-ability pattern knew. It matched the head of the
	// phrase as plain "enters the field", then failed on the comma it expects next, so the whole
	// sentence was dropped — Kain had one auto-ability instead of two, and no Brainwashing Counter
	// was ever placed for the second to ask about.
	//
	// The second half then needed three things. The gate is the article form of the counted counter
	// gate ("if a X Counter", not "if N or more"). The payoff is the far-side twin of Calbrena's
	// return above — the same by-identity move out of the Break Zone, onto the other player's field.
	// And the counter it asks about is gone by the time it resolves: counters are swept when a card
	// leaves the field, which happens before any put-into-the-Break-Zone trigger resolves, so the
	// gate has to read the card as it left. That is the rules' last known information, and Kain is
	// the corpus's only printing that needs it.
	// =========================================================================================

	static final String KAIN_13_073H =
			"Haste[[br]]   When Kain enters the field from your hand, place 1 Brainwashing Counter "
			+ "on Kain.[[br]]   When Kain is put from the field into the Break Zone, if a "
			+ "Brainwashing Counter is placed on Kain, play Kain from your Break Zone onto your "
			+ "opponent's field.";

	static CardData kain() {
		return makeForwardWithText("Kain", "Lightning", 2, 9000, KAIN_13_073H);
	}

	// =========================================================================================
	// Alba 12-075R: "When Alba enters the field or attacks, choose 1 card in your opponent's Break
	// Zone. Remove it from the game. If it is a Summon, Alba gains Haste until the end of the turn.
	// If it is a Character, Alba gains +3000 power until the end of the turn."
	//
	// Irvine's shape with the gate asking a different question: his counts what the removal took,
	// Alba's asks what the one card he took *was*. The sentence shape is the one 6-004C Kiros
	// prints, and the difference is where the grant lands — Kiros's "it also gains" goes to the
	// chosen card, Alba's goes to Alba. Every other printing of the shape says "it", so the subject
	// is what tells the two families apart.
	//
	// The gate has to read a card captured before the removal. lastChosenTargets() names Break Zone
	// rows, and by the time a secondary runs the removal has emptied one — so index 0 no longer
	// holds what was chosen, it holds whatever slid down into it. That is a wrong answer rather
	// than an empty one, which is why the removal branch snapshots.
	// =========================================================================================


	static CardData alba() {
		return makeForward("Alba", "Lightning", 2, 5000);
	}

	// =========================================================================================
	// The Fiend 20-114L — "During each turn, when your opponent casts a Summon for the first
	// time in that turn, cancel its effect."
	//
	// Read off the board as each Summon goes on the Stack rather than dispatched through the
	// "cast summon" trigger, which fires on the casting player's own side and only once the
	// Summon has already resolved — neither the side nor the timing this needs. The counting is
	// the caster's, not the carrier's: "the first time in that turn" asks how many Summons the
	// opponent has cast this turn, so a second one resolves even if the first went uncancelled.
	// =========================================================================================


	/** {@code isP1} casts a plain Summon; returns the Stack entry it produced. */
	static StackEntry cast(MainWindow mw, boolean isP1, String name) {
		mw.pushSummonOnStack(makeSummon(name, "Ice", 2, "Draw 1 card."), isP1, 0, 0, false, null, false);
		return mw.gameState.peekStack();
	}

	// =========================================================================================
	// The cast-a-Summon trigger family — three triggers, three different sides
	//
	// "When you cast a Summon" (Yuna 1-214S and ~20 others) belongs to the caster; "When your
	// opponent casts a Summon" (Lenne 1-215S, Ezel 4-053R, Gladiator 7-090C, Nelapa 23-014H) to
	// the player who did not cast; "When either player casts a Summon" (Clione 4-125C) to both.
	// All three normalised to one key and dispatched on the caster's field, so the opponent-side
	// printings fired for exactly the player their text excludes and never for the one it names.
	//
	// The trigger also moved from after the Summon resolved to the cast itself, which is both
	// what the text says and the only timing at which Clione's cancel can mean anything.
	// =========================================================================================


	// -- Clione's sub-effect ---------------------------------------------------------------
	// The two-sentence text is split by AutoAbilityTriggers.executePutSelfIntoBzIfDoSoAutoAbility,
	// which already handled the sacrifice half for the whole "put [self] into the Break Zone.
	// If/When you do so, …" family. Only "cancel the Summon's effect." had no parser, so that half
	// was logged as unrecognised and Clione sacrificed itself for nothing.
	//
	// That executor also used to offer P1 a Decline for every printing in the family. Nine of the
	// forty are mandatory — no printed "you may" — and Clione is one: refusing meant keeping it on
	// the field and dodging the cost of its own cancel.

	/** A Monster whose auto abilities are parsed from {@code text} — {@code makeFieldAbilityCard} omits them. */
	static CardData makeMonsterWithText(String name, String element, String text) {
		return new CardData(null, name, element, 2, 3000, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, "Monster"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// White Mage 13-042C / Black Mage 13-005C: "When [name] enters the field, turn over one card
	// at a time from the top of your deck until a [Element] or [Element] card is revealed. Add it
	// to your hand. Then, shuffle the other cards revealed and return them to the bottom of your
	// deck."
	//
	// Board behaviour. Twelve cards share this text, one per element pair, across two printings
	// that differ by the word "revealed". The rule worth pinning is the miss case: turning cards
	// over is not drawing, so exhausting the deck here must not put the player at risk of decking
	// out, and an already-empty deck is a legal no-op rather than a loss.
	// =========================================================================================


	/** Stacks {@code cards} so the first argument ends up on top of P1's deck. */
	static void stackP1Deck(MainWindow mw, CardData... cards) {
		mw.gameState.getP1MainDeck().clear();
		for (CardData c : cards) mw.gameState.getP1MainDeck().addLast(c);
	}

	// =========================================================================================
	// Shantotto: "If Shantotto is on the field, [it | Shantotto] gains Elements of Fire, Ice,
	// Wind, Earth, Lightning and Water." Two printings word the subject differently — 1-107L uses
	// the pronoun, the reprint Re-099L/1-107L spells the name out — and only the pronoun form was
	// being read, so the reprint granted nothing at all.
	//
	// The other half is what "gains Elements" means. It was driving CP production alone, which is
	// the narrower reading: producing CP of an Element does not make a card that Element, but
	// gaining one does. So the same list now also widens effectiveElements, where every board-aware
	// Element comparison already goes.
	// =========================================================================================

	static final String SHANTOTTO_PRONOUN =
			"If Shantotto is on the field, it gains Elements of Fire, Ice, Wind, Earth, Lightning and Water.";

	/** Shantotto as printed: an Earth Backup whose only text is the Element-gaining ability. */
	static CardData shantotto(String text) {
		return new CardData(null, "Shantotto", "Earth", 7, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Backup"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// The dealing-side damage boosts, filtered by something other than an Element.
	//
	// Both boost patterns had grown an Element filter first and a second filter later, and both
	// stopped there. Angeal 22-004H filters the Forward-scoped one by Job; Chelinka 7-054L filters
	// the Character-scoped one by Category, and Rapha 13-082C and Papalymo 5-159S filter it by Card
	// Name. Every one of them is the same boost with a different way of naming who carries it.
	//
	// Each new filter is a sibling arm rather than a relaxation of the Element group: making that
	// group optional would let a Job printing match with a null Element, and an Element-scoped card
	// would then boost every Forward on the field — the trap FA_FRIENDLY_FORWARD_BATTLE_DAMAGE_BOOST
	// is kept separate to avoid. Both readers of each pattern ask one shared covers() helper, so the
	// combat path and the ability path cannot come to different answers about the same printing.
	//
	// Papalymo also prints the imperative wording ("increase the damage by") where every other
	// printing is declarative ("the damage increases by"); the tail accepts both.
	// =========================================================================================


	/** A Backup in {@code category}, for the Character arm's reach past the Forward row. */
	static CardData makeCategoryBackup(String name, String element, String category) {
		return new CardData(null, name, element, 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, "");
	}

	// =========================================================================================
	// Gentiana 11-033R: "The dull Forwards opponent controls lose their abilities."
	//
	// Not the field-ability spelling of Halicarnassus 7-119H's "all the Forwards opponent controls
	// lose their abilities until the end of the turn". That one is a one-shot: it writes every
	// opposing Forward into lostAbilitiesCards and schedules the removal for end of turn. This one
	// carries no duration and a state filter, so it cannot be written in — a Forward it covers gets
	// its abilities back the instant it activates, and there is no event to hang that on.
	//
	// So membership in lostAbilitiesCards became part stored and part derived: contains() also asks
	// whether a standing suppression covers the card. That is what lets all 121 places that consult
	// the set honour this without any of them changing. The structural test comes first and is
	// cheap — active cards and non-Forwards are answered without touching a field.
	// =========================================================================================

	static final String GENTIANA_11_033R =
			"The dull Forwards opponent controls lose their abilities.";

	// =========================================================================================
	// Kefka 4-080L: "You can put a total of 3 Forwards or Monsters you control into the Break
	// Zone to play Kefka from your hand onto the field."
	//
	// An alternate cast cost of a kind the engine had not seen: it carries no "(instead of paying
	// the CP cost)" marker and leaves no CP to pay, because "to play Kefka from your hand onto the
	// field" already says what the payment buys. So it replaces the cost outright rather than
	// reducing it, and reports separately from altCpElements.
	//
	// "a total of" is the load-bearing phrase — three cards across the two rows in any mix, not
	// three of each.
	// =========================================================================================

	static final String KEFKA_ALT_COST =
			"You can put a total of 3 Forwards or Monsters you control into the Break Zone to play "
			+ "Kefka from your hand onto the field.";

	static CardData kefka() {
		return new CardData(null, "Kefka", "Dark", 8, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(KEFKA_ALT_COST, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, KEFKA_ALT_COST);
	}

	// -----------------------------------------------------------------------------------------
	// PR-171 Warrior of Light: "If you don't have any 《C》, Warrior of Light loses 20000 power."
	// His printed power is 20000, so without a Crystal he sits at 0 and the rule process moves him
	// to the Break Zone — a put, not a break, so "cannot be broken" does not save him and nothing
	// records a Forward as broken.
	// -----------------------------------------------------------------------------------------

	static final String WARRIOR_OF_LIGHT_TEXT =
			"If you don't have any 《C》, Warrior of Light loses 20000 power.";

	static CardData makeWarriorOfLight() {
		return new CardData(null, "Warrior of Light", "Light", 8, 20000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(WARRIOR_OF_LIGHT_TEXT, "Forward"),
				CardData.parseIfControlBoosts(WARRIOR_OF_LIGHT_TEXT, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, "I", null, WARRIOR_OF_LIGHT_TEXT);
	}

	// =========================================================================================
	// Ramza 7-104H prints three self-power gates at rising thresholds — Haste at 4000, Brave at
	// 6000, First Strike at 8000 — off a printed power of 2000, which clears none of them. The
	// card is built to unlock its own gates: its 《Lightning》 ability is +2000 power.
	//
	// So the threshold has to be read against *current* power, the same reading Hyoh 16-097H's
	// "You can only use this ability if Hyoh has 7000 power or more" already gets. Reading the
	// printed value would make all three sentences dead text on every board.
	//
	// These are continuous grants, not one-shots: the gate closes again when the power leaves.
	// =========================================================================================

	static final String RAMZA_7_104H =
			"If Ramza has 4000 power or more, Ramza gains Haste.[[br]] "
			+ "If Ramza has 6000 power or more, Ramza gains Brave.[[br]] "
			+ "If Ramza has 8000 power or more, Ramza gains First Strike.";

	static CardData ramza() {
		return new CardData(null, "Ramza", "Lightning", 1, 2000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(RAMZA_7_104H, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, RAMZA_7_104H);
	}

	/** P2 resolves {@code text} as an ability, or as a Summon with {@code asSummon}. */
	static void p2Resolves(MainWindow mw, String text, boolean asSummon) {
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		mw.currentResolutionIsSummon = asSummon;
		try {
			ActionResolver.parse(text, caster).accept(mw.buildGameContext(false));
		} finally {
			mw.currentResolutionIsSummon = false;
		}
	}

	// Bartz 3-065L: "Bartz has the Jobs of the Forwards you control. If Bartz has 3 Jobs or more,
	// Bartz gains Haste and First Strike. If Bartz has 5 Jobs or more, Bartz gains +3000 power,
	// Brave, and can attack twice in the same turn." The five-Job line was dropped outright — a
	// loose "can attack twice" skip took the whole sentence for a bare permission — and is read
	// now through the same gate machinery as Gilgamesh 7-088L's, with a Job count as the gate.

	static final String BARTZ_3_065L = "Bartz has the Jobs of the Forwards you control.[[br]] If Bartz has "
			+ "3 Jobs or more, Bartz gains Haste and First Strike.[[br]] If Bartz has 5 Jobs or more, Bartz gains "
			+ "+3000 power, Brave, and can attack twice in the same turn.";

	static CardData makeBartz() {
		return new CardData(null, "Bartz", "Wind", 5, 6000, "Forward", false, 0, false, false,
				CardData.parseTraits(BARTZ_3_065L, "Bartz"), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(BARTZ_3_065L), CardData.parseAutoAbilities(BARTZ_3_065L),
				CardData.parseFieldAbilities(BARTZ_3_065L, "Forward"),
				CardData.parseIfControlBoosts(BARTZ_3_065L, "Forward"),
				CardData.parseFieldPowerGrants(BARTZ_3_065L, "Forward"),
				List.of(),
				CardData.parseFieldCostReductions(BARTZ_3_065L, "Forward"),
				CardData.parseSelfCostModifiers(BARTZ_3_065L),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false,
				CardData.parseMaxAttacksPerTurn(BARTZ_3_065L, "Bartz"),
				"Freelancer", null, null, BARTZ_3_065L);
	}

	// =========================================================================================
	// Mayakov 15-121R: "The Job Dancer and Card Name Dancer you control cannot be chosen by your
	// opponent's abilities."
	//
	// The two halves are alternatives — a Job Dancer qualifies whatever it is called, a card named
	// Dancer qualifies whatever Job it has. FieldPowerGrant's job and card-name filters are
	// conjunctive, so this parses to two boosts, one per branch, the way Faris 21-114L's
	// "Job Pirate and Card Name Viking" base-power grant does.
	// =========================================================================================

	static final String MAYAKOV_15_121R =
			"The Job Dancer and Card Name Dancer you control cannot be chosen by your opponent's "
			+ "abilities.";

	/** Mayakov, with the boosts his sentence parses to actually attached. */
	static CardData mayakov() {
		return new CardData(null, "Mayakov", "Earth", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(MAYAKOV_15_121R, "Forward"),
				CardData.parseIfControlBoosts(MAYAKOV_15_121R, "Mayakov"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, MAYAKOV_15_121R);
	}

	// =========================================================================================
	// "When a Forward damaged by [self] is put from the field into the Break Zone on the same
	// turn, [effect]" — the trigger half of the family whose replacement half is Susano 14-011H.
	//
	// Galuf 15-066C, Tifa 23-012C  gain 《C》
	// Firion 16-120C               draw 2 cards
	// Delita 16-014R               gain 《C》, and over Characters rather than Forwards
	// Machina 3-022H               choose 1 Forward opponent controls, deal it 4000 damage
	// Zhuyu 5-011H                 activate itself and attack once more
	// Bahamut 24-015C              deal the opponent 1 point, and only for their Forwards
	// Cid Highwind 1-072R/1-073C   mill the opponent 2, worded "that took damage from" instead
	// Morrow 11-013R               Zhuyu's effect, handed to itself in quotes behind Damage 6
	// Palom 2-016R                 this trigger OR "deals damage to your opponent"
	//
	// Every effect already parsed; what none of them had was a trigger. AUTO_ABILITY_PATTERN's
	// break-zone arm stopped at "Break Zone" and then demanded the comma that "on the same turn"
	// stands in front of, so the whole sentence failed to match and the ability was dropped.
	//
	// The subject is what separates this from the plain break-zone trigger: it asks who dealt the
	// damage, which no filter over the departing card can answer. That is what
	// MainWindow.damagedBySourcesThisTurn is for, and why the record is cleared as a card arrives
	// on the field rather than as it leaves — these triggers fire on the way out and would find it
	// already gone.
	// =========================================================================================


	/**
	 * Has {@code damager} deal {@code victim} a non-lethal blow. Kept short of lethal so the test
	 * controls when the break happens, and so the damage that matters is unambiguously this one.
	 *
	 * <p>Watchers in this section sit on P2's field throughout. A P1-owned trigger resolves where
	 * it stands instead of waiting on the Stack, so {@link #triggeredSources} — which reads the
	 * Stack — would see nothing fire even when it did.
	 */
	static void damage(MainWindow mw, CardData damager, CardData victim, boolean victimIsP1) {
		mw.currentAbilitySource     = damager;
		mw.currentAbilitySourceIsP1 = false;
		List<CardData> row = victimIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		mw.applyDamageToForward(victimIsP1, row.indexOf(victim), 1000, true, false);
		mw.currentAbilitySource = null;
	}

	// =========================================================================================
	// Whether a Backup may dull itself for CP toward its own ability turns on one thing: whether
	// the ability's cost already spends that dull (CpPaymentUtils.sourceCanFundOwnAbility).
	//
	// Yotsuyu's "《Fire》《Dull》: …" was activating with no other Backup dulled and nothing
	// discarded — the CPU's planner did not know which card was paying, so it dulled Yotsuyu for
	// the 《Fire》 and the 《Dull》 cost then re-dulled the same already-dull card, one dull
	// settling both halves. The opposite error sat on the human side: AbilityPaymentDialog barred
	// the source unconditionally, so P1 could not dull a 《Dull》-free Backup for its own cost even
	// though the rules allow it — including a Backup the cost was about to sacrifice anyway
	// (1-053C Summoner), whose dull is free money. Both seats now read the one predicate.
	// =========================================================================================


	/** A vanilla Backup in P2's slot {@code idx}, active and unfrozen. */
	static CardData placeP2Backup(MainWindow mw, int idx, CardData card) {
		mw.p2BackupCards[idx]  = card;
		mw.p2BackupStates[idx] = CardState.ACTIVE;
		return card;
	}

	/** Runs the CPU's ability-cost planner, returning the planned Backup slots or null when unpayable. */
	static List<Integer> planAbilityPayment(MainWindow mw, ActionAbility ability, CardData source) {
		List<Integer>        backups      = new ArrayList<>();
		Map<Integer, String> backupElems  = new LinkedHashMap<>();
		List<Integer>        discards     = new ArrayList<>();
		Map<Integer, String> discardElems = new LinkedHashMap<>();
		boolean payable = new ComputerPlayer(mw).p2PlanAbilityPayment(
				ability, source, backups, backupElems, discards, discardElems);
		assertTrue(discards.isEmpty() || payable, "a failed plan commits nothing");
		return payable ? backups : null;
	}

	// =========================================================================================
	// The rest of what the 《S》 reservation left open: the other hand cost that competes with the
	// CP plan, which copy pays the 《S》, and the contract that makes a bailed payment visible.
	//
	// A discard cost is checked against the whole hand before planning starts
	// (MainWindow.discardCostSatisfied), and was then never reserved — so the CP planner could
	// spend the only card that met its filter, and the payment bailed with the Backups already
	// dulled, the hand already burned for CP and the ability already marked used. That one
	// terminates rather than looping, because the board changed; it just pays in full for nothing.
	//
	// Which copy pays a 《S》 is now one rule read from both ends (AutoAbilityTriggers.cheapest),
	// because the reserved slot is never handed to the payment — only agreement makes the
	// reservation mean anything.
	//
	// And executeP2AbilityActivation now answers whether the ability reached the stack, so a
	// bail-out of any kind moves the scan on instead of restarting it into the same ability.
	// =========================================================================================


	/** {@link #makeTraitCard} with an explicit cost, so the planner's cheapest-first order shows. */
	static CardData makeCostedTraitCard(String name, String element, String type, int cost,
			String text) {
		return new CardData(null, name, element, cost, 7000, type, false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, type),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// Cu Sith's "discard 3 cards, each of a different card type" — the set rule, held by both
	// players. The only printing in the corpus that carries the constraint.
	//
	// eachDifferentType constrains the selection rather than the card, so it lived only in P1's
	// picker, which enforces it by refusing the click. Everything else counted eligible cards and
	// stopped there: the availability gate offered the ability on a hand of three Forwards, P2's
	// payment paid it with them, and the reservation added by the branch above set the same three
	// aside. All four now read discardCostPayerIdxs, which answers with one slot per card type.
	//
	// The CP-competition cases below use a constructed 《1》《Dull》 version rather than Cu Sith's own
	// cost, which names no CP and so never reaches the planner's hand-spending at all.
	// =========================================================================================


	/** Fills P2's hand with {@code (name, type)} pairs, all Fire and all cost 1. */
	static void fillP2Hand(MainWindow mw, String... nameThenType) {
		for (int i = 0; i < nameThenType.length; i += 2)
			mw.gameState.getP2Hand().add(makeCostedTraitCard(
					nameThenType[i], "Fire", nameThenType[i + 1], 1, ""));
	}

	// =========================================================================================
	// Shinra Soldier 10-093C: "For each Job Shinra Soldier or Card Name Shinra Soldier in your
	// Break Zone, Shinra Soldier gains +1000 power."
	//
	// The Break Zone scaling parser read a Card Name and nothing else, so the Job half of this
	// printing was invisible and only the copies sharing his name counted. Job and name are
	// alternatives rather than both-required, and a Break Zone card satisfying either is one card,
	// not two — which is how matchesScalingFilter already reads a filter pair, so the count runs
	// through it.
	// =========================================================================================


	/** A Forward with a Job whose scaling boosts and field abilities are parsed from {@code text}. */
	static CardData makeJobScalingForward(String name, String job, int power, String text) {
		return new CardData(null, name, "Lightning", 3, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), CardData.parseScalingSelfPowerBoosts(text, "Forward", name),
				List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, "VII", null, text);
	}

	// =========================================================================================
	// "…put in your Break Zone from the field during this turn" — Rydia 17-083C, Maenad 25-032C,
	// Muraga Fennes 14-073R and Regis 12-122L, the whole family of it.
	//
	// A Break Zone choice narrowed to what arrived there from the field on this turn. A card in the
	// Break Zone carries no record of how or when it got there, so the answer is a per-turn arrival
	// set filled at MainWindow.addToBreakZone — the one point every field-to-Break-Zone route
	// converges on, and the one that knows the card actually arrived rather than being redirected
	// to the RFG zone on the way.
	//
	// Until this existed the phrase matched nothing: the choice ran as far as "Break Zone", the
	// leftover "from the field during this turn" met no followup separator, and the whole selection
	// failed — which handed the trailing sentence to a find()-based parser and resolved it with the
	// selection silently dropped. Rydia and Maenad replayed a Forward nobody had chosen.
	// =========================================================================================


	/** Resolves {@code text} as P2, whose selections the AI answers without a dialog. */
	static void resolveAsP2(MainWindow mw, String text, CardData source) {
		Consumer<GameContext> effect = ActionResolver.parse(text, source);
		assertNotNull(effect, "the printed wording has to parse for the rest of this to mean anything");
		effect.accept(mw.buildGameContext(false));
	}

	// =========================================================================================
	// Jack Garland 27-111L: "When Jack Garland enters the field, name 1 Job." / "At the end of
	// each of your turns, choose 1 Forward with the named Job. Remove it from the game."
	//
	// The only printing that separates naming a Job from spending it. The other seven name and
	// use it in one sentence — Shadow Lord breaks with it, Xande strips abilities with it — so
	// nothing had ever needed to remember a named Job, and "name 1 Job" prompted, logged the
	// answer and threw it away. The end-of-turn ability had nothing to refer to and did not parse.
	//
	// The Job is now recorded against the card that named it, by identity, so two Jack Garlands
	// name their own and neither reads the other's; it is dropped when he leaves the field.
	// At resolution the Job is substituted into the text and the rewritten sentence goes through
	// the ordinary chain, which is what makes every filter and followup the choose grammar
	// already knows work here for free.
	// =========================================================================================


	/**
	 * Fires a trigger and resolves what it queues. Auto abilities go on the stack and
	 * {@code resolveTopOfStack} is private and drives the UI, so the queued entries are run here
	 * the way the Ellone tests above run theirs — the dispatch is still the real one.
	 *
	 * <p>Only the entries this trigger added: putting Jack Garland on the field queues his entry
	 * trigger, and running that too would have him name a Job over the one the test set.
	 */
	static void fireAndResolve(MainWindow mw, Runnable trigger) {
		int alreadyQueued = mw.gameState.getStack().size();
		trigger.run();
		List<StackEntry> queued = List.copyOf(mw.gameState.getStack());
		for (StackEntry e : queued.subList(alreadyQueued, queued.size())) {
			Consumer<GameContext> effect =
					ActionResolver.parse(e.autoAbility().effectText(), e.source());
			if (effect != null) effect.accept(mw.buildGameContext(e.isP1()));
		}
	}

	// =========================================================================================
	// Lann 10-017R: "When Lann enters the field, choose 1 Monster that is also a Forward. Until the
	// end of the turn, it gains +5000 power and Brave."
	//
	// "Monster that is also a Forward" is a pool, not a card kind — a Monster only belongs to it
	// while some effect has made it a Forward for the turn. The choose grammar could not read the
	// phrase at all, so the choice failed and the trailing sentence was left for a find()-based
	// parser to claim: Relm 24-107L's "It gains +2000 power until the end of the turn" was read as a
	// self-boost, and lent the power to Relm instead of to the Monster she chose.
	// =========================================================================================


	/** A Monster on P2's field; {@code alsoForward} makes it a Forward for the turn as well. */
	static CardData placeP2Monster(MainWindow mw, String name, boolean alsoForward) {
		CardData c = new CardData(null, name, "Fire", 2, 3000, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1, null, null, null, "");
		mw.gameState.getIdentity().put(c, false);
		mw.placeP2CardInMonsterZone(c);
		if (alsoForward) mw.p2MonsterTempForwardPower.put(c, 3000);
		return c;
	}

	// =========================================================================================
	// Kain 15-048L: "At the end of each of your turns, if you don't have a 《C》, your opponent
	// gains control of Kain." — the drawback on a 2-cost 8000-power Forward.
	// =========================================================================================

	static final String KAIN_CRYSTAL_CHECK =
			"if you don't have a 《C》, your opponent gains control of Kain.";

	// =========================================================================================
	// Gulool Ja Ja 27-007H: "When Gulool Ja Ja deals damage to a Forward, choose 1 Forward opponent
	// controls other than that Forward. Deal it the same amount of damage. This effect will trigger
	// only once per turn."
	//
	// Two bugs in one card. The "deals damage to a Forward" dispatcher treated Breaktouch as its
	// *fallback* — anything the damaged-card path did not claim was read as "break it" — so Gulool
	// Ja Ja was breaking every Forward he damaged, a Breaktouch he does not print. And the echo
	// itself did nothing: neither of the things the sentence points at is in the text, since "that
	// Forward" is the card just damaged and "the same amount" is how much it took.
	//
	// Both facts belong to the event, so they are substituted into the sentence and the result goes
	// through the ordinary chain — the exclusion becomes a card-name filter, which is the only
	// exclusion the choose grammar has.
	// =========================================================================================

	static final String GULOOL_JA_JA_TEXT =
			"When Gulool Ja Ja deals damage to a Forward, choose 1 Forward opponent controls other "
			+ "than that Forward. Deal it the same amount of damage. "
			+ "This effect will trigger only once per turn.";

	/** Gulool Ja Ja on P1's field with two opposing Forwards to damage. */
	static MainWindow gulool() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Gulool Ja Ja", GULOOL_JA_JA_TEXT));
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		placeP2Forward(mw, makeForward("Other", "Fire", 3, 7000));
		return mw;
	}

	// =========================================================================================
	// Garland 17-004C: "If you control a Forward of cost 2 or less, Garland gains +1000 power and
	// Brave."
	//
	// The condition parser reads a power floor ("of power N or more") but had no cost clause at
	// all, and its pattern is anchored: "a Forward of cost 2 or less" matched as far as "a Forward"
	// and then failed on the anchor, so the condition came back null and the whole boost was
	// dropped. A cost ceiling is now a filter of its own, the mirror of the cost floor the
	// condition already carried for other readers.
	// =========================================================================================


	/** A Forward carrying an IfControlBoost parsed from {@code text}. */
	static CardData makeIfControlForward(String name, String element, int cost, int power, String text) {
		return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				CardData.parseIfControlBoosts(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// Four auto-abilities wired together, each blocked by a different kind of gap.
	//
	//   Shadow 21-007L   "if 1 or more Warp Counters are placed on Shadow, remove 1 Warp Counter
	//                     from Shadow for each Category VI Forward you control" - did not parse.
	//   Necron 12-021R   "choose 1 Character other than Necron you control. Its Element becomes
	//                     Dark." - the choose half parsed, the element change was dropped.
	//   Cyan 11-003R     the "or" printing worked; the Re-007C reprint's "and/or" did not.
	//   Reddas 2-072C    "the Forwards other than Reddas you control gain +1000 power" - the
	//                     mass-boost pattern required a leading "All", which Reddas does not print.
	// =========================================================================================

	static GameContext quietContext() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		return ctx;
	}

	static CardData shadow() {
		return makeForward("Shadow", "Fire", 5, 9000);
	}

	// =========================================================================================
	// Three Summons whose "if you do so / if not" shape the followup chain could not read.
	//
	//   Ifrit 5-003C     "You may discard 1 Card Name Ifrit ... If you do so, deal it 10000
	//                     damage. If not, deal it 5000 damage." - the pattern stopped at the
	//                     "if you do so" half, so the whole followup matched nothing and the card
	//                     did nothing at all: no prompt, no damage on either branch.
	//   Cuchulainn 10-110C  the hand-scaled power reduction worked; the "If its power has become
	//                     0 or less by the previous effect, draw 1 card" payoff was dropped.
	//   Ark 29-117H      "You may search for 1 Dark Forward and remove it from the game. If you
	//                     do so, break the chosen Forwards. If not, deal 8000 damage to the chosen
	//                     Forwards." - the split fed "remove it from the game" to the generic
	//                     chain, which removed the CHOSEN Forwards from the game outright, free.
	// =========================================================================================

	/** Mocks the whole 20-argument selection call, answering with {@code targets}. */
	static GameContext contextChoosing(List<ForwardTarget> targets) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(targets);
		return ctx;
	}

	// =========================================================================================
	// The rest of the "if you do so / if not" family, worked down the list after the three
	// Summons above.
	//
	//   Gilgamesh 1-129C     already resolved correctly - only its description said "? + Damage",
	//                        which is why it looked broken from the coverage report.
	//   Vanille 1-093H       did not parse at all.
	//
	// Bahamut Fury 1-190S and Madeen 29-116H, the two Summons of the family, are tested in
	// SummonBehaviorTest. Bahamut Fury's wording stays here as the "you may" sibling Zack's
	// section checks itself against.
	// =========================================================================================

	// --- Bahamut Fury 1-190S --------------------------------------------------------------

	static final String BAHAMUT_FURY_EFFECT =
			"Choose 1 Forward. You may discard 1 card from your hand. "
			+ "If you do so, deal it 7000 damage. If not, deal it 5000 damage.";

	// =========================================================================================
	// Five action abilities, each blocked by a different thing.
	//
	//   Ninja 2-114C       needed the Battle pairing read from either side of it.
	//   Amidatelion 15-022C  a whole-board trait strip that moves no power at all.
	//   Hope 23-051L       the independent-sentence rule split it and resolved only the removal,
	//                      so Hope left the game and never came back.
	//   Chocobo 7-055R     the +3000 lend worked; the promise to follow the borrower off the
	//                      field was dropped, making it a free boost.
	//   Terra 1-047R       the only printing of the damage doubler that omits "instead".
	// =========================================================================================


	// --- Amidatelion 15-022C --------------------------------------------------------------

	static final String AMIDATELION_EFFECT =
			"Until the end of the turn, all the Forwards opponent controls lose Haste, First Strike and Brave.";

	@SuppressWarnings("unchecked")
	static ArgumentCaptor<Consumer<GameContext>> captorForConsumer() {
		return (ArgumentCaptor<Consumer<GameContext>>) (ArgumentCaptor<?>) ArgumentCaptor.forClass(Consumer.class);
	}

	// --- Chocobo 7-055R -------------------------------------------------------------------

	static final String CHOCOBO_EFFECT =
			"Choose 1 Forward other than Chocobo. It gains +3000 power until the end of the turn. "
			+ "When that Forward leaves the field this turn, put Chocobo into the Break Zone.";

	/** Lends on P2, whose Stack entries wait for {@code resolveStack}, and returns the borrower. */
	static CardData chocoboLendsOnP2(MainWindow mw, CardData chocobo) {
		CardData ally = makeForward("Ally", "Wind", 3, 7000);
		placeP2Forward(mw, chocobo);
		placeP2Forward(mw, ally);
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(CHOCOBO_EFFECT, chocobo).accept(ctx);
		assertEquals(10000, mw.effectiveP2ForwardPower(1), "the lend landed on the Forward chosen");
		return ally;
	}

	/** Returns {@code card} to its owner's hand and plays the same card back onto its owner's field. */
	static void leaveAndReplay(MainWindow mw, CardData card, boolean ownerIsP1) {
		assertTrue(mw.buildGameContext(true).returnCardToOwnersHandIfOnField(card));
		assertTrue((ownerIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).remove(card),
				"returned to its owner's hand");
		if (ownerIsP1) placeP1Forward(mw, card); else placeP2Forward(mw, card);
	}

	// =========================================================================================
	// Four more action abilities. Three of the four already "parsed" while doing the wrong
	// thing, which is the failure mode the coverage report cannot see:
	//
	//   Neon 29-012H     did not parse at all.
	//   Biggs 4-090R     gave +1000 and dropped the upgrade, so controlling Wedge did nothing.
	//   Terra 29-033L    read as ChooseCharacter over a Break Zone Summon plus a stray
	//                    remove-from-game - it never made the Summon castable.
	//   Seer 29-107C     dealt its power and ignored the Summon discard that doubles it.
	// =========================================================================================


	static final String EMPEROR_12_029L =
			"if you have 2 or more Card Name The Emperor in your Break Zone, your opponent "
			+ "discards 1 card from their hand.";
	static final String DOGA_13_120H =
			"if you have 9 or more Summons in your Break Zone, you may cast 1 Summon from your "
			+ "hand without paying the cost.";

	// =========================================================================================
	// P2 Warp casts.  MainWindow.executeP2WarpPlay had been written but never called: the commit
	// that generalized Warp to both seats did the resolution half (counter ticking, the RFP zone
	// UI, the placed/counter-removed triggers) and left the entry half unbuilt, so P2's Warp zone
	// could never be anything but empty.  ComputerPlayer.findWarpPlan is that entry: it runs as
	// findPlayPlan's last resort, once nothing in hand can be cast outright.
	// =========================================================================================

	/** A Forward carrying a Warp value and the printed Warp cost tokens {@code warpCost()} returns. */
	static CardData makeWarpForward(String name, String element, int cost, int warpValue,
			List<String> warpCost) {
		return new CardData(null, name, element, cost, 7000, "Forward", false, 0, false, false,
				Set.of(), warpValue, warpCost, null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	/** Puts an ACTIVE Backup of {@code element} in P2's slot {@code slot}. */
	static void giveP2Backup(MainWindow mw, int slot, String name, String element) {
		mw.p2BackupCards[slot]  = makeFieldAbilityCard(name, element, "Backup", "");
		mw.p2BackupStates[slot] = CardState.ACTIVE;
	}

	// =========================================================================================
	// Effect wiring — the round of cards whose selections are bounded by something other than a
	// count: Bahamut SIN 28-087H (how many modal actions you may take is bought at cast time),
	// Vincent 2-077L (a total-cost budget spent across the picks), Jecht 14-108H and Shelke
	// 16-029R (as many Stack entries as you like), plus two self-grants that outlast the turn
	// (Ramza 16-017R) or pay their own card for a compulsion (Azul 23-077H), and a check that
	// Legendary Turk 17-042R's counter restriction actually gates activation.
	// =========================================================================================


	static ActionAbility abilityOf(CardData card, int idx) {
		return card.actionAbilities().get(idx);
	}

	// =========================================================================================
	// Aemo 23-022R: "《Dull》, put Aemo into the Break Zone: Your opponent removes all their hand
	// from the game face down. Your opponent can look at these removed cards at any time. At the
	// end of the turn, your opponent adds them back to their hand. You can only use this ability
	// during your turn."
	//
	// A loan rather than a removal: the hand leaves and comes back intact, so what the card buys
	// is a turn in which the opponent has no hand to spend. The tests come in three parts -- that
	// the three sentences are claimed as one effect rather than split, that the cards go to and
	// come back from the right zone, and that "face down" is enforced against the player who is
	// not allowed to look.
	// =========================================================================================


	/** Puts {@code count} cards into P2's hand, registered as P2's so the RFG zone routes them. */
	static List<CardData> fillP2Hand(MainWindow mw, int count) {
		List<CardData> added = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			CardData c = makeForward("Held " + i, "Ice", i + 1, 1000 * (i + 1));
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
			added.add(c);
		}
		return added;
	}

	// =========================================================================================
	// Effect wiring — Palom 3-016H's Meteor, the one ability that hands each pick its own amount.
	//
	// "Choose up to 3 Forwards opponent controls. Deal 1 of them 6000 damage, 1 of them 4000
	// damage, and 1 of them 2000 damage." The Choose chain claimed it — one dialog, an unordered
	// set of targets, and a followup chain with no branch for this wording — so it reached the
	// "followup not yet implemented" fallback: it logged, chose nothing and dealt nothing.
	//
	// A single multi-select cannot express it even once a followup branch exists, because nothing
	// in the returned set says which Forward takes which amount; the mapping would fall to
	// selection order, which the board dialog neither shows nor lets the player control. So the
	// selection is one prompt per amount, each labelled with the damage it carries and each blind
	// to the Forwards the earlier prompts took.
	//
	// Every pick is made before any damage lands. Applying damage between prompts would let the
	// first break shift the slot index a later pick was recorded at — the same hazard
	// sortedByIdxDesc exists for, and the reason the picks come back as a batch.
	// =========================================================================================


	static GameContext.TieredDamagePick pick(int idx, int damage) {
		return new GameContext.TieredDamagePick(fwd(false, idx), damage);
	}

	// =========================================================================================
	// Ardyn 26-122H: "Damage 5 -- 《0》: Play Ardyn onto the field. When Ardyn enters the field,
	// Ardyn deals you 1 point of damage. You can only use this ability during your Main Phase and
	// if Ardyn is in the Break Zone."
	//
	// Parsing + board behaviour. Two things were wrong. The closing restriction was read as "a card
	// named Ardyn must be in your Break Zone while this ability is used from the field", which is
	// not something this ability can ever be: breakZoneOnly stayed null, and the Break Zone dialog
	// lists only abilities that have it, so nothing could ever activate it. Seventeen other
	// printings of the same sentence were dead for the same reason. Separately, the middle sentence
	// was picked up a second time as a standing "When Ardyn enters the field" auto-ability, so
	// casting Ardyn from hand dealt his controller a point of damage he never printed.
	// =========================================================================================

	static final String ARDYN_26_122H =
			"Put Ardyn into the Break Zone: Choose 1 Forward opponent controls. It loses 8000 power "
			+ "until the end of the turn.[[br]]Damage 5 -- 《0》: Play Ardyn onto the field. "
			+ "When Ardyn enters the field, Ardyn deals you 1 point of damage. You can only use this "
			+ "ability during your Main Phase and if Ardyn is in the Break Zone.";

	static ActionAbility ardynBreakZoneAbility() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(ARDYN_26_122H);
		assertEquals(2, abilities.size());
		return abilities.get(1);
	}

	// =========================================================================================
	// 4-132R Tonberries: "Put Tonberries into the Break Zone: Choose 1 Forward. It loses 2000 power
	// until the end of the turn." (AI activation.)
	//
	// Found in playtesting: with no Forward on P1's side, the CPU turned its 4-142R Malboro into a
	// Forward, then put Tonberries into the Break Zone to shrink it. The gate that holds a harmful
	// ability back while P1 has no Forward (abilityHarmsChosenTarget) knew damage only.
	// =========================================================================================


	/** Whether the CPU holds back the action ability of a P2 Forward {@code name} printing {@code text}, placed on {@code mw}. */
	static boolean harmWouldOnlyHitP2(MainWindow mw, String name, String text) {
		CardData source = makeForwardWithText(name, "Water", 2, 5000, text);
		placeP2Forward(mw, source);
		return new ComputerPlayer(mw).harmWouldOnlyHitP2(source.actionAbilities().get(0), source);
	}

	// =========================================================================================
	// Vallaide 22-020R: "《1》: Choose 1 Forward. It gains \"When this Forward is dealt damage,
	// break this Forward.\" until the end of the turn."
	//
	// Effect wiring + board behaviour. The choose header parsed and the grant did not, so the
	// ability logged "followup not yet implemented" and the chosen Forward walked away unharmed.
	// The grant watches the receiving side of any damage at all, which is what separates it from
	// the Breaktouch grant beside it: that one watches the Forward that *deals* battle damage.
	// =========================================================================================

	static final String VALLAIDE_22_020R_ABILITY =
			"Choose 1 Forward. It gains \"When this Forward is dealt damage, break this Forward.\" "
			+ "until the end of the turn. You can only use this ability once per turn.";

    // =========================================================================================

    // =========================================================================================
    // Blade Beam (Cloud 4-145H, Machina 3-022H) — the blow and the splash
    //
    // "Choose 1 Forward opponent controls. Deal it 8000 damage, and deal 4000 damage to all the
    // other Forwards opponent controls." The two clauses are joined by a comma, so the choose
    // chain's sentence split never separated them and there was no secondary for the splash to be
    // parsed as; the plain damage followup then find()-matched "Deal it 8000 damage" on its own and
    // claimed the whole text. Both cards dealt the 8000 and dropped the 4000 entirely.
    //
    // The splash resolves against cards, not indices. The blow can break the Forward it is dealt
    // to, and that renumbers the row every later index would be read against.
    // =========================================================================================

    static final String BLADE_BEAM_EFFECT =
            "Choose 1 Forward opponent controls. Deal it 8000 damage, "
            + "and deal 4000 damage to all the other Forwards opponent controls.";

    // =========================================================================================
    // Abilities on "the Forward blocking [card]": 1-112R Delita, 4-020R Marche, 5-112R Naghi by a
    // choice, 8-148S Yugiri and 9-099R Livia without one. They are used in the priority round after
    // the block (rule 10.1.3.6), and a blocked party is blocked as one Character (10.1.3.4), so its
    // blocker is blocking every member.
    // =========================================================================================

    static final List<String> ON_THE_BLOCKER = List.of(
            "《0》: Choose 1 Forward blocking Hero. Break it.",
            "《0》: Choose 1 Forward blocking a Job Class Zero Cadet. Break it.",
            "《0》: Break the Forward that blocks Hero.");

    /** {@code isP1}'s Hero, a Class Zero Cadet with {@code text}, beside a Pal who is neither. */
    static CardData heroBesidePal(MainWindow mw, boolean isP1, String text) {
        CardData hero = makeTextCard("Hero", "Fire", "Forward", 3, 5000, "Class Zero Cadet", text);
        for (CardData c : List.of(hero, makeForward("Pal", "Fire", 3, 5000)))
            if (isP1) placeP1Forward(mw, c); else placeP2Forward(mw, c);
        return hero;
    }

    static MainWindow inAttackOf(boolean p1) {
        MainWindow mw = new MainWindow();
        mw.gameState.startFirstTurn(p1 ? GameState.Player.P1 : GameState.Player.P2);
        while (mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK) mw.gameState.advancePhase();
        return mw;
    }

    static boolean heroCanUseIt(MainWindow mw, CardData hero, boolean isP1) {
        return mw.canActivateAbility(hero.actionAbilities().get(0), false, CardState.DULL, 0, hero, isP1);
    }

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — the cast-payment gate family, and the auto abilities that hang off it.
	//
	// Every member asks the same kind of question — what was spent to put this card on the field —
	// and every one of them used to be dropped. The gate is a prefix over the whole effect, and
	// each parser below it matches with find(), so the guarded half was claimed off the gate's
	// tail and run whatever the payment had been: 7-029H Kefka froze the opponent's board on any
	// cast, 7-046R Vata activated its Wind Backups on any cast, 9-021R Varis searched on any cast.
	//
	// The new members read card-scoped context queries rather than the seat-wide payment record,
	// for the reason the Livia section above gives: nothing clears that record when a card reaches
	// the field without being paid for, so a seat-wide read lets such a card inherit the previous
	// cast's payment and pass a gate it never met.
	// =========================================================================================


	/** A mock context that answers every gate query {@code false} / {@code 0} unless restubbed. */
	static GameContext gateCtx() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		return ctx;
	}

	// ----- the payment record the Thancred gate reads -----------------------------------------

	/** Casts {@code card} from P1's hand, paying by dulling every Backup seated ahead of it. */
	static MainWindow castPayingWithBackups(CardData card, CardData... backups) {
		MainWindow mw = new MainWindow();
		List<Integer> slots = new ArrayList<>();
		for (int i = 0; i < backups.length; i++) {
			mw.gameState.getIdentity().put(backups[i], true);
			mw.p1BackupCards[i]  = backups[i];
			mw.p1BackupStates[i] = CardState.ACTIVE;
			slots.add(i);
		}
		mw.gameState.getP1Hand().add(card);
		mw.executePlay(true, card, 0, List.of(), slots, Map.of(), null, false);
		return mw;
	}

	// =========================================================================================
	// 14-062L Titan, Lord of Crags: "Break all the Forwards with power less than Titan, Lord of
	// Crags. When 5 or more Forwards are put from the field into the Break Zone by this effect,
	// Titan, Lord of Crags deals your opponent 1 point of damage."
	//
	// The general mass-effect pattern matched "Break all the Forwards" and find() discarded the
	// rest, so this resolved as a break of every Forward on the table — its controller's included,
	// and Titan with them. The filter is a comparison against a card on the field and the payoff
	// counts what the sweep did; applyMassFieldEffect can express neither, so that parser now
	// refuses a power filter rather than dropping one.
	// =========================================================================================

	static final String TITAN_ETF =
			"break all the Forwards with power less than Titan, Lord of Crags. When 5 or more "
			+ "Forwards are put from the field into the Break Zone by this effect, "
			+ "Titan, Lord of Crags deals your opponent 1 point of damage.";

    // =========================================================================================

	// =========================================================================================
	// 20-008H Kefka — the Break Zone removal family, and the counters it banks.
	//
	// "When Kefka enters the field, remove up to 3 Job Warring Triad with different names in your
	// Break Zone from the game. Then, place 1 Magic Counter on Kefka for each card you removed due
	// to this ability." and "At the end of each of your turns, you may remove any number of Magic
	// Counters from Kefka. When you do so, choose up to the same number of Forwards as the Magic
	// Counters you removed. Deal them 9000 damage."
	//
	// The first sentence used to reach ActionResolver.tryParseRemoveNamedFromGame, whose lazy name
	// group read "up to 3 Job Warring Triad with different names in your Break Zone" as a card
	// name and then searched the *field* for it. Every one of the twenty-odd printings in this
	// family removed nothing and logged a warning, and whatever payoff hung off the sentence was
	// paid out for free. The second sentence did not parse at all.
	// =========================================================================================


	/**
	 * Puts {@code cards} in P2's Break Zone with their owner recorded, as anything that reached it
	 * in a real game would have. Removing a card from the game reads that owner, so a zone seeded
	 * by adding straight to the list throws instead of resolving.
	 */
	static void seedP2BreakZone(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
	}

	/** A Forward carrying a Job, which none of the file-wide factories set. */
	static CardData makeJobForward(String name, String element, String job) {
		return new CardData(null, name, element, 5, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, "");
	}

	// =========================================================================================
	// 4-035R Cid Randell — "When your opponent's Forward enters the field, if your opponent
	// doesn't pay 《1》, dull that Forward."
	//
	// Dormant on two counts. The subject writes the possessive in front, and only the suffix
	// spelling ("a Forward of your opponent") was being reclassified onto the opponent-side
	// watcher trigger, so this one kept trigger "enters the field" with a subject no card can ever
	// be named — nothing dispatched it at all. And its effect did not parse: parseTargetAction
	// reads "dull it and Freeze it" but had no branch for plain dulling, so the gate around it
	// declined for want of an action.
	// =========================================================================================


	/** The effect half of a printed "When …, [effect]" sentence, as CardData records it. */
	static String effectOf(String printedTriggerSentence) {
		List<AutoAbility> autos = CardData.parseAutoAbilities(printedTriggerSentence);
		assertEquals(1, autos.size(), printedTriggerSentence);
		return autos.get(0).effectText();
	}

	// =========================================================================================
	// 15-023R Werei — "At the end of each of your turns, if your opponent has discarded a card
	// from their hand due to your Summons or abilities this turn, draw 1 card."
	//
	// The end-of-turn trigger already parsed; its effect did not, so the ability resolved to
	// nothing. The turn fact it asks about is the one the discard sites already record against the
	// player who caused it — the same flag Kazusa 15-026C's action ability is gated on, read here
	// as an effect condition rather than a usability restriction.
	// =========================================================================================

	static final String WEREI_15_023R =
			"At the end of each of your turns, if your opponent has discarded a card from their "
			+ "hand due to your Summons or abilities this turn, draw 1 card.";

	// =========================================================================================
	// Golbez 17-140S: a cast-time discount whose price is a triggered ability.
	//
	// Parsing + board behaviour. His first sentence is the only printing that buys a cost
	// reduction with a drawback rather than with something handed over, and it used to read as
	// two separate wrongs at once: an unrecognized field ability, so the discount was never on
	// offer, and — because "when Golbez enters the field, put Golbez into the Break Zone" is a
	// perfectly ordinary trigger sentence sitting inside it — an unconditional enters-the-field
	// ability, so a full-price Golbez broke himself on arrival for nothing.
	// =========================================================================================


	/**
	 * The discount sentence on its own. The board tests below place Golbez for real, and his
	 * printed second ability is a modal two-way choice — left out here so the arrival being
	 * measured is the drawback and nothing else.
	 */
	static final String GOLBEZ_DISCOUNT_ONLY =
			"You may reduce the cost required to cast Golbez by 2. If you do so, when Golbez enters "
			+ "the field, put Golbez into the Break Zone.";

	// =========================================================================================
	// Cecil 20-075L: the same shape as Golbez, stated as an instead-of-paying cost.
	//
	// "You can pay 《Earth》《Water》 (instead of paying the CP cost) to cast Cecil. If you do so,
	// when Cecil enters the field, Cecil deals you 1 point of damage." The drawback used to be
	// charged twice over on the alternate cast — once as an unconditional enters-the-field
	// ability and once more as an immediate effect run by the cast path — and once on a
	// full-price cast, which owes nothing at all.
	// =========================================================================================


	/** A MainWindow with cards in P1's deck, so a point of damage has something to draw. */
	static MainWindow boardWithP1Deck() {
		MainWindow mw = new MainWindow();
		List<CardData> deck = new ArrayList<>();
		for (int i = 0; i < 10; i++) deck.add(makeForward("Filler " + i, "Fire", 1, 1000));
		mw.gameState.initializeDeck(deck, List.of(), new java.util.Random(1));
		return mw;
	}

	// =========================================================================================
	// An alternate cast across the wire.
	//
	// The play itself always crossed — it goes out as an ordinary PLAY_CARD. What did not was
	// everything the alternate cost handed over, which no index in that payload accounts for:
	// Crystals spent, Forwards dulled, Backups removed, cards put into the Break Zone. The
	// receiving client replayed the play alone, so the two boards disagreed from that point on
	// about what the caster still had — and about whether a drawback the cost armed had fired.
	// =========================================================================================

	static shufflingway.net.MatchSetup wireSetup() {
		return new shufflingway.net.MatchSetup(1, List.of(), "Deck", "Them", 1L, true, true);
	}

	/** An inbound-only controller: nothing under test here sends, so the connection is unused. */
	static RemoteOpponent inboundOnly(MainWindow mw) {
		return new RemoteOpponent(mw, null, wireSetup());
	}

	// =========================================================================================
	// An opponent's target choice across the wire.
	//
	// "Choose 1 Forward. Break it." was answered on the receiving client by the AI heuristic,
	// because the branch picking the answerer asked only whether the effect's controller was P1 —
	// which is false both for the built-in opponent and for a remote human. The heuristic shuffles
	// among equally good targets, so an opponent's break took one Forward on their screen and,
	// half the time, a different one on yours. The boards then drifted with nothing to show for it
	// until a checksum failed several turns later.
	//
	// The choice crosses at push time, not at resolution, because that is when the rules fix a
	// target: the opponent responds to an ability knowing what it is pointed at.
	// =========================================================================================


	/** A networked seat whose opponent answers only what a test has already delivered. */
	static RemoteOpponent seatAgainstRemote(MainWindow mw) {
		RemoteOpponent remote = new RemoteOpponent(mw, mock(GameConnection.class), wireSetup());
		mw.opponent = remote;
		return remote;
	}

	static List<String> forwardNames(List<CardData> cards) {
		return cards.stream().map(CardData::name).toList();
	}

	// =========================================================================================
	// Ramza 10-138S, Ardyn 20-001R and Laguna 1-059R: three enters-the-field abilities that were
	// losing everything after their first clause.
	//
	// Parsing + board behaviour. Ramza's per-type reveal quota had no parser at all. Ardyn's dig
	// was the unread tail of an optional Break Zone price, so the price was never offered. And
	// Laguna's conditional Freeze was dropped by the Choose chain, which reads the primary
	// sentence and stops — the same drop that hid 1-043H Snow's and 5-029L Orphan's.
	//
	// The dig also fixes 7-106L Agrias, which shares Ardyn's sentence: it had been claimed by
	// PlaySourceOntoField, whose find() took "Play it onto the field" out of the middle and
	// resolved the "it" to Agrias herself.
	// =========================================================================================


	/** Stacks {@code cards} so the first argument ends up on top of P2's deck. */
	static void stackP2Deck(MainWindow mw, CardData... cards) {
		mw.gameState.getP2MainDeck().clear();
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
	}

	// =========================================================================================
	// Leo 13-067L: the half of a card that stocks the other half.
	//
	// Parsing + board behaviour. Both primitives this needs were already here — placeCounters()
	// and a field count that takes a Category — and so was the parser: "place N [Name] Counters on
	// [Self] for each [Type] you control" has read 12-109L Lenna's Backups all along. What it could
	// not read was a filter in front of the type. Leo counts Category FFCC Characters, "Category
	// FFCC" met no slot, the required "for each" separator never lined up again, and the sentence
	// went unread.
	//
	// That left Leo's action ability — "《1》《Dull》, remove X Kingdom Counters from Leo: choose 1
	// Forward … If its cost is X, play it onto the field" — parsing correctly and unusable, because
	// its variable counter cost needs at least one counter to spend and nothing ever placed one.
	// The last test here is that end of it: the pile the auto builds is the pile the cost reads.
	//
	// The multiplier clause is now spelled exactly as REMOVE_WARP_COUNTERS_FROM_NAMED spells it.
	// The two sentences ask the same board question and differ only in which way the counters move.
	// =========================================================================================


	/** A plain Backup or Monster carrying one category, for the multiplier to count. */
	static CardData makeCategoryCard(String name, String category, String type) {
		return new CardData(null, name, "Earth", 2, 3000, type, false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, "");
	}

	// =========================================================================================
	// Scarmiglione 13-059H and Exdeath 7-087R: two choose followups, and a third card fixed on
	// the way past.
	//
	// Parsing + board behaviour. Scarmiglione's primitive, pattern and parser all existed —
	// doubleForwardIncomingDamageThisTurn, CHOOSE_FORWARD_DOUBLE_INCOMING_THIS_TURN and the
	// tryParse that calls it — and none of it could ever run: tryParseChooseCharacter is dispatched
	// 300 lines earlier and claims every text that whole-text pattern could match. He is the only
	// printing of the wording, so the parser written for him was dead on arrival. The fix is the
	// one his outgoing twin 9-078C Rinok already uses: the same effect as a choose *followup*,
	// which also gets him the selection path the standalone parser skipped — preloaded targets,
	// recordChosenTargets, and the armed Break-Zone marks.
	//
	// Exdeath prints the cost gate that 13-134S Y'shtola prints, counting a card type where she
	// counts a Job, and playing onto "your field" where every sibling says "the field". The type
	// form had no pattern. 24-053H Minwu prints the same gate and was reached by a find()
	// PlayOntoField arm that took "play it onto the field" off the end of his sentence and dropped
	// the cost condition — so he was playing a Forward of any cost at all. One branch fixes both,
	// from opposite directions: Exdeath did nothing, Minwu did too much.
	// =========================================================================================



	// ---- The cost gate as a family: eleven abilities, every one of them resolving ungated ------
	//
	// The three the brief named — 12-124L Thancred, 21-102L Gau, 19-118L Yuna — turned out to be a
	// cluster. "If its cost is equal to or less than the number of X you control, <payoff>" is
	// printed by nine cards, and the payoff arms in the choose chain all scan with find(), so every
	// one of them took its verb out of the middle of the sentence and ran it with the cost
	// condition dropped. Six broke a Forward of any cost, one bounced one, two decked one.
	//
	// One branch now reads the whole shape: the count phrase, and the payoff through the shared
	// target-action vocabulary. It is tested per target rather than once for the selection, because
	// the gate asks about the card that was chosen and not about the board.

	/** A mock whose chosen Break-Zone card is {@code card} and whose gate count is {@code count}. */
	static GameContext gateCtx(ForwardTarget t, CardData card, int count) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
		if (t.zone() == ForwardTarget.CardZone.BREAK_ZONE) {
			if (t.isP1()) when(ctx.p1BreakZoneCard(t.idx())).thenReturn(card);
			else          when(ctx.p2BreakZoneCard(t.idx())).thenReturn(card);
		} else {
			when(ctx.targetCard(t)).thenReturn(card);
		}
		when(ctx.countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), any(), any()))
			.thenReturn(count);
		return ctx;
	}

	// =========================================================================================
	// Dancer 15-046C, Malboro 24-105R, Chocobo 25-045C and Maquis the Phantasm 17-115R: four
	// abilities the resolver was not reading, for four different reasons.
	//
	// Parsing + board behaviour. Dancer's whole effect sits behind a gate on its own state, which
	// had no parser. Malboro's parting shot strips abilities and power in one sentence, and the
	// parser for each half deliberately refuses the other's. Chocobo's printed text has a typo
	// ("play it to onto the field") that the search pattern's destination list did not admit. And
	// Maquis' offer and payoff are two sentences about one X, which the choose chain's sentence
	// split pulled apart.
	//
	// Balthier 5-156S is here too, but only as a lock: its reveal already resolved correctly.
	// =========================================================================================

	static final String DANCER_15_046C_TEXT =
			"At the end of each of your turns, if Dancer is dull, deal 2000 damage to all the "
			+ "Forwards opponent controls.";

	/** A card of any type with a Job, whose auto abilities are parsed from {@code text}. */
	static CardData makeJobbedAutoCard(String name, String element, String type, String job,
			int cost, int power, String text) {
		return new CardData(null, name, element, cost, power, type, false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	// ---- Chaos: the same effect, printed with two words Maquis does not have ------------------
	//
	// "When Chaos enters the field, choose 1 Forward of cost 5 or more in your Break Zone. You may
	// pay 《X》. When you do so, if its cost is X, play it onto your field."
	//
	// Every mechanism this needs was already here for Maquis 17-115R: one X named at resolution,
	// offered through the ordinary optional-cost primitive at the chosen card's own cost, because
	// any other amount pays CP and plays nothing. What stopped it was two words — the "When you
	// do so," bridge between the offer and the payoff, and "your field" for "the field" — so the
	// end-anchored pattern missed and both sentences fell through unread.
	//
	// The wider reading is the whole change. The corpus has no other printing of this shape, and
	// the pattern is anchored end to end, so nothing longer can reach it.

	static final String CHAOS_11_129H_TEXT =
			"When Chaos enters the field, choose 1 Forward of cost 5 or more in your Break Zone. "
			+ "You may pay 《X》. When you do so, if its cost is X, play it onto your field.";

	/** Chaos's enters-the-field ability, as the resolver sees it. */
	static String chaosEffect() {
		CardData chaos = makeJobbedAutoCard("Chaos", "Dark", "Backup", null, 1, 0, CHAOS_11_129H_TEXT);
		return chaos.autoAbilities().get(0).effectText();
	}

	// =========================================================================================
	// Maria 17-128L, Stiltzkin 13-043C, Cutter 25-057R and Samurai 16-009C — four
	// enters-the-field abilities, three of which nothing claimed.
	//
	// Each failed for its own reason, and the fourth is here because it did not fail. The report
	// that listed these four reads a card's extracted auto-abilities, and 16-009C's ability is an
	// action ability whose *followup* carries a "When it enters the field" clause. The extractor
	// lifts that clause out as a trigger of its own with the subject "it", which matches no card
	// name and so fires nowhere; the real ability resolves through the action, condition and all.
	// The last two tests say so, so that entry does not get wired a second time.
	// =========================================================================================


	static final String SAMURAI_16_009C =
			"《Dull》, put Samurai into the Break Zone: Choose 1 Fire Forward of cost 4 or less "
			+ "in your Break Zone. Play it onto the field. When it enters the field, if it is a "
			+ "Job Samurai or a Card Name Samurai, deal 2000 damage to all the Forwards opponent "
			+ "controls. You can only use this ability during your turn.";

	// =========================================================================================
	// "Choose N …. Put it into the Break Zone." — a followup the choose chain had no reading for.
	//
	// The name chain had an entry for it, so these abilities described themselves as
	// "ChooseCharacter / PutToBreakZone" and looked implemented in every report. The choose chain
	// itself had none: FOLLOWUP_PUT_TO_BREAK_ZONE was referenced in exactly two places, the name
	// chain and tryParseOpponentSelects. So each of these logged a line and stopped, without even
	// offering a selection — 12-107R Lunafreya, 24-100C Cecil, 3-142H Famed Mimic Gogo, 18-127C
	// Lilisette, 17-121H Frimelda's quoted grant, and 18-097R Rinoa.
	//
	// It is the *forced* removal, not a break: "put into the Break Zone" moves the card whatever it
	// says about not being broken, which is what separates it from the Break arm beside it.
	// =========================================================================================


	static CardData soldier(String name, int cost) {
		return makeTextCard(name, "Earth", "Forward", cost, 7000, "SOLDIER", "");
	}

	// =========================================================================================
	// Effect wiring — 19-037R Wol, 14-098R Ultimecia, 23-058C Dark Knight and 13-081H Lightning.
	//
	// Four abilities that had no reading at all between them, plus two that had one and got it
	// wrong. Grouped because they share the shape the resolver kept getting caught by: a sentence
	// whose meaning is set by a clause some earlier matcher was happy to stop in front of.
	// =========================================================================================

	// ---- 19-037R Wol: "exactly N", and Multi-Element as a search filter -------------------------

	static final String WOL_19_037R_TEXT =
			"if there are exactly 3 different Elements among Characters you control, "
			+ "you may search for 1 Multi-Element Forward and add it to your hand.";

	// =========================================================================================
	// Effect wiring — 13-080C Marach and 23-049C Ninja.
	//
	// Both had a reading that stopped short: each parsed, named itself, and then dropped the
	// clause that says what actually happens. Marach made no selection at all and dealt no
	// damage; Ninja chose a Forward and gave it nothing.
	// =========================================================================================

	// ---- 13-080C Marach: the selection names the Forward that is spared ------------------------

	static final String MARACH_TEXT =
			"your opponent selects 1 Forward they control. "
			+ "Deal 4000 damage to all the other Forwards opponent controls.";

	// =========================================================================================
	// The four remaining "Then, shuffle the other cards" cards
	//
	// Each pairs that tail with a different second mechanic, which is why they needed four pieces
	// of work rather than one: an optional price paid in your own board (Ardyn), a removal that
	// places a Warp Counter (Setzer), a permanent Element/Job grant on the card just played
	// (Chaos Advent), and a repeat of the whole action past a damage threshold (Vaan).
	//
	// All four had been unparsed or claimed by a fallback. Wiring Vaan also made the reveal-and-play
	// family's conflated tail matter for the first time: it read "shuffle the other cards" and
	// "return the other cards ... in any order" through one branch, which would have let the player
	// arrange leftovers the card says to shuffle.
	// =========================================================================================


	/** A Forward that prints Warp N — what "a card with Warp" means to this reveal. */
	static CardData makeWarpForward(String name, String element, int cost, int warpValue) {
		return new CardData(null, name, element, cost, 8000, "Forward", false, 0, false, false,
				Set.of(), warpValue, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	// =========================================================================================
	// 19-067C Monk, and the cast-payment condition it shares with nine other abilities
	//
	// "Choose 1 Forward opponent controls. If the cost to cast Monk was paid with CP of 3 or more
	// different Elements, Monk and the chosen Forward deal damage equal to their respective power
	// to the other."
	//
	// Wiring Monk turned up a live bug in the nine cards printing the same shape. The gate that
	// reads this condition splits the text into a base and a conditional tail and parses each; for
	// these the base is a bare "choose 1 Forward", which parses as nothing — choosing with no
	// payoff does nothing — so the gate declined and the text fell through to the Choose family.
	// Its followup matchers are unanchored, so they found "break it" and "deal it 8000 damage"
	// *inside* the conditional clause and ran them with the condition never read.
	//
	// Lezaford broke the Forward it chose whatever CP had been spent; Lilty dealt its 8000 the
	// same way. Both are covered below, because a fix that only satisfied Monk would leave them.
	// =========================================================================================


	/** Where the card trading blows sits, by identity, in the exchanges below. */
	static final ForwardTarget OWN_FORWARD_0 = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

	// =========================================================================================
	// 18-139S Noctis: "When a Wind or Earth Forward other than Noctis enters your field, choose 1
	// Forward opponent controls. The Forward that entered the field deals damage equal to its power
	// to the chosen Forward. This effect will trigger only once per turn."
	//
	// The trigger, its subject filter and the once-per-turn restriction all parsed already; the
	// effect chose a Forward and then did nothing, because no followup matched the sentence.
	//
	// It is the first effect needing *two* cards at once — the Forward that arrived is the source
	// of the damage, and the target is one the same ability chooses. The existing preloaded-target
	// route cannot supply both: it hands the arriving card over *as* the target, which is right for
	// "dull it and Freeze it" and would make Noctis hit the wrong Forward. So the arriving card is
	// held on MainWindow for the resolution, the way triggeringBrokenCard already is.
	// =========================================================================================

	static final String NOCTIS_18_139S =
			"choose 1 Forward opponent controls. The Forward that entered the field deals damage "
			+ "equal to its power to the chosen Forward";

	// =========================================================================================
	// 13-009H Selphie: "When a Multi-Element Forward enters your field, you may pay 《Fire》. When
	// you do so, until the end of the turn, it gains +2000 power and Haste."
	//
	// The payment side was already here — AutoAbilityTriggers charges every "pay 《…》. When you do
	// so, …" trigger before parse() sees the sub-effect, and prices an element token as the one CP
	// it is. What was missing was the grant, and the reason it stayed missing is that its sentence
	// belongs to somebody else everywhere it appears.
	//
	// "Until the end of the turn, it gains +N power" is the Choose family's followup wording: 11-066C
	// Antlion and 25-056L Wol both reach parse() with it as a choose secondary, where "it" is the
	// Forward they chose. Selphie is the only printing with no choose in front of it, so hers is the
	// only one where "it" can mean the card that entered. Admitting the sentence to the general
	// chain would have taken Antlion's and Wol's grants off the cards they picked and handed them to
	// a preloaded target that is not there.
	//
	// So the parser is not a chain entry at all. It hangs off ActionResolver.parsePayGatedFollowup,
	// which is reachable only from the followup slot of "pay 《…》. When you do so, …".
	// =========================================================================================

	static final String SELPHIE_13_009H =
			"pay 《Fire》. When you do so, until the end of the turn, it gains +2000 power and Haste.";

	// =========================================================================================
	// 1-022R Firion's four abilities, and what the CPU does with them. Board behaviour.
	//
	// Watched in a game: Firion bought "Firion gains First Strike until the end of the turn."
	// again and again until his CP ran out. Nothing stopped him — the ability has a CP cost, no
	// once-per-turn limit, and every existing hold rule is about spending a card or a target, not
	// about buying something already standing.
	//
	// Three rules now decide it. A keyword the source already carries is never bought again; power
	// and First Strike are bought only when they carry the Forward through a block it would
	// otherwise die to; and a hand of five or more is spent on the board before any ability, since
	// the fifth card up is one the end phase would discard anyway.
	// =========================================================================================

	static final String FIRION_1_022R =
			"《1》: Firion gains First Strike until the end of the turn.[[br]]"
			+ "《1》: Firion gains Brave until the end of the turn.[[br]]"
			+ "《2》: Choose 1 Forward. Deal it 1000 damage.[[br]]"
			+ "《2》: Firion gains +1000 power until the end of the turn.";

	/** Seats Firion on P2's Forward row, ready to attack, and returns him. */
	static CardData seatFirionReadyToAttack(MainWindow mw) {
		CardData firion = makeTraitCard("Firion", "Fire", "Forward", FIRION_1_022R);
		mw.gameState.getIdentity().put(firion, false);
		mw.placeP2CardInForwardZone(firion);
		// A fresh game is on turn 0, so an earlier turn is a negative one — what matters is only
		// that it is not this one, which is what bars a Forward from attacking the turn it arrives.
		mw.p2ForwardPlayedOnTurn.set(0, -1);
		return firion;
	}

	/** The ability of {@code firion} whose effect text contains {@code fragment}. */
	static ActionAbility firionAbility(CardData firion, String fragment) {
		return firion.actionAbilities().stream()
				.filter(a -> a.effectText().contains(fragment))
				.findFirst().orElseThrow(() -> new AssertionError("no ability matching " + fragment));
	}

	// =========================================================================================
	// 5-075L Wol's fourth option: "All Forwards cannot be chosen by Summons' EX Bursts or
	// Characters' EX Bursts this turn."
	//
	// An EX Burst belongs to a Summon or to a Character, so naming both is the card spelling out
	// "every EX Burst" — which is why this is one blanket rather than two shields combined.
	//
	// And why it is its own flag rather than a seed for the Summon and ability shields beside it:
	// those stop a Summon or an ability outright, and Wol stops neither. An ordinarily cast Summon
	// still chooses whatever it likes; only the EX Burst route is closed. 21-061H Ursula's narrower
	// "the Forwards you control cannot be chosen by EX Bursts" goes through the older shield and is
	// left alone here.
	//
	// Held as a flag rather than as the Forwards standing when it resolved, because the sentence is
	// about Forwards and not about that particular set of them.
	// =========================================================================================


	/**
	 * Resolves "Choose 1 Forward. Deal it 1000 damage." from P2's seat and reports whether it found
	 * anything to hit — the shield's effect read through an actual choose.
	 *
	 * <p>P2's seat because a choose from P1's opens a picker no test can answer, and damage because
	 * the selection's own return value says what the AI took rather than what it was allowed to
	 * take. Nothing damaged means nothing was choosable.
	 *
	 * <p>1000, which every Forward here survives: lethal damage would put the target in the Break
	 * Zone, and the evidence would leave the field along with it.
	 */
	static boolean aChooseFindsAForward(MainWindow mw, boolean asExBurst) {
		for (int i = 0; i < mw.p1ForwardDamage.size(); i++) mw.p1ForwardDamage.set(i, 0);
		for (int i = 0; i < mw.p2ForwardDamage.size(); i++) mw.p2ForwardDamage.set(i, 0);
		ActionResolver.parse("Choose 1 Forward. Deal it 1000 damage.", null)
				.accept(mw.buildGameContext(false, asExBurst));
		return mw.p1ForwardDamage.stream().anyMatch(d -> d > 0)
				|| mw.p2ForwardDamage.stream().anyMatch(d -> d > 0);
	}

	// =========================================================================================
	// 6-004C Kiros: "When Kiros enters the field, choose 1 Forward you control other than Kiros.
	// It gains +2000 power until the end of the turn. If it is a Category VIII Forward, it also
	// gains Haste, First Strike and Brave until the end of the turn."  (Effect wiring.)
	//
	// The choose and the power boost parsed; the second sentence was dropped whole, so a Category
	// VIII Forward got its +2000 and none of the three keywords.
	//
	// The gate is on the chosen card, not on the board — which is what separates this from the
	// "If <you control X>, <action> it also" secondary beside it, and why it is tested per target
	// rather than once for the selection.
	//
	// It also turned up a hole in the shared target-action vocabulary: parseTargetAction knew
	// "+N power and Haste" but not "Haste" alone, so every construct routing a payload through it
	// declined a keyword-only grant the choose chain would have resolved one level up.
	// =========================================================================================

	static final String KIROS_6_004C =
			"choose 1 Forward you control other than Kiros. It gains +2000 power until the end of "
			+ "the turn. If it is a Category VIII Forward, it also gains Haste, First Strike and "
			+ "Brave until the end of the turn.";

	/** A Forward carrying one category, for the gate to read. */
	static CardData makeCategoryCardForward(String name, String category, int power) {
		return new CardData(null, name, "Fire", 3, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, "");
	}

	// =========================================================================================
	// The "If you control N or more …" followup gate, widened past the Element it used to read.
	//
	// 28-088H Balthier: "When Balthier attacks, choose 1 Forward. If you control 5 or more
	// Category MBM Characters, it gains Haste until the end of the turn."  (Effect wiring.)
	//
	// The same defect the Marilith test above records, one qualifier over: the gate pattern took
	// an Element between "N or more" and the type word and nothing else, so a Category or a Job
	// there made the whole sentence unreadable to it. Every followup parser below it scans with
	// find(), so each of them reached past the condition and took the verb on its own — Balthier
	// granted Haste on every attack, 23-037R Lightning dulled every turn, 8-143S Cloud broke on
	// arrival and 22-092C Agrias bounced, all unconditionally. 41 abilities in all.
	//
	// The qualifier now reads Element, "Category X", "Job Y", "Card Name Z", the "and/or" union of
	// a Job and a Card Name, a second Element over the same type word, and a trailing "other than
	// <name>". An absent type word means Characters, which is what "2 or more Job Knight" states.
	// The union and the exclusion go through countSelfFieldCards the way its own javadoc
	// prescribes — three counts and an overlap subtraction — because that method ANDs its job and
	// card-name filters on purpose, and handing it a union as one filter would match nobody and
	// leave the gate permanently shut.
	//
	// What the counts still cannot express gives up the whole sentence rather than falling through
	// to those find() parsers, which is the one thing that must not happen here: an ability that
	// reports "?" is a known gap, one that quietly drops its condition is not.
	// =========================================================================================


	// -----------------------------------------------------------------------------------------
	// 21-023L Ultimecia: "remove up to 5 Characters of cost 5 or more in your Break Zone from the
	// game. When you removed 1 or more cards, choose the same number of Characters as the cards
	// you removed this way. Dull them and Freeze them. Your opponent discards 1 card."
	//
	// This was a fail-open, not a dropped sentence. The Break Zone removal parser declines a tail
	// it cannot account for, so the whole ability fell through to tryParseRemoveNamedFromGame,
	// whose lazy name group read "up to 5 Characters of cost 5 or more in your Break Zone" as a
	// card name and searched the field for it. Nothing happened, and it reported as parsed.
	//
	// The selection is sized by what the removal took, which is why the tail belongs to that
	// parser: split off, "choose the same number of Characters" has no number to read.
	// -----------------------------------------------------------------------------------------

	static final String ULTIMECIA_RFG_THEN_CHOOSE =
			"remove up to 5 Characters of cost 5 or more in your Break Zone from the game. "
			+ "When you removed 1 or more cards, choose the same number of Characters as the "
			+ "cards you removed this way. Dull them and Freeze them. "
			+ "Your opponent discards 1 card.";

	// =========================================================================================
	// 12-042C Cactuar: "When Cactuar enters the field, select 1 of the 2 following actions.
	// 'Cactuar also becomes a Forward with 4000 power.' (This effect does not end at the end of the
	// turn.) 'Put Cactuar into the Break Zone. When you do so, choose 1 Forward. Your opponent
	// reveals the top card of their deck. If the revealed card's cost is 3 or less, deal it 1000
	// damage. If the revealed card's cost is 4 or more, deal it 10000 damage.'"
	//  (Parsing, effect wiring and board behaviour.)
	//
	// Three faults stacked, and the first hid the other two. The [[br]] joiner that gathers a
	// modal ability's quoted options stopped at the parenthetical between them, so the second
	// option never reached the resolver at all: the ability parsed, offered a choice, and the
	// choice had one arm. The whole set-12 Monster cycle is built this way — 12-006C Ogre, 12-036C
	// Mimic, 12-064C Objet d'Art, 12-086C Behemoth and 12-094C Captain — so all six were losing
	// their sacrifice option in silence.
	//
	// Then the parenthetical itself, which sits outside the quotation and is the only thing saying
	// the promotion outlasts the turn. It is now appended to the option it follows, so one string
	// carries the whole sentence and every reader of the construct agrees on what the option is.
	//
	// Then Cactuar's own payoff, which is the corpus's only reveal of the opponent's top card that
	// reads its cost. Its three sentences are one effect: split, the last of them is a bare "deal
	// it 10000 damage" that the plain damage followup claims, dealing the high arm every time with
	// no reveal in front of it.
	// =========================================================================================


	// 7-026R Gremlin / 7-050R Condor / 7-098R Flanborg: the same promotion with a quoted grant. The
	// find()-ing parsers took the quotation as the trigger's effect — Gremlin dulled and froze a
	// Forward on every discard instead of becoming one.
	static final String GREMLIN_7_026R_EFFECT = "if Gremlin is not a Forward, Gremlin also becomes a "
			+ "Forward with 7000 power and \"When Gremlin is put from the field into the Break Zone, choose 1 "
			+ "Forward opponent controls. Dull it and Freeze it\". (This effect does not end at the end of the "
			+ "turn. This ability will not trigger if Gremlin is a Forward.)";

	// 20-102L Mira — "When an opponent's Forward enters the field, you may pay 《1》 and discard 1
	// Monster. When you do so, break that Forward." Both halves are the price; the arriving Forward
	// is "that Forward". Everything on P2 so the AI answers the choices.
	static MainWindow miraBoard(boolean monsterInHand) {
		MainWindow mw = new MainWindow();
		CardData mira = makeAutoAbilityForward("Mira", "Lightning", 7000, "When an opponent's Forward enters "
				+ "the field, you may pay 《1》 and discard 1 Monster. When you do so, break that Forward.");
		placeP2Forward(mw, mira);
		placeBackup(mw, makePlainBackup("Helper", "Lightning", 2), false);
		if (monsterInHand) {
			CardData monster = makeMonsterWithText("Bomb", "Fire", "");
			mw.gameState.getIdentity().put(monster, false);
			mw.gameState.getP2Hand().add(monster);
		}
		return mw;
	}

	// =========================================================================================
	// The "put from the field into the Break Zone this turn" gate family — 24-024R Shiva (XVI),
	// 15-035H Setzer, 15-100R Ragelise, 22-060H Ghido and 16-021C Rain.
	//
	// Every one of these states a condition and then an effect, and before the gate parsers existed
	// each of the five lost its condition entirely: the effect parsers match with find(), so they
	// claimed the gated tail out of the middle of the sentence and ran it unconditionally. Four
	// failed open — Shiva discarded a card at the end of every one of its controller's turns
	// whatever the opponent had lost — and Ghido failed closed, always placing 1 counter with its
	// 3-counter branch unreachable.
	//
	// So each card is tested on both sides of its threshold. A test that only asserts the effect
	// fires when the condition holds would have passed against the broken code.
	// =========================================================================================

	/** A mocked context whose put-to-Break-Zone counts are {@code self} and {@code opp}. */
	static GameContext gateCtx(int self, int opp) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.countP1PutFromFieldToBzThisTurn(any(), any())).thenReturn(self);
		when(ctx.countP2PutFromFieldToBzThisTurn(any(), any())).thenReturn(opp);
		// The parsers call the routing defaults, and Mockito mocks default methods too — stubbing
		// only the P1/P2 pair above leaves them returning 0 and every gate closed.
		when(ctx.countSelfPutFromFieldToBzThisTurn(any(), any())).thenReturn(self);
		when(ctx.countOpponentPutFromFieldToBzThisTurn(any(), any())).thenReturn(opp);
		when(ctx.countEitherPutFromFieldToBzThisTurn(any(), any())).thenReturn(self + opp);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		return ctx;
	}

	static final String SHIVA_XVI_END_OF_TURN =
			"if 2 or more Forwards opponent controlled were put from the field into the Break Zone "
			+ "this turn, your opponent discards 1 card.";

	// =========================================================================================
	// "When it is put from the field into the Break Zone this turn, <effect>" — the delayed
	// consequence six printings hang off a card they have just chosen.
	//
	// Two separate faults, one on top of the other:
	//
	//   * AUTO_ABILITY_PATTERN's effect capture stopped at the next "When … " trigger header, and
	//     this clause looks like one — subject "it", verb "is put". So every auto ability carrying
	//     it was truncated in front of the clause and the whole consequence was discarded. Ritz
	//     20-062R lost its draw, 1-192S Cid Raines its discard, 1-211S Rygdea its dull, 20-130L
	//     Zenos its two-way choice. A negative lookahead fixes that, and is safe because every
	//     printing of the tail has subject "it"/"they" — no card uses it as a standing trigger.
	//   * Un-truncating alone made three of them worse rather than better: the delayed machinery
	//     only ever understood "draw N", so the other consequences were appended as ordinary
	//     secondary effects and fired immediately, on resolution, instead of when the marked
	//     Forward died. Zenos additionally collapsed to its first option, losing the Haste one.
	//
	// So the mark now carries an arbitrary effect rather than a card count, and the draw rides the
	// same path as the rest. The tests below pin the arming, the payload, and the firing.
	// =========================================================================================


	/** Ritz 20-062R's "When it is put from the field into the Break Zone this turn, draw 1 card." */
	static GameContext.DelayedBzEffect ritzDrawMark() {
		return new GameContext.DelayedBzEffect("draw 1", makeForward("Ritz", "Wind", 1, 3000),
				AutoAbility.delayed("it", "put into break zone", "draw 1 card."));
	}

	// =========================================================================================
	// Re-179L/16-129L Chaos — "your opponent selects 1 Forward other than Light or Dark they
	// control. You gain control of it."
	//
	// Two gaps, and the card sat between them. OPPONENT_SELECTS_PATTERN had no way to say "other
	// than <Element>", so the whole sentence failed to match — Chaos is the only printing in the
	// family that excludes one. And the family's followup arms cover break-zone, dull and
	// return-to-hand, with everything else falling to a logging no-op; gaining control was not
	// among them, so even once the selection read, the effect would have done nothing.
	//
	// The exclusion belongs to the *selection*, not to what happens afterwards: a Forward the card
	// puts out of reach must never be offered, because the opponent handing one over and the effect
	// then declining to act on it is a different card — one that can be answered by controlling
	// nothing but Light and Dark.
	// =========================================================================================

	static final String CHAOS_16_129L =
			"your opponent selects 1 Forward other than Light or Dark they control. "
			+ "You gain control of it.";

	// =========================================================================================
	// 18-033R Yuna — the one card that was falling through the opponent-selects followups.
	//
	// Chasing Chaos turned up a trailing "followup not yet implemented" no-op on that parser, and
	// exactly one corpus ability whose followup had no arm. It never actually reached the no-op:
	// tryParseAllFieldEffect, six hundred lines earlier in the chain, claimed Yuna off her second
	// sentence — so no selection was made, nothing was spared, and the sweep reached both sides of
	// the board rather than the opponent's.
	//
	// The cause was in ALL_FIELD_EFFECT_PATTERN, not in the ordering: every filter group after
	// "all the" is optional, so under find() the pattern matched the bare "Dull and Freeze all "
	// with no target type and no side. "All the other X" is never a sweep of its own — in all four
	// printings that word points back at a card the same ability chose or had the opponent select.
	// =========================================================================================

	static final String YUNA_18_033R =
			"your opponent selects 1 Forward they control. "
			+ "Dull and Freeze all the other Forwards opponent controls.";

    // =========================================================================================

	// =========================================================================================
	// PR-150 The Scions of the Seventh Dawn: "At the beginning of Main Phase 1 during each of
	// your turns, if you control 10 or more Job Scion of the Seventh Dawn, your opponent loses
	// the game."
	//
	// Effect wiring + board behaviour. Three of the four parts were already here — the Main
	// Phase 1 trigger, the control gate that counts a Job, and causeOpponentToLose() (Sin
	// 7-130L's payoff). The gap was the bare sentence "Your opponent loses the game.", which no
	// parser read, so the gate could not resolve its own payoff and the whole ability reported
	// unparsed.
	//
	// The clause is read anchored. Sin prints it too, behind a schedule and a condition, and a
	// reader that took it out of the middle of that sentence would end the game on resolution
	// rather than at the end of the next turn — the most expensive possible version of the
	// find() hazard, since the effect skipped past is the game itself.
	// =========================================================================================


	/** A Job Scion of the Seventh Dawn Character, of the given type and name. */
	static CardData scion(String name, String type) {
		return makeJobCard(name, "Light", type, "Scion of the Seventh Dawn");
	}

	static final String SCIONS_PR_150_AUTO =
			"At the beginning of Main Phase 1 during each of your turns, if you control 10 or "
			+ "more Job Scion of the Seventh Dawn, your opponent loses the game.";

	/**
	 * P1's board holding PR-150 plus {@code others} more Job Scion Characters, for {@code others}
	 * + 1 in total — the printing counts toward its own condition.
	 *
	 * <p>Spread across both rows rather than piled into one, so the count is exercised over the
	 * Forward list and the Backup array together — which is what the gate walks. The Backup row is
	 * the one with a size: five slots, matching the rule that caps Backups but not Forwards. They
	 * are differently named because the same-name rule would break a second copy of one card, and
	 * the Job is what this gate counts anyway.
	 */
	static MainWindow boardWithScions(int others) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < others; i++) {
			if (i < 4) placeP1Forward(mw, scion("Scion F" + i, "Forward"));
			else       mw.p1BackupCards[i - 4] = scion("Scion B" + i, "Backup");
		}
		placeP1Forward(mw, makeJobForwardWithAutos("The Scions of the Seventh Dawn", "Light", 1000,
				"Scion of the Seventh Dawn", SCIONS_PR_150_AUTO));
		return mw;
	}

    // =========================================================================================

	// =========================================================================================
	// Sin 27-101L: "remove 15 cards in your Break Zone from the game. If you do so, your opponent
	// selects up to 2 Forwards they control and up to 1 Backup they control (select as many as
	// possible). Put them into the Break Zone."
	//
	// The only printing asking for two selections of different types, each with its own count —
	// a shape OPPONENT_SELECTS_PATTERN cannot carry, having one count and one type set. Left to
	// it, the "and" joining the two halves is read as the separator before its followup: the
	// Forwards resolve, and the Backup rides along in the followup text where the Break Zone arm
	// finds the final sentence and never acts on it.
	//
	// What that actually looked like was worse than a half-done effect. With the payoff unread,
	// the "If you do so" wrapper declined — it requires both halves — and the card fell through
	// to a find() parser that claimed its opening sentence alone, so Sin removed 15 cards from
	// the Break Zone and did nothing else. The cost was paid and the payoff was silent.
	//
	// The "and" in "selects 1 active Character they control and dulls it" (11-030C Chronos,
	// 8-026L Garland (IX), 5-129C Schrodinger) joins a verb, not a second selection. Those stay
	// with the single-selection parser, which is why the two shapes are read apart.
	// =========================================================================================

	static final String SIN_27_101L_PAYOFF =
			"Your opponent selects up to 2 Forwards they control and up to 1 Backup they control "
			+ "(select as many as possible). Put them into the Break Zone.";

	// =========================================================================================
	// "Damage N -- <unquoted passive grant>" — 10-065L Warrior of Light, 14-004C Warrior of Light's
	// second grant, 15-087C Aranea.
	//
	// Every pattern in parseFieldPowerGrants is anchored on "^The ", and that method reads raw
	// [[br]] segments rather than the ones parseFieldAbilities has stripped — so the damage gate
	// sat in front of the anchor and hid the grant behind it. All three cards carried no grant for
	// the gated half and the boost never applied at any damage total.
	//
	// The quoted twin ("Damage 6 -- Aranea gains "…"") was already read, which is what made this
	// hard to see: the mechanism and FieldPowerGrant.withMinDamageThreshold both existed, only the
	// unquoted wording had no way in. Neither the golden file nor the field-ability coverage test
	// could see it either, because both ask about the STRIPPED text, which matches on its own.
	// =========================================================================================

	/** A Forward whose own field ability grants power — the shape all three printings have. */
	static CardData makeForwardWithPowerGrant(String name, String element, int power,
			String job, String text) {
		return new CardData(null, name, element, 3, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"), List.of(),
				CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — 14-101R Ultros: "you may remove Ultros from the game. If you do so, put the
	// top 5 cards of your deck into the Break Zone. Then, select 1 Card Name Ultros in your Break
	// Zone and play it onto the field."
	//
	// Two halves, both of which had to be fixed. SELF_MILL_PATTERN is unanchored on purpose — the
	// wording appears mid-sentence in a good many abilities — so it claimed the mill and discarded
	// the sentence the mill exists to set up. And that sentence had no parser of its own, so an
	// earlier attempt which only stopped the mill claiming it achieved nothing visible except that
	// the partial-parse detector stopped reporting the card.
	//
	// The golden file cannot see any of this: both halves sit behind a "When you do so" gate, so
	// parse outcome, pattern name and description are unchanged throughout. Only the calls move.
	// =========================================================================================


	/**
	 * Every call the parsed effect makes on a recording context, log chatter aside.
	 *
	 * <p>Booleans answer "yes". A gated payoff is invisible to a context that answers "no" to
	 * everything — the branch behind the gate never runs, so its calls never appear and the half
	 * being tested looks identical whether it is wired or not. That is the same blind spot the
	 * partial-parse detector carried until it began asking both ways.
	 */
	static List<String> callsMadeBy(String text) {
		GameContext ctx = mock(GameContext.class, inv ->
				inv.getMethod().getReturnType() == boolean.class
						? Boolean.TRUE
						: Answers.RETURNS_DEFAULTS.answer(inv));
		Consumer<GameContext> fn = ActionResolver.parse(text, null);
		assertNotNull(fn, "the text must parse for its calls to mean anything");
		fn.accept(ctx);
		return mockingDetails(ctx).getInvocations().stream()
				.map(i -> i.getMethod().getName())
				.filter(n -> !n.equals("logEntry") && !n.equals("logChooseHeader"))
				.toList();
	}

    // =========================================================================================

	// =========================================================================================
	// "Select N from the following" — 3-138H Ceodore and 2-109H Golbez
	//
	// The third spelling of the modal header, and the only one that prints no option count: the
	// menu underneath it is the count. Both printings parsed before this was read, and both were
	// resolving as something else entirely, because the options are quoted card text and every
	// branch downstream scans with find(). Golbez dulled a Forward and recurred an Archfiend on
	// every attack — options one and three, together, with no choice offered. Ceodore handed out
	// +1000 power, the first option, whatever the player would have picked.
	//
	// Golbez's menu is three whole abilities, so it goes through the existing standalone parser.
	// Ceodore's is three followups to a choose that already happened — "it" is the Forward the
	// sentence in front picked — so his goes through parseTargetAction against the chosen list,
	// and all three options must be readable or the ability is declined rather than half-run.
	// =========================================================================================


	/** Stubs the target selection the choose clause makes, whatever arity it asks with. */
	static void stubChosenForwards(GameContext ctx, List<ForwardTarget> chosen) {
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(chosen);
	}

    // =========================================================================================

	// =========================================================================================
	// Arciela 18-128H — two thresholds measured against one reveal
	//
	// "At the beginning of the Attack Phase during each of your turns, you may reveal any number
	// of cards from your hand. When you reveal 3 or more Fire cards, choose 1 Forward. Deal it
	// 7000 damage. When you reveal 3 or more Water cards, draw 1 card. (If you reveal 3 or more
	// cards of each Element, both effects will be triggered.)"
	//
	// This was a fail-open, not a gap. The choose parser found "choose 1 Forward. Deal it 7000
	// damage." in the middle of the ability with find() and ran it unconditionally — no reveal,
	// no Fire count, and the draw dropped. 7000 damage every Attack Phase for free, which is
	// strictly stronger than the printed card and is exactly what nobody goes looking for.
	//
	// One reveal, not one per threshold. The card's own reminder text settles it, and the sharing
	// is why the arms are parsed together and declined together: an unread arm here is not a
	// sentence missed elsewhere but a payoff dropped from a price already paid.
	// =========================================================================================


	static CardData arciela() {
		return makeForward("Arciela", "Water/Fire", 3, 7000);
	}

	// =========================================================================================
	// 17-140S Golbez: a discounted cast of a Dark card is payable with CP of any Element.
	//
	// Reported from playtesting: the 4 CP option never became selectable. The discount path built
	// its remaining CP out of the card's own Elements, so a 6-cost Dark card reduced by 2 asked
	// for four *Dark* CP — a cost no board can meet, because there is no way to produce Light or
	// Dark CP. canAffordCard already had this right for the full-price cast; only the discounted
	// path disagreed with it.
	// =========================================================================================

	/** Reuses {@link #GOLBEZ_DISCOUNT_ONLY} — the discount sentence without his modal arrival. */
	static CardData golbez() {
		return makeForwardWithText("Golbez", "Dark", 6, 9000, GOLBEZ_DISCOUNT_ONLY);
	}

    // =========================================================================================

	// =========================================================================================
	// Qualifiers the sweep guard used to refuse, now read: 11-138S Sephiroth's power ceiling,
	// 11-025H Orphan's Doom Counter threshold, 5-063H Deathgaze's pair of costs, 2-043C Hurdy's
	// cost read off the board, and 15-097H Feolthanos's two-sided compound. Each is checked on a
	// real board, with a card on each side of the line the qualifier draws.
	// =========================================================================================

	/**
	 * Puts {@code card} straight into its side's first empty Backup slot, active and owned by that
	 * side. Written into the arrays the way the Spiritus tests do: the placement methods judge a
	 * slot free by its missing image, which every test card lacks, so each call would overwrite
	 * the last.
	 */
	static void placeBackup(MainWindow mw, CardData card, boolean isP1) {
		mw.gameState.getIdentity().put(card, isP1);
		CardData[]  cards  = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
		CardState[] states = isP1 ? mw.p1BackupStates : mw.p2BackupStates;
		for (int i = 0; i < cards.length; i++) {
			if (cards[i] != null) continue;
			cards[i]  = card;
			states[i] = CardState.ACTIVE;
			return;
		}
		fail("no empty Backup slot");
	}

	// =========================================================================================
	// 17-079L Shadow Lord: "name 1 Job. Break all the Forwards with named Job and Job Standard
	// Unit. When 3 or more Forwards are put from the field into the Break Zone by this effect,
	// Shadow Lord deals you 1 point of damage." Read sentence by sentence it named a Job and did
	// nothing else.
	// =========================================================================================

	static final String SHADOW_LORD_ETB =
			"name 1 Job. Break all the Forwards with named Job and Job Standard Unit. When 3 or more "
			+ "Forwards are put from the field into the Break Zone by this effect, Shadow Lord deals "
			+ "you 1 point of damage.";

	/** P1's real context, answering the naming with {@code job} rather than a dialog. */
	static GameContext namingContext(MainWindow mw, String job) {
		GameContext ctx = mock(GameContext.class,
				org.mockito.AdditionalAnswers.delegatesTo(mw.buildGameContext(true)));
		doReturn(job).when(ctx).selectJobNamedAgainstOpponent();
		doNothing().when(ctx).dealDamageToSelf(anyInt());
		return resolvingPayoffsAtOnce(ctx);
	}

    // =========================================================================================

	// =========================================================================================
	// Warp cards whose counter-removal ability triggers "only if [Self] is removed from the game
	// and if a Warp Counter is placed on [Self]" — 23-050H Noel, 23-060L Vincent, 24-048L Tidus,
	// 29-086H Shadow. Three gaps stacked: the restriction was left in the effect text, where
	// tryParseRemoveNamedFromGame read it as a card to remove; nothing walked the Warp zone for
	// triggers, so the abilities never fired from the one place they work; and Tidus's subject,
	// "any player's card other than Card Name Tidus", matched nothing.
	// =========================================================================================


	static int warpCounters(MainWindow mw, CardData card, boolean isP1) {
		for (GameState.WarpEntry e : isP1 ? mw.gameState.getP1WarpZone() : mw.gameState.getP2WarpZone())
			if (e.card == card) return e.counters;
		return -1;
	}

	// =========================================================================================
	// 25-007R Glenn and B-036 Shinra Soldier: "search for up to 2 … and add them to your hand.
	// Then, you may play … from your hand onto the field." The search parser took the first
	// sentence and the play was dropped.
	// =========================================================================================


	static CardData makeShinraSoldier() {
		return new CardData(null, "Shinra Soldier", "Lightning", 3, 7000, "Forward", false, 0, false, true,
				Set.of(), 0, List.of(), null, List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	// =========================================================================================
	// 14-038H Lugae: "When a Forward enters your field, you may remove Lugae from the game. If you
	// do so, that Forward gains +2000 power and Brave. (This effect does not end at the end of the
	// turn.)" RemoveNamedFromGame read the removal and dropped the grant.
	// =========================================================================================

	static final String LUGAE_14_038H = "When a Forward enters your field, you may remove Lugae from "
			+ "the game. If you do so, that Forward gains +2000 power and Brave. (This effect does not end "
			+ "at the end of the turn.)";

	/** Lugae with her trigger parsed, so the watcher dispatch can find it. */
	static CardData makeLugae() {
		return new CardData(null, "Lugae", "Ice", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(LUGAE_14_038H),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, LUGAE_14_038H);
	}

	// =========================================================================================
	// Aerith 16-067L: removed from the game with 3 Reraise Counters, she loses one at each of her
	// controller's Main Phase 1s and returns when none are left. The countdown used to read as
	// "play Aerith onto the field" from the Break Zone -- which she is not in -- and could never
	// fire anyway, because only Warp-zone cards were walked for abilities used while removed.
	// =========================================================================================

	static final String AERITH_16_067L_COUNTDOWN =
			"At the beginning of Main Phase 1 during each of your turns, if 1 or more Reraise Counters "
			+ "are placed on Aerith, remove 1 Reraise Counter from Aerith. Then, if there are no Reraise "
			+ "Counters on Aerith, play Aerith onto the field. This effect will trigger only if Aerith "
			+ "is removed from the game.";

	static CardData removedAerith(MainWindow mw, boolean ownerIsP1, int counters) {
		CardData aerith = makeJobForwardWithAutos("Aerith", "Earth", 5000, null, AERITH_16_067L_COUNTDOWN);
		mw.gameState.getIdentity().put(aerith, ownerIsP1);
		mw.gameState.addToPermanentRfp(aerith);
		mw.gameState.placeCounters(aerith, "Reraise", counters);
		return aerith;
	}

	// =========================================================================================
	// Auto abilities wired back up. Each was declined by the partial-parse work because nothing
	// read the cost or count in front of its "When/If you do so" payoff. The phase triggers now
	// lift a leading "you may" when the inline layer claims the rest (CardData), 15-061H Lehko's
	// cast-count gate is its own inline shape, and a mandatory "select … Put it into the Break
	// Zone" joins the select-then-put rewrite. Driven as P2, where the AI accepts. The two LB cards
	// this wired, 29-120R Seymour and 22-122L Tidus's count gate, are in LimitBehaviorTest.
	// =========================================================================================

	/** A card of any type whose abilities are parsed from {@code text}, as the database would. */
	static CardData makeTextCard(String name, String element, String type, int cost, int power,
			String job, String text) {
		return new CardData(null, name, element, cost, power, type, false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, type),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	static long dullP2Backups(MainWindow mw) {
		return java.util.Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count();
	}

	/** {@code n} active P2 Backups of {@code element}. */
	static void activeP2Backups(MainWindow mw, String element, int n) {
		for (int i = 0; i < n; i++) {
			CardData b = makePlainBackup("B" + element + i, element, 1);
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
		}
		java.util.Arrays.fill(mw.p2BackupStates, CardState.ACTIVE);
	}

	// =========================================================================================
	// 15-088H Vayne: "Before paying the cost to cast Vayne, you can remove any number of active
	// Backups you control from the game to reduce the cost required to cast Vayne by 4 for each
	// Backup you removed this way." Read as a field ability that did nothing; now an alternate cast.
	// =========================================================================================

	static final String VAYNE_15_088H = "Before paying the cost to cast Vayne, you can remove any "
			+ "number of active Backups you control from the game to reduce the cost required to cast Vayne by "
			+ "4 for each Backup you removed this way.[[br]]The Forwards you control gain +2000 power.[[br]]"
			+ "The Forwards opponent controls lose 2000 power.";

	static CardData vayne() {
		return makeTextCard("Vayne", "Lightning", "Forward", 8, 9000, null, VAYNE_15_088H);
	}

	static void activeP1Backups(MainWindow mw, int n) {
		for (int i = 0; i < n; i++) {
			CardData b = makePlainBackup("B" + i, "Water", 1);
			mw.gameState.getIdentity().put(b, true);
			mw.p1BackupCards[i]  = b;
			mw.p1BackupStates[i] = CardState.ACTIVE;
		}
	}

	// =========================================================================================
	// Clauses the resolver used to drop, and "select … instead" upgrades it used to ignore —
	// 20-110H Hippokampos, 17-138S and 5-142H Rosa, 14-127H Zidane, 15-128L Noctis, 20-027C
	// Genesis, 8-060L Fina, 9-038R Rinoa, 26-035R Snow and 26-007R Sazh — and the per-card memory
	// two of those conditions read (entered by Warp; entered by a Category's ability).
	// 9-002H Ifrita and 21-054H Pandemonium, found alongside these, are in SummonBehaviorTest.
	// =========================================================================================


	// The same "select … instead" upgrade over four more conditions: 15-128L party size, 20-027C
	// entered by Warp (named for the card asking), 21-054H casts other than itself, 8-060L the
	// extra cost. Each was ignored, offering only the base count.
	static void assertSelectUpgrade(String text, CardData source, Consumer<GameContext> meetCondition,
			int upSelect, boolean upTo) {
		for (boolean met : new boolean[] { false, true }) {
			GameContext ctx = mock(GameContext.class);
			if (met) meetCondition.accept(ctx);
			Consumer<GameContext> parsed = ActionResolver.parse(text, source);
			assertNotNull(parsed, text);
			parsed.accept(ctx);
			if (met) verify(ctx).chooseActions(eq(source), anyList(), eq(upSelect), eq(upTo));
			else     verify(ctx).chooseActions(eq(source), anyList(), eq(1), eq(false));
		}
	}

	// =========================================================================================
	// "is dealt damage by <dealer>" — 15-077H Dadaluma, 20-024H Calbrena, 21-073R Zazarg,
	// 25-024H / 5-037R Zeid, 26-083H Elena, 17-082R Lich, and 9-072H Baigan's size floor.
	//
	// The trigger arm read a bare "is dealt damage" and required a comma straight after, so every
	// printing with a dealer clause or a size floor produced no ability at all. The clause now
	// rides on the subject and the dispatch checks it against the dealer: the other combatant in
	// battle, else the Summon or the card whose ability is resolving. A payoff about the dealer
	// ("deal that Forward 5000 damage") goes on the Stack with the dealer preloaded.
	//
	// Watchers sit on P2's side, so any choice their payoff makes is the AI's, not a dialog.
	// =========================================================================================

	static final String LICH_17_082R = "When Lich deals damage to a Forward or is dealt damage by a "
			+ "Forward, break that Forward.";

	// =========================================================================================
	// Three more unrecognised triggers, each a phrase the trigger arm did not know:
	//   "deals damage to your opponent or to a Forward" — 10-001H Ignacio, 7-013R Berserker,
	//     7-018L Lann. One trigger for both events, run on the Stack whether or not the damaged
	//     Forward survived (not Breaktouch's "deals damage to forward").
	//   "is discarded from your hand due to an ability / your opponent's Summons or abilities" —
	//     16-027C / 16-007R / 16-088L Black Waltz 1-3, 19-039R Emerald Weapon. Fired for the
	//     discarded card itself, from the Break Zone it lands in.
	//   "is put from the deck / your opponent's deck into the Break Zone" — 22-084R Fujin,
	//     22-087R Raijin, 10-050C Thief. Fired per milled card.
	// Watchers sit on P2's side, so any choice their payoff makes is the AI's.
	// =========================================================================================

	static final String IGNACIO_10_001H = "When Ignacio deals damage to your opponent or to a Forward, "
			+ "draw 1 card.[[br]]   Discard 1 Fire card: Ignacio gains +2000 power until the end of the turn.";
	static final String THIEF_10_050C = "When a card is put from your opponent's deck into the Break Zone, "
			+ "Thief gains +2000 power until the end of the turn.[[br]]   When Thief attacks, your opponent puts the "
			+ "top card of his/her deck into the Break Zone.";

	/** Puts {@code card} in P2's hand and discards it with {@code cause} resolving. */
	static void p2DiscardsDuring(MainWindow mw, CardData card, CardData cause, boolean causeIsP1) {
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2Hand().add(card);
		if (cause != null && cause.isSummon()) { mw.currentSummonSource = cause; mw.currentSummonSourceIsP1 = causeIsP1; }
		else if (cause != null)                { mw.currentAbilitySource = cause; mw.currentAbilitySourceIsP1 = causeIsP1; }
		try {
			mw.playerBreakFromHand(false, mw.gameState.getP2Hand().indexOf(card));
		} finally {
			mw.currentAbilitySource = null;
			mw.currentSummonSource = null;
		}
	}

	// =========================================================================================
	// Where a card came from: "enters the field from the Break Zone / from the deck" (20-130L
	// Zenos, 25-093C Corsair, 3-082R Scarmiglione, 7-101H Mid Previa, 15-109R Ultros) and "is
	// added to your hand from the Break Zone / from the deck due to a search effect" (14-079R
	// Aphmau, 9-091H Nero (XIV), 16-140S Sin, 27-059C Galuf). The entry origin is recorded on the
	// card by the moves out of those zones (MainWindow.entryOrigin); the hand arrivals are
	// announced per card (MainWindow.noteAddedToHand). Everything on P2's side.
	// =========================================================================================

	static final String ZENOS_20_130L = "You can cast Zenos from your Break Zone.[[br]]   When Zenos enters "
			+ "the field from the Break Zone, at the end of the turn, remove Zenos from the game.";

	/** {@code card} in P2's Break Zone, then played back by its own identity. */
	static void p2PlaysFromBreakZone(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2BreakZone().add(card);
		mw.buildGameContext(false).returnSourceFromBreakZoneToField(card, false);
	}

	// =========================================================================================
	// Fourth batch of unrecognised triggers: activated by your effects (19-043C Zu, 12-114R
	// Baralai), a Forward opponent controls put into the Break Zone "from the field" (27-073R
	// Ardyn), discard due to an ability (29-040H Adelle), a Monster entering either field
	// (23-103C Quina), a Forward entering by Warp (21-025R Kiros), a named Forward leaving your field
	// (1-213S Tidus), removal from the game (28-115L Lightning, 29-063R Exdeath), and a Break Zone
	// trigger with a cause (11-065H Ardyn). Plus: removing a Forward from the game no longer breaks it.
	// =========================================================================================

	/** Runs {@code body} as if {@code source}'s ability (on {@code sourceIsP1}'s side) were resolving. */
	static void asAbilityOf(MainWindow mw, CardData source, boolean sourceIsP1, Runnable body) {
		mw.currentAbilitySource = source;
		mw.currentAbilitySourceIsP1 = sourceIsP1;
		try { body.run(); } finally { mw.currentAbilitySource = null; }
	}

	// =========================================================================================
	// The cancel pair. 10-098L Feolthanos cancels a cheap effect that chooses him (through the
	// chosen-by selection handshake); 5-090R Hill Gigas sacrifices himself to cancel an opposing
	// Character's action ability and break its user (through MainWindow.cancelStackEntry).
	// =========================================================================================


	static final String HILL_GIGAS_5_090R = "When a Character opponent controls uses an action ability, put Hill "
			+ "Gigas into the Break Zone. If you do so, cancel its effect and break that Character.";

	static CardData makeMonsterWithAutos(String name, String element, String text) {
		return new CardData(null, name, element, 1, 0, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
				CardData.parseFieldAbilities(text, "Monster"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// The last three unrecognised triggers. 23-029R Zenos watches the opponent's Break Zone
	// (GameState.setBreakZoneLeftListener); 2-041H Doctor Cid watches a Backup broken by the
	// opponent; 15-028H Gogo repeats an action ability a Forward or Monster of his uses.
	// =========================================================================================


	static ForwardTarget p2Backup(int slot) {
		return new ForwardTarget(false, slot, ForwardTarget.CardZone.BACKUP);
	}

	static boolean p2Uses(MainWindow mw, CardData user) {
		return mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0);
	}

	// =========================================================================================
	// Break Zone cost reductions: "Before paying the cost to cast X, you can remove N [cards] in
	// your Break Zone from the game to reduce the cost required to cast X by M." Eight printings,
	// read by CardData.altBzRemovalReduction and paid through AltPayment.bzRemovals. And 18-123L
	// Sonon's two-Backup "instead of paying the CP cost", read by CardData.altFieldRemovals.
	// =========================================================================================


	static void p1Backup(MainWindow mw, int slot, String name, String element) {
		CardData b = makePlainBackup(name, element, 2);
		mw.gameState.getIdentity().put(b, true);
		mw.p1BackupCards[slot] = b;
		mw.p1BackupStates[slot] = CardState.ACTIVE;
	}

	// =========================================================================================
	// 15-042R Locke's reveal (read once the ETL splits the printed "aCategory") and 27-014H Terra's
	// "dull active Terra. When you do so, …", where dulling is the price of the payoff.
	// =========================================================================================


	static final String MIRA_20_102L = "When an opponent's Forward enters the field, you may pay 《1》 and discard "
			+ "1 Monster. When you do so, break that Forward.";

	/** P2 fields Mira with no Backups and {@code hand} in hand; returns the board. */
	static MainWindow miraBoard(CardData... hand) {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeForwardWithText("Mira", "Fire", 4, 8000, MIRA_20_102L));
		for (CardData c : hand) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		return mw;
	}

	// =========================================================================================
	// "You may pay 《Fire》《Fire》《Fire》. When you do so, …" as a SelectFollowingActions option
	//
	// Each chosen option is resolved with parse(), and a payment run of one Element repeated (or
	// with generic CP on top) did not parse: tryParseMayPayCostThenEffect declines those runs,
	// because it is also handed auto abilities whose payment the trigger layer charges. Picking
	// the option logged "unrecognized" and did nothing — 10-131S Ace, 17-076H, 17-097H, 9-053R,
	// and 27-035R, whose option also carries a leading control condition that the "When you do
	// so" veto rejected. tryParseYouMayPayElementRunThenEffect takes only sentences that literally
	// say "You may", and only the runs the other parser declines.
	// =========================================================================================

	static final String ACE_10_131S =
			"select 1 of the 2 following actions. \"Choose 1 Forward opponent controls. Deal it 5000 damage.\" "
			+ "\"You may pay 《Fire》《Fire》《Fire》. When you do so, choose 1 Forward opponent controls. "
			+ "Deal it 9000 damage.\"";

	// =========================================================================================
	// Affordability of a multi-Element cost: each Element needs 1 CP from a source of its own. A
	// Fire/Ice discard pays Fire or Ice, not both (CpPaymentUtils.distinctSourcesCover).
	// =========================================================================================


	/** Seats active P1 Backups of the given Elements, one per slot from the left. */
	static void activeP1Backups(MainWindow mw, String... elements) {
		for (int i = 0; i < elements.length; i++) {
			mw.p1BackupCards[i]  = makePlainBackup(elements[i] + " Backup " + i, elements[i], 2);
			mw.p1BackupStates[i] = CardState.ACTIVE;
		}
	}

	/** Seats active P2 Backups of the given Elements, one per slot from the left. */
	static void activeP2Backups(MainWindow mw, String... elements) {
		for (int i = 0; i < elements.length; i++) {
			mw.p2BackupCards[i]  = makePlainBackup(elements[i] + " Backup " + i, elements[i], 2);
			mw.p2BackupStates[i] = CardState.ACTIVE;
		}
	}

	// =========================================================================================
	// Seat-routed decisions made as an effect resolves.
	//
	// Each of these used to branch on "is the local player choosing?" and hand every other answer
	// to the AI — right against the built-in opponent, wrong against a remote human, whose client
	// asked them while this one guessed. Each now goes through MainWindow.decide, so the remote
	// seat's answer is read off the wire. The answers delivered here are ones the AI would never
	// give, so a pass proves the wire was read rather than the heuristic agreeing by luck.
	// =========================================================================================

	/** Puts {@code card} in P2's hand, owned by P2. */
	static CardData inP2Hand(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2Hand().add(card);
		return card;
	}

	// =========================================================================================
	// Fusoya 16-119H — an enters-the-field ability dispatch() has no site for. The
	// characterization file shows it as "parsed (null) (null)": the trigger layer reads it through
	// its own inline shape (SelectFollowingActionsDynamicElements), so the golden file says nothing
	// about what it does. These pin it on a real board. Driven as P2, where the AI takes every
	// action it is offered. (22-122L Tidus, the other such ability, is in LimitBehaviorTest.)
	//
	// Fusoya counts the Elements other than Water in the CP paid to cast him, and that count is
	// what he paid for — so a Fusoya put onto the field by an effect was paid for by nothing.
	// =========================================================================================

	static final String FUSOYA_16_119H = "When Fusoya enters the field, select the following "
			+ "actions from top to bottom up to the same number of Elements other than Water as the cost "
			+ "you paid to cast Fusoya.[[br]]   \"Draw 1 card.\"[[br]]   \"Choose 1 Summon in your Break "
			+ "Zone. Add it to your hand.\"[[br]]   \"Choose 1 Character opponent controls. Return it to "
			+ "its owner's hand.\"[[br]]   \"Choose 1 Forward. Put it on top of its owner's deck.\"";

	/** A P2 Fusoya and one target for each of his four actions. */
	record FusoyaBoard(MainWindow mw, CardData fusoya, CardData summon, CardData cecil,
			CardData kain) {
		void enter() {
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(fusoya, false);
			resolveStack(mw);
		}
	}

	/**
	 * Fusoya on P2's field with three cards in P2's deck to draw, a Summon in P2's Break Zone and
	 * two Forwards on P1's side, one for each of the last two actions. The payment record holds
	 * CP of {@code paid}, recorded against Fusoya when {@code paidForFusoya}, and otherwise
	 * against another card cast before him.
	 */
	static FusoyaBoard fusoyaBoard(boolean paidForFusoya, String... paid) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1MainDeck().clear();
		mw.gameState.getP2MainDeck().clear();
		for (int i = 0; i < 3; i++) {
			CardData d = makeForward("Deck" + i, "Water", 1, 1000);
			mw.gameState.getIdentity().put(d, false);
			mw.gameState.getP2MainDeck().add(d);
		}
		CardData summon = makeSummon("Leviathan", "Water", 4, "");
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.getP2BreakZone().add(summon);
		CardData cecil = makeForward("Cecil", "Lightning", 5, 9000);
		CardData kain  = makeForward("Kain", "Wind", 3, 7000);
		placeP1Forward(mw, cecil);
		placeP1Forward(mw, kain);
		CardData fusoya = makeTextCard("Fusoya", "Water", "Forward", 5, 8000, "Lunarian", FUSOYA_16_119H);
		placeP2Forward(mw, fusoya);
		CardData payer = paidForFusoya ? fusoya : makeForward("Somebody Else", "Fire", 5, 9000);
		Set<String> elements = Set.of(paid);
		new CastPaymentRecord(payer, elements.size(), elements, elements, 0, 0, List.of(), false, List.of())
				.restore(mw);
		mw.lastCardWasCast = true;
		return new FusoyaBoard(mw, fusoya, summon, cecil, kain);
	}

	// =========================================================================================
	// Opus 30 auto abilities — shared factories for the sections below. (Board behaviour.)
	// =========================================================================================

	/** A card of {@code type} with a cost, an Element, a Category and no text. */
	static CardData categoryCard(String name, String element, String type, int cost, String category) {
		return new CardData(null, name, element, cost, type.equals("Forward") ? 7000 : 0, type, false, 0,
				false, false, Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), false, false, null, false, false, false, false, false, 1,
				null, category, null, "");
	}

	/** Resolves {@code source}'s auto ability {@code index} from {@code isP1}'s seat, as the Stack would. */
	static void resolveAutoAs(MainWindow mw, boolean isP1, CardData source, int index) {
		String effect = source.autoAbilities().get(index).effectText();
		Consumer<GameContext> fn = ActionResolver.parse(effect, source);
		assertNotNull(fn, effect);
		mw.currentAbilitySource = source;
		mw.currentAbilitySourceIsP1 = isP1;
		try {
			fn.accept(mw.buildGameContext(isP1));
		} finally {
			mw.currentAbilitySource = null;
		}
	}

	// =========================================================================================
	// 30-011R Blank: "When Blank or a Job Thief enters your field, your opponent removes the top card
	// of their deck from the game." (Board behaviour.)
	//
	// 30-103L Ultima Weapon prints the same removal after its damage, three cards at a time.
	// =========================================================================================

	static final String BLANK_30_011R = "When Blank or a Job Thief enters your field, your opponent removes "
			+ "the top card of their deck from the game.";

	/** Three plain cards on top of P1's deck, owners recorded. */
	static void fillP1Deck(MainWindow mw, int count) {
		for (int i = 0; i < count; i++) {
			CardData c = makeForward("Deck " + i, "Water", 2, 5000);
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1MainDeck().add(c);
		}
	}

	// =========================================================================================
	// A condition on the opponent's hand in front of an effect that reads on its own. (Board
	// behaviour.)
	//
	// 19-033C Lean: "When Lean enters the field, if your opponent has 1 card or less in their hand,
	//   you may search for 1 card and add it to your hand."
	// 8-034R Scale Toad: "At the end of your opponent's turn, if your opponent has 2 cards or more in
	//   his/her hand, your opponent discards 1 card from his/her hand." 25-022C Edward prints the
	//   same gate at 3.
	//
	// The two hand gates are dispatched ahead of the search and discard readers, which take the
	// effect with find() and would run it whatever the hand held.
	// =========================================================================================


	static void fillHand(MainWindow mw, boolean isP1, int cards) {
		for (int i = 0; i < cards; i++) {
			CardData c = makeForward("Held " + i, "Fire", 2, 5000);
			mw.gameState.getIdentity().put(c, isP1);
			(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(c);
		}
	}

	/** Whether {@code ctx} was asked to search, under any of the search's overloads. */
	static boolean searched(GameContext ctx) {
		return mockingDetails(ctx).getInvocations().stream()
				.anyMatch(i -> i.getMethod().getName().equals("searchDeckForCard"));
	}

	// =========================================================================================
	// A condition on the cards in the Break Zone, or removed from the game, is asked as the ability
	// triggers, and again as it resolves (rule 11.8.13). (Board behaviour.) A Summon used in response
	// reaches the Break Zone too late to turn the ability on, and removing one can still turn it off.
	//
	// Every printing that opens on one: 12-029L The Emperor, 13-120H Doga and 20-100R Fusoya (your
	// Break Zone), 17-091L Exdeath (removed cards, either player's), 20-107H Urianger, 28-022L Kadaj and
	// 29-053R Benedikta (removed cards you own).
	// =========================================================================================


	/** Puts {@code cards} in {@code isP1}'s Break Zone. */
	static void inBreakZone(MainWindow mw, boolean isP1, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, isP1);
			(isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).add(c);
		}
	}

	/** Removes {@code count} cards of {@code isP1}'s with the Job {@code job} from the game. */
	static void removedFromGame(MainWindow mw, boolean isP1, int count, String job) {
		for (int i = 0; i < count; i++) {
			CardData c = makeJobCard("Removed " + i, "Fire", "Forward", job);
			mw.gameState.getIdentity().put(c, isP1);
			mw.gameState.addToPermanentRfp(c, isP1);
		}
	}

	// =========================================================================================
	// A condition on the different Elements among your cards is asked as the ability triggers, and
	// again as it resolves (rule 11.8.13). (Board behaviour.) A Character arriving in response is too
	// late to turn the ability on, and one leaving, or one Element too many for Wol, still turns it off.
	//
	// Every printing that opens on one: 9-058L Luso (Forwards alone), 19-037R Wol ("exactly"),
	// 22-108H Lenna (one ability at 2, one at 4) and 27-062L Krile (XIV). 23-107L Frimelda's menu has
	// its own check (AutoAbilityTriggers.selectConditionHolds).
	// =========================================================================================


	/** Gives {@code isP1} one Forward of each of {@code elements}. */
	static void forwardsOf(MainWindow mw, boolean isP1, String... elements) {
		for (String e : elements) {
			CardData c = makeForward(e + " Forward", e, 3, 7000);
			if (isP1) placeP1Forward(mw, c); else placeP2Forward(mw, c);
		}
	}

	// =========================================================================================
	// A Monster or Backup acting as a Forward is one of the Forwards a count of dull or damaged ones,
	// or of their Elements, looks at, as it is for "if you control 3 or more Forwards". (Board
	// behaviour.) Among "Characters" it still counts once.
	// =========================================================================================


	/** The slots {@code chooserIsP1} may choose from for {@code text}, a "Choose 1 … Forward" effect. */
	static List<ForwardTarget> choosable(MainWindow mw, boolean chooserIsP1, String text) {
		TargetSpec spec = ActionResolver.targetSpec(text, makeForward("Source", "Fire", 1, 1000));
		assertNotNull(spec, text);
		return ((GameContextImpl) mw.buildGameContext(chooserIsP1)).eligibleCharacters(spec);
	}

	// =========================================================================================
	// "The highest power Forward you control", "all the other Forwards opponent controls" and "all the
	// Forwards opponent controls lose …": a Monster or Backup acting as a Forward is one of them. (Board
	// behaviour.)
	// =========================================================================================


	/** Puts {@code card}, a Monster or Backup, on {@code isP1}'s field acting as a 5000-power Forward, and returns its slot. */
	static ForwardTarget acting(MainWindow mw, boolean isP1, CardData card) {
		if (card.isBackup()) {
			placeBackup(mw, card, isP1);
			(isP1 ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower).put(card, 5000);
		} else {
			mw.gameState.getIdentity().put(card, isP1);
			if (isP1) mw.placeCardInMonsterZone(card); else mw.placeP2CardInMonsterZone(card);
			(isP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower).put(card, 5000);
		}
		return mw.findFieldSlot(card, isP1);
	}

	static int powerOf(MainWindow mw, boolean isP1, CardData card) {
		ForwardTarget t = mw.findFieldSlot(card, isP1);
		return mw.fieldForwardPower(isP1, t.zone(), t.idx());
	}

	// =========================================================================================
	// "All the Forwards you control gain …" a keyword, a protection, a second attack, or power by Job,
	// name, Element or Category: a Monster or Backup acting as a Forward is one of them, and attacks no
	// more often than any Forward. (Board behaviour.)
	// =========================================================================================


	static boolean has(MainWindow mw, boolean isP1, CardData card, CardData.Trait trait) {
		return mw.slotHasTrait(mw.findFieldSlot(card, isP1), trait);
	}

	// =========================================================================================
	// What else is handed to "all the Forwards you control" (or the opponent does): protection from being
	// chosen or blocked, a Counter, a triggered ability, a named Job or Element. A Monster or Backup acting
	// as a Forward is one of them. (Board behaviour.)
	// =========================================================================================


	/** The powers {@code isP1}'s Monsters or, when {@code backup}, Backups act as Forwards with. */
	static Map<CardData, Integer> promoted(MainWindow mw, boolean isP1, boolean backup) {
		return backup ? isP1 ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower
				: isP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower;
	}

	// =========================================================================================
	// A card the CPU discards for a payoff. (Board behaviour.)
	//
	// One card for a payoff that lands is a fair trade and stays a yes. CPUOptional declines damage
	// that would break nothing, two or more cards for what costs less than they do (summed printed
	// cost of its cheapest), a payoff turning on the discarded card that no card in hand would make
	// land — and the AI discards the card that does — and Crystals with nothing of its own to spend
	// them on.
	// =========================================================================================

	/** P2 holds {@code cards}. */
	static void holdP2(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
	}

	/** A CPU {@code name} entering with {@code text}, holding {@code hand}, against P1's {@code rivals}. */
	static MainWindow cpuDiscarderArrives(String name, String text, List<CardData> rivals, CardData... hand) {
		MainWindow mw = new MainWindow();
		for (CardData r : rivals) placeP1Forward(mw, r);
		holdP2(mw, hand);
		placeP2Forward(mw, makeTextCard(name, "Fire", "Forward", 2, 5000, null, text));
		resolveStack(mw);
		return mw;
	}

	// =========================================================================================
	// Opus 30 field abilities — shared factory for the sections below. (Board behaviour.)
	// =========================================================================================

	/** A card as a dealt deck builds it ({@link MainWindow#buildCardData}): every property read off {@code text}. */
	static CardData dealt(String name, String element, String type, int cost, int power,
			String job, String category, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, type,
				false, 0, false, text, false, job, category, null));
	}

	// =========================================================================================
	// "Other than [its own name]" means the card printing it. (Board behaviour.) The same-name rule
	// keeps a second copy off the field almost always, so the difference shows with a Multicard —
	// 18-087C False Hero, 2-112C Fleeting Flash, 2-020C Imitation Liegeman — where by name each copy
	// left the other out as well as itself.
	// =========================================================================================

	/** A Multicard Forward of Job Manikin as a dealt deck builds it — exempt from the same-name rule. */
	static CardData manikinMulticard(String name, String element, int cost, int power, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, "Forward",
				false, 0, false, text, true, "Manikin", null, null));
	}

	static CardData falseHero() {
		return manikinMulticard("False Hero", "Water", 3, 7000,
				"The Job Manikin Forwards other than False Hero you control gain +2000 power.");
	}

	// =========================================================================================
	// Monsters whose "During your turn, X also becomes a Forward with 7000 power, …" hands that
	// Forward more than a body — 26-019C Behemoth's Haste, 26-028C Cripshay's First Strike, 26-056C
	// Gorger's block restriction, and the quoted triggers of 26-080C Mandragora, 26-090C Xiphos,
	// 26-116C Malboro and 25-086R Abzu. (Board behaviour.) The rider is part of the promotion and
	// lasts exactly as long: its controller's turn. The "When X deals damage to your opponent, put
	// X into the Break Zone. When you do so, …" the six Opus 26 cards share is checked against the
	// FAQ in OfficialFaqBehaviorTest.
	// =========================================================================================


	static CardData riderMonster(String name, String element, String text) {
		return dealt(name, element, "Monster", 2, 7000, name, "VII", text);
	}

	/** A fresh board on {@code turn}'s turn, with {@code monster} on {@code isP1}'s Monster row. */
	static MainWindow monsterOnTurnOf(CardData monster, boolean isP1, GameState.Player turn) {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(turn);
		mw.suppressAutoAbilityForNextCards = 1;
		if (isP1) TestCards.placeP1Monster(mw, monster);
		else {
			mw.gameState.getIdentity().put(monster, false);
			mw.placeP2CardInMonsterZone(monster);
		}
		mw.suppressAutoAbilityForNextCards = 0;
		return mw;
	}

	// =========================================================================================
	// Three more Monsters that become a Forward with a quoted trigger (board behaviour, P2 as the
	// CPU so its picks and its "you may" answers run without a dialog):
	//  - 20-047H Jenova Dreamweaver: the "When you do so" inside her grant was read as her own, so
	//    her promotion was the price and "deal 7000 damage to all the Forwards opponent controls"
	//    ran as she was promoted, every time, without a search.
	//  - 18-089H Echidna: "When Echidna attacks or blocks" was read as a block trigger alone.
	//  - 16-079H Hades: the single-quoted grant inside his came apart, cutting his attack trigger
	//    off at "It gains '" and handing Hades himself "When this Forward is dealt damage, break
	//    this Forward."
	// =========================================================================================

	static final String JENOVA_DREAMWEAVER_20_047H = "《Wind》: Until the end of the turn, Jenova "
			+ "Dreamweaver also becomes a Forward with 7000 power and \"When Jenova Dreamweaver attacks, you may "
			+ "search for 1 Card Name Jenova Dreamweaver and remove it from the game. When you do so, deal 7000 "
			+ "damage to all the Forwards opponent controls.\" You can only use this ability once per turn.";

	static CardData jenovaDreamweaver() {
		return dealt("Jenova Dreamweaver", "Wind", "Monster", 2, 0, "Jenova", "VII", JENOVA_DREAMWEAVER_20_047H);
	}

	/** Resolves {@code monster}'s promotion for P2, as its paid-for ability does. */
	static void promoteForP2(MainWindow mw, CardData monster) {
		ActionResolver.parse(monster.actionAbilities().get(0).effectText(), monster).accept(mw.buildGameContext(false));
		resolveStack(mw);
		assertTrue(mw.isP2MonsterTemporarilyForward(0));
	}

	/** P2's {@code monster} on P2's turn, and a 7000-power Forward of P1's for it to act on. */
	static MainWindow p2MonsterFacing7000(CardData monster) {
		MainWindow mw = monsterOnTurnOf(monster, false, GameState.Player.P2);
		placeP1Forward(mw, makeForward("Mine", "Fire", 3, 7000));
		return mw;
	}

	// =========================================================================================
	// Opus 29 sweep: 29-067C Krile's two-branch play; 29-082R Kelger's "Card Name Bartz or a Job
	// Dawn Warrior" discount; 29-099H Jed's ability and power loss (27-098L The Emperor prints the
	// same sentence); 29-093L Meia's Wol-only crystal and her Haste for the Forward that entered
	// (26-006C Zack's boost is the same shape); 29-030H Celes's and 8-091H Alba's dull-Forward gate.
	// =========================================================================================


	static final String MEIA_29_093L = "[[ex]]EX BURST[[/]] When Meia enters the field, you may search for 1 "
			+ "Category MOBIUS Character and add it to your hand. If it is a Card Name Wol, also gain 《C》.[[br]]When a "
			+ "Category MOBIUS Forward other than Meia enters your field, it gains Haste until the end of the turn. "
			+ "This effect will trigger only once per turn.";

	static CardData meia() {
		return dealt("Meia", "Lightning", "Forward", 3, 7000, "Primeval Witch", "MOBIUS", MEIA_29_093L);
	}

	// =========================================================================================
	// Opus 28 sweep. Compound triggers read as two: "When X enters the field or is blocked / forms
	// a party and attacks / deals damage to your opponent" (28-037H Yoshikiri, 28-057R Red XIII,
	// 26-092H Serah; 9-031R Hundlegs's repeated subject). "Damage N --" on phase triggers
	// (15-097H Feolthanos, 28-068R Flowering Cactoid, 16-020L Luso). 28-056C Leon's two
	// conditions, 28-077R Wicked Thunder's break,
	// 28-114L Rosa's budget, 28-069L Prishe in a mirror match, 28-111H Yuna's two dull costs,
	// 28-122R Rufus's two Elements.
	// =========================================================================================


	/** A Multicard as a dealt deck builds it, so its controller may have two on the field. */
	static CardData dealtMulticard(String name, int cost, int power, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, "Earth", cost, power, "Forward",
				false, 0, false, text, true, "Standard Unit", "VII", null));
	}

	// =========================================================================================
	// Opus 25 sweep. "Deal it N damage and dull it" (25-069C Varghidpolis; 13-124C Noel, 23-084C
	// G'raha Tia, 29-023C Goblin) dropped the dull. 25-102C Rosa's Shell shielded Rosa and not the
	// Cecil and Ceodore it names. 25-061R Scarmiglione's Golbez-gated shield fell to a reader that
	// found the quotation alone and shielded Scarmiglione whatever was chosen. 25-100R Matt's grant
	// to the other Job SOLDIER, printed with no type noun, was not read. 25-065R Tifa's "for each
	// Category VII Forward that has entered your field this turn" dealt a flat 3000. 25-021R Chimera
	// Brain ignored "if your opponent controls any dull Forwards". A second-seat search's "play it
	// onto the field dull" (25-105L Vegnagun) played it active. A grant to the printing card's own
	// name behind a Break Zone condition (25-063C SOLDIER Candidate and eight more printings) reached
	// every copy of the name, so two copies boosted each other. A Job dull cost with no type noun
	// (25-078H Seven, 25-050R Lucia, Matt and thirteen more printings) took Forwards only, and a
	// Monster in a Character cost's pool was counted whether or not it was active and never dulled.
	// =========================================================================================


	/** {@link #dealt} for a Multi printing, which the same-name rule lets a player control twice. */
	static CardData dealtMulti(String name, String element, int cost, int power, String job,
			String category, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, "Forward",
				false, 0, false, text, true, job, category, null));
	}

	// =========================================================================================
	// Quoted shields handed to others, and what read them as the source's own. A reader that found
	// "This Forward cannot be chosen …" anywhere in a text shielded the source alone: 16-044L Wol's
	// grant to the Forwards of cost 5 or more, 18-133S Ignis's to Noctis, Gladiolus and Prompto,
	// 24-048L Tidus's to the Forwards with Warp (whose Haste went unread beside it), and 21-121L
	// Warrior of Light's Ultimate Shield for the Forwards of cost 3. 18-050L Yuffie's "+1000 power
	// and "Yuffie cannot be chosen …"" lasted the turn, without the power, where it should last
	// until the end of the opponent's. And 25-085L Reno's AI, having aimed his Haste mode at
	// himself, aimed his damage mode at himself too.
	// =========================================================================================

	static final String WOL_16_044L = "The cost required to cast Wol is reduced by 1 for each Character of "
			+ "cost 5 or more you control (it cannot become 0).[[br]]   The Forwards of cost 5 or more other than Wol "
			+ "you control gain \"This Forward cannot be chosen by your opponent's Summons or abilities.\" [[br]]   "
			+ "When you cast a Character of cost 5 or more, draw 1 card. This effect will trigger only once per turn.";

	// =========================================================================================
	// Opus 24 sweep. 24-005L Clive's grant to "the Job Eikon Forwards and Job Dominant Forwards" read
	// as a single Job no card has, so neither got the +1000. 24-092R Gau's search was claimed by a
	// reader that looked for a card called "that Monster" and did nothing. 24-090L Leon's "if you
	// control 1 or less Job Rebel" fell to the self-damage reader, which hurt him whatever he
	// controlled. 24-050C Bartz activated his Backups whether or not any card he owns had been
	// removed from the game. 24-077H The Emperor's "If your opponent has a 《C》, also gain 《C》"
	// gained the second crystal regardless, and the same reader dropped 20-129H Spiritus's "if you
	// have paid 2 or more 《C》 this turn", a condition nothing could answer: no count was kept of the
	// Crystals a player paid.
	// =========================================================================================


	static final String SPIRITUS_20_129H_END_OF_TURN = "At the end of each of your turns, if you have paid 2 or "
			+ "more 《C》 this turn, gain 《C》.";

	// =========================================================================================
	// Opus 22 sweep. A Break Zone cost printed after a discard or a dull — the six Standard Units
	// (22-002C Red Mage and friends), 13-026C Tellah, 15-069C Cu Sith, 16-106R Andrea Rhodea,
	// 20-098R Chadley — was swallowed by the cost in front of it, so the card stayed on the field.
	// "Remove N Job X" (22-049H Bartz, 15-094L Nyx) and "1 Card Name Jecht or Card Name Sin"
	// (30-007L) looked for a card of that whole name and could never be paid. 22-039C Epiornis's
	// second blocking limit, behind Damage 3, was not read, and a printed limit outlived the loss of
	// its card's abilities. Boosts for "the Card Name Yuri you control" (22-046R Chelinka, 20-048R
	// Stiltzkin), "the Earth Forwards you control" (2-081L Gabranth, 28-112C Lion) and "then Yang"
	// (2-091C) went to a card of that literal name, as did 4-071R Raya-O-Senna's second shield. The
	// CPU paid "Put the top N cards of your deck into the Break Zone" (22-075H Edea) from its
	// opponent's deck, and answered every "select 1 number" (22-077H Garuda (III)) with 11.
	// =========================================================================================

	/** Uses {@code src}'s {@code index}th action ability for P2 and resolves it. */
	static boolean p2Uses(MainWindow mw, CardData src, int index) {
		boolean used = mw.autoAbilityTriggers.executeP2AbilityActivation(src.actionAbilities().get(index), src,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0);
		resolveStack(mw);
		return used;
	}

	// =========================================================================================
	// Opus 21 sweep. (Board behaviour.) A chosen Forward that is only marked "remove it from the game
	// instead" (21-008R Vermilion Bird l'Cie Caetuna); "Dull it and it gains …" (21-009C Warrior), and a
	// Job choice whose type noun was read into the Job (also 25-037H Queen, 3-051R Eight); power
	// beside a quoted "cannot be chosen" shield (21-131S Warrior of Light and four older cards); what
	// follows a declined search (21-134S Bartz); Break Zone costs by plural, Character, Category and
	// the other printed types (21-008R, 14-106H Golbez), and what the CPU will give up for them; damage
	// shields over two subjects (21-106H Jed, 21-113R Bikke); a P2 Monster entering dull (21-078C Ram).
	// =========================================================================================

	/** Runs {@code text} as an ability of {@code source}, controlled by {@code isP1}. */
	static void abilityOf(MainWindow mw, CardData source, boolean isP1, String text) {
		mw.currentAbilitySource = source;
		mw.currentAbilitySourceIsP1 = isP1;
		try {
			ActionResolver.parse(text, source).accept(mw.buildGameContext(isP1));
		} finally {
			mw.currentAbilitySource = null;
		}
	}

	// =========================================================================================
	// The choice made for the Stack is the choice the effect acts on. (Board behaviour.) Every card
	// here goes through its trigger or activation and the Stack, beside a card its own words leave
	// out: a condition in the choice, a type noun after a Job or a Card Name, "opponent controls" or
	// "in your Break Zone" printed after a second set, and effects that make their choice whole.
	// =========================================================================================

	/** P2's card enters the field and everything it puts on the Stack resolves. */
	static CardData p2Enters(MainWindow mw, CardData card) {
		if (card.isBackup()) {
			placeBackup(mw, card, false);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(card, false);
		} else {
			placeP2Forward(mw, card);
		}
		resolveStack(mw);
		return card;
	}

	/** {@code cards} in P2's Break Zone. */
	static void buryP2(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
	}

	static Set<String> namesOf(List<CardData> cards) {
		return cards.stream().map(CardData::name).collect(Collectors.toSet());
	}

	static CardData jobCard(String name, String element, String type, int cost, String job) {
		return dealt(name, element, type, cost, type.equals("Backup") ? 0 : 7000, job, null, "");
	}

	// =========================================================================================
	// Choices that are no card on the field or in a Break Zone — another entry on the Stack, a card in
	// a Damage Zone, a card removed from the game — are made as the effect goes on the Stack too.
	// (Board behaviour.)
	// =========================================================================================

	/** P1's Summon goes on the Stack and waits there, choosing {@code targets}. */
	static StackEntry p1SummonWaits(MainWindow mw, String name, String text, List<ForwardTarget> targets) {
		CardData summon = makeSummon(name, "Fire", 2, text);
		mw.gameState.getIdentity().put(summon, true);
		for (int i = 0; i < 9; i++) {
			CardData filler = makeForward("Filler" + i, "Fire", 9, 1000);
			mw.gameState.getIdentity().put(filler, true);
			mw.gameState.getP1MainDeck().add(filler);
		}
		mw.pushSummonOnStack(summon, true, 0, 0, false, targets, true);
		return mw.gameState.peekStack();
	}

	/** P2's ability goes on the Stack above what is there. */
	static StackEntry p2Answers(MainWindow mw, String name, String text) {
		int before = mw.gameState.stackSize();
		placeP2Forward(mw, dealt(name, "Ice", "Forward", 5, 7000, null, null, "When " + name + " enters the field, " + text));
		assertEquals(before + 1, mw.gameState.stackSize(), name);
		return mw.gameState.peekStack();
	}

	/** What {@code entry} chose that is no target slot. */
	static List<StackPick> picksOf(MainWindow mw, StackEntry entry) {
		assertNotNull(mw.stackSelections.get(entry), entry.source().name() + " chose nothing on the Stack");
		return mw.stackSelections.get(entry).stream().flatMap(c -> c.picks().stream()).toList();
	}

	// =========================================================================================
	// Opus 20 sweep. (Board behaviour.) Costs that name what may pay them: counters removed from other
	// Characters (20-028R Cissnei, 15-020R Rinok, 15-079R Ba'Gamnan), CP limited to Backups or Elements
	// (20-077L Tifa, 10-129L Hein), and a Break Zone card that is part of its own price (20-069H Chaos,
	// 20-076C Sonon, 18-126L Lightning). "If [name] was cast" (20-044L Edge). A granted "put into the
	// Break Zone" ability, and one an effect took away (20-104R Ramza). Another card leaving the field
	// (20-065H Antlion (IV), 25-097H Doctor Cid, 19-136S Noel), and what a Monster acting as a Forward
	// is dealt. Draws counted by the Break Zone (20-120C Fisher), Job with Category (20-090H G'raha Tia),
	// an effect waiting on the opponent's end of turn (20-057L The Goddess), and the Element the CPU
	// names (20-007L The Demon).
	// =========================================================================================

	/** P2's own Main Phase 1, where its Break Zone abilities may be used. */
	static MainWindow p2MainPhase() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		return mw;
	}

	static boolean p2CanUse(MainWindow mw, CardData src, int index) {
		return mw.canActivateAbility(src.actionAbilities().get(index), false, CardState.ACTIVE, 0, src, false);
	}

	static void giveP2Hand(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
	}

	static CardData placeP2Monster(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.placeP2CardInMonsterZone(card);
		return card;
	}

	static CardData antlion() {
		return dealt("Antlion (IV)", "Earth", "Monster", 3, 0, null, "IV", "When a Backup enters your field or a Backup you control "
				+ "leaves the field, until the end of the turn, Antlion (IV) also becomes a Forward with 9000 power and \"When "
				+ "Antlion (IV) is dealt damage, choose up to 1 Forward opponent controls. Deal it the same amount of damage.\" "
				+ "This effect will trigger only once per turn.");
	}

	// =========================================================================================
	// What the CPU pays for 《X》, and what it takes for it. (Board behaviour.) Action abilities
	// (20-067R Ifalna, 5-108L Zemus, 8-078L Nacht's 《X》《X》, 25-118H Golbez, 11-032C Black Mage),
	// counters removed as X (13-067L Leo), an 《X》 paid as the effect resolves (17-115R Maquis), and a
	// limit on what may pay it (26-040R Menphina). With them, "your opponent selects" (20-121C
	// Lunafreya, 20-106R Alphinaud), where the CPU is the opponent selecting.
	// =========================================================================================


	/** The CPU's Main Phase offers {@code src}'s abilities, and what it uses resolves. */
	static boolean cpuUses(MainWindow mw, CardData src) {
		boolean used = new ComputerPlayer(mw).tryP2UseAbility(src, false, CardState.ACTIVE, 0, () -> {}, () -> {});
		resolveStack(mw);
		return used;
	}

	// =========================================================================================
	// Opus 18 sweep. (Board behaviour.) What a Backup can produce CP of, one answer for either seat
	// (18-056C Cait Sith (XI), 24-044H Zidane, 18-068R Rikku, 18-076C Cid Kramer). Forwards leaving
	// together (18-011R Paine), narrow shields (18-029R Hein, 18-053C Delusory Knight, 18-090R Kalmia,
	// 18-047H Bartz), conditions and exclusions by Element (18-009H Tidus, 22-005R Ignacio, 18-052H
	// Ahriman), attack, block and chosen-by subjects that never fired (18-008H Two-Headed Dragon,
	// 18-133S Ignis, 8-143S Cloud, 18-032C Phantasmal Girl), Warp (18-018R Alhanalem, 18-115L Melvien),
	// and what the CPU aims at, names and selects.
	// =========================================================================================


	static void p2Damage(MainWindow mw, int n) {
		for (int i = 0; i < n; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
	}

	/** Runs {@code act} as an effect of a card on {@code isP1}'s side. */
	static void effectOf(MainWindow mw, boolean isP1, Consumer<GameContext> act) {
		mw.currentAbilitySource     = makePlainBackup("Source", "Fire", 1);
		mw.currentAbilitySourceIsP1 = isP1;
		try { act.accept(mw.buildGameContext(isP1)); }
		finally { mw.currentAbilitySource = null; }
	}

	static ForwardTarget p2At(ForwardTarget.CardZone zone) { return new ForwardTarget(false, 0, zone); }

	// =========================================================================================
	// "Deals damage to a Forward" abilities in a party battle: each member that dealt damage acts
	// on the blocker, and the blocker on each member it dealt damage to.
	// =========================================================================================

	static CardData luso() {
		return dealt("Luso", "Wind", "Forward", 2, 3000, null, null, "When Luso deals damage to a Forward, break it.");
	}

	// =========================================================================================
	// Opus 14 sweep. (Board behaviour.) Abilities that never took hold: the beast-tribe Backups
	// (14-001C Amalj'aa), boosts counted off the Break Zone (14-023L Gilgamesh (FFBE), 14-090R
	// Ramuh, 12-014R Bahamut), "3 or more Job X or Card Name X" (14-014C Samurai), 14-101R Ultros,
	// 14-108H Jecht Block, and 14-031R Good King Moggle Mog XII on P2's side. Abilities that reached
	// too far: 14-006R Ifrit in combat, 14-015R Zenos, 14-115L Shinryu; half of 14-059R Wol's and
	// 14-036L Shiva's; and what the CPU pays with (14-079R Aphmau) and aims at (14-050R Naja Salaheem).
	// =========================================================================================

	/** Puts {@code cards} in P2's hand. */
	static void p2Holds(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
	}

	/** Resolves {@code text} as an effect of P2's. */
	static void p2Resolves(MainWindow mw, String text) {
		ActionResolver.parse(text, makeForward("Source", "Fire", 1, 1000)).accept(mw.buildGameContext(false));
		resolveStack(mw);
	}

	// =========================================================================================
	// Opus 10 sweep. (Board behaviour.) "Choose 1 Summon" is a Summon on the Stack (10-040R Qun'mi,
	// 1-053C Summoner and seven more), and "choosing a Backup you control" is a Backup (10-063C
	// Y'shtola). A card that means itself beside a second copy (10-038C and 10-096C Knight, 10-084C
	// Monk). Conditions: a Forward "other than Elza" (10-109C), Backups "all of different Elements"
	// (10-010C Onion Knight), attacking with 2 or more Forwards (10-137S Lightning), "an Earth
	// Forward" (10-070H Sieghard). Whose points of damage (10-052L Cid) and a put that is no break
	// (10-088H Garland). In the CPU's hands: 10-131S Ace, 10-028L Cloud of Darkness, 10-004H Caius,
	// 10-129L Hein, 10-024R Eald'narche.
	// =========================================================================================


	static CardData knight() {
		return dealtMulticard("Knight", 2, 5000, "When Knight or a Character enters your field, Knight gains +2000 power until the end of the turn.");
	}

	// =========================================================================================
	// Opus 9 sweep. (Board behaviour.) What Wol 9-121L is paid with; "any Element other than"
	// (9-091H Nero (XIV)); the card type of a "Category X" dig (9-023R Quistis and 35 more); damage
	// boosts "to a Forward" that name no side (9-029C Terra and her family); a printed "cannot
	// attack" once its abilities are lost (9-024C Airborne Trooper). In the CPU's hands: "[Name]
	// cannot attack" (9-005H King of Eblan, 10-011R Naji), 9-022L Vayne's price, 9-075R Yang's
	// boost, and 9-100R Ravus's two dulls. Rhitahtyn 9-020R's test is with the other delayed effects.
	// =========================================================================================

	static final String WOL_9_121L = "You can only pay with Fire CP, Wind CP, Earth CP or Water CP and you must use CP of "
			+ "2 or more different Elements to play Wol onto the field.";

	static CardData wol() {
		return dealt("Wol", "Light", "Forward", 4, 9000, "Warrior", "FFBE", WOL_9_121L);
	}

	// =========================================================================================
	// Open items of the Opus 9 sweep. "Before paying the cost …, reduce the cost" (9-084H Kain and
	// its family), as both sides price it and as the CPU buys it; effects that put a card onto a field
	// that may not take it; and what the sweep's shared code did to cards of other sets: conditions on
	// the chosen card (8-043H Lasswell, 10-033L Squall, 30-058C Gladiator), damage raised for or by one
	// card (3-016H Palom, 5-056H Cid Pollendina, 20-091C Illusionist, 5-010C Manasvin Warmech), and a
	// lone Freeze.
	// =========================================================================================


	/** Active Backups of {@code elements} for {@code isP1}. */
	static void payers(MainWindow mw, boolean isP1, String... elements) {
		for (int i = 0; i < elements.length; i++) placeBackup(mw, makePlainBackup(elements[i] + " " + i, elements[i], 1), isP1);
	}

	/** A field that may take no more of {@code card}: what is on it is put there by {@code seat}. */
	record Barred(String why, CardData card, Consumer<MainWindow> seat) {}

	static List<Barred> barred() {
		return List.of(
				new Barred("a full Backup row", makePlainBackup("New", "Fire", 2), mw -> payers(mw, false, "Water", "Water", "Water", "Water", "Water")),
				new Barred("its name is there", makeForward("Twin", "Fire", 2, 5000), mw -> placeP2Forward(mw, makeForward("Twin", "Ice", 1, 1000))),
				new Barred("a Dark card is there", makeForward("Lit", "Light", 2, 5000), mw -> placeP2Forward(mw, makeForward("Drk", "Dark", 1, 1000))));
	}

	static CardData gladiator() {
		return dealt("Gladiator", "Earth", "Backup", 2, 0, "Standard Unit", "FFTS", "《Earth》《Dull》, put Gladiator into the Break Zone: Choose 1 "
				+ "Forward. If it blocked a Forward this turn, break it.");
	}

	// =========================================================================================
	// Extra costs ("If you cast X, you may pay … as an extra cost"), as the CPU pays them: out of its
	// Break Zone (18-084C Ramuh, 18-136S Titan, 18-096C Leviathan), a card in hand (24-065H Fenrir),
	// CP (17-090R Ixion, 27-037C Red Mage, 14-128H Prishe, 24-038H Valefor) or Crystals (28-087H
	// Bahamut SIN); and a Backup put into the Break Zone for CP (8-053H Sherlotta).
	// =========================================================================================


	static List<String> names(Collection<CardData> cards) { return cards.stream().map(CardData::name).toList(); }

	// =========================================================================================
	// Priming, as the CPU does it: its own Main Phase, for CP its next cast does not want or where the
	// Eikon is worth more than the cast loses by it, and into the printing worth most.
	// =========================================================================================


	static CardData eikon(String name, int cost, int power, String text) {
		return dealt(name, "Earth", "Forward", cost, power, null, null, text);
	}

	// =========================================================================================
	// Opus 7 sweep. (Board behaviour.) A Forward's attack as a Backup sees it (7-033R Snow, 4-066R
	// Nono); "your opponent selects 1 Forward he/she controls. Dull it and Freeze it." (7-025H Cu
	// Chaspel); Forwards that are Monsters too (7-004C Fritt and its family, 12-096H Quacho Queen);
	// a Monster turned Forward for good with a trait (7-006R Varuna); triggers on battle damage wait
	// for what the battle breaks (7-018L Lann); an EX Burst that offers a discard (7-063C Rem,
	// 17-003C, 19-007C) or is printed without its tag (10-053C Sylph and fourteen more); "when a
	// Forward opponent controls becomes dull" (7-091H The Emperor); discards counted by the board
	// (7-032R Jihl Nabaat, 22-024L Kurasame); "Return Ninja to your hand" beside another Ninja
	// (7-118C); a revealed Summon cast for its cost, or that and its extra cost (7-127L Yuna).
	// =========================================================================================


	static CardData alsoAMonster(String name, int cost) {
		return dealt(name, "Fire", "Forward", cost, 4000, null, null, name + " is also a Monster in all situations.");
	}

	/** A {@link CastPayment} answer: {@code discards} from hand and the first {@code dulls} Backups. */
	static List<Integer> payment(int dulls, Integer... discards) {
		return new CastPayment(List.of(discards), IntStream.range(0, dulls).boxed().toList(), Map.of(), Map.of()).toAnswer();
	}

	// =========================================================================================
	// Opus 6 sweep. (Board behaviour.) A card removed from its Battle (6-062R Rikku); a shield
	// against breaks that deal no damage, when everything is broken (6-083H Y'shtola and eighteen
	// more); "the next damage it deals to a Forward becomes 0" spent by an ability (6-060H Lezaford,
	// 4-070C Archer); a play from hand or a search (6-124L Yuna); and the CPU's side of a free cast
	// on a menu (6-064H Ajido-Marujido, 8-042L Dark Fina), of "the first … the other" (6-107R
	// Ultimecia) and of an exact number to choose (13-009H Selphie), made up with a card
	// of its own where that is a fair trade (20-029C Jihl Nabaat, 23-028L Cecil).
	// =========================================================================================

	static CardData rikku() {
		return dealt("Rikku", "Wind", "Forward", 3, 7000, "Gullwings", "X", "[[s]]Escape[[/]] 《S》: Remove Rikku from the Battle. "
				+ "You can only use this ability when Rikku is in Battle.");
	}

	/** P2's main phase against P1's Forwards of these costs, P2 with two active Ice Backups. */
	static MainWindow facing(int... costs) {
		MainWindow mw = p2MainPhase();
		for (int i = 0; i < costs.length; i++) placeP1Forward(mw, makeForward("Foe " + i, "Fire", costs[i], 9000));
		payers(mw, false, "Ice", "Ice");
		mw.gameState.getP2Hand().clear();
		return mw;
	}

	static void damaged(MainWindow mw, boolean isP1, int points) {
		for (int i = 0; i < points; i++)
			(isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).add(makeForward("Damage " + i, "Fire", 1, 1000));
	}

	// =========================================================================================
	// Opus 4 sweep. (Board behaviour.) "When [X] deals damage to a Forward" is said of its abilities'
	// damage and of its half of a fight as much as of battle's (4-039R Rogue, 27-125S Luso, 27-007H
	// Gulool Ja Ja, 20-014R Tifa); a break waiting for the next Main Phase 1 (4-007H Cyan); the other
	// half of a reveal (4-109H Hildibrand); and two triggers worded as no other printing words them
	// (4-089R Barret, 4-111H Behemoth).
	// =========================================================================================


	/** A P2 Forward named Striker, standing. */
	static CardData striker(MainWindow mw, String element, int power, String text) {
		CardData c = dealt("Striker", element, "Forward", 3, power, null, null, text);
		placeP2Forward(mw, c);
		return c;
	}

	// =========================================================================================
	// Opus 3 sweep. (Board behaviour.) Unions written "1 X or 1 Card Name Y" (3-010R Gekkou, 3-059H
	// King Tycoon), a card found that may go to the hand or the field (3-012L Zack), Forwards that
	// cannot block when the CPU looks for a blocker (3-111H Jack), a second Card Name wherever a name is
	// asked for (PR-196 Balthier & Fran), the Jobs of the Forwards beside a card (3-065L Bartz), and
	// single wordings: 3-025C Emina, 3-035R Shelke, 3-051R Eight, 3-084C WRO Member, 3-101R Enuo,
	// 3-118H Lightning, 3-133C Quina, 3-138H Ceodore, 3-154S Zidane, 30-041R Fat Chocobo.
	// =========================================================================================


	static CardData plain(String name) { return makeForward(name, "Fire", 1, 1000); }

	static CardData withJob(String name, String job) { return makeJobCard(name, "Fire", "Forward", job); }

	// =========================================================================================
	// Cards that watch cards leave the field, as they leave it themselves
	// =========================================================================================

	static final String CECIL_28_011H = "When a Forward you control is put from the field into the Break Zone, choose 1 "
			+ "Forward opponent controls. Deal it 7000 damage.";

	static CardData cecil() { return dealt("Cecil", "Fire", "Forward", 4, 8000, "Paladin", "IV", CECIL_28_011H); }
}
