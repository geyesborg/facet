//! Conservative section occlusion: CPU portal connectivity between 16³ sections,
//! flood-filled outward from the camera section with axis-monotone moves. No GPU
//! readbacks, extra submissions, or synchronization. Only certified six-face opaque
//! cubes obstruct connectivity; unknown cells stay open and untrusted states disable it.

use rustc_hash::{FxHashMap, FxHashSet};
use std::collections::VecDeque;

use glam::{DVec3, IVec3};

/// Bounding-sphere radius of a section, matching renderer's distance culling.
const SECTION_RADIUS: f32 = 13.856_406;
/// Maximum traversal nodes; oversized queries disable culling instead of growing.
const MAX_NODES: usize = 262_144;
/// Largest horizontal traversal radius that fits `MAX_NODES` with the vertical
/// extent capped (89² x 33 = 261_393).
const MAX_RADIUS: f64 = 44.0;
/// Vertical traversal half-extent cap in sections: a 1.12 world is 16 sections
/// tall, so 16 either side of the camera spans all of it from any height (and
/// anything beyond stays visible as out-of-grid). Render distance 31 needs a
/// horizontal radius of 35, which a cube (71³) would not fit.
const MAX_VERTICAL: i32 = 16;

/// Vertical half-extent for a horizontal traversal radius.
fn vertical(radius: i32) -> i32 {
    radius.min(MAX_VERTICAL)
}
/// Face bit order: -X,+X,-Y,+Y,-Z,+Z; the opposite face is `face ^ 1`.
const FACES: u8 = 0b11_1111;

/// Connected-component boundary contacts of a section's open cells: bit
/// `enter*6 + exit` is set when one open component touches both faces.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Connectivity(u64);

impl Default for Connectivity {
    fn default() -> Self { Self::OPEN }
}

impl Connectivity {
    pub const OPEN: Self = Self((1u64 << 36) - 1);
    pub const CLOSED: Self = Self(0);

    /// Faces reachable through open cells from any set `entering` boundary face.
    pub fn exits(self, entering: u8) -> u8 {
        let mut out = 0u8;
        for face in 0..6 {
            if entering & (1 << face) != 0 {
                out |= ((self.0 >> (face * 6)) & 63) as u8;
            }
        }
        out
    }

    /// 26-neighbour flood of open cells (`solid[i]` = certified occluder at cell i).
    /// Interior cavities that never touch a boundary contribute nothing.
    pub fn from_solid(solid: &[bool; 4096]) -> Self {
        if solid.iter().all(|&s| s) {
            return Self::CLOSED;
        }
        if solid.iter().all(|&s| !s) {
            return Self::OPEN;
        }
        let mut visited = [false; 4096];
        let mut stack: Vec<u16> = Vec::new();
        let mut matrix = 0u64;
        for start in 0..4096u16 {
            if solid[start as usize] || visited[start as usize] {
                continue;
            }
            let mut faces = 0u8;
            visited[start as usize] = true;
            stack.push(start);
            while let Some(cell) = stack.pop() {
                // index = ((y * 16 + z) * 16 + x)
                let (x, y, z) = (cell % 16, cell / 256, (cell % 256) / 16);
                if x == 0 { faces |= 1; }
                if x == 15 { faces |= 2; }
                if y == 0 { faces |= 4; }
                if y == 15 { faces |= 8; }
                if z == 0 { faces |= 16; }
                if z == 15 { faces |= 32; }
                for dy in -1i32..=1 {
                    for dz in -1i32..=1 {
                        for dx in -1i32..=1 {
                            if dx == 0 && dy == 0 && dz == 0 {
                                continue;
                            }
                            let (nx, ny, nz) = (x as i32 + dx, y as i32 + dy, z as i32 + dz);
                            if !(0..16).contains(&nx) || !(0..16).contains(&ny) || !(0..16).contains(&nz) {
                                continue;
                            }
                            let ni = ((ny * 16 + nz) * 16 + nx) as usize;
                            if !solid[ni] && !visited[ni] {
                                visited[ni] = true;
                                stack.push(ni as u16);
                            }
                        }
                    }
                }
            }
            for enter in 0..6 {
                if faces & (1 << enter) != 0 {
                    matrix |= (faces as u64) << (enter * 6);
                }
            }
            if matrix == Self::OPEN.0 {
                return Self::OPEN;
            }
        }
        Self(matrix)
    }
}

