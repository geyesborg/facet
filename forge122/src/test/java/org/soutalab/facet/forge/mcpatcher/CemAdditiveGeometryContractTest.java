package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.cem.CemModelParser;
import org.soutalab.facet.core.cem.CemProgram;
import org.soutalab.facet.core.cem.CemState;
import org.soutalab.facet.core.cem.CemVariableType;

/**
 * Additive CEM geometry seat (issue #2767): {@code attach=true} boxes/sprites
 * become cached {@link ModelRenderer} children of the vanilla part under the
 * root sheet, transforms are written from the evaluated state each frame, and
 * {@code attach=false} / own-texture geometry is never attached. Removal on
 * program change and on reload is part of the contract: the vanilla model
 * must return to exactly its own tree.
 */
class CemAdditiveGeometryContractTest {

    @AfterEach
    void detachAll() {
        CemAdditiveGeometry.invalidateAll();
    }

    private static Map<String, WeakReference<ModelRenderer>> parts(ModelZombie model) {
        Map<String, WeakReference<ModelRenderer>> parts = new LinkedHashMap<>();
        parts.put("head", new WeakReference<>(model.bipedHead));
        parts.put("body", new WeakReference<>(model.bipedBody));
        return parts;
    }

    private static int childCount(ModelRenderer part) {
        return part.childModels == null ? 0 : part.childModels.size();
    }

