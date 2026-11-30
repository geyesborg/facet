package org.soutalab.facet.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The GL-less hint's texture bind/active entries, pinned at both links of
 * their chain (glprobe checker residual, sol-checker-consume hunt
 * 2026-11-30). The hint used to record a raw {@code GL11.glBindTexture} /
 * {@code glActiveTexture} in the Native ledger alone, so the name never
 * reached the converter the draw samples through: the fixed-function
 * fragment key reads the GLSM unit state, and the assembler resolves
 * samplers from the binding map an excursion seeds from the shared
 * register. The measured leg had the checker uploaded as id 172 and every
 * one of its 73 UV draws still resolving bind0=13, the mirror's older name.
 * <p>
 * The static half pins the transformer's rewrite: the LWJGL natives land
 * on the hint's entries. The dynamic half calls those very entries - the
 * exact invokestatic targets the rewrite emits - and reads the ledgers
 * back: the Native last-bound record, the GLSM unit binding, and the
 * shared register the next excursion seeds from. The converter-side
 * chain (binding map, cache-gate rebind, the fixed-function draw's
 * sampler at the sink) is pinned in facet-vulkan's
 * TransformerTextureBindContractTest, which enters through the route
 * methods these entries delegate to.
 */
class FacetGllessHintTextureBindRouteTest {

    private static final String HINT = "org/soutalab/facet/core/FacetGllessHint.";
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int STALE = 13;
    private static final int CHECKER = 172;
    private static final int OTHER = 7654341;

    // ------------------------------------------------------------ static link

    @Test
    void textureNativesRouteToTheHintEntries() {
        byte[] input = syntheticGl();
        byte[] result = new FacetGllessNativeTransformer()
                .transform("org.lwjgl.opengl.GL11", null, input);
        if (!asm9VisitorsSupported()) {
            // Same environment limit as the generator route test: with no
            // ASM9 support the native transformer must fail open.
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return;
        }
        List<String> calls = methodCalls(result);
        assertEquals(1, Collections.frequency(calls, HINT + "glBindTexture (II)V"),
                "nglBindTexture routes to the hint's bind entry");
        assertEquals(1, Collections.frequency(calls, HINT + "glActiveTexture (I)V"),
                "nglActiveTexture routes to the hint's active-unit entry");
    }

    // ------------------------------------------------------------ dynamic link

    private LightStateRegister register;

    @BeforeEach
    void attachRegister() {
        register = Lane2StateMirror.current().register();
        DirectGlDispatcher.attachRegister(register);
        register.setActiveProgramId(0);
        register.setBoundTextureId(0);
        register.setKey(RenderStateKey.builder().activeTextureUnit(0).build());
    }

    @AfterEach
    void detachRegister() {
        for (int unit = 0; unit < 4; unit++) {
            FacetGllessHint.glActiveTexture(GL_TEXTURE0 + unit);
            FacetGllessHint.glBindTexture(GL_TEXTURE_2D, 0);
        }
        FacetGllessHint.glActiveTexture(GL_TEXTURE0);
        register.setBoundTextureId(0);
        register.setActiveProgramId(0);
        register.setKey(RenderStateKey.builder().activeTextureUnit(0).build());
        DirectGlDispatcher.attachRegister(null);
    }

    @Test
    void hintBindPublishesToTheRegisterAndTheGlsmUnit() {
        // The register holds the mirror's older name, the shape of the
        // measured leg: nothing but this bind can move it.
        register.setBoundTextureId(STALE);

        FacetGllessHint.glBindTexture(GL_TEXTURE_2D, CHECKER);

        assertEquals(CHECKER, NativeTextureBindings.current().lastBoundTexture(),
                "the Native last-bound record the upload/param paths read names the checker");
        assertEquals(CHECKER,
                GLStateManager.getTextures().getTextureUnitBindings(0).getBinding(),
                "the GLSM unit state the fragment key reads names the checker");
        assertEquals(CHECKER, register.boundTextureId(),
                "the bind publishes to the register the next excursion seeds from");
    }

    @Test
    void hintActiveTextureMovesTheBindTarget() {
        FacetGllessHint.glActiveTexture(GL_TEXTURE0 + 2);
        FacetGllessHint.glBindTexture(GL_TEXTURE_2D, OTHER);

        assertEquals(2, NativeTextureBindings.current().activeUnit(),
                "the Native ledger's active unit moved");
        assertEquals(OTHER,
                GLStateManager.getTextures().getTextureUnitBindings(2).getBinding(),
                "the bind landed on GLSM unit 2");
        assertEquals(2, register.key().activeTextureUnit(),
                "the excursion publishes the final active unit with the key");
        assertEquals(OTHER, register.boundTextureId(),
                "and the binding of that unit publishes with it");
    }

    // ------------------------------------------------------------ synthetic GL

    /** A minimal LWJGL-shaped class holding the texture natives, and nothing else. */
    private static byte[] syntheticGl() {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "org/lwjgl/opengl/GL11", null,
                "java/lang/Object", null);
        nativeMethod(writer, "nglBindTexture", "(II)V");
        nativeMethod(writer, "nglActiveTexture", "(I)V");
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

    /** Whether this runtime's ASM accepts ASM9 visitors (see the generator route test). */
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
