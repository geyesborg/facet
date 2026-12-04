package com.rustvulkan;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.Field;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelPig;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityPig;

public final class EntityBridgeCheck {
    private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    public static void main(String[] args) throws Exception {
        FeedBuffer feed = new FeedBuffer();
        EntityTextures.attach(feed);
        EntityTextures.reset();
        int old = EntityTextures.reserve();
        int replacement = EntityTextures.reserve();
        check(old > 0 && replacement > old, "texture handles must be unique and outside the native namespace");
        Map<Integer, Integer> versions = field(EntityTextures.class, "VERSIONS", null);
        Map<Integer, Integer> samplers = field(EntityTextures.class, "SAMPLERS", null);
        Set<Integer> sent = field(EntityTextures.class, "SENT", null);
        Set<Integer> used = field(EntityTextures.class, "FRAME_HANDLES", null);
        versions.put(7, old);
        samplers.put(7, 3);
        sent.add(7);
        used.add(old);
        EntityTextures.deleted(7);
        check(!versions.containsKey(7) && !samplers.containsKey(7) && !sent.contains(7), "delete invalidates GL-id caches");
        versions.put(7, replacement);
        EntityTextures.finishFrame();
        check((long) field(FeedBuffer.class, "position", feed) == 0, "a texture used earlier this frame must survive deletion and id reuse");
        EntityTextures.finishFrame();
        MemorySegment buffer = field(FeedBuffer.class, "buffer", feed);
        check(buffer.get(I32, 0) == FeedBuffer.TAG_ENTITY_TEXTURE_DELETE && buffer.get(I32, 4) == 4
                && buffer.get(I32, 8) == old,
                "unused prior version must be retired, not the replacement");
        check(versions.get(7) == replacement, "replacement remains live");
        feed.discard();
        for (long size : new long[] {0, 3, (2L << 20) + 1, Long.MAX_VALUE}) {
            boolean rejected = false;
            try {
                feed.begin(FeedBuffer.TAG_GL_LIST, size);
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            check(rejected && (long) field(FeedBuffer.class, "position", feed) == 0, "invalid records must not partially overwrite the feed");
        }
        // Ring placement charges wrap padding as occupied bytes. A record that
        // cannot fit the tail wraps after the whole tail, while records that do
        // fit consume it normally; exact boundary fits do not pad.
        feed.discard();
        feed.begin(FeedBuffer.TAG_SET_BLOCK, 20).putInt(1).putInt(2).putInt(3).putInt(4);
        long batch = (long) field(FeedBuffer.class, "position", feed);
        long cap = 8L << 20;
        check(batch == 24 && NativeRender.ringBytesNeeded(buffer, batch, 0) == 24,
                "contiguous ring batch needs exactly its record bytes");
        check(NativeRender.ringBytesNeeded(buffer, batch, cap - 24) == 24,
                "an exact tail fit does not pad");
        check(NativeRender.ringBytesNeeded(buffer, batch, cap - 12) == 36,
                "a short tail is charged as wrap padding");
        feed.begin(FeedBuffer.TAG_RESET, 4);
        batch = (long) field(FeedBuffer.class, "position", feed);
        check(batch == 32 && NativeRender.ringBytesNeeded(buffer, batch, cap - 28) == 36,
                "records that fit the tail consume it before padding only the remainder");
        boolean ringRejected = false;
        try {
            NativeRender.ringBytesNeeded(buffer, batch + 4, 0);
        } catch (IllegalArgumentException expected) {
            ringRejected = true;
        }
        check(ringRejected, "ring placement rejects a trailing partial header");
        net.minecraft.nbt.NBTTagCompound nbtA = new net.minecraft.nbt.NBTTagCompound();
        net.minecraft.nbt.NBTTagCompound nbtB = new net.minecraft.nbt.NBTTagCompound();
        nbtA.setInteger("x", 7);
        nbtB.setInteger("x", 7);
        net.minecraft.nbt.NBTTagList listA = new net.minecraft.nbt.NBTTagList();
        net.minecraft.nbt.NBTTagList listB = new net.minecraft.nbt.NBTTagList();
        listA.appendTag(new net.minecraft.nbt.NBTTagString("same"));
        listB.appendTag(new net.minecraft.nbt.NBTTagString("same"));
        nbtA.setTag("list", listA);
        nbtB.setTag("list", listB);
        check(nbtA.hashCode() == nbtB.hashCode(), "NBT hash codes are content hashes for repeat fingerprints");
        check(GuiCapture.clearColorWriteMask(0) == 15, "default clear writes all color channels");
        check(GuiCapture.clearColorWriteMask(1 << 9) == 14
                && GuiCapture.clearColorWriteMask((1 << 10) | (1 << 12)) == 5
                && GuiCapture.clearColorWriteMask(15 << 9) == 0,
                "clear color mask inverts the packed disabled-channel bits in RGBA order");
        feed.discard();
        EntityCapture.attach(feed);
        modelChecks(feed, buffer);
        CameraBridgeCheck.run(feed, buffer);
        BoatBridgeCheck.run(feed, buffer);
        JavaPoseBridgeCheck.run(feed, buffer);
        ShadowBridgeCheck.run(feed, buffer);
        MirrorBridgeCheck.run();
        feed.discard();
        feed.resetWorld(false, true);
        feed.resetWorld(true, false);
        check((long) field(FeedBuffer.class, "position", feed) == 40,
                "world lifecycle records are a header-only tag plus the world-flags record");
        check(buffer.get(I32, 0) == 5 && buffer.get(I32, 4) == 0 && buffer.get(I32, 20) == 33 && buffer.get(I32, 24) == 0,
                "reload and unload have distinct wire tags and empty payloads");
        check(buffer.get(I32, 8) == 56 && buffer.get(I32, 12) == 4 && buffer.get(I32, 16) == 1
                && buffer.get(I32, 28) == 56 && buffer.get(I32, 32) == 4 && buffer.get(I32, 36) == 0,
                "each reset's world-flags record carries the dimension's sky light");
        Files.write(Path.of("build", "bridge-check", "world-resets.bin"), buffer.asSlice(0, 40).toArray(ValueLayout.JAVA_BYTE));
        feed.discard();
        feed.ambientOcclusion(true);
        feed.ambientOcclusion(false);
        check((long) field(FeedBuffer.class, "position", feed) == 24, "ambient-occlusion record is header + u32");
        check(buffer.get(I32, 0) == FeedBuffer.TAG_AMBIENT_OCCLUSION && buffer.get(I32, 4) == 4 && buffer.get(I32, 8) == 1
                && buffer.get(I32, 12) == FeedBuffer.TAG_AMBIENT_OCCLUSION && buffer.get(I32, 16) == 4 && buffer.get(I32, 20) == 0,
                "ambient-occlusion on/off wire values");
        Files.write(Path.of("build", "bridge-check", "ambient-occlusion.bin"),
                buffer.asSlice(0, 24).toArray(ValueLayout.JAVA_BYTE));
        feed.discard();
        int[] mins = { 9728, 9986, 9728, 9728 };
        for (int layer = 0; layer < 4; layer++) {
            feed.terrainSampler(layer, mins[layer], 9728, 0f, 4f, 0f, 4, 16f);
        }
        feed.terrainSampler(0, 9984, 9729, 1f, 2f, 1.5f, 2, 2f);
        check((long) field(FeedBuffer.class, "position", feed) == 200, "five terrain-sampler records are 40 bytes each");
        check(buffer.get(I32, 0) == FeedBuffer.TAG_TERRAIN_SAMPLER && buffer.get(I32, 4) == 32 && buffer.get(I32, 8) == 0
                && buffer.get(I32, 12) == 9728 && buffer.get(I32, 24) == Float.floatToRawIntBits(4.0f) && buffer.get(I32, 32) == 4
                && buffer.get(I32, 36) == Float.floatToRawIntBits(16.0f),
                "layer 0 sampler record fields");
        check(buffer.get(I32, 40) == FeedBuffer.TAG_TERRAIN_SAMPLER && buffer.get(I32, 48) == 1 && buffer.get(I32, 52) == 9986,
                "layer 1 sampler record fields");
        check(buffer.get(I32, 160) == FeedBuffer.TAG_TERRAIN_SAMPLER && buffer.get(I32, 172) == 9984
                && buffer.get(I32, 176) == 9729 && buffer.get(I32, 188) == Float.floatToRawIntBits(1.5f) && buffer.get(I32, 192) == 2
                && buffer.get(I32, 196) == Float.floatToRawIntBits(2.0f),
                "variant sampler record fields");
        Files.write(Path.of("build", "bridge-check", "terrain-samplers.bin"),
                buffer.asSlice(0, 200).toArray(ValueLayout.JAVA_BYTE));
        feed.discard();
        // Texture-region conversion: pure, no GL — the actual unpack layout is honored.
        java.nio.IntBuffer src = java.nio.ByteBuffer.allocateDirect(40).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        for (int i = 0; i < 10; i++) {
            src.put(i, 0x80402010 + i);
        }
        src.position(1).limit(10);
        byte[] conv = EntityTextures.regionBytes(java.nio.IntBuffer.wrap(new int[] {0x80402010}), 1, 1, 0, 0, 0, 4, false);
        check(conv != null && conv.length == 4
                && (conv[0] & 255) == 64 && (conv[1] & 255) == 32 && (conv[2] & 255) == 16 && (conv[3] & 255) == 128,
                "BGRA/REV 0x80402010 -> RGBA [64,32,16,128]");
        conv = EntityTextures.regionBytes(src, 2, 1, 4, 1, 1, 4, false);
        check(conv != null && (conv[3] & 255) == 128 && (conv[7] & 255) == 128, "padded source still converted");
        check(src.position() == 1 && src.limit() == 10, "conversion leaves position/limit untouched");
        conv = EntityTextures.regionBytes(java.nio.IntBuffer.wrap(new int[] {0xff010203}), 1, 1, 0, 0, 0, 4, false);
        check(conv != null && (conv[0] & 255) == 1 && (conv[1] & 255) == 2 && (conv[2] & 255) == 3 && (conv[3] & 255) == 255,
                "0xff010203 -> [1,2,3,255]");
        // Padded layout: position 1, rowLength 4, skipRows 1, skipPixels 1 -> ints 6,7.
        java.nio.IntBuffer padded = java.nio.ByteBuffer.allocateDirect(40).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        for (int i = 0; i < 10; i++) {
            padded.put(i, 0x10000000 | (i << 8) | (i + 1));
        }
        padded.position(1).limit(10);
        conv = EntityTextures.regionBytes(padded, 2, 1, 4, 1, 1, 4, false);
        check(conv != null && ((conv[2] & 255) | ((conv[1] & 255) << 8) | ((conv[0] & 255) << 16) | ((conv[3] & 255) << 24)) == (0x10000000 | (6 << 8) | 7)
                && ((conv[6] & 255) | ((conv[5] & 255) << 8) | ((conv[4] & 255) << 16) | ((conv[7] & 255) << 24)) == (0x10000000 | (7 << 8) | 8),
                "padded layout reads source ints 6,7");
        conv = EntityTextures.regionBytes(java.nio.IntBuffer.wrap(new int[] {0x80402010}), 1, 1, 0, 0, 0, 4, true);
        check(conv != null && (conv[0] & 255) == 32 && (conv[1] & 255) == 64 && (conv[2] & 255) == 128 && (conv[3] & 255) == 16,
                "SWAP_BYTES reverses the word");
        // alignment 8, rowLength 3 -> row stride rounds to 4 ints.
        java.nio.IntBuffer al = java.nio.ByteBuffer.allocateDirect(48).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        for (int i = 0; i < 12; i++) {
            al.put(i, i == 4 ? 0x80402010 : 0);
        }
        conv = EntityTextures.regionBytes(al, 1, 2, 3, 0, 0, 8, false);
        check(conv != null && (conv[6] & 255) == 16 && (conv[7] & 255) == 128, "alignment 8 row stride honored");
        // non-native order reads the physical bytes.
        java.nio.ByteBuffer be = java.nio.ByteBuffer.allocateDirect(8).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(0, 0x80402010).putInt(4, 0xff010203);
        conv = EntityTextures.regionBytes(be.order(java.nio.ByteOrder.BIG_ENDIAN).asIntBuffer(), 2, 1, 0, 0, 0, 4, false);
        check(conv != null && (conv[0] & 255) == 32 && (conv[1] & 255) == 64 && (conv[2] & 255) == 128 && (conv[3] & 255) == 16
                && (conv[4] & 255) == 2 && (conv[5] & 255) == 1 && (conv[6] & 255) == 255 && (conv[7] & 255) == 3,
                "big-endian buffer matches physical bytes");
        check(EntityTextures.regionBytes(java.nio.IntBuffer.wrap(new int[2]), 4, 4, 0, 0, 0, 4, false) == null, "short limit rejected");
        check(EntityTextures.regionBytes(java.nio.IntBuffer.wrap(new int[2]), 0, 1, 0, 0, 0, 4, false) == null, "zero width rejected");
        check(EntityTextures.regionBytes(src, 1, 1, 4, -1, 0, 4, false) == null, "negative skip rejected");
        check(EntityTextures.regionBytes(java.nio.IntBuffer.wrap(new int[4096]), 4096, 4096, 0, 0, 0, 4, false) == null, "overflow rejected");
        // Wire record: one 28-byte header + 8-byte payload.
        feed.textureRegion(9002, 1, 1, 2, 1,
                new byte[] {64, 32, 16, (byte) 128, 1, 2, 3, (byte) 255});
        check((long) field(FeedBuffer.class, "position", feed) == 40, "texture-region record is 40 bytes");
        check(buffer.get(I32, 0) == FeedBuffer.TAG_ENTITY_TEXTURE_REGION && buffer.get(I32, 8) == 9002
                && buffer.get(I32, 12) == 1 && buffer.get(I32, 16) == 1 && buffer.get(I32, 20) == 2 && buffer.get(I32, 24) == 1
                && buffer.get(I32, 28) == 8 && buffer.get(ValueLayout.JAVA_BYTE, 32) == 64 && buffer.get(ValueLayout.JAVA_BYTE, 39) == (byte) 255,
                "texture-region header + payload fields");
        Files.write(Path.of("build", "bridge-check", "texture-region.bin"),
                buffer.asSlice(0, 40).toArray(ValueLayout.JAVA_BYTE));
        feed.discard();
        boolean rejected = false;
        try {
            feed.textureRegion(9002, 1, 1, 2, 1, new byte[] {1, 2, 3});
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected && (long) field(FeedBuffer.class, "position", feed) == 0, "invalid region never partially writes");
        feed.discard();
        // publishRegions: the actual helper — GL id 77 -> native handle 9002.
        Map<Integer, Object> dims = field(EntityTextures.class, "DIMENSIONS", null);
        sent.add(77);
        versions.put(77, 9002);
        var sizeType = Class.forName("com.rustvulkan.EntityTextures$Size");
        var sizeCtor = sizeType.getDeclaredConstructor(int.class, int.class, boolean.class);
        sizeCtor.setAccessible(true);
        dims.put(77, sizeCtor.newInstance(3, 2, true));
        java.nio.IntBuffer px = java.nio.IntBuffer.wrap(new int[] {0x80402010, 0xff010203});
        check(EntityTextures.publishRegions(77, 1, 1, 2, 1, px,
                new EntityTextures.Unpack(0, 0, 0, 4, false)), "valid region publishes");
        check((long) field(FeedBuffer.class, "position", feed) == 40
                && buffer.get(I32, 0) == FeedBuffer.TAG_ENTITY_TEXTURE_REGION && buffer.get(I32, 8) == 9002,
                "region writes the NATIVE handle, not the GL id");
        check(buffer.get(ValueLayout.JAVA_BYTE, 32) == 64 && buffer.get(ValueLayout.JAVA_BYTE, 35) == (byte) 128
                && buffer.get(ValueLayout.JAVA_BYTE, 36) == 1 && buffer.get(ValueLayout.JAVA_BYTE, 39) == (byte) 255,
                "region payload converts BGRA/REV pixels");
        used.add(9002);
        check(!EntityTextures.publishRegions(77, 1, 1, 2, 1, px, new EntityTextures.Unpack(0, 0, 0, 4, false))
                && (long) field(FeedBuffer.class, "position", feed) == 40,
                "a handle used this frame refuses to patch");
        used.clear();
        dims.put(77, sizeCtor.newInstance(3, 2, false));
        check(!EntityTextures.publishRegions(77, 1, 1, 2, 1, px, new EntityTextures.Unpack(0, 0, 0, 4, false)),
                "non-RGBA8 storage refuses the patch");
        dims.put(77, sizeCtor.newInstance(3, 2, true));
        check(!EntityTextures.publishRegions(77, -1, 1, 2, 1, px, new EntityTextures.Unpack(0, 0, 0, 4, false)),
                "negative origin refused");
        check((long) field(FeedBuffer.class, "position", feed) == 40, "rejections emit nothing");
        feed.discard();
        // A buffer too small for the second chunk: nothing must publish.
        dims.put(77, sizeCtor.newInstance(1024, 257, true));
        java.nio.IntBuffer big = java.nio.IntBuffer.allocate(1024 * 256);
        check(!EntityTextures.publishRegions(77, 0, 0, 1024, 257, big, new EntityTextures.Unpack(0, 0, 0, 4, false))
                && (long) field(FeedBuffer.class, "position", feed) == 0,
                "insufficient source never partially publishes");
        // 257 valid rows -> two records (256 + 1 rows), correct y offsets and native id.
        java.nio.IntBuffer big2 = java.nio.IntBuffer.allocate(1024 * 257);
        check(EntityTextures.publishRegions(77, 0, 0, 1024, 257, big2, new EntityTextures.Unpack(0, 0, 0, 4, false)),
                "large valid region publishes");
        check((long) field(FeedBuffer.class, "position", feed) == (32L + 1024 * 256 * 4) + (32 + 1024 * 4),
                "two chunked records for a >1MiB region");
        check(buffer.get(I32, (32 + 1024 * 256 * 4)) == FeedBuffer.TAG_ENTITY_TEXTURE_REGION
                && buffer.get(I32, (32 + 1024 * 256 * 4) + 8) == 9002
                && buffer.get(I32, (32 + 1024 * 256 * 4) + 16) == 256
                && buffer.get(I32, (32 + 1024 * 256 * 4) + 20) == 1024
                && buffer.get(I32, (32 + 1024 * 256 * 4) + 24) == 1,
                "second chunk keeps y offset/height/native id");
        check(!EntityTextures.publishRegions(77, 0, 0, 1, 1, px,
                new EntityTextures.Unpack(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 4, false))
                && (long) field(FeedBuffer.class, "position", feed) == (32L + 1024 * 256 * 4) + (32 + 1024 * 4),
                "unpack overflow rejected without exception");
        feed.discard();
        EntityTextures.reset();
        check(versions.isEmpty() && used.isEmpty(), "world reset releases texture generations");
        System.out.println("Entity bridge checks passed: texture lifetimes, CPU model export, hierarchy validation, model/pose wire layout.");
    }

    private static void modelChecks(FeedBuffer feed, MemorySegment buffer) throws Exception {
        ModelPig pig = new ModelPig();
        ModelRenderer[] roots = {pig.head, pig.body, pig.leg1, pig.leg2, pig.leg3, pig.leg4};
        var nodes = EntityModels.snapshot(roots, EntityBridgeCheck::quads, ignored -> false);
        check(nodes.size() == 6 && nodes.getFirst().quads().size() == 12, "CPU pig geometry includes head and snout");
        check(nodes.stream().mapToInt(node -> node.quads().size()).sum() == 42, "all seven boxes were exported");
        check(nodes.getFirst().bind().y() == 0.75F, "model coordinates convert to block units");
        float x = nodes.getFirst().quads().getFirst()[0];
        var original = quads(pig.head.cubeList.getFirst())[0].vertexPositions[0];
        quads(pig.head.cubeList.getFirst())[0].vertexPositions[0] =
                new net.minecraft.client.model.PositionTextureVertex(99, 99, 99, 0, 0);
        check(nodes.getFirst().quads().getFirst()[0] == x, "exported geometry is copied, not borrowed from mutable model data");
        quads(pig.head.cubeList.getFirst())[0].vertexPositions[0] = original;
        feed.discard();
        EntityModels.writeDefinition(feed, 3, nodes);
        check((long) field(FeedBuffer.class, "position", feed) == 9112, "mesh and model wire sizes");
        check(buffer.get(I32, 8808) == FeedBuffer.TAG_ENTITY_MODEL && buffer.get(I32, 8820) == 6, "model definition follows complete meshes");
        ByteArrayOutputStream fixture = new ByteArrayOutputStream();
        fixture.writeBytes(buffer.asSlice(0, 9112).toArray(ValueLayout.JAVA_BYTE));
        feed.discard();
        var material = EntityModels.Material.opaque(7, 15728880);
        var hurtMaterial = material.withOverlay(1, 0, 0, 0.3F);
        float[] copy = hurtMaterial.overlay();
        copy[3] = 0.9F;
        check(material.overlay()[3] == 0 && hurtMaterial.overlay()[3] == 0.3F, "overlay values are immutable and independent per material");
        EntityCapture.nativeFire(42, 30_000_000.25, 65.5, 3, 0.9F, 0.9F, 0, 180, 15728880);
        check((long) field(FeedBuffer.class, "position", feed) == 60, "entity fire record size");
        check(buffer.get(I32, 0) == FeedBuffer.TAG_ENTITY_FIRE && buffer.get(I32, 8) == 42, "entity fire identity");
        check(Float.intBitsToFloat(buffer.get(I32, 36)) == 0.9F && Float.intBitsToFloat(buffer.get(I32, 48)) == 180
                && Float.intBitsToFloat(buffer.get(I32, 56)) == 240, "fire dimensions, orientation, lightmap wire order");
        fixture.writeBytes(buffer.asSlice(0, 60).toArray(ValueLayout.JAVA_BYTE));
        for (float width : new float[] {0, -1, Float.NaN, Float.POSITIVE_INFINITY, Float.MIN_VALUE}) {
            check(!EntityCapture.validFireShape(width, 0.9F, 0), "invalid fire width or excessive layer count rejected");
        }
        Path fixtureDirectory = Path.of("build", "bridge-check");
        Files.createDirectories(fixtureDirectory);
        Files.write(fixtureDirectory.resolve("entity-model.bin"), fixture.toByteArray());
        ModelRenderer parent = new ModelRenderer(pig, 0, 0);
        ModelRenderer child = new ModelRenderer(pig, 0, 0);
        parent.addChild(child);
        var hierarchy = EntityModels.snapshot(new ModelRenderer[] {parent}, EntityBridgeCheck::quads, ignored -> false);
        check(hierarchy.getFirst().parent() == -1 && hierarchy.get(1).parent() == 0, "parent precedes child");
        child.addChild(parent);
        boolean rejected = false;
        try {
            EntityModels.snapshot(new ModelRenderer[] {parent}, EntityBridgeCheck::quads, ignored -> false);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "cyclic models must be rejected before serialization");
        EntityModels.reset();
        // Tile-entity scope: identity keys on the packed position and a
        // worldless tile still produces a light value (0), so TESR poses never
        // NPE in the dispatcher path.
        net.minecraft.tileentity.TileEntitySign sign = new net.minecraft.tileentity.TileEntitySign();
        check(JavaModelCapture.idFor(sign) == sign.getPos().hashCode(), "tile identity is the packed block position");
        check(JavaModelCapture.lightFor(sign) == 0 && JavaModelCapture.idFor(0.5) == 0,
                "worldless tile and unknown owners degrade instead of throwing");
    }

    private static TexturedQuad[] quads(ModelBox box) {
        try {
            return field(ModelBox.class, "quadList", box);
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Class<?> owner, String name, Object target) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(target);
    }

    private static void check(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
