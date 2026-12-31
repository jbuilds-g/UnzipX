use jni::{objects::JObject, sys::{jbyteArray, jint, jlong, jstring}, JNIEnv};
use serde::Serialize;
use std::{
    collections::{HashMap, HashSet}, fs::File, io::{Read, Write},
    os::fd::FromRawFd, ptr,
    sync::{Arc, Mutex, OnceLock, atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering}},
};
use zip::ZipArchive;

type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;
const BUFFER: usize = 64 * 1024;
const PREVIEW: u64 = 16 * 1024 * 1024;
const RATIO_FLOOR: u64 = 256 * 1024 * 1024;

#[derive(Serialize)]
struct Entry {
    index: usize, path: String, size: u64, compressed: u64, directory: bool, encrypted: bool,
}
struct Session {
    archive: Mutex<ZipArchive<File>>,
    entries: Vec<Entry>,
    cancelled: AtomicBool,
    written: AtomicU64,
}
static NEXT: AtomicI64 = AtomicI64::new(1);
static SESSIONS: OnceLock<Mutex<HashMap<i64, Arc<Session>>>> = OnceLock::new();
fn sessions() -> &'static Mutex<HashMap<i64, Arc<Session>>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}
fn session(id: i64) -> Result<Arc<Session>> {
    sessions().lock().map_err(|_| "Session lock failed")?.get(&id).cloned().ok_or_else(|| "Archive is closed".into())
}
fn dup_file(fd: jint) -> Result<File> {
    let owned = unsafe { libc::dup(fd) };
    if owned < 0 { return Err(std::io::Error::last_os_error().into()); }
    // Only the duplicate is owned by Rust; Kotlin retains ownership of its original.
    Ok(unsafe { File::from_raw_fd(owned) })
}
fn safe_path(name: &str, directory: bool) -> Result<String> {
    let name = if directory { name.strip_suffix('/').unwrap_or(name) } else { name };
    if name.is_empty() || name.len() > 4096 || name.contains('\\') || name.contains(':')
        || name.chars().any(char::is_control) {
        return Err("Unsafe archive path".into());
    }
    if name.split('/').any(|p| p.is_empty() || p == "." || p == ".." || p.len() > 255)
        || name.split('/').count() > 64 {
        return Err("Unsafe archive path".into());
    }
    Ok(name.to_owned())
}
fn inspect(archive: &ZipArchive<File>) -> Result<Vec<Entry>> {
    if archive.len() > 100_000 { return Err("Archive contains more than 100,000 entries".into()); }
    if archive.has_duplicate_names() { return Err("Archive contains duplicate names".into()); }
    let mut entries = Vec::with_capacity(archive.len());
    let mut paths = HashSet::new();
    let mut files = HashSet::new();
    let mut path_bytes = 0usize;
    for index in 0..archive.len() {
        let f = archive.by_index_data(index)?;
        let directory = f.is_dir();
        let kind = f.unix_mode().unwrap_or(0) & 0o170000;
        if f.is_symlink() || !matches!(kind, 0 | 0o040000 | 0o100000) {
            return Err("Archive contains a link or special file".into());
        }
        let path = safe_path(f.name()?.as_ref(), directory)?;
        path_bytes += path.len();
        if path_bytes > 16 * 1024 * 1024 { return Err("Archive metadata exceeds safety limit".into()); }
        if !paths.insert(path.clone()) { return Err("Archive contains conflicting paths".into()); }
        if !directory { files.insert(path.clone()); }
        entries.push(Entry { index, path, size: f.size(), compressed: f.compressed_size(), directory, encrypted: f.encrypted() });
    }
    for e in &entries {
        let mut p = e.path.as_str();
        while let Some((parent, _)) = p.rsplit_once('/') {
            if files.contains(parent) { return Err("A file is also used as a directory".into()); }
            p = parent;
        }
    }
    Ok(entries)
}
fn copy_bounded<R: Read, W: Write>(input: &mut R, output: &mut W, limit: u64, compressed: u64,
    cancelled: &AtomicBool, progress: &AtomicU64) -> Result<u64> {
    let mut buf = [0u8; BUFFER];
    let mut total = 0u64;
    loop {
        if cancelled.load(Ordering::Relaxed) { return Err("Extraction cancelled".into()); }
        let n = input.read(&mut buf)?;
        if n == 0 { break; }
        total = total.checked_add(n as u64).ok_or("Output size overflow")?;
        if total > limit { return Err("Output exceeds the extraction safety limit".into()); }
        if total > RATIO_FLOOR && total > compressed.saturating_mul(100) {
            return Err("Suspicious compression ratio; extraction stopped for safety".into());
        }
        output.write_all(&buf[..n])?;
        progress.fetch_add(n as u64, Ordering::Relaxed);
    }
    output.flush()?;
    Ok(total)
}
fn extract(s: &Session, index: jint, output: &mut impl Write, limit: u64) -> Result<u64> {
    let e = s.entries.get(index as usize).ok_or("Invalid archive entry")?;
    if e.directory || e.encrypted { return Err("Directory or encrypted file cannot be extracted".into()); }
    let mut archive = s.archive.lock().map_err(|_| "Archive lock failed")?;
    let mut input = archive.by_index(index as usize)?;
    let actual = copy_bounded(&mut input, output, limit.min(e.size), e.compressed, &s.cancelled, &s.written)?;
    if actual != e.size { return Err("Archive size does not match extracted data".into()); }
    Ok(actual)
}
fn fail<T: Copy>(env: &mut JNIEnv, result: Result<T>, fallback: T) -> T {
    match result {
        Ok(v) => v,
        Err(e) => { let _ = env.throw_new("java/io/IOException", e.to_string()); fallback }
    }
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_open(mut env: JNIEnv, _: JObject, fd: jint) -> jlong {
    let result = (|| -> Result<jlong> {
        let archive = ZipArchive::new(dup_file(fd)?)?;
        let entries = inspect(&archive)?;
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        sessions().lock().map_err(|_| "Session lock failed")?.insert(id, Arc::new(Session {
            archive: Mutex::new(archive), entries, cancelled: AtomicBool::new(false), written: AtomicU64::new(0),
        }));
        Ok(id)
    })();
    fail(&mut env, result, 0)
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_list(mut env: JNIEnv, _: JObject, id: jlong) -> jstring {
    let result = (|| -> Result<jstring> {
        let s = session(id)?;
        Ok(env.new_string(serde_json::to_string(&s.entries)?)?.into_raw())
    })();
    fail(&mut env, result, ptr::null_mut())
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_extract(mut env: JNIEnv, _: JObject, id: jlong, index: jint, fd: jint, limit: jlong) -> jlong {
    let result = (|| -> Result<jlong> {
        if limit < 0 { return Err("Invalid output limit".into()); }
        let s = session(id)?;
        let mut output = dup_file(fd)?;
        Ok(extract(&s, index, &mut output, limit as u64)? as jlong)
    })();
    fail(&mut env, result, -1)
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_preview(mut env: JNIEnv, _: JObject, id: jlong, index: jint) -> jbyteArray {
    let result = (|| -> Result<jbyteArray> {
        let s = session(id)?;
        let e = s.entries.get(index as usize).ok_or("Invalid archive entry")?;
        if e.size > PREVIEW { return Err("File exceeds the 16 MB preview limit".into()); }
        let mut bytes = Vec::with_capacity(e.size as usize);
        extract(&s, index, &mut bytes, PREVIEW)?;
        Ok(env.byte_array_from_slice(&bytes)?.into_raw())
    })();
    fail(&mut env, result, ptr::null_mut())
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_cancel(_: JNIEnv, _: JObject, id: jlong) {
    if let Ok(s) = session(id) { s.cancelled.store(true, Ordering::Relaxed); }
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_progress(_: JNIEnv, _: JObject, id: jlong) -> jlong {
    session(id).map(|s| s.written.load(Ordering::Relaxed) as jlong).unwrap_or(0)
}
#[no_mangle]
pub extern "system" fn Java_com_jbuilds_unzipx_archive_NativeZip_close(_: JNIEnv, _: JObject, id: jlong) {
    if let Ok(mut map) = sessions().lock() { map.remove(&id); }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Seek, SeekFrom};

    fn crc32(data: &[u8]) -> u32 {
        let mut crc: u32 = 0xFFFF_FFFF;
        for &byte in data {
            crc ^= byte as u32;
            for _ in 0..8 {
                let mask = (crc & 1).wrapping_neg();
                crc = (crc >> 1) ^ (0xEDB8_8320 & mask);
            }
        }
        !crc
    }

    struct TestEntry<'a> {
        name: &'a str,
        data: &'a [u8],
        unix_mode: u32,
        corrupt_crc: bool,
    }

    fn build_stored_zip(entries: &[TestEntry<'_>]) -> Vec<u8> {
        let mut out = Vec::new();
        let mut central = Vec::new();
        for entry in entries {
            let offset = out.len() as u32;
            let name_bytes = entry.name.as_bytes();
            let crc = crc32(entry.data) ^ if entry.corrupt_crc { 0xDEAD_BEEF } else { 0 };
            let size = entry.data.len() as u32;

            // Local file header (30 bytes)
            out.extend_from_slice(&0x0403_4B50u32.to_le_bytes());
            out.extend_from_slice(&20u16.to_le_bytes()); // version needed
            out.extend_from_slice(&0u16.to_le_bytes());  // flags
            out.extend_from_slice(&0u16.to_le_bytes());  // method: store
            out.extend_from_slice(&0u16.to_le_bytes());  // mod time
            out.extend_from_slice(&0u16.to_le_bytes());  // mod date
            out.extend_from_slice(&crc.to_le_bytes());
            out.extend_from_slice(&size.to_le_bytes());
            out.extend_from_slice(&size.to_le_bytes());
            out.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());  // extra len
            out.extend_from_slice(name_bytes);
            out.extend_from_slice(entry.data);

            // Central directory header (46 bytes)
            central.extend_from_slice(&0x0201_4B50u32.to_le_bytes());
            central.extend_from_slice(&((3u16 << 8) | 20u16).to_le_bytes()); // version made by: Unix
            central.extend_from_slice(&20u16.to_le_bytes()); // version needed
            central.extend_from_slice(&0u16.to_le_bytes());  // flags
            central.extend_from_slice(&0u16.to_le_bytes());  // method: store
            central.extend_from_slice(&0u16.to_le_bytes());  // mod time
            central.extend_from_slice(&0u16.to_le_bytes());  // mod date
            central.extend_from_slice(&crc.to_le_bytes());
            central.extend_from_slice(&size.to_le_bytes());
            central.extend_from_slice(&size.to_le_bytes());
            central.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());  // extra len
            central.extend_from_slice(&0u16.to_le_bytes());  // comment len
            central.extend_from_slice(&0u16.to_le_bytes());  // disk start
            central.extend_from_slice(&0u16.to_le_bytes());  // internal attrs
            central.extend_from_slice(&(entry.unix_mode << 16).to_le_bytes()); // external attrs
            central.extend_from_slice(&offset.to_le_bytes());
            central.extend_from_slice(name_bytes);
        }
        let cd_offset = out.len() as u32;
        let cd_size = central.len() as u32;
        out.extend_from_slice(&central);

        // End of central directory record (22 bytes)
        out.extend_from_slice(&0x0605_4B50u32.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes()); // disk number
        out.extend_from_slice(&0u16.to_le_bytes()); // cd start disk
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&cd_size.to_le_bytes());
        out.extend_from_slice(&cd_offset.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes()); // comment len
        out
    }

    fn temp_zip_file(name: &str, bytes: &[u8]) -> (std::path::PathBuf, File) {
        let mut path = std::env::temp_dir();
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        path.push(format!("unzipx_test_{name}_{}_{nanos}.zip", std::process::id()));
        let mut f = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(true)
            .open(&path)
            .unwrap();
        f.write_all(bytes).unwrap();
        f.seek(SeekFrom::Start(0)).unwrap();
        (path, f)
    }

    #[test]
    fn rejects_traversal_and_absolute_paths() {
        for name in ["../evil", "a/../evil", "/etc/passwd", "C:/evil", "a\\evil", "a//b", "./b", "a\0b"] {
            assert!(safe_path(name, false).is_err(), "{name}");
        }
        assert_eq!(safe_path("folder/file.txt", false).unwrap(), "folder/file.txt");
        assert_eq!(safe_path("folder/", true).unwrap(), "folder");
    }

    #[test]
    fn rejects_excessive_path_depth() {
        let deep = vec!["a"; 65].join("/");
        assert!(safe_path(&deep, false).is_err());
    }

    #[test]
    fn quota_stops_before_writing_over_limit() {
        let mut out = Vec::new();
        let mut data = &b"123456"[..];
        assert!(copy_bounded(&mut data, &mut out, 5, 6, &AtomicBool::new(false), &AtomicU64::new(0)).is_err());
        assert!(out.is_empty());
    }

    #[test]
    fn cancelled_copy_does_not_write() {
        let mut out = Vec::new();
        assert!(copy_bounded(&mut &b"x"[..], &mut out, 10, 1, &AtomicBool::new(true), &AtomicU64::new(0)).is_err());
        assert!(out.is_empty());
    }

    #[test]
    fn inspects_and_extracts_real_zip_with_valid_crc() {
        let bytes = build_stored_zip(&[
            TestEntry { name: "docs/", data: b"", unix_mode: 0o040755, corrupt_crc: false },
            TestEntry { name: "docs/hello.txt", data: b"hello unzipx", unix_mode: 0o100644, corrupt_crc: false },
        ]);
        let (path, file) = temp_zip_file("valid", &bytes);
        let archive = ZipArchive::new(file).unwrap();
        let entries = inspect(&archive).unwrap();
        assert_eq!(entries.len(), 2);
        assert!(entries[0].directory);
        assert_eq!(entries[1].path, "docs/hello.txt");

        let session = Session {
            archive: Mutex::new(archive),
            entries,
            cancelled: AtomicBool::new(false),
            written: AtomicU64::new(0),
        };
        let mut extracted = Vec::new();
        let written = extract(&session, 1, &mut extracted, 1024).unwrap();
        assert_eq!(written, 12);
        assert_eq!(extracted, b"hello unzipx");
        assert_eq!(session.written.load(Ordering::Relaxed), 12);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn rejects_corrupted_crc_during_extraction() {
        let bytes = build_stored_zip(&[
            TestEntry { name: "bad.txt", data: b"tampered", unix_mode: 0o100644, corrupt_crc: true },
        ]);
        let (path, file) = temp_zip_file("bad_crc", &bytes);
        let archive = ZipArchive::new(file).unwrap();
        let entries = inspect(&archive).unwrap();
        let session = Session {
            archive: Mutex::new(archive),
            entries,
            cancelled: AtomicBool::new(false),
            written: AtomicU64::new(0),
        };
        let mut extracted = Vec::new();
        assert!(extract(&session, 0, &mut extracted, 1024).is_err());
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn rejects_symlink_and_special_file_entries() {
        let symlink_zip = build_stored_zip(&[
            TestEntry { name: "link", data: b"/etc/passwd", unix_mode: 0o120777, corrupt_crc: false },
        ]);
        let (p1, f1) = temp_zip_file("symlink", &symlink_zip);
        assert!(inspect(&ZipArchive::new(f1).unwrap()).is_err());
        let _ = std::fs::remove_file(p1);

        let fifo_zip = build_stored_zip(&[
            TestEntry { name: "pipe", data: b"", unix_mode: 0o010644, corrupt_crc: false },
        ]);
        let (p2, f2) = temp_zip_file("fifo", &fifo_zip);
        assert!(inspect(&ZipArchive::new(f2).unwrap()).is_err());
        let _ = std::fs::remove_file(p2);
    }

    #[test]
    fn rejects_duplicate_and_conflicting_paths() {
        let dup_zip = build_stored_zip(&[
            TestEntry { name: "same.txt", data: b"a", unix_mode: 0o100644, corrupt_crc: false },
            TestEntry { name: "same.txt", data: b"b", unix_mode: 0o100644, corrupt_crc: false },
        ]);
        let (p1, f1) = temp_zip_file("dup", &dup_zip);
        assert!(inspect(&ZipArchive::new(f1).unwrap()).is_err());
        let _ = std::fs::remove_file(p1);

        let conflict_zip = build_stored_zip(&[
            TestEntry { name: "item", data: b"file", unix_mode: 0o100644, corrupt_crc: false },
            TestEntry { name: "item/child.txt", data: b"child", unix_mode: 0o100644, corrupt_crc: false },
        ]);
        let (p2, f2) = temp_zip_file("conflict", &conflict_zip);
        assert!(inspect(&ZipArchive::new(f2).unwrap()).is_err());
        let _ = std::fs::remove_file(p2);
    }

    #[test]
    fn rejects_malformed_central_directory() {
        let (path, file) = temp_zip_file("malformed", b"PK\x03\x04not-a-real-zip");
        assert!(ZipArchive::new(file).is_err());
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn rejects_cancelled_extraction_of_real_zip() {
        let bytes = build_stored_zip(&[
            TestEntry { name: "big.bin", data: b"abcdef", unix_mode: 0o100644, corrupt_crc: false },
        ]);
        let (path, file) = temp_zip_file("cancel", &bytes);
        let archive = ZipArchive::new(file).unwrap();
        let entries = inspect(&archive).unwrap();
        let session = Session {
            archive: Mutex::new(archive),
            entries,
            cancelled: AtomicBool::new(true),
            written: AtomicU64::new(0),
        };
        let mut extracted = Vec::new();
        assert!(extract(&session, 0, &mut extracted, 1024).is_err());
        assert!(extracted.is_empty());
        let _ = std::fs::remove_file(path);
    }
}
