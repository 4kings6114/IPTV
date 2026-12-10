# 4Kings TV Desktop (Windows)

نسخهٔ دسکتاپ پلیر پروژهٔ **4Kings IPTV** (همراه اپ اندروید).  
Desktop companion player for the 4Kings IPTV project.

> این برنامه فقط **پلیر** است و هیچ محتوای استریمی را میزبانی نمی‌کند.  
> This app is a **player only** and does not host any stream content.

## دانلود نسخهٔ آماده (Windows)

- صفحهٔ انتشار: https://github.com/4kings6114/IPTV/releases/tag/desktop-v1.3.0
- دانلود مستقیم نصب‌کننده (Setup EXE): https://github.com/4kings6114/IPTV/releases/download/desktop-v1.3.0/4KingsTV-Desktop-1.3.0-Setup.exe

فایل نصب‌شده یک اپ دسکتاپ واقعی (Electron + NSIS) است؛ مرورگر باز نمی‌کند.

## قابلیت‌های نسخهٔ فعلی

- رابط Glass Aurora (دوسویه فارسی/English)
- خواندن پلی‌لیست‌های مخزن 4Kings (GitHub Pages/Raw) با لینک جایگزین/Failover
- افزودن منبع M3U از URL یا فایل محلی + Drag & Drop
- علاقه‌مندی‌ها، اخیر، ادامهٔ آخرین کانال، مرتب‌سازی/فیلتر، مخفی‌کردن کانال
- انتخاب کیفیت/Audio track (در صورت پشتیبانی HLS)، حالت فقط‌صدا، پروفایل بافر، تست سلامت لینک، باز کردن در VLC
- Tray، Always-on-top، Mini player، PiP/Fullscreen، میانبرهای صفحه‌کلید
- تنظیمات + بررسی آپدیت داخل برنامه + نمایش metadata همگام‌سازی پلی‌لیست

## ساخت از سورس (Development / Build)

پیش‌نیاز: Node.js 20+ و npm.

```bash
cd desktop
npm install
npm run start
```

ساخت بستهٔ ویندوز (NSIS):

```bash
cd desktop
npm install
npm run dist:win
```

خروجی در `desktop/dist/` ساخته می‌شود (توسط electron-builder).

## انتشار خودکار

Workflow مربوط به ساخت/انتشار ویندوز: `.github/workflows/desktop-windows.yml`  
(روی push مربوط به `desktop/**` یا اجرای دستی، نصب‌کننده ساخته و روی Release با تگ `desktop-vX.Y.Z` منتشر می‌شود.)
