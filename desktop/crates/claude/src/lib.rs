//! "claude" module: what Claude Code is doing on this PC. Claude Code's hooks POST events to a tiny
//! loopback receiver; a [`Tracker`] folds them into one state per session; the phone gets a compact
//! snapshot. Only folder name, state, tool name and timing are kept: prompts, file contents and
//! transcript paths in the hook payload are read past and dropped.
pub mod hooks;
pub mod receiver;
pub mod tracker;

pub use receiver::{start, Receiver};
pub use tracker::Tracker;
