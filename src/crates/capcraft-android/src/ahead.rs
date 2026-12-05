// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CapCraft contributors

//! Decoding ahead of the playhead, on one thread for the process.
//!
//! Every preview frame asks the monitor to decode the frames after it. That
//! used to start a thread a frame (thirty a second while playing), each
//! planning the same document again and decoding the same instants. Here a
//! request goes into a single slot instead: one worker takes what is in it,
//! and a request that arrives while the worker is busy replaces the one
//! waiting, so the worker is never more than one request behind and a slow
//! decode drops stale instants rather than queueing them.

use std::sync::{Arc, Condvar, Mutex, OnceLock, PoisonError};

use concat_export::ExportClip;
use concat_host::preview::{FrameSpec, Monitor};
use concat_project::DocumentSettings;

/// One request to decode ahead: what [`Monitor::prefetch`] takes.
struct Job {
    monitor: Monitor,
    clips: Arc<Vec<ExportClip>>,
    settings: DocumentSettings,
    spec: FrameSpec,
    frames: u32,
}

/// The waiting request, if any, and the worker's wake-up.
struct Slot {
    waiting: Mutex<Option<Job>>,
    wake: Condvar,
}

/// The slot, with its worker started on first use.
fn slot() -> &'static Slot {
    static SLOT: OnceLock<&'static Slot> = OnceLock::new();
    SLOT.get_or_init(|| {
        let slot: &'static Slot = Box::leak(Box::new(Slot {
            waiting: Mutex::new(None),
            wake: Condvar::new(),
        }));
        let started = std::thread::Builder::new()
            .name("capcraft-prefetch".to_owned())
            .spawn(move || {
                loop {
                    let job = {
                        let mut waiting =
                            slot.waiting.lock().unwrap_or_else(PoisonError::into_inner);
                        loop {
                            if let Some(job) = waiting.take() {
                                break job;
                            }
                            waiting = slot
                                .wake
                                .wait(waiting)
                                .unwrap_or_else(PoisonError::into_inner);
                        }
                    };
                    // A panic in one decode must not end the worker.
                    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                        job.monitor
                            .prefetch(job.clips, &job.settings, job.spec, job.frames);
                    }));
                }
            });
        if let Err(error) = started {
            log::warn!("no prefetch thread: {error}");
        }
        slot
    })
}

/// Asks for `frames` instants after `spec`'s to be decoded early. Returns at
/// once; a request still waiting is replaced by this one.
pub(crate) fn request(
    monitor: Monitor,
    clips: Arc<Vec<ExportClip>>,
    settings: DocumentSettings,
    spec: FrameSpec,
    frames: u32,
) {
    let slot = slot();
    *slot.waiting.lock().unwrap_or_else(PoisonError::into_inner) = Some(Job {
        monitor,
        clips,
        settings,
        spec,
        frames,
    });
    slot.wake.notify_one();
}
