package org.soutalab.facet.vulkan;

import java.lang.reflect.Constructor;

import sun.reflect.ReflectionFactory;

/**
 * Test-only allocation of an instance without running any constructor or field
 * initialiser of its class: every field keeps its default value (zero / {@code null}),
 * exactly the state the suites then wire up by hand through reflection.
 * <p>
 * This is the shared replacement for the {@code sun.misc.Unsafe.allocateInstance}
 * idiom the contract tests used to copy-paste (eighteen files, each with its own
 * {@code theUnsafe} reflection boilerplate). It goes through the serialization
 * constructor factory instead: the generated constructor runs only {@link Object}'s
 * no-arg constructor, so the observable semantics are the same - no class
 * constructor, no initialiser, no superclass constructor runs - while no
 * {@code Unsafe} surface is touched. It also works for classes whose hierarchy
 * offers no usable constructor at all (LWJGL handle shells, Minecraft classes,
 * recorders whose real constructors need a live device), which is the whole
 * reason the idiom existed.
 * <p>
 * Lives in the test-fixtures sources: test-only, and must not grow production
 * consumers.
 */
public final class TestInstances {

    private static final ReflectionFactory REFLECTION_FACTORY = ReflectionFactory.getReflectionFactory();
    private static final Constructor<Object> OBJECT_CONSTRUCTOR = objectConstructor();

    private TestInstances() {
    }

    /**
     * Allocates an unconstructed instance of {@code type}: no constructor or field
     * initialiser of {@code type} (or of any superclass below {@link Object}) runs.
     */
    public static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Constructor<?> constructor =
                REFLECTION_FACTORY.newConstructorForSerialization(type, OBJECT_CONSTRUCTOR);
        constructor.setAccessible(true);
        return type.cast(constructor.newInstance());
    }

    private static Constructor<Object> objectConstructor() {
        try {
            return Object.class.getDeclaredConstructor();
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
