package org.soutalab.facet.vulkan;

/**
 * One {@code glPushAttrib} snapshot: every state group the renderer can put back, plus the mask that says which of
 * them the caller asked to save.
 *
 * <p>Why this is a class and not the {@code long[]} it replaces. GL's attribute stack is <em>mask-selective</em>:
 * {@code glPushAttrib(GL_ENABLE_BIT)} saves the capability bits and nothing else, so a {@code glColorMask} written
 * inside that push survives the {@code glPopAttrib} - that is correct GL, and a mod that relies on the pop to undo it
 * is broken on every driver. The old stack ignored the mask and put back everything it tracked, which is a superset of
 * what GL does: for vanilla's own {@code GlStateManager.pushAttrib()} (mask {@code 8256} =
 * {@code GL_ENABLE_BIT|GL_LIGHTING_BIT}) it restored the current colour, line width and point size that the mask never
 * covered. Worse, the groups it did <em>not</em> track at all - the blend factors, the colour write mask, the alpha
 * test's comparison, the depth write mask and comparison, the cull mode, the scissor box, the polygon offset, the bound
 * texture and {@code glListBase} - stayed at whatever the pushed block left them, which is the shape of a leak: a mod
 * that disables depth writes or narrows the colour mask inside a push, and expects the pop to undo it, leaks that state
 * into the next vanilla pass.
 *
 * <p>The entries are <em>values</em>, not references: a snapshot taken now is what the pop restores, so a nested push /
 * pop pair cannot see a later write through a shared array. That property is what the unit tests pin.
 *
 * <p>{@link #restores(int)} is the mask rule and the only place that decides it. {@code GL_ALL_ATTRIB_BITS} is
 * {@code 0xFFFFFFFF}, which as a Java {@code int} is {@code -1}; {@code (mask & group) != 0} answers it correctly
 * without a special case, which is why the constants below are plain ints.
 */
public final class LegacyAttribSnapshot {

    // ---- GL attrib group bits (GL/gl.h). A mask is the OR of the groups a push saves.
    public static final int CURRENT_BIT = 0x00000001;
    public static final int POINT_BIT = 0x00000002;
    public static final int LINE_BIT = 0x00000004;
    public static final int POLYGON_BIT = 0x00000008;
    public static final int POLYGON_STIPPLE_BIT = 0x00000010;
    public static final int PIXEL_MODE_BIT = 0x00000020;
    public static final int LIGHTING_BIT = 0x00000040;
    public static final int FOG_BIT = 0x00000080;
    public static final int DEPTH_BUFFER_BIT = 0x00000100;
    public static final int ACCUM_BUFFER_BIT = 0x00000200;
    public static final int STENCIL_BUFFER_BIT = 0x00000400;
    public static final int VIEWPORT_BIT = 0x00000800;
    public static final int TRANSFORM_BIT = 0x00001000;
    public static final int ENABLE_BIT = 0x00002000;
    public static final int COLOR_BUFFER_BIT = 0x00004000;
    public static final int HINT_BIT = 0x00008000;
    public static final int EVAL_BIT = 0x00010000;
    public static final int LIST_BIT = 0x00020000;
    public static final int TEXTURE_BIT = 0x00040000;
    public static final int SCISSOR_BIT = 0x00080000;
    public static final int MULTISAMPLE_BIT = 0x20000000;
    public static final int ALL_ATTRIB_BITS = 0xFFFFFFFF;

