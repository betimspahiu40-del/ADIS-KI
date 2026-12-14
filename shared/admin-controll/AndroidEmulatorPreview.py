"""Stream PNG frames from the isolated ADIS APK test device over stdout."""

import json
import re
import struct
import subprocess
import sys
import time


PODMAN = "/usr/bin/podman"
CONTAINER = "adis-android-apk-qa"
IMAGE = (
    "us-docker.pkg.dev/android-emulator-268719/images/30-google-x64-no-metrics"
    "@sha256:6038625bebef907fded8d53cfc7b98fcbbb37fe8910f4c92030943ed61d9cd8b"
)
MAX_FRAME = 4_000_000


def podman(*args):
    return subprocess.run(
        [PODMAN, *args], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        timeout=12, check=True,
    ).stdout


def verified_container():
    try:
        instance, = json.loads(podman("container", "inspect", CONTAINER))
        image_id = podman("image", "inspect", "--format", "{{.Id}}", IMAGE).decode().strip()
    except subprocess.CalledProcessError as error:
        raise RuntimeError("Der isolierte Android-Testcontainer ist noch nicht verfügbar.") from error

    settings = instance["HostConfig"]
    container_id = instance["Id"]
    if not (
        re.fullmatch(r"[a-f0-9]{64}", container_id)
        and image_id
        and instance["Image"].removeprefix("sha256:") == image_id.removeprefix("sha256:")
        and (instance["Config"].get("Labels") or {}).get("de.adis.role") == "apk-qa"
        and settings["NetworkMode"] == "none"
        and not settings["Privileged"]
        and not any(mount["Type"] == "bind" for mount in instance["Mounts"] or [])
    ):
        raise RuntimeError("Der Container entspricht nicht der isolierten ADIS-Testumgebung.")
    if not instance["State"]["Running"]:
        raise RuntimeError("Der Testemulator ist geschlossen. Ein APK-Test startet den Container.")
    return container_id


def main():
    container_id = verified_container()
    output = sys.stdout.buffer
    while True:
        try:
            frame = podman(
                "exec", container_id, "/android/sdk/platform-tools/adb",
                "-s", "emulator-5556", "exec-out", "screencap", "-p",
            )
        except subprocess.CalledProcessError as error:
            raise RuntimeError("Der Android-Testemulator liefert gerade kein Bild.") from error
        if not (24 <= len(frame) <= MAX_FRAME and frame.startswith(b"\x89PNG\r\n\x1a\n")):
            raise RuntimeError("Das Android-Livebild konnte nicht gelesen werden.")
        output.write(struct.pack("<I", len(frame)))
        output.write(frame)
        output.flush()
        time.sleep(0.7)


if __name__ == "__main__":
    try:
        main()
    except BrokenPipeError:
        sys.exit(0)
    except RuntimeError as error:
        sys.exit(str(error))
    except (OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired):
        sys.exit("Keine Antwort aus der isolierten Android-Testumgebung.")
