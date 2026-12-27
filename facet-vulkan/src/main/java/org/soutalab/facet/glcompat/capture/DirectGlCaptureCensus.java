package org.soutalab.facet.glcompat.capture;

/**
 * Census and gate state split out of {@link DirectGlCaptureEntry} (issue #449):
 * the unknown-symbol census, the font-window gate, the drawing-entry
 * predicate, the dispatch-failure census, and the advertised-extension
 * whitelist. All state here is static and
 * process-global, exactly as it was inside the entry class; the entry keeps
 * delegating methods so every existing caller and signature is unchanged.
 */
final class DirectGlCaptureCensus {

    private DirectGlCaptureCensus() {
    }

    // ---- unknown symbols census ------------------------------------------------------

private static final java.util.Map<String, java.util.concurrent.atomic.AtomicLong> UNKNOWN_SYMBOLS =
        new java.util.concurrent.ConcurrentHashMap<>();
private static final java.util.concurrent.atomic.AtomicLong UNKNOWN_SYMBOL_TOTAL =
        new java.util.concurrent.atomic.AtomicLong();

public static void noteUnknownSymbol(String name) {
    UNKNOWN_SYMBOL_TOTAL.incrementAndGet();
    ModProfileCensus.noteBreach("unknown symbol " + name);
    java.util.concurrent.atomic.AtomicLong counter = UNKNOWN_SYMBOLS.get(name);
    if (counter == null) {
        java.util.concurrent.atomic.AtomicLong fresh = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicLong raced = UNKNOWN_SYMBOLS.putIfAbsent(name, fresh);
        counter = raced == null ? fresh : raced;
    }
    counter.incrementAndGet();
}

/** {@return the unknown-symbol census: total arrivals and the most frequent names}. */
public static String unknownSymbolSummary() {
    long total = UNKNOWN_SYMBOL_TOTAL.get();
    if (total == 0L) {
        return "unknown=0";
    }
    java.util.List<java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicLong>> entries =
            new java.util.ArrayList<>(UNKNOWN_SYMBOLS.entrySet());
    entries.sort((a, b) -> Long.compare(b.getValue().get(), a.getValue().get()));
    StringBuilder line = new StringBuilder("unknown=").append(total).append(" top=[");
    for (int i = 0; i < entries.size() && i < 12; i++) {
        if (i > 0) {
            line.append(' ');
        }
        line.append(entries.get(i).getKey()).append('=').append(entries.get(i).getValue().get());
    }
    return line.append(']').toString();
}

    // ---- the font-window gate ------------------------------------------------------

private static volatile boolean fontWindowActive;
private static final java.util.concurrent.atomic.AtomicLong FONT_WINDOW_OPENS =
        new java.util.concurrent.atomic.AtomicLong();

/** Opens the font window: glyph draws until {@link #endFontWindow()} belong to the font capture. */
public static void beginFontWindow() {
    fontWindowActive = true;
    FONT_WINDOW_OPENS.incrementAndGet();
}

/** Closes the font window opened by {@link #beginFontWindow()}. */
public static void endFontWindow() {
    fontWindowActive = false;
}

/** {@return whether a font window is open}. */
public static boolean isFontWindowActive() {
    return fontWindowActive;
}

private static final java.util.concurrent.atomic.AtomicLong FONT_WINDOW_SUPPRESSED =
        new java.util.concurrent.atomic.AtomicLong();

/** Counts one legacy begin suppressed by the open font window (DP-26). */
public static void noteFontWindowSuppressed() {
    FONT_WINDOW_SUPPRESSED.incrementAndGet();
}

/** {@return how many legacy begins the font window has suppressed}. */
public static long fontWindowSuppressed() {
    return FONT_WINDOW_SUPPRESSED.get();
}

