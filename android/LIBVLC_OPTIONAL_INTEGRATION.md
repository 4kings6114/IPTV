# Optional LibVLC fallback / موتور جایگزین LibVLC (اختیاری)

## What this adds

The player Tools sheet has a **LibVLC fallback** action for streams the built-in Media3/ExoPlayer engine cannot decode. The integration is reflection-only and the default project does **not** download, bundle, or redistribute LibVLC. Without the local AAR, the action explains how to enable it and returns safely to the built-in player.

The adapter targets the LibVLC **3.x Android API** (`LibVLC`, `MediaPlayer`, `Media`, and `VLCVideoLayout`). Do not use an incompatible 4.x API without updating and testing the adapter.

## Obtain and add the standalone library manually

1. Open VideoLAN's official Android project and its Maven artifact page:
   - [VideoLAN VLC for Android](https://github.com/videolan/vlc-android)
   - [Official `org.videolan.android:libvlc-all` Maven artifact](https://search.maven.org/artifact/org.videolan.android/libvlc-all)
2. Select a **stable 3.x** release of `org.videolan.android:libvlc-all` and download its **AAR** file yourself. Do not select a source/Javadoc archive. Confirm that the chosen release and its bundled native ABIs support your Android devices; inspect the artifact's license and redistribution terms before shipping it.
3. In the source checkout, create `android/app/libs/` if it does not exist, then copy/rename the downloaded AAR to exactly:

   ```text
   android/app/libs/libvlc-all.aar
   ```

4. Sync Gradle and build the desired variant, for example:

   ```bash
   cd android
   ./gradlew :app:assembleStandardDebug
   ```

   The Gradle script adds that local AAR only when the file exists. No repository, version, or download task is configured for LibVLC. The AAR is ignored by Git and is intentionally not included in the source ZIP.
5. Install the rebuilt app. During playback, open **Player Tools → LibVLC fallback**. Use **Back** to return to the built-in player; if it was playing before the handoff, playback resumes on return.

If you do not want to add the AAR, no action is required: all normal builds continue to use Media3/ExoPlayer, and the separate `VLC / MX` handoff remains available when an external player is installed.

## Automatic fallback behavior

When the local LibVLC AAR is present, the app first runs any enabled alternate-URL, backup-mirror, and weak-network recovery steps. If Media3 still fails, it then tries LibVLC once for that channel/mirror; this engine fallback is independent of the **Automatic Backup Failover** toggle. RTMP/UDP links that Media3 does not support are handed to LibVLC immediately when available. If the AAR is absent, the app stays on its normal error screen and explains that the optional library is needed; it never downloads it. A failed LibVLC attempt does not loop back into another automatic handoff.

## Header and privacy behavior

To avoid leaking playlist credentials when LibVLC follows redirects or requests HLS segments from another host, this adapter passes only the validated `User-Agent` header plus its cache options. It deliberately does **not** pass `Referer`, `Origin`, `Cookie`, or `Authorization`. A protected stream that requires one of those headers may therefore need the built-in player instead. URLs containing embedded `user:password@` credentials are rejected by the LibVLC handoff. The stream URL is used only in an explicit, non-exported in-app Activity and is not written to app logs.

## فارسی

این تغییر یک گزینهٔ «موتور جایگزین LibVLC» به ابزارهای پخش اضافه می‌کند تا برای لینک‌هایی که Media3/ExoPlayer باز نمی‌کند، موتور دیگری در دسترس باشد. فایل کتابخانه داخل سورس نیست و برنامه آن را خودکار دانلود نمی‌کند.

1. از صفحهٔ رسمی VideoLAN یا صفحهٔ Maven مربوط به `org.videolan.android:libvlc-all` یک نسخهٔ پایدار **3.x** را پیدا کنید و فایل **AAR** همان نسخه را دستی بگیرید؛ فایل سورس یا Javadoc مناسب نیست. سازگاری ABI دستگاه‌ها و مجوز/شرایط توزیع نسخهٔ انتخابی را بررسی کنید.
2. فایل را در مسیر زیر بگذارید و نامش را دقیقاً همین قرار دهید:

   ```text
   android/app/libs/libvlc-all.aar
   ```

3. Gradle را Sync و اپ را دوباره بسازید؛ خط نمونهٔ بالا را اجرا کنید. اسکریپت فقط وقتی این فایل محلی وجود داشته باشد آن را به Build اضافه می‌کند. هیچ دانلودی انجام نمی‌شود و AAR نیز عمداً وارد Git یا ZIP سورس نمی‌شود.
4. پس از نصب نسخهٔ ساخته‌شده، هنگام پخش به **ابزارهای پخش ← موتور جایگزین LibVLC** بروید. با دکمهٔ برگشت به پخشگر داخلی برمی‌گردید و اگر پیش از انتقال در حال پخش بوده، پخش از سر گرفته می‌شود.

اگر AAR محلی نصب شده باشد، برنامه تلاش‌های فعالِ لینک جایگزین، mirrorهای پشتیبان و بازیابی اینترنت ضعیف را انجام می‌دهد؛ در صورت شکست نهایی Media3، یک‌بار برای همان کانال/mirror به LibVLC منتقل می‌شود. این fallback موتور مستقل از گزینهٔ «تعویض خودکار لینک پشتیبان» است. لینک‌های RTMP/UDP که Media3 پشتیبانی نمی‌کند، در صورت وجود LibVLC بلافاصله منتقل می‌شوند. بدون AAR، صفحهٔ خطای معمول نمایش داده می‌شود و دانلودی انجام نمی‌شود. شکست LibVLC باعث چرخهٔ انتقال خودکارِ دوباره نخواهد شد.

به‌دلیل محدودیت امنِ انتقال هدرها، فقط `User-Agent` به LibVLC داده می‌شود؛ `Referer`، `Origin`، `Cookie` و `Authorization` منتقل نمی‌شوند. URLهای دارای `user:password@` نیز رد می‌شوند. لینک‌هایی که به هدرهای حذف‌شده یا ورود داخلی URL نیاز دارند ممکن است با LibVLC باز نشوند؛ برای آن‌ها از پخشگر داخلی استفاده کنید.
