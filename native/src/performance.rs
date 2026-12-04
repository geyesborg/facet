use std::fmt;
use std::time::{Duration, Instant};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SkipReason {
    Timeout,
    Occluded,
    Outdated,
    Lost,
    Validation,
    /// Not an acquire failure: the armed transition gate held the frame.
    Held,
}

pub fn acquired(texture: wgpu::CurrentSurfaceTexture) -> Result<wgpu::SurfaceTexture, SkipReason> {
    match texture {
        wgpu::CurrentSurfaceTexture::Success(frame) | wgpu::CurrentSurfaceTexture::Suboptimal(frame) => Ok(frame),
        wgpu::CurrentSurfaceTexture::Timeout => Err(SkipReason::Timeout),
        wgpu::CurrentSurfaceTexture::Occluded => Err(SkipReason::Occluded),
        wgpu::CurrentSurfaceTexture::Outdated => Err(SkipReason::Outdated),
        wgpu::CurrentSurfaceTexture::Lost => Err(SkipReason::Lost),
        wgpu::CurrentSurfaceTexture::Validation => Err(SkipReason::Validation),
    }
}

#[derive(Clone, Copy, Debug)]
pub enum DrawOutcome {
    Presented { drawn: usize },
    Skipped(SkipReason),
}

#[derive(Clone, Copy, Debug)]
pub struct DrawResult {
    pub outcome: DrawOutcome,
    pub acquire: Duration,
}

#[derive(Clone, Copy, Debug)]
pub struct Snapshot {
    pub sequence: u64,
    pub received: Instant,
}

#[derive(Default)]
pub struct FrameTimes {
    pub feed: Duration,
    pub prepare: Duration,
    pub draw: Duration,
}

/// ~8KiB of bins — boxed so `Window` (~14 of these) stays small enough to
/// default-build on test threads' smaller stacks.
pub struct Distribution {
    bins: Box<[u64; 1025]>,
    count: u64,
    total_ns: u128,
    max_ns: u64,
}

impl Default for Distribution {
    fn default() -> Self {
        Self { bins: Box::new([0; 1025]), count: 0, total_ns: 0, max_ns: 0 }
    }
}

impl Distribution {
    pub fn record(&mut self, duration: Duration) {
        let ns = duration.as_nanos().min(u128::from(u64::MAX)) as u64;
        let bin = if ns == 0 {
            0
        } else {
            let exponent = ns.ilog2();
            let offset = ((u128::from(ns) - (1u128 << exponent)) * 16) >> exponent;
            1 + exponent as usize * 16 + offset as usize
        };
        self.bins[bin] += 1;
        self.count += 1;
        self.total_ns += u128::from(ns);
        self.max_ns = self.max_ns.max(ns);
    }

    pub fn mean_ms(&self) -> Option<f64> {
        (self.count != 0).then(|| self.total_ns as f64 / self.count as f64 / 1_000_000.0)
    }

    pub fn count(&self) -> u64 {
        self.count
    }

    fn merge(&mut self, other: Self) {
        for (target, source) in self.bins.iter_mut().zip(other.bins.iter()) {
            *target += source;
        }
        self.count += other.count;
        self.total_ns += other.total_ns;
        self.max_ns = self.max_ns.max(other.max_ns);
    }

    pub fn p99_ms(&self) -> Option<f64> {
        if self.count == 0 {
            return None;
        }
        let target = (u128::from(self.count) * 99).div_ceil(100) as u64;
        let mut count = 0;
        for (i, bin) in self.bins.iter().enumerate() {
            count += bin;
            if count >= target {
                let upper = if i == 0 {
                    0
                } else {
                    let exponent = (i - 1) / 16;
                    let sub = (i - 1) % 16;
                    (1u128 << exponent) + (((sub + 1) as u128 * (1u128 << exponent)).div_ceil(16)) - 1
                };
                return Some(upper.min(u128::from(self.max_ns)) as f64 / 1_000_000.0);
            }
        }
        unreachable!()
    }
}

impl fmt::Display for Distribution {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match (self.mean_ms(), self.p99_ms()) {
            (Some(mean), Some(p99)) => write!(f, "{mean:.3}/{p99:.3}/{:.3}", self.max_ns as f64 / 1_000_000.0),
            _ => f.write_str("n/a"),
        }
    }
}

