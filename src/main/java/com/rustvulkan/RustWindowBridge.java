package com.rustvulkan;

import com.cleanroommc.lwjgly.LWJGLY;
import com.cleanroommc.lwjgly.spi.WindowBridge;

import java.lang.foreign.MemorySegment;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/**
 * {@link WindowBridge} backed by the winit window through {@code InputBlock}
 * shared memory — the reverse direction of the feed ring, so no FFI call ever
 * crosses for input or window state. Mirrors {@code native/src/input.rs}.
 *
 * While the Rust window has not published {@code F_WINDOW_UP} — early startup —
 * every call delegates to the previously installed bridge (the SDL window stays
 * visible and functional as the fallback). Once Rust reports up, the SDL window
 * is hidden and Rust becomes the sole source. GL context methods always run on
 * the headless {@link GlHeadless} pbuffer context once adopted.
 */
public final class RustWindowBridge implements WindowBridge {

    // ---- InputBlock layout (must match native/src/input.rs) ----
    private static final long INPUT_ABI = 1;
    private static final int OFF_ABI = 0;
    private static final int OFF_FLAGS = 8;
    private static final int OFF_SIZE = 16;
    private static final int OFF_POS = 24;
    private static final int OFF_MOUSE_XY = 32;
    private static final int OFF_MOUSE_DX = 40;
    private static final int OFF_MOUSE_DY = 44;
    private static final int OFF_MOUSE_WHEEL = 48;
    private static final int OFF_EDGE = 56;
    private static final int OFF_BUTTONS = 64;
    private static final int OFF_KEY_STATES = 72;
    private static final int OFF_KEY_WRITE = 136;
    private static final int OFF_KEY_READ = 144;
    private static final int OFF_MOUSE_WRITE = 152;
    private static final int OFF_MOUSE_READ = 160;
    private static final int OFF_CMD_WRITE = 168;
    private static final int OFF_CMD_READ = 176;
    private static final int OFF_ICON_ACK = 184;
    private static final int OFF_TITLE = 192;
    private static final int OFF_KEYS = 448;
    private static final int KEY_CAP = 256;
    private static final int KEY_STRIDE = 32;
    private static final int OFF_MICE = OFF_KEYS + KEY_CAP * KEY_STRIDE;
    private static final int MOUSE_CAP = 256;
    private static final int MOUSE_STRIDE = 40;
    private static final int OFF_CMDS = OFF_MICE + MOUSE_CAP * MOUSE_STRIDE;
    private static final int CMD_CAP = 64;
    private static final int CMD_STRIDE = 64;
    private static final int OFF_ICON = OFF_CMDS + CMD_CAP * CMD_STRIDE;
    private static final int ICON_CAP = 256 * 1024;
    private static final int OFF_MODE_COUNT = OFF_ICON + ICON_CAP;
    private static final int OFF_MODES = OFF_MODE_COUNT + 8;
    /** u64 millihertz of the window's current monitor (0 = unknown). */
    private static final int OFF_REFRESH = OFF_MODES + 64 * 8;
    private static final int BLOCK_SIZE = OFF_REFRESH + 8;

    /** The Rust window's current monitor refresh rate in Hz, or 0 when unknown. */
    public static int monitorRefresh() {
        java.lang.foreign.MemorySegment block = NativeRender.inputBlock();
        if (!NativeRender.ready() || block == null || block.byteSize() < BLOCK_SIZE) {
            return 0;
        }
        long mhz = block.get(java.lang.foreign.ValueLayout.JAVA_LONG_UNALIGNED, OFF_REFRESH);
        return (int) Math.round(mhz / 1000.0);
    }

    private static final long F_FOCUSED = 1L;
    private static final long F_INSIDE = 1L << 1;
    private static final long F_CLOSE = 1L << 2;
    private static final long F_FULLSCREEN = 1L << 3;
    private static final long F_RESIZABLE = 1L << 4;
    private static final long F_WINDOW_UP = 1L << 5;
    private static final long F_GRABBED = 1L << 7;

    private static final long E_RESIZED = 1L;

    private static final int CMD_GRAB = 1;
    private static final int CMD_CURSOR_VISIBLE = 2;
    private static final int CMD_CURSOR_POS = 3;
    private static final int CMD_TEXT_INPUT = 4;
    private static final int CMD_TITLE = 5;
    private static final int CMD_SIZE = 6;
    private static final int CMD_POS = 7;
    private static final int CMD_FULLSCREEN = 8;
    private static final int CMD_RESIZABLE = 9;
    private static final int CMD_ICON = 10;
    private static final int CMD_VSYNC = 11;
    private static final int CMD_SHOW = 12;

