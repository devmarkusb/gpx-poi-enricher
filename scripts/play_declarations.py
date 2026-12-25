"""Keep the Google Play declarations in step with what the Android app ships.

``check`` fails when a permission or library was added or removed without the Play
declarations being reviewed, or when the exported Data safety CSV does not contain the
answers recorded in ``android/play/declarations.json``. ``accept`` records the current
permissions and libraries once that review is done.

Standard library only, so CI and Fastlane can run it without installing the project.
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
QUESTION = "Question ID (machine readable)"
RESPONSE = "Response ID (machine readable)"
VALUE = "Response value"

_DEPENDENCY = re.compile(
    r"^\s*(?P<config>\w*(?:[iI]mplementation|[aA]pi|[rR]untimeOnly))\s*\((?P<arg>.*)"
)
_COORDINATE = re.compile(r'"([^":\s]+):([^":\s]+)(?::[^"]*)?"')
_CATALOG = re.compile(r"^\s*(libs\.[A-Za-z0-9_.]+)\s*$")

Answers = dict[tuple[str, str], str]


class DeclarationError(Exception):
    """An input file cannot be interpreted reliably."""


def read_permissions(manifest: Path) -> list[str]:
    root = ET.parse(manifest).getroot()
    return sorted(
        {
            element.attrib[f"{ANDROID_NS}name"]
            for element in root
            if element.tag.startswith("uses-permission")
            and not element.attrib[f"{ANDROID_NS}name"].endswith(
                ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
            )
        }
    )


def read_dependencies(gradle: Path) -> list[str]:
    """Return shipped dependency identifiers, without versions or test libraries."""
    found = set()
    for number, line in enumerate(gradle.read_text("utf-8").splitlines(), start=1):
        match = _DEPENDENCY.match(line)
        if not match or match["config"].startswith(("test", "androidTest", "debug")):
            continue
        arg = match["arg"].strip().rstrip(")")
        catalog = _CATALOG.match(arg)
        if catalog:
            found.add(catalog[1])
            continue
        coordinate = _COORDINATE.search(match["arg"])
        if coordinate is None:
            raise DeclarationError(
                f"{gradle.name}:{number}: cannot read this dependency: {line.strip()}"
            )
        found.add(f"{coordinate[1]}:{coordinate[2]}")
    return sorted(found)


def read_answers(csv_path: Path) -> Answers:
    with csv_path.open(encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        missing = {QUESTION, RESPONSE, VALUE} - set(reader.fieldnames or [])
        if missing:
            raise DeclarationError(
                f"{csv_path.name}: not a Play Data safety export, "
                f"missing columns: {', '.join(sorted(missing))}"
            )
        return {
            (row[QUESTION].strip(), (row[RESPONSE] or "").strip()): (row[VALUE] or "")
            .strip()
            .upper()
            for row in reader
        }


def _selected(answers: Answers, question: str) -> set[str]:
    return {
        response
        for (asked, response), value in answers.items()
        if asked == question and value == "TRUE"
    }


def _difference(label: str, expected: set[str], actual: set[str]) -> list[str]:
    problems = []
    if expected - actual:
        problems.append(f"{label}: missing {', '.join(sorted(expected - actual))}")
    if actual - expected:
        problems.append(f"{label}: unexpected {', '.join(sorted(actual - expected))}")
    return problems


def check_answers(answers: Answers, expected: dict) -> list[str]:
    problems = []
    for question in (
        "PSL_DATA_COLLECTION_COLLECTS_PERSONAL_DATA",
        "PSL_DATA_COLLECTION_ENCRYPTED_IN_TRANSIT",
    ):
        if answers.get((question, "")) != "TRUE":
            problems.append(f"{question}: expected TRUE")

    declared = {
        response
        for (question, response), value in answers.items()
        if question.startswith("PSL_DATA_TYPES_") and value == "TRUE"
    }
    # Ad SDK data is collected and shared; these types are only collected.
    collected_only = expected.get("collected_only", {})
    data_types = [*expected["data_types"], *collected_only]
    problems += _difference("Data types", set(data_types), declared)

    for data_type in data_types:
        prefix = f"PSL_DATA_USAGE_RESPONSES:{data_type}:"
        usage = {"PSL_DATA_USAGE_ONLY_COLLECTED"}
        if data_type in collected_only:
            answer = collected_only[data_type]
            purposes, sharing_purposes = set(answer["purposes"]), set()
            control = "OPTIONAL" if answer["optional"] else "REQUIRED"
        else:
            purposes = sharing_purposes = set(expected["purposes"])
            usage.add("PSL_DATA_USAGE_ONLY_SHARED")
            control = "REQUIRED"
        for question, wanted in (
            ("PSL_DATA_USAGE_COLLECTION_AND_SHARING", usage),
            ("DATA_USAGE_USER_CONTROL", {f"PSL_DATA_USAGE_USER_CONTROL_{control}"}),
            ("DATA_USAGE_COLLECTION_PURPOSE", purposes),
            ("DATA_USAGE_SHARING_PURPOSE", sharing_purposes),
        ):
            problems += _difference(
                f"{data_type} {question}",
                wanted,
                _selected(answers, prefix + question),
            )
        if answers.get((f"{prefix}PSL_DATA_USAGE_EPHEMERAL", "")) != "FALSE":
            problems.append(f"{data_type} PSL_DATA_USAGE_EPHEMERAL: expected FALSE")
    return problems


def _current(repo: Path, merged_manifest: Path | None) -> dict[str, list[str]]:
    app = repo / "android/app"
    current = {
        "permissions": read_permissions(app / "src/main/AndroidManifest.xml"),
        "dependencies": read_dependencies(app / "build.gradle.kts"),
    }
    if merged_manifest is not None:
        if not merged_manifest.exists():
            raise DeclarationError(f"Merged manifest not found: {merged_manifest}")
        current["merged_permissions"] = read_permissions(merged_manifest)
    return current


def check(
    repo: Path, *, require_csv: bool = False, merged_manifest: Path | None = None
) -> tuple[list[str], list[str]]:
    """Return ``(errors, warnings)``."""
    android = repo / "android"
    reviewed = json.loads((android / "play/declarations.json").read_text("utf-8"))
    errors = []
    labels = {
        "permissions": "Permissions",
        "dependencies": "Libraries",
        "merged_permissions": "Permissions including SDKs",
    }
    for key, current in _current(repo, merged_manifest).items():
        if key not in reviewed:
            continue
        label = labels[key]
        before = set(reviewed[key])
        for change, names in (
            ("added", set(current) - before),
            ("removed", before - set(current)),
        ):
            errors += [f"{label}: {name} was {change} without review" for name in sorted(names)]

    csv_path = android / "play/data_safety.csv"
    if csv_path.exists():
        errors += check_answers(read_answers(csv_path), reviewed["data_safety"])
        return errors, []
    message = (
        "android/play/data_safety.csv is missing: export it from Play Console "
        "(App content > Data safety > Export to CSV)"
    )
    if require_csv:
        return [*errors, message], []
    return errors, [message]


def accept(repo: Path, merged_manifest: Path | None = None) -> None:
    path = repo / "android/play/declarations.json"
    reviewed = json.loads(path.read_text("utf-8"))
    reviewed.update(_current(repo, merged_manifest))
    path.write_text(json.dumps(reviewed, indent=2) + "\n", "utf-8")


def main(argv: list[str] | None = None, repo: Path = REPO) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    check_parser = commands.add_parser("check", help="compare app and declarations")
    check_parser.add_argument(
        "--require-csv", action="store_true", help="fail if the CSV is missing"
    )
    accept_parser = commands.add_parser("accept", help="record reviewed permissions and libraries")
    for command in (check_parser, accept_parser):
        command.add_argument(
            "--merged-manifest",
            type=Path,
            help="built release manifest, which includes permissions added by SDKs",
        )
    args = parser.parse_args(argv)

    try:
        if args.command == "accept":
            accept(repo, args.merged_manifest)
            print("Recorded the current permissions and libraries as reviewed.")
            return 0
        errors, warnings = check(
            repo, require_csv=args.require_csv, merged_manifest=args.merged_manifest
        )
    except DeclarationError as error:
        errors, warnings = [str(error)], []

    for warning in warnings:
        print(f"warning: {warning}")
    for error in errors:
        print(f"error: {error}", file=sys.stderr)
    if errors:
        print("How to fix this: android/play/README.md", file=sys.stderr)
        return 1
    print("Play declarations match the app.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
