package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Instancing#VALUES} is the ordinal table {@code VertexKey} decodes its
 * packed instancing bits through, and its size guards the packed field width.
 * As a public array any holder could rewrite an entry and silently decode
 * packed keys to the wrong instancing kind; frozen as a {@code List.of} table
 * it keeps the same ordinal order and refuses writes.
 */
class InstancingValuesFrozenTableContractTest {

    @Test
    void valuesKeepDeclarationOrder() {
        assertEquals(Arrays.asList(Instancing.values()), Instancing.VALUES);
        assertEquals(
                List.of(Instancing.NONE, Instancing.TEMPLATE, Instancing.CUBE,
                        Instancing.PARTICLE, Instancing.WEATHER),
                Instancing.VALUES);
    }

    @Test
    void valuesRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> Instancing.VALUES.set(0, Instancing.WEATHER));
        assertThrows(UnsupportedOperationException.class,
                () -> Instancing.VALUES.add(Instancing.NONE));
        assertThrows(UnsupportedOperationException.class,
                () -> Instancing.VALUES.remove(0));
        assertSame(Instancing.NONE, Instancing.VALUES.get(0));
    }

    @Test
    void ordinalDecodeAndKindDataAreUnchanged() {
        String[] suffixes = {"", "_instanced", "_cubeinstanced",
                "_particleinstanced", "_weatherinstanced"};
        assertEquals(suffixes.length, Instancing.VALUES.size());
        for (Instancing kind : Instancing.VALUES) {
            assertSame(kind, Instancing.VALUES.get(kind.ordinal()));
            assertEquals(suffixes[kind.ordinal()], kind.variantSuffix);
        }
        assertFalse(Instancing.NONE.hasInstanceHead());
        assertTrue(Instancing.TEMPLATE.hasInstanceHead());
        assertTrue(Instancing.CUBE.hasInstanceHead());
        assertFalse(Instancing.PARTICLE.hasInstanceHead());
        assertFalse(Instancing.WEATHER.hasInstanceHead());
    }
}
