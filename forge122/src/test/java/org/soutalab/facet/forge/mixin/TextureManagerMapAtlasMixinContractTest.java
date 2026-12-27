package org.soutalab.facet.forge.mixin;

import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlasWiring;
import org.soutalab.facet.forge.MapAtlasDrawSeat;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The shape Mixin judges when it prepares {@code TextureManagerMapAtlasMixin}, pinned
 * because getting it wrong does not degrade the map atlas — it kills startup.
 *
 * <p>As landed in #1832 the mixin carried two such defects, and unpatched main crashed
 * before title on every GPU. First, the helper {@code parseMapId} was package-private:
 * a member a mixin introduces must be {@code private}, or Mixin refuses the whole mixin
 * class ({@code InvalidMixinException}, the same refusal {@link MixinUniqueVisibilityTest}
 * guards for {@code @Unique} members — this helper carried no {@code @Unique}, so that
 * census never asked the question of it). Second, behind the first, the {@code @Inject}
 * handler declared its texture parameter as {@code AbstractTexture} where vanilla
 * {@code TextureManager.getDynamicTextureLocation} / {@code func_110578_a} takes
 * {@code DynamicTexture}: an injector handler's parameters must match the target
 * method's descriptor exactly, supertype included, or Mixin rejects the injection
 * ({@code InvalidInjectionException}).
 *
 * <p>STRUCTURAL PIN (explicit, per AGENTS.md): the handler descriptor and the helper's
 * visibility are the shape Mixin's prepare phase reads, and the refusal only happens
 * inside a live launch, so those two facts are pinned by reflection over the compiled
 * class. The helper itself executes below: {@code parseMapId} is invoked on the names
 * the identity seat must accept and refuse, judged by its return values.
 */
class TextureManagerMapAtlasMixinContractTest {

    private static Class<?> mixinClass() throws Exception {
        return Class.forName(
                "org.soutalab.facet.forge.mixin.core.TextureManagerMapAtlasMixin",
                false, TextureManagerMapAtlasMixinContractTest.class.getClassLoader());
    }

    @AfterEach
    void clearLifecycleState() {
        MapAtlasDrawSeat.resetAll();
    }

    @Test
    void handlerMatchesTheVanillaDescriptorExactly() throws Exception {
        Method handler;
        try {
            handler = mixinClass().getDeclaredMethod("facet$registerMapTexture",
                    String.class, DynamicTexture.class,
                    CallbackInfoReturnable.class);
        } catch (NoSuchMethodException wrongDescriptor) {
            fail("facet$registerMapTexture must declare (String, DynamicTexture, "
                    + "CallbackInfoReturnable<ResourceLocation>) — the exact descriptor of "
                    + "TextureManager.getDynamicTextureLocation / func_110578_a; a supertype "
                    + "such as AbstractTexture is an InvalidInjectionException at startup, "
                    + "not a widening Mixin accepts");
            return;
        }
        assertTrue(Modifier.isPrivate(handler.getModifiers()),
                "the injector handler is a member the mixin introduces and must be private");
        assertEquals(void.class, handler.getReturnType());

        Method deleteHandler;
        try {
            deleteHandler = mixinClass().getDeclaredMethod("facet$unregisterDeletedMapTexture",
                    ResourceLocation.class, CallbackInfo.class);
        } catch (NoSuchMethodException wrongDescriptor) {
            fail("facet$unregisterDeletedMapTexture must declare (ResourceLocation, "
                    + "CallbackInfo) — the exact descriptor of "
                    + "TextureManager.deleteTexture / func_147645_c");
            return;
        }
        assertTrue(Modifier.isPrivate(deleteHandler.getModifiers()),
                "the deleteTexture handler is a member the mixin introduces and must be private");
        assertEquals(void.class, deleteHandler.getReturnType());
    }

