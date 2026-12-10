//! File watching for the debug UI hot-reload control.
//!
//! `notify` calls its handler on an internal thread; this module forwards the
//! event over a channel so the UI thread decides when to re-read the file. The
//! watcher only keeps an inspector copy of the JSON; it never applies the file
//! to the running bridge or simulation.

use std::path::{Path, PathBuf};
use std::sync::mpsc::{channel, Receiver, TryRecvError};

use notify::{Event, EventKind, RecommendedWatcher, RecursiveMode, Watcher};

/// A single-file watcher that survives atomic-save/rename patterns by watching
/// the parent directory and matching the target file name.
pub struct SceneWatch {
    path: PathBuf,
    _watcher: RecommendedWatcher,
    events: Receiver<notify::Result<Event>>,
    last_error: Option<String>,
}

impl SceneWatch {
    pub fn new(path: &Path) -> Result<Self, String> {
        let path = path.to_path_buf();
        let directory = path
            .parent()
            .filter(|parent| !parent.as_os_str().is_empty())
            .map(Path::to_path_buf)
            .unwrap_or_else(|| PathBuf::from("."));
        let (sender, events) = channel();
        let mut watcher = notify::recommended_watcher(move |result| {
            // A closed receiver only means the UI dropped the scene; ignore it.
            let _ = sender.send(result);
        })
        .map_err(|error| format!("file watcher unavailable: {error}"))?;
        watcher
            .watch(&directory, RecursiveMode::NonRecursive)
            .map_err(|error| format!("cannot watch {}: {error}", directory.display()))?;
        Ok(Self {
            path,
            _watcher: watcher,
            events,
            last_error: None,
        })
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn last_error(&self) -> Option<&str> {
        self.last_error.as_deref()
    }

    /// Drain pending notifications. Returns true when at least one event refers
    /// to the watched file and is not a mere read access (which would otherwise
    /// make the reload itself trigger another reload).
    pub fn poll(&mut self) -> bool {
        let mut changed = false;
        loop {
            match self.events.try_recv() {
                Ok(Ok(event)) => {
                    if self.matches(&event) && !matches!(event.kind, EventKind::Access(_)) {
                        changed = true;
                    }
                }
                Ok(Err(error)) => {
                    self.last_error = Some(error.to_string());
                }
                Err(TryRecvError::Empty) => return changed,
                Err(TryRecvError::Disconnected) => {
                    self.last_error = Some("file watcher stopped".to_string());
                    return changed;
                }
            }
        }
    }

    fn matches(&self, event: &Event) -> bool {
        if event.paths.is_empty() {
            // Some backends report a directory-level change without a path;
            // the watched directory only contains our file plus siblings, so
            // accept it and let the reload report a parse error if it is wrong.
            return true;
        }
        event.paths.iter().any(|path| {
            path == &self.path
                || path.file_name() == self.path.file_name()
                || path
                    .canonicalize()
                    .ok()
                    .zip(self.path.canonicalize().ok())
                    .is_some_and(|(event, watched)| event == watched)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn watcher_uses_the_parent_directory() {
        let path =
            PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/snapshot-v1.json");
        let watch = SceneWatch::new(&path).expect("fixtures directory exists");
        assert_eq!(path, watch.path());
    }

    #[test]
    fn event_paths_match_by_full_path_or_file_name() {
        let path =
            PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/snapshot-v1.json");
        let watch = SceneWatch::new(&path).expect("fixtures directory exists");
        let exact =
            Event::new(EventKind::Modify(notify::event::ModifyKind::Any)).add_path(path.clone());
        assert!(watch.matches(&exact));

        let renamed = Event::new(EventKind::Create(notify::event::CreateKind::File))
            .add_path(path.with_file_name(".snapshot-v1.json.tmp"));
        assert!(!watch.matches(&renamed));
    }
}
