//! PCPlay: read big game archives from PCPlay's folder instead of a copy.
//!
//! The PCPlay YU-RIS add-on keeps a small working copy of each game. Big
//! `.ypf` archives are not copied: the copy holds an empty placeholder of the
//! same size, and the add-on opens the real file (read-only) before the
//! engine starts. It lists those open files in a map file named by the
//! `PCPLAY_LINKED_FILES` environment variable, one line per file:
//! `<placeholder st_dev> <placeholder st_ino> <open fd> <size>`.
//!
//! [`open`] and [`read`] return the real file for a placeholder and the
//! placeholder path itself for anything else. Reads at a position use
//! [`read_exact_at`] (pread), so several readers of one archive never move
//! each other's position. Added by addons/yuris/patches/linked_files.py.

use std::collections::HashMap;
use std::fs::File;
use std::io;
use std::path::Path;
use std::sync::OnceLock;

const ENV_NAME: &str = "PCPLAY_LINKED_FILES";
const MAX_LINKS: usize = 20_000;

struct Link {
    file: File,
    size: u64,
}

fn links() -> &'static HashMap<(u64, u64), Link> {
    static LINKS: OnceLock<HashMap<(u64, u64), Link>> = OnceLock::new();
    LINKS.get_or_init(load)
}

#[cfg(unix)]
fn load() -> HashMap<(u64, u64), Link> {
    use std::os::fd::FromRawFd;

    let mut map = HashMap::new();
    let Some(path) = std::env::var_os(ENV_NAME) else {
        return map;
    };
    let Ok(text) = std::fs::read_to_string(path) else {
        return map;
    };
    for line in text.lines().take(MAX_LINKS) {
        let parts: Vec<&str> = line.split(' ').collect();
        if parts.len() != 4 {
            continue;
        }
        let (Ok(dev), Ok(ino), Ok(fd), Ok(size)) = (
            parts[0].parse::<u64>(),
            parts[1].parse::<u64>(),
            parts[2].parse::<i32>(),
            parts[3].parse::<u64>(),
        ) else {
            continue;
        };
        if fd < 3 {
            continue;
        }
        // SAFETY: the add-on opened this descriptor for the engine and keeps
        // it open for the life of the process; it is owned here from now on.
        let file = unsafe { File::from_raw_fd(fd) };
        match file.metadata() {
            Ok(meta) if meta.len() == size => {
                map.insert((dev, ino), Link { file, size });
            }
            _ => {
                // Wrong or stale descriptor: leave it alone and do not use it.
                std::mem::forget(file);
            }
        }
    }
    if !map.is_empty() {
        log::info!("pcplay: {} game archive(s) read in place", map.len());
    }
    map
}

#[cfg(not(unix))]
fn load() -> HashMap<(u64, u64), Link> {
    HashMap::new()
}

#[cfg(unix)]
fn linked(path: &Path) -> Option<&'static Link> {
    use std::os::unix::fs::MetadataExt;

    let map = links();
    if map.is_empty() {
        return None;
    }
    let meta = std::fs::metadata(path).ok()?;
    let link = map.get(&(meta.dev(), meta.ino()))?;
    (meta.len() == link.size).then_some(link)
}

#[cfg(not(unix))]
fn linked(_path: &Path) -> Option<&'static Link> {
    None
}

/// Opens `path` for reading; a placeholder opens the real game file.
pub fn open(path: &Path) -> io::Result<File> {
    if let Some(link) = linked(path) {
        use std::io::{Seek, SeekFrom};
        let mut file = link.file.try_clone()?;
        file.seek(SeekFrom::Start(0))?;
        return Ok(file);
    }
    File::open(path)
}

/// Reads all of `path`; a placeholder reads the real game file.
pub fn read(path: &Path) -> io::Result<Vec<u8>> {
    if let Some(link) = linked(path) {
        let len = usize::try_from(link.size)
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "file too large"))?;
        let mut buf = vec![0u8; len];
        let mut file = link.file.try_clone()?;
        read_exact_at(&mut file, &mut buf, 0)?;
        return Ok(buf);
    }
    std::fs::read(path)
}

/// Fills `buf` from byte `pos` of `file` without moving its shared position.
pub fn read_exact_at(file: &mut File, buf: &mut [u8], pos: u64) -> io::Result<()> {
    #[cfg(unix)]
    {
        std::os::unix::fs::FileExt::read_exact_at(file, buf, pos)
    }
    #[cfg(not(unix))]
    {
        use std::io::{Read, Seek, SeekFrom};
        file.seek(SeekFrom::Start(pos))?;
        file.read_exact(buf)
    }
}
