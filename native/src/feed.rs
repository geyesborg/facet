//! Shared-memory SPSC ring transport for the Java → Rust feed (wire v2).
//!
//! One static block, mapped by Java once at startup (`rv_feed_block`). Java writes
//! complete `[tag u32][len u32][payload]` records into `data` and publishes `write`
//! (release); the render thread walks `read..write` and publishes `read` back so the
//! writer can reuse the space. Cursors are monotonic byte counters; the ring offset
//! is `cursor % CAP`.
//!
//! Records never straddle the ring end. The writer pads a short tail instead: `>=8`
//! bytes of dead space get a `TAG_PAD` header (`[0][dead - 8]`); fewer than 8 bytes
//! can't hold a header and are left unused — the reader applies the same rule.
//!
//! Back-channel counters, both bumped by the reader and watched by Java:
//! `corrupt` counts stream-framing failures (Java resends all retained state from
//! scratch, same recovery as a world reset); `invalid` counts records that framed
//! fine but were rejected while decoding (Java clears its dedup caches so
//! state-bearing records re-emit on next use). Unknown tags are skipped, not
//! counted: an older renderer ignores records it doesn't understand.
//!
//! Layout (must match `NativeRender`'s feed-block constants):
//! `u64 write, u64 read, u64 corrupt, u64 invalid, u64 abi, u64 reserved[3]`,
//! then `u8 data[CAP]`.

use std::cell::UnsafeCell;
use std::sync::atomic::{AtomicU64, Ordering};

/// Wire/ABI version; `NativeRender` refuses to run against a mismatch.
/// v1: tag-only records through `rv_submit`. v2: length-prefixed records in the ring.
pub const ABI_VERSION: u64 = 2;
/// Ring capacity: 4x the old 2 MiB batch window.
pub const CAP: usize = 8 << 20;
/// Wrap padding: `[TAG_PAD][len][len dead bytes]`, emitted when a record would
/// straddle the ring end and `>= 8` bytes of tail remain.
pub const TAG_PAD: u32 = 0;

#[repr(C, align(64))]
pub struct FeedBlock {
    /// Bytes ever published by the writer (Java stores release, reader loads acquire).
    pub write: AtomicU64,
    /// Bytes consumed by the reader (reader stores release, writer loads acquire).
    pub read: AtomicU64,
    /// Framing failures; Java rescues them with a full resend.
    pub corrupt: AtomicU64,
    /// Record-level decode rejects; Java invalidates dedup caches.
    pub invalid: AtomicU64,
    /// `ABI_VERSION` as known by the native side.
    pub abi: AtomicU64,
    _reserved: [u64; 3],
    /// Ring bytes: the Java client thread writes, the render thread reads.
    pub data: UnsafeCell<[u8; CAP]>,
}

// SAFETY: one producer (Java's client thread) mutates `data` and publishes via
// `write` with release ordering; one consumer (the render thread) reads after an
// acquire load of `write` and publishes `read`. Byte access is race-free through
// the cursors, matching the SPSC contract.
unsafe impl Sync for FeedBlock {}

static FEED: FeedBlock = FeedBlock {
    write: AtomicU64::new(0),
    read: AtomicU64::new(0),
    corrupt: AtomicU64::new(0),
    invalid: AtomicU64::new(0),
    abi: AtomicU64::new(0),
    _reserved: [0; 3],
    data: UnsafeCell::new([0; CAP]),
};

/// The shared block mapped by Java (`rv_feed_block` exports its address).
pub fn block() -> &'static FeedBlock {
    &FEED
}

/// Marks the wire version Java sees in the block header; called by `rv_init`.
pub fn publish_abi() {
    FEED.abi.store(ABI_VERSION, Ordering::Relaxed);
}

/// Bumps a back-channel counter Java watches (`corrupt`/`invalid`).
pub fn bump(counter: &AtomicU64, n: u64) {
    counter.fetch_add(n, Ordering::Relaxed);
}

/// One pass over the ring: yields `(tag, payload)` for each complete record between
/// the starting `read` cursor and the `write` snapshot taken at construction.
/// Framing errors consume the bad region and surface as `Err` — the caller counts
/// them into `corrupt` and keeps draining; boundaries are re-derived per record.
/// `Clone` gives an independent walk over the remaining window for pre-scans.
#[derive(Clone)]
pub struct Drain<'a> {
    data: &'a [u8],
    cap: u64,
    /// Local cursor; publish via [`Self::commit`] after the pass.
    pub cursor: u64,
    end: u64,
}

impl<'a> Drain<'a> {
    /// Drains `[fb.read, fb.write)` — the currently committed window.
    pub fn new(fb: &'a FeedBlock) -> Self {
        Self::window(
            // SAFETY: bytes below `write` are stable while we hold the acquire
            // snapshot; the writer only mutates unpublished regions.
            unsafe { &*fb.data.get() },
            CAP,
            fb.read.load(Ordering::Acquire),
            fb.write.load(Ordering::Acquire),
        )
    }

    /// Explicit window, for tests and sliced buffers; `cap` is the ring modulus.
    pub fn window(data: &'a [u8], cap: usize, read: u64, write: u64) -> Self {
        assert!(cap >= 8 && cap <= data.len(), "ring modulus must fit the buffer");
        assert!(write >= read, "committed window must not precede the cursor");
        Self { data, cap: cap as u64, cursor: read, end: write }
    }

