package org.soutalab.facet.glcompat.capture;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import org.lwjgl.system.Callback;
import org.lwjgl.system.CallbackI;
import org.lwjgl.system.libffi.FFICIF;

/**
 * Builds {@link Callback.Descriptor} instances on whichever LWJGL build is running, instead of binding one
 * build's constructor signature at compile time.
 * <p>
 * The descriptor's constructor changed shape between LWJGL builds (both shapes measured from the class
 * files): LWJGL 3.4.1 declares {@code Descriptor(MethodHandles.Lookup, FFICIF)}, while 3.4.2+ declares
 * {@code Descriptor(Class, MethodHandles.Lookup, FFICIF)} - the later shape also carries the callback type,
 * because that build's trampoline machinery builds the upcall from the descriptor rather than from the
 * interface alone. Facet compiles against 3.4.3, so a direct {@code new Callback.Descriptor(...)} compiles
 * to the three-argument call and dies with {@code NoSuchMethodError} on a 3.4.1 runtime. That is exactly
 * what the Android launch did (2026-12-03, launch log 00:19): the early capabilities install failed on this
 * constructor, and because the call sat in {@link GlTrampolines}' static initializers the class was poisoned
 * for the rest of the launch - every later touch surfaced as {@code NoClassDefFoundError}.
 * <p>
 * Resolution is reflective and happens once, on first use - never in a static initializer, so a runtime
 * whose descriptor matches neither known shape cannot poison a class at load time. The outcome is logged
 * once: which shape the runtime carries, or, when neither exists, both signatures that were tried and the
 * LWJGL version, so the log names what is missing. {@link #create} then throws that same description as an
 * {@link IllegalStateException} at the call site that actually needs a trampoline, where the stub's install
 * guards already catch and log it.
 */
final class CallbackDescriptors {

    private CallbackDescriptors() {
    }

    /** The resolved constructor and its outcome, computed once on first use. */
    private static final class Resolution {
        private static final Constructor<?> CONSTRUCTOR = resolveConstructor(Callback.Descriptor.class);

        private static final String SHAPE = CONSTRUCTOR == null
                ? null
                : CONSTRUCTOR.getParameterCount() == 3
                        ? "(Class, MethodHandles.Lookup, FFICIF)"
                        : "(MethodHandles.Lookup, FFICIF)";

        static {
            if (CONSTRUCTOR == null) {
                System.out.println("[Facet] GLSTUB Callback.Descriptor has neither known constructor shape "
                        + "(tried (Class, MethodHandles.Lookup, FFICIF) and (MethodHandles.Lookup, FFICIF)) "
                        + "on LWJGL " + lwjglVersion() + "; GL trampolines cannot be built on this runtime");
            } else {
                System.out.println("[Facet] GLSTUB Callback.Descriptor shape=" + SHAPE
                        + " (LWJGL " + lwjglVersion() + ")");
            }
        }
    }

    private static String lwjglVersion() {
        try {
            return org.lwjgl.Version.getVersion();
        } catch (Throwable error) {
            return "unknown";
        }
    }

    /**
     * {@return the descriptor constructor a class offers, preferring the typed shape}: the
     * {@code (Class, MethodHandles.Lookup, FFICIF)} constructor when present, else the
     * {@code (MethodHandles.Lookup, FFICIF)} one, else {@code null}. Package-private and class-parameterized
     * so the selection itself is under contract test with stand-in classes; production passes
     * {@code Callback.Descriptor.class}.
     */
    static Constructor<?> resolveConstructor(Class<?> descriptorClass) {
        try {
            return descriptorClass.getConstructor(
                    Class.class, MethodHandles.Lookup.class, FFICIF.class);
        } catch (NoSuchMethodException typedShapeAbsent) {
            // The older shape is tried below; absence of the newer one is the normal 3.4.1 case, not an error.
        }
        try {
            return descriptorClass.getConstructor(MethodHandles.Lookup.class, FFICIF.class);
        } catch (NoSuchMethodException untypedShapeAbsent) {
            return null;
        }
    }

    /**
     * Creates one descriptor for {@code type} over {@code cif}, through whichever constructor shape the
     * running LWJGL build declares. On the typed shape the callback type is passed through unchanged; on
     * the older shape the type is the instance's own business (that build's {@code Callback} builds the
     * closure from the instance and the CIF), so it is simply not part of the call.
     *
     * @throws IllegalStateException when the runtime's descriptor matches neither known shape, naming both
     *         signatures that were tried
     */
    static Callback.Descriptor create(Class<? extends CallbackI> type, MethodHandles.Lookup lookup, FFICIF cif) {
        Constructor<?> constructor = Resolution.CONSTRUCTOR;
        if (constructor == null) {
            throw new IllegalStateException(
                    "org.lwjgl.system.Callback$Descriptor on LWJGL " + lwjglVersion()
                            + " has neither the (Class, MethodHandles.Lookup, FFICIF) constructor (LWJGL 3.4.2+)"
                            + " nor the (MethodHandles.Lookup, FFICIF) constructor (LWJGL 3.4.1 and earlier);"
                            + " no GL trampoline can be built");
        }
        try {
            Object descriptor = constructor.getParameterCount() == 3
                    ? constructor.newInstance(type, lookup, cif)
                    : constructor.newInstance(lookup, cif);
            return (Callback.Descriptor) descriptor;
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(
                    "Callback.Descriptor construction through the " + Resolution.SHAPE
                            + " constructor failed on LWJGL " + lwjglVersion(), error);
        }
    }
}
