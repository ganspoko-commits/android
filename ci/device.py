"""Instrumentation smoke test on a fresh Android emulator, using the shipped debug APK."""
import io
import os
import subprocess
import zipfile

app = "dev.ganspoko.base"
project = "files/projects/local/"

def adb(*args, data=None):
    return subprocess.check_output(["adb", *args], input=data, timeout=200)

def shell(cmd):
    return adb("shell", cmd).decode().strip()

def put(name, data):
    received = adb("shell", "-T", f"run-as {app} tee {project}{name}", data=data)
    assert received == data, (name,len(received),len(data))

def exercise(phase):
    result = shell(f"am instrument -w -e phase {phase} {app}.test/dev.base.DeviceTest")
    print(result, flush=True)
    assert "PASS_" + phase in result

try:
    updated = "app/build/outputs/apk/debug/app-debug.apk"
    previous = os.path.join(os.getenv("RUNNER_TEMP","/tmp"), "previous.apk")
    adb("install", "-r", previous if os.path.isfile(previous) else updated)
    # Test the shared-folder workflow with permissions granted by the API 30 test device.
    for capability in ("CAMERA","RECORD_AUDIO","READ_EXTERNAL_STORAGE"):
        shell(f"pm grant {app} android.permission.{capability}")
    shell(f"appops set --uid {app} MANAGE_EXTERNAL_STORAGE allow")
    shell("mkdir -p /sdcard/Documents/BaseCI")
    shell("settings put secure show_ime_with_hard_keyboard 0")
    shell("svc wifi disable; svc data disable")
    adb("install", "-r", "-t", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    shell(f"run-as {app} mkdir -p {project}")
    wheel = io.BytesIO()
    with zipfile.ZipFile(wheel, "w") as archive:
        archive.writestr("demolib.py", "number = 42")
        archive.writestr("demolib-1.0.dist-info/METADATA", "Name: demolib\nVersion: 1.0\n")
    put("demolib-1.0-py3-none-any.whl", wheel.getvalue())
    from model import glb, gltf
    put("shape.glb",glb)
    put("shape.gltf",gltf)
    put("trust.py", b'print("TRUST_" + "OK")')
    put("dialog.py", b"""answer=input('Hero' + 'Name?')
print('Player=' + answer)
""")
    put("loop.py", b"""import time
print("STREAM_" + "STARTED")
while True:
    time.sleep(0.1)
""")
    put("main.py", b"""import base_core, demolib
assert demolib.number == 42
assert base_core.line_count("loop.py") == 5
assert base_core.line("loop.py", 3) == "while True:"
base_core.copy("main.py", "copy.py")
assert base_core.crc32("copy.py") == base_core.crc32("main.py")
print("PYTHON_" + "RUST_OK")
""")
    put("main.js", b"""const m = new WebAssembly.Module(new Uint8Array([0,97,115,109,1,0,0,0]));
import {ResourceManager} from '/__base/resources.js';
(async()=>{
  const rm = new ResourceManager();
  const part = await rm.read('/loop.py',0,6);
  if (new TextDecoder().decode(part)!=='import') throw Error('range');
  let n = 0;
  for await (const chunk of rm.stream('/loop.py')) n+=chunk.length;
  await rm.preload(['/loop.py']);
  if ((await rm.load('/loop.py')).byteLength!==n || !rm.stats().hits) throw Error('cache');
  rm.clear();
  console.log("JS_" + (m instanceof WebAssembly.Module ? "WASM_OK" : "FAIL"));
})().catch(console.error);""")
    module = io.BytesIO()
    with zipfile.ZipFile(module, "w") as archive:
        archive.writestr("root/manifest.json", '{"id":"testmod","entry":"index.html","version":"1","apiVersion":1,"capabilities":[]}')
        archive.writestr("root/index.html", '<!doctype html><script type="module" src="./app.js"></script>')
        archive.writestr("root/app.js", """const n = Number(localStorage.getItem('counter') || 0) + 1;
localStorage.setItem('counter', n);
console.log('MODULE_OPEN_' + n);""")
    put("module.zip",module.getvalue())
    exercise("install")
    shell(f"am force-stop {app}")
    adb("install", "-r", updated)
    zip_data = io.BytesIO()
    with zipfile.ZipFile(zip_data, "w") as archive:
        archive.writestr("demo/src/main.py", "from nestedlib import result\nprint(result)")
        archive.writestr("demo/requirements.txt", "nestedlib>=1,<2")
        for name, code, deps in [
            ("nestedlib", "from leafdep import result", "Requires-Dist: leafdep~=1.0"),
            ("leafdep", "result='NESTED_SYNC_OK'", "")
        ]:
            pkg = io.BytesIO()
            with zipfile.ZipFile(pkg, "w") as whl:
                whl.writestr(name + ".py", code)
                whl.writestr(name + "-1.0.dist-info/METADATA", f"Name: {name}\nVersion: 1.0\n{deps}")
            archive.writestr(f"demo/wheels/{name}-1.0-py3-none-any.whl", pkg.getvalue())
    put("demo.zip", zip_data.getvalue())
    with open("ci/physics.js", "rb") as physics:
        put("physics.js", physics.read())
    from pathlib import Path
    example = io.BytesIO()
    with zipfile.ZipFile(example, "w") as archive:
        for path in Path("examples/bridge").rglob("*"):
            if path.is_file():
                archive.write(path, path.relative_to("examples/bridge"))
    put("bridge.zip", example.getvalue())
    shell("settings put secure show_ime_with_hard_keyboard 1")
    exercise("input")
    shell(f"am force-stop {app}")
    shell("settings put secure show_ime_with_hard_keyboard 0")
    exercise("run")
    shell(f"am force-stop {app}")
    exercise("export")
    import tempfile
    import time
    with tempfile.TemporaryDirectory() as tmp:
        for version in (1, 2):
            apk = Path(tmp) / f"game{version}.apk"
            apk.write_bytes(adb("exec-out", "run-as", app, "cat", f"files/export{version}.apk"))
            with zipfile.ZipFile(apk) as game:
                assert game.testzip() is None
        adb("uninstall", app)
        assert not shell(f"pm list packages {app}").splitlines().count(f"package:{app}")
        for version in (1, 2):
            adb("install", "-r", str(Path(tmp) / f"game{version}.apk"))
            shell("am start -W -n game.test.standalone/dev.base.player.Player")
            marker = f"GAME_WASM_{version}_{version}"
            for _ in range(6):
                time.sleep(1)
                ui = shell("uiautomator dump /sdcard/game.xml && cat /sdcard/game.xml")
                if marker in ui:
                    break
            assert marker in ui, ui[:1500]
            print("PASS_" + marker, flush=True)
            shell("input keyevent KEYCODE_HOME")
            time.sleep(3)
except Exception:
    print(shell("logcat -d -t 350 AndroidRuntime:E python.stderr:E chromium:E '*:S'"))
    raise
