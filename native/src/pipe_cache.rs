//! Off-thread render-pipeline compilation: `create_render_pipeline` is a
//! synchronous driver call (observed ~10-30 ms on this adapter), so first-use
//! pipeline variants used to stall `prepare` mid-frame. `wgpu::Device` is
//! `Send + Sync`, so the compile is moved to a blocked worker thread instead;
//! a draw whose variant is still in flight skips it until the pipeline lands.

use std::hash::Hash;
use std::sync::mpsc;

use rustc_hash::FxHashMap;

type MakePipeline = Box<dyn FnOnce(&wgpu::Device) -> wgpu::RenderPipeline + Send>;

// The test build compiles inline (see `device`): the worker channels go unused there.
#[cfg_attr(test, allow(dead_code))]
pub(crate) struct PipeCompiler<K> {
    jobs: mpsc::Sender<(K, MakePipeline)>,
    done: mpsc::Receiver<(K, wgpu::RenderPipeline)>,
    /// Keys already queued: repeats don't resend, misses draw nothing until
    /// `drain` delivers them.
    pending: rustc_hash::FxHashSet<K>,
    /// Unit tests render a single frame: they compile inline, so the frame
    /// they read back has every pipeline (production skips in-flight ones).
    #[cfg(test)]
    device: wgpu::Device,
}

impl<K: Copy + Eq + Hash + Send + 'static> PipeCompiler<K> {
    pub(crate) fn new(device: &wgpu::Device, name: &'static str) -> Self {
        let (jobs, queue) = mpsc::channel::<(K, MakePipeline)>();
        let (done, rx) = mpsc::channel::<(K, wgpu::RenderPipeline)>();
        let worker_device = device.clone();
        std::thread::Builder::new()
            .name(name.to_string())
            .spawn(move || {
                while let Ok((key, make)) = queue.recv() {
                    if done.send((key, make(&worker_device))).is_err() {
                        return;
                    }
                }
            })
            .expect("pipeline compiler thread");
        Self {
            jobs, done: rx, pending: Default::default(),
            #[cfg(test)]
            device: device.clone(),
        }
    }

    /// `map[key]` absent → compile it off-thread; the caller draws nothing for
    /// the variant this frame (every draw site already `.get()`s gracefully).
    pub(crate) fn ensure(&mut self, map: &mut FxHashMap<K, wgpu::RenderPipeline>, key: K,
            make: impl FnOnce(&wgpu::Device) -> wgpu::RenderPipeline + Send + 'static) {
        #[cfg(test)]
        {
            map.entry(key).or_insert_with(|| make(&self.device));
        }
        #[cfg(not(test))]
        {
            let _ = &map;
            if self.pending.insert(key) {
                let _ = self.jobs.send((key, Box::new(make)));
            }
        }
    }

    /// Absorbs completed pipelines into `map`.
    pub(crate) fn drain(&mut self, map: &mut FxHashMap<K, wgpu::RenderPipeline>) {
        while let Ok((key, pipe)) = self.done.try_recv() {
            self.pending.remove(&key);
            map.insert(key, pipe);
        }
    }
}
