package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.facet.glcompat.GLSMPrograms;
import org.soutalab.facet.glcompat.GllessLocationHash;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The program-aware GL-less uniform-location contract (R-169). The transformer used to drop
 * the native's program argument and answer every query with the bare 30-bit name hash, so two
 * names whose hashes collide ({@code "Aa"} and {@code "BB"}, both 2112) received the same
 * location in the same program, and a live member whose hash fell inside the canonical range
 * could be written through another member's index. These tests pin the fix at its three
 * points: the transformer forwards the program for both spellings, a linked program's
 * colliding pair resolves to the distinct canonical locations, and a name the canonical
 * ledger cannot answer still gets a deterministic non-negative fallback that aliases
 * nothing - the property vanilla's {@code ShaderManager} needs to keep the uniform at all.
 */
class FacetGllessUniformLocationContractTest {

    private static final String HINT = "org/soutalab/facet/core/FacetGllessHint.";

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            uniform float Aa;
            uniform float BB;
            void main() { gl_Position = vec4(position.x + Aa, position.y + BB, 0.0, 1.0); }
            """;

    private static final String FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    @Test
    void uniformLocationRoutesForwardTheProgramForBothSpellings() {
        assertRouteForwardsProgram("org.lwjgl.opengl.GL20C", "org/lwjgl/opengl/GL20C",
                "nglGetUniformLocation");
        assertRouteForwardsProgram("org.lwjgl.opengl.ARBShaderObjects",
                "org/lwjgl/opengl/ARBShaderObjects", "nglGetUniformLocationARB");
    }

    private static void assertRouteForwardsProgram(String className, String internalName,
                                                   String nativeName) {
        byte[] input = syntheticSingleNative(internalName, nativeName);
        byte[] result = new FacetGllessNativeTransformer().transform(className, null, input);
        if (!asm9VisitorsSupported()) {
            // Same environment limit as the shader-query test: the forge122 test runtime can
            // resolve ASM to launchwrapper's asm-debug-all 5.2, whose ClassVisitor rejects the
            // ASM9 api level the transformer builds its visitors with, so it must fail open
            // here. The emitted route is asserted strictly wherever ASM9 visitors can be built.
            org.junit.jupiter.api.Assertions.assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        List<String> calls = methodCalls(result);
        assertEquals(1, Collections.frequency(calls, HINT + "glUniformLocation (IJ)I"),
                nativeName + " must route to the program-carrying hint form");
        assertEquals(0, Collections.frequency(calls, HINT + "glUniformLocation (J)I"),
                nativeName + " must not keep the program-less hint form");
    }

    @Test
    void collidingNamesReceiveDistinctCanonicalLocations() {
        assertEquals(2112, GllessLocationHash.hash("Aa"));
        assertEquals(GllessLocationHash.hash("Aa"), GllessLocationHash.hash("BB"),
                "the pair must actually collide for this test to mean anything");
        int[] programAndShaders = linkCollidingProgram();
        int program = programAndShaders[0];
        ByteBuffer nameAa = nameBuffer("Aa");
        ByteBuffer nameBb = nameBuffer("BB");
        try {
            int locAa = FacetGllessHint.glUniformLocation(program, MemoryUtil.memAddress(nameAa));
            int locBb = FacetGllessHint.glUniformLocation(program, MemoryUtil.memAddress(nameBb));
            assertEquals(GLSMPrograms.glGetUniformLocation(program, "Aa"), locAa,
                    "a live member answers its canonical location, not the shared hash");
            assertEquals(GLSMPrograms.glGetUniformLocation(program, "BB"), locBb,
                    "a live member answers its canonical location, not the shared hash");
            assertTrue(locAa >= 0 && locBb >= 0);
            assertNotEquals(locAa, locBb,
                    "colliding names must not share a location in the same program");
        } finally {
            MemoryUtil.memFree(nameAa);
            MemoryUtil.memFree(nameBb);
            deleteProgramAndShaders(programAndShaders);
        }
    }

    @Test
    void fallbackAnswersStayNonNegativeDeterministicAndNonAliasing() {
        assertEquals(-1, FacetGllessHint.glUniformLocation(424242, 0L),
                "a null name pointer is the one -1 answer");
        ByteBuffer blurDir = nameBuffer("BlurDir");
        try {
            long address = MemoryUtil.memAddress(blurDir);
            int first = FacetGllessHint.glUniformLocation(424242, address);
            assertTrue(first >= 0, "an unregistered program must not answer -1");
            assertEquals(first, FacetGllessHint.glUniformLocation(424242, address),
                    "the fallback is deterministic for the same name");
            assertEquals(GllessLocationHash.hash("BlurDir") | 0x40000000, first,
                    "the fallback is the name hash with bit 30 set");
        } finally {
            MemoryUtil.memFree(blurDir);
        }

        int[] programAndShaders = linkCollidingProgram();
        int program = programAndShaders[0];
        ByteBuffer empty = nameBuffer("");
        ByteBuffer missing = nameBuffer("missing_uniform");
        try {
            int locEmpty = FacetGllessHint.glUniformLocation(program,
                    MemoryUtil.memAddress(empty));
            int locMissing = FacetGllessHint.glUniformLocation(program,
                    MemoryUtil.memAddress(missing));
            assertTrue(locEmpty >= 0x40000000,
                    "even the empty name (raw hash 0) must not alias canonical location 0");
            assertEquals(GllessLocationHash.hash("") | 0x40000000, locEmpty);
            assertTrue(locMissing >= 0x40000000,
                    "an absent name on a linked program stays out of the canonical range");
            assertEquals(GllessLocationHash.hash("missing_uniform") | 0x40000000, locMissing);
        } finally {
            MemoryUtil.memFree(empty);
            MemoryUtil.memFree(missing);
            deleteProgramAndShaders(programAndShaders);
        }
    }

    /** Links the Aa/BB program through the hint surface; returns {program, vertex, fragment}. */
    private static int[] linkCollidingProgram() {
        int program = FacetGllessHint.glCreateProgram();
        int vertex = FacetGllessHint.glCreateShader(GL_VERTEX_SHADER);
        int fragment = FacetGllessHint.glCreateShader(GL_FRAGMENT_SHADER);
        GLSMPrograms.glShaderSource(vertex, VERTEX);
        GLSMPrograms.glShaderSource(fragment, FRAGMENT);
        GLSMPrograms.glCompileShader(vertex);
        GLSMPrograms.glCompileShader(fragment);
        GLSMPrograms.glAttachShader(program, vertex);
        GLSMPrograms.glAttachShader(program, fragment);
        GLSMPrograms.glLinkProgram(program);
        return new int[]{program, vertex, fragment};
    }

    private static void deleteProgramAndShaders(int[] programAndShaders) {
        FacetGllessHint.glDeleteProgram(programAndShaders[0]);
        GLSMPrograms.glDeleteShader(programAndShaders[1]);
        GLSMPrograms.glDeleteShader(programAndShaders[2]);
    }

    /** A NUL-terminated native copy of a uniform name, as the LWJGL native receives it. */
    private static ByteBuffer nameBuffer(String name) {
        byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buffer = MemoryUtil.memAlloc(bytes.length + 1);
        buffer.put(bytes);
        buffer.put((byte) 0);
        buffer.flip();
        return buffer;
    }

    /** A minimal LWJGL3-shaped class holding one {@code (IJ)I} native, and nothing else. */
    private static byte[] syntheticSingleNative(String internalName, String nativeName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null,
                "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE,
                nativeName, "(IJ)I", null, null);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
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
}
