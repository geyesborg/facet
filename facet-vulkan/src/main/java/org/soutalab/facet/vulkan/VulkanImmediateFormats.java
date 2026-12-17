package org.soutalab.facet.vulkan;

/**
 * The vertex layouts the immediate path recognises, in one place.
 * <p>
 * The id set is defined by the mapping in the uploader mixin, and everything that has to agree with it - the acceptance mask,
 * the range check, the stride table, and every counter that reports per-format activity - used to carry its own idea of how
 * many there were. Three counters in a row were found to be hiding an id behind their own length: the end-of-run acceptance
 * report stopped at 6 and hid 7, the arrival census stopped at 8 and hid 9, and the incremental acceptance table stopped at 7
 * and hid 8 and 9. Each was invisible until someone widened it.
 * <p>
 * So the count lives here, and the counters are sized from it rather than from whichever ids happened to exist on the day they
 * were written.
 * <h2>The mapping against {@code DefaultVertexFormats}, enumerated</h2>
 * Every format vanilla declares is listed below with the id it maps to. The element lists and the widths are from the
 * decompiled sources, not from a sample of what one run happened to draw: a layout is identified by its element list
 * <em>and</em> its byte width, because two of these formats differ in nothing else.
 * <pre>
 * DefaultVertexFormats             elements                                          width  id  pipeline
 * POSITION_COLOR                   pos3f col4ub                                       16    1  VulkanImmediateColourRecordsPipeline
 * POSITION_TEX_COLOR               pos3f tex2f col4ub                                 24    2  VulkanImmediateTextureRecordsPipeline
 * BLOCK                            pos3f col4ub tex2f lightmap2s                      28    3  VulkanImmediateBlockRecordsPipeline
 * ITEM                             pos3f col4ub tex2f nrm3b pad1b                     28    4  VulkanImmediateItemRecordsPipeline
 * PARTICLE_POSITION_TEX_COLOR_LMAP pos3f tex2f col4ub lightmap2s                     28    5  VulkanImmediateParticleRecordsPipeline
 * POSITION_TEX                     pos3f tex2f                                        20    6  VulkanImmediateTextureRecordsPipeline, colourless
 * POSITION                         pos3f                                              12    7  VulkanImmediateTextureRecordsPipeline, one attribute
 * POSITION_TEX_COLOR_NORMAL        pos3f tex2f col4ub nrm3b pad1b                     28    8  VulkanImmediateTextureRecordsPipeline, tex+colour
 * POSITION_TEX_NORMAL              pos3f tex2f nrm3b pad1b                            24    9  VulkanImmediateTextureRecordsPipeline, colourless+tex
 * OLDMODEL_POSITION_TEX_NORMAL     pos3f tex2f nrm3b pad1b                            24    9  the same; the element lists are identical
 * POSITION_NORMAL                  pos3f nrm3b pad1b                                  16   10  VulkanImmediateTextureRecordsPipeline, position only
 * POSITION_TEX_LMAP_COLOR          pos3f tex2f lightmap2s col4ub                      28   -   refused by name, unused in vanilla
 *
 * The widths are the runtime ones: vanilla's {@code VertexFormat.addElement} advances by the element's own
 * {@code getSize()} and pads nothing, so a 3-byte normal and a 1-byte padding make {@code POSITION_NORMAL} 16 bytes with
 * no rounding at all, {@code POSITION_TEX_NORMAL} 24 and {@code ITEM} 28 rather than the multiples of four an
 * aligned-stride table would give them. They were read back from the game's own {@code DefaultVertexFormats} through its
 * {@code getSize()}, not computed from the element list here.
 * </pre>
 * Three rows are worth a sentence each, because all three were wrong before this table existed:
 * <ul>
 * <li>{@code POSITION_NORMAL} had no branch in the mapping at all, so it fell through to id 0 and was refused. Its only user
 * is {@code Render.renderOffsetAABB}, the white box {@code RenderEntity.doRender} draws for an entity whose renderer is
 * missing - which is why that box is the visible symptom of a missing row in this table. It is 16 bytes: 12 for the
 * position, 3 for the normal and 1 of padding, with no colour and no texture, so the colour is whatever the game had
 * current (white, in that call).</li>
 * <li>{@code POSITION_TEX_NORMAL} and {@code OLDMODEL_POSITION_TEX_NORMAL} carry the same element list as each other -
 * position, texture, a 3-byte normal and a padding byte, 24 bytes - and differ from {@code POSITION_TEX_COLOR_NORMAL} only in
 * that they have no colour element and are four bytes narrower, 24 against 28. A comparison that stopped at the element list
 * answered the 24-byte form with the id-8 layout and then refused it for carrying 24 bytes where 28 were expected, which is
 * what kept the fishing line, both fireballs, the dragon fireball and the painting off the native path. Four call sites in
 * vanilla, not a hypothetical.</li>
 * <li>{@code POSITION_TEX_LMAP_COLOR} is the one vanilla format with no id. It is declared in {@code DefaultVertexFormats}
 * and referenced nowhere in Minecraft or Forge, and its element list is the particle layout with the last two elements
 * swapped; answering a 28-byte vertex with the particle pipeline because the width matches - and it does match, 28 - is
 * exactly the kind of guess this table exists to stop. The uploader refuses it by name.</li>
 * </ul>
 * <h2>The sweep: what the game actually hands to {@code BufferBuilder.begin}</h2>
 * The table above is every format {@code DefaultVertexFormats} declares. This is what the decompiled Minecraft and Forge
 * sources pass to {@code begin}/{@code func_181668_a}, counted, so a row that is declared but never drawn is not
 * confused with one that is drawn:
 * <pre>
 * format                            Minecraft call sites  Forge call sites  id
 * POSITION_TEX_COLOR                29 + 1 (mode 5)       5                  2
 * POSITION_TEX                      25                    2                  6
 * POSITION_COLOR                    12+8+8+3+2 (modes 5/7/3/6/1)  1            1
 * POSITION                          6                     0                  7
 * POSITION_TEX_NORMAL               4                     0                  9
 * BLOCK                             4                     2                  3
 * PARTICLE_POSITION_TEX_COLOR_LMAP  3                     0                  5
 * POSITION_TEX_COLOR_NORMAL         2                     0                  8
 * ITEM                              2                     1                  4
 * POSITION_NORMAL                   1 ({@code Render.renderOffsetAABB})  0    10
 * OLDMODEL_POSITION_TEX_NORMAL      1                     0                  9
 * POSITION_TEX_LMAP_COLOR           0                     0                  refused by name
 * the 32-byte particle layout       2 ({@code ParticleExplosionLarge},
 *                                     {@code ParticleSweepAttack})           refused by name
 * </pre>
 * The last two rows are the refusals, and both are refused rather than answered with a pipeline that only has the width
 * in common with them:
 * <ul>
 * <li>{@code POSITION_TEX_LMAP_COLOR} is declared and referenced nowhere (above).</li>
 * <li>The 32-byte particle layout is built inline -
 * {@code new VertexFormat().addElement(POSITION_3F).addElement(TEX_2F).addElement(COLOR_4UB).addElement(TEX_2S)
 * .addElement(NORMAL_3B).addElement(PADDING_1B)}, 12+8+4+4+3+1 - by {@code ParticleExplosionLarge} and
 * {@code ParticleSweepAttack} and by nothing else. It is the particle layout with a normal and its padding appended,
 * so the particle pipeline's four attributes would land on the right offsets at the wrong stride; it is left refused
 * until something draws it, and no scene in this workspace does.</li>
 * <li>The {@code RealmsDefaultVertexFormat} copies resolve through the same lists as their standard namesakes -
 * {@code RealmsBufferBuilder.begin} forwards to the real {@code BufferBuilder} - except
 * {@code POSITION_TEX2_COLOR}, whose second UV element is {@code TEX_2S} at index 1, which is text-identical to
 * {@code POSITION_TEX_LMAP_COLOR} and refused with it.</li>
 * </ul>
 * <h2>How this table is checked against the running game</h2>
 * Three instruments, named so the check can be repeated rather than believed:
 * <ul>
 * <li>{@code facet immediate formats offered/accepted: idN=x/y} - the per-format arrival and acceptance histogram,
 * sized from {@link #COUNT}. A layout that is mapped but still refused shows up as {@code idN=x/0}; a layout the table
 * cannot name never appears at all and lands in {@code id0}.</li>
 * <li>{@code FACET_UNMAPPED count=N shape=[<element text> | size=W count=C>} - the uploader's census of the shapes
 * answered id 0, which is what names the thing the table is missing. This is the instrument that caught the two wrong
 * constants above: the dumped text read {@code 2,UV,Short} while the constants said {@code 2,UV,Unsigned Short}, and no
 * {@code id3} or {@code id5} row existed. Measured in that state: {@code id0=138/0 ... id6=902/902 id7=753/752
 * id9=12/12 id10=162/162}, with the unmapped shape being PARTICLE_POSITION_TEX_COLOR_LMAP.</li>
 * <li>{@code FACET_UNMAPPED_LAYOUT ... sameElementList=[...]} - the bounded once-per-shape comparison against the
 * standard formats, which says whether an unmapped arrival is a mod format or one of vanilla's own at a width the table
 * disagrees about.</li>
 * </ul>
 * One thing this key does not see, stated so it is not mistaken for a complete identity: {@code toString()} omits an
 * element's index, so a mod format carrying a second <em>float</em> UV element at index 1 would read exactly like
 * {@code POSITION_TEX} at the same width. No vanilla format does that, the two {@code TEX_2S} lists above are the ones
 * that differ only by index and both are refused, and the uploader's unmapped-shape dump prints the indices beside the
 * text so such a format would be visible if one ever arrives.
 */
