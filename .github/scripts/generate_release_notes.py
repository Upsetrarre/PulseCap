import re
import subprocess
import sys


def main():
    version, build_code, new_tag, prev_tag, repo = sys.argv[1:6]
    rev_range = f"{prev_tag}..HEAD" if prev_tag else "HEAD"
    raw = subprocess.check_output(
        ["git", "log", rev_range, "--no-merges", "--pretty=format:%s"],
        text=True,
    )
    subjects = [line.strip() for line in raw.splitlines() if line.strip()]

    features = []
    fixes = []
    improvements = []
    other = []

    pattern = re.compile(r"^([a-zA-Z]+)(?:\(([^)]+)\))?!?:\s*(.+)$")
    for s in subjects:
        m = pattern.match(s)
        if not m:
            other.append(s)
            continue
        kind, scope, msg = m.group(1).lower(), m.group(2), m.group(3).strip()
        label = f"**{scope}:** {msg}" if scope else msg
        if kind == "feat":
            features.append(label)
        elif kind in ("fix", "bugfix", "hotfix"):
            fixes.append(label)
        elif kind in ("refactor", "perf", "style", "docs", "build", "ci", "chore", "test"):
            improvements.append(label)
        else:
            other.append(label)

    lines = [
        f"# Audio Recording v{version} (Build {build_code}) Beta",
        "",
        "## What's New",
        "",
        "This release includes the latest updates, stability improvements, and build refinements for Audio Recording.",
        "",
    ]

    def add_section(title, items):
        if not items:
            return
        lines.append(f"## {title}")
        lines.append("")
        for item in items:
            lines.append(f"- {item}")
        lines.append("")

    add_section("New Features", features)
    add_section("Improvements", improvements)
    add_section("Bug Fixes & Validation", fixes)
    add_section("Other Changes", other)

    lines.extend([
        "## Installation",
        "",
        "Download the APK from the **Assets** section below this release.",
        "",
        "Installing updates still requires explicit user confirmation through the Android Package Installer.",
        "",
        "> **Note:** Audio Recording is currently in Beta. Please report any bugs via GitHub Issues.",
        "",
        "---",
        "",
    ])

    if prev_tag:
        lines.append(f"**Full Changelog:** [{prev_tag}...{new_tag}](https://github.com/{repo}/compare/{prev_tag}...{new_tag})")
    else:
        lines.append(f"**Full Changelog:** [Commits in {new_tag}](https://github.com/{repo}/commits/{new_tag})")

    with open("release-notes.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
