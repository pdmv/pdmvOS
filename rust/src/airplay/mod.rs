//! AirPlay transport and playback. Android supplies service registration and the display surface.
#[cfg(target_os = "android")]
mod android;
#[cfg(target_os = "android")]
pub use android::{set_surface,configure_decoders,audio_probe,take_codec_failure};
mod avc;
#[cfg(any(target_os = "android", test))]
mod clock;
mod hls;
mod profile;
mod video;

use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use shairplay::{AirPlayMode, AudioFormat, AudioHandler, AudioSession, RaopServer, ShairplayError};
use tokio::sync::oneshot;
use video::Video;

struct Streams {
    profile: profile::DisplayProfile,
    video: Video,
    hls: hls::Playback,
    audio: VecDeque<u8>,
    audio_active: bool,
    audio_generation: u64,
    audio_revision: u64,
    audio_rate: u32,
    audio_volume_db: f32,
    audio_gain: f32,
    #[cfg(target_os = "android")]
    video_thread: Option<thread::Thread>,
    #[cfg(target_os = "android")]
    audio_thread: Option<thread::Thread>,
}

impl Default for Streams {
    fn default() -> Self {
        Self {
            profile: profile::DisplayProfile::default(),
            video: Video::default(),
            hls: hls::Playback::default(),
            audio: VecDeque::new(),
            audio_active: false,
            audio_generation: 0,
            audio_revision: 0,
            audio_rate: 44100,
            audio_volume_db: 0.0,
            audio_gain: 1.0,
            #[cfg(target_os = "android")]
            video_thread: None,
            #[cfg(target_os = "android")]
            audio_thread: None,
        }
    }
}

impl Streams {
    #[cfg(target_os = "android")]
    fn wake_video(&self) {
        if let Some(thread) = &self.video_thread {
            thread.unpark();
        }
    }

    #[cfg(target_os = "android")]
    fn wake_audio(&self) {
        if let Some(thread) = &self.audio_thread {
            thread.unpark();
        }
    }

    fn rtp_audio_active(&self) -> bool {
        self.audio_active && !self.hls.owns_audio()
    }
}

struct Output {
    streams: Arc<Mutex<Streams>>,
    audio_enabled: bool,
    hevc: bool,
    profile: profile::DisplayProfile,
}

impl AudioHandler for Output {
    fn audio_init(&self, format: AudioFormat) -> Box<dyn AudioSession> {
        let enabled =
            self.audio_enabled && matches!(format.sample_rate, 8000 | 11025 | 12000 | 16000 | 22050 | 24000 | 32000 | 44100 | 48000 | 88200 | 96000 | 176400 | 192000) && matches!(format.channels, 1 | 2);
        let generation = enabled.then(|| {
            let mut streams = self.streams.lock().unwrap();
            streams.audio.clear();
            streams.audio_active = true;
            streams.audio_rate = format.sample_rate;
            streams.audio_revision = streams.audio_revision.wrapping_add(1);
            streams.audio_generation = streams.audio_generation.wrapping_add(1);
            #[cfg(target_os = "android")]
            streams.wake_audio();
            streams.audio_generation
        });
        Box::new(Pcm {
            streams: self.streams.clone(),
            channels: usize::from(format.channels),
            rate: format.sample_rate,
            generation,
            converted: Vec::new(),
        })
    }

    #[cfg(target_os = "android")]
    fn aac_eld_decoder(
        &self,
        rate: u32,
        samples: u32,
    ) -> Option<Box<dyn shairplay::raop::AacEldDecoder>> {
        android::EldDecoder::open(rate, samples).map(|decoder| Box::new(decoder) as _)
    }

    fn on_volume(&self, volume: f32) {
        if volume.is_finite() {
            let mut streams = self.streams.lock().unwrap();
            streams.audio_volume_db = volume.clamp(-144.0, 0.0);
            streams.audio_gain = if volume <= -144.0 {
                0.0
            } else {
                10.0_f32.powf(streams.audio_volume_db / 20.0)
            };
        }
    }

    fn volume(&self) -> f32 {
        self.streams.lock().unwrap().audio_volume_db
    }

    fn on_error(&self, error: &ShairplayError) {
        log_message(&error.to_string());
    }
}

struct Pcm {
    streams: Arc<Mutex<Streams>>,
    channels: usize,
    rate: u32,
    generation: Option<u64>,
    converted: Vec<u8>,
}

