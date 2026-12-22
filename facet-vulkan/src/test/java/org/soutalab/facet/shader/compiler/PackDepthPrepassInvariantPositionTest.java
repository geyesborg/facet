/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The opaque terrain depth prepass and its {@code EQUAL}-tested colour pass must compute the same
 * depth, so both compiled vertex modules carry the {@code Invariant} decoration on the position.
 */
class PackDepthPrepassInvariantPositionTest {

    private static final int OP_DECORATE = 71;
    private static final int OP_MEMBER_DECORATE = 72;
    private static final int DECORATION_INVARIANT = 18;

    private static final String VERTEX = """
            #version 330 core
            layout(location = 0) in vec3 a_Position;
            layout(location = 1) in vec2 a_TexCoord;
            layout(location = 2) in vec3 a_Normal;
            out vec2 uv;
            out vec3 worldNormal;
            uniform mat4 iris_ModelViewMatrix;
            uniform mat4 iris_ProjectionMatrix;
            uniform mat4 gbufferModelView;
            uniform mat4 gbufferModelViewInverse;
            void main() {
                uv = a_TexCoord;
                worldNormal = normalize(mat3(iris_ModelViewMatrix) * a_Normal);
                vec4 position = gbufferModelViewInverse * iris_ModelViewMatrix * vec4(a_Position, 1.0);
                position.y += pow(abs(sin(position.x)), 2.0) * 0.1;
                gl_Position = iris_ProjectionMatrix * gbufferModelView * position;
            }
            """;

    @Test
    void depthAndColourVertexModulesAreBothInvariant() {
        PackSpirvCompiler.CompiledProgram program = compile("""
                #version 330 core
                in vec2 uv;
                in vec3 worldNormal;
                out vec4 fragColor;
                uniform sampler2D gtexture;
                void main() {
                    fragColor = texture(gtexture, uv) * worldNormal.y;
                }
                """);
        assertNotNull(program.depthPrepassVertexWords(), "A discard-free program gets its own depth vertex.");
        assertTrue(decoratesInvariant(program.spirv().vertexWords()), "The colour vertex must be invariant.");
        assertTrue(decoratesInvariant(program.depthPrepassVertexWords()), "The depth vertex must be invariant.");
    }

    @Test
    void discardingProgramSharesOneInvariantVertexModule() {
        PackSpirvCompiler.CompiledProgram program = compile("""
                #version 330 core
                in vec2 uv;
                in vec3 worldNormal;
                out vec4 fragColor;
                uniform sampler2D gtexture;
                void main() {
                    vec4 color = texture(gtexture, uv) * worldNormal.y;
                    if (color.a < 0.1) discard;
                    fragColor = color;
                }
                """);
        assertTrue(decoratesInvariant(program.spirv().vertexWords()),
                "The two passes still build two pipelines from this module.");
    }

    @Test
    void anExistingDeclarationIsNotRepeated() {
        String source = "#version 450\n#extension GL_EXT_foo : enable\nvoid main() {}\n";
        String declared = PackSpirvCompiler.declareInvariantPosition(source);
        assertEquals("#version 450\n#extension GL_EXT_foo : enable\ninvariant gl_Position;\nvoid main() {}\n",
                declared);
        assertEquals(declared, PackSpirvCompiler.declareInvariantPosition(declared));
    }

    private static PackSpirvCompiler.CompiledProgram compile(String fragment) {
        return PackSpirvCompiler.SHADERC.compileGraphicsOpaqueTerrain(
                "gbuffers_terrain", VERTEX, fragment, null, null);
    }

    private static boolean decoratesInvariant(int[] words) {
        for (int i = 5; i < words.length; i += words[i] >>> 16) {
            int opcode = words[i] & 0xFFFF;
            if ((opcode == OP_DECORATE && words[i + 2] == DECORATION_INVARIANT)
                    || (opcode == OP_MEMBER_DECORATE && words[i + 3] == DECORATION_INVARIANT)) {
                return true;
            }
        }
        return false;
    }
}
