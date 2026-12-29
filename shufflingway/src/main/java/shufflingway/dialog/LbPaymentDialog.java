package shufflingway.dialog;

import shufflingway.*;

import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Image;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import shufflingway.graphics.CardAnimation;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;
import static shufflingway.CpPaymentUtils.contributingElement;
import static shufflingway.CpPaymentUtils.matchesAnyElement;
import static shufflingway.CpPaymentUtils.requiredCpByElement;
import static shufflingway.CpPaymentUtils.requiredCpMet;

/** CP payment dialog for a Limit Break card play. */
public class LbPaymentDialog {

    private final JFrame         owner;
    private final CardData       card;
    private final int            cost;
    private final boolean        anyElementCast;
    private final List<CardData> hand;
    private final CardData[]     backupCards;
    private final CardState[]    backupStates;
    private final String[]       backupUrls;
    private final Consumer<String> onZoom;
    private final Runnable         onZoomHide;
    /** Called on Confirm with (discardIndices, backupSlots). */
    /**
     * Called on Confirm with the discards, the Backups to dull, and the Backups to put into the
     * Break Zone for CP mapped to the Element each produces (Sherlotta 8-053H).
     */
    @FunctionalInterface
    public interface ConfirmCallback {
        void accept(List<Integer> discards, List<Integer> backups, Map<Integer, String> breakElements);
    }
    private final ConfirmCallback onConfirm;
    /**
     * Backup slots that may be put into the Break Zone for CP — Sherlotta 8-053H. Each appears in
     * the Backups row a second time, captioned "Break".
     */
    private final Map<Integer, Integer> breakForCpSlots;
    /** Every Element a Backup can produce CP of here; see {@code MainWindow.cpElementsOf}. */
    private final Function<CardData, List<String>> cpElements;
    private final java.util.Set<String> ldDiscardGrants;

    /**
     * @param cost what the cast costs now, with every reduction and increase applied (see
     *     {@code MainWindow.effectiveCastCost})
     * @param anyElementCast whether CP of any Element pays for it, as for a Light/Dark card (see
     *     {@code MainWindow.isAnyElementCast})
     * @param ldDiscardGrants Light/Dark elements the player may discard from hand for CP via a
     *     field grant (see {@code MainWindow.lightDarkDiscardGrants}); empty when none apply.
     * @param breakForCpSlots backup slots that may be broken for CP, mapped to how much each
     *     produces (Sherlotta 8-053H); empty when none apply
     * @param cpElements every Element a Backup can produce CP of here (see
     *     {@code MainWindow.cpElementsOf})
     */
    public LbPaymentDialog(JFrame owner, CardData card, int cost, boolean anyElementCast,
            List<CardData> hand, CardData[] backupCards, CardState[] backupStates,
            String[] backupUrls, Consumer<String> onZoom, Runnable onZoomHide,
            java.util.Set<String> ldDiscardGrants,
            ConfirmCallback onConfirm, Map<Integer, Integer> breakForCpSlots,
            Function<CardData, List<String>> cpElements) {
        this.cpElements = cpElements;
        this.breakForCpSlots = breakForCpSlots == null ? Map.of() : breakForCpSlots;
        this.owner        = owner;
        this.card         = card;
        this.cost         = cost;
        this.anyElementCast = anyElementCast;
        this.hand         = hand;
        this.backupCards  = backupCards;
        this.backupStates = backupStates;
        this.backupUrls   = backupUrls;
        this.onZoom       = onZoom;
        this.onZoomHide   = onZoomHide;
        this.ldDiscardGrants = ldDiscardGrants;
        this.onConfirm    = onConfirm;
    }