impl AudioSession for Pcm {
    fn audio_process(&mut self, samples: &[f32]) {
        let Some(generation) = self.generation else {
            return;
        };
        // 250 ms of stereo PCM. Bound latency if Android pauses its audio output.
        let capacity = self.rate as usize / 4 * 4; // 250 ms, whole stereo frames.
        let gain = {
            let streams = self.streams.lock().unwrap();
            if streams.audio_generation != generation || !streams.rtp_audio_active() {
                return;
            }
            32768.0 * streams.audio_gain
        };
        let frames = samples.chunks_exact(self.channels);
        let keep = frames.len().min(capacity / 4);
        let pcm = |sample: f32| (sample * gain).clamp(-32768.0, 32767.0) as i16;
        self.converted.clear();
        for frame in frames.skip(samples.len() / self.channels - keep) {
            self.converted.extend(pcm(frame[0]).to_le_bytes());
            self.converted
                .extend(pcm(frame[self.channels - 1]).to_le_bytes());
        }
        let mut streams = self.streams.lock().unwrap();
        if streams.audio_generation == generation && streams.rtp_audio_active() {
            let discard = (streams.audio.len() + self.converted.len()).saturating_sub(capacity);
            streams.audio.drain(..discard);
            streams.audio.extend(&self.converted);
            #[cfg(target_os = "android")]
            streams.wake_audio();
        }
    }

    fn audio_flush(&mut self) {
        let Some(generation) = self.generation else {
            return;
        };
        let mut streams = self.streams.lock().unwrap();
        if streams.audio_generation == generation {
            streams.audio.clear();
            streams.audio_revision = streams.audio_revision.wrapping_add(1);
            #[cfg(target_os = "android")]
            streams.wake_audio();
        }
    }
}

impl Drop for Pcm {
    fn drop(&mut self) {
        let Some(generation) = self.generation else {
            return;
        };
        let mut streams = self.streams.lock().unwrap();
        if streams.audio_generation == generation {
            streams.audio_active = false;
            streams.audio.clear();
            #[cfg(target_os = "android")]
            streams.wake_audio();
        }
    }
}

struct Service {
    streams: Arc<Mutex<Streams>>,
    shutdown: oneshot::Sender<()>,
    worker: JoinHandle<()>,
    #[cfg(target_os = "android")]
    playback: (JoinHandle<()>, JoinHandle<()>),
}

static SERVICE: Mutex<Option<Service>> = Mutex::new(None);

fn stop(service: Option<Service>) {
    if let Some(service) = service {
        let _ = service.shutdown.send(());
        let _ = service.worker.join();
        #[cfg(target_os = "android")]
        {
            service.playback.0.thread().unpark();
            service.playback.1.thread().unpark();
            let _ = service.playback.0.join();
            let _ = service.playback.1.join();
        }
    }
}

