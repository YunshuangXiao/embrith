/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * TxtSource: A text file read at once (UTF-8, UTF-16 with a mark, otherwise GB18030) and cut into chapters at
 * heading lines. */package com.embrith.library;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text file: read at once (UTF-8 or UTF-16 with a mark, strict UTF-8, otherwise GB18030) and cut into chapters at heading lines
 * (a short line alone, like "chapter 3" or a numbered section in Chinese). With fewer than two headings the whole text is one chunk.
 * The headings are looked for in three tiers, the first that gives two or more is used: (1) keyword headings (Chinese chapter words, chapter / part /
 * volume / book with a number or a number word, the Russian glava / chast / tom, prologue and the like); (2) numbered lines
 * (one, 1. 1, a roman numeral, bare numbers and roman numerals) that follow an empty line; (3) layout: a short line with an empty line before and
 * after it (and text after that), when that gives chapters of sensible length.
 * A regular expression of the user (Settings > Library > TXT chapters, Prefs txt_regex) comes before the three tiers: a line (without the blanks around
 * it, at most MAX_CUSTOM characters) is a heading when the expression is found in it. If it is not valid or gives fewer than two chapters, the tiers are used.
 * HTML 标签和实体先清理再切章 (只认白名单标签); h1-h6 不少于两个时直接作目录, 顺序在自定义正则之后, 三层检测之前.
 * 目录最多两级: 卷/部/篇/集 高于 章/回, 章/回 高于 节; h 标签按标签级别分. 只出现一种类型时不分级.
 */
final class TxtSource implements BookSource {
    private static final long MAX_BYTES = 24L * 1024 * 1024;
    private static final int MAX_CUSTOM = 100;   // a line longer than this is never a heading of the expression of the user
    private static final int MAX_HEAD = 40;      // a heading line is at most this long
    private static final int MIN_CHAPTER = 30;   // a heading with less text than this after it is a line of a contents list
    private static final String ZH_NUM = "[0-9\uff10-\uff19\u96f6\u3007\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341\u767e\u5343\u4e07\u4e24\u58f9\u8d30\u53c1\u8086\u4f0d\u9646\u67d2\u634c\u7396\u62fe\u4f70\u4edf]+";
    private static final String EN_NUM = "(?:[0-9]+|[ivxlcdm]+|(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[- ](?:one|two|three|four|five|six|seven|eight|nine))?"
        + "|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|hundred"
        + "|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|final|last)";
    // tier 1: keyword headings
    private static final Pattern STRONG = Pattern.compile(
        "([\\[\u3010(\uff08\u300a]?\\s*\u7b2c\\s*" + ZH_NUM + "\\s*[\u7ae0\u8282\u56de\u5377\u96c6\u90e8\u7bc7\u6298\u5e55\u8bdd\u8a71\u8bb2]\\s*[\\]\u3011)\uff09\u300b]?.{0,40})"
        + "|([\u4e0a\u4e2d\u4e0b][\u5377\u90e8\u7bc7]([\\s\u3000:\uff1a.\u3001_-].{0,30})?)"
        + "|(\u5377\\s*" + ZH_NUM + "([\\s\u3000:\uff1a.\u3001_-].{0,30})?)"
        + "|((\u5e8f\u7ae0|\u5e8f\u8a00|\u5e8f\u5e55|\u5e8f|\u6954\u5b50|\u5f15\u5b50|\u524d\u8a00|\u540e\u8bb0|\u540e\u5e8f|\u8dcb|\u5c3e\u58f0|\u7ec8\u7ae0|\u7ec8\u5e55|\u5927\u7ed3\u5c40|\u5b8c\u7ed3\u611f\u8a00|\u756a\u5916|\u9644\u5f55|\u5199\u5728\u524d\u9762|\u5916\u4f20|\u5185\u5bb9\u7b80\u4ecb|\u4f5c\u54c1\u76f8\u5173|\u5b8c\u672c\u611f\u8a00)"
        + "[0-9\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341\u7bc7]*([\\s\u3000:\uff1a._-].{0,30})?)"
        + "|((?iu:chapter|part|book|volume|vol|section|episode|\u0433\u043b\u0430\u0432\u0430|\u0447\u0430\u0441\u0442\u044c|\u0442\u043e\u043c)\\.?\\s*(?i:" + EN_NUM + ")(?![\\p{L}\\p{N}]).{0,40})"
        + "|((?i:prologue|epilogue|preface|afterword|foreword|introduction|appendix|interlude)([:.\\s-].{0,30})?)");
    // a line that starts like a heading but is body text (from the exclude rules of the novel readers: a department, a lesson, a returning)
    private static final Pattern EXCLUDE = Pattern.compile(
        "[\\[\u3010(\uff08\u300a]?\\s*\u7b2c?" + ZH_NUM + "\\s*(\u90e8\u95e8|\u90e8\u961f|\u90e8\u5c5e|\u90e8\u5206|\u90e8\u4ef6|\u90e8\u843d|\u8282\u8bfe|\u96c6\u56e2|\u96c6\u5408|\u96c6\u4e2d"
        + "|\u56de\u6765|\u56de\u53bb|\u56de\u5bb6|\u56de\u5230|\u56de\u7b54|\u56de\u5fc6|\u56de\u5934|\u8282\u76ee|\u8282\u65e5|\u8282\u7701|\u8282\u7ea6|\u7bc7\u5e45).*");
    // tier 2: numbered lines (after an empty line)
    private static final Pattern NUMBERED = Pattern.compile(
        "[\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341\u767e\u5343]+\\s*[\u3001.\uff0e]\\s*\\S.{0,35}"
        + "|[0-9\uff10-\uff19]{1,4}\\s*[\u3001.\uff0e:\uff1a)\uff09]\\s*\\S.{0,35}"
        + "|[0-9]{1,4}[ \u3000]+\\S.{0,30}"
        + "|" + ZH_NUM + "[.\u3001\\s]\\s*[\u7ae0\u56de\u8282\u5377\u96c6\u90e8\u7bc7].{0,30}"
        + "|[0-9]+(\\.[0-9]+)*\\.?"
        + "|(?=[IVX])X{0,3}(IX|IV|V?I{0,3})\\.?");
    private static final Pattern AUTHOR = Pattern.compile(
        "(?m)^[ \\t\u3000]*(?:作者|著|Author)[:\uff1a \\t\u3000]+(\\S[^\\n]{0,29})$");

