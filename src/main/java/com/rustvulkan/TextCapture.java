package com.rustvulkan;

import java.util.Locale;

import com.rustvulkan.mixin.FontRendererAccessor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;

/** Native text: {@code FontRenderer.renderString} lays the string out here and
 * feeds each glyph straight into the semantic glyph path (Rust expands the
 * quads from the shipped metrics), then the vanilla call is cancelled — no
 * per-glyph GL runs. Java still does the layout because callers use the end
 * x that {@code drawString} returns. Bidi text and strikethrough/underline
 * ({@code §m}/{@code §n}) keep vanilla's per-glyph path, which stays captured. */
public final class TextCapture {
    /** {@code FontRenderer.renderChar}'s default-font table. */
    private static final String ASCII = "\u00c0\u00c1\u00c2\u00c8\u00ca\u00cb\u00cd\u00d3\u00d4\u00d5\u00da\u00df\u00e3\u00f5\u011f\u0130\u0131\u0152\u0153\u015e\u015f\u0174\u0175\u017e\u0207\u0000\u0000\u0000\u0000\u0000\u0000\u0000 !\"#$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~\u0000\u00c7\u00fc\u00e9\u00e2\u00e4\u00e0\u00e5\u00e7\u00ea\u00eb\u00e8\u00ef\u00ee\u00ec\u00c4\u00c5\u00c9\u00e6\u00c6\u00f4\u00f6\u00f2\u00fb\u00f9\u00ff\u00d6\u00dc\u00f8\u00a3\u00d8\u00d7\u0192\u00e1\u00ed\u00f3\u00fa\u00f1\u00d1\u00aa\u00ba\u00bf\u00ae\u00ac\u00bd\u00bc\u00a1\u00ab\u00bb\u2591\u2592\u2593\u2502\u2524\u2561\u2562\u2556\u2555\u2563\u2551\u2557\u255d\u255c\u255b\u2510\u2514\u2534\u252c\u251c\u2500\u253c\u255e\u255f\u255a\u2554\u2569\u2566\u2560\u2550\u256c\u2567\u2568\u2564\u2565\u2559\u2558\u2552\u2553\u256b\u256a\u2518\u250c\u2588\u2584\u258c\u2590\u2580\u03b1\u03b2\u0393\u03c0\u03a3\u03c3\u03bc\u03c4\u03a6\u0398\u03a9\u03b4\u221e\u2205\u2208\u2229\u2261\u00b1\u2265\u2264\u2320\u2321\u00f7\u2248\u00b0\u2219\u00b7\u221a\u207f\u00b2\u25a0\u0000";
    private static final String CODES = "0123456789abcdefklmnor";
    private static final ResourceLocation[] UNICODE_PAGES = new ResourceLocation[256];

    /** Vanilla's style fields: reset by {@code resetStyles}, and — like vanilla —
     * carried from the shadow pass into the main pass. */
    private static boolean random;
    private static boolean bold;
    private static boolean italic;
    private static boolean strike;
    private static boolean underline;
    /** Current color packed for the Java pipeline (r in bits 0..7 through a in
     * bits 24..31). The semantic path knows the color because it sets it. */
    private static int javaRgba;
    /** Whether the Java backend consumes this string's glyphs: snapshotted at
     * {@code renderString} entry, since the overlay scope cannot change mid-string. */
    private static boolean javaActive;
    /** Whether this string's glyphs go to the world mesh floor. */
    private static boolean worldText;

    private TextCapture() {
    }

    private static int packRgba(int r, int g, int b, int a) {
        return r | g << 8 | b << 16 | a << 24;
    }

    public static void resetStyles() {
        random = false;
        bold = false;
        italic = false;
        strike = false;
        underline = false;
    }

