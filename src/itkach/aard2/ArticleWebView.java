package itkach.aard2;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.util.AttributeSet;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

public class ArticleWebView extends SearchableWebView {

    public static final String LOCALHOST = Application.LOCALHOST;
    private final String styleSwitcherJs;

    String TAG = getClass().getSimpleName();

    private static final String PREF_TEXT_ZOOM = "textZoom";
    static final String PREF_REMOTE_CONTENT = "remoteContent";
    static final String PREF_REMOTE_CONTENT_ALWAYS = "always";
    static final String PREF_REMOTE_CONTENT_WIFI = "wifi";
    static final String PREF_REMOTE_CONTENT_NEVER = "never";

    Set<String> externalSchemes = new HashSet<String>(){
        {
            add("https");
            add("ftp");
            add("sftp");
            add("mailto");
            add("geo");
        }
    };

    void setOnPageStarted(Runnable onPageStarted) {
        this.onPageStarted = onPageStarted;
    }

    boolean isExternal(Uri uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();

        return scheme != null && (
                externalSchemes.contains(scheme) ||
                    (scheme.equals("http") && !host.equals(LOCALHOST)));
    }

    private SortedSet<String>   styleTitles  = new TreeSet<String>();

    private String              currentSlobId;
    private String              currentSlobUri;
    // The style resolved for the page as it was loaded (baked into its request
    // URL server-side). Used to tell whether learning the page's declared styles
    // changes the resolution - see setStyleTitles. Main thread only.
    private String              appliedStyleTitle;
    private ConnectivityManager connectivityManager;

    boolean forceLoadRemoteContent;
    // Run when the WebView starts loading a new page, not for jumps within one.
    private Runnable onPageStarted;

