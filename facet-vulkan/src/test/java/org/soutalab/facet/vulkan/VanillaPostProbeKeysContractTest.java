package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 120 (#1822): {@code VanillaPostExecutor.prepare} runs per post pass
 * per frame and probed its block and pipeline tables by allocating a fresh
 * {@code LayoutKey} record (twice on the uniform-buffer route) and a fresh
 * {@code PipelineKey} record, each through a capturing {@code computeIfAbsent}
 * lambda, on cache hits too. Both keys are now mutable probe classes in the
 * Lane4 idiom: one reusable probe per table answers the hit path get-first,
 * and only a miss stores a fresh snapshot. Equality stays field-for-field,
 * exactly the records they replace.
 */
class VanillaPostProbeKeysContractTest {

    @Test
    void layoutProbeHitsAndSeparatesExactly() {
        Map<VanillaPostExecutor.LayoutKey, String> table = new HashMap<>();
        VanillaPostExecutor.LayoutKey probe = new VanillaPostExecutor.LayoutKey();

        assertNull(table.get(probe.set("spider", false)), "absent answers null");
        table.put(probe.snapshot(), "push");
        table.put(probe.set("spider", true).snapshot(), "ubo");

        assertEquals("push", table.get(probe.set("spider", false)),
                "the same program and route hits through the reused probe");
        assertEquals("ubo", table.get(probe.set("spider", true)),
                "the uniform-buffer route is a different block");
        assertNull(table.get(probe.set("blur", false)), "a different program separates");
        assertEquals("push", table.get(probe.set("spider", false)),
                "re-setting the probe never moved the stored snapshots");
        assertEquals(2, table.size(), "probing stored nothing");
    }

    @Test
    void pipelineProbeHitsAndSeparatesExactly() {
        Map<VanillaPostExecutor.PipelineKey, String> table = new HashMap<>();
        VanillaPostExecutor.PipelineKey probe = new VanillaPostExecutor.PipelineKey();

        assertNull(table.get(probe.set("blur", 44, 84)), "absent answers null");
        String pipeline = "pipeline";
        table.put(probe.snapshot(), pipeline);

        assertSame(pipeline, table.get(probe.set("blur", 44, 84)),
                "the same program, format and push size hits through the reused probe");
        assertNull(table.get(probe.set("bits", 44, 84)), "a different program separates");
        assertNull(table.get(probe.set("blur", 43, 84)), "a different format separates");
        assertNull(table.get(probe.set("blur", 44, 0)),
                "the uniform-buffer route's zero push size separates");
        assertSame(pipeline, table.get(probe.set("blur", 44, 84)),
                "re-setting the probe never moved the stored snapshot");
        assertEquals(1, table.size(), "probing stored nothing");
    }

    @Test
    void probeEqualityMatchesTheRecordsItReplaces() {
        VanillaPostExecutor.LayoutKey layout = new VanillaPostExecutor.LayoutKey().set("invert", false);
        assertEquals(layout, layout.snapshot());
        assertEquals(layout.hashCode(), layout.snapshot().hashCode());
        assertNotEquals(layout, new VanillaPostExecutor.LayoutKey().set("invert", true));
        assertNotEquals(layout, "invert", "a key never equals a bare program name");

        VanillaPostExecutor.PipelineKey pipeline =
                new VanillaPostExecutor.PipelineKey().set("invert", 44, 84);
        assertEquals(pipeline, pipeline.snapshot());
        assertEquals(pipeline.hashCode(), pipeline.snapshot().hashCode());
        assertNotEquals(pipeline, new VanillaPostExecutor.PipelineKey().set("invert", 44, 85));
        assertNotEquals(pipeline, layout, "the two key kinds never alias");
    }
}
