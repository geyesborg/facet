package org.soutalab.facet.forge.mixin.features.textures;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.resources.IResourceManager;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The atlas stitch bracket's exception-safe close (issue #6656). {@code loadTextureAtlas} used to
 * open its batch in a HEAD inject and close it in a RETURN inject; a throw from the stitched body
 * skipped the RETURN, leaving the patch batch and the stitch trace open until the next begin.
 * The mixin now wraps the whole method with MixinExtras {@code @WrapMethod} and closes in a
 * finally. The wrapped method is invoked directly on an allocated mixin with a throwing
 * {@code Operation}: no device, no atlas, and the close is observed through a recording backend.
 */
class TextureMapStitchPhaseMixinTest {

    private static final class RecordingBackend implements FacetBackend {
        int beginCalls;
        int endCalls;
        int lastGlTextureId = -1;

        @Override
        public String getName() {
            return "recording";
        }

        @Override
        public void updateTimings() {
        }

        @Override
        public String getTransferQueueDebugString() {
            return "";
        }

        @Override
        public void delete() {
        }

        @Override
        public void beginAnimationUploads(int glTextureId) {
            this.beginCalls++;
            this.lastGlTextureId = glTextureId;
        }

        @Override
        public void endAnimationUploads() {
            this.endCalls++;
        }
    }

    @Test
    void loadTextureAtlasIsWrappedForExceptionSafeClose() throws Exception {
        Method wrapper = null;
        WrapMethod wrap = null;
        for (Method method : mixinClass().getDeclaredMethods()) {
            WrapMethod candidate = method.getAnnotation(WrapMethod.class);
            if (candidate != null) {
                wrapper = method;
                wrap = candidate;
                break;
            }
        }
        assertNotNull(wrapper, "the atlas load must carry a @WrapMethod bracket wrapper");
        assertNotNull(wrap);
        assertArrayEquals(new String[] {"loadTextureAtlas"}, wrap.method(),
                "the wrapper wraps the whole loadTextureAtlas body, HEAD/RETURN injects cannot close on throw");
        assertEquals(0, wrap.require(), "the instrument stays optional like the injector it replaced");
        assertEquals(Modifier.PRIVATE, wrapper.getModifiers() & Modifier.PRIVATE);
        assertEquals(2, wrapper.getParameterTypes().length);
        assertEquals(IResourceManager.class, wrapper.getParameterTypes()[0]);
        assertEquals(Operation.class, wrapper.getParameterTypes()[1],
                "the wrapper takes the original call as a MixinExtras Operation");
    }

    @Test
    void stitchBracketClosesUploadBatchOnceWhenLoadThrows() throws Exception {
        Object mixin = TestInstances.allocate(mixinClass());
        Method wrapper = mixinClass().getDeclaredMethod("facet$stitchBracket",
                IResourceManager.class, Operation.class);
        wrapper.setAccessible(true);
        RecordingBackend backend = new RecordingBackend();
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(backend);
            Operation<Void> throwing = new Operation<Void>() {
                @Override
                public Void call(Object... args) {
                    throw new IllegalStateException("atlas load failed");
                }
            };
            InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                    () -> wrapper.invoke(mixin, new Object[] {null, throwing}));
            assertInstanceOf(IllegalStateException.class, failure.getCause(),
                    "the atlas load failure propagates unchanged");
            assertEquals("atlas load failed", failure.getCause().getMessage());
            assertEquals(1, backend.endCalls,
                    "the finally closes the upload batch exactly once when the load throws");

            backend.endCalls = 0;
            Operation<Void> normal = new Operation<Void>() {
                @Override
                public Void call(Object... args) {
                    return null;
                }
            };
            wrapper.invoke(mixin, new Object[] {null, normal});
            assertEquals(1, backend.endCalls,
                    "the finally closes the upload batch exactly once on the normal path");
        } finally {
            FacetBackends.install(previous);
        }
    }

    @Test
    void stitchOpenAndCloseHelpersPairTheUploadBatch() throws Exception {
        Object mixin = TestInstances.allocate(mixinClass());
        Method open = mixinClass().getDeclaredMethod("facet$openStitchBatch", int.class);
        open.setAccessible(true);
        Method close = mixinClass().getDeclaredMethod("facet$closeStitchBatch");
        close.setAccessible(true);
        RecordingBackend backend = new RecordingBackend();
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(backend);
            open.invoke(null, 42);
            assertEquals(1, backend.beginCalls, "the open helper begins the batch once");
            assertEquals(42, backend.lastGlTextureId, "the atlas GL name reaches the backend");
            assertEquals(0, backend.endCalls);
            close.invoke(mixin);
            assertEquals(1, backend.endCalls, "the close helper ends the batch once");
        } finally {
            FacetBackends.install(previous);
        }
    }

    private static Class<?> mixinClass() throws Exception {
        return Class.forName(
                "org.soutalab.facet.forge.mixin.features.textures.TextureMapStitchPhaseMixin",
                false, TextureMapStitchPhaseMixinTest.class.getClassLoader());
    }
}
