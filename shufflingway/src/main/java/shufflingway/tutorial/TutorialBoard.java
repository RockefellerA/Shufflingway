package shufflingway.tutorial;

import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Window;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;

import shufflingway.CardData;
import shufflingway.GameState;
import shufflingway.dialog.LbDialog;
import shufflingway.dialog.StandardPaymentDialog;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.FieldSlotLabel;
import shufflingway.graphics.PlayerHandFanPanel;
import shufflingway.tutorial.CoachOverlay.Target;

/**
 * What a tutorial step can point at and wait for, in the terms its script is written in. Cards are
 * named, and the first of that name in the place asked about is the one meant.
 *
 * <p>Everything here is a question to be asked again, never an answer to keep: a card changes index as
 * its hand or row changes, and its slot's label with it.
 */
final class TutorialBoard {

	private final TutorialGame game;
	/** The tutorial's own contents list, once it has one. */
	private JComponent contents;

	TutorialBoard(TutorialGame game) { this.game = game; }

	void setContents(JComponent contents) { this.contents = contents; }

	// -------------------------------------------------------------------------
	// What to point at
	// -------------------------------------------------------------------------

	Supplier<Target> nextButton()   { return () -> Target.whole(game.nextButton()); }
	Supplier<Target> attackButton() { return () -> Target.whole(game.attackButton()); }
	Supplier<Target> skipButton()   { return () -> Target.whole(game.skipButton()); }
	Supplier<Target> phaseTracker() { return () -> Target.whole(game.phaseTracker()); }
	Supplier<Target> cardPreview()  { return () -> Target.whole(game.cardPreview()); }
	Supplier<Target> gameLog()      { return () -> Target.whole(game.gameLog()); }

	/** The list of topics, which the player can open and choose from whatever the step. */
	Supplier<Target> contents() { return () -> contents == null ? null : Target.whole(contents); }

	Supplier<Target> yourSide()        { return () -> Target.whole(game.yourSide()); }
	Supplier<Target> yourForwardZone() { return () -> Target.whole(game.yourForwardZone()); }
	Supplier<Target> yourBackupZone()  { return () -> Target.whole(game.yourBackupZone()); }
	Supplier<Target> yourDamageZone()  { return () -> Target.whole(game.yourDamageZone()); }
	Supplier<Target> yourDeck()        { return () -> Target.whole(game.yourDeck()); }
	Supplier<Target> yourBreakZone()   { return () -> Target.whole(game.yourBreakZone()); }
	Supplier<Target> cpuBreakZone()    { return () -> Target.whole(game.cpuBreakZone()); }
	Supplier<Target> yourCornerBar()   { return () -> Target.whole(game.yourCornerBar()); }
	/** The button that opens the player's Limit Break deck. */
	Supplier<Target> yourLimitDeck()   { return () -> Target.whole(game.yourLimitDeck()); }
	/** The count of the player's Crystals. */
	Supplier<Target> yourCrystals()    { return () -> Target.whole(game.yourCrystals()); }
	/** The button that shows the player's cards removed from play, those waiting to enter by Warp among them. */
	Supplier<Target> yourRemovedCards() { return () -> Target.whole(game.yourRemovedCards()); }

	/** The player's Damage Zone slot holding their {@code n}th point. */
	Supplier<Target> yourDamage(int n) { return () -> Target.whole(game.yourDamage(n)); }

	/** The CPU's Damage Zone slot holding its {@code n}th point. */
	Supplier<Target> cpuDamage(int n) { return () -> Target.whole(game.cpuDamage(n)); }

	/** Every card in the player's hand. */
	Supplier<Target> yourHand() {
		PlayerHandFanPanel hand = game.yourHand();
		return () -> new Target(hand, () -> {
			Area cards = new Area();
			for (int i = 0; i < hand.cardCount(); i++) cards.add(new Area(hand.visibleShape(i)));
			return cards;
		});
	}

	Supplier<Target> inHand(String name) {
		return () -> {
			int i = indexIn(game.state().getP1Hand(), name);
			return i < 0 ? null : new Target(game.yourHand(), () -> largestPiece(game.yourHand().visibleShape(i)));
		};
	}

