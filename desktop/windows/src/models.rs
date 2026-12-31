// SPDX-License-Identifier: GPL-3.0-or-later
//! Verified model downloads and the bundled English pack.
use flate2::read::MultiGzDecoder;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    fs::{self, File},
    io::{Read, Write},
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicU64, Ordering},
        Mutex, OnceLock,
    },
};

const CATALOG: &str = include_str!("../../linux/catalog.json");
const ENGLISH: &str = include_str!("../english.json");
static INSTALL: Mutex<()> = Mutex::new(());
static SEQUENCE: AtomicU64 = AtomicU64::new(0);

fn catalog() -> &'static Value {
    static C: OnceLock<Value> = OnceLock::new();
    C.get_or_init(|| serde_json::from_str(CATALOG).expect("invalid embedded model catalog"))
}
fn parts(code: &str) -> Result<[&'static str; 3], String> {
    let c = catalog();
    let model = c["languages"][code]["model"]
        .as_str()
        .ok_or_else(|| format!("Unknown recognition language: {code}"))?;
    Ok([
        c["shared"]["vad"].as_str().unwrap(),
        c["shared"]["para"].as_str().unwrap(),
        model,
    ])
}
fn root() -> PathBuf {
    crate::data_dir()
        .join("models")
        .join(catalog()["revision"].as_str().unwrap())
}
fn marker(path: &Path) -> PathBuf {
    let mut name = path.as_os_str().to_os_string();
    name.push(".json");
    PathBuf::from(name)
}
fn hash(path: &Path) -> Result<String, String> {
    let mut file = File::open(path).map_err(|e| format!("{}: {e}", path.display()))?;
    let mut digest = Sha256::new();
    let mut buf = [0u8; 65536];
    loop {
        let n = file.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        digest.update(&buf[..n]);
    }
    Ok(format!("{:x}", digest.finalize()))
}
fn valid_digest(s: &str) -> bool {
    s.len() == 64
        && s.bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}
