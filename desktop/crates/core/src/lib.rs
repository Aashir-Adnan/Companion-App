//! Companion core: module registry, per-phone sessions, transports, shared app state.
pub mod app;
pub mod claude_module;
pub mod firewall;
pub mod lockout;
pub mod module;
pub mod session;
pub mod transport;

pub use app::{qr_svg, Companion, Config, UiState};
