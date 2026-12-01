/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3: writes directly into an FFM MemorySegment std140 block.
 */
package org.soutalab.facet.shader.uniforms.custom.cached;

import org.joml.Vector4i;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.function.Type;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.function.Supplier;

public class Int4VectorCachedUniform extends VectorCachedUniform<Vector4i> {
    public Int4VectorCachedUniform(String name, UniformUpdateFrequency updateFrequency, Supplier<Vector4i> supplier) {
        super(name, updateFrequency, supplier);
    }

    @Override
    protected void setFrom(Vector4i other, Vector4i target) {
        target.set(other);
    }

    @Override
    protected Vector4i create() {
        return new Vector4i();
    }

    @Override
    public void writeStd140(MemorySegment segment, int offsetBytes) {
        Vector4i v = this.cached;
        segment.set(ValueLayout.JAVA_INT_UNALIGNED, offsetBytes, v != null ? v.x : 0);
        segment.set(ValueLayout.JAVA_INT_UNALIGNED, offsetBytes + 4, v != null ? v.y : 0);
        segment.set(ValueLayout.JAVA_INT_UNALIGNED, offsetBytes + 8, v != null ? v.z : 0);
        segment.set(ValueLayout.JAVA_INT_UNALIGNED, offsetBytes + 12, v != null ? v.w : 0);
    }

    @Override
    public PackExecutionPlan.PackUniformLayout.UniformType coreUniformType() {
        return PackExecutionPlan.PackUniformLayout.UniformType.IVEC4;
    }

    @Override
    public Type getType() {
        return VectorType.I_VEC4;
    }
}
