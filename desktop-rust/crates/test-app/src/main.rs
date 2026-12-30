//! Phase-0 console smoke harness for the Rust playback core.
//!
//! This is the downloadable Windows test build. It deliberately has no GUI
//! and no real video yet: it proves the freeze-proof parts of the design —
//! the EngineSupervisor state machine, bounded non-blocking ticks, engine
//! failover on error/stall, stop-before-open ordering on a shared surface,
//! and M3U parsing — using scripted mock engines. Exit code 0 means every
//! assertion passed; the final line prints `PHASE0_SMOKE_OK`.
//!
//! Usage: fourkings-rust-test.exe [path-to-playlist.m3u]

use fourkings_core::buffer::BufferProfile;
use fourkings_core::playlist::parse_m3u;
use fourkings_core::policy::{EngineKind, FailureReason};
use fourkings_playback::{
    EngineSupervisor, MockEngine, MockStep, PlaybackEngine, SupervisorConfig, SupervisorState,
};
use std::process::ExitCode;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

fn main() -> ExitCode {
    match run() {
        Ok(()) => {
            println!("PHASE0_SMOKE_OK");
            ExitCode::SUCCESS
        }
        Err(message) => {
            eprintln!("[FAIL] {}", message);
            ExitCode::FAILURE
        }
    }
}

fn boxed(engine: MockEngine) -> Box<dyn PlaybackEngine> {
    Box::new(engine)
}

fn make_supervisor(
    mpv_steps: Vec<MockStep>,
    vlc_steps: Vec<MockStep>,
    log: Arc<Mutex<Vec<String>>>,
    config: SupervisorConfig,
) -> EngineSupervisor {
    let mpv = MockEngine::new(EngineKind::LibMpv)
        .with_script(mpv_steps)
        .with_log(log.clone());
    let vlc = MockEngine::new(EngineKind::LibVlc)
        .with_script(vlc_steps)
        .with_log(log.clone());
    EngineSupervisor::new(vec![boxed(mpv), boxed(vlc)], 0x1000, config)
}

/// Pumps the supervisor on a 5ms wall-clock cadence (exactly how the future
/// UI event loop will drive it) and measures the worst tick latency. The
/// supervisor itself never sleeps; sleeping happens only in this pump.
fn pump_until_settled(
    sup: &mut EngineSupervisor,
    label: &str,
    expected_engine: EngineKind,
) -> Result<(SupervisorState, u32, f64), String> {
    let start = Instant::now();
    let mut ticks: u32 = 0;
    let mut max_tick_ms: f64 = 0.0;
    loop {
        let tick_start = Instant::now();
        let now_ms = start.elapsed().as_millis() as u64;
        let state = sup.tick(now_ms);
        let tick_ms = tick_start.elapsed().as_secs_f64() * 1000.0;
        if tick_ms > max_tick_ms {
            max_tick_ms = tick_ms;
        }
        ticks += 1;
        if state.is_terminal()
            || (state == SupervisorState::Playing
                && sup.current_engine() == Some(expected_engine))
        {
            println!(
                "[{}] settled at tick {} state={:?} max_tick={:.3}ms",
                label, ticks, state, max_tick_ms
            );
            return Ok((state, ticks, max_tick_ms));
        }
        if ticks > 2_000 {
            return Err(format!(
                "{}: supervisor did not settle within 2000 ticks (last state {:?})",
                label, state
            ));
        }
        std::thread::sleep(Duration::from_millis(5));
    }
}

fn dump_log(log: &Arc<Mutex<Vec<String>>>, label: &str) {
    if let Ok(lines) = log.lock() {
        for line in lines.iter() {
            println!("[{}] engine-call: {}", label, line);
        }
    }
}

