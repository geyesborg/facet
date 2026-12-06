package org.soutalab.facet.core.cem;

/**
 * Thrown when a CEM {@code .jem}/{@code .jpm} definition or G5 animation expression is
 * malformed, references an unknown part/variable/function, has a type mismatch, or exceeds
 * load-time bounds. A {@code CemParseException} always rejects the entire {@code .jem}.
 */
public final class CemParseException extends RuntimeException {

    public CemParseException(String message) {
        super(message);
    }

    public CemParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