#[derive(Default)]
pub struct Window {
    pub attempts: u64,
    pub presentations: u64,
    pub skipped: [u64; 6],
    pub snapshots: u64,
    pub fresh: u64,
    pub reused: u64,
    pub missing: u64,
    /// Feed records decoded this window, and consumed ring bytes (records +
    /// padding + corrupt regions).
    pub records: u64,
    pub bytes: u64,
    /// Ring framing failures — Java rescues with a full resend.
    pub corrupt: u64,
    /// Records that framed fine but were rejected while decoding — Java
    /// invalidates dedup caches so they re-emit.
    pub invalid: u64,
    /// Per-frame lane records and frame commits dropped by coalescing when
    /// several Java frames drained at once (only the last draws).
    pub coalesced: u64,
    pub intervals: Distribution,
    pub work: Distribution,
    pub feed: Distribution,
    pub prepare: Distribution,
    pub draw: Distribution,
    pub acquire: Distribution,
    pub gpu: Distribution,
    pub gpu_encoder: Distribution,
    pub gpu_through_present: Distribution,
    pub gpu_after_encoder: Distribution,
    /// CPU phases inside `draw`: prepare, encode, queue-submit, present —
    /// then the prepare sub-parts: cull sweep, entity staging, GUI staging.
    pub draw_phases: [Distribution; 7],
    /// Opt-in per-section encode timings (sky, opaque, entities, overlay,
    /// translucent, gui, post) when the `profileencode` debug token is set.
    pub encode_parts: [Distribution; 7],
}

pub struct Report {
    pub elapsed: Duration,
    pub window: Window,
    pub snapshot_age: Option<Duration>,
}

impl Report {
    pub fn merge(&mut self, other: Self) {
        self.elapsed += other.elapsed;
        self.snapshot_age = other.snapshot_age;
        let a = &mut self.window;
        let b = other.window;
        a.attempts += b.attempts;
        a.presentations += b.presentations;
        for (target, source) in a.skipped.iter_mut().zip(b.skipped) {
            *target += source;
        }
        a.snapshots += b.snapshots;
        a.fresh += b.fresh;
        a.reused += b.reused;
        a.missing += b.missing;
        a.records += b.records;
        a.bytes += b.bytes;
        a.corrupt += b.corrupt;
        a.invalid += b.invalid;
        a.coalesced += b.coalesced;
        a.intervals.merge(b.intervals);
        a.work.merge(b.work);
        a.feed.merge(b.feed);
        a.prepare.merge(b.prepare);
        a.draw.merge(b.draw);
        a.acquire.merge(b.acquire);
        a.gpu.merge(b.gpu);
        a.gpu_encoder.merge(b.gpu_encoder);
        a.gpu_through_present.merge(b.gpu_through_present);
        a.gpu_after_encoder.merge(b.gpu_after_encoder);
        for (target, source) in a.draw_phases.iter_mut().zip(b.draw_phases) {
            target.merge(source);
        }
        for (target, source) in a.encode_parts.iter_mut().zip(b.encode_parts) {
            target.merge(source);
        }
    }

    pub fn rate(&self, count: u64) -> f64 {
        count as f64 / self.elapsed.as_secs_f64()
    }

    pub fn title(&self, drawn: usize, meshes: usize, pending: usize) -> String {
        let p99 = self.window.intervals.p99_ms().map_or_else(|| "n/a".into(), |ms| format!("{ms:.2}"));
        format!(
            "Rust Vulkan (debug view) | {:.0} game fps | {:.0} presents/s | p99~ {p99} ms | {} skipped | {drawn}/{meshes} meshes, {pending} pending",
            self.rate(self.window.snapshots), self.rate(self.window.presentations), self.window.skipped.iter().sum::<u64>(),
        )
    }
}

