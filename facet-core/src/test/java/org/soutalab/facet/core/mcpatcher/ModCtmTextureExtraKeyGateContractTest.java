package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@link ModCtmTexture#supportedType} settled its extra-key gate by
 * asking a fixed key set {@code containsAll} on every section, even
 * though most sections carry no extra keys at all. The gate now walks
 * the section's own keys (empty settles at once, one switch per key
 * carried). The accepted spellings per type, the refusals, and the
 * null rulings must stay exactly the fixed sets'.
 */
class ModCtmTextureExtraKeyGateContractTest {

    @Test
    void emptyExtraKeysPassEveryGate() {
        assertEquals(ModCtmTexture.Type.PLAIN,
                ModCtmTexture.supportedType(null, 0, new HashSet<>()));
        assertEquals(ModCtmTexture.Type.CTM,
                ModCtmTexture.supportedType("ctm", 1, new HashSet<>()));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("pattern", 0, new HashSet<>()));
        assertEquals(ModCtmTexture.Type.ELDRITCH,
                ModCtmTexture.supportedType("eldritch", 0, new HashSet<>()));
    }

    @Test
    void everyAcceptedKeyStillPassesItsGate() {
        // any-type gate: light only
        assertEquals(ModCtmTexture.Type.PLAIN,
                ModCtmTexture.supportedType("normal", 0, Set.of("light")));
        assertEquals(ModCtmTexture.Type.PILLAR,
                ModCtmTexture.supportedType("pillar", 1, Set.of("light")));
        assertEquals(ModCtmTexture.Type.ALTERNATE,
                ModCtmTexture.supportedType("ar", 0, Set.of("light")));
        // joined gate: light and the join options, together and singly
        for (String key : List.of("light", "ignore_states", "connect_inside",
                "connect_to", "use_actual_state")) {
            assertEquals(ModCtmTexture.Type.CTM,
                    ModCtmTexture.supportedType("ctm", 1, Set.of(key)), key);
            assertEquals(ModCtmTexture.Type.EDGES,
                    ModCtmTexture.supportedType("edges", 2, Set.of(key)), key);
            assertEquals(ModCtmTexture.Type.HORIZONTAL,
                    ModCtmTexture.supportedType("ctmh", 0, Set.of(key)), key);
            assertEquals(ModCtmTexture.Type.SIMPLE,
                    ModCtmTexture.supportedType("sctm", 0, Set.of(key)), key);
        }
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType(
                "ctm", 1, Set.of("light", "ignore_states", "connect_inside",
                        "connect_to", "use_actual_state")));
        // grid gate: light and the grid size keys
        for (String key : List.of("light", "size", "width", "height")) {
            assertEquals(ModCtmTexture.Type.PATTERN,
                    ModCtmTexture.supportedType("pattern", 0, Set.of(key)), key);
            assertEquals(ModCtmTexture.Type.RANDOM,
                    ModCtmTexture.supportedType("random", 0, Set.of(key)), key);
        }
        assertEquals(ModCtmTexture.Type.RANDOM, ModCtmTexture.supportedType(
                "r", 0, Set.of("light", "size", "width", "height")));
    }

    @Test
    void keysFromAnotherGateAndUnknownKeysStillRefuse() {
        // a joined key does not pass the any-type or grid gates
        assertNull(ModCtmTexture.supportedType("normal", 0, Set.of("ignore_states")));
        assertNull(ModCtmTexture.supportedType("eldritch", 0, Set.of("connect_to")));
        assertNull(ModCtmTexture.supportedType("pattern", 0, Set.of("connect_inside")));
        // a grid key does not pass the any-type or joined gates
        assertNull(ModCtmTexture.supportedType("ar", 0, Set.of("size")));
        assertNull(ModCtmTexture.supportedType("ctm", 1, Set.of("width")));
        // one bad key among good ones refuses the whole section
        assertNull(ModCtmTexture.supportedType(
                "ctm", 1, Set.of("light", "ignore_states", "bogus")));
        assertNull(ModCtmTexture.supportedType(
                "random", 0, Set.of("light", "size", "bogus")));
        // case and padding are not folded for keys, as before
        assertNull(ModCtmTexture.supportedType("normal", 0, Set.of("Light")));
        assertNull(ModCtmTexture.supportedType("ctm", 1, Set.of(" light")));
    }

    @Test
    void nullRulingsStayExact() {
        // a null key throws, as the immutable sets' containsAll did
        Set<String> nullKey = new HashSet<>();
        nullKey.add(null);
        assertThrows(NullPointerException.class,
                () -> ModCtmTexture.supportedType("normal", 0, nullKey));
        assertThrows(NullPointerException.class,
                () -> ModCtmTexture.supportedType("ctm", 1, nullKey));
        assertThrows(NullPointerException.class,
                () -> ModCtmTexture.supportedType("pattern", 0, nullKey));
        // a null key set throws for a recognised type whose gate is read
        assertThrows(NullPointerException.class,
                () -> ModCtmTexture.supportedType("normal", 0, null));
        assertThrows(NullPointerException.class,
                () -> ModCtmTexture.supportedType(null, 0, null));
        // ...but an unrecognised type never reads the gate, and the
        // pattern/random/ar/eldritch texture count is read first
        assertNull(ModCtmTexture.supportedType("overlay", 0, null));
        assertNull(ModCtmTexture.supportedType("pattern", 1, null));
        assertNull(ModCtmTexture.supportedType("eldritch", 2, null));
    }

    @Test
    void gateWalksTheSectionsOwnKeys() throws IOException {
        // Structural pin, labelled as such: which side of the gate is
        // walked is only observable through timing and this scan.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/"
                        + "mcpatcher/ModCtmTexture.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("private static boolean anyTypeKeysOnly("),
                "the any-type gate must walk the section's keys");
        assertTrue(source.contains("private static boolean joinedKeysOnly("),
                "the joined gate must walk the section's keys");
        assertTrue(source.contains("private static boolean gridKeysOnly("),
                "the grid gate must walk the section's keys");
        assertTrue(!source.contains("ANY_TYPE_KEYS")
                        && !source.contains("JOINED_KEYS")
                        && !source.contains("GRID_KEYS"),
                "the fixed key sets must not come back beside the walks");
    }

    private static Path findRepoFile(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get(relative);
    }
}