public final class VulkanImmediateFormats {

    /** Colour only: the plain immediate quads. */
    public static final int POSITION_COLOR = 1;
    /** Position, texture and colour. */
    public static final int POSITION_TEX_COLOR = 2;
    /** The block layout, with its packed light and normal. */
    public static final int BLOCK = 3;
    /** The item and entity layout: position, texture, colour and a normal the lit shaders read. */
    public static final int ITEM = 4;
    /** Particles: position, texture, colour and a light map. */
    public static final int PARTICLE = 5;
    /** Colourless position and texture: the sky, the clouds and the water surface. */
    public static final int POSITION_TEX = 6;
    /** Position only: twelve bytes, with the colour the game had current passed in the push block. */
    public static final int POSITION = 7;

    /**
     * {@return whether a layout samples a texture at all}.
     *
     * <p>One place, because the preflight asked it with {@code format != 1} and that answer was wrong for every
     * colourless layout: {@code POSITION} (7) and {@code POSITION_NORMAL} (10) carry no texture element either, so a
     * batch in one of them that happened to be offered while some texture was bound was refused for having no mirror
     * for it. Measured on the videoSettings scene (leg gv-vset-r27-site): {@code drawnByFormat=[... 7:0 ...]} with
     * {@code REFUSALS_BY_FORMAT {7 preflight: format=7 texture=104 (no mirror for this GL id)}} - and that refusal is
     * the Sodium-style screen's missing translucent backdrop, because {@code Gui.drawRect} (which the option
     * description's box goes through) draws in {@code POSITION}.
     */
    /**
     * {@return whether a layout carries no per-vertex colour (or modulates by the current GL colour, as
     * {@link #ITEM} does) and therefore requires the recorder to snapshot and track {@code glColor4f} as
     * group state}.
     *
     * <p>Single source of truth for the recorder's capture, merge-split, and fast-path gates. Previously
     * inlined as {@code formatId == 7 || formatId == 6 || formatId == 9 || formatId == 4} at seven sites,
     * which omitted {@link #POSITION_NORMAL} (10) and {@link #POSITION_TEX_NORMAL_FLOAT} (11): any
     * {@code POSITION_NORMAL} draw tinted via {@code GlStateManager.color} (such as Flan's Mod F10 debug
     * hitboxes in {@code ModelDriveable.renderOffsetAABB}, issue #1129) received {@code group.color == null}
     * and rendered as opaque solid white {@code (1, 1, 1, 1)} instead of its translucent colour.
     */
    public static boolean usesCurrentColor(int id) {
        switch (id) {
            case ITEM:                      // 4
            case POSITION_TEX:              // 6
            case POSITION:                  // 7
            case POSITION_TEX_NORMAL:       // 9
            case POSITION_NORMAL:           // 10
            case POSITION_TEX_NORMAL_FLOAT: // 11
            case COMBINE4:                  // 13: Xaero's map tiles, tinted by GuiMap's glColor(b, b, b, 1)
                return true;
            default:
                return false;
        }
    }

