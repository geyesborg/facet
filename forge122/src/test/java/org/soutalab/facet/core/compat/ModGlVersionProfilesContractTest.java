package org.soutalab.facet.core.compat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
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
 * The mod GL profile contract (GL45 advertising ruling, 2026-11-30): every declared profile's
 * required set is a subset of the converter's implemented set; a profile fires only when that
 * holds; the transformer rewrites the judgment seat only for a fired profile and leaves the
 * class byte-identical otherwise. Registration is code declaration only - this test also pins
 * that the production table holds exactly the census-backed fp2 profile.
 */
class ModGlVersionProfilesContractTest {

    @Test
    void productionProfilesSatisfyTheirContracts() {
        List<Profile> profiles = ModGlVersionProfiles.profiles();
        assertFalse(profiles.isEmpty(), "the census-backed fp2 profile must be declared");
        for (Profile profile : profiles) {
            assertEquals(List.of(), ModGlVersionProfiles.missingCommands(profile),
                    "profile " + profile.id + " requires commands the converter does not implement");
        }
    }

    @Test
    void fp2ProfileShapeMatchesTheCensus() {
        Profile fp2 = null;
        for (Profile profile : ModGlVersionProfiles.profiles()) {
            if ("fp2-opengl45".equals(profile.id)) {
                fp2 = profile;
            }
        }
        assertTrue(fp2 != null, "the fp2 profile must be declared");
        assertEquals("net.daporkchop.fp2.client.gl.OpenGL", fp2.targetClass);
        assertEquals("org/lwjgl/opengl/ContextCapabilities", fp2.capsOwner);
        assertEquals("OpenGL45", fp2.flagField);
        assertEquals("4.5", fp2.advertisedVersion);
        assertEquals(Set.of("glDispatchCompute", "glDispatchComputeIndirect",
                "glMultiDrawElementsIndirect", "glMultiDrawArraysIndirect",
                "glDrawElementsIndirect", "glMemoryBarrier", "glClipControl"), fp2.requiredCommands);
    }

    @Test
    void profileFiresOnlyWhenItsContractHolds() {
        Profile ok = new Profile("fixture-ok", "testfixture.contract.GateOk",
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glClipControl"));
        ModGlVersionProfiles.register(ok);
        assertTrue(ModGlVersionProfiles.tryFire(ok));
        assertTrue(ModGlVersionProfiles.resolveAdvertisedFlag(null, "fixture-ok"));

        Profile broken = new Profile("fixture-broken", "testfixture.contract.GateBroken",
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glDrawTransformFeedback"));
        ModGlVersionProfiles.register(broken);
        assertFalse(ModGlVersionProfiles.tryFire(broken),
                "a profile requiring an unimplemented command must not fire");
        assertFalse(ModGlVersionProfiles.resolveAdvertisedFlag(null, "fixture-broken"));
        assertEquals(List.of("glDrawTransformFeedback"), ModGlVersionProfiles.missingCommands(broken));
    }

    @Test
    void transformerRewritesTheSeatOnlyForAFiredProfile() {
        Profile ok = new Profile("fixture-seat-ok", "testfixture.contract.GateSeatOk",
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glClipControl"));
        ModGlVersionProfiles.register(ok);
        byte[] input = syntheticGate("testfixture/contract/GateSeatOk", "testfixture/contract/Caps");
        byte[] result = new FacetModProfileTransformer()
                .transform("testfixture.contract.GateSeatOk", null, input);
        if (!asm9VisitorsSupported()) {
            // The forge122 test runtime resolves ASM to launchwrapper's asm-debug-all 5.2,
            // whose ClassVisitor rejects the ASM9 api level the transformer builds its
            // visitors with, so it must fail open here; the rewrite is asserted strictly
            // wherever ASM9 visitors can be built.
            assertSame(input, result, "with no ASM9 support the profile transformer must fail open");
            return;
        }
        List<String> insns = instructions(result);
        assertEquals(1, Collections.frequency(insns,
                "INVOKESTATIC org/soutalab/facet/core/compat/ModGlVersionProfiles.resolveAdvertisedFlag"));
        assertEquals(0, Collections.frequency(insns,
                "GETFIELD testfixture/contract/Caps.OpenGL45"));
        assertTrue(ModGlVersionProfiles.resolveAdvertisedFlag(null, "fixture-seat-ok"));
    }

    @Test
    void transformerLeavesTheClassUntouchedWhenTheContractFails() {
        Profile broken = new Profile("fixture-seat-broken", "testfixture.contract.GateSeatBroken",
                "testfixture/contract/Caps", "OpenGL45", "4.5", Set.of("glDrawTransformFeedback"));
        ModGlVersionProfiles.register(broken);
        byte[] input = syntheticGate("testfixture/contract/GateSeatBroken", "testfixture/contract/Caps");
        byte[] result = new FacetModProfileTransformer()
                .transform("testfixture.contract.GateSeatBroken", null, input);
        assertSame(input, result,
                "an unfired profile must leave the gate class byte-identical, so the mod's own "
                        + "gate keeps the global answer and stops it with its reasoned message");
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
