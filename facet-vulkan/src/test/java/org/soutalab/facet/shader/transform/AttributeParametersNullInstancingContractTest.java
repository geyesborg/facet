package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.parameter.AttributeParameters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A parameter set with no instancing mode cannot be a transform-cache key:
 * {@code hashCode()} dereferences the mode's ordinal while {@code equals()}
 * compares it happily, so the set built and compared fine and then died
 * unnamed when the cache hashed its snapshot. The constructor refuses the
 * null by name instead; every real mode keeps its hash/equals separation.
 */
class AttributeParametersNullInstancingContractTest {

    @Test
    void nullInstancingIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new AttributeParameters(Patch.ATTRIBUTES, false, InputAvailability.ALL, null));
        assertEquals("instancing", e.getMessage());
    }

    @Test
    void nullInstancingIsRefusedByNameInTheFullForm() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new AttributeParameters(Patch.ATTRIBUTES, false, false, InputAvailability.ALL,
                        null, false, null, true));
        assertEquals("instancing", e.getMessage());
    }

    @Test
    void realModesKeepTheirCacheKeySeparation() {
        AttributeParameters none = new AttributeParameters(
                Patch.ATTRIBUTES, false, InputAvailability.ALL, ShaderInstancing.NONE);
        AttributeParameters noneAgain = new AttributeParameters(
                Patch.ATTRIBUTES, false, InputAvailability.ALL, ShaderInstancing.NONE);
        AttributeParameters weather = new AttributeParameters(
                Patch.ATTRIBUTES, false, InputAvailability.ALL, ShaderInstancing.WEATHER);
        assertEquals(none, noneAgain);
        assertEquals(none.hashCode(), noneAgain.hashCode());
        assertNotEquals(none, weather);
        assertEquals(weather, weather.snapshot());
        assertEquals(weather.hashCode(), weather.snapshot().hashCode());
        // The short form's NONE default is unchanged.
        assertEquals(ShaderInstancing.NONE,
                new AttributeParameters(Patch.ATTRIBUTES, false, InputAvailability.ALL).instancing);
    }
}