    @JavascriptInterface
    public void setStyleTitles(String[] titles) {
        Log.d(TAG, String.format("Got %d style titles", titles.length));
        if (titles.length == 0) {
            return;
        }
        SortedSet newStyleTitlesSet = new TreeSet<String>(Arrays.asList(titles));
        if (!this.styleTitles.equals(newStyleTitlesSet)) {
            this.styleTitles = newStyleTitlesSet;
            saveAvailableStylesPref(this.styleTitles);
            // The first article from a dictionary is served in the style resolved
            // against an empty available-styles set (this is what populates it), so
            // an "Auto" page in the dark UI comes up in Default rather than the
            // dictionary's night style. Now that the styles are known, re-resolve
            // and re-apply if that changed the answer. Gated on an actual change so
            // the common case - and every load where the set was already known -
            // doesn't reflow (see onPageStarted). Posted: this runs off the UI
            // thread (a JavaScript bridge callback).
            post(() -> {
                String resolved = getPreferredStyle();
                if (!resolved.equals(appliedStyleTitle)) {
                    appliedStyleTitle = resolved;
                    setStyle(resolved);
                }
            });
        }

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            for (String title : titles) {
                Log.d(TAG, title);
            }
        }
    }

    public ArticleWebView(Context context) {
        this(context, null);
    }

    public ArticleWebView(Context context, AttributeSet attrs) {
        super(context, attrs);

        // No setWebContentsDebuggingEnabled: WebView already turns web contents
        // debugging on for debuggable (debug) builds, and a release build has no
        // business exposing DevTools.

        connectivityManager = (ConnectivityManager) context
                .getSystemService(Context.CONNECTIVITY_SERVICE);

        styleSwitcherJs = Application.jsStyleSwitcher;

        WebSettings settings = this.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);

        this.addJavascriptInterface(this, "$SLOB");

        this.setWebViewClient(new WebViewClient() {

            byte[] noBytes = new byte[0];

            Map<String, List<Long>> times = new HashMap<String, List<Long>>();

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                Log.d(TAG, "onPageStarted: " + url);
                if (onPageStarted != null) {
                    onPageStarted.run();
                }
                if (url.startsWith("about:")) {
                    return;
                }
                if (times.containsKey(url)) {
                    Log.d(TAG, "onPageStarted: already ready seen " + url);
                    times.get(url).add(System.currentTimeMillis());
                    return;
                }
                else {
                    List<Long> tsList = new ArrayList<Long>();
                    tsList.add(System.currentTimeMillis());
                    times.put(url, tsList);
                    // Only injects $styleSwitcher itself (needed so
                    // onPageFinished below can ask it what styles this
                    // page declares) - does NOT re-apply a style. The
                    // canned style is already correctly active from the
                    // very first byte the server sent (see Slobber's
                    // StylePreference/Application.getUrl(Blob)); calling
                    // $styleSwitcher.setStyle() again here would toggle
                    // stylesheets' disabled state pointlessly, forcing an
                    // avoidable reflow shortly after the page already
                    // rendered correctly - which is visible as a jump in
                    // the surrounding native UI (the action bar), not just
                    // inside the WebView's own content.
                    view.evaluateJavascript(styleSwitcherJs, null);
                }

            }

            @Override
            public void onPageFinished(WebView view, String url) {
                Log.d(TAG, "onPageFinished: " + url);
                if (url.startsWith("about:")) {
                    return;
                }
                if (times.containsKey(url)) {
                    List<Long> tsList = times.get(url);
                    long ts = tsList.remove(tsList.size() - 1);
                    Log.d(TAG, "onPageFinished: finished: " + url + " in " + (System.currentTimeMillis() - ts));
                    if (tsList.isEmpty()) {
                        Log.d(TAG, "onPageFinished: really done with " + url);
                        times.remove(url);
                    }
                }
                else {
                    Log.w(TAG, "onPageFinished: Unexpected page finished event for " + url);
                }
                // Both canned and user styles are already correctly active from
                // the very first byte the server sent - Slobber applies the
                // ?style= preference server-side, selecting a built-in alternate
                // and/or linking the user stylesheet (see
                // Application.getUrl(Blob) / StylePreference / /user-styles). So
                // nothing needs to be (re-)applied here; this only discovers the
                // page's declared style titles for the picker dialog.
                view.evaluateJavascript(styleSwitcherJs +
                        ";$SLOB.setStyleTitles($styleSwitcher.getTitles())", null);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                // First pixels of the new page are up - the earliest point the
                // computed style is real and painted, so measure and cache the
                // colors the page actually paints here (onPageFinished is later;
                // the pre-load placeholder in updateBackgrounColor is earlier and
                // has only the style name to go on).
                if (url == null || url.startsWith("about:")) {
                    return;
                }
                probeColors();
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                Uri parsed;
                try {
                    parsed = Uri.parse(url);
                } catch (Exception e) {
                    Log.d(TAG, "Failed to parse url: " + url, e);
                    return super.shouldInterceptRequest(view, url);
                }
                if (parsed.isRelative()) {
                    return null;
                }
                String host = parsed.getHost();
                if (host == null || host.toLowerCase(Locale.ROOT).equals(LOCALHOST)) {
                    return null;
                }
                if (allowRemoteContent()) {
                    return null;
                }
                return new WebResourceResponse("text/plain", "UTF-8",
                        new ByteArrayInputStream(noBytes));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    final String url) {
                Log.d(TAG, String.format("shouldOverrideUrlLoading: %s (current %s)",
                        url, view.getUrl()));

                Uri uri = Uri.parse(url);
                String scheme = uri.getScheme();
                String host = uri.getHost();

                if (isExternal(uri)) {
                    Intent browserIntent = new Intent(Intent.ACTION_VIEW, uri);
                    try {
                        getContext().startActivity(browserIntent);
                    } catch (ActivityNotFoundException e) {
                        // E.g. a mailto: or geo: link with no mail or maps app installed.
                        Log.d(TAG, "No activity to view " + uri, e);
                        Toast.makeText(getContext(), R.string.msg_no_activity_to_open_link,
                                Toast.LENGTH_LONG).show();
                    }
                    return true;
                }

                String fragment = uri.getFragment();
                if (fragment != null ) {
                    Uri current = Uri.parse(view.getUrl());
                    Log.d(TAG, "shouldOverrideUrlLoading URL with fragment: " + url);
                    if (scheme.equals(current.getScheme()) &&
                            host.equals(current.getHost()) &&
                            uri.getPort() == current.getPort() &&
                            uri.getPath().equals(current.getPath())) {
                        Log.d(TAG, "NOT overriding loading of same page link " + url);
                        return false;
                    }
                }

                if (scheme.equals("http") && host.equals(LOCALHOST) && uri.getQueryParameter("blob") == null) {
                    Intent intent = new Intent(getContext(), ArticleCollectionActivity.class);
                    intent.setData(uri);
                    getContext().startActivity(intent);
                    Log.d(TAG, "Overriding loading of " + url);
                    return true;
                }
                Log.d(TAG, "NOT overriding loading of " + url);
                return false;
            }
        });

        this.setOnLongClickListener(new OnLongClickListener(){

            @Override
            public boolean onLongClick(View view) {
                WebView.HitTestResult hitTestResult = getHitTestResult();
                int resultType= hitTestResult.getType();
                Log.d(TAG, String.format(
                        "Long tap on element %s (%s)",
                        resultType,
                        hitTestResult.getExtra()));
                if (resultType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                        resultType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    String url = hitTestResult.getExtra();
                    Uri uri = Uri.parse(url);
                    if (isExternal(uri)) {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("text/plain");
                        share.addFlags(Intent.FLAG_ACTIVITY_CLEAR_WHEN_TASK_RESET);
                        share.putExtra(Intent.EXTRA_TEXT, url);
                        getContext().startActivity(Intent.createChooser(share, "Share Link"));
                        return true;
                    }
                }
                return false;
            }
        });

        applyTextZoomPref();
    }

    boolean allowRemoteContent() {
        if (forceLoadRemoteContent) {
            return true;
        }
        SharedPreferences prefs = this.prefs();
        String prefValue = prefs.getString(PREF_REMOTE_CONTENT, PREF_REMOTE_CONTENT_WIFI);
        if (prefValue.equals(PREF_REMOTE_CONTENT_ALWAYS)) {
            return true;
        }
        if (prefValue.equals(PREF_REMOTE_CONTENT_NEVER)) {
            return false;
        }
        if (prefValue.equals(PREF_REMOTE_CONTENT_WIFI)) {
            // The "When on Wi-Fi" option is really about not paying for data, and
            // Wi-Fi is only a proxy for that - a phone on a mobile hotspot is on
            // Wi-Fi but still metered. So implement it as "when unmetered", which
            // is what the user means: it skips a metered hotspot (correctly, even
            // though that's Wi-Fi) and honours any network the user has manually
            // marked metered in system settings.
            return !connectivityManager.isActiveNetworkMetered();
        }
        return false;
    }

    // The styles that can be picked, as saveStylePref takes them: the
    // document's own built-in styles first, then the default look
    // (Application.STYLE_DEFAULT) and Auto (null), then the user's own styles
    // last.
    String[] getAvailableStyles() {
        List<String> names = new ArrayList<String>(styleTitles);
        names.add(Application.STYLE_DEFAULT);
        names.add(null);
        List<String> userStyles = new ArrayList<String>(getApplication().userStyleNames());
        Util.sort(userStyles);
        names.addAll(userStyles);
        return names.toArray(new String[names.size()]);
    }

    // Applies a style in place (the picker's live preview), the client-side twin
    // of Slobber's server-side application on load. A user style: link its
    // stylesheet from /user-styles and drop the document's built-in alternates
    // (setStyle("")). A built-in one: remove any user link and enable that
    // alternate. Either way the CSS itself comes from the server - the injected
    // <link> is fetched by the WebView - so no CSS text passes through here.
    private void setStyle(String styleTitle) {
        boolean userStyle = getApplication().isUserStyle(styleTitle);
        String userHref = userStyle ? "/user-styles/" + Uri.encode(styleTitle) : "";
        String cannedTitle = userStyle ? "" : styleTitle;
        // Each script is a function expression; invoke it with its value as a
        // JSON-quoted argument, so a style name with an apostrophe or other
        // special character (e.g. a user file "Bob's.css") can't break the injected
        // JS. Both run in one evaluateJavascript, so a syntax error would drop the
        // whole switch.
        String js = String.format("%s(%s);%s(%s);",
                Application.jsSetUserStyle, JSONObject.quote(userHref),
                Application.jsSetCannedStyle, JSONObject.quote(cannedTitle));
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, js);
        }
        this.evaluateJavascript(js, null);
    }

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(Application.ARTICLE_VIEW_PREF, Activity.MODE_PRIVATE);
    }

    void applyTextZoomPref() {
        SharedPreferences prefs = prefs();
        int textZoom = prefs.getInt(PREF_TEXT_ZOOM, 100);
        WebSettings settings = getSettings();
        settings.setTextZoom(textZoom);
    }

    private void saveTextZoomPref() {
        SharedPreferences prefs = prefs();
        int textZoom = getSettings().getTextZoom();
        SharedPreferences.Editor e = prefs.edit();
        e.putInt(PREF_TEXT_ZOOM, textZoom);
        boolean success = e.commit();
        if (!success) {
            Log.w(TAG, "Failed to save article view text zoom pref");
        }
    }

    private String getCurrentSlobId() {
        return currentSlobId;
    }

    private void saveAvailableStylesPref(Set<String> styleTitles) {
        if (currentSlobUri == null) {
            Log.w(TAG, "Can't save article view available styles pref - slob uri is null");
            return;
        }
        SharedPreferences prefs = prefs();
        SharedPreferences.Editor editor = prefs.edit();
        editor.putStringSet(Application.PREF_STYLE_AVAILABLE + currentSlobUri, styleTitles);
        boolean success = editor.commit();
        if (!success) {
            Log.w(TAG, "Failed to save article view available styles pref");
        }
    }

    private void loadAvailableStylesPref() {
        if (currentSlobUri == null) {
            Log.w(TAG, "Can't load article view available styles pref - slob uri is null");
            return;
        }
        SharedPreferences prefs = prefs();
        Log.d(TAG, "Available styles before pref load: " + styleTitles.size());
        styleTitles = new TreeSet(
                prefs.getStringSet(Application.PREF_STYLE_AVAILABLE + currentSlobUri,
                        Collections.EMPTY_SET));
        Log.d(TAG, "Loaded available styles: " + styleTitles.size());
    }

    // Saves the style picked for the current dictionary; null for Auto.
    void saveStylePref(String styleTitle) {
        if (currentSlobUri == null) {
            Log.w(TAG, "Can't save article view style pref - slob uri is null");
            return;
        }
        SharedPreferences prefs = prefs();
        String prefName = Application.PREF_STYLE + currentSlobUri;
        SharedPreferences.Editor editor = prefs.edit();
        if (styleTitle == null) {
            editor.remove(prefName);
        } else {
            editor.putString(prefName, styleTitle);
        }
        boolean success = editor.commit();
        if (!success) {
            Log.w(TAG, "Failed to save article view style pref");
        }
    }

    @JavascriptInterface
    public String getPreferredStyle() {
        if (currentSlobUri == null) {
            return Application.STYLE_DEFAULT;
        }
        // Application.resolveStyleTitle() re-reads the same
        // SharedPreferences data this instance's styleTitles/currentSlobUri
        // are themselves sourced from (setStyleTitles() persists them
        // synchronously - see saveAvailableStylesPref()) - so delegating
        // here instead of resolving locally can't observe stale data.
        String result = getApplication().resolveStyleTitle(currentSlobUri);
        Log.d(TAG, "getPreferredStyle() will return " + result);
        return result;
    }

    @JavascriptInterface
    public String exportStyleSwitcherAs() {
        return "$styleSwitcher";
    }

    @JavascriptInterface
    public void onStyleSet(String title) {
        Log.d(TAG, "Style set! " + title);
    }

    void applyStylePref() {
        String styleTitle = getPreferredStyle();
        this.setStyle(styleTitle);
    }

    int getTextZoom() {
        return getSettings().getTextZoom();
    }

    void setTextZoom(int zoom) {
        getSettings().setTextZoom(Math.max(40, Math.min(200, zoom)));
        saveTextZoomPref();
    }

    void resetTextZoom() {
        getSettings().setTextZoom(100);
        saveTextZoomPref();
    }


    @Override
    public void loadUrl(String url, Map<String, String> additionalHttpHeaders) {
        beforeLoadUrl(url);
        super.loadUrl(url, additionalHttpHeaders);
    }

    @Override
    public void loadUrl(String url) {
        beforeLoadUrl(url);
        super.loadUrl(url);
    }

    private void beforeLoadUrl(String url) {
        setCurrentSlobIdFromUrl(url);
        if (!url.startsWith("javascript:")) {
            updateBackgrounColor();
        }
    }

    // The WebView's own background shows through before the page's style paints
    // (and after, wherever the style sets no background), so it is preset to the
    // color the page is expected to paint, to avoid a flash of the wrong one.
    // That color is the one this dictionary+style was actually measured to paint
    // last time (probeColors below caches it per style, keyed on the UI theme
    // too). The very first time a dictionary+style is shown there's no
    // measurement yet, so fall back to the cheap prior - dark if the style's name
    // says "night"/"dark", else white - which that first load's probe then
    // replaces with the real color for next time.
    private void updateBackgrounColor() {
        String preferredStyle = getPreferredStyle();
        appliedStyleTitle = preferredStyle;
        int[] cached = getApplication().getStyleColors(currentSlobUri, preferredStyle);
        int color = cached != null ? cached[0]
                : (Application.isDarkStyleTitle(preferredStyle) ? Color.BLACK : Color.WHITE);
        setBackgroundColor(color);
    }

    // Measures the colors the page actually painted (probecolors.js reads them
    // from the real CSS engine) and caches them for this dictionary+style. Runs
    // at first paint (onPageCommitVisible); the cache is self-healing, so a style
    // edit costs at most one stale placeholder before the next probe corrects it.
    private void probeColors() {
        final String slobUri = currentSlobUri;
        if (slobUri == null) {
            return;
        }
        final String styleTitle = getPreferredStyle();
        evaluateJavascript(Application.jsProbeColors, value ->
                getApplication().cacheProbedColors(slobUri, styleTitle, value));
    }

    private Application getApplication() {
        return (Application)((Activity)getContext()).getApplication();
    }

    // Volume-key page scrolling. The framework's WebView.pageDown/pageUp move
    // only a partial page and animate through the scroller's gentle easing, which
    // feels short and sluggish; these replace them with a full-page move and a
    // brief, snappy animation. See ArticleCollectionActivity's key handlers.
    private static final float PAGE_FRACTION = 0.92f;  // one screen, small overlap
    private static final int   PAGE_SCROLL_MS = 150;

    private ValueAnimator scrollAnim;

    // Scroll one page (down if true, up otherwise). Returns false when already at
    // that edge, so the caller can page to the adjacent article instead.
    public boolean pageScroll(boolean down) {
        int dir = down ? 1 : -1;
        if (!canScrollVertically(dir)) {
            return false;
        }
        animateScrollBy(dir * (int) (getHeight() * PAGE_FRACTION));
        return true;
    }

    // Jump straight to the top (used by the scroll-to-top button).
    public void scrollToTop() {
        cancelScrollAnim();
        scrollTo(getScrollX(), 0);
    }


    private int maxScrollY() {
        return Math.max(0, computeVerticalScrollRange() - getHeight());
    }

    private void animateScrollBy(int dy) {
        cancelScrollAnim();
        int from = getScrollY();
        int to = Math.max(0, Math.min(from + dy, maxScrollY()));
        if (to == from) {
            return;
        }
        scrollAnim = ValueAnimator.ofInt(from, to);
        scrollAnim.setDuration(PAGE_SCROLL_MS);
        scrollAnim.setInterpolator(new DecelerateInterpolator());
        scrollAnim.addUpdateListener(a ->
                scrollTo(getScrollX(), (int) a.getAnimatedValue()));
        scrollAnim.start();
    }

    private void cancelScrollAnim() {
        if (scrollAnim != null && scrollAnim.isRunning()) {
            scrollAnim.cancel();
        }
    }

    private void setCurrentSlobIdFromUrl(String url) {
        if (!url.startsWith("javascript:")) {
            Uri uri = Uri.parse(url);
            BlobDescriptor bd = BlobDescriptor.fromUri(uri);
            if (bd != null) {
                currentSlobId = bd.slobId;
                currentSlobUri = getApplication().getSlobURI(currentSlobId);
                loadAvailableStylesPref();
            }
            else {
                currentSlobId = null;
                currentSlobUri = null;
            }
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, String.format("currentSlobId set from url %s to %s, uri %s",
                        url, currentSlobId, currentSlobUri));
            }
        }
    }

}
