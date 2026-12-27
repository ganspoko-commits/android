"""Streaming operations provided by the APK's Rust library."""
import ctypes
import os
import tempfile

_lib = ctypes.CDLL(os.environ.get("BASE_CORE_LIBRARY", "libbase_core.so"))
_lib.base_copy.argtypes = [ctypes.c_int, ctypes.c_int]
_lib.base_crc32.argtypes = [ctypes.c_int]
_lib.base_copy.restype = _lib.base_crc32.restype = ctypes.c_int64


def _check(result):
    if result < 0:
        raise OSError(-result, os.strerror(-result))
    return result


def crc32(path):
    with open(path, "rb") as src:
        return _check(_lib.base_crc32(src.fileno()))


def copy(source, destination):
    """Atomically replace destination after a successful copy. Return the byte count."""
    with open(source, "rb") as src:
        directory = os.path.dirname(os.path.abspath(destination))
        with tempfile.NamedTemporaryFile(dir=directory, delete=False) as dst:
            temp = dst.name
            try:
                size = _check(_lib.base_copy(src.fileno(), dst.fileno()))
                dst.close()
                os.replace(temp, destination)
                return size
            finally:
                if os.path.exists(temp):
                    os.unlink(temp)


_lib.base_index.argtypes = [ctypes.c_int, ctypes.c_int]
_lib.base_line.argtypes = [ctypes.c_int, ctypes.c_int, ctypes.c_int64]
_lib.base_index.restype = _lib.base_line.restype = ctypes.c_int64


def _lookup(source, number, directory):
    import errno
    import hashlib
    from pathlib import Path

    if directory is None:
        directory = os.environ.get("BASE_LINE_CACHE")
    cache = Path(directory) if directory else Path(tempfile.gettempdir()) / "base-lines"
    cache.mkdir(parents=True, exist_ok=True)
    index = cache / (hashlib.sha256(os.fsencode(os.path.realpath(source.name))).hexdigest() + ".idx")

    def read():
        with index.open("rb") as idx:
            return _lib.base_line(source.fileno(), idx.fileno(), number)

    value = read() if index.exists() else -errno.ESTALE
    if value == -errno.ESTALE:
        with tempfile.TemporaryDirectory(dir=cache) as stage:
            path = Path(stage) / "index"
            with path.open("wb") as target:
                _check(_lib.base_index(source.fileno(), target.fileno()))
            os.replace(path, index)
        value = read()
    if value == -errno.ERANGE:
        raise IndexError(number)
    return _check(value)


def line_count(path, cache=None):
    """Count editor lines, including a final empty line after a newline."""
    with open(path, "rb") as source:
        return _lookup(source, 0, cache)


def line(path, number, cache=None):
    """Read one UTF-8 line using a one-based sparse index."""
    if not 1 <= number <= 2**63 - 1:
        raise IndexError(number)
    with open(path, "rb") as source:
        source.seek(_lookup(source, number, cache))
        return source.readline().removesuffix(b"\n").removesuffix(b"\r").decode("utf-8")
