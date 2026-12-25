package com.changan.carctrl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 长安车控 · 个人版
 * WebView 仅作为渲染引擎承载固定式 App 外壳：
 *  - 所有 /api/* 请求拦截到原生 ApiBridge（绕过 CORS + 完成 RSA 加密）
 *  - 提供 WebChromeClient 原生对话框兜底（原缺失导致 confirm()/prompt() 静默返回 false/null）
 *  - 禁用缩放/滚动条/长按/回弹，固定视口，贴近原生 App 行为
 */
public class MainActivity extends Activity {
    private static final String TAG = "MainActivity";
    private WebView web;
    private ApiBridge bridge;

    private static final String FAKE_HOST = "app.local";

    /** 是否跟随系统深色模式 */
    private boolean isNight() {
        int m = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return m == Configuration.UI_MODE_NIGHT_YES;
    }

    /** 状态栏 / 导航栏 / WebView 背景随系统明暗模式切换 */
    private void applySystemBars() {
        boolean night = isNight();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // 状态栏透明，让页面顶部的渐变延伸到状态栏区域；内容不顶到状态栏由 CSS 的 safe-t 处理
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.parseColor(night ? "#0B0E14" : "#FFFFFF"));
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!night) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
        if (web != null) web.setBackgroundColor(Color.parseColor(night ? "#0B0E14" : "#F2F4F8"));
        injectTheme();
    }

    /** 获取状态栏高度（px），用于让页面渐变精确覆盖状态栏区域 */
    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    /** 按当前系统明暗配置，给文档根节点注入 data-theme，驱动 CSS 主题即时切换 */
    private void injectTheme() {
        if (web == null) return;
        final String theme = isNight() ? "dark" : "light";
        // WebView 中 env(safe-area-inset-top) 不可靠，用原生实测状态栏高度换算成 CSS px 注入
        final float density = getResources().getDisplayMetrics().density;
        final float sbPx = statusBarHeight() / density;
        web.evaluateJavascript(
            "if(document.documentElement){var e=document.documentElement;" +
            "e.setAttribute('data-theme','" + theme + "');" +
            "e.style.setProperty('--sb-h','" + String.format(java.util.Locale.US, "%.2f", sbPx) + "px');}true", null);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applySystemBars();
        requestBlePermissionsIfNeeded();
        // 若「近车自动解锁」开关为开启状态，前台服务随进程启动恢复定时检测
        try {
            android.content.SharedPreferences vkeyPrefs = getSharedPreferences("dk_vkey", MODE_PRIVATE);
            if (vkeyPrefs.getBoolean(com.changan.carctrl.ble.NearUnlockService.PREF_ENABLED, false)
                    || vkeyPrefs.getBoolean(com.changan.carctrl.ble.NearUnlockService.PREF_AUTO_LOCK, false)) {
                com.changan.carctrl.ble.NearUnlockService.start(this);
            }
        } catch (Throwable ignored) {
        }
        // 【临时·4.9.61】CCC 车主钥匙激活探测：先 activate-key，再重跑 provision
        // am start -n com.changan.carctrl/.MainActivity --ez activateProbe true
        // 【临时·4.9.62】导入外部 CHANVK1 钥匙材料（默认 /sdcard/Download/chanvk1.txt）
        // am start -n com.changan.carctrl/.MainActivity --ez importVk true [--es path /sdcard/.../x.txt]
        if (getIntent().hasExtra("importVk")) {
            new Thread(() -> {
                try {
                    String path = getIntent().getStringExtra("path");
                    if (path == null || path.isEmpty()) path = "/sdcard/Download/chanvk1.txt";
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(new java.io.FileInputStream(path), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String ln;
                    while ((ln = br.readLine()) != null) sb.append(ln);
                    br.close();
                    com.changan.carctrl.key.DigitalKeyRepository repo =
                            new com.changan.carctrl.key.DigitalKeyRepository(MainActivity.this);
                    com.changan.carctrl.key.DigitalKeyMaterial old = repo.get();
                    Log.i("CarCtrlAct", "【导入】旧钥匙 sn=" + (old == null ? "无" : old.serialNumber)
                            + " kr=" + (old == null ? -1 : old.krIndex));
                    com.changan.carctrl.key.DigitalKeyMaterial m =
                            repo.importKey(sb.toString(), "manual-import", 0L, 0L);
                    Log.i("CarCtrlAct", "【导入】成功 sn=" + m.serialNumber + " krIndex=" + m.krIndex
                            + " cywall=" + m.cyWallId + " certLen=" + m.certificate.length());
                } catch (Throwable t) {
                    Log.e("CarCtrlAct", "【导入】失败", t);
                }
            }).start();
        }
        if (getIntent().hasExtra("activateProbe")) {
            new Thread(() -> {
                try {
                    com.changan.carctrl.ble.v2.V2KeyProvisioner p =
                            new com.changan.carctrl.ble.v2.V2KeyProvisioner(MainActivity.this);
                    Log.i("CarCtrlAct", "【激活】activate-key → " + p.cccActivate().toString());
                } catch (Throwable t) {
                    Log.e("CarCtrlAct", "【激活】activate-key 失败", t);
                }
                try {
                    com.changan.carctrl.ble.v2.V2KeyProvisioner p =
                            new com.changan.carctrl.ble.v2.V2KeyProvisioner(MainActivity.this);
                    Log.i("CarCtrlAct", "【激活】provision → " + p.provision().toString());
                } catch (Throwable t) {
                    Log.e("CarCtrlAct", "【激活】provision 失败", t);
                }
            }).start();
        }
        bridge = new ApiBridge(this);
        // 调试模式（默认关闭）：关闭时忽略一切 adb/第三方可触发的诊断入口，
        // 只有用户在「蓝牙钥匙 → 高级选项 → 调试模式」手动打开后才生效。
        final boolean debugMode = getSharedPreferences("carctrl", MODE_PRIVATE).getBoolean("debug_mode", false);
        if (!debugMode && (getIntent().hasExtra("bleSelfTest") || getIntent().hasExtra("bleScanOnce")
                || getIntent().hasExtra("carCheck") || getIntent().hasExtra("carDump")
                || getIntent().hasExtra("bleDiag") || getIntent().hasExtra("blePrepare"))) {
            Log.i("CarCtrlDiag", "调试模式未开启，忽略诊断入口（可在 App 内「高级选项 → 调试模式」打开）");
        }
        // 诊断入口：am start -n com.changan.carctrl/.MainActivity --ez bleSelfTest true
        if (debugMode && getIntent().hasExtra("bleSelfTest")) {
            try {
                Log.i("CarCtrlSelf", BleBridge.selfTest(this).toString());
                Log.i("CarCtrlSelf", BleBridge.status(this).toString());
                if (getIntent().hasExtra("blePrepare")) {
                    new Thread(() -> {
                        try {
                            Log.i("CarCtrlSelf", "prepare=" + BleBridge.prepare(MainActivity.this).toString());
                        } catch (Throwable t) {
                            Log.e("CarCtrlSelf", "prepare failed", t);
                        }
                    }).start();
                }
            } catch (Throwable t) {
                Log.e("CarCtrlSelf", "selfTest failed", t);
            }
        }
        // 蓝牙扫描诊断入口：am start -n com.changan.carctrl/.MainActivity --ez bleScanOnce true
        // 仅扫描并打印附近 BLE 设备与车机匹配结果，不下发任何控车指令
        if (debugMode && getIntent().hasExtra("bleScanOnce")) {
            new Thread(() -> {
                try {
                    java.util.List<com.changan.carctrl.ble.BleScanner.Hit> hits =
                            com.changan.carctrl.ble.BleScanner.discoverVehicles(MainActivity.this, 2500L,
                                    s -> Log.i("CarCtrlScan", s));
                    StringBuilder sb = new StringBuilder();
                    for (com.changan.carctrl.ble.BleScanner.Hit h : hits) {
                        sb.append(h.address).append('(').append(h.name == null ? "-" : h.name)
                          .append(" rssi=").append(h.rssi).append(" n=").append(h.samples).append(") ");
                    }
                    com.changan.carctrl.ble.BleScanner.Hit pick =
                            com.changan.carctrl.ble.BleScanner.pickVehicle(MainActivity.this, hits);
                    Log.i("CarCtrlScan", "total=" + hits.size() + " list=" + sb
                            + " pick=" + (pick == null ? "null" : pick.address)
                            + " savedMac=" + com.changan.carctrl.ble.BleScanner.knownMac(MainActivity.this));
                } catch (Throwable t) {
                    Log.e("CarCtrlScan", "scan failed", t);
                }
            }, "car-ble-scan").start();
        }
        // 车况判定只读诊断：am start -n com.changan.carctrl/.MainActivity --ez carCheck true
        // 打印 CarState 关键字段与发动机判定结果（不下发任何控车指令、不修改任何状态）
        if (debugMode && getIntent().hasExtra("carCheck")) {
            new Thread(() -> {
                try {
                    String raw = new ApiBridge(MainActivity.this, 8000)
                            .dispatch("status", new org.json.JSONObject());
                    org.json.JSONObject car = new org.json.JSONObject(raw == null ? "{}" : raw)
                            .optJSONObject("carStatus");
                    Log.i("CarCtrlCarCheck", "engineState=" + CarState.engineState(car)
                            + " (" + CarState.engineLabel(car) + ") " + CarState.brief(car));
                } catch (Throwable t) {
                    Log.e("CarCtrlCarCheck", "carCheck failed", t);
                }
            }, "car-status-check").start();
        }
        // 云端车辆档案字段诊断：打印 cars JSON 中疑似蓝牙 MAC 的字段
        if (debugMode && getIntent().hasExtra("carDump")) {
            new Thread(() -> {
                try {
                    String fetched = new ApiBridge(MainActivity.this, 12000)
                            .dispatch("cars", new org.json.JSONObject());
                    Log.i("CarCtrlCarDump", "carsApi len=" + (fetched == null ? 0 : fetched.length()));
                    if (fetched != null) {
                        org.json.JSONObject jo = new org.json.JSONObject(fetched);
                        java.util.List<String> found = com.changan.carctrl.ble.BleScanner.importMacsFromJson(MainActivity.this, jo);
                        java.util.Set<String> allKeys = new java.util.LinkedHashSet<>();
                        collectKeys(jo, allKeys);
                        Log.i("CarCtrlCarDump", "ALL_KEYS=" + allKeys + " MACS=" + found);
                    }
                } catch (Throwable t) {
                    Log.i("CarCtrlCarDump", "carsApi failed " + t);
                }
                try {
                String raw = getSharedPreferences("dk_vkey", MODE_PRIVATE).getString("cars", "{}");
                org.json.JSONObject cars = new org.json.JSONObject(raw);
                java.util.List<String> macs = com.changan.carctrl.ble.BleScanner.importMacsFromJson(this, cars);
                StringBuilder keys = new StringBuilder();
                java.util.Iterator<String> it = cars.keys();
                while (it.hasNext()) keys.append(it.next()).append(',');
                Log.i("CarCtrlCarDump", "topKeys=" + keys + " macs=" + macs
                        + " len=" + raw.length());
                // 不再打印原始车档：里面含 VIN/车牌/carId，日志会随厂商日志一起被打包带走
                Log.i("CarCtrlCarDump", "vin/carId 已隐藏（需排查请到 App 内诊断页）");
                } catch (Throwable t) {
                    Log.e("CarCtrlCarDump", "dump failed", t);
                }
            }, "car-dump").start();
        }
        // 蓝牙诊断入口：am start -n com.changan.carctrl/.MainActivity --ez bleDiag true
        if (debugMode && getIntent().hasExtra("bleDiag")) {
            try {
                Log.i("CarCtrlDiag", BleBridge.diag(this).toString());
            } catch (Throwable t) {
                Log.e("CarCtrlDiag", "diag failed", t);
            }
        }
        // 安全：这里曾支持 --es bleTest UnLockDoor / LockDoor、--es acTest、--es bleCloudProvision，
        // 但 MainActivity 是 exported=true，任何本机 App 都能用同样的 intent 直接解锁车辆。
        // v4.9.19 起移除这些外部可触发的调试入口：控车诊断改在 App 内「蓝牙钥匙 → 诊断」或看 logcat（tag BleLink/BleEngine）。

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor(isNight() ? "#0B0E14" : "#F2F4F8"));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setLongClickable(false);
        web.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { return true; }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB) {
            // 性能：不要给 WebView 设置 LAYER_TYPE_HARDWARE。
            // 显式硬件层会把整页渲染进一张离屏纹理，每次滚动/内容变化都要整张重传，
            // 是滑动掉帧的主因；WebView 默认已由 Chromium 走硬件合成，移除即可。
            web.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        setContentView(web);

        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setTextZoom(100);
        ws.setUseWideViewPort(false);
        ws.setLoadWithOverviewMode(false);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUserAgentString("okhttp/4.12.0 Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
        // 让 WebView 的 prefers-color-scheme 跟随系统
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ws.setForceDark(WebSettings.FORCE_DARK_OFF);
        }

        // 关键修复：此前未设置 WebChromeClient，WebView 默认直接吞掉 JS 的 alert/confirm/prompt，
        // 导致所有带二次确认的控车指令点击后毫无反应。这里提供原生对话框兜底，前端同时改用自绘弹层。
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.i(TAG, "console: " + cm.message() + " @" + cm.lineNumber());
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("提示")
                    .setMessage(message)
                    .setPositiveButton("确定", (d, w) -> result.confirm())
                    .setOnCancelListener(d -> result.confirm())
                    .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                    .setMessage(message)
                    .setPositiveButton("确定", (d, w) -> result.confirm())
                    .setNegativeButton("取消", (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                      final JsPromptResult result) {
                final EditText et = new EditText(MainActivity.this);
                et.setSingleLine(true);
                if (defaultValue != null) et.setText(defaultValue);
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle(message)
                    .setView(et)
                    .setPositiveButton("确定", (d, w) -> result.confirm(et.getText().toString()))
                    .setNegativeButton("取消", (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
                return true;
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String path = req.getUrl().getPath();
                if (path == null) path = "/";

                // 外部资源（如远程相册图片 CDN）交给 WebView 正常加载
                String host = req.getUrl().getHost();
                if (host == null || !host.equals(FAKE_HOST)) return null;

                // API 请求 -> 原生处理
                if (path.startsWith("/api/")) {
                    String name = path.substring("/api/".length());
                    // 前端把参数同时编码进 ?p=（WebView 拦截层读不到 POST body）
                    String p = req.getUrl().getQueryParameter("p");
                    JSONObject params = new JSONObject();
                    try { if (p != null && !p.isEmpty()) params = new JSONObject(p); } catch (Exception ignore) {}
                    String result = bridge.dispatch(name, params);
                    return jsonResponse(result);
                }

                // 静态资源 -> assets
                String asset = path.equals("/") ? "index.html" : path.substring(1);
                if (asset.isEmpty()) asset = "index.html";
                try {
                    InputStream in = getAssets().open(asset);
                    return new WebResourceResponse(mimeOf(asset), "UTF-8", in);
                } catch (Exception e) {
                    return new WebResourceResponse("text/plain", "UTF-8",
                        new ByteArrayInputStream("Not found".getBytes(StandardCharsets.UTF_8)));
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 页面加载完成后显式注入当前主题。Android WebView 的 prefers-color-scheme
                // 在系统实时切换 uiMode 时不会重新求值，必须由原生层按当前配置注入。
                injectTheme();
            }
        });

        web.loadUrl("https://" + FAKE_HOST + "/index.html");
    }

    private static WebResourceResponse jsonResponse(String json) {
        return new WebResourceResponse("application/json", "UTF-8",
            new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static String mimeOf(String asset) {
        String lower = asset.toLowerCase();
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".js")) return "application/javascript";
        if (lower.endsWith(".glb")) return "model/gltf-binary";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".css")) return "text/css";
        return "application/octet-stream";
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (web != null) {
                web.evaluateJavascript("(window.__androidBack && window.__androidBack()) ? 1 : 0", value -> {
                    // evaluateJavascript 返回 JSON 编码值（字符串会带引号），这里统一去引号再判等
                    String v = value == null ? "" : value.replace("\"", "").trim();
                    if (!"1".equals(v)) {
                        if (web.canGoBack()) web.goBack();
                        else finish();
                    }
                });
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    /** 蓝牙直连所需运行时权限（Android 12+ 用 BLUETOOTH_SCAN/CONNECT，低版本用定位权限）。 */
    private void requestBlePermissionsIfNeeded() {
        try {
            java.util.List<String> missing = com.changan.carctrl.ble.BlePermissions.missing(this);
            if (!missing.isEmpty() && android.os.Build.VERSION.SDK_INT >= 23) {
                requestPermissions(missing.toArray(new String[0]), 20031);
            }
            // Android 13+ 前台服务/自动解锁状态通知需要通知权限，否则通知栏被静默屏蔽
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 20032);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 20031) {
            applySystemBars();
        }
    }

    /**
     * 申请最高屏幕刷新率（120Hz 机型上避免被系统按 60Hz 档位限帧）。
     * 通过 preferredDisplayModeId 选择当前分辨率下刷新率最高的显示模式；
     * 部分 ROM 会忽略该字段（由系统「应用高刷新率」策略决定），失败时静默忽略。
     */
    private void applyHighRefreshRate(boolean enable) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm == null) return;
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            if (!enable) {
                if (lp.preferredDisplayModeId != 0) { lp.preferredDisplayModeId = 0; getWindow().setAttributes(lp); }
                return;
            }
            android.view.Display display = wm.getDefaultDisplay();
            android.view.Display.Mode cur = display.getMode();
            int curW = cur != null ? cur.getPhysicalWidth() : 0;
            int curH = cur != null ? cur.getPhysicalHeight() : 0;
            int bestId = 0; float bestRate = cur != null ? cur.getRefreshRate() : 0f;
            for (android.view.Display.Mode m : display.getSupportedModes()) {
                // 只在同一分辨率档位内挑最高刷新率，避免分辨率跳变导致布局尺寸改变
                boolean sameRes = (m.getPhysicalWidth() == curW && m.getPhysicalHeight() == curH)
                        || (m.getPhysicalWidth() == curH && m.getPhysicalHeight() == curW);
                if (!sameRes) continue;
                if (m.getRefreshRate() > bestRate + 0.5f) { bestRate = m.getRefreshRate(); bestId = m.getModeId(); }
            }
            if (bestId != 0 && lp.preferredDisplayModeId != bestId) {
                lp.preferredDisplayModeId = bestId;
                getWindow().setAttributes(lp);
                Log.i(TAG, "request high refresh mode id=" + bestId + " rate=" + bestRate);
            }
        } catch (Throwable t) {
            Log.w(TAG, "applyHighRefreshRate failed: " + t);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        applySystemBars();
        applyHighRefreshRate(true);
        // 回到前台时补一次即时近车检测：车在附近可立刻发现并记住 MAC（幂等，不打断在途链路）
        try {
            android.content.SharedPreferences sp = getSharedPreferences("dk_vkey", MODE_PRIVATE);
            if (sp.getBoolean(com.changan.carctrl.ble.NearUnlockService.PREF_ENABLED, false)
                    || sp.getBoolean(com.changan.carctrl.ble.NearUnlockService.PREF_AUTO_LOCK, false)) {
                com.changan.carctrl.ble.NearUnlockService.start(this);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        applyHighRefreshRate(false);
        super.onPause();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 状态栏 / WebView 背景 / data-theme 一次性同步到新的明暗配置
        applySystemBars();
    }

    private static void collectKeys(Object node, java.util.Set<String> out) {
        try {
            if (node instanceof org.json.JSONObject) {
                org.json.JSONObject o = (org.json.JSONObject) node;
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    out.add(k);
                    collectKeys(o.opt(k), out);
                }
            } else if (node instanceof org.json.JSONArray) {
                org.json.JSONArray a = (org.json.JSONArray) node;
                for (int i = 0; i < a.length(); i++) collectKeys(a.opt(i), out);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