    @Test
    void attachTrueBoxesAndSpritesBecomeVanillaPartChildrenWithStateTransforms() {
        String jem = """
                { "texture": "root_sheet", "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "translate": [0, -8, 0],
                      "boxes": [ { "coordinates": [-4, -4, -4, 8, 4, 8],
                                   "textureOffset": [0, 0] } ],
                      "sprites": [ { "coordinates": [-2, -8, 0, 4, 4, 1],
                                     "textureOffset": [32, 0] } ],
                      "submodels": [ { "id": "tip", "translate": [0, -4, 0],
                          "boxes": [ { "coordinates": [-1, -2, -1, 2, 2, 2],
                                       "textureOffset": [16, 16] } ] } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        int beforeBoxList = model.boxList.size();

        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        assertEquals(1, CemAdditiveGeometry.attachedRootCount(model));
        assertEquals(before + 1, childCount(model.bipedHead));
        ModelRenderer hat = model.bipedHead.childModels.get(before);
        assertEquals(2, hat.cubeList.size(), "one box cube and one sprite cube");
        assertEquals(64, hat.textureWidth);
        assertEquals(64, hat.textureHeight);
        assertEquals(1, childCount(hat));
        ModelRenderer tip = hat.childModels.get(0);
        assertEquals(1, tip.cubeList.size());

        CemState state = program.createState();
        int hatSlot = program.models().get(0).customPart().index();
        int tipSlot = program.models().get(0).customPart().submodels().get(0).index();
        state.set(hatSlot, CemVariableType.RY, 0.5f);
        state.set(tipSlot, CemVariableType.TX, 3.0f);
        CemAdditiveGeometry.applyTransforms(model, program, state);
        assertEquals(-8.0f, hat.rotationPointY, "authored translate reaches the renderer");
        assertEquals(0.5f, hat.rotateAngleY, "animated angle reaches the renderer");
        assertEquals(3.0f, tip.rotationPointX);
        assertEquals(-4.0f, tip.rotationPointY);

        // Re-ensuring the same program instance rebuilds nothing.
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        assertEquals(before + 1, childCount(model.bipedHead));

        CemAdditiveGeometry.invalidateAll();
        assertEquals(before, childCount(model.bipedHead),
                "reload removes the geometry tree from the vanilla part");
        assertEquals(0, CemAdditiveGeometry.attachedRootCount(model));
        assertEquals(beforeBoxList, model.boxList.size(),
                "reload also unregisters the custom parts from the model's boxList");
    }

    @Test
    void attachFalseAndOwnTextureGeometryAreNeverAttached() {
        String replace = """
                { "models": [ { "part": "head", "id": "hat", "attach": false,
                      "boxes": [ { "coordinates": [0, 0, 0, 2, 2, 2],
                                   "textureOffset": [0, 0] } ] } ] }
                """;
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, CemModelParser.parse("zombie", replace),
                parts(model));
        assertEquals(0, CemAdditiveGeometry.attachedRootCount(model));
        assertEquals(before, childCount(model.bipedHead),
                "attach=false is not drawn additively on top of the vanilla part");

        String ownSheet = """
                { "texture": "root_sheet",
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "texture": "hat_sheet",
                      "boxes": [ { "coordinates": [0, 0, 0, 2, 2, 2],
                                   "textureOffset": [0, 0] } ],
                      "submodels": [ { "id": "brim", "texture": "root_sheet",
                          "boxes": [ { "coordinates": [0, 0, 0, 4, 1, 4],
                                       "textureOffset": [0, 8] } ] } ] } ] }
                """;
        CemAdditiveGeometry.ensureAttached(model, CemModelParser.parse("zombie", ownSheet),
                parts(model));
        assertEquals(1, CemAdditiveGeometry.attachedRootCount(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);
        assertEquals(0, hat.cubeList.size(),
                "the own-texture part is an empty transform node, never drawn with the root sheet");
        assertEquals(1, hat.childModels.get(0).cubeList.size(),
                "the root-sheet submodel below it still draws");
    }

    @Test
    void programChangeDetachesThePreviousTree() {
        String jem = """
                { "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [ { "coordinates": [0, 0, 0, 2, 2, 2],
                                   "textureOffset": [0, 0] } ] } ] }
                """;
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, CemModelParser.parse("zombie", jem),
                parts(model));
        assertEquals(before + 1, childCount(model.bipedHead));

        String animationOnly = """
                { "models": [ { "part": "head", "id": "h", "attach": true,
                      "animations": [ { "this.ry": "head_yaw" } ] } ] }
                """;
        CemAdditiveGeometry.ensureAttached(model,
                CemModelParser.parse("zombie", animationOnly), parts(model));
        assertEquals(before, childCount(model.bipedHead),
                "a program with no additive geometry removes the previous tree");
        assertEquals(0, CemAdditiveGeometry.attachedRootCount(model));
    }

    @Test
    void perFaceUvAndSpriteRectanglesLandOnTheirFaces() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [ { "coordinates": [0, 0, 0, 2.5, 2, 2],
                                   "uvNorth": [0, 0, 10, 10],
                                   "uvSouth": [20, 0, 30, 10] } ],
                      "sprites": [ { "coordinates": [0, -4, 0, 4, 4, 1],
                                     "textureOffset": [32, 16] } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        int beforeBoxList = model.boxList.size();
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);

        // Per-face box and sprite: ModelBox corner metadata tracks the authored
        // float extents (not the ceil-rounded base cube).
        assertBoxBounds(hat.cubeList.get(0), 0.0, 2.5, 0.0, 2.0, 0.0, 2.0);
        assertBoxBounds(hat.cubeList.get(1), 0.0, 4.0, -4.0, 0.0, 0.0, 1.0);

        // Per-face box: the north (front, -z) quad carries the authored
        // rectangle, the south quad its own, and an unauthored face collapses.
        TexturedQuad[] boxQuads = quadsOf(hat.cubeList.get(0));
        TexturedQuad north = faceQuad(boxQuads, 2, 0.0);
        assertTrue(north != null, "north quad present");
        assertEquals(0.0f, minU(north), 1e-6f);
        assertEquals(10.0f / 64.0f, maxU(north), 1e-6f);
        assertEquals(10.0f / 64.0f, maxV(north), 1e-6f);
        TexturedQuad south = faceQuad(boxQuads, 2, 2.0);
        assertTrue(south != null, "south quad present");
        assertEquals(20.0f / 64.0f, minU(south), 1e-6f);
        assertEquals(30.0f / 64.0f, maxU(south), 1e-6f);
        assertFaceBounds(boxQuads, 2, 0.0, 0.0, 2.5, 0.0, 2.0, 0.0, 0.0);
        assertFaceBounds(boxQuads, 2, 2.0, 0.0, 2.5, 0.0, 2.0, 2.0, 2.0);
        boolean collapsed = false;
        for (TexturedQuad quad : boxQuads) {
            PositionTextureVertex[] v = quad.vertexPositions;
            if (v[0].vector3D.x == v[1].vector3D.x && v[0].vector3D.y == v[1].vector3D.y
                    && v[0].vector3D.z == v[1].vector3D.z) {
                collapsed = true;
            }
        }
        assertTrue(collapsed, "a face with no authored UV is not drawn");

        // Sprite: the front quad carries the whole authored image rectangle.
        TexturedQuad[] spriteQuads = quadsOf(hat.cubeList.get(1));
        TexturedQuad front = faceQuad(spriteQuads, 2, 0.0);
        assertTrue(front != null, "sprite front quad present");
        assertEquals(32.0f / 64.0f, minU(front), 1e-6f);
        assertEquals(36.0f / 64.0f, maxU(front), 1e-6f);
        assertEquals(16.0f / 64.0f, minV(front), 1e-6f);
        assertEquals(20.0f / 64.0f, maxV(front), 1e-6f);
    }

    @Test
    void subUnitPerFaceBoxesKeepAuthoredExtents() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [
                        { "coordinates": [0.25, 1, -1, 0.5, 1, 1],
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, 0.5, 0.5, 0.5],
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, 0.5, 0.5, 0.5], "sizeAdd": 0.25,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, 0, 1, 1],
                          "uvEast": [8, 0, 10, 2] }
                      ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);

        // ModelBox metadata keeps the authored float bounds, without the
        // base-span ceil and without sizeAdd (matching vanilla's own fields).
        assertBoxBounds(hat.cubeList.get(0), 0.25, 0.75, 1.0, 2.0, -1.0, 0.0);
        assertBoxBounds(hat.cubeList.get(1), 0.0, 0.5, 0.0, 0.5, 0.0, 0.5);
        assertBoxBounds(hat.cubeList.get(2), 0.0, 0.5, 0.0, 0.5, 0.0, 0.5);
        assertBoxBounds(hat.cubeList.get(3), 0.0, 0.0, 0.0, 1.0, 0.0, 1.0);

        // One sub-unit axis with a fractional origin.
        TexturedQuad[] oneAxis = quadsOf(hat.cubeList.get(0));
        TexturedQuad north = assertFaceBounds(oneAxis, 2, -1.0,
                0.25, 0.75, 1.0, 2.0, -1.0, -1.0);
        assertEquals(0.0f, minU(north), 1e-6f);
        assertFaceBounds(oneAxis, 2, 0.0, 0.25, 0.75, 1.0, 2.0, 0.0, 0.0);
        TexturedQuad east = assertFaceBounds(oneAxis, 0, 0.25,
                0.25, 0.25, 1.0, 2.0, -1.0, 0.0);
        assertEquals(8.0f / 64.0f, minU(east), 1e-6f);
        assertFaceBounds(oneAxis, 0, 0.75, 0.75, 0.75, 1.0, 2.0, -1.0, 0.0);
        assertFaceBounds(oneAxis, 1, 1.0, 0.25, 0.75, 1.0, 1.0, -1.0, 0.0);
        assertFaceBounds(oneAxis, 1, 2.0, 0.25, 0.75, 2.0, 2.0, -1.0, 0.0);

        // All three axes sub-unit.
        TexturedQuad[] allSubUnit = quadsOf(hat.cubeList.get(1));
        assertFaceBounds(allSubUnit, 2, 0.0, 0.0, 0.5, 0.0, 0.5, 0.0, 0.0);
        assertFaceBounds(allSubUnit, 2, 0.5, 0.0, 0.5, 0.0, 0.5, 0.5, 0.5);
        assertFaceBounds(allSubUnit, 0, 0.0, 0.0, 0.0, 0.0, 0.5, 0.0, 0.5);
        assertFaceBounds(allSubUnit, 0, 0.5, 0.5, 0.5, 0.0, 0.5, 0.0, 0.5);
        assertFaceBounds(allSubUnit, 1, 0.0, 0.0, 0.5, 0.0, 0.0, 0.0, 0.5);
        assertFaceBounds(allSubUnit, 1, 0.5, 0.0, 0.5, 0.5, 0.5, 0.0, 0.5);

        // Positive sizeAdd expands the remapped target, not the base span only.
        TexturedQuad[] expanded = quadsOf(hat.cubeList.get(2));
        assertFaceBounds(expanded, 2, -0.25, -0.25, 0.75, -0.25, 0.75, -0.25, -0.25);
        assertFaceBounds(expanded, 2, 0.75, -0.25, 0.75, -0.25, 0.75, 0.75, 0.75);
        assertFaceBounds(expanded, 0, -0.25, -0.25, -0.25, -0.25, 0.75, -0.25, 0.75);
        assertFaceBounds(expanded, 0, 0.75, 0.75, 0.75, -0.25, 0.75, -0.25, 0.75);
        assertFaceBounds(expanded, 1, -0.25, -0.25, 0.75, -0.25, -0.25, -0.25, 0.75);
        assertFaceBounds(expanded, 1, 0.75, -0.25, 0.75, 0.75, 0.75, -0.25, 0.75);

        // A zero-width box stays flat on its authored plane.
        TexturedQuad[] flat = quadsOf(hat.cubeList.get(3));
        assertFaceBounds(flat, 0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0);
    }

    @Test
    void subUnitSpriteKeepsAuthoredExtents() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "sprites": [ { "coordinates": [0, -4, 0, 0.5, 0.5, 1],
                                     "textureOffset": [32, 16] } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);
        assertBoxBounds(hat.cubeList.get(0), 0.0, 0.5, -4.0, -3.5, 0.0, 1.0);
        TexturedQuad[] quads = quadsOf(hat.cubeList.get(0));

        TexturedQuad front = assertFaceBounds(quads, 2, 0.0,
                0.0, 0.5, -4.0, -3.5, 0.0, 0.0);
        assertEquals(32.0f / 64.0f, minU(front), 1e-6f);
        assertEquals(32.5f / 64.0f, maxU(front), 1e-6f);
        assertEquals(16.0f / 64.0f, minV(front), 1e-6f);
        assertEquals(16.5f / 64.0f, maxV(front), 1e-6f);
        assertFaceBounds(quads, 2, 1.0, 0.0, 0.5, -4.0, -3.5, 1.0, 1.0);
        assertFaceBounds(quads, 0, 0.0, 0.0, 0.0, -4.0, -3.5, 0.0, 1.0);
        assertFaceBounds(quads, 0, 0.5, 0.5, 0.5, -4.0, -3.5, 0.0, 1.0);
        assertFaceBounds(quads, 1, -4.0, 0.0, 0.5, -4.0, -4.0, 0.0, 1.0);
        assertFaceBounds(quads, 1, -3.5, 0.0, 0.5, -3.5, -3.5, 0.0, 1.0);
    }

    @Test
    void negativeFractionalPerFaceBoxesKeepAuthoredExtents() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [
                        { "coordinates": [0.25, 1, -1, -0.5, 1, 1],
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, 1, -0.5, -0.25],
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] }
                      ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);

        // Negative fractional width keeps its signed metadata and spans the
        // same spatial interval in the quads instead of collapsing to x=0.
        ModelBox negativeWidth = hat.cubeList.get(0);
        assertBoxBounds(negativeWidth, 0.25, -0.25, 1.0, 2.0, -1.0, 0.0);
        TexturedQuad[] widthQuads = quadsOf(negativeWidth);
        assertFaceBounds(widthQuads, 2, -1.0, -0.25, 0.25, 1.0, 2.0, -1.0, -1.0);
        assertFaceBounds(widthQuads, 2, 0.0, -0.25, 0.25, 1.0, 2.0, 0.0, 0.0);
        assertFaceBounds(widthQuads, 0, -0.25, -0.25, -0.25, 1.0, 2.0, -1.0, 0.0);
        assertFaceBounds(widthQuads, 0, 0.25, 0.25, 0.25, 1.0, 2.0, -1.0, 0.0);
        assertFaceBounds(widthQuads, 1, 1.0, -0.25, 0.25, 1.0, 1.0, -1.0, 0.0);
        assertFaceBounds(widthQuads, 1, 2.0, -0.25, 0.25, 2.0, 2.0, -1.0, 0.0);
        assertEquals(8.0f / 64.0f, minU(faceQuad(widthQuads, 0, -0.25)), 1e-6f,
                "uvEast stays on the spatial -x face");
        assertEquals(12.0f / 64.0f, minU(faceQuad(widthQuads, 0, 0.25)), 1e-6f,
                "uvWest stays on the spatial +x face");
        assertEquals(0.0f, minU(faceQuad(widthQuads, 2, -1.0)), 1e-6f,
                "uvNorth stays on the spatial -z face");
        assertEquals(4.0f / 64.0f, minU(faceQuad(widthQuads, 2, 0.0)), 1e-6f,
                "uvSouth stays on the spatial +z face");
        assertEquals(16.0f / 64.0f, minU(faceQuad(widthQuads, 1, 1.0)), 1e-6f,
                "uvUp stays on the spatial -y face");
        assertEquals(20.0f / 64.0f, minU(faceQuad(widthQuads, 1, 2.0)), 1e-6f,
                "uvDown stays on the spatial +y face");
        assertLayerArrowSamplesStayInside(negativeWidth);

        // Negative fractional height and depth behave the same way on Y and Z.
        ModelBox negativeHeightDepth = hat.cubeList.get(1);
        assertBoxBounds(negativeHeightDepth, 0.0, 1.0, 0.0, -0.5, 0.0, -0.25);
        TexturedQuad[] hdQuads = quadsOf(negativeHeightDepth);
        assertFaceBounds(hdQuads, 0, 0.0, 0.0, 0.0, -0.5, 0.0, -0.25, 0.0);
        assertFaceBounds(hdQuads, 0, 1.0, 1.0, 1.0, -0.5, 0.0, -0.25, 0.0);
        assertFaceBounds(hdQuads, 1, -0.5, 0.0, 1.0, -0.5, -0.5, -0.25, 0.0);
        assertFaceBounds(hdQuads, 1, 0.0, 0.0, 1.0, 0.0, 0.0, -0.25, 0.0);
        assertFaceBounds(hdQuads, 2, -0.25, 0.0, 1.0, -0.5, 0.0, -0.25, -0.25);
        assertFaceBounds(hdQuads, 2, 0.0, 0.0, 1.0, -0.5, 0.0, 0.0, 0.0);
        assertLayerArrowSamplesStayInside(negativeHeightDepth);
    }

    @Test
    void negativeFractionalSpriteKeepsAuthoredExtents() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "sprites": [ { "coordinates": [-2, 3, 0, -0.5, -0.5, 1],
                                     "textureOffset": [32, 16] } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);
        ModelBox sprite = hat.cubeList.get(0);
        assertBoxBounds(sprite, -2.0, -2.5, 3.0, 2.5, 0.0, 1.0);
        TexturedQuad[] quads = quadsOf(sprite);
        assertFaceBounds(quads, 2, 0.0, -2.5, -2.0, 2.5, 3.0, 0.0, 0.0);
        assertFaceBounds(quads, 2, 1.0, -2.5, -2.0, 2.5, 3.0, 1.0, 1.0);
        assertFaceBounds(quads, 0, -2.5, -2.5, -2.5, 2.5, 3.0, 0.0, 1.0);
        assertFaceBounds(quads, 0, -2.0, -2.0, -2.0, 2.5, 3.0, 0.0, 1.0);
        assertFaceBounds(quads, 1, 2.5, -2.5, -2.0, 2.5, 2.5, 0.0, 1.0);
        assertFaceBounds(quads, 1, 3.0, -2.5, -2.0, 3.0, 3.0, 0.0, 1.0);
        assertLayerArrowSamplesStayInside(sprite);
    }

    @Test
    void negativeFractionalBoxesWithSizeAddExpandOutward() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [
                        { "coordinates": [0, 0, 0, -0.5, 1, 1], "sizeAdd": 0.375,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, -0.5, 1, 1], "sizeAdd": 0.5,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, -0.5, 1, 1], "sizeAdd": 0.25,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, -0.5, 1, 1], "sizeAdd": -0.125,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] }
                      ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);

        // sizeAdd expands the sorted authored interval outward
        // (min - sizeAdd, max + sizeAdd), so a negative X dimension grows
        // outward in both directions instead of folding inward.
        ModelBox crossed = hat.cubeList.get(0);
        assertBoxBounds(crossed, 0.0, -0.5, 0.0, 1.0, 0.0, 1.0);
        TexturedQuad[] crossedQuads = quadsOf(crossed);
        assertFaceBounds(crossedQuads, 0, -0.875, -0.875, -0.875,
                -0.375, 1.375, -0.375, 1.375);
        assertFaceBounds(crossedQuads, 0, 0.375, 0.375, 0.375,
                -0.375, 1.375, -0.375, 1.375);
        assertFaceBounds(crossedQuads, 2, -0.375, -0.875, 0.375,
                -0.375, 1.375, -0.375, -0.375);
        assertFaceBounds(crossedQuads, 2, 1.375, -0.875, 0.375,
                -0.375, 1.375, 1.375, 1.375);
        assertFaceBounds(crossedQuads, 1, -0.375, -0.875, 0.375,
                -0.375, -0.375, -0.375, 1.375);
        assertFaceBounds(crossedQuads, 1, 1.375, -0.875, 0.375,
                1.375, 1.375, -0.375, 1.375);
        assertEquals(8.0f / 64.0f, minU(faceQuad(crossedQuads, 0, -0.875)), 1e-6f,
                "uvEast stays on the spatial -x face through a sizeAdd sign cross");
        assertEquals(12.0f / 64.0f, minU(faceQuad(crossedQuads, 0, 0.375)), 1e-6f,
                "uvWest stays on the spatial +x face");
        assertEquals(0.0f, minU(faceQuad(crossedQuads, 2, -0.375)), 1e-6f,
                "uvNorth stays on the spatial -z face");
        assertEquals(4.0f / 64.0f, minU(faceQuad(crossedQuads, 2, 1.375)), 1e-6f,
                "uvSouth stays on the spatial +z face");
        assertEquals(16.0f / 64.0f, minU(faceQuad(crossedQuads, 1, -0.375)), 1e-6f,
                "uvUp stays on the spatial -y face");
        assertEquals(20.0f / 64.0f, minU(faceQuad(crossedQuads, 1, 1.375)), 1e-6f,
                "uvDown stays on the spatial +y face");
        assertLayerArrowSamplesStayInside(crossed);

        // Larger sizeAdd keeps expanding symmetrically around the same
        // midpoint: [-0.5, 0] becomes [-1.0, 0.5], not [x + width + s, x - s].
        ModelBox mirrored = hat.cubeList.get(1);
        assertBoxBounds(mirrored, 0.0, -0.5, 0.0, 1.0, 0.0, 1.0);
        TexturedQuad[] mirroredQuads = quadsOf(mirrored);
        assertFaceBounds(mirroredQuads, 0, -1.0, -1.0, -1.0, -0.5, 1.5, -0.5, 1.5);
        assertFaceBounds(mirroredQuads, 0, 0.5, 0.5, 0.5, -0.5, 1.5, -0.5, 1.5);
        assertEquals(8.0f / 64.0f, minU(faceQuad(mirroredQuads, 0, -1.0)), 1e-6f,
                "uvEast stays on the spatial -x face");
        assertEquals(12.0f / 64.0f, minU(faceQuad(mirroredQuads, 0, 0.5)), 1e-6f,
                "uvWest stays on the spatial +x face");
        assertLayerArrowSamplesStayInside(mirrored);

        // width -0.5 with sizeAdd 0.25 canceled to a zero span under the
        // per-signed-side formula; the sorted interval now expands to
        // [-0.75, 0.25] and all three axes stay non-degenerate.
        ModelBox previouslyCanceled = hat.cubeList.get(2);
        assertBoxBounds(previouslyCanceled, 0.0, -0.5, 0.0, 1.0, 0.0, 1.0);
        TexturedQuad[] canceledQuads = quadsOf(previouslyCanceled);
        assertFaceBounds(canceledQuads, 0, -0.75, -0.75, -0.75,
                -0.25, 1.25, -0.25, 1.25);
        assertFaceBounds(canceledQuads, 0, 0.25, 0.25, 0.25,
                -0.25, 1.25, -0.25, 1.25);
        assertFaceBounds(canceledQuads, 2, -0.25, -0.75, 0.25,
                -0.25, 1.25, -0.25, -0.25);
        assertFaceBounds(canceledQuads, 2, 1.25, -0.75, 0.25,
                -0.25, 1.25, 1.25, 1.25);
        assertLayerArrowSamplesStayInside(previouslyCanceled);

        // Negative sizeAdd contracts the negative-dimension interval too;
        // metadata falls back to the drawn bounds so LayerArrow samples stay
        // inside the quads.
        ModelBox contracted = hat.cubeList.get(3);
        assertBoxBounds(contracted, -0.375, -0.125, 0.125, 0.875, 0.125, 0.875);
        TexturedQuad[] contractedQuads = quadsOf(contracted);
        assertFaceBounds(contractedQuads, 0, -0.375, -0.375, -0.375,
                0.125, 0.875, 0.125, 0.875);
        assertFaceBounds(contractedQuads, 0, -0.125, -0.125, -0.125,
                0.125, 0.875, 0.125, 0.875);
        assertFaceBounds(contractedQuads, 2, 0.125, -0.375, -0.125,
                0.125, 0.875, 0.125, 0.125);
        assertFaceBounds(contractedQuads, 2, 0.875, -0.375, -0.125,
                0.125, 0.875, 0.875, 0.875);
        assertEquals(8.0f / 64.0f, minU(faceQuad(contractedQuads, 0, -0.375)), 1e-6f,
                "uvEast stays on the spatial -x face while contracting");
        assertLayerArrowSamplesStayInside(contracted);
    }

    @Test
    void negativeSizeAddContractsPositiveDimensionsAndMetadata() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [
                        { "coordinates": [0, 0, 0, 1, 1, 1], "sizeAdd": -0.25,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, 1, 1, 1], "sizeAdd": -0.5,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] },
                        { "coordinates": [0, 0, 0, 0.5, 0.5, 0.5], "sizeAdd": -0.25,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] }
                      ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);

        // A negative sizeAdd shrinks every axis symmetrically around its
        // midpoint; metadata follows the contracted quads, not the authored
        // [0, 1] hull the quads no longer cover.
        ModelBox contracted = hat.cubeList.get(0);
        assertBoxBounds(contracted, 0.25, 0.75, 0.25, 0.75, 0.25, 0.75);
        TexturedQuad[] contractedQuads = quadsOf(contracted);
        assertFaceBounds(contractedQuads, 0, 0.25, 0.25, 0.25, 0.25, 0.75, 0.25, 0.75);
        assertFaceBounds(contractedQuads, 0, 0.75, 0.75, 0.75, 0.25, 0.75, 0.25, 0.75);
        assertFaceBounds(contractedQuads, 2, 0.25, 0.25, 0.75, 0.25, 0.75, 0.25, 0.25);
        assertFaceBounds(contractedQuads, 2, 0.75, 0.25, 0.75, 0.25, 0.75, 0.75, 0.75);
        assertFaceBounds(contractedQuads, 1, 0.25, 0.25, 0.75, 0.25, 0.25, 0.25, 0.75);
        assertFaceBounds(contractedQuads, 1, 0.75, 0.25, 0.75, 0.75, 0.75, 0.25, 0.75);
        assertEquals(8.0f / 64.0f, minU(faceQuad(contractedQuads, 0, 0.25)), 1e-6f,
                "uvEast stays on the spatial -x face");
        assertEquals(12.0f / 64.0f, minU(faceQuad(contractedQuads, 0, 0.75)), 1e-6f,
                "uvWest stays on the spatial +x face");
        assertEquals(0.0f, minU(faceQuad(contractedQuads, 2, 0.25)), 1e-6f,
                "uvNorth stays on the spatial -z face");
        assertEquals(4.0f / 64.0f, minU(faceQuad(contractedQuads, 2, 0.75)), 1e-6f,
                "uvSouth stays on the spatial +z face");
        assertEquals(16.0f / 64.0f, minU(faceQuad(contractedQuads, 1, 0.25)), 1e-6f,
                "uvUp stays on the spatial -y face");
        assertEquals(20.0f / 64.0f, minU(faceQuad(contractedQuads, 1, 0.75)), 1e-6f,
                "uvDown stays on the spatial +y face");
        assertLayerArrowSamplesStayInside(contracted);

        // True zero-span cancellation: sizeAdd -0.5 cancels the unit authored
        // span and sizeAdd -0.25 cancels the 0.5 span; every corner lies on
        // the midpoint plane and metadata collapses onto that point.
        ModelBox zeroSpan = hat.cubeList.get(1);
        assertBoxBounds(zeroSpan, 0.5, 0.5, 0.5, 0.5, 0.5, 0.5);
        assertQuadsCollapseTo(zeroSpan, 0.5, 0.5, 0.5);
        assertLayerArrowSamplesStayInside(zeroSpan);

        ModelBox subUnitZeroSpan = hat.cubeList.get(2);
        assertBoxBounds(subUnitZeroSpan, 0.25, 0.25, 0.25, 0.25, 0.25, 0.25);
        assertQuadsCollapseTo(subUnitZeroSpan, 0.25, 0.25, 0.25);
        assertLayerArrowSamplesStayInside(subUnitZeroSpan);
    }

    @Test
    void hugeFiniteSizeAddKeepsAuthoredExtent() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [
                        { "coordinates": [0, 0, 0, 0.5, 1, 1], "sizeAdd": 1e17,
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] }
                      ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);

        // 1e17 in float is the exact double below; the expanded high side
        // rounds back onto that value, but the box must still span the full
        // [-side, side] on every axis instead of collapsing to a point or
        // saturating the vanilla integer base span.
        double side = 1e17f;
        ModelBox huge = hat.cubeList.get(0);
        assertBoxBounds(huge, 0.0, 0.5, 0.0, 1.0, 0.0, 1.0);
        TexturedQuad[] quads = quadsOf(huge);
        assertFaceBounds(quads, 0, -side, -side, -side, -side, side, -side, side);
        assertFaceBounds(quads, 0, side, side, side, -side, side, -side, side);
        assertFaceBounds(quads, 2, -side, -side, side, -side, side, -side, -side);
        assertFaceBounds(quads, 2, side, -side, side, -side, side, side, side);
        assertFaceBounds(quads, 1, -side, -side, side, -side, -side, -side, side);
        assertFaceBounds(quads, 1, side, -side, side, side, side, -side, side);
        assertEquals(8.0f / 64.0f, minU(faceQuad(quads, 0, -side)), 1e-6f,
                "uvEast stays on the spatial -x face");
        assertEquals(12.0f / 64.0f, minU(faceQuad(quads, 0, side)), 1e-6f,
                "uvWest stays on the spatial +x face");
        assertEquals(0.0f, minU(faceQuad(quads, 2, -side)), 1e-6f,
                "uvNorth stays on the spatial -z face");
        assertEquals(4.0f / 64.0f, minU(faceQuad(quads, 2, side)), 1e-6f,
                "uvSouth stays on the spatial +z face");
        assertEquals(16.0f / 64.0f, minU(faceQuad(quads, 1, -side)), 1e-6f,
                "uvUp stays on the spatial -y face");
        assertEquals(20.0f / 64.0f, minU(faceQuad(quads, 1, side)), 1e-6f,
                "uvDown stays on the spatial +y face");
        assertLayerArrowSamplesStayInside(huge);
    }

    @Test
    void integerBoxQuadsMatchAuthoredExtents() throws Exception {
        String jem = """
                { "textureSize": [64, 64],
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "boxes": [ { "coordinates": [1, 2, 3, 3, 2, 1],
                          "uvNorth": [0, 0, 2, 2], "uvSouth": [4, 0, 6, 2],
                          "uvEast": [8, 0, 10, 2], "uvWest": [12, 0, 14, 2],
                          "uvUp": [16, 0, 18, 2], "uvDown": [20, 0, 22, 2] } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("zombie", jem);
        ModelZombie model = new ModelZombie();
        int before = childCount(model.bipedHead);
        CemAdditiveGeometry.ensureAttached(model, program, parts(model));
        ModelRenderer hat = model.bipedHead.childModels.get(before);
        assertBoxBounds(hat.cubeList.get(0), 1.0, 4.0, 2.0, 4.0, 3.0, 4.0);
        TexturedQuad[] quads = quadsOf(hat.cubeList.get(0));

        assertFaceBounds(quads, 2, 3.0, 1.0, 4.0, 2.0, 4.0, 3.0, 3.0);
        assertFaceBounds(quads, 2, 4.0, 1.0, 4.0, 2.0, 4.0, 4.0, 4.0);
        assertFaceBounds(quads, 0, 1.0, 1.0, 1.0, 2.0, 4.0, 3.0, 4.0);
        assertFaceBounds(quads, 0, 4.0, 4.0, 4.0, 2.0, 4.0, 3.0, 4.0);
        assertFaceBounds(quads, 1, 2.0, 1.0, 4.0, 2.0, 2.0, 3.0, 4.0);
        assertFaceBounds(quads, 1, 4.0, 1.0, 4.0, 4.0, 4.0, 3.0, 4.0);
    }

    private static void assertQuadsCollapseTo(ModelBox box,
            double x, double y, double z) throws Exception {
        for (TexturedQuad quad : quadsOf(box)) {
            for (PositionTextureVertex vertex : quad.vertexPositions) {
                assertEquals(x, vertex.vector3D.x, 1e-9, "collapsed quad x");
                assertEquals(y, vertex.vector3D.y, 1e-9, "collapsed quad y");
                assertEquals(z, vertex.vector3D.z, 1e-9, "collapsed quad z");
            }
        }
    }

    /**
     * Mirrors LayerArrow's ModelBox sampling: it interpolates the authored
     * corner pairs ({@code posX1..posX2}, ...) by random fractions and places
     * the arrow there, so every such sample must land within the drawn quads.
     */
    private static void assertLayerArrowSamplesStayInside(ModelBox box) throws Exception {
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (TexturedQuad quad : quadsOf(box)) {
            for (PositionTextureVertex vertex : quad.vertexPositions) {
                minX = Math.min(minX, vertex.vector3D.x);
                maxX = Math.max(maxX, vertex.vector3D.x);
                minY = Math.min(minY, vertex.vector3D.y);
                maxY = Math.max(maxY, vertex.vector3D.y);
                minZ = Math.min(minZ, vertex.vector3D.z);
                maxZ = Math.max(maxZ, vertex.vector3D.z);
            }
        }
        for (int i = 0; i <= 4; i++) {
            double f = i / 4.0;
            double x = box.posX1 + (box.posX2 - box.posX1) * f;
            double y = box.posY1 + (box.posY2 - box.posY1) * f;
            double z = box.posZ1 + (box.posZ2 - box.posZ1) * f;
            assertTrue(x >= minX - 1e-6 && x <= maxX + 1e-6,
                    "LayerArrow x sample " + x + " stays inside " + minX + ".." + maxX);
            assertTrue(y >= minY - 1e-6 && y <= maxY + 1e-6,
                    "LayerArrow y sample " + y + " stays inside " + minY + ".." + maxY);
            assertTrue(z >= minZ - 1e-6 && z <= maxZ + 1e-6,
                    "LayerArrow z sample " + z + " stays inside " + minZ + ".." + maxZ);
        }
    }

    private static void assertBoxBounds(ModelBox box,
            double minX, double maxX, double minY, double maxY,
            double minZ, double maxZ) {
        assertEquals(minX, box.posX1, 1e-6, "box posX1");
        assertEquals(maxX, box.posX2, 1e-6, "box posX2");
        assertEquals(minY, box.posY1, 1e-6, "box posY1");
        assertEquals(maxY, box.posY2, 1e-6, "box posY2");
        assertEquals(minZ, box.posZ1, 1e-6, "box posZ1");
        assertEquals(maxZ, box.posZ2, 1e-6, "box posZ2");
    }

    private static TexturedQuad assertFaceBounds(TexturedQuad[] quads, int axis, double plane,
            double minX, double maxX, double minY, double maxY,
            double minZ, double maxZ) {
        TexturedQuad quad = faceQuad(quads, axis, plane);
        assertTrue(quad != null, "face quad present on plane " + plane);
        double actualMinX = Double.POSITIVE_INFINITY;
        double actualMaxX = Double.NEGATIVE_INFINITY;
        double actualMinY = Double.POSITIVE_INFINITY;
        double actualMaxY = Double.NEGATIVE_INFINITY;
        double actualMinZ = Double.POSITIVE_INFINITY;
        double actualMaxZ = Double.NEGATIVE_INFINITY;
        for (PositionTextureVertex vertex : quad.vertexPositions) {
            actualMinX = Math.min(actualMinX, vertex.vector3D.x);
            actualMaxX = Math.max(actualMaxX, vertex.vector3D.x);
            actualMinY = Math.min(actualMinY, vertex.vector3D.y);
            actualMaxY = Math.max(actualMaxY, vertex.vector3D.y);
            actualMinZ = Math.min(actualMinZ, vertex.vector3D.z);
            actualMaxZ = Math.max(actualMaxZ, vertex.vector3D.z);
        }
        assertEquals(minX, actualMinX, 1e-6, "quad min x");
        assertEquals(maxX, actualMaxX, 1e-6, "quad max x");
        assertEquals(minY, actualMinY, 1e-6, "quad min y");
        assertEquals(maxY, actualMaxY, 1e-6, "quad max y");
        assertEquals(minZ, actualMinZ, 1e-6, "quad min z");
        assertEquals(maxZ, actualMaxZ, 1e-6, "quad max z");
        return quad;
    }

    private static TexturedQuad faceQuad(TexturedQuad[] quads, int axis, double plane) {
        for (TexturedQuad quad : quads) {
            // A face with no authored UV collapses onto one corner, so it
            // lies on every plane through that corner; it is not the face
            // being looked for.
            PositionTextureVertex first = quad.vertexPositions[0];
            boolean degenerate = true;
            for (PositionTextureVertex vertex : quad.vertexPositions) {
                degenerate &= vertex.vector3D.x == first.vector3D.x
                        && vertex.vector3D.y == first.vector3D.y
                        && vertex.vector3D.z == first.vector3D.z;
            }
            if (degenerate) {
                continue;
            }
            boolean onPlane = true;
            for (PositionTextureVertex vertex : quad.vertexPositions) {
                double value = axis == 0 ? vertex.vector3D.x
                        : axis == 1 ? vertex.vector3D.y : vertex.vector3D.z;
                onPlane &= value == plane;
            }
            if (onPlane) {
                return quad;
            }
        }
        return null;
    }

    private static float minU(TexturedQuad quad) {
        float min = Float.POSITIVE_INFINITY;
        for (PositionTextureVertex v : quad.vertexPositions) {
            min = Math.min(min, v.texturePositionX);
        }
        return min;
    }

    private static float maxU(TexturedQuad quad) {
        float max = Float.NEGATIVE_INFINITY;
        for (PositionTextureVertex v : quad.vertexPositions) {
            max = Math.max(max, v.texturePositionX);
        }
        return max;
    }

    private static float minV(TexturedQuad quad) {
        float min = Float.POSITIVE_INFINITY;
        for (PositionTextureVertex v : quad.vertexPositions) {
            min = Math.min(min, v.texturePositionY);
        }
        return min;
    }

    private static float maxV(TexturedQuad quad) {
        float max = Float.NEGATIVE_INFINITY;
        for (PositionTextureVertex v : quad.vertexPositions) {
            max = Math.max(max, v.texturePositionY);
        }
        return max;
    }

    private static TexturedQuad[] quadsOf(ModelBox box) throws Exception {
        for (String name : new String[] {"quadList", "field_78254_i"}) {
            try {
                Field field = ModelBox.class.getDeclaredField(name);
                field.setAccessible(true);
                return (TexturedQuad[]) field.get(box);
            } catch (NoSuchFieldException ignored) {
                // Dev MCP name, then production SRG name.
            }
        }
        throw new IllegalStateException("ModelBox.quadList not found");
    }
}
