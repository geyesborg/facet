package org.soutalab.facet.interfaces;

/** Task state only: a replacement renderer must still allocate its own size-dependent targets. */
public interface LoadingProgressState {
    void facet$copyLoadingTask(LoadingProgressState previous);

    String facet$loadingTitle();

    String facet$loadingMessage();

    /** The saving path is allowed to report progress after Minecraft stops running. */
    boolean facet$loadingSuccess();
}
