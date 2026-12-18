package org.soutalab.facet.vulkan.terrain.lane1;

import java.nio.IntBuffer;

/**
 * #1494 K21 per-draw fragment join capture (facet-1494k21instr-1219,
 * PREREG-K21 in facet-1494faild2-1219/PREREG-K21.md): the FAIL-D static
 * split narrowed the seat to the Lane 1 sink draw's fragment output, whose
 * three inputs (atlas texel, fragColor varying, fog mix) no existing
 * instrument joins to the audited draw. This capture appends, for the
 * first {@link #CAP} non-discarded fragments of the joined batch, one
 * 6-word entry per fragment: (texel.rgba, fragColor.rgba, fragFogFactor
 * bits, fogColor.rgba, outColor.rgba, marker=1), preceded by one counter
 * word the shader bumps with atomicAdd. Word 0 is the counter; entries
 * start at word 1. Diagnostic-only: the buffer and shader variant exist
 * only when the discrim1494present probe is enabled, and the aggregate
 * below is the exact code the frontend drain executes.
 */
public final class K21FragmentCapture {
    public static final int CAP = 64;
    public static final int ENTRY_WORDS = 6;
    public static final int CAPTURE_BINDING = 14; // 10=sampled, 11=LUT, 12=vertex, 13=fraglight
    public static final long BUFFER_BYTES = (1L + (long) CAP * ENTRY_WORDS) * Integer.BYTES;

    private K21FragmentCapture() {}

    /** Pure: whether a packUnorm4x8 word's RGB is exactly black. */
    public static boolean rgbBlack(int packed) {
        return (packed & 0x00FFFFFF) == 0;
    }

    /** Pure: the PREREG-K21 fog band predicate (factor saturated AND fog colour black). */
    public static boolean fogged(float fogFactor, int fogColorPacked) {
        return fogFactor >= 0.999f && rgbBlack(fogColorPacked);
    }

    /** Aggregate counts over a capture buffer, in PREREG-K21 audit order. */
    public record Counts(int fragN, int texelBlack, int fragColorBlack, int fogged, int outBlack) {}

    /** Pure aggregate of the capture buffer (counter word + CAP entries). */
    public static Counts aggregate(IntBuffer entries) {
        int fragN = 0, texelBlack = 0, fragColorBlack = 0, fogged = 0, outBlack = 0;
        int base = entries.position();
        int avail = entries.remaining();
        for (int i = 0; i < CAP; i++) {
            int off = 1 + i * ENTRY_WORDS;
            if (off + ENTRY_WORDS > avail) break;
            if (entries.get(base + off + 5) != 1) continue;
            int texel = entries.get(base + off);
            int fragColor = entries.get(base + off + 1);
            float fogFactor = Float.intBitsToFloat(entries.get(base + off + 2));
            int fogColor = entries.get(base + off + 3);
            int outColor = entries.get(base + off + 4);
            fragN++;
            if (rgbBlack(texel)) texelBlack++;
            if (rgbBlack(fragColor)) fragColorBlack++;
            if (fogged(fogFactor, fogColor)) fogged++;
            if (rgbBlack(outColor)) outBlack++;
        }
        return new Counts(fragN, texelBlack, fragColorBlack, fogged, outBlack);
    }
}
