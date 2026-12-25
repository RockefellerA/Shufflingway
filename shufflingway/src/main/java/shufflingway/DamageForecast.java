package shufflingway;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * What an effect that chooses a Forward would deal it as the board stands, whichever way its text comes by the
 * number — so much for each Backup, its source's power, more under a condition. Read off the parser that will
 * resolve it, run on a board it cannot touch, so there is no second reading of the text to keep in step.
 *
 * <p>Fails closed, as {@link ChoiceRehearsal} does: a question it cannot answer before the effect resolves (an offer
 * to pay for more, a card yet to be revealed) leaves the forecast unmade.
 */
final class DamageForecast {

	private DamageForecast() {}

	/** The damage a Forward would be dealt, {@link #BROKEN} where it is broken outright, and the power it would lose. */
	record Hit(int damage, int powerLost) {}

	/** More damage than any Forward outlasts. */
	static final int BROKEN = 1_000_000;

	/** Questions about the board beyond those {@link ChoiceRehearsal#PASSED_ON} passes on. */
	private static final Set<String> COUNTS = Set.of("countP1FieldCards", "countP2FieldCards", "countP1BreakZoneCards",
			"countP2BreakZoneCards", "countP1BreakZoneCardsByType", "countP2BreakZoneCardsByType", "countP1BreakZoneCardsOfCategory",
			"countP2BreakZoneCardsOfCategory", "countP1BreakZoneMatching", "countP2BreakZoneMatching", "countP1RfgCards", "countP2RfgCards",
			"countP1PutFromFieldToBzThisTurn", "countP2PutFromFieldToBzThisTurn", "countSelfFieldCardsExcluding",
			"countOppFieldCardsWithCondition", "getCounters", "opponentHandSize", "yourHandSize", "p1DamageCount", "p2DamageCount",
			"selfCardsCastThisTurn", "countCardsNamedCastThisTurn", "selfSummonCastThisTurn", "selfReceivedDamageThisTurn",
			"selfForwardCount", "opponentForwardCount", "crystalCount", "opponentCrystalCount");

	/** Questions about what the cost took, which has yet to be paid. */
	private static final Set<String> AFTER_THE_COST = Set.of("lastRemovedFromGameCardCost", "cardsRemovedByThisAbilitysCost");

	/** What {@link GameContext#countSelfBreakZoneMatching} is asked for a count of every card there. */
	private static final List<Object> EVERY_CARD = Arrays.asList(true, true, true, true, null, -1);

	/** Ends the run where the effect asks what cannot be answered yet. */
	private static final class Unforeseen extends RuntimeException {
		Unforeseen(String what) { super(what, null, false, false); }
	}

	/**
	 * What {@code effect}, read off an ability of {@code ctx}'s player, deals the card at {@code target} where that is the one
	 * card it chooses, {@code discarded} having been discarded for its cost ({@code null}: none was). {@code null}
	 * where that cannot be told, or the effect makes more choices than one. {@code target} may be the slot a card not yet on
	 * the field would take, and what the effect asks about the card there cannot be told either.
	 */
	static Hit on(ForwardTarget target, Consumer<GameContext> effect, GameContext ctx, CardData discarded) {
		return on(target, effect, ctx, discarded, 0);
	}

	/** {@link #on}, the cost having put {@code milled} cards off the player's deck into the Break Zone as well (22-075H Edea). */
	static Hit on(ForwardTarget target, Consumer<GameContext> effect, GameContext ctx, CardData discarded, int milled) {
		int[] dealt = new int[3];
		GameContext board = (GameContext) Proxy.newProxyInstance(GameContext.class.getClassLoader(),
				new Class<?>[] { GameContext.class }, (proxy, method, args) -> {
			String name = method.getName();
			switch (name) {
				case "equals"   -> { return proxy == args[0]; }
				case "hashCode" -> { return System.identityHashCode(proxy); }
				case "toString" -> { return "DamageForecast"; }
				case "consumeRfgInsteadOfBzMark" -> { return false; }
				case "consumePreloadedTargets", "consumeEffectOnFieldToBzMark" -> { return null; }
				case "lastChosenTargets" -> { return dealt[2] == 0 ? List.of() : List.of(target); }
				case "selectCharacters", "selectCharactersEitherSpec" -> {
					if (dealt[2]++ > 0) throw new Unforeseen("a second choice");
					return List.of(target);
				}
				case "damageTarget", "damageTargetUnreduced" -> {
					if (target.equals(args[0])) dealt[0] += (int) args[1];
					return null;
				}
				case "breakTarget" -> {
					if (target.equals(args[0])) dealt[0] = BROKEN;
					return null;
				}
				case "reduceTarget" -> {
					if (target.equals(args[0])) dealt[1] += (int) args[1];
					return null;
				}
				case "lastKnownCounters" -> { return ctx.getCounters((CardData) args[0], (String) args[1]); }
				case "lastDiscardedCostCard" -> { return discarded; }
				case "lastDiscardedCostCardElements" -> { return discarded == null ? List.of() : List.of(discarded.elements()); }
				case "lastDiscardedCostCardIsSummon" -> { return discarded != null && discarded.isSummon(); }
				default -> {
					if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
					if (method.getReturnType() == void.class) return null;
					if (AFTER_THE_COST.contains(name) || !ChoiceRehearsal.PASSED_ON.contains(name) && !COUNTS.contains(name))
						throw new Unforeseen(name);
					try {
						Object told = method.invoke(ctx, args);
						return milled > 0 && EVERY_CARD.equals(args == null ? null : Arrays.asList(args))
								&& name.equals(ctx.isP1() ? "countP1BreakZoneMatching" : "countP2BreakZoneMatching") ? (Integer) told + milled : told;
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				}
			}
		});
		try {
			effect.accept(board);
		} catch (Unforeseen | IndexOutOfBoundsException e) {
			return null;
		}
		return new Hit(dealt[0], dealt[1]);
	}
}
