package org.soutalab.facet.glcompat.capture;

/**
 * Census and gate state split out of {@link DirectGlCaptureEntry} (issue #449):
 * the unknown-symbol census, the font-window gate, the drawing-entry
 * predicate, and the dispatch-failure census. All state here is static and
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
