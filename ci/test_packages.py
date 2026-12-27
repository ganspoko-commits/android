import os
import sys
import tempfile
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app/src/main/python"))
from base_packages import inspect_project, manage
import base_runner
import json

def build(name, version, deps=""):
    fn = f"{name}-{version}-py3-none-any.whl"
    with zipfile.ZipFile(wheels / fn, "w") as archive:
        archive.writestr(name + ".py", f"version = '{version}'")
        archive.writestr(f"{name}-{version}.dist-info/METADATA",
                         f"Name: {name}\nVersion: {version}\n{deps}")
    return fn

with tempfile.TemporaryDirectory() as work:
    project = Path(work)
    wheels = project / "wheels"
    wheels.mkdir()
    env = project / "env"
    other = project / "other"
    build("dep", "1.5")
    build("dep", "2.0")
    build("demo", "1.0", "Requires-Dist: dep>=1,<2\nRequires-Dist: skip; python_version < '3'\n")
    build("demo", "2.0", "Requires-Dist: dep>=3\n")
    (project / "requirements.txt").write_text("-r deps.txt\n")
    (project / "deps.txt").write_text("demo>=1")
    (project / "main.py").write_text("import dep, demo\nprint(dep.version, demo.version)")
    assert json.loads(inspect_project(project, env, "main.py"))["missing"] == ["demo>=1"]
    manage(project, env, "sync")
    assert manage(project, env, "freeze") == "demo==1.0\ndep==1.5"
    assert not json.loads(inspect_project(project, env, "main.py"))["missing"]
    assert base_runner.run(str(project), "main.py", str(env), project / "log")
    assert (project / "log").read_text().strip() == "1.5 1.0"
    (project / "deps.txt").write_text("demo>=2")
    try:
        manage(project, env, "sync")
    except ValueError as exc:
        assert "dep" in str(exc)
    else:
        raise AssertionError("unsatisfiable requirements")
    assert manage(project, env, "freeze") == "demo==1.0\ndep==1.5"
    (project / "deps.txt").write_text("")
    (project / "pyproject.toml").write_text('[project]\ndependencies=["dep~=2.0"]')
    manage(project, other, "sync")
    assert manage(project, other, "freeze") == "dep==2.0"
    assert manage(project, env, "freeze") == "demo==1.0\ndep==1.5"
    (project / "pyproject.toml").unlink()
    manage(project, other, "install", "wheels/dep-1.5-py3-none-any.whl")
    manage(project, other, "use", "dep-2.0-py3-none-any.whl")
    assert manage(project, other, "freeze") == "dep==2.0"
    manage(project, other, "remove", "dep")
    assert not manage(project, other, "freeze")
    print("Dependency resolution, rollback, project isolation, offline execution OK")
