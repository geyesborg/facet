package org.soutalab.facet.shader.uniforms.custom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;

/**
 * The fixed-input holder's table was a plain hash map handed live from {@code Builder.build()}:
 * {@code getAll()} - which seeds {@code CustomUniforms}' update order - iterated in hash-bucket
 * order instead of the order suppliers registered the inputs, and a later registration on the
 * builder (or a second {@code build()}) moved a holder already handed out. The contract here:
 * registration order for {@code getAll()} and {@code updateAll()}, a snapshot at build time, and
 * re-registering a name replacing its uniform at its first position, like the linked variable
 * tables in {@code CustomUniforms} beside this holder.
 */
class CustomUniformFixedInputOrderContractTest {

    private static final UniformUpdateFrequency PER_FRAME = UniformUpdateFrequency.PER_FRAME;

    private static final List<String> NAMES = List.of(
            "frameTimeCounter", "sunAngle", "shadowAngle", "rainStrength",
            "wetness", "eyeAltitude", "moonPhase", "frameCounter",
            "aspectRatio", "viewWidth", "viewHeight", "near");

    private static List<String> namesOf(CustomUniformFixedInputUniformsHolder holder) {
        List<String> names = new ArrayList<>();
        for (CachedUniform uniform : holder.getAll()) {
            names.add(uniform.getName());
        }
        return names;
    }

    @Test
    void getAllAndUpdateAllFollowRegistrationOrder() {
        List<String> updated = new ArrayList<>();
        CustomUniformFixedInputUniformsHolder.Builder builder =
                new CustomUniformFixedInputUniformsHolder.Builder();
        for (String name : NAMES) {
            builder.uniform1f(PER_FRAME, name, () -> {
                updated.add(name);
                return 1.0f;
            });
        }
        CustomUniformFixedInputUniformsHolder holder = builder.build();

        assertEquals(NAMES, namesOf(holder));
        holder.updateAll();
        assertEquals(NAMES, updated);
    }

    @Test
    void buildSnapshotsTheTableAgainstLaterRegistrations() {
        CustomUniformFixedInputUniformsHolder.Builder builder =
                new CustomUniformFixedInputUniformsHolder.Builder();
        builder.uniform1f(PER_FRAME, "sunAngle", () -> 1.0f);
        builder.uniform1f(PER_FRAME, "rainStrength", () -> 2.0f);
        CustomUniformFixedInputUniformsHolder first = builder.build();
        CachedUniform firstSun = first.get("sunAngle");

        builder.uniform1f(PER_FRAME, "wetness", () -> 3.0f);
        builder.uniform1f(PER_FRAME, "sunAngle", () -> 9.0f);
        CustomUniformFixedInputUniformsHolder second = builder.build();

        assertEquals(List.of("sunAngle", "rainStrength"), namesOf(first));
        assertNull(first.get("wetness"));
        assertSame(firstSun, first.get("sunAngle"));

        assertEquals(List.of("sunAngle", "rainStrength", "wetness"), namesOf(second));
        assertNotSame(firstSun, second.get("sunAngle"));
    }

    @Test
    void reRegisteringReplacesTheUniformAtItsFirstPosition() {
        CustomUniformFixedInputUniformsHolder.Builder builder =
                new CustomUniformFixedInputUniformsHolder.Builder();
        builder.uniform1f(PER_FRAME, "sunAngle", () -> 1.0f);
        builder.uniform1f(PER_FRAME, "rainStrength", () -> 2.0f);
        builder.uniform1f(PER_FRAME, "wetness", () -> 3.0f);
        builder.uniform1f(PER_FRAME, "rainStrength", () -> 7.0f);
        CustomUniformFixedInputUniformsHolder holder = builder.build();

        assertEquals(List.of("sunAngle", "rainStrength", "wetness"), namesOf(holder));
        holder.updateAll();
        FunctionReturn result = new FunctionReturn();
        holder.get("rainStrength").writeTo(result);
        assertEquals(7.0f, result.floatReturn);
    }
}
