package shufflingway.graphics;

import java.awt.Color;

import shufflingway.Theme;

/**
 * The two blues a Final Fantasy menu comes in, each from light at the top of a window to dark at the
 * bottom. {@link BlueGradient} paints them. A theme is drawn in one ({@link Theme#blue}), and so is a
 * field ({@link BoardTexture#blue}), each whatever the other is.
 */
public enum BlueShade {

	/** The bright blue of the early games, pale at the top and nearly black at the bottom. */
	CLASSIC(new Color(0x2c, 0x2c, 0x8a)) {
		// Red and green fall together from RED_TOP to nothing by RED_ENDS of the way down, and blue from
		// BLUE_TOP to BLUE_BOTTOM over the whole height.
		private static final double RED_TOP = 0x7a, RED_ENDS = 0.73;
		private static final double BLUE_TOP = 0xd6, BLUE_BOTTOM = 0x31;
		/** How far either side of {@link #RED_ENDS} the bend is spread: a sharp one shows as a line. */
		private static final double BEND = 0.05;
		private static final double WELL_BLUE = 0x3c;

		@Override
		double[] at(double t, boolean well) {
			double red  = RED_TOP / RED_ENDS * BEND * Math.log1p(Math.exp((RED_ENDS - t) / BEND));
			double blue = BLUE_TOP + (BLUE_BOTTOM - BLUE_TOP) * t;
			if (well) {
				red *= 1 - WELL;
				if (blue > WELL_BLUE) blue += (WELL_BLUE - blue) * WELL;
			}
			return new double[] { red, red, blue };
		}
	},

	/** Final Fantasy XIV's softer one: navy, easy to look at for long, with a little azure along the top. */
	MODERN(new Color(0x27, 0x47, 0x7c)) {
		// Red, green and blue each run straight from TOP to BOTTOM over the whole height, with GLOW added
		// along the top edge, which falls to about a third every GLOW_REACH of the height.
		private static final double[] TOP    = { 0x21, 0x44, 0x7f };
		private static final double[] BOTTOM = { 0x10, 0x1d, 0x43 };
		private static final double[] GLOW   = { 0x00, 0x14, 0x30 };
		private static final double GLOW_REACH = 0.08;
		private static final double[] WELL_BLUE = { 0x0a, 0x14, 0x33 };

		@Override
		double[] at(double t, boolean well) {
			double glow = Math.exp(-t / GLOW_REACH);
			double[] c = new double[3];
			for (int i = 0; i < 3; i++) {
				c[i] = TOP[i] + (BOTTOM[i] - TOP[i]) * t + GLOW[i] * glow;
				if (well) c[i] += (WELL_BLUE[i] - c[i]) * WELL;
			}
			return c;
		}
	};

	/** How far of the way toward its own navy a shade is drawn in a well, where small text is written. */
	private static final double WELL = 0.42;

	private final Color tileFace;

	BlueShade(Color tileFace) {
		this.tileFace = tileFace;
	}

	/** An empty Damage Zone tile on a field of this blue. */
	public Color tileFace() {
		return tileFace;
	}

	/** Red, green and blue at {@code t} of the way down, 0 to 1, unrounded; {@code well} for the deeper blue of a well. */
	abstract double[] at(double t, boolean well);

	/**
	 * The blue of the theme in use. {@link #CLASSIC} under a theme that has none, which only a component
	 * not yet restyled since a blue theme was left can ask for.
	 */
	static BlueShade ofTheme() {
		BlueShade blue = Theme.current().blue();
		return blue != null ? blue : CLASSIC;
	}
}