    // Var handles take (segment, byte offset); getVolatile/getAndSet/compareAndSet
    // on MemorySegment handles provide the acquire/release/atomic semantics.
    private static final VarHandle LONG = JAVA_LONG.varHandle();
    private static final VarHandle INT = JAVA_INT.varHandle();

    private final WindowBridge fallback;
    private final com.cleanroommc.client.sdl.Window sdlWindow;
    private final MemorySegment input;
    private boolean sdlHidden;
    private String title = "";

    private RustWindowBridge(WindowBridge fallback, com.cleanroommc.client.sdl.Window sdlWindow) {
        this.fallback = fallback;
        this.sdlWindow = sdlWindow;
        this.input = NativeRender.inputBlock();
    }

    /** Swaps the installed bridge for ours only when the native renderer is
     * running; otherwise the SDL bridge stays and everything behaves as before. */
    public static void install(WindowBridge fallback, com.cleanroommc.client.sdl.Window sdlWindow) {
        LoadingScreen.windowCreated();
        // Not when the renderer is disabled (the vanilla reference run): the
        // game window then has a real GL context, and a wgpu surface on it
        // made Display.create fail ("Could not adopt the host OpenGL context").
        if (JavaGpuProbe.enabled() && NativeRender.ready()) {
            suppressRustWindow();
            WindowBridge javaGpu = JavaGpuProbe.wrap(fallback, sdlWindow);
            if (javaGpu != null) {
                LWJGLY.setWindowBridge(javaGpu);
                System.err.println("[rustvulkan] window bridge installed (SDL + Java wgpu probe)");
                return;
            }
            System.err.println("[rustvulkan] Java wgpu probe unavailable; using normal window bridge");
        }
        WindowBridge bridge = fallback;
        try {
            if (NativeRender.ready() && NativeRender.inputBlock() != null) {
                RustWindowBridge rust = new RustWindowBridge(fallback, sdlWindow);
                bridge = rust;
                // The Rust window is created hidden at injectData and appears now,
                // on the game window's own client rect: under Cleanroom's pre-splash, if any.
                int[] rect = fallback == null ? null
                        : new int[] {fallback.x(), fallback.y(), fallback.width(), fallback.height()};
                rust.command(CMD_SHOW, 1, 0, 0f, 0f, 0, rect);
                System.err.println("[rustvulkan] window bridge installed (winit + pbuffer GL)");
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
        LWJGLY.setWindowBridge(bridge);
    }

    /** Acknowledges the hidden Rust window without uncovering it: a zero-sized
     * show record tells native that another output owner is using the game window. */
    private static void suppressRustWindow() {
        if (!NativeRender.ready() || NativeRender.inputBlock() == null) {
            return;
        }
        RustWindowBridge commands = new RustWindowBridge(null, null);
        commands.command(CMD_SHOW, 1, 0, 0f, 0f, 0, new int[8]);
    }

    // ---- shared-block plumbing ----

    private long getLong(int offset) {
        return (long) LONG.get(input, (long) offset);
    }

    private long getVolatileLong(int offset) {
        return (long) LONG.getVolatile(input, (long) offset);
    }

    private void command(int op, int a, int b, float c, float d, long len, int[] dims) {
        long write = getVolatileLong(OFF_CMD_WRITE);
        long read = getVolatileLong(OFF_CMD_READ);
        if (write - read >= CMD_CAP) {
            LONG.setRelease(input, (long) OFF_CMD_READ, read + 1); // evict oldest
        }
        long at = OFF_CMDS + (write % CMD_CAP) * CMD_STRIDE;
        input.set(JAVA_INT, at, op);
        input.set(JAVA_INT, at + 4, a);
        input.set(JAVA_INT, at + 8, b);
        input.set(JAVA_FLOAT, at + 12, c);
        input.set(JAVA_FLOAT, at + 16, d);
        input.set(JAVA_LONG, at + 24, len);
        if (dims != null) {
            for (int i = 0; i < 8; i++) {
                input.set(JAVA_INT, at + 32 + i * 4L, i < dims.length ? dims[i] : 0);
            }
        }
        LONG.setRelease(input, (long) OFF_CMD_WRITE, write + 1);
    }

    private void command(int op, int a, int b) {
        command(op, a, b, 0f, 0f, 0, null);
    }

    /** Whether the Rust window is alive and reported up. */
    private boolean rustUp() {
        return (getVolatileLong(OFF_FLAGS) & F_WINDOW_UP) != 0;
    }

    /** Periodic hook — hides the SDL window the moment the Rust window owns output. */
    private void flipCheck() {
        if (!sdlHidden && sdlWindow != null && rustUp()) {
            sdlWindow.hide();
            sdlHidden = true;
        }
    }

    // ---- window state ----

    @Override
    public long handle() {
        return fallback != null ? fallback.handle() : input.address();
    }

    @Override
    public int width() {
        return rustUp() ? (int) (getLong(OFF_SIZE) >>> 32) : fallback != null ? fallback.width() : 0;
    }

    @Override
    public int height() {
        return rustUp() ? (int) getLong(OFF_SIZE) : fallback != null ? fallback.height() : 0;
    }

    @Override
    public String title() {
        return rustUp() ? title : (fallback != null ? fallback.title() : title);
    }

    @Override
    public void title(String title) {
        this.title = title;
        byte[] utf8 = title.getBytes(StandardCharsets.UTF_8);
        int len = Math.min(utf8.length, 255);
        MemorySegment.copy(utf8, 0, input, JAVA_BYTE, (long) OFF_TITLE, len);
        input.set(JAVA_BYTE, OFF_TITLE + (long) len, (byte) 0);
        command(CMD_TITLE, 0, 0, 0f, 0f, len, null);
        if (!rustUp() && fallback != null) {
            fallback.title(title);
        }
    }

    @Override
    public boolean closeRequested() {
        return rustUp() ? (getVolatileLong(OFF_FLAGS) & F_CLOSE) != 0
            : fallback != null && fallback.closeRequested();
    }

    @Override
    public boolean focused() {
        return rustUp() ? (getVolatileLong(OFF_FLAGS) & F_FOCUSED) != 0 : fallback == null || fallback.focused();
    }

    @Override
    public boolean consumeResized() {
        if (!rustUp()) {
            return fallback != null && fallback.consumeResized();
        }
        long edges = getVolatileLong(OFF_EDGE);
        LONG.compareAndSet(input, (long) OFF_EDGE, edges, edges & ~E_RESIZED);
        return (edges & E_RESIZED) != 0;
    }

    @Override
    public boolean consumeExposed() {
        return !rustUp() && fallback != null && fallback.consumeExposed();
    }

    @Override
    public boolean fullscreen() {
        return rustUp() ? (getVolatileLong(OFF_FLAGS) & F_FULLSCREEN) != 0 : fallback != null && fallback.fullscreen();
    }

    @Override
    public void fullscreen(boolean fullscreen) {
        command(CMD_FULLSCREEN, fullscreen ? 1 : 0, 0);
        if (!rustUp() && fallback != null) {
            fallback.fullscreen(fullscreen);
        }
    }

    @Override
    public void fullscreen(VideoMode mode) {
        fullscreen(true); // borderless; exclusive display modes are not supported
    }

    @Override
    public void vsync(boolean enabled) {
        command(CMD_VSYNC, enabled ? 1 : 0, 0);
        if (!rustUp() && fallback != null) {
            fallback.vsync(enabled);
        }
    }

    @Override
    public boolean resizable() {
        return rustUp() ? (getVolatileLong(OFF_FLAGS) & F_RESIZABLE) != 0 : fallback == null || fallback.resizable();
    }

    @Override
    public void resizable(boolean resizable) {
        command(CMD_RESIZABLE, resizable ? 1 : 0, 0);
        if (!rustUp() && fallback != null) {
            fallback.resizable(resizable);
        }
    }

    @Override
    public boolean visible() {
        return rustUp() || fallback == null || fallback.visible();
    }

    @Override
    public int x() {
        return rustUp() ? (int) (getLong(OFF_POS) >>> 32) : fallback != null ? fallback.x() : 0;
    }

    @Override
    public int y() {
        return rustUp() ? (int) getLong(OFF_POS) : fallback != null ? fallback.y() : 0;
    }

    @Override
    public void position(int x, int y) {
        command(CMD_POS, x, y);
        if (!rustUp() && fallback != null) {
            fallback.position(x, y);
        }
    }

    @Override
    public void size(int width, int height) {
        command(CMD_SIZE, Math.max(1, width), Math.max(1, height));
        if (!rustUp() && fallback != null) {
            fallback.size(width, height);
        }
    }

    @Override
    public int icon(ByteBuffer... icons) {
        if (icons == null || icons.length == 0) {
            return 0;
        }
        int n = Math.min(icons.length, 4);
        int[] dims = new int[8];
        int at = 0;
        int count = 0;
        for (int i = 0; i < n; i++) {
            ByteBuffer icon = icons[i];
            int side = (int) Math.sqrt(icon.remaining() / 4.0);
            int bytes = side * side * 4;
            if (side <= 0 || at + bytes > ICON_CAP) {
                break;
            }
            MemorySegment.copy(MemorySegment.ofBuffer(icon.slice()), 0, input, OFF_ICON + (long) at, bytes);
            dims[i * 2] = side;
            dims[i * 2 + 1] = side;
            at += bytes;
            count++;
        }
        if (count == 0) {
            return 0;
        }
        command(CMD_ICON, count, 0, 0f, 0f, at, dims);
        if (!rustUp() && fallback != null) {
            fallback.icon(icons); // buffers were read, not consumed
        }
        return count;
    }

    @Override
    public List<VideoMode> videoModes() {
        List<VideoMode> modes = new ArrayList<>();
        if (rustUp()) {
            long count = Math.min(64, getVolatileLong(OFF_MODE_COUNT));
            for (int i = 0; i < count; i++) {
                long packed = getLong(OFF_MODES + i * 8);
                modes.add(new VideoMode((int) (packed >>> 48), (int) (packed >>> 32) & 0xFFFF,
                    (int) (packed >>> 16) & 0xFFFF, (int) packed & 0xFFFF));
            }
        }
        if (modes.isEmpty() && fallback != null) {
            return fallback.videoModes();
        }
        return modes;
    }

    // ---- GL context (the SDL context that build() already made current) ----
    //
    // lwjgly validates ContextResult handles against SDL_GL_GetCurrentWindow/
    // Context, so a foreign WGL context can never pass adoption. The SDL GL
    // context is adopted honestly instead: it is a real driver context and
    // stays current on the client thread for the JVM's life — texture
    // readbacks and mod GL state work exactly as under the SDL bridge.
    // swapBuffers is the only difference: the hidden window never presents.

    @Override
    public ContextResult adoptContext(ContextRequest request) {
        if (GlStub.active()) {
            GlStub.makeCurrent();
            return ContextResult.accepted(handle(), 1L);
        }
        return fallback.adoptContext(request);
    }

    @Override
    public void makeCurrent() {
        if (GlStub.active()) {
            GlStub.makeCurrent();
            return;
        }
        fallback.makeCurrent();
    }

    @Override
    public void releaseContext() {
        // SplashProgress's protocol depends on a real release: the client
        // thread hands the context to the splash thread at startup and takes
        // it back in pause()/finish() — a pinned context makes wglMakeCurrent
        // fail with "resource in use".
        if (GlStub.active()) {
            GlStub.release();
            return;
        }
        fallback.releaseContext();
    }

    @Override
    public SharedContext createSharedContext() {
        return GlStub.active() ? GlStub.sharedContext() : fallback.createSharedContext();
    }

    @Override
    public void swapBuffers() {
        // Never presents; Rust owns the only visible surface.
    }

    @Override
    public void pump() {
        flipCheck();
        if (fallback != null) {
            fallback.pump(); // SDL event machinery keeps feeding gamepads/clipboard/etc.
        }
    }

    // ---- keyboard ----

    @Override
    public KeyEvent nextKeyEvent() {
        if (!rustUp()) {
            return fallback != null ? fallback.nextKeyEvent() : null;
        }
        long read = getVolatileLong(OFF_KEY_READ);
        if (read >= getVolatileLong(OFF_KEY_WRITE)) {
            return null;
        }
        long at = OFF_KEYS + (read % KEY_CAP) * KEY_STRIDE;
        int scancode = input.get(JAVA_INT, at);
        int key = input.get(JAVA_INT, at + 4);
        int mods = input.get(JAVA_INT, at + 8);
        int flags = input.get(JAVA_INT, at + 12);
        char character = (char) input.get(JAVA_SHORT, at + 16);
        long timestamp = input.get(JAVA_LONG, at + 24);
        LONG.setRelease(input, (long) OFF_KEY_READ, read + 1);
        return new KeyEvent(scancode, key, (flags & 1) != 0, (flags & 2) != 0, character, timestamp, mods);
    }

    @Override
    public int queuedKeyEvents() {
        return rustUp() ? (int) (getVolatileLong(OFF_KEY_WRITE) - getVolatileLong(OFF_KEY_READ))
            : fallback != null ? fallback.queuedKeyEvents() : 0;
    }

    @Override
    public boolean keyDown(int sdlScancode) {
        if (!rustUp()) {
            return fallback != null && fallback.keyDown(sdlScancode);
        }
        if (sdlScancode < 0 || sdlScancode >= 512) {
            return false;
        }
        long word = getVolatileLong(OFF_KEY_STATES + (sdlScancode >> 6) * 8);
        return (word >>> (sdlScancode & 63) & 1) != 0;
    }

    @Override
    public void textInput(boolean enabled) {
        command(CMD_TEXT_INPUT, enabled ? 1 : 0, 0);
        if (!rustUp() && fallback != null) {
            fallback.textInput(enabled);
        }
    }

    // ---- mouse ----

    @Override
    public MouseEvent nextMouseEvent() {
        if (!rustUp()) {
            return fallback != null ? fallback.nextMouseEvent() : null;
        }
        long read = getVolatileLong(OFF_MOUSE_READ);
        if (read >= getVolatileLong(OFF_MOUSE_WRITE)) {
            return null;
        }
        long at = OFF_MICE + (read % MOUSE_CAP) * MOUSE_STRIDE;
        int button = input.get(JAVA_INT, at);
        int flags = input.get(JAVA_INT, at + 4);
        float x = input.get(JAVA_FLOAT, at + 8);
        float y = input.get(JAVA_FLOAT, at + 12);
        float dx = input.get(JAVA_FLOAT, at + 16);
        float dy = input.get(JAVA_FLOAT, at + 20);
        float wheel = input.get(JAVA_FLOAT, at + 24);
        long timestamp = input.get(JAVA_LONG, at + 32);
        LONG.setRelease(input, (long) OFF_MOUSE_READ, read + 1);
        return new MouseEvent(button, (flags & 1) != 0, x, y, dx, dy, wheel, timestamp);
    }

    @Override
    public int queuedMouseEvents() {
        return rustUp() ? (int) (getVolatileLong(OFF_MOUSE_WRITE) - getVolatileLong(OFF_MOUSE_READ))
            : fallback != null ? fallback.queuedMouseEvents() : 0;
    }

    @Override
    public boolean mouseButtonDown(int sdlButton) {
        if (!rustUp()) {
            return fallback != null && fallback.mouseButtonDown(sdlButton);
        }
        if (sdlButton < 0 || sdlButton >= 64) {
            return false;
        }
        return (getVolatileLong(OFF_BUTTONS) >>> sdlButton & 1) != 0;
    }

    @Override
    public float mouseX() {
        return Float.intBitsToFloat((int) (getLong(OFF_MOUSE_XY) >>> 32));
    }

    @Override
    public float mouseY() {
        return Float.intBitsToFloat((int) getLong(OFF_MOUSE_XY));
    }

    @Override
    public float takeMouseDeltaX() {
        return Float.intBitsToFloat((int) INT.getAndSet(input, (long) OFF_MOUSE_DX, 0));
    }

    @Override
    public float takeMouseDeltaY() {
        return Float.intBitsToFloat((int) INT.getAndSet(input, (long) OFF_MOUSE_DY, 0));
    }

    @Override
    public float takeMouseWheel() {
        return Float.intBitsToFloat((int) INT.getAndSet(input, (long) OFF_MOUSE_WHEEL, 0));
    }

    @Override
    public void mousePosition(float x, float y) {
        command(CMD_CURSOR_POS, 0, 0, x, y, 0, null);
        if (!rustUp() && fallback != null) {
            fallback.mousePosition(x, y);
        }
    }

    @Override
    public void grabMouse(boolean grab) {
        if (grab && rustUp()) {
            // SDL_SetRelativeMouseMode(true) resets the delta accumulators. Do it
            // synchronously here: the async grab command can land a frame late,
            // letting mouseXYChange drain deltas accumulated while ungrabbed.
            INT.getAndSet(input, (long) OFF_MOUSE_DX, 0);
            INT.getAndSet(input, (long) OFF_MOUSE_DY, 0);
        }
        command(CMD_GRAB, grab ? 1 : 0, 0);
        if (!rustUp() && fallback != null) {
            fallback.grabMouse(grab);
        }
    }

    @Override
    public boolean mouseGrabbed() {
        return rustUp() ? (getVolatileLong(OFF_FLAGS) & F_GRABBED) != 0 : fallback != null && fallback.mouseGrabbed();
    }

    @Override
    public boolean mouseInside() {
        return rustUp() ? (getVolatileLong(OFF_FLAGS) & F_INSIDE) != 0 : fallback == null || fallback.mouseInside();
    }
}
