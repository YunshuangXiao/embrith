/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BrowserActivity: a minimal browser for reading web novels: address bar, bookmarks, horizontal page turning like a book. */
package com.embrith.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URLEncoder;
import java.util.ArrayList;

/**
 * Minimal browser, laid out like Safari: a rounded address pill on top (host only while not edited), a toolbar at the bottom.
 * The page is laid out in CSS columns (one screen = one column), so a page turn is a horizontal jump of one screen width:
 * tap the left third = previous page, the right third = next page, a horizontal swipe does the same. The middle third and the
 * bars work as usual. Bookmarks are kept in the preferences, no history. Animated images and video are not loaded.
 * This is a package of its own: WebView refuses to run in KindleHome (device protected storage).
 */
public class BrowserActivity extends Activity {
    private static final String KEY_MARKS = "br_marks";   // lines of: title TAB url
    private static final String KEY_LAST = "br_last";
    private static final String KEY_COLS = "br_cols";
    private static final String SEARCH = "https://m.baidu.com/s?word=";
    private static final String CTL_DIR = "/dev/kdisp/ctl";
    private static final int GRAY = 0xFF999999;
    // resources that are never fetched: animated images and video / streaming containers
    private static final String[] BLOCKED = { ".gif", ".apng", ".mp4", ".webm", ".m3u8", ".mov", ".avi", ".flv", ".mkv", ".m4v",
            ".mpd", ".m4s" };

    // hide whatever is left of media elements; always injected
    private static final String CSS_MEDIA = "video,audio,source,img[src*=\".gif\"],img[src*=\".GIF\"]{display:none!important}";
    // one column per screen: column width + gap = 100vw, so page k starts at scrollX = k * innerWidth
    private static final String CSS_COLS = "html{width:100vw!important;height:100vh!important;overflow:hidden!important}"
            + "body{width:92vw!important;height:100vh!important;margin:0 0 0 4vw!important;padding:0!important;"
            + "column-width:92vw;column-gap:8vw;column-fill:auto;overflow:visible!important}"
            + "img,iframe,table,pre{max-width:100%!important}";

