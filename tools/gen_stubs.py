#!/usr/bin/env python3
"""8 sanal surec (:v0..:v7) icin stub bilesen siniflarini ve engine AndroidManifest.xml'i uretir.
Kullanim: python3 tools/gen_stubs.py   (ciktilar depoya commit edilir)"""
import pathlib

POOL = 8
MODES = [  # (sinif soneki, launchMode, tema)
    ("Standard", "standard", "@style/VStubTheme"),
    ("SingleTop", "singleTop", "@style/VStubTheme"),
    ("SingleTask", "singleTask", "@style/VStubTheme"),
    ("SingleInstance", "singleInstance", "@style/VStubTheme"),
    ("Translucent", "standard", "@android:style/Theme.Translucent.NoTitleBar"),
]
ROOT = pathlib.Path(__file__).resolve().parent.parent / "engine" / "src" / "main"
PKG = "com.clonex.engine.stub"

kt = [f"package {PKG}", "", "// OTOMATIK URETILDI: tools/gen_stubs.py — elle duzenlemeyin.", ""]
mf = ['<?xml version="1.0" encoding="utf-8"?>',
      '<manifest xmlns:android="http://schemas.android.com/apk/res/android">', '',
      '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />',
      '    <uses-permission android:name="android.permission.WAKE_LOCK" />', '',
      '    <application>']
for i in range(POOL):
    mf.append(f"        <!-- Sanal surec :v{i} -->")
    for suf, lm, theme in MODES:
        n = f"StubActivityP{i}{suf}"
        kt.append(f"class {n} : StubActivityBase()")
        mf.append(f'        <activity android:name="{PKG}.{n}" android:process=":v{i}" android:launchMode="{lm}" '
                  f'android:theme="{theme}" android:exported="false" android:taskAffinity="${{applicationId}}.v{i}" '
                  f'android:resizeableActivity="true" android:hardwareAccelerated="true" />')
    kt.append(f"class StubServiceP{i} : StubServiceBase()")
    kt.append(f"class StubJobServiceP{i} : StubJobServiceBase()")
    kt.append(f"class StubReceiverP{i} : StubReceiverBase()")
    kt.append(f"class StubProviderP{i} : StubProviderBase()")
    mf.append(f'        <service android:name="{PKG}.StubServiceP{i}" android:process=":v{i}" android:exported="false" />')
    mf.append(f'        <service android:name="{PKG}.StubJobServiceP{i}" android:process=":v{i}" android:exported="false" '
              f'android:permission="android.permission.BIND_JOB_SERVICE" />')
    mf.append(f'        <receiver android:name="{PKG}.StubReceiverP{i}" android:process=":v{i}" android:exported="false" />')
    mf.append(f'        <provider android:name="{PKG}.StubProviderP{i}" android:authorities="${{applicationId}}.vstub.p{i}" '
              f'android:process=":v{i}" android:exported="false" android:multiprocess="false" />')
    mf.append("")
    kt.append("")
mf += ['    </application>', '</manifest>', '']
(ROOT / "kotlin/com/clonex/engine/stub").mkdir(parents=True, exist_ok=True)
(ROOT / "kotlin/com/clonex/engine/stub/StubComponents.kt").write_text("\n".join(kt))
(ROOT / "AndroidManifest.xml").write_text("\n".join(mf))
(ROOT / "res/values").mkdir(parents=True, exist_ok=True)
(ROOT / "res/values/stub_styles.xml").write_text('''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- Stub etkinlik temasi: onizleme penceresi kapali, klon penceresi hemen ustune cizilir. -->
    <style name="VStubTheme" parent="@android:style/Theme.DeviceDefault.NoActionBar">
        <item name="android:windowDisablePreview">true</item>
        <item name="android:windowAnimationStyle">@null</item>
    </style>
</resources>
''')
print("uretildi:", POOL, "surec")
