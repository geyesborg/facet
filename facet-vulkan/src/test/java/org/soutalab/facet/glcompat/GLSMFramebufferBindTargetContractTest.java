package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.FramebufferBindings;

/**
 * glBindFramebuffer accepts only GL_FRAMEBUFFER, GL_DRAW_FRAMEBUFFER and
 * GL_READ_FRAMEBUFFER. Any other target is GL_INVALID_ENUM and must neither bump the
 * binding serial nor register/select a raw framebuffer, matching the backend controller's
 * documented no-change behavior for an undefined binding point.
 */
final class GLSMFramebufferBindTargetContractTest {

    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int GL_READ_FRAMEBUFFER = 0x8CA8;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int BAD_TARGET = 0x0DE1;

    @Test
    void invalidFramebufferTargetIsRefusedWithoutMutatingBindingsOrBackendTarget() throws Exception {
        FramebufferBindings bindings = FramebufferBindings.current();
        int savedDraw = bindings.drawFramebuffer();
        int savedRead = bindings.readFramebuffer();
        GLContextState ctx = GLStateManager.ctx();
        int savedCtxDraw = ctx.drawFramebuffer;
        int savedCtxRead = ctx.readFramebuffer;
        LightStateRegister previousRegister = DirectGlDispatcher.register();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previousEntry = installed.get(null);
        try {
            var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            installed.set(null, ctor.newInstance());
            DirectGlDispatcher.attachRegister(null);
            bindings.reset();
            DirectGlExecutor.EXECUTOR.getError();

            DirectGlCaptureEntry.bindFramebufferRoute(GL_FRAMEBUFFER, 10);
            assertEquals(10, bindings.drawFramebuffer(), "premise: the draw binding landed");
            assertEquals(10, bindings.readFramebuffer(), "premise: the read binding landed");
            assertEquals(10, ctx.drawFramebuffer, "premise: the GLSM draw target landed");
            assertEquals(10, ctx.readFramebuffer, "premise: the GLSM read target landed");
            long serial = bindings.bindSerial();

            DirectGlExecutor.EXECUTOR.getError();
            DirectGlCaptureEntry.bindFramebufferRoute(BAD_TARGET, 20);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the raw framebuffer route must record GL_INVALID_ENUM");
            assertEquals(serial, bindings.bindSerial(),
                    "an invalid target must not bump the binding serial");
            assertEquals(10, bindings.drawFramebuffer(), "an invalid target must leave the draw binding");
            assertEquals(10, bindings.readFramebuffer(), "an invalid target must leave the read binding");
            assertEquals(10, ctx.drawFramebuffer, "an invalid target must leave the backend draw target");
            assertEquals(10, ctx.readFramebuffer, "an invalid target must leave the backend read target");

            DirectGlExecutor.EXECUTOR.getError();
            call("glBindFramebuffer", BAD_TARGET, 20);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the capture framebuffer dispatch must record GL_INVALID_ENUM");
            assertEquals(serial, bindings.bindSerial(),
                    "the capture invalid target must not bump the binding serial");
            assertEquals(10, bindings.drawFramebuffer(), "the capture invalid target must leave the draw binding");
            assertEquals(10, bindings.readFramebuffer(), "the capture invalid target must leave the read binding");
            assertEquals(10, ctx.drawFramebuffer, "the capture invalid target must leave the draw target");
            assertEquals(10, ctx.readFramebuffer, "the capture invalid target must leave the read target");

            DirectGlExecutor.EXECUTOR.getError();
            GLSMFramebuffer.glBindFramebuffer(BAD_TARGET, 20);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the GLSM framebuffer seat must record GL_INVALID_ENUM");
            assertEquals(10, ctx.drawFramebuffer, "the GLSM invalid target must leave the draw target");
            assertEquals(10, ctx.readFramebuffer, "the GLSM invalid target must leave the read target");
        } finally {
            installed.set(null, previousEntry);
            DirectGlDispatcher.attachRegister(previousRegister);
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, savedCtxDraw);
            GLSMFramebuffer.glBindFramebuffer(GL_READ_FRAMEBUFFER, savedCtxRead);
            bindings.reset();
            if (savedDraw != 0 || savedRead != 0) {
                bindings.bind(GL_DRAW_FRAMEBUFFER, savedDraw);
                bindings.bind(GL_READ_FRAMEBUFFER, savedRead);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static void call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
