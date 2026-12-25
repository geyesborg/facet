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

    /** Registers one function-table row; called only by {@link GlFunctionTable}. */
    static GlFn register(String name, byte ret, int semantics, byte... args) {
        GlFn fn = new GlFn(name, ret, args, semantics);
        TABLE.add(fn);
        return fn;
    }

    /** Builds the name-to-id index; called once by the entry after {@link GlFunctionTable#registerAll()}. */
    static void finishRegistration() {
        for (int i = 0; i < TABLE.size(); i++) {
            IDS.put(TABLE.get(i).name, Integer.valueOf(i));
        }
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
