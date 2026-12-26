package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The parser refuses non-finite JSON numbers, but the {@code invertAxis} adjustment
 * {@code -coordinate - size} combines two finite inputs and could overflow past
 * {@link Float#MAX_VALUE}, freezing a box or sprite at {@code Infinity}. The records
 * likewise froze any directly built non-finite geometry, and a {@link CemBox} whose
 * {@code perFaceUv} flag disagreed with its face UVs. All are now refused: at parse
 * time as a {@link CemParseException} naming {@code coordinates}, so the pack scan
 * skips the model, and in the records for direct construction.
 */
class CemBoxSpriteFiniteGeometryContractTest {

    private static String model(String partBody) {
        return "{\"models\":[{\"part\":\"head\",\"id\":\"h\"," + partBody + "}]}";
    }

    @Test
    void boxInvertAxisOverflowIsRefusedAtParse() {
        for (String jem : new String[] {
                model("\"invertAxis\":\"x\",\"boxes\":[{\"coordinates\":[3e38,0,0,3e38,1,1]}]"),
                model("\"invertAxis\":\"y\",\"boxes\":[{\"coordinates\":[0,-3e38,0,1,-3e38,1],"
                        + "\"textureOffset\":[0,0]}]"),
                model("\"submodels\":[{\"id\":\"s\",\"invertAxis\":\"z\","
                        + "\"boxes\":[{\"coordinates\":[0,0,3e38,1,1,3e38]}]}]")}) {
            CemParseException e = assertThrows(CemParseException.class,
                    () -> CemModelParser.parse("test", jem), jem);
            assertTrue(e.getMessage().contains("'coordinates'"), jem + ": " + e.getMessage());
        }
    }

    @Test
    void spriteInvertAxisOverflowIsRefusedAtParse() {
        CemParseException e = assertThrows(CemParseException.class, () -> CemModelParser.parse(
                "test", model("\"invertAxis\":\"x\",\"sprites\":[{\"textureOffset\":[0,0],"
                        + "\"coordinates\":[3e38,0,0,3e38,1,1]}]")));
        assertTrue(e.getMessage().contains("'coordinates'"), e.getMessage());
    }

    @Test
    void largeButFiniteInvertedGeometryStillLoads() {
        // -1e38 - 1e38 = -2e38, inside the float range; without invertAxis the same
        // coordinates are stored as declared.
        CemProgram p = CemModelParser.parse("test", model(
                "\"invertAxis\":\"x\",\"boxes\":[{\"coordinates\":[1e38,0,0,1e38,1,1]}],"
                        + "\"sprites\":[{\"textureOffset\":[0,0],"
                        + "\"coordinates\":[1,2,3,4,5,6]}]"));
        CemPart part = p.models().get(0).customPart();
        assertEquals(-2e38f, part.boxes().get(0).x());
        assertEquals(-5f, part.sprites().get(0).x());
        assertEquals(2f, part.sprites().get(0).y());
    }

    @Test
    void directlyBuiltNonFiniteGeometryIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new CemBox(Float.NEGATIVE_INFINITY, 0f, 0f, 1f, 1f, 1f, 0f,
                        false, 0, 0, null, false, false));
        assertTrue(e.getMessage().contains("x"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new CemBox(0f, 0f, 0f, Float.NaN, 1f, 1f, 0f,
                        false, 0, 0, null, false, false));
        assertThrows(IllegalArgumentException.class,
                () -> new CemBox.FaceUv(0f, 0f, Float.POSITIVE_INFINITY, 1f));
        assertThrows(IllegalArgumentException.class,
                () -> new CemSprite(0, 0, 0f, Float.NaN, 0f, 1f, 1f, 1f, 0f));
    }

    @Test
    void perFaceUvFlagMustAgreeWithFaceUvs() {
        CemBox.FaceUvs uvs = new CemBox.FaceUvs(null, null, null, null, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> new CemBox(0f, 0f, 0f, 1f, 1f, 1f, 0f,
                        true, 0, 0, null, false, false));
        assertThrows(IllegalArgumentException.class,
                () -> new CemBox(0f, 0f, 0f, 1f, 1f, 1f, 0f,
                        false, 0, 0, uvs, false, false));
        assertEquals(uvs, new CemBox(0f, 0f, 0f, 1f, 1f, 1f, 0f,
                true, 0, 0, uvs, false, false).faceUvs());
    }
}
