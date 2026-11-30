package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The provenance classifier (audit #37 A中-1, ruling #19233), exercised on synthetic
 * construction stacks in the shape {@link DrawProvenance#capture()} reads off a real
 * {@code VertexBuffer} construction: capture machinery, the mixin's redirect, the
 * {@code VertexBuffer} constructor's frame, then the creator.
 */
class DrawProvenanceTest {

    private static final String THREAD = "java.lang.Thread";
    private static final String CAPTURE = "org.soutalab.celtium.vulkan.DrawProvenance";
    private static final String MIXIN = "org.soutalab.celtium.forge.mixin.core.VertexBufferMixin";
    private static final String VERTEX_BUFFER = "net.minecraft.client.renderer.vertex.VertexBuffer";

    private static StackTraceElement frame(String className) {
        return new StackTraceElement(className, "method", null, 1);
    }

    private static StackTraceElement[] constructionStack(String... belowConstructor) {
        StackTraceElement[] stack = new StackTraceElement[4 + belowConstructor.length];
        stack[0] = frame(THREAD);
        stack[1] = frame(CAPTURE);
        stack[2] = frame(MIXIN);
        stack[3] = frame(VERTEX_BUFFER);
        for (int i = 0; i < belowConstructor.length; i++) {
            stack[4 + i] = frame(belowConstructor[i]);
        }
        return stack;
    }

    @Test
    void theGamesOwnBuffersAreVanilla() {
        assertEquals(DrawProvenance.VANILLA, DrawProvenance.classify(
                constructionStack("net.minecraft.client.renderer.RenderGlobal")),
                "sky, horizon and star buffers are RenderGlobal's");
        assertEquals(DrawProvenance.VANILLA, DrawProvenance.classify(
                constructionStack("net.minecraft.client.renderer.chunk.RenderChunk")),
                "the per-layer chunk buffers are RenderChunk's");
        assertEquals(DrawProvenance.VANILLA, DrawProvenance.classify(
                constructionStack("net.minecraftforge.client.CloudRenderer")),
                "the cloud buffer is Forge's own");
    }

    @Test
    void aModsOwnBufferIsMod() {
        assertEquals(DrawProvenance.MOD, DrawProvenance.classify(
                constructionStack("com.example.render.ModSkyRenderer")),
                "a mod constructing its own buffer is the program owner's side");
        assertEquals(DrawProvenance.MOD, DrawProvenance.classify(
                constructionStack("com.example.render.ModVertexBuffer")),
                "a subclass constructor's frame names the subclass, which is the creator");
    }

    @Test
    void reflectionGlueBetweenConstructorAndCreatorIsSkipped() {
        assertEquals(DrawProvenance.MOD, DrawProvenance.classify(constructionStack(
                "jdk.internal.reflect.NativeConstructorAccessorImpl",
                "java.lang.reflect.Constructor",
                "com.example.render.ModBuffers")),
                "reflective construction still names the mod below the glue");
    }

    @Test
    void unclassifiableStacksAreUnknown() {
        assertEquals(DrawProvenance.UNKNOWN, DrawProvenance.classify(constructionStack()),
                "nothing below the constructor: no creator to name");
        assertEquals(DrawProvenance.UNKNOWN, DrawProvenance.classify(constructionStack(
                "org.soutalab.celtium.vulkan.SomeFacetSeat")),
                "Facet's own code is neither the game nor a guest mod");
        assertEquals(DrawProvenance.UNKNOWN, DrawProvenance.classify(
                new StackTraceElement[]{frame(THREAD), frame(CAPTURE), frame(MIXIN)}),
                "no construction seat and nothing but machinery");
        assertEquals(DrawProvenance.UNKNOWN, DrawProvenance.classify(new StackTraceElement[0]),
                "an empty stack");
        assertEquals(DrawProvenance.UNKNOWN, DrawProvenance.classify(null), "no stack at all");
    }

    @Test
    void buffersCarryTheirTagAndDefaultToUnknown() {
        try (NativeGeometryBuffer buffer = new NativeGeometryBuffer()) {
            assertEquals(DrawProvenance.UNKNOWN, buffer.provenance(),
                    "a buffer constructed away from the mixin's seat is unclassified");
        }
        try (NativeGeometryBuffer buffer = new NativeGeometryBuffer(DrawProvenance.MOD)) {
            assertEquals(DrawProvenance.MOD, buffer.provenance(), "an explicit tag is carried");
        }
        try (NativeGeometryBuffer buffer = new NativeGeometryBuffer(null)) {
            assertEquals(DrawProvenance.UNKNOWN, buffer.provenance(), "a null tag reads as unknown");
        }
    }
}