    public static boolean samplesTexture(int id) {
        switch (id) {
            case POSITION_COLOR:      // 1
            case POSITION:            // 7
            case POSITION_NORMAL:     // 10
                return false;
            default:
                return id > 0;
        }
    }

    /**
     * {@return whether a layout carries a normal element a fixed-function lighting evaluation
     * can consume}.
     *
     * <p>This is the set of layouts whose draws can be lit from their own normals: the four
     * textured-family layouts below, plus {@link #ITEM}, whose family has its own lit pipeline.
     * The recorder attaches the lighting payload to exactly this set (BH-29): a payload on a
     * layout outside it would land on bytes the layout's shaders read as fog - the flat-sky
     * failure the payload rule exists to prevent - and a layout inside it that is denied the
     * payload renders unlit however the game set its lights (paintings and fireballs in
     * {@code POSITION_TEX_NORMAL}, mod entities and TESRs in {@code POSITION_TEX_COLOR_NORMAL}).
     * {@code BLOCK} is not in the set: its normal is packed into the block renderer's own
     * lighting, which is a different seat. {@code PARTICLE} is not either: the particle layouts
     * that arrive carrying a trailing normal are compacted into the normal-less particle layout
     * before a pipeline ever sees them.
     */
    public static boolean carriesNormal(int id) {
        switch (id) {
            case ITEM:                      // 4
            case POSITION_TEX_COLOR_NORMAL: // 8
            case POSITION_TEX_NORMAL:       // 9
            case POSITION_NORMAL:           // 10
            case POSITION_TEX_NORMAL_FLOAT: // 11
                return true;
            default:
                return false;
        }
    }
    /** Position, texture, colour and a normal: 28 bytes, the widest of the standard formats. */
    public static final int POSITION_TEX_COLOR_NORMAL = 8;
    /**
     * Position, texture, a normal and a padding byte: 24 bytes, colourless.
     * <p>
     * Carries both {@code POSITION_TEX_NORMAL} and {@code OLDMODEL_POSITION_TEX_NORMAL}, whose element lists are
     * byte-for-byte the same. The composite batch the present path keys on has this layout, and so do the fireball, the
     * fishing line, the dragon fireball and the painting.
     */
    public static final int POSITION_TEX_NORMAL = 9;
    /**
     * Position, texture and a float3 normal, 32 bytes. A mod layout, not one of vanilla's: the shaders read neither
     * normal, so the only thing that separates it from {@code POSITION_TEX} is the stride it arrives with.
     */
    public static final int POSITION_TEX_NORMAL_FLOAT = 11;
    /**
     * Position, a normal and a padding byte: 16 bytes, no colour and no texture.
     * <p>
     * {@code DefaultVertexFormats.POSITION_NORMAL}. Its one user is {@code Render.renderOffsetAABB}, the white box drawn
     * for an entity whose renderer is missing. The normal is read by this layout's lit variant when the batch was
     * offered with lighting on (BH-29); it is carried for the stride either way, because the vertices arrive with it
     * in them.
     */
    public static final int POSITION_NORMAL = 10;

