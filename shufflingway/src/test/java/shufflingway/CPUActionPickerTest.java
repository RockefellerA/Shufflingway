package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The AI's picks from a "select N of the following actions" menu. */
class CPUActionPickerTest {

    // Seymour 27-028H: "select up to 2 of the 4 following actions."
    private static final String BREAK    = "Choose 1 dull Forward. Break it.";
    private static final String DULL     = "Choose up to 2 Characters. Dull them and Freeze them.";
    private static final String DISCOUNT = "During this turn, the cost required to cast your next Summon is reduced by 4.";
    private static final String DISCARD  = "Your opponent discards 1 card.";
    private static final List<String> SEYMOUR = List.of(BREAK, DULL, DISCOUNT, DISCARD);

    private static CPUActionPicker.Board board(int activeForwards, int dullForwards, int activeOthers,
            int oppHand, boolean ownSummon) {
        return new CPUActionPicker.Board(true, forwards(activeForwards, dullForwards),
                activeForwards + activeOthers, dullForwards, 0, oppHand, ownSummon);
    }

    /** {@code active} active and {@code dull} dull opposing Forwards of cost 3, none damaged. */
    private static List<CPUActionPicker.OpposingForward> forwards(int active, int dull) {
        List<CPUActionPicker.OpposingForward> out = new ArrayList<>();
        for (int i = 0; i < active; i++) out.add(new CPUActionPicker.OpposingForward(3, false, false));
        for (int i = 0; i < dull; i++)   out.add(new CPUActionPicker.OpposingForward(3, true, false));
        return out;
    }

    /** A board whose only opposing Characters are {@code forwards}. */
    private static CPUActionPicker.Board facing(CPUActionPicker.OpposingForward... forwards) {
        int dull = 0;
        for (CPUActionPicker.OpposingForward f : forwards) if (f.dull()) dull++;
        return new CPUActionPicker.Board(true, List.of(forwards), forwards.length - dull, dull, 0, 0, false);
    }

    // Both options choose before either acts, so the dull cannot give the break its target: with no
    // Forward dull already, the second pick goes to something that does work.
    @Test
    void aBreakIsNotTakenOnTheStrengthOfTheDullBesideIt() {
        assertEquals(List.of(DULL, DISCARD), CPUActionPicker.pick(SEYMOUR, 2, true, board(1, 0, 0, 3, false)));
        assertEquals(List.of(DULL, DISCOUNT), CPUActionPicker.pick(SEYMOUR, 2, true, board(1, 0, 0, 3, true)));
        assertEquals(List.of(DULL), CPUActionPicker.pick(SEYMOUR, 2, true, board(1, 0, 0, 0, false)));
    }

    @Test
    void aForwardAlreadyDullIsBrokenAndAnotherDulled() {
        assertEquals(List.of(BREAK, DULL), CPUActionPicker.pick(SEYMOUR, 2, true, board(1, 1, 0, 3, false)));
    }

    // 20-003H Ifrit prints one option twice.
    @Test
    void anOptionPrintedTwiceIsTakenTwiceWhereTheCountAllows() {
        String hit = "Choose 1 Forward. Deal it 5000 damage.";
        List<String> ifrit = List.of(hit, hit);
        assertEquals(List.of(hit), CPUActionPicker.pick(ifrit, 1, false, board(1, 0, 0, 0, false)));
        assertEquals(ifrit, CPUActionPicker.pick(ifrit, 2, true, board(1, 0, 0, 0, false)));
        assertEquals(List.of(), CPUActionPicker.pick(ifrit, 2, true, board(0, 0, 0, 0, false)));
        assertEquals(ifrit, CPUActionPicker.pick(ifrit, 2, false, board(0, 0, 0, 0, false)), "an exact count is met regardless");
    }

    // No Forwards at all: nothing can be broken, so the discard is taken instead.
    @Test
    void withNoForwardsTheOpponentDiscards() {
        assertEquals(List.of(DULL, DISCARD), CPUActionPicker.pick(SEYMOUR, 2, true, board(0, 0, 2, 3, false)));
        assertEquals(List.of(DISCARD), CPUActionPicker.pick(SEYMOUR, 2, true, board(0, 0, 0, 3, false)));
    }

    @Test
    void anEmptyHandIsNotWorthADiscard() {
        assertEquals(List.of(), CPUActionPicker.pick(SEYMOUR, 2, true, board(0, 0, 0, 0, false)));
    }

    @Test
    void theSummonDiscountIsTakenOnlyWithASummonInHand() {
        assertEquals(List.of(DULL, DISCOUNT), CPUActionPicker.pick(SEYMOUR, 2, true, board(0, 0, 2, 3, true)));
    }

