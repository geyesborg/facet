package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The capabilities field-completion contract, pinned after the Android launch died on it
 * (2026-12-03): the LWJGL 3.4.1-snapshot build bundled there prunes 23 capability booleans from
 * {@code GLCapabilities}, and the LWJGL2 shim's generated {@code ContextCapabilities} reads the flags
 * with direct {@code getfield}s, so the first pruned field ({@code GL_APPLE_aux_depth_stencil}) aborted
 * Minecraft's initialisation with {@code NoSuchFieldError}. The transformer must complete a pruned class
 * to the canonical LWJGL 3.4.3 set, leave a complete class byte-identical, ignore every other class, and
 * fail open on unreadable input - and the completed class must actually define, with the added fields
 * reading {@code false} exactly as the shim will read them.
 */
class FacetGllessCapsFieldsTransformerTest {

    private static final String CAPS = "org.lwjgl.opengl.GLCapabilities";

    /** The 23 fields the Android 3.4.1-snapshot build prunes, measured from its class file. */
    private static final List<String> MEASURED_PRUNED = List.of(
            "GL_APPLE_aux_depth_stencil", "GL_APPLE_client_storage", "GL_APPLE_element_array",
            "GL_APPLE_fence", "GL_APPLE_float_pixels", "GL_APPLE_flush_buffer_range",
            "GL_APPLE_object_purgeable", "GL_APPLE_rgb_422", "GL_APPLE_row_bytes",
            "GL_APPLE_texture_range", "GL_APPLE_vertex_array_object", "GL_APPLE_vertex_array_range",
            "GL_APPLE_vertex_program_evaluators", "GL_APPLE_ycbcr_422",
            "GL_EXT_fragment_shading_rate", "GL_EXT_fragment_shading_rate_attachment",
            "GL_EXT_fragment_shading_rate_primitive", "GL_EXT_framebuffer_blit_layers",
            "GL_EXT_mesh_shader", "GL_EXT_shader_realtime_clock", "GL_EXT_shader_samples_identical",
            "GL_EXT_shader_texture_samples", "GL_NV_uniform_buffer_std430_layout");

    @Test
    void canonicalSetIsTheMeasuredReferenceSet() {
        String[] canonical = FacetGllessCapsFieldsTransformer.capabilityFields();
        assertEquals(459, canonical.length, "the LWJGL 3.4.3 capability census is 459 boolean fields");
        assertEquals(459, new HashSet<>(List.of(canonical)).size(), "the canonical set has no duplicates");
        for (String pruned : MEASURED_PRUNED) {
            assertTrue(List.of(canonical).contains(pruned),
                    "the field the Android build prunes must be in the canonical set: " + pruned);
        }
        assertFalse(List.of(canonical).contains("forwardCompatible"),
                "forwardCompatible is a constructor-set property, not a capability flag");
    }

    @Test
    void completesAPrunedClassToTheCanonicalSet() {
        byte[] pruned = syntheticCaps("OpenGL33", "GL_ARB_vertex_buffer_object");
        byte[] result = new FacetGllessCapsFieldsTransformer().transform(CAPS, CAPS, pruned);

        Map<String, String> fields = fieldDescriptors(result);
        Set<String> expected = new HashSet<>(List.of(FacetGllessCapsFieldsTransformer.capabilityFields()));
        expected.add("forwardCompatible");
        assertEquals(expected, booleanFieldNames(fields),
                "the completed class declares the whole canonical set plus its own non-capability fields");
        assertEquals("I", fields.get("someInt"), "non-boolean fields pass through untouched");
        for (String prunedName : MEASURED_PRUNED) {
            assertEquals("Z", fields.get(prunedName), "pruned field completed as a boolean: " + prunedName);
        }
    }

    @Test
    void completedClassDefinesAndAddedFieldsReadFalse() throws Exception {
        byte[] pruned = syntheticCaps("OpenGL33");
        byte[] result = new FacetGllessCapsFieldsTransformer().transform(CAPS, CAPS, pruned);

        Class<?> completed = new DefiningLoader().define(result);
        Object instance = completed.getDeclaredConstructor().newInstance();
        for (String prunedName : MEASURED_PRUNED) {
            Field field = completed.getField(prunedName);
            assertEquals(boolean.class, field.getType(), "the shim reads a boolean: " + prunedName);
            assertFalse(field.getBoolean(instance),
                    "a completed field reads false - the surface does not serve it: " + prunedName);
        }
    }

    @Test
    void passesACompleteClassThroughUntouched() {
        byte[] complete = syntheticCaps(FacetGllessCapsFieldsTransformer.capabilityFields());
        byte[] result = new FacetGllessCapsFieldsTransformer().transform(CAPS, CAPS, complete);
        assertSame(complete, result, "a build that declares the full set is not rewritten at all");
    }

    @Test
    void ignoresOtherClasses() {
        byte[] pruned = syntheticCaps("OpenGL33");
        byte[] result = new FacetGllessCapsFieldsTransformer()
                .transform("org.lwjgl.opengl.GL11", "org.lwjgl.opengl.GL11", pruned);
        assertSame(pruned, result, "only GLCapabilities is completed");
    }

    @Test
    void failsOpenOnUnreadableBytes() {
        byte[] garbage = {0x01, 0x02, 0x03, 0x04};
        byte[] result = new FacetGllessCapsFieldsTransformer().transform(CAPS, CAPS, garbage);
        assertSame(garbage, result, "an unreadable class comes back untouched, not as an exception");
    }

    /** Defines the transformed bytes under a bootstrap-parent loader, so the real class is not shadowed. */
    private static final class DefiningLoader extends ClassLoader {
        DefiningLoader() {
            super(null);
        }

        Class<?> define(byte[] bytes) {
            return defineClass(CAPS, bytes, 0, bytes.length);
        }
    }

    /** A synthetic GLCapabilities-shaped class declaring only the named boolean capability fields. */
    private static byte[] syntheticCaps(String... booleanFields) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "org/lwjgl/opengl/GLCapabilities", null,
                "java/lang/Object", null);
        for (String field : booleanFields) {
            writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, field, "Z", null, null).visitEnd();
        }
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "forwardCompatible", "Z", null, null)
                .visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "someInt", "I", null, null).visitEnd();
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(1, 1);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Map<String, String> fieldDescriptors(byte[] classBytes) {
        Map<String, String> fields = new HashMap<>();
        new ClassReader(classBytes).accept(new ClassVisitor(5 << 16) {
            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature,
                                           Object value) {
                fields.put(name, descriptor);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return fields;
    }

    private static Set<String> booleanFieldNames(Map<String, String> fields) {
        Set<String> names = new HashSet<>();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            if ("Z".equals(field.getValue())) {
                names.add(field.getKey());
            }
        }
        return names;
    }
}
