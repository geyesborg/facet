package org.soutalab.facet.impl.font;

import java.io.FilterInputStream;
import java.io.IOException;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

/** Adapts the game's enabled resource stack to the bitmap font reader. */
public final class FontPackResources {
    private FontPackResources() {}

    public static PackFont.Page load(IResourceManager manager, ResourceLocation base) {
        return PackFont.load(base.getPath(), path -> {
            IResource resource = manager.getResource(new ResourceLocation(base.getNamespace(), path));
            return new FilterInputStream(resource.getInputStream()) {
                @Override
                public void close() throws IOException {
                    resource.close();
                }
            };
        });
    }
}
