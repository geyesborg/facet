package org.soutalab.celtium.vulkan;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * GLSM stage 3, GAP-ST-10 (covers census S-2 and S-22): the live-name ledger.
 * <p>
 * {@code RenderObjectIds} stays the monotonic counter only (its 19 lines are the invariant:
 * names are never reused). This ledger is the separate owner the superset proof calls for:
 * the live set behind SEM_GEN / SEM_DELETE / SEM_IS_OBJECT and the Q-6 existence answers,
 * the sync ledger, and the null-allocated set (names a gen call handed out whose storage
 * allocation was a no-op, which the stub must still answer as existing).
 * <p>
 * The sync ledger is the SINGLE window every sync issuer draws from - the capture entry's
 * SEM_GEN seat, the converter executor's state tracker and the GL-less hint all call
 * {@link #newSync()}. Three private windows all starting at 1 (the tracker's and the hint's
 * were the other two) handed the same number to different objects while the existence
 * answers consulted only this set, so a fence could answer {@code glIsSync} false for
 * itself, true for another path's same-numbered sync, and be deleted by another path's
 * {@code glDeleteSync}. The sync methods are synchronized because the hint's window was
 * an {@code AtomicLong}: issuance stays atomic with registration here instead.
 * <p>
 * Names may also carry a {@link NameKind} tag, recorded at the generation seat that
 * issued them. The tag is a SECOND axis next to existence, never a replacement for
 * it: {@link #isLive(int)} stays the flat union answer the Q-6 existence consumers
 * rely on, and only the glIs* answer seats (the capture entry's SEM_IS_OBJECT and
 * the GL-less hint) consult {@link #kindOf(int)}. A live name with no tag reads as
 * {@link NameKind#UNKNOWN} and its glIs* answers fall back to the flat existence
 * form, so classification can land seat by seat without ever flipping an
 * unclassified name's answer from true to false (ruling 2026-11-30 on the typed
 * ledger design). The tag falls with the name in {@link #removeName(int)}.
 */
public final class GlsmNameLedger {

    /** The object family a generated name belongs to, as its glIs* query spells it. */
    public enum NameKind {
        TEXTURE,
        BUFFER,
        FRAMEBUFFER,
        RENDERBUFFER,
        VERTEX_ARRAY,
        SHADER,
        PROGRAM,
        QUERY,
        SAMPLER,
        LIST,
        PROGRAM_PIPELINE,
        TRANSFORM_FEEDBACK,
        UNKNOWN
    }

    private static final GlsmNameLedger CURRENT = new GlsmNameLedger();

    public static GlsmNameLedger current() { return CURRENT; }

    private final Set<Integer> liveNames = new HashSet<Integer>();
    private final Map<Integer, NameKind> nameKinds = new HashMap<Integer, NameKind>();
    private final Set<Long> liveSync = new HashSet<Long>();
    private final Set<Integer> nullAllocatedNames = new HashSet<Integer>();
    private long nextSync = 1L;

    private GlsmNameLedger() {
    }

    public void addName(int name) { this.liveNames.add(name); }

    /** Registers a name with its object kind; a null or UNKNOWN kind leaves the name untagged. */
    public void addName(int name, NameKind kind) {
        this.liveNames.add(name);
        if (kind != null && kind != NameKind.UNKNOWN) {
            this.nameKinds.put(name, kind);
        } else {
            this.nameKinds.remove(name);
        }
    }

    public void addNames(int first, int count) {
        for (int i = 0; i < count; i++) this.liveNames.add(first + i);
    }

    public void addNames(int first, int count, NameKind kind) {
        for (int i = 0; i < count; i++) this.addName(first + i, kind);
    }

    /** @return true when the name was live (a delete of an unknown name is a GL no-op). */
    public boolean removeName(int name) {
        this.nullAllocatedNames.remove(name);
        this.nameKinds.remove(name);
        return this.liveNames.remove(name);
    }

    public boolean isLive(int name) { return this.liveNames.contains(name); }

    /**
     * The kind tag recorded for a name, or {@link NameKind#UNKNOWN} when the name
     * carries none (never issued through a classified seat, or already retired).
     */
    public NameKind kindOf(int name) {
        NameKind kind = this.nameKinds.get(name);
        return kind != null ? kind : NameKind.UNKNOWN;
    }

    /**
     * The kind a generation function's name implies, or null when the function is
     * not a classified generation seat. One table serves every generate form -
     * array (glGenTextures / glCreateTextures), DSA create and scalar alike -
     * because the capture entry's generate() holds the function name at every seat.
     * Extension suffixes (ARB / EXT / OES) are stripped before the lookup.
     * Display lists are absent on purpose: glGenLists names live in the GLSM
     * allocator's space (C3) and never enter this ledger.
     */
    public static NameKind kindForGenerateName(String functionName) {
        String base = stripExtensionSuffix(functionName);
        switch (base) {
            case "glGenTextures":
            case "glCreateTextures":
                return NameKind.TEXTURE;
            case "glGenBuffers":
            case "glCreateBuffers":
                return NameKind.BUFFER;
            case "glGenFramebuffers":
            case "glCreateFramebuffers":
                return NameKind.FRAMEBUFFER;
            case "glGenRenderbuffers":
            case "glCreateRenderbuffers":
                return NameKind.RENDERBUFFER;
            case "glGenVertexArrays":
            case "glCreateVertexArrays":
                return NameKind.VERTEX_ARRAY;
            case "glGenQueries":
            case "glCreateQueries":
                return NameKind.QUERY;
            case "glGenSamplers":
            case "glCreateSamplers":
                return NameKind.SAMPLER;
            case "glGenProgramPipelines":
            case "glCreateProgramPipelines":
                return NameKind.PROGRAM_PIPELINE;
            case "glGenTransformFeedbacks":
            case "glCreateTransformFeedbacks":
                return NameKind.TRANSFORM_FEEDBACK;
            default:
                return null;
        }
    }

    /**
     * The kind a glIs* query's name asks about, or null when the query has no
     * ledger kind (glIsList answers from the GLSM allocator's space, glIsSync
     * from the 64-bit sync set). The PROGRAM_PIPELINE and TRANSFORM_FEEDBACK
     * entries let the GL-less transformer's route classify those queries too;
     * no capture-table row consults them yet (ruling 2026-11-30: answer rows
     * are added when a consumer appears).
     */
    public static NameKind kindForQueryName(String functionName) {
        String base = stripExtensionSuffix(functionName);
        switch (base) {
            case "glIsTexture":
                return NameKind.TEXTURE;
            case "glIsBuffer":
                return NameKind.BUFFER;
            case "glIsFramebuffer":
                return NameKind.FRAMEBUFFER;
            case "glIsRenderbuffer":
                return NameKind.RENDERBUFFER;
            case "glIsVertexArray":
                return NameKind.VERTEX_ARRAY;
            case "glIsShader":
                return NameKind.SHADER;
            case "glIsProgram":
                return NameKind.PROGRAM;
            case "glIsQuery":
                return NameKind.QUERY;
            case "glIsSampler":
                return NameKind.SAMPLER;
            case "glIsProgramPipeline":
                return NameKind.PROGRAM_PIPELINE;
            case "glIsTransformFeedback":
                return NameKind.TRANSFORM_FEEDBACK;
            default:
                return null;
        }
    }

    private static String stripExtensionSuffix(String functionName) {
        if (functionName == null) {
            return "";
        }
        if (functionName.endsWith("ARB") || functionName.endsWith("EXT")
                || functionName.endsWith("OES")) {
            return functionName.substring(0, functionName.length() - 3);
        }
        return functionName;
    }

    public void markNullAllocated(int name) {
        this.liveNames.add(name);
        this.nullAllocatedNames.add(name);
    }

    public boolean isNullAllocated(int name) { return this.nullAllocatedNames.contains(name); }

    /** Adds only the null-allocated classification (the name's liveness is recorded separately). */
    public void addNullAllocated(int name) { this.nullAllocatedNames.add(name); }

    public void removeNullAllocated(int name) { this.nullAllocatedNames.remove(name); }

    public int liveCount() { return this.liveNames.size(); }

    /** Sync objects live in a 64-bit namespace the int name ledger cannot hold. */
    public synchronized long newSync() {
        long sync = this.nextSync++;
        this.liveSync.add(sync);
        return sync;
    }

    public synchronized void addSync(long sync) { this.liveSync.add(sync); }

    public synchronized boolean removeSync(long sync) { return this.liveSync.remove(sync); }

    public synchronized boolean isLiveSync(long sync) { return this.liveSync.contains(sync); }
}
