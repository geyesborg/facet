package org.soutalab.facet.vulkan;

/**
 * Lightmap mirror content census for q-facet-v040-0887 (the pack-off all-black
 * terrain on jar 8422e5447, narrowed by q-facet-v040-0884/0885): the Lane1
 * binding-7 view is the funnel's own mirror and the identity line proves it is
 * the registry image ({@code same=true boundFull=true}), so the remaining
 * question is the mirror's CONTENT - {@code hasFullContent} is a supplied
 * flag, not a nonzero proof, and nobody had ever counted the texels. This
 * census counts nonzero texels at the three seats that decide the content:
 * <pre>FACET_LIGHTMAP_CENSUS seat=ownerSupply|announce|ownerCurrent calls=N texels=T nonzero=K</pre>
 * <ul>
 * <li>{@code ownerSupply}: the owner's pixel array at mirror establishment
 * ({@code facet$uploadLightmapOwnerPixels}). Zero here pins the seat at the
 * game-side array itself at establishment time.</li>
 * <li>{@code announce}: every {@code announceDynamicTexture} call carrying the
 * light map's GL id - the only announcement the light map ever makes. Absent
 * lines (calls stuck at 0 in the summary a leg reads) mean the per-tick
 * updates never reach the funnel, so the mirror keeps its establishment
 * content forever; nonzero lines mean fresh pixels are offered.</li>
 * <li>{@code ownerCurrent}: the owner's array re-read from the per-frame
 * refresh seat, throttled. Nonzero here with a black frame and healthy
 * announce counts moves the seat inside {@code announceFullPixels}' apply
 * path; zero here means the game-side light map itself is dark in this
 * configuration.</li>
 * </ul>
 * Opt-in only, through the consolidated probes switch:
 * {@code -Dfacet.debug.probes=facet.debug.lightmapMirrorCensus}. Off (the
 * default) the seats pay one boolean check per call. Client thread only, so
 * the counters are plain longs.
 */
public final class LightmapMirrorCensus {

    private static final boolean ENABLED =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.debug.lightmapMirrorCensus");

    private static final int ANNOUNCE_PRINT_EVERY = 60;
    private static final int CURRENT_PRINT_EVERY = 120;

    private static long ownerSupplyCalls;
    private static long announceCalls;
    private static long currentCalls;

    private LightmapMirrorCensus() {
    }

    /** Whether the probe is on; the seats ask once per call. */
    public static boolean enabled() {
        return ENABLED;
    }

    /** The owner's whole-level array at mirror establishment. */
    public static void noteOwnerSupply(int[] pixels) {
        if (!ENABLED) {
            return;
        }
        ownerSupplyCalls++;
        print("ownerSupply", ownerSupplyCalls, pixels);
    }

    /** One dynamic-texture announcement carrying the light map's GL id. */
    public static void noteAnnounce(int[] pixels) {
        if (!ENABLED) {
            return;
        }
        announceCalls++;
        if (announceCalls % ANNOUNCE_PRINT_EVERY == 0) {
            print("announce", announceCalls, pixels);
        }
    }

    /** The owner's array as the per-frame refresh seat currently reads it. */
    public static void noteOwnerCurrent(int[] pixels) {
        if (!ENABLED) {
            return;
        }
        currentCalls++;
        if (currentCalls % CURRENT_PRINT_EVERY == 0) {
            print("ownerCurrent", currentCalls, pixels);
        }
    }

    private static void print(String seat, long calls, int[] pixels) {
        long nonzero = 0;
        if (pixels != null) {
            for (int pixel : pixels) {
                if (pixel != 0) {
                    nonzero++;
                }
            }
        }
        // Item 29(b) residual separation (q-facet-v040-1142): nonzero alone cannot
        // tell a day-white mirror from a night-dark one, so the line also carries
        // the corner texels and index 240 - the (block=0, sky=15) texel the hand
        // pin's pair (0,240) samples. Night-dark there with a day-bright gun moves
        // the seat downstream of the mirror (uniform supply or texEnv synthesis);
        // day-white there at night pins the mirror content itself.
        System.out.println("[Facet] FACET_LIGHTMAP_CENSUS seat=" + seat
                + " calls=" + calls
                + " texels=" + (pixels == null ? -1 : pixels.length)
                + " nonzero=" + nonzero
                + " t0=" + texel(pixels, 0)
                + " t15=" + texel(pixels, 15)
                + " t240=" + texel(pixels, 240)
                + " t255=" + texel(pixels, 255));
    }

    private static String texel(int[] pixels, int index) {
        if (pixels == null || index >= pixels.length) {
            return "none";
        }
        return String.format("%08x", pixels[index]);
    }
}