    // 标签只接受带值的属性, 避免把 "a<b and c>d" 这类正文当成标签
    private static final String ATTR = "(?:\\s+[A-Za-z_:][\\w:.-]*\\s*=\\s*(?:\"[^\"\n]*\"|'[^'\n]*'|[^\\s\"'<>]+))*\\s*/?>";
    private static final Pattern COMMENT = Pattern.compile("<!--[\\s\\S]*?-->");
    private static final Pattern H_TAG = Pattern.compile("(?i)<(h[1-6])" + ATTR + "([\\s\\S]{0,200}?)</\\1\\s*>");
    private static final Pattern TAG = Pattern.compile("(?i)</?(h[1-6]|p|br|div|center|hr|span|b|i|em|strong|font|a)(?:" + ATTR + ")");
    private static final Pattern ENTITY = Pattern.compile("&(nbsp|amp|lt|gt|quot|apos|#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6});");
    // 关键字标题前后的装饰: ## === *** --- ~~~ 和行首的 "正文"
    private static final Pattern DECOR = Pattern.compile(
        "^(?:#{1,6}|={2,}|\\*{2,}|-{2,}|~{2,})[ \t\u3000]*|[ \t\u3000]+#{1,6}$|[ \t\u3000]*(?:={2,}|\\*{2,}|-{2,}|~{2,})$");
    private static final Pattern BODY_MARK = Pattern.compile("^\u6b63\u6587[ \t\u3000:\uff1a]+(?=\u7b2c)");

    // 标题类型, 用于分级: 章 (1), 节 (2), 卷 (0)
    private static final Pattern CHAPTER_HEAD = Pattern.compile(
        "\u7b2c\\s*" + ZH_NUM + "\\s*[\u7ae0\u56de\u8bdd\u8a71\u8bb2\u6298\u5e55]|^(?iu:chapter|episode|\u0433\u043b\u0430\u0432\u0430)(?!\\p{L})");
    private static final Pattern SECTION_HEAD = Pattern.compile("\u7b2c\\s*" + ZH_NUM + "\\s*\u8282|^(?i:section)(?!\\p{L})");
    private static final Pattern VOLUME_HEAD = Pattern.compile(
        "[\\[\u3010(\uff08\u300a]?\\s*(?:\u7b2c\\s*" + ZH_NUM + "\\s*[\u5377\u90e8\u7bc7\u96c6]|\u5377\\s*" + ZH_NUM + "|[\u4e0a\u4e2d\u4e0b][\u5377\u90e8\u7bc7]"
        + "|(?iu:part|book|volume|vol|\u0447\u0430\u0441\u0442\u044c|\u0442\u043e\u043c)(?!\\p{L}))");

