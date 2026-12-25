package org.soutalab.facet.shader.shaderpack;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Properties backed by a {@link java.util.LinkedHashMap}, in order to preserve iteration order
 */
public class OrderBackedProperties extends Properties {

	private static final long serialVersionUID = 1555967254721760731L;
    private transient Map<Object, Object> backing = Object2ObjectMaps.synchronize(new Object2ObjectLinkedOpenHashMap<>());

	/**
	 * The ordered table, rebuilt from the Properties store when it is
	 * absent. It is transient, so a deserialized instance arrives with
	 * none and the first touch used to throw NullPointerException even
	 * though every entry survived in the store; the rebuilt order is the
	 * store's own iteration order, the only order left to recover.
	 */
	private Map<Object, Object> backing() {
		if (backing == null) {
			backing = Object2ObjectMaps.synchronize(new Object2ObjectLinkedOpenHashMap<>());
			for (Map.Entry<Object, Object> entry : new ArrayList<>(super.entrySet())) {
				backing.put(entry.getKey(), entry.getValue());
			}
		}
		return backing;
	}

	@Override
	public synchronized Object put(Object key, Object value) {
		// A key removed through a collection view (entrySet/keySet/values
		// mutate only the Properties store) still holds its old slot in
		// the ordered table; drop that slot so re-putting appends at the
		// end, exactly as remove-then-put does, instead of resurrecting
		// the position the entry had before it was removed.
		if (!super.containsKey(key)) {
			backing().remove(key);
		}
		backing().put(key, value);

		return super.put(key, value);
	}

	@Override
	public synchronized Object remove(Object key) {
		this.backing().remove(key);

		return super.remove(key);
	}

	@Override
	public synchronized void clear() {
		this.backing().clear();

		super.clear();
	}

	@Override
	public synchronized void forEach(BiConsumer<? super Object, ? super Object> action) {
		// The Properties store is authoritative for membership and values:
		// the collection views and replaceAll write only there, so reading
		// the ordered table verbatim resurrected view-removed entries and
		// yielded stale values after replaceAll. Walk the ordered keys,
		// prune the ones the store no longer holds, and read each value
		// from the store; any store entry the ordered table never saw
		// (there is no view that adds, but a rebuilt table starts from
		// the store) follows in store order rather than being dropped.
		Map<Object, Object> ordered = backing();
		List<Object> keys = new ArrayList<>(ordered.keySet());
		Set<Object> seen = new HashSet<>();
		for (Object key : keys) {
			if (!super.containsKey(key)) {
				ordered.remove(key);
				continue;
			}
			seen.add(key);
			action.accept(key, super.get(key));
		}
		for (Map.Entry<Object, Object> entry : new ArrayList<>(super.entrySet())) {
			if (!seen.contains(entry.getKey())) {
				ordered.put(entry.getKey(), entry.getValue());
				action.accept(entry.getKey(), entry.getValue());
			}
		}
	}

	@Override
	public synchronized Object clone() {
		// Hashtable.clone copies the store but would share the ordered
		// table, so a put on the clone reordered (and, through the stale
		// slots above, could resurrect entries in) the original.
		OrderBackedProperties copy = (OrderBackedProperties) super.clone();
		copy.backing = Object2ObjectMaps.synchronize(new Object2ObjectLinkedOpenHashMap<>(backing()));
		return copy;
	}
}