    /** Vanilla's {@code bidiReorder}: ICU4J shapes Arabic and reorders to
     * visual order before any layout happens. Pure text processing — no GL —
     * so the semantic path runs the identical reorder and the rest of the
     * pipeline never knows. */
    private static String bidiReorder(String text) {
        try {
            com.ibm.icu.text.Bidi bidi = new com.ibm.icu.text.Bidi(
                    new com.ibm.icu.text.ArabicShaping(8).shape(text), 127);
            bidi.setReorderingMode(0);
            return bidi.writeReordered(2);
        } catch (com.ibm.icu.text.ArabicShapingException invalid) {
            return text;
        }
    }

    /** Returns {@code renderString}'s end x, or null when vanilla must render. */
    public static Integer renderString(FontRenderer font, String text, float x, float y, int color, boolean shadow) {
        if (text == null || font.getClass() != FontRenderer.class) {
            return null;
        }
        if (font.getBidiFlag()) {
            text = bidiReorder(text);
        }
        FontRendererAccessor fields = (FontRendererAccessor) font;
        GuiCapture.fontMetrics(fields.rvCharWidth(), fields.rvGlyphWidth());
        javaActive = JavaText.active();
        // Text drawn in the world (a mod's floating label, a waypoint name, a
        // tile entity's readout): not GUI text, and not a nameplate or sign,
        // which have their own collectors. Its glyphs become world quads under
        // the GL state of the moment.
        worldText = !javaActive && JavaWorldMesh.textWanted()
                && !NameplateCapture.collecting() && !SignTextCapture.collecting();
        if (!GuiCapture.textReady() && !javaActive && !worldText) {
            return null;
        }
        if (javaActive) {
            // Mods position text through the matrix stack (minimap scaling,
            // item overlays, title zoom): the affine rides each glyph into the
            // shader, matching what the fixed-function pipeline would compute.
            JavaText.setTransform(com.rustvulkan.gl.GlState.modelview());
        }
        if ((color & 0xFC000000) == 0) {
            color |= 0xFF000000;
        }
        if (shadow) {
            color = (color & 0xFCFCFC) >> 2 | color & 0xFF000000;
        }
        float r = (color >> 16 & 255) / 255.0F;
        float g = (color >> 8 & 255) / 255.0F;
        float b = (color & 255) / 255.0F;
        float a = (color >> 24 & 255) / 255.0F;
        GlStateManager.color(r, g, b, a);
        int alphaByte = color >>> 24;
        javaRgba = packRgba(color >> 16 & 255, color >> 8 & 255, color & 255, alphaByte);
        boolean unicode = font.getUnicodeFlag();
        int[] colorCode = fields.rvColorCode();
        float px = x;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 167 && i + 1 < text.length()) {
                int code = CODES.indexOf(String.valueOf(text.charAt(i + 1)).toLowerCase(Locale.ROOT).charAt(0));
                if (code < 16) {
                    resetStyles();
                    int index = (code < 0 ? 15 : code) + (shadow ? 16 : 0);
                    int rgb = colorCode[index];
                    GlStateManager.color((rgb >> 16) / 255.0F, (rgb >> 8 & 255) / 255.0F, (rgb & 255) / 255.0F, a);
                    javaRgba = packRgba(rgb >> 16, rgb >> 8 & 255, rgb & 255, alphaByte);
                } else if (code == 16) {
                    random = true;
                } else if (code == 17) {
                    bold = true;
                } else if (code == 18) {
                    strike = true;
                } else if (code == 19) {
                    underline = true;
                } else if (code == 20) {
                    italic = true;
                } else if (code == 21) {
                    resetStyles();
                    GlStateManager.color(r, g, b, a);
                    javaRgba = packRgba(color >> 16 & 255, color >> 8 & 255, color & 255, alphaByte);
                }
                i++;
                continue;
            }
            int index = ASCII.indexOf(c);
            if (random && index != -1) {
                int width = font.getCharWidth(c);
                char swap;
                do {
                    index = font.fontRandom.nextInt(ASCII.length());
                    swap = ASCII.charAt(index);
                } while (width != font.getCharWidth(swap));
                c = swap;
            }
            float step = unicode ? 0.5F : 1.0F;
            boolean offset = (c == 0 || index == -1 || unicode) && shadow;
            float gx = offset ? px - step : px;
            float gy = offset ? y - step : y;
            float advance = glyph(fields, c, index, unicode, gx, gy);
            if (bold) {
                glyph(fields, c, index, unicode, gx + step, gy);
                advance++;
            }
            if (strike) {
                // Vanilla renderStringAtPos: untextured 1px lines per glyph in
                // the current color. FONT_HEIGHT/2 is integer-divided (9/2=4).
                line(px, y + 3, px + advance, y + 4);
            }
            if (underline) {
                line(px - 1, y + 8, px + advance, y + 9);
            }
            px += (int) advance;
        }
        return (int) px;
    }

    /** One strike/underline line: a semantic rect in both backends, in the
     * vanilla ARGB both rect paths take. */
    private static void line(float x0, float y0, float x1, float y1) {
        int argb = (javaRgba & 0xff00ff00) | (javaRgba & 0xff) << 16 | javaRgba >>> 16 & 0xff;
        if (javaActive) {
            JavaText.rect(x0, y0, x1, y1, argb);
        }
        GuiCapture.rect(GuiCapture.RECT_SOLID, x0, y0, x1, y1, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, argb, argb);
    }

    /** {@code renderChar}: binds the glyph's page and emits it; returns the advance. */
    private static float glyph(FontRendererAccessor font, char c, int index, boolean unicode, float x, float y) {
        if (c == ' ') {
            return 4.0F;
        }
        int flags = italic ? 2 : 0;
        if (index != -1 && !unicode) {
            Minecraft.getMinecraft().getTextureManager().bindTexture(font.rvLocationFontTexture());
            int packed = index | ((1 | flags) << 16);
            GuiCapture.glyph(packed, x, y);
            if (javaActive) {
                JavaText.glyph(packed, x, y, javaRgba);
            } else if (worldText) {
                // renderDefaultChar's quad: an 8x8 cell of the 16x16 sheet.
                float shear = italic ? 1.0F : 0.0F;
                float wide = font.rvCharWidth()[index] - 1.01F;
                float u = index % 16 * 8;
                float v = index / 16 * 8;
                JavaWorldMesh.glyph(x, y, wide, shear, u / 128.0F, v / 128.0F, (u + wide) / 128.0F,
                        (v + 7.99F) / 128.0F);
            }
            return font.rvCharWidth()[index];
        }
        int bounds = font.rvGlyphWidth()[c] & 255;
        if (bounds == 0) {
            return 0.0F;
        }
        Minecraft.getMinecraft().getTextureManager().bindTexture(unicodePage(c / 256));
        int packed = c | (flags << 16);
        GuiCapture.glyph(packed, x, y);
        if (javaActive) {
            JavaText.glyph(packed, x, y, javaRgba);
        } else if (worldText) {
            // renderUnicodeChar's quad: a 16x16 cell of the page, drawn half size.
            float shear = italic ? 1.0F : 0.0F;
            float left = bounds >>> 4;
            float span = (bounds & 15) + 1 - left - 0.02F;
            float u = c % 16 * 16 + left;
            float v = (c & 255) / 16 * 16;
            JavaWorldMesh.glyph(x, y, span / 2.0F, shear, u / 256.0F, v / 256.0F, (u + span) / 256.0F,
                    (v + 15.98F) / 256.0F);
        }
        return ((bounds & 15) + 1 - (bounds >>> 4)) / 2.0F + 1.0F;
    }

    private static ResourceLocation unicodePage(int page) {
        ResourceLocation location = UNICODE_PAGES[page];
        if (location == null) {
            location = new ResourceLocation(String.format("textures/font/unicode_page_%02x.png", page));
            UNICODE_PAGES[page] = location;
        }
        return location;
    }

}