	/** Tilted cards let a sliver of the one beneath show past their far edge, which is not worth pointing out. */
	private static Shape largestPiece(Shape shape) {
		if (shape == null) return null;
		Path2D piece = new Path2D.Double(), largest = piece;
		double most = -1;
		double[] c = new double[6];
		for (PathIterator it = shape.getPathIterator(null); !it.isDone(); it.next()) {
			switch (it.currentSegment(c)) {
				case PathIterator.SEG_MOVETO  -> { piece = new Path2D.Double(); piece.moveTo(c[0], c[1]); }
				case PathIterator.SEG_LINETO  -> piece.lineTo(c[0], c[1]);
				case PathIterator.SEG_QUADTO  -> piece.quadTo(c[0], c[1], c[2], c[3]);
				case PathIterator.SEG_CUBICTO -> piece.curveTo(c[0], c[1], c[2], c[3], c[4], c[5]);
				default -> {
					piece.closePath();
					Rectangle2D box = piece.getBounds2D();
					double size = box.getWidth() * box.getHeight();
					if (size > most) { most = size; largest = piece; }
				}
			}
		}
		return largest;
	}

	Supplier<Target> yours(String name) { return () -> onField(name, true); }
	Supplier<Target> cpus(String name)  { return () -> onField(name, false); }

	/** Every card on either field. */
	List<Target> field() {
		List<Target> all = new ArrayList<>();
		for (boolean isP1 : new boolean[] { true, false })
			for (CardData c : game.fieldCards(isP1)) {
				Target t = onField(c, isP1);
				if (t != null) all.add(t);
			}
		return all;
	}

	private Target onField(String name, boolean isP1) { return onField(fieldCard(name, isP1), isP1); }

	private Target onField(CardData card, boolean isP1) {
		FieldSlotLabel slot = card == null ? null : game.slotOf(card, isP1);
		return slot == null ? null : new Target(slot, () -> face(slot, game.isDull(card, isP1)));
	}

	/** The card as drawn in its slot: turned when dull, raised in combat. The slot's icon leaves room to turn, so it is wider. */
	private Shape face(FieldSlotLabel slot, boolean dull) {
		if (slot.getIcon() == null) return null;
		Rectangle icon = FieldSlotLabel.iconBounds(slot, slot.getIcon());
		int w = dull ? CardAnimation.CARD_H : CardAnimation.CARD_W;
		int h = dull ? CardAnimation.CARD_W : CardAnimation.CARD_H;
		double corner = Math.min(w, h) * CardAnimation.CORNER_RADIUS_FRACTION * 2;
		return new RoundRectangle2D.Double(icon.getCenterX() - w / 2.0, icon.getCenterY() - h / 2.0 - game.liftOf(slot), w, h, corner, corner);
	}

	/** The first ability button on this card of the player's. */
	Supplier<Target> abilityOf(String name) {
		return () -> {
			CardData card = fieldCard(name, true);
			FieldSlotLabel slot = card == null ? null : game.slotOf(card, true);
			return slot == null ? null : new Target(slot, () -> slot.buttonShape(0));
		};
	}

	/** The icons beside this card of the player's that say which keywords it has. */
	Supplier<Target> keywordIconsOf(String name) {
		return () -> {
			CardData card = fieldCard(name, true);
			FieldSlotLabel slot = card == null ? null : game.slotOf(card, true);
			return slot == null ? null : new Target(slot, () -> game.keywordIconsOf(slot));
		};
	}

	/** The window that shows what is on the Stack. */
	Supplier<Target> stackWindow() {
		return () -> game.stackWindow() == null ? null : Target.whole((JComponent) game.stackWindow().getContentPane());
	}

	Supplier<Target> respondButton()    { return () -> wholeOrNull(game.respondButton()); }
	Supplier<Target> letHappenButton()  { return () -> wholeOrNull(game.letHappenButton()); }
	Supplier<Target> useExBurstButton() { return () -> wholeOrNull(game.useExBurstButton()); }

	/** The button that reads {@code text} in the window that asks the player to choose between a few. */
	Supplier<Target> promptButton(String text) {
		return () -> game.effectPrompt() == null ? null : wholeOrNull(button(game.effectPrompt().getContentPane(), text));
	}

