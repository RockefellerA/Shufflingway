package shufflingway;

import java.util.IdentityHashMap;

/**
 * State of cards on the field, keyed by card identity. A primed Forward is one Character made of two
 * cards (rule 15.2.9.4), so asking by the card beneath answers for the card on top: an effect set up
 * before the Forward primed still ends, and still finds, what it gave it.
 * {@link MainWindow#stackPrimed} moves the entries over as the Forward primes.
 */
final class StayMap<V> extends IdentityHashMap<CardData, V> {

	private static final long serialVersionUID = 1L;

	private static Object acting(Object key) {
		return key instanceof CardData card ? Priming.acting(card) : key;
	}

	@Override public V       get(Object key)            { return super.get(acting(key)); }
	@Override public boolean containsKey(Object key)    { return super.containsKey(acting(key)); }
	@Override public V       remove(Object key)         { return super.remove(acting(key)); }
	@Override public V       put(CardData key, V value) { return super.put(Priming.acting(key), value); }
}