    /**
     * {@code POSITION_COLOR} drawn while texture-coordinate generation is on ({@link NativeTexGen}): the same 16-byte
     * vertices, sampling the bound texture at the generated coordinate. Not a layout the uploader maps - the backend
     * selects it for a {@code POSITION_COLOR} batch when the texgen state asks for it (the end portal and gateway).
     */
    public static final int POSITION_COLOR_TEXGEN = 12;

    /**
     * Position and four texture coordinates, 44 bytes: one per texture unit 0..3. Xaero's World Map draws its map tiles
     * in this layout ({@code GuiMap.POSITION_TEX_TEX_TEX}) with the same tile texture bound on units 0, 2 and 3 and a
     * fixed-function combine across them; the minimap with the World Map installed draws through it as well.
     */
    public static final int COMBINE4 = 13;

    /** One past the highest id, for every array, mask and range check that has to cover them all. */
    /** Ids are dense and allocated in order, so the arrays the census keeps are sized from the highest one. */
    public static final int COUNT = COMBINE4 + 1;

    /**
     * {@return the byte offset of the colour element's alpha byte inside one vertex of layout
     * {@code id}}, or -1 when the layout carries no colour element and so has no per-vertex
     * alpha to read.
     * <p>
     * The colour element is four unsigned bytes in R, G, B, A order wherever it appears, so the
     * alpha is the element's own offset plus three; what differs per layout is where the element
     * sits: directly after the position in {@code POSITION_COLOR} (and its texgen twin),
     * {@code BLOCK} and {@code ITEM}, and after the position and the texture coordinate in
     * {@code POSITION_TEX_COLOR}, {@code PARTICLE} and {@code POSITION_TEX_COLOR_NORMAL}. The
     * offsets are read off the element lists in this class's table, and the POSITION_COLOR one
     * (15) is the value the line-stream dump verified against the game's own stream.
     * <p>
     * The consumer is the line expansion's fade-out rule
     * ({@link org.soutalab.facet.vulkan.TopologyIndexEmitter}): a layout answered -1 here
     * cannot fade, so its strips and loops expand in full.
     */
    public static int alphaOffset(int id) {
        switch (id) {
            case POSITION_COLOR:            // 1: pos3f col4ub
            case BLOCK:                     // 3: pos3f col4ub ...
            case ITEM:                      // 4: pos3f col4ub ...
            case POSITION_COLOR_TEXGEN:     // 12: the POSITION_COLOR layout under texgen
                return 15;
            case POSITION_TEX_COLOR:        // 2: pos3f tex2f col4ub
            case PARTICLE:                  // 5: pos3f tex2f col4ub ...
            case POSITION_TEX_COLOR_NORMAL: // 8: pos3f tex2f col4ub ...
                return 23;
            default:
                return -1;
        }
    }

