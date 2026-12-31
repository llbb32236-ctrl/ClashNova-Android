package io.github.llbb32236ctrl.clashnova;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    public static final int REQUEST_VPN = 0x5601;
    private static final int REQUEST_NOTIFY = 0x5602;
    private static final String TAG = "NovaWeb";
    private WebView webView;
    private NovaController controller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        controller = NovaApp.controller;
        controller.attachActivity(this);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#f6f7fc"));
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        WebView.setWebContentsDebuggingEnabled(debuggable);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // 只允许停留/刷新本地服务页面，拦截任何外部跳转。
                Uri uri = request.getUrl();
                boolean local = "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
                return !local;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, message.message() + " (" + message.sourceId() + ":" + message.lineNumber() + ")");
                return true;
            }
        });
        setContentView(webView);

        try {
            int port = controller.ensureServer();
            webView.loadUrl("http://127.0.0.1:" + port + "/");
        } catch (Throwable error) {
            Log.e(TAG, "local server failed", error);
            webView.loadData("<html><body style='font-family:sans-serif;padding:24px'><h3>Clash Nova 启动失败</h3><p>" + escape(error.getMessage()) + "</p></body></html>", "text/html; charset=utf-8", "utf-8");
        }
        controller.onUiReady();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQUEST_NOTIFY);
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VPN) controller.onVpnConsentResult(resultCode == RESULT_OK);
    }

    @Override
    public void onBackPressed() {
        // 与桌版点击关闭按钮一致：退到后台，保持 VPN 连接。
        moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        if (controller != null) controller.detachActivity(this);
        super.onDestroy();
    }
}
