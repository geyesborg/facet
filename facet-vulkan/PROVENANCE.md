# Provenance note — glcompat and shader trees

On 2026-12-03, a file-level provenance audit of the `glcompat` and `shader`
source trees was performed (758 files / 156,137 lines, at main commit
`be80673c1`). Each file was classified by comparing it against the upstream
trees it was converted from. The result:

| Lineage | Files | Lines | License of the lineage |
| --- | ---: | ---: | --- |
| Angelica (GTNewHorizons) | 406 | 65,731 | LGPL-3 |
| GTNHLib (GTNewHorizons) | 52 | 9,809 | LGPL-3 |
| Facet's own code | 274 | 74,374 | LGPL-3.0 (this project) |
| Actinium-original | 26 | 6,223 | GPL-3.0 (Actinium) |

The bulk of the converted intake is Angelica-lineage and GTNHLib-lineage
code; its per-file notices are described in `THIRD_PARTY_NOTICES.md`.

The audit identified one slice — 26 files / 6,223 lines — as original to
Actinium rather than derived from the Angelica line: the GL debug and GPU
command instrumentation, several shader-pack additions (shadow-bounds
transform, buffer-blend adoption, version defines, material-map tag
entries), the per-program uniform-state classes, and the LWJGL2 memory
compatibility pieces vendored from mitchej123's layer.

Actinium is licensed under GPL-3.0. In Actinium issue #370 (opened by this
project's maintainer on 2026-11-27), the Actinium team stated that Actinium
stays GPL-3.0 and that no relicensing permission will be granted.

In response, the 26 files of the Actinium-original slice were replaced with
clean-room implementations written for Facet (branch `v040/cleanroom-b`,
2026-12-03): the diagnostics and uniform-state classes were redesigned
around Facet's own call sites, the shader-pack additions were re-derived
from their behavior contracts, and the LWJGL2 memory pieces were replaced
by a delegation surface over LWJGL 3 (`org.lwjgl.system.MemoryUtil`), with
`PointerBufferCompat` removed outright. The replacement record is kept in
the project's internal ledger (`CLEANROOM-B-2026-12-03.md`).

The git history of this repository was not rewritten as part of this
remediation; earlier revisions contain the previous state of the replaced
files. This note records the audit and the replacement so that the current
state of the tree can be understood from the repository itself.
