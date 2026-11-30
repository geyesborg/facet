package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.celtium.glcompat.capture.GlFn;
import org.soutalab.celtium.vulkan.GlsmNameLedger;
import org.soutalab.celtium.vulkan.GlsmNameLedger.NameKind;

/**
 * The typed name ledger contracts (ds2 section C, design ROVER-3-GLIS-TYPED-LEDGER,
 * ruling 2026-11-30): glIs* answers are kind-aware where the name ledger carries a
 * kind tag, and flat where it does not.
 * <ul>
 *   <li>A name issued as one object family answers only its own family's query:
 *   glIsShader of a program name and glIsTexture of a buffer name are false. The
 *   flat union used to answer true to all of them.</li>
 *   <li>An untagged name keeps the flat existence answer (UNKNOWN falls back), so
 *   classification can land seat by seat without flipping live names to false.</li>
 *   <li>The tag is a second axis: {@code isLive} (the Q-6 existence answer) is
 *   untouched by tagging, and the tag falls with the name on removeName.</li>
 * </ul>
 * The hint-side answers are pinned in forge122 (CeltiumGllessHintTypedQueryTest).
 */
class GlisTypedLedgerContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;

    // ------------------------------------------------------------ ledger axis

    @Test
    void tagsAreASecondAxisNextToExistence() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int tagged = 970_101;
        int untagged = 970_102;
        try {
            ledger.addName(tagged, NameKind.TEXTURE);
            ledger.addName(untagged);
            assertEquals(NameKind.TEXTURE, ledger.kindOf(tagged),
                    "a name registered with a kind reads it back");
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(untagged),
                    "a name registered without a kind stays untagged");
            assertTrue(ledger.isLive(tagged) && ledger.isLive(untagged),
                    "isLive stays the flat union answer whatever the tags say (Q-6)");
        } finally {
            ledger.removeName(tagged);
            ledger.removeName(untagged);
        }
        assertEquals(NameKind.UNKNOWN, ledger.kindOf(tagged),
                "the tag falls with the name on removeName");
    }

    @Test
    void kindTablesClassifyNamesAndLeaveTheRestUnclassified() {
        assertEquals(NameKind.TEXTURE, GlsmNameLedger.kindForGenerateName("glGenTextures"));
        assertEquals(NameKind.TEXTURE, GlsmNameLedger.kindForGenerateName("glCreateTextures"));
        assertEquals(NameKind.BUFFER, GlsmNameLedger.kindForGenerateName("glGenBuffers"));
        assertEquals(NameKind.FRAMEBUFFER,
                GlsmNameLedger.kindForGenerateName("glGenFramebuffersEXT"));
        assertEquals(NameKind.QUERY, GlsmNameLedger.kindForGenerateName("glGenQueriesARB"));
        assertEquals(NameKind.PROGRAM_PIPELINE,
                GlsmNameLedger.kindForGenerateName("glCreateProgramPipelines"));
        assertNull(GlsmNameLedger.kindForGenerateName("glGenLists"),
                "display-list names live in the GLSM allocator's space (C3), not the ledger");
        assertNull(GlsmNameLedger.kindForGenerateName("glFenceSync"),
                "syncs live in the 64-bit sync set, not the int kind table");

        assertEquals(NameKind.SHADER, GlsmNameLedger.kindForQueryName("glIsShader"));
        assertEquals(NameKind.PROGRAM, GlsmNameLedger.kindForQueryName("glIsProgram"));
        assertEquals(NameKind.FRAMEBUFFER, GlsmNameLedger.kindForQueryName("glIsFramebufferEXT"));
        assertEquals(NameKind.BUFFER, GlsmNameLedger.kindForQueryName("glIsBufferARB"));
        assertNull(GlsmNameLedger.kindForQueryName("glIsList"),
                "glIsList answers from the GLSM allocator's space, not the ledger");
        assertNull(GlsmNameLedger.kindForQueryName("glIsSync"),
                "glIsSync answers from the 64-bit sync set, not the int kind table");
    }

    // ------------------------------------------------------------ entry answers

    @Test
    void familyNamesAnswerOnlyTheirOwnQuery() throws Exception {
        installEntry();
        GlsmNameLedger ledger = GlsmNameLedger.current();
        long shader = 0;
        long program = 0;
        long programV = 0;
        try {
            shader = call("glCreateShader", GL_VERTEX_SHADER);
            program = call("glCreateProgram");
            programV = call("glCreateShaderProgramv", GL_VERTEX_SHADER, 0, 0);
            assertEquals(NameKind.SHADER, ledger.kindOf((int) shader),
                    "the glCreateShader seat tags its name as a shader");
            assertEquals(NameKind.PROGRAM, ledger.kindOf((int) program),
                    "the glCreateProgram seat tags its name as a program");
            assertEquals(NameKind.PROGRAM, ledger.kindOf((int) programV),
                    "the glCreateShaderProgramv seat tags its name as a program");

            assertEquals(1L, call("glIsShader", shader), "a shader answers glIsShader true");
            assertEquals(0L, call("glIsProgram", shader),
                    "a shader name no longer answers glIsProgram true");
            assertEquals(0L, call("glIsTexture", shader),
                    "a shader name no longer answers glIsTexture true");
            assertEquals(1L, call("glIsProgram", program), "a program answers glIsProgram true");
            assertEquals(0L, call("glIsShader", program),
                    "a program name no longer answers glIsShader true");
            assertEquals(1L, call("glIsProgram", programV),
                    "a glCreateShaderProgramv name answers glIsProgram true");
            assertEquals(0L, call("glIsShader", programV),
                    "a glCreateShaderProgramv name does not answer glIsShader true");
        } finally {
            ledger.removeName((int) shader);
            ledger.removeName((int) program);
            ledger.removeName((int) programV);
            uninstallEntry();
        }
    }

    @Test
    void arrayGeneratedNamesCarryTheirKind() throws Exception {
        installEntry();
        GlsmNameLedger ledger = GlsmNameLedger.current();
        ByteBuffer out = MemoryUtil.memAlloc(8);
        long texture = 0;
        long buffer = 0;
        try {
            long address = MemoryUtil.memAddress(out);
            call("glGenTextures", 1, address);
            texture = MemoryUtil.memGetInt(address);
            call("glGenBuffers", 1, address);
            buffer = MemoryUtil.memGetInt(address);

            assertEquals(NameKind.TEXTURE, ledger.kindOf((int) texture),
                    "the glGenTextures seat tags its names as textures");
            assertEquals(NameKind.BUFFER, ledger.kindOf((int) buffer),
                    "the glGenBuffers seat tags its names as buffers");
            assertEquals(1L, call("glIsTexture", texture), "a texture answers glIsTexture true");
            assertEquals(0L, call("glIsBuffer", texture),
                    "a texture name no longer answers glIsBuffer true");
            assertEquals(1L, call("glIsBuffer", buffer), "a buffer answers glIsBuffer true");
            assertEquals(0L, call("glIsTexture", buffer),
                    "a buffer name no longer answers glIsTexture true");
        } finally {
            ledger.removeName((int) texture);
            ledger.removeName((int) buffer);
            MemoryUtil.memFree(out);
            uninstallEntry();
        }
    }

    @Test
    void untaggedNamesKeepTheFlatAnswerAndDeletedNamesStop() throws Exception {
        installEntry();
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int untagged = 970_201;
        try {
            ledger.addName(untagged);
            assertEquals(1L, call("glIsTexture", untagged),
                    "an untagged live name keeps the flat answer: any glIs* is true");
            assertEquals(1L, call("glIsBuffer", untagged),
                    "an untagged live name keeps the flat answer: any glIs* is true");
            ledger.removeName(untagged);
            assertEquals(0L, call("glIsTexture", untagged),
                    "a retired name answers false again");
        } finally {
            ledger.removeName(untagged);
            uninstallEntry();
        }
    }

    // ------------------------------------------------------- entry driving
    // Same reflection harness as SyncNameWindowContractTest.

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    private static long call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        Object result = dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
        return (Long) result;
    }
}
