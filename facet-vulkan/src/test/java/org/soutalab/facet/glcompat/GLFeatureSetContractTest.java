package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class GLFeatureSetContractTest {

    @Test
    void maskOperationsPreserveBitMembershipAndEquality() {
        GLFeatureSet features = new GLFeatureSet();
        assertTrue(features.isEmpty());
        features.add(0b0101);
        features.add(Integer.MIN_VALUE);
        features.add(0b0001);
        assertEquals(Integer.MIN_VALUE | 0b0101, features.getMask());
        assertTrue(features.contains(0b0110));
        assertFalse(features.contains(0b0010));
        assertFalse(features.contains(0));

        features.remove(0b0011);
        GLFeatureSet same = new GLFeatureSet(Integer.MIN_VALUE | 0b0100);
        assertEquals(same, features);
        assertEquals(same.hashCode(), features.hashCode());

        features.setMask(-1);
        assertNotEquals(same, features);
        assertEquals(-1, features.getMask());
        features.clear();
        assertTrue(features.isEmpty());
        assertEquals(0, features.getMask());
    }
}
