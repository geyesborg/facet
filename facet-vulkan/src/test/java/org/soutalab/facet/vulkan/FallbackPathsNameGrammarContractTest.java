package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The summary is one space-separated {@code path:attempts=..,fast=..,fallback=..,fastRate=..}
 * entry per registered path inside {@code fallbackPaths=[...]}, so a path name carrying
 * whitespace or one of the grammar's delimiters would print as extra entries or fields and
 * make the census unreadable - the invisibility this instrumentation exists to end, in a
 * second shape. Registration must refuse such a name before it reaches the table, the same
 * way it already refuses a null or empty one.
 */
class FallbackPathsNameGrammarContractTest {

    @BeforeEach
    void clearRegistry() {
        FallbackPaths.clearForTests();
    }

    @Test
    void whitespaceAndControlNamesAreRefusedAndNotRegistered() {
        for (String name : new String[] {" ", "terrain engine", " terrain.engine",
                "terrain.engine ", "terrain\tengine", "terrain\nengine", "terrain\u0001engine"}) {
            assertThrows(IllegalArgumentException.class, () -> FallbackPaths.register(name), name);
        }
        assertThrows(IllegalArgumentException.class, () -> FallbackPaths.attempt("terrain engine"));
        assertEquals("fallbackPaths=[]", FallbackPaths.summary());
    }

    @Test
    void summaryDelimiterNamesAreRefusedAndNotRegistered() {
        for (String name : new String[] {"terrain:engine", "terrain,engine", "terrain=engine",
                "terrain[engine", "terrain]engine", "]", "a:b=1,fast=9"}) {
            assertThrows(IllegalArgumentException.class, () -> FallbackPaths.register(name), name);
        }
        assertEquals("fallbackPaths=[]", FallbackPaths.summary());
    }

    @Test
    void dottedNamesAndTheDeclaredConstantsStillRegister() {
        FallbackPaths.Handle handle = FallbackPaths.register("terrain.engine-2_fast");
        handle.attempt();
        handle.fast();
        for (String constant : new String[] {FallbackPaths.TERRAIN_ENGINE,
                FallbackPaths.TERRAIN_UPLOAD, FallbackPaths.SYNC_TIMELINE,
                FallbackPaths.RING_ALLOC}) {
            assertNotNull(FallbackPaths.register(constant), constant);
        }
        assertTrue(FallbackPaths.summary().contains(
                "terrain.engine-2_fast:attempts=1,fast=1,fallback=0,fastRate=1.000"),
                FallbackPaths.summary());
    }
}