	private static JButton button(Container root, String text) {
		for (Component c : root.getComponents()) {
			if (c instanceof JButton b && text.equals(b.getText())) return b;
			JButton within = c instanceof Container k ? button(k, text) : null;
			if (within != null) return within;
		}
		return null;
	}

	private static Target wholeOrNull(JComponent c) { return c == null ? null : Target.whole(c); }

	/** The card in the payment dialog: the Backup of that name, else the hand card. */
	Supplier<Target> payingWith(String name) {
		return () -> paymentPart(paymentCard(name));
	}

	/** The card in the window of the player's Limit Break deck, whether it is to be played or to pay an LB cost. */
	Supplier<Target> inLimitDeck(String name) {
		return () -> {
			int i = indexIn(game.state().getP1LbDeck(), name);
			return i < 0 ? null : paymentPart(LbDialog.cardPart(i));
		};
	}

	Supplier<Target> confirmButton() { return () -> paymentPart(StandardPaymentDialog.CONFIRM); }

	/** The button that closes the window of the player's Limit Break deck. */
	Supplier<Target> closeLimitDeckButton() { return () -> paymentPart(LbDialog.CLOSE); }

	private Target paymentPart(String part) {
		JDialog dialog = paymentDialog();
		JComponent c = dialog == null || part == null ? null : StandardPaymentDialog.part(dialog.getContentPane(), part);
		return wholeOrNull(c);
	}

	private String paymentCard(String name) {
		List<CardData> backups = game.yourBackups();
		for (int slot = 0; slot < backups.size(); slot++)
			if (backups.get(slot) != null && backups.get(slot).name().equals(name))
				return StandardPaymentDialog.backupPart(slot);
		int i = indexIn(game.state().getP1Hand(), name);
		return i < 0 ? null : StandardPaymentDialog.discardPart(i);
	}

	/** The payment dialog, while it is up. The Limit Break deck's window is one too: an LB cost is paid there. */
	JDialog paymentDialog() {
		for (Window w : game.frame().getOwnedWindows())
			if (w.isShowing() && w instanceof JDialog d
					&& StandardPaymentDialog.part(d.getContentPane(), StandardPaymentDialog.CONFIRM) != null) return d;
		return null;
	}

	/** The windows over the board that a step can happen in, and that the coach has to cover too. */
	List<Window> popups() {
		List<Window> up = new ArrayList<>();
		if (game.stackWindow() != null) up.add(game.stackWindow());
		if (paymentDialog() != null) up.add(paymentDialog());
		if (game.useExBurstButton() != null) up.add(SwingUtilities.getWindowAncestor(game.useExBurstButton()));
		if (game.effectPrompt() != null) up.add(game.effectPrompt());
		return up;
	}

	/** Every window lying over the board, {@link #popups} and the prompt to choose a card alike. */
	List<Window> windowsOverBoard() {
		List<Window> up = new ArrayList<>();
		for (Window w : game.frame().getOwnedWindows())
			if (w.isShowing() && (w instanceof JDialog || w == game.stackWindow())) up.add(w);
		return up;
	}

	// -------------------------------------------------------------------------
	// What to wait for
	// -------------------------------------------------------------------------

	BooleanSupplier paying() { return () -> paymentDialog() != null; }

	/** The payment dialog offers this card to pay with: the LB cost is paid, and the CP cost is next. */
	BooleanSupplier askedForCp(String name) { return () -> payingWith(name).get() != null; }

	/** The player has chosen this card to pay with. */
	BooleanSupplier chosenToPay(String name) { return chosen(payingWith(name)); }

	/** The player has chosen this card in their Limit Break deck, to play it or to pay with it. */
	BooleanSupplier chosenInLimitDeck(String name) { return chosen(inLimitDeck(name)); }

	private static BooleanSupplier chosen(Supplier<Target> card) {
		return () -> {
			Target t = card.get();
			return t != null && Boolean.TRUE.equals(t.component().getClientProperty(StandardPaymentDialog.CHOSEN));
		};
	}