    // ---- the dispatch-failure census ------------------------------------------------

private static final java.util.concurrent.atomic.AtomicLong DISPATCH_FAILURES =
        new java.util.concurrent.atomic.AtomicLong();
private static final java.util.Map<String, java.util.concurrent.atomic.AtomicLong> DISPATCH_FAILURES_BY_NAME =
        new java.util.concurrent.ConcurrentHashMap<>();
private static final java.util.concurrent.atomic.AtomicInteger DISPATCH_FAILURE_LOGS =
        new java.util.concurrent.atomic.AtomicInteger();

/**
 * Counts one dispatch failure for {@code name} and logs the first few in
 * full. Split out of {@link DirectGlCaptureEntry} with the rest of the census
 * (issue #449); the entry keeps a delegating {@code facet$noteDispatchFailure},
 * so the counting, the breach note, and the capped log line are unchanged.
 */
public static void noteDispatchFailure(String name, Throwable failure) {
    ModProfileCensus.noteBreach("dispatch failure " + name);
    long total = DISPATCH_FAILURES.incrementAndGet();
    java.util.concurrent.atomic.AtomicLong counter = DISPATCH_FAILURES_BY_NAME.get(name);
    if (counter == null) {
        java.util.concurrent.atomic.AtomicLong fresh = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicLong raced = DISPATCH_FAILURES_BY_NAME.putIfAbsent(name, fresh);
        counter = raced == null ? fresh : raced;
    }
    long forName = counter.incrementAndGet();
    if (DISPATCH_FAILURE_LOGS.incrementAndGet() <= 8) {
        System.out.println("[Facet] FACET_GL_DISPATCH_FAILURE fn=" + name + " count=" + forName
                + " total=" + total + " error=" + failure.getClass().getName() + ": " + failure.getMessage()
                + " (the call is answered with zero; a Java exception must not cross the upcall boundary)");
        failure.printStackTrace(System.err);
    }
}

/** {@return the dispatch failures so far: the total and the worst offenders by name}. */
public static String dispatchFailureSummary() {
    long total = DISPATCH_FAILURES.get();
    if (total == 0L) {
        return "dispatchFailures=0";
    }
    java.util.List<java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicLong>> entries =
            new java.util.ArrayList<>(DISPATCH_FAILURES_BY_NAME.entrySet());
    entries.sort((a, b) -> Long.compare(b.getValue().get(), a.getValue().get()));
    StringBuilder line = new StringBuilder("dispatchFailures=").append(total).append(" top=[");
    for (int i = 0; i < entries.size() && i < 8; i++) {
        if (i > 0) {
            line.append(' ');
        }
        line.append(entries.get(i).getKey()).append('=').append(entries.get(i).getValue().get());
    }
    return line.append(']').toString();
}

    // ---- the advertised extensions ------------------------------------------------

