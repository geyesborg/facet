package org.soutalab.facet.glcompat;

/**
 * The GL-less uniform-location hash: the one definition both sides of the GL-less path use.
 * {@code FacetGllessHint.glUniformLocation} (forge122) answers {@code glGetUniformLocation}
 * with the canonical location whenever the program store knows the program and the name; this
 * hash is what remains for the names that query cannot resolve - the hint returns it with bit
 * 30 set as a non-aliasing fallback - and {@code DirectGlProgramStore} (glcompat.backend)
 * builds the same hash for every declared name into a program's defensive hash-location table
 * at link, so a write that still arrives addressed by a bare hash resolves to the same member
 * a name-based write would. The function is 31*h + b over the name's UTF-8 bytes, masked to 30
 * bits, so it is never -1 for a non-empty name - the property vanilla's {@code ShaderManager}
 * needs to keep the uniform at all. {@code DirectGlGllessHashLocationTest} pins the values.
 */
public final class GllessLocationHash {

    private GllessLocationHash() {
    }

    /**
     * {@return the GL-less uniform-location hash of a name}
     *
     * <p>The UTF-8 bytes are folded in place instead of copied out with
     * {@code getBytes(UTF_8)} first: this runs for every declared name at
     * link and for every unresolvable location query, and the copy was
     * thrown away as soon as it was hashed. The byte sequence is exactly
     * the one {@code getBytes(UTF_8)} produced, signed bytes included -
     * an unpaired surrogate folds as the {@code '?'} replacement byte
     * that encoding substitutes for it - so every pinned value is
     * unchanged.
     */
    public static int hash(String name) {
        int hash = 0;
        int length = name.length();
        for (int i = 0; i < length; i++) {
            char c = name.charAt(i);
            if (c < 0x80) {
                hash = 31 * hash + c;
            } else if (c < 0x800) {
                hash = 31 * hash + (byte) (0xC0 | (c >> 6));
                hash = 31 * hash + (byte) (0x80 | (c & 0x3F));
            } else if (Character.isHighSurrogate(c)
                    && i + 1 < length && Character.isLowSurrogate(name.charAt(i + 1))) {
                int codePoint = Character.toCodePoint(c, name.charAt(++i));
                hash = 31 * hash + (byte) (0xF0 | (codePoint >> 18));
                hash = 31 * hash + (byte) (0x80 | ((codePoint >> 12) & 0x3F));
                hash = 31 * hash + (byte) (0x80 | ((codePoint >> 6) & 0x3F));
                hash = 31 * hash + (byte) (0x80 | (codePoint & 0x3F));
            } else if (Character.isSurrogate(c)) {
                hash = 31 * hash + '?';
            } else {
                hash = 31 * hash + (byte) (0xE0 | (c >> 12));
                hash = 31 * hash + (byte) (0x80 | ((c >> 6) & 0x3F));
                hash = 31 * hash + (byte) (0x80 | (c & 0x3F));
            }
        }
        return hash & 0x3FFFFFFF;
    }
}
