package org.soutalab.celtium.forge.terrain;

/**
 * The hand-off between the two mixin classes that share {@code RenderGlobal}.
 * {@link org.soutalab.celtium.forge.mixin.core.terrain.RenderGlobalMixin} owns the
 * terrain driver: it creates one per RenderGlobal instance, because a mod may build a
 * RenderGlobal of its own and only the game's instance may drive the renderer (see
 * {@code celtium$isGameRenderGlobal} there). The body anchors that live in
 * {@link org.soutalab.celtium.forge.mixin.core.terrain.RenderGlobalAnchorMixin} read
 * the driver through this interface, cast at the use site - the merged class implements
 * it, so no mixin has to shadow a field another mixin contributed. The driver's static
 * instance is not a substitute: it names the last driver constructed, not this
 * RenderGlobal's.
 * <p>
 * This interface lives outside the mixin package on purpose. The merged RenderGlobal
 * implements it, so the vanilla class references it directly and loads it when the
 * class is defined; a type declared inside a defined mixin package that is not itself
 * a mixin cannot be referenced that way and its load is refused with
 * {@code IllegalClassLoadError}, which took down every client run while this interface
 * sat in {@code org.soutalab.celtium.forge.mixin.core.terrain} (ledger R-147). The
 * shape is pinned by {@code MixinPackageReferenceContractTest}.
 */
public interface RenderGlobalDriverHolder {

    /** This RenderGlobal's terrain driver, created when the instance was constructed. */
    CeltiumTerrainDriver celtium$terrainDriver();
}
