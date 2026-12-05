# EmbrithBrowser: a minimal browser for reading web novels. Its own package, because KindleHome uses device protected storage
# (defaultToDeviceProtectedStorage) and WebView refuses to run in such an application.
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_PACKAGE_NAME := EmbrithBrowser
LOCAL_MODULE_TAGS := optional
LOCAL_SRC_FILES := $(call all-java-files-under, src)
LOCAL_SDK_VERSION := current
LOCAL_PROGUARD_ENABLED := disabled
include $(BUILD_PACKAGE)