    /**
     * The extensions this converter advertises on the fabricated {@code GLCapabilities}: an
     * explicit whitelist, derived from the converter's own evidence - an extension is claimed
     * only when <b>every</b> entry point it defines passes {@link DirectGlCaptureEntry#isImplemented(String)} (a
     * substantive table semantics or a direct route; a {@code SEM_NOOP} row and an unknown
     * symbol do not count), the shader compiler accepts the stages the extension needs, and the
     * sink executes the feature. Everything else advertises {@code false}, so a mod branching
     * on extension presence falls back instead of walking a path whose calls would land on
     * no-op trampolines and fail silently (Neon ruling via the GL45 advertising census:
     * no global fake advertisement; the compat floor is carried by {@link GlContextTerms}).
     * <p>
     * The derivation, per entry (defining entry points in parentheses):
     * <ul>
     * <li>{@code GL_ARB_vertex_buffer_object} (glBindBuffer, glBufferData, glBufferSubData,
     * glMapBuffer, glUnmapBuffer, gen/delete/is and the buffer queries - all substantive
     * semantics);</li>
     * <li>{@code GL_ARB_vertex_array_object} (glGenVertexArrays, glBindVertexArray,
     * glDeleteVertexArrays, glIsVertexArray - all substantive);</li>
     * <li>{@code GL_ARB_buffer_storage} (glBufferStorage, glNamedBufferStorage - both
     * {@code SEM_BUFFER_DATA}; the mirror machinery is built on this storage);</li>
     * <li>{@code GL_ARB_copy_image} (glCopyImageSubData - {@code SEM_COPY_IMAGE_SUB_DATA},
     * served in full);</li>
     * <li>{@code GL_ARB_multi_draw_indirect} (glMultiDrawArraysIndirect,
     * glMultiDrawElementsIndirect - both direct routes into the multi-draw executor);</li>
     * <li>{@code GL_ARB_compute_shader} (glDispatchCompute, glDispatchComputeIndirect - direct
     * routes; the compiler's compute lowering and the sink's dispatch execute them);</li>
     * <li>{@code GL_ARB_clip_control} (glClipControl - direct route into the clip-control
     * ledger the present path consumes);</li>
     * <li>{@code GL_ARB_framebuffer_object} and {@code GL_EXT_framebuffer_object} (the
     * gen/delete/bind/is/status rows carry substantive semantics - {@code SEM_GEN},
     * {@code SEM_DELETE}, {@code SEM_BIND_FRAMEBUFFER}, {@code SEM_IS_OBJECT},
     * {@code SEM_FBO_COMPLETE}, {@code SEM_STATUS} for the two parameter queries - and the
     * attach/storage/mipmap rows carry direct routes to the same {@code GLSMFramebuffer}
     * destinations the legacy name switch already served them through, so the sink executes
     * the whole defining set; measured as a live compat seat on 2026-12-07: VoxelMap reads
     * {@code GL_EXT_framebuffer_object} once at class load and, finding it false, never
     * creates the framebuffer its minimap renders through).</li>
     * </ul>
     * Deliberate under-claims, recorded rather than argued around: families whose defining
     * calls are carried by the legacy name switch over {@code SEM_NOOP} rows (the shader
     * lifecycle family, instanced draws, {@code glWaitSync},
     * {@code glFlushMappedBufferRange}) fail the predicate by its own design and stay
     * unadvertised until those rows gain substantive semantics or direct routes;
     * {@code GL_ARB_draw_indirect} is incomplete on this surface - glDrawElementsIndirect
     * carries a direct route but glDrawArraysIndirect is a counted no-op arrival here (its
     * route serves transformed callers only), so the pair does not pass; the DSA and
     * transform-feedback families have load-bearing members that are plain no-ops or not
     * registered at all; storage images are refused by the compiler, so
     * {@code GL_ARB_shader_image_load_store} stays unadvertised even though its two entry
     * points are implemented. Individually registered functions keep executing when called
     * directly - capability flags and function addresses are independent surfaces.
     */
    private static final java.util.Set<String> SUPPORTED_EXTENSIONS = java.util.Set.of(
            "GL_ARB_vertex_buffer_object",
            "GL_ARB_vertex_array_object",
            "GL_ARB_buffer_storage",
            "GL_ARB_copy_image",
            "GL_ARB_multi_draw_indirect",
            "GL_ARB_compute_shader",
            "GL_ARB_clip_control",
            "GL_ARB_framebuffer_object",
            "GL_EXT_framebuffer_object");

    /**
     * {@return the extension-name set {@link DirectGlCaptureEntry#installFirstCapabilities()} hands to the
     * capabilities constructor: the {@link #SUPPORTED_EXTENSIONS} whitelist plus the version
     * pseudo-extensions up to the version the context terms advertise (read from
     * {@link GlContextTerms}, the one source - a literal list here used to stop at OpenGL30
     * while the terms already reported 3.3, so the flags and the version string told two
     * stories)}.
     */
    public static java.util.Set<String> advertisedExtensionNames() {
        java.util.Set<String> extensions = new java.util.HashSet<>(SUPPORTED_EXTENSIONS);
        extensions.addAll(GlContextTerms.current().versionPseudoExtensions());
        return extensions;
    }

    /** The whitelist in stable sorted order, sorted once: it never changes. */
    private static final java.util.List<String> ADVERTISED_EXTENSIONS_SORTED =
            sortedAdvertisedExtensions();

