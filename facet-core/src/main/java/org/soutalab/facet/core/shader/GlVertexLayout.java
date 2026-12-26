/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

import java.util.List;
import java.util.Objects;

/**
 * The GL-side vertex layouts the Lane 2 capture can meet, keyed by the same format id the
 * immediate path's own table assigns ({@code VulkanImmediateFormats} in the vulkan module,
 * whose javadoc enumerates the layouts against {@code DefaultVertexFormats} from the
 * decompiled sources). This core copy exists so the pack vertex repack
 * ({@link PackVertexRepack}) and its contract tests can name the fields without the core
 * module depending on the vulkan module; the two tables must agree, and the repack test
 * pins every id's stride against the widths the vulkan table documents.
 *
 * <p>Field order and offsets are the runtime ones: vanilla's {@code VertexFormat} advances
 * by each element's own size and pads nothing, so a 3-byte normal plus a 1-byte padding
 * make a 16- or 28-byte vertex with no alignment rounding.
 */
public final class GlVertexLayout {

    /** One vertex field's semantic identity. */
    public enum Field {
        POSITION, COLOR, TEXCOORD, LIGHTMAP, NORMAL
    }

    /** The storage class of one field's components. */
    public enum Storage {
        FLOAT32, UBYTE8, SBYTE8, SHORT16
    }

    /** One field of a layout: semantic, byte offset inside the vertex, storage, components. */
    public record FieldSpec(Field field, int offsetBytes, Storage storage, int components) {

        public FieldSpec {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(storage, "storage");
            if (offsetBytes < 0) {
                throw new IllegalArgumentException(
                        "field offsetBytes must not be negative: " + field + " at " + offsetBytes);
            }
            if (components < 1 || components > 4) {
                throw new IllegalArgumentException(
                        "field components must be 1..4: " + field + " has " + components);
            }
        }

        /** The byte width of this field inside one vertex. */
        public int byteLength() {
            int componentBytes = switch (storage) {
                case FLOAT32 -> 4;
                case SHORT16 -> 2;
                case UBYTE8, SBYTE8 -> 1;
            };
            return components * componentBytes;
        }
    }

    /** One layout: its format id, its stride and its fields in storage order. */
    public record Layout(int formatId, int strideBytes, List<FieldSpec> fields) {

        public Layout {
            // Snapshot the field table: layout() hands out the shared
            // BY_ID entries, so a retained caller list would let one
            // producer move a layout every later repack reads, and
            // fields() would hand that same live list to every holder.
            // The built-in table already passes List.of; this makes the
            // freeze the record's contract instead of producer discipline.
            fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
            if (formatId < 0) {
                throw new IllegalArgumentException("formatId must not be negative: " + formatId);
            }
            if (strideBytes <= 0) {
                throw new IllegalArgumentException(
                        "strideBytes must be positive: layout " + formatId + " has " + strideBytes);
            }
            // Readers size-check a source as strideBytes * vertexCount and
            // then read each field at offsetBytes within every vertex, so a
            // field reaching past the stride reads the next vertex's bytes
            // (and past the checked end on the last vertex) instead of the
            // field it names. Refuse that here, where the layout freezes.
            // A repeated semantic stays legal: field() answers the first
            // match, which is how a multi-UV layout names only its first set.
            for (FieldSpec spec : fields) {
                long end = (long) spec.offsetBytes() + spec.byteLength();
                if (end > strideBytes) {
                    throw new IllegalArgumentException(
                            "field " + spec.field() + " at offset " + spec.offsetBytes()
                                    + " with byte length " + spec.byteLength()
                                    + " extends past strideBytes " + strideBytes
                                    + " of layout " + formatId);
                }
            }
        }

        /** The spec of one semantic field, or null when the layout does not carry it. */
        public FieldSpec field(Field field) {
            for (FieldSpec spec : fields) {
                if (spec.field() == field) {
                    return spec;
                }
            }
            return null;
        }
    }

    private static FieldSpec f(Field field, int offset, Storage storage, int components) {
        return new FieldSpec(field, offset, storage, components);
    }

    /**
     * A replayed model display list: the bytes of the item layout (4), whose colour element holds no colour the game
     * set. Vanilla's model lists carry position, texture and normal only, so GL colours every vertex with the current
     * colour; naming the element here would hide that colour behind the mesh's own filler white. Used by the pack
     * capture alone, so it has no row in {@code VulkanImmediateFormats}.
     */
    public static final int MODEL_LIST = 14;

