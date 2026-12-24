# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# libk2reflow: PDF reflow for the reader (KindleHome). The k2pdfopt sources are copied into k2pdfopt/ by aosp/05-apply.sh.
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := libk2reflow
LOCAL_MODULE_TAGS := optional
LOCAL_SDK_VERSION := 24
LOCAL_SRC_FILES := k2reflow.c \
    $(addprefix k2pdfopt/lib/, koptreflow.c setting.c) \
    $(addprefix k2pdfopt/k2pdfoptlib/, bmpregion.c devprofile.c k2bmp.c k2file.c k2master.c k2mem.c k2ocr.c k2proc.c \
        k2settings.c k2sys.c k2version.c pagelist.c pageregions.c textrows.c textwords.c wrapbmp.c) \
    $(addprefix k2pdfopt/willuslib/, ansi.c array.c bmp.c filelist.c gslpolyfit.c linux.c math.c mem.c ocr.c ocrgocr.c \
        ocrwords.c strbuf.c string.c token.c wfile.c willusversion.c wleptonica.c wsys.c)
LOCAL_C_INCLUDES := $(LOCAL_PATH)/k2pdfopt/lib $(LOCAL_PATH)/k2pdfopt/k2pdfoptlib $(LOCAL_PATH)/k2pdfopt/willuslib
LOCAL_CFLAGS := -std=gnu99 -O2 -w -fvisibility=hidden -DBUILDING_LIBK2PDFOPT -DNO_FILELIST
LOCAL_LDLIBS := -llog -lm
include $(BUILD_SHARED_LIBRARY)
