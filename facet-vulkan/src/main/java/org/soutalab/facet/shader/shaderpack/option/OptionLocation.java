package org.soutalab.facet.shader.shaderpack.option;

import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import java.util.Objects;

/**
 * Encapsulates a single location of an option.
 */
public class OptionLocation {
    private final AbsolutePackPath filePath;
    private final int lineIndex;

    public OptionLocation(AbsolutePackPath filePath, int lineIndex) {
        this.filePath = Objects.requireNonNull(filePath, "filePath");
        if (lineIndex < 0) {
            throw new IllegalArgumentException("lineIndex must not be negative: " + lineIndex);
        }
        this.lineIndex = lineIndex;
    }

    public AbsolutePackPath getFilePath() {
        return filePath;
    }

    /**
     * Gets the index of the line this option is on.
     * Note that this is the index - so the first line is
     * 0, the second is 1, etc.
     */
    public int getLineIndex() {
        return lineIndex;
    }
}
