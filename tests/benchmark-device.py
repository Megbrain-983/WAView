"""Measure the synthetic probe APK through the same ADB transport as its installer."""

import math
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

PROBE = "dev.waview.probe"
ACTIVITY = f"{PROBE}/dev.waview.app.MainActivity"
INSTRUMENTATION = f"{PROBE}/dev.waview.app.MediaProbe"
RUNS = 20
MAX_UNREPORTED_LAUNCHES = 5


def shell(*args, timeout=15):
    return subprocess.check_output(
        [*sys.argv[1:], "shell", *args], text=True, timeout=timeout
    )


def collect_startup():
    launches = []
    resident = []
    unreported = 0
    while len(launches) < RUNS:
        output = shell("am", "start", "-W", "-S", "-n", ACTIVITY)
        duration = re.search(r"^TotalTime:\s+(\d+)", output, re.M)
        if "Status: ok" in output and "LaunchState: UNKNOWN (0)" in output and not duration:
            unreported += 1
            if unreported <= MAX_UNREPORTED_LAUNCHES:
                continue
        if "Status: ok" not in output or "LaunchState: COLD" not in output or not duration:
            raise RuntimeError(f"Expected a cold probe launch, sample {len(launches) + 1}: {output.strip()}")
        launches.append(int(duration.group(1)))
        if len(launches) % 4 == 0:
            time.sleep(2)
            output = shell("dumpsys", "meminfo", PROBE)
            pss = re.search(r"TOTAL PSS:\s+(\d+)", output)
            if not pss:
                raise RuntimeError("Could not read total PSS for the probe")
            resident.append(int(pss.group(1)))
    if unreported:
        print(f"Retried {unreported} launches without a reported initial display", flush=True)
    p95 = sorted(launches)[math.ceil(.95 * len(launches)) - 1]
    print(f"Cold am start -W p50={statistics.median(launches):g} ms p95={p95} ms", flush=True)
    print(f"Resident PSS median={statistics.median(resident) / 1024:.1f} MiB "
          f"(5 samples, range {min(resident) / 1024:.1f}–{max(resident) / 1024:.1f} MiB)", flush=True)


def main():
    print(f"Device: {shell('getprop', 'ro.product.model').strip()}, "
          f"API {shell('getprop', 'ro.build.version.sdk').strip()}", flush=True)
    for line in shell("dumpsys", "battery").splitlines():
        if "powered:" in line or "temperature:" in line:
            print(line.strip(), flush=True)
    apk = Path("build/release/WAView.apk")
    if apk.is_file():
        print(f"Local release APK size: {apk.stat().st_size} bytes", flush=True)
    try:
        for rows in (10_000, 100_000):
            shell("am", "force-stop", PROBE)
            output = shell("am", "instrument", "-w", "-r", "-e", "benchmark", str(rows),
                           INSTRUMENTATION, timeout=210)
            print(output, flush=True)
            if "Performance probe passed." not in output or "INSTRUMENTATION_CODE: -1" not in output:
                raise RuntimeError("Probe did not finish its benchmark")
            collect_startup()
    finally:
        shell("am", "force-stop", PROBE)


if __name__ == "__main__":
    main()
