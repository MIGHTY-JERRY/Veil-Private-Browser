package com.veil.browser;

import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Rational;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final String ACTION_PIP_CONTROL = "com.veil.browser.action.PIP_CONTROL";
    private static final String EXTRA_PIP_COMMAND = "pip_command";
    private static final String CMD_CLOSE = "close";
    private static final String CMD_EXPAND = "expand";
    private static final String CMD_TOGGLE_SIZE = "toggle_size";

    private WebView webView;
    private EditText urlInput;
    private ProgressBar progress;
    private LinearLayout homePanel;
    private LinearLayout topBar;
    private LinearLayout urlRow;
    private LinearLayout bottomBar;
    private View root;

    private int pipAspectMode = 0; // 0 = 16:9, 1 = 9:16, 2 = 1:1
    private boolean pipReceiverRegistered = false;

    private final BroadcastReceiver pipActionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_PIP_CONTROL.equals(intent.getAction())) return;
            String cmd = intent.getStringExtra(EXTRA_PIP_COMMAND);
            if (cmd == null) return;
            switch (cmd) {
                case CMD_CLOSE:
                    // Direct cutoff from PiP.
                    clearSession(false);
                    finishAndRemoveTask();
                    break;
                case CMD_EXPAND:
                    // Return to full app.
                    bringToFront();
                    break;
                case CMD_TOGGLE_SIZE:
                    togglePipAspect();
                    break;
                default:
                    break;
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        root = findViewById(R.id.root);
        webView = findViewById(R.id.webView);
        urlInput = findViewById(R.id.urlInput);
        progress = findViewById(R.id.progress);
        homePanel = findViewById(R.id.homePanel);
        topBar = findViewById(R.id.topBar);
        urlRow = findViewById(R.id.urlRow);
        bottomBar = findViewById(R.id.bottomBar);

        TextView pipButton = findViewById(R.id.pipButton);
        TextView goButton = findViewById(R.id.goButton);
        TextView backButton = findViewById(R.id.backButton);
        TextView forwardButton = findViewById(R.id.forwardButton);
        TextView refreshButton = findViewById(R.id.refreshButton);
        TextView clearButton = findViewById(R.id.clearButton);

        configureWebView();
        registerPipReceiver();

        pipButton.setOnClickListener(v -> enterVeilPip());
        goButton.setOnClickListener(v -> loadFromInput());
        backButton.setOnClickListener(v -> { if (webView.canGoBack()) webView.goBack(); });
        forwardButton.setOnClickListener(v -> { if (webView.canGoForward()) webView.goForward(); });
        refreshButton.setOnClickListener(v -> {
            if (webView.getUrl() == null || webView.getUrl().isEmpty()) {
                loadFromInput();
            } else {
                webView.reload();
            }
        });
        clearButton.setOnClickListener(v -> clearSession(true));

        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean go = actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN);
            if (go) {
                loadFromInput();
                return true;
            }
            return false;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isInPictureInPictureMode()) {
                    // In PiP, back closes session for privacy.
                    clearSession(false);
                    finishAndRemoveTask();
                    return;
                }
                if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    // Leave no trace when exiting.
                    clearSession(false);
                    finish();
                }
            }
        });

        handleIntent(getIntent());
        applyPipUi(isInPictureInPictureMode());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void configureWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(false);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setLoadsImagesAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setGeolocationEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSaveFormData(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setUserAgentString(sanitizeUserAgent(s.getUserAgentString()));

        // Incognito-leaning defaults.
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    return false; // load in-app
                }
                // Block non-web schemes to avoid leaking intents.
                Toast.makeText(MainActivity.this, "Blocked external link", Toast.LENGTH_SHORT).show();
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                progress.setVisibility(View.VISIBLE);
                homePanel.setVisibility(View.GONE);
                urlInput.setText(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setVisibility(View.GONE);
                if (url != null) urlInput.setText(url);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }
        });

        webView.setBackgroundColor(0xFF0A0A0A);
    }

    private String sanitizeUserAgent(String ua) {
        if (ua == null) return null;
        // Remove "wv" marker and app package hints where possible for a more generic UA.
        String cleaned = ua.replace("; wv", "");
        cleaned = cleaned.replaceAll("\\s+Version/\\d+\\.\\d+\\s+", " ");
        return cleaned;
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        // Handle PiP control intents delivered via activity intent (fallback).
        if (ACTION_PIP_CONTROL.equals(intent.getAction())) {
            String cmd = intent.getStringExtra(EXTRA_PIP_COMMAND);
            if (CMD_CLOSE.equals(cmd)) {
                clearSession(false);
                finishAndRemoveTask();
                return;
            } else if (CMD_EXPAND.equals(cmd)) {
                // Already coming to front.
                return;
            } else if (CMD_TOGGLE_SIZE.equals(cmd)) {
                togglePipAspect();
                return;
            }
        }
        Uri data = intent.getData();
        if (data != null) {
            String url = data.toString();
            if (url.startsWith("http://") || url.startsWith("https://")) {
                webView.loadUrl(url);
            }
        }
    }

    private void loadFromInput() {
        String input = urlInput.getText() == null ? "" : urlInput.getText().toString().trim();
        if (TextUtils.isEmpty(input)) return;
        String url = toUrl(input);
        hideKeyboard();
        homePanel.setVisibility(View.GONE);
        webView.loadUrl(url);
    }

    private String toUrl(String input) {
        // If it looks like a URL, use it. Otherwise use a privacy-oriented search.
        boolean hasScheme = input.startsWith("http://") || input.startsWith("https://");
        boolean looksLikeDomain = input.contains(".") && !input.contains(" ");
        if (hasScheme) return input;
        if (looksLikeDomain) return "https://" + input;
        // DuckDuckGo as default search (no account). Query is sent when searching, like any browser.
        return "https://duckduckgo.com/?q=" + Uri.encode(input);
    }

    private void enterVeilPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Picture-in-Picture needs Android 8.0+", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            PictureInPictureParams params = buildPipParams();
            enterPictureInPictureMode(params);
        } catch (Exception e) {
            Toast.makeText(this, "PiP unavailable on this device", Toast.LENGTH_SHORT).show();
        }
    }

    private PictureInPictureParams buildPipParams() {
        Rational aspect = getPipAspectRatio();
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(aspect);

        List<RemoteAction> actions = buildPipActions();
        builder.setActions(actions);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true);
            builder.setAutoEnterEnabled(false); // we manually control entry for predictability
        }
        return builder.build();
    }

    private void updatePipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        if (!isInPictureInPictureMode()) return;
        try {
            setPictureInPictureParams(buildPipParams());
        } catch (Exception ignored) {
        }
    }

    private Rational getPipAspectRatio() {
        // Adjustable aspect modes for PiP.
        switch (pipAspectMode) {
            case 1:
                return new Rational(9, 16); // tall
            case 2:
                return new Rational(1, 1);  // square
            case 0:
            default:
                return new Rational(16, 9); // wide
        }
    }

    private void togglePipAspect() {
        pipAspectMode = (pipAspectMode + 1) % 3;
        updatePipParams();
        String label;
        if (pipAspectMode == 1) label = "PiP: tall";
        else if (pipAspectMode == 2) label = "PiP: square";
        else label = "PiP: wide";
        // Toast may not show in PiP on all devices, but harmless.
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show();
    }

    private List<RemoteAction> buildPipActions() {
        List<RemoteAction> actions = new ArrayList<>();
        actions.add(createPipAction(R.drawable.ic_pip_close, "Close", "Close Veil session", CMD_CLOSE, 1));
        actions.add(createPipAction(R.drawable.ic_pip_adjust, "Adjust", "Adjust PiP window size", CMD_TOGGLE_SIZE, 2));
        actions.add(createPipAction(R.drawable.ic_pip_expand, "Expand", "Return to full screen", CMD_EXPAND, 3));
        return actions;
    }

    private RemoteAction createPipAction(int iconRes, String title, String desc, String command, int requestCode) {
        Intent intent = new Intent(ACTION_PIP_CONTROL);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_PIP_COMMAND, command);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, requestCode, intent, flags);
        Icon icon = Icon.createWithResource(this, iconRes);
        RemoteAction action = new RemoteAction(icon, title, desc, pendingIntent);
        action.setEnabled(true);
        return action;
    }

    private void registerPipReceiver() {
        if (pipReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(ACTION_PIP_CONTROL);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(pipActionReceiver, filter);
        }
        pipReceiverRegistered = true;
    }

    private void bringToFront() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction(ACTION_PIP_CONTROL);
        intent.putExtra(EXTRA_PIP_COMMAND, CMD_EXPAND);
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Auto-enter PiP when leaving the app with an active page (picture-in-picture mode).
        if (webView != null && webView.getUrl() != null && !webView.getUrl().isEmpty()
                && !"about:blank".equals(webView.getUrl()) && !isInPictureInPictureMode()) {
            enterVeilPip();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        applyPipUi(isInPictureInPictureMode);
        if (isInPictureInPictureMode) {
            updatePipParams();
        }
    }

    private void applyPipUi(boolean pip) {
        int chromeVisibility = pip ? View.GONE : View.VISIBLE;
        topBar.setVisibility(chromeVisibility);
        urlRow.setVisibility(chromeVisibility);
        bottomBar.setVisibility(chromeVisibility);
        // In PiP keep content edge-to-edge.
        int pad = pip ? 0 : dp(16);
        root.setPadding(pad, pad, pad, pad);
        if (pip) {
            hideKeyboard();
        }
    }

    private int dp(int value) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view == null) view = urlInput;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void clearSession(boolean showToast) {
        try {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.clearHistory();
            webView.clearCache(true);
            webView.clearFormData();
            webView.clearMatches();
            webView.clearSslPreferences();
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
            WebStorage.getInstance().deleteAllData();
            urlInput.setText("");
            homePanel.setVisibility(View.VISIBLE);
            progress.setVisibility(View.GONE);
            if (showToast) {
                Toast.makeText(this, "Session cleared", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // If the activity is finishing (user exited / task removed), wipe session data.
        if (isFinishing()) {
            clearSession(false);
        }
    }

    @Override
    protected void onDestroy() {
        if (pipReceiverRegistered) {
            try {
                unregisterReceiver(pipActionReceiver);
            } catch (Exception ignored) {
            }
            pipReceiverRegistered = false;
        }
        clearSession(false);
        if (webView != null) {
            FrameLayout container = findViewById(R.id.webContainer);
            if (container != null) {
                container.removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