/// Per-section occlusion record carried by `Mesh::occlusion`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Metadata {
    pub connectivity: Connectivity,
    /// False when the section contains OPAQUE blocks the model certificate rejected:
    /// an untrusted opaque model can hide real faces, so occlusion disables globally.
    pub trusted: bool,
    /// False when emitted geometry leaves the logical section (modded blocks can);
    /// such a section is always drawn and participates as OPEN, never as a wall.
    pub bounded: bool,
}

impl Default for Metadata {
    fn default() -> Self {
        Self { connectivity: Connectivity::OPEN, trusted: true, bounded: true }
    }
}

/// Traversal scratch cell, reused across rebuilds.
#[derive(Clone, Copy, Default)]
struct Node {
    incoming: u8,
    outgoing: u8,
    queued: bool,
    sent: u32,
}

/// Which sections may be drawn after conservative traversal. Sections without
/// metadata, unbounded sections, and anything past the traversal cube stay visible.
#[derive(Default)]
pub struct Cache {
    metadata: FxHashMap<IVec3, Metadata>,
    revision: u64,
    /// (active, source section, radius, revision, fallback reason) of the last query.
    key: Option<(bool, IVec3, i32, u64, Option<&'static str>)>,
    /// Reached sections that actually have metadata records (the only ones cullable).
    reachable: FxHashSet<IVec3>,
    reason: Option<&'static str>,
    untrusted: usize,
    occluders: usize,
    /// Retained bounded traversal scratch, indexed `((y * w + z) * w + x)`.
    nodes: Vec<Node>,
    queue: VecDeque<usize>,
}

impl Cache {
    /// Records metadata for a drawn (or drawn-but-empty) section; equal writes are free.
    pub fn set(&mut self, pos: IVec3, metadata: Metadata) {
        let old = self.metadata.insert(pos, metadata);
        if old == Some(metadata) {
            return;
        }
        if let Some(m) = old {
            self.untrusted -= usize::from(!m.trusted);
            self.occluders -= usize::from(m.connectivity != Connectivity::OPEN && m.bounded);
        }
        self.untrusted += usize::from(!metadata.trusted);
        self.occluders += usize::from(metadata.connectivity != Connectivity::OPEN && metadata.bounded);
        self.revision += 1;
    }

    /// Drops a section's metadata and invalidates the query when a record existed.
    pub fn remove(&mut self, pos: IVec3) {
        if let Some(old) = self.metadata.remove(&pos) {
            self.untrusted -= usize::from(!old.trusted);
            self.occluders -= usize::from(old.connectivity != Connectivity::OPEN && old.bounded);
            self.revision += 1;
        }
    }

    /// Whether occlusion can possibly cull anything: no untrusted state and at
    /// least one bounded non-OPEN occluder. Frame preflight, no traversal.
    pub fn can_occlude(&self) -> bool {
        self.untrusted == 0 && self.occluders != 0
    }

    /// Updates the effective query; returns true when visibility may have changed.
    pub fn prepare(&mut self, eye: Option<DVec3>, distance: f32, enabled: bool, settled: bool) -> bool {
        let mut active = false;
        let mut source = IVec3::ZERO;
        let mut radius = 0i32;
        let mut reason = None;
        if !enabled {
            reason = Some("off");
        } else if !settled {
            reason = Some("meshes unsettled");
        } else if self.untrusted > 0 {
            reason = Some("untrusted opaque state");
        } else if self.occluders == 0 {
            reason = Some("no occluding sections");
        } else {
            match eye {
                None => reason = Some("unsafe camera"),
                Some(eye) if !eye.is_finite() || !distance.is_finite() || distance <= 0.0 => {
                    reason = Some("invalid eye or distance");
                }
                Some(eye) => {
                    // All arithmetic stays in f64 until the bounds are proven safe.
                    let radius_f = ((f64::from(distance) + 16.0 + f64::from(SECTION_RADIUS)) / 16.0).ceil() + 2.0;
                    if !(1.0..=MAX_RADIUS).contains(&radius_f) {
                        reason = Some("traversal too large");
                    } else {
                        let r = radius_f as i32;
                        let width = (2i64 * r as i64 + 1).pow(2) * (2 * i64::from(vertical(r)) + 1);
                        let lo = f64::from(i32::MIN) + f64::from(r);
                        let hi = f64::from(i32::MAX) - f64::from(r);
                        let base = (eye / 16.0).floor();
                        if width > MAX_NODES as i64 || base.x < lo || base.x > hi || base.y < lo || base.y > hi || base.z < lo || base.z > hi {
                            reason = Some("traversal out of range");
                        } else {
                            source = base.as_ivec3();
                            radius = r;
                            active = true;
                        }
                    }
                }
            }
        }
        let key = (active, source, radius, self.revision, reason);
        if self.key.as_ref() == Some(&key) {
            return false;
        }
        self.key = Some(key);
        self.reason = reason;
        if active {
            self.traverse(source, radius);
        } else {
            self.reachable.clear();
        }
        true
    }