	/** The card has reached the player's field, though it may still be sliding there. */
	BooleanSupplier played(String name) { return () -> fieldCard(name, true) != null; }

	/** The player has {@code copies} cards of this name on the field: for playing a Multicard they already have one of. */
	BooleanSupplier played(String name, int copies) {
		return () -> game.fieldCards(true).stream().filter(c -> c.name().equals(name)).count() >= copies;
	}

	/** This card of the player's has left the field. */
	BooleanSupplier gone(String name) { return () -> fieldCard(name, true) == null; }

	/** This card of the player's is out of play, waiting to enter by Warp. */
	BooleanSupplier warping(String name) {
		return () -> game.state().getP1WarpZone().stream().anyMatch(e -> e.card.name().equals(name));
	}

	/** This card of the player's is dull. */
	BooleanSupplier dulled(String name) { return () -> isDull(name, true); }

	/** This card of the CPU's is dull. */
	BooleanSupplier dulledOfCpus(String name) { return () -> isDull(name, false); }

	private boolean isDull(String name, boolean isP1) {
		CardData card = fieldCard(name, isP1);
		return card != null && game.isDull(card, isP1);
	}

	/** The Stack's window is up, with something of the CPU's in it. */
	BooleanSupplier stackShown() { return () -> game.stackWindow() != null; }

	/** Nothing is left on the Stack. */
	BooleanSupplier stackEmpty() { return () -> game.state().getStack().isEmpty(); }

	/** The player has pressed Respond. */
	BooleanSupplier responding() { return game::isResponding; }

	/** The player is asked to choose between a few buttons. */
	BooleanSupplier prompted() { return () -> game.effectPrompt() != null; }

	/** The player is to choose a card on the field for an effect. */
	BooleanSupplier choosingTarget() { return game::isChoosingTarget; }

	/** The player has chosen, and the effect goes on. */
	BooleanSupplier targetChosen() { return () -> !game.isChoosingTarget(); }

	/** This Forward of the CPU's is no longer on the field. */
	BooleanSupplier broken(String name) { return () -> fieldCard(name, false) == null; }

	BooleanSupplier chosenToAttack(String name) {
		return () -> {
			CardData card = fieldCard(name, true);
			return card != null && game.isChosenToAttack(card);
		};
	}

	BooleanSupplier attackDeclared() { return game::isAttackUnderWay; }

	/** The player may choose an attacker: the step is open and no attack is under way. */
	BooleanSupplier choosingAttacker() { return () -> game.isDeclaringAttacks() && !game.isAttackUnderWay(); }

	/** The CPU is attacking, and the player has priority to answer it as the stage says. */
	BooleanSupplier answeringAttack() { return game::isAnsweringAttack; }

	/** The CPU is attacking, and waits for the player to block or take the damage. */
	BooleanSupplier choosingBlocker() { return game::isChoosingBlocker; }

	BooleanSupplier chosenToBlock(String name) {
		return () -> {
			CardData card = fieldCard(name, true);
			return card != null && game.isChosenToBlock(card);
		};
	}

	/** The player has taken their {@code n}th point of damage. */
	BooleanSupplier tookDamage(int n) { return () -> game.state().getP1DamageZone().size() >= n; }

	/** The player has declared a block or taken the damage. */
	BooleanSupplier attackAnswered() { return () -> !game.isChoosingBlocker(); }

	/** The game is over; in the tutorial that is the player's win. */
	BooleanSupplier won() { return () -> game.state().isP1GameOver(); }

	BooleanSupplier cpusTurn() { return () -> game.state().getCurrentPlayer() == GameState.Player.P2; }

	/** The player's own turn has reached {@code phase}. */
	BooleanSupplier yourPhase(GameState.GamePhase phase) {
		return () -> game.state().getCurrentPlayer() == GameState.Player.P1 && game.state().getCurrentPhase() == phase;
	}

	private CardData fieldCard(String name, boolean isP1) {
		for (CardData c : game.fieldCards(isP1)) if (c.name().equals(name)) return c;
		return null;
	}

	private static int indexIn(List<CardData> cards, String name) {
		for (int i = 0; i < cards.size(); i++) if (cards.get(i).name().equals(name)) return i;
		return -1;
	}
}
