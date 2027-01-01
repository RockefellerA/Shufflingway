package shufflingway;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Image;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import static shufflingway.CpPaymentUtils.contributingElement;
import static shufflingway.CpPaymentUtils.matchesAnyElement;
import shufflingway.dialog.BreakForCpEntries;
import shufflingway.dialog.CardGridPane;
import shufflingway.dialog.CloseButton;
import shufflingway.dialog.StandardPaymentDialog;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.CardCaption;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;

/**
 * The Priming mechanic: choosing a version to prime into, paying the cost, and topping the
 * primed Forward with the card that comes out of the deck.
 *
 * <p>Split out of {@link MainWindow} as a vertical slice — the payment dialog, the version
 * chooser and the execution that follows them were 413 lines serving one rule and nothing else.
 * A primed Forward's row holds the card on top; which card is beneath it is recorded here
 * ({@link #beneath}).
 *
 * <p>Holds a {@link MainWindow} the same way {@link CostCalculator}, {@link DamageResolver} and
 * {@link AutoAbilityTriggers} do: the board and its refreshers stay there, and this reaches
 * them through {@code mw}.
 */
class Priming {

	private final MainWindow mw;

	Priming(MainWindow mw) { this.mw = mw; }

	// -------------------------------------------------------------------------
	// The two cards of a primed Forward
	// -------------------------------------------------------------------------

	/**
	 * The card beneath each primed Forward's top card. Static because a primed Forward has both cards'
	 * names (rule 15.2.9.4.1) and a name is read off the card alone ({@link CardData#alsoCardNames}).
	 */
	private static final Map<CardData, CardData> BENEATH = Collections.synchronizedMap(new WeakHashMap<>());
	/** {@link #BENEATH} the other way about; the value is held weakly so that neither map keeps the other's key. */
	private static final Map<CardData, WeakReference<CardData>> ON_TOP = Collections.synchronizedMap(new WeakHashMap<>());
	/** Whether any Forward is primed: these are asked with every read of a card's state. */
	private static volatile boolean anyPrimed = false;

	/** The card beneath {@code card} when it is the top card of a primed Forward, else {@code null}. */
	static CardData beneath(CardData card) {
		return anyPrimed && card != null ? BENEATH.get(card) : null;
	}

	/** The card {@code card} acts as on the field: the one on top of it once its Forward is primed, else itself. */
	static CardData acting(CardData card) {
		if (!anyPrimed || card == null) return card;
		WeakReference<CardData> top = ON_TOP.get(card);
		CardData onTop = top == null ? null : top.get();
		return onTop == null ? card : onTop;
	}

	/**
	 * The card that stays in the zone {@code card}'s Forward goes to: the one beneath a primed
	 * Forward's top card, which the rules remove from the game (15.2.9.4.2), else {@code card} itself.
	 */
	static CardData remaining(CardData card) {
		CardData beneath = beneath(card);
		return beneath == null ? card : beneath;
	}

	/** Records {@code top} as put on {@code base}; {@link MainWindow#stackPrimed} is what does it on the board. */
	static void stack(CardData top, CardData base) {
		BENEATH.put(top, base);
		ON_TOP.put(base, new WeakReference<>(top));
		anyPrimed = true;
	}

	/** Parts {@code top} from the card beneath it, once the Forward has left the field. */
	static void unstack(CardData top) {
		CardData base = BENEATH.remove(top);
		if (base == null) return;
		ON_TOP.remove(base);
		anyPrimed = !BENEATH.isEmpty();
	}

	/** The name of the card beneath {@code card} when it is the top card of a primed Forward, else {@code null}. */
	static String getPrimerCardName(CardData card) {
		CardData beneath = beneath(card);
		return beneath == null ? null : beneath.name();
	}

	// -------------------------------------------------------------------------
	// What may be primed, and when
	// -------------------------------------------------------------------------