    /**
     * The formats the immediate path accepts by default. Id 11 joined the list with the layout itself: a mapped but
     * unaccepted format is still refused, and the 268-mod E2E pack draws 24,143 batches in it.
     */
    public static final String DEFAULT_ACCEPTED = "1,2,3,4,5,6,7,8,9,10,11,12,13";

    /**
     * {@return the id whose element list is exactly the given one at the given width, or 0 when no known layout matches}.
     * <p>
     * The one table the uploader's mapping consults. It used to be a chain of {@code sameElements} calls in the mixin, which
     * is why the two formats that differ only in width could not be told apart: the chain asked whether the element list
     * matched and never asked how wide the vertex was. The width is part of the identity of a layout, so it is part of this
     * comparison.
     *
     * @param elements the element list, each element written as {@code VertexFormatElement.toString()} does
     * @param size     the format's byte width, which is also the stride the uploader passes with it
     * @param count    the element count, so a list with the same text and a different length cannot match
     */
    /*
     * The element lists, written exactly as VertexFormatElement.toString() writes them - count, usage display name, type
     * display name, one element after another separated by a space. Read from the sources rather than transcribed:
     * DefaultVertexFormats' static block gives each format's element order, and VertexFormatElement gives the names
     * (usage: Position, Normal, Vertex Color, UV, Padding; type: Float, Unsigned Byte, Byte, Unsigned Short).
     *
     * One thing about the text is worth stating because it was got wrong once and it cost two layouts their ids. The
     * light map element is {@code TEX_2S}, built as {@code new VertexFormatElement(1, EnumType.SHORT, EnumUsage.UV, 2)};
     * its usage is UV (there is no "Lightmap" usage in this class, so the first name is "UV") and its type is
     * <b>SHORT</b>, whose display name is "Short" - not USHORT, whose display name is "Unsigned Short". So it reads
     * "2,UV,Short". The two constants below said "2,UV,Unsigned Short" from the day the table was written, which meant
     * BLOCK and PARTICLE could never match: both arrivals were answered id 0 and refused, measured as
     * {@code id0=138/0} with the shape dumped as {@code 2,UV,Short} while no id3 or id5 appeared at all. The element
     * index that distinguishes TEX_2S from TEX_2F is not part of toString(), so BLOCK and PARTICLE are told apart by
     * the order of their elements rather than by that one.
     */
    public static final String LAYOUT_POSITION = "3,Position,Float";
    public static final String LAYOUT_POSITION_COLOR =
            "3,Position,Float 4,Vertex Color,Unsigned Byte";
    public static final String LAYOUT_POSITION_TEX = "3,Position,Float 2,UV,Float";
    public static final String LAYOUT_POSITION_NORMAL =
            "3,Position,Float 3,Normal,Byte 1,Padding,Byte";
    public static final String LAYOUT_POSITION_TEX_COLOR =
            "3,Position,Float 2,UV,Float 4,Vertex Color,Unsigned Byte";
    public static final String LAYOUT_POSITION_TEX_NORMAL =
            "3,Position,Float 2,UV,Float 3,Normal,Byte 1,Padding,Byte";
    /**
     * The 32-byte mod layout measured in the 268-mod E2E pack: {@code pos3f + uv2f + normal3f}, a <b>float</b> normal
     * rather than vanilla's packed {@code nrm3b + pad1b}, so it is not {@code POSITION_TEX_NORMAL} at another width and
     * the table answered it with id 0 and refused the geometry ({@code FACET_UNMAPPED_LAYOUT arrivals=... width=32
     * elements=[3,Position,Float 2,UV,Float 3,Normal,Float]}).
     */
    public static final String LAYOUT_POSITION_TEX_NORMAL_FLOAT =
            "3,Position,Float 2,UV,Float 3,Normal,Float";
    public static final String LAYOUT_POSITION_TEX_COLOR_NORMAL =
            "3,Position,Float 2,UV,Float 4,Vertex Color,Unsigned Byte 3,Normal,Byte 1,Padding,Byte";
    public static final String LAYOUT_BLOCK =
            "3,Position,Float 4,Vertex Color,Unsigned Byte 2,UV,Float 2,UV,Short";
    public static final String LAYOUT_ITEM =
            "3,Position,Float 4,Vertex Color,Unsigned Byte 2,UV,Float 3,Normal,Byte 1,Padding,Byte";
    public static final String LAYOUT_COMBINE4 =
            "3,Position,Float 2,UV,Float 2,UV,Float 2,UV,Float 2,UV,Float";
    public static final String LAYOUT_PARTICLE =
            "3,Position,Float 2,UV,Float 4,Vertex Color,Unsigned Byte 2,UV,Short";
    /**
     * A mod's particle layout with a trailing normal and padding: 32 bytes, of which the first 28 are exactly
     * {@link #LAYOUT_PARTICLE}. Measured in the Supersymmetry pack (three arrivals named by the unmapped-shape dump) and in
     * the ATM3 census. Nothing reads the normal, and no shader in this renderer evaluates fixed-function lighting, so the
     * trailing bytes are not part of the picture - but they are part of the stride, and a batch submitted at 32 bytes with
     * the 28-byte pipeline is a wrong picture. The uploader therefore submits a compacted copy; see
     * {@link #compactedStride(String, int)}.
     */
    public static final String LAYOUT_PARTICLE_NORMAL_PAD =
            "3,Position,Float 2,UV,Float 4,Vertex Color,Unsigned Byte 2,UV,Short 3,Normal,Byte 1,Padding,Byte";

