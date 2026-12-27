package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

/**
 * The workGroups / workGroupsRender setters refuse a non-positive axis
 * and a non-finite or non-positive scale and copy the caller's vector
 * in, so the stored dispatch shape cannot be desynced by the producer.
 * The Lombok getters handed the live internal vector back out, though:
 * any holder could rewrite an axis to zero or a scale to NaN after the
 * fact, and the compiler's dispatch-shape read would then silently
 * drop the stored shape to the relative or cover form instead of the
 * dispatch the entry names. The getters copy out, exactly as the
 * setters copy in; unset (null) stays the no-directive spelling.
 */
class ComputeSourceWorkGroupsGetterCopyContractTest {

    private static ComputeSource source() {
        return new ComputeSource("composite", "void main() {}", null);
    }

    @Test
    void unsetShapesStayNull() {
        ComputeSource source = source();
        assertNull(source.getWorkGroups());
        assertNull(source.getWorkGroupRelative());
    }

    @Test
    void mutatingTheReturnedWorkGroupsDoesNotMoveTheStoredShape() {
        ComputeSource source = source();
        source.setWorkGroups(new Vector3i(8, 4, 2));

        Vector3i handed = source.getWorkGroups();
        assertEquals(new Vector3i(8, 4, 2), handed);
        handed.set(0, -1, 0);

        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
        assertNotSame(handed, source.getWorkGroups());
    }

    @Test
    void mutatingTheReturnedRelativeScaleDoesNotMoveTheStoredShape() {
        ComputeSource source = source();
        source.setWorkGroupRelative(new Vector2f(0.5f, 0.25f));

        Vector2f handed = source.getWorkGroupRelative();
        assertEquals(new Vector2f(0.5f, 0.25f), handed);
        handed.set(Float.NaN, 0.0f);

        assertEquals(new Vector2f(0.5f, 0.25f), source.getWorkGroupRelative());
        assertNotSame(handed, source.getWorkGroupRelative());
    }
}
