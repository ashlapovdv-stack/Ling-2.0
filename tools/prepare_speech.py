"""Stage pinned multilingual speech and voice activity models at build time."""
from hashlib import sha256
from pathlib import Path
from time import sleep
from urllib.request import urlopen

root = Path(__file__).resolve().parents[1]
dest = root / "app/src/main/assets/models"
dest.mkdir(parents=True, exist_ok=True)
models = {
    "ggml-tiny-q5_1.bin": (
        "ggerganov/whisper.cpp",
        "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7",
    ),
    "ggml-silero-v6.2.0.bin": (
        "ggml-org/whisper-vad",
        "2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987",
    ),
}
for name, (repo, digest) in models.items():
    path = dest / name
    if path.exists() and sha256(path.read_bytes()).hexdigest() == digest:
        continue
    for attempt in range(3):
        try:
            with urlopen(f"https://huggingface.co/{repo}/resolve/main/{name}", timeout=120) as stream:
                data = stream.read(40 * 1024 * 1024)
            if sha256(data).hexdigest() != digest:
                raise ValueError(f"Unexpected model checksum for {name}")
            path.write_bytes(data)
            break
        except OSError:
            if attempt == 2:
                raise
            sleep(2 ** attempt)
