"""Loader and stale-entry report for scripts/sbom-license-overrides.yaml, shared
by parse-pom-licenses.py and generate-third-party-notice.py. The YAML header
documents the schema."""

import sys

import yaml


def load_overrides(path):
    """Read sbom-license-overrides.yaml into
    {gid:aid: {names, urls, notes, license_text}}.

    A missing or malformed file is fatal: without the overrides the notice
    would be wrong.
    """
    with open(path) as f:
        data = yaml.safe_load(f)
    if not isinstance(data, list):
        sys.exit(f'ERROR: {path} did not parse to a list of entries')
    table = {}
    for entry in data:
        if not isinstance(entry, dict):
            continue
        gid = (entry.get('groupId') or '').strip()
        aid = (entry.get('artifactId') or '').strip()
        if not gid or not aid:
            continue
        table[f'{gid}:{aid}'] = {
            'names': (entry.get('license_names') or '').strip(),
            'urls': (entry.get('license_urls') or '').strip(),
            'notes': (entry.get('notes') or '').strip(),
            # license_text intentionally NOT lstripped — multi-line YAML
            # literals encode meaningful indentation. Rendered with rstrip().
            'license_text': entry.get('license_text') or '',
        }
    return table


def report_unused_overrides(unused, override_path, *, kind):
    """Print an ERROR to stderr listing override keys that matched no
    artifact in the scan. `kind` ('Maven', 'npm') is the ecosystem label
    shown in the entry-count line.

    A no-op when `unused` is empty so callers don't need to guard.
    """
    if not unused:
        return
    suffix = 'y' if len(unused) == 1 else 'ies'
    print(
        f'  ERROR: {len(unused)} {kind} override entr{suffix} in '
        f'{override_path} matched no scanned artifact:',
        file=sys.stderr,
    )
    for k in unused:
        print(f'    - {k}', file=sys.stderr)
    print(
        '  Each entry above is either a typo or refers to a dependency '
        'no longer in the scan. Remove or correct it.',
        file=sys.stderr,
    )
