# CloneX — Reklamsız Uygulama Klonlama & Sanal Alan Motoru (Android 8–16)

Parallel Space benzeri, **reklamsız ve izleyicisiz** bir sanallaştırma motoru. Üç modül:

| Modül | İçerik |
|---|---|
| `:native-hook` | `libvspace.so` (C++17, NDK, `arm64-v8a` + `armeabi-v7a`): PLT/GOT tabanlı `libc` IO yönlendirme (`open/openat/stat/access/mkdir/rename/unlink/opendir/readlink/fopen/…`). REL/RELA/JMPREL ve Android APS2 packed relocation desteği; `dlopen` sonrası yeni modüller otomatik hook'lanır. |
| `:engine` | `VirtualCore`, `HiddenApiBypass`, `DexGuard` (`setReadOnly`), 8 süreçli stub havuzu (`:v0..:v7`), dinamik proxy kancaları (`IActivityManager/IActivityTaskManager`, `IPackageManager`, `IContentProvider`, `INotificationManager`, `IAccountManager`, `IAlarmManager`, `IJobScheduler`, `IClipboard`), `IntentRewriter`, `VPackageManager`/`VApkParser`, `VServiceRuntime`, `ProcessTable`, `CloneSettings`. |
| `:app` | Faz 1: motor tanılama ekranı. Faz 2: Türkçe Jetpack Compose arayüzü. |

## Mimari özeti

* **Veri yerleşimi:** `<host>/virtual/apps/<pkg>/{base.apk,split_N.apk,lib/<abi>}` (paylaşılan, salt-okunur kod) ve
  `<host>/virtual/space_<slot>/<pkg>/{data,sdcard}` (klon başına bağımsız veri). Aynı uygulama farklı slotlarda
  istenildiği kadar klonlanabilir.
* **Native yönlendirme:** `/data/data/<pkg>`, `/data/user/0/<pkg>`, `/sdcard/Android/{data,obb,media}/<pkg>` →
  `…/space_<slot>/<pkg>/{data,sdcard/…}` (`RuleBuilder` kuralları üretir, C++ `RuleSet` uygular; `..`/`//` kaçışları normalize edilir).
* **Süreç izolasyonu:** her klon örneği `ProcessTable` ile boş bir `:vN` sürecine atanır; havuz doluysa en az kullanılan
  süreç sonlandırılır. Bir klonun çökmesi/durdurulması ana uygulamayı ve diğer klonları etkilemez.
* **Başlatma akışı:** gerçek hedef → `IntentRewriter` ile `StubActivityP<N><Mod>` → sistem stub'ı `:vN` sürecinde başlatır →
  `ActivityThread.mH` kancası `LaunchActivityItem`'daki `Intent`/`ActivityInfo` değerlerini gerçek klon bileşeniyle değiştirir →
  `VClient` klon `LoadedApk`/`Application`/`ContentProvider`'larını bağlar.
* **Android 12–16 uyumu:** `ContextImpl` (`mBasePackageName`, `mOpPackageName`, `mAttributionSource`) ana pakete eşlenir;
  PendingIntent'e eksikse `FLAG_MUTABLE`, `registerReceiver` çağrılarına `RECEIVER_EXPORTED` eklenir; kod dosyaları
  yüklenmeden önce `setReadOnly()` yapılır (Android 14+ writable dex koruması).

## Derleme / test

```bash
tools/native_host_test.sh         # C++ yol kuralları + gerçek PLT/GOT hook testi (host)
python3 tools/gen_stubs.py        # stub sınıfları + AndroidManifest üretimi
./gradlew testDebugUnitTest assembleDebug
```

CI (`.github/workflows/android.yml`): NDK + Gradle derlemesi, host testleri, APK içeriği doğrulaması ve her push'ta
`apk-vN` GitHub Release yayını.

## Bilinen sınırlar (dürüst liste)

* Yalnızca ana sürecin ABI'siyle uyumlu klonlar çalışır (64-bit ana süreç → yalnızca 64-bit/saf Java klonlar).
* Havuz 8 eşzamanlı klonla sınırlıdır (fazlası LRU ile çıkarılır). Klonun kendi `android:process` alt süreçleri tek sürece birleştirilir.
* Aynı klonda birden fazla farklı `singleTask` etkinlik, tek stub kaydına eşlenir.
* `bindService` geri çağrısındaki `ComponentName` stub servisi gösterir.
* `syscall()` ile doğrudan yapılan dosya çağrıları PLT hook'unun dışındadır.
* Motor kodu cihaz/emülatör olmadan yalnızca derleme ve birim/host testleriyle doğrulanabilmiştir; gerçek cihaz testi gerekir.
