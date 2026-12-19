"""Build a single direction or the full offline dialogue pack using the pinned Android model manifest."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZipFile, ZIP_DEFLATED

parser = argparse.ArgumentParser()
parser.add_argument("pack", choices=["to-RU", "from-RU", "dialog"])
parser.add_argument("output", type=Path)
parser.add_argument("--cache", type=Path, help="Directory with unpacked pair/role files")
args = parser.parse_args()
assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
pairs = {"to-RU": ("zh-en", "en-ru"), "from-RU": ("ru-en", "en-zh")}
selected = pairs["to-RU"] + pairs["from-RU"] if args.pack == "dialog" else pairs[args.pack]
with ZipFile(args.output, "w", ZIP_DEFLATED) as archive:
    for name, spec in json.loads((assets / "camera-packs.json").read_text()).items():
        pair = name.split("/")[0]
        if pair not in selected:
            continue
        if args.cache:
            content = (args.cache / pair / spec["role"]).read_bytes()
        else:
            with urlopen(spec["url"], timeout=90) as response:
                content = gzip.decompress(response.read())
        if len(content) != spec["size"] or hashlib.sha256(content).hexdigest() != spec["sha256"]:
            raise ValueError(f"Invalid model file {name}")
        archive.writestr(name, content)
