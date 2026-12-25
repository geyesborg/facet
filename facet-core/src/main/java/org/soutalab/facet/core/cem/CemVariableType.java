package org.soutalab.facet.core.cem;

/**
 * The 12 G5 CEM model part transformation variables.
 * {@code visible} and {@code var.*} are intentionally absent in the G5 profile.
 */
public enum CemVariableType {
    TX("tx"),
    TY("ty"),
    TZ("tz"),
    RX("rx"),
    RY("ry"),
    RZ("rz"),
    OX("ox"),
    OY("oy"),
    OZ("oz"),
    SX("sx"),
    SY("sy"),
    SZ("sz");

    private final String key;

    CemVariableType(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    /**
     * Lookup by variable name in any case, or {@code null} if unknown.
     * The axis-letter fields in the model parser already accept any
     * case, so an animation target spelled {@code this.TX} means the
     * tx variable, not an unresolvable target that rejects the
     * whole model.
     */
    public static CemVariableType parse(String name) {
        if (name == null || name.length() != 2) {
            return null;
        }
        // Compare in place on ASCII-folded chars instead of
        // lower-casing the name into a copy first: the model parser
        // resolves every animation target through here, and the
        // common spelling is already the two lowercase key chars.
        // ASCII-only folding keeps the old rulings exactly: the keys
        // are fixed ASCII pairs, and no Unicode fold ever landed on
        // one (a long-s spelling stays a long s under toLowerCase,
        // the Kelvin sign folds to k, which no key contains), so a
        // Unicode lookalike stays unknown like any other mistyped
        // target.
        char axis = asciiLower(name.charAt(1));
        return switch (asciiLower(name.charAt(0))) {
            case 't' -> axis(axis, TX, TY, TZ);
            case 'r' -> axis(axis, RX, RY, RZ);
            case 'o' -> axis(axis, OX, OY, OZ);
            case 's' -> axis(axis, SX, SY, SZ);
            default -> null;
        };
    }

    private static CemVariableType axis(char axis, CemVariableType x,
            CemVariableType y, CemVariableType z) {
        return switch (axis) {
            case 'x' -> x;
            case 'y' -> y;
            case 'z' -> z;
            default -> null;
        };
    }

    private static char asciiLower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }
}
