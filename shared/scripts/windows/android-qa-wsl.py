"""Keep the isolated APK test on one Windows-to-WSL connection."""

import base64
import json
import re
import subprocess
import sys


PROGRAMS = {"podman": "/usr/bin/podman", "wslpath": "/usr/bin/wslpath"}
CAPTURES = {"qa-screen": b"\x89PNG\r\n\x1a\n", "qa-ui": b"<?xml"}
MAX_CAPTURE = 8 * 1024 * 1024


def capture_command(kind, container_id, *arguments):
    if not re.fullmatch(r"[a-f0-9]{64}", container_id):
        raise ValueError("ID des geprüften Testcontainers fehlt.")
    if kind == "qa-screen" and not arguments:
        command = ["screencap", "-p"]
    elif kind == "qa-ui" and len(arguments) == 1 and re.fullmatch(r"[a-f0-9]{32}", arguments[0]):
        path = f"/sdcard/adis-qa-{arguments[0]}.xml"
        command = [f"rm -f {path} && uiautomator dump {path} >/dev/null && cat {path}"]
    else:
        raise ValueError("Ungültige Bildschirmabfrage.")
    return [
        PROGRAMS["podman"], "exec", container_id, "/android/sdk/platform-tools/adb",
        "-s", "emulator-5556", "exec-out", *command,
    ]


def run_command(arguments):
    try:
        kind, *params = arguments
        signature = CAPTURES.get(kind)
        command = capture_command(kind, *params) if signature else [PROGRAMS[kind], *params]
        result = subprocess.run(
            command,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=120,
            check=False,
        )
        response = {
            "exitCode": result.returncode,
            "output": [],
            "error": result.stderr.decode("utf-8", errors="replace").strip(),
        }
        if not signature:
            response["output"] = result.stdout.decode("utf-8", errors="replace").splitlines()
        elif result.returncode == 0:
            header = result.stdout.removeprefix(b"\xef\xbb\xbf") if kind == "qa-ui" else result.stdout
            if not (header.startswith(signature) and len(result.stdout) < MAX_CAPTURE):
                raise ValueError("ADB lieferte keinen gültigen Bildschirmbeleg.")
            response["output"] = [base64.b64encode(result.stdout).decode("ascii")]
        return response
    except (OSError, subprocess.TimeoutExpired, ValueError, KeyError, TypeError) as error:
        return {"exitCode": 1, "output": [], "error": str(error)}


print("adis-android-qa", flush=True)
for line in sys.stdin:
    print(json.dumps(run_command(json.loads(line))), flush=True)
