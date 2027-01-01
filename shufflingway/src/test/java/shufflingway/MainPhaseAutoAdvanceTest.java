package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import shufflingway.graphics.PlayerHandFanPanel;

/**
 * Tests for the Main Phase auto-advance: the timing rule in {@link MainPhaseAutoAdvance}, and
 * {@code MainWindow.p1HasAnyPlay()}, the verdict that decides whether P1 has anything left
 * to do. The Swing timer that joins the two is not driven here; it only feeds one to the other.
 */
public class MainPhaseAutoAdvanceTest {

    // ── Timing ───────────────────────────────────────────────────────────

    @Test
    void waitsOutTheDelayBeforeAdvancing() {
        MainPhaseAutoAdvance a = new MainPhaseAutoAdvance(900);
        assertFalse(a.poll(true, 1_000), "the first ready poll only starts the clock");
        assertFalse(a.poll(true, 1_500));
        assertTrue(a.poll(true, 1_900), "ready for the whole delay: advance");
    }

    @Test
    void aSingleNotReadyPollRestartsTheClock() {
        MainPhaseAutoAdvance a = new MainPhaseAutoAdvance(900);
        a.poll(true, 1_000);
        a.poll(false, 1_800);   // e.g. the player opened a card's menu
        assertFalse(a.poll(true, 1_900), "the run was broken, so the delay starts over");
        assertFalse(a.poll(true, 2_700));
        assertTrue(a.poll(true, 2_800));
    }

    @Test
    void eachAdvanceNeedsAFreshRun() {
        MainPhaseAutoAdvance a = new MainPhaseAutoAdvance(900);
        a.poll(true, 0);
        assertTrue(a.poll(true, 900));
        assertFalse(a.poll(true, 950),
                "a later phase that is also idle waits its own delay rather than advancing at once");
        assertTrue(a.poll(true, 1_850));
    }

    @Test
    void resetDropsARunInProgress() {
        MainPhaseAutoAdvance a = new MainPhaseAutoAdvance(900);
        a.poll(true, 0);
        a.reset();
        assertFalse(a.poll(true, 900));
    }

    // ── What counts as a play ────────────────────────────────────────────

