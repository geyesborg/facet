package org.soutalab.celtium.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.celtium.vulkan.GlsmNameLedger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GL-less native transformer's glIs* routes, kind-aware form (ds2 section C,
 * design ROVER-3-GLIS-TYPED-LEDGER, ruling 2026-11-30). The rewrite is the one
 * place the original query name survives, so a classified query (glIsTexture,
 * glIsBuffer, glIsProgramPipeline, ...) must route to the hint's kind-aware
 * entry carrying that query's kind constant, while glIsSync keeps its 64-bit
 * route and glIsList its own. The kind field each route loads is also pinned
 * against the name ledger's own query table, so the transformer's string table
 * cannot drift from the ledger's classification silently.
 */
class CeltiumGllessTransformerIsQueryRouteTest {

    private static final String HINT = "org/soutalab/celtium/core/CeltiumGllessHint.";

    @Test
    void classifiedQueriesRouteToTheKindAwareHintEntry() {
        byte[] input = syntheticGl11();
        byte[] result = new CeltiumGllessNativeTransformer()
                .transform("org.lwjgl.opengl.GL11", null, input);
        if (!asm9VisitorsSupported()) {
            // Same environment limit as the shader-query tests: the forge122 test
            // runtime may resolve ASM to launchwrapper's asm-debug-all 5.2, whose
            // ClassVisitor rejects the ASM9 api level the transformer builds with.
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        List<String> calls = methodCalls(result);
        assertEquals(3, Collections.frequency(calls, HINT + "glIsObjectOfKind (II)Z"),
                "glIsTexture, glIsBuffer and glIsProgramPipeline route to the kind-aware entry");
        assertEquals(0, Collections.frequency(calls, HINT + "glIsObject (I)Z"),
                "no classified query falls back to the flat entry");
        assertEquals(1, Collections.frequency(calls, HINT + "glIsSync (J)Z"),
                "glIsSync keeps its own 64-bit route");
        assertEquals(1, Collections.frequency(calls, HINT + "glIsList (I)Z"),
                "glIsList keeps its own route into the GLSM allocator's space");
    }

    @Test
    void routedKindFieldsMatchTheLedgerQueryTable() throws Exception {
        byte[] input = syntheticGl11();
        byte[] result = new CeltiumGllessNativeTransformer()
                .transform("org.lwjgl.opengl.GL11", null, input);
        if (!asm9VisitorsSupported()) {
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        List<String> fields = fieldLoads(result);
        assertTrue(fields.contains(HINT + "KIND_TEXTURE I"), "glIsTexture loads KIND_TEXTURE");
        assertTrue(fields.contains(HINT + "KIND_BUFFER I"), "glIsBuffer loads KIND_BUFFER");
        assertTrue(fields.contains(HINT + "KIND_PROGRAM_PIPELINE I"),
                "glIsProgramPipeline loads KIND_PROGRAM_PIPELINE");
        assertKindFieldMatchesLedger("glIsTexture", "KIND_TEXTURE");
        assertKindFieldMatchesLedger("glIsBuffer", "KIND_BUFFER");
        assertKindFieldMatchesLedger("glIsProgramPipeline", "KIND_PROGRAM_PIPELINE");
    }

    private static void assertKindFieldMatchesLedger(String queryName, String fieldName)
            throws Exception {
        Field field = CeltiumGllessHint.class.getField(fieldName);
        assertEquals(GlsmNameLedger.kindForQueryName(queryName).ordinal(), field.getInt(null),
                "the transformer's kind for " + queryName + " is the ledger table's kind");
    }

    // ------------------------------------------------------------ synthetic GL

    /** A minimal LWJGL-shaped class holding the glIs* natives, and nothing else. */
    private static byte[] syntheticGl11() {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "org/lwjgl/opengl/GL11", null,
                "java/lang/Object", null);
        nativeMethod(writer, "glIsTexture", "(I)Z");
        nativeMethod(writer, "glIsBuffer", "(I)Z");
        nativeMethod(writer, "glIsProgramPipeline", "(I)Z");
        nativeMethod(writer, "glIsSync", "(J)Z");
        nativeMethod(writer, "glIsList", "(I)Z");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void nativeMethod(org.objectweb.asm.ClassWriter writer, String name,
                                     String descriptor) {
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE,
                name, descriptor, null, null);
        method.visitEnd();
    }

    /**
     * Whether this runtime's ASM accepts ASM9 visitors. The api level is the literal
     * {@code 9 << 16}, not {@code Opcodes.ASM9}: ASM 5.2's Opcodes has no such field, so
     * naming it would fail the probe with a linkage error instead of the answer.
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

    /** Every method call in the class, as {@code owner.name descriptor}, in instruction order. */
    private static List<String> methodCalls(byte[] bytes) {
        List<String> calls = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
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

    /** Every field load in the class, as {@code owner.name descriptor}, in instruction order. */
    private static List<String> fieldLoads(byte[] bytes) {
        List<String> fields = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM5) {
                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName,
                                               String fieldDescriptor) {
                        fields.add(owner + "." + fieldName + " " + fieldDescriptor);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return fields;
    }
}
