"""Black-box smoke test on a fresh Android emulator, using the shipped debug APK."""
import io
import re
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

app = "dev.ganspoko.base"
project = "files/projects/local/"

def adb(*args, data=None):
    return subprocess.check_output(["adb", *args], input=data, timeout=60)

def shell(cmd):
    return adb("shell", cmd).decode().strip()

def put(name, data):
    received = adb("shell", "-T", f"run-as {app} tee {project}{name}", data=data)
    assert received == data, (name,len(received),len(data))

def wait_for(label, field=False):
    for _ in range(14):
        shell("uiautomator dump /sdcard/base.xml")
        tree = ET.fromstring(adb("exec-out", "cat", "/sdcard/base.xml"))
        texts = []
        for node in tree.iter("node"):
            text = node.get("text", "")
            texts.append(text)
            if (field and node.get("class") == "android.widget.EditText" and node.get("content-desc") == "Terminal") or (
                not field and label.casefold() in text.casefold()
            ):
                return node
        time.sleep(0.5)
    raise AssertionError((label, texts))

def tap(label, field=False):
    node = wait_for(label, field)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    shell(f"input tap {(x1+x2)//2} {(y1+y2)//2}")

def command(text):
    tap("shell", True)
    shell("input text " + text.replace(" ", "%s"))
    field = wait_for("shell", True)
    print("entered", field.get("text"), flush=True)
    assert field.get("text") == text
    tap("↵")
    time.sleep(1)
    if "mInputShown=true" in shell("dumpsys input_method"):
        shell("input keyevent BACK")

def launch():
    shell(f"am start -W -n {app}/dev.base.MainActivity")
    wait_for("local]")

try:
    adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
    shell("settings put secure show_ime_with_hard_keyboard 0")
    shell("svc wifi disable; svc data disable")
    launch()
    wheel = io.BytesIO()
    with zipfile.ZipFile(wheel, "w") as archive:
        archive.writestr("demolib.py", "number = 42")
        archive.writestr("demolib-1.0.dist-info/METADATA", "Name: demolib\nVersion: 1.0\n")
    put("demolib-1.0-py3-none-any.whl", wheel.getvalue())
    put("main.py", b"""import base_core, demolib
assert demolib.number == 42
base_core.copy("main.py", "copy.py")
assert base_core.crc32("copy.py") == base_core.crc32("main.py")
print("PYTHON_RUST_OK")
""")
    put("main.js", b"""const m = new WebAssembly.Module(new Uint8Array([0,97,115,109,1,0,0,0]));
console.log("JS_" + (m instanceof WebAssembly.Module ? "WASM_OK" : "FAIL"));""")
    command("pkg install demolib-1.0-py3-none-any.whl")
    wait_for("demolib-1.0-py3-none-any.whl")
    assert shell(f"run-as {app} cat files/packages/demolib/active") == "demolib-1.0-py3-none-any.whl"
    shell(f"am force-stop {app}")
    launch()
    command("open main.py")
    tap("Пуск")
    tap("Запустить")
    wait_for("Python завершён")
    result = shell(f"run-as {app} cat files/cache/python.log")
    assert result == "PYTHON_RUST_OK", result
    print(result, flush=True)
    command("open main.js")
    tap("Пуск")
    wait_for("JS_WASM_OK")
    print("JS_WASM_OK", flush=True)
    zip_data = io.BytesIO()
    with zipfile.ZipFile(zip_data, "w") as archive:
        archive.writestr("demo/main.py", "print(123456)")
    put("demo.zip", zip_data.getvalue())
    command("unzip demo.zip")
    wait_for("print(123456)")
    print("ZIP_OK", flush=True)
except Exception:
    shell("uiautomator dump /sdcard/base.xml")
    for node in ET.fromstring(adb("exec-out", "cat", "/sdcard/base.xml")).iter("node"):
        if node.get("text"):
            print("UI", node.get("text"))
    print(shell(f"run-as {app} ls -lR files/projects"))
    print(shell("logcat -d -t 350 AndroidRuntime:E python.stderr:E chromium:E '*:S'"))
    raise
