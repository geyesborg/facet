package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shape contract (per AGENTS.md, the code's shape is itself the contract here):
 * {@code FacetLodDriver} shares one {@link LodColumnIngester} between the frame thread
 * (live chunk ingest) and the integrated-server thread (supplied-chunk ingest), so the
 * ingester must hold no mutable instance state — all scratch is call-local. A deterministic
 * runtime race test would need a live World/Chunk pair on two threads; this census fails
 * the moment per-call state moves back into a field.
 */
class LodColumnIngesterStatelessTest {

    @Test
    void ingesterHoldsNoInstanceState() {
        for (Field field : LodColumnIngester.class.getDeclaredFields()) {
            assertTrue(Modifier.isStatic(field.getModifiers()),
                    "LodColumnIngester must stay stateless for concurrent ingest; found instance field "
                            + field.getName());
        }
        // The one remaining field is the public column-count constant.
        assertEquals(8, LodColumnIngester.L1_CHUNK_COLS);
    }
}
