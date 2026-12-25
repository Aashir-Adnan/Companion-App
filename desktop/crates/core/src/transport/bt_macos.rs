//! macOS RFCOMM server via IOBluetooth (objc2): publishes an SDP record with our service UUID and
//! registers for incoming RFCOMM channels. All IOBluetooth objects live on one dedicated thread that
//! spins its own NSRunLoop (IOBluetooth delivers callbacks through the run loop).
//! Compiles for macOS targets; NOT run on a real Mac yet (written and type-checked on Linux).
//! The bundle needs NSBluetoothAlwaysUsageDescription (src-tauri/Info.plist) or macOS kills the app.
use super::*;
use objc2::{define_class, msg_send, rc::Retained, runtime::{AnyObject, NSObject}, sel, Message, AnyThread, DefinedClass};
use objc2_foundation::{NSArray, NSDate, NSDictionary, NSMutableDictionary, NSNumber, NSRunLoop, NSString};
use objc2_io_bluetooth::{
    IOBluetoothHostController, IOBluetoothRFCOMMChannel, IOBluetoothSDPServiceRecord, IOBluetoothSDPUUID,
    IOBluetoothUserNotification, IOBluetoothUserNotificationChannelDirection,
};
use std::{cell::RefCell, ffi::c_void, sync::mpsc as std_mpsc, time::{Duration, Instant}};
use tokio::{io::{duplex, AsyncReadExt, AsyncWriteExt}, runtime::Handle, sync::{mpsc, oneshot}};

struct Conn {
    chan: Retained<IOBluetoothRFCOMMChannel>,
    /// phone -> session (data callback pushes here; a tokio task writes it into the pipe)
    to_session: mpsc::UnboundedSender<Vec<u8>>,
    /// session -> phone (a tokio task reads the pipe and pushes here; the run-loop thread writes it)
    from_session: std_mpsc::Receiver<Vec<u8>>,
}
struct Ivars {
    accept: Accept,
    rt: Handle,
    conns: RefCell<Vec<Conn>>,
}

define_class!(
    #[unsafe(super(NSObject))]
    #[ivars = Ivars]
    struct Delegate;

    impl Delegate {
        /// Called by IOBluetooth for each incoming RFCOMM channel.
        #[unsafe(method(newChannelOpened:channel:))]
        fn new_channel(&self, _note: &IOBluetoothUserNotification, chan: &IOBluetoothRFCOMMChannel) {
            let iv = self.ivars();
            let (a, b) = duplex(64 * 1024);
            let (tx_in, mut rx_in) = mpsc::unbounded_channel::<Vec<u8>>();
            let (tx_out, rx_out) = std_mpsc::channel::<Vec<u8>>();
            let (mut rd, mut wr) = tokio::io::split(b);
            iv.rt.spawn(async move {
                while let Some(d) = rx_in.recv().await {
                    if wr.write_all(&d).await.is_err() { break }
                }
            });
            iv.rt.spawn(async move {
                let mut buf = [0u8; 4096];
                loop {
                    match rd.read(&mut buf).await {
                        Ok(n) if n > 0 => if tx_out.send(buf[..n].to_vec()).is_err() { break },
                        _ => break,
                    }
                }
            });
            let chan: Retained<IOBluetoothRFCOMMChannel> = chan.retain();
            let me: &AnyObject = self;
            unsafe { chan.setDelegate(Some(me)) };
            iv.conns.borrow_mut().push(Conn { chan, to_session: tx_in, from_session: rx_out });
            (iv.accept)(Box::new(a), "bt mac".into());
        }

        #[unsafe(method(rfcommChannelData:data:length:))]
        fn data(&self, chan: &IOBluetoothRFCOMMChannel, data: *mut c_void, len: usize) {
            let bytes = unsafe { std::slice::from_raw_parts(data as *const u8, len) }.to_vec();
            if let Some(c) = self.ivars().conns.borrow().iter().find(|c| std::ptr::eq(&*c.chan, chan)) {
                let _ = c.to_session.send(bytes);
            }
        }

        #[unsafe(method(rfcommChannelClosed:))]
        fn closed(&self, chan: &IOBluetoothRFCOMMChannel) {
            // dropping the Conn closes its channels, which ends the session
            self.ivars().conns.borrow_mut().retain(|c| !std::ptr::eq(&*c.chan, chan));
        }
    }
);

fn s(v: &str) -> Retained<NSString> {
    NSString::from_str(v)
}
fn any<T: objc2::Message>(r: Retained<T>) -> Retained<AnyObject> {
    unsafe { Retained::cast_unchecked(r) }
}

