"""Resolve pure Python wheels without importing project code or executing setup hooks."""
import ast
import hashlib
import json
import os
import shutil
import sys
import tempfile
import tomllib
import zipfile
from email.parser import BytesParser
from pathlib import Path
from typing import NamedTuple

from packaging.requirements import Requirement
from packaging.specifiers import SpecifierSet
from packaging.utils import canonicalize_name, parse_wheel_filename
from packaging.version import Version
from resolvelib import AbstractProvider, BaseReporter, Resolver, ResolutionImpossible


def requirement(text):
    req = Requirement(text)
    if req.url:
        raise ValueError(f"Внешняя ссылка в зависимости: {req.name}")
    return req


def enabled(req, extras=()):
    return not req.marker or any(req.marker.evaluate({"extra": x}) for x in ("", *extras))


def declared(project):
    project = project.resolve()
    seen = set()

    def read(path):
        path = path.resolve()
        if not path.is_relative_to(project):
            raise ValueError("Файл зависимостей за пределами проекта")
        if path in seen:
            return
        seen.add(path)
        for line in path.read_text("utf-8-sig").splitlines():
            line = line.split("#", 1)[0].strip()
            if line.startswith(("-r ", "--requirement ")):
                yield from read(path.parent / line.split(maxsplit=1)[1])
            elif line:
                yield requirement(line)

    txt = project / "requirements.txt"
    if txt.is_file():
        yield from read(txt)
    toml = project / "pyproject.toml"
    if toml.is_file() and not toml.is_symlink():
        data = tomllib.loads(toml.read_text("utf-8")).get("project", {})
        if not SpecifierSet(data.get("requires-python", "")).contains(sys.version.split()[0]):
            raise ValueError("Проект требует Python " + data["requires-python"])
        for line in data.get("dependencies", []):
            yield requirement(line)


def imports(project, entry, known):
    """Hints only: an import name isn't necessarily a distribution name."""
    if not entry.endswith(".py"):
        return []
    path = (project / entry).resolve()
    if not path.is_relative_to(project.resolve()) or not path.is_file():
        return []
    try:
        tree = ast.parse(path.read_bytes())
    except (SyntaxError, ValueError):
        return []
    names = set()
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            names.update(alias.name.split(".")[0] for alias in node.names)
        elif isinstance(node, ast.ImportFrom) and not node.level and node.module:
            names.add(node.module.split(".")[0])
    names -= sys.stdlib_module_names | {"base_core", "base_bridge", "java", "android"}
    return sorted(name for name in names if canonicalize_name(name) not in known
                  and not any((d / name).is_dir() or (d / (name + ".py")).exists()
                              for d in (path.parent, project, project / "src")))


class Wheel(NamedTuple):
    name: str
    version: Version
    file: str
    extras: tuple = ()


def wheel(filename):
    if Path(filename).name != filename or "\\" in filename:
        raise ValueError("Недопустимый путь wheel")
    name, version, _, tags = parse_wheel_filename(filename)
    if not any(t.abi == "none" and t.platform == "any" and
               t.interpreter in {"py3", "py312"} for t in tags):
        raise ValueError("Нужен совместимый pure Python wheel: " + filename)
    return Wheel(name, version, filename)


def metadata(path, item):
    with zipfile.ZipFile(path) as archive:
        files = [x for x in archive.namelist() if x.endswith(".dist-info/METADATA")]
        if len(files) != 1:
            raise ValueError("Неверные метаданные " + item.file)
        with archive.open(files[0]) as stream:
            meta = BytesParser().parse(stream, headersonly=True)
    if canonicalize_name(meta["Name"]) != item.name or Version(meta["Version"]) != item.version:
        raise ValueError("Имя или версия не совпадает с METADATA")
    if not SpecifierSet(meta.get("Requires-Python", "")).contains(sys.version.split()[0]):
        raise ValueError("Несовместимая версия Python: " + item.file)
    return [requirement(x) for x in meta.get_all("Requires-Dist", [])]


