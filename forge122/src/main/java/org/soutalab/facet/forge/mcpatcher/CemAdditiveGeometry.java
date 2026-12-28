package org.soutalab.facet.forge.mcpatcher;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.util.math.Vec3d;
import org.soutalab.facet.core.cem.CemBox;
import org.soutalab.facet.core.cem.CemModelEntry;
import org.soutalab.facet.core.cem.CemPart;
import org.soutalab.facet.core.cem.CemProgram;
import org.soutalab.facet.core.cem.CemSprite;
import org.soutalab.facet.core.cem.CemState;
import org.soutalab.facet.core.cem.CemVariableType;

/**
 * Custom-geometry seat for CEM (issue #2767): custom boxes and sprites are drawn
 * with the root sheet the entity texture seat already binds for the whole model,
 * so the draw batches by that one sheet with no extra bind. Which parts draw is
 * {@link CemProgram#drawsCustomGeometry}'s ruling, shared with the
 * unsupported-features diagnostic: a part whose effective sheet differs from the
 * root is never drawn with the root sheet and stays named unsupported.
 *
 * <p>An {@code attach=true} entry adds its tree to the vanilla part. An entry that
 * {@link CemProgram#replacesVanillaPart replaces} the part also takes the part's own
 * cubes away, along with children the adapter does not know and custom trees earlier
 * entries put on the same part; children that are adapter parts themselves (a
 * villager's nose under its head) stay. The vanilla {@link ModelRenderer} remains in
 * the tree either way, so the game still poses it and the custom tree follows. Each
 * taken cube is swapped for a {@link HiddenBox} of the same extents: it draws nothing,
 * while consumers that pick a cube to read its position, such as LayerArrow, still
 * find one.</p>
 *
 * <p>Under a replacing entry, a custom subtree no animation moves is baked: its boxes
 * go straight into the cube list of the part above it, turned and shifted into place.
 * A part is one display list replay per entity per frame, so a still replacement draws
 * with as many replays as the vanilla part it stands in for.</p>
 *
 * <p>Geometry rides the vanilla model tree: each drawn entry's custom part tree
 * becomes {@link ModelRenderer} children of the vanilla part renderer, built
 * once per (model, program) pair and cached, so the per-entity draw path only
 * writes the nine transform quantities per custom part (rotation point =
 * {@code tx/ty/tz}, offset = {@code ox/oy/oz}, angles = {@code rx/ry/rz} — the
 * same part-transform shape the vanilla seat writes, which the scale seat
 * builds on) and allocates nothing. A part that is not itself drawn (its own
 * sheet) still becomes an empty transform node when a submodel below it draws,
 * so the drawn child keeps its authored transform chain. When the program for
 * a model changes, or on resource reload, the added children are removed from
 * the vanilla parts again. Layer models do not receive the geometry: it is
 * attached to the main model only, as the pose propagation seat already treats
 * layers as pose followers.</p>
 *
 * <p>Boxes in {@code textureOffset} mode are vanilla {@link ModelBox} cubes
 * (including the vanilla mirror form for {@code mirrorTexture: "u"}), so their
 * UV layout is the game's own. Per-face-UV boxes and sprites rebuild the cube's
 * quads with the authored face rectangles, identifying each vanilla quad's
 * face by its plane and keeping the vanilla vertex order and UV corner
 * assignment; float dimensions are preserved — signed (negative) dimensions
 * span the sorted authored endpoints, and sizeAdd expands that spatial
 * interval outward on every axis — by remapping the corner coordinates and the
 * cube's public corner metadata. A face with no authored UV
 * is collapsed to zero area (not drawn). A sprite is the depth-1 extruded image
 * of {@code cem_part.txt}: the front face carries the whole authored rectangle,
 * the back face the same rectangle flipped so the image reads correctly from
 * behind, and the side faces the corresponding one-pixel edge strips.</p>
 */
public final class CemAdditiveGeometry {

    /**
     * One model's attached geometry: the program it was built for, the vanilla
     * parents and custom roots (for removal), and the flat slot/renderer table
     * the per-frame transform write walks. Renderers are weak: a custom
     * renderer holds its {@link ModelBase} strongly, so a strong value here
     * would pin the {@link WeakHashMap} key forever. The vanilla part's
     * {@code childModels} list holds each root strongly while it is attached,
     * which keeps the weak references live exactly as long as they are drawn.
     */
    record Attachment(
            WeakReference<ModelBase> model,
            CemProgram program,
            List<WeakReference<ModelRenderer>> parents,
            List<WeakReference<ModelRenderer>> roots,
            int[] slots,
            List<WeakReference<ModelRenderer>> renderers,
            List<Replaced> replaced) {}

