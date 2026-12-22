package shufflingway;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/**
 * Every collection of per-card state on {@link MainWindow} and {@link PlayerTurnState} makes a choice
 * about rule 7.4 (a card that changes zones is a new card). Either it ends with the card's stay on
 * the field, emptied of a card as the card is seated again ({@code stayScoped(...)} on MainWindow,
 * {@link PlayerTurnState#forgetPreviousStay}) or as it leaves ({@link MainWindow#clearPermanentGrants},
 * {@link MainWindow#clearCombatRestrictionsFor}), or it is listed in {@link #NOT_STAY_SCOPED} with the
 * reason it outlives the stay. A new collection fails this test until it makes that choice.
 *
 * <p>Only collections keyed by card: maps and sets. A list of cards is a zone, a row or an order.
 */
class StayScopedStateTest {

    private static final String ARRIVAL    = "how the card arrived, recorded before it is seated";
    private static final String CAST       = "about a card being cast or paid for, not one on the field";
    private static final String OTHER_ZONE = "about the card's stay in another zone, which ends as it leaves that zone";
    private static final String LEAVES     = "consumed as the card leaves the field (AutoAbilityTriggers.triggerAutoAbilitiesForLeavesField)";
    private static final String LAST_KNOWN = "last-known information, read as the card leaves and after";
    private static final String TURN_LOG   = "what happened this turn, which a new card does not undo";
    private static final String DISPLAY    = "display state, with a lifetime of its own";
    private static final String TRANSIENT  = "held only while one computation runs";

    static final Map<String, String> NOT_STAY_SCOPED = new TreeMap<>();
    static {
        for (String f : List.of("entryOrigin", "enteredViaWarp", "enteredByCast", "enteredFieldByAbilityOf", "characterCastPayments",
                "leftHandAwaitingArrival", "enteredOtherThanFromHandThisTurn"))
            NOT_STAY_SCOPED.put("MainWindow." + f, ARRIVAL);
        for (String f : List.of("rfgAfterUseSummons", "rfgAfterUseHandCasts", "recastFreeAfterRfgSummons",
                "returnToHandAfterUseSummons", "anyElementHandCasts", "summonsCastWithChosenReduction",
                "summonCastPayments"))
            NOT_STAY_SCOPED.put("MainWindow." + f, CAST);
        NOT_STAY_SCOPED.put("PlayerTurnState.putToBzFromFieldArrivals", OTHER_ZONE + " (checked with isCurrent)");
        NOT_STAY_SCOPED.put("MainWindow.delayedLeavesFieldTriggers", LEAVES);
        NOT_STAY_SCOPED.put("MainWindow.lastKnownPower", LAST_KNOWN);
        NOT_STAY_SCOPED.put("PlayerTurnState.putToBzFromFieldThisTurn", TURN_LOG);
        NOT_STAY_SCOPED.put("MainWindow.abilityGlows", DISPLAY);
        NOT_STAY_SCOPED.put("MainWindow.idleAbilityGlows", DISPLAY);
        NOT_STAY_SCOPED.put("MainWindow.promotionsBeingRead", TRANSIENT);
        NOT_STAY_SCOPED.put("MainWindow.leavingTogether", TRANSIENT);
    }

    @Test
    void everyCardKeyedCollectionEitherEndsWithTheStayOrSaysWhyNot() throws Exception {
        MainWindow mw = new MainWindow();
        List<String> unscoped = new ArrayList<>();
        List<String> staleExclusions = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        check(mw, mw, MainWindow.class, unscoped, staleExclusions, seen);
        check(mw, mw.p1Turn, PlayerTurnState.class, unscoped, staleExclusions, seen);
        for (String name : NOT_STAY_SCOPED.keySet())
            if (!seen.contains(name)) staleExclusions.add(name + " (no such collection)");
        assertTrue(unscoped.isEmpty(), "Per-card state that a card keeps after leaving the field and"
                + " coming back. Wrap its initializer in stayScoped(...) (PlayerTurnState: add it to"
                + " forgetPreviousStay) if it describes the card's stay on the field, or list it in"
                + " StayScopedStateTest.NOT_STAY_SCOPED with the reason it does not:\n  "
                + String.join("\n  ", unscoped));
        assertTrue(staleExclusions.isEmpty(), "Listed as outliving the stay, but emptied with it or"
                + " gone: take them off NOT_STAY_SCOPED:\n  " + String.join("\n  ", staleExclusions));
    }

    private static void check(MainWindow mw, Object owner, Class<?> type, List<String> unscoped,
            List<String> staleExclusions, List<String> seen) throws Exception {
        for (Field f : type.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !isCardKeyed(f.getGenericType())) continue;
            String name = type.getSimpleName() + "." + f.getName();
            seen.add(name);
            f.setAccessible(true);
            Object value = f.get(owner);
            if (value == null) continue;
            CardData card = TestCards.makeForward("Guard", "Fire", 3, 7000);
            boolean kept = keptThrough(value, card, () -> mw.noteSeatedOnField(card))
                    && keptThrough(value, card, () -> {
                        mw.clearPermanentGrants(card);
                        mw.clearCombatRestrictionsFor(card);
                    });
            boolean excluded = NOT_STAY_SCOPED.containsKey(name);
            if (kept && !excluded)
                unscoped.add(name + "  " + f.getGenericType().getTypeName()
                        .replace("java.util.", "").replace("shufflingway.", ""));
            if (!kept && excluded) staleExclusions.add(name);
        }
    }

    /** Whether {@code card}, put into {@code collection}, is still there after {@code step}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean keptThrough(Object collection, CardData card, Runnable step) {
        if (collection instanceof Map m) m.put(card, Boolean.TRUE);
        else ((Collection) collection).add(card);
        step.run();
        boolean kept = collection instanceof Map m ? m.containsKey(card) : ((Collection) collection).contains(card);
        if (collection instanceof Map m) m.remove(card);
        else ((Collection) collection).remove(card);
        return kept;
    }

    /** A map keyed by cards, or a set (or other unordered collection) of them. */
    private static boolean isCardKeyed(Type t) {
        if (!(t instanceof ParameterizedType p) || !(p.getRawType() instanceof Class<?> raw)) return false;
        if (p.getActualTypeArguments()[0] != CardData.class) return false;
        return Map.class.isAssignableFrom(raw) || Set.class.isAssignableFrom(raw)
                || (Collection.class.isAssignableFrom(raw) && !List.class.isAssignableFrom(raw));
    }
}
