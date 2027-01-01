package shufflingway.graphics;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import javax.swing.JPanel;
import javax.swing.UIManager;

public class GradientPanel extends JPanel {
	private Color          gradientColor;
	private final boolean  colorAtTop;

	public GradientPanel(boolean colorAtTop) {
		this.colorAtTop = colorAtTop;
	}

	public void setGradientColor(Color c) {
		this.gradientColor = c;
		repaint();
	}

	private BlueShade blue;

	/** The blue of the field this is part of, making it a slice of {@link BlueGradient}, or {@code null} for none. */
	public void setBlue(BlueShade blue) {
		if (blue == this.blue) return;
		this.blue = blue;
		repaint();
	}

	private PriorityGlow glow;

	/** The priority glow, painted over this backdrop and under everything on it. */
	public void setGlow(PriorityGlow glow) {
		this.glow = glow;
		glow.addPainter(this);
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		if (blue != null) {
			BlueGradient.paint(g, this, blue);
			if (glow != null) glow.paint(this, g);
			return;
		}
		Color base   = UIManager.getColor("Panel.background");
		Color top    = colorAtTop && gradientColor != null ? gradientColor : base;
		Color bottom = !colorAtTop && gradientColor != null ? gradientColor : base;
		Graphics2D g2d = (Graphics2D) g.create();
		g2d.setPaint(new GradientPaint(0, 0, top, 0, getHeight(), bottom));
		g2d.fillRect(0, 0, getWidth(), getHeight());
		g2d.dispose();
		if (glow != null) glow.paint(this, g);
	}
}