/// SDP record: ServiceClassIDList = our UUID, ProtocolDescriptorList = L2CAP + RFCOMM (channel assigned by the system).
fn service_dict() -> Option<Retained<NSDictionary>> {
    unsafe {
        let uuid_bytes = u128::from_str_radix(&protocol::SERVICE_UUID.replace('-', ""), 16).ok()?.to_be_bytes();
        let uuid = IOBluetoothSDPUUID::uuidWithBytes_length(uuid_bytes.as_ptr() as *const c_void, 16)?;
        let chan = NSMutableDictionary::<NSString, AnyObject>::new();
        chan.setObject_forKey(&*any(NSNumber::new_u8(1)), objc2::runtime::ProtocolObject::from_ref(&*s("DataElementSize")));
        chan.setObject_forKey(&*any(NSNumber::new_u8(1)), objc2::runtime::ProtocolObject::from_ref(&*s("DataElementType")));
        chan.setObject_forKey(&*any(NSNumber::new_u8(0)), objc2::runtime::ProtocolObject::from_ref(&*s("DataElementValue")));
        let l2cap = NSArray::from_retained_slice(&[any(IOBluetoothSDPUUID::uuid16(0x0100)?)]);
        let rfcomm = NSArray::from_retained_slice(&[any(IOBluetoothSDPUUID::uuid16(0x0003)?), any(chan)]);
        let d = NSMutableDictionary::<NSString, AnyObject>::new();
        let put = |k: &str, v: Retained<AnyObject>| d.setObject_forKey(&*v, objc2::runtime::ProtocolObject::from_ref(&*s(k)));
        put("0001 - ServiceClassIDList", any(NSArray::from_retained_slice(&[any(uuid)])));
        put("0004 - ProtocolDescriptorList", any(NSArray::from_retained_slice(&[any(l2cap), any(rfcomm)])));
        put("0100 - ServiceName", any(s("Companion App")));
        Some(Retained::cast_unchecked(Retained::into_super(d)))
    }
}

type Init = Result<(), Unavailable>;

fn run(accept: Accept, report: Report, rt: Handle, init: oneshot::Sender<Init>) {
    let ctl = unsafe { IOBluetoothHostController::defaultController() };
    let Some(ctl) = ctl else {
        let _ = init.send(Err(Unavailable(State::NoAdapter, "No Bluetooth adapter found".into())));
        return;
    };
    let denied = || Unavailable(State::Error, "Bluetooth access failed. Allow Companion App under System Settings > Privacy & Security > Bluetooth.".into());
    let Some(dict) = service_dict() else { return drop(init.send(Err(denied()))) };
    let Some(rec) = (unsafe { IOBluetoothSDPServiceRecord::publishedServiceRecordWithDictionary(Some(&*dict)) }) else {
        return drop(init.send(Err(denied())));
    };
    let mut chan_id: u8 = 0;
    if unsafe { rec.getRFCOMMChannelID(&mut chan_id) } != 0 {
        return drop(init.send(Err(denied())));
    }
    let this = Delegate::alloc().set_ivars(Ivars { accept, rt, conns: RefCell::new(vec![]) });
    let del: Retained<Delegate> = unsafe { msg_send![super(this), init] };
    let target: &AnyObject = &del;
    let note = unsafe {
        IOBluetoothRFCOMMChannel::registerForChannelOpenNotifications_selector_withChannelID_direction(
            Some(target),
            Some(sel!(newChannelOpened:channel:)),
            chan_id,
            IOBluetoothUserNotificationChannelDirection::Incoming,
        )
    };
    if note.is_none() {
        return drop(init.send(Err(denied())));
    }
    let _ = init.send(Ok(()));

    let mut last_poll = Instant::now() - Duration::from_secs(10);
    loop {
        // IOBluetooth callbacks fire inside the run loop; wake every 20 ms to flush session -> phone writes
        NSRunLoop::currentRunLoop().runUntilDate(&NSDate::dateWithTimeIntervalSinceNow(0.02));
        for c in del.ivars().conns.borrow().iter() {
            while let Ok(mut buf) = c.from_session.try_recv() {
                let mtu = (unsafe { c.chan.getMTU() } as usize).clamp(16, 1000);
                for part in buf.chunks_mut(mtu) {
                    unsafe { c.chan.writeSync_length(part.as_mut_ptr() as *mut c_void, part.len() as u16) };
                }
            }
        }
        if last_poll.elapsed() > Duration::from_secs(3) {
            last_poll = Instant::now();
            let addr = unsafe { ctl.addressAsString() }.map(|a| a.to_string().replace('-', ":").to_uppercase()).unwrap_or_default();
            report(if unsafe { ctl.powerState() }.0 == 1 { State::Ready } else { State::Off }, &addr);
        }
    }
}

pub async fn serve(accept: Accept, report: Report) -> anyhow::Result<()> {
    let (tx, rx) = oneshot::channel();
    let rt = Handle::current();
    std::thread::Builder::new().name("iobluetooth".into()).spawn(move || run(accept, report, rt, tx))?;
    match rx.await {
        Ok(Ok(())) => std::future::pending().await, // the thread runs for the life of the process
        Ok(Err(u)) => Err(u.into()),
        Err(_) => Err(Unavailable(State::Error, "IOBluetooth thread exited".into()).into()),
    }
}
