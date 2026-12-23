package shufflingway;

/**
 * The two sets a "Choose N … and M …" effect has to fill, both of them mandatory — 15-105C Remora's
 * "Choose 1 Forward you control and 1 Forward opponent controls."
 *
 * <p>Produced by {@link ActionResolverChoose#twoSetChoice}. The choice is one choice: with either set
 * short it cannot be made at all, so the Summon or ability cannot be used
 * ({@link MainWindow#summonHasCastTarget}, {@link MainWindow#abilityHasActivationTarget}), and an
 * effect that comes to resolve anyway — an auto ability, an EX Burst — does nothing
 * ({@link GameContext#lacksChoice}). An "up to" set is never one of these: choosing none fills it.
 */
public record TwoSetChoice(TargetSpec first, TargetSpec second) {}