pub fn global_start(mode: i32, name: String, mac: [u8; 6], hevc: bool, display: [i32;3], low_latency: bool) -> Option<Vec<u8>> {
    #[cfg(target_os = "android")]
    install_diagnostics();
    let mut service = SERVICE.lock().unwrap();
    stop(service.take());
    let protocol = match mode {
        0 | 1 => AirPlayMode::AirPlay2,
        2 => AirPlayMode::AirPlay1,
        _ => return None,
    };

    let profile=profile::DisplayProfile::checked(display,low_latency);
    let streams = Arc::new(Mutex::new(Streams {profile,..Streams::default()}));
    let output = Arc::new(Output {
        streams: streams.clone(),
        audio_enabled: mode != 1,
        hevc,
        profile,
    });
    #[cfg(target_os = "android")]
    let playing = Arc::new(std::sync::atomic::AtomicBool::new(true));
    #[cfg(target_os = "android")]
    let playing_for_server = playing.clone();
    let hls_handler = Arc::new(hls::Handler(streams.clone()));
    let (shutdown, shutdown_rx) = oneshot::channel();
    let (ready, ready_rx) = std::sync::mpsc::sync_channel(1);
    let worker = thread::Builder::new()
        .name("pdmvos-airplay".into())
        .spawn(move || {
            let Ok(runtime) = tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .enable_all()
                .build()
            else {
                return;
            };
            runtime.block_on(async {
                let mut builder = RaopServer::builder()
                    .name(name)
                    .hwaddr(mac)
                    .port(0)
                    .max_clients(16)
                    .mode(protocol)
                    .output_max_channels(2);
                // Android's DNS-SD service is the only publisher on the TV.
                if cfg!(target_os = "android") {
                    builder = builder.external_mdns();
                }
                if mode != 2 {
                    builder = builder
                        .video_handler(output.clone())
                        .hls_handler(hls_handler);
                }
                let mut server = match builder.build(output) {
                    Ok(server) => server,
                    Err(error) => {
                        log_message(&error.to_string());
                        return;
                    }
                };
                match server.start().await {
                    Ok(()) => {
                        let info = server.service_info();
                        let mut records = String::new();
                        let mut append = |name: &str, service: &str, txt: &[(String, String)]| {
                            use std::fmt::Write;
                            if !records.is_empty() {
                                records.push('\n');
                            }
                            let _ = writeln!(records, "{}\n{service}\n{name}", info.port);
                            for (key, value) in txt {
                                let _ = writeln!(records, "{key}={value}");
                            }
                        };
                        if mode != 1 {
                            append(&info.raop_name, "_raop._tcp.", &info.raop_txt);
                        }
                        if mode != 2 {
                            append(&info.airplay_name, "_airplay._tcp.", &info.airplay_txt);
                        }
                        if ready.send(records.into_bytes()).is_ok() {
                            let _ = shutdown_rx.await;
                        }
                    }
                    Err(error) => log_message(&error.to_string()),
                }
                server.stop().await;
            });
            #[cfg(target_os = "android")]
            playing_for_server.store(false, std::sync::atomic::Ordering::Release);
            runtime.shutdown_timeout(Duration::from_secs(1));
        });
    let worker = worker.ok()?;
    if let Ok(records) = ready_rx.recv() {
        #[cfg(target_os = "android")]
        let playback = {
            let video_streams = streams.clone();
            let video_running = playing.clone();
            let render = thread::Builder::new()
                .name("pdmvos-airplay-video".into())
                .spawn(move || {
                    video_streams.lock().unwrap().video_thread = Some(thread::current());
                    let mut player = android::VideoPlayback::default();
                    while video_running.load(std::sync::atomic::Ordering::Acquire) {
                        wait_for_playback(player.tick(&video_streams));
                    }
                });
            let render = match render {
                Ok(worker) => worker,
                Err(_) => {
                    let _ = shutdown.send(());
                    let _ = worker.join();
                    return None;
                }
            };
            let audio_streams = streams.clone();
            let audio = thread::Builder::new()
                .name("pdmvos-airplay-audio".into())
                .spawn(move || {
                    audio_streams.lock().unwrap().audio_thread = Some(thread::current());
                    let mut player = android::AudioPlayback::default();
                    while playing.load(std::sync::atomic::Ordering::Acquire) {
                        wait_for_playback(player.tick(&audio_streams));
                    }
                });
            match audio {
                Ok(audio) => (render, audio),
                Err(_) => {
                    let _ = shutdown.send(());
                    let _ = worker.join();
                    render.thread().unpark();
                    let _ = render.join();
                    return None;
                }
            }
        };
        *service = Some(Service {
            streams,
            shutdown,
            worker,
            #[cfg(target_os = "android")]
            playback,
        });
        Some(records)
    } else {
        let _ = worker.join();
        None
    }
}

#[cfg(target_os = "android")]
fn wait_for_playback(delay: Option<Duration>) {
    match delay {
        Some(delay) if !delay.is_zero() => thread::park_timeout(delay),
        Some(_) => {}
        None => thread::park(),
    }
}

pub fn global_stop() {
    let mut service = SERVICE.lock().unwrap();
    stop(service.take());
}

fn with_streams<T>(read: impl FnOnce(&mut Streams) -> T) -> Option<T> {
    let service = SERVICE.lock().unwrap();
    let streams = &service.as_ref()?.streams;
    let mut streams = streams.lock().unwrap();
    Some(read(&mut streams))
}

pub fn global_status() -> [i32; 9] {
    with_streams(|streams| {
        let mut status = [0; 9];
        let controls = streams.hls.controls(streams.audio_gain);
        if controls[0] == 0 {
            status[..4].copy_from_slice(&streams.video.status());
        }
        status[4..].copy_from_slice(&controls);
        status
    })
    .unwrap_or_default()
}

pub fn global_hls_url(session: i32) -> Option<Vec<u8>> {
    with_streams(|streams| streams.hls.url(session)).flatten()
}

pub fn global_hls_report(id: i32, position: i32, duration: i32, ready: i32, playing: bool) {
    with_streams(|streams| {
        let was_hls = streams.hls.owns_audio();
        streams.hls.report(id, position, duration, ready, playing);
        if was_hls != streams.hls.owns_audio() {
            streams.audio_revision=streams.audio_revision.wrapping_add(1);
            streams.audio.clear();
            #[cfg(target_os = "android")]
            streams.wake_audio();
        }
    });
}

