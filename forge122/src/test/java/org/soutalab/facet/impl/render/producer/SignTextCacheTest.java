package org.soutalab.facet.impl.render.producer;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link SignTextCache#split}: a cached split is an answer for one exact set of inputs - the
 * component, the width, the font and the two flags {@code splitText} consumes - and must never be served for
 * another set (ledger R-244: the cache was keyed by the component alone, so the first width a sign's text was
 * split at was answered for every later width). The behavioural tests compare against the uncached oracle,
 * {@link GuiUtilRenderComponents#splitText} itself, with the cache primed under a different input first, so a
 * key missing the width, the font or {@code trimSpace} fails here; the {@code forceTextColor} dimension is
 * pinned by the key test below, because it cannot be exercised behaviourally in this JVM (see below).
 * <p>
 * The measuring font is a {@link FontRenderer} whose {@code getCharWidth} answers a constant: {@code splitText}
 * measures only through {@code getStringWidth} / {@code trimStringToWidth}, and both read nothing but
 * {@code getCharWidth} (verified against the decompiled 1.12.2 classes). It is allocated without its
 * constructor, which cannot run headless - it binds a texture and reads {@code glyph_sizes.bin} through
 * {@code Minecraft.getMinecraft()}. For the same reason every behavioural call passes
 * {@code forceTextColor=true}: with {@code false}, {@code splitText} first reads
 * {@code Minecraft.getMinecraft().gameSettings.chatColours}, which no headless test JVM can answer.
 */
class SignTextCacheTest {

    @BeforeEach
    void clearCache() {
        SignTextCache.invalidate();
    }

    @Test
    void sameTextAtTwoWidthsYieldsTwoCorrectDistinctSplits() {
        FontRenderer font = fixedWidthFont(6);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc dddd");

        List<ITextComponent> wide = SignTextCache.split(component, 1000, font, true, true);
        List<ITextComponent> narrow = SignTextCache.split(component, 25, font, true, true);

        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 1000, font, true, true)),
                lineTexts(wide));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 25, font, true, true)),
                lineTexts(narrow));
        // The fixture must actually discriminate, or the equality checks above prove nothing.
        assertEquals(1, wide.size());
        assertTrue(narrow.size() > 1, "narrow width must wrap: " + lineTexts(narrow));
        assertNotSame(wide, narrow);
    }

    @Test
    void sameTextAndWidthHitsTheCache() {
        FontRenderer font = fixedWidthFont(6);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc dddd");

        List<ITextComponent> first = SignTextCache.split(component, 25, font, true, true);
        List<ITextComponent> second = SignTextCache.split(component, 25, font, true, true);

        assertSame(first, second);
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 25, font, true, true)),
                lineTexts(first));
    }

    @Test
    void differentFontsDoNotShareSplits() {
        FontRenderer narrowFont = fixedWidthFont(6);
        FontRenderer wideFont = fixedWidthFont(60);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc dddd");

        List<ITextComponent> narrowChars = SignTextCache.split(component, 100, narrowFont, true, true);
        List<ITextComponent> wideChars = SignTextCache.split(component, 100, wideFont, true, true);

        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 100, narrowFont, true, true)),
                lineTexts(narrowChars));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 100, wideFont, true, true)),
                lineTexts(wideChars));
        assertNotSame(narrowChars, wideChars);
    }

    @Test
    void trimSpaceIsPartOfTheKey() {
        FontRenderer font = fixedWidthFont(6);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc");

        List<ITextComponent> trimmed = SignTextCache.split(component, 40, font, true, true);
        List<ITextComponent> untrimmed = SignTextCache.split(component, 40, font, false, true);

        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 40, font, true, true)),
                lineTexts(trimmed));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 40, font, false, true)),
                lineTexts(untrimmed));
        // Even where both values wrap to the same lines, each must be its own computed answer:
        // a key missing the flag would hand back the first call's list instance for the second.
        assertNotSame(trimmed, untrimmed);
    }

    @Test
    void splitKeyCoversEveryInput() {
        ITextComponent component = new TextComponentString("aaaa");
        // Same text, different object: components enter the key by identity (they are replaced, not
        // mutated, and value equality is unusable - Style.hashCode can throw), so this must not match.
        ITextComponent sameTextOtherObject = new TextComponentString("aaaa");
        FontRenderer font = fixedWidthFont(6);
        FontRenderer otherFont = fixedWidthFont(6);

        SignTextCache.SplitKey base = new SignTextCache.SplitKey(component, 40, font, true, false);
        SignTextCache.SplitKey identical = new SignTextCache.SplitKey(component, 40, font, true, false);
        assertEquals(base, identical);
        assertEquals(base.hashCode(), identical.hashCode());

        assertNotEquals(base, new SignTextCache.SplitKey(sameTextOtherObject, 40, font, true, false));
        assertNotEquals(base, new SignTextCache.SplitKey(component, 41, font, true, false));
        assertNotEquals(base, new SignTextCache.SplitKey(component, 40, otherFont, true, false));
        assertNotEquals(base, new SignTextCache.SplitKey(component, 40, font, false, false));
        assertNotEquals(base, new SignTextCache.SplitKey(component, 40, font, true, true));
    }

    @Test
    void cachedSplitHitsAllocateNoKeyAndStoredKeysStayDistinct() throws ReflectiveOperationException {
        // The sign renderer asks split() once per line of every visible sign, every frame, and almost every ask
        // is a hit. A fresh SplitKey per ask (at least 24 bytes) taxed that path for an answer already cached.
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");
        // The one-shot hit/miss report line builds a string; mark it as already printed so the window below
        // measures the lookups alone, from their first (interpreted) calls on.
        java.lang.reflect.Field reported = SignTextCache.class.getDeclaredField("reported");
        reported.setAccessible(true);
        reported.setBoolean(null, true);

        FontRenderer font = fixedWidthFont(6);
        ITextComponent first = new TextComponentString("aaaa bbbb cccc dddd");
        ITextComponent second = new TextComponentString("eeee ffff");
        // Two misses in a row: the second lookup re-sets the reusable probe, so a probe that had been stored as
        // the first entry's key would now read as the second's inputs and the first split would be lost.
        List<ITextComponent> firstLines = SignTextCache.split(first, 25, font, true, true);
        List<ITextComponent> secondLines = SignTextCache.split(second, 25, font, true, true);
        assertSame(firstLines, SignTextCache.split(first, 25, font, true, true));
        assertSame(secondLines, SignTextCache.split(second, 25, font, true, true));
        assertNotSame(firstLines, secondLines);

        long thread = Thread.currentThread().threadId();
        int asks = 100_000;
        int wrong = 0;
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int i = 0; i < asks; i++) {
            if (SignTextCache.split(first, 25, font, true, true) != firstLines) {
                wrong++;
            }
            if (SignTextCache.split(second, 25, font, true, true) != secondLines) {
                wrong++;
            }
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        assertEquals(0, wrong, "every ask must be answered with the cached split of its own inputs");
        // A key per ask costs at least 24 bytes (4.8 MB here; even the asks made before the JIT could
        // scalar-replace it are well over the bound). The bound only leaves room for the accounting calls.
        assertTrue(allocated < 32 * 1024, "the cached lookups allocated " + allocated + " bytes over "
                + (2 * asks) + " asks");
    }

    private static List<String> lineTexts(List<ITextComponent> lines) {
        List<String> texts = new ArrayList<>();
        for (ITextComponent line : lines) {
            texts.add(line.getUnformattedText());
        }
        return texts;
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

    /** A font whose every character measures the same width. Never constructed - see {@link #fixedWidthFont}. */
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