    /**
     * What a replaced vanilla part gave up: its own cubes, and the children that were
     * hidden with them. A {@link ModelBox} does not refer back to its model, so holding
     * the cubes strongly pins nothing; the children do, so they stay weak (they never
     * leave the part's {@code childModels}, which keeps them alive).
     */
    record Replaced(
            WeakReference<ModelRenderer> part,
            List<ModelBox> cubes,
            List<WeakReference<ModelRenderer>> hiddenChildren) {}

    private static final Field COMPILED =
            resolveField(ModelRenderer.class, "compiled", "field_78812_q");
    private static final Field DISPLAY_LIST =
            resolveField(ModelRenderer.class, "displayList", "field_78811_r");

    /** Holds a replaced cube's place and extents, and draws nothing. */
    static final class HiddenBox extends ModelBox {
        HiddenBox(ModelRenderer renderer, ModelBox taken) {
            super(renderer, 0, 0, taken.posX1, taken.posY1, taken.posZ1,
                    Math.round(taken.posX2 - taken.posX1),
                    Math.round(taken.posY2 - taken.posY1),
                    Math.round(taken.posZ2 - taken.posZ1), 0.0f);
        }

        @Override
        public void render(BufferBuilder renderer, float scale) {
        }
    }

    private static final Map<ModelBase, Attachment> ATTACHED = new WeakHashMap<>();

    private CemAdditiveGeometry() {}

    /** Removes every attached geometry tree (resource reload hook). */
    public static synchronized void invalidateAll() {
        for (Attachment attachment : ATTACHED.values()) {
            detach(attachment);
        }
        ATTACHED.clear();
    }

    /**
     * Builds and attaches {@code program}'s custom geometry to {@code model}
     * when it is not already attached for this exact program instance, removing
     * any tree built for a previous program first. {@code vanillaParts} is the
     * render seat's resolved part table for the model; an entry whose vanilla
     * part does not resolve is skipped (the inert-reasons diagnostic already
     * names the missing part) without affecting the other entries.
     */
    static synchronized void ensureAttached(ModelBase model, CemProgram program,
            Map<String, WeakReference<ModelRenderer>> vanillaParts) {
        Attachment existing = ATTACHED.get(model);
        if (existing != null && existing.program() == program) {
            return;
        }
        if (existing != null) {
            detach(existing);
            ATTACHED.remove(model);
        }
        if (!program.changesGeometry()) {
            return;
        }
        List<WeakReference<ModelRenderer>> parents = new ArrayList<>();
        List<WeakReference<ModelRenderer>> roots = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        List<WeakReference<ModelRenderer>> renderers = new ArrayList<>();
        List<Replaced> replaced = new ArrayList<>();
        List<CemModelEntry> entries = program.models();
        for (int i = 0; i < entries.size(); i++) {
            CemModelEntry entry = entries.get(i);
            ModelRenderer vanilla = vanillaPart(entry, vanillaParts);
            if (vanilla == null) {
                continue;
            }
            boolean replaces = program.replacesVanillaPart(entry);
            if (replaces) {
                takeAway(vanilla, vanillaParts, replaced);
            }
            // A later replacement of the same part drops what this entry would add.
            if (!program.drawsAnyGeometry(entry, entry.customPart())
                    || replacedLater(program, entries, i, vanilla, vanillaParts)) {
                continue;
            }
            if (replaces && still(program, entry.customPart())) {
                bake(model, program, entry, entry.customPart(), vanilla.cubeList);
                continue;
            }
            ModelRenderer root = buildPart(model, program, entry, entry.customPart(),
                    slots, renderers);
            vanilla.addChild(root);
            parents.add(new WeakReference<>(vanilla));
            roots.add(new WeakReference<>(root));
        }
        int[] slotTable = new int[slots.size()];
        for (int i = 0; i < slots.size(); i++) {
            slotTable[i] = slots.get(i);
        }
        // Stored even when no entry resolved, so a missing vanilla part is not
        // rebuilt (and re-skipped) on every entity every frame.
        ATTACHED.put(model, new Attachment(new WeakReference<>(model), program, parents, roots,
                slotTable, renderers, replaced));
    }

