package org.soutalab.facet.glcompat.recording.commands;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLDebug;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLTypes;
import org.soutalab.facet.glcompat.states.PixelStoreState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memFree;
import org.soutalab.facet.glcompat.GLSMTextures;

/**
 * Command: glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels)
 * Specifies a subregion of a three-dimensional texture image during display list playback.
 *
 * <p>Pixel data is deep-copied off-heap at record time and the pixel-unpack state is
 * snapshotted alongside, so replay applies the same UNPACK_* parameters the recorder saw.
 */
public record TexSubImage3DCmd(
    int target,
    int level,
    int xoffset,
    int yoffset,
    int zoffset,
    int width,
    int height,
    int depth,
    int format,
    int type,
    @Nullable ByteBuffer pixels,
    @Nullable PixelStoreState unpack
) implements DisplayListCommand {

    public TexSubImage3DCmd {
        // Pixels replay under the unpack snapshot taken at record time:
        // execute() forces it before the upload and restores it after, so
        // a command frozen with pixels but no snapshot only died unnamed
        // inside PixelStoreState.applyDiff at replay. Refuse it here, by
        // name; the recorder always passes the live unpack state. No
        // pixels needs no snapshot, so that half stays normalized away.
        if (pixels != null) {
            Objects.requireNonNull(unpack, "unpack");
        } else {
            unpack = null;
        }
    }

    public static TexSubImage3DCmd fromIntBuffer(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, @Nullable IntBuffer pixels, PixelStoreState unpack) {
        return new TexSubImage3DCmd(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, PixelDataSnapshot.copy(pixels), unpack);
    }

    public static TexSubImage3DCmd fromFloatBuffer(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, @Nullable FloatBuffer pixels, PixelStoreState unpack) {
        return new TexSubImage3DCmd(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, PixelDataSnapshot.copy(pixels), unpack);
    }

    public static TexSubImage3DCmd fromDoubleBuffer(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, @Nullable DoubleBuffer pixels, PixelStoreState unpack) {
        return new TexSubImage3DCmd(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, PixelDataSnapshot.copy(pixels), unpack);
    }

    public static TexSubImage3DCmd fromByteBuffer(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, @Nullable ByteBuffer pixels, PixelStoreState unpack) {
        return new TexSubImage3DCmd(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, PixelDataSnapshot.copy(pixels), unpack);
    }

    @Override
    public void execute() {
        if (pixels == null) {
            GLSMTextures.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, (ByteBuffer) null);
            return;
        }
        GLStateManager.forcePixelUnpackState(unpack);
        try {
            GLSMTextures.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
        } finally {
            GLStateManager.restorePixelUnpackState(unpack);
        }
    }

    @Override
    public void delete() {
        if (pixels != null) {
            memFree(pixels);
        }
    }

    @Override
    public @NotNull String toString() {
        String dataStr = pixels != null ? (pixels.remaining() + " bytes") : "null";
        return String.format("TexSubImage3D(target=%s, level=%d, offset=(%d,%d,%d), %dx%dx%d, format=%s, type=%s, data=%s, unpack=%s)",
            GLDebug.getTextureTargetName(target), level, xoffset, yoffset, zoffset, width, height, depth,
            GLDebug.getTextureFormatName(format), GLTypes.name(type), dataStr, unpack);
    }
}
