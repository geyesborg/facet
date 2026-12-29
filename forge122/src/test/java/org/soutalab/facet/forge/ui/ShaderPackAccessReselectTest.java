package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.pack.PackActivationMachine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Re-clicking the selected shader pack (#2201): when the pack is already
 * the synced selection and ACTIVE, {@code selectPack} must be a no-op, or
 * the forced re-sync clears the pending option values (discarding
 * unapplied edits) and recompiles for no state change. The decision is the
 * pure {@code isRedundantReselection} predicate, exercised here directly;
 * every state that must keep the forced re-sync - above all the ruling Q-A
 * release of FAILED / COMPILE_FAILED by explicit re-selection - is pinned
 * to {@code false}.
 *
 * <p>The FAILED / COMPILE_FAILED re-selection is also the retry route
 * after a failed Apply (#4062): the sync it forces re-seeds the pending
 * option values from the saved overrides, which used to silently discard
 * the edits that failed. {@code shouldPreservePendingOnReselect} pins
 * exactly the routes where the pending overlay is carried across that
 * re-seed instead; the activation still compiles from the saved
 * baseline, so preserved edits are never compiled early.
 */
class ShaderPackAccessReselectTest {

    @Test
    void reselectingTheSyncedActivePackIsRedundant() {
        assertTrue(ShaderPackAccess.isRedundantReselection(
                "TestPack", "TestPack", "TestPack",
                PackActivationMachine.State.ACTIVE),
                "the synced, active pack re-selected is a no-op, so pending "
                        + "edits survive and nothing recompiles");
    }

    @Test
    void failedStatesKeepTheExplicitReselectionRelease() {
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", "TestPack", "TestPack",
                PackActivationMachine.State.FAILED),
                "FAILED is released by explicit re-selection (ruling Q-A)");
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", "TestPack", null,
                PackActivationMachine.State.COMPILE_FAILED),
                "COMPILE_FAILED is released by explicit re-selection (ruling Q-A)");
    }

    @Test
    void backoffAndOffKeepTheForcedResync() {
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", "TestPack", "TestPack",
                PackActivationMachine.State.BACKOFF),
                "BACKOFF re-selection still forces the re-sync");
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "", "", null, PackActivationMachine.State.OFF),
                "re-selecting off is not the ACTIVE no-op");
    }

    @Test
    void aDifferentOrUnsyncedSelectionIsNeverRedundant() {
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "OtherPack", "TestPack", "TestPack",
                PackActivationMachine.State.ACTIVE),
                "selecting a different pack always syncs");
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", null, "TestPack",
                PackActivationMachine.State.ACTIVE),
                "a selection that was never synced always syncs");
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", "OtherPack", "TestPack",
                PackActivationMachine.State.ACTIVE),
                "a selection that is not the synced one always syncs");
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", "TestPack", null,
                PackActivationMachine.State.ACTIVE),
                "no pack held active means the sync must run");
        assertFalse(ShaderPackAccess.isRedundantReselection(
                "TestPack", "TestPack", "OtherPack",
                PackActivationMachine.State.ACTIVE),
                "a different pack held active means the sync must run");
    }

    @Test
    void reselectingAFailedPackPreservesThePendingEdits() {
        assertTrue(ShaderPackAccess.shouldPreservePendingOnReselect(
                "TestPack", "TestPack",
                PackActivationMachine.State.COMPILE_FAILED),
                "re-selecting the compile-failed pack is the retry route "
                        + "after a failed Apply, so its pending edits survive "
                        + "the re-seed instead of vanishing silently");
        assertTrue(ShaderPackAccess.shouldPreservePendingOnReselect(
                "TestPack", "TestPack",
                PackActivationMachine.State.FAILED),
                "the terminal FAILED state releases the same way, with the "
                        + "same pending edits at stake");
    }

    @Test
    void otherRoutesKeepThePlainReseed() {
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                "OtherPack", "TestPack",
                PackActivationMachine.State.COMPILE_FAILED),
                "switching to a different pack re-seeds from that pack's "
                        + "saved overrides, never carrying the failed pack's edits");
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                "TestPack", null,
                PackActivationMachine.State.COMPILE_FAILED),
                "no retained selection means the initial load, which seeds "
                        + "from the saved overrides alone");
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                "", "TestPack",
                PackActivationMachine.State.COMPILE_FAILED),
                "selecting Off clears the pending overlay");
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                null, "TestPack",
                PackActivationMachine.State.COMPILE_FAILED),
                "a null selection never preserves");
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                "TestPack", "TestPack",
                PackActivationMachine.State.ACTIVE),
                "ACTIVE re-selection is the redundant no-op, which already "
                        + "preserves edits without a re-seed");
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                "TestPack", "TestPack",
                PackActivationMachine.State.BACKOFF),
                "BACKOFF retries automatically and never re-seeds");
        assertFalse(ShaderPackAccess.shouldPreservePendingOnReselect(
                "TestPack", "TestPack",
                PackActivationMachine.State.OFF),
                "OFF holds no pending edits to preserve");
    }
}
