package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout.UniformField;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout.UniformType;
import org.soutalab.facet.core.shader.PackExecutionPlan.RenderTargetSpec;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6819: {@link PackExecutionPlan#targetNamedOrNull(String)} and
 * {@link PackUniformLayout#fieldNamedOrNull(String)} are the allocation-free
 * forms of the plan's Optional lookups that per-frame paths read. Every name
 * must answer the same target/field (or null) through both forms, including
 * missing, null, empty and first-declared duplicate names.
 */
class PackExecutionPlanNullableLookupContractTest {

    private static RenderTargetSpec target(String name) {
        return new RenderTargetSpec(name, RenderTargetSpec.Kind.COLOR_TEXTURE,
                37, 1.0f, false, new float[]{0f, 0f, 0f, 1f});
    }

    private static UniformField field(String name, int offset) {
        return new UniformField(name, UniformType.VEC4, offset, 16);
    }

    private static PackExecutionPlan plan(RenderTargetSpec... targets) {
        return new PackExecutionPlan(List.of(targets),
                new PackUniformLayout(List.of(), 0), List.of());
    }

    @Test
    void targetNamedOrNullMatchesOptionalForPresentMissingAndNullNames() {
        RenderTargetSpec colortex0 = target("colortex0");
        PackExecutionPlan plan = plan(colortex0);

        assertSame(colortex0, plan.targetNamedOrNull("colortex0"));
        assertSame(plan.targetNamed("colortex0").orElseThrow(),
                plan.targetNamedOrNull("colortex0"));
        assertNull(plan.targetNamedOrNull("depthtex0"));
        assertTrue(plan.targetNamed("depthtex0").isEmpty());
        assertNull(plan.targetNamedOrNull(""));
        assertNull(plan.targetNamedOrNull(null));
        assertTrue(plan.targetNamed(null).isEmpty());

        PackExecutionPlan empty = plan();
        assertNull(empty.targetNamedOrNull("colortex0"));
        assertTrue(empty.targetNamed("colortex0").isEmpty());
    }

    @Test
    void targetNamedOrNullKeepsFirstDeclaredDuplicateLikeTheDerivedIndex() {
        RenderTargetSpec first = target("colortex0");
        RenderTargetSpec second = target("colortex0");
        PackExecutionPlan plan = plan(first, second);

        assertSame(first, plan.targetNamedOrNull("colortex0"));
        assertSame(plan.targetNamed("colortex0").orElseThrow(),
                plan.targetNamedOrNull("colortex0"));
    }

    @Test
    void fieldNamedOrNullMatchesOptionalForPresentMissingAndNullNames() {
        UniformField params0 = field("iris_WeatherParams0", 0);
        PackUniformLayout layout = new PackUniformLayout(
                List.of(params0, field("sunAngle", 16)), 32);

        assertSame(params0, layout.fieldNamedOrNull("iris_WeatherParams0"));
        assertSame(layout.fieldNamed("iris_WeatherParams0").orElseThrow(),
                layout.fieldNamedOrNull("iris_WeatherParams0"));
        assertNull(layout.fieldNamedOrNull("iris_WeatherParams3"));
        assertTrue(layout.fieldNamed("iris_WeatherParams3").isEmpty());
        assertNull(layout.fieldNamedOrNull(""));
        assertNull(layout.fieldNamedOrNull(null));
        assertTrue(layout.fieldNamed(null).isEmpty());

        PackUniformLayout empty = new PackUniformLayout(List.of(), 0);
        assertNull(empty.fieldNamedOrNull("sunAngle"));
        assertTrue(empty.fieldNamed("sunAngle").isEmpty());
    }

    @Test
    void fieldNamedOrNullKeepsFirstDeclaredDuplicateLikeTheDerivedIndex() {
        UniformField first = field("sunAngle", 0);
        UniformField second = field("sunAngle", 16);
        PackUniformLayout layout = new PackUniformLayout(List.of(first, second), 32);

        assertSame(first, layout.fieldNamedOrNull("sunAngle"));
        assertSame(layout.fieldNamed("sunAngle").orElseThrow(),
                layout.fieldNamedOrNull("sunAngle"));
    }
}
