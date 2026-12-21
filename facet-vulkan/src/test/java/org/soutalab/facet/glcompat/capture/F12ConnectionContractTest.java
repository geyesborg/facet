package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.FramebufferBindings;
import org.soutalab.facet.vulkan.GlsmBufferState;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F7 bundle 1 (F7-F12-CONNECT-2026-12-02): eight names the R-83 census found
 * implemented behind their GLSM doors but never reached from the capture entrance -
 * the no-op name router answered them with silence. These tests pin the connections:
 * the table rows stay SEM_NOOP (the router is the route, as with their siblings), the
 * dispatches land in the stores the doors write, and the one route whose write span
 * no layer records (glGetCompressedTexImage) is pinned to writing nothing rather
 * than an invented span. C-10 seat 1 is pinned here too: the capture entrance's
 * GL_PACK_ALIGNMENT answer reads the record, like its unpack twin always did.
 */
class F12ConnectionContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_3D = 0x806F;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_DEPTH_ATTACHMENT = 0x8D00;
    private static final int GL_RENDERBUFFER = 0x8D41;
    private static final int GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME = 0x8CD1;
    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_TEXTURE_MAX_ANISOTROPY = 0x84FE;
    private static final int GL_PACK_ALIGNMENT = 0x0D05;
    private static final int GL_UNPACK_ALIGNMENT = 0x0CF5;
    private static final int GL_COMPILE = 0x1300;

    private final DirectGlCaptureEntry stub;
    private final Method dispatch;
    private final Map<String, Integer> ids;
    private LightStateRegister register;

    F12ConnectionContractTest() throws Exception {
        var constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        this.stub = constructor.newInstance();
        this.dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        this.dispatch.setAccessible(true);
        this.ids = DirectGlCaptureEntry.ids();
    }

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        if (this.register != null) {
            this.register.close();
        }
        FramebufferBindings.current().reset();
    }

    private long call(String name, long... args) throws Exception {
        long[] slots = new long[16];
        System.arraycopy(args, 0, slots, 0, args.length);
        return (Long) this.dispatch.invoke(this.stub, DirectGlCaptureEntry.row(this.ids.get(name)), slots);
    }

    private static long fbits(float value) {
        return Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
    }

    private static Object field(Object target, String name) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static long dispatchFailuresFor(String name) throws Exception {
        var f = DirectGlCaptureCensus.class.getDeclaredField("DISPATCH_FAILURES_BY_NAME");
        f.setAccessible(true);
        Map<?, ?> byName = (Map<?, ?>) f.get(null);
        Object counter = byName.get(name);
        return counter == null ? 0L : ((AtomicLong) counter).get();
    }

    private int getIntViaEntry(int pname) throws Exception {
        ByteBuffer out = MemoryUtil.memAlloc(4);
        try {
            call("glGetIntegerv", pname, MemoryUtil.memAddress(out));
            return out.getInt(0);
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    // ------------------------------------------------------------ table contract

    @Test
    void connectedRowsStaySemNoopAndTexSubImage3DMarshalsElevenSlots() {
        String[] connected = {"glUniformBlockBinding", "glSamplerParameteri", "glSamplerParameterf",
                "glTexSubImage1D", "glTexSubImage3D", "glGenerateTextureMipmap",
                "glGetCompressedTexImage", "glNamedFramebufferRenderbuffer"};
        for (String name : connected) {
            Integer id = this.ids.get(name);
            assertNotNull(id, name + " is registered");
            GlFn row = DirectGlCaptureEntry.row(id.intValue());
            assertEquals(DirectGlCaptureEntry.SEM_NOOP, row.semantics,
                    name + " stays on the no-op row - the name router is its route");
        }
        // The shared eight slots would drop glTexSubImage3D's format, type and pixel
        // pointer before the router could see them; it marshals eleven.
        assertEquals(11, DirectGlCaptureEntry.row(this.ids.get("glTexSubImage3D")).args.length,
                "glTexSubImage3D marshals all eleven arguments");
        assertEquals(8, DirectGlCaptureEntry.row(this.ids.get("glTexSubImage1D")).args.length,
                "glTexSubImage1D keeps the shared eight");
    }

    // ------------------------------------------------------------ route behaviour

    @Test
    void uniformBlockBindingRouteRecordsTheBindingPoint() throws Exception {
        int program = DirectGlExecutor.EXECUTOR.createProgram();
        call("glUniformBlockBinding", program, 2, 5);
        Object runtime = field(DirectGlExecutor.EXECUTOR, "runtime");
        Object programStore = field(runtime, "programStore");
        Map<?, ?> programs = (Map<?, ?>) field(programStore, "programs");
        Object record = programs.get(program);
        assertNotNull(record, "the program record exists");
        Map<?, ?> points = (Map<?, ?>) field(record, "uniformBlockBindingPoints");
        assertEquals(5, points.get(2),
                "the route lands the caller's binding point in the program store");
    }

    @Test
    void samplerParameterRoutesRecordBothForms() throws Exception {
        int sampler = DirectGlExecutor.EXECUTOR.genSamplers();
        call("glSamplerParameteri", sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        call("glSamplerParameterf", sampler, GL_TEXTURE_MAX_ANISOTROPY, fbits(4.0f));
        Object runtime = field(DirectGlExecutor.EXECUTOR, "runtime");
        Object resourceStore = field(runtime, "resourceStore");
        Map<?, ?> samplers = (Map<?, ?>) field(resourceStore, "samplers");
        Object record = samplers.get(sampler);
        assertNotNull(record, "the sampler record exists");
        it.unimi.dsi.fastutil.ints.Int2IntMap intParams =
                (it.unimi.dsi.fastutil.ints.Int2IntMap) field(record, "intParams");
        it.unimi.dsi.fastutil.ints.Int2FloatMap floatParams =
                (it.unimi.dsi.fastutil.ints.Int2FloatMap) field(record, "floatParams");
        assertEquals(GL_LINEAR, intParams.get(GL_TEXTURE_MIN_FILTER),
                "the integer form lands in the sampler record");
        assertEquals(4.0f, floatParams.get(GL_TEXTURE_MAX_ANISOTROPY),
                "the float form lands as the float the caller sent, not its raw bits");
    }

    @Test
    void texSubImageRoutesReachTheirDoors() throws Exception {
        // Both doors record inside a display list (q-facet-v040-2449): under
        // recording, a dispatch that reaches the door is recorded as a complex
        // command, so no dispatch failure is noted - unlike a route that fell
        // through to the counted default, and unlike the pre-recording behavior
        // where the doors refused with an exception. Replay reaches the same
        // doors again and also runs clean.
        long before1D = dispatchFailuresFor("glTexSubImage1D");
        long before3D = dispatchFailuresFor("glTexSubImage3D");
        DisplayListManager.glNewList(9901, GL_COMPILE);
        try {
            assertTrue(DisplayListManager.isRecording());
            call("glTexSubImage1D", GL_TEXTURE_2D, 0, 0, 4, GL_RGBA, GL_UNSIGNED_BYTE, 0);
            call("glTexSubImage3D", GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2, GL_RGBA, GL_UNSIGNED_BYTE, 0);
        } finally {
            DisplayListManager.glEndList();
        }
        assertEquals(before1D, dispatchFailuresFor("glTexSubImage1D"),
                "the 1D route reaches the door, which records inside a display list");
        assertEquals(before3D, dispatchFailuresFor("glTexSubImage3D"),
                "the 3D route reaches the door, which records inside a display list");
        DisplayListManager.glCallList(9901);
        assertEquals(before1D, dispatchFailuresFor("glTexSubImage1D"),
                "replaying the recorded 1D route runs clean");
        assertEquals(before3D, dispatchFailuresFor("glTexSubImage3D"),
                "replaying the recorded 3D route runs clean");
    }

    @Test
    void texSubImageRoutesRunCleanOutsideAList() throws Exception {
        long before = dispatchFailuresFor("glTexSubImage1D") + dispatchFailuresFor("glTexSubImage3D");
        call("glTexSubImage1D", GL_TEXTURE_2D, 0, 0, 4, GL_RGBA, GL_UNSIGNED_BYTE, 0);
        call("glTexSubImage3D", GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2, GL_RGBA, GL_UNSIGNED_BYTE, 0);
        assertEquals(before, dispatchFailuresFor("glTexSubImage1D") + dispatchFailuresFor("glTexSubImage3D"),
                "with no list open the routes execute without a dispatch failure");
    }

    @Test
    void generateTextureMipmapRouteRunsClean() throws Exception {
        long before = dispatchFailuresFor("glGenerateTextureMipmap");
        int texture = DirectGlExecutor.EXECUTOR.genTextures();
        call("glGenerateTextureMipmap", texture);
        assertEquals(before, dispatchFailuresFor("glGenerateTextureMipmap"),
                "the route reaches the door and the executor without a dispatch failure");
    }

    @Test
    void getCompressedTexImageRouteWritesNothingWithoutARecordedSize() throws Exception {
        // No layer records a level's compressed size, so the route hands the door no
        // buffer: the caller's memory must come through untouched - an invented span
        // would zero over memory past the image.
        ByteBuffer pixels = MemoryUtil.memAlloc(16);
        try {
            for (int i = 0; i < 16; i++) {
                pixels.put(i, (byte) 0x5A);
            }
            long before = dispatchFailuresFor("glGetCompressedTexImage");
            call("glGetCompressedTexImage", GL_TEXTURE_2D, 0, MemoryUtil.memAddress(pixels));
            for (int i = 0; i < 16; i++) {
                assertEquals((byte) 0x5A, pixels.get(i),
                        "byte " + i + " is untouched: no span was invented for the write");
            }
            assertEquals(before, dispatchFailuresFor("glGetCompressedTexImage"),
                    "the arrival reaches the door without a dispatch failure");
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    @Test
    void namedFramebufferRenderbufferRouteAttachesAndRestoresTheDrawBinding() throws Exception {
        FramebufferBindings.current().reset();
        int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        int other = GLSMFramebuffer.glGenFramebuffers();
        int renderbuffer = GLSMFramebuffer.glGenRenderbuffers();
        GLSMFramebuffer.glBindFramebuffer(GL_FRAMEBUFFER, other);
        call("glNamedFramebufferRenderbuffer", framebuffer, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, renderbuffer);
        assertEquals(other, GLStateManager.ctx().drawFramebuffer,
                "the DSA emulation restores the draw binding it borrowed");
        GLSMFramebuffer.glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        assertEquals(renderbuffer, DirectGlExecutor.EXECUTOR.getFramebufferAttachmentParameteri(
                        GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME),
                "the renderbuffer is attached to the named framebuffer, not the bound one");
    }

    // ------------------------------------------------------------ C-10 seat 1

    @Test
    void packAlignmentAnswersTheRecordedValueNotAHardcodedFour() throws Exception {
        GlsmBufferState state = GlsmBufferState.current();
        int unpackBefore = state.unpackAlignment();
        try {
            state.pixelStore(GL_PACK_ALIGNMENT, 8);
            assertEquals(8, getIntViaEntry(GL_PACK_ALIGNMENT),
                    "GL_PACK_ALIGNMENT answers the recorded value, as GL_UNPACK_ALIGNMENT already did");
            assertEquals(unpackBefore, getIntViaEntry(GL_UNPACK_ALIGNMENT),
                    "the unpack twin still answers its own record");
        } finally {
            state.pixelStore(GL_PACK_ALIGNMENT, 4);
        }
    }
}
