package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativePassRegistry.NativePassSpec;
import org.soutalab.facet.vulkan.NativePassRegistry.PassStage;
import org.soutalab.facet.vulkan.NativePassRegistry.PassState;
import org.soutalab.facet.vulkan.NativePassRegistry.RegisteredPass;
import org.soutalab.facet.vulkan.RenderTargetRegistry.NamedTargetSpec;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetClearPolicy;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetFormatClass;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetSizing;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code passesFor} used to hand out an unmodifiable view of the live
 * per-stage list: a list the executor (or any caller) held grew when the
 * next pass registered and emptied on {@code clear()}, and iterating it
 * across either write was a concurrent modification. The stage table is
 * now replaced whole on register/clear (both cold paths), so a held list
 * is a snapshot and the per-frame read allocates nothing.
 */
class NativePassRegistryStageSnapshotContractTest {

    private static NativePassRegistry registryWithTargets() {
        RenderTargetRegistry targets = new RenderTargetRegistry();
        for (String name : List.of("src", "dst_one", "dst_two")) {
            targets.declareNamedTarget(NamedTargetSpec.color(name, TargetFormatClass.RGBA8_UNORM,
                    TargetSizing.scaled(1.0f), TargetClearPolicy.CLEAR_EACH_FRAME));
        }
        // Stub compiler: every stage "compiles" to the same three bytes.
        return new NativePassRegistry(targets, (source, vertex) -> new byte[]{1, 2, 3});
    }

    private static NativePassSpec spec(String name, String output) {
        return new NativePassSpec(name, "void main() {}", "void main() {}",
                List.of("src"), output, PassState.opaqueFullscreen(), PassStage.BEFORE_PRESENT);
    }

    @Test
    void heldStageListIsASnapshotAcrossRegisterAndClear() {
        NativePassRegistry passes = registryWithTargets();
        RegisteredPass first = passes.register(spec("pass_one", "dst_one"));

        List<RegisteredPass> held = passes.passesFor(PassStage.BEFORE_PRESENT);
        assertEquals(List.of(first), held);
        assertThrows(UnsupportedOperationException.class, () -> held.add(first));

        RegisteredPass second = passes.register(spec("pass_two", "dst_two"));
        assertEquals(List.of(first), held, "a later register must not grow a held list");
        assertEquals(List.of(first, second), passes.passesFor(PassStage.BEFORE_PRESENT));

        passes.clear();
        assertEquals(List.of(first), held, "clear must not empty a held list");
        assertTrue(passes.passesFor(PassStage.BEFORE_PRESENT).isEmpty());
        assertFalse(passes.hasPassesFor(PassStage.BEFORE_PRESENT));
    }

    @Test
    void emptyAndNullStagesStayEmptySnapshots() {
        NativePassRegistry passes = registryWithTargets();
        List<RegisteredPass> empty = passes.passesFor(PassStage.AFTER_SHADOW);
        assertTrue(empty.isEmpty());
        assertTrue(passes.passesFor(null).isEmpty());

        passes.register(spec("pass_one", "dst_one"));
        assertTrue(empty.isEmpty(), "registering elsewhere must not move an empty snapshot");
        assertTrue(passes.passesFor(PassStage.AFTER_SHADOW).isEmpty());
    }
}
