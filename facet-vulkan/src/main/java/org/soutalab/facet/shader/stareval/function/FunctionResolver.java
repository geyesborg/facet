package org.soutalab.facet.shader.stareval.function;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class FunctionResolver {
	private final Map<String, Map<Type, List<TypedFunction>>> functions;
	// TODO: instead of a suplier we could use an int->function to make varargs
	private final Map<String, Map<Type, List<Supplier<? extends TypedFunction>>>> dynamicFunctions;

	public FunctionResolver(
		Map<String, Map<Type, List<TypedFunction>>> functions,
		Map<String, Map<Type, List<Supplier<? extends TypedFunction>>>> dynamicFunctions) {
		this.functions = freeze(functions);
		this.dynamicFunctions = freeze(dynamicFunctions);
	}

	// Deep-freeze at construction: Builder.build() hands over its live
	// dynamicFunctions table, so adding a dynamic function after build()
	// (or mutating a caller table, or the overload list resolve() hands
	// out) moved the installed resolver. LinkedHash copies keep producer
	// iteration order (registration order, which logAllFunctions prints);
	// null inner tables/lists stay null, as resolve() already reads them
	// as absent.
	private static <T> Map<String, Map<Type, List<T>>> freeze(
			Map<String, Map<Type, List<T>>> source) {
		Map<String, Map<Type, List<T>>> frozen = new LinkedHashMap<>();
		for (Map.Entry<String, Map<Type, List<T>>> entry : source.entrySet()) {
			Map<Type, List<T>> overloads = entry.getValue();
			if (overloads == null) {
				frozen.put(entry.getKey(), null);
				continue;
			}
			Map<Type, List<T>> frozenOverloads = new LinkedHashMap<>();
			for (Map.Entry<Type, List<T>> overload : overloads.entrySet()) {
				List<T> list = overload.getValue();
				frozenOverloads.put(overload.getKey(), list == null ? null : List.copyOf(list));
			}
			frozen.put(entry.getKey(), Collections.unmodifiableMap(frozenOverloads));
		}
		return Collections.unmodifiableMap(frozen);
	}

	public List<? extends TypedFunction> resolve(String name, Type returnType) {
		Map<Type, List<TypedFunction>> normal = this.functions.get(name);
		Map<Type, List<Supplier<? extends TypedFunction>>> dynamic = this.dynamicFunctions.get(name);
		List<? extends TypedFunction> u = null;

		if (normal == null && dynamic == null)
			throw new RuntimeException("No such function: " + name);
		if (normal != null)
			u = normal.get(returnType);
		if (dynamic != null) {
			List<Supplier<? extends TypedFunction>> p = dynamic.get(returnType);
			if (p != null) {
				// Fill the result list directly, presized: the stream form
				// built a collected intermediate list on every resolve, and
				// copied it again into the merged list when normal overloads
				// existed. Suppliers still run once each, in order, and a
				// throwing supplier still stops the resolve there.
				List<TypedFunction> merged =
						new ArrayList<>((u == null ? 0 : u.size()) + p.size());
				if (u != null) {
					merged.addAll(u);
				}
				for (Supplier<? extends TypedFunction> supplier : p) {
					merged.add(supplier.get());
				}
				u = merged;
			}

		}

		if (u == null)
			return Collections.emptyList();
		return u;
	}

	public void logAllFunctions() {
		final Set<String> names = new LinkedHashSet<>();
		names.addAll(this.functions.keySet());
		names.addAll(this.dynamicFunctions.keySet());
		for (final String name : names) {
			final Map<Type, List<TypedFunction>> overloads = new Object2ObjectLinkedOpenHashMap<>();
			Map<Type, List<TypedFunction>> normal = this.functions.get(name);
			if (normal != null)
				overloads.putAll(normal);

			Map<Type, List<Supplier<? extends TypedFunction>>> dynamic = this.dynamicFunctions.get(name);
			if (dynamic != null) {
				// Fill each overload list directly, presized, in registration
				// order: the stream form collected into a HashMap first, so
				// dynamic-only return types printed in hash order instead of
				// the registration order the frozen tables keep. A dynamic
				// entry still replaces a normal entry of the same type in
				// place, suppliers still run once each in order, and a
				// throwing supplier still stops the log before this name
				// prints anything.
				for (Map.Entry<Type, List<Supplier<? extends TypedFunction>>> entry
						: dynamic.entrySet()) {
					List<Supplier<? extends TypedFunction>> suppliers = entry.getValue();
					List<TypedFunction> materialized = new ArrayList<>(suppliers.size());
					for (Supplier<? extends TypedFunction> supplier : suppliers) {
						materialized.add(supplier.get());
					}
					overloads.put(entry.getKey(), materialized);
				}
			}

			for (Map.Entry<Type, List<TypedFunction>> returnTypeOverloads : overloads.entrySet()) {
				for (TypedFunction typedFunction : returnTypeOverloads.getValue()) {
					System.out.println(TypedFunction.format(typedFunction, name));
				}
				System.out.println();
			}
			System.out.println();
		}
	}

	public static class Builder {
		private final Map<String, List<TypedFunction>> functions = new Object2ObjectLinkedOpenHashMap<>();
		private final Map<String, Map<Type, List<Supplier<? extends TypedFunction>>>> dynamicFunctions = new Object2ObjectLinkedOpenHashMap<>();

		public <T extends TypedFunction> void add(String name, T function) {
			this.addFunction(name, function);
		}

		public <T extends TypedFunction> void addDynamic(String name, Type returnType, Supplier<T> function) {
			this.addDynamicFunction(name, returnType, function);
		}

		public void addDynamicFunction(String name, Type returnType, Supplier<? extends TypedFunction> function) {
			// Refuse a null registration before the table changes: a null
			// name or return type files the supplier where no resolve()
			// can reach it, and a null supplier only surfaces as an NPE
			// inside resolve(), long after the registration that caused it.
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(returnType, "returnType");
			Objects.requireNonNull(function, "function");
			this.dynamicFunctions
				.computeIfAbsent(name, (n) -> new Object2ObjectLinkedOpenHashMap<>())
				.computeIfAbsent(returnType, (n) -> new ObjectArrayList<>())
				.add(function);
		}

		public void addFunction(String name, TypedFunction function) {
			// Same refusal as addDynamicFunction, for the same reason,
			// plus the function's own return type: a null function (or
			// one answering a null return type) otherwise poisons the
			// builder - build() throws on it every time, or files it
			// under a null type no resolve() asks for - instead of the
			// registration itself being refused.
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(function, "function");
			Objects.requireNonNull(function.getReturnType(), "function return type");
			this.functions.computeIfAbsent(name, (n) -> new ObjectArrayList<>()).add(function);
		}

		public FunctionResolver build() {
			Map<String, Map<Type, List<TypedFunction>>> functions = new Object2ObjectLinkedOpenHashMap<>();
			for (Map.Entry<String, List<TypedFunction>> entry : this.functions.entrySet()) {
				Map<Type, List<TypedFunction>> typeMap = new Object2ObjectLinkedOpenHashMap<>();
				for (TypedFunction function : entry.getValue()) {
					typeMap.computeIfAbsent(function.getReturnType(), i -> new ObjectArrayList<>())
						.add(function);
				}
				functions.put(entry.getKey(), typeMap);
			}

			return new FunctionResolver(functions, this.dynamicFunctions);
		}
	}

}
