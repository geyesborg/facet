pub const AVAILABLE: bool = cfg!(feature = "acquire-profile");

#[cfg(not(feature = "acquire-profile"))]
#[derive(Default)]
pub struct Profiler;

#[cfg(not(feature = "acquire-profile"))]
impl Profiler {
    pub fn measure<T>(&mut self, _enabled: bool, acquire: impl FnOnce() -> T) -> (T, std::time::Duration) {
        let start = std::time::Instant::now();
        let result = acquire();
        (result, start.elapsed())
    }

    pub fn report(&mut self) -> Option<String> {
        None
    }
}

#[cfg(feature = "acquire-profile")]
pub use enabled::Profiler;

#[cfg(feature = "acquire-profile")]
mod enabled {
    use std::sync::{Arc, Mutex};
    use std::time::{Duration, Instant};

    use tracing::{Dispatch, Event, Metadata, Subscriber, span::{Attributes, Id, Record}};
    use crate::{lock, performance::Distribution};

    #[derive(Clone, Copy, Default)]
    struct State {
        starts: [Option<Instant>; 2],
        references: [u64; 2],
        counts: [u64; 2],
        times: [Duration; 2],
        invalid: bool,
    }

    fn kind(metadata: &Metadata<'_>) -> Option<usize> {
        match (metadata.target(), metadata.name()) {
            ("wgpu_hal::vulkan::device", "Device::wait") => Some(0),
            ("wgpu_hal::vulkan::swapchain::native", "vkAcquireNextImageKHR") => Some(1),
            _ => None,
        }
    }

    struct Collector(Arc<Mutex<State>>);

    impl Subscriber for Collector {
        fn enabled(&self, metadata: &Metadata<'_>) -> bool {
            metadata.is_span() && kind(metadata).is_some()
        }

        fn register_callsite(&self, metadata: &'static Metadata<'static>) -> tracing::subscriber::Interest {
            if self.enabled(metadata) {
                tracing::subscriber::Interest::sometimes()
            } else {
                tracing::subscriber::Interest::never()
            }
        }

        fn new_span(&self, attributes: &Attributes<'_>) -> Id {
            let i = kind(attributes.metadata()).unwrap();
            let mut state = lock(&self.0);
            if state.references[i] != 0 {
                state.invalid = true;
            }
            state.references[i] += 1;
            Id::from_u64(i as u64 + 1)
        }