    /** The groups this stack puts back. Kept beside {@link #UNMODELLED_GROUPS} so the census names a real gap. */
    public static final int MODELLED_GROUPS = CURRENT_BIT | POINT_BIT | LINE_BIT | POLYGON_BIT | DEPTH_BUFFER_BIT
            | ENABLE_BIT | COLOR_BUFFER_BIT | LIST_BIT | TEXTURE_BIT | SCISSOR_BIT | VIEWPORT_BIT | LIGHTING_BIT
            | FOG_BIT;
    /**
     * The groups a push may select that this renderer restores only in part.
     *
     * <p>A group here is also in {@link #MODELLED_GROUPS} - the pop really does put part of it back - and the census
     * reports the count separately so "restored" never overclaims what the group covers.
     *
     * <p>{@code GL_LIGHTING_BIT} is the entry, and the part that is missing is named rather than implied. GL's group
     * covers the per-light ambient, specular, spot direction/cutoff/exponent and the constant/linear/quadratic
     * attenuation, the {@code GL_LIGHT_MODEL_LOCAL_VIEWER} and {@code GL_LIGHT_MODEL_TWO_SIDE} flags, the material
     * parameters ({@code GL_AMBIENT}, {@code GL_DIFFUSE}, {@code GL_SPECULAR}, {@code GL_EMISSION},
     * {@code GL_SHININESS}) and {@code GL_COLOR_MATERIAL}. None of those exist in this renderer's lighting payload,
     * which is the two directions and two diffuse colours vanilla's {@code enableStandardItemLighting} writes plus the
     * light-model ambient, so none of them can be put back - and a pop that claimed to restore the group while leaving
     * them at the block's values is the same class of leak the mask rule was added to stop. What <em>is</em> restored
     * is the pair of directions, the pair of diffuse colours, the scene ambient and the shade model.
     *
     * <p>{@code GL_FOG_BIT} is the second entry, and the part that is missing is {@code GL_FOG_INDEX}: the colour-index
     * fog index has no counterpart in this renderer's RGBA fog owner ({@code ImmediateFogState} carries the enable,
     * the mode, the density, the start and end and the colour, and those are all put back). The measured provider is
     * an enable leak, not a parameter one: the ATM3 scan (ITEM382-SCAN §3.1) named AdvancedRocketry's
     * {@code RocketEventHandler.onPostWorldRender}, which pushes mask {@code 0xBC1} - the fog group without
     * {@code GL_ENABLE_BIT} - and writes {@code disableFog}/{@code enableFog} inside the block, so a pop that only
     * restored capabilities left fog in the block's state whenever the push had found it disabled. GL keeps the fog
     * enable in the fog group as well as in the enable group, which is why this group has to restore it too.
     */
    public static final int PARTIAL_GROUPS = LIGHTING_BIT | FOG_BIT;
    /**
     * The groups a push may select that this renderer cannot restore.
     *
     * <p>{@code GL_TRANSFORM_BIT} is the one that matters and it is not an oversight: the matrix stacks here are the
     * backend's mirror, and {@code glPushMatrix}/{@code glPopMatrix} are the calls mods use for them (both are routed).
     * A caller that saves the matrix stack with {@code glPushAttrib} alone gets the matrices back unchanged - counted,
     * so the day a pack depends on it the run says so instead of the picture going quietly wrong.
     *
     * <p>{@code GL_VIEWPORT_BIT} is <em>not</em> in this list any more, and the reason is measured rather than assumed.
     * A scan of the 193 mod jars in the Supersymmetry instance found its push sites and their masks: three
     * Supersymmetry space renderers ({@code SunGlowRenderer}, {@code PlanetSurfaceRenderer}, {@code RingFeatureRenderer})
     * push {@code 0xFFFFF} and call {@code glViewport} inside the block, relying on the pop to put the rectangle back
     * (they run in the space dimensions, not in the calibrated overworld scene); BetterQuesting's {@code RenderUtils}
     * pushes {@code 0x40B71}, which also selects the group.
     *
     * <p>{@code GL_LIGHTING_BIT} moved to {@link #PARTIAL_GROUPS} for a measured reason too: the calibrated world leg's
     * attribute census reported every one of its 1038 pushes as mask {@code 0x40} with {@code restoredGroups=0} - one
     * pack mod (GregTech, in {@code RenderUtil.useLightMap} and the central monitor) pushes the lighting group around
     * every item and block it draws, calls {@code RenderHelper.enableStandardItemLighting} inside the block and lets
     * the pop undo it. The scan's "no mod calls {@code glLightfv}" was true and beside the point: the vanilla helper
     * they call does, through {@code GlStateManager}.
     *
     * <p>{@code GL_FOG_BIT} is <em>not</em> in this list any more either. The sentence that used to stand here - that
     * the group had no in-pack provider - was a Supersymmetry finding (only BiomesOPlenty references {@code glFog}
     * there, and no {@code 0xFFFFF} pusher changes fog state). The ATM3 scan found the provider in another pack:
     * AdvancedRocketry pushes {@code 0xBC1} around fog enable writes (ITEM382-SCAN §3.1), so the group is restored
     * now and counted partial for {@code GL_FOG_INDEX} only (see {@link #PARTIAL_GROUPS}).
     */
    public static final int UNMODELLED_GROUPS = POLYGON_STIPPLE_BIT | PIXEL_MODE_BIT
            | ACCUM_BUFFER_BIT | STENCIL_BUFFER_BIT | TRANSFORM_BIT | HINT_BIT | EVAL_BIT
            | MULTISAMPLE_BIT;

