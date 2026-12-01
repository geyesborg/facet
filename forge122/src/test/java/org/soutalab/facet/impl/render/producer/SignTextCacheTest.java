package org.soutalab.facet.impl.render.producer;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.Style;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link SignTextCache#split}: a cached split is an answer for one exact set of inputs - the
 * component, the width, the font and the two flags {@code splitText} consumes - and must never be served for
 * another set (ledger R-244: the cache was keyed by the component alone, so the first width a sign's text was
 * split at was answered for every later width). Every assertion compares against the uncached oracle,
 * {@link GuiUtilRenderComponents#splitText} itself, with the cache primed under a different input first, so a
 * key missing any one input fails here.
 * <p>
 * The measuring font is a {@link FontRenderer} whose {@code getCharWidth} answers a constant: {@code splitText}
 * measures only through {@code getStringWidth} / {@code trimStringToWidth}, and both read nothing but
 * {@code getCharWidth} (verified against the decompiled 1.12.2 classes). It is allocated without its
 * constructor, which cannot run headless - it binds a texture and reads {@code glyph_sizes.bin} through
 * {@code Minecraft.getMinecraft()}.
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

        List<ITextComponent> wide = SignTextCache.split(component, 1000, font, true, false);
        List<ITextComponent> narrow = SignTextCache.split(component, 25, font, true, false);

        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 1000, font, true, false)),
                lineTexts(wide));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 25, font, true, false)),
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

        List<ITextComponent> first = SignTextCache.split(component, 25, font, true, false);
        List<ITextComponent> second = SignTextCache.split(component, 25, font, true, false);

        assertSame(first, second);
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 25, font, true, false)),
                lineTexts(first));
    }

    @Test
    void differentFontsDoNotShareSplits() {
        FontRenderer narrowFont = fixedWidthFont(6);
        FontRenderer wideFont = fixedWidthFont(60);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc dddd");

        List<ITextComponent> narrowChars = SignTextCache.split(component, 100, narrowFont, true, false);
        List<ITextComponent> wideChars = SignTextCache.split(component, 100, wideFont, true, false);

        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 100, narrowFont, true, false)),
                lineTexts(narrowChars));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 100, wideFont, true, false)),
                lineTexts(wideChars));
        assertNotSame(narrowChars, wideChars);
    }

    @Test
    void flagsArePartOfTheKey() {
        FontRenderer font = fixedWidthFont(6);
        ITextComponent component = new TextComponentString("aaaa bbbb cccc");
        component.setStyle(new Style().setColor(TextFormatting.RED));

        List<ITextComponent> keepColor = SignTextCache.split(component, 40, font, true, false);
        List<ITextComponent> forceColor = SignTextCache.split(component, 40, font, true, true);
        List<ITextComponent> noTrim = SignTextCache.split(component, 40, font, false, false);

        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 40, font, true, false)),
                lineTexts(keepColor));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 40, font, true, true)),
                lineTexts(forceColor));
        assertEquals(lineTexts(GuiUtilRenderComponents.splitText(component, 40, font, false, false)),
                lineTexts(noTrim));
        // Even where two flag values wrap to the same lines, each must be its own computed answer:
        // a key missing a flag would hand back the first call's list instance for the others.
        assertNotSame(keepColor, forceColor);
        assertNotSame(keepColor, noTrim);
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
            Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Unsafe unsafe = (Unsafe) theUnsafe.get(null);
            FixedWidthFont font = (FixedWidthFont) unsafe.allocateInstance(FixedWidthFont.class);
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
