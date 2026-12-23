package org.soutalab.facet.forge.mixin;

import net.minecraft.client.renderer.texture.DynamicTexture;
import org.junit.jupiter.api.Test;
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
    }
}
