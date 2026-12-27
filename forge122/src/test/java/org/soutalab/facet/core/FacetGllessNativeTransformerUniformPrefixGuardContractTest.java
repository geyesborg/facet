package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mod-program uniform routes of the GL-less native transformer, pinned
 * while their six anchored regexes gained literal-prefix guards: a name
 * without a pattern's prefix cannot match it, so the matcher is only built
 * for names that could match. Every uniform family must still route to the
 * same hint call as before, and near-miss spellings (out-of-range digit,
 * trailing junk, an ARB suffix the pattern does not allow, the prefix not
 * at the start of the name) and ordinary non-uniform natives must not
 * reach a uniform hint call.
 */
class FacetGllessNativeTransformerUniformPrefixGuardContractTest {

    private static final String HINT = "org/soutalab/facet/core/FacetGllessHint.";

    @Test
    void scalarUniformsStillRoute() {
        assertRoutes("glUniform1f", "(IF)V", HINT + "glUniform1f (IF)V");
        assertRoutes("glUniform4iARB", "(IIIII)V", HINT + "glUniform4i (IIIII)V");
        assertRoutes("glProgramUniform2f", "(IIFF)V", HINT + "glProgramUniform2f (IIFF)V");
    }

    @Test
    void vectorUniformsStillRoute() {
        assertRoutes("nglUniform2fv", "(IIJ)V", HINT + "glUniformFloatv (IIJIZI)V");
        assertRoutes("nglUniform3ivARB", "(IIJ)V", HINT + "glUniformIntv (IIJI)V");
        assertRoutes("nglProgramUniform4iv", "(IIIJ)V", HINT + "glProgramUniformIntv (IIIJI)V");
    }

    @Test
    void matrixUniformsStillRoute() {
        assertRoutes("nglUniformMatrix4fvARB", "(IIZJ)V", HINT + "glUniformFloatv (IIJIZI)V");
        assertRoutes("nglProgramUniformMatrix3x2fv", "(IIIZJ)V",
                HINT + "glProgramUniformFloatv (IIIJIZII)V");
        assertRoutes("nglProgramUniformMatrix2fv", "(IIIZJ)V",
                HINT + "glProgramUniformFloatv (IIIJIZII)V");
    }

    @Test
    void nearMissSpellingsDoNotRoute() {
        assertNoUniformRoute("glUniform5f", "(IF)V");
        assertNoUniformRoute("glUniform1x", "(IF)V");
        assertNoUniformRoute("glUniform", "(I)V");
        assertNoUniformRoute("nglUniform1fvX", "(IIJ)V");
        assertNoUniformRoute("glProgramUniform1fARB", "(IIF)V");
        assertNoUniformRoute("nglUniformMatrix5fv", "(IIZJ)V");
        assertNoUniformRoute("xglUniform1f", "(IF)V");
    }

    @Test
    void descriptorMismatchAndNonUniformNamesDoNotRoute() {
        assertNoUniformRoute("glUniform2f", "(IF)V");
        assertNoUniformRoute("nglUniform2fv", "(IJ)V");
        assertNoUniformRoute("glVertex3f", "(FFF)V");
        assertNoUniformRoute("nglClear", "(I)V");
    }

    private static void assertRoutes(String nativeName, String descriptor, String expectedCall) {
        List<String> calls = transformCalls(nativeName, descriptor);
        if (calls == null) {
            return;
        }
        assertTrue(calls.contains(expectedCall),
                nativeName + " " + descriptor + " must route to " + expectedCall + ", got " + calls);
    }

    private static void assertNoUniformRoute(String nativeName, String descriptor) {
        List<String> calls = transformCalls(nativeName, descriptor);
        if (calls == null) {
            return;
        }
        for (String call : calls) {
            assertTrue(!call.startsWith(HINT + "glUniform")
                            && !call.startsWith(HINT + "glProgramUniform"),
                    nativeName + " " + descriptor + " must not reach a uniform hint call, got " + calls);
        }
    }

    /**
     * The hint calls in the transformed class, or null when this runtime's
     * ASM cannot build ASM9 visitors (the forge122 test runtime resolves
     * launchwrapper's asm-debug-all 5.2): the transformer must then fail
     * open, which is asserted here, and the routes are asserted strictly
     * wherever ASM9 visitors can be built.
     */
    private static List<String> transformCalls(String nativeName, String descriptor) {
        byte[] input = syntheticSingleNative("org/lwjgl/opengl/GL20C", nativeName, descriptor);
        byte[] result = new FacetGllessNativeTransformer()
                .transform("org.lwjgl.opengl.GL20C", null, input);
        if (!asm9VisitorsSupported()) {
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return null;
        }
        List<String> calls = new ArrayList<>();
        new ClassReader(result).accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String methodDescriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM5) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String calledName,
                                                String calledDescriptor, boolean isInterface) {
                        calls.add(owner + "." + calledName + " " + calledDescriptor);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return calls;
    }

    /** A minimal LWJGL3-shaped class holding one native of the given descriptor, and nothing else. */
    private static byte[] syntheticSingleNative(String internalName, String nativeName, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null,
                "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE,
                nativeName, descriptor, null, null);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * Whether this runtime's ASM accepts ASM9 visitors. The api level is the
     * literal {@code 9 << 16}, not {@code Opcodes.ASM9}: ASM 5.2's Opcodes
     * has no such field, so naming it would fail the probe with a linkage
     * error instead of the answer.
     */
    private static boolean asm9VisitorsSupported() {
        try {
            new ClassVisitor(9 << 16, null) {
            };
            return true;
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }
}
