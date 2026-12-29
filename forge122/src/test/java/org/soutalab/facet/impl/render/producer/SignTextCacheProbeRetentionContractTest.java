package org.soutalab.facet.impl.render.producer;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.impl.font.FacetTextLayoutCache;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A reusable lookup probe must not retain the last-asked key objects. In
 * {@link SignTextCache#split} and {@link FacetTextLayoutCache#wrap} the probe's
 * work ends at the map get - an insertion stores its own fresh key - so the
 * probe is cleared there, the rule {@code RandomEntityCache} already states
 * ("Do not retain the last-asked texture through the probe"). Retained, the
 * component/font (sign) or text (wrap) outlived eviction and invalidation: a
 * font reload drops every cached answer, but the probe kept the old objects
 * alive until the next ask.
 */
class SignTextCacheProbeRetentionContractTest {

    @BeforeEach
    void clearCache() {
        SignTextCache.invalidate();
    }

    @AfterEach
    void clearCacheAfter() {
        SignTextCache.invalidate();
    }

    @Test
    void signProbeRetainsNothingAfterMissHitOrInvalidate() throws Exception {
        FontRenderer font = fixedWidthFont(6);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc dddd");
        ITextComponent other = new TextComponentString("eeee ffff");

        List<ITextComponent> first = SignTextCache.split(component, 25, font, true, true);
        assertProbeClear("after a miss");
        assertSame(first, SignTextCache.split(component, 25, font, true, true),
                "the stored entry still answers after the probe was cleared");
        assertProbeClear("after a hit");

        List<ITextComponent> otherLines = SignTextCache.split(other, 25, font, true, true);
        assertSame(first, SignTextCache.split(component, 25, font, true, true),
                "interleaving another component does not move the first stored entry");
        assertSame(otherLines, SignTextCache.split(other, 25, font, true, true));
        assertProbeClear("after interleaved asks");

        SignTextCache.invalidate();
        assertProbeClear("after invalidate");
    }

    @Test
    void wrapProbeRetainsNothingAfterMissHitBypassOrInvalidate() throws Exception {
        FacetTextLayoutCache cache = new FacetTextLayoutCache(Thread.currentThread(), 4, 4);

        assertNull(cache.wrap("hello world", 10), "an unmeasured wrap is a miss");
        assertWrapProbeClear(cache, "after a miss");

        cache.storeWrap("hello world", 10, List.of("hello", "world"));
        assertEquals(List.of("hello", "world"), cache.wrap("hello world", 10),
                "the stored entry still answers after the probe was cleared");
        assertWrapProbeClear(cache, "after a hit");

        assertNull(cache.wrap(null, 10), "a null text bypasses");
        assertNull(cache.wrap("x".repeat(FacetTextLayoutCache.MAX_KEY_LENGTH + 1), 10),
                "an over-long text bypasses");
        assertWrapProbeClear(cache, "after bypasses");
        assertEquals(List.of("hello", "world"), cache.wrap("hello world", 10),
                "bypasses do not move the stored entry");

        cache.invalidate("test");
        assertWrapProbeClear(cache, "after invalidate");
        assertNull(cache.wrap("hello world", 10), "invalidate still drops the stored entry");
    }

    private static void assertProbeClear(String when) throws Exception {
        Object probe = field(SignTextCache.class, "PROBE").get(null);
        assertNull(field(probe.getClass(), "component").get(probe),
                "probe retains no component " + when);
        assertNull(field(probe.getClass(), "font").get(probe),
                "probe retains no font " + when);
    }

    private static void assertWrapProbeClear(FacetTextLayoutCache cache, String when) throws Exception {
        Object probe = field(FacetTextLayoutCache.class, "wrapProbe").get(cache);
        assertNull(field(probe.getClass(), "text").get(probe),
                "probe retains no text " + when);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static FontRenderer fixedWidthFont(int charWidth) {
        try {
            FixedWidthFont font = TestInstances.allocate(FixedWidthFont.class);
            font.charWidth = charWidth;
            return font;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot allocate the test font", e);
        }
    }

    /** A font whose every character measures the same width; see {@code SignTextCacheTest}. */
    private static final class FixedWidthFont extends FontRenderer {
        private int charWidth;

        private FixedWidthFont() {
            super(null, null, null, false);
        }

        @Override
        public int getCharWidth(char character) {
            return charWidth;
        }
    }
}
