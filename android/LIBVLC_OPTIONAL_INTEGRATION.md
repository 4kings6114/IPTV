# LibVLC fallback / موتور جایگزین LibVLC

## Build integration

The player Tools sheet offers a **LibVLC fallback** for streams the built-in Media3/ExoPlayer engine cannot play. The adapter uses reflection, so normal Android Studio builds do not require or download LibVLC unless you opt in.

Official release and CI builds opt in to the pinned Maven Central dependency `org.videolan.android:libvlc-all:3.7.8`. To reproduce that build locally:

```bash
cd android
./gradlew :app:assembleStandardDebug -PincludeLibVlcFromMaven=true
```

Alternatively, a local Android Studio build can use a manually supplied AAR at `android/app/libs/libvlc-all.aar`. That file is ignored by Git and is not included in source archives. When `includeLibVlcFromMaven=true`, the pinned Maven artifact takes precedence over a local AAR so release builds remain reproducible. The app never downloads LibVLC at runtime.

## Fallback behavior

When LibVLC is packaged in the app, the player first runs enabled alternate-URL, backup-mirror, and weak-network recovery steps. If Media3 still fails, it tries LibVLC once for that channel/mirror; this is independent of the **Automatic Backup Failover** toggle. RTMP/UDP links unsupported by Media3 are handed to LibVLC immediately when available. If LibVLC is absent, the normal error screen is shown. A failed LibVLC attempt does not create another automatic handoff loop.

## Header and privacy behavior

To avoid leaking playlist credentials through redirects or HLS requests to another host, the adapter passes only the validated `User-Agent` header and bounded cache options. It deliberately does not pass `Referer`, `Origin`, `Cookie`, or `Authorization`. A protected stream requiring one of those headers may need the built-in player instead. URLs containing embedded `user:password@` credentials are rejected. The stream URL is used only in a non-exported in-app Activity and is not written to app logs.

## Licensing and redistribution

VideoLAN's publishing metadata for the `libvlc-3.7.8` source tag declares the Android `libvlcjni` artifact as **LGPL-2.1**: [upstream `buildsystem/publish.gradle`](https://github.com/videolan/vlc-android/blob/libvlc-3.7.8/buildsystem/publish.gradle). The matching LGPL-2.1 text is kept at [`licenses/LGPL-2.1.txt`](licenses/LGPL-2.1.txt).

That upstream metadata is not a complete audit of every binary bundled in the Maven AAR. Before public redistribution, verify the resolved AAR/POM's license notices and bundled native components, and meet the applicable source/relinking and notice obligations. CI checks that native libraries are packaged and APKs are signed; those checks do **not** certify legal compliance. Until the exact Maven artifact and its distribution obligations are reviewed, this change should not be treated as legal approval to publish APKs containing LibVLC.

## فارسی

### روش ساخت

در ابزارهای پخش، گزینهٔ **موتور جایگزین LibVLC** برای لینک‌هایی است که Media3/ExoPlayer باز نمی‌کند. اتصال به LibVLC با reflection انجام می‌شود؛ بنابراین build عادی Android Studio، مگر اینکه خودتان یکی از روش‌های زیر را فعال کنید، این کتابخانه را نمی‌گیرد.

بیلدهای رسمی و CI از وابستگی ثابت Maven Central با مختصات `org.videolan.android:libvlc-all:3.7.8` استفاده می‌کنند. برای ساخت محلی با همین وابستگی:

```bash
cd android
./gradlew :app:assembleStandardDebug -PincludeLibVlcFromMaven=true
```

روش دیگر برای build محلی، گذاشتن AAR در مسیر `android/app/libs/libvlc-all.aar` است. این فایل در Git نادیده گرفته می‌شود و داخل آرشیو سورس نیست. اگر گزینهٔ `includeLibVlcFromMaven=true` فعال باشد، نسخهٔ ثابت Maven بر AAR محلی اولویت دارد تا build رسمی قابل‌بازتولید بماند. برنامه هنگام اجرا LibVLC را دانلود نمی‌کند.

### رفتار و حریم خصوصی

اگر LibVLC داخل برنامه باشد، ابتدا تلاش‌های فعال لینک جایگزین، mirrorهای پشتیبان و بازیابی اینترنت ضعیف اجرا می‌شوند؛ اگر Media3 همچنان شکست بخورد، برای همان کانال/mirror فقط یک‌بار به LibVLC منتقل می‌شود. این کار مستقل از گزینهٔ «تعویض خودکار لینک پشتیبان» است. لینک‌های RTMP/UDP پشتیبانی‌نشدهٔ Media3 نیز مستقیم به LibVLC واگذار می‌شوند. اگر LibVLC داخل برنامه نباشد، صفحهٔ خطای معمول نمایش داده می‌شود و برنامه چیزی را در زمان اجرا دانلود نمی‌کند.

برای جلوگیری از نشت اطلاعات پلی‌لیست، فقط `User-Agent` معتبر به LibVLC فرستاده می‌شود؛ `Referer`، `Origin`، `Cookie` و `Authorization` فرستاده نمی‌شوند. URL دارای `user:password@` نیز رد می‌شود. بنابراین لینکی که به آن هدرها نیاز دارد ممکن است با LibVLC کار نکند و لازم باشد از پلیر داخلی استفاده کنید.

### مجوز و بازنشر

متادیتای انتشار VideoLAN برای tag منبع `libvlc-3.7.8`، artifact اندرویدی `libvlcjni` را تحت **LGPL-2.1** معرفی می‌کند؛ لینک متادیتای upstream و متن LGPL-2.1 در بخش انگلیسی بالا آمده‌اند.

این متادیتا به‌تنهایی مجوز تمام فایل‌های native داخل AAR Maven را تأیید نمی‌کند. پیش از انتشار APK، باید POM و فایل‌های مجوز داخل AAR و اجزای native بسته‌بندی‌شده بررسی شوند و تعهدهای لازمِ ارائهٔ منبع/امکان جایگزینی کتابخانه و درج notices رعایت شوند. CI فقط حضور کتابخانه‌های native در APK و امضای APK را بررسی می‌کند و تأیید حقوقی نیست. تا وقتی خود artifact دقیق Maven و تعهدهای بازنشرش بررسی نشده، این تغییر را مجوز قطعی برای انتشار APKهای حاوی LibVLC تلقی نکنید.