	/**
	 * Returns true if priming {@code targetName} onto {@code isP1}'s field would immediately
	 * violate the uniqueness rule — that is, if no version of the target in the deck could arrive
	 * without clashing with a Forward that player already controls.
	 *
	 * <p>Every version is asked, not the first one found. Versions of one name can disagree: in
	 * Title the clash is by card number, so Cloud 11-083R may arrive beside Cloud 1-182S while a
	 * second 1-182S may not; and in any format one version may be a multicard, or carry an "is
	 * also Card Name X" alias, that another lacks. Whichever version the deck happened to list
	 * first used to decide for all of them. {@link #primableVersions} is the same question asked
	 * per version, and the chooser offers only those.
	 *
	 * <p>Only the priming player's own side is inspected. The uniqueness rule is per player, not
	 * per board: both players may control a copy of the same Character at once, and the rule
	 * process this mirrors ({@code MainWindow.sendToBreakZoneByUniquenessRule}) walks one side's
	 * zones only. Scanning both fields blocked a legal prime whenever the <em>opponent</em>
	 * happened to control the target. The clash itself is {@link MainWindow#uniquenessClash}, the
	 * rule process's own test, so this cannot green-light a prime the rule then breaks on arrival.
	 */
	boolean primingTargetOnField(String targetName, boolean isP1) {
		List<CardData> versions = deckVersions(targetName, isP1);
		if (!versions.isEmpty()) return primableVersions(versions, isP1).isEmpty();
		// Not in the deck: the prime will find nothing anyway, and the printed name is all there is
		// to compare. Title clashes by number, which a name alone cannot say, so nothing clashes there.
		if (mw.gameFormat() == DeckFormat.TITLE) return false;
		for (CardData onField : isP1 ? mw.p1ForwardCards : mw.p2ForwardCards)
			if (onField.name().equalsIgnoreCase(targetName)) return true;
		return false;
	}

	/**
	 * Each distinct version of {@code targetName} in {@code isP1}'s main deck, one per printing; none while an
	 * effect keeps that player from searching.
	 */
	private List<CardData> deckVersions(String targetName, boolean isP1) {
		if (mw.turn(isP1).cannotSearchThisTurn) return List.of();
		return MainWindow.distinctVersions(isP1
				? mw.gameState.findMatchingNamesInP1MainDeck(targetName)
				: mw.gameState.findMatchingNamesInP2MainDeck(targetName));
	}

	/**
	 * The versions among {@code versions} that could be primed onto {@code isP1}'s field without
	 * breaking the uniqueness rule: a multicard always, any other only if it clashes with nothing
	 * that player controls.
	 */
	private List<CardData> primableVersions(List<CardData> versions, boolean isP1) {
		List<CardData> fieldCards = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		List<CardData> out = new ArrayList<>();
		for (CardData v : versions) {
			boolean clashes = false;
			if (!v.multicard())
				for (CardData onField : fieldCards)
					if (mw.uniquenessClash(v, onField)) { clashes = true; break; }
			if (!clashes) out.add(v);
		}
		return out;
	}

	/** The cards in {@code isP1}'s main deck {@code primer} could be topped with now, one per printing. */
	List<CardData> primableTops(CardData primer, boolean isP1) {
		return primableVersions(deckVersions(primer.primingTarget(), isP1), isP1);
	}

	/** @see CostCalculator#canAffordPrimingCost */
	boolean canAffordPrimingCost(CardData card) { return mw.costs.canAffordPrimingCost(card); }

	/**
	 * True when {@code isP1} currently holds a window in which they may prime. Priming is a Main Phase action:
	 * it may be taken only during its controller's own Main Phase 1 or Main Phase 2, and only while
	 * the Stack is empty and nothing is on its way there ({@link MainWindow#p1WaitsForArrival}).
	 *
	 * <p>All three conditions are load-bearing and the phase alone is not enough — the phase is a
	 * property of the game, not of a player, so P2's Main Phase reads as a Main Phase to P1 too.
	 * Checking it by itself would let P1 prime during the opponent's turn at any priority window they were
	 * handed. This is the same shape as {@link MainWindow#castTimingWindowOpen} reduced to its
	 * non-Summon-speed arm, which is what a Main Phase action is.
	 */
	boolean primingTimingWindowOpen(boolean isP1) {
		GameState.GamePhase phase = mw.gameState.getCurrentPhase();
		return (phase == GameState.GamePhase.MAIN_1 || phase == GameState.GamePhase.MAIN_2)
				&& mw.gameState.getCurrentPlayer() == (isP1 ? GameState.Player.P1 : GameState.Player.P2)
				&& mw.gameState.getStack().isEmpty() && !(isP1 && mw.p1WaitsForArrival());
	}

	/** Whether {@code isP1} may prime its Forward at {@code idx} right now, paying for it aside. */
	boolean mayPrime(int idx, boolean isP1) {
		CardData forward = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(idx);
		return forward != null && forward.hasPriming()
				&& !mw.isPrimedForward(isP1, idx)
				&& primingTimingWindowOpen(isP1) && !primingTargetOnField(forward.primingTarget(), isP1);
	}

