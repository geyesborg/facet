package com.rustvulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;
import com.rustvulkan.gl.GlStream;
import com.rustvulkan.mixin.RenderManagerAccessor;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.item.ItemStack;

/** Replaces a render owner's GL body draws with native model poses. A scope is
 * opened per {@link net.minecraft.client.renderer.entity.RenderManager#renderEntity}
 * and the TESR dispatcher; the scope matrix mirrors the renderer's GL ops so a
 * draw's model-space root and texture matrix are read live.
 *
 * <p>A {@code ModelBase} renders once per owner. {@link #partDrawn} emits the
 * whole posed tree on the model's first observed part — {@code setRotationAngles}
 * / {@code setModelAttributes} already posed every {@code ModelRenderer} field,
 * so the tree is read directly rather than accumulated part-by-part. A part's
 * GL draw is cancelled (replace mode) only after its model's pose was written,
 * so a failed or unwritten pose always keeps the GL body. Flat item/block models
 * ({@link #itemModel}, {@link #glintModel}, {@link #blockModel}) have no
 * {@code ModelRenderer} tree — they pose one node per tint group. */
public final class JavaModelCapture {
    private enum Mode { OFF, COMPARE, REPLACE }

    private static final Path CONTROL = Path.of("rustvulkan-java-models.txt");
    private static final Deque<Scope> SCOPES = new ArrayDeque<>();
    private static final Set<Entity> REPLACED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static Thread thread;
    private static Mode mode = Mode.REPLACE;
    private static long nextCheck;
    private static long nextReport;
    private static long poses;
    private static long replaced;

    /** One render owner — an {@link Entity} from RenderManager.renderEntity or
     * a {@link net.minecraft.tileentity.TileEntity} from the TESR dispatcher.
     * The matrix accumulates every GlStateManager op the renderer performs,
     * anchored to the render origin. */
    private static final class Scope {
        Object owner;
        Mode mode;
        double x, y, z;
        /** The modelview at scope entry — {@link #base()} derives from it, so it
         * is snapshotted eagerly (the live matrix mutates with renderer ops). */
        final float[] entry = new float[16];
        /** {@code T(-pos) · inverse(entry)}: composed with the current {@link
         * GlMirror} modelview it gives a draw's root relative to the scope
         * origin. Computed on first use — most scopes open a pose; ones that
         * never do (nested, unsupported, invisible) skip the inverse. Kept in
         * double precision because the inverse and forward modelview contain
         * matching camera translation terms that cancel catastrophically in
         * float arithmetic. */
        double[] base;
        boolean baseValid;
        /** {@link #base} was attempted and the entry wasn't invertible. */
        boolean baseFailed;
        /** Modelview mutation version {@link #rootScratch} last computed {@link #root}
         * from — part bodies are cancelled, so the matrix stays constant across a
         * model's parts and later parts reuse the root without copying it. */
        long rootMvVersion = -1;
        float[] root;
        double[] rootWork;
        boolean outermost;
        /** The outermost scope of the stack (this scope when it is outermost):
         * the frame poses are positioned in. */
        Scope anchor;
        /** Poses opened this scope, written at {@link #end} in draw order. */
        final List<Pose> pending = new ArrayList<>();
        /** Compare mode suppresses the native list-capture while the model's GL
         * body also runs (both drawn for a side-by-side check); restored at end. */
        boolean suppressed;
        boolean prevSuppression;
        boolean failed;
        /** The owner's REPLACED entry was already handled in this scope. */
        boolean replacedChecked;
        /** EntityRepeat collect scope: the feed window [feedFrom, end) is this
         * render's full emission, stored so an identical call can replay it. */
        boolean collectRepeat;
        long feedFrom;
        long feedEpoch;
        int ownerIn;
        /** This scope rendered with full pose bodies for the collect. */
        boolean forceFull;
        boolean prevForceFull;

        Scope reset(Object newOwner, double newX, double newY, double newZ, Mode newMode, boolean newOutermost) {
            owner = newOwner;
            mode = newMode;
            x = newX;
            y = newY;
            z = newZ;
            outermost = newOutermost;
            // A nested scope (a tile-entity renderer run for an item an entity
            // holds) gets coordinates relative to its caller, not the world:
            // its poses are placed through the outermost scope instead.
            anchor = newOutermost || SCOPES.isEmpty() ? this : SCOPES.peekLast();
            System.arraycopy(GlState.modelview(), 0, entry, 0, 16);
            baseValid = false;
            baseFailed = false;
            rootMvVersion = -1;
            pending.clear();
            suppressed = false;
            prevSuppression = false;
            failed = false;
            replacedChecked = false;
            collectRepeat = false;
            feedFrom = 0;
            feedEpoch = 0;
            ownerIn = 0;
            forceFull = false;
            prevForceFull = false;
            return this;
        }

        void clearOwner() {
            owner = null;
            mode = null;
        }

        double[] base() {
            if (anchor != this && anchor != null) {
                return anchor.base();
            }
            if (!baseValid && !baseFailed) {
                if (base == null) {
                    base = new double[16];
                }
                if (!invertAffineDouble(entry, base)) {
                    baseFailed = true;
                    return null;
                }
                // T(-pos)·inv only subtracts pos from the inverse's translation
                // column — left-multiplying by a pure translation never touches
                // the rotation block.
                base[12] -= x;
                base[13] -= y;
                base[14] -= z;
                baseValid = true;
            }
            return baseValid ? base : null;
        }
    }

    private static final float[] SCALED_ROOT = new float[16];
    private static final ArrayDeque<Scope> SCOPE_POOL = new ArrayDeque<>();

    private static Scope scope(Object owner, double x, double y, double z, Mode mode, boolean outermost) {
        Scope scope = SCOPE_POOL.pollFirst();
        if (scope == null) {
            scope = new Scope();
        }
        return scope.reset(owner, x, y, z, mode, outermost);
    }

    private static void releaseScope(Scope scope) {
        scope.clearOwner();
        if (SCOPE_POOL.size() < 32) {
            SCOPE_POOL.offerFirst(scope);
        }
    }

    /** The parts drawn under one (model, root matrix, texture) in a scope.
     * Root, material and position are fixed and validated when it opens.
     * {@code body} is the wire-layout record body: material written at open,
     * each node slot by {@link #mark} as parts draw (hidden by default). */
    private static final class Pose {
        ModelBase model;
        EntityModels.Binding binding;
        final float[] root = new float[16];
        long rootMvVersion;
        EntityModels.Material material;
        double x, y, z;
        int[] body;
        /** Model scale relative to 1/16, already folded into {@link #root}. */
        float scale = 1.0F;
        /** Nodes drawn so far, sized to the model (no BitSet growth per pose). */
        final boolean[] drawn;

        Pose(int nodes) {
            body = EntityModels.newBody(nodes);
            drawn = new boolean[nodes];
        }