    /** {@link #ADVERTISED_EXTENSIONS_SORTED} space-joined, joined once. */
    private static final String ADVERTISED_EXTENSIONS_STRING =
            String.join(" ", ADVERTISED_EXTENSIONS_SORTED);

    private static java.util.List<String> sortedAdvertisedExtensions() {
        java.util.List<String> names = new java.util.ArrayList<>(SUPPORTED_EXTENSIONS);
        java.util.Collections.sort(names);
        return java.util.Collections.unmodifiableList(names);
    }

    /**
     * {@return the whitelisted extension names in a stable order, for the
     * {@code GL_EXTENSIONS} string, {@code GL_NUM_EXTENSIONS} and
     * {@code glGetStringi} answers on every surface}. Those answers used to name
     * nothing, so a capabilities object rebuilt from them (the game's own
     * {@code GL.createCapabilities} after display creation) lost every whitelisted
     * flag the first install had set - measured 2026-12-11: VoxelMap read
     * {@code GL_EXT_framebuffer_object=false} on both surfaces and never created
     * its minimap framebuffer, although the whitelist and the first install both
     * claimed it. The string answers and the capability flags are one story now.
     */
    public static java.util.List<String> advertisedExtensions() {
        // A fresh copy, as before: a caller mutating its list must not
        // shrink the whitelist the next answer reads.
        return new java.util.ArrayList<>(ADVERTISED_EXTENSIONS_SORTED);
    }

    /** {@return {@link #advertisedExtensions()} as the space-separated GL_EXTENSIONS string}. */
    public static String advertisedExtensionsString() {
        return ADVERTISED_EXTENSIONS_STRING;
    }

    // ---- the drawing-entry predicate ------------------------------------------------

/** The drawing entry points the surface census reports on (the old stub's set, moved unchanged). */
private static final java.util.Set<String> DRAWING_ENTRY_NAMES = java.util.Collections.unmodifiableSet(
        new java.util.LinkedHashSet<>(java.util.Arrays.asList((
                "glDrawElements glDrawRangeElements glDrawElementsInstanced glDrawArraysInstanced"
                        + " glMultiDrawArrays glMultiDrawElements glDrawElementsBaseVertex"
                        + " glDrawArraysIndirect glMultiDrawArraysIndirect glMultiDrawElementsIndirect"
                        + " glDrawElementsIndirect glArrayElement glRects glBitmap glDrawPixels glCopyPixels")
                .split(" "))));

// ---- fn census summary ------------------------------------------------------

/**
 * {@return the fn census line for {@code table}: the called rows, most-called
 * first, capped at 24 names}. Rows with no arrivals are skipped. Split out of
 * {@link DirectGlCaptureEntry} with the rest of the census (issue #449); the
 * entry keeps the {@code facet.debug.fnCensus} flag and the delegating call,
 * so the printed line is byte-identical to the in-entry form.
 */
public static String fnCensusSummary(java.util.List<GlFn> table) {
    java.util.List<GlFn> rows = new java.util.ArrayList<>(table);
    rows.sort((a, b) -> Long.compare(b.calls, a.calls));
    StringBuilder line = new StringBuilder("fn=[");
    int named = 0;
    for (GlFn fn : rows) {
        if (fn.calls <= 0L) {
            continue;
        }
        if (named > 0) {
            line.append(' ');
        }
        line.append(fn.name).append('=').append(fn.calls);
        if (++named >= 24) {
            break;
        }
    }
    return line.append(']').toString();
}

/**
 * {@return whether {@code key} names a drawing entry point, with or without a descriptor}.
 * The transformer's unrouted census holds JVM keys ({@code glDrawElements(IIIJ)V}); the
 * descriptor is stripped here, once, so the join between the two censuses cannot silently
 * read "none" forever.
 */
public static boolean isDrawingEntryPointKey(String key) {
    if (key == null || key.isEmpty()) {
        return false;
    }
    int paren = key.indexOf('(');
    String bare = paren > 0 ? key.substring(0, paren) : key;
    return DRAWING_ENTRY_NAMES.contains(bare);
}
}
