package org.soutalab.facet.shader.stareval.function;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.UniformType;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link Type#AllPrimitives} is the registration-order primitive table
 * {@code VectorType} streams to derive {@code AllVectorTypes} and
 * {@code IrisFunctions} iterates to register its {@code if} forms. As a
 * public array any holder could rewrite an entry and silently change which
 * vector types and function forms get registered; frozen as a
 * {@code List.of} table it keeps the same order and refuses writes.
 */
class TypeAllPrimitivesFrozenTableContractTest {

    @Test
    void allPrimitivesKeepRegistrationOrder() {
        assertEquals(
                List.of(Type.Boolean, Type.Int, Type.Float),
                Type.AllPrimitives);
        assertEquals(3, Type.AllPrimitives.size());
        assertSame(Type.Boolean, Type.AllPrimitives.get(0));
        assertSame(Type.Int, Type.AllPrimitives.get(1));
        assertSame(Type.Float, Type.AllPrimitives.get(2));
    }

    @Test
    void allPrimitivesRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> Type.AllPrimitives.set(0, Type.Float));
        assertThrows(UnsupportedOperationException.class,
                () -> Type.AllPrimitives.add(Type.Boolean));
        assertThrows(UnsupportedOperationException.class,
                () -> Type.AllPrimitives.remove(0));
        assertSame(Type.Boolean, Type.AllPrimitives.get(0));
    }

    @Test
    void streamAndIterationSeeTheSameOrderAndConvertIsUnchanged() {
        // The two production read shapes: VectorType streams the table,
        // IrisFunctions for-eaches it.
        assertEquals(
                List.of(Type.Boolean, Type.Int, Type.Float),
                Type.AllPrimitives.stream().toList());
        List<Type.Primitive> iterated = new ArrayList<>();
        for (Type.Primitive type : Type.AllPrimitives) {
            iterated.add(type);
        }
        assertEquals(Type.AllPrimitives, iterated);
        assertEquals(UniformType.INT, Type.convert(Type.Boolean));
        assertEquals(UniformType.INT, Type.convert(Type.Int));
        assertEquals(UniformType.FLOAT, Type.convert(Type.Float));
    }
}
