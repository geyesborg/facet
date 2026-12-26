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
 * <p>
 * {@code declaredType} is the full GLSL type spelling the binding was declared under
 * ({@code uimage3D}, {@code sampler2D}, {@code usampler2D}, ...), or {@code null} when the
 * declaring route does not surface one (buffer blocks, terrain fetch bindings). The
 * executor needs the spelling when a name resolves to nothing: the placeholder it binds
 * instead must match the declaration's dimensionality and component class, or the draw
 * that touches it is a view-type / format VUID violation (shadow hunt C4-07).
 */
public record NamedDescriptorBinding(String name, int binding, DescriptorBindingPlan.Kind kind,
                                     boolean shadowSampler, String declaredType) {

    public NamedDescriptorBinding {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        // A blank declared type is not the documented "no spelling" state -
        // that is null, which the executor reads as no shape knowledge. A
        // blank string would be read as a spelling and match no placeholder
        // shape, so refuse it where the binding freezes.
        if (declaredType != null && declaredType.isBlank()) {
            throw new IllegalArgumentException("declaredType must not be blank");
        }
        if (binding < 0) {
            throw new IllegalArgumentException("binding must not be negative: " + binding);
        }
    }

    /** A binding whose declaring route surfaces no GLSL type spelling. */
    public NamedDescriptorBinding(String name, int binding, DescriptorBindingPlan.Kind kind,
                                  boolean shadowSampler) {
        this(name, binding, kind, shadowSampler, null);
    }

    /** A binding with no shadow-sampler declaration (the common case). */
    public NamedDescriptorBinding(String name, int binding, DescriptorBindingPlan.Kind kind) {
        this(name, binding, kind, false, null);
    }
}
