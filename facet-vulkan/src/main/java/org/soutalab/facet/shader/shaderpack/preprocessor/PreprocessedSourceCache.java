/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 * Replaces Angelica GLSM ShaderDiskCache with a lightweight in-memory cache.
 */
package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.jetbrains.annotations.Nullable;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class PreprocessedSourceCache {
    private static final int MAX_ENTRIES = 2048;
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private PreprocessedSourceCache() {
    }

    static final class Key {
        private final MessageDigest digest;
        private String finished;

        private Key(String namespace) {
            try {
                this.digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 unavailable", e);
            }
            str(namespace);
        }

        Key str(String value) {
            return field((byte) 'S',
                    value == null ? null : value.getBytes(StandardCharsets.UTF_8));
        }

        Key bytes(byte[] value) {
            return field((byte) 'B', value);
        }

        Key intVal(int value) {
            digest.update((byte) 'I');
            updateInt(value);
            finished = null;
            return this;
        }

        /**
         * Appends one field as a tag, a length ({@code -1} for null) and the
         * field bytes. The old framing appended the bytes and a single zero
         * separator, which is not an encoding of the field sequence: a zero
         * byte inside a field (a NUL in pack-controlled source or a define,
         * a zero in a content hash) could be re-read as the separator, so
         * moving a field boundary across it produced the same digest stream
         * for different kind/source/defines, and null and empty fields were
         * the same field. The cache then served one input's preprocessed
         * source for another. Tag and length make every boundary and the
         * null/empty distinction part of the stream; the cache is in-memory
         * only, so no stored key outlives the change.
         */
        private Key field(byte tag, byte[] value) {
            digest.update(tag);
            updateInt(value == null ? -1 : value.length);
            if (value != null) {
                digest.update(value);
            }
            finished = null;
            return this;
        }

        private void updateInt(int value) {
            digest.update((byte) (value >>> 24));
            digest.update((byte) (value >>> 16));
            digest.update((byte) (value >>> 8));
            digest.update((byte) value);
        }

        String finish() {
            if (finished == null) {
                try {
                    // digest() resets the digest it is called on, so finish on a
                    // clone: appending after a finish (str/bytes/intVal clear the
                    // cached value) must keep hashing the whole stream, not only
                    // the suffix appended since the last finish.
                    finished = Base64.getEncoder()
                            .encodeToString(((MessageDigest) digest.clone()).digest());
                } catch (CloneNotSupportedException e) {
                    throw new IllegalStateException("SHA-256 digest is not cloneable", e);
                }
            }
            return finished;
        }
    }

    static Key key(String kind, String source, Iterable<StringPair> defines) {
        return withDefines(new Key("facet-preprocess").str(kind).str(source), defines);
    }

    static Key key(String kind, byte[] contentHash, Iterable<StringPair> defines) {
        return withDefines(new Key("facet-preprocess").str(kind).bytes(contentHash), defines);
    }

    static void variant(@Nullable Key key, int value) {
        if (key != null) {
            key.intVal(value);
        }
    }

    private static Key withDefines(Key key, Iterable<StringPair> defines) {
        for (StringPair define : defines) {
            key.str(define.getKey()).str(define.getValue());
        }
        return key;
    }

    @Nullable
    static String get(@Nullable Key key) {
        return key == null ? null : CACHE.get(key.finish());
    }

    static void put(@Nullable Key key, String preprocessed) {
        if (key != null && preprocessed != null) {
            if (CACHE.size() >= MAX_ENTRIES) {
                CACHE.clear();
            }
            CACHE.put(key.finish(), preprocessed);
        }
    }

    static void clear() {
        CACHE.clear();
    }
}
