package dev.base;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;

public class DeviceTest extends Instrumentation {
    private String phase;
    private Activity activity;
    private View root;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase = args.getString("phase");
        start();
    }

    private View find(View view, Predicate<View> match) {
        if (match.test(view)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); ++i) {
                View hit = find(group.getChildAt(i), match);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private String text(View v) {
        return v instanceof TextView ? ((TextView) v).getText().toString() : "";
    }

    private void waitUntil(String label, BooleanSupplier done) throws Exception {
        for (int i = 0; i < 240; i++) {
            if (done.getAsBoolean()) return;
            Thread.sleep(125);
        }
        throw new AssertionError("Timeout: " + label);
    }

    private void waitText(String label) throws Exception {
        AtomicReference<View> result = new AtomicReference<>();
        waitUntil(label, () -> {
            runOnMainSync(() -> result.set(find(root, v -> v instanceof android.widget.ProgressBar && v.isShown()) == null ? find(root, v -> text(v).contains(label)) : null));
            return result.get() != null;
        });
        waitForIdleSync();
    }

    private void tap(String label) {
        runOnMainSync(() -> {
            View button = find(root, v -> v instanceof Button && text(v).contains(label));
            button.performClick();
        });
    }

    private void submit(String cmd) {
        runOnMainSync(() -> {
            EditText terminal = (EditText) find(root, v -> "Terminal".contentEquals(
                    String.valueOf(v.getContentDescription())));
            terminal.setText(cmd);
        });
        tap("↵");
    }

    private void command(String cmd) throws Exception {
        submit(cmd);
        waitText("$ " + cmd);
    }

    private void launchPython() throws Exception {
        tap("Пуск");
        confirm("Запустить");
    }

    private void confirm(String choice) throws Exception {
        waitUntil("Python confirmation", () -> {
            AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
            if (window == null) return false;
            for (AccessibilityNodeInfo node : window.findAccessibilityNodeInfosByText(choice)) {
                if (node.isClickable()) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            return false;
        });
    }

    private void clickResult(String title) throws Exception {
        android.graphics.Rect rect = new android.graphics.Rect();
        waitUntil(title, () -> {
            AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
            if (window == null) return false;
            for (AccessibilityNodeInfo node : window.findAccessibilityNodeInfosByText(title)) {
                if (!node.isVisibleToUser()) continue;
                node.getBoundsInScreen(rect);
                if (!rect.isEmpty()) return true;
            }
            return false;
        });
        Thread.sleep(350);
        touch(rect);
    }

    private void touch(android.graphics.Rect rect) {
        long now = android.os.SystemClock.uptimeMillis();
        for (int action : new int[]{0,1}) {
            android.view.MotionEvent event = android.view.MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),
                    action,rect.centerX(),rect.centerY(),0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            sendPointerSync(event);
            event.recycle();
        }
        waitForIdleSync();
    }

    private void inputTest(String name, String pasteButton, String clipboard, String expected) throws Exception {
        AtomicReference<EditText> ref = new AtomicReference<>();
        android.graphics.Rect bounds = new android.graphics.Rect();
        runOnMainSync(() -> {
            EditText field = (EditText) find(root, v -> name.equals(v.getContentDescription()));
            ref.set(field);
            field.getGlobalVisibleRect(bounds);
        });
        if (bounds.isEmpty()) throw new AssertionError(name + " is not visible");
        touch(bounds);
        EditText field = ref.get();
        AtomicReference<Boolean> visible = new AtomicReference<>(false);
        waitUntil(name + " keyboard", () -> {
            runOnMainSync(() -> visible.set(field.hasFocus() &&
                root.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime())));
            return visible.get();
        });
        sendStringSync("a");
        // Exercise the log layout and autoscroll between keystrokes.
        runOnMainSync(() -> {
            TextView log = (TextView) find(root, v -> "Output".equals(v.getContentDescription()));
            for (int i=0;i<15;i++) log.append("message\n");
        });
        Thread.sleep(400);
        sendStringSync("bc");
        AtomicReference<String> result = new AtomicReference<>();
        runOnMainSync(() -> result.set(field.hasFocus() ? text(field) : "focus lost"));
        if (!"abc".equals(result.get())) throw new AssertionError(name + " input " + result.get());
        runOnMainSync(() -> {
            android.view.inputmethod.InputConnection input =
                field.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
            input.setComposingText("при",1);
            input.commitText("привет",1);
            result.set(text(field));
        });
        if (!"abcпривет".equals(result.get())) throw new AssertionError(name + " IME " + result.get());
        runOnMainSync(() -> {
            field.setSelection(1,3);
            activity.getSystemService(android.content.ClipboardManager.class)
                .setPrimaryClip(android.content.ClipData.newPlainText("test","XYZ"));
            field.onTextContextMenuItem(android.R.id.paste);
            result.set(text(field));
        });
        if (!"aXYZпривет".equals(result.get())) throw new AssertionError(name + " paste " + result.get());
        runOnMainSync(() -> {
            field.selectAll();
            activity.getSystemService(android.content.ClipboardManager.class)
                .setPrimaryClip(android.content.ClipData.newPlainText("test",clipboard));
        });
        tap(pasteButton);
        waitForIdleSync();
        runOnMainSync(() -> result.set(text(field)));
        if (!expected.equals(result.get())) throw new AssertionError(name + " button " + result.get());
    }

    private void nativePixels() throws Exception {
        AtomicReference<Boolean> colored = new AtomicReference<>(false);
        waitUntil("wgpu shaded pixels", () -> {
            runOnMainSync(() -> {
                android.view.TextureView surface = (android.view.TextureView) find(root,
                        v -> "Native GPU".equals(v.getContentDescription()));
                if (surface == null || !surface.isAvailable()) return;
                android.graphics.Bitmap image = surface.getBitmap(80, 80);
                if (image == null) return;
                int count = 0;
                for (int y=0;y<80;y++) for (int x=0;x<80;x++) {
                    int color = image.getPixel(x,y);
                    if (android.graphics.Color.blue(color)>100 && android.graphics.Color.green(color)>60) count++;
                }
                image.recycle();
                colored.set(count>30);
            });
            return colored.get();
        });
    }

    private void test() throws Exception {
        File files = getTargetContext().getFilesDir();
        if ("export".equals(phase)) {
            File site = new File(files,"site");
            site.mkdirs();
            for (int version = 1; version <= 2; version++) {
                String entry = version == 1 ? "main.js" : "index.html";
                String script = "import {value} from './lib.mjs'; " +
                    "import {ResourceManager} from '/__base/resources.js'; " +
                    "(async()=>{const r=new ResourceManager(); " +
                    "if(new TextDecoder().decode(await r.read('/lib.mjs',7,5))!=='const') throw Error('slice'); " +
                    "let size=0; for await(const part of r.stream('/lib.mjs')) size+=part.byteLength; " +
                    "if(size!==(await r.load('/lib.mjs')).byteLength) throw Error('stream'); " +
                    "const n = Number(localStorage.getItem('count') || 0) + 1;" +
                    "localStorage.setItem('count',String(n));" +
                    "document.body.textContent='GAME_'+value+'_" + version + "_'+n;})();";
                java.nio.file.Files.write(new File(site,"main.js").toPath(),script.getBytes("UTF-8"));
                java.nio.file.Files.write(new File(site,"index.html").toPath(),
                    "<html><body><script type=module src=main.js></script></body></html>".getBytes("UTF-8"));
                java.nio.file.Files.write(new File(site,"lib.mjs").toPath(),
                    "export const value=new WebAssembly.Module(new Uint8Array([0,97,115,109,1,0,0,0]))?'WASM':'FAIL';".getBytes("UTF-8"));
                GameSpec spec = new GameSpec("Проверка игры","game.test.standalone",version,entry);
                GameSigner.INSTANCE.build(getTargetContext(),site,spec,GamePackageKt.gameFiles(site,spec),
                    new File(files,"export"+version+".apk"));
            }
            return;
        }
        Intent launch = new Intent().setClassName(getTargetContext(), "dev.base.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity = startActivitySync(launch);
        runOnMainSync(() -> root = activity.getWindow().getDecorView());
        waitText("[local]");
        waitText("Редактор");
        if ("input".equals(phase)) {
            tap("ТТХ для ИИ");
            waitUntil("AI profile copied", () -> {
                AtomicReference<String> copied = new AtomicReference<>("");
                runOnMainSync(() -> {
                    android.content.ClipData clip = activity.getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
                    if (clip != null) copied.set(clip.getItemAt(0).getText().toString());
                });
                return copied.get().contains("ResourceManager") && copied.get().contains("deps sync --offline");
            });
            confirm("Закрыть");
            waitForIdleSync();
        }
        tap("Редактор");
        waitForIdleSync();
        if ("input".equals(phase)) {
            command("new typing");
            waitText("[typing]");
            waitForIdleSync();
            String snippet = "const title = 'Привет';\nconsole.log(title);";
            inputTest("Code","Вставить",snippet,snippet);
            inputTest("Terminal","Вст.","open\nmain.js","open main.js");
            tap("Сохранить");
            waitText("✓ main.js");
            runOnMainSync(() -> activity.getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(root.getWindowToken(),0));
            String payload = new String(new char[50000]).replace('\0','Ж') + "END";
            String packet = new org.json.JSONObject().put("file","pasted.txt").put("create",payload).toString();
            runOnMainSync(() -> activity.getSystemService(android.content.ClipboardManager.class)
                .setPrimaryClip(android.content.ClipData.newPlainText("JSON",packet)));
            tap("Правки JSON");
            confirm("Вставить");
            confirm("Проверить");
            confirm("Далее");
            confirm("Применить");
            File pasted = new File(files,"projects/typing/pasted.txt");
            waitUntil("full clipboard patch", pasted::isFile);
            if (!payload.equals(new String(java.nio.file.Files.readAllBytes(pasted.toPath()),"UTF-8")))
                throw new AssertionError("Truncated paste");
            waitText("[typing]");
            File packetFile = new File(files,"packet.json");
            String whole = new String(new char[600000]).replace('\0','Ф') + "LAST";
            java.nio.file.Files.write(packetFile.toPath(),new org.json.JSONObject().put("file","from-file.txt")
                .put("create",whole).toString().getBytes("UTF-8"));
            android.content.IntentFilter filter = new android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            filter.addDataType("*/*");
            ActivityMonitor picker = addMonitor(filter, new ActivityResult(Activity.RESULT_OK,
                new Intent().setData(android.net.Uri.fromFile(packetFile))),true);
            try {
                tap("Правки JSON");
                confirm("Из файла");
                confirm("Применить");
                File imported = new File(files,"projects/typing/from-file.txt");
                waitUntil("full file patch", imported::isFile);
                if (!whole.equals(new String(java.nio.file.Files.readAllBytes(imported.toPath()),"UTF-8")))
                    throw new AssertionError("Truncated file");
                waitText("[typing]");
            } finally { removeMonitor(picker); }
            command("folder Documents/BaseCI");
            confirm("Открыть");
            waitText("[BaseCI]");
            command("open shared.js");
            waitText("shared.js");
            runOnMainSync(() -> {
                EditText code = (EditText) find(root, v -> "Code".equals(v.getContentDescription()));
                code.setText("console.log('Shared_'+ 'OK')");
            });
            command("save");
            waitText("✓ shared.js");
            File shared = new File(android.os.Environment.getExternalStorageDirectory(),"Documents/BaseCI/shared.js");
            if (!shared.isFile()) throw new AssertionError("Missing public file");
            command("run shared.js");
            waitText("Shared_OK");
            runOnMainSync(activity::onBackPressed);
            command("use local");
            waitUntil("restored local", () -> "local".equals(activity.getSharedPreferences(
                "session",0).getString("project","")));
            return;
        }
        if ("install".equals(phase)) {
            command("pkg install demolib-1.0-py3-none-any.whl");
            waitUntil("wheel", () -> new File(files, "environments/local/active.json").isFile());
            command("module install module.zip");
            waitText("module run testmod · 1");
            command("module run testmod");
            waitText("MODULE_OPEN_1");
            // finish() terminates the instrumented process. Keep WebView alive for
            // Chromium's deferred localStorage commit before replacing the APK.
            Thread.sleep(8000);
            runOnMainSync(activity::onBackPressed);
            waitForIdleSync();
            return;
        }
        command("module list");
        waitText("testmod · 1 · 1");
        command("module play testmod");
        waitText("MODULE_OPEN_2");
        runOnMainSync(activity::onBackPressed);
        runOnMainSync(activity::onBackPressed);
        command("memory");
        waitText("Процесс Base (PSS)");
        command("memory on");
        waitText("Base PSS ");
        command("memory off");
        command("disk");
        waitText("ошибок доступа 0");
        command("lines loop.py");
        waitText("Индекс создан · Строк: 5");
        command("line 3 loop.py");
        waitText("Кеш · while True:");
        command("cache clear");
        waitText("Кеш индексов очищен");
        command("open loop.py");
        waitText("time.sleep(0.1)");
        waitUntil("Python syntax highlighting", () -> {
            AtomicReference<Boolean> colored = new AtomicReference<>(false);
            runOnMainSync(() -> {
                EditText code = (EditText) find(root, v -> "Code".equals(v.getContentDescription()));
                colored.set(code.getText().getSpans(0,code.length(),android.text.style.ForegroundColorSpan.class).length > 0);
            });
            return colored.get();
        });
        command("find sleep");
        AtomicReference<String> selection = new AtomicReference<>();
        runOnMainSync(() -> {
            EditText code = (EditText) find(root, v -> "Code".equals(v.getContentDescription()));
            selection.set(text(code).substring(code.getSelectionStart(),code.getSelectionEnd()));
        });
        if (!"sleep".equals(selection.get())) throw new AssertionError("Search: " + selection.get());
        command("open trust.py");
        waitText("TRUST_");
        runOnMainSync(() -> find(root, v -> "tab:loop.py".equals(v.getContentDescription())).performClick());
        waitText("time.sleep(0.1)");
        launchPython();
        waitText("STREAM_STARTED");
        tap("Стоп");
        waitText("Python остановлен");
        command("open main.py");
        waitText("import base_core, demolib");
        launchPython();
        waitText("Python завершён");
        waitText("▶ Пуск");
        waitText("PYTHON_RUST_OK");
        command("open trust.py");
        waitText("TRUST_");
        tap("Пуск");
        confirm("На сеанс");
        waitText("TRUST_OK");
        waitText("▶ Пуск");
        runOnMainSync(() -> {
            EditText terminal = (EditText) find(root, v -> "Terminal".equals(v.getContentDescription()));
            terminal.setText("clear");
        });
        tap("↵");
        tap("Пуск");
        waitText("TRUST_OK");
        waitText("▶ Пуск");
        new File(files, "projects/local/changed.py").createNewFile();
        tap("Пуск");
        confirm("Отмена");
        waitText("Проект или пакеты изменились");
        command("open main.js");
        waitText("new WebAssembly.Module");
        tap("Пуск");
        waitText("JS_WASM_OK");
        runOnMainSync(activity::onBackPressed);
        command("js install rapier2d");
        waitText("✓ rapier2d@0.19.3");
        command("js install rapier3d");
        waitText("✓ rapier3d@0.19.3");
        command("run physics.js");
        waitText("RAPIER_CONTACT_OK");
        runOnMainSync(activity::onBackPressed);
        command("grep time.sleep");
        clickResult("loop.py:4");
        waitText("time.sleep(0.1)");
        runOnMainSync(() -> {
            EditText code = (EditText) find(root, v -> "Code".equals(v.getContentDescription()));
            selection.set(text(code).substring(code.getSelectionStart(),code.getSelectionEnd()));
        });
        if (!"time.sleep".equals(selection.get())) throw new AssertionError("Project search: " + selection.get());
        command("unzip demo.zip");
        waitText("from nestedlib import result");
        command("start");
        confirm("Офлайн");
        confirm("Запустить");
        waitText("NESTED_SYNC_OK");
        waitText("▶ Пуск");
        command("pkg freeze");
        waitText("leafdep==1.0");
        command("mkdir assets");
        command("ls");
        waitText("assets/");
        command("use local");
        command("open dialog.py");
        waitText("answer=input");
        launchPython();
        waitText("HeroName?");
        runOnMainSync(() -> {
            EditText field = (EditText) find(root, v -> "Terminal".equals(v.getContentDescription()));
            field.setText("Nova");
        });
        tap("↵");
        waitText("Player=Nova");
        waitText("▶ Пуск");
        command("unzip bridge.zip");
        waitText("Подключение Python");
        tap("Пуск");
        confirm("Офлайн");
        confirm("Подключить");
        waitText("BRIDGE_OK 177318f5");
        tap("Стоп");
        waitText("▶ Пуск");
        command("deps check");
        waitText("✓ math@1.0");
        command("use local");
        command("gpu");
        waitText("GPU_CHECK");
        AtomicReference<View> unsupported = new AtomicReference<>();
        runOnMainSync(() -> unsupported.set(find(root, v -> text(v).contains("WebGL 2 недоступен"))));
        boolean gpu = unsupported.get() == null;
        if (gpu) waitText("WEBGL_DRAW");
        for (String file : new String[]{"shape.glb", "shape.gltf"}) {
            runOnMainSync(activity::onBackPressed);
            runOnMainSync(activity::onBackPressed);
            runOnMainSync(() -> {
                EditText terminal = (EditText) find(root, v -> "Terminal".equals(v.getContentDescription()));
                terminal.setText("clear");
            });
            tap("↵");
            command("model " + file);
            waitText("GLTF_PARSED " + file);
            if (gpu) waitText("WEBGL_DRAW 1");
        }
        runOnMainSync(activity::onBackPressed);
        runOnMainSync(activity::onBackPressed);
        command("webgl workspace");
        waitText("new T.BoxGeometry");
        tap("Пуск");
        waitText(gpu ? "THREE_READY" : "WebGL 2 недоступен");
        if (gpu) phase += "_WEBGL2";
        else phase += "_NO_WEBGL2";
        runOnMainSync(activity::onBackPressed);
        command("wgpu nativeScene");
        waitText("fn turn(");
        tap("Пуск");
        waitText("wgpu ✓");
        nativePixels();
        runOnMainSync(activity::onBackPressed);
        command("backend gles");
        tap("Пуск");
        waitText("wgpu ✓ OpenGL ES");
        nativePixels();
        AtomicReference<Integer> before = new AtomicReference<>();
        runOnMainSync(() -> before.set(find(root, v -> "Native GPU".equals(v.getContentDescription())).getHeight()));
        submit("fullscreen");
        waitUntil("full screen changed native surface size", () -> {
            AtomicReference<Boolean> larger = new AtomicReference<>(false);
            runOnMainSync(() -> {
                View nativeView = find(root, v -> "Native GPU".equals(v.getContentDescription()));
                larger.set(nativeView != null && nativeView.getHeight() > before.get());
            });
            return larger.get();
        });
        nativePixels();
        runOnMainSync(activity::onBackPressed);
        runOnMainSync(activity::onBackPressed);
        runOnMainSync(() -> {
            EditText code = (EditText) find(root, v -> "Code".equals(v.getContentDescription()));
            code.setText("invalid shader");
        });
        tap("Пуск");
        waitText("[ERROR] main.wgsl:");
        command("backend auto");
        phase += "_WGPU";
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            test();
            report.putString("result", "PASS_" + phase);
            finish(Activity.RESULT_OK, report);
        } catch (Throwable ex) {
            StringBuilder output = new StringBuilder(android.util.Log.getStackTraceString(ex));
            if (root != null) runOnMainSync(() -> find(root, v -> {
                if (!text(v).isEmpty()) output.append("\n").append(text(v));
                return false;
            }));
            report.putString("failure", output.toString());
            finish(Activity.RESULT_CANCELED, report);
        }
    }
}