    /**
     * Writes this frame's evaluated custom-part transforms onto the attached
     * renderers. Indexed loops over the cached table: no allocation in the
     * per-entity draw path.
     */
    static synchronized void applyTransforms(ModelBase model, CemProgram program,
            CemState state) {
        Attachment attachment = ATTACHED.get(model);
        if (attachment == null || attachment.program() != program) {
            return;
        }
        int[] slots = attachment.slots();
        List<WeakReference<ModelRenderer>> renderers = attachment.renderers();
        for (int i = 0; i < slots.length; i++) {
            ModelRenderer renderer = renderers.get(i).get();
            if (renderer == null) {
                continue;
            }
            int slot = slots[i];
            renderer.rotationPointX = state.get(slot, CemVariableType.TX);
            renderer.rotationPointY = state.get(slot, CemVariableType.TY);
            renderer.rotationPointZ = state.get(slot, CemVariableType.TZ);
            renderer.offsetX = state.get(slot, CemVariableType.OX);
            renderer.offsetY = state.get(slot, CemVariableType.OY);
            renderer.offsetZ = state.get(slot, CemVariableType.OZ);
            renderer.rotateAngleX = state.get(slot, CemVariableType.RX);
            renderer.rotateAngleY = state.get(slot, CemVariableType.RY);
            renderer.rotateAngleZ = state.get(slot, CemVariableType.RZ);
        }
    }

    /** Attached root count for {@code model}, for the contract tests. */
    static synchronized int attachedRootCount(ModelBase model) {
        Attachment attachment = ATTACHED.get(model);
        return attachment == null ? 0 : attachment.roots().size();
    }

    private static void detach(Attachment attachment) {
        // The ModelRenderer constructor registers every custom part in the
        // model's boxList; removing only the childModels roots would leave
        // the custom parts registered on the vanilla model forever.
        ModelBase model = attachment.model().get();
        if (model != null) {
            for (WeakReference<ModelRenderer> ref : attachment.renderers()) {
                ModelRenderer renderer = ref.get();
                if (renderer != null) {
                    model.boxList.remove(renderer);
                }
            }
        }
        List<WeakReference<ModelRenderer>> parents = attachment.parents();
        List<WeakReference<ModelRenderer>> roots = attachment.roots();
        for (int i = 0; i < roots.size(); i++) {
            ModelRenderer parent = parents.get(i).get();
            ModelRenderer root = roots.get(i).get();
            if (parent != null && root != null && parent.childModels != null) {
                parent.childModels.remove(root);
            }
        }
        // After the custom roots are gone, so the part's own children are what remains.
        for (Replaced replaced : attachment.replaced()) {
            giveBack(replaced);
        }
    }

    private static ModelRenderer vanillaPart(CemModelEntry entry,
            Map<String, WeakReference<ModelRenderer>> vanillaParts) {
        WeakReference<ModelRenderer> ref = vanillaParts.get(entry.vanillaPart());
        return ref == null ? null : ref.get();
    }

    /**
     * Whether an entry after {@code index} replaces {@code vanilla}. Compared by renderer,
     * not by name: adapters give one part several names ({@code leg_right},
     * {@code right_leg}).
     */
    private static boolean replacedLater(CemProgram program, List<CemModelEntry> entries,
            int index, ModelRenderer vanilla,
            Map<String, WeakReference<ModelRenderer>> vanillaParts) {
        for (int i = index + 1; i < entries.size(); i++) {
            if (program.replacesVanillaPart(entries.get(i))
                    && vanillaPart(entries.get(i), vanillaParts) == vanilla) {
                return true;
            }
        }
        return false;
    }

    private static void takeAway(ModelRenderer part,
            Map<String, WeakReference<ModelRenderer>> vanillaParts, List<Replaced> replaced) {
        for (Replaced earlier : replaced) {
            if (earlier.part().get() == part) {
                return;
            }
        }
        List<ModelBox> cubes = new ArrayList<>(part.cubeList);
        for (int i = 0; i < cubes.size(); i++) {
            part.cubeList.set(i, new HiddenBox(part, cubes.get(i)));
        }
        List<WeakReference<ModelRenderer>> hiddenChildren = new ArrayList<>();
        if (part.childModels != null) {
            for (ModelRenderer child : part.childModels) {
                if (!child.isHidden && !isAdapterPart(child, vanillaParts)) {
                    child.isHidden = true;
                    hiddenChildren.add(new WeakReference<>(child));
                }
            }
        }
        replaced.add(new Replaced(new WeakReference<>(part), cubes, hiddenChildren));
        recompile(part);
    }

