package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import shufflingway.net.ActionType;
import shufflingway.net.ChoiceKind;
import shufflingway.net.GameAction;
import shufflingway.net.MatchSetup;

/**
 * The Phase 1 multiplayer invariant: two clients starting from the same {@link MatchSetup}
 * deal the same game, each seating itself as P1.
 *
 * <p>These build both clients' {@link GameState} in one JVM and compare them, which is the
 * closest a unit test gets to the two-window check — {@code MainWindow} is not headless.
 */
class MultiplayerSetupTest {

    private static final List<String> HOST_SERIALS   = List.of("h1", "h2", "h3");
    private static final List<String> JOINER_SERIALS = List.of("j1", "j2", "j3");

    private static CardData card(String name, int cost) {
        return new CardData(null, name, "Fire", cost, 5000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /** A 50-card deck whose cards are all distinguishable, so any reordering shows up. */
    private static List<CardData> deck(String prefix) {
        List<CardData> cards = new ArrayList<>();
        for (int i = 0; i < 50; i++) cards.add(card(prefix + "-" + i, i % 9));
        return cards;
    }

    private static List<String> names(java.util.Collection<CardData> cards) {
        return cards.stream().map(CardData::name).toList();
    }

    private static MatchSetup hostSetup(long seed, boolean hostGoesFirst) {
        return new MatchSetup(1, JOINER_SERIALS, "Joiner Deck", "Joiner", seed, true, hostGoesFirst);
    }

    private static MatchSetup joinerSetup(long seed, boolean hostGoesFirst) {
        return new MatchSetup(2, HOST_SERIALS, "Host Deck", "Host", seed, false, hostGoesFirst);
    }

    /**
     * Builds the game as one client sees it: its own deck as P1, the opponent's as P2.
     * This mirrors what {@code MainWindow.loadMultiplayerDecks} does.
     */
    private static GameState dealFor(MatchSetup setup) {
        GameState state = new GameState();
        List<CardData> own      = setup.localIsHost() ? deck("host") : deck("joiner");
        List<CardData> opponent = setup.localIsHost() ? deck("joiner") : deck("host");
        state.initializeDeck(own, List.of(), setup.localDeckRandom());
        state.initializeP2MainDeck(opponent, setup.remoteDeckRandom());
        return state;
    }

    @Test
    void bothClientsDealTheSameDeckOrderFromOneSeed() {
        GameState host   = dealFor(hostSetup(0xC0FFEEL, true));
        GameState joiner = dealFor(joinerSetup(0xC0FFEEL, true));

        // The host's deck is P1 on the host's client and P2 on the joiner's — same order in both.
        assertEquals(names(host.getP1MainDeck()), names(joiner.getP2MainDeck()),
                "the host's deck must be dealt identically on both clients");
        assertEquals(names(host.getP2MainDeck()), names(joiner.getP1MainDeck()),
                "the joiner's deck must be dealt identically on both clients");
    }

    @Test
    void openingDealChecksumsAgreeAcrossClients() {
        GameState host   = dealFor(hostSetup(42L, false));
        GameState joiner = dealFor(joinerSetup(42L, false));

        assertEquals(MatchChecksum.ofOpeningDeal(host, true, false),
                     MatchChecksum.ofOpeningDeal(joiner, false, false),
                     "mirrored clients must produce the same opening-deal digest");
    }

    @Test
    void checksumCatchesAClientThatDealtADifferentGame() {
        GameState host   = dealFor(hostSetup(42L, false));
        GameState joiner = dealFor(joinerSetup(43L, false)); // wrong seed — a desync

        assertNotEquals(MatchChecksum.ofOpeningDeal(host, true, false),
                        MatchChecksum.ofOpeningDeal(joiner, false, false),
                        "a differing deal must not digest the same");
    }

    @Test
    void checksumCoversTheAgreedFirstPlayer() {
        GameState host = dealFor(hostSetup(42L, false));
        assertNotEquals(MatchChecksum.ofOpeningDeal(host, true, true),
                        MatchChecksum.ofOpeningDeal(host, true, false),
                        "disagreeing about who moves first is itself a desync");
    }

    @Test
    void theTwoDecksDoNotShareAShuffleStream() {
        // Both decks drawing from one stream would correlate them; they get separate streams.
        List<CardData> a = deck("x");
        List<CardData> b = deck("x");
        MatchSetup setup = hostSetup(7L, true);
        java.util.Collections.shuffle(a, setup.hostDeckRandom());
        java.util.Collections.shuffle(b, setup.joinerDeckRandom());
        assertNotEquals(names(a), names(b));
    }

    @Test
    void firstPlayerFollowsTheHostsFlip() {
        assertTrue(hostSetup(1L, true).localGoesFirst());
        assertFalse(joinerSetup(1L, true).localGoesFirst());
        assertFalse(hostSetup(1L, false).localGoesFirst());
        assertTrue(joinerSetup(1L, false).localGoesFirst());
    }

    @Test
    void seededDealIsReproducible() {
        assertEquals(names(dealFor(hostSetup(99L, true)).getP1MainDeck()),
                     names(dealFor(hostSetup(99L, true)).getP1MainDeck()),
                     "the same seed must deal the same game every run");
    }

    // ── Opening hand replication ─────────────────────────────────────────
    //
    // The sending client settles its own hand through keepHand/mulligan; the receiving client
    // applies the permutation to its P2 copy. These assert the two land in the same place.

    /** Deals both clients and draws each side's opening five, as game start does. */
    private static GameState[] dealtPair(long seed) {
        GameState host   = dealFor(hostSetup(seed, true));
        GameState joiner = dealFor(joinerSetup(seed, true));
        host.drawP2OpeningHand();
        joiner.drawP2OpeningHand();
        return new GameState[] { host, joiner };
    }

    @Test
    void keepingAReorderedHandLeavesBothClientsAgreeingOnIt() {
        GameState[] pair = dealtPair(5L);
        GameState host = pair[0], joiner = pair[1];

        // The host arranges their opening five and keeps it.
        List<CardData> drawn = host.drawOpeningHand();
        List<Integer> order = List.of(3, 0, 4, 1, 2);
        List<CardData> arranged = order.stream().map(drawn::get).toList();
        host.keepHand(arranged);

        // The joiner's client holds that same hand as P2 and applies the permutation.
        assertTrue(joiner.reorderP2Hand(order));
        assertEquals(names(host.getP1Hand()), names(joiner.getP2Hand()),
                "hand order must agree, since later actions address cards by index");
    }

    @Test
    void mulliganLeavesBothClientsWithTheSameHandAndDeck() {
        GameState[] pair = dealtPair(11L);
        GameState host = pair[0], joiner = pair[1];

        List<CardData> drawn = host.drawOpeningHand();
        List<Integer> bottomOrder = List.of(2, 4, 0, 3, 1);
        host.mulligan(bottomOrder.stream().map(drawn::get).toList());

        assertTrue(joiner.mulliganP2(bottomOrder));

        assertEquals(names(host.getP1MainDeck()), names(joiner.getP2MainDeck()),
                "the mulliganed cards must go to the bottom in the same order on both clients");
    }

    @Test
    void mulliganWithoutReplicationDesyncsTheDeck() {
        // Guards the reason MULLIGAN is on the wire at all: it reorders the deck.
        GameState[] pair = dealtPair(11L);
        GameState host = pair[0], joiner = pair[1];

        List<CardData> drawn = host.drawOpeningHand();
        host.mulligan(new ArrayList<>(drawn));

        assertNotEquals(names(host.getP1MainDeck()), names(joiner.getP2MainDeck()),
                "an unreplicated mulligan must not silently look like agreement");
    }

    // ── Card play replication ────────────────────────────────────────────
    //
    // executePlay is parameterised by player, so the opponent's play runs the same code against
    // P2's zones. These assert the two seats really do produce the same result, which is the
    // whole reason there is one implementation instead of a P1 copy and a P2 copy.

    private static CardData backup(String name, String element, int cost) {
        return new CardData(null, name, element, cost, 0, "Backup", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    @Test
    void aPlayCostsTheSameInEitherSeat() {
        // One Backup cast for 2, paid by discarding two same-element cards from hand.
        MainWindow p1Seat = new MainWindow();
        MainWindow p2Seat = new MainWindow();
        for (MainWindow mw : List.of(p1Seat, p2Seat)) {
            List<CardData> hand = mw == p1Seat ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
            hand.add(backup("Cast Me", "Fire", 2));
            hand.add(backup("Pay A", "Fire", 3));
            hand.add(backup("Pay B", "Fire", 3));
        }

        p1Seat.executePlay(true,  p1Seat.gameState.getP1Hand().get(0), 0,
                List.of(1, 2), List.of(), Map.of());
        p2Seat.executePlay(false, p2Seat.gameState.getP2Hand().get(0), 0,
                List.of(1, 2), List.of(), Map.of());

        assertEquals(0, p1Seat.gameState.getP1Hand().size(), "hand is emptied by the cast and its payment");
        assertEquals(p1Seat.gameState.getP1Hand().size(), p2Seat.gameState.getP2Hand().size());
        assertEquals(names(p1Seat.gameState.getP1BreakZone()), names(p2Seat.gameState.getP2BreakZone()),
                "the same cards must reach the Break Zone in the same order");
        assertEquals(p1Seat.p1BackupCards[0].name(), p2Seat.p2BackupCards[0].name(),
                "the cast card must land in the same backup slot on both boards");
        assertEquals(0, p1Seat.gameState.getP1CpForElement("Fire"),
                "CP generated for payment is cleared once the cost is paid");
        assertEquals(p1Seat.gameState.getP1CpForElement("Fire"),
                     p2Seat.gameState.getP2CpForElement("Fire"));
    }

    @Test
    void discardIndicesBelowThePlayedCardShiftItCorrectly() {
        // The played card sits above its payment in hand, so removing the payment first moves it.
        MainWindow mw = new MainWindow();
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(backup("Pay A", "Ice", 3));
        hand.add(backup("Pay B", "Ice", 3));
        hand.add(backup("Cast Me", "Ice", 2));

        mw.executePlay(false, hand.get(2), 2, List.of(0, 1), List.of(), Map.of());

        assertTrue(mw.gameState.getP2Hand().isEmpty(),
                "the played card must be removed, not left behind by a stale index");
        assertEquals("Cast Me", mw.p2BackupCards[0].name());
        // Discards are applied high-index-first so the lower indices stay valid, which puts the
        // later card in the Break Zone first. Deterministic, so both clients agree on it.
        assertEquals(List.of("Pay B", "Pay A"), names(mw.gameState.getP2BreakZone()));
    }

    @Test
    void aMalformedHandOrderIsRejectedRatherThanApplied() {
        GameState joiner = dealtPair(3L)[1];
        List<String> before = names(joiner.getP2Hand());

        assertFalse(joiner.reorderP2Hand(List.of(0, 0, 1, 2, 3)), "duplicate index");
        assertFalse(joiner.reorderP2Hand(List.of(0, 1, 2, 3)),    "wrong length");
        assertFalse(joiner.reorderP2Hand(List.of(0, 1, 2, 3, 9)), "out of range");
        assertFalse(joiner.mulliganP2(List.of(0, 1, 2, 3, 9)),    "out of range");

        assertEquals(before, names(joiner.getP2Hand()),
                "a rejected order must leave the hand untouched so the desync can be reported");
    }

    // =========================================================================================
    // Phase 4 — the combat wire format.
    //
    // Applying an ATTACK or a BLOCK needs a MainWindow, so what is reachable here is the format
    // itself: what a declaration puts on the wire, and what comes back off it. That is where this
    // protocol is easiest to get quietly wrong, because a JSON object's keys are strings and the
    // party damage spread is keyed by attacker slot.
    // =========================================================================================

    @Test
    void anAttackNamesItsZoneAndEverySlotInTheParty() {
        JSONObject solo = RemoteOpponent.attackAction(
                ForwardTarget.CardZone.MONSTER, List.of(2), 7000).payload();
        assertEquals("MONSTER", solo.getString("zone"));
        assertEquals(List.of(2), intList(solo.getJSONArray("indices")));
        assertEquals(7000, solo.getInt("power"));

        JSONObject party = RemoteOpponent.attackAction(
                ForwardTarget.CardZone.FORWARD, List.of(0, 3), 12000).payload();
        assertEquals(List.of(0, 3), intList(party.getJSONArray("indices")),
                "every party member travels — the receiver replays the whole declaration");
        assertEquals(12000, party.getInt("power"),
                "the combined power rides along so the receiver can cross-check its own total");
    }

    @Test
    void decliningToBlockSendsNoSlotAtAll() {
        JSONObject declined = RemoteOpponent.blockAction(null, -1).payload();
        assertFalse(declined.getBoolean("blocked"));
        assertFalse(declined.has("zone"), "a declined block names no blocker");
        assertFalse(declined.has("idx"),  "...and no slot, so a stale index cannot be read back");
    }

    @Test
    void aSingleBlockCarriesItsSlotAndNoDamageSpread() {
        JSONObject blocked = RemoteOpponent.blockAction(
                ForwardTarget.CardZone.BACKUP, 1).payload();
        assertTrue(blocked.getBoolean("blocked"));
        assertEquals("BACKUP", blocked.getString("zone"));
        assertEquals(1, blocked.getInt("idx"));
        assertFalse(blocked.has("damage"),
                "one attacker takes the blocker's whole power — there is nothing to divide");
    }

    @Test
    void aPartyDamageSpreadComesBackInTheOrderItWasSent() {
        Map<Integer, Integer> spread = new LinkedHashMap<>();
        spread.put(3, 5000);
        spread.put(0, 3000);

        JSONObject payload = RemoteOpponent.partyDamageAction(spread).payload();
        Map<Integer, Integer> back = RemoteOpponent.damageSpread(intList(payload.getJSONArray("indices")));

        assertEquals("PARTY_DAMAGE", payload.getString("kind"));
        assertEquals(new ArrayList<>(spread.entrySet()), new ArrayList<>(back.entrySet()),
                "both clients deal the shares in this order, so it has to survive the trip");
        assertEquals(Map.of(), RemoteOpponent.damageSpread(List.of()), "and no answer deals nothing");
    }

    // =========================================================================================
    // Two-sided card choices — the Phase 5 seam.
    //
    // Unlike an ATTACK or a BLOCK, which say what already happened, a CHOICE is one half of a
    // decision the other client is parked on mid-effect. Every answer is a list of small
    // integers; the ChoiceKind says what they index. Hand and slot indices do not flip on the way
    // across — the two clients hold each zone in the same order, so index n means the same card on
    // both — while a field code names a side and must be flipped into the receiver's frame.
    // =========================================================================================

    @Test
    void aRevealNamesEveryCardTheSenderChoseToShow() {
        JSONObject payload = RemoteOpponent.choiceAction(
                ChoiceKind.REVEAL_HAND, List.of(0, 2, 5)).payload();
        assertEquals("REVEAL_HAND", payload.getString("kind"));
        assertEquals(List.of(0, 2, 5), intList(payload.getJSONArray("indices")));
    }

    @Test
    void aSelectionCarriesTheOneCardItPicked() {
        JSONObject payload = RemoteOpponent.choiceAction(
                ChoiceKind.SELECT_REVEALED, List.of(2)).payload();
        assertEquals("SELECT_REVEALED", payload.getString("kind"));
        assertEquals(List.of(2), intList(payload.getJSONArray("indices")),
                "the selection indexes the opponent's hand, not the revealed subset — the "
                + "receiver discards from the hand directly");
    }

    // The kinds share one action type, so the kind is what tells a waiting client whether the
    // answer that just landed is the one it is parked on.
    @Test
    void everyKindOfChoiceIsDistinguishableOnTheWire() {
        Set<String> names = new HashSet<>();
        for (ChoiceKind kind : ChoiceKind.values())
            assertTrue(names.add(RemoteOpponent.choiceAction(kind, List.of()).payload().getString("kind")),
                    "two kinds serialized to the same string, so a waiting client cannot tell "
                    + "which question was answered");
    }

    // A CHOICE has to survive the same JSON round trip every other action does.
    @Test
    void aPriorityPassCarriesNothingAndStillArrives() {
        GameAction back = GameAction.deserialize(
                RemoteOpponent.choiceAction(ChoiceKind.PRIORITY_PASS, List.of()).serialize());
        assertEquals("PRIORITY_PASS", back.payload().getString("kind"));
        assertEquals(0, back.payload().getJSONArray("indices").length(),
                "the message is the whole answer — an empty payload must survive the round trip, "
                + "or the combat window it releases never closes");
    }

    @Test
    void aChoiceSurvivesSerialization() {
        GameAction sent = RemoteOpponent.choiceAction(ChoiceKind.REVEAL_HAND, List.of(1, 4));
        GameAction back = GameAction.deserialize(sent.serialize());
        assertEquals(ActionType.CHOICE, back.type());
        assertEquals("REVEAL_HAND", back.payload().getString("kind"));
        assertEquals(List.of(1, 4), intList(back.payload().getJSONArray("indices")));
    }

    private static List<Integer> intList(JSONArray arr) {
        List<Integer> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) out.add(arr.getInt(i));
        return out;
    }

    // =========================================================================================
    // Packing a field target into a choice answer.
    //
    // An answer travels as integers, so a card the player pointed at has to survive as one. The
    // side is the part that does not mean the same thing on both clients: the chooser packs their
    // own field, and the receiver reads it as their opponent's.
    // =========================================================================================

    @Test
    void aFieldTargetSurvivesBeingPackedIntoOneInteger() {
        for (ForwardTarget.CardZone zone : ForwardTarget.CardZone.values()) {
            for (boolean isP1 : new boolean[] { true, false }) {
                ForwardTarget target = new ForwardTarget(isP1, 3, zone);
                assertEquals(target, ForwardTarget.fromChoiceCode(target.choiceCode()),
                        "side, zone and slot all have to come back — a target that decodes to the "
                        + "wrong zone breaks a different card than the player chose");
            }
        }
    }

    @Test
    void everyFieldSlotPacksToADistinctCode() {
        Set<Integer> codes = new HashSet<>();
        for (ForwardTarget.CardZone zone : ForwardTarget.CardZone.values())
            for (boolean isP1 : new boolean[] { true, false })
                for (int idx = 0; idx < 12; idx++)
                    assertTrue(codes.add(new ForwardTarget(isP1, idx, zone).choiceCode()),
                            "two slots sharing a code would silently retarget a choice");
    }

    @Test
    void theSideFlipsOnArrivalAndNothingElseDoes() {
        ForwardTarget chosen = new ForwardTarget(true, 2, ForwardTarget.CardZone.BACKUP);
        ForwardTarget asRead = ForwardTarget.fromChoiceCode(
                ForwardTarget.flipChoiceSide(chosen.choiceCode()));
        assertEquals(new ForwardTarget(false, 2, ForwardTarget.CardZone.BACKUP), asRead,
                "the chooser packed their own Backup 2; on this client that is the opponent's");
    }

    @Test
    void flippingTwiceIsTheOriginalCode() {
        int code = new ForwardTarget(false, 4, ForwardTarget.CardZone.MONSTER).choiceCode();
        assertEquals(code, ForwardTarget.flipChoiceSide(ForwardTarget.flipChoiceSide(code)),
                "the flip is the only reinterpretation applied, so it has to be its own inverse");
    }

    @Test
    void aCodeNamingNoZoneDecodesToNothingRatherThanThrowing() {
        int noSuchZone = 0xF << 8;
        assertNull(ForwardTarget.fromChoiceCode(noSuchZone),
                "this is the first thing done to a number a remote client sent — a malformed one "
                + "is a desync to report, not an exception thrown through a half-resolved effect");
    }

    // =========================================================================================
    // Routing a question to whoever is in the seat.
    //
    // MainWindow.decide is the single place that knows how a seat is answered. These pin the two
    // branches reachable without a connection; the remote branch needs a live socket and a modal
    // wait, which is two-window territory.
    // =========================================================================================

    @Test
    void theLocalSeatIsAskedThroughItsOwnDialog() {
        MainWindow mw = new MainWindow();
        boolean[] asked = { false, false };
        List<Integer> answer = mw.decide(PlayerChoice.by(true, ChoiceKind.OWN_FIELD_CARD)
                .locally(() -> { asked[0] = true; return List.of(7); })
                .byCpu(()   -> { asked[1] = true; return List.of(9); }));
        assertEquals(List.of(7), answer);
        assertTrue(asked[0], "seat P1 is the local player on every client");
        assertFalse(asked[1], "the AI must not answer a question put to the local player");
    }

    @Test
    void theOtherSeatIsAnsweredByTheAiWhenNobodyIsConnected() {
        MainWindow mw = new MainWindow();
        boolean[] asked = { false, false };
        List<Integer> answer = mw.decide(PlayerChoice.by(false, ChoiceKind.OWN_FIELD_CARD)
                .locally(() -> { asked[0] = true; return List.of(7); })
                .byCpu(()   -> { asked[1] = true; return List.of(9); }));
        assertEquals(List.of(9), answer);
        assertFalse(asked[0], "the local player must not answer for their opponent");
        assertTrue(asked[1]);
    }

    @Test
    void anUndescribedBranchDeclinesRatherThanInventingAMove() {
        MainWindow mw = new MainWindow();
        assertEquals(List.of(), mw.decide(PlayerChoice.by(false, ChoiceKind.OWN_FIELD_CARD)),
                "a question that forgot to say how the AI answers it must pick nothing — "
                + "choosing something would be a rule this client applied and the other did not");
    }

    // =========================================================================================
    // Look at the top N cards — the answer covering that whole family.
    //
    // Nine different effects, one answer shape: which of the peeked cards go to hand, to the
    // Break Zone, back on top and to the bottom, each group in arrival order. It has to survive
    // the wire as integers, and — more importantly — a malformed one has to be rejected, because
    // an index appearing twice would put the same card in two zones at once.
    // =========================================================================================

    private static DeckLookDecision decision(List<Integer> hand, List<Integer> brk,
                                             List<Integer> top, List<Integer> bottom) {
        return new DeckLookDecision(hand, brk, top, bottom);
    }

    @Test
    void aDeckLookAnswerSurvivesTheRoundTrip() {
        DeckLookDecision sent = decision(List.of(2), List.of(0), List.of(3), List.of(1, 4));
        assertEquals(sent, DeckLookDecision.fromAnswer(sent.toAnswer(), 5));
    }

    @Test
    void orderWithinADestinationIsPartOfTheAnswer() {
        DeckLookDecision oneWay   = decision(List.of(), List.of(), List.of(0, 1, 2), List.of());
        DeckLookDecision reversed = decision(List.of(), List.of(), List.of(2, 1, 0), List.of());
        assertNotEquals(oneWay.toAnswer(), reversed.toAnswer(),
                "a player who ordered three cards onto the top of their deck decided something, "
                + "and it has to reach the other client");
        assertEquals(reversed, DeckLookDecision.fromAnswer(reversed.toAnswer(), 3));
    }

    @Test
    void keepingEverythingOnTopIsTheAnswerThatChangesNothing() {
        DeckLookDecision noOp = DeckLookDecision.keepOnTop(3);
        assertEquals(List.of(0, 1, 2), noOp.toTop());
        assertEquals(noOp, DeckLookDecision.fromAnswer(noOp.toAnswer(), 3),
                "the do-nothing arrangement is what an unanswered or rejected look falls back to, "
                + "so it has to survive the same round trip as a real one");
    }

    @Test
    void theCardTakenToHandIsRecoverable() {
        assertEquals(2, decision(List.of(2), List.of(), List.of(), List.of(0, 1)).handCard(),
                "riders like \"if the card added to your hand has an EX Burst\" ask for it");
        assertEquals(-1, DeckLookDecision.keepOnTop(3).handCard());
    }

    @Test
    void anAnswerThatNamesACardTwiceIsRejected() {
        assertNull(DeckLookDecision.fromAnswer(List.of(1, 0, 0, 2, 2), 3),
                "index 2 in both hand and bottom would put one card in two zones at once");
    }

    @Test
    void anAnswerThatLosesACardIsRejected() {
        assertNull(DeckLookDecision.fromAnswer(List.of(0, 0, 2, 0, 1), 3),
                "a permutation of 2 cards cannot arrange the 3 that were revealed");
    }

    @Test
    void anAnswerNamingACardThatWasNotRevealedIsRejected() {
        assertNull(DeckLookDecision.fromAnswer(List.of(1, 0, 0, 7, 1), 3));
    }

    @Test
    void countsThatOverrunTheCardsAreRejected() {
        assertNull(DeckLookDecision.fromAnswer(List.of(2, 2, 2, 0, 1, 2), 3),
                "the three counts claim six cards out of three");
    }

    // -----------------------------------------------------------------------------------------
    // The two reveal effects that answer with the same shape but live outside LookConfig.
    //
    // Their AI answers are the only part of LookAtDeckDialogs a headless test can reach, and they
    // are worth reaching: the arrangement now has to be a permutation of the revealed cards, so an
    // AI that drops or duplicates one no longer merely picks oddly — the reveal does nothing.
    // -----------------------------------------------------------------------------------------

    /** The revealed cards, cheapest first, so "takes the most expensive" is not the identity. */
    private static List<CardData> revealed() {
        return List.of(card("Cheap", 1), card("Dear", 6), card("Middling", 3));
    }

    @Test
    void theAiTakesTheDearestRevealedCardsAndBottomsTheRest() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                revealed(), 2, null, null, null, null, -1, null, null);
        assertEquals(List.of(1, 2), d.toHand(), "cost 6 then cost 3");
        assertEquals(List.of(0), d.toBottom());
        assertTrue(d.toBreak().isEmpty() && d.toTop().isEmpty());
    }

    @Test
    void theAiRespectsTheRevealsCostCeiling() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                revealed(), 2, null, null, null, null, 3, null, null);
        assertEquals(List.of(2, 0), d.toHand(), "cost 6 is out of reach, so cost 3 then cost 1");
        assertEquals(List.of(1), d.toBottom());
    }

    // A mandatory "add all" (9-051R Fat Chocobo) is not a cap: every match is taken however many
    // there are, and maxAdd stops applying. Reveal no match and nothing is taken.
    @Test
    void theAiTakesEveryMatchWhenTheAddIsMandatory() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                revealed(), 1, null, null, null, null, -1, null, null, true);
        assertEquals(List.of(1, 2, 0), d.toHand(), "all three, dearest first, despite maxAdd of 1");
        assertTrue(d.toBottom().isEmpty());
    }

    @Test
    void aMandatoryAddTakesNothingWhenNothingMatches() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                revealed(), 3, "Dragoon", null, null, null, -1, null, null, true);
        assertTrue(d.toHand().isEmpty(), "no Dragoon among them");
        assertEquals(List.of(0, 1, 2), d.toBottom());
    }

    // The forced take still has to be an arrangement of exactly the revealed cards.
    @Test
    void aMandatoryAddAnswerIsAlwaysALegalArrangement() {
        for (DeckLookDecision d : List.of(
                LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                        revealed(), 1, null, null, null, null, -1, null, null, true),
                LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                        revealed(), 9, "Dragoon", null, null, null, -1, null, null, true)))
            assertEquals(d, DeckLookDecision.fromAnswer(d.toAnswer(), 3),
                    "a mandatory take must still round-trip through the wire answer");
    }
    @Test
    void anAiRevealAnswerIsAlwaysALegalArrangement() {
        // maxAdd larger than the reveal, and a filter nothing matches: the two ways an arrangement
        // loses or repeats a card.
        for (DeckLookDecision d : List.of(
                LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                        revealed(), 9, null, null, null, null, -1, null, null),
                LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                        revealed(), 1, "Dragoon", null, null, null, -1, null, null),
                LookAtDeckDialogs.cpuRevealAddUpToExcludingNameRestBz(revealed(), 9, "Dear"),
                LookAtDeckDialogs.cpuRevealAddUpToExcludingNameRestBz(revealed(), 1, "Cheap")))
            assertEquals(d, DeckLookDecision.fromAnswer(d.toAnswer(), 3),
                    "an AI answer the receiver would reject leaves the reveal doing nothing");
    }

    // -----------------------------------------------------------------------------------------
    // Playing a revealed card onto the field.
    //
    // The fifth destination, and the one that is not a zone append: it takes a slot and can fire
    // an entry trigger. None of that travels — the placement rule is the same on both clients and
    // an entry trigger is simply the next question — so what the player decided is still an index.
    // -----------------------------------------------------------------------------------------

    /** Every eligible card, so maxPlay is what limits the AI rather than the filter. */
    private static final Predicate<CardData> ANY = c -> true;

    @Test
    void aCardPlayedOntoTheFieldSurvivesTheRoundTrip() {
        DeckLookDecision sent = new DeckLookDecision(List.of(0), List.of(), List.of(3),
                List.of(1), List.of(2));
        assertEquals(sent, DeckLookDecision.fromAnswer(sent.toAnswer(), 4));
    }

    @Test
    void theFieldGroupIsDistinctFromEveryOtherDestination() {
        DeckLookDecision played = new DeckLookDecision(List.of(), List.of(), List.of(),
                List.of(1), List.of(0));
        DeckLookDecision bottomed = new DeckLookDecision(List.of(), List.of(), List.of(),
                List.of(0, 1), List.of());
        assertNotEquals(played.toAnswer(), bottomed.toAnswer(),
                "a card put into play and a card sent to the bottom cannot read the same");
        assertEquals(List.of(0), DeckLookDecision.fromAnswer(played.toAnswer(), 2).toField());
    }

    @Test
    void theAiPlaysTheDearestCardsItIsAllowedAndBottomsTheRest() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed(), 1, ANY, RevealRest.BOTTOM);
        assertEquals(List.of(1), d.toField(), "cost 6");
        assertEquals(List.of(0, 2), d.toBottom());
        assertTrue(d.toHand().isEmpty());
    }

    @Test
    void theRevealThatSendsTheRestToHandDoesNotBottomThem() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed(), 1, ANY, RevealRest.HAND);
        assertEquals(List.of(1), d.toField());
        assertEquals(List.of(0, 2), d.toHand(), "26-053L Bartz keeps what it does not play");
        assertTrue(d.toBottom().isEmpty());
    }

    @Test
    void theAiPrefersPlayingARevealedCardToHoldingIt() {
        // Both branches accept a Forward, and every card here is one.
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddToHandOrPlayOntoField(
                revealed(), RevealBranch.of(1, "Forward"), RevealBranch.of(1, "Forward"),
                RevealRest.BOTTOM);
        assertEquals(List.of(1), d.toField(), "the dearest playable card, not the dearest card in hand");
        assertTrue(d.toHand().isEmpty(), "the two branches are alternatives — only one fires");
        assertEquals(List.of(0, 2), d.toBottom());
    }

    @Test
    void theAiFallsBackToHandWhenNothingIsPlayable() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddToHandOrPlayOntoField(
                revealed(), RevealBranch.of(1, "Forward"), RevealBranch.of(1, "Backup"),
                RevealRest.BOTTOM);
        assertTrue(d.toField().isEmpty(), "none of the revealed cards is a Backup");
        assertEquals(List.of(1), d.toHand());
    }

    /** A revealed card of a named card type, for the quota rules that sort the reveal by type. */
    private static CardData typedCard(String name, String type, int cost) {
        return new CardData(null, name, "Fire", cost, 5000, type, false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /** Mid Previa 26-115H's quota list: one card of each type, and no second of any. */
    private static final List<String> ONE_EACH = List.of("Forward", "Backup", "Monster");

    @Test
    void aTypeQuotaIsSpentByTypeAndNotByCount() {
        // Three Forwards revealed and one Forward slot: the budget has room for all three, so a
        // running total of picks would have taken them. Only the quota stops it.
        List<CardData> cards = List.of(typedCard("F1", "Forward", 1),
                typedCard("F2", "Forward", 2), typedCard("F3", "Forward", 3));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(
                cards, ONE_EACH.size(), 8, ANY, RevealRest.BREAK_ZONE, LookAtDeckDialogs.typeQuotaRule(ONE_EACH));

        assertEquals(List.of(2), d.toField(), "the dearest Forward, and only one of them");
        assertEquals(List.of(0, 1), d.toBreak(), "the spares are broken, not bottomed");
        assertTrue(d.toBottom().isEmpty());
    }

    @Test
    void fillingOneTypeQuotaLeavesTheOthersOpen() {
        List<CardData> cards = List.of(typedCard("F", "Forward", 3),
                typedCard("B", "Backup", 2), typedCard("M", "Monster", 2));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(
                cards, ONE_EACH.size(), 8, ANY, RevealRest.BREAK_ZONE, LookAtDeckDialogs.typeQuotaRule(ONE_EACH));

        assertEquals(Set.of(0, 1, 2), Set.copyOf(d.toField()), "one of each, all three played");
        assertTrue(d.toBreak().isEmpty());
    }

    @Test
    void theBudgetStillBindsWhenEveryQuotaHasRoom() {
        // One of each type is allowed, but 5 + 4 + 3 does not fit in 8 — so the Monster is refused
        // by the budget rather than by its quota, which still has room.
        List<CardData> cards = List.of(typedCard("F", "Forward", 5),
                typedCard("B", "Backup", 3), typedCard("M", "Monster", 4));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(
                cards, ONE_EACH.size(), 8, ANY, RevealRest.BREAK_ZONE, LookAtDeckDialogs.typeQuotaRule(ONE_EACH));

        assertEquals(List.of(0, 1), d.toField(),
                "the cost-5 Forward, then the cost-3 Backup that still fits");
        assertEquals(List.of(2), d.toBreak(), "the cost-4 Monster is priced out, not quota'd out");
    }

    @Test
    void aCardOfNoNamedTypeIsNeverOffered() {
        List<CardData> cards = List.of(typedCard("S", "Summon", 1), typedCard("F", "Forward", 1));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(
                cards, ONE_EACH.size(), 8, ANY, RevealRest.BREAK_ZONE, LookAtDeckDialogs.typeQuotaRule(ONE_EACH));

        assertEquals(List.of(1), d.toField(), "a Summon fills none of the three quotas");
        assertEquals(List.of(0), d.toBreak());
    }

    @Test
    void theDialogAndTheAiAgreeOnWhatAQuotaStillAdmits() {
        // The rule the dialog enables its buttons by, asserted directly: it cannot be exercised
        // through the modal window, and the two seats must not disagree about what is on offer.
        CardData forward = typedCard("F", "Forward", 1);
        CardData backup  = typedCard("B", "Backup", 1);
        assertTrue(LookAtDeckDialogs.typeQuotaHasRoom(forward, List.of(), ONE_EACH));
        assertFalse(LookAtDeckDialogs.typeQuotaHasRoom(forward, List.of(forward), ONE_EACH),
                "the Forward slot is spent");
        assertTrue(LookAtDeckDialogs.typeQuotaHasRoom(backup, List.of(forward), ONE_EACH),
                "and spending it leaves the Backup slot open");
        assertTrue(LookAtDeckDialogs.typeQuotaHasRoom(forward, List.of(forward), null),
                "an effect printing no quotas admits everything");
    }

    @Test
    void theAiTakesTheTopmostCopyOfANamedCardRatherThanTheDearest() {
        List<CardData> cards = List.of(card("Moogle", 1), card("Bahamut", 9), card("Moogle", 4));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayNamedOntoField(
                cards, c -> c.name().equals("Moogle"));
        assertEquals(List.of(0), d.toField(),
                "copies of one card name differ only by printing, so there is nothing to weigh");
        assertEquals(List.of(1, 2), d.toBottom());
    }

    @Test
    void anAiFieldPlayAnswerIsAlwaysALegalArrangement() {
        for (DeckLookDecision d : List.of(
                LookAtDeckDialogs.cpuRevealPlayOntoField(revealed(), 9, ANY, RevealRest.BOTTOM),
                LookAtDeckDialogs.cpuRevealPlayOntoField(revealed(), 1, c -> false, RevealRest.HAND),
                LookAtDeckDialogs.cpuRevealAddToHandOrPlayOntoField(
                        revealed(), RevealBranch.of(1, "Backup"), RevealBranch.of(1, "Backup"),
                        RevealRest.BOTTOM),
                LookAtDeckDialogs.cpuRevealPlayNamedOntoField(revealed(), c -> false)))
            assertEquals(d, DeckLookDecision.fromAnswer(d.toAnswer(), 3),
                    "an AI answer the receiver would reject leaves the reveal doing nothing");
    }

    // -----------------------------------------------------------------------------------------
    // Which revealed cards a player may take.
    //
    // One predicate now answers that for the dialog and for the AI. It used to be two, and only
    // the dialog carried an unconditional "must be a Character" gate — so a reveal that said
    // "Summon" in as many words let the AI take one and offered a human nothing.
    // -----------------------------------------------------------------------------------------

    /** A card of an arbitrary type and Category, for the filters that distinguish them. */
    private static CardData typed(String name, int cost, String type, String category) {
        return new CardData(null, name, "Fire", cost, 5000, type, false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, category, "", "");
    }

    @Test
    void aRevealThatNamesSummonsLetsAPlayerTakeOne() {
        List<CardData> cards = List.of(typed("Shiva", 2, "Summon", ""), card("Guard", 1));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                cards, 1, null, null, null, "Summon", -1, null, null);
        assertEquals(List.of(0), d.toHand(),
                "the text says Summon, so a Character gate has no business overriding it");
    }

    @Test
    void aCostOnlyRevealRestrictsNothingButCost() {
        List<CardData> cards = List.of(typed("Shiva", 2, "Summon", ""), card("Dear", 9));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                cards, 1, null, null, null, null, 2, null, null);
        assertEquals(List.of(0), d.toHand(),
                "\"add up to 1 card of cost 2 or less\" says card, not Character");
    }

    @Test
    void aRevealSelectingByCategoryAloneStillMeansCharacters() {
        List<CardData> cards = List.of(typed("Summoned", 2, "Summon", "VII"),
                                       typed("Embodied", 3, "Forward", "VII"));
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBottom(
                cards, 1, null, "VII", null, null, -1, null, null);
        assertEquals(List.of(1), d.toHand(),
                "the noun the text used is dropped by the parser, and for a bare Job/Category "
                + "reveal it was reliably a Character one");
    }

    @Test
    void theAiWillNotTakeTheCardTheRevealExcludes() {
        DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToExcludingNameRestBz(
                revealed(), 2, "Dear");
        assertEquals(List.of(2, 0), d.toHand(), "the dearest card is the excluded one");
        assertEquals(List.of(1), d.toBreak(), "and it is what the Break Zone gets");
        assertTrue(d.toBottom().isEmpty(), "this reveal has no bottom-of-deck destination");
    }

    @Test
    void aDeckLookAnswerCrossesTheWireIntact() {
        DeckLookDecision sent = decision(List.of(1), List.of(), List.of(0), List.of(2));
        GameAction action = RemoteOpponent.choiceAction(ChoiceKind.DECK_LOOK, sent.toAnswer());
        GameAction back   = GameAction.deserialize(action.serialize());
        assertEquals("DECK_LOOK", back.payload().getString("kind"));
        assertEquals(sent, DeckLookDecision.fromAnswer(intList(back.payload().getJSONArray("indices")), 3));
    }

    // =========================================================================================
    // Naming an Element, a Job or a Category.
    //
    // Not a choice among cards, so nothing on the board indexes it — the vocabulary it came from
    // does. Asserted on Elements, whose list is a constant; Jobs and Categories run the identical
    // code over lists the card database supplies, which a unit test has no business loading.
    // =========================================================================================

    private static final NamedThing.Vocabulary ELEMENT = NamedThing.Vocabulary.ELEMENT;

    /** Discards the log these calls offer for database trouble; the Element list needs no database. */
    private static final java.util.function.Consumer<String> QUIET = msg -> {};

    @Test
    void aNamedElementSurvivesTheRoundTrip() {
        List<Integer> answer = NamedThing.toAnswer(NamedThing.of(ELEMENT, "Water"), QUIET);
        assertEquals(List.of(new NamedThing(ELEMENT, "Water")),
                NamedThing.fromAnswer(answer, QUIET));
    }

    @Test
    void twoNamedThingsTravelInOneAnswer() {
        List<NamedThing> both = List.of(new NamedThing(ELEMENT, "Fire"),
                                        new NamedThing(ELEMENT, "Dark"));
        assertEquals(both, NamedThing.fromAnswer(NamedThing.toAnswer(both, QUIET), QUIET),
                "\"name 1 Element and 1 Job\" is one question with two answers");
    }

    @Test
    void theVocabularyOrdinalIsPartOfTheAnswer() {
        assertEquals(List.of(ELEMENT.ordinal(), 0),
                NamedThing.toAnswer(NamedThing.of(ELEMENT, "Fire"), QUIET),
                "the receiver has to know which list to read the index out of");
    }

    @Test
    void namingNothingIsAnEmptyAnswerRatherThanAMissingOne() {
        assertEquals(List.of(), NamedThing.toAnswer(NamedThing.of(ELEMENT, null), QUIET));
        assertEquals(List.of(), NamedThing.fromAnswer(List.of(), QUIET));
    }

    @Test
    void aNameThisClientDoesNotKnowIsNotSent() {
        assertEquals(List.of(), NamedThing.toAnswer(NamedThing.of(ELEMENT, "Plasma"), QUIET),
                "half an answer is worse than none — the receiver would apply the part that survived");
    }

    @Test
    void namesAreMatchedWithoutRegardToCase() {
        assertEquals(NamedThing.toAnswer(NamedThing.of(ELEMENT, "Fire"), QUIET),
                     NamedThing.toAnswer(NamedThing.of(ELEMENT, "fire"), QUIET),
                     "the dialogs and the database do not always agree on case");
    }

    @Test
    void anAnswerNamingAnUnknownVocabularyIsRejected() {
        assertNull(NamedThing.fromAnswer(List.of(99, 0), QUIET));
    }

    @Test
    void anAnswerIndexingPastTheVocabularyIsRejected() {
        assertNull(NamedThing.fromAnswer(List.of(ELEMENT.ordinal(), 99), QUIET),
                "two clients disagreeing about the card database is a desync, not a name to act on");
    }

    @Test
    void anAnswerMissingHalfOfAPairIsRejected() {
        assertNull(NamedThing.fromAnswer(List.of(ELEMENT.ordinal()), QUIET));
    }

    // =========================================================================================
    // Rolls the game makes rather than a player.
    //
    // "Your opponent discards 1 card at random" used to call Math.random() on both clients, which
    // discarded different cards. One client rolls now and the other applies — so the receiver has
    // to be able to tell a real run of picks from a run that could not have happened, and the pool
    // being one smaller each time is what makes that non-obvious.
    // =========================================================================================

    @Test
    void aPickIsAgainstThePoolAsItStoodForThatPick() {
        assertTrue(RandomPicks.fitPool(List.of(2, 1, 0), 3),
                "three picks out of three: the last one addresses a pool of one");
        assertTrue(RandomPicks.fitPool(List.of(0, 0, 0), 3));
    }

    @Test
    void aPickPastTheShrunkenPoolIsRejected() {
        assertFalse(RandomPicks.fitPool(List.of(0, 2), 3),
                "the second pick sees two cards, so 2 is off the end of it");
        assertTrue(RandomPicks.fitPool(List.of(0, 1), 3),
                "and 1 is the last position it can legally name");
    }

    @Test
    void morePicksThanCardsIsRejected() {
        assertFalse(RandomPicks.fitPool(List.of(0, 0, 0), 2));
        assertFalse(RandomPicks.fitPool(List.of(-1), 3));
        assertFalse(RandomPicks.fitPool(List.of(3), 3));
    }

    @Test
    void rollingNeverProducesARunItsOwnCheckWouldReject() {
        for (int pool = 1; pool <= 6; pool++)
            for (int count = 1; count <= pool + 2; count++)
                for (int attempt = 0; attempt < 40; attempt++) {
                    List<Integer> picks = RandomPicks.roll(count, pool);
                    assertEquals(Math.min(count, pool), picks.size(),
                            "asking for more cards than the pool holds takes the whole pool");
                    assertTrue(RandomPicks.fitPool(picks, pool),
                            "the receiver rejecting a legitimate roll means nothing happens at all");
                }
    }

    @Test
    void anEmptyPoolIsPickedFromNotAtAll() {
        assertEquals(List.of(), RandomPicks.roll(3, 0));
        assertTrue(RandomPicks.fitPool(List.of(), 0));
    }

    // =========================================================================================
    // Phase 4 — the combat checksum.
    //
    // A battle's whole output is damage, breaks and dull state. The board digest used to carry
    // only which cards were standing, so two clients that disagreed about a point of damage
    // still agreed on the hash — and stayed agreed until something else broke the card, by which
    // point the cause was many turns behind. These are the assertions that the digest now covers
    // what combat actually moves.
    // =========================================================================================

    /** The same battle-1 board seen from each seat: the card is P1's here and P2's there. */
    private static MainWindow[] mirroredSeats() {
        MainWindow host   = new MainWindow();
        MainWindow joiner = new MainWindow();
        host.placeCardInForwardZone(card("Attacker", 3));
        joiner.placeP2CardInForwardZone(card("Attacker", 3));
        return new MainWindow[] { host, joiner };
    }

    private static Map<String, String> hostDigest(MainWindow mw)   { return MatchChecksum.ofCombat(mw, true,  1); }
    private static Map<String, String> joinerDigest(MainWindow mw) { return MatchChecksum.ofCombat(mw, false, 1); }

    @Test
    void bothSeatsDigestTheSameBattleIdentically() {
        MainWindow[] seats = mirroredSeats();
        assertEquals(hostDigest(seats[0]), joinerDigest(seats[1]),
                "each client seats itself as P1, so the digest has to be taken in host/joiner "
                + "order or two agreeing boards would never match");
    }

    @Test
    void aPointOfDamageOnlyOneSeatAppliedChangesTheDigest() {
        MainWindow[] seats = mirroredSeats();
        Map<String, String> before = hostDigest(seats[0]);

        seats[0].p1ForwardDamage.set(0, 3000);

        assertNotEquals(before, hostDigest(seats[0]),
                "damage has to reach the digest — a battle that landed here and not there is "
                + "exactly the divergence this exists to catch");
        assertNotEquals(hostDigest(seats[0]), joinerDigest(seats[1]),
                "and the two seats must now disagree");
    }

    @Test
    void aMissedDullChangesTheDigest() {
        MainWindow[] seats = mirroredSeats();
        Map<String, String> before = hostDigest(seats[0]);

        seats[0].p1ForwardStates.set(0, CardState.DULL);

        assertNotEquals(before, hostDigest(seats[0]),
                "attacking dulls, so a dull that only one client applied is a free extra attack");
    }

    @Test
    void consecutiveBattlesOnOneBoardDigestDifferently() {
        MainWindow[] seats = mirroredSeats();
        assertNotEquals(MatchChecksum.ofCombat(seats[0], true, 1),
                        MatchChecksum.ofCombat(seats[0], true, 2),
                "the battle number is in the digest, so a checksum cannot be matched against the "
                + "wrong battle and pass");
    }

    // =========================================================================================
    // LB plays across the wire.
    //
    // A card played out of the LB deck never replicated at all: there was no action type for it,
    // and the confirm path ran the play locally and sent nothing. One client watched a Forward
    // appear on a board the other had never put it on.
    //
    // Two things make it its own action rather than a PLAY_CARD. Nothing leaves a hand — the card
    // played and the cards paying for it are turned face up where they sit — and the payment is a
    // second set of indices into the same deck. Both index the sender's own LB deck, which the two
    // clients load in the same order at setup and never shuffle, so neither flips on arrival.
    // =========================================================================================

    private static CardData lbForward(String name, String element, int cost) {
        return new CardData(null, name, element, cost, 7000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /** Seats one LB deck of three Fire Forwards, plus two hand cards to pay with. */
    private static void seatLbDeck(MainWindow mw, boolean isP1) {
        List<CardData> lb = isP1 ? mw.gameState.getP1LbDeck() : mw.gameState.getP2LbDeck();
        lb.add(lbForward("Cast Me", "Fire", 2));
        lb.add(lbForward("Pay With Me", "Fire", 3));
        lb.add(lbForward("Untouched", "Fire", 4));
        List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
        hand.add(backup("Discard A", "Fire", 3));
        hand.add(backup("Discard B", "Fire", 3));
    }

    @Test
    void anLbPlayCostsTheSameInEitherSeat() {
        MainWindow p1Seat = new MainWindow();
        MainWindow p2Seat = new MainWindow();
        seatLbDeck(p1Seat, true);
        seatLbDeck(p2Seat, false);

        p1Seat.executeLbPlay(true,  p1Seat.gameState.getP1LbDeck().get(0), 0, Set.of(1),
                List.of(0, 1), List.of(), Map.of());
        p2Seat.executeLbPlay(false, p2Seat.gameState.getP2LbDeck().get(0), 0, Set.of(1),
                List.of(0, 1), List.of(), Map.of());

        assertEquals("Cast Me", p1Seat.p1ForwardCards.get(0).name());
        assertEquals(p1Seat.p1ForwardCards.get(0).name(), p2Seat.p2ForwardCards.get(0).name(),
                "the played card must land in the same zone on both boards");
        assertEquals(p1Seat.spentLbIndices, p2Seat.p2SpentLbIndices,
                "and the same LB cards must be face up afterwards");
        assertEquals(names(p1Seat.gameState.getP1BreakZone()), names(p2Seat.gameState.getP2BreakZone()),
                "the payment reaches the Break Zone in the same order");
        assertEquals(0, p1Seat.gameState.getP1CpForElement("Fire"),
                "CP generated for payment is cleared once the cost is paid");
        assertEquals(p1Seat.gameState.getP1CpForElement("Fire"),
                     p2Seat.gameState.getP2CpForElement("Fire"));
    }

    @Test
    void anLbPlayTurnsThePlayedCardAndItsPaymentFaceUpAndNothingElse() {
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);

        mw.executeLbPlay(false, mw.gameState.getP2LbDeck().get(0), 0, Set.of(1),
                List.of(), List.of(), Map.of());

        assertEquals(Set.of(0, 1), mw.p2SpentLbIndices,
                "the card played and the card paying for it, and not the third");
        assertEquals(3, mw.gameState.getP2LbDeck().size(),
                "a played LB card stays in the deck list and is marked face up, which is what the "
                + "LIMIT counter and the viewer read");
    }

    @Test
    void anLbPlayLeavesTheCallersPaymentListUnreordered() {
        // The wire action is built from the same list after the play runs, so a sort in place here
        // would send the other client a different payment order than the one just spent.
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);
        List<Integer> discards = new ArrayList<>(List.of(0, 1));

        mw.executeLbPlay(false, mw.gameState.getP2LbDeck().get(0), 0, Set.of(),
                discards, List.of(), Map.of());

        assertEquals(List.of(0, 1), discards);
    }

    @Test
    void theLbPlayActionCarriesItsDeckIndexAndPayment() {
        JSONObject payload = RemoteOpponent.lbPlayAction(
                lbForward("Cast Me", "Fire", 2), 4, Set.of(2, 0),
                List.of(1), List.of(3), Map.of(2, "Ice")).payload();

        assertEquals(4, payload.getInt("lbIdx"));
        assertEquals("Cast Me", payload.getString("card"));
        assertEquals(List.of(0, 2), intList(payload.getJSONArray("payment")),
                "the payment set is ordered before it is sent — a set's own iteration order is not "
                + "something two clients agree on, and an unstable payload is a checksum that "
                + "fails for no reason");
        assertEquals(List.of(1), intList(payload.getJSONArray("discards")));
        assertEquals(List.of(3), intList(payload.getJSONArray("backups")));
        assertEquals("Ice", payload.getJSONObject("backupBreaks").getString("2"));
    }

    @Test
    void anLbPlayWithNoPaymentStillCarriesAnEmptyPaymentList() {
        // A free LB cast sends no payment, and the receiver has to read that as "paid nothing"
        // rather than as a key it can skip.
        JSONObject payload = RemoteOpponent.lbPlayAction(
                lbForward("Free", "Fire", 0), 0, Set.of(), List.of(), List.of(), Map.of()).payload();

        assertEquals(List.of(), intList(payload.getJSONArray("payment")));
        assertEquals(ActionType.LB_PLAY, RemoteOpponent.lbPlayAction(
                lbForward("Free", "Fire", 0), 0, Set.of(), List.of(), List.of(), Map.of()).type());
    }

    @Test
    void theChecksumNoticesAnLbPaymentOnlyOneSeatSpent() {
        // The LB deck's contents never change when a card is played out of it, so without the
        // face-up set in the digest two clients would agree on identical LB decks while
        // disagreeing about what is left to play from them.
        MainWindow[] seats = mirroredSeats();
        Map<String, String> before = hostDigest(seats[0]);

        seats[0].spentLbIndices.add(2);

        assertNotEquals(before, hostDigest(seats[0]));
        assertNotEquals(hostDigest(seats[0]), joinerDigest(seats[1]),
                "and the two seats must now disagree");
    }

    // -----------------------------------------------------------------------------------------
    // An LB cast is a cast, and now leaves the record of one.
    //
    // executeLbPlay used to skip the bookkeeping executePlay does: no noteCardCast, so an LB card
    // never counted toward "if you have cast N or more cards this turn"; no lastCastPayment*, so
    // the "what was this paid with" family answered off whatever the previous cast had written;
    // and lastCardWasCast was left wherever it lay, rather than being true for the one moment the
    // card reaches the field.
    //
    // Two things stay deliberately unlike executePlay, both because the LB deck is not a hand:
    // armSummonRecastIfWatched is not called (19-127L Relm watches a Summon "cast from your
    // hand"), and the cards turned face up to pay are not part of the payment record — they are a
    // resource spent, not CP the cast was paid with.
    // -----------------------------------------------------------------------------------------

    @Test
    void anLbCastCountsTowardTheCardsCastThisTurn() {
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);
        assertEquals(0, mw.turn(false).cardsCastThisTurn);

        mw.executeLbPlay(false, mw.gameState.getP2LbDeck().get(0), 0, Set.of(1),
                List.of(), List.of(), Map.of());

        assertEquals(1, mw.turn(false).cardsCastThisTurn,
                "an LB card is cast, so it counts like any other cast");
        assertTrue(mw.turn(false).castNamesThisTurn.contains("cast me"),
                "and by name, for the abilities that ask which card was cast");
    }

    @Test
    void anLbCastRecordsWhatPaidForIt() {
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);
        CardData cast = mw.gameState.getP2LbDeck().get(0);

        mw.executeLbPlay(false, cast, 0, Set.of(1), List.of(0, 1), List.of(), Map.of());

        assertSame(cast, mw.lastCastPaymentCard);
        assertEquals(Set.of("Fire"), mw.lastCastPaymentElements);
        assertEquals(1, mw.lastCastPaymentDistinctElements);
        assertEquals(2, mw.lastCastPaymentDiscardCount);
        assertFalse(mw.lastCastWasPaidByBackupsOnly, "it was paid by discarding, not by Backups");
        assertTrue(mw.lastCastPaymentBackups.isEmpty());
    }

    @Test
    void anLbCastRecordsTheElementsThatPaidForItNotItsOwn() {
        for (boolean isP1 : new boolean[] { true, false }) {
            MainWindow mw = new MainWindow();
            seatLbDeck(mw, isP1);
            List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
            hand.add(backup("Water Discard", "Water", 3));
            CardData cast = (isP1 ? mw.gameState.getP1LbDeck() : mw.gameState.getP2LbDeck()).get(0);

            mw.executeLbPlay(isP1, cast, 0, Set.of(1), List.of(0, 2), List.of(), Map.of());

            assertEquals(Set.of("Fire", "Water"), mw.lastCastPaymentElements);
            assertEquals(2, mw.lastCastPaymentDistinctElements);
        }
    }

    @Test
    void anLbCastOverwritesTheRecordLeftByAnEarlierCast() {
        // The bug this closes: with no record of its own, an LB cast left the previous cast's
        // standing, and a "what was this paid with" gate answered for the wrong payment.
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(backup("Ice Cast", "Ice", 1));
        hand.add(backup("Ice Pay", "Ice", 3));

        mw.executePlay(false, hand.get(2), 2, List.of(3), List.of(), Map.of());
        assertEquals("Ice Cast", mw.lastCastPaymentCard.name());

        mw.executeLbPlay(false, mw.gameState.getP2LbDeck().get(0), 0, Set.of(1),
                List.of(0, 1), List.of(), Map.of());

        assertEquals("Cast Me", mw.lastCastPaymentCard.name(),
                "the LB cast is the last cast, and the record has to say so");
        assertEquals(Set.of("Fire"), mw.lastCastPaymentElements,
                "and carry its own Elements, not the Ice ones before it");
    }

    @Test
    void theLbCardsTurnedFaceUpAreNotPartOfThePaymentRecord() {
        // They are a resource this cast spends, not CP it was paid with — a free LB cast paid for
        // entirely by turning cards face up was paid with nothing, and says so.
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);

        mw.executeLbPlay(false, mw.gameState.getP2LbDeck().get(0), 0, Set.of(1, 2),
                List.of(), List.of(), Map.of());

        assertEquals(Set.of(), mw.lastCastPaymentElements);
        assertEquals(0, mw.lastCastPaymentDistinctElements);
        assertEquals(0, mw.lastCastPaymentDiscardCount);
    }

    @Test
    void theCastFlagIsLoweredAgainOnceTheCardHasLanded() {
        // True for the one moment the card reaches the field, so "enters the field due to your
        // cast" fires, and false afterwards so the next arrival by some other route is not read
        // as a cast.
        MainWindow mw = new MainWindow();
        seatLbDeck(mw, false);

        mw.executeLbPlay(false, mw.gameState.getP2LbDeck().get(0), 0, Set.of(1),
                List.of(), List.of(), Map.of());

        assertFalse(mw.lastCardWasCast);
    }

    @Test
    void bothSeatsRecordTheSameCastBookkeeping() {
        MainWindow p1Seat = new MainWindow();
        MainWindow p2Seat = new MainWindow();
        seatLbDeck(p1Seat, true);
        seatLbDeck(p2Seat, false);

        p1Seat.executeLbPlay(true,  p1Seat.gameState.getP1LbDeck().get(0), 0, Set.of(1),
                List.of(0, 1), List.of(), Map.of());
        p2Seat.executeLbPlay(false, p2Seat.gameState.getP2LbDeck().get(0), 0, Set.of(1),
                List.of(0, 1), List.of(), Map.of());

        assertEquals(p1Seat.turn(true).cardsCastThisTurn, p2Seat.turn(false).cardsCastThisTurn);
        assertEquals(p1Seat.lastCastPaymentElements, p2Seat.lastCastPaymentElements);
        assertEquals(p1Seat.lastCastPaymentDistinctElements, p2Seat.lastCastPaymentDistinctElements);
        assertEquals(p1Seat.lastCastPaymentDiscardCount, p2Seat.lastCastPaymentDiscardCount);
    }

    @Test
    void theFaceUpSetDigestsByContentRatherThanByInsertionOrder() {
        // Two clients reach the same face-up set by different routes — one paid with 1 then 2, the
        // other replayed them sorted — and a HashSet's iteration order is not theirs to share.
        MainWindow[] seats = mirroredSeats();
        seats[0].spentLbIndices.addAll(List.of(2, 0, 1));
        seats[1].p2SpentLbIndices.addAll(List.of(0, 1, 2));

        assertEquals(hostDigest(seats[0]), joinerDigest(seats[1]));
    }

    // =========================================================================================
    // Warp plays across the wire.
    //
    // A card played from hand into the Warp zone never replicated at all: there was no action
    // type for it and the confirm path sent nothing. The card stayed in the opponent's hand on
    // the other client, its counters never started, and the Forward that arrived from the Warp
    // zone turns later arrived on one board only.
    //
    // Its own action rather than a PLAY_CARD because nothing reaches the field. The arrival needs
    // no action of its own: both clients tick the counters at the start of Main Phase 1, which
    // ADVANCE_PHASE already replicates.
    // =========================================================================================

    private static CardData warpForward(String name, String element, List<String> warpCost, int warpValue) {
        return new CardData(null, name, element, 5, 8000, "Forward", false, 0, false, false,
                Set.of(), warpValue, warpCost, null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    /** Seats a Warp card plus two hand cards to pay with and one Backup to dull. */
    private static CardData seatWarpHand(MainWindow mw, boolean isP1) {
        List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
        hand.add(backup("Discard A", "Fire", 3));
        hand.add(backup("Discard B", "Fire", 3));
        CardData warped = warpForward("Warp Me", "Fire", List.of("Fire", ""), 2);
        hand.add(warped);
        CardData[]  backups = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
        CardState[] states  = isP1 ? mw.p1BackupStates : mw.p2BackupStates;
        backups[0] = backup("Dull Me", "Fire", 2);
        states[0]  = CardState.ACTIVE;
        return warped;
    }

    @Test
    void aWarpPlayCostsTheSameInEitherSeat() {
        MainWindow p1Seat = new MainWindow();
        MainWindow p2Seat = new MainWindow();
        CardData p1Warped = seatWarpHand(p1Seat, true);
        CardData p2Warped = seatWarpHand(p2Seat, false);

        p1Seat.executeWarpPlay(true,  p1Warped, 2, List.of(0), List.of(0), Map.of(), Map.of());
        p2Seat.executeWarpPlay(false, p2Warped, 2, List.of(0), List.of(0), Map.of(), Map.of());

        assertEquals(1, p1Seat.gameState.getP1WarpZone().size());
        assertEquals(p1Seat.gameState.getP1WarpZone().size(), p2Seat.gameState.getP2WarpZone().size(),
                "the card reaches the Warp zone on both boards");
        assertEquals(2, p2Seat.gameState.getP2WarpZone().get(0).counters,
                "and starts on its printed count, so both clients tick it down together");
        assertEquals(names(p1Seat.gameState.getP1Hand()), names(p2Seat.gameState.getP2Hand()),
                "the same card leaves the hand and the same card pays for it");
        assertEquals(names(p1Seat.gameState.getP1BreakZone()), names(p2Seat.gameState.getP2BreakZone()));
        assertEquals(CardState.DULL, p2Seat.p2BackupStates[0], "their Backup dulled, on their board");
        assertEquals(0, p1Seat.gameState.getP1CpForElement("Fire"),
                "CP generated for the Warp cost is cleared once the cost is paid");
        assertEquals(p1Seat.gameState.getP1CpForElement("Fire"),
                     p2Seat.gameState.getP2CpForElement("Fire"));
    }

    @Test
    void aWarpPlayClearsOffElementCpOnBothSides() {
        // The P2 mirror this replaced cleared only the Elements the Warp cost named, so a payment
        // that banked anything else left it in the bank for the rest of the turn.
        MainWindow mw = new MainWindow();
        List<CardData> hand = mw.gameState.getP2Hand();
        hand.add(backup("Off Element", "Water", 3));
        CardData warped = warpForward("Warp Me", "Fire", List.of("Fire"), 1);
        hand.add(warped);

        mw.executeWarpPlay(false, warped, 1, List.of(0), List.of(), Map.of(), Map.of());

        assertEquals(0, mw.gameState.getP2CpForElement("Fire"));
        assertEquals(0, mw.gameState.getP2CpForElement("Water"),
                "the Element the cost did not name is cleared too");
    }

    @Test
    void aWarpPlayLeavesTheCallersPaymentListUnreordered() {
        // The wire action is built from the same list after the play runs, so a sort in place here
        // would send the other client a different payment order than the one just spent.
        MainWindow mw = new MainWindow();
        CardData warped = seatWarpHand(mw, false);
        List<Integer> discards = new ArrayList<>(List.of(0, 1));

        mw.executeWarpPlay(false, warped, 2, discards, List.of(), Map.of(), Map.of());

        assertEquals(List.of(0, 1), discards);
    }

    @Test
    void theWarpPlayActionCarriesItsHandIndexAndPayment() {
        JSONObject payload = RemoteOpponent.warpPlayAction(
                warpForward("Warp Me", "Fire", List.of("Fire"), 2), 4,
                List.of(1), List.of(3), Map.of(3, "Fire"), Map.of(2, "Ice")).payload();

        assertEquals(4, payload.getInt("handIdx"));
        assertEquals("Warp Me", payload.getString("card"));
        assertEquals(List.of(1), intList(payload.getJSONArray("discards")));
        assertEquals(List.of(3), intList(payload.getJSONArray("backups")));
        assertEquals("Fire", payload.getJSONObject("backupElements").getString("3"));
        assertEquals("Ice", payload.getJSONObject("backupBreaks").getString("2"));
        assertEquals(ActionType.WARP_PLAY, RemoteOpponent.warpPlayAction(
                warpForward("Warp Me", "Fire", List.of("Fire"), 2), 0,
                List.of(), List.of(), Map.of(), Map.of()).type());
    }

    // =========================================================================================
    // Action ability activations across the wire.
    //
    // An ability used off a field card never replicated at all — there was no action type for it.
    // One client watched a Backup dull and an effect resolve that the other had no record of, and
    // from there the two boards disagreed about the whole Stack.
    //
    // What crosses is the card it came off, which of that card's printed abilities it was, and
    // what was paid. What the ability costs is not sent: both clients read it off the same card
    // and apply the same board-derived discounts.
    // =========================================================================================

    private static final String DULL_FOR_POWER =
            "《Dull》: All the Forwards you control gain +1000 power until the end of the turn.";

    private static CardData abilityBackup(String name, String element, String text) {
        return new CardData(null, name, element, 2, 0, "Backup", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                CardData.parseActionAbilities(text), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    /**
     * An activation of {@code source}'s ability {@code abilityIdx}, off the field slot {@code at}
     * as the sender sees it, carrying the text of its first printed ability as the check.
     */
    private static GameAction activation(CardData source, ForwardTarget at, int abilityIdx,
                                         AbilityPayment payment) {
        return RemoteOpponent.activateAbilityAction(source, AbilitySource.onField(at), abilityIdx,
                source.actionAbilities().get(0), payment);
    }

    @Test
    void theActivationActionNamesTheCardTheAbilityAndWhatItCost() {
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        JSONObject payload = activation(source,
                new ForwardTarget(true, 2, ForwardTarget.CardZone.BACKUP), 0,
                new AbilityPayment(List.of(1), List.of(3), List.of(
                        new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER)),
                        4, 5, Map.of(2, "Ice"), List.of(List.of(0, 6), List.of(2)), true)).payload();

        assertEquals("BACKUP", payload.getString("zone"));
        assertEquals(2, payload.getInt("idx"));
        assertFalse(payload.getBoolean("opponentsCard"), "the sender's own Backup");
        assertEquals(source.actionAbilities().get(0).effectText(), payload.getString("abilityText"));
        assertEquals(List.of(0, 6), intList(payload.getJSONArray("discardCosts").getJSONArray(0)));
        assertEquals(List.of(2), intList(payload.getJSONArray("discardCosts").getJSONArray(1)));
        assertTrue(payload.getBoolean("counterWaiver"));
        assertEquals("Sage", payload.getString("card"));
        assertEquals(0, payload.getInt("ability"));
        assertEquals(List.of(1), intList(payload.getJSONArray("discards")));
        assertEquals(List.of(3), intList(payload.getJSONArray("backups")));
        assertEquals(4, payload.getInt("x"));
        assertEquals(5, payload.getInt("sCost"));
        assertEquals("MONSTER", payload.getJSONArray("bzTargets").getJSONObject(0).getString("zone"));
        assertEquals("Ice", payload.getJSONObject("backupBreaks").getString("2"));
    }

    @Test
    void anOpponentsActivationIsPaidFromTheirOwnBoard() {
        MainWindow mw = new MainWindow();
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        assertFalse(source.actionAbilities().isEmpty(), "the text has to parse for this to mean anything");
        mw.p2BackupCards[0]  = source;
        mw.p2BackupStates[0] = CardState.ACTIVE;
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));

        remote.onActionReceived(activation(source,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), 0,
                new AbilityPayment(List.of(), List.of(), List.of(), 0, -1, Map.of())));

        assertEquals(1, mw.gameState.stackSize(), "their ability reached the Stack here too");
        assertFalse(mw.gameState.peekStack().isP1(), "on their side of it");
        assertEquals("Sage", mw.gameState.peekStack().source().name());
    }

    @Test
    void anActivationNamingACardThatIsNotThereIsRefused() {
        MainWindow mw = new MainWindow();
        mw.desyncReported = true;   // the refusal's dialog would hold a headless run open
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));

        // Slot 0 is empty on this client, so the activation addresses nothing.
        remote.onActionReceived(activation(source,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), 0,
                new AbilityPayment(List.of(), List.of(), List.of(), 0, -1, Map.of())));

        assertEquals(0, mw.gameState.stackSize(),
                "nothing was pushed — acting on an activation this client cannot place would "
                + "resolve an effect off a card that is not there");
    }

    @Test
    void anAbilityIndexPastWhatTheCardPrintsIsRefused() {
        MainWindow mw = new MainWindow();
        mw.desyncReported = true;
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        mw.p2BackupCards[0]  = source;
        mw.p2BackupStates[0] = CardState.ACTIVE;
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));

        remote.onActionReceived(activation(source,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), 7,
                new AbilityPayment(List.of(), List.of(), List.of(), 0, -1, Map.of())));

        assertEquals(0, mw.gameState.stackSize(),
                "the two clients disagree about the card's text, which is worse than a bad index");
    }

    /**
     * Seats {@code source} in their Backup slot 0, active, and seats them as the remote player —
     * which is what routes their questions to the answers delivered here rather than to the CPU.
     */
    private static RemoteOpponent seatTheirAbilityBackup(MainWindow mw, CardData source) {
        mw.p2BackupCards[0]  = source;
        mw.p2BackupStates[0] = CardState.ACTIVE;
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));
        mw.opponent = remote;
        return remote;
    }

    private static GameAction activateTheirBackup(CardData source, AbilityPayment payment) {
        return activation(source,
                new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), 0, payment);
    }

    @Test
    void theirDullCostDullsTheSourceHereToo() {
        // The replay used to be handed a no-op for the source's own 《Dull》, so the most common
        // cost in the game was paid on the activator's board and never on this one.
        MainWindow mw = new MainWindow();
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);

        remote.onActionReceived(activateTheirBackup(source, AbilityPayment.none()));

        assertEquals(1, mw.gameState.stackSize());
        assertEquals(CardState.DULL, mw.p2BackupStates[0], "their Backup paid its 《Dull》 here too");
    }

    @Test
    void theirDiscardCostSpendsTheCardTheyPickedRatherThanTheOneTheCpuWould() {
        // Picked before their payment committed, so it rides in the activation. Left to this client
        // it was the CPU's rule — the first card that pays — and a different card left their hand.
        MainWindow mw = new MainWindow();
        CardData source = abilityBackup("Sage", "Fire",
                "Discard 1 card: All the Forwards you control gain +1000 power until the end of the turn.");
        assertEquals(1, source.actionAbilities().get(0).discardCosts().size(),
                "the text has to parse as a discard cost for this to mean anything");
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);
        CardData first  = backup("First", "Fire", 3);
        CardData second = backup("Second", "Fire", 3);
        mw.gameState.getP2Hand().addAll(List.of(first, second));

        remote.onActionReceived(activateTheirBackup(source, new AbilityPayment(List.of(), List.of(),
                List.of(), 0, -1, Map.of(), List.of(List.of(1)), false)));

        assertEquals(1, mw.gameState.stackSize());
        assertEquals(1, mw.gameState.getP2Hand().size());
        assertSame(first, mw.gameState.getP2Hand().get(0), "the card they kept is still in hand");
    }

    @Test
    void aDiscardCostArrivingWithoutItsPicksIsRefused() {
        MainWindow mw = new MainWindow();
        mw.desyncReported = true;
        CardData source = abilityBackup("Sage", "Fire",
                "Discard 1 card: All the Forwards you control gain +1000 power until the end of the turn.");
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);
        mw.gameState.getP2Hand().add(backup("First", "Fire", 3));

        remote.onActionReceived(activateTheirBackup(source, AbilityPayment.none()));

        assertEquals(0, mw.gameState.stackSize(),
                "guessing which card they spent is how the two hands came apart");
        assertEquals(1, mw.gameState.getP2Hand().size(), "and nothing was spent on the guess");
        assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
    }

    @Test
    void theForwardTheyDullForACostIsTheOneTheyChose() {
        // Chosen after their payment committed, so it crosses as a CHOICE to this client, which is
        // replaying the same payment. Delivered first, the way a fast sender's answer lands.
        MainWindow mw = new MainWindow();
        CardData source = abilityBackup("Sage", "Fire",
                "Dull 1 active Forward: All the Forwards you control gain +1000 power until the end of the turn.");
        assertEquals(1, source.actionAbilities().get(0).dullForwardCosts().size(),
                "the text has to parse as a dull cost for this to mean anything");
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);
        for (String name : List.of("Left", "Right")) {
            CardData fwd = warpForward(name, "Fire", List.of(), 0);
            mw.gameState.getIdentity().put(fwd, false);
            mw.placeP2CardInForwardZone(fwd);
        }

        // Packed from their seat: their own Forward in slot 1. The CPU would have taken slot 0.
        remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OWN_FIELD_CARD,
                List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD).choiceCode())));
        remote.onActionReceived(activateTheirBackup(source, AbilityPayment.none()));

        assertEquals(1, mw.gameState.stackSize());
        assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
        assertEquals(CardState.DULL,   mw.p2ForwardStates.get(1));
    }

    @Test
    void theirUseOfAnAbilityOnThisPlayersCardIsPaidByThemAndDullsThisCard() {
        // "Each player can use this ability." The source is on this side of the board, which the
        // activation has to say — it used to look only on the sender's own field, find nothing,
        // and report a desync instead of sending.
        MainWindow mw = new MainWindow();
        CardData source = abilityBackup("Sage", "Fire",
                DULL_FOR_POWER + " Each player can use this ability.");
        assertTrue(source.actionAbilities().get(0).usableByEitherPlayer());
        mw.p1BackupCards[0]  = source;
        mw.p1BackupStates[0] = CardState.ACTIVE;
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));

        remote.onActionReceived(activation(source,
                new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP), 0, AbilityPayment.none()));

        assertEquals(1, mw.gameState.stackSize());
        assertFalse(mw.gameState.peekStack().isP1(), "their ability, though the card is mine");
        assertEquals(CardState.DULL, mw.p1BackupStates[0]);
    }

    @Test
    void aCounterWaiverThisBoardDoesNotOfferIsRefused() {
        MainWindow mw = new MainWindow();
        mw.desyncReported = true;
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);

        remote.onActionReceived(activateTheirBackup(source, AbilityPayment.none().waivedByCounters()));

        assertEquals(0, mw.gameState.stackSize(),
                "replaying it as an ordinary payment would charge a cost they never paid");
        assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
    }

    /** Their activation of {@code ability} off {@code source}, found at {@code at} in their own zones. */
    private static GameAction theirActivation(CardData source, AbilitySource at, int abilityIdx,
                                              ActionAbility ability) {
        return RemoteOpponent.activateAbilityAction(source, at, abilityIdx, ability, AbilityPayment.none());
    }

    private static RemoteOpponent remoteSeatedIn(MainWindow mw) {
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));
        mw.opponent = remote;
        return remote;
    }

    @Test
    void theirAbilityOffAPrimedStackIsTheTopCardsAndDullsTheSlot() {
        MainWindow mw = new MainWindow();
        CardData base = warpForward("Clive", "Fire", List.of(), 0);
        CardData top  = abilityBackup("Ifrit", "Fire", DULL_FOR_POWER);
        mw.gameState.getIdentity().put(base, false);
        mw.placeP2CardInForwardZone(base);
        mw.stackPrimed(false, 0, top);
        RemoteOpponent remote = remoteSeatedIn(mw);

        remote.onActionReceived(theirActivation(top,
                new AbilitySource(AbilitySource.Zone.FORWARD, 0, true), 0,
                top.actionAbilities().get(0)));

        assertEquals(1, mw.gameState.stackSize());
        assertSame(top, mw.gameState.peekStack().source(), "the top card's ability, not the Forward's");
        assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "and the slot paid its 《Dull》");
    }

    @Test
    void theirBreakZoneAbilityIsFoundInTheirBreakZone() {
        MainWindow mw = new MainWindow();
        CardData sage = abilityBackup("Sage", "Fire",
                "《Fire》: All the Forwards you control gain +1000 power until the end of the turn. "
                + "You can only use this ability if Sage is in the Break Zone.");
        mw.gameState.getP2BreakZone().add(backup("Filler", "Fire", 2));
        mw.gameState.getP2BreakZone().add(sage);
        RemoteOpponent remote = remoteSeatedIn(mw);

        remote.onActionReceived(theirActivation(sage,
                new AbilitySource(AbilitySource.Zone.BREAK_ZONE, 1, true), 0,
                sage.actionAbilities().get(0)));

        assertEquals(1, mw.gameState.stackSize());
        assertSame(sage, mw.gameState.peekStack().source());
    }

    @Test
    void theirHandAbilityIsFoundInTheirHand() {
        MainWindow mw = new MainWindow();
        CardData sage = abilityBackup("Sage", "Fire",
                "《Fire》: All the Forwards you control gain +1000 power until the end of the turn. "
                + "You can only use this ability if Sage is in your hand.");
        assertTrue(sage.actionAbilities().get(0).whileCardInHand());
        mw.gameState.getP2Hand().add(backup("Filler", "Fire", 2));
        mw.gameState.getP2Hand().add(sage);
        RemoteOpponent remote = remoteSeatedIn(mw);

        remote.onActionReceived(theirActivation(sage,
                new AbilitySource(AbilitySource.Zone.HAND, 1, true), 0,
                sage.actionAbilities().get(0)));

        assertEquals(1, mw.gameState.stackSize());
        assertSame(sage, mw.gameState.peekStack().source());
    }

    private static final String GRANTED_BOOST =
            "《Dull》: All the Forwards you control gain +2000 power until the end of the turn.";

    @Test
    void anAbilityGrantedForTheTurnIsFoundAfterThePrintedOnes() {
        MainWindow mw = new MainWindow();
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        ActionAbility granted = CardData.parseActionAbilities(GRANTED_BOOST).get(0);
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);
        mw.p2TempGrantedAbilities.put(source, List.of(granted));

        remote.onActionReceived(theirActivation(source,
                AbilitySource.onField(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)), 1, granted));

        assertEquals(1, mw.gameState.stackSize());
        assertEquals(granted.effectText(), mw.gameState.peekStack().ability().effectText(),
                "the granted ability resolves, not the printed one");
        assertEquals(CardState.DULL, mw.p2BackupStates[0]);
    }

    @Test
    void anAbilityWhoseTextDisagreesWithItsPositionIsRefused() {
        // The two clients built the card's list differently — a grant one of them never made.
        // Resolving whatever sits at the index would be a different ability from the one used.
        MainWindow mw = new MainWindow();
        mw.desyncReported = true;
        CardData source = abilityBackup("Sage", "Fire", DULL_FOR_POWER);
        ActionAbility granted = CardData.parseActionAbilities(GRANTED_BOOST).get(0);
        RemoteOpponent remote = seatTheirAbilityBackup(mw, source);

        remote.onActionReceived(theirActivation(source,
                AbilitySource.onField(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)), 0, granted));

        assertEquals(0, mw.gameState.stackSize());
        assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
    }

    @Test
    void twoAnswersOfOneKindAreTakenInTheOrderTheyArrived() {
        // One payment can ask a kind twice — two costs that each dull something. An answer that
        // replaced the one before it would leave the first question answered with the second's.
        MainWindow mw = new MainWindow();
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));
        remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OPTION, List.of(1)));
        remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OPTION, List.of(2)));

        assertEquals(List.of(1), remote.awaitAnswer(PlayerChoice.by(false, ChoiceKind.OPTION)));
        assertEquals(List.of(2), remote.awaitAnswer(PlayerChoice.by(false, ChoiceKind.OPTION)));
    }

    @Test
    void anOpponentsWarpPlayIsReplayedIntoTheirWarpZone() {
        MainWindow mw = new MainWindow();
        CardData warped = seatWarpHand(mw, false);
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));

        remote.onActionReceived(RemoteOpponent.warpPlayAction(warped, 2,
                List.of(0), List.of(0), Map.of(), Map.of()));

        assertEquals(1, mw.gameState.getP2WarpZone().size(), "it reached their Warp zone here too");
        assertEquals("Warp Me", mw.gameState.getP2WarpZone().get(0).card.name());
        assertEquals(2, mw.gameState.getP2WarpZone().get(0).counters);
        assertEquals(CardState.DULL, mw.p2BackupStates[0], "and their Backup paid for it");
        assertTrue(mw.gameState.getP1WarpZone().isEmpty(), "none of it touched this player");
    }

    @Test
    void aCpPaymentEncodesItsBackupsAndDiscardsApart() {
        AutoAbilityTriggers.CpPlan plan = AutoAbilityTriggers.CpPlan.of(List.of(0, 2), List.of(1));

        assertEquals(List.of(2, 0, 2, 1), plan.toAnswer(), "the count first, so the two halves split again");
        AutoAbilityTriggers.CpPlan back = AutoAbilityTriggers.CpPlan.fromAnswer(plan.toAnswer());
        assertEquals(List.of(0, 2), back.dulls());
        assertEquals(List.of(1), back.discards());
        assertEquals(4, back.produced(), "1 CP a Backup, 2 a discard");
    }

    @Test
    void aCrystalPaymentAndADeclineAreTheirOwnShapes() {
        assertEquals(List.of(-1), AutoAbilityTriggers.CpPlan.CRYSTALS.toAnswer());
        assertTrue(AutoAbilityTriggers.CpPlan.fromAnswer(List.of(-1)).crystals());
        assertNull(AutoAbilityTriggers.CpPlan.fromAnswer(List.of()), "empty is a payment declined");
        assertNull(AutoAbilityTriggers.CpPlan.fromAnswer(List.of(3, 0)),
                "a count longer than the answer is malformed, not a payment");
    }

    @Test
    void aCastPaymentSurvivesBeingFlattened() {
        CastPayment paid = new CastPayment(List.of(3, 1), List.of(0),
                Map.of(2, "Ice", 0, "Fire"), Map.of(4, "Wind"));

        CastPayment back = CastPayment.fromAnswer(paid.toAnswer());

        assertEquals(List.of(3, 1), back.discards(), "discard order is the payer's, and is kept");
        assertEquals(List.of(0), back.backups());
        assertEquals(Map.of(2, "Ice", 0, "Fire"), back.backupElements());
        assertEquals(Map.of(4, "Wind"), back.backupBreaks());
    }

    @Test
    void aFreeCastIsNotADeclinedOne() {
        assertEquals(List.of(0, 0, 0, 0), CastPayment.NOTHING.toAnswer());
        assertEquals(CastPayment.NOTHING, CastPayment.fromAnswer(List.of(0, 0, 0, 0)));
        assertNull(CastPayment.fromAnswer(List.of()), "empty is backing out of the cast");
        assertNull(CastPayment.fromAnswer(List.of(0, 0, 0, 1, 2, 99)),
                "an Element outside the list is malformed");
    }

    // =========================================================================================
    // The End Phase on the other client. Both clients clear the turn only once its end-of-turn
    // abilities have resolved, and this one finds out on a timer: the opponent's next message can
    // arrive first, and has to find that work done.
    // =========================================================================================

    /** P2's turn just ended here, a Forward of theirs damaged, with their end-of-turn draw resolved and nothing since. */
    private static RemoteOpponent endPhaseStillWaiting(MainWindow mw) {
        mw.gameState.startFirstTurn(GameState.Player.P2);
        while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_2) mw.gameState.advancePhase();
        for (int i = 0; i < 6; i++) {
            mw.gameState.getP1MainDeck().add(backup("P1 " + i, "Fire", 2));
            mw.gameState.getP2MainDeck().add(backup("P2 " + i, "Fire", 2));
        }
        CardData drawer = TestCards.makeTextCard("Drawer", "Ice", "Forward", 3, 7000, null,
                "At the end of each of your turns, draw 1 card.");
        mw.gameState.getIdentity().put(drawer, false);
        mw.placeP2CardInForwardZone(drawer);
        mw.p2ForwardDamage.set(0, 3000);
        RemoteOpponent remote = new RemoteOpponent(mw, null, hostSetup(1L, true));
        remote.onActionReceived(RemoteOpponent.phaseAdvanceAction(
                GameState.GamePhase.END, mw.gameState.getTurnNumber(), false));
        assertEquals(1, mw.gameState.stackSize());
        assertEquals(3000, (int) mw.p2ForwardDamage.get(0), "still there while the ability waits");
        mw.resolveTopOfStack();
        return remote;
    }

    @Test
    void theOpponentsNextPhaseFindsTheirEndPhaseFinished() throws Exception {
        MainWindow mw = new MainWindow();
        SwingUtilities.invokeAndWait(() -> {
            RemoteOpponent remote = endPhaseStillWaiting(mw);
            int turn = mw.gameState.getTurnNumber();
            remote.onActionReceived(RemoteOpponent.phaseAdvanceAction(GameState.GamePhase.ACTIVE, turn + 1, false));

            assertEquals(GameState.Player.P1, mw.gameState.getCurrentPlayer());
            assertEquals(0, (int) mw.p2ForwardDamage.get(0));
            mw.p2ForwardDamage.set(0, 1000);
            mw.p2Turn.cardsCastThisTurn = 2;
        });
        Thread.sleep(300);   // past the timer that was waiting for the board to settle
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(1000, (int) mw.p2ForwardDamage.get(0), "the turn is not cleared a second time");
            assertEquals(2, mw.p2Turn.cardsCastThisTurn);
        });
    }

    @Test
    void theOpponentsHandLimitDiscardComesAfterWhatTheirTurnsEndStillOwes() throws Exception {
        MainWindow mw = new MainWindow();
        SwingUtilities.invokeAndWait(() -> {
            CardData returned = backup("Returned", "Fire", 2);
            for (int i = 0; i < 4; i++) mw.gameState.getP2Hand().add(backup("Hand " + i, "Fire", 2));
            // Queued for the end of the turn, behind the draw: the hand is six cards on their client.
            mw.endOfTurnEffects.add(ctx -> mw.gameState.getP2Hand().add(returned));
            RemoteOpponent remote = endPhaseStillWaiting(mw);
            assertEquals(5, mw.gameState.getP2Hand().size());

            remote.onActionReceived(RemoteOpponent.discardAction(List.of(5)));

            assertEquals(5, mw.gameState.getP2Hand().size());
            assertEquals(List.of(returned), mw.gameState.getP2BreakZone(), "the sixth card, which they named");
        });
    }
}
