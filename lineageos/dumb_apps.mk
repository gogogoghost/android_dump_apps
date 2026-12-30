# Product package list for LineageOS/AOSP devices integrating android_dumb_apps.
# Include from your device makefile when ANDROID_DUMB_APPS_APK_DIR is set.

PRODUCT_PACKAGES += \
    KeypadLauncher \
    KeypadSettings \
    KeypadPhone \
    KeypadContacts \
    KeypadMessages \
    KeypadCalendar \
    KeypadClock \
    KeypadCalculator \
    KeypadFiles \
    KeypadCamera \
    KeypadBrowser \
    KeypadIME

ifneq ($(ANDROID_DUMB_APPS_INCLUDE_SYSTEMUI),false)
PRODUCT_PACKAGES += KeypadSystemUI
endif

ifneq ($(ANDROID_DUMB_APPS_INCLUDE_INSTALLER),false)
PRODUCT_PACKAGES += KeypadInstaller
endif

ifneq ($(ANDROID_DUMB_APPS_INCLUDE_PUSH),false)
PRODUCT_PACKAGES += \
    KeypadPush \
    privapp-permissions-oos-push.xml \
    sysconfig-oos-push.xml
endif

ifneq ($(ANDROID_DUMB_APPS_INCLUDE_DEFAULT_PERMS),false)
PRODUCT_PACKAGES += default-permissions-oos.xml
endif
