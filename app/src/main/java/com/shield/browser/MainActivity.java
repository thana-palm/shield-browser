package com.shield.browser;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements ShieldWebEngine.Callback {

    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");
    private static final String HOME_URL = "https://www.google.com";
    private static final String SAVEFROM_IG = "https://th.savefrom.net/25-instagram-reels-download.html";
    private static final String SAVETWITTER = "https://savetwitter.net/th3";
    private static final String SAVEMP3 = "https://th.savemp3.net/ziret/youtube-video-to-mp3/";

    private ShieldWebEngine engine;
    private WebView webView;
    private EditText urlInput;
    private TextView statusText;
    private Button relaxBtn;
    private Button zapBtn;
    private LinearLayout chromeTopContainer;
    private LinearLayout bottomBar;
    private FrameLayout fullscreenContainer;
    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private boolean zapperMode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 101);
            }
        }

        buildScreenLayout();
        engine = new ShieldWebEngine(this, webView, this);

        String sharedUrl = extractSharedUrl(getIntent());
        engine.loadInputUrl(sharedUrl != null ? sharedUrl : HOME_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String sharedUrl = extractSharedUrl(intent);
        if (sharedUrl != null && engine != null) {
            engine.loadInputUrl(sharedUrl);
        }
    }

    private String extractSharedUrl(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return null;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return null;
        Matcher m = URL_PATTERN.matcher(text);
        return m.find() ? m.group(0) : text.trim();
    }

    private void buildScreenLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#121216"));

        LinearLayout mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);

        chromeTopContainer = new LinearLayout(this);
        chromeTopContainer.setOrientation(LinearLayout.VERTICAL);
        chromeTopContainer.setBackgroundColor(Color.parseColor("#1A1A22"));
        chromeTopContainer.setPadding(dp(8), dp(6), dp(8), dp(6));

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        statusText = new TextView(this);
        statusText.setText("\u0E1E\u0E23\u0E49\u0E2D\u0E21\u0E17\u0E33\u0E07\u0E32\u0E19 \u2014 \u0E40\u0E01\u0E23\u0E32\u0E30\u0E40\u0E1B\u0E34\u0E14\u0E2D\u0E22\u0E39\u0E48");
        statusText.setTextColor(Color.parseColor("#80CBC4"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusText.setSingleLine(true);
        statusText.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(statusText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        relaxBtn = makeButton("\u0E40\u0E01\u0E23\u0E32\u0E30\u0E1B\u0E01\u0E15\u0E34", "#2E7D32", 11);
        relaxBtn.setOnClickListener(v -> {
            boolean relaxed = engine.toggleRelaxedForCurrentHost();
            updateRelaxButton(relaxed);
            onStatus(relaxed
                ? "\u0E2A\u0E25\u0E31\u0E1A\u0E40\u0E1B\u0E47\u0E19\u0E42\u0E2B\u0E21\u0E14\u0E1C\u0E48\u0E2D\u0E19\u0E1B\u0E23\u0E19\u0E2A\u0E33\u0E2B\u0E23\u0E31\u0E1A\u0E40\u0E27\u0E47\u0E1A\u0E19\u0E35\u0E49"
                : "\u0E40\u0E1B\u0E34\u0E14\u0E40\u0E01\u0E23\u0E32\u0E30\u0E40\u0E15\u0E47\u0E21\u0E23\u0E39\u0E1B\u0E41\u0E1A\u0E1A\u0E41\u0E25\u0E49\u0E27");
        });
        statusRow.addView(relaxBtn);
        chromeTopContainer.addView(statusRow);

        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);
        urlRow.setPadding(0, dp(4), 0, dp(4));

        urlInput = new EditText(this);
        urlInput.setHint("\u0E27\u0E32\u0E07\u0E25\u0E34\u0E07\u0E01\u0E4C \u0E2B\u0E23\u0E37\u0E2D\u0E04\u0E49\u0E19\u0E2B\u0E32...");
        urlInput.setHintTextColor(Color.parseColor("#888899"));
        urlInput.setTextColor(Color.WHITE);
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setBackground(roundedBg("#2A2A35", dp(8)));
        urlInput.setPadding(dp(10), dp(7), dp(10), dp(7));
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                submitUrl();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        urlLp.rightMargin = dp(6);
        urlRow.addView(urlInput, urlLp);

        Button goBtn = makeButton("\u0E44\u0E1B", "#1976D2", 13);
        goBtn.setOnClickListener(v -> submitUrl());
        urlRow.addView(goBtn);
        chromeTopContainer.addView(urlRow);

        HorizontalScrollView quickScroll = new HorizontalScrollView(this);
        quickScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        addQuickChip(quickRow, "SaveFrom IG", SAVEFROM_IG);
        addQuickChip(quickRow, "SaveTwitter", SAVETWITTER);
        addQuickChip(quickRow, "SaveMP3", SAVEMP3);
        addQuickChip(quickRow, "Google", HOME_URL);
        quickScroll.addView(quickRow);
        chromeTopContainer.addView(quickScroll);

        mainColumn.addView(chromeTopContainer, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        webView = new WebView(this);
        mainColumn.addView(webView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setBackgroundColor(Color.parseColor("#1A1A22"));
        bottomBar.setPadding(dp(4), dp(6), dp(4), dp(6));
        bottomBar.setGravity(Gravity.CENTER);

        addBottomAction(bottomBar, "\u25C0", "#37474F", v -> {
            if (webView.canGoBack()) webView.goBack();
        });
        addBottomAction(bottomBar, "-10\u0E27\u0E34", "#0277BD", v -> engine.seekVideo(-10));
        addBottomAction(bottomBar, "+10\u0E27\u0E34", "#0277BD", v -> engine.seekVideo(10));

        zapBtn = addBottomAction(bottomBar, "\u0E25\u0E1A\u0E1B\u0E49\u0E32\u0E22", "#6A1B9A", v -> {
            zapperMode = !zapperMode;
            engine.toggleZapper(zapperMode);
            updateZapButton();
            onStatus(zapperMode
                ? "\u0E40\u0E1B\u0E34\u0E14\u0E42\u0E2B\u0E21\u0E14\u0E08\u0E34\u0E49\u0E21\u0E25\u0E1A: \u0E41\u0E15\u0E30\u0E1B\u0E49\u0E32\u0E22\u0E23\u0E01\u0E08\u0E2D\u0E44\u0E14\u0E49\u0E40\u0E25\u0E22"
                : "\u0E1B\u0E34\u0E14\u0E42\u0E2B\u0E21\u0E14\u0E08\u0E34\u0E49\u0E21\u0E25\u0E1A\u0E41\u0E25\u0E49\u0E27");
        });

        addBottomAction(bottomBar, "\u0E25\u0E49\u0E32\u0E07\u0E02\u0E22\u0E30", "#455A64", v -> engine.clearJunkSafely());
        addBottomAction(bottomBar, "\u21BB", "#37474F", v -> webView.reload());

        mainColumn.addView(bottomBar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(mainColumn, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        fullscreenContainer = new FrameLayout(this);
        fullscreenContainer.setBackgroundColor(Color.BLACK);
        fullscreenContainer.setVisibility(View.GONE);
        root.addView(fullscreenContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private void addQuickChip(LinearLayout row, String label, String targetUrl) {
        Button b = makeButton(label, "#2C2C3A", 11);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        b.setOnClickListener(v -> engine.loadInputUrl(targetUrl));
        row.addView(b, lp);
    }

    private Button addBottomAction(LinearLayout bar, String text, String hexColor, View.OnClickListener fn) {
        Button b = makeButton(text, hexColor, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        b.setOnClickListener(fn);
        bar.addView(b, lp);
        return b;
    }

    private Button makeButton(String text, String hexColor, int sp) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setSingleLine(true);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setPadding(dp(8), dp(7), dp(8), dp(7));
        b.setBackground(roundedBg(hexColor, dp(7)));
        return b;
    }

    private GradientDrawable roundedBg(String hexColor, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(hexColor));
        gd.setCornerRadius(radiusPx);
        return gd;
    }

    private void submitUrl() {
        hideKeyboard();
        engine.loadInputUrl(urlInput.getText().toString());
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && getCurrentFocus() != null) {
            imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
        }
    }

    private void updateRelaxButton(boolean relaxed) {
        relaxBtn.setText(relaxed
            ? "\u0E42\u0E2B\u0E21\u0E14\u0E1C\u0E48\u0E2D\u0E19\u0E1B\u0E23\u0E19"
            : "\u0E40\u0E01\u0E23\u0E32\u0E30\u0E1B\u0E01\u0E15\u0E34");
        relaxBtn.setBackground(roundedBg(relaxed ? "#EF6C00" : "#2E7D32", dp(7)));
    }

    private void updateZapButton() {
        zapBtn.setText(zapperMode ? "\u0E2B\u0E22\u0E38\u0E14\u0E25\u0E1A" : "\u0E25\u0E1A\u0E1B\u0E49\u0E32\u0E22");
        zapBtn.setBackground(roundedBg(zapperMode ? "#C62828" : "#6A1B9A", dp(7)));
    }

    @Override
    public void onStatus(String message) {
        statusText.setText(message);
    }

    @Override
    public void onUrlChanged(String url, boolean isRelaxed) {
        urlInput.setText(url);
        updateRelaxButton(isRelaxed);
    }

    @Override
    public void onEnterFullscreen(View customView, WebChromeClient.CustomViewCallback cb) {
        if (customFullscreenView != null) {
            cb.onCustomViewHidden();
            return;
        }
        customFullscreenView = customView;
        fullscreenCallback = cb;
        chromeTopContainer.setVisibility(View.GONE);
        bottomBar.setVisibility(View.GONE);
        fullscreenContainer.setVisibility(View.VISIBLE);
        fullscreenContainer.addView(customView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        setSystemBarsHidden(true);
    }

    @Override
    public void onExitFullscreen() {
        if (customFullscreenView == null) return;
        fullscreenContainer.removeView(customFullscreenView);
        fullscreenContainer.setVisibility(View.GONE);
        customFullscreenView = null;
        if (fullscreenCallback != null) {
            fullscreenCallback.onCustomViewHidden();
            fullscreenCallback = null;
        }
        chromeTopContainer.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        setSystemBarsHidden(false);
    }

    @Override
    public void onZapperExit() {
        zapperMode = false;
        updateZapButton();
    }

    @SuppressWarnings("deprecation")
    private void setSystemBarsHidden(boolean hide) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                int types = WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars();
                if (hide) {
                    ctrl.hide(types);
                    ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    ctrl.show(types);
                }
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(hide
                ? (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
                : View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    @Override
    public void onBackPressed() {
        if (customFullscreenView != null) {
            onExitFullscreen();
        } else if (zapperMode) {
            zapperMode = false;
            engine.toggleZapper(false);
            updateZapButton();
        } else if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (engine != null) engine.destroy();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
