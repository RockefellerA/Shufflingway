package shufflingway.tutorial;

import java.util.List;
import java.util.Map;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.CardData;
import shufflingway.GameState;
import shufflingway.graphics.FieldSlotLabel;
import shufflingway.graphics.PlayerHandFanPanel;

/**
 * The game window, as far as the tutorial needs it: what on it can be pointed at, what has happened in
 * the game being played there, and a way to deal it another. {@code TutorialGameImpl} is the window's
 * side of it, and stands beside the window's own class to reach what is asked for here.
 *
 * <p>The player is P1 and goes first; the CPU is P2.
 */
public interface TutorialGame {

	/** One player's cards, their deck from the top down and their field by the turn each card was played in. */
	record Seat(List<CardData> hand, List<CardData> deck, List<CardData> breakZone, Map<Integer, List<CardData>> field) {}

	/** A card the CPU plays from hand, paid for by discarding {@code discards}; all by name. */
	record Play(String card, List<String> discards) {}

	/** A blocker that says not to block. */
	String NO_BLOCK = "";

	/**
	 * A game to deal: the first player's Main Phase 1 of {@code turn}, and what the CPU will do from there.
	 *
	 * @param plays  what the CPU plays, one after another in its next Main Phase
	 * @param blocks what it blocks each of the player's attacks with, in order; {@link #NO_BLOCK} for none
	 */
	record Deal(int turn, Seat you, Seat cpu, List<Play> plays, List<String> blocks) {}

	// -------------------------------------------------------------------------
	// Dealing
	// -------------------------------------------------------------------------

	/** Leaves the game in progress, then runs {@code next}, which may be only after an open choice has unwound. */
	void leave(Runnable next);

	/** Empties the board. */
	void reset();

	/** Replaces the game on the board with {@code deal}. */
	void deal(Deal deal);

	/** A new copy of the card. */
	CardData print(DeckCardDetail card);

	/** The tutorial is over, and the window is the player's again. */
	void tutorialClosed();

	/** How long the CPU is shown holding priority before it passes. */
	int  cpuPassMs();
	void setCpuPassMs(int ms);

	// -------------------------------------------------------------------------
	// What is on screen
	// -------------------------------------------------------------------------

	JFrame     frame();
	JButton    nextButton();
	JButton    attackButton();
	JComponent phaseTracker();
	JComponent yourBreakZone();
	JComponent cpuDeck();
	/** The CPU's Damage Zone slot for its {@code n}th point, from 1. */
	JComponent cpuDamage(int n);
	PlayerHandFanPanel yourHand();

	/** The slot {@code card} lies in, or {@code null} when it is not on that field. */
	FieldSlotLabel slotOf(CardData card, boolean isP1);

	/** How far above its place {@code slot} is drawn, as a card in combat is. */
	int liftOf(FieldSlotLabel slot);

	// -------------------------------------------------------------------------
	// What has happened
	// -------------------------------------------------------------------------

	GameState state();

	/** Nothing is moving, resolving or waiting to be answered. */
	boolean isSettled();

	/** Every card on that player's field. */
	List<CardData> fieldCards(boolean isP1);

	/** The player's Backup slots in order, {@code null} where one is empty. */
	List<CardData> yourBackups();

	boolean isDull(CardData card, boolean isP1);

	/** The player has picked this Forward of theirs to attack with, but not declared it. */
	boolean isChosenToAttack(CardData forward);

	/** The game is at the step where the player declares their attacks. */
	boolean isDeclaringAttacks();

	/** An attack of the player's has been declared and is not over. */
	boolean isAttackUnderWay();
}