    /** The mask the caller passed to {@code glPushAttrib}. */
    public int mask;
    /** Capability bits, indexed by GL enum, as {@code glIsEnabled} would answer them at the push. */
    public final boolean[] capabilities;
    public float red = 1.0f;
    public float green = 1.0f;
    public float blue = 1.0f;
    public float alpha = 1.0f;
    public float lineWidth = 1.0f;
    public float pointSize = 1.0f;
    /** {@code GL_DEPTH_WRITEMASK}. */
    public boolean depthWrites = true;
    /** {@code GL_DEPTH_FUNC}, GL_LESS by default. */
    public int depthFunc = 0x0201;
    /** {@code GL_ALPHA_TEST_FUNC}, GL_ALWAYS by default, and its reference. */
    public int alphaFunc = 0x0207;
    public float alphaReference;
    public int blendSourceRgb = 0x0302;   // GL_SRC_ALPHA
    public int blendDestinationRgb = 0x0303; // GL_ONE_MINUS_SRC_ALPHA
    public int blendSourceAlpha = 0x0302;
    public int blendDestinationAlpha = 0x0303;
    public int blendEquationRgb = 0x8006; // GL_FUNC_ADD
    public int blendEquationAlpha = 0x8006;
    /** {@code GL_COLOR_WRITEMASK}, one bit per channel, GL's default being all four. */
    public int colorMask = 0xF;
    public int cullFace = 0x0405;   // GL_BACK
    public int frontFace = 0x0901;  // GL_CCW
    public int scissorX;
    public int scissorY;
    public int scissorWidth;
    public int scissorHeight;
    public float polygonOffsetFactor;
    public float polygonOffsetUnits;
    /**
     * {@code GL_VIEWPORT}'s rectangle, in GL's bottom-left pixels.
     * <p>
     * This is the group a push is most likely to protect without knowing it: a renderer that sets a sub-rectangle for
     * one pass (a render target, a GUI preview, a full-screen shader quad at the window size) pushes the attribute block
     * first and lets the pop undo the rectangle. The renderer reads the rectangle per offer from
     * {@code facet$viewportPacked}, so a pop that only wrote the stub's fields would leave the packed value - the one
     * the group key and the capture use - describing the popped block's rectangle.
     */
    public int viewportX;
    public int viewportY;
    public int viewportWidth;
    public int viewportHeight;
    /** {@code GL_LIST_BASE}. */
    public int listBase;
    /** {@code GL_ACTIVE_TEXTURE}'s unit index and the texture bound to {@code GL_TEXTURE_2D} on it. */
    public int activeTextureUnit;
    public int texture2d;
    /** What the game's own state calls had set, saved apart from the ledgers above, which can lag behind it. */
    public boolean gameCaptured;
    public int gameBlendSourceRgb;
    public int gameBlendDestinationRgb;
    public int gameBlendSourceAlpha;
    public int gameBlendDestinationAlpha;
    public int gameBlendEquationRgb;
    public int gameBlendEquationAlpha;
    public int gameTextureUnit;
    public int gameTexture2d;
    /**
     * The restorable part of {@code GL_LIGHTING_BIT}: the two lights' eye-space directions and diffuse colours, the
     * light-model ambient and the shade model.
     *
     * <p>Eye-space, not the caller's world-space position: {@code setLightPosition} folds the modelview in force at the
     * call into the stored value, so the snapshot is what the driver would hand back and the pop writes it back
     * without transforming it again. The arrays are copies for the same reason every other field here is a value.
     */
    public final float[] lightDirections = new float[6];
    public final float[] lightDiffuse = new float[6];
    public final float[] lightAmbient = new float[3];
    /** {@code GL_SHADE_MODEL}, GL_SMOOTH by default. */
    public int shadeModel = 0x1D01;
    /**
     * Whether the four lighting fields above really hold the mirror's values.
     *
     * <p>They can only be read when a backend is installed - that mirror is the one authority for the lighting payload,
     * and this stub keeps no second copy. A push taken before the backend exists therefore carries GL's initial values,
     * and its pop must not write them over a mirror that has since started tracking: the flag is what keeps the restore
     * from turning "nothing was captured" into "the defaults were in force".
     */
    public boolean lightingCaptured;
    /**
     * The restorable part of {@code GL_FOG_BIT}: the fog enable and the four parameters, as the fog owner
     * ({@code ImmediateFogState}) held them at the push.
     *
     * <p>The enable is here and not only in {@link #capabilities} because GL keeps it in both groups: a push whose
     * mask names the fog group but not {@code GL_ENABLE_BIT} - AdvancedRocketry's {@code 0xBC1} is the measured case -
     * still expects the pop to put the enable back. {@code GL_FOG_INDEX} is the one term of the group with no field
     * here; see {@link #PARTIAL_GROUPS}.
     */
    public boolean fogEnabled;
    /** {@code GL_FOG_MODE}, GL_EXP (2048) by default. */
    public int fogMode = 2048;
    /** {@code GL_FOG_DENSITY}. */
    public float fogDensity = 1.0f;
    /** {@code GL_FOG_START} and {@code GL_FOG_END}. */
    public float fogStart;
    public float fogEnd = 1.0f;
    /** {@code GL_FOG_COLOR}, red/green/blue/alpha. */
    public final float[] fogColor = new float[4];

    public LegacyAttribSnapshot(int capabilityCount) {
        this.capabilities = new boolean[Math.max(0, capabilityCount)];
    }

    /** {@return whether this push saves {@code group}}, which is the whole pop rule. */
    public boolean restores(int group) {
        return (this.mask & group) != 0;
    }

    /** {@return whether {@code mask} selects {@code group}} - the static form, for tests and the census. */
    public static boolean selects(int mask, int group) {
        return (mask & group) != 0;
    }

    /** {@return the selected groups this renderer cannot put back}, for the census. */
    public static int unmodelled(int mask) {
        return mask & UNMODELLED_GROUPS;
    }

    /** {@return the selected groups this renderer puts back only in part}, for the census. */
    public static int partial(int mask) {
        return mask & PARTIAL_GROUPS;
    }

    /** {@return the selected groups this renderer can put back}. */
    public static int modelled(int mask) {
        return mask & MODELLED_GROUPS;
    }
}
