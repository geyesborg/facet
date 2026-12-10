package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;

/**
 * q-1175: stencil-separate state was written to the GLSM StencilState ledger on
 * every route, but the capture entrance's scalar query answered only
 * GL_STENCIL_BACK_WRITEMASK (hardcoded 0xFF) and left the other stencil pnames
 * unanswered, and GLSMQueries had no back-face cases. Both entrances now read
 * the same ledger, so a Separate setter's back-face program reads back as set.
 */
final class StencilSeparateReadbackContractTest {

    private static final int GL_FRONT = 0x0404;
    private static final int GL_BACK = 0x0405;
    private static final int GL_ALWAYS = 0x0207;
    private static final int GL_KEEP = 0x1E00;

    private Object previousEntry;

    @BeforeEach
    void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        previousEntry = installed.get(null);
        installed.set(null, ctor.newInstance());
    }

    @AfterEach
    void restore() throws Exception {
        // Back to GL defaults so no other test inherits this program.
        GLSMDepthStencilAlpha.glStencilFunc(GL_ALWAYS, 0, 0xFFFFFFFF);
        GLSMDepthStencilAlpha.glStencilOp(GL_KEEP, GL_KEEP, GL_KEEP);
        GLSMDepthStencilAlpha.glStencilMask(0xFFFFFFFF);
        GLSMDepthStencilAlpha.glClearStencil(0);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previousEntry);
    }

    @Test
    void separateBackProgramReadsBackOnBothEntrances() {
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL_FRONT, 0x0202, 3, 0x7F); // GL_EQUAL
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL_BACK, 0x0205, 9, 0x3F); // GL_NOTEQUAL
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL_BACK, 0x1E01, 0x1E02, 0x1E03);
        GLSMDepthStencilAlpha.glStencilMaskSeparate(GL_BACK, 0x0F);
        GLSMDepthStencilAlpha.glClearStencil(7);

        // Capture entrance (transformer hint door).
        assertEquals(0x0202, DirectGlCaptureEntry.getInteger(0x0B92), "GL_STENCIL_FUNC");
        assertEquals(3, DirectGlCaptureEntry.getInteger(0x0B97), "GL_STENCIL_REF");
        assertEquals(0x7F, DirectGlCaptureEntry.getInteger(0x0B93), "GL_STENCIL_VALUE_MASK");
        assertEquals(0x0205, DirectGlCaptureEntry.getInteger(0x8800), "GL_STENCIL_BACK_FUNC");
        assertEquals(9, DirectGlCaptureEntry.getInteger(0x8CA3), "GL_STENCIL_BACK_REF");
        assertEquals(0x3F, DirectGlCaptureEntry.getInteger(0x8CA4), "GL_STENCIL_BACK_VALUE_MASK");
        assertEquals(0x1E01, DirectGlCaptureEntry.getInteger(0x8801), "GL_STENCIL_BACK_FAIL");
        assertEquals(0x1E02, DirectGlCaptureEntry.getInteger(0x8802), "GL_STENCIL_BACK_PASS_DEPTH_FAIL");
        assertEquals(0x1E03, DirectGlCaptureEntry.getInteger(0x8803), "GL_STENCIL_BACK_PASS_DEPTH_PASS");
        assertEquals(0x0F, DirectGlCaptureEntry.getInteger(0x8CA5),
                "GL_STENCIL_BACK_WRITEMASK answers the recorded mask, not the hardcoded 0xFF");
        assertEquals(7, DirectGlCaptureEntry.getInteger(0x0B91), "GL_STENCIL_CLEAR_VALUE");

        // GLSM entrance agrees, back face included.
        assertEquals(0x0205, GLSMQueries.glGetInteger(0x8800), "GLSM GL_STENCIL_BACK_FUNC");
        assertEquals(9, GLSMQueries.glGetInteger(0x8CA3), "GLSM GL_STENCIL_BACK_REF");
        assertEquals(0x0F, GLSMQueries.glGetInteger(0x8CA5), "GLSM GL_STENCIL_BACK_WRITEMASK");
    }

    @Test
    void unseparatedSetterRestoresBackFace() {
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL_BACK, 0x0205, 9, 0x3F);
        // Front already holds these values; the unseparated call must still write
        // both faces (its cache check used to compare only the front and drop it).
        GLSMDepthStencilAlpha.glStencilFunc(GL_ALWAYS, 0, 0xFFFFFFFF);
        assertEquals(GL_ALWAYS, DirectGlCaptureEntry.getInteger(0x8800),
                "unseparated glStencilFunc restores the back face");
        assertEquals(0, DirectGlCaptureEntry.getInteger(0x8CA3), "back ref restored");

        GLSMDepthStencilAlpha.glStencilMaskSeparate(GL_BACK, 0x0F);
        GLSMDepthStencilAlpha.glStencilMask(0xFFFFFFFF);
        assertEquals(0xFFFFFFFF, DirectGlCaptureEntry.getInteger(0x8CA5),
                "unseparated glStencilMask restores the back write mask");
    }
}
