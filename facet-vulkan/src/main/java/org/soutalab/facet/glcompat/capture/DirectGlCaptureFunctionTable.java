package org.soutalab.facet.glcompat.capture;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The capture function table split out of {@link DirectGlCaptureEntry}
 * (issue #449): the {@link GlFn} rows in registration order, the
 * name-to-id index built once registration finishes, and the shared empty
 * argument span for unresolved names. Registration is driven by the
 * entry's static initialiser through {@link GlFunctionTable}; this class
 * only holds the rows and answers lookups, so every existing caller keeps
 * going through the entry's delegating methods with unchanged signatures.
 * Registration closes when the index is built: a late row would sit outside
 * that index, so registering (or finishing again) after that point refuses.
 */
final class DirectGlCaptureFunctionTable {

    private DirectGlCaptureFunctionTable() {
    }

    /** Shared by every unresolved name: the dispatch path must not allocate an empty array per unknown symbol. */
    private static final byte[] EMPTY_ARGS = new byte[0];
    private static final List<GlFn> TABLE = new ArrayList<>();
    private static final Map<String, Integer> IDS = new HashMap<>();
    // The handed-out forms: unmodifiable views over the two tables above,
    // created once so every caller (and the entry's delegates) sees the
    // same instance. Registration still writes through TABLE/IDS during
    // the entry's static initialiser and the views reflect those rows;
    // after that, no holder of table()/ids() can add, remove or re-index
    // a row and desync the index from the rows dispatch resolves by id.
    private static final List<GlFn> TABLE_VIEW = Collections.unmodifiableList(TABLE);
    private static final Map<String, Integer> IDS_VIEW = Collections.unmodifiableMap(IDS);
    // The registration gate: the views above stop a holder of table()/ids()
    // moving the installed table, but registration itself is reachable after
    // the entry's static initialiser through the entry's public fn() door.
    // A row registered then would sit in TABLE with no IDS entry - name
    // dispatch misses it while row(id) answers it, and the two handed-out
    // sizes disagree. finishRegistration closes the gate before building
    // the index, so the index covers exactly the rows that can ever exist;
    // a second finish is refused the same way instead of silently
    // re-indexing over whatever landed in between.
    private static boolean registrationFinished;

    /**
     * Registers one function-table row; called only by {@link GlFunctionTable}
     * during the entry's static initialiser. Refuses once registration has
     * finished, so no row can land outside the built name-to-id index.
     */
    static GlFn register(String name, byte ret, int semantics, byte... args) {
        if (registrationFinished) {
            throw new IllegalStateException(
                    "capture function table registration is finished; cannot register " + name);
        }
        GlFn fn = new GlFn(name, ret, args, semantics);
        TABLE.add(fn);
        return fn;
    }

    /**
     * Builds the name-to-id index; called once by the entry after
     * {@link GlFunctionTable#registerAll()}. A duplicate row name refuses,
     * naming both rows: indexing it anyway would leave the earlier row
     * unreachable by name while {@link #row(int)} still answers it, so name
     * dispatch and id dispatch would resolve different rows for one symbol.
     * The index is built whole into a local map first, so a refusal installs
     * no partial index.
     */
    static void finishRegistration() {
        if (registrationFinished) {
            throw new IllegalStateException(
                    "capture function table registration is already finished");
        }
        registrationFinished = true;
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < TABLE.size(); i++) {
            String name = TABLE.get(i).name;
            Integer previous = index.putIfAbsent(name, Integer.valueOf(i));
            if (previous != null) {
                throw new IllegalStateException(
                        "capture function table registration has duplicate name " + name
                                + " at rows " + previous + " and " + i
                                + "; name dispatch would resolve only the later row");
            }
        }
        IDS.putAll(index);
    }

    static byte[] emptyArgs() {
        return EMPTY_ARGS;
    }

    /** {@return the function table, in registration order, unmodifiable} (the old frontend reads the same rows until E4-c). */
    static List<GlFn> table() {
        return TABLE_VIEW;
    }

    /** {@return the name-to-id index over {@link #table()}, unmodifiable}. */
    static Map<String, Integer> ids() {
        return IDS_VIEW;
    }

    /** {@return the row for a function id, or {@code null} when the id is outside the table}. */
    static GlFn row(int functionId) {
        return functionId >= 0 && functionId < TABLE.size() ? TABLE.get(functionId) : null;
    }
}
