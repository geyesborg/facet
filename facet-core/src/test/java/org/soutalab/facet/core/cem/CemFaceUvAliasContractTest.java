package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * OptiFine's {@code cem_part} documents {@code uvFront}/{@code uvBack}/{@code uvLeft}/
 * {@code uvRight} as aliases of {@code uvNorth}/{@code uvSouth}/{@code uvWest}/{@code uvEast}
 * (present since the individual-face-UV doc of 2016-09-23). They were ignored, so an
 * alias-only box parsed with null faces. The alias now reads as its canonical face; when
 * both spellings are present the canonical key wins.
 */
class CemFaceUvAliasContractTest {

    private static CemBox.FaceUvs faces(String boxFields) {
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "h",
                      "boxes": [
                        { "coordinates": [0, 0, 0, 2, 2, 2], %s }
                      ]
                    }
                  ]
                }
                """.formatted(boxFields);
        CemBox box = CemModelParser.parse("test", jem).models().get(0).customPart().boxes().get(0);
        return box.faceUvs();
    }

    private static CemBox.FaceUv uv(float a, float b, float c, float d) {
        return new CemBox.FaceUv(a, b, c, d);
    }

    @Test
    void aliasOnlyBoxReadsEachAliasAsItsCanonicalFace() {
        CemBox.FaceUvs f = faces("""
                "uvFront": [1, 2, 3, 4], "uvBack": [5, 6, 7, 8],
                "uvLeft": [9, 10, 11, 12], "uvRight": [13, 14, 15, 16],
                "uvUp": [17, 18, 19, 20], "uvDown": [21, 22, 23, 24]""");
        assertEquals(uv(1, 2, 3, 4), f.north());
        assertEquals(uv(5, 6, 7, 8), f.south());
        assertEquals(uv(9, 10, 11, 12), f.west());
        assertEquals(uv(13, 14, 15, 16), f.east());
        assertEquals(uv(17, 18, 19, 20), f.up());
        assertEquals(uv(21, 22, 23, 24), f.down());
    }

    @Test
    void canonicalOnlyBoxIsUnchanged() {
        CemBox.FaceUvs f = faces("""
                "uvNorth": [1, 2, 3, 4], "uvSouth": [5, 6, 7, 8],
                "uvWest": [9, 10, 11, 12], "uvEast": [13, 14, 15, 16]""");
        assertEquals(uv(1, 2, 3, 4), f.north());
        assertEquals(uv(5, 6, 7, 8), f.south());
        assertEquals(uv(9, 10, 11, 12), f.west());
        assertEquals(uv(13, 14, 15, 16), f.east());
        assertNull(f.up());
        assertNull(f.down());
    }

    @Test
    void whenBothSpellingsArePresentTheCanonicalKeyWins() {
        CemBox.FaceUvs f = faces("""
                "uvNorth": [1, 2, 3, 4], "uvFront": [90, 91, 92, 93],
                "uvBack": [5, 6, 7, 8]""");
        assertEquals(uv(1, 2, 3, 4), f.north(), "uvNorth wins over uvFront");
        assertEquals(uv(5, 6, 7, 8), f.south(), "uvBack alone still reads as south");
    }

    @Test
    void aNullCanonicalKeyFallsBackToTheAlias() {
        CemBox.FaceUvs f = faces("\"uvNorth\": null, \"uvFront\": [1, 2, 3, 4]");
        assertEquals(uv(1, 2, 3, 4), f.north());
    }
}
