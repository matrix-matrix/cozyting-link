//! Optional, passive receiver-button diagnostic. No audio, arbitrary strings,
//! packet bodies, device names, network addresses or credentials go to this sink.
use crate::{commands as c, frame::{decode_notify, decode_scalar5, Frame}, rtsp::RtspMessage};
use std::sync::{Arc, atomic::{AtomicBool, AtomicU32, Ordering}};
use std::net::TcpStream;

#[derive(Copy, Clone)]
pub(crate) struct Probe(u32);

impl Probe {
    pub fn open() -> Self {
        static NEXT: AtomicU32 = AtomicU32::new(1);
        let me = Self(NEXT.fetch_add(1, Ordering::Relaxed));
        me.event("open");
        me
    }

    pub fn event(self, event: &str) {
        emit(format!("RX16 link={} t={} {}", self.0, crate::clock::now_us()/1000, event));
    }

    pub fn control(self, f: &Frame, frames: u64, ticks: u64) {
        if f.command == c::GET_VOLUME_ACK {
            if frames < 160 || frames % 2700 < 95 {
                let read = crate::frame::decode_volume_ack(&f.payload).filter(|n| *n <= 100);
                self.event(&format!("volume poll seq={} bytes={} reading={read:?}",f.sequence,f.payload.len()));
            }
            return
        }
        if f.command == c::HEARTBEAT_ACK {
            self.event(&format!("heartbeat frames={frames} ticks={ticks}"));
        } else if f.command != c::HEARTBEAT {
            self.event(&format!("in cmd={:04x} seq={} bytes={} {} frames={frames}",
                        f.command, f.sequence, f.payload.len(), kind(f)));
        }
    }

    pub fn rtsp(self, m: &RtspMessage) {
        if m.is_response() || matches!(m.method(), "VIDEO_LATENCY" | "OPTIONS") {return}
        let method=match m.method() {
            a @ ("PAUSE" | "PLAY" | "RESUME" | "TEARDOWN" | "SET_PARAMETER" | "GET_PARAMETER" |
                 "RECORD" | "SETUP" | "ANNOUNCE" | "STOP" | "FLUSH" | "POST") => a,
            _=>"other",
        };
        // Restrict interpretation to literal transport verbs. Never print URLs, headers or bodies.
        let op = parameter_op(&m.body);
        self.event(&format!("rtsp {method} seq={:?} bytes={} op={op}",m.cseq(),m.body.len()));
    }

    pub fn watch_aux(self, socket:&TcpStream, alive:Arc<AtomicBool>) {
        // The auxiliary connection is normally idle. Only peek at the queued byte
        // count. No payload consumption, no writes and no changes to audio timing.
        let Ok(s)=socket.try_clone() else {return};
        let _=std::thread::Builder::new().name("link-aux-observe".into()).spawn(move||{
            let mut data=[0u8;4096];
            let mut prev=0;
            while alive.load(Ordering::Relaxed) {
                match s.peek(&mut data) {
                    Ok(0)=>{ self.event("aux end");break }
                    Ok(n) if n!=prev=>{prev=n; self.event(&format!("aux queued={n}"))}
                    Ok(_)=>{},
                    Err(e) if matches!(e.kind(), std::io::ErrorKind::Interrupted | std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock)=>{},
                    Err(_)=>break,
                }
                std::thread::sleep(std::time::Duration::from_millis(200));
            }
        });
    }
}

fn parameter_op(b:&[u8])->&'static str {
    let Ok(s)=std::str::from_utf8(b) else {return "none"};
    for line in s.lines().take(16) {
        let Some((key,val))=line.split_once(':') else {continue};
        if !matches!(key.trim(), "wfd_trigger_method"|"action"|"method"|"command"|"play_state"|"state") {continue}
        for op in ["PAUSE","PLAY","RESUME","STOP","TEARDOWN","NEXT","PREVIOUS"] {
            if val.trim().eq_ignore_ascii_case(op) {return op}
        }
    }
    "none"
}

