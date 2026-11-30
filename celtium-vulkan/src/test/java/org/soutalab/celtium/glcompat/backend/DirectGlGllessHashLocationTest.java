package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The GL-less location contract: on the GL-less path {@code glGetUniformLocation} answers a
 * name hash for every program ({@code CeltiumGllessHint.glUniformLocation}, which delegates to
 * {@link DirectGlProgramStore#gllessLocationHash}), while this store numbers members densely
 * at link. A routed mod program that queries a location and writes through it therefore hands
 * the hash back to the write side; the store resolves it through the per-program hash table
 * built at link. Before that resolution existed the write missed every member and was silently
 * dropped. These tests pin the hash values themselves (so a change to the one definition
 * breaks loudly instead of desynchronising queries from writes), the hash-addressed writes
 * landing on the named member, the sampler-unit form of the same write, the canonical path
 * staying authoritative, and an unknown hash still dropping without touching state.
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

    private static int link(DirectGlRuntime runtime) {
        DirectGlProgramStore store = runtime.programStore;
        int vertex = store.createShader(GL_VERTEX_SHADER);
        store.shaderSource(vertex, VERTEX);
        store.compileShader(vertex);
        int fragment = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fragment, FRAGMENT);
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
        // The values CeltiumGllessHint.glUniformLocation returns for the same names; the hint
        // delegates to this one function, and these constants pin the algorithm (31*h + b over
        // UTF-8 bytes, masked to 30 bits) against drift on either side.
        assertEquals(109407362, DirectGlProgramStore.gllessLocationHash("shift"));
        assertEquals(109250890, DirectGlProgramStore.gllessLocationHash("scale"));
        assertEquals(114727, DirectGlProgramStore.gllessLocationHash("tex"));
        assertEquals(575424134, DirectGlProgramStore.gllessLocationHash("BlurDir"));
    }

    @Test
    void hashAddressedWritesLandOnTheNamedMember() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        // The test only exercises the fallback if the hashes sit outside the canonical range.
        int canonicalCount = rec.compiled.uniforms().size() + rec.compiled.samplers().size();
        assertTrue(DirectGlProgramStore.gllessLocationHash("shift") >= canonicalCount);
        assertTrue(DirectGlProgramStore.gllessLocationHash("scale") >= canonicalCount);

        store.uniform1f(DirectGlProgramStore.gllessLocationHash("shift"), 2.5f);
        store.uniform4f(DirectGlProgramStore.gllessLocationHash("scale"), 5f, 6f, 7f, 8f);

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

        store.uniform1i(DirectGlProgramStore.gllessLocationHash("tex"), 3);

        assertEquals(3, rec.samplerUnits[samplerIndexOf(rec, "tex")]);
    }

    @Test
    void canonicalLocationsStayAuthoritative() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1f(DirectGlProgramStore.gllessLocationHash("shift"), 2.5f);
        store.uniform1f(store.getUniformLocation(program, "shift"), 1.25f);

        assertEquals(1.25f, rec.uniformBlock.getFloat(offsetOf(rec, "shift")),
                "a canonical location writes the same member the hash resolved to");
    }

    @Test
    void anUnknownHashStillDropsSilently() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        int unknown = DirectGlProgramStore.gllessLocationHash("missing_uniform");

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
