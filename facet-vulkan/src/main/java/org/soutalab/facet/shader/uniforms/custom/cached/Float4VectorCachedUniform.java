/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 */
package org.soutalab.facet.shader.uniforms.custom.cached;

import org.joml.Vector4f;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.function.Type;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.function.Supplier;

public class Float4VectorCachedUniform extends VectorCachedUniform<Vector4f> {
    public Float4VectorCachedUniform(String name, UniformUpdateFrequency updateFrequency, Supplier<Vector4f> supplier) {
        super(name, updateFrequency, supplier);
    }

    @Override
    protected void setFrom(Vector4f other, Vector4f target) {
        target.set(other);
    }

    @Override
    protected Vector4f create() {
        return new Vector4f();
    }

    @Override
    public void writeStd140(MemorySegment segment, int offsetBytes) {
        Vector4f v = this.cached;
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offsetBytes, v != null ? v.x : 0.0f);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offsetBytes + 4, v != null ? v.y : 0.0f);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offsetBytes + 8, v != null ? v.z : 0.0f);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offsetBytes + 12, v != null ? v.w : 0.0f);
    }

    @Override
    public PackExecutionPlan.PackUniformLayout.UniformType coreUniformType() {
        return PackExecutionPlan.PackUniformLayout.UniformType.VEC4;
    }

    @Override
    public Type getType() {
        return VectorType.VEC4;
    }
}
