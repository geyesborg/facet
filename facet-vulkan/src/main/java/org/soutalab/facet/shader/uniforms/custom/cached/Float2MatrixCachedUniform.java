/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3: writes directly into an FFM MemorySegment std140 block.
 */
package org.soutalab.facet.shader.uniforms.custom.cached;

import org.joml.Matrix2f;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.parsing.MatrixType;
import org.soutalab.facet.shader.stareval.function.Type;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.function.Supplier;

public class Float2MatrixCachedUniform extends VectorCachedUniform<Matrix2f> {
    private final float[] scratch = new float[4];

    public Float2MatrixCachedUniform(String name, UniformUpdateFrequency updateFrequency, Supplier<Matrix2f> supplier) {
        super(name, updateFrequency, supplier);
    }

    @Override
    protected void setFrom(Matrix2f other, Matrix2f target) {
        target.set(other);
    }

    @Override
    protected Matrix2f create() {
        return new Matrix2f();
    }

    @Override
    public void writeStd140(MemorySegment segment, int offsetBytes) {
        Matrix2f m = this.cached;
        if (m != null) {
            // Column-major: scratch holds column 0 then column 1.
            m.get(scratch);
        } else {
            java.util.Arrays.fill(scratch, 0.0f);
        }
        // std140: each matrix column occupies a 16-byte stride.
        for (int column = 0; column < 2; column++) {
            int columnOffset = offsetBytes + column * 16;
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, columnOffset, scratch[column * 2]);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, columnOffset + 4, scratch[column * 2 + 1]);
        }
    }

    @Override
    public PackExecutionPlan.PackUniformLayout.UniformType coreUniformType() {
        return PackExecutionPlan.PackUniformLayout.UniformType.MAT2;
    }

    @Override
    public Type getType() {
        return MatrixType.MAT2;
    }
}
