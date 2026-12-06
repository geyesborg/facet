/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rustvulkan.mixin.BakedModelWrapperAccessor;
import com.rustvulkan.mixin.ModelManagerAccessor;
import com.rustvulkan.mixin.PerspectiveMapWrapperAccessor;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.IRegistry;
import net.minecraftforge.client.model.BakedItemModel;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.PerspectiveMapWrapper;

/** Baked models export once per ({@code IBakedModel}, {@code IBlockState})
 * pair — quads split into tint groups, one flat model node each, so a pose
 * shows one group's mesh under the per-stack {@code ItemColors} or per-state
 * {@code BlockColors} tint. ItemOverrideList variants arrive as their own
 * baked models, so bows/clocks/modded overrides register separately for
 * free; multipart block models key on the state they resolved.
 *
 * JSON-derived item models (every {@code SimpleBakedModel} whose registry
 * key resolves to a bakeable {@code models/item/….json} chain) skip the
 * quad conversion entirely: Rust bakes the file itself into the same
 * (tint, mesh) layout from the asset roots ({@code TAG_MODEL_FILE}). */
final class ItemModels {
    private static FeedBuffer feed;
    private static final Map<Key, Registered> MODELS = new java.util.HashMap<>();
    private static final Map<Key, Boolean> UNSUPPORTED = new java.util.HashMap<>();
    /** {@code IBakedModel -> Optional<assets path>} — negative results cached
     * too; rebuilt when models re-register after a resource reload. */
    private static final Map<IBakedModel, Optional<String>> FILE_PATHS = new IdentityHashMap<>();

    private record Key(IBakedModel model, IBlockState state) {
    }

    /** Model id, the tint index each flat node carries (-1 = untinted) and
     * each node's retained mesh. */
    record Registered(int id, int[] tints, int[] meshes) {
    }

    private ItemModels() {
    }

    static void attach(FeedBuffer target) {
        feed = target;
    }

    static void reset() {
        MODELS.clear();
        UNSUPPORTED.clear();
        FILE_PATHS.clear();
    }

    static Registered register(IBakedModel model, IBlockState state) {
        Key key = new Key(model, state);
        if (feed == null || model == null || UNSUPPORTED.containsKey(key)) {
            return null;
        }
        Registered registered = MODELS.get(key);
        if (registered != null) {
            return registered;
        }
        List<BakedQuad> quads = new ArrayList<>();
        try {
            // Every side, state or not — RenderItem.renderModel does the same;
            // block models keep almost all faces under their cullface side.
            quads.addAll(model.getQuads(state, null, 0L));
            for (EnumFacing side : EnumFacing.values()) {
                quads.addAll(model.getQuads(state, side, 0L));
            }
        } catch (RuntimeException unsupported) {
            RustVulkanMod.LOGGER.warn("Baked model quad enumeration failed for {} state {}: {}",
                    model.getClass().getName(), state, unsupported.getMessage());
            UNSUPPORTED.put(key, true);
            return null;
        }
        if (quads.isEmpty() || quads.size() > 65536) {
            UNSUPPORTED.put(key, true);
            return null;
        }
        // JSON-derived item models: Rust bakes the file itself — the quad
        // enumeration above stays only to harvest the tint set and gate
        // degenerate models; no vertexData decode, no mesh records.
        String file = state == null ? filePathFor(model) : null;
        Set<Integer> groupSet = null;
        if (file != null) {
            groupSet = new LinkedHashSet<>();
            for (BakedQuad quad : quads) {
                groupSet.add(quad.getTintIndex());
            }
            // Wire bound — the decoder drops over-long records, which would
            // leave the flat def's meshes permanently empty; the quad export
            // has no such limit.
            if (groupSet.size() > 64) {
                file = null;
            }
        }
        int[] meshes;
        int[] tints;
        // The in-process renderer always needs the converted quads; the
        // wire keeps the file path whenever Rust can bake it.
        Map<Integer, List<float[]>> groups = new LinkedHashMap<>();
        try {
            for (BakedQuad quad : quads) {
                float[] converted = convert(quad);
                if (converted == null) {
                    if (file == null) {
                        RustVulkanMod.LOGGER.warn("Unconvertible baked quad in {} state {}", model.getClass().getName(), state);
                        UNSUPPORTED.put(key, true);
                        return null;
                    }
                } else {
                    groups.computeIfAbsent(quad.getTintIndex(), ignored -> new ArrayList<>()).add(converted);
                }
            }
            if (file != null) {
                tints = new int[groupSet.size()];
                meshes = new int[groupSet.size()];
                int i = 0;
                for (int tint : groupSet) {
                    tints[i] = tint;
                    meshes[i] = EntityCapture.reserveMesh();
                    i++;
                }
                writeModelFile(feed, file, tints, meshes);
            } else {
                meshes = new int[groups.size()];
                tints = new int[groups.size()];
                int i = 0;
                for (Map.Entry<Integer, List<float[]>> group : groups.entrySet()) {
                    tints[i] = group.getKey();
                    meshes[i] = EntityCapture.reserveMesh();
                    EntityModels.writeMesh(feed, meshes[i], group.getValue());
                    i++;
                }
            }
            registered = new Registered(EntityModels.reserveModel(), tints, meshes);
            EntityModels.writeFlatDefinition(feed, registered.id(), meshes);
        } catch (IllegalArgumentException | IllegalStateException unsupported) {
            RustVulkanMod.LOGGER.warn("Flat model export rejected for {} state {}: {}",
                    model.getClass().getName(), state, unsupported.getMessage());
            UNSUPPORTED.put(key, true);
            return null;
        }
        MODELS.put(key, registered);
        JavaEntities.itemRegistered(registered.id(), tints, groups);
        RustVulkanMod.LOGGER.debug("Exported flat model {} ({} tint groups) for {} state {}",
                registered.id(), tints.length, model.getClass().getSimpleName(), state);
        return registered;
    }

