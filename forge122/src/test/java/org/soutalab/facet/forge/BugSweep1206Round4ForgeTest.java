package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.impl.render.entity.EntityBearingChunks;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round4ForgeTest {

    @Test
    void shaderFrameStateFeederSmoothHalfLifeGuardsNaN() throws Exception {
        Method m = ShaderFrameStateFeeder.class.getDeclaredMethod(
                "smoothHalfLife", float.class, float.class, float.class, float.class, float.class);
        m.setAccessible(true);

        assertEquals(0.5f, (float) m.invoke(null, 0.5f, Float.NaN, 0.016f, 1.0f, 1.0f));
        assertEquals(0.5f, (float) m.invoke(null, 0.5f, 1.0f, Float.NaN, 1.0f, 1.0f));
        assertEquals(1.0f, (float) m.invoke(null, 0.5f, 1.0f, 0.016f, Float.NaN, 1.0f));
        assertTrue(Float.isFinite((float) m.invoke(null, 0.5f, 0.2f, 0.016f, 1.0f, Float.NaN)));
    }

    @Test
    void entityBearingChunksClearNullIsSafe() {
        assertDoesNotThrow(() -> EntityBearingChunks.clear(null));
    }
}