    public void show() {
        JDialog dlg = new JDialog(owner, "Pay CP for LB: " + card.name(), true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        String   elem  = card.element();
        String[] elems = card.elements();
        boolean  isLD  = card.isLightOrDark() || anyElementCast;

        Map<String, Integer> bankCpByElem = new LinkedHashMap<>();
        if (isLD) bankCpByElem.put(elem, 0);
        else      for (String e : elems) bankCpByElem.put(e, 0);

        List<Integer> selectedBackups  = new ArrayList<>();
        List<Integer> selectedDiscards = new ArrayList<>();

        List<Integer> eligibleBackupSlots = new ArrayList<>();
        for (int i = 0; i < backupCards.length; i++) {
            if (backupCards[i] != null && backupStates[i] == CardState.ACTIVE)
                eligibleBackupSlots.add(i);
        }

        // 1 CP of each of the card's Elements; a Light/Dark card owes none in particular, nor does one
        // that CP of any Element pays for.
        Map<String, Integer> costByElem = isLD ? new LinkedHashMap<>() : requiredCpByElement(elems, null);
        CpPaymentBar cpBar = new CpPaymentBar(cost, costByElem);
        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setName(StandardPaymentDialog.CONFIRM);
        confirmBtn.setFont(FontLoader.loadPixelFont(11));

        List<JLabel>  backupLbls  = new ArrayList<>();
        List<Integer> backupSlots = new ArrayList<>();
        List<JLabel>  discardLbls = new ArrayList<>();
        List<Integer> discardIdxs = new ArrayList<>();
        boolean[] canAddDiscard   = {false};

        BreakForCpEntries breaks = new BreakForCpEntries(breakForCpSlots, backupCards, backupUrls,
                onZoom, onZoomHide);

        Runnable updateAll = () -> {
            Map<String, Integer> cpByElem = new LinkedHashMap<>(bankCpByElem);
            int extraCp = 0;
            // The Element each source's CP is drawn in on the gauge; the accounting is unaffected.
            List<CpPaymentBar.Contribution> paid = new ArrayList<>();
            // Each source pays whichever of its Elements is still most short. Sources that can pay
            // only one of the card's Elements go first, so a Fire/Ice card is left to cover Ice
            // after a Fire-only card has covered Fire.
            List<Integer> sortedBackups = new ArrayList<>(selectedBackups);
            if (!isLD) sortedBackups.sort(Comparator.comparingInt(s -> matchingElementCount(cpElements.apply(backupCards[s])::contains, elems)));
            for (int slot : sortedBackups) {
                String produced = backupCards[slot].element();
                Predicate<String> makes = cpElements.apply(backupCards[slot])::contains;
                if (isLD)
                    cpByElem.merge(elem, 1, Integer::sum);
                else if (matchesAnyElement(makes, elems)) {
                    produced = contributingElement(makes, elems, cpByElem, costByElem);
                    cpByElem.merge(produced, 1, Integer::sum);
                } else
                    extraCp++;
                paid.add(new CpPaymentBar.Contribution("b" + slot, produced, 1));
            }
            List<Integer> sortedDiscards = new ArrayList<>(selectedDiscards);
            if (!isLD) sortedDiscards.sort(Comparator.comparingInt(i -> matchingElementCount(hand.get(i)::containsElement, elems)));
            for (int idx : sortedDiscards) {
                String produced = hand.get(idx).element();
                if (isLD)
                    cpByElem.merge(elem, 2, Integer::sum);
                else if (matchesAnyElement(hand.get(idx), elems)) {
                    produced = contributingElement(hand.get(idx), elems, cpByElem, costByElem);
                    cpByElem.merge(produced, 2, Integer::sum);
                } else
                    extraCp += 2;
                paid.add(new CpPaymentBar.Contribution("d" + idx, produced, 2));
            }
            extraCp += breaks.contribute(cpByElem, isLD ? elem : null);
            breaks.forEachChoice((slot, picked, amount) ->
                    paid.add(new CpPaymentBar.Contribution("x" + slot, picked, amount)));
            breaks.refresh();
            int total       = cpByElem.values().stream().mapToInt(Integer::intValue).sum() + extraCp;
            // Any amount of CP may be produced when paying a cost; excess beyond the cost is wasted.
            boolean canAddBkp = true;
            canAddDiscard[0]  = true;
            boolean allElems  = isLD || requiredCpMet(cpByElem, costByElem);
            confirmBtn.setEnabled(total >= cost && allElems);
            cpBar.update(paid, total >= cost && allElems);
            if (elems.length == 1) {
                cpBar.setToolTipText("CP: " + total + " / " + cost + "  (" + elem + ")");
            } else {
                StringBuilder sb = new StringBuilder("CP: " + total + " / " + cost + "  (");
                boolean first = true;
                for (Map.Entry<String, Integer> e : cpByElem.entrySet()) {
                    if (!first) sb.append(", ");
                    sb.append(e.getKey()).append(": ").append(e.getValue());
                    first = false;
                }
                cpBar.setToolTipText(sb.append(")").toString());
            }
            for (int i = 0; i < backupLbls.size(); i++) {
                JLabel lbl = backupLbls.get(i); boolean sel = selectedBackups.contains(backupSlots.get(i));
                lbl.putClientProperty(StandardPaymentDialog.CHOSEN, sel);
                lbl.setBorder(sel ? CardAnimation.createCardGlowBorder(Color.YELLOW)
                        : BorderFactory.createLineBorder(canAddBkp ? Color.GRAY : new Color(80, 80, 80), 1));
                lbl.setBackground(sel || canAddBkp ? Color.DARK_GRAY : new Color(50, 50, 50));
                lbl.setCursor(sel || canAddBkp ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            }
            for (int i = 0; i < discardLbls.size(); i++) {
                JLabel lbl = discardLbls.get(i); boolean sel = selectedDiscards.contains(discardIdxs.get(i));
                lbl.putClientProperty(StandardPaymentDialog.CHOSEN, sel);
                lbl.setBorder(sel ? CardAnimation.createCardGlowBorder(Color.YELLOW)
                        : BorderFactory.createLineBorder(canAddDiscard[0] ? Color.GRAY : new Color(80, 80, 80), 1));
                lbl.setBackground(sel || canAddDiscard[0] ? Color.DARK_GRAY : new Color(50, 50, 50));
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
                JLabel lbl = makeCardLabel();
                lbl.setName(StandardPaymentDialog.backupPart(slot));
                final String url = backupUrls[slot];
                lbl.addMouseListener(new MouseAdapter() {
                    @Override public void mousePressed(MouseEvent e) {
                        if (!selectedBackups.remove(Integer.valueOf(slot)))
                            selectedBackups.add(slot);
                        updateAll.run();
                    }
                    @Override public void mouseEntered(MouseEvent e) { if (lbl.getIcon() != null) onZoom.accept(url); }
                    @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
                });
                loadCardImage(lbl, url);
                backupLbls.add(lbl); backupSlots.add(slot); bp.add(lbl);
            }
            breaks.addTo(bp, updateAll);
            centerPanel.add(hdr); centerPanel.add(bp);
        }

        JLabel discHdr = new JLabel("Hand — discard for 2 CP each:");
        discHdr.setFont(FontLoader.loadPixelFont(9)); discHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel dp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); dp.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (int i = 0; i < hand.size(); i++) {
            final int hi = i; CardData hc = hand.get(i);
            boolean payable = CpPaymentUtils.canDiscardForCp(hc, ldDiscardGrants);
            JLabel lbl = makeCardLabel();
            lbl.setName(StandardPaymentDialog.discardPart(hi));
            lbl.setBackground(payable ? Color.DARK_GRAY : new Color(50, 50, 50));
            lbl.setBorder(BorderFactory.createLineBorder(payable ? Color.GRAY : new Color(80, 80, 80), 1));
            lbl.setCursor(payable ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            final String imgUrl = hc.imageUrl();
            if (payable) {
                lbl.addMouseListener(new MouseAdapter() {
                    @Override public void mousePressed(MouseEvent e) {
                        if (!selectedDiscards.remove(Integer.valueOf(hi)) && canAddDiscard[0])
                            selectedDiscards.add(hi);
                        updateAll.run();
                    }
                    @Override public void mouseEntered(MouseEvent e) { if (lbl.getIcon() != null) onZoom.accept(imgUrl); }
                    @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
                });
                discardLbls.add(lbl); discardIdxs.add(hi);
            } else {
                lbl.addMouseListener(new MouseAdapter() {
                    @Override public void mouseEntered(MouseEvent e) { if (lbl.getIcon() != null) onZoom.accept(imgUrl); }
                    @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
                });
            }
            loadCardImageMaybeGrey(lbl, imgUrl, !payable);
            dp.add(lbl);
        }
        centerPanel.add(discHdr); centerPanel.add(dp);

        JLabel hint = new JLabel(
                "<html><center>Backups: dull for 1 CP. Hand cards ("
                + CpPaymentUtils.discardEligibility(elem, isLD, false, ldDiscardGrants)
                + "): discard for 2 CP.</center></html>",
                SwingConstants.CENTER);
        hint.setFont(FontLoader.loadPixelFont(9));

        JButton cancelBtn = new JButton("Cancel");
        cancelBtn.setFont(FontLoader.loadPixelFont(11));
        cancelBtn.addActionListener(e -> { onZoomHide.run(); dlg.dispose(); });
        confirmBtn.addActionListener(e -> {
            dlg.dispose();
            onConfirm.accept(new ArrayList<>(selectedDiscards), new ArrayList<>(selectedBackups),
                    breaks.selection());
        });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        south.add(confirmBtn); south.add(cancelBtn);

        JLabel title = new JLabel(
                "Pay for LB: " + card.name() + "  (Cost " + cost + " " + elem + " CP)",
                SwingConstants.CENTER);
        title.setFont(FontLoader.loadPixelFont(11));

        JPanel topPanel = new JPanel(new java.awt.BorderLayout(0, 4));
        topPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        topPanel.add(title,   java.awt.BorderLayout.NORTH);
        topPanel.add(cpBar,   java.awt.BorderLayout.CENTER);
        topPanel.add(hint,    java.awt.BorderLayout.SOUTH);

        JPanel mainPanel = new JPanel(new java.awt.BorderLayout(0, 4));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
        mainPanel.add(new JScrollPane(centerPanel), java.awt.BorderLayout.CENTER);
        mainPanel.add(south,                        java.awt.BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new java.awt.BorderLayout());
        dlg.getContentPane().add(topPanel,  java.awt.BorderLayout.NORTH);
        dlg.getContentPane().add(mainPanel, java.awt.BorderLayout.CENTER);
        dlg.pack(); dlg.setLocationRelativeTo(owner); dlg.setVisible(true);
    }

    /** How many of {@code elems} {@code source} can pay. */
    private static int matchingElementCount(Predicate<String> makes, String[] elems) {
        int n = 0;
        for (String e : elems) if (makes.test(e)) n++;
        return n;
    }

    private static JLabel makeCardLabel() {
        JLabel lbl = new JLabel("...", SwingConstants.CENTER);
        lbl.setPreferredSize(new Dimension(CARD_W, CARD_H));
        lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
        lbl.setOpaque(true);
        lbl.setBackground(Color.DARK_GRAY);
        lbl.setForeground(Color.WHITE);
        lbl.setFont(FontLoader.loadPixelFont(10));
        lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY, 1));
        lbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return lbl;
    }

    private static void loadCardImage(JLabel lbl, String url) {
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
    }

    private static void loadCardImageMaybeGrey(JLabel lbl, String url, boolean grey) {
        new SwingWorker<ImageIcon, Void>() {
            @Override protected ImageIcon doInBackground() throws Exception {
                Image img = ImageCache.load(url);
                if (img == null) return null;
                return grey ? CardAnimation.greyCardIcon(img, CARD_W, CARD_H)
                        : CardAnimation.cardIcon(img, CARD_W, CARD_H);
            }
            @Override protected void done() {
                try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
                catch (InterruptedException | ExecutionException ignored) {}
            }
        }.execute();
    }
}