impl fmt::Display for Report {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let w = &self.window;
        let age = self.snapshot_age.map_or_else(|| "n/a".into(), |d| format!("{:.3} ms", d.as_secs_f64() * 1000.0));
        write!(f,
            "perf ({:.2}s window): {:.1} present requests/s, {} attempts; skips timeout/occluded/outdated/lost/validation/held {:?}; \
             intervals ms mean/p99~/max {}; CPU wall ms mean/p99~/max work [{}], feed [{}], world-prep [{}], draw-submit incl.acquire [{}], acquire [{}]; \
             draw phases CPU ms (within draw-submit) prepare [{}], encode [{}], queue-submit [{}], present [{}]; \
             prepare split ms cull [{}], entity [{}], gui [{}]; \
             game frames (entity snapshots) {:.1}/s, fresh/reused/missing presentations {}/{}/{}, latest since native receipt {}; \
             consumed feed {:.3} MiB/s, {:.1} records/s, {} corrupt, {} invalid, {:.0}/s coalesced; sampled GPU draw-pass ms [{}], {} samples (target 1/16 submissions); sampled GPU draw-encoder ms [{}], {} samples (excludes uploads/presentation); sampled GPU draw-through-present-transition ms [{}], {} samples; paired GPU after-encoder tail ms [{}], {} samples (includes transition/boundary/scheduling, excludes OS presentation and display)",
            self.elapsed.as_secs_f64(), self.rate(w.presentations), w.attempts, w.skipped,
            w.intervals, w.work, w.feed, w.prepare, w.draw, w.acquire,
            w.draw_phases[0], w.draw_phases[1], w.draw_phases[2], w.draw_phases[3],
            w.draw_phases[4], w.draw_phases[5], w.draw_phases[6],
            self.rate(w.snapshots), w.fresh, w.reused, w.missing, age,
            self.rate(w.bytes) / 1_048_576.0, self.rate(w.records), w.corrupt, w.invalid, self.rate(w.coalesced), w.gpu, w.gpu.count,
            w.gpu_encoder, w.gpu_encoder.count,
            w.gpu_through_present, w.gpu_through_present.count, w.gpu_after_encoder, w.gpu_after_encoder.count,
        )?;
        if w.encode_parts.iter().any(|d| d.count() > 0) {
            write!(f,
                "; encode split ms sky [{}], opaque [{}], entities [{}], overlay [{}], translucent [{}], gui [{}], post [{}]",
                w.encode_parts[0], w.encode_parts[1], w.encode_parts[2], w.encode_parts[3],
                w.encode_parts[4], w.encode_parts[5], w.encode_parts[6],
            )?;
        }
        Ok(())
    }
}

#[derive(Default)]
pub struct Performance {
    since: Option<Instant>,
    last_present: Option<Instant>,
    last_snapshot: Option<u64>,
    pub window: Window,
}

impl Performance {
    pub fn begin_frame(&mut self, now: Instant) {
        self.since.get_or_insert(now);
    }

    pub fn record(&mut self, now: Instant, result: DrawResult, times: FrameTimes, snapshot: Option<Snapshot>) {
        let w = &mut self.window;
        w.attempts += 1;
        w.work.record(times.feed + times.prepare + times.draw);
        w.feed.record(times.feed);
        w.prepare.record(times.prepare);
        w.draw.record(times.draw);
        w.acquire.record(result.acquire);
        match result.outcome {
            DrawOutcome::Skipped(reason) => w.skipped[reason as usize] += 1,
            DrawOutcome::Presented { .. } => {
                w.presentations += 1;
                if let Some(previous) = self.last_present.replace(now) {
                    w.intervals.record(now.saturating_duration_since(previous));
                }
                match snapshot {
                    Some(snapshot) if self.last_snapshot == Some(snapshot.sequence) => w.reused += 1,
                    Some(_) => w.fresh += 1,
                    None => w.missing += 1,
                }
                self.last_snapshot = snapshot.map(|s| s.sequence);
            }
        }
    }

