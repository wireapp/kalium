#!/usr/bin/env python3
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
"""Write one shard's Gradle test filter for a Kotlin/Native simulator test binary.

Each test goes to shard crc32("Class.method") % SHARDS + 1, so new and renamed tests land in a
shard without configuration. Before writing, the script asks the binary's own test runner which
tests each shard's filter selects. It fails unless every shard is non-empty and selects exactly
its assigned tests, so the shards run every listed test exactly once.
"""

import argparse
import subprocess
import zlib


def list_tests(udid, binary, gradle_filter=None):
    # The runner applies options in order, so the filter must come before the listing.
    filter_args = [f"--ktest_gradle_filter={','.join(gradle_filter)}"] if gradle_filter else []
    output = subprocess.run(
        ["xcrun", "simctl", "spawn", udid, binary, *filter_args, "--ktest_list_tests"],
        check=True,
        stdout=subprocess.PIPE,
        text=True,
    ).stdout
    tests, suite = [], None
    for line in output.splitlines():
        if line.startswith("  "):
            tests.append(suite + line[2:])
        elif line:
            suite = line
    return tests


def gradle_pattern(test):
    # The runner splits filters at ',' and '=' and treats '*' as a wildcard, with no escape.
    # A wildcard keeps such a name matchable; the check in main() rejects it if it matches another test.
    return "".join("*" if char in "*,=" else char for char in test)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--udid", required=True, help="booted simulator that runs the binary")
    parser.add_argument("--binary", required=True, help="linked test.kexe")
    parser.add_argument("--shards", type=int, required=True)
    parser.add_argument("--shard", type=int, required=True, help="1-based shard to write")
    parser.add_argument("--output", required=True, help="file for the shard's patterns, one per line")
    args = parser.parse_args()
    if not 1 <= args.shard <= args.shards:
        raise SystemExit(f"--shard must be between 1 and {args.shards}, was {args.shard}")

    tests = list_tests(args.udid, args.binary)
    if len(set(tests)) != len(tests):
        raise SystemExit("The binary lists a test name twice, so a name cannot select one test.")
    shards = [[] for _ in range(args.shards)]
    for test in tests:
        shards[zlib.crc32(test.encode()) % args.shards].append(test)

    for index, assigned in enumerate(shards, start=1):
        if not assigned:
            raise SystemExit(f"Shard {index} of {args.shards} has no tests. Lower the shard count.")
        selected = list_tests(args.udid, args.binary, [gradle_pattern(test) for test in assigned])
        if sorted(selected) != sorted(assigned):
            extra = sorted(set(selected) - set(assigned))
            missing = sorted(set(assigned) - set(selected))
            raise SystemExit(f"Shard {index} filter selects {extra[:5]} extra and misses {missing[:5]}.")
        print(f"Shard {index} of {args.shards}: {len(assigned)} tests")

    with open(args.output, "w", encoding="utf-8") as output:
        output.writelines(gradle_pattern(test) + "\n" for test in shards[args.shard - 1])
    print(f"Wrote {len(shards[args.shard - 1])} of {len(tests)} tests to {args.output}")


if __name__ == "__main__":
    main()