    /// Next complete record, `Ok((tag, payload))`. `Err` reports a framing failure
    /// whose region has already been consumed — count it and keep draining.
    pub fn next(&mut self) -> Option<Result<(u32, &'a [u8]), &'static str>> {
        loop {
            let avail = (self.end - self.cursor) as usize;
            if avail == 0 {
                return None;
            }
            let at = (self.cursor % self.cap) as usize;
            let contig = self.cap as usize - at;
            let win = contig.min(avail);
            if win < 8 {
                self.cursor += win as u64;
                // A short tail that can't hold a header is the writer's dead
                // padding — only legitimate when committed through to the wrap.
                if contig < 8 && avail >= contig {
                    continue;
                }
                return Some(Err("sub-header remnant"));
            }
            let tag = u32::from_le_bytes(self.data[at..at + 4].try_into().unwrap());
            let len = u32::from_le_bytes(self.data[at + 4..at + 8].try_into().unwrap()) as usize;
            if 8 + len > win {
                // Never legitimate: writers place whole records and publish at
                // record boundaries, so a complete header implies a complete record.
                self.cursor += win as u64;
                return Some(Err("record overruns committed window"));
            }
            self.cursor += (8 + len) as u64;
            if tag == TAG_PAD {
                continue;
            }
            return Some(Ok((tag, &self.data[at + 8..at + 8 + len])));
        }
    }

    /// Consumed byte total to publish back to `FeedBlock::read`.
    pub fn commit(&self) -> u64 {
        self.cursor
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::mem::offset_of;

    fn rec(tag: u32, payload: &[u8]) -> Vec<u8> {
        let mut v = Vec::with_capacity(8 + payload.len());
        v.extend(tag.to_le_bytes());
        v.extend((payload.len() as u32).to_le_bytes());
        v.extend(payload);
        v
    }

    fn fresh() -> Box<[u8; CAP]> {
        vec![0u8; CAP].into_boxed_slice().try_into().unwrap()
    }

    #[test]
    fn records_round_trip_in_order() {
        let mut data = fresh();
        let r1 = rec(5, &[]);
        let r2 = rec(8, &[1, 2, 3, 4, 5, 6, 7, 8]);
        data[..r1.len()].copy_from_slice(&r1);
        data[r1.len()..r1.len() + r2.len()].copy_from_slice(&r2);
        let end = (r1.len() + r2.len()) as u64;
        let mut drain = Drain::window(&data[..], CAP, 0, end);
        assert!(matches!(drain.next(), Some(Ok((5, p))) if p.is_empty()));
        assert!(matches!(drain.next(), Some(Ok((8, p))) if p == [1, 2, 3, 4, 5, 6, 7, 8]));
        assert!(drain.next().is_none());
        assert_eq!(drain.commit(), end);
    }

    #[test]
    fn pad_record_is_skipped_to_the_wrapped_record() {
        let mut data = fresh();
        // 12-byte tail (>=8) gets a PAD header; the 16-byte record lands at 0.
        let at = CAP - 12;
        data[at..at + 4].copy_from_slice(&TAG_PAD.to_le_bytes());
        data[at + 4..at + 8].copy_from_slice(&4u32.to_le_bytes());
        let record = rec(7, &[9; 8]);
        data[..record.len()].copy_from_slice(&record);
        let end = CAP as u64 + record.len() as u64;
        let mut drain = Drain::window(&data[..], CAP, at as u64, end);
        assert!(matches!(drain.next(), Some(Ok((7, p))) if p == [9; 8]));
        assert!(drain.next().is_none());
        assert_eq!(drain.commit(), end);
    }

    #[test]
    fn dead_tail_under_eight_bytes_is_skipped() {
        let mut data = fresh();
        // A 5-byte tail can't hold a header: the writer commits it and wraps.
        let at = CAP - 5;
        let record = rec(7, &[9; 8]);
        data[..record.len()].copy_from_slice(&record);
        let end = CAP as u64 + record.len() as u64;
        let mut drain = Drain::window(&data[..], CAP, at as u64, end);
        assert!(matches!(drain.next(), Some(Ok((7, p))) if p == [9; 8]));
        assert!(drain.next().is_none());
        assert_eq!(drain.commit(), end);
    }

    #[test]
    fn length_overrunning_the_window_is_corrupt_and_consumed() {
        let mut data = fresh();
        // Header declares 64 payload bytes but only the header was committed.
        data[..4].copy_from_slice(&9u32.to_le_bytes());
        data[4..8].copy_from_slice(&64u32.to_le_bytes());
        let mut drain = Drain::window(&data[..], CAP, 0, 8);
        assert!(matches!(drain.next(), Some(Err("record overruns committed window"))));
        assert!(drain.next().is_none());
        assert_eq!(drain.commit(), 8);
    }

    #[test]
    fn sub_header_remnant_mid_ring_is_corrupt() {
        let data = fresh();
        // Three committed bytes mid-ring cannot start a record.
        let mut drain = Drain::window(&data[..], CAP, 0, 3);
        assert!(matches!(drain.next(), Some(Err("sub-header remnant"))));
        assert!(drain.next().is_none());
    }

    #[test]
    fn block_layout_matches_java_feed_block() {
        assert_eq!(size_of::<FeedBlock>(), 64 + CAP);
        assert_eq!(offset_of!(FeedBlock, write), 0);
        assert_eq!(offset_of!(FeedBlock, read), 8);
        assert_eq!(offset_of!(FeedBlock, corrupt), 16);
        assert_eq!(offset_of!(FeedBlock, invalid), 24);
        assert_eq!(offset_of!(FeedBlock, abi), 32);
        assert_eq!(offset_of!(FeedBlock, data), 64);
    }
}
