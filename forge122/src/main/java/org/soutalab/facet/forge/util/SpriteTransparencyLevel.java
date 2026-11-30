package org.soutalab.facet.forge.util;

public enum SpriteTransparencyLevel {
    OPAQUE,
    TRANSPARENT,
    TRANSLUCENT;

    /**
     * {@return whichever level has a higher ordinal, i.e. requires a better render pass}
     */
    public SpriteTransparencyLevel chooseNextLevel(SpriteTransparencyLevel level) {
        return level.ordinal() >= this.ordinal() ? level : this;
    }

    public static SpriteTransparencyLevel of(boolean hasTransparent, boolean hasTranslucent) {
        return hasTranslucent ? TRANSLUCENT : hasTransparent ? TRANSPARENT : OPAQUE;
    }

    public interface Holder {
        SpriteTransparencyLevel embeddium$getTransparencyLevel();

        static SpriteTransparencyLevel getTransparencyLevel(Object o) {
            return ((Holder)o).embeddium$getTransparencyLevel();
        }
    }
}
