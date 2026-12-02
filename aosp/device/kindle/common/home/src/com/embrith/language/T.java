/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * T: UI language switch: the texts in the code are Chinese; with another language every text goes through the
 * table of that language (a .po file, if any), then the English table. */
package com.embrith.language;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * UI language switch. The texts in the code are Chinese. The language is the Prefs key "lang" in the "embrith"
 * preferences: "zh" (texts unchanged), "en" (the table in English) or the name of a .po file in DIR (the folder
 * embrith/language on the Kindle: files of the release and files the user made; Settings lists them). For a name the
 * text is looked up in DIR/name.po (msgid = the Chinese text, msgstr = the translation, an empty msgstr is not
 * translated), then in English, then the Chinese text is kept. Only msgid and msgstr (with their continuation lines)
 * are read; msgctxt, plural forms and # comments are ignored. Escapes: \n \t \r \" \\. Keys follow the rule of English.
 */
public final class T {
    /** The folder of the language files as the container sees it (/dev/kindle is the Kindle user storage, read-only). */
    static final String DIR = "/dev/kindle/embrith/language";

    private static String loaded;                  // the name whose file is in custom
    private static Map<String, String> custom;

    private T() { }

    private static String lang(Context c) {
        try {
            return c.getSharedPreferences("embrith", Context.MODE_PRIVATE).getString("lang", "zh");
        } catch (RuntimeException e) {
            return "zh";
        }
    }

    /** True when the UI language is not Chinese (English or a custom language): English-style spacing and dates. */
    public static boolean english(Context c) {
        return !"zh".equals(lang(c));
    }

    /** Locale for dates: English names in every language but Chinese, the system locale otherwise. */
    public static Locale locale(Context c) {
        return english(c) ? Locale.ENGLISH : Locale.getDefault();
    }

    /** A custom language name is used in a file name: letters, digits, '-' and '_' only, 1 to 32 characters. */
    public static boolean validName(String n) {
        return n != null && n.matches("[A-Za-z0-9_-]{1,32}");
    }

    /** The language files in DIR, sorted by name: {name, label} for each. The label is the Language-Team of the header of the file, else the name. */
    public static String[][] files() {
        File[] fs = new File(DIR).listFiles();
        ArrayList<String[]> l = new ArrayList<String[]>();
        if (fs != null) {
            Arrays.sort(fs);
            for (File f : fs) {
                String n = f.getName();
                if (!f.isFile() || !n.endsWith(".po")) continue;
                n = n.substring(0, n.length() - 3);
                if (!validName(n) || n.equals("zh") || n.equals("en")) continue;
                l.add(new String[] { n, label(f, n) });
            }
        }
        return l.toArray(new String[l.size()][]);
    }

    private static String label(File f, String name) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            for (int i = 0; i < 40 && (line = r.readLine()) != null; i++) {
                line = line.trim();
                if (!line.startsWith("\"Language-Team:")) continue;
                String s = quoted(line).substring(14).trim();
                if (s.length() > 0) return s;
            }
        } catch (IOException e) {
            // unreadable: the name is the label
        } finally {
            if (r != null) try { r.close(); } catch (IOException e) { }
        }
        return name;
    }

    /** Read the file of the language again the next time a text is looked up. */
    public static synchronized void reload() {
        loaded = null;
    }

    /** The text in the current language. A string without an entry is returned as it is. */
    public static String t(Context c, String zh) {
        if (zh == null || zh.length() == 0) return zh;
        String l = lang(c);
        if ("zh".equals(l)) return zh;
        String key = norm(zh);
        String r = "en".equals(l) ? null : fromFile(l, key);
        if (r == null) r = English.get(key);
        return r != null ? r : zh;
    }

    private static synchronized String fromFile(String name, String key) {
        if (!name.equals(loaded)) {
            custom = load(name);
            loaded = name;
        }
        return custom == null ? null : custom.get(key);
    }

    private static Map<String, String> load(String name) {
        if (!validName(name)) return null;
        Map<String, String> m = new HashMap<String, String>();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(DIR, name + ".po")), "UTF-8"));
            String line, id = null, str = null;
            int mode = 0;                              // 1: in a msgid, 2: in a msgstr, 0: anything else
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first && line.length() > 0 && line.charAt(0) == '\ufeff') line = line.substring(1);   // BOM
                first = false;
                line = line.trim();
                if (line.startsWith("msgid_") || line.startsWith("msgctxt") || line.startsWith("msgstr[")) {
                    mode = 0;
                } else if (line.startsWith("msgid")) {
                    add(m, id, str);
                    id = quoted(line);
                    str = null;
                    mode = 1;
                } else if (line.startsWith("msgstr")) {
                    str = quoted(line);
                    mode = 2;
                } else if (line.startsWith("\"")) {
                    if (mode == 1 && id != null) id += quoted(line);
                    else if (mode == 2 && str != null) str += quoted(line);
                }
            }
            add(m, id, str);
        } catch (IOException e) {
            // no file or unreadable: what was read stays, the rest falls back to English
        } finally {
            if (r != null) try { r.close(); } catch (IOException e) { }
        }
        return m;
    }

    private static void add(Map<String, String> m, String id, String str) {
        if (id != null && str != null && id.length() > 0 && str.length() > 0) m.put(norm(id), str);
    }

    /** The text between the first and the last quote of a line of a .po file, with the escapes undone; "" when the line has no quoted text. */
    private static String quoted(String s) {
        int a = s.indexOf('"'), z = s.lastIndexOf('"');
        if (a < 0 || z <= a) return "";
        StringBuilder b = new StringBuilder(z - a);
        for (int i = a + 1; i < z; i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < z) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n == 't' ? '\t' : n == 'r' ? '\r' : n);
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    /** CJK punctuation to ASCII, the same rule as the keys of the table (see English). */
    private static String norm(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            String r = null;
            switch (ch) {
                case '\uff0c':
                case '\u3001': r = ","; break;
                case '\uff1b': r = ";"; break;
                case '\uff1a': r = ":"; break;
                case '\u3002': r = "."; break;
                case '\uff08': r = "("; break;
                case '\uff09': r = ")"; break;
                case '\uff1f': r = "?"; break;
                case '\uff01': r = "!"; break;
                case '\uff5e': r = "~"; break;
                case '\uff0b': r = "+"; break;
                case '\uff0d': r = "-"; break;
                case '\u2026': r = "..."; break;
                default: break;
            }
            if (r != null && b == null) {
                b = new StringBuilder(s.length() + 8);
                b.append(s, 0, i);
            }
            if (b != null) b.append(r != null ? r : String.valueOf(ch));
        }
        return b == null ? s : b.toString();
    }
}