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

    import base_core
    text = folder / "data.txt"
    cache = folder / "lines"
    text.write_text("abc\n" * 256 + "Привет\r\n")
    assert base_core.line_count(text, cache) == 258
    assert base_core.line(text, 257, cache) == "Привет"
    assert base_core.line(text, 258, cache) == ""
    text.write_text("updated")
    assert base_core.line(text, 1, cache) == "updated"
    try:
        base_core.line(text, 2, cache)
    except IndexError:
        pass
    else:
        raise AssertionError("line outside file")