        Pose reset(ModelBase model, EntityModels.Binding binding, float[] root, long rootMvVersion,
                EntityModels.Material material, double x, double y, double z) {
            if (body == null) {
                body = EntityModels.newBody(drawn.length);
            }
            this.model = model;
            this.binding = binding;
            this.rootMvVersion = rootMvVersion;
            this.material = material;
            this.x = x;
            this.y = y;
            this.z = z;
            System.arraycopy(root, 0, this.root, 0, 16);
            material.writeInts(body);
            Arrays.fill(drawn, false);
            return this;
        }

        void clear() {
            model = null;
            binding = null;
            material = null;
        }
    }

    @SuppressWarnings("unchecked")
    private static final ArrayDeque<Pose>[] POSE_POOLS = new ArrayDeque[129];

    private static Pose pose(ModelBase model, EntityModels.Binding binding, float[] root, long rootMvVersion,
            EntityModels.Material material, double x, double y, double z) {
        int nodes = binding.index().size();
        Pose pose = null;
        ArrayDeque<Pose> pool = nodes < POSE_POOLS.length ? POSE_POOLS[nodes] : null;
        if (pool == null && nodes < POSE_POOLS.length) {
            pool = new ArrayDeque<>();
            POSE_POOLS[nodes] = pool;
        }
        if (pool != null) {
            pose = pool.pollFirst();
        }
        if (pose == null) {
            pose = new Pose(nodes);
        }
        return pose.reset(model, binding, root, rootMvVersion, material, x, y, z);
    }

    private static void releasePose(Pose pose) {
        EntityModels.releaseBody(pose.body);
        int nodes = pose.drawn.length;
        pose.body = null;
        pose.clear();
        if (nodes < POSE_POOLS.length) {
            ArrayDeque<Pose> pool = POSE_POOLS[nodes];
            if (pool != null && pool.size() < 32) {
                pool.offerFirst(pose);
            }
        }
    }

    private JavaModelCapture() {
    }

    private static Mode mode() {
        long now = System.nanoTime();
        if (now >= nextCheck) {
            nextCheck = now + 1_000_000_000L;
            Mode next = Mode.REPLACE;
            try {
                String value = Files.exists(CONTROL) ? Files.readString(CONTROL).trim()
                        : System.getProperty("rustvulkan.javaModels", "replace");
                next = Mode.valueOf(value.toUpperCase(Locale.ROOT));
            } catch (IOException | IllegalArgumentException ignored) {
            }
            if (next != mode) {
                RustVulkanMod.LOGGER.info("Java model pose mode: {}", next);
                mode = next;
            }
        }
        return mode;
    }

