package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The preprocessed-source cache key is a mutable digest builder: callers build it, append the
 * GLSL-version variant, then {@code get} and later {@code put} with the same key object. The
 * appenders clear the cached finished value, so appending after a {@code finish()} (which every
 * {@code get}/{@code put} performs) is part of the shape - and it must keep hashing the whole
 * stream. {@code MessageDigest.digest()} resets the digest, so finishing on the live digest
 * made an append-after-finish key hash only the suffix appended since the finish: the namespace,
 * kind, source and defines silently dropped out, and the entry was filed under a key no fresh
 * equivalent key would ever produce.
 */
class PreprocessedSourceCacheKeyContractTest {

    private static final List<StringPair> DEFINES = List.of(new StringPair("MAX_LIGHTS", "8"));

    @BeforeEach
    void clearCache() {
        PreprocessedSourceCache.clear();
    }

    @AfterEach
    void clearCacheAfter() {
        PreprocessedSourceCache.clear();
    }

    @Test
    void appendingTheVariantAfterAFinishHashesTheWholeStream() {
        PreprocessedSourceCache.Key appended = PreprocessedSourceCache.key("glsl", "void main() {}", DEFINES);
        String withoutVariant = appended.finish();
        PreprocessedSourceCache.variant(appended, 450);

        PreprocessedSourceCache.Key fresh = PreprocessedSourceCache.key("glsl", "void main() {}", DEFINES);
        PreprocessedSourceCache.variant(fresh, 450);

        assertEquals(fresh.finish(), appended.finish());
        assertNotEquals(withoutVariant, appended.finish());
    }

    @Test
    void everyAppenderContinuesTheStreamAfterAFinish() {
        PreprocessedSourceCache.Key appended = PreprocessedSourceCache.key("properties", "a=b", List.of());
        appended.finish();
        appended.str("extra").bytes(new byte[] {1, 2, 3}).intVal(7);

        PreprocessedSourceCache.Key fresh = PreprocessedSourceCache.key("properties", "a=b", List.of());
        fresh.str("extra").bytes(new byte[] {1, 2, 3}).intVal(7);

        assertEquals(fresh.finish(), appended.finish());
    }

    @Test
    void anEntryPutUnderAnAppendAfterFinishKeyIsFoundByAFreshKey() {
        PreprocessedSourceCache.Key appended = PreprocessedSourceCache.key("glsl", "void main() {}", DEFINES);
        assertNull(PreprocessedSourceCache.get(appended));
        PreprocessedSourceCache.variant(appended, 450);
        PreprocessedSourceCache.put(appended, "preprocessed");

        PreprocessedSourceCache.Key fresh = PreprocessedSourceCache.key("glsl", "void main() {}", DEFINES);
        PreprocessedSourceCache.variant(fresh, 450);
        assertEquals("preprocessed", PreprocessedSourceCache.get(fresh));

        // The no-variant key is a different entry and stays empty.
        assertNull(PreprocessedSourceCache.get(
                PreprocessedSourceCache.key("glsl", "void main() {}", DEFINES)));
    }

    @Test
    void repeatedFinishesAreStableAndDistinctKeysStayDistinct() {
        PreprocessedSourceCache.Key key = PreprocessedSourceCache.key("glsl", "void main() {}", DEFINES);
        assertEquals(key.finish(), key.finish());
        assertNotEquals(key.finish(),
                PreprocessedSourceCache.key("glsl", "void other() {}", DEFINES).finish());
        assertNotEquals(key.finish(),
                PreprocessedSourceCache.key("properties", "void main() {}", DEFINES).finish());
    }
}
