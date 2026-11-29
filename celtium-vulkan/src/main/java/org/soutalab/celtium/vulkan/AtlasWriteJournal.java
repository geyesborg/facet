package org.soutalab.celtium.vulkan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * R-125 discrimination instrument: a journal of every pixel write that lands in one watched
 * mirror image (the block atlas), split at the moment the atlas mirror is established.
 *
 * <p>The readback leg (MIRROR-READBACK-LEG-VERDICTS-2026-11-29) measured the sampled atlas
 * image holding the correct concrete pixels in cell (11,6) at establishment, while presented
 * frames sample the game's missingno cell (26,25) on some of those faces, with the failing
 * face set varying per run. Static reading exonerated the draw-side index-to-rect resolution
 * (packing, shader, slab census and image identity all agree), so the remaining question is
 * temporal: which write, if any, lands in the atlas image between establishment and
 * presentation. This journal is that evidence. Every pixel-write seat in
 * {@link VulkanGlTexture} notes itself here when - and only when - the image it writes is
 * the watched one:
 *
 * <ul>
 *   <li>{@code copy} - the {@code copyToImage} funnel (whole uploads and captured mip
 *       levels); the entry's level is the mip level written.</li>
 *   <li>{@code patch} - {@code uploadPatchedLevels} (announced sprite regions and capture
 *       backlog drains); the rectangle is the level-0 rectangle, the level field is the
 *       number of producer levels written.</li>
 *   <li>{@code deferred} - one entry per region of the animation batch's deferred flush;
 *       the rectangle and level are that region's own.</li>
 *   <li>{@code blitChain} - {@code recordMipChain} regenerating levels 1..N-1 from level 0;
 *       the level field is the image's mip level count.</li>
 *   <li>{@code blitRect} - {@code blitRectangleFrom} (the glCopyTexImage route).</li>
 *   <li>{@code clear} - {@code celtium$clearPatchBaseline} zeroing the whole chain before
 *       a fresh image's first patch; the level field is the mip level count.</li>
 * </ul>
 *
 * <p>Arming is by {@code -Dceltium.vulkan.atlasWriteJournal=<glTextureId>} (the atlas is
 * GL texture 13 in the fixtures). Unarmed, nothing is watched and the hooks cost one boolean
 * read per write. The watching itself is armed by {@link VulkanTextureRegistry} at every
 * door that creates or fills a mirror - {@code imageFor}, {@code createTexture2d},
 * {@code materializeAllocated}, {@code fillFromCapture}, {@code fromImage},
 * {@code announceFullPixels} and {@code applyAnnouncedTo} - always before that door's fill
 * runs, and again by the atlas refresh before the establishment supply. That coverage is
 * the contract the record stands on: it used to arm only in {@code imageFor} and the atlas
 * refresh, but a mirror is normally established through the fill doors first, so the whole
 * supply flowed in before either seat ran and the journal recorded {@code writes=0} for a
 * run whose symptom had reproduced - silence that could not be read as "no write landed"
 * (XA-DISCRIMINATOR-VERDICTS-2026-11-29, judgment 1). The journal keeps per-site totals for the whole run and the first
 * {@value #HEAD_CAPACITY} entries verbatim (the head never churns, so the establishment
 * window survives to the verification summary however long the run continues). The summary
 * prints the entries recorded after the establishment mark separately: a leg reads the seat
 * off them directly - a write whose rectangle covers the failing cell names the writer, and
 * an empty after-establishment list for that cell proves the content never changed, which
 * moves the seat to sampling (descriptor / sampler / level selection) instead.
 */
final class AtlasWriteJournal {

    static final String PROPERTY = "celtium.vulkan.atlasWriteJournal";

    private static final int HEAD_CAPACITY = 384;
    private static final int SUMMARY_ENTRY_LIMIT = 96;

    /** The GL id the property armed, or {@link Integer#MIN_VALUE} while unresolved. */
    private static volatile int armedId = Integer.MIN_VALUE;
    /** The watched image token; compared by identity. */
    private static volatile Object watched;
    private static int watchedGlId = -1;

    private static long sequence;
    private static long establishedSequence = -1L;
    private static long afterEstablishedCount;
    private static final Map<String, long[]> totals = new LinkedHashMap<>();
    private static final List<String> head = new ArrayList<>();

    private AtlasWriteJournal() {
    }

