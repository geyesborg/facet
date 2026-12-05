package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

/**
 * R-287 F1'/F3' (audit AUDIT-R287-TRUE-SEAT-2026-12-03 §4): the Reversed-Z
 * contract stops being ledger-only. While the clip-control ledger is in
 * GL_ZERO_TO_ONE mode the depth remap injection is skipped at all three
 * seats (translator vertex wrapper, translator geometry emit wrapper, FFP
 * generator), and the frame-head main depth clear (and deferred clear)
 * resolves to the guest's live clearDepth instead of a latched value.
 * The F2' census counts effective compareOp only in that mode.
 */
class R287ClipControlContractTest {

    private static final String REMAP = "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;";

    private static final String VSH = """
            #version 120
            varying vec2 vTexcoord;
            void main() {
                vTexcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String FSH = """
            #version 120
            varying vec2 vTexcoord;
            uniform sampler2D tex;
            void main() {
                gl_FragData[0] = texture2D(tex, vTexcoord);
            }
            """;

    private static final String FSH_FOR_GSH = """
            #version 120
            varying vec2 texcoord;
            uniform sampler2D tex;
            void main() {
                gl_FragData[0] = texture2D(tex, texcoord);
            }
            """;

    private static final String GSH = """
            #version 330
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            in vec2 vTexcoord[];
            out vec2 texcoord;
            void main() {
                for (int i = 0; i < 3; i++) {
                    texcoord = vTexcoord[i];
                    gl_Position = gl_in[i].gl_Position;
                    EmitVertex();
                }
                EndPrimitive();
            }
            """;

    @BeforeEach
    void reset() {
        ClipControlState.current().resetForTest();
        R287DepthCensus.resetForTest();
    }

    @AfterEach
    void resetAfter() {
        ClipControlState.current().resetForTest();
        R287DepthCensus.resetForTest();
    }

    private static void enterZeroToOne() {
        assertTrue(ClipControlState.current().clipControl(
                ClipControlState.LOWER_LEFT, ClipControlState.ZERO_TO_ONE));
    }

    @Test
    void translatorPairRemapFollowsTheLedger() {
        ModGlslTranslator.Result plain = ModGlslTranslator.translateDirect(VSH, FSH);
        assertTrue(plain.ok(), () -> "lowering refused: " + plain.failure());
        assertTrue(plain.vertex().contains(REMAP), "default mode keeps the remap");

        enterZeroToOne();
        ModGlslTranslator.Result zto = ModGlslTranslator.translateDirect(VSH, FSH);
        assertTrue(zto.ok(), () -> "lowering refused: " + zto.failure());
        assertFalse(zto.vertex().contains(REMAP),
                "ZERO_TO_ONE: the guest z already spans [0, w], no remap may be injected");
    }

    @Test
    void translatorGeometryEmitRemapFollowsTheLedger() {
        ModGlslTranslator.Result plain = ModGlslTranslator.translateDirect(VSH, FSH_FOR_GSH, GSH);
        assertTrue(plain.ok(), () -> "lowering refused: " + plain.failure());
        assertTrue(plain.geometry().contains(REMAP),
                "default mode keeps the geometry emit remap");

        enterZeroToOne();
        ModGlslTranslator.Result zto = ModGlslTranslator.translateDirect(VSH, FSH_FOR_GSH, GSH);
        assertTrue(zto.ok(), () -> "lowering refused: " + zto.failure());
        assertFalse(zto.geometry().contains(REMAP),
                "ZERO_TO_ONE: the emit wrapper must not remap either");
        assertTrue(zto.geometry().contains("EmitVertex();"), zto.geometry());
    }

    @Test
    void mainDepthResolutionPrefersLiveValueOnlyInZeroToOne() {
        // ZERO_TO_ONE: live guest clearDepth wins over any latched value.
        assertEquals(0.0, GllessFrameTarget.facet$resolveMainDepth(
                true, true, false, 1.0, 1.0, 0.0));
        assertEquals(0.0, GllessFrameTarget.facet$resolveMainDepth(
                true, false, false, 1.0, Double.NaN, 0.0));
        assertEquals(0.0f, GllessFrameTarget.facet$resolveDeferredDepth(true, 1.0f, 0.0));
        // Default mode: historical order - latched, then last main, then live.
        assertEquals(0.5, GllessFrameTarget.facet$resolveMainDepth(
                false, true, false, 0.5, 0.25, 1.0));
        assertEquals(0.25, GllessFrameTarget.facet$resolveMainDepth(
                false, false, false, 0.5, 0.25, 1.0));
        assertEquals(1.0, GllessFrameTarget.facet$resolveMainDepth(
                false, false, false, 0.5, Double.NaN, 1.0));
        assertEquals(0.75f, GllessFrameTarget.facet$resolveDeferredDepth(false, 0.75f, 0.0));
    }

    @Test
    void censusCountsEffectiveCompareOpOnlyInZeroToOne() {
        R287DepthCensus.noteEffectiveCompareOp(true, 3); // VK_COMPARE_OP_LESS_OR_EQUAL
        assertEquals(0, R287DepthCensus.drawsZeroToOne(),
                "outside ZERO_TO_ONE the census stays silent");

        enterZeroToOne();
        R287DepthCensus.noteEffectiveCompareOp(false, 7); // depthTest disabled
        R287DepthCensus.noteEffectiveCompareOp(true, 6); // VK_COMPARE_OP_GREATER_OR_EQUAL
        R287DepthCensus.noteEffectiveCompareOp(true, 3); // VK_COMPARE_OP_LESS_OR_EQUAL
        assertEquals(3, R287DepthCensus.drawsZeroToOne());
        assertEquals(2, R287DepthCensus.depthTestDrawsZeroToOne());
        assertEquals(3, R287DepthCensus.lastCompareOpVk());
        assertTrue(R287DepthCensus.summary().contains("r287CompareGequalFamily=1"));
        assertTrue(R287DepthCensus.summary().contains("r287CompareLequalFamily=1"));
    }
}
