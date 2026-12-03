package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.Callback;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.APIUtil.apiCreateCIF;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_pointer;

/**
 * The descriptor signature-tolerance contract, pinned after the Android launch died on it
 * (2026-12-03): LWJGL 3.4.1's {@code Callback.Descriptor} constructor is
 * {@code (MethodHandles.Lookup, FFICIF)} while 3.4.2+'s is
 * {@code (Class, MethodHandles.Lookup, FFICIF)}, and Facet compiles against the newer shape - a direct
 * construction compiles the newer call in and throws {@code NoSuchMethodError} on the older runtime.
 * The factory must prefer the typed shape, fall back to the untyped one, report neither as {@code null},
 * and {@link GlTrampolines} must never go back to constructing descriptors directly.
 */
class CallbackDescriptorsTest {

    /** Stand-in carrying only the LWJGL 3.4.2+ constructor shape. */
    public static final class TypedShape {
        public TypedShape(Class<?> type, MethodHandles.Lookup lookup, FFICIF cif) {
        }
    }

    /** Stand-in carrying only the LWJGL 3.4.1 constructor shape. */
    public static final class UntypedShape {
        public UntypedShape(MethodHandles.Lookup lookup, FFICIF cif) {
        }
    }

    /** Stand-in carrying both shapes. */
    public static final class BothShapes {
        public BothShapes(Class<?> type, MethodHandles.Lookup lookup, FFICIF cif) {
        }

        public BothShapes(MethodHandles.Lookup lookup, FFICIF cif) {
        }
    }

    /** Stand-in carrying neither shape. */
    public static final class NeitherShape {
        public NeitherShape(String unrelated) {
        }
    }

    @Test
    void resolvesTheTypedShape() {
        Constructor<?> constructor = CallbackDescriptors.resolveConstructor(TypedShape.class);
        assertNotNull(constructor);
        assertEquals(3, constructor.getParameterCount());
        assertEquals(Class.class, constructor.getParameterTypes()[0]);
        assertEquals(MethodHandles.Lookup.class, constructor.getParameterTypes()[1]);
        assertEquals(FFICIF.class, constructor.getParameterTypes()[2]);
    }

    @Test
    void fallsBackToTheUntypedShape() {
        Constructor<?> constructor = CallbackDescriptors.resolveConstructor(UntypedShape.class);
        assertNotNull(constructor, "the 3.4.1 shape must resolve - it is the Android runtime's only shape");
        assertEquals(2, constructor.getParameterCount());
        assertEquals(MethodHandles.Lookup.class, constructor.getParameterTypes()[0]);
        assertEquals(FFICIF.class, constructor.getParameterTypes()[1]);
    }

    @Test
    void prefersTheTypedShapeWhenBothExist() {
        Constructor<?> constructor = CallbackDescriptors.resolveConstructor(BothShapes.class);
        assertNotNull(constructor);
        assertEquals(3, constructor.getParameterCount(),
                "where both shapes exist the typed one wins: that build's Callback reads the type back");
    }

    @Test
    void resolvesNeitherShapeToNull() {
        assertNull(CallbackDescriptors.resolveConstructor(NeitherShape.class),
                "an unknown descriptor shape resolves to null so create() can name what is missing");
    }

    @Test
    void createsRealDescriptorsOnThisRuntime() {
        FFICIF cif = apiCreateCIF(ffi_type_pointer, new FFIType[] {ffi_type_pointer});
        Callback.Descriptor first = CallbackDescriptors.create(
                GlTrampolines.GlTrampolineI.class, MethodHandles.lookup(), cif);
        assertNotNull(first);
        Callback.Descriptor second = CallbackDescriptors.create(
                GlTrampolines.GlTrampolineI.class, MethodHandles.lookup(), cif);
        assertNotSame(first, second,
                "create() itself does not cache; per-signature caching lives in GlTrampolines.descriptorFor");
    }

    @Test
    void glTrampolinesNeverConstructsDescriptorsDirectly() throws IOException {
        String source = Files.readString(locate(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlTrampolines.java"));
        assertTrue(!source.contains("new Callback.Descriptor("),
                "a direct construction compiles one LWJGL build's signature in and dies on the other; "
                        + "descriptors are built through CallbackDescriptors");
        assertTrue(source.contains("CallbackDescriptors.create"),
                "the trampolines route descriptor construction through the tolerant factory");
    }

    private static Path locate(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