    private final String text;
    private final int[] starts;        // start of every chunk, and the length of the text at the end
    private final String[] names;      // the heading of every chunk
    private final boolean[] headed;    // the chunk starts with its heading line (not the whole text, not the part before the first heading)
    private final int[] levels;        // 每个 chunk 的目录层级 (0 或 1)

    TxtSource(File f) throws IOException {
        this(f, "");
    }

    /** custom = the regular expression of the user ("" = none). */
    TxtSource(File f, String custom) throws IOException {
        if (f.length() > MAX_BYTES) throw new IOException("文件太大, 超过 24 MB");
        ArrayList<Integer> tp = new ArrayList<Integer>();
        ArrayList<String> tn = new ArrayList<String>();
        ArrayList<Integer> tl = new ArrayList<Integer>();
        text = clean(decode(readAll(f)).replace("\r\n", "\n").replace('\r', '\n'), tp, tn, tl);
        boolean tagged = false;
        int len = text.length();
        int[][] ln = lines(text);
        ArrayList<Integer> kp = new ArrayList<Integer>();
        ArrayList<String> kn = new ArrayList<String>();
        Pattern mine = null;
        if (custom != null && custom.trim().length() > 0) {
            try { mine = Pattern.compile(custom.trim()); } catch (RuntimeException e) { mine = null; }   // not valid: the tiers
        }
        for (int tier = mine == null ? 1 : 0; tier <= 3; tier++) {
            kp.clear();
            kn.clear();
            if (tier == 1 && tp.size() >= 2) {   // h 标签目录
                kp.addAll(tp);
                kn.addAll(tn);
                tagged = true;
                break;
            }
            detect(text, ln, tier, mine, kp, kn);
            if (kp.size() >= 2 && (tier < 3 || kp.size() * 400 <= len)) break;
            kp.clear();
            kn.clear();
        }
        ArrayList<Integer> sp = new ArrayList<Integer>();
        ArrayList<String> sn = new ArrayList<String>();
        ArrayList<Boolean> sh = new ArrayList<Boolean>();
        if (len == 0) {
            // no chunk at all
        } else if (kp.size() < 2) {
            sp.add(0);
            sn.add("全文");
            sh.add(false);
        } else {
            if (text.substring(0, kp.get(0)).trim().length() > 0) {
                sp.add(0);
                sn.add("开头");
                sh.add(false);
            }
            sp.addAll(kp);
            sn.addAll(kn);
            for (int i = 0; i < kp.size(); i++) sh.add(true);
        }
        sp.add(len);
        starts = new int[sp.size()];
        for (int i = 0; i < starts.length; i++) starts[i] = sp.get(i);
        names = sn.toArray(new String[0]);
        headed = new boolean[sh.size()];
        for (int i = 0; i < headed.length; i++) headed[i] = sh.get(i);
        levels = new int[headed.length];
        if (kp.size() >= 2) {
            int[] lv = tagged ? tagLevels(tl) : nameLevels(kn);
            System.arraycopy(lv, 0, levels, levels.length - lv.length, lv.length);   // "\u5f00\u5934" \u4fdd\u6301\u4e00\u7ea7
        }
    }

    /** 去掉标签和实体; 每个 h 标题单独成行, 位置, 文字和标签级别记入 pos, names, tags. 没有可清理的内容时原样返回. */
    private static String clean(String src, ArrayList<Integer> pos, ArrayList<String> names, ArrayList<Integer> tags) {
        if (src.indexOf('<') < 0 && src.indexOf('&') < 0) return src;
        String s = COMMENT.matcher(src).replaceAll("");
        StringBuilder out = new StringBuilder(s.length());
        Matcher m = H_TAG.matcher(s);
        int p = 0;
        while (m.find()) {
            StringBuilder t = new StringBuilder();
            strip(m.group(2), t);
            String title = t.toString().replace('\n', ' ').trim();
            strip(s.substring(p, m.start()), out);
            p = m.end();
            if (title.length() == 0) continue;
            if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
            pos.add(out.length());
            names.add(title);
            tags.add(m.group(1).charAt(1) - '0');
            out.append(title).append('\n');
            if (p < s.length() && s.charAt(p) == '\n') p++;
        }
        strip(s.substring(p), out);
        return out.toString();
    }

