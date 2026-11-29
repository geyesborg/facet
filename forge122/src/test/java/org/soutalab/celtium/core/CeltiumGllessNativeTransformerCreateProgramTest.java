package org.soutalab.celtium.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The mod-program creation route of the GL-less native transformer, pinned at the point
 * that was broken: {@code nglCreateProgram} used to reach no route at all, so the generic
 * id-generator fallback answered it with a stub-space name. The converter's program store
 * has no record under a generated name, so the routed attach/link calls that followed
 * silently landed on nothing, the program's status query answered its unknown-id default
 * (linked), and every draw binding the program was dropped at the draw assembler's
 * no-program gate (measured: glprobe (b), 26 drops on one bound id, one per frame). The
 * route must hand the call to the hint, whose answer is the program machine's own id.
 */
class CeltiumGllessNativeTransformerCreateProgramTest {

    private static final String HINT = "org/soutalab/celtium/core/CeltiumGllessHint.";

    @Test
    void createProgramRoutesToTheHintNotTheNameGenerator() {
        byte[] input = syntheticSingleNative("org/lwjgl/opengl/GL20C", "nglCreateProgram", "()I");
        byte[] result = new CeltiumGllessNativeTransformer()
                .transform("org.lwjgl.opengl.GL20C", null, input);
        if (!asm9VisitorsSupported()) {
            // Same environment limit as the shader-query tests: the forge122 test runtime
            // resolves ASM to launchwrapper's asm-debug-all 5.2, whose ClassVisitor rejects
            // the ASM9 api level the transformer builds its visitors with, so it must fail
            // open here. The emitted route is asserted strictly wherever ASM9 visitors can
            // be built.
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        List<String> calls = methodCalls(result);
        assertEquals(1, Collections.frequency(calls, HINT + "glCreateProgram ()I"),
                "nglCreateProgram must route to the hint's program-machine entry point");
        assertEquals(0, Collections.frequency(calls, HINT + "glGenName ()I"),
                "nglCreateProgram must not be answered with a generated stub name");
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
