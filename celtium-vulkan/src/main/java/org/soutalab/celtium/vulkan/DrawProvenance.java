package org.soutalab.celtium.vulkan;

/**
 * Who a retained {@code VertexBuffer} belongs to, captured once when the buffer is constructed
 * (audit #37 A中-1, ruling #19233): the custom-program shutter's refusal, DP-02's Lane 3 exit and
 * the Q5 counted skip are all scoped by this tag, never by the ambient program state alone.
 * <p>
 * The tag is read off the construction stack. In 1.12.2 the game's own {@code VertexBuffer}
 * constructions are a closed set, enumerable in the decompiled sources ({@code new VertexBuffer}
 * has exactly three call sites outside mods): {@code RenderGlobal} (sky, horizon and star
 * buffers), {@code RenderChunk} (the per-layer chunk buffers) and Forge's {@code CloudRenderer}
 * (the cloud buffer). All three sit in {@code net.minecraft.*} / {@code net.minecraftforge.*},
 * so a package-prefix classification of the constructing class covers the vanilla set completely,
 * including constructions a Cleanroom patch may add inside a Minecraft class. Everything else
 * that constructs a {@code VertexBuffer} is a mod's own buffer. The buffer's owner is its
 * provenance: the class that created a {@code VertexBuffer} is the class that draws it (the
 * game's buffers are private fields of their owners), so the construction seat decides what the
 * draw seat would.
 * <p>
 * {@link #UNKNOWN} is the ruling's default, not an error: a buffer whose construction could not
 * be classified (no construction seat in the stack, reflection machinery all the way down, or
 * Facet's own code as the constructor) takes the vanilla-safe side everywhere the tag is read -
 * served by the native path, never converted, never skipped for a guest program's refusal.
 */
public enum DrawProvenance {
    /** The game's or Forge's own buffer (sky, stars, horizon, clouds, chunk layers). */
    VANILLA,
    /** A mod's own buffer: the guest program owner's work, Lane 3's under the shutter. */
    MOD,
    /** Not classifiable at the seat; every reader treats it as the vanilla-safe side. */
    UNKNOWN;

    /** The construction seat the walk keys on: the {@code VertexBuffer} constructor's own frame. */
    private static final String VERTEX_BUFFER_CLASS = "net.minecraft.client.renderer.vertex.VertexBuffer";

    /** Captures the provenance of the {@code VertexBuffer} being constructed on this thread. */
    public static DrawProvenance capture() {
        return classify(Thread.currentThread().getStackTrace());
    }

    /**
     * Classifies a construction stack: the creator is the first classifiable frame below the
     * {@code VertexBuffer} constructor's frame (a subclass constructor's frame names the
     * subclass, which is the creator that matters). Reflection and invocation glue between the
     * constructor and the creator is skipped. With no construction seat in the stack, the first
     * frame that is not this capture machinery decides; with nothing classifiable, UNKNOWN.
     */
    static DrawProvenance classify(StackTraceElement[] stack) {
        if (stack == null) {
            return UNKNOWN;
        }
        int seat = -1;
        for (int i = 0; i < stack.length; i++) {
            if (VERTEX_BUFFER_CLASS.equals(stack[i].getClassName())) {
                seat = i;
                break;
            }
        }
        if (seat >= 0) {
            for (int i = seat + 1; i < stack.length; i++) {
                String name = stack[i].getClassName();
                if (isGlue(name)) {
                    continue;
                }
                return classifyCreator(name);
            }
            return UNKNOWN;
        }
        for (StackTraceElement frame : stack) {
            String name = frame.getClassName();
            if (isGlue(name) || isMachinery(name)) {
                continue;
            }
            return classifyCreator(name);
        }
        return UNKNOWN;
    }

    private static DrawProvenance classifyCreator(String className) {
        if (className.startsWith("net.minecraft.") || className.startsWith("net.minecraftforge.")) {
            return VANILLA;
        }
        if (className.startsWith("org.soutalab.celtium.")) {
            // Facet's own code is neither the game nor a guest mod; the tag stays unclassified
            // and every reader falls to the vanilla-safe side.
            return UNKNOWN;
        }
        return MOD;
    }

    /** Reflection / method-handle machinery that may sit between a constructor and its creator. */
    private static boolean isGlue(String className) {
        return className.startsWith("jdk.internal.reflect.")
                || className.startsWith("java.lang.reflect.")
                || className.startsWith("sun.reflect.")
                || className.startsWith("java.lang.invoke.");
    }

    /** The capture machinery itself, skipped by the no-seat fallback walk. */
    private static boolean isMachinery(String className) {
        return className.equals("java.lang.Thread")
                || className.startsWith("org.soutalab.celtium.vulkan.DrawProvenance")
                || className.startsWith("org.soutalab.celtium.vulkan.NativeGeometryBuffer")
                || className.startsWith("org.soutalab.celtium.forge.mixin.core.VertexBufferMixin");
    }
}
