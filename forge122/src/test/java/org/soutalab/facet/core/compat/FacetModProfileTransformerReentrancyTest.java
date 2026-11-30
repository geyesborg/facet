package org.soutalab.facet.core.compat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.facet.core.compat.ModGlVersionProfiles.Profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The profile transformer's load-order contract, pinned after the F1 decisive leg found main
 * unbootable (2026-11-30): the transformer consults {@link ModGlVersionProfiles} for every
 * class, so a transform that runs while the machinery itself is being defined re-enters the
 * table on the in-flight class and the launch dies with {@code ClassCircularityError}. The
 * real error only occurs inside LaunchWrapper's define process - a unit-test classloader
 * reproduces a different linkage shape - so these tests pin the two mechanisms that hold it
 * off, in the contract form the fix record specifies:
 * <ul>
 *   <li>the transformer's own machinery passes through by name, even against a hostile
 *   fixture profile that declares one of those names as its seat;</li>
 *   <li>a transform entered while this thread is already inside one passes through without
 *   consulting the table, and the guard is per-thread, not global.</li>
 * </ul>
 */
class FacetModProfileTransformerReentrancyTest {

    private static final String TRANSFORMER_NAME =
            "org.soutalab.facet.core.compat.FacetModProfileTransformer";
    private static final String PROFILES_NAME =
            "org.soutalab.facet.core.compat.ModGlVersionProfiles";

    @Test
    void ownMachineryPassesThroughEvenWhenAProfileTargetsIt() {
        Profile hostileProfiles = new Profile("fixture-hostile-profiles", PROFILES_NAME,
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glClipControl"));
        ModGlVersionProfiles.register(hostileProfiles);
        Profile hostileTransformer = new Profile("fixture-hostile-transformer", TRANSFORMER_NAME,
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glClipControl"));
        ModGlVersionProfiles.register(hostileTransformer);

        FacetModProfileTransformer transformer = new FacetModProfileTransformer();
        for (String name : List.of(PROFILES_NAME, PROFILES_NAME + "$Profile",
                TRANSFORMER_NAME, TRANSFORMER_NAME + "$1")) {
            byte[] input = syntheticGate(name.replace('.', '/'), "testfixture/contract/Caps");
            byte[] result = transformer.transform(name, null, input);
            assertSame(input, result,
                    "the transformer's own machinery must pass through untouched: " + name);
        }
        assertFalse(hostileProfiles.fired(),
                "a pass-through must not even consult the table, so the hostile profile never fires");
        assertFalse(hostileTransformer.fired(),
                "a pass-through must not even consult the table, so the hostile profile never fires");
    }

    @Test
    void reentrantTransformPassesThroughWithoutConsultingTheTable() {
        Profile ok = new Profile("fixture-reentry-ok", "testfixture.contract.GateReentry",
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glClipControl"));
        ModGlVersionProfiles.register(ok);
        byte[] input = syntheticGate("testfixture/contract/GateReentry", "testfixture/contract/Caps");
        FacetModProfileTransformer transformer = new FacetModProfileTransformer();

        assertTrue(FacetModProfileTransformer.beginTransform(),
                "the first entry on a thread owns the mark");
        try {
            assertFalse(FacetModProfileTransformer.beginTransform(),
                    "a nested entry on the same thread is a re-entry and must be refused");
            byte[] result = transformer.transform("testfixture.contract.GateReentry", null, input);
            assertSame(input, result,
                    "a re-entrant transform passes the class through untouched");
            assertFalse(ok.fired(),
                    "a re-entrant transform must not consult the table, so nothing fires");
        } finally {
            FacetModProfileTransformer.endTransform();
        }

        // With the mark cleared, the same class is judged normally again.
        byte[] result = transformer.transform("testfixture.contract.GateReentry", null, input);
        if (!asm9VisitorsSupported()) {
            // Same ASM 5.2 caveat as the contract test: the rewrite cannot be built in this
            // runtime, so the transformer fails open and the profile never reaches tryFire.
            assertSame(input, result, "with no ASM9 support the profile transformer must fail open");
            return;
        }
        assertEquals(1, Collections.frequency(instructions(result),
                "INVOKESTATIC org/soutalab/facet/core/compat/ModGlVersionProfiles.resolveAdvertisedFlag"));
        assertTrue(ok.fired(), "after the guard clears, the seat is judged and the profile fires");
    }

    @Test
    void theGuardIsPerThread() throws InterruptedException {
        assertTrue(FacetModProfileTransformer.beginTransform());
        try {
            AtomicBoolean otherThreadEntered = new AtomicBoolean(false);
            Thread other = new Thread(() -> {
                if (FacetModProfileTransformer.beginTransform()) {
                    otherThreadEntered.set(true);
                    FacetModProfileTransformer.endTransform();
                }
            });
            other.start();
            other.join();
            assertTrue(otherThreadEntered.get(),
                    "a transform on another thread is legitimate and must not be suppressed");
        } finally {
            FacetModProfileTransformer.endTransform();
        }
    }

    /** A minimal gate-shaped class: one static method reading the caps class's OpenGL45 field. */
    private static byte[] syntheticGate(String gateInternal, String capsInternal) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, gateInternal, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "read",
                "(L" + capsInternal + ";)Z", null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitFieldInsn(Opcodes.GETFIELD, capsInternal, "OpenGL45", "Z");
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** Field and method instructions of a class, as "OPCODE owner.name" lines. */
    private static List<String> instructions(byte[] bytes) {
        List<String> insns = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM5) {
                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName,
                                               String fieldDescriptor) {
                        insns.add("GETFIELD " + owner + "." + fieldName);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String methodName,
                                                String methodDescriptor, boolean isInterface) {
                        insns.add("INVOKESTATIC " + owner + "." + methodName);
                    }
                };
            }
        }, 0);
        return insns;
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
}