    /**
     * Fancy Block Particles' digging-particle layout ({@code FBPRenderUtil.renderCubeShaded_S}): {@link #LAYOUT_PARTICLE}
     * followed by a three-byte normal with <b>no</b> padding, 31 bytes. Measured in SkyFactory 4 as
     * {@code FACET_REFUSALS_BY_FORMAT {0 format 0 (unmapped)...=7260}} with {@code stride 31}: every digging particle
     * was refused. Its first 28 bytes are PARTICLE and nothing reads the normal, so it is repacked like the padded form.
     */
    public static final String LAYOUT_PARTICLE_NORMAL =
            "3,Position,Float 2,UV,Float 4,Vertex Color,Unsigned Byte 2,UV,Short 3,Normal,Byte";
    /**
     * A mod's particle layout with the light map <b>before</b> the colour: the same four elements as
     * {@link #LAYOUT_PARTICLE} at the same 28 bytes in another order. Measured in All the Mods 3
     * ({@code FACET_UNMAPPED_LAYOUT width=28 elements=[3,Position,Float 2,UV,Float 2,UV,Short 4,Vertex Color,Unsigned
     * Byte]}). Repacked by swapping the two four-byte elements back into PARTICLE's order.
     */
    public static final String LAYOUT_PARTICLE_LMAP_COLOR =
            "3,Position,Float 2,UV,Float 2,UV,Short 4,Vertex Color,Unsigned Byte";

