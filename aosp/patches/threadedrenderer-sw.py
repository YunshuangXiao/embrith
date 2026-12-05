#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# threadedrenderer-sw.py: ThreadedRenderer.isAvailable() returns false while the property embrith.hwui is 0, so app windows are drawn in
# software (like with the old WebView, where qemu.gles is 0). With the newer WebView zygote holds SwiftShader and hwui would draw every
# window through it: about 1 s per frame, and WebView crashes in its draw functor on the RenderThread. The property is read on every call, it is
# not cached (zygote may have evaluated isAvailable() before). Default (property unset) = unchanged.
# usage: python3 threadedrenderer-sw.py <frameworks/base/core/java/android/view/ThreadedRenderer.java>   (called by aosp/05-apply.sh, can be run again)
import re, sys

p = sys.argv[1]
s = open(p).read()
if "KINDLE_NO_HWUI" in s:
    print("ThreadedRenderer.java already patched")
    sys.exit(0)
pat = re.compile(r'(static boolean isAvailable\(\)\s*\{\n)(\s*)')
m = pat.search(s)
if not m or len(pat.findall(s)) != 1:
    sys.exit("ThreadedRenderer.java: isAvailable does not look as expected - check it by hand, not patched")
ind = m.group(2)
new = (m.group(1)
       + ind + "// KINDLE_NO_HWUI: embrith.hwui 0 = software drawing for app windows\n"
       + ind + "if (SystemProperties.getInt(\"embrith.hwui\", 1) == 0) {\n"
       + ind + "    return false;\n"
       + ind + "}\n"
       + ind)
s = s[:m.start()] + new + s[m.end():]
if "import android.os.SystemProperties;" not in s:
    sys.exit("ThreadedRenderer.java: SystemProperties is not imported - check it by hand, not patched")
open(p, "w").write(s)
print("ThreadedRenderer.java patched")