fn verified(path: &Path, name: &str) -> bool {
    let check = || -> Option<bool> {
        let m: Value = serde_json::from_slice(&fs::read(marker(path)).ok()?).ok()?;
        let metadata = fs::metadata(path).ok()?;
        let digest = m["sha256"].as_str()?;
        if !metadata.is_file()
            || metadata.len() == 0
            || metadata.len() != m["size"].as_u64()?
            || m["archive_sha256"].as_str()? != catalog()["files"][name]["sha256"].as_str()?
            || !valid_digest(digest)
        {
            return Some(false);
        }
        Some(hash(path).ok()? == digest)
    };
    check().unwrap_or(false)
}
fn bundled_dir() -> Option<PathBuf> {
    Some(std::env::current_exe().ok()?.parent()?.join("models"))
}
fn bundled_verified(dir: &Path, name: &str) -> bool {
    let manifest: Value = match serde_json::from_str(ENGLISH) {
        Ok(m) => m,
        Err(_) => return false,
    };
    match manifest[name].as_str() {
        Some(expected) if valid_digest(expected) => hash(&dir.join(name))
            .map(|h| h == expected)
            .unwrap_or(false),
        _ => false,
    }
}
fn bundle_eligible(name: &str) -> bool {
    parts("en").unwrap().contains(&name)
}
fn cached_present(path: &Path, name: &str) -> bool {
    let check = || -> Option<bool> {
        let m: Value = serde_json::from_slice(&fs::read(marker(path)).ok()?).ok()?;
        let metadata = fs::metadata(path).ok()?;
        Some(
            metadata.is_file()
                && metadata.len() > 0
                && metadata.len() == m["size"].as_u64()?
                && m["archive_sha256"].as_str()? == catalog()["files"][name]["sha256"].as_str()?
                && valid_digest(m["sha256"].as_str()?),
        )
    };
    check().unwrap_or(false)
}
fn bundled_present(dir: &Path, name: &str) -> bool {
    let manifest: Value = match serde_json::from_str(ENGLISH) {
        Ok(m) => m,
        Err(_) => return false,
    };
    bundle_eligible(name)
        && manifest[name].as_str().is_some_and(valid_digest)
        && fs::metadata(dir.join(name)).is_ok_and(|m| m.is_file() && m.len() > 0)
}
fn paths(code: &str) -> Result<[PathBuf; 3], String> {
    let names = parts(code)?;
    let bundle = bundled_dir();
    let root = root();
    let mut out = Vec::new();
    for name in names {
        let cached = root.join(name);
        if verified(&cached, name) {
            out.push(cached);
        } else if let Some(dir) = bundle
            .as_ref()
            .filter(|d| bundle_eligible(name) && bundled_verified(d, name))
        {
            out.push(dir.join(name));
        } else {
            return Err(format!(
                "Model missing or damaged ({name}). Download it again."
            ));
        }
    }
    Ok(out.try_into().unwrap())
}
pub fn languages() -> Vec<(String, String)> {
    let mut result: Vec<_> = catalog()["languages"]
        .as_object()
        .unwrap()
        .iter()
        .map(|(code, v)| (code.clone(), v["label"].as_str().unwrap().to_owned()))
        .collect();
    result.sort_by(|a, b| a.1.cmp(&b.1).then_with(|| a.0.cmp(&b.0)));
    result
}
/// Fast availability hint; use `installed` or `load` for full verification.
pub fn present(code: &str) -> bool {
    let Ok(names) = parts(code) else { return false };
    let root = root();
    let bundle = bundled_dir();
    names.into_iter().all(|name| {
        cached_present(&root.join(name), name)
            || bundle.as_ref().is_some_and(|d| bundled_present(d, name))
    })
}
pub fn installed(code: &str) -> bool {
    paths(code).is_ok()
}
pub fn load(code: &str) -> Result<tinyasr::Models, String> {
    let [vad, para, model] = paths(code)?;
    let mut models = tinyasr::Models::load_file(model, vad)
        .map_err(|e| format!("TinyASR could not load model: {e}"))?;
    models
        .set_para_file(Some(&para))
        .map_err(|e| format!("TinyASR could not load paragraph formatting: {e}"))?;
    models.set_threads(2);
    Ok(models)
}
struct Stage(PathBuf);
impl Drop for Stage {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}
fn stage(root: &Path) -> Result<Stage, String> {
    for _ in 0..100 {
        let p = root.join(format!(
            ".download-{}-{}",
            std::process::id(),
            SEQUENCE.fetch_add(1, Ordering::Relaxed)
        ));
        match fs::create_dir(&p) {
            Ok(()) => return Ok(Stage(p)),
            Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => continue,
            Err(e) => return Err(e.to_string()),
        }
    }
    Err("Cannot create model staging directory".into())
}
fn install_part(root: &Path, name: &str, report: &impl Fn(u64)) -> Result<(), String> {
    let spec = &catalog()["files"][name];
    let size = spec["bytes"].as_u64().ok_or("Invalid catalog size")?;
    let expected = spec["sha256"].as_str().ok_or("Invalid catalog checksum")?;
    let stage = stage(root)?;
    let archive = stage.0.join("archive");
    let raw = stage.0.join("model");
    let mut target = File::create(&archive).map_err(|e| e.to_string())?;
    let url = format!("{}{}.gz", catalog()["base_url"].as_str().unwrap(), name);
    let mut digest = Sha256::new();
    let mut count = 0u64;
    http::download(&url, |block| {
        count = count
            .checked_add(block.len() as u64)
            .ok_or("Download size overflow")?;
        if count > size {
            return Err(format!("{name}: unexpected download size"));
        }
        digest.update(block);
        target.write_all(block).map_err(|e| e.to_string())?;
        report(count);
        Ok(())
    })?;
    drop(target);
    if count != size {
        return Err(format!("{name}: incomplete download"));
    }
    if format!("{:x}", digest.finalize()) != expected {
        return Err(format!("{name}: model checksum mismatch"));
    }
    let mut decoder = MultiGzDecoder::new(File::open(&archive).map_err(|e| e.to_string())?);
    let mut output = File::create(&raw).map_err(|e| e.to_string())?;
    let mut raw_hash = Sha256::new();
    let mut raw_size = 0u64;
    let mut buf = [0u8; 65536];
    loop {
        let n = decoder
            .read(&mut buf)
            .map_err(|e| format!("{name}: invalid gzip: {e}"))?;
        if n == 0 {
            break;
        }
        raw_size = raw_size
            .checked_add(n as u64)
            .ok_or("Model size overflow")?;
        output.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        raw_hash.update(&buf[..n]);
    }
    if raw_size == 0 {
        return Err(format!("{name}: empty model"));
    }
    drop(output);
    let metadata = json!({"archive_sha256": expected, "size": raw_size, "sha256": format!("{:x}", raw_hash.finalize())});
    let meta = stage.0.join("metadata");
    fs::write(&meta, metadata.to_string()).map_err(|e| e.to_string())?;
    let dest = root.join(name);
    let _ = fs::remove_file(marker(&dest));
    if dest.exists() {
        fs::remove_file(&dest).map_err(|e| e.to_string())?;
    }
    fs::rename(raw, &dest).map_err(|e| e.to_string())?;
    fs::rename(meta, marker(&dest)).map_err(|e| e.to_string())?;
    Ok(())
}
pub fn install(code: &str, progress: impl Fn(u32)) -> Result<(), String> {
    let names = parts(code)?;
    let last = std::cell::Cell::new(None);
    let report = |value| {
        if last.get() != Some(value) {
            last.set(Some(value));
            progress(value);
        }
    };
    report(0);
    let _guard = INSTALL
        .lock()
        .map_err(|_| "Model installer lock poisoned")?;
    let root = root();
    fs::create_dir_all(&root).map_err(|e| e.to_string())?;
    let bundle = bundled_dir();
    let missing: Vec<_> = names
        .into_iter()
        .filter(|name| {
            !verified(&root.join(name), name)
                && !bundle
                    .as_ref()
                    .is_some_and(|d| bundle_eligible(name) && bundled_verified(d, name))
        })
        .collect();
    let total: u64 = missing
        .iter()
        .map(|n| catalog()["files"][*n]["bytes"].as_u64().unwrap())
        .sum();
    let mut completed = 0;
    for name in missing {
        install_part(&root, name, &|n| {
            report(((completed + n) * 99 / total) as u32)
        })?;
        completed += catalog()["files"][name]["bytes"].as_u64().unwrap();
    }
    report(100);
    Ok(())
}

