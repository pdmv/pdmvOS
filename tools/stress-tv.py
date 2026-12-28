#!/usr/bin/env python3
"""Run repeatable launcher acceptance; Android am's exit code alone is insufficient."""
import argparse
import datetime
import json
from pathlib import Path
import re
import subprocess
import sys
import time

MATRIX = [
    ("startup-render", {}),
    ("launcher-performance", {}),
    ("fluid-benchmark", {}),
    ("fluid-stress", {"cycles": "54", "seed": "2712", "check-recovery": "true"}),
    ("fluid-stress", {"cycles": "54", "seed": "9107", "check-recovery": "true"}),
    ("interaction-soak", {"cycles": "18"}),
    ("navigation-launcher", {}),
    ("physical-motion", {}),
    ("launcher-customization", {}),
    ("sound-switch", {}),
    ("touch-contracts", {}),
    ("spinner-cadence", {}),
    ("input-menu-morph", {}),
    ("static-scene", {}),
    ("recorded-backdrop", {}),
    ("resource-pressure", {}),
    ("resource-recovery", {}),
    ("smooth-popup", {}),
    ("glass-banding", {}),
]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--fail-fast", action="store_true")
    parser.add_argument("--only", action="append", choices=sorted({mode for mode, _ in MATRIX}))
    args = parser.parse_args()
    out = args.output or Path(".local/tv-stress") / datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    out.mkdir(parents=True, exist_ok=True)
    entries = []
    failures = 0
    try:
        for index, (mode, options) in enumerate(MATRIX):
            if (out / "STOP_AFTER_CURRENT").exists():
                print("Stopped after completed instrumentation", flush=True)
                return 2
            if args.only and mode not in args.only:
                continue
            run_id = f"stress-{out.name[-20:]}-{index:02d}"
            if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", run_id):
                raise ValueError("Output directory name must end in letters, numbers, dash or underscore")
            command = ["adb", "-s", args.serial, "shell", "am", "instrument", "-w", "-e", "mode", mode,
                       "-e", "stages", "true", "-e", "run-id", run_id]
            if mode in {"fluid-benchmark", "launcher-performance"}:
                command += ["-e", "raw-input", "true"]
            for key, value in options.items():
                command += ["-e", key, value]
            command += ["dev.pdmv.os.tests/.TvAcceptance"]
            print(f"[{index+1}/{len(MATRIX)}] {mode} {options}", flush=True)
            began = time.monotonic()
            log = out / f"{index:02d}-{mode}.log"
            with log.open("w") as stream:
                result = subprocess.run(command, stdout=stream, stderr=subprocess.STDOUT)
            text = log.read_text()
            row = next((line for line in text.splitlines() if line.startswith("INSTRUMENTATION_RESULT: report=")), None)
            # Missing report means runner teardown/configuration restoration cannot be confirmed.
            if row is None:
                entries.append({"mode": mode, "status": "RUNNER_ERROR", "log": str(log)})
                raise RuntimeError(f"Instrumentation produced no structured report: {log}")
            report = json.loads(row.split("report=", 1)[1])
            passed = result.returncode == 0 and report.get("status") == "PASS"
            entry = {"mode": mode, "options": options, "status": "PASS" if passed else "FAIL",
                     "seconds": round(time.monotonic()-began, 2), "run_id": run_id, "report": report}
            entries.append(entry)
            (out / "results.json").write_text(json.dumps(entries, ensure_ascii=False, indent=2)+"\n")
            print(f"  {entry['status']} ({entry['seconds']} s)", flush=True)
            if not passed:
                failures += 1
                if args.fail_fast:
                    return 1
        return 1 if failures else 0
    finally:
        (out / "results.json").write_text(json.dumps(entries, ensure_ascii=False, indent=2)+"\n")
        subprocess.run(["adb", "-s", args.serial, "shell", "am", "start", "-n", "dev.pdmv.os/.MainActivity",
                        "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

if __name__ == "__main__":
    sys.exit(main())
