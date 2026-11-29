package shufflingway.graphics;

import java.awt.image.BufferedImage;

import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JLabel;

public class GrayscaleLabel extends JLabel {
	private String url;

	public GrayscaleLabel(String text) { super(text); }

	public void setUrl(String u) { this.url = u; }
	public String getUrl()       { return url; }

	@Override
	public void setIcon(Icon icon) {
		if (icon instanceof ImageIcon imageIcon) {
			// A canvas at the screen's resolution is greyed as it is; anything else at the icon's size.
			BufferedImage buf = HiDpiCanvas.bufferOf(imageIcon.getImage()) instanceof HiDpiCanvas c ? c : null;
			if (buf == null) {
				buf = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
				buf.getGraphics().drawImage(imageIcon.getImage(), 0, 0, null);
			}
			super.setIcon(new ImageIcon(HiDpiCanvas.display(CardAnimation.greyscale(buf))));
		} else {
			super.setIcon(icon);
		}
	}
}