    private static CardData forward(String name, String element, int cost, String text) {
        return new CardData(null, name, element, cost, 5000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), "", List.of(),
                CardData.parseActionAbilities(text), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    private static CardData backup(String name, String element, int cost, String text) {
        return new CardData(null, name, element, cost, 0, "Backup", false, 0, false, false,
                Set.of(), 0, List.of(), "", List.of(),
                CardData.parseActionAbilities(text), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    private static MainWindow inP1Main1() {
        MainWindow mw = new MainWindow();
        mw.gameState.startFirstTurn(GameState.Player.P1);
        while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
        mw.refreshPhaseTracker();
        return mw;
    }

    @Test
    void anEmptyBoardAndHandHasNoPlay() {
        assertFalse(inP1Main1().p1HasAnyPlay());
    }

    @Test
    void anAffordableCardInHandIsAPlay() {
        MainWindow mw = inP1Main1();
        // Discarding either card makes 2 Fire CP, enough to cast the other.
        mw.gameState.getP1Hand().add(forward("Alpha", "Fire", 2, ""));
        mw.gameState.getP1Hand().add(forward("Beta", "Fire", 2, ""));
        assertTrue(mw.p1HasAnyPlay());
    }

    @Test
    void aCardThatCannotBePaidForIsNotAPlay() {
        MainWindow mw = inP1Main1();
        // The only card in hand cannot pay for itself, and there is no Backup to dull.
        mw.gameState.getP1Hand().add(forward("Alpha", "Fire", 3, ""));
        assertFalse(mw.p1HasAnyPlay());
    }

    @Test
    void aUsableFieldAbilityIsAPlayAndAnUnusableOneIsNot() {
        MainWindow mw = inP1Main1();
        mw.placeCardInForwardZone(forward("Drawer", "Water", 2, "《Dull》: Draw 1 card."));
        mw.p1ForwardPlayedOnTurn.set(0, 0);   // on the field since before this turn
        assertTrue(mw.p1HasAnyPlay(), "an active Forward with a 《Dull》 ability can use it");

        mw.p1ForwardStates.set(0, CardState.DULL);
        assertFalse(mw.p1HasAnyPlay(), "dulled, it can no longer pay the 《Dull》 cost");
    }

    // ── What the hand rings in blue ──────────────────────────────────────
    //
    // The ring and the auto-advance give one answer, so a Main Phase held open by a card in hand
    // shows which card it is.

    /** A 4-cost Lightning Forward with "Warp 1 -- 《Lightning》", as Estinien 20-088L has. */
    private static CardData warpForLightning() {
        return new CardData(null, "Estinien", "Lightning", 4, 8000, "Forward", false, 0, false, false,
                Set.of(), 1, List.of("Lightning"), "", List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    @Test
    void aCardThatCanOnlyBeWarpedIsRinged() {
        MainWindow mw = inP1Main1();
        List<CardData> hand = mw.gameState.getP1Hand();
        hand.add(warpForLightning());
        hand.add(forward("Vrtra", "Lightning", 5, ""));

        assertFalse(mw.canCastFromHand(hand.get(0), 0), "one discard does not pay for a cost of 4");
        assertTrue(mw.p1HasAnyPlay(), "but it pays the Warp cost, so the phase waits");
        assertTrue(mw.handCardState(0).playable(), "and the hand shows what for");
        assertFalse(mw.handCardState(1).playable(), "the other card has no play of its own");

        hand.remove(1);
        assertFalse(mw.p1HasAnyPlay());
        assertFalse(mw.handCardState(0).playable(), "nothing is left to pay the Warp cost with");
    }

    @Test
    void aCardWithAnAbilityUsableFromHandIsRingedWhileItCanBeUsed() {
        MainWindow mw = inP1Main1();
        mw.gameState.getP1Hand().add(forward("Coeurl", "Lightning", 2, "Discard Coeurl: Choose 1 Forward. "
                + "Break it. You can only use this ability if Coeurl is in your hand."));
        assertFalse(mw.handCardState(0).playable(), "there is no Forward to choose");

        mw.placeP2CardInForwardZone(forward("Target", "Fire", 2, ""));
        assertTrue(mw.handCardState(0).playable());
        assertTrue(mw.p1HasAnyPlay());
    }

    @Test
    void theHandIsAskedAgainWhenACancelledEntryLeavesTheStack() {
        // Nothing in hand can be cast over an entry on the Stack, so the rings are off until it goes.
        MainWindow mw = inP1Main1();
        mw.gameState.getP1Hand().add(warpForLightning());
        mw.gameState.getP1Hand().add(forward("Vrtra", "Lightning", 5, ""));
        CardData source = forward("Emet-Selch", "Earth", 4, "《Dull》: Choose 1 Forward. Deal it 8000 damage.");
        StackEntry entry = new StackEntry(source, source.actionAbilities().get(0), true);
        mw.gameState.pushStack(entry);
        mw.cancelledStackEntries.add(entry);
        assertFalse(mw.handCardState(0).playable());

        PlayerHandFanPanel fan = mw.p1HandFan = mock(PlayerHandFanPanel.class);
        mw.resolveTopOfStack();
        verify(fan, atLeastOnce()).repaint();
        assertTrue(mw.handCardState(0).playable());
    }

    // ── Priority windows on the opponent's turn ─────────────────────────
    //
    // These used to pass only when P1 had no action ability on the field at all, so a Backup
    // whose one ability was a Special stopped every window even with no same-named card in hand
    // to pay the 《S》. They now ask p1HasAnyPlay, the menus' own answer.

    private static final String SPECIAL_BACKUP_TEXT = "《S》《Dull》: Draw 1 card.";

    private static MainWindow inP2Phase(GameState.GamePhase phase) {
        MainWindow mw = new MainWindow();
        mw.gameState.startFirstTurn(GameState.Player.P2);
        while (mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
        mw.refreshPhaseTracker();
        mw.p1BackupCards[0] = backup("Scholar", "Water", 2, SPECIAL_BACKUP_TEXT);
        mw.p1BackupStates[0] = CardState.ACTIVE;
        return mw;
    }

    @Test
    void anOpponentsMainPhaseWindowPassesWhenTheOnlyAbilityIsAnUnpayableSpecial() {
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(true);
        try {
            MainWindow mw = inP2Phase(GameState.GamePhase.MAIN_1);
            assertTrue(mw.p1BackupCards[0].actionAbilities().get(0).isSpecial(), "fixture must parse as a Special");
            boolean[] passed = { false };
            mw.offerP1MainPhasePriority(() -> passed[0] = true, () -> {});
            assertTrue(passed[0], "no same-named card to discard for 《S》: nothing to wait for");
            assertNull(mw.p1PriorityInP2MainOnDone, "a window that passed itself is not left open");
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    @Test
    void anOpponentsMainPhaseWindowWaitsWhenTheSpecialCanBePaid() {
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(true);
        try {
            MainWindow mw = inP2Phase(GameState.GamePhase.MAIN_1);
            mw.gameState.getP1Hand().add(backup("Scholar", "Water", 2, SPECIAL_BACKUP_TEXT));
            boolean[] passed = { false };
            mw.offerP1MainPhasePriority(() -> passed[0] = true, () -> {});
            assertFalse(passed[0], "the same-named card in hand pays the 《S》, so P1 may use it");
            assertNotNull(mw.p1PriorityInP2MainOnDone);
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    @Test
    void anOpponentsMainPhaseWindowYouHaveUsedUpHasNothingLeft() {
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(true);
        try {
            MainWindow mw = inP2Phase(GameState.GamePhase.MAIN_1);
            CardData payer = backup("Scholar", "Water", 2, SPECIAL_BACKUP_TEXT);
            mw.gameState.getP1Hand().add(payer);
            mw.offerP1MainPhasePriority(() -> {}, () -> {});
            assertFalse(mw.heldPriorityHasNothingLeft(), "the Special can still be paid for");

            mw.gameState.getP1Hand().remove(payer);   // spent, as paying the 《S》 would
            assertTrue(mw.heldPriorityHasNothingLeft(), "the window is still P1's, with nothing left in it");
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    @Test
    void noWindowHeldIsNothingToPass() {
        assertFalse(inP1Main1().heldPriorityHasNothingLeft(), "P1's own Main Phase is the other check's");
    }

    @Test
    void anOpponentsAttackPreparationPassesWhenTheOnlyAbilityIsAnUnpayableSpecial() {
        MainWindow mw = inP2Phase(GameState.GamePhase.ATTACK);
        boolean[] passed = { false };
        mw.offerP1AttackPrepPriority(() -> passed[0] = true);
        assertTrue(passed[0]);
    }

    @Test
    void anOpponentsAttackPreparationWaitsWhenTheSpecialCanBePaid() {
        MainWindow mw = inP2Phase(GameState.GamePhase.ATTACK);
        mw.gameState.getP1Hand().add(backup("Scholar", "Water", 2, SPECIAL_BACKUP_TEXT));
        boolean[] passed = { false };
        mw.offerP1AttackPrepPriority(() -> passed[0] = true);
        assertFalse(passed[0]);
    }

    @Test
    void withDebugOnAWindowThatStaysOpenSaysWhatCouldBePlayedInIt() {
        // A stop that should not have happened then names its own cause.
        String log = logOfAnOpenWindowWithDebug(true);
        assertTrue(log.contains("(you could use Scholar's ability)"), log);
    }

    @Test
    void withDebugOffAWindowThatStaysOpenNamesNoPlay() {
        String log = logOfAnOpenWindowWithDebug(false);
        assertTrue(log.contains("pass priority with 'Next'."), log);
        assertFalse(log.contains("you could"), log);
    }

    /** The log of P1's attack-preparation window on P2's turn, held open by a Backup's ability. */
    private String logOfAnOpenWindowWithDebug(boolean debug) {
        boolean saved = AppSettings.isDebugEnabled();
        AppSettings.setDebugEnabledForTests(debug);
        try {
            MainWindow mw = inP2Phase(GameState.GamePhase.ATTACK);
            mw.gameState.getP1Hand().add(backup("Scholar", "Water", 2, SPECIAL_BACKUP_TEXT));
            mw.offerP1AttackPrepPriority(() -> {});
            return mw.gameLogText();
        } finally {
            AppSettings.setDebugEnabledForTests(saved);
        }
    }

    @Test
    void nothingToPlayIsNoPlayToName() {
        assertNull(inP1Main1().p1AvailablePlay());
    }
}
