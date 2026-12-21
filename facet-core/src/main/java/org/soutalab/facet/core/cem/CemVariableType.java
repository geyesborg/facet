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
        if (name == null) {
            return null;
        }
        return switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "tx" -> TX;
            case "ty" -> TY;
            case "tz" -> TZ;
            case "rx" -> RX;
            case "ry" -> RY;
            case "rz" -> RZ;
            case "ox" -> OX;
            case "oy" -> OY;
            case "oz" -> OZ;
            case "sx" -> SX;
            case "sy" -> SY;
            case "sz" -> SZ;
            default -> null;
        };
    }
}
