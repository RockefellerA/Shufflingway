package shufflingway.graphics;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JViewport;
import javax.swing.UIManager;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.UIResource;

import com.formdev.flatlaf.ui.FlatButtonUI;
import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.ui.FlatListUI;
import com.formdev.flatlaf.ui.FlatMenuBarUI;
import com.formdev.flatlaf.ui.FlatOptionPaneUI;
import com.formdev.flatlaf.ui.FlatPanelUI;
import com.formdev.flatlaf.ui.FlatRootPaneUI;
import com.formdev.flatlaf.ui.FlatScrollPaneUI;
import com.formdev.flatlaf.ui.FlatSplitPaneUI;
import com.formdev.flatlaf.ui.FlatTabbedPaneUI;
import com.formdev.flatlaf.ui.FlatTableHeaderUI;
import com.formdev.flatlaf.ui.FlatTableUI;
import com.formdev.flatlaf.ui.FlatTextPaneUI;
import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.ui.FlatViewportUI;

/**
 * What the Classic Blue and Modern Blue themes add to FlatLaf, which can only fill a component with
 * one colour: FlatLaf's own delegates, filling a component with {@link BlueGradient} where they would
 * have used the theme's background, and the drop shadow a Final Fantasy menu gives its text.
 *
 * <p>A component given a background of its own keeps it. {@link #DEFAULTS} are look-and-feel
 * defaults, so they leave with the theme.
 */
public final class BlueUi {

	private BlueUi() {}

	/** The UI defaults that put the delegates and {@link BlueFrame} in use. */
	public static final Map<String, String> DEFAULTS = Map.ofEntries(
			Map.entry("RootPaneUI",    RootPane.class.getName()),
			Map.entry("PanelUI",       Panel.class.getName()),
			Map.entry("OptionPaneUI",  OptionPane.class.getName()),
			Map.entry("MenuBarUI",     MenuBar.class.getName()),
			Map.entry("TabbedPaneUI",  TabbedPane.class.getName()),
			Map.entry("SplitPaneUI",   SplitPane.class.getName()),
			Map.entry("ScrollPaneUI",  ScrollPane.class.getName()),
			Map.entry("ViewportUI",    Viewport.class.getName()),
			Map.entry("TableUI",       Table.class.getName()),
			Map.entry("TableHeaderUI", TableHeader.class.getName()),
			Map.entry("ListUI",        List.class.getName()),
			Map.entry("TextPaneUI",    TextPane.class.getName()),
			Map.entry("LabelUI",       Label.class.getName()),
			Map.entry("ButtonUI",      Button.class.getName()),
			Map.entry("ScrollPane.border",   BlueFrame.class.getName()),
			Map.entry("TitledBorder.border", BlueFrame.class.getName()));

	/** Whether {@code c} is filled with the theme's background, rather than see-through or its own colour. */
	private static boolean themed(JComponent c) {
		return c.isOpaque() && c.getBackground() instanceof UIResource;
	}

	// =============================================================================================
	// Filled with the gradient
	// =============================================================================================

