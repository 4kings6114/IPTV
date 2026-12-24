# LibVLC fallback engine / موتور جایگزین LibVLC

## What this adds

The player Tools sheet has a **LibVLC fallback** action, and the app can **switch to LibVLC
automatically** when the built-in Media3/ExoPlayer engine cannot show a channel. The adapter is
reflection-only, so the same code compiles and runs whether or not the library is present.

Since this change the engine is **bundled by default** through the official VideoLAN Maven
artifact `org.videolan.android:libvlc-all` (pinned to a stable **3.x** release), so automatic
fallback works out of the box. The adapter targets the LibVLC **3.x Android API** (`LibVLC`,
`MediaPlayer`, `Media`, and `VLCVideoLayout`). Do not use an incompatible 4.x API without
updating and testing the adapter.

## Dependency selection (build.gradle.kts)

In priority order:

1. **Local AAR** — if `android/app/libs/libvlc-all.aar` exists, only that file is used
   (no Maven artifact is added), so you can pin an exact build yourself.
2. **Official Maven artifact** — otherwise `org.videolan.android:libvlc-all:<version>`
   (default `3.7.8`, override with `-PlibVlcVersion=x.y.z`) is resolved from Maven Central.
3. **Opt out entirely** — build with `-PlibVlcEnabled=false` to produce a build without any
   LibVLC binaries (the fallback action then explains how to enable it).

```bash
cd android
./gradlew :app:assembleStandardDebug                 # LibVLC bundled (Maven)
./gradlew :app:assembleStandardDebug -PlibVlcEnabled=false   # without LibVLC
```

R8 keep rules for `org.videolan.libvlc.**` already live in `app/proguard-rules.pro`, so release
minification cannot strip the reflection-only API. The AAR is ignored by Git.

## Automatic fallback behavior

The engine handoff is attempted **once per channel+mirror** and never loops back into another
automatic handoff for the same attempt. It runs after the built-in recovery ladder:

1. Per-mirror playback attempts (Pluto session refresh, alternate User-Agent on 401/403).
2. Backup mirrors (when **Automatic Backup Failover** is enabled; this engine fallback itself is
   independent of that toggle).
3. Smart weak-network reconnect for transient errors (timeouts / socket drops / 5xx).
4. **Silent-stall handoff:** if the stream stays in buffering for 22 seconds without any error
   (the classic endless spinner), the stall watchdog now switches to LibVLC automatically after
   mirrors are exhausted — in every mode, not only smart weak-network mode.
5. RTMP/UDP links that Media3 does not support are handed to LibVLC immediately when available.

If the engine is missing, the URL is unsafe for handoff (see below), or LibVLC already failed for
this attempt, the app keeps its normal built-in recovery: one gentle live-edge refresh and then a
visible retry card — the spinner can never spin forever. When you return from the automatic
handoff, Media3 resumes automatically, but the fallback key still blocks a surprise re-handoff
loop.

## Header and privacy behavior

To avoid leaking playlist credentials when LibVLC follows redirects or requests HLS segments from
another host, this adapter passes only the validated `User-Agent` header plus its cache options.
It deliberately does **not** pass `Referer`, `Origin`, `Cookie`, or `Authorization`. A protected
stream that requires one of those headers may therefore need the built-in player instead. URLs
containing embedded `user:password@` credentials are rejected by the LibVLC handoff. The stream
URL is used only in an explicit, non-exported in-app Activity and is not written to app logs.

## فارسی

این گزینه یک «موتور جایگزین LibVLC» به پخش‌کننده اضافه می‌کند تا وقتی Media3 نمی‌تواند شبکه‌ای
را نشان دهد، برنامه **به‌صورت خودکار** به LibVLC منتقل شود.

**نکتهٔ مهم این نسخه:** کتابخانه LibVLC حالا **به‌صورت پیش‌فرض** از طریق artifact رسمی
`org.videolan.android:libvlc-all` (نسخهٔ `3.7.8`) به برنامه اضافه می‌شود و سوییچ خودکار بدون هیچ
کار دستی کار می‌کند. اگر فایل `android/app/libs/libvlc-all.aar` را خودتان بگذارید، همان نسخهٔ
محلی مقدم است. برای حذف کامل موتور از build، از `-PlibVlcEnabled=false` استفاده کنید و برای
تغییر نسخه از `-PlibVlcVersion=x.y.z`. هیچ فایلی به‌صورت runtime دانلود نمی‌شود.

رفتار خودکار (حداکثر یک‌بار برای هر شبکه+لینک):

1. اول تمام تلاش‌های داخلی: تلاش‌های جایگزین لینک، mirrorهای پشتیبان و بازیابی شبکهٔ ضعیف.
2. اگر بعد از **۲۲ ثانیه بافر بی‌صدا** (اسپینر بی‌نهایت) پخش شروع نشد و لینک دیگری نماند،
   انتقال خودکار به LibVLC انجام می‌شود — در همهٔ حالت‌ها، نه فقط حالت هوشمند.
3. لینک‌های RTMP/UDP که Media3 پشتیبانی نمی‌کند بلافاصله منتقل می‌شوند.
4. اگر موتور موجود نباشد یا لینک برای انتقال امن نباشد، یک تازه‌سازی ملایم انجام می‌شود و بعد
   **کارت خطای قابل تلاش‌جدد** نمایش داده می‌شود؛ دیگر اسپینر بی‌نهایت وجود ندارد.
5. با دکمهٔ برگشت به پخشگر داخلی برمی‌گردید و پخش از سر گرفته می‌شود؛ حلقهٔ انتقال خودکارِ
   تکراری وجود ندارد.

به‌دلیل محدودیت امن انتقال هدرها، فقط `User-Agent` به LibVLC داده می‌شود؛ `Referer`، `Origin`،
`Cookie` و `Authorization` منتقل نمی‌شوند. URLهای دارای `user:password@` نیز رد می‌شوند. لینک‌هایی
که به هدرهای حذف‌شده یا ورود داخلی URL نیاز دارند ممکن است با LibVLC باز نشوند؛ برای آن‌ها از
پخشگر داخلی استفاده کنید. مجوز کتابخانه LGPL-2.1 است و جزئیات در
[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) آمده است.