    @Test
    void helperIsPrivateAndParsesOnlyMapNames() throws Exception {
        Method parseMapId = mixinClass().getDeclaredMethod("parseMapId", String.class);
        assertTrue(Modifier.isPrivate(parseMapId.getModifiers()),
                "parseMapId is introduced by the mixin, so Mixin requires it private; "
                        + "package-private refuses the whole mixin at startup");
        assertTrue(Modifier.isStatic(parseMapId.getModifiers()));
        parseMapId.setAccessible(true);
        assertEquals(0, parseMapId.invoke(null, "map_0"));
        assertEquals(42, parseMapId.invoke(null, "map_42"));
        assertEquals(-1, parseMapId.invoke(null, "map_-1"),
                "a negative id is not a map the wiring may register");
        assertEquals(-1, parseMapId.invoke(null, "map_"));
        assertEquals(-1, parseMapId.invoke(null, "map_x"));
        assertEquals(-1, parseMapId.invoke(null, "lightmap"),
                "every other dynamic texture keeps the vanilla path");
        assertEquals(-1, parseMapId.invoke(null, (Object) null));
        assertEquals(7, parseMapId.invoke(null, "map_007"),
                "leading zeros stay read as written");
        assertEquals(Integer.MAX_VALUE, parseMapId.invoke(null, "map_2147483647"));
        assertEquals(-1, parseMapId.invoke(null, "map_2147483648"),
                "an overflowing id is not a map the wiring may register");
        // Spellings vanilla never builds ("map_" + id is plain ASCII
        // digits): bare Integer.parseInt accepted each of these as the
        // canonical id, so another dynamic texture could claim a real
        // map's identity. They keep the vanilla path instead.
        assertEquals(-1, parseMapId.invoke(null, "map_+42"));
        assertEquals(-1, parseMapId.invoke(null, "map_+0"));
        assertEquals(-1, parseMapId.invoke(null, "map_-0"),
                "signed zero is not the canonical map_0");
        assertEquals(-1, parseMapId.invoke(null, "map_\u0664\u0662"),
                "Arabic-Indic digits are not the canonical spelling");
        assertEquals(-1, parseMapId.invoke(null, "map_\uff14\uff12"),
                "fullwidth digits are not the canonical spelling");
        assertEquals(-1, parseMapId.invoke(null, "map_4\u0662"),
                "a mixed ASCII/non-ASCII digit id is not canonical either");
        assertEquals(-1, parseMapId.invoke(null, "map_ 42"));
        assertEquals(-1, parseMapId.invoke(null, "map_42 "));
        // Production MapItemRenderer names: "map/" + mapData.mapName, where
        // mapData.mapName is "map_<id>". The same canonical digit rules apply.
        assertEquals(0, parseMapId.invoke(null, "map/map_0"));
        assertEquals(42, parseMapId.invoke(null, "map/map_42"));
        assertEquals(7, parseMapId.invoke(null, "map/map_007"),
                "leading zeros stay read as written for production names too");
        assertEquals(Integer.MAX_VALUE, parseMapId.invoke(null, "map/map_2147483647"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_-1"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_x"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_2147483648"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_+42"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_-0"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_\u0664\u0662"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_4\u0662"));
        assertEquals(-1, parseMapId.invoke(null, "map/map/map_42"));
        assertEquals(-1, parseMapId.invoke(null, "map/lightMap"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_ 42"));
        assertEquals(-1, parseMapId.invoke(null, "map/map_42 "));
    }

    @Test
    void productionNamingAndDeletionHelpersDriveTheAtlasWiring() throws Exception {
        Method register = mixinClass().getDeclaredMethod(
                "facet$registerNamedMapTexture", String.class, int.class);
        assertTrue(Modifier.isPrivate(register.getModifiers()),
                "facet$registerNamedMapTexture is introduced by the mixin and must be private");
        assertTrue(Modifier.isStatic(register.getModifiers()));
        register.setAccessible(true);

        Method unregister = mixinClass().getDeclaredMethod(
                "facet$unregisterDeletedTextureId", int.class);
        assertTrue(Modifier.isPrivate(unregister.getModifiers()),
                "facet$unregisterDeletedTextureId is introduced by the mixin and must be private");
        assertTrue(Modifier.isStatic(unregister.getModifiers()));
        unregister.setAccessible(true);

        MapAtlasWiring wiring = MapAtlasWiring.shared();
        wiring.clear();
        int[] tile = new int[128 * 128];

        // The hook's naming adapter takes the production "map/map_<id>" form.
        register.invoke(null, "map/map_7", 41);
        assertEquals(7, wiring.mapOfTexture(41));
        assertEquals(0, wiring.onMapPixels(41, tile, 128, 128));
        assertEquals(0, wiring.slotForTexture(41));

        register.invoke(null, "lightMap", 99);
        assertEquals(-1, wiring.mapOfTexture(99),
                "another dynamic texture keeps the vanilla path");

        // Deleting a non-map texture leaves the map atlas alone.
        unregister.invoke(null, 99);
        assertEquals(7, wiring.mapOfTexture(41));

        // Deleting the map texture drops its registration, slot and dirty tile.
        unregister.invoke(null, 41);
        assertEquals(-1, wiring.mapOfTexture(41));
        assertEquals(-1, wiring.slotForTexture(41));
        assertEquals(-1, wiring.atlas().slotOf(7));
        assertTrue(wiring.drainUploads().isEmpty(),
                "a deleted map's pending tile upload must not survive");

        // A re-created map texture re-registers fresh and takes a slot on first pixels.
        register.invoke(null, "map/map_7", 42);
        assertEquals(7, wiring.mapOfTexture(42));
        assertEquals(-1, wiring.slotForTexture(42));
        assertEquals(0, wiring.onMapPixels(42, tile, 128, 128));
        assertEquals(0, wiring.slotForTexture(42));
    }
}
