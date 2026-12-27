import os
import sys
import tempfile
import zlib
from pathlib import Path

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / "app/src/main/python"))
import base_runner

with tempfile.TemporaryDirectory() as work:
    folder = Path(work)
    data = os.urandom(3 * 1024 * 1024 + 17)
    (folder / "input").write_bytes(data)
    (folder / "main.py").write_text("""
import base_core
print(base_core.copy('input', 'output'))
print(base_core.crc32('output'))
""")
    log = folder / "result"
    base_runner.run(work, "main.py", work, log, root / "native/target/release")
    assert log.read_text().splitlines() == [str(len(data)), str(zlib.crc32(data))], log.read_text()
    assert data == (folder / "output").read_bytes()
