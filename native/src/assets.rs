//! Reads game assets straight from the jars and folders Java listed (resource packs, mod
//! sources, the vanilla client jar), highest priority first, the same layering the game's
//! resource manager uses.

use std::collections::BTreeSet;
use std::fs::File;
use std::io::{BufReader, Read};
use std::path::{Path, PathBuf};

use zip::ZipArchive;

enum Root {
    Zip(Box<ZipArchive<BufReader<File>>>),
    Dir(PathBuf),
}

pub struct Assets {
    roots: Vec<(String, Root)>,
}

impl Assets {
    /// Opens every root that exists and is readable; others are logged and skipped.
    pub fn open(paths: &[String]) -> Self {
        let mut roots = Vec::new();
        for path in paths {
            let p = Path::new(path);
            let root = if p.is_dir() {
                Ok(Root::Dir(p.to_path_buf()))
            } else {
                File::open(p)
                    .map_err(|e| e.to_string())
                    .and_then(|f| ZipArchive::new(BufReader::new(f)).map_err(|e| e.to_string()))
                    .map(|z| Root::Zip(Box::new(z)))
            };
            match root {
                Ok(root) => roots.push((path.clone(), root)),
                Err(err) => log::warn!(target: "rustvulkan", "skipping asset root {path}: {err}"),
            }
        }
        Self { roots }
    }

    /// The highest-priority copy of `path` (e.g. `assets/minecraft/blockstates/stone.json`).
    pub fn read(&mut self, path: &str) -> Option<Vec<u8>> {
        for (_, root) in &mut self.roots {
            let found = match root {
                Root::Zip(zip) => zip.by_name(path).ok().and_then(|mut f| {
                    let mut bytes = Vec::with_capacity(f.size() as usize);
                    f.read_to_end(&mut bytes).ok().map(|_| bytes)
                }),
                Root::Dir(dir) => std::fs::read(dir.join(path)).ok(),
            };
            if found.is_some() {
                return found;
            }
        }
        None
    }

    /// Every path in any root that starts with `prefix` and ends with `suffix`, deduplicated.
    pub fn list(&self, prefix: &str, suffix: &str) -> BTreeSet<String> {
        let mut out = BTreeSet::new();
        for (_, root) in &self.roots {
            match root {
                Root::Zip(zip) => out.extend(
                    zip.file_names()
                        .filter_map(Result::ok)
                        .filter(|n| n.starts_with(prefix) && n.ends_with(suffix))
                        .map(|n| n.into_owned()),
                ),
                Root::Dir(dir) => walk(dir, dir, &mut |rel| {
                    if rel.starts_with(prefix) && rel.ends_with(suffix) {
                        out.insert(rel.to_string());
                    }
                }),
            }
        }
        out
    }
}

/// Visits every file under `dir` with its `/`-separated path relative to `base`.
fn walk(base: &Path, dir: &Path, visit: &mut impl FnMut(&str)) {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            walk(base, &path, visit);
        } else if let Ok(rel) = path.strip_prefix(base) {
            visit(&rel.to_string_lossy().replace('\\', "/"));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn higher_roots_win_and_listing_merges() {
        let tmp = std::env::temp_dir().join(format!("rv-assets-test-{}", std::process::id()));
        let (high, low) = (tmp.join("high"), tmp.join("low"));
        for (root, name, body) in [
            (&high, "assets/minecraft/textures/blocks/stone.png", "high"),
            (&low, "assets/minecraft/textures/blocks/stone.png", "low"),
            (&low, "assets/minecraft/textures/blocks/dirt.png", "low"),
        ] {
            let file = root.join(name);
            std::fs::create_dir_all(file.parent().unwrap()).unwrap();
            std::fs::File::create(file).unwrap().write_all(body.as_bytes()).unwrap();
        }
        let mut assets = Assets::open(&[
            high.to_string_lossy().into_owned(),
            low.to_string_lossy().into_owned(),
            tmp.join("missing.jar").to_string_lossy().into_owned(),
        ]);
        assert_eq!(assets.read("assets/minecraft/textures/blocks/stone.png").unwrap(), b"high");
        assert_eq!(assets.read("assets/minecraft/textures/blocks/dirt.png").unwrap(), b"low");
        assert!(assets.read("assets/minecraft/textures/blocks/gold.png").is_none());
        assert_eq!(assets.list("assets/minecraft/textures/", ".png").len(), 2);
        std::fs::remove_dir_all(tmp).unwrap();
    }
}
