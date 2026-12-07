package org.soutalab.facet.glcompat.ffp;

import org.soutalab.facet.glcompat.states.GenerationTrackedState;

/**
 * Remembers what a fixed-function variant has received. Uniforms persist on the
 * program object when another variant is bound, so each variant compares draw
 * inputs with its own last uploads.
 */
final class ProgramUniformState extends GenerationTrackedState {

    private static final int MODEL_VIEW = 0;
    private static final int PROJECTION = 1;
    private static final int TEXTURE_MATRIX = 2;
    private static final int LIGHTING = 3;
    private static final int FRAGMENT = 4;
    private static final int COLOR = 5;
    private static final int NORMAL = 6;
    private static final int TEX_COORD = 7;
    private static final int TEX_GEN = 8;
    private static final int CLIP_PLANE = 9;
    private static final int LIGHTMAP = 10;
    private static final int LINE_WIDTH = 11;
    private static final int VIEWPORT = 12;
    private static final int LINE_STIPPLE = 13;
    private static final int WEATHER_PARAMS = 14;

    private int uploadedValues;
    private float uploadedLightmapX;
    private float uploadedLightmapY;
    private float uploadedLineWidth;
    private int uploadedViewportX;
    private int uploadedViewportY;
    private int uploadedViewportWidth;
    private int uploadedViewportHeight;
    private int uploadedStipple;

    ProgramUniformState() {
        super(WEATHER_PARAMS + 1);
    }

    boolean needsModelViewUpload(int revision) {
        return needsUpload(MODEL_VIEW, revision);
    }

    void markModelViewUploaded(int revision) {
        markUploaded(MODEL_VIEW, revision);
    }

    boolean needsProjectionUpload(int revision) {
        return needsUpload(PROJECTION, revision);
    }

    void markProjectionUploaded(int revision) {
        markUploaded(PROJECTION, revision);
    }

    boolean needsTextureMatrixUpload(int revision) {
        return needsUpload(TEXTURE_MATRIX, revision);
    }

    void markTextureMatrixUploaded(int revision) {
        markUploaded(TEXTURE_MATRIX, revision);
    }

    boolean needsLightingUpload(int revision) {
        return needsUpload(LIGHTING, revision);
    }

    void markLightingUploaded(int revision) {
        markUploaded(LIGHTING, revision);
    }

    boolean needsFragmentUpload(int revision) {
        return needsUpload(FRAGMENT, revision);
    }

    void markFragmentUploaded(int revision) {
        markUploaded(FRAGMENT, revision);
    }

    boolean needsColorUpload(int revision) {
        return needsUpload(COLOR, revision);
    }

    void markColorUploaded(int revision) {
        markUploaded(COLOR, revision);
    }

    boolean needsNormalUpload(int revision) {
        return needsUpload(NORMAL, revision);
    }

    void markNormalUploaded(int revision) {
        markUploaded(NORMAL, revision);
    }

    boolean needsTexCoordUpload(int revision) {
        return needsUpload(TEX_COORD, revision);
    }

    void markTexCoordUploaded(int revision) {
        markUploaded(TEX_COORD, revision);
    }

    boolean needsTexGenUpload(int revision) {
        return needsUpload(TEX_GEN, revision);
    }

    void markTexGenUploaded(int revision) {
        markUploaded(TEX_GEN, revision);
    }

    boolean needsClipPlaneUpload(int revision) {
        return needsUpload(CLIP_PLANE, revision);
    }

    void markClipPlaneUploaded(int revision) {
        markUploaded(CLIP_PLANE, revision);
    }

    boolean needsWeatherParamsUpload(int revision) {
        return needsUpload(WEATHER_PARAMS, revision);
    }

    void markWeatherParamsUploaded(int revision) {
        markUploaded(WEATHER_PARAMS, revision);
    }

    boolean needsLightmapUpload(float x, float y) {
        return uploadedLightmapX != x || uploadedLightmapY != y || !hasValue(LIGHTMAP);
    }

    void markLightmapUploaded(float x, float y) {
        uploadedLightmapX = x;
        uploadedLightmapY = y;
        uploadedValues |= 1 << LIGHTMAP;
    }

    boolean needsLineWidthUpload(float width) {
        return uploadedLineWidth != width || !hasValue(LINE_WIDTH);
    }

    void markLineWidthUploaded(float width) {
        uploadedLineWidth = width;
        uploadedValues |= 1 << LINE_WIDTH;
    }

    boolean needsViewportUpload(int x, int y, int width, int height) {
        return uploadedViewportX != x || uploadedViewportY != y
            || uploadedViewportWidth != width || uploadedViewportHeight != height || !hasValue(VIEWPORT);
    }

    void markViewportUploaded(int x, int y, int width, int height) {
        uploadedViewportX = x;
        uploadedViewportY = y;
        uploadedViewportWidth = width;
        uploadedViewportHeight = height;
        uploadedValues |= 1 << VIEWPORT;
    }

    boolean needsLineStippleUpload(int packed) {
        return uploadedStipple != packed || !hasValue(LINE_STIPPLE);
    }

    void markLineStippleUploaded(int packed) {
        uploadedStipple = packed;
        uploadedValues |= 1 << LINE_STIPPLE;
    }

    private boolean hasValue(int category) {
        return (uploadedValues & (1 << category)) != 0;
    }
}
