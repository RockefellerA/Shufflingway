package shufflingway.tutorial;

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

import javax.swing.JComponent;
import javax.swing.JDialog;

import shufflingway.CardData;
import shufflingway.GameState;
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

	TutorialBoard(TutorialGame game) { this.game = game; }

	// -------------------------------------------------------------------------
	// What to point at
	// -------------------------------------------------------------------------

	Supplier<Target> nextButton()   { return () -> Target.whole(game.nextButton()); }
	Supplier<Target> attackButton() { return () -> Target.whole(game.attackButton()); }
	Supplier<Target> phaseTracker() { return () -> Target.whole(game.phaseTracker()); }
	Supplier<Target> yourBreakZone() { return () -> Target.whole(game.yourBreakZone()); }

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

	/** The card in the payment dialog: the Backup of that name, else the hand card. */
	Supplier<Target> payingWith(String name) {
		return () -> paymentPart(paymentCard(name));
	}

	Supplier<Target> confirmButton() { return () -> paymentPart(StandardPaymentDialog.CONFIRM); }

	private Target paymentPart(String part) {
		JDialog dialog = paymentDialog();
		JComponent c = dialog == null || part == null ? null : StandardPaymentDialog.part(dialog.getContentPane(), part);
		return c == null ? null : Target.whole(c);
	}

	private String paymentCard(String name) {
		List<CardData> backups = game.yourBackups();
		for (int slot = 0; slot < backups.size(); slot++)
			if (backups.get(slot) != null && backups.get(slot).name().equals(name))
				return StandardPaymentDialog.backupPart(slot);
		int i = indexIn(game.state().getP1Hand(), name);
		return i < 0 ? null : StandardPaymentDialog.discardPart(i);
	}

	/** The payment dialog, while it is up. */
	JDialog paymentDialog() {
		for (Window w : game.frame().getOwnedWindows())
			if (w.isShowing() && w instanceof JDialog d
					&& StandardPaymentDialog.part(d.getContentPane(), StandardPaymentDialog.CONFIRM) != null) return d;
		return null;
	}

	// -------------------------------------------------------------------------
	// What to wait for
	// -------------------------------------------------------------------------

	BooleanSupplier paying() { return () -> paymentDialog() != null; }

	/** The player has chosen this card to pay with. */
	BooleanSupplier chosenToPay(String name) {
		return () -> {
			Target t = payingWith(name).get();
			return t != null && Boolean.TRUE.equals(t.component().getClientProperty(StandardPaymentDialog.CHOSEN));
		};
	}

	/** The card has reached the player's field, though it may still be sliding there. */
	BooleanSupplier played(String name) { return () -> fieldCard(name, true) != null; }

	BooleanSupplier chosenToAttack(String name) {
		return () -> {
			CardData card = fieldCard(name, true);
			return card != null && game.isChosenToAttack(card);
		};
	}

	BooleanSupplier attackDeclared() { return game::isAttackUnderWay; }

	/** The player may choose an attacker: the step is open and no attack is under way. */
	BooleanSupplier choosingAttacker() { return () -> game.isDeclaringAttacks() && !game.isAttackUnderWay(); }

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