fn kind(f:&Frame)->String {
    match f.command {
        c::NOTIFY=> {
            let Some((name,v))=decode_notify(&f.payload) else {return "notify malformed".into()};
            let key=match name.as_str() {
                "state"|"play"|"status"|"playstate"|"playState"|"play-status"|"playStatus"|"pause"|"resume"|"stop"|"playback"|"play-pause"|
                "key-prev"|"key-next"|"key-pause"|"key-play"|"key-resume"|"deviceInfoEx"|"mediaInfoEx"|"control"|"action"|"event"|"key"|"keycode"|"command"|"next"|"prev"|"volume"|"seize"|"seek"|"mute"|
                "first-audiopcm"|"first-aac"|"first-video"|"mirrorMode"|"mode"|"buffering" => name.as_str(),
                _=>"unknown",
            };
            if key=="volume" && f.payload.len()==12 && f.payload[7]==7 {
                let reading=crate::frame::decode_volume_ack(&f.payload[8..]).filter(|v|*v<=100);
                return format!("notify volume reading={reading:?}")
            }
            let ty=f.payload.get(name.len()+1).copied();
            if let Some(val)=v {format!("notify {key}={val}")}
            else {format!("notify {key} type={ty:?}")}
        }
        c::PAUSE=>"pause-request".into(),
        c::RESUME=>"resume-request".into(),
        c::CLOSE=>"close".into(),
        c::PAUSE_ACK=>"pause-ack".into(),
        c::RESUME_ACK=>"resume-ack".into(),
        c::GET_STATE_ACK=>format!("state-reply {:?}",decode_scalar5(&f.payload)),
        c::SET_VOLUME=>"volume-request".into(),
        c::SET_VOLUME_ACK=>"volume-ack".into(),
        c::GET_VOLUME_ACK=>"volume-reply".into(),
        c::SET_MEDIA_INFO_ACK=>"media-ack".into(),
        c::GET_MEDIA_INFO=>"media-query".into(),
        c::GET_MEDIA_INFO_ACK=>"media-reply".into(),
        _=>"other".into(),
    }
}

#[cfg(any(not(windows),test))]
fn emit(line:String){log::info!("{line}");}

#[cfg(all(windows,not(test)))]
fn emit(line:String){
    use std::sync::{OnceLock,mpsc::{self,SyncSender}};
    use std::io::Write;
    static SINK: OnceLock<SyncSender<String>>=OnceLock::new();
    let tx=SINK.get_or_init(||{
        let (tx,rx)=mpsc::sync_channel::<String>(256);
        let _=std::thread::Builder::new().name("receiver-diagnostics".to_owned()).spawn(move||{
            let Some(dir)=std::env::var_os("LOCALAPPDATA") else {return};
            let path=std::path::PathBuf::from(dir).join("CozyTing.Windows").join("receiver-keys.diag.log");
            while let Ok(msg)=rx.recv() {
                let full=path.metadata().map(|m|m.len()>=192*1024).unwrap_or(false);
                if let Ok(mut f)=std::fs::OpenOptions::new().create(true).write(true).append(!full).truncate(full).open(&path) {
                    let now=std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap_or_default().as_millis();
                    let _=writeln!(f,"{now} {msg}");
                }
            }
        });
        tx
    });
    let _=tx.try_send(line);
}

#[cfg(test)]
mod tests{
    use super::*;
    #[test] fn response_is_not_a_request() {
        for (cmd,want) in [(c::PAUSE_ACK,"pause-ack"),(c::PAUSE,"pause-request"),(c::RESUME_ACK,"resume-ack"),(c::RESUME,"resume-request")] {
            assert_eq!(kind(&Frame::empty(cmd,3)),want);
        }
    }
    #[test] fn telemetry_is_not_a_button() {
        assert_eq!(kind(&Frame::new(c::NOTIFY,1,b"\x05state\x03\x02".to_vec())),"notify state=2");
        assert_eq!(kind(&Frame::new(c::NOTIFY,1,b"\x05seize\x03\x02".to_vec())),"notify seize=2");
        assert_eq!(kind(&Frame::new(c::GET_STATE_ACK,1,vec![0,0,0,0,2])),"state-reply Some(2)");
    }
    #[test] fn no_arbitrary_payloads() {
        assert_eq!(kind(&Frame::new(c::NOTIFY,1,b"\x06secret\x03\x01".to_vec())),"notify unknown=1");
        assert_eq!(kind(&Frame::new(c::NOTIFY,1,vec![255])),"notify malformed");
        assert_eq!(parameter_op(b"title: PAUSE\r\n"),"none");
        assert_eq!(parameter_op(b"wfd_trigger_method: PAUSE\r\n"),"PAUSE");
    }
}
