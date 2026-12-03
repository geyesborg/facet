package org.soutalab.facet.shader.model;

/** Lets Facet's pack loader query whether the renderer can blend each color target independently. */
@FunctionalInterface
public interface BufferBlendingSupport {
    boolean isSupported();
}
