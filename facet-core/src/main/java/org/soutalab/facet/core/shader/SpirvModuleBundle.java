package org.soutalab.facet.core.shader;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * One program's compiled SPIR-V, per stage: a graphics program carries the vertex and fragment
 * modules (the geometry module only when the source pack defined one); a compute program carries
 * the compute module alone and leaves the graphics stages null. Words are raw SPIR-V (32-bit),
 * validated against the SPIR-V magic number at construction - a bundle that is not SPIR-V is a
 * compiler bug, and it is refused here rather than at pipeline creation time on the render thread.
 * <p>
 * This is the facet-native replacement for the {@code GlProgram} type the old supplier-shaped
 * interface passed around: no GL program name, no GL state, just the compiled modules the Vulkan
 * HAL turns into pipelines.
 */
public record SpirvModuleBundle(int[] vertexWords, int[] fragmentWords, int[] geometryWords,
                                int[] computeWords) {

    /** The first word of every SPIR-V module. */
    public static final int SPIRV_MAGIC = 0x07230203;

    public SpirvModuleBundle {
        if (computeWords != null) {
            if (vertexWords != null || fragmentWords != null || geometryWords != null) {
                throw new IllegalArgumentException(
                        "a compute SpirvModuleBundle carries the compute module alone, not also "
                                + (vertexWords != null ? "vertexWords"
                                        : fragmentWords != null ? "fragmentWords" : "geometryWords"));
            }
            computeWords = checkedCopy("computeWords", computeWords);
        } else {
            vertexWords = checkedCopy("vertexWords", vertexWords);
            fragmentWords = checkedCopy("fragmentWords", fragmentWords);
            geometryWords = geometryWords == null ? null : checkedCopy("geometryWords", geometryWords);
        }
    }

    /** The graphics form: vertex and fragment modules, an optional geometry module, no compute. */
    public SpirvModuleBundle(int[] vertexWords, int[] fragmentWords, int[] geometryWords) {
        this(vertexWords, fragmentWords, geometryWords, null);
    }

    private static int[] checkedCopy(String name, int[] words) {
        Objects.requireNonNull(words, name);
        if (words.length == 0 || words[0] != SPIRV_MAGIC) {
            throw new IllegalArgumentException(name + " is not a SPIR-V module (bad magic or empty)");
        }
        return words.clone();
    }

    public static SpirvModuleBundle of(int[] vertexWords, int[] fragmentWords) {
        return new SpirvModuleBundle(vertexWords, fragmentWords, null);
    }

    /** The compute form: one compute module, no graphics stages. */
    public static SpirvModuleBundle compute(int[] computeWords) {
        return new SpirvModuleBundle(null, null, null, computeWords);
    }

    @Override
    public int[] vertexWords() {
        return vertexWords == null ? null : vertexWords.clone();
    }

    @Override
    public int[] fragmentWords() {
        return fragmentWords == null ? null : fragmentWords.clone();
    }

    @Override
    public int[] computeWords() {
        return computeWords == null ? null : computeWords.clone();
    }

    public boolean hasCompute() {
        return computeWords != null;
    }

    @Override
    public int[] geometryWords() {
        return geometryWords == null ? null : geometryWords.clone();
    }

    public Optional<int[]> geometry() {
        return geometryWords == null ? Optional.empty() : Optional.of(geometryWords.clone());
    }

    public boolean hasGeometry() {
        return geometryWords != null;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SpirvModuleBundle bundle)) {
            return false;
        }
        return Arrays.equals(vertexWords, bundle.vertexWords)
                && Arrays.equals(fragmentWords, bundle.fragmentWords)
                && Arrays.equals(geometryWords, bundle.geometryWords)
                && Arrays.equals(computeWords, bundle.computeWords);
    }

    @Override
    public int hashCode() {
        int result = Arrays.hashCode(vertexWords);
        result = 31 * result + Arrays.hashCode(fragmentWords);
        result = 31 * result + Arrays.hashCode(geometryWords);
        result = 31 * result + Arrays.hashCode(computeWords);
        return result;
    }

    @Override
    public String toString() {
        return "SpirvModuleBundle[vertex=" + (vertexWords == null ? "absent" : vertexWords.length + " words")
                + ", fragment=" + (fragmentWords == null ? "absent" : fragmentWords.length + " words")
                + ", geometry=" + (geometryWords == null ? "absent" : geometryWords.length + " words")
                + ", compute=" + (computeWords == null ? "absent" : computeWords.length + " words") + "]";
    }
}