    /** The `assets/…/models/item/….json` path Rust should bake for this model,
     * or null to keep the Java quad export — requires a {@code SimpleBakedModel}
     * (what JSON loaders produce), an atlas layout Rust can map UVs through,
     * a registry MRL, and a parent chain that ends at elements or
     * {@code builtin/generated} (not {@code builtin/entity}). */
    private static String filePathFor(IBakedModel model) {
        Optional<String> cached = FILE_PATHS.get(model);
        if (cached != null) {
            return cached.orElse(null);
        }
        // Readiness isn't a bakeability verdict — a model seen before the
        // layout lands retries next use instead of sticking on the quad path.
        if (!EntityTextures.atlasLayoutReady) {
            return null;
        }
        String path = locateFile(model);
        FILE_PATHS.put(model, Optional.ofNullable(path));
        return path;
    }

    private static String locateFile(IBakedModel model) {
        // Unwrap Forge's model wrappers: under Forge every item model arrives
        // wrapped — element models as a PerspectiveMapWrapper subclass over
        // SimpleBakedModel, generated items as BakedItemModel (possibly under
        // BakedGuiItemModel). getQuads delegates to the wrapped instance, so
        // the innermost model is the geometry — and the registry key holder.
        IBakedModel inner = unwrapModel(model);
        // Exact classes, or a SimpleBakedModel subclass that keeps inherited
        // getQuads AND matches the JSON's face count — a subclass that injects
        // or replaces quads beyond what the JSON describes stays on the quad
        // path. BakedItemModel subclasses (e.g. BakedDynBucket) can't be
        // count-verified (generated quads are pixel-dependent) -> exact only.
        // Forge bakes `builtin/generated` chains to BakedItemModel
        // (ItemLayerModel) and element models to SimpleBakedModel.
        Class<?> cls = inner.getClass();
        if (cls != SimpleBakedModel.class && cls != BakedItemModel.class) {
            if (!(inner instanceof SimpleBakedModel)
                    || overridesGetQuads(cls, SimpleBakedModel.class)) {
                return null;
            }
            model = inner;
            Minecraft mcCheck = Minecraft.getMinecraft();
            IRegistry<ModelResourceLocation, IBakedModel> regCheck =
                    ((ModelManagerAccessor) mcCheck.getRenderItem().getItemModelMesher().getModelManager()).rvModelRegistry();
            ModelResourceLocation m = null;
            for (ModelResourceLocation mrl : regCheck.getKeys()) {
                if (regCheck.getObject(mrl) == model && "inventory".equals(mrl.getVariant())) {
                    m = mrl;
                    break;
                }
            }
            if (m == null
                    || chainFaceCount(m.getNamespace(), "item/" + m.getPath()) != totalQuads(model, null)) {
                return null;
            }
        }
        model = inner;
        Minecraft mc = Minecraft.getMinecraft();
        IRegistry<ModelResourceLocation, IBakedModel> registry =
                ((ModelManagerAccessor) mc.getRenderItem().getItemModelMesher().getModelManager()).rvModelRegistry();
        // #inventory MRLs map canonically onto models/item/<path>.json; other
        // variants resolve through blockstates/<path>.json the same way block
        // states do. The model instance identifies its own key — the first
        // match is the variant it was baked from.
        ModelResourceLocation inventory = null, any = null;
        for (ModelResourceLocation mrl : registry.getKeys()) {
            if (registry.getObject(mrl) == model) {
                if (any == null) {
                    any = mrl;
                }
                if ("inventory".equals(mrl.getVariant())) {
                    inventory = mrl;
                    break;
                }
            }
        }
        ModelResourceLocation found = inventory != null ? inventory : any;
        if (found == null) {
            return null;
        }
        String path = "inventory".equals(found.getVariant())
                ? walkChain(found.getNamespace(), "item/" + found.getPath())
                : StateTable.blockstateItemFile(found);
        return validModelPath(path) ? path : null;
    }

