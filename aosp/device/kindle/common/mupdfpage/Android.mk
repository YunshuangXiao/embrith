# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# libmupdfpage: PDF page rendering for the reader (KindleHome). The MuPDF sources are copied into mupdf/ by aosp/05-apply.sh.
# The source lists and defines of the bundled libraries follow mupdf/Makelists.
LOCAL_PATH := $(call my-dir)
# Third party code: -w alone did not silence this build, so the groups seen are also switched off by name.
MUPDFPAGE_QUIET := -Wno-unused-parameter -Wno-typedef-redefinition -Wno-missing-field-initializers -Wno-sign-compare \
    -Wno-unused-function -Wno-unused-variable -Wno-missing-braces

# ---- FreeType ----
include $(CLEAR_VARS)
LOCAL_MODULE := libmupdfpage_ft
LOCAL_MODULE_TAGS := optional
LOCAL_SDK_VERSION := 24
LOCAL_SRC_FILES := $(addprefix mupdf/thirdparty/freetype/src/, \
    base/ftbase.c base/ftbbox.c base/ftbitmap.c base/ftdebug.c base/ftfstype.c base/ftgasp.c base/ftglyph.c base/ftinit.c \
    base/ftstroke.c base/ftsynth.c base/ftsystem.c base/fttype1.c cff/cff.c cid/type1cid.c psaux/psaux.c pshinter/pshinter.c \
    psnames/psnames.c raster/raster.c sfnt/sfnt.c smooth/smooth.c truetype/truetype.c type1/type1.c)
LOCAL_C_INCLUDES := $(LOCAL_PATH)/mupdf/thirdparty/freetype/include $(LOCAL_PATH)/mupdf/scripts/freetype
LOCAL_CFLAGS := -O2 -w $(MUPDFPAGE_QUIET) -fvisibility=hidden -DFT2_BUILD_LIBRARY \
    -DFT_CONFIG_MODULES_H=\"slimftmodules.h\" -DFT_CONFIG_OPTIONS_H=\"slimftoptions.h\"
include $(BUILD_STATIC_LIBRARY)

# ---- libjpeg, zlib, jbig2dec, openjpeg ----
include $(CLEAR_VARS)
LOCAL_MODULE := libmupdfpage_codecs
LOCAL_MODULE_TAGS := optional
LOCAL_SDK_VERSION := 24
LOCAL_SRC_FILES := \
    $(addprefix mupdf/thirdparty/libjpeg/, jaricom.c jcapimin.c jcapistd.c jcarith.c jccoefct.c jccolor.c jcdctmgr.c jchuff.c \
        jcinit.c jcmainct.c jcmarker.c jcmaster.c jcomapi.c jcparam.c jcprepct.c jcsample.c jdapimin.c jdapistd.c jdarith.c \
        jdatadst.c jdatasrc.c jdcoefct.c jdcolor.c jddctmgr.c jdhuff.c jdinput.c jdmainct.c jdmarker.c jdmaster.c jdmerge.c \
        jdpostct.c jdsample.c jdtrans.c jerror.c jfdctflt.c jfdctfst.c jfdctint.c jidctflt.c jidctfst.c jidctint.c jmemmgr.c \
        jquant1.c jquant2.c jutils.c) \
    $(addprefix mupdf/thirdparty/zlib/, adler32.c compress.c crc32.c deflate.c inffast.c inflate.c inftrees.c trees.c uncompr.c zutil.c) \
    $(addprefix mupdf/thirdparty/jbig2dec/, jbig2.c jbig2_arith.c jbig2_arith_iaid.c jbig2_arith_int.c jbig2_generic.c \
        jbig2_halftone.c jbig2_huffman.c jbig2_hufftab.c jbig2_image.c jbig2_mmr.c jbig2_page.c jbig2_refinement.c \
        jbig2_segment.c jbig2_symbol_dict.c jbig2_text.c) \
    $(addprefix mupdf/thirdparty/openjpeg/src/lib/openjp2/, bio.c cio.c dwt.c event.c function_list.c ht_dec.c image.c invert.c \
        j2k.c jp2.c mct.c mqc.c openjpeg.c pi.c sparse_array.c t1.c t2.c tcd.c tgt.c thread.c)
LOCAL_C_INCLUDES := $(addprefix $(LOCAL_PATH)/mupdf/, include scripts/libjpeg thirdparty/libjpeg thirdparty/zlib \
    thirdparty/jbig2dec thirdparty/openjpeg/src/lib/openjp2)
LOCAL_CFLAGS := -O2 -w $(MUPDFPAGE_QUIET) -fvisibility=hidden -DHAVE_UNISTD_H -DHAVE_STDARG_H -DHAVE_STDINT_H \
    -DJBIG_EXTERNAL_MEMENTO_H=\"mupdf/memento.h\" -DOPJ_STATIC -DOPJ_HAVE_INTTYPES_H -DOPJ_HAVE_STDINT_H -DMUTEX_pthread=0
include $(BUILD_STATIC_LIBRARY)

# ---- MuPDF (pdf only) and the JNI entry ----
include $(CLEAR_VARS)
LOCAL_MODULE := libmupdfpage
LOCAL_MODULE_TAGS := optional
LOCAL_SDK_VERSION := 24
MUPDFPAGE_SRC := $(wildcard $(addprefix $(LOCAL_PATH)/mupdf/, source/fitz/*.c source/pdf/*.c generated/resources/fonts/urw/*.c))
LOCAL_SRC_FILES := mupdfpage.c $(MUPDFPAGE_SRC:$(LOCAL_PATH)/%=%)
LOCAL_C_INCLUDES := $(addprefix $(LOCAL_PATH)/mupdf/, include scripts/freetype scripts/libjpeg thirdparty/freetype/include \
    thirdparty/libjpeg thirdparty/zlib thirdparty/jbig2dec thirdparty/openjpeg/src/lib/openjp2)
# pdf is the only document type; no scripts, no color profiles; only the 14 standard fonts are built in (CJK comes from /system/fonts)
LOCAL_CFLAGS := -O2 -w $(MUPDFPAGE_QUIET) -fvisibility=hidden -DOPJ_STATIC -DOPJ_HAVE_INTTYPES_H -DOPJ_HAVE_STDINT_H -DTOFU -DTOFU_CJK \
    $(addprefix -DFZ_ENABLE_, XPS=0 SVG=0 CBZ=0 IMG=0 HTML=0 HTML_ENGINE=0 FB2=0 MOBI=0 EPUB=0 OFFICE=0 TXT=0 OCR_OUTPUT=0 \
        DOCX_OUTPUT=0 ODT_OUTPUT=0 ICC=0 BROTLI=0 JS=0 BARCODE=0 HYPHEN=0 SPOT_RENDERING=0)
LOCAL_STATIC_LIBRARIES := libmupdfpage_ft libmupdfpage_codecs
# The app process already has other copies of FreeType, zlib and libjpeg loaded: bind our own calls to our own code.
LOCAL_LDFLAGS := -Wl,-Bsymbolic -Wl,--version-script,$(LOCAL_PATH)/exports.map
LOCAL_LDLIBS := -llog -ljnigraphics -lm
include $(BUILD_SHARED_LIBRARY)
