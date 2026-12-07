package org.soutalab.facet.glcompat.states;

/** Remembers the source revision last sent for each uniform group. */
public abstract class GenerationTrackedState {

    private final int[] uploadedRevisions;
    private int uploadedGroups;

    protected GenerationTrackedState(int categoryCount) {
        uploadedRevisions = new int[categoryCount];
    }

    protected final boolean needsUpload(int category, int generation) {
        return (uploadedGroups & (1 << category)) == 0 || uploadedRevisions[category] != generation;
    }

    protected final void markUploaded(int category, int generation) {
        uploadedRevisions[category] = generation;
        uploadedGroups |= 1 << category;
    }

    protected final boolean isInitialized(int category) {
        return (uploadedGroups & (1 << category)) != 0;
    }
}