    private WebView web;
    private EditText url;
    private TextView reloadBtn, backBtn, fwdBtn, colsBtn, notice;
    private SharedPreferences sp;
    private boolean cols;
    private boolean loading;
    private View rootView;     // takes the focus when the address bar lets go of it (the keyboard goes away with it)
    private String cur = "";   // address of the page shown

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("browser", Context.MODE_PRIVATE);
        cols = sp.getBoolean(KEY_COLS, true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setFocusableInTouchMode(true);   // so that the address bar is not the first view to get the focus (it would open the keyboard)
        rootView = root;
        root.setPadding(0, dp(20), 0, 0);   // keep clear of the top edge swipe

        // top: address pill = text field + reload / stop
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(android.view.Gravity.CENTER_VERTICAL);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(0xFFEEEEEE);
        frame.setStroke(dp(1), Color.BLACK);
        frame.setCornerRadius(dp(22));
        pill.setBackground(frame);
        pill.setPadding(dp(14), 0, dp(4), 0);
        url = new EditText(this);
        url.setSingleLine(true);
        url.setTextColor(Color.BLACK);
        url.setHintTextColor(GRAY);
        url.setHint("搜索或输入网址");
        url.setTextSize(16);
        url.setGravity(android.view.Gravity.CENTER);
        url.setBackground(null);
        url.setSelectAllOnFocus(true);
        url.setPadding(0, dp(8), 0, dp(8));
        url.setImeOptions(EditorInfo.IME_ACTION_GO);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        url.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) { go(); return true; }
        });
        url.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                url.setText(has ? cur : hostOf(cur));
                if (has) url.selectAll();
                reloadBtn.setText(has ? "取消" : (loading ? "停止" : "刷新"));   // while typing the button closes the keyboard
            }
        });
        pill.addView(url, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        reloadBtn = button("刷新", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (url.hasFocus()) dismissKeyboard();
                else if (loading) web.stopLoading();
                else if (cur.length() > 0) web.reload();
            }
        });
        reloadBtn.setTextSize(15);
        pill.addView(reloadBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        pl.setMargins(dp(10), dp(4), dp(10), dp(6));
        root.addView(pill, pl);

        web = new WebView(this);
        web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);   // 119 was verified to draw only with the software layer
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(false);   // layout width = screen width, so 100vw is the screen
        s.setLoadWithOverviewMode(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                return !(u.startsWith("http://") || u.startsWith("https://"));   // other schemes are not opened
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest q) {
                if (!q.isForMainFrame() && isBlocked(q.getUrl())) {
                    return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap icon) {
                setLoading(true);
                showUrl(u);
            }
            @Override public void onPageFinished(WebView v, String u) {
                v.evaluateJavascript(inject(), null);
                setLoading(false);
                showUrl(u);
                sp.edit().putString(KEY_LAST, u).apply();
            }
            @Override public void doUpdateVisitedHistory(WebView v, String u, boolean reload) {
                backBtn.setTextColor(v.canGoBack() ? Color.BLACK : GRAY);
                fwdBtn.setTextColor(v.canGoForward() ? Color.BLACK : GRAY);
            }
        });
        web.setOnTouchListener(new TurnTouch());
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // the old WebView (Chromium 52) draws nothing on this device: say so instead of showing a white page
        notice = new TextView(this);
        notice.setText("当前系统 WebView 版本过旧, 无法显示网页.\n请在设置中切换到新版 WebView 后重试.");
        notice.setTextColor(Color.BLACK);
        notice.setTextSize(18);
        notice.setGravity(android.view.Gravity.CENTER);
        notice.setPadding(dp(24), dp(24), dp(24), dp(24));
        notice.setVisibility(View.GONE);
        root.addView(notice, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // bottom: toolbar with a top border
        View line = new View(this);
        line.setBackgroundColor(Color.BLACK);
        root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        backBtn = button("后退", new View.OnClickListener() {
            @Override public void onClick(View v) { if (web.canGoBack()) web.goBack(); }
        });
        fwdBtn = button("前进", new View.OnClickListener() {
            @Override public void onClick(View v) { if (web.canGoForward()) web.goForward(); }
        });
        colsBtn = button(colsText(), new View.OnClickListener() {
            @Override public void onClick(View v) {
                cols = !cols;
                sp.edit().putBoolean(KEY_COLS, cols).apply();
                colsBtn.setText(colsText());
                if (cur.length() > 0) web.reload();
            }
        });
        backBtn.setTextColor(GRAY);
        fwdBtn.setTextColor(GRAY);
        tools.addView(backBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        tools.addView(fwdBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        tools.addView(button("收藏", new View.OnClickListener() {
            @Override public void onClick(View v) { addMark(); }
        }), new LinearLayout.LayoutParams(0, dp(52), 1f));
        tools.addView(button("书签", new View.OnClickListener() {
            @Override public void onClick(View v) { showMarks(); }
        }), new LinearLayout.LayoutParams(0, dp(52), 1f));
        tools.addView(colsBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        root.addView(tools);
        setContentView(root);
        root.requestFocus();   // the address bar only gets the focus when it is tapped (or on the first run, below)

        if (isOldWebView()) {
            web.setVisibility(View.GONE);
            notice.setVisibility(View.VISIBLE);
            return;
        }
        String start = getIntent() != null ? getIntent().getDataString() : null;
        if (start == null) start = sp.getString(KEY_LAST, null);
        if (start != null) web.loadUrl(start);
        else url.requestFocus();   // first run: no home page, the address bar waits for input
    }

    private String colsText() {
        return cols ? "分栏:开" : "分栏:关";
    }

    /** Chromium major version from the user agent; below 100 = the old system WebView. */
    private boolean isOldWebView() {
        String ua = web.getSettings().getUserAgentString();
        int i = ua == null ? -1 : ua.indexOf("Chrome/");
        if (i < 0) return false;
        int j = i + 7, k = j;
        while (k < ua.length() && Character.isDigit(ua.charAt(k))) k++;
        try {
            return Integer.parseInt(ua.substring(j, k)) < 100;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isBlocked(Uri u) {
        String p = u.getPath();
        if (p == null) return false;
        p = p.toLowerCase();
        for (String ext : BLOCKED) if (p.endsWith(ext)) return true;
        return false;
    }

    /** Script run after every page load: hide media, and lay the page out in columns when paging is on. */
    private String inject() {
        String css = CSS_MEDIA + (cols ? CSS_COLS : "");
        return "(function(){var s=document.getElementById('emb_cols');"
                + "if(!s){s=document.createElement('style');s.id='emb_cols';(document.head||document.documentElement).appendChild(s);}"
                + "s.textContent='" + css + "';window.scrollTo(0,0);})()";
    }

    private static String hostOf(String u) {
        if (u == null || u.length() == 0) return "";
        String h = Uri.parse(u).getHost();
        if (h == null) return u;
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    private void showUrl(String u) {
        if (u != null) cur = u;
        if (!url.hasFocus()) url.setText(hostOf(cur));
    }

    private void setLoading(boolean on) {
        loading = on;
        if (!url.hasFocus()) reloadBtn.setText(on ? "停止" : "刷新");
    }

    /** Close the keyboard and take the focus away from the address bar (its text goes back to the host name). */
    private void dismissKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(url.getWindowToken(), 0);
        url.clearFocus();
        rootView.requestFocus();
    }

    private TextView button(String text, View.OnClickListener l) {
        Button v = new Button(this);
        v.setText(text);
        v.setAllCaps(false);
        v.setTextColor(Color.BLACK);
        v.setTextSize(17);
        v.setBackground(null);
        v.setStateListAnimator(null);
        v.setMinHeight(0);
        v.setMinimumHeight(0);
        v.setMinWidth(0);
        v.setMinimumWidth(0);
        v.setPadding(dp(10), 0, dp(10), 0);
        v.setOnClickListener(l);
        return v;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** Address bar: a full address is opened, something with a dot and no space gets http://, anything else is searched. */
    private void go() {
        String s = url.getText().toString().trim();
        if (s.length() == 0) return;
        String target;
        if (s.startsWith("http://") || s.startsWith("https://")) target = s;
        else if (s.indexOf('.') > 0 && s.indexOf(' ') < 0) target = "http://" + s;
        else {
            try { target = SEARCH + URLEncoder.encode(s, "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { return; }
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(url.getWindowToken(), 0);
        url.clearFocus();
        web.requestFocus();
        if (web.getVisibility() == View.VISIBLE) web.loadUrl(target);
    }

    /** Tell the display side a page turn is coming (ctl/turn, same format as the reader of KindleHome); no access = no hint. */
    private void turnHint(boolean next) {
        try {
            File tmp = new File(CTL_DIR, "turn.app");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            try {
                w.write(System.currentTimeMillis() + (next ? " N" : " P") + "\n");
            } finally {
                w.close();
            }
            tmp.setReadable(true, false);
            tmp.setWritable(true, false);
            tmp.renameTo(new File(CTL_DIR, "turn"));
        } catch (IOException e) {
            // the control directory is missing or not writable: the display side decides by itself
        }
    }

    /** Page turn: d = -1 previous, +1 next. The script returns -1 / 1 at the first / last page, else 0 after the jump. */
    private void turn(final int d) {
        String js = cols
                ? "(function(d){if(!document.documentElement)return 0;var w=window.innerWidth;var m=Math.ceil(document.documentElement.scrollWidth/w)-1;"
                + "var x=Math.round(window.scrollX/w)+d;if(x<0)return -1;if(x>m)return 1;window.scrollTo(x*w,0);return 0;})(" + d + ")"
                : "(function(d){if(!document.documentElement)return 0;var h=window.innerHeight;var m=document.documentElement.scrollHeight-h;var y=window.scrollY;"
                + "if(d<0&&y<=0)return -1;if(d>0&&y>=m-1)return 1;"
                + "window.scrollTo(0,Math.max(0,Math.min(m,y+d*Math.round(h*0.9))));return 0;})(" + d + ")";
        web.evaluateJavascript(js, new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if ("-1".equals(v)) toast("已经是第一页");
                else if ("1".equals(v)) toast("已经是最后一页");
                else turnHint(d > 0);
            }
        });
    }

    /** Taps in the side thirds and horizontal swipes turn the page; vertical scrolling is blocked; the middle third is a normal tap. */
    private final class TurnTouch implements View.OnTouchListener {
        private float x0, y0;
        private boolean moved, swallow;
        private final int slop = ViewConfiguration.get(BrowserActivity.this).getScaledTouchSlop();

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            int w = v.getWidth();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    swallow = url.hasFocus();
                    if (swallow) {   // the first touch on the page only closes the keyboard (no page turn, no click)
                        dismissKeyboard();
                        return true;
                    }
                    x0 = e.getX();
                    y0 = e.getY();
                    moved = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (swallow) return true;
                    if (Math.abs(e.getX() - x0) > slop || Math.abs(e.getY() - y0) > slop) moved = true;
                    return true;   // the page never scrolls by itself
                case MotionEvent.ACTION_UP: {
                    if (swallow) { swallow = false; return true; }
                    float dx = e.getX() - x0, dy = e.getY() - y0;
                    if (moved) {
                        if (Math.abs(dx) > w / 6 && Math.abs(dx) > Math.abs(dy)) turn(dx < 0 ? 1 : -1);
                        e.setAction(MotionEvent.ACTION_CANCEL);   // the page must not see this as a click
                        return false;
                    }
                    if (e.getX() < w / 3f) { turn(-1); e.setAction(MotionEvent.ACTION_CANCEL); return false; }
                    if (e.getX() > w * 2f / 3f) { turn(1); e.setAction(MotionEvent.ACTION_CANCEL); return false; }
                    return false;
                }
                default:
                    return false;
            }
        }
    }

    // ---- bookmarks

    private ArrayList<String[]> marks() {
        ArrayList<String[]> out = new ArrayList<String[]>();
        for (String line : sp.getString(KEY_MARKS, "").split("\n")) {
            int i = line.indexOf('\t');
            if (i > 0 && i < line.length() - 1) out.add(new String[] { line.substring(0, i), line.substring(i + 1) });
        }
        return out;
    }

    private void saveMarks(ArrayList<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] m : list) sb.append(m[0]).append('\t').append(m[1]).append('\n');
        sp.edit().putString(KEY_MARKS, sb.toString()).commit();
    }

    private void addMark() {
        String u = web.getUrl();
        if (u == null) return;
        ArrayList<String[]> list = marks();
        for (String[] m : list) {
            if (m[1].equals(u)) { toast("已在书签中"); return; }
        }
        String t = web.getTitle();
        if (t == null || t.trim().length() == 0) t = u;
        list.add(new String[] { t.replace('\t', ' ').replace('\n', ' ').trim(), u });
        saveMarks(list);
        toast("已收藏");
    }

    private void showMarks() {
        final ArrayList<String[]> list = marks();
        if (list.isEmpty()) { toast("还没有书签"); return; }
        CharSequence[] names = new CharSequence[list.size()];
        for (int i = 0; i < names.length; i++) names[i] = list.get(i)[0];
        new AlertDialog.Builder(this).setTitle("书签").setItems(names, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) { markMenu(list, which); }
        }).show();
    }

    private void markMenu(final ArrayList<String[]> list, final int which) {
        new AlertDialog.Builder(this).setTitle(list.get(which)[0]).setItems(new CharSequence[] { "打开", "删除" },
                new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int k) {
                if (k == 0) web.loadUrl(list.get(which)[1]);
                else { list.remove(which); saveMarks(list); }
            }
        }).show();
    }

    @Override
    public void onBackPressed() {
        if (url.hasFocus()) dismissKeyboard();
        else if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
