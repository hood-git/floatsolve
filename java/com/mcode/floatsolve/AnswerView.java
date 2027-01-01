package com.mcode.floatsolve;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.Uri;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.IOException;
import java.util.regex.Pattern;

/** Ordinary messages stay native. Code, tables, TeX and SVG share the offline renderer. */
final class AnswerView extends FrameLayout {
    private static final Pattern RICH = Pattern.compile(
            "`|<svg(?=[\\s/>]|$)|\\\\(?:\\[|\\(|begin\\{)|\\$\\$|\\$[^\\s$\\n][^$\\n]*\\$");
    private static final Pattern TABLE = Pattern.compile("(?m)^[ \\t]*(?:\\||:?-+:?[ \\t]*\\|)");
    private static final Pattern STATEMENT = Pattern.compile(
            "(?m)^[ \\t]*(?:[\\w$.:>~-]+[ \\t]*\\(.*\\)|(?:\\w+[ \\t]+)?[\\w$.]+[ \\t]*=[^=].*|return[ \\t]+.+);[ \\t]*$");
    private static final String ORIGIN = "https://appassets.androidplatform.net/";
    private final TextView plain;
    private WebView browser;
    private String source = "";
    private boolean streaming, ready, failed, scheduled;
    private int revision;

    AnswerView(Context context, Runnable onResize) {
        super(context);
        plain = Ui.tv(context, "", 16, 0xFF172033, false);
        plain.setLineSpacing(Ui.dp(context, 3), 1.15f);
        addView(plain, new LayoutParams(-1, -2));
        addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b - t != ob - ot) onResize.run();
        });
    }

    void update(String text, boolean partial) {
        if (text.equals(source) && streaming == partial) return;
        source = text;
        streaming = partial;
        revision++;
        if (!failed && browser == null && (RICH.matcher(text).find() || TABLE.matcher(text).find()
                || (text.indexOf(';') >= 0 && STATEMENT.matcher(text).find()))) {
            try {
                startRenderer();
            } catch (RuntimeException | LinkageError e) {
                fallback();
            }
        }
        if (browser == null) showPlain();
        else if (ready && !scheduled) {
            scheduled = true;
            postDelayed(this::drawLatest, partial ? 45 : 0);
        }
    }

    private void showPlain() {
        plain.setText(MarkdownRenderer.render(source));
        plain.setTextIsSelectable(!streaming);
        plain.setVisibility(VISIBLE);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void startRenderer() {
        browser = new WebView(getContext());
        WebSettings settings = browser.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(Math.round(100 * getResources().getConfiguration().fontScale));
        // Only the bundled page runs scripts. This bridge can write a snippet, never read the clipboard.
        browser.addJavascriptInterface(new CodeClipboard(getContext()), "CodeClipboard");
        browser.setBackgroundColor(Color.TRANSPARENT);
        browser.setVerticalScrollBarEnabled(false);
        browser.setHorizontalScrollBarEnabled(false);
        browser.setOverScrollMode(View.OVER_SCROLL_NEVER);
        browser.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return asset(getContext().getAssets(), req.getUrl());
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return true;
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest req,
                                                   android.webkit.WebResourceError error) {
                if (req.isForMainFrame() && view == browser) post(() -> {
                    if (view == browser) fallback();
                });
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (view != browser) return;
                ready = true;
                drawLatest();
            }

            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (view == browser) fallback();
                return true;
            }
        });
        addView(browser, new LayoutParams(-1, -2));
        browser.loadUrl(ORIGIN + "answer.html");
    }

    private static final class CodeClipboard {
        private final ClipboardManager clipboard;

        CodeClipboard(Context context) {
            clipboard = context.getSystemService(ClipboardManager.class);
        }

        @JavascriptInterface public boolean copy(String text) {
            if (text == null || text.isEmpty() || text.length() > 256 * 1024) return false;
            try {
                clipboard.setPrimaryClip(ClipData.newPlainText("代码", text));
                return true;
            } catch (RuntimeException unavailable) {
                return false;
            }
        }
    }

    // Never pass a URL to the network, a file provider, or JavaScript supplied by the model.
    private static WebResourceResponse asset(AssetManager assets, Uri uri) {
        String path = uri.getPath();
        if (path != null && path.startsWith("/") && (ORIGIN + path.substring(1)).equals(uri.toString())
                && path.matches("/(answer\\.html|answer\\.js|code\\.js|prism\\.min\\.js|katex\\.min\\.(js|css)|fonts/KaTeX_[A-Za-z0-9-]+\\.woff2)")) {
            String type = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "application/javascript"
                    : path.endsWith(".css") ? "text/css" : "font/woff2";
            try {
                return new WebResourceResponse(type, path.endsWith(".woff2") ? null : "UTF-8",
                        assets.open("math" + path));
            } catch (IOException ignored) {}
        }
        return new WebResourceResponse("text/plain", "UTF-8", null);
    }

    private void drawLatest() {
        scheduled = false;
        if (browser == null) return;
        int sent = revision;
        String quoted = JSONObject.quote(source).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        browser.evaluateJavascript("typeof katex !== 'undefined' && renderAnswer(" + quoted + "," + streaming + ")",
                result -> {
                    if (browser == null || sent != revision) return;
                    if ("true".equals(result)) plain.setVisibility(GONE);
                    else fallback();
                });
    }

    private void fallback() {
        failed = true;
        dispose();
        showPlain();
    }

    void dispose() {
        WebView view = browser;
        browser = null;
        if (view != null) {
            removeView(view);
            view.destroy();
        }
    }
}