    private static int armedId() {
        int id = armedId;
        if (id == Integer.MIN_VALUE) {
            String raw = System.getProperty(PROPERTY);
            int parsed = -1;
            if (raw != null) {
                try {
                    parsed = Integer.parseInt(raw.trim());
                } catch (NumberFormatException notANumber) {
                    parsed = -1;
                }
            }
            armedId = parsed;
            id = parsed;
        }
        return id;
    }

    /** Whether the journal is armed for the given GL texture id. */
    static boolean armedFor(int glTextureId) {
        return glTextureId >= 0 && armedId() == glTextureId;
    }

    /** Marks {@code image} as the watched image for {@code glTextureId}; unwatches any other. */
    static synchronized void watch(VulkanGlTexture image, int glTextureId) {
        if (image == null || !armedFor(glTextureId)) {
            return;
        }
        Object previous = watched;
        if (previous instanceof VulkanGlTexture && previous != image) {
            ((VulkanGlTexture) previous).celtium$setWriteJournal(false);
        }
        watched = image;
        watchedGlId = glTextureId;
        image.celtium$setWriteJournal(true);
    }

    /** Records the establishment point: entries after this mark are the suspect window. */
    static synchronized void markEstablished() {
        if (watched != null) {
            establishedSequence = sequence;
        }
    }

    /**
     * Notes one write into {@code image}. Called from the {@link VulkanGlTexture} write
     * seats through the texture's own flag, so an unwatched image never reaches the lock.
     */
    static void note(VulkanGlTexture image, String site, int x, int y, int w, int h, int level) {
        if (image == null || image != watched) {
            return;
        }
        synchronized (AtlasWriteJournal.class) {
            if (image != watched) {
                return;
            }
            recordLocked(site, x, y, w, h, level);
        }
    }

    private static void recordLocked(String site, int x, int y, int w, int h, int level) {
        long seq = ++sequence;
        long[] total = totals.computeIfAbsent(site, key -> new long[2]);
        total[0]++;
        total[1] = seq;
        if (establishedSequence >= 0L && seq > establishedSequence) {
            afterEstablishedCount++;
        }
        if (head.size() < HEAD_CAPACITY) {
            head.add("#" + seq + " " + site + " " + x + "," + y + " " + w + "x" + h + " L" + level
                    + (establishedSequence >= 0L && seq > establishedSequence ? " post" : ""));
        }
    }

    /** The verification-summary fragment; always safe to call, armed or not. */
    static synchronized String summary() {
        int id = armedId();
        if (id < 0) {
            return "atlasWrites=[unarmed]";
        }
        StringBuilder out = new StringBuilder("atlasWrites=[id=").append(id);
        if (watched == null) {
            return out.append(" watched=none writes=0]").toString();
        }
        out.append(" writes=").append(sequence);
        out.append(" establishedAt=").append(establishedSequence);
        out.append(" afterEstablishment=").append(afterEstablishedCount);
        out.append(" sites={");
        boolean first = true;
        for (Map.Entry<String, long[]> entry : totals.entrySet()) {
            if (!first) {
                out.append(",");
            }
            first = false;
            out.append(entry.getKey()).append(":").append(entry.getValue()[0]);
        }
        out.append("} head=[");
        int shown = 0;
        for (String entry : head) {
            if (shown >= SUMMARY_ENTRY_LIMIT) {
                break;
            }
            if (shown > 0) {
                out.append(" | ");
            }
            out.append(entry);
            shown++;
        }
        if (head.size() > shown) {
            out.append(" | +").append(head.size() - shown).append(" more");
        }
        return out.append("]]").toString();
    }

    // Test seams: the journal's state is process-global like the other censuses, so the
    // contract tests arm and reset it directly instead of depending on the property.

    static synchronized void celtium$armForTest(int glTextureId) {
        armedId = glTextureId;
        watched = null;
        watchedGlId = -1;
        sequence = 0L;
        establishedSequence = -1L;
        afterEstablishedCount = 0L;
        totals.clear();
        head.clear();
    }

    static synchronized void celtium$watchTokenForTest(Object token, int glTextureId) {
        watched = token;
        watchedGlId = glTextureId;
    }

    static synchronized void celtium$recordForTest(String site, int x, int y, int w, int h, int level) {
        recordLocked(site, x, y, w, h, level);
    }

    static synchronized long celtium$sequenceForTest() {
        return sequence;
    }

    static synchronized long celtium$afterEstablishedForTest() {
        return afterEstablishedCount;
    }

    static synchronized int celtium$watchedGlIdForTest() {
        return watchedGlId;
    }
}
