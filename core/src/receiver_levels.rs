//! Per-connection speaker level feedback. Polls use only the existing authenticated
//! control socket. An incoming observation never writes back to the speaker.
use crate::{commands as c, frame::Frame};

#[derive(Default)]
pub(crate) struct Feedback {
    query: Option<(u16, i64)>,
    ignore_until: i64,
    failures: u8,
    next: i64,
}

fn percent(data: &[u8]) -> Option<u8> {
    let value = match data {
        [n] => *n as u32,
        [a,b,c,d] | [0,a,b,c,d] => u32::from_be_bytes([*a,*b,*c,*d]),
        _ => return None,
    };
    (value <= 100).then_some(value as u8)
}

impl Feedback {
    pub fn local(&mut self, now: i64, settling: i64) {
        self.query = None;
        self.ignore_until = now + settling;
        self.next = self.ignore_until;
    }

    pub fn due(&mut self, now: i64) -> bool {
        if now < self.next || now < self.ignore_until { return false }
        if self.query.take().is_some() { self.failures=self.failures.saturating_add(1); }
        self.next = now + match self.failures {
            0 | 1 => 2_000_000,
            2 => 8_000_000,
            _ => 30_000_000,
        };
        true
    }

    pub fn sent(&mut self, sequence:u16, now:i64) { self.query=Some((sequence,now)); }

    pub fn observe(&mut self, f: &Frame, now: i64) -> Option<u8> {
        if now < self.ignore_until { return None }
        let value = match f.command {
            c::NOTIFY => {
                let bytes = f.payload.strip_prefix(b"\x06volume")?;
                match bytes {
                    [7, data @ ..] if data.len()==4 => percent(data)?,
                    [3, n] => percent(&[*n])?,
                    _ => return None,
                }
            }
            c::GET_VOLUME_ACK => {
                let (wanted, at) = self.query?;
                if wanted != f.sequence || !(0..1_900_000).contains(&(now-at)) { return None }
                percent(&f.payload)?
            }
            _ => return None,
        };
        // A newer unsolicited notification also invalidates a delayed poll.
        self.query = None;
        self.failures = 0;
        Some(value)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    fn sample(n:u8)->Frame {
        let mut body = b"\x06volume\x07\0\0\0".to_vec();
        body.push(n);
        Frame::new(c::NOTIFY,1,body)
    }
    #[test] fn typed_room_notifications_are_strict() {
        let mut v=Feedback::default();
        for x in [0,1,30,50,100] { assert_eq!(v.observe(&sample(x),30),Some(x)); }
        assert_eq!(v.observe(&sample(101),30),None);
        assert_eq!(v.observe(&Frame::new(c::NOTIFY,1,b"\x06volume\x03\x2a".to_vec()),30),Some(42));
        assert_eq!(v.observe(&Frame::new(c::NOTIFY,1,b"\x05state\x03\x02".to_vec()),30),None);
        assert_eq!(v.observe(&Frame::new(c::NOTIFY,1,b"\x06volume\x07\0".to_vec()),30),None);
    }
    #[test] fn replies_are_correlated_and_expire() {
        let mut v=Feedback::default();
        let old=Frame::new(c::GET_VOLUME_ACK,13,vec![0,0,0,0,50]);
        v.sent(13,0);
        assert_eq!(v.observe(&sample(45),1000),Some(45));
        assert_eq!(v.observe(&old,2000),None);
        v.sent(13,0);
        v.local(2000,400_000);
        assert_eq!(v.observe(&old,500000),None);
        assert_eq!(v.observe(&sample(49),100000),None);
        v.sent(14,1_000_000);
        assert_eq!(v.observe(&old,1_010_000),None);
        v.sent(13,2_000_000);
        assert_eq!(v.observe(&old,4_000_000),None);
        v.sent(13,4_000_000);
        assert_eq!(v.observe(&old,4_050_000),Some(50));
    }
    #[test] fn slow_or_unsupported_queries_back_off() {
        let mut v=Feedback::default();
        assert!(v.due(0));v.sent(0,0);
        assert!(!v.due(1_000_000));
        assert!(v.due(2_000_000));v.sent(1,2_000_000);
        assert!(v.due(4_000_000));v.sent(2,4_000_000);
        assert!(!v.due(6_000_000));
        assert!(v.due(12_000_000));
    }
}
