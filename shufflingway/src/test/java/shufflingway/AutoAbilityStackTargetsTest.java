package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * What an auto ability carries onto the Stack from its push-time target selection — see
 * {@link AutoAbilityTriggers#targetsForStack}. A {@code null} result means "choose again as it
 * resolves"; an empty list means "this ability has no targets".
 */
class AutoAbilityStackTargetsTest {

    private static CardData makeForward(String name, String element, int cost, int power) {
        return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    private static MainWindow boardWithGilgameshAndShiva() {
        MainWindow mw = new MainWindow();
        CardData gilgamesh = makeForward("Gilgamesh", "Lightning", 5, 9000);
        mw.gameState.getIdentity().put(gilgamesh, true);
        mw.placeCardInForwardZone(gilgamesh);
        CardData shiva = makeForward("Shiva", "Ice", 3, 7000);
        mw.gameState.getIdentity().put(shiva, false);
        mw.placeP2CardInForwardZone(shiva);
        return mw;
    }

    // Gilgamesh 27-079H: "choose up to 2 Forwards. Dull them." The player was offered Forwards and
    // picked none. That is the choice; asking again at resolution made them decline it twice.
    @Test
    void aDeclinedUpToChoiceIsKeptAsAChoiceOfNone() {
        MainWindow mw = boardWithGilgameshAndShiva();
        CardData gilgamesh = mw.p1ForwardCards.get(0);
        assertEquals(List.of(), AutoAbilityTriggers.targetsForStack(new ArrayList<>(),
                "Choose up to 2 Forwards. Dull them.", gilgamesh, mw.buildGameContext(true)));
    }

    // Nothing eligible as the ability went on the Stack: it has no legal target, so it is removed
    // from the Stack (rule 11.8.4). It carries the empty choice, and its resolution is cancelled.
    @Test
    void nothingEligibleIsAChoiceOfNone() {
        MainWindow mw = new MainWindow();
        CardData gilgamesh = makeForward("Gilgamesh", "Lightning", 5, 9000);
        mw.gameState.getIdentity().put(gilgamesh, true);
        mw.placeCardInForwardZone(gilgamesh);
        assertEquals(List.of(), AutoAbilityTriggers.targetsForStack(new ArrayList<>(),
                "Choose up to 2 Forwards opponent controls. Dull them.", gilgamesh, mw.buildGameContext(true)));
    }

    // A Summon on the Stack is not on the field, so the field's eligibility says nothing about it:
    // Seven 9-048C's "choose 1 Summon" still chooses as it resolves.
    @Test
    void aChoiceOfASummonStillChoosesAtResolution() {
        MainWindow mw = new MainWindow();
        CardData seven = makeForward("Seven", "Fire", 2, 0);
        mw.gameState.getIdentity().put(seven, false);
        assertNull(AutoAbilityTriggers.targetsForStack(new ArrayList<>(),
                "choose 1 Summon. Cancel its effect.", seven, mw.buildGameContext(false)));
    }

    // A choice that is not "up to" cannot be declined, so an empty one keeps the old fallback.
    @Test
    void anEmptyRequiredChoiceStillChoosesAtResolution() {
        MainWindow mw = boardWithGilgameshAndShiva();
        CardData gilgamesh = mw.p1ForwardCards.get(0);
        assertNull(AutoAbilityTriggers.targetsForStack(new ArrayList<>(),
                "Choose 1 Forward. Dull it.", gilgamesh, mw.buildGameContext(true)));
    }

    @Test
    void picksAndNoSelectionPassThroughUnchanged() {
        MainWindow mw = boardWithGilgameshAndShiva();
        CardData gilgamesh = mw.p1ForwardCards.get(0);
        List<ForwardTarget> picked = List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));
        assertEquals(picked, AutoAbilityTriggers.targetsForStack(picked,
                "Choose up to 2 Forwards. Dull them.", gilgamesh, mw.buildGameContext(true)));
        assertNull(AutoAbilityTriggers.targetsForStack(null,
                "Draw 1 card.", gilgamesh, mw.buildGameContext(true)));
    }

    // =========================================================================================
    // What the player answering an entry is told it settled (MainWindow.stackChoiceLines)
    //
    // The option of a menu is declared, and the targets chosen, as an ability goes on the Stack
    // (rules 11.8.10, 11.8.9). Reported from a game against the CPU: Physalis 13-028L's window
    // printed her whole menu, and neither the option taken nor the Character it was aimed at.
    // =========================================================================================

    private static final String PHYSALIS_13_028L = "When Physalis enters the field or attacks, if your opponent has "
            + "3 cards or less in their hand, select 1 of the 2 following actions. If your opponent has no cards in "
            + "their hand, select up to 2 of the 2 following actions instead. \"Choose 1 Character. Dull it and "
            + "Freeze it.\" \"Draw 1 card.\"";

    /** P2's {@code text} waiting on the Stack over a board where P1 has {@code handSize} cards and a Viking. */
    private static MainWindow p2Arrives(String name, String text, int handSize) {
        MainWindow mw = new MainWindow();
        TestCards.placeP1Forward(mw, makeForward("Viking", "Water", 5, 9000));
        for (int i = 0; i < handSize; i++) {
            CardData held = makeForward("Held " + i, "Fire", 1, 1000);
            mw.gameState.getIdentity().put(held, true);
            mw.gameState.getP1Hand().add(held);
        }
        TestCards.placeP2Forward(mw, TestCards.makeTextCard(name, "Ice", "Forward", 5, 9000, null, text));
        assertEquals(1, mw.gameState.stackSize());
        return mw;
    }

    private static List<String> linesOnTop(MainWindow mw) {
        return mw.stackChoiceLines(mw.gameState.peekStack());
    }

    @Test
    void theOptionTakenAndTheCardChosenAreBothSpelledOut() {
        MainWindow mw = p2Arrives("Physalis", PHYSALIS_13_028L, 3);
        assertEquals(List.of("Selected: Choose 1 Character. Dull it and Freeze it.", "Target: Viking (yours)"),
                linesOnTop(mw));

        assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "nothing has resolved yet");
        mw.resolveTopOfStack();
        assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "and it does what it said it would");
        assertTrue(mw.gameLogText().contains("As declared: Choose 1 Character. Dull it and Freeze it."), mw.gameLogText());
        assertFalse(mw.gameLogText().contains("] Selected: "),
                "the option is not logged as though it were picked while resolving: " + mw.gameLogText());
    }

    @Test
    void everyOptionTakenIsSpelledOut() {
        assertEquals(List.of("Selected: Choose 1 Character. Dull it and Freeze it.", "Selected: Draw 1 card.",
                "Target: Viking (yours)"), linesOnTop(p2Arrives("Physalis", PHYSALIS_13_028L, 0)));
    }

    @Test
    void aTargetAnEarlierOptionTookIsSaidToBeGone() {
        MainWindow mw = p2Arrives("Hexer", "When Hexer enters the field, select up to 2 of the 2 following actions. "
                + "\"Choose 1 Forward opponent controls. Break it.\" "
                + "\"Choose 1 Forward opponent controls. Dull it and Freeze it.\"", 0);
        mw.resolveTopOfStack();
        String log = mw.gameLogText();
        assertTrue(mw.p1ForwardCards.isEmpty(), log);
        assertTrue(log.contains("Viking is no longer there — no longer a target"), log);
    }

    @Test
    void eachOptionThatChoosesIsFollowedByItsOwnTarget() {
        MainWindow mw = p2Arrives("Twofold", "When Twofold enters the field, select 2 of the 2 following actions. "
                + "\"Choose 1 Forward opponent controls. Deal it 1000 damage.\" "
                + "\"Choose 1 Forward you control. It gains +1000 power until the end of the turn.\"", 0);
        // In the order they were declared, which is the order they resolve in and the CPU's to pick.
        List<String> lines = linesOnTop(mw);
        assertEquals(4, lines.size(), lines.toString());
        assertEquals("Target: Viking (yours)",
                lines.get(1 + lines.indexOf("Selected: Choose 1 Forward opponent controls. Deal it 1000 damage.")));
        assertEquals("Target: Twofold (opponent's)", lines.get(1 + lines.indexOf(
                "Selected: Choose 1 Forward you control. It gains +1000 power until the end of the turn.")));
    }

    @Test
    void aTargetThatHasLeftIsNoLongerOne() {
        MainWindow mw = p2Arrives("Shiva", "When Shiva enters the field, choose 1 Forward opponent controls. Dull it.", 0);
        assertEquals(List.of("Target: Viking (yours)"), linesOnTop(mw));

        mw.buildGameContext(true).returnP1ForwardToHand(0);

        assertEquals(List.of("Target: Viking (no longer a target)"), linesOnTop(mw));
    }

    @Test
    void aBreakZoneTargetSaysWhichBreakZone() {
        MainWindow mw = new MainWindow();
        CardData fallen = makeForward("Fallen", "Ice", 3, 7000);
        mw.gameState.getIdentity().put(fallen, false);
        mw.gameState.getP2BreakZone().add(fallen);
        TestCards.placeP2Forward(mw, TestCards.makeTextCard("Raiser", "Ice", "Forward", 5, 9000, null,
                "When Raiser enters the field, choose 1 Forward in your Break Zone. Add it to your hand."));
        assertEquals(List.of("Target: Fallen (opponent's Break Zone)"), linesOnTop(mw));
    }

    @Test
    void anEntryChosenOnTheStackIsNamed() {
        MainWindow mw = new MainWindow();
        CardData reeve = TestCards.makeTextCard("Reeve", "Fire", "Forward", 3, 7000, null,
                "When Reeve enters the field, draw 1 card.");
        mw.gameState.getIdentity().put(reeve, true);
        mw.gameState.pushStack(new StackEntry(reeve, null, reeve.autoAbilities().get(0), true, 0, false, null,
                false, false, 0, 0));
        CardData summon = TestCards.makeSummon("Silence", "Water", 2, "Choose 1 auto-ability. Cancel its effect.");
        mw.gameState.getIdentity().put(summon, false);
        mw.pushSummonOnStack(summon, false, 0, 0, false, null, false);

        assertEquals(List.of("Target: Reeve's auto-ability"), linesOnTop(mw));
    }

    @Test
    void aChoiceOfNoneSaysSoAndAnEntryThatChoosesNothingSaysNothing() {
        MainWindow none = new MainWindow();
        TestCards.placeP2Forward(none, TestCards.makeTextCard("Gilgamesh", "Lightning", "Forward", 5, 9000, null,
                "When Gilgamesh enters the field, choose up to 2 Forwards opponent controls. Dull them."));
        assertEquals(List.of("Target: none"), linesOnTop(none));

        assertEquals(List.of(), linesOnTop(p2Arrives("Scholar", "When Scholar enters the field, draw 1 card.", 0)));
    }

    @Test
    void aDivisionOfDamageNamesItsTargetsItself() {
        MainWindow mw = p2Arrives("Vivi", "When Vivi enters the field, choose any number of Forwards opponent controls. "
                + "Divide 7000 damage among them as you like. (Units must be 1000.)", 0);
        assertEquals(List.of("Divided: Viking 7000"), linesOnTop(mw));
    }
}
