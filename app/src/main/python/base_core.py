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