        fn record(&self, _span: &Id, _values: &Record<'_>) {}
        fn record_follows_from(&self, _span: &Id, _follows: &Id) {}
        fn event(&self, _event: &Event<'_>) {}

        fn enter(&self, span: &Id) {
            let i = span.into_u64() as usize - 1;
            let mut state = lock(&self.0);
            if state.starts.iter().any(Option::is_some) {
                state.invalid = true;
            }
            state.starts[i] = Some(Instant::now());
        }

        fn exit(&self, span: &Id) {
            let end = Instant::now();
            let i = span.into_u64() as usize - 1;
            let mut state = lock(&self.0);
            if let Some(start) = state.starts[i].take() {
                state.times[i] += end.duration_since(start);
                state.counts[i] += 1;
            } else {
                state.invalid = true;
            }
        }

        fn clone_span(&self, span: &Id) -> Id {
            lock(&self.0).references[span.into_u64() as usize - 1] += 1;
            span.clone()
        }

        fn try_close(&self, span: Id) -> bool {
            let i = span.into_u64() as usize - 1;
            let mut state = lock(&self.0);
            if state.references[i] == 0 {
                state.invalid = true;
                return true;
            }
            state.references[i] -= 1;
            state.references[i] == 0
        }
    }

    #[derive(Default)]
    struct Window {
        attempts: u64,
        matched: u64,
        total: Distribution,
        fence: Distribution,
        image: Distribution,
        other: Distribution,
    }

    impl Window {
        fn record(&mut self, total: Duration, state: State) {
            self.attempts += 1;
            let measured = state.times[0] + state.times[1];
            if state.invalid || state.counts != [1, 1] || state.references != [0, 0]
                || state.starts.iter().any(Option::is_some) || measured > total
            {
                return;
            }
            self.matched += 1;
            self.total.record(total);
            self.fence.record(state.times[0]);
            self.image.record(state.times[1]);
            self.other.record(total - measured);
        }
    }

    pub struct Profiler {
        dispatch: Dispatch,
        state: Arc<Mutex<State>>,
        window: Window,
        active: bool,
    }

    impl Default for Profiler {
        fn default() -> Self {
            let state = Arc::new(Mutex::new(State::default()));
            Self { dispatch: Dispatch::new(Collector(state.clone())), state, window: Window::default(), active: false }
        }
    }

    impl Profiler {
        pub fn measure<T>(&mut self, enabled: bool, acquire: impl FnOnce() -> T) -> (T, Duration) {
            if !enabled {
                self.active = false;
                let start = Instant::now();
                let result = acquire();
                return (result, start.elapsed());
            }
            if !self.active {
                tracing::dispatcher::with_default(&self.dispatch, tracing::callsite::rebuild_interest_cache);
                self.active = true;
            }
            *lock(&self.state) = State::default();
            let start = Instant::now();
            let result = tracing::dispatcher::with_default(&self.dispatch, acquire);
            let total = start.elapsed();
            self.window.record(total, *lock(&self.state));
            (result, total)
        }

        pub fn report(&mut self) -> Option<String> {
            if self.window.attempts == 0 {
                return None;
            }
            let w = std::mem::take(&mut self.window);
            Some(format!("acquire split matched {}/{} attempts; matched CPU ms mean/p99~/max total [{}], submission-fence scope [{}], image-acquire scope [{}], other/instrumentation [{}]; diagnostic build, not isolated driver timings",
                w.matched, w.attempts, w.total, w.fence, w.image, w.other))
        }
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        fn synthetic_scopes() {
            {
                let span = tracing::info_span!(target: "wgpu_hal::vulkan::device", "Device::wait");
                let _guard = span.enter();
            }
            {
                let span = tracing::info_span!(target: "wgpu_hal::vulkan::swapchain::native", "vkAcquireNextImageKHR");
                let _guard = span.enter();
            }
        }

        #[test]
        fn acquire_profile_accounts_only_complete_nonoverlapping_pairs() {
            let mut window = Window::default();
            let state = State { counts: [1, 1], times: [Duration::from_millis(2), Duration::from_millis(3)], ..State::default() };
            window.record(Duration::from_millis(10), state);
            assert_eq!(window.total.mean_ms(), Some(10.0));
            assert_eq!(window.fence.mean_ms(), Some(2.0));
            assert_eq!(window.image.mean_ms(), Some(3.0));
            assert_eq!(window.other.mean_ms(), Some(5.0));
            for bad in [
                State::default(), State { counts: [1, 0], ..state },
                State { counts: [2, 1], ..state }, State { invalid: true, ..state },
                State { references: [1, 0], ..state },
                State { starts: [Some(Instant::now()), None], ..state },
            ] {
                window.record(Duration::from_millis(10), bad);
            }
            window.record(Duration::from_millis(4), state);
            assert_eq!((window.matched, window.attempts), (1, 8));
            assert_eq!(window.total.mean_ms(), Some(10.0));
        }

        #[test]
        fn acquire_profile_is_scoped_disabled_and_reports_missing_coverage() {
            let mut profiler = Profiler::default();
            profiler.measure(false, synthetic_scopes);
            assert!(profiler.report().is_none());
            synthetic_scopes();
            profiler.measure(true, || {});
            let missing = profiler.report().unwrap();
            assert!(missing.contains("matched 0/1 attempts") && missing.contains("scope [n/a]"));
            let (result, _) = profiler.measure(true, || { synthetic_scopes(); 7 });
            assert_eq!(result, 7);
            assert!(profiler.report().unwrap().contains("matched 1/1 attempts"));
            assert!(profiler.report().is_none());
            profiler.measure(false, synthetic_scopes);
            profiler.measure(true, synthetic_scopes);
            assert!(profiler.report().unwrap().contains("matched 1/1 attempts"));
        }

        #[test]
        fn acquire_profile_rejects_nested_scopes() {
            let mut profiler = Profiler::default();
            profiler.measure(true, || {
                let span = tracing::info_span!(target: "wgpu_hal::vulkan::device", "Device::wait");
                let _guard = span.enter();
                let image = tracing::info_span!(target: "wgpu_hal::vulkan::swapchain::native", "vkAcquireNextImageKHR");
                let _image_guard = image.enter();
            });
            assert!(profiler.report().unwrap().contains("matched 0/1 attempts"));
        }

        #[cfg(target_os = "windows")]
        #[test]
        #[ignore = "requires a Vulkan adapter and desktop window"]
        fn gpu_acquire_profile_observes_real_vulkan_surface_scopes() {
            use winit::{application::ApplicationHandler, event::WindowEvent, event_loop::{ActiveEventLoop, EventLoop}, platform::windows::EventLoopBuilderExtWindows, window::{Window, WindowId}};

            #[derive(Default)]
            struct Check { completed: bool }
            impl ApplicationHandler for Check {
                fn resumed(&mut self, event_loop: &ActiveEventLoop) {
                    let window = Arc::new(event_loop.create_window(Window::default_attributes()
                        .with_title("Rust Vulkan Acquisition Scope Check")
                        .with_inner_size(winit::dpi::PhysicalSize::new(64, 64)).with_active(false)).unwrap());
                    let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
                        backends: wgpu::Backends::VULKAN, ..wgpu::InstanceDescriptor::new_without_display_handle()
                    });
                    let surface = instance.create_surface(window.clone()).unwrap();
                    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
                        compatible_surface: Some(&surface), ..Default::default()
                    })).unwrap();
                    let (device, queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();
                    let mut config = surface.get_default_config(&adapter, 64, 64).unwrap();
                    config.present_mode = wgpu::PresentMode::AutoNoVsync;
                    surface.configure(&device, &config);
                    let mut profiler = Profiler::default();
                    for enabled in [false, true, true, false, true, true] {
                        let (frame, _) = profiler.measure(enabled, || crate::performance::acquired(surface.get_current_texture()));
                        let frame = frame.unwrap();
                        let view = frame.texture.create_view(&Default::default());
                        let mut encoder = device.create_command_encoder(&Default::default());
                        {
                            let _pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                                    view: &view, resolve_target: None, depth_slice: None,
                                    ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                                })], ..Default::default()
                            });
                        }
                        queue.submit([encoder.finish()]);
                        window.pre_present_notify();
                        queue.present(frame);
                    }
                    device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
                    let report = profiler.report().unwrap();
                    println!("{report}");
                    assert!(report.contains("matched 4/4 attempts"), "{report}");
                    self.completed = true;
                    event_loop.exit();
                }
                fn window_event(&mut self, _event_loop: &ActiveEventLoop, _window_id: WindowId, _event: WindowEvent) {}
            }
            let event_loop = EventLoop::builder().with_any_thread(true).build().unwrap();
            let mut check = Check::default();
            event_loop.run_app(&mut check).unwrap();
            assert!(check.completed);
        }
    }
}
