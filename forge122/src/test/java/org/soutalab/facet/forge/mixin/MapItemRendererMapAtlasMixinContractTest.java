package org.soutalab.facet.forge.mixin;

import net.minecraft.world.storage.MapData;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The shape Mixin judges when it prepares {@code MapItemRendererMapAtlasMixin},
 * pinned for the same reason as {@link TextureManagerMapAtlasMixinContractTest}:
 * a wrong handler descriptor or a non-private introduced member is not a
 * degraded map atlas, it is a startup refusal inside a live launch.
 *
 * <p>STRUCTURAL PIN (explicit, per AGENTS.md): the handler descriptor is the
 * shape Mixin's prepare phase reads, so it is pinned by reflection over the
 * compiled class. The scheduling behaviour itself is executed and judged in
 * facet-core's {@code MapAtlasUploadSchedulerContractTest}.
 */
class MapItemRendererMapAtlasMixinContractTest {

    private static Class<?> mixinClass() throws Exception {
        return Class.forName(
                "org.soutalab.facet.forge.mixin.core.MapItemRendererMapAtlasMixin",
                false, MapItemRendererMapAtlasMixinContractTest.class.getClassLoader());
    }

    @Test
    void handlerMatchesTheVanillaDescriptorExactly() throws Exception {
        Method handler;
        try {
            handler = mixinClass().getDeclaredMethod("facet$scheduleMapAtlasUploads",
                    MapData.class, boolean.class, CallbackInfo.class);
        } catch (NoSuchMethodException wrongDescriptor) {
            fail("facet$scheduleMapAtlasUploads must declare (MapData, boolean, "
                    + "CallbackInfo) — the exact descriptor of "
                    + "MapItemRenderer.renderMap / func_191205_a");
            return;
        }
        assertTrue(Modifier.isPrivate(handler.getModifiers()),
                "the injector handler is a member the mixin introduces and must be private");
        assertEquals(void.class, handler.getReturnType());
    }
}
