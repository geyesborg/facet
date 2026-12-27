package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The upload-caller census in {@link TextureUtilMixin} prints each frame's
 * simple class name: the text after the last dot, appended from bounds
 * instead of compiling the {@code .*\.} regex and copying the stripped name
 * out per frame. A name containing a line terminator keeps the original
 * {@code replaceAll} ruling whole, because the regex dot does not cross one
 * and a last-dot cut would answer differently there. Drives the pure helper
 * by reflection because a mixin's {@code @Unique} members must be private
 * (the mixin visibility contract).
 */
class TextureUtilCallerSimpleNameContractTest {

    private static String simpleName(String className) throws Exception {
        Method method = TextureUtilMixin.class.getDeclaredMethod(
                "facet$appendSimpleClassName", StringBuilder.class, String.class);
        method.setAccessible(true);
        StringBuilder out = new StringBuilder("prefix:");
        method.invoke(null, out, className);
        return out.toString();
    }

    @Test
    void appendsTextAfterLastDotFromBounds() throws Exception {
        assertEquals("prefix:TextureUtil",
                simpleName("net.minecraft.client.renderer.texture.TextureUtil"));
        assertEquals("prefix:TextureHelper",
                simpleName("com.example.somemod.client.render.TextureHelper"));
        assertEquals("prefix:Outer$Foo$Bar", simpleName("com.example.Outer$Foo$Bar"));
        assertEquals("prefix:Foo", simpleName("Foo"));
        assertEquals("prefix:", simpleName(""));
        assertEquals("prefix:", simpleName("."));
        assertEquals("prefix:", simpleName("com.example."));
        assertEquals("prefix:a", simpleName(".a"));
        assertEquals("prefix:b", simpleName("a..b"));
        assertEquals("prefix:\u017f", simpleName("\u00e9.\u017f"));
    }

    @Test
    void lineTerminatorNamesKeepOriginalRegexRuling() throws Exception {
        assertEquals("prefix:a\nb", simpleName("a\n.b"));
        assertEquals("prefix:b\nc", simpleName("a.b\nc"));
        assertEquals("prefix:b\rd", simpleName("a.b\rc.d"));
        assertEquals("prefix:a\u0085b", simpleName("a\u0085.b"));
        assertEquals("prefix:b\u2028d", simpleName("a.b\u2028c.d"));
        assertEquals("prefix:b\u2029c", simpleName("a.b\u2029c"));
    }
}
