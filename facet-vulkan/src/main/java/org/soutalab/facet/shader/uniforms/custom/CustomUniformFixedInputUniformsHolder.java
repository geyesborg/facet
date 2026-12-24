/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3 (MC/GLSM-free).
 */
package org.soutalab.facet.shader.uniforms.custom;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector2ic;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3i;
import org.joml.Vector3ic;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.soutalab.facet.shader.model.FloatSupplier;
import org.soutalab.facet.shader.model.UniformHolder;
import org.soutalab.facet.shader.model.UniformType;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.uniforms.custom.cached.BooleanCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Float2VectorCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Float3VectorCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Float4MatrixCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Float4VectorCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.FloatCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Int2VectorCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Int3VectorCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.IntCachedUniform;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class CustomUniformFixedInputUniformsHolder {
    private final Map<String, CachedUniform> inputUniforms;

    private CustomUniformFixedInputUniformsHolder(Map<String, CachedUniform> inputUniforms) {
        this.inputUniforms = inputUniforms;
    }

    public Type getType(String name) {
        CachedUniform uniform = inputUniforms.get(name);
        return uniform != null ? uniform.getType() : null;
    }

    public CachedUniform get(String name) {
        return inputUniforms.get(name);
    }

    public Collection<CachedUniform> getAll() {
        return Collections.unmodifiableCollection(inputUniforms.values());
    }

    public void updateAll() {
        for (CachedUniform uniform : inputUniforms.values()) {
            uniform.update();
        }
    }

    public static class Builder implements UniformHolder {
        // Registration order, like CustomUniforms' variable tables beside this holder:
        // getAll() seeds CustomUniforms' update order, so a hash table would run the
        // fixed inputs in bucket order instead of the order suppliers registered them.
        private final Map<String, CachedUniform> uniforms = new Object2ObjectLinkedOpenHashMap<>();

        private UniformHolder add(CachedUniform uniform) {
            uniforms.put(uniform.getName(), uniform);
            return this;
        }

        @Override
        public UniformHolder uniform1f(UniformUpdateFrequency updateFrequency, String name, FloatSupplier value) {
            return add(new FloatCachedUniform(name, updateFrequency, value));
        }

        @Override
        public UniformHolder uniform1f(UniformUpdateFrequency updateFrequency, String name, IntSupplier value) {
            return add(new FloatCachedUniform(name, updateFrequency, () -> (float) value.getAsInt()));
        }

        @Override
        public UniformHolder uniform1f(UniformUpdateFrequency updateFrequency, String name, DoubleSupplier value) {
            return add(new FloatCachedUniform(name, updateFrequency, () -> (float) value.getAsDouble()));
        }

        @Override
        public UniformHolder uniform1i(UniformUpdateFrequency updateFrequency, String name, IntSupplier value) {
            return add(new IntCachedUniform(name, updateFrequency, value));
        }

        @Override
        public UniformHolder uniform1b(UniformUpdateFrequency updateFrequency, String name, BooleanSupplier value) {
            return add(new BooleanCachedUniform(name, updateFrequency, value));
        }

        @Override
        public UniformHolder uniform2f(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector2f> value) {
            return add(new Float2VectorCachedUniform(name, updateFrequency, value));
        }

        // The converting suppliers below fill one scratch object per uniform instead of
        // allocating a fresh one on every update: VectorCachedUniform.doUpdate only compares
        // the supplied value against its own cached copy and copies it in (setFrom), never
        // retaining the supplied object, and the supplier is reachable from nowhere else.
        // Null/short sources reproduce the fresh-object defaults exactly (Vector4f's w is 1).

        @Override
        public UniformHolder uniform2i(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector2ic> value) {
            Vector2i scratch = new Vector2i();
            return add(new Int2VectorCachedUniform(name, updateFrequency, () -> {
                Vector2ic v = value.get();
                return v == null ? scratch.set(0, 0) : scratch.set(v.x(), v.y());
            }));
        }

        @Override
        public UniformHolder uniform3f(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector3fc> value) {
            Vector3f scratch = new Vector3f();
            return add(new Float3VectorCachedUniform(name, updateFrequency, () -> {
                Vector3fc v = value.get();
                return v == null ? scratch.set(0.0f, 0.0f, 0.0f) : scratch.set(v.x(), v.y(), v.z());
            }));
        }

        @Override
        public UniformHolder uniform3i(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector3ic> value) {
            Vector3i scratch = new Vector3i();
            return add(new Int3VectorCachedUniform(name, updateFrequency, () -> {
                Vector3ic v = value.get();
                return v == null ? scratch.set(0, 0, 0) : scratch.set(v.x(), v.y(), v.z());
            }));
        }

        @Override
        public UniformHolder uniformTruncated3f(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector4fc> value) {
            Vector3f scratch = new Vector3f();
            return add(new Float3VectorCachedUniform(name, updateFrequency, () -> {
                Vector4fc v = value.get();
                return v == null ? scratch.set(0.0f, 0.0f, 0.0f) : scratch.set(v.x(), v.y(), v.z());
            }));
        }

        @Override
        public UniformHolder uniform3d(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector3d> value) {
            Vector3f scratch = new Vector3f();
            return add(new Float3VectorCachedUniform(name, updateFrequency, () -> {
                Vector3d v = value.get();
                return v == null ? scratch.set(0.0f, 0.0f, 0.0f) : scratch.set((float) v.x, (float) v.y, (float) v.z);
            }));
        }

        @Override
        public UniformHolder uniform4f(UniformUpdateFrequency updateFrequency, String name, Supplier<Vector4fc> value) {
            Vector4f scratch = new Vector4f();
            return add(new Float4VectorCachedUniform(name, updateFrequency, () -> {
                Vector4fc v = value.get();
                return v == null ? scratch.set(0.0f, 0.0f, 0.0f, 1.0f) : scratch.set(v.x(), v.y(), v.z(), v.w());
            }));
        }

        @Override
        public UniformHolder uniform4fArray(UniformUpdateFrequency updateFrequency, String name, Supplier<float[]> value) {
            Vector4f scratch = new Vector4f();
            return add(new Float4VectorCachedUniform(name, updateFrequency, () -> {
                float[] a = value.get();
                return a != null && a.length >= 4
                        ? scratch.set(a[0], a[1], a[2], a[3])
                        : scratch.set(0.0f, 0.0f, 0.0f, 1.0f);
            }));
        }

        @Override
        public UniformHolder uniformMatrix(UniformUpdateFrequency updateFrequency, String name, Supplier<Matrix4fc> value) {
            Matrix4f scratch = new Matrix4f();
            return add(new Float4MatrixCachedUniform(name, updateFrequency, () -> {
                Matrix4fc m = value.get();
                return m == null ? scratch.identity() : scratch.set(m);
            }));
        }

        @Override
        public UniformHolder externallyManagedUniform(String name, UniformType type) {
            return this;
        }

        public CustomUniformFixedInputUniformsHolder build() {
            // Snapshot: later registrations on this builder (or a second build) must not
            // move a holder already handed out.
            return new CustomUniformFixedInputUniformsHolder(
                    new Object2ObjectLinkedOpenHashMap<>(uniforms));
        }
    }
}
