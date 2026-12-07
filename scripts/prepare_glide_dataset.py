#!/usr/bin/env python3
"""
Extract top Vietnamese syllables (stripped to pure a-z for Stage-1 geometry)
from app/src/main/assets/vi_trained_words.txt.gz and optionally generate
smooth Catmull-Rom synthetic swipe trajectories (or mix with real English/swipe JSONL).
"""

import argparse
import gzip
import json
import math
import random
import unicodedata
from pathlib import Path

# Standard QWERTY layout normalized to [0, 1] x [0, 1]
QWERTY_POS = {}
_ROWS = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
_ROW_OFFSETS = [0.0, 0.05, 0.15]
for r_idx, row in enumerate(_ROWS):
    y = (r_idx + 0.5) / 3.0
    for c_idx, ch in enumerate(row):
        x = (_ROW_OFFSETS[r_idx] + c_idx + 0.5) / 10.0
        QWERTY_POS[ch] = (x, y)


def strip_vietnamese_diacritics(text: str) -> str:
    text = text.replace("đ", "d").replace("Đ", "D")
    nfd = unicodedata.normalize("NFD", text)
    stripped = "".join(ch for ch in nfd if unicodedata.category(ch) != "Mn")
    return "".join(ch for ch in stripped.lower() if "a" <= ch <= "z")


def extract_top_syllables(words_gz: Path, limit: int = 5000) -> list[str]:
    seen = set()
    result = []
    with gzip.open(words_gz, "rt", encoding="utf-8") as f:
        for line in f:
            token = line.strip().split("\t")[0]
            ascii_word = strip_vietnamese_diacritics(token)
            if len(ascii_word) < 2:
                continue
            if ascii_word not in seen:
                seen.add(ascii_word)
                result.append(ascii_word)
                if len(result) >= limit:
                    break
    return result


def catmull_rom(p0, p1, p2, p3, t: float):
    t2 = t * t
    t3 = t2 * t
    x = 0.5 * (
        (2 * p1[0])
        + (-p0[0] + p2[0]) * t
        + (2 * p0[0] - 5 * p1[0] + 4 * p2[0] - p3[0]) * t2
        + (-p0[0] + 3 * p1[0] - 3 * p2[0] + p3[0]) * t3
    )
    y = 0.5 * (
        (2 * p1[1])
        + (-p0[1] + p2[1]) * t
        + (2 * p0[1] - 5 * p1[1] + 4 * p2[1] - p3[1]) * t2
        + (-p0[1] + 3 * p1[1] - 3 * p2[1] + p3[1]) * t3
    )
    return (max(0.0, min(1.0, x)), max(0.0, min(1.0, y)))


def synthesize_swipe(word: str, rng: random.Random, samples_per_seg: int = 8) -> list[tuple[float, float]]:
    # Add realistic thumb bias + per-key jitter
    thumb_dx = rng.gauss(0.0, 0.015)
    thumb_dy = rng.gauss(0.012, 0.015)  # thumbs tend to land slightly low
    anchors = []
    for ch in word:
        bx, by = QWERTY_POS[ch]
        jx = rng.gauss(0.0, 0.028) + thumb_dx
        jy = rng.gauss(0.0, 0.028) + thumb_dy
        anchors.append((max(0.0, min(1.0, bx + jx)), max(0.0, min(1.0, by + jy))))

    if len(anchors) == 1:
        return anchors * 8

    pts = []
    padded = [anchors[0]] + anchors + [anchors[-1]]
    for i in range(1, len(padded) - 2):
        for s in range(samples_per_seg):
            t = s / float(samples_per_seg)
            pts.append(catmull_rom(padded[i - 1], padded[i], padded[i + 1], padded[i + 2], t))
    pts.append(anchors[-1])
    return pts


def load_real_traces(path: Path, max_samples: int = 20000) -> list[dict]:
    if not path or not path.exists():
        return []
    records = []
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            if not line.strip():
                continue
            obj = json.loads(line)
            word = strip_vietnamese_diacritics(str(obj.get("word", "")))
            pts = obj.get("points")
            if pts is not None and len(pts) >= 2:
                xs = [float(p[0]) for p in pts]
                ys = [float(p[1]) for p in pts]
            elif isinstance(obj.get("curve"), dict):
                curve = obj["curve"]
                xs = [float(v) for v in (curve.get("x") or [])]
                ys = [float(v) for v in (curve.get("y") or [])]
            else:
                continue
            if len(word) < 2 or len(xs) < 2 or len(xs) != len(ys):
                continue
            # Normalize coordinates to [0, 1] if they are in pixel space
            max_x = max(xs) if max(xs) > 1.0 else 1.0
            max_y = max(ys) if max(ys) > 1.0 else 1.0
            norm_pts = [[round(max(0.0, min(1.0, x / max_x)), 4), round(max(0.0, min(1.0, y / max_y)), 4)] for x, y in zip(xs, ys)]
            records.append({"word": word, "points": norm_pts})
            if len(records) >= max_samples:
                break
    return records


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--words-gz", type=Path, default=Path("app/src/main/assets/vi_trained_words.txt.gz"))
    parser.add_argument("--out-vocab", type=Path, default=Path("scripts/data/vi_top5000_glide.txt"))
    parser.add_argument("--out-traces", type=Path, default=Path("scripts/data/vi_synthetic_traces.jsonl"))
    parser.add_argument("--real-traces", type=Path, default=None, help="Optional JSONL of real swipe traces (e.g. Yandex/English)")
    parser.add_argument("--samples-per-word", type=int, default=4)
    parser.add_argument("--limit", type=int, default=5000)
    args = parser.parse_args()

    syllables = extract_top_syllables(args.words_gz, args.limit)
    args.out_vocab.parent.mkdir(parents=True, exist_ok=True)
    args.out_vocab.write_text("\n".join(syllables) + "\n", encoding="utf-8")

    rng = random.Random(42)
    real_records = load_real_traces(args.real_traces) if args.real_traces else []
    with args.out_traces.open("w", encoding="utf-8") as out:
        for rec in real_records:
            out.write(json.dumps(rec, ensure_ascii=False) + "\n")
        for word in syllables:
            for _ in range(args.samples_per_word):
                pts = synthesize_swipe(word, rng)
                rec = {"word": word, "points": [[round(x, 4), round(y, 4)] for x, y in pts]}
                out.write(json.dumps(rec, ensure_ascii=False) + "\n")

    print(f"Extracted {len(syllables)} unique a-z syllables -> {args.out_vocab}")
    print(f"Mixed {len(real_records)} real + {len(syllables) * args.samples_per_word} synthetic trajectories -> {args.out_traces}")


if __name__ == "__main__":
    main()
