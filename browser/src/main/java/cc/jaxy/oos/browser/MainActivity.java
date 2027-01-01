package cc.jaxy.oos.browser;

import android.Manifest;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import cc.jaxy.oos.common.KeypadWorker;
import java.util.concurrent.Future;
import cc.jaxy.oos.browser.databinding.BrowserActivityBinding;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.common.KeyNavigation;

public final class MainActivity extends KeyActivity {
    private static final int MODE_HOME = 0;
    private static final int MODE_WEB = 1;
    private static final int MODE_READER = 2;
    private static final int SELECT_FILE = 41;
    private static final int DOWNLOAD_PERMISSION = 42;

    private final ExecutorService readerExec = KeypadWorker.serial("Reader");
    private BrowserActivityBinding binding;
    private BookmarkStore store;
    private WebView webView;
    private BookmarkAdapter bookmarkAdapter;
    private List<BookmarkStore.Entry> homeItems = new ArrayList<>();

    private int viewMode = MODE_HOME;
    private boolean cursorMode = true;
    private boolean htmlInputFocused;
    private boolean pageLoading;
    private int readerGeneration;
    private Future<?> readerRequest;
    private ValueCallback<Uri[]> fileSelection;
    private Runnable pendingDownload;
    private String currentUrl = "";
    private String currentTitle = "";
    private List<BookmarkStore.Entry> readerLinks = Collections.emptyList();
    private final List<String> readerStack = new ArrayList<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = BrowserActivityBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        store = new BookmarkStore(this);

