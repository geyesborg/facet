package org.soutalab.facet.vulkan;

import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLSystem;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDL_WindowsMessageHook;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Platform;
import org.lwjgl.system.windows.MSG;
import org.lwjgl.system.windows.RECT;
import org.lwjgl.system.windows.User32;

import java.nio.FloatBuffer;
import java.util.Arrays;

/**
 * Lets the player move and resize the window while the game loads, without stopping the load.
 * <p>
 * Windows runs a title bar or border drag as a loop of its own inside the message pump, and the thread that pumps is
 * the one loading the game, so the load stood still until the button was released. Here the press never reaches that
 * loop: the loading thread follows the cursor itself, a step at a time between progress reports. Windows only; other
 * systems keep the drag in the compositor. Client thread only.
 */
final class LoadingWindowDrag {
    private static final int MIN_WIDTH = 200;
    private static final int MIN_HEIGHT = 150;

    private SDL_WindowsMessageHook hook;
    private boolean unavailable;
    private long window;
    /** The part of the frame being dragged, as a Windows hit-test code; 0 when nothing is. */
    private int part;
    private int grabX;
    private int grabY;
    /** The window's left, top, right and bottom when the drag began. */
    private final int[] start = new int[4];
    private int[] applied;

    /** Takes over drags until {@link #stop}; a second call does nothing. */
    void start() {
        if (this.hook != null || this.unavailable || Platform.get() != Platform.WINDOWS || !FacetWindow.sdl()) {
            return;
        }
        try {
            long sdlWindow = FacetWindow.sdlWindowPointer();
            this.window = sdlWindow == 0L ? 0L : SDLProperties.SDL_GetPointerProperty(
                    SDLVideo.SDL_GetWindowProperties(sdlWindow), SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L);
            if (this.window == 0L) {
                return;
            }
            this.hook = SDL_WindowsMessageHook.create((userdata, message) -> !begin(MSG.create(message)));
            SDLSystem.SDL_SetWindowsMessageHook(this.hook, 0L);
        } catch (RuntimeException | LinkageError error) {
            this.unavailable = true;
            System.out.println("[Facet] FACET_LOADING_SCREEN window drags stay with Windows: " + error);
        }
    }

    boolean active() {
        return this.part != 0;
    }

    /** {@return whether the press was taken}, in which case Windows must not see it. */
    private boolean begin(MSG message) {
        int hit = (int) message.wParam();
        if (message.hwnd() != this.window || message.message() != User32.WM_NCLBUTTONDOWN
                || hit != User32.HTCAPTION && (hit < User32.HTLEFT || hit > User32.HTBOTTOMRIGHT)
                || User32.IsZoomed(this.window)) {
            return false;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            RECT frame = RECT.malloc(stack);
            if (!User32.GetWindowRect(null, this.window, frame)) {
                return false;
            }
            this.start[0] = frame.left();
            this.start[1] = frame.top();
            this.start[2] = frame.right();
            this.start[3] = frame.bottom();
        }
        // The press's own position, packed as two signed 16-bit values.
        this.grabX = (short) message.lParam();
        this.grabY = (short) (message.lParam() >> 16);
        this.applied = this.start.clone();
        this.part = hit;
        return true;
    }

    /** Moves the window to the cursor. Called between progress reports. */
    void follow() {
        if (this.part == 0) {
            return;
        }
        int[] next;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer x = stack.mallocFloat(1);
            FloatBuffer y = stack.mallocFloat(1);
            if ((SDLMouse.SDL_GetGlobalMouseState(x, y) & SDLMouse.SDL_BUTTON_LMASK) == 0) {
                this.part = 0;
                return;
            }
            next = dragged(this.part, this.start, (int) x.get(0) - this.grabX, (int) y.get(0) - this.grabY);
        }
        if (!Arrays.equals(next, this.applied)) {
            User32.SetWindowPos(null, this.window, 0L, next[0], next[1], next[2] - next[0], next[3] - next[1],
                    User32.SWP_NOZORDER | User32.SWP_NOACTIVATE | User32.SWP_NOOWNERZORDER);
            this.applied = next;
        }
    }

    /** {@return the window's edges after its {@code part} moved by {@code dx, dy}}; the opposite edges stay put. */
    static int[] dragged(int part, int[] start, int dx, int dy) {
        int[] next = start.clone();
        if (part == User32.HTCAPTION) {
            next[0] += dx;
            next[1] += dy;
            next[2] += dx;
            next[3] += dy;
            return next;
        }
        switch (part) {
            case User32.HTLEFT, User32.HTTOPLEFT, User32.HTBOTTOMLEFT ->
                    next[0] = Math.min(start[0] + dx, start[2] - MIN_WIDTH);
            case User32.HTRIGHT, User32.HTTOPRIGHT, User32.HTBOTTOMRIGHT ->
                    next[2] = Math.max(start[2] + dx, start[0] + MIN_WIDTH);
            default -> { }
        }
        switch (part) {
            case User32.HTTOP, User32.HTTOPLEFT, User32.HTTOPRIGHT ->
                    next[1] = Math.min(start[1] + dy, start[3] - MIN_HEIGHT);
            case User32.HTBOTTOM, User32.HTBOTTOMLEFT, User32.HTBOTTOMRIGHT ->
                    next[3] = Math.max(start[3] + dy, start[1] + MIN_HEIGHT);
            default -> { }
        }
        return next;
    }

    /** Gives drags back to Windows once the game has its own loop. */
    void stop() {
        this.part = 0;
        if (this.hook != null) {
            SDLSystem.SDL_SetWindowsMessageHook(null, 0L);
            this.hook.free();
            this.hook = null;
        }
    }
}
