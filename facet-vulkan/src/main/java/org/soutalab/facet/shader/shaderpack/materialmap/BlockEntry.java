package org.soutalab.facet.shader.shaderpack.materialmap;

import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Getter
public class BlockEntry {
	private final NamespacedId id;
	private final Set<Integer> metas;
	private final Map<String, String> stateProperties;
	private final Map<String, PropertiesTokenizer.NbtValue> nbtProperties;

	public BlockEntry(NamespacedId id, Set<Integer> metas) {
		this(id, metas, Collections.emptyMap(), Collections.emptyMap());
	}

	public BlockEntry(NamespacedId id, Set<Integer> metas, Map<String, String> stateProperties) {
		this(id, metas, stateProperties, Collections.emptyMap());
	}

	public BlockEntry(NamespacedId id, Set<Integer> metas, Map<String, String> stateProperties,
	                  Map<String, PropertiesTokenizer.NbtValue> nbtProperties) {
		// The id is what every table lookup keys on: a null id froze
		// into the entry, missed every lookup, and only surfaced
		// unnamed wherever a warning tried to name it (the same
		// refusal TagEntry already makes). The metas and NBT tables
		// below likewise died unnamed in their freeze copies, a null
		// meta froze in as a value no block metadata can equal, and
		// a null/empty NBT key is a predicate no tag path can match
		// (the tokenizer already refuses the empty-key bracket
		// form). Refuse them where the tables freeze; a null NBT
		// value stays allowed, as the bare nbt.<path> predicate
		// stores it deliberately.
		this.id = Objects.requireNonNull(id,
				"A block entry needs an identifier");
		Objects.requireNonNull(metas,
				"A block entry needs a meta table");
		for (Integer meta : metas) {
			if (meta == null) {
				throw new IllegalArgumentException(
						"A block entry meta needs a value, got 'null' for '"
								+ id + "'");
			}
		}
		Objects.requireNonNull(nbtProperties,
				"A block entry needs an NBT property table");
		for (String nbtKey : nbtProperties.keySet()) {
			if (nbtKey == null || nbtKey.isEmpty()) {
				throw new IllegalArgumentException(
						"A block entry NBT property needs a non-empty key, got '"
								+ nbtKey + "' for '" + id + "'");
			}
		}
		// Refuse a state property no block state can match before it
		// freezes in: parse() already refuses the empty-key and
		// empty-value forms as malformed narrowings, but a directly
		// built table (or a tag predicate table handed through
		// VanillaBlockTags.expand) could carry a null/empty key or
		// value unchecked. A null table already died in the freeze
		// copy below; name it instead of leaving that NPE unnamed.
		Objects.requireNonNull(stateProperties,
				"A block entry needs a state property table");
		for (Map.Entry<String, String> property : stateProperties.entrySet()) {
			if (property.getKey() == null || property.getKey().isEmpty()
					|| property.getValue() == null || property.getValue().isEmpty()) {
				throw new IllegalArgumentException(
						"A block entry state property needs a non-empty key and value, got '"
								+ property.getKey() + "=" + property.getValue() + "'");
			}
		}
		// Freeze the tables at construction instead of retaining the
		// caller's: FlatteningMap shares one entry's metas set into
		// another entry and parse() forwards the tokenizer's tables,
		// while the Lombok getters hand the tables straight out, so
		// any holder mutating one moved every entry sharing it (and
		// its equals/hashCode). LinkedHash copies keep the producer's
		// iteration order, and the NBT copy tolerates the null value
		// a bare nbt.<path> predicate stores, which Map.copyOf
		// refuses.
		this.metas = Collections.unmodifiableSet(new LinkedHashSet<>(metas));
		this.stateProperties = Collections.unmodifiableMap(new LinkedHashMap<>(stateProperties));
		this.nbtProperties = Collections.unmodifiableMap(new LinkedHashMap<>(nbtProperties));
	}

	public boolean hasStateProperties() {
		return !stateProperties.isEmpty();
	}

	public boolean hasNbtProperties() {
		return !nbtProperties.isEmpty();
	}

	/**
	 * Parses a block ID entry. All tokenization is delegated to {@link PropertiesTokenizer}.
	 *
	 * @param entry The string representation of the entry. Must not be empty.
	 */
	@NotNull
	public static BlockEntry parse(@NotNull String entry) {
		if (entry.isEmpty()) {
			throw new IllegalArgumentException("Called BlockEntry::parse with an empty string");
		}

		PropertiesTokenizer.ParsedBlockIdentifier parsed = PropertiesTokenizer.parseBlockIdentifier(entry);
		return new BlockEntry(parsed.id(), parsed.metas(), parsed.stateProperties(), parsed.nbtProperties());
	}

    @Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (o == null || getClass() != o.getClass()) return false;
		final BlockEntry that = (BlockEntry) o;
		return Objects.equals(id, that.id)
			&& Objects.equals(metas, that.metas)
			&& Objects.equals(stateProperties, that.stateProperties)
			&& Objects.equals(nbtProperties, that.nbtProperties);
	}

	@Override
	public int hashCode() {
		return Objects.hash(id, metas, stateProperties, nbtProperties);
	}
}
