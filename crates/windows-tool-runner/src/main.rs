mod computer;
use anyhow::{Context, Result, anyhow, bail, ensure};
use portable_pty::{CommandBuilder, MasterPty, PtySize, native_pty_system};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::{
    collections::HashMap,
    fs,
    io::{BufRead, Read, Seek, SeekFrom, Write},
    path::{Component, Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::{Arc, Mutex},
    thread,
    time::{Duration, Instant},
};
use uuid::Uuid;
use walkdir::WalkDir;

type Shared = Arc<State>;
struct Terminal {
    master: Box<dyn MasterPty + Send>,
    writer: Box<dyn Write + Send>,
    killer: Box<dyn portable_pty::ChildKiller + Send + Sync>,
}
struct State {
    secret: String,
    roots: Mutex<HashMap<String, PathBuf>>,
    files_lock: Mutex<()>,
    terminals: Mutex<HashMap<String, Terminal>>,
    processes: Mutex<HashMap<String, Arc<Mutex<Child>>>>,
    out: Mutex<std::io::Stdout>,
}
fn emit(s: &State, v: Value) {
    if let Ok(mut out) = s.out.lock() {
        let _ = writeln!(out, "{}", v);
        let _ = out.flush();
    }
}
fn text<'a>(v: &'a Value, k: &str) -> Result<&'a str> {
    v.get(k)
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow!("Feld fehlt: {k}"))
}
fn digest(b: &[u8]) -> String {
    format!("{:x}", Sha256::digest(b))
}
fn protected(name: &str) -> bool {
    let n = name.to_lowercase();
    [
        ".git",
        ".data",
        ".adis-backups",
        "node_modules",
        "target",
        ".env",
    ]
    .contains(&n.as_str())
        || n.starts_with(".env.")
        || [".token", ".pem", ".p12", ".key"]
            .iter()
            .any(|e| n.ends_with(e))
}
fn validate_component(name: &str) -> Result<()> {
    let base = name.split('.').next().unwrap_or("").to_uppercase();
    ensure!(
        !name.ends_with(['.', ' '])
            && !name.contains([':', '\0', '<', '>', '"', '|', '?', '*'])
            && !name.chars().any(char::is_control)
            && !matches!(
                base.as_str(),
                "CON"
                    | "PRN"
                    | "AUX"
                    | "NUL"
                    | "COM1"
                    | "COM2"
                    | "COM3"
                    | "COM4"
                    | "COM5"
                    | "COM6"
                    | "COM7"
                    | "COM8"
                    | "COM9"
                    | "LPT1"
                    | "LPT2"
                    | "LPT3"
                    | "LPT4"
                    | "LPT5"
                    | "LPT6"
                    | "LPT7"
                    | "LPT8"
                    | "LPT9"
            ),
        "Ungueltiger Windows-Dateiname"
    );
    ensure!(!protected(name), "Geschuetzter Ordner oder Geheimnisdatei");
    Ok(())
}
fn checked_metadata(path: &Path) -> Result<Option<fs::Metadata>> {
    let m = match fs::symlink_metadata(path) {
        Ok(metadata) => metadata,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(e.into()),
    };
    ensure!(!m.file_type().is_symlink(), "Verknuepfungen sind gesperrt");
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        ensure!(m.file_attributes() & 0x400 == 0, "Junction/Reparse Point ist gesperrt");
    }
    Ok(Some(m))
}

fn relative_parts(relative: &str) -> Result<Vec<&std::ffi::OsStr>> {
    ensure!(
        relative.len() < 2048 && !relative.contains([':', '\0']),
        "Ungueltiger Pfad"
    );
    let mut parts = Vec::new();
    for part in Path::new(relative).components() {
        match part {
            Component::Normal(p) => {
                let name = p.to_string_lossy();
                validate_component(&name)?;
                parts.push(p);
            }
            Component::CurDir => {}
            _ => bail!("Pfad verlaesst Workspace"),
        }
    }
    Ok(parts)
}

fn safe_path(root: &Path, relative: &str, existing: bool) -> Result<PathBuf> {
    let mut path = root.to_path_buf();
    for part in relative_parts(relative)? {
        path.push(part);
        checked_metadata(&path)?;
    }
    if existing {
        ensure!(
            path.canonicalize()?.starts_with(root),
            "Pfad verlaesst Workspace"
        );
    } else {
        ensure!(
            path.parent()
                .ok_or_else(|| anyhow!("Elternpfad fehlt"))?
                .canonicalize()?
                .starts_with(root),
            "Zielordner fehlt oder verlaesst Workspace"
        );
    }
    Ok(path)
}

fn checked_directory(path: &Path, root: &Path) -> Result<()> {
    if checked_metadata(path)?.is_none() {
        match fs::create_dir(path) {
            Ok(()) => (),
            Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => (),
            Err(error) => return Err(error.into()),
        }
    }
    ensure!(
        checked_metadata(path)?.is_some_and(|metadata| metadata.is_dir())
            && path.canonicalize()?.starts_with(root),
        "Zielordner fehlt oder verlaesst Workspace"
    );
    Ok(())
}

