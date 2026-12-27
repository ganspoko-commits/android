import contextlib
import os
import runpy
import sys
import traceback
from pathlib import Path


def run(root, entry, packages, output, native_dir=None):
    if native_dir:
        os.environ["BASE_CORE_LIBRARY"] = os.path.join(native_dir, "libbase_core.so")
        import base_core
    old_path, cwd, argv = sys.path[:], os.getcwd(), sys.argv
    previous = set(sys.modules)
    with open(output, "w", encoding="utf-8") as log, contextlib.redirect_stdout(log), contextlib.redirect_stderr(log):
        try:
            os.chdir(root)
            sys.argv = [entry]
            wheels = [str(p.parent / p.read_text()) for p in Path(packages).glob("*/active")]
            sys.path[:0] = [os.path.abspath(os.path.dirname(entry)), root, *wheels]
            runpy.run_path(entry, run_name="__main__")
        except BaseException:
            traceback.print_exc()
        finally:
            os.chdir(cwd)
            sys.path[:], sys.argv = old_path, argv
            for key in set(sys.modules) - previous:
                file = getattr(sys.modules.get(key), "__file__", "") or ""
                if file.startswith((root, packages)):
                    sys.modules.pop(key, None)
