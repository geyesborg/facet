package org.soutalab.facet.glcompat.states;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLStateManager;
import org.lwjgl.opengl.GL11;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

public class BooleanState implements ISettableState<BooleanState> {
    protected final int glCap;
    protected final boolean ffpStateOnly;

     protected boolean enabled;
    protected boolean stateUnknown;

    public BooleanState(int glCap) {
        this(glCap, false);
    }

    public BooleanState(int glCap, boolean ffpStateOnly) {
        this.glCap = glCap;
        this.ffpStateOnly = ffpStateOnly;
    }

    public void setUnknownState() {
        stateUnknown = true;
    }

    protected boolean tracksStateWhenCacheBypassed() {
        return false;
    }

    protected boolean forwardsToBackend() {
        return !ffpStateOnly;
    }

    /** Re-applies the cached enable state to the backend; used when replaying state onto a fresh GL context. */
    public void applyToBackend() {
        if (!forwardsToBackend()) return;
        if (enabled) {
            EXECUTOR.enable(glCap);
        } else {
            EXECUTOR.disable(glCap);
        }
    }

    public void disable() {
        this.setEnabled(false);
    }

    public void enable() {
        this.setEnabled(true);
    }

    public void setEnabled(boolean enabled) {
        final boolean bypass = GLStateManager.shouldBypassCache();
        if (stateUnknown || bypass || enabled != this.enabled || (this.glCap == GL11.GL_BLEND && GLStateManager.vendorIsAMD() && GLStateManager.isPoppingAttributes())) {
            GLStateManager.beforeUncapturedCapabilityChange(glCap);
            stateUnknown = false;
            if (!bypass || tracksStateWhenCacheBypassed()) {
                this.enabled = enabled;
                onEnabledChanged();
            }
            if (forwardsToBackend()) {
                if (enabled) {
                    EXECUTOR.enable(this.glCap);
                } else {
                    EXECUTOR.disable(this.glCap);
                }
            }
        }
    }

    protected void onEnabledChanged() {}

    @Override
    public BooleanState set(BooleanState state) {
        this.enabled = state.enabled;
        // The unknown mark is part of the frozen state: a state whose
        // cached value was never confirmed must not read as confirmed
        // after a set/copy, or the next setEnabled trusts a value the
        // backend may not hold and skips forwarding it.
        this.stateUnknown = state.stateUnknown;
        return this;
    }

    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof BooleanState booleanState)) return false;
        // Compare the whole frozen identity, not just the enable bit:
        // a different cap, an ffp-only state (which never forwards to
        // the backend), or an unconfirmed cached value is not the same
        // state even when the enable bit happens to match.
        return glCap == booleanState.glCap
            && ffpStateOnly == booleanState.ffpStateOnly
            && enabled == booleanState.enabled
            && stateUnknown == booleanState.stateUnknown;
    }

    @Override
    public BooleanState copy() {
        // Keep the ffp-only flag: dropping it made the copy forward
        // enable/disable to the backend for a state that must stay
        // fixed-function only (e.g. the texture-unit stacks).
        return new BooleanState(this.glCap, this.ffpStateOnly).set(this);
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public boolean isEnabled() { return enabled; }
}
