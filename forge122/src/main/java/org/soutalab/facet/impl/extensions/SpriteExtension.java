package org.soutalab.facet.impl.extensions;

public interface SpriteExtension {
    void celeritas$markActive();
    boolean celeritas$shouldUpdate();

    /**
     * Monotonic counter incremented each time this sprite's animation ticks
     * ({@code TextureAtlasSprite#updateAnimation}), used as an animation-phase key by
     * {@code GuiItemBakeController}.
     */
    default int facet$animationGeneration() {
        return 0;
    }
}
