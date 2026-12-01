package org.soutalab.facet.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.io.IOUtils;
import org.soutalab.facet.vulkan.ResourceTextureSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Installs the resource texture provider for pack custom textures addressed
 * by resource location (hunt H3-05 evidence 4).
 * <p>
 * The pack model cannot read game resources: it lives in the backend module,
 * which does not depend on the game. The provider reads through the live
 * resource manager, so resource packs apply - the Iris semantics for a
 * {@code namespace:path} custom texture. The declared location is tried
 * as-is first and then with the {@code .png} suffix the pack format assumes
 * when the author omits it. Filtering comes from the resource's own
 * {@code .mcmeta} {@code texture} section, the same source the pack-file
 * reader uses; an absent mcmeta keeps the PNG defaults (nearest, repeat).
 */
public final class FacetResourceTextureInstaller {
    private FacetResourceTextureInstaller() {
    }

    public static void install() {
        ResourceTextureSource.install((namespace, location) -> {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.getResourceManager() == null) {
                return null;
            }
            IResourceManager manager = mc.getResourceManager();
            IResource resource = openTexture(manager, namespace, location);
            if (resource == null) {
                return null;
            }
            byte[] bytes;
            try (InputStream in = resource.getInputStream()) {
                bytes = IOUtils.toByteArray(in);
            } catch (java.io.IOException e) {
                return null;
            } finally {
                IOUtils.closeQuietly(resource);
            }
            boolean[] filtering = readFiltering(manager, namespace, location);
            return new ResourceTextureSource.ResourceTexture(bytes, filtering[0], filtering[1]);
        });
    }

    /** The texture resource at the declared location, or at location + ".png". */
    private static IResource openTexture(IResourceManager manager, String namespace, String location) {
        try {
            return manager.getResource(new ResourceLocation(namespace, location));
        } catch (java.io.IOException | RuntimeException notAsDeclared) {
            // fall through to the .png form
        }
        try {
            return manager.getResource(new ResourceLocation(namespace, location + ".png"));
        } catch (java.io.IOException | RuntimeException notFound) {
            return null;
        }
    }

    /** {blur, clamp} from the resource's .mcmeta "texture" section; PNG defaults when absent. */
    private static boolean[] readFiltering(IResourceManager manager, String namespace, String location) {
        boolean blur = false;
        boolean clamp = false;
        String metaPath = (location.endsWith(".png") ? location : location + ".png") + ".mcmeta";
        IResource meta = null;
        try {
            meta = manager.getResource(new ResourceLocation(namespace, metaPath));
            try (InputStream in = meta.getInputStream()) {
                JsonObject root = new JsonParser().parse(
                        new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.has("texture") && root.get("texture").isJsonObject()) {
                    JsonObject texture = root.getAsJsonObject("texture");
                    if (texture.has("blur")) {
                        blur = texture.get("blur").getAsBoolean();
                    }
                    if (texture.has("clamp")) {
                        clamp = texture.get("clamp").getAsBoolean();
                    }
                }
            }
        } catch (java.io.IOException | RuntimeException noMeta) {
            // No readable mcmeta: the PNG defaults stand.
        } finally {
            IOUtils.closeQuietly(meta);
        }
        return new boolean[]{blur, clamp};
    }
}
