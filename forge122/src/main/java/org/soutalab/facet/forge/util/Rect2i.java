package org.soutalab.facet.forge.util;

import java.util.Objects;

public class Rect2i {
    protected final int x;
    protected final int y;
    protected final int width;
    protected final int height;

    public Rect2i(int x, int y, int width, int height) {
        if (width < 0) {
            throw new IllegalArgumentException("width must not be negative: " + width);
        }
        if (height < 0) {
            throw new IllegalArgumentException("height must not be negative: " + height);
        }
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public Rect2i(Rect2i other) {
        this(Objects.requireNonNull(other, "other").x(), other.y(), other.width(), other.height());
    }

    public boolean contains(int x, int y) {
        return x >= this.x && y >= this.y && (long) x - this.x < this.width && (long) y - this.y < this.height;
    }

    public boolean contains(Rect2i r2)
    {
        Objects.requireNonNull(r2, "r2");
        // Compare edges, not the last covered pixel, in long arithmetic:
        // x + width overflows int for a rectangle reaching past
        // Integer.MAX_VALUE, which made a fully covered rectangle read
        // as outside. The last-pixel form also has no answer for a
        // zero-size rectangle (legal here: the empty quad tree), whose
        // "last pixel" is one step before its origin, so an empty
        // rectangle read as contained in the interior but not on the
        // left or top edge, and not even in itself. Edge comparison
        // gives every empty rectangle the same answer wherever it sits
        // on or inside the bounds, and is unchanged for non-empty ones.
        return r2.x() >= this.x && r2.y() >= this.y
                && (long) r2.x() + r2.width() <= (long) this.x + this.width
                && (long) r2.y() + r2.height() <= (long) this.y + this.height;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (obj == null || obj.getClass() != this.getClass()) return false;
        var that = (Rect2i) obj;
        return this.x == that.x &&
                this.y == that.y &&
                this.width == that.width &&
                this.height == that.height;
    }

    @Override
    public int hashCode() {
        return Objects.hash(x, y, width, height);
    }

    @Override
    public String toString() {
        return "Rect2i[" +
                "x=" + x + ", " +
                "y=" + y + ", " +
                "width=" + width + ", " +
                "height=" + height + ']';
    }

}
