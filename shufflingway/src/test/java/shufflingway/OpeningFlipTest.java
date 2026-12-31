package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;
import static shufflingway.TestCards.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import shufflingway.net.ActionType;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.MatchSetup;

/** How a game opens: the coin flip, then the opening hands, then turn 1 for whoever won the flip. */
class OpeningFlipTest {

	/** Longer than a flip takes from the toss to the end of its fade. */
	private static final long OUTLAST_FLIP_MS = 6500;

	private static <T> T onEdt(Callable<T> task) throws Exception {
		FutureTask<T> f = new FutureTask<>(task);
		SwingUtilities.invokeLater(f);
		return f.get();
	}

	private static List<CardData> deck(String owner) {
		List<CardData> cards = new ArrayList<>();
		for (int i = 0; i < 12; i++) cards.add(makeForward(owner + " " + i, "Fire", 1, 1000));
		return cards;
	}

	private final GameConnection wire = mock(GameConnection.class);

	/** A game with both decks loaded and the coin just tossed. */
	private void toss(MainWindow mw) {
		mw.resetForNewGame();
		mw.gameState.initializeDeck(deck("Mine"), List.of());
		mw.gameState.initializeP2MainDeck(deck("Theirs"), new Random(1));
		if (mw.matchSetup != null) {
			when(wire.isConnected()).thenReturn(true);
			mw.opponent = new RemoteOpponent(mw, wire, mw.matchSetup);
		}
		mw.flipForFirstTurn();
	}

	/** The Opening Hand window, or {@code null} while it is not up. */
	private static Window openingHand(MainWindow mw) { return openingHand(mw, "Keep Hand"); }

	/** The Opening Hand window with a button reading {@code keep}: "Take Hand" once the mulligan is spent. */
	private static Window openingHand(MainWindow mw, String keep) {
		for (Window w : mw.frame.getOwnedWindows())
			if (w instanceof JWindow && w.isShowing() && button(w, keep) != null) return w;
		return null;
	}

	private static JButton button(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof JButton b && text.equals(b.getText())) return b;
			if (c instanceof Container k && button(k, text) != null) return button(k, text);
		}
		return null;
	}

	/** Whether {@code in} has a label reading {@code text}. */
	private static boolean says(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof JLabel l && text.equals(l.getText())) return true;
			if (c instanceof Container k && says(k, text)) return true;
		}
		return false;
	}

	private static void awaitOpeningHand(MainWindow mw) throws Exception {
		long until = System.currentTimeMillis() + OUTLAST_FLIP_MS + 4000;
		while (onEdt(() -> openingHand(mw)) == null) {
			assertTrue(System.currentTimeMillis() < until, "the opening hand was never shown");
			Thread.sleep(50);
		}
	}

	@Test
	void aFlipInTheAirIsDroppedWithItsGame() throws Exception {
		MainWindow mw = onEdt(MainWindow::new);
		onEdt(() -> {
			toss(mw);
			assertEquals(12, mw.gameState.getP1MainDeck().size(), "P1 draws once the coin has landed");
			mw.resetForNewGame();
			mw.gameState.initializeDeck(deck("Next game"), List.of());
			return null;
		});
		Thread.sleep(OUTLAST_FLIP_MS);
		assertEquals(12, onEdt(() -> mw.gameState.getP1MainDeck().size()), "the old game's hand came off the new deck");
		assertNull(onEdt(() -> openingHand(mw)));
	}

	@Tag("display")
	@Test
	void theHandsFollowTheFlipAndItsWinnerTakesTurnOne() throws Exception {
		Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display");
		boolean always = AppSettings.isDebugAlwaysWinCoinFlip(), unlimited = AppSettings.isDebugUnlimitedMulligan();
		MainWindow mine = onEdt(MainWindow::new);
		try {
			AppSettings.setDebugAlwaysWinCoinFlip(true);   // neither is saved
			AppSettings.setDebugUnlimitedMulligan(false);
			onEdt(() -> { toss(mine); return null; });
			assertNull(onEdt(() -> openingHand(mine)), "not while the coin is in the air");
			awaitOpeningHand(mine);
			assertNull(onEdt(() -> mine.gameState.getCurrentPhase()), "turn 1 waits for the hand");
			onEdt(() -> {
				assertTrue(says(openingHand(mine), "You go first!"));
				button(openingHand(mine), "Mulligan").doClick(0);
				Window redrawn = openingHand(mine, "Take Hand");
				assertTrue(says(redrawn, "You go first!"), "the new hand says so too");
				button(redrawn, "Take Hand").doClick(0);
				assertEquals(GameState.Player.P1, mine.gameState.getCurrentPlayer());
				assertEquals(1, mine.gameState.getTurnNumber());
				assertNotNull(mine.gameState.getCurrentPhase());
				return null;
			});
		} finally {
			AppSettings.setDebugAlwaysWinCoinFlip(always);
			AppSettings.setDebugUnlimitedMulligan(unlimited);
			onEdt(() -> { mine.resetForNewGame(); return null; });
		}
	}

	/** The two clients flip at their own pace, so the opponent's hand can be settled before the coin lands here. */
	@Tag("display")
	@Test
	void anOpponentMayMulliganAndKeepWhileTheCoinIsInTheAirHere() throws Exception {
		Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display");
		List<String> desyncs = new ArrayList<>();
		MainWindow mw = onEdt(() -> new MainWindow() {
			@Override void reportDesync(String detail) { desyncs.add(detail); }
		});
		try {
			onEdt(() -> {
				mw.matchSetup = new MatchSetup(1, List.of("x"), "Deck", "Opponent", 7L, true, false);   // the opponent goes first
				toss(mw);
				RemoteOpponent them = (RemoteOpponent) mw.opponent;
				List<CardData> first = List.copyOf(mw.gameState.getP2Hand());
				them.onActionReceived(GameAction.of(ActionType.MULLIGAN,
						new JSONObject().put("bottomOrder", new JSONArray(List.of(4, 3, 2, 1, 0)))));
				List<CardData> second = List.copyOf(mw.gameState.getP2Hand());
				assertNotEquals(first, second);
				them.onActionReceived(GameAction.of(ActionType.KEEP_HAND,
						new JSONObject().put("order", new JSONArray(List.of(1, 0, 2, 3, 4)))));
				assertSame(second.get(1), mw.gameState.getP2Hand().get(0));
				assertNull(mw.gameState.getCurrentPhase(), "turn 1 waits for this player too");
				return null;
			});
			awaitOpeningHand(mw);
			onEdt(() -> {
				assertNull(mw.gameState.getCurrentPhase());
				assertTrue(says(openingHand(mw), "Opponent goes first!"));
				button(openingHand(mw), "Keep Hand").doClick(0);
				assertEquals(GameState.Player.P2, mw.gameState.getCurrentPlayer(), "as the lobby agreed");
				assertEquals(GameState.GamePhase.ACTIVE, mw.gameState.getCurrentPhase());
				return null;
			});
			assertEquals(List.of(), desyncs);
			verify(wire).send(argThat(sent -> sent.type() == ActionType.KEEP_HAND));
		} finally {
			onEdt(() -> { mw.matchSetup = null; mw.resetForNewGame(); return null; });
		}
	}
}