    /** PARTICLE as it arrives: the identity, never repacked. */
    private static final int[] SEGMENTS_PARTICLE_PREFIX = {0, 28};
    private static final int[] SEGMENTS_PARTICLE_LMAP_COLOR = {0, 20, 24, 4, 20, 4};

    /**
     * {@return how to rebuild a PARTICLE vertex from one that arrives in another particle layout}, as
     * {@code (sourceOffset, length)} pairs whose lengths add up to 28, or {@code null} when the layout arrives as
     * PARTICLE already (or is not a particle layout at all).
     * <p>
     * The table's contract (see {@link #compactedStride}) is that the batch handed to the backend has the pipeline's
     * stride and element order; these layouts keep it by being copied into that shape by the uploader.
     */
    public static int[] particleRepack(String elements, int size) {
        if (elements == null) {
            return null;
        }
        if (size == 28) {
            return elements.equals(LAYOUT_PARTICLE_LMAP_COLOR) ? SEGMENTS_PARTICLE_LMAP_COLOR : null;
        }
        if (size == 32) {
            return elements.equals(LAYOUT_PARTICLE_NORMAL_PAD) ? SEGMENTS_PARTICLE_PREFIX : null;
        }
        if (size == 31) {
            return elements.equals(LAYOUT_PARTICLE_NORMAL) ? SEGMENTS_PARTICLE_PREFIX : null;
        }
        return null;
    }