    /** {@code getQuads(state, side, 0)} over general + all six sides, -1 on failure. */
    static int totalQuads(IBakedModel model, IBlockState state) {
        int total = 0;
        for (EnumFacing side : new EnumFacing[]{
                null, EnumFacing.DOWN, EnumFacing.UP, EnumFacing.NORTH,
                EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST }) {
            try {
                total += model.getQuads(state, side, 0L).size();
            } catch (RuntimeException e) {
                return -1;
            }
        }
        return total;
    }

    /** Whether {@code cls} overrides {@code getQuads(state, side, rand)}
     * between itself and {@code base} (exclusive) — a subclass that does can
     * inject/replace quads beyond what its source JSON describes. */
    static boolean overridesGetQuads(Class<?> cls, Class<?> base) {
        for (Class<?> c = cls; c != null && c != base; c = c.getSuperclass()) {
            try {
                c.getDeclaredMethod("getQuads", IBlockState.class, EnumFacing.class, long.class);
                return true;
            } catch (NoSuchMethodException ignored) {
                // keep looking up the hierarchy
            }
        }
        return false;
    }

    /** Face count of the model chain's elements (first non-empty model
     * leaf→root, matching vanilla's elements lookup) — used to verify a
     * non-exact-class model really baked only JSON geometry. */
    static int chainFaceCount(String domain, String rel) {
        Set<String> seen = new java.util.HashSet<>();
        String cur = domain + ":" + rel;
        for (int i = 0; i < 32; i++) {
            if (cur.startsWith("builtin/") || !seen.add(cur)) {
                return -1;
            }
            int colon = cur.indexOf(':');
            String ns = colon < 0 ? "minecraft" : cur.substring(0, colon);
            String path = colon < 0 ? cur : cur.substring(colon + 1);
            JsonObject json = modelJson(ns, "models/" + path + ".json");
            if (json == null || json.has("loader") || json.has("custom") || json.has("customData")) {
                return -1;
            }
            JsonElement elements = json.get("elements");
            if (elements != null && elements.isJsonArray() && elements.getAsJsonArray().size() > 0) {
                int faces = 0;
                for (JsonElement el : elements.getAsJsonArray()) {
                    JsonElement f = el.isJsonObject() ? el.getAsJsonObject().get("faces") : null;
                    if (f != null && f.isJsonObject()) {
                        faces += f.getAsJsonObject().entrySet().size();
                    }
                }
                return faces;
            }
            JsonElement parent = json.get("parent");
            if (parent == null || !parent.isJsonPrimitive() || !parent.getAsJsonPrimitive().isString()) {
                return -1;
            }
            cur = parent.getAsString();
        }
        return -1;
    }

    /** Strips Forge's {@link BakedModelWrapper}/{@link PerspectiveMapWrapper}
     * chain, returning the innermost model. */
    static IBakedModel unwrapModel(IBakedModel model) {
        IBakedModel inner = model;
        for (int i = 0; i < 4; i++) {
            if (inner instanceof BakedModelWrapper) {
                inner = ((BakedModelWrapperAccessor) inner).rvOriginalModel();
            } else if (inner instanceof PerspectiveMapWrapper) {
                inner = ((PerspectiveMapWrapperAccessor) inner).rvParent();
            } else {
                break;
            }
        }
        return inner;
    }