	/**
	 * The running-total line of the Priming payment dialog: what has been produced against what the
	 * cost asks, broken down into one segment per Element the cost names plus an {@code any} segment
	 * for its generic part — "Prime CP: 1 / 2  (Fire: 1/1, any: 0/1)".
	 *
	 * <p>{@code genericPaid} is clamped to {@code genericNeeded}: any amount of CP may be produced
	 * when paying a cost, and the excess is wasted rather than counting toward a requirement that is
	 * already met. The running total ahead of the parenthesis is left unclamped, so overpaying still
	 * reads as the "4 / 3" it is.
	 *
	 * <p>A cost that names nothing at all is a cost of nothing and never opens the dialog, so at
	 * least one segment is always present.
	 */
	static String primeCpLabel(int total, int totalCost, String[] elems,
			Map<String, Integer> cpByElem, Map<String, Integer> costByElem,
			int genericPaid, int genericNeeded) {
		List<String> segments = new ArrayList<>();
		for (String en : elems)
			segments.add(en + ": " + cpByElem.getOrDefault(en, 0) + "/" + costByElem.get(en));
		if (genericNeeded > 0)
			segments.add("any: " + Math.min(genericPaid, genericNeeded) + "/" + genericNeeded);
		return "Prime CP: " + total + " / " + totalCost + "  (" + String.join(", ", segments) + ")";
	}