#[cfg(not(target_os = "android"))]
fn log_message(message: &str) {
    eprintln!("pdmvOS AirPlay: {message}");
}

#[cfg(target_os = "android")]
fn log_message(message: &str) {
    use std::ffi::{c_char, c_int, CString};

    #[link(name = "log")]
    extern "C" {
        fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }

    if let Ok(message) = CString::new(message) {
        unsafe {
            __android_log_write(5, c"AirPlayReceiver".as_ptr(), message.as_ptr());
        }
    }
}

#[cfg(target_os = "android")]
fn install_diagnostics() {
    use tracing::{span, Event, Metadata, Subscriber};
    struct Diagnostics;
    impl Subscriber for Diagnostics {
        fn enabled(&self, metadata: &Metadata<'_>) -> bool {
            metadata.target().starts_with("shairplay::raop")
                && metadata.level() <= &tracing::Level::INFO
        }
        fn new_span(&self, _: &span::Attributes<'_>) -> span::Id {
            span::Id::from_u64(1)
        }
        fn record(&self, _: &span::Id, _: &span::Record<'_>) {}
        fn record_follows_from(&self, _: &span::Id, _: &span::Id) {}
        fn event(&self, event: &Event<'_>) {
            struct Message(String);
            impl tracing::field::Visit for Message {
                fn record_debug(
                    &mut self,
                    field: &tracing::field::Field,
                    value: &dyn std::fmt::Debug,
                ) {
                    if matches!(
                        field.name(),
                        "message"
                            | "method"
                            | "direct"
                            | "elapsed_ms"
                            | "part"
                            | "error_kind"
                            | "stream_type"
                            | "stream_types"
                            | "audio_format"
                            | "sample_rate"
                            | "samples_per_frame"
                    ) {
                        use std::fmt::Write;
                        let _ = write!(self.0, " {}={value:?}", field.name());
                    }
                }
            }
            if self.enabled(event.metadata()) {
                let mut message = Message(event.metadata().target().into());
                event.record(&mut message);
                log_message(&message.0);
            }
        }
        fn enter(&self, _: &span::Id) {}
        fn exit(&self, _: &span::Id) {}
    }
    static INIT: std::sync::Once = std::sync::Once::new();
    INIT.call_once(|| {
        let _ = tracing::subscriber::set_global_default(Diagnostics);
    });
}

#[cfg(test)]
mod pcm_tests {
    use super::*;
    fn pcm(rate:u32,channels:usize)->Pcm {
        let streams=Streams { audio_rate:rate,audio_active:true,audio_generation:1,..Streams::default() };
        Pcm { streams:Arc::new(Mutex::new(streams)),channels,rate,generation:Some(1),converted:Vec::new() }
    }
    #[test]
    fn pcm_preserves_rate_stereo_alignment_and_mono() {
        for rate in [11025,44100,48000,96000,192000] {
            let mut output=pcm(rate,1);
            output.audio_process(&vec![0.5;rate as usize]);
            let state=output.streams.lock().unwrap();
            assert_eq!(state.audio_rate,rate);assert_eq!(state.audio.len()%4,0);
            assert!(state.audio.len()<=rate as usize);
            let bytes:Vec<_>=state.audio.iter().copied().collect();
            for f in bytes.chunks_exact(4){assert_eq!(&f[..2],&f[2..]);assert_eq!(i16::from_le_bytes([f[0],f[1]]),16384);}
        }
    }
    #[test]
    fn flush_invalidates_sink_without_invalidating_live_session() {
        let mut output=pcm(48000,2);output.audio_process(&[0.5,0.5]);
        let epoch=output.streams.lock().unwrap().audio_revision;
        output.audio_flush();
        {let state=output.streams.lock().unwrap();assert!(state.audio.is_empty());assert_ne!(state.audio_revision,epoch);assert_eq!(state.audio_generation,1);}
        output.audio_process(&[0.25,0.25]);assert_eq!(output.streams.lock().unwrap().audio.len(),4);
    }
    #[test]
    fn stale_audio_session_cannot_flush_replace_or_stop_current_audio() {
        let mut output=pcm(44100,2);let state=output.streams.clone();
        {let mut state=state.lock().unwrap();state.audio_generation=2;state.audio.extend([1,2,3,4]);}
        output.audio_process(&[1.0,1.0]);output.audio_flush();drop(output);
        let state=state.lock().unwrap();assert!(state.audio_active);assert_eq!(state.audio.iter().copied().collect::<Vec<_>>(),vec![1,2,3,4]);
    }
}
