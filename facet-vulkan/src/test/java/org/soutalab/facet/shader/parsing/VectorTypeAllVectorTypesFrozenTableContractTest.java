package org.soutalab.facet.shader.parsing;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.function.Type;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link VectorType#AllVectorTypes} is the derivation-order vector table
 * {@code IrisFunctions} iterates to register its vector function forms, and
 * {@link VectorType#AllArrayVectorTypes} is its array-backed sibling. As
 * public arrays any holder could rewrite an entry and silently change which
 * forms get registered; frozen as {@code Stream.toList()} tables they keep
 * the same order and refuse writes.
 */
class VectorTypeAllVectorTypesFrozenTableContractTest {

    @Test
    void allVectorTypesKeepDerivationOrder() {
        // Type.AllPrimitives order (Boolean, Int, Float), sizes 2-4 each;
        // the float sizes are the VEC2/VEC3/VEC4 singletons.
        assertEquals(
                List.of(
                        new VectorType.ArrayVector(Type.Boolean, 2),
                        new VectorType.ArrayVector(Type.Boolean, 3),
                        new VectorType.ArrayVector(Type.Boolean, 4),
                        new VectorType.ArrayVector(Type.Int, 2),
                        new VectorType.ArrayVector(Type.Int, 3),
                        new VectorType.ArrayVector(Type.Int, 4),
                        VectorType.VEC2,
                        VectorType.VEC3,
                        VectorType.VEC4),
                VectorType.AllVectorTypes);
        assertEquals(9, VectorType.AllVectorTypes.size());
        assertSame(VectorType.VEC2, VectorType.AllVectorTypes.get(6));
        assertSame(VectorType.VEC3, VectorType.AllVectorTypes.get(7));
        assertSame(VectorType.VEC4, VectorType.AllVectorTypes.get(8));
    }

    @Test
    void allArrayVectorTypesKeepDerivationOrder() {
        // Int then Boolean, sizes 2-4 each.
        assertEquals(
                List.of(
                        new VectorType.ArrayVector(Type.Int, 2),
                        new VectorType.ArrayVector(Type.Int, 3),
                        new VectorType.ArrayVector(Type.Int, 4),
                        new VectorType.ArrayVector(Type.Boolean, 2),
                        new VectorType.ArrayVector(Type.Boolean, 3),
                        new VectorType.ArrayVector(Type.Boolean, 4)),
                VectorType.AllArrayVectorTypes);
        assertEquals(6, VectorType.AllArrayVectorTypes.size());
        assertEquals("__ivec2", VectorType.AllArrayVectorTypes.get(0).toString());
        assertEquals("__bvec4", VectorType.AllArrayVectorTypes.get(5).toString());
    }

    @Test
    void bothTablesRefuseWritesAndIterationSeesTheSameOrder() {
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllVectorTypes.set(0, VectorType.VEC2));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllVectorTypes.add(VectorType.VEC2));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllVectorTypes.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllArrayVectorTypes.set(
                        0, VectorType.AllArrayVectorTypes.get(1)));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllArrayVectorTypes.add(
                        VectorType.AllArrayVectorTypes.get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllArrayVectorTypes.remove(0));

        // The production read shape: IrisFunctions for-eaches AllVectorTypes.
        List<Type> iterated = new ArrayList<>();
        for (Type type : VectorType.AllVectorTypes) {
            iterated.add(type);
        }
        assertEquals(VectorType.AllVectorTypes, iterated);
        assertEquals(
                new VectorType.ArrayVector(Type.Boolean, 2),
                VectorType.AllVectorTypes.get(0));
        assertEquals(
                new VectorType.ArrayVector(Type.Int, 2),
                VectorType.AllArrayVectorTypes.get(0));
    }
}
