# Facet native-memory write-site census (jemalloc OOB candidates)

Repo: `/home/hatch/workspace/facet` @ `63e4d5cd82b1db5c06ab5862eaade64536da0918` (working tree HEAD at census time). Scope: all `src/main/java` = `facet-core/src/main/java` + `facet-vulkan/src/main/java` + `forge122/src/main/java` (1260 .java files). Census only — no crash judgment.

## Search counts (mechanical, this scope)

| pattern | hits |
|---|---|
| memPut* | 422 |
| memCopy( | 68 |
| memSet( | 27 |
| memAlloc*/memCalloc*/allocateDirect/stackMalloc* (alloc sites) | 184 |
| ByteBuffer absolute put(int,…)/putX(int,…) | 1308 |
| vkMapMemory( | 16 |
| vkCmdCopyBuffer/ToImage/ImageToBuffer/BlitImage (incl. comment hits) | 65 |
| MemorySegment.copy( (FFM) | 56 |
| MemorySegment.ofAddress( (view creation) | 26 |
| glReadPixels/glGetTexImage/glGetBufferSubData/getBufferSubData | 103 |
| memByteBuffer/mem*Buffer view creation | 187 |
| sun.misc.Unsafe / Unsafe. direct uses | 0 |

**UNSAFE verdict:** `rg UNSAFE|Unsafe` = 31 textual hits, all comments/identifiers — `MemoryUtilities.encode{ASCII,UTF8,UTF16}Unsafe` (LWJGL2-compat port, see §A row A-56), a JOML comment (`VulkanBackendAdapter.java:1013-1016`), and `hasUnsafeConst` flags. No `sun.misc.Unsafe` field, no `Unsafe.put*` anywhere in scope. The unchecked-write surface is LWJGL `MemoryUtil.memPut*/memCopy/memSet` (which wrap Unsafe internally via MemUtil) + FFM `MemorySegment.ofAddress(...).reinterpret(...)` views.

**Reachable codes:** `YES-R` = per-frame render/draw/upload path in a game session (can run before any font-atlas reload). `YES-S` = session on-demand (texture materialize/announce, display-list compile, GL-emulation entry the game calls while rendering). `NO` = init/shader-compile only, or dump/probe-gated off by default. `CALLER` = generic GL/LWJGL-compat wrapper: destination is a caller-supplied pointer/buffer, reachability follows the game calling that GL entry.

**Diverge codes:** `No` = write length/offset guarded or same expression as allocation. `Possible` = a guard exists in a callee/caller not at the write site, or int arithmetic can wrap differently between alloc and write. `YES-int` = allocation and write lengths are *different* expressions, one in `int` (wrap-prone) and one in `long`/loop-bound. `Checked` = JVM/FFM bounds-checked write (ByteBuffer.put, MemorySegment.copy) — cannot corrupt jemalloc directly even if the index is wrong (throws), unless backed by an overstated `memByteBuffer`/`ofAddress().reinterpret(n)` view (then see §D).

## A. Computed-length native writes (memCopy / memSet) — main table

Wrapper *definitions* (`gtnh/bytebuf/MemoryUtilities.java:597-604,640-661`, `gtnh/lwjgl2/memory/MemoryUtilities.java:264-269`, `MultiReleaseMemCopy.java:29`) are one grouped row each (A-55); every non-definition site is a row.

| # | site file:line | allocation size expression | write length/offset expression | alloc↔write diverge? | reachable pre-font-reload? |
|---|---|---|---|---|---|
| A-01 | facet-vulkan/.../vulkan/VulkanFrameArena.java:818 | VulkanHostBuffer(align(target)), target=min(MAX_VERTEX_BYTES,max(required,old*2)) (:801-815) | memCopy len=copyBytes=min(vertexCursor,old.size) (:816) | No (copyBytes<=old.size<=new target when required<=target) | YES-R (arena growth during frame recording) |
| A-02 | VulkanFrameArena.java:845 | VulkanHostBuffer(align(target)) index twin (:832-842) | memCopy len=min(indexCursor,old.size) (:843) | No | YES-R |
| A-03 | VulkanUniformBuffer.java:115 | create(alignToDevice(grown)), grown=max(required,prev*1.5) (:103-105) | memCopy previous→replacement len=previousSize (:115) | No (previousSize is the tracked written size) | YES-R (terrain uniform growth) |
| A-04 | VulkanHostBuffer.java:225 | new VulkanHostBuffer(grown=max(required,size*2)) (:220-223) | memCopy old→new len=this.size (:225) | No | YES-R |
| A-05 | SpirvShaders.java:312/314 | memAlloc(data.length) (:312) | memCopy(data,buffer) len=data.remaining()==data.length | No | NO (shader load) |
| A-06 | VulkanModelInstances.java:506 | ensurePoolCapacity(poolVertexUsed+vBytes) (:505→524-530) | memCopy len=vBytes=(long)vertexCount*VERTEX_BYTES at +poolVertexUsed (:503,506) | No (ensure refuses/ grows to >=used+len) | YES-R (model pool sync per frame) |
| A-07 | VulkanModelInstances.java:507 | ensurePoolCapacity(poolIndexUsed+iBytes) (:505) | memCopy len=iBytes=(long)indexCount*4 at +poolIndexUsed (:504,507) | No | YES-R |
| A-08 | VulkanModelInstances.java:533-534 | VulkanHostBuffer(vCapacity=max(1MiB,used,old*2)) (:528-531) | memCopy len=poolVertexUsed / poolIndexUsed | No (used<=old.size<=vCapacity) | YES-R |
| A-09 | DirectGlSampledImage.java:349 | new VulkanHostBuffer(byteSize) (:347) | memCopy len=byteSize=(long)w*h*depth*4 (:346) or bcExpectedBytes | No (same long variable) | YES-S (sampled-image upload) |
| A-10 | TextureUploadService.java:189/193 | nmemAlloc(byteCount) (:189) | memCopy src→copy len=byteCount (:193) | No for write (alloc==len same long var); source over-read is caller's buffer contract | YES-S (queued texture upload snapshot) |
| A-11 | FontBatch.java:615 | facet$ensurePendingFontCapacity(pending+sep+bytes) (:611) → memAlloc(capacity pow2>=bytes) (:868) or MappedRun.allocate(capacity) (:857) | memCopy len=vertexStride at base+pendingBytesUsed (:615) | Possible-int: `bytes=vertexCount*vertexStride` is **int** (:606) and the ensure arg is int; stride is a known small font format, count is per-glyph-run — wrap needs ~2^31/stride vertices in one run | YES-R (font draw append; pre-reload session rendering) |
| A-12 | FontBatch.java:616-617 | same as A-11 | memCopy len=vertexStride at base+pending+vertexStride | Possible-int (same int bytes) | YES-R |
| A-13 | FontBatch.java:640 | same as A-11 (ensure at :611 before copy) | memCopy len=bytes=vertexCount*vertexStride (int, :606) | Possible-int as A-11 | YES-R |
| A-14 | FontBatch.java:860 | runAllocator.allocate(capacity) (:857), capacity=pow2>=bytes arg (:855) | memCopy mapped→replacement len=pendingBytesUsed (:860) | No (pendingBytesUsed<=old capacity<=new capacity) | YES-R (font buffer growth) |
| A-15 | FontBatch.java:870-871 | memAlloc(capacity pow2) (:868) | memCopy pending→grown len=pendingBytesUsed | No | YES-R |
| A-16 | FontBatch.java:879-880 | pendingVertices (existing memAlloc buffer) (:854) | memCopy mapped→pendingVertices len=pendingBytesUsed | No (growth to capacity>=bytes happened at :867-877) | YES-R |
| A-17 | FontBatch.java:1077-1078 | memAlloc(bytes), bytes=run.vertexCount*run.stride (**int**, :1065) | memCopy run.address→copy len=bytes (same int var) | No divergence alloc-vs-write (same var); int wrap would shrink both together (data truncation, not OOB) | YES-R (retained refused font run) |
| A-18 | InstanceDataStore.java:706 | ring slice: capacities[slot] records * RECORD_BYTES; grow() at :700 if records+1>capacities | memCopy len=copy=min(pushBlock.capacity(),RECORD_BYTES) at sliceBase+records*RECORD_BYTES (:704-706) | No (grow-or-refuse guard :700-703) | YES-R (per-instance record) |
| A-19 | InstanceDataStore.java:708 | same slice as A-18 | memSet at target+copy len=RECORD_BYTES-copy | No (copy+set==RECORD_BYTES) | YES-R |
| A-20 | InstanceDataStore.java:749 | ring.alloc(slot,wanted) wanted=max(cap*RECORD*2,(records+1)*RECORD) (:740-742) | memCopy from→to len=(long)records*RECORD_BYTES (:749) | No (offset<0 refused :743) | YES-R |
| A-21 | VulkanContext.java:1045 | texture staging ring slot reserved in resolver (stagingOffset for request.byteCount) | memCopy src→staging+stagingOffset len=request.byteCount | No if resolver reserves >=byteCount (same field) | YES-S (texture upload record) |
| A-22 | VulkanContext.java:4135 | facet$reserveUploadSlot(paddedLength) (:4128), <0 → fallback (:4129-4132) | memCopy len=length<=paddedLength at uploadRingMapped+stagingOffset | No | YES-S (buffer upload staging) |
| A-23 | VulkanContext.java:4201 | memByteBuffer(uploadRingMapped+stagingOffset,(int)paddedLength) (:4199) after reserve (:4190) | memCopy(window,staging) — LWJGL Buffer form copies min(remaining) | No (window remaining<=padded; view capacity==padded) | YES-S |
| A-24 | VulkanContext.java:7457 | upload ring slot (A-22) + facet$zeroUploadTail | memSet at ring+off+length len=paddedLength-length | No when length<=paddedLength | YES-S |
| A-25 | VulkanContext.java:7465 | ensureStagingCapacity(paddedLength) (:7464) staging buffer | memCopy len=length | No | YES-S (immediate staging fallback) |
| A-26 | VulkanContext.java:7475 | ensureStagingCapacity(paddedLength); memByteBuffer(stagingMapped,(int)paddedLength) (:7473-7474) | memCopy(source.duplicate(),staging) | No | YES-S |
| A-27 | VulkanDynamicMesh.java:538 | vertexWriteAddress(vertexBytes,stride) reserves stride bytes (owned/frame buffer, grows or returns 0) | memSet(base,0,layout.stride) in nextVertex() (:535-539) | No (reserve precedes; 0-address callers check) | YES-R (every dynamic-mesh vertex) |
| A-28 | VulkanDynamicMesh.java:740,767,825 | vertexWriteAddress(vertexBytes,addedVertices) (:726,760), addedVertices=(long)stride*count (:722,759) | memCopy len=addedVertices (long) | No (target==0 refused :734-736,761-763) | YES-R (immediate batch append) |
| A-29 | VulkanDynamicMesh.java:841 | transform stage memAlloc(TRANSFORM_STAGE_BYTES=256KiB) (:891) | memCopy src+offset*stride→stage len=chunkBytes=(long)chunk*stride (:840); chunk<=STAGE/stride (:837-839) | Possible: chunkVertices=max(1,STAGE/stride) (:837) → if stride>256KiB, chunkBytes=stride>stage alloc | YES-R (non-identity transformed append) |
| A-30 | VulkanDynamicMesh.java:874 | destination reserved as A-28; stage as A-29 | memCopy stage→vertexTarget+offset*stride len=chunkBytes | Possible only via A-29 stride>stage edge | YES-R |
| A-31 | VulkanDynamicMesh.java:1079,1083 | new VulkanHostBuffer(max(INITIAL,written*2+4)) (:1071-1076) | memCopy len=vertexBytesWritten / indexBytesWritten | No | YES-R (arena promotion) |
| A-32 | VulkanGlTexture.java:4787 | memAlloc((int)bytes) (:4786) | memCopy staging→copy len=bytes (long) | YES-int possible: alloc casts long→int (truncates >2GiB) while copy length stays long. Site is mirror-dump readback of one mip level | NO (dump-gated readback) |
| A-33 | VulkanGlTexture.java:5258 | staging destination sized by caller upload path (requiredUploadBytes validated w*h*4 in long, :3031-3075 per prior census) | memCopy per row len=rowBytes=pixelWidth*4 (int :5256) at (h-1-y)*rowBytes (long offset :5259) | No when upstream validation holds; rowBytes int wraps only if pixelWidth>2^29 (validation refuses >Integer.MAX_VALUE bytes first) | YES-S (FLIP_ROWS lab path in putStagingPixels; off by default flag) |
| A-34 | VulkanGlTexture.java:5262 | staging destination sized bytes (same validated upload) | memCopy pixels→destination len=bytes (long) | No (validated == alloc) | YES-S (every whole-image texture upload staging fill) |
| A-35 | DirectGlCaptureEntry.java:2125 | storage shadow ByteBuffer (BufferStorageRecord logical size) (:2111-2115) | memSet addr+offset len=size, guarded mapRangeOffset(offset,size,capacity)>=0 (:2122) | No | CALLER/YES-S (glClearBufferSubData emulation) |
| A-36 | DirectGlCaptureEntry.java:2169 | destination = caller `out` pointer (glGetBufferSubData out-param contract) | memCopy view+offset→out len=size, guarded vs view capacity (:2166) | Write-overflow depends on caller's out buffer (not allocated here) | CALLER (GL readback entry) |
| A-37 | DisplayListVBOBuilder.java:189 | memAlloc(needed=sum buffer.remaining()) (:177-182, **int sum**) | memCopy len=buffer.remaining() at cumulative dst (:186-190) | Possible-int: `needed` int sum can wrap if merged buffers total >2GiB; each len is int remaining | YES-S (display-list compile/merge) |
| A-38 | LineQuads.java:177 | caller dst sized segmentCount(mode,count)*VERTICES_PER_SEGMENT*quadSize (DisplayListVBOBuilder.java:136 int mul, or streaming lineQuadBuffer growPow2) | memCopy(src+srcOffsets[i],out,size=element bytes) per dst element (:167-177) | No if caller alloc computed from same segmentCount; int mul at DisplayListVBOBuilder:136 is the wrap point | YES-R (line draws) |
| A-39 | PersistentStreamingBuffer.java:59 | GlStreamingRing.create(capacity) (:47); ring.reserve(size,align) (:57) | memCopy data+position→ring.address+offset len=size=data.remaining() | No (reserve<0 refused :58) | YES-R (tessellator streaming upload) |
| A-40 | StreamingUploader.java:85 | mapped range capacity checked overflows() (:65-76); mapBufferRangeAddress(0,dataSize) (:78) | memCopy len=dataSize=data.remaining() (:77,85) | No | YES-R |
| A-41 | TessellatorStreamingDrawer.java:582 | ensureExtStaging(combinedBytes=Math.multiplyExact(vertexCount,combinedStride)) (:560-561) | memCopy per vertex len=vertexSize at dst+vertex*combinedStride (:578-583) | No (multiplyExact throws on overflow; staging ensured to combinedBytes) | YES-R (extended-attrib tessellator draw) |
| A-42 | IndexedDrawCapture.java:194 | memAlloc(vertexCount*tightStride) **int** (:191) | memCopy len=(long)vertexCount*tightStride (:194) | YES-int: alloc int product vs copy long product diverge on overflow (vertexCount from max-minVindex) | YES-S (indexed draw capture at record/compile) |
| A-43 | IndexedDrawCapture.java:273 (and :247-267 memPut twins) | same dst as A-42 (vertexData) | copyStrided: memCopy/memPut{Int,Long} len=attribBytes per vertex, dst+=dstStride, vertexCount iterations | YES-int via A-42 alloc; per-element writes themselves exact | YES-S |
| A-44 | IndexedDrawBatchBuilder.java:137 | memAlloc((int)totalIndexBytes) (:116); total>2GiB throws (:100) | memCopy len=idxBytes=indexCount*4 (int :132) at eboAddr+eboBytePos cumulative | No (total checked long before cast; cumulative sum==total) | YES-S (batch build) |
| A-45 | FrameLinearStagingRingAdapter.java:115 | ring slot capacity; guard remaining>capacity-offset throws (:104-110) | memCopy len=remaining at ring.mappedAddress(slot,offset) | No (explicit guard) | YES-R (frame staging write) |
| A-46 | VanillaLane2FastPath.java:344 | ring.alloc(slot,bytes=(long)vertexCount*stride,16) (:338-339) | memCopy len=bytes at ring.mappedAddress(slot,offset); offset<0 or >Integer.MAX refused (:340) | No | YES-R (lane2 vanilla batch append) |
| A-47 | PackCaptureRing.java:79 | nmemAlloc/nmemRealloc(grown) grown int-doubling while<grown<needed (:240-246) | memCopy len=byteLength (int param) at address+offset, offset=int byteSize (:76-80) | Possible-int: needed=offset+byteLength int (:78); grown*=2 int wrap below needed → undersized realloc then copy byteLength | YES-R (pack capture per draw) |
| A-48 | PackGpuVertexRepack.java:844 | raw staging segment sized by job staging pass (cumulative pj.rawOffset/pj.byteLength) | memCopy pj.vertexAddress→rawSeg+pj.rawOffset len=pj.byteLength | No evidence of divergence at site (rawOffset assigned by staging allocator) | YES-R (pack miss repack) |
| A-49 | Lane1TerrainFrontend.java:5878 (inner write()) | host VulkanHostBuffer (terrain slab space); length/offset supplied by TerrainSectionStore callers | memCopy src→host.mappedAddress+offsetBytes len=length — **no bounds check in this method** (:5874-5879) | Possible: relies entirely on caller reserving offset+length in slab space | YES-R (terrain section upload) |
| A-50 | WorldVertexBufferUploaderMixin.java:417 | memAlloc(max(compactedBytes=multiplyExact(vertices,28),16KiB)) (:404-410) | memCopy per field len=facet$repack[s+1] at into+=len, per vertex (:416-419) | Possible: divergence iff sum(repack field lengths)!=compactedStride(28) for a cached mod format (table built from format, not rechecked here) | YES-R (world vertex upload, mod particle formats) |
| A-51 | WorldVertexBufferUploaderMixin.java:462 | memAlloc(max(copyBytes=multiplyExact(vertices,stride),16KiB)) (:453-459) | memCopy len=copyBytes | No | YES-R (K6 one-copy path) |
| A-52 | FacetFontGlyphCapture.java:634,1270 | ensureBufferedCapacity(bufferedVertexCount*STRIDE+needed) → allocateDirect(capacity pow2>=bytes) (:993-1003,1009-1010); needed=(4 or 6)*STRIDE (:627,1263) | memCopy(base-STRIDE,base,STRIDE) strip separator (:634,1270) | Possible-int: bufferedVertexCount*STRIDE int in ensure arg; wrap needs >2^31/24 bytes in one string segment | YES-R (font glyph capture during text rendering) |
| A-53 | FacetFontGlyphCapture.java:1011 | allocateDirect(capacity), capacity=pow2>=max(oldCap,bytes-1)<<1 (:1009-1010) | memCopy old→grown len=buffer.capacity() | No | YES-R (buffered-quads growth) |
| A-54 | VulkanTextureRegistry.java:2140 | caller `out` ByteBuffer; guard (long)out.remaining()>=(total<<2) (:2131-2132), total=width*height **int** (:2126) | memSet addr+(available<<2) len=(total-available)<<2; twin memPutInt at addr+(i<<2) (:2137) | Possible-int: total wraps negative → guard `(long)total<<2` also negative/wrapped; memSet len derived from same wrapped total. Needs w*h near 2^31 (animated-texture patch dims) | YES-S (animated texture toRgba) |
| A-55 | wrapper definitions: gtnh/bytebuf/MemoryUtilities.java:597-604,640-661; gtnh/lwjgl2/memory/MemoryUtilities.java:264-269; MultiReleaseMemCopy.java:29; MemoryStack.java:393,475,522,569,616,663,710 | caller/stack allocation | memCopy/memSet/memPut* pass-through with caller length | By construction caller-trusted (LWJGL2-compat layer); MemoryStack ncalloc: bytes=num*size int (:391) used for both nmalloc and memSet → both wrap together, undersized-but-in-bounds | CALLER (used pervasively in Vulkan struct recording + GL emulation) |
| A-56 | gtnh/bytebuf/MemoryUtilities.java:232,250 (write8/write16) ← encodeASCIIUnsafe:262, encodeUTF8Unsafe:278, encodeUTF16Unsafe:346 | target = MemoryStack string buffer sized by caller memASCII/memUTF8/memUTF16 length computation | memPutByte/Short at target+unsigned(offset), offset++ per char — **unchecked by design** (Safe variants at :282+ check offset==maxLength only) | Possible: unsafe encoders trust caller's precomputed capacity; safe variant's equality-only check (:238) does not recheck offset>maxLength entry | CALLER/YES-R (MemoryStack.ascii/utf8 in per-frame Vulkan recording) |
| A-57 | TextureCaptureStore.java:988 | allocateDirect((int)bytes), bytes=pixels*4L, pixels=(long)w*h guarded pixels<=MAX_CAPTURE_BYTES/4 (:977-985) | memSet(memAddress(zeros),0,bytes) long (:988) | No (guard before cast) | YES-S (undefined-level capture on tex upload) |
| A-58 | TextureCaptureStore.java:1206 | allocateDirect((int)(pixels2*4L)) (:1205) | memSet(surface,0,pixels2*4L) (:1206) | Possible-int: cast truncates if pixels2*4>2^31; guard for pixels2 not visible at site (upstream extent check) | YES-S (texSubImage patch surface) |
| A-59 | FacetGllessHint.java:5598 | caller GL pixels pointer (glGetTexImage/glReadPixels out contract) | memSet(pixels,0,min(bytes,64MiB)) (:5598) | Write bounded by 64MiB cap but not by any allocation visible here — caller-trusted | CALLER (GL-emulation entry) |
| A-60 | VulkanModelInstances.java:711 | shading record in InstanceDataStore ring slot (RECORD_BYTES>=208+80) | memSet(record+128,0,80) when light==null; else memPutFloat loop i<20 at +128+i*4 (:712) | No (fixed 80B within record; twin loop writes same 80B) | YES-R |

## B. memPut* with computed offset (non-trivial subset; remainder in Appendix A)

| # | site file:line | allocation size expression | write length/offset expression | alloc↔write diverge? | reachable pre-font-reload? |
|---|---|---|---|---|---|
| B-01 | VulkanTextureRegistry.java:1733 | memAlloc(w*h*4) at :1709, **guarded at HEAD**: texels=(long)w*h; refuse if texels>Integer.MAX_VALUE/4 (:1705-1708) | memPutInt(address+pixel*4L) for pixel<w*h (:1728-1733) | No at HEAD (guard makes w*h<=2^29, int loop bound cannot wrap past alloc). Pre-guard (parent commit) this was the YES-int divergence | YES-S (announced BufferedImage→RGBA; incl. non-font textures in session) |
| B-02 | VulkanTextureRegistry.java:1747 | same guarded alloc (:1709) | memPutInt(address+pixel*4L) GrayAlpha path, pixel<w*h int n (:1744-1747) | No at HEAD (same guard) | YES-S (font-atlas-shaped GrayAlpha images reach here on announce) |
| B-03 | FontBatch.java:649,651 | pending buffer ensured A-11 | memPutFloat(uv), memPutFloat(uv+4), uv=first+(long)i*vertexStride+12 (:647-652) | No beyond A-11 (within copied bytes) | YES-R |
| B-04 | VulkanDynamicMesh.java:547-549 + put* family (search memPut in file, 30 hits) | reserve in nextVertex():815→ vertexWriteAddress (:535) | memPutFloat(base[+4,+8]) base=currentVertex() (:545-550); transformed-chunk writes :854-871 in 256KiB stage (A-29 edge) | No (except A-29 stride>stage edge) | YES-R |
| B-05 | TopologyIndexEmitter.java:259 | caller indexTarget reserved indices*4 (VulkanDynamicMesh append :724-727) | memPutInt(dst+(long)out*4) out<indexCount(glMode,vertexCount) (:248-259) | No (count function mirrors write count) | YES-R |
| B-06 | FacetFontGlyphCapture.java:1272-1288,655 (emitVertex) | VERTEX=allocateDirect(STRIDE*MAX_VERTICES)=24*4 (:183); bufferedQuads ensured A-52 | memPutFloat/Int(base..+20) per vertex, base+=STRIDE, i<MAX_VERTICES(4) (:1280-1288) | No (fixed 4 vertices in 4-vertex static buffer; buffered path ensured) | YES-R |
| B-07 | QuadConverter.java:89-104 | dst=memAlloc(triIndexCount*4) (:263,290,330) triIndexCount=quadCount*6 int (:253,288,327); indexData=memAlloc(newMaxQuads*6*4) (:127) | memPutInt/Short(dst+offset[+0..20]) offset=(long)i*24 (:270-273,339-342); writeIndex i*2L/i*4L (:368-370) | Possible-int: triIndexCount*4 / newMaxQuads*24 int products can wrap while loop bound quadCount does not (same pattern as B-01, unguarded here) | YES-R (quad drawElements conversion) |
| B-08 | IndexedDrawBatchBuilder.java:141 | memAlloc((int)totalIndexBytes) checked (:116,100) | memPutInt(dstBase+i*4L) i<indexCount (:140-141) | No | YES-S |
| B-09 | gtnh/client/renderer/vertex/VertexFormat.java:168 + writers/{Position,Texture,Normal,Color,Light}VertexAttributeWriter.java (24,25,31,32,35-37,22,37,47,21,21) | DirectTessellator buffer: ensureCapacity(format.getVertexSize()) before each addVertex (DirectTessellator.java:152), growth :123-145 | memPut{Float,Int}(pointer+component*4L / +4/+8) per attribute; pointer advances vertexSize per vertex via writeVertices (:150-168) | Possible-int in growth: newCapacity*=2 int loop (:131-133) vs required long — wrap → nmemAllocChecked(negative/huge) throws rather than CALLOCs small; checked variant | YES-R (tessellator vertex emission) |
| B-10 | TessellatorStreamingDrawer.java:591-593,599; TessellatorEntityIds.java:87 | extStaging ensured combinedBytes (A-41) | memPutFloat/Long(dst+(long)vertex*combinedStride+ext/idOffset) | No | YES-R |
| B-11 | LineQuads.java:173-175 | caller dst (A-38) | memPutFloat(out[+4,+8]) position triple at out, out+=dstVertexSize per writeVertex | No beyond A-38 | YES-R |
| B-12 | ffp/ParticleQuadMesh.java:102-107 | staging=memAlloc(VERTEX_COUNT*VERTEX_STRIDE) const (:146) | memPutFloat/Int(ptr+OFFSET_*) ptr+=VERTEX_STRIDE, i<VERTEX_COUNT (:99-109) | No (constants) | NO (one-time build) / YES-S reuse writes same buffer |
| B-13 | ffp/ParticleInstancedAttribs.java:46-54; ffp/InstancedAttribs.java:55-70 | ptr = staging base + slot*instanceStride (caller: TessellatorStreamingDrawer/Ffp paths) | memPutFloat/Int/Long(ptr+OFFSET_*) fixed offsets | No at site (fixed offsets within instance stride); slot bound is caller's | YES-R (particle/instanced draws) |
| B-14 | VulkanModelInstances.java:692-696 | commands VulkanHostBuffer sized COMMAND_BYTES*capacity; index=used counter (:691-697) | memPutInt(c[+0..16]) c=commands.mapped+(long)index*COMMAND_BYTES | Possible: no capacity check visible at :692 (append callers own the bound) | YES-R (model draw command append) |
| B-15 | VulkanModelInstances.java:712-718 | record slot (A-60) | memPutFloat/Int(record+128..236) | No | YES-R |
| B-16 | recording/CommandBuffer.java:42,47,52 | memAlloc(initialCapacity) (:36); ensureCapacity memRealloc(max(cap*2,cap+needed)) (:56-65) | memPutInt/Float/Double(writePointer) then +=4/8 (:41-54), each public write* calls ensureCapacity first | Possible-int: cap*2 int overflow in ensureCapacity:60 | YES-S (display-list recording) |
| B-17 | VulkanGlTexture.java:5244-5247 | staging destination (A-34) | memPutByte(offset[+0..3]) offset=(long)y*rowBytes+(long)x*4, rowBytes=pixelWidth*4 **int** (:5238-5243) | Possible-int only via rowBytes wrap (width>2^29), upstream validation refuses | NO (poisonColour debug path) |
| B-18 | capture/DirectGlCaptureEntry.java memPut* (69 hits, App.A) + core/FacetGllessHint.java memPut* (94 hits) | LWJGL2 caller pointer (`out`,`params`,`c[]`,`log`) — allocation owned by game/LWJGL stack caller | memPut{Byte,Int,Long,Float,Double}(out[+(long)i*4/8]) loops i<4 fixed, plus index*8 at DirectGlCaptureEntry:4857 (caller attrib index) | Caller-trusted: fixed i<4 writes need >=16/32B at out; counted variants trust caller count | CALLER/YES-S (GL query/get* emulation entries during render) |
| B-19 | gtnh/client/renderer/DirectTessellator.java:139,278,308 (memCopy twins in A-table style) | nmemAllocChecked(newCapacity) :138; memAlloc(size=bufferLimit) :276; memAlloc(newBufferSize=vertexCount*vertexSize int :289) :291 | memCopy used / size / newBufferSize into fresh/startPtr after ensureCapacity(newBufferSize) (:307) | No alloc-vs-write (same var); vertexCount*vertexSize int wrap shrinks both | YES-R |
| B-20 | glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:204-269 + bytebuf/MemoryUtilities.java:639-646 | — (definition layer) | memPut*/memCopy/memSet pass-through to LWJGL MemoryUtil | Caller-trusted by construction | CALLER |

## C. Allocation-size int arithmetic from image/vertex dimensions (alloc site + its paired write)

Every `memAlloc*w*h*4`-shaped site in scope. `Checked` writes (ByteBuffer.put) **throw** `IndexOutOfBounds/BufferOverflow` on a wrapped-small allocation — they cannot corrupt jemalloc; only un-checked `memPutInt`/`memCopy(long)` pairings (rows marked YES-int) can. HEAD note: `VulkanTextureRegistry.rgbaOf` gained the `texels>MAX/4` refusal in 63e4d5cd8 (rows C-09) — the census is at HEAD, both states noted where relevant.

| # | site file:line | allocation size expression | paired write expression | alloc↔write diverge? | reachable pre-font-reload? |
|---|---|---|---|---|---|
| C-01 | VulkanTextureRegistry.java:1496 | memCalloc(width*height,4) — int×int, LWJGL multiplies internally | no host write into zeros beyond calloc; uploadFromNamedImage reads w*h*4 validated in long vs remaining() → refuse on wrap | Alloc itself wraps (undersized calloc), but no unchecked write follows | YES-S (materializeAllocated standalone texture) |
| C-02 | VulkanTextureRegistry.java:2322 → :2396 | announceScratch(level, levelWidth*levelHeight*4) int (:2322); memAlloc(max(bytes,1)) (:2396) | toRgba writes via ByteBuffer puts (checked) / direct fast path guarded by remaining>=total<<2 (:2132, =A-54) | Checked (fallback) / A-54 possible-int (fast path) | YES-S (announced mip levels) |
| C-03 | VulkanGlTexture.java:4398 | memAlloc(width*height*4) int | flipped.put((int)(target+col),…) checked (:4404) | Checked | NO (mirror dump) |
| C-04 | VulkanGlTexture.java:4597,4633 | memAlloc(tileWidth*tileHeight*4), tile<=256 const | tile.put(slice) checked (:4605,4641) | No (bounded 256²) | NO (dump) |
| C-05 | VulkanGlTexture.java:4786 | memAlloc((int)bytes) long→int cast | memCopy len=bytes long (:4787) = A-32 | YES-int | NO (dump readback) |
| C-06 | TextureCopyService.java:670 | memAlloc(width*height*4) int | rgba.put(index*4..+3) checked (:674-677); index<probe.length (host array_written) | Checked | NO (mirrorDumpConfigured-gated) |
| C-07 | TextureCopyService.java:866 | memAlloc(256*256*4) const | rgba.put(index*4) checked, 256² box array | No | NO (probe-gated) |
| C-08 | TextureCopyService.java:1069,1137,1164 | memAlloc(stageW*stageH*4 / probeW*probeH*4 / width*height*4) int | rgba.put(index*4) checked; :1166 count=min(pixels.length,w*h) int | Checked (put throws; :1166's w*h int is the wrap point but checked) | NO (mirror-dump gated) |
| C-09 | VulkanTextureRegistry.java:1709 | memAlloc(w*h*4) int, guarded :1705-1708 (HEAD) | memPutInt pixel*4L loops (:1733,1747) = B-01/02. **Pre-63e4d5cd8: unguarded YES-int** (alloc wraps, loop bound w*h unwrapped) | No at HEAD / YES-int before 63e4d5cd8 | YES-S (announce; allocation precedes shape checks :1711+) |
| C-10 | Lane2ImmediateRecorder.java:10374,16918,16951,17016,17045 | memAlloc(targetWidth*targetHeight*4) int (×5 dump sites) + :17084 const 256² | rgba.put(index*4) checked (:10379+,16923+) | Checked | NO (sky/splash probe & mirror-dump gated) |
| C-11 | Lane2ImmediateRecorder.java:18271 | memAlloc(size*size*4), size=8 const (:18268) | native glReadPixels(x,y,8,8,RGBA,UBYTE,pixels) (:18273) writes exactly 256B | No | CALLER (sampleBoundFramebufferMean) |
| C-12 | CaptureUploadContext.java:529 | allocateDirect(width*height*4) int | patch.put(row*rowBytes,…) bulk JDK put checked (:533,549-550) | Checked (index int arithmetic can wrap source reads, dest throws) | YES-S (glCopyImageSubData emulation) |
| C-13 | AtlasWriteJournal.java:285 | allocateDirect(extent*extent*4), extent=max(1,CELL_PIXELS>>level) const-ish | buffer.put(byte) relative checked loop extent² (:286-291) | No | NO (poison debug) |
| C-14 | backend/DirectGlResourceStore.java:251 | allocateDirect((int)(tightRow*height)) long→int cast fail-if-negative | out.put(relative) per byte height*tightRow (:255-260) | Checked (cast wrap → allocateDirect throws) | YES-S (unpack-rows conversion) |
| C-15 | DirectGlResourceStore.java:300 | allocateDirect((int)(tightSlice*depth)) cast | out.put relative (:311) | Checked | YES-S (unpack volume) |
| C-16 | DirectGlResourceStore.java:348 | allocateDirect(count*4), count=w*h (:325) or w*h*depth (:343) int | out.put(slice)/per-pixel checked (:358+) | Checked | YES-S (toRgba conversion) |
| C-17 | DirectGlResourceStore.java:1567 | allocateDirect(width*rows*depth*4) int | band writes checked (region copy loop) | Checked | YES-S |
| C-18 | DirectGlResourceStore.java:1867,2069,2123,2256,2527-2548 | allocateDirect((int)max(1L,capacity)) / (size) / (int)(offset+remaining) / remaining()*2,4,8 (int muls) | shadow/grown .put(duplicate) checked (:1870,2073,2127,2266) | Checked | YES-S (buffer shadow growth) |
| C-19 | recording/commands/PixelDataSnapshot.java:32,42,51,60 | memAlloc(pixels.remaining() [*4,*8]) int | snapshot copies into buffer (bulk/relative puts in file) | Checked if ByteBuffer puts; remaining()*8 int wrap → negative alloc throws | YES-S (pixel snapshot capture) |
| C-20 | glcompat/GLSMDraws.java:894 | memAlloc(count*GLTypes.sizeBytes(type)) int | index readback glGetBufferSubData into it (native write == alloc) | No (same product) | YES-S |
| C-21 | glcompat/GLStateManager.java:2746,2752,2758,2764,2770 | memAlloc(data.length<<1/2/3) int shift | encode puts into bb (checked ByteBuffer path in file) | Checked | CALLER (GLStateManager string upload helpers) |
| C-22 | glcompat/FeedbackManager.java:252,258 | allocateDirect(bytes) (caller query size) | glGetBufferSubData/readback native write == bytes | No | YES-S (feedback queries) |
| C-23 | glcompat/ffp/FfpExtendedAttribs.java:512 | memAlloc(count*srcStride) int | src.putFloat(dst=i*srcStride) checked (:517-527) | Checked | YES-R (extended attribs rebuild) |
| C-24 | FfpExtendedAttribs.java:532 | memCalloc(count,extStride) long mult inside LWJGL calloc | handler.buildPacked(...,count,vertsPerPrim,…,ext,extStride) writes per-prim | Possible: count vs vertsPerPrim accounting inside handler (not at site) | YES-R |
| C-25 | FfpExtendedAttribs.java:328 | memCalloc(restIndices,indexSize) | EBO pattern fill (checked/memCopy in file) | No evidence at site | YES-S |
| C-26 | recording/commands/IndexedDrawCapture.java:97,191,211,216 | memAlloc((int)eboReadSize) guarded <=buffer size (:93); memAlloc(vertexCount*tightStride) int (:191); memAlloc(bakedIndexCount*4) int (:211,216) | A-42/43 writes; triangulateQuads/widenIndices write bakedIndexCount*4 at dst (:212,217) via QuadConverter memPuts | YES-int at :191 (A-42); :211 (int) matches QuadConverter int quadCount*6*4 — wrap together | YES-S |
| C-27 | QuadConverter.java:127,258,263,290,310,330 | memAlloc(newMaxQuads*6*4 / indexCount*bpi / triIndexCount*4\|2) all int | B-07 memPut loops | YES-int pattern (B-07) | YES-R |
| C-28 | DisplayListVBOBuilder.java:136 | memAlloc(quadVertices*quadSize) int; quadVertices summed int (:131-134) | LineQuads.expand writes corners*quadSize (A-38) | Possible-int (both sums int; segmentCount recomputed identically) | YES-S (line-quad VBO build) |
| C-29 | streaming/TessellatorStreamingDrawer.java:96,530,680,689,723 | memAlloc(INITIAL / newCapacity) growth pow2 (ints) | memCopy/memPut into packBuffer at vertex offsets (A-41 family + file memPuts) | No (growth checks in file) | YES-R |
| C-30 | vulkan/NativeLoadingScreen.java:123 | memAlloc(bytes) (bytes from caller splash image) | copy into next (memCopy/put in file) | No evidence at site | NO (loading screen) |
| C-31 | vulkan/PassExecutor.java:316 | allocateDirect(max(128,pushBytes)) | push-constant ByteBuffer puts checked | Checked | YES-R |
| C-32 | backend/DirectGlDrawAssembler.java:2258 | allocateDirect((int)capacity) scratch grown to need | scratch fills via puts/memCopy in file (:2258 caller) | Possible via (int) cast if capacity>2^31 (throws on negative) | YES-R (draw assembly scratch) |
| C-33 | glcompat/backend/GLSMBuffers.java:59 | memAlloc(bytes) staging for bufferData | memCopy/put of caller data len==bytes | No | YES-S |
| C-34 | vulkan/TextureCaptureStore.java:985,1372,1399,1419 | allocateDirect((int)bytes) guarded pixels<=MAX/4 (:978) / capture-budget bytes | memSet A-57 / puts in file | No (guarded) / Possible at unguarded twins (:1372+ cast sites) | YES-S |
| C-35 | vulkan/batch/DirectStagingRing.java:32 | allocateDirect((int)(slotCount*slotCapacityBytes)) long→int | FrameLinearStagingRingAdapter.write guarded by slotCapacity (A-45) | Cast: slotCount*cap intended <2^31 by construction (ring sizing) | YES-R |
| C-36 | vulkan/terrain/lane1/Lane1TerrainFrontend.java:1243,1281 | nmemAlloc(bytes) scratch for desc/range uploads | MemorySegment.ofAddress(scratch).reinterpret(bytes) writes (§D) | No (same var) | YES-R (terrain desc upload) |
| C-37 | pack/PackCaptureRing.java:245 | nmemAlloc/nmemRealloc(grown) int doubling | A-47 | Possible-int | YES-R |
| C-38 | forge122/.../FacetFontGlyphCapture.java:183,192,998,1010 | allocateDirect(STRIDE*MAX_VERTICES=96 / 16*4 const) + (capacity pow2) :998,1010 | B-06 / A-52/53 | No | YES-R |
| C-39 | vulkan/SpirvShaders.java:312; FullscreenPassPipeline.java:127; MaskedClearDraw.java:444; pack/PackPipelineFactory.java:474; PackMipSpd.java:429; PackBilateralUpsampler.java:1270; shader/ShaderCacheIO.java:38; SpirvCompiler.java:147; VulkanDirectGlSink.java:3940 | memAlloc(spirv.length / words.length*4 / words.length*Integer.BYTES) from byte/int arrays (bounded by heap array size <2^31) | memCopy(data,buffer) A-05 / vkCreateShaderModule reads buffer | No | NO (pipeline/shader compile) |
| C-40 | glcompat/recording/AttribSnapshot.java:178; ImmediateModeRecorder.java:323,422; ProgramBinaryCache.java:199; GLSMBuffers.java:59 | memAlloc(rs / eboReadSize / readSize / capacity / bytes) | glGetBufferSubData native fill == alloc size | No | YES-S (capture paths) |

## D. vkMapMemory, mapped-memory views, vkCmdCopy*, FFM MemorySegment.copy, native GL writes into buffers

**vkMapMemory sites** (map length == allocation length at every site; writes happen later via `mappedAddress+offset` — those writes are the §A rows):

| vkMapMemory site | call (truncated) |
|---|---|
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java:4020` | check(vkMapMemory(this.context.device(), memory, 0, READBACK_SLOTS * 64L, 0, pointer), "vkMapMemory(readback)" |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2413` | if (org.lwjgl.vulkan.VK10.vkMapMemory(this.host.context().device(), memory, 0, bytes, 0, mapped) |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2612` | if (org.lwjgl.vulkan.VK10.vkMapMemory(this.host.context().device(), memory, 0, bytes, 0, mapped) |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7204` | check(vkMapMemory(this.device, memory, 0L, VK_WHOLE_SIZE, 0, mappedAddress), "vkMapMemory(staging)"); |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7441` | if (vkMapMemory(this.device, memory, 0L, bytes, 0, pointer) != VK_SUCCESS) { |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7444` | throw new IllegalStateException("vkMapMemory(upload ring) failed"); |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:973` | if (vkMapMemory(context.device(), memory, 0, rowBytes, 0, mapped) != VK_SUCCESS) { |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/FrameLinearRing.java:387` | check(vkMapMemory(this.context.device(), memory, 0L, size, 0, pointer), |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/FrameLinearRing.java:388` | "vkMapMemory(frame linear ring slot)"); |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/RecordsRing.java:174` | check(vkMapMemory(this.context.device(), createdMemory, 0L, size, 0, pointer), |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/RecordsRing.java:175` | "vkMapMemory(records ring)"); |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/SlabAllocator.java:695` | check(vkMapMemory(device, memory, 0L, sizeBytes, 0, pointer), |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/SlabAllocator.java:696` | "vkMapMemory(slab of " + sizeBytes + " bytes)"); |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuBuffer.java:122` | int mapResult = vkMapMemory(device, memory, 0L, sizeBytes, 0, dataPointer); |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/StagingChunkPool.java:159` | if (vkMapMemory(device, memory, 0L, bytes, 0, pointer) != VK_SUCCESS) { |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/StagingChunkPool.java:162` | throw new IllegalStateException("vkMapMemory(staging chunk pool) failed"); |

**View-creation sites that can overstate backing size** (`memByteBuffer(ptr,cap)` / `MemorySegment.ofAddress(ptr).reinterpret(n)`): writes through such a view are checked against `cap`/`n`, so heap corruption requires `cap` > true allocation. All 203 `mem*Buffer` view hits + 26 `ofAddress` hits are listed in App.A-listing §E2/§E3 with file:line. Benign-by-construction examples verified at site: `VulkanContext.java:4199,7474` (cap=(int)paddedLength after slot reserve/ensure), `DirectTessellator.java:265` (cap=bufferCapacity()), `PackGpuBuffer.java:128` (reinterpret(sizeBytes)==map length), `StagingChunkPool.java:168` (reinterpret(bytes)==vkMapMemory bytes), `Lane1TerrainFrontend.java:1248,1286` (reinterpret(bytes)==nmemAlloc(bytes) C-36), `VulkanHostBuffer.java:194` (reinterpret(bytes) — callers pass <=size; see A-49 pattern). Caller-trusted: `GLSMVertexInput`/`DirectGlCaptureEntry`/`FacetGllessHint` view factories wrapping game pointers (App. lists).

**vkCmdCopyBuffer{ToImage}/CopyImageToBuffer/BlitImage** (65 textual hits incl. comments; executable sites in App. §E4): GPU-side copies between Vulkan buffers/images. They cannot write the host jemalloc heap directly; host-heap relevance is only via their *staging source*, filled by the §A host memCopys into `bytes`=extent-validated lengths (A-34), or via a host-visible destination mapped buffer whose CPU writes are §A rows. Region extents are set from the same width/height fields validated in `requiredUploadBytes` (long). Listed exhaustively in §E4.

**FFM `MemorySegment.copy`** (App. §E5): bounds-checked against segment byte sizes — throws `IndexOutOfBoundsException`, cannot corrupt jemalloc unless the destination segment came from an overstated `ofAddress().reinterpret(n)` (sites above). Notable: `pack/PackGpuVertexRepack.java:839` (heap→raw staging, len=pj.byteLength), `terrain/lane1/TerrainSectionStore.java:427-1350` (column copies into slab segments sized by section layout), `forge/terrain/ZeroCopyStaging.java:117-167`.

**Native GL writes into caller/Facet buffers** (`glReadPixels`, `glGetTexImage*`, `glGetBufferSubData`, `getBufferSubData` — App. §E6): the *native driver* writes `format`-computed bytes into the supplied ByteBuffer/pointer. Facet-side allocators size the buffer from the same request (C-11, C-20, C-22, C-40); divergence requires the emulation layer to pass a request larger than the buffer it allocated — no such site found at the alloc/readback pairings inspected, but the full call list is in §E6 for audit.

## E. Exhaustive appendices (every hit, mechanical)

### E0. ByteBuffer absolute `put(int,…)`/`putX(int,…)` — JVM bounds-checked vs capacity

1308 hits. These **cannot** write past the backing allocation (the JVM checks `index` against capacity/limit and throws) — *except* when the buffer is a `memByteBuffer(rawPtr, cap)` view whose `cap` overstates the true allocation (§D), or when the allocation size itself wrapped and the *loop bound* is a separate unwrapped expression feeding an **unchecked** memPut/memCopy (those are §A/§B/§C rows, not these). Full list:

| site | line |
|---|---|
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemJson.java:156 | map.put(key, val); |
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemModelParser.java:235 | baseById.put(ownId, result); |
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemModelParser.java:256 | vanillaIndices.put(name, idx); |
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemPackScanner.java:61 | programs.put(modelName, program); |
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemProgram.java:176 | map.put(spec.name(), new Builder(spec.name(), spec.knownChildNames())); |
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemProgram.java:191 | out.put(b.name, new ComposedVanillaPart(b.name, b.vanillaGeometryCleared, b.children)); |
| facet-core/src/main/java/org/soutalab/facet/core/cem/CemSmoother.java:47 | entries.put(id, new Entry(target, nowSeconds)); |
| facet-core/src/main/java/org/soutalab/facet/core/frame/BakedGeometryStore.java:66 | entries.put(key, new Entry(kind, quadCount, signature)); |
| facet-core/src/main/java/org/soutalab/facet/core/frame/BakedGeometryStore.java:74 | entries.put(key, new Entry(kind, 0, signature)); |
| facet-core/src/main/java/org/soutalab/facet/core/frame/BakedGeometryStore.java:103 | String previous = absentRequests.put(key, currentSignature); |
| facet-core/src/main/java/org/soutalab/facet/core/frame/BakedGeometryStore.java:112 | String previous = absentRequests.put(key, currentSignature); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/CustomColors.java:58 | out.fixed.put(channel, colour); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/CustomColors.java:62 | out.palettePaths.put(channel, palette.trim()); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/CustomColors.java:75 | perBiome.put(e.getKey().substring(prefix.length()).toLowerCase(Locale.ROOT), biomeColour); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/CustomColors.java:79 | out.biomeFixed.put(channel, perBiome); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/CustomColors.java:114 | palettes.put(channel, colormap); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/MobPackScanner.java:149 | ruleLists.put(path, MobRuleList.parse(props)); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/RandomEntityCache.java:48 | entries.put(key, value); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/SkyPackScanner.java:141 | frozen.put(e.getKey(), List.copyOf(e.getValue())); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/SkyPackScanner.java:178 | suns.put(wd.dimension(), sun); |
| facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/SkyPackScanner.java:183 | moons.put(wd.dimension(), moon); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/Lane2CaptureLedger.java:452 | skippedMainMap.put(SKIP_REASONS[i], skippedMain[i]); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/Lane2CaptureLedger.java:455 | skippedShadowMap.put(SKIP_REASONS[i], skippedShadow[i]); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:149 | deadOutputsByPass.forEach((k, v) -> copiedDead.put(k, List.copyOf(v))); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:184 | specByName.put(spec.name(), spec); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:243 | deadOutputsByPass.put(pass.name(), List.copyOf(dead)); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:274 | lastRead.put(input, i); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:277 | lastRead.put(mipInput, i); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:280 | lastWrite.put(output, i); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:283 | lastWrite.put(flip, i); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:436 | locations.put(target, words[i + 3]); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:438 | bindings.put(target, words[i + 3]); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:440 | builtIns.put(target, words[i + 3]); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:447 | accessChainBase.put(res, words[i + 3]); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:450 | instByResult.put(res, slice); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:480 | singleStoreValue.put(rootVar, val); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackPlanOptimizer.java:1025 | spans.forEach((name, span) -> lifetimes.put(name, |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackVertexRepack.java:511 | work.planCache.put(attributes, plan); |
| facet-core/src/main/java/org/soutalab/facet/core/shader/PackVertexRepack.java:572 | out.putInt(p, entityId); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/CompatShaderTransformer.java:153 | cache.put(key, disk); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/CompatShaderTransformer.java:158 | cache.put(key, result); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/CompatShaderTransformer.java:681 | macros.put(matcher.group(1), trimmed.isEmpty() ? null : trimmed); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/DisplayListIDAllocator.java:81 | allocated.put(base, last); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/DisplayListIDAllocator.java:96 | allocated.put(before.getKey(), base - 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/DisplayListManager.java:1085 | previous = displayListCache.put(glListId, compiled); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/DisplayListManager.java:1304 | dlrecBrightLastPrinted.put(list, packed); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/DisplayListManager.java:1305 | dlrecColorLastPrinted.put(list, packedColor); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ExitStateCapture.java:405 | restoredFieldsBySet.put(set, restored); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:46 | maskToMembersMap.put(mask, result); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:87 | attribToFeatures.put(GL11.GL_COLOR_BUFFER_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:100 | attribToFeatures.put(GL11.GL_CURRENT_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:114 | attribToFeatures.put(GL11.GL_DEPTH_BUFFER_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:196 | attribToFeatures.put(GL11.GL_ENABLE_BIT, enableBits); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:197 | attribToFeatures.put(GL11.GL_EVAL_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:218 | attribToFeatures.put(GL11.GL_FOG_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:228 | attribToFeatures.put(GL11.GL_HINT_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:231 | attribToFeatures.put(GL11.GL_LIGHTING_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:264 | attribToFeatures.put(GL11.GL_LINE_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:269 | attribToFeatures.put(GL11.GL_LIST_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:272 | attribToFeatures.put(GL13.GL_MULTISAMPLE_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:278 | attribToFeatures.put(GL11.GL_PIXEL_MODE_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:289 | attribToFeatures.put(GL11.GL_POINT_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:294 | attribToFeatures.put(GL11.GL_POLYGON_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:303 | attribToFeatures.put(GL11.GL_POLYGON_STIPPLE_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:306 | attribToFeatures.put(GL11.GL_SCISSOR_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:310 | attribToFeatures.put(GL11.GL_STENCIL_BUFFER_BIT, Set.of( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:339 | attribToFeatures.put(GL11.GL_TEXTURE_BIT, textureAttribs); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:350 | attribToFeatures.put(GL11.GL_TRANSFORM_BIT, transformAttribs); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:351 | attribToFeatures.put(GL11.GL_VIEWPORT_BIT, Set.of(GLStateManager.getViewportState())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/Feature.java:354 | attribToMembers.put(entry.getIntKey(), toMembers(entry.getValue())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:70 | for (int i = names.position(); i < names.limit(); i++) names.put(i, next.getAsInt()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:389 | public static void glGetBufferParameter(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParame |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:391 | public static void glGetBufferParameteriv(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferPara |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:992 | if (params != null && params.hasRemaining()) params.put(params.position(), 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:997 | if (params != null && params.hasRemaining()) params.put(params.position(), 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1038 | if (params != null && params.hasRemaining()) params.put(params.position(), 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1043 | if (params != null && params.hasRemaining()) params.put(params.position(), 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1068 | if (params != null && params.hasRemaining()) params.put(params.position(), 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1073 | if (params != null && params.hasRemaining()) params.put(params.position(), 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1090 | if (params != null && params.hasRemaining()) params.put(params.position(), 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1095 | if (params != null && params.hasRemaining()) params.put(params.position(), 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:1260 | residences.put(i, (byte) 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:190 | for (int i = framebuffers.position(); i < framebuffers.limit(); i++) framebuffers.put(i, EXECUTOR.genFramebuffers()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:219 | params.put(params.position(), glGetFramebufferParameteri(target, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:232 | params.put(params.position(), glGetNamedFramebufferParameteri(framebuffer, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:250 | params.put(params.position(), glGetRenderbufferParameteri(target, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:367 | for (int i = renderbuffers.position(); i < renderbuffers.limit(); i++) renderbuffers.put(i, EXECUTOR.genRenderbuffers()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMLighting.java:87 | case GL11.GL_SHININESS -> params.put(params.position(), state.shininess); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMLighting.java:110 | case GL11.GL_SPOT_EXPONENT -> params.put(params.position(), state.spotExponent); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMLighting.java:111 | case GL11.GL_SPOT_CUTOFF -> params.put(params.position(), state.spotCutoff); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMLighting.java:112 | case GL11.GL_CONSTANT_ATTENUATION -> params.put(params.position(), state.constantAttenuation); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMLighting.java:113 | case GL11.GL_LINEAR_ATTENUATION -> params.put(params.position(), state.linearAttenuation); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMLighting.java:114 | case GL11.GL_QUADRATIC_ATTENUATION -> params.put(params.position(), state.quadraticAttenuation); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMMatrices.java:496 | obj_pos.put(obj_pos.position(), gluVec4.x * invW); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMPrograms.java:416 | params.put(params.position(), backend.getShaderi(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMPrograms.java:425 | params.put(params.position(), (float) (backend.isShader(obj) ? backend.getShaderi(obj, pname) : backend.getProgrami(obj, pname))); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMPrograms.java:602 | if (size != null) size.put(size.position(), sizeType.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMPrograms.java:603 | if (type != null) type.put(type.position(), sizeType.get(1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:189 | params.put(pos, (byte) (ctx().colorMask.red ? GL11.GL_TRUE : GL11.GL_FALSE)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:196 | params.put(params.position(), (byte) (glGetBoolean(pname) ? GL11.GL_TRUE : GL11.GL_FALSE)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:360 | params.put(pos, ctx().colorMask.red ? 1 : 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:367 | params.put(pos, ctx().polygonState.getFrontMode()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:372 | params.put(params.position(), glGetInteger(pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:435 | params.put(pos, (float) ctx().viewportState.depthRangeNear); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:440 | params.put(pos, ctx().blendState.getBlendColorR()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:448 | params.put(pos, normal.x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:459 | params.put(pos, glCtx.lastBrightnessX); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:465 | params.put(pos, tc.x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:471 | params.put(pos, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:480 | params.put(pos, fogBuf.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:488 | params.put(pos, envState.envColorR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:495 | params.put(pos, ctx().colorMask.red ? 1.0f : 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:502 | params.put(pos, GlDeviceLimits.lineWidthMin()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:508 | params.put(pos, ctx().pointState.getAttenuationConstant()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:514 | params.put(params.position(), glGetFloat(pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:534 | buffer.put(i, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:558 | case GL11.GL_DEPTH_CLEAR_VALUE -> params.put(pos, glCtx.depthState.getClearValue()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:560 | params.put(pos, glCtx.viewportState.depthRangeNear); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:572 | params.put(pos, glGetDouble(pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:692 | params.put(params.position(), indexedIntegerOrBackend(pname, index)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java:701 | params.put(params.position(), (byte) (indexedIntegerOrBackend(pname, index) != 0 ? GL11.GL_TRUE : GL11.GL_FALSE)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:105 | params.put(params.position(), (int) (envState.envColorR * 2147483647.0f)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:110 | params.put(params.position(), glGetTexEnvi(target, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:119 | params.put(params.position(), envState.envColorR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:124 | params.put(params.position(), (float) glGetTexEnvi(target, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:231 | params.put(params.position(), glGetTexGeni(coord, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:239 | params.put(params.position(), (float) state.getMode(coord)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:242 | params.put(params.position(), plane[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:248 | params.put(params.position(), plane[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:259 | params.put(params.position(), state.getMode(coord)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:262 | params.put(params.position(), plane[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTexEnvGen.java:268 | params.put(params.position(), plane[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextureLifetime.java:127 | if (textureFramebufferRefs.get(id) > 0) deferredDeleteTextures.put(id, DEFERRED_ATTACHED); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextureLifetime.java:132 | deferredDeleteTextures.put(id, frameIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextureLifetime.java:268 | if (target != GL11.GL_TEXTURE_2D) non2DTextureTargets.put(texture, target); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextureLifetime.java:391 | glCtx.framebufferTextures.put(framebuffer, slots); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:98 | for (int i = names.position(); i < names.limit(); i++) names.put(i, next.getAsInt()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:230 | params.put(params.position(), scalar.getAsInt()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:242 | params.put(params.position(), scalar.get()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:530 | if (remapped != val) params.put(params.position(), remapped); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:545 | if (remapped != val) params.put(params.position(), remapped); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:1209 | params.put(pos, remapTexClamp(pname, params.get(pos))); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:37 | for (int i = names.position(); i < names.limit(); i++) names.put(i, next.getAsInt()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:445 | drawableContexts.put(drawable, state); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:1004 | scratch.put(i, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:1600 | drawableContexts.put(contextToken, primary); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2360 | bb.put(i, third); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2366 | ib.put(i, swapRedBlueChannels(ib.get(i))); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2816 | params.put(params.position(), EXECUTOR.getQueryObjectui64(id, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2851 | envColor.put(0, (color >> 16 & 255) / 255.0F); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2852 | envColor.put(1, (color >> 8 & 255) / 255.0F); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2853 | envColor.put(2, (color & 255) / 255.0F); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2854 | envColor.put(3, (color >> 24 & 255) / 255.0F); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/StateSet.java:201 | maskToStateSetMap.put(mask, cached); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/CaptureSpanDump.java:461 | TABLE.forEach((k, v) -> copy.put(k, v.clone())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:213 | this.vertexArrays.put(id, new DirectGlRecords.VertexArray()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:273 | this.vertexArrays.put(array, new DirectGlRecords.VertexArray()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:290 | this.shell.resourceStore.boundBuffers.put(GL_ELEMENT_ARRAY_BUFFER, vao.elementBuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:390 | params.put(params.position(), value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:642 | out.put(attribute.location(), attribute.type()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1470 | if (count != null) count.put(0, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1481 | public void getDouble(int pname, DoubleBuffer params) { if (params.remaining() > 0) params.put(params.position(), getDouble(pname) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1497 | params.put(params.position(), getQueryObjecti(id, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1503 | params.put(params.position(), getQueryObjectui(id, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:241 | this.framebuffers.put(id, new DirectGlRecords.Framebuffer()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:274 | this.boundFramebuffers.put(target, framebuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:300 | replacedTexture = rec.textureAttachments.put(attachment, texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:320 | replacedRenderbuffer = rec.renderbufferAttachments.put(attachment, renderbuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:703 | this.shell.resourceStore.renderbuffers.put(id, new DirectGlRecords.Renderbuffer()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:901 | this.externalFramebuffers.put(fboId, new ExternalFramebufferRef(sinkId, version, width, height)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:88 | this.shaders.put(id, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:192 | length.put(length.position(), text.length()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:230 | length.put(length.position(), log.length()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:237 | this.programs.put(id, new DirectGlRecords.Program()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:391 | count.put(count.position(), n); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:469 | rec.attribLocations.put(attribute.name(), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:474 | rec.uniformBlock.put(i, (byte) 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:565 | rec.uniformLocations.put(compiled.uniforms().get(i).name(), i); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:571 | rec.uniformLocations.put(sampler.name(), compiled.uniforms().size() + i); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:599 | rec.attribLocations.put(attribute.name(), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:717 | length.put(length.position(), 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:795 | params.put(params.position(), getProgrami(program, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:820 | rec.preLinkAttribLocations.put(name.toString(), index); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:880 | sizeType.put(sizeType.position(), Math.max(1, uniform.arrayLength())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:893 | length.put(length.position(), found.length()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:922 | length.put(length.position(), found.length()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:935 | sizeType.put(sizeType.position(), 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:975 | size.put(size.position(), Math.max(1, member.arrayLength())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:978 | type.put(type.position(), glTypeFor(member.type())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:987 | size.put(size.position(), 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:990 | type.put(type.position(), glTypeFor(attribute.type())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1134 | rec.uniformBlockBindingPoints.put(blockIndex, binding); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1253 | block.putFloat(offset, values[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1273 | block.putInt(offset, values[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1468 | block.putFloat(at, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1552 | params.put(params.position(), rec.samplerUnits[sampler]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1561 | view.put(rec.uniformBlock.getFloat(bulkOffset(member, i))); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:1589 | view.put(rec.uniformBlock.getInt(bulkOffset(member, i))); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:111 | this.textures.put(id, new DirectGlRecords.Texture()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:148 | this.boundTextures.put(DirectGlStateTracker.textureKey(this.activeTextureUnit, target), texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:168 | this.boundTextures.put(DirectGlStateTracker.textureKey(unit, target), texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1007 | rec.compressedLevelSizes.put(level, (int) levelBytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1283 | rec.intParams.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1296 | rec.floatParams.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1323 | rec.intParams.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1336 | rec.floatParams.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1597 | this.samplers.put(id, new DirectGlRecords.Sampler()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1614 | this.boundSamplers.put(unit, sampler); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1621 | rec.intParams.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1628 | rec.floatParams.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1641 | rec.intParams.put(pname, params[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1651 | rec.floatParams.put(pname, params[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1690 | this.buffers.put(id, new DirectGlRecords.Buffer()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1800 | this.boundBuffers.put(target, buffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1817 | this.boundIndexedBuffers.put(indexedKey(target, index), buffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1827 | this.boundIndexedRanges.put(indexedKey(target, index), new long[] {offset, size}); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2078 | this.buffers.put(buffer, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2132 | this.buffers.put(buffer, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlRuntime.java:154 | this.drawAssembler.vertexArrays.put(0, new DirectGlRecords.VertexArray()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:193 | this.shell.resourceStore.boundTextures.put(unitKey, name); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:201 | this.shell.resourceStore.boundTextures.put(boundKey, bound); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:750 | this.blendFuncPerBuffer.put(buf, new int[]{srcRGB, dstRGB, srcAlpha, dstAlpha}); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:786 | this.blendEquationPerBuffer.put(buf, new int[]{modeRGB, modeAlpha}); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:835 | this.colorMaskPerBuffer.put(index, (red ? 0x1 : 0) \| (green ? 0x2 : 0) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1092 | params.put(params.position(), org.soutalab.facet.vulkan.GlDeviceLimits.maxViewportWidth()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1100 | params.put(params.position(), getInteger(pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1137 | params.put(params.position(), org.soutalab.facet.vulkan.GlDeviceLimits.pointSizeRangeMin()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1146 | params.put(params.position(), (float) this.depthRange[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1166 | params.put(params.position(), getFloat(pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1182 | params.put(params.position(), (byte) (getBoolean(pname) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1267 | length.put(length.position(), 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1308 | this.queryTargets.put(id, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1331 | this.queryTargets.put(id, target); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1344 | this.queryTargets.put(id, target); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java:1387 | this.pixelStore.put(pname, param); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/LightLevelDump.java:282 | TABLE.forEach((k, v) -> copy.put(k, v.clone())); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:224 | IDS.put(TABLE.get(i).name, Integer.valueOf(i)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3274 | this.attribMasks.put(Integer.valueOf(mask), Long.valueOf(previous.longValue() + 1L)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3276 | this.attribMasks.put(Integer.valueOf(mask), Long.valueOf(1L)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4070 | target.put(ascii, 0, written); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5206 | routes.put(name, c -> GLSMFramebuffer.glBindRenderbuffer((int) c[0], (int) c[1])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5210 | routes.put(name, c -> { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5218 | routes.put(name, c -> { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5226 | routes.put(name, c -> { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5234 | routes.put(name, c -> GLSMFramebuffer.glFramebufferRenderbuffer((int) c[0], (int) c[1], (int) c[2], |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5239 | routes.put(name, c -> GLSMFramebuffer.glRenderbufferStorage((int) c[0], (int) c[1], (int) c[2], |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5243 | routes.put(name, c -> GLSMTextures.glGenerateMipmap((int) c[0])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlTrampolines.java:74 | this.ffmAddresses.put(name, stub); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlTrampolines.java:103 | this.trampolines.put(name, created); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:243 | respecFrames.put(vboId, frame); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:262 | respecCounts.put(vboId, respecs); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:263 | respecFrames.put(vboId, frame); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:284 | respecCounts.put(vboId, 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:285 | respecRunStart.put(vboId, frame); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:286 | respecFrames.put(vboId, frame); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:292 | respecFrames.put(vboId, frame); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:319 | EBO_PROBE_FIRST_QUAD.put(i, (byte) 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:359 | eboPatternCache.put(stored, match); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:361 | if (ebos == null) eboKeysBySource.put(stored.ebo, ebos = new ObjectOpenHashSet<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:430 | cache.put(stored, buf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:517 | src.putFloat(dst, pos.readComponent(posBuf, posByte, 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:601 | if (set == null) keysBySource.put(source, set = new ObjectOpenHashSet<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpMatrixDump.java:171 | UPLOADED.put(programId, uploaded); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ShaderCache.java:249 | seen.put(fragSources[i], idx); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:251 | vaoMap.put(defaultVAO, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:286 | vaoMap.put(vaoId, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:320 | bufferDeletedAt.put(buffer, ++bufferEpoch); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:387 | if (ebo != 0) data.nextEboOwner = eboOwners.put(ebo, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:395 | if (next != null) eboOwners.put(ebo, next); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1058 | CLIENT_ARRAY_FIELDS.put(GL11.GL_VERTEX_ARRAY_SIZE, CONV_POSITION \| FIELD_SIZE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1059 | CLIENT_ARRAY_FIELDS.put(GL11.GL_VERTEX_ARRAY_TYPE, CONV_POSITION \| FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1060 | CLIENT_ARRAY_FIELDS.put(GL11.GL_VERTEX_ARRAY_STRIDE, CONV_POSITION \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1061 | CLIENT_ARRAY_FIELDS.put(GL15.GL_VERTEX_ARRAY_BUFFER_BINDING, CONV_POSITION \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1062 | CLIENT_ARRAY_FIELDS.put(GL11.GL_VERTEX_ARRAY_POINTER, CONV_POSITION \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1063 | CLIENT_ARRAY_FIELDS.put(GL11.GL_NORMAL_ARRAY_TYPE, CONV_NORMAL \| FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1064 | CLIENT_ARRAY_FIELDS.put(GL11.GL_NORMAL_ARRAY_STRIDE, CONV_NORMAL \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1065 | CLIENT_ARRAY_FIELDS.put(GL15.GL_NORMAL_ARRAY_BUFFER_BINDING, CONV_NORMAL \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1066 | CLIENT_ARRAY_FIELDS.put(GL11.GL_NORMAL_ARRAY_POINTER, CONV_NORMAL \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1067 | CLIENT_ARRAY_FIELDS.put(GL11.GL_COLOR_ARRAY_SIZE, CONV_COLOR \| FIELD_SIZE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1068 | CLIENT_ARRAY_FIELDS.put(GL11.GL_COLOR_ARRAY_TYPE, CONV_COLOR \| FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1069 | CLIENT_ARRAY_FIELDS.put(GL11.GL_COLOR_ARRAY_STRIDE, CONV_COLOR \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1070 | CLIENT_ARRAY_FIELDS.put(GL15.GL_COLOR_ARRAY_BUFFER_BINDING, CONV_COLOR \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1071 | CLIENT_ARRAY_FIELDS.put(GL11.GL_COLOR_ARRAY_POINTER, CONV_COLOR \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1072 | CLIENT_ARRAY_FIELDS.put(GL11.GL_INDEX_ARRAY_TYPE, CONV_INDEX \| FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1073 | CLIENT_ARRAY_FIELDS.put(GL11.GL_INDEX_ARRAY_STRIDE, CONV_INDEX \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1074 | CLIENT_ARRAY_FIELDS.put(GL15.GL_INDEX_ARRAY_BUFFER_BINDING, CONV_INDEX \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1075 | CLIENT_ARRAY_FIELDS.put(GL11.GL_INDEX_ARRAY_POINTER, CONV_INDEX \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1076 | CLIENT_ARRAY_FIELDS.put(GL11.GL_EDGE_FLAG_ARRAY_STRIDE, CONV_EDGE_FLAG \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1077 | CLIENT_ARRAY_FIELDS.put(GL15.GL_EDGE_FLAG_ARRAY_BUFFER_BINDING, CONV_EDGE_FLAG \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1078 | CLIENT_ARRAY_FIELDS.put(GL11.GL_EDGE_FLAG_ARRAY_POINTER, CONV_EDGE_FLAG \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1079 | CLIENT_ARRAY_FIELDS.put(GL14.GL_SECONDARY_COLOR_ARRAY_SIZE, CONV_SECONDARY_COLOR \| FIELD_SIZE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1080 | CLIENT_ARRAY_FIELDS.put(GL14.GL_SECONDARY_COLOR_ARRAY_TYPE, CONV_SECONDARY_COLOR \| FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1081 | CLIENT_ARRAY_FIELDS.put(GL14.GL_SECONDARY_COLOR_ARRAY_STRIDE, CONV_SECONDARY_COLOR \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1082 | CLIENT_ARRAY_FIELDS.put(GL15.GL_SECONDARY_COLOR_ARRAY_BUFFER_BINDING, CONV_SECONDARY_COLOR \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1083 | CLIENT_ARRAY_FIELDS.put(GL14.GL_SECONDARY_COLOR_ARRAY_POINTER, CONV_SECONDARY_COLOR \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1084 | CLIENT_ARRAY_FIELDS.put(GL14.GL_FOG_COORDINATE_ARRAY_TYPE, CONV_FOG_COORD \| FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1085 | CLIENT_ARRAY_FIELDS.put(GL14.GL_FOG_COORDINATE_ARRAY_STRIDE, CONV_FOG_COORD \| FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1086 | CLIENT_ARRAY_FIELDS.put(GL15.GL_FOG_COORDINATE_ARRAY_BUFFER_BINDING, CONV_FOG_COORD \| FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1087 | CLIENT_ARRAY_FIELDS.put(GL14.GL_FOG_COORDINATE_ARRAY_POINTER, CONV_FOG_COORD \| FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1088 | TEXCOORD_FIELDS.put(GL11.GL_TEXTURE_COORD_ARRAY_SIZE, FIELD_SIZE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1089 | TEXCOORD_FIELDS.put(GL11.GL_TEXTURE_COORD_ARRAY_TYPE, FIELD_TYPE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1090 | TEXCOORD_FIELDS.put(GL11.GL_TEXTURE_COORD_ARRAY_STRIDE, FIELD_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1091 | TEXCOORD_FIELDS.put(GL15.GL_TEXTURE_COORD_ARRAY_BUFFER_BINDING, FIELD_BINDING); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1092 | TEXCOORD_FIELDS.put(GL11.GL_TEXTURE_COORD_ARRAY_POINTER, FIELD_POINTER); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1093 | CLIENT_ARRAY_CAPS.put(GL11.GL_VERTEX_ARRAY, CONV_POSITION); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1094 | CLIENT_ARRAY_CAPS.put(GL11.GL_NORMAL_ARRAY, CONV_NORMAL); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1095 | CLIENT_ARRAY_CAPS.put(GL11.GL_COLOR_ARRAY, CONV_COLOR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1096 | CLIENT_ARRAY_CAPS.put(GL11.GL_INDEX_ARRAY, CONV_INDEX); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1097 | CLIENT_ARRAY_CAPS.put(GL11.GL_EDGE_FLAG_ARRAY, CONV_EDGE_FLAG); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1098 | CLIENT_ARRAY_CAPS.put(GL14.GL_SECONDARY_COLOR_ARRAY, CONV_SECONDARY_COLOR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1099 | CLIENT_ARRAY_CAPS.put(GL14.GL_FOG_COORDINATE_ARRAY, CONV_FOG_COORD); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:297 | target.put(value, name == null ? field.getName() : name + "\|" + field.getName()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:375 | pointers.put(memAddress(encoder.encode(s, true))); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:441 | return malloc(1, 1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:446 | return malloc(1, 2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:451 | return malloc(1, 3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:456 | return malloc(1, 4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:488 | return mallocShort(1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:493 | return mallocShort(2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:498 | return mallocShort(3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:503 | return mallocShort(4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:535 | return mallocInt(1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:540 | return mallocInt(2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:545 | return mallocInt(3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:550 | return mallocInt(4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:582 | return mallocLong(1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:587 | return mallocLong(2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:592 | return mallocLong(3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:597 | return mallocLong(4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:629 | return mallocFloat(1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:634 | return mallocFloat(2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:639 | return mallocFloat(3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:644 | return mallocFloat(4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:676 | return mallocDouble(1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:681 | return mallocDouble(2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:686 | return mallocDouble(3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:691 | return mallocDouble(4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:723 | return mallocPointer(1).put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:728 | return mallocPointer(2).put(0, x).put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:733 | return mallocPointer(3).put(0, x).put(1, y).put(2, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:738 | return mallocPointer(4).put(0, x).put(1, y).put(2, z).put(3, w); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:757 | return mallocPointer(1).put(0, x.address()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:762 | return mallocPointer(2).put(0, x.address()).put(1, y.address()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:767 | return mallocPointer(3).put(0, x.address()).put(1, y.address()).put(2, z.address()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:772 | return mallocPointer(4).put(0, x.address()).put(1, y.address()).put(2, z.address()).put(3, w.address()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:779 | buffer.put(i, values[i].address()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:793 | return mallocPointer(1).put(0, memAddress(x)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:798 | return mallocPointer(2).put(0, memAddress(x)).put(1, memAddress(y)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:803 | return mallocPointer(3).put(0, memAddress(x)).put(1, memAddress(y)).put(2, memAddress(z)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:808 | return mallocPointer(4).put(0, memAddress(x)).put(1, memAddress(y)).put(2, memAddress(z)).put(3, memAddress(w)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:815 | buffer.put(i, memAddress(values[i])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vbo/VBOManager.java:43 | vertexBuffers.put(displayList, vertexBuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:106 | vboRanges.put(a.vboId, new long[] { start, end }); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:118 | vboRanges.put(rangeSoleVboId, new long[] { rangeSoleStart, rangeSoleEnd }); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:119 | vboRanges.put(a.vboId, new long[] { start, end }); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:184 | vboBuffers.put(a.vboId, buf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:185 | vboReadOffsets.put(a.vboId, ro); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:193 | vboBuffers.put(readSoleVboId, readSoleBuf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:194 | vboReadOffsets.put(readSoleVboId, readSoleOffset); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:195 | vboBuffers.put(a.vboId, buf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:196 | vboReadOffsets.put(a.vboId, ro); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/CompiledDisplayList.java:145 | counts.put(cmd, counts.get(cmd) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/GlslVulkanPreprocess.java:54 | for (String reserved : TARGET_RESERVED) renames.put(reserved, RESERVED_RENAMED_PREFIX + reserved); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ProgramBinaryCache.java:264 | if (sessionLayer != null) generationsByLayer.put(sessionLayer, sessionGeneration); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ProgramBinaryCache.java:318 | if (!ShaderDiskCache.put(marker, EMPTY)) completedSettingsMarkers.remove(markerHex); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ProgramBinaryCache.java:444 | if (!ShaderDiskCache.put(marker, body.toString().getBytes(StandardCharsets.UTF_8))) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ProgramBinaryCache.java:523 | if (session != null) session.writes.put(diskKey.hex(), write); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ShaderDiskCache.java:201 | out.put(readStr(in), readStr(in)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/SpirvCompiler.java:105 | if (diskKey != null) ShaderDiskCache.put(diskKey, heap); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ClipPlaneState.java:47 | buf.put(eyePlanes, index * 4, 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/Color4.java:62 | params.put(0, red); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/Color4.java:63 | params.put(1, green); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/Color4.java:64 | params.put(2, blue); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/Color4.java:65 | params.put(3, alpha); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/FogState.java:37 | this.fogColorBuffer.put(0, state.fogColorBuffer.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/FogState.java:38 | this.fogColorBuffer.put(1, state.fogColorBuffer.get(1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/FogState.java:39 | this.fogColorBuffer.put(2, state.fogColorBuffer.get(2)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/FogState.java:40 | this.fogColorBuffer.put(3, state.fogColorBuffer.get(3)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ScissorState.java:33 | params.put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ScissorState.java:34 | params.put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ScissorState.java:35 | params.put(2, width); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ScissorState.java:36 | params.put(3, height); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ViewportState.java:35 | params.put(0, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ViewportState.java:36 | params.put(1, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ViewportState.java:37 | params.put(2, width); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/states/ViewportState.java:38 | params.put(3, height); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:743 | destination.put(rawBuffer, index, 3); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:750 | destination.put(rawBuffer, index, copiedInts); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchGroups.java:106 | GROUPS.put(id, group); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchGroups.java:108 | GROUP_OF_MIXIN.put(member, id); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchLedger.java:138 | switches.put(name, System.getProperty(name)); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchLedger.java:191 | this.skips.put(group, new Skip(SkipKind.KILL_SWITCH, "")); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchLedger.java:193 | this.skips.put(group, new Skip(SkipKind.OFF_FILE, "")); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchLedger.java:195 | this.skips.put(group, new Skip(SkipKind.QUARANTINE, oneLine(quarantine.trim()))); |
| facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchLedger.java:237 | out.put(entry.getKey(), skip.kind() == SkipKind.QUARANTINE |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/block_rendering/BlockRenderingSettings.java:121 | passOverrides.put(id, kind); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/block_rendering/BlockRenderingSettings.java:127 | idMap.getEntityIdMap().object2IntEntrySet().forEach(e -> entityMap.put(e.getKey(), e.getIntValue())); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/block_rendering/BlockRenderingSettings.java:131 | idMap.getItemIdMap().object2IntEntrySet().forEach(e -> itemMap.put(e.getKey(), e.getIntValue())); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:418 | terrainDrawTargets.put(kind, drawTargetNames(src.getDirectives(), isShadowPass(kind))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:435 | nonTerrainDrawTargets.put(id.getSourceName(), drawTargetNames(src.getDirectives(), isShadow)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:474 | fullscreenPatches.put(src, p); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:501 | computePatches.put(cs, patched); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:641 | terrainPrograms.put(kind, result.axisProgram()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:710 | namedBindings.put(name, result.compiled().namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:712 | nonTerrainSpecs.put(name, result.spec()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:764 | bySlot.put(b.binding(), b.name()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:768 | bindingNamesByPass.put(passName, bySlot); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:1073 | targetToBinding.put(canon, b.binding()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:1702 | namedBindings.put(src.getName(), compiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:1823 | namedBindings.put(src.getName(), compiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:1941 | namedBindings.put(src.getName(), compiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2000 | namedBindings.put(src.getName(), compiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2032 | namedBindings.put(src.getName(), compiled.get().namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2069 | namedBindings.put(PRESENT_FINAL_NAME, present.get().namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2190 | futures.put(src, PROGRAM_COMPILE_POOL.submit(() -> |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2225 | futures.put(cs, PROGRAM_COMPILE_POOL.submit(() -> { |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2256 | namedBindings.put(src.getName(), compiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2426 | computeModules.put(cs.getName(), PackSpirvCompiler.computeWords(compiled)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2427 | namedBindings.put(cs.getName(), compiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:2474 | computeIndirectPointers.put(cs.getName(), cs.getIndirectPointer()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:3072 | cache.put(src, p); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:3348 | patchedByName.put(entry.getKey().getName(), entry.getValue()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:3371 | namedBindings.put(pass.name(), recompiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:3423 | patchedByName.put(entry.getKey().getName(), entry.getValue()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java:3481 | namedBindings.put(pass.name(), recompiled.namedBindings()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FragmentRegisterPressurePass.java:197 | eligibleByLine.put(cand.lineIndex, cand); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FragmentRegisterPressurePass.java:217 | activeReplacements.put(cand.name, HELPER_PREFIX + cand.name + "()"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FragmentRegisterPressurePass.java:218 | sunkWeights.put(cand.name, weight); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:87 | targetByName.put(spec.name(), spec); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:102 | fragWordsByPass.put(pass.name(), pass.program().get().fragmentWords()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:126 | boundInputsByPass.put(entry.getKey(), names); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:227 | upsamples.put(PackImageNames.canonical(out), mode); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:230 | result.put(pass.name(), new HalfResPassPlan( |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:246 | upsamples.put(canonical, UpsampleMode.DEPTH_COLOR_GUIDED); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:248 | upsamples.put(canonical, UpsampleMode.DEPTH_BILATERAL); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/HalfResCompositePlanner.java:251 | result.put(pass.name(), new HalfResPassPlan( |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/PackSpirvCompiler.java:549 | defines.put(defineMatcher.group(1), Integer.valueOf(defineMatcher.group(2))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/PackSpirvCompiler.java:554 | defines.put(constMatcher.group(1), Integer.valueOf(constMatcher.group(2))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/PackSpirvCompiler.java:1666 | consumedByKind.put(kind, index + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/PackStateVariants.java:46 | baseModules.put(programName, new BaseModule(baseFragWords, loweredFragment)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvClipCullTrim.java:773 | target.siteLengths.put(declaredTypeId, length); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvClipCullTrim.java:777 | target.siteLengths.put(declaredTypeId, length); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvClipCullTrim.java:1401 | newConstantIds.put(entry.getKey(), newId); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvClipCullTrim.java:1405 | newConstants.put(newId, new int[]{constant[0], entry.getValue()}); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvClipCullTrim.java:1453 | newLengths.put(site.getKey(), target); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvExplicitLodZeroPass.java:95 | varToBinding.put(target, words[i + 3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvExplicitLodZeroPass.java:97 | varToSet.put(target, words[i + 3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvExplicitLodZeroPass.java:115 | idToBinding.put(varId, binding); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFloat16Pass.java:268 | bindingOf.put(target, ins[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFloat16Pass.java:270 | builtInOf.put(target, ins[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFloat16Pass.java:355 | blockStartIdx.put(curBlock, i); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFloat16Pass.java:666 | rewrittenPhis.put(i, outPhi); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFloat16Pass.java:929 | cache.put(key, id); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFloat16Pass.java:944 | cache.put(srcId, id); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:153 | typeOpcode.put(insn[1], opcode); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:155 | typeWord2.put(insn[1], insn[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:158 | typeWord3.put(insn[1], insn[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:163 | bindingOf.put(insn[1], insn[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:165 | builtInOf.put(insn[1], insn[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:172 | resultTypeOf.put(insn[2], insn[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:173 | insnByResult.put(insn[2], insn); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:231 | fp16TypeOf.put(typeId, fp16Scalar); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:236 | fp16TypeOf.put(typeId, vecId); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:279 | resultTypeOf.put(newId, fp16TypeOf.get(typeId)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:289 | resultTypeOf.put(newId, typeId); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:509 | labelOrdinal.put(insns.get(n)[1], n); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:522 | functionParams.put(currentFunction, new ArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvFp16Convert.java:523 | functionReturns.put(currentFunction, new ArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvPhiWebSplitPass.java:261 | uboVecLoadIds.put(resId, resType); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvPhiWebSplitPass.java:387 | replaceMap.put(p.id, f2); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvPhiWebSplitPass.java:391 | replaceMap.put(p.id, b2); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvPhiWebSplitPass.java:414 | replaceMap.put(p.id, vecNew); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:273 | idNames.put(w[1], decodeLiteralString(w, 2)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:291 | varBinding.put(target, w[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:293 | varSet.put(target, w[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:335 | ptrPointeeType.put(w[1], w[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:340 | resultTypeById.put(w[2], w[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:341 | defById.put(w[2], inst); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:342 | varStorageClass.put(w[2], w[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:347 | resultTypeById.put(w[2], w[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:348 | defById.put(w[2], inst); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:354 | resultTypeById.put(w[2], w[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:355 | defById.put(w[2], inst); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:358 | unsafeFp16Constant.put(w[2], !isSafeFp16Constant(val)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:364 | resultTypeById.put(w[2], w[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:365 | defById.put(w[2], inst); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:374 | unsafeFp16Constant.put(w[2], true); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:380 | resultTypeById.put(w[2], w[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:381 | defById.put(w[2], inst); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:739 | backConvertId.put(cid, nextId++); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRadvFp16Pass.java:798 | localInConvert.put(opId, convId); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRelaxedPrecision.java:163 | bindingOf.put(target, words[off + 3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRelaxedPrecision.java:165 | builtInOf.put(target, words[off + 3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRelaxedPrecision.java:211 | functionParams.put(currentFunction, new ArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRelaxedPrecision.java:212 | functionReturns.put(currentFunction, new ArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvRelaxedPrecisionPass.java:326 | defOperands.put(resId, ops); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvStateFoldPass.java:115 | bindingOf.put(target, words[i + 3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvStateFoldPass.java:117 | setOf.put(target, words[i + 3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/SpirvStateFoldPass.java:140 | constantIntValue.put(resultId, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DimensionId.java:32 | BY_NAME.put(dimension.canonicalId, dimension); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DimensionId.java:34 | BY_NAME.put(alias.toLowerCase(Locale.ROOT), dimension); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DimensionId.java:36 | BY_NUMERIC_ID.put(dimension.numericId, dimension); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:309 | stringCommentVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:314 | intCommentVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:319 | floatCommentVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:324 | booleanConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:329 | stringConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:334 | intConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:339 | floatConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:344 | vec2ConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:349 | ivec3ConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/DispatchingDirectiveHolder.java:354 | vec4ConstVariables.put(name, consumer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/IdMap.java:295 | idMap.put(entry.getId(), intId); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/IdMap.java:361 | entriesById.put(intId, Collections.unmodifiableList(entries)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/IdMap.java:363 | tagsById.put(intId, Collections.unmodifiableList(tags)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/LanguageMap.java:57 | properties.forEach((key, value) -> builder.put(key.toString(), value.toString())); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/LanguageMap.java:59 | translationMaps.put(currentLangCode, builder.build()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/LegacyIdMap.java:98 | blockIdMap.put(id, Arrays.asList(entries)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/LegacyIdMap.java:108 | blockIdMap.put(id, entries); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/OrderBackedProperties.java:20 | backing.put(key, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/OrderBackedProperties.java:22 | return super.put(key, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/PackDirectives.java:224 | explicitFlips.put(target, shouldFlip); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/PackRenderTargetDirectives.java:50 | (index) -> renderTargetSettings.put(index, new RenderTargetSettings())); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ProgramFallbackResolver.java:39 | cache.put(id, source); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:200 | dimensionMap.put(DimensionId.OVERWORLD.getCanonicalId(), "world0"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:204 | dimensionMap.put(DimensionId.NETHER.getCanonicalId(), "world-1"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:207 | dimensionMap.put(DimensionId.END.getCanonicalId(), "world1"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:378 | innerCustomTextureDataMap.put(samplerName, readTexture(root, definition)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:384 | customTextureDataMap.put(textureStage, innerCustomTextureDataMap); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:390 | irisCustomTextureDataMap.put(samplerName, readTexture(root, definition)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:519 | dimensionMap.put(DimensionId.canonicalize(dimensionName), folderName); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:826 | dimensionProgramSets.put(folderName, programSet); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:858 | if (programSet != null) sets.put(folderName, programSet); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:861 | sets.put(null, base); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java:942 | preprocessed.put(files.get(i), source); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:274 | viewportScaleOverrides.put(pass, new ViewportData(scale, offsetX, offsetY)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:285 | textureScaleOverrides.put(pass, new TextureScaleOverride(parts[0], parts[1])); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:290 | alphaTestOverrides.put(pass, AlphaTestOverride.OFF); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:319 | alphaTestOverrides.put(pass, new AlphaTestOverride(new AlphaTest(function.get(), reference))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:340 | blendModeOverrides.put(pass, BlendModeOverride.OFF); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:366 | blendModeOverrides.put(pass, new BlendModeOverride(new GlBlendState(modes[0], modes[1], modes[2], modes[3]))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:370 | conditionallyEnabledPrograms.put(program, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:376 | indirectPointers.put(pass, new IndirectPointer(Integer.parseInt(locations[0]), Long.parseLong(locations[1]))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:412 | irisCustomTextures.put(newSamplerName, rawDefinition); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:437 | .put(newSamplerName, new TextureDefinition.PNGDefinition(value)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:443 | .put(buffer, shouldFlip); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:465 | irisCustomTextures.put(samplerName, definition); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:746 | customImages.put(imageName, imageInfo); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderProperties.java:793 | bufferObjects.put(index, info); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/FileNode.java:153 | foundIncludes.put(i, currentDirectory.resolve(target)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:136 | failures.put(over, budgetError(over, "file count", seen.size(), budget.maxFiles, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:143 | reads.put(start, readLater(root, start)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:175 | failures.put(next, topLevelError); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:196 | failures.put(next, budgetError(next, what, actual, limit, next.getPathString(), 1, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:200 | failures.put(next, budgetError(next, what, actual, limit, src.getPathString(), |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:218 | failures.put(next, budgetError(next, "#include resolutions", includeResolutions, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:226 | failures.put(next, new RusticError("error", "trivial #include cycle detected", |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:232 | failures.put(next, budgetError(next, "file count", seen.size() + 1L, budget.maxFiles, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:240 | reads.put(included, readLater(root, included)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:241 | cameFrom.put(included, next); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:242 | lineNumberInclude.put(included, line); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:251 | nodes.put(next, node); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/include/IncludeGraph.java:401 | nodes.forEach((path, node) -> mappedNodes.put(path, node.map(transformProvider.apply(path)))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/EntityFlatteningMap.java:116 | MODERN_TO_LEGACY.put(modern, legacy); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/FlatteningMap.java:616 | BY_MODERN_NAME.put(modern, List.of(entries)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/FlatteningMap.java:653 | BY_STATE.put(stateKey(modern, property, value), List.of(entries)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/PropertiesTokenizer.java:270 | stateProperties.put(property.substring(0, separator), property.substring(separator + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/PropertiesTokenizer.java:312 | nbt.put(name, null); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/PropertiesTokenizer.java:316 | nbt.put(name, new NbtValue(value.toString().trim(), valueLiteral)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/TagEntry.java:35 | predicates.put(assignment[0], assignment[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:211 | builder.diagnostics.put(index, "Expected whitespace after const and before type declaration"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:222 | builder.diagnostics.put(index, "Unexpected type declaration after const. " + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:229 | builder.diagnostics.put(index, "Expected whitespace after type declaration."); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:236 | builder.diagnostics.put(index, "Expected name of option after type declaration, " + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:244 | builder.diagnostics.put(index, "Unexpected characters before equals sign in const declaration."); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:253 | builder.diagnostics.put(index, "Unexpected non-whitespace characters after equals sign"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:260 | builder.diagnostics.put(index, "Value between the equals sign and the semicolon wasn't parsed as a valid word or number."); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:271 | builder.diagnostics.put(index, "Unexpected non-whitespace characters outside of comment after semicolon"); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:285 | builder.diagnostics.put(index, "Expected true or false as the value of a boolean const option, but got " |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:291 | builder.diagnostics.put(index, "This was a valid const boolean option declaration, but " + name + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:296 | builder.booleanOptions.put(index, new BooleanOption(OptionType.CONST, name, comment, booleanValue)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:301 | builder.diagnostics.put(index, "This was a valid const option declaration, but " + name + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:309 | builder.stringOptions.put(index, option); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:311 | builder.diagnostics.put(index, "Ignoring this const option because it is missing an allowed values list" + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:324 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:331 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:340 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:351 | builder.booleanOptions.put(index, new BooleanOption(OptionType.DEFINE, name, null, !hasLeadingComment)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:361 | builder.booleanOptions.put(index, new BooleanOption(OptionType.DEFINE, name, comment, !hasLeadingComment)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:365 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:373 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:382 | builder.diagnostics.put(index, "Ignoring this #define directive because it doesn't appear to be a boolean #define, " + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:390 | builder.diagnostics.put(index, "Ignoring this #define because it doesn't have a comment containing" + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:395 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:401 | builder.diagnostics.put(index, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:412 | builder.diagnostics.put(index, "Ignoring this #define because it is missing an allowed values list" + |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java:417 | builder.stringOptions.put(index, option); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionSet.java:80 | booleanOptions.put(option.getName(), merged); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionSet.java:106 | stringOptions.put(option.getName(), merged); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/Profile.java:59 | this.optionValues.put(optionId, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/ProfileSet.java:70 | profiles.put(name, parse(name, new ArrayList<>(), tree, optionSet)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/ShaderPackOptions.java:34 | annotationBuilder.put(path, annotatedSource); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/menu/OptionMenuContainer.java:44 | subScreens.put(screenKey, new OptionMenuSubElementScreen( |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/menu/OptionMenuContainer.java:77 | this.unusedOptionDumpQueue.put(elementList, index); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/menu/OptionMenuProfileElement.java:61 | pendingValues.put(name, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/values/MutableOptionValues.java:19 | booleanValues.forEach((k, v) -> values.put(k, Boolean.toString(v))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/values/MutableOptionValues.java:76 | booleanValues.put(name, actualValue); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/values/MutableOptionValues.java:96 | stringValues.put(name, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/preprocessor/JcppProcessor.java:31 | PreprocessedSourceCache.put(cacheKey, preprocessed); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/preprocessor/PreprocessedSourceCache.java:102 | CACHE.put(key.finish(), preprocessed); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/preprocessor/PropertiesPreprocessor.java:74 | PreprocessedSourceCache.put(cacheKey, preprocessed); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/preprocessor/PropertiesPreprocessor.java:240 | (optionName, value) -> stringValues.put(optionName, shaderPackOptions.getOptionValues().getStringValueOrDefault(optionName))); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/stareval/function/FunctionResolver.java:124 | functions.put(entry.getKey(), typeMap); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/stareval/parser/OpResolver.java:33 | T previous = map.put(trailing, op); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/stareval/parser/ParserOptions.java:90 | entry -> result.put(entry.getCharKey(), entry.getValue().build())); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/texture/format/TextureFormat.java:94 | factories.put(name.toLowerCase(Locale.ROOT), factory); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:122 | versionMap.put(req.keyword, req.minVersion); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:170 | inputs.put(PatchShaderType.VERTEX, vertex); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:171 | inputs.put(PatchShaderType.GEOMETRY, geometry); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:172 | inputs.put(PatchShaderType.TESS_CONTROL, tessControl); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:173 | inputs.put(PatchShaderType.TESS_EVAL, tessEval); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:174 | inputs.put(PatchShaderType.FRAGMENT, fragment); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:244 | result.put(PatchShaderType.COMPUTE, formattedShader); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:317 | types.put(type, transformer); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:318 | prepatched.put(type, profileString + (extensions.isEmpty() ? "" : "\n" + extensions)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:356 | result.put(shaderType, formattedShader); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/TransformPatcher.java:146 | cache.put(key, immutable); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/Std140UniformPacker.java:898 | fields.put(name, new BoundField(uf, writer, stageDependent)); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniformFixedInputUniformsHolder.java:74 | uniforms.put(uniform.getName(), uniform); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:62 | this.variables.put(cachedUniform.getName(), cachedUniform); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:63 | this.variablesExpressions.put(cachedUniform.getName(), expression); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:77 | requiredBy.put(input, new ObjectArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:80 | requiredBy.put(variable, new ObjectArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:104 | dependsOnCount.put(uniform, dependencies.size()); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:132 | dependsOnCount.put(dep, remaining); |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java:203 | variables.put(name, new Variable(parsedType, name, element, isUniform)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:65 | this.logicalSize.put(name, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:70 | this.logicalSize.put(name, (int) size); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:79 | this.store.put(name, storage); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CaptureUploadContext.java:283 | int[] previous = store().texLevels().put(putTexLevelKey(name, level), new int[] { width, height, internal }); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DrawSampleAudit.java:168 | Long previous = boundSets.put(key, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FacetModelBatchGroups.java:48 | GROUPS.put(Long.valueOf(key), new int[] { 1 }); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontAtlasRegistry.java:50 | BY_PAGE_TEXTURE.put(Integer.valueOf(pageTexture), remap); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java:2681 | byLabel.put(snapshot.markLabels[m], sum); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java:3642 | fences.put(0, deferredToken != 0 |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java:4057 | histogram.put(colour, histogram.get(colour) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramePassTimings.java:1286 | index.put(TOP_LEVEL[i], Integer.valueOf(i)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramePassTimings.java:1289 | index.put(INSIDE[i], Integer.valueOf(TOP_LEVEL.length + i)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:46 | this.colorTextureByFbo.put(framebuffer, texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:47 | this.fboByColorTexture.put(texture, framebuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:55 | this.colorSlotsByFbo.put(framebuffer, slots); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:68 | this.depthTextureByFbo.put(framebuffer, texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:69 | this.fboByDepthTexture.put(texture, framebuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:158 | this.fboByColorTexture.put(texture, entry.getKey()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:166 | this.fboByColorTexture.put(texture, entry.getKey()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java:182 | this.fboByDepthTexture.put(texture, entry.getKey()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FullscreenPassPipeline.java:113 | handle.put(0, VK_NULL_HANDLE); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:863 | wait.put(0, semaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2177 | this.chainPairs.put(identity, created); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2363 | this.sharedDepths.put(depthKey, created); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2564 | this.chainPairOwners.put(pair.colorImage, identity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2569 | this.chainPairOwners.put(extra, identity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2592 | if (pair.colorImage != 0L) this.chainPairOwners.put(pair.colorImage, identity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2612 | if (pair.colorImage != 0L) this.chainPairOwners.put(pair.colorImage, identity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2723 | this.chainPairOwners.put(extra, identity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:92 | this.store.put(name, buffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:110 | this.generations.put(name, this.generations.get(name) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:111 | this.dirtyRanges.put(name, DIRTY_FULL); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:121 | this.generations.put(name, this.generations.get(name) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:125 | this.dirtyRanges.put(name, new long[] {offset, offset + length}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:131 | this.dirtyRanges.put(name, DIRTY_FULL); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:138 | this.respecGenerations.put(name, this.respecGenerations.get(name) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmBufferState.java:167 | this.readableRanges.put(name, new long[] {address, length}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmClientArrayState.java:100 | typed.put(key, pointer); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmClientArrayState.java:124 | this.vaoAttribRecords.put(vao, attribs); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmClientArrayState.java:180 | this.renderbufferSizes.put(name, new int[] {width, height}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmFrameState.java:225 | this.pending.put(identity, entry); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmFrameState.java:279 | this.pending.put(identity, snapshot.copy()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmFrameState.java:405 | this.pending.put(mainIdentity, entry); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmIndexedRasterState.java:30 | this.viewports.put(index, new float[]{x, y, width, height}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmIndexedRasterState.java:42 | this.scissors.put(index, new int[]{x, y, width, height}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmIndexedRasterState.java:54 | this.depthRanges.put(index, new double[]{ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmIndexedRasterState.java:67 | this.sampleMasks.put(index, mask); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmNameLedger.java:119 | this.leaseGenerationsOverflow.put(Integer.valueOf(name), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GlsmNameLedger.java:135 | this.nameKinds.put(name, kind); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:148 | out.put(0, 2.0f);  out.put(1, 0.0f);  out.put(2, 0.0f); out.put(3, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:149 | out.put(4, 0.0f);  out.put(5, dstDisplayOrder ? 2.0f : -2.0f); out.put(6, 0.0f); out.put(7, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:150 | out.put(8, 0.0f);  out.put(9, 0.0f);  out.put(10, 1.0f); out.put(11, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:151 | out.put(12, -1.0f); out.put(13, dstDisplayOrder ? -1.0f : 1.0f); out.put(14, 0.0f); out.put(15, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:153 | out.put(16, 1.0f); out.put(17, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:154 | out.put(18, 1.0f); out.put(19, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:155 | out.put(20, 0.0f); out.put(21, 0.0f); out.put(22, 0.0f); out.put(23, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HudCacheCompositePass.java:157 | out.put(24, 1.0f); out.put(25, 1.0f); out.put(26, 1.0f); out.put(27, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:137 | this.particlePipelines.put(Long.valueOf(branchKey), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:141 | this.itemPipelines.put(Long.valueOf(branchKey), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:145 | this.blockPipelines.put(Long.valueOf(branchKey), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:149 | this.colourPipelines.put(Long.valueOf(branchKey), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:153 | textureCache(format).put(Long.valueOf(branchKey), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:321 | this.particlePipelines.put(Long.valueOf(branchKey), twin); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:344 | this.blockArrayPipelines.put(recordsTwin, twin); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:367 | this.particleArrayPipelines.put(recordsTwin, twin); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:391 | this.itemArrayPipelines.put(recordsTwin, twin); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java:421 | this.textureArrayPipelines.put(recordsTwin, twin); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:3656 | cache.put(glTextureId, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:3667 | pixels.put(glTextureId, argb); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:3668 | leaseGenerations.put(glTextureId, leaseGeneration); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:4406 | pairs.put(Integer.parseInt(part.substring(0, colon).trim()), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5399 | push.putFloat(128, fog[4]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5400 | push.putFloat(132, fog[5]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5401 | push.putFloat(136, fog[6]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5402 | push.putFloat(140, fog[7]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5403 | push.putFloat(144, fog[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5404 | push.putFloat(148, fog[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5405 | push.putFloat(152, fog[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5406 | push.putFloat(156, fog[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5408 | push.putFloat(160, mv[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5409 | push.putFloat(164, mv[4]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5410 | push.putFloat(168, mv[8]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5411 | push.putFloat(172, mv[12]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5412 | push.putFloat(176, mv[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5413 | push.putFloat(180, mv[5]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5414 | push.putFloat(184, mv[9]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5415 | push.putFloat(188, mv[13]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5416 | push.putFloat(192, mv[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5417 | push.putFloat(196, mv[6]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5418 | push.putFloat(200, mv[10]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5419 | push.putFloat(204, mv[14]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5480 | push.putFloat(224, fog[4]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5481 | push.putFloat(228, fog[5]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5482 | push.putFloat(232, fog[6]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5483 | push.putFloat(236, fog[7]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5484 | push.putFloat(240, fog[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5485 | push.putFloat(244, fog[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5486 | push.putFloat(248, fog[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5487 | push.putFloat(252, fog[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5490 | push.putFloat(140, projection[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:5491 | push.putFloat(156, projection[5]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:8207 | this.framebufferIdentityIsMain.put(identity, true); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:8514 | this.rawRegisteredTargets.put(framebuffer, next); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:9218 | this.targetStageTextures.put(identity, seenTextures); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:9226 | this.targetStageFormats.put(identity, seenFormats); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:10041 | this.framebufferIdentityIsMain.put(targetIdentity, isMain); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:11695 | this.offTargetBatchesByTarget.put(offerIdentity, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:13058 | this.blendPairs.put(pair, Integer.valueOf(seen == null ? 1 : seen.intValue() + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:13432 | this.shaderProgramRefusedIds.put(programKey, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:13434 | this.shaderProgramRefusedPrograms.put(boundProgram, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:15424 | this.pendingRawWrites.put(texture, new PendingRawWrite(mirror)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:16692 | this.flushEntryGroupsByTarget.put(flushIdentity, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:16694 | this.flushEntryPassesByTarget.put(flushIdentity, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:17233 | this.offTargetDrawnByTarget.put(identity, this.offTargetDrawnByTarget.get(identity) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:18300 | pixel.putInt(0, -1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:18321 | pixel.putInt(0, 0xFF000000); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:18754 | passColorViews.put(0, this.frameTarget.colorView()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:18851 | passColorViews.put(0, backView); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:19138 | passColorViews.put(slot, offTarget.chainPairColorViewAt(chainIdentityValue, slot)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:19220 | passColorViews.put(0, offTarget.offTargetColorView()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:19269 | passColorViews.put(0, this.frameTarget.colorView()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:19530 | this.offTargetPassGroupsByTarget.put(passIdentity, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:20724 | this.frame.timestampPackPassNames.put(Integer.valueOf(slot), shadowStage ? "shadow" : "gbuffers"); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:20785 | this.frame.timestampPasses.put(Integer.valueOf(slot), name); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:22792 | this.pushBlocks.put(key, copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:22803 | this.groupsDrawnBySite.put(site, Integer.valueOf(groups == null ? 1 : groups.intValue() + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:22805 | this.batchesDrawnBySite.put(site, Integer.valueOf(carried == null ? batches : carried.intValue() + batches)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:23042 | this.windowOpenSites.put(site, Integer.valueOf(seen == null ? 1 : seen.intValue() + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24011 | this.batchPipelineKeys.put(captureTwin, Integer.valueOf(pipelineKey)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24012 | this.batchTwinBindings.put(pipelineKey, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24026 | this.batchTextureBindings.put(textureSlot, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24346 | setBuf.put(0, texDesc); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24362 | setBuf.put(0, recDesc); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24364 | offBuf.put(0, recOff); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24748 | this.singleSetBuf.put(0, recDescSet); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24749 | this.singleOffsetBuf.put(0, recDynOffset); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24771 | this.singleSetBuf.put(0, this.twin.arraySet); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24813 | this.singleSetBuf.put(0, this.twin.arraySet); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24855 | this.singleSetBuf.put(0, descriptor); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25161 | censusRuns.put(runKey, censusRuns.get(runKey) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25423 | push.putFloat(64, texMat[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25424 | push.putFloat(68, texMat[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25425 | push.putFloat(72, texMat[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25426 | push.putFloat(76, texMat[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25427 | push.putFloat(80, texMat[4]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25428 | push.putFloat(84, texMat[5]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25429 | push.putFloat(88, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25431 | push.putFloat(88, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25438 | push.putFloat(112, -group.combineColor[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25440 | push.putFloat(104, Float.intBitsToFloat(state[6])); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25441 | push.putFloat(116, group.combineColor[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25442 | push.putFloat(120, group.combineColor[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25443 | push.putFloat(124, group.combineColor[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25445 | push.putFloat(112, Float.intBitsToFloat(state[6])); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25446 | push.putFloat(104, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25448 | push.putFloat(116, color == null ? 1 : color[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25449 | push.putFloat(120, color == null ? 1 : color[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25450 | push.putFloat(124, color == null ? 1 : color[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25456 | push.putFloat(96, color == null \|\| color.length < 4 ? 1.0f : color[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25470 | push.putFloat(100, alphaSelector); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25473 | push.putFloat(92, group.formatId == VulkanImmediateFormats.COMBINE4 && state.length > 15 ? state[15] : 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25510 | push.putFloat(208, coords[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25511 | push.putFloat(212, coords[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25533 | push.putFloat(208, group.lightmapCoords[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25534 | push.putFloat(212, group.lightmapCoords[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25544 | push.putFloat(208, facet$recordPointSize(group)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25551 | push.putFloat(224, unit1Tint[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25552 | push.putFloat(228, unit1Tint[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25553 | push.putFloat(232, unit1Tint[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25554 | push.putFloat(236, unit1Tint[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25555 | push.putFloat(240, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25557 | push.putFloat(240, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25564 | push.putFloat(156, 0.0f); // u_FogParams.w: 0 = mode NONE |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25569 | push.putFloat(116, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25570 | push.putFloat(120, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25571 | push.putFloat(124, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25784 | this.drawKeyCounts.put(key, count); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25801 | this.arrayKeyCounts.put(arrayKey, arrayCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:25819 | this.retainedCensusByMesh.put(bucket, Integer.valueOf(count)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:26445 | push.putFloat(dst, p0 * m0 + p4 * m1 + p8 * m2 + p12 * m3); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane3ArmCensus.java:139 | FRAMES.put(frameId, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/MaskedClearDraw.java:248 | this.multiFormatPipelines.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/MaskedClearDraw.java:335 | this.dynamicPipelines.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelGeometryCache.java:204 | built.put(entry.getIntKey(), mesh); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelGeometryCache.java:292 | built.put(id, mesh); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelGeometryCache.java:294 | builtGenerations.put(id, snapshot.generation); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelRunConstants.java:21 | target.putFloat(80, fog == null ? 0.0f : fog[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelRunConstants.java:22 | target.putFloat(84, fog == null ? 0.0f : fog[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelRunConstants.java:23 | target.putFloat(88, fog == null ? 0.0f : fog[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelRunConstants.java:24 | target.putFloat(92, fog == null ? 0.0f : fog[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NamedRenderTargetAllocator.java:122 | this.allocations.put(spec.name(), created); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeGeometryBuffer.java:35 | LIVE.put(this.id, this); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeGeometryBuffer.java:186 | this.invalidations.put(consumer, action); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeLoadingScreen.java:140 | out.put(dst, row); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativePassRegistry.java:180 | this.passesByStage.put(stage, new ArrayList<>()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativePassRegistry.java:235 | this.passes.put(spec.name(), registered); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeTextureBindings.java:65 | else this.otherBindings.put(bindKey(target), texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeTextureEnvironment.java:71 | this.parameters[unit].put(pname, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PipelinePrewarm.java:201 | this.states.put(pipelineKey, State.COMPILING); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PipelinePrewarm.java:208 | this.states.put(pipelineKey, ok ? State.READY : State.FAILED); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PipelinePrewarmCompiler.java:53 | this.creators.put(pipelineKey, creator); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PixelUnpackState.java:71 | this.fallbackStorage.put(Integer.valueOf(buffer), bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1118 | funnel.seenDumpWriteSerialByName.put(write.getKey(), write.getValue()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1119 | funnel.presentedDumpWrittenFrames.put(write.getKey(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1498 | this.publishedFrameImages.put(glTextureName, image); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1524 | this.publishedFrameImageIdentities.put(glTextureName, owner); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1527 | this.publishedFrameImageSlots.put(glTextureName, slot); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1599 | this.publishedFrameImages.put(glTextureName, image); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:1600 | this.publishedFrameDepthKeys.put(glTextureName, depthKey); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:2112 | this.publishedFrameImages.put(name, live); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:2178 | this.syncScanGenerations.put(identity, generation); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java:2210 | this.publishedFrameImages.put(name, slotImage); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PublishedFrameTextures.java:811 | this.namedPublished.put(texture.name(), texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PublishedFrameTextures.java:878 | this.namedPublished.put(spec.name(), next); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:192 | this.aliases.put(identity, existing); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:262 | this.framebufferNames.put(framebufferObject, identity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:284 | bySlot.put(entry.getValue().slot, ids); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:408 | this.chainPairClears.put(identity, new long[] { frameSerial, contentIdentity }); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:425 | this.chainPairLayouts.put(identity, new long[] { layout, this.generation }); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:510 | this.pairClears.put(slot, new long[] { frameSerial, contentIdentity }); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:840 | this.namedTargetSpecs.put(spec.name(), spec); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:872 | this.namedTargetStates.put(name, state); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:937 | .put(name, Integer.valueOf(layout)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RenderTargetRegistry.java:954 | .put(name, Long.valueOf(frameSerial)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RetainedGeometryCache.java:48 | this.entries.put(source, modes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RetainedGeometryCache.java:51 | modes.put(mode, resource); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RetiredDescriptorSets.java:41 | grouped.put(this.pools.get(i), bucket); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/RetiredDescriptorSets.java:53 | drained.put(entry.getKey(), handles); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:222 | SLABS.put(k, new HashMap<>(aggregation)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:223 | SLAB_TOTALS.put(k, totalQuads); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:239 | PRESENTED.put(k, new HashMap<>(aggregation)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:240 | PRESENTED_TOTALS.put(k, totalQuads); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:252 | PRESENTED_GENERAL.put(k, new HashMap<>(aggregation)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:253 | PRESENTED_GENERAL_TOTALS.put(k, totalQuads); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:258 | SLAB_GENERATIONS.put(key(x, y, z), generation); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:263 | PRESENTED_GENERATIONS.put(key(x, y, z), generation); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:292 | COMMAND_GPU.put(k, gpu); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:351 | SLAB_SHAPES.put(key(x, y, z), new HashMap<>(shapeAggregation)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:356 | STAMPS.put(key(x, y, z), new long[]{faceDataGen, worldTick}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:363 | copy.put(entry.getKey(), entry.getValue().clone()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:365 | PATHS.put(key(x, y, z), copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:379 | copy.put(entry.getKey(), entry.getValue().clone()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SectionQuadCensus.java:381 | EMITTED_GENERAL.put(key(x, y, z), copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SelectionMatrixDump.java:92 | pending.put(mesh, sample); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/StageGate.java:75 | this.states.put(stage, state); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:52 | TexCapture prev = this.texCaptures.put(key, capture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:200 | this.captureLeaseTokens.put(name, token); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:214 | this.captureLeaseTokens.put(name, new Object()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:293 | this.texLevels.put(context.putTexLevelKey(name, level), new int[] { levelWidth, levelHeight, GL_RGBA }); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:842 | this.facet$announcedExtents.put(name, ((long) width << 32) \| (height & 0xFFFFFFFFL)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1191 | this.texPatchBacklog.put(stub.putTexLevelKey(name, level), pending); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1483 | this.suppliedSerials.put(texLevelKey(textureName, level), capture.serial); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureParameterRecord.java:150 | this.texParams.put(key, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:187 | supplied.put(first.groupMainFbId(), new Target(image, offTarget.chainPairColorView(id), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:232 | supplied.put(id, output); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:332 | layouts.put(input, VK_IMAGE_LAYOUT_GENERAL); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:339 | layouts.put(out, VK_IMAGE_LAYOUT_GENERAL); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:508 | memberOffsets.put(member, Integer.valueOf(code.getInt((index + 4) * 4))); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:510 | memberStrides.put(member, Integer.valueOf(code.getInt((index + 4) * 4))); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:580 | offsets.put(name, offset); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:623 | Integer previous = offsets.put(member.getKey(), member.getValue()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostPassSpec.java:30 | destination.put(push, 0, pushBytes / Float.BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBootstrap.java:213 | priority.put(0, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:384 | QUEUE_SUBMIT_BY_END_COMMANDS_LABEL.put(key, Long.valueOf(seen == null ? 1L : seen.longValue() + 1L)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:1572 | this.retiredViewSerials.put(handle, this.viewRetireSerial.incrementAndGet()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2118 | waitHandles.put(0, scalarWaitSemaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2119 | stageMasks.put(0, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2124 | waitHandles.put(filled, semaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2125 | stageMasks.put(filled, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2147 | signalHandles.put(0, scalarSignalSemaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2152 | signalHandles.put(filled, semaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2313 | this.submitReasons.put(reason, Integer.valueOf(seen == null ? 1 : seen.intValue() + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:2745 | handle.put(0, entry.fence); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3414 | waitHandles.put(w, firstEntry.waitSemaphores[w]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3415 | waitStageBuf.put(w, waitStageAt(firstEntry, w)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3417 | waitHandles.put(binaryWaits, waitTimelineSemaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3418 | waitStageBuf.put(binaryWaits, waitTimelineStageMask); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3425 | waitStageBuf.put(w, waitStageAt(firstEntry, w)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3435 | signalHandles.put(s, lastEntry.signalSemaphores[s]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3437 | signalHandles.put(binarySignals, timelineSemaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3454 | waitValues.put(w, 0L); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3457 | waitValues.put(binaryWaits, waitTimelineValue); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3465 | signalValues.put(s, 0L); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:3468 | signalValues.put(binarySignals, timelineValue); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:4679 | PIPELINE_CACHES_BY_DEVICE.put(deviceAddress, cacheHandle); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:4836 | LIVE_ALLOCATIONS.put(handle, Long.valueOf(size)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:4837 | ALLOCATION_SITES.put(handle, site); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:8447 | this.deviceLocalSlabsByType.put(Integer.valueOf(type), allocator); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:8468 | this.hostVisibleSlabsByType.put(Integer.valueOf(type), allocator); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:8488 | this.deviceLocalImageSlabsByType.put(Integer.valueOf(type), allocator); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:8510 | this.frameTargetImageSlabsByType.put(Integer.valueOf(type), allocator); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:815 | this.samplerCache.put(key, sampler); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:909 | this.samplerSetCache.put(generation, textures, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:1873 | this.pipelineCache.put(stored, created); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2139 | push.putFloat(0, size); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2469 | this.blockLayouts.put(program.blockPlan.signature(), layout); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2918 | this.buffers.put(id, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:3044 | framebuffers.put(id, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:3821 | VulkanDirectGlSink.this.programs.put(handle, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:3839 | VulkanDirectGlSink.this.programs.put(handle, rec); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:4012 | this.sets.put(SamplerSetKey.copyOf(textures), set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDisplayListCensus.java:169 | UNKNOWN_ORIGIN_REASONS.put(key, Integer.valueOf(seen == null ? 1 : seen.intValue() + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDisplayListCensus.java:194 | COMPILE_TEXTURES.put(list, texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDisplayListCensus.java:435 | MATRICES.put(list, values); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDisplayListCensus.java:469 | REPLAY_TEXTURES.put(list, texture); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDisplayListCensus.java:470 | REPLAY_TEXTURE_UNITS.put(list, unit); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:1399 | VulkanDynamicMesh previous = COMMITTED.put(Integer.valueOf(listId), mesh); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:245 | colours.put(Integer.parseInt(part.substring(0, equals).trim()), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:772 | RECORDINGS.put(commandBuffer, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:892 | FOREIGN_STATES.put(key, state); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:1038 | RECORDINGS.put(address, recording); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:1053 | recording.pending.put(key, new int[] {from, to}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5607 | LAYOUT_HISTORY.put(key, ring); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5608 | LAYOUT_EVENT_COUNTS.put(key, new int[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateBlockRecordsPipeline.java:328 | this.setsByTextureView.put(descriptorKey, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateBlockRecordsPipeline.java:427 | handles.put(sets, from, count).flip(); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java:529 | this.setsByTextureView.put(texture.key(), set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java:530 | this.poolByDescriptorSet.put(set, this.lastAllocationPool); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java:623 | this.setsByTextureView.put(descriptorKey, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java:624 | this.poolByDescriptorSet.put(set, this.lastAllocationPool); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java:732 | handles.put(sets, from, count).flip(); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateParticleRecordsPipeline.java:324 | this.setsByTextureView.put(descriptorKey, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateParticleRecordsPipeline.java:432 | handles.put(sets, from, count).flip(); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:945 | this.descriptorSetTextureKeys.put(this.lastDescriptorSet, key); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:953 | this.descriptorSetTextureKeys.put(cachedSet, key); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1010 | this.setsByTextureView.put(key, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1011 | this.descriptorSetTextureKeys.put(set, key); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1012 | this.poolByDescriptorSet.put(set, this.lastAllocationPool); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1056 | this.descriptorSetTextureKeys.put(this.lastLitDescriptorSet, key); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1064 | this.descriptorSetTextureKeys.put(cachedSet, key); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1123 | this.setsByTextureView.put(key, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1124 | this.descriptorSetTextureKeys.put(set, key); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1125 | this.poolByDescriptorSet.put(set, this.lastAllocationPool); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1273 | this.descriptorSetGenerations.put(allocated, ++this.nextDescriptorSetGeneration); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1322 | handles.put(sets, from, count).flip(); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1368 | grouped.put(this.pools.get(i), bucket); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1380 | drained.put(entry.getKey(), handles); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java:1512 | this.descriptorSetGenerations.put(this.descriptorSet, ++this.nextDescriptorSetGeneration); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:72 | this.drawVertexBuffer.put(0, vertexBuffer); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:508 | this.poolEntries.put(entry.getIntKey(), new int[] {(int) (this.poolIndexUsed / 4L), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:510 | this.poolMeshes.put(entry.getIntKey(), mesh); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:598 | this.pipelines.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:742 | this.drawSets.put(0, textureSet).put(1, this.recordsSet); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelQuadCapture.java:228 | LISTS.put(listId, geometry); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelQuadCapture.java:345 | LIST_TOTALS.put(listId, totals); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelQuadCapture.java:1012 | byOwner.put(owner, ids); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:837 | this.dumpWriteSerialByPath.put(path.getFileName().toString(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:1775 | supported.put(0, VK_FALSE); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:3771 | waits.put(slot, semaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:3772 | stages.put(slot, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:3793 | signals.put(slot, semaphore); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:4265 | count.put(0, formatCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:4299 | count.put(0, modeCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:4551 | actualImageCount.put(0, countImages); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:435 | this.announcedLeaseGenerations.put(glTextureId, GlsmNameLedger.current().leaseGeneration(glTextureId)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:436 | java.awt.image.BufferedImage prev = this.announcedImages.put(glTextureId, image); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:625 | this.entries.put((int) glTextureId, entry); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:720 | ownerByImage.put(entry.texture.image(), entry.glId); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:959 | this.externalImages.put(glTextureId, shared); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1075 | this.externalImages.put(glTextureId, shared); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1689 | this.announcementsById.put(glTextureId, this.announcementsById.get(glTextureId) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:2428 | this.patchLevelLogged.put(glTextureId, next); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:2656 | String previous = this.mirrorSourceById.put(glTextureId, source); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:3047 | this.droppedAnnouncementsById.put(glTextureId, this.droppedAnnouncementsById.get(glTextureId) + 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/bindless/BindlessTextureTable.java:92 | this.slotByGlId.put(glId, slot); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/SlabPool.java:454 | runs.put(Long.valueOf(fitStart), Long.valueOf(fitOffset - fitStart)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/SlabPool.java:458 | runs.put(Long.valueOf(end), Long.valueOf(fitEnd - end)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/SlabPool.java:472 | runs.put(Long.valueOf(0L), Long.valueOf(this.slabSizeBytes)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/SlabPool.java:497 | runs.put(Long.valueOf(start), Long.valueOf(end - start)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/VulkanDynamicRendering.java:111 | formats.put(i, colorFormats[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hud/HudCacheTarget.java:323 | this.requirements.put(image, new long[]{req.size(), req.alignment()}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/lane2/Lane2ImmediateState.java:1302 | this.firstBindSites.put(glTextureId, bindSite()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:269 | targets.put(spec.name(), new Target(spec, pingPongBit)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:304 | shadowTerrainSnapshots.put(outputName, new Target(snapSpec, -1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:396 | eligible.put(spec.name(), range); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:406 | intervals.put(name, new int[]{passIndex, passIndex}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:2275 | halfResPool.put(key, scratch); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackBilateralUpsampler.java:970 | layouts.put(i, descriptorSetLayout); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackBilateralUpsampler.java:1068 | pipelinesByModeFormat.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackBilateralUpsampler.java:1152 | fusedPipelinesByFormatPair.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackBilateralUpsampler.java:1245 | fused3PipelinesByFormats.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCustomImages.java:318 | bySamplerName.put(spec.samplerName(), owned); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCustomImages.java:321 | byImageName.put(spec.name(), owned); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackDescriptorManager.java:695 | programs.put(programKey, program); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameCorrespondence.java:105 | PENDING.put(frameId, mask); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:167 | kindByBinding.put(binding, kind); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:191 | nameByBinding.put(binding, resolved); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:194 | imageTypeByBinding.put(binding, declaredType); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:816 | programs.put(spec.programName(), info); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:867 | programs.put(key, info); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:892 | programs.put(key, info); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1138 | map.put(passKey(pass.name()), pass.mipmappedInputs()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1140 | map.put(computeKey(pass.name()), pass.mipmappedInputs()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1155 | map.put(key, declared); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1162 | map.put(key, kept); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1166 | map.put(key, declared); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1173 | map.put(key, kept); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1251 | names.put(binding.binding(), binding.name()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1261 | types.put(binding.binding(), binding.declaredType()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1272 | shadow.put(binding.binding(), Boolean.TRUE); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:1302 | programs.put(key, info); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:2876 | scratch.put(programName, nonTerrainPipeline(programName, targets)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:2879 | cache.put(shapeKey, handles); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:3008 | nonTerrainPipelines.put(programName, byShape); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:3010 | byShape.put(shapeKey, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:3224 | terrainPipelines.put(key, byShape); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:3226 | byShape.put(shapeKey, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:3844 | pureBranchTarget.put(currentBlock, fragWords[i + 1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:3990 | earlyZDepthTargetCache.put(key, earlyZDepthTarget); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4118 | fullscreenPipelines.put(key, fsByShape); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4120 | fsByShape.put(fsKey, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4253 | fullscreenPipelines.put(key, fsByShape); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4255 | fsByShape.put(fsKey, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4727 | graphTransitionPlans.put(programKey, ops); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4881 | descriptorSetBind1.put(0, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:4948 | descriptorSetBind1.put(0, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:5021 | descriptorSetBind1.put(0, variant.set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:5063 | descriptorSetBind1.put(0, graphSet); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:5955 | windowAttributeCache.put(programName, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:5989 | windowUniformOffsets.put(field.name(), field.offsetBytes()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6354 | descriptorSetBind2.put(0, set0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6355 | descriptorSetBind2.put(1, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6360 | descriptorSetBind1.put(0, set); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6371 | descriptorSetBind1.put(0, set0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6384 | windowPushBuf.putInt(0, drawIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:402 | next.put(ownedKey, new RetainedEntry(ownedKey, e.getValue())); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:674 | setLayouts.put(i, this.setLayout); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:855 | frameDedup.put(pj.key, prepared); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:877 | pushBuf.put(0, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:881 | pushBuf.put(0, BATCH_MODE_BIT \| actualJobs); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:887 | pushBuf.put(0, j); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:926 | preparedShadow.put(inputId, draw); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:928 | preparedMain.put(inputId, draw); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:990 | attrHashCache.put(attrs, attrHash); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:1029 | frameDedup.put(retained.ownedKey(), retained.draw()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:1073 | pendingByKey.put(key, jobIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1569 | vboRefBuf.put(0, vb); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1570 | vboOffsetBuf.put(0, off); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:217 | layouts.put(p, descriptorSetLayout); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:302 | linearFilterByFormat.put(vkFormat, supported); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:457 | pipelinesByFormat.put(vkFormat, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackPipelineFactory.java:484 | shaderModules.put(key, handle.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackPipelineFactory.java:571 | detailsByLocation.put(detail.location(), detail); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackPipelineFactory.java:742 | pipelines.put(request.cacheKey(), handle.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackPipelineFactory.java:825 | pipelines.put(cacheKey, handle.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:390 | attrHashCache.put(attributes, attrHash); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:420 | intraFrame.put(probeKey.snapshot(), entry.hit); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:454 | intraFrame.put(probeKey.snapshot(), entry.hit); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:472 | intraFrame.put(key, entry.hit); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:481 | intraFrame.put(key, new Hit(buffer, offset, vertexCount, false)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:534 | PersistentEntry prev = persistent.put(ownedKey, entry); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:540 | intraFrame.put(ownedKey, entry.hit); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:562 | PersistentEntry prev = persistent.put(u.ownedKey(), entry); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackSsboArena.java:55 | bufferObjects.forEach((index, info) -> declared.put(index, info)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackSsboArena.java:75 | buffers.put(entry.getKey(), create(entry.getValue(), viewWidth, viewHeight)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackSsboArena.java:140 | buffers.put(index, scratch); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackTextures.java:400 | target.put(entry.getKey(), uploadPng(png)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackTextures.java:402 | target.put(entry.getKey(), uploadRaw(entry.getKey(), raw)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackTextures.java:583 | storagePlaceholders.put(shape, created); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackTextures.java:607 | typedFallbacks.put(shape, created); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/SpirvReflection.java:471 | structDecorations.put(target, decoration); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/SpirvReflection.java:995 | structDecorations.put(target, decoration); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/GlsmPackState.java:103 | PER_FRAME_LAYOUT.put(member.getKey(), new int[] {offset, layout[1]}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:663 | uniformBlockRenames.put(glName(d.name), "facet_u_" + d.name); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:701 | uniformDefaults.put(glName(d.name), constantInitializer(d)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:934 | uniformBlockRenames.put(glName(d.name), "facet_u_" + d.name); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:988 | uniformDefaults.put(glName(d.name), constantInitializer(d)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1295 | vertexAttributes.put(d.name, d); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1308 | attributeLocationByName.put(d.name, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1344 | attributeLocationByName.put(d.name, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1359 | vertexVaryings.put(d.name, d); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1383 | vertexVaryings.put(d.name, synthesized); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1387 | fragmentVaryings.put(d.name, d); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1533 | varyingExplicitByName.put(d.name, explicit); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1543 | varyingLocationByName.put(d.name, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1738 | geometryIns.put(d.name, d); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1740 | geometryOuts.put(d.name, d); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1971 | uniforms.put(d.name, new Declaration(seen.qualifier, seen.type, seen.name, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:1979 | uniforms.put(d.name, new Declaration(seen.qualifier, seen.type, seen.name, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:2843 | this.functionLike.put(name, replacement); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:2845 | this.objectLike.put(name, replacement); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:3901 | flatNameByMember.put(member.name(), flat); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java:93 | Long previous = stagingAddresses.put(offset, addr); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java:94 | stagingSegments.put(offset, segment); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1903 | watchedBySlot.put(i, new int[]{desc.sectionX(), desc.sectionY(), desc.sectionZ()}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2653 | regionWrites.put(0, bufferWrite(stack, regionSet, 0, cullRegionRecords[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2655 | regionWrites.put(1, bufferWrite(stack, regionSet, 1, cullSurvivors[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2657 | regionWrites.put(2, bufferWrite(stack, regionSet, 2, cullDispatchArgs[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2666 | regionPush.putFloat(frustum.coefficient(plane, component)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2690 | stageWrites.put(0, bufferWrite(stack, stageSet, 0, frameDescs[slot].buffer(), DESC_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2691 | stageWrites.put(1, bufferWrite(stack, stageSet, 1, commands, CULL_COMMAND_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2692 | stageWrites.put(2, bufferWrite(stack, stageSet, 2, counters, COUNTER_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2695 | stageWrites.put(4, bufferWrite(stack, stageSet, 4, frameRanges[slot].buffer(), RANGES_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2696 | stageWrites.put(5, uniformBufferWrite(stack, stageSet, 5, cullHiZParams[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2698 | stageWrites.put(6, bufferWrite(stack, stageSet, 6, visibleBits, SECTION_BITS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2699 | stageWrites.put(7, bufferWrite(stack, stageSet, 7, cullFaceCounts[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2701 | stageWrites.put(8, bufferWrite(stack, stageSet, 8, cullVisMask[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2703 | stageWrites.put(9, bufferWrite(stack, stageSet, 9, cullRegionRecords[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2705 | stageWrites.put(10, bufferWrite(stack, stageSet, 10, cullSurvivors[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2718 | stagePush.putFloat(frustum.coefficient(plane, component)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3011 | writes.put(0, bufferWrite(stack, set, 0, frameDescs[slot].buffer(), DESC_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3012 | writes.put(1, bufferWrite(stack, set, 1, commands, CULL_COMMAND_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3013 | writes.put(2, bufferWrite(stack, set, 2, counters, COUNTER_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3016 | writes.put(4, bufferWrite(stack, set, 4, frameRanges[slot].buffer(), RANGES_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3017 | writes.put(5, uniformBufferWrite(stack, set, 5, cullHiZParams[slot].buffer(), HIZ_PARAMS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3018 | writes.put(6, bufferWrite(stack, set, 6, visibleBits, SECTION_BITS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3019 | writes.put(7, bufferWrite(stack, set, 7, cullFaceCounts[slot].buffer(), FACE_COUNTS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3020 | writes.put(8, bufferWrite(stack, set, 8, cullVisMask[slot].buffer(), SECTION_BITS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3022 | writes.put(9, bufferWrite(stack, set, 9, cullRegionRecords[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3036 | push.putFloat(frustum.coefficient(plane, component)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3057 | boxWrites.put(1, uniformBufferWrite(stack, boxSet, 1, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3059 | boxWrites.put(2, bufferWrite(stack, boxSet, 2, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3061 | boxWrites.put(3, bufferWrite(stack, boxSet, 3, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3072 | boxPush.putInt(0, boxCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3229 | writes.put(0, bufferWrite(stack, set, 0, frameDescs[slot].buffer(), DESC_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3230 | writes.put(1, bufferWrite(stack, set, 1, commands, SHADOW_CULL_COMMAND_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3231 | writes.put(2, bufferWrite(stack, set, 2, counters, COUNTER_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3232 | writes.put(3, uniformBufferWrite(stack, set, 3, shadowCullParams[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3234 | writes.put(4, bufferWrite(stack, set, 4, frameRanges[slot].buffer(), RANGES_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3235 | writes.put(5, bufferWrite(stack, set, 5, shadowCullFaceCounts[slot].buffer(), FACE_COUNTS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3236 | writes.put(6, bufferWrite(stack, set, 6, shadowCullVisMask[slot].buffer(), SECTION_BITS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3238 | writes.put(7, bufferWrite(stack, set, 7, cullRegionRecords[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3487 | writes.put(0, bufferWrite(stack, set, 0, frameDescs[slot].buffer(), DESC_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3488 | writes.put(1, bufferWrite(stack, set, 1, mainCommands, CULL_COMMAND_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3489 | writes.put(2, bufferWrite(stack, set, 2, mainCounters, COUNTER_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3492 | writes.put(4, bufferWrite(stack, set, 4, frameRanges[slot].buffer(), RANGES_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3493 | writes.put(5, uniformBufferWrite(stack, set, 5, cullHiZParams[slot].buffer(), HIZ_PARAMS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3494 | writes.put(6, bufferWrite(stack, set, 6, visibleBits, SECTION_BITS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3495 | writes.put(7, bufferWrite(stack, set, 7, cullFaceCounts[slot].buffer(), FACE_COUNTS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3496 | writes.put(8, bufferWrite(stack, set, 8, cullVisMask[slot].buffer(), SECTION_BITS_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3498 | writes.put(9, bufferWrite(stack, set, 9, cullRegionRecords[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3512 | mainPush.putFloat(frustum.coefficient(plane, component)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3530 | boxWrites.put(1, uniformBufferWrite(stack, boxSet, 1, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3532 | boxWrites.put(2, bufferWrite(stack, boxSet, 2, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3534 | boxWrites.put(3, bufferWrite(stack, boxSet, 3, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3545 | boxPush.putInt(0, boxCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3554 | shadowWrites.put(0, bufferWrite(stack, shadowSet, 0, frameDescs[slot].buffer(), DESC_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3555 | shadowWrites.put(1, bufferWrite(stack, shadowSet, 1, shadowCommands, SHADOW_CULL_COMMAND_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3556 | shadowWrites.put(2, bufferWrite(stack, shadowSet, 2, shadowCounters, COUNTER_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3557 | shadowWrites.put(3, uniformBufferWrite(stack, shadowSet, 3, shadowCullParams[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3559 | shadowWrites.put(4, bufferWrite(stack, shadowSet, 4, frameRanges[slot].buffer(), RANGES_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3560 | shadowWrites.put(5, bufferWrite(stack, shadowSet, 5, shadowCullFaceCounts[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3562 | shadowWrites.put(6, bufferWrite(stack, shadowSet, 6, shadowCullVisMask[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3565 | shadowWrites.put(7, bufferWrite(stack, shadowSet, 7, cullRegionRecords[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3672 | watchedSlots.put(i, desc); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3978 | spdPush.putInt(0, width).putInt(4, height).putInt(8, spdLevels); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4003 | continuePush.putInt(0, srcW).putInt(4, srcH).putInt(8, stepLevels); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4021 | push.putInt(0, level); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4070 | push.putInt(0, level); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4682 | layouts.put(i, setLayout); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4842 | floats.put(viewProj, 0, 16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:5002 | shaderModules.put(key, module); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:5179 | pipelines.put(key, pipeline); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:5359 | layouts.put(i, layout); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:5418 | buffer.put(i, writes.get(i)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/OcclusionCullManager.java:173 | boxIndex.put(key, idx); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/OcclusionCullManager.java:190 | boxIndex.put(movedKey, idx); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/OcclusionCullManager.java:444 | sectionOccludedStreak.put(key, (byte) (prev + 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/RegionArena.java:279 | largeTakes.put(start, new int[]{run[0], taken}); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/RegionSlotAllocator.java:164 | blocksByRegion.put(key, block); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/RegionSlotAllocator.java:165 | blocksByIndex.put(index, block); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/RegionSlotAllocator.java:247 | blocksByIndex.put(OVERFLOW_BLOCK_INDEX, overflowBlock); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/SlabRegion.java:165 | freeRuns.put(offset, size); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:1216 | Resident previous = sections.put(key, resident); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainWorld.java:59 | blockEntities.put(blockKey(blockX, blockY, blockZ), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane4/Lane4LodFrontend.java:936 | fbPush.put(mvp, 0, 16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane4/Lane4LodFrontend.java:1205 | layouts.put(i, setLayout); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:318 | STRINGS.put(Integer.valueOf(pname), bytes); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:319 | STRING_ADDRESSES.put(Integer.valueOf(pname), Long.valueOf(address)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4308 | params.put(params.position(), 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4322 | values.put(values.position(), 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4335 | values.put(values.position(), 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4348 | length.put(length.position(), 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4351 | name.put(name.position(), (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4363 | length.put(length.position(), 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4366 | name.put(name.position(), (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java:801 | UNROUTED_IDS.put(key, Integer.valueOf(id)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java:828 | SURFACE_NOOP_IDS.put(key, Integer.valueOf(id)); |
| forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java:399 | BIOME_CATEGORY_CACHE.put(biome, cachedCategory); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/FacetLodDriver.java:162 | dirtyL1Debounce.put(l1Key, System.currentTimeMillis() + EDIT_DEBOUNCE_MS); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/FacetLodDriver.java:176 | dirtyL1Debounce.put(l1Key, System.currentTimeMillis() + EDIT_DEBOUNCE_MS); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/FacetLodDriver.java:785 | diskProbeNegativeUntil.put(tileKey, nowMillis + DISK_PROBE_NEGATIVE_TTL_MS); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/LodBuildScheduler.java:143 | latestSubmitSeq.put(tileKey, seq); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/LodMcaDecoder.java:100 | REGION_INDEX.put(mca, new RegionIndex(mtime, length, table)); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/LodPalette.java:162 | stateToId.put(state, AIR_ID); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/LodPalette.java:172 | stateToId.put(state, AIR_ID); |
| forge122/src/main/java/org/soutalab/facet/forge/lod/LodPalette.java:216 | stateToId.put(state, id); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemAdapterRegistry.java:131 | BY_MODEL_NAME.put(modelName, new Adapter(modelName, partFields)); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemAdapterRegistry.java:132 | MODEL_NAME_BY_ENTITY.put(entityClass, modelName); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemAdapterRegistry.java:180 | out.put(e.getKey(), renderer); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemRenderRuntime.java:98 | STATES.put(entity, entry); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemRenderRuntime.java:136 | weak.put(e.getKey(), new WeakReference<>(e.getValue())); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/ForgeCitItemView.java:39 | enchantments.put(id, e.getValue()); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/ForgeCitItemView.java:54 | out.put(key, flatten(compound.getTag(key))); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/RandomEntitiesRuntime.java:121 | ASSET_CACHE.put(baseAssetPath, asset); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/RandomEntitiesRuntime.java:140 | TEXTURE_CACHE.put(cacheKey, resolved); |
| forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/RandomEntitiesRuntime.java:185 | EXTRA_INFO.put(entityId, created); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/FacetMixinPlugin.java:216 | Launch.blackboard.put(PatchLedger.SKIPPED_BLACKBOARD_KEY, ledger.skipped()); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/RenderItemMixin.java:239 | this.facet$untintedItemMeshes.put(model, plan); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/RenderItemMixin.java:546 | this.facet$tintedModels.put(model, Boolean.valueOf(found)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/RenderManagerEntityIdMixin.java:134 | facet$idMemoByClass.put(entity.getClass(), resolved); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:171 | facet$emptyUploads.put(key, Integer.valueOf(count)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:197 | facet$particleRepackCache.put(format, computed == null ? facet$NO_REPACK : computed); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:338 | facet$unmappedShapes.put(key, Integer.valueOf(seen == null ? 1 : seen.intValue() + 1)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:499 | facet$refusalsByFormat.put(key, Integer.valueOf(had.intValue() + 1)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:501 | facet$refusalsByFormat.put(key, Integer.valueOf(1)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:723 | facet$formatIds.put(format, Integer.valueOf(id)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/features/render/tileentity/TileEntityRenderDispatcherMixin.java:148 | .put(meta, resolved); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsAssets.java:96 | images.put(id, image); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsExpression.java:49 | for (int i = 0; i < arguments.size(); i++) locals.put(function.parameters.get(i), arguments.get(i)); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsScreen.java:118 | fonts.put(id, new ClsFont(sheet)); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsScreen.java:243 | if (equals > 0) translations.put(line.substring(0, equals).strip(), line.substring(equals + 1)); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsScreen.java:264 | functions.put(match.group(1), new ClsExpression.Function(List.copyOf(params), expression(entry.getValue()))); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsScreen.java:276 | result.put(entry.getKey(), expression(entry.getValue())); |
| forge122/src/main/java/org/soutalab/facet/forge/splash/cls/ClsScreen.java:439 | env.put(entry.getKey(), value(entry.getValue(), env)); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/AnimatedTextureActivity.java:64 | sections.put(sectionKey, stored); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/AtlasSpriteIndex.java:42 | indices.put(sprite, index); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/AtlasSpriteIndex.java:221 | cells.put(sprite, packed); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/BuildFailureSurface.java:72 | types.put(type, record); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/CtmAtlas.java:221 | tiles.put(tile, new TerrainCtm.Tile(sprites.indexFor(sprite), |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:631 | dirtySinceFrame.put(k, frameCounter); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:1014 | dirtySinceFrame.put(k, frameCounter); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2238 | tileEntitiesBySection.put(k, bucket); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2621 | lightFingerprints.put(k, current); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2805 | lightFingerprints.put(k, ForgeSectionScanner.lastFillFingerprint()); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2811 | pendingRawFingerprints.put(k, rawFpBox); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2847 | pending.put(k, future); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2848 | pendingSinceMillis.put(k, System.currentTimeMillis()); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:2849 | pendingBuildGenerations.put(k, faceDataGeneration); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:3149 | lightFingerprints.put(k, rawFpBox[0]); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:3243 | starvedUntil.put(k, frameCounter + 30L); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:3274 | starvedUntil.put(farKey, frameCounter + SLAB_EVICTED_COOLDOWN_FRAMES); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:3282 | starvedUntil.put(refusedKeysScratch[i], |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:330 | seen.put(air, Boolean.TRUE); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:333 | if (seen.put(state, Boolean.TRUE) == null) { |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:345 | ids.put(states.get(id), id); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:897 | dynamicByBlock.put(block, dynamic); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:1338 | poolQuadFormatSignatures.put(format, signature); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:1359 | poolQuadCensusSamples.put(key, "rect=" + rect + " hasUv=" + hasUv |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:1524 | t.liquidGroups.put(material, group); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:1554 | t.sameBlockGroups.put(block, group); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:2338 | if (instances.put(quad, Boolean.TRUE) != null) { |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:3042 | CCL_HANDLED.put(type, Boolean.valueOf(handled)); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:3163 | tintSlots.put(Integer.valueOf(hue), slot); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java:3430 | dynamicTintSets.put(stateId, merged); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/RawSectionCache.java:138 | ClonedSectionSlice previous = sections.put(key, slice); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/RawSectionCache.java:150 | ClonedColumnSlice previous = columns.put(key, slice); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/SectionMesher.java:221 | counts.put(pathCensusStates[i], new long[]{pathCensusAxis[i], pathCensusGeneral[i]}); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/WorldSectionSnapshot.java:491 | extraTints.put(tintKey(index, tintIndex), tint); |
| forge122/src/main/java/org/soutalab/facet/forge/ui/FacetShaderPackScreen.java:221 | () -> pending.put(bool.optionId, Boolean.toString(!on))); |
| forge122/src/main/java/org/soutalab/facet/forge/ui/FacetShaderPackScreen.java:237 | pending.put(str.optionId, range.get().nextValue(current)); |
| forge122/src/main/java/org/soutalab/facet/forge/ui/FacetShaderPackScreen.java:244 | pending.put(str.optionId, allowed.get((index + 1) % allowed.size())); |
| forge122/src/main/java/org/soutalab/facet/impl/FacetAtlasLoader.java:97 | PENDING.put(sprite, POOL.submit(() -> { |
| forge122/src/main/java/org/soutalab/facet/impl/FacetAtlasLoader.java:226 | FAILURES.put(sprite, new Failure(resourceLocation, runtimeException.getMessage(), false)); |
| forge122/src/main/java/org/soutalab/facet/impl/FacetAtlasLoader.java:229 | FAILURES.put(sprite, new Failure(resourceLocation, null, true)); |
| forge122/src/main/java/org/soutalab/facet/impl/compat/littletiles/LittleTilesTokens.java:53 | TOKENS.put(origin, token); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:116 | CHAR_INDEX_CACHES.put(table, cache); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1516 | REFUSALS.put(key, Integer.valueOf(1)); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1520 | REFUSALS.put(key, Integer.valueOf(seen.intValue() + 1)); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetTextLayoutCache.java:114 | widths.put(text, value); |
| forge122/src/main/java/org/soutalab/facet/impl/render/FacetRenderSettings.java:121 | rules.put(entry.getKey(), |
| forge122/src/main/java/org/soutalab/facet/impl/render/FacetRenderSettings.java:136 | rates.put(Integer.parseInt(entry.getKey().trim()), entry.getValue()); |
| forge122/src/main/java/org/soutalab/facet/impl/render/entity/EntityBearingChunks.java:52 | INDEX.put(world, chunks); |
| forge122/src/main/java/org/soutalab/facet/impl/render/entity/EntityMembershipEpoch.java:47 | epochs.put(world, Long.valueOf(epoch)); |
| forge122/src/main/java/org/soutalab/facet/impl/render/entity/EntityShadowBatch.java:171 | this.lightCache.put(key, light); |
| forge122/src/main/java/org/soutalab/facet/impl/render/entity/FacetRenderDistanceTable.java:66 | this.rules.put(entry.getKey(), new Rule(sanitize(entry.getValue().maxDistanceBlocks()), |
| forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleSpawnBudget.java:68 | this.rates.put(entry.getKey(), clamp(entry.getValue())); |
| forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleSpawnBudget.java:91 | carry.put(particleId, next - 1.0); |
| forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleSpawnBudget.java:96 | carry.put(particleId, next); |
| forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleSpawnBudget.java:132 | copy.put(entry.getKey(), entry.getValue().clone()); |
| forge122/src/main/java/org/soutalab/facet/impl/render/producer/SignTextCache.java:58 | SPLIT.put(key, lines); |
| forge122/src/main/java/org/soutalab/facet/impl/render/producer/SignTextCache.java:79 | FORMATTED.put(component, text); |

### E1. All `memPut*` hits

422 hits (incl. definitions). §B covers every computed-offset cluster; fixed-offset scalar writes to LWJGL `out`/`params` stack buffers are caller-owned (B-18).

| site | line |
|---|---|
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:100 | org.lwjgl.system.MemoryUtil.memPutInt(params, value[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:354 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutLong(params, 0L); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:29 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:30 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutShort; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:89 | memPutInt(dstAddr + offset, first ? a : d); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:90 | memPutInt(dstAddr + offset + 4, first ? b : a); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:91 | memPutInt(dstAddr + offset + 8, first ? c : b); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:92 | memPutInt(dstAddr + offset + 12, first ? a : d); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:93 | memPutInt(dstAddr + offset + 16, first ? c : b); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:94 | memPutInt(dstAddr + offset + 20, first ? d : c); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:98 | memPutShort(dstAddr + offset, first ? a : d); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:99 | memPutShort(dstAddr + offset + 2, first ? b : a); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:100 | memPutShort(dstAddr + offset + 4, first ? c : b); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:101 | memPutShort(dstAddr + offset + 6, first ? a : d); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:102 | memPutShort(dstAddr + offset + 8, first ? c : b); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:103 | memPutShort(dstAddr + offset + 10, first ? d : c); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:368 | memPutShort(dstAddr + i * 2L, (short) value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:370 | memPutInt(dstAddr + i * 4L, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1305 | MemoryUtil.memPutInt(c[2], org.soutalab.facet.vulkan.NativeTextureEnvironment |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1705 | MemoryUtil.memPutByte(log + i, bytes[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1974 | MemoryUtil.memPutFloat(out + (long) i * 4L, env.colorComponent(i)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1977 | MemoryUtil.memPutFloat(out, env.activeParameter(target, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2035 | MemoryUtil.memPutLong(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2037 | MemoryUtil.memPutInt(out, (int) value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2343 | MemoryUtil.memPutLong(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2345 | MemoryUtil.memPutInt(out, (int) value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2376 | MemoryUtil.memPutInt(out, shaderProgramQueryAnswer(object, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2388 | MemoryUtil.memPutInt(out, framebufferAttachmentAnswer(named, framebufferOrTarget, attachment, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2458 | MemoryUtil.memPutDouble(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2460 | MemoryUtil.memPutFloat(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2471 | MemoryUtil.memPutLong(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2479 | MemoryUtil.memPutInt(out, vertexAttribAnswer(index, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3658 | MemoryUtil.memPutInt(out + (long) i * 4L, name); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3920 | MemoryUtil.memPutInt(c[3], framebufferAttachmentAnswer( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3933 | MemoryUtil.memPutFloat(c[3], value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3935 | MemoryUtil.memPutInt(c[3], value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3948 | MemoryUtil.memPutInt(out, GLSMPrograms.glGetProgrami(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3951 | MemoryUtil.memPutInt(out, GLSMPrograms.glGetShaderi(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3957 | MemoryUtil.memPutInt(out, GLSMFramebuffer.glGetFramebufferParameteri(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3960 | MemoryUtil.memPutInt(out, GLSMFramebuffer.glGetNamedFramebufferParameteri(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3963 | MemoryUtil.memPutInt(out, bufferParameterAnswer(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3972 | MemoryUtil.memPutInt(out, GLSMTextures.glGetTexParameteri(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3975 | MemoryUtil.memPutFloat(out, GLSMTextures.glGetTexParameterf(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3980 | for (int i = 0; i < 4; i++) MemoryUtil.memPutInt(out + 4L * i, v[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3982 | MemoryUtil.memPutInt(out, GLSMTextures.glGetSamplerParameteri(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3988 | for (int i = 0; i < 4; i++) MemoryUtil.memPutFloat(out + 4L * i, v[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3990 | MemoryUtil.memPutFloat(out, GLSMTextures.glGetSamplerParameterf(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3994 | MemoryUtil.memPutInt(out, GLSMQueries.glGetQueryObjecti(obj, pname)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4016 | MemoryUtil.memPutInt(out, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4076 | MemoryUtil.memPutInt(lengthPtr, written); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4182 | MemoryUtil.memPutLong(out, size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4184 | MemoryUtil.memPutInt(out, size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4188 | MemoryUtil.memPutInt(out, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4205 | MemoryUtil.memPutFloat(out + (long) i * 4L, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4209 | MemoryUtil.memPutFloat(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4211 | MemoryUtil.memPutInt(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4482 | MemoryUtil.memPutInt(out, org.soutalab.facet.vulkan.GlDeviceLimits.maxViewportWidth()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4483 | MemoryUtil.memPutInt(out + 4, org.soutalab.facet.vulkan.GlDeviceLimits.maxViewportHeight()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4487 | MemoryUtil.memPutInt(out, FramebufferViewportState.current().x()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4488 | MemoryUtil.memPutInt(out + 4, FramebufferViewportState.current().y()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4489 | MemoryUtil.memPutInt(out + 8, FramebufferViewportState.current().width()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4490 | MemoryUtil.memPutInt(out + 12, FramebufferViewportState.current().height()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4495 | MemoryUtil.memPutInt(out + (long) i * 4L, (mask >>> i) & 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4500 | MemoryUtil.memPutInt(out, NativeRasterState.current().scissorX()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4501 | MemoryUtil.memPutInt(out + 4, NativeRasterState.current().scissorY()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4502 | MemoryUtil.memPutInt(out + 8, NativeRasterState.current().scissorWidth()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4503 | MemoryUtil.memPutInt(out + 12, NativeRasterState.current().scissorHeight()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4526 | MemoryUtil.memPutInt(out, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4531 | MemoryUtil.memPutLong(out, 0L); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4857 | MemoryUtil.memPutDouble(out + (long) index * 8L, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4859 | MemoryUtil.memPutFloat(out + (long) index * 4L, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4911 | MemoryUtil.memPutByte(out + i, (byte) (((mask >>> i) & 1) != 0 ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4920 | MemoryUtil.memPutByte(out, (byte) (mask ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4925 | MemoryUtil.memPutByte(out, (byte) 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4929 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0BE2) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4932 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0B90) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4935 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0B71) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4938 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0C11) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4941 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x8037) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4944 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0B44) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4947 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0B50) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4950 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0B60) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4953 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0BC0) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4956 | MemoryUtil.memPutByte(out, (byte) (sharedEnabled(0x0DE1) ? 1 : 0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4961 | MemoryUtil.memPutByte(out, (byte) 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:15 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:16 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:17 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:55 | memPutFloat(rowPtr, colMajor[off + row]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:56 | memPutFloat(rowPtr + 4, colMajor[off + 4 + row]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:57 | memPutFloat(rowPtr + 8, colMajor[off + 8 + row]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:58 | memPutFloat(rowPtr + 12, colMajor[off + 12 + row]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:63 | memPutInt(ptr + OFFSET_COLOR, colorABGR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:64 | memPutInt(ptr + OFFSET_OVERLAY, overlayABGR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:65 | memPutLong(ptr + OFFSET_ENTITY, entityInfo); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:69 | memPutFloat(ptr, packedLight & 0xFFFF); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/InstancedAttribs.java:70 | memPutFloat(ptr + 4, (packedLight >>> 16) & 0xFFFF); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:15 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:16 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:46 | memPutFloat(ptr + OFFSET_CENTER_HALF, cx); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:47 | memPutFloat(ptr + OFFSET_CENTER_HALF + 4, cy); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:48 | memPutFloat(ptr + OFFSET_CENTER_HALF + 8, cz); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:49 | memPutFloat(ptr + OFFSET_CENTER_HALF + 12, half); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:50 | memPutFloat(ptr + OFFSET_UV, u0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:51 | memPutFloat(ptr + OFFSET_UV + 4, v0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:52 | memPutFloat(ptr + OFFSET_UV + 8, u1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:53 | memPutFloat(ptr + OFFSET_UV + 12, v1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleInstancedAttribs.java:54 | memPutInt(ptr + OFFSET_COLOR, colorABGR); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:26 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:27 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:102 | memPutFloat(ptr + OFFSET_OFFSET, offsetX(a, b, rotX, rotYZ)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:103 | memPutFloat(ptr + OFFSET_OFFSET + 4, offsetY(b, rotXZ)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:104 | memPutFloat(ptr + OFFSET_OFFSET + 8, offsetZ(a, b, rotZ, rotXY)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:105 | memPutFloat(ptr + OFFSET_CORNER, (a + 1.0f) * 0.5f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:106 | memPutFloat(ptr + OFFSET_CORNER + 4, (b + 1.0f) * 0.5f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:107 | memPutInt(ptr + OFFSET_TANGENT, tangent); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:22 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutAddress; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:23 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutDouble; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:24 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:25 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:442 | memPutAddress(ret, __result ? 1L : 0L); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:446 | memPutAddress(ret, __result & 0xFFL); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:450 | memPutAddress(ret, __result & 0xFFFFL); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:454 | memPutAddress(ret, __result & 0xFFFF_FFFFL); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:458 | memPutLong(ret, __result); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:462 | memPutAddress(ret, __result); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:466 | memPutFloat(ret, __result); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/APIUtil.java:470 | memPutDouble(ret, __result); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:26 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutAddress; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:27 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutByte; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:28 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutDouble; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:29 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:30 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:31 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:32 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutShort; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:435 | memPutByte(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:482 | memPutShort(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:529 | memPutInt(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:576 | memPutLong(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:623 | memPutFloat(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:670 | memPutDouble(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:717 | memPutAddress(a, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:751 | memPutAddress(a, value.address()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:787 | memPutAddress(a, memAddress(value)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:232 | org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memPutByte(target + Integer.toUnsignedLong(offset), (byte) value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:250 | org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memPutShort(target + Integer.toUnsignedLong(offset), (short) value) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:639 | public static void memPutAddress(long ptr, long value) { MemoryUtil.memPutAddress(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:640 | public static void memPutByte(long ptr, byte value) { MemoryUtil.memPutByte(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:641 | public static void memPutCLong(long ptr, long value) { MemoryUtil.memPutCLong(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:642 | public static void memPutDouble(long ptr, double value) { MemoryUtil.memPutDouble(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:643 | public static void memPutFloat(long ptr, float value) { MemoryUtil.memPutFloat(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:644 | public static void memPutInt(long ptr, int value) { MemoryUtil.memPutInt(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:645 | public static void memPutLong(long ptr, long value) { MemoryUtil.memPutLong(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:646 | public static void memPutShort(long ptr, short value) { MemoryUtil.memPutShort(ptr, value); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vao/IndexBuffer.java:106 | memPutShort(ptr + k * EBO_DATA_SIZE, (short) (base + QUAD_TRIANGLE_OFFSETS[k])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/VertexFormat.java:168 | memPutFloat(pointer + component * 4L, position[component]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/ColorVertexAttributeWriter.java:21 | memPutInt(pointer, packed); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/LightVertexAttributeWriter.java:21 | memPutInt(pointer, packed); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/NormalVertexAttributeWriter.java:22 | memPutInt(pointer, data[index \| NORMAL_INDEX]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/NormalVertexAttributeWriter.java:37 | memPutInt(pointer, repacked); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/NormalVertexAttributeWriter.java:47 | memPutInt(pointer, tessellator.getPackedNormal()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/PositionVertexAttributeWriter.java:24 | memPutInt(pointer + component * 4L, data[index + component]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/PositionVertexAttributeWriter.java:35 | memPutFloat(pointer, v.x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/PositionVertexAttributeWriter.java:36 | memPutFloat(pointer + 4, v.y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/PositionVertexAttributeWriter.java:37 | memPutFloat(pointer + 8, v.z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/TextureVertexAttributeWriter.java:24 | memPutInt(pointer, u); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/TextureVertexAttributeWriter.java:25 | memPutInt(pointer + 4, v); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/TextureVertexAttributeWriter.java:31 | memPutFloat(pointer, (float) tessellator.getLastTextureU()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vertex/writers/TextureVertexAttributeWriter.java:32 | memPutFloat(pointer + 4, (float) tessellator.getLastTextureV()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:204 | public static void memPutByte(long address, byte value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:205 | MemoryUtil.memPutByte(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:212 | public static void memPutShort(long address, short value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:213 | MemoryUtil.memPutShortUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:220 | public static void memPutInt(long address, int value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:221 | MemoryUtil.memPutIntUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:228 | public static void memPutLong(long address, long value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:229 | MemoryUtil.memPutLongUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:236 | public static void memPutFloat(long address, float value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:237 | MemoryUtil.memPutFloatUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:244 | public static void memPutDouble(long address, double value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:245 | MemoryUtil.memPutDoubleUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:252 | public static void memPutCLong(long address, long value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:253 | MemoryUtil.memPutCLongUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:260 | public static void memPutAddress(long address, long value) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:261 | MemoryUtil.memPutAddressUnaligned(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/CommandBuffer.java:42 | memPutInt(writePointer, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/CommandBuffer.java:47 | memPutFloat(writePointer, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/CommandBuffer.java:52 | memPutDouble(writePointer, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawBatchBuilder.java:25 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawBatchBuilder.java:141 | memPutInt(dstBase + i * 4L, memGetInt(srcIdxAddr + i * 4L) + vertexBase); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:25 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:26 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:240 | * one or two {@code memPut} calls per vertex instead of a JNI-ish {@code memCopy} |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:247 | memPutInt(dst, memGetInt(src)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:253 | memPutLong(dst, memGetLong(src)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:259 | memPutLong(dst, memGetLong(src)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:260 | memPutInt(dst + 8, memGetInt(src + 8)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:266 | memPutLong(dst, memGetLong(src)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:267 | memPutLong(dst + 8, memGetLong(src + 8)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/LineQuads.java:22 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/LineQuads.java:173 | memPutFloat(out, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/LineQuads.java:174 | memPutFloat(out + 4, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/LineQuads.java:175 | memPutFloat(out + 8, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorEntityIds.java:16 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorEntityIds.java:87 | memPutLong(dst + (long) vertex * stride, ids); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:48 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutFloat; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:49 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:50 | import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:591 | memPutFloat(extended, 0.5f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:592 | memPutFloat(extended + 4, 0.5f); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:593 | memPutInt(extended + 8, 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:599 | memPutLong(dst + (long) vertex * combinedStride + idOffset, 0L); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontBatch.java:649 | org.lwjgl.system.MemoryUtil.memPutFloat(uv, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontBatch.java:651 | org.lwjgl.system.MemoryUtil.memPutFloat(uv + 4L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/HighlightProbe.java:93 | org.lwjgl.system.MemoryUtil.memPutInt(base + ((long) vertex * stride) + 12, 0xFFFF00FF); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/InstanceDataStore.java:711 | MemoryUtil.memPutFloat(target + ARRAY_INDEX_OFFSET, Float.intBitsToFloat(arrayIndex)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/InstanceDataStore.java:714 | MemoryUtil.memPutFloat(target + LIGHTMAP_INDEX_OFFSET, Float.intBitsToFloat(lightmapArrayIndex)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:9 | import static org.lwjgl.system.MemoryUtil.memPutInt; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1387 | MemoryUtil.memPutInt(to + i, swapRedBlue(bgraWord)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1433 | MemoryUtil.memPutInt(to + x * 4L, nativeLittle ? rgba : Integer.reverseBytes(rgba)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1445 | // memPutInt away from the same pixels. Measured: with 0x1401 only, leg shot-test's gameScreenshotMean was |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1509 | org.lwjgl.system.MemoryUtil.memPutInt(dst + (long) i * 4L, pixels[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1518 | org.lwjgl.system.MemoryUtil.memPutByte(dst, (byte) p); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1519 | org.lwjgl.system.MemoryUtil.memPutByte(dst + 1, (byte) (p >>> 8)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1520 | org.lwjgl.system.MemoryUtil.memPutByte(dst + 2, (byte) (p >>> 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1522 | org.lwjgl.system.MemoryUtil.memPutByte(dst, (byte) (p >>> 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1523 | org.lwjgl.system.MemoryUtil.memPutByte(dst + 1, (byte) (p >>> 8)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1524 | org.lwjgl.system.MemoryUtil.memPutByte(dst + 2, (byte) p); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1526 | org.lwjgl.system.MemoryUtil.memPutByte(dst + 3, (byte) (p >>> 24)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1720 | org.lwjgl.system.MemoryUtil.memPutInt(dst + (long) i * 4L, word); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1869 | org.lwjgl.system.MemoryUtil.memPutInt(dst + (long) i * 4L, word); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TopologyIndexEmitter.java:259 | MemoryUtil.memPutInt(dstAddress + (long) out * 4L, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:6824 | org.lwjgl.system.MemoryUtil.memPutLong(drawParametersFeatures.address() + 8L, createInfo.pNext()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:6851 | org.lwjgl.system.MemoryUtil.memPutLong(enable.address() + 8L, createInfo.pNext()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:6952 | org.lwjgl.system.MemoryUtil.memPutLong(indirectCountFeatures.address() + 8L, createInfo.pNext()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:6979 | org.lwjgl.system.MemoryUtil.memPutLong(indexingFeatures.address() + 8L, createInfo.pNext()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:6990 | org.lwjgl.system.MemoryUtil.memPutLong(fsrEnable.address() + 8L, createInfo.pNext()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7279 | MemoryUtil.memPutByte(this.stagingMappedAddress + i, (byte) 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:547 | MemoryUtil.memPutFloat(base, x); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:548 | MemoryUtil.memPutFloat(base + 4, y); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:549 | MemoryUtil.memPutFloat(base + 8, z); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:556 | MemoryUtil.memPutFloat(base, u); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:557 | MemoryUtil.memPutFloat(base + 4, v); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:564 | MemoryUtil.memPutByte(base, (byte) red); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:565 | MemoryUtil.memPutByte(base + 1, (byte) green); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:566 | MemoryUtil.memPutByte(base + 2, (byte) blue); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:567 | MemoryUtil.memPutByte(base + 3, (byte) alpha); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:574 | MemoryUtil.memPutByte(base, (byte) ((int) (x * 127.0f))); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:575 | MemoryUtil.memPutByte(base + 1, (byte) ((int) (y * 127.0f))); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:576 | MemoryUtil.memPutByte(base + 2, (byte) ((int) (z * 127.0f))); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:577 | MemoryUtil.memPutByte(base + 3, (byte) 127); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:584 | MemoryUtil.memPutShort(base, (short) blockLight); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:585 | MemoryUtil.memPutShort(base + 2, (short) skyLight); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:591 | MemoryUtil.memPutInt(address, value); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:854 | MemoryUtil.memPutFloat(vertex, m00 * MemoryUtil.memGetFloat(vertex) + tx); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:857 | MemoryUtil.memPutFloat(vertex + 4, m11 * MemoryUtil.memGetFloat(vertex + 4) + ty); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:860 | MemoryUtil.memPutFloat(vertex + 8, m22 * MemoryUtil.memGetFloat(vertex + 8) + tz); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:869 | MemoryUtil.memPutFloat(vertex, (m00 * x) + (m01 * y) + (m02 * z) + tx); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:870 | MemoryUtil.memPutFloat(vertex + 4, (m10 * x) + (m11 * y) + (m12 * z) + ty); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:871 | MemoryUtil.memPutFloat(vertex + 8, (m20 * x) + (m21 * y) + (m22 * z) + tz); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5209 | MemoryUtil.memPutByte(destination + offset, (byte) (colour >> 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5210 | MemoryUtil.memPutByte(destination + offset + 1, (byte) (colour >> 8)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5211 | MemoryUtil.memPutByte(destination + offset + 2, (byte) colour); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5212 | MemoryUtil.memPutByte(destination + offset + 3, (byte) (colour >>> 24)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5225 | MemoryUtil.memPutByte(offset, (byte) r); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5226 | MemoryUtil.memPutByte(offset + 1, (byte) g); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5227 | MemoryUtil.memPutByte(offset + 2, (byte) 0x80); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5228 | MemoryUtil.memPutByte(offset + 3, (byte) 0xFF); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5244 | MemoryUtil.memPutByte(offset, (byte) (colour >> 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5245 | MemoryUtil.memPutByte(offset + 1, (byte) (colour >> 8)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5246 | MemoryUtil.memPutByte(offset + 2, (byte) colour); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5247 | MemoryUtil.memPutByte(offset + 3, (byte) (colour >>> 24)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:668 | MemoryUtil.memPutFloat(r + i * 4L, modelView[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:671 | MemoryUtil.memPutFloat(r + 64, combined \|\| colour == null ? 1.0f : colour[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:672 | MemoryUtil.memPutFloat(r + 68, combined \|\| colour == null ? 1.0f : colour[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:673 | MemoryUtil.memPutFloat(r + 72, combined \|\| colour == null ? 1.0f : colour[2]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:674 | MemoryUtil.memPutFloat(r + 76, combined \|\| colour == null \|\| colour.length < 4 ? 1.0f : colour[3]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:675 | MemoryUtil.memPutFloat(r + 80, combined ? combine[0] : 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:676 | MemoryUtil.memPutFloat(r + 84, combined ? combine[1] : 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:677 | MemoryUtil.memPutFloat(r + 88, combined ? combine[2] : 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:678 | MemoryUtil.memPutFloat(r + 92, combined ? combine[3] : 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:681 | MemoryUtil.memPutFloat(r + 96 + i * 4L, affine[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:683 | MemoryUtil.memPutFloat(r + 120, 1.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:685 | MemoryUtil.memPutFloat(r + 120, 0.0f); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:688 | MemoryUtil.memPutFloat(r + 124, alphaRef); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:692 | MemoryUtil.memPutInt(c, indexCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:693 | MemoryUtil.memPutInt(c + 4, 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:694 | MemoryUtil.memPutInt(c + 8, firstIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:695 | MemoryUtil.memPutInt(c + 12, vertexOffset); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:696 | MemoryUtil.memPutInt(c + 16, index); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:712 | else for (int i = 0; i < 20; i++) MemoryUtil.memPutFloat(record + 128 + i * 4L, light[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:713 | MemoryUtil.memPutFloat(record + 208, lightCoord == null ? 0.0f : lightCoord[0]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:714 | MemoryUtil.memPutFloat(record + 212, lightCoord == null ? 0.0f : lightCoord[1]); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:715 | MemoryUtil.memPutInt(record + 224, textureIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:716 | MemoryUtil.memPutInt(record + 228, lightmapIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:717 | MemoryUtil.memPutInt(record + 232, alphaFunction); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:718 | MemoryUtil.memPutInt(record + 236, light == null ? 0 : 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1733 | org.lwjgl.system.MemoryUtil.memPutInt(address + pixel * 4L, r \| (g << 8) \| (b << 16) \| (a << 24)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1747 | org.lwjgl.system.MemoryUtil.memPutInt(address + pixel * 4L, g \| (g << 8) \| (g << 16) \| (a << 24)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1774 | org.lwjgl.system.MemoryUtil.memPutInt(address + (long) pixel * 4L, rgbaWord); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:2137 | org.lwjgl.system.MemoryUtil.memPutInt(addr + ((long) i << 2), abgr); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackDescriptorManager.java:841 | org.lwjgl.system.MemoryUtil.memPutAddress( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackDescriptorManager.java:860 | org.lwjgl.system.MemoryUtil.memPutAddress( |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:176 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, glGenName()); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:200 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, name); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:338 | org.lwjgl.system.MemoryUtil.memPutInt(lengthPtr, written); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:690 | org.lwjgl.system.MemoryUtil.memPutFloat(out, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:692 | org.lwjgl.system.MemoryUtil.memPutInt(out, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:968 | org.lwjgl.system.MemoryUtil.memPutFloat(out + (long) i * 4L, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:974 | org.lwjgl.system.MemoryUtil.memPutFloat(out, directions[index * 3]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:975 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 4L, directions[index * 3 + 1]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:976 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 8L, directions[index * 3 + 2]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:977 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 12L, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:982 | org.lwjgl.system.MemoryUtil.memPutFloat(out, diffuse[index * 3]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:983 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 4L, diffuse[index * 3 + 1]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:984 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 8L, diffuse[index * 3 + 2]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:985 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 12L, 1.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:992 | org.lwjgl.system.MemoryUtil.memPutFloat(out + (long) i * 4L, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:995 | org.lwjgl.system.MemoryUtil.memPutFloat(out + 12L, 1.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1099 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1102 | org.lwjgl.system.MemoryUtil.memPutInt(out + 12L, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1108 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, Math.round(diffuse[index * 3 + i])); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1110 | org.lwjgl.system.MemoryUtil.memPutInt(out + 12L, 1); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1115 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1126 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1148 | org.lwjgl.system.MemoryUtil.memPutFloat(out + (long) i * 4L, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1466 | org.lwjgl.system.MemoryUtil.memPutInt(params, 16384); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1467 | org.lwjgl.system.MemoryUtil.memPutInt(params + 4L, 16384); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1498 | org.lwjgl.system.MemoryUtil.memPutInt(params, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1680 | org.lwjgl.system.MemoryUtil.memPutInt(out, |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1694 | org.lwjgl.system.MemoryUtil.memPutFloat(out + (long) i * 4L, env.colorComponent(i)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1697 | org.lwjgl.system.MemoryUtil.memPutFloat(out, env.activeParameter(target, pname)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3768 | org.lwjgl.system.MemoryUtil.memPutFloat(params, (float) value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3776 | org.lwjgl.system.MemoryUtil.memPutFloat(params, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3784 | org.lwjgl.system.MemoryUtil.memPutDouble(params, 0.0d); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3805 | org.lwjgl.system.MemoryUtil.memPutInt(params, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3811 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3814 | org.lwjgl.system.MemoryUtil.memPutByte(infoLog, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:3921 | org.lwjgl.system.MemoryUtil.memPutInt(params, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4301 | org.lwjgl.system.MemoryUtil.memPutInt(uniformIndices + (long) i * 4L, -1); // GL_INVALID_INDEX |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4315 | org.lwjgl.system.MemoryUtil.memPutInt(params, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4329 | org.lwjgl.system.MemoryUtil.memPutInt(values, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4341 | org.lwjgl.system.MemoryUtil.memPutInt(values, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4377 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4380 | org.lwjgl.system.MemoryUtil.memPutByte(name, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4432 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutInt(params, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4443 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutFloat(params, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4524 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutFloat(params, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4535 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutInt(params, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4586 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutFloat(params, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4597 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutInt(params, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4628 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutFloat(params, 0.0f); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4639 | if (params != 0L) org.lwjgl.system.MemoryUtil.memPutInt(params, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4812 | org.lwjgl.system.MemoryUtil.memPutByte(residences + i, (byte) 1); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5474 | org.lwjgl.system.MemoryUtil.memPutInt(out, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5485 | org.lwjgl.system.MemoryUtil.memPutLong(params + (long) i * 8L, 0L); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5487 | org.lwjgl.system.MemoryUtil.memPutInt(params + (long) i * 4L, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5495 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5498 | org.lwjgl.system.MemoryUtil.memPutByte(name, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5504 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5514 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5520 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5523 | org.lwjgl.system.MemoryUtil.memPutByte(name, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5530 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5533 | org.lwjgl.system.MemoryUtil.memPutInt(binaryFormat, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5539 | org.lwjgl.system.MemoryUtil.memPutInt(range, 127); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5540 | org.lwjgl.system.MemoryUtil.memPutInt(range + 4L, 127); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5543 | org.lwjgl.system.MemoryUtil.memPutInt(precision, 23); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5558 | org.lwjgl.system.MemoryUtil.memPutInt(length, written); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5565 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5568 | org.lwjgl.system.MemoryUtil.memPutByte(source, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5574 | org.lwjgl.system.MemoryUtil.memPutInt(count, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5582 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5585 | org.lwjgl.system.MemoryUtil.memPutInt(size, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5588 | org.lwjgl.system.MemoryUtil.memPutInt(type, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5591 | org.lwjgl.system.MemoryUtil.memPutByte(name, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5605 | org.lwjgl.system.MemoryUtil.memPutInt(length, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5608 | org.lwjgl.system.MemoryUtil.memPutByte(label, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5639 | org.lwjgl.system.MemoryUtil.memPutInt(out, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5650 | for (int i = 0; i < 4; i++) org.lwjgl.system.MemoryUtil.memPutFloat(out + 4L * i, v[i]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5653 | for (int i = 0; i < 4; i++) org.lwjgl.system.MemoryUtil.memPutInt(out + 4L * i, v[i]); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5656 | org.lwjgl.system.MemoryUtil.memPutFloat(out, |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5659 | org.lwjgl.system.MemoryUtil.memPutInt(out, |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5671 | org.lwjgl.system.MemoryUtil.memPutLong(out + (long) i * 8L, 0L); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5673 | org.lwjgl.system.MemoryUtil.memPutInt(out + (long) i * 4L, 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5685 | org.lwjgl.system.MemoryUtil.memPutLong(out, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5687 | org.lwjgl.system.MemoryUtil.memPutInt(out, (int) value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5737 | org.lwjgl.system.MemoryUtil.memPutByte(out, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5751 | org.lwjgl.system.MemoryUtil.memPutInt(out, value == Integer.MIN_VALUE ? 0 : value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5759 | org.lwjgl.system.MemoryUtil.memPutLong(out, value == Integer.MIN_VALUE ? 0L : value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5767 | org.lwjgl.system.MemoryUtil.memPutLong(out, value == Integer.MIN_VALUE ? 0L : value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5774 | org.lwjgl.system.MemoryUtil.memPutInt(length, 1); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5777 | org.lwjgl.system.MemoryUtil.memPutInt(values, pname == 0x9114 ? 0x9119 : 0); // GL_SYNC_STATUS -> GL_SIGNALED |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5888 | org.lwjgl.system.MemoryUtil.memPutInt(params, |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6008 | org.lwjgl.system.MemoryUtil.memPutInt(params, value); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6026 | org.lwjgl.system.MemoryUtil.memPutByte(params + i, (byte) 0); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:187 | * {@code MemoryUtil.memPutFloat} skip the per-call bounds check {@code ByteBuffer.putFloat} pays - 24 checks per |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:656 | MemoryUtil.memPutFloat(base, x); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:657 | MemoryUtil.memPutFloat(base + 4, y); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:658 | MemoryUtil.memPutFloat(base + 8, 0.0F); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:659 | MemoryUtil.memPutFloat(base + 12, u); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:660 | MemoryUtil.memPutFloat(base + 16, v); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:661 | MemoryUtil.memPutInt(base + 20, packed); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1272 | MemoryUtil.memPutFloat(base, positionX[0]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1273 | MemoryUtil.memPutFloat(base + 4, positionY[0]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1274 | MemoryUtil.memPutFloat(base + 8, positionZ[0]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1275 | MemoryUtil.memPutFloat(base + 12, textureU[0]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1276 | MemoryUtil.memPutFloat(base + 16, textureV[0]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1277 | MemoryUtil.memPutInt(base + 20, packed); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1282 | MemoryUtil.memPutFloat(base, positionX[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1283 | MemoryUtil.memPutFloat(base + 4, positionY[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1284 | MemoryUtil.memPutFloat(base + 8, positionZ[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1285 | MemoryUtil.memPutFloat(base + 12, textureU[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1286 | MemoryUtil.memPutFloat(base + 16, textureV[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1287 | MemoryUtil.memPutInt(base + 20, packed); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1313 | MemoryUtil.memPutFloat(base, positionX[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1314 | MemoryUtil.memPutFloat(base + 4, positionY[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1315 | MemoryUtil.memPutFloat(base + 8, positionZ[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1316 | MemoryUtil.memPutFloat(base + 12, textureU[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1317 | MemoryUtil.memPutFloat(base + 16, textureV[vertex]); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1318 | MemoryUtil.memPutInt(base + 20, packed); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1358 | // clear(), not flip(): the memPut writes do not move the buffer's position, so flip would write |

### E2. All allocation sites (`memAlloc*`/`memCalloc*`/`allocateDirect`/`stackMalloc*`)

| site | line |
|---|---|
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:47 | private static ByteBuffer readbackBuf = ByteBuffer.allocateDirect(256 * 1024).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:48 | private static ByteBuffer indexReadbackBuf = ByteBuffer.allocateDirect(4 * 1024).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:252 | readbackBuf = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:258 | indexReadbackBuf = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:59 | final ByteBuffer staging = MemoryUtilities.memAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:894 | final ByteBuffer indices = MemoryUtilities.memAlloc(count * GLTypes.sizeBytes(type)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2746 | final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 1); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2752 | final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 2); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2758 | final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 3); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2764 | final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 2); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2770 | final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 3); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:127 | final ByteBuffer indexData = memAlloc(newMaxQuads * 6 * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:258 | final ByteBuffer src = memAlloc(indexCount * bytesPerIndex); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:263 | final ByteBuffer dst = memAlloc(triIndexCount * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:290 | final ByteBuffer dst = memAlloc(triIndexCount * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:310 | final ByteBuffer dst = memAlloc(triIndexCount * 2); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:330 | final ByteBuffer dst = memAlloc(triIndexCount * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:2258 | scratch = ByteBuffer.allocateDirect((int) capacity).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java:603 | rec.uniformBlock = ByteBuffer.allocateDirect(blockSize).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:251 | ByteBuffer out = ByteBuffer.allocateDirect((int) (tightRow * height)) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:300 | ByteBuffer out = ByteBuffer.allocateDirect((int) (tightSlice * depth)) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:348 | ByteBuffer out = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:690 | scratch = ByteBuffer.allocateDirect(capacity).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1556 | ? ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1567 | ByteBuffer band = ByteBuffer.allocateDirect(width * rows * depth * 4) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:1867 | ByteBuffer shadow = ByteBuffer.allocateDirect((int) Math.max(1L, capacity)) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2069 | ByteBuffer shadow = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2123 | ByteBuffer shadow = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2256 | ByteBuffer grown = ByteBuffer.allocateDirect((int) (offset + data.remaining())) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2527 | ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 2).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2534 | ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 4).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2541 | ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 4).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2548 | ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 8).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2703 | if (buffer == null) buffer = MemoryUtilities.memAlloc(size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlsmStringState.java:47 | this.buffer = ByteBuffer.allocateDirect(bytes.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:85 | private static final ByteBuffer EBO_PROBE_FIRST_QUAD = ByteBuffer.allocateDirect(6 * Integer.BYTES) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:328 | final ByteBuffer buf = memCalloc(restIndices, indexSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:512 | final ByteBuffer src = memAlloc(count * srcStride).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:532 | final ByteBuffer ext = memCalloc(count, extStride); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:556 | final ByteBuffer dst = memAlloc(bytes).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ParticleQuadMesh.java:146 | if (staging == null) staging = memAlloc(VERTEX_COUNT * VERTEX_STRIDE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java:43 | private final FloatBuffer mat4Buf = memAllocFloat(16); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java:44 | private final FloatBuffer mat3Buf = memAllocFloat(9); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java:45 | private final FloatBuffer vec4Buf = memAllocFloat(4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java:46 | private final FloatBuffer vec3Buf = memAllocFloat(3); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java:47 | private final FloatBuffer clipPlaneBuf = memAllocFloat(32); // 8 planes * vec4 |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryManage.java:28 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.nmemAlloc(size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryManage.java:35 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.nmemCalloc(1L, Math.multiplyExact(num, size)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1032 | public static ByteBuffer stackMalloc(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1037 | public static ByteBuffer stackCalloc(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1067 | public static ShortBuffer stackMallocShort(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1072 | public static ShortBuffer stackCallocShort(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1102 | public static IntBuffer stackMallocInt(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1107 | public static IntBuffer stackCallocInt(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1137 | public static LongBuffer stackMallocLong(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1142 | public static LongBuffer stackCallocLong(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1172 | public static FloatBuffer stackMallocFloat(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1177 | public static FloatBuffer stackCallocFloat(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1207 | public static DoubleBuffer stackMallocDouble(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1212 | public static DoubleBuffer stackCallocDouble(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1242 | public static PointerBuffer stackMallocPointer(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryStack.java:1247 | public static PointerBuffer stackCallocPointer(int size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:570 | public static ByteBuffer memAlloc(int size) { return MemoryUtil.memAlloc(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:571 | public static DoubleBuffer memAllocDouble(int size) { return MemoryUtil.memAllocDouble(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:572 | public static FloatBuffer memAllocFloat(int size) { return MemoryUtil.memAllocFloat(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:573 | public static IntBuffer memAllocInt(int size) { return MemoryUtil.memAllocInt(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:574 | public static LongBuffer memAllocLong(int size) { return MemoryUtil.memAllocLong(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:575 | public static PointerBuffer memAllocPointer(int size) { return MemoryUtil.memAllocPointer(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:576 | public static ShortBuffer memAllocShort(int size) { return MemoryUtil.memAllocShort(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:588 | public static ByteBuffer memCalloc(int num) { return MemoryUtil.memCalloc(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:589 | public static ByteBuffer memCalloc(int num, int size) { return MemoryUtil.memCalloc(num, size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:590 | public static DoubleBuffer memCallocDouble(int num) { return MemoryUtil.memCallocDouble(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:591 | public static FloatBuffer memCallocFloat(int num) { return MemoryUtil.memCallocFloat(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:592 | public static IntBuffer memCallocInt(int num) { return MemoryUtil.memCallocInt(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:593 | public static LongBuffer memCallocLong(int num) { return MemoryUtil.memCallocLong(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:594 | public static PointerBuffer memCallocPointer(int num) { return MemoryUtil.memCallocPointer(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:595 | public static ShortBuffer memCallocShort(int num) { return MemoryUtil.memCallocShort(num); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:695 | public static long nmemAlloc(long size) { return MemoryUtil.nmemAlloc(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:696 | public static long nmemAllocChecked(long size) { return MemoryUtil.nmemAllocChecked(size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:697 | public static long nmemCalloc(long num, long size) { return MemoryUtil.nmemCalloc(num, size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:698 | public static long nmemCallocChecked(long num, long size) { return MemoryUtil.nmemCallocChecked(num, size); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/DirectTessellator.java:66 | this(memAlloc(capacity), true); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/DirectTessellator.java:70 | this(memAlloc(capacity), deleteAfter); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/DirectTessellator.java:138 | final long fresh = nmemAllocChecked(newCapacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/DirectTessellator.java:276 | final ByteBuffer copy = memAlloc(size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/DirectTessellator.java:291 | final ByteBuffer temp = memAlloc(newBufferSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/vao/IndexBuffer.java:101 | final ByteBuffer data = memAlloc(quadCount * 6 * EBO_DATA_SIZE); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:36 | public static long nmemAlloc(long size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:37 | return MemoryUtil.nmemAlloc(size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:40 | public static long nmemCalloc(long count, long size) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:41 | return MemoryUtil.nmemCalloc(count, size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:178 | buf = MemoryUtilities.memAlloc(rs); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/CommandBuffer.java:36 | this.buffer = memAlloc(initialCapacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/DisplayListVBOBuilder.java:136 | final ByteBuffer quads = memAlloc(quadVertices * quadSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/DisplayListVBOBuilder.java:182 | ByteBuffer out = memAlloc(needed); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/ImmediateModeRecorder.java:323 | final ByteBuffer eboData = MemoryUtilities.memAlloc(eboReadSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/ImmediateModeRecorder.java:422 | final ByteBuffer buf = MemoryUtilities.memAlloc(readSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawBatchBuilder.java:116 | eboData = MemoryUtilities.memAlloc((int) totalIndexBytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:97 | eboSrc = MemoryUtilities.memAlloc((int) eboReadSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:191 | vertexData = MemoryUtilities.memAlloc(vertexCount * tightStride); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:211 | indexData = MemoryUtilities.memAlloc(bakedIndexCount * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:216 | indexData = MemoryUtilities.memAlloc(bakedIndexCount * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/PixelDataSnapshot.java:32 | final ByteBuffer out = memAlloc(pixels.remaining()).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/PixelDataSnapshot.java:42 | final ByteBuffer out = memAlloc(pixels.remaining() * 4).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/PixelDataSnapshot.java:51 | final ByteBuffer out = memAlloc(pixels.remaining() * 4).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/PixelDataSnapshot.java:60 | final ByteBuffer out = memAlloc(pixels.remaining() * 8).order(ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ProgramBinaryCache.java:199 | ByteBuffer buffer = MemoryUtilities.memAlloc(capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/ShaderCacheIO.java:38 | final ByteBuffer buf = MemoryUtil.memAlloc(data.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/shader/SpirvCompiler.java:147 | final ByteBuffer copy = MemoryUtil.memAlloc(spirv.remaining()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:96 | packBuffer = memAlloc(INITIAL_REPACK_CAPACITY); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:530 | ByteBuffer replacement = memAlloc(newCapacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:680 | ByteBuffer replacement = memAlloc(newCapacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:689 | ByteBuffer replacement = memAlloc(0x4000); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java:723 | ByteBuffer replacement = memAlloc(newCapacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/AtlasWriteJournal.java:285 | java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocateDirect(extent * extent * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:78 | storage = ByteBuffer.allocateDirect((int) size).order(java.nio.ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:169 | storage = ByteBuffer.allocateDirect(0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CaptureUploadContext.java:529 | ByteBuffer patch = ByteBuffer.allocateDirect(width * height * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontBatch.java:868 | ByteBuffer grown = org.lwjgl.system.MemoryUtil.memAlloc(capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontBatch.java:1077 | ByteBuffer copy = org.lwjgl.system.MemoryUtil.memAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FullscreenPassPipeline.java:127 | ByteBuffer code = MemoryUtil.memAlloc(spirv.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:2966 | final java.nio.FloatBuffer colourScratch = org.lwjgl.system.MemoryUtil.memAllocFloat(4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:6256 | java.nio.FloatBuffer live = org.lwjgl.system.MemoryUtil.memAllocFloat(16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:6273 | java.nio.FloatBuffer glMv = org.lwjgl.system.MemoryUtil.memAllocFloat(16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:10374 | java.nio.ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:16918 | java.nio.ByteBuffer pairPostRgba = org.lwjgl.system.MemoryUtil.memAlloc( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:16951 | java.nio.ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:17016 | java.nio.ByteBuffer defaultRgba = org.lwjgl.system.MemoryUtil.memAlloc( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:17045 | java.nio.ByteBuffer pairRgba = org.lwjgl.system.MemoryUtil.memAlloc( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:17084 | org.lwjgl.system.MemoryUtil.memAlloc(256 * 256 * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:18271 | java.nio.ByteBuffer pixels = MemoryUtil.memAlloc(size * size * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:26397 | FloatBuffer projection = MemoryUtil.memAllocFloat(16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:26398 | FloatBuffer modelView = MemoryUtil.memAllocFloat(16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/MaskedClearDraw.java:444 | ByteBuffer code = MemoryUtil.memAlloc(spirv.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeGeometryBuffer.java:76 | replacement = source == null ? MemoryUtil.memCalloc(bytes) : MemoryUtil.memAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeLoadingScreen.java:123 | ByteBuffer next = MemoryUtil.memAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PassExecutor.java:316 | buf = ByteBuffer.allocateDirect(Math.max(128, pushBytes)).order(java.nio.ByteOrder.nativeOrder()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SpirvShaders.java:312 | ByteBuffer buffer = MemoryUtil.memAlloc(data.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:985 | ByteBuffer zeros = ByteBuffer.allocateDirect((int) bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1205 | ByteBuffer surface = ByteBuffer.allocateDirect((int) (pixels2 * 4L)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1372 | ByteBuffer out = ByteBuffer.allocateDirect((int) bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1399 | ByteBuffer out = ByteBuffer.allocateDirect((int) bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1419 | ByteBuffer out = ByteBuffer.allocateDirect((int) bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:670 | .memAlloc(width * height * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:866 | java.nio.ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc(256 * 256 * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1069 | java.nio.ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc(stageWidth * stageHeight * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1137 | java.nio.ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc(probeWidth * probeHeight * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1164 | java.nio.ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc(width * height * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureUploadService.java:189 | long copy = org.lwjgl.system.MemoryUtil.nmemAlloc(this.byteCount); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:5007 | java.nio.ByteBuffer initial = seed == null \|\| seed.length == 0 ? null : MemoryUtil.memAlloc(seed.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:5042 | java.nio.ByteBuffer data = MemoryUtil.memAlloc((int) size.get(0)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2679 | this.zeroTextureScratch = MemoryUtil.memCalloc(neededBytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2702 | ByteBuffer zeros = MemoryUtil.memCalloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:3940 | ByteBuffer code = MemoryUtil.memAlloc(words.length * Integer.BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDynamicMesh.java:891 | stage = MemoryUtil.memAddress(MemoryUtil.memAlloc(TRANSFORM_STAGE_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4398 | java.nio.ByteBuffer flipped = org.lwjgl.system.MemoryUtil.memAlloc(width * height * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4597 | java.nio.ByteBuffer tile = MemoryUtil.memAlloc(tileWidth * tileHeight * BYTES_PER_PIXEL); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4633 | java.nio.ByteBuffer tile = MemoryUtil.memAlloc(tileWidth * tileHeight * BYTES_PER_PIXEL); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4786 | java.nio.ByteBuffer copy = MemoryUtil.memAlloc((int) bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:59 | private final LongBuffer drawSets = MemoryUtil.memAllocLong(2); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:60 | private final LongBuffer drawVertexBuffer = MemoryUtil.memAllocLong(1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:61 | private final LongBuffer drawZeroOffset = MemoryUtil.memCallocLong(1); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java:62 | private final ByteBuffer drawConstants = MemoryUtil.memCalloc(ModelRunConstants.BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1496 | java.nio.ByteBuffer zeros = org.lwjgl.system.MemoryUtil.memCalloc(width * height, 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:1709 | java.nio.ByteBuffer out = org.lwjgl.system.MemoryUtil.memAlloc(w * h * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:2396 | buffer = org.lwjgl.system.MemoryUtil.memAlloc(Math.max(bytes, 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/batch/DirectStagingRing.java:32 | this.buffer = ByteBuffer.allocateDirect((int) (slotCount * slotCapacityBytes)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/batch/NonQuadImmediateEmitter.java:242 | this.indexScratch = ByteBuffer.allocateDirect(capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/batch/SharedQuadIndexBuffer.java:25 | ByteBuffer pattern = MemoryUtil.memAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackBilateralUpsampler.java:1270 | ByteBuffer buf = org.lwjgl.system.MemoryUtil.memAlloc(spirvBytes.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCaptureRing.java:245 | ? MemoryUtil.nmemAlloc(grown) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:429 | ByteBuffer code = MemoryUtil.memAlloc(spirv.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackPipelineFactory.java:474 | java.nio.ByteBuffer code = org.lwjgl.system.MemoryUtil.memAlloc(words.length * 4); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:812 | java.nio.ByteBuffer.allocateDirect((int) DESC_BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:814 | java.nio.ByteBuffer.allocateDirect((int) RANGES_BYTES)) : null; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1243 | long scratch = MemoryUtil.nmemAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1281 | long scratch = MemoryUtil.nmemAlloc(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2422 | java.nio.ByteBuffer.allocateDirect((int) RANGES_BYTES)); |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:409 | facet$compactScratch = org.lwjgl.system.MemoryUtil.memAlloc( |
| forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java:458 | facet$compactScratch = org.lwjgl.system.MemoryUtil.memAlloc( |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:183 | private static final ByteBuffer VERTEX = ByteBuffer.allocateDirect(STRIDE * MAX_VERTICES) |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:192 | private static final ByteBuffer ISOLATED = ByteBuffer.allocateDirect(POSITION_COLOR_STRIDE * MAX_VERTICES) |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:998 | bufferedQuads = ByteBuffer.allocateDirect(capacity).order(ByteOrder.nativeOrder()); |
| forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java:1010 | ByteBuffer grown = ByteBuffer.allocateDirect(capacity).order(ByteOrder.nativeOrder()); |

### E3. All `memByteBuffer`/`mem*Buffer` view + `MemorySegment.ofAddress` sites

| site | line |
|---|---|
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:175 | glBufferData(target, MemoryUtilities.memByteBuffer(data, checkedSize(size)), usage); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:344 | public static void glBufferData(int target, LongBuffer data, int usage) { onBufferRespec(target); glBufferData(target, MemoryUtili |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:356 | public static void glBufferStorage(int target, DoubleBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuff |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:357 | public static void glBufferStorage(int target, FloatBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffe |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:358 | public static void glBufferStorage(int target, IntBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffer( |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:359 | public static void glBufferStorage(int target, ShortBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffe |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:366 | public static void glBufferSubData(int target, long offset, LongBuffer data) { glBufferSubData(target, offset, MemoryUtilities.mem |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:393 | public static void glGetBufferSubData(int target, long offset, LongBuffer data) { glGetBufferSubData(target, offset, MemoryUtiliti |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:410 | public static void glNamedBufferData(int buffer, DoubleBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByte |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:412 | public static void glNamedBufferData(int buffer, IntBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteBuf |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:413 | public static void glNamedBufferData(int buffer, LongBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteBu |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:414 | public static void glNamedBufferData(int buffer, ShortBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteB |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:422 | public static void glNamedBufferSubData(int buffer, long offset, DoubleBuffer data) { glNamedBufferSubData(buffer, offset, MemoryU |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:423 | public static void glNamedBufferSubData(int buffer, long offset, FloatBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUt |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:424 | public static void glNamedBufferSubData(int buffer, long offset, IntBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUtil |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:425 | public static void glNamedBufferSubData(int buffer, long offset, LongBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUti |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:426 | public static void glNamedBufferSubData(int buffer, long offset, ShortBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUt |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:433 | public static void nglBufferSubData(int target, long offset, long size, long data) { glBufferSubData(target, offset, MemoryUtiliti |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:434 | public static void nglGetBufferSubData(int target, long offset, long size, long data) { glGetBufferSubData(target, offset, MemoryU |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:176 | return address == 0 ? null : MemoryUtilities.memByteBuffer(address, (int) result_size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:365 | public static void glColorPointer(int size, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_COLOR, size, |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:366 | public static void glColorPointer(int size, int stride, FloatBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_COLOR, size,  |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:376 | public static void glFogCoordPointer(int type, DoubleBuffer data) { ffpClientArrayPointer(VAOManager.CONV_FOG_COORD, 1, GL11.GL_DO |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:377 | public static void glFogCoordPointer(int type, FloatBuffer data) { ffpClientArrayPointer(VAOManager.CONV_FOG_COORD, 1, GL11.GL_FLO |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:382 | public static void glInterleavedArrays(int format, int stride, DoubleBuffer pointer) { glInterleavedArrays(format, stride, MemoryU |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:383 | public static void glInterleavedArrays(int format, int stride, FloatBuffer pointer) { glInterleavedArrays(format, stride, MemoryUt |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:384 | public static void glInterleavedArrays(int format, int stride, IntBuffer pointer) { glInterleavedArrays(format, stride, MemoryUtil |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:385 | public static void glInterleavedArrays(int format, int stride, ShortBuffer pointer) { glInterleavedArrays(format, stride, MemoryUt |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:391 | public static void glNormalPointer(int type, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3,  |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:392 | public static void glNormalPointer(int type, int stride, FloatBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, G |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:393 | public static void glNormalPointer(int type, int stride, IntBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, GL1 |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:394 | public static void glNormalPointer(int type, int stride, ShortBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, G |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:396 | public static void glSecondaryColorPointer(int size, int stride, DoubleBuffer data) { ffpClientArrayPointer(VAOManager.CONV_SECOND |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:397 | public static void glSecondaryColorPointer(int size, int stride, FloatBuffer data) { ffpClientArrayPointer(VAOManager.CONV_SECONDA |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:404 | public static void glTexCoordPointer(int size, int type, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(texCoordConvent |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:405 | public static void glTexCoordPointer(int size, int type, int stride, FloatBuffer pointer) { ffpClientArrayPointer(texCoordConventi |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:406 | public static void glTexCoordPointer(int size, int type, int stride, IntBuffer pointer) { ffpClientArrayPointer(texCoordConvention |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:407 | public static void glTexCoordPointer(int size, int type, int stride, ShortBuffer pointer) { ffpClientArrayPointer(texCoordConventi |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:417 | public static void glVertexAttribIPointer(int index, int size, int type, int stride, IntBuffer pointer) { glVertexAttribIPointer(i |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:418 | public static void glVertexAttribIPointer(int index, int size, int type, int stride, ShortBuffer pointer) { glVertexAttribIPointer |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:420 | public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, DoubleBuffer pointer) { GL |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:421 | public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, FloatBuffer pointer) { GLS |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:422 | public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, IntBuffer pointer) { GLSMV |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:423 | public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ShortBuffer pointer) { GLS |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:424 | public static void glVertexPointer(int size, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_POSITION, s |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:425 | public static void glVertexPointer(int size, int stride, FloatBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_POSITION, si |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:426 | public static void glVertexPointer(int size, int stride, IntBuffer pointer) { GLSMVertexInput.glVertexPointer(size, GL11.GL_INT, s |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMVertexInput.java:427 | public static void glVertexPointer(int size, int stride, ShortBuffer pointer) { GLSMVertexInput.glVertexPointer(size, GL11.GL_SHOR |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2741 | public static void nglBufferSubData(int target, long offset, long size, long data) { glBufferSubData(target, offset, MemoryUtiliti |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2742 | public static void nglGetBufferSubData(int target, long offset, long size, long data) { glGetBufferSubData(target, offset, MemoryU |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/CaptureSpanDump.java:190 | ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/CaptureSpanDump.java:232 | ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:1012 | MemorySegment counts = MemorySegment.ofAddress(pCount) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:1014 | MemorySegment indices = MemorySegment.ofAddress(pIndices) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:1016 | MemorySegment bases = MemorySegment.ofAddress(pBaseVertex) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1799 | pixels == 0L ? null : MemoryUtilities.memByteBuffer(pixels, Integer.MAX_VALUE)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:814 | return ptr == 0L \|\| size <= 0 ? null : MemoryUtil.memByteBuffer(ptr, size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1137 | GLSMMatrices.glMultMatrix(MemoryUtil.memDoubleBuffer(c[0], 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1139 | GLSMMatrices.glMultMatrix(MemoryUtil.memFloatBuffer(c[0], 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1148 | GLSMMatrices.glLoadMatrix(MemoryUtil.memDoubleBuffer(c[0], 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:1150 | GLSMMatrices.glLoadMatrix(MemoryUtil.memFloatBuffer(c[0], 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2487 | MemoryUtil.memFloatBuffer(value, buffer == 0x1800 ? 4 : 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2526 | MemoryUtil.memIntBuffer(value, 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3844 | nativeBuffer.write(offset, MemoryUtil.memByteBuffer(data, (int) size)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3853 | ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3954 | GLSMPrograms.glGetObjectParameterARB(obj, pname, MemoryUtil.memIntBuffer(out, 1)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3998 | c[3] == 0L ? null : MemoryUtil.memIntBuffer(c[3], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:3999 | c[4] == 0L ? null : MemoryUtil.memIntBuffer(c[4], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4000 | c[5] == 0L ? null : MemoryUtil.memIntBuffer(c[5], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4001 | c[6] == 0L ? null : MemoryUtil.memByteBuffer(c[6], (int) c[2])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4005 | c[3] == 0L ? null : MemoryUtil.memIntBuffer(c[3], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4006 | c[4] == 0L ? null : MemoryUtil.memIntBuffer(c[4], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4007 | c[5] == 0L ? null : MemoryUtil.memIntBuffer(c[5], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4008 | c[6] == 0L ? null : MemoryUtil.memByteBuffer(c[6], (int) c[2])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4012 | c[2] == 0L ? null : MemoryUtil.memIntBuffer(c[2], 1), |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4013 | c[3] == 0L ? null : MemoryUtil.memIntBuffer(c[3], 64)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4069 | ByteBuffer target = MemoryUtil.memByteBuffer(logPtr, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4820 | java.nio.DoubleBuffer doubles = MemoryUtil.memDoubleBuffer(address, 16); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4831 | mirror.immediate().loadMatrixBuffer(MemoryUtil.memFloatBuffer(address, 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:4833 | mirror.immediate().multiplyMatrixBuffer(MemoryUtil.memFloatBuffer(address, 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5016 | return MemoryUtil.memByteBuffer(pointer, (int) remaining); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5360 | MemoryUtil.memFloatBuffer(c[3], (int) c[1] * 4)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5366 | MemoryUtil.memFloatBuffer(c[3], (int) c[1] * 9)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5372 | MemoryUtil.memFloatBuffer(c[3], (int) c[1] * 16)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5526 | GLSMFramebuffer.glDrawBuffers(MemoryUtil.memIntBuffer(c[1], (int) c[0])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5588 | ByteBuffer buf = (span > 0 && c[2] != 0L) ? MemoryUtil.memByteBuffer(c[2], span) : null; |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5679 | GLSMLighting.glLight((int) c[0], (int) c[1], MemoryUtil.memFloatBuffer(c[2], n)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5686 | GLSMLighting.glLight((int) c[0], (int) c[1], MemoryUtil.memIntBuffer(c[2], n)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5693 | GLSMLighting.glMaterial((int) c[0], (int) c[1], MemoryUtil.memFloatBuffer(c[2], n)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5700 | GLSMLighting.glMaterial((int) c[0], (int) c[1], MemoryUtil.memIntBuffer(c[2], n)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5707 | GLSMLighting.glLightModel((int) c[0], MemoryUtil.memFloatBuffer(c[1], n)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5714 | GLSMLighting.glLightModel((int) c[0], MemoryUtil.memIntBuffer(c[1], n)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5720 | GLSMRasterizer.glClipPlane((int) c[0], MemoryUtil.memDoubleBuffer(c[1], 4)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:989 | : MemoryUtilities.memByteBuffer(a.clientAddress, clientArraysVBOUploadLengths[i]); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VAOManager.java:1037 | return MemoryUtilities.memByteBuffer(MemoryUtilities.memAddress(pointer), capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/CheckIntrinsics.java:72 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memByteBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:210 | return address == NULL ? null : PointerBuffer.create(memByteBuffer(address, capacity)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:438 | return address == NULL ? null : memByteBuffer(address, memLengthNT1(address, Integer.MAX_VALUE)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:442 | return address == NULL ? null : memByteBuffer(address, memLengthNT1(address, maxLength)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:499 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memByteBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:503 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memShortBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:511 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memIntBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:515 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memLongBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:519 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memFloatBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:523 | return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memDoubleBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:577 | public static ByteBuffer memByteBuffer(CharBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:578 | public static ByteBuffer memByteBuffer(DoubleBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:579 | public static ByteBuffer memByteBuffer(FloatBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:580 | public static ByteBuffer memByteBuffer(IntBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:581 | public static ByteBuffer memByteBuffer(LongBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:582 | public static ByteBuffer memByteBuffer(ShortBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:583 | public static ByteBuffer memByteBuffer(long address, int capacity) { return MemoryUtil.memByteBuffer(address, capacity); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:605 | public static DoubleBuffer memDoubleBuffer(long address, int capacity) { return MemoryUtil.memDoubleBuffer(address, capacity); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:613 | public static FloatBuffer memFloatBuffer(long address, int capacity) { return MemoryUtil.memFloatBuffer(address, capacity); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:631 | public static IntBuffer memIntBuffer(long address, int capacity) { return MemoryUtil.memIntBuffer(address, capacity); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:637 | public static LongBuffer memLongBuffer(long address, int capacity) { return MemoryUtil.memLongBuffer(address, capacity); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/bytebuf/MemoryUtilities.java:662 | public static ShortBuffer memShortBuffer(long address, int capacity) { return MemoryUtil.memShortBuffer(address, capacity); } |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/client/renderer/DirectTessellator.java:265 | buffer = memByteBuffer(startPtr, bufferCapacity()); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:84 | public static ByteBuffer memByteBuffer(long address, int capacity) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:85 | return MemoryUtil.memByteBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:88 | public static ShortBuffer memShortBuffer(long address, int capacity) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:89 | return MemoryUtil.memShortBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:96 | public static IntBuffer memIntBuffer(long address, int capacity) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:97 | return MemoryUtil.memIntBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:100 | public static LongBuffer memLongBuffer(long address, int capacity) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:101 | return MemoryUtil.memLongBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:104 | public static FloatBuffer memFloatBuffer(long address, int capacity) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:105 | return MemoryUtil.memFloatBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:108 | public static DoubleBuffer memDoubleBuffer(long address, int capacity) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/gtnh/lwjgl2/memory/MemoryUtilities.java:109 | return MemoryUtil.memDoubleBuffer(address, capacity); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/ImmediateModeRecorder.java:449 | scratchAttribBuffers[i] = MemoryUtilities.memByteBuffer(a.clientAddress, extent); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:58 | nativeBuffer.replaceStorage(data == 0L ? null : MemoryUtil.memByteBuffer(data, (int) size), (int) size); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BufferStorageRecord.java:82 | ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java:4043 | ByteBuffer view = MemoryUtil.memByteBuffer(this.readbackMapped, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:13759 | org.lwjgl.system.MemoryUtil.memByteBuffer(vertexAddress, bytes.length).get(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:23797 | java.nio.ByteBuffer vertices = org.lwjgl.system.MemoryUtil.memByteBuffer( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24051 | ? org.lwjgl.system.MemoryUtil.memByteBuffer(mesh.vertexAddress(), mesh.vertexCount() * stride) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:24501 | java.nio.ByteBuffer vertices = org.lwjgl.system.MemoryUtil.memByteBuffer( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java:526 | org.lwjgl.system.MemoryUtil.memByteBuffer(address, bytes.length).get(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1371 | ByteBuffer source = MemoryUtil.memByteBuffer(pixels, (int) ((long) (height - 1) * stride + rowBytes)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1398 | ByteBuffer source = MemoryUtil.memByteBuffer(pixels, (int) ((long) (height - 1) * stride + rowBytes)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java:1417 | ByteBuffer source = MemoryUtil.memByteBuffer(pixels, (height - 1) * stride + width * 4) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2624 | org.lwjgl.system.MemoryUtil.memIntBuffer(mapped.get(0), pixels.length).get(pixels); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VanillaPostExecutor.java:318 | spec.writeUniforms(MemoryUtil.memFloatBuffer(ring.mappedAddress(slot, offset), spec.pushBytes() / Float.BYTES)); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:4199 | ByteBuffer staging = MemoryUtil.memByteBuffer(this.uploadRingMapped + stagingOffset, (int) paddedLength); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7474 | ByteBuffer staging = MemoryUtil.memByteBuffer(this.stagingMappedAddress, (int) paddedLength); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2446 | MemorySegment mapped = MemorySegment.ofAddress(ring.mappedAddress(slot, offset)).reinterpret(values.byteSize()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2518 | MemorySegment.ofAddress(this.dummyBuffer.mappedAddress()).reinterpret(DUMMY_BYTES).fill((byte) 0); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2863 | MemorySegment.ofAddress(rec.buffer.mappedAddress()).reinterpret(rec.size), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2880 | MemorySegment.ofAddress(rec.buffer.mappedAddress()).reinterpret(rec.size), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanHostBuffer.java:194 | MemorySegment seg = MemorySegment.ofAddress(addr).reinterpret(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:983 | .memByteBuffer(mapped.get(0), rowBytes).asIntBuffer(); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanUniformBuffer.java:73 | view = MemoryUtil.memByteBuffer(this.mappedAddress, (int) this.size); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanUniformBuffer.java:161 | ? MemoryUtil.memByteBuffer(allocation.mappedAddress, (int) allocation.size) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCaptureRing.java:134 | return java.lang.foreign.MemorySegment.ofAddress(this.address + this.byteOffsets[index]) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCaptureRing.java:150 | MemoryUtil.memByteBuffer(this.address + this.byteOffsets[index], length).get(out); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuBuffer.java:128 | this.mapped = MemorySegment.ofAddress(dataPointer.get(0)).reinterpret(sizeBytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:276 | return java.lang.foreign.MemorySegment.ofAddress(this.spanAddress) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:305 | .memByteBuffer(this.spanAddress, this.byteLength) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:208 | org.lwjgl.system.MemoryUtil.memByteBuffer(sourceAddress, byteLength) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java:92 | MemorySegment segment = MemorySegment.ofAddress(addr).reinterpret(length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1235 | MemorySegment segment = MemorySegment.ofAddress(textureCellBuffer.mappedAddress()) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1248 | MemorySegment segment = MemorySegment.ofAddress(scratch).reinterpret(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1274 | MemorySegment segment = MemorySegment.ofAddress(textureRectBuffer.mappedAddress()) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1286 | MemorySegment segment = MemorySegment.ofAddress(scratch).reinterpret(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1346 | MemorySegment segment = MemorySegment.ofAddress(fragmentCaptureBuffer.mappedAddress()) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1359 | MemorySegment segment = MemorySegment.ofAddress(vertexCaptureBuffer.mappedAddress()) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:1378 | MemorySegment segment = MemorySegment.ofAddress(sampleCaptureBuffer.mappedAddress()) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2055 | segment = MemorySegment.ofAddress(mappedAddr).reinterpret(INDIRECT_BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2062 | sortedSeg = MemorySegment.ofAddress(sortedAddr).reinterpret(SORTED_INDEX_BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2119 | segment = MemorySegment.ofAddress(mappedAddr).reinterpret(INDIRECT_BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/StagingChunkPool.java:168 | MemorySegment segment = MemorySegment.ofAddress(mapped).reinterpret(bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/VulkanSlabSpace.java:45 | return MemorySegment.ofAddress(address + offset).reinterpret(length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane4/Lane4LodFrontend.java:891 | MemorySegment dst = MemorySegment.ofAddress(frameDescs[slot].mappedAddress()) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane4/LodDrawStage.java:52 | MemorySegment seg = MemorySegment.ofAddress(indirectBuffer.mappedAddress() + baseOffset) |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:514 | org.lwjgl.system.MemoryUtil.memFloatBuffer(values, count * columns * rows); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:520 | org.lwjgl.system.MemoryUtil.memFloatBuffer(values, count * components); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:531 | java.nio.IntBuffer buffer = org.lwjgl.system.MemoryUtil.memIntBuffer(values, count * components); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:543 | program, location, org.lwjgl.system.MemoryUtil.memFloatBuffer(params, 16)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:546 | program, location, org.lwjgl.system.MemoryUtil.memIntBuffer(params, 16)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:561 | java.nio.FloatBuffer buffer = org.lwjgl.system.MemoryUtil.memFloatBuffer(values, count * components); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:585 | java.nio.IntBuffer buffer = org.lwjgl.system.MemoryUtil.memIntBuffer(values, count * components); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:821 | return address == 0L ? null : org.lwjgl.system.MemoryUtil.memByteBuffer(address, size); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1163 | org.lwjgl.system.MemoryUtil.memFloatBuffer(address, components)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1190 | org.lwjgl.system.MemoryUtil.memIntBuffer(address, components)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1199 | org.lwjgl.system.MemoryUtil.memFloatBuffer(address, components)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1208 | org.lwjgl.system.MemoryUtil.memIntBuffer(address, components)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1222 | org.lwjgl.system.MemoryUtil.memFloatBuffer(address, components)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1240 | org.lwjgl.system.MemoryUtil.memIntBuffer(address, components)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1705 | org.lwjgl.system.MemoryUtil.memIntBuffer(out, 4)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1713 | org.lwjgl.system.MemoryUtil.memFloatBuffer(out, 4)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1721 | org.lwjgl.system.MemoryUtil.memDoubleBuffer(out, 4)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:1729 | org.lwjgl.system.MemoryUtil.memDoubleBuffer(out, 4)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:2897 | java.nio.DoubleBuffer doubles = org.lwjgl.system.MemoryUtil.memDoubleBuffer(address, 16); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:2919 | java.nio.FloatBuffer floats = org.lwjgl.system.MemoryUtil.memFloatBuffer(address, 16); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4108 | org.lwjgl.system.MemoryUtil.memIntBuffer(buffer, size)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4115 | org.lwjgl.system.MemoryUtil.memFloatBuffer(buffer, size)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:4911 | : org.lwjgl.system.MemoryUtil.memIntBuffer(ids, count), |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:5000 | org.lwjgl.system.MemoryUtil.memIntBuffer(bufs, count)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6211 | java.nio.FloatBuffer plane = org.lwjgl.system.MemoryUtil.memFloatBuffer(values, 4); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6231 | java.nio.DoubleBuffer plane = org.lwjgl.system.MemoryUtil.memDoubleBuffer(values, 4); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6262 | pattern == 0L ? null : org.lwjgl.system.MemoryUtil.memByteBuffer(pattern, 128)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6661 | java.nio.IntBuffer bufferIds = org.lwjgl.system.MemoryUtil.memIntBuffer(buffers, count); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6662 | java.nio.LongBuffer offsetValues = org.lwjgl.system.MemoryUtil.memLongBuffer(offsets, count); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6663 | java.nio.IntBuffer strideValues = org.lwjgl.system.MemoryUtil.memIntBuffer(strides, count); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6740 | java.nio.IntBuffer bufferIds = org.lwjgl.system.MemoryUtil.memIntBuffer(buffers, count); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6741 | java.nio.LongBuffer offsetValues = org.lwjgl.system.MemoryUtil.memLongBuffer(offsets, count); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6742 | java.nio.IntBuffer strideValues = org.lwjgl.system.MemoryUtil.memIntBuffer(strides, count); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6812 | samplers == 0L ? null : org.lwjgl.system.MemoryUtil.memIntBuffer(samplers, count)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6818 | textures == 0L ? null : org.lwjgl.system.MemoryUtil.memIntBuffer(textures, count)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6824 | textures == 0L ? null : org.lwjgl.system.MemoryUtil.memIntBuffer(textures, count)); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6933 | return address == 0L ? null : org.lwjgl.system.MemoryUtil.memByteBuffer(address, size); |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:6953 | return address == 0L ? null : org.lwjgl.system.MemoryUtil.memByteBuffer(address, size); |

### E4. All `vkCmdCopy*`/`vkCmdBlitImage` hits

| site | line |
|---|---|
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlSampledImage.java:68 | /** The byte alignment every staging offset keeps (VUID-vkCmdCopyBufferToImage-bufferOffset-01558). */ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlSampledImage.java:170 | + " (VUID-vkCmdCopyBufferToImage-imageSubresource-06218)"; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlSampledImage.java:175 | + " (VUID-vkCmdCopyBufferToImage-imageSubresource-06219)"; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlSampledImage.java:179 | + " (VUID-vkCmdCopyBufferToImage-pRegions-00171)"; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlSampledImage.java:360 | VK10.vkCmdCopyBufferToImage(cmd, staging.buffer(), this.image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlSampledImage.java:405 | VK10.vkCmdBlitImage(cmd, this.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:39 | import static org.lwjgl.vulkan.VK10.vkCmdBlitImage; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2907 | * {@code vkCmdBlitImage} otherwise. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java:2977 | vkCmdBlitImage(command, srcImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dstImage, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/SwapchainCreateArguments.java:267 | // --- usage: the present path writes swapchain images solely through vkCmdBlitImage (and first-acquire |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2383 | org.lwjgl.vulkan.VK10.vkCmdCopyImageToBuffer(commands, depthImage, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2586 | org.lwjgl.vulkan.VK10.vkCmdCopyImageToBuffer(commands, image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBuffer.java:29 | * so {@link #buffer()} returns the raw handle, ready to be passed to {@code vkCmdCopyBuffer}, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBuffer.java:129 | vkCmdCopyBuffer(commandBuffer, this.handle, destination.buffer(), copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBuffer.java:149 | * are copied with a {@code vkCmdCopyBuffer} through {@link VulkanContext}, and only then are the old buffer and |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBuffer.java:205 | vkCmdCopyBuffer(commandBuffer, oldHandle, this.handle, copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:1093 | vkCmdCopyBufferToImage(commandBuffer, this.textureStagingBuffer, request.image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:1126 | vkCmdBlitImage(commandBuffer, request.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, request.image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:1188 | vkCmdCopyBufferToImage(commandBuffer, this.textureStagingBuffer, request.image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:4021 | * the source is copied into mapped host-coherent memory, a {@code vkCmdCopyBuffer} is recorded in a one-shot |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7364 | * the CPU to overwrite staging bytes while the GPU was still executing {@code vkCmdCopyBuffer} from them |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7674 | // every section into one vkCmdCopyBuffer per column (48 calls for 16 sections where 3 |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7694 | // vkCmdCopyBuffer names exactly one source, so the destination grouping below |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7751 | vkCmdCopyBuffer(commandBuffer, batchSource, batchDestination, copyRegions); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:7769 | vkCmdCopyBuffer(commandBuffer, batchSource, batchDestination, copyRegions); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:8775 | vkCmdCopyBuffer(commandBuffer, this.stagingBuffer, destination, copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:3462 | VK10.vkCmdBlitImage(cmd, source.handle(), srcLayout, destination.handle(), dstLayout, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:1631 | * image with {@code vkCmdCopyBufferToImage}, bracketed by image memory barriers |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:2475 | vkCmdCopyBufferToImage(commandBuffer, stagingBuffer, image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4183 | * is what the host path's {@code reverseRows} produced. {@code vkCmdBlitImage} is used rather than |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4239 | // (VUID-vkCmdBlitImage-srcImageLayout-01398 allows it), but the colour attachment writes that |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4268 | // A 2D image's blit region must run z 0..1 (VUID-vkCmdBlitImage-srcImage-00247 / dstImage-00252): with |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4284 | vkCmdBlitImage(commandBuffer, sourceImage, VK_IMAGE_LAYOUT_GENERAL, this.image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4560 | * {@link #readMirrorLevel} copies that object's own {@code VkImage} through {@code vkCmdCopyImageToBuffer} - |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4768 | vkCmdCopyImageToBuffer(commands, this.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, this.stagingBuffer, region); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4971 | vkCmdBlitImage(commandBuffer, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5060 | vkCmdCopyBufferToImage(commandBuffer, stagingBuffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5393 | vkCmdCopyBufferToImage(commandBuffer, stagingBuffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5476 | // itself (VUID-vkCmdCopyImageToBuffer-dstBuffer-00191, measured: ten messages a run). |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5680 | * {@code vkCmdCopyBufferToImage} per mip level carrying every region, one barrier back - rather than each |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5825 | vkCmdCopyBufferToImage(commandBuffer, stagingBuffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:956 | vkCmdCopyImageToBuffer(commands, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, copy); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java:3665 | vkCmdBlitImage(commands, sourceImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, this.images[imageIndex], |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:3193 | * Queried once per device, from the spec's own requirement rather than from an assumption: {@code vkCmdBlitImage} |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java:3195 | * the destination format (VUID-vkCmdBlitImage-srcImage-01999 / dstImage-02000). The copy path's source images and |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:63 | import static org.lwjgl.vulkan.VK13.vkCmdCopyImageToBuffer; |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:1158 | * keep CCS_E enabled and fall back to {@code vkCmdBlitImage} for mip chains. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:1718 | org.lwjgl.vulkan.VK13.vkCmdBlitImage(cmd, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:1754 | * serial BLORP {@code vkCmdBlitImage} passes + 10 barriers). On exit every mip level |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java:2165 | vkCmdCopyImageToBuffer(cmd, target.read().image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCenterDepthSampler.java:24 | * single-texel {@code vkCmdCopyImageToBuffer} lands the centre depth in the |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:41 | * Replaces the 10-stage serial {@code vkCmdBlitImage} loop in {@link PackAttachments} |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:49 | * formats automatically fall back to {@code vkCmdBlitImage}. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMipSpd.java:77 | * or {@code null} when the format should use the {@code vkCmdBlitImage} fallback. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:558 | vkCmdCopyBuffer(cmd, u.staging().bufferHandle(), u.deviceBuffer().bufferHandle(), region); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackTextures.java:1132 | vkCmdCopyBufferToImage(cmd, staging.bufferHandle(), owned.image, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java:18 | * batched async {@code vkCmdCopyBuffer} via {@link VulkanContext#uploadToBuffer} (flushed once per |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java:114 | // vkCmdCopyBuffer / VulkanContext.uploadToBuffer requires 4-byte aligned destinationOffset |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2621 | // Ensure batched vkCmdCopyBuffer uploads into DEVICE_LOCAL terrain slabs and |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:3653 | VK10.vkCmdCopyBuffer(commandBuffer, shadowCullCounters[slot].buffer(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/SlabSpace.java:34 | * queues an async {@code vkCmdCopyBuffer} via {@code VulkanContext.uploadToBuffer}. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/StagedSectionUpload.java:15 | * {@code vkCmdCopyBuffer} source. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/StagingChunk.java:12 | * render thread then records {@code vkCmdCopyBuffer} runs out of it (never a CPU copy) |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/StagingChunkPool.java:34 | * its mapping; the render thread records {@code vkCmdCopyBuffer} runs from the chunk |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:683 | *   are no-ops and each flush seat instead records one {@code vkCmdCopyBuffer} |

### E5. All FFM `MemorySegment.copy` hits

| site | line |
|---|---|
| facet-core/src/main/java/org/soutalab/facet/core/geometry/GeneralQuad.java:304 | MemorySegment.copy(positions, 0, segment, ValueLayout.JAVA_FLOAT, offset, 12); |
| facet-core/src/main/java/org/soutalab/facet/core/geometry/GeneralQuad.java:309 | MemorySegment.copy(uvPacked, 0, segment, ValueLayout.JAVA_INT, offset + UV_PACKED_OFFSET, 4); |
| facet-core/src/main/java/org/soutalab/facet/core/geometry/GeneralQuad.java:315 | MemorySegment.copy(segment, ValueLayout.JAVA_FLOAT, offset, positions, 0, 12); |
| facet-core/src/main/java/org/soutalab/facet/core/geometry/GeneralQuad.java:317 | MemorySegment.copy(segment, ValueLayout.JAVA_INT, offset + UV_PACKED_OFFSET, uvPacked, 0, 4); |
| facet-core/src/main/java/org/soutalab/facet/core/state/LightStateRegister.java:130 | MemorySegment.copy(matrixStack, slotOffset(depth - 1), matrixStack, slotOffset(depth), |
| facet-core/src/main/java/org/soutalab/facet/core/state/LightStateRegister.java:153 | MemorySegment.copy(matrix, 0, matrixStack, ValueLayout.JAVA_FLOAT, slotOffset(depth - 1), |
| facet-core/src/main/java/org/soutalab/facet/core/state/LightStateRegister.java:162 | MemorySegment.copy(matrixStack, ValueLayout.JAVA_FLOAT, slotOffset(depth - 1), out, 0, |
| facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/Std140UniformPacker.java:161 | MemorySegment.copy(baseGbufferUbo, 0L, targetSliceUbo, 0L, blockSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2318 | MemorySegment.copy(values, 0L, MemorySegment.ofArray(rec.uniforms), 0L, bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2447 | MemorySegment.copy(values, 0, mapped, 0, values.byteSize()); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2862 | MemorySegment.copy(data, 0L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:2879 | MemorySegment.copy( |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6075 | java.lang.foreign.MemorySegment.copy(src, 0L, windowDrawRing.mapped(), offset, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6089 | java.lang.foreign.MemorySegment.copy(template, 0L, record, 0L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6117 | java.lang.foreign.MemorySegment.copy(frame, planOffset, template, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java:6219 | java.lang.foreign.MemorySegment.copy(src, 0, buffer.mapped(), |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:839 | MemorySegment.copy(MemorySegment.ofArray(pj.heapBytes), 0L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:1103 | MemorySegment.copy(MemorySegment.ofArray(source), 0L, sr.rawBuffer.mapped(), 0L, source.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java:1137 | MemorySegment.copy(sr.outBuffer.mapped(), 0L, MemorySegment.ofArray(dst), 0L, dst.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1522 | MemorySegment.copy(template, 0L, drawRecordScratch, 0L, PackDrawData.STRIDE_BYTES); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1939 | MemorySegment.copy(normalMatrix, 0, record, ValueLayout.JAVA_FLOAT, offset, 3); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1940 | MemorySegment.copy(normalMatrix, 3, record, ValueLayout.JAVA_FLOAT, offset + 16L, 3); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1941 | MemorySegment.copy(normalMatrix, 6, record, ValueLayout.JAVA_FLOAT, offset + 32L, 3); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1950 | MemorySegment.copy(frame, ValueLayout.JAVA_FLOAT, offset, out, 0, 16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java:1958 | MemorySegment.copy(matrix, 0, record, ValueLayout.JAVA_FLOAT, offset, 16); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:518 | MemorySegment.copy(repackedSource, 0L, staging.mapped(), 0L, byteSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java:531 | MemorySegment.copy(repackedSource, 0L, gpuBuffer.mapped(), 0L, byteSize); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2139 | MemorySegment.copy(stage, 0, segment, ValueLayout.JAVA_INT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2307 | MemorySegment.copy(tdsSortedScratch, 0, sortedSeg, ValueLayout.JAVA_SHORT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:2309 | MemorySegment.copy(tdsIndirectScratch, 0, indirectSeg, ValueLayout.JAVA_INT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4331 | MemorySegment.copy(bits, 0, dst, ValueLayout.JAVA_INT, 0L, words); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java:4353 | MemorySegment.copy(bits, 0, dst, ValueLayout.JAVA_INT, 0L, words); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/LightGridBuilder.java:230 | MemorySegment.copy(maskWords, 0, masks, ValueLayout.JAVA_LONG, 0L, CLUSTER_COUNT); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/LightGridBuilder.java:232 | MemorySegment.copy(uboWords, 0, ubo, ValueLayout.JAVA_FLOAT, 0L, placed * 8); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:427 | MemorySegment.copy(cornerLight, 0, segment, ValueLayout.JAVA_INT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:486 | MemorySegment.copy(raw.axisLight()[layer], 0, segment, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:494 | MemorySegment.copy(raw.generalLight()[layer], 0, segment, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:509 | MemorySegment.copy(raw.axisWords()[layer], 0, segment, ValueLayout.JAVA_INT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:519 | MemorySegment.copy(raw.generalWords()[layer], 0, segment, ValueLayout.JAVA_INT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:527 | MemorySegment.copy(positions, i * 12, segment, ValueLayout.JAVA_FLOAT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:529 | MemorySegment.copy(meta, i * 9, segment, ValueLayout.JAVA_INT, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:812 | MemorySegment.copy(ids, 0, auxSegment, ValueLayout.JAVA_SHORT, 0L, ids.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:819 | MemorySegment.copy(values, 0, midSegment, ValueLayout.JAVA_FLOAT, 0L, values.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:826 | MemorySegment.copy(values, 0, midBlockSegment, ValueLayout.JAVA_INT, 0L, values.length); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:1296 | MemorySegment.copy(ids, 0, auxSegment, ValueLayout.JAVA_SHORT, 0L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:1323 | MemorySegment.copy(values, 0, midSegment, ValueLayout.JAVA_FLOAT, 0L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:1350 | MemorySegment.copy(values, 0, segment, ValueLayout.JAVA_INT, 0L, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java:1610 | MemorySegment.copy(r.axisFaceCounts, 0, faceCountsOut, ValueLayout.JAVA_INT, off, 12); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane4/LodTileStore.java:295 | MemorySegment.copy(words, 0, dst, ValueLayout.JAVA_INT, 0L, wordCount); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:117 | MemorySegment.copy(buffers.axisWords(layer), 0, segment, ValueLayout.JAVA_INT, |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:125 | MemorySegment.copy(buffers.generalWords(layer), 0, segment, ValueLayout.JAVA_INT, |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:133 | MemorySegment.copy(buffers.axisLightArray(layer), 0, segment, ValueLayout.JAVA_INT, |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:142 | MemorySegment.copy(buffers.generalLightArray(layer), 0, segment, ValueLayout.JAVA_INT, |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:150 | MemorySegment.copy(auxColumn, 0, segment, ValueLayout.JAVA_SHORT, cursor, auxColumn.length); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:161 | MemorySegment.copy(midColumn, 0, segment, ValueLayout.JAVA_FLOAT, cursor, midColumn.length); |
| forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java:167 | MemorySegment.copy(midBlockColumn, 0, segment, ValueLayout.JAVA_INT, cursor, |

### E6. All native-GL-write call hits (`glReadPixels`/`glGetTexImage`/`glGetBufferSubData`/`getBufferSubData`)

| site | line |
|---|---|
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:159 | EXECUTOR.getBufferSubData(GL15.GL_ARRAY_BUFFER, (long) first * stride + posOffset, readbackBuf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:172 | EXECUTOR.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, eboOffset, indexReadbackBuf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:187 | EXECUTOR.getBufferSubData(GL15.GL_ARRAY_BUFFER, (long) minIdx * stride + posOffset, readbackBuf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/FeedbackManager.java:268 | EXECUTOR.getBufferSubData(GL15.GL_ARRAY_BUFFER, (long) minIdx * stride + posOffset, readbackBuf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:393 | public static void glGetBufferSubData(int target, long offset, LongBuffer data) { glGetBufferSubData(target, offset, MemoryUtiliti |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:394 | public static void glGetBufferSubData(int target, long offset, double[] data) { readbackInto(data.length << 3, copy -> glGetBuffer |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:395 | public static void glGetBufferSubData(int target, long offset, float[] data) { readbackInto(data.length << 2, copy -> glGetBufferS |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:396 | public static void glGetBufferSubData(int target, long offset, int[] data) { readbackInto(data.length << 2, copy -> glGetBufferSub |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:397 | public static void glGetBufferSubData(int target, long offset, java.nio.ByteBuffer data) { rejectExitCapture(); EXECUTOR.getBuffer |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:398 | public static void glGetBufferSubData(int target, long offset, java.nio.DoubleBuffer data) { rejectExitCapture(); EXECUTOR.getBuff |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:399 | public static void glGetBufferSubData(int target, long offset, java.nio.FloatBuffer data) { rejectExitCapture(); EXECUTOR.getBuffe |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:400 | public static void glGetBufferSubData(int target, long offset, java.nio.IntBuffer data) { rejectExitCapture(); EXECUTOR.getBufferS |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:401 | public static void glGetBufferSubData(int target, long offset, java.nio.ShortBuffer data) { rejectExitCapture(); EXECUTOR.getBuffe |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:402 | public static void glGetBufferSubData(int target, long offset, long[] data) { readbackInto(data.length << 3, copy -> glGetBufferSu |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:403 | public static void glGetBufferSubData(int target, long offset, short[] data) { readbackInto(data.length << 1, copy -> glGetBufferS |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMBuffers.java:434 | public static void nglGetBufferSubData(int target, long offset, long size, long data) { glGetBufferSubData(target, offset, MemoryU |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java:896 | GLSMBuffers.glGetBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, indices); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:385 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:393 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:401 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMFramebuffer.java:409 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:627 | public static void glGetTexImage(int target, int level, int format, int type, ByteBuffer pixels) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:639 | public static void glGetTexImage(int target, int level, int format, int type, IntBuffer pixels) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java:825 | public static void glGetTexImage(int target, int level, int format, int type, long pixelBufferOffset) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2312 | LOGGER.warn("glGetTexImage ES: unsupported target 0x{}", Integer.toHexString(target)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2327 | LOGGER.warn("glGetTexImage ES: FBO incomplete (0x{})", Integer.toHexString(status)); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:2742 | public static void nglGetBufferSubData(int target, long offset, long size, long data) { glGetBufferSubData(target, offset, MemoryU |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3373 | public static void glGetBufferSubData(int target, long offset, java.nio.ByteBuffer data) { GLSMBuffers.glGetBufferSubData(target,  |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3374 | public static void glGetBufferSubData(int target, long offset, java.nio.ShortBuffer data) { GLSMBuffers.glGetBufferSubData(target, |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3375 | public static void glGetBufferSubData(int target, long offset, java.nio.IntBuffer data) { GLSMBuffers.glGetBufferSubData(target, o |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3376 | public static void glGetBufferSubData(int target, long offset, java.nio.FloatBuffer data) { GLSMBuffers.glGetBufferSubData(target, |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3377 | public static void glGetBufferSubData(int target, long offset, java.nio.DoubleBuffer data) { GLSMBuffers.glGetBufferSubData(target |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3378 | public static void glGetBufferSubData(int target, long offset, LongBuffer data) { GLSMBuffers.glGetBufferSubData(target, offset, d |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3379 | public static void glGetBufferSubData(int target, long offset, short[] data) { GLSMBuffers.glGetBufferSubData(target, offset, data |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3380 | public static void glGetBufferSubData(int target, long offset, int[] data) { GLSMBuffers.glGetBufferSubData(target, offset, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3381 | public static void glGetBufferSubData(int target, long offset, long[] data) { GLSMBuffers.glGetBufferSubData(target, offset, data) |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3382 | public static void glGetBufferSubData(int target, long offset, float[] data) { GLSMBuffers.glGetBufferSubData(target, offset, data |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3383 | public static void glGetBufferSubData(int target, long offset, double[] data) { GLSMBuffers.glGetBufferSubData(target, offset, dat |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3664 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) { GLSMFramebuffer.gl |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3665 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) { GLSMFramebuffer.g |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3666 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) { GLSMFramebuffer.glR |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:3671 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) { GLSMFramebuff |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:4039 | public static void glGetTexImage(int target, int level, int format, int type, ByteBuffer pixels) { GLSMTextures.glGetTexImage(targ |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:4040 | public static void glGetTexImage(int target, int level, int format, int type, IntBuffer pixels) { GLSMTextures.glGetTexImage(targe |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java:4041 | public static void glGetTexImage(int target, int level, int format, int type, long pixelBufferOffset) { GLSMTextures.glGetTexImage |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/QuadConverter.java:259 | EXECUTOR.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, src); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1014 | public void getBufferSubData(int target, long offset, ByteBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1015 | this.runtime.resourceStore.getBufferSubData(target, offset, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1018 | public void getBufferSubData(int target, long offset, ShortBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1019 | this.runtime.resourceStore.getBufferSubData(target, offset, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1022 | public void getBufferSubData(int target, long offset, IntBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1023 | this.runtime.resourceStore.getBufferSubData(target, offset, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1026 | public void getBufferSubData(int target, long offset, FloatBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1027 | this.runtime.resourceStore.getBufferSubData(target, offset, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1030 | public void getBufferSubData(int target, long offset, DoubleBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java:1031 | this.runtime.resourceStore.getBufferSubData(target, offset, data); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2489 | public int getBufferSubData(int target, long offset, ByteBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2526 | public void getBufferSubData(int target, long offset, ShortBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2528 | int written = getBufferSubData(target, offset, bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2533 | public void getBufferSubData(int target, long offset, IntBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2535 | int written = getBufferSubData(target, offset, bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2540 | public void getBufferSubData(int target, long offset, FloatBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2542 | int written = getBufferSubData(target, offset, bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2547 | public void getBufferSubData(int target, long offset, DoubleBuffer data) { |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java:2549 | int written = getBufferSubData(target, offset, bytes); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2892 | /** The transformer's {@code glGetTexImage} route. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2944 | * A {@code glGetTexImage} of the bound texture, answered from that texture's mirror by the backend. |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:2978 | /** How many unserved {@code glGetTexImage} reads have been logged at this entry. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5468 | GLSMBuffers.glGetBufferSubData((int) c[0], c[1], bytes(c[3], (int) c[2])); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java:5542 | case "glGetTexImage": |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlFunctionTable.java:449 | "glCompressedTexSubImage2D", "glGetTexImage", |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:322 | EXECUTOR.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, EBO_PROBE_FIRST_QUAD); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:329 | EXECUTOR.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset + firstQuadBytes, buf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/FfpExtendedAttribs.java:560 | EXECUTOR.getBufferSubData(GL15.GL_ARRAY_BUFFER, a.offset + (long) first * stride, dst); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/AttribSnapshot.java:179 | GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, ro, buf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/ImmediateModeRecorder.java:324 | EXECUTOR.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, eboReadOffset, eboData); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/ImmediateModeRecorder.java:423 | EXECUTOR.getBufferSubData(GL15.GL_ARRAY_BUFFER, readOffset, buf); |
| facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/commands/IndexedDrawCapture.java:98 | GLSMBuffers.glGetBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, indicesOffset, eboSrc); |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java:13 | * host behind them, the readbacks ({@code glReadPixels} / {@code glGetTexImage}) and the chain-time |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java:417 | /** The backend side of {@code glGetTexImage}, which is the read the game's own screenshot makes. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java:2227 | * glGetTexImage waits for the GPU rather than for the bytes. |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java:18273 | org.lwjgl.opengl.GL11.glReadPixels(x, y, size, size, org.lwjgl.opengl.GL11.GL_RGBA, |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1534 | * Serves {@code glGetTexImage(GL_TEXTURE_2D, 0, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, IntBuffer)} for a colour |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1537 | * Measured: ScreenShotHelper takes the {@code glGetTexImage} branch whenever framebuffers are enabled, so in a |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1596 | // from exactly this read - it binds the terrain atlas and calls glGetTexImage to |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1744 | * Serves a {@code glGetTexImage} of a texture the framebuffer record never filed as a colour |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1795 | * Serves a {@code glGetTexImage} of a texture the framebuffer record never filed, from the |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1848 | /** How many {@code glGetTexImage} reads the mirror serve has answered, logged. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1852 | * Writes ARGB pixels at {@code address} in the component order a {@code glGetTexImage} |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1924 | /** How many {@code glGetTexImage} reads the captured-upload serve has answered, logged. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1945 | /** How many {@code glGetTexImage} refusals have been logged. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:1951 | /** How many {@code glGetTexImage} serves have been logged. */ |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2442 | * glReadPixels / glGetTexImage reads resolve to the frame image through this service). |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:31 | * {@code glGetTexImage} is answered by the stub and writes nothing, so the readback above would deliver uninitialized |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:1628 | * {@code glGetTexLevelParameteri}, the pixels from {@code glGetTexImage} converted to RGBA bytes (GL performs the |
| facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:5992 | * Under the stub there is no texture storage to read and {@code glGetTexImage} writes nothing: the pixels only exist |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:627 | public static void glGetBufferSubData(int target, long offset, long size, long out) { |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:2729 | * A framebuffer-pixel read, as {@code glReadPixels(x, y, width, height, format, type, pixels)} does. |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:2734 | public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixels) { |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:2739 | * {@code glGetTexImage(target, level, format, type, pixels)}, the read the game's own screenshot uses. |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java:2744 | public static void glGetTexImage(int target, int level, int format, int type, long pixels) { |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java:4332 | if ("nglGetTexImage".equals(name) && descriptor.equals("(IIIIJ)V")) { |
| forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java:4342 | "glGetTexImage", "(IIIIJ)V", false); |

## F. Summary of divergence candidates (no judgment)

- **YES-int (alloc int vs write long/loop, unguarded at site):** A-42/A-43+C-26 (`IndexedDrawCapture.java:191` vs `:194`), A-32/C-05 (`VulkanGlTexture.java:4786` vs `:4787`, dump-only), B-07/C-27 (`QuadConverter` int allocs vs long-offset loops), C-09 **only pre-63e4d5cd8** (`VulkanTextureRegistry.rgbaOf`) — guarded at HEAD.
- **Possible-int (int arithmetic upstream of an ensured/guarded write):** A-11–A-13 (`FontBatch.java:606`), A-37 (`DisplayListVBOBuilder.java:177`), A-47/C-37 (`PackCaptureRing.java:236-246`), A-52 (`FacetFontGlyphCapture` ensure arg), A-54/C-02 (`VulkanTextureRegistry.toRgba:2126`), A-58 (`TextureCaptureStore.java:1206`), B-09 (`DirectTessellator.java:131`), B-16 (`CommandBuffer.java:60`).
- **Possible (no check at write site, caller/reserver trusted):** A-49 (`Lane1TerrainFrontend.write:5874`), A-50 (repack field-sum vs 28), A-56 (`encode*Unsafe` + safe-variant equality check), B-14 (`VulkanModelInstances.java:692`), A-29/A-30 (stride>256KiB stage edge), C-24 (`FfpExtendedAttribs.buildPacked` count accounting).
- **Caller-owned destinations (GL/wrapper layer):** A-36, A-55, A-59, B-18, B-20, §D view factories — write length is the game caller's claimed size; Facet allocation is not involved.
- **Checked (cannot corrupt jemalloc via the put itself):** all of §E0 (1308 abs-put hits), §E5 FFM copies, and the `Checked` rows of §C — risk only via overstated views (§D) or wrap-paired memCopy/memPut rows above.

