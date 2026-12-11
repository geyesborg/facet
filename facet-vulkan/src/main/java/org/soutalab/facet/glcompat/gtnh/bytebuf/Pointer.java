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

import static org.soutalab.facet.glcompat.gtnh.bytebuf.Checks.CHECKS;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.NULL;

import org.jetbrains.annotations.Nullable;

/**
 * A native address plus the platform facts needed to interpret one.
 *
 * <p>Addresses travel through Java as {@code long} regardless of whether the
 * JVM process is 32- or 64-bit; the constants below record which of the two
 * this process is, so callers can size and shift pointer arithmetic
 * correctly. Arrays of addresses use LWJGL's {@code PointerBuffer}.</p>
 */
public interface Pointer {

    /** Bytes per pointer in this process: 8 on a 64-bit JVM, otherwise 4. */
    int POINTER_SIZE = is64BitProcess() ? 8 : 4;

    /** log2 of {@link #POINTER_SIZE}. */
    int POINTER_SHIFT = POINTER_SIZE == 8 ? 3 : 2;

    /** {@code sizeof(long)} for the platform C ABI (4 on 64-bit Windows). */
    int CLONG_SIZE = POINTER_SIZE == 8 && isWindows() ? 4 : POINTER_SIZE;

    /** log2 of {@link #CLONG_SIZE}. */
    int CLONG_SHIFT = CLONG_SIZE == 8 ? 3 : 2;

    boolean BITS32 = POINTER_SIZE == 4;

    boolean BITS64 = POINTER_SIZE == 8;

    /** The raw native address. */
    long address();

    private static boolean is64BitProcess() {
        return "64".equals(System.getProperty("sun.arch.data.model"))
                || System.getProperty("os.arch", "").endsWith("64");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    /** Base class holding just the address; equality is by address alone. */
    abstract class Default implements Pointer {

        protected long address;

        protected Default(long address) {
            if (CHECKS && address == NULL) {
                throw new NullPointerException();
            }
            this.address = address;
        }

        @Override
        public long address() {
            return address;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Pointer && address == ((Pointer) other).address();
        }

        @Override
        public int hashCode() {
            return Long.hashCode(address);
        }

        @Override
        public String toString() {
            return String.format("%s pointer [0x%X]", getClass().getSimpleName(), address);
        }
    }
}
