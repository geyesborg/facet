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
 * A cache key must encode the field sequence it was built from, not just the
 * concatenation of its fields. The original framing appended each field's
 * bytes and one zero separator, so a zero byte inside a field could be
 * re-read as the separator: moving a boundary across it (source into define
 * name, define name into value, content hash into define name) produced the
 * identical digest stream for different inputs, null and empty fields were
 * the same field, and a string field and a byte field with the same content
 * were the same field. The cache then served one input's preprocessed source
 * for another. Each pair below collided under that framing.
 */
class PreprocessedSourceCacheKeyEncodingContractTest {

    @BeforeEach
    void clearCache() {
        PreprocessedSourceCache.clear();
    }

    @AfterEach
    void clearCacheAfter() {
        PreprocessedSourceCache.clear();
    }

    @Test
    void aZeroInsideTheSourceCannotMoveTheDefineBoundary() {
        assertNotEquals(
                PreprocessedSourceCache.key("properties", "a\u0000b",
                        List.of(new StringPair("c", "d"))).finish(),
                PreprocessedSourceCache.key("properties", "a",
                        List.of(new StringPair("b\u0000c", "d"))).finish());
    }

    @Test
    void aZeroInsideADefineCannotMoveTheNameValueBoundary() {
        assertNotEquals(
                PreprocessedSourceCache.key("properties", "s",
                        List.of(new StringPair("a\u0000b", "c"))).finish(),
                PreprocessedSourceCache.key("properties", "s",
                        List.of(new StringPair("a", "b\u0000c"))).finish());
    }

    @Test
    void aZeroInsideTheContentHashCannotMoveTheDefineBoundary() {
        assertNotEquals(
                PreprocessedSourceCache.key("glsl", new byte[] {1, 0},
                        List.of(new StringPair("a", "b"))).finish(),
                PreprocessedSourceCache.key("glsl", new byte[] {1},
                        List.of(new StringPair("\u0000a", "b"))).finish());
    }

    @Test
    void nullAndEmptyFieldsAreDifferentFields() {
        assertNotEquals(
                PreprocessedSourceCache.key("properties", (String) null, List.of()).finish(),
                PreprocessedSourceCache.key("properties", "", List.of()).finish());
        assertNotEquals(
                PreprocessedSourceCache.key("glsl", (byte[]) null, List.of()).finish(),
                PreprocessedSourceCache.key("glsl", new byte[0], List.of()).finish());
    }

    @Test
    void fieldKindIsPartOfTheKey() {
        assertNotEquals(
                PreprocessedSourceCache.key("glsl", new byte[] {104}, List.of()).str("a").finish(),
                PreprocessedSourceCache.key("glsl", new byte[] {104}, List.of())
                        .bytes(new byte[] {97}).finish());
        assertNotEquals(
                PreprocessedSourceCache.key("glsl", new byte[] {104}, List.of())
                        .intVal(0x61000000).str("b").finish(),
                PreprocessedSourceCache.key("glsl", new byte[] {104}, List.of())
                        .bytes(new byte[] {97}).str("\u0000\u0000b").finish());
    }

    @Test
    void anEntryIsNotServedForTheBoundaryShiftedInput() {
        PreprocessedSourceCache.put(
                PreprocessedSourceCache.key("properties", "a\u0000b",
                        List.of(new StringPair("c", "d"))),
                "preprocessed");
        assertNull(PreprocessedSourceCache.get(
                PreprocessedSourceCache.key("properties", "a",
                        List.of(new StringPair("b\u0000c", "d")))));
        assertEquals("preprocessed", PreprocessedSourceCache.get(
                PreprocessedSourceCache.key("properties", "a\u0000b",
                        List.of(new StringPair("c", "d")))));
    }

    @Test
    void identicalInputsStillShareAnEntryAndTheVariantStillSplitsIt() {
        List<StringPair> defines = List.of(new StringPair("MAX_LIGHTS", "8"));
        assertEquals(
                PreprocessedSourceCache.key("glsl", new byte[] {1, 2}, defines).finish(),
                PreprocessedSourceCache.key("glsl", new byte[] {1, 2}, defines).finish());
        PreprocessedSourceCache.Key variant =
                PreprocessedSourceCache.key("glsl", new byte[] {1, 2}, defines);
        PreprocessedSourceCache.variant(variant, 450);
        assertNotEquals(variant.finish(),
                PreprocessedSourceCache.key("glsl", new byte[] {1, 2}, defines).finish());
        // Empty source, empty hash and no defines stay valid, distinct inputs.
        assertNotEquals(
                PreprocessedSourceCache.key("properties", "", List.of()).finish(),
                PreprocessedSourceCache.key("glsl", new byte[0], List.of()).finish());
    }
}