    pub fn report(&mut self, now: Instant, snapshot: Option<Snapshot>) -> Option<Report> {
        let elapsed = now.saturating_duration_since(self.since?);
        if elapsed < Duration::from_secs(1) {
            return None;
        }
        self.since = Some(now);
        Some(Report {
            elapsed, window: std::mem::take(&mut self.window),
            snapshot_age: snapshot.map(|s| now.saturating_duration_since(s.received)),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn draw_phase_timings_survive_window_aggregation_and_reset() {
        let start = Instant::now();
        let mut perf = Performance::default();
        perf.begin_frame(start);
        perf.window.gpu_encoder.record(Duration::from_millis(4));
        perf.window.gpu_through_present.record(Duration::from_millis(5));
        perf.window.gpu_after_encoder.record(Duration::from_millis(1));
        for (i, phase) in perf.window.draw_phases.iter_mut().enumerate() {
            phase.record(Duration::from_millis(i as u64 + 1));
        }
        let mut report = perf.report(start + Duration::from_secs(1), None).unwrap();
        assert!(perf.window.draw_phases.iter().all(|p| p.count == 0));
        assert_eq!(perf.window.gpu_encoder.count, 0);
        assert_eq!(perf.window.gpu_through_present.count, 0);
        assert_eq!(perf.window.gpu_after_encoder.count, 0);
        perf.window.gpu_encoder.record(Duration::from_millis(6));
        perf.window.gpu_through_present.record(Duration::from_millis(9));
        perf.window.gpu_after_encoder.record(Duration::from_millis(3));
        for (i, phase) in perf.window.draw_phases.iter_mut().enumerate() {
            phase.record(Duration::from_millis(i as u64 + 3));
        }
        report.merge(perf.report(start + Duration::from_secs(2), None).unwrap());
        for (i, phase) in report.window.draw_phases.iter().enumerate() {
            assert_eq!(phase.count, 2);
            assert_eq!(phase.mean_ms(), Some(i as f64 + 2.0));
        }
        assert!(report.to_string().contains("draw phases CPU ms (within draw-submit)"));
        assert_eq!(report.window.gpu_encoder.count, 2);
        assert_eq!(report.window.gpu_encoder.mean_ms(), Some(5.0));
        assert!(report.to_string().contains("sampled GPU draw-encoder ms"));
        assert_eq!(report.window.gpu_through_present.count, 2);
        assert_eq!(report.window.gpu_through_present.mean_ms(), Some(7.0));
        assert_eq!(report.window.gpu_after_encoder.count, 2);
        assert_eq!(report.window.gpu_after_encoder.mean_ms(), Some(2.0));
        assert!(report.to_string().contains("excludes OS presentation and display"));
    }

    fn presented() -> DrawResult {
        DrawResult { outcome: DrawOutcome::Presented { drawn: 0 }, acquire: Duration::ZERO }
    }

    #[test]
    fn all_surface_failures_count_as_skips_not_frames() {
        let start = Instant::now();
        let mut perf = Performance::default();
        perf.begin_frame(start);
        for texture in [
            wgpu::CurrentSurfaceTexture::Timeout, wgpu::CurrentSurfaceTexture::Occluded,
            wgpu::CurrentSurfaceTexture::Outdated, wgpu::CurrentSurfaceTexture::Lost,
            wgpu::CurrentSurfaceTexture::Validation,
        ] {
            let reason = acquired(texture).unwrap_err();
            perf.record(start, DrawResult { outcome: DrawOutcome::Skipped(reason), acquire: Duration::ZERO }, FrameTimes::default(), None);
        }
        let report = perf.report(start + Duration::from_secs(1), None).unwrap();
        assert_eq!(report.window.presentations, 0);
        assert_eq!(report.window.skipped, [1, 1, 1, 1, 1, 0]);
        assert_eq!(report.window.attempts, 5);
        assert_eq!(report.window.intervals.p99_ms(), None);
        assert!(report.title(0, 0, 0).contains("0 presents/s"));
        assert!(report.title(0, 0, 0).contains("0 game fps"));
        assert!(report.title(0, 0, 0).contains("5 skipped"));
    }

    #[test]
    fn rates_include_first_frame_work_and_zero_mesh_frames_are_real_presentations() {
        let start = Instant::now();
        let mut perf = Performance::default();
        perf.begin_frame(start);
        let times = FrameTimes { feed: Duration::from_millis(100), prepare: Duration::from_millis(200), draw: Duration::from_millis(300) };
        perf.record(start + Duration::from_millis(600), presented(), times, None);
        assert!(perf.report(start + Duration::from_millis(999), None).is_none());
        perf.record(start + Duration::from_secs(1), presented(), FrameTimes::default(), None);
        let report = perf.report(start + Duration::from_secs(1), None).unwrap();
        assert_eq!(report.rate(report.window.presentations), 2.0);
        assert_eq!(report.window.work.mean_ms(), Some(300.0));
        assert_eq!(report.window.intervals.mean_ms(), Some(400.0));
        assert_eq!(report.window.missing, 2);
        assert_eq!(perf.window.attempts, 0);
    }

    #[test]
    fn presentation_gaps_and_snapshot_identity_survive_reporting_windows() {
        let start = Instant::now();
        let snapshot = Snapshot { sequence: 1, received: start };
        let mut perf = Performance::default();
        perf.begin_frame(start);
        perf.record(start, presented(), FrameTimes::default(), Some(snapshot));
        perf.record(start + Duration::from_secs(1), DrawResult {
            outcome: DrawOutcome::Skipped(SkipReason::Timeout), acquire: Duration::from_secs(1),
        }, FrameTimes { draw: Duration::from_secs(1), ..Default::default() }, Some(Snapshot { sequence: 2, ..snapshot }));
        let first = perf.report(start + Duration::from_secs(1), Some(snapshot)).unwrap();
        assert_eq!(first.window.fresh, 1);
        assert_eq!(first.snapshot_age, Some(Duration::from_secs(1)));
        perf.record(start + Duration::from_secs(2), presented(), FrameTimes::default(), Some(snapshot));
        let second = perf.report(start + Duration::from_secs(2), Some(snapshot)).unwrap();
        assert_eq!(second.window.intervals.mean_ms(), Some(2000.0));
        assert_eq!(second.window.fresh, 0);
        assert_eq!(second.window.reused, 1);
        perf.record(start + Duration::from_secs(3), presented(), FrameTimes::default(), Some(Snapshot { sequence: 2, ..snapshot }));
        assert_eq!(perf.window.fresh, 1);
    }

    #[test]
    fn histograms_are_bounded_and_preserve_spikes_without_sample_truncation() {
        let mut stats = Distribution::default();
        assert_eq!(stats.to_string(), "n/a");
        for _ in 0..100_000 {
            stats.record(Duration::from_micros(600));
        }
        for _ in 0..2000 {
            stats.record(Duration::from_millis(100));
        }
        assert_eq!(stats.count, 102_000);
        assert!((100.0..=106.25).contains(&stats.p99_ms().unwrap()));
        assert_eq!(stats.max_ns, 100_000_000);
        assert_eq!(stats.bins.iter().sum::<u64>(), stats.count);
        for ns in [0, 1, 2, 15, 16, 17, 31, 32, 33, 1024, 600_000, 3_600_000, u64::MAX] {
            let mut stats = Distribution::default();
            for _ in 0..99 {
                stats.record(Duration::from_nanos(ns));
            }
            stats.record(Duration::from_nanos(u64::MAX));
            let upper_ns = stats.p99_ms().unwrap() * 1_000_000.0;
            assert!(upper_ns + 0.001 >= ns as f64);
            assert!(upper_ns <= ns as f64 * 1.0625 + 1.0);
        }
    }

    #[test]
    fn log_aggregation_keeps_every_window_including_stalls_and_skips() {
        let start = Instant::now();
        let mut perf = Performance::default();
        perf.begin_frame(start);
        perf.window.snapshots = 1;
        perf.window.gpu.record(Duration::from_millis(2));
        perf.record(start, presented(), FrameTimes { draw: Duration::from_millis(2), ..Default::default() }, None);
        let mut combined = perf.report(start + Duration::from_secs(1), None).unwrap();
        perf.window.gpu.record(Duration::from_millis(3));
        perf.window.records += 1;
        perf.window.bytes += 4096;
        perf.record(start + Duration::from_secs(1), DrawResult {
            outcome: DrawOutcome::Skipped(SkipReason::Occluded), acquire: Duration::ZERO,
        }, FrameTimes { feed: Duration::from_millis(100), ..Default::default() }, None);
        perf.record(start + Duration::from_secs(2), presented(), FrameTimes::default(), None);
        let snapshot = Snapshot { sequence: 1, received: start + Duration::from_secs(1) };
        combined.merge(perf.report(start + Duration::from_secs(2), Some(snapshot)).unwrap());
        assert_eq!(combined.elapsed, Duration::from_secs(2));
        assert_eq!(combined.rate(combined.window.presentations), 1.0);
        assert_eq!(combined.window.attempts, 3);
        assert_eq!(combined.window.skipped[SkipReason::Occluded as usize], 1);
        assert_eq!(combined.window.work.mean_ms(), Some(34.0));
        assert_eq!(combined.window.work.p99_ms(), Some(100.0));
        assert_eq!(combined.window.intervals.mean_ms(), Some(2000.0));
        assert_eq!(combined.window.bytes, 4096);
        assert_eq!(combined.window.gpu.count, 2);
        assert_eq!(combined.window.gpu.mean_ms(), Some(2.5));
        assert_eq!(combined.snapshot_age, Some(Duration::from_secs(1)));
    }

    #[test]
    fn fresh_reused_and_missing_images_are_distinct_from_received_snapshots() {
        let start = Instant::now();
        let mut perf = Performance::default();
        perf.begin_frame(start);
        perf.window.records = 2;
        perf.window.bytes = 3072;
        perf.window.snapshots = 4;
        let snapshot = Snapshot { sequence: 4, received: start };
        perf.record(start, presented(), FrameTimes::default(), Some(snapshot));
        perf.record(start, presented(), FrameTimes::default(), Some(snapshot));
        perf.record(start, presented(), FrameTimes::default(), None);
        let report = perf.report(start + Duration::from_secs(1), None).unwrap();
        assert_eq!((report.window.fresh, report.window.reused, report.window.missing), (1, 1, 1));
        assert_eq!(report.rate(report.window.snapshots), 4.0);
        assert_eq!(report.window.bytes, 3072);
        assert_eq!(report.window.records, 2);
        assert_eq!(report.snapshot_age, None);
        assert!(report.to_string().contains("sampled GPU draw-pass ms [n/a], 0 samples"));
    }
}