    public static int layout(String elements, int size, int count) {
        if (elements == null) {
            return 0;
        }
        switch ((size << 8) | count) {
            case (16 << 8) | 2 -> {
                if (elements.equals(LAYOUT_POSITION_COLOR)) return POSITION_COLOR;
            }
            case (24 << 8) | 3 -> {
                if (elements.equals(LAYOUT_POSITION_TEX_COLOR)) return POSITION_TEX_COLOR;
            }
            case (28 << 8) | 4 -> {
                if (elements.equals(LAYOUT_BLOCK)) return BLOCK;
                if (elements.equals(LAYOUT_PARTICLE) || elements.equals(LAYOUT_PARTICLE_LMAP_COLOR)) return PARTICLE;
            }
            case (28 << 8) | 5 -> {
                if (elements.equals(LAYOUT_ITEM)) return ITEM;
                if (elements.equals(LAYOUT_POSITION_TEX_COLOR_NORMAL)) return POSITION_TEX_COLOR_NORMAL;
            }
            case (20 << 8) | 2 -> {
                if (elements.equals(LAYOUT_POSITION_TEX)) return POSITION_TEX;
            }
            case (12 << 8) | 1 -> {
                if (elements.equals(LAYOUT_POSITION)) return POSITION;
            }
            case (24 << 8) | 4 -> {
                if (elements.equals(LAYOUT_POSITION_TEX_NORMAL)) return POSITION_TEX_NORMAL;
            }
            case (16 << 8) | 3 -> {
                if (elements.equals(LAYOUT_POSITION_NORMAL)) return POSITION_NORMAL;
            }
            case (32 << 8) | 3 -> {
                if (elements.equals(LAYOUT_POSITION_TEX_NORMAL_FLOAT)) return POSITION_TEX_NORMAL_FLOAT;
            }
            case (44 << 8) | 5 -> {
                if (elements.equals(LAYOUT_COMBINE4)) return COMBINE4;
            }
            case (32 << 8) | 6 -> {
                if (elements.equals(LAYOUT_PARTICLE_NORMAL_PAD)) return PARTICLE;
            }
            case (31 << 8) | 5 -> {
                if (elements.equals(LAYOUT_PARTICLE_NORMAL)) return PARTICLE;
            }
            default -> {
            }
        }
        return 0;
    }

    /**
     * {@return the stride the immediate path must read for this layout}, which is the uploader's own width except for the
     * one layout whose trailing bytes no shader reads.
     * <p>
     * The table's contract is that a mapped id's pipeline stride equals the stride the batch arrives with: the 24-byte
     * normal format was once answered with the 28-byte id and the backend refused every arrival for carrying the wrong
     * stride. Compacted layouts keep that contract by cutting the source down to the pipeline's width instead of teaching
     * the backend a second stride for one id.
     */
    public static int compactedStride(String elements, int size) {
        if (particleRepack(elements, size) != null) {
            return 28;
        }
        return size;
    }

    /**
     * {@return the name of the layout an id stands for}, so a refusal or a log line can say {@code POSITION_NORMAL} instead
     * of {@code id 10}.
     * <p>
     * The library has no {@code DefaultVertexFormats} to ask - this module does not depend on Minecraft - so the names are
     * this table's own. They are the names vanilla, the brief and the audit use.
     */
    public static String nameOf(int id) {
        switch (id) {
            case POSITION_COLOR: return "POSITION_COLOR";
            case POSITION_TEX_COLOR: return "POSITION_TEX_COLOR";
            case BLOCK: return "BLOCK";
            case ITEM: return "ITEM";
            case PARTICLE: return "PARTICLE_POSITION_TEX_COLOR_LMAP";
            case POSITION_TEX: return "POSITION_TEX";
            case POSITION: return "POSITION";
            case POSITION_TEX_COLOR_NORMAL: return "POSITION_TEX_COLOR_NORMAL";
            case POSITION_TEX_NORMAL: return "POSITION_TEX_NORMAL/OLDMODEL_POSITION_TEX_NORMAL";
            case POSITION_NORMAL: return "POSITION_NORMAL";
            case POSITION_TEX_NORMAL_FLOAT: return "POSITION_TEX_NORMAL_FLOAT";
            case COMBINE4: return "POSITION_TEX4 (multi-unit combine)";
            default: return id == 0 ? "unmapped" : "unknown id " + id;
        }
    }

    /**
     * {@return what to print for a format with no id}, which is the format's own shape rather than a number.
     * <p>
     * The refusal path used to report "id 0", and a reader then had to re-derive which of the twelve standard formats (or
     * which mod format) that was from an element dump printed somewhere else. The element list and the width are the only
     * things that identify a layout, so they are what the name is made of.
     */
    public static String describeUnknown(String elements, int size, int count) {
        return "no native layout for a " + size + "-byte vertex with " + count + " element(s) [" + elements + "]";
    }

    private VulkanImmediateFormats() {
    }
}
