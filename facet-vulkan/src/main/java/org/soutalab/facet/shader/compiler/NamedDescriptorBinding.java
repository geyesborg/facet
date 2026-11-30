/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.core.shader.DescriptorBindingPlan;

import java.util.Objects;

/**
 * One descriptor binding of a compiled pack program, with the GLSL uniform name it was declared
 * under ({@code colortex0}, {@code shadowtex1}, {@code depthtex2}, a custom texture name, ...).
 * The core contract's {@link DescriptorBindingPlan} deliberately carries only (binding, kind);
 * execution needs the name to resolve a binding to the plan's render targets, so the compiler
 * retains the names here, keyed by program in {@link CompiledShaderPack#namedBindings()}.
 * <p>
 * {@code shadowSampler} records the GLSL declaration type fact - the sampler was declared
 * {@code sampler*Shadow} - because the executor must choose a comparison sampler from the
 * declaration, never from the name: colour targets named {@code shadowcolor*} are not shadow
 * samplers and plainly-named {@code sampler2DShadow} declarations are (diagnosis T0-5f).
 */
public record NamedDescriptorBinding(String name, int binding, DescriptorBindingPlan.Kind kind,
                                     boolean shadowSampler) {

    public NamedDescriptorBinding {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        if (binding < 0) {
            throw new IllegalArgumentException("binding must not be negative: " + binding);
        }
    }

    /** A binding with no shadow-sampler declaration (the common case). */
    public NamedDescriptorBinding(String name, int binding, DescriptorBindingPlan.Kind kind) {
        this(name, binding, kind, false);
    }
}