        bookmarkAdapter = new BookmarkAdapter();
        binding.bookmarkList.setAdapter(bookmarkAdapter);
        binding.bookmarkList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < homeItems.size()) {
                openUrl(homeItems.get(position).url, false);
            }
        });
        binding.bookmarkList.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < homeItems.size()) {
                BookmarkStore.Entry e = homeItems.get(position);
                options(e.title, new CharSequence[]{
                        getString(R.string.open),
                        getString(R.string.opt_reader_on),
                        getString(R.string.delete_bookmark)
                }, () -> openUrl(e.url, false),
                   () -> openUrl(e.url, true),
                   () -> {
                       store.removeBookmark(e.url);
                       reloadHomeBookmarks();
                       notice(R.string.toast_bookmark_removed);
                   });
                return true;
            }
            return false;
        });

        binding.urlInput.setOnEditorActionListener((v, actionId, event) -> {
            submitUrlInput();
            return true;
        });
        binding.urlInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (viewMode == MODE_HOME) {
                binding.softCenter.setText(hasFocus ? R.string.go : R.string.open);
            }
        });
        binding.urlInput.setOnKeyListener((v, keyCode, event) -> {
            if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    submitUrlInput();
                }
                return true;
            }
            return false;
        });

        binding.softLeft.setOnClickListener(v -> showOptionsMenu());
        binding.softCenter.setOnClickListener(v -> handleCenterAction());
        binding.softRight.setOnClickListener(v -> handleBackAction());
        binding.topBar.setOnClickListener(v -> promptUrlDialog());

        reloadHomeBookmarks();
        showHome();

        handleIncomingIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (data != null && ("http".equalsIgnoreCase(data.getScheme())
                || "https".equalsIgnoreCase(data.getScheme()))) {
            openUrl(data.toString(), false);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (webView != null && viewMode == MODE_WEB) webView.onResume();
    }

    @Override protected void onStop() {
        if (webView != null) {
            if (viewMode == MODE_WEB) webView.onPause();
            else if (fileSelection == null) destroyWebView();
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelReaderRequest();
        readerExec.shutdownNow();
        finishFileSelection(null);
        destroyWebView();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SELECT_FILE) {
            finishFileSelection(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == DOWNLOAD_PERMISSION && pendingDownload != null) {
            Runnable download = pendingDownload;
            pendingDownload = null;
            if (allowed(Manifest.permission.WRITE_EXTERNAL_STORAGE)) download.run();
            else notice(R.string.download_failed);
        }
    }

    private void reloadHomeBookmarks() {
        homeItems = store.bookmarks();
        bookmarkAdapter.notifyDataSetChanged();
    }

    private void showHome() {
        viewMode = MODE_HOME;
        cancelReaderRequest();
        if (webView != null) {
            webView.stopLoading();
            webView.onPause();
        }
        htmlInputFocused = false;
        pageLoading = false;
        binding.progress.setVisibility(View.INVISIBLE);
        binding.homeView.setVisibility(View.VISIBLE);
        binding.webContainer.setVisibility(View.GONE);
        binding.cursorOverlay.setVisibility(View.GONE);
        binding.readerScroll.setVisibility(View.GONE);
        binding.modePill.setVisibility(View.GONE);
        binding.titleBar.setText(R.string.app_name);
        binding.softCenter.setText(R.string.open);
        reloadHomeBookmarks();
        if (!homeItems.isEmpty()) {
            binding.bookmarkList.requestFocus();
            binding.bookmarkList.setSelection(0);
        } else {
            binding.urlInput.requestFocus();
        }
    }

    private boolean ensureWebView() {
        if (webView != null) return true;
        try {
            webView = new WebView(this);
            webView.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            webView.setBackgroundColor(0xFF0D1016);
            applyWebSettings();

            webView.setWebViewClient(new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                    if (store.adBlock() && req != null && AdBlocker.isBlocked(req.getUrl())) {
                        return AdBlocker.emptyResponse();
                    }
                    return super.shouldInterceptRequest(view, req);
                }

                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                    if (req == null || req.getUrl() == null) return false;
                    String scheme = req.getUrl().getScheme();
                    if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                        return false;
                    }
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, req.getUrl()));
                    } catch (Exception ignored) { }
                    return true;
                }

                @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    if (viewMode != MODE_WEB) return;
                    pageLoading = true;
                    htmlInputFocused = false;
                    currentUrl = url;
                    binding.titleBar.setText(shortHost(url));
                    binding.progress.setVisibility(View.VISIBLE);
                    binding.progress.setProgress(15);
                }

                @Override public void onPageFinished(WebView view, String url) {
                    if (viewMode != MODE_WEB) return;
                    pageLoading = false;
                    currentUrl = url;
                    String t = view.getTitle();
                    currentTitle = (t == null || t.trim().isEmpty()) ? shortHost(url) : t.trim();
                    binding.titleBar.setText(currentTitle);
                    binding.progress.setVisibility(View.INVISIBLE);
                    store.recordHistory(currentTitle, currentUrl);
                }
            });

            webView.setWebChromeClient(new WebChromeClient() {
                @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                        FileChooserParams params) {
                    finishFileSelection(null);
                    fileSelection = callback;
                    try {
                        Intent choose = params.createIntent();
                        Intent keypadFiles = new Intent(choose).setPackage("cc.jaxy.oos.files");
                        startActivityForResult(keypadFiles.resolveActivity(getPackageManager()) != null
                                ? keypadFiles : choose, SELECT_FILE);
                    } catch (ActivityNotFoundException | SecurityException exception) {
                        finishFileSelection(null);
                        notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
                    }
                    return true;
                }

                @Override public void onProgressChanged(WebView view, int newProgress) {
                    if (viewMode != MODE_WEB) return;
                    binding.progress.setProgress(newProgress);
                    binding.progress.setVisibility(newProgress >= 100 ? View.INVISIBLE : View.VISIBLE);
                }

                @Override public void onReceivedTitle(WebView view, String title) {
                    if (viewMode == MODE_WEB && title != null && !title.trim().isEmpty()) {
                        currentTitle = title.trim();
                        binding.titleBar.setText(currentTitle);
                    }
                }
            });
            webView.setDownloadListener((url, agent, disposition, type, size) ->
                    confirmDownload(url, agent, disposition, type));

            binding.webContainer.removeAllViews();
            binding.webContainer.addView(webView);
            return true;
        } catch (Throwable t) {
            webView = null;
            notice(R.string.toast_no_webview);
            return false;
        }
    }

    private void finishFileSelection(Uri[] result) {
        ValueCallback<Uri[]> callback = fileSelection;
        fileSelection = null;
        if (callback != null) callback.onReceiveValue(result);
    }

    private void confirmDownload(String url, String agent, String disposition, String mimeType) {
        Uri uri = Uri.parse(url);
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
            notice(R.string.download_failed);
            return;
        }
        String fileName = URLUtil.guessFileName(url, disposition, mimeType).replace('/', '_').replace('\\', '_');
        if (fileName.equals(".") || fileName.equals("..")) fileName = "download";
        String name = fileName;
        confirm(getText(R.string.download), name, getText(R.string.download), () -> {
            DownloadManager.Request request = new DownloadManager.Request(uri).setTitle(name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            if (mimeType != null && !mimeType.isEmpty()) request.setMimeType(mimeType);
            if (agent != null) request.addRequestHeader("User-Agent", agent);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) request.addRequestHeader("Cookie", cookies);
            Runnable download = () -> enqueueDownload(request, name);
            if (allowed(Manifest.permission.WRITE_EXTERNAL_STORAGE)) download.run();
            else {
                pendingDownload = download;
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, DOWNLOAD_PERMISSION);
            }
        }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), false);
    }

    private void enqueueDownload(DownloadManager.Request request, String name) {
        try {
            File directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (new File(directory, name).exists()) {
                int extension = name.lastIndexOf('.');
                String base = extension > 0 ? name.substring(0, extension) : name;
                String suffix = extension > 0 ? name.substring(extension) : "";
                name = base + "-" + System.currentTimeMillis() + suffix;
            }
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            request.allowScanningByMediaScanner();
            getSystemService(DownloadManager.class).enqueue(request);
            notice(R.string.download_started);
        } catch (IllegalArgumentException | IllegalStateException | SecurityException exception) {
            notice(R.string.download_failed);
        }
    }

    private void applyWebSettings() {
        if (webView == null) return;
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(store.jsEnabled());
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(false);
        s.setGeolocationEnabled(false);
        s.setSupportMultipleWindows(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setLoadsImagesAutomatically(!store.noImages());
        s.setBlockNetworkImage(store.noImages());
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);
        s.setTextZoom(store.textZoom());
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(
                "Mozilla/5.0 (Linux; Android 8.1.0; Nokia 8110 4G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36");
        CookieManager.getInstance().setAcceptCookie(true);
    }

    private void destroyWebView() {
        if (webView == null) return;
        try {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.clearHistory();
            binding.webContainer.removeAllViews();
            webView.destroy();
        } catch (Throwable ignored) { }
        webView = null;
    }

    private void submitUrlInput() {
        String raw = binding.urlInput.getText() == null ? "" : binding.urlInput.getText().toString().trim();
        if (raw.isEmpty()) return;
        openUrl(normalizeUrl(raw), false);
    }

    private String normalizeUrl(String raw) {
        String s = raw.trim();
        if (s.startsWith("http://") || s.startsWith("https://")) return s;
        if (!s.contains(" ") && s.contains(".") && !s.startsWith(".")) {
            return "https://" + s;
        }
        return Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q", s).build().toString();
    }

    private void openUrl(String url, boolean readerMode) {
        currentUrl = url;
        currentTitle = shortHost(url);
        binding.urlInput.setText(url);
        if (readerMode || !ensureWebView()) {
            loadReaderUrl(url, true);
            return;
        }
        viewMode = MODE_WEB;
        cancelReaderRequest();
        htmlInputFocused = false;
        binding.homeView.setVisibility(View.GONE);
        binding.readerScroll.setVisibility(View.GONE);
        binding.webContainer.setVisibility(View.VISIBLE);
        binding.cursorOverlay.setVisibility(cursorMode ? View.VISIBLE : View.GONE);
        binding.cursorOverlay.center();
        updateModeBadges();
        webView.onResume();
        webView.requestFocus();
        webView.loadUrl(url);
    }

    private void loadReaderUrl(String url, boolean pushStack) {
        cancelReaderRequest();
        int generation = readerGeneration;
        viewMode = MODE_READER;
        currentUrl = url;
        currentTitle = shortHost(url);
        htmlInputFocused = false;
        pageLoading = true;
        if (webView != null) {
            webView.stopLoading();
            webView.onPause();
        }
        if (pushStack && (readerStack.isEmpty() || !readerStack.get(readerStack.size() - 1).equals(url))) {
            readerStack.add(url);
        }
        binding.homeView.setVisibility(View.GONE);
        binding.webContainer.setVisibility(View.GONE);
        binding.cursorOverlay.setVisibility(View.GONE);
        binding.readerScroll.setVisibility(View.VISIBLE);
        binding.readerBody.setTextSize(store.readerSp());
        binding.readerTitle.setText(shortHost(url));
        binding.readerBody.setText(R.string.reader_loading);
        binding.progress.setVisibility(View.VISIBLE);
        binding.progress.setProgress(35);
        readerLinks = Collections.emptyList();
        updateModeBadges();

        readerRequest = readerExec.submit(() -> {
            try {
                ReaderParser.Page page = ReaderParser.fetch(url);
                runOnUiThread(() -> {
                    if (generation != readerGeneration || isFinishing()) return;
                    pageLoading = false;
                    currentUrl = page.finalUrl;
                    currentTitle = page.title;
                    readerLinks = page.links;
                    binding.titleBar.setText(page.title);
                    binding.readerTitle.setText(page.title);
                    binding.readerBody.setText(page.body);
                    binding.readerScroll.scrollTo(0, 0);
                    binding.progress.setVisibility(View.INVISIBLE);
                    store.recordHistory(currentTitle, currentUrl);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (generation != readerGeneration || isFinishing()) return;
                    pageLoading = false;
                    binding.progress.setVisibility(View.INVISIBLE);
                    binding.readerBody.setText(getString(R.string.reader_failed,
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                });
            }
        });
    }

    private void cancelReaderRequest() {
        readerGeneration++;
        if (readerRequest != null) readerRequest.cancel(true);
        readerRequest = null;
    }

    private void updateModeBadges() {
        if (viewMode == MODE_READER) {
            binding.modePill.setVisibility(View.VISIBLE);
            binding.modePill.setText(R.string.mode_reader);
            binding.softCenter.setText(R.string.open);
        } else if (viewMode == MODE_WEB) {
            binding.modePill.setVisibility(View.VISIBLE);
            binding.modePill.setText(cursorMode ? R.string.mode_cursor : R.string.mode_scroll);
            binding.softCenter.setText(cursorMode ? R.string.click : R.string.go);
            binding.cursorOverlay.setVisibility(cursorMode ? View.VISIBLE : View.GONE);
        }
    }

    // ==================== Virtual Cursor & Keypad Controls ====================

    private void clickAtCursor() {
        if (webView == null) return;
        float x = binding.cursorOverlay.cursorX();
        float y = binding.cursorOverlay.cursorY();
        binding.cursorOverlay.flashPress();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 45, MotionEvent.ACTION_UP, x, y, 0);
        webView.dispatchTouchEvent(down);
        webView.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        webView.postDelayed(this::probeHtmlInputFocus, 180);
    }

    private void probeHtmlInputFocus() {
        if (webView == null || viewMode != MODE_WEB) return;
        webView.evaluateJavascript(
                "(function(){var e=document.activeElement;return e&&(e.tagName==='INPUT'||e.tagName==='TEXTAREA'||e.isContentEditable)?'1':'0'})()",
                val -> htmlInputFocused = "\"1\"".equals(val));
    }

    private void blurHtmlInput() {
        htmlInputFocused = false;
        if (webView != null) {
            webView.evaluateJavascript(
                    "if(document.activeElement&&document.activeElement.blur)document.activeElement.blur();",
                    null);
        }
    }

    private void handleCenterAction() {
        if (viewMode == MODE_HOME) {
            if (binding.urlInput.hasFocus()) {
                submitUrlInput();
            } else {
                int pos = binding.bookmarkList.getSelectedItemPosition();
                if (pos >= 0 && pos < homeItems.size()) {
                    openUrl(homeItems.get(pos).url, false);
                }
            }
        } else if (viewMode == MODE_WEB) {
            if (cursorMode) clickAtCursor();
            else promptUrlDialog();
        } else if (viewMode == MODE_READER) {
            showReaderLinks();
        }
    }

    private void handleBackAction() {
        if (viewMode == MODE_WEB) {
            if (htmlInputFocused) {
                blurHtmlInput();
                return;
            }
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
                return;
            }
            showHome();
        } else if (viewMode == MODE_READER) {
            if (readerStack.size() > 1) {
                readerStack.remove(readerStack.size() - 1);
                loadReaderUrl(readerStack.get(readerStack.size() - 1), false);
            } else {
                readerStack.clear();
                showHome();
            }
        } else {
            finish();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        int action = event.getAction();

        // Left softkey (MENU) always opens Options (and blurs HTML input if focused)
        if (key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) {
                if (htmlInputFocused) blurHtmlInput();
                showOptionsMenu();
            }
            return true;
        }

        // Home page keypad shortcuts
        if (viewMode == MODE_HOME) {
            if (binding.urlInput.hasFocus()) {
                if ((key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER)
                        && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
                    if (action == KeyEvent.ACTION_UP && !event.isCanceled()) submitUrlInput();
                    return true;
                }
                if (key == KeyEvent.KEYCODE_DPAD_DOWN && action == KeyEvent.ACTION_DOWN && !homeItems.isEmpty()) {
                    binding.bookmarkList.requestFocus();
                    binding.bookmarkList.setSelection(0);
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
            if (key == KeyEvent.KEYCODE_DPAD_UP && action == KeyEvent.ACTION_DOWN
                    && binding.bookmarkList.getSelectedItemPosition() <= 0) {
                binding.urlInput.requestFocus();
                return true;
            }
            if (key >= KeyEvent.KEYCODE_1 && key <= KeyEvent.KEYCODE_9) {
                int idx = key - KeyEvent.KEYCODE_1;
                if (idx < homeItems.size()) {
                    if (action == KeyEvent.ACTION_UP && !event.isCanceled()) {
                        openUrl(homeItems.get(idx).url, false);
                    }
                    return true;
                }
            }
            if (key == KeyEvent.KEYCODE_0) {
                if (action == KeyEvent.ACTION_UP && !event.isCanceled()) binding.urlInput.requestFocus();
                return true;
            }
            if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_SOFT_RIGHT) {
                if (action == KeyEvent.ACTION_UP && !event.isCanceled()) finish();
                return true;
            }
            if (KeyNavigation.loopList(binding.bookmarkList, event)) return true;
            return super.dispatchKeyEvent(event);
        }

        // Back / Right softkey
        if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) handleBackAction();
            return true;
        }

        // While editing a page, leave text keys to the input method.
        if (viewMode == MODE_WEB && htmlInputFocused) {
            if ((key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_DPAD_CENTER)
                    && action == KeyEvent.ACTION_UP && webView != null) {
                webView.postDelayed(this::probeHtmlInputFocus, 200);
            }
            return super.dispatchKeyEvent(event);
        }

        // # opens Options in WebView / Reader modes
        if (key == KeyEvent.KEYCODE_POUND) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) showOptionsMenu();
            return true;
        }

        // 0 focuses URL / Search dialog
        if (key == KeyEvent.KEYCODE_0) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) promptUrlDialog();
            return true;
        }

        // 5 toggles WebView <-> Fast Reader mode
        if (key == KeyEvent.KEYCODE_5) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) toggleReaderMode();
            return true;
        }

        // 1 / 3 zoom out / zoom in
        if (key == KeyEvent.KEYCODE_1 || key == KeyEvent.KEYCODE_3) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) {
                adjustZoom(key == KeyEvent.KEYCODE_3 ? 10 : -10);
            }
            return true;
        }

        // 2 / 8 page up / page down
        if (key == KeyEvent.KEYCODE_2 || key == KeyEvent.KEYCODE_8) {
            if (action == KeyEvent.ACTION_DOWN) {
                int dir = key == KeyEvent.KEYCODE_8 ? 1 : -1;
                scrollPage(dir * Math.round(binding.contentFrame.getHeight() * 0.72f));
            }
            return true;
        }

        // * toggles Virtual Cursor <-> Scroll mode in WebView
        if (key == KeyEvent.KEYCODE_STAR && viewMode == MODE_WEB) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) {
                cursorMode = !cursorMode;
                updateModeBadges();
                notice(cursorMode ? R.string.toast_cursor : R.string.toast_scroll);
            }
            return true;
        }

        // D-pad movement & Center action
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (action == KeyEvent.ACTION_DOWN) {
                int repeat = event.getRepeatCount();
                float step = dp(repeat > 6 ? 26f : repeat > 2 ? 18f : 12f);
                if (viewMode == MODE_WEB && cursorMode && webView != null) {
                    float dx = key == KeyEvent.KEYCODE_DPAD_LEFT ? -step
                            : key == KeyEvent.KEYCODE_DPAD_RIGHT ? step : 0f;
                    float dy = key == KeyEvent.KEYCODE_DPAD_UP ? -step
                            : key == KeyEvent.KEYCODE_DPAD_DOWN ? step : 0f;
                    float[] over = binding.cursorOverlay.move(dx, dy);
                    if (over[0] != 0f || over[1] != 0f) {
                        webView.scrollBy(Math.round(over[0] * 1.6f), Math.round(over[1] * 1.6f));
                    }
                } else if (viewMode == MODE_WEB && webView != null) {
                    int s = Math.round(dp(36f));
                    int sx = key == KeyEvent.KEYCODE_DPAD_LEFT ? -s
                            : key == KeyEvent.KEYCODE_DPAD_RIGHT ? s : 0;
                    int sy = key == KeyEvent.KEYCODE_DPAD_UP ? -s
                            : key == KeyEvent.KEYCODE_DPAD_DOWN ? s : 0;
                    webView.scrollBy(sx, sy);
                } else if (viewMode == MODE_READER) {
                    int sy = key == KeyEvent.KEYCODE_DPAD_UP ? -Math.round(dp(40f))
                            : key == KeyEvent.KEYCODE_DPAD_DOWN ? Math.round(dp(40f)) : 0;
                    if (sy != 0) binding.readerScroll.smoothScrollBy(0, sy);
                }
            }
            return true;
        }

        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) handleCenterAction();
            return true;
        }

        return super.dispatchKeyEvent(event);
    }

    private void scrollPage(int dy) {
        if (viewMode == MODE_WEB && webView != null) {
            webView.scrollBy(0, dy);
        } else if (viewMode == MODE_READER) {
            binding.readerScroll.smoothScrollBy(0, dy);
        }
    }

    private void adjustZoom(int delta) {
        if (viewMode == MODE_READER) {
            float next = Math.max(11f, Math.min(20f, store.readerSp() + (delta > 0 ? 1.5f : -1.5f)));
            store.setReaderSp(next);
            binding.readerBody.setTextSize(next);
            Toast.makeText(this, getString(R.string.toast_zoom, Math.round(next / 14.5f * 100f)),
                    Toast.LENGTH_SHORT).show();
        } else if (webView != null) {
            int next = Math.max(60, Math.min(160, store.textZoom() + delta));
            store.setTextZoom(next);
            webView.getSettings().setTextZoom(next);
            Toast.makeText(this, getString(R.string.toast_zoom, next), Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleReaderMode() {
        if (currentUrl.isEmpty()) return;
        if (viewMode == MODE_READER) {
            openUrl(currentUrl, false);
        } else {
            loadReaderUrl(currentUrl, true);
        }
    }

    // ==================== Options, URL Dialog, Bookmarks & Links ====================

    private void promptUrlDialog() {
        input(getString(R.string.opt_url), getString(R.string.url_hint),
                currentUrl, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                getString(R.string.go), text -> {
                    String s = text == null ? "" : text.trim();
                    if (!s.isEmpty()) openUrl(normalizeUrl(s), viewMode == MODE_READER);
                });
    }

    private void showOptionsMenu() {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        labels.add(getString(R.string.opt_url));
        actions.add(this::promptUrlDialog);

        if (viewMode != MODE_HOME && !currentUrl.isEmpty()) {
            labels.add(getString(viewMode == MODE_READER ? R.string.opt_reader_off : R.string.opt_reader_on));
            actions.add(this::toggleReaderMode);

            if (viewMode == MODE_READER) {
                labels.add(getString(R.string.opt_links, readerLinks.size()));
                actions.add(this::showReaderLinks);
            }

            labels.add(getString(pageLoading ? R.string.opt_stop : R.string.opt_reload));
            actions.add(() -> {
                if (pageLoading) {
                    if (viewMode == MODE_READER) {
                        cancelReaderRequest();
                        binding.readerBody.setText(R.string.loading_stopped);
                    } else if (webView != null) webView.stopLoading();
                    pageLoading = false;
                    binding.progress.setVisibility(View.INVISIBLE);
                } else if (viewMode == MODE_READER) {
                    loadReaderUrl(currentUrl, false);
                } else if (webView != null) {
                    webView.reload();
                }
            });

            if (viewMode == MODE_WEB && webView != null && webView.canGoForward()) {
                labels.add(getString(R.string.opt_forward));
                actions.add(() -> webView.goForward());
            }

            boolean marked = store.isBookmarked(currentUrl);
            labels.add(getString(marked ? R.string.opt_bookmark_remove : R.string.opt_bookmark_add));
            actions.add(() -> {
                if (marked) {
                    store.removeBookmark(currentUrl);
                    notice(R.string.toast_bookmark_removed);
                } else {
                    store.addBookmark(currentTitle, currentUrl);
                    notice(R.string.toast_bookmarked);
                }
            });
        }

        labels.add(getString(R.string.opt_bookmarks));
        actions.add(this::showBookmarksAndHistory);

        boolean noImg = store.noImages();
        labels.add(getString(noImg ? R.string.opt_no_images_on : R.string.opt_no_images_off));
        actions.add(() -> {
            store.setNoImages(!noImg);
            applyWebSettings();
            if (viewMode == MODE_WEB && webView != null) webView.reload();
        });

        boolean adb = store.adBlock();
        labels.add(getString(adb ? R.string.opt_adblock_on : R.string.opt_adblock_off));
        actions.add(() -> store.setAdBlock(!adb));

        boolean js = store.jsEnabled();
        labels.add(getString(js ? R.string.opt_js_on : R.string.opt_js_off));
        actions.add(() -> {
            store.setJsEnabled(!js);
            applyWebSettings();
            if (viewMode == MODE_WEB && webView != null) webView.reload();
        });

        if (viewMode != MODE_HOME) {
            labels.add(getString(R.string.opt_home));
            actions.add(this::showHome);
        }

        labels.add(getString(R.string.opt_clear_data));
        actions.add(() -> {
            store.clearHistory();
            if (webView != null) {
                webView.clearCache(true);
                webView.clearHistory();
            }
            CookieManager.getInstance().removeAllCookies(null);
            notice(R.string.toast_cleared);
        });

        options(getString(cc.jaxy.oos.common.R.string.keypad_options),
                labels.toArray(new CharSequence[0]),
                actions.toArray(new Runnable[0]));
    }

    private void showBookmarksAndHistory() {
        List<BookmarkStore.Entry> all = new ArrayList<>();
        all.addAll(store.bookmarks());
        for (BookmarkStore.Entry h : store.history()) {
            boolean dup = false;
            for (BookmarkStore.Entry b : all) {
                if (b.url.equalsIgnoreCase(h.url)) { dup = true; break; }
            }
            if (!dup) all.add(h);
        }
        if (all.isEmpty()) return;
        CharSequence[] labels = new CharSequence[all.size()];
        Runnable[] cmds = new Runnable[all.size()];
        for (int i = 0; i < all.size(); i++) {
            BookmarkStore.Entry e = all.get(i);
            labels[i] = e.title;
            cmds[i] = () -> openUrl(e.url, viewMode == MODE_READER);
        }
        options(getString(R.string.opt_bookmarks), labels, cmds);
    }

    private void showReaderLinks() {
        if (readerLinks.isEmpty()) {
            notice(R.string.toast_no_links);
            return;
        }
        CharSequence[] labels = new CharSequence[readerLinks.size()];
        Runnable[] cmds = new Runnable[readerLinks.size()];
        for (int i = 0; i < readerLinks.size(); i++) {
            BookmarkStore.Entry e = readerLinks.get(i);
            labels[i] = e.title;
            cmds[i] = () -> loadReaderUrl(e.url, true);
        }
        options(getString(R.string.opt_links, readerLinks.size()), labels, cmds);
    }

    private static String shortHost(String url) {
        try {
            String host = Uri.parse(url).getHost();
            return host == null || host.isEmpty() ? url : host;
        } catch (Exception e) {
            return url;
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private final class BookmarkAdapter extends BaseAdapter {
        @Override public int getCount() { return homeItems.size(); }
        @Override public Object getItem(int position) { return homeItems.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            if (convertView instanceof LinearLayout) {
                row = (LinearLayout) convertView;
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                int hp = Math.round(dp(8));
                int vp = Math.round(dp(6));
                row.setPadding(hp, vp, hp, vp);

                TextView title = new TextView(MainActivity.this);
                title.setId(android.R.id.text1);
                title.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_primary));
                title.setTextSize(14f);
                title.setMaxLines(1);
                row.addView(title);

                TextView sub = new TextView(MainActivity.this);
                sub.setId(android.R.id.text2);
                sub.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_muted));
                sub.setTextSize(11.5f);
                sub.setMaxLines(1);
                row.addView(sub);
            }
            BookmarkStore.Entry e = homeItems.get(position);
            String prefix = position < 9 ? (position + 1) + "  " : "";
            ((TextView) row.findViewById(android.R.id.text1)).setText(prefix + e.title);
            ((TextView) row.findViewById(android.R.id.text2)).setText(shortHost(e.url));
            return row;
        }
    }
}
