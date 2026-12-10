# 4Kings TV Desktop (Windows)

نسخهٔ دسکتاپ پلیر پروژهٔ **4Kings IPTV** (همراه اپلیکیشن اندروید).  
Desktop companion player for the 4Kings IPTV Android app.

> این برنامه فقط **پلیر** است و هیچ محتوای استریمی را میزبانی نمی‌کند.  
> This app is a **player only** and does not host any stream content.

## خروجی آماده (Ready-to-run)

یک فایل اجرایی آماده در این مسیر ساخته شده است:

- `desktop/dist-standalone/4KingsTV.exe` *(single-file portable)*
- `desktop/dist-standalone/4KingsTV-Windows.zip` *(package with README + fallback)*

### نحوه اجرا
1. فایل `4KingsTV.exe` را اجرا کنید.
2. برنامه پلیر را در مرورگر پیش‌فرض ویندوز باز می‌کند و می‌توانید پلی‌لیست‌ها را انتخاب و پخش کنید.

> نکته: برای دریافت پلی‌لیست‌ها و پخش استریم‌ها اینترنت لازم است.  
> Note: Internet is required to load playlists and play streams.

### روش جایگزین (بدون exe)
فایل `4KingsTV.html` را مستقیماً با Chrome / Edge / Firefox باز کنید.

---

## نسخهٔ کامل Electron (Native desktop window)

سورس نسخهٔ Electron داخل همین پوشه (`desktop/`) آماده است. این نسخه پلیر را داخل یک پنجرهٔ دسکتاپ واقعی اجرا می‌کند و هدرهای `User-Agent/Referer/Origin` را برای برخی استریم‌ها بهتر مدیریت می‌کند.

### پیش‌نیاز
- Node.js 20+ (LTS)
- npm
- اینترنت برای دانلود وابستگی‌ها و باینری Electron

### ساخت EXE ویندوز (روی ویندوز یا لینوکس)
```bash
cd desktop
npm install
npx electron-packager . "4Kings TV" --platform=win32 --arch=x64 --out=dist --overwrite --asar --icon=assets/icon.ico --prune=true
```

خروجی:
```
desktop/dist/4Kings TV-win32-x64/4Kings TV.exe
```

برای ساخت نسخهٔ 32bit:
```bash
npx electron-packager . "4Kings TV" --platform=win32 --arch=ia32 --out=dist --overwrite --asar --icon=assets/icon.ico --prune=true
```

### اجرای حالت توسعه
```bash
cd desktop
npm install
npx electron .
```

## قابلیت‌ها (v1)
- بارگذاری پلی‌لیست‌های رسمی پروژه 4Kings (همان کاتالوگ اپ اندروید)
- گروه‌بندی/جستجو/انتخاب شبکه
- پخش HLS با `hls.js`
- تلاش خودکار لینک جایگزین (failover) هنگام خطا
- علاقه‌مندی‌ها و آخرین شبکه‌های دیده‌شده (ذخیره محلی)
- افزودن لینک M3U دلخواه
- باز کردن فایل محلی `.m3u/.m3u8`
- رابط کاربری تیره (OLED) + دو زبانه فارسی/English

## ساختار
- `main.js` - Electron main process (window, headers, file dialog)
- `preload.js` - secure bridge
- `renderer/` - UI (HTML/CSS/JS)
- `assets/` - icon
- `dist-standalone/` - ready-to-run portable output
