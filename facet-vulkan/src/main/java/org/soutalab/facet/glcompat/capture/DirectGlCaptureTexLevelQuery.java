package org.soutalab.facet.glcompat.capture;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.CaptureUploadContext;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.VulkanTextureRegistry;

/**
 * The {@code glGetTexLevelParameter*} size answers split out of
 * {@link DirectGlCaptureEntry} (issue #449).
 *
 * <p>Pure structural split, no behaviour change: the bound form still answers
 * from the named form's per-level record, level 0 still falls back to the
 * recorded texture extent, a level with no record still answers 0, and the
 * owning entry keeps thin delegating wrappers with the original signatures.
 */
final class DirectGlCaptureTexLevelQuery {

    /**
     * The bound texture's recorded extent answer for the queried level, or 0.
     * <p>
     * The uploads record every level they specify, so a mip level above 0 answers its own recorded
     * size; answering 0 there made the caller substitute the fixed 256 fallback, which is the wrong
     * divisor for any texture whose level 1 is not 256 square. A level with no record still answers
     * 0 (the caller's fallback seat), and level 0 keeps the recorded-extent route it always used.
     */
    static int texLevelSize(int target, int level, int pname) {
        if (target != 0x0DE1 || level < 0) { // GL_TEXTURE_2D
            return 0;
        }
        int name = NativeTextureBindings.current().texture2d();
        int recorded = texLevelSizeNamed(name, level, pname);
        if (recorded > 0 || level != 0) {
            return recorded;
        }
        int[] extent = VulkanTextureRegistry.captureStore().textureExtent(name);
        return extent == null ? 0
                : org.soutalab.facet.vulkan.TextureLevelAnswer.answer(extent[0], extent[1], pname);
    }

    /**
     * The named texture's recorded extent answer for the queried level, or 0 when that level was
     * never specified. This is the DSA spelling's answer: like the named int form, it reports the
     * record and invents no fallback.
     */
    static int texLevelSizeNamed(int texture, int level, int pname) {
        if (texture <= 0 || level < 0) {
            return 0;
        }
        int[] extent = VulkanTextureRegistry.captureStore().texLevels()
                .get(CaptureUploadContext.texLevelKey(texture, level));
        return extent == null ? 0
                : org.soutalab.facet.vulkan.TextureLevelAnswer.answer(extent[0], extent[1], pname);
    }

    /** {@code glGetTextureLevelParameteriv/i64v}: the DSA spelling of the recorded level extent. */
    static void getTexLevelParameterNamed(int texture, int level, int pname, long out, boolean wide) {
        if (out == 0L) {
            return;
        }
        long value = 0L;
        int[] extent = texture > 0 ? VulkanTextureRegistry.captureStore().texLevels()
                .get(CaptureUploadContext.texLevelKey(texture, level)) : null;
        if (extent != null) {
            if (pname == 0x1000) {
                value = extent[0]; // GL_TEXTURE_WIDTH
            } else if (pname == 0x1001) {
                value = extent[1]; // GL_TEXTURE_HEIGHT
            } else if (pname == 0x1003) {
                value = extent[2]; // GL_TEXTURE_INTERNAL_FORMAT
            }
        }
        if (wide) {
            MemoryUtil.memPutLong(out, value);
        } else {
            MemoryUtil.memPutInt(out, (int) value);
        }
    }

    /**
     * The recorded level parameter of the texture a target resolves to (the stub's
     * {@code glGetTexLevelParameter} answer). Moved here from the entry as a static: the body
     * never touched entry instance state, resolving the target through
     * {@link CaptureUploadContext#current()} and reading the capture store only.
     */
    static int texLevelParam(int target, int level, int pname) {
        int name = CaptureUploadContext.current().uploadTargetName(target);
        int[] dims = VulkanTextureRegistry.captureStore().texLevels()
                .get(CaptureUploadContext.texLevelKey(name, level));
        if (dims == null) {
            return 0;
        }
        switch (pname) {
            case 0x1000: // GL_TEXTURE_WIDTH
                return dims[0];
            case 0x1001: // GL_TEXTURE_HEIGHT
                return dims[1];
            case 0x1003: // GL_TEXTURE_INTERNAL_FORMAT
                return dims[2];
            case 0x1005: // GL_TEXTURE_BORDER
                return 0;
            // GL_TEXTURE_RED/GREEN/BLUE/ALPHA/LUMINANCE/INTENSITY_SIZE.
            case 0x805C:
            case 0x805D:
            case 0x805E:
            case 0x805F:
            case 0x8060:
            case 0x8061:
                return 8;
            default:
                return 0;
        }
    }

}
