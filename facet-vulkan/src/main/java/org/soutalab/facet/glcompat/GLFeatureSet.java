package org.soutalab.facet.glcompat;

/** A mutable set of feature bits with an int snapshot. */
public class GLFeatureSet {

    private int bits;

    public GLFeatureSet() {
        this(0);
    }

    public GLFeatureSet(int mask) {
        bits = mask;
    }

    public void add(int feature) {
        bits = bits | feature;
    }

    public void remove(int feature) {
        bits = bits & ~feature;
    }

    /** Returns whether any bit in the supplied mask is present. */
    public boolean contains(int feature) {
        return (feature & bits) != 0;
    }

    public void clear() {
        bits = 0;
    }

    public boolean isEmpty() {
        return bits == 0;
    }

    public int getMask() {
        return bits;
    }

    public void setMask(int mask) {
        bits = mask;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof GLFeatureSet set && set.bits == bits;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(bits);
    }
}
