"""Summarize device reports in Checks without publishing logcat, paths or test inputs."""
from pathlib import Path
import re
import sys

for folder in sys.argv[1:]:
    for report in Path(folder).rglob("instrument.txt"):
        text = report.read_text(encoding="utf-8", errors="replace")
        source = re.sub("[^A-Za-z0-9_-]", "", report.parent.name)
        results = re.findall(r"^(?:OK \(\d+ tests?\)|Tests run: [0-9, A-Za-z:]+)", text, re.M)
        failures = re.findall(r"^Error in ([\w$]+)\(([\w.$]+)\):", text, re.M)
        for method, cls in failures[:15]:
            print(f"::warning title={source}::{cls}.{method}")
        for trace in re.findall(r"INSTRUMENTATION_STATUS: stack=(.*?)(?=INSTRUMENTATION_STATUS:|\Z)", text, re.S)[:15]:
            frame = re.search(r"at (com\.example\.[\w.$]+\(\w+\.kt:\d+\))", trace)
            kind = re.match(r"[\w.$]+", trace)
            if frame and kind:
                print(f"::warning title={source}::{kind[0]} at {frame[1]}")
        if results:
            print(f"::notice title={source}::{results[-1]}")
