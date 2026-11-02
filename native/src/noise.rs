//! Swamp grass colour, ported bit-exactly from 1.12: `BiomeSwamp.getGrassColorAtPos` samples
//! `Biome.GRASS_COLOR_NOISE = new NoiseGeneratorPerlin(new Random(2345L), 1)` and picks one of
//! two colours. Ported pieces: `java.util.Random`, `NoiseGeneratorSimplex` (2D),
//! `NoiseGeneratorPerlin`.

use std::sync::LazyLock;

const SWAMP_DARK: u32 = 5_011_004;
const SWAMP_LIGHT: u32 = 6_975_545;

/// `BiomeSwamp.getGrassColorAtPos` before Forge's colour event.
pub fn swamp_grass(x: i32, z: i32) -> u32 {
    static NOISE: LazyLock<Simplex> = LazyLock::new(|| Simplex::new(&mut JavaRandom::new(2345)));
    // NoiseGeneratorPerlin with one level is the simplex value itself (scale 1).
    if NOISE.value(f64::from(x) * 0.0225, f64::from(z) * 0.0225) < -0.1 { SWAMP_DARK } else { SWAMP_LIGHT }
}

/// `java.util.Random`.
pub(crate) struct JavaRandom(i64);

impl JavaRandom {
    const MULT: i64 = 0x5DEECE66D;
    const MASK: i64 = (1 << 48) - 1;

    pub(crate) fn new(seed: i64) -> Self {
        Self((seed ^ Self::MULT) & Self::MASK)
    }

    fn next(&mut self, bits: u32) -> i32 {
        self.0 = (self.0.wrapping_mul(Self::MULT).wrapping_add(0xB)) & Self::MASK;
        (self.0 >> (48 - bits)) as i32
    }

    pub(crate) fn next_float(&mut self) -> f32 {
        self.next(24) as f32 / (1u32 << 24) as f32
    }

    pub(crate) fn next_double(&mut self) -> f64 {
        let hi = i64::from(self.next(26)) << 27;
        (hi + i64::from(self.next(27))) as f64 * (1.0 / (1u64 << 53) as f64)
    }

    fn next_int(&mut self, bound: i32) -> i32 {
        if bound.isolate_lowest_one() == bound {
            return ((i64::from(bound) * i64::from(self.next(31))) >> 31) as i32;
        }
        loop {
            let bits = self.next(31);
            let val = bits % bound;
            if bits.wrapping_sub(val).wrapping_add(bound - 1) >= 0 {
                return val;
            }
        }
    }
}

const GRAD3: [[f64; 2]; 12] = [
    [1.0, 1.0], [-1.0, 1.0], [1.0, -1.0], [-1.0, -1.0],
    [1.0, 0.0], [-1.0, 0.0], [1.0, 0.0], [-1.0, 0.0],
    [0.0, 1.0], [0.0, -1.0], [0.0, 1.0], [0.0, -1.0],
];

/// `NoiseGeneratorSimplex` (only the 2D `getValue`, which ignores the offsets).
struct Simplex {
    p: [i32; 512],
}

impl Simplex {
    fn new(r: &mut JavaRandom) -> Self {
        // The constructor draws the three offsets first; 2D sampling doesn't use them.
        for _ in 0..3 {
            r.next_double();
        }
        let mut p = [0i32; 512];
        for (i, v) in p.iter_mut().take(256).enumerate() {
            *v = i as i32;
        }
        for l in 0..256 {
            let j = (r.next_int(256 - l as i32) + l as i32) as usize;
            p.swap(l, j);
            p[l + 256] = p[l];
        }
        Self { p }
    }

    fn value(&self, x: f64, y: f64) -> f64 {
        let sqrt3 = 3f64.sqrt();
        let f2 = 0.5 * (sqrt3 - 1.0);
        let g2 = (3.0 - sqrt3) / 6.0;
        let s = (x + y) * f2;
        let (i, j) = (fast_floor(x + s), fast_floor(y + s));
        let t = f64::from(i + j) * g2;
        let (x0, y0) = (x - (f64::from(i) - t), y - (f64::from(j) - t));
        let (i1, j1) = if x0 > y0 { (1, 0) } else { (0, 1) };
        let (x1, y1) = (x0 - f64::from(i1) + g2, y0 - f64::from(j1) + g2);
        let (x2, y2) = (x0 - 1.0 + 2.0 * g2, y0 - 1.0 + 2.0 * g2);
        let (ii, jj) = ((i & 255) as usize, (j & 255) as usize);
        let p = &self.p;
        let gi0 = (p[ii + p[jj] as usize] % 12) as usize;
        let gi1 = (p[ii + i1 as usize + p[jj + j1 as usize] as usize] % 12) as usize;
        let gi2 = (p[ii + 1 + p[jj + 1] as usize] % 12) as usize;
        let corner = |g: usize, x: f64, y: f64| {
            let t = 0.5 - x * x - y * y;
            // Same operation order as Minecraft (`t *= t; t * t * dot`), so rounding matches.
            let t2 = t * t;
            if t < 0.0 { 0.0 } else { t2 * t2 * (GRAD3[g][0] * x + GRAD3[g][1] * y) }
        };
        70.0 * (corner(gi0, x0, y0) + corner(gi1, x1, y1) + corner(gi2, x2, y2))
    }
}

/// `NoiseGeneratorSimplex.fastFloor`.
fn fast_floor(v: f64) -> i32 {
    if v > 0.0 { v as i32 } else { v as i32 - 1 }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn matches_minecraft_bit_for_bit() {
        // From jshell against the 1.12.2 jar: NoiseGeneratorPerlin(new Random(2345), 1).getValue(x * 0.0225, z * 0.0225).
        let noise = Simplex::new(&mut JavaRandom::new(2345));
        for (x, z, bits) in [
            (0, 0, 0i64),
            (1, 2, 4591615040460109497),
            (-17, 40, 4599845232399136999),
            (100, -250, -4622030993278325350),
            (-3001, 7777, -4619526701074490245),
            (123456, -654321, 4605640329082570255),
            (-1, -1, -4631671727167662383),
            (44, 44, 4602207034567791271),
        ] {
            let v = noise.value(f64::from(x) * 0.0225, f64::from(z) * 0.0225);
            assert_eq!(v.to_bits() as i64, bits, "({x}, {z}) gave {v}");
        }
        assert_eq!(swamp_grass(100, -250), SWAMP_DARK);
        assert_eq!(swamp_grass(1, 2), SWAMP_LIGHT);
    }
}
