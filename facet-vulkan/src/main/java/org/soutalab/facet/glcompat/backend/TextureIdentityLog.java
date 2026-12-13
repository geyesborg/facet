package org.soutalab.facet.glcompat.backend;

/**
 * Class-identity texture instrument for #1608 (q-facet-v040-1664): the restart of the
 * JourneyMap white-disc seat hunt after the q-1651..q-1657 identification collapsed.
 *
 * <p>The old filing census selected its watch set by upload <em>shape</em> (a whole
 * 512x512 {@code glTexImage2D} followed by 16x16 patches). That gate cannot tell a
 * JourneyMap {@code RegionTexture}'s whole-image upload from a vanilla
 * {@code SimpleTexture}'s PNG upload - both file identically - and it proved to be
 * exactly wrong: the "established tile" tex167 was bit-exact the static asset
 * {@code assets/journeymap/ui/img/grid.png} (a {@code SimpleTexture}), so every
 * conclusion chained on its identity lost its basis. Worse, the shape gate is
 * structurally blind to the one case that matters: a {@code RegionTexture} whose
 * upload never fires never enters a watch set built from uploads at all.
 *
 * <p>This instrument therefore never infers identity from shape. It records identity
 * where identity actually exists:
 * <ul>
 *   <li><b>Creation</b> - {@code AbstractTextureIdentityMixin} reports every
 *       {@code AbstractTexture} construction with its concrete class name and
 *       {@code System.identityHashCode}. A {@code RegionTexture} is observed the
 *       moment it exists, whether or not it ever binds or uploads.</li>
 *   <li><b>Registration</b> - {@code TextureManagerIdentityMixin} reports, at the
 *       return of {@code TextureManager.bindTexture}, the {@code ResourceLocation},
 *       the registered object's concrete class, its identity and its GL id, read
 *       from the manager's own map - the generation path, not a caller guess.</li>
 *   <li><b>Upload</b> - the {@code GLSMTextures} upload entrances ask
 *       {@link #noteUploadIfRegionCaller} to resolve the <em>caller class</em> from
 *       the live stack: an upload is attributed to {@code RegionTexture} only when
 *       a {@code journeymap.client.texture.RegionTexture} frame is actually on the
 *       stack, and the line carries that frame's method. Shape (size, patch grid)
 *       is recorded as data, never used as the selection gate.</li>
 * </ul>
 *
 * <p>The leg判定 this enables is a direct one: {@code FACET_TEXID CREATE} lines for
 * {@code RegionTexture} with zero {@code FACET_TEXID UPLOAD} lines means its upload
 * never fired; any upload that did fire is named with its caller frame. No
 * intermediate "512x512 therefore region tile" inference remains.
 *
 * <p>Armed by {@code -Dfacet.debug.probes=facet.debug.texIdentity} and bounded
 * ({@value #MAX_LINES} lines per process across all three kinds, with one
 * {@code FACET_TEXID CAP} marker when the bound first suppresses a line, so a
 * capped readout is never silently indistinguishable from a complete one). The
 * stack walk runs only while armed. Every hook keeps the house rule: a
 * bookkeeping hint must never break a texture operation, so callers wrap these
 * calls and this class never throws.
 */
public final class TextureIdentityLog {

    /** The one class whose upload behaviour #1608 turns on. */
    public static final String REGION_TEXTURE_CLASS = "journeymap.client.texture.RegionTexture";

    static final int MAX_LINES = 1024;

    private static volatile boolean enabled =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.debug.texIdentity");

    private static int lines;
    private static boolean capMarked;
    private static int regionCreates;
    private static int regionUploads;
    private static int otherCreates;

    private TextureIdentityLog() {}

    public static boolean enabled() {
        return enabled;
    }

    /** Pure classification, pinned by the unit test: identity is the class name, nothing else. */
    public static boolean isRegionTextureClass(String className) {
        return REGION_TEXTURE_CLASS.equals(className);
    }

    /** Whether a class belongs to JourneyMap at all (creation watch scope). */
    public static boolean isJourneyMapClass(String className) {
        return className != null && className.startsWith("journeymap.");
    }

    private static synchronized boolean line() {
        if (lines < MAX_LINES) {
            lines++;
            return true;
        }
        if (!capMarked) {
            capMarked = true;
            System.out.println("[Facet] FACET_TEXID CAP bound=" + MAX_LINES
                    + " regionCreates=" + regionCreates + " regionUploads=" + regionUploads
                    + " otherCreates=" + otherCreates);
        }
        return false;
    }

    /** One {@code AbstractTexture} construction: concrete class + identity, at creation time. */
    public static synchronized void noteCreated(String className, int identity) {
        if (!enabled) {
            return;
        }
        if (isRegionTextureClass(className)) {
            regionCreates++;
        } else {
            otherCreates++;
        }
        // Vanilla-scale creation counts would flood the bound; only JourneyMap
        // classes (the seat's scope) and RegionTexture itself earn a line each.
        if (!isJourneyMapClass(className)) {
            return;
        }
        if (line()) {
            System.out.println("[Facet] FACET_TEXID CREATE class=" + className
                    + " identity=" + identity + " region=" + isRegionTextureClass(className)
                    + " thread=" + Thread.currentThread().getName());
        }
    }

    /** One {@code TextureManager.bindTexture} return: location -> registered object's class/identity/GL id. */
    public static synchronized void noteManagerBind(String location, String className, int identity, int glId) {
        if (!enabled || !isJourneyMapClass(className)) {
            return;
        }
        if (line()) {
            System.out.println("[Facet] FACET_TEXID MANAGER_BIND location=" + location
                    + " class=" + className + " identity=" + identity + " glId=" + glId
                    + " region=" + isRegionTextureClass(className));
        }
    }

    /**
     * Upload attribution by caller class, resolved from the live stack: logs (and
     * returns true) only when a {@code RegionTexture} frame is on the stack. The
     * size/offset are carried as data for the reader, never as the gate.
     */
    public static boolean noteUploadIfRegionCaller(String op, int boundGlId, int x, int y, int width, int height) {
        if (!enabled) {
            return false;
        }
        String callerFrame = null;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (isRegionTextureClass(frame.getClassName())) {
                callerFrame = frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber();
                break;
            }
        }
        if (callerFrame == null) {
            return false;
        }
        synchronized (TextureIdentityLog.class) {
            regionUploads++;
            if (line()) {
                System.out.println("[Facet] FACET_TEXID UPLOAD op=" + op + " boundGlId=" + boundGlId
                        + " at=" + x + "," + y + " size=" + width + "x" + height
                        + " caller=" + callerFrame);
            }
        }
        return true;
    }
}
