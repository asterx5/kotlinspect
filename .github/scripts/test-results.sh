#!/usr/bin/env bash
# Turns JUnit XML results into annotations: one notice per test task with its counts, and one error
# per failed test with the failure message (Actions logs need a login, annotations don't).
# Usage: test-results.sh <label> <test-results dir>
label="$1"
dir="$2"
for f in "$dir"/*/*.xml; do
  [ -f "$f" ] || continue
  task=$(basename "$(dirname "$f")")
  echo "::notice title=$label $task::$(grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' "$f" | head -1)"
  python3 - "$f" "$label $task" <<'PY'
import sys, xml.etree.ElementTree as ET
path, title = sys.argv[1], sys.argv[2]
for case in ET.parse(path).getroot().iter('testcase'):
    for bad in list(case.findall('failure')) + list(case.findall('error')):
        text = (bad.get('message') or '') + ' | ' + (bad.text or '').strip().replace('\n', ' ')[:600]
        print('::error title=%s %s::%s' % (title, case.get('name'), text[:900]))
PY
done