    /** Root parts of a standard model: every {@code ModelRenderer} registers itself in
     * {@code boxList}, and children additionally appear in their parent's {@code
     * childModels} — the parts no parent claims are the roots. */
    static ModelRenderer[] roots(ModelBase model) {
        Set<ModelRenderer> children = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ModelRenderer part : model.boxList) {
            if (part.childModels != null) {
                children.addAll(part.childModels);
            }
        }
        List<ModelRenderer> roots = new ArrayList<>();
        for (ModelRenderer part : model.boxList) {
            if (!children.contains(part)) {
                roots.add(part);
            }
        }
        return roots.toArray(new ModelRenderer[0]);
    }

    /** The gates a {@code matrixPose} can't express. Riding, name tags,
     * leashes, layers, shadows, hurt/death and fire either ride in the
     * captured matrix/material or keep their own captured path, so those
     * entities still ship. */
    private static boolean supported(Scope scope, ModelBase model, Entity entity) {
        // Asked per model call; the answer only changes between frames (entity data
        // reads take EntityDataManager's lock each time).
        int frame = EntityCapture.frameIndex();
        RenderManager manager = Minecraft.getMinecraft().getRenderManager();
        // The outline pass re-renders the same entities with renderOutlines set.
        int flags = (scope.outermost ? 1 : 0) | (manager.isDebugBoundingBox() ? 2 : 0)
                | (((RenderManagerAccessor) manager).rvRenderOutlines() ? 4 : 0) | (model != null && model.isChild ? 8 : 0);
        if (entity != null && entity == supportedEntity && model == supportedModel && frame == supportedFrame
                && flags == supportedFlags) {
            return supportedAnswer;
        }
        boolean answer = supportedUncached(scope, model, entity);
        supportedEntity = entity;
        supportedModel = model;
        supportedFrame = frame;
        supportedFlags = flags;
        supportedAnswer = answer;
        return answer;
    }

    private static Entity supportedEntity;
    private static ModelBase supportedModel;
    private static int supportedFrame = -1;
    private static int supportedFlags;
    private static boolean supportedAnswer;

    private static boolean supportedUncached(Scope scope, ModelBase model, Entity entity) {
        RenderManager manager = Minecraft.getMinecraft().getRenderManager();
        // isChild re-poses groups with GL transforms *inside* model.render —
        // different parts draw under different contexts a single root can't
        // express. The gate only applies to entities: ModelBase.isChild
        // defaults true, entity renderers re-set it per render, and TESR
        // models (chest, sign, bed) never touch it — no child-posing logic
        // exists outside entity rendering.
        // Invisible/glowing need the translucent material and outline
        // composite paths. Swelling creepers flash white through a texture-env
        // combine the material record doesn't carry.
        if (JavaGpuProbe.active()) {
            // The Java renderer takes every one of those through the pose path:
            // a pose is keyed on its root matrix, so parts drawn under different
            // GL transforms (child models scale head and body separately) open
            // separate poses of the same model, each showing only its own parts;
            // the material is the captured GL state, which already carries the
            // translucent blend of an invisible-to-others entity and the
            // texture-env overlay a swelling creeper flashes through; nested
            // scopes anchor to the outermost one. The glow outline replay poses
            // too: JavaEntities routes those poses into the silhouette mask.
            return model != null;
        }
        if (!scope.outermost || model == null || (entity != null && model.isChild)
                || manager.isDebugBoundingBox() || ((RenderManagerAccessor) manager).rvRenderOutlines()
                || (entity != null && (entity.isInvisible() || entity.isGlowing() || entity.ticksExisted <= 0))) {
            return false;
        }
        if (entity instanceof EntityLivingBase living) {
            return !living.isChild()
                    && !(living instanceof EntityCreeper creeper && creeper.getCreeperState() == 1);
        }
        return true;
    }

    /** {@code RenderManager.renderEntity} and the TESR dispatcher — every
     * render owner opens a scope regardless of renderer type. */
    public static void enter(Object owner, double x, double y, double z) {
        if (!EntityCapture.recording() || !Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            return;
        }
        Mode selected = SCOPES.isEmpty() ? mode() : SCOPES.peek().mode;
        if (selected != Mode.OFF) {
            thread = Thread.currentThread();
            SCOPES.push(scope(owner, x, y, z, selected, SCOPES.isEmpty()));
        }
    }

    /** {@code RenderManager.renderEntity} HEAD — the entity repeat cache may
     * answer the whole call with the bytes an identical earlier render emitted
     * (REPLACE mode only; compare needs both paths live, OFF has no capture).
     * True means the caller cancels the vanilla render: no scope is pushed and
     * {@link #end} treats the owner as replayed. */
    public static boolean enterEntity(Entity entity, double x, double y, double z) {
        if (!EntityCapture.recording() || !Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            return false;
        }
        Mode selected = SCOPES.isEmpty() ? mode() : SCOPES.peek().mode;
        FeedBuffer feed = EntityCapture.feed();
        if (selected != Mode.REPLACE || feed == null) {
            if (selected != Mode.OFF) {
                thread = Thread.currentThread();
                SCOPES.push(scope(entity, x, y, z, selected, SCOPES.isEmpty()));
            }
            return false;
        }
        int decision = EntityRepeat.begin(entity);
        if (decision == EntityRepeat.REPLAY) {
            return true;
        }
        Scope scope = scope(entity, x, y, z, selected, SCOPES.isEmpty());
        if (decision == EntityRepeat.COLLECT) {
            scope.collectRepeat = true;
            scope.feedFrom = feed.position();
            scope.feedEpoch = feed.writeEpoch();
            scope.ownerIn = EntityCapture.sentOwnerNow();
            scope.prevForceFull = EntityModels.forceFullPoses(true);
            scope.forceFull = true;
        }
        thread = Thread.currentThread();
        SCOPES.push(scope);
        return false;
    }

    public static void end(Object owner) {
        long start = CaptureTimer.start();
        try {
            endImpl(owner);
        } finally {
            CaptureTimer.modelEnd(start);
        }
    }

    private static void endImpl(Object owner) {
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        if (scope != null && scope.owner == owner) {
            flush(scope);
            if (scope.suppressed) {
                EntityCapture.restoreNativeEntity(scope.prevSuppression);
            }
            if (scope.collectRepeat && owner instanceof Entity entity) {
                FeedBuffer feed = EntityCapture.feed();
                if (feed != null) {
                    EntityRepeat.collect(entity, scope.feedFrom, feed.position(), scope.ownerIn, scope.feedEpoch);
                }
            }
            if (scope.forceFull) {
                EntityModels.forceFullPoses(scope.prevForceFull);
            }
            SCOPES.pop();
            releaseScope(scope);
        } else if (scope != null && !EntityRepeat.wasReplayed(owner) && !leakWarned) {
            leakWarned = true;
            RustVulkanMod.LOGGER.warn("Model scope leak: end({}) found {} on top — nested scopes lose outermost and cannot emit",
                    owner, scope.owner);
        }
        if (SCOPES.isEmpty()) {
            thread = null;
        }
    }
    private static boolean leakWarned;

    /** {@code ModelRenderer.render}/{@code renderWithRotation} HEAD. A drawn
     * root part and its visible subtree join the scope's pose for (model, root
     * matrix, texture); transforms are read from the part fields at draw time,
     * after the renderer posed them. Only drawn parts show, so partial renders
     * (first-person arm, armour slots, TESRs drawing a subset) never overdraw.
     * The pose is validated when it opens, so the scope-end write can't fail
     * and a cancelled part always reaches Rust. Compare mode keeps the GL body
     * so both paths draw for a side-by-side check. */
    private static final java.util.Set<Class<?>> REJECT_WARNED = new java.util.HashSet<>();

    public static boolean partDrawn(ModelRenderer part, float scale) {
        long start = CaptureTimer.start();
        try {
            return partDrawnImpl(part, scale);
        } finally {
            CaptureTimer.modelPart(start);
        }
    }

    /** A model part drawn inside a first-person hand body with no entity or
     * tile-entity scope around it: built-in item renderers that draw a model
     * directly (the shield, a banner, a skull). Placed by the GL modelview
     * alone, like {@link #handFlat}. Only root parts at vanilla's 1/16 scale;
     * anything else keeps the vanilla body. */
    private static boolean handPart(ModelRenderer part, float scale) {
        int slot = FirstPersonCapture.openSlot();
        if (slot < 0 || !JavaEntities.active() || scale != 0.0625F || !part.showModel || part.isHidden) {
            return false;
        }
        ModelBase model = EntityModels.partOwner(part);
        if (model == null || EntityModels.unsupported(model)) {
            return false;
        }
        EntityModels.Binding binding = EntityModels.binding(model);
        if (binding == null) {
            try {
                binding = EntityModels.register(model, roots(model));
            } catch (IllegalArgumentException unsupported) {
                return false;
            }
        }
        Integer node = binding == null ? null : nodeOf(binding, part);
        if (node == null || !binding.roots()[node]) {
            return false;
        }
        List<EntityModels.Transform> parts = new ArrayList<>(binding.index().size());
        for (int i = 0; i < binding.index().size(); i++) {
            parts.add(EntityModels.Transform.hidden());
        }
        showSubtree(binding, parts, part);
        EntityModels.Material material = material(null, EntityTextures.capture(), lightFor(null), tex());
        JavaEntities.captureFor(material.texture());
        JavaEntities.framePose(binding.model(), -1 - slot, GlState.modelview().clone(), material, parts);
        return true;
    }

    /** {@code part} and its visible descendants with their current transforms. */
    private static void showSubtree(EntityModels.Binding binding, List<EntityModels.Transform> parts,
            ModelRenderer part) {
        Integer i = nodeOf(binding, part);
        if (i == null || !part.showModel || part.isHidden) {
            return;
        }
        parts.set(i, EntityModels.Transform.snapshot(part));
        if (part.childModels != null) {
            for (ModelRenderer child : part.childModels) {
                showSubtree(binding, parts, child);
            }
        }
    }

    private static boolean partDrawnImpl(ModelRenderer part, float scale) {
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        if (scope == null && SCOPES.isEmpty()) {
            return handPart(part, scale);
        }
        // Models are exported at vanilla's 1/16 scale. Any other scale is the
        // same pose under a uniform scale k of the root (offsets, which GL does
        // not scale, are divided by k when the node is written).
        float k = scale / 0.0625F;
        if (scope == null || scope.failed || !part.showModel || part.isHidden || !(k > 0.0F) || !Float.isFinite(k)
                || k != 1.0F && !JavaGpuProbe.active()) {
            return false;
        }
        ModelBase model = EntityModels.partOwner(part);
        Entity entity = scope.owner instanceof Entity e ? e : null;
        if (model == null || !supported(scope, model, entity)) {
            return false;
        }
        // Registered models resolve from the cached binding: no root walk, no
        // per-part allocation — the material is built only when a pose opens.
        EntityModels.Binding binding = EntityModels.binding(model);
        if (binding == null) {
            if (EntityModels.unsupported(model)) {
                return false;
            }
            try {
                binding = EntityModels.register(model, roots(model));
            } catch (IllegalArgumentException unsupported) {
                return false;
            }
            if (binding == null) {
                return false;
            }
        }
        Integer node = nodeOf(binding, part);
        float[] root = rootScratch(scope);
        if (node == null || root == null) {
            return false;
        }
        if (k != 1.0F) {
            System.arraycopy(root, 0, SCALED_ROOT, 0, 16);
            for (int i = 0; i < 12; i++) {
                SCALED_ROOT[i] *= k;
            }
            root = SCALED_ROOT;
        }
        // Between a model's parts only matrix ops run: reuse the binding while no
        // transform-free GL state and no texture table changed.
        // Key on what the binding depends on: the default unit's bound name and enable,
        // and the texture tables (epoch). Display-list replays between parts bump
        // stateVersion without changing either.
        int unit = OpenGlHelper.defaultTexUnit - org.lwjgl.opengl.GL13.GL_TEXTURE0;
        long boundKey = unit >= 0 && unit < GlMirror.UNITS
                ? ((long) GlState.boundTexture(unit) << 1) | (GlState.texture2d(unit) ? 1 : 0) : -1;
        int epoch = EntityTextures.epoch();
        EntityTextures.Binding bound = lastBound;
        if (bound == null || boundKey < 0 || boundKey != lastBoundState || epoch != lastBoundEpoch) {
            bound = EntityTextures.capture();
            lastBound = bound;
            lastBoundState = boundKey;
            lastBoundEpoch = epoch;
        }
        // The last matching open pose: scan from the end and stop at the first match.
        Pose pose = null;
        for (int i = scope.pending.size() - 1; i >= 0; i--) {
            Pose open = scope.pending.get(i);
            if (open.model == model && open.material.texture() == bound.texture()
                    && open.material.sampler() == bound.sampler()
                    && open.scale == k
                    && (k == 1.0F && open.rootMvVersion == scope.rootMvVersion || Arrays.equals(open.root, root))) {
                pose = open;
                break;
            }
        }
        boolean isRoot = binding.roots()[node];
        if (pose != null && pose.drawn[node]) {
            if (!isRoot) {
                // Reached through an already-drawn parent (compare-mode recursion).
                return scope.mode == Mode.REPLACE;
            }
            pose = null; // the same root drawn again: another instance
        }
        if (!isRoot) {
            // A child drawn on its own: its GL root already includes the
            // parent's transform, which a pose can't express — keep GL.
            return false;
        }
        if (pose == null) {
            RenderManagerAccessor origin = (RenderManagerAccessor) Minecraft.getMinecraft().getRenderManager();
            Scope frame = scope.anchor == null ? scope : scope.anchor;
            double x = origin.rvRenderPosX() + frame.x;
            double y = origin.rvRenderPosY() + frame.y;
            double z = origin.rvRenderPosZ() + frame.z;
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                return false;
            }
            // The live texture matrix: material() copies it whenever it keeps it.
            pose = pose(model, binding, root, k == 1.0F ? scope.rootMvVersion : -2L,
                    material(scope.owner, bound, lightFor(scope.owner),
                            GlState.textureMatrix(GlState.activeUnit())), x, y, z);
            pose.scale = k;
            scope.pending.add(pose);
        }
        mark(pose, part);
        if (scope.mode == Mode.COMPARE && !scope.suppressed) {
            scope.suppressed = true;
            scope.prevSuppression = EntityCapture.nativeEntitySuppressed();
            EntityCapture.suppressNativeEntity();
        }
        // Once per scope, not per part: the set insert only matters for the first.
        if (scope.mode == Mode.REPLACE && entity != null && !scope.replacedChecked
                && (scope.replacedChecked = true) && REPLACED.add(entity)) {
            replaced++;
            // RenderMixin cancels the vanilla renderEntityOnFire for replaced
            // entities, so the flames ship as a native record instead.
            float bottom = (float) (entity.posY - entity.getEntityBoundingBox().minY);
            if (entity.isBurning() && entity.canRenderOnFire()
                    && EntityCapture.validFireShape(entity.width, entity.height, bottom)) {
                EntityCapture.nativeFire(entity.getEntityId(), pose.x, pose.y, pose.z, entity.width,
                        entity.height, bottom, Minecraft.getMinecraft().getRenderManager().playerViewY, 15728880);
                JavaParticles.captureFire(pose.x, pose.y, pose.z, entity.width,
                        entity.height, bottom, Minecraft.getMinecraft().getRenderManager().playerViewY, 15728880);
            }
        }
        return scope.mode == Mode.REPLACE;
    }

    /** {@code Render.getTeamColor}: white, or the colour code of the entity's
     * scoreboard team prefix. */
    private static int teamColor(Entity entity) {
        int color = 0xFFFFFF;
        if (entity.getTeam() instanceof net.minecraft.scoreboard.ScorePlayerTeam team) {
            String format = net.minecraft.client.gui.FontRenderer.getFormatFromString(team.getPrefix());
            if (format.length() >= 2) {
                color = Minecraft.getMinecraft().fontRenderer.getColorCode(format.charAt(1));
            }
        }
        return color;
    }

    /** Shows {@code part} and its visible descendants in {@code pose}, with
     * their current transforms — vanilla's own recursion, which the cancel skips. */
    private static void mark(Pose pose, ModelRenderer part) {
        Integer i = nodeOf(pose.binding, part);
        if (i == null || !part.showModel || part.isHidden) {
            return;
        }
        EntityModels.writeNode(pose.body, i, part, pose.scale);
        pose.drawn[i] = true;
        if (part.childModels != null) {
            for (ModelRenderer child : part.childModels) {
                mark(pose, child);
            }
        }
    }

    /** Writes the scope's poses — the one emission point for model parts. */
    private static void flush(Scope scope) {
        int owner = idFor(scope.owner);
        if (EntityCapture.outlining() && scope.owner instanceof Entity glowing) {
            JavaEntities.outlineColor(teamColor(glowing));
        }
        for (Pose pose : scope.pending) {
            try {
                if (EntityModels.matrixPose(pose.model, pose.binding, owner, pose.x, pose.y, pose.z,
                        pose.root, pose.material, pose.body)) {
                    poses++;
                }
            } catch (IllegalArgumentException unsupported) {
                // Once per model class: this can recur every frame.
                if (REJECT_WARNED.add(pose.model.getClass())) {
                    RustVulkanMod.LOGGER.warn("Model pose emit rejected for {}: {}",
                            pose.model.getClass().getName(), unsupported.getMessage());
                }
            } finally {
                releasePose(pose);
            }
        }
        scope.pending.clear();
        // Dev stats only (stats=true in rustvulkan-dev.properties): never
        // printed in normal play.
        long now = System.nanoTime();
        if (now >= nextReport) {
            nextReport = now + 10_000_000_000L;
            // Read here, not at class load: DevAuto sets the property later.
            if (Boolean.getBoolean("rustvulkan.stats")) {
                RustVulkanMod.LOGGER.info("Java model poses in the last 10 s: {} snapshots, {} GL body submissions skipped", poses, replaced);
            }
            // Per-window counts, not lifetime totals: nothing grows with uptime.
            poses = 0;
            replaced = 0;
        }
    }

    /** The pose's material is the captured GL state, canonicalised where a
     * disabled feature makes parameter words unreachable: bound texture
     * (armour layers, boat wood variants, dynamic mod textures all resolve),
     * the tag-19 draw-state block, current colour, the lightmap-unit env
     * INTERPOLATE that carries hurt/team overlays, and the GL_TEXTURE matrix
     * (enchant glint / portal-style animated texture transforms). */
    private static EntityModels.Material material(Object owner, EntityTextures.Binding bound, int light,
            float[] tex) {
        float[] color = GuiCapture.imColorValues();
        float[] lightmap = {light & 65535, light >>> 16};
        if (!GlStream.live()) {
            Object entity = owner;
            float[] overlay = entity instanceof EntityLivingBase living
                    && (living.hurtTime > 0 || living.deathTime > 0)
                    ? new float[] {1.0F, 0.0F, 0.0F, 0.3F} : new float[4];
            return new EntityModels.Material(bound.texture(), bound.sampler(), color, lightmap,
                    54 | (org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_FOG) ? EntityDrawState.FOG : 0),
                    515, new int[] {770, 771, 1, 0, 32774, 32774}, 516, 0.1F, new float[4], overlay, tex);
        }
        // Poses of one entity share their material: reuse it while nothing it is
        // built from changed (matrix ops don't count — the material has no transform).
        long version = GlState.stateVersion();
        int texUnit = GlState.activeUnit();
        long texVersion = GlState.textureMatrixVersion(texUnit);
        boolean texKnown = texUnit == lastMaterialTexUnit && texVersion == lastMaterialTexVersion;
        if (lastMaterial != null && version == lastMaterialVersion && bound.texture() == lastMaterial.texture()
                && ((lastMaterial.flags() & EntityDrawState.FOG_BLACK) != 0)
                        == ((lastMaterial.flags() & EntityDrawState.FOG) != 0 && FogCapture.black())
                && bound.sampler() == lastMaterial.sampler() && java.util.Arrays.equals(color, lastMaterial.rawColor())
                && java.util.Arrays.equals(lightmap, lastMaterial.rawLightmap())
                && (texKnown || java.util.Arrays.equals(tex, lastMaterialTex))) {
            return lastMaterial;
        }
        int[] m = GlState.state();
        float[] overlay = OVERLAY_SCRATCH;
        java.util.Arrays.fill(overlay, 0F);
        int lmUnit = OpenGlHelper.lightmapTexUnit - org.lwjgl.opengl.GL13.GL_TEXTURE0;
        if (lmUnit >= 0 && lmUnit < GlState.UNITS
                && GlState.texEnvMode(lmUnit) == 0x8570 && GlState.texEnvCombineRgb(lmUnit) == 0x8575) {
            System.arraycopy(GlState.texEnvColor(lmUnit), 0, overlay, 0, 4);
        }
        // An entity's material rarely changes between frames: reuse the one built for
        // this owner last time when every input still matches (no allocation, no
        // re-validation).
        OwnerMaterial[] kept = owner == null || tex == null ? null : OWNER_MATERIALS.get(owner);
        if (kept != null) {
            for (OwnerMaterial previous : kept) {
                if (previous != null) {
                    boolean previousTexKnown = previous.texUnit == texUnit && previous.texVersion == texVersion;
                    if (sameMaterial(previous.material, bound, color, lightmap, m, overlay, tex, previousTexKnown)) {
                        if (!previousTexKnown) {
                            previous.texUnit = texUnit;
                            previous.texVersion = texVersion;
                        }
                        lastMaterial = previous.material;
                        lastMaterialVersion = version;
                        lastMaterialTex = previous.material.rawTex();
                        lastMaterialTexUnit = previous.texUnit;
                        lastMaterialTexVersion = previous.texVersion;
                        return previous.material;
                    }
                }
            }
        }
        overlay = overlay.clone();
        int flags = stateFlags(m);
        boolean blending = (flags & 8) != 0;
        boolean alphaTest = (flags & 32) != 0;
        // Disabled fixed-function state cannot affect the draw. GL renderers often
        // leave different blend/alpha parameters behind after another layer or entity;
        // canonicalise those dormant words so irrelevant leakage does not look like a
        // material change (the native pipeline key already ignores them too).
        int[] blend = blending ? new int[] {m[2], m[3], m[4], m[5], m[6], m[7]} : CANONICAL_BLEND;
        float[] blendColor = blending ? new float[] {Float.intBitsToFloat(m[10]), Float.intBitsToFloat(m[11]),
                Float.intBitsToFloat(m[12]), Float.intBitsToFloat(m[13])} : CANONICAL_BLEND_COLOR;
        int alphaFunc = alphaTest ? m[8] : 516;
        float alphaRef = alphaTest ? Float.intBitsToFloat(m[9]) : 0.1F;
        lastMaterial = new EntityModels.Material(bound.texture(), bound.sampler(), color.clone(), lightmap,
                flags, m[1], blend, alphaFunc, alphaRef, blendColor, overlay, tex);
        lastMaterialVersion = version;
        lastMaterialTex = tex == null ? null : lastMaterial.rawTex();
        lastMaterialTexUnit = texUnit;
        lastMaterialTexVersion = texVersion;
        if (owner != null && tex != null) {
            if (OWNER_MATERIALS.size() > 4096) {
                OWNER_MATERIALS.clear();
            }
            // One owner draws several layers (body, armour, held item): keep the most
            // recent few, newest first.
            OwnerMaterial[] slots = OWNER_MATERIALS.computeIfAbsent(owner, k -> new OwnerMaterial[4]);
            System.arraycopy(slots, 0, slots, 1, slots.length - 1);
            slots[0] = new OwnerMaterial(lastMaterial, texUnit, texVersion);
        }
        return lastMaterial;
    }

    /** Last material per scope owner (entity / tile entity), spanning frames. Owners are
     * dropped as they leave the world, all of them on a world change, and the map is
     * cleared past 4096 owners (tile entities have no removal event here). */
    private static final class OwnerMaterial {
        final EntityModels.Material material;
        int texUnit;
        long texVersion;

        OwnerMaterial(EntityModels.Material material, int texUnit, long texVersion) {
            this.material = material;
            this.texUnit = texUnit;
            this.texVersion = texVersion;
        }
    }

    private static final java.util.IdentityHashMap<Object, OwnerMaterial[]> OWNER_MATERIALS =
            new java.util.IdentityHashMap<>();
    private static final float[] OVERLAY_SCRATCH = new float[4];
    private static final int[] CANONICAL_BLEND = {770, 771, 1, 0, 32774, 32774};
    private static final float[] CANONICAL_BLEND_COLOR = new float[4];

    public static void forgetOwnerMaterials() {
        OWNER_MATERIALS.clear();
    }

    public static void forgetOwner(Object owner) {
        OWNER_MATERIALS.remove(owner);
    }

    /** The material's state word: the GL flags plus whether the fog colour
     * is black right now (it is not part of the mirrored state word). */
    private static int stateFlags(int[] m) {
        int flags = m[0] & (8191 | EntityDrawState.FOG);
        return (flags & EntityDrawState.FOG) != 0 && FogCapture.black() ? flags | EntityDrawState.FOG_BLACK : flags;
    }

    private static boolean sameMaterial(EntityModels.Material p, EntityTextures.Binding bound, float[] color,
            float[] lightmap, int[] m, float[] overlay, float[] tex, boolean texKnown) {
        int flags = stateFlags(m);
        if (p.texture() != bound.texture() || p.sampler() != bound.sampler()
                || p.flags() != flags || p.depth() != m[1]) {
            return false;
        }
        if ((flags & 32) != 0 && (p.alphaFunc() != m[8] || Float.floatToRawIntBits(p.alphaRef()) != m[9])) {
            return false;
        }
        if ((flags & 8) != 0) {
            int[] blend = p.rawBlend();
            for (int i = 0; i < 6; i++) {
                if (blend[i] != m[2 + i]) {
                    return false;
                }
            }
            float[] blendColor = p.rawBlendColor();
            for (int i = 0; i < 4; i++) {
                if (Float.floatToRawIntBits(blendColor[i]) != m[10 + i]) {
                    return false;
                }
            }
        }
        return java.util.Arrays.equals(p.rawColor(), color) && java.util.Arrays.equals(p.rawLightmap(), lightmap)
                && java.util.Arrays.equals(p.rawOverlay(), overlay)
                && (texKnown || java.util.Arrays.equals(p.rawTex(), tex));
    }

    /** The part's node in {@code binding}, cached on the part itself (model ids are
     * unique per registration, so a re-registered model never reads a stale index). */
    private static Integer nodeOf(EntityModels.Binding binding, ModelRenderer part) {
        com.rustvulkan.NodeIndexed indexed = (com.rustvulkan.NodeIndexed) part;
        int cached = indexed.rvNode(binding.model());
        if (cached >= 0) {
            return cached;
        }
        Integer node = binding.index().get(part);
        if (node != null) {
            indexed.rvSetNode(binding.model(), node);
        }
        return node;
    }

    private static EntityTextures.Binding lastBound;
    private static long lastBoundState;
    private static int lastBoundEpoch;
    private static EntityModels.Material lastMaterial;
    private static long lastMaterialVersion;
    private static float[] lastMaterialTex;
    private static int lastMaterialTexUnit = -1;
    private static long lastMaterialTexVersion = -1;

    /** Packed lightmap UV for the pose's material — entities use their
     * brightness; tile entities get the dispatcher's own {@code
     * getCombinedLight(pos, 0)} value. */
    static int lightFor(Object owner) {
        // One owner asks once per pose and material; the light sample (a world
        // lookup) can't change within a recorded frame.
        if (JavaGpuProbe.active()) {
            // The lightmap coordinates the draw would really use: whatever the
            // renderer last set. Identical to the owner's world light for a
            // plain entity or tile entity, and also right where that differs:
            // full-bright eye layers (spider, enderman), a tile-entity model
            // drawn for a held item (no world: it inherits the holder's light),
            // and anything a mod sets before drawing.
            return (int) OpenGlHelper.lastBrightnessX & 0xFFFF | ((int) OpenGlHelper.lastBrightnessY & 0xFFFF) << 16;
        }
        int frame = EntityCapture.frameIndex();
        if (owner != null && owner == lightOwner && frame == lightFrame) {
            return lightValue;
        }
        int value = 0;
        if (owner instanceof Entity entity) {
            value = entity.getBrightnessForRender();
        } else if (owner instanceof net.minecraft.tileentity.TileEntity tile && tile.getWorld() != null) {
            value = tile.getWorld().getCombinedLight(tile.getPos(), 0);
        }
        lightOwner = owner;
        lightFrame = frame;
        lightValue = value;
        return value;
    }

    private static Object lightOwner;
    private static int lightFrame = -1;
    private static int lightValue;

    /** The pose's owner identity — tile entities take their packed position so
     * each block still groups its own draws. */
    static int idFor(Object owner) {
        if (owner instanceof Entity entity) {
            return entity.getEntityId();
        }
        if (owner instanceof net.minecraft.tileentity.TileEntity tile) {
            return tile.getPos().hashCode();
        }
        return 0;
    }

    /** HEAD of {@code RenderItem.renderItemModel}'s {@code renderModel} call —
     * baked item quads pose as flat tint-group nodes, one pose per group. The
     * caller cancels the GL body in replace mode and suppresses its capture
     * record in compare; the glint pass (a different overload) stays captured
     * so its animated texture matrix still applies. */
    /** The first-person hand whose vanilla body is running: its item draws
     * have no entity scope, and are placed by the GL modelview alone. */
    private static boolean handFlat(ItemStack stack, IBakedModel model, boolean glint, int glintColor) {
        int slot = FirstPersonCapture.openSlot();
        if (slot < 0 || !JavaEntities.active()) {
            return false;
        }
        ItemModels.Registered registered = ItemModels.register(model, null);
        if (registered == null) {
            return false;
        }
        // Everything is read from the state vanilla set up for this draw: the
        // modelview is the whole first-person chain (bob, swing, equip, use
        // animation, the model's display transform, the -0.5 recentring), the
        // material the bound atlas or glint texture with its blend, depth and
        // texture matrix. Nothing about the hand is re-derived.
        float[] root = GlState.modelview().clone();
        EntityModels.Material base = material(null, EntityTextures.capture(), lightFor(null), tex());
        int[] tints = registered.tints();
        for (int i = 0; i < (glint ? 1 : tints.length); i++) {
            float[] color;
            if (glint) {
                color = new float[] {(glintColor >> 16 & 255) / 255.0F, (glintColor >> 8 & 255) / 255.0F,
                        (glintColor & 255) / 255.0F, (glintColor >>> 24) / 255.0F};
            } else {
                int tint = tints[i] < 0 ? -1 : Minecraft.getMinecraft().getItemColors().colorMultiplier(stack, tints[i]);
                color = tint < 0 ? base.rawColor() : new float[] {(tint >> 16 & 255) / 255.0F,
                        (tint >> 8 & 255) / 255.0F, (tint & 255) / 255.0F, 1.0F};
            }
            EntityModels.Material material = new EntityModels.Material(base.texture(), base.sampler(), color,
                    base.rawLightmap(), base.flags(), base.depth(), base.rawBlend(), base.alphaFunc(),
                    base.alphaRef(), base.rawBlendColor(), base.rawOverlay(), base.rawTex());
            List<EntityModels.Transform> parts = new ArrayList<>(tints.length);
            for (int n = 0; n < tints.length; n++) {
                // The glint redraw shows every tint group under its one colour.
                parts.add(glint || n == i ? EntityModels.Transform.identity() : EntityModels.Transform.hidden());
            }
            JavaEntities.captureFor(material.texture());
            JavaEntities.framePose(registered.id(), -1 - slot, root, material, parts);
        }
        return true;
    }

    public static boolean itemModel(ItemStack stack, IBakedModel model) {
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        if (scope == null) {
            return handFlat(stack, model, false, 0);
        }
        if (scope.failed) {
            return false;
        }
        ItemModels.Registered registered = ItemModels.register(model, null);
        float[] root = rootScratch(scope);
        EntityTextures.Binding bound = EntityTextures.capture();
        if (registered == null || root == null) {
            return false;
        }
        EntityModels.Material base = material(scope.owner, bound, lightFor(scope.owner),
                tex());
        int[] tints = registered.tints();
        float[][] colors = new float[tints.length][];
        for (int i = 0; i < tints.length; i++) {
            int tint = tints[i] < 0 ? -1
                    : Minecraft.getMinecraft().getItemColors().colorMultiplier(stack, tints[i]);
            colors[i] = tint < 0 ? base.rawColor()
                    : new float[] {(tint >> 16 & 255) / 255.0F, (tint >> 8 & 255) / 255.0F,
                            (tint & 255) / 255.0F, 1.0F};
        }
        return emitFlat(scope, registered, base, colors, root);
    }

    /** HEAD of {@code RenderItem.renderModel(IBakedModel, int)} — the glint
     * pass's baked-model redraw (vanilla calls it twice per enchanted item,
     * each under its own animated GL_TEXTURE matrix). Nothing about this is
     * glint-specific: any renderer redrawing a flat model under a texture
     * transform gets the same pose. One pose shows every tint group — the
     * pass's single colour override comes from the material. */
    public static boolean glintModel(IBakedModel model, int color) {
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        if (scope == null) {
            return handFlat(null, model, true, color);
        }
        if (scope.failed) {
            return false;
        }
        ItemModels.Registered registered = ItemModels.register(model, null);
        float[] root = rootScratch(scope);
        EntityTextures.Binding bound = EntityTextures.capture();
        if (registered == null || root == null) {
            return false;
        }
        EntityModels.Material base = material(scope.owner, bound, lightFor(scope.owner),
                tex());
        float[] glint = {(color >> 16 & 255) / 255.0F, (color >> 8 & 255) / 255.0F,
                (color & 255) / 255.0F, (color >>> 24) / 255.0F};
        EntityModels.Material material = new EntityModels.Material(base.texture(), base.sampler(),
                glint, base.rawLightmap(), base.flags(), base.depth(), base.rawBlend(), base.alphaFunc(),
                base.alphaRef(), base.rawBlendColor(), base.rawOverlay(), base.rawTex());
        List<EntityModels.Transform> parts = new ArrayList<>(registered.tints().length);
        for (int ignored : registered.tints()) {
            parts.add(EntityModels.Transform.identity());
        }
        RenderManagerAccessor origin = (RenderManagerAccessor) Minecraft.getMinecraft().getRenderManager();
        boolean emitted;
        try {
            emitted = EntityModels.flatPose(registered.id(), idFor(scope.owner),
                    origin.rvRenderPosX() + scope.x, origin.rvRenderPosY() + scope.y,
                    origin.rvRenderPosZ() + scope.z, root, material, parts);
        } catch (IllegalArgumentException unsupported) {
            scope.failed = true;
            RustVulkanMod.LOGGER.warn("Flat model pose emit rejected for model {}: {}",
                    registered.id(), unsupported.getMessage());
            return false;
        }
        if (!emitted) {
            return false;
        }
        poses++;
        if (scope.mode == Mode.COMPARE) {
            flatPrevious = EntityCapture.nativeEntitySuppressed();
            flatSuppressed = true;
            EntityCapture.suppressNativeEntity();
        }
        return true;
    }

    /** HEAD of {@code BlockRendererDispatcher.renderBlockBrightness} — falling
     * blocks, primed TNT, minecart contents and enderman-held blocks draw
     * baked block quads inside entity scopes, so they pose as flat models
     * like items. Vanilla scales vertex colour by the passed brightness and
     * shades faces by direction; the pose folds brightness into the material
     * colour and lets mesh normals shade directionally instead. */
    public static boolean blockModel(IBlockState state, float brightness) {
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        if (scope == null || scope.failed) {
            return false;
        }
        // Only baked-model blocks take this path in vanilla; the others
        // (chests: a tile-entity renderer, no rotation) run their own code,
        // whose model parts pose by themselves.
        if (state.getRenderType() != net.minecraft.util.EnumBlockRenderType.MODEL) {
            return false;
        }
        Minecraft mc = Minecraft.getMinecraft();
        IBakedModel model = mc.getBlockRendererDispatcher().getModelForState(state);
        ItemModels.Registered registered = ItemModels.register(model, state);
        // BlockModelRenderer.renderModelBrightness rotates 90 degrees about Y
        // before it draws, and never undoes it: the quads are drawn under that
        // rotation, and callers build on it (primed TNT places its white flash
        // with a translate that only lands on the block after the first
        // call's rotation). The pose root is taken under the rotation, and a
        // cancelled call leaves it applied exactly like the vanilla body would.
        net.minecraft.client.renderer.GlStateManager.pushMatrix();
        net.minecraft.client.renderer.GlStateManager.rotate(90.0F, 0.0F, 1.0F, 0.0F);
        boolean emitted = false;
        try {
            float[] root = rootScratch(scope);
            EntityTextures.Binding bound = EntityTextures.capture();
            if (registered != null && root != null) {
                EntityModels.Material base = material(scope.owner, bound, lightFor(scope.owner),
                        tex());
                int[] tints = registered.tints();
                float[][] colors = new float[tints.length][];
                for (int i = 0; i < tints.length; i++) {
                    int tint = tints[i] < 0 ? -1
                            : mc.getBlockColors().colorMultiplier(state, null, null, tints[i]);
                    int rgb = tint < 0 ? 0xFFFFFF : tint;
                    colors[i] = new float[] {(rgb >> 16 & 255) / 255.0F * brightness,
                            (rgb >> 8 & 255) / 255.0F * brightness, (rgb & 255) / 255.0F * brightness, 1.0F};
                }
                emitted = emitFlat(scope, registered, base, colors, root);
            }
        } finally {
            net.minecraft.client.renderer.GlStateManager.popMatrix();
        }
        if (emitted && replaceMode()) {
            // The caller cancels the vanilla body: apply its lasting rotation.
            net.minecraft.client.renderer.GlStateManager.rotate(90.0F, 0.0F, 1.0F, 0.0F);
        }
        return emitted;
    }

    /** One pose per tint group — the group's node shows under its colour.
     * Returns true only when every tint pose was written, so an unwritten pose
     * (no recording) keeps the GL body instead of cancelling it. */
    private static boolean emitFlat(Scope scope, ItemModels.Registered registered,
            EntityModels.Material base, float[][] colors, float[] root) {
        RenderManagerAccessor origin = (RenderManagerAccessor) Minecraft.getMinecraft().getRenderManager();
        double wx = origin.rvRenderPosX() + scope.x;
        double wy = origin.rvRenderPosY() + scope.y;
        double wz = origin.rvRenderPosZ() + scope.z;
        int entity = idFor(scope.owner);
        int[] tints = registered.tints();
        try {
            for (int i = 0; i < tints.length; i++) {
                EntityModels.Material material = new EntityModels.Material(base.texture(), base.sampler(),
                        colors[i], base.rawLightmap(), base.flags(), base.depth(), base.rawBlend(),
                        base.alphaFunc(), base.alphaRef(), base.rawBlendColor(), base.rawOverlay(), base.rawTex());
                List<EntityModels.Transform> parts = new ArrayList<>(tints.length);
                for (int n = 0; n < tints.length; n++) {
                    parts.add(n == i ? EntityModels.Transform.identity() : EntityModels.Transform.hidden());
                }
                if (!EntityModels.flatPose(registered.id(), entity, wx, wy, wz, root, material, parts)) {
                    return false;
                }
            }
        } catch (IllegalArgumentException unsupported) {
            scope.failed = true;
            RustVulkanMod.LOGGER.warn("Flat model pose emit rejected for model {}: {}",
                    registered.id(), unsupported.getMessage());
            return false;
        }
        poses += tints.length;
        if (scope.mode == Mode.COMPARE) {
            flatPrevious = EntityCapture.nativeEntitySuppressed();
            flatSuppressed = true;
            EntityCapture.suppressNativeEntity();
        }
        return true;
    }

    /** Compare-mode suppression a flat-model hook set — restored when the
     * replaced draw body returns. */
    private static boolean flatSuppressed;
    private static boolean flatPrevious;

    public static void flatModelEnd() {
        if (flatSuppressed) {
            flatSuppressed = false;
            EntityCapture.restoreNativeEntity(flatPrevious);
        }
    }

    /** Whether the current scope replaces GL submissions — the item hook
     * cancels {@code renderModel}'s body only in replace mode. */
    /** Whether native model replacement is on at all (no scope needed). */
    static boolean replaceEnabled() {
        return mode() == Mode.REPLACE;
    }

    public static boolean replaceMode() {
        if (SCOPES.isEmpty() && FirstPersonCapture.openSlot() >= 0) {
            return true;
        }
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        return scope != null && scope.mode == Mode.REPLACE;
    }

    public static boolean replacing(Entity entity) {
        return EntityCapture.recording() && REPLACED.contains(entity);
    }

    static void resetFrame() {
        for (Scope scope : SCOPES) {
            if (scope.suppressed) {
                EntityCapture.restoreNativeEntity(scope.prevSuppression);
            }
        }
        SCOPES.clear();
        REPLACED.clear();
        EntityModels.forceFullPoses(false);
        thread = null;
    }

    /** The top scope's accumulated modelview — the label's billboard transform
     * when a nameplate collects its first glyph. Null outside scopes and for
     * non-affine state. */
    static float[] currentRoot() {
        Scope scope = thread == Thread.currentThread() ? SCOPES.peek() : null;
        return scope == null ? null : root(scope);
    }

    /** The current draw's root relative to the scope origin — null when it
     * isn't a finite affine matrix. Callers own the returned array. */
    private static float[] root(Scope scope) {
        float[] r = rootScratch(scope);
        return r == null ? null : r.clone();
    }

    /** {@link #root} into the scope's cached result: the modelview stays
     * constant across a model's parts in replace mode (part bodies are
     * cancelled), so later parts reuse it rather than re-multiplying. */
    private static float[] rootScratch(Scope scope) {
        double[] base = scope.base();
        if (base == null) {
            return null;
        }
        long mvVersion = GlState.modelviewVersion();
        if (scope.root != null && mvVersion == scope.rootMvVersion) {
            return scope.root;
        }
        float[] mv = GlState.modelview();
        if (scope.root == null) {
            scope.root = new float[16];
        }
        if (scope.rootWork == null) {
            scope.rootWork = new double[16];
        }
        mulAffineInto(base, mv, scope.rootWork);
        for (int i = 0; i < 16; i++) {
            scope.root[i] = (float) scope.rootWork[i];
        }
        if (validRoot(scope.root) == null) {
            scope.rootMvVersion = -1;
            return null;
        }
        scope.rootMvVersion = mvVersion;
        return scope.root;
    }

    private static float[] validRoot(float[] m) {
        if (m[3] != 0 || m[7] != 0 || m[11] != 0 || m[15] != 1) {
            return null;
        }
        for (float v : m) {
            if (!Float.isFinite(v)) {
                return null;
            }
        }
        return m;
    }

    /** The active unit's texture matrix (enchant glint, portal scrolls). */
    private static float[] tex() {
        return GlState.textureMatrix(GlState.activeUnit());
    }

    /** Column-major {@code a · b}. */
    static float[] mul(float[] a, float[] b) {
        return mulInto(a, b, new float[16]);
    }

    /** {@link #mul} into {@code out} (must not alias {@code a} or {@code b}). */
    static float[] mulInto(float[] a, float[] b, float[] out) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
        }
        return out;
    }

    /** Column-major double-precision {@code a · b}, with {@code b} supplied as floats. */
    private static double[] mulInto(double[] a, float[] b, double[] out) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
        }
        return out;
    }

    private static double[] mulAffineInto(double[] a, float[] b, double[] out) {
        if (b[3] != 0 || b[7] != 0 || b[11] != 0 || b[15] != 1) {
            return mulInto(a, b, out);
        }
        for (int c = 0; c < 3; c++) {
            for (int r = 0; r < 3; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
            out[c * 4 + 3] = 0;
        }
        for (int r = 0; r < 3; r++) {
            out[12 + r] = a[r] * b[12] + a[4 + r] * b[13]
                    + a[8 + r] * b[14] + a[12 + r] * b[15];
        }
        out[15] = 1;
        return out;
    }

    static float[] translation(float x, float y, float z) {
        return new float[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, x, y, z, 1};
    }

    /** Inverse of a column-major affine matrix, or null when singular/non-affine. */
    static float[] invertAffine(float[] m) {
        double[] inverse = invertAffineDouble(m);
        if (inverse == null) {
            return null;
        }
        float[] out = new float[16];
        for (int i = 0; i < 16; i++) {
            out[i] = (float) inverse[i];
        }
        return out;
    }

    /** Double-precision inverse used when the result will cancel a matching camera transform. */
    private static double[] invertAffineDouble(float[] m) {
        double[] out = new double[16];
        return invertAffineDouble(m, out) ? out : null;
    }

    private static boolean invertAffineDouble(float[] m, double[] o) {
        if (m[3] != 0 || m[7] != 0 || m[11] != 0 || m[15] != 1) {
            return false;
        }
        double a = m[0], b = m[4], c = m[8], d = m[1], e = m[5], f = m[9], g = m[2], h = m[6], i = m[10];
        double ca = e * i - f * h, cb = f * g - d * i, cc = d * h - e * g;
        double det = a * ca + b * cb + c * cc;
        if (!Double.isFinite(det) || Math.abs(det) < 1e-12) {
            return false;
        }
        double s = 1 / det;
        o[0] = ca * s;               o[4] = (c * h - b * i) * s;  o[8] = (b * f - c * e) * s;
        o[1] = cb * s;               o[5] = (a * i - c * g) * s;  o[9] = (c * d - a * f) * s;
        o[2] = cc * s;               o[6] = (b * g - a * h) * s;  o[10] = (a * e - b * d) * s;
        o[3] = o[7] = o[11] = 0;
        o[12] = -(o[0] * m[12] + o[4] * m[13] + o[8] * m[14]);
        o[13] = -(o[1] * m[12] + o[5] * m[13] + o[9] * m[14]);
        o[14] = -(o[2] * m[12] + o[6] * m[13] + o[10] * m[14]);
        o[15] = 1;
        return true;
    }
}
