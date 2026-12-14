use anyhow::{Result, bail};
use serde_json::Value;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
static ACTIVE: AtomicBool = AtomicBool::new(false);
static GENERATION: AtomicU64 = AtomicU64::new(0);
pub fn initialize() {
    #[cfg(windows)]
    unsafe {
        let _ = windows::Win32::UI::HiDpi::SetProcessDpiAwarenessContext(
            windows::Win32::UI::HiDpi::DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2,
        );
    }
}
#[cfg(windows)]
use {
    anyhow::{anyhow, ensure},
    serde_json::json,
    windows::{
        Win32::{
            Foundation::{CloseHandle, HWND, LPARAM, POINT},
            Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_CLOAKED},
            System::{
                Com::{CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx},
                Threading::{OpenProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, QueryFullProcessImageNameW},
            },
            UI::{
                Accessibility::{
                    CUIAutomation, IUIAutomation, IUIAutomation2, IUIAutomationValuePattern,
                    UIA_ValuePatternId,
                },
                Input::KeyboardAndMouse::*,
                WindowsAndMessaging::*,
            },
        },
        core::{BOOL, Interface, PCWSTR, PWSTR, w},
    },
};

#[cfg(windows)]
fn automation() -> Result<IUIAutomation> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        Ok(CoCreateInstance(
            &CUIAutomation,
            None,
            CLSCTX_INPROC_SERVER,
        )?)
    }
}
#[cfg(windows)]
fn target(a: &Value) -> Result<HWND> {
    let value = a["hwnd"]
        .as_i64()
        .ok_or_else(|| anyhow!("Freigegebenes Fenster fehlt"))?;
    let hwnd = HWND(value as *mut _);
    unsafe {
        ensure!(IsWindow(Some(hwnd)).as_bool(), "Fenster ist geschlossen");
        if a["windowApp"].as_str() == Some("Paint") {
            ensure!(process_executable(hwnd, "mspaint.exe"), "Zielfenster ist nicht Paint");
        }
        let mut text = [0u16; 512];
        let len = GetWindowTextW(hwnd, &mut text);
        let title = String::from_utf16_lossy(&text[..len.max(0) as usize]).to_lowercase();
        ensure!(
            ![
                "windows security",
                "windows-sicherheit",
                "benutzerkontensteuerung",
                "user account control",
                "anmelden",
                "sign in",
                "kennwort",
                "password",
                "passkey",
                "1password",
                "bitwarden",
                "keepass"
            ]
            .iter()
            .any(|s| title.contains(s)),
            "Geschuetztes Fenster kann nicht gesteuert werden"
        );
    }
    Ok(hwnd)
}
#[cfg(windows)]
fn input_allowed(hwnd: HWND) -> Result<()> {
    unsafe {
        ensure!(
            GetForegroundWindow() == hwnd,
            "Fenster zuerst fokussieren und neu beobachten"
        );
    }
    let ui = automation()?;
    if let Ok(element) = unsafe { ui.GetFocusedElement() } {
        ensure!(
            !unsafe { element.CurrentIsPassword()? }.as_bool(),
            "Keine Eingabe in Passwortfelder"
        );
    }
    Ok(())
}
#[cfg(windows)]
fn integer(value: &Value, field: &str) -> Result<i64> {
    value[field]
        .as_i64()
        .ok_or_else(|| anyhow!("Ganzzahliger Bildschirmwert fehlt: {field}"))
}
#[cfg(windows)]
fn screen_bounds(bounds: &Value) -> Result<(i64, i64, i64, i64)> {
    let left = integer(bounds, "x")?;
    let top = integer(bounds, "y")?;
    let width = integer(bounds, "width")?;
    let height = integer(bounds, "height")?;
    ensure!(
        (-1_000_000..=1_000_000).contains(&left)
            && (-1_000_000..=1_000_000).contains(&top)
            && (1..=131_072).contains(&width)
            && (1..=131_072).contains(&height),
        "Ungueltige Bildschirmgrenzen"
    );
    Ok((left, top, left + width, top + height))
}
#[cfg(windows)]
fn screen_target(a: &Value) -> Result<Value> {
    let (left, top, right, bottom) = screen_bounds(&a["bounds"])?;
    let point = if !a["x"].is_null() || !a["y"].is_null() {
        let x = integer(a, "x")?;
        let y = integer(a, "y")?;
        ensure!(
            x >= left && x < right && y >= top && y < bottom,
            "Zielpunkt liegt ausserhalb des freigegebenen Bildschirms"
        );
        Some((x, y))
    } else {
        None
    };
    unsafe {
        // Coordinates always select the actually visible top-level window. A
        // supplied HWND cannot route a click through an overlapping window.
        let hwnd = if let Some((x, y)) = point {
            GetAncestor(
                WindowFromPoint(windows::Win32::Foundation::POINT {
                    x: i32::try_from(x)?,
                    y: i32::try_from(y)?,
                }),
                GA_ROOT,
            )
        } else if !a["hwnd"].is_null() {
            target(a)?
        } else {
            GetForegroundWindow()
        };
        let hwnd = target(&json!({"hwnd":hwnd.0 as isize}))?;
        ensure!(
            IsWindowVisible(hwnd).as_bool(),
            "Zielfenster ist nicht sichtbar"
        );
        let mut rect = windows::Win32::Foundation::RECT::default();
        GetWindowRect(hwnd, &mut rect)?;
        let window_left = i64::from(rect.left);
        let window_top = i64::from(rect.top);
        let window_right = i64::from(rect.right);
        let window_bottom = i64::from(rect.bottom);
        ensure!(
            window_left < right
                && window_top < bottom
                && window_right > left
                && window_bottom > top
                && window_right > window_left
                && window_bottom > window_top,
            "Fenster liegt ausserhalb des freigegebenen Bildschirms"
        );
        let (x, y) = point.unwrap_or_else(|| {
            (
                window_left.max(left) + (window_right.min(right) - window_left.max(left)) / 2,
                window_top.max(top) + (window_bottom.min(bottom) - window_top.max(top)) / 2,
            )
        });
        ensure!(
            x >= window_left && x < window_right && y >= window_top && y < window_bottom,
            "Zielpunkt liegt ausserhalb des sichtbaren Fensters"
        );
        Ok(json!({
            "hwnd":hwnd.0 as isize,
            "x":x-window_left,"y":y-window_top,
            "windowX":window_left,"windowY":window_top,
            "width":window_right-window_left,"height":window_bottom-window_top
        }))
    }
}
#[cfg(windows)]
fn send(inputs: &[INPUT]) -> Result<()> {
    let n = unsafe { SendInput(inputs, std::mem::size_of::<INPUT>() as i32) };
    ensure!(
        n == inputs.len() as u32,
        "Windows hat Eingabe verweigert (UIPI/Integritaetsstufe)"
    );
    Ok(())
}
#[cfg(windows)]
fn start_button(bounds: &Value) -> Result<POINT> {
    unsafe {
        let bar = FindWindowW(w!("Shell_TrayWnd"), PCWSTR::null())?;
        ensure!(IsWindowVisible(bar).as_bool(), "Windows-Taskleiste ist nicht sichtbar");
        let ui = automation()?;
        if let Ok(options) = ui.cast::<IUIAutomation2>() {
            let _ = options.SetConnectionTimeout(250);
            let _ = options.SetTransactionTimeout(250);
        }
        let walker = ui.ControlViewWalker()?;
        let mut pending = vec![(ui.ElementFromHandle(bar)?, 0)];
        let mut visited = 0;
        while let Some((element, depth)) = pending.pop() {
            visited += 1;
            if visited > 120 { break; }
            let name = element.CurrentName().map(|value| value.to_string()).unwrap_or_default();
            let id = element.CurrentAutomationId().map(|value| value.to_string()).unwrap_or_default();
            if (id.eq_ignore_ascii_case("StartButton") || name == "Start")
                && element.CurrentControlType().ok() == Some(windows::Win32::UI::Accessibility::UIA_ButtonControlTypeId)
                && !element.CurrentIsOffscreen().unwrap_or(BOOL(1)).as_bool()
            {
                let rect = element.CurrentBoundingRectangle()?;
                ensure!(rect.right > rect.left && rect.bottom > rect.top, "Start-Schaltfläche hat keine sichtbare Position");
                let point = POINT { x: rect.left + (rect.right - rect.left) / 2, y: rect.top + (rect.bottom - rect.top) / 2 };
                let scoped = screen_target(&json!({"bounds":bounds,"x":point.x,"y":point.y}))?;
                ensure!(scoped["hwnd"].as_i64() == Some(bar.0 as i64), "Start-Schaltfläche ist verdeckt");
                return Ok(point);
            }
            if depth < 5 && let Ok(first) = walker.GetFirstChildElement(&element) {
                let mut child = Some(first);
                for _ in 0..80 {
                    let Some(node) = child else { break; };
                    child = walker.GetNextSiblingElement(&node).ok();
                    pending.push((node, depth + 1));
                }
            }
        }
        bail!("Sichtbare Windows-Startschaltfläche wurde nicht erkannt")
    }
}
#[cfg(windows)]
fn process_executable(window: HWND, filename: &str) -> bool {
    unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(window, Some(&mut pid));
        let Ok(process) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) else { return false; };
        let mut path = [0u16; 1024];
        let mut count = path.len() as u32;
        let result = QueryFullProcessImageNameW(process, PROCESS_NAME_WIN32, PWSTR(path.as_mut_ptr()), &mut count);
        let _ = CloseHandle(process);
        result.is_ok() && String::from_utf16_lossy(&path[..count as usize]).rsplit('\\').next()
            .is_some_and(|name| name.eq_ignore_ascii_case(filename))
    }
}
#[cfg(windows)]
fn start_menu_window(window: HWND) -> bool {
    process_executable(window, "StartMenuExperienceHost.exe")
}
#[cfg(windows)]
fn start_menu_open() -> bool {
    unsafe extern "system" fn check(window: HWND, result: LPARAM) -> BOOL {
        unsafe {
            if !IsWindowVisible(window).as_bool() {
                return BOOL(1);
            }
            let mut title = [0u16; 24];
            let count = GetWindowTextW(window, &mut title);
            if count < 5 || !String::from_utf16_lossy(&title[..count as usize]).eq_ignore_ascii_case("start") {
                return BOOL(1);
            }
            let mut cloaked = 0u32;
            if DwmGetWindowAttribute(window, DWMWA_CLOAKED, (&mut cloaked as *mut u32).cast(), 4).is_err()
                || cloaked != 0 || !start_menu_window(window) {
                return BOOL(1);
            }
            *(result.0 as *mut bool) = true;
            BOOL(0)
        }
    }
    unsafe {
        if start_menu_window(GetForegroundWindow()) {
            return true;
        }
        let mut visible = false;
        let _ = EnumWindows(Some(check), LPARAM(&mut visible as *mut bool as isize));
        visible
    }
}
#[cfg(windows)]
fn keyboard(vk: u16, scan: u16, flags: KEYBD_EVENT_FLAGS) -> INPUT {
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(vk),
                wScan: scan,
                dwFlags: flags,
                time: 0,
                dwExtraInfo: 0,
            },
        },
    }
}
#[cfg(windows)]
fn character_inputs(ch: u16, layout: HKL) -> Vec<INPUT> {
    // Chromium can discard VK_PACKET. Prefer ordinary printable keys from the
    // target window's layout. Never synthesize AltGr/Ctrl or command shortcuts.
    unsafe {
        let key = VkKeyScanExW(ch, layout);
        let vk = (key & 0xff) as u16;
        if ch >= 32 && ch != 127 && key >= 0 && key >> 8 <= 1
            && (vk == VK_SPACE.0 || (0x30..=0x5a).contains(&vk) || (0xba..=0xe2).contains(&vk))
            && GetKeyState(i32::from(VK_CAPITAL.0)) & 1 == 0
        {
            let scan = MapVirtualKeyExW(u32::from(vk), MAPVK_VK_TO_VSC, Some(layout)) as u16;
            let shifted = key >> 8 == 1;
            let mut keys = Vec::with_capacity(4);
            if shifted { keys.push(keyboard(VK_SHIFT.0, 0x2a, KEYBD_EVENT_FLAGS(0))); }
            keys.push(keyboard(vk, scan, KEYBD_EVENT_FLAGS(0)));
            keys.push(keyboard(vk, scan, KEYEVENTF_KEYUP));
            if shifted { keys.push(keyboard(VK_SHIFT.0, 0x2a, KEYEVENTF_KEYUP)); }
            return keys;
        }
    }
    vec![keyboard(0, ch, KEYEVENTF_UNICODE), keyboard(0, ch, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP)]
}
#[cfg(windows)]
pub fn run(tool: &str, a: &Value) -> Result<Value> {
    if tool == "ui.session" {
        GENERATION.fetch_add(1, Ordering::AcqRel);
        ACTIVE.store(a["active"].as_bool().unwrap_or(false), Ordering::Release);
        return Ok(json!({"active":ACTIVE.load(Ordering::Acquire)}));
    }
    let epoch = GENERATION.load(Ordering::Acquire);
    if tool.starts_with("mouse.") || tool.starts_with("keyboard.") || tool == "window.focus" {
        ensure!(
            ACTIVE.load(Ordering::Acquire),
            "Computer-Sitzung ist beendet"
        );
    }
    if tool == "ui.bounds" {
        let hwnd = target(a)?;
        let mut rect = windows::Win32::Foundation::RECT::default();
        unsafe {
            GetWindowRect(hwnd, &mut rect)?;
        }
        return Ok(json!({"x":rect.left,"y":rect.top,"width":rect.right-rect.left,"height":rect.bottom-rect.top,
            "paint":process_executable(hwnd, "mspaint.exe")}));
    }
    if tool == "ui.screenTarget" {
        return screen_target(a);
    }
    if tool == "mouse.moveScreen" {
        let (left, top, right, bottom) = screen_bounds(&a["bounds"])?;
        let x = integer(a, "x")?;
        let y = integer(a, "y")?;
        ensure!(x >= left && x < right && y >= top && y < bottom,
            "Zielpunkt liegt ausserhalb des freigegebenen Bildschirms");
        ensure!(ACTIVE.load(Ordering::Acquire) && epoch == GENERATION.load(Ordering::Acquire),
            "Computer-Sitzung wurde beendet");
        let mut actual = POINT::default();
        unsafe {
            SetCursorPos(i32::try_from(x)?, i32::try_from(y)?)?;
            GetCursorPos(&mut actual)?;
        }
        ensure!(i64::from(actual.x) == x && i64::from(actual.y) == y,
            "Windows hat die angeforderte Mausposition nicht erreicht");
        return Ok(json!({"sent":true,"verified":true,"x":actual.x,"y":actual.y}));
    }
    if matches!(tool, "ui.startButton" | "ui.clickStart" | "ui.startShortcut" | "ui.startMenuState") {
        ensure!(ACTIVE.load(Ordering::Acquire), "Computer-Sitzung ist beendet");
        if tool == "ui.startMenuState" { return Ok(json!({"open": start_menu_open()})); }
        let point = start_button(&a["bounds"])?;
        if tool == "ui.startButton" { return Ok(json!({"x":point.x,"y":point.y,"open":start_menu_open()})); }
        ensure!(i64::from(point.x) == integer(a,"x")? && i64::from(point.y) == integer(a,"y")?, "Start-Schaltfläche hat ihre Position geändert");
        ensure!(!start_menu_open(), "Das Startmenü ist bereits geöffnet");
        ensure!(ACTIVE.load(Ordering::Acquire) && epoch == GENERATION.load(Ordering::Acquire), "Computer-Sitzung wurde beendet");
        if tool == "ui.startShortcut" {
            let up = KEYEVENTF_KEYUP;
            send(&[
                keyboard(VK_CONTROL.0,0,KEYBD_EVENT_FLAGS(0)),
                keyboard(VK_ESCAPE.0,0,KEYBD_EVENT_FLAGS(0)),
                keyboard(VK_ESCAPE.0,0,up),
                keyboard(VK_CONTROL.0,0,up),
            ])?;
            return Ok(json!({"sent":true}));
        }
        unsafe {
            SetCursorPos(point.x, point.y)?;
            let mut actual = POINT::default();
            GetCursorPos(&mut actual)?;
            ensure!(actual.x == point.x && actual.y == point.y, "Windows hat die Startschaltfläche nicht erreicht");
            let click = |flags| INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 { mi: MOUSEINPUT { dwFlags: flags, ..Default::default() } },
            };
            send(&[click(MOUSEEVENTF_LEFTDOWN)])?;
            std::thread::sleep(std::time::Duration::from_millis(65));
            send(&[click(MOUSEEVENTF_LEFTUP)])?;
        }
        return Ok(json!({"sent":true,"x":point.x,"y":point.y}));
    }
    unsafe {
        match tool {
            "windows.list" => {
                unsafe extern "system" fn collect(hwnd: HWND, data: LPARAM) -> BOOL {
                    unsafe {
                        if !IsWindowVisible(hwnd).as_bool() {
                            return BOOL(1);
                        }
                        let mut title = [0u16; 512];
                        let len = GetWindowTextW(hwnd, &mut title);
                        if len > 0 {
                            let values = &mut *(data.0 as *mut Vec<Value>);
                            values.push(json!({"hwnd":hwnd.0 as isize,"title":String::from_utf16_lossy(&title[..len as usize])}));
                        }
                        BOOL(1)
                    }
                }
                let mut values: Vec<Value> = vec![];
                EnumWindows(Some(collect), LPARAM(&mut values as *mut _ as isize))?;
                Ok(json!({"windows":values}))
            }
            "window.focus" => {
                let hwnd = target(a)?;
                if IsIconic(hwnd).as_bool() {
                    let _ = ShowWindow(hwnd, SW_RESTORE);
                }
                if GetForegroundWindow() != hwnd && !SetForegroundWindow(hwnd).as_bool() {
                    if let Ok(element) = automation().and_then(|ui| Ok(ui.ElementFromHandle(hwnd)?)) {
                        let _ = element.SetFocus();
                    }
                }
                ensure!(
                    GetForegroundWindow() == hwnd,
                    "Windows verweigert Fokuswechsel. Das freigegebene Fenster anklicken."
                );
                Ok(json!({"focused":true}))
            }
            "ui.inspect" => {
                let hwnd = target(a)?;
                let ui = automation()?;
                if let Ok(options) = ui.cast::<IUIAutomation2>() {
                    let _ = options.SetConnectionTimeout(250);
                    let _ = options.SetTransactionTimeout(250);
                }
                let started = std::time::Instant::now();
                let budget = std::time::Duration::from_secs(2);
                let root = ui.ElementFromHandle(hwnd)?;
                let walker = ui.ControlViewWalker()?;
                let mut nodes = vec![];
                let mut pending = vec![(root, 0u8)];
                while let Some((element, depth)) = pending.pop() {
                    if nodes.len() >= 250 || started.elapsed() >= budget {
                        break;
                    }
                    if element.CurrentIsPassword().unwrap_or(BOOL(1)).as_bool() {
                        continue;
                    }
                    let rectangle = element.CurrentBoundingRectangle().ok();
                    let value = element
                        .GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId)
                        .and_then(|pattern| pattern.CurrentValue())
                        .ok()
                        .map(|value| value.to_string().chars().take(4096).collect::<String>());
                    nodes.push(json!({
                        "name":element.CurrentName().map(|s|s.to_string().chars().take(1024).collect::<String>()).unwrap_or_default(),
                        "automationId":element.CurrentAutomationId().map(|s|s.to_string().chars().take(256).collect::<String>()).unwrap_or_default(),
                        "controlType":element.CurrentControlType().map(|v|v.0).unwrap_or(0),
                        "depth":depth,"enabled":element.CurrentIsEnabled().unwrap_or(BOOL(0)).as_bool(),
                        "value":value,
                        "bounds":rectangle.map(|r|json!({"x":r.left,"y":r.top,"width":i64::from(r.right)-i64::from(r.left),"height":i64::from(r.bottom)-i64::from(r.top)}))
                    }));
                    if depth < 6
                        && started.elapsed() < budget
                        && let Ok(first) = walker.GetFirstChildElement(&element)
                    {
                        let mut next = Some(first);
                        let mut children = vec![];
                        while let Some(child) = next {
                            if children.len() >= 100 || started.elapsed() >= budget {
                                break;
                            }
                            next = walker.GetNextSiblingElement(&child).ok();
                            children.push((child, depth + 1));
                        }
                        pending.extend(children.into_iter().rev());
                    }
                }
                Ok(
                    json!({"nodes":nodes,"limited":nodes.len()>=250 || started.elapsed()>=budget,"maxDepth":6,"elapsedMs":started.elapsed().as_millis()}),
                )
            }
            "mouse.move" | "mouse.click" | "mouse.drag" | "mouse.scroll" => {
                let hwnd = target(a)?;
                if tool != "mouse.move" {
                    input_allowed(hwnd)?;
                }
                let x = a["x"].as_i64().unwrap_or(0) as i32;
                let y = a["y"].as_i64().unwrap_or(0) as i32;
                let mut r = windows::Win32::Foundation::RECT::default();
                GetWindowRect(hwnd, &mut r)?;
                ensure!(
                    x >= 0 && y >= 0 && x < r.right - r.left && y < r.bottom - r.top,
                    "Koordinaten ausserhalb des Fensters"
                );
                ensure!(
                    GetAncestor(
                        WindowFromPoint(windows::Win32::Foundation::POINT {
                            x: r.left + x,
                            y: r.top + y
                        }),
                        GA_ROOT
                    ) == hwnd,
                    "Zielpunkt ist von einem anderen Fenster verdeckt"
                );
                SetCursorPos(r.left + x, r.top + y)?;
                if tool == "mouse.move" {
                    let mut actual = windows::Win32::Foundation::POINT::default();
                    GetCursorPos(&mut actual)?;
                    ensure!(
                        actual.x == r.left + x && actual.y == r.top + y,
                        "Windows hat die angeforderte Mausposition nicht erreicht"
                    );
                    return Ok(json!({"sent":true,"verified":true,"x":actual.x,"y":actual.y}));
                }
                let mouse = |flags: MOUSE_EVENT_FLAGS, data: u32| INPUT {
                    r#type: INPUT_MOUSE,
                    Anonymous: INPUT_0 {
                        mi: MOUSEINPUT {
                            dx: 0,
                            dy: 0,
                            mouseData: data,
                            dwFlags: flags,
                            time: 0,
                            dwExtraInfo: 0,
                        },
                    },
                };
                if tool == "mouse.click" {
                    let right = a["button"].as_str() == Some("right");
                    let down = if right {
                        MOUSEEVENTF_RIGHTDOWN
                    } else {
                        MOUSEEVENTF_LEFTDOWN
                    };
                    let up = if right {
                        MOUSEEVENTF_RIGHTUP
                    } else {
                        MOUSEEVENTF_LEFTUP
                    };
                    for _ in 0..a["count"].as_u64().unwrap_or(1).clamp(1, 2) {
                        send(&[mouse(down, 0), mouse(up, 0)])?;
                    }
                }
                if tool == "mouse.scroll" {
                    send(&[mouse(
                        MOUSEEVENTF_WHEEL,
                        a["delta"].as_i64().unwrap_or(120).clamp(-1200, 1200) as i32 as u32,
                    )])?;
                }
                if tool == "mouse.drag" {
                    let x2 = a["x2"].as_i64().unwrap_or(0) as i32;
                    let y2 = a["y2"].as_i64().unwrap_or(0) as i32;
                    ensure!(
                        x2 >= 0 && y2 >= 0 && x2 < r.right - r.left && y2 < r.bottom - r.top,
                        "Dragziel ausserhalb"
                    );
                    let desktop_x = GetSystemMetrics(SM_XVIRTUALSCREEN);
                    let desktop_y = GetSystemMetrics(SM_YVIRTUALSCREEN);
                    let desktop_width = GetSystemMetrics(SM_CXVIRTUALSCREEN);
                    let desktop_height = GetSystemMetrics(SM_CYVIRTUALSCREEN);
                    ensure!(desktop_width > 0 && desktop_height > 0, "Bildschirmgrenzen fehlen");
                    let motion = |sx: i32, sy: i32, button| {
                        let scale = |pixel: i32, origin: i32, span: i32|
                            (((i64::from(pixel - origin) * 65536 + 32768) / i64::from(span)).clamp(0, 65535)) as i32;
                        INPUT { r#type: INPUT_MOUSE, Anonymous: INPUT_0 { mi: MOUSEINPUT {
                            dx: scale(sx, desktop_x, desktop_width), dy: scale(sy, desktop_y, desktop_height),
                            dwFlags: MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK | MOUSEEVENTF_MOVE_NOCOALESCE | button,
                            ..Default::default()
                        } } }
                    };
                    send(&[motion(r.left + x, r.top + y, MOUSEEVENTF_LEFTDOWN)])?;
                    let movement: Result<()> = (|| {
                        std::thread::sleep(std::time::Duration::from_millis(32));
                        ensure!(GetAsyncKeyState(i32::from(VK_LBUTTON.0)) < 0, "Windows hat die gedrückte Maustaste nicht bestätigt");
                        for i in 1..=15 {
                            ensure!(
                                GetForegroundWindow() == hwnd,
                                "Fensterfokus hat sich geaendert"
                            );
                            ensure!(
                                ACTIVE.load(Ordering::Acquire)
                                    && epoch == GENERATION.load(Ordering::Acquire),
                                "Computer-Sitzung abgebrochen"
                            );
                            let sx = r.left + x + (x2 - x) * i / 15;
                            let sy = r.top + y + (y2 - y) * i / 15;
                            ensure!(
                                GetAncestor(
                                    WindowFromPoint(windows::Win32::Foundation::POINT {
                                        x: sx,
                                        y: sy
                                    }),
                                    GA_ROOT
                                ) == hwnd,
                                "Dragpfad ist von anderem Fenster verdeckt"
                            );
                            send(&[motion(sx, sy, MOUSE_EVENT_FLAGS(0))])?;
                            std::thread::sleep(std::time::Duration::from_millis(16));
                        }
                        Ok(())
                    })();
                    let released = send(&[mouse(MOUSEEVENTF_LEFTUP, 0)]);
                    movement?;
                    released?;
                }
                Ok(json!({"sent":true}))
            }
            "keyboard.type" => {
                let hwnd = target(a)?;
                input_allowed(hwnd)?;
                let text = a["text"].as_str().ok_or_else(|| anyhow!("Text fehlt"))?;
                ensure!(text.len() < 8000, "Texteingabe zu lang");
                let layout = GetKeyboardLayout(GetWindowThreadProcessId(hwnd, None));
                for ch in text.encode_utf16() {
                    ensure!(
                        GetForegroundWindow() == hwnd,
                        "Fensterfokus hat sich geaendert"
                    );
                    ensure!(
                        ACTIVE.load(Ordering::Acquire)
                            && epoch == GENERATION.load(Ordering::Acquire),
                        "Computer-Sitzung abgebrochen"
                    );
                    ensure!([VK_CONTROL, VK_MENU, VK_LWIN, VK_RWIN, VK_SHIFT].iter()
                        .all(|key| GetAsyncKeyState(i32::from(key.0)) >= 0),
                        "Eingabe gestoppt. Eine Zusatztaste ist gedrückt.");
                    send(&character_inputs(ch, layout))?;
                }
                Ok(json!({"sent":true}))
            }
            "keyboard.shortcut" => {
                let hwnd = target(a)?;
                input_allowed(hwnd)?;
                let key = a["key"].as_str().unwrap_or("");
                let codes: Vec<u16> = match key {
                    "ctrl+a" => vec![0x11, 0x41],
                    "ctrl+c" => vec![0x11, 0x43],
                    "ctrl+s" => vec![0x11, 0x53],
                    "ctrl+z" => vec![0x11, 0x5A],
                    "enter" => vec![0x0D],
                    "escape" => vec![0x1B],
                    "tab" => vec![0x09],
                    "backspace" => vec![0x08],
                    "left" => vec![0x25],
                    "right" => vec![0x27],
                    "up" => vec![0x26],
                    "down" => vec![0x28],
                    _ => bail!("Tastenkombination nicht freigegeben"),
                };
                let mut inputs: Vec<INPUT> = codes
                    .iter()
                    .map(|c| keyboard(*c, 0, KEYBD_EVENT_FLAGS(0)))
                    .collect();
                inputs.extend(codes.iter().rev().map(|c| keyboard(*c, 0, KEYEVENTF_KEYUP)));
                send(&inputs)?;
                Ok(json!({"sent":true}))
            }
            _ => bail!("Unbekannte Computer-Aktion"),
        }
    }
}
#[cfg(not(windows))]
pub fn run(_tool: &str, _a: &Value) -> Result<Value> {
    bail!("Computer Use benoetigt Windows")
}

#[cfg(all(test, windows))]
mod tests {
    use super::*;

    #[test]
    fn screen_scope_rejects_invalid_bounds_and_outside_coordinates() {
        for invalid in [
            json!({"bounds":{"x":0,"y":0,"width":0,"height":1080}}),
            json!({"bounds":{"x":0.5,"y":0,"width":1920,"height":1080}}),
            json!({"bounds":{"x":0,"y":0,"width":i64::MAX,"height":1080}}),
            json!({"bounds":{"x":0,"y":0,"width":1920,"height":1080},"x":-1,"y":10}),
            json!({"bounds":{"x":0,"y":0,"width":1920,"height":1080},"x":10}),
        ] {
            assert!(screen_target(&invalid).is_err());
        }
    }

    #[test]
    fn screen_scope_accepts_negative_monitor_origin_before_window_validation() {
        let error = screen_target(&json!({
            "bounds":{"x":-1920,"y":-1080,"width":1920,"height":1080},"hwnd":0
        }))
        .unwrap_err();
        assert!(error.to_string().contains("Fenster ist geschlossen"));
    }
}
