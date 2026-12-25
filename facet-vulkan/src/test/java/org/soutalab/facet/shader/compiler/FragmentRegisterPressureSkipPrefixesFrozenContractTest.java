package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The register-pressure pass's skip-prefix table is frozen: a top-level
 * line starting with one of these prefixes is never treated as a
 * sinkable global, so a writable array would let any holder of the
 * reference rewrite which declarations the pass skips. The table is an
 * unmodifiable list with the same prefixes in the same order, and
 * {@code startsWithAny} still matches exactly those prefixes.
 */
class FragmentRegisterPressureSkipPrefixesFrozenContractTest {

    @Test
    void skipPrefixesAreFrozenInOrder() throws Exception {
        List<?> prefixes = table("SKIP_PREFIXES");
        assertEquals(List.of("#", "//", "/*", "const ", "uniform ", "in ", "out ", "inout ",
                "layout", "struct ", "flat ", "noperspective ", "smooth ", "centroid ",
                "sample ", "invariant ", "precise ", "patch ", "buffer ", "shared ",
                "return ", "else "), prefixes);
        assertEquals(22, prefixes.size());
        assertFrozen(prefixes);
    }

    @Test
    void startsWithAnyMatchesOnlyTheSkipPrefixes() throws Exception {
        Method startsWithAny = FragmentRegisterPressurePass.class
                .getDeclaredMethod("startsWithAny", String.class, List.class);
        startsWithAny.setAccessible(true);
        List<?> prefixes = table("SKIP_PREFIXES");
        assertTrue((Boolean) startsWithAny.invoke(null, "#version 450", prefixes));
        assertTrue((Boolean) startsWithAny.invoke(null, "uniform mat4 m;", prefixes));
        assertTrue((Boolean) startsWithAny.invoke(null, "layout(location=0) out vec4 c;", prefixes));
        assertTrue((Boolean) startsWithAny.invoke(null, "else {", prefixes));
        assertFalse((Boolean) startsWithAny.invoke(null, "vec4 colour = vec4(1.0);", prefixes));
        assertFalse((Boolean) startsWithAny.invoke(null, "constant float x = 1.0;", prefixes),
                "const without the trailing space is not the const prefix");
        assertFalse((Boolean) startsWithAny.invoke(null, "", prefixes));
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = FragmentRegisterPressurePass.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError(fieldName + " is not a frozen list: " + value);
        }
        return list;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