    /** Walks `parent` refs from {@code assets/<domain>/models/<rel>.json}:
     * bakeable iff the chain ends at {@code builtin/generated} or a model
     * that (transitively) has elements; null for missing files, cycles, or
     * {@code builtin/} terminals we can't produce (entity). Returns the
     * ORIGINAL file's asset path for the wire. */
    static String walkChain(String domain, String rel) {
        String first = "assets/" + domain + "/models/" + rel + ".json";
        Set<String> seen = new java.util.HashSet<>();
        String cur = domain + ":" + rel;
        // Vanilla's ModelBlock.func_178298_a takes elements from the first
        // non-empty model leaf->root — any model in the chain may supply them.
        boolean anyElements = false;
        for (int i = 0; i < 32; i++) {
            if ("builtin/generated".equals(cur)) {
                return first;
            }
            if (cur.startsWith("builtin/") || !seen.add(cur)) {
                return null;
            }
            int colon = cur.indexOf(':');
            String ns = colon < 0 ? "minecraft" : cur.substring(0, colon);
            String path = colon < 0 ? cur : cur.substring(colon + 1);
            JsonObject json = modelJson(ns, "models/" + path + ".json");
            if (json == null) {
                return null;
            }
            // Forge reads `loader`/`custom`/`customData` out of the model file
            // (IModelCustomData.process — TRSR transforms, custom loaders) and
            // can bake geometry the elements list doesn't describe.
            if (json.has("loader") || json.has("custom") || json.has("customData")) {
                return null;
            }
            if (json.has("elements")) {
                anyElements = true;
            }
            com.google.gson.JsonElement parent = json.get("parent");
            if (parent == null || !parent.isJsonPrimitive() || !parent.getAsJsonPrimitive().isString()) {
                return anyElements ? first : null;
            }
            cur = parent.getAsString();
        }
        return null;
    }

    /** Same shape Rust's `valid_asset_path` enforces on the wire — an MRL path
     * may legally contain `.`/`..` components that would get the record
     * dropped at decode (invisible model), so refuse those up front. */
    static boolean validModelPath(String path) {
        if (path == null || !path.startsWith("assets/")) {
            return false;
        }
        if (path.indexOf('\\') >= 0 || path.indexOf(':') >= 0 || path.indexOf('\0') >= 0) {
            return false;
        }
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }
        return true;
    }

    static JsonObject modelJson(String namespace, String path) {
        ResourceLocation location = new ResourceLocation(namespace, path);
        try (InputStreamReader reader = new InputStreamReader(
                Minecraft.getMinecraft().getResourceManager().getResource(location).getInputStream(), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        } catch (Exception missing) {
            return null;
        }
    }

    /** {@code u32 n, n x [i32 tint, u32 mesh], string path} — the file record
     * Rust bakes into the Java-allocated mesh ids. */
    private static void writeModelFile(FeedBuffer target, String path, int[] tints, int[] meshes) {
        RustVulkanMod.ensureAssetFile(path);
        byte[] bytes = path.getBytes(StandardCharsets.UTF_8);
        target.begin(FeedBuffer.TAG_MODEL_FILE, 12L + tints.length * 8L + bytes.length).putInt(tints.length);
        for (int i = 0; i < tints.length; i++) {
            target.putInt(tints[i]).putInt(meshes[i]);
        }
        target.putString(bytes);
    }

    /** {@code BakedQuad.vertexData} holds 7 ints per vertex — position float
     * bits, packed colour, uv float bits, packed normal byte3 — decoded into
     * the shared position3/uv2/normal3 stride-32 layout. */
    static float[] convert(BakedQuad quad) {
        int[] data = quad.getVertexData();
        if (data == null || data.length < 28) {
            return null;
        }
        float[] out = new float[32];
        for (int vertex = 0; vertex < 4; vertex++) {
            int base = vertex * 7, target = vertex * 8;
            out[target] = Float.intBitsToFloat(data[base]);
            out[target + 1] = Float.intBitsToFloat(data[base + 1]);
            out[target + 2] = Float.intBitsToFloat(data[base + 2]);
            out[target + 3] = Float.intBitsToFloat(data[base + 4]);
            out[target + 4] = Float.intBitsToFloat(data[base + 5]);
            int packed = data[base + 6];
            out[target + 5] = ((byte) (packed & 0xFF)) / 127.0F;
            out[target + 6] = ((byte) ((packed >> 8) & 0xFF)) / 127.0F;
            out[target + 7] = ((byte) ((packed >> 16) & 0xFF)) / 127.0F;
        }
        for (float value : out) {
            if (!Float.isFinite(value)) {
                return null;
            }
        }
        return out;
    }
}
