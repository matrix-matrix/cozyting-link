//! Bounded, per-output queue of whole, unpacketized audio units.
//! A blocked socket must not back-pressure the distributor or other outputs.
use std::collections::VecDeque;
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

const MAX_PENDING: usize = 256;
type Entry<T> = (Instant, T);
struct State<T> {
    items: VecDeque<Entry<T>>,
    dropped: u64,
    peak: usize,
    closed: bool,
}

type Queue<T> = Arc<(Mutex<State<T>>, Condvar)>;
pub(crate) struct Writer<T>(Queue<T>);
pub(crate) struct Reader<T>(Queue<T>);

pub(crate) fn channel<T>() -> (Writer<T>, Reader<T>) {
    let state = State {
        items: VecDeque::with_capacity(MAX_PENDING),
        dropped: 0,
        peak: 0,
        closed: false,
    };
    let queue = Arc::new((Mutex::new(state), Condvar::new()));
    (Writer(queue.clone()), Reader(queue))
}

impl<T> Writer<T> {
    pub fn push(&self, value: T, now: Instant) -> bool {
        let mut q = self.0.0.lock().unwrap();
        if q.closed {
            return false;
        }
        if q.items.len() == MAX_PENDING {
            q.items.pop_front();
            q.dropped += 1;
        }
        let wake = q.items.is_empty();
        q.items.push_back((now, value));
        q.peak = q.peak.max(q.items.len());
        drop(q);
        if wake {
            self.0.1.notify_one();
        }
        true
    }
    pub fn stats(&self) -> (usize, usize, u64) {
        let q = self.0.0.lock().unwrap();
        (q.items.len(), q.peak, q.dropped)
    }
}

impl<T> Reader<T> {
    pub fn next(&self) -> Option<Entry<T>> {
        let mut q = self.0.0.lock().unwrap();
        while !q.closed && q.items.is_empty() {
            q = self.0.1.wait(q).unwrap();
        }
        if q.closed {
            return None;
        }
        q.items.pop_front()
    }
    pub fn skip(&self) {
        self.0.0.lock().unwrap().dropped += 1;
    }
}

impl<T> Drop for Writer<T> {
    fn drop(&mut self) {
        self.0.0.lock().unwrap().closed = true;
        self.0.1.notify_one();
    }
}
impl<T> Drop for Reader<T> {
    fn drop(&mut self) {
        self.0.0.lock().unwrap().closed = true;
    }
}

// The wall clock here is the same clock used to map PTS to receiver time.
// Ignore tiny scheduler variations and don't wait at all in the normal path.
pub(crate) fn stale(age: Duration, pts: i64, offset: Option<i64>, now: i64) -> bool {
    if age < Duration::from_millis(40) {
        return false;
    }
    match offset {
        Some(base) => pts.saturating_add(base) <= now.saturating_add(12_000),
        None => age >= Duration::from_millis(250),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slow_output_preserves_live_edge_and_peer() {
        let (slow, a) = channel();
        let (fast, b) = channel();
        let start = Instant::now();
        for i in 0..470i64 {
            let time = start + Duration::from_micros((i * 21_333) as u64);
            assert!(slow.push(i, time));
            assert!(fast.push(i, time));
            assert_eq!(b.next(), Some((time, i)));
        }
        let resumed = start + Duration::from_micros(470 * 21_333);
        let mut delivered = vec![];
        for _ in 0..MAX_PENDING {
            let (t, i) = a.next().unwrap();
            if stale(resumed.duration_since(t), i * 21_333, Some(250_000), 470 * 21_333) {
                a.skip();
            } else {
                delivered.push(i);
            }
        }
        assert_eq!(delivered, (459..470).collect::<Vec<_>>());
        assert_eq!(fast.stats(), (0, 1, 0));
        assert_eq!(slow.stats(), (0, MAX_PENDING, 459));
        assert!(slow.push(470, resumed));
        assert_eq!(a.next(), Some((resumed, 470)));
    }

    #[test]
    fn deadline_uses_individual_compensation_and_bounds() {
        let age = Duration::from_millis(300);
        assert!(stale(age, 0, Some(250_000), 300_000));
        assert!(!stale(age, 0, Some(450_000), 300_000));
        assert!(stale(age, 0, None, 300_000));
        assert!(!stale(Duration::ZERO, 1, Some(0), 5_000_000));
    }

    #[test]
    fn cancelled_receiver_never_replays_tail() {
        let (tx, rx) = channel();
        assert!(tx.push(7, Instant::now()));
        drop(tx);
        assert!(rx.next().is_none());
        let (tx, rx) = channel();
        drop(rx);
        assert!(!tx.push(8, Instant::now()));
    }
}