	/**
	 * Payment dialog for the Priming ability cost. On confirm, searches the
	 * main deck for the target card and places it on top of the priming forward.
	 */
	void showPrimingPaymentDialog(CardData card, int slotIdx) {
		List<String> rawCost = mw.effectivePrimingCost(card, true);
		long genericNeeded = rawCost.stream().filter(String::isEmpty).count();
		LinkedHashMap<String, Integer> costByElem = new LinkedHashMap<>();
		for (String e : rawCost) if (!e.isEmpty()) costByElem.merge(e, 1, Integer::sum);
		String[] elems   = costByElem.keySet().toArray(String[]::new);
		int totalCost    = rawCost.size();

		// If cost is empty, no dialog needed — go straight to execution
		if (totalCost == 0) {
			executePriming(card, slotIdx, new ArrayList<>(), new ArrayList<>(), Map.of());
			return;
		}

		JDialog dlg = new JDialog(mw.frame, "Prime: " + card.name(), true);
		dlg.setResizable(false);
		dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

		List<CardData> hand = mw.gameState.getP1Hand();

		Map<String, Integer> bankCpByElem = new LinkedHashMap<>(costByElem);
		for (String k : bankCpByElem.keySet()) bankCpByElem.put(k, 0);

		List<Integer> selectedBackups  = new ArrayList<>();
		List<Integer> selectedDiscards = new ArrayList<>();

		CardData[] payers = mw.cpPayableBackupCards(true);
		List<Integer> eligibleBackupSlots = new ArrayList<>();
		for (int i = 0; i < payers.length; i++) {
			if (payers[i] != null && mw.p1BackupStates[i] == CardState.ACTIVE
					&& (genericNeeded > 0 || matchesAnyElement(mw.cpElementsOf(payers[i], true, null)::contains, elems)))
				eligibleBackupSlots.add(i);
		}
		BreakForCpEntries breaks = new BreakForCpEntries(mw.breakForCpBackupSlots(true), payers, mw.p1BackupUrls,
				mw::showZoomAt, mw::hideZoom);

		JLabel cpLabel = new JLabel();
		cpLabel.setFont(FontLoader.loadPixelFont(11));
		cpLabel.setHorizontalAlignment(SwingConstants.CENTER);

		JButton confirmBtn = new JButton("Confirm (Prime)");
		confirmBtn.setName(StandardPaymentDialog.CONFIRM);
		confirmBtn.setFont(FontLoader.loadPixelFont(11));

		List<JLabel>   backupLbls  = new ArrayList<>();
		List<Integer>  backupSlots = new ArrayList<>();
		List<JLabel>   discardLbls = new ArrayList<>();
		List<Integer>  discardIdxs = new ArrayList<>();

		boolean[] canAddDiscard = {false};
		Runnable updateAll = () -> {
			Map<String, Integer> cpByElem = new LinkedHashMap<>(bankCpByElem);
			int extraCp = 0;
			for (int slot : selectedBackups) {
				Predicate<String> makes = mw.cpElementsOf(mw.p1BackupCards[slot], true, null)::contains;
				if (matchesAnyElement(makes, elems))
					cpByElem.merge(contributingElement(makes, elems, cpByElem, costByElem), 1, Integer::sum);
				else extraCp++;
			}
			for (int idx : selectedDiscards) {
				if (matchesAnyElement(hand.get(idx), elems))
					cpByElem.merge(contributingElement(hand.get(idx), elems, cpByElem, costByElem), 2, Integer::sum);
				else extraCp += 2;
			}
			extraCp += breaks.contribute(cpByElem, null);
			breaks.refresh();
			int total      = cpByElem.values().stream().mapToInt(Integer::intValue).sum() + extraCp;
			// Any amount of CP may be produced when paying a cost; excess beyond the cost is wasted.
			boolean canAddBackup = true;
			canAddDiscard[0] = true;
			boolean satisfied = cpByElem.entrySet().stream()
					.allMatch(en -> en.getValue() >= costByElem.getOrDefault(en.getKey(), 0));
			confirmBtn.setEnabled(total >= totalCost && satisfied);

			cpLabel.setText(primeCpLabel(total, totalCost, elems, cpByElem, costByElem,
					extraCp, (int) genericNeeded));

			for (int i = 0; i < backupLbls.size(); i++) {
				JLabel lbl = backupLbls.get(i); boolean sel = selectedBackups.contains(backupSlots.get(i));
				lbl.putClientProperty(StandardPaymentDialog.CHOSEN, sel);
				lbl.setBorder(sel ? MainWindow.createCardGlowBorder(Color.YELLOW) : BorderFactory.createLineBorder(canAddBackup ? Color.GRAY : new Color(80,80,80), 1));
				lbl.setBackground(sel || canAddBackup ? Color.DARK_GRAY : new Color(50,50,50));
				lbl.setCursor(sel || canAddBackup ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
			}
			for (int i = 0; i < discardLbls.size(); i++) {
				JLabel lbl = discardLbls.get(i); boolean sel = selectedDiscards.contains(discardIdxs.get(i));
				lbl.putClientProperty(StandardPaymentDialog.CHOSEN, sel);
				lbl.setBorder(sel ? MainWindow.createCardGlowBorder(Color.YELLOW) : BorderFactory.createLineBorder(canAddDiscard[0] ? Color.GRAY : new Color(80,80,80), 1));
				lbl.setBackground(sel || canAddDiscard[0] ? Color.DARK_GRAY : new Color(50,50,50));
				lbl.setCursor(sel || canAddDiscard[0] ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
			}
		};
		updateAll.run();

		JPanel centerPanel = new JPanel();
		centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));

		if (!eligibleBackupSlots.isEmpty() || !breaks.isEmpty()) {
			JLabel hdr = new JLabel("Backups — dull for 1 CP each"
					+ (breaks.isEmpty() ? "" : BreakForCpEntries.headerSuffix()) + ":");
			hdr.setFont(FontLoader.loadPixelFont(9)); hdr.setAlignmentX(Component.LEFT_ALIGNMENT);
			JPanel bp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); bp.setAlignmentX(Component.LEFT_ALIGNMENT);
			for (int slot : eligibleBackupSlots) {
				JLabel lbl = new JLabel("...", SwingConstants.CENTER);
				lbl.setName(StandardPaymentDialog.backupPart(slot));
				lbl.setPreferredSize(new Dimension(CARD_W, CARD_H)); lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
				lbl.setOpaque(true); lbl.setBackground(Color.DARK_GRAY); lbl.setForeground(Color.WHITE);
				lbl.setFont(FontLoader.loadPixelFont(10)); lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY, 1));
				lbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
				final String url = mw.p1BackupUrls[slot];
				lbl.addMouseListener(new MouseAdapter() {
					@Override public void mousePressed(MouseEvent ev) {
						if (!selectedBackups.remove(Integer.valueOf(slot))) selectedBackups.add(slot);
						updateAll.run();
					}
					@Override public void mouseEntered(MouseEvent ev) { if (lbl.getIcon() != null) mw.showZoomAt(url); }
					@Override public void mouseExited(MouseEvent ev)  { mw.hideZoom(); }
				});
				new SwingWorker<ImageIcon, Void>() {
					@Override protected ImageIcon doInBackground() throws Exception {
						Image img = ImageCache.load(url);
						return img == null ? null : CardAnimation.cardIcon(img, CARD_W, CARD_H);
					}
					@Override protected void done() {
						try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
						catch (InterruptedException | ExecutionException ignored) {}
					}
				}.execute();
				backupLbls.add(lbl); backupSlots.add(slot); bp.add(lbl);
			}
			breaks.addTo(bp, updateAll);
			centerPanel.add(hdr); centerPanel.add(bp);
		}

		JLabel discardHdr = new JLabel("Hand — discard for 2 CP each:");
		discardHdr.setFont(FontLoader.loadPixelFont(9)); discardHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
		JPanel dp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); dp.setAlignmentX(Component.LEFT_ALIGNMENT);
		Set<String> primingLdGrants = mw.lightDarkDiscardGrants(true);
		for (int i = 0; i < hand.size(); i++) {
			final int hi = i; CardData hc = hand.get(i);
			boolean payable = CpPaymentUtils.canDiscardForCp(hc, primingLdGrants);
			JLabel lbl = new JLabel("...", SwingConstants.CENTER);
			lbl.setName(StandardPaymentDialog.discardPart(hi));
			lbl.setPreferredSize(new Dimension(CARD_W, CARD_H)); lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
			lbl.setOpaque(true); lbl.setBackground(payable ? Color.DARK_GRAY : new Color(50,50,50));
			lbl.setForeground(Color.WHITE); lbl.setFont(FontLoader.loadPixelFont(10));
			lbl.setBorder(BorderFactory.createLineBorder(payable ? Color.GRAY : new Color(80,80,80), 1));
			lbl.setCursor(payable ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
			final String imgUrl = hc.imageUrl();
			if (payable) {
				lbl.addMouseListener(new MouseAdapter() {
					@Override public void mousePressed(MouseEvent ev) {
						if (!selectedDiscards.remove(Integer.valueOf(hi)) && canAddDiscard[0]) selectedDiscards.add(hi);
						updateAll.run();
					}
					@Override public void mouseEntered(MouseEvent ev) { if (lbl.getIcon() != null) mw.showZoomAt(imgUrl); }
					@Override public void mouseExited(MouseEvent ev)  { mw.hideZoom(); }
				});
				discardLbls.add(lbl); discardIdxs.add(hi);
			} else {
				lbl.addMouseListener(new MouseAdapter() {
					@Override public void mouseEntered(MouseEvent ev) { if (lbl.getIcon() != null) mw.showZoomAt(imgUrl); }
					@Override public void mouseExited(MouseEvent ev)  { mw.hideZoom(); }
				});
			}
			new SwingWorker<ImageIcon, Void>() {
				@Override protected ImageIcon doInBackground() throws Exception {
					Image img = ImageCache.load(imgUrl);
					return img == null ? null : CardAnimation.cardIcon(img, CARD_W, CARD_H);
				}
				@Override protected void done() {
					try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
					catch (InterruptedException | ExecutionException ignored) {}
				}
			}.execute();
			dp.add(lbl);
		}
		centerPanel.add(discardHdr); centerPanel.add(dp);

		JButton cancelBtn = new JButton("Cancel");
		cancelBtn.setFont(FontLoader.loadPixelFont(11));
		cancelBtn.addActionListener(ev -> dlg.dispose());
		confirmBtn.addActionListener(ev -> {
			dlg.dispose();
			executePriming(card, slotIdx, new ArrayList<>(selectedDiscards), new ArrayList<>(selectedBackups), breaks.selection());
		});

		JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
		buttonPanel.add(confirmBtn); buttonPanel.add(cancelBtn);

		StringBuilder costDesc = new StringBuilder();
		boolean f = true;
		for (Map.Entry<String, Integer> en : costByElem.entrySet()) {
			if (!f) costDesc.append(" + ");
			costDesc.append(en.getValue()).append(" ").append(en.getKey()).append(" CP"); f = false;
		}
		if (genericNeeded > 0) { if (!f) costDesc.append(" + "); costDesc.append((int) genericNeeded).append(" any CP"); }
		JLabel titleLabel = new JLabel(
				"Priming cost for: " + card.name() + "  (" + (costDesc.length() > 0 ? costDesc : "free") + ")",
				SwingConstants.CENTER);
		titleLabel.setFont(FontLoader.loadPixelFont(11));

		JPanel topPanel = new JPanel(new BorderLayout(0, 4));
		topPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
		topPanel.add(titleLabel, BorderLayout.NORTH); topPanel.add(cpLabel, BorderLayout.CENTER);

		JPanel mainPanel = new JPanel(new BorderLayout(0, 4));
		mainPanel.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
		mainPanel.add(new JScrollPane(centerPanel), BorderLayout.CENTER);
		mainPanel.add(buttonPanel, BorderLayout.SOUTH);

		dlg.getContentPane().setLayout(new BorderLayout());
		dlg.getContentPane().add(topPanel, BorderLayout.NORTH);
		dlg.getContentPane().add(mainPanel, BorderLayout.CENTER);
		dlg.pack(); dlg.setLocationRelativeTo(mw.frame); dlg.setVisible(true);
	}

	/**
	 * What a local Priming has to tell the opponent once it is settled: the payment, as indices
	 * into the hand and Backup row as they stood before it was taken, and the deck as it stood
	 * before the search, which the chosen card's position and the new order are read against.
	 */
	private record LocalPriming(List<Integer> discards, List<Integer> backups, Map<Integer, String> backupBreaks,
			List<CardData> deckBefore) {}

	/**
	 * Pays the Priming cost, searches the main deck for the target card, and if
	 * found places it as the top card of the primed forward.  The deck is shuffled
	 * after the search regardless of whether the card was found.
	 *
	 * @param backupBreaks Backups put into the Break Zone for CP (Sherlotta 8-053H), slot to the Element each makes
	 */
	void executePriming(CardData card, int slotIdx, List<Integer> discardIndices,
			List<Integer> backupDullIndices, Map<Integer, String> backupBreaks) {
		LocalPriming sent = new LocalPriming(List.copyOf(discardIndices), List.copyOf(backupDullIndices),
				Map.copyOf(backupBreaks), new ArrayList<>(mw.gameState.getP1MainDeck()));
		// Until the opponent is told of the Priming: the choice of a printing below holds the board in a dialog.
		mw.payingForPlay(true);
		payPrimingCost(true, card, discardIndices, backupDullIndices, backupBreaks);

		// Search deck — find all versions of the target card.  Multiple copies of the same
		// printing are one choice, not several, so only distinct versions reach the dialog, and
		// only those that could arrive without breaking the uniqueness rule. Should the board have
		// moved since the option was offered so that none can, every version is offered as before
		// and the rule process settles it on arrival.
		List<CardData> versions = deckVersions(card.primingTarget(), true);
		List<CardData> primable = primableVersions(versions, true);
		List<CardData> matches  = primable.isEmpty() ? versions : primable;

		if (matches.size() <= 1) {
			finishLocalPriming(card, slotIdx, matches.isEmpty() ? null : matches.get(0), sent);
		} else {
			// Multiple printings found — let the player choose; the dialog finishes the Priming
			showPrimingVersionSelectDialog(matches, card, slotIdx, sent);
		}
	}

	/**
	 * Pays {@code card}'s Priming cost for {@code isP1}: dulls the Backups, breaks those broken for CP,
	 * discards the hand cards for CP, and spends and clears the bank. The same for both seats, so the
	 * opponent's client pays a replicated Priming exactly as the player who chose it did.
	 */
	private void payPrimingCost(boolean isP1, CardData card, List<Integer> discardIndices,
			List<Integer> backupDullIndices, Map<Integer, String> backupBreaks) {
		// Re-read rather than passed in from the dialog: the discount is a board condition, and the
		// board can have moved between the dialog opening and the payment being confirmed.
		List<String> rawCost = mw.effectivePrimingCost(card, isP1);
		LinkedHashMap<String, Integer> costByElem = new LinkedHashMap<>();
		for (String e : rawCost) if (!e.isEmpty()) costByElem.merge(e, 1, Integer::sum);
		String[] elems = costByElem.keySet().toArray(String[]::new);
		CardData[]     backupCards  = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
		CardState[]    backupStates = isP1 ? mw.p1BackupStates : mw.p2BackupStates;
		List<CardData> hand         = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();

		boolean alreadyPaying = mw.payingForPlay(true);
		for (int bi : backupDullIndices) {
			backupStates[bi] = CardState.DULL;
			if (isP1) mw.animateDullBackup(bi, true); else mw.animateDullP2Backup(bi, true);
			String cpElem = matchesAnyElement(backupCards[bi], elems)
					? contributingElement(backupCards[bi], elems) : (elems.length > 0 ? elems[0] : "");
			if (!cpElem.isEmpty()) mw.addCp(isP1, cpElem, 1);
		}
		// After the dulls, so a Backup paying both ways is still on the field for its own.
		Set<String> toClear = new LinkedHashSet<>(Arrays.asList(elems));
		toClear.addAll(mw.breakBackupsForCp(isP1, backupBreaks).keySet());
		List<Integer> discardOrder = new ArrayList<>(discardIndices);
		discardOrder.sort(Collections.reverseOrder());
		for (int di : discardOrder) {
			CardData discarded = hand.get(di);
			String cpElem = matchesAnyElement(discarded, elems)
					? contributingElement(discarded, elems) : (elems.length > 0 ? elems[0] : "");
			if (!cpElem.isEmpty()) mw.addCp(isP1, cpElem, 2);
			mw.playerBreakFromHand(isP1, di);
		}
		for (String e : toClear) { mw.spendCp(isP1, e, mw.cpForElement(isP1, e)); mw.clearCp(isP1, e); }
		mw.payingForPlay(alreadyPaying);
	}

	/**
	 * Takes {@code chosen} out of the deck (when the search found one), shuffles, tells the
	 * opponent, and tops the primed Forward with it.
	 *
	 * <p>Sent before the card is placed, so the opponent holds the Priming before any trigger it
	 * sets off asks them anything. The shuffle draws from this deck's shared stream, so the
	 * opponent's replay comes out the same; the new order goes along so they can check that.
	 */
	private void finishLocalPriming(CardData card, int slotIdx, CardData chosen, LocalPriming sent) {
		mw.payingForPlay(false);
		if (chosen != null) mw.gameState.removeFromP1MainDeck(chosen);
		mw.shuffleDeck(true);
		mw.sendToOpponent(RemoteOpponent.primeAction(card, slotIdx, sent.discards(), sent.backups(),
				sent.backupBreaks(), sent.deckBefore(), new ArrayList<>(mw.gameState.getP1MainDeck())));
		mw.putPaymentTriggersOnStack();
		if (chosen != null) applyPrimedCard(chosen, card, slotIdx, true);
		else mw.logEntry("Priming: \"" + card.primingTarget() + "\" not found in deck — no card placed");
		mw.refreshP1HandLabel();
		mw.refreshP1BreakLabel();
		mw.showStackWindowAfterPayment();
	}

	/**
	 * The opponent's Priming, replayed from their PRIME action: the same payment, the same card
	 * out of the deck, the same shuffle, and {@code chosen} (null when their search found nothing)
	 * on top of their Forward in {@code slotIdx}. {@link RemoteOpponent} has already checked that
	 * every index fits this board.
	 *
	 * <p>The deck is shuffled here from its own stream rather than simply set to the order they
	 * sent: the shuffle is what keeps this client's stream for their deck level with theirs, so
	 * the next search shuffles the same way on both sides. {@code sentDeckOrder} is then the
	 * check — a different order means the two copies had already drifted apart.
	 */
	void executeRemotePriming(CardData card, int slotIdx, List<Integer> discardIndices, List<Integer> backupDullIndices,
			Map<Integer, String> backupBreaks, CardData chosen, List<CardData> sentDeckOrder) {
		payPrimingCost(false, card, new ArrayList<>(discardIndices), new ArrayList<>(backupDullIndices), backupBreaks);
		java.util.Deque<CardData> deck = mw.gameState.getP2MainDeck();
		if (chosen != null) deck.removeIf(c -> c == chosen);
		mw.shuffleDeck(false);
		List<CardData> shuffled = new ArrayList<>(deck);
		boolean same = shuffled.size() == sentDeckOrder.size();
		for (int i = 0; same && i < shuffled.size(); i++) same = shuffled.get(i) == sentDeckOrder.get(i);
		if (!same) {
			mw.reportDesync("opponent's deck after Priming is in a different order here");
			deck.clear();
			deck.addAll(sentDeckOrder);
			mw.refreshP2DeckLabel();
		}
		mw.putPaymentTriggersOnStack();
		if (chosen != null) applyPrimedCard(chosen, card, slotIdx, false);
		else mw.logEntry("[P2] Priming: \"" + card.primingTarget() + "\" not found in deck — no card placed");
		mw.refreshP2HandCountLabel();
		mw.refreshP2BreakLabel();
		mw.showStackWindowAfterPayment();
	}

	/**
	 * The CPU's Priming of its Forward in {@code slotIdx} into {@code chosen}, a card in its deck: the payment,
	 * the search and the shuffle, and {@code chosen} on top.
	 */
	void executeCpuPriming(CardData card, int slotIdx, List<Integer> discardIndices, List<Integer> backupDullIndices,
			Map<Integer, String> backupBreaks, CardData chosen) {
		payPrimingCost(false, card, new ArrayList<>(discardIndices), new ArrayList<>(backupDullIndices), backupBreaks);
		mw.gameState.getP2MainDeck().removeIf(c -> c == chosen);
		mw.shuffleDeck(false);
		mw.refreshP2DeckLabel();
		mw.putPaymentTriggersOnStack();
		applyPrimedCard(chosen, card, slotIdx, false);
		mw.refreshP2HandCountLabel();
		mw.refreshP2BreakLabel();
		mw.showStackWindowAfterPayment();
	}

	/**
	 * Places {@code chosen} as the primed top card on {@code isP1}'s {@code slotIdx}, logs the action,
	 * and burns the Forward into it on screen. The Priming's auto abilities fire once the flames have
	 * cleared — at once when the board is not on screen — so their popups land on the primed card.
	 */
	void applyPrimedCard(CardData chosen, CardData primingCard, int slotIdx, boolean isP1) {
		CardData base = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(slotIdx);
		mw.stackPrimed(isP1, slotIdx, chosen);
		mw.logEntry((isP1 ? "" : "[P2] ") + "Primed: \"" + primingCard.name() + "\" topped with \"" + chosen.name() + "\"");
		mw.fieldEntryAnimator.primeWithAnim(base, chosen, isP1, () -> {
			mw.autoAbilityTriggers.triggerAutoAbilitiesForPrimedInto(primingCard, chosen, isP1);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(primingCard, isP1);
		});
	}

	/**
	 * Shows a modal dialog letting the player pick which version of the priming
	 * target to pull from the deck when multiple printings are present.
	 * Clicking one is the only way out of it.
	 */
	private void showPrimingVersionSelectDialog(List<CardData> matches, CardData primingCard, int slotIdx,
			LocalPriming sent) {
		JDialog dlg = new JDialog(mw.frame,
				"Choose version: " + primingCard.primingTarget() + " (" + matches.size() + " found)", true);
		dlg.setResizable(false);
		CloseButton.remove(dlg);

		// Holds the picked version.
		CardData[] picked = { matches.get(0) };

		List<Component> cells = new ArrayList<>(matches.size());

		for (CardData candidate : matches) {
			JPanel wrapper = new JPanel(new BorderLayout(0, 4));

			JLabel lbl = new JLabel("...", SwingConstants.CENTER);
			lbl.setPreferredSize(new Dimension(CARD_W, CARD_H));
			lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
			lbl.setOpaque(true);
			lbl.setBackground(Color.DARK_GRAY);
			lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY, 2));
			lbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

			lbl.addMouseListener(new MouseAdapter() {
				@Override public void mouseEntered(MouseEvent e) {
					if (lbl.getIcon() != null) mw.showZoomAt(candidate.imageUrl());
					lbl.setBorder(MainWindow.createCardGlowBorder(Color.YELLOW));
				}
				@Override public void mouseExited(MouseEvent e) {
					mw.hideZoom();
					lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY, 1));
				}
				@Override public void mousePressed(MouseEvent e) {
					picked[0] = candidate;
					dlg.dispose();
				}
			});

			new SwingWorker<ImageIcon, Void>() {
				@Override protected ImageIcon doInBackground() throws Exception {
					Image img = ImageCache.load(candidate.imageUrl());
					return img == null ? null
							: CardAnimation.cardIcon(img, CARD_W, CARD_H);
				}
				@Override protected void done() {
					try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
					catch (InterruptedException | ExecutionException ignored) {}
				}
			}.execute();

			JLabel nameLabel = new CardCaption(candidate.name());

			wrapper.add(lbl, BorderLayout.CENTER);
			wrapper.add(nameLabel, BorderLayout.SOUTH);
			cells.add(wrapper);
		}

		JLabel hint = new JLabel("Click a card to select it", SwingConstants.CENTER);
		hint.setFont(FontLoader.loadPixelFont(9));

		dlg.getContentPane().setLayout(new BorderLayout(0, 6));
		dlg.getContentPane().add(CardGridPane.of(cells), BorderLayout.CENTER);
		dlg.getContentPane().add(hint, BorderLayout.SOUTH);
		dlg.pack();
		dlg.setLocationRelativeTo(mw.frame);
		dlg.setVisible(true); // blocks until a card is clicked (dlg.dispose())

		// Execution resumes here after dialog closes
		finishLocalPriming(primingCard, slotIdx, picked[0], sent);
	}
}
