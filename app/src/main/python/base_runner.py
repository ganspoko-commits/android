import contextlib
import json
import os
import runpy
import sys
import traceback
from pathlib import Path


def run(root, entry, packages, output, native_dir=None, line_cache=None, input_fd=None):
    if line_cache:
        os.environ["BASE_LINE_CACHE"] = line_cache
    if native_dir:
        os.environ["BASE_CORE_LIBRARY"] = os.path.join(native_dir, "libbase_core.so")
        import base_core
    old_path, cwd, argv = sys.path[:], os.getcwd(), sys.argv
    previous = set(sys.modules)
    old_stdin = sys.stdin
    # The Android service owns the pipe. Desktop tests can also pass a file path.
    stream = os.dup(output) if isinstance(output, int) else output
    with open(stream, "w", buffering=1, encoding="utf-8") as log, contextlib.redirect_stdout(log), contextlib.redirect_stderr(log):
        try:
            if input_fd is not None:
                sys.stdin = open(os.dup(input_fd), "r", encoding="utf-8")
            os.chdir(root)
            sys.argv = [entry]
            state = Path(packages) / "active.json"
            selected = json.loads(state.read_text())["active"] if state.exists() else {}
            wheels = [str(state.parent / name) for name in selected.values() if Path(name).name == name]
            sys.path[:0] = [os.path.abspath(os.path.dirname(entry)), root, os.path.join(root, "src"), *wheels]
            runpy.run_path(entry, run_name="__main__")
            return True
        except SystemExit as exc:
            if exc.code is None or exc.code == 0:
                return True
            print(f"SystemExit: {exc.code}", file=sys.stderr)
            return False
        except BaseException:
            traceback.print_exc()
            return False
        finally:
            if input_fd is not None:
                sys.stdin = old_stdin
            os.chdir(cwd)
            sys.path[:], sys.argv = old_path, argv
            for key in set(sys.modules) - previous:
                file = getattr(sys.modules.get(key), "__file__", "") or ""
                if file.startswith((root, packages)):
                    sys.modules.pop(key, None)
