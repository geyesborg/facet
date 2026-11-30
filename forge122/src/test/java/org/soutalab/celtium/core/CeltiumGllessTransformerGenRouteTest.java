package org.soutalab.celtium.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.celtium.vulkan.GlsmNameLedger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GL-less native transformer's generator routes, kind-aware form (seam
 * census C-2). The rewrite is the one place the original generator's name
 * survives, so a classified array generator (glGenTextures, glGenBuffers, ...)
 * must route to the hint's kind-aware entry carrying that family's kind
 * constant, while an unclassified generator keeps the plain entry and
 * glGenLists keeps the single-name route into the allocator's space. The
 * transformer's classification table is also pinned against the name ledger's
 * own generate table, so the two cannot drift silently.
 */
class CeltiumGllessTransformerGenRouteTest {

    private static final String HINT = "org/soutalab/celtium/core/CeltiumGllessHint.";

    @Test
    void classifiedGeneratorsRouteToTheKindAwareHintEntry() {
        byte[] input = syntheticGl();
        byte[] result = new CeltiumGllessNativeTransformer()
                .transform("org.lwjgl.opengl.GL11", null, input);
        if (!asm9VisitorsSupported()) {
            // Same environment limit as the is-query route test: the forge122 test
            // runtime may resolve ASM to launchwrapper's asm-debug-all 5.2, whose
            // ClassVisitor rejects the ASM9 api level the transformer builds with.
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        List<String> calls = methodCalls(result);
        assertEquals(3, Collections.frequency(calls, HINT + "glGenNames (IJI)V"),
                "glGenTextures, glGenBuffers and glCreateProgramPipelines route kind-aware");
        assertEquals(1, Collections.frequency(calls, HINT + "glGenNames (IJ)V"),
                "the unclassified generator keeps the plain entry");
        assertEquals(1, Collections.frequency(calls, HINT + "glGenName ()I"),
                "glGenLists keeps the single-name route");
        List<String> fields = fieldLoads(result);
        assertTrue(fields.contains(HINT + "KIND_TEXTURE I"), "glGenTextures loads KIND_TEXTURE");
        assertTrue(fields.contains(HINT + "KIND_BUFFER I"), "glGenBuffers loads KIND_BUFFER");
        assertTrue(fields.contains(HINT + "KIND_PROGRAM_PIPELINE I"),
                "glCreateProgramPipelines loads KIND_PROGRAM_PIPELINE");
    }

    @Test
    void generateKindTableMatchesTheLedgerGenerateTable() throws Exception {
        String[][] families = {
                {"glGenTextures", "glCreateTextures"},
                {"glGenBuffers", "glCreateBuffers"},
                {"glGenFramebuffers", "glCreateFramebuffers"},
                {"glGenRenderbuffers", "glCreateRenderbuffers"},
                {"glGenVertexArrays", "glCreateVertexArrays"},
                {"glGenQueries", "glCreateQueries"},
                {"glGenSamplers", "glCreateSamplers"},
                {"glGenProgramPipelines", "glCreateProgramPipelines"},
                {"glGenTransformFeedbacks", "glCreateTransformFeedbacks"},
        };
        for (String[] family : families) {
            for (String function : family) {
                GlsmNameLedger.NameKind kind = GlsmNameLedger.kindForGenerateName(function);
                String field = generateKindField(function);
                assertEquals("KIND_" + kind.name(), field,
                        "the transformer's table classifies " + function + " as the ledger does");
                Field constant = CeltiumGllessHint.class.getField(field);
                assertEquals(kind.ordinal(), constant.getInt(null),
                        "the hint constant the route loads is the ledger kind's ordinal");
                assertEquals(field, generateKindField("n" + function),
                        "the ngl spelling classifies the same");
                assertEquals(field, generateKindField(function + "ARB"),
                        "an extension suffix does not change the classification");
            }
        }
    }

    @Test
    void deliberateExclusionsHaveNoGenerateKind() throws Exception {
        assertNull(generateKindField("glGenLists"),
                "display-list names never enter the ledger");
        assertNull(generateKindField("nglGenLists"),
                "display-list names never enter the ledger");
        assertNull(generateKindField("glCreateShader"),
                "glCreateShader is routed, not generated; the hint registers it itself");
        assertNull(generateKindField("glCreateProgram"),
                "glCreateProgram is routed, not generated; the hint registers it itself");
        assertNull(generateKindField("glCreateShaderProgramv"),
                "its capture seat draws from the program machine's id space, not the shared window");
    }

    private static String generateKindField(String function) throws Exception {
        Method table = CeltiumGllessNativeTransformer.class
                .getDeclaredMethod("generateKindField", String.class);
        table.setAccessible(true);
        return (String) table.invoke(null, function);
    }

    // ------------------------------------------------------------ synthetic GL

    /** A minimal LWJGL-shaped class holding the generator natives, and nothing else. */
    private static byte[] syntheticGl() {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "org/lwjgl/opengl/GL11", null,
                "java/lang/Object", null);
        nativeMethod(writer, "nglGenTextures", "(IJ)V");
        nativeMethod(writer, "nglGenBuffers", "(IJ)V");
        nativeMethod(writer, "nglCreateProgramPipelines", "(IJ)V");
        nativeMethod(writer, "nglGenOcclusionQueriesNV", "(IJ)V");
        nativeMethod(writer, "glGenLists", "(I)I");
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
