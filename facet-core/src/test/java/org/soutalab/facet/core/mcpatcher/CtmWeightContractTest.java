package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * {@code weight=} is a CTM rule priority (the CIT ordering): the highest
 * weight is checked first and alphabetical file order breaks ties, within
 * the grammar's tile-matched-before-block-matched precedence. It is not
 * {@code weights=}, which weights the random method's tiles.
 */
class CtmWeightContractTest {

    private static CtmResolver resolver(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return new CtmResolver(McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index());
    }

    private static String winner(CtmResolver resolver) {
        Optional<CtmResolver.Resolved> resolved = resolver.resolve(new CtmResolver.FaceQuery(
                "minecraft:blocks/stone", "minecraft:stone", "north", null, 64, 0,
                0, 64, 0, 2, 0L, 0, 0));
        assertTrue(resolved.isPresent());
        return resolved.get().tile().path();
    }

    @Test
    void higherWeightWinsOverAlphabeticalOrder() throws IOException {
        CtmResolver resolver = resolver(Map.of(
                "a.properties", "method=fixed\ntiles=aaa\nmatchBlocks=stone\nweight=1\n",
                "z.properties", "method=fixed\ntiles=zzz\nmatchBlocks=stone\nweight=5\n"));
        assertEquals("assets/minecraft/mcpatcher/ctm/zzz.png", winner(resolver));
    }

    @Test
    void alphabeticalOrderBreaksWeightTiesAndNegativeWeightLosesToDefault() throws IOException {
        CtmResolver tied = resolver(Map.of(
                "b.properties", "method=fixed\ntiles=bbb\nmatchBlocks=stone\nweight=2\n",
                "a.properties", "method=fixed\ntiles=aaa\nmatchBlocks=stone\nweight=2\n"));
        assertEquals("assets/minecraft/mcpatcher/ctm/aaa.png", winner(tied));

        CtmResolver negative = resolver(Map.of(
                "a.properties", "method=fixed\ntiles=aaa\nmatchBlocks=stone\nweight=-1\n",
                "z.properties", "method=fixed\ntiles=zzz\nmatchBlocks=stone\n"));
        assertEquals("assets/minecraft/mcpatcher/ctm/zzz.png", winner(negative),
                "an absent weight is 0, above a negative one");
    }

    @Test
    void tileMatchedRulesStillBeatBlockMatchedOnes() throws IOException {
        CtmResolver resolver = resolver(Map.of(
                "a.properties", "method=fixed\ntiles=blocktile\nmatchBlocks=stone\nweight=99\n",
                "z.properties", "method=fixed\ntiles=tiletile\nmatchTiles=stone\n"));
        assertEquals("assets/minecraft/mcpatcher/ctm/tiletile.png", winner(resolver),
                "weight orders rules within the tile/block precedence, not across it");
    }
}
