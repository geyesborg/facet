package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

/**
 * Contract test for #6232: clearing cached banner/shield textures after a
 * dye-table swap or restore works under both shipped SRG field names
 * ({@code field_187479_a}, {@code field_187484_b}) and MCP dev names
 * ({@code cacheMap}, {@code textureLocation}).
 */
class CustomColorBannerCacheInvalidationTest {

    static final class SrgEntry {
        final ResourceLocation field_187484_b;

        SrgEntry(ResourceLocation loc) {
            this.field_187484_b = loc;
        }
    }

    static final class SrgCache {
        final Map<String, SrgEntry> field_187479_a = new LinkedHashMap<>();
    }

    static final class McpEntry {
        final ResourceLocation textureLocation;

        McpEntry(ResourceLocation loc) {
            this.textureLocation = loc;
        }
    }

    static final class McpCache {
        final Map<String, McpEntry> cacheMap = new LinkedHashMap<>();
    }

    @Test
    void clearsAndDeletesEntriesUnderSrgFieldNames() {
        SrgCache cache = new SrgCache();
        ResourceLocation first = new ResourceLocation("minecraft", "b_red");
        ResourceLocation second = new ResourceLocation("minecraft", "b_blue");
        cache.field_187479_a.put("B1", new SrgEntry(first));
        cache.field_187479_a.put("B2", new SrgEntry(second));

        List<ResourceLocation> deleted = new ArrayList<>();
        int cleared = CustomColorTableSwap.invalidateBannerCache(cache, deleted::add);

        assertEquals(2, cleared);
        assertEquals(List.of(first, second), deleted);
        assertTrue(cache.field_187479_a.isEmpty());
    }

    @Test
    void clearsAndDeletesEntriesUnderMcpFieldNames() {
        McpCache cache = new McpCache();
        ResourceLocation loc = new ResourceLocation("minecraft", "s_red");
        cache.cacheMap.put("S1", new McpEntry(loc));

        List<ResourceLocation> deleted = new ArrayList<>();
        int cleared = CustomColorTableSwap.invalidateBannerCache(cache, deleted::add);

        assertEquals(1, cleared);
        assertEquals(List.of(loc), deleted);
        assertTrue(cache.cacheMap.isEmpty());
    }

    @Test
    void nullCacheOrDeleteCallbackIsSafe() {
        assertEquals(0, CustomColorTableSwap.invalidateBannerCache(null, null));
        McpCache cache = new McpCache();
        cache.cacheMap.put("S1", new McpEntry(new ResourceLocation("minecraft", "s_red")));
        assertEquals(1, CustomColorTableSwap.invalidateBannerCache(cache, null));
        assertTrue(cache.cacheMap.isEmpty());
    }
}
