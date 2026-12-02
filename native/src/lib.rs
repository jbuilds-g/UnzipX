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
    #[test]
    fn rejects_traversal_and_absolute_paths() {
        for name in ["../evil", "a/../evil", "/etc/passwd", "C:/evil", "a\\evil", "a//b", "./b", "a\0b"] {
            assert!(safe_path(name, false).is_err(), "{name}");
        }
        assert_eq!(safe_path("folder/file.txt", false).unwrap(), "folder/file.txt");
        assert_eq!(safe_path("folder/", true).unwrap(), "folder");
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
}
