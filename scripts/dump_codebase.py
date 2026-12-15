#!/usr/bin/env python3
"""Generate a clean, token-optimized vnchflex_codebase.txt aligned with .antigravityignore."""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUTPUT_FILE = ROOT / "vnchflex_codebase.txt"

EXCLUDE_DIRS = {
    ".git", ".gradle", ".idea", ".cxx", ".externalNativeBuild",
    "build", "captures", "corpus_data", "scripts", "jniLibs",
    "__pycache__", ".vscode", "drawable", "mipmap-anydpi-v26",
    "mipmap-hdpi", "mipmap-mdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi",
}

INCLUDE_EXTS = {
    ".kt", ".java", ".xml", ".kts", ".gradle", ".properties",
    ".pro", ".md", ".yml", ".yaml",
}

EXCLUDE_FILES = {
    "vnchflex_codebase.txt",
    "codebase_dump.txt",
    "generate_codebase.py",
    "EmojiCatalog.json",
    "EmojiCatalog-ATTRIBUTION.md",
    "emoji.json",
    "vi_bigrams.json",
    "vi_trigrams.json",
    "vi_corrector_vocab.json",
    "VNCHFLEX_BOOK.md",
    "local.properties",
    "crash_log.txt",
}

CORE_ONLY = "--core" in sys.argv
CORE_PACKAGES = ("engine/", "ime/", "macro/", "suggestion/")
MAX_FILE_BYTES = 150_000

def should_include(path: Path) -> bool:
    if path.name in EXCLUDE_FILES:
        return False
    rel_parts = path.relative_to(ROOT).parts
    if any(part in EXCLUDE_DIRS for part in rel_parts):
        return False
    if path.suffix.lower() not in INCLUDE_EXTS:
        return False
    if CORE_ONLY:
        rel_str = path.relative_to(ROOT).as_posix()
        if not any(pkg in rel_str for pkg in CORE_PACKAGES):
            return False
    return path.stat().st_size <= MAX_FILE_BYTES

def compact_text(text: str) -> str:
    lines = [line.rstrip() for line in text.splitlines()]
    return re.sub(r"\n{3,}", "\n\n", "\n".join(lines)).strip()

def main() -> None:
    files = sorted(p for p in ROOT.rglob("*") if p.is_file() and should_include(p))
    total_chars = 0

    with OUTPUT_FILE.open("w", encoding="utf-8") as out:
        out.write("=== VNCHFLEX PROJECT STRUCTURE ===\n")
        for f in files:
            out.write(f"{f.relative_to(ROOT).as_posix()}\n")

        out.write("\n=== SOURCE CODE ===\n")
        for f in files:
            rel = f.relative_to(ROOT).as_posix()
            try:
                content = compact_text(f.read_text(encoding="utf-8"))
            except UnicodeDecodeError:
                continue
            block = f"\n{'=' * 60}\nFILE: {rel}\n{'=' * 60}\n{content}\n"
            out.write(block)
            total_chars += len(block)

    size_kb = OUTPUT_FILE.stat().st_size / 1024
    est_tokens = total_chars // 4
    mode_label = "core packages only" if CORE_ONLY else "full codebase"
    print(f"Wrote {len(files)} files ({mode_label}) to {OUTPUT_FILE.name} ({size_kb:.1f} KB, ~{est_tokens:,} tokens)")

if __name__ == "__main__":
    main()