    private static void giveBack(Replaced replaced) {
        for (WeakReference<ModelRenderer> ref : replaced.hiddenChildren()) {
            ModelRenderer child = ref.get();
            if (child != null) {
                child.isHidden = false;
            }
        }
        ModelRenderer part = replaced.part().get();
        if (part != null) {
            part.cubeList.clear();
            part.cubeList.addAll(replaced.cubes());
            recompile(part);
        }
    }

    private static boolean isAdapterPart(ModelRenderer renderer,
            Map<String, WeakReference<ModelRenderer>> vanillaParts) {
        for (WeakReference<ModelRenderer> ref : vanillaParts.values()) {
            if (ref.get() == renderer) {
                return true;
            }
        }
        return false;
    }

    /**
     * Makes {@code part} compile its cubes again on its next render. A part compiles its
     * display list once, on its first render, so changed cubes would otherwise never show
     * on a model that was drawn before the pack was switched on or off.
     */
    private static void recompile(ModelRenderer part) {
        try {
            if (COMPILED.getBoolean(part)) {
                int list = DISPLAY_LIST.getInt(part);
                if (list != 0) {
                    GLAllocation.deleteDisplayLists(list);
                }
                COMPILED.setBoolean(part, false);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("ModelRenderer display list reset failed", e);
        }
    }

    private static ModelRenderer buildPart(ModelBase model, CemProgram program,
            CemModelEntry entry, CemPart part, List<Integer> slots,
            List<WeakReference<ModelRenderer>> renderers) {
        ModelRenderer renderer = new ModelRenderer(model, part.id());
        renderer.textureWidth = part.textureWidth();
        renderer.textureHeight = part.textureHeight();
        slots.add(part.index());
        renderers.add(new WeakReference<>(renderer));
        addCubes(renderer, program, entry, part, renderer.cubeList);
        boolean replaces = program.replacesVanillaPart(entry);
        // A part draws its cubeList before its childModels, so a still submodel may
        // only bake into the cubeList while every submodel before it baked too.
        // Once an animated submodel sits in childModels, a later still one must stay
        // a child of its own or it would draw ahead of its authored place.
        boolean childDrawn = false;
        for (CemPart child : part.submodels()) {
            if (replaces && !childDrawn && still(program, child)) {
                bake(model, program, entry, child, renderer.cubeList);
            } else {
                renderer.addChild(buildPart(model, program, entry, child, slots, renderers));
                childDrawn = true;
            }
        }
        if (renderer.cubeList.isEmpty()) {
            // The constructor registers every part in boxList, which LayerArrow draws from
            // at random and then picks a cube: a cubeless transform node must not be there.
            model.boxList.remove(renderer);
        }
        return renderer;
    }

    /**
     * Whether nothing moves {@code part} or anything below it, so its transform is the
     * authored one for good. An offset is in blocks, not model units, and is left to the
     * renderer.
     */
    private static boolean still(CemProgram program, CemPart part) {
        if (program.animates(part.index())
                || part.offsetX() != 0.0f || part.offsetY() != 0.0f || part.offsetZ() != 0.0f) {
            return false;
        }
        for (CemPart child : part.submodels()) {
            if (!still(program, child)) {
                return false;
            }
        }
        return true;
    }

    /** Adds the cubes of {@code part} and all below it to {@code out}, placed by its transform. */
    private static void bake(ModelBase model, CemProgram program, CemModelEntry entry,
            CemPart part, List<ModelBox> out) {
        // The cubes take their sheet size from a renderer of the part's own.
        ModelRenderer sheet = new ModelRenderer(model, part.id());
        model.boxList.remove(sheet);
        sheet.textureWidth = part.textureWidth();
        sheet.textureHeight = part.textureHeight();
        List<ModelBox> cubes = new ArrayList<>();
        addCubes(sheet, program, entry, part, cubes);
        for (CemPart child : part.submodels()) {
            bake(model, program, entry, child, cubes);
        }
        if (part.translateX() != 0.0f || part.translateY() != 0.0f || part.translateZ() != 0.0f
                || part.rotateX() != 0.0f || part.rotateY() != 0.0f || part.rotateZ() != 0.0f) {
            for (ModelBox cube : cubes) {
                place(cube, part);
            }
        }
        out.addAll(cubes);
    }

    /** Moves a cube by a part's transform in {@link ModelRenderer}'s order: x, y, z turn, shift. */
    private static void place(ModelBox cube, CemPart part) {
        double[] low = new double[3];
        double[] high = new double[3];
        Arrays.fill(low, Double.POSITIVE_INFINITY);
        Arrays.fill(high, Double.NEGATIVE_INFINITY);
        for (TexturedQuad quad : quadsOf(cube)) {
            PositionTextureVertex[] vertices = quad.vertexPositions;
            for (int i = 0; i < vertices.length; i++) {
                Vec3d at = placed(vertices[i].vector3D, part);
                vertices[i] = new PositionTextureVertex(at,
                        vertices[i].texturePositionX, vertices[i].texturePositionY);
                double[] axes = {at.x, at.y, at.z};
                for (int axis = 0; axis < 3; axis++) {
                    low[axis] = Math.min(low[axis], axes[axis]);
                    high[axis] = Math.max(high[axis], axes[axis]);
                }
            }
        }
        // The public corners follow, for consumers that read a cube's extents.
        Field[] fields = posFields();
        try {
            for (int axis = 0; axis < 3; axis++) {
                fields[axis].setFloat(cube, clampToFloat(low[axis]));
                fields[axis + 3].setFloat(cube, clampToFloat(high[axis]));
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("ModelBox position metadata write failed", e);
        }
    }

    private static Vec3d placed(Vec3d at, CemPart part) {
        double sin = Math.sin(part.rotateX());
        double cos = Math.cos(part.rotateX());
        double x = at.x;
        double y = at.y * cos - at.z * sin;
        double z = at.y * sin + at.z * cos;
        sin = Math.sin(part.rotateY());
        cos = Math.cos(part.rotateY());
        double turned = x * cos + z * sin;
        z = z * cos - x * sin;
        x = turned;
        sin = Math.sin(part.rotateZ());
        cos = Math.cos(part.rotateZ());
        turned = x * cos - y * sin;
        y = x * sin + y * cos;
        return new Vec3d(turned + part.translateX(), y + part.translateY(), z + part.translateZ());
    }

    private static void addCubes(ModelRenderer renderer, CemProgram program,
            CemModelEntry entry, CemPart part, List<ModelBox> out) {
        if (!program.drawsCustomGeometry(entry, part)) {
            return;
        }
        for (CemBox box : part.boxes()) {
            out.add(boxCube(renderer, part, box));
        }
        for (CemSprite sprite : part.sprites()) {
            out.add(spriteCube(renderer, part, sprite));
        }
    }

    private static ModelBox boxCube(ModelRenderer renderer, CemPart part, CemBox box) {
        if (!box.perFaceUv()) {
            ModelBox cube = new ModelBox(renderer, box.textureOffsetU(), box.textureOffsetV(),
                    box.x(), box.y(), box.z(),
                    (int) box.width(), (int) box.height(), (int) box.depth(),
                    box.sizeAdd(), box.mirrorU());
            if (box.mirrorV()) {
                flipTextureV(cube);
            }
            return cube;
        }
        CemBox.FaceUvs faces = box.faceUvs();
        float[][] rects = new float[6][];
        rects[FACE_NORTH] = rect(faces.north());
        rects[FACE_SOUTH] = rect(faces.south());
        rects[FACE_EAST] = rect(faces.east());
        rects[FACE_WEST] = rect(faces.west());
        rects[FACE_UP] = turned(faces.up());
        rects[FACE_DOWN] = turned(faces.down());
        return rebuiltCube(renderer, part, box.x(), box.y(), box.z(),
                box.width(), box.height(), box.depth(), box.sizeAdd(),
                box.mirrorU(), box.mirrorV(), rects);
    }

    private static ModelBox spriteCube(ModelRenderer renderer, CemPart part, CemSprite sprite) {
        float u = sprite.textureOffsetU();
        float v = sprite.textureOffsetV();
        float w = sprite.width();
        float h = sprite.height();
        // The authored rectangle is the image: front whole, back flipped,
        // sides the one-pixel edge strips (image left column on the entity's
        // right face, where it appears when the front is viewed).
        float[][] rects = new float[6][];
        rects[FACE_NORTH] = new float[] {u, v, u + w, v + h};
        rects[FACE_SOUTH] = new float[] {u + w, v, u, v + h};
        rects[FACE_EAST] = new float[] {u, v, u + 1.0f, v + h};
        rects[FACE_WEST] = new float[] {u + w - 1.0f, v, u + w, v + h};
        rects[FACE_UP] = new float[] {u, v, u + w, v + 1.0f};
        rects[FACE_DOWN] = new float[] {u, v + h - 1.0f, u + w, v + h};
        float depth = Math.max(1.0f, sprite.depth());
        return rebuiltCube(renderer, part, sprite.x(), sprite.y(), sprite.z(),
                w, h, depth, sprite.sizeAdd(), part.mirrorU(), part.mirrorV(), rects);
    }

    /**
     * An up or down face's rectangle with its corners exchanged. The format authors those
     * two faces seen from the opposite end to the game's own quad order: a pack's
     * {@code uvUp [16, 8, 8, 0]} and {@code uvDown [24, 0, 16, 8]} are the top and bottom
     * of a vanilla 8x8x8 head box, whose quads run (8, 0)-(16, 8) and (16, 8)-(24, 0).
     * Taken as written, both faces come out half a turn round.
     */
    private static float[] turned(CemBox.FaceUv face) {
        return face == null ? null : new float[] {face.u2(), face.v2(), face.u1(), face.v1()};
    }

    private static float[] rect(CemBox.FaceUv face) {
        return face == null ? null : new float[] {face.u1(), face.v1(), face.u2(), face.v2()};
    }

    // Model-space faces, matching the cem_part aliases: north is the front
    // (-z), south the back (+z), east the entity's right (-x), west its left
    // (+x), up the top (-y, model y grows downward), down the bottom (+y).
    private static final int FACE_NORTH = 0;
    private static final int FACE_SOUTH = 1;
    private static final int FACE_EAST = 2;
    private static final int FACE_WEST = 3;
    private static final int FACE_UP = 4;
    private static final int FACE_DOWN = 5;

    /**
     * A cube with authored per-face UV rectangles: starts from a vanilla
     * {@link ModelBox} so quad order, winding and UV corner assignment are the
     * game's own, identifies each quad's face by its plane, remaps the corner
     * coordinates onto the spatial extents (authored endpoints expanded by
     * sizeAdd, the vanilla constructor takes integer dimensions only),
     * reassigns the face rectangle, and restores the public corner metadata.
     * A {@code null} rectangle collapses the face to zero area: authored as not
     * drawn.
     */
    private static ModelBox rebuiltCube(ModelRenderer renderer, CemPart part,
            float x, float y, float z, float width, float height, float depth,
            float sizeAdd, boolean mirrorU, boolean mirrorV, float[][] rects) {
        // Target spatial interval per axis: sort the authored endpoints first
        // (a negative dimension spans from origin + dimension up to origin),
        // then expand each side outward by sizeAdd (min - sizeAdd, max +
        // sizeAdd), so expansion always moves outward no matter which sign the
        // dimension has. A negative sizeAdd contracts symmetrically; past zero
        // the sorted interval re-expands around the same midpoint, and a true
        // zero span stays flat on that plane.
        double[] xBounds = spatialBounds(x, width, sizeAdd);
        double[] yBounds = spatialBounds(y, height, sizeAdd);
        double[] zBounds = spatialBounds(z, depth, sizeAdd);
        double minX = xBounds[0];
        double maxX = xBounds[1];
        double minY = yBounds[0];
        double maxY = yBounds[1];
        double minZ = zBounds[0];
        double maxZ = zBounds[1];
        // ModelBox only accepts integer dimensions and float origin, so anchor
        // the base cube at the origin with a unit span on every axis: its
        // corners stay exactly 0 and 1, face identification is exact, and a
        // huge sizeAdd (whose float span would saturate the int cast and whose
        // large origin would round the base far side back onto it) cannot
        // erase the authored extent when remapped onto the target interval.
        ModelBox cube = new ModelBox(renderer, 0, 0, 0.0f, 0.0f, 0.0f,
                1, 1, 1, 0.0f, false);
        TexturedQuad[] quads = quadsOf(cube);
        for (int i = 0; i < quads.length; i++) {
            PositionTextureVertex[] vertices = quads[i].vertexPositions;
            int face = faceOf(vertices);
            PositionTextureVertex[] rebuilt = new PositionTextureVertex[vertices.length];
            for (int j = 0; j < vertices.length; j++) {
                double vx = vertices[j].vector3D.x;
                double vy = vertices[j].vector3D.y;
                double vz = vertices[j].vector3D.z;
                rebuilt[j] = new PositionTextureVertex(new Vec3d(
                        remap(vx, minX, maxX),
                        remap(vy, minY, maxY),
                        remap(vz, minZ, maxZ)),
                        0.0f, 0.0f);
            }
            float[] rect = face < 0 ? null : rects[face];
            if (rect == null) {
                // Not authored: collapse onto the first corner, zero area.
                for (int j = 1; j < rebuilt.length; j++) {
                    rebuilt[j] = rebuilt[0];
                }
                quads[i] = new TexturedQuad(rebuilt, 0, 0, 0, 0,
                        part.textureWidth(), part.textureHeight());
            } else {
                float u1 = mirrorU ? rect[2] : rect[0];
                float u2 = mirrorU ? rect[0] : rect[2];
                float v1 = mirrorV ? rect[3] : rect[1];
                float v2 = mirrorV ? rect[1] : rect[3];
                // The vanilla constructor takes an integer rectangle, but the
                // authored rectangle is float; build with a zero rectangle and
                // assign the exact corners in the vanilla order (u2,v1),
                // (u1,v1), (u1,v2), (u2,v2) so fractional UVs survive.
                TexturedQuad quad = new TexturedQuad(rebuilt, 0, 0, 0, 0,
                        part.textureWidth(), part.textureHeight());
                PositionTextureVertex[] corners = quad.vertexPositions;
                corners[0] = corners[0].setTexturePosition(
                        u2 / part.textureWidth(), v1 / part.textureHeight());
                corners[1] = corners[1].setTexturePosition(
                        u1 / part.textureWidth(), v1 / part.textureHeight());
                corners[2] = corners[2].setTexturePosition(
                        u1 / part.textureWidth(), v2 / part.textureHeight());
                corners[3] = corners[3].setTexturePosition(
                        u2 / part.textureWidth(), v2 / part.textureHeight());
                quads[i] = quad;
            }
        }
        // The constructor's public corner metadata comes from the base cube;
        // restore the authored extents (before sizeAdd, as vanilla records
        // them) when the target still contains them, and the actual drawn
        // spatial bounds when sizeAdd contracted or collapsed the axis, so
        // ModelBox consumers such as LayerArrow sample inside the drawn quads.
        setAuthoredPos(cube, x, width, minX, maxX, y, height, minY, maxY,
                z, depth, minZ, maxZ);
        return cube;
    }

    /**
     * Target spatial interval for one axis, in double so large finite
     * sizeAdd cannot overflow a float span or lose a sub-unit authored
     * extent: sort the authored endpoints {@code origin} and
     * {@code origin + dimension}, then expand the low side by
     * {@code -sizeAdd} and the high side by {@code +sizeAdd}. If a negative
     * sizeAdd shrinks past the midpoint, swap the endpoints so the result is
     * always a sorted (possibly degenerate) interval.
     */
    private static double[] spatialBounds(float origin, float dimension, float sizeAdd) {
        double a = origin;
        double b = a + dimension;
        double low = Math.min(a, b) - sizeAdd;
        double high = Math.max(a, b) + sizeAdd;
        return low <= high ? new double[] {low, high} : new double[] {high, low};
    }

    /**
     * Which model-space face a base-cube quad lies on, by its constant plane,
     * or -1. The base cube spans 0..1 on every axis, so the low plane (0) is
     * EAST/UP/NORTH and the high plane (1) is WEST/DOWN/SOUTH; the per-axis
     * constancy checks keep any malformed quad from being mistaken for a face.
     */
    private static int faceOf(PositionTextureVertex[] vertices) {
        double x0 = vertices[0].vector3D.x;
        double y0 = vertices[0].vector3D.y;
        double z0 = vertices[0].vector3D.z;
        boolean constX = true;
        boolean constY = true;
        boolean constZ = true;
        for (PositionTextureVertex vertex : vertices) {
            constX &= vertex.vector3D.x == x0;
            constY &= vertex.vector3D.y == y0;
            constZ &= vertex.vector3D.z == z0;
        }
        if (constZ && !constX && !constY) {
            return z0 < 0.5 ? FACE_NORTH : FACE_SOUTH;
        }
        if (constX && !constY && !constZ) {
            return x0 < 0.5 ? FACE_EAST : FACE_WEST;
        }
        if (constY && !constX && !constZ) {
            return y0 < 0.5 ? FACE_UP : FACE_DOWN;
        }
        return -1;
    }

    /**
     * Snaps a base-cube coordinate from the unit base interval onto the target
     * spatial interval: base low (0) maps to {@code toMin} and base high (1)
     * to {@code toMax}. A degenerate target maps every corner to that plane.
     */
    private static double remap(double value, double toMin, double toMax) {
        return value < 0.5 ? toMin : toMax;
    }

    /** Mirrors every quad's V within its own rectangle (mirrorTexture "v"). */
    private static void flipTextureV(ModelBox cube) {
        for (TexturedQuad quad : quadsOf(cube)) {
            PositionTextureVertex[] vertices = quad.vertexPositions;
            float minV = Float.POSITIVE_INFINITY;
            float maxV = Float.NEGATIVE_INFINITY;
            for (PositionTextureVertex vertex : vertices) {
                minV = Math.min(minV, vertex.texturePositionY);
                maxV = Math.max(maxV, vertex.texturePositionY);
            }
            for (int i = 0; i < vertices.length; i++) {
                vertices[i] = vertices[i].setTexturePosition(vertices[i].texturePositionX,
                        minV + maxV - vertices[i].texturePositionY);
            }
        }
    }

    private static volatile Field quadListField;

    private static volatile Field[] posFields;

    private static TexturedQuad[] quadsOf(ModelBox box) {
        Field field = quadListField;
        if (field == null) {
            field = resolveQuadListField();
            quadListField = field;
        }
        try {
            return (TexturedQuad[]) field.get(box);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("ModelBox.quadList read failed", e);
        }
    }

    private static Field resolveQuadListField() {
        return resolveField("quadList", "field_78254_i");
    }

    /**
     * Writes a rebuilt cube's public corner metadata. When the target spatial
     * interval still contains the authored endpoints, writes the authored
     * float extents (pos1 at origin, pos2 at origin + dimension, so a negative
     * dimension keeps its signed order, matching vanilla's fields which record
     * the box before sizeAdd). When sizeAdd contracted or collapsed an axis so
     * the authored endpoints fall outside the drawn quads, writes the actual
     * target interval instead so ModelBox consumers such as LayerArrow stay
     * inside the drawn geometry. The fields are final, so they are written
     * through the accessible fields the same way {@code quadList} is reached
     * above; production SRG names are tried after the dev names.
     */
    private static void setAuthoredPos(ModelBox cube,
            float x, float width, double minX, double maxX,
            float y, float height, double minY, double maxY,
            float z, float depth, double minZ, double maxZ) {
        Field[] fields = posFields();
        try {
            // Order matches resolvePosFields: posX1, posY1, posZ1, posX2, posY2, posZ2.
            setAxisPos(cube, fields[0], fields[3], x, width, minX, maxX);
            setAxisPos(cube, fields[1], fields[4], y, height, minY, maxY);
            setAxisPos(cube, fields[2], fields[5], z, depth, minZ, maxZ);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("ModelBox position metadata write failed", e);
        }
    }

    private static void setAxisPos(ModelBox cube, Field pos1, Field pos2,
            float origin, float dimension, double targetMin, double targetMax)
            throws IllegalAccessException {
        double authoredEnd = (double) origin + dimension;
        double authoredMin = Math.min(origin, authoredEnd);
        double authoredMax = Math.max(origin, authoredEnd);
        float authoredP2 = origin + dimension;
        if (Float.isFinite(authoredP2)
                && authoredMin >= targetMin && authoredMax <= targetMax) {
            pos1.setFloat(cube, origin);
            pos2.setFloat(cube, authoredP2);
            return;
        }
        pos1.setFloat(cube, clampToFloat(targetMin));
        pos2.setFloat(cube, clampToFloat(targetMax));
    }

    private static float clampToFloat(double value) {
        if (value > Float.MAX_VALUE) {
            return Float.MAX_VALUE;
        }
        if (value < -Float.MAX_VALUE) {
            return -Float.MAX_VALUE;
        }
        return (float) value;
    }

    private static Field[] posFields() {
        Field[] fields = posFields;
        if (fields == null) {
            fields = resolvePosFields();
            posFields = fields;
        }
        return fields;
    }

    private static Field[] resolvePosFields() {
        Field[] fields = new Field[6];
        fields[0] = resolveField("posX1", "field_78252_a");
        fields[1] = resolveField("posY1", "field_78250_b");
        fields[2] = resolveField("posZ1", "field_78251_c");
        fields[3] = resolveField("posX2", "field_78248_d");
        fields[4] = resolveField("posY2", "field_78249_e");
        fields[5] = resolveField("posZ2", "field_78246_f");
        return fields;
    }

    private static Field resolveField(String... names) {
        return resolveField(ModelBox.class, names);
    }

    private static Field resolveField(Class<?> owner, String... names) {
        for (String name : names) {
            try {
                Field field = owner.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Try the next name form (dev MCP name, then production SRG name),
                // as the static block-entity harvest already does for this field.
            }
        }
        throw new IllegalStateException(
                owner.getSimpleName() + "." + names[0] + " not found under any known name");
    }
}
