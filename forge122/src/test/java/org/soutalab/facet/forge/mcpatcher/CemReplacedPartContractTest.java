package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelWitch;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.cem.CemModelParser;

/**
 * Replaced vanilla parts (issue #2767 phase 2): an {@code attach=false} entry takes the
 * part's own cubes away and its tree stands in for them, everything the entry does not name
 * stays, and detaching gives the vanilla model back exactly.
 */
class CemReplacedPartContractTest {

    /** The shape of a villager pack: head with a brim, joined arms, no sheet of its own. */
    private static final String VILLAGER = """
            { "textureSize": [64, 64],
              "models": [
                { "part": "head", "id": "new_head",
                  "boxes": [ { "coordinates": [-4, -8, -4, 8, 8, 8],
                               "uvNorth": [8, 8, 16, 16], "uvEast": [0, 8, 8, 16],
                               "uvSouth": [24, 8, 32, 16], "uvWest": [16, 8, 24, 16],
                               "uvUp": [16, 8, 8, 0], "uvDown": [24, 0, 16, 8] } ],
                  "submodels": [ { "id": "brim", "rotate": [90, 0, 0],
                      "boxes": [ { "coordinates": [-8, -8, 5, 16, 16, 0],
                                   "uvNorth": [31, 48, 47, 64] } ] } ] },
                { "part": "arms", "id": "new_arms",
                  "boxes": [ { "coordinates": [-4.2, 2, -1.2, 8.4, 4, 3.6],
                               "uvNorth": [47, 40, 57, 46] } ] } ] }
            """;

    @AfterEach
    void detachAll() {
        CemAdditiveGeometry.invalidateAll();
    }

    private static Map<String, WeakReference<ModelRenderer>> parts(ModelBase model, String kind) {
        Map<String, WeakReference<ModelRenderer>> parts = new LinkedHashMap<>();
        CemAdapterRegistry.resolveParts(model, CemAdapterRegistry.adapterForModel(kind))
                .forEach((name, part) -> parts.put(name, new WeakReference<>(part)));
        return parts;
    }

    private static ModelRenderer part(Map<String, WeakReference<ModelRenderer>> parts,
            String name) {
        ModelRenderer part = parts.get(name).get();
        assertNotNull(part, name);
        return part;
    }

    private static void attach(ModelBase model, String kind, String jem) {
        CemAdditiveGeometry.ensureAttached(model, CemModelParser.parse(kind, jem),
                parts(model, kind));
    }

    private static boolean drawsNothing(ModelRenderer part) {
        return drawn(part).isEmpty();
    }

    private static List<ModelBox> drawn(ModelRenderer part) {
        return part.cubeList.stream()
                .filter(cube -> !(cube instanceof CemAdditiveGeometry.HiddenBox)).toList();
    }

    @Test
    void replacedPartsLoseTheirCubesAndNothingElseDoes() {
        ModelVillager model = new ModelVillager(0.0f);
        Map<String, WeakReference<ModelRenderer>> parts = parts(model, "villager");
        ModelRenderer head = part(parts, "head");
        ModelRenderer nose = part(parts, "nose");
        ModelRenderer arms = part(parts, "arms");
        ModelRenderer body = part(parts, "body");
        List<ModelBox> armCubes = new ArrayList<>(arms.cubeList);
        List<ModelBox> headCubes = new ArrayList<>(head.cubeList);

        attach(model, "villager", VILLAGER);

        assertEquals(2, drawn(head).size(), "the custom head and its brim");
        assertEquals(1, drawn(arms).size(), "the custom arms");
        assertTrue(drawn(head).stream().noneMatch(headCubes::contains));
        assertTrue(drawn(arms).stream().noneMatch(armCubes::contains));
        assertFalse(drawsNothing(body), "the pack names no body, so it stays");
        assertFalse(nose.isHidden, "the nose is a part of its own under the head");
        assertFalse(drawsNothing(nose));
        assertEquals(List.of(nose), head.childModels,
                "still pieces are part of the head itself, not extra parts to replay");
        assertNull(arms.childModels);

        // LayerArrow reads a random cube's extents: a hidden cube keeps them.
        assertEquals(armCubes.size() + 1, arms.cubeList.size());
        for (int i = 0; i < armCubes.size(); i++) {
            assertEquals(armCubes.get(i).posX1, arms.cubeList.get(i).posX1);
            assertEquals(armCubes.get(i).posY2, arms.cubeList.get(i).posY2);
        }
        for (ModelRenderer registered : model.boxList) {
            assertFalse(registered.cubeList.isEmpty(), "a random part always has a cube");
        }
    }