/// Fully prevalidate the path, then create only missing ancestors in the workspace.
fn create_file_parents(root: &Path, relative: &str) -> Result<PathBuf> {
    let parts = relative_parts(relative)?;
    let (filename, parents) = parts.split_last().ok_or_else(|| anyhow!("Dateiname fehlt"))?;
    let mut path = root.to_path_buf();
    for parent in parents {
        path.push(parent);
        checked_directory(&path, root)?;
    }
    path.push(filename);
    checked_metadata(&path)?;
    Ok(path)
}

fn write_project_file(root: &Path, args: &Value) -> Result<Value> {
    let relative = text(args, "path")?;
    let mut bytes = text(args, "content")?.as_bytes().to_vec();
    ensure!(bytes.len() <= 1024 * 1024, "Schreibabschnitt maximal 1 MiB");
    // An edit requires an existing parent and the hash of the old contents.
    // Only a new file can create missing directories.
    let path = if args["expectedHash"].is_null() {
        create_file_parents(root, relative)
    } else {
        safe_path(root, relative, true)
    }.with_context(|| format!("Projektpfad {relative}"))?;

    let backup = if let Some(metadata) = checked_metadata(&path)? {
        ensure!(metadata.is_file(), "Nur regulaere Projektdateien");
        ensure!(metadata.len() <= 16 * 1024 * 1024, "Datei fuer diesen Editor zu gross");
        let parent = path.parent().ok_or_else(|| anyhow!("Elternpfad fehlt"))?;
        ensure!(parent.canonicalize()?.starts_with(root), "Projektpfad verlaesst Workspace");
        let old = fs::read(&path)?;
        ensure!(args["expectedHash"].as_str() == Some(digest(&old).as_str()),
            "Konflikt: Datei seit Lesen geaendert");
        if args["append"].as_bool() == Some(true) {
            let mut appended = old.clone();
            appended.extend_from_slice(&bytes);
            bytes = appended;
        }
        Some(save_backup(root, &path, &old)?)
    } else {
        ensure!(args["expectedHash"].is_null(), "Neue Datei erwartet keinen Hash");
        None
    };

    let temporary = path.with_file_name(format!(".adis-write-{}", Uuid::new_v4()));
    let mut file = fs::OpenOptions::new().write(true).create_new(true).open(&temporary)?;
    let written = (|| -> Result<()> {
        file.write_all(&bytes)?;
        file.sync_all()?;
        drop(file);
        fs::rename(&temporary, &path)?;
        Ok(())
    })();
    if written.is_err() {
        let _ = fs::remove_file(&temporary);
    }
    written.with_context(|| format!("Datei {relative} konnte nicht geschrieben werden"))?;
    Ok(json!({"path":relative,"sha256":digest(&bytes),"bytes":bytes.len(),"backup":backup}))
}
fn search_entry_allowed(root: &Path, entry: &walkdir::DirEntry) -> bool {
    if entry.depth() == 0 {
        return true;
    }
    let Ok(relative) = entry.path().strip_prefix(root) else {
        return false;
    };
    if relative.to_string_lossy().len() >= 2048
        || validate_component(&entry.file_name().to_string_lossy()).is_err()
        || entry.file_type().is_symlink()
    {
        return false;
    }
    // Validate and prune directory ancestry once, not again for every child.
    // Opened files below get their own final-handle-path and reparse checks.
    if entry.file_type().is_dir() {
        safe_path(root, &relative.to_string_lossy(), true).is_ok()
    } else {
        entry.file_type().is_file()
    }
}
fn open_search_file(root: &Path, path: &Path) -> Result<(fs::File, u64)> {
    let mut options = fs::OpenOptions::new();
    options.read(true);
    #[cfg(windows)]
    {
        use std::os::windows::fs::OpenOptionsExt;
        use windows::Win32::Storage::FileSystem::FILE_FLAG_OPEN_REPARSE_POINT;
        options.custom_flags(FILE_FLAG_OPEN_REPARSE_POINT.0);
    }
    let file = options.open(path)?;
    let metadata = file.metadata()?;
    ensure!(metadata.is_file(), "Nur regulaere Suchdateien");
    #[cfg(windows)]
    let final_path = {
        use std::os::windows::{ffi::OsStringExt, fs::MetadataExt, io::AsRawHandle};
        use windows::Win32::{
            Foundation::HANDLE,
            Storage::FileSystem::{
                FILE_NAME_NORMALIZED, GETFINALPATHNAMEBYHANDLE_FLAGS, GetFinalPathNameByHandleW,
                VOLUME_NAME_DOS,
            },
        };
        ensure!(
            metadata.file_attributes() & 0x400 == 0,
            "Suchdatei ist ein Reparse Point"
        );
        let mut buffer = vec![0u16; 512];
        let mut length = unsafe {
            GetFinalPathNameByHandleW(
                HANDLE(file.as_raw_handle()),
                &mut buffer,
                GETFINALPATHNAMEBYHANDLE_FLAGS(FILE_NAME_NORMALIZED.0 | VOLUME_NAME_DOS.0),
            )
        } as usize;
        if length >= buffer.len() && length < 32768 {
            buffer.resize(length + 1, 0);
            length = unsafe {
                GetFinalPathNameByHandleW(
                    HANDLE(file.as_raw_handle()),
                    &mut buffer,
                    GETFINALPATHNAMEBYHANDLE_FLAGS(FILE_NAME_NORMALIZED.0 | VOLUME_NAME_DOS.0),
                )
            } as usize;
        }
        ensure!(
            length > 0 && length < buffer.len(),
            "Endgueltiger Suchpfad fehlt"
        );
        PathBuf::from(std::ffi::OsString::from_wide(&buffer[..length]))
    };
    #[cfg(not(windows))]
    let final_path = {
        ensure!(
            !fs::symlink_metadata(path)?.file_type().is_symlink(),
            "Suchdatei ist eine Verknuepfung"
        );
        path.canonicalize()?
    };
    let relative = final_path
        .strip_prefix(root)
        .map_err(|_| anyhow!("Suchdatei verlaesst Workspace"))?;
    ensure!(relative.to_string_lossy().len() < 2048, "Suchpfad zu lang");
    for part in relative.components() {
        match part {
            Component::Normal(name) => validate_component(&name.to_string_lossy())?,
            _ => bail!("Ungueltiger endgueltiger Suchpfad"),
        }
    }
    // Read the validated open handle, never reopen a potentially swapped path.
    Ok((file, metadata.len()))
}
fn search_files(root: &Path, query: &str, mode: &str) -> Result<Value> {
    let query = query.to_lowercase();
    let mut hits = vec![];
    let mut scanned = 0;
    let start = Instant::now();
    for entry in WalkDir::new(root)
        .follow_links(false)
        .into_iter()
        .filter_entry(|entry| {
            start.elapsed() <= Duration::from_secs(8) && search_entry_allowed(root, entry)
        })
    {
        let entry = entry?;
        if !entry.file_type().is_file() {
            continue;
        }
        scanned += 1;
        if scanned > 20000 || start.elapsed() > Duration::from_secs(8) {
            break;
        }
        let path = entry.path().strip_prefix(root)?.to_string_lossy();
        if mode == "name" && !path.to_lowercase().contains(&query) {
            continue;
        }
        let Ok((file, length)) = open_search_file(root, entry.path()) else {
            continue;
        };
        if mode == "name" {
            hits.push(json!({"path":path,"line":0,"text":path}));
        } else if length <= 1024 * 1024 {
            let mut content = String::new();
            if file
                .take(1024 * 1024 + 1)
                .read_to_string(&mut content)
                .is_err()
                || content.len() > 1024 * 1024
            {
                continue;
            }
            for (line, text) in content.lines().enumerate() {
                if text.to_lowercase().contains(&query) {
                    hits.push(json!({"path":path,"line":line+1,"text":text.chars().take(300).collect::<String>()}));
                    if hits.len() >= 100 {
                        break;
                    }
                }
            }
        }
        if hits.len() >= 100 {
            break;
        }
    }
    Ok(
        json!({"hits":hits,"scanned":scanned,"limited":hits.len()>=100||scanned>20000||start.elapsed()>Duration::from_secs(8),"elapsedMs":start.elapsed().as_millis()}),
    )
}
fn workspace(s: &State, v: &Value) -> Result<PathBuf> {
    s.roots
        .lock()
        .unwrap()
        .get(text(v, "workspace")?)
        .cloned()
        .ok_or_else(|| anyhow!("Workspace nicht freigegeben"))
}
fn trusted_program(name: &str, root: &Path) -> Result<PathBuf> {
    for directory in std::env::split_paths(&std::env::var_os("PATH").unwrap_or_default()) {
        if !directory.is_absolute() {
            continue;
        }
        let candidate = directory.join(name);
        if let Ok(real) = candidate.canonicalize()
            && real.is_file()
            && !real.starts_with(root)
        {
            return Ok(real);
        }
    }
    bail!("Vertrauenswuerdiges Programm fehlt: {name}")
}
fn process_directory(root: &Path) -> PathBuf {
    // canonicalize() uses verbatim paths on Windows. CMD treats those as UNC
    // and silently changes to Windows instead of the selected workspace.
    #[cfg(windows)]
    {
        let p = root.as_os_str().to_string_lossy();
        if let Some(rest) = p.strip_prefix(r"\\?\UNC\") {
            return PathBuf::from(format!(r"\\{rest}"));
        }
        if let Some(rest) = p.strip_prefix(r"\\?\") {
            return PathBuf::from(rest);
        }
    }
    root.to_path_buf()
}
fn execute_program(
    exe: &str,
    args: &[String],
    root: &Path,
    timeout: u64,
    s: &Shared,
    id: &str,
) -> Result<Value> {
    let mut cmd = Command::new(exe);
    cmd.args(args)
        .env_remove("ADIS_RUNNER_SECRET")
        .current_dir(process_directory(root))
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x08000000);
    }
    let backupdir = checked_internal_directory(root, ".adis-backups")?;
    let logdir = checked_internal_directory(&backupdir, "logs")?;
    let log = logdir.join(format!("{id}.log"));
    let file = Arc::new(Mutex::new(fs::File::create(&log)?));
    let mut child = cmd.spawn()?;
    let pid = child.id();
    let stdout = child.stdout.take().unwrap();
    let stderr = child.stderr.take().unwrap();
    let collected = Arc::new(Mutex::new(String::new()));
    let mut readers = vec![];
    let streams: Vec<Box<dyn Read + Send>> = vec![Box::new(stdout), Box::new(stderr)];
    for mut stream in streams {
        let c = collected.clone();
        let f = file.clone();
        let state = s.clone();
        let rid = id.to_string();
        readers.push(thread::spawn(move || {
            let mut b = [0u8; 8192];
            let mut total = 0usize;
            loop {
                let n = match stream.read(&mut b) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => n,
                };
                total += n;
                if total <= 16 * 1024 * 1024 {
                    let _ = f.lock().unwrap().write_all(&b[..n]);
                }
                let chunk = String::from_utf8_lossy(&b[..n]).to_string();
                {
                    let mut t = c.lock().unwrap();
                    if t.len() < 128 * 1024 {
                        t.push_str(&chunk);
                    }
                }
                emit(
                    &state,
                    json!({"event":"process.output","id":rid,"text":chunk}),
                );
            }
        }));
    }
    let child = Arc::new(Mutex::new(child));
    s.processes
        .lock()
        .unwrap()
        .insert(id.to_string(), child.clone());
    let start = Instant::now();
    let mut timed_out = false;
    let exit = loop {
        if let Some(status) = child.lock().unwrap().try_wait()? {
            break status.code().unwrap_or(-1);
        }
        if start.elapsed().as_secs() > timeout {
            timed_out = true;
            stop_tree(pid);
            let _ = child.lock().unwrap().kill();
            break -1;
        }
        thread::sleep(Duration::from_millis(60));
    };
    s.processes.lock().unwrap().remove(id);
    for t in readers {
        let _ = t.join();
    }
    Ok(
        json!({"exitCode":exit,"timedOut":timed_out,"pid":pid,"output":collected.lock().unwrap().clone(),"log":log.strip_prefix(root)?.to_string_lossy(),"durationMs":start.elapsed().as_millis()}),
    )
}
fn stop_tree(pid: u32) {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        let _ = Command::new("taskkill.exe")
            .args(["/PID", &pid.to_string(), "/T", "/F"])
            .creation_flags(0x08000000)
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status();
    }
    #[cfg(not(windows))]
    {
        let _ = pid;
    }
}
fn dispatch(s: &Shared, v: &Value) -> Result<Value> {
    ensure!(
        v.get("secret").and_then(Value::as_str) == Some(&s.secret),
        "Sitzung ungueltig"
    );
    let id = text(v, "id")?;
    let tool = text(v, "tool")?;
    let a = &v["args"];
    if tool == "hello" {
        return Ok(json!({"protocol":1,"pid":std::process::id(),"platform":std::env::consts::OS}));
    }
    if tool == "workspace.grant" {
        let root = PathBuf::from(text(a, "path")?).canonicalize()?;
        ensure!(
            root.is_dir() && root.parent().is_some(),
            "Gueltiger Projektordner erforderlich"
        );
        let key = text(a, "id")?.to_string();
        s.roots.lock().unwrap().insert(key, root);
        return Ok(json!({"granted":true}));
    }
    if tool == "shutdown" {
        cleanup(s);
        return Ok(json!({"stopped":true}));
    }
    if tool == "process.stop" {
        let processes = s.processes.lock().unwrap();
        if let Some(child) = processes.get(text(a, "id")?) {
            stop_tree(child.lock().unwrap().id());
            let _ = child.lock().unwrap().kill();
            return Ok(json!({"stopped":true}));
        }
        bail!("Eigener Prozess nicht gefunden");
    }
    if tool == "terminal.input" {
        let mut ts = s.terminals.lock().unwrap();
        let t = ts
            .get_mut(text(a, "id")?)
            .ok_or_else(|| anyhow!("Terminal nicht gefunden"))?;
        let data = text(a, "data")?;
        ensure!(data.len() <= 65536, "Eingabe zu gross");
        t.writer.write_all(data.as_bytes())?;
        t.writer.flush()?;
        return Ok(json!({"written":true}));
    }
    if tool == "terminal.resize" {
        let ts = s.terminals.lock().unwrap();
        let t = ts
            .get(text(a, "id")?)
            .ok_or_else(|| anyhow!("Terminal nicht gefunden"))?;
        t.master.resize(PtySize {
            rows: a["rows"].as_u64().unwrap_or(24).clamp(2, 300) as u16,
            cols: a["cols"].as_u64().unwrap_or(100).clamp(10, 500) as u16,
            pixel_width: 0,
            pixel_height: 0,
        })?;
        return Ok(json!({"resized":true}));
    }
    if tool == "terminal.close" {
        if let Some(mut t) = s.terminals.lock().unwrap().remove(text(a, "id")?) {
            t.killer.kill()?;
        }
        return Ok(json!({"closed":true}));
    }
    if tool.starts_with("mouse.")
        || tool.starts_with("keyboard.")
        || tool.starts_with("ui.")
        || tool == "windows.list"
        || tool == "window.focus"
    {
        return computer::run(tool, a);
    }
    let root = workspace(s, v)?;
    match tool {
        "directory.create" => {
            let _lock = s.files_lock.lock().unwrap();
            let p = safe_path(&root, text(a, "path")?, false)?;
            fs::create_dir(&p)?;
            Ok(json!({"created":true,"path":text(a,"path")?}))
        }
        "directory.list" => {
            let p = safe_path(&root, a["path"].as_str().unwrap_or(""), true)?;
            let mut entries = vec![];
            for e in fs::read_dir(p)?.take(1001) {
                let e = e?;
                let name = e.file_name().to_string_lossy().to_string();
                if protected(&name) {
                    continue;
                }
                let m = fs::symlink_metadata(e.path())?;
                if m.file_type().is_symlink() {
                    continue;
                }
                #[cfg(windows)]
                {
                    use std::os::windows::fs::MetadataExt;
                    if m.file_attributes() & 0x400 != 0 {
                        continue;
                    }
                }
                entries.push(json!({"name":name,"path":e.path().strip_prefix(&root)?.to_string_lossy(),"directory":m.is_dir(),"size":m.len()}));
            }
            entries.sort_by_key(|e| {
                (
                    !e["directory"].as_bool().unwrap_or(false),
                    e["name"].as_str().unwrap_or("").to_lowercase(),
                )
            });
            Ok(json!({"entries":entries,"truncated":entries.len()>1000}))
        }
        "file.read" => {
            let p = safe_path(&root, text(a, "path")?, true)?;
            let mut f = fs::File::open(&p)?;
            let size = f.metadata()?.len();
            let offset = a["offset"].as_u64().unwrap_or(0).min(size);
            let length = a["length"].as_u64().unwrap_or(65536).min(262144);
            ensure!(size <= 256 * 1024 * 1024, "Datei groesser als 256 MiB");
            let hash = digest_reader(&mut f)?;
            f.seek(SeekFrom::Start(offset))?;
            let mut bytes = vec![];
            f.take(length).read_to_end(&mut bytes)?;
            ensure!(!bytes.contains(&0), "Binaerdatei: keine Textvorschau");
            if let Err(error) = std::str::from_utf8(&bytes) {
                if error.error_len().is_none() && offset + (bytes.len() as u64) < size {
                    bytes.truncate(error.valid_up_to());
                } else {
                    bail!("Datei ist kein gueltiges UTF-8");
                }
            }
            let content = String::from_utf8(bytes)?;
            Ok(
                json!({"content":content,"sha256":hash,"size":size,"offset":offset,"nextOffset":offset+(content.len() as u64),"truncated":offset+(content.len() as u64)<size}),
            )
        }
        "file.search" => {
            let query = text(a, "query")?;
            ensure!(
                !query.is_empty() && query.len() <= 200,
                "Suchtext erforderlich"
            );
            let mode = a["mode"].as_str().unwrap_or("content");
            search_files(&root, query, mode)
        }
        "file.write" => {
            let _lock = s.files_lock.lock().unwrap();
            write_project_file(&root, a)
        }
        "file.delete" => {
            let _lock = s.files_lock.lock().unwrap();
            let p = safe_path(&root, text(a, "path")?, true)?;
            ensure!(p.is_file(), "Nur einzelne Dateien loeschbar");
            ensure!(
                p.metadata()?.len() <= 256 * 1024 * 1024,
                "Datei fuer diese Backup-Loeschfunktion zu gross"
            );
            let b = fs::read(&p)?;
            ensure!(
                a["expectedHash"].as_str() == Some(digest(&b).as_str()),
                "Konflikt: Hash passt nicht"
            );
            let backup = save_backup(&root, &p, &b)?;
            fs::remove_file(p)?;
            Ok(json!({"deleted":true,"backup":backup}))
        }
        "file.move" => {
            let _lock = s.files_lock.lock().unwrap();
            let p = safe_path(&root, text(a, "path")?, true)?;
            let dest = safe_path(&root, text(a, "to")?, false)?;
            ensure!(
                p.is_file() && !dest.exists(),
                "Ziel existiert oder Quelle ist kein Datei"
            );
            ensure!(
                a["expectedHash"].as_str() == Some(digest(&fs::read(&p)?).as_str()),
                "Konflikt: Hash passt nicht"
            );
            fs::rename(p, dest)?;
            Ok(json!({"moved":true}))
        }
        "file.restore" => {
            let _lock = s.files_lock.lock().unwrap();
            let key = text(a, "backup")?;
            ensure!(Uuid::parse_str(key).is_ok(), "Ungueltige Sicherung");
            let dir = checked_internal_directory(&root, ".adis-backups")?;
            for candidate in [dir.join(format!("{key}.json")), dir.join(key)] {
                let metadata = fs::symlink_metadata(&candidate)?;
                ensure!(
                    metadata.is_file()
                        && !metadata.file_type().is_symlink()
                        && candidate.canonicalize()?.parent()
                            == Some(dir.canonicalize()?.as_path()),
                    "Backup darf keine Verknuepfung sein"
                );
                #[cfg(windows)]
                {
                    use std::os::windows::fs::MetadataExt;
                    ensure!(
                        metadata.file_attributes() & 0x400 == 0,
                        "Backup-Reparse-Point gesperrt"
                    );
                }
            }
            ensure!(
                fs::metadata(dir.join(format!("{key}.json")))?.len() <= 4096
                    && fs::metadata(dir.join(key))?.len() <= 256 * 1024 * 1024,
                "Backup zu gross"
            );
            let meta: Value = serde_json::from_slice(&fs::read(dir.join(format!("{key}.json")))?)?;
            let p = safe_path(&root, text(&meta, "path")?, false)?;
            ensure!(
                !p.exists(),
                "Wiederherstellung verlangt freies Ziel; Original zuerst vergleichen"
            );
            fs::write(p, fs::read(dir.join(key))?)?;
            Ok(json!({"restored":true}))
        }
        "git.status" | "git.diff" | "git.init" | "git.stage" | "git.commit" | "git.worktree" => {
            let args: Vec<String> = match tool {
                "git.status" => vec!["status", "--short", "--branch"]
                    .into_iter()
                    .map(str::to_string)
                    .collect(),
                "git.diff" => vec!["diff", "--no-ext-diff", "--no-textconv", "--", "."]
                    .into_iter()
                    .map(str::to_string)
                    .collect(),
                "git.init" => vec!["init".into()],
                "git.stage" => {
                    let p = text(a, "path")?;
                    ensure!(
                        safe_path(&root, p, true)?.is_file(),
                        "Nur ausgewaehlte einzelne Dateien stagen"
                    );
                    vec!["add".into(), "--".into(), p.into()]
                }
                "git.commit" => {
                    let message = text(a, "message")?;
                    ensure!(message.len() < 2000, "Commitnachricht zu lang");
                    vec!["commit".into(), "-m".into(), message.into()]
                }
                _ => {
                    let name = text(a, "name")?;
                    ensure!(
                        name.len() < 60
                            && name
                                .chars()
                                .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_'),
                        "Einfacher Worktree-Name erforderlich"
                    );
                    let dest = root.join(format!("worktree-{name}"));
                    ensure!(!dest.exists(), "Worktree-Ziel existiert");
                    vec![
                        "worktree".into(),
                        "add".into(),
                        "-b".into(),
                        format!("adis/{name}"),
                        dest.to_string_lossy().to_string(),
                    ]
                }
            };
            let mut actual: Vec<String> = vec![
                "--no-pager".into(),
                "--no-optional-locks".into(),
                "-c".into(),
                "core.fsmonitor=false".into(),
            ];
            actual.extend(args);
            execute_program(
                &trusted_program("git.exe", &root)?.to_string_lossy(),
                &actual,
                &root,
                60,
                s,
                id,
            )
        }
        "shell.exec" => {
            let shell = text(a, "shell")?;
            let script = text(a, "script")?;
            ensure!(script.len() <= 50000, "Skript zu gross");
            let (exe, args) = match shell {
                "cmd" => (
                    "cmd.exe",
                    vec!["/D".into(), "/S".into(), "/C".into(), script.into()],
                ),
                "powershell" => (
                    "powershell.exe",
                    vec![
                        "-NoLogo".into(),
                        "-NoProfile".into(),
                        "-NonInteractive".into(),
                        "-Command".into(),
                        script.into(),
                    ],
                ),
                "pwsh" => (
                    "pwsh.exe",
                    vec![
                        "-NoLogo".into(),
                        "-NoProfile".into(),
                        "-NonInteractive".into(),
                        "-Command".into(),
                        script.into(),
                    ],
                ),
                _ => bail!("Shell unbekannt"),
            };
            execute_program(
                exe,
                &args,
                &root,
                a["timeoutSeconds"].as_u64().unwrap_or(120).clamp(1, 900),
                s,
                id,
            )
        }
        "doctor" => {
            let mut tools = vec![];
            for exe in [
                "git.exe",
                "node.exe",
                "npm.cmd",
                "cargo.exe",
                "rustc.exe",
                "python.exe",
                "java.exe",
                "dotnet.exe",
                "cmake.exe",
                "pwsh.exe",
                "gradle.bat",
            ] {
                let out = Command::new("where.exe").arg(exe).output()?;
                tools.push(json!({"name":exe,"available":out.status.success(),"path":String::from_utf8_lossy(&out.stdout).trim()}));
            }
            Ok(
                json!({"tools":tools,"gradleWrapper":root.join("gradlew.bat").exists(),"cargo":root.join("Cargo.toml").exists(),"npm":root.join("package.json").exists()}),
            )
        }
        "terminal.open" => {
            ensure!(
                s.terminals.lock().unwrap().len() < 8,
                "Maximal acht Terminals"
            );
            let shell = a["shell"].as_str().unwrap_or("powershell");
            let exe = match shell {
                "cmd" => "cmd.exe",
                "powershell" => "powershell.exe",
                "pwsh" => "pwsh.exe",
                _ => bail!("Unbekannte Shell"),
            };
            let pair = native_pty_system().openpty(PtySize {
                rows: 24,
                cols: 100,
                pixel_width: 0,
                pixel_height: 0,
            })?;
            let mut command = CommandBuilder::new(exe);
            command.env_remove("ADIS_RUNNER_SECRET");
            if shell != "cmd" {
                command.arg("-NoLogo");
                command.arg("-NoProfile");
            }
            command.cwd(process_directory(&root));
            let mut child = pair.slave.spawn_command(command)?;
            drop(pair.slave);
            let mut reader = pair.master.try_clone_reader()?;
            let writer = pair.master.take_writer()?;
            let terminal_id = Uuid::new_v4().to_string();
            s.terminals.lock().unwrap().insert(
                terminal_id.clone(),
                Terminal {
                    master: pair.master,
                    writer,
                    killer: child.clone_killer(),
                },
            );
            let state = s.clone();
            let tid = terminal_id.clone();
            thread::spawn(move || {
                let mut b = [0; 8192];
                loop {
                    let n = match reader.read(&mut b) {
                        Ok(0) | Err(_) => break,
                        Ok(n) => n,
                    };
                    emit(
                        &state,
                        json!({"event":"terminal.output","terminal":tid,"text":String::from_utf8_lossy(&b[..n])}),
                    );
                }
                if let Ok(status) = child.wait() {
                    emit(
                        &state,
                        json!({"event":"terminal.exit","terminal":tid,"exitCode":status.exit_code()}),
                    );
                }
                state.terminals.lock().unwrap().remove(&tid);
            });
            Ok(json!({"id":terminal_id,"shell":shell,"conpty":cfg!(windows)}))
        }
        _ => bail!("Unbekanntes Werkzeug: {tool}"),
    }
}
fn digest_reader(f: &mut fs::File) -> Result<String> {
    let mut h = Sha256::new();
    let mut buf = [0; 65536];
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        h.update(&buf[..n]);
    }
    Ok(format!("{:x}", h.finalize()))
}
fn checked_internal_directory(root: &Path, name: &str) -> Result<PathBuf> {
    let dir = root.join(name);
    fs::create_dir_all(&dir)?;
    ensure!(
        !fs::symlink_metadata(&dir)?.file_type().is_symlink(),
        "Backupziel ist eine Verknuepfung"
    );
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        ensure!(
            fs::symlink_metadata(&dir)?.file_attributes() & 0x400 == 0,
            "Backup-Junction gesperrt"
        );
    }
    ensure!(
        dir.canonicalize()?.starts_with(root),
        "Interner Ordner verlaesst Workspace"
    );
    Ok(dir)
}
fn save_backup(root: &Path, p: &Path, bytes: &[u8]) -> Result<String> {
    let key = Uuid::new_v4().to_string();
    let dir = checked_internal_directory(root, ".adis-backups")?;
    fs::write(dir.join(&key), bytes)?;
    fs::write(
        dir.join(format!("{key}.json")),
        serde_json::to_vec(
            &json!({"path":p.strip_prefix(root)?.to_string_lossy(),"sha256":digest(bytes)}),
        )?,
    )?;
    Ok(key)
}
fn cleanup(s: &State) {
    for (_, mut t) in s.terminals.lock().unwrap().drain() {
        let _ = t.killer.kill();
    }
    for (_, p) in s.processes.lock().unwrap().drain() {
        if let Ok(mut c) = p.lock() {
            stop_tree(c.id());
            let _ = c.kill();
        }
    }
}
fn main() -> Result<()> {
    computer::initialize();
    let secret = std::env::var("ADIS_RUNNER_SECRET").unwrap_or_default();
    ensure!(
        secret.len() >= 64,
        "Nur als gebundener ADIS-Sidecar starten"
    );
    let s = Arc::new(State {
        secret,
        roots: Mutex::new(HashMap::new()),
        files_lock: Mutex::new(()),
        terminals: Mutex::new(HashMap::new()),
        processes: Mutex::new(HashMap::new()),
        out: Mutex::new(std::io::stdout()),
    });
    let input = std::io::stdin();
    let mut reader = input.lock();
    loop {
        let mut line = Vec::new();
        let n = reader
            .by_ref()
            .take(2_200_001)
            .read_until(b'\n', &mut line)?;
        if n == 0 {
            break;
        }
        if n > 2_200_000 {
            break;
        }
        let request: Value = match serde_json::from_slice(&line) {
            Ok(v) => v,
            Err(_) => {
                emit(
                    &s,
                    json!({"id":"invalid","ok":false,"error":"Ungueltiges JSON"}),
                );
                continue;
            }
        };
        let state = s.clone();
        thread::spawn(move || {
            let id = request["id"].clone();
            let answer = match dispatch(&state, &request) {
                Ok(v) => json!({"id":id,"ok":true,"result":v}),
                Err(e) => json!({"id":id,"ok":false,"error":format!("{e:#}")}),
            };
            emit(&state, answer);
        });
    }
    cleanup(&s);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn traversal_and_secrets() {
        let p = std::env::temp_dir().join(Uuid::new_v4().to_string());
        fs::create_dir(&p).unwrap();
        let root = p.canonicalize().unwrap();
        for s in [
            "../secret",
            "C:\\Windows",
            "x:evil",
            ".env",
            ".data/access.token",
            ".git/config",
        ] {
            assert!(safe_path(&root, s, false).is_err(), "{s}");
        }
        fs::remove_dir(&p).unwrap();
    }
    #[test]
    fn hashes() {
        assert_eq!(
            digest(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }
    #[test]
    fn normalized_paths() {
        let p = std::env::temp_dir().join(Uuid::new_v4().to_string());
        fs::create_dir(&p).unwrap();
        let root = p.canonicalize().unwrap();
        assert!(
            safe_path(&root, "hello.txt", false)
                .unwrap()
                .starts_with(&root)
        );
        fs::remove_dir(&p).unwrap();
    }
    #[test]
    fn write_creates_nested_java_sources_and_preserves_revision_checks() {
        let directory = std::env::temp_dir().join(format!("ADIS project {}", Uuid::new_v4()));
        fs::create_dir(&directory).unwrap();
        let root = directory.canonicalize().unwrap();
        let relative = "app/src/main/java/de/adis/Demo.java";
        let first = write_project_file(&root, &json!({"path":relative,"content":"first"})).unwrap();
        let path = root.join(relative);
        assert_eq!(fs::read_to_string(&path).unwrap(), "first");
        assert!(write_project_file(&root, &json!({"path":relative,"content":"stale"})).is_err());
        let second = write_project_file(&root, &json!({"path":relative,"content":"updated",
            "expectedHash":first["sha256"]})).unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), "updated");
        let backup = root.join(".adis-backups").join(second["backup"].as_str().unwrap());
        assert_eq!(fs::read_to_string(backup).unwrap(), "first");
        assert!(write_project_file(&root, &json!({"path":"blocked/.env/secret","content":"denied"})).is_err());
        assert!(!root.join("blocked").exists());
        assert!(write_project_file(&root, &json!({"path":"missing/x","content":"stale","expectedHash":first["sha256"]})).is_err());
        assert!(!root.join("missing").exists());
        fs::remove_dir_all(&directory).unwrap();
    }
    #[test]
    fn search_reads_only_scoped_nonsecret_open_handles() {
        let directory = std::env::temp_dir().join(Uuid::new_v4().to_string());
        let workspace = directory.join("workspace");
        fs::create_dir_all(workspace.join(".data")).unwrap();
        fs::write(workspace.join("visible.txt"), "SCOPED_SEARCH_PROOF").unwrap();
        fs::write(workspace.join(".env"), "SCOPED_SEARCH_PROOF").unwrap();
        fs::write(workspace.join("credential.key"), "SCOPED_SEARCH_PROOF").unwrap();
        fs::write(
            workspace.join(".data").join("secret.txt"),
            "SCOPED_SEARCH_PROOF",
        )
        .unwrap();
        fs::write(directory.join("outside.txt"), "SCOPED_SEARCH_PROOF").unwrap();
        let root = workspace.canonicalize().unwrap();
        let result = search_files(&root, "scoped_search_proof", "content").unwrap();
        let hits = result["hits"].as_array().unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0]["path"], "visible.txt");
        assert!(open_search_file(&root, &directory.join("outside.txt")).is_err());
        assert!(open_search_file(&root, &workspace.join("credential.key")).is_err());
        fs::remove_dir_all(directory).unwrap();
    }
}