#[cfg(windows)]
mod http {
    use std::{ffi::c_void, ptr};
    use windows_sys::Win32::Networking::WinHttp::*;
    fn wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(Some(0)).collect()
    }
    type InternetHandle = *mut c_void;
    struct Handle(InternetHandle);
    impl Drop for Handle {
        fn drop(&mut self) {
            unsafe {
                WinHttpCloseHandle(self.0);
            }
        }
    }
    fn handle(h: InternetHandle) -> Result<Handle, String> {
        if h.is_null() {
            Err(std::io::Error::last_os_error().to_string())
        } else {
            Ok(Handle(h))
        }
    }
    // Only HTTPS, default port, no userinfo; never follow a downgrade or an ambiguous authority.
    fn split(url: &str) -> Result<(&str, &str), String> {
        let rest = url
            .strip_prefix("https://")
            .ok_or("Only HTTPS model URLs are allowed")?;
        let end = rest.find('/').unwrap_or(rest.len());
        let host = &rest[..end];
        if host.is_empty()
            || !host
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-')
        {
            return Err("Invalid model URL host".into());
        }
        let path = if end == rest.len() { "/" } else { &rest[end..] };
        if path.contains('#') || path.contains('\r') || path.contains('\n') {
            return Err("Invalid model URL path".into());
        }
        Ok((host, path))
    }
    pub(super) fn download(
        url: &str,
        mut receive: impl FnMut(&[u8]) -> Result<(), String>,
    ) -> Result<(), String> {
        unsafe {
            let session = handle(WinHttpOpen(
                wide("TinyFlow/1.0").as_ptr(),
                WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
                ptr::null(),
                ptr::null(),
                0,
            ))?;
            if WinHttpSetTimeouts(session.0, 45000, 45000, 45000, 45000) == 0 {
                return Err(std::io::Error::last_os_error().to_string());
            }
            let mut url = url.to_owned();
            for _ in 0..10 {
                let (host, path) = split(&url)?;
                let connection = handle(WinHttpConnect(session.0, wide(host).as_ptr(), 443, 0))?;
                let request = handle(WinHttpOpenRequest(
                    connection.0,
                    wide("GET").as_ptr(),
                    wide(path).as_ptr(),
                    ptr::null(),
                    ptr::null(),
                    ptr::null(),
                    WINHTTP_FLAG_SECURE,
                ))?;
                let mut disabled = WINHTTP_DISABLE_REDIRECTS;
                if WinHttpSetOption(
                    request.0,
                    WINHTTP_OPTION_DISABLE_FEATURE,
                    &mut disabled as *mut _ as *mut c_void,
                    std::mem::size_of_val(&disabled) as u32,
                ) == 0
                {
                    return Err(std::io::Error::last_os_error().to_string());
                }
                let header = wide("Accept-Encoding: identity\r\n");
                if WinHttpSendRequest(
                    request.0,
                    header.as_ptr(),
                    u32::MAX,
                    ptr::null_mut(),
                    0,
                    0,
                    0,
                ) == 0
                    || WinHttpReceiveResponse(request.0, ptr::null_mut()) == 0
                {
                    return Err(std::io::Error::last_os_error().to_string());
                }
                let mut status = 0u32;
                let mut len = 4u32;
                if WinHttpQueryHeaders(
                    request.0,
                    WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                    ptr::null(),
                    &mut status as *mut _ as *mut c_void,
                    &mut len,
                    ptr::null_mut(),
                ) == 0
                {
                    return Err(std::io::Error::last_os_error().to_string());
                }
                if [301, 302, 303, 307, 308].contains(&status) {
                    let mut size = 0u32;
                    WinHttpQueryHeaders(
                        request.0,
                        WINHTTP_QUERY_LOCATION,
                        ptr::null(),
                        ptr::null_mut(),
                        &mut size,
                        ptr::null_mut(),
                    );
                    if size == 0 || size > 65536 {
                        return Err("Invalid redirect location".into());
                    }
                    let mut location = vec![0u16; (size as usize + 1) / 2];
                    if WinHttpQueryHeaders(
                        request.0,
                        WINHTTP_QUERY_LOCATION,
                        ptr::null(),
                        location.as_mut_ptr() as *mut c_void,
                        &mut size,
                        ptr::null_mut(),
                    ) == 0
                    {
                        return Err(std::io::Error::last_os_error().to_string());
                    }
                    let location = String::from_utf16(&location[..(size as usize / 2)])
                        .map_err(|e| e.to_string())?
                        .trim_end_matches('\0')
                        .to_owned();
                    url = if location.starts_with('/') && !location.starts_with("//") {
                        format!("https://{host}{location}")
                    } else {
                        location
                    };
                    split(&url)?;
                    continue;
                }
                if status != 200 {
                    return Err(format!("Model HTTP {status}"));
                }
                let mut buf = [0u8; 65536];
                loop {
                    let mut read = 0u32;
                    if WinHttpReadData(
                        request.0,
                        buf.as_mut_ptr() as *mut c_void,
                        buf.len() as u32,
                        &mut read,
                    ) == 0
                    {
                        return Err(std::io::Error::last_os_error().to_string());
                    }
                    if read == 0 {
                        break;
                    }
                    receive(&buf[..read as usize])?;
                }
                return Ok(());
            }
            Err("Too many model redirects".into())
        }
    }
    #[cfg(test)]
    mod tests {
        use super::split;
        #[test]
        fn redirects_require_safe_https_authority() {
            assert!(split("https://cdn.example/a?b=1").is_ok());
            for u in [
                "http://example/a",
                "https://user@example/a",
                "https://example:443/a",
                "https://example/a\r\nX:y",
            ] {
                assert!(split(u).is_err());
            }
        }
    }
}
#[cfg(not(windows))]
mod http {
    pub(super) fn download(
        _: &str,
        _: impl FnMut(&[u8]) -> Result<(), String>,
    ) -> Result<(), String> {
        Err("Model downloads require Windows".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn catalog_is_sorted_and_packs_are_shared() {
        let l = languages();
        assert!(l
            .windows(2)
            .all(|w| (&w[0].1, &w[0].0) < (&w[1].1, &w[1].0)));
        assert!(l.iter().any(|(c, _)| c == "en"));
        assert_eq!(parts("en").unwrap()[2], parts("ru").unwrap()[2]);
        assert!(parts("invalid").is_err());
    }
    #[test]
    fn digest_validation_is_strict() {
        assert!(valid_digest(&"a".repeat(64)));
        assert!(!valid_digest(&"A".repeat(64)));
        assert!(!valid_digest("abc"));
    }
    #[test]
    fn missing_bundle_is_not_trusted() {
        assert!(!bundled_verified(
            Path::new("nonexistent-model-directory"),
            "silero_vad.onnx"
        ));
        assert!(!installed("not-a-language"));
    }
}
