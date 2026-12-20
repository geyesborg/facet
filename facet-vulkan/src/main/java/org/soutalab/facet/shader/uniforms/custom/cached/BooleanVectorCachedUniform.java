/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 */
package org.soutalab.facet.shader.uniforms.custom.cached;

import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.function.Supplier;

/**
 * A bvec2/bvec3/bvec4 custom uniform: a boolean component vector carried as a
 * {@code boolean[]}, packed into the std140 block as 0/1 ints, matching the
 * plan layout's convention that bvec rides integer fields (the same category
 * the pack compiler assigns a shader-declared {@code bvecN} uniform).
 */
public class BooleanVectorCachedUniform extends CachedUniform {
    private final Supplier<boolean[]> supplier;
    private final int size;
    private boolean[] cached;

    public BooleanVectorCachedUniform(String name, UniformUpdateFrequency updateFrequency, int size,
                                      Supplier<boolean[]> supplier) {
        super(name, updateFrequency);
        this.size = size;
        this.supplier = supplier;
    }

    @Override
    protected boolean doUpdate() {
        boolean[] next = this.supplier.get();
        if (next == null) {
            return false;
        }
        if (this.cached == null) {
            this.cached = Arrays.copyOf(next, this.size);
            return true;
        }
        if (!Arrays.equals(this.cached, next)) {
            this.cached = Arrays.copyOf(next, this.size);
            return true;
        }
        return false;
    }

    @Override
    public void writeStd140(MemorySegment segment, int offsetBytes) {
        for (int i = 0; i < this.size; i++) {
            segment.set(ValueLayout.JAVA_INT_UNALIGNED, offsetBytes + i * 4,
                    this.cached != null && this.cached[i] ? 1 : 0);
        }
    }

    @Override
    public PackExecutionPlan.PackUniformLayout.UniformType coreUniformType() {
        return switch (this.size) {
            case 2 -> PackExecutionPlan.PackUniformLayout.UniformType.IVEC2;
            case 3 -> PackExecutionPlan.PackUniformLayout.UniformType.IVEC3;
            default -> PackExecutionPlan.PackUniformLayout.UniformType.IVEC4;
        };
    }

    @Override
    public void writeTo(FunctionReturn functionReturn) {
        functionReturn.objectReturn = this.cached;
    }

    @Override
    public Type getType() {
        return switch (this.size) {
            case 2 -> VectorType.B_VEC2;
            case 3 -> VectorType.B_VEC3;
            default -> VectorType.B_VEC4;
        };
    }
}
