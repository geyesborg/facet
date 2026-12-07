package org.soutalab.facet.glcompat;

import org.soutalab.facet.glcompat.states.GenerationTrackedState;

/**
 * Tracks the locations and uploaded revisions for a single link. Each program
 * retains its own uniform values across binds, so the same source revision can
 * be current in one program and still need an upload in another.
 */
final class CompatProgramUniformState extends GenerationTrackedState {

    private static final int MODEL_VIEW = 0;
    private static final int PROJECTION = 1;
    private static final int TEXTURE_MATRIX = 2;
    private static final int FRAGMENT = 3;
    private static final int COLOR = 4;
    private static final int LIGHTING = 5;
    private static final int CLIP_PLANE = 6;

    private final int[] linkedLocations;
    private volatile boolean valid = true;

    CompatProgramUniformState(int[] locations) {
        super(CLIP_PLANE + 1);
        linkedLocations = locations;
    }

    int[] getLocations() {
        return linkedLocations;
    }

    boolean isValid() {
        return valid;
    }

    void invalidate() {
        valid = false;
    }

    private void recordUpload(int category, int revision) {
        if (valid) {
            markUploaded(category, revision);
        }
    }

    boolean needsModelViewUpload(int revision) {
        return needsUpload(MODEL_VIEW, revision);
    }

    void markModelViewUploaded(int revision) {
        recordUpload(MODEL_VIEW, revision);
    }

    boolean needsProjectionUpload(int revision) {
        return needsUpload(PROJECTION, revision);
    }

    void markProjectionUploaded(int revision) {
        recordUpload(PROJECTION, revision);
    }

    boolean needsTextureMatrixUpload(int revision) {
        return needsUpload(TEXTURE_MATRIX, revision);
    }

    void markTextureMatrixUploaded(int revision) {
        recordUpload(TEXTURE_MATRIX, revision);
    }

    boolean needsFragmentUpload(int revision) {
        return needsUpload(FRAGMENT, revision);
    }

    void markFragmentUploaded(int revision) {
        recordUpload(FRAGMENT, revision);
    }

    boolean needsColorUpload(int revision) {
        return needsUpload(COLOR, revision);
    }

    void markColorUploaded(int revision) {
        recordUpload(COLOR, revision);
    }

    boolean needsLightingUpload(int revision) {
        return needsUpload(LIGHTING, revision);
    }

    void markLightingUploaded(int revision) {
        recordUpload(LIGHTING, revision);
    }

    boolean needsClipPlaneUpload(int revision) {
        return needsUpload(CLIP_PLANE, revision);
    }

    void markClipPlaneUploaded(int revision) {
        recordUpload(CLIP_PLANE, revision);
    }
}
