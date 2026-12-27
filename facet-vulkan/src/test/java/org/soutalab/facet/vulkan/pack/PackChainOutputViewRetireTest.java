package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;
import org.soutalab.facet.vulkan.VulkanContext;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A saved fullscreen chain must not outlive the image it draws into.
 *
 * <p>The chain's key names the present image by its view handle, and a driver may give a new view the
 * handle of a destroyed one. Only the views a chain samples were under the retirement check, so after a
 * swapchain rebuild at the same size (a present mode change) an old chain could match the new image and
 * replay its draws into the destroyed one, which left the presented frame without a world. The checks
 * here run the executor's own bookkeeping on an unconstructed instance: it needs no device.
 */
class PackChainOutputViewRetireTest {

    private static final long PRESENT_VIEW = 0x7f1234567890L;
    private static final long OTHER_VIEW = 0x7f1234567abcL;

    private PackFrameExecutor executor;
    private VulkanContext context;
    private long frame;

    @BeforeEach
    void bareExecutor() throws Exception {
        Constructor<VulkanContext> bare = VulkanContext.class.getDeclaredConstructor();
        bare.setAccessible(true);
        this.context = bare.newInstance();
        this.executor = TestInstances.allocate(PackFrameExecutor.class);
        set("context", this.context);
        set("descriptors", TestInstances.allocate(PackDescriptorManager.class));
        set("programs", new LinkedHashMap<>());
        set("graphLiveHandles", new LongOpenHashSet());
        set("graphRetireDrain", new VulkanContext.RetiredViewsDrain());
        set("graphRetireCheckedFrame", -1L);
    }

    @Test
    void aRebuiltPresentImageDropsTheChainsThatDrewIntoTheOldOne() throws Exception {
        saveChainInto(PRESENT_VIEW);
        assertFalse(nextFrameDropsSavedChains(), "nothing was destroyed yet");

        this.context.noteImageViewRetired(PRESENT_VIEW);
        assertTrue(nextFrameDropsSavedChains(), "the image the chain draws into is gone");
        assertFalse(nextFrameDropsSavedChains(), "one rebuild drops the chains once");

        // The new image got the old handle: chains saved for it stay valid until it goes in turn.
        saveChainInto(PRESENT_VIEW);
        assertFalse(nextFrameDropsSavedChains());
        this.context.noteImageViewRetired(PRESENT_VIEW);
        assertTrue(nextFrameDropsSavedChains());
    }

    @Test
    void unrelatedViewsLeaveTheChainsAlone() throws Exception {
        saveChainInto(PRESENT_VIEW);
        this.context.noteImageViewRetired(OTHER_VIEW);
        assertFalse(nextFrameDropsSavedChains(), "other textures come and go without a cost");
    }

    @Test
    void aChainWithoutAFinalPassNamesNoOutput() throws Exception {
        saveChainInto(0L);
        assertTrue(((LongOpenHashSet) get("graphLiveHandles")).isEmpty());
    }

    @Test
    void theSeatsReportAndRecordTheView() throws IOException {
        // Creating and destroying real views needs a device, so the seats themselves are pinned in source.
        assertTrue(read("VulkanSwapchain.java").contains("this.context.noteImageViewRetired(view);\n"
                        + "                    vkDestroyImageView(this.context.device(), view, null);"),
                "a destroyed swapchain view must be reported");
        assertTrue(read("GllessFrameTarget.java").contains("this.context.noteImageViewRetired(this.colorView);\n"
                        + "            vkDestroyImageView(device, this.colorView, null);"),
                "the frame target's own destroyed colour view must be reported");
    }

    @Test
    void replayRequiresTheSameViewDirectionAndLifetime() throws Exception {
        var chain = new PackFrameExecutor.CachedFullscreenChain(null);
        executor.saveChainOutput(chain, PRESENT_VIEW, true);
        assertTrue(executor.matchesChainOutput(chain, PRESENT_VIEW, true));
        assertFalse(executor.matchesChainOutput(chain, PRESENT_VIEW, false));
        assertFalse(executor.matchesChainOutput(chain, OTHER_VIEW, true));

        context.noteImageViewRetired(PRESENT_VIEW);
        assertTrue(nextFrameDropsSavedChains());
        assertFalse(executor.matchesChainOutput(chain, PRESENT_VIEW, true));
        executor.saveChainOutput(chain, PRESENT_VIEW, false);
        assertTrue(executor.matchesChainOutput(chain, PRESENT_VIEW, false));
        assertFalse(executor.matchesChainOutput(chain, PRESENT_VIEW, true));
    }

    private void saveChainInto(long view) {
        executor.saveChainOutput(new PackFrameExecutor.CachedFullscreenChain(null), view, false);
    }

    /** Runs the once-per-frame check; saved chains carry the epoch, so a new epoch drops them. */
    private boolean nextFrameDropsSavedChains() throws Exception {
        long before = (long) get("graphPoolRetires");
        set("currentFrameId", ++this.frame);
        Method check = PackFrameExecutor.class.getDeclaredMethod("checkGraphRetirements");
        check.setAccessible(true);
        check.invoke(this.executor);
        long after = (long) get("graphPoolRetires");
        assertTrue(after - before <= 1L);
        return after != before;
    }

    private void set(String name, Object value) throws Exception {
        Field field = PackFrameExecutor.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(this.executor, value);
    }

    private Object get(String name) throws Exception {
        Field field = PackFrameExecutor.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(this.executor);
    }

    private static String read(String file) throws IOException {
        Path relative = Paths.get("src/main/java/org/soutalab/facet/vulkan", file);
        Path path = Files.exists(relative) ? relative : Paths.get("facet-vulkan").resolve(relative);
        return Files.readString(path).replace("\r\n", "\n");
    }
}
