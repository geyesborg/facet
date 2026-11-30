package org.soutalab.facet.glcompat;

import java.nio.charset.StandardCharsets;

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

    /** {@return the GL-less uniform-location hash of a name} */
    public static int hash(String name) {
        int hash = 0;
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            hash = 31 * hash + b;
        }
        return hash & 0x3FFFFFFF;
    }
}