	/** Filled, though a root pane is see-through, so that a margin round a window's contents is not flat blue. */
	public static final class RootPane extends FlatRootPaneUI {
		public static ComponentUI createUI(JComponent c) { return new RootPane(); }
		@Override public void update(Graphics g, JComponent c) {
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	public static final class Panel extends FlatPanelUI {
		Panel() { super(false); }
		public static ComponentUI createUI(JComponent c) { return new Panel(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	public static final class OptionPane extends FlatOptionPaneUI {
		public static ComponentUI createUI(JComponent c) { return new OptionPane(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	public static final class MenuBar extends FlatMenuBarUI {
		public static ComponentUI createUI(JComponent c) { return new MenuBar(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	public static final class TabbedPane extends FlatTabbedPaneUI {
		public static ComponentUI createUI(JComponent c) { return new TabbedPane(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	/** Filled so that the divider, which shows the split pane behind it, is not a stripe of flat blue. */
	public static final class SplitPane extends FlatSplitPaneUI {
		public static ComponentUI createUI(JComponent c) { return new SplitPane(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	/** Filled so that the corners outside its rounded frame are the gradient's blue. */
	public static final class ScrollPane extends FlatScrollPaneUI {
		public static ComponentUI createUI(JComponent c) { return new ScrollPane(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paint(g, c);
			paint(g, c);
		}
	}

	// =============================================================================================
	// Filled with the deeper blue that small text is written on
	// =============================================================================================

	/**
	 * Redraws all it shows on each scroll. By default a viewport copies what it already shows to its
	 * new place, and the gradient, which stays put as the contents move, would be dragged along.
	 */
	public static final class Viewport extends FlatViewportUI {
		private int scrollMode;

		public static ComponentUI createUI(JComponent c) { return new Viewport(); }

		@Override public void installUI(JComponent c) {
			super.installUI(c);
			scrollMode = ((JViewport) c).getScrollMode();
			((JViewport) c).setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
		}

		@Override public void uninstallUI(JComponent c) {
			((JViewport) c).setScrollMode(scrollMode);
			super.uninstallUI(c);
		}

		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paintWell(g, c);
			paint(g, c);
		}
	}

	public static final class Table extends FlatTableUI {
		public static ComponentUI createUI(JComponent c) { return new Table(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paintWell(g, c);
			paint(g, c);
		}
	}

	public static final class TableHeader extends FlatTableHeaderUI {
		public static ComponentUI createUI(JComponent c) { return new TableHeader(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paintWell(g, c);
			paint(g, c);
		}
	}

	public static final class List extends FlatListUI {
		public static ComponentUI createUI(JComponent c) { return new List(); }
		@Override public void update(Graphics g, JComponent c) {
			if (!themed(c)) { super.update(g, c); return; }
			BlueGradient.paintWell(g, c);
			paint(g, c);
		}
	}

	/** The game log sets the theme's text background itself, as a colour that is no {@code UIResource}. */
	public static final class TextPane extends FlatTextPaneUI {
		public static ComponentUI createUI(JComponent c) { return new TextPane(); }
		@Override protected void paintBackground(Graphics g) {
			Color own = getComponent().getBackground();
			Color theme = UIManager.getColor("TextArea.background");
			if (own instanceof UIResource || theme != null && own != null && own.getRGB() == theme.getRGB())
				BlueGradient.paintWell(g, getComponent());
			else super.paintBackground(g);
		}
	}

	// =============================================================================================
	// Text with a drop shadow
	// =============================================================================================

	private static final Color SHADOW = new Color(0, 0, 0, 200);

	/** Whether text in {@code c} is light enough to cast a shadow: under dark text one only blurs it. */
	private static boolean castsShadow(Color c) {
		return c != null && c.getRed() + c.getGreen() + c.getBlue() > 300;
	}

	public static final class Label extends FlatLabelUI {
		Label() { super(false); }
		public static ComponentUI createUI(JComponent c) { return new Label(); }
		@Override protected void paintEnabledText(JLabel l, Graphics g, String s, int x, int y) {
			if (castsShadow(l.getForeground())) {
				g.setColor(SHADOW);
				FlatUIUtils.drawStringUnderlineCharAt(l, g, s, -1, x + 1, y + 1);
			}
			super.paintEnabledText(l, g, s, x, y);
		}
	}

	public static final class Button extends FlatButtonUI {
		Button() { super(false); }
		public static ComponentUI createUI(JComponent c) { return new Button(); }
		@Override protected void paintText(Graphics g, AbstractButton b, Rectangle r, String s) {
			if (b.isEnabled() && castsShadow(b.getForeground()))
				FlatButtonUI.paintText(g, b, new Rectangle(r.x + 1, r.y + 1, r.width, r.height), s, SHADOW);
			super.paintText(g, b, r, s);
		}
	}
}
