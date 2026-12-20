package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A CTM rule carrying {@code name=} or {@code ctm.*} keys is a form Facet
 * does not implement and is refused whole — but it used to land in
 * {@code skipped()} only, which the caller logs at debug, so the pack
 * half-applied with no visible reason. The refusal now names the
 * offending key(s) in {@code refusals()}, like a CIT refusal.
 */
class CtmUnimplementedKeyRefusalContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void nameKeyRefusedWithReason() throws IOException {
        var result = scan(Map.of("rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=stone\nname=glass\n"));
        assertEquals(0, result.index().ctmRules().size());
        assertEquals(1, result.skipped().size());
        String reason = result.refusals().get(result.skipped().get(0));
        assertTrue(reason != null && reason.contains("[name]"), String.valueOf(reason));
    }

    @Test
    void ctmDotKeysRefusedNamingEveryKeySorted() throws IOException {
        var result = scan(Map.of("rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=stone\nctm.method=ctm\nname=glass\nctm.tiles=0-46\n"));
        assertEquals(0, result.index().ctmRules().size());
        String reason = result.refusals().values().iterator().next();
        assertTrue(reason.contains("[ctm.method, ctm.tiles, name]"), reason);
    }

    @Test
    void plainRuleUnaffected() throws IOException {
        var result = scan(Map.of("rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=stone\n"));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertTrue(result.refusals().isEmpty(), result.refusals().toString());
    }
}