    @Test
    void detachingGivesTheVanillaModelBack() {
        ModelVillager model = new ModelVillager(0.0f);
        List<ModelRenderer> registered = new ArrayList<>(model.boxList);
        List<List<ModelBox>> cubes = new ArrayList<>();
        List<List<ModelRenderer>> children = new ArrayList<>();
        for (ModelRenderer part : registered) {
            cubes.add(new ArrayList<>(part.cubeList));
            children.add(part.childModels == null ? List.of() : new ArrayList<>(part.childModels));
        }

        attach(model, "villager", VILLAGER);
        CemAdditiveGeometry.invalidateAll();

        assertEquals(registered, model.boxList);
        for (int i = 0; i < registered.size(); i++) {
            ModelRenderer part = registered.get(i);
            assertEquals(cubes.get(i), part.cubeList);
            assertEquals(children.get(i),
                    part.childModels == null ? List.of() : part.childModels);
            assertFalse(part.isHidden);
        }
    }

    @Test
    void aPartDrawnBeforeThePackCompilesAgainBothWays() throws Exception {
        ModelVillager model = new ModelVillager(0.0f);
        ModelRenderer arms = part(parts(model, "villager"), "arms");
        Field compiled = compiledField();
        compiled.setBoolean(arms, true);

        attach(model, "villager", VILLAGER);
        assertFalse(compiled.getBoolean(arms), "the old cubes are not replayed");

        compiled.setBoolean(arms, true);
        CemAdditiveGeometry.invalidateAll();
        assertFalse(compiled.getBoolean(arms), "the vanilla cubes come back");
    }

    @Test
    void childrenTheAdapterDoesNotKnowGoWithTheirPart() {
        ModelWitch model = new ModelWitch(0.0f);
        ModelRenderer nose = part(parts(model, "witch"), "nose");
        ModelRenderer mole = nose.childModels.get(0);

        attach(model, "witch", """
                { "models": [ { "part": "nose", "id": "none" } ] }
                """);
        assertTrue(drawsNothing(nose));
        assertTrue(mole.isHidden, "the mole sits on the nose the pack removed");
        assertEquals(1, nose.childModels.size(), "an empty entry adds nothing");

        CemAdditiveGeometry.invalidateAll();
        assertFalse(mole.isHidden);
        assertFalse(drawsNothing(nose));
    }

    @Test
    void aLaterReplacementDropsEarlierTreesUnderEveryNameOfThePart() {
        ModelVillager model = new ModelVillager(0.0f);
        ModelRenderer leg = part(parts(model, "villager"), "right_leg");
        attach(model, "villager", """
                { "models": [
                    { "part": "right_leg", "id": "first", "attach": true, %1$s },
                    { "part": "leg_right", "id": "second", %1$s },
                    { "part": "right_leg", "id": "third", "attach": true, %1$s } ] }
                """.formatted("\"boxes\": [ { \"coordinates\": [0, 0, 0, 2, 2, 2],"
                        + " \"textureOffset\": [0, 0] } ]"));
        assertEquals(1, drawn(leg).size(), "only the replacement, not the first entry's tree");
        assertEquals(List.of("third"),
                leg.childModels.stream().map(child -> child.boxName).toList());
    }

    @Test
    void anAnimatedPieceStaysAPartOfItsOwnAndCarriesItsStillChildren() {
        ModelVillager model = new ModelVillager(0.0f);
        ModelRenderer head = part(parts(model, "villager"), "head");
        attach(model, "villager", VILLAGER.replace("\"id\": \"new_head\",",
                "\"id\": \"new_head\", \"animations\": [ { \"this.ry\": \"age\" } ],"));
        assertTrue(drawsNothing(head));
        ModelRenderer custom = head.childModels.get(1);
        assertEquals("new_head", custom.boxName);
        assertEquals(2, custom.cubeList.size(), "the brim is still, so it joins the head piece");
        assertNull(custom.childModels);
    }

    /**
     * A part draws its cubeList before its childModels, so baking a still
     * submodel that follows an animated one would draw it ahead of its
     * authored place. It stays a child of its own instead; a still submodel
     * ahead of every animated one still bakes, as the brim above does.
     */
    @Test
    void aStillSubmodelAfterAnAnimatedOneKeepsItsAuthoredDrawOrder() {
        String box = "\"boxes\": [ { \"coordinates\": [0, 0, 0, 2, 2, 2],"
                + " \"textureOffset\": [0, 0] } ]";
        String animated = "{ \"id\": \"first\", " + box + " }";
        String still = "{ \"id\": \"second\", " + box + " }";

        ModelVillager model = new ModelVillager(0.0f);
        ModelRenderer head = part(parts(model, "villager"), "head");
        attach(model, "villager", """
                { "models": [ { "part": "head", "id": "new_head",
                    "animations": [ { "this.ry": "age", "first.ry": "age" } ], %1$s,
                    "submodels": [ %2$s, %3$s ] } ] }
                """.formatted(box, animated, still));
        ModelRenderer custom = head.childModels.get(1);
        assertEquals(1, custom.cubeList.size(),
                "only the head's own cube bakes; the still piece must not jump the queue");
        assertEquals(List.of("first", "second"),
                custom.childModels.stream().map(child -> child.boxName).toList(),
                "authored submodel order is the draw order");

        CemAdditiveGeometry.invalidateAll();
        ModelVillager reversed = new ModelVillager(0.0f);
        ModelRenderer reversedHead = part(parts(reversed, "villager"), "head");
        attach(reversed, "villager", """
                { "models": [ { "part": "head", "id": "new_head",
                    "animations": [ { "this.ry": "age", "first.ry": "age" } ], %1$s,
                    "submodels": [ %2$s, %3$s ] } ] }
                """.formatted(box, still, animated));
        ModelRenderer reversedCustom = reversedHead.childModels.get(1);
        assertEquals(2, reversedCustom.cubeList.size(),
                "a still piece ahead of the animated one still bakes into the head piece");
        assertEquals(List.of("first"),
                reversedCustom.childModels.stream().map(child -> child.boxName).toList());
    }

