package com.frank.spmspda;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * SPMS PDA 薄壳：全屏 WebView 加载现有 PDA 网页，原生层只负责保活 / 日志 / 配置。
 * 网页业务逻辑（mobile.js）完全不变；HID 扫码仍由网页自己接收。
 */
public class MainActivity extends Activity {
    private static final String TAG = "SPMS-PDA";
    private static final String PREFS = "spms_pda_prefs";
    private static final String KEY_URL = "server_url";
    private static final String DEFAULT_URL = "http://192.168.1.100:8765/";

    private WebView web;
    private SharedPreferences prefs;
    private File logFile;
    private final SimpleDateFormat tsFmt = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        logFile = new File(getExternalFilesDir(null), "spms-pda.log");
        // 屏幕常亮：从源头避开熄屏后的 WebView 后台节流
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        web = findViewById(R.id.webView);
        configWebView();

        askNotificationPermission();
        startKeepAlive();
        loadUrl();

        Button menu = findViewById(R.id.menuBtn);
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMenu(); }
        });

        appendLog("APP", "started; log=" + logFile.getAbsolutePath());
    }

    private void configWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setUserAgentString(s.getUserAgentString() + " SpmsPdaApp/1.0");
        WebView.setWebContentsDebuggingEnabled(true);

        web.addJavascriptInterface(new JsBridge(), "SpmsBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                super.onPageFinished(v, url);
                appendLog("PAGE", "loaded " + url);
                injectLogger();
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                appendLog("PAGE-ERR", r.getUrl() + " : " + e.getDescription());
            }

            @Override
            public void onReceivedError(WebView v, int code, String desc, String failingUrl) {
                appendLog("PAGE-ERR", failingUrl + " : " + desc);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsConfirm(WebView v, String url, String msg, final JsResult r) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("SPMS PDA")
                        .setMessage(msg)
                        .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { r.confirm(); }
                        })
                        .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { r.cancel(); }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override public void onCancel(DialogInterface d) { r.cancel(); }
                        })
                        .show();
                return true;
            }

            @Override
            public boolean onJsAlert(WebView v, String url, String msg, final JsResult r) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("SPMS PDA")
                        .setMessage(msg)
                        .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { r.confirm(); }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override public void onCancel(DialogInterface d) { r.confirm(); }
                        })
                        .show();
                return true;
            }
        });
        web.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP && web.canGoBack()) {
                    web.goBack();
                    return true;
                }
                return false;
            }
        });
    }

    /** 页面加载完后注入日志钩子：可见性 / fetch 成败 / JS 错误都写本地日志。 */
    private void injectLogger() {
        final String js = "(function(){"
                + "if(window.__spmsLogHook)return;window.__spmsLogHook=1;"
                + "function L(t,m){try{SpmsBridge.log(t+': '+m)}catch(e){}}"
                + "document.addEventListener('visibilitychange',function(){L('visibility',document.visibilityState)});"
                + "window.addEventListener('pageshow',function(e){L('pageshow',e.persisted?'bfcache':'load')});"
                + "window.addEventListener('pagehide',function(){L('pagehide','')});"
                + "window.addEventListener('error',function(e){L('js-error',e.message)});"
                + "var of=window.fetch;window.fetch=function(){var u=String(arguments[0]);return of.apply(this,arguments)"
                + ".then(function(r){L('fetch',u+' -> '+r.status);return r})"
                + ".catch(function(e){L('fetch-FAIL',u+' -> '+e.message);throw e})};"
                + "L('hook','installed');"
                + "})();";
        web.evaluateJavascript(js, null);
    }

    private class JsBridge {
        @JavascriptInterface
        public void log(String msg) {
            appendLog("JS", msg);
        }

        @JavascriptInterface
        public String getConfig() {
            return prefs.getString(KEY_URL, DEFAULT_URL);
        }

        /** 预留给广播扫码：直接把码送进页面扫码框并触发回车。HID 模式用不到。 */
        @JavascriptInterface
        public void injectScan(String code) {
            String safe = code == null ? "" : code.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "");
            final String js = "(function(){var c='" + safe + "';"
                    + "var el=document.getElementById('scan')||document.getElementById('stkScan')||document.activeElement;"
                    + "if(el){try{el.value=c}catch(e){};"
                    + "el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}))}})();";
            web.post(new Runnable() {
                @Override public void run() { web.evaluateJavascript(js, null); }
            });
        }
    }

    private synchronized void appendLog(String tag, String msg) {
        try {
            FileWriter w = new FileWriter(logFile, true);
            w.write(tsFmt.format(new Date()) + " [" + tag + "] " + msg + "\n");
            w.close();
            Log.i(TAG, tag + ": " + msg);
        } catch (Exception e) {
            Log.e(TAG, "appendLog", e);
        }
    }

    private String readLog() {
        try {
            if (!logFile.exists()) return "(暂无日志)";
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new FileReader(logFile));
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            return sb.length() == 0 ? "(暂无日志)" : sb.toString();
        } catch (Exception e) {
            return "(读取失败: " + e.getMessage() + ")";
        }
    }

    private void loadUrl() {
        String url = prefs.getString(KEY_URL, DEFAULT_URL);
        appendLog("APP", "load " + url);
        web.loadUrl(url);
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1001);
            }
        }
    }

    private void startKeepAlive() {
        Intent i = new Intent(this, PdaKeepAliveService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
    }

    private void showMenu() {
        final String[] items = {"设置服务器地址", "查看日志", "清除日志", "忽略电池优化", "退出"};
        new AlertDialog.Builder(this)
                .setTitle("SPMS PDA 设置")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which == 0) askUrl();
                        else if (which == 1) showLog();
                        else if (which == 2) {
                            if (logFile.exists() && logFile.delete())
                                Toast.makeText(MainActivity.this, "日志已清除", Toast.LENGTH_SHORT).show();
                        } else if (which == 3) askIgnoreBattery();
                        else finish();
                    }
                })
                .show();
    }

    private void askUrl() {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        et.setText(prefs.getString(KEY_URL, DEFAULT_URL));
        new AlertDialog.Builder(this)
                .setTitle("服务器地址")
                .setMessage("格式：http://电脑IP:8765/mobile")
                .setView(et)
                .setPositiveButton("保存并重新加载", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String u = et.getText().toString().trim();
                        if (!u.startsWith("http")) u = "http://" + u;
                        prefs.edit().putString(KEY_URL, u).apply();
                        loadUrl();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showLog() {
        String content = readLog();
        if (content.length() > 20000) content = content.substring(content.length() - 20000);
        final TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(11);
        tv.setPadding(16, 16, 16, 16);
        new AlertDialog.Builder(this)
                .setTitle("运行日志（最近）")
                .setView(tv)
                .setNeutralButton("复制全部", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(ClipData.newPlainText("spms-log", readLog()));
                            Toast.makeText(MainActivity.this, "已复制", Toast.LENGTH_SHORT).show();
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this, "复制失败", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setPositiveButton("关闭", null)
                .show();
    }

    private void askIgnoreBattery() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            try { startActivity(i); }
            catch (Exception e) { Toast.makeText(this, "此设备不支持", Toast.LENGTH_SHORT).show(); }
        }
    }
}
