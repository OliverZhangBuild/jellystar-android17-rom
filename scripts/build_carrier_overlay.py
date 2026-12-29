#!/usr/bin/env python3
import os
import shutil
import subprocess

WORK = os.environ.get("WORK_DIR", ".") + "/carrier_overlay"
OUT_APK = os.environ.get("WORK_DIR", ".") + "/build/patched_files/JellyStarCarrierOverlay.apk"
AAPT2 = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/aapt2"
ZIPALIGN = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/zipalign"
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
APKSIGNER = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/apksigner.jar"
ANDROID_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/platforms/android-34/android.jar"
SYSUI_APK = os.environ.get("WORK_DIR", ".") + "/inspect/SystemUI.apk"
KEYSTORE = os.environ.get("WORK_DIR", ".") + "/lights_app/release.jks"

if os.path.exists(WORK):
    shutil.rmtree(WORK)
os.makedirs(os.path.join(WORK, "res/values"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-zh-rCN"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-zh-rTW"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-sw372dp"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-sw600dp"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-sw900dp"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/drawable"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/layout"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/xml"), exist_ok=True)

with open(os.path.join(WORK, "AndroidManifest.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.jellystar.overlay.carrier"
    android:versionCode="6"
    android:versionName="1.5">
    <uses-sdk android:minSdkVersion="31" android:targetSdkVersion="37" />
    <application android:hasCode="false" />
    <overlay
        android:targetPackage="com.android.systemui"
        android:resourcesMap="@xml/overlays"
        android:isStatic="true"
        android:priority="1000" />
</manifest>
""")

with open(os.path.join(WORK, "res/xml/overlays.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<overlay>
    <item target="color/navigation_bar_home_handle_dark_color" value="@color/navigation_bar_home_handle_dark_color" />
    <item target="color/navigation_bar_home_handle_light_color" value="@color/navigation_bar_home_handle_light_color" />
    <item target="dimen/empty_shade_horizontal_padding" value="@dimen/empty_shade_horizontal_padding" />
    <item target="dimen/empty_shade_icon_bottom_margin" value="@dimen/empty_shade_icon_bottom_margin" />
    <item target="dimen/empty_shade_icon_size" value="@dimen/empty_shade_icon_size" />
    <item target="dimen/empty_shade_vertical_padding" value="@dimen/empty_shade_vertical_padding" />
    <item target="dimen/keyguard_carrier_text_margin" value="@dimen/keyguard_carrier_text_margin" />
    <item target="dimen/navigation_handle_radius" value="@dimen/navigation_handle_radius" />
    <item target="dimen/navigation_home_handle_additional_height_for_animation" value="@dimen/navigation_home_handle_additional_height_for_animation" />
    <item target="dimen/navigation_home_handle_additional_width_for_animation" value="@dimen/navigation_home_handle_additional_width_for_animation" />
    <item target="dimen/navigation_home_handle_width" value="@dimen/navigation_home_handle_width" />
    <item target="dimen/qs_carrier_margin_width" value="@dimen/qs_carrier_margin_width" />
    <item target="drawable/ic_trophy" value="@drawable/ic_trophy" />
    <item target="integer/shade_carrier_max_em" value="@integer/shade_carrier_max_em" />
    <item target="layout/empty_shade_view" value="@layout/empty_shade_view" />
    <item target="layout/keyguard_status_bar" value="@layout/keyguard_status_bar" />
    <item target="layout/operator_name" value="@layout/operator_name" />
    <item target="layout/shade_carrier" value="@layout/shade_carrier" />
    <item target="layout/shade_carrier_new" value="@layout/shade_carrier_new" />
    <item target="string/caught_up_shade_text" value="@string/caught_up_shade_text" />
    <item target="string/config_navBarLayout" value="@string/config_navBarLayout" />
    <item target="string/config_navBarLayoutHandle" value="@string/config_navBarLayoutHandle" />
    <item target="string/config_navBarLayoutQuickstep" value="@string/config_navBarLayoutQuickstep" />
    <item target="string/empty_shade_text" value="@string/empty_shade_text" />
</overlay>
""")

with open(os.path.join(WORK, "res/values/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="navigation_bar_home_handle_dark_color">#00000000</color>
    <color name="navigation_bar_home_handle_light_color">#00000000</color>
    <dimen name="empty_shade_horizontal_padding">0dp</dimen>
    <dimen name="empty_shade_icon_bottom_margin">0dp</dimen>
    <dimen name="empty_shade_icon_size">0dp</dimen>
    <dimen name="empty_shade_vertical_padding">0dp</dimen>
    <dimen name="keyguard_carrier_text_margin">0dp</dimen>
    <dimen name="navigation_handle_radius">0dp</dimen>
    <dimen name="navigation_home_handle_additional_height_for_animation">0dp</dimen>
    <dimen name="navigation_home_handle_additional_width_for_animation">0dp</dimen>
    <dimen name="navigation_home_handle_width">0dp</dimen>
    <dimen name="qs_carrier_margin_width">0dp</dimen>
    <integer name="shade_carrier_max_em">0</integer>
    <string name="caught_up_shade_text" translatable="false"></string>
    <string name="config_navBarLayout" translatable="false">space;space;space</string>
    <string name="config_navBarLayoutHandle" translatable="false">space;space;space</string>
    <string name="config_navBarLayoutQuickstep" translatable="false">space;space;space</string>
    <string name="empty_shade_text" translatable="false"></string>
</resources>
""")

for loc_dir in ("res/values-zh-rCN", "res/values-zh-rTW"):
    with open(os.path.join(WORK, loc_dir, "values.xml"), "w") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="caught_up_shade_text"></string>
    <string name="empty_shade_text"></string>
</resources>
""")

with open(os.path.join(WORK, "res/drawable/ic_trophy.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="#00000000" />
    <size android:width="0dp" android:height="0dp" />
</shape>
""")

with open(os.path.join(WORK, "res/layout/empty_shade_view.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<com.android.systemui.statusbar.notification.emptyshade.ui.view.EmptyShadeIconView
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@*com.android.systemui:id/empty_shade_view"
    android:visibility="gone"
    android:alpha="0"
    android:layout_width="0dp"
    android:layout_height="0dp">

    <LinearLayout
        android:gravity="center"
        android:layout_gravity="center"
        android:orientation="vertical"
        android:id="@*com.android.systemui:id/content"
        android:visibility="gone"
        android:alpha="0"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:padding="0dp">

        <ImageView
            android:id="@*com.android.systemui:id/icon"
            android:visibility="gone"
            android:alpha="0"
            android:layout_width="0dp"
            android:layout_height="0dp"
            android:layout_marginBottom="0dp"
            android:src="@android:color/transparent"
            android:scaleType="fitCenter"
            android:importantForAccessibility="no" />

        <TextView
            android:textAppearance="@*com.android.systemui:style/TextAppearance.NotificationShadeText"
            android:gravity="center"
            android:id="@*com.android.systemui:id/text"
            android:visibility="gone"
            android:alpha="0"
            android:layout_width="0dp"
            android:layout_height="0dp"
            android:textSize="0dp"
            android:textColor="#00000000"
            android:text="" />
    </LinearLayout>
</com.android.systemui.statusbar.notification.emptyshade.ui.view.EmptyShadeIconView>
""")

with open(os.path.join(WORK, "res/values-sw372dp/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="config_navBarLayout" translatable="false">space;space;space</string>
</resources>
""")

with open(os.path.join(WORK, "res/values-sw600dp/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <dimen name="keyguard_carrier_text_margin">0dp</dimen>
    <string name="config_navBarLayout" translatable="false">space;space;space</string>
</resources>
""")

with open(os.path.join(WORK, "res/values-sw900dp/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="config_navBarLayout" translatable="false">space;space;space</string>
</resources>
""")

with open(os.path.join(WORK, "res/layout/keyguard_status_bar.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<com.android.systemui.statusbar.phone.KeyguardStatusBarView
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@*com.android.systemui:id/keyguard_header"
    android:layout_width="match_parent"
    android:layout_height="@*com.android.systemui:dimen/status_bar_header_height_keyguard"
    android:baselineAligned="false">

    <LinearLayout
        android:gravity="end|center_vertical"
        android:id="@*com.android.systemui:id/status_icon_area"
        android:paddingTop="@*com.android.systemui:dimen/status_bar_padding_top"
        android:layout_width="wrap_content"
        android:layout_height="match_parent"
        android:layout_marginStart="@*com.android.systemui:dimen/system_icons_super_container_margin_start"
        android:layout_alignParentEnd="true">

        <FrameLayout
            android:gravity="end|center_vertical"
            android:id="@*com.android.systemui:id/sign_out_button_container"
            android:layout_width="wrap_content"
            android:layout_height="match_parent" />

        <include
            android:id="@*com.android.systemui:id/user_switcher_container"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_marginEnd="@*com.android.systemui:dimen/status_bar_user_chip_end_margin"
            layout="@*com.android.systemui:layout/status_bar_user_chip_container" />

        <FrameLayout
            android:gravity="end|center_vertical"
            android:id="@*com.android.systemui:id/system_icons_container"
            android:layout_width="wrap_content"
            android:layout_height="match_parent"
            android:layout_marginEnd="@*com.android.systemui:dimen/status_bar_padding_end">
            <include
                android:layout_gravity="center_vertical"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                layout="@*com.android.systemui:layout/system_icons" />
        </FrameLayout>

        <ImageView
            android:layout_gravity="center"
            android:id="@*com.android.systemui:id/multi_user_avatar"
            android:layout_width="@*com.android.systemui:dimen/multi_user_avatar_keyguard_size"
            android:layout_height="@*com.android.systemui:dimen/multi_user_avatar_keyguard_size"
            android:scaleType="centerInside" />
    </LinearLayout>

    <Space
        android:gravity="center"
        android:id="@*com.android.systemui:id/cutout_space_view"
        android:visibility="gone"
        android:layout_width="0dp"
        android:layout_height="match_parent" />

    <com.android.keyguard.CarrierText
        android:textAppearance="@*com.android.systemui:style/TextAppearance.StatusBar.Default"
        android:textColor="#00000000"
        android:textSize="0dp"
        android:ellipsize="none"
        android:gravity="center_vertical"
        android:id="@*com.android.systemui:id/keyguard_carrier_text"
        android:paddingTop="0dp"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:maxWidth="0dp"
        android:maxEms="0"
        android:maxLength="0"
        android:alpha="0"
        android:visibility="gone"
        android:singleLine="true"
        android:textDirection="locale"
        android:layout_marginStart="0dp" />
</com.android.systemui.statusbar.phone.KeyguardStatusBarView>
""")

with open(os.path.join(WORK, "res/layout/operator_name.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<com.android.systemui.statusbar.AlphaOptimizedFrameLayout
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@*com.android.systemui:id/operator_name_frame"
    android:layout_width="0dp"
    android:layout_height="0dp"
    android:padding="0dp"
    android:paddingStart="0dp"
    android:paddingEnd="0dp"
    android:visibility="gone"
    android:alpha="0">
    <com.android.systemui.statusbar.OperatorNameView
        android:id="@*com.android.systemui:id/operator_name"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:maxWidth="0dp"
        android:maxEms="0"
        android:maxLength="0"
        android:textSize="0dp"
        android:textColor="#00000000"
        android:paddingStart="0dp"
        android:paddingEnd="0dp"
        android:singleLine="true"
        android:visibility="gone"
        android:alpha="0" />
</com.android.systemui.statusbar.AlphaOptimizedFrameLayout>
""")

with open(os.path.join(WORK, "res/layout/shade_carrier.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<com.android.systemui.shade.carrier.ShadeCarrier
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:gravity="start|center_vertical"
    android:orientation="horizontal"
    android:id="@*com.android.systemui:id/linear_carrier"
    android:background="@android:color/transparent"
    android:focusable="false"
    android:clickable="false"
    android:clipChildren="true"
    android:clipToPadding="true"
    android:layout_width="0dp"
    android:layout_height="0dp"
    android:minWidth="0dp"
    android:alpha="0">

    <com.android.systemui.util.AutoMarqueeTextView
        android:textAppearance="@*com.android.systemui:style/TextAppearance.QS.Status"
        android:id="@*com.android.systemui:id/shade_carrier_text"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:maxWidth="0dp"
        android:maxEms="0"
        android:maxLength="0"
        android:textSize="0dp"
        android:textColor="#00000000"
        android:singleLine="true"
        android:visibility="gone"
        android:alpha="0"
        android:textDirection="locale" />

    <View
        android:id="@*com.android.systemui:id/spacer"
        android:visibility="gone"
        android:layout_width="0dp"
        android:layout_height="0dp" />

    <include
        android:visibility="gone"
        android:layout_width="0dp"
        android:layout_height="0dp"
        layout="@*com.android.systemui:layout/mobile_signal_group" />
</com.android.systemui.shade.carrier.ShadeCarrier>
""")

with open(os.path.join(WORK, "res/layout/shade_carrier_new.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernShadeCarrierGroupMobileView
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:theme="@*com.android.systemui:style/Theme.SystemUI.QuickSettings.Header"
    android:gravity="center_vertical"
    android:orientation="horizontal"
    android:id="@*com.android.systemui:id/carrier_combo"
    android:layout_width="0dp"
    android:layout_height="0dp"
    android:alpha="0">

    <com.android.systemui.util.AutoMarqueeTextView
        android:textAppearance="@*com.android.systemui:style/TextAppearance.QS.Status"
        android:id="@*com.android.systemui:id/mobile_carrier_text"
        android:visibility="gone"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:maxWidth="0dp"
        android:maxEms="0"
        android:maxLength="0"
        android:textSize="0dp"
        android:textColor="#00000000"
        android:alpha="0"
        android:singleLine="true"
        android:marqueeRepeatLimit="marquee_forever"
        android:textDirection="locale"
        android:layout_marginEnd="0dp" />

    <include layout="@*com.android.systemui:layout/status_bar_mobile_signal_group_new" />
</com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernShadeCarrierGroupMobileView>
""")

compiled_zip = os.path.join(WORK, "compiled.zip")
unaligned_apk = os.path.join(WORK, "unaligned.apk")
aligned_apk = os.path.join(WORK, "aligned.apk")

subprocess.check_call([AAPT2, "compile", "--dir", os.path.join(WORK, "res"), "-o", compiled_zip])
subprocess.check_call([
    AAPT2, "link",
    "--auto-add-overlay",
    "--package-id", "0x80",
    "-I", ANDROID_JAR,
    "-I", SYSUI_APK,
    "--manifest", os.path.join(WORK, "AndroidManifest.xml"),
    "-R", compiled_zip,
    "-o", unaligned_apk,
])
subprocess.check_call([ZIPALIGN, "-f", "4", unaligned_apk, aligned_apk])
subprocess.check_call([
    JAVA, "-jar", APKSIGNER, "sign",
    "--ks", KEYSTORE,
    "--ks-key-alias", os.environ.get("KEY_ALIAS", "release"),
    "--ks-pass", "env:KEYSTORE_PASS",
    "--key-pass", "env:KEYSTORE_PASS",
    "--out", OUT_APK,
    aligned_apk,
])
subprocess.check_call([JAVA, "-jar", APKSIGNER, "verify", OUT_APK])
print("Built JellyStarCarrierOverlay.apk v1.5 successfully:", os.path.getsize(OUT_APK), "bytes")