    @Test
    void aBreakWithNothingDullIsPassedOverForTheOnlyPick() {
        assertEquals(List.of(DULL), CPUActionPicker.pick(SEYMOUR, 1, true, board(1, 0, 0, 3, false)));
    }

    // An exact count still has to be met, dead options and all.
    @Test
    void anExactCountIsFilledWithDeadOptions() {
        assertEquals(List.of(BREAK, DULL), CPUActionPicker.pick(SEYMOUR, 2, false, board(0, 0, 0, 0, false)));
    }

    @Test
    void anOpponentBreakZoneRemovalIsPreferredWhenItHoldsCardsAndDroppedWhenEmpty() {
        String remove = "Remove 1 card in your opponent's Break Zone from the game.";
        String draw = "Draw 1 card.";
        List<String> menu = List.of(draw, remove);
        CPUActionPicker.Board full = new CPUActionPicker.Board(false, List.of(), 0, 0, 0, 0, false);
        CPUActionPicker.Board empty = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false);
        assertEquals(List.of(remove), CPUActionPicker.pick(menu, 1, true, full));
        assertEquals(List.of(draw), CPUActionPicker.pick(menu, 1, true, empty));
    }

    // Tidus 22-122L: "select up to 3 of the 3 following actions." Each removal names no side, so
    // with no opposing Character of its kind the AI's own would be the one taken off the field.
    private static final String TIDUS_FORWARD = "Choose 1 Forward. Put it at the bottom of its owner's deck.";
    private static final String TIDUS_BACKUP  = "Choose 1 Backup. Put it on top of its owner's deck.";
    private static final String TIDUS_DRAW    = "Draw 2 cards.";
    private static final List<String> TIDUS = List.of(TIDUS_FORWARD, TIDUS_BACKUP, TIDUS_DRAW);

    @Test
    void aRemovalIsTakenOnlyWhenTheOpponentHasSomethingOfThatKind() {
        CPUActionPicker.Board both = new CPUActionPicker.Board(true, forwards(1, 0), 2, 0, 1, 0, false);
        CPUActionPicker.Board noBackup = new CPUActionPicker.Board(true, forwards(1, 0), 1, 0, 0, 0, false);
        CPUActionPicker.Board nothing = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false);
        assertEquals(TIDUS, CPUActionPicker.pick(TIDUS, 3, true, both));
        assertEquals(List.of(TIDUS_FORWARD, TIDUS_DRAW), CPUActionPicker.pick(TIDUS, 3, true, noBackup));
        assertEquals(List.of(TIDUS_DRAW), CPUActionPicker.pick(TIDUS, 3, true, nothing));
    }

    // Live options first, then the dead ones the count still demands.
    @Test
    void anExactCountStillTakesADeadRemoval() {
        CPUActionPicker.Board nothing = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false);
        assertEquals(List.of(TIDUS_DRAW, TIDUS_FORWARD, TIDUS_BACKUP),
                CPUActionPicker.pick(TIDUS, 3, false, nothing));
    }

    // A chosen Forward named by its state or cost is worth choosing only when an opposing Forward
    // meets every qualifier. Read as plain "something to choose", each of these was taken against a
    // board that had nothing it could reach, and the select resolved to nothing.
    private static final String TONBERRY_BREAK = "Choose 1 active Forward of cost 3 or less. Break it.";
    private static final String TONBERRY_LOOK  = "Look at the top 2 cards of your deck. Add 1 card among them "
            + "to your hand and return the other card to the bottom of your deck.";
    private static final String IRON_GIANT_CHEAP = "Choose 1 Forward of cost 2 or less. Deal it 5000 damage.";
    private static final String IRON_GIANT_DULL  = "Choose 1 dull Forward. Deal it 7000 damage.";
    private static final String WU_BREAK = "Choose 1 damaged Forward. Break it.";
    private static final String WU_FIGHT = "Choose 1 Forward opponent controls. Vajradhara Wu and the chosen "
            + "Forward deal damage equal to their respective power to the other.";

    @Test
    void anActiveCost3ForwardIsBrokenAndADullOneIsNot() {
        List<String> menu = List.of(TONBERRY_BREAK, TONBERRY_LOOK);
        assertEquals(List.of(TONBERRY_BREAK),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(3, false, false))));
        assertEquals(List.of(TONBERRY_LOOK),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(2, true, false))),
                "dull, so not \"active\"");
        assertEquals(List.of(TONBERRY_LOOK),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(4, false, false))),
                "cost 4, so not \"3 or less\"");
    }

    @Test
    void aCostCeilingTheBoardCannotMeetGivesWayToTheDullTarget() {
        List<String> menu = List.of(IRON_GIANT_CHEAP, IRON_GIANT_DULL);
        assertEquals(List.of(IRON_GIANT_DULL),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(5, true, false))));
        assertEquals(List.of(IRON_GIANT_CHEAP),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(2, false, false))));
    }

    @Test
    void aDamagedForwardIsBrokenAndWithoutOneTheFightIsTaken() {
        List<String> menu = List.of(WU_BREAK, WU_FIGHT);
        assertEquals(List.of(WU_BREAK),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(6, false, true))));
        assertEquals(List.of(WU_FIGHT),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(3, false, false))));
    }

    // 26-130H Lightning: "select 1 of the 2 following actions." Taken at face value, the play was
    // picked with nothing in hand it could take, and the select resolved to nothing.
    private static final String LIGHTNING_PLAY   = "Play 1 Card Name Lightning of cost 4 or less from your hand onto the field.";
    private static final String LIGHTNING_SEARCH = "Search for 1 Card Name Lightning and add it to your hand.";

    @Test
    void aPlayFromHandIsTakenOnlyWhenTheHandHoldsACardItWouldPlay() {
        List<String> menu = List.of(LIGHTNING_PLAY, LIGHTNING_SEARCH);
        CPUActionPicker.Board inHand  = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false, LIGHTNING_PLAY::equals);
        CPUActionPicker.Board notHeld = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false, option -> false);
        assertEquals(List.of(LIGHTNING_PLAY), CPUActionPicker.pick(menu, 1, false, inHand));
        assertEquals(List.of(LIGHTNING_SEARCH), CPUActionPicker.pick(menu, 1, false, notHeld));
    }

    @Test
    void anExactCostIsReadAsThatCostAlone() {
        String breakOne = "Choose 1 Forward of cost 1. Break it.";
        String draw = "Draw 1 card.";
        List<String> menu = List.of(breakOne, draw);
        assertEquals(List.of(breakOne),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(1, false, false))));
        assertEquals(List.of(draw),
                CPUActionPicker.pick(menu, 1, false, facing(new CPUActionPicker.OpposingForward(2, false, false))));
    }

    @Test
    void anOptionWithNothingToChooseIsLeftForOneThatHasSomething() {
        String salvage = "Choose 1 Forward in your Break Zone. Add it to your hand.";
        String boost   = "Choose 1 Forward you control. It gains +2000 power until the end of the turn.";
        List<String> menu = List.of(salvage, boost);
        CPUActionPicker.Board onlyBoost = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false, option -> true, boost::equals);
        CPUActionPicker.Board neither   = new CPUActionPicker.Board(true, List.of(), 0, 0, 0, 0, false, option -> true, option -> false);
        assertEquals(List.of(boost), CPUActionPicker.pick(menu, 1, false, onlyBoost));
        assertEquals(List.of(boost), CPUActionPicker.pick(menu, 2, true, onlyBoost));
        assertEquals(List.of(), CPUActionPicker.pick(menu, 1, true, neither));
        assertEquals(List.of(salvage), CPUActionPicker.pick(menu, 1, false, neither), "an exact count is met regardless");
    }

    // Palom 8-041H.
    @Test
    void anOptionOnAllOfThemNeedsOneToReach() {
        String backups = "Dull all the Backups opponent controls.", each = "Each player discards 1 card from his/her hand.",
                freeze = "Choose 1 Forward. Freeze it.";
        List<String> palom = List.of(each, backups, freeze);
        assertEquals(List.of(freeze), CPUActionPicker.pick(palom, 1, false, board(1, 0, 0, 0, false)));
        assertEquals(List.of(each), CPUActionPicker.pick(palom, 1, false, board(1, 0, 0, 2, false)));
        CPUActionPicker.Board withBackup = new CPUActionPicker.Board(true, forwards(1, 0), 2, 0, 1, 0, false);
        assertEquals(List.of(backups), CPUActionPicker.pick(palom, 1, false, withBackup));

        String hitAll = "Deal 5000 damage to all the Forwards opponent controls.", hitDull = "Deal 4000 damage to all the dull Forwards opponent controls.",
                draw = "Draw 1 card.";
        assertEquals(List.of(draw), CPUActionPicker.pick(List.of(hitAll, draw), 1, false, board(0, 0, 2, 0, false)));
        assertEquals(List.of(hitAll), CPUActionPicker.pick(List.of(hitAll, draw), 1, false, board(1, 0, 0, 0, false)));
        assertEquals(List.of(draw), CPUActionPicker.pick(List.of(hitDull, draw), 1, false, board(1, 0, 0, 0, false)));
        assertEquals(List.of(hitDull), CPUActionPicker.pick(List.of(hitDull, draw), 1, false, board(0, 1, 0, 0, false)));
    }
}
