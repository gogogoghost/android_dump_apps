# Reusable AOSP/LineageOS prebuilt rules for android_dumb_apps.
# Device trees set ANDROID_DUMB_APPS_APK_DIR to the directory containing the
# unsigned APKs produced by scripts/build-apks.sh and include this file from
# device/<vendor>/<device>/Android.mk (or a small bridge Android.mk).
#
# Optional overrides:
#   ANDROID_DUMB_APPS_INCLUDE_SYSTEMUI := true|false       (default: true)
#   ANDROID_DUMB_APPS_INCLUDE_INSTALLER := true|false      (default: true)
#   ANDROID_DUMB_APPS_INCLUDE_DEFAULT_PERMS := true|false  (default: true)

ifneq ($(strip $(ANDROID_DUMB_APPS_APK_DIR)),)
LOCAL_PATH := $(dir $(lastword $(MAKEFILE_LIST)))
ANDROID_DUMB_APPS_MK_DIR := $(patsubst %/,%,$(LOCAL_PATH))
ANDROID_DUMB_APPS_INCLUDE_SYSTEMUI ?= true
ANDROID_DUMB_APPS_INCLUDE_INSTALLER ?= true
ANDROID_DUMB_APPS_INCLUDE_PUSH ?= true
ANDROID_DUMB_APPS_INCLUDE_DEFAULT_PERMS ?= true

define dumb-app-apk
include $(CLEAR_VARS)
LOCAL_MODULE := $(1)
LOCAL_MODULE_CLASS := APPS
LOCAL_MODULE_SUFFIX := $(COMMON_ANDROID_PACKAGE_SUFFIX)
LOCAL_MODULE_TAGS := optional
LOCAL_PREBUILT_MODULE_FILE := $(ANDROID_DUMB_APPS_APK_DIR)/$(2).apk
LOCAL_CERTIFICATE := $(3)
LOCAL_PRIVILEGED_MODULE := $(4)
include $(BUILD_PREBUILT)
endef

$(eval $(call dumb-app-apk,KeypadLauncher,launcher,testkey,))
$(eval $(call dumb-app-apk,KeypadSettings,settings,platform,true))
$(eval $(call dumb-app-apk,KeypadPhone,phone,testkey,))
$(eval $(call dumb-app-apk,KeypadContacts,contacts,testkey,))
$(eval $(call dumb-app-apk,KeypadMessages,messages,testkey,))
$(eval $(call dumb-app-apk,KeypadCalendar,calendar,testkey,))
$(eval $(call dumb-app-apk,KeypadClock,clock,testkey,))
$(eval $(call dumb-app-apk,KeypadCalculator,calculator,testkey,))
$(eval $(call dumb-app-apk,KeypadFiles,files,testkey,))
$(eval $(call dumb-app-apk,KeypadCamera,camera,testkey,))
$(eval $(call dumb-app-apk,KeypadBrowser,browser,testkey,))
$(eval $(call dumb-app-apk,KeypadIME,ime,testkey,))

ifeq ($(ANDROID_DUMB_APPS_INCLUDE_SYSTEMUI),true)
$(eval $(call dumb-app-apk,KeypadSystemUI,systemui,platform,true))
endif

ifeq ($(ANDROID_DUMB_APPS_INCLUDE_INSTALLER),true)
$(eval $(call dumb-app-apk,KeypadInstaller,installer,platform,true))
endif

ifeq ($(ANDROID_DUMB_APPS_INCLUDE_PUSH),true)
$(eval $(call dumb-app-apk,KeypadPush,push,platform,true))

include $(CLEAR_VARS)
LOCAL_MODULE := privapp-permissions-oos-push.xml
LOCAL_MODULE_CLASS := ETC
LOCAL_MODULE_PATH := $(TARGET_OUT_ETC)/permissions
LOCAL_PREBUILT_MODULE_FILE := $(ANDROID_DUMB_APPS_MK_DIR)/privapp-permissions-oos-push.xml
LOCAL_MODULE_TAGS := optional
include $(BUILD_PREBUILT)

include $(CLEAR_VARS)
LOCAL_MODULE := sysconfig-oos-push.xml
LOCAL_MODULE_CLASS := ETC
LOCAL_MODULE_PATH := $(TARGET_OUT_ETC)/sysconfig
LOCAL_PREBUILT_MODULE_FILE := $(ANDROID_DUMB_APPS_MK_DIR)/sysconfig-oos-push.xml
LOCAL_MODULE_TAGS := optional
include $(BUILD_PREBUILT)
endif

ifeq ($(ANDROID_DUMB_APPS_INCLUDE_DEFAULT_PERMS),true)
include $(CLEAR_VARS)
LOCAL_MODULE := default-permissions-oos.xml
LOCAL_MODULE_CLASS := ETC
LOCAL_MODULE_PATH := $(TARGET_OUT_ETC)/default-permissions
LOCAL_PREBUILT_MODULE_FILE := $(ANDROID_DUMB_APPS_MK_DIR)/default-permissions-oos.xml
LOCAL_MODULE_TAGS := optional
include $(BUILD_PREBUILT)
endif

endif