    private static final Layout[] BY_ID = new Layout[15];

    static {
        // 1 POSITION_COLOR: pos3f col4ub, 16 bytes.
        BY_ID[1] = new Layout(1, 16, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.COLOR, 12, Storage.UBYTE8, 4)));
        // 2 POSITION_TEX_COLOR: pos3f tex2f col4ub, 24 bytes.
        BY_ID[2] = new Layout(2, 24, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2),
                f(Field.COLOR, 20, Storage.UBYTE8, 4)));
        // 3 BLOCK: pos3f col4ub tex2f lightmap2s, 28 bytes.
        BY_ID[3] = new Layout(3, 28, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.COLOR, 12, Storage.UBYTE8, 4),
                f(Field.TEXCOORD, 16, Storage.FLOAT32, 2),
                f(Field.LIGHTMAP, 24, Storage.SHORT16, 2)));
        // 4 ITEM: pos3f col4ub tex2f nrm3b pad1b, 28 bytes.
        BY_ID[4] = new Layout(4, 28, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.COLOR, 12, Storage.UBYTE8, 4),
                f(Field.TEXCOORD, 16, Storage.FLOAT32, 2),
                f(Field.NORMAL, 24, Storage.SBYTE8, 3)));
        // 5 PARTICLE_POSITION_TEX_COLOR_LMAP: pos3f tex2f col4ub lightmap2s, 28 bytes.
        BY_ID[5] = new Layout(5, 28, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2),
                f(Field.COLOR, 20, Storage.UBYTE8, 4),
                f(Field.LIGHTMAP, 24, Storage.SHORT16, 2)));
        // 6 POSITION_TEX: pos3f tex2f, 20 bytes.
        BY_ID[6] = new Layout(6, 20, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2)));
        // 7 POSITION: pos3f, 12 bytes.
        BY_ID[7] = new Layout(7, 12, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3)));
        // 8 POSITION_TEX_COLOR_NORMAL: pos3f tex2f col4ub nrm3b pad1b, 28 bytes.
        BY_ID[8] = new Layout(8, 28, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2),
                f(Field.COLOR, 20, Storage.UBYTE8, 4),
                f(Field.NORMAL, 24, Storage.SBYTE8, 3)));
        // 9 POSITION_TEX_NORMAL / OLDMODEL_POSITION_TEX_NORMAL: pos3f tex2f nrm3b pad1b, 24 bytes.
        BY_ID[9] = new Layout(9, 24, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2),
                f(Field.NORMAL, 20, Storage.SBYTE8, 3)));
        // 10 POSITION_NORMAL: pos3f nrm3b pad1b, 16 bytes.
        BY_ID[10] = new Layout(10, 16, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.NORMAL, 12, Storage.SBYTE8, 3)));
        // 11 POSITION_TEX_NORMAL_FLOAT (a mod layout): pos3f tex2f nrm3f, 32 bytes.
        BY_ID[11] = new Layout(11, 32, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2),
                f(Field.NORMAL, 20, Storage.FLOAT32, 3)));
        // 13 COMBINE4: pos3f and four tex2f sets, 44 bytes. Only the first UV set is a
        // texture coordinate for the pack ABI; the rest belong to the multi-unit combine
        // the fixed path answers, and the repack does not invent a consumer for them.
        BY_ID[13] = new Layout(13, 44, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 12, Storage.FLOAT32, 2)));
        // 14 MODEL_LIST: pos3f (filler 4) tex2f nrm3b pad1b, 28 bytes.
        BY_ID[MODEL_LIST] = new Layout(MODEL_LIST, 28, List.of(
                f(Field.POSITION, 0, Storage.FLOAT32, 3),
                f(Field.TEXCOORD, 16, Storage.FLOAT32, 2),
                f(Field.NORMAL, 24, Storage.SBYTE8, 3)));
    }

    /** The layout of a format id, or null when the id names no layout the capture can read. */
    public static Layout layout(int formatId) {
        return formatId >= 0 && formatId < BY_ID.length ? BY_ID[formatId] : null;
    }

    private GlVertexLayout() {
    }
}
