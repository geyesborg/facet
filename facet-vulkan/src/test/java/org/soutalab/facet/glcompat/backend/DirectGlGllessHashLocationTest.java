package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GllessLocationHash;

/**
 * The GL-less location contract: on the GL-less path {@code glGetUniformLocation} answers the
 * canonical location for a linked program's live members and a bit-30-set name hash for
 * anything else ({@code FacetGllessHint.glUniformLocation(int, long)}, built on
 * {@link GllessLocationHash#hash}), while this store numbers members densely
 * at link. A write that still arrives addressed by a bare hash is resolved by the store
 * through the per-program hash table built at link. Before that resolution existed the write
 * missed every member and was silently dropped. These tests pin the hash values themselves
 * (so a change to the one definition breaks loudly instead of desynchronising queries from
 * writes), the hash-addressed writes landing on the named member, the sampler-unit form of
 * the same write, the canonical path staying authoritative, an unknown hash still dropping
 * without touching state, a colliding name pair receiving distinct canonical locations with
 * independent writes, and fallback-namespace locations dropping without aliasing a member.
 */
class DirectGlGllessHashLocationTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            uniform float shift;
            uniform vec4 scale;
            void main() { gl_Position = vec4(position * scale.xy + shift, 0.0, 1.0); }
            """;

    private static final String FRAGMENT = """
            #version 120
            uniform vec4 scale;
            uniform sampler2D tex;
            void main() { gl_FragColor = texture2D(tex, vec2(0.5)) * scale; }
            """;

    private static final String COLLIDING_VERTEX = """
            #version 120
            attribute vec2 position;
            uniform float Aa;
            uniform float BB;
            void main() { gl_Position = vec4(position.x + Aa, position.y + BB, 0.0, 1.0); }
            """;

    private static final String PLAIN_FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    private static int link(DirectGlRuntime runtime) {
        return link(runtime, VERTEX, FRAGMENT);
    }

    private static int link(DirectGlRuntime runtime, String vertexSource, String fragmentSource) {
        DirectGlProgramStore store = runtime.programStore;
        int vertex = store.createShader(GL_VERTEX_SHADER);
        store.shaderSource(vertex, vertexSource);
        store.compileShader(vertex);
        int fragment = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fragment, fragmentSource);
        store.compileShader(fragment);
        int program = store.createProgram();
        store.attachShader(program, vertex);
        store.attachShader(program, fragment);
        store.linkProgram(program);
        store.useProgram(program);
        return program;
    }

    private static int offsetOf(DirectGlRecords.Program rec, String name) {
        for (var member : rec.compiled.uniforms()) {
            if (member.name().equals(name)) {
                return member.offset();
            }
        }
        throw new AssertionError("no uniform member named " + name);
    }

    private static int samplerIndexOf(DirectGlRecords.Program rec, String name) {
        for (int i = 0; i < rec.compiled.samplers().size(); i++) {
            if (rec.compiled.samplers().get(i).name().equals(name)) {
                return i;
            }
        }
        throw new AssertionError("no sampler named " + name);
    }

    @Test
    void hashValuesArePinnedToTheGllessAnswers() {
        // The hash values the GL-less fallback is built from for the same names; the hint
        // delegates to this one function, and these constants pin the algorithm (31*h + b over
        // UTF-8 bytes, masked to 30 bits) against drift on either side.
        assertEquals(109407362, GllessLocationHash.hash("shift"));
        assertEquals(109250890, GllessLocationHash.hash("scale"));
        assertEquals(114727, GllessLocationHash.hash("tex"));
        assertEquals(575424134, GllessLocationHash.hash("BlurDir"));
    }

    @Test
    void hashAddressedWritesLandOnTheNamedMember() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        // The test only exercises the fallback if the hashes sit outside the canonical range.
        int canonicalCount = rec.compiled.uniforms().size() + rec.compiled.samplers().size();
        assertTrue(GllessLocationHash.hash("shift") >= canonicalCount);
        assertTrue(GllessLocationHash.hash("scale") >= canonicalCount);

        store.uniform1f(GllessLocationHash.hash("shift"), 2.5f);
        store.uniform4f(GllessLocationHash.hash("scale"), 5f, 6f, 7f, 8f);

        assertEquals(2.5f, rec.uniformBlock.getFloat(offsetOf(rec, "shift")));
        assertEquals(5f, rec.uniformBlock.getFloat(offsetOf(rec, "scale")));
        assertEquals(8f, rec.uniformBlock.getFloat(offsetOf(rec, "scale") + 12));
    }

    @Test
    void hashAddressedSamplerUnitLands() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1i(GllessLocationHash.hash("tex"), 3);

        assertEquals(3, rec.samplerUnits[samplerIndexOf(rec, "tex")]);
    }

    @Test
    void canonicalLocationsStayAuthoritative() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1f(GllessLocationHash.hash("shift"), 2.5f);
        store.uniform1f(store.getUniformLocation(program, "shift"), 1.25f);

        assertEquals(1.25f, rec.uniformBlock.getFloat(offsetOf(rec, "shift")),
                "a canonical location writes the same member the hash resolved to");
    }

    @Test
    void collidingNamesReceiveDistinctCanonicalLocationsAndIndependentWrites() {
        assertEquals(GllessLocationHash.hash("Aa"), GllessLocationHash.hash("BB"),
                "the pair must actually collide for this test to mean anything");
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, COLLIDING_VERTEX, PLAIN_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        int locAa = store.getUniformLocation(program, "Aa");
        int locBb = store.getUniformLocation(program, "BB");
        assertTrue(locAa >= 0 && locBb >= 0);
        assertNotEquals(locAa, locBb,
                "colliding names must not share a canonical location");

        store.uniform1f(locAa, 1.5f);
        store.uniform1f(locBb, 2.5f);

        assertEquals(1.5f, rec.uniformBlock.getFloat(offsetOf(rec, "Aa")));
        assertEquals(2.5f, rec.uniformBlock.getFloat(offsetOf(rec, "BB")));
    }

    @Test
    void gllessDelegateAnswersCanonicalForTheCollidingPairAndMinusOneOtherwise() {
        // GLSMPrograms.glGetUniformLocation is the exact call the GL-less hint delegates to:
        // a non-negative answer is returned to the caller as-is, and -1 is what switches the
        // hint to its bit-30 fallback, so both directions of that contract are pinned here, in
        // the module whose test classpath can load GLSMPrograms (forge122's cannot - see
        // FacetGllessUniformLocationContractTest).
        int vertex = org.soutalab.facet.glcompat.GLSMPrograms.glCreateShader(GL_VERTEX_SHADER);
        org.soutalab.facet.glcompat.GLSMPrograms.glShaderSource(vertex, COLLIDING_VERTEX);
        org.soutalab.facet.glcompat.GLSMPrograms.glCompileShader(vertex);
        int fragment = org.soutalab.facet.glcompat.GLSMPrograms.glCreateShader(GL_FRAGMENT_SHADER);
        org.soutalab.facet.glcompat.GLSMPrograms.glShaderSource(fragment, PLAIN_FRAGMENT);
        org.soutalab.facet.glcompat.GLSMPrograms.glCompileShader(fragment);
        int program = org.soutalab.facet.glcompat.GLSMPrograms.glCreateProgram();
        try {
            org.soutalab.facet.glcompat.GLSMPrograms.glAttachShader(program, vertex);
            org.soutalab.facet.glcompat.GLSMPrograms.glAttachShader(program, fragment);
            org.soutalab.facet.glcompat.GLSMPrograms.glLinkProgram(program);

            int locAa = org.soutalab.facet.glcompat.GLSMPrograms.glGetUniformLocation(program, "Aa");
            int locBb = org.soutalab.facet.glcompat.GLSMPrograms.glGetUniformLocation(program, "BB");
            assertTrue(locAa >= 0 && locBb >= 0);
            assertNotEquals(locAa, locBb,
                    "the delegate itself separates the colliding pair canonically");
            assertEquals(-1, org.soutalab.facet.glcompat.GLSMPrograms.glGetUniformLocation(
                    program, "missing_uniform"), "an absent name is the fallback trigger");
            assertEquals(-1, org.soutalab.facet.glcompat.GLSMPrograms.glGetUniformLocation(
                    424242, "Aa"), "an unregistered program is the fallback trigger");
        } finally {
            org.soutalab.facet.glcompat.GLSMPrograms.glDeleteProgram(program);
            org.soutalab.facet.glcompat.GLSMPrograms.glDeleteShader(vertex);
            org.soutalab.facet.glcompat.GLSMPrograms.glDeleteShader(fragment);
        }
    }

    @Test
    void fallbackNamespaceLocationsDropWithoutAliasingMembers() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, COLLIDING_VERTEX, PLAIN_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        // The fallback namespace the GL-less hint answers for unresolvable names: the bare
        // hash with bit 30 set, above both the canonical range and this table's key range.
        store.uniform1f(GllessLocationHash.hash("") | 0x40000000, 99f);
        store.uniform1f(GllessLocationHash.hash("Aa") | 0x40000000, 99f);

        assertEquals(0f, rec.uniformBlock.getFloat(offsetOf(rec, "Aa")),
                "a fallback-namespace write must not land on the member of the same name");
        assertEquals(0f, rec.uniformBlock.getFloat(offsetOf(rec, "BB")));
    }

    @Test
    void anUnknownHashStillDropsSilently() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        int unknown = GllessLocationHash.hash("missing_uniform");

        store.uniform1f(unknown, 9f);
        store.uniform1i(unknown, 1);

        for (var member : rec.compiled.uniforms()) {
            assertEquals(0f, rec.uniformBlock.getFloat(member.offset()),
                    "no member may be written by a hash that names nothing: " + member.name());
        }
        for (int unit : rec.samplerUnits) {
            assertEquals(0, unit);
        }
    }
}
