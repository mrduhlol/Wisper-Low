"""Check complete benchmark prompts against Tatoeba and existing simulator fixtures."""

import argparse
import bz2
import hashlib
import pathlib
import re
import unicodedata


def tokens(text):
    text = unicodedata.normalize("NFC", text).replace("’", "'").casefold()
    return " ".join(re.findall(r"[^\W\d_]+(?:'[^\W\d_]+)*", text))


def cases(path):
    prompts = {}
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        category, prefix, target = line.split("\t")
        prompt = tokens(f"{prefix} {target}")
        if not category or not prefix or len(tokens(target).split()) != 1 or prompt in prompts:
            raise ValueError(f"invalid or duplicate case on line {number}")
        prompts[prompt] = number
    if not prompts:
        raise ValueError("no benchmark cases")
    return prompts


def scan(pattern, prompts, rows, label):
    matches = set()
    count = 0
    for row in rows:
        count += 1
        sentence = f" {tokens(row)} "
        if pattern.search(sentence):
            matches.update(prompt for prompt in prompts if f" {prompt} " in sentence)
    if not count:
        raise ValueError(f"{label}: no English rows to compare")
    print(f"{label}: checked {count} rows, {len(matches)} overlapping prompts")
    return matches


def export_rows(path):
    with bz2.open(path, "rt", encoding="utf-8") as corpus:
        for line in corpus:
            fields = line.split("\t", 3)
            if len(fields) >= 3 and fields[1] == "eng":
                yield fields[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=pathlib.Path)
    parser.add_argument("export", type=pathlib.Path, help="Tatoeba English TSV.bz2 export")
    parser.add_argument("simulator", type=pathlib.Path, help="simulator's English fixture directory")
    args = parser.parse_args()
    prompts = cases(args.fixture)
    pattern = re.compile(r"(?<= )(?:%s)(?= )" % "|".join(map(re.escape, prompts)))
    with args.export.open("rb") as archive:
        print(f"Export SHA-256: {hashlib.file_digest(archive, 'sha256').hexdigest()}")
    existing_files = sorted(args.simulator.glob("*.txt"))
    if not existing_files:
        parser.error("no simulator text files found")
    existing_rows = (
        line for path in existing_files for line in path.read_text(encoding="utf-8").splitlines()
        if line.strip() and not line.lstrip().startswith("#")
    )
    overlaps = scan(pattern, prompts, existing_rows, "Existing simulator")
    overlaps |= scan(pattern, prompts, export_rows(args.export), "Tatoeba export")
    for prompt in sorted(overlaps):
        print(f"Benchmark line {prompts[prompt]} overlaps: {prompt}")
    return bool(overlaps)


if __name__ == "__main__":
    raise SystemExit(main())
