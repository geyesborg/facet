package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InternalTextureFormat;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GLSL identifiers write ASCII letters, digits and underscores. The
 * uniform-declaration scan gated on
 * {@code Character.isLetter/isLetterOrDigit}, which also accept Unicode
 * letters and decimal digits, so a declarator with one glued to the
 * name was scanned as one longer token and never matched the
 * registered {@code gdepth}: the colortex1 RGBA32F upgrade never
 * fired. The same declarator ending at ASCII punctuation already
 * counted.
 */
class UniformDeclarationIdentifierAsciiContractTest {

    private static InternalTextureFormat colortex1FormatAfter(String source) {
        PackRenderTargetDirectives targets = new PackRenderTargetDirectives(Set.of(1));
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        targets.acceptDirectives(holder);
        holder.processUniformDirectives(source);
        return targets.getRenderTargetSettings().get(1).getInternalFormat();
    }

    @Test
    void unicodeGluedDeclaratorStillNamesTheAsciiUniform() {
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D gdepth\u00e9;\n"));
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D \u00e9gdepth;\n"));
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D gdepth\u0662;\n"));
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D gdepth\uff12;\n"));
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform\u00e9 sampler2D gdepth;\n"));
    }

    @Test
    void asciiDeclarationsAreUnchanged() {
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D gdepth;\n"));
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D colortex0, gdepth;\n"));
        assertEquals(InternalTextureFormat.RGBA32F,
                colortex1FormatAfter("uniform sampler2D gdepth[2];\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("uniform sampler2D gdepthtex;\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("uniform sampler2D gdepth2;\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("uniform sampler2D _gdepth;\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("uniform sampler2D colortex0;\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("void main() { texture(gdepth, vec2(0.0)); }\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("uniform B { float gdepth; } b;\n"));
        assertEquals(InternalTextureFormat.RGBA,
                colortex1FormatAfter("uniform sampler2D gdep\uff54h;\n"));
    }
}
