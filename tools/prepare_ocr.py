"""Fetch the exact PP-OCRv5 ONNX exports used for offline camera recognition."""
import hashlib
import urllib.request
from pathlib import Path

base = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/"
models = {
    "det/ch_PP-OCRv5_det_mobile": "4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae",
    "rec/eslav_PP-OCRv5_rec_mobile": "08705d6721849b1347d26187f15a5e362c431963a2a62bfff4feac578c489aab",
    "rec/ch_PP-OCRv5_rec_mobile": "5825fc7ebf84ae7a412be049820b4d86d77620f204a041697b0494669b1742c5",
}
dest = Path(__file__).resolve().parents[1] / "app/src/main/assets/models"
dest.mkdir(parents=True, exist_ok=True)
for key, digest in models.items():
    name = key + ".onnx"
    path = dest / Path(name).name
    if path.exists() and hashlib.sha256(path.read_bytes()).hexdigest() == digest:
        continue
    with urllib.request.urlopen(base + name, timeout=120) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f"Model checksum mismatch: {name}")
    path.write_bytes(data)