    /** 逐行去标签: 块级标签换行, 行内标签删除, 只剩标签的行丢弃 (含 br 时留一个空行). */
    private static void strip(String s, StringBuilder out) {
        int len = s.length(), p = 0;
        while (p < len) {
            int e = s.indexOf('\n', p);
            boolean nl = e >= 0;
            if (!nl) e = len;
            String line = s.substring(p, e);
            p = e + 1;
            Matcher m = line.indexOf('<') < 0 ? null : TAG.matcher(line);
            if (m == null || !m.find()) {
                entities(line, out);
                if (nl) out.append('\n');
                continue;
            }
            StringBuilder b = new StringBuilder();
            boolean br = false;
            int q = 0;
            do {
                b.append(line, q, m.start());
                q = m.end();
                String name = m.group(1).toLowerCase(java.util.Locale.ROOT);
                if (name.equals("br")) br = true;
                if (name.equals("br") || name.equals("p") || name.equals("div") || name.equals("center") || name.equals("hr")
                        || name.matches("h[1-6]")) b.append('\n');
            } while (m.find());
            b.append(line.substring(q));
            boolean any = false;
            for (String part : b.toString().split("\n")) {
                if (part.trim().length() == 0) continue;
                if (any) out.append('\n');
                entities(part, out);
                any = true;
            }
            if ((any || br) && nl) out.append('\n');
        }
    }

    private static void entities(String s, StringBuilder out) {
        if (s.indexOf('&') < 0) {
            out.append(s);
            return;
        }
        Matcher m = ENTITY.matcher(s);
        int q = 0;
        while (m.find()) {
            out.append(s, q, m.start());
            q = m.end();
            String n = m.group(1);
            if (n.equals("nbsp")) out.append('\u00a0');
            else if (n.equals("amp")) out.append('&');
            else if (n.equals("lt")) out.append('<');
            else if (n.equals("gt")) out.append('>');
            else if (n.equals("quot")) out.append('"');
            else if (n.equals("apos")) out.append('\'');
            else {
                boolean hex = n.charAt(1) == 'x' || n.charAt(1) == 'X';
                int c = Integer.parseInt(n.substring(hex ? 2 : 1), hex ? 16 : 10);
                if (c == '\n' || c == '\r' || !Character.isValidCodePoint(c)) out.append(m.group());
                else out.appendCodePoint(c);
            }
        }
        out.append(s.substring(q));
    }

    /** \u4ee5\u51fa\u73b0\u6700\u591a\u7684\u6807\u7b7e\u7ea7\u522b\u4e3a\u57fa\u51c6: \u6709\u66f4\u9ad8\u7684\u7ea7\u522b\u65f6\u5b83\u662f\u4e8c\u7ea7, \u5426\u5219\u5b83\u662f\u4e00\u7ea7. */
    private static int[] tagLevels(ArrayList<Integer> tags) {
        int[] count = new int[7];
        for (int t : tags) count[t]++;
        int common = 1, top = 7;
        for (int t = 1; t <= 6; t++) {
            if (count[t] == 0) continue;
            if (top == 7) top = t;
            if (count[t] >= count[common]) common = t;   // \u6570\u91cf\u76f8\u540c\u53d6\u8f83\u6df1\u7684\u7ea7\u522b
        }
        int[] out = new int[tags.size()];
        for (int i = 0; i < out.length; i++) out[i] = (top < common ? tags.get(i) >= common : tags.get(i) > common) ? 1 : 0;
        return out;
    }

    /** \u5377 0, \u7ae0 1, \u8282 2, \u7eaf\u7f16\u53f7\u884c 1, \u5176\u5b83 (\u5e8f\u7ae0, \u756a\u5916\u7b49) -1. */
    private static int rank(String name) {
        String s = BODY_MARK.matcher(DECOR.matcher(name).replaceAll("")).replaceFirst("");
        if (CHAPTER_HEAD.matcher(s).find()) return 1;   // "\u7b2c\u4e00\u5377 ... \u7b2c\u4e00\u7ae0" \u6309\u7ae0\u7b97
        if (SECTION_HEAD.matcher(s).find()) return 2;
        if (VOLUME_HEAD.matcher(s).lookingAt()) return 0;
        return NUMBERED.matcher(s).matches() ? 1 : -1;
    }