    /// Fingerprint of the current query for a caller's reuse key: changes with
    /// the traversal state and the metadata revision, so a consumer that
    /// caches decisions made against `visible` is invalidated when either moves.
    pub fn query_fingerprint(&self) -> u64 {
        match self.key {
            Some((active, source, radius, revision, reason)) => {
                let mut h = u64::from(active) ^ (source.x as u64) << 1 ^ (source.y as u64) << 21 ^ (source.z as u64) << 42;
                h = h.wrapping_mul(0x100000001b3) ^ radius as u64;
                h = h.wrapping_mul(0x100000001b3) ^ revision;
                h.wrapping_mul(0x100000001b3) ^ reason.map_or(0, |s| s.as_ptr() as u64)
            }
            None => 0,
        }
    }

    /// Whether a section could hold a visible entity part: OPEN connectivity or
    /// unbounded/unknown geometry. Drawn occluders (CLOSED walls) are not open —
    /// an entity on their far side still can't be seen through them.
    pub fn open(&self, pos: IVec3) -> bool {
        self.metadata.get(&pos).is_none_or(|m| !m.bounded || m.connectivity == Connectivity::OPEN)
    }

    /// Whether a section may draw: inactive query, missing metadata, unbounded
    /// geometry, or outside the traversal cube all stay visible.
    pub fn visible(&self, pos: IVec3) -> bool {
        let Some(&(active, source, radius, ..)) = self.key.as_ref() else {
            return true;
        };
        if !active {
            return true;
        }
        // i64 axis differences: section positions far from the source can't overflow.
        let extent = [radius, vertical(radius), radius];
        let out_of_grid = (0..3).any(|axis| (i64::from(pos[axis]) - i64::from(source[axis])).abs() > i64::from(extent[axis]));
        if out_of_grid {
            return true;
        }
        match self.metadata.get(&pos) {
            None | Some(Metadata { bounded: false, .. }) => true,
            Some(_) => self.reachable.contains(&pos),
        }
    }

    /// Periodic-report text; no per-frame logging.
    pub fn diagnostics(&self) -> String {
        match (self.key, self.reason) {
            (Some((true, ..)), _) => format!("occlusion sections {} metadata, {} reachable", self.metadata.len(), self.reachable.len()),
            (Some((false, ..)), Some(reason)) => format!("occlusion inactive ({reason})"),
            _ => "occlusion inactive".to_string(),
        }
    }

