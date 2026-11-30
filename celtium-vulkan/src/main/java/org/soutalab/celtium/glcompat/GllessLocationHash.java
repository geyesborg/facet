package org.soutalab.celtium.glcompat;

import java.nio.charset.StandardCharsets;

/**
 * The GL-less uniform-location hash: the one definition both sides of the GL-less path use.
 * {@code CeltiumGllessHint.glUniformLocation} (forge122) answers {@code glGetUniformLocation}
 * with this hash of the caller's name, and {@code DirectGlProgramStore} (glcompat.backend)
 * builds the same hash for every declared name into a program's hash-location table at link,
 * so a location answered on the GL-less path resolves to the same member a name-based write
 * would. The function is 31*h + b over the name's UTF-8 bytes, masked to 30 bits, so it is
 * never -1 for a non-empty name - the property vanilla's {@code ShaderManager} needs to keep
 * the uniform at all. {@code DirectGlGllessHashLocationTest} pins the values.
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
