"""Generate and run a two-finger touch sequence on the emulator's multi-touch device.

Usage: python mt.py SCENARIO_FILE   (each line: d ID X Y | m ID X Y | u ID | w MS)
Coordinates are screen pixels (1080x2400). Runs on emulator-5554 /dev/input/event2.
"""
import subprocess
import sys

DEV = "/dev/input/event2"
W, H = 1080, 2400
EV_SYN, EV_KEY, EV_ABS = 0, 1, 3
SLOT, TRACK, PX, PY, BTN_TOUCH, PRESS, MAJOR = 0x2F, 0x39, 0x35, 0x36, 0x14A, 0x3A, 0x30


def sx(x):
    return int(float(x) * 32767 / W)


def sy(y):
    return int(float(y) * 32767 / H)


def main(path):
    lines = []
    down = set()
    tid = 100

    def ev(t, c, v):
        lines.append(f"sendevent {DEV} {t} {c} {v}")

    def syn():
        ev(EV_SYN, 0, 0)

    for raw in open(path, encoding="utf-8"):
        p = raw.split()
        if not p or p[0].startswith("#"):
            continue
        op = p[0]
        if op == "w":
            lines.append(f"sleep {int(p[1]) / 1000:.3f}")
        elif op == "d":
            slot = int(p[1])
            tid += 1
            ev(EV_ABS, SLOT, slot)
            ev(EV_ABS, TRACK, tid)
            ev(EV_ABS, PX, sx(p[2]))
            ev(EV_ABS, PY, sy(p[3]))
            ev(EV_ABS, MAJOR, 1280)
            ev(EV_ABS, PRESS, 512)
            if not down:
                ev(EV_KEY, BTN_TOUCH, 1)
            down.add(slot)
            syn()
        elif op == "m":
            slot = int(p[1])
            ev(EV_ABS, SLOT, slot)
            ev(EV_ABS, PX, sx(p[2]))
            ev(EV_ABS, PY, sy(p[3]))
            syn()
        elif op == "u":
            slot = int(p[1])
            ev(EV_ABS, SLOT, slot)
            ev(EV_ABS, PRESS, 0)
            ev(EV_ABS, TRACK, 4294967295)
            down.discard(slot)
            if not down:
                ev(EV_KEY, BTN_TOUCH, 0)
            syn()
    script = "\n".join(lines) + "\n"
    with open("mt_device.sh", "w", newline="\n") as f:
        f.write(script)
    subprocess.run(["adb", "-s", "emulator-5554", "push", "mt_device.sh", "/data/local/tmp/mt.sh"],
                   check=True, capture_output=True)
    subprocess.run(["adb", "-s", "emulator-5554", "shell", "sh", "/data/local/tmp/mt.sh"], check=True)


if __name__ == "__main__":
    main(sys.argv[1])