    /** \u51fa\u73b0\u7684\u6700\u9ad8\u7c7b\u578b\u4e3a\u4e00\u7ea7, \u5176\u4f59\u5e26\u7c7b\u578b\u7684\u4e3a\u4e8c\u7ea7. */
    private static int[] nameLevels(ArrayList<String> names) {
        int[] r = new int[names.size()];
        int top = 3;
        for (int i = 0; i < r.length; i++) {
            r[i] = rank(names.get(i));
            if (r[i] >= 0 && r[i] < top) top = r[i];
        }
        for (int i = 0; i < r.length; i++) r[i] = r[i] > top ? 1 : 0;
        return r;
    }

    private static boolean blank(char c) {
        return c == ' ' || c == '\t' || c == '\u3000' || c == '\u00a0' || c == '\ufeff' || c == '\u2002' || c == '\u2003';
    }

    /** A comma, semicolon or full stop at the end: the line is a sentence, not a heading (a question or exclamation mark is fine in a title). */
    private static boolean sentenceEnd(char c) {
        return c == ',' || c == ';' || c == '\u3002' || c == '\uff0c' || c == '\uff1b';
    }

    /** The same, and also the end of a quotation or a question: a line like that is dialogue, not a heading without keyword. */
    private static boolean lineEnd(char c) {
        return sentenceEnd(c) || c == '!' || c == '?' || c == '\uff01' || c == '\uff1f' || c == '\u201d' || c == '\u300d' || c == '"' || c == '\u2019'
            || c == ':' || c == '\uff1a' || c == '\u2026';
    }

    /** Every line as {start of the line, first and end of its text without the blanks around it}. */
    private static int[][] lines(String text) {
        ArrayList<int[]> l = new ArrayList<int[]>();
        int len = text.length(), p = 0;
        while (p < len) {
            int e = text.indexOf('\n', p);
            if (e < 0) e = len;
            int a = p, b = e;
            while (a < b && blank(text.charAt(a))) a++;
            while (b > a && blank(text.charAt(b - 1))) b--;
            l.add(new int[] { p, a, b });
            p = e + 1;
        }
        return l.toArray(new int[0][]);
    }

    /**
     * The headings of a text that is not a txt book (an epub without a usable table of contents): the start of every heading line and its text.
     * The keyword tier gives a result from one heading on; the weaker tiers need two.
     */
    static void headings(String text, ArrayList<Integer> pos, ArrayList<String> names) {
        int[][] ln = lines(text);
        for (int tier = 1; tier <= 3; tier++) {
            pos.clear();
            names.clear();
            detect(text, ln, tier, null, pos, names);
            if (tier == 1 ? pos.size() >= 1 : pos.size() >= 2 && (tier < 3 || pos.size() * 400 <= text.length())) return;
        }
        pos.clear();
        names.clear();
    }

    private static boolean empty(int[][] ln, int i) {
        return i < 0 || i >= ln.length || ln[i][2] <= ln[i][1];
    }

    /** The heading lines of one tier (see the class comment), not filtered. */
    private static void scan(String text, int[][] ln, int tier, Pattern mine, ArrayList<Integer> hp, ArrayList<String> hn) {
        for (int i = 0; i < ln.length; i++) {
            int a = ln[i][1], b = ln[i][2], n = b - a;
            if (n <= 0) continue;
            String s = text.substring(a, b);
            if (tier == 1) {
                s = BODY_MARK.matcher(DECOR.matcher(s).replaceAll("")).replaceFirst("");
                n = s.length();
                if (n == 0) continue;
            }
            char last = s.charAt(n - 1);
            boolean ok;
            if (tier == 0) {
                if (n <= MAX_CUSTOM) {
                    try {
                        if (mine.matcher(s).find()) {
                            hp.add(ln[i][0]);
                            hn.add(s);
                        }
                    } catch (RuntimeException e) {
                        return;   // the expression failed on this line (for example a stack overflow): no result for it
                    }
                }
                continue;
            }
            if (s.indexOf('\u3002') >= 0 || EXCLUDE.matcher(s).lookingAt()) continue;   // a full stop inside: body text
            if (tier == 1) ok = n <= MAX_HEAD && !sentenceEnd(last) && STRONG.matcher(s).matches();
            else if (tier == 2) ok = n <= 40 && empty(ln, i - 1) && !lineEnd(last) && NUMBERED.matcher(s).matches();
            else ok = n <= 30 && empty(ln, i - 1) && empty(ln, i + 1) && !empty(ln, i + 2) && !lineEnd(last);
            if (ok) {
                hp.add(ln[i][0]);
                hn.add(s);
            }
        }
    }

