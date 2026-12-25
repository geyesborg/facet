package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code replaceTexture} finds before it replaces: the contains guard
 * passes almost every fragment shader (texture2D and friends contain the
 * literal), so the old form copied the whole source through replaceAll
 * even when no bare {@code texture} variable matched. A no-match source
 * now returns as itself; when the pattern does match, replaceAll resets
 * the matcher and rewrites exactly as before.
 */
class GlslTransformHelpersTextureVarNoMatchContractTest {

    @Test
    void literalPresentButNoBareVariableReturnsSameSource() {
        // Legacy lookup calls contain the literal but never match the
        // bare-variable pattern.
        String lookups = "vec4 c = texture2D(tex, uv) + textureCube(env, dir);";
        assertSame(lookups, GlslTransformHelpers.replaceTexture(lookups));
        // The built-in call spelling is excluded by the lookahead,
        // whitespace before the paren included.
        String call = "vec4 c = texture(tex, uv) + texture (tex, uv);";
        assertSame(call, GlslTransformHelpers.replaceTexture(call));
        String newlineCall = "vec4 c = texture\n(tex, uv);";
        assertSame(newlineCall, GlslTransformHelpers.replaceTexture(newlineCall));
        // Member access and longer identifiers keep missing.
        String member = "float x = a.texture + mytexture + texture2 + _texture;";
        assertSame(member, GlslTransformHelpers.replaceTexture(member));
    }

    @Test
    void bareVariableStillRenamedEverywhere() {
        assertEquals("uniform sampler2D iris_texture_var;",
                GlslTransformHelpers.replaceTexture("uniform sampler2D texture;"));
        assertEquals("float x = iris_texture_var.r + iris_texture_var;",
                GlslTransformHelpers.replaceTexture("float x = texture.r + texture;"));
        // A lookup call beside a bare variable: only the variable renames.
        assertEquals("vec4 c = texture2D(iris_texture_var, uv);",
                GlslTransformHelpers.replaceTexture("vec4 c = texture2D(texture, uv);"));
    }

    @Test
    void nullAndLiteralAbsentUnchanged() {
        assertNull(GlslTransformHelpers.replaceTexture(null));
        assertSame("", GlslTransformHelpers.replaceTexture(""));
        String plain = "void main() { gl_FragColor = vec4(1.0); }";
        assertSame(plain, GlslTransformHelpers.replaceTexture(plain));
    }
}
