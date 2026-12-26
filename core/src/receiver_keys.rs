//! Only an explicit, live receiver key may control media. Never reconstruct
//! presses by parsing the replayed notification history, state or acknowledgments.
use crate::{commands, frame::Frame};
use std::sync::Mutex;

#[derive(Default)]
pub(crate) struct Keys {
    // One consumer per live connection. On reconnect the old slot goes away.
    event: Mutex<Option<(u16, i64, i32)>>,
}

impl Keys {
    pub fn receive(&self, f: &Frame, now: i64) {
        if f.command != commands::NOTIFY || !(9..=13).contains(&f.payload.len()) { return }
        let len = f.payload[0] as usize;
        let Some(label) = f.payload.get(1..=len) else { return };
        // Both tested displays send a key name followed by a null type.
        if f.payload.get(1+len) != Some(&0) || f.payload.len() > len+3 { return }
        let key = match label {
            b"key-pause" => 1,
            b"key-play" | b"key-resume" => 2,
            b"key-prev" => 3,
            b"key-next" => 4,
            _ => return,
        };
        let Ok(mut slot) = self.event.lock() else { return };
        if let Some((last, at, _)) = *slot {
            if last == f.sequence || now-at < 350_000 { return }
        }
        *slot = Some((f.sequence,now,key));
    }

    pub fn take(&self, now: i64) -> i32 {
        let Ok(mut slot) = self.event.try_lock() else { return 0 };
        if let Some((_, at, key)) = slot.as_mut() {
            let value = std::mem::take(key);
            if (0..=1_500_000).contains(&(now - *at)) { return value }
        }
        0
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_live_explicit_keys_once() {
        let k = Keys::default();
        let mut f = Frame::new(commands::NOTIFY, 77, b"\x09key-pause\0\0".to_vec());
        k.receive(&f, 1);
        assert_eq!(k.take(2),1);
        assert_eq!(k.take(3),0);
        k.receive(&f, 900_000);
        assert_eq!(k.take(910_000),0);
        f.sequence += 1;
        k.receive(&f,1_000_000);
        assert_eq!(k.take(1_000_050),1);
        f.sequence += 1;
        k.receive(&f,1_050_000);
        assert_eq!(k.take(1_050_111),0);
        k.receive(&Frame::new(commands::NOTIFY, 88, b"\x08key-play\0\0".to_vec()),2_000_000);
        assert_eq!(k.take(2_000_050),2);
        k.receive(&f,4_000_000);
        assert_eq!(k.take(6_000_000),0);
    }
    #[test]
    fn track_keys_keep_direction_and_ignore_replays() {
        let k = Keys::default();
        for (i, label) in [b"\x08key-prev\0\0", b"\x08key-next\0\0"].iter().enumerate() {
            let f=Frame::new(commands::NOTIFY, 50+i as u16, label.to_vec());
            let now=1_000_000*i as i64;
            k.receive(&f, now);
            assert_eq!(k.take(now+1), 3+i as i32);
            k.receive(&f, now+500_000);
            assert_eq!(k.take(now+500_001), 0);
        }
    }
    #[test]
    fn rejects_unrelated_packets() {
        for sample in [b"\x05state\x03\x02".to_vec(), b"\x05seize\x03\x02".to_vec(),
                b"\x09key-pause\x03\x00".to_vec(), b"\x09key-pause".to_vec(),
                b"\x09key-PAUSE\0\0".to_vec(), vec![255; 11], vec![0;11]] {
            let k=Keys::default();
            k.receive(&Frame::new(commands::NOTIFY,1,sample),1);
            k.receive(&Frame::new(commands::PAUSE_ACK,2,b"\x09key-pause\0\0".to_vec()),2);
            assert_eq!(k.take(3),0);
        }
    }
}
