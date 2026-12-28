package shufflingway.graphics;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;

import shufflingway.AppSettings;

/** The back shown on face-down cards: the one the player uploaded in Preferences, or the default. */
public final class CardBack {

	private CardBack() {}

	/** The card back in use, at its own size. An uploaded one that is missing or unreadable gives the default. */
	public static Image load() {
		String customPath = AppSettings.getCustomCardbackPath();
		if (!customPath.isEmpty()) {
			File f = new File(customPath);
			if (f.exists()) {
				try {
					BufferedImage img = ImageIO.read(f);
					if (img != null) return img;
					System.err.println("Failed to decode custom cardback (unsupported format?): " + customPath);
				} catch (IOException e) {
					System.err.println("Error loading custom cardback: " + customPath + " — " + e.getMessage());
				}
			} else {
				System.err.println("Custom cardback file not found: " + customPath);
			}
		}
		return new ImageIcon(CardBack.class.getResource("/cardback/default.jpg")).getImage();
	}
}