    /// Axis-monotone BFS over a bounded local cube: once an offset axis went one way
    /// it may never step back, so every straight sightline keeps a path. Neighbours
    /// are marked reachable even when CLOSED (their wall surfaces still draw); exits
    /// accumulate per incoming face, so a second entry can unlock more directions.
    fn traverse(&mut self, source: IVec3, radius: i32) {
        let w = 2 * radius + 1;
        let hy = vertical(radius);
        let wy = 2 * hy + 1;
        let side = (w as usize).pow(2) * wy as usize;
        self.nodes.resize(side, Node::default());
        self.nodes.fill(Node::default());
        self.queue.clear();
        self.reachable.clear();
        let wu = w as usize;
        let idx = |x: usize, y: usize, z: usize| (y * wu + z) * wu + x;
        // Local coordinates of the source node; world position = source + local
        // - (radius, hy, radius).
        let (s, sy) = (radius as usize, hy as usize);
        self.nodes[idx(s, sy, s)].incoming = FACES;
        self.nodes[idx(s, sy, s)].outgoing = FACES;
        self.nodes[idx(s, sy, s)].queued = true;
        self.queue.push_back(idx(s, sy, s));
        let conn = |pos: IVec3| match self.metadata.get(&pos) {
            Some(m) if m.bounded => m.connectivity,
            _ => Connectivity::OPEN,
        };
        while let Some(i) = self.queue.pop_front() {
            self.nodes[i].queued = false;
            let (lx, ly, lz) = (i % wu, i / (wu * wu), (i % (wu * wu)) / wu);
            let ox = lx as i32 - radius;
            let oy = ly as i32 - hy;
            let oz = lz as i32 - radius;
            let (outgoing, mut sent) = (self.nodes[i].outgoing, self.nodes[i].sent);
            for dz in -1i32..=1 {
                for dy in -1i32..=1 {
                    for dx in -1i32..=1 {
                        if dx == 0 && dy == 0 && dz == 0 {
                            continue;
                        }
                        let bit = 1u32 << ((dx + 1) * 9 + (dy + 1) * 3 + (dz + 1));
                        if sent & bit != 0 {
                            continue;
                        }
                        let monotone = (ox == 0 || dx == 0 || ox.signum() == dx.signum())
                            && (oy == 0 || dy == 0 || oy.signum() == dy.signum())
                            && (oz == 0 || dz == 0 || oz.signum() == dz.signum());
                        // Local bounds: impossible deltas are permanently sent.
                        let (nx, ny, nz) = (lx as i32 + dx, ly as i32 + dy, lz as i32 + dz);
                        if !monotone || nx < 0 || ny < 0 || nz < 0 || nx >= w || ny >= wy || nz >= w {
                            sent |= bit;
                            continue;
                        }
                        let mut required = 0u8;
                        if dx > 0 { required |= 1 << 1; } else if dx < 0 { required |= 1; }
                        if dy > 0 { required |= 1 << 3; } else if dy < 0 { required |= 1 << 2; }
                        if dz > 0 { required |= 1 << 5; } else if dz < 0 { required |= 1 << 4; }
                        if outgoing & required != required {
                            // Not sent: a later incoming face can still unlock it.
                            continue;
                        }
                        sent |= bit;
                        // Neighbour's entry faces are the opposites of our exit faces.
                        let entry = ((required & 0b01_01_01) << 1) | ((required & 0b10_10_10) >> 1);
                        let ni = idx(nx as usize, ny as usize, nz as usize);
                        let n = &mut self.nodes[ni];
                        if entry & !n.incoming == 0 {
                            continue;
                        }
                        n.incoming |= entry;
                        let world = source + IVec3::new(nx - radius, ny - hy, nz - radius);
                        let grown = conn(world).exits(n.incoming) & !n.outgoing;
                        n.outgoing |= grown;
                        if grown != 0 && !n.queued {
                            n.queued = true;
                            self.queue.push_back(ni);
                        }
                    }
                }
            }
            self.nodes[i].sent = sent;
        }
        // Retain only reached sections that have metadata; unknown grid cells are
        // open by default and never cullable, so they don't need set membership.
        for (pos, m) in &self.metadata {
            if !m.bounded {
                continue;
            }
            let (half, size) = ([radius, hy, radius], [w, wy, w]);
            let local = [0, 1, 2].map(|axis|
                i64::from(pos[axis]) - i64::from(source[axis]) + i64::from(half[axis]));
            if (0..3).any(|axis| local[axis] < 0 || local[axis] >= i64::from(size[axis])) {
                continue;
            }
            if self.nodes[idx(local[0] as usize, local[1] as usize, local[2] as usize)].incoming != 0 {
                self.reachable.insert(*pos);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn solid_from(cells: impl Fn(i32, i32, i32) -> bool) -> [bool; 4096] {
        let mut s = [false; 4096];
        for y in 0..16 {
            for z in 0..16 {
                for x in 0..16 {
                    s[((y * 16 + z) * 16 + x) as usize] = cells(x, y, z);
                }
            }
        }
        s
    }

    /// A connectivity with exactly one component touching the given faces.
    fn component(faces: &[u8]) -> Connectivity {
        let mut matrix = 0u64;
        let mask: u64 = faces.iter().fold(0u64, |m, &f| m | (1 << f));
        for &enter in faces {
            matrix |= mask << (enter * 6);
        }
        Connectivity(matrix)
    }

    #[test]
    fn connectivity_empty_full_wall_and_hole() {
        assert_eq!(Connectivity::from_solid(&[false; 4096]), Connectivity::OPEN);
        assert_eq!(Connectivity::from_solid(&[true; 4096]), Connectivity::CLOSED);
        // A solid plane along each axis seals its two faces in both directions.
        for (axis, low, high) in [(0usize, 0u8, 1u8), (1, 2, 3), (2, 4, 5)] {
            let wall = Connectivity::from_solid(&solid_from(|x, y, z| [x, y, z][axis] == 8));
            assert_eq!(wall.exits(1 << low) & (0b11 << (axis * 2)), 1 << low, "axis {axis} low can't cross");
            assert_eq!(wall.exits(1 << high) & (0b11 << (axis * 2)), 1 << high, "axis {axis} high can't cross");
            assert_ne!(wall.exits(1 << low) & !(0b11 << (axis * 2)), 0, "axis {axis} lateral stays open");
            // A 1x1 tunnel through the centre reconnects both sides.
            let hole = Connectivity::from_solid(&solid_from(|x, y, z| {
                [x, y, z][axis] == 8
                    && !([x, y, z][(axis + 1) % 3] == 8 && [x, y, z][(axis + 2) % 3] == 8)
            }));
            assert_eq!(hole.exits(1 << low) & (0b11 << (axis * 2)), 0b11 << (axis * 2));
            assert_eq!(hole.exits(1 << high) & (0b11 << (axis * 2)), 0b11 << (axis * 2));
        }
        // Diagonal-only open cells connect under the 26-neighbour rule.
        let diagonal = Connectivity::from_solid(&solid_from(|x, y, z| !(x == y && y == z)));
        assert_eq!(diagonal, Connectivity::OPEN);
    }

    #[test]
    fn connectivity_interior_cavity_cannot_tunnel_out() {
        // Solid shell with a hollow centre: no entry face connects to any exit face.
        let shell = solid_from(|x, y, z| x == 0 || x == 15 || y == 0 || y == 15 || z == 0 || z == 15);
        assert_eq!(Connectivity::from_solid(&shell), Connectivity::CLOSED);
    }

    #[test]
    fn cache_culls_beyond_a_closed_wall() {
        let mut cache = Cache::default();
        let wall = IVec3::new(0, 0, -1);
        let target = IVec3::new(0, 0, -2);
        cache.set(wall, Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
        // Drawn sections keep their own (default/open) metadata: absent means visible.
        cache.set(target, Metadata::default());
        let eye = Some(DVec3::new(8.5, 8.5, 8.5));
        assert!(cache.prepare(eye, 192.0, true, true));
        assert!(cache.visible(wall), "wall itself always draws");
        assert!(!cache.visible(target), "monotone traversal cannot detour");
        // Wall open/removed/unbounded all reopen the target.
        cache.set(wall, Metadata::default());
        assert!(cache.prepare(eye, 192.0, true, true));
        assert!(cache.visible(target));
        cache.set(wall, Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
        cache.set(target, Metadata { bounded: false, ..Default::default() });
        cache.prepare(eye, 192.0, true, true);
        assert!(cache.visible(target), "unbounded geometry always draws");
        cache.set(target, Metadata::default());
        cache.remove(wall);
        cache.prepare(eye, 192.0, true, true);
        assert!(cache.visible(target));
    }

    #[test]
    fn cache_gating_reuses_and_rebuilds() {
        let mut cache = Cache::default();
        cache.set(IVec3::new(0, 0, -1), Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
        cache.set(IVec3::new(0, 0, -2), Metadata::default());
        let eye = Some(DVec3::new(8.5, 8.5, 8.5));
        assert!(cache.prepare(eye, 192.0, true, true));
        assert!(!cache.prepare(Some(DVec3::new(9.0, 8.9, 8.7)), 192.0, true, true), "same section/query reuses");
        assert!(cache.prepare(eye, 192.0, false, true), "disabled changes visibility");
        assert!(cache.visible(IVec3::new(0, 0, -2)));
        assert!(cache.prepare(eye, 192.0, true, false), "unsettled disables");
        assert!(cache.visible(IVec3::new(0, 0, -2)));
        assert!(cache.prepare(None, 192.0, true, true), "unsafe camera disables");
        assert!(cache.prepare(eye, 192.0, true, true));
        cache.set(IVec3::new(5, 0, 0), Metadata { trusted: false, ..Default::default() });
        assert!(cache.prepare(eye, 192.0, true, true));
        assert!(cache.visible(IVec3::new(0, 0, -2)), "untrusted section disables globally");
        cache.remove(IVec3::new(5, 0, 0));
        assert!(cache.prepare(eye, 192.0, true, true));
        assert!(!cache.visible(IVec3::new(0, 0, -2)));
        assert!(cache.prepare(eye, f32::INFINITY, true, true), "invalid distance disables");
        assert!(cache.visible(IVec3::new(0, 0, -2)));
    }

    #[test]
    fn second_entry_face_unlocks_exits() {
        // y=0 2D fixture: only a second incoming face at J lets the path reach T.
        // Grid: source(0,0,0) | A(1,0,0)=OPEN | CLOSED(2,0,0)
        //       C(0,0,-1)=OPEN | CLOSED(1,0,-1) | B(2,0,-1)=W/S/N component
        //       CLOSED(0,0,-2) | D(1,0,-2)=W/E/S | J(2,0,-2)=W/E + N/S components
        //       CLOSED(0,0,-3) | CLOSED(1,0,-3) | T(2,0,-3)=OPEN
        let mut cache = Cache::default();
        let closed = Metadata { connectivity: Connectivity::CLOSED, ..Default::default() };
        for pos in [IVec3::new(2, 0, 0), IVec3::new(1, 0, -1), IVec3::new(0, 0, -2), IVec3::new(0, 0, -3), IVec3::new(1, 0, -3)] {
            cache.set(pos, closed);
        }
        cache.set(IVec3::new(1, 0, 0), Metadata::default());
        cache.set(IVec3::new(0, 0, -1), Metadata::default());
        // Face order -X,+X,-Y,+Y,-Z,+Z: B=W/S/N one component, D=W/E/S one
        // component, J has TWO disjoint components W<->E and N<->S, T is open.
        cache.set(IVec3::new(2, 0, -1), Metadata { connectivity: component(&[0, 4, 5]), ..Default::default() });
        cache.set(IVec3::new(1, 0, -2), Metadata { connectivity: component(&[0, 1, 5]), ..Default::default() });
        cache.set(IVec3::new(2, 0, -2), Metadata { connectivity: Connectivity(component(&[0, 1]).0 | component(&[4, 5]).0), ..Default::default() });
        cache.set(IVec3::new(2, 0, -3), Metadata::default());
        let eye = Some(DVec3::new(8.5, 8.5, 8.5));
        assert!(cache.prepare(eye, 64.0, true, true));
        assert!(cache.visible(IVec3::new(2, 0, -3)), "T reached through B + J's second entry");
        // Seal B: the path through D still reaches J's west face, but J's N<->S
        // component cannot get a -Z exit from one incoming face.
        cache.set(IVec3::new(2, 0, -1), closed);
        assert!(cache.prepare(eye, 64.0, true, true));
        assert!(!cache.visible(IVec3::new(2, 0, -3)), "lost second entry seals T");
        cache.set(IVec3::new(2, 0, -1), Metadata { connectivity: component(&[0, 4, 5]), ..Default::default() });
        assert!(cache.prepare(eye, 64.0, true, true));
        assert!(cache.visible(IVec3::new(2, 0, -3)));
    }

    #[test]
    fn negative_coordinates_and_diagonal_paths() {
        let mut cache = Cache::default();
        // A 3x3 plate seals the target: a lone CLOSED section cannot, because the
        // 26-neighbour rule deliberately leaks around corners (conservative).
        for y in -1..=1 {
            for x in -1..=1 {
                cache.set(IVec3::new(x, y, -2), Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
            }
        }
        cache.set(IVec3::new(0, 0, -3), Metadata::default());
        assert!(cache.prepare(Some(DVec3::new(-8.5, -8.5, -8.5)), 192.0, true, true));
        assert!(cache.visible(IVec3::new(0, 0, -2)));
        assert!(!cache.visible(IVec3::new(0, 0, -3)), "sealed behind the plate");
        for y in -1..=1 {
            for x in -1..=1 {
                cache.set(IVec3::new(x, y, -2), Metadata::default());
            }
        }
        assert!(cache.prepare(Some(DVec3::new(-8.5, -8.5, -8.5)), 192.0, true, true));
        assert!(cache.visible(IVec3::new(0, 0, -3)));
        assert!(cache.visible(IVec3::new(4, 4, 4)), "absent metadata stays visible");
        assert!(cache.visible(IVec3::new(0, 0, -500)), "outside the cube stays visible");
    }

    #[test]
    fn queries_fail_open_on_extreme_inputs() {
        let mut cache = Cache::default();
        cache.set(IVec3::new(0, 0, -1), Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
        cache.set(IVec3::new(0, 0, -2), Metadata::default());
        for distance in [f32::MAX, 1e10, f32::NAN, f32::INFINITY, 0.0, -1.0] {
            cache.prepare(Some(DVec3::new(8.5, 8.5, 8.5)), distance, true, true);
            assert!(cache.visible(IVec3::new(0, 0, -2)), "distance {distance} must fail open");
        }
        for eye in [DVec3::NAN, DVec3::splat(f64::INFINITY), DVec3::splat(1e18), DVec3::new(f64::from(i32::MAX) * 16.0, 0.0, 0.0)] {
            cache.prepare(Some(eye), 192.0, true, true);
            assert!(cache.visible(IVec3::new(0, 0, -2)), "eye {eye} must fail open");
        }
        // Extreme positions never panic the range check.
        assert!(cache.prepare(Some(DVec3::new(8.5, 8.5, 8.5)), 192.0, true, true));
        assert!(cache.visible(IVec3::new(i32::MAX, i32::MAX, i32::MAX)));
        assert!(cache.visible(IVec3::new(i32::MIN, i32::MIN, i32::MIN)));
        // Same-size rebuilds keep scratch capacity; hit does no work.
        let cap = cache.nodes.capacity();
        cache.set(IVec3::new(0, 0, -2), Metadata { bounded: false, ..Default::default() });
        assert!(cache.prepare(Some(DVec3::new(8.5, 8.5, 8.5)), 192.0, true, true));
        assert_eq!(cache.nodes.capacity(), cap, "same cube size reuses scratch");
        assert!(!cache.prepare(Some(DVec3::new(8.5, 8.5, 8.5)), 192.0, true, true));
        // Source node tried all 26 neighbour directions during traversal.
        cache.set(IVec3::new(0, 0, -2), Metadata::default());
        assert!(cache.prepare(Some(DVec3::new(8.5, 8.5, 8.5)), 192.0, true, true));
        let r = ((192.0f32 + 16.0 + SECTION_RADIUS) / 16.0).ceil() as i32 + 2;
        let w = (2 * r + 1) as usize;
        let s = r as usize;
        assert_eq!(cache.nodes[((s * w + s) * w) + s].sent, (1 << 27) - 1 - (1 << 13), "source must send every neighbour direction");
    }

    #[test]
    fn traversal_handles_integer_edges_and_distant_metadata() {
        // Exercise valid traversals at both integer limits, not merely rejection
        // of an out-of-range camera. Intermediate sums must stay in range too.
        let distance = 16.0;
        let radius = ((f64::from(distance) + 16.0 + f64::from(SECTION_RADIUS)) / 16.0).ceil() as i32 + 2;
        for edge in [i32::MIN + radius, i32::MAX - radius] {
            let source = IVec3::splat(edge);
            let wall = source - IVec3::Z;
            let target = source - IVec3::Z * 2;
            let mut cache = Cache::default();
            cache.set(wall, Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
            cache.set(target, Metadata::default());
            cache.set(IVec3::splat(i32::MIN), Metadata::default());
            cache.set(IVec3::splat(i32::MAX), Metadata::default());
            assert!(cache.prepare(Some(source.as_dvec3() * 16.0 + DVec3::splat(8.5)), distance, true, true));
            assert!(cache.visible(wall));
            assert!(!cache.visible(target));
        }
    }

    #[test]
    fn camera_crossing_rebuilds() {
        let mut cache = Cache::default();
        cache.set(IVec3::new(0, 0, -1), Metadata { connectivity: Connectivity::CLOSED, ..Default::default() });
        cache.set(IVec3::new(0, 0, -2), Metadata::default());
        assert!(cache.prepare(Some(DVec3::new(8.5, 8.5, 8.5)), 192.0, true, true));
        assert!(!cache.visible(IVec3::new(0, 0, -2)));
        // Crossing one block into the wall section changes the source.
        assert!(cache.prepare(Some(DVec3::new(8.5, 8.5, -0.5)), 192.0, true, true));
        assert!(cache.visible(IVec3::new(0, 0, -2)), "target is a wall neighbour from inside");
    }
}