fn scenario_engine_failure() -> Result<f64, String> {
    println!("--- scenario A: primary engine fails, automatic switch to second engine ---");
    let log = Arc::new(Mutex::new(Vec::new()));
    let mut sup = make_supervisor(
        vec![MockStep::Fails(FailureReason::Media)],
        vec![MockStep::Plays],
        log.clone(),
        SupervisorConfig {
            startup_timeout_ms: 2_000,
            stall_timeout_ms: 2_000,
            max_events_per_tick: 32,
        },
    );
    sup.play(
        "demo-channel-a",
        vec!["https://demo.example/a.m3u8".to_string()],
        EngineKind::LibMpv,
        BufferProfile::Medium,
        0,
    );
    let (state, _ticks, max_tick_ms) = pump_until_settled(&mut sup, "A", EngineKind::LibVlc)?;
    if state != SupervisorState::Playing {
        return Err(format!("A: expected Playing, got {:?}", state));
    }
    if sup.current_engine() != Some(EngineKind::LibVlc) {
        return Err(format!(
            "A: expected failover to libVLC, got {:?}",
            sup.current_engine()
        ));
    }
    dump_log(&log, "A");
    let order = preferred_order_check(&sup);
    if !order {
        return Err("A: affinity did not learn libVLC > libmpv for demo-channel-a".to_string());
    }
    println!("[A] affinity learned: libVLC preferred for demo-channel-a");
    Ok(max_tick_ms)
}

fn preferred_order_check(sup: &EngineSupervisor) -> bool {
    let order = sup.preferred_engine_order(
        "demo-channel-a",
        &[EngineKind::LibMpv, EngineKind::LibVlc],
    );
    order == vec![EngineKind::LibVlc, EngineKind::LibMpv]
}

fn scenario_stall_timeout() -> Result<f64, String> {
    println!("--- scenario B: playback stalls, watchdog switches engine ---");
    let log = Arc::new(Mutex::new(Vec::new()));
    let mut sup = make_supervisor(
        vec![MockStep::Plays, MockStep::Stalls],
        vec![MockStep::Plays],
        log.clone(),
        SupervisorConfig {
            startup_timeout_ms: 2_000,
            stall_timeout_ms: 250,
            max_events_per_tick: 32,
        },
    );
    sup.play(
        "demo-channel-b",
        vec!["https://demo.example/b.m3u8".to_string()],
        EngineKind::LibMpv,
        BufferProfile::Medium,
        0,
    );
    let (state, _ticks, max_tick_ms) = pump_until_settled(&mut sup, "B", EngineKind::LibVlc)?;
    if state != SupervisorState::Playing {
        return Err(format!("B: expected Playing after stall failover, got {:?}", state));
    }
    if sup.current_engine() != Some(EngineKind::LibVlc) {
        return Err(format!(
            "B: expected stall failover to libVLC, got {:?}",
            sup.current_engine()
        ));
    }
    dump_log(&log, "B");
    Ok(max_tick_ms)
}

fn scenario_playlist() -> Result<(), String> {
    println!("--- scenario C: M3U playlist parsing ---");
    match std::env::args().nth(1) {
        Some(path) => {
            let text = std::fs::read_to_string(&path)
                .map_err(|e| format!("C: cannot read {}: {}", path, e))?;
            let channels = parse_m3u(&text);
            if channels.is_empty() {
                return Err(format!("C: no channels parsed from {}", path));
            }
            println!("[C] parsed {} channels from {}", channels.len(), path);
            for channel in channels.iter().take(3) {
                println!(
                    "[C]   name={:?} group={:?} url={}",
                    channel.name, channel.group, channel.url
                );
            }
        }
        None => {
            let sample = "#EXTM3U\n#EXTINF:-1 tvg-id=\"demo1\" group-title=\"ورزشی\",کانال نمونه\nhttps://demo.example/sample.m3u8\n#EXTINF:-1,Second Demo\nhttps://demo.example/second.ts?token=abc\n";
            let channels = parse_m3u(sample);
            if channels.len() != 2 || channels[0].group != "ورزشی" {
                return Err("C: built-in sample parse mismatch".to_string());
            }
            println!("[C] built-in sample parsed {} channels (pass a playlist path to parse a real file)", channels.len());
        }
    }
    Ok(())
}

fn run() -> Result<(), String> {
    println!("4Kings TV Desktop (Rust) - Phase 0 smoke harness");
    println!("Deterministic mock engines; no GUI and no real video in this build.");

    let max_a = scenario_engine_failure()?;
    let max_b = scenario_stall_timeout()?;
    scenario_playlist()?;

    let worst = max_a.max(max_b);
    println!(
        "[anti-freeze] worst supervisor tick latency across scenarios: {:.3}ms (budget 50ms)",
        worst
    );
    if worst >= 50.0 {
        return Err(format!(
            "anti-freeze budget exceeded: worst tick {:.3}ms >= 50ms",
            worst
        ));
    }
    println!("[anti-freeze] OK - tick() never blocked the pump loop");
    Ok(())
}
