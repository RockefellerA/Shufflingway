package shufflingway.tutorial;

import java.awt.Shape;
import java.util.List;
import java.util.Map;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JWindow;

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

	/**
	 * One player's cards, their deck from the top down and their field by the turn each card was played in.
	 * {@code dull} names the cards on it that are dull, and {@code hurt} the damage its Forwards have taken
	 * this turn, by name; only the CPU's can be. Only the player can have {@code crystals} and a
	 * {@code limitDeck}, all of it face down.
	 */
	record Seat(List<CardData> hand, List<CardData> deck, List<CardData> limitDeck, List<CardData> breakZone,
			List<CardData> damage, Map<Integer, List<CardData>> field, List<String> dull, Map<String, Integer> hurt,
			int crystals) {}

	/** A card the CPU plays from hand, paid for by discarding {@code discards}; all by name. */
	record Play(String card, List<String> discards) {}

	/** A blocker that says not to block. */
	String NO_BLOCK = "";

	/**
	 * What the CPU does, all by name.
	 *
	 * @param plays   what it plays, one after another in its next Main Phase
	 * @param attacks what it attacks with in its next Attack Phase, one after another
	 * @param blocks  what it blocks each of the player's attacks with, in order; {@link #NO_BLOCK} for none.
	 *                An attack past the end of the list is not blocked, and goes on without a {@code pause}.
	 * @param answers what the player is to answer an attack with, by the attacker: they hold priority for as
	 *                long as that card is in their hand. In any other attack their priority passes by itself.
	 */
	record Script(List<Play> plays, List<String> attacks, List<String> blocks, Map<String, String> answers) {}

	/**
	 * A game to deal, and what the CPU will do from there. On a {@code turn} of the player's it starts in
	 * {@code phase}, one of their Main Phases; on one of the CPU's, with the CPU going to its Attack Phase.
	 */
	record Deal(int turn, GameState.GamePhase phase, Seat you, Seat cpu, Script script) {}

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
	/** Ends the player's Attack Phase. */
	JButton    skipButton();
	JComponent phaseTracker();
	/** Where a card under the pointer is shown large. */
	JComponent cardPreview();
	JComponent gameLog();
	/** The player's half of the board, with every zone of theirs in it. */
	JComponent yourSide();
	JComponent yourForwardZone();
	JComponent yourBackupZone();
	JComponent yourDamageZone();
	JComponent yourDeck();
	JComponent yourBreakZone();
	/** The bar over the player's deck: Limit Break deck, cards removed from play and Crystals. */
	JComponent yourCornerBar();
	/** The button in that bar that opens the player's Limit Break deck. */
	JComponent yourLimitDeck();
	/** The badge in that bar that counts the player's Crystals. */
	JComponent yourCrystals();
	/** The button in that bar that shows the player's cards removed from play. */
	JComponent yourRemovedCards();
	JComponent cpuDeck();
	JComponent cpuBreakZone();
	/** The Damage Zone slot for the player's {@code n}th point, from 1. */
	JComponent yourDamage(int n);
	/** The CPU's Damage Zone slot for its {@code n}th point, from 1. */
	JComponent cpuDamage(int n);
	PlayerHandFanPanel yourHand();

	/** The window that shows what the CPU has put on the Stack, or {@code null} while there is none. */
	JWindow stackWindow();
	/** Its Respond button, which gives the player the board to answer from; {@code null} without the window. */
	JButton respondButton();
	/** Its OK button, which lets the effect happen; {@code null} without the window. */
	JButton letHappenButton();

	/** The button that uses the player's EX Burst, or {@code null} while they are not asked. */
	JButton useExBurstButton();

	/**
	 * The window that asks the player to choose between a few buttons, such as whether to pay an optional
	 * cost, or {@code null} while none does.
	 */
	JDialog effectPrompt();

	/** The slot {@code card} lies in, or {@code null} when it is not on that field. */
	FieldSlotLabel slotOf(CardData card, boolean isP1);

	/** The keyword icons beside the card in {@code slot}, in its coordinates, or {@code null} when it has none. */
	Shape keywordIconsOf(FieldSlotLabel slot);

	/** How far above its place {@code slot} is drawn, as a card in combat is. */
	int liftOf(FieldSlotLabel slot);

	// -------------------------------------------------------------------------
	// What has happened
	// -------------------------------------------------------------------------

	GameState state();

	/** Nothing is moving, resolving or waiting to be answered. */
	boolean isSettled();

	/**
	 * The game has stopped to ask the player something: what to do about the Stack, which card to choose,
	 * whether to use an EX Burst, or what an {@link #effectPrompt} asks. It is not settled then.
	 */
	boolean isAsking();

	/** The player has pressed Respond and is yet to answer. */
	boolean isResponding();

	/** The player is to choose a card on the field for an effect. */
	boolean isChoosingTarget();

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

	/** The CPU is attacking, and the player has priority before they are to block. */
	boolean isAnsweringAttack();

	/** The CPU is attacking and the player is to choose a blocker or take the damage. */
	boolean isChoosingBlocker();

	/** The player has picked this Forward of theirs to block with, but not declared it. */
	boolean isChosenToBlock(CardData forward);

	/**
	 * The CPU waits for {@link #letCpuGoOn}, so that what has just happened can be explained. It does at
	 * every attack, one of the player's once it has been blocked or let through, before the damage, and one
	 * of its own once that is over, and whenever it has cast a Summon, once the Stack is empty.
	 */
	boolean isCpuWaiting();
	void letCpuGoOn();
}