    /** x turn, y turn, z turn, then shift: a corner lands where nested renderers would put it. */
    @Test
    void stillPiecesLandWhereTheirPartsWouldHavePutThem() throws Exception {
        ModelVillager model = new ModelVillager(0.0f);
        ModelRenderer head = part(parts(model, "villager"), "head");
        attach(model, "villager", """
                { "models": [ { "part": "head", "id": "a", "translate": [1, 2, 3],
                    "rotate": [0, 0, 90],
                    "submodels": [ { "id": "b", "translate": [10, 0, 0], "rotate": [90, 90, 0],
                        "boxes": [ { "coordinates": [0, 0, 0, 1, 2, 3],
                                     "textureOffset": [0, 0] } ] } ] } ] }
                """);
        ModelBox cube = drawn(head).get(0);
        // Corner (1, 2, 3): x turn (1, -3, 2), y turn (2, -3, -1), shift (12, -3, -1),
        // z turn (3, 12, -1), shift (4, 14, 2). Corner (0, 0, 0): (10, 0, 0), (0, 10, 0), (1, 12, 3).
        double[] low = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] high = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (TexturedQuad quad : quads(cube)) {
            for (PositionTextureVertex vertex : quad.vertexPositions) {
                double[] at = {vertex.vector3D.x, vertex.vector3D.y, vertex.vector3D.z};
                for (int axis = 0; axis < 3; axis++) {
                    low[axis] = Math.min(low[axis], at[axis]);
                    high[axis] = Math.max(high[axis], at[axis]);
                }
            }
        }
        assertArrayEquals(new double[] {1, 12, 2}, low, 1e-6);
        assertArrayEquals(new double[] {4, 14, 3}, high, 1e-6);
        assertEquals(1.0f, cube.posX1, 1e-6f);
        assertEquals(14.0f, cube.posY2, 1e-6f);
    }

    /**
     * The authored rectangles of a standard 8x8x8 head box are the vanilla layout, so every
     * corner must land on the pixel vanilla puts there, on all six faces.
     */
    @Test
    void standardLayoutPerFaceBoxMatchesTheVanillaBoxOnEveryFace() throws Exception {
        ModelVillager model = new ModelVillager(0.0f);
        ModelRenderer head = part(parts(model, "villager"), "head");
        attach(model, "villager", VILLAGER);
        ModelBox custom = drawn(head).get(0);
        ModelRenderer plain = new ModelRenderer(new ModelVillager(0.0f), 0, 0)
                .setTextureSize(64, 64);
        ModelBox vanilla = new ModelBox(plain, 0, 0, -4.0f, -8.0f, -4.0f, 8, 8, 8, 0.0f);

        TexturedQuad[] expected = quads(vanilla);
        TexturedQuad[] actual = quads(custom);
        assertEquals(expected.length, actual.length);
        for (int face = 0; face < expected.length; face++) {
            for (int corner = 0; corner < 4; corner++) {
                PositionTextureVertex want = expected[face].vertexPositions[corner];
                PositionTextureVertex got = actual[face].vertexPositions[corner];
                String at = "face " + face + " corner " + corner;
                assertEquals(want.vector3D, got.vector3D, at);
                assertEquals(want.texturePositionX, got.texturePositionX, 1e-6f, at + " u");
                assertEquals(want.texturePositionY, got.texturePositionY, 1e-6f, at + " v");
            }
        }
    }

    private static Field compiledField() throws NoSuchFieldException {
        return field(ModelRenderer.class, "compiled", "field_78812_q");
    }

    private static TexturedQuad[] quads(ModelBox box) throws Exception {
        return (TexturedQuad[]) field(ModelBox.class, "quadList", "field_78254_i").get(box);
    }

    private static Field field(Class<?> owner, String... names) throws NoSuchFieldException {
        for (String name : names) {
            try {
                Field field = owner.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Try the next name form.
            }
        }
        throw new NoSuchFieldException(owner + " " + String.join("/", names));
    }
}
