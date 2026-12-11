/*
 * Copyright LWJGL. All rights reserved. License terms: https://www.lwjgl.org/license
 */
package org.soutalab.facet.glcompat.gtnh.bytebuf;

/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */


import java.util.Arrays;
import java.util.Objects;
import java.util.Iterator;

import org.jetbrains.annotations.Nullable;

/**
 * Stack-walking utilities.
 *
 * <p>
 * On Java 9 these methods are implemented using {@code java.lang.StackWalker}, which has much lower overhead.
 * </p>
 */
final class StackWalkUtil {
    private static final StackWalker STACK_WALKER = Runtime.version().feature() >= 17
            ? StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)
            : null;

    private StackWalkUtil() {}

    /** Java 17+ path (StackWalker); below that the Thread stack-trace fallback runs. */
    private static boolean modern() {
        return Runtime.version().feature() >= 17;
    }

    public static int classVersion() {
        return modern() ? 17 : 8;
    }

    static StackTraceElement[] stackWalkArray(Object[] a) {
        if (modern()) {
            return Arrays.stream(((StackWalker.StackFrame[]) a)).map(StackWalker.StackFrame::toStackTraceElement)
                    .toArray(StackTraceElement[]::new);
        }
        return (StackTraceElement[]) a;
    }

    /**
     * First frame past the two walker-internal frames whose declaring class is not
     * {@code after}. The do-while runs once unconditionally, so at stream end an
     * {@code after} frame can be returned (kept as-is).
     */
    private static StackWalker.StackFrame firstFrameAfter(Iterator<StackWalker.StackFrame> iter, Class<?> after) {
        iter.next();
        iter.next();
        StackWalker.StackFrame frame;
        do {
            frame = iter.next();
        } while (frame.getDeclaringClass() == after && iter.hasNext());
        return frame;
    }

    /** Legacy scan: first index from 3 whose class name does not start with {@code afterName}, or -1. */
    private static int firstLegacyFrameOutside(StackTraceElement[] stackTrace, String afterName) {
        for (int i = 3; i < stackTrace.length; i++) {
            if (!stackTrace[i].getClassName().startsWith(afterName)) return i;
        }
        return -1;
    }

    static Object stackWalkGetMethod(Class<?> after) {
        if (modern()) {
            return STACK_WALKER.walk(stream -> firstFrameAfter(stream.iterator(), after));
        }
        StackTraceElement[] stackTrace = Thread.currentThread().getStackTrace();
        final int i = firstLegacyFrameOutside(stackTrace, after.getName());
        if (i >= 0) return stackTrace[i];

        throw new IllegalStateException();
    }

    private static boolean isSameMethod(StackTraceElement a, StackTraceElement b) {
        return isSameMethod(a, b, b.getMethodName());
    }

    private static boolean isSameMethod(StackTraceElement a, StackTraceElement b, String methodName) {
        return a.getMethodName().equals(methodName) && a.getClassName().equals(b.getClassName())
                && Objects.equals(a.getFileName(), b.getFileName());
    }

    private static boolean isSameMethod(StackWalker.StackFrame a, StackWalker.StackFrame b) {
        return isSameMethod(a, b, b.getMethodName());
    }

    private static boolean isSameMethod(StackWalker.StackFrame a, StackWalker.StackFrame b, String methodName) {
        return a.getDeclaringClass() == b.getDeclaringClass() && a.getMethodName().equals(methodName);
    }

    private static boolean isAutoCloseable(StackTraceElement element, StackTraceElement pushed) {
        // Java 9 try-with-resources: synthetic $closeResource
        if (isSameMethod(element, pushed, "$closeResource")) {
            return true;
        }

        // Kotlin T.use: kotlin.AutoCloseable::closeFinally
        if ("closeFinally".equals(element.getMethodName()) && "AutoCloseable.kt".equals(element.getFileName())) {
            return true;
        }

        return false;
    }

    private static boolean isAutoCloseable(StackWalker.StackFrame element, StackWalker.StackFrame pushed) {
        if (isSameMethod(element, pushed, "$closeResource")) {
            return true;
        }

        return "kotlin.jdk7.AutoCloseableKt".equals(element.getClassName())
                && "closeFinally".equals(element.getMethodName());
    }

    static @Nullable Object stackWalkCheckPop(Class<?> after, Object pushedObj) {
        if (modern()) {
            StackWalker.StackFrame pushed = (StackWalker.StackFrame) pushedObj;

            // Fresh walker here (not STACK_WALKER), as before.
            return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(stream -> {
                Iterator<StackWalker.StackFrame> iter = stream.iterator();
                StackWalker.StackFrame element = firstFrameAfter(iter, after);

                if (isSameMethod(element, pushed)) {
                    return null;
                }

                if (iter.hasNext() && isAutoCloseable(element, pushed)) {
                    element = iter.next();
                    if (isSameMethod(element, pushed)) {
                        return null;
                    }
                }

                return element;
            });
        }
        StackTraceElement[] stackTrace = Thread.currentThread().getStackTrace();
        final int i = firstLegacyFrameOutside(stackTrace, after.getName());
        if (i >= 0) {
            StackTraceElement element = stackTrace[i];
            StackTraceElement pushed = (StackTraceElement) pushedObj;
            if (isSameMethod(element, pushed)) {
                return null;
            }

            if (isAutoCloseable(element, pushed) && i + 1 < stackTrace.length) {
                // Some runtimes use a separate method to call AutoCloseable::close in try-with-resources blocks.
                // That method suppresses any exceptions thrown by close if necessary.
                // When that happens, the pop is 1 level deeper than expected.
                // Note the reversed argument order vs the check above (kept as-is);
                // on mismatch the deeper frame is returned (element reassigned).
                element = stackTrace[i + 1];
                if (isSameMethod(pushed, stackTrace[i + 1])) {
                    return null;
                }
            }

            return element;
        }

        throw new IllegalStateException();
    }

    static Object[] stackWalkGetTrace() {
        if (modern()) {
            return StackWalker.getInstance().walk(stream -> stream.skip(2)
                    .dropWhile(frame -> frame.getClassName().startsWith("org.lwjgl.system.Memory"))
                    .toArray(StackWalker.StackFrame[]::new));
        }
        StackTraceElement[] stackTrace = Thread.currentThread().getStackTrace();

        int i = 3;
        for (; i < stackTrace.length; i++) {
            if (!stackTrace[i].getClassName().startsWith("org.lwjgl.system.Memory")) {
                break;
            }
        }

        return Arrays.copyOfRange(stackTrace, i, stackTrace.length);
    }

}
