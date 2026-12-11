package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Verifies that {@link FacetGllessNativeTransformer} routes EXT and ARB
 * framebuffer status checks ({@code glCheckFramebufferStatusEXT} /
 * {@code glCheckFramebufferStatusARB}) to return {@code GL_FRAMEBUFFER_COMPLETE}
 * ({@code 0x8CD5}) rather than falling through to 0.
 */
class FacetGllessFramebufferStatusRouteTest {

    private static final int GL_FRAMEBUFFER_COMPLETE = 0x8CD5;

    @Test
    void extAndArbCheckFramebufferStatusReturnComplete() {
        byte[] input = syntheticFboStatusClass();
        byte[] result = new FacetGllessNativeTransformer()
                .transform("org.lwjgl.opengl.EXTFramebufferObject", null, input);
        if (!asm9VisitorsSupported()) {
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        assertEquals(List.of(GL_FRAMEBUFFER_COMPLETE), ldcIntsOf(result, "glCheckFramebufferStatusEXT"),
                "glCheckFramebufferStatusEXT must emit GL_FRAMEBUFFER_COMPLETE (0x8CD5)");
        assertEquals(List.of(GL_FRAMEBUFFER_COMPLETE), ldcIntsOf(result, "glCheckFramebufferStatusARB"),
                "glCheckFramebufferStatusARB must emit GL_FRAMEBUFFER_COMPLETE (0x8CD5)");
    }

    private static byte[] syntheticFboStatusClass() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "org/lwjgl/opengl/EXTFramebufferObject",
                null, "java/lang/Object", null);
        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE,
                "glCheckFramebufferStatusEXT", "(I)I", null, null).visitEnd();
        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE,
                "glCheckFramebufferStatusARB", "(I)I", null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static List<Integer> ldcIntsOf(byte[] bytecode, String targetMethod) {
        List<Integer> ints = new ArrayList<>();
        new ClassReader(bytecode).accept(new ClassVisitor(9 << 16) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                if (!targetMethod.equals(name)) {
                    return null;
                }
                return new MethodVisitor(9 << 16) {
                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Integer) {
                            ints.add((Integer) value);
                        }
                    }
                };
            }
        }, 0);
        return ints;
    }

    private static boolean asm9VisitorsSupported() {
        try {
            new ClassVisitor(9 << 16) {};
            return true;
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }
}
