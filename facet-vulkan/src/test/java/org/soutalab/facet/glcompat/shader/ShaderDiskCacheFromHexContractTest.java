package org.soutalab.facet.glcompat.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Rebuilding a cache key from a marker-file digest validates it by scanning
 * for exactly 64 lowercase hex characters instead of recompiling the
 * {@code [0-9a-f]{64}} regex for every marker line. The ruling is unchanged:
 * only a digest {@link ShaderDiskCache.Key#hex()} could have produced is
 * accepted, stored as given; anything else is refused before a key exists.
 */
class ShaderDiskCacheFromHexContractTest {

    private static final String DIGEST = "0123456789abcdef".repeat(4);

    @Test
    void validDigestsAreAcceptedAndStoredAsGiven() {
        for (String hex : new String[] {"0".repeat(64), "f".repeat(64), DIGEST,
                "deadbeef".repeat(8), "a".repeat(63) + "9"}) {
            ShaderDiskCache.Key key = ShaderDiskCache.Key.fromHex("layer", hex);
            assertEquals(hex, key.hex());
            assertEquals(Path.of("root", "layer", hex + ".bin"), key.path(Path.of("root")));
        }
    }

    @Test
    void malformedDigestsAreRefused() {
        String[] malformed = {
            "",
            "0".repeat(63),
            "0".repeat(65),
            DIGEST + "\n",
            "A" + DIGEST.substring(1),
            DIGEST.substring(0, 63) + "F",
            DIGEST.substring(0, 63) + "g",
            DIGEST.substring(0, 32) + " " + DIGEST.substring(33),
            DIGEST.substring(0, 32) + "-" + DIGEST.substring(33),
            // A fullwidth digit is not an ASCII hex digit.
            DIGEST.substring(0, 63) + "９",
            "0x" + DIGEST.substring(2),
        };
        for (String hex : malformed) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ShaderDiskCache.Key.fromHex("layer", hex), hex);
            assertTrue(e.getMessage().startsWith("Not a SHA-256 digest: "), e.getMessage());
        }
        // A valid digest still rebuilds after the refusals.
        assertEquals(DIGEST, ShaderDiskCache.Key.fromHex("layer", DIGEST).hex());
    }

    @Test
    void nullDigestStillThrowsNullPointerException() {
        assertThrows(NullPointerException.class, () -> ShaderDiskCache.Key.fromHex("layer", null));
    }
}
