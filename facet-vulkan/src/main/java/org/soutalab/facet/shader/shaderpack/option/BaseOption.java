package org.soutalab.facet.shader.shaderpack.option;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;

public abstract class BaseOption {
	@NotNull
	private final OptionType type;
	@NotNull
	private final String name;
	@Nullable
	private final String comment;

	BaseOption(@NotNull OptionType type, @NotNull String name, @Nullable String comment) {
		// type/name are the frozen table key identity (@NotNull above):
		// refuse a null here by name instead of freezing it into the
		// option tables, where registration/lookup dies unnamed later.
		this.type = Objects.requireNonNull(type, "type");
		this.name = Objects.requireNonNull(name, "name");
		// The annotation parser only ever hands over a takeWord() name,
		// which is null (refused above, or diagnosed before construction)
		// or a non-empty word, so an empty name only arrives by direct
		// construction. Frozen in, it registers in the option tables
		// under a key no directive, profile token or menu element can
		// name: a phantom entry that inflates the tables and can never
		// be selected, toggled or written back.
		if (name.isEmpty()) {
			throw new IllegalArgumentException("BaseOption name must not be empty");
		}

		if (comment == null || comment.isEmpty()) {
			this.comment = null;
		} else {
			this.comment = comment;
		}
	}

	@NotNull
	public OptionType getType() {
		return type;
	}

	@NotNull
	public String getName() {
		return name;
	}

	public Optional<String> getComment() {
		return Optional.ofNullable(comment);
	}
}
