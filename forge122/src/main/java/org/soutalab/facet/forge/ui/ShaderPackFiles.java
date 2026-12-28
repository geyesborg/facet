package org.soutalab.facet.forge.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.resources.I18n;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.soutalab.facet.FacetMod;
import org.soutalab.facet.shader.shaderpack.discovery.ShaderpackDirectoryManager;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Queue;

public final class ShaderPackFiles {
    private static final String SDL = "com.cleanroommc.client.sdl.SDL";
    private static boolean dropsAvailable;

    private final Queue<Path> dropped = new ArrayDeque<>();
    private String statusKey;

    // Cleanroom's SDL API is available at runtime, outside the Forge compile classpath.
    public static void registerDropListener() {
        try {
            Class<?> sdl = Class.forName(SDL);
            Class<?> fileEvent = Class.forName("com.cleanroommc.client.sdl.events.DropEvent$File");
            EventBus bus = (EventBus) sdl.getMethod("events").invoke(null);
            bus.register(new DropListener(fileEvent, fileEvent.getMethod("path")));
            dropsAvailable = true;
        } catch (ReflectiveOperationException | LinkageError e) {
            FacetMod.logger().debug("Cleanroom file drops are unavailable", e);
        }
    }

    public record DropListener(Class<?> fileEvent, Method path) {
        // The public Forge registration API accepts Event, whose listener list is
        // inherited by the SDL events. Filter to file drops before looking up the screen.
        @SubscribeEvent
        public void onEvent(Event event) {
            if (!fileEvent.isInstance(event)) {
                return;
            }
            GuiScreen screen = Minecraft.getMinecraft().currentScreen;
            ShaderPackFiles target = switch (screen) {
                case FacetVideoSettingsScreen settings -> settings.shaderPackFiles();
                case FacetShaderPackScreen packs -> packs.shaderPackFiles();
                case null, default -> null;
            };
            if (target != null) {
                try {
                    target.dropped.add((Path) path.invoke(event));
                } catch (ReflectiveOperationException e) {
                    FacetMod.logger().warn("Could not read the dropped shader pack path", e);
                }
            }
        }
    }

    void openFolder() {
        try {
            Path root = Files.createDirectories(ShaderPackAccess.runtime().shaderpacksRoot());
            // Cleanroom routes this through the same SDL opener as Minecraft's file links.
            OpenGlHelper.openFile(root.toFile());
            statusKey = null;
        } catch (IOException e) {
            statusKey = "openFailed";
            FacetMod.logger().warn("Could not open the shader packs folder", e);
        }
    }

    String message() {
        String key = statusKey != null ? statusKey : dropsAvailable ? "dropHint" : "copyHint";
        return I18n.format("facet.options.shaders.files." + key);
    }

    boolean update() {
        // Process outside SDL's event pump, which dispatches while holding the window lock.
        boolean handled = false;
        Path source;
        while ((source = dropped.poll()) != null) {
            handled = true;
            try {
                statusKey = importZip(ShaderPackAccess.runtime().shaderpacksRoot(), source)
                        ? "imported" : "invalidZip";
            } catch (FileAlreadyExistsException e) {
                statusKey = "alreadyExists";
            } catch (IOException e) {
                statusKey = "importFailed";
                FacetMod.logger().warn("Could not import shader pack {}", source, e);
            }
        }
        return handled;
    }

    void clearDrops() {
        dropped.clear();
    }

    // Only the last four characters decide the extension, so fold
    // those in place instead of lowercasing (and, for the capitalised
    // names packs usually carry, copying) the whole file name just to
    // test its suffix -- the same ruling ShaderpackDirectoryManager
    // already applies when enumerating. ASCII folding is exact here:
    // under toLowerCase(Locale.ROOT) only Z/I/P fold onto the zip
    // letters (dotted capital I expands to i plus a combining dot, so
    // a name spelled with it never ended in .zip either, and the
    // Kelvin sign folds to k, not to any zip letter).
    static boolean hasZipSuffix(String fileName) {
        int length = fileName.length();
        return length >= 4
                && fileName.charAt(length - 4) == '.'
                && lowerAscii(fileName.charAt(length - 3)) == 'z'
                && lowerAscii(fileName.charAt(length - 2)) == 'i'
                && lowerAscii(fileName.charAt(length - 1)) == 'p';
    }

    private static char lowerAscii(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    static boolean importZip(Path root, Path source) throws IOException {
        if (!Files.isRegularFile(source)
                || !hasZipSuffix(source.getFileName().toString())
                || !new ShaderpackDirectoryManager(root).isValidShaderpack(source)) {
            return false;
        }
        Files.createDirectories(root);
        Path target = root.resolve(source.getFileName());
        Path temp = Files.createTempFile(root, ".facet-import-", ".tmp");
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, target);
            return true;
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
