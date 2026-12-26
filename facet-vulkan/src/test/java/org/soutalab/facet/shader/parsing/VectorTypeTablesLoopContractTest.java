package org.soutalab.facet.shader.parsing;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.function.Type;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link VectorType#AllArrayVectorTypes} and
 * {@link VectorType#AllVectorTypes} were built at class load through
 * {@code Stream}/{@code IntStream} flat-map pipelines. The presized
 * plain loops must keep the exact derivation order, the float
 * singletons, the distinct array-backed instances, and the frozen
 * lists the stream {@code toList()} produced.
 */
class VectorTypeTablesLoopContractTest {

    @Test
    void allArrayVectorTypesMatchStreamOracle() {
        List<VectorType.ArrayVector> oracle = Stream.of(Type.Int, Type.Boolean)
                .flatMap(type -> IntStream.rangeClosed(2, 4)
                        .mapToObj(i -> new VectorType.ArrayVector(type, i)))
                .toList();
        assertEquals(oracle, VectorType.AllArrayVectorTypes);
        assertEquals(6, VectorType.AllArrayVectorTypes.size());
        assertEquals(
                List.of("__ivec2", "__ivec3", "__ivec4",
                        "__bvec2", "__bvec3", "__bvec4"),
                VectorType.AllArrayVectorTypes.stream()
                        .map(Object::toString).toList());
    }

    @Test
    void allVectorTypesMatchStreamOracle() {
        List<VectorType> oracle = Type.AllPrimitives.stream()
                .flatMap(type -> IntStream.rangeClosed(2, 4)
                        .mapToObj(i -> VectorType.of(type, i)))
                .toList();
        assertEquals(oracle, VectorType.AllVectorTypes);
        assertEquals(9, VectorType.AllVectorTypes.size());
        assertEquals(
                List.of("__bvec2", "__bvec3", "__bvec4",
                        "__ivec2", "__ivec3", "__ivec4",
                        "vec2", "vec3", "vec4"),
                VectorType.AllVectorTypes.stream()
                        .map(Object::toString).toList());
    }

    @Test
    void floatEntriesStayTheSingletons() {
        assertSame(VectorType.VEC2, VectorType.AllVectorTypes.get(6));
        assertSame(VectorType.VEC3, VectorType.AllVectorTypes.get(7));
        assertSame(VectorType.VEC4, VectorType.AllVectorTypes.get(8));
    }

    @Test
    void arrayEntriesStayDistinctInstances() {
        // The stream pipelines constructed a fresh ArrayVector per
        // entry; equal entries in the two tables (and the B_VEC
        // constants) were never the same instance.
        assertNotSame(VectorType.AllArrayVectorTypes.get(0),
                VectorType.AllVectorTypes.get(3));
        assertNotSame(VectorType.AllArrayVectorTypes.get(3),
                VectorType.AllVectorTypes.get(0));
        assertNotSame(VectorType.AllArrayVectorTypes.get(3),
                VectorType.B_VEC2);
        assertNotSame(VectorType.AllVectorTypes.get(0),
                VectorType.B_VEC2);
        for (int i = 0; i < VectorType.AllArrayVectorTypes.size(); i++) {
            for (int j = i + 1; j < VectorType.AllArrayVectorTypes.size(); j++) {
                assertNotSame(VectorType.AllArrayVectorTypes.get(i),
                        VectorType.AllArrayVectorTypes.get(j));
            }
        }
    }

    @Test
    void bothTablesRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllArrayVectorTypes.add(
                        VectorType.AllArrayVectorTypes.get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllArrayVectorTypes.set(
                        0, VectorType.AllArrayVectorTypes.get(1)));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllArrayVectorTypes.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllVectorTypes.add(VectorType.VEC2));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllVectorTypes.set(0, VectorType.VEC2));
        assertThrows(UnsupportedOperationException.class,
                () -> VectorType.AllVectorTypes.remove(0));
    }
}
