/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3 (MC/GLSM-free).
 */
package org.soutalab.facet.shader.texture;

import org.jetbrains.annotations.Nullable;

public enum PBRType {
    NORMAL("_n", 0x7F7FFFFF),
    SPECULAR("_s", 0x00000000);

    private static final PBRType[] VALUES = values();

    private final String suffix;
    private final int defaultValue;

    PBRType(String suffix, int defaultValue) {
        this.suffix = suffix;
        this.defaultValue = defaultValue;
    }

    public String getSuffix() {
        return suffix;
    }

    public int getDefaultValue() {
        return defaultValue;
    }

    public String appendToFileLocation(String fileLocation) {
        int extensionIndex = extensionIndex(fileLocation);
        if (extensionIndex != -1) {
            // Splice the suffix in place: the two substrings this used to
            // concatenate were throwaway copies of the whole location,
            // paid per companion sprite on atlas load.
            return new StringBuilder(fileLocation.length() + suffix.length())
                    .append(fileLocation, 0, extensionIndex)
                    .append(suffix)
                    .append(fileLocation, extensionIndex, fileLocation.length())
                    .toString();
        }
        return fileLocation + suffix;
    }

    /**
     * The extension dot of the final path segment, or -1 when that
     * segment has none: a dot in a directory segment
     * ({@code textures.v2/stone}) is not an extension, and splicing the
     * suffix in there named a companion in a different directory that
     * no resource pack ships, so the sprite silently lost its PBR
     * companion (and a {@code _n} under a dotted directory was never
     * recognised as one).
     */
    private static int extensionIndex(String fileLocation) {
        int slash = Math.max(fileLocation.lastIndexOf('/'), fileLocation.lastIndexOf('\\'));
        int dot = fileLocation.lastIndexOf('.');
        return dot > slash + 1 ? dot : -1;
    }

    @Nullable
    public static PBRType fromFileLocation(String fileLocation) {
        int extensionIndex = extensionIndex(fileLocation);
        int baseEnd = extensionIndex != -1 ? extensionIndex : fileLocation.length();
        for (PBRType type : VALUES) {
            // The suffix ending at baseEnd is exactly the old
            // substring(0, baseEnd).endsWith(suffix) test, without
            // copying the base to ask it.
            if (baseEnd >= type.suffix.length()
                    && fileLocation.regionMatches(baseEnd - type.suffix.length(),
                            type.suffix, 0, type.suffix.length())) {
                return type;
            }
        }
        return null;
    }
}
