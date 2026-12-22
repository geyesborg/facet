package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A part {@code texture} made only of Unicode whitespace (or FS-GS-RS-US)
 * is a literal sheet name, not an absent one: only an ASCII-blank texture
 * inherits the parent/root sheet. {@code String.isBlank} also accepts the
 * Unicode/control forms, so such a part silently inherited the parent
 * sheet instead of keeping its own differing sheet.
 */
class CemTextureUnicodeWhitespaceContractTest {

    private static String partTexture(String textureJson) {
        String jem = "{ \"texture\": \"root_sheet\", \"models\": [ { \"part\": \"head\", \"id\": \"h\""
                + (textureJson == null ? "" : ", \"texture\": " + textureJson)
                + ", \"submodels\": [ { \"id\": \"hat\" } ] } ] }";
        return CemModelParser.parse("kind", jem).models().get(0).customPart().texture();
    }

    private static String submodelTexture(String textureJson) {
        String jem = "{ \"texture\": \"root_sheet\", \"models\": [ { \"part\": \"head\", \"id\": \"h\""
                + ", \"texture\": " + textureJson
                + ", \"submodels\": [ { \"id\": \"hat\" } ] } ] }";
        return CemModelParser.parse("kind", jem).models().get(0).customPart()
                .submodels().get(0).texture();
    }

    @Test
    void unicodeWhitespaceOnlyTextureIsLiteralNotInherited() {
        assertEquals("\u2003", partTexture("\"\\u2003\""));
        assertEquals("\u001c", partTexture("\"\\u001c\""));
        assertEquals("\u2003", submodelTexture("\"\\u2003\""),
                "a submodel inherits the literal Unicode-whitespace sheet");
    }

    @Test
    void asciiBlankAndAbsentTextureStillInherit() {
        assertEquals("root_sheet", partTexture(null));
        assertEquals("root_sheet", partTexture("\"\""));
        assertEquals("root_sheet", partTexture("\"  \\t\\u000b\\f\""));
        assertEquals("head_sheet", partTexture("\"head_sheet\""));
        assertEquals(" head_sheet ", partTexture("\" head_sheet \""),
                "a padded name is kept verbatim");
    }
}
