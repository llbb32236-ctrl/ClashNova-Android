package io.github.llbb32236ctrl.clashnova;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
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

        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int initialBackground = Color.parseColor(systemDark ? "#101223" : "#f6f7fc");
        int initialNavigation = Color.parseColor(systemDark ? "#1c2036" : "#ffffff");
        webView = new WebView(this);
        webView.setBackgroundColor(initialBackground);
        webView.addJavascriptInterface(new SystemBarBridge(), "NovaSystem");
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
        applySystemBars(initialBackground, initialNavigation, systemDark);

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

    private final class SystemBarBridge {
        @JavascriptInterface
        public void setBars(String statusColor, String navColor, boolean darkTheme) {
            runOnUiThread(() -> applySystemBars(statusColor, navColor, darkTheme));
        }

        @JavascriptInterface
        public String getSessionToken() {
            return controller != null ? controller.uiSessionToken() : "";
        }
    }

    private static int parseColor(String value, int fallback) {
        try {
            return Color.parseColor(value);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void applySystemBars(String statusColor, String navColor, boolean darkTheme) {
        int statusFallback = darkTheme ? 0xFF101223 : 0xFFF6F7FC;
        int navFallback = darkTheme ? 0xFF1C2036 : 0xFFFFFFFF;
        applySystemBars(parseColor(statusColor, statusFallback), parseColor(navColor, navFallback), darkTheme);
    }

    @SuppressWarnings("deprecation")
    private void applySystemBars(int statusColor, int navColor, boolean darkTheme) {
        Window window = getWindow();
        window.setStatusBarColor(statusColor);
        window.setNavigationBarColor(navColor);
        window.setBackgroundDrawable(new ColorDrawable(navColor));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.setNavigationBarDividerColor(Color.TRANSPARENT);
        }
        if (webView != null) webView.setBackgroundColor(statusColor);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        int lightBars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (darkTheme) flags &= ~lightBars;
        else flags |= lightBars;
        decor.setSystemUiVisibility(flags);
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
    protected void onResume() {
        super.onResume();
        if (controller != null) controller.onUiResumed();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (webView == null) {
            moveTaskToBack(true);
            return;
        }
        // 优先关闭弹窗/底部弹层，其次回到「概览」，最后才退到后台并保持 VPN。
        webView.evaluateJavascript(
                "(function(){try{return Boolean(window.novaHandleBack&&window.novaHandleBack())}catch(e){return false}})()",
                value -> {
                    if (!"true".equals(value)) moveTaskToBack(true);
                });
    }

    @Override
    protected void onDestroy() {
        if (controller != null) controller.detachActivity(this);
        super.onDestroy();
    }
}
