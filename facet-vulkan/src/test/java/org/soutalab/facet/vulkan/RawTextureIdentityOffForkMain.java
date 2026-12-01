package org.soutalab.facet.vulkan;

/**
 * The switch-off arm of the raw-texture-identity contract (issue #440), run in a forked JVM: since the
 * #440 fix {@link RenderTargetRegistry#RAW_TEXTURE_IDENTITY} defaults on, the framebuffer keying is the
 * opt-out form ({@code -Dfacet.vulkan.rawFboTextureIdentity=false}) and only a fork can load the class
 * with it off. {@link RawTextureIdentityContractTest} forks this main with the property set to false and
 * requires the PASS line plus exit code 0.
 * <p>
 * The scenario is the same Xaero atlas rollover as the on arm's: one framebuffer whose colour attachment
 * is swapped between two atlas textures. Under the framebuffer keying both textures collapse onto the
 * framebuffer identity, and binding the second texture evicts the first texture's reverse lookup - the
 * C7 collision, pinned here as the documented cost of the opt-out, not as desired behaviour.
 */
final class RawTextureIdentityOffForkMain {

    private RawTextureIdentityOffForkMain() {
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        try {
            run();
        } catch (AssertionError failure) {
            System.out.println("FACET_RAW_TEXTURE_IDENTITY_OFF_FORK FAIL: " + failure.getMessage());
            System.exit(1);
        }
        System.out.println("FACET_RAW_TEXTURE_IDENTITY_OFF_FORK PASS");
    }

    static void run() {
        check(!RenderTargetRegistry.RAW_TEXTURE_IDENTITY,
                "fork must run with -Dfacet.vulkan.rawFboTextureIdentity=false");
        int framebuffer = RawTextureIdentityForkMain.FRAMEBUFFER;
        int atlasA = RawTextureIdentityForkMain.ATLAS_A;
        int atlasB = RawTextureIdentityForkMain.ATLAS_B;
        int extent = RawTextureIdentityForkMain.EXTENT;
        long identity = RenderTargetRegistry.rawFramebufferIdentity(framebuffer);
        check(identity == RenderTargetRegistry.rawTargetIdentity(framebuffer, atlasA),
                "switch off: atlas A collapses onto the framebuffer identity");
        check(identity == RenderTargetRegistry.rawTargetIdentity(framebuffer, atlasB),
                "switch off: atlas B collapses onto the framebuffer identity");

        PublishedFrameTextures published = new PublishedFrameTextures();
        published.bindColorTexture(identity, atlasA, extent, extent);
        check(published.identityForColorTexture(atlasA) == identity,
                "switch off: atlas A resolves before the swap");
        published.bindColorTexture(identity, atlasB, extent, extent);
        check(published.identityForColorTexture(atlasA) == Long.MIN_VALUE,
                "switch off: the older atlas name is evicted by the swap (the C7 collision)");
        check(published.identityForColorTexture(atlasB) == identity,
                "switch off: atlas B resolves to the shared identity");
        check(published.colorTextureName(identity) == atlasB,
                "switch off: the shared identity names the newest atlas");
    }
}
