//! Sound Deck Studio External control API v1 client + mock server.
pub mod discovery;
pub mod mock;
pub mod upstream;

pub use discovery::{Discovery, Source};
pub use upstream::SoundDeck;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Status {
    Connected,
    /// Discovery file says External control is off.
    Disabled,
    /// No discovery file, or nothing listening.
    NotRunning,
}
impl Status {
    pub fn as_str(self) -> &'static str {
        match self {
            Status::Connected => "connected",
            Status::Disabled => "disabled",
            Status::NotRunning => "not-running",
        }
    }
}