class Provider(AbstractProvider):
    def __init__(self, home, active, transport, local):
        self.home = home
        self.active = active
        self.transport = transport
        self.local = local
        self.indexes = {}
        self.dependencies = {}

    def identify(self, requirement_or_candidate):
        return canonicalize_name(requirement_or_candidate.name)

    def get_preference(self, identifier, resolutions, candidates, information, backtrack_causes):
        return identifier

    def is_satisfied_by(self, requirement, candidate):
        return (candidate.name == self.identify(requirement)
                and requirement.specifier.contains(candidate.version, prereleases=True)
                and requirement.extras.issubset(candidate.extras))

    def store(self, item, source=None, remote=None):
        target = self.home / item.file
        if not target.is_file():
            with tempfile.TemporaryDirectory(dir=self.home) as stage:
                temp = Path(stage) / item.file
                if source is not None:
                    shutil.copyfile(source, temp)
                else:
                    self.transport.download(remote["url"], str(temp))
                    with temp.open("rb") as stream:
                        if hashlib.file_digest(stream, "sha256").hexdigest() != remote["hashes"]["sha256"]:
                            raise ValueError("SHA-256: " + item.file)
                self.dependencies[item.file] = metadata(temp, item)
                os.replace(temp, target)
        elif source is not None:
            with source.open("rb") as a, target.open("rb") as b:
                if hashlib.file_digest(a,"sha256").digest() != hashlib.file_digest(b,"sha256").digest():
                    raise ValueError("Другое содержимое уже сохранённой версии: " + item.file)

    def find_matches(self, identifier, requirements, incompatibilities):
        reqs = list(requirements[identifier])
        extras = tuple(sorted(set().union(*(r.extras for r in reqs))))
        excluded = set(incompatibilities[identifier])
        seen = set()

        def matches(item):
            return item not in excluded and all(self.is_satisfied_by(r, item) for r in reqs)

        def candidates():
            cached = [wheel(p.name) for p in self.home.glob("*.whl")]
            options = {w.file: w for w in cached + list(self.local)}
            for item in sorted(options.values(), key=lambda w: (w.file == self.active.get(identifier), w.version),
                               reverse=True):
                if item.name != identifier:
                    continue
                candidate = item._replace(extras=extras)
                if matches(candidate):
                    seen.add(item.file)
                    if item in self.local:
                        self.store(item, source=self.local[item])
                    yield candidate
            if self.transport is None:
                return
            if identifier not in self.indexes:
                self.indexes[identifier] = json.loads(self.transport.index(identifier))["files"]
            available = []
            for remote in self.indexes[identifier]:
                if remote.get("yanked") or remote["filename"] in seen:
                    continue
                try:
                    item = wheel(remote["filename"])._replace(extras=extras)
                    compatible = SpecifierSet(remote.get("requires-python") or "").contains(sys.version.split()[0])
                except ValueError:
                    continue
                if compatible and matches(item) and (not item.version.is_prerelease or
                                                     any(r.specifier.prereleases for r in reqs)):
                    available.append((item, remote))
            for item, remote in sorted(available, key=lambda x: x[0].version, reverse=True):
                self.store(item, remote=remote)
                yield item
        return candidates

    def get_dependencies(self, candidate):
        if candidate.file not in self.dependencies:
            self.dependencies[candidate.file] = metadata(self.home / candidate.file, candidate)
        return [r for r in self.dependencies[candidate.file] if enabled(r, candidate.extras)]


def read_state(home):
    path = home / "active.json"
    return json.loads(path.read_text()) if path.exists() else {"active": {}, "roots": {}}


def inspect_project(folder, directory, entry):
    project, home = Path(folder), Path(directory)
    active = read_state(home)["active"]
    pending = [r for r in declared(project) if enabled(r)]
    names = set(active)
    missing, visited = set(), set()
    while pending:
        req = pending.pop()
        if str(req) in visited:
            continue
        visited.add(str(req))
        key = canonicalize_name(req.name)
        names.add(key)
        name = active.get(key)
        if not name or not (home / name).is_file() or wheel(name).version not in req.specifier:
            missing.add(str(req))
        else:
            pending.extend(r for r in metadata(home / name, wheel(name)) if enabled(r, req.extras))
    return json.dumps({"missing": sorted(missing), "imports": imports(project, entry, names)})


def manage(folder, directory, action, arg="", transport=None):
    project, home = Path(folder), Path(directory)
    home.mkdir(exist_ok=True, parents=True)
    state = read_state(home)
    active, roots = state["active"], state["roots"]
    if action == "list":
        return "\n".join(("* " if p.name in active.values() else "  ") + p.name
                         for p in sorted(home.glob("*.whl"))) or "Нет пакетов"
    if action == "freeze":
        return "\n".join(f"{key}=={wheel(value).version}" for key, value in sorted(active.items()))
    local = {}
    if action in ("install", "use"):
        if arg.endswith(".whl"):
            path = ((home if action == "use" else project) / arg).resolve()
            if not path.is_file() or not path.is_relative_to((home if action == "use" else project).resolve()):
                raise ValueError("Файл wheel не найден")
            item = wheel(path.name)
            local[item] = path
            req = requirement(f"{item.name}=={item.version}")
        else:
            req = requirement(arg)
        roots[canonicalize_name(req.name)] = str(req)
    elif action == "migrate":
        legacy = home.parent.parent / "packages"
        for marker in legacy.glob("*/active"):
            item = wheel(marker.read_text())
            source = marker.parent / item.file
            if source.is_file() and source.resolve().is_relative_to(legacy.resolve()):
                local[item] = source
                roots[item.name] = f"{item.name}=={item.version}"
        if not local:
            raise ValueError("Нет общих пакетов предыдущей версии")
    elif action == "remove":
        key = canonicalize_name(arg)
        if key not in roots:
            raise ValueError("Это зависимость проекта или другого пакета")
        del roots[key]
    elif action != "sync":
        raise ValueError(action)
    if action == "sync" or local:
        for path in (project / "wheels").glob("*.whl"):
            if path.resolve().is_relative_to(project.resolve()):
                local.setdefault(wheel(path.name), path)
    declared_reqs = list(declared(project))
    requests = [r for r in declared_reqs + [requirement(v) for v in roots.values()] if enabled(r)]
    provider = Provider(home, active, transport, local)
    try:
        result = Resolver(provider, BaseReporter()).resolve(requests, max_rounds=sys.maxsize)
    except ResolutionImpossible as error:
        missing = ", ".join(sorted({str(c.requirement) for c in error.causes}))
        raise ValueError("Конфликт версий или нет подходящего wheel: " + missing) from error
    state["active"] = {key: value.file for key, value in result.mapping.items()}
    with tempfile.NamedTemporaryFile("w", dir=home, delete=False) as temp:
        json.dump(state, temp)
    os.replace(temp.name, home / "active.json")
    return "Активны: " + (", ".join(sorted(state["active"].values())) or "нет пакетов")