    /**
     * \u4e00\u5c42\u7684\u6807\u9898, \u53bb\u6389\u540e\u9762\u6b63\u6587\u592a\u5c11\u7684 (\u76ee\u5f55\u9875). \u4f8b\u5916: \u7d27\u8ddf\u7740\u4f4e\u4e00\u7ea7\u6807\u9898\u7684\u5377\u540d\u884c\u4fdd\u7559.
     * \u5173\u952e\u5b57\u5c42\u53ea\u627e\u5230\u5377\u800c\u6ca1\u6709\u7ae0\u8282\u65f6, \u628a\u7f16\u53f7\u5c42\u7684\u6807\u9898\u5408\u5e76\u8fdb\u6765\u4f5c\u4e8c\u7ea7.
     */
    private static void detect(String text, int[][] ln, int tier, Pattern mine, ArrayList<Integer> kp, ArrayList<String> kn) {
        ArrayList<Integer> hp = new ArrayList<Integer>();
        ArrayList<String> hn = new ArrayList<String>();
        scan(text, ln, tier, mine, hp, hn);
        if (tier == 1) {
            boolean volume = false, lower = false;
            for (String s : hn) {
                int r = rank(s);
                volume |= r == 0;
                lower |= r > 0;
            }
            if (volume && !lower) merge(text, ln, hp, hn);
        }
        int n = hp.size(), len = text.length();
        boolean[] keep = new boolean[n];
        for (int i = n - 1; i >= 0; i--) {
            keep[i] = (i + 1 < n ? hp.get(i + 1) : len) - hp.get(i) >= MIN_CHAPTER;
            if (!keep[i] && i + 1 < n && keep[i + 1]) {
                int r = rank(hn.get(i));
                keep[i] = r >= 0 && r < rank(hn.get(i + 1));
            }
        }
        for (int i = 0; i < n; i++) {
            if (keep[i]) {
                kp.add(hp.get(i));
                kn.add(hn.get(i));
            }
        }
    }

    private static void merge(String text, int[][] ln, ArrayList<Integer> hp, ArrayList<String> hn) {
        ArrayList<Integer> np = new ArrayList<Integer>();
        ArrayList<String> nn = new ArrayList<String>();
        scan(text, ln, 2, null, np, nn);
        if (np.size() < 2) return;
        for (int i = 0; i < np.size(); i++) {
            int k = java.util.Collections.binarySearch(hp, np.get(i));
            if (k >= 0) continue;
            hp.add(-k - 1, np.get(i));
            hn.add(-k - 1, nn.get(i));
        }
    }

    private static byte[] readAll(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[(int) f.length()];
            int n = 0;
            while (n < buf.length) {
                int r = in.read(buf, n, buf.length - n);
                if (r < 0) break;
                n += r;
            }
            return n == buf.length ? buf : java.util.Arrays.copyOf(buf, n);
        } finally {
            in.close();
        }
    }

    private static String decode(byte[] b) throws IOException {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) return new String(b, 3, b.length - 3, "UTF-8");
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) return new String(b, 2, b.length - 2, "UTF-16LE");
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) return new String(b, 2, b.length - 2, "UTF-16BE");
        try {
            return Charset.forName("UTF-8").newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, "GB18030");
        }
    }

    @Override public int count() { return starts.length - 1; }

    @Override public CharSequence chunk(int i) {
        String t = text.substring(starts[i], starts[i + 1]);
        if (!headed[i]) return t;
        int e = t.indexOf('\n');
        if (e < 0) e = t.length();
        SpannableString sp = new SpannableString(t);
        sp.setSpan(new Bold(), 0, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    /** 标题加粗: 用描边加粗, 不依赖字体是否带粗体字形. */
    static final class Bold extends MetricAffectingSpan {
        @Override public void updateDrawState(TextPaint p) { p.setFakeBoldText(true); }

        @Override public void updateMeasureState(TextPaint p) { p.setFakeBoldText(true); }
    }

    @Override public long weight(int i) { return starts[i + 1] - starts[i]; }

    @Override public String chapterTitle(int i) { return names[i]; }

    @Override public int chapterLevel(int i) { return levels[i]; }

    @Override public String bookTitle() { return null; }

    @Override public String author() {
        Matcher m = AUTHOR.matcher(text.substring(0, Math.min(text.length(), 3000)));
        return m.find() ? m.group(1).trim() : null;
    }

    @Override public void close() { }
